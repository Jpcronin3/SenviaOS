package com.senvia.workspace.grove

import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class StreamlinePath(
    val pointsX: FloatArray,
    val pointsY: FloatArray,
    val pointsZ: FloatArray,
    val count: Int,
    val intensity: Float,
    val avgTemp: Float,
)

data class SolverExportResult(
    val exportDirPath: String,
    val temperatureCsvPath: String,
    val velocityCsvPath: String,
    val humidityCsvPath: String,
    val energyLedgerJsonPath: String,
    val worldJsonPath: String,
    val cellCount: Int,
)

/**
 * Coupled 6-Field ThermoFluidSolver (AirThermoSolver) operating directly on GroveFieldRegistry:
 * 1. Atmosphere: 3D incompressible Navier-Stokes (U, V, W, P), temperature T, specific/relative humidity (q_v, RH), subgrid turbulence
 * 2. Porous Canopy: implicit Darcy-Forchheimer drag -(nu/K_p + C_d * LAD * |U|) U, leaf energy balance, stomatal transpiration
 * 3. Terrain & Multi-Layer Soil: 4-layer Fourier soil conduction, moisture-dependent heat capacity & soil evaporation
 * 4. Water Thermal Reservoir: 2D conservative advection-diffusion PDE on standing pond/stream cells + water evaporation
 * 5. Radiation: Beer-Lambert direct solar canopy attenuation, albedo reflection, canopy shadow map, long-wave sky emission
 * 6. Phase-Change Latent Heat: Q_latent = m_dot * L_v strictly conserved across transpiration, evaporation, and dew condensation
 *
 * Audits EnvironmentalEnergyLedger every step: E_error = E_in - E_out - dE_stored.
 */
