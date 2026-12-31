package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * CAB Multi-Level Generative Assembly Designer & 6-Phase Engineering Walkthrough:
 *   1. Present an Idea → 2. Napkin Sketch → 3. Material Selection →
 *   4. Define Components & Generative Depth (L0..L4) → 5. Plan of Manufacture → 6. Refine & Iterate.
 *
 * Unlike single-solid generators, decides automatically how many hierarchy levels and discrete
 * sub-components an assembly requires, keeping each component geometrically disjoint so CAD Studio
 * preserves independent selectable sub-meshes, material tints, exploded views, BOMs, and CAB-01 audits.
 */
object SenviaCabGenerativeAssemblyDesigner {

    enum class GenerativeHierarchyLevel(
        val depth: Int,
        val code: String,
        val title: String,
        val minParts: Int,
        val maxParts: Int,
    ) {
        L0_MONOLITHIC_PART(1, "L0", "1-Level Monolithic Solid Part", 1, 1),
        L1_JOINED_SUBASSEMBLY(2, "L1", "2-Level Joined Structural Sub-Assembly", 2, 4),
        L2_FUNCTIONAL_MODULE(3, "L2", "3-Level Electro-Mechanical / Optical Module", 4, 6),
        L3_MULTISUBSYSTEM_MACHINE(4, "L3", "4-Level Multi-Subsystem Mechanism", 6, 9),
        L4_SYSTEM_WITH_TOOLING(5, "L4", "5-Level Complete System + Assembly Jig", 8, 11),
    }

    data class CabDesignBrief(
        val ideaTitle: String,
        val archetypeId: String,
        val problemStatement: String,
        val movingParts: Boolean,
        val hasElectronics: Boolean,
        val sealedOrOptical: Boolean,
        val includeAssemblyJig: Boolean,
        val envelopeMm: Float = 220f,
        val targetLoadN: Float = 45f,
        val sketchAspectXY: Float = 1.0f,
        val sketchComplexity: Int = 1,
    )

    data class CabAssemblyComponentSpec(
        val partNumber: String,
        val name: String,
        val subsystemPath: String,
        val role: String,
        var materialId: String,
        val manufacturingProcess: String,
        val fitAndFastenerCallout: String,
        val assembledOffsetXYZ: Triple<Float, Float, Float>,
        val explodeVectorXYZ: Triple<Float, Float, Float>,
        val partScaleXYZ: Triple<Float, Float, Float>,
        val meshBuilder: () -> WavefrontObjMesh,
    )

    data class CabGeneratedAssembly(
        val brief: CabDesignBrief,
        val hierarchyLevel: GenerativeHierarchyLevel,
        val levelRationale: String,
        val revisionTag: String,
        val components: List<CabAssemblyComponentSpec>,
        val explode01: Float,
        val combinedMesh: WavefrontObjMesh,
        val subcomponentLabels: List<Pair<String, String>>,
        val componentRanges: List<IntRange>,
        val estimatedTotalMassKg: Float,
        val compatibilityWarnings: List<String>,
        val manufacturePlanMd: String,
        val bomCsv: String,
        val cab01Audit: SenviaCadCab01PipelineBridge.CadCab01DrawingAuditReport,
        val revisionLog: List<String>,
    )

    val ARCHETYPE_OPTIONS: List<Pair<String, String>> = listOf(
        "monolithic_gusset_bracket" to "Monolithic Gusset Bracket (L0 Solid)",
        "sealed_sensor_node" to "Sealed Field Sensor Node (L1/L2)",
        "stewardship_optical_lantern" to "Stewardship Optical Lantern (L2)",
        "cell_phone_robot_rover" to "Cell Phone Robot Rover (L3)",
        "micro_hydro_pelton_unit" to "Micro-Hydro Pelton Unit (L3/L4)",
        "sonoran_desert_adobe_hut" to "Sonoran Desert Adobe Hut (L2/L3 Textured)",
        "salish_cedar_longhouse" to "Salish Split-Cedar Longhouse (L2/L3 Textured)",
        "stonehenge_sarsen_trilithon" to "Stonehenge Sarsen Trilithon (Heritage L2)",
        "giza_pyramid_complex" to "Great Pyramid at Giza (Heritage L2)",
        "paleolithic_cave_fresco" to "Paleolithic Cave Paintings Alcove (Heritage L1)",
        "sanctuary_citadel_complex" to "Sanctuary Citadel & Library Cloister (L3/L4 Architecture)",
    )

    private val MATERIAL_CYCLE = listOf("mat:6061", "mat:304", "mat:316l", "mat:174ph", "mat:c360", "mat:cu110", "mat:boroglass", "mat:gfrp", "mat:cfqi", "mat:4140")

    @Volatile var lastAssembly: CabGeneratedAssembly? = null
        private set

    fun decideHierarchyLevel(brief: CabDesignBrief): GenerativeHierarchyLevel {
        var score = 0
        if (brief.movingParts) score += 2
        if (brief.hasElectronics) score += 2
        if (brief.sealedOrOptical) score += 1
        if (brief.targetLoadN >= 120f) score += 1
        if (brief.sketchComplexity >= 3) score += 1
        if (brief.envelopeMm >= 4000f) score += 2
        if (brief.includeAssemblyJig) score += 2
        return when {
            brief.includeAssemblyJig && score >= 5 -> GenerativeHierarchyLevel.L4_SYSTEM_WITH_TOOLING
            score >= 5 -> GenerativeHierarchyLevel.L3_MULTISUBSYSTEM_MACHINE
            score >= 3 -> GenerativeHierarchyLevel.L2_FUNCTIONAL_MODULE
            score >= 1 -> GenerativeHierarchyLevel.L1_JOINED_SUBASSEMBLY
            else -> GenerativeHierarchyLevel.L0_MONOLITHIC_PART
        }
    }

    fun explainHierarchyChoice(brief: CabDesignBrief, lvl: GenerativeHierarchyLevel): String {
        val reasons = ArrayList<String>()
        if (brief.movingParts) reasons.add("moving axes require separate bearings/shaft/rotor")
        if (brief.hasElectronics) reasons.add("embedded PCB demands isolated FR-4 deck & service cover")
        if (brief.sealedOrOptical) reasons.add("optical/fluid seal separates glass window & bezel")
        if (brief.includeAssemblyJig) reasons.add("assembly jig requested for repeatable alignment")
        if (reasons.isEmpty()) reasons.add("single static load path needs no fastener joints")
        return "Selected ${lvl.code} (${lvl.title}, ${lvl.minParts}..${lvl.maxParts} parts) because: ${reasons.joinToString("; ")}."
    }

