package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sliding Time-Integral Rate-of-Change Estimator & Event-Triggered Deviation Gate:
 *
 * 1. Estimates the smoothed rate of change over a sliding integration horizon tau > 0
 *    using definite Riemann/trapezoidal accumulation of state increments:
 *      r_bar(t) = (1 / int_{t-tau}^{t} ds) * int_{t-tau}^{t} dx/ds * ds
 *
 * 2. Evolves a continuous linear integral state predictor from the last full evaluation anchor t_0:
 *      x_hat(t) = x(t_0) + r_bar(t_0) * (t - t_0)
 *
 * 3. Integrates the normalized prediction deviation over time:
 *      I_err(t) = int_{t_0}^{t} (|| x(s) - x_hat(s) ||_2 / sigma) ds
 *
 * Full subsystem recalculation triggers ONLY when:
 *   (a) || r_bar(t) ||_2 >= greatRateThresholdPerSec   ("the change is great"), OR
 *   (b) I_err(t) >= disruptiveIntegralDeviation        ("the deviation is relevantly disruptive"), OR
 *   (c) || x(t) - x_hat(t) ||_2 / sigma >= instantDisruptiveShock, OR
 *   (d) elapsed horizon (t - t_0) >= maxHoldHorizonSec (bounded drift safety guarantee).
 */
class IntegralRateAndDeviationGate(
    val gateName: String,
    val dimension: Int,
    private val characteristicScale: FloatArray,
    val integrationWindowSec: Float = 0.72f,
    val greatRateThresholdPerSec: Float = 0.85f,
    val disruptiveIntegralDeviation: Float = 0.22f,
    val instantDisruptiveShock: Float = 0.42f,
    val maxHoldHorizonSec: Float = 0.64f,
) {
    companion object {
        private const val RING_CAPACITY = 24
    }

    private val ringDt = FloatArray(RING_CAPACITY)
    private val ringDelta = FloatArray(RING_CAPACITY * dimension)
    private var ringHead: Int = 0
    private var ringCount: Int = 0

    private val prevSample = FloatArray(dimension)
    private val anchorValue = FloatArray(dimension)
    private val anchorRatePerSec = FloatArray(dimension)
    val currentIntegralRatePerSec = FloatArray(dimension)
    val predictedState = FloatArray(dimension)

    private var hasSample: Boolean = false
    private var hasAnchor: Boolean = false
    private var anchorTimeSec: Float = 0f
    private var prevNormError: Float = 0f

    var accumulatedDeviationIntegral: Float = 0f
        private set
    var normalizedRateMagnitude: Float = 0f
        private set
    var latestInstantNormError: Float = 0f
        private set
    var evaluatedCount: Long = 0L
        private set
    var skippedByIntegralGateCount: Long = 0L
        private set
    var lastTriggerReason: String = "WARMUP"
        private set

    fun reset() {
        ringHead = 0
        ringCount = 0
        ringDt.fill(0f)
        ringDelta.fill(0f)
        hasSample = false
        hasAnchor = false
        anchorTimeSec = 0f
        prevNormError = 0f
        accumulatedDeviationIntegral = 0f
        normalizedRateMagnitude = 0f
        latestInstantNormError = 0f
        lastTriggerReason = "RESET"
    }

    /**
     * Updates the sliding integral rate estimator and time-integrated deviation accumulator,
     * returning `true` ONLY when a heavy recalculation is warranted.
     */
    fun shouldRecalculate(
        simTimeSec: Float,
        observedState: FloatArray,
        dtRaw: Float,
        forceImmediate: Boolean = false,
    ): Boolean {
        val dt = dtRaw.coerceIn(1.0e-4f, 0.50f)
        if (!hasSample) {
            for (d in 0 until dimension) {
                val v = observedState[d]
                prevSample[d] = v
                anchorValue[d] = v
                predictedState[d] = v
                currentIntegralRatePerSec[d] = 0f
                anchorRatePerSec[d] = 0f
            }
            hasSample = true
            hasAnchor = true
            anchorTimeSec = simTimeSec
            evaluatedCount++
            lastTriggerReason = "INIT"
            return true
        }

        // 1. Push increment dx = x(t) - x(t - dt) into sliding time-integral ring buffer
        val slot = ringHead
        ringDt[slot] = dt
        val baseOff = slot * dimension
        for (d in 0 until dimension) {
            ringDelta[baseOff + d] = observedState[d] - prevSample[d]
            prevSample[d] = observedState[d]
        }
        ringHead = (ringHead + 1) % RING_CAPACITY
        if (ringCount < RING_CAPACITY) ringCount++

        // 2. Evaluate definite time integral over [t - integrationWindowSec, t]
        var windowElapsed = 0f
        for (d in 0 until dimension) currentIntegralRatePerSec[d] = 0f
        var idx = (ringHead - 1 + RING_CAPACITY) % RING_CAPACITY
        var visited = 0
        while (visited < ringCount && windowElapsed < integrationWindowSec) {
            val segDt = ringDt[idx]
            val remain = integrationWindowSec - windowElapsed
            val weight = if (segDt <= remain || segDt <= 1.0e-5f) 1.0f else (remain / segDt).coerceIn(0f, 1f)
            val segOff = idx * dimension
            for (d in 0 until dimension) {
                currentIntegralRatePerSec[d] += ringDelta[segOff + d] * weight
            }
            windowElapsed += segDt * weight
            idx = (idx - 1 + RING_CAPACITY) % RING_CAPACITY
            visited++
        }

        val invWindow = 1.0f / windowElapsed.coerceAtLeast(1.0e-4f)
        var rateNormSq = 0f
        for (d in 0 until dimension) {
            val r = currentIntegralRatePerSec[d] * invWindow
            currentIntegralRatePerSec[d] = r
            val sigma = characteristicScale[d].coerceAtLeast(1.0e-5f)
            val rn = r / sigma
            rateNormSq += rn * rn
        }
        normalizedRateMagnitude = sqrt(rateNormSq / dimension.coerceAtLeast(1).toFloat())

        // 3. Linear integral prediction x_hat(t) = x(t_0) + r_bar(t_0) * (t - t_0)
        val elapsedSinceAnchor = (simTimeSec - anchorTimeSec).coerceAtLeast(0f)
        var errSq = 0f
        for (d in 0 until dimension) {
            val pred = anchorValue[d] + anchorRatePerSec[d] * elapsedSinceAnchor
            predictedState[d] = pred
            val sigma = characteristicScale[d].coerceAtLeast(1.0e-5f)
            val diffNorm = (observedState[d] - pred) / sigma
            errSq += diffNorm * diffNorm
        }
        val instErr = sqrt(errSq / dimension.coerceAtLeast(1).toFloat())
        latestInstantNormError = instErr

        // Trapezoidal quadrature of prediction deviation over time: I_err += 0.5 * (e_prev + e_now) * dt
        accumulatedDeviationIntegral += 0.5f * (prevNormError + instErr) * dt
        prevNormError = instErr

        val triggerReason = when {
            forceImmediate || !hasAnchor -> "FORCED"
            normalizedRateMagnitude >= greatRateThresholdPerSec -> "GREAT_RATE"
            accumulatedDeviationIntegral >= disruptiveIntegralDeviation -> "INTEGRAL_DEVIATION"
            instErr >= instantDisruptiveShock -> "DISRUPTIVE_SHOCK"
            elapsedSinceAnchor >= maxHoldHorizonSec -> "HORIZON_SYNC"
            else -> null
        }

        if (triggerReason != null) {
            for (d in 0 until dimension) {
                anchorValue[d] = observedState[d]
                anchorRatePerSec[d] = currentIntegralRatePerSec[d]
                predictedState[d] = observedState[d]
            }
            hasAnchor = true
            anchorTimeSec = simTimeSec
            accumulatedDeviationIntegral = 0f
            prevNormError = 0f
            evaluatedCount++
            lastTriggerReason = triggerReason
            return true
        }

        skippedByIntegralGateCount++
        return false
    }

    fun skipRatio(): Float {
        val tot = evaluatedCount + skippedByIntegralGateCount
        return if (tot > 0L) skippedByIntegralGateCount.toFloat() / tot.toFloat() else 0f
    }
}

