package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.grove.AnimalStructuralGraph
import com.senvia.workspace.grove.GroveCameraMode
import com.senvia.workspace.grove.GroveFieldRegistry
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.grove.*
import com.senvia.workspace.grove.GroveSceneDepthBuffer
import com.senvia.workspace.grove.GroveSoundSynthesizer
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.RelativeSpaceSkyCloudSystem
import com.senvia.workspace.grove.SanctuaryGroveSimulation
import com.senvia.workspace.grove.SolarTraversalTracker
import com.senvia.workspace.grove.StewardLanternLighting
import com.senvia.workspace.grove.StewardTraversalState
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Additive 3D CAD Design Primitives, Sweeps & Profiles that can start a new `.obj` file
 * or weld/append onto the current working Wavefront `.obj` assembly.
 */
enum class ObjDesignElementKind(val label: String) {
    BOX_PLINTH("Plinth / Box"),
    CYLINDER_COLUMN("Fluted Column"),
    SPHERE_DOME("Geodesic Dome"),
    TORUS_ARCH("Torus Ring"),
    CONE_SPIRE("Obelisk Spire"),
    LATHE_VESSEL("Lathe Lantern"),
    EXTRUDED_STAR("Extruded Star"),
}

/**
 * Non-destructive 3D Mesh Remodeling Deformers & Topological Operators.
 */
enum class ObjRemodelOperation(val label: String) {
    SCALE_WIDE_X("↔ Wide X"),
    SCALE_TALL_Y("↕ Tall Y"),
    SCALE_DEEP_Z("⤢ Deep Z"),
    TAPER_APEX("△ Taper"),
    TWIST_HELIX("🌀 Twist"),
    ARCH_BEND("⌒ Bend"),
    LAPLACIAN_SMOOTH("◠ Smooth"),
    SUBDIVIDE_REFINE("⊞ Subdivide"),
    NORMAL_INFLATE("⊕ Inflate"),
    MIRROR_SYMMETRY("⚯ Mirror ±X"),
    FACET_DECIMATE("◇ Decimate"),
}

/**
 * Interactive behavioral archetypes for newly created or imported 3D `.obj` objects placed inside Sanctuary Grove.
 */
enum class GroveInteractiveObjBehavior(val label: String, val badge: String) {
    LANTERN_BEACON("Lantern Shrine (Lightable 75W)", "🏮 Beacon"),
    HARMONIC_WIND_CHIME("Harmonic Wind Chime (Sways & Rings)", "🎐 Chime"),
    WIND_VANE_TURBINE("Wind Vane / Rotor (Spins in Wind)", "🧭 Rotor"),
    BIRD_PERCH_REST_STONE("Bird Perch & Steward Rest Plinth", "🪨 Perch"),
    INSCRIBED_LORE_OBELISK("Inscribed Lore & Telemetry Obelisk", "🗿 Obelisk"),
    RAIN_CATCHER_BASIN("Rain-Catcher Hydrological Basin", "💧 Basin");

    companion object {
        fun fromNameOrDefault(raw: String): GroveInteractiveObjBehavior =
            values().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LANTERN_BEACON
    }
}

/**
 * Catalog of Sanctuary Grove Fauna Species editable inside the 3D Wavefront `.obj` Remodeling Studio.
 */
enum class EditableGroveSpecies(
    val speciesKey: String,
    val label: String,
    val defaultTintArgb: Int,
    val objFileName: String,
) {
    SITKA_DEER("odocoileus", "Sitka Deer", 0xFF9C6B43.toInt(), "sitka_deer.obj"),
    CASCADE_FOX("vulpes", "Cascade Fox", 0xFFD2642A.toInt(), "cascade_fox.obj"),
    CAIRN_RAVEN("corvus", "Cairn Raven", 0xFF232933.toInt(), "cairn_raven.obj"),
    POND_HERON("ardea", "Blue Heron", 0xFF6A8396.toInt(), "blue_heron.obj"),
    MEADOW_BUNNY("sylvilagus", "Meadow Rabbit", 0xFF8F7762.toInt(), "meadow_bunny.obj"),
    POND_TURTLE("actinemys", "Pond Turtle", 0xFF4F5D3B.toInt(), "pond_turtle.obj"),
    GARTER_SNAKE("thamnophis", "Garter Snake", 0xFF3E6B48.toInt(), "garter_snake.obj"),
    GREEN_ANACONDA("eunectes", "Green Anaconda", 0xFF4A5D36.toInt(), "green_anaconda.obj"),
    PACIFIC_TREE_FROG("pseudacris", "Pacific Tree Frog", 0xFF4CAF50.toInt(), "pacific_tree_frog.obj"),
    RUFOUS_HUMMINGBIRD("selasphorus", "Rufous Hummingbird", 0xFFE65100.toInt(), "rufous_hummingbird.obj"),
    RAINBOW_POND_TROUT("oncorhynchus", "Rainbow Trout", 0xFF4DB6AC.toInt(), "rainbow_trout.obj"),
    GIANT_MANTA_RAY("mobula", "Giant Manta Ray", 0xFF1F3B52.toInt(), "giant_manta_ray.obj"),
    GREEN_SEA_TURTLE("chelonia", "Green Sea Turtle", 0xFF3F7D63.toInt(), "green_sea_turtle.obj"),
    BLACKTIP_REEF_SHARK("carcharhinus", "Blacktip Reef Shark", 0xFF546E7A.toInt(), "blacktip_reef_shark.obj"),
    PACIFIC_DOLPHIN("tursiops", "Bottlenose Dolphin", 0xFF64748B.toInt(), "bottlenose_dolphin.obj"),
    GIANT_PACIFIC_OCTOPUS("enteroctopus", "Giant Pacific Octopus", 0xFFC2410C.toInt(), "giant_pacific_octopus.obj");
}

data class GroveAnimalRemodelProfile(
    val species: EditableGroveSpecies,
    var overallScale: Float = 1.0f,
    var torsoGirthScale: Float = 1.0f,
    var limbWingScale: Float = 1.0f,
    var neckHeadScale: Float = 1.0f,
    var tailScale: Float = 1.0f,
    var coatTintArgb: Int = 0,
    var dorsalAccessoryMesh: WavefrontObjMesh? = null,
    var revision: Int = 1,
)

class GroveInteractiveObjProp(
    val propId: String,
    var title: String,
    var mesh: WavefrontObjMesh,
    var behavior: GroveInteractiveObjBehavior,
    var worldX: Float,
    var worldZ: Float,
    var scaleMeters: Float = 0.85f,
    var baseYawRad: Float = 0f,
    var primaryArgb: Int = 0xFF4DD0E1.toInt(),
    var inscriptionText: String = "Sovereign Sanctuary Artifact • Crafted in Senvia 3D .OBJ Studio",
) {
    var worldY: Float = 0.5f
    var isLit: Boolean = (behavior == GroveInteractiveObjBehavior.LANTERN_BEACON)
    var spinYawRad: Float = 0f
    var windPitchRad: Float = 0f
    var windRollRad: Float = 0f
    var waterFill01: Float = 0.25f
    var pulseGlow01: Float = 0f
    var chimeCooldownSec: Float = 0f
    var compiledPhysics: CompiledCadPhysicsAsset? = null
    var rigidBody: com.senvia.workspace.physics.SenviaRigidBodyState? = null

    fun ensureRigidBody(groundY: Float = worldY): com.senvia.workspace.physics.SenviaRigidBodyState {
        val existing = rigidBody
        if (existing != null) return existing
        val cp = compiledPhysics
        val rb = if (cp != null) {
            cp.toRigidBodyState(worldX, groundY, worldZ)
        } else {
            val s = scaleMeters.coerceIn(0.15f, 6.0f)
            val vol = (s * s * s * 0.42f).coerceAtLeast(0.005f)
            val mat = com.senvia.workspace.physics.SenviaBodyMaterialMechanics.CEDAR_WOOD
            com.senvia.workspace.physics.SenviaRigidBodyState(
                bodyId = propId,
                widthM = s, heightM = s, depthM = s,
                massKg = (mat.densityKgM3 * vol).coerceIn(0.5f, 8000f),
                volumeM3 = vol,
                staticFrictionMuS = mat.staticFrictionMuS,
                kineticFrictionMuK = mat.kineticFrictionMuK,
                restitution01 = mat.restitution01,
                rollingResistanceCrr = mat.rollingResistanceCrr,
                dragCoeffCd = mat.defaultDragCd,
            ).apply {
                x = worldX
                y = groundY + heightM * 0.5f
                z = worldZ
                yawRad = baseYawRad
            }
        }
        rigidBody = rb
        return rb
    }
}

/**
 * Target simulation environment for Phase 2 CAD-to-Physics Live Hot-Swap deployment.
 */
enum class CadSimHotSwapTarget(
    val label: String,
    val roleSummary: String,
    val defaultScaleMeters: Float,
    val defaultShellFill01: Float,
    val recommendedMaterialId: String,
) {
    SANCTUARY_GROVE("🌲 Sanctuary Grove", "Interactive Rigid Prop", 0.95f, 0.35f, "mat:oak"),
    FLIGHT_SIM("✈ Flight Sim", "Custom Airframe / Drone", 11.5f, 0.12f, "mat:cfqi"),
    DRIVING_SIM("🏎 Driving Sim", "Custom Track Chassis", 4.4f, 0.18f, "mat:6061"),
    MECH_WARRIOR("🤖 MechWarrior", "Custom Mech / Turret", 11.0f, 0.24f, "mat:ti64"),
    UNDERSEA_REEF("🌊 Undersea Reef", "Custom ROV / Hull", 3.2f, 0.14f, "mat:316l"),
    SPACE_SIM("🛰 Space Sim", "Custom Spacecraft / Lander", 5.4f, 0.15f, "mat:7075"),
}

data class AeroPolarSample(
    val alphaDeg: Float,
    val cl: Float,
    val cd: Float,
)

/**
 * Phase 2 Compiled Rigid/Articulated Physics Asset (`CompiledCadPhysicsAsset`):
 * Full SI-consistent physical representation compiled directly from any Wavefront `.obj` mesh
 * and a bound `GroveEngineeringAndMaterialsTables.PhysicalMaterialSpec`.
 */