    fun defaultBriefForArchetype(archetypeId: String): CabDesignBrief = when (archetypeId.trim().lowercase(Locale.US)) {
        "monolithic_gusset_bracket" -> CabDesignBrief(
            ideaTitle = "Gusset_Load_Bracket",
            archetypeId = "monolithic_gusset_bracket",
            problemStatement = "Simple static 90-degree load bracket where a monolithic billet/extrusion eliminates fasteners.",
            movingParts = false, hasElectronics = false, sealedOrOptical = false, includeAssemblyJig = false,
            envelopeMm = 140f, targetLoadN = 65f,
        )
        "sealed_sensor_node" -> CabDesignBrief(
            ideaTitle = "Sealed_Sensor_Node",
            archetypeId = "sealed_sensor_node",
            problemStatement = "Weather-resistant environmental node with FR-4 PCB, O-ring bezel, and optical viewport.",
            movingParts = false, hasElectronics = true, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 160f, targetLoadN = 25f,
        )
        "stewardship_optical_lantern" -> CabDesignBrief(
            ideaTitle = "Stewardship_Optical_Lantern",
            archetypeId = "stewardship_optical_lantern",
            problemStatement = "Serviceable brass/aluminum field lantern with borosilicate chimney, LED driver ring & bail handle.",
            movingParts = false, hasElectronics = true, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 210f, targetLoadN = 35f,
        )
        "micro_hydro_pelton_unit" -> CabDesignBrief(
            ideaTitle = "Micro_Hydro_Pelton_Unit",
            archetypeId = "micro_hydro_pelton_unit",
            problemStatement = "Creek-side micro-hydro Pelton turbine with 316L volute, runner wheel, 17-4PH shaft, rectifier box & alignment jig.",
            movingParts = true, hasElectronics = true, sealedOrOptical = true, includeAssemblyJig = true,
            envelopeMm = 320f, targetLoadN = 180f,
        )
        "sonoran_desert_adobe_hut" -> CabDesignBrief(
            ideaTitle = "Sonoran_Desert_Adobe_Hut",
            archetypeId = "sonoran_desert_adobe_hut",
            problemStatement = "Sun-dried earthen adobe mudbrick dwelling with stone plinth, projecting pine vigas roof, parapet, canales spout, mesquite doorway & corner horno oven.",
            movingParts = false, hasElectronics = false, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 4800f, targetLoadN = 280f, sketchComplexity = 3,
        )
        "salish_cedar_longhouse" -> CabDesignBrief(
            ideaTitle = "Salish_Cedar_Longhouse",
            archetypeId = "salish_cedar_longhouse",
            problemStatement = "Coast Salish Western Red Cedar split-plank longhouse with carved corner house-posts, shed roof, Bernoulli smoke vent & elevated cedar bench.",
            movingParts = false, hasElectronics = false, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 9200f, targetLoadN = 320f, sketchComplexity = 3,
        )
        "stonehenge_sarsen_trilithon" -> CabDesignBrief(
            ideaTitle = "Stonehenge_Sarsen_Trilithon",
            archetypeId = "stonehenge_sarsen_trilithon",
            problemStatement = "Solstice-aligned sarsen uprights with mortise-and-tenon lintel crown, bluestone arc & Heel Stone.",
            movingParts = false, hasElectronics = false, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 30000f, targetLoadN = 900f, sketchComplexity = 3,
        )
        "giza_pyramid_complex" -> CabDesignBrief(
            ideaTitle = "Giza_Khufu_Pyramid",
            archetypeId = "giza_pyramid_complex",
            problemStatement = "Stepped nummulitic limestone pyramid courses at seked 5.5 (51.84 deg) crowned by electrum-gold benben capstone.",
            movingParts = false, hasElectronics = false, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 230000f, targetLoadN = 1200f, sketchComplexity = 3,
        )
        "paleolithic_cave_fresco" -> CabDesignBrief(
            ideaTitle = "Paleolithic_Cave_Fresco_Alcove",
            archetypeId = "paleolithic_cave_fresco",
            problemStatement = "Karst travertine overhang featuring hematite red ochre, goethite yellow & manganese charcoal fauna frescoes illuminated by stone tallow lamp.",
            movingParts = false, hasElectronics = false, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 6500f, targetLoadN = 400f, sketchComplexity = 2,
        )
        "sanctuary_citadel_complex" -> CabDesignBrief(
            ideaTitle = "Sanctuary_Citadel_Complex",
            archetypeId = "sanctuary_citadel_complex",
            problemStatement = "Three-wing Sanctuary Citadel unifying the West Observatory Rotunda, Central Stone Library Scriptorium, East Botanical Conservatory Arcade, covered cloisters, and south processional forecourt.",
            movingParts = false, hasElectronics = false, sealedOrOptical = true, includeAssemblyJig = false,
            envelopeMm = 26000f, targetLoadN = 680f, sketchComplexity = 3,
        )
        else -> CabDesignBrief(
            ideaTitle = "CellBot_Rover_Mk1",
            archetypeId = "cell_phone_robot_rover",
            problemStatement = "Non-assuming cell phone robot rover with dual drive pods, tilt cradle, FR-4 reflex spine PCB, bumper bar & SSD1306 bezel.",
            movingParts = true, hasElectronics = true, sealedOrOptical = false, includeAssemblyJig = false,
            envelopeMm = 260f, targetLoadN = 60f, sketchComplexity = 3,
        )
    }

    private fun part(
        pn: String,
        name: String,
        path: String,
        role: String,
        mat: String,
        proc: String,
        fit: String,
        off: Triple<Float, Float, Float>,
        exp: Triple<Float, Float, Float>,
        sc: Triple<Float, Float, Float>,
        builder: () -> WavefrontObjMesh,
    ) = CabAssemblyComponentSpec(pn, name, path, role, mat, proc, fit, off, exp, sc, builder)

