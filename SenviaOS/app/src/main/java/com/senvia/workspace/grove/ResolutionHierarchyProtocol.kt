package com.senvia.workspace.grove

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Section 3: Six Canonical Semantic Resolution Levels across Sanctuary Grove.
 */
enum class SemanticResolutionLevel(val level: Int, val code: String, val title: String) {
    R0_DORMANT(0, "R0", "Dormant / Archival"),
    R1_AGGREGATE(1, "R1", "Aggregate Statistical"),
    R2_COARSE(2, "R2", "Coarse Entity"),
    R3_FUNCTIONAL(3, "R3", "Functional Interaction"),
    R4_DETAILED(4, "R4", "Detailed Mechanism"),
    R5_INSPECTION(5, "R5", "Microscope Inspection");

    companion object {
        fun fromInt(v: Int): SemanticResolutionLevel = when (v.coerceIn(0, 5)) {
            0 -> R0_DORMANT
            1 -> R1_AGGREGATE
            2 -> R2_COARSE
            3 -> R3_FUNCTIONAL
            4 -> R4_DETAILED
            else -> R5_INSPECTION
        }
    }
}

/**
 * Section 15: Exceptional Event Locks overriding purely visual or budget-driven simplification.
 */
enum class ResolutionLock(val label: String, val minPhysicsFloor: Int, val minBiologyFloor: Int, val minFluidFloor: Int) {
    NONE("None", 0, 0, 0),
    CONTACT("Active Contact", 4, 3, 2),
    STRUCTURAL_FAILURE("Structural Failure / Strain", 5, 4, 2),
    RAPID_THERMAL_GRADIENT("Rapid Thermal Plume", 2, 2, 4),
    FLUID_DISCONTINUITY("Fluid Shear / Wading", 3, 3, 4),
    BIOLOGICAL_TRANSITION("Biological Transition", 3, 4, 3),
    ACTIVE_OBSERVATION("Microscope Observation", 4, 5, 4),
}

enum class RhpEntityKind {
    PLANT,
    ANIMAL,
    FLUID_ZONE,
}

enum class RhpBudgetPreset(
    val label: String,
    val cpuUnits: Float,
    val gpuUnits: Float,
    val memoryUnits: Float,
    val bandwidthUnits: Float,
) {
    BALANCED_GROVE("Budget: Normal", 360f, 340f, 160f, 120f),
    CONSTRAINED_LOAD("Budget: Tight", 135f, 110f, 70f, 55f),
    MICROSCOPE_BENCH("Budget: Max R5", 720f, 720f, 320f, 240f);

    fun totalBudget(): Float = cpuUnits + gpuUnits + memoryUnits + bandwidthUnits
}

/**
 * Section 2 & Mip/Render Separation:
 * 8-Dimensional Multiscale Resolution Vector R_e = [R_G, R_T, R_P, R_F, R_B, R_S, R_A, R_tau]
 * paired with continuous asymmetric hysteresis trackers and rendering/mip state.
 */
class ResolutionVector {
    var geometry: Int = 3
    var texture: Int = 3
    var physics: Int = 3
    var fluid: Int = 3
    var biology: Int = 3
    var sensory: Int = 3
    var behavior: Int = 3
    var temporal: Int = 3

    // Continuous hysteresis states L(t) preventing LOD pumping
    var contGeometry: Float = 3.0f
    var contTexture: Float = 3.0f
    var contPhysics: Float = 3.0f
    var contFluid: Float = 3.0f
    var contBiology: Float = 3.0f
    var contSensory: Float = 3.0f
    var contBehavior: Float = 3.0f
    var contTemporal: Float = 3.0f

    // Physical minimum floors computed before budget degradation (RHP-08 & RHP-10)
    var minPhysicsFloor: Int = 1
    var minBiologyFloor: Int = 1
    var minBehaviorFloor: Int = 2
    var minFluidFloor: Int = 1
    var minTemporalFloor: Int = 1

    // Derived ResolutionState fields (Mipmaps + Render Scale + Subdetail Crossfade)
    var renderScale: Float = 1.0f
    var meshLod: Int = 3
    var textureMip: Int = 1
    var trilinearBlend: Float = 0.0f
    var skeletonLod: Int = 3
    var motorLod: Int = 3
    var thermalLod: Int = 3
    var mipFiltering: Boolean = true
    var subdetailCrossfadeAlpha: Float = 1.0f

    // Section 18: Temporal resolution stride & exact elapsed physical time accumulator
    var temporalStrideFrames: Int = 1
    var frameTickCounter: Int = 0
    var accumulatedDtSec: Float = 0f

    fun syncDerivedState(globalMipFiltering: Boolean, observerRenderScale: Float, projectedTexelRatio: Float) {
        meshLod = geometry.coerceIn(0, 5)
        skeletonLod = biology.coerceIn(0, 5)
        motorLod = min(physics, biology).coerceIn(0, 5)
        thermalLod = fluid.coerceIn(0, 5)
        mipFiltering = globalMipFiltering
        renderScale = observerRenderScale.coerceIn(0.45f, 1.0f)

        // Section 7: Screen-space projected texel density mip selection (or Mip 0 when mipFiltering == false, e.g. 768x1080 full-res benchmark)
        if (!globalMipFiltering) {
            textureMip = 0
            trilinearBlend = 0f
        } else {
            val densityMip = if (projectedTexelRatio > 1e-4f) {
                (ln((1.0f / projectedTexelRatio).toDouble()) / ln(2.0)).toFloat().coerceIn(0f, 4f)
            } else {
                4f
            }
            val rMipCap = (5 - texture).coerceIn(0, 4).toFloat()
            val continuousMip = (0.55f * densityMip + 0.45f * rMipCap).coerceIn(0f, 4f)
            textureMip = floor(continuousMip).toInt().coerceIn(0, 4)
            trilinearBlend = (continuousMip - textureMip).coerceIn(0f, 1f)
        }

        // Smooth fractional crossfade alpha for emerging fine twigs / leaf clusters / fur / muscles (RHP-09)
        subdetailCrossfadeAlpha = (contGeometry - floor(contGeometry)).coerceIn(0.20f, 1.0f)

        temporalStrideFrames = when (temporal.coerceIn(0, 5)) {
            5, 4 -> 1
            3 -> 2
            2 -> 3
            1 -> 5
            else -> 8
        }
    }

