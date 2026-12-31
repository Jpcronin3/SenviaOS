package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Locale
import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Configurable surface barometric pressure presets including the dense 30.0 lbs/in^2 (~206.84 kPa, 2.04 atm)
 * atmosphere regime where moist-air density rho_air = P / (R_d * T_v) doubles aerodynamic wing lift, branch wind drag,
 * and Rayleigh sky depth!
 */
enum class GroveBarometricPreset(
    val label: String,
    val psi: Float,
    val pascals: Float,
) {
    STANDARD_14_7_PSI("Air: 14.7 psi (1 atm)", 14.696f, 101_325.0f),
    ELEVATED_22_0_PSI("Air: 22.0 psi (1.5 atm)", 22.000f, 151_684.7f),
    DENSE_30_0_PSI("Air: 30.0 psi (Dense Sky)", 30.000f, 206_842.7f);

    fun nextPreset(): GroveBarometricPreset {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Dimensionality lens for modeling & inspecting Sanctuary Grove geometry across 2D, 3D, or 4D (3D + Time worldtubes).
 */
enum class GroveDimensionalModelMode(val label: String) {
    DIM_3D_VOLUMETRIC("Dim: 3D Volume"),
    DIM_2D_CROSS_SECTION("Dim: 2D Slice"),
    DIM_4D_SPACETIME_WORLDTUBE("Dim: 4D Spacetime");

    fun nextMode(): GroveDimensionalModelMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Sculpted 3D Basalt Rock Outcrop / Boulder resting on terrain topography, carrying north-shaded bryophyte moss cushions!
 */
data class BasaltOutcropBoulder(
    val id: Int,
    val x: Float,
    val z: Float,
    val radiusX: Float,
    val radiusY: Float,
    val radiusZ: Float,
    val densityKgPerM3: Float = 2850.0f,
    var northMossCoverage: Float = 0.68f,
) {
    fun volumeM3(): Float = (0.72f * (4.0f / 3.0f) * PI.toFloat() * radiusX * radiusY * radiusZ).coerceAtLeast(0.005f)
    fun massKg(): Float = volumeM3() * densityKgPerM3
}

/**
 * Substrate-bound Bryophyte Moss Cushion (Kindbergia / Dicranum) growing specifically on shaded rock faces,
 * decaying deadwood logs, or lower old-growth tree bark — never floating on open dry dirt or deep water.
 */
enum class MossSubstrateKind { BASALT_ROCK, DECAYING_WOOD, OLD_TRUNK_BARK }

data class BryophyteMossPatch(
    val id: Int,
    val substrateKind: MossSubstrateKind,
    val hostId: Int,
    var x: Float,
    var y: Float,
    var z: Float,
    var radiusM: Float,
    var thicknessM: Float = 0.018f,
    var hydration01: Float = 0.72f,
) {
    fun volumeM3(): Float = PI.toFloat() * radiusM * radiusM * thicknessM
    fun massKg(): Float = volumeM3() * (240.0f + 420.0f * hydration01)
}

/**
 * Active Forest-Floor Decomposer Arthropod (Iridescent Carabus Ground Beetle, Woodland Isopod/Pillbug, or Litter Millipede)
 * closing the biological bridge: Detritus / Animal Droppings -> Bugs -> Fungal Colonization -> Mineralized Humus Dirt!
 */
enum class ForestArthropodKind(val label: String, val bodyLengthM: Float, val bodyMassGrams: Float) {
    CARABUS_GROUND_BEETLE("Emerald Ground Beetle", 0.028f, 0.85f),
    WOODLAND_PILLBUG_ISOPOD("Woodland Isopod", 0.016f, 0.32f),
    LITTER_MILLIPEDE("Humus Millipede", 0.036f, 0.64f),
    TINY_WOODLAND_SPIDER("Tiny Woodland Spider", 0.018f, 0.14f),
}

data class ForestArthropodBug(
    val id: Int,
    val kind: ForestArthropodKind,
    var x: Float,
    var z: Float,
    var headingRad: Float,
    var speedMps: Float,
    var legPhase: Float,
    var targetDetritusX: Float,
    var targetDetritusZ: Float,
    var shreddedDetritusGrams: Float = 0f,
)

/**
 * 4D Spacetime Worldtube Snapshot (x, y, z, t, radius, energyTint) capturing the 4th temporal dimension of motion & growth!
 */
data class SpacetimeWorldtubeSlice(
    val entityKey: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val timeSec: Float,
    val characteristicRadiusM: Float,
    val tintArgb: Int,
)

/**
 * Fundamental Mathematical Constants for Botanical Phyllotaxis, Dispersion & Vascular Fractals:
 * - GOLDEN_RATIO_PHI = (1 + sqrt(5)) / 2 = 1.6180339887...
 * - GOLDEN_ANGLE_RAD = 2 * pi / phi^2 = 2.3999632297... rad (137.507764 deg)
 * - GOLDEN_3D_PITCH_RAD = atan(1 / phi) = 0.5535743589 rad (31.717474 deg third-dimension apical climb)
 * - EULER_E = 2.7182818284... governing exponential leaf dispersion n(r,z) = n_0 * e^(-r / lambda_r) * e^(-k * LAI)
 * - MURRAY_EXPONENT = 3.0 governing vascular fractal vein bifurcation r_parent^3 = r_left^3 + r_right^3
 */
object BotanicalFractalConstants {
    const val GOLDEN_RATIO_PHI: Float = 1.618034f
    const val INV_PHI: Float = 0.618034f
    const val GOLDEN_ANGLE_RAD: Float = 2.3999632f
    val GOLDEN_3D_PITCH_RAD: Float = atan(INV_PHI.toDouble()).toFloat()
    val EULER_NUMBER_E: Float = E.toFloat()
    const val MURRAY_VEIN_EXPONENT: Float = 3.0f
    const val R_DRY_AIR_J_KG_K: Float = 287.058f
    const val GRAVITY_MPS2: Float = 9.80665f

    /**
     * Evaluates Euler exponential radial & vertical leaf dispersion density in (0..1]:
     *   D_e(rNorm, shadeLAI) = e^(-rNorm * 1.35) * e^(-0.52 * shadeLAI)
     */
    fun eulerLeafDispersionWeight(radialFrac: Float, cumulativeUpperLai: Float): Float {
        val rClamped = radialFrac.coerceIn(0f, 2.5f)
        val laiClamped = cumulativeUpperLai.coerceIn(0f, 6.0f)
        return (EULER_NUMBER_E.pow(-1.15f * rClamped) * EULER_NUMBER_E.pow(-0.44f * laiClamped)).coerceIn(0.03f, 1.0f)
    }

    /**
     * Evaluates Murray's-Law child vein radius for a vascular bifurcation with power split alpha in (0.2..0.8):
     *   r_1 = r_0 * alpha^(1/3),  r_2 = r_0 * (1 - alpha)^(1/3)  =>  r_1^3 + r_2^3 == r_0^3 (exact hydraulic conservation!)
     */
    fun murrayChildVeinRadius(parentRadiusMm: Float, flowShareAlpha: Float): Float {
        val a = flowShareAlpha.coerceIn(0.08f, 0.92f)
        return parentRadiusMm * a.pow(1.0f / MURRAY_VEIN_EXPONENT)
    }

    /**
     * Species wood specific oven-dry + green sap density [kg / m^3].
     */
    fun woodDensityKgPerM3(speciesId: String): Float = when (speciesId) {
        "thuja_plicata" -> 470.0f          // Western Redcedar heartwood + sap
        "pinus_ponderosa" -> 540.0f        // Ponderosa / Shore Pine resinous wood
        "pseudotsuga_menziesii" -> 610.0f  // Douglas-Fir structural timber
        "acer_macrophyllum" -> 645.0f      // Bigleaf Maple hardwood
        "acer_circinatum" -> 670.0f        // Dense elastic Vine Maple wood
        else -> 530.0f                     // Red Alder hardwood
    }
}

/**
 * Canonical 7-Family Object Process Structure mapping each Sanctuary Grove entity family
 * to its governing mathematical domain, equations, and distance-based LOD policy.
 */
enum class GroveObjectFamily(
    val label: String,
    val mathDomain: String,
    val governingEquation: String,
) {
    ARBOREAL_TREES_AND_FLORA(
        "Trees & Botanical Flora",
        "Natural Logarithms & Self-Similar Fractals",
        "r_k = r_0 + c·ln(1 + k/k_0); r(h) = r_0·(1 − α·ln(1 + h/H_0)); r_p^α = Σ r_i^α; θ_k = k·2π/φ²",
    ),
    HYDROLOGY_WATER_AND_RAIN(
        "Water, Ripples & Rain",
        "Sine, Cosine & π Dispersive Harmonics",
        "η(x,z,t) = Σ A_m·sin(k_m·x − ω_m·t + φ_m), k_m = 2π/λ_m, ω_m² = g·k_m·tanh(k_m·h)",
    ),
    RIGID_AND_SOFT_COLLISIONS(
        "Object & Fauna Collisions",
        "Newtonian Impulse & Hertzian Contact Physics",
        "F = m·a; J_n = −(1+e)(v_rel·n)/(m_1⁻¹+m_2⁻¹); F_n = (4/3)E*√R*·δ^(3/2) − c_d·δ̇",
    ),
    TERRAIN_GEOMORPHOLOGY(
        "Ground & Stream Relief",
        "Rotated Multi-Octave Harmonics & Fluvial Swales",
        "z(x,z) = Σ a_n·sin(k_n·u_rot)·cos(k_n·v_rot) − d_riv·exp(−(Δx/w)²)",
    ),
    ATMOSPHERE_BAROMETRICS_AND_FOG(
        "Atmosphere, Fog & Dew",
        "14.7 psi Ideal-Gas Barometrics & Psychrometrics",
        "P_0 = 14.7 psi (101,325 Pa); P(y) = P_0·exp(−g·y/(R_d·T_v)); ρ = P/(R_d·T_v)",
    ),
    ARCHITECTURAL_STRUCTURES(
        "Sanctuary, Library & Teahouse",
        "Sightline Frustum Clearance & Thermal Shelter",
        "Eye·Ray ∩ AABB = ∅; T_tea(t) = T_amb + (T_0 − T_amb)·exp(−k·t)",
    ),
    ARTICULATED_FAUNA(
        "Articulated Wildlife",
        "Neuromechanical Multigraphs & Limb IK",
        "τ = J^T·F_muscle(l, v); dE/dt = P_metabolic − Q_conv",
    ),
}

enum class GroveDistanceLodTier {
    NEAR_HERO,
    MID_DETAIL,
    FAR_SIMPLIFIED,
    HORIZON_SILHOUETTE,
}

data class GroveContinuousLodBlend(
    val nearHero01: Float,
    val midDetail01: Float,
    val farDetail01: Float,
    val horizonAlpha01: Float,
)

object GroveObjectProcessPipeline {
    fun smoothstep01(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        return t * t * (3.0f - 2.0f * t)
    }

    fun evaluateContinuousLod(camDepthM: Float, cameraZoom: Float): GroveContinuousLodBlend {
        val effDist = (if (camDepthM > 0.15f) camDepthM else 8.0f) / cameraZoom.coerceIn(0.60f, 6.0f)
        return GroveContinuousLodBlend(
            nearHero01 = 1.0f - smoothstep01(6.5f, 12.0f, effDist),
            midDetail01 = 1.0f - smoothstep01(14.5f, 23.0f, effDist),
            farDetail01 = 1.0f - smoothstep01(24.0f, 36.0f, effDist),
            horizonAlpha01 = 1.0f - smoothstep01(34.0f, 52.0f, effDist),
        )
    }

    fun classifyDistanceLod(camDepthM: Float, cameraZoom: Float): GroveDistanceLodTier {
        val effDist = (if (camDepthM > 0.15f) camDepthM else 8.0f) / cameraZoom.coerceIn(0.60f, 6.0f)
        return when {
            effDist < 8.5f -> GroveDistanceLodTier.NEAR_HERO
            effDist < 16.5f -> GroveDistanceLodTier.MID_DETAIL
            effDist < 26.0f -> GroveDistanceLodTier.FAR_SIMPLIFIED
            else -> GroveDistanceLodTier.HORIZON_SILHOUETTE
        }
    }

    fun metricWorldToScreenPx(worldMeters: Float, projScale: Float, density: Float): Float {
        return worldMeters * 32.0f * density * projScale.coerceIn(0.02f, 24.0f)
    }

    fun formatObjectProcessSummary(activePsi: Float, activeRhoKgM3: Float): String {
        val sb = StringBuilder()
        sb.appendLine(
            String.format(
                Locale.US,
                "GROVE OBJECT PROCESS PIPELINE • Baseline %.1f psi (%.3f kg/m³)",
                activePsi,
                activeRhoKgM3,
            )
        )
        sb.appendLine("Distance LOD: NEAR <8.5m | MID <16.5m | FAR <26m | SILHOUETTE ≥26m")
        sb.appendLine()
        for (fam in GroveObjectFamily.values()) {
            sb.appendLine("• ${fam.label} [${fam.mathDomain}]")
            sb.appendLine("  ${fam.governingEquation}")
        }
        return sb.toString().trimEnd()
    }
}

/**
 * 1. VolumetricMatterAndTrophicSystem:
 * Accounts for the Volume [m^3], Density [kg/m^3], and Mass [kg] of EVERY physical & biological component
 * in Sanctuary Grove — Atmosphere (standard 14.7 psi baseline; selectable up to 30.0 psi), Pond Water, 3-Layer Ground Stratigraphy,
 * Trees (frustum wood + Euler-dispersed leaves + Murray fractal veins), Animals, Decomposer Bugs, and Mushrooms —
 * AND steps the closed 5-pool biogeochemical matter cycle:
 *   Plants -> Animals -> Bugs & Detritus -> Mushrooms -> Dirt (Humus) -> Plants!
 */
class VolumetricMatterAndTrophicSystem {
    var barometricPreset: GroveBarometricPreset = GroveBarometricPreset.STANDARD_14_7_PSI
    var dimensionalMode: GroveDimensionalModelMode = GroveDimensionalModelMode.DIM_3D_VOLUMETRIC

    // Live Atmosphere & Ground Stratigraphy Volumetric Mass Accounting
    var surfacePressurePsi: Float = 14.696f
        private set
    var surfacePressurePa: Float = 101_325.0f
        private set
    var meanAirDensityKgM3: Float = 1.204f
        private set
    var airDomainVolumeM3: Float = 875.5f
        private set
    var totalAirMassKg: Double = 1054.0
        private set
    var totalPondWaterVolumeM3: Float = 2.4f
        private set
    var totalPondWaterMassKg: Double = 2400.0
        private set
    var totalGroundSoilAndRockVolumeM3: Float = 250.0f
        private set
    var totalGroundSoilAndRockMassKg: Double = 450_000.0
        private set

    // Live Biological Volumetric Geometry Accounting (Wood frustums + Leaf laminae + Fractal veins + Fauna capsules)
    var totalTreeWoodVolumeM3: Float = 0f
        private set
    var totalTreeLeafAndVeinVolumeM3: Float = 0f
        private set
    var totalFractalVeinNetworkMassKg: Float = 0f
        private set
    var totalTreeBiomassKg: Double = 0.0
        private set
    var totalAnimalVolumeM3: Float = 0f
        private set
    var totalAnimalMassKg: Double = 0.0
        private set

    // Closed 5-Pool Trophic Matter Cycle Pools [kg of active cycling organic dry-equivalent biomass]
    // Invariant: plantsPoolKg + animalsPoolKg + detritusPoolKg + bugsPoolKg + mushroomsPoolKg + humusDirtPoolKg == conservedCycleTotalKg!
    var conservedCycleTotalKg: Double = 1000.0
        private set
    var plantsPoolKg: Double = 620.0
        private set
    var animalsPoolKg: Double = 88.0
        private set
    var detritusPoolKg: Double = 46.0
        private set
    var bugsPoolKg: Double = 3.4
        private set
    var mushroomsPoolKg: Double = 8.6
        private set
    var humusDirtPoolKg: Double = 234.0
        private set
    var cycleConservationDriftKg: Double = 0.0
        private set

    // Substrate-bound 3D Rock Boulders & Cliff Faces, Moss Cushions, Decomposer Bugs, and 4D Spacetime Worldtubes
    val basaltBoulders = ArrayList<BasaltOutcropBoulder>(28)
    val mossPatches = ArrayList<BryophyteMossPatch>(56)
    val forestBugs = ArrayList<ForestArthropodBug>(32)
    val worldtubeSlices = ArrayList<SpacetimeWorldtubeSlice>(192)
    private var worldtubeSampleAccumSec: Float = 0f

    fun seedSubstratesBugsAndCycle(
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        micro: GroveMicroEcologySystem,
        animals: List<AnimalStructuralGraph>,
    ) {
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()

        basaltBoulders.clear()
        mossPatches.clear()
        forestBugs.clear()
        worldtubeSlices.clear()

        // 1) Seed 24 Sculpted 3D Basalt Outcrops, Monumental Mossy Boulders & Towering Cliffside Rock Faces!
        val rockCoords = arrayOf(
            // Original mossy stream, alcove & clearing accent stones
            floatArrayOf(0.74f, 0.22f, 0.56f, 0.42f, 0.48f),
            floatArrayOf(0.81f, 0.25f, 0.74f, 0.58f, 0.64f),
            floatArrayOf(0.85f, 0.33f, 0.52f, 0.38f, 0.46f),
            floatArrayOf(0.71f, 0.31f, 0.48f, 0.34f, 0.42f),
            floatArrayOf(0.79f, 0.38f, 0.64f, 0.48f, 0.54f),
            floatArrayOf(0.67f, 0.20f, 0.46f, 0.32f, 0.40f),
            floatArrayOf(0.88f, 0.22f, 0.58f, 0.44f, 0.50f),
            floatArrayOf(0.36f, 0.22f, 0.44f, 0.28f, 0.38f), // Pond bank mossy stone
            floatArrayOf(0.18f, 0.34f, 0.52f, 0.34f, 0.44f), // Pond hollow boulder
            floatArrayOf(0.28f, 0.18f, 0.42f, 0.28f, 0.38f),
            floatArrayOf(0.21f, 0.73f, 0.54f, 0.38f, 0.46f), // Alcove shelter stone
            floatArrayOf(0.29f, 0.79f, 0.44f, 0.30f, 0.38f),
            floatArrayOf(0.63f, 0.46f, 0.42f, 0.28f, 0.36f),
            floatArrayOf(0.83f, 0.49f, 0.54f, 0.40f, 0.48f),
            // Large Monumental Boulders & Towering Perimeter Basalt Cliff Faces (1.4m .. 3.8m tall!)
            floatArrayOf(0.88f, 0.14f, 2.85f, 3.20f, 2.25f), // NE Towering Basalt Cliff Face
            floatArrayOf(0.74f, 0.12f, 2.40f, 2.65f, 1.95f), // North Ridge Crag Buttress
            floatArrayOf(0.92f, 0.36f, 2.55f, 3.10f, 2.35f), // East Basalt Bluff Cliff
            floatArrayOf(0.90f, 0.66f, 2.15f, 2.35f, 1.85f), // SE Mossy Outcrop Face
            floatArrayOf(0.11f, 0.16f, 2.65f, 2.95f, 2.15f), // NW Waterfall Gorge Cliff Wall
            floatArrayOf(0.09f, 0.45f, 2.20f, 2.55f, 1.90f), // West Woodland Cliff Escarpment
            floatArrayOf(0.12f, 0.78f, 1.95f, 2.10f, 1.75f), // SW Sanctuary Shelter Monolith
            floatArrayOf(0.32f, 0.11f, 1.85f, 1.95f, 1.55f), // Pond Headwall Rock Face
            floatArrayOf(0.68f, 0.78f, 1.45f, 1.38f, 1.25f), // South Trail Monumental Boulder
            floatArrayOf(0.82f, 0.56f, 1.60f, 1.55f, 1.35f), // Eastern Clearing Mossy Boulder
        )
        for (i in rockCoords.indices) {
            val rc = rockCoords[i]
            val rx = (wx * rc[0]).coerceIn(0.65f, wx - 0.65f)
            val rz = (wz * rc[1]).coerceIn(0.65f, wz - 0.65f)
            val boulder = BasaltOutcropBoulder(
                id = i + 1,
                x = rx,
                z = rz,
                radiusX = rc[2],
                radiusY = rc[3],
                radiusZ = rc[4],
                northMossCoverage = (0.52f + 0.38f * (1.0f - rc[0] * 0.4f)).coerceIn(0.35f, 0.92f),
            )
            basaltBoulders.add(boulder)
            val ry = registry.terrainHeightAt(rx, rz) + rc[3] * 0.68f
            // North/shaded face (-Z) of every basalt rock grows a velvety bryophyte moss cushion!
            mossPatches.add(
                BryophyteMossPatch(
                    id = mossPatches.size + 1,
                    substrateKind = MossSubstrateKind.BASALT_ROCK,
                    hostId = boulder.id,
                    x = rx - 0.04f,
                    y = ry,
                    z = rz - rc[4] * 0.36f,
                    radiusM = (rc[2] * 0.68f).coerceIn(0.14f, 0.40f),
                    thicknessM = 0.022f,
                )
            )
        }

        // 2) Seed Moss Cushions specifically on decaying fallen deadwood logs & shaded old-growth trunk collars
        for (fb in micro.fallenBranches) {
            val mx = 0.5f * (fb.x0 + fb.x1)
            val my = 0.5f * (fb.y0 + fb.y1) + fb.initialRadiusM * 0.85f
            val mz = 0.5f * (fb.z0 + fb.z1)
            mossPatches.add(
                BryophyteMossPatch(
                    id = mossPatches.size + 1,
                    substrateKind = MossSubstrateKind.DECAYING_WOOD,
                    hostId = fb.id,
                    x = mx,
                    y = my,
                    z = mz,
                    radiusM = (0.14f + 0.16f * fb.decayProgress).coerceIn(0.12f, 0.34f),
                    thicknessM = 0.019f,
                )
            )
        }
        for (tIdx in trees.indices) {
            val tr = trees[tIdx]
            if (tr.maturityScale >= 0.90f && mossPatches.size < 44) {
                val by = registry.terrainHeightAt(tr.baseX, tr.baseZ) + 0.22f
                mossPatches.add(
                    BryophyteMossPatch(
                        id = mossPatches.size + 1,
                        substrateKind = MossSubstrateKind.OLD_TRUNK_BARK,
                        hostId = tr.entityIndex,
                        x = tr.baseX,
                        y = by,
                        z = (tr.baseZ - tr.genome.baseTrunkRadiusM * tr.maturityScale * 0.85f),
                        radiusM = (tr.genome.baseTrunkRadiusM * tr.maturityScale * 1.15f).coerceIn(0.11f, 0.28f),
                        thicknessM = 0.016f,
                    )
                )
            }
        }

        // 3) Enforce Substrate Rule on Grasses: ensure every BunchgrassTussock roots strictly on Soil (never on bare rock boulders or pond water)
        val validGrasses = ArrayList<BunchgrassTussock>(micro.bunchgrasses.size)
        for (bg in micro.bunchgrasses) {
            val onBoulder = basaltBoulders.any { b ->
                val dx = bg.x - b.x
                val dz = bg.z - b.z
                (dx * dx + dz * dz) < (b.radiusX * b.radiusX * 1.15f)
            }
            if (!onBoulder && registry.waterDepthAt(bg.x, bg.z) <= 0.01f) {
                validGrasses.add(bg)
            }
        }
        micro.bunchgrasses.clear()
        micro.bunchgrasses.addAll(validGrasses)

        // 4) Seed 36 Active Forest-Floor Decomposer Bugs + Tiny Woodland Spiders (guaranteed discoverable pair in western mossy glade!)
        val kinds = ForestArthropodKind.values()
        for (bIdx in 0 until 36) {
            val hostBranch = micro.fallenBranches.getOrNull(bIdx % max(1, micro.fallenBranches.size))
            val ang = bIdx * BotanicalFractalConstants.GOLDEN_ANGLE_RAD
            val rad = 0.18f + 0.55f * ((bIdx % 7) / 7.0f)
            val cx = if (hostBranch != null) 0.5f * (hostBranch.x0 + hostBranch.x1) else (wx * 0.42f)
            val cz = if (hostBranch != null) 0.5f * (hostBranch.z0 + hostBranch.z1) else (wz * 0.52f)
            val bx = (cx + cos(ang) * rad).coerceIn(0.65f, wx - 0.65f)
            val bz = (cz + sin(ang) * rad).coerceIn(0.65f, wz - 0.65f)
            if (registry.waterDepthAt(bx, bz) > 0.01f) continue
            val kind = kinds[bIdx % kinds.size]
            forestBugs.add(
                ForestArthropodBug(
                    id = bIdx + 1,
                    kind = kind,
                    x = bx,
                    z = bz,
                    headingRad = ang,
                    speedMps = 0.08f + 0.05f * (bIdx % 3),
                    legPhase = bIdx * 0.9f,
                    targetDetritusX = cx,
                    targetDetritusZ = cz,
                )
            )
        }
        // Guaranteed dry mossy-glade pair so both Humus Millipede and Tiny Woodland Spider are always discoverable
        if (forestBugs.none { it.kind == ForestArthropodKind.LITTER_MILLIPEDE }) {
            forestBugs.add(ForestArthropodBug(101, ForestArthropodKind.LITTER_MILLIPEDE, wx * 0.34f, wz * 0.56f, 0.4f, 0.09f, 0.2f, wx * 0.36f, wz * 0.58f))
        }
        if (forestBugs.none { it.kind == ForestArthropodKind.TINY_WOODLAND_SPIDER }) {
            forestBugs.add(ForestArthropodBug(102, ForestArthropodKind.TINY_WOODLAND_SPIDER, wx * 0.38f, wz * 0.58f, 1.2f, 0.06f, 0.8f, wx * 0.40f, wz * 0.56f))
        }

        // 5) Initialize exact volumetric mass audit & lock closed-cycle total mass baseline
        recomputeAllVolumesDensitiesAndMasses(registry, trees, animals, micro)
        plantsPoolKg = (totalTreeBiomassKg * 0.12).coerceAtLeast(180.0)
        animalsPoolKg = totalAnimalMassKg.coerceAtLeast(45.0)
        detritusPoolKg = (micro.forestFloorLeafLitterKg + micro.fallenBranches.sumOf { it.woodMassKg.toDouble() }).coerceAtLeast(24.0)
        bugsPoolKg = (forestBugs.sumOf { it.kind.bodyMassGrams.toDouble() } * 0.001 + 2.8)
        mushroomsPoolKg = (micro.mushroomColonies.size * 0.65 + 4.2)
        humusDirtPoolKg = 240.0
        conservedCycleTotalKg = plantsPoolKg + animalsPoolKg + detritusPoolKg + bugsPoolKg + mushroomsPoolKg + humusDirtPoolKg
        cycleConservationDriftKg = 0.0
    }

    /**
     * Computes exact Volume V [m^3], Density rho [kg/m^3], and Mass M = rho * V [kg] across:
     * - Atmosphere column at active barometric pressure (14.7 psi .. 30.0 lbs/in^2)
     * - Pond Water & 3-Layer Subsurface Ground Stratigraphy (Humus Dirt + Mineral Loam + Basalt Bedrock + Boulders)
     * - Every TreeEntity (truncated-cone frustum wood + tap/lateral roots + Euler leaf laminae + Murray fractal veins)
     * - Every AnimalStructuralGraph (articulated bone + muscle + viscera volume capsules)
     */
    fun recomputeAllVolumesDensitiesAndMasses(
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        animals: List<AnimalStructuralGraph>,
        micro: GroveMicroEcologySystem,
    ) {
        surfacePressurePsi = barometricPreset.psi
        surfacePressurePa = barometricPreset.pascals

        val cellArea = registry.cellSizeX * registry.cellSizeZ
        val cellVol = cellArea * registry.cellSizeY

        // 1) Volumetric Moist Air Mass at surfacePressurePa with hydrostatic altitude falloff P(y) = P_0 * exp(-g*y / (R_d*T_K))
        var airVolSum = 0.0
        var airMassSum = 0.0
        for (z in 0 until registry.sizeZ) {
            for (x in 0 until registry.sizeX) {
                val surfElev = registry.terrainElevationM[registry.idx2D(x, z)] + registry.waterDepthM[registry.idx2D(x, z)]
                for (y in 0 until registry.sizeY) {
                    val cellCenterY = (y + 0.5f) * registry.cellSizeY
                    if (cellCenterY + registry.cellSizeY * 0.5f <= surfElev) continue
                    val openFrac = ((cellCenterY + registry.cellSizeY * 0.5f - surfElev) / registry.cellSizeY).coerceIn(0.15f, 1.0f)
                    val vAirCell = (cellVol * openFrac).toDouble()
                    val i3 = registry.idx3D(x, y, z)
                    val tKelvin = (registry.tempAirC[i3] + 273.15f).coerceIn(240f, 330f)
                    val qv = registry.specificHumidity[i3].coerceIn(0f, 0.06f)
                    val altAboveGround = (cellCenterY - surfElev).coerceAtLeast(0f)
                    val pLocalPa = surfacePressurePa * exp(
                        (-BotanicalFractalConstants.GRAVITY_MPS2 * altAboveGround) /
                            (BotanicalFractalConstants.R_DRY_AIR_J_KG_K * tKelvin)
                    )
                    // Ideal gas law for moist air: rho = P / (R_d * T_v), where T_v = T * (1 + 0.608 * q_v)
                    val rhoLocal = pLocalPa / (BotanicalFractalConstants.R_DRY_AIR_J_KG_K * tKelvin * (1.0f + 0.608f * qv))
                    registry.pressure[i3] = pLocalPa
                    airVolSum += vAirCell
                    airMassSum += rhoLocal.toDouble() * vAirCell
                }
            }
        }
        airDomainVolumeM3 = airVolSum.toFloat()
        totalAirMassKg = airMassSum
        meanAirDensityKgM3 = if (airVolSum > 1e-3) (airMassSum / airVolSum).toFloat() else 1.204f

        // 2) Ground Stratigraphy & Standing Pond Water Volume, Density & Mass
        var waterVol = 0.0
        var groundVol = 0.0
        var groundMass = 0.0
        val layerDz = registry.soilLayerThicknessM.toDouble()
        for (z in 0 until registry.sizeZ) {
            for (x in 0 until registry.sizeX) {
                val i2 = registry.idx2D(x, z)
                val hw = registry.waterDepthM[i2].toDouble()
                if (hw > 1e-4) {
                    waterVol += cellArea.toDouble() * hw
                }
                // Above-datum topographic relief + 4 subsurface stratigraphy layers
                val reliefH = registry.terrainElevationM[i2].toDouble().coerceAtLeast(0.05)
                val topW = registry.soilMoistureW[registry.idxSoil(x, 0, z)].toDouble()
                val topN = registry.soilNutrientsN[registry.idxSoil(x, 0, z)].toDouble()
                val topR = registry.rockResistanceR[registry.idxSoil(x, 0, z)].toDouble()
                val rhoTopRelief = 1180.0 * (1.0 - topR) + 2650.0 * topR + 380.0 * topW - 110.0 * topN
                groundVol += cellArea.toDouble() * reliefH
                groundMass += cellArea.toDouble() * reliefH * rhoTopRelief

                for (k in 0 until registry.soilLayers) {
                    val sIdx = registry.idxSoil(x, k, z)
                    val wM = registry.soilMoistureW[sIdx].toDouble()
                    val rR = registry.rockResistanceR[sIdx].toDouble()
                    // Layer 0 = Organic Humus Dirt (1180 kg/m^3), Layers 1..2 = Mineral Loam (1620 kg/m^3), Layer 3 = Basalt Bedrock (2850 kg/m^3)
                    val baseMineralRho = when (k) {
                        0 -> 1180.0
                        1, 2 -> 1620.0
                        else -> 2520.0
                    }
                    val rhoLayer = baseMineralRho * (1.0 - 0.45 * rR) + 2850.0 * (0.45 * rR) + 410.0 * wM
                    val vSoil = cellArea.toDouble() * layerDz
                    groundVol += vSoil
                    groundMass += vSoil * rhoLayer
                }
            }
        }
        for (b in basaltBoulders) {
            groundVol += b.volumeM3().toDouble()
            groundMass += b.massKg().toDouble()
        }
        totalPondWaterVolumeM3 = waterVol.toFloat()
        totalPondWaterMassKg = waterVol * 998.8
        totalGroundSoilAndRockVolumeM3 = groundVol.toFloat()
        totalGroundSoilAndRockMassKg = groundMass

        // 3) Volumetric Tree Geometry: Truncated-Cone Wood Frustums + Root Frustums + Euler Leaf Laminae + Murray Fractal Veins
        var woodVolSum = 0.0
        var leafVolSum = 0.0
        var veinMassSum = 0.0
        var treeMassSum = 0.0
        val thirdPi = (PI / 3.0)
        for (tree in trees) {
            val rhoWood = BotanicalFractalConstants.woodDensityKgPerM3(tree.genome.speciesId).toDouble()
            var tWoodV = 0.0
            for (seg in tree.currentPhysicalState.canopySegments) {
                val dx = (seg.x1 - seg.x0).toDouble()
                val dy = (seg.y1 - seg.y0).toDouble()
                val dz = (seg.z1 - seg.z0).toDouble()
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                val r0 = seg.r0.toDouble()
                val r1 = seg.r1.toDouble()
                // Exact frustum volume V = (pi * h / 3) * (r0^2 + r0*r1 + r1^2)
                tWoodV += thirdPi * len * (r0 * r0 + r0 * r1 + r1 * r1)
            }
            for (rseg in tree.currentPhysicalState.rootSegments) {
                val dx = (rseg.x1 - rseg.x0).toDouble()
                val dy = (rseg.y1 - rseg.y0).toDouble()
                val dz = (rseg.z1 - rseg.z0).toDouble()
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                val r0 = rseg.r0.toDouble()
                val r1 = rseg.r1.toDouble()
                tWoodV += thirdPi * len * (r0 * r0 + r0 * r1 + r1 * r1)
            }
            val crownAreaM2 = (4.20f * tree.maturityScale * tree.maturityScale).toDouble()
            val retention = if (tree.genome.isDeciduous) micro.currentSeason.deciduousLeafRetention.toDouble() else 0.96
            val activeLeafAreaM2 = crownAreaM2 * retention
            // Physical leaf lamina thickness (~0.24 mm broadleaf, ~0.62 mm conifer needle fascicle)
            val laminaThicknessM = if (tree.genome.isDeciduous) 0.00024 else 0.00062
            val tLeafV = activeLeafAreaM2 * laminaThicknessM
            val tLeafMass = activeLeafAreaM2 * tree.genome.leafMorphology.specificLeafMassKgPerM2.toDouble()
            // Murray's-Law fractal vascular vein network accounts for ~16.5% of total leaf dry+sap mass!
            val tVeinMass = tLeafMass * 0.165

            woodVolSum += tWoodV
            leafVolSum += tLeafV
            veinMassSum += tVeinMass
            treeMassSum += tWoodV * rhoWood + tLeafMass + tree.interceptedCanopyWaterKg.toDouble()
        }
        totalTreeWoodVolumeM3 = woodVolSum.toFloat()
        totalTreeLeafAndVeinVolumeM3 = leafVolSum.toFloat()
        totalFractalVeinNetworkMassKg = veinMassSum.toFloat()
        totalTreeBiomassKg = treeMassSum

        // 4) Volumetric Animal Geometry: Sum of capsule volumes across bone/muscle/viscera envelope
        var animVolSum = 0.0
        var animMassSum = 0.0
        for (ag in animals) {
            val mKg = ag.totalBodyMassKg().toDouble()
            // Whole-organism bulk tissue density (~1035 kg/m^3 for mammals, ~910 kg/m^3 for pneumatic-boned birds)
            val bulkRho = if (ag.species.hasAerodynamicWings) 910.0 else 1035.0
            animMassSum += mKg
            animVolSum += mKg / bulkRho
        }
        totalAnimalVolumeM3 = animVolSum.toFloat()
        totalAnimalMassKg = animMassSum
    }

    /**
     * Steps the Closed 5-Pool Trophic & Decomposer Matter Cycle:
     *   1. Dirt (Humus) -> Plants  (root nutrient + water uptake & solar photosynthesis)
     *   2. Plants -> Animals       (Deer & hopping Bunny graze bunchgrasses & shoots)
     *   3. Plants/Animals -> Detritus (leaf fall, branch shedding, animal metabolic organic returns)
     *   4. Detritus -> Bugs        (28 active Ground Beetles, Isopods & Millipedes crawl to & shred coarse litter/deadwood)
     *   5. Bugs & Detritus -> Mushrooms -> Dirt (mycelial fungi fruit where matter has decayed and mineralize humus back to soil!)
     */
    fun stepClosedCycleAndBugs(
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        animals: List<AnimalStructuralGraph>,
        micro: GroveMicroEcologySystem,
        solar: SolarTraversalTracker,
        simTimeSec: Float,
        dt: Float,
    ) {
        recomputeAllVolumesDensitiesAndMasses(registry, trees, animals, micro)

        val dtD = dt.toDouble().coerceIn(0.001, 0.10)
        val sunFactor = (solar.clearSkyBeamWPerM2 / 600.0f).coerceIn(0.08f, 1.25f).toDouble()

        // Pairwise mass-conserving fluxes between the 6 cycle compartments (zero mass created or destroyed!)
        // Flux 1: Dirt (Humus) -> Plants (photosynthetic nutrient assimilation)
        val fluxDirtToPlants = min(humusDirtPoolKg * 0.05, 0.018 * sunFactor * (humusDirtPoolKg / 220.0) * dtD)
        humusDirtPoolKg -= fluxDirtToPlants
        plantsPoolKg += fluxDirtToPlants

        // Flux 2: Plants -> Animals (herbivory by Sitka Doe, Alder Fawn, and hopping Meadow Bunny; predation/foraging by Fox & Raven)
        val herbivoreCount = animals.count {
            it.species.speciesId.contains("odocoileus") || it.species.speciesId.contains("sylvilagus")
        }.coerceAtLeast(1)
        val fluxPlantsToAnimals = min(plantsPoolKg * 0.02, 0.0065 * herbivoreCount * dtD)
        plantsPoolKg -= fluxPlantsToAnimals
        animalsPoolKg += fluxPlantsToAnimals

        // Flux 3: Plants + Animals -> Detritus (senescent leaf/twig drop + animal organic droppings)
        val seasonDropMult = if (micro.currentSeason == GroveSeason.AUTUMN_ABSCISSION) 2.2 else 0.85
        val fluxPlantsToDetritus = min(plantsPoolKg * 0.02, 0.0075 * seasonDropMult * dtD)
        val fluxAnimalsToDetritus = min(animalsPoolKg * 0.02, 0.0058 * dtD)
        plantsPoolKg -= fluxPlantsToDetritus
        animalsPoolKg -= fluxAnimalsToDetritus
        detritusPoolKg += (fluxPlantsToDetritus + fluxAnimalsToDetritus)

        // Flux 4: Detritus -> Decomposer Bugs (arthropod comminution/shredding of deadwood & fallen leaves)
        val bugActivity = (forestBugs.size / 24.0).coerceIn(0.4, 1.5)
        val fluxDetritusToBugs = min(detritusPoolKg * 0.06, 0.011 * bugActivity * dtD)
        detritusPoolKg -= fluxDetritusToBugs
        bugsPoolKg += fluxDetritusToBugs

        // Trophic link: Raven & Fox occasionally glean decomposer beetles/bugs (Bugs -> Animals)
        val fluxBugsToPredators = min((bugsPoolKg - 1.2).coerceAtLeast(0.0) * 0.04, 0.0018 * dtD)
        bugsPoolKg -= fluxBugsToPredators
        animalsPoolKg += fluxBugsToPredators

        // Flux 5: Bugs + Shredded Detritus -> Mycelial Mushrooms (fungi fruit strictly where organic matter has decayed!)
        val fluxBugsToFungi = min((bugsPoolKg - 1.0).coerceAtLeast(0.0) * 0.08, 0.0085 * dtD)
        val fluxDetritusToFungi = min(detritusPoolKg * 0.04, 0.0055 * dtD)
        bugsPoolKg -= fluxBugsToFungi
        detritusPoolKg -= fluxDetritusToFungi
        mushroomsPoolKg += (fluxBugsToFungi + fluxDetritusToFungi)

        // Flux 6: Mycelial Mushrooms -> Mineralized Humus Dirt (closing the cycle back into plant-available soilNutrientsN!)
        val fluxFungiToDirt = min((mushroomsPoolKg - 2.0).coerceAtLeast(0.0) * 0.09, 0.0135 * dtD)
        mushroomsPoolKg -= fluxFungiToDirt
        humusDirtPoolKg += fluxFungiToDirt

        val sumNow = plantsPoolKg + animalsPoolKg + detritusPoolKg + bugsPoolKg + mushroomsPoolKg + humusDirtPoolKg
        cycleConservationDriftKg = sumNow - conservedCycleTotalKg

        // Step active Forest-Floor Decomposer Bugs toward decaying logs & leaf litter + enrich local topsoil N
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()
        for (bug in forestBugs) {
            val dx = bug.targetDetritusX - bug.x
            val dz = bug.targetDetritusZ - bug.z
            val dist = sqrt(dx * dx + dz * dz)
            if (dist < 0.14f || dist > 4.2f) {
                // Pick nearest or next decaying fallen branch / mushroom humus site
                val fb = micro.fallenBranches.getOrNull((bug.id + (simTimeSec * 0.3f).toInt()) % max(1, micro.fallenBranches.size))
                if (fb != null) {
                    val t = ((bug.id * 37) % 100) / 100.0f
                    bug.targetDetritusX = (fb.x0 + (fb.x1 - fb.x0) * t).coerceIn(0.65f, wx - 0.65f)
                    bug.targetDetritusZ = (fb.z0 + (fb.z1 - fb.z0) * t).coerceIn(0.65f, wz - 0.65f)
                }
                bug.shreddedDetritusGrams += 0.06f * dt
            } else {
                val desiredH = atan2(dz, dx)
                var dAng = desiredH - bug.headingRad
                while (dAng > PI.toFloat()) dAng -= 2.0f * PI.toFloat()
                while (dAng < -PI.toFloat()) dAng += 2.0f * PI.toFloat()
                bug.headingRad += dAng.coerceIn(-4.2f * dt, 4.2f * dt)
            }
            val nx = (bug.x + cos(bug.headingRad) * bug.speedMps * dt).coerceIn(0.6f, wx - 0.6f)
            val nz = (bug.z + sin(bug.headingRad) * bug.speedMps * dt).coerceIn(0.6f, wz - 0.6f)
            if (registry.waterDepthAt(nx, nz) <= 0.01f) {
                bug.x = nx
                bug.z = nz
            } else {
                bug.headingRad += 1.2f
            }
            bug.legPhase = (bug.legPhase + bug.speedMps * dt * 52.0f) % (2.0f * PI.toFloat())
        }

        // Hydrate moss cushions on rock & wood from local relative humidity & rain
        for (mp in mossPatches) {
            val gx = (mp.x / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gz = (mp.z / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
            val rh = registry.relHumidity[registry.idx3D(gx, 1, gz)]
            mp.hydration01 = (0.85f * mp.hydration01 + 0.15f * rh).coerceIn(0.22f, 0.99f)
        }

        // Record 4D Spacetime Worldtube slices every 0.28 s for animals & Steward
        worldtubeSampleAccumSec += dt
        if (worldtubeSampleAccumSec >= 0.28f) {
            worldtubeSampleAccumSec = 0f
            for (ag in animals) {
                if (worldtubeSlices.size >= 180) {
                    worldtubeSlices.removeAt(0)
                }
                worldtubeSlices.add(
                    SpacetimeWorldtubeSlice(
                        entityKey = ag.animalId,
                        x = ag.rootX,
                        y = ag.rootY,
                        z = ag.rootZ,
                        timeSec = simTimeSec,
                        characteristicRadiusM = (ag.effectiveShoulderHeightM() * 0.36f).coerceIn(0.08f, 0.42f),
                        tintArgb = ag.species.primaryCoatArgb,
                    )
                )
            }
        }
    }

    fun formatVolumetricAndCycleReadout(): String =
        String.format(
            Locale.US,
            "VOL & MASS [%s • %.1f psi / %.2f kg/m³] Air %.0fm³=%.0fkg • Water %.1fm³=%.0fkg • Ground %.0fm³=%.0ft • Wood %.2fm³+Veins %.1fkg=%.0fkg • Fauna %.0fkg\n" +
                "TROPHIC CYCLE [Drift %+.4fkg] Plants %.1f -> Fauna %.1f -> Detritus %.1f -> Bugs(%d) %.2f -> Fungi %.2f -> Dirt %.1f kg",
            dimensionalMode.label,
            surfacePressurePsi,
            meanAirDensityKgM3,
            airDomainVolumeM3,
            totalAirMassKg,
            totalPondWaterVolumeM3,
            totalPondWaterMassKg,
            totalGroundSoilAndRockVolumeM3,
            totalGroundSoilAndRockMassKg / 1000.0,
            totalTreeWoodVolumeM3,
            totalFractalVeinNetworkMassKg,
            totalTreeBiomassKg,
            totalAnimalMassKg,
            cycleConservationDriftKg,
            plantsPoolKg,
            animalsPoolKg,
            detritusPoolKg,
            forestBugs.size,
            bugsPoolKg,
            mushroomsPoolKg,
            humusDirtPoolKg,
        )
}

/**
 * 2. GroveBotanicalAndTopographyArtist:
 * Classical observational drawing & multi-scale procedural renderer for Sanctuary Grove:
 * - Sky horizon dome graded by Rayleigh/Mie barometric air density (14.7 psi .. 30.0 psi) + continuous hillshaded 3D topography
 *   with elevation contour isolines, 3D faceted basalt boulders, bryophyte moss cushions on rock & wood, soil crumbs, & crawling bugs.
 * - Split-and-Slip (`🪾`) botanical branch anatomy: area-preserving forks ($r_0^2 = r_1^2 + r_2^2$), lateral slip-off branch collars,
 *   dark axillary bark inclusion creases, cylindrical core shadow + reflected ground light, and cross-contour bark plates.
 * - Euler ($e$) & Golden-Ratio ($\varphi$ radians + 3D pitch) leaf dispersion + recursive Murray's-Law ($r_0^3 = r_1^3 + r_2^3$)
 *   fractal leaf venation revealed progressively as the user zooms in!
 * - Continuous anatomical dorsal-ventral body silhouettes for Deer, Hopping Bunny, Trotting/Running Fox, and Wing-Flapping Raven.
 */
object GroveBotanicalAndTopographyArtist {
    private val quadPath = Path()
    private val terrainClipper = GroveTerrainMeshClipper()
    val cornerLattice = GroveCornerLockedTerrainLattice()
    private val branchPath = Path()
    private val leafPath = Path()
    private val bodyPath = Path()
    private val wingPath = Path()
    private val rockPath = Path()
    private val spriteRect = RectF()
    private var cachedSkyHeight: Int = -1
    private var cachedSkyKey: Int = 0
    private var cachedSkyShader: LinearGradient? = null

    fun drawAtmosphericSkyAndGroundHorizon(
        canvas: Canvas,
        w: Float,
        h: Float,
        cameraMode: GroveCameraMode,
        cameraPitchRad: Float,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        vol: VolumetricMatterAndTrophicSystem,
        fillPaint: Paint,
        linePaint: Paint,
        d: Float,
        explicitHorizonY: Float = -1.0f,
    ) {
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            fillPaint.shader = null
            fillPaint.color = 0xFF0A1916.toInt()
            canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, 16f * d, 16f * d, fillPaint)
            return
        }

        // Unclamped optical horizon Y from ThirdPersonCameraRig when provided, so pitching down
        // (horizonY <= 0) or pitching up (horizonY >= h) never snaps back to mid-screen!
        val horizonY = if (!explicitHorizonY.isNaN()) {
            explicitHorizonY
        } else {
            val horizonFrac = (0.44f - (cameraPitchRad - 0.28f) * 0.48f)
            h * horizonFrac
        }
        val clampedHorizonForKey = horizonY.coerceIn(-h, h * 2f).toInt()
        // Dense 30 psi atmosphere deepens Rayleigh zenith scatter and golden-cyan horizon optical thickness
        val densityNorm = ((vol.meanAirDensityKgM3 - 1.15f) / 1.45f).coerceIn(0f, 1.1f)
        val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.05f, 1.0f) else 0.0f
        val nightDepth01 = ((-solar.solarElevationDeg) / 10.0f).coerceIn(0.0f, 1.0f)
        val twilightGlow01 = if (solar.solarElevationDeg in -8.0f..6.0f) {
            (1.0f - abs(solar.solarElevationDeg + 1.0f) / 7.0f).coerceIn(0.0f, 1.0f)
        } else 0.0f
        val trans = sky.cloudOpticalTransmission
        val overcast01 = sky.effectivePrecipitationOvercast01()
        val storm01 = GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0f, 1f)
        val isSnowOvercast = (sky.isPrecipitating || sky.isWinterSnowActive()) && sky.isWinterSnowActive()
        val ovScale = (0.14f + 0.86f * sunUp) * (1.0f - 0.74f * nightDepth01) * (1.0f - (if (isSnowOvercast) 0.10f else 0.34f * storm01))
        val ovZenR = ((if (isSnowOvercast) 120f else 32f) * ovScale).toInt().coerceIn(5, 160)
        val ovZenG = ((if (isSnowOvercast) 130f else 38f) * ovScale).toInt().coerceIn(7, 170)
        val ovZenB = ((if (isSnowOvercast) 146f else 48f) * ovScale).toInt().coerceIn(10, 184)
        val ovHorR = ((if (isSnowOvercast) 158f else 48f) * ovScale).toInt().coerceIn(7, 198)
        val ovHorG = ((if (isSnowOvercast) 166f else 56f) * ovScale).toInt().coerceIn(9, 206)
        val ovHorB = ((if (isSnowOvercast) 180f else 68f) * ovScale).toInt().coerceIn(13, 218)

        val clearZenR = ((10 + 24 * sunUp * trans - 6 * densityNorm) * (1.0f - 0.78f * nightDepth01)).toInt().coerceIn(2, 56)
        val clearZenG = ((24 + 64 * sunUp * trans + 12 * densityNorm) * (1.0f - 0.76f * nightDepth01)).toInt().coerceIn(5, 128)
        val clearZenB = ((44 + 112 * sunUp * trans + 34 * densityNorm) * (1.0f - 0.68f * nightDepth01)).toInt().coerceIn(14, 215)

        val clearHorR = ((32 + 118 * sunUp * trans) * (1.0f - 0.76f * nightDepth01) + 46f * twilightGlow01 * (1f - 0.7f * overcast01)).toInt().coerceIn(6, 205)
        val clearHorG = ((54 + 112 * sunUp * trans + 16 * densityNorm) * (1.0f - 0.74f * nightDepth01) + 22f * twilightGlow01 * (1f - 0.7f * overcast01)).toInt().coerceIn(10, 205)
        val clearHorB = ((62 + 106 * sunUp * trans + 24 * densityNorm) * (1.0f - 0.64f * nightDepth01) + 18f * twilightGlow01 * (1f - 0.7f * overcast01)).toInt().coerceIn(18, 218)

        val zenR = (clearZenR + ((ovZenR - clearZenR) * overcast01).toInt()).coerceIn(2, 180)
        val zenG = (clearZenG + ((ovZenG - clearZenG) * overcast01).toInt()).coerceIn(5, 190)
        val zenB = (clearZenB + ((ovZenB - clearZenB) * overcast01).toInt()).coerceIn(10, 215)

        val horR = (clearHorR + ((ovHorR - clearHorR) * overcast01).toInt()).coerceIn(6, 210)
        val horG = (clearHorG + ((ovHorG - clearHorG) * overcast01).toInt()).coerceIn(9, 212)
        val horB = (clearHorB + ((ovHorB - clearHorB) * overcast01).toInt()).coerceIn(13, 224)

        val gndR = ((12 + 24 * sunUp) * (1.0f - 0.62f * nightDepth01) * (1.0f - 0.44f * overcast01)).toInt().coerceIn(4, 44)
        val gndG = ((22 + 34 * sunUp) * (1.0f - 0.62f * nightDepth01) * (1.0f - 0.44f * overcast01)).toInt().coerceIn(7, 64)
        val gndB = ((18 + 20 * sunUp) * (1.0f - 0.56f * nightDepth01) * (1.0f - 0.40f * overcast01)).toInt().coerceIn(6, 44)

        val midSkyR = ((zenR * 0.48f + horR * 0.52f) * (1.0f - 0.12f * nightDepth01)).toInt().coerceIn(6, 186)
        val midSkyG = ((zenG * 0.48f + horG * 0.52f) * (1.0f - 0.10f * nightDepth01)).toInt().coerceIn(14, 194)
        val midSkyB = ((zenB * 0.45f + horB * 0.55f) * (1.0f - 0.06f * nightDepth01)).toInt().coerceIn(28, 228)

        val preHorR = (horR + 24f * twilightGlow01 * (1f - 0.7f * overcast01) + 10f * sunUp * (1f - 0.6f * overcast01)).toInt().coerceIn(14, 232)
        val preHorG = (horG + 14f * twilightGlow01 * (1f - 0.7f * overcast01) + 10f * sunUp * (1f - 0.6f * overcast01)).toInt().coerceIn(20, 224)
        val preHorB = (horB + 8f * sunUp * (1f - 0.6f * overcast01)).toInt().coerceIn(30, 230)

        val skyKey = (zenR shl 24) xor (midSkyG shl 16) xor (horG shl 8) xor clampedHorizonForKey
        if (cachedSkyShader == null || cachedSkyHeight != h.toInt() || cachedSkyKey != skyKey) {
            cachedSkyHeight = h.toInt()
            cachedSkyKey = skyKey
            val gradTop = horizonY - h * 0.68f
            val gradBot = horizonY + h * 0.34f
            cachedSkyShader = LinearGradient(
                0f, gradTop, 0f, gradBot,
                intArrayOf(
                    Color.rgb(zenR, zenG, zenB),
                    Color.rgb(midSkyR, midSkyG, midSkyB),
                    Color.rgb(preHorR, preHorG, preHorB),
                    Color.rgb(horR, horG, horB),
                    Color.rgb((gndR * 0.72f).toInt(), (gndG * 0.72f).toInt(), (gndB * 0.72f).toInt()),
                ),
                floatArrayOf(0f, 0.34f, 0.56f, 0.67f, 1.0f),
                Shader.TileMode.CLAMP,
            )
        }
        fillPaint.color = 0xFFFFFFFF.toInt()
        fillPaint.shader = cachedSkyShader
        canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, 16f * d, 16f * d, fillPaint)
        fillPaint.shader = null

        // Soft Horizon Twilight / Solar Mie Scattering Glow (2D mountain facade removed so real-time sky stays open)
        if (horizonY > 14f * d) {
            val mieGlowAlpha = ((36f + 78f * twilightGlow01 + 32f * sunUp) * (1.0f - 0.55f * nightDepth01) * (1.0f - 0.78f * overcast01)).toInt().coerceIn(8, 125)
            val mieR = (w * 0.42f).coerceAtLeast(48f * d)
            val mieCx = (w * (0.5f + 0.24f * solar.sunDirX)).coerceIn(w * 0.15f, w * 0.85f)
            fillPaint.shader = RadialGradient(
                mieCx, horizonY, mieR,
                intArrayOf(
                    Color.argb(mieGlowAlpha, preHorR, (preHorG * 0.94f).toInt(), (preHorB * 0.84f).toInt()),
                    Color.argb((mieGlowAlpha * 0.35f).toInt(), horR, horG, horB),
                    0x00000000,
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(1f, (horizonY - mieR * 0.55f).coerceAtLeast(1f), w - 1f, (horizonY + 14f * d).coerceAtMost(h - 1f), fillPaint)
            fillPaint.shader = null
        }
    }

    private fun drawMultiLayerCascadeHorizons(
        canvas: Canvas,
        w: Float,
        d: Float,
        horizonY: Float,
        zenR: Int, zenG: Int, zenB: Int,
        horR: Int, horG: Int, horB: Int,
        sunUp: Float,
        nightDepth01: Float,
        fillPaint: Paint,
    ) {
        // Layer 1: Far Alpine Peaks fading into aerial horizon haze
        quadPath.reset()
        quadPath.moveTo(2f, horizonY + 3f * d)
        val stepsFar = 24
        for (s in 0..stepsFar) {
            val fx = 2f + (w - 4f) * (s.toFloat() / stepsFar.toFloat())
            val ridgeH = (16f + 13f * sin(s * 0.54f + 0.3f) + 7f * cos(s * 1.35f) + 4f * sin(s * 2.4f)) * d
            quadPath.lineTo(fx, (horizonY - ridgeH).coerceAtLeast(3f * d))
        }
        quadPath.lineTo(w - 2f, horizonY + 3f * d)
        quadPath.close()
        fillPaint.color = Color.argb(
            118,
            ((zenR * 0.38f + horR * 0.62f)).toInt().coerceIn(14, 148),
            ((zenG * 0.35f + horG * 0.65f)).toInt().coerceIn(22, 165),
            ((zenB * 0.34f + horB * 0.66f)).toInt().coerceIn(36, 188),
        )
        canvas.drawPath(quadPath, fillPaint)

        // Layer 2: Mid Cascade Evergreen Ridges
        quadPath.reset()
        quadPath.moveTo(2f, horizonY + 3f * d)
        val stepsMid = 20
        for (s in 0..stepsMid) {
            val fx = 2f + (w - 4f) * (s.toFloat() / stepsMid.toFloat())
            val ridgeH = (9f + 8f * sin(s * 0.72f + 1.1f) + 4.5f * cos(s * 1.65f)) * d
            quadPath.lineTo(fx, (horizonY - ridgeH).coerceAtLeast(3f * d))
        }
        quadPath.lineTo(w - 2f, horizonY + 3f * d)
        quadPath.close()
        fillPaint.color = Color.argb(
            152,
            ((zenR + 10) * (1.0f - 0.35f * nightDepth01)).toInt().coerceIn(8, 84),
            ((zenG + 20 + 10 * sunUp) * (1.0f - 0.35f * nightDepth01)).toInt().coerceIn(14, 112),
            ((zenB + 14) * (1.0f - 0.28f * nightDepth01)).toInt().coerceIn(18, 122),
        )
        canvas.drawPath(quadPath, fillPaint)

        // Layer 3: Near Conifer Treeline Silhouette
        quadPath.reset()
        quadPath.moveTo(2f, horizonY + 3f * d)
        val stepsNear = 36
        for (s in 0..stepsNear) {
            val fx = 2f + (w - 4f) * (s.toFloat() / stepsNear.toFloat())
            val spire = if ((s and 1) == 0) 4.2f else 1.4f
            val treeH = (3.0f + spire + 2.5f * sin(s * 0.61f)) * d
            quadPath.lineTo(fx, (horizonY - treeH).coerceAtLeast(3f * d))
        }
        quadPath.lineTo(w - 2f, horizonY + 3f * d)
        quadPath.close()
        fillPaint.color = Color.argb(
            182,
            (10 + 12 * sunUp).toInt().coerceIn(6, 40),
            (22 + 24 * sunUp).toInt().coerceIn(12, 68),
            (18 + 14 * sunUp).toInt().coerceIn(10, 48),
        )
        canvas.drawPath(quadPath, fillPaint)
    }

    /**
     * Renders a continuous hillshaded 3D topographic surface mesh (no disconnected dots!), elevation contour isolines,
     * shimmering spring-fed pond basin, and zoomed-in humus soil crumbs & rooted grass crowns.
     */
    fun drawContinuousTopographyMesh(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        fieldOverlayMode: GroveFieldOverlayMode,
        cameraMode: GroveCameraMode,
        cameraZoom: Float,
        mipEnabled: Boolean,
        simTimeSec: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        p00: FloatArray,
        p10: FloatArray,
        p11: FloatArray,
        p01: FloatArray,
        fieldColorFn: (Int, Int, Int) -> Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        wScreen: Float = 1080.0f,
        hScreen: Float = 1920.0f,
        camLookX: Float = 0.0f,
        camLookZ: Float = -1.0f,
        thirdPersonRig: ThirdPersonCameraRig? = null,
        pondWaves: GrovePondWaveformEngine? = null,
        ambientExposure: Float = 1.0f,
        directSunScale: Float = if (solar.sunAboveHorizon) 1.0f else 0.0f,
        sky: RelativeSpaceSkyCloudSystem? = null,
        cameraPitchRad: Float = 0.48f,
    ) {
        val sx = reg.sizeX
        val sz = reg.sizeZ
        if (sx < 2 || sz < 2) return
        cornerLattice.updateAndProjectSharedCorners(reg, cameraZoom, projectFn)

        val waterScrollPx = simTimeSec * 14.0f
        val humusChain = GroveTexturePack.chain(GroveMaterialTexture.SOIL_HUMUS_CRUMB)
        val mossLoamChain = GroveTexturePack.chain(GroveMaterialTexture.FOREST_MOSS_LOAM)
        val mossCushionChain = GroveTexturePack.chain(GroveMaterialTexture.MOSS_CUSHION_BRYOPHYTE) ?: mossLoamChain
        val meadowChain = GroveTexturePack.chain(GroveMaterialTexture.MEADOW_SUN_GRASS)
        val basaltChain = GroveTexturePack.chain(GroveMaterialTexture.BASALT_RIDGE_STONE)
        val pondChain = GroveTexturePack.chain(GroveMaterialTexture.POND_CAUSTIC_WATER)

        val activeRig = if (cameraMode == GroveCameraMode.THIRD_PERSON) thirdPersonRig else null

        // Back-to-front Painter's traversal across non-wrapping unit cells: z in [0 .. sz - 2], x in [0 .. sx - 2]
        val zCount = sz - 1
        val xCount = sx - 1
        val zStart = if (camLookZ >= 0.0f) zCount - 1 else 0
        val zDir = if (camLookZ >= 0.0f) -1 else 1
        val xStart = if (camLookX >= 0.0f) xCount - 1 else 0
        val xDir = if (camLookX >= 0.0f) -1 else 1
        val drawTriAFirst = (camLookX >= camLookZ)

        // =========================================================================================
        // PASS 1: Continuous Solid Ground Terrain Mesh (strictly `reg.terrainElevationM`, ZERO waterDepthM!)
        // =========================================================================================
        for (zi in 0 until zCount) {
            val z = zStart + zi * zDir
            val zNext = z + 1
            val wz0 = (z + 0.5f) * reg.cellSizeZ
            val wz1 = (zNext + 0.5f) * reg.cellSizeZ

            for (xi in 0 until xCount) {
                val x = xStart + xi * xDir
                val xNext = x + 1
                val wx0 = (x + 0.5f) * reg.cellSizeX
                val wx1 = (xNext + 0.5f) * reg.cellSizeX

                val i00 = reg.idx2D(x, z)
                val i10 = reg.idx2D(xNext, z)
                val i11 = reg.idx2D(xNext, zNext)
                val i01 = reg.idx2D(x, zNext)

                val c00 = cornerLattice.cornerIdx(x, z)
                val c10 = cornerLattice.cornerIdx(xNext, z)
                val c11 = cornerLattice.cornerIdx(xNext, zNext)
                val c01 = cornerLattice.cornerIdx(x, zNext)

                // Fast frustum rejection when all 4 cell corners lie outside screen bounds (while all in front of camera)
                if (cornerLattice.cornerVis[c00] && cornerLattice.cornerVis[c10] &&
                    cornerLattice.cornerVis[c11] && cornerLattice.cornerVis[c01]
                ) {
                    val sx0 = cornerLattice.cornerScreenX[c00]; val sx1 = cornerLattice.cornerScreenX[c10]
                    val sx2 = cornerLattice.cornerScreenX[c11]; val sx3 = cornerLattice.cornerScreenX[c01]
                    if (max(max(sx0, sx1), max(sx2, sx3)) < -48f || min(min(sx0, sx1), min(sx2, sx3)) > wScreen + 48f) continue
                    val sy0 = cornerLattice.cornerScreenY[c00]; val sy1 = cornerLattice.cornerScreenY[c10]
                    val sy2 = cornerLattice.cornerScreenY[c11]; val sy3 = cornerLattice.cornerScreenY[c01]
                    if (max(max(sy0, sy1), max(sy2, sy3)) < -48f || min(min(sy0, sy1), min(sy2, sy3)) > hScreen + 48f) continue
                }

                val y00 = cornerLattice.cornerWorldY[c00]
                val y10 = cornerLattice.cornerWorldY[c10]
                val y11 = cornerLattice.cornerWorldY[c11]
                val y01 = cornerLattice.cornerWorldY[c01]

                val anchorX = cornerLattice.cornerScreenX[c00]
                val anchorY = cornerLattice.cornerScreenY[c00]

                val dhdx = (y10 - y00) / max(0.08f, wx1 - wx0)
                val dhdz = (y01 - y00) / max(0.08f, wz1 - wz0)
                val nLen = sqrt(dhdx * dhdx + 1.0f + dhdz * dhdz)
                val nx = -dhdx / nLen
                val ny = 1.0f / nLen
                val nz = -dhdz / nLen
                val sunDot = (nx * solar.sunDirX + ny * solar.sunDirY + nz * solar.sunDirZ).coerceIn(0.10f, 1.0f)
                val shadeAtten = (1.0f - 0.48f * reg.canopyShadow2D[i00]).coerceIn(0.38f, 1.0f)
                val hillLight = (0.30f * ambientExposure + 0.74f * sunDot * directSunScale * shadeAtten).coerceIn(0.11f, 1.08f)

                val cellHash = GroveTextureVariance.hash2D(x, z, 0x6A09)
                val chosenDryTex = GroveTextureVariance.selectVariedTerrainTexture(reg, x, z, ny, cameraZoom, cellHash, includeWater = false)
                val dryChain = when (chosenDryTex) {
                    GroveMaterialTexture.BASALT_RIDGE_STONE -> basaltChain
                    GroveMaterialTexture.MEADOW_SUN_GRASS -> meadowChain
                    GroveMaterialTexture.SOIL_HUMUS_CRUMB -> humusChain ?: mossLoamChain
                    GroveMaterialTexture.MOSS_CUSHION_BRYOPHYTE -> mossCushionChain
                    else -> mossLoamChain
                }
                val benthicWetness = max(max(reg.waterDepthM[i00], reg.waterDepthM[i10]), max(reg.waterDepthM[i11], reg.waterDepthM[i01]))

                var anyTriVisible = false
                var cellAvgScale = 1.0f
                var cellCx = anchorX
                var cellCy = anchorY

                // Corner-Attached World-Pinned Ground Texture Mesh (`Canvas.drawBitmapMesh` anchored at `[c00, c10, c01, c11]`):
                // Prevents ANY texture sliding or swimming when the Steward walks, turns, or orbits!
                var cornerMeshDrawn = false
                if (fieldOverlayMode == GroveFieldOverlayMode.NONE && dryChain != null &&
                    cornerLattice.cornerVis[c00] && cornerLattice.cornerVis[c10] &&
                    cornerLattice.cornerVis[c11] && cornerLattice.cornerVis[c01]
                ) {
                    cellAvgScale = 0.25f * (
                        cornerLattice.cornerScale[c00] + cornerLattice.cornerScale[c10] +
                            cornerLattice.cornerScale[c11] + cornerLattice.cornerScale[c01]
                        )
                    cellCx = 0.25f * (
                        cornerLattice.cornerScreenX[c00] + cornerLattice.cornerScreenX[c10] +
                            cornerLattice.cornerScreenX[c11] + cornerLattice.cornerScreenX[c01]
                        )
                    cellCy = 0.25f * (
                        cornerLattice.cornerScreenY[c00] + cornerLattice.cornerScreenY[c10] +
                            cornerLattice.cornerScreenY[c11] + cornerLattice.cornerScreenY[c01]
                        )
                    val cornerMip = when {
                        cameraZoom >= 2.2f || cellAvgScale > 1.35f -> 0
                        cellAvgScale > 0.80f -> 1
                        else -> 2
                    }
                    val tileBmp = dryChain.bitmapAtMip(cornerMip, mipEnabled)
                    cornerMeshDrawn = GroveCornerLockedGroundAndParticulates.drawCornerAttachedGroundTileMesh(
                        canvas = canvas,
                        reg = reg,
                        lattice = cornerLattice,
                        bmp = tileBmp,
                        c00 = c00, c10 = c10, c11 = c11, c01 = c01,
                        wx0 = wx0, wx1 = wx1, wz0 = wz0, wz1 = wz1,
                        hillLight = hillLight,
                        benthicWetness = benthicWetness,
                        cellHash = cellHash,
                        wScreen = wScreen,
                        hScreen = hScreen,
                        projector = projectFn,
                        fillPaint = fillPaint,
                    )
                    if (cornerMeshDrawn) {
                        anyTriVisible = true
                    }
                }

                if (!cornerMeshDrawn) for (tStep in 0..1) {
                    val isTriA = if (drawTriAFirst) (tStep == 0) else (tStep == 1)
                    val vis = if (isTriA) {
                        terrainClipper.buildGroundTrianglePath(
                            wx0, y00, wz0,
                            wx1, y10, wz0,
                            wx1, y11, wz1,
                            wScreen, hScreen, activeRig, projectFn, quadPath,
                        )
                    } else {
                        terrainClipper.buildGroundTrianglePath(
                            wx0, y00, wz0,
                            wx1, y11, wz1,
                            wx0, y01, wz1,
                            wScreen, hScreen, activeRig, projectFn, quadPath,
                        )
                    }
                    if (!vis) continue
                    anyTriVisible = true
                    val avgScale = terrainClipper.lastProjectedAvgScale
                    cellAvgScale = avgScale
                    cellCx = terrainClipper.lastCentroidScreenX
                    cellCy = terrainClipper.lastCentroidScreenY

                    val cellMip = when {
                        cameraZoom >= 2.2f || avgScale > 1.35f -> 0
                        avgScale > 0.80f -> 1
                        else -> 2
                    }

                    if (fieldOverlayMode == GroveFieldOverlayMode.NONE) {
                        if (dryChain != null) {
                            val uvScale = (0.35f * avgScale.coerceIn(0.45f, 3.8f))
                            fillPaint.color = 0xFFFFFFFF.toInt()
                            fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(cellHash)
                            fillPaint.shader = dryChain.configuredVariedShader(
                                mipLevel = cellMip,
                                mipFilteringEnabled = mipEnabled,
                                baseScaleX = uvScale,
                                baseScaleY = uvScale,
                                anchorScreenX = anchorX,
                                anchorScreenY = anchorY,
                                spatialHash = cellHash,
                                allowIsotropicRotation = true,
                            )
                            canvas.drawPath(quadPath, fillPaint)
                            fillPaint.shader = null
                            fillPaint.colorFilter = null
                        } else {
                            fillPaint.shader = null
                            fillPaint.colorFilter = null
                            fillPaint.color = fieldColorFn(x, z, 230)
                            canvas.drawPath(quadPath, fillPaint)
                        }

                        val effHill = if (benthicWetness > 0.015f) hillLight * 0.78f else hillLight
                        val snowFb = SenviaNoaaBiomeAndWorldManager.seasonalSnowCoverAt(reg, wx0, wz0)
                        if (snowFb > 0.02f) {
                            fillPaint.color = Color.argb((snowFb * 225f).toInt().coerceIn(24, 232), 234, 243, 252)
                            canvas.drawPath(quadPath, fillPaint)
                        }
                        if (effHill < 0.78f) {
                            val darkAlpha = ((0.78f - effHill) * 185f).toInt().coerceIn(8, 132)
                            fillPaint.color = Color.argb(darkAlpha, 6, 16, 20)
                            canvas.drawPath(quadPath, fillPaint)
                        } else if (effHill > 0.88f && benthicWetness <= 0.015f) {
                            val warmAlpha = ((effHill - 0.88f) * 160f).toInt().coerceIn(6, 52)
                            fillPaint.color = Color.argb(warmAlpha, 255, 226, 148)
                            canvas.drawPath(quadPath, fillPaint)
                        }
                    } else {
                        fillPaint.shader = null
                        fillPaint.colorFilter = null
                        fillPaint.color = fieldColorFn(x, z, 215)
                        canvas.drawPath(quadPath, fillPaint)
                    }
                }

                if (!anyTriVisible) continue

                // Priority P0 Foreground Detail: only render micro-particulate pebbles & tile edge diffusion on close cells (`effScale >= 0.92f`)!
                val nearFieldGroundPriority = (cellAvgScale * cameraZoom) >= 0.92f
                if (fieldOverlayMode == GroveFieldOverlayMode.NONE && nearFieldGroundPriority) {
                    GroveCornerLockedGroundAndParticulates.drawCornerLockedParticulateGround(
                        canvas = canvas,
                        lattice = cornerLattice,
                        c00 = c00, c10 = c10, c11 = c11, c01 = c01,
                        chosenTex = chosenDryTex,
                        hillLight = hillLight,
                        benthicWetness = benthicWetness,
                        cellAvgScale = cellAvgScale,
                        cameraZoom = cameraZoom,
                        cellHash = cellHash,
                        d = d,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }

                // Overlapped tile edge diffusion + 4-triangle centroid-subdivided pi-tessellation relief (Priority P0 near-field!)
                if (fieldOverlayMode == GroveFieldOverlayMode.NONE && benthicWetness <= 0.015f && nearFieldGroundPriority) {
                    cornerLattice.drawTileOverlapEdgeDiffusion(canvas, reg, x, z, xNext, zNext, d, fillPaint, linePaint)
                    if (cellAvgScale * cameraZoom >= 1.18f &&
                        cornerLattice.cornerVis[c00] && cornerLattice.cornerVis[c10] &&
                        cornerLattice.cornerVis[c11] && cornerLattice.cornerVis[c01]
                    ) {
                        GrovePiTessellationMath.drawTerrainCellPiSubdivisionOverlay(
                            canvas,
                            cornerLattice.cornerScreenX[c00], cornerLattice.cornerScreenY[c00],
                            cornerLattice.cornerScreenX[c10], cornerLattice.cornerScreenY[c10],
                            cornerLattice.cornerScreenX[c11], cornerLattice.cornerScreenY[c11],
                            cornerLattice.cornerScreenX[c01], cornerLattice.cornerScreenY[c01],
                            hillLight, cellHash, d, fillPaint, linePaint,
                        )
                    }
                }

                if (benthicWetness <= 0.012f) {
                    val band00 = (y00 / 0.14f).toInt()
                    val band10 = (y10 / 0.14f).toInt()
                    val band01 = (y01 / 0.14f).toInt()
                    if (band00 != band10 || band00 != band01) {
                        projectFn(wx0, y00, wz0, p00)
                        projectFn(wx1, y10, wz0, p10)
                        projectFn(wx1, y11, wz1, p11)
                        projectFn(wx0, y01, wz1, p01)
                        if (p00[3] > 0f && p10[3] > 0f && p11[3] > 0f && p01[3] > 0f) {
                            linePaint.color = if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) 0x8890CAF9.toInt() else 0x52A5D6A7
                            linePaint.strokeWidth = if (band00 % 2 == 0) 1.35f * d else 0.85f * d
                            if (band00 != band10) {
                                canvas.drawLine(0.5f * (p00[0] + p10[0]), 0.5f * (p00[1] + p10[1]), 0.5f * (p01[0] + p11[0]), 0.5f * (p01[1] + p11[1]), linePaint)
                            } else {
                                canvas.drawLine(0.5f * (p00[0] + p01[0]), 0.5f * (p00[1] + p01[1]), 0.5f * (p10[0] + p11[0]), 0.5f * (p10[1] + p11[1]), linePaint)
                            }
                        }
                    }
                }

                if (cellAvgScale * cameraZoom >= 2.6f && benthicWetness <= 0.015f && reg.soilConductivity[i00] <= 1.75f) {
                    fillPaint.color = 0xAA3E2C1E.toInt()
                    canvas.drawCircle(cellCx - 2.2f * d, cellCy + 1.4f * d, 1.3f * d, fillPaint)
                    canvas.drawCircle(cellCx + 2.8f * d, cellCy - 1.1f * d, 1.1f * d, fillPaint)
                    linePaint.color = 0xCC689F38.toInt()
                    linePaint.strokeWidth = 0.95f * d
                    canvas.drawLine(cellCx, cellCy, cellCx - 1.8f * d, cellCy - 4.8f * d, linePaint)
                    canvas.drawLine(cellCx + 1.2f * d, cellCy, cellCx + 3.2f * d, cellCy - 4.2f * d, linePaint)
                }
            }
        }

        // =========================================================================================
        // PASS 2: Separate Translucent Pond Water Surface Mesh (Wet Cells Only, Shoreline-Clipped!)
        // =========================================================================================
        for (zi in 0 until zCount) {
            val z = zStart + zi * zDir
            val zNext = z + 1
            val wz0 = (z + 0.5f) * reg.cellSizeZ
            val wz1 = (zNext + 0.5f) * reg.cellSizeZ

            for (xi in 0 until xCount) {
                val x = xStart + xi * xDir
                val xNext = x + 1
                val i00 = reg.idx2D(x, z)
                val i10 = reg.idx2D(xNext, z)
                val i11 = reg.idx2D(xNext, zNext)
                val i01 = reg.idx2D(x, zNext)

                val hw00 = reg.waterDepthM[i00]
                val hw10 = reg.waterDepthM[i10]
                val hw11 = reg.waterDepthM[i11]
                val hw01 = reg.waterDepthM[i01]
                val maxHw = max(max(hw00, hw10), max(hw11, hw01))
                if (maxHw <= 0.012f) continue

                val baseWaterSurfaceY = terrainClipper.computeHydrostaticWaterSurfaceY(reg, i00, i10, i11, i01)
                if (baseWaterSurfaceY.isNaN()) continue

                val wx0 = (x + 0.5f) * reg.cellSizeX
                val wx1 = (xNext + 0.5f) * reg.cellSizeX
                val y00 = reg.terrainElevationM[i00]
                val y10 = reg.terrainElevationM[i10]
                val y11 = reg.terrainElevationM[i11]
                val y01 = reg.terrainElevationM[i01]

                val waveLift = pondWaves?.waveHeightAtCell(reg, i00, wx0, wz0, simTimeSec) ?: 0.0f
                val waterSurfaceY = baseWaterSurfaceY + waveLift

                projectFn(wx0, waterSurfaceY, wz0, p00)
                val wAnchorX = p00[0]
                val wAnchorY = p00[1]

                if (!reg.isInsidePondBasin(x, z) && !reg.isInsidePondBasin(xNext, zNext)) continue
                val cellHash = GroveTextureVariance.hash2D(x, z, 0x6A09)
                // Stage 140: Physical Schlick Fresnel translucent water (steep look-down clear -> grazing sky/canopy reflective!)
                val ndotvWater = when {
                    cameraMode == GroveCameraMode.TOP_DOWN_ORTHO -> 1.0f
                    activeRig != null -> {
                        val vxW = activeRig.eyeX - 0.5f * (wx0 + wx1)
                        val vyW = activeRig.eyeY - waterSurfaceY
                        val vzW = activeRig.eyeZ - 0.5f * (wz0 + wz1)
                        val dW = sqrt(vxW * vxW + vyW * vyW + vzW * vzW).coerceAtLeast(0.1f)
                        (vyW / dW).coerceIn(0.05f, 1.0f)
                    }
                    else -> sin(cameraPitchRad.coerceIn(0.08f, 1.52f)).coerceIn(0.08f, 1.0f)
                }
                val fresnel = (0.025f + 0.975f * (1.0f - ndotvWater).pow(4.2f)).coerceIn(0.025f, 0.86f)
                val cloudCovW = sky?.cloudCoverageFraction?.coerceIn(0f, 1f) ?: 0.32f
                val isDayW = solar.sunAboveHorizon
                val skyReflR = (if (isDayW) (186f + 24f * cloudCovW) else 52f) * ambientExposure.coerceIn(0.28f, 1.05f)
                val skyReflG = (if (isDayW) (192f + 22f * cloudCovW) else 58f) * ambientExposure.coerceIn(0.28f, 1.05f)
                val skyReflB = (if (isDayW) (198f + 16f * cloudCovW) else 66f) * ambientExposure.coerceIn(0.28f, 1.05f)
                val canopyTilt = ((cellHash and 7) / 7.0f) * 0.28f
                val reflR = (skyReflR * (1.0f - canopyTilt) + 64f * canopyTilt * ambientExposure).toInt().coerceIn(22, 232)
                val reflG = (skyReflG * (1.0f - canopyTilt) + 82f * canopyTilt * ambientExposure).toInt().coerceIn(26, 236)
                val reflB = (skyReflB * (1.0f - canopyTilt) + 70f * canopyTilt * ambientExposure).toInt().coerceIn(30, 238)
                val waterAlpha = (18 + (maxHw * 38f).toInt() + (fresnel * 136f).toInt()).coerceIn(18, 168)

                val c00w = cornerLattice.cornerIdx(x, z)
                val c10w = cornerLattice.cornerIdx(xNext, z)
                val c11w = cornerLattice.cornerIdx(xNext, zNext)
                val c01w = cornerLattice.cornerIdx(x, zNext)
                var waterCornerLocked = false
                if (fieldOverlayMode == GroveFieldOverlayMode.NONE && pondChain != null &&
                    cornerLattice.cornerVis[c00w] && cornerLattice.cornerVis[c10w] &&
                    cornerLattice.cornerVis[c11w] && cornerLattice.cornerVis[c01w]
                ) {
                    val wScaleAvg = 0.25f * (
                        cornerLattice.cornerScale[c00w] + cornerLattice.cornerScale[c10w] +
                            cornerLattice.cornerScale[c11w] + cornerLattice.cornerScale[c01w]
                        )
                    val wMip = when {
                        cameraZoom >= 2.2f || wScaleAvg > 1.35f -> 0
                        wScaleAvg > 0.80f -> 1
                        else -> 2
                    }
                    val pondBmp = pondChain.bitmapAtMip(wMip, mipEnabled)
                    waterCornerLocked = GroveCornerLockedGroundAndParticulates.drawCornerAttachedWaterTileMesh(
                        canvas = canvas,
                        bmp = pondBmp,
                        wx0 = wx0, wx1 = wx1, wz0 = wz0, wz1 = wz1,
                        y00 = y00, y10 = y10, y11 = y11, y01 = y01,
                        hw00 = hw00, hw10 = hw10, hw11 = hw11, hw01 = hw01,
                        waterSurfaceY = waterSurfaceY,
                        baseWaterAlpha = waterAlpha,
                        simTimeSec = simTimeSec,
                        cellHash = cellHash,
                        wScreen = wScreen,
                        hScreen = hScreen,
                        projector = projectFn,
                        fillPaint = fillPaint,
                    )
                }

                if (!waterCornerLocked) for (tStep in 0..1) {
                    val isTriA = if (drawTriAFirst) (tStep == 0) else (tStep == 1)
                    val vis = if (isTriA) {
                        terrainClipper.buildShorelineClippedWaterTrianglePath(
                            wx0, y00, wz0,
                            wx1, y10, wz0,
                            wx1, y11, wz1,
                            waterSurfaceY, wScreen, hScreen, activeRig, projectFn, quadPath,
                        )
                    } else {
                        terrainClipper.buildShorelineClippedWaterTrianglePath(
                            wx0, y00, wz0,
                            wx1, y11, wz1,
                            wx0, y01, wz1,
                            waterSurfaceY, wScreen, hScreen, activeRig, projectFn, quadPath,
                        )
                    }
                    if (!vis) continue

                    fillPaint.shader = null
                    fillPaint.colorFilter = null
                    fillPaint.color = Color.argb(waterAlpha, reflR, reflG, reflB)
                    canvas.drawPath(quadPath, fillPaint)
                }
            }
        }

        // Render semi-transparent dynamic travelling pond waveforms, bathing/drinking ripples & 3D Particulate Pond Water!
        pondWaves?.drawSemiTransparentPondWaveforms(canvas, reg, simTimeSec, d, projectFn, fillPaint, linePaint)
        if (fieldOverlayMode == GroveFieldOverlayMode.NONE) {
            GroveCornerLockedGroundAndParticulates.drawParticulatePondWater3D(
                canvas = canvas,
                reg = reg,
                solar = solar,
                pondWaves = pondWaves,
                simTimeSec = simTimeSec,
                d = d,
                projector = projectFn,
                fillPaint = fillPaint,
            )
        }

        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            for (z in 2 until sz - 2 step 6) {
                for (x in 2 until sx - 2 step 6) {
                    val elev = reg.terrainElevationM[reg.idx2D(x, z)]
                    val wx = (x + 0.5f) * reg.cellSizeX
                    val wz = (z + 0.5f) * reg.cellSizeZ
                    projectFn(wx, elev, wz, p00)
                    if (p00[3] > 0f && cameraZoom >= 1.35f) {
                        badgePaint.color = 0xAAFFF59D.toInt()
                        canvas.drawText(String.format(Locale.US, "%.2fm", elev), p00[0] - 10f * d, p00[1], badgePaint)
                    }
                }
            }
        }
    }

    /**
     * Renders 3D faceted Columnar Basalt Rock Boulders, Substrate-Bound Bryophyte Moss Cushions on Rock & Wood,
     * Decomposer Forest Bugs (Ground Beetles, Isopods, Millipedes), and optional 4D Spacetime Worldtubes!
     */
    fun drawSingleBasaltBoulder(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        rock: BasaltOutcropBoulder,
        mipEnabled: Boolean,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val basaltChain = GroveTexturePack.chain(GroveMaterialTexture.BASALT_RIDGE_STONE)
        val baseY = reg.terrainHeightAt(rock.x, rock.z)
        projectFn(rock.x, baseY + rock.radiusY * 0.45f, rock.z, projA)
        if (projA[3] <= 0f) return
        val sc = projA[2].coerceIn(0.08f, 16.0f)
        val rxPx = (rock.radiusX * 32f * d * sc).coerceIn(2.2f * d, 180f * d)
        val ryPx = (rock.radiusY * 32f * d * sc).coerceIn(1.8f * d, 140f * d)

        // Unique per-boulder fractured columnar basalt silhouette & stochastic mineral UV orientation!
        val rHash = GroveTextureVariance.hash2D(rock.id * 31, (rock.x * 10f).toInt(), 0x8B23)
        val j1 = GroveTextureVariance.signedFromHash(rHash, 0) * 0.16f
        val j2 = GroveTextureVariance.signedFromHash(rHash, 6) * 0.18f
        val j3 = GroveTextureVariance.signedFromHash(rHash, 12) * 0.16f

        rockPath.reset()
        rockPath.moveTo(projA[0] - rxPx, projA[1] + ryPx * (0.44f + j1 * 0.3f))
        rockPath.lineTo(projA[0] - rxPx * (0.72f + j1), projA[1] - ryPx * (0.54f + j2 * 0.4f))
        rockPath.lineTo(projA[0] + rxPx * (-0.06f + j2), projA[1] - ryPx * (0.92f + j3 * 0.3f))
        rockPath.lineTo(projA[0] + rxPx * (0.68f + j3), projA[1] - ryPx * (0.48f - j1 * 0.4f))
        rockPath.lineTo(projA[0] + rxPx, projA[1] + ryPx * (0.42f - j2 * 0.3f))
        rockPath.lineTo(projA[0] + rxPx * (0.32f + j1), projA[1] + ryPx * 0.68f)
        rockPath.close()

        val softCorner = GroveSoftRadiometricPipeline.smoothOrganicCornerEffect(d)
        fillPaint.pathEffect = softCorner
        if (basaltChain != null && rxPx >= 7.5f * d) {
            // Curved 3D ellipsoidal boulder dome texture warping (`drawBitmapMesh` radial foreshortening + hemisphere normal shading!)
            canvas.save()
            canvas.clipPath(rockPath)
            GroveCurvedSurfaceTexturer.drawCurvedDomeSurface(
                canvas = canvas,
                bmp = basaltChain.bitmapAtMip(if (sc > 0.9f) 0 else 1, mipEnabled),
                cx = projA[0],
                cy = projA[1],
                rxPx = rxPx,
                ryPx = ryPx,
                sunSide = 1.0f,
                spatialHash = rHash,
                envAlpha = 242,
                paint = fillPaint,
            )
            canvas.restore()
        } else if (basaltChain != null) {
            fillPaint.color = 0xFFFFFFFF.toInt()
            fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(rHash)
            fillPaint.shader = basaltChain.configuredVariedShader(
                mipLevel = if (sc > 1.2f) 0 else 1,
                mipFilteringEnabled = mipEnabled,
                baseScaleX = 0.34f * sc.coerceAtMost(2.4f),
                baseScaleY = 0.34f * sc.coerceAtMost(2.4f),
                anchorScreenX = projA[0],
                anchorScreenY = projA[1],
                spatialHash = rHash,
                allowIsotropicRotation = true,
            )
            canvas.drawPath(rockPath, fillPaint)
            fillPaint.shader = null
            fillPaint.colorFilter = null
        } else {
            fillPaint.color = GroveSoftRadiometricPipeline.softenReflectedMaterialArgb(0xFF5C6B72.toInt(), 0.90f, 0.25f)
            canvas.drawPath(rockPath, fillPaint)
        }
        fillPaint.pathEffect = null
        // 3D Software Blinn-Phong Rounded Geodesic Basalt Tessellation + North Moss Cap
        if (rxPx >= 4.2f * d) {
            val boulderTop = GroveSoftRadiometricPipeline.softenReflectedMaterialArgb(0xD2656E74.toInt(), 0.92f, 0.24f)
            val boulderBot = GroveSoftRadiometricPipeline.softenReflectedMaterialArgb(0xD240464C.toInt(), 0.88f, 0.24f)
            GrovePiTessellationMath.beginTriangleBatch()
            GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                cx = rock.x,
                cy = baseY + rock.radiusY * 0.10f,
                cz = rock.z,
                rx = rock.radiusX * 0.96f,
                ry = rock.radiusY * 0.92f,
                rz = rock.radiusZ * 0.96f,
                latRings = 4,
                lonSegs = 12,
                baseTopArgb = boulderTop,
                baseBotArgb = boulderBot,
                fullSphere = false,
            ) { wx, wy, wz, out ->
                projectFn(wx, wy, wz, out)
                out[3] > 0.1f
            }
            if (rock.northMossCoverage > 0.30f) {
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    cx = rock.x,
                    cy = baseY + rock.radiusY * 0.78f,
                    cz = rock.z - rock.radiusZ * 0.16f,
                    rx = rock.radiusX * 0.56f,
                    ry = rock.radiusY * 0.24f,
                    rz = rock.radiusZ * 0.52f,
                    latRings = 3,
                    lonSegs = 10,
                    baseTopArgb = GroveSoftRadiometricPipeline.softenReflectedMaterialArgb(0xC8547244.toInt(), 0.90f, 0.28f),
                    baseBotArgb = GroveSoftRadiometricPipeline.softenReflectedMaterialArgb(0xC83C5232.toInt(), 0.88f, 0.28f),
                    fullSphere = false,
                ) { wx, wy, wz, out ->
                    projectFn(wx, wy, wz, out)
                    out[3] > 0.1f
                }
            }
            GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
        }
        linePaint.pathEffect = softCorner
        linePaint.color = 0x42384248.toInt()
        linePaint.strokeWidth = 0.95f * d
        canvas.drawPath(rockPath, linePaint)
        linePaint.pathEffect = null
    }

    fun drawRocksMossBugsAnd4DWorldtubes(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        vol: VolumetricMatterAndTrophicSystem,
        cameraMode: GroveCameraMode,
        cameraZoom: Float,
        mipEnabled: Boolean,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        projB: FloatArray,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        includeBoulders: Boolean = true,
        includeLabels: Boolean = false,
    ) {
        val mossChain = GroveTexturePack.chain(GroveMaterialTexture.MOSS_CUSHION_BRYOPHYTE)
        val bugSprite = GroveTexturePack.sprite(GroveSpriteSheetId.FOREST_DECOMPOSER_BUGS)

        // 1) 4D Spacetime Worldtubes (when Dim: 4D Spacetime is active, render translucent temporal chrono-envelopes!)
        if (vol.dimensionalMode == GroveDimensionalModelMode.DIM_4D_SPACETIME_WORLDTUBE) {
            fillPaint.shader = null
            for (idx in vol.worldtubeSlices.indices) {
                val sl = vol.worldtubeSlices[idx]
                projectFn(sl.x, sl.y, sl.z, projA)
                if (projA[3] <= 0f) continue
                val ageFrac = idx.toFloat() / max(1, vol.worldtubeSlices.size).toFloat()
                val alpha = (18 + (86 * ageFrac).toInt()).coerceIn(14, 110)
                fillPaint.color = (sl.tintArgb and 0x00FFFFFF) or (alpha shl 24)
                val rPx = (sl.characteristicRadiusM * 32f * d * projA[2]).coerceIn(1.8f * d, 64f * d)
                canvas.drawCircle(projA[0], projA[1], rPx, fillPaint)
            }
        }

        // 2) Sculpted 3D Faceted Basalt Outcrop Boulders (when not deferred to depth-sorted 3D entity pass)
        if (includeBoulders) {
            for (rock in vol.basaltBoulders) {
                drawSingleBasaltBoulder(canvas, reg, rock, mipEnabled, projectFn, projA, d, fillPaint, linePaint)
            }
        }

        // 3) Velvety Bryophyte Moss Cushions Growing Specifically on Shaded Rock, Decaying Logs & Old Bark!
        for (mp in vol.mossPatches) {
            projectFn(mp.x, mp.y, mp.z, projA)
            if (projA[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.08f, 16.0f)
            val mrPx = (mp.radiusM * 32f * d * sc).coerceIn(1.8f * d, 96f * d)
            if (mossChain != null) {
                val mHash = GroveTextureVariance.hash2D(mp.id * 17, mp.hostId * 29, 0x3D71)
                fillPaint.color = 0xFFFFFFFF.toInt()
                fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(mHash)
                fillPaint.shader = mossChain.configuredVariedShader(
                    mipLevel = if (sc > 1.1f) 0 else 1,
                    mipFilteringEnabled = mipEnabled,
                    baseScaleX = 0.42f * sc.coerceAtMost(2.5f),
                    baseScaleY = 0.42f * sc.coerceAtMost(2.5f),
                    anchorScreenX = projA[0],
                    anchorScreenY = projA[1],
                    spatialHash = mHash,
                    allowIsotropicRotation = true,
                )
                canvas.drawOval(projA[0] - mrPx, projA[1] - mrPx * 0.56f, projA[0] + mrPx, projA[1] + mrPx * 0.56f, fillPaint)
                fillPaint.shader = null
                fillPaint.colorFilter = null
            } else {
                fillPaint.color = 0xDD4E9A42.toInt()
                canvas.drawOval(projA[0] - mrPx, projA[1] - mrPx * 0.56f, projA[0] + mrPx, projA[1] + mrPx * 0.56f, fillPaint)
            }
            // Zoomed-in micro-detail: erect golden bryophyte moss sporophyte stalks & capsules!
            if (sc * cameraZoom >= 2.3f && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
                linePaint.color = 0xDDC89D46.toInt()
                linePaint.strokeWidth = 0.9f * d
                fillPaint.color = 0xFFE6B84C.toInt()
                for (sp in -2..2) {
                    val sx = projA[0] + sp * (mrPx * 0.30f)
                    val sy = projA[1] - mrPx * 0.25f
                    val stalkH = (4.2f + (sp and 1) * 1.6f) * d * sc.coerceAtMost(2.2f)
                    canvas.drawLine(sx, sy, sx + 1.0f * d, sy - stalkH, linePaint)
                    canvas.drawCircle(sx + 1.0f * d, sy - stalkH, 1.25f * d, fillPaint)
                }
            }
        }

        // 4) Active Crawling Forest-Floor Decomposer Bugs & Tiny Woodland Spiders (articulated macro->micro detail!)
        fillPaint.shader = null
        for (bug in vol.forestBugs) {
            val by = reg.terrainHeightAt(bug.x, bug.z) + 0.025f
            projectFn(bug.x, by, bug.z, projA)
            if (projA[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.08f, 24.0f)
            if (sc * cameraZoom < 0.36f && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) continue
            if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO && cameraZoom < 2.0f) continue
            val halfPx = (bug.kind.bodyLengthM * 36f * d * sc).coerceIn(2.0f * d, 32f * d)
            GroveWorldInspectorAndMicroEcology.drawArticulatedArthropodSw(
                canvas = canvas, bug = bug, sx = projA[0], sy = projA[1], halfPx = halfPx,
                d = d, cameraZoom = cameraZoom, fillPaint = fillPaint, linePaint = linePaint,
                badgePaint = badgePaint, includeLabels = includeLabels,
            )
        }
    }

    /**
     * Classical Reference Tree-Drawing Anatomy — Split-and-Slip (`🪾`) Branch Joints, Bark Collars, Cross-Contours &
     * Zoom-Progressive Euler/Golden-Ratio Leaves with Recursive Murray's-Law Fractal Venation!
     */
    fun drawSplitAndSlipBotanicalTree(
        canvas: Canvas,
        te: TreeEntity,
        solar: SolarTraversalTracker,
        season: GroveSeason,
        dimMode: GroveDimensionalModelMode,
        cameraMode: GroveCameraMode,
        cameraZoom: Float,
        texMip: Int,
        mipEnabled: Boolean,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        p0: FloatArray,
        p1: FloatArray,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        terrainHeightFn: ((Float, Float) -> Float)? = null,
    ) {
        val barkChain = GroveTexturePack.chain(AnatomicalFaunaRenderer.barkTextureForSpecies(te.genome.speciesId))
        val folChain = GroveTexturePack.chain(AnatomicalFaunaRenderer.foliageTextureForSpecies(te.genome.speciesId))
        val mossChain = GroveTexturePack.chain(GroveMaterialTexture.MOSS_CUSHION_BRYOPHYTE)
        val segs = te.currentPhysicalState.canopySegments

        // Sun screen-space direction hint for cylindrical core-shadow vs sunlit bark side
        val sunScreenSide = if (solar.sunDirX >= 0f) 1f else -1f

        val baseSeg0 = segs.firstOrNull()
        val treeDepthM = if (baseSeg0 != null) {
            projectFn(te.baseX, baseSeg0.y0, te.baseZ, p0)
            if (p0[3] > 0.18f) p0[3] else 10.0f
        } else 10.0f
        val distLod = GroveObjectProcessPipeline.classifyDistanceLod(treeDepthM, cameraZoom)
        val lodBlend = GroveObjectProcessPipeline.evaluateContinuousLod(treeDepthM, cameraZoom)

        // Pass 1: Classical Split-and-Slip (`🪾`) Structural Trunk & Branch Drawing
        // Buttress roots & ground collar are drawn AFTER seg.depth == 0 trunk so roots overlap & seat tangent to trunk!
        for (sIdx in segs.indices) {
            val seg = segs[sIdx]
            if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO && seg.depth > 2 && cameraZoom < 2.0f) continue
            if (distLod == GroveDistanceLodTier.FAR_SIMPLIFIED && seg.depth > 3) continue
            if (distLod == GroveDistanceLodTier.HORIZON_SILHOUETTE && seg.depth > 2) continue
            val birdBend = if (seg.depth >= 1) MushroomFootfallAndBirdPerchSystem.branchBendMetersForTree(te.entityIndex) else 0f
            val stormWhip = GroveStormWindAndRainEngine.stormIntensity01
            val twigGust = if (seg.depth >= 2 && stormWhip > 0.06f) {
                val ph = seg.x1 * 0.9f + seg.z1 * 0.7f + te.currentPhysicalState.swayOffsetX * 9.5f + sIdx * 0.6f
                stormWhip * (0.022f * seg.depth) * sin(ph * 2.4f)
            } else 0f
            val bendY0 = if (seg.depth >= 2) birdBend * 0.55f else 0f
            val bendY1 = if (seg.depth >= 1) birdBend * (0.65f + 0.35f * seg.depth.coerceAtMost(5)) - abs(twigGust) * 0.45f else 0f
            projectFn(seg.x0, seg.y0 + bendY0, seg.z0, p0)
            projectFn(seg.x1 + twigGust, seg.y1 + bendY1, seg.z1 + twigGust * 0.7f, p1)
            if (p0[3] <= 0f || p1[3] <= 0f) continue

            val sc0 = p0[2].coerceIn(0.06f, 20.0f)
            val sc1 = p1[2].coerceIn(0.06f, 20.0f)
            val bodyBoost = if (seg.depth == 0) 46f else if (seg.depth == 1) 40f else 35f
            val r0Px = max(1.05f, seg.r0 * bodyBoost * d * sc0)
            val r1Px = max(0.75f, seg.r1 * bodyBoost * d * sc1)
            if (seg.depth == 0 && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO && r0Px >= 3.0f * d) {
                GroveSceneDepthBuffer.writeSolidCapsule(p0[0], p0[1], p1[0], p1[1], r0Px * 0.78f, min(p0[3], p1[3]))
            }

            val rawDx = p1[0] - p0[0]
            val rawDy = p1[1] - p0[1]
            val segLen = sqrt(rawDx * rawDx + rawDy * rawDy)
            if (segLen < 0.8f) continue
            val nx = -rawDy / segLen
            val ny = rawDx / segLen

            // CLASSICAL SPLIT-AND-SLIP (`🪾`) JOINT CONSTRUCTION:
            // Lateral branches (depth >= 1) do NOT poke from the parent's dead center — they SLIP laterally off the
            // parent's outer bark cylinder with a swollen branch-collar shoulder and curved S-taper!
            val slipSign = if ((sIdx + te.entityIndex) % 2 == 0) 1f else -1f
            val slipOffsetPx = if (seg.depth >= 1) (r0Px * 0.34f * slipSign) else 0f
            val sx0 = p0[0] + nx * slipOffsetPx
            val sy0 = p0[1] + ny * slipOffsetPx
            val sx1 = p1[0]
            val sy1 = p1[1]

            val dx = sx1 - sx0
            val dy = sy1 - sy0
            val collarFlare = if (seg.depth == 0) r0Px * 1.82f else r0Px * 1.32f
            // Organic bow curve in mid-limb so branches have living gesture rather than rigid ruler segments
            val bowPx = if (seg.depth >= 1) (segLen * 0.065f * slipSign) else 0f
            val midX = sx0 + dx * 0.46f + nx * bowPx
            val midY = sy0 + dy * 0.46f + ny * bowPx
            val midR = (r0Px * 0.56f + r1Px * 0.44f)

            branchPath.reset()
            branchPath.moveTo(sx0 + nx * collarFlare, sy0 + ny * collarFlare)
            branchPath.quadTo(midX + nx * midR, midY + ny * midR, sx1 + nx * r1Px, sy1 + ny * r1Px)
            branchPath.lineTo(sx1 - nx * r1Px, sy1 - ny * r1Px)
            branchPath.quadTo(midX - nx * midR, midY - ny * midR, sx0 - nx * collarFlare, sy0 - ny * collarFlare)
            branchPath.close()

            val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() - 90f
            val effMip = if (cameraZoom >= 2.2f) 0 else texMip
            if (barkChain != null && r0Px >= 8.5f * d && segLen >= 16.0f * d) {
                // Priority P0 Close-Up Bark Mesh: Curved 3D Cylindrical Bark Texture Warping reserved for foreground hero trunks/boughs!
                val segHash = GroveTextureVariance.hash2D(te.entityIndex * 43, sIdx * 19 + seg.depth * 7, 0x91C5)
                GroveCurvedSurfaceTexturer.drawCurvedTubeSurface(
                    canvas = canvas,
                    bmp = barkChain.bitmapAtMip(effMip, mipEnabled),
                    x0 = sx0, y0 = sy0,
                    ctrlX = midX, ctrlY = midY,
                    x1 = sx1, y1 = sy1,
                    r0Px = collarFlare,
                    rMidPx = midR,
                    r1Px = r1Px,
                    sunSide = sunScreenSide,
                    spatialHash = segHash,
                    envAlpha = 255,
                    anisotropicRimGain = 0.14f,
                    paint = fillPaint,
                )
            } else if (barkChain != null) {
                val segHash = GroveTextureVariance.hash2D(te.entityIndex * 43, sIdx * 19 + seg.depth * 7, 0x91C5)
                val depthGrainScale = (0.31f - 0.035f * seg.depth.coerceAtMost(4)).coerceIn(0.18f, 0.34f)
                fillPaint.color = 0xFFFFFFFF.toInt()
                fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(segHash)
                fillPaint.shader = barkChain.configuredVariedShader(
                    mipLevel = effMip,
                    mipFilteringEnabled = mipEnabled,
                    baseScaleX = depthGrainScale,
                    baseScaleY = depthGrainScale,
                    anchorScreenX = sx0,
                    anchorScreenY = sy0,
                    spatialHash = segHash,
                    allowIsotropicRotation = false,
                    baseRotationDeg = angleDeg,
                )
                canvas.drawPath(branchPath, fillPaint)
                fillPaint.shader = null
                fillPaint.colorFilter = null
            } else {
                fillPaint.shader = null
                fillPaint.color = 0xFF6D5442.toInt()
                canvas.drawPath(branchPath, fillPaint)
            }

            // Classical Cylindrical Form Modeling:
            // 1) Sunlit bark highlight edge, 2) Core shadow band on opposite flank, 3) Axillary bark collar inclusion crease (`🪾`)!
            linePaint.color = 0x28E6D5B8
            linePaint.strokeWidth = max(0.8f, r0Px * 0.18f)
            canvas.drawLine(
                sx0 + nx * collarFlare * 0.78f * sunScreenSide,
                sy0 + ny * collarFlare * 0.78f * sunScreenSide,
                sx1 + nx * r1Px * 0.78f * sunScreenSide,
                sy1 + ny * r1Px * 0.78f * sunScreenSide,
                linePaint,
            )

            if (dimMode == GroveDimensionalModelMode.DIM_2D_CROSS_SECTION) {
                // Subtle cyan caliper ring overlay preserving natural bark & foliage (zero bare orange wireframe!)
                linePaint.color = 0x5580DEEA
                linePaint.strokeWidth = max(0.8f, 1.0f * d)
                canvas.drawCircle(sx0, sy0, r0Px, linePaint)
            }

            linePaint.color = 0x7A1B1109
            linePaint.strokeWidth = max(1.0f, r0Px * 0.30f)
            canvas.drawLine(
                sx0 - nx * collarFlare * 0.65f * sunScreenSide,
                sy0 - ny * collarFlare * 0.65f * sunScreenSide,
                sx1 - nx * r1Px * 0.65f * sunScreenSide,
                sy1 - ny * r1Px * 0.65f * sunScreenSide,
                linePaint,
            )

            if (seg.depth >= 1 && r0Px >= 1.8f * d) {
                // Dark bark collar ridge & axillary crotch crease where lateral slip-branch emerges from parent limb!
                linePaint.color = 0xAA23150B.toInt()
                linePaint.strokeWidth = max(1.0f, r0Px * 0.24f)
                canvas.drawArc(
                    sx0 - collarFlare, sy0 - collarFlare * 0.65f,
                    sx0 + collarFlare, sy0 + collarFlare * 0.65f,
                    15f, 150f, false, linePaint,
                )
            }

            // Zoom-Progressive Cross-Contour Bark Ellipses, Fissure Plates & Shaded Trunk Moss!
            if (lodBlend.nearHero01 > 0.12f && r0Px >= 4.5f * d) {
                val crossAlpha = (0x58 * lodBlend.nearHero01).toInt().coerceIn(8, 0x58)
                linePaint.color = (crossAlpha shl 24) or 0x26170C
                linePaint.strokeWidth = 0.95f * d
                val ringCount = if (cameraZoom >= 2.5f) 5 else 2
                for (rk in 1..ringCount) {
                    val tf = rk.toFloat() / (ringCount + 1).toFloat()
                    val rx = sx0 + dx * tf
                    val ry = sy0 + dy * tf
                    val rr = r0Px * (1f - tf) + r1Px * tf
                    // Cross-contour half-ellipse wrapping around the 3D cylinder of the trunk/branch!
                    canvas.drawLine(rx - nx * rr * 0.85f, ry - ny * rr * 0.85f, rx + nx * rr * 0.35f, ry + ny * rr * 0.35f + 1.8f * d, linePaint)
                }
                // Bark-hugging shaded north-flank bryophyte moss strip strictly bounded inside trunk contour (zero floating oval!)
                if (seg.depth == 0 && te.maturityScale >= 0.88f && segLen >= r0Px * 1.4f) {
                    linePaint.color = 0x6E3B6E3C
                    linePaint.strokeCap = Paint.Cap.ROUND
                    linePaint.strokeWidth = (r0Px * 0.24f).coerceIn(1.2f * d, 7.5f * d)
                    val mInset = -0.44f * sunScreenSide
                    canvas.drawLine(
                        sx0 + dx * 0.16f + nx * r0Px * mInset,
                        sy0 + dy * 0.16f + ny * r0Px * mInset,
                        sx0 + dx * 0.68f + nx * (0.65f * r0Px + 0.35f * r1Px) * mInset,
                        sy0 + dy * 0.68f + ny * (0.65f * r0Px + 0.35f * r1Px) * mInset,
                        linePaint,
                    )
                    linePaint.strokeCap = Paint.Cap.BUTT
                }
            }

            // Draw terrain-conformed 3D buttress roots AFTER the basal trunk cylinder so roots sit tangent to the trunk!
            if (seg.depth == 0 && (lodBlend.nearHero01 > 0.08f || (lodBlend.midDetail01 > 0.15f && cameraZoom >= 1.35f))) {
                val bx = seg.x0
                val by = terrainHeightFn?.invoke(seg.x0, seg.z0) ?: seg.y0
                val bz = seg.z0
                val trunkR = seg.r0.coerceAtLeast(0.04f)
                val trunkOuterR = trunkR * 1.52f
                val trunkRadPx = trunkR * 46f * d * sc0
                if (p0[3] > 0.15f && trunkRadPx >= 1.8f * d) {
                    val ageRootScale = (0.68f + 0.58f * ((te.maturityScale - 0.45f) / 0.70f).coerceIn(0f, 1f))
                    val rootCount = (5 + (te.entityIndex % 3)).coerceIn(5, 7)
                    val collarSkirtR = (trunkOuterR * (1.85f + 0.65f * ageRootScale)).coerceIn(0.28f, 1.55f)
                    val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.18f, 1.0f) else 0.24f
                    val barkCol = when {
                        te.genome.speciesId.contains("thuja") -> 0xFF6B4C3B.toInt()
                        te.genome.speciesId.contains("pinus") -> 0xFF755240.toInt()
                        else -> 0xFF5A4638.toInt()
                    }
                    val humusBoundCol = GrovePiTessellationMath.scaleColorRgb(0xFF423627.toInt(), 0.58f + 0.42f * sunUp, 224)
                    val mossEdgeCol = GrovePiTessellationMath.scaleColorRgb(0xFF3E633A.toInt(), 0.58f + 0.42f * sunUp, 138)
                    val pSk0 = FloatArray(4)
                    val pSk1 = FloatArray(4)
                    val pR0 = FloatArray(4)
                    val pR1 = FloatArray(4)
                    val pR2 = FloatArray(4)
                    val pSh0 = FloatArray(4)
                    val pShL = FloatArray(4)

                    GrovePiTessellationMath.beginTriangleBatch()
                    val skirtSectors = 8
                    projectFn(bx, by + trunkOuterR * 0.40f, bz, pR0)
                    if (pR0[3] > 0.15f) {
                        for (sk in 0 until skirtSectors) {
                            val a0 = sk * (2.0f * Math.PI.toFloat() / skirtSectors.toFloat())
                            val a1 = (sk + 1) * (2.0f * Math.PI.toFloat() / skirtSectors.toFloat())
                            val wob0 = 0.88f + 0.22f * sin(a0 * 3f + te.entityIndex)
                            val wob1 = 0.88f + 0.22f * sin(a1 * 3f + te.entityIndex)
                            val sxA = bx + cos(a0) * collarSkirtR * wob0
                            val szA = bz + sin(a0) * collarSkirtR * wob0
                            val sxB = bx + cos(a1) * collarSkirtR * wob1
                            val szB = bz + sin(a1) * collarSkirtR * wob1
                            val gyA = terrainHeightFn?.invoke(sxA, szA) ?: by
                            val gyB = terrainHeightFn?.invoke(sxB, szB) ?: by
                            projectFn(sxA, gyA + 0.012f, szA, pSk0)
                            projectFn(sxB, gyB + 0.012f, szB, pSk1)
                            if (pSk0[3] > 0.15f && pSk1[3] > 0.15f) {
                                GrovePiTessellationMath.pushDepthSortedTriangle(
                                    pR0[0], pR0[1], humusBoundCol,
                                    pSk0[0], pSk0[1], mossEdgeCol,
                                    pSk1[0], pSk1[1], mossEdgeCol,
                                    (pR0[3] + pSk0[3] + pSk1[3]) / 3.0f + 0.06f,
                                )
                            }
                        }
                    }

                    // 3-segment tangent-flared roots sampling terrain height at EVERY ridge & flank station
                    for (rIdx in 0 until rootCount) {
                        val baseAng = rIdx * (2.0f * Math.PI.toFloat() / rootCount.toFloat()) +
                            0.18f * sin((rIdx * 11 + te.entityIndex).toFloat())
                        val ca = cos(baseAng)
                        val sa = sin(baseAng)
                        val latX = -sa
                        val latZ = ca
                        val reachM = (trunkOuterR * (2.35f + 1.35f * ageRootScale) * (0.85f + 0.25f * ((rIdx + te.entityIndex) % 3))).coerceIn(0.36f, 1.95f)
                        val collarH = (trunkOuterR * (0.98f + 0.34f * ageRootScale)).coerceIn(0.14f, 0.72f)
                        val rootW0 = trunkOuterR * 0.88f
                        val rootW1 = trunkOuterR * 0.48f
                        val rootW2 = trunkOuterR * 0.24f

                        val s1X = bx + ca * (reachM * 0.34f) + latX * (0.04f * sin((rIdx * 3).toFloat()))
                        val s1Z = bz + sa * (reachM * 0.34f) + latZ * (0.04f * sin((rIdx * 3).toFloat()))
                        val s1Gy = terrainHeightFn?.invoke(s1X, s1Z) ?: by
                        val s2X = bx + ca * (reachM * 0.68f) + latX * (0.07f * sin((rIdx * 5).toFloat()))
                        val s2Z = bz + sa * (reachM * 0.68f) + latZ * (0.07f * sin((rIdx * 5).toFloat()))
                        val s2Gy = terrainHeightFn?.invoke(s2X, s2Z) ?: by
                        val tX = bx + ca * reachM
                        val tZ = bz + sa * reachM
                        val tGy = terrainHeightFn?.invoke(tX, tZ) ?: by

                        val rootShade = (0.56f + 0.46f * (ca * solar.sunDirX + sa * solar.sunDirZ + 0.45f * sunUp).coerceIn(0f, 1.1f))
                        val litRoot = GrovePiTessellationMath.scaleColorRgb(barkCol, rootShade * 1.06f, 255)
                        val darkRoot = GrovePiTessellationMath.scaleColorRgb(barkCol, rootShade * 0.72f, 255)

                        val cX0 = bx + ca * (trunkOuterR * 0.68f)
                        val cZ0 = bz + sa * (trunkOuterR * 0.68f)
                        val cGy0 = terrainHeightFn?.invoke(cX0, cZ0) ?: by
                        projectFn(cX0, cGy0 + collarH, cZ0, pR0)
                        projectFn(s1X, s1Gy + collarH * 0.44f, s1Z, pSh0)
                        projectFn(s2X, s2Gy + rootW2 * 0.92f, s2Z, pR1)
                        projectFn(tX, tGy - 0.030f, tZ, pR2)

                        for (side in intArrayOf(-1, 1)) {
                            val fCol = if (side > 0) litRoot else darkRoot
                            val f0X = cX0 + latX * (side * rootW0 * 0.5f)
                            val f0Z = cZ0 + latZ * (side * rootW0 * 0.5f)
                            val f0Gy = terrainHeightFn?.invoke(f0X, f0Z) ?: by
                            val f1X = s1X + latX * (side * rootW1 * 0.5f)
                            val f1Z = s1Z + latZ * (side * rootW1 * 0.5f)
                            val f1Gy = terrainHeightFn?.invoke(f1X, f1Z) ?: by
                            val f2X = s2X + latX * (side * rootW2 * 0.5f)
                            val f2Z = s2Z + latZ * (side * rootW2 * 0.5f)
                            val f2Gy = terrainHeightFn?.invoke(f2X, f2Z) ?: by
                            projectFn(f0X, f0Gy + 0.01f, f0Z, pSk0)
                            projectFn(f1X, f1Gy + 0.008f, f1Z, pShL)
                            projectFn(f2X, f2Gy + 0.006f, f2Z, pSk1)

                            if (pR0[3] > 0.12f && pSh0[3] > 0.12f && pSk0[3] > 0.12f && pShL[3] > 0.12f) {
                                val dAvg1 = 0.25f * (pR0[3] + pSh0[3] + pSk0[3] + pShL[3])
                                GrovePiTessellationMath.pushDepthSortedTriangle(pR0[0], pR0[1], litRoot, pSk0[0], pSk0[1], fCol, pShL[0], pShL[1], fCol, dAvg1)
                                GrovePiTessellationMath.pushDepthSortedTriangle(pR0[0], pR0[1], litRoot, pShL[0], pShL[1], fCol, pSh0[0], pSh0[1], litRoot, dAvg1)
                            }
                            if (pSh0[3] > 0.12f && pR1[3] > 0.12f && pShL[3] > 0.12f && pSk1[3] > 0.12f) {
                                val dAvg2 = 0.25f * (pSh0[3] + pR1[3] + pShL[3] + pSk1[3])
                                GrovePiTessellationMath.pushDepthSortedTriangle(pSh0[0], pSh0[1], litRoot, pShL[0], pShL[1], fCol, pSk1[0], pSk1[1], fCol, dAvg2)
                                GrovePiTessellationMath.pushDepthSortedTriangle(pSh0[0], pSh0[1], litRoot, pSk1[0], pSk1[1], fCol, pR1[0], pR1[1], litRoot, dAvg2)
                            }
                            if (pR1[3] > 0.12f && pSk1[3] > 0.12f && pR2[3] > 0.12f) {
                                GrovePiTessellationMath.pushDepthSortedTriangle(
                                    pR1[0], pR1[1], litRoot,
                                    pSk1[0], pSk1[1], if (side > 0) litRoot else humusBoundCol,
                                    pR2[0], pR2[1], humusBoundCol,
                                    (pR1[3] + pSk1[3] + pR2[3]) / 3.0f,
                                )
                            }
                        }
                    }
                    GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
                }
            }
        }

        // Columnar Giant Saguaro cacti display ribbed green arms without leafy maple/pine boughs!
        if (te.genome.speciesId == "carnegiea_saguaro") {
            fillPaint.shader = null
            return
        }

        // Pass 1.5: Software 3D Blinn-Phong Tessellated Foliage Crown Lobes (sparse flat canopy accents — zero egg spheres!)
        if (!(te.genome.isDeciduous && season == GroveSeason.WINTER_DORMANCY) &&
            te.genome.speciesId != "carnegiea_saguaro"
        ) {
            val isAutumnCrown = (te.genome.isDeciduous && season == GroveSeason.AUTUMN_ABSCISSION)
            val baseLeafCol = if (isAutumnCrown) te.genome.foliageAutumnArgb else te.genome.foliageSummerArgb
            val topLeafCol = GrovePiTessellationMath.scaleColorRgb(baseLeafCol, if (solar.sunAboveHorizon) 0.94f else 0.56f, 92)
            val botLeafCol = GrovePiTessellationMath.scaleColorRgb(baseLeafCol, if (solar.sunAboveHorizon) 0.62f else 0.36f, 74)
            var pushedCrown = false
            GrovePiTessellationMath.beginTriangleBatch()
            for (sIdx in segs.indices) {
                val seg = segs[sIdx]
                if (seg.depth < 4 || seg.leafClusterRadius <= 0.02f) continue
                if (((sIdx * 7 + te.entityIndex) % 4) != 0) continue
                projectFn(seg.x1, seg.y1, seg.z1, p1)
                if (p1[3] <= 0.25f) continue
                val cR = seg.leafClusterRadius.coerceIn(0.10f, 0.42f)
                val litTop = StewardLanternLighting.illuminateArgb(topLeafCol, seg.x1, seg.y1 + cR * 0.2f, seg.z1, solar.sunAboveHorizon)
                val litBot = StewardLanternLighting.illuminateArgb(botLeafCol, seg.x1, seg.y1 - cR * 0.1f, seg.z1, solar.sunAboveHorizon)
                pushedCrown = true
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    cx = seg.x1 + te.currentPhysicalState.swayOffsetX * (0.12f * seg.depth),
                    cy = seg.y1,
                    cz = seg.z1,
                    rx = cR * 0.54f,
                    ry = cR * 0.18f,
                    rz = cR * 0.54f,
                    latRings = 2,
                    lonSegs = 6,
                    baseTopArgb = litTop,
                    baseBotArgb = litBot,
                    fullSphere = false,
                ) { wx, wy, wz, out ->
                    projectFn(wx, wy, wz, out)
                    out[3] > 0.12f
                }
            }
            if (pushedCrown) {
                GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
            }
        }

        // Pass 2: Airy Species-Aware Branch -> Sub-Branch -> Needle/Leaf Architecture across ALL 23 Tree Species
        val lodLvl = te.currentPhysicalState.activeLodDepth
        val morphKind = te.genome.leafMorphology
        val isNeedleOrScaleCrown = (
            morphKind == SpeciesLeafMorphology.SPIRAL_SINGLE_NEEDLES ||
                morphKind == SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES ||
                morphKind == SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS
            )
        val isPineOrConifer = isNeedleOrScaleCrown
        val ageFullness01 = ((te.maturityScale - 0.48f) / 0.72f).coerceIn(0.0f, 1.0f)
        val treeBirdBend = MushroomFootfallAndBirdPerchSystem.branchBendMetersForTree(te.entityIndex)

        for (sIdx in segs.indices) {
            val seg = segs[sIdx]
            val isFoliageBearingBranch = if (isPineOrConifer) {
                seg.leafClusterRadius > 0.02f || seg.depth >= 2 || (seg.depth == 1 && sIdx >= segs.size / 2)
            } else {
                (seg.depth >= 1 && seg.leafClusterRadius > 0.02f) || seg.depth >= 2
            }
            if (!isFoliageBearingBranch) continue
            if (te.genome.isDeciduous && season == GroveSeason.WINTER_DORMANCY) {
                // Even in winter dormancy, render fine bare deciduous sub-branchlet twigs + dormant winter leaf buds!
                if (seg.depth >= 2) {
                    projectFn(seg.x0, seg.y0 + treeBirdBend * 0.55f, seg.z0, p0)
                    projectFn(seg.x1, seg.y1 + treeBirdBend, seg.z1, p1)
                    if (p0[3] > 0f && p1[3] > 0f) {
                        val bdx = p1[0] - p0[0]; val bdy = p1[1] - p0[1]
                        val bLen = hypot(bdx, bdy)
                        if (bLen >= 3f * d) {
                            val bnx = -bdy / bLen; val bny = bdx / bLen
                            linePaint.color = 0xCC4E3B2C.toInt()
                            linePaint.strokeWidth = max(0.75f, 0.9f * d * p1[2].coerceIn(0.2f, 2.0f))
                            for (tw in 1..2) {
                                val tf = 0.42f + tw * 0.26f
                                val side = if (tw % 2 == 0) 1f else -1f
                                val ox = p0[0] + bdx * tf; val oy = p0[1] + bdy * tf
                                val ex = ox + bdx * 0.28f + bnx * side * bLen * 0.24f
                                val ey = oy + bdy * 0.28f + bny * side * bLen * 0.24f
                                canvas.drawLine(ox, oy, ex, ey, linePaint)
                                if (seg.budRadius > 0.008f) {
                                    fillPaint.shader = null
                                    fillPaint.color = 0xDD6D432E.toInt()
                                    val budPx = (seg.budRadius * 26f * d * p1[2].coerceIn(0.25f, 3.0f)).coerceIn(1.3f * d, 4.2f * d)
                                    canvas.drawCircle(ex, ey, budPx, fillPaint)
                                }
                            }
                        }
                    }
                }
                continue
            }

            val bY0 = if (seg.depth >= 2) treeBirdBend * 0.55f else 0f
            val bY1 = treeBirdBend * (0.65f + 0.35f * seg.depth.coerceAtMost(3))
            projectFn(seg.x0, seg.y0 + bY0, seg.z0, p0)
            projectFn(seg.x1, seg.y1 + bY1, seg.z1, p1)
            if (p1[3] <= 0f || p0[3] <= 0f) continue

            val scBranch = p1[2].coerceIn(0.06f, 20.0f)
            val brDx = p1[0] - p0[0]
            val brDy = p1[1] - p0[1]
            val brLenPx = hypot(brDx, brDy).coerceAtLeast(1.0f)
            val brUx = brDx / brLenPx
            val brUy = brDy / brLenPx
            val brNx = -brUy
            val brNy = brUx

            if (isPineOrConifer) {
                // PINE & CONIFER BRANCH + SUB-BRANCH NEEDLE ARCHITECTURE:
                // Sprout alternating woody sub-branches laterally off the branch axis AND grow radiating evergreen
                // pine needle fascicles directly along BOTH the parent branch and every sub-branch!
                val pineBase = StewardLanternLighting.illuminateArgb(te.genome.foliageSummerArgb, seg.x1, seg.y1, seg.z1, solar.sunAboveHorizon)
                val pR = Color.red(pineBase); val pG = Color.green(pineBase); val pB = Color.blue(pineBase)
                val isAutumnConifer = (te.genome.isDeciduous && season == GroveSeason.AUTUMN_ABSCISSION)
                val conBaseArgb = if (isAutumnConifer) te.genome.foliageAutumnArgb else te.genome.foliageSummerArgb
                val conLit = StewardLanternLighting.illuminateArgb(conBaseArgb, seg.x1, seg.y1, seg.z1, solar.sunAboveHorizon)
                val cRed = Color.red(conLit); val cGrn = Color.green(conLit); val cBlu = Color.blue(conLit)
                val darkNeedleCol = Color.argb(198, (cRed * 58) / 100, (cGrn * 64) / 100, (cBlu * 58) / 100)
                val midNeedleCol = Color.argb(210, cRed, cGrn, cBlu)
                val litNeedleCol = Color.argb(206, min(255, (cRed * 122) / 100 + 10), min(255, (cGrn * 120) / 100 + 12), min(255, (cBlu * 108) / 100 + 8))

                // 0) Age-Scaled Shingled Evergreen Conifer Bough Foliage Pads (`FOLIAGE_CONIFER_NEEDLES`) on outer boughs:
                //    Leaves central trunk & inner 32% branch collars visible while giving mature & old-growth Douglas-Fir,
                //    Western Redcedar, and Ponderosa Pine lush, layered evergreen bough volume proportional to tree age!
                if (seg.leafClusterRadius > 0.02f || seg.depth >= 2) {
                    val boughRadM = if (seg.leafClusterRadius > 0.02f) (seg.leafClusterRadius * 1.18f) else (0.23f * te.maturityScale)
                    val boughRadPx = (boughRadM * (0.78f + 0.48f * ageFullness01) * 32f * d * scBranch).coerceIn(3.4f * d, 108f * d)
                    val padCount = if (boughRadPx >= 5.5f * d && seg.depth <= 4) (if (ageFullness01 >= 0.55f) 3 else 2) else 1
                    val boughAngDeg = Math.toDegrees(atan2(brDy.toDouble(), brDx.toDouble())).toFloat() + 90f
                    for (pIdx in 0 until padCount) {
                        val tPad = if (padCount == 1) 0.88f else if (padCount == 2) (0.52f + 0.40f * pIdx) else (0.38f + 0.28f * pIdx)
                        val pxPad = p0[0] + brDx * tPad
                        val pyPad = p0[1] + brDy * tPad
                        val rPad = boughRadPx * (if (pIdx == 0 && padCount == 2) 0.76f else 0.92f)
                        AnatomicalFaunaRenderer.drawBotanicalFoliageBough(
                            canvas = canvas,
                            cx = pxPad,
                            cy = pyPad,
                            radiusPx = rPad,
                            seedAngleDeg = boughAngDeg + pIdx * 39f,
                            foliageChain = folChain,
                            mipLevel = if (cameraZoom >= 1.8f || scBranch >= 1.2f) 0 else texMip,
                            mipFiltering = mipEnabled,
                            lodLevel = if (ageFullness01 >= 0.72f) 2 else 1,
                            paint = fillPaint,
                        )
                    }
                }

                // Smoothly fade conifer needle fan strokes across mid->far band (zero discrete LOD pop!)
                if (lodBlend.midDetail01 <= 0.06f) {
                    continue
                }
                val isScaleSpray = (morphKind == SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS)
                val needleScaleM = (if (isScaleSpray) 0.095f else 0.112f) * (0.86f + 0.30f * ageFullness01)
                val needleLenPx = (needleScaleM * 32f * d * scBranch).coerceIn(2.2f * d, 15.5f * d)
                val subBranchCount = when {
                    scBranch < 0.36f -> 1
                    ageFullness01 >= 0.62f && seg.depth <= 4 -> 3
                    ageFullness01 >= 0.28f -> 2
                    else -> 1
                }
                linePaint.strokeCap = Paint.Cap.ROUND

                // 1) Outer-shoot needles along the distal 65% of foliage-bearing branchlets (inner trunk crotches stay clear!)
                if (seg.leafClusterRadius > 0.02f || ageFullness01 >= 0.50f) {
                    val mainNodes = (2 + (ageFullness01 * 2.1f).toInt()).coerceIn(2, 4)
                    for (nIdx in 1..mainNodes) {
                        val tNode = 0.34f + 0.62f * (nIdx.toFloat() / mainNodes.toFloat())
                        val nxP = p0[0] + brDx * tNode
                        val nyP = p0[1] + brDy * tNode
                        linePaint.strokeWidth = max(0.56f, (0.68f + 0.15f * ageFullness01) * d * scBranch.coerceAtMost(1.45f))
                        for (side in intArrayOf(-1, 1)) {
                            linePaint.color = if (side.toFloat() == sunScreenSide) litNeedleCol else darkNeedleCol
                            val droopY = if (isScaleSpray) (needleLenPx * 0.14f) else (-needleLenPx * 0.12f)
                            canvas.drawLine(
                                nxP,
                                nyP,
                                nxP + brUx * needleLenPx * 0.76f + brNx * side * needleLenPx * 0.60f,
                                nyP + brUy * needleLenPx * 0.76f + brNy * side * needleLenPx * 0.60f + droopY,
                                linePaint,
                            )
                        }
                    }
                }

                // 2) Age-scaled lateral conifer sub-branchlets + 2..3 needle fascicle fans!
                val numFascicles = if (ageFullness01 >= 0.52f) 3 else 2
                for (sb in 0 until subBranchCount) {
                    val tAttach = 0.34f + 0.58f * (sb.toFloat() / max(1, subBranchCount).toFloat())
                    val side = if (((sb + sIdx) and 1) == 0) 1f else -1f
                    val subRootX = p0[0] + brDx * tAttach
                    val subRootY = p0[1] + brDy * tAttach
                    val subLen = max(needleLenPx * 1.32f, brLenPx * (0.40f - 0.05f * sb))
                    val subTipX = subRootX + brUx * subLen * 0.68f + brNx * side * subLen * 0.66f
                    val subTipY = subRootY + brUy * subLen * 0.68f + brNy * side * subLen * 0.66f + (if (isScaleSpray) subLen * 0.10f else -subLen * 0.06f)

                    linePaint.color = 0xCC4D3627.toInt()
                    linePaint.strokeWidth = max(0.72f, 0.98f * d * scBranch.coerceAtMost(1.8f))
                    canvas.drawLine(subRootX, subRootY, subTipX, subTipY, linePaint)

                    val sDx = subTipX - subRootX
                    val sDy = subTipY - subRootY
                    val sLen = hypot(sDx, sDy).coerceAtLeast(1f)
                    val sUx = sDx / sLen; val sUy = sDy / sLen
                    val sNx = -sUy; val sNy = sUx
                    linePaint.strokeWidth = max(0.54f, (0.64f + 0.13f * ageFullness01) * d * scBranch.coerceAtMost(1.45f))
                    for (f in 1..numFascicles) {
                        val tf = 0.36f + 0.64f * (f.toFloat() / numFascicles.toFloat())
                        val fx = subRootX + sDx * tf
                        val fy = subRootY + sDy * tf
                        val nL = needleLenPx * (0.76f + 0.24f * tf)
                        linePaint.color = darkNeedleCol
                        canvas.drawLine(fx, fy, fx + sUx * nL * 0.78f - sNx * nL * 0.58f, fy + sUy * nL * 0.78f - sNy * nL * 0.58f, linePaint)
                        if (!isScaleSpray || f == numFascicles) {
                            linePaint.color = midNeedleCol
                            canvas.drawLine(fx, fy, fx + sUx * nL * 1.00f, fy + sUy * nL * 1.00f - nL * 0.11f, linePaint)
                        }
                        linePaint.color = litNeedleCol
                        canvas.drawLine(fx, fy, fx + sUx * nL * 0.78f + sNx * nL * 0.58f, fy + sUy * nL * 0.78f + sNy * nL * 0.58f, linePaint)
                    }
                }
                linePaint.strokeCap = Paint.Cap.BUTT
                continue
            } else {
                // MAPLE & DECIDUOUS 6-ORDER SUB-BRANCH -> FINE TWIGLET -> PETIOLE -> LEAF LOGIC:
                if (lodBlend.midDetail01 > 0.06f) {
                    if (seg.depth >= 2 && brLenPx >= 3.5f * d) {
                    linePaint.strokeCap = Paint.Cap.ROUND
                    val wetDark = (1.0f - 0.26f * GroveStormWindAndRainEngine.surfaceWetness01)
                    val twigAlpha = (218f * lodBlend.midDetail01).toInt().coerceIn(18, 218)
                    linePaint.color = GrovePiTessellationMath.scaleColorRgb(0xFF5A4332.toInt(), wetDark, twigAlpha)
                    val baseTwigW = max(0.75f, (1.35f - 0.16f * seg.depth.coerceAtMost(5)) * d * scBranch.coerceAtMost(1.9f))
                    for (tw in 0..2) {
                        val tAttach = 0.28f + tw * 0.30f
                        val side = if (((tw + sIdx) and 1) == 0) 1f else -1f
                        val rx = p0[0] + brDx * tAttach
                        val ry = p0[1] + brDy * tAttach
                        val twLen = max(4.2f * d, brLenPx * (0.40f - 0.04f * tw))
                        val tx = rx + brUx * twLen * 0.68f + brNx * side * twLen * 0.64f
                        val ty = ry + brUy * twLen * 0.68f + brNy * side * twLen * 0.64f
                        linePaint.strokeWidth = baseTwigW
                        canvas.drawLine(rx, ry, tx, ty, linePaint)
                        // Order-6 terminal Y-forked petiole spurs feeding outer leaf clusters!
                        if (seg.depth >= 2 && twLen >= 4.5f * d) {
                            linePaint.strokeWidth = max(0.65f, baseTwigW * 0.66f)
                            val fLen = twLen * 0.52f
                            canvas.drawLine(tx, ty, tx + brUx * fLen * 0.85f + brNx * side * fLen * 0.42f, ty + brUy * fLen * 0.85f + brNy * side * fLen * 0.42f, linePaint)
                            canvas.drawLine(tx, ty, tx + brUx * fLen * 0.66f - brNx * side * fLen * 0.48f, ty + brUy * fLen * 0.66f - brNy * side * fLen * 0.48f, linePaint)
                        }
                    }
                    linePaint.strokeCap = Paint.Cap.BUTT
                    }
                }
                if (distLod == GroveDistanceLodTier.FAR_SIMPLIFIED && seg.depth > 3) continue
                if (distLod == GroveDistanceLodTier.HORIZON_SILHOUETTE && seg.depth > 2) continue
                if (seg.depth < min(3, lodLvl) && lodLvl > 1) continue
                // Keep interior woody scaffold limbs bare across ALL broadleaf & bamboo species (Maple, Red Alder, Garry Oak,
                // Water Tupelo, Patagonian Beech, Blue Palo Verde, Kapok, Banyan Fig & Bamboo) so forks and sky show through!
                if (seg.leafClusterRadius <= 0.02f && segs.size > 10) continue
            }

            val isMapleCrown = te.genome.speciesId.startsWith("acer_")
            val isFineLeavedBroadleaf = (
                te.genome.speciesId.contains("parkinsonia") ||
                    te.genome.speciesId.contains("nothofagus") ||
                    te.genome.speciesId.contains("phyllostachys") ||
                    te.genome.speciesId.contains("alnus")
                )
            val isAiryBroadleafCrown = isMapleCrown || !isNeedleOrScaleCrown
            val sc = p1[2].coerceIn(0.06f, 20.0f)
            val baseRadM = if (seg.leafClusterRadius > 0.02f) {
                seg.leafClusterRadius
            } else {
                0.15f * te.maturityScale
            }
            val radPx = (baseRadM * 30f * d * sc).coerceIn(2.2f * d, if (isAiryBroadleafCrown) 68f * d else 108f * d)

            val shootAngleDeg = if (p0[3] > 0f && (abs(p1[0] - p0[0]) + abs(p1[1] - p0[1])) > 1.5f) {
                Math.toDegrees(atan2((p1[1] - p0[1]).toDouble(), (p1[0] - p0[0]).toDouble())).toFloat() + 90f
            } else {
                ((te.entityIndex * 47 + sIdx * 73) % 360).toFloat()
            } + te.currentPhysicalState.swayOffsetX * 28f

            // Naturally dispersed smaller dappled leaf sprays offset radially across outer twiglets
            val subCount = if (((sIdx * 13 + te.entityIndex * 5) % 5) == 4) 0 else if (ageFullness01 >= 0.52f && radPx >= 9f * d) 2 else 1
            for (subIdx in 0 until subCount) {
                val phi = (sIdx * 137.508f + subIdx * 112.0f + te.entityIndex * 41f) * (PI.toFloat() / 180f)
                val radialDispPx = radPx * (0.28f + 0.34f * subIdx)
                val cxSub = (if (p0[3] > 0f) (p0[0] + (p1[0] - p0[0]) * (0.88f - subIdx * 0.24f)) else p1[0]) + cos(phi) * radialDispPx
                val cySub = (if (p0[3] > 0f) (p0[1] + (p1[1] - p0[1]) * (0.88f - subIdx * 0.24f)) else p1[1]) + sin(phi) * radialDispPx * 0.65f
                val subRadPx = radPx * (if (isFineLeavedBroadleaf) 0.42f else 0.46f) * (0.82f + 0.28f * ageFullness01)
                AnatomicalFaunaRenderer.drawBotanicalFoliageBough(
                    canvas = canvas,
                    cx = cxSub,
                    cy = cySub,
                    radiusPx = subRadPx,
                    seedAngleDeg = shootAngleDeg + subIdx * 74f,
                    foliageChain = folChain,
                    mipLevel = if (cameraZoom >= 1.8f || sc >= 1.2f) 0 else texMip,
                    mipFiltering = mipEnabled,
                    lodLevel = 1,
                    paint = fillPaint,
                )
            }

            val morph = te.genome.leafMorphology
            val effBladeM = when (morph) {
                SpeciesLeafMorphology.SPIRAL_SINGLE_NEEDLES -> 0.080f
                SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES -> 0.088f
                else -> morph.trueBladeLengthM * (if (isFineLeavedBroadleaf) 0.78f else 0.84f) * (0.90f + 0.18f * ageFullness01)
            }
            val trueLeafPx = (effBladeM * 32f * d * sc).coerceAtMost(19.0f * d)
            val allowLeafVenation = (lodBlend.nearHero01 > 0.10f) || (lodBlend.midDetail01 > 0.25f && cameraZoom >= 1.65f)
            if (allowLeafVenation && trueLeafPx >= 4.2f * d && (sc * cameraZoom) >= 0.75f) {
                val ageBonusLeaves = (ageFullness01 * 2.2f).toInt()
                val leafCount = if (isFineLeavedBroadleaf) {
                    (1 + ageBonusLeaves).coerceIn(1, 3)
                } else {
                    ((if (trueLeafPx >= 13f * d) 2 else 1) + ageBonusLeaves).coerceIn(2, 5)
                }
                val isAutumn = (te.genome.isDeciduous && season == GroveSeason.AUTUMN_ABSCISSION)
                val leafArgb = if (isAutumn) te.genome.foliageAutumnArgb else te.genome.foliageSummerArgb
                for (k in 0 until leafCount) {
                    val psiRad = k * BotanicalFractalConstants.GOLDEN_ANGLE_RAD + sIdx * 0.618f
                    val eulerRadial = 1.0f - BotanicalFractalConstants.EULER_NUMBER_E.pow(-(k + 1) * 0.42f)
                    val pitch3DCos = cos(BotanicalFractalConstants.GOLDEN_3D_PITCH_RAD * ((k % 3) - 1))
                    val lx = p1[0] + cos(psiRad) * radPx * 0.56f * eulerRadial
                    val ly = p1[1] + sin(psiRad) * radPx * 0.44f * eulerRadial * pitch3DCos
                    // Visible woody sub-twig & petiole stem connecting branch tip p1 directly to each leaf blade!
                    linePaint.color = 0xAA5D4432.toInt()
                    linePaint.strokeWidth = max(0.65f, 0.75f * d)
                    canvas.drawLine(p1[0], p1[1], lx, ly, linePaint)
                    val litLeafArgb = StewardLanternLighting.illuminateArgb(leafArgb, seg.x1, seg.y1, seg.z1, solar.sunAboveHorizon)
                    drawIndividualSpeciesLeafWithFractalVeins(
                        canvas = canvas,
                        cx = lx,
                        cy = ly,
                        sizePx = trueLeafPx,
                        angleRad = psiRad,
                        morphology = morph,
                        leafArgb = litLeafArgb,
                        zoomDetail = sc * cameraZoom,
                        d = d,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
            }
        }
        fillPaint.shader = null
    }

    private fun drawIndividualSpeciesLeafWithFractalVeins(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        sizePx: Float,
        angleRad: Float,
        morphology: SpeciesLeafMorphology,
        leafArgb: Int,
        zoomDetail: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val ca = cos(angleRad)
        val sa = sin(angleRad)
        val nx = -sa
        val ny = ca

        fillPaint.shader = null
        val baseRgb = leafArgb and 0x00FFFFFF
        val baseR = (leafArgb shr 16) and 0xFF
        val baseG = (leafArgb shr 8) and 0xFF
        val baseB = leafArgb and 0xFF
        val darkBorderArgb = Color.argb(235, (baseR * 64) / 100, (baseG * 64) / 100, (baseB * 60) / 100)

        when (morphology) {
            SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES -> {
                val sheathLen = max(1.4f, sizePx * 0.10f)
                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = 0xEE5D4037.toInt()
                linePaint.strokeWidth = max(1.4f, sizePx * 0.085f)
                val bx = cx + ca * sheathLen
                val by = cy + sa * sheathLen
                canvas.drawLine(cx, cy, bx, by, linePaint)

                for (nIdx in -1..1) {
                    val spread = nIdx * 0.21f
                    val na = angleRad + spread
                    val cna = cos(na)
                    val sna = sin(na)
                    val droop = (0.10f + 0.04f * abs(nIdx.toFloat())) * sizePx
                    val ctrlX = bx + cna * sizePx * 0.54f - sna * (nIdx * droop * 0.55f)
                    val ctrlY = by + sna * sizePx * 0.54f + droop * 0.65f
                    val tx = bx + cna * sizePx
                    val ty = by + sna * sizePx + droop
                    leafPath.reset()
                    leafPath.moveTo(bx, by)
                    leafPath.quadTo(ctrlX, ctrlY, tx, ty)
                    linePaint.style = Paint.Style.STROKE
                    linePaint.color = baseRgb or (242 shl 24)
                    linePaint.strokeWidth = max(0.68f, sizePx * 0.028f)
                    canvas.drawPath(leafPath, linePaint)
                    if (sizePx >= 11f * d) {
                        linePaint.color = 0xCCA5D6A7.toInt()
                        linePaint.strokeWidth = max(0.45f, sizePx * 0.013f)
                        canvas.drawPath(leafPath, linePaint)
                    }
                }
                linePaint.strokeCap = Paint.Cap.BUTT
            }
            SpeciesLeafMorphology.SPIRAL_SINGLE_NEEDLES -> {
                val shootLen = sizePx
                val needlePx = (shootLen * (0.032f / 0.15f)).coerceAtLeast(1.8f)
                val tipX = cx + ca * shootLen
                val tipY = cy + sa * shootLen
                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = 0xEE5D4037.toInt()
                linePaint.strokeWidth = max(0.85f, shootLen * 0.036f)
                canvas.drawLine(cx, cy, tipX, tipY, linePaint)

                val pairs = if (shootLen >= 14f * d) 8 else 5
                linePaint.strokeWidth = max(0.58f, needlePx * 0.13f)
                for (p in 1..pairs) {
                    val tf = p.toFloat() / (pairs + 1).toFloat()
                    val ax = cx + ca * shootLen * tf
                    val ay = cy + sa * shootLen * tf
                    for (side in intArrayOf(-1, 1)) {
                        val na = angleRad + side * 0.92f
                        linePaint.color = baseRgb or (238 shl 24)
                        canvas.drawLine(ax, ay, ax + cos(na) * needlePx, ay + sin(na) * needlePx, linePaint)
                    }
                }
                linePaint.strokeCap = Paint.Cap.BUTT
            }
            SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS -> {
                val tipX = cx + ca * sizePx
                val tipY = cy + sa * sizePx
                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = baseRgb or (242 shl 24)
                linePaint.strokeWidth = max(0.75f, sizePx * 0.044f)
                canvas.drawLine(cx, cy, tipX, tipY, linePaint)
                val pinnae = 4
                for (p in 1..pinnae) {
                    val tf = p.toFloat() / (pinnae + 0.8f)
                    val px = cx + ca * sizePx * tf
                    val py = cy + sa * sizePx * tf
                    val pinLen = sizePx * 0.36f * (1.12f - 0.72f * tf)
                    for (side in intArrayOf(-1, 1)) {
                        val pa = angleRad + side * 0.68f
                        linePaint.strokeWidth = max(0.65f, sizePx * 0.034f)
                        canvas.drawLine(px, py, px + cos(pa) * pinLen, py + sin(pa) * pinLen, linePaint)
                    }
                }
                linePaint.strokeCap = Paint.Cap.BUTT
            }
            SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
            SpeciesLeafMorphology.CIRCULAR_NINE_LOBE -> {
                val isBigleaf = (morphology == SpeciesLeafMorphology.PALMATE_FIVE_LOBE)
                val lobeCount = if (isBigleaf) 5 else 7
                val petiolePx = sizePx * (morphology.petioleLengthM / morphology.trueBladeLengthM)
                val baseX = cx + ca * petiolePx
                val baseY = cy + sa * petiolePx

                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = Color.argb(232, (baseR * 78) / 100, (baseG * 62) / 100, 44)
                linePaint.strokeWidth = max(0.85f, sizePx * 0.038f)
                canvas.drawLine(cx, cy, baseX, baseY, linePaint)

                val spanRad = if (isBigleaf) 2.24f else 2.58f
                val halfLobeStep = spanRad / (2.0f * (lobeCount - 1).toFloat())
                leafPath.reset()
                val notchBackX = baseX - ca * (sizePx * 0.06f)
                val notchBackY = baseY - sa * (sizePx * 0.06f)
                leafPath.moveTo(notchBackX, notchBackY)

                for (L in 0 until lobeCount) {
                    val frac = (L.toFloat() / (lobeCount - 1).toFloat()) - 0.5f
                    val lobeAng = angleRad + frac * spanRad
                    val lobeLen = sizePx * (1.02f - (if (isBigleaf) 0.34f else 0.22f) * abs(frac))
                    val cL = cos(lobeAng)
                    val sL = sin(lobeAng)
                    val nLx = -sL
                    val nLy = cL
                    val lobeHalfW = lobeLen * (if (isBigleaf) 0.145f else 0.108f)

                    val tipX = baseX + cL * lobeLen
                    val tipY = baseY + sL * lobeLen

                    val shInX = baseX + cL * (lobeLen * 0.56f) - nLx * lobeHalfW
                    val shInY = baseY + sL * (lobeLen * 0.56f) - nLy * lobeHalfW
                    leafPath.quadTo(shInX, shInY, tipX, tipY)

                    val shOutX = baseX + cL * (lobeLen * 0.56f) + nLx * lobeHalfW
                    val shOutY = baseY + sL * (lobeLen * 0.56f) + nLy * lobeHalfW
                    if (L < lobeCount - 1) {
                        val sinusAng = lobeAng + halfLobeStep
                        val sinusDepth = lobeLen * (if (isBigleaf) 0.36f else 0.44f)
                        val sinMidX = baseX + cos(sinusAng) * sinusDepth
                        val sinMidY = baseY + sin(sinusAng) * sinusDepth
                        val sinExitAng = sinusAng + halfLobeStep * 0.32f
                        val sinExitX = baseX + cos(sinExitAng) * (sinusDepth * 1.08f)
                        val sinExitY = baseY + sin(sinExitAng) * (sinusDepth * 1.08f)
                        leafPath.quadTo(shOutX, shOutY, sinMidX, sinMidY)
                        leafPath.quadTo(
                            baseX + cos(sinusAng) * (sinusDepth * 0.88f),
                            baseY + sin(sinusAng) * (sinusDepth * 0.88f),
                            sinExitX,
                            sinExitY,
                        )
                    } else {
                        leafPath.quadTo(shOutX, shOutY, notchBackX, notchBackY)
                    }
                }
                leafPath.close()

                fillPaint.color = baseRgb or (236 shl 24)
                canvas.drawPath(leafPath, fillPaint)
                linePaint.color = darkBorderArgb
                linePaint.strokeWidth = max(0.65f, sizePx * 0.024f)
                canvas.drawPath(leafPath, linePaint)

                val rPetiolePx = max(0.85f, sizePx * 0.068f)
                val veinCol = Color.argb(215, min(255, baseR + 58), min(255, baseG + 48), min(255, baseB + 32))
                val maxVeinDepth = if (sizePx >= 16f * d) 3 else 2
                for (L in 0 until lobeCount) {
                    val frac = (L.toFloat() / (lobeCount - 1).toFloat()) - 0.5f
                    val lobeAng = angleRad + frac * spanRad
                    val lobeLen = sizePx * (0.94f - (if (isBigleaf) 0.32f else 0.20f) * abs(frac))
                    val rPrimary = BotanicalFractalConstants.murrayChildVeinRadius(rPetiolePx, 1.0f / lobeCount.toFloat())
                    drawRecursiveFractalVeinBranch(
                        canvas, baseX, baseY, lobeAng, lobeLen * 0.52f, rPrimary,
                        curDepth = 1, maxDepth = maxVeinDepth, veinColor = veinCol, linePaint = linePaint,
                    )
                }
                linePaint.strokeCap = Paint.Cap.BUTT
            }
            SpeciesLeafMorphology.SERRATED_ELLIPTIC -> {
                val petPx = sizePx * (morphology.petioleLengthM / morphology.trueBladeLengthM)
                val bx = cx + ca * petPx
                val by = cy + sa * petPx
                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = 0xEE5D4037.toInt()
                linePaint.strokeWidth = max(0.8f, sizePx * 0.04f)
                canvas.drawLine(cx, cy, bx, by, linePaint)

                val tipX = bx + ca * sizePx
                val tipY = by + sa * sizePx
                val halfW = sizePx * 0.20f
                val teeth = 5
                leafPath.reset()
                leafPath.moveTo(bx, by)
                for (t in 1..teeth) {
                    val u = t.toFloat() / (teeth + 1).toFloat()
                    val env = sin(u * PI.toFloat())
                    val px = bx + ca * sizePx * u + nx * halfW * env * 1.08f
                    val py = by + sa * sizePx * u + ny * halfW * env * 1.08f
                    val vx = bx + ca * sizePx * (u + 0.05f) + nx * halfW * env * 0.94f
                    val vy = by + sa * sizePx * (u + 0.05f) + ny * halfW * env * 0.94f
                    leafPath.quadTo(px, py, vx, vy)
                }
                leafPath.lineTo(tipX, tipY)
                for (t in teeth downTo 1) {
                    val u = t.toFloat() / (teeth + 1).toFloat()
                    val env = sin(u * PI.toFloat())
                    val px = bx + ca * sizePx * u - nx * halfW * env * 1.08f
                    val py = by + sa * sizePx * u - ny * halfW * env * 1.08f
                    val vx = bx + ca * sizePx * (u - 0.05f) - nx * halfW * env * 0.94f
                    val vy = by + sa * sizePx * (u - 0.05f) - ny * halfW * env * 0.94f
                    leafPath.quadTo(px, py, vx, vy)
                }
                leafPath.close()

                fillPaint.color = baseRgb or (236 shl 24)
                canvas.drawPath(leafPath, fillPaint)
                linePaint.color = darkBorderArgb
                linePaint.strokeWidth = max(0.65f, sizePx * 0.024f)
                canvas.drawPath(leafPath, linePaint)

                val rMidrib = max(0.85f, sizePx * 0.068f)
                val veinCol = Color.argb(215, 232, 244, 182)
                drawRecursiveFractalVeinBranch(
                    canvas, bx, by, angleRad, sizePx * 0.54f, rMidrib,
                    curDepth = 1, maxDepth = if (sizePx >= 15f * d) 3 else 2, veinColor = veinCol, linePaint = linePaint,
                )
                linePaint.strokeCap = Paint.Cap.BUTT
            }
        }
    }

    /**
     * Recursively draws vascular leaf veins obeying Murray's cube law:
     *   r_main = r_0 * 0.72^(1/3),  r_lat = r_0 * 0.28^(1/3)  =>  r_main^3 + r_lat^3 == r_0^3!
     */
    private fun drawRecursiveFractalVeinBranch(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        angRad: Float,
        segLenPx: Float,
        radiusPx: Float,
        curDepth: Int,
        maxDepth: Int,
        veinColor: Int,
        linePaint: Paint,
    ) {
        if (segLenPx < 1.2f) return
        val x1 = x0 + cos(angRad) * segLenPx
        val y1 = y0 + sin(angRad) * segLenPx
        linePaint.color = veinColor
        linePaint.strokeWidth = radiusPx.coerceAtLeast(0.55f)
        canvas.drawLine(x0, y0, x1, y1, linePaint)

        if (curDepth >= maxDepth) return
        val rMain = BotanicalFractalConstants.murrayChildVeinRadius(radiusPx, 0.68f)
        val rSide = BotanicalFractalConstants.murrayChildVeinRadius(radiusPx, 0.32f)
        // Continuation midrib + alternating left/right secondary/tertiary pinnate veinlets!
        drawRecursiveFractalVeinBranch(canvas, x1, y1, angRad, segLenPx * 0.74f, rMain, curDepth + 1, maxDepth, veinColor, linePaint)
        drawRecursiveFractalVeinBranch(canvas, x1, y1, angRad + 0.62f, segLenPx * 0.56f, rSide, curDepth + 1, maxDepth, veinColor, linePaint)
        drawRecursiveFractalVeinBranch(canvas, x1, y1, angRad - 0.62f, segLenPx * 0.56f, rSide, curDepth + 1, maxDepth, veinColor, linePaint)
    }

    /**
     * Renders a continuous, organically shaded anatomical body contour connecting pelvis -> lumbar -> ribcage -> neck -> head
     * (plus cambered feathered wing airfoil web on flapping Raven & Great Blue Heron, upright dark-tipped ears + white cotton
     * puff tail on the hopping Meadow Bunny, sleek brisket & brush on the trotting/running Fox, and deep chest/haunch on walking Deer!).
     */
    fun drawContinuousAnatomicalFaunaBody(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        sx0: FloatArray,
        sy0: FloatArray,
        sx1: FloatArray,
        sy1: FloatArray,
        scArr: FloatArray,
        visArr: BooleanArray,
        coatChain: MipTextureChain?,
        texMip: Int,
        mipEnabled: Boolean,
        envAlpha: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        projectFn: ((Float, Float, Float, FloatArray) -> Unit)? = null,
        camViewDirX: Float = 0.0f,
        camViewDirY: Float = -0.35f,
        camViewDirZ: Float = -0.93f,
        sunDirX: Float = 0.25f,
        sunDirY: Float = 0.65f,
        sunDirZ: Float = 0.72f,
    ) {
        if (projectFn != null) {
            AnimalSkinExtrusionMesh.drawAnimalCircularSkinMesh(
                canvas = canvas,
                ag = ag,
                coatChain = coatChain,
                texMip = texMip,
                mipEnabled = mipEnabled,
                camViewDirX = camViewDirX,
                camViewDirY = camViewDirY,
                camViewDirZ = camViewDirZ,
                sunDirX = sunDirX,
                sunDirY = sunDirY,
                sunDirZ = sunDirZ,
                envAlpha = envAlpha,
                d = d,
                projectFn = projectFn,
                sx0 = sx0,
                sy0 = sy0,
                sx1 = sx1,
                sy1 = sy1,
                scArr = scArr,
                visArr = visArr,
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
            return
        }
        val spId = ag.species.speciesId
        val primaryRgb = ag.species.primaryCoatArgb and 0x00FFFFFF
        val accentRgb = ag.species.accentCoatArgb and 0x00FFFFFF

        if (spId.contains("corvus") || spId.contains("ardea")) {
            // AVIAN CONTINUOUS STREAMLINED BODY + ARTICULATED WING-FLAP PATAGIUM / AIRFOIL CAMBER WEB!
            if (!visArr[0] || !visArr[1] || !visArr[2]) return
            val sc = scArr[0]
            val isHeronAv = spId.contains("ardea")
            val bodyR = (if (isHeronAv) 0.115f else 0.072f) * 32f * d * sc
            val kx = 0.5f * (sx0[0] + sx1[0])
            val ky = 0.5f * (sy0[0] + sy1[0])
            val tx = sx1[1]
            val ty = sy1[1]
            val hx = if (isHeronAv && ag.bones.size > 3 && visArr[3]) sx0[3] else sx1[2]
            val hy = if (isHeronAv && ag.bones.size > 3 && visArr[3]) sy0[3] else sy1[2]

            bodyPath.reset()
            bodyPath.moveTo(tx, ty)
            bodyPath.quadTo(kx, ky - bodyR * 1.05f, hx, hy)
            bodyPath.quadTo(kx, ky + bodyR * 1.15f, tx, ty)
            bodyPath.close()

            if (coatChain != null && envAlpha >= 140 && bodyR >= 3.2f * d) {
                val avHash = GroveTextureVariance.hash2D(ag.animalId.hashCode(), ag.bones.size, 0x44D2)
                canvas.save()
                canvas.clipPath(bodyPath)
                GroveCurvedSurfaceTexturer.drawCurvedTubeSurface(
                    canvas = canvas,
                    bmp = coatChain.bitmapAtMip(texMip, mipEnabled),
                    x0 = tx, y0 = ty,
                    ctrlX = kx, ctrlY = ky,
                    x1 = hx, y1 = hy,
                    r0Px = bodyR * 0.45f,
                    rMidPx = bodyR * 1.15f,
                    r1Px = bodyR * 0.48f,
                    sunSide = -1.0f,
                    spatialHash = avHash,
                    envAlpha = envAlpha,
                    anisotropicRimGain = 0.28f, // Marschner iridescent feather barb rim sheen!
                    paint = fillPaint,
                )
                canvas.restore()
            } else if (coatChain != null && envAlpha >= 140) {
                val avHash = GroveTextureVariance.hash2D(ag.animalId.hashCode(), ag.bones.size, 0x44D2)
                val avAng = Math.toDegrees(atan2((hy - ty).toDouble(), (hx - tx).toDouble())).toFloat()
                fillPaint.color = Color.argb(envAlpha, 255, 255, 255)
                fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(avHash)
                fillPaint.shader = coatChain.configuredVariedShader(texMip, mipEnabled, 0.35f, 0.35f, kx, ky, avHash, false, avAng)
                canvas.drawPath(bodyPath, fillPaint)
                fillPaint.shader = null
                fillPaint.colorFilter = null
            } else {
                fillPaint.shader = null
                fillPaint.color = primaryRgb or (envAlpha shl 24)
                canvas.drawPath(bodyPath, fillPaint)
            }

            // Skip open wing airfoil web when bird is PERCHED or STANDING with wings neatly folded along flanks!
            val wingsFolded = (ag.avianFlightState == AvianFlightActivityState.PERCHED || ag.avianFlightState == AvianFlightActivityState.STANDING)
            val wingPairs = if (wingsFolded) emptyArray() else if (spId.contains("ardea")) arrayOf(intArrayOf(4, 5), intArrayOf(6, 7)) else arrayOf(intArrayOf(3, 4), intArrayOf(5, 6))
            for (wp in wingPairs) {
                val hId = wp[0]
                val pId = wp[1]
                if (hId >= ag.bones.size || pId >= ag.bones.size || !visArr[hId] || !visArr[pId]) continue
                val shX = sx0[hId]; val shY = sy0[hId]
                val wrX = sx1[hId]; val wrY = sy1[hId]
                val tipX = sx1[pId]; val tipY = sy1[pId]
                val chordPx = (if (spId.contains("ardea")) 0.24f else 0.19f) * 32f * d * scArr[hId]

                wingPath.reset()
                wingPath.moveTo(shX, shY)
                // Leading-edge propatagium curve -> wrist -> primary wingtip
                wingPath.lineTo(wrX, wrY)
                wingPath.lineTo(tipX, tipY)
                // Cambered trailing-edge remige airfoil sweeping back to rear flank
                wingPath.quadTo(wrX + (tx - kx) * 0.45f, wrY + chordPx * 0.78f, 0.55f * shX + 0.45f * tx, 0.55f * shY + 0.45f * ty)
                wingPath.close()

                fillPaint.color = primaryRgb or ((envAlpha * 0.94f).toInt() shl 24)
                canvas.drawPath(wingPath, fillPaint)
                linePaint.color = accentRgb or ((envAlpha * 0.75f).toInt() shl 24)
                linePaint.strokeWidth = 1.1f * d
                canvas.drawLine(shX, shY, wrX, wrY, linePaint)
                canvas.drawLine(wrX, wrY, tipX, tipY, linePaint)
            }
            return
        }

        // QUADRUPED MAMMALS (Walking Black-Tailed Deer, Trotting/Running Cascade Fox, Hopping Meadow Cottontail Bunny):
        // Connect axial bones 0 (Pelvis) -> 1 (Lumbar) -> 2 (Thoracic Ribcage) -> 3 (Cervical Neck) -> 4 (Skull/Muzzle)
        // in one continuous anatomical dorsal-to-ventral silhouette with brisket, belly tuck, haunch & shaded underbelly!
        if (ag.bones.size < 5 || !visArr[0] || !visArr[1] || !visArr[2] || !visArr[3] || !visArr[4]) return
        val isBunny = spId.contains("sylvilagus")
        val isFox = spId.contains("vulpes")
        val sc = scArr[2]

        val rumpX = sx0[0]; val rumpY = sy0[0]
        val loinX = sx1[0]; val loinY = sy1[0]
        val withersX = sx1[2]; val withersY = sy1[2]
        val neckTopX = sx1[3]; val neckTopY = sy1[3]
        val noseX = sx1[4]; val noseY = sy1[4]

        val matG = (0.36f + 0.64f * ag.maturityAge.pow(0.75f)).coerceIn(0.45f, 1.0f)
        val torsoRadiusM = when {
            isBunny -> 0.075f * matG
            isFox -> 0.095f * matG
            else -> 0.195f * matG
        }
        val torsoD = max(2.2f, torsoRadiusM * 32f * d * sc)
        val neckD = torsoD * (if (isBunny) 0.58f else 0.44f)

        bodyPath.reset()
        bodyPath.moveTo(rumpX, rumpY - torsoD * 0.42f)
        bodyPath.quadTo(loinX, loinY - torsoD * (if (isBunny) 0.95f else 0.62f), withersX, withersY - torsoD * 0.68f)
        bodyPath.lineTo(neckTopX, neckTopY - neckD * 0.55f)
        bodyPath.lineTo(noseX, noseY)
        bodyPath.lineTo(neckTopX, neckTopY + neckD * 0.60f)
        bodyPath.quadTo(withersX, withersY + torsoD * 0.88f, loinX, loinY + torsoD * 0.58f)
        bodyPath.quadTo(rumpX, rumpY + torsoD * 0.72f, rumpX, rumpY - torsoD * 0.42f)
        bodyPath.close()

        if (coatChain != null && envAlpha >= 140 && torsoD >= 3.4f * d) {
            // Curved 3D Mammalian Pelage Surface Warping along the arched spine (`drawBitmapMesh` + Kajiya-Kay dorsal fur sheen!)
            val mamHash = GroveTextureVariance.hash2D(ag.animalId.hashCode(), (ag.maturityAge * 100f).toInt(), 0x77B9)
            canvas.save()
            canvas.clipPath(bodyPath)
            GroveCurvedSurfaceTexturer.drawCurvedTubeSurface(
                canvas = canvas,
                bmp = coatChain.bitmapAtMip(texMip, mipEnabled),
                x0 = rumpX, y0 = rumpY,
                ctrlX = withersX, ctrlY = withersY,
                x1 = noseX, y1 = noseY,
                r0Px = torsoD * 0.92f,
                rMidPx = torsoD * 1.18f,
                r1Px = neckD * 0.72f,
                sunSide = -1.0f,
                spatialHash = mamHash,
                envAlpha = envAlpha,
                anisotropicRimGain = 0.24f,
                paint = fillPaint,
            )
            canvas.restore()
        } else if (coatChain != null && envAlpha >= 140) {
            val mamHash = GroveTextureVariance.hash2D(ag.animalId.hashCode(), (ag.maturityAge * 100f).toInt(), 0x77B9)
            val spineAng = Math.toDegrees(atan2((withersY - rumpY).toDouble(), (withersX - rumpX).toDouble())).toFloat()
            fillPaint.color = Color.argb(envAlpha, 255, 255, 255)
            fillPaint.colorFilter = GroveTextureVariance.organicTintFilter(mamHash)
            fillPaint.shader = coatChain.configuredVariedShader(texMip, mipEnabled, 0.36f, 0.36f, rumpX, rumpY, mamHash, false, spineAng)
            canvas.drawPath(bodyPath, fillPaint)
            fillPaint.shader = null
            fillPaint.colorFilter = null
        } else {
            fillPaint.shader = null
            fillPaint.color = primaryRgb or (envAlpha shl 24)
            canvas.drawPath(bodyPath, fillPaint)
        }

        // Classical Pale Cream Counter-Shaded Ventral Underbelly & Throat Highlight
        linePaint.color = accentRgb or ((envAlpha * 0.72f).toInt() shl 24)
        linePaint.strokeWidth = max(1.2f, torsoD * 0.24f)
        canvas.drawLine(withersX, withersY + torsoD * 0.68f, loinX, loinY + torsoD * 0.48f, linePaint)

        // Hopping Meadow Cottontail Bunny Signature Anatomical Features:
        // Tall dark-tipped lagomorph pinnae ears + fluffy snow-white cotton-ball tail!
        if (isBunny && envAlpha >= 120) {
            fillPaint.color = 0xFFFDFBF7.toInt()
            val dirSign = if (noseX >= rumpX) 1f else -1f
            val puffR = max(1.6f, 0.036f * 32f * d * sc)
            canvas.drawCircle(rumpX - dirSign * puffR * 0.95f, rumpY - puffR * 0.35f, puffR, fillPaint)

            val earLen = max(3.2f, 0.092f * 32f * d * sc)
            linePaint.strokeCap = Paint.Cap.ROUND
            for (eIdx in intArrayOf(-1, 1)) {
                val earTilt = (-0.25f + eIdx * 0.16f) * dirSign
                val ex = neckTopX + earTilt * earLen
                val ey = neckTopY - earLen
                linePaint.color = primaryRgb or (245 shl 24)
                linePaint.strokeWidth = 2.7f * d * sc
                canvas.drawLine(neckTopX, neckTopY - 1.2f * d * sc, ex, ey, linePaint)
                // Warm pink-buff inner concha + dark ear tip
                linePaint.color = 0xFFE8C4B8.toInt()
                linePaint.strokeWidth = 1.1f * d * sc
                canvas.drawLine(neckTopX, neckTopY - 1.5f * d * sc, (neckTopX + ex) * 0.5f, (neckTopY + ey) * 0.5f, linePaint)
                fillPaint.color = 0xFF2B211B.toInt()
                canvas.drawCircle(ex, ey, 1.2f * d * sc, fillPaint)
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        }
    }
}