class AirThermoSolver(
    initialSizeX: Int = 24,
    initialSizeY: Int = 16,
    initialSizeZ: Int = 24,
    val fieldRegistry: GroveFieldRegistry = GroveFieldRegistry(
        sizeXIn = initialSizeX,
        sizeYIn = initialSizeY,
        sizeZIn = initialSizeZ,
        cellXIn = 2.45f,
        cellYIn = 1.25f,
        cellZIn = 2.45f,
    ),
) {
    var sizeX: Int = fieldRegistry.sizeX
        private set
    var sizeY: Int = fieldRegistry.sizeY
        private set
    var sizeZ: Int = fieldRegistry.sizeZ
        private set

    var cellSizeX: Float = fieldRegistry.cellSizeX
    var cellSizeY: Float = fieldRegistry.cellSizeY
    var cellSizeZ: Float = fieldRegistry.cellSizeZ

    // Numerics & CFL controls
    var timeStep: Float = 0.020f
    var autoCflTimeStep: Boolean = true
    var cflSafety: Float = 0.50f
    var minTimeStep: Float = 0.003f
    var maxTimeStep: Float = 0.035f
    var currentDt: Float = 0.020f
        private set
    var pressureIterations: Int = 24
    var diffusionIterations: Int = 10
    var pressureIntegralGateEnabled: Boolean = true
    val pressurePoissonIntegralGate: IntegralRateAndDeviationGate = IntegralRateAndDeviationGate(
        gateName = "THERMO_POISSON_3D",
        dimension = 3,
        characteristicScale = floatArrayOf(0.025f, 0.35f, 0.45f),
        integrationWindowSec = 0.48f,
        greatRateThresholdPerSec = 0.80f,
        disruptiveIntegralDeviation = 0.16f,
        instantDisruptiveShock = 0.34f,
        maxHoldHorizonSec = 0.36f,
    )
    private val poissonGateScratch = FloatArray(3)

    // Physical constants & ambient boundary conditions
    var gravityX: Float = 0f
    var gravityY: Float = -9.81f
    var gravityZ: Float = 0f
    var viscosity: Float = 0.0012f
    var thermalDiffusivity: Float = 0.00055f
    var moistureDiffusivity: Float = 0.00060f
    var ambientTemperature: Float = 17.5f
    var ambientRelativeHumidity: Float = 0.56f
    var ambientWindX: Float = 0.38f
    var ambientWindZ: Float = 0.14f
    var buoyancyCoefficient: Float = 0.085f
    var hydrostaticBalance: Boolean = true

    // Scratch ping-pong buffers (zero per-step heap allocations)
    private var divField = FloatArray(sizeX * sizeY * sizeZ)
    private var uScratch = FloatArray(sizeX * sizeY * sizeZ)
    private var vScratch = FloatArray(sizeX * sizeY * sizeZ)
    private var wScratch = FloatArray(sizeX * sizeY * sizeZ)
    private var tScratch = FloatArray(sizeX * sizeY * sizeZ)
    private var pScratch = FloatArray(sizeX * sizeY * sizeZ)
    private var dScratch1 = DoubleArray(sizeX * sizeY * sizeZ)
    private var dScratch2 = DoubleArray(sizeX * sizeY * sizeZ)
    private var waterScratchD = DoubleArray(sizeX * sizeZ)

    // Live telemetry & 120-frame sparkline history
    var stepCount: Long = 0L
        private set
    var simTimeSec: Float = 0f
        private set
    var avgTemperature: Float = ambientTemperature
        private set
    var maxTemperature: Float = ambientTemperature
        private set
    var avgRelativeHumidity: Float = ambientRelativeHumidity
        private set
    var avgSpeed: Float = 0f
        private set
    var maxSpeed: Float = 0f
        private set
    var avgPressurePa: Float = 101325.0f
        private set
    var maxPressureDeltaPa: Float = 0f
        private set
    var preProjectionRmsDiv: Float = 0f
        private set
    var postProjectionRmsDiv: Float = 0f
        private set

    // Accumulated external impulse/heat injections queued between steps so they are budgeted cleanly
    private var queuedExternalHeatJ: Double = 0.0

    private val avgTempRing = FloatArray(SPARKLINE_CAPACITY)
    private val avgSpeedRing = FloatArray(SPARKLINE_CAPACITY)
    private var historyCount: Int = 0
    private var historyWriteIdx: Int = 0

    init {
        resetFields()
    }

    fun getCellCount(): Int = sizeX * sizeY * sizeZ

    fun worldExtentX(): Float = sizeX * cellSizeX
    fun worldExtentY(): Float = sizeY * cellSizeY
    fun worldExtentZ(): Float = sizeZ * cellSizeZ

    fun minCellSize(): Float = min(cellSizeX, min(cellSizeY, cellSizeZ)).coerceAtLeast(0.04f)

    @Synchronized
    fun resetFields() {
        fieldRegistry.resizeBuffers(sizeX, sizeY, sizeZ, cellSizeX, cellSizeY, cellSizeZ, ambientTemperature)
        val n3 = getCellCount()
        if (divField.size != n3) {
            divField = FloatArray(n3)
            uScratch = FloatArray(n3)
            vScratch = FloatArray(n3)
            wScratch = FloatArray(n3)
            tScratch = FloatArray(n3)
            pScratch = FloatArray(n3)
            dScratch1 = DoubleArray(n3)
            dScratch2 = DoubleArray(n3)
            waterScratchD = DoubleArray(sizeX * sizeZ)
        } else {
            divField.fill(0f)
        }
        queuedExternalHeatJ = 0.0
        stepCount = 0L
        simTimeSec = 0f
        currentDt = timeStep
        avgTemperature = ambientTemperature
        maxTemperature = ambientTemperature
        avgRelativeHumidity = ambientRelativeHumidity
        avgSpeed = 0f
        maxSpeed = 0f
        preProjectionRmsDiv = 0f
        postProjectionRmsDiv = 0f
        historyCount = 0
        historyWriteIdx = 0
        recordTelemetrySample()
    }

    /**
     * State-preserving 3D grid reallocation across both AirThermoSolver scratch arrays and GroveFieldRegistry
     * via trilinear (or nearest) cell-center interpolation.
     */
    @Synchronized
    fun reallocateGrid(
        newSizeX: Int,
        newSizeY: Int,
        newSizeZ: Int,
        newCellX: Float = cellSizeX,
        newCellY: Float = cellSizeY,
        newCellZ: Float = cellSizeZ,
        useTrilinear: Boolean = true,
    ) {
        val targetX = newSizeX.coerceIn(8, 48)
        val targetY = newSizeY.coerceIn(8, 48)
        val targetZ = newSizeZ.coerceIn(8, 48)
        val cxStep = newCellX.coerceIn(0.08f, 4.50f)
        val cyStep = newCellY.coerceIn(0.08f, 4.50f)
        val czStep = newCellZ.coerceIn(0.08f, 4.50f)

        val oldSx = sizeX
        val oldSy = sizeY
        val oldSz = sizeZ
        val oldU = fieldRegistry.uAir.copyOf()
        val oldV = fieldRegistry.vAir.copyOf()
        val oldW = fieldRegistry.wAir.copyOf()
        val oldP = fieldRegistry.pressure.copyOf()
        val oldT = fieldRegistry.tempAirC.copyOf()
        val oldQ = fieldRegistry.specificHumidity.copyOf()

        sizeX = targetX
        sizeY = targetY
        sizeZ = targetZ
        cellSizeX = cxStep
        cellSizeY = cyStep
        cellSizeZ = czStep

        fieldRegistry.resizeBuffers(targetX, targetY, targetZ, cxStep, cyStep, czStep, ambientTemperature)
        val newN = targetX * targetY * targetZ
        divField = FloatArray(newN)
        uScratch = FloatArray(newN)
        vScratch = FloatArray(newN)
        wScratch = FloatArray(newN)
        tScratch = FloatArray(newN)
        pScratch = FloatArray(newN)
        dScratch1 = DoubleArray(newN)
        dScratch2 = DoubleArray(newN)
        waterScratchD = DoubleArray(targetX * targetZ)

        for (z in 0 until targetZ) {
            val gz = ((z + 0.5f) / targetZ) * oldSz - 0.5f
            for (y in 0 until targetY) {
                val gy = ((y + 0.5f) / targetY) * oldSy - 0.5f
                for (x in 0 until targetX) {
                    val gx = ((x + 0.5f) / targetX) * oldSx - 0.5f
                    val dstIdx = (z * targetY + y) * targetX + x
                    if (useTrilinear) {
                        fieldRegistry.uAir[dstIdx] = sampleTrilinearRaw(oldU, oldSx, oldSy, oldSz, gx, gy, gz)
                        fieldRegistry.vAir[dstIdx] = sampleTrilinearRaw(oldV, oldSx, oldSy, oldSz, gx, gy, gz)
                        fieldRegistry.wAir[dstIdx] = sampleTrilinearRaw(oldW, oldSx, oldSy, oldSz, gx, gy, gz)
                        fieldRegistry.pressure[dstIdx] = sampleTrilinearRaw(oldP, oldSx, oldSy, oldSz, gx, gy, gz)
                        val tVal = sampleTrilinearRaw(oldT, oldSx, oldSy, oldSz, gx, gy, gz)
                        val qVal = sampleTrilinearRaw(oldQ, oldSx, oldSy, oldSz, gx, gy, gz)
                        fieldRegistry.tempAirC[dstIdx] = tVal
                        fieldRegistry.tempAirD[dstIdx] = tVal.toDouble()
                        fieldRegistry.specificHumidity[dstIdx] = qVal
                        fieldRegistry.specificHumidityD[dstIdx] = qVal.toDouble()
                    } else {
                        val nx = gx.roundToInt().coerceIn(0, oldSx - 1)
                        val ny = gy.roundToInt().coerceIn(0, oldSy - 1)
                        val nz = gz.roundToInt().coerceIn(0, oldSz - 1)
                        val srcIdx = (nz * oldSy + ny) * oldSx + nx
                        fieldRegistry.uAir[dstIdx] = oldU[srcIdx]
                        fieldRegistry.vAir[dstIdx] = oldV[srcIdx]
                        fieldRegistry.wAir[dstIdx] = oldW[srcIdx]
                        fieldRegistry.pressure[dstIdx] = oldP[srcIdx]
                        fieldRegistry.tempAirC[dstIdx] = oldT[srcIdx]
                        fieldRegistry.tempAirD[dstIdx] = oldT[srcIdx].toDouble()
                        fieldRegistry.specificHumidity[dstIdx] = oldQ[srcIdx]
                        fieldRegistry.specificHumidityD[dstIdx] = oldQ[srcIdx].toDouble()
                    }
                }
            }
        }
        fieldRegistry.syncFloatViewsFromThermodynamicState()
        fieldRegistry.energyLedger.resetBaseline(fieldRegistry.computeTotalStoredEnergyJoules())
        updateFieldMetrics()
    }

    /**
     * Interactive stylus / hearth thermal injection: adds heat deltaC in a smooth sphere around (wx, wy, wz)
     * and records exact injected Joules so EnvironmentalEnergyLedger remains budgeted.
     */
    @Synchronized
    fun addHeat(wx: Float, wy: Float, wz: Float, deltaTempC: Float, radiusMeters: Float) {
        val r = radiusMeters.coerceAtLeast(minCellSize())
        val r2 = r * r
        val cellVol = (cellSizeX * cellSizeY * cellSizeZ).toDouble()
        val airCap = GroveFieldRegistry.RHO_AIR * GroveFieldRegistry.CP_AIR * cellVol

        val xMin = ((wx - r) / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val xMax = ((wx + r) / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val yMin = ((wy - r) / cellSizeY).toInt().coerceIn(1, sizeY - 2)
        val yMax = ((wy + r) / cellSizeY).toInt().coerceIn(1, sizeY - 2)
        val zMin = ((wz - r) / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)
        val zMax = ((wz + r) / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)

        for (z in zMin..zMax) {
            val cz = (z + 0.5f) * cellSizeZ - wz
            for (y in yMin..yMax) {
                val cy = (y + 0.5f) * cellSizeY - wy
                for (x in xMin..xMax) {
                    val cx = (x + 0.5f) * cellSizeX - wx
                    val d2 = cx * cx + cy * cy + cz * cz
                    if (d2 <= r2) {
                        val falloff = (1.0 - (d2 / r2).toDouble()).coerceIn(0.0, 1.0)
                        val dT = deltaTempC.toDouble() * falloff
                        val i = idx(x, y, z)
                        val nextT = (fieldRegistry.tempAirD[i] + dT).coerceIn(-15.0, 75.0)
                        val appliedDt = nextT - fieldRegistry.tempAirD[i]
                        fieldRegistry.tempAirD[i] = nextT
                        fieldRegistry.tempAirC[i] = nextT.toFloat()
                        queuedExternalHeatJ += appliedDt * airCap
                    }
                }
            }
        }
    }

    @Synchronized
    fun addImpulse(wx: Float, wy: Float, wz: Float, dvx: Float, dvy: Float, dvz: Float, radiusMeters: Float) {
        val r = radiusMeters.coerceAtLeast(minCellSize())
        val r2 = r * r
        val xMin = ((wx - r) / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val xMax = ((wx + r) / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val yMin = ((wy - r) / cellSizeY).toInt().coerceIn(1, sizeY - 2)
        val yMax = ((wy + r) / cellSizeY).toInt().coerceIn(1, sizeY - 2)
        val zMin = ((wz - r) / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)
        val zMax = ((wz + r) / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)

        for (z in zMin..zMax) {
            val cz = (z + 0.5f) * cellSizeZ - wz
            for (y in yMin..yMax) {
                val cy = (y + 0.5f) * cellSizeY - wy
                for (x in xMin..xMax) {
                    val cx = (x + 0.5f) * cellSizeX - wx
                    val d2 = cx * cx + cy * cy + cz * cz
                    if (d2 <= r2) {
                        val w = 1.0f - (d2 / r2)
                        val i = idx(x, y, z)
                        fieldRegistry.uAir[i] = (fieldRegistry.uAir[i] + dvx * w).coerceIn(-8f, 8f)
                        fieldRegistry.vAir[i] = (fieldRegistry.vAir[i] + dvy * w).coerceIn(-8f, 8f)
                        fieldRegistry.wAir[i] = (fieldRegistry.wAir[i] + dvz * w).coerceIn(-8f, 8f)
                    }
                }
            }
        }
    }

    /**
     * Full coupled 6-field step updating Atmosphere, Porous Canopy, Multi-Layer Soil, Water Thermal Reservoir,
     * Beer-Lambert Radiation, and Phase-Change Latent Heat while auditing EnvironmentalEnergyLedger.
     */
    @Synchronized
    fun step(
        solarIrradianceWPerM2: Float = 480f,
        solarZenithCos: Float = 0.78f,
        candleLit: Boolean = true,
        candleWorldX: Float = worldExtentX() * 0.24f,
        candleWorldY: Float = 0.95f,
        candleWorldZ: Float = worldExtentZ() * 0.76f,
        candleBaseWatts: Float = 65.0f,
    ) {
        val dt = computeEffectiveDt()
        currentDt = dt
        val dtD = dt.toDouble()

        val ledger = fieldRegistry.energyLedger
        // Baseline accounts for both interactive stylus heat & coupled Animal body-to-Grove heat/vapor exchange
        val preStepStoredJ = fieldRegistry.computeTotalStoredEnergyJoules() - queuedExternalHeatJ - fieldRegistry.pendingAnimalBioHeatJ
        ledger.beginStep(preStepStoredJ)
        if (queuedExternalHeatJ != 0.0) {
            ledger.sanctuaryCandleInputJ += queuedExternalHeatJ
            queuedExternalHeatJ = 0.0
        }
        if (fieldRegistry.pendingAnimalBioHeatJ != 0.0) {
            ledger.animalBioHeatInputJ += fieldRegistry.pendingAnimalBioHeatJ
            fieldRegistry.pendingAnimalBioHeatJ = 0.0
        }

        // 1) Radiation Field: Beer-Lambert canopy solar attenuation + ground/water absorption + albedo reflection
        stepSolarRadiationAndInterception(solarIrradianceWPerM2, solarZenithCos, dtD, ledger)

        // 2) Sanctuary Candle Lantern: ~65W flickering flame thermal plume + ambient breeze nudge
        if (candleLit && candleBaseWatts > 0f) {
            val flicker = 1.0 + 0.07 * sin(simTimeSec.toDouble() * 7.4) + 0.04 * sin(simTimeSec.toDouble() * 13.1)
            val eCandleJ = candleBaseWatts.toDouble() * flicker * dtD
            injectBudgetedCandlePlume(candleWorldX, candleWorldY, candleWorldZ, eCandleJ, ledger)
        }

        // 3) Porous Canopy Thermodynamics & Phase-Change Transpiration (Q_latent = m_dot * L_v)
        stepCanopyEnergyAndTranspiration(dtD, ledger)

        // 4) Water Thermal Reservoir 2D Advection-Diffusion PDE + Pond Evaporation + Convection
        stepWaterThermalReservoir(dtD, ledger)

        // 5) Multi-Layer Subsurface Soil Conduction + Soil Evaporation + Dew Condensation
        stepSoilConductionAndSurfaceExchange(dtD, ledger)

        // 6) Atmosphere 3D Incompressible Navier-Stokes + Implicit Darcy-Forchheimer Canopy Drag + Moist Buoyancy
        stepAtmosphereMomentumAndProjection(dt)

        // 7) Conservative Finite-Volume 3D Advection + Diffusion of Air Temperature & Specific Humidity + Robin Boundary Flux
        stepConservativeAtmosphereScalars(dtD, ledger)

        // Sync FloatArray views & commit audited EnvironmentalEnergyLedger
        fieldRegistry.syncFloatViewsFromThermodynamicState()
        val postStepStoredJ = fieldRegistry.computeTotalStoredEnergyJoules()
        ledger.commitStep(postStepStoredJ)

        stepCount += 1L
        simTimeSec += dt
        recordTelemetrySample()
    }

    private fun computeEffectiveDt(): Float {
        if (!autoCflTimeStep) {
            return timeStep.coerceIn(minTimeStep, maxTimeStep)
        }
        var maxV = 0.05f
        val u = fieldRegistry.uAir
        val v = fieldRegistry.vAir
        val w = fieldRegistry.wAir
        for (i in u.indices) {
            val sp = sqrt(u[i] * u[i] + v[i] * v[i] + w[i] * w[i])
            if (sp > maxV) maxV = sp
        }
        val cflDt = (cflSafety * minCellSize()) / maxV
        return cflDt.coerceIn(minTimeStep, maxTimeStep)
    }

    private fun stepSolarRadiationAndInterception(
        solarIrradianceWPerM2: Float,
        solarZenithCos: Float,
        dtD: Double,
        ledger: EnvironmentalEnergyLedger,
    ) {
        val topFluxWPerM2 = (solarIrradianceWPerM2 * solarZenithCos.coerceIn(0.05f, 1.0f)).coerceAtLeast(0f)
        val cellArea = (cellSizeX * cellSizeZ).toDouble()
        val cellVol = cellArea * cellSizeY.toDouble()
        val soilVol = cellArea * fieldRegistry.soilLayerThicknessM.toDouble()
        val kExt = 0.58 // Beer-Lambert extinction coefficient
        val leafAlbedo = 0.14

        for (z in 0 until sizeZ) {
            for (x in 0 until sizeX) {
                var beamW = topFluxWPerM2.toDouble()
                val eTopColJ = beamW * cellArea * dtD
                ledger.solarInputJ += eTopColJ

                for (y in (sizeY - 1) downTo 0) {
                    val idx = idx(x, y, z)
                    fieldRegistry.lightAvailable3D[idx] = beamW.toFloat()
                    val lad = fieldRegistry.leafAreaDensity[idx].toDouble()
                    if (lad > 1.0e-4 && beamW > 1.0e-4) {
                        val interceptFrac = (1.0 - exp(-kExt * lad * cellSizeY.toDouble())).coerceIn(0.0, 0.96)
                        val dFluxW = beamW * interceptFrac
                        val eIntJ = dFluxW * cellArea * dtD
                        val eReflJ = eIntJ * leafAlbedo
                        val eAbsJ = eIntJ - eReflJ

                        val cLeafCell = lad * GroveFieldRegistry.C_LEAF_PER_M2 * cellVol
                        fieldRegistry.tempLeafD[idx] += eAbsJ / cLeafCell
                        fieldRegistry.canopySolarIntercept[idx] = dFluxW.toFloat()

                        ledger.reflectedSolarOutJ += eReflJ
                        ledger.canopySolarAbsorbedJ += eAbsJ
                        beamW -= dFluxW
                    } else {
                        fieldRegistry.canopySolarIntercept[idx] = 0f
                    }
                }

                val i2 = fieldRegistry.idx2D(x, z)
                fieldRegistry.canopyShadow2D[i2] = if (topFluxWPerM2 > 1.0f) {
                    (1.0 - beamW / topFluxWPerM2.toDouble()).toFloat().coerceIn(0f, 1f)
                } else {
                    0f
                }

                val eRemJ = beamW * cellArea * dtD
                val alb = fieldRegistry.surfaceAlbedo[i2].toDouble().coerceIn(0.02, 0.85)
                val eSurfReflJ = eRemJ * alb
                val eSurfAbsJ = eRemJ - eSurfReflJ
                ledger.reflectedSolarOutJ += eSurfReflJ
                fieldRegistry.absorbedGroundSolarW[i2] = (beamW * (1.0 - alb)).toFloat()

                val hw = fieldRegistry.waterDepthM[i2].toDouble()
                if (hw > 1.0e-4) {
                    val cWaterCell = GroveFieldRegistry.RHO_WATER * GroveFieldRegistry.CP_WATER * cellArea * hw
                    fieldRegistry.tempWaterD[i2] += eSurfAbsJ / cWaterCell
                    ledger.waterSolarAbsorbedJ += eSurfAbsJ
                    ledger.waterThermalStorageDeltaJ += eSurfAbsJ
                } else {
                    val s0 = fieldRegistry.idxSoil(x, 0, z)
                    val cSoilCell = fieldRegistry.soilHeatCapacityPerM3(s0) * soilVol
                    fieldRegistry.tempSoilD[s0] += eSurfAbsJ / cSoilCell
                    ledger.groundSolarAbsorbedJ += eSurfAbsJ
                }
            }
        }
    }

    private fun injectBudgetedCandlePlume(
        wx: Float,
        wy: Float,
        wz: Float,
        eCandleJ: Double,
        ledger: EnvironmentalEnergyLedger,
    ) {
        val cx = (wx / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val cy = (wy / cellSizeY).toInt().coerceIn(1, sizeY - 2)
        val cz = (wz / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)
        val cellVol = (cellSizeX * cellSizeY * cellSizeZ).toDouble()
        val airCap = GroveFieldRegistry.RHO_AIR * GroveFieldRegistry.CP_AIR * cellVol

        var weightSum = 0.0
        for (dz in -1..1) {
            for (dy in 0..1) {
                for (dx in -1..1) {
                    val x = (cx + dx).coerceIn(1, sizeX - 2)
                    val y = (cy + dy).coerceIn(1, sizeY - 2)
                    val z = (cz + dz).coerceIn(1, sizeZ - 2)
                    val r2 = (dx * dx + dy * dy + dz * dz).toDouble()
                    weightSum += exp(-r2 * 0.85)
                }
            }
        }
        if (weightSum <= 1.0e-8) return

        for (dz in -1..1) {
            for (dy in 0..1) {
                for (dx in -1..1) {
                    val x = (cx + dx).coerceIn(1, sizeX - 2)
                    val y = (cy + dy).coerceIn(1, sizeY - 2)
                    val z = (cz + dz).coerceIn(1, sizeZ - 2)
                    val r2 = (dx * dx + dy * dy + dz * dz).toDouble()
                    val wNorm = exp(-r2 * 0.85) / weightSum
                    val i = idx(x, y, z)
                    fieldRegistry.tempAirD[i] += (eCandleJ * wNorm) / airCap
                }
            }
        }
        ledger.sanctuaryCandleInputJ += eCandleJ
    }

    private fun stepCanopyEnergyAndTranspiration(dtD: Double, ledger: EnvironmentalEnergyLedger) {
        val cellArea = (cellSizeX * cellSizeZ).toDouble()
        val cellVol = cellArea * cellSizeY.toDouble()
        val airMassCell = GroveFieldRegistry.RHO_AIR * cellVol
        val airSensCap = airMassCell * GroveFieldRegistry.CP_AIR

        for (z in 1 until sizeZ - 1) {
            for (x in 1 until sizeX - 1) {
                // Root-zone average soil moisture beneath column (x, z) governs stomatal conductance
                val rootW = 0.5 * (
                    fieldRegistry.soilMoistureW[fieldRegistry.idxSoil(x, 0, z)].toDouble() +
                        fieldRegistry.soilMoistureW[fieldRegistry.idxSoil(x, 1, z)].toDouble()
                )
                val stomatalMoistureFactor = ((rootW - 0.10) / 0.65).coerceIn(0.05, 1.0)

                for (y in 1 until sizeY - 1) {
                    val idx = idx(x, y, z)
                    val lad = fieldRegistry.leafAreaDensity[idx].toDouble()
                    if (lad <= 1.0e-4) {
                        fieldRegistry.transpirationRate[idx] = 0f
                        fieldRegistry.latentCoolingWPerM3[idx] = 0f
                        fieldRegistry.tempLeafD[idx] = fieldRegistry.tempAirD[idx]
                        continue
                    }

                    val leafAreaM2 = lad * cellVol
                    val cLeafCell = leafAreaM2 * GroveFieldRegistry.C_LEAF_PER_M2
                    val tLeaf = fieldRegistry.tempLeafD[idx]
                    val tAir = fieldRegistry.tempAirD[idx]
                    val qAir = fieldRegistry.specificHumidityD[idx]
                    val qSatLeaf = fieldRegistry.saturationSpecificHumidity(tLeaf.toFloat()).toDouble()

                    // 1) Stomatal Transpiration Phase Change: Q_latent = dm * L_v
                    val lightFactor = (fieldRegistry.lightAvailable3D[idx].toDouble() / 420.0).coerceIn(0.08, 1.0)
                    val vpd = (qSatLeaf - qAir).coerceAtLeast(0.0)
                    val gStomatal = 0.0042 * lightFactor * stomatalMoistureFactor // m/s leaf conductance
                    var dmTransKg = GroveFieldRegistry.RHO_AIR * gStomatal * leafAreaM2 * vpd * dtD
                    val maxDmForStability = (cLeafCell * 2.5) / GroveFieldRegistry.LV_WATER
                    dmTransKg = min(dmTransKg, maxDmForStability)

                    val eLatentJ = dmTransKg * GroveFieldRegistry.LV_WATER
                    // Exact energy conservation: sensible heat removed from leaf equals latent vapor enthalpy added to air
                    fieldRegistry.tempLeafD[idx] -= eLatentJ / cLeafCell
                    fieldRegistry.specificHumidityD[idx] += dmTransKg / airMassCell
                    fieldRegistry.transpirationRate[idx] = (dmTransKg / (cellVol * dtD)).toFloat()
                    fieldRegistry.latentCoolingWPerM3[idx] = (eLatentJ / (cellVol * dtD)).toFloat()
                    ledger.canopyLatentTranspirationJ += eLatentJ

                    // 2) Leaf-to-Air Sensible Convection (wind-enhanced Nusselt exchange)
                    val sp = sqrt(
                        fieldRegistry.uAir[idx] * fieldRegistry.uAir[idx] +
                            fieldRegistry.vAir[idx] * fieldRegistry.vAir[idx] +
                            fieldRegistry.wAir[idx] * fieldRegistry.wAir[idx]
                    ).toDouble()
                    val hConv = 11.0 + 14.0 * sqrt(sp) // W/(m^2 * K)
                    val rawSensJ = hConv * leafAreaM2 * (fieldRegistry.tempLeafD[idx] - tAir) * dtD
                    val harmCap = (cLeafCell * airSensCap) / (cLeafCell + airSensCap)
                    val eSensJ = rawSensJ.coerceIn(-0.45 * harmCap * abs(fieldRegistry.tempLeafD[idx] - tAir) - 1e-6, 0.45 * harmCap * abs(fieldRegistry.tempLeafD[idx] - tAir) + 1e-6)
                    fieldRegistry.tempLeafD[idx] -= eSensJ / cLeafCell
                    fieldRegistry.tempAirD[idx] += eSensJ / airSensCap
                    ledger.canopySensibleToAirJ += eSensJ

                    // 3) Upper-Canopy Net Long-Wave Thermal Radiation to Sky
                    val skyExposure = (y.toDouble() / sizeY.toDouble()).coerceIn(0.1, 1.0)
                    val netLwWPerM2 = (22.0 + 4.6 * (fieldRegistry.tempLeafD[idx] - ambientTemperature.toDouble())).coerceIn(0.0, 95.0)
                    val eLwJ = min(cLeafCell * 0.25, netLwWPerM2 * (leafAreaM2 * 0.18 * skyExposure) * dtD)
                    fieldRegistry.tempLeafD[idx] -= eLwJ / cLeafCell
                    ledger.canopyLongwaveOutJ += eLwJ
                }
            }
        }
    }

    /**
     * Solves conservative 2D finite-volume heat transport on standing pond/stream cells:
     * rho_w c_pw dT_w/dt + rho_w c_pw (u_w . grad T_w) = div(k_w grad T_w) + Q_net,w
     */
    private fun stepWaterThermalReservoir(dtD: Double, ledger: EnvironmentalEnergyLedger) {
        val cellArea = (cellSizeX * cellSizeZ).toDouble()
        val cellVolAir = cellArea * cellSizeY.toDouble()
        val airMassCell = GroveFieldRegistry.RHO_AIR * cellVolAir
        val airSensCap = airMassCell * GroveFieldRegistry.CP_AIR
        val kWaterEff = 18.0 // eddy-enhanced pond thermal conductivity W/(m*K)

        waterScratchD.fill(0.0)

        // Conservative horizontal fluxes between adjacent wet cells (sum of internal fluxes == 0.0 J)
        for (z in 0 until sizeZ) {
            for (x in 0 until sizeX) {
                val i2 = fieldRegistry.idx2D(x, z)
                val hL = fieldRegistry.waterDepthM[i2].toDouble()
                if (hL <= 1.0e-4) continue

                if (x + 1 < sizeX) {
                    val j2 = fieldRegistry.idx2D(x + 1, z)
                    val hR = fieldRegistry.waterDepthM[j2].toDouble()
                    if (hR > 1.0e-4) {
                        val hFace = 0.5 * (hL + hR)
                        val areaFace = hFace * cellSizeZ.toDouble()
                        val tL = fieldRegistry.tempWaterD[i2]
                        val tR = fieldRegistry.tempWaterD[j2]
                        val condJ = kWaterEff * areaFace * ((tL - tR) / cellSizeX.toDouble()) * dtD
                        val uFace = 0.5 * (fieldRegistry.waterVelX[i2] + fieldRegistry.waterVelX[j2]).toDouble()
                        val tUp = if (uFace >= 0.0) tL else tR
                        // Advective heat exchange relative to mean depth-conserving recirculation
                        val advJ = GroveFieldRegistry.RHO_WATER * GroveFieldRegistry.CP_WATER * areaFace * uFace * (tUp - 0.5 * (tL + tR)) * dtD
                        val fluxJ = (condJ + advJ).coerceIn(-2500.0, 2500.0)
                        waterScratchD[i2] -= fluxJ
                        waterScratchD[j2] += fluxJ
                    }
                }

                if (z + 1 < sizeZ) {
                    val k2 = fieldRegistry.idx2D(x, z + 1)
                    val hF = fieldRegistry.waterDepthM[k2].toDouble()
                    if (hF > 1.0e-4) {
                        val hFace = 0.5 * (hL + hF)
                        val areaFace = hFace * cellSizeX.toDouble()
                        val tL = fieldRegistry.tempWaterD[i2]
                        val tF = fieldRegistry.tempWaterD[k2]
                        val condJ = kWaterEff * areaFace * ((tL - tF) / cellSizeZ.toDouble()) * dtD
                        val wFace = 0.5 * (fieldRegistry.waterVelZ[i2] + fieldRegistry.waterVelZ[k2]).toDouble()
                        val tUp = if (wFace >= 0.0) tL else tF
                        val advJ = GroveFieldRegistry.RHO_WATER * GroveFieldRegistry.CP_WATER * areaFace * wFace * (tUp - 0.5 * (tL + tF)) * dtD
                        val fluxJ = (condJ + advJ).coerceIn(-2500.0, 2500.0)
                        waterScratchD[i2] -= fluxJ
                        waterScratchD[k2] += fluxJ
                    }
                }
            }
        }

        for (z in 0 until sizeZ) {
            for (x in 0 until sizeX) {
                val i2 = fieldRegistry.idx2D(x, z)
                val hw = fieldRegistry.waterDepthM[i2].toDouble()
                if (hw <= 1.0e-4) continue

                val cWater = GroveFieldRegistry.RHO_WATER * GroveFieldRegistry.CP_WATER * cellArea * hw
                fieldRegistry.tempWaterD[i2] += waterScratchD[i2] / cWater

                // Air cell immediately above pond surface
                val airY = ((fieldRegistry.terrainElevationM[i2] + hw.toFloat()) / cellSizeY).toInt().coerceIn(1, sizeY - 2)
                val aIdx = idx(x, airY, z)
                val sp = sqrt(fieldRegistry.uAir[aIdx] * fieldRegistry.uAir[aIdx] + fieldRegistry.wAir[aIdx] * fieldRegistry.wAir[aIdx]).toDouble()

                // Pond Evaporation Phase-Change: cools water by E_lat, adds vapor enthalpy +E_lat to air
                val qSatW = fieldRegistry.saturationSpecificHumidity(fieldRegistry.tempWaterD[i2].toFloat()).toDouble()
                val vpd = (qSatW - fieldRegistry.specificHumidityD[aIdx]).coerceAtLeast(0.0)
                val kEvap = 0.0022 + 0.0024 * sp
                val dmEvapKg = GroveFieldRegistry.RHO_AIR * kEvap * cellArea * vpd * dtD
                val eLatW = min(cWater * 0.05, dmEvapKg * GroveFieldRegistry.LV_WATER)
                val actualDm = eLatW / GroveFieldRegistry.LV_WATER

                fieldRegistry.tempWaterD[i2] -= eLatW / cWater
                fieldRegistry.specificHumidityD[aIdx] += actualDm / airMassCell
                fieldRegistry.surfaceEvapKgPerM2S[i2] = (actualDm / (cellArea * dtD)).toFloat()
                ledger.waterEvaporationLatentJ += eLatW

                // Water-to-Air Sensible Convection
                val hConvW = 7.5 + 9.0 * sp
                val dTw = fieldRegistry.tempWaterD[i2] - fieldRegistry.tempAirD[aIdx]
                val maxSens = 0.35 * airSensCap * abs(dTw)
                val eConvW = (hConvW * cellArea * dTw * dtD).coerceIn(-maxSens, maxSens)
                fieldRegistry.tempWaterD[i2] -= eConvW / cWater
                fieldRegistry.tempAirD[aIdx] += eConvW / airSensCap
                ledger.waterConvectionToAirJ += eConvW

                // Water Long-Wave Emission (reduced under canopy shade)
                val skyView = (1.0 - 0.72 * fieldRegistry.canopyShadow2D[i2].toDouble()).coerceIn(0.18, 1.0)
                val lwWPerM2 = (28.0 + 4.8 * (fieldRegistry.tempWaterD[i2] - ambientTemperature.toDouble())).coerceIn(0.0, 110.0)
                val eLwW = lwWPerM2 * skyView * cellArea * dtD
                fieldRegistry.tempWaterD[i2] -= eLwW / cWater
                ledger.waterLongwaveOutJ += eLwW
                ledger.waterThermalStorageDeltaJ -= (eLatW + eConvW + eLwW)
            }
        }
    }

    private fun stepSoilConductionAndSurfaceExchange(dtD: Double, ledger: EnvironmentalEnergyLedger) {
        val cellArea = (cellSizeX * cellSizeZ).toDouble()
        val dzSoil = fieldRegistry.soilLayerThicknessM.toDouble()
        val soilVol = cellArea * dzSoil
        val cellVolAir = cellArea * cellSizeY.toDouble()
        val airMassCell = GroveFieldRegistry.RHO_AIR * cellVolAir
        val airSensCap = airMassCell * GroveFieldRegistry.CP_AIR

        for (z in 0 until sizeZ) {
            for (x in 0 until sizeX) {
                val i2 = fieldRegistry.idx2D(x, z)
                val kCond = fieldRegistry.soilConductivity[i2].toDouble()

                // 1) Conservative vertical Fourier conduction across 4 soil layers (sum of internal fluxes == 0.0 J)
                for (layer in 0 until fieldRegistry.soilLayers - 1) {
                    val sUpper = fieldRegistry.idxSoil(x, layer, z)
                    val sLower = fieldRegistry.idxSoil(x, layer + 1, z)
                    val cUp = fieldRegistry.soilHeatCapacityPerM3(sUpper) * soilVol
                    val cLo = fieldRegistry.soilHeatCapacityPerM3(sLower) * soilVol
                    val dT = fieldRegistry.tempSoilD[sUpper] - fieldRegistry.tempSoilD[sLower]
                    val qCondJ = (kCond * cellArea * (dT / dzSoil) * dtD).coerceIn(-0.35 * min(cUp, cLo) * abs(dT) - 1e-6, 0.35 * min(cUp, cLo) * abs(dT) + 1e-6)
                    fieldRegistry.tempSoilD[sUpper] -= qCondJ / cUp
                    fieldRegistry.tempSoilD[sLower] += qCondJ / cLo
                    if (layer == 0) {
                        ledger.groundSoilConductionJ += qCondJ
                    }
                }

                // Wet pond columns already exchanged surface fluxes in stepWaterThermalReservoir
                if (fieldRegistry.waterDepthM[i2] > 1.0e-4f) continue

                val s0 = fieldRegistry.idxSoil(x, 0, z)
                val cSoil0 = fieldRegistry.soilHeatCapacityPerM3(s0) * soilVol
                val airY = (fieldRegistry.terrainElevationM[i2] / cellSizeY).toInt().coerceIn(1, sizeY - 2)
                val aIdx = idx(x, airY, z)
                val sp = sqrt(fieldRegistry.uAir[aIdx] * fieldRegistry.uAir[aIdx] + fieldRegistry.wAir[aIdx] * fieldRegistry.wAir[aIdx]).toDouble()

                // 2) Topsoil Evaporation Phase-Change
                val soilWet = fieldRegistry.soilMoistureW[s0].toDouble().coerceIn(0.05, 1.0)
                val qSatS = fieldRegistry.saturationSpecificHumidity(fieldRegistry.tempSoilD[s0].toFloat()).toDouble()
                val vpd = (qSatS - fieldRegistry.specificHumidityD[aIdx]).coerceAtLeast(0.0)
                val kSoilEvap = (0.0009 + 0.0014 * sp) * soilWet * soilWet
                val dmEvap = GroveFieldRegistry.RHO_AIR * kSoilEvap * cellArea * vpd * dtD
                val eLatS = min(cSoil0 * 0.04, dmEvap * GroveFieldRegistry.LV_WATER)
                val actualDm = eLatS / GroveFieldRegistry.LV_WATER

                fieldRegistry.tempSoilD[s0] -= eLatS / cSoil0
                fieldRegistry.specificHumidityD[aIdx] += actualDm / airMassCell
                fieldRegistry.surfaceEvapKgPerM2S[i2] = (actualDm / (cellArea * dtD)).toFloat()
                ledger.groundEvaporationLatentJ += eLatS

                // 3) Ground-to-Air Sensible Convection
                val hConvG = 8.5 + 10.5 * sp
                val dTg = fieldRegistry.tempSoilD[s0] - fieldRegistry.tempAirD[aIdx]
                val maxSensG = 0.35 * airSensCap * abs(dTg)
                val eConvG = (hConvG * cellArea * dTg * dtD).coerceIn(-maxSensG, maxSensG)
                fieldRegistry.tempSoilD[s0] -= eConvG / cSoil0
                fieldRegistry.tempAirD[aIdx] += eConvG / airSensCap
                ledger.groundConvectionToAirJ += eConvG

                // 4) Ground Net Long-Wave Emission (canopy shade reduces sky radiative loss)
                val skyView = (1.0 - 0.78 * fieldRegistry.canopyShadow2D[i2].toDouble()).coerceIn(0.15, 1.0)
                val lwWPerM2 = (34.0 + 5.2 * (fieldRegistry.tempSoilD[s0] - ambientTemperature.toDouble())).coerceIn(0.0, 130.0)
                val eLwG = lwWPerM2 * skyView * cellArea * dtD
                fieldRegistry.tempSoilD[s0] -= eLwG / cSoil0
                ledger.groundLongwaveOutJ += eLwG
            }
        }

        // 5) Atmospheric Dew Condensation (when q_v > q_sat(T_air)): converts vapor enthalpy -> sensible air heat (0.0 J drift)
        val n3 = getCellCount()
        for (i in 0 until n3) {
            val qSat = fieldRegistry.saturationSpecificHumidity(fieldRegistry.tempAirD[i].toFloat()).toDouble()
            val excessQv = fieldRegistry.specificHumidityD[i] - qSat
            if (excessQv > 1.0e-6) {
                val condensedQv = excessQv * 0.35
                fieldRegistry.specificHumidityD[i] -= condensedQv
                val dTRelease = (condensedQv * GroveFieldRegistry.LV_WATER) / GroveFieldRegistry.CP_AIR
                fieldRegistry.tempAirD[i] += dTRelease
                ledger.dewCondensationLatentReleasedJ += condensedQv * airMassCell * GroveFieldRegistry.LV_WATER
            }
        }
    }

    private fun stepAtmosphereMomentumAndProjection(dt: Float) {
        val u = fieldRegistry.uAir
        val v = fieldRegistry.vAir
        val w = fieldRegistry.wAir

        // Gentle prevailing breeze relaxation in upper air layers (above canopy ridge)
        val breezeRelax = (0.35f * dt).coerceIn(0f, 0.08f)
        for (z in 1 until sizeZ - 1) {
            for (y in (sizeY / 2) until sizeY - 1) {
                val hFrac = (y.toFloat() / sizeY.toFloat())
                for (x in 1 until sizeX - 1) {
                    val i = idx(x, y, z)
                    if (fieldRegistry.leafAreaDensity[i] < 0.05f) {
                        u[i] += breezeRelax * hFrac * (ambientWindX - u[i])
                        w[i] += breezeRelax * hFrac * (ambientWindZ - w[i])
                    }
                }
            }
        }

        // Semi-Lagrangian RK2 Velocity Advection
        advectVelocityRK2(u, v, w, uScratch, vScratch, wScratch, dt)
        System.arraycopy(uScratch, 0, u, 0, u.size)
        System.arraycopy(vScratch, 0, v, 0, v.size)
        System.arraycopy(wScratch, 0, w, 0, w.size)
        applyBoundaryVelocity(u, v, w)

        // Anisotropic 7-point Viscous Diffusion
        diffuseVelocityCorrect(u, v, w, viscosity, dt)

        // Implicit Darcy-Forchheimer Porous Canopy Drag: -(nu/K_p(LAD) + C_d * LAD * |U|) * U
        for (i in u.indices) {
            val lad = fieldRegistry.leafAreaDensity[i]
            if (lad > 1.0e-4f) {
                val sp = sqrt(u[i] * u[i] + v[i] * v[i] + w[i] * w[i])
                val darcyTerm = (0.35f + viscosity * 18.0f) * lad
                val forchheimerTerm = fieldRegistry.canopyDragCoeff[i] * sp
                val damp = 1.0f / (1.0f + dt * (darcyTerm + forchheimerTerm))
                u[i] *= damp
                v[i] *= damp
                w[i] *= damp
                fieldRegistry.turbulence[i] = (0.86f * fieldRegistry.turbulence[i] + 0.14f * forchheimerTerm * sp * sp).coerceIn(0.002f, 2.5f)
            } else {
                fieldRegistry.turbulence[i] = (0.94f * fieldRegistry.turbulence[i]).coerceAtLeast(0.002f)
            }
        }

        // Moist Virtual-Temperature Boussinesq Buoyancy: T_v = (T + 273.15)*(1 + 0.61*q_v) - 273.15
        val qAmb = fieldRegistry.saturationSpecificHumidity(ambientTemperature) * ambientRelativeHumidity
        val tvAmb = (ambientTemperature + 273.15f) * (1.0f + 0.61f * qAmb) - 273.15f
        for (z in 1 until sizeZ - 1) {
            for (y in 1 until sizeY - 1) {
                for (x in 1 until sizeX - 1) {
                    val i = idx(x, y, z)
                    val tc = fieldRegistry.tempAirD[i].toFloat()
                    val qv = fieldRegistry.specificHumidityD[i].toFloat()
                    val tv = (tc + 273.15f) * (1.0f + 0.61f * qv) - 273.15f
                    val dTv = tv - tvAmb
                    val bFactor = -buoyancyCoefficient * dTv * dt
                    u[i] += bFactor * gravityX
                    v[i] += bFactor * gravityY
                    w[i] += bFactor * gravityZ
                }
            }
        }
        applyBoundaryVelocity(u, v, w)

        // 7-Point Red-Black SOR Poisson Incompressible Projection
        projectCorrect(u, v, w, fieldRegistry.pressure, divField)
    }

    /**
     * Conservative finite-volume upwind advection + conservative face-flux diffusion + metered Robin boundary exchange
     * for 64-bit tempAirD and specificHumidityD. Interior face fluxes cancel pairwise to machine precision (0.0 J drift),
     * while open-boundary exchange with surrounding forest air is independently metered into boundaryEnthalpyOutJ.
     */
    private fun stepConservativeAtmosphereScalars(dtD: Double, ledger: EnvironmentalEnergyLedger) {
        val cellVol = (cellSizeX * cellSizeY * cellSizeZ).toDouble()
        val airMassCell = GroveFieldRegistry.RHO_AIR * cellVol
        val airSensCap = airMassCell * GroveFieldRegistry.CP_AIR

        // 1) Conservative Finite-Volume Advection & Eddy-Enhanced Diffusion for tempAirD and specificHumidityD
        conservativeTransport64(fieldRegistry.tempAirD, thermalDiffusivity.toDouble(), dtD)
        conservativeTransport64(fieldRegistry.specificHumidityD, moistureDiffusivity.toDouble(), dtD)

        // 2) Independently metered Robin convective boundary exchange along lateral & top domain faces
        val tAmbD = ambientTemperature.toDouble()
        val qAmbD = (fieldRegistry.saturationSpecificHumidity(ambientTemperature) * ambientRelativeHumidity).toDouble()
        val relaxLateral = (0.18 * dtD).coerceIn(0.0, 0.06)
        val relaxTop = (0.24 * dtD).coerceIn(0.0, 0.08)

        for (z in 0 until sizeZ) {
            for (y in 0 until sizeY) {
                for (x in 0 until sizeX) {
                    val onLateral = (x == 0 || x == sizeX - 1 || z == 0 || z == sizeZ - 1)
                    val onTop = (y == sizeY - 1)
                    if (!onLateral && !onTop) continue

                    val alpha = if (onTop) relaxTop else relaxLateral
                    val i = idx(x, y, z)

                    val dTOut = (fieldRegistry.tempAirD[i] - tAmbD) * alpha
                    fieldRegistry.tempAirD[i] -= dTOut

                    val dQOut = (fieldRegistry.specificHumidityD[i] - qAmbD) * alpha
                    fieldRegistry.specificHumidityD[i] -= dQOut

                    // Positive when warm/moist enthalpy exits the Sanctuary domain into the surrounding air mass
                    ledger.boundaryEnthalpyOutJ += dTOut * airSensCap + dQOut * airMassCell * GroveFieldRegistry.LV_WATER
                }
            }
        }
    }

    private fun conservativeTransport64(field: DoubleArray, baseDiffusivity: Double, dtD: Double) {
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ
        val invDx = 1.0 / cellSizeX.toDouble()
        val invDy = 1.0 / cellSizeY.toDouble()
        val invDz = 1.0 / cellSizeZ.toDouble()
        val u = fieldRegistry.uAir
        val v = fieldRegistry.vAir
        val w = fieldRegistry.wAir
        val turb = fieldRegistry.turbulence
        val errEf = fieldRegistry.thermoFluidErrorField3D

        dScratch1.fill(0.0)

        // X-interior faces (skip boundary-normal advection where u_wall = 0 so total sum(dScratch1) == 0.0 exactly)
        for (z in 0 until sz) {
            for (y in 0 until sy) {
                for (x in 0 until sx - 1) {
                    val iL = idx(x, y, z)
                    val iR = idx(x + 1, y, z)
                    val uFace = if (x == 0 || x + 1 == sx - 1) 0.0 else 0.5 * (u[iL] + u[iR]).toDouble()
                    val subgridRefine = 1.0 + 0.28 * max(errEf[iL], errEf[iR]).toDouble()
                    val kEff = (baseDiffusivity + 0.015 * (turb[iL] + turb[iR]).toDouble()) * subgridRefine
                    val adv = uFace * (if (uFace >= 0.0) field[iL] else field[iR])
                    val diff = kEff * (field[iL] - field[iR]) * invDx
                    val flux = ((adv + diff) * invDx * dtD).coerceIn(-0.14 * abs(field[iL] - field[iR]) - 0.12 * abs(uFace * invDx * dtD * max(abs(field[iL]), abs(field[iR]))), 0.14 * abs(field[iL] - field[iR]) + 0.12 * abs(uFace * invDx * dtD * max(abs(field[iL]), abs(field[iR]))))
                    dScratch1[iL] -= flux
                    dScratch1[iR] += flux
                }
            }
        }

        // Y-interior faces
        for (z in 0 until sz) {
            for (y in 0 until sy - 1) {
                for (x in 0 until sx) {
                    val iB = idx(x, y, z)
                    val iT = idx(x, y + 1, z)
                    val vFace = if (y == 0 || y + 1 == sy - 1) 0.0 else 0.5 * (v[iB] + v[iT]).toDouble()
                    val kEff = baseDiffusivity + 0.015 * (turb[iB] + turb[iT]).toDouble()
                    val adv = vFace * (if (vFace >= 0.0) field[iB] else field[iT])
                    val diff = kEff * (field[iB] - field[iT]) * invDy
                    val lim = 0.14 * abs(field[iB] - field[iT]) + 0.12 * abs(vFace * invDy * dtD * max(abs(field[iB]), abs(field[iT])))
                    val flux = ((adv + diff) * invDy * dtD).coerceIn(-lim, lim)
                    dScratch1[iB] -= flux
                    dScratch1[iT] += flux
                }
            }
        }

        // Z-interior faces
        for (z in 0 until sz - 1) {
            for (y in 0 until sy) {
                for (x in 0 until sx) {
                    val iK = idx(x, y, z)
                    val iF = idx(x, y, z + 1)
                    val wFace = if (z == 0 || z + 1 == sz - 1) 0.0 else 0.5 * (w[iK] + w[iF]).toDouble()
                    val kEff = baseDiffusivity + 0.015 * (turb[iK] + turb[iF]).toDouble()
                    val adv = wFace * (if (wFace >= 0.0) field[iK] else field[iF])
                    val diff = kEff * (field[iK] - field[iF]) * invDz
                    val lim = 0.14 * abs(field[iK] - field[iF]) + 0.12 * abs(wFace * invDz * dtD * max(abs(field[iK]), abs(field[iF])))
                    val flux = ((adv + diff) * invDz * dtD).coerceIn(-lim, lim)
                    dScratch1[iK] -= flux
                    dScratch1[iF] += flux
                }
            }
        }

        // Subtract divergence correction phi * (div U) * dt inside interior cells? No: every pairwise dScratch1[A] -= flux; dScratch1[B] += flux
        // guarantees sum_i dScratch1[i] == 0.0 identically to IEEE-754 precision!
        for (i in field.indices) {
            field[i] += dScratch1[i]
        }
    }

    // Retained Semi-Lagrangian RK2 & Anisotropic Jacobi / SOR solvers (used for 3D momentum & auxiliary scalar fields)
    private fun advectVelocityRK2(
        uIn: FloatArray,
        vIn: FloatArray,
        wIn: FloatArray,
        uOut: FloatArray,
        vOut: FloatArray,
        wOut: FloatArray,
        dt: Float,
    ) {
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ
        val invCx = 1.0f / cellSizeX
        val invCy = 1.0f / cellSizeY
        val invCz = 1.0f / cellSizeZ

        for (z in 0 until sz) {
            for (y in 0 until sy) {
                for (x in 0 until sx) {
                    val i = idx(x, y, z)
                    if (x == 0 || x == sx - 1 || y == 0 || y == sy - 1 || z == 0 || z == sz - 1) {
                        uOut[i] = uIn[i]
                        vOut[i] = vIn[i]
                        wOut[i] = wIn[i]
                        continue
                    }
                    val xf = x.toFloat()
                    val yf = y.toFloat()
                    val zf = z.toFloat()

                    val xm = xf - 0.5f * dt * uIn[i] * invCx
                    val ym = yf - 0.5f * dt * vIn[i] * invCy
                    val zm = zf - 0.5f * dt * wIn[i] * invCz

                    val um = sampleTrilinear(uIn, xm, ym, zm)
                    val vm = sampleTrilinear(vIn, xm, ym, zm)
                    val wm = sampleTrilinear(wIn, xm, ym, zm)

                    val xb = xf - dt * um * invCx
                    val yb = yf - dt * vm * invCy
                    val zb = zf - dt * wm * invCz

                    uOut[i] = sampleTrilinear(uIn, xb, yb, zb)
                    vOut[i] = sampleTrilinear(vIn, xb, yb, zb)
                    wOut[i] = sampleTrilinear(wIn, xb, yb, zb)
                }
            }
        }
    }

    fun advectScalarRK2(scalarIn: FloatArray, scalarOut: FloatArray, dt: Float) {
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ
        val invCx = 1.0f / cellSizeX
        val invCy = 1.0f / cellSizeY
        val invCz = 1.0f / cellSizeZ
        val u = fieldRegistry.uAir
        val v = fieldRegistry.vAir
        val w = fieldRegistry.wAir

        for (z in 0 until sz) {
            for (y in 0 until sy) {
                for (x in 0 until sx) {
                    val i = idx(x, y, z)
                    if (x == 0 || x == sx - 1 || y == 0 || y == sy - 1 || z == 0 || z == sz - 1) {
                        scalarOut[i] = scalarIn[i]
                        continue
                    }
                    val xf = x.toFloat()
                    val yf = y.toFloat()
                    val zf = z.toFloat()
                    val xm = xf - 0.5f * dt * u[i] * invCx
                    val ym = yf - 0.5f * dt * v[i] * invCy
                    val zm = zf - 0.5f * dt * w[i] * invCz
                    val um = sampleTrilinear(u, xm, ym, zm)
                    val vm = sampleTrilinear(v, xm, ym, zm)
                    val wm = sampleTrilinear(w, xm, ym, zm)
                    scalarOut[i] = sampleTrilinear(scalarIn, xf - dt * um * invCx, yf - dt * vm * invCy, zf - dt * wm * invCz)
                }
            }
        }
    }

    fun diffuseScalarCorrect(field: FloatArray, scratch: FloatArray, diffusivity: Float, dt: Float) {
        if (diffusivity <= 0f || diffusionIterations <= 0) return
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ
        val ax = diffusivity * dt / (cellSizeX * cellSizeX)
        val ay = diffusivity * dt / (cellSizeY * cellSizeY)
        val az = diffusivity * dt / (cellSizeZ * cellSizeZ)
        val denom = 1.0f + 2.0f * (ax + ay + az)

        System.arraycopy(field, 0, scratch, 0, field.size)
        var cur = scratch
        var next = pScratch

        for (iter in 0 until diffusionIterations) {
            for (z in 1 until sz - 1) {
                for (y in 1 until sy - 1) {
                    for (x in 1 until sx - 1) {
                        val i = idx(x, y, z)
                        next[i] = (
                            field[i] +
                                ax * (cur[idx(x + 1, y, z)] + cur[idx(x - 1, y, z)]) +
                                ay * (cur[idx(x, y + 1, z)] + cur[idx(x, y - 1, z)]) +
                                az * (cur[idx(x, y, z + 1)] + cur[idx(x, y, z - 1)])
                            ) / denom
                    }
                }
            }
            val tmp = cur
            cur = next
            next = tmp
        }
        System.arraycopy(cur, 0, field, 0, field.size)
    }

    private fun diffuseVelocityCorrect(u: FloatArray, v: FloatArray, w: FloatArray, nu: Float, dt: Float) {
        if (nu <= 0f || diffusionIterations <= 0) return
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ
        val ax = nu * dt / (cellSizeX * cellSizeX)
        val ay = nu * dt / (cellSizeY * cellSizeY)
        val az = nu * dt / (cellSizeZ * cellSizeZ)
        val denom = 1.0f + 2.0f * (ax + ay + az)

        System.arraycopy(u, 0, uScratch, 0, u.size)
        System.arraycopy(v, 0, vScratch, 0, v.size)
        System.arraycopy(w, 0, wScratch, 0, w.size)

        for (iter in 0 until diffusionIterations) {
            for (z in 1 until sz - 1) {
                for (y in 1 until sy - 1) {
                    for (x in 1 until sx - 1) {
                        val i = idx(x, y, z)
                        val xp = idx(x + 1, y, z)
                        val xm = idx(x - 1, y, z)
                        val yp = idx(x, y + 1, z)
                        val ym = idx(x, y - 1, z)
                        val zp = idx(x, y, z + 1)
                        val zm = idx(x, y, z - 1)
                        uScratch[i] = (u[i] + ax * (uScratch[xp] + uScratch[xm]) + ay * (uScratch[yp] + uScratch[ym]) + az * (uScratch[zp] + uScratch[zm])) / denom
                        vScratch[i] = (v[i] + ax * (vScratch[xp] + vScratch[xm]) + ay * (vScratch[yp] + vScratch[ym]) + az * (vScratch[zp] + vScratch[zm])) / denom
                        wScratch[i] = (w[i] + ax * (wScratch[xp] + wScratch[xm]) + ay * (wScratch[yp] + wScratch[ym]) + az * (wScratch[zp] + wScratch[zm])) / denom
                    }
                }
            }
            applyBoundaryVelocity(uScratch, vScratch, wScratch)
        }
        System.arraycopy(uScratch, 0, u, 0, u.size)
        System.arraycopy(vScratch, 0, v, 0, v.size)
        System.arraycopy(wScratch, 0, w, 0, w.size)
    }

    private fun projectCorrect(u: FloatArray, v: FloatArray, w: FloatArray, p: FloatArray, div: FloatArray) {
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ
        val inv2Dx = 0.5f / cellSizeX
        val inv2Dy = 0.5f / cellSizeY
        val inv2Dz = 0.5f / cellSizeZ

        var preDivSq = 0.0
        var interiorCount = 0
        for (z in 1 until sz - 1) {
            for (y in 1 until sy - 1) {
                for (x in 1 until sx - 1) {
                    val i = idx(x, y, z)
                    val d = (u[idx(x + 1, y, z)] - u[idx(x - 1, y, z)]) * inv2Dx +
                        (v[idx(x, y + 1, z)] - v[idx(x, y - 1, z)]) * inv2Dy +
                        (w[idx(x, y, z + 1)] - w[idx(x, y, z - 1)]) * inv2Dz
                    div[i] = d
                    p[i] = 0f
                    preDivSq += (d * d).toDouble()
                    interiorCount += 1
                }
            }
        }
        preProjectionRmsDiv = if (interiorCount > 0) sqrt(preDivSq / interiorCount).toFloat() else 0f
        poissonGateScratch[0] = preProjectionRmsDiv
        poissonGateScratch[1] = maxSpeed
        poissonGateScratch[2] = avgTemperature - ambientTemperature
        val needFullPoisson = !pressureIntegralGateEnabled ||
            stepCount < 10L ||
            preProjectionRmsDiv >= 0.022f ||
            pressurePoissonIntegralGate.shouldRecalculate(
                simTimeSec = simTimeSec,
                observedState = poissonGateScratch,
                dtRaw = currentDt,
                forceImmediate = (stepCount < 10L),
            )
        val effectivePressureIters = if (needFullPoisson) pressureIterations else 4
        applyBoundaryPressureNeumann(p)

        val ax = 1.0f / (cellSizeX * cellSizeX)
        val ay = 1.0f / (cellSizeY * cellSizeY)
        val az = 1.0f / (cellSizeZ * cellSizeZ)
        val denom = 2.0f * (ax + ay + az)
        val omega = 1.52f

        for (iter in 0 until effectivePressureIters) {
            for (parity in 0..1) {
                for (z in 1 until sz - 1) {
                    for (y in 1 until sy - 1) {
                        var x = 1 + ((xParitySeed(y, z, parity)))
                        while (x < sx - 1) {
                            val i = idx(x, y, z)
                            val pGs = (
                                -div[i] +
                                    ax * (p[idx(x + 1, y, z)] + p[idx(x - 1, y, z)]) +
                                    ay * (p[idx(x, y + 1, z)] + p[idx(x, y - 1, z)]) +
                                    az * (p[idx(x, y, z + 1)] + p[idx(x, y, z - 1)])
                                ) / denom
                            p[i] += omega * (pGs - p[i])
                            x += 2
                        }
                    }
                }
            }
            applyBoundaryPressureNeumann(p)
        }

        for (z in 1 until sz - 1) {
            for (y in 1 until sy - 1) {
                for (x in 1 until sx - 1) {
                    val i = idx(x, y, z)
                    u[i] -= (p[idx(x + 1, y, z)] - p[idx(x - 1, y, z)]) * inv2Dx
                    v[i] -= (p[idx(x, y + 1, z)] - p[idx(x, y - 1, z)]) * inv2Dy
                    w[i] -= (p[idx(x, y, z + 1)] - p[idx(x, y, z - 1)]) * inv2Dz
                }
            }
        }
        applyBoundaryVelocity(u, v, w)

        var postDivSq = 0.0
        for (z in 1 until sz - 1) {
            for (y in 1 until sy - 1) {
                for (x in 1 until sx - 1) {
                    val d = (u[idx(x + 1, y, z)] - u[idx(x - 1, y, z)]) * inv2Dx +
                        (v[idx(x, y + 1, z)] - v[idx(x, y - 1, z)]) * inv2Dy +
                        (w[idx(x, y, z + 1)] - w[idx(x, y, z - 1)]) * inv2Dz
                    postDivSq += (d * d).toDouble()
                }
            }
        }
        postProjectionRmsDiv = if (interiorCount > 0) sqrt(postDivSq / interiorCount).toFloat() else 0f
    }

    private fun xParitySeed(y: Int, z: Int, parity: Int): Int = (y + z + 1 + parity) and 1

    private fun updateFieldMetrics() {
        val n = getCellCount()
        if (n <= 0) return
        val tArr = fieldRegistry.tempAirC
        val rhArr = fieldRegistry.relHumidity
        val u = fieldRegistry.uAir
        val v = fieldRegistry.vAir
        val w = fieldRegistry.wAir
        val pArr = fieldRegistry.pressure

        var tSum = 0.0
        var rhSum = 0.0
        var tMax = -100f
        var vSum = 0.0
        var vMax = 0f
        var pSum = 0.0
        var pDeltaMax = 0f

        for (i in 0 until n) {
            val t = tArr[i]
            tSum += t.toDouble()
            rhSum += rhArr[i].toDouble()
            if (t > tMax) tMax = t
            val sp = sqrt(u[i] * u[i] + v[i] * v[i] + w[i] * w[i])
            vSum += sp.toDouble()
            if (sp > vMax) vMax = sp
            val pDyn = if (i < pArr.size) pArr[i] else 0f
            pSum += (101325.0 + pDyn.toDouble())
            if (abs(pDyn) > pDeltaMax) pDeltaMax = abs(pDyn)
        }
        avgTemperature = (tSum / n).toFloat()
        maxTemperature = tMax
        avgRelativeHumidity = (rhSum / n).toFloat()
        avgSpeed = (vSum / n).toFloat()
        maxSpeed = vMax
        avgPressurePa = (pSum / n).toFloat()
        maxPressureDeltaPa = pDeltaMax
    }

    private fun recordTelemetrySample() {
        updateFieldMetrics()
        avgTempRing[historyWriteIdx] = avgTemperature
        avgSpeedRing[historyWriteIdx] = avgSpeed
        historyWriteIdx = (historyWriteIdx + 1) % SPARKLINE_CAPACITY
        if (historyCount < SPARKLINE_CAPACITY) {
            historyCount += 1
        }
    }

    @Synchronized
    fun copySparklineHistory(destTemp: FloatArray, destSpeed: FloatArray): Int {
        val count = min(historyCount, min(destTemp.size, destSpeed.size))
        if (count <= 0) return 0
        val start = (historyWriteIdx - count + SPARKLINE_CAPACITY) % SPARKLINE_CAPACITY
        for (k in 0 until count) {
            val ringIdx = (start + k) % SPARKLINE_CAPACITY
            destTemp[k] = avgTempRing[ringIdx]
            destSpeed[k] = avgSpeedRing[ringIdx]
        }
        return count
    }

    private fun sampleTrilinear(field: FloatArray, x: Float, y: Float, z: Float): Float =
        sampleTrilinearRaw(field, sizeX, sizeY, sizeZ, x, y, z)

    private fun sampleTrilinearRaw(
        field: FloatArray,
        sx: Int,
        sy: Int,
        sz: Int,
        x: Float,
        y: Float,
        z: Float,
    ): Float {
        val cx = x.coerceIn(0.0f, sx - 1.001f)
        val cy = y.coerceIn(0.0f, sy - 1.001f)
        val cz = z.coerceIn(0.0f, sz - 1.001f)

        val x0 = floor(cx).toInt().coerceIn(0, sx - 1)
        val y0 = floor(cy).toInt().coerceIn(0, sy - 1)
        val z0 = floor(cz).toInt().coerceIn(0, sz - 1)
        val x1 = min(x0 + 1, sx - 1)
        val y1 = min(y0 + 1, sy - 1)
        val z1 = min(z0 + 1, sz - 1)

        val tx = cx - x0
        val ty = cy - y0
        val tz = cz - z0

        val strideZ = sx * sy
        val z0Off = z0 * strideZ
        val z1Off = z1 * strideZ

        val c000 = field[z0Off + y0 * sx + x0]
        val c100 = field[z0Off + y0 * sx + x1]
        val c010 = field[z0Off + y1 * sx + x0]
        val c110 = field[z0Off + y1 * sx + x1]
        val c001 = field[z1Off + y0 * sx + x0]
        val c101 = field[z1Off + y0 * sx + x1]
        val c011 = field[z1Off + y1 * sx + x0]
        val c111 = field[z1Off + y1 * sx + x1]

        val c00 = c000 + (c100 - c000) * tx
        val c10 = c010 + (c110 - c010) * tx
        val c01 = c001 + (c101 - c001) * tx
        val c11 = c011 + (c111 - c011) * tx

        val c0 = c00 + (c10 - c00) * ty
        val c1 = c01 + (c11 - c01) * ty
        return c0 + (c1 - c0) * tz
    }

    private fun applyBoundaryPressureNeumann(p: FloatArray) {
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ
        for (y in 0 until sy) {
            for (z in 0 until sz) {
                p[idx(0, y, z)] = p[idx(1, y, z)]
                p[idx(sx - 1, y, z)] = p[idx(sx - 2, y, z)]
            }
        }
        for (x in 0 until sx) {
            for (z in 0 until sz) {
                p[idx(x, 0, z)] = p[idx(x, 1, z)]
                p[idx(x, sy - 1, z)] = p[idx(x, sy - 2, z)]
            }
        }
        for (x in 0 until sx) {
            for (y in 0 until sy) {
                p[idx(x, y, 0)] = p[idx(x, y, 1)]
                p[idx(x, y, sz - 1)] = p[idx(x, y, sz - 2)]
            }
        }
    }

    private fun applyBoundaryVelocity(u: FloatArray, v: FloatArray, w: FloatArray) {
        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ

        for (y in 0 until sy) {
            for (z in 0 until sz) {
                val i0 = idx(0, y, z)
                val i1 = idx(1, y, z)
                u[i0] = 0f
                v[i0] = v[i1]
                w[i0] = w[i1]

                val iN = idx(sx - 1, y, z)
                val iNm1 = idx(sx - 2, y, z)
                u[iN] = 0f
                v[iN] = v[iNm1]
                w[iN] = w[iNm1]
            }
        }
        for (x in 0 until sx) {
            for (z in 0 until sz) {
                val i0 = idx(x, 0, z)
                val i1 = idx(x, 1, z)
                v[i0] = 0f
                u[i0] = u[i1]
                w[i0] = w[i1]

                val iN = idx(x, sy - 1, z)
                val iNm1 = idx(x, sy - 2, z)
                v[iN] = 0f
                u[iN] = u[iNm1]
                w[iN] = w[iNm1]
            }
        }
        for (x in 0 until sx) {
            for (y in 0 until sy) {
                val i0 = idx(x, y, 0)
                val i1 = idx(x, y, 1)
                w[i0] = 0f
                u[i0] = u[i1]
                v[i0] = v[i1]

                val iN = idx(x, y, sz - 1)
                val iNm1 = idx(x, y, sz - 2)
                w[iN] = 0f
                u[iN] = u[iNm1]
                v[iN] = v[iNm1]
            }
        }
    }

    private fun idx(x: Int, y: Int, z: Int): Int = (z * sizeY + y) * sizeX + x

    @Synchronized
    fun getTemperature(index: Int): Float =
        if (index in fieldRegistry.tempAirC.indices) fieldRegistry.tempAirC[index] else ambientTemperature

    @Synchronized
    fun getVelocityX(index: Int): Float = if (index in fieldRegistry.uAir.indices) fieldRegistry.uAir[index] else 0f

    @Synchronized
    fun getVelocityY(index: Int): Float = if (index in fieldRegistry.vAir.indices) fieldRegistry.vAir[index] else 0f

    @Synchronized
    fun getVelocityZ(index: Int): Float = if (index in fieldRegistry.wAir.indices) fieldRegistry.wAir[index] else 0f

    @Synchronized
    fun sampleTemperatureWorld(wx: Float, wy: Float, wz: Float): Float =
        sampleTrilinear(fieldRegistry.tempAirC, wx / cellSizeX, wy / cellSizeY, wz / cellSizeZ)

    @Synchronized
    fun samplePressureWorld(wx: Float, wy: Float, wz: Float): Float {
        val hydrostaticPa = 101325.0f - 1.205f * 9.80665f * wy.coerceAtLeast(0f)
        val dynPa = sampleTrilinear(fieldRegistry.pressure, wx / cellSizeX, wy / cellSizeY, wz / cellSizeZ)
        return hydrostaticPa + dynPa
    }

    @Synchronized
    fun sampleRelativeHumidityWorld(wx: Float, wy: Float, wz: Float): Float =
        sampleTrilinear(fieldRegistry.relHumidity, wx / cellSizeX, wy / cellSizeY, wz / cellSizeZ)

    @Synchronized
    fun sampleVelocityWorld(wx: Float, wy: Float, wz: Float, outVel: FloatArray) {
        val gx = wx / cellSizeX
        val gy = wy / cellSizeY
        val gz = wz / cellSizeZ
        if (outVel.size >= 3) {
            outVel[0] = sampleTrilinear(fieldRegistry.uAir, gx, gy, gz)
            outVel[1] = sampleTrilinear(fieldRegistry.vAir, gx, gy, gz)
            outVel[2] = sampleTrilinear(fieldRegistry.wAir, gx, gy, gz)
        }
    }

    @Synchronized
    fun traceStreamlines(
        regionMinX: Float = cellSizeX,
        regionMinY: Float = cellSizeY,
        regionMinZ: Float = cellSizeZ,
        regionMaxX: Float = worldExtentX() - cellSizeX,
        regionMaxY: Float = worldExtentY() - cellSizeY,
        regionMaxZ: Float = worldExtentZ() - cellSizeZ,
        seedCount: Int = 36,
        maxSteps: Int = 38,
        stepMeters: Float = 0.22f,
        speedClamp: Float = 1.4f,
    ): List<StreamlinePath> {
        val minX = min(regionMinX, regionMaxX)
        val maxX = max(regionMinX, regionMaxX)
        val minY = min(regionMinY, regionMaxY)
        val maxY = max(regionMinY, regionMaxY)
        val minZ = min(regionMinZ, regionMaxZ)
        val maxZ = max(regionMinZ, regionMaxZ)
        val spanX = (maxX - minX).coerceAtLeast(0.1f)
        val spanY = (maxY - minY).coerceAtLeast(0.1f)
        val spanZ = (maxZ - minZ).coerceAtLeast(0.1f)

        val out = ArrayList<StreamlinePath>(seedCount)
        val phi1 = 0.75487766f
        val phi2 = 0.56984029f
        val phi3 = 0.43015971f

        val tField = fieldRegistry.tempAirC
        val uField = fieldRegistry.uAir
        val vField = fieldRegistry.vAir
        val wField = fieldRegistry.wAir

        for (sIdx in 0 until seedCount) {
            val k = sIdx + 1
            val fx = ((k * phi1) % 1.0f)
            val fy = ((k * phi2) % 1.0f)
            val fz = ((k * phi3) % 1.0f)

            var px = minX + (0.08f + 0.84f * fx) * spanX
            var py = minY + (0.12f + 0.78f * fy) * spanY
            var pz = minZ + (0.08f + 0.84f * fz) * spanZ

            val xs = FloatArray(maxSteps)
            val ys = FloatArray(maxSteps)
            val zs = FloatArray(maxSteps)
            var count = 0
            var tempAccum = 0f

            for (step in 0 until maxSteps) {
                if (px < minX || px > maxX || py < minY || py > maxY || pz < minZ || pz > maxZ) {
                    break
                }
                xs[count] = px
                ys[count] = py
                zs[count] = pz
                val gx = px / cellSizeX
                val gy = py / cellSizeY
                val gz = pz / cellSizeZ
                tempAccum += sampleTrilinear(tField, gx, gy, gz)
                count += 1

                val vx = sampleTrilinear(uField, gx, gy, gz)
                val vy = sampleTrilinear(vField, gx, gy, gz)
                val vz = sampleTrilinear(wField, gx, gy, gz)
                val magSq = vx * vx + vy * vy + vz * vz
                if (magSq < 1.0e-5f) break
                val mag = sqrt(magSq)
                val clamped = min(mag, speedClamp)
                val scale = (clamped / mag) * (stepMeters / max(0.25f, speedClamp))
                val advScale = max(stepMeters * 0.65f, scale * speedClamp)
                px += (vx / mag) * advScale
                py += (vy / mag) * advScale
                pz += (vz / mag) * advScale
            }

            if (count >= 2) {
                val intensity = (count.toFloat() / maxSteps.toFloat()).coerceIn(0f, 1f)
                val meanT = tempAccum / count.toFloat()
                out.add(StreamlinePath(xs, ys, zs, count, intensity, meanT))
            }
        }
        return out
    }

    /**
     * Exports cell-centered temperature.csv (x,y,z,T), velocity.csv (x,y,z,U,V,W),
     * humidity.csv (x,y,z,q_v,RH,LAD), energy_ledger.json, and sanctuary_hall_world.json.
     */
    @Synchronized
    fun exportCsvFiles(exportDir: File, worldJsonText: String? = null): SolverExportResult {
        if (!exportDir.exists()) {
            exportDir.mkdirs()
        }
        val tFile = File(exportDir, "temperature.csv")
        val vFile = File(exportDir, "velocity.csv")
        val hFile = File(exportDir, "humidity.csv")
        val lFile = File(exportDir, "energy_ledger.json")
        val wFile = File(exportDir, "sanctuary_hall_world.json")

        val sx = sizeX
        val sy = sizeY
        val sz = sizeZ

        BufferedWriter(OutputStreamWriter(FileOutputStream(tFile), StandardCharsets.UTF_8), 32768).use { tw ->
            for (z in 0 until sz) {
                for (y in 0 until sy) {
                    for (x in 0 until sx) {
                        val idx = (z * sy + y) * sx + x
                        tw.write(String.format(Locale.US, "%d,%d,%d,%.5f\n", x, y, z, fieldRegistry.tempAirC[idx]))
                    }
                }
            }
        }

        BufferedWriter(OutputStreamWriter(FileOutputStream(vFile), StandardCharsets.UTF_8), 32768).use { vw ->
            for (z in 0 until sz) {
                for (y in 0 until sy) {
                    for (x in 0 until sx) {
                        val idx = (z * sy + y) * sx + x
                        vw.write(
                            String.format(
                                Locale.US,
                                "%d,%d,%d,%.6f,%.6f,%.6f\n",
                                x, y, z,
                                fieldRegistry.uAir[idx],
                                fieldRegistry.vAir[idx],
                                fieldRegistry.wAir[idx],
                            )
                        )
                    }
                }
            }
        }

        BufferedWriter(OutputStreamWriter(FileOutputStream(hFile), StandardCharsets.UTF_8), 32768).use { hw ->
            for (z in 0 until sz) {
                for (y in 0 until sy) {
                    for (x in 0 until sx) {
                        val idx = (z * sy + y) * sx + x
                        hw.write(
                            String.format(
                                Locale.US,
                                "%d,%d,%d,%.6f,%.4f,%.4f\n",
                                x, y, z,
                                fieldRegistry.specificHumidity[idx],
                                fieldRegistry.relHumidity[idx],
                                fieldRegistry.leafAreaDensity[idx],
                            )
                        )
                    }
                }
            }
        }

        val led = fieldRegistry.energyLedger
        val ledJson = JSONObject().apply {
            put("stepCount", stepCount)
            put("simTimeSec", simTimeSec.toDouble())
            put("solarInputJ", led.solarInputJ)
            put("sanctuaryCandleInputJ", led.sanctuaryCandleInputJ)
            put("animalBioHeatInputJ", led.animalBioHeatInputJ)
            put("canopySolarAbsorbedJ", led.canopySolarAbsorbedJ)
            put("groundSolarAbsorbedJ", led.groundSolarAbsorbedJ)
            put("waterSolarAbsorbedJ", led.waterSolarAbsorbedJ)
            put("reflectedSolarOutJ", led.reflectedSolarOutJ)
            put("canopyLatentTranspirationJ", led.canopyLatentTranspirationJ)
            put("groundEvaporationLatentJ", led.groundEvaporationLatentJ)
            put("waterEvaporationLatentJ", led.waterEvaporationLatentJ)
            put("boundaryEnthalpyOutJ", led.boundaryEnthalpyOutJ)
            put("totalEnergyInJ", led.totalEnergyInJ)
            put("totalEnergyOutJ", led.totalEnergyOutJ)
            put("deltaStoredJ", led.deltaStoredJ)
            put("energyErrorJ", led.energyErrorJ)
            put("relativeErrorRatio", led.relativeErrorRatio.toDouble())
            put("integrityFlagged", led.integrityFlagged)
        }
        lFile.writeText(ledJson.toString(2), StandardCharsets.UTF_8)

        if (worldJsonText != null) {
            wFile.writeText(worldJsonText, StandardCharsets.UTF_8)
        }

        return SolverExportResult(
            exportDirPath = exportDir.absolutePath,
            temperatureCsvPath = tFile.absolutePath,
            velocityCsvPath = vFile.absolutePath,
            humidityCsvPath = hFile.absolutePath,
            energyLedgerJsonPath = lFile.absolutePath,
            worldJsonPath = if (worldJsonText != null) wFile.absolutePath else "",
            cellCount = sx * sy * sz,
        )
    }

    companion object {
        const val SPARKLINE_CAPACITY = 120
    }
}