/**
 * Coordinates integral rate-of-change estimation and event-triggered deviation gating
 * across Sanctuary Grove's heavy PDE, BVH ray-tracing, hydrology, and microclimate subsystems.
 */
class GroveEventTriggeredCalculusHub {
    val bvhRayTraceGate = IntegralRateAndDeviationGate(
        gateName = "BVH_RAYTRACE",
        dimension = 5,
        characteristicScale = floatArrayOf(0.08f, 0.08f, 0.45f, 0.45f, 0.18f),
        integrationWindowSec = 0.80f,
        greatRateThresholdPerSec = 0.78f,
        disruptiveIntegralDeviation = 0.20f,
        instantDisruptiveShock = 0.40f,
        maxHoldHorizonSec = 0.75f,
    )

    val ecologyCycleGate = IntegralRateAndDeviationGate(
        gateName = "ECOLOGY_CYCLE",
        dimension = 4,
        characteristicScale = floatArrayOf(0.08f, 0.06f, 0.55f, 0.06f),
        integrationWindowSec = 1.10f,
        greatRateThresholdPerSec = 0.72f,
        disruptiveIntegralDeviation = 0.24f,
        instantDisruptiveShock = 0.44f,
        maxHoldHorizonSec = 0.90f,
    )

    val hydrologyRoutingGate = IntegralRateAndDeviationGate(
        gateName = "HYDROLOGY_D8",
        dimension = 4,
        characteristicScale = floatArrayOf(0.15f, 0.08f, 0.60f, 0.06f),
        integrationWindowSec = 0.65f,
        greatRateThresholdPerSec = 0.70f,
        disruptiveIntegralDeviation = 0.18f,
        instantDisruptiveShock = 0.36f,
        maxHoldHorizonSec = 0.55f,
    )

    private val bvhStateScratch = FloatArray(5)
    private val ecoStateScratch = FloatArray(4)
    private val hydroStateScratch = FloatArray(4)

    var lastPdePoissonSkips: Long = 0L
    var lastPdePoissonEvals: Long = 0L

    fun resetAllGates() {
        bvhRayTraceGate.reset()
        ecologyCycleGate.reset()
        hydrologyRoutingGate.reset()
    }

    fun shouldRunBvhAndRayTrace(
        simTimeSec: Float,
        dt: Float,
        solar: SolarTraversalTracker,
        steward: StewardTraversalState,
        storm01: Float,
        forceWarmup: Boolean,
    ): Boolean {
        bvhStateScratch[0] = solar.sunDirX
        bvhStateScratch[1] = solar.sunDirY
        bvhStateScratch[2] = steward.x
        bvhStateScratch[3] = steward.z
        bvhStateScratch[4] = storm01
        return bvhRayTraceGate.shouldRecalculate(simTimeSec, bvhStateScratch, dt, forceWarmup)
    }

    fun shouldRunEcologyAndVolumetricCycle(
        simTimeSec: Float,
        dt: Float,
        solarIrradianceNorm: Float,
        avgHumidity: Float,
        avgTempC: Float,
        crownShynessSc: Float,
        forceWarmup: Boolean,
    ): Boolean {
        ecoStateScratch[0] = solarIrradianceNorm
        ecoStateScratch[1] = avgHumidity
        ecoStateScratch[2] = avgTempC
        ecoStateScratch[3] = crownShynessSc
        return ecologyCycleGate.shouldRecalculate(simTimeSec, ecoStateScratch, dt, forceWarmup)
    }

    fun shouldRunHydrologyD8Sweep(
        simTimeSec: Float,
        dt: Float,
        rainIntensity01: Float,
        avgHumidity: Float,
        avgTempC: Float,
        meanPuddleMm: Float,
        forceWarmup: Boolean,
    ): Boolean {
        hydroStateScratch[0] = rainIntensity01
        hydroStateScratch[1] = avgHumidity
        hydroStateScratch[2] = avgTempC
        hydroStateScratch[3] = meanPuddleMm * 0.1f
        return hydrologyRoutingGate.shouldRecalculate(simTimeSec, hydroStateScratch, dt, forceWarmup)
    }

    fun overallSkipSavingsRatio(): Float {
        val evals = bvhRayTraceGate.evaluatedCount + ecologyCycleGate.evaluatedCount +
            hydrologyRoutingGate.evaluatedCount + lastPdePoissonEvals
        val skips = bvhRayTraceGate.skippedByIntegralGateCount + ecologyCycleGate.skippedByIntegralGateCount +
            hydrologyRoutingGate.skippedByIntegralGateCount + lastPdePoissonSkips
        val tot = evals + skips
        return if (tot > 0L) (skips.toFloat() / tot.toFloat()).coerceIn(0f, 0.95f) else 0f
    }

    fun formatCompactCalculusReadout(): String = String.format(
        Locale.US,
        "∫d/dt Gate: %.0f%% saved (PDE %d/%d • BVH %.2f • Eco %.2f • Hydro %.2f)",
        overallSkipSavingsRatio() * 100f,
        lastPdePoissonSkips,
        (lastPdePoissonEvals + lastPdePoissonSkips).coerceAtLeast(1L),
        bvhRayTraceGate.normalizedRateMagnitude,
        ecologyCycleGate.normalizedRateMagnitude,
        hydrologyRoutingGate.normalizedRateMagnitude,
    )
}

/**
 * Dispersed Petal-Clinging Dew Bead anchored to a specific wildflower or Trifolium blossom corolla/petal
 * by Young-Laplace capillary surface-tension adhesion (F_cap ~ pi * d * gamma * (cos theta_R - cos theta_A)).
 */
/**
 * Physical host surface substrates supporting dispersed capillary dew condensation and differential evaporation.
 */
enum class DewSubstrateKind(
    val label: String,
    val albedo: Float,
    val heatCapacityMultiplier: Float,
    val contactAngleDeg: Float,
) {
    CLOVER_PETAL("Clover & Wildflower Petals", 0.34f, 0.72f, 68f),
    GRASS_BLADE("Bunchgrass Culm Blades", 0.28f, 0.65f, 54f),
    WOODLAND_BUSH_LEAF("Woodland Shrub Foliage", 0.22f, 0.85f, 76f),
    BOULDER_CREST_MOSS("Basalt Crag & Moss Faces", 0.14f, 1.85f, 42f),
    FALLEN_LOG_BARK("Fallen Deadwood Bark", 0.16f, 1.45f, 58f),
}

/**
 * Dispersed Multi-Surface Dew Bead anchored across flower petals, grass culms, shrub leaves,
 * basalt crags, and fallen logs by Young-Laplace capillary surface-tension adhesion
 * (F_cap ~ pi * d * gamma * (cos theta_R - cos theta_A)).
 */
data class FlowerDewBead3D(
    val beadIndex: Int,
    val patchIndex: Int,
    val blossomOrdinal: Int,
    val petalAzimuthRad: Float,
    val petalRadialFrac: Float,
    val pinkCorollaHost: Boolean,
    var worldX: Float,
    var worldY: Float,
    var worldZ: Float,
    var radiusMm: Float,
    var adhesionStrength01: Float,
    var glintPhaseRad: Float,
    val substrateKind: DewSubstrateKind = DewSubstrateKind.CLOVER_PETAL,
    val hostEntityIndex: Int = patchIndex,
    val relOffsetX: Float = 0f,
    val relOffsetY: Float = 0.068f,
    val relOffsetZ: Float = 0f,
    var lastEvapRateMmPerSec: Float = 0f,
    var lastCondenseRateMmPerSec: Float = 0f,
    var lastSurfaceTempC: Float = 14.0f,
    var lastDewPointC: Float = 13.5f,
    var lastVaporDeficitKPa: Float = 0.08f,
    var exposureFactor01: Float = 0.72f,
)