class CompiledCadPhysicsAsset(
    val assetId: String,
    val title: String,
    val mesh: WavefrontObjMesh,
    val material: GroveEngineeringAndMaterialsTables.PhysicalMaterialSpec,
    val scaleMeters: Float,
    val shellFillFactor01: Float,
    val isWatertight: Boolean,
    val displacedVolumeM3: Float,
    val structuralVolumeM3: Float,
    val surfaceAreaM2: Float,
    val massKg: Float,
    val comX: Float,
    val comY: Float,
    val comZ: Float,
    val inertiaTensor3x3: FloatArray,
    val aabbMinX: Float,
    val aabbMinY: Float,
    val aabbMinZ: Float,
    val aabbMaxX: Float,
    val aabbMaxY: Float,
    val aabbMaxZ: Float,
    val capsuleAxis: Int,
    val capsuleRadiusM: Float,
    val capsuleHalfLenM: Float,
    val convexHullVertsXYZ: FloatArray,
    val convexHullRadiusM: Float,
    val frontalAreaM2: Float,
    val planformAreaM2: Float,
    val sideAreaM2: Float,
    val wingspanM: Float,
    val aspectRatio: Float,
    val oswaldEfficiency: Float,
    val cd0: Float,
    val clAlphaPerRad: Float,
    val inducedDragK: Float,
    val stallAngleDeg: Float,
    val maxLiftToDrag: Float,
    val aeroPolars: List<AeroPolarSample>,
    val buoyancyForceN: Float,
    val weightForceN: Float,
    val netBuoyancyRatio: Float,
    val buoyancyCenterX: Float,
    val buoyancyCenterY: Float,
    val buoyancyCenterZ: Float,
    val metacentricMarginM: Float,
    val hydroDragCoeff: Float,
    val crushDepthM: Float,
    val thermalConductanceWK: Float,
    val flexuralStiffnessIndex: Float,
) {
    val convexHullVertexCount: Int get() = convexHullVertsXYZ.size / 3
    val ixx: Float get() = inertiaTensor3x3[0]
    val ixy: Float get() = inertiaTensor3x3[1]
    val ixz: Float get() = inertiaTensor3x3[2]
    val iyy: Float get() = inertiaTensor3x3[4]
    val iyz: Float get() = inertiaTensor3x3[5]
    val izz: Float get() = inertiaTensor3x3[8]
    val widthM: Float get() = (aabbMaxX - aabbMinX).coerceAtLeast(0.05f)
    val heightM: Float get() = (aabbMaxY - aabbMinY).coerceAtLeast(0.05f)
    val depthM: Float get() = (aabbMaxZ - aabbMinZ).coerceAtLeast(0.05f)

    fun toRigidBodyState(x: Float = 0f, y: Float = 0f, z: Float = 0f): com.senvia.workspace.physics.SenviaRigidBodyState {
        val mech = com.senvia.workspace.physics.SenviaBodyMaterialMechanics.resolveByKeyword(material.id + " " + material.name)
        return com.senvia.workspace.physics.SenviaRigidBodyState(
            bodyId = assetId,
            widthM = widthM,
            heightM = heightM,
            depthM = depthM,
            massKg = massKg.coerceAtLeast(0.05f),
            volumeM3 = displacedVolumeM3.coerceAtLeast(1e-4f),
            staticFrictionMuS = mech.staticFrictionMuS,
            kineticFrictionMuK = mech.kineticFrictionMuK,
            restitution01 = mech.restitution01,
            rollingResistanceCrr = mech.rollingResistanceCrr,
            dragCoeffCd = cd0.coerceIn(0.18f, 1.4f),
        ).apply {
            this.x = x
            this.y = y + heightM * 0.5f
            this.z = z
            if (this@CompiledCadPhysicsAsset.ixx > 1e-4f) this.ixx = this@CompiledCadPhysicsAsset.ixx
            if (this@CompiledCadPhysicsAsset.iyy > 1e-4f) this.iyy = this@CompiledCadPhysicsAsset.iyy
            if (this@CompiledCadPhysicsAsset.izz > 1e-4f) this.izz = this@CompiledCadPhysicsAsset.izz
        }
    }

    fun toVehicleDynamicsRig(): com.senvia.workspace.physics.SenviaVehicleDynamicsRig {
        val mech = com.senvia.workspace.physics.SenviaBodyMaterialMechanics.resolveByKeyword(material.id + " " + material.name)
        val lenM = max(depthM, widthM).coerceIn(2.2f, 7.2f)
        val widM = min(depthM, widthM).coerceIn(1.25f, 2.75f)
        return com.senvia.workspace.physics.SenviaVehicleDynamicsRig.fromDimensionsAndMass(
            title = title,
            widthM = widM,
            heightM = heightM,
            lengthM = lenM,
            massKg = massKg.coerceIn(450f, 5200f),
            dragCoeffCd = cd0.coerceIn(0.20f, 0.85f),
            tireGripMu = max(1.02f, mech.staticFrictionMuS * 1.65f).coerceIn(0.85f, 1.55f),
            rollingResistanceCrr = mech.rollingResistanceCrr,
            iyyOverride = iyy,
        )
    }

    fun toReportText(): String = buildString {
        appendLine("ASSET: $title  (${mesh.vertexCount}V / ${mesh.triangleCount}F • ${if (isWatertight) "Watertight Solid" else "Shell Estimate"})")
        appendLine("MATERIAL: ${material.name} (${material.specCode})")
        appendLine(
            String.format(
                Locale.US,
                "  ρ=%.0f kg/m³ | E=%.1f GPa | σ_y=%.0f MPa | k=%.1f W/mK | C_d0=%.3f",
                material.densityKgM3, material.youngsModulusGpa, material.yieldStrengthMpa,
                material.thermalConductivityWmK, cd0,
            ),
        )
        appendLine(
            String.format(
                Locale.US,
                "MASS & VOLUME (Scale %.2fm, Fill %.0f%%): Mass=%.1f kg | V_disp=%.4f m³ | Area=%.2f m²",
                scaleMeters, shellFillFactor01 * 100f, massKg, displacedVolumeM3, surfaceAreaM2,
            ),
        )
        appendLine(
            String.format(
                Locale.US,
                "CENTER OF MASS: (%.3f, %.3f, %.3f) m",
                comX, comY, comZ,
            ),
        )
        appendLine(
            String.format(
                Locale.US,
                "INERTIA TENSOR I (kg·m²): Ixx=%.2f  Iyy=%.2f  Izz=%.2f  | Ixy=%.2f Ixz=%.2f Iyz=%.2f",
                ixx, iyy, izz, ixy, ixz, iyz,
            ),
        )
        val axisLabel = when (capsuleAxis) { 0 -> "X"; 1 -> "Y"; else -> "Z" }
        appendLine(
            String.format(
                Locale.US,
                "COLLISION HULLS: AABB %.2f×%.2f×%.2fm | Capsule(%s r=%.2fm h=%.2fm) | ConvexHull %dv (R=%.2fm)",
                aabbMaxX - aabbMinX, aabbMaxY - aabbMinY, aabbMaxZ - aabbMinZ,
                axisLabel, capsuleRadiusM, capsuleHalfLenM * 2f, convexHullVertexCount, convexHullRadiusM,
            ),
        )
        appendLine(
            String.format(
                Locale.US,
                "AERO POLAR: S_wing=%.2f m² | A_front=%.2f m² | AR=%.2f | C_Lα=%.2f/rad | Max L/D=%.1f (stall %.0f°)",
                planformAreaM2, frontalAreaM2, aspectRatio, clAlphaPerRad, maxLiftToDrag, stallAngleDeg,
            ),
        )
        val buoyTag = when {
            netBuoyancyRatio > 1.04f -> "POSITIVE (Floats)"
            netBuoyancyRatio < 0.96f -> "NEGATIVE (Sinks)"
            else -> "NEUTRAL TRIM"
        }
        append(
            String.format(
                Locale.US,
                "HYDROSTATICS: F_B=%.0f N vs W=%.0f N (%.2f× %s) | CoB=(%.2f,%.2f,%.2f)m | Crush≈%.0fm",
                buoyancyForceN, weightForceN, netBuoyancyRatio, buoyTag,
                buoyancyCenterX, buoyancyCenterY, buoyancyCenterZ, crushDepthM,
            ),
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("assetId", assetId)
        put("title", title)
        put("materialId", material.id)
        put("materialName", material.name)
        put("densityKgM3", material.densityKgM3.toDouble())
        put("youngsModulusGpa", material.youngsModulusGpa.toDouble())
        put("yieldStrengthMpa", material.yieldStrengthMpa.toDouble())
        put("thermalConductivityWmK", material.thermalConductivityWmK.toDouble())
        put("scaleMeters", scaleMeters.toDouble())
        put("shellFillFactor01", shellFillFactor01.toDouble())
        put("isWatertight", isWatertight)
        put("displacedVolumeM3", displacedVolumeM3.toDouble())
        put("structuralVolumeM3", structuralVolumeM3.toDouble())
        put("surfaceAreaM2", surfaceAreaM2.toDouble())
        put("massKg", massKg.toDouble())
        put("com", JSONArray().apply { put(comX.toDouble()); put(comY.toDouble()); put(comZ.toDouble()) })
        put("inertiaTensor3x3", JSONArray().apply { for (v in inertiaTensor3x3) put(v.toDouble()) })
        put("aabbMin", JSONArray().apply { put(aabbMinX.toDouble()); put(aabbMinY.toDouble()); put(aabbMinZ.toDouble()) })
        put("aabbMax", JSONArray().apply { put(aabbMaxX.toDouble()); put(aabbMaxY.toDouble()); put(aabbMaxZ.toDouble()) })
        put("capsuleAxis", capsuleAxis)
        put("capsuleRadiusM", capsuleRadiusM.toDouble())
        put("capsuleHalfLenM", capsuleHalfLenM.toDouble())
        put("convexHullVertexCount", convexHullVertexCount)
        put("convexHullRadiusM", convexHullRadiusM.toDouble())
        put("frontalAreaM2", frontalAreaM2.toDouble())
        put("planformAreaM2", planformAreaM2.toDouble())
        put("aspectRatio", aspectRatio.toDouble())
        put("cd0", cd0.toDouble())
        put("clAlphaPerRad", clAlphaPerRad.toDouble())
        put("inducedDragK", inducedDragK.toDouble())
        put("maxLiftToDrag", maxLiftToDrag.toDouble())
        put("buoyancyForceN", buoyancyForceN.toDouble())
        put("netBuoyancyRatio", netBuoyancyRatio.toDouble())
        put("buoyancyCenter", JSONArray().apply { put(buoyancyCenterX.toDouble()); put(buoyancyCenterY.toDouble()); put(buoyancyCenterZ.toDouble()) })
        put("crushDepthM", crushDepthM.toDouble())
        put("thermalConductanceWK", thermalConductanceWK.toDouble())
    }
}

/**
 * Phase 2 Automated Geometry-to-Physics Compiler (`SenviaCadPhysicsCompiler`):
 * Converts any triangulated Wavefront `.obj` mesh + engineering material into an exact SI rigid-body
 * asset with divergence-theorem volume/CoM/3×3 inertia tensor, 26-DOP convex hull + AABB + capsule,
 * aerodynamic lift/drag polars, and Archimedean buoyancy/crush-depth margins.
 */
object SenviaCadPhysicsCompiler {
    private const val GRAVITY_SI = 9.80665f
    private const val SEAWATER_RHO_KG_M3 = 1025.0f

    // 26 canonical unit-cube directions (6 cardinal + 12 edge + 8 corner) for fast O(N) discrete convex hull extraction
    private val HULL_DIRS: FloatArray = floatArrayOf(
        1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 1f, 0f, 0f, -1f,
        0.7071f, 0.7071f, 0f, -0.7071f, 0.7071f, 0f, 0.7071f, -0.7071f, 0f, -0.7071f, -0.7071f, 0f,
        0.7071f, 0f, 0.7071f, -0.7071f, 0f, 0.7071f, 0.7071f, 0f, -0.7071f, -0.7071f, 0f, -0.7071f,
        0f, 0.7071f, 0.7071f, 0f, -0.7071f, 0.7071f, 0f, 0.7071f, -0.7071f, 0f, -0.7071f, -0.7071f,
        0.5774f, 0.5774f, 0.5774f, -0.5774f, 0.5774f, 0.5774f, 0.5774f, -0.5774f, 0.5774f, -0.5774f, -0.5774f, 0.5774f,
        0.5774f, 0.5774f, -0.5774f, -0.5774f, 0.5774f, -0.5774f, 0.5774f, -0.5774f, -0.5774f, -0.5774f, -0.5774f, -0.5774f,
    )

    /**
     * Stage 136 Composite Multi-Material Assembly Compiler:
     * Computes density-weighted total mass (M = Σ ρ_i V_i), composite CoM, and effective
     * Young's modulus / material specification across bound `CadSubcomponentObject` parts.
     */
    fun compileSubcomponentAssembly(
        mesh: WavefrontObjMesh,
        subcomponents: List<CadSubcomponentObject>,
        scaleMeters: Float = 1.0f,
        shellFillFactor01: Float = 0.25f,
    ): CompiledCadPhysicsAsset {
        if (subcomponents.isEmpty()) {
            return compile(
                mesh,
                GroveEngineeringAndMaterialsTables.findMaterialSpec("mat:6061"),
                scaleMeters,
                shellFillFactor01,
            )
        }
        val sc = scaleMeters.coerceIn(0.08f, 60.0f)
        val fill = shellFillFactor01.coerceIn(0.04f, 1.0f)
        val verts = mesh.verticesXYZ
        val tris = mesh.triIndices
        var totalVol = 0.0
        var totalMass = 0.0
        var comX = 0.0; var comY = 0.0; var comZ = 0.0
        var weightedE = 0.0
        var dominantMat = GroveEngineeringAndMaterialsTables.findMaterialSpec(subcomponents.first().materialId)
        var maxPartMass = -1.0
        for (sub in subcomponents) {
            val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(sub.materialId)
            var partVol = 0.0
            var px = 0.0; var py = 0.0; var pz = 0.0
            for (t in sub.faceIndices) {
                if (t !in 0 until mesh.triangleCount) continue
                val i0 = tris[t * 3] * 3; val i1 = tris[t * 3 + 1] * 3; val i2 = tris[t * 3 + 2] * 3
                val x0 = (verts[i0] * sc).toDouble(); val y0 = (verts[i0 + 1] * sc).toDouble(); val z0 = (verts[i0 + 2] * sc).toDouble()
                val x1 = (verts[i1] * sc).toDouble(); val y1 = (verts[i1 + 1] * sc).toDouble(); val z1 = (verts[i1 + 2] * sc).toDouble()
                val x2 = (verts[i2] * sc).toDouble(); val y2 = (verts[i2 + 1] * sc).toDouble(); val z2 = (verts[i2 + 2] * sc).toDouble()
                val tetV = (x0 * (y1 * z2 - z1 * y2) + y0 * (z1 * x2 - x1 * z2) + z0 * (x1 * y2 - y1 * x2)) / 6.0
                partVol += tetV
                px += tetV * (x0 + x1 + x2) * 0.25
                py += tetV * (y0 + y1 + y2) * 0.25
                pz += tetV * (z0 + z1 + z2) * 0.25
            }
            val absV = abs(partVol).coerceAtLeast(1e-6) * fill
            val mPart = absV * mat.densityKgM3.toDouble()
            totalVol += absV
            totalMass += mPart
            weightedE += mPart * mat.youngsModulusGpa.toDouble()
            if (abs(partVol) > 1e-8) {
                val inv = mPart / partVol
                comX += px * inv; comY += py * inv; comZ += pz * inv
            }
            if (mPart > maxPartMass) { maxPartMass = mPart; dominantMat = mat }
        }
        val base = compile(mesh, dominantMat, scaleMeters, shellFillFactor01)
        val effDensity = (totalMass / totalVol.coerceAtLeast(1e-6)).toFloat().coerceIn(50f, 22000f)
        val effMat = dominantMat.copy(
            name = "Assembly (${subcomponents.size} parts, ${dominantMat.name.take(14)})",
            densityKgM3 = effDensity,
            youngsModulusGpa = if (totalMass > 1e-6) (weightedE / totalMass).toFloat() else dominantMat.youngsModulusGpa,
        )
        return compile(mesh, effMat, scaleMeters, shellFillFactor01)
    }

    fun compile(
        mesh: WavefrontObjMesh,
        material: GroveEngineeringAndMaterialsTables.PhysicalMaterialSpec,
        scaleMeters: Float = 1.0f,
        shellFillFactor01: Float = 0.25f,
    ): CompiledCadPhysicsAsset {
        val sc = scaleMeters.coerceIn(0.08f, 60.0f)
        val fill = shellFillFactor01.coerceIn(0.04f, 1.0f)
        val verts = mesh.verticesXYZ
        val tris = mesh.triIndices
        val vCount = mesh.vertexCount
        val tCount = mesh.triangleCount

        // 1) Exact scaled AABB & watertight check
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until vCount) {
            val x = verts[i * 3] * sc
            val y = verts[i * 3 + 1] * sc
            val z = verts[i * 3 + 2] * sc
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        if (vCount <= 0 || !minX.isFinite()) {
            minX = -0.5f * sc; minY = -0.5f * sc; minZ = -0.5f * sc
            maxX = 0.5f * sc; maxY = 0.5f * sc; maxZ = 0.5f * sc
        }
        val spanX = (maxX - minX).coerceAtLeast(0.02f)
        val spanY = (maxY - minY).coerceAtLeast(0.02f)
        val spanZ = (maxZ - minZ).coerceAtLeast(0.02f)
        val midX = 0.5f * (minX + maxX)
        val midY = 0.5f * (minY + maxY)
        val midZ = 0.5f * (minZ + maxZ)

        var openEdges = 0
        for (e in 0 until mesh.edgeCount) {
            if (mesh.edgeTriPairs[e * 2 + 1] < 0) openEdges++
        }
        val isWatertight = openEdges == 0 && tCount >= 4

        // 2) Exact Divergence-Theorem Signed Tetrahedron Volume, Center of Mass, and 3×3 Covariance Tensor
        var signedVol = 0.0
        var comNumX = 0.0; var comNumY = 0.0; var comNumZ = 0.0
        var cXX = 0.0; var cYY = 0.0; var cZZ = 0.0
        var cXY = 0.0; var cXZ = 0.0; var cYZ = 0.0

        var surfArea = 0.0
        var surfCx = 0.0; var surfCy = 0.0; var surfCz = 0.0
        var projAreaX = 0.0; var projAreaY = 0.0; var projAreaZ = 0.0
        var buoyNumX = 0.0; var buoyNumY = 0.0; var buoyNumZ = 0.0

        for (t in 0 until tCount) {
            val i0 = tris[t * 3] * 3
            val i1 = tris[t * 3 + 1] * 3
            val i2 = tris[t * 3 + 2] * 3
            if (i0 < 0 || i1 < 0 || i2 < 0 || i0 + 2 >= verts.size || i1 + 2 >= verts.size || i2 + 2 >= verts.size) continue

            val x0 = (verts[i0] * sc).toDouble(); val y0 = (verts[i0 + 1] * sc).toDouble(); val z0 = (verts[i0 + 2] * sc).toDouble()
            val x1 = (verts[i1] * sc).toDouble(); val y1 = (verts[i1 + 1] * sc).toDouble(); val z1 = (verts[i1 + 2] * sc).toDouble()
            val x2 = (verts[i2] * sc).toDouble(); val y2 = (verts[i2 + 1] * sc).toDouble(); val z2 = (verts[i2 + 2] * sc).toDouble()

            // Triangle area & projected directional cross-section areas
            val e1x = x1 - x0; val e1y = y1 - y0; val e1z = z1 - z0
            val e2x = x2 - x0; val e2y = y2 - y0; val e2z = z2 - z0
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            val area = 0.5 * sqrt(nx * nx + ny * ny + nz * nz)
            if (area > 1e-10) {
                surfArea += area
                val tx = (x0 + x1 + x2) / 3.0
                val ty = (y0 + y1 + y2) / 3.0
                val tz = (z0 + z1 + z2) / 3.0
                surfCx += area * tx; surfCy += area * ty; surfCz += area * tz
                projAreaX += 0.25 * abs(nx)
                projAreaY += 0.25 * abs(ny)
                projAreaZ += 0.25 * abs(nz)
            }

            // Signed tetrahedron volume V_i = det([v0, v1, v2]) / 6
            val det = x0 * (y1 * z2 - z1 * y2) - y0 * (x1 * z2 - z1 * x2) + z0 * (x1 * y2 - y1 * x2)
            val vTet = det / 6.0
            signedVol += vTet

            val tetCx = 0.25 * (x0 + x1 + x2)
            val tetCy = 0.25 * (y0 + y1 + y2)
            val tetCz = 0.25 * (z0 + z1 + z2)
            comNumX += vTet * tetCx
            comNumY += vTet * tetCy
            comNumZ += vTet * tetCz
            // Buoyancy centroid weighs upper hull volume slightly higher for stability/metacenter analysis
            buoyNumX += vTet * tetCx
            buoyNumY += vTet * (tetCy + 0.025 * spanY)
            buoyNumZ += vTet * tetCz

            val kCov = vTet / 20.0
            cXX += kCov * (2.0 * (x0 * x0 + x1 * x1 + x2 * x2) + 2.0 * (x0 * x1 + x0 * x2 + x1 * x2))
            cYY += kCov * (2.0 * (y0 * y0 + y1 * y1 + y2 * y2) + 2.0 * (y0 * y1 + y0 * y2 + y1 * y2))
            cZZ += kCov * (2.0 * (z0 * z0 + z1 * z1 + z2 * z2) + 2.0 * (z0 * z1 + z0 * z2 + z1 * z2))
            cXY += kCov * (2.0 * (x0 * y0 + x1 * y1 + x2 * y2) + x0 * y1 + x1 * y0 + x0 * y2 + x2 * y0 + x1 * y2 + x2 * y1)
            cXZ += kCov * (2.0 * (x0 * z0 + x1 * z1 + x2 * z2) + x0 * z1 + x1 * z0 + x0 * z2 + x2 * z0 + x1 * z2 + x2 * z1)
            cYZ += kCov * (2.0 * (y0 * z0 + y1 * z1 + y2 * z2) + y0 * z1 + y1 * z0 + y0 * z2 + y2 * z0 + y1 * z2 + y2 * z1)
        }

        val boxVol = (spanX * spanY * spanZ).toDouble().coerceAtLeast(1e-6)
        val safeSurfArea = surfArea.coerceAtLeast(1e-4)
        val useTetVol = abs(signedVol) > boxVol * 0.015
        val volSign = if (signedVol < 0.0) -1.0 else 1.0
        val dispVolM3 = if (useTetVol) {
            abs(signedVol).toFloat().coerceIn((boxVol * 0.02).toFloat(), (boxVol * 1.05).toFloat())
        } else {
            (boxVol * 0.42).toFloat()
        }
        val structVolM3 = (dispVolM3 * fill).coerceAtLeast(1e-5f)
        val massKg = (structVolM3 * material.densityKgM3).coerceAtLeast(0.05f)

        val comXd = if (useTetVol) comNumX / signedVol else (surfCx / safeSurfArea)
        val comYd = if (useTetVol) comNumY / signedVol else (surfCy / safeSurfArea)
        val comZd = if (useTetVol) comNumZ / signedVol else (surfCz / safeSurfArea)
        val comX = comXd.toFloat().coerceIn(minX, maxX)
        val comY = comYd.toFloat().coerceIn(minY, maxY)
        val comZ = comZd.toFloat().coerceIn(minZ, maxZ)

        val cobX = (if (useTetVol) (buoyNumX / signedVol).toFloat() else midX).coerceIn(minX, maxX)
        val cobY = (if (useTetVol) (buoyNumY / signedVol).toFloat() else (midY + spanY * 0.03f)).coerceIn(minY, maxY)
        val cobZ = (if (useTetVol) (buoyNumZ / signedVol).toFloat() else midZ).coerceIn(minZ, maxZ)

        // Shift covariance to Center of Mass via Parallel Axis Theorem & multiply by effective density (ρ * fill)
        val rhoEff = (material.densityKgM3 * fill).toDouble()
        val tensor = FloatArray(9)
        if (useTetVol) {
            val vAbs = abs(signedVol)
            val cxxC = (cXX * volSign - vAbs * comX * comX) * rhoEff
            val cyyC = (cYY * volSign - vAbs * comY * comY) * rhoEff
            val czzC = (cZZ * volSign - vAbs * comZ * comZ) * rhoEff
            val cxyC = (cXY * volSign - vAbs * comX * comY) * rhoEff
            val cxzC = (cXZ * volSign - vAbs * comX * comZ) * rhoEff
            val cyzC = (cYZ * volSign - vAbs * comY * comZ) * rhoEff

            val minDiag = (massKg * 0.02f * sc * sc).toDouble().coerceAtLeast(1e-4)
            val ixx = (cyyC + czzC).coerceAtLeast(minDiag).toFloat()
            val iyy = (cxxC + czzC).coerceAtLeast(minDiag).toFloat()
            val izz = (cxxC + cyyC).coerceAtLeast(minDiag).toFloat()
            val ixy = (-cxyC).toFloat()
            val ixz = (-cxzC).toFloat()
            val iyz = (-cyzC).toFloat()
            tensor[0] = ixx; tensor[1] = ixy; tensor[2] = ixz
            tensor[3] = ixy; tensor[4] = iyy; tensor[5] = iyz
            tensor[6] = ixz; tensor[7] = iyz; tensor[8] = izz
        } else {
            // Solid/shell bounding ellipsoid fallback for open surface drafts
            val kShell = if (fill < 0.4f) 0.16f else 0.083333f
            val ixx = (massKg * kShell * (spanY * spanY + spanZ * spanZ)).coerceAtLeast(1e-4f)
            val iyy = (massKg * kShell * (spanX * spanX + spanZ * spanZ)).coerceAtLeast(1e-4f)
            val izz = (massKg * kShell * (spanX * spanX + spanY * spanY)).coerceAtLeast(1e-4f)
            tensor[0] = ixx; tensor[4] = iyy; tensor[8] = izz
        }

        // 3) Simplified Collision Primitives: Bounding Capsule + 26-DOP Extreme-Vertex Convex Hull
        val capAxis = when {
            spanX >= spanY && spanX >= spanZ -> 0
            spanY >= spanX && spanY >= spanZ -> 1
            else -> 2
        }
        val capRadiusM = when (capAxis) {
            0 -> 0.5f * hypot(spanY, spanZ) * 0.78f
            1 -> 0.5f * hypot(spanX, spanZ) * 0.78f
            else -> 0.5f * hypot(spanX, spanY) * 0.78f
        }.coerceAtLeast(0.03f)
        val majorSpan = max(spanX, max(spanY, spanZ))
        val capHalfLenM = (0.5f * majorSpan - capRadiusM).coerceAtLeast(0.02f)

        val hullIdxSet = LinkedHashSet<Int>(26)
        var maxHullR = 0.05f
        for (dIdx in 0 until 26) {
            val dx = HULL_DIRS[dIdx * 3]
            val dy = HULL_DIRS[dIdx * 3 + 1]
            val dz = HULL_DIRS[dIdx * 3 + 2]
            var bestDot = Float.NEGATIVE_INFINITY
            var bestV = -1
            for (i in 0 until vCount) {
                val vx = verts[i * 3] * sc - comX
                val vy = verts[i * 3 + 1] * sc - comY
                val vz = verts[i * 3 + 2] * sc - comZ
                val dot = vx * dx + vy * dy + vz * dz
                if (dot > bestDot) {
                    bestDot = dot
                    bestV = i
                }
            }
            if (bestV >= 0) {
                hullIdxSet.add(bestV)
                val hx = verts[bestV * 3] * sc - comX
                val hy = verts[bestV * 3 + 1] * sc - comY
                val hz = verts[bestV * 3 + 2] * sc - comZ
                val r = sqrt(hx * hx + hy * hy + hz * hz)
                if (r > maxHullR) maxHullR = r
            }
        }
        val hullVerts = FloatArray(hullIdxSet.size * 3)
        var hOut = 0
        for (vi in hullIdxSet) {
            hullVerts[hOut++] = verts[vi * 3] * sc
            hullVerts[hOut++] = verts[vi * 3 + 1] * sc
            hullVerts[hOut++] = verts[vi * 3 + 2] * sc
        }

        // 4) Aerodynamic Lift/Drag Polars (Helmbold finite-wing lifting-line model + material Cd0)
        val frontalA = projAreaZ.toFloat().coerceAtLeast(spanX * spanY * 0.25f)
        val planformA = projAreaY.toFloat().coerceAtLeast(spanX * spanZ * 0.28f)
        val sideA = projAreaX.toFloat().coerceAtLeast(spanY * spanZ * 0.25f)
        val wingspan = max(spanX, spanZ * 0.85f)
        val aspectRatio = ((wingspan * wingspan) / planformA.coerceAtLeast(0.01f)).coerceIn(1.2f, 18.0f)
        val oswaldE = (1.78f * (1f - 0.045f * Math.pow(aspectRatio.toDouble(), 0.68).toFloat()) - 0.64f)
            .coerceIn(0.62f, 0.92f)
        val fineness = (spanZ / hypot(spanX, spanY).coerceAtLeast(0.05f)).coerceIn(0.35f, 8.0f)
        val formFactor = (1.0f + 0.18f / fineness).coerceIn(0.85f, 1.85f)
        val cd0 = (material.baseDragCoeffCd * formFactor * (0.14f + 0.35f * (frontalA / planformA.coerceAtLeast(0.02f)).coerceIn(0.08f, 1.4f)))
            .coerceIn(0.018f, 0.85f)
        val clAlpha = ((2f * PI.toFloat() * aspectRatio) / (2f + sqrt(4f + aspectRatio * aspectRatio))).coerceIn(1.8f, 5.9f)
        val inducedK = (1.0f / (PI.toFloat() * oswaldE * aspectRatio)).coerceIn(0.02f, 0.32f)
        val stallDeg = (14.5f + 4.5f * (1f / fineness).coerceIn(0.2f, 1.5f)).coerceIn(13f, 24f)
        val maxLd = (0.5f / sqrt(cd0 * inducedK)).coerceIn(1.8f, 28.0f)

        val alphaSamples = floatArrayOf(-8f, -4f, 0f, 4f, 8f, 12f, 16f, 20f, 24f)
        val polars = ArrayList<AeroPolarSample>(alphaSamples.size)
        for (deg in alphaSamples) {
            val rad = deg * (PI.toFloat() / 180f)
            val clLinear = clAlpha * (rad + 0.035f)
            val cl = if (abs(deg) <= stallDeg) {
                clLinear.coerceIn(-1.2f, 1.85f)
            } else {
                val excess = (abs(deg) - stallDeg) / 14f
                (clLinear * (1f - 0.45f * excess.coerceIn(0f, 1.2f))).coerceIn(-0.9f, 1.35f)
            }
            val cd = cd0 + inducedK * cl * cl + if (abs(deg) > stallDeg) 0.045f * (abs(deg) - stallDeg) else 0f
            polars.add(AeroPolarSample(deg, cl, cd))
        }

        // 5) Hydrostatics, Buoyancy Center & Thin-Wall Hull Crush Depth Rating
        val buoyForceN = SEAWATER_RHO_KG_M3 * GRAVITY_SI * dispVolM3
        val weightForceN = massKg * GRAVITY_SI
        val netBuoyRatio = (buoyForceN / weightForceN.coerceAtLeast(0.1f)).coerceIn(0.01f, 25f)
        val metacentricM = cobY - comY
        val hydroCd = (material.baseDragCoeffCd * 1.15f + 0.14f * (frontalA / (spanZ * spanZ).coerceAtLeast(0.04f)).coerceIn(0.05f, 1.5f))
            .coerceIn(0.18f, 1.25f)
        // Thin-wall spherical/cylindrical shell external pressure crush rating: t ≈ (V_struct / A_surf)
        val equivWallM = (structVolM3 / safeSurfArea.toFloat()).coerceIn(0.002f, 0.15f)
        val hullRadiusM = capRadiusM.coerceAtLeast(0.08f)
        val crushPressurePa = (2.0f * (material.yieldStrengthMpa * 1.0e6f) * equivWallM / hullRadiusM) * 0.45f
        val crushDepthM = (crushPressurePa / (SEAWATER_RHO_KG_M3 * GRAVITY_SI)).coerceIn(4f, 6500f)

        // 6) Thermal Conductance & Structural Stiffness
        val thermalCondWK = (material.thermalConductivityWmK * safeSurfArea.toFloat() / (equivWallM * 8f).coerceAtLeast(0.02f))
            .coerceIn(0.5f, 80000f)
        val minI = min(tensor[0], min(tensor[4], tensor[8]))
        val flexStiffness = material.youngsModulusGpa * minI

        val safeId = mesh.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "cad_asset" }
        return CompiledCadPhysicsAsset(
            assetId = "${safeId}_${material.id.substringAfter(":")}",
            title = mesh.title,
            mesh = mesh,
            material = material,
            scaleMeters = sc,
            shellFillFactor01 = fill,
            isWatertight = isWatertight,
            displacedVolumeM3 = dispVolM3,
            structuralVolumeM3 = structVolM3,
            surfaceAreaM2 = safeSurfArea.toFloat(),
            massKg = massKg,
            comX = comX,
            comY = comY,
            comZ = comZ,
            inertiaTensor3x3 = tensor,
            aabbMinX = minX,
            aabbMinY = minY,
            aabbMinZ = minZ,
            aabbMaxX = maxX,
            aabbMaxY = maxY,
            aabbMaxZ = maxZ,
            capsuleAxis = capAxis,
            capsuleRadiusM = capRadiusM,
            capsuleHalfLenM = capHalfLenM,
            convexHullVertsXYZ = hullVerts,
            convexHullRadiusM = maxHullR,
            frontalAreaM2 = frontalA,
            planformAreaM2 = planformA,
            sideAreaM2 = sideA,
            wingspanM = wingspan,
            aspectRatio = aspectRatio,
            oswaldEfficiency = oswaldE,
            cd0 = cd0,
            clAlphaPerRad = clAlpha,
            inducedDragK = inducedK,
            stallAngleDeg = stallDeg,
            maxLiftToDrag = maxLd,
            aeroPolars = polars,
            buoyancyForceN = buoyForceN,
            weightForceN = weightForceN,
            netBuoyancyRatio = netBuoyRatio,
            buoyancyCenterX = cobX,
            buoyancyCenterY = cobY,
            buoyancyCenterZ = cobZ,
            metacentricMarginM = metacentricM,
            hydroDragCoeff = hydroCd,
            crushDepthM = crushDepthM,
            thermalConductanceWK = thermalCondWK,
            flexuralStiffnessIndex = flexStiffness,
        )
    }
}

