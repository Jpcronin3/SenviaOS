package com.senvia.workspace.grove

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Per-timestep physical energy conservation & simulation-integrity ledger (Joules).
 * Tracks energy partitioning across Solar Input, Canopy, Ground/Soil, Water Reservoir,
 * Sanctuary Objects (Candle Lantern), and Phase-Change Latent Heat (Q_latent = m_dot * L_v),
 * auditing E_error = E_in - E_out - dE_stored against actual volume-integrated stored energy.
 */
class EnvironmentalEnergyLedger {
    // Inputs during current step (Joules)
    var solarInputJ: Double = 0.0
    var sanctuaryCandleInputJ: Double = 0.0
    var animalBioHeatInputJ: Double = 0.0

    // Solar partitioning
    var canopySolarAbsorbedJ: Double = 0.0
    var groundSolarAbsorbedJ: Double = 0.0
    var waterSolarAbsorbedJ: Double = 0.0
    var reflectedSolarOutJ: Double = 0.0

    // Internal & phase-change transfer diagnostics (Joules)
    var canopySensibleToAirJ: Double = 0.0
    var canopyLatentTranspirationJ: Double = 0.0
    var canopyLongwaveOutJ: Double = 0.0

    var groundSoilConductionJ: Double = 0.0
    var groundEvaporationLatentJ: Double = 0.0
    var groundConvectionToAirJ: Double = 0.0
    var groundLongwaveOutJ: Double = 0.0

    var waterThermalStorageDeltaJ: Double = 0.0
    var waterEvaporationLatentJ: Double = 0.0
    var waterConvectionToAirJ: Double = 0.0
    var waterLongwaveOutJ: Double = 0.0

    var dewCondensationLatentReleasedJ: Double = 0.0
    var boundaryEnthalpyOutJ: Double = 0.0

    // Audited totals (Joules)
    var totalEnergyInJ: Double = 0.0
        private set
    var totalEnergyOutJ: Double = 0.0
        private set
    var prevTotalStoredJ: Double = 0.0
        private set
    var currentTotalStoredJ: Double = 0.0
        private set
    var deltaStoredJ: Double = 0.0
        private set
    var energyErrorJ: Double = 0.0
        private set
    var cumulativeErrorJ: Double = 0.0
        private set
    var relativeErrorRatio: Float = 0.0f
        private set
    var integrityFlagged: Boolean = false
        private set
    var initializedBaseline: Boolean = false
        private set

    private val errorHistoryRing = FloatArray(120)
    private var errWriteIdx: Int = 0
    private var errCount: Int = 0

    fun beginStep(baselineStoredJ: Double) {
        prevTotalStoredJ = baselineStoredJ
        if (!initializedBaseline) {
            currentTotalStoredJ = baselineStoredJ
            initializedBaseline = true
        }
        solarInputJ = 0.0
        sanctuaryCandleInputJ = 0.0
        animalBioHeatInputJ = 0.0
        canopySolarAbsorbedJ = 0.0
        groundSolarAbsorbedJ = 0.0
        waterSolarAbsorbedJ = 0.0
        reflectedSolarOutJ = 0.0
        canopySensibleToAirJ = 0.0
        canopyLatentTranspirationJ = 0.0
        canopyLongwaveOutJ = 0.0
        groundSoilConductionJ = 0.0
        groundEvaporationLatentJ = 0.0
        groundConvectionToAirJ = 0.0
        groundLongwaveOutJ = 0.0
        waterThermalStorageDeltaJ = 0.0
        waterEvaporationLatentJ = 0.0
        waterConvectionToAirJ = 0.0
        waterLongwaveOutJ = 0.0
        dewCondensationLatentReleasedJ = 0.0
        boundaryEnthalpyOutJ = 0.0
    }

    fun resetBaseline(storedJ: Double) {
        prevTotalStoredJ = storedJ
        currentTotalStoredJ = storedJ
        deltaStoredJ = 0.0
        energyErrorJ = 0.0
        cumulativeErrorJ = 0.0
        relativeErrorRatio = 0.0f
        integrityFlagged = false
        initializedBaseline = true
        errCount = 0
        errWriteIdx = 0
    }