/**
 * Dispersed Multi-Surface Dew & Topographic Low-Spot Rain Accumulation Engine:
 *
 * 1. Dispersed Multi-Surface Dew (`dewBeads`):
 *    - Distributes capillary dew micro-droplets across flower corollas, bunchgrass blades, woodland shrub foliage,
 *      basalt crags/moss crests, and fallen logs (never clumped into a single orb).
 *    - Condenses when radiative surface cooling drops T_surface <= T_dew (Magnus-Tetens Clausius-Clapeyron)
 *      and evaporates incrementally and smoothly under solar irradiance, wind shear, and vapor pressure deficit.
 *
 * 2. Topographic Low-Spot Rain Accumulation (`lowSpotRainPuddleDepthM`):
 *    - Identifies natural topographic concavities & local D8 depressions (`depressionCapacityM`)
 *      from `GroveFieldRegistry.terrainElevationM` outside the main deep pond basin.
 *    - During rain, routes sheet runoff down steepest D8 terrain gradients so rainwater pools
 *      organically in low spots, reflects sky/canopy/fireflies, and gradually infiltrates into
 *      topsoil moisture (`soilMoistureW`) + evaporates after the storm passes.
 */
class GroveDewAndTopographicRainEngine {
    companion object {
        const val MAX_FLOWER_DEW_BEADS = 240
        const val MAX_MULTI_SURFACE_DEW_BEADS = 360
    }

    val dewBeads = ArrayList<FlowerDewBead3D>(MAX_MULTI_SURFACE_DEW_BEADS)
    var lowSpotRainPuddleDepthM = FloatArray(0)
        private set
    var depressionCapacityM = FloatArray(0)
        private set
    private var puddleRatePerSecM = FloatArray(0)
    private var runoffScratchM = FloatArray(0)
    private var d8DownstreamIdx = IntArray(0)

    var meanDewRadiusMm: Float = 0.62f
        private set
    var activeClingingDewCount: Int = 0
        private set
    var meanLowSpotPuddleMm: Float = 0f
        private set
    var activePuddleCellCount: Int = 0
        private set
    var meanEvapRateMmPerSec: Float = 0f
        private set
    var meanVpdKPa: Float = 0f
        private set
    var meanDewPointC: Float = 12.0f
        private set
    val clingingBySubstrate = IntArray(DewSubstrateKind.values().size)
    val meanRadiusBySubstrateMm = FloatArray(DewSubstrateKind.values().size)

    private val projScratch = FloatArray(4)

    fun saturationVaporPressureKPa(tempC: Float): Float =
        (0.61078f * exp((17.269f * tempC) / (tempC + 237.3f))).coerceIn(0.05f, 12.0f)

    fun magnusDewPointC(tempC: Float, rh01: Float): Float {
        val es = saturationVaporPressureKPa(tempC)
        val ea = (rh01.coerceIn(0.05f, 1.0f) * es).coerceAtLeast(0.05f)
        val lnRatio = kotlin.math.ln((ea / 0.61078f).toDouble()).toFloat()
        return ((237.3f * lnRatio) / (17.269f - lnRatio).coerceAtLeast(0.5f)).coerceIn(-25f, 45f)
    }