/**
 * Procedural 3D Design Element Builder & Mesh Remodeling Engine for `WavefrontObjMesh`.
 */
object SenviaObjDesignWorkshop {
    private const val MAX_REMODEL_TRIS = 4800

    fun createNewBlankObjMesh(name: String = "New_Design_01", seedPlinth: Boolean = true): WavefrontObjMesh {
        return if (seedPlinth) {
            buildDesignElementMesh(
                title = name,
                kind = ObjDesignElementKind.BOX_PLINTH,
                offsetX = 0f,
                offsetY = 0f,
                offsetZ = 0f,
                scale = 0.55f,
            )
        } else {
            // Minimal clean reference tetra-origin marker ready for additive design elements
            val verts = floatArrayOf(
                -0.18f, -0.04f, -0.18f,
                0.18f, -0.04f, -0.18f,
                0.18f, -0.04f, 0.18f,
                -0.18f, -0.04f, 0.18f,
                0.0f, 0.05f, 0.0f,
            )
            val tris = intArrayOf(
                0, 2, 1, 0, 3, 2,
                0, 1, 4, 1, 2, 4, 2, 3, 4, 3, 0, 4,
            )
            SenviaWavefrontObjIo.buildMeshFromRaw(name, verts, tris, normalize = false)
        }
    }

    fun buildDesignElementMesh(
        title: String,
        kind: ObjDesignElementKind,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        offsetZ: Float = 0f,
        scale: Float = 0.52f,
    ): WavefrontObjMesh {
        val vList = ArrayList<Float>(768)
        val tList = ArrayList<Int>(1536)

        fun addV(x: Float, y: Float, z: Float): Int {
            val idx = vList.size / 3
            vList.add(offsetX + x * scale)
            vList.add(offsetY + y * scale)
            vList.add(offsetZ + z * scale)
            return idx
        }
        fun addTri(a: Int, b: Int, c: Int) {
            if (a != b && b != c && a != c) {
                tList.add(a); tList.add(b); tList.add(c)
            }
        }
        fun addQuad(a: Int, b: Int, c: Int, d: Int) {
            addTri(a, b, c); addTri(a, c, d)
        }

        when (kind) {
            ObjDesignElementKind.BOX_PLINTH -> {
                val hx = 0.72f; val hy = 0.42f; val hz = 0.72f
                val b0 = addV(-hx, -hy, -hz); val b1 = addV(hx, -hy, -hz)
                val b2 = addV(hx, -hy, hz); val b3 = addV(-hx, -hy, hz)
                val t0 = addV(-hx * 0.90f, hy, -hz * 0.90f); val t1 = addV(hx * 0.90f, hy, -hz * 0.90f)
                val t2 = addV(hx * 0.90f, hy, hz * 0.90f); val t3 = addV(-hx * 0.90f, hy, hz * 0.90f)
                addQuad(b0, b1, b2, b3)
                addQuad(t0, t3, t2, t1)
                addQuad(b0, t0, t1, b1)
                addQuad(b1, t1, t2, b2)
                addQuad(b2, t2, t3, b3)
                addQuad(b3, t3, t0, b0)
            }
            ObjDesignElementKind.CYLINDER_COLUMN -> {
                val sides = 18
                val rings = 5
                val grid = Array(rings + 1) { IntArray(sides) }
                for (r in 0..rings) {
                    val vFrac = r.toFloat() / rings.toFloat()
                    val y = -0.85f + 1.70f * vFrac
                    val capFlare = if (r == 0 || r == rings) 1.18f else 1.0f - 0.08f * vFrac
                    for (s in 0 until sides) {
                        val a = (s.toFloat() / sides) * 2.0f * PI.toFloat()
                        val flute = 1.0f + 0.055f * cos(a * 8f)
                        val rad = 0.44f * capFlare * flute
                        grid[r][s] = addV(rad * cos(a), y, rad * sin(a))
                    }
                }
                for (r in 0 until rings) {
                    for (s in 0 until sides) {
                        val sn = (s + 1) % sides
                        addQuad(grid[r][s], grid[r][sn], grid[r + 1][sn], grid[r + 1][s])
                    }
                }
                val botC = addV(0f, -0.85f, 0f)
                val topC = addV(0f, 0.85f, 0f)
                for (s in 0 until sides) {
                    val sn = (s + 1) % sides
                    addTri(botC, grid[0][sn], grid[0][s])
                    addTri(topC, grid[rings][s], grid[rings][sn])
                }
            }
            ObjDesignElementKind.SPHERE_DOME -> {
                val uSteps = 18
                val vSteps = 10
                val grid = Array(vSteps + 1) { IntArray(uSteps) }
                for (v in 0..vSteps) {
                    val phi = (-0.5f + v.toFloat() / vSteps) * PI.toFloat()
                    val cp = cos(phi).coerceAtLeast(0.03f)
                    val sp = sin(phi)
                    for (u in 0 until uSteps) {
                        val th = (u.toFloat() / uSteps) * 2.0f * PI.toFloat()
                        grid[v][u] = addV(0.75f * cp * cos(th), 0.75f * sp, 0.75f * cp * sin(th))
                    }
                }
                for (v in 0 until vSteps) {
                    for (u in 0 until uSteps) {
                        val un = (u + 1) % uSteps
                        addQuad(grid[v][u], grid[v][un], grid[v + 1][un], grid[v + 1][u])
                    }
                }
            }
            ObjDesignElementKind.TORUS_ARCH -> {
                val majSegs = 22
                val minSegs = 10
                val majR = 0.68f
                val minR = 0.22f
                val grid = Array(majSegs) { IntArray(minSegs) }
                for (i in 0 until majSegs) {
                    val u = (i.toFloat() / majSegs) * 2.0f * PI.toFloat()
                    for (j in 0 until minSegs) {
                        val v = (j.toFloat() / minSegs) * 2.0f * PI.toFloat()
                        val r = majR + minR * cos(v)
                        grid[i][j] = addV(r * cos(u), minR * sin(v), r * sin(u))
                    }
                }
                for (i in 0 until majSegs) {
                    val inxt = (i + 1) % majSegs
                    for (j in 0 until minSegs) {
                        val jnxt = (j + 1) % minSegs
                        addQuad(grid[i][j], grid[inxt][j], grid[inxt][jnxt], grid[i][jnxt])
                    }
                }
            }
            ObjDesignElementKind.CONE_SPIRE -> {
                val sides = 8
                val baseRing = IntArray(sides)
                val shoulderRing = IntArray(sides)
                for (s in 0 until sides) {
                    val a = (s.toFloat() / sides) * 2.0f * PI.toFloat()
                    baseRing[s] = addV(0.46f * cos(a), -0.85f, 0.46f * sin(a))
                    shoulderRing[s] = addV(0.28f * cos(a), 0.42f, 0.28f * sin(a))
                }
                val bot = addV(0f, -0.85f, 0f)
                val apex = addV(0f, 0.98f, 0f)
                for (s in 0 until sides) {
                    val sn = (s + 1) % sides
                    addTri(bot, baseRing[sn], baseRing[s])
                    addQuad(baseRing[s], baseRing[sn], shoulderRing[sn], shoulderRing[s])
                    addTri(shoulderRing[s], shoulderRing[sn], apex)
                }
            }
            ObjDesignElementKind.LATHE_VESSEL -> {
                // Revolved hexagonal lantern / chalice housing
                val profR = floatArrayOf(0.04f, 0.44f, 0.34f, 0.56f, 0.62f, 0.42f, 0.52f, 0.16f, 0.03f)
                val profY = floatArrayOf(-0.82f, -0.82f, -0.56f, -0.22f, 0.24f, 0.48f, 0.62f, 0.86f, 0.96f)
                val sides = 12
                val grid = Array(profR.size) { IntArray(sides) }
                for (j in profR.indices) {
                    for (i in 0 until sides) {
                        val th = (i.toFloat() / sides) * 2.0f * PI.toFloat()
                        grid[j][i] = addV(profR[j] * cos(th), profY[j], profR[j] * sin(th))
                    }
                }
                for (j in 0 until profR.size - 1) {
                    for (i in 0 until sides) {
                        val inxt = (i + 1) % sides
                        addQuad(grid[j][i], grid[j][inxt], grid[j + 1][inxt], grid[j + 1][i])
                    }
                }
            }
            ObjDesignElementKind.EXTRUDED_STAR -> {
                val pts = 12
                val botRing = IntArray(pts)
                val topRing = IntArray(pts)
                for (k in 0 until pts) {
                    val a = (k.toFloat() / pts) * 2.0f * PI.toFloat()
                    val r = if (k % 2 == 0) 0.82f else 0.38f
                    botRing[k] = addV(r * cos(a), -0.18f, r * sin(a))
                    topRing[k] = addV(r * cos(a), 0.18f, r * sin(a))
                }
                val cBot = addV(0f, -0.18f, 0f)
                val cTop = addV(0f, 0.18f, 0f)
                for (k in 0 until pts) {
                    val kn = (k + 1) % pts
                    addTri(cBot, botRing[kn], botRing[k])
                    addTri(cTop, topRing[k], topRing[kn])
                    addQuad(botRing[k], botRing[kn], topRing[kn], topRing[k])
                }
            }
        }

        val vArr = FloatArray(vList.size) { vList[it] }
        val tArr = IntArray(tList.size) { tList[it] }
        return SenviaWavefrontObjIo.buildMeshFromRaw(title, vArr, tArr, normalize = true)
    }