    fun buildComponentSpecs(brief: CabDesignBrief, lvl: GenerativeHierarchyLevel): List<CabAssemblyComponentSpec> {
        val asp = brief.sketchAspectXY.coerceIn(0.65f, 1.65f)
        val arch = brief.archetypeId.lowercase(Locale.US)
        val specs = ArrayList<CabAssemblyComponentSpec>()
        when (arch) {
            "monolithic_gusset_bracket" -> {
                val lPoly = listOf(-0.68f to -0.62f, 0.68f to -0.62f, 0.68f to -0.22f, -0.22f to -0.22f, -0.22f to 0.66f, -0.68f to 0.66f)
                specs.add(part("CAB-100", "Monolithic_L_Bracket", "Sys > Bracket", "Primary static load gusset", "mat:6061", "CNC 3-Axis Mill (1 setup)", "Datum A/B ±0.10 mm | 4× Ø6.4 clearance", Triple(0f, 0f, 0f), Triple(0f, 0f, 0f), Triple(1f * asp, 1f, 0.8f)) {
                    SenviaCadSketchAndLatheStudio.buildExtrudedContourMesh("Monolithic_L_Bracket", lPoly, 0.42f, 0.03f)
                })
            }
            "sealed_sensor_node" -> {
                specs.add(part("CAB-101", "Housing_Base", "Sys > Enclosure > Base", "Structural cavity & mounting ears", "mat:6061", "CNC Mill / Cast", "Datum A flat 0.05 mm", Triple(0f, -0.28f, 0f), Triple(0f, -0.4f, 0f), Triple(0.85f * asp, 0.24f, 0.68f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
                specs.add(part("CAB-102", "Sensor_FR4_PCB", "Sys > Electronics > PCB", "Signal conditioning board", "mat:gfrp", "FR-4 1.6mm ENIG PCB", "4× M3 nylon standoffs", Triple(0f, -0.02f, 0f), Triple(0f, 0.0f, 0f), Triple(0.68f * asp, 0.05f, 0.52f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
                specs.add(part("CAB-103", "ORing_Bezel_Ring", "Sys > Seal > Bezel", "Compression gland ring", "mat:304", "Lathe / CNC Turn", "ISO H8/f7 gland | 4× M3×10", Triple(0f, 0.24f, 0f), Triple(0f, 0.35f, 0f), Triple(0.54f, 0.14f, 0.54f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.HOLLOW_TUBE) })
                specs.add(part("CAB-104", "Borosilicate_Window", "Sys > Optics > Lens", "Optical transmission pane", "mat:boroglass", "Ground optical blank", "Silicone O-ring 1.8mm CS", Triple(0f, 0.44f, 0f), Triple(0f, 0.72f, 0f), Triple(0.42f, 0.06f, 0.42f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
            }
            "stewardship_optical_lantern" -> {
                specs.add(part("CAB-201", "Weighted_Footing", "Sys > Base > Footing", "Low CoM tipping stability", "mat:c360", "CNC Turn + Chamfer", "M6 base boss", Triple(0f, -0.66f, 0f), Triple(0f, -0.55f, 0f), Triple(0.52f, 0.10f, 0.52f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
                specs.add(part("CAB-202", "Fuel_Cell_Reservoir", "Sys > Base > Body", "Core battery/fuel chamber", "mat:6061", "Lathe Spin + Anodize", "ISO H7/g6 slip cap", Triple(0f, -0.34f, 0f), Triple(0f, -0.25f, 0f), Triple(0.42f, 0.22f, 0.42f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
                specs.add(part("CAB-203", "LED_Driver_Ring", "Sys > Electronics > Driver", "Constant-current ring PCB", "mat:gfrp", "FR-4 1.6mm ENIG", "3× M2.5 brass standoffs", Triple(0f, -0.05f, 0f), Triple(0f, 0.02f, 0f), Triple(0.36f, 0.04f, 0.36f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
                specs.add(part("CAB-204", "Borosilicate_Chimney", "Sys > Optics > Globe", "Diffusive optical enclosure + 6-strut brass guard cage", "mat:boroglass", "Blown Glass + Turned Cage", "EPDM seat cushion", Triple(0f, 0.26f, 0f), Triple(0f, 0.30f, 0f), Triple(0.38f, 0.28f, 0.38f)) { SenviaCabArchitecturalComponents.buildDetailedLanternCageMesh() })
                specs.add(part("CAB-205", "Vented_Crown_Cap", "Sys > Top > Cap", "Rain-shedding thermal vent", "mat:c360", "Press-Form + Deburr", "3× radial tie rods", Triple(0f, 0.62f, 0f), Triple(0f, 0.65f, 0f), Triple(0.46f, 0.12f, 0.46f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CONE) })
                specs.add(part("CAB-206", "Swept_Bail_Handle", "Sys > Carry > Bail", "Balanced carrying arc", "mat:304", "CNC Wire Bend", "2× clevis pins Ø4 mm", Triple(0f, 0.80f, 0f), Triple(0f, 0.96f, 0f), Triple(0.46f, 0.26f, 0.12f)) {
                    SenviaCadSketchAndLatheStudio.buildSweptTubeMesh("Bail_Handle", listOf(-0.6f to -0.2f, -0.45f to 0.45f, 0f to 0.68f, 0.45f to 0.45f, 0.6f to -0.2f), 0.08f, 12, 1)
                })
            }
            "micro_hydro_pelton_unit" -> {
                specs.add(part("CAB-301", "Volute_Lower_Case", "Sys > Housing > Lower", "Split flanged splash containment & mount foot", "mat:316l", "5-Axis CNC / Weld", "Datum A flange ±0.08mm", Triple(0f, -0.34f, 0f), Triple(0f, -0.48f, 0f), Triple(0.76f, 0.22f, 0.62f)) { SenviaCabArchitecturalComponents.buildDetailedPeltonVoluteMesh() })
                specs.add(part("CAB-302", "Pelton_Runner_Wheel", "Sys > Rotor > Runner", "Impulse bucket wheel", "mat:174ph", "CNC Mill / Balance G2.5", "Keyed bore H7/k6", Triple(0f, 0.0f, 0f), Triple(0f, 0.05f, 0f), Triple(0.46f, 0.18f, 0.46f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.SPUR_GEAR) })
                specs.add(part("CAB-303", "Main_Drive_Shaft", "Sys > Rotor > Shaft", "Torque transmission", "mat:174ph", "Precision Turn + Grind", "Bearing journal 6001-2RS", Triple(0f, 0.02f, 0f), Triple(0f, 0.30f, 0.35f), Triple(0.09f, 0.56f, 0.09f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
                specs.add(part("CAB-304", "Nozzle_Jet_Boss", "Sys > Hydraulics > Nozzle", "High-velocity jet inlet", "mat:316l", "CNC Turn + Bore", "1/2\" NPT thread + seal", Triple(-0.78f, -0.18f, 0f), Triple(-0.62f, 0f, 0f), Triple(0.28f, 0.16f, 0.16f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CONE) })
                specs.add(part("CAB-305", "Stator_Gen_Ring", "Sys > Generator > Stator", "Permanent-magnet copper winding frame", "mat:cu110", "CNC Turn + Wind + Coat", "Radial airgap 0.6 mm", Triple(0f, 0.34f, 0f), Triple(0f, 0.48f, 0f), Triple(0.42f, 0.16f, 0.42f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.TORUS) })
                specs.add(part("CAB-306", "Upper_Volute_Cover", "Sys > Housing > Upper", "Removable service shroud", "mat:316l", "Laser Cut + Form", "6× M5×16 SS316 @ 4.5 N·m", Triple(0f, 0.56f, 0f), Triple(0f, 0.80f, 0f), Triple(0.66f, 0.14f, 0.56f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
                specs.add(part("CAB-307", "Rectifier_PCB_Box", "Sys > Electronics > Reg", "3-phase bridge & MPPT", "mat:gfrp", "FR-4 Conformal Coat", "IP65 PG7 cable gland", Triple(0.76f, 0.18f, 0f), Triple(0.58f, 0.25f, 0f), Triple(0.28f, 0.22f, 0.32f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
            }
            "sonoran_desert_adobe_hut" -> {
                specs.add(part("ADB-01", "Rammed_Stone_Plinth", "Site > Foundation > Plinth", "Moisture splashback plinth", "mat:basalt", "Dry-laid Limestone Ashlar", "Level datum ±15 mm", Triple(0f, -0.46f, 0f), Triple(0f, -0.35f, 0f), Triple(0.92f * asp, 0.10f, 0.72f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Rammed_Stone_Plinth", 6) })
                specs.add(part("ADB-02", "Adobe_Mudbrick_Walls", "Envelope > Walls > Mudbrick", "Sun-dried clay/straw thermal mass", "mat:adobe", "Running-Bond Adobe Brick", "350 mm wall | 10-12 hr lag", Triple(0f, 0.02f, 0f), Triple(0f, 0.02f, 0f), Triple(0.82f * asp, 0.38f, 0.62f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Adobe_Mudbrick_Walls", 6) })
                specs.add(part("ADB-03", "Earthen_Parapet_Crown", "Envelope > Roof > Parapet", "Monsoon rain parapet & lime cap", "mat:adobe", "Plastered Mudbrick Course", "1:4 lime-sand cap", Triple(0f, 0.50f, -0.54f), Triple(0f, 0.42f, -0.25f), Triple(0.84f * asp, 0.09f, 0.08f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Earthen_Parapet_Crown", 6) })
                specs.add(part("ADB-04", "Timber_Vigas_Roof_Deck", "Structure > Roof > Vigas", "Peeled pine beams & latillas", "mat:cedar", "Adzed Pole Framing", "0.28 m overhang drain", Triple(0f, 0.45f, 0.04f), Triple(0f, 0.46f, 0.04f), Triple(0.90f * asp, 0.06f, 0.74f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Timber_Vigas_Roof_Deck", 6) })
                specs.add(part("ADB-05", "Mesquite_Lintel_Doorway", "Envelope > Entry > Door", "Recessed lintel & timber leaf", "mat:cedar", "Mortised Timber Jamb", "Clear opening 900×1850 mm", Triple(0f, -0.09f, 0.64f), Triple(0f, 0.0f, 0.38f), Triple(0.22f, 0.27f, 0.05f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Mesquite_Lintel_Doorway", 6) })
                specs.add(part("ADB-06", "Corner_Horno_Hearth", "Hearth > Oven > Horno", "Beehive outdoor baking kiln", "mat:adobe", "Radial Mudbrick Dome", "Flue vent Ø110 mm", Triple(0.96f * asp, -0.14f, 0.32f), Triple(0.45f, -0.04f, 0.18f), Triple(0.22f, 0.28f, 0.22f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CONE) })
            }
            "salish_cedar_longhouse" -> {
                specs.add(part("SLH-01", "Gravel_Sill_Plinth", "Site > Foundation > Sill", "Drainage skirt & boulder pads", "mat:sarsen", "River-Stone Pad", "Pitch 1:10 runoff", Triple(0f, -0.44f, 0f), Triple(0f, -0.32f, 0f), Triple(1.02f * asp, 0.09f, 0.66f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Gravel_Sill_Plinth", 6) })
                specs.add(part("SLH-02", "Cedar_Plank_Shell", "Envelope > Walls > Planks", "Split Thuja plicata horizontal planks", "mat:salish", "Wedge-Split Clapboard", "Cedar withe lashings", Triple(0f, 0.0f, 0f), Triple(0f, 0.0f, 0f), Triple(0.92f * asp, 0.36f, 0.56f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Cedar_Plank_Shell", 6) })
                specs.add(part("SLH-03", "Carved_West_HousePost", "Structure > Post > West", "Primary ridge-bearing house post", "mat:cedar", "Adzed Red Cedar Log", "Mortise saddle joint", Triple(-0.56f * asp, 0.02f, 0.58f), Triple(-0.28f, 0.04f, 0.32f), Triple(0.09f, 0.44f, 0.09f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
                specs.add(part("SLH-04", "Carved_East_HousePost", "Structure > Post > East", "Primary ridge-bearing house post", "mat:cedar", "Adzed Red Cedar Log", "Mortise saddle joint", Triple(0.56f * asp, 0.02f, 0.58f), Triple(0.28f, 0.04f, 0.32f), Triple(0.09f, 0.44f, 0.09f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
                specs.add(part("SLH-05", "Split_Cedar_Shed_Roof", "Envelope > Roof > Boards", "Overlapping rain-shedding roof", "mat:salish", "Split Cedar Planks", "600 mm eaves overhang", Triple(0f, 0.44f, 0f), Triple(0f, 0.48f, 0f), Triple(1.04f * asp, 0.11f, 0.68f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.WEDGE) })
                specs.add(part("SLH-06", "Bernoulli_Smoke_Vent", "HVAC > Roof > Vent", "Sliding plank smoke louver", "mat:cedar", "Loose Cedar Slide Board", "Adjustable windward draft", Triple(0f, 0.56f, 0f), Triple(0f, 0.72f, 0f), Triple(0.28f, 0.06f, 0.22f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Bernoulli_Smoke_Vent", 6) })
            }
            "stonehenge_sarsen_trilithon" -> {
                specs.add(part("STH-01", "Chalk_Henge_Deck", "Site > Earthwork > Bank", "Salisbury Plain chalk datum ring", "mat:sarsen", "Excavated Bank & Ditch", "Solstice NE 51.2 deg", Triple(0f, -0.46f, 0f), Triple(0f, -0.42f, 0f), Triple(1.02f * asp, 0.08f, 1.02f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) })
                specs.add(part("STH-02", "West_Sarsen_Upright", "Megalith > Trilithon > West", "25-ton silicified sandstone orthostat", "mat:sarsen", "Maul-Dressed Megalith", "Mortise tenon dome", Triple(-0.42f, 0.06f, 0f), Triple(-0.46f, 0.08f, 0f), Triple(0.18f, 0.48f, 0.16f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("West_Sarsen_Upright", 6) })
                specs.add(part("STH-03", "East_Sarsen_Upright", "Megalith > Trilithon > East", "25-ton silicified sandstone orthostat", "mat:sarsen", "Maul-Dressed Megalith", "Mortise tenon dome", Triple(0.42f, 0.06f, 0f), Triple(0.46f, 0.08f, 0f), Triple(0.18f, 0.48f, 0.16f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("East_Sarsen_Upright", 6) })
                specs.add(part("STH-04", "Trilithon_Lintel_Crown", "Megalith > Trilithon > Lintel", "Curved toggle-joint lintel", "mat:sarsen", "Mortise & Tenon Dressed", "Zero mortar interlock", Triple(0f, 0.62f, 0f), Triple(0f, 0.72f, 0f), Triple(0.68f, 0.14f, 0.22f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Trilithon_Lintel_Crown", 6) })
                specs.add(part("STH-05", "Outer_Arc_Upright_NW", "Megalith > Circle > NW", "Ring azimuth marker", "mat:sarsen", "Hammer-Dressed Stone", "Radial center 15 m", Triple(-0.78f, -0.02f, -0.56f), Triple(-0.55f, 0.05f, -0.45f), Triple(0.14f, 0.36f, 0.12f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Outer_Arc_Upright_NW", 6) })
                specs.add(part("STH-06", "Outer_Arc_Upright_NE", "Megalith > Circle > NE", "Solstice Heel-line marker", "mat:sarsen", "Hammer-Dressed Stone", "Azimuth 51.2 deg NE", Triple(0.78f, -0.02f, -0.56f), Triple(0.55f, 0.05f, -0.45f), Triple(0.14f, 0.36f, 0.12f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Outer_Arc_Upright_NE", 6) })
            }
            "giza_pyramid_complex" -> {
                specs.add(part("GIZ-01", "Plateau_Bedrock_Base", "Site > Giza > Bedrock", "Leveled limestone plateau datum", "mat:limestone", "Water-Level Trench Survey", "±21 mm over 230 m", Triple(0f, -0.48f, 0f), Triple(0f, -0.42f, 0f), Triple(1.05f, 0.07f, 1.05f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Plateau_Bedrock_Base", 6) })
                specs.add(part("GIZ-02", "Core_Tier_Lower", "Structure > Courses > T1", "Lower nummulitic ashlar course", "mat:limestone", "Dressed Limestone Block", "True N ±3'36\"", Triple(0f, -0.26f, 0f), Triple(0f, -0.18f, 0f), Triple(0.92f, 0.16f, 0.92f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Core_Tier_Lower", 6) })
                specs.add(part("GIZ-03", "Core_Tier_Mid", "Structure > Courses > T2", "Mid battered casing course", "mat:limestone", "Fine Tura Limestone", "Seked 5.5 (51.84°)", Triple(0f, 0.04f, 0f), Triple(0f, 0.14f, 0f), Triple(0.66f, 0.16f, 0.66f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Core_Tier_Mid", 6) })
                specs.add(part("GIZ-04", "Core_Tier_Upper", "Structure > Courses > T3", "Upper king-chamber tier", "mat:limestone", "Precision Gypsum Bed", "Load-relief granite core", Triple(0f, 0.34f, 0f), Triple(0f, 0.46f, 0f), Triple(0.40f, 0.16f, 0.40f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Core_Tier_Upper", 6) })
                specs.add(part("GIZ-05", "Benben_Electrum_Capstone", "Crown > Apex > Benben", "Pyramidion solar capstone", "mat:c360", "Gilded Electrum / Brass", "Exact apex datum", Triple(0f, 0.64f, 0f), Triple(0f, 0.88f, 0f), Triple(0.22f, 0.20f, 0.22f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CONE) })
            }
            "paleolithic_cave_fresco" -> {
                specs.add(part("CAV-01", "Karst_Floor_Shelf", "Site > Alcove > Floor", "Natural limestone cavern bench", "mat:basalt", "Karst Shelf Strata", "Dry drip-line shelter", Triple(0f, -0.44f, 0f), Triple(0f, -0.38f, 0f), Triple(0.96f, 0.10f, 0.72f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Karst_Floor_Shelf", 6) })
                specs.add(part("CAV-02", "Ochre_Fresco_Panel", "Art > Wall > Fresco", "Hematite red, yellow ochre & charcoal fauna", "mat:ochre", "Mineral Pigment Wash", "36,000 BP inorganic", Triple(0f, 0.08f, -0.34f), Triple(0f, 0.14f, -0.48f), Triple(0.92f, 0.44f, 0.14f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Ochre_Fresco_Panel", 6) })
                specs.add(part("CAV-03", "Travertine_Overhang", "Site > Alcove > Ceiling", "Reflective smoke-shielding arch", "mat:basalt", "Karst Limestone Dome", "Draft clears tallow smoke", Triple(0f, 0.56f, 0.08f), Triple(0f, 0.78f, 0.10f), Triple(0.98f, 0.14f, 0.64f)) { com.senvia.workspace.render.SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh("Travertine_Overhang", 6) })
                specs.add(part("CAV-04", "Carved_Tallow_Lamp", "Light > Hearth > Lamp", "Limestone fat-burning wick dish", "mat:c360", "Pecked Stone Hollow", "Warm ~1900K firelight", Triple(0.28f, -0.26f, 0.28f), Triple(0.22f, -0.05f, 0.36f), Triple(0.16f, 0.08f, 0.16f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.TORUS) })
            }
            "sanctuary_citadel_complex" -> {
                specs.addAll(SenviaCabArchitecturalComponents.buildSanctuaryCitadelSpecs(asp))
            }
            else -> {
                // cell_phone_robot_rover (L3 8-part assembly with detailed compound sub-meshes & contrasting materials)
                specs.add(part("CAB-401", "Chassis_Base_Deck", "Sys > Chassis > Deck", "Stiffened rigid sensor/motor deck with side rails & bosses", "mat:6061", "CNC Waterjet / Mill", "Datum A flat | M3 grid 20 mm", Triple(0f, -0.22f, 0f), Triple(0f, -0.18f, 0f), Triple(0.78f * asp, 0.14f, 0.58f)) { SenviaCabArchitecturalComponents.buildDetailedChassisDeckMesh() })
                specs.add(part("CAB-402", "Left_Drive_Pod", "Sys > Drive > Left", "Geared motor barrel + hub + tread ring", "mat:cfqi", "CFRP / 3D Print PETG-CF", "4× M3×8 SHCS @ 0.9 N·m", Triple(-0.78f * asp, -0.34f, 0f), Triple(-0.52f, -0.22f, 0f), Triple(0.24f, 0.30f, 0.30f)) { SenviaCabArchitecturalComponents.buildDetailedDrivePodMesh() })
                specs.add(part("CAB-403", "Right_Drive_Pod", "Sys > Drive > Right", "Geared motor barrel + hub + tread ring", "mat:cfqi", "CFRP / 3D Print PETG-CF", "4× M3×8 SHCS @ 0.9 N·m", Triple(0.78f * asp, -0.34f, 0f), Triple(0.52f, -0.22f, 0f), Triple(0.24f, 0.30f, 0.30f)) { SenviaCabArchitecturalComponents.buildDetailedDrivePodMesh() })
                specs.add(part("CAB-404", "Reflex_Spine_PCB", "Sys > Electronics > Spine", "High-Z boot MCU + E-Stop board", "mat:gfrp", "FR-4 1.6mm ENIG PCB", "4× M3 brass standoffs 10 mm", Triple(0f, 0.04f, -0.06f), Triple(0f, 0.16f, -0.22f), Triple(0.56f * asp, 0.04f, 0.38f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
                specs.add(part("CAB-405", "Phone_Tilt_Cradle", "Sys > Payload > Cradle", "Cushioned Android cortex mount", "mat:304", "Sheet Bend + Foam Pad", "Tool-less thumbscrew tilt", Triple(0f, 0.36f, -0.18f), Triple(0f, 0.56f, -0.25f), Triple(0.46f, 0.28f, 0.10f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.WEDGE) })
                specs.add(part("CAB-406", "Bumper_Cliff_Bar", "Sys > Safety > EStop", "Hardware NC bumper & cliff bar", "mat:cu110", "CNC Bend + Microswitch", "Active-LOW <2 ms override", Triple(0f, -0.22f, 0.72f), Triple(0f, -0.12f, 0.56f), Triple(0.72f * asp, 0.08f, 0.09f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
                specs.add(part("CAB-407", "SSD1306_Face_Bezel", "Sys > HMI > OLED", "128×64 expressive face shroud", "mat:boroglass", "Printed Bezel + Glass", "I²C 0x3C ribbon clearance", Triple(0f, 0.26f, 0.38f), Triple(0f, 0.42f, 0.48f), Triple(0.30f, 0.16f, 0.06f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
                specs.add(part("CAB-408", "Rear_Standoff_Pack", "Sys > Chassis > Fasteners", "Load-bearing M3 standoff pair", "mat:c360", "Turned Brass C360", "M3×12 + split lockwasher", Triple(0f, -0.06f, -0.52f), Triple(0f, -0.14f, -0.52f), Triple(0.18f, 0.12f, 0.12f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.TORUS) })
            }
        }
        // Add alignment jig whenever L4 tooling is selected
        if (lvl == GenerativeHierarchyLevel.L4_SYSTEM_WITH_TOOLING || brief.includeAssemblyJig) {
            specs.add(part("CAB-900", "Assembly_Datum_Jig", "Sys > Tooling > Jig", "Repeatable datum fixture & clamp plate", "mat:gfrp", "CNC Routed Phenolic / FR-4", "2× Ø6 mm dowel pins H7", Triple(0f, -0.78f, 0f), Triple(0f, -0.92f, 0f), Triple(0.95f * asp, 0.06f, 0.78f)) { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) })
        }
        return specs
    }

    private fun scaleMeshNonUniform(m: WavefrontObjMesh, sx: Float, sy: Float, sz: Float): WavefrontObjMesh {
        val out = FloatArray(m.verticesXYZ.size)
        var i = 0
        while (i < m.verticesXYZ.size) {
            out[i] = m.verticesXYZ[i] * sx
            out[i + 1] = m.verticesXYZ[i + 1] * sy
            out[i + 2] = m.verticesXYZ[i + 2] * sz
            i += 3
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(m.title, out, m.triIndices, normalize = false)
    }

    fun synthesizeAssembly(
        brief: CabDesignBrief,
        explode01: Float = 0.0f,
        customSpecs: List<CabAssemblyComponentSpec>? = null,
        revisionTag: String = "Rev A",
        priorLog: List<String> = emptyList(),
        context: Context? = null,
    ): CabGeneratedAssembly {
        val lvl = decideHierarchyLevel(brief)
        val rationale = explainHierarchyChoice(brief, lvl)
        val specs = customSpecs ?: buildComponentSpecs(brief, lvl)
        val expFactor = 0.015f + explode01.coerceIn(0f, 1f) * 0.55f

        val allVerts = ArrayList<Float>(specs.size * 512)
        val allTris = ArrayList<Int>(specs.size * 768)
        val labels = ArrayList<Pair<String, String>>(specs.size)
        val ranges = ArrayList<IntRange>(specs.size)
        val compatWarnings = ArrayList<String>()
        var totalMass = 0f

        for (spec in specs) {
            val raw = spec.meshBuilder()
            val scaled = scaleMeshNonUniform(raw, spec.partScaleXYZ.first, spec.partScaleXYZ.second, spec.partScaleXYZ.third)
            val ox = spec.assembledOffsetXYZ.first + spec.explodeVectorXYZ.first * expFactor
            val oy = spec.assembledOffsetXYZ.second + spec.explodeVectorXYZ.second * expFactor
            val oz = spec.assembledOffsetXYZ.third + spec.explodeVectorXYZ.third * expFactor
            val vBase = allVerts.size / 3
            var vi = 0
            while (vi < scaled.verticesXYZ.size) {
                allVerts.add(scaled.verticesXYZ[vi] + ox)
                allVerts.add(scaled.verticesXYZ[vi + 1] + oy)
                allVerts.add(scaled.verticesXYZ[vi + 2] + oz)
                vi += 3
            }
            val tStart = allTris.size / 3
            for (idx in scaled.triIndices) allTris.add(idx + vBase)
            val tEnd = (allTris.size / 3) - 1
            ranges.add(tStart..tEnd)
            labels.add("${spec.partNumber}_${spec.name}" to spec.materialId)

            val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(spec.materialId)
            val approxVolM3 = max(1e-6f, abs(spec.partScaleXYZ.first * spec.partScaleXYZ.second * spec.partScaleXYZ.third) * 0.0028f * (brief.envelopeMm / 200f))
            totalMass += mat.densityKgM3 * approxVolM3
        }

        // Check material pairing compatibility (galvanic corrosion / CTE mismatch)
        val matIds = specs.map { it.materialId }.toSet()
        if ("mat:cfqi" in matIds && "mat:6061" in matIds) {
            compatWarnings.add("Galvanic risk: Carbon/Epoxy (mat:cfqi) touching Al 6061 (mat:6061) — add GFRP/PTFE isolation washer.")
        }
        if ("mat:boroglass" in matIds && ("mat:304" in matIds || "mat:6061" in matIds)) {
            compatWarnings.add("CTE / brittle seat note: Borosilicate glass seated on metal requires silicone/EPDM compliance gasket.")
        }
        if (specs.size > 1 && specs.none { it.materialId == "mat:gfrp" } && brief.hasElectronics) {
            compatWarnings.add("Electronics flag active but no FR-4 (mat:gfrp) carrier board assigned.")
        }

        val combined = SenviaWavefrontObjIo.buildMeshFromRaw(
            "${brief.ideaTitle}_${revisionTag.replace(' ', '_')}",
            allVerts.toFloatArray(),
            allTris.toIntArray(),
            normalize = true,
        )
        val audit = SenviaCadCab01PipelineBridge.auditMeshAndDrawings(
            context = context,
            mesh = combined,
            scaleMeters = (brief.envelopeMm / 1000f).coerceIn(0.08f, 4f),
            shellFill01 = 0.28f,
            origin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.PARAMETRIC_PRIMITIVE,
        )

        val mfgPlan = buildString {
            appendLine("# Plan of Manufacture — ${brief.ideaTitle} ($revisionTag)")
            appendLine("- **Hierarchy:** ${lvl.code} — ${lvl.title} (${specs.size} discrete components)")
            appendLine("- **Rationale:** $rationale")
            appendLine("- **Envelope:** ${brief.envelopeMm.roundToInt()} mm | **Target Load:** ${brief.targetLoadN.roundToInt()} N | **Est. Mass:** ${"%.3f".format(Locale.US, totalMass)} kg")
            appendLine()
            appendLine("## Ordered Routing Steps")
            appendLine("- **Op 10 — Raw Stock & Incoming Material Certs:** Verify mill certs for ${matIds.joinToString(", ")}.")
            specs.forEachIndexed { i, sp ->
                val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(sp.materialId)
                appendLine("- **Op ${20 + i * 10} — ${sp.partNumber} ${sp.name}:** ${sp.manufacturingProcess} | Material: ${mat.name} | Fit/Fastener: ${sp.fitAndFastenerCallout}")
            }
            appendLine("- **Op ${20 + specs.size * 10} — Sub-Assembly Torque & Alignment:** Assemble bottom-up from Datum A; apply threadlocker on vibration joints.")
            appendLine("- **Op ${30 + specs.size * 10} — QA Inspection:** Caliper verify 4-View bounds (${audit.frontMmXY.first}×${audit.frontMmXY.second}×${audit.rightMmZY.first} mm), go/no-go bores, and CAB-01 check (${audit.cab01Passed}).")
            if (compatWarnings.isNotEmpty()) {
                appendLine("\n## Material & Interface Warnings")
                for (w in compatWarnings) appendLine("- ⚠ $w")
            }
        }.trim()

        val bomCsv = buildString {
            appendLine("Level,PartNumber,Name,SubsystemPath,MaterialID,MaterialName,Process,FitAndFastener")
            for (sp in specs) {
                val depth = sp.subsystemPath.count { it == '>' }
                val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(sp.materialId)
                appendLine("$depth,${sp.partNumber},\"${sp.name}\",\"${sp.subsystemPath}\",${sp.materialId},\"${mat.name}\",\"${sp.manufacturingProcess}\",\"${sp.fitAndFastenerCallout}\"")
            }
        }.trim()

        val newLog = priorLog + "$revisionTag: ${lvl.code} (${specs.size} parts), mass=${"%.3f".format(Locale.US, totalMass)}kg, FoS=${"%.1f".format(Locale.US, audit.handlingFos)}, CAB-01=${audit.cab01Passed}"
        return CabGeneratedAssembly(
            brief = brief,
            hierarchyLevel = lvl,
            levelRationale = rationale,
            revisionTag = revisionTag,
            components = specs,
            explode01 = explode01,
            combinedMesh = combined,
            subcomponentLabels = labels,
            componentRanges = ranges,
            estimatedTotalMassKg = totalMass,
            compatibilityWarnings = compatWarnings,
            manufacturePlanMd = mfgPlan,
            bomCsv = bomCsv,
            cab01Audit = audit,
            revisionLog = newLog,
        ).also { lastAssembly = it }
    }

    /** Executes a deterministic Rev A -> Rev B engineering refinement pass. */
    fun refineAssembly(
        current: CabGeneratedAssembly,
        mode: String,
        context: Context? = null,
    ): CabGeneratedAssembly {
        val nextRevChar = ('A' + min(25, current.revisionLog.size)).toChar()
        val nextRev = "Rev $nextRevChar ($mode)"
        val updatedSpecs = current.components.map { sp ->
            when (mode.lowercase(Locale.US)) {
                "lightweight" -> sp.copy(
                    partScaleXYZ = Triple(sp.partScaleXYZ.first * 0.94f, sp.partScaleXYZ.second * 0.93f, sp.partScaleXYZ.third * 0.94f),
                    manufacturingProcess = "${sp.manufacturingProcess} + pocket rib core-out (-18% mass)",
                )
                "reinforce" -> sp.copy(
                    materialId = if (sp.materialId == "mat:6061") "mat:7075" else sp.materialId,
                    partScaleXYZ = Triple(sp.partScaleXYZ.first * 1.06f, sp.partScaleXYZ.second * 1.08f, sp.partScaleXYZ.third * 1.06f),
                    fitAndFastenerCallout = "${sp.fitAndFastenerCallout} | upgraded bosses",
                )
                else -> sp.copy(
                    fitAndFastenerCallout = "${sp.fitAndFastenerCallout} | PTFE/EPDM isolation washer added",
                )
            }
        }
        val nextBrief = if (mode.lowercase(Locale.US) == "reinforce") current.brief.copy(targetLoadN = current.brief.targetLoadN * 1.4f) else current.brief
        return synthesizeAssembly(nextBrief, current.explode01, updatedSpecs, nextRev, current.revisionLog, context)
    }

    fun exportAssemblyPackage(context: Context, asm: CabGeneratedAssembly): File {
        val safe = asm.brief.ideaTitle.replace(Regex("[^A-Za-z0-9_]+"), "_").ifBlank { "Cab_Assembly" }
        val dir = runCatching {
            File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/Assemblies/$safe").apply { mkdirs() }
        }.getOrElse {
            File(context.applicationContext.filesDir, "cad_assemblies/$safe").apply { mkdirs() }
        }
        val objFile = File(dir, "$safe.obj")
        val mtlFile = File(dir, "$safe.mtl")
        val objSb = StringBuilder()
        objSb.appendLine("# SenviaOS CAB Multi-Level Generative Assembly — ${asm.brief.ideaTitle} (${asm.revisionTag})")
        objSb.appendLine("mtllib $safe.mtl")
        val v = asm.combinedMesh.verticesXYZ
        for (i in 0 until asm.combinedMesh.vertexCount) {
            objSb.appendLine(String.format(Locale.US, "v %.5f %.5f %.5f", v[i * 3], v[i * 3 + 1], v[i * 3 + 2]))
        }
        val tris = asm.combinedMesh.triIndices
        asm.componentRanges.forEachIndexed { ci, rng ->
            val (label, matId) = asm.subcomponentLabels[ci]
            objSb.appendLine("o $label")
            objSb.appendLine("usemtl ${matId.replace(':', '_')}")
            for (t in rng) {
                if (t * 3 + 2 < tris.size) {
                    objSb.appendLine("f ${tris[t * 3] + 1} ${tris[t * 3 + 1] + 1} ${tris[t * 3 + 2] + 1}")
                }
            }
        }
        objFile.writeText(objSb.toString(), StandardCharsets.UTF_8)
        val mtlSb = StringBuilder()
        for (matId in asm.components.map { it.materialId }.distinct()) {
            val m = GroveEngineeringAndMaterialsTables.findMaterialSpec(matId)
            val r = Color.red(m.previewArgb) / 255f
            val g = Color.green(m.previewArgb) / 255f
            val b = Color.blue(m.previewArgb) / 255f
            mtlSb.appendLine("newmtl ${matId.replace(':', '_')}")
            mtlSb.appendLine(String.format(Locale.US, "Kd %.3f %.3f %.3f", r, g, b))
        }
        mtlFile.writeText(mtlSb.toString(), StandardCharsets.UTF_8)
        File(dir, "${safe}_bom.csv").writeText(asm.bomCsv, StandardCharsets.UTF_8)
        File(dir, "${safe}_manufacture_plan.md").writeText(asm.manufacturePlanMd, StandardCharsets.UTF_8)
        return objFile
    }

    /** Lightweight touch/stylus napkin sketch pad extracting bounding aspect ratio & stroke complexity. */
    class NapkinSketchCanvasView(context: Context) : View(context) {
        private val paths = ArrayList<Path>()
        private var curPath: Path? = null
        private var minX = Float.MAX_VALUE; private var maxX = -Float.MAX_VALUE
        private var minY = Float.MAX_VALUE; private var maxY = -Float.MAX_VALUE
        private val gridPaint = Paint().apply { color = 0x3338BDF8; strokeWidth = 1f }
        private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0F172A.toInt(); strokeWidth = 5f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

        fun clearSketch() {
            paths.clear(); curPath = null
            minX = Float.MAX_VALUE; maxX = -Float.MAX_VALUE; minY = Float.MAX_VALUE; maxY = -Float.MAX_VALUE
            invalidate()
        }

        fun loadPresetNapkinSketch() {
            clearSketch()
            val w = max(200f, width.toFloat()); val h = max(140f, height.toFloat())
            val p = Path().apply {
                addRect(w * 0.18f, h * 0.35f, w * 0.82f, h * 0.72f, Path.Direction.CW)
                addCircle(w * 0.25f, h * 0.76f, h * 0.12f, Path.Direction.CW)
                addCircle(w * 0.75f, h * 0.76f, h * 0.12f, Path.Direction.CW)
                moveTo(w * 0.35f, h * 0.35f); lineTo(w * 0.50f, h * 0.16f); lineTo(w * 0.65f, h * 0.35f)
            }
            paths.add(p)
            minX = w * 0.18f; maxX = w * 0.82f; minY = h * 0.16f; maxY = h * 0.88f
            invalidate()
        }

        fun estimatedAspectXY(): Float {
            if (maxX <= minX || maxY <= minY) return 1.0f
            return ((maxX - minX) / (maxY - minY)).coerceIn(0.65f, 1.65f)
        }

        fun strokeCount(): Int = paths.size

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(0xFFF6F2E7.toInt())
            val step = 28f
            var x = 0f; while (x < width) { canvas.drawLine(x, 0f, x, height.toFloat(), gridPaint); x += step }
            var y = 0f; while (y < height) { canvas.drawLine(0f, y, width.toFloat(), y, gridPaint); y += step }
            for (p in paths) canvas.drawPath(p, inkPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            parent?.requestDisallowInterceptTouchEvent(true)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val p = Path().apply { moveTo(event.x, event.y) }
                    paths.add(p); curPath = p
                    minX = min(minX, event.x); maxX = max(maxX, event.x); minY = min(minY, event.y); maxY = max(maxY, event.y)
                    invalidate(); return true
                }
                MotionEvent.ACTION_MOVE -> {
                    curPath?.lineTo(event.x, event.y)
                    minX = min(minX, event.x); maxX = max(maxX, event.x); minY = min(minY, event.y); maxY = max(maxY, event.y)
                    invalidate(); return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    curPath = null; return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    fun showDesignerWalkthroughDialog(
        activity: Activity,
        tf: Typeface,
        initialArchetypeId: String? = null,
        initialPhaseIdx: Int = 0,
        onApplyToCadStudio: (CabGeneratedAssembly) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        var phaseIdx = initialPhaseIdx.coerceIn(0, 5)
        var archIdx = if (initialArchetypeId != null) {
            ARCHETYPE_OPTIONS.indexOfFirst { it.first.equals(initialArchetypeId, ignoreCase = true) }.coerceAtLeast(0)
        } else 3
        var selectedCompIdx = 0
        var brief = defaultBriefForArchetype(ARCHETYPE_OPTIONS[archIdx].first)
        var workingSpecs: MutableList<CabAssemblyComponentSpec> = buildComponentSpecs(brief, decideHierarchyLevel(brief)).toMutableList()
        var explode01 = if (initialArchetypeId == "sanctuary_citadel_complex") 0.35f else 0.08f
        var activeAsm = synthesizeAssembly(brief, explode01, workingSpecs, "Rev A", emptyList(), activity)
        val napkinView = NapkinSketchCanvasView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (170 * d).roundToInt())
        }
        val blueprintPreview = SenviaCabArchitecturalComponents.CabAssemblyBlueprintPreviewView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (185 * d).roundToInt())
            assembly = activeAsm
            selectedIndex = selectedCompIdx
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF061318.toInt())
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
        }
        val tabScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val bodyCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val bodyScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (370 * d).roundToInt())
            addView(bodyCol)
        }
        val phases = listOf("1. Idea", "2. Napkin", "3. Materials", "4. Components", "5. Manufacture", "6. Refine")
        val tabBtns = ArrayList<Button>()

        fun mono(txt: String, col: Int = SenviaUiChrome.TEXT_ICE): TextView = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 8.9f; setTextColor(col); setTextIsSelectable(true); text = txt
            setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
        }

        fun rebuildAsm(revTag: String = activeAsm.revisionTag) {
            brief = brief.copy(
                sketchAspectXY = napkinView.estimatedAspectXY(),
                sketchComplexity = max(brief.sketchComplexity, napkinView.strokeCount()),
            )
            activeAsm = synthesizeAssembly(brief, explode01, workingSpecs, revTag, activeAsm.revisionLog.dropLast(1), activity)
        }

        fun renderPhase() {
            tabBtns.forEachIndexed { i, b ->
                val act = (i == phaseIdx)
                b.background = SenviaUiChrome.roundedPanel(if (act) 0xFF174A54.toInt() else 0xFF0A1D24.toInt(), if (act) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, 8f * d, if (act) 2 else 1)
                b.setTextColor(if (act) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            }
            bodyCol.removeAllViews()
            when (phaseIdx) {
                0 -> {
                    bodyCol.addView(mono("=== PHASE 1: PRESENT AN IDEA ===", SenviaUiChrome.ACCENT_GOLD))
                    bodyCol.addView(Button(activity).apply {
                        text = "Archetype: ${ARCHETYPE_OPTIONS[archIdx].second}"
                        typeface = tf; textSize = 9.2f; isAllCaps = false
                        setOnClickListener {
                            archIdx = (archIdx + 1) % ARCHETYPE_OPTIONS.size
                            brief = defaultBriefForArchetype(ARCHETYPE_OPTIONS[archIdx].first)
                            workingSpecs = buildComponentSpecs(brief, decideHierarchyLevel(brief)).toMutableList()
                            rebuildAsm("Rev A"); renderPhase()
                        }
                    })
                    val titleEd = EditText(activity).apply {
                        setText(brief.ideaTitle)
                        hint = "Design title"
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        setHintTextColor(SenviaUiChrome.MUTED_SLATE)
                    }
                    bodyCol.addView(titleEd)
                    bodyCol.addView(CheckBox(activity).apply { text = "Moving Mechanism (bearings/shaft/rotor)"; isChecked = brief.movingParts; setTextColor(SenviaUiChrome.TEXT_ICE); setOnCheckedChangeListener { _, c -> brief = brief.copy(movingParts = c, ideaTitle = titleEd.text.toString()); workingSpecs = buildComponentSpecs(brief, decideHierarchyLevel(brief)).toMutableList(); rebuildAsm() } })
                    bodyCol.addView(CheckBox(activity).apply { text = "Embedded PCB / Circuit"; isChecked = brief.hasElectronics; setTextColor(SenviaUiChrome.TEXT_ICE); setOnCheckedChangeListener { _, c -> brief = brief.copy(hasElectronics = c, ideaTitle = titleEd.text.toString()); workingSpecs = buildComponentSpecs(brief, decideHierarchyLevel(brief)).toMutableList(); rebuildAsm() } })
                    bodyCol.addView(CheckBox(activity).apply { text = "Optical / Fluid Seal"; isChecked = brief.sealedOrOptical; setTextColor(SenviaUiChrome.TEXT_ICE); setOnCheckedChangeListener { _, c -> brief = brief.copy(sealedOrOptical = c, ideaTitle = titleEd.text.toString()); workingSpecs = buildComponentSpecs(brief, decideHierarchyLevel(brief)).toMutableList(); rebuildAsm() } })
                    bodyCol.addView(CheckBox(activity).apply { text = "Include Assembly Jig (L4 Tooling)"; isChecked = brief.includeAssemblyJig; setTextColor(SenviaUiChrome.TEXT_ICE); setOnCheckedChangeListener { _, c -> brief = brief.copy(includeAssemblyJig = c, ideaTitle = titleEd.text.toString()); workingSpecs = buildComponentSpecs(brief, decideHierarchyLevel(brief)).toMutableList(); rebuildAsm() } })
                    bodyCol.addView(mono("Brief: ${brief.problemStatement}\n→ CAB Decision: ${activeAsm.hierarchyLevel.code} (${activeAsm.components.size} components)\n${activeAsm.levelRationale}", SenviaUiChrome.PRIMARY_CYAN))
                }
                1 -> {
                    bodyCol.addView(mono("=== PHASE 2: NAPKIN SKETCH (FINGER / STYLUS) ===", SenviaUiChrome.ACCENT_GOLD))
                    (napkinView.parent as? ViewGroup)?.removeView(napkinView)
                    bodyCol.addView(napkinView)
                    val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    r.addView(Button(activity).apply { text = "Load Preset Sketch"; typeface = tf; isAllCaps = false; setOnClickListener { napkinView.loadPresetNapkinSketch(); rebuildAsm(); Toast.makeText(activity, "Aspect ${"%.2f".format(Locale.US, napkinView.estimatedAspectXY())}", Toast.LENGTH_SHORT).show() } })
                    r.addView(Button(activity).apply { text = "Clear"; typeface = tf; isAllCaps = false; setOnClickListener { napkinView.clearSketch(); rebuildAsm() } })
                    bodyCol.addView(r)
                    bodyCol.addView(mono("Sketch bounding aspect modulates assembly width (current: ${"%.2f".format(Locale.US, napkinView.estimatedAspectXY())}, strokes: ${napkinView.strokeCount()})."))
                }
                2 -> {
                    bodyCol.addView(mono("=== PHASE 3: MATERIAL SELECTION (Est. Mass: ${"%.3f".format(Locale.US, activeAsm.estimatedTotalMassKg)} kg) ===", SenviaUiChrome.ACCENT_GOLD))
                    workingSpecs.forEachIndexed { idx, sp ->
                        val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(sp.materialId)
                        bodyCol.addView(Button(activity).apply {
                            text = "${sp.partNumber} ${sp.name} → ${mat.name} (tap to cycle)"
                            typeface = tf; textSize = 8.4f; isAllCaps = false
                            setOnClickListener {
                                val nextIdx = (MATERIAL_CYCLE.indexOf(sp.materialId) + 1) % MATERIAL_CYCLE.size
                                workingSpecs[idx] = sp.copy(materialId = MATERIAL_CYCLE[nextIdx])
                                rebuildAsm(); renderPhase()
                            }
                        })
                    }
                    if (activeAsm.compatibilityWarnings.isNotEmpty()) {
                        bodyCol.addView(mono(activeAsm.compatibilityWarnings.joinToString("\n") { "⚠ $it" }, 0xFFFCD34D.toInt()))
                    }
                }
                3 -> {
                    bodyCol.addView(mono("=== PHASE 4: ${activeAsm.hierarchyLevel.code} — ${activeAsm.hierarchyLevel.title} ===", SenviaUiChrome.ACCENT_GOLD))
                    (blueprintPreview.parent as? ViewGroup)?.removeView(blueprintPreview)
                    blueprintPreview.assembly = activeAsm
                    blueprintPreview.selectedIndex = selectedCompIdx.coerceIn(0, (activeAsm.components.size - 1).coerceAtLeast(0))
                    blueprintPreview.invalidate()
                    bodyCol.addView(blueprintPreview)
                    val selDetailTv = mono(
                        activeAsm.components.getOrNull(blueprintPreview.selectedIndex)?.let {
                            SenviaCabArchitecturalComponents.formatComponentInspectionCard(it, activeAsm.brief.envelopeMm)
                        }.orEmpty(),
                        SenviaUiChrome.PRIMARY_CYAN,
                    )
                    blueprintPreview.onSelectComponent = { idx ->
                        selectedCompIdx = idx
                        activeAsm.components.getOrNull(idx)?.let {
                            selDetailTv.text = SenviaCabArchitecturalComponents.formatComponentInspectionCard(it, activeAsm.brief.envelopeMm)
                        }
                    }
                    bodyCol.addView(mono("Exploded View: ${(explode01 * 100f).roundToInt()}%  (drag slider, tap blueprint or card)"))
                    bodyCol.addView(SeekBar(activity).apply {
                        max = 100; progress = (explode01 * 100f).roundToInt()
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                                explode01 = p / 100f; rebuildAsm()
                                blueprintPreview.assembly = activeAsm; blueprintPreview.invalidate()
                            }
                            override fun onStartTrackingTouch(s: SeekBar?) = Unit
                            override fun onStopTrackingTouch(s: SeekBar?) { renderPhase() }
                        })
                    })
                    bodyCol.addView(selDetailTv)
                    activeAsm.components.forEachIndexed { idx, sp ->
                        val isSel = idx == blueprintPreview.selectedIndex
                        bodyCol.addView(Button(activity).apply {
                            text = "${sp.partNumber}  ${sp.name}  [${sp.subsystemPath}]"
                            typeface = tf; textSize = 8.2f; isAllCaps = false; minHeight = 0; minimumHeight = 0
                            setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
                            background = SenviaUiChrome.roundedPanel(
                                if (isSel) 0xFF174A54.toInt() else 0xFF0A1D24.toInt(),
                                if (isSel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                                7f * d, if (isSel) 2 else 1,
                            )
                            setTextColor(if (isSel) 0xFFFDE047.toInt() else SenviaUiChrome.TEXT_ICE)
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = (3 * d).roundToInt()
                            }
                            setOnClickListener {
                                selectedCompIdx = idx
                                renderPhase()
                            }
                        })
                    }
                }
                4 -> {
                    bodyCol.addView(mono(SenviaCabArchitecturalComponents.formatProcessArchitectureMatrix(activeAsm) + "\n\n" + activeAsm.manufacturePlanMd + "\n\n=== BOM CSV ===\n" + activeAsm.bomCsv))
                }
                5 -> {
                    bodyCol.addView(mono("=== PHASE 6: REFINE & ITERATE (${activeAsm.revisionTag}) ===", SenviaUiChrome.ACCENT_GOLD))
                    bodyCol.addView(mono(activeAsm.cab01Audit.formatBlueprintTitleBlock(), if (activeAsm.cab01Audit.cab01Passed) 0xFF34D399.toInt() else 0xFFFCD34D.toInt()))
                    val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    r.addView(Button(activity).apply { text = "Rib -18% Mass"; typeface = tf; textSize = 8.4f; isAllCaps = false; setOnClickListener { activeAsm = refineAssembly(activeAsm, "lightweight", activity); workingSpecs = activeAsm.components.toMutableList(); renderPhase() } })
                    r.addView(Button(activity).apply { text = "Reinforce +40%"; typeface = tf; textSize = 8.4f; isAllCaps = false; setOnClickListener { activeAsm = refineAssembly(activeAsm, "reinforce", activity); workingSpecs = activeAsm.components.toMutableList(); renderPhase() } })
                    r.addView(Button(activity).apply { text = "Add Isolation"; typeface = tf; textSize = 8.4f; isAllCaps = false; setOnClickListener { activeAsm = refineAssembly(activeAsm, "isolation", activity); workingSpecs = activeAsm.components.toMutableList(); renderPhase() } })
                    bodyCol.addView(r)
                    bodyCol.addView(mono("\nRevision History:\n" + activeAsm.revisionLog.joinToString("\n") { "  • $it" }, SenviaUiChrome.PRIMARY_CYAN))
                }
            }
        }

        phases.forEachIndexed { idx, title ->
            val btn = Button(activity).apply {
                text = title; typeface = tf; textSize = 8.4f; isAllCaps = false; minHeight = 0; minimumHeight = 0
                setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4 * d).roundToInt() }
                setOnClickListener { phaseIdx = idx; renderPhase() }
            }
            tabBtns.add(btn); tabRow.addView(btn)
        }
        tabScroll.addView(tabRow)
        root.addView(tabScroll)
        root.addView(bodyScroll)
        renderPhase()

        AlertDialog.Builder(activity)
            .setTitle("🏗 CAB Generative Multi-Level Assembly Designer")
            .setView(root)
            .setPositiveButton("Build in CAD + Export") { _, _ ->
                rebuildAsm()
                val obj = exportAssemblyPackage(activity, activeAsm)
                onApplyToCadStudio(activeAsm)
                Toast.makeText(activity, "Loaded ${activeAsm.hierarchyLevel.code} (${activeAsm.components.size} parts) • Exported ${obj.name}", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("▶ Watch Live Build") { _, _ -> }
            .setNegativeButton("Close", null)
            .show()
            .also { dlg ->
                dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                    val chosenArch = ARCHETYPE_OPTIONS[archIdx].first
                    dlg.dismiss()
                    SenviaCabLiveBuildAnimator.startLiveAnimatedCabBuild(activity, tf, chosenArch)
                }
            }
    }
}