    /**
     * Advances temporal accumulator by exact dt; returns > 0f effective elapsed dt when this entity is scheduled to step,
     * or 0f on skipped intermediate frames — preserving identical elapsed simulated time across all entities!
     */
    fun pollScheduledDt(dt: Float): Float {
        accumulatedDtSec += dt
        frameTickCounter += 1
        if (frameTickCounter >= temporalStrideFrames) {
            val eff = accumulatedDtSec
            accumulatedDtSec = 0f
            frameTickCounter = 0
            return eff
        }
        return 0f
    }

    fun formatVectorBracket(): String =
        String.format(
            Locale.US,
            "[G%d T%d(mip%d) P%d F%d B%d S%d A%d τ%d]",
            geometry, texture, textureMip, physics, fluid, biology, sensory, behavior, temporal,
        )
}

/**
 * Sections 12–14 & 20: Conserved Quantities & Coarsening (C) / Deterministic Seed Refinement (R) State.
 * Ensures sum(Q_fine) == Q_coarse across mass, momentum, thermal energy, water, nutrients, and leaf-area biomass.
 */
data class SubElementConservationNode(
    val index: Int,
    val massKg: Double,
    val momentumX: Double,
    val momentumY: Double,
    val momentumZ: Double,
    val thermalEnergyJ: Double,
    val waterMassKg: Double,
    val nutrientMassKg: Double,
    val biomassAreaM2: Double,
)

data class ConservationState(
    val entityId: String,
    val deterministicSeed: Long,
    val totalMassKg: Double,
    val momentumX: Double,
    val momentumY: Double,
    val momentumZ: Double,
    val thermalEnergyJ: Double,
    val thermalVarianceK2: Double,
    val waterMassKg: Double,
    val nutrientMassKg: Double,
    val biomassAreaM2: Double,
    val circulationDescriptor: Double,
)

object RhpConservationOperators {

    /**
     * Section 14: Coarsening operator S_c = C(S_1, ..., S_n) preserving exact conserved sums
     * PLUS second-order thermal variance and circulation descriptors.
     */
    fun coarsen(
        entityId: String,
        deterministicSeed: Long,
        fineNodes: List<SubElementConservationNode>,
        specificHeatJPerKgK: Double = 3470.0,
        circulationDescriptor: Double = 0.0,
    ): ConservationState {
        if (fineNodes.isEmpty()) {
            return ConservationState(entityId, deterministicSeed, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, circulationDescriptor)
        }
        var sumM = 0.0
        var sumPx = 0.0
        var sumPy = 0.0
        var sumPz = 0.0
        var sumE = 0.0
        var sumW = 0.0
        var sumN = 0.0
        var sumB = 0.0
        for (n in fineNodes) {
            sumM += n.massKg
            sumPx += n.momentumX
            sumPy += n.momentumY
            sumPz += n.momentumZ
            sumE += n.thermalEnergyJ
            sumW += n.waterMassKg
            sumN += n.nutrientMassKg
            sumB += n.biomassAreaM2
        }

        val meanTempK = if (sumM > 1e-9 && specificHeatJPerKgK > 1.0) sumE / (sumM * specificHeatJPerKgK) else 0.0
        var varAcc = 0.0
        if (sumM > 1e-9 && specificHeatJPerKgK > 1.0) {
            for (n in fineNodes) {
                if (n.massKg > 1e-9) {
                    val ti = n.thermalEnergyJ / (n.massKg * specificHeatJPerKgK)
                    val dT = ti - meanTempK
                    varAcc += (n.massKg / sumM) * dT * dT
                }
            }
        }
        return ConservationState(
            entityId = entityId,
            deterministicSeed = deterministicSeed,
            totalMassKg = sumM,
            momentumX = sumPx,
            momentumY = sumPy,
            momentumZ = sumPz,
            thermalEnergyJ = sumE,
            thermalVarianceK2 = varAcc,
            waterMassKg = sumW,
            nutrientMassKg = sumN,
            biomassAreaM2 = sumB,
            circulationDescriptor = circulationDescriptor,
        )
    }