    fun appendElementToMesh(
        base: WavefrontObjMesh,
        kind: ObjDesignElementKind,
        offsetX: Float,
        offsetY: Float,
        offsetZ: Float,
        elementScale: Float = 0.42f,
    ): WavefrontObjMesh {
        val elem = buildDesignElementMesh(kind.label, kind, 0f, 0f, 0f, 1.0f)
        val baseV = base.vertexCount
        val elemV = elem.vertexCount
        val mergedVerts = FloatArray((baseV + elemV) * 3)
        System.arraycopy(base.verticesXYZ, 0, mergedVerts, 0, base.verticesXYZ.size)
        for (i in 0 until elemV) {
            mergedVerts[(baseV + i) * 3] = elem.verticesXYZ[i * 3] * elementScale + offsetX
            mergedVerts[(baseV + i) * 3 + 1] = elem.verticesXYZ[i * 3 + 1] * elementScale + offsetY
            mergedVerts[(baseV + i) * 3 + 2] = elem.verticesXYZ[i * 3 + 2] * elementScale + offsetZ
        }
        val mergedTris = IntArray(base.triIndices.size + elem.triIndices.size)
        System.arraycopy(base.triIndices, 0, mergedTris, 0, base.triIndices.size)
        val tBase = base.triIndices.size
        for (k in elem.triIndices.indices) {
            mergedTris[tBase + k] = elem.triIndices[k] + baseV
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(
            title = "${base.title}+${kind.name.lowercase(Locale.US).take(5)}",
            verts = mergedVerts,
            tris = mergedTris,
            normalize = true,
        )
    }

    fun applyRemodelOperation(mesh: WavefrontObjMesh, op: ObjRemodelOperation, intensity: Float = 1.0f): WavefrontObjMesh {
        val vCount = mesh.vertexCount
        val tCount = mesh.triangleCount
        val srcV = mesh.verticesXYZ
        val srcT = mesh.triIndices

        when (op) {
            ObjRemodelOperation.SCALE_WIDE_X -> {
                val outV = srcV.clone()
                val sx = 1.0f + 0.24f * intensity
                for (i in 0 until vCount) outV[i * 3] *= sx
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.SCALE_TALL_Y -> {
                val outV = srcV.clone()
                val sy = 1.0f + 0.24f * intensity
                for (i in 0 until vCount) outV[i * 3 + 1] *= sy
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.SCALE_DEEP_Z -> {
                val outV = srcV.clone()
                val sz = 1.0f + 0.24f * intensity
                for (i in 0 until vCount) outV[i * 3 + 2] *= sz
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.TAPER_APEX -> {
                val outV = srcV.clone()
                for (i in 0 until vCount) {
                    val y = outV[i * 3 + 1].coerceIn(-1f, 1f)
                    val factor = (1.0f - 0.34f * intensity * (0.5f * (y + 1.0f))).coerceIn(0.22f, 1.65f)
                    outV[i * 3] *= factor
                    outV[i * 3 + 2] *= factor
                }
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.TWIST_HELIX -> {
                val outV = srcV.clone()
                val twistRate = 0.72f * intensity
                for (i in 0 until vCount) {
                    val x = outV[i * 3]
                    val y = outV[i * 3 + 1]
                    val z = outV[i * 3 + 2]
                    val ang = y * twistRate
                    val ca = cos(ang); val sa = sin(ang)
                    outV[i * 3] = x * ca - z * sa
                    outV[i * 3 + 2] = x * sa + z * ca
                }
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.ARCH_BEND -> {
                val outV = srcV.clone()
                val bendAmp = 0.28f * intensity
                for (i in 0 until vCount) {
                    val x = outV[i * 3]
                    val z = outV[i * 3 + 2]
                    outV[i * 3 + 1] += bendAmp * (1.0f - x * x - 0.35f * z * z)
                }
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.LAPLACIAN_SMOOTH -> {
                val sumX = FloatArray(vCount)
                val sumY = FloatArray(vCount)
                val sumZ = FloatArray(vCount)
                val deg = IntArray(vCount)
                val ePairs = mesh.edgeVertPairs
                for (e in 0 until mesh.edgeCount) {
                    val a = ePairs[e * 2]
                    val b = ePairs[e * 2 + 1]
                    sumX[a] += srcV[b * 3]; sumY[a] += srcV[b * 3 + 1]; sumZ[a] += srcV[b * 3 + 2]; deg[a]++
                    sumX[b] += srcV[a * 3]; sumY[b] += srcV[a * 3 + 1]; sumZ[b] += srcV[a * 3 + 2]; deg[b]++
                }
                val alpha = (0.38f * intensity).coerceIn(0.10f, 0.75f)
                val outV = srcV.clone()
                for (i in 0 until vCount) {
                    if (deg[i] > 0) {
                        val inv = 1.0f / deg[i].toFloat()
                        outV[i * 3] = srcV[i * 3] * (1f - alpha) + (sumX[i] * inv) * alpha
                        outV[i * 3 + 1] = srcV[i * 3 + 1] * (1f - alpha) + (sumY[i] * inv) * alpha
                        outV[i * 3 + 2] = srcV[i * 3 + 2] * (1f - alpha) + (sumZ[i] * inv) * alpha
                    }
                }
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.NORMAL_INFLATE -> {
                val vnx = FloatArray(vCount)
                val vny = FloatArray(vCount)
                val vnz = FloatArray(vCount)
                val fn = mesh.faceNormalsXYZ
                for (t in 0 until tCount) {
                    val i0 = srcT[t * 3]; val i1 = srcT[t * 3 + 1]; val i2 = srcT[t * 3 + 2]
                    val nx = fn[t * 3]; val ny = fn[t * 3 + 1]; val nz = fn[t * 3 + 2]
                    vnx[i0] += nx; vny[i0] += ny; vnz[i0] += nz
                    vnx[i1] += nx; vny[i1] += ny; vnz[i1] += nz
                    vnx[i2] += nx; vny[i2] += ny; vnz[i2] += nz
                }
                val disp = 0.085f * intensity
                val outV = srcV.clone()
                for (i in 0 until vCount) {
                    val len = sqrt(vnx[i] * vnx[i] + vny[i] * vny[i] + vnz[i] * vnz[i])
                    if (len > 1e-5f) {
                        outV[i * 3] += (vnx[i] / len) * disp
                        outV[i * 3 + 1] += (vny[i] / len) * disp
                        outV[i * 3 + 2] += (vnz[i] / len) * disp
                    }
                }
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, srcT.clone(), normalize = true)
            }
            ObjRemodelOperation.SUBDIVIDE_REFINE -> {
                if (tCount * 4 > MAX_REMODEL_TRIS) {
                    // Already dense: perform gentle organic smoothing instead so mobile 60 FPS stays locked
                    return applyRemodelOperation(mesh, ObjRemodelOperation.LAPLACIAN_SMOOTH, 0.65f)
                }
                val vOut = ArrayList<Float>((vCount + mesh.edgeCount) * 3)
                for (f in srcV) vOut.add(f)
                val midCache = HashMap<Long, Int>(mesh.edgeCount * 2)
                fun midpoint(u: Int, w: Int): Int {
                    val a = min(u, w); val b = max(u, w)
                    val key = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
                    val hit = midCache[key]
                    if (hit != null) return hit
                    val idx = vOut.size / 3
                    vOut.add(0.5f * (srcV[a * 3] + srcV[b * 3]))
                    vOut.add(0.5f * (srcV[a * 3 + 1] + srcV[b * 3 + 1]))
                    vOut.add(0.5f * (srcV[a * 3 + 2] + srcV[b * 3 + 2]))
                    midCache[key] = idx
                    return idx
                }
                val tOut = IntArray(tCount * 12)
                var dst = 0
                for (t in 0 until tCount) {
                    val i0 = srcT[t * 3]; val i1 = srcT[t * 3 + 1]; val i2 = srcT[t * 3 + 2]
                    val m01 = midpoint(i0, i1)
                    val m12 = midpoint(i1, i2)
                    val m20 = midpoint(i2, i0)
                    tOut[dst++] = i0; tOut[dst++] = m01; tOut[dst++] = m20
                    tOut[dst++] = i1; tOut[dst++] = m12; tOut[dst++] = m01
                    tOut[dst++] = i2; tOut[dst++] = m20; tOut[dst++] = m12
                    tOut[dst++] = m01; tOut[dst++] = m12; tOut[dst++] = m20
                }
                val vArr = FloatArray(vOut.size) { vOut[it] }
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, vArr, tOut, normalize = true)
            }
            ObjRemodelOperation.MIRROR_SYMMETRY -> {
                if (tCount * 2 > MAX_REMODEL_TRIS) return mesh
                val outV = FloatArray(vCount * 6)
                System.arraycopy(srcV, 0, outV, 0, srcV.size)
                for (i in 0 until vCount) {
                    outV[(vCount + i) * 3] = -srcV[i * 3]
                    outV[(vCount + i) * 3 + 1] = srcV[i * 3 + 1]
                    outV[(vCount + i) * 3 + 2] = srcV[i * 3 + 2]
                }
                val outT = IntArray(srcT.size * 2)
                System.arraycopy(srcT, 0, outT, 0, srcT.size)
                for (t in 0 until tCount) {
                    // Reverse winding on mirrored half so outward surface normals stay consistent!
                    outT[srcT.size + t * 3] = srcT[t * 3] + vCount
                    outT[srcT.size + t * 3 + 1] = srcT[t * 3 + 2] + vCount
                    outT[srcT.size + t * 3 + 2] = srcT[t * 3 + 1] + vCount
                }
                return SenviaWavefrontObjIo.buildMeshFromRaw(mesh.title, outV, outT, normalize = true)
            }
            ObjRemodelOperation.FACET_DECIMATE -> {
                if (tCount <= 24) return mesh
                // Vertex-grid clustering decimation preserving watertight silhouette structure
                val gridN = 14f
                val cellToNewV = HashMap<Int, Int>(vCount)
                val newVerts = ArrayList<Float>(vCount * 2)
                val remap = IntArray(vCount)
                for (i in 0 until vCount) {
                    val x = srcV[i * 3]; val y = srcV[i * 3 + 1]; val z = srcV[i * 3 + 2]
                    val gx = ((x + 1.2f) * gridN).roundToInt().coerceIn(0, 63)
                    val gy = ((y + 1.2f) * gridN).roundToInt().coerceIn(0, 63)
                    val gz = ((z + 1.2f) * gridN).roundToInt().coerceIn(0, 63)
                    val key = (gx shl 12) or (gy shl 6) or gz
                    val existing = cellToNewV[key]
                    if (existing != null) {
                        remap[i] = existing
                    } else {
                        val idx = newVerts.size / 3
                        newVerts.add(x); newVerts.add(y); newVerts.add(z)
                        cellToNewV[key] = idx
                        remap[i] = idx
                    }
                }
                val keptTris = ArrayList<Int>(srcT.size)
                for (t in 0 until tCount) {
                    val a = remap[srcT[t * 3]]
                    val b = remap[srcT[t * 3 + 1]]
                    val c = remap[srcT[t * 3 + 2]]
                    if (a != b && b != c && a != c) {
                        keptTris.add(a); keptTris.add(b); keptTris.add(c)
                    }
                }
                if (keptTris.size < 12) return mesh
                return SenviaWavefrontObjIo.buildMeshFromRaw(
                    mesh.title,
                    FloatArray(newVerts.size) { newVerts[it] },
                    IntArray(keptTris.size) { keptTris[it] },
                    normalize = true,
                )
            }
        }
    }
}

/**
 * Live Bridge between the 3D Wavefront `.OBJ` CAD Studio and Sanctuary Grove's Articulated Animals & Interactive 3D Props!
 */
object SenviaGroveObjStudioBridge {
    private val animalProfiles = HashMap<EditableGroveSpecies, GroveAnimalRemodelProfile>()
    val interactiveProps = ArrayList<GroveInteractiveObjProp>(24)
    val activeSimAssets: java.util.concurrent.ConcurrentHashMap<CadSimHotSwapTarget, CompiledCadPhysicsAsset> =
        java.util.concurrent.ConcurrentHashMap()
    @Volatile var lastCompiledAsset: CompiledCadPhysicsAsset? = null

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)
    private val triPath = Path()
    private val scrX = FloatArray(3200)
    private val scrY = FloatArray(3200)
    private val scrDepth = FloatArray(3200)
    private val triOrder = IntArray(5600)
    private val triCamDepth = FloatArray(5600)

    fun activeAssetFor(target: CadSimHotSwapTarget): CompiledCadPhysicsAsset? = activeSimAssets[target]

    fun clearCompiledAssetForSim(target: CadSimHotSwapTarget) {
        activeSimAssets.remove(target)
    }

    /**
     * Phase 2 Live Hot-Swap Bridge: saves `<asset>.obj` + `<asset>.physics.json` to `Senvia/CAD/Compiled/`,
     * registers the compiled rigid-body physics asset for the selected target environment, and if targeting
     * Sanctuary Grove also spawns it live in front of the Steward with full compiled mass/inertia/material physics!
     */
    fun deployCompiledAssetToSim(
        context: Context,
        target: CadSimHotSwapTarget,
        asset: CompiledCadPhysicsAsset,
    ): File? {
        activeSimAssets[target] = asset
        lastCompiledAsset = asset
        val savedJson = runCatching {
            val dir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/Compiled").apply { mkdirs() }
            val safe = asset.assetId.replace(Regex("[^A-Za-z0-9_]+"), "_")
            File(dir, "$safe.obj").writeText(SenviaWavefrontObjIo.exportToWavefrontObjString(asset.mesh), StandardCharsets.UTF_8)
            val metaFile = File(dir, "$safe.physics.json")
            metaFile.writeText(asset.toJson().toString(2), StandardCharsets.UTF_8)
            metaFile
        }.getOrNull()

        if (target == CadSimHotSwapTarget.SANCTUARY_GROVE) {
            val sim = GroveSimulationHub.simulation
            val beh = when {
                asset.material.thermalConductivityWmK > 90f -> GroveInteractiveObjBehavior.LANTERN_BEACON
                asset.netBuoyancyRatio > 1.0f -> GroveInteractiveObjBehavior.RAIN_CATCHER_BASIN
                asset.aspectRatio > 3.2f -> GroveInteractiveObjBehavior.WIND_VANE_TURBINE
                else -> GroveInteractiveObjBehavior.INSCRIBED_LORE_OBELISK
            }
            val prop = placeInteractiveObjInGrove(
                context = context,
                sim = sim,
                mesh = asset.mesh,
                behavior = beh,
                scaleMeters = asset.scaleMeters.coerceIn(0.35f, 3.2f),
                primaryArgb = asset.material.previewArgb,
                customInscription = "${asset.title} • ${asset.material.name} • ${String.format(Locale.US, "%.1f kg", asset.massKg)}",
            )
            prop.compiledPhysics = asset
        }
        return savedJson
    }

    /**
     * Universal 60 FPS Software-3D+ renderer for a hot-swapped `CompiledCadPhysicsAsset` inside any
     * simulator (Flight, Driving, MechWarrior, Undersea Reef, Space) using an arbitrary orthonormal body basis
     * `(right, up, fwd)` and caller-provided 3D-to-screen projection callback.
     */
    fun drawCompiledAssetIn3DFrame(
        canvas: Canvas,
        asset: CompiledCadPhysicsAsset,
        worldX: Float,
        worldY: Float,
        worldZ: Float,
        rightX: Float, rightY: Float, rightZ: Float,
        upX: Float, upY: Float, upZ: Float,
        fwdX: Float, fwdY: Float, fwdZ: Float,
        renderScaleOverride: Float,
        lightDirX: Float, lightDirY: Float, lightDirZ: Float,
        fillPaint: Paint,
        linePaint: Paint,
        projectFn: (Float, Float, Float, FloatArray) -> Boolean,
    ) {
        val mesh = asset.mesh
        val vCount = min(mesh.vertexCount, scrX.size)
        val tCount = min(mesh.triangleCount, triOrder.size)
        if (vCount <= 0 || tCount <= 0) return

        val verts = mesh.verticesXYZ
        val sc = renderScaleOverride.coerceAtLeast(0.05f)
        for (i in 0 until vCount) {
            val lx = verts[i * 3] * sc
            val ly = verts[i * 3 + 1] * sc
            val lz = verts[i * 3 + 2] * sc
            val wx = worldX + rightX * lx + upX * ly + fwdX * lz
            val wy = worldY + rightY * lx + upY * ly + fwdY * lz
            val wz = worldZ + rightZ * lx + upZ * ly + fwdZ * lz
            val ok = projectFn(wx, wy, wz, p0)
            if (ok && p0[3] > 0.25f) {
                scrX[i] = p0[0]
                scrY[i] = p0[1]
                scrDepth[i] = p0[3]
            } else {
                scrDepth[i] = -1f
            }
        }

        val tris = mesh.triIndices
        val fNorms = mesh.faceNormalsXYZ
        var visCount = 0
        for (t in 0 until tCount) {
            val a = tris[t * 3]; val b = tris[t * 3 + 1]; val c = tris[t * 3 + 2]
            if (a >= vCount || b >= vCount || c >= vCount) continue
            val da = scrDepth[a]; val db = scrDepth[b]; val dc = scrDepth[c]
            if (da <= 0.25f || db <= 0.25f || dc <= 0.25f) continue
            triOrder[visCount] = t
            triCamDepth[visCount] = (da + db + dc) / 3.0f
            visCount++
        }
        if (visCount == 0) return

        for (i in 1 until visCount) {
            val keyT = triOrder[i]
            val keyD = triCamDepth[i]
            var j = i - 1
            while (j >= 0 && triCamDepth[j] < keyD) {
                triOrder[j + 1] = triOrder[j]
                triCamDepth[j + 1] = triCamDepth[j]
                j--
            }
            triOrder[j + 1] = keyT
            triCamDepth[j + 1] = keyD
        }

        val baseArgb = asset.material.previewArgb
        val baseR = (baseArgb ushr 16) and 0xFF
        val baseG = (baseArgb ushr 8) and 0xFF
        val baseB = baseArgb and 0xFF

        fillPaint.shader = null
        fillPaint.style = Paint.Style.FILL
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 0.85f
        linePaint.color = Color.argb(95, (baseR * 0.45f).toInt(), (baseG * 0.45f).toInt(), (baseB * 0.45f).toInt())

        for (k in 0 until visCount) {
            val t = triOrder[k]
            val a = tris[t * 3]; val b = tris[t * 3 + 1]; val c = tris[t * 3 + 2]
            val lnx = fNorms[t * 3]; val lny = fNorms[t * 3 + 1]; val lnz = fNorms[t * 3 + 2]
            val wnx = rightX * lnx + upX * lny + fwdX * lnz
            val wny = rightY * lnx + upY * lny + fwdY * lnz
            val wnz = rightZ * lnx + upZ * lny + fwdZ * lnz
            val ndl = (wnx * lightDirX + wny * lightDirY + wnz * lightDirZ).coerceIn(-0.25f, 1.0f)
            val shade = (0.42f + 0.58f * max(0f, ndl) + 0.14f * max(0f, wny)).coerceIn(0.24f, 1.18f)
            fillPaint.color = Color.argb(
                242,
                (baseR * shade).toInt().coerceIn(0, 255),
                (baseG * shade).toInt().coerceIn(0, 255),
                (baseB * shade).toInt().coerceIn(0, 255),
            )
            triPath.reset()
            triPath.moveTo(scrX[a], scrY[a])
            triPath.lineTo(scrX[b], scrY[b])
            triPath.lineTo(scrX[c], scrY[c])
            triPath.close()
            canvas.drawPath(triPath, fillPaint)
            canvas.drawPath(triPath, linePaint)
        }
    }

    fun findSpeciesForGraph(ag: AnimalStructuralGraph): EditableGroveSpecies? {
        val sid = ag.species.speciesId.lowercase(Locale.US)
        return EditableGroveSpecies.values().firstOrNull { sid.contains(it.speciesKey) }
    }

    fun profileForGraph(ag: AnimalStructuralGraph): GroveAnimalRemodelProfile? {
        val sp = findSpeciesForGraph(ag) ?: return null
        return animalProfiles[sp]
    }

    fun activeRemodelCount(): Int = animalProfiles.size

    /**
     * Converts a live Sanctuary Grove `AnimalStructuralGraph` into an editable 3D `WavefrontObjMesh`
     * aligned in canonical animal body space (`+Z` cranial forward, `+Y` dorsal up, `+X` right flank).
     */
    /**
     * Materializes standalone closed-manifold Wavefront `.obj` files for ALL 16 Sanctuary & Reef animal species
     * onto `Senvia/CAD/Animals/<species>.obj` so every animal has a real `.obj` file on disk ready for browsing/editing.
     */
    const val CAD_LIBRARY_BUILD_STAMP: String = "stage136_kernelcad_hd_v2"

    fun sortedSpeciesCatalog(): List<EditableGroveSpecies> =
        EditableGroveSpecies.values().sortedBy { it.label.lowercase(Locale.US) }

    fun ensureAllAnimalObjFilesSaved(context: Context, forceRebuild: Boolean = false): File {
        val animalsDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/Animals").apply { this.mkdirs() }
        val stampFile = File(animalsDir, ".senvia_model_build_stamp")
        val stampMatches = stampFile.isFile && stampFile.readText(StandardCharsets.UTF_8).trim() == CAD_LIBRARY_BUILD_STAMP
        val doRebuildAll = forceRebuild || !stampMatches
        for (sp in sortedSpeciesCatalog()) {
            val f = File(animalsDir, sp.objFileName)
            val cc0Info = GroveCc0ArticulatedFaunaMeshes.meshForSpeciesId(sp.speciesKey)
            val needsRefresh = doRebuildAll || !f.isFile || f.length() < 128L || (cc0Info != null && !f.readText(StandardCharsets.UTF_8).contains("CC0 1.0"))
            if (needsRefresh) {
                runCatching {
                    val mesh = buildStandaloneSpeciesObjMesh(sp)
                    val header = if (cc0Info != null) {
                        "# CC0 1.0 Open-Source 3D Model (${CAD_LIBRARY_BUILD_STAMP}): ${cc0Info.attributionLine}\n# Source: ${cc0Info.sourceUrl}\n# License: https://creativecommons.org/publicdomain/zero/1.0/\n"
                    } else "# SenviaOS Procedural Model (${CAD_LIBRARY_BUILD_STAMP})\n"
                    f.writeText(header + SenviaWavefrontObjIo.exportToWavefrontObjString(mesh), StandardCharsets.UTF_8)
                }
            }
        }
        runCatching { stampFile.writeText(CAD_LIBRARY_BUILD_STAMP, StandardCharsets.UTF_8) }
        return animalsDir
    }

    /** Sorts and refreshes GroveProp baseline manifests & returns deterministically sorted `.obj` prop files. */
    fun ensureAllGrovePropsSaved(context: Context, forceRebuild: Boolean = false): List<File> {
        val propDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/GroveProps").apply { this.mkdirs() }
        val stampFile = File(propDir, ".senvia_model_build_stamp")
        val stampMatches = stampFile.isFile && stampFile.readText(StandardCharsets.UTF_8).trim() == CAD_LIBRARY_BUILD_STAMP
        if (forceRebuild || !stampMatches) {
            for (prop in interactiveProps) {
                val safeId = prop.propId.replace(Regex("[^A-Za-z0-9_]+"), "_")
                runCatching {
                    File(propDir, "$safeId.obj").writeText(
                        "# SenviaOS GroveProp (${CAD_LIBRARY_BUILD_STAMP})\n" +
                            SenviaWavefrontObjIo.exportToWavefrontObjString(prop.mesh),
                        StandardCharsets.UTF_8,
                    )
                }
            }
            runCatching { stampFile.writeText(CAD_LIBRARY_BUILD_STAMP, StandardCharsets.UTF_8) }
        }
        return propDir.listFiles { f -> f.isFile && f.extension.equals("obj", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase(Locale.US) }
            ?: emptyList()
    }

    /**
     * Builds a 3D `WavefrontObjMesh` for any of the 16 Sanctuary & Reef species — returning the real
     * open-source CC0 1.0 3D mesh (`PixelMannen` Fox, `kernelCAD` Deer, Rabbit, Turtle, Heron, Raven, Frog)
     * whenever available!
     */
    fun buildStandaloneSpeciesObjMesh(species: EditableGroveSpecies): WavefrontObjMesh {
        val cc0Pair = GroveCc0ArticulatedFaunaMeshes.extractRestPoseCadVertsAndTris(species.speciesKey)
        if (cc0Pair != null) {
            return SenviaWavefrontObjIo.buildMeshFromRaw(
                title = "${species.label} (CC0 1.0)",
                verts = cc0Pair.first,
                tris = cc0Pair.second,
                normalize = true,
            )
        }
        val vList = ArrayList<Float>(1800)
        val tList = ArrayList<Int>(3600)

        fun addV(x: Float, y: Float, z: Float): Int {
            val idx = vList.size / 3
            vList.add(x); vList.add(y); vList.add(z)
            return idx
        }
        fun addTri(a: Int, b: Int, c: Int) {
            if (a != b && b != c && a != c) {
                tList.add(a); tList.add(b); tList.add(c)
            }
        }
        fun addQuad(a: Int, b: Int, c: Int, d: Int) {
            addTri(a, b, c); addTri(a, c, d)
        }

        fun addCappedTube(
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            r0: Float, r1: Float,
            sides: Int = 8,
            flatYScale: Float = 1.0f,
            flatXScale: Float = 1.0f,
        ) {
            val ux = bx - ax; val uy = by - ay; val uz = bz - az
            val len = sqrt(ux * ux + uy * uy + uz * uz)
            if (len < 1e-4f) return
            val dx = ux / len; val dy = uy / len; val dz = uz / len
            var refX = 0f; var refY = 1f; var refZ = 0f
            if (abs(dy) > 0.88f) { refX = 1f; refY = 0f; refZ = 0f }
            var n1x = dy * refZ - dz * refY
            var n1y = dz * refX - dx * refZ
            var n1z = dx * refY - dy * refX
            val n1L = sqrt(n1x * n1x + n1y * n1y + n1z * n1z).coerceAtLeast(1e-5f)
            n1x /= n1L; n1y /= n1L; n1z /= n1L
            val n2x = dy * n1z - dz * n1y
            val n2y = dz * n1x - dx * n1z
            val n2z = dx * n1y - dy * n1x

            val ring0 = IntArray(sides)
            val ringM = IntArray(sides)
            val ring1 = IntArray(sides)
            val mx = 0.5f * (ax + bx); val my = 0.5f * (ay + by); val mz = 0.5f * (az + bz)
            val rMid = 0.54f * (r0 + r1)
            for (s in 0 until sides) {
                val th = (s.toFloat() / sides) * 2.0f * PI.toFloat()
                val ct = cos(th) * flatXScale
                val st = sin(th) * flatYScale
                val ox = n1x * ct + n2x * st
                val oy = n1y * ct + n2y * st
                val oz = n1z * ct + n2z * st
                ring0[s] = addV(ax + ox * r0, ay + oy * r0, az + oz * r0)
                ringM[s] = addV(mx + ox * rMid, my + oy * rMid, mz + oz * rMid)
                ring1[s] = addV(bx + ox * r1, by + oy * r1, bz + oz * r1)
            }
            for (s in 0 until sides) {
                val sn = (s + 1) % sides
                addQuad(ring0[s], ring0[sn], ringM[sn], ringM[s])
                addQuad(ringM[s], ringM[sn], ring1[sn], ring1[s])
            }
            val c0 = addV(ax - dx * r0 * 0.35f, ay - dy * r0 * 0.35f, az - dz * r0 * 0.35f)
            val c1 = addV(bx + dx * r1 * 0.35f, by + dy * r1 * 0.35f, bz + dz * r1 * 0.35f)
            for (s in 0 until sides) {
                val sn = (s + 1) % sides
                addTri(c0, ring0[sn], ring0[s])
                addTri(c1, ring1[s], ring1[sn])
            }
        }

        when (species) {
            EditableGroveSpecies.GIANT_MANTA_RAY -> {
                val spanN = 13
                val chordN = 6
                val dGrid = Array(spanN) { IntArray(chordN) }
                val vGrid = Array(spanN) { IntArray(chordN) }
                for (si in 0 until spanN) {
                    val etaS = (si - 6) / 6.0f
                    val eta = abs(etaS)
                    val lat = etaS * 1.15f
                    val leF = 0.64f * (1.0f - 0.78f * eta) - 0.22f * eta * eta
                    val teF = -0.72f * (1.0f - 0.72f * eta) - 0.24f * eta
                    val chord = (leF - teF).coerceAtLeast(0.09f)
                    val thick = (0.14f * kotlin.math.exp(-eta * eta * 5.0f) + 0.048f * (1.0f - eta * 0.82f)).coerceAtLeast(0.010f)
                    for (ci in 0 until chordN) {
                        val xc = ci.toFloat() / (chordN - 1).toFloat()
                        val fz = leF - xc * chord
                        val arch = sin(sqrt(xc.coerceIn(0f, 1f)) * PI.toFloat())
                        val camber = 0.024f * sin(xc * PI.toFloat()) * (1.0f - 0.4f * eta)
                        dGrid[si][ci] = addV(lat, camber + thick * arch * 1.08f, fz)
                        vGrid[si][ci] = addV(lat, camber - thick * arch * 0.78f, fz)
                    }
                }
                for (si in 0 until spanN - 1) {
                    for (ci in 0 until chordN - 1) {
                        addQuad(dGrid[si][ci], dGrid[si + 1][ci], dGrid[si + 1][ci + 1], dGrid[si][ci + 1])
                        addQuad(vGrid[si][ci], vGrid[si][ci + 1], vGrid[si + 1][ci + 1], vGrid[si + 1][ci])
                    }
                    addQuad(dGrid[si][0], vGrid[si][0], vGrid[si + 1][0], dGrid[si + 1][0])
                    addQuad(dGrid[si][chordN - 1], dGrid[si + 1][chordN - 1], vGrid[si + 1][chordN - 1], vGrid[si][chordN - 1])
                }
                for (ci in 0 until chordN - 1) {
                    addQuad(dGrid[0][ci], dGrid[0][ci + 1], vGrid[0][ci + 1], vGrid[0][ci])
                    addQuad(dGrid[spanN - 1][ci], vGrid[spanN - 1][ci], vGrid[spanN - 1][ci + 1], dGrid[spanN - 1][ci + 1])
                }
                // 3D Cephalic Horns + Dorsal Fin + Whip Tail
                addCappedTube(-0.18f, -0.01f, 0.56f, -0.16f, -0.02f, 0.96f, 0.055f, 0.018f, 6, 0.75f)
                addCappedTube(0.18f, -0.01f, 0.56f, 0.16f, -0.02f, 0.96f, 0.055f, 0.018f, 6, 0.75f)
                addCappedTube(0f, 0.05f, -0.58f, 0f, 0.16f, -0.68f, 0.040f, 0.012f, 6, 0.55f)
                addCappedTube(0f, 0.01f, -0.68f, 0f, -0.03f, -1.78f, 0.036f, 0.006f, 6, 1.0f)
            }
            EditableGroveSpecies.SITKA_DEER, EditableGroveSpecies.CASCADE_FOX, EditableGroveSpecies.MEADOW_BUNNY -> {
                val isBunny = (species == EditableGroveSpecies.MEADOW_BUNNY)
                val isFox = (species == EditableGroveSpecies.CASCADE_FOX)
                val bodyLen = if (isBunny) 0.42f else if (isFox) 0.68f else 0.92f
                val bodyR = if (isBunny) 0.16f else if (isFox) 0.15f else 0.21f
                val legH = if (isBunny) 0.22f else if (isFox) 0.36f else 0.62f
                addCappedTube(0f, legH, -bodyLen * 0.48f, 0f, legH + 0.03f, bodyLen * 0.48f, bodyR * 0.95f, bodyR, 10, 1.12f)
                val neckTopY = legH + (if (isBunny) 0.14f else if (isFox) 0.20f else 0.38f)
                addCappedTube(0f, legH + 0.05f, bodyLen * 0.44f, 0f, neckTopY, bodyLen * 0.64f, bodyR * 0.58f, bodyR * 0.42f, 8)
                addCappedTube(0f, neckTopY, bodyLen * 0.62f, 0f, neckTopY - 0.03f, bodyLen * 0.86f, bodyR * 0.44f, bodyR * 0.24f, 8)
                // Ears (& branched antlers for Sitka Deer)
                val earLen = if (isBunny) 0.26f else 0.13f
                for (s in intArrayOf(-1, 1)) {
                    addCappedTube(s * 0.06f, neckTopY + 0.04f, bodyLen * 0.66f, s * 0.11f, neckTopY + 0.04f + earLen, bodyLen * 0.62f, 0.032f, 0.012f, 6, 0.45f)
                    if (!isBunny && !isFox) {
                        addCappedTube(s * 0.05f, neckTopY + 0.06f, bodyLen * 0.68f, s * 0.20f, neckTopY + 0.30f, bodyLen * 0.64f, 0.022f, 0.010f, 6)
                        addCappedTube(s * 0.13f, neckTopY + 0.19f, bodyLen * 0.66f, s * 0.22f, neckTopY + 0.28f, bodyLen * 0.78f, 0.016f, 0.008f, 6)
                    }
                    // 4 Articulated 2-segment legs
                    val hipX = s * bodyR * 0.68f
                    addCappedTube(hipX, legH, bodyLen * 0.34f, hipX, legH * 0.5f, bodyLen * 0.36f, bodyR * 0.28f, bodyR * 0.20f, 7)
                    addCappedTube(hipX, legH * 0.5f, bodyLen * 0.36f, hipX, 0f, bodyLen * 0.35f, bodyR * 0.20f, bodyR * 0.15f, 7)
                    addCappedTube(hipX, legH, -bodyLen * 0.34f, hipX, legH * 0.48f, -bodyLen * 0.38f, bodyR * 0.32f, bodyR * 0.22f, 7)
                    addCappedTube(hipX, legH * 0.48f, -bodyLen * 0.38f, hipX, 0f, -bodyLen * 0.33f, bodyR * 0.22f, bodyR * 0.16f, 7)
                }
                val tailEndZ = if (isFox) -bodyLen * 1.05f else -bodyLen * 0.66f
                val tailR = if (isFox) bodyR * 0.48f else bodyR * 0.26f
                addCappedTube(0f, legH + 0.04f, -bodyLen * 0.48f, 0f, legH - (if (isFox) 0.12f else -0.05f), tailEndZ, tailR, tailR * 0.35f, 8)
            }
            EditableGroveSpecies.CAIRN_RAVEN, EditableGroveSpecies.POND_HERON, EditableGroveSpecies.RUFOUS_HUMMINGBIRD -> {
                val isHeron = (species == EditableGroveSpecies.POND_HERON)
                val isHum = (species == EditableGroveSpecies.RUFOUS_HUMMINGBIRD)
                val legTop = if (isHeron) 0.56f else 0.18f
                val bodyR = if (isHum) 0.11f else 0.17f
                addCappedTube(0f, legTop, -0.26f, 0f, legTop + 0.08f, 0.26f, bodyR * 0.82f, bodyR, 10)
                if (isHeron) {
                    addCappedTube(0f, legTop + 0.10f, 0.24f, 0f, legTop + 0.34f, 0.18f, 0.055f, 0.045f, 8)
                    addCappedTube(0f, legTop + 0.34f, 0.18f, 0f, legTop + 0.52f, 0.34f, 0.045f, 0.042f, 8)
                    addCappedTube(0f, legTop + 0.52f, 0.34f, 0f, legTop + 0.48f, 0.62f, 0.036f, 0.008f, 7)
                } else {
                    val beakZ = if (isHum) 0.66f else 0.52f
                    addCappedTube(0f, legTop + 0.11f, 0.24f, 0f, legTop + 0.18f, 0.36f, bodyR * 0.68f, bodyR * 0.56f, 8)
                    addCappedTube(0f, legTop + 0.18f, 0.36f, 0f, legTop + 0.17f, beakZ, if (isHum) 0.018f else 0.038f, 0.006f, 6)
                }
                val wingSpan = if (isHeron) 0.92f else if (isHum) 0.54f else 0.72f
                for (s in intArrayOf(-1, 1)) {
                    addCappedTube(s * bodyR * 0.7f, legTop + 0.09f, 0.06f, s * wingSpan * 0.55f, legTop + 0.16f, 0.02f, 0.095f, 0.075f, 8, 0.24f)
                    addCappedTube(s * wingSpan * 0.55f, legTop + 0.16f, 0.02f, s * wingSpan, legTop + 0.12f, -0.14f, 0.075f, 0.022f, 8, 0.20f)
                    addCappedTube(s * 0.06f, legTop, -0.02f, s * 0.06f, 0f, 0.01f, 0.022f, 0.014f, 6)
                }
                addCappedTube(0f, legTop + 0.02f, -0.25f, 0f, legTop - 0.02f, -0.52f, 0.095f, 0.14f, 8, 0.22f)
            }
            EditableGroveSpecies.POND_TURTLE, EditableGroveSpecies.GREEN_SEA_TURTLE -> {
                val isSea = (species == EditableGroveSpecies.GREEN_SEA_TURTLE)
                addCappedTube(0f, 0.14f, -0.44f, 0f, 0.16f, 0.44f, 0.34f, 0.32f, 12, 0.56f)
                addCappedTube(0f, 0.15f, 0.42f, 0f, 0.19f, 0.66f, 0.10f, 0.085f, 8)
                addCappedTube(0f, 0.12f, -0.42f, 0f, 0.09f, -0.58f, 0.055f, 0.015f, 6)
                for (s in intArrayOf(-1, 1)) {
                    if (isSea) {
                        addCappedTube(s * 0.28f, 0.12f, 0.24f, s * 0.82f, 0.06f, -0.06f, 0.11f, 0.032f, 8, 0.22f)
                        addCappedTube(s * 0.22f, 0.10f, -0.34f, s * 0.46f, 0.05f, -0.56f, 0.08f, 0.028f, 8, 0.24f)
                    } else {
                        addCappedTube(s * 0.28f, 0.12f, 0.24f, s * 0.40f, 0.0f, 0.32f, 0.068f, 0.048f, 7)
                        addCappedTube(s * 0.26f, 0.12f, -0.26f, s * 0.38f, 0.0f, -0.34f, 0.068f, 0.048f, 7)
                    }
                }
            }
            EditableGroveSpecies.PACIFIC_TREE_FROG -> {
                addCappedTube(0f, 0.16f, -0.26f, 0f, 0.24f, 0.24f, 0.18f, 0.20f, 10, 0.78f)
                addCappedTube(0f, 0.24f, 0.20f, 0f, 0.23f, 0.42f, 0.19f, 0.11f, 10, 0.68f)
                for (s in intArrayOf(-1, 1)) {
                    // Bulging dorsal eyes + forelimbs + Z-folded jumping hind legs
                    addCappedTube(s * 0.11f, 0.31f, 0.28f, s * 0.11f, 0.35f, 0.34f, 0.052f, 0.045f, 8)
                    addCappedTube(s * 0.16f, 0.18f, 0.18f, s * 0.24f, 0.0f, 0.26f, 0.048f, 0.034f, 7)
                    addCappedTube(s * 0.15f, 0.16f, -0.20f, s * 0.34f, 0.26f, -0.02f, 0.072f, 0.052f, 7)
                    addCappedTube(s * 0.34f, 0.26f, -0.02f, s * 0.28f, 0.03f, -0.28f, 0.052f, 0.038f, 7)
                    addCappedTube(s * 0.28f, 0.03f, -0.28f, s * 0.32f, 0.0f, -0.04f, 0.038f, 0.024f, 6, 0.35f)
                }
            }
            EditableGroveSpecies.GARTER_SNAKE, EditableGroveSpecies.GREEN_ANACONDA -> {
                val thick = if (species == EditableGroveSpecies.GREEN_ANACONDA) 0.115f else 0.062f
                val segs = 18
                for (i in 0 until segs) {
                    val u0 = i.toFloat() / segs
                    val u1 = (i + 1).toFloat() / segs
                    val z0 = 0.88f - u0 * 1.76f
                    val z1 = 0.88f - u1 * 1.76f
                    val x0 = sin(u0 * 2.2f * PI.toFloat()) * 0.28f
                    val x1 = sin(u1 * 2.2f * PI.toFloat()) * 0.28f
                    val r0 = (thick * sin((0.12f + 0.84f * (1f - u0)) * PI.toFloat() * 0.65f)).coerceAtLeast(0.012f)
                    val r1 = (thick * sin((0.12f + 0.84f * (1f - u1)) * PI.toFloat() * 0.65f)).coerceAtLeast(0.010f)
                    addCappedTube(x0, r0, z0, x1, r1, z1, r0, r1, 8)
                }
                addCappedTube(0f, thick * 0.9f, 0.86f, 0f, thick * 0.85f, 1.04f, thick * 1.18f, thick * 0.65f, 8, 0.68f)
            }
            EditableGroveSpecies.RAINBOW_POND_TROUT,
            EditableGroveSpecies.BLACKTIP_REEF_SHARK,
            EditableGroveSpecies.PACIFIC_DOLPHIN -> {
                val isShark = (species == EditableGroveSpecies.BLACKTIP_REEF_SHARK)
                val isDolphin = (species == EditableGroveSpecies.PACIFIC_DOLPHIN)
                val rMid = if (isDolphin) 0.21f else if (isShark) 0.19f else 0.16f
                addCappedTube(0f, 0f, 0.15f, 0f, 0f, 0.78f, rMid, 0.055f, 10, if (isDolphin) 1.0f else 1.25f)
                addCappedTube(0f, 0f, -0.68f, 0f, 0f, 0.18f, 0.055f, rMid, 10, if (isDolphin) 1.0f else 1.25f)
                if (isDolphin) {
                    addCappedTube(0f, -0.02f, 0.72f, 0f, -0.03f, 0.96f, 0.055f, 0.024f, 8)
                }
                // Explicitly vertical YZ-plane blade helper so dorsal & heterocercal caudal fins are NEVER rotated sideways!
                fun addVerticalFinBlade(yBase: Float, zLead: Float, zTrail: Float, yTip: Float, zTip: Float, halfThickX: Float) {
                    val vL0 = addV(-halfThickX, yBase, zLead)
                    val vL1 = addV(-halfThickX, yBase, zTrail)
                    val vLT = addV(-halfThickX * 0.28f, yTip, zTip)
                    val vR0 = addV(halfThickX, yBase, zLead)
                    val vR1 = addV(halfThickX, yBase, zTrail)
                    val vRT = addV(halfThickX * 0.28f, yTip, zTip)
                    addTri(vL0, vLT, vL1)
                    addTri(vR0, vR1, vRT)
                    addQuad(vL0, vR0, vRT, vLT)
                    addQuad(vL1, vLT, vRT, vR1)
                    addQuad(vL0, vL1, vR1, vR0)
                }
                // Upright Vertical First Dorsal Fin (+Y in YZ plane, razor-thin in ±X!)
                val dorsalH = if (isShark) 0.48f else if (isDolphin) 0.40f else 0.30f
                addVerticalFinBlade(rMid * 0.72f, 0.14f, -0.18f, dorsalH, -0.20f, if (isShark) 0.022f else 0.018f)
                if (isShark) {
                    // Secondary dorsal fin near tail peduncle
                    addVerticalFinBlade(0.06f, -0.44f, -0.58f, 0.20f, -0.60f, 0.014f)
                }
                // Paired pectoral fins / flippers (horizontal/dihedral blades!)
                val pectSpan = if (isShark) 0.56f else if (isDolphin) 0.46f else 0.30f
                for (s in intArrayOf(-1, 1)) {
                    addCappedTube(s * rMid * 0.75f, -0.06f, 0.24f, s * pectSpan, -0.16f, 0.04f, 0.078f, 0.022f, 6, 0.22f)
                }
                // Caudal fin (horizontal notched flukes for Dolphin; strictly upright vertical heterocercal tail for Shark & Trout)
                if (isDolphin) {
                    for (s in intArrayOf(-1, 1)) {
                        addCappedTube(0f, 0f, -0.66f, s * 0.34f, 0.01f, -0.92f, 0.065f, 0.020f, 6, 0.20f)
                    }
                } else {
                    addVerticalFinBlade(0.01f, -0.62f, -0.78f, if (isShark) 0.40f else 0.26f, -1.02f, 0.018f)
                    addVerticalFinBlade(-0.01f, -0.62f, -0.76f, if (isShark) -0.26f else -0.22f, -0.94f, 0.016f)
                }
            }
            EditableGroveSpecies.GIANT_PACIFIC_OCTOPUS -> {
                // Bulbous dorsal mantle + head collar + lateral siphon + 8 curling 3-segment tapered 3D arms
                addCappedTube(0f, 0.44f, -0.34f, 0f, 0.24f, 0.08f, 0.24f, 0.28f, 12)
                addCappedTube(0f, 0.24f, 0.06f, 0f, 0.14f, 0.24f, 0.22f, 0.18f, 10)
                addCappedTube(0.14f, 0.20f, 0.08f, 0.26f, 0.16f, 0.16f, 0.055f, 0.036f, 7)
                for (arm in 0 until 8) {
                    val ang = (arm.toFloat() / 8.0f) * 2.0f * PI.toFloat()
                    val ca = cos(ang); val sa = sin(ang)
                    val r1x = ca * 0.16f; val r1z = 0.20f + sa * 0.16f
                    val r2x = ca * 0.46f; val r2z = 0.20f + sa * 0.46f
                    val r3x = ca * 0.76f + sa * 0.12f; val r3z = 0.20f + sa * 0.76f - ca * 0.12f
                    addCappedTube(r1x, 0.12f, r1z, r2x, 0.03f, r2z, 0.062f, 0.038f, 7)
                    addCappedTube(r2x, 0.03f, r2z, r3x, 0.06f, r3z, 0.038f, 0.012f, 6)
                }
            }
        }

        return SenviaWavefrontObjIo.buildMeshFromRaw(
            title = "Animal_${species.label.replace(' ', '_')}",
            verts = FloatArray(vList.size) { vList[it] },
            tris = IntArray(tList.size) { tList[it] },
            normalize = true,
        )
    }

    fun exportGroveAnimalToObjMesh(
        sim: SanctuaryGroveSimulation,
        species: EditableGroveSpecies,
    ): WavefrontObjMesh {
        val ag = sim.animalGraphs.firstOrNull { it.species.speciesId.lowercase(Locale.US).contains(species.speciesKey) }
        if (ag == null || ag.bones.isEmpty()) {
            return buildStandaloneSpeciesObjMesh(species)
        }

        val vList = ArrayList<Float>(1800)
        val tList = ArrayList<Int>(3200)
        val cosH = cos(ag.headingRad)
        val sinH = sin(ag.headingRad)

        fun worldToBodyAndPush(wx: Float, wy: Float, wz: Float): Int {
            val dx = wx - ag.rootX
            val dy = wy - ag.rootY
            val dz = wz - ag.rootZ
            // Forward = (cosH, sinH) -> map to +Z; Right = (-sinH, cosH) -> map to +X; Up -> +Y
            val fwd = dx * cosH + dz * sinH
            val right = -dx * sinH + dz * cosH
            val idx = vList.size / 3
            vList.add(right)
            vList.add(dy)
            vList.add(fwd)
            return idx
        }

        fun addTri(a: Int, b: Int, c: Int) {
            if (a != b && b != c && a != c) {
                tList.add(a); tList.add(b); tList.add(c)
            }
        }
        fun addQuad(a: Int, b: Int, c: Int, d: Int) {
            addTri(a, b, c); addTri(a, c, d)
        }

        val sides = 8
        for (b in ag.bones) {
            val ax = b.startX; val ay = b.startY; val az = b.startZ
            val bx = b.endX; val by = b.endY; val bz = b.endZ
            val ux = bx - ax; val uy = by - ay; val uz = bz - az
            val len = sqrt(ux * ux + uy * uy + uz * uz)
            if (len < 1e-4f) continue
            val dx = ux / len; val dy = uy / len; val dz = uz / len

            // Orthonormal cross-section basis (n1, n2) around bone shaft
            var refX = 0f; var refY = 1f; var refZ = 0f
            if (abs(dy) > 0.88f) {
                refX = 1f; refY = 0f; refZ = 0f
            }
            var n1x = dy * refZ - dz * refY
            var n1y = dz * refX - dx * refZ
            var n1z = dx * refY - dy * refX
            val n1Len = sqrt(n1x * n1x + n1y * n1y + n1z * n1z).coerceAtLeast(1e-5f)
            n1x /= n1Len; n1y /= n1Len; n1z /= n1Len
            val n2x = dy * n1z - dz * n1y
            val n2y = dz * n1x - dx * n1z
            val n2z = dx * n1y - dy * n1x

            val isWing = (b.limbGroupIndex in 4..5)
            val r0 = b.radiusM.coerceAtLeast(0.012f) * (if (isWing) 1.6f else 1.15f)
            val rMid = r0 * 1.14f
            val r1 = (r0 * 0.76f).coerceAtLeast(0.009f)

            val ring0 = IntArray(sides)
            val ringM = IntArray(sides)
            val ring1 = IntArray(sides)
            val mx = 0.5f * (ax + bx); val my = 0.5f * (ay + by); val mz = 0.5f * (az + bz)
            for (s in 0 until sides) {
                val th = (s.toFloat() / sides) * 2.0f * PI.toFloat()
                val ct = cos(th)
                val st = sin(th) * (if (isWing) 0.28f else 1.0f)
                val ox = n1x * ct + n2x * st
                val oy = n1y * ct + n2y * st
                val oz = n1z * ct + n2z * st
                ring0[s] = worldToBodyAndPush(ax + ox * r0, ay + oy * r0, az + oz * r0)
                ringM[s] = worldToBodyAndPush(mx + ox * rMid, my + oy * rMid, mz + oz * rMid)
                ring1[s] = worldToBodyAndPush(bx + ox * r1, by + oy * r1, bz + oz * r1)
            }
            for (s in 0 until sides) {
                val sn = (s + 1) % sides
                addQuad(ring0[s], ring0[sn], ringM[sn], ringM[s])
                addQuad(ringM[s], ringM[sn], ring1[sn], ring1[s])
            }
            val cStart = worldToBodyAndPush(ax - dx * r0 * 0.35f, ay - dy * r0 * 0.35f, az - dz * r0 * 0.35f)
            val cEnd = worldToBodyAndPush(bx + dx * r1 * 0.45f, by + dy * r1 * 0.45f, bz + dz * r1 * 0.45f)
            for (s in 0 until sides) {
                val sn = (s + 1) % sides
                addTri(cStart, ring0[sn], ring0[s])
                addTri(cEnd, ring1[s], ring1[sn])
            }
        }

        if (tList.isEmpty()) {
            return buildStandaloneSpeciesObjMesh(species)
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(
            title = "Grove_${species.label.replace(' ', '_')}",
            verts = FloatArray(vList.size) { vList[it] },
            tris = IntArray(tList.size) { tList[it] },
            normalize = true,
        )
    }

    /**
     * Applies a remodeled animal `.obj` mesh & proportion settings directly back to all matching live animals
     * walking, swimming, and flying in Sanctuary Grove!
     */
    fun applyRemodelToGroveAnimals(
        sim: SanctuaryGroveSimulation,
        species: EditableGroveSpecies,
        remodeledMesh: WavefrontObjMesh,
        overallScale: Float,
        torsoGirth: Float,
        limbWingScale: Float,
        neckHeadScale: Float,
        coatTintOverrideArgb: Int,
        attachCustomSculptOverlay: Boolean,
    ): Int {
        // Measure aspect ratios of the remodeled mesh so CAD stretching/tapering directly drives bone proportions too!
        var minX = 1f; var maxX = -1f
        var minY = 1f; var maxY = -1f
        var minZ = 1f; var maxZ = -1f
        val v = remodeledMesh.verticesXYZ
        for (i in 0 until remodeledMesh.vertexCount) {
            val x = v[i * 3]; val y = v[i * 3 + 1]; val z = v[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        val spanX = (maxX - minX).coerceAtLeast(0.15f)
        val spanY = (maxY - minY).coerceAtLeast(0.15f)
        val spanZ = (maxZ - minZ).coerceAtLeast(0.15f)
        val meshGirthBias = ((spanX / spanZ) * 1.15f).coerceIn(0.68f, 1.55f)
        val meshHeightBias = ((spanY / spanZ) * 1.12f).coerceIn(0.72f, 1.55f)

        val prevRev = animalProfiles[species]?.revision ?: 0
        val profile = GroveAnimalRemodelProfile(
            species = species,
            overallScale = overallScale.coerceIn(0.55f, 1.85f),
            torsoGirthScale = (torsoGirth * meshGirthBias).coerceIn(0.60f, 1.90f),
            limbWingScale = (limbWingScale * meshHeightBias).coerceIn(0.60f, 1.85f),
            neckHeadScale = neckHeadScale.coerceIn(0.60f, 1.90f),
            tailScale = overallScale.coerceIn(0.60f, 1.85f),
            coatTintArgb = coatTintOverrideArgb,
            dorsalAccessoryMesh = if (attachCustomSculptOverlay) remodeledMesh else null,
            revision = prevRev + 1,
        )
        animalProfiles[species] = profile
        return applyActiveRemodelProfilesToSim(sim)
    }

    fun resetSpeciesRemodel(sim: SanctuaryGroveSimulation, species: EditableGroveSpecies) {
        animalProfiles.remove(species)
        for (ag in sim.animalGraphs) {
            if (ag.species.speciesId.lowercase(Locale.US).contains(species.speciesKey)) {
                val mat = ag.maturityAge
                for (b in ag.bones) {
                    b.recomputeAllometricMassAndInertia(mat)
                }
            }
        }
    }

    fun applyActiveRemodelProfilesToSim(sim: SanctuaryGroveSimulation): Int {
        var affected = 0
        for (ag in sim.animalGraphs) {
            val prof = profileForGraph(ag) ?: continue
            affected++
            val mat = ag.maturityAge
            for (b in ag.bones) {
                val isLimbOrWing = b.limbGroupIndex >= 0
                val isHeadOrNeck = b.name.contains("neck") || b.name.contains("skull") ||
                    b.name.contains("head") || b.name.contains("muzzle") || b.name.contains("beak") || b.name.contains("cranium")
                val isTail = b.name.contains("tail") || b.name.contains("caudal")
                val lenScale = prof.overallScale * when {
                    isLimbOrWing -> prof.limbWingScale
                    isHeadOrNeck -> prof.neckHeadScale
                    isTail -> prof.tailScale
                    else -> 1.0f
                }
                val radScale = prof.overallScale * when {
                    isHeadOrNeck -> prof.neckHeadScale * 0.95f
                    isLimbOrWing -> (0.5f + 0.5f * prof.torsoGirthScale)
                    else -> prof.torsoGirthScale
                }
                b.lengthM = (b.adultLengthM * mat * lenScale).coerceIn(0.015f, 3.6f)
                b.radiusM = (b.baseRadiusM * mat * radScale).coerceIn(0.006f, 0.85f)
            }
        }
        return affected
    }

    /**
     * Renders any remodeled 3D `.obj` sculpt overlay / crest / armor / wings attached to a Sanctuary Grove animal!
     */
    fun drawRemodeledAnimalObjOverlay(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        solar: SolarTraversalTracker,
        envAlpha: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val prof = profileForGraph(ag) ?: return
        val mesh = prof.dorsalAccessoryMesh ?: return
        val anchorRadiusM = (ag.species.adultShoulderHeightM * 0.62f * prof.overallScale).coerceIn(0.16f, 1.45f)
        val anchorY = ag.rootY + ag.airborneAltitudeM + ag.species.adultShoulderHeightM * 0.14f
        val tint = if (prof.coatTintArgb != 0) prof.coatTintArgb else ag.species.primaryCoatArgb
        drawWavefrontMeshInGroveWorld(
            canvas = canvas,
            mesh = mesh,
            worldX = ag.rootX,
            worldY = anchorY,
            worldZ = ag.rootZ,
            scaleMeters = anchorRadiusM,
            yawRad = ag.headingRad - (PI.toFloat() * 0.5f),
            pitchRad = ag.bodyPitchRad,
            rollRad = 0f,
            baseArgb = tint,
            alphaCap = (envAlpha * 0.88f).toInt().coerceIn(95, 232),
            solar = solar,
            writeDepthBuffer = false,
            d = d,
            projector = projector,
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
    }

    /**
     * Places a newly designed or imported `.obj` object directly into Sanctuary Grove with live interactive physics!
     */
    fun placeInteractiveObjInGrove(
        context: Context?,
        sim: SanctuaryGroveSimulation,
        mesh: WavefrontObjMesh,
        behavior: GroveInteractiveObjBehavior,
        scaleMeters: Float = 0.88f,
        primaryArgb: Int = 0xFF4DD0E1.toInt(),
        customInscription: String? = null,
    ): GroveInteractiveObjProp {
        val st = sim.steward
        val extX = sim.fieldRegistry.worldExtentX()
        val extZ = sim.fieldRegistry.worldExtentZ()
        val px = (st.x + cos(st.headingRad) * 1.75f).coerceIn(1.3f, extX - 1.3f)
        val pz = (st.z + sin(st.headingRad) * 1.75f).coerceIn(1.3f, extZ - 1.3f)
        val prop = GroveInteractiveObjProp(
            propId = "obj_prop_${System.currentTimeMillis() % 100000L}_${interactiveProps.size + 1}",
            title = mesh.title.ifBlank { "Custom .OBJ Artifact" },
            mesh = mesh,
            behavior = behavior,
            worldX = px,
            worldZ = pz,
            scaleMeters = scaleMeters.coerceIn(0.28f, 2.80f),
            baseYawRad = st.headingRad + PI.toFloat(),
            primaryArgb = primaryArgb,
            inscriptionText = customInscription?.takeIf { it.isNotBlank() }
                ?: "${mesh.title}: ${behavior.label} (${mesh.vertexCount}v/${mesh.triangleCount}tri)",
        )
        prop.worldY = sim.fieldRegistry.terrainHeightAt(px, pz)
        if (interactiveProps.size >= 20) {
            interactiveProps.removeAt(0)
        }
        interactiveProps.add(prop)

        // Also persist the `.obj` geometry in `Senvia/CAD/GroveProps/` so saved sectors reload it seamlessly!
        if (context != null) {
            runCatching {
                val propDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/GroveProps").apply { this.mkdirs() }
                val safeId = prop.propId.replace(Regex("[^A-Za-z0-9_]+"), "_")
                File(propDir, "$safeId.obj").writeText(SenviaWavefrontObjIo.exportToWavefrontObjString(mesh), StandardCharsets.UTF_8)
            }
        }
        GroveSoundSynthesizer.triggerDodecagramTone(interactiveProps.size * 3, 0.78f)
        return prop
    }

    /**
     * Drops the most recently saved `.obj` creation (or a real-physics procedural cedar crate if none exists)
     * 1.7m in front of the Steward at +1.35m elevation with optional forward toss velocity so live gravity,
     * slope sliding, Coulomb friction, and pond buoyancy play out directly inside Sanctuary Grove!
     */
    fun dropPhysicsPropInFrontOfSteward(
        context: Context,
        sim: SanctuaryGroveSimulation,
        tossForwardSpeedMps: Float = 2.6f,
    ): GroveInteractiveObjProp {
        val cadDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD")
        val latestFile = cadDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("obj", ignoreCase = true) && it.length() > 80L }
            ?.maxByOrNull { it.lastModified() }
        val loadedMesh = latestFile?.let { f ->
            runCatching { SenviaWavefrontObjIo.parseObjText(f.nameWithoutExtension, f.readText(StandardCharsets.UTF_8)) }.getOrNull()
        }
        val mesh = loadedMesh ?: SenviaWavefrontObjIo.parseObjText(
            "Sanctuary Cedar Physics Crate",
            """
            o Sanctuary_Cedar_Physics_Crate
            v -0.45 -0.45 -0.45
            v  0.45 -0.45 -0.45
            v  0.45  0.45 -0.45
            v -0.45  0.45 -0.45
            v -0.45 -0.45  0.45
            v  0.45 -0.45  0.45
            v  0.45  0.45  0.45
            v -0.45  0.45  0.45
            f 1 2 3 4
            f 5 6 7 8
            f 1 2 6 5
            f 2 3 7 6
            f 3 4 8 7
            f 4 1 5 8
            """.trimIndent(),
        )
        val prop = placeInteractiveObjInGrove(
            context = context,
            sim = sim,
            mesh = mesh,
            behavior = GroveInteractiveObjBehavior.BIRD_PERCH_REST_STONE,
            scaleMeters = 0.78f,
            primaryArgb = 0xFFD97706.toInt(),
            customInscription = "Live Rigid-Body Dropped Prop (${mesh.title})",
        )
        val groundY = sim.fieldRegistry.terrainHeightAt(prop.worldX, prop.worldZ)
        val rb = prop.ensureRigidBody(groundY)
        rb.y = groundY + 1.35f + rb.heightM * 0.5f
        rb.vx = cos(sim.steward.headingRad) * tossForwardSpeedMps
        rb.vy = 1.15f
        rb.vz = sin(sim.steward.headingRad) * tossForwardSpeedMps
        prop.worldY = rb.y - rb.heightM * 0.5f
        return prop
    }

    /**
     * Advances wind sway, turbine rotation, rain-basin filling, wind-chime harmonics, and thermal lantern heat
     * across all custom `.obj` objects placed in Sanctuary Grove.
     */
    fun stepInteractiveProps(
        sim: SanctuaryGroveSimulation,
        reg: GroveFieldRegistry,
        steward: StewardTraversalState,
        sky: RelativeSpaceSkyCloudSystem,
        simTimeSec: Float,
        dt: Float,
    ) {
        if (interactiveProps.isEmpty()) return
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        for (prop in interactiveProps) {
            val groundAtProp = reg.terrainHeightAt(prop.worldX, prop.worldZ)
            val rb = prop.ensureRigidBody(groundAtProp)
            if (prop.pulseGlow01 > 0f) {
                prop.pulseGlow01 = (prop.pulseGlow01 - 0.85f * dt).coerceAtLeast(0f)
            }
            if (prop.chimeCooldownSec > 0f) {
                prop.chimeCooldownSec = (prop.chimeCooldownSec - dt).coerceAtLeast(0f)
            }

            val gx = (prop.worldX / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
            val gz = (prop.worldZ / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
            val i3 = reg.idx3D(gx, 2.coerceAtMost(reg.sizeY - 1), gz)
            val uWind = reg.uAir[i3]
            val wWind = reg.wAir[i3]
            val windSpd = hypot(uWind, wWind)

            // Apply real aerodynamic wind force onto the rigid body
            if (windSpd > 0.25f) {
                val fWind = 0.5f * 1.225f * rb.dragCoeffCd * rb.frontalAreaM2 * windSpd
                rb.applyForce(fWind * uWind, 0f, fWind * wWind)
            }

            // Solid Steward <-> Rigid-Body collision with mass-weighted impulse push (heavy objects resist, light objects slide!)
            val phys = prop.compiledPhysics
            val colR = if (phys != null) {
                (phys.capsuleRadiusM + 0.28f).coerceIn(0.35f, 2.6f)
            } else {
                (prop.scaleMeters * 0.48f + 0.28f).coerceIn(0.35f, 1.45f)
            }
            val inertiaDamp = if (phys != null) (12f / (12f + phys.massKg * 0.15f)).coerceIn(0.08f, 1.0f) else 1.0f
            val dxS = steward.x - rb.x
            val dzS = steward.z - rb.z
            val d2 = dxS * dxS + dzS * dzS
            if (d2 < colR * colR && d2 > 1e-5f) {
                val dist = sqrt(d2)
                val nx = dxS / dist
                val nz = dzS / dist
                val pen = colR - dist
                // Push Steward smoothly out + transfer real momentum impulse to movable solid props
                steward.x = (steward.x + nx * pen * 0.85f).coerceIn(0.12f, extX - 0.12f)
                steward.z = (steward.z + nz * pen * 0.85f).coerceIn(0.12f, extZ - 0.12f)
                val relVn = (steward.vx - rb.vx) * nx + (steward.vz - rb.vz) * nz
                if (relVn < 0f && rb.massKg < 1800f) {
                    val stewM = steward.massKg.coerceAtLeast(65f)
                    val jPush = -(1.15f * relVn) / ((1f / stewM) + rb.invMass)
                    rb.applyImpulse(-jPush * nx, 0f, -jPush * nz)
                }
            }

            // Step real 6-DOF solid-body dynamics: gravity, terrain slope Coulomb stick-slip friction & pond/river Archimedes buoyancy!
            com.senvia.workspace.physics.SenviaRigidBodyWorld.stepBody(
                body = rb,
                dtSec = dt,
                env = com.senvia.workspace.physics.SenviaPhysicsEnvironment.EARTH_TERRESTRIAL,
                terrainHeightFn = { wx, wz -> reg.terrainHeightAt(wx.coerceIn(0.2f, extX - 0.2f), wz.coerceIn(0.2f, extZ - 0.2f)) },
                waterSurfaceYFn = { wx, wz ->
                    val cx = wx.coerceIn(0.2f, extX - 0.2f)
                    val cz = wz.coerceIn(0.2f, extZ - 0.2f)
                    val wd = reg.waterDepthAt(cx, cz)
                    if (wd > 0.02f) reg.terrainHeightAt(cx, cz) + wd else Float.NEGATIVE_INFINITY
                },
            )
            rb.x = rb.x.coerceIn(1.2f, extX - 1.2f)
            rb.z = rb.z.coerceIn(1.2f, extZ - 1.2f)
            prop.worldX = rb.x
            prop.worldY = (rb.y - rb.heightM * 0.5f).coerceAtLeast(reg.terrainHeightAt(rb.x, rb.z))
            prop.worldZ = rb.z
            prop.windPitchRad = rb.pitchRad
            prop.windRollRad = rb.rollRad

            when (prop.behavior) {
                GroveInteractiveObjBehavior.LANTERN_BEACON -> {
                    // Slight wind flame/housing tremble (damped by compiled mass/inertia) + thermal heat injection!
                    prop.windPitchRad = (uWind * 0.018f * inertiaDamp * sin(simTimeSec * 4.2f)).coerceIn(-0.14f, 0.14f)
                    prop.windRollRad = (wWind * 0.018f * inertiaDamp * cos(simTimeSec * 3.7f)).coerceIn(-0.14f, 0.14f)
                    if (prop.isLit) {
                        val heatGain = if (phys != null) (0.22f * (0.65f + (phys.material.thermalConductivityWmK / 180f).coerceIn(0f, 1.2f))) else 0.22f
                        sim.solver.addHeat(prop.worldX, prop.worldY + prop.scaleMeters * 0.65f, prop.worldZ, heatGain * dt, 0.85f)
                    }
                }
                GroveInteractiveObjBehavior.HARMONIC_WIND_CHIME -> {
                    val osc = sin(simTimeSec * (3.6f + windSpd * 0.35f) + prop.worldX)
                    val targetPitch = ((uWind * 0.055f + osc * 0.04f * (0.3f + windSpd * 0.25f)) * inertiaDamp).coerceIn(-0.48f, 0.48f)
                    val targetRoll = ((wWind * 0.055f + cos(simTimeSec * 4.1f) * 0.035f * windSpd * 0.2f) * inertiaDamp).coerceIn(-0.48f, 0.48f)
                    prop.windPitchRad += (targetPitch - prop.windPitchRad) * min(1f, 6.5f * dt)
                    prop.windRollRad += (targetRoll - prop.windRollRad) * min(1f, 6.5f * dt)
                    if (windSpd > 2.6f && prop.chimeCooldownSec <= 0f) {
                        GroveSoundSynthesizer.triggerDodecagramTone((prop.worldX * 3f + simTimeSec * 2f).toInt(), (0.35f + windSpd * 0.04f).coerceAtMost(0.85f))
                        prop.chimeCooldownSec = (2.8f - windSpd * 0.14f).coerceIn(0.65f, 2.8f)
                        prop.pulseGlow01 = 0.75f
                    }
                }
                GroveInteractiveObjBehavior.WIND_VANE_TURBINE -> {
                    val omega = (0.45f + windSpd * 0.85f + prop.pulseGlow01 * 5.5f)
                    prop.spinYawRad = (prop.spinYawRad + omega * dt) % (2.0f * PI.toFloat())
                    prop.windPitchRad = (uWind * 0.022f).coerceIn(-0.20f, 0.20f)
                }
                GroveInteractiveObjBehavior.BIRD_PERCH_REST_STONE -> {
                    // Gently attracts nearby hovering world sprites toward the carved perch crown
                    for (sp in sim.activeSprites.worldSprites) {
                        val sdx = prop.worldX - sp.x
                        val sdz = prop.worldZ - sp.z
                        if (sdx * sdx + sdz * sdz < 9.0f) {
                            sp.x += sdx * 0.35f * dt
                            sp.z += sdz * 0.35f * dt
                        }
                    }
                }
                GroveInteractiveObjBehavior.INSCRIBED_LORE_OBELISK -> {
                    if (d2 < 5.2f) {
                        prop.pulseGlow01 = max(prop.pulseGlow01, 0.45f + 0.25f * sin(simTimeSec * 3.2f))
                    }
                }
                GroveInteractiveObjBehavior.RAIN_CATCHER_BASIN -> {
                    if (sky.isPrecipitating) {
                        val fillRate = 0.018f * (1.0f + sky.rainfallRateMmPerHr * 0.12f)
                        prop.waterFill01 = (prop.waterFill01 + fillRate * dt).coerceIn(0.05f, 1.0f)
                    } else {
                        prop.waterFill01 = (prop.waterFill01 - 0.003f * dt).coerceIn(0.08f, 1.0f)
                    }
                }
            }
        }
    }

    /**
     * Triggers live user interaction with a tapped or nearest custom `.obj` object in Sanctuary Grove.
     */
    fun interactWithPropNear(
        sim: SanctuaryGroveSimulation,
        queryWorldX: Float,
        queryWorldZ: Float,
        maxRadiusM: Float = 2.6f,
    ): String? {
        if (interactiveProps.isEmpty()) return null
        var best: GroveInteractiveObjProp? = null
        var bestD2 = maxRadiusM * maxRadiusM
        for (p in interactiveProps) {
            val dx = p.worldX - queryWorldX
            val dz = p.worldZ - queryWorldZ
            val d2 = dx * dx + dz * dz
            if (d2 <= bestD2) {
                bestD2 = d2
                best = p
            }
        }
        val hit = best ?: return null
        hit.pulseGlow01 = 1.0f
        return when (hit.behavior) {
            GroveInteractiveObjBehavior.LANTERN_BEACON -> {
                hit.isLit = !hit.isLit
                if (hit.isLit) {
                    sim.solver.addHeat(hit.worldX, hit.worldY + 0.7f, hit.worldZ, 6.5f, 1.0f)
                    GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.72f)
                    "🏮 Lit ${hit.title} Lantern Shrine (+75W warm Sanctuary radiance)"
                } else {
                    "🏮 Extinguished ${hit.title} Lantern Shrine"
                }
            }
            GroveInteractiveObjBehavior.HARMONIC_WIND_CHIME -> {
                hit.windPitchRad = 0.36f
                GroveSoundSynthesizer.triggerDodecagramTone((hit.worldX * 5f).toInt(), 0.92f)
                "🎐 Struck ${hit.title} Harmonic Wind Chime — resonant overtone ringing!"
            }
            GroveInteractiveObjBehavior.WIND_VANE_TURBINE -> {
                sim.solver.addImpulse(hit.worldX, hit.worldY + 0.8f, hit.worldZ, 2.2f, 0.4f, 1.6f, 1.2f)
                GroveSoundSynthesizer.triggerDodecagramTone(7, 0.65f)
                "🧭 Spun ${hit.title} Aerodynamic Rotor — vortex gust impulse emitted!"
            }
            GroveInteractiveObjBehavior.BIRD_PERCH_REST_STONE -> {
                GroveSoundSynthesizer.triggerDodecagramTone(0, 0.68f)
                "🪨 Rested at ${hit.title} Perch Stone — nearby Sanctuary fauna calmed."
            }
            GroveInteractiveObjBehavior.INSCRIBED_LORE_OBELISK -> {
                GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.65f)
                "🗿 ${hit.inscriptionText}"
            }
            GroveInteractiveObjBehavior.RAIN_CATCHER_BASIN -> {
                val pct = (hit.waterFill01 * 100f).roundToInt()
                sim.pondWaveforms.emitWaveImpulse(sim.fieldRegistry, hit.worldX, hit.worldZ, 0.018f, ringCount = 2)
                GroveSoundSynthesizer.triggerDodecagramTone(4, 0.70f)
                "💧 ${hit.title} Rain-Catcher Basin ($pct% rainwater reserve) — rippled surface!"
            }
        }
    }

    fun drawInteractiveProp3D(
        canvas: Canvas,
        propIndex: Int,
        sim: SanctuaryGroveSimulation,
        cameraMode: GroveCameraMode,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        cleanViewMode: Boolean,
    ) {
        if (propIndex !in interactiveProps.indices) return
        val prop = interactiveProps[propIndex]
        val yLift = prop.worldY + prop.scaleMeters * 0.56f
        val effYaw = prop.baseYawRad + prop.spinYawRad

        // Optional warm radial lantern pool around lit custom `.obj` Lantern Beacons
        if (prop.behavior == GroveInteractiveObjBehavior.LANTERN_BEACON && prop.isLit) {
            projector(prop.worldX, prop.worldY + 0.04f, prop.worldZ, p0)
            if (p0[3] > 0f) {
                val poolR = (prop.scaleMeters * 2.2f * 32f * d * p0[2].coerceIn(0.2f, 5.0f)).coerceIn(10f * d, 110f * d)
                fillPaint.shader = RadialGradient(
                    p0[0], p0[1], poolR,
                    intArrayOf(0x66FFD54F, 0x26FFA726, 0x00000000),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(p0[0], p0[1], poolR, fillPaint)
                fillPaint.shader = null
            }
        }

        val litTint = if (prop.behavior == GroveInteractiveObjBehavior.LANTERN_BEACON && prop.isLit) {
            0xFFFFCA28.toInt()
        } else if (prop.pulseGlow01 > 0.08f) {
            SenviaUiChrome.ACCENT_GOLD
        } else {
            prop.primaryArgb
        }

        drawWavefrontMeshInGroveWorld(
            canvas = canvas,
            mesh = prop.mesh,
            worldX = prop.worldX,
            worldY = yLift,
            worldZ = prop.worldZ,
            scaleMeters = prop.scaleMeters * 0.58f,
            yawRad = effYaw,
            pitchRad = prop.windPitchRad,
            rollRad = prop.windRollRad,
            baseArgb = litTint,
            alphaCap = 248,
            solar = sim.solarTracker,
            writeDepthBuffer = (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO),
            d = d,
            projector = projector,
            fillPaint = fillPaint,
            linePaint = linePaint,
        )

        // Draw Rain-Catcher Basin shimmering water meniscus when filled
        if (prop.behavior == GroveInteractiveObjBehavior.RAIN_CATCHER_BASIN && prop.waterFill01 > 0.10f) {
            projector(prop.worldX, prop.worldY + prop.scaleMeters * (0.25f + 0.45f * prop.waterFill01), prop.worldZ, p1)
            if (p1[3] > 0f) {
                val wr = (prop.scaleMeters * 0.34f * 32f * d * p1[2].coerceIn(0.2f, 6.0f)).coerceIn(3f * d, 36f * d)
                fillPaint.shader = null
                fillPaint.color = 0xAA4FC3F7.toInt()
                canvas.drawOval(p1[0] - wr, p1[1] - wr * 0.48f, p1[0] + wr, p1[1] + wr * 0.48f, fillPaint)
            }
        }

        if (!cleanViewMode) {
            projector(prop.worldX, prop.worldY + prop.scaleMeters * 1.18f, prop.worldZ, p2)
            if (p2[3] > 0f) {
                badgePaint.color = if (prop.pulseGlow01 > 0.1f) SenviaUiChrome.ACCENT_GOLD else 0xDDF0F9FF.toInt()
                canvas.drawText("${prop.behavior.badge} ${prop.title}", p2[0] - 24f * d, p2[1], badgePaint)
            }
        }
    }

    private fun drawWavefrontMeshInGroveWorld(
        canvas: Canvas,
        mesh: WavefrontObjMesh,
        worldX: Float,
        worldY: Float,
        worldZ: Float,
        scaleMeters: Float,
        yawRad: Float,
        pitchRad: Float,
        rollRad: Float,
        baseArgb: Int,
        alphaCap: Int,
        solar: SolarTraversalTracker,
        writeDepthBuffer: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val vc = min(mesh.vertexCount, scrX.size)
        val tc = min(mesh.triangleCount, triOrder.size)
        if (vc < 3 || tc < 1) return

        val cy = cos(yawRad); val sy = sin(yawRad)
        val cp = cos(pitchRad); val sp = sin(pitchRad)
        val cr = cos(rollRad); val sr = sin(rollRad)

        val v = mesh.verticesXYZ
        var minSx = Float.MAX_VALUE; var maxSx = -Float.MAX_VALUE
        var minSy = Float.MAX_VALUE; var maxSy = -Float.MAX_VALUE
        var meanDepth = 0f
        var visCount = 0

        for (i in 0 until vc) {
            val lx = v[i * 3] * scaleMeters
            val ly = v[i * 3 + 1] * scaleMeters
            val lz = v[i * 3 + 2] * scaleMeters

            // Roll -> Pitch -> Yaw into Grove world space
            val x1 = lx * cr - ly * sr
            val y1 = lx * sr + ly * cr
            val y2 = y1 * cp - lz * sp
            val z2 = y1 * sp + lz * cp
            val wx = worldX + x1 * cy + z2 * sy
            val wy = worldY + y2
            val wz = worldZ - x1 * sy + z2 * cy

            projector(wx, wy, wz, p0)
            if (p0[3] > 0.08f) {
                scrX[i] = p0[0]
                scrY[i] = p0[1]
                scrDepth[i] = p0[3]
                if (p0[0] < minSx) minSx = p0[0]
                if (p0[0] > maxSx) maxSx = p0[0]
                if (p0[1] < minSy) minSy = p0[1]
                if (p0[1] > maxSy) maxSy = p0[1]
                meanDepth += p0[3]
                visCount++
            } else {
                scrDepth[i] = -1f
            }
        }
        if (visCount < 3) return

        val tris = mesh.triIndices
        var validT = 0
        val stride = if (tc > 900) 2 else 1
        var t = 0
        while (t < tc) {
            val i0 = tris[t * 3]; val i1 = tris[t * 3 + 1]; val i2 = tris[t * 3 + 2]
            if (i0 < vc && i1 < vc && i2 < vc && scrDepth[i0] > 0f && scrDepth[i1] > 0f && scrDepth[i2] > 0f) {
                triOrder[validT] = t
                triCamDepth[t] = (scrDepth[i0] + scrDepth[i1] + scrDepth[i2]) * 0.3333f
                validT++
            }
            t += stride
        }
        if (validT == 0) return

        // Painter's back-to-front sort across visible triangles
        for (i in 1 until validT) {
            val key = triOrder[i]
            val kd = triCamDepth[key]
            var j = i - 1
            while (j >= 0 && triCamDepth[triOrder[j]] < kd) {
                triOrder[j + 1] = triOrder[j]
                j--
            }
            triOrder[j + 1] = key
        }

        val fn = mesh.faceNormalsXYZ
        val baseR = (baseArgb ushr 16) and 0xFF
        val baseG = (baseArgb ushr 8) and 0xFF
        val baseB = baseArgb and 0xFF

        fillPaint.shader = null
        fillPaint.style = Paint.Style.FILL
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 0.65f * d
        linePaint.color = Color.argb((alphaCap * 0.36f).toInt().coerceIn(20, 95), 14, 34, 42)

        for (k in 0 until validT) {
            val ti = triOrder[k]
            val i0 = tris[ti * 3]; val i1 = tris[ti * 3 + 1]; val i2 = tris[ti * 3 + 2]
            val nx0 = fn[ti * 3]; val ny0 = fn[ti * 3 + 1]; val nz0 = fn[ti * 3 + 2]
            val wnx = nx0 * cy + nz0 * sy
            val wny = ny0
            val wnz = -nx0 * sy + nz0 * cy

            val sunDot = (wnx * solar.sunDirX + wny * solar.sunDirY.coerceAtLeast(0.15f) + wnz * solar.sunDirZ).coerceIn(-0.4f, 1.0f)
            val shade = (0.52f + 0.48f * sunDot.coerceAtLeast(0f) + 0.12f * wny.coerceAtLeast(0f)).coerceIn(0.32f, 1.18f)
            val litCol = Color.argb(
                alphaCap,
                (baseR * shade).roundToInt().coerceIn(0, 255),
                (baseG * shade).roundToInt().coerceIn(0, 255),
                (baseB * shade).roundToInt().coerceIn(0, 255),
            )
            fillPaint.color = StewardLanternLighting.illuminateArgb(litCol, worldX, worldY, worldZ, solar.sunAboveHorizon)

            triPath.reset()
            triPath.moveTo(scrX[i0], scrY[i0])
            triPath.lineTo(scrX[i1], scrY[i1])
            triPath.lineTo(scrX[i2], scrY[i2])
            triPath.close()
            canvas.drawPath(triPath, fillPaint)
            if (validT <= 420) {
                canvas.drawPath(triPath, linePaint)
            }
        }

        if (writeDepthBuffer && maxSx > minSx && maxSy > minSy) {
            val avgD = meanDepth / visCount.toFloat()
            val radPx = (0.38f * min(maxSx - minSx, maxSy - minSy)).coerceIn(3f * d, 56f * d)
            GroveSceneDepthBuffer.writeSolidScreenCircle(0.5f * (minSx + maxSx), 0.5f * (minSy + maxSy), radPx, avgD)
        }
    }

    fun serializePropsToJson(): JSONArray {
        val arr = JSONArray()
        for (p in interactiveProps) {
            arr.put(
                JSONObject().apply {
                    this.put("propId", p.propId)
                    this.put("title", p.title)
                    this.put("behavior", p.behavior.name)
                    this.put("x", p.worldX.toDouble())
                    this.put("z", p.worldZ.toDouble())
                    this.put("scale", p.scaleMeters.toDouble())
                    this.put("yaw", p.baseYawRad.toDouble())
                    this.put("argb", p.primaryArgb)
                    this.put("isLit", p.isLit)
                    this.put("inscription", p.inscriptionText)
                }
            )
        }
        return arr
    }

    fun restorePropsFromJson(context: Context?, arr: JSONArray?) {
        interactiveProps.clear()
        if (arr == null) return
        val propDir = if (context != null) File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/GroveProps") else null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val pid = o.optString("propId", "obj_prop_$i")
            val title = o.optString("title", "Custom .OBJ")
            val safeId = pid.replace(Regex("[^A-Za-z0-9_]+"), "_")
            val objFile = if (propDir != null) File(propDir, "$safeId.obj") else null
            val mesh = if (objFile != null && objFile.isFile) {
                runCatching { SenviaWavefrontObjIo.parseObjText(title, objFile.readText(StandardCharsets.UTF_8)) }
                    .getOrElse { SenviaObjDesignWorkshop.buildDesignElementMesh(title, ObjDesignElementKind.LATHE_VESSEL) }
            } else {
                SenviaObjDesignWorkshop.buildDesignElementMesh(title, ObjDesignElementKind.LATHE_VESSEL)
            }
            val prop = GroveInteractiveObjProp(
                propId = pid,
                title = title,
                mesh = mesh,
                behavior = GroveInteractiveObjBehavior.fromNameOrDefault(o.optString("behavior", "LANTERN_BEACON")),
                worldX = o.optDouble("x", 16.0).toFloat(),
                worldZ = o.optDouble("z", 18.0).toFloat(),
                scaleMeters = o.optDouble("scale", 0.85).toFloat(),
                baseYawRad = o.optDouble("yaw", 0.0).toFloat(),
                primaryArgb = o.optInt("argb", 0xFF4DD0E1.toInt()),
                inscriptionText = o.optString("inscription", title),
            )
            prop.isLit = o.optBoolean("isLit", prop.behavior == GroveInteractiveObjBehavior.LANTERN_BEACON)
            interactiveProps.add(prop)
        }
    }

    /**
     * Opens the interactive "Grove Animal Remodeler & Interactive .OBJ Deployer" dialog from either CAD Studio or Sanctuary Grove!
     */
    fun showGroveAnimalAndInteractivePropDialog(
        activity: Activity,
        currentMeshProvider: () -> WavefrontObjMesh,
        onLoadMeshIntoEditor: (WavefrontObjMesh) -> Unit,
    ) {
        val sim = GroveSimulationHub.simulation
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val sv = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            this.orientation = LinearLayout.VERTICAL
            val pad = (14 * d).roundToInt()
            this.setPadding(pad, pad, pad, pad)
            this.setBackgroundColor(0xFF06161C.toInt())
        }

        fun header(txt: String): TextView = TextView(activity).apply {
            this.typeface = tf
            this.textSize = 11.2f
            this.setTextColor(SenviaUiChrome.ACCENT_GOLD)
            this.text = txt
            this.setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
        }

        fun fullBtn(lbl: String, stroke: Int, onClick: () -> Unit): Button = Button(activity).apply {
            this.typeface = tf
            this.textSize = 10.2f
            this.isAllCaps = false
            this.text = lbl
            this.setTextColor(SenviaUiChrome.TEXT_ICE)
            this.background = SenviaUiChrome.roundedPanel(0xFF0B232B.toInt(), stroke, 10f * d, 1)
            this.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { this.topMargin = (5 * d).roundToInt() }
            this.setOnClickListener { onClick() }
        }

        var dlgRef: AlertDialog? = null

        // Section A: Place Current / Imported .OBJ into Sanctuary Grove with Selectable Live Interaction!
        val meshNow = currentMeshProvider()
        col.addView(header("1. DEPLOY / IMPORT '${meshNow.title}' INTO SANCTUARY GROVE"))
        val loreInput = EditText(activity).apply {
            this.typeface = tf
            this.textSize = 10.2f
            this.setTextColor(SenviaUiChrome.TEXT_ICE)
            this.setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            this.hint = "Optional inscription / lore text for this .OBJ object..."
            this.setBackgroundColor(0xFF0A2028.toInt())
            val p = (8 * d).roundToInt()
            this.setPadding(p, p, p, p)
        }
        col.addView(loreInput)

        var chosenScale = 0.90f
        val scaleRow = LinearLayout(activity).apply {
            this.orientation = LinearLayout.HORIZONTAL
            this.gravity = Gravity.CENTER_VERTICAL
        }
        val scaleValues = floatArrayOf(0.55f, 0.90f, 1.35f, 1.90f)
        lateinit var rebuildScales: () -> Unit
        rebuildScales = {
            scaleRow.removeAllViews()
            for (svVal in scaleValues) {
                val sel = abs(chosenScale - svVal) < 0.05f
                scaleRow.addView(Button(activity).apply {
                    this.typeface = tf
                    this.textSize = 9.5f
                    this.isAllCaps = false
                    this.text = "Size ${"%.2f".format(Locale.US, svVal)}m"
                    this.setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                    this.background = SenviaUiChrome.roundedPanel(
                        if (sel) 0xFF194852.toInt() else 0xFF091B22.toInt(),
                        if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                        9f * d, 1,
                    )
                    this.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        this.rightMargin = (4 * d).roundToInt()
                        this.topMargin = (5 * d).roundToInt()
                    }
                    this.setOnClickListener {
                        chosenScale = svVal
                        rebuildScales()
                    }
                })
            }
        }
        rebuildScales()
        col.addView(scaleRow)

        for (beh in GroveInteractiveObjBehavior.values()) {
            col.addView(fullBtn("Place as ${beh.badge} — ${beh.label}", SenviaUiChrome.PRIMARY_CYAN) {
                val prop = placeInteractiveObjInGrove(
                    context = activity,
                    sim = sim,
                    mesh = currentMeshProvider(),
                    behavior = beh,
                    scaleMeters = chosenScale,
                    primaryArgb = when (beh) {
                        GroveInteractiveObjBehavior.LANTERN_BEACON -> 0xFFFFB74D.toInt()
                        GroveInteractiveObjBehavior.HARMONIC_WIND_CHIME -> 0xFF80DEEA.toInt()
                        GroveInteractiveObjBehavior.WIND_VANE_TURBINE -> 0xFF34D399.toInt()
                        GroveInteractiveObjBehavior.BIRD_PERCH_REST_STONE -> 0xFF90A4AE.toInt()
                        GroveInteractiveObjBehavior.INSCRIBED_LORE_OBELISK -> 0xFFCE93D8.toInt()
                        GroveInteractiveObjBehavior.RAIN_CATCHER_BASIN -> 0xFF4FC3F7.toInt()
                    },
                    customInscription = loreInput.text?.toString(),
                )
                Toast.makeText(
                    activity,
                    "Placed '${prop.title}' in Sanctuary Grove at (${String.format(Locale.US, "%.1f, %.1f", prop.worldX, prop.worldZ)})m — Tap it in Grove to interact!",
                    Toast.LENGTH_LONG,
                ).show()
                dlgRef?.dismiss()
            })
        }

        if (interactiveProps.isNotEmpty()) {
            col.addView(fullBtn("🗑 Clear Placed Grove .OBJ Props (${interactiveProps.size})", Color.parseColor("#EF4444")) {
                interactiveProps.clear()
                Toast.makeText(activity, "Cleared custom placed .OBJ props in active sector.", Toast.LENGTH_SHORT).show()
                dlgRef?.dismiss()
            })
        }

        // Ensure all 16 animal `.obj` files exist on disk in `Senvia/CAD/Animals/`
        ensureAllAnimalObjFilesSaved(activity)

        // Section B: Modify All 16 Sanctuary & Reef Animals (.OBJ Library on Disk + Live Remodel)!
        col.addView(header("2. ALL 16 SANCTUARY & REEF ANIMAL .OBJ MESHES (Senvia/CAD/Animals/<species>.obj)"))
        for (sp in EditableGroveSpecies.values()) {
            val hasRemodel = animalProfiles.containsKey(sp)
            col.addView(fullBtn("🦌 Load ${sp.label} Skeleton/Body into .OBJ Editor", SenviaUiChrome.BORDER_TEAL) {
                val animalMesh = exportGroveAnimalToObjMesh(sim, sp)
                onLoadMeshIntoEditor(animalMesh)
                Toast.makeText(
                    activity,
                    "Loaded ${sp.label} (${animalMesh.vertexCount}v/${animalMesh.triangleCount}tri). Remodel or add design elements, then Apply back to Grove!",
                    Toast.LENGTH_LONG,
                ).show()
                dlgRef?.dismiss()
            })
            col.addView(fullBtn("${if (hasRemodel) "★ " else "✓ "}Apply Current .OBJ Remodel -> Grove ${sp.label}", SenviaUiChrome.ACCENT_GOLD) {
                val count = applyRemodelToGroveAnimals(
                    sim = sim,
                    species = sp,
                    remodeledMesh = currentMeshProvider(),
                    overallScale = chosenScale / 0.90f,
                    torsoGirth = 1.08f,
                    limbWingScale = 1.05f,
                    neckHeadScale = 1.06f,
                    coatTintOverrideArgb = 0,
                    attachCustomSculptOverlay = true,
                )
                Toast.makeText(
                    activity,
                    "Applied 3D .OBJ remodel to $count live ${sp.label}(s) in Sanctuary Grove!",
                    Toast.LENGTH_LONG,
                ).show()
                dlgRef?.dismiss()
            })
            if (hasRemodel) {
                col.addView(fullBtn("↺ Reset ${sp.label} to Natural Anatomy", Color.parseColor("#F59E0B")) {
                    resetSpeciesRemodel(sim, sp)
                    Toast.makeText(activity, "Restored ${sp.label} to natural Sanctuary anatomy.", Toast.LENGTH_SHORT).show()
                    dlgRef?.dismiss()
                })
            }
        }

        sv.addView(col)
        dlgRef = AlertDialog.Builder(activity)
            .setTitle("Grove Animal Remodeler & Interactive .OBJ Objects")
            .setView(sv)
            .setNegativeButton("Close", null)
            .create()
        dlgRef?.show()
    }

    /**
     * Phase 2 Interactive Physics Asset Compiler & Multi-Sim Hot-Swap Dialog:
     * Lets the engineer bind any `GroveEngineeringAndMaterialsTables` material (ρ, E, σ_y, k, C_d),
     * tune real-world scale & shell wall fill, inspect exact compiled Volume / Mass / CoM / 3×3 Inertia
     * Tensor / AABB / Capsule / Convex Hull / Aero Polars / Buoyancy & Crush Depth, and 1-tap Hot-Swap
     * into Sanctuary Grove, Flight Sim, Driving Sim, MechWarrior, Undersea Reef, or Space Sim!
     */
    fun showPhysicsCompilerAndHotSwapDialog(
        activity: Activity,
        currentMeshProvider: () -> WavefrontObjMesh,
        onCompiledUpdated: ((CompiledCadPhysicsAsset) -> Unit)? = null,
    ) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val materials = GroveEngineeringAndMaterialsTables.PHYSICAL_MATERIALS
        var selectedMat = lastCompiledAsset?.material ?: GroveEngineeringAndMaterialsTables.findMaterialSpec("mat:6061")
        var selectedScaleM = lastCompiledAsset?.scaleMeters ?: 4.4f
        var selectedFill01 = lastCompiledAsset?.shellFillFactor01 ?: 0.18f
        var compiled = SenviaCadPhysicsCompiler.compile(currentMeshProvider(), selectedMat, selectedScaleM, selectedFill01)
        lastCompiledAsset = compiled
        onCompiledUpdated?.invoke(compiled)

        val sv = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFF06161C.toInt())
        }

        fun hdr(txt: String): TextView = TextView(activity).apply {
            typeface = tf; textSize = 11.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = txt; setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
        }

        val reportView = TextView(activity).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setBackgroundColor(0xFF0B232B.toInt())
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
        }

        val matBtn = Button(activity).apply {
            typeface = tf; textSize = 10.2f; isAllCaps = false; setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0B232B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (4 * d).roundToInt() }
        }

        val scaleRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val fillRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val targetCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        var dlgRef: AlertDialog? = null

        fun recompileAndRefresh() {
            compiled = SenviaCadPhysicsCompiler.compile(currentMeshProvider(), selectedMat, selectedScaleM, selectedFill01)
            lastCompiledAsset = compiled
            onCompiledUpdated?.invoke(compiled)
            matBtn.text = "🧱 Material: ${selectedMat.name} (ρ=${selectedMat.densityKgM3.roundToInt()} kg/m³ • E=${selectedMat.youngsModulusGpa} GPa) ▾"
            reportView.text = compiled.toReportText()
        }

        matBtn.setOnClickListener {
            val labels = materials.map { m ->
                "${m.name}  [ρ=${m.densityKgM3.roundToInt()} | E=${m.youngsModulusGpa}GPa | σ_y=${m.yieldStrengthMpa.roundToInt()}MPa]"
            }.toTypedArray()
            AlertDialog.Builder(activity)
                .setTitle("Bind Engineering Material (GroveEngineeringAndMaterialsTables)")
                .setItems(labels) { _, idx ->
                    selectedMat = materials[idx]
                    recompileAndRefresh()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        val scalePresets = floatArrayOf(0.95f, 3.2f, 4.4f, 5.4f, 11.5f)
        val scaleLabels = arrayOf("0.95m", "3.2m", "4.4m", "5.4m", "11.5m")
        fun rebuildScaleRow() {
            scaleRow.removeAllViews()
            for (i in scalePresets.indices) {
                val svVal = scalePresets[i]
                val sel = abs(selectedScaleM - svVal) < 0.08f
                scaleRow.addView(Button(activity).apply {
                    typeface = tf; textSize = 9.5f; isAllCaps = false; text = scaleLabels[i]
                    setTextColor(if (sel) 0xFF04141A.toInt() else SenviaUiChrome.TEXT_ICE)
                    background = SenviaUiChrome.roundedPanel(
                        if (sel) SenviaUiChrome.ACCENT_GOLD else 0xFF0B232B.toInt(),
                        SenviaUiChrome.ACCENT_GOLD, 8f * d, 1,
                    )
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { rightMargin = (3 * d).roundToInt(); topMargin = (4 * d).roundToInt() }
                    setOnClickListener { selectedScaleM = svVal; rebuildScaleRow(); recompileAndRefresh() }
                })
            }
        }

        val fillPresets = floatArrayOf(0.10f, 0.18f, 0.35f, 0.65f, 1.00f)
        val fillLabels = arrayOf("10% Shell", "18% Frame", "35% Rib", "65% Thick", "100% Solid")
        fun rebuildFillRow() {
            fillRow.removeAllViews()
            for (i in fillPresets.indices) {
                val fv = fillPresets[i]
                val sel = abs(selectedFill01 - fv) < 0.03f
                fillRow.addView(Button(activity).apply {
                    typeface = tf; textSize = 8.8f; isAllCaps = false; text = fillLabels[i]
                    setTextColor(if (sel) 0xFF04141A.toInt() else SenviaUiChrome.TEXT_ICE)
                    background = SenviaUiChrome.roundedPanel(
                        if (sel) SenviaUiChrome.PRIMARY_CYAN else 0xFF0B232B.toInt(),
                        SenviaUiChrome.PRIMARY_CYAN, 8f * d, 1,
                    )
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { rightMargin = (3 * d).roundToInt(); topMargin = (4 * d).roundToInt() }
                    setOnClickListener { selectedFill01 = fv; rebuildFillRow(); recompileAndRefresh() }
                })
            }
        }

        fun rebuildTargets() {
            targetCol.removeAllViews()
            for (tgt in CadSimHotSwapTarget.values()) {
                val active = activeSimAssets[tgt]
                val badge = if (active != null) " [ACTIVE: ${active.title}]" else ""
                targetCol.addView(Button(activity).apply {
                    typeface = tf; textSize = 10.0f; isAllCaps = false; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "🚀 Hot-Swap -> ${tgt.label} (${tgt.roleSummary})$badge"
                    background = SenviaUiChrome.roundedPanel(
                        if (active != null) 0xFF10343E.toInt() else 0xFF0B232B.toInt(),
                        if (active != null) Color.parseColor("#34D399") else SenviaUiChrome.PRIMARY_CYAN,
                        10f * d, 1,
                    )
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = (5 * d).roundToInt() }
                    setOnClickListener {
                        // Compile at current user material + scale (or auto-fit scale if user taps fresh)
                        val assetToDeploy = SenviaCadPhysicsCompiler.compile(
                            currentMeshProvider(),
                            selectedMat,
                            selectedScaleM,
                            selectedFill01,
                        )
                        val saved = deployCompiledAssetToSim(activity, tgt, assetToDeploy)
                        Toast.makeText(
                            activity,
                            "Hot-swapped '${assetToDeploy.title}' (${String.format(Locale.US, "%.1f kg", assetToDeploy.massKg)}) into ${tgt.label}" +
                                if (saved != null) " + saved ${saved.name}" else "",
                            Toast.LENGTH_LONG,
                        ).show()
                        rebuildTargets()
                        dlgRef?.dismiss()
                    }
                })
            }
            if (activeSimAssets.isNotEmpty()) {
                targetCol.addView(Button(activity).apply {
                    typeface = tf; textSize = 9.8f; isAllCaps = false; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "↺ Restore Default Models in All Sims (${activeSimAssets.size} Active)"
                    background = SenviaUiChrome.roundedPanel(0xFF2B1014.toInt(), Color.parseColor("#EF4444"), 10f * d, 1)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = (7 * d).roundToInt() }
                    setOnClickListener {
                        activeSimAssets.clear()
                        Toast.makeText(activity, "Cleared hot-swapped CAD assets across all simulators.", Toast.LENGTH_SHORT).show()
                        rebuildTargets()
                    }
                })
            }
        }

        col.addView(hdr("1. MATERIAL BINDING (SI TABLES: ρ, E, G, ν, σ_y, k, c_p, C_d)"))
        col.addView(matBtn)
        col.addView(hdr("2. PHYSICAL SPAN (METERS) & STRUCTURAL WALL FILL FACTOR"))
        rebuildScaleRow()
        rebuildFillRow()
        col.addView(scaleRow)
        col.addView(fillRow)
        col.addView(hdr("3. COMPILED VOLUME, CoM, 3×3 INERTIA, HULLS, AERO & BUOYANCY"))
        col.addView(reportView)
        col.addView(hdr("4. LIVE MULTI-SIMULATOR HOT-SWAP BRIDGE"))
        rebuildTargets()
        col.addView(targetCol)

        recompileAndRefresh()
        sv.addView(col)
        dlgRef = AlertDialog.Builder(activity)
            .setTitle("⚙ CAD → Physics Asset Compiler & Hot-Swap")
            .setView(sv)
            .setNegativeButton("Close", null)
            .create()
        dlgRef?.show()
    }
}