    fun commitStep(newStoredJ: Double) {
        currentTotalStoredJ = newStoredJ
        deltaStoredJ = currentTotalStoredJ - prevTotalStoredJ
        totalEnergyInJ = solarInputJ + sanctuaryCandleInputJ + animalBioHeatInputJ
        totalEnergyOutJ =
            reflectedSolarOutJ +
                canopyLongwaveOutJ +
                groundLongwaveOutJ +
                waterLongwaveOutJ +
                boundaryEnthalpyOutJ

        // Core Simulation-Integrity Equation: E_error = E_in - E_out - dE_stored
        energyErrorJ = totalEnergyInJ - totalEnergyOutJ - deltaStoredJ
        cumulativeErrorJ += energyErrorJ

        val denom = max(25.0, abs(totalEnergyInJ) + abs(totalEnergyOutJ) + abs(deltaStoredJ))
        relativeErrorRatio = (abs(energyErrorJ) / denom).toFloat()
        // Flag if unbudgeted energy drift exceeds 2.5% of active step energy flux
        integrityFlagged = relativeErrorRatio > 0.025f

        errorHistoryRing[errWriteIdx] = relativeErrorRatio
        errWriteIdx = (errWriteIdx + 1) % errorHistoryRing.size
        if (errCount < errorHistoryRing.size) errCount += 1
    }

    fun totalLatentFluxJ(): Double =
        canopyLatentTranspirationJ + groundEvaporationLatentJ + waterEvaporationLatentJ

    fun formatCompactLine(): String =
        String.format(
            Locale.US,
            "LEDGER [%s] E_in=%.0fJ (Sun %.0f + Candle %.1f + Fauna %+.1f) • E_out=%.0fJ • dE=%+.0fJ • E_err=%+.2fJ (%.2f%%) • Q_lat=%.0fJ",
            if (integrityFlagged) "BUDGET-FLAG!" else "INTEGRITY-OK",
            totalEnergyInJ,
            solarInputJ,
            sanctuaryCandleInputJ,
            animalBioHeatInputJ,
            totalEnergyOutJ,
            deltaStoredJ,
            energyErrorJ,
            relativeErrorRatio * 100f,
            totalLatentFluxJ(),
        )
}

/**
 * Common physical substrate (Field Registry) through which PhysicsSolver, ThermoFluidSolver,
 * FractalGrowthSolver, and EcologySolver communicate without direct solver-to-solver coupling.
 *
 * Hosts the 6 interacting physical fields:
 * 1. Atmosphere: U, V, W, P, T_air, specificHumidity q_v, relativeHumidity RH, turbulence k_turb
 * 2. Porous Canopy: leafAreaDensity LAD, Darcy-Forchheimer permeability/drag, T_leaf, transpirationRate, solarInterception
 * 3. Terrain & Subsurface Soil: terrainElevation, T_surface, 4-layer T_soil, soilMoisture W, nutrients N, rockResistance R, k_soil
 * 4. Water Thermal Reservoir: waterDepth h_w, T_water, pond/stream flow (u_w, w_w)
 * 5. Radiation: lightAvailable3D (Beer-Lambert attenuated), canopyShadow2D, absorbedGroundSolarW
 * 6. Phase-Change / Moisture: latentCoolingWPerM3 (Q_latent = m_dot * L_v), surfaceEvapKgPerM2S
 */