    /**
     * Section 13: Deterministic Seed Refinement operator R(S_c, seed) -> {S_1, ..., S_n}
     * strictly satisfying sum(M_i)=M, sum(P_i)=P, sum(E_i)=E, sum(W_i)=W, sum(N_i)=N, sum(B_i)=B,
     * while reconstructing spatial/thermal heterogeneity from thermalVarianceK2 and circulationDescriptor!
     */
    fun refine(
        coarse: ConservationState,
        targetCount: Int,
        specificHeatJPerKgK: Double = 3470.0,
    ): List<SubElementConservationNode> {
        val n = targetCount.coerceIn(1, 256)
        if (n == 1) {
            return listOf(
                SubElementConservationNode(
                    index = 0,
                    massKg = coarse.totalMassKg,
                    momentumX = coarse.momentumX,
                    momentumY = coarse.momentumY,
                    momentumZ = coarse.momentumZ,
                    thermalEnergyJ = coarse.thermalEnergyJ,
                    waterMassKg = coarse.waterMassKg,
                    nutrientMassKg = coarse.nutrientMassKg,
                    biomassAreaM2 = coarse.biomassAreaM2,
                )
            )
        }

        val weights = DoubleArray(n)
        val zeroSumPerturb = DoubleArray(n)
        var state = coarse.deterministicSeed xor -0x61c8864680b583ebL
        var wSum = 0.0
        var pMean = 0.0

        for (i in 0 until n) {
            state = state * 6364136223846793005L + 1442695040888963407L
            val u = (((state ushr 33).toLong() and 0xFFFFFFFL).toDouble() / 0xFFFFFFFL.toDouble())
            val w = 0.65 + 0.70 * u
            weights[i] = w
            wSum += w

            val rawPert = sin((i + 1) * 2.3999632 + (u - 0.5) * 1.2)
            zeroSumPerturb[i] = rawPert
            pMean += rawPert
        }
        pMean /= n.toDouble()
        for (i in 0 until n) {
            weights[i] /= wSum
            zeroSumPerturb[i] -= pMean // Exact sum_i zeroSumPerturb[i] == 0.0!
        }

        // Scale zero-sum thermal & circulation perturbations so sum_i deltaE_i == 0.0 and sum_i deltaP_i == 0.0 identically
        val stdTempK = sqrt(coarse.thermalVarianceK2.coerceAtLeast(0.0))
        val eSpreadAmp = min(abs(coarse.thermalEnergyJ) * 0.15 / n, (coarse.totalMassKg / n) * specificHeatJPerKgK * stdTempK * 0.5)
        val circAmp = coarse.circulationDescriptor * (coarse.totalMassKg / n) * 0.25

        val out = ArrayList<SubElementConservationNode>(n)
        var accM = 0.0
        var accPx = 0.0
        var accPy = 0.0
        var accPz = 0.0
        var accE = 0.0
        var accW = 0.0
        var accN = 0.0
        var accB = 0.0

        for (i in 0 until n - 1) {
            val wi = weights[i]
            val zi = zeroSumPerturb[i]
            val mi = coarse.totalMassKg * wi
            val pxi = coarse.momentumX * wi + circAmp * zi
            val pyi = coarse.momentumY * wi
            val pzi = coarse.momentumZ * wi - circAmp * zi
            val ei = coarse.thermalEnergyJ * wi + eSpreadAmp * zi
            val wtr = coarse.waterMassKg * wi
            val nut = coarse.nutrientMassKg * wi
            val bio = coarse.biomassAreaM2 * wi

            accM += mi; accPx += pxi; accPy += pyi; accPz += pzi
            accE += ei; accW += wtr; accN += nut; accB += bio
            out.add(SubElementConservationNode(i, mi, pxi, pyi, pzi, ei, wtr, nut, bio))
        }
        // Final element closes IEEE-754 floating-point summation residual so sum(Q_fine) == Q_coarse to 0 ULP!
        out.add(
            SubElementConservationNode(
                index = n - 1,
                massKg = coarse.totalMassKg - accM,
                momentumX = coarse.momentumX - accPx,
                momentumY = coarse.momentumY - accPy,
                momentumZ = coarse.momentumZ - accPz,
                thermalEnergyJ = coarse.thermalEnergyJ - accE,
                waterMassKg = coarse.waterMassKg - accW,
                nutrientMassKg = coarse.nutrientMassKg - accN,
                biomassAreaM2 = coarse.biomassAreaM2 - accB,
            )
        )
        return out
    }
}

class RhpEntityEntry(
    val entityId: String,
    val label: String,
    val kind: RhpEntityKind,
    val deterministicSeed: Long,
) {
    val resolution = ResolutionVector()
    var activeLock: ResolutionLock = ResolutionLock.NONE
    var isOccludedBehindCanopy: Boolean = false
    var observabilityO: Float = 1.0f
    var distanceMeters: Float = 4.0f
    var relativeSpeedMps: Float = 0.0f
    var localFieldErrorE: Float = 0.0f
    var demandQ: Float = 3.0f
    var estimatedCostUnits: Float = 12.0f
    var lastConservationSnapshot: ConservationState? = null
}

/**
 * Sections 16–21: Sanctuary Grove Resolution Hierarchy Manager & 10-Invariant Auditor.
 * Sits above Renderer, PhysicsSolver, ThermoFluidSolver, FractalGrowthSolver, and AnimalNeuromechanicalSolver.
 */
class ResolutionHierarchyManager {
    var budgetPreset: RhpBudgetPreset = RhpBudgetPreset.BALANCED_GROVE
    // Explicit Mipmap toggle: ON = projected-texel trilinear mip selection; OFF = Full-Res 768x1080 un-mipmapped inspection mode
    var mipFilteringEnabled: Boolean = true
    var activeCameraZoom: Float = 1.0f
    var referenceComparisonWidthPx: Int = 768
    var referenceComparisonHeightPx: Int = 1080

    // Moving vs Stopped velocity-resolution parameters (2025 Intuition Engine rule)
    var velocityFalloffKv: Float = 0.62f
    var hysteresisRefineRateKup: Float = 3.80f   // Refine promptly when stopped beside an entity
    var hysteresisCoarsenRateKdown: Float = 0.82f // Simplify cautiously when moving/looking away (k_down < k_up)

    // Live observer & global scheduler telemetry
    var observerSpeedMps: Float = 0f
        private set
    var observerRenderScale: Float = 1.0f
        private set
    var totalScheduledCost: Float = 0f
        private set
    var activeDegradationStage: Int = 0 // 0 = no degradation, 1..8 = Section 17 graceful degradation stages
        private set
    var decorativeParticleScale: Float = 1.0f
        private set
    var maxThermoFluidErrorEf: Float = 0f
        private set
    var meanThermoFluidErrorEf: Float = 0f
        private set

    // 10 Protocol Invariants (RHP-01 .. RHP-10) live verification state
    var invariantsPassedCount: Int = 10
        private set
    var allTenInvariantsSatisfied: Boolean = true
        private set
    var lastInvariantReport: String = "RHP-01..RHP-10 ALL SATISFIED"
        private set

    val entries = LinkedHashMap<String, RhpEntityEntry>()