    fun seedFlowerDewAndTopographicBasins(
        reg: GroveFieldRegistry,
        cloverPatches: List<CloverFlowerPatch>,
        bunchgrasses: List<BunchgrassTussock> = emptyList(),
        woodlandBushes: List<WoodlandBushEntity> = emptyList(),
        boulders: List<BasaltOutcropBoulder> = emptyList(),
        fallenBranches: List<FallenDeadwoodBranch> = emptyList(),
    ) {
        val n2 = reg.cellCount2D()
        if (lowSpotRainPuddleDepthM.size != n2) {
            lowSpotRainPuddleDepthM = FloatArray(n2)
            depressionCapacityM = FloatArray(n2)
            puddleRatePerSecM = FloatArray(n2)
            runoffScratchM = FloatArray(n2)
            d8DownstreamIdx = IntArray(n2) { -1 }
        } else {
            lowSpotRainPuddleDepthM.fill(0f)
            puddleRatePerSecM.fill(0f)
        }

        // 1) Compute topographic concavity (Laplacian > 0) & D8 steepest-descent drainage targets over terrainElevationM
        val sx = reg.sizeX
        val sz = reg.sizeZ
        for (z in 1 until sz - 1) {
            for (x in 1 until sx - 1) {
                val i2 = reg.idx2D(x, z)
                if (reg.waterDepthM[i2] > 0.035f) {
                    // Main permanent reflecting pond handles its own reservoir depth
                    depressionCapacityM[i2] = 0f
                    d8DownstreamIdx[i2] = -1
                    continue
                }
                val hC = reg.terrainElevationM[i2]
                var sumNbr = 0f
                var minNbr = hC
                var minIdx = -1
                var higherCount = 0
                for (dz in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dz == 0) continue
                        val ni = reg.idx2D(x + dx, z + dz)
                        val hN = reg.terrainElevationM[ni]
                        sumNbr += hN
                        if (hN > hC + 0.004f) higherCount++
                        if (hN < minNbr - 0.001f) {
                            minNbr = hN
                            minIdx = ni
                        }
                    }
                }
                val meanNbr = sumNbr / 8.0f
                val concavityM = (meanNbr - hC).coerceAtLeast(0f)
                val swaleBonus = if (higherCount >= 5) 0.022f + 0.005f * (higherCount - 5) else 0f
                depressionCapacityM[i2] = ((concavityM * 1.65f) + swaleBonus).coerceIn(0f, 0.095f)
                d8DownstreamIdx[i2] = minIdx
            }
        }

        // 2) Seed 360 dispersed capillary dew beads across clover petals, grass blades, shrubs, boulders & fallen logs
        dewBeads.clear()
        if (cloverPatches.isEmpty() && bunchgrasses.isEmpty() && woodlandBushes.isEmpty() && boulders.isEmpty() && fallenBranches.isEmpty()) {
            activeClingingDewCount = 0
            return
        }
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val grassCap = if (bunchgrasses.isNotEmpty()) 76 else 0
        val bushCap = if (woodlandBushes.isNotEmpty()) 64 else 0
        val boulderCap = if (boulders.isNotEmpty()) 44 else 0
        val logCap = if (fallenBranches.isNotEmpty()) 36 else 0
        val flowerQuota = (MAX_MULTI_SURFACE_DEW_BEADS - grassCap - bushCap - boulderCap - logCap).coerceAtLeast(0)
        var beadSeq = 0

        if (cloverPatches.isNotEmpty()) {
            for (k in 0 until flowerQuota) {
                val cp = cloverPatches[k % cloverPatches.size]
                val blossomCount = cp.flowerCount.coerceAtLeast(3)
                val blossomOrd = (k / cloverPatches.size) % blossomCount
                val fang = cp.seedAngleRad + 0.65f + blossomOrd * 2.39996f
                val frFrac = 0.18f + 0.62f * (((blossomOrd * 3 + 1) % (blossomCount + 1)).toFloat() / (blossomCount + 1).toFloat())
                val blossomDistM = cp.radiusM * frFrac
                val petalAz = (k * 2.3999632f) % (2.0f * PI.toFloat())
                val petalRadM = 0.012f + 0.024f * (((k * 7) % 11) / 10.0f)
                val petalFrac = (petalRadM / 0.036f).coerceIn(0.25f, 1.0f)
                val wx = (cp.x + cos(fang) * blossomDistM + cos(petalAz) * petalRadM).coerceIn(0.35f, extX - 0.35f)
                val wz = (cp.z + sin(fang) * blossomDistM + sin(petalAz) * petalRadM).coerceIn(0.35f, extZ - 0.35f)
                val corollaHeightM = 0.055f + 0.030f * sin(k * 1.7f)
                dewBeads.add(
                    FlowerDewBead3D(
                        beadIndex = beadSeq++,
                        patchIndex = cp.patchIndex,
                        blossomOrdinal = blossomOrd,
                        petalAzimuthRad = petalAz,
                        petalRadialFrac = petalFrac,
                        pinkCorollaHost = cp.pinkBlossomVariety,
                        worldX = wx,
                        worldY = reg.terrainHeightAt(wx, wz) + corollaHeightM,
                        worldZ = wz,
                        radiusMm = 0.50f + 0.44f * ((k % 7) / 6.0f),
                        adhesionStrength01 = 0.72f + 0.24f * ((k % 5) / 4.0f),
                        glintPhaseRad = (beadSeq * 1.13f) % (2.0f * PI.toFloat()),
                        substrateKind = DewSubstrateKind.CLOVER_PETAL,
                        hostEntityIndex = cp.patchIndex,
                        exposureFactor01 = 0.65f + 0.30f * ((k % 5) / 4.0f),
                    )
                )
            }
        }
        if (bunchgrasses.isNotEmpty()) {
            for (k in 0 until grassCap) {
                val bg = bunchgrasses[k % bunchgrasses.size]
                val ang = k * 2.3999632f + bg.id * 0.41f
                val rr = 0.04f + 0.14f * (((k * 5) % 9) / 8.0f)
                val rx = cos(ang) * rr
                val rz = sin(ang) * rr
                val ry = bg.bladeHeightM * (0.42f + 0.52f * (((k * 3) % 7) / 6.0f))
                val wx = (bg.x + rx).coerceIn(0.35f, extX - 0.35f)
                val wz = (bg.z + rz).coerceIn(0.35f, extZ - 0.35f)
                dewBeads.add(
                    FlowerDewBead3D(
                        beadIndex = beadSeq++,
                        patchIndex = bg.id,
                        blossomOrdinal = k % 5,
                        petalAzimuthRad = ang,
                        petalRadialFrac = 0.65f,
                        pinkCorollaHost = false,
                        worldX = wx,
                        worldY = reg.terrainHeightAt(wx, wz) + ry,
                        worldZ = wz,
                        radiusMm = 0.44f + 0.40f * ((k % 6) / 5.0f),
                        adhesionStrength01 = 0.66f + 0.26f * ((k % 4) / 3.0f),
                        glintPhaseRad = (beadSeq * 1.27f) % (2.0f * PI.toFloat()),
                        substrateKind = DewSubstrateKind.GRASS_BLADE,
                        hostEntityIndex = k % bunchgrasses.size,
                        relOffsetX = rx,
                        relOffsetY = ry,
                        relOffsetZ = rz,
                        exposureFactor01 = 0.58f + 0.36f * (ry / max(0.18f, bg.bladeHeightM)),
                    )
                )
            }
        }
        if (woodlandBushes.isNotEmpty()) {
            for (k in 0 until bushCap) {
                val bush = woodlandBushes[k % woodlandBushes.size]
                val ang = k * 2.3999632f + bush.seedPhase
                val radFrac = 0.36f + 0.56f * (((k * 7) % 10) / 9.0f)
                val rx = cos(ang) * bush.crownRadiusM * radFrac
                val rz = sin(ang) * bush.crownRadiusM * radFrac
                val ry = bush.heightM * (0.48f + 0.46f * ((k % 5) / 4.0f))
                val wx = (bush.x + rx).coerceIn(0.35f, extX - 0.35f)
                val wz = (bush.z + rz).coerceIn(0.35f, extZ - 0.35f)
                dewBeads.add(
                    FlowerDewBead3D(
                        beadIndex = beadSeq++,
                        patchIndex = bush.bushIndex,
                        blossomOrdinal = k % 7,
                        petalAzimuthRad = ang,
                        petalRadialFrac = radFrac,
                        pinkCorollaHost = false,
                        worldX = wx,
                        worldY = reg.terrainHeightAt(wx, wz) + ry,
                        worldZ = wz,
                        radiusMm = 0.48f + 0.44f * ((k % 7) / 6.0f),
                        adhesionStrength01 = 0.78f + 0.18f * ((k % 4) / 3.0f),
                        glintPhaseRad = (beadSeq * 1.41f) % (2.0f * PI.toFloat()),
                        substrateKind = DewSubstrateKind.WOODLAND_BUSH_LEAF,
                        hostEntityIndex = k % woodlandBushes.size,
                        relOffsetX = rx,
                        relOffsetY = ry,
                        relOffsetZ = rz,
                        exposureFactor01 = 0.48f + 0.45f * radFrac,
                    )
                )
            }
        }
        if (boulders.isNotEmpty()) {
            for (k in 0 until boulderCap) {
                val rk = boulders[k % boulders.size]
                val ang = k * 2.3999632f + rk.id * 0.9f
                val radFrac = 0.24f + 0.62f * (((k * 5) % 8) / 7.0f)
                val rx = cos(ang) * rk.radiusX * radFrac
                val rz = sin(ang) * rk.radiusZ * radFrac
                val domeH = rk.radiusY * sqrt((1.0f - radFrac * radFrac * 0.85f).coerceIn(0.12f, 1.0f)) * 1.02f
                val wx = (rk.x + rx).coerceIn(0.35f, extX - 0.35f)
                val wz = (rk.z + rz).coerceIn(0.35f, extZ - 0.35f)
                dewBeads.add(
                    FlowerDewBead3D(
                        beadIndex = beadSeq++,
                        patchIndex = rk.id,
                        blossomOrdinal = k % 4,
                        petalAzimuthRad = ang,
                        petalRadialFrac = radFrac,
                        pinkCorollaHost = false,
                        worldX = wx,
                        worldY = reg.terrainHeightAt(rk.x, rk.z) + domeH,
                        worldZ = wz,
                        radiusMm = 0.56f + 0.42f * ((k % 5) / 4.0f),
                        adhesionStrength01 = 0.84f,
                        glintPhaseRad = (beadSeq * 1.61f) % (2.0f * PI.toFloat()),
                        substrateKind = DewSubstrateKind.BOULDER_CREST_MOSS,
                        hostEntityIndex = k % boulders.size,
                        relOffsetX = rx,
                        relOffsetY = domeH,
                        relOffsetZ = rz,
                        exposureFactor01 = (0.50f + 0.42f * (domeH / max(0.15f, rk.radiusY))).coerceIn(0.35f, 0.95f),
                    )
                )
            }
        }
        if (fallenBranches.isNotEmpty()) {
            for (k in 0 until logCap) {
                val fb = fallenBranches[k % fallenBranches.size]
                val tLog = 0.14f + 0.74f * (((k * 3) % 8) / 7.0f)
                val sideAng = (k % 5 - 2) * 0.32f
                val wx = (fb.x0 + (fb.x1 - fb.x0) * tLog + sin(sideAng) * fb.initialRadiusM * 0.6f).coerceIn(0.35f, extX - 0.35f)
                val wz = (fb.z0 + (fb.z1 - fb.z0) * tLog + cos(sideAng) * fb.initialRadiusM * 0.4f).coerceIn(0.35f, extZ - 0.35f)
                val wy = (fb.y0 + (fb.y1 - fb.y0) * tLog + fb.initialRadiusM * cos(sideAng)).coerceAtLeast(reg.terrainHeightAt(wx, wz) + 0.03f)
                dewBeads.add(
                    FlowerDewBead3D(
                        beadIndex = beadSeq++,
                        patchIndex = fb.id,
                        blossomOrdinal = k % 4,
                        petalAzimuthRad = sideAng,
                        petalRadialFrac = tLog,
                        pinkCorollaHost = false,
                        worldX = wx,
                        worldY = wy,
                        worldZ = wz,
                        radiusMm = 0.46f + 0.38f * ((k % 6) / 5.0f),
                        adhesionStrength01 = 0.76f,
                        glintPhaseRad = (beadSeq * 1.79f) % (2.0f * PI.toFloat()),
                        substrateKind = DewSubstrateKind.FALLEN_LOG_BARK,
                        hostEntityIndex = k % fallenBranches.size,
                        relOffsetX = wx,
                        relOffsetY = wy,
                        relOffsetZ = wz,
                        exposureFactor01 = 0.55f + 0.35f * (1f - fb.decayProgress * 0.4f),
                    )
                )
            }
        }
        activeClingingDewCount = dewBeads.size
    }

    /**
     * Advances dispersed multi-surface dew psychrometrics (Magnus-Tetens Clausius-Clapeyron +
     * incremental evaporation) and topographic low-spot rain accumulation, using the integral calculus
     * gate to predict puddle evolution smoothly between full D8 routing sweeps.
     */
    fun stepDewAndLowSpotRain(
        reg: GroveFieldRegistry,
        solver: AirThermoSolver,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        cloverPatches: List<CloverFlowerPatch>,
        calculusHub: GroveEventTriggeredCalculusHub,
        stormIntensity01: Float,
        dtRaw: Float,
        forceWarmup: Boolean,
        bunchgrasses: List<BunchgrassTussock> = emptyList(),
        woodlandBushes: List<WoodlandBushEntity> = emptyList(),
        boulders: List<BasaltOutcropBoulder> = emptyList(),
        fallenBranches: List<FallenDeadwoodBranch> = emptyList(),
    ) {
        val dt = dtRaw.coerceIn(0.004f, 0.16f)
        val n2 = reg.cellCount2D()
        if (lowSpotRainPuddleDepthM.size != n2 ||
            (dewBeads.isEmpty() && (cloverPatches.isNotEmpty() || boulders.isNotEmpty()))
        ) {
            seedFlowerDewAndTopographicBasins(
                reg = reg,
                cloverPatches = cloverPatches,
                bunchgrasses = bunchgrasses,
                woodlandBushes = woodlandBushes,
                boulders = boulders,
                fallenBranches = fallenBranches,
            )
        }

        val isRaining = sky.isPrecipitating ||
            sky.weatherMode == GroveWeatherMode.RAIN_SHOWER ||
            sky.weatherMode == GroveWeatherMode.HEAVY_SQUALL ||
            sky.weatherMode == GroveWeatherMode.TEMPEST_GALE
        val rainRate01 = when {
            sky.weatherMode == GroveWeatherMode.TEMPEST_GALE -> 1.0f
            sky.weatherMode == GroveWeatherMode.HEAVY_SQUALL -> 0.86f
            isRaining -> (0.44f + 0.56f * stormIntensity01).coerceIn(0.28f, 1.0f)
            else -> 0f
        }
        val dawnDewMode = (sky.weatherMode == GroveWeatherMode.CLEAR_DAWN_DEW)

        // 1) Multi-Surface Capillary Dew Condensation & Incremental Solar/VPD Evaporation
        val avgRh = solver.avgRelativeHumidity.coerceIn(0.15f, 1.0f)
        val sunWarmth01 = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0f, 1f) else 0f
        var dewSumMm = 0f
        var evapSum = 0f
        var vpdSum = 0f
        var dewPtSum = 0f
        var clinging = 0
        clingingBySubstrate.fill(0)
        meanRadiusBySubstrateMm.fill(0f)
        val patchCount = cloverPatches.size
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()

        for (i in dewBeads.indices) {
            val b = dewBeads[i]
            val cp = if (b.substrateKind == DewSubstrateKind.CLOVER_PETAL && patchCount > 0) {
                cloverPatches[b.patchIndex.coerceIn(0, patchCount - 1)]
            } else {
                null
            }
            val gx = (b.worldX / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
            val gz = (b.worldZ / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
            val i2 = reg.idx2D(gx, gz)
            val i3Ground = reg.idx3D(gx, 1.coerceAtMost(reg.sizeY - 1), gz)

            val localRh = reg.relHumidity[i3Ground].coerceIn(0.15f, 1.0f)
            val localTempC = reg.tempAirC[i3Ground]
            val shade01 = reg.canopyShadow2D[i2].coerceIn(0f, 1f)
            val windSpeed = hypot(reg.uAir[i3Ground], reg.wAir[i3Ground])
            val effRh = max(localRh, avgRh)
            val dewPointC = magnusDewPointC(localTempC, effRh)

            val directSun = sunWarmth01 * (1.0f - 0.68f * shade01) * (1.0f - 0.62f * sky.cloudCoverageFraction)
            val radiativeCoolingC = (1.0f - shade01 * 0.45f) * (1.0f - sky.cloudCoverageFraction * 0.55f) *
                (if (!solar.sunAboveHorizon || dawnDewMode) 2.8f else 0.35f) /
                b.substrateKind.heatCapacityMultiplier.coerceAtLeast(0.55f)
            val solarSurfWarmC = directSun * (1.0f - b.substrateKind.albedo) * b.exposureFactor01 * 3.4f /
                b.substrateKind.heatCapacityMultiplier.coerceAtLeast(0.55f)
            val surfTempC = localTempC - radiativeCoolingC + solarSurfWarmC

            val esSurfKPa = saturationVaporPressureKPa(surfTempC)
            val eaAirKPa = effRh * saturationVaporPressureKPa(localTempC)
            val vpdKPa = (esSurfKPa - eaAirKPa).coerceAtLeast(0f)

            var rustleShake = 0f
            when (b.substrateKind) {
                DewSubstrateKind.CLOVER_PETAL -> if (cp != null) {
                    val swayM = sin(solver.simTimeSec * 2.2f + cp.patchIndex) * 0.008f + cp.nibbleRustle * 0.018f
                    val blossomCount = cp.flowerCount.coerceAtLeast(3)
                    val fang = cp.seedAngleRad + 0.65f + b.blossomOrdinal * 2.39996f
                    val frFrac = 0.18f + 0.62f * (((b.blossomOrdinal * 3 + 1) % (blossomCount + 1)).toFloat() / (blossomCount + 1).toFloat())
                    val petalRadM = 0.012f + 0.024f * b.petalRadialFrac
                    b.worldX = (cp.x + cos(fang) * (cp.radiusM * frFrac) + cos(b.petalAzimuthRad) * petalRadM + swayM)
                        .coerceIn(0.35f, extX - 0.35f)
                    b.worldZ = (cp.z + sin(fang) * (cp.radiusM * frFrac) + sin(b.petalAzimuthRad) * petalRadM)
                        .coerceIn(0.35f, extZ - 0.35f)
                    val capillaryBendM = (b.radiusMm / 1.45f) * 0.006f
                    b.worldY = reg.terrainHeightAt(b.worldX, b.worldZ) + 0.068f - capillaryBendM
                    rustleShake = cp.nibbleRustle
                }
                DewSubstrateKind.GRASS_BLADE -> if (b.hostEntityIndex in bunchgrasses.indices) {
                    val bg = bunchgrasses[b.hostEntityIndex]
                    val hFrac = (b.relOffsetY / max(0.15f, bg.bladeHeightM)).coerceIn(0.2f, 1.0f)
                    b.worldX = (bg.x + b.relOffsetX + bg.swayX * hFrac).coerceIn(0.35f, extX - 0.35f)
                    b.worldZ = (bg.z + b.relOffsetZ + bg.swayZ * hFrac).coerceIn(0.35f, extZ - 0.35f)
                    b.worldY = reg.terrainHeightAt(b.worldX, b.worldZ) + b.relOffsetY
                }
                DewSubstrateKind.WOODLAND_BUSH_LEAF -> if (b.hostEntityIndex in woodlandBushes.indices) {
                    val bush = woodlandBushes[b.hostEntityIndex]
                    val rustleSway = sin(solver.simTimeSec * 4.2f + bush.rustlePhaseRad) * bush.rustleAmplitude * 0.04f
                    b.worldX = (bush.x + b.relOffsetX + bush.pushLeanX * 0.45f + rustleSway).coerceIn(0.35f, extX - 0.35f)
                    b.worldZ = (bush.z + b.relOffsetZ + bush.pushLeanZ * 0.45f).coerceIn(0.35f, extZ - 0.35f)
                    b.worldY = reg.terrainHeightAt(b.worldX, b.worldZ) + b.relOffsetY
                    rustleShake = bush.rustleAmplitude
                }
                DewSubstrateKind.BOULDER_CREST_MOSS,
                DewSubstrateKind.FALLEN_LOG_BARK -> {
                    // Stationary stone crag & fallen timber coordinates anchored at seeding
                }
            }

            val condenseRateMmPerSec = when {
                dawnDewMode -> 0.095f
                isRaining -> 0.135f
                surfTempC <= dewPointC + 1.05f ->
                    (0.036f + 0.052f * (dewPointC + 1.05f - surfTempC)).coerceAtMost(0.115f)
                else -> 0f
            }
            // Smooth incremental evaporation (Clausius-Clapeyron VPD + Kelvin curvature acceleration on tiny droplets)
            val areaVolBoost = (0.72f + 0.36f / (b.radiusMm + 0.32f)).coerceIn(0.75f, 1.55f)
            val evapRateMmPerSec = if (!dawnDewMode && !isRaining) {
                ((0.015f * directSun * b.exposureFactor01 / b.substrateKind.heatCapacityMultiplier) +
                    0.012f * vpdKPa * (0.45f + windSpeed * 0.85f)) * areaVolBoost
            } else {
                0f
            }

            b.lastSurfaceTempC = surfTempC
            b.lastDewPointC = dewPointC
            b.lastVaporDeficitKPa = vpdKPa
            b.lastCondenseRateMmPerSec = condenseRateMmPerSec
            b.lastEvapRateMmPerSec = evapRateMmPerSec

            b.radiusMm = (b.radiusMm + (condenseRateMmPerSec - evapRateMmPerSec) * dt).coerceIn(0.0f, 1.48f)
            if (b.radiusMm < 0.04f) b.radiusMm = 0f

            // Young-Laplace capillary retention vs gravity + wind/foraging shake: oversized beads roll off into topsoil!
            val maxCapillaryMm = (1.38f * b.adhesionStrength01 - 0.12f * windSpeed - 0.45f * rustleShake).coerceIn(0.38f, 1.46f)
            if (b.radiusMm > maxCapillaryMm) {
                val s0 = reg.idxSoil(gx, 0, gz)
                reg.soilMoistureW[s0] = (reg.soilMoistureW[s0] + 0.0015f).coerceAtMost(0.98f)
                b.radiusMm = 0.24f // Residual micro-film left on host surface after droplet roll-off
            }

            vpdSum += vpdKPa
            dewPtSum += dewPointC
            evapSum += evapRateMmPerSec
            if (b.radiusMm >= 0.09f) {
                clinging++
                dewSumMm += b.radiusMm
                val sIdx = b.substrateKind.ordinal
                clingingBySubstrate[sIdx]++
                meanRadiusBySubstrateMm[sIdx] += b.radiusMm
            }
        }
        val totalBeads = dewBeads.size.coerceAtLeast(1)
        meanEvapRateMmPerSec = evapSum / totalBeads.toFloat()
        meanVpdKPa = vpdSum / totalBeads.toFloat()
        meanDewPointC = dewPtSum / totalBeads.toFloat()
        for (sIdx in meanRadiusBySubstrateMm.indices) {
            val c = clingingBySubstrate[sIdx]
            if (c > 0) meanRadiusBySubstrateMm[sIdx] /= c.toFloat()
        }
        activeClingingDewCount = clinging
        meanDewRadiusMm = if (clinging > 0) dewSumMm / clinging.toFloat() else 0f

        // 2) Event-Triggered Integral-Gated Topographic Low-Spot Rain Accumulation & D8 Routing
        val runFullD8Sweep = calculusHub.shouldRunHydrologyD8Sweep(
            simTimeSec = solver.simTimeSec,
            dt = dt,
            rainIntensity01 = rainRate01,
            avgHumidity = avgRh,
            avgTempC = solver.avgTemperature,
            meanPuddleMm = meanLowSpotPuddleMm,
            forceWarmup = forceWarmup,
        )

        if (!runFullD8Sweep) {
            // Advance low-spot puddle depths smoothly via integral rate prediction x_hat(t) = x + r_bar * dt!
            var pSumM = 0f
            var pCells = 0
            for (i2 in 0 until n2) {
                if (depressionCapacityM[i2] <= 0.002f && lowSpotRainPuddleDepthM[i2] <= 1.0e-5f) continue
                val nextD = (lowSpotRainPuddleDepthM[i2] + puddleRatePerSecM[i2] * dt)
                    .coerceIn(0f, (depressionCapacityM[i2] * 1.25f).coerceAtLeast(0.004f))
                lowSpotRainPuddleDepthM[i2] = nextD
                if (nextD >= 0.0018f) {
                    pCells++
                    pSumM += nextD
                }
            }
            activePuddleCellCount = pCells
            meanLowSpotPuddleMm = if (pCells > 0) (pSumM / pCells.toFloat()) * 1000.0f else 0f
            return
        }

        // Full 2D Topographic D8 Rain Interception, Overland Sheet Runoff into Low Spots & Soil Infiltration!
        runoffScratchM.fill(0f)
        val sx = reg.sizeX
        val sz = reg.sizeZ
        // Rainfall rate scaled so storm showers visibly pool in topographic concavities within seconds
        val precipInputM = rainRate01 * 0.0052f * dt

        val libCx = extX * 0.22f
        val libCz = extZ * 0.76f
        val pavCx = extX * 0.50f
        val pavCz = extZ * 0.50f

        for (z in 1 until sz - 1) {
            val wz = (z + 0.5f) * reg.cellSizeZ
            for (x in 1 until sx - 1) {
                val wx = (x + 0.5f) * reg.cellSizeX
                val i2 = reg.idx2D(x, z)
                if (reg.waterDepthM[i2] > 0.035f) continue

                // Building roof shelter & eave-drip concentration:
                val dxLib = abs(wx - libCx)
                val dzLib = abs(wz - libCz)
                val underLibRoof = dxLib < 3.15f && dzLib < 2.45f
                val onLibEaveDrip = !underLibRoof && dxLib in 3.15f..3.95f && dzLib <= 2.75f
                val pavR = kotlin.math.hypot(wx - pavCx, wz - pavCz)
                val underPavDome = pavR in 0.95f..3.05f
                val onPavEaveDrip = pavR in 3.05f..3.75f

                val roofFactor = when {
                    underLibRoof || underPavDome -> 0.0f
                    onLibEaveDrip || onPavEaveDrip -> 2.35f // Roof runoff pours off eaves and pools below!
                    else -> 1.0f - 0.34f * reg.canopyShadow2D[i2].coerceIn(0f, 1f)
                }

                val prevD = lowSpotRainPuddleDepthM[i2]
                var curD = prevD + precipInputM * roofFactor

                // 1) Coalescing 4-Neighbor Shallow-Water Free-Surface Equalization:
                //    When adjacent puddles touch (or exceed surface-tension sill 0.8mm), they physically combine
                //    and flow along total hydraulic head H = z_ground + h_water toward deeper ground!
                val hHere = reg.terrainElevationM[i2] + curD
                val nEast = reg.idx2D(x + 1, z)
                val nWest = reg.idx2D(x - 1, z)
                val nSouth = reg.idx2D(x, z + 1)
                val nNorth = reg.idx2D(x, z - 1)
                val nbrs = intArrayOf(nEast, nWest, nSouth, nNorth)
                for (nbIdx in nbrs) {
                    if (curD <= 0.0006f) break
                    val dNbr = lowSpotRainPuddleDepthM[nbIdx]
                    val touching = (curD >= 0.0012f && dNbr >= 0.0010f)
                    val headDiff = hHere - (reg.terrainElevationM[nbIdx] + dNbr)
                    val sill = if (touching) 0.0002f else 0.0014f
                    if (headDiff > sill) {
                        val q = min(curD * 0.24f, (headDiff - sill) * (if (touching) 0.42f else 0.22f))
                        curD -= q
                        runoffScratchM[nbIdx] += q * 0.98f
                    }
                }

                // 2) Steepest D8 overland drainage into deeper basins
                val cap = depressionCapacityM[i2]
                val downIdx = d8DownstreamIdx[i2]
                if (curD > cap * 0.35f && downIdx >= 0) {
                    val mobileHead = (curD - cap * 0.35f).coerceAtLeast(0f)
                    val slopeM = (reg.terrainElevationM[i2] + curD - reg.terrainElevationM[downIdx] - lowSpotRainPuddleDepthM[downIdx])
                        .coerceAtLeast(0f)
                    val drainFrac = (0.34f + 1.7f * slopeM).coerceIn(0.08f, 0.72f)
                    val routed = min(mobileHead, mobileHead * drainFrac)
                    curD -= routed
                    runoffScratchM[downIdx] += routed * 0.96f
                }
                runoffScratchM[i2] += curD
            }
        }

        var puddleSumM = 0f
        var puddleCells = 0
        val invDt = 1.0f / dt
        for (z in 1 until sz - 1) {
            for (x in 1 until sx - 1) {
                val i2 = reg.idx2D(x, z)
                if (reg.waterDepthM[i2] > 0.035f) {
                    lowSpotRainPuddleDepthM[i2] = 0f
                    puddleRatePerSecM[i2] = 0f
                    continue
                }
                val s0 = reg.idxSoil(x, 0, z)
                val soilSat = reg.soilMoistureW[s0].coerceIn(0f, 1f)
                val beforeD = lowSpotRainPuddleDepthM[i2]
                var dNow = runoffScratchM[i2]

                if (dNow > 1.0e-5f) {
                    // Green-Ampt style infiltration into topsoil (slows as soil approaches saturation, allowing puddles to persist in hollows!)
                    val infilM = min(dNow, (0.00055f * (1.08f - soilSat) + 0.00012f) * dt)
                    val evapM = if (!isRaining) min(dNow - infilM, (0.00045f * (0.35f + sunWarmth01) * (1.1f - avgRh)) * dt) else 0f
                    dNow = (dNow - infilM - evapM).coerceIn(0f, 0.098f)
                    if (infilM > 0f) {
                        val nextS0 = (soilSat + infilM * 3.6f).coerceAtMost(0.99f)
                        reg.soilMoistureW[s0] = nextS0
                        // Gravity-driven Darcy vertical percolation to mid-root & deep groundwater soil horizons!
                        if (reg.soilLayers >= 2) {
                            val s1 = reg.idxSoil(x, 1, z)
                            val w1 = reg.soilMoistureW[s1].coerceIn(0f, 1f)
                            val perc01 = ((nextS0 - w1).coerceAtLeast(0f) * 0.14f + infilM * 1.4f) * dt.coerceAtMost(0.25f)
                            reg.soilMoistureW[s1] = (w1 + perc01).coerceAtMost(0.99f)
                            if (reg.soilLayers >= 3) {
                                val s2 = reg.idxSoil(x, 2, z)
                                val w2 = reg.soilMoistureW[s2].coerceIn(0f, 1f)
                                val perc12 = ((reg.soilMoistureW[s1] - w2).coerceAtLeast(0f) * 0.10f + perc01 * 0.55f)
                                reg.soilMoistureW[s2] = (w2 + perc12).coerceAtMost(0.99f)
                            }
                        }
                    }
                }
                // Low-spot basins retain pooled rainwater up to depressionCapacityM; convex ridges shed thin film fast
                val maxPool = (depressionCapacityM[i2] * 1.25f).coerceAtLeast(if (isRaining) 0.0022f else 0.0004f)
                dNow = dNow.coerceIn(0f, maxPool)
                lowSpotRainPuddleDepthM[i2] = dNow
                puddleRatePerSecM[i2] = ((dNow - beforeD) * invDt).coerceIn(-0.02f, 0.04f)

                if (dNow >= 0.0018f) {
                    puddleCells++
                    puddleSumM += dNow
                }
            }
        }
        activePuddleCellCount = puddleCells
        meanLowSpotPuddleMm = if (puddleCells > 0) (puddleSumM / puddleCells.toFloat()) * 1000.0f else 0f
    }

    private val puddleContourPath = Path()
    private val puddleRipplePath = Path()
    private val puddleRingSx = FloatArray(8)
    private val puddleRingSy = FloatArray(8)
    private val puddleRingOk = BooleanArray(8)
    private val puddleDirX = floatArrayOf(1f, 0.70710677f, 0f, -0.70710677f, -1f, -0.70710677f, 0f, 0.70710677f)
    private val puddleDirZ = floatArrayOf(0f, 0.70710677f, 1f, 0.70710677f, 0f, -0.70710677f, -1f, -0.70710677f)

    private fun buildClosedCatmullRomPath(
        outPath: Path,
        sx: FloatArray,
        sy: FloatArray,
        count: Int,
    ) {
        outPath.reset()
        outPath.moveTo(sx[0], sy[0])
        for (i in 0 until count) {
            val iPrev = (i - 1 + count) % count
            val iNext = (i + 1) % count
            val iNext2 = (i + 2) % count
            val cp1x = sx[i] + (sx[iNext] - sx[iPrev]) / 6.0f
            val cp1y = sy[i] + (sy[iNext] - sy[iPrev]) / 6.0f
            val cp2x = sx[iNext] - (sx[iNext2] - sx[i]) / 6.0f
            val cp2y = sy[iNext] - (sy[iNext2] - sy[i]) / 6.0f
            outPath.cubicTo(cp1x, cp1y, cp2x, cp2y, sx[iNext], sy[iNext])
        }
        outPath.close()
    }

    /**
     * Renders world-locked, C^1 Catmull-Rom tangent-smoothed rain puddles across terrain hollows +
     * dispersed refractive petal-clinging dew beads on individual flower corollas in Canvas mode.
     */
    fun drawLowSpotRainPuddlesAndFlowerDewCanvas(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        simTimeSec: Float,
        cameraZoom: Float,
        d: Float,
        projector: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        fillPaint.shader = null
        val isDay = solar.sunAboveHorizon
        val isRaining = sky.isPrecipitating

        // 1) World-Locked Topographic Low-Spot Rain Accumulation Puddles (C^1 tangent-smoothed contours)
        if (activePuddleCellCount > 0 && lowSpotRainPuddleDepthM.size == reg.cellCount2D()) {
            val sx = reg.sizeX
            val sz = reg.sizeZ
            for (z in 1 until sz - 1) {
                for (x in 1 until sx - 1) {
                    val i2 = reg.idx2D(x, z)
                    val depthM = lowSpotRainPuddleDepthM[i2]
                    if (depthM < 0.0018f) continue
                    val wx = (x + 0.5f) * reg.cellSizeX
                    val wz = (z + 0.5f) * reg.cellSizeZ
                    val wy = reg.terrainHeightAt(wx, wz) + 0.011f
                    projector(wx, wy, wz, projScratch)
                    if (projScratch[3] <= 0f) continue
                    val sc = projScratch[2].coerceIn(0.08f, 12.0f)
                    val baseR = (0.36f + min(0.24f, depthM * 12f)) * reg.cellSizeX

                    var okCount = 0
                    for (k in 0 until 8) {
                        val dxDir = puddleDirX[k]
                        val dzDir = puddleDirZ[k]
                        val nX = x + (if (dxDir > 0.35f) 1 else if (dxDir < -0.35f) -1 else 0)
                        val nZ = z + (if (dzDir > 0.35f) 1 else if (dzDir < -0.35f) -1 else 0)
                        val nWet = nX in 0 until sx && nZ in 0 until sz && lowSpotRainPuddleDepthM[reg.idx2D(nX, nZ)] >= 0.0018f
                        val isDiag = (k and 1) == 1
                        val rK = if (nWet) {
                            reg.cellSizeX * (if (isDiag) 0.68f else 0.62f)
                        } else {
                            baseR * (0.88f + 0.14f * sin(k * 2.356f + x * 1.7f + z * 2.3f))
                        }
                        val px = wx + dxDir * rK
                        val pz = wz + dzDir * rK
                        val py = reg.terrainHeightAt(px, pz) + 0.011f
                        projector(px, py, pz, projScratch)
                        if (projScratch[3] > 0f) {
                            puddleRingSx[k] = projScratch[0]
                            puddleRingSy[k] = projScratch[1]
                            puddleRingOk[k] = true
                            okCount++
                        } else {
                            puddleRingOk[k] = false
                        }
                    }
                    if (okCount < 8) continue

                    val alpha = (72 + (depthM * 2600f).toInt()).coerceIn(68, 198)
                    val skyReflectCol = if (isDay) {
                        Color.argb(alpha, 96, 178, 224)
                    } else {
                        Color.argb(alpha, 34, 78, 118)
                    }
                    buildClosedCatmullRomPath(puddleContourPath, puddleRingSx, puddleRingSy, 8)
                    fillPaint.color = skyReflectCol
                    canvas.drawPath(puddleContourPath, fillPaint)

                    // Fresnel specular sky sheen along the world-locked C^1 contour
                    linePaint.style = Paint.Style.STROKE
                    linePaint.strokeWidth = max(0.8f, 1.0f * d)
                    linePaint.color = Color.argb((alpha * 0.65f).toInt(), 196, 238, 255)
                    canvas.drawPath(puddleContourPath, linePaint)

                    // World-projected concentric raindrop ripple ring
                    if (isRaining && sc > 0.22f) {
                        val ripPhase = ((simTimeSec * 1.9f + (x * 0.37f + z * 0.61f)) % 1.0f)
                        val rScale = 0.16f + 0.66f * ripPhase
                        val rAlpha = ((1.0f - ripPhase) * 155f).toInt().coerceIn(10, 155)
                        var ripOk = true
                        for (k in 0 until 8) {
                            val rpx = wx + puddleDirX[k] * baseR * rScale
                            val rpz = wz + puddleDirZ[k] * baseR * rScale
                            val rpy = reg.terrainHeightAt(rpx, rpz) + 0.013f
                            projector(rpx, rpy, rpz, projScratch)
                            if (projScratch[3] > 0f) {
                                puddleRingSx[k] = projScratch[0]
                                puddleRingSy[k] = projScratch[1]
                            } else {
                                ripOk = false
                                break
                            }
                        }
                        if (ripOk) {
                            buildClosedCatmullRomPath(puddleRipplePath, puddleRingSx, puddleRingSy, 8)
                            linePaint.color = Color.argb(rAlpha, 224, 248, 255)
                            canvas.drawPath(puddleRipplePath, linePaint)
                        }
                    }
                }
            }
        }

        // 2) Reflective Concentric-Ring Flower & Foliage Dew Drops (outer meniscus rim + sky dome + concentric inner caustic ring + Fresnel glint!)
        if (activeClingingDewCount > 0) {
            val sunGlintGain = if (isDay) (0.62f + 0.38f * sin(solar.solarElevationRad).coerceIn(0f, 1f)) else 0.42f
            linePaint.style = Paint.Style.STROKE
            for (i in dewBeads.indices) {
                val b = dewBeads[i]
                if (b.radiusMm < 0.09f) continue
                projector(b.worldX, b.worldY, b.worldZ, projScratch)
                if (projScratch[3] <= 0f) continue
                val sc = projScratch[2].coerceIn(0.10f, 14.0f)
                if (sc * cameraZoom < 0.36f && (i and 1) == 1) continue

                val rPx = ((1.05f + b.radiusMm * 1.45f) * d * sc.coerceIn(0.58f, 3.6f)).coerceIn(1.35f * d, 6.2f * d)
                val sx = projScratch[0]
                val sy = projScratch[1]
                val shimmer = 0.76f + 0.24f * sin(simTimeSec * 3.4f + b.glintPhaseRad)

                // Layer 1: Dark teal refractive shadow rim
                fillPaint.color = if (isDay) Color.argb(150, 22, 68, 86) else Color.argb(145, 14, 38, 62)
                canvas.drawCircle(sx, sy, rPx * 1.12f, fillPaint)

                // Layer 2: Translucent sky-tinted refractive lens dome
                fillPaint.color = when (b.substrateKind) {
                    DewSubstrateKind.CLOVER_PETAL ->
                        if (b.pinkCorollaHost) Color.argb(185, 212, 238, 255) else Color.argb(190, 186, 236, 255)
                    DewSubstrateKind.GRASS_BLADE -> Color.argb(185, 178, 240, 234)
                    DewSubstrateKind.WOODLAND_BUSH_LEAF -> Color.argb(185, 172, 236, 240)
                    DewSubstrateKind.BOULDER_CREST_MOSS -> Color.argb(180, 184, 224, 248)
                    DewSubstrateKind.FALLEN_LOG_BARK -> Color.argb(176, 206, 228, 244)
                }
                canvas.drawCircle(sx, sy, rPx, fillPaint)

                // Layer 3: Concentric internal refraction rings (nested luminous circles within the dot!)
                linePaint.strokeWidth = max(0.65f * d, rPx * 0.14f)
                linePaint.color = Color.argb((195f * sunGlintGain).toInt().coerceIn(80, 225), 228, 250, 255)
                canvas.drawCircle(sx, sy, rPx * 0.72f, linePaint)
                linePaint.strokeWidth = max(0.55f * d, rPx * 0.11f)
                linePaint.color = Color.argb((165f * sunGlintGain * shimmer).toInt().coerceIn(70, 210), 125, 211, 252)
                canvas.drawCircle(sx, sy, rPx * 0.42f, linePaint)

                // Layer 4: Crisp offset upper-sunward Fresnel specular catchlight
                val glintA = (250f * sunGlintGain * shimmer).toInt().coerceIn(130, 255)
                fillPaint.color = Color.argb(glintA, 255, 255, 255)
                canvas.drawCircle(sx - rPx * 0.28f, sy - rPx * 0.30f, max(0.60f * d, rPx * 0.28f), fillPaint)
            }
        }
    }
}