class GroveFieldRegistry(
    sizeXIn: Int = 24,
    sizeYIn: Int = 16,
    sizeZIn: Int = 24,
    cellXIn: Float = 2.45f,
    cellYIn: Float = 1.25f,
    cellZIn: Float = 2.45f,
) {
    var sizeX: Int = sizeXIn.coerceIn(8, 48)
        private set
    var sizeY: Int = sizeYIn.coerceIn(8, 48)
        private set
    var sizeZ: Int = sizeZIn.coerceIn(8, 48)
        private set

    var cellSizeX: Float = cellXIn.coerceIn(0.08f, 4.50f)
        private set
    var cellSizeY: Float = cellYIn.coerceIn(0.08f, 4.50f)
        private set
    var cellSizeZ: Float = cellZIn.coerceIn(0.08f, 4.50f)
        private set

    val soilLayers: Int = 4
    val soilLayerThicknessM: Float = 0.32f

    // 1. Atmosphere 3D fields (size = sizeX * sizeY * sizeZ)
    var uAir = FloatArray(cellCount3D())
    var vAir = FloatArray(cellCount3D())
    var wAir = FloatArray(cellCount3D())
    var pressure = FloatArray(cellCount3D())
    var tempAirC = FloatArray(cellCount3D())
    var specificHumidity = FloatArray(cellCount3D()) // kg_vapor / kg_air
    var relHumidity = FloatArray(cellCount3D())      // [0..1]
    var turbulence = FloatArray(cellCount3D())

    // 2. Porous Canopy 3D fields
    var leafAreaDensity = FloatArray(cellCount3D())  // m^2 / m^3
    var canopyDragCoeff = FloatArray(cellCount3D())  // Cd * LAD (1/m)
    var tempLeafC = FloatArray(cellCount3D())
    var transpirationRate = FloatArray(cellCount3D()) // kg / (m^3 * s)
    var canopySolarIntercept = FloatArray(cellCount3D())

    // 3. Terrain & Multi-Layer Subsurface Soil (2D = sizeX * sizeZ; 3D soil = sizeX * soilLayers * sizeZ)
    var terrainElevationM = FloatArray(cellCount2D())
    var tempSurfaceC = FloatArray(cellCount2D())
    var soilConductivity = FloatArray(cellCount2D())
    var surfaceAlbedo = FloatArray(cellCount2D())
    var tempSoilC = FloatArray(soilCellCount())
    var soilMoistureW = FloatArray(soilCellCount())   // [0..1]
    var soilNutrientsN = FloatArray(soilCellCount())  // [0..1]
    var rockResistanceR = FloatArray(soilCellCount()) // [0..1]

    // 4. Water Thermal Reservoir (2D = sizeX * sizeZ)
    var waterDepthM = FloatArray(cellCount2D())
    var tempWaterC = FloatArray(cellCount2D())
    var waterVelX = FloatArray(cellCount2D())
    var waterVelZ = FloatArray(cellCount2D())

    // 5. Radiation & Light Availability Field
    var lightAvailable3D = FloatArray(cellCount3D()) // W / m^2
    var canopyShadow2D = FloatArray(cellCount2D())   // 0 = full sun, 1 = deep shade
    var absorbedGroundSolarW = FloatArray(cellCount2D())

    // 6. Phase-Change & Mechanical Stress Auxiliary Fields
    var latentCoolingWPerM3 = FloatArray(cellCount3D()) // Q_latent = m_dot * L_v
    var surfaceEvapKgPerM2S = FloatArray(cellCount2D())
    var mechanicalStressPa = FloatArray(cellCount2D())
    var soilFootfallCompactionPa = FloatArray(cellCount2D())
    var thermoFluidErrorField3D = FloatArray(cellCount3D())
    var thermoFluidColumnMaxError2D = FloatArray(cellCount2D())
    var pendingAnimalBioHeatJ: Double = 0.0
    private var savedCanopyMeanTempC: Double = 17.5

    // 64-bit IEEE-754 thermodynamic state backing arrays so high-heat-capacity soil & pond reservoirs
    // suffer zero Float32 mantissa quantization noise when auditing EnvironmentalEnergyLedger.
    var tempAirD = DoubleArray(cellCount3D())
    var specificHumidityD = DoubleArray(cellCount3D())
    var tempLeafD = DoubleArray(cellCount3D())
    var tempSoilD = DoubleArray(soilCellCount())
    var tempWaterD = DoubleArray(cellCount2D())

    val energyLedger = EnvironmentalEnergyLedger()

    init {
        initializeSanctuaryTopographyAndSubstrates(ambientTempC = 17.5f)
    }

    fun cellCount3D(): Int = sizeX * sizeY * sizeZ
    fun cellCount2D(): Int = sizeX * sizeZ
    fun soilCellCount(): Int = sizeX * soilLayers * sizeZ

    fun worldExtentX(): Float = sizeX * cellSizeX
    fun worldExtentY(): Float = sizeY * cellSizeY
    fun worldExtentZ(): Float = sizeZ * cellSizeZ

    fun idx3D(x: Int, y: Int, z: Int): Int = (z * sizeY + y) * sizeX + x
    fun idx2D(x: Int, z: Int): Int = z * sizeX + x
    fun idxSoil(x: Int, depthIdx: Int, z: Int): Int = (z * soilLayers + depthIdx) * sizeX + x

    fun resizeBuffers(nx: Int, ny: Int, nz: Int, dx: Float, dy: Float, dz: Float, ambientTempC: Float) {
        sizeX = nx.coerceIn(8, 48)
        sizeY = ny.coerceIn(8, 48)
        sizeZ = nz.coerceIn(8, 48)
        cellSizeX = dx.coerceIn(0.08f, 4.50f)
        cellSizeY = dy.coerceIn(0.08f, 4.50f)
        cellSizeZ = dz.coerceIn(0.08f, 4.50f)

        val n3 = cellCount3D()
        val n2 = cellCount2D()
        val ns = soilCellCount()

        uAir = FloatArray(n3)
        vAir = FloatArray(n3)
        wAir = FloatArray(n3)
        pressure = FloatArray(n3)
        tempAirC = FloatArray(n3)
        specificHumidity = FloatArray(n3)
        relHumidity = FloatArray(n3)
        turbulence = FloatArray(n3)

        leafAreaDensity = FloatArray(n3)
        canopyDragCoeff = FloatArray(n3)
        tempLeafC = FloatArray(n3)
        transpirationRate = FloatArray(n3)
        canopySolarIntercept = FloatArray(n3)

        terrainElevationM = FloatArray(n2)
        tempSurfaceC = FloatArray(n2)
        soilConductivity = FloatArray(n2)
        surfaceAlbedo = FloatArray(n2)
        tempSoilC = FloatArray(ns)
        soilMoistureW = FloatArray(ns)
        soilNutrientsN = FloatArray(ns)
        rockResistanceR = FloatArray(ns)

        waterDepthM = FloatArray(n2)
        tempWaterC = FloatArray(n2)
        waterVelX = FloatArray(n2)
        waterVelZ = FloatArray(n2)

        lightAvailable3D = FloatArray(n3)
        canopyShadow2D = FloatArray(n2)
        absorbedGroundSolarW = FloatArray(n2)

        latentCoolingWPerM3 = FloatArray(n3)
        surfaceEvapKgPerM2S = FloatArray(n2)
        mechanicalStressPa = FloatArray(n2)
        soilFootfallCompactionPa = FloatArray(n2)
        thermoFluidErrorField3D = FloatArray(n3)
        thermoFluidColumnMaxError2D = FloatArray(n2)
        pendingAnimalBioHeatJ = 0.0

        tempAirD = DoubleArray(n3)
        specificHumidityD = DoubleArray(n3)
        tempLeafD = DoubleArray(n3)
        tempSoilD = DoubleArray(ns)
        tempWaterD = DoubleArray(n2)

        initializeSanctuaryTopographyAndSubstrates(ambientTempC)
    }

    /**
     * Sculpts four distinct topographic & hydrological landforms so microclimates emerge physically
     * rather than being assigned:
     * - Northwest: Shaded Pond Hollow (low basin with standing pond water + spring stream)
     * - South-Central: Open Sunlit Clearing (flat meadow loam)
     * - East-Northeast: Windward Basalt Ridge (elevated rocky ridge)
     * - Southwest: Sanctuary Stone Alcove (stone pedestal for the Sanctuary Candle Lantern & Autumn Gourd)
     */
    fun initializeSanctuaryTopographyAndSubstrates(ambientTempC: Float) {
        val wx = worldExtentX()
        val wz = worldExtentZ()

        val pondCx = wx * 0.26f
        val pondCz = wz * 0.27f
        val ridgeCx = wx * 0.78f
        val ridgeCz = wz * 0.28f
        val alcoveCx = wx * 0.24f
        val alcoveCz = wz * 0.76f

        val rPondScale = max(1.2f, wx * wz * 0.045f)
        val rRidgeScale = max(1.4f, wx * wz * 0.055f)
        val rAlcoveScale = max(1.0f, wx * wz * 0.032f)

        for (z in 0 until sizeZ) {
            val wzPos = (z + 0.5f) * cellSizeZ
            for (x in 0 until sizeX) {
                val wxPos = (x + 0.5f) * cellSizeX
                val i2 = idx2D(x, z)

                val dPond2 = (wxPos - pondCx) * (wxPos - pondCx) + (wzPos - pondCz) * (wzPos - pondCz)
                val dRidge2 = (wxPos - ridgeCx) * (wxPos - ridgeCx) + (wzPos - ridgeCz) * (wzPos - ridgeCz)
                val dAlcove2 = (wxPos - alcoveCx) * (wxPos - alcoveCx) + (wzPos - alcoveCz) * (wzPos - alcoveCz)

                val dKnoll2 = (wxPos - wx * 0.60f) * (wxPos - wx * 0.60f) + (wzPos - wz * 0.66f) * (wzPos - wz * 0.66f)
                val hollowDip = -0.82f * exp(-dPond2 / rPondScale)
                val ridgeRise = 1.78f * exp(-dRidge2 / rRidgeScale)
                val meadowKnoll = 0.38f * exp(-dKnoll2 / max(2.0f, wx * wz * 0.048f))
                val alcoveTerrace = 0.32f * exp(-dAlcove2 / rAlcoveScale)
                val gentleRoll = 0.12f * sin(wxPos * 0.24f) * cos(wzPos * 0.21f) + 0.05f * cos((wxPos + wzPos) * 0.44f)

                val elev = (0.96f + hollowDip + ridgeRise + meadowKnoll + alcoveTerrace + gentleRoll).coerceIn(0.18f, worldExtentY() * 0.42f)
                terrainElevationM[i2] = elev

                // Pond & spring outflow channel in the NW low hollow (true-to-scale 0.72 m hydrostatic water table, up to 0.56 m deep)
                val waterTable = 0.72f
                val pondDepth = if (dPond2 < rPondScale * 1.55f && elev < waterTable) (waterTable - elev).coerceIn(0f, 0.56f) else 0f
                waterDepthM[i2] = pondDepth
                val initTw = (ambientTempC - 1.5f).toDouble()
                tempWaterD[i2] = initTw
                tempWaterC[i2] = initTw.toFloat()
                waterVelX[i2] = if (pondDepth > 0.02f) 0.025f else 0f
                waterVelZ[i2] = if (pondDepth > 0.02f) 0.018f else 0f

                val isRockyRidge = dRidge2 < rRidgeScale * 0.85f
                val isStoneAlcove = dAlcove2 < rAlcoveScale * 0.80f
                tempSurfaceC[i2] = if (pondDepth > 0.01f) tempWaterC[i2] else ambientTempC
                soilConductivity[i2] = when {
                    isRockyRidge -> 2.15f
                    isStoneAlcove -> 1.85f
                    pondDepth > 0.01f -> 1.40f
                    else -> 0.95f
                }
                surfaceAlbedo[i2] = when {
                    pondDepth > 0.02f -> 0.08f
                    isRockyRidge -> 0.24f
                    isStoneAlcove -> 0.22f
                    else -> 0.15f
                }

                // Multi-layer subsurface soil profiles (moisture W, nutrients N, rock resistance R)
                val distToPond = sqrt(dPond2)
                for (k in 0 until soilLayers) {
                    val depthFrac = (k + 1).toFloat() / soilLayers.toFloat()
                    val sIdx = idxSoil(x, k, z)
                    val initTs = (ambientTempC - 0.8f * depthFrac).toDouble()
                    tempSoilD[sIdx] = initTs
                    tempSoilC[sIdx] = initTs.toFloat()

                    val pondSeep = exp(-distToPond / max(0.8f, wx * 0.24f)) * (0.44f + 0.20f * depthFrac)
                    val waterTableBonus = depthFrac * 0.30f
                    val ridgeDryness = if (isRockyRidge) 0.22f else 0f
                    soilMoistureW[sIdx] = (0.30f + pondSeep + waterTableBonus - ridgeDryness).coerceIn(0.08f, 0.98f)

                    val humus = (1.0f - 0.55f * depthFrac) * 0.48f
                    val litterBoost = 0.34f * exp(-dAlcove2 / (rAlcoveScale * 1.3f)) + 0.22f * exp(-dPond2 / (rPondScale * 1.4f))
                    soilNutrientsN[sIdx] = (humus + litterBoost).coerceIn(0.10f, 0.96f)

                    val ridgeRock = 0.68f * exp(-dRidge2 / rRidgeScale)
                    val bedrock = if (k == soilLayers - 1) 0.35f else 0.08f * depthFrac
                    rockResistanceR[sIdx] = (0.10f + ridgeRock + bedrock).coerceIn(0.05f, 0.95f)
                }
            }
        }

        val qAmb = (saturationSpecificHumidity(ambientTempC) * 0.56f).toDouble()
        val n3 = cellCount3D()
        for (i in 0 until n3) {
            uAir[i] = 0f
            vAir[i] = 0f
            wAir[i] = 0f
            pressure[i] = 0f
            tempAirD[i] = ambientTempC.toDouble()
            tempAirC[i] = ambientTempC
            specificHumidityD[i] = qAmb
            specificHumidity[i] = qAmb.toFloat()
            relHumidity[i] = 0.56f
            turbulence[i] = 0.01f
            leafAreaDensity[i] = 0f
            canopyDragCoeff[i] = 0f
            tempLeafD[i] = ambientTempC.toDouble()
            tempLeafC[i] = ambientTempC
            transpirationRate[i] = 0f
            lightAvailable3D[i] = 320f
            latentCoolingWPerM3[i] = 0f
        }
        energyLedger.resetBaseline(computeTotalStoredEnergyJoules())
    }

    fun syncFloatViewsFromThermodynamicState() {
        val n3 = cellCount3D()
        for (i in 0 until n3) {
            val ta = tempAirD[i].toFloat()
            val qv = specificHumidityD[i].toFloat()
            tempAirC[i] = ta
            specificHumidity[i] = qv
            tempLeafC[i] = tempLeafD[i].toFloat()
            val qSat = saturationSpecificHumidity(ta)
            relHumidity[i] = (qv / max(1.0e-5f, qSat)).coerceIn(0f, 1.0f)
        }
        val ns = soilCellCount()
        for (i in 0 until ns) {
            tempSoilC[i] = tempSoilD[i].toFloat()
        }
        for (z in 0 until sizeZ) {
            for (x in 0 until sizeX) {
                val i2 = idx2D(x, z)
                tempWaterC[i2] = tempWaterD[i2].toFloat()
                tempSurfaceC[i2] = if (waterDepthM[i2] > 0.01f) tempWaterC[i2] else tempSoilC[idxSoil(x, 0, z)]
            }
        }
    }

    /**
     * Tetens saturation specific humidity q_sat(T_C) at standard sea-level pressure (101.325 kPa).
     */
    fun saturationSpecificHumidity(tempC: Float): Float {
        val tc = tempC.coerceIn(-25f, 65f)
        val eSatKpa = 0.61078f * exp((17.27f * tc) / (tc + 237.3f))
        val pKpa = 101.325f
        return ((0.622f * eSatKpa) / max(10.0f, pKpa - 0.378f * eSatKpa)).coerceIn(0.0002f, 0.12f)
    }

    /**
     * Computes exact 64-bit volume-integrated internal + latent stored energy across all 5 storage reservoirs:
     * Atmosphere Sensible + Atmosphere Latent Vapor + Canopy Biomass + Multi-Layer Soil + Water Reservoir.
     */
    fun computeTotalStoredEnergyJoules(): Double {
        val cellVol = (cellSizeX * cellSizeY * cellSizeZ).toDouble()
        val cellArea = (cellSizeX * cellSizeZ).toDouble()
        val soilVol = cellArea * soilLayerThicknessM.toDouble()

        var totalJ = 0.0
        val n3 = cellCount3D()
        for (i in 0 until n3) {
            val tAir = tempAirD[i] - T_REF_C
            val qv = specificHumidityD[i]
            totalJ += (RHO_AIR * CP_AIR * tAir + RHO_AIR * LV_WATER * qv) * cellVol

            val lad = leafAreaDensity[i].toDouble()
            if (lad > 1.0e-4) {
                val cLeafVol = lad * C_LEAF_PER_M2
                totalJ += cLeafVol * (tempLeafD[i] - T_REF_C) * cellVol
            }
        }

        val ns = soilCellCount()
        for (i in 0 until ns) {
            val cSoilVol = C_DRY_SOIL_VOL + 0.42 * soilMoistureW[i].toDouble() * RHO_WATER * CP_WATER
            totalJ += cSoilVol * (tempSoilD[i] - T_REF_C) * soilVol
        }

        val n2 = cellCount2D()
        for (i in 0 until n2) {
            val hw = waterDepthM[i].toDouble()
            if (hw > 1.0e-4) {
                totalJ += RHO_WATER * CP_WATER * (tempWaterD[i] - T_REF_C) * (cellArea * hw)
            }
        }
        return totalJ
    }

    fun soilHeatCapacityPerM3(soilIdx: Int): Double =
        C_DRY_SOIL_VOL + 0.42 * soilMoistureW[soilIdx].toDouble() * RHO_WATER * CP_WATER

    fun terrainHeightAt(wx: Float, wz: Float): Float {
        val gx = (wx / cellSizeX - 0.5f).coerceIn(0f, sizeX - 1.001f)
        val gz = (wz / cellSizeZ - 0.5f).coerceIn(0f, sizeZ - 1.001f)
        val x0 = floor(gx).toInt().coerceIn(0, sizeX - 1)
        val z0 = floor(gz).toInt().coerceIn(0, sizeZ - 1)
        val x1 = min(x0 + 1, sizeX - 1)
        val z1 = min(z0 + 1, sizeZ - 1)
        val rawTx = (gx - x0).coerceIn(0f, 1f)
        val rawTz = (gz - z0).coerceIn(0f, 1f)
        // C^2 quintic smoothstep rounds every cell ridge, pond shore & riverbank with zero slope creases!
        val tx = rawTx * rawTx * rawTx * (rawTx * (rawTx * 6f - 15f) + 10f)
        val tz = rawTz * rawTz * rawTz * (rawTz * (rawTz * 6f - 15f) + 10f)
        val h00 = terrainElevationM[idx2D(x0, z0)]
        val h10 = terrainElevationM[idx2D(x1, z0)]
        val h01 = terrainElevationM[idx2D(x0, z1)]
        val h11 = terrainElevationM[idx2D(x1, z1)]
        val h0 = h00 + (h10 - h00) * tx
        val h1 = h01 + (h11 - h01) * tx
        return h0 + (h1 - h0) * tz
    }

    fun isInsidePondBasin(x: Int, z: Int): Boolean {
        val cx = x.coerceIn(0, sizeX - 1)
        val cz = z.coerceIn(0, sizeZ - 1)
        val wx = worldExtentX()
        val wz = worldExtentZ()
        val pondCx = wx * 0.26f
        val pondCz = wz * 0.27f
        val rPondScale = max(1.2f, wx * wz * 0.045f)
        val wxPos = (cx + 0.5f) * cellSizeX
        val wzPos = (cz + 0.5f) * cellSizeZ
        val dPond2 = (wxPos - pondCx) * (wxPos - pondCx) + (wzPos - pondCz) * (wzPos - pondCz)
        val elev = terrainElevationM[idx2D(cx, cz)]
        return dPond2 < rPondScale * 1.55f && elev < 0.74f
    }

    fun waterDepthAt(worldX: Float, worldZ: Float): Float {
        val x = (worldX / cellSizeX).toInt().coerceIn(0, sizeX - 1)
        val z = (worldZ / cellSizeZ).toInt().coerceIn(0, sizeZ - 1)
        val depth = waterDepthM[idx2D(x, z)]
        if (depth > 0.015f) return depth
        if (!isInsidePondBasin(x, z)) return 0f
        return depth
    }

    fun waterVelocityAt(worldX: Float, worldZ: Float, outVelXZ: FloatArray) {
        val gx = (worldX / cellSizeX - 0.5f).coerceIn(0f, sizeX - 1.001f)
        val gz = (worldZ / cellSizeZ - 0.5f).coerceIn(0f, sizeZ - 1.001f)
        val x0 = floor(gx).toInt().coerceIn(0, sizeX - 1)
        val z0 = floor(gz).toInt().coerceIn(0, sizeZ - 1)
        val x1 = min(x0 + 1, sizeX - 1)
        val z1 = min(z0 + 1, sizeZ - 1)
        val tx = (gx - x0).coerceIn(0f, 1f)
        val tz = (gz - z0).coerceIn(0f, 1f)
        val i00 = idx2D(x0, z0); val i10 = idx2D(x1, z0)
        val i01 = idx2D(x0, z1); val i11 = idx2D(x1, z1)
        val vx0 = waterVelX[i00] + (waterVelX[i10] - waterVelX[i00]) * tx
        val vx1 = waterVelX[i01] + (waterVelX[i11] - waterVelX[i01]) * tx
        val vz0 = waterVelZ[i00] + (waterVelZ[i10] - waterVelZ[i00]) * tx
        val vz1 = waterVelZ[i01] + (waterVelZ[i11] - waterVelZ[i01]) * tx
        outVelXZ[0] = vx0 + (vx1 - vx0) * tz
        outVelXZ[1] = vz0 + (vz1 - vz0) * tz
    }

    private fun soilLayerForWorldY(wx: Float, wy: Float, wz: Float): Int {
        val surfY = terrainHeightAt(wx, wz)
        val depthBelow = (surfY - wy).coerceAtLeast(0f)
        return (depthBelow / soilLayerThicknessM).toInt().coerceIn(0, soilLayers - 1)
    }

    fun sampleSoilMoisture(wx: Float, wy: Float, wz: Float): Float {
        val x = (wx / cellSizeX).toInt().coerceIn(0, sizeX - 1)
        val z = (wz / cellSizeZ).toInt().coerceIn(0, sizeZ - 1)
        val k = soilLayerForWorldY(wx, wy, wz)
        return soilMoistureW[idxSoil(x, k, z)]
    }

    fun sampleSoilNutrients(wx: Float, wy: Float, wz: Float): Float {
        val x = (wx / cellSizeX).toInt().coerceIn(0, sizeX - 1)
        val z = (wz / cellSizeZ).toInt().coerceIn(0, sizeZ - 1)
        val k = soilLayerForWorldY(wx, wy, wz)
        return soilNutrientsN[idxSoil(x, k, z)]
    }

    fun sampleRockResistance(wx: Float, wy: Float, wz: Float): Float {
        val x = (wx / cellSizeX).toInt().coerceIn(0, sizeX - 1)
        val z = (wz / cellSizeZ).toInt().coerceIn(0, sizeZ - 1)
        val k = soilLayerForWorldY(wx, wy, wz)
        return rockResistanceR[idxSoil(x, k, z)]
    }

    /**
     * Computes 3D subsurface gradient nabla F (for soilMoistureW, soilNutrientsN, or rockResistanceR)
     * so FractalGrowthSolver roots steer algebraically along physical moisture & nutrient gradients.
     */
    fun sampleSoilFieldGradient(field: FloatArray, wx: Float, wy: Float, wz: Float, outGrad: FloatArray) {
        val x = (wx / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val z = (wz / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)
        val k = soilLayerForWorldY(wx, wy, wz)
        val kUp = (k - 1).coerceAtLeast(0)
        val kDn = (k + 1).coerceAtMost(soilLayers - 1)

        outGrad[0] = (field[idxSoil(x + 1, k, z)] - field[idxSoil(x - 1, k, z)]) / (2f * cellSizeX)
        outGrad[1] = (field[idxSoil(x, kUp, z)] - field[idxSoil(x, kDn, z)]) / max(0.15f, (kDn - kUp) * soilLayerThicknessM)
        outGrad[2] = (field[idxSoil(x, k, z + 1)] - field[idxSoil(x, k, z - 1)]) / (2f * cellSizeZ)
    }

    /**
     * Computes 3D atmospheric/canopy scalar gradient nabla S (for lightAvailable3D or leafAreaDensity)
     * so above-terrain fractal branches steer toward light and away from canopy crowding.
     */
    fun sample3DFieldGradient(field: FloatArray, wx: Float, wy: Float, wz: Float, outGrad: FloatArray) {
        val x = (wx / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val y = (wy / cellSizeY).toInt().coerceIn(1, sizeY - 2)
        val z = (wz / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)
        outGrad[0] = (field[idx3D(x + 1, y, z)] - field[idx3D(x - 1, y, z)]) / (2f * cellSizeX)
        outGrad[1] = (field[idx3D(x, y + 1, z)] - field[idx3D(x, y - 1, z)]) / (2f * cellSizeY)
        outGrad[2] = (field[idx3D(x, y, z + 1)] - field[idx3D(x, y, z - 1)]) / (2f * cellSizeZ)
    }

    fun clearCanopyDepositionForRebuild() {
        val n3 = cellCount3D()
        var ladWeightedT = 0.0
        var ladSum = 0.0
        for (i in 0 until n3) {
            val lad = leafAreaDensity[i].toDouble()
            if (lad > 1.0e-4) {
                ladWeightedT += lad * tempLeafD[i]
                ladSum += lad
            }
            leafAreaDensity[i] = 0f
            canopyDragCoeff[i] = 0f
        }
        savedCanopyMeanTempC = if (ladSum > 1.0e-5) (ladWeightedT / ladSum) else tempAirD[0]
    }

    fun extractRootWater(wx: Float, wy: Float, wz: Float, requestedFraction: Float): Float {
        val x = (wx / cellSizeX).toInt().coerceIn(0, sizeX - 1)
        val z = (wz / cellSizeZ).toInt().coerceIn(0, sizeZ - 1)
        val k = soilLayerForWorldY(wx, wy, wz)
        val idx = idxSoil(x, k, z)
        val avail = (soilMoistureW[idx] - 0.10f).coerceAtLeast(0f)
        val taken = min(avail * 0.15f, requestedFraction.coerceAtLeast(0f))
        soilMoistureW[idx] = (soilMoistureW[idx] - taken).coerceIn(0.08f, 0.99f)
        return taken
    }

    fun depositLeafAreaDensity(wx: Float, wy: Float, wz: Float, ladDelta: Float, seasonalDensity: Float) {
        val x = (wx / cellSizeX).toInt().coerceIn(1, sizeX - 2)
        val y = (wy / cellSizeY).toInt().coerceIn(1, sizeY - 2)
        val z = (wz / cellSizeZ).toInt().coerceIn(1, sizeZ - 2)
        val idx = idx3D(x, y, z)
        val wasEmpty = leafAreaDensity[idx] <= 1.0e-4f
        val add = (ladDelta * seasonalDensity).coerceAtLeast(0f)
        val nextLad = (leafAreaDensity[idx] + add).coerceIn(0f, 4.5f)
        leafAreaDensity[idx] = nextLad
        if (wasEmpty && nextLad > 1.0e-4f) {
            // RHP-02: Inherit aggregate canopy thermal state across R1..R5 transitions so stored leaf Joules are invariant
            tempLeafD[idx] = savedCanopyMeanTempC
            tempLeafC[idx] = savedCanopyMeanTempC.toFloat()
        }
        // Darcy-Forchheimer aerodynamic canopy drag C_d * LAD (C_d ~ 0.25)
        canopyDragCoeff[idx] = 0.25f * nextLad
    }

    companion object {
        const val GRAVITY_MPS2: Float = 9.80665f // Standard Earth gravitational acceleration |g| [m/s^2], g = (0, -9.80665, 0)
        const val PX_PER_METER_UNIT: Float = 32.0f // Canonical 1:1 SI screen projection ruler: metersToPx = meters * 32.0f * density * out[2]
        const val T_REF_C = 0.0
        const val RHO_AIR = 1.204
        const val CP_AIR = 1005.0
        const val RHO_WATER = 1000.0
        const val CP_WATER = 4184.0
        const val LV_WATER = 2.26e6       // Latent heat of vaporization of water (J/kg)
        const val C_LEAF_PER_M2 = 1650.0  // Specific leaf heat capacity per m^2 leaf area (J/(m^2*K))
        const val C_DRY_SOIL_VOL = 1.28e6 // Dry mineral soil volumetric heat capacity (J/(m^3*K))
    }
}