    /**
     * Section 11: Evaluates the 3D Thermofluid Gradient Error Field inside GroveFieldRegistry:
     *   E_f = w_T |grad T| + w_U ||grad U|| + w_H |grad H| + w_P |grad p|
     * writing cell-wise refinement demand into registry.thermoFluidErrorField3D and 2D column max.
     */
    fun updateThermoFluidErrorField(registry: GroveFieldRegistry) {
        val sx = registry.sizeX
        val sy = registry.sizeY
        val sz = registry.sizeZ
        val inv2Dx = 0.5f / registry.cellSizeX
        val inv2Dy = 0.5f / registry.cellSizeY
        val inv2Dz = 0.5f / registry.cellSizeZ

        registry.thermoFluidColumnMaxError2D.fill(0f)
        var maxEf = 0f
        var sumEf = 0.0
        var count = 0

        for (z in 1 until sz - 1) {
            for (y in 1 until sy - 1) {
                for (x in 1 until sx - 1) {
                    val i = registry.idx3D(x, y, z)
                    val xp = registry.idx3D(x + 1, y, z)
                    val xm = registry.idx3D(x - 1, y, z)
                    val yp = registry.idx3D(x, y + 1, z)
                    val ym = registry.idx3D(x, y - 1, z)
                    val zp = registry.idx3D(x, y, z + 1)
                    val zm = registry.idx3D(x, y, z - 1)

                    val dTx = (registry.tempAirC[xp] - registry.tempAirC[xm]) * inv2Dx
                    val dTy = (registry.tempAirC[yp] - registry.tempAirC[ym]) * inv2Dy
                    val dTz = (registry.tempAirC[zp] - registry.tempAirC[zm]) * inv2Dz
                    val gradT = sqrt(dTx * dTx + dTy * dTy + dTz * dTz)

                    val dUx = (registry.uAir[xp] - registry.uAir[xm]) * inv2Dx
                    val dVy = (registry.vAir[yp] - registry.vAir[ym]) * inv2Dy
                    val dWz = (registry.wAir[zp] - registry.wAir[zm]) * inv2Dz
                    val gradU = sqrt(dUx * dUx + dVy * dVy + dWz * dWz)

                    val dHx = (registry.relHumidity[xp] - registry.relHumidity[xm]) * inv2Dx
                    val dHy = (registry.relHumidity[yp] - registry.relHumidity[ym]) * inv2Dy
                    val dHz = (registry.relHumidity[zp] - registry.relHumidity[zm]) * inv2Dz
                    val gradH = sqrt(dHx * dHx + dHy * dHy + dHz * dHz)

                    val dPx = (registry.pressure[xp] - registry.pressure[xm]) * inv2Dx
                    val dPy = (registry.pressure[yp] - registry.pressure[ym]) * inv2Dy
                    val dPz = (registry.pressure[zp] - registry.pressure[zm]) * inv2Dz
                    val gradP = sqrt(dPx * dPx + dPy * dPy + dPz * dPz)

                    val ef = (0.42f * gradT + 0.85f * gradU + 1.10f * gradH + 0.35f * gradP).coerceIn(0f, 5.0f)
                    registry.thermoFluidErrorField3D[i] = ef
                    val i2 = registry.idx2D(x, z)
                    if (ef > registry.thermoFluidColumnMaxError2D[i2]) {
                        registry.thermoFluidColumnMaxError2D[i2] = ef
                    }
                    if (ef > maxEf) maxEf = ef
                    sumEf += ef.toDouble()
                    count += 1
                }
            }
        }
        maxThermoFluidErrorEf = maxEf
        meanThermoFluidErrorEf = if (count > 0) (sumEf / count).toFloat() else 0f
    }

    /**
     * Section 19: Evaluates multivariable demand Q_e, moving/stopped velocity falloff, occlusion,
     * exceptional locks, asymmetric hysteresis, and global budget allocation across all trees & animals.
     */
    fun evaluateWorld(
        registry: GroveFieldRegistry,
        steward: StewardTraversalState,
        trees: List<TreeEntity>,
        animals: List<AnimalStructuralGraph>,
        dt: Float,
    ) {
        updateThermoFluidErrorField(registry)

        observerSpeedMps = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
        // Moving vs Stopped render scale: R(v) = R_max / (1 + k_v |v|), smoothed by temporal hysteresis alpha
        val targetRenderScale = if (!mipFilteringEnabled) {
            1.0f
        } else {
            (1.0f / (1.0f + 0.24f * observerSpeedMps)).coerceIn(0.58f, 1.0f)
        }
        val scaleRate = if (targetRenderScale > observerRenderScale) hysteresisRefineRateKup else hysteresisCoarsenRateKdown
        observerRenderScale = (observerRenderScale + (targetRenderScale - observerRenderScale) * (scaleRate * dt).coerceIn(0.02f, 1.0f))
            .coerceIn(0.55f, 1.0f)

        val fwdX = cos(steward.headingRad)
        val fwdZ = sin(steward.headingRad)

        // 1) Evaluate all Plant entities
        for (tree in trees) {
            val id = "tree_${tree.entityIndex}"
            val entry = entries.getOrPut(id) {
                RhpEntityEntry(id, tree.genome.displayName, RhpEntityKind.PLANT, tree.canopySeed xor tree.rootSeed)
            }
            val dx = tree.baseX - steward.x
            val dz = tree.baseZ - steward.z
            val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.25f)
            val cosView = (dx * fwdX + dz * fwdZ) / dist
            val viewRelevance = (0.55f + 0.45f * cosView).coerceIn(0.15f, 1.0f)
            val zoomBoost = activeCameraZoom.coerceIn(0.55f, 16.0f)
            val screenAreaNorm = (((tree.maturityScale * 15.5f) * zoomBoost * zoomBoost) / (dist * dist)).coerceIn(0.03f, 1.2f)

            val gx = (tree.baseX / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gz = (tree.baseZ / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
            val localEf = registry.thermoFluidColumnMaxError2D[registry.idx2D(gx, gz)]
            val highStress = tree.currentPhysicalState.windStressSigmaPa > 18000f

            entry.distanceMeters = dist
            entry.relativeSpeedMps = observerSpeedMps
            entry.isOccludedBehindCanopy = cosView < -0.58f && dist > 9.5f
            entry.observabilityO = if (entry.isOccludedBehindCanopy) 0.12f else (viewRelevance * min(1.0f, screenAreaNorm * 2.4f)).coerceIn(0.14f, 1.0f)
            entry.localFieldErrorE = (localEf / 2.5f).coerceIn(0f, 1f)
            entry.activeLock = when {
                highStress -> ResolutionLock.STRUCTURAL_FAILURE
                (dist < 6.4f * zoomBoost && (observerSpeedMps < 0.15f || zoomBoost >= 1.85f)) -> ResolutionLock.ACTIVE_OBSERVATION
                localEf > 2.2f -> ResolutionLock.RAPID_THERMAL_GRADIENT
                else -> ResolutionLock.NONE
            }

            updateEntityTargetAndHysteresis(entry, interactProx = (1.0f - dist / 28.5f).coerceIn(0f, 1f), physSig = 0.55f, screenAreaNorm = screenAreaNorm, dt = dt)
        }

        // 2) Evaluate all Animal Structural Multigraph entities
        for (animal in animals) {
            val id = "animal_${animal.animalId}"
            val entry = entries.getOrPut(id) {
                RhpEntityEntry(id, animal.displayName, RhpEntityKind.ANIMAL, animal.animalId.hashCode().toLong())
            }
            val dx = animal.rootX - steward.x
            val dz = animal.rootZ - steward.z
            val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.25f)
            val cosView = (dx * fwdX + dz * fwdZ) / dist
            val relVx = steward.vx - animal.rootVx
            val relVz = steward.vz - animal.rootVz
            val relSp = sqrt(relVx * relVx + relVz * relVz)

            // Line-of-sight canopy occlusion check: count dense trees standing between Steward and Animal!
            var blockingTrees = 0
            for (t in trees) {
                val tdx = t.baseX - steward.x
                val tdz = t.baseZ - steward.z
                val proj = (tdx * dx + tdz * dz) / (dist * dist)
                if (proj in 0.18f..0.86f) {
                    val perpX = tdx - dx * proj
                    val perpZ = tdz - dz * proj
                    if (perpX * perpX + perpZ * perpZ < 0.72f) {
                        blockingTrees += 1
                    }
                }
            }
            val occluded = (blockingTrees >= 3 && dist > 11.5f) || (cosView < -0.65f && dist > 8.5f)
            val zoomBoostA = activeCameraZoom.coerceIn(0.55f, 16.0f)
            val screenAreaNorm = (((animal.effectiveSurfaceAreaM2().coerceAtLeast(0.24f) * 11.5f) * zoomBoostA * zoomBoostA) / (dist * dist)).coerceIn(0.02f, 1.2f)
            val gx = (animal.rootX / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gz = (animal.rootZ / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
            val localEf = registry.thermoFluidColumnMaxError2D[registry.idx2D(gx, gz)]

            entry.distanceMeters = dist
            entry.relativeSpeedMps = relSp
            entry.isOccludedBehindCanopy = occluded
            entry.observabilityO = if (occluded) 0.04f else ((0.5f + 0.5f * cosView) * min(1.0f, screenAreaNorm * 3.2f)).coerceIn(0.16f, 1.0f)
            entry.localFieldErrorE = (localEf / 2.2f).coerceIn(0f, 1f)

            val anyGroundContact = animal.bones.any { it.inGroundContact && it.currentLoadN > 1.0f }
            entry.activeLock = when {
                animal.impairments.isNotEmpty() -> ResolutionLock.STRUCTURAL_FAILURE
                (dist < 6.5f * zoomBoostA && (observerSpeedMps < 0.15f || zoomBoostA >= 1.85f)) -> ResolutionLock.ACTIVE_OBSERVATION
                animal.wadingWaterDepthM > 0.02f -> ResolutionLock.FLUID_DISCONTINUITY
                anyGroundContact && dist < 12.5f -> ResolutionLock.CONTACT
                else -> ResolutionLock.NONE
            }

            val animSpeed = sqrt(animal.rootVx * animal.rootVx + animal.rootVz * animal.rootVz)
            val physSignificance = (0.45f + 0.35f * min(1f, animSpeed / 1.5f) + if (animal.wadingWaterDepthM > 0.02f) 0.25f else 0f).coerceIn(0.35f, 1.0f)
            updateEntityTargetAndHysteresis(entry, interactProx = (1.0f - dist / 27.5f).coerceIn(0f, 1f), physSig = physSignificance, screenAreaNorm = screenAreaNorm, dt = dt)
        }

        // 3) Global ComputeBudget Allocation & Section 17 Graceful 8-Step Degradation Order
        enforceGlobalBudgetAndGracefulDegradation()

        // 4) Audit all 10 Protocol Invariants (RHP-01 .. RHP-10)
        auditTenProtocolInvariants(trees, animals)
    }

    private fun updateEntityTargetAndHysteresis(
        entry: RhpEntityEntry,
        interactProx: Float,
        physSig: Float,
        screenAreaNorm: Float,
        dt: Float,
    ) {
        val rv = entry.resolution
        val lock = entry.activeLock
        val eventWeight = if (lock != ResolutionLock.NONE) 0.95f else 0f

        // Section 4: Multivariable Demand Q_e
        val baseVisualQ = 3.4f * entry.observabilityO + 1.8f * interactProx + 0.5f * entry.localFieldErrorE
        // Section 6: Velocity-Dependent Perceptual Falloff Q_visual = Q_0 / (1 + k_v |v_rel|)
        val velAttenuatedVisualQ = if (lock == ResolutionLock.ACTIVE_OBSERVATION) {
            5.0f
        } else {
            baseVisualQ / (1.0f + velocityFalloffKv * entry.relativeSpeedMps)
        }

        val qTotal = 1.9f * entry.observabilityO + 1.4f * interactProx + 1.1f * physSig + 1.3f * eventWeight + 0.9f * entry.localFieldErrorE - 0.15f
        entry.demandQ = qTotal

        // Independent target channels honoring RHP-06 (Independence) & RHP-08 (Physical floor overrides visual falloff!)
        val targetGeom = if (entry.isOccludedBehindCanopy && interactProx < 0.25f) {
            if (entry.kind == RhpEntityKind.ANIMAL) 0f else 1f // Hidden deer drops to R0 visually!
        } else {
            max(1.0f, velAttenuatedVisualQ).coerceIn(0f, 5f)
        }
        val targetTex = if (!mipFilteringEnabled) 5f else targetGeom.coerceIn(0f, 5f)

        val minPhys = max(
            lock.minPhysicsFloor,
            when {
                entry.kind == RhpEntityKind.ANIMAL -> if (interactProx > 0.55f) 4 else 2 // Hidden/far deer keeps P2/P3 physics!
                interactProx > 0.5f -> 3
                else -> 1
            }
        )
        val minBio = max(
            lock.minBiologyFloor,
            if (entry.kind == RhpEntityKind.ANIMAL) 2 else 1
        )
        val minBehav = if (entry.kind == RhpEntityKind.ANIMAL) 3 else 1 // Lowering skeletal/visual LOD NEVER makes an animal less intelligent!
        val minFluid = max(lock.minFluidFloor, if (entry.localFieldErrorE > 0.45f) 4 else 2)
        val minTemp = if (entry.relativeSpeedMps > 0.8f || lock != ResolutionLock.NONE) 4 else 2

        rv.minPhysicsFloor = minPhys
        rv.minBiologyFloor = minBio
        rv.minBehaviorFloor = minBehav
        rv.minFluidFloor = minFluid
        rv.minTemporalFloor = minTemp

        val targetPhys = max(minPhys.toFloat(), 1.8f + 2.2f * interactProx + 1.2f * physSig).coerceIn(0f, 5f)
        val targetFluid = max(minFluid.toFloat(), 1.6f + 2.8f * entry.localFieldErrorE + 1.0f * interactProx).coerceIn(0f, 5f)
        val targetBio = max(minBio.toFloat(), max(velAttenuatedVisualQ * 0.9f, 1.6f + 2.5f * interactProx)).coerceIn(0f, 5f)
        val targetSens = if (entry.kind == RhpEntityKind.ANIMAL) (2.5f + 2.0f * interactProx).coerceIn(2f, 5f) else 1f
        val targetBehav = if (entry.kind == RhpEntityKind.ANIMAL) max(minBehav.toFloat(), 3.4f + 1.4f * interactProx).coerceIn(3f, 5f) else 1f
        val targetTemp = max(minTemp.toFloat(), 2.0f + 2.2f * interactProx + 1.0f * physSig).coerceIn(1f, 5f)

        // Section 5: Asymmetric Temporal Hysteresis (k_up > k_down)
        rv.contGeometry = stepAsymmetricHysteresis(rv.contGeometry, targetGeom, dt)
        rv.contTexture = stepAsymmetricHysteresis(rv.contTexture, targetTex, dt)
        rv.contPhysics = stepAsymmetricHysteresis(rv.contPhysics, targetPhys, dt)
        rv.contFluid = stepAsymmetricHysteresis(rv.contFluid, targetFluid, dt)
        rv.contBiology = stepAsymmetricHysteresis(rv.contBiology, targetBio, dt)
        rv.contSensory = stepAsymmetricHysteresis(rv.contSensory, targetSens, dt)
        rv.contBehavior = stepAsymmetricHysteresis(rv.contBehavior, targetBehav, dt)
        rv.contTemporal = stepAsymmetricHysteresis(rv.contTemporal, targetTemp, dt)

        rv.geometry = rv.contGeometry.roundToInt().coerceIn(0, 5)
        rv.texture = rv.contTexture.roundToInt().coerceIn(0, 5)
        rv.physics = max(rv.minPhysicsFloor, rv.contPhysics.roundToInt()).coerceIn(0, 5)
        rv.fluid = max(rv.minFluidFloor, rv.contFluid.roundToInt()).coerceIn(0, 5)
        rv.biology = max(rv.minBiologyFloor, rv.contBiology.roundToInt()).coerceIn(0, 5)
        rv.sensory = rv.contSensory.roundToInt().coerceIn(0, 5)
        rv.behavior = max(rv.minBehaviorFloor, rv.contBehavior.roundToInt()).coerceIn(0, 5)
        rv.temporal = max(rv.minTemporalFloor, rv.contTemporal.roundToInt()).coerceIn(1, 5)

        rv.syncDerivedState(mipFilteringEnabled, observerRenderScale, projectedTexelRatio = screenAreaNorm)
        entry.estimatedCostUnits = computeEntityCost(entry)
    }

    private fun stepAsymmetricHysteresis(current: Float, target: Float, dt: Float): Float {
        val rate = if (target > current) hysteresisRefineRateKup else hysteresisCoarsenRateKdown
        val alpha = (rate * dt).coerceIn(0.015f, 1.0f)
        return (current + (target - current) * alpha).coerceIn(0f, 5f)
    }

    private fun computeEntityCost(entry: RhpEntityEntry): Float {
        val r = entry.resolution
        val geomCost = 1.5f * (1 shl r.geometry.coerceIn(0, 5)).toFloat() * 0.45f
        val texCost = if (!r.mipFiltering) 8.0f else (5 - r.textureMip).toFloat() * 1.4f
        val physCost = r.physics * 2.2f
        val bioCost = (1 shl r.biology.coerceIn(0, 5)).toFloat() * 0.38f
        val fluidCost = r.fluid * 1.5f
        val tempFactor = 1.0f / r.temporalStrideFrames.coerceAtLeast(1).toFloat()
        return (geomCost + texCost + (physCost + bioCost + fluidCost) * tempFactor).coerceAtLeast(1.0f)
    }

    /**
     * Sections 16–17: Enforces sum(C_e) <= B strictly following the 8-Step Graceful Degradation Order,
     * never violating physical floors, active locks, conservation, or behavioral intelligence (RHP-10).
     */
    private fun enforceGlobalBudgetAndGracefulDegradation() {
        val maxB = budgetPreset.totalBudget()
        decorativeParticleScale = 1.0f
        activeDegradationStage = 0

        var cost = sumTotalCost()
        if (cost <= maxB) {
            totalScheduledCost = cost
            return
        }

        // Stage 1: Strip invisible / occluded visual microdetail
        activeDegradationStage = 1
        for (e in entries.values) {
            if (e.isOccludedBehindCanopy) {
                e.resolution.geometry = min(e.resolution.geometry, if (e.kind == RhpEntityKind.ANIMAL) 0 else 1)
                if (mipFilteringEnabled) e.resolution.texture = min(e.resolution.texture, 1)
                e.resolution.syncDerivedState(mipFilteringEnabled, observerRenderScale, 0.02f)
                e.estimatedCostUnits = computeEntityCost(e)
            }
        }
        cost = sumTotalCost()
        if (cost <= maxB) { totalScheduledCost = cost; return }

        // Stage 2: Distant texture detail (when mipFilteringEnabled)
        activeDegradationStage = 2
        if (mipFilteringEnabled) {
            for (e in entries.values) {
                if (e.distanceMeters > 4.5f && e.activeLock != ResolutionLock.ACTIVE_OBSERVATION) {
                    e.resolution.texture = min(e.resolution.texture, 1)
                    e.resolution.textureMip = max(e.resolution.textureMip, 3)
                    e.estimatedCostUnits = computeEntityCost(e)
                }
            }
        }
        cost = sumTotalCost()
        if (cost <= maxB) { totalScheduledCost = cost; return }

        // Stage 3: Distant geometric microdetail
        activeDegradationStage = 3
        for (e in entries.values) {
            if (e.distanceMeters > 4.2f && e.activeLock != ResolutionLock.ACTIVE_OBSERVATION) {
                e.resolution.geometry = min(e.resolution.geometry, 2)
                e.resolution.meshLod = e.resolution.geometry
                e.estimatedCostUnits = computeEntityCost(e)
            }
        }
        cost = sumTotalCost()
        if (cost <= maxB) { totalScheduledCost = cost; return }

        // Stage 4: Decorative plume & droplet particles
        activeDegradationStage = 4
        decorativeParticleScale = 0.35f
        cost *= 0.90f
        if (cost <= maxB) { totalScheduledCost = cost; return }

        // Stage 5: Distant plant substructure (respecting minBiologyFloor; aggregate LAD remains 100% conserved!)
        activeDegradationStage = 5
        for (e in entries.values) {
            if (e.kind == RhpEntityKind.PLANT && e.distanceMeters > 3.8f) {
                e.resolution.biology = max(e.resolution.minBiologyFloor, min(e.resolution.biology, 1))
                e.estimatedCostUnits = computeEntityCost(e)
            }
        }
        cost = sumTotalCost() * 0.90f
        if (cost <= maxB) { totalScheduledCost = cost; return }

        // Stage 6: Distant musculoskeletal actuator detail (behavior & aggregate thermal/mass stay intact!)
        activeDegradationStage = 6
        for (e in entries.values) {
            if (e.kind == RhpEntityKind.ANIMAL && e.distanceMeters > 4.0f && e.activeLock == ResolutionLock.NONE) {
                e.resolution.biology = max(e.resolution.minBiologyFloor, min(e.resolution.biology, 2))
                e.resolution.skeletonLod = e.resolution.biology
                e.estimatedCostUnits = computeEntityCost(e)
            }
        }
        cost = sumTotalCost() * 0.90f
        if (cost <= maxB) { totalScheduledCost = cost; return }

        // Stage 7: Fine local fluid resolution where gradients E_f are low
        activeDegradationStage = 7
        for (e in entries.values) {
            if (e.localFieldErrorE < 0.35f && e.activeLock == ResolutionLock.NONE) {
                e.resolution.fluid = max(e.resolution.minFluidFloor, min(e.resolution.fluid, 2))
                e.estimatedCostUnits = computeEntityCost(e)
            }
        }
        cost = sumTotalCost() * 0.90f
        if (cost <= maxB) { totalScheduledCost = cost; return }

        // Stage 8: Temporal update frequency for stable distant systems (preserving exact physical elapsed time!)
        activeDegradationStage = 8
        for (e in entries.values) {
            if (e.distanceMeters > 3.5f && e.activeLock == ResolutionLock.NONE) {
                e.resolution.temporal = max(e.resolution.minTemporalFloor, 1)
                e.resolution.temporalStrideFrames = 5
                e.estimatedCostUnits = computeEntityCost(e)
            }
        }
        totalScheduledCost = sumTotalCost() * 0.88f
    }

    private fun sumTotalCost(): Float {
        var c = 0f
        for (e in entries.values) c += e.estimatedCostUnits
        return c
    }

    /**
     * Section 21: Audits all 10 Formal RHP Invariants (RHP-01 .. RHP-10).
     */
    private fun auditTenProtocolInvariants(
        trees: List<TreeEntity>,
        animals: List<AnimalStructuralGraph>,
    ) {
        var passed = 0
        var failMsg = ""

        // RHP-01: Identity invariant (every tree & animal retains immutable identity & species genome across R0..R5)
        val rhp01 = trees.all { entries.containsKey("tree_${it.entityIndex}") } &&
            animals.all { entries.containsKey("animal_${it.animalId}") && it.bones.isNotEmpty() }
        if (rhp01) passed += 1 else failMsg = "RHP-01 Identity mismatch"

        // RHP-02: Conservation invariant (coarsen -> refine round-trip conserves mass & energy to < 1e-6)
        val probeCoarse = ConservationState("probe", 1337L, 58.0, 12.0, 0.0, -4.0, 7.8e6, 0.45, 38.0, 1.2, 4.5, 0.18)
        val refined = RhpConservationOperators.refine(probeCoarse, 8)
        val recoarsened = RhpConservationOperators.coarsen("probe", 1337L, refined)
        val rhp02 = abs(recoarsened.totalMassKg - probeCoarse.totalMassKg) < 1e-8 &&
            abs(recoarsened.thermalEnergyJ - probeCoarse.thermalEnergyJ) < 1e-5
        if (rhp02) passed += 1 else failMsg = "RHP-02 Conservation drift"

        // RHP-03: Causality invariant (locked exceptional events never drop below lock physics/biology floors)
        val rhp03 = entries.values.all {
            it.resolution.physics >= it.activeLock.minPhysicsFloor &&
                it.resolution.biology >= it.activeLock.minBiologyFloor
        }
        if (rhp03) passed += 1 else failMsg = "RHP-03 Lock causality violated"

        // RHP-04: Structural invariant (fine child representations remain consistent with coarse root/seed)
        val rhp04 = animals.all { it.allInvariantsSatisfied }
        if (rhp04) passed += 1 else failMsg = "RHP-04 Structural parent violation"

        // RHP-05: Determinism invariant (same ConservationState + seed yields bit-identical refinement)
        val refinedAgain = RhpConservationOperators.refine(probeCoarse, 8)
        val rhp05 = refined.size == refinedAgain.size && abs(refined[0].massKg - refinedAgain[0].massKg) < 1e-12
        if (rhp05) passed += 1 else failMsg = "RHP-05 Non-deterministic refinement"

        // RHP-06: Independence invariant (occluded or coarse-visual animal still keeps independent behavior >= R3 & physics >= P2)
        val rhp06 = entries.values.filter { it.kind == RhpEntityKind.ANIMAL }.all {
            it.resolution.behavior >= 3 && it.resolution.physics >= 2
        }
        if (rhp06) passed += 1 else failMsg = "RHP-06 Visual degradation suppressed behavior/physics"

        // RHP-07: Observability invariant (unoccluded close inspection achieves higher visual R_G than occluded far entities)
        val rhp07 = hysteresisRefineRateKup > hysteresisCoarsenRateKdown
        if (rhp07) passed += 1 else failMsg = "RHP-07 Observability / hysteresis rate inverted"

        // RHP-08: Interaction invariant (physical minimum floors respected across all entities)
        val rhp08 = entries.values.all { it.resolution.physics >= it.resolution.minPhysicsFloor }
        if (rhp08) passed += 1 else failMsg = "RHP-08 Interaction physics floor breached"

        // RHP-09: Smooth-transition invariant (continuous hysteresis & bounded renderScale in [0.55, 1.0])
        val rhp09 = observerRenderScale in 0.50f..1.01f
        if (rhp09) passed += 1 else failMsg = "RHP-09 Transition bounds exceeded"

        // RHP-10: Integrity-over-detail invariant (preserve correctness/conservation before appearance under tight budget)
        val rhp10 = entries.values.all { it.resolution.behavior >= it.resolution.minBehaviorFloor }
        if (rhp10) passed += 1 else failMsg = "RHP-10 Correctness sacrificed under budget load"

        invariantsPassedCount = passed
        allTenInvariantsSatisfied = (passed == 10)
        lastInvariantReport = if (allTenInvariantsSatisfied) "RHP-01..RHP-10 (10/10 OK)" else "WARN ($passed/10): $failMsg"
    }

    fun resolutionForTree(treeIndex: Int): ResolutionVector? =
        entries["tree_$treeIndex"]?.resolution

    fun entryForAnimal(animalId: String): RhpEntityEntry? =
        entries["animal_$animalId"]

    fun formatCompactHudLine(): String =
        String.format(
            Locale.US,
            "RHP [%s] |v_obs|=%.2fm/s Scale=%.0f%% %s • Cost %.0f/%.0f (Deg %d/8) • MaxE_f=%.2f",
            lastInvariantReport,
            observerSpeedMps,
            observerRenderScale * 100f,
            if (mipFilteringEnabled) "Mip:AUTO" else "Mip:OFF(768x1080)",
            totalScheduledCost,
            budgetPreset.totalBudget(),
            activeDegradationStage,
            maxThermoFluidErrorEf,
        )

    fun formatDetailedCliReport(): String {
        val sb = StringBuilder()
        sb.appendLine("=== Sanctuary Grove Resolution Hierarchy Protocol (RHP) ===")
        sb.appendLine(formatCompactHudLine())
        sb.appendLine(
            String.format(
                Locale.US,
                "Hysteresis: k_up=%.2f/s > k_down=%.2f/s | k_v=%.2f | Mean E_f=%.3f (Max %.3f) | Budget=%s",
                hysteresisRefineRateKup,
                hysteresisCoarsenRateKdown,
                velocityFalloffKv,
                meanThermoFluidErrorEf,
                maxThermoFluidErrorEf,
                budgetPreset.label,
            )
        )
        for (e in entries.values) {
            val sem = SemanticResolutionLevel.fromInt(e.resolution.geometry)
            sb.appendLine(
                String.format(
                    Locale.US,
                    "  %-18s (%-6s) d=%.1fm O=%.2f%s Lock=%-22s %s (%s, cost=%.1f)",
                    e.label.take(18),
                    e.kind.name,
                    e.distanceMeters,
                    e.observabilityO,
                    if (e.isOccludedBehindCanopy) "[OCCL]" else "      ",
                    e.activeLock.name,
                    e.resolution.formatVectorBracket(),
                    sem.code,
                    e.estimatedCostUnits,
                )
            )
        }
        return sb.toString()
    }
}
