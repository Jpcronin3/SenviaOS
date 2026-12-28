package com.senvia.workspace.audio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Senvia Spatial & Expressive ASCII / Braille / Color-Pixel 3D+4D Engine (`SENVIA_ASCII_EXPRESSION_V1`).
 *
 * Upgraded geometry & rasterization pipeline:
 *  - Newell-normal local-plane ear clipping triangulation for arbitrary Wavefront `.OBJ` polygons.
 *  - Barycentric triangle rasterizer with 1/depth Z-buffer, Lambertian directional shading, and back-face culling.
 *  - 3 scalable render surfaces:
 *      1) PIXELS  — true lit RGB (or monochrome) Z-buffered pixel buffer (crisp, rock-solid shapes at any zoom)
 *      2) BRAILLE — 2x4 Unicode Braille with 4x4 Bayer ordered dithering or culled wireframe
 *      3) ASCII   — Z-buffered solid shaded character grid (` .:-=+*#%@`), monochrome default or tinted color
 *  - Touch drag orbit (yaw/pitch) + scalable camera distance + 4D Tesseract XW/YW stereographic projection.
 */
object SentiaAsciiExpressionProtocol {

    const val PROTOCOL_ID: String = "SENVIA_ASCII_EXPRESSION_V1"

    @Volatile var expressionEnabled: Boolean = true
    @Volatile var enforceGrammarInLlm: Boolean = false
    @Volatile var recordTrainingTurns: Boolean = false

    enum class AsciiExpressionState(
        val tag: String,
        val badge: String,
        val intent: String,
        val lines: List<String>,
    ) {
        READY(
            tag = "READY",
            badge = "[*]",
            intent = "System initialized and awaiting instruction",
            lines = listOf("  .---.  ", " ( [*] ) ", "  '---'  "),
        ),
        THINKING(
            tag = "THINKING",
            badge = "[...]",
            intent = "Evaluating structure, equations, or retrieval",
            lines = listOf("  .-----.  ", " ( [...] ) ", "  '-----'  "),
        ),
        CURIOUS(
            tag = "CURIOUS",
            badge = "[?]",
            intent = "Investigating evidence or probing an open question",
            lines = listOf("   ?]   ", "  / | \\ ", "    ^   "),
        ),
        CONFIRMED(
            tag = "CONFIRMED",
            badge = "[OK]",
            intent = "Verification passed or constraint satisfied",
            lines = listOf("  \\ o /  ", "   \\|/   ", "   [OK]  "),
        ),
        WARNING(
            tag = "WARNING",
            badge = "[!]",
            intent = "Boundary, safety, or physical limit alert",
            lines = listOf("    /\\    ", "   /! \\   ", "  /____\\  "),
        ),
        UNCERTAIN(
            tag = "UNCERTAIN",
            badge = "[~]",
            intent = "Low confidence or incomplete sensor telemetry",
            lines = listOf("  .~.~.  ", " ( [~] ) ", "  '~.~'  "),
        ),
        IDLE(
            tag = "IDLE",
            badge = "[.]",
            intent = "Passive standby state",
            lines = listOf("  .---.  ", " (  .  ) ", "  '---'  "),
        ),
        REFLECTION(
            tag = "REFLECTION",
            badge = "(...)",
            intent = "Synthesizing context and multi-step relationships",
            lines = listOf("  .---.  ", " ( ... ) ", "  '---'  "),
        );

        companion object {
            fun parseOrDefault(raw: String?, fallback: AsciiExpressionState = READY): AsciiExpressionState {
                val clean = raw?.trim()?.uppercase(Locale.US).orEmpty()
                if (clean.isEmpty()) return fallback
                return values().firstOrNull {
                    it.name == clean || it.tag == clean || it.badge == clean
                } ?: fallback
            }
        }
    }

    const val LLAMA_CPP_GBNF_GRAMMAR: String =
        "root ::= \"{\" ws \"\\\"state\\\"\" ws \":\" ws state-val (ws \",\" ws \"\\\"scene\\\"\" ws \":\" ws scene-obj)? ws \",\" ws \"\\\"reply\\\"\" ws \":\" ws string ws \"}\"\n" +
            "state-val ::= \"\\\"READY\\\"\" | \"\\\"THINKING\\\"\" | \"\\\"CURIOUS\\\"\" | \"\\\"CONFIRMED\\\"\" | \"\\\"WARNING\\\"\" | \"\\\"UNCERTAIN\\\"\" | \"\\\"IDLE\\\"\" | \"\\\"REFLECTION\\\"\"\n" +
            "scene-obj ::= \"{\" ws \"\\\"object\\\"\" ws \":\" ws obj-val ws \",\" ws \"\\\"projection\\\"\" ws \":\" ws proj-val ws \",\" ws \"\\\"render\\\"\" ws \":\" ws render-val ws \",\" ws \"\\\"rotation\\\"\" ws \":\" ws vec3 ws \",\" ws \"\\\"animation\\\"\" ws \":\" ws anim-obj ws \",\" ws \"\\\"color\\\"\" ws \":\" ws bool-val ws \"}\"\n" +
            "obj-val ::= \"\\\"icosahedron\\\"\" | \"\\\"cube\\\"\" | \"\\\"tesseract\\\"\" | \"\\\"sphere\\\"\" | \"\\\"pyramid\\\"\" | \"\\\"torus\\\"\" | \"\\\"wave\\\"\" | \"\\\"teacup\\\"\"\n" +
            "proj-val ::= \"\\\"perspective\\\"\" | \"\\\"orthographic\\\"\"\n" +
            "render-val ::= \"\\\"ascii\\\"\" | \"\\\"braille\\\"\" | \"\\\"pixels\\\"\"\n" +
            "anim-obj ::= \"{\" ws \"\\\"type\\\"\" ws \":\" ws anim-type ws \",\" ws \"\\\"fps\\\"\" ws \":\" ws integer ws \"}\"\n" +
            "anim-type ::= \"\\\"continuous\\\"\" | \"\\\"orbit\\\"\" | \"\\\"pulse\\\"\" | \"\\\"static\\\"\"\n" +
            "vec3 ::= \"[\" ws number ws \",\" ws number ws \",\" ws number ws \"]\"\n" +
            "bool-val ::= \"true\" | \"false\"\n" +
            "integer ::= [0-9]+\n" +
            "number ::= \"-\"? [0-9]+ (\".\" [0-9]+)?\n" +
            "string ::= \"\\\"\" ([^\"\\\\\\r\\n] | \"\\\\\" [\"\\\\/bfnrt])* \"\\\"\"\n" +
            "ws ::= [ \\t\\n\\r]*"

    fun renderExpressionBlock(
        state: AsciiExpressionState,
        enabled: Boolean = expressionEnabled,
        compactInline: Boolean = false,
    ): String {
        if (!enabled) return ""
        if (compactInline) return state.badge
        return state.lines.take(5).joinToString("\n")
    }

    fun formatStructuredResponse(
        state: AsciiExpressionState,
        naturalText: String,
        scene: AsciiSceneInstruction? = null,
        timeSec: Float = 0f,
        cols: Int = 40,
        rows: Int = 16,
    ): String {
        val sb = StringBuilder()
        if (expressionEnabled) {
            sb.append(state.badge).append(" ").append(state.tag).append('\n')
            sb.append(renderExpressionBlock(state, enabled = true, compactInline = false)).append('\n')
        }
        if (scene != null) {
            val frame = SentiaAsciiSpatialRenderer.renderFrame(scene, timeSec, cols, rows)
            sb.append("```text\n")
            for (ln in frame.lines) sb.append(ln).append('\n')
            sb.append("```\n")
            sb.append(frame.statsLine).append('\n')
        }
        if (naturalText.isNotBlank()) sb.append(naturalText.trim())
        return sb.toString().trimEnd()
    }

    fun systemPromptDirective(): String =
        "$PROTOCOL_ID (Spatial ASCII/Braille/Pixel Visual Language): " +
            "1) Max 5 lines for symbolic states; monospaced printable ASCII only. " +
            "2) Express conversational intent or system state (READY [*], THINKING [...], CURIOUS [?], CONFIRMED [OK], WARNING [!], UNCERTAIN [~], IDLE [.], REFLECTION (...)) — never claim to experience emotions. " +
            "3) Never substitute art for essential facts. " +
            "4) For 3D/4D spatial concepts, emit compact JSON via tool `ascii_render_scene` " +
            "({\"object\":\"icosahedron|cube|tesseract|sphere|pyramid|torus|wave|teacup\",\"projection\":\"perspective|orthographic\",\"render\":\"ascii|braille|pixels\",\"rotation\":[0.2,0.6,0],\"animation\":{\"type\":\"continuous\",\"fps\":12},\"color\":false})."

    fun fewShotExamples(): String =
        "User: Can you investigate this thermal reading?\n" +
            "Assistant: [?] I can inspect the temperature, specific heat, and cooling curve.\n" +
            "User: Show a rotating 4D tesseract.\n" +
            "Assistant: <tool_call>{\"tool\":\"ascii_render_scene\",\"arguments\":{\"object\":\"tesseract\",\"projection\":\"perspective\",\"render\":\"braille\",\"rotation\":[0.3,0.6,0],\"animation\":{\"type\":\"continuous\",\"fps\":12},\"color\":false}}</tool_call>"

    fun tryRenderStructuredModelJson(rawText: String): String? {
        val trimmed = rawText.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        if (!obj.has("state") || !obj.has("reply")) return null
        val state = AsciiExpressionState.parseOrDefault(obj.optString("state", "READY"))
        val reply = obj.optString("reply", "").trim()
        val sceneObj = obj.optJSONObject("scene")
        val scene = if (sceneObj != null) AsciiSceneInstruction.fromJson(sceneObj).copy(stateBadge = state) else null
        return formatStructuredResponse(state = state, naturalText = reply, scene = scene, timeSec = 0.55f)
    }

    fun exportTrlJsonlDataset(outFile: File): File {
        outFile.parentFile?.mkdirs()
        val pairs = listOf(
            "Can you investigate the Sanctuary thermal reading?" to
                "{\"state\":\"CURIOUS\",\"reply\":\"I can inspect the live temperature, specific heat, and Newton cooling rate.\"}",
            "Verify the CAB-01 dimensional balance." to
                "{\"state\":\"CONFIRMED\",\"reply\":\"Dimensional exponents match across all 7 SI base quantities.\"}",
            "Show a rotating golden-ratio icosahedron." to
                "{\"state\":\"READY\",\"scene\":{\"object\":\"icosahedron\",\"projection\":\"perspective\",\"render\":\"braille\",\"rotation\":[0.25,0.6,0],\"animation\":{\"type\":\"continuous\",\"fps\":15},\"color\":true},\"reply\":\"Rendering a shaded golden-ratio icosahedron with z-buffered Bayer dithering.\"}",
            "Project a 4D hypercube rotating through W." to
                "{\"state\":\"THINKING\",\"scene\":{\"object\":\"tesseract\",\"projection\":\"perspective\",\"render\":\"ascii\",\"rotation\":[0.3,0.6,0],\"animation\":{\"type\":\"continuous\",\"fps\":12},\"color\":false},\"reply\":\"Projecting a 4D tesseract via XW/YW rotation and stereographic projection.\"}",
            "Is the Uji Matcha tea still hot?" to
                "{\"state\":\"CURIOUS\",\"scene\":{\"object\":\"teacup\",\"projection\":\"perspective\",\"render\":\"pixels\",\"rotation\":[0.35,0.5,0],\"animation\":{\"type\":\"continuous\",\"fps\":12},\"color\":true},\"reply\":\"Inspecting the chawan tea bowl temperature and steam state.\"}",
            "The thermal boundary exceeded safety limits." to
                "{\"state\":\"WARNING\",\"reply\":\"Surface temperature exceeds the nominal safe operating threshold.\"}",
            "Sensor telemetry is incomplete right now." to
                "{\"state\":\"UNCERTAIN\",\"reply\":\"Insufficient sensor readings to confirm the state; awaiting fresh samples.\"}",
            "Stand by until the next command." to
                "{\"state\":\"IDLE\",\"reply\":\"Standing by in low-power passive state.\"}",
            // Full SenviaOS Component & Subsystem Tool-Calling Training Pairs (TRL SFTTrainer / LoRA)
            "Reheat the Kyoto matcha tea to 85 C and inspect its cooling rate." to
                "<tool_call>{\"tool\":\"object_inspect_adapt\",\"arguments\":{\"query\":\"tea\",\"action\":\"reheat\",\"value\":\"85\"}}</tool_call>",
            "Swap the tea bowl material to cast iron and report the new mass and specific heat." to
                "<tool_call>{\"tool\":\"object_inspect_adapt\",\"arguments\":{\"query\":\"tea\",\"action\":\"adapt_material\",\"value\":\"cast_iron\"}}</tool_call>",
            "Generate a depth 5 Quadrivium golden-ratio branching tree and export it as an OBJ mesh." to
                "<tool_call>{\"tool\":\"quadrivium_grow_structure\",\"arguments\":{\"depth\":5,\"angleDeg\":32,\"phi\":0.618,\"phaseDeg\":0,\"exportObj\":true,\"publishGlyphstream\":true}}</tool_call>",
            "Design a carbon-fiber swept-wing UAV for storm flight testing and verify CAB-01." to
                "<tool_call>{\"tool\":\"engineering_design_refine_loop\",\"arguments\":{\"brief\":\"carbon fiber swept wing UAV for storm gale flight\",\"max_iterations\":3}}</tool_call>",
            "Validate aerodynamic lift equation L = 0.5 * rho * v^2 * s_wing * cl." to
                "<tool_call>{\"tool\":\"cab01_validate_equation\",\"arguments\":{\"equation\":\"lift = 0.5 * rho * v^2 * s_wing * cl\",\"category\":\"aero\"}}</tool_call>",
            "Switch Sanctuary weather to rain shower at Bellingham KBLI." to
                "<tool_call>{\"tool\":\"weather_set_synoptic_scenario\",\"arguments\":{\"noaa_station\":\"KBLI\",\"history_hours\":4,\"storm_profile\":\"rain_shower\"}}</tool_call>",
            "Read live telemetry across all active simulators." to
                "<tool_call>{\"tool\":\"sim_read_telemetry_snapshot\",\"arguments\":{\"sim_target\":\"ALL\"}}</tool_call>",
            "Transition smoothly from Flight Simulator up to Orbital Space ISS." to
                "<tool_call>{\"tool\":\"world_transition_corridor\",\"arguments\":{\"corridor\":\"FLIGHT_ASCENT_TO_ORBIT\"}}</tool_call>",
            "Export the current SenviaOS world scenario bundle." to
                "<tool_call>{\"tool\":\"sim_package_scenario_bundle\",\"arguments\":{\"action\":\"export\",\"title_or_path\":\"senvia_session_snapshot\"}}</tool_call>",
        )
        val sysMsg = systemPromptDirective() +
            " You can also invoke SenviaOS tools via <tool_call>{\"tool\":\"...\",\"arguments\":{...}}</tool_call> " +
            "for object_inspect_adapt, quadrivium_grow_structure, ascii_render_scene, cad_generate_parametric_mesh, " +
            "cab01_validate_equation, weather_set_synoptic_scenario, sim_read_telemetry_snapshot, world_transition_corridor, and sim_package_scenario_bundle."
        val sb = StringBuilder()
        for ((u, a) in pairs) {
            val msgs = JSONArray()
                .put(JSONObject().put("role", "system").put("content", sysMsg))
                .put(JSONObject().put("role", "user").put("content", u))
                .put(JSONObject().put("role", "assistant").put("content", a))
            sb.append(JSONObject().put("messages", msgs).toString()).append('\n')
        }
        outFile.writeText(sb.toString())
        return outFile
    }

    /**
     * Appends a real user/assistant interaction (such as verified tool calls or structured ASCII replies)
     * directly to the TRL SFTTrainer JSONL dataset when live training turn recording is enabled.
     */
    fun appendTurnToTrlJsonl(outFile: File, userPrompt: String, assistantReply: String): Boolean {
        if (!recordTrainingTurns || userPrompt.isBlank() || assistantReply.isBlank()) return false
        return runCatching {
            outFile.parentFile?.mkdirs()
            val msgs = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPromptDirective()))
                .put(JSONObject().put("role", "user").put("content", userPrompt.trim()))
                .put(JSONObject().put("role", "assistant").put("content", assistantReply.trim()))
            outFile.appendText(JSONObject().put("messages", msgs).toString() + "\n")
            true
        }.getOrDefault(false)
    }
}

enum class SpatialRenderSurface(val label: String) {
    PIXELS("Pixels"),
    BRAILLE("Braille"),
    ASCII("ASCII");

    fun next(): SpatialRenderSurface = values()[(ordinal + 1) % values().size]
}

data class AsciiSceneInstruction(
    val objectKind: String = "icosahedron",
    val projection: String = "perspective",
    val renderMode: String = "pixels",
    val rotX: Float = 0.25f,
    val rotY: Float = 0.55f,
    val rotZ: Float = 0.0f,
    val rotXW: Float = 0.45f,
    val rotYW: Float = 0.28f,
    val animationType: String = "continuous",
    val fps: Int = 15,
    val color: Boolean = true,
    val surfaceShading: Boolean = true,
    val backFaceCull: Boolean = true,
    val cameraDistance: Float = 3.1f,
    val objPath: String = "",
    val stateBadge: SentiaAsciiExpressionProtocol.AsciiExpressionState =
        SentiaAsciiExpressionProtocol.AsciiExpressionState.READY,
) {
    fun surfaceKind(): SpatialRenderSurface = when (renderMode.lowercase(Locale.US)) {
        "pixels", "pixel", "rgb" -> SpatialRenderSurface.PIXELS
        "braille" -> SpatialRenderSurface.BRAILLE
        else -> SpatialRenderSurface.ASCII
    }

    fun toJson(): JSONObject = JSONObject()
        .put("object", objectKind)
        .put("projection", projection)
        .put("render", renderMode)
        .put("rotation", JSONArray().put(round3(rotX)).put(round3(rotY)).put(round3(rotZ)))
        .put("animation", JSONObject().put("type", animationType).put("fps", fps.coerceIn(1, 30)))
        .put("color", color)
        .put("surfaceShading", surfaceShading)
        .put("backFaceCull", backFaceCull)
        .put("distance", round3(cameraDistance))
        .put("state", stateBadge.tag)
        .apply {
            if (objectKind == "tesseract") {
                put("rotation4d", JSONArray().put(round3(rotXW)).put(round3(rotYW)))
            }
            if (objPath.isNotBlank()) put("objPath", objPath)
        }

    companion object {
        private fun round3(v: Float): Double = ((v * 1000.0).roundToInt()) / 1000.0

        val SUPPORTED_OBJECTS: List<String> = listOf(
            "icosahedron",
            "cube",
            "tesseract",
            "teacup",
            "torus",
            "sphere",
            "pyramid",
            "wave",
            "obj_mesh",
        )

        fun fromJson(obj: JSONObject): AsciiSceneInstruction {
            val rawObj = obj.optString("object", "icosahedron").trim().lowercase(Locale.US)
            val cleanObj = when (rawObj) {
                "icosahedron", "ico", "demo", "poly" -> "icosahedron"
                "cube", "box", "3d" -> "cube"
                "tesseract", "hypercube", "4d", "4d_cube" -> "tesseract"
                "teacup", "tea", "chawan", "cup", "bowl" -> "teacup"
                "torus", "donut", "ring" -> "torus"
                "sphere", "globe", "ball" -> "sphere"
                "pyramid", "tetra", "cone" -> "pyramid"
                "wave", "ripple", "surface", "field" -> "wave"
                "obj", "obj_mesh", "mesh" -> "obj_mesh"
                else -> "icosahedron"
            }
            val proj = if (obj.optString("projection", "perspective").trim().lowercase(Locale.US).startsWith("ortho")) {
                "orthographic"
            } else {
                "perspective"
            }
            val rMode = obj.optString("render", "braille").trim().lowercase(Locale.US)
            val rotArr = obj.optJSONArray("rotation")
            val rx = rotArr?.optDouble(0, 0.25)?.toFloat() ?: 0.25f
            val ry = rotArr?.optDouble(1, 0.55)?.toFloat() ?: 0.55f
            val rz = rotArr?.optDouble(2, 0.0)?.toFloat() ?: 0.0f
            val rot4 = obj.optJSONArray("rotation4d")
            val rxw = rot4?.optDouble(0, 0.45)?.toFloat() ?: 0.45f
            val ryw = rot4?.optDouble(1, 0.28)?.toFloat() ?: 0.28f
            val anim = obj.optJSONObject("animation")
            val animType = anim?.optString("type", "continuous")?.trim()?.lowercase(Locale.US) ?: "continuous"
            val fps = (anim?.optInt("fps", 15) ?: 15).coerceIn(1, 30)
            val color = obj.optBoolean("color", rMode == "pixels")
            val shading = obj.optBoolean("surfaceShading", true)
            val cull = obj.optBoolean("backFaceCull", true)
            val dist = obj.optDouble("distance", 3.1).toFloat().coerceIn(1.5f, 8.0f)
            val objPath = obj.optString("objPath", obj.optString("obj_path", "")).trim()
            val st = SentiaAsciiExpressionProtocol.AsciiExpressionState.parseOrDefault(
                obj.optString("state", "READY"),
                SentiaAsciiExpressionProtocol.AsciiExpressionState.READY,
            )
            return AsciiSceneInstruction(
                objectKind = if (objPath.isNotBlank()) "obj_mesh" else cleanObj,
                projection = proj,
                renderMode = rMode,
                rotX = rx,
                rotY = ry,
                rotZ = rz,
                rotXW = rxw,
                rotYW = ryw,
                animationType = animType,
                fps = fps,
                color = color,
                surfaceShading = shading,
                backFaceCull = cull,
                cameraDistance = dist,
                objPath = objPath,
                stateBadge = st,
            )
        }

        fun fromPromptOrJson(raw: String): AsciiSceneInstruction {
            val trimmed = raw.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val parsed = runCatching { JSONObject(trimmed) }.getOrNull()
                if (parsed != null) return fromJson(parsed)
            }
            val low = trimmed.lowercase(Locale.US)
            val objKind = when {
                "ico" in low || "demo" in low -> "icosahedron"
                "tesseract" in low || "hypercube" in low || "4d" in low -> "tesseract"
                "tea" in low || "cup" in low || "chawan" in low -> "teacup"
                "torus" in low || "donut" in low -> "torus"
                "sphere" in low || "globe" in low -> "sphere"
                "pyramid" in low || "tetra" in low -> "pyramid"
                "wave" in low || "ripple" in low -> "wave"
                else -> "cube"
            }
            val proj = if ("ortho" in low) "orthographic" else "perspective"
            val rMode = when {
                "pixel" in low -> "pixels"
                "braille" in low -> "braille"
                else -> "ascii"
            }
            val colorOn = "color" in low && "mono" !in low && "false" !in low
            val state = SentiaAsciiExpressionProtocol.AsciiExpressionState.values().firstOrNull {
                it.name.lowercase(Locale.US) in low
            } ?: SentiaAsciiExpressionProtocol.AsciiExpressionState.READY
            return AsciiSceneInstruction(
                objectKind = objKind,
                projection = proj,
                renderMode = rMode,
                color = colorOn,
                stateBadge = state,
            )
        }
    }
}

data class AsciiRenderedFrame(
    val cols: Int,
    val rows: Int,
    val lines: List<String>,
    val cellColorsArgb: IntArray?,
    val statsLine: String,
    val compactJson: String,
)

/**
 * High-fidelity CPU Z-Buffered 3D/4D Triangulated Mesh Rasterizer:
 *  - Exact Newell-normal dominant-axis ear clipping triangulation for `.OBJ` polygons.
 *  - Barycentric triangle rasterizer with 1/depth Z-buffer, Lambertian lighting, back-face culling,
 *    4x4 Bayer dithering (Braille), lit RGB pixel buffers (Pixels), and solid shaded ASCII (` .:-=+*#%@`).
 */
object SentiaAsciiSpatialRenderer {

    private const val SHADE_RAMP: String = " .:-=+*#%@"
    private val BAYER4: Array<IntArray> = arrayOf(
        intArrayOf(0, 8, 2, 10),
        intArrayOf(12, 4, 14, 6),
        intArrayOf(3, 11, 1, 9),
        intArrayOf(15, 7, 13, 5),
    )

    class Vec3(val x: Float, val y: Float, val z: Float)
    class Tri(val a: Int, val b: Int, val c: Int, val tintArgb: Int = 0xFF38BDF8.toInt())
    class Edge(val a: Int, val b: Int)
    class TriMesh(
        val label: String,
        val verts: Array<Vec3>,
        val tris: Array<Tri>,
        val edges: Array<Edge>,
        val baseHueRgb: Int,
    )
    private class CachedObjMesh(val path: String, val mtime: Long, val mesh: TriMesh)

    @Volatile private var cachedObj: CachedObjMesh? = null
    @Volatile var teaSteamOverride01: Float = 0.85f

    private val icosahedronMesh: TriMesh by lazy { buildIcosahedronMesh() }
    private val cubeMesh: TriMesh by lazy { buildCubeMesh() }
    private val pyramidMesh: TriMesh by lazy { buildPyramidMesh() }
    private val sphereMesh: TriMesh by lazy { buildSphereMesh(14, 22) }
    private val torusMesh: TriMesh by lazy { buildTorusMesh(16, 26, 0.68f, 0.28f) }
    private val teacupMesh: TriMesh by lazy { buildTeacupMesh() }

    private val tesseractVerts4D: Array<FloatArray> = Array(16) { i ->
        floatArrayOf(
            if ((i and 1) != 0) 1f else -1f,
            if ((i and 2) != 0) 1f else -1f,
            if ((i and 4) != 0) 1f else -1f,
            if ((i and 8) != 0) 1f else -1f,
        )
    }
    private val tesseractEdges: Array<Edge> = run {
        val list = ArrayList<Edge>(32)
        for (i in 0 until 16) {
            for (bit in 0 until 4) {
                val j = i xor (1 shl bit)
                if (j > i) list.add(Edge(i, j))
            }
        }
        list.toTypedArray()
    }
    private val tesseractQuads: Array<IntArray> = arrayOf(
        // Inner/outer 3D cube shell faces of the 4D hypercube (w=-1 and w=+1 cells)
        intArrayOf(0, 1, 3, 2), intArrayOf(4, 6, 7, 5), intArrayOf(0, 4, 5, 1),
        intArrayOf(2, 3, 7, 6), intArrayOf(0, 2, 6, 4), intArrayOf(1, 5, 7, 3),
        intArrayOf(8, 9, 11, 10), intArrayOf(12, 14, 15, 13), intArrayOf(8, 12, 13, 9),
        intArrayOf(10, 11, 15, 14), intArrayOf(8, 10, 14, 12), intArrayOf(9, 13, 15, 11),
    )

    private fun normalizeVerts(raw: List<Vec3>): Array<Vec3> {
        if (raw.isEmpty()) return emptyArray()
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (v in raw) {
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        val cx = (minX + maxX) * 0.5f; val cy = (minY + maxY) * 0.5f; val cz = (minZ + maxZ) * 0.5f
        var maxR = 1e-4f
        for (v in raw) {
            val dx = v.x - cx; val dy = v.y - cy; val dz = v.z - cz
            val r = sqrt(dx * dx + dy * dy + dz * dz)
            if (r > maxR) maxR = r
        }
        val inv = 1.0f / maxR
        return Array(raw.size) { i ->
            val v = raw[i]
            Vec3((v.x - cx) * inv, (v.y - cy) * inv, (v.z - cz) * inv)
        }
    }

    private fun buildUniqueEdges(tris: List<Tri>): Array<Edge> {
        val seen = LinkedHashSet<Long>(tris.size * 2)
        val out = ArrayList<Edge>(tris.size * 2)
        fun add(i: Int, j: Int) {
            val a = min(i, j); val b = max(i, j)
            val key = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
            if (seen.add(key)) out.add(Edge(a, b))
        }
        for (t in tris) {
            add(t.a, t.b); add(t.b, t.c); add(t.c, t.a)
        }
        return out.toTypedArray()
    }

    private fun buildIcosahedronMesh(): TriMesh {
        val p = ((1.0 + sqrt(5.0)) * 0.5).toFloat()
        val raw = listOf(
            Vec3(-1f, p, 0f), Vec3(1f, p, 0f), Vec3(-1f, -p, 0f), Vec3(1f, -p, 0f),
            Vec3(0f, -1f, p), Vec3(0f, 1f, p), Vec3(0f, -1f, -p), Vec3(0f, 1f, -p),
            Vec3(p, 0f, -1f), Vec3(p, 0f, 1f), Vec3(-p, 0f, -1f), Vec3(-p, 0f, 1f),
        )
        val verts = normalizeVerts(raw)
        val tint = 0xFF38BDF8.toInt()
        val faceIdx = arrayOf(
            intArrayOf(0, 11, 5), intArrayOf(0, 5, 1), intArrayOf(0, 1, 7), intArrayOf(0, 7, 10), intArrayOf(0, 10, 11),
            intArrayOf(1, 5, 9), intArrayOf(5, 11, 4), intArrayOf(11, 10, 2), intArrayOf(10, 7, 6), intArrayOf(7, 1, 8),
            intArrayOf(3, 9, 4), intArrayOf(3, 4, 2), intArrayOf(3, 2, 6), intArrayOf(3, 6, 8), intArrayOf(3, 8, 9),
            intArrayOf(4, 9, 5), intArrayOf(2, 4, 11), intArrayOf(6, 2, 10), intArrayOf(8, 6, 7), intArrayOf(9, 8, 1),
        )
        val tris = faceIdx.map { Tri(it[0], it[1], it[2], tint) }
        return TriMesh("ICOSAHEDRON", verts, tris.toTypedArray(), buildUniqueEdges(tris), tint)
    }

    private fun buildCubeMesh(): TriMesh {
        val raw = listOf(
            Vec3(-1f, -1f, -1f), Vec3(1f, -1f, -1f), Vec3(1f, 1f, -1f), Vec3(-1f, 1f, -1f),
            Vec3(-1f, -1f, 1f), Vec3(1f, -1f, 1f), Vec3(1f, 1f, 1f), Vec3(-1f, 1f, 1f),
        )
        val verts = normalizeVerts(raw)
        val c1 = 0xFF38BDF8.toInt()
        val c2 = 0xFF22D3EE.toInt()
        val c3 = 0xFF818CF8.toInt()
        val tris = listOf(
            // Front (+z) CCW
            Tri(4, 5, 6, c1), Tri(4, 6, 7, c1),
            // Back (-z) CCW
            Tri(1, 0, 3, c2), Tri(1, 3, 2, c2),
            // Right (+x)
            Tri(5, 1, 2, c3), Tri(5, 2, 6, c3),
            // Left (-x)
            Tri(0, 4, 7, c3), Tri(0, 7, 3, c3),
            // Top (+y)
            Tri(7, 6, 2, c2), Tri(7, 2, 3, c2),
            // Bottom (-y)
            Tri(0, 1, 5, c1), Tri(0, 5, 4, c1),
        )
        val edges = arrayOf(
            Edge(0, 1), Edge(1, 2), Edge(2, 3), Edge(3, 0),
            Edge(4, 5), Edge(5, 6), Edge(6, 7), Edge(7, 4),
            Edge(0, 4), Edge(1, 5), Edge(2, 6), Edge(3, 7),
        )
        return TriMesh("3D CUBE", verts, tris.toTypedArray(), edges, c1)
    }

    private fun buildPyramidMesh(): TriMesh {
        val raw = listOf(
            Vec3(0f, 1.25f, 0f),
            Vec3(-1f, -0.75f, 1f),
            Vec3(1f, -0.75f, 1f),
            Vec3(1f, -0.75f, -1f),
            Vec3(-1f, -0.75f, -1f),
        )
        val verts = normalizeVerts(raw)
        val gold = 0xFFF59E0B.toInt()
        val tris = listOf(
            Tri(0, 1, 2, gold), Tri(0, 2, 3, gold), Tri(0, 3, 4, gold), Tri(0, 4, 1, gold),
            Tri(1, 4, 3, 0xFFD97706.toInt()), Tri(1, 3, 2, 0xFFD97706.toInt()),
        )
        return TriMesh("3D PYRAMID", verts, tris.toTypedArray(), buildUniqueEdges(tris), gold)
    }

    private fun buildSphereMesh(stacks: Int, slices: Int): TriMesh {
        val verts = ArrayList<Vec3>((stacks + 1) * slices)
        val tris = ArrayList<Tri>(stacks * slices * 2)
        val col = 0xFF34D399.toInt()
        for (i in 0..stacks) {
            val lat = (PI * i / stacks - PI * 0.5).toFloat()
            val cl = cos(lat); val sl = sin(lat)
            for (j in 0 until slices) {
                val lon = (2.0 * PI * j / slices).toFloat()
                verts.add(Vec3(cl * cos(lon), sl, cl * sin(lon)))
            }
        }
        for (i in 0 until stacks) {
            for (j in 0 until slices) {
                val jn = (j + 1) % slices
                val a = i * slices + j
                val b = i * slices + jn
                val c = (i + 1) * slices + jn
                val d = (i + 1) * slices + j
                if (i > 0) tris.add(Tri(a, c, b, col))
                if (i < stacks - 1) tris.add(Tri(a, d, c, col))
            }
        }
        return TriMesh("3D SPHERE", verts.toTypedArray(), tris.toTypedArray(), buildUniqueEdges(tris), col)
    }

    private fun buildTorusMesh(ringSegs: Int, tubeSegs: Int, rMaj: Float, rMin: Float): TriMesh {
        val verts = ArrayList<Vec3>(ringSegs * tubeSegs)
        val tris = ArrayList<Tri>(ringSegs * tubeSegs * 2)
        val col = 0xFFA78BFA.toInt()
        for (i in 0 until ringSegs) {
            val phi = (2.0 * PI * i / ringSegs).toFloat()
            val cp = cos(phi); val sp = sin(phi)
            for (j in 0 until tubeSegs) {
                val th = (2.0 * PI * j / tubeSegs).toFloat()
                val ct = cos(th); val st = sin(th)
                verts.add(Vec3((rMaj + rMin * ct) * cp, rMin * st, (rMaj + rMin * ct) * sp))
            }
        }
        for (i in 0 until ringSegs) {
            val inx = (i + 1) % ringSegs
            for (j in 0 until tubeSegs) {
                val jnx = (j + 1) % tubeSegs
                val a = i * tubeSegs + j
                val b = inx * tubeSegs + j
                val c = inx * tubeSegs + jnx
                val d = i * tubeSegs + jnx
                tris.add(Tri(a, b, c, col))
                tris.add(Tri(a, c, d, col))
            }
        }
        return TriMesh("3D TORUS", normalizeVerts(verts), tris.toTypedArray(), buildUniqueEdges(tris), col)
    }

    private fun buildTeacupMesh(): TriMesh {
        val slices = 18
        val rings = arrayOf(
            // (radius, y) profile for chawan ceramic bowl
            floatArrayOf(0.42f, -0.68f),
            floatArrayOf(0.56f, -0.58f),
            floatArrayOf(0.78f, -0.20f),
            floatArrayOf(0.88f, 0.25f),
            floatArrayOf(0.84f, 0.45f),
        )
        val raw = ArrayList<Vec3>(rings.size * slices + 2)
        val tris = ArrayList<Tri>(rings.size * slices * 2 + slices * 2)
        val glazeCol = 0xFF2D7A5C.toInt()
        val matchaCol = 0xFF8BC34A.toInt()
        for (r in rings) {
            for (s in 0 until slices) {
                val a = (2.0 * PI * s / slices).toFloat()
                raw.add(Vec3(cos(a) * r[0], r[1], sin(a) * r[0]))
            }
        }
        val botCenter = raw.size; raw.add(Vec3(0f, -0.68f, 0f))
        val topCenter = raw.size; raw.add(Vec3(0f, 0.30f, 0f))
        for (ri in 0 until rings.size - 1) {
            for (s in 0 until slices) {
                val sn = (s + 1) % slices
                val a = ri * slices + s
                val b = ri * slices + sn
                val c = (ri + 1) * slices + sn
                val d = (ri + 1) * slices + s
                tris.add(Tri(a, c, b, glazeCol))
                tris.add(Tri(a, d, c, glazeCol))
            }
        }
        val topRing = (rings.size - 1) * slices
        for (s in 0 until slices) {
            val sn = (s + 1) % slices
            tris.add(Tri(botCenter, s, sn, glazeCol))
            tris.add(Tri(topCenter, topRing + sn, topRing + s, matchaCol))
        }
        return TriMesh("UJI MATCHA CHAWAN", normalizeVerts(raw), tris.toTypedArray(), buildUniqueEdges(tris), glazeCol)
    }

    private fun buildDynamicWaveMesh(timeSec: Float): TriMesh {
        val n = 11
        val raw = ArrayList<Vec3>(n * n)
        val tris = ArrayList<Tri>((n - 1) * (n - 1) * 2)
        val col = 0xFF22D3EE.toInt()
        for (iz in 0 until n) {
            for (ix in 0 until n) {
                val x = (ix - (n - 1) * 0.5f) * 0.22f
                val z = (iz - (n - 1) * 0.5f) * 0.22f
                val r = sqrt(x * x + z * z)
                val y = sin(r * 4.0f - timeSec * 2.8f) * 0.34f / (1f + r * 0.35f)
                raw.add(Vec3(x, y, z))
            }
        }
        for (iz in 0 until n - 1) {
            for (ix in 0 until n - 1) {
                val a = iz * n + ix
                val b = a + 1
                val c = a + n + 1
                val d = a + n
                tris.add(Tri(a, c, b, col))
                tris.add(Tri(a, d, c, col))
            }
        }
        return TriMesh("4D WAVE SURFACE", normalizeVerts(raw), tris.toTypedArray(), buildUniqueEdges(tris), col)
    }

    private fun buildDynamicTesseractMesh(rotXW: Float, rotYW: Float): TriMesh {
        val cxw = cos(rotXW); val sxw = sin(rotXW)
        val cyw = cos(rotYW); val syw = sin(rotYW)
        val raw = ArrayList<Vec3>(16)
        for (i in 0 until 16) {
            val v = tesseractVerts4D[i]
            val x1 = v[0] * cxw - v[3] * sxw
            val w1 = v[0] * sxw + v[3] * cxw
            val y2 = v[1] * cyw - w1 * syw
            val w2 = v[1] * syw + w1 * cyw
            val k4 = 2.0f / (2.85f - w2).coerceAtLeast(0.75f)
            raw.add(Vec3(x1 * k4, y2 * k4, v[2] * k4))
        }
        val tris = ArrayList<Tri>(tesseractQuads.size * 2)
        for (qi in tesseractQuads.indices) {
            val q = tesseractQuads[qi]
            val tint = if (qi < 6) 0xFF38BDF8.toInt() else 0xFFF59E0B.toInt()
            tris.add(Tri(q[0], q[1], q[2], tint))
            tris.add(Tri(q[0], q[2], q[3], tint))
        }
        return TriMesh("4D TESSERACT", normalizeVerts(raw), tris.toTypedArray(), tesseractEdges, 0xFF38BDF8.toInt())
    }

    /**
     * Exact Newell-normal local-plane ear clipping triangulation ported from the Senvia CPU OBJ viewer.
     */
    private fun triangulateFaceEarClipping(face: IntArray, verts: List<Vec3>, tint: Int): List<Tri> {
        if (face.size < 3) return emptyList()
        if (face.size == 3) return listOf(Tri(face[0], face[1], face[2], tint))
        // Newell normal for arbitrary planar concave/convex polygon
        var nx = 0.0; var ny = 0.0; var nz = 0.0
        for (i in face.indices) {
            val a = verts[face[i]]; val b = verts[face[(i + 1) % face.size]]
            nx += (a.y - b.y) * (a.z + b.z)
            ny += (a.z - b.z) * (a.x + b.x)
            nz += (a.x - b.x) * (a.y + b.y)
        }
        val nLen = sqrt(nx * nx + ny * ny + nz * nz)
        if (nLen < 1e-10) return emptyList()
        val ax = abs(nx); val ay = abs(ny); val az = abs(nz)
        val dropAxis = when {
            ax >= ay && ax >= az -> 0
            ay >= ax && ay >= az -> 1
            else -> 2
        }
        val px = DoubleArray(face.size)
        val py = DoubleArray(face.size)
        for (i in face.indices) {
            val v = verts[face[i]]
            when (dropAxis) {
                0 -> { px[i] = v.y.toDouble(); py[i] = v.z.toDouble() }
                1 -> { px[i] = v.x.toDouble(); py[i] = v.z.toDouble() }
                else -> { px[i] = v.x.toDouble(); py[i] = v.y.toDouble() }
            }
        }
        fun orient(a: Int, b: Int, c: Int): Double =
            (px[b] - px[a]) * (py[c] - py[a]) - (py[b] - py[a]) * (px[c] - px[a])

        var area2 = 0.0
        for (i in face.indices) {
            val j = (i + 1) % face.size
            area2 += px[i] * py[j] - px[j] * py[i]
        }
        if (abs(area2) < 1e-11) return emptyList()
        val sign = if (area2 > 0.0) 1.0 else -1.0

        val rem = ArrayList<Int>(face.size)
        for (i in face.indices) rem.add(i)
        val out = ArrayList<Tri>(face.size - 2)
        while (rem.size > 3) {
            var clipped = false
            for (k in rem.indices) {
                val a = rem[(k - 1 + rem.size) % rem.size]
                val b = rem[k]
                val c = rem[(k + 1) % rem.size]
                if (sign * orient(a, b, c) <= 1e-11) continue
                var containsOther = false
                for (q in rem) {
                    if (q == a || q == b || q == c) continue
                    if (sign * orient(a, b, q) >= -1e-11 &&
                        sign * orient(b, c, q) >= -1e-11 &&
                        sign * orient(c, a, q) >= -1e-11
                    ) {
                        containsOther = true; break
                    }
                }
                if (containsOther) continue
                out.add(Tri(face[a], face[b], face[c], tint))
                rem.removeAt(k)
                clipped = true
                break
            }
            if (!clipped) {
                // Safe fan fallback on near-degenerate sliver
                for (k in 1 until rem.size - 1) {
                    out.add(Tri(face[rem[0]], face[rem[k]], face[rem[k + 1]], tint))
                }
                return out
            }
        }
        out.add(Tri(face[rem[0]], face[rem[1]], face[rem[2]], tint))
        return out
    }

    private fun loadObjMeshCached(path: String): TriMesh? {
        if (path.isBlank()) return null
        val f = File(path)
        if (!f.isFile || !f.canRead()) return null
        val mt = f.lastModified()
        val prev = cachedObj
        if (prev != null && prev.path == path && prev.mtime == mt) return prev.mesh

        val rawVerts = ArrayList<Vec3>(256)
        val rawFaces = ArrayList<IntArray>(512)
        runCatching {
            f.bufferedReader().useLines { lines ->
                for (ln in lines) {
                    val s = ln.trim()
                    if (s.startsWith("v ")) {
                        val t = s.split(Regex("\\s+"))
                        if (t.size >= 4) {
                            val vx = t[1].toFloatOrNull() ?: continue
                            val vy = t[2].toFloatOrNull() ?: continue
                            val vz = t[3].toFloatOrNull() ?: continue
                            if (vx.isFinite() && vy.isFinite() && vz.isFinite()) {
                                rawVerts.add(Vec3(vx, vy, vz))
                            }
                        }
                    } else if (s.startsWith("f ") && rawFaces.size < 4500) {
                        val t = s.split(Regex("\\s+"))
                        if (t.size >= 4) {
                            val fIds = IntArray(t.size - 1)
                            var ok = true
                            for (k in 1 until t.size) {
                                val rawIdx = t[k].substringBefore('/').toIntOrNull()
                                if (rawIdx == null) { ok = false; break }
                                val idx = if (rawIdx > 0) rawIdx - 1 else rawVerts.size + rawIdx
                                if (idx !in rawVerts.indices) { ok = false; break }
                                fIds[k - 1] = idx
                            }
                            if (ok) rawFaces.add(fIds)
                        }
                    }
                }
            }
        }
        if (rawVerts.isEmpty()) return null
        val tint = 0xFF38BDF8.toInt()
        val tris = ArrayList<Tri>(rawFaces.size)
        for (face in rawFaces) {
            tris.addAll(triangulateFaceEarClipping(face, rawVerts, tint))
        }
        val built = TriMesh(
            label = "OBJ: ${f.name.take(18)}",
            verts = normalizeVerts(rawVerts),
            tris = tris.toTypedArray(),
            edges = buildUniqueEdges(tris),
            baseHueRgb = tint,
        )
        cachedObj = CachedObjMesh(path, mt, built)
        return built
    }

    private fun resolveMesh(scene: AsciiSceneInstruction, timeSec: Float): TriMesh = when (scene.objectKind) {
        "icosahedron" -> icosahedronMesh
        "cube" -> cubeMesh
        "pyramid" -> pyramidMesh
        "sphere" -> sphereMesh
        "torus" -> torusMesh
        "teacup" -> teacupMesh
        "wave" -> buildDynamicWaveMesh(timeSec)
        "tesseract" -> {
            val animT = if (scene.animationType == "static") 0f else timeSec * 0.72f
            buildDynamicTesseractMesh(scene.rotXW + animT * 0.85f, scene.rotYW + animT * 0.52f)
        }
        "obj_mesh" -> loadObjMeshCached(scene.objPath) ?: icosahedronMesh
        else -> icosahedronMesh
    }

    private fun shadeRgb(baseRgb: Int, intensity01: Float, monochrome: Boolean): Int {
        val l = intensity01.coerceIn(0.10f, 1.0f)
        if (monochrome) {
            val c = (42 + 208 * l).roundToInt().coerceIn(20, 252)
            return Color.rgb((c * 88) / 100, c, c)
        }
        val r = (Color.red(baseRgb) * l).roundToInt().coerceIn(14, 255)
        val g = (Color.green(baseRgb) * l).roundToInt().coerceIn(18, 255)
        val b = (Color.blue(baseRgb) * l).roundToInt().coerceIn(22, 255)
        return Color.rgb(r, g, b)
    }

    private fun bresenhamLine(
        x0In: Int, y0In: Int, x1In: Int, y1In: Int,
        w: Int, h: Int,
        plotFn: (Int, Int) -> Unit,
    ) {
        var x0 = x0In; var y0 = y0In
        val dx = abs(x1In - x0); val dy = -abs(y1In - y0)
        val sx = if (x0 < x1In) 1 else -1
        val sy = if (y0 < y1In) 1 else -1
        var err = dx + dy
        var guard = 0
        while (guard++ < (w + h) * 3) {
            if (x0 in 0 until w && y0 in 0 until h) plotFn(x0, y0)
            if (x0 == x1In && y0 == y1In) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; x0 += sx }
            if (e2 <= dx) { err += dx; y0 += sy }
        }
    }

    /**
     * Core Z-buffered rasterizer into an ARGB pixel buffer (used directly by PIXELS mode and
     * sampled into 2x4 Bayer-dithered Braille dots or solid shaded ASCII cells!).
     */
    fun rasterizeToPixelBuffer(
        scene: AsciiSceneInstruction,
        timeSec: Float,
        w: Int,
        h: Int,
        outPixels: IntArray,
        outLitMask: BooleanArray? = null,
    ): String {
        val mesh = resolveMesh(scene, timeSec)
        val bgCol = 0xFF061117.toInt()
        outPixels.fill(bgCol)
        outLitMask?.fill(false)

        val animT = when (scene.animationType) {
            "static" -> 0f
            "pulse" -> sin(timeSec * 1.8f) * 0.55f
            "orbit" -> timeSec * 0.95f
            else -> timeSec * 0.55f
        }
        val yaw = scene.rotY + animT
        val pitch = scene.rotX
        val cy = cos(yaw); val sy = sin(yaw)
        val cp = cos(pitch); val sp = sin(pitch)
        val isOrtho = scene.projection == "orthographic"
        val dist = scene.cameraDistance.coerceIn(1.5f, 8.0f)
        val focal = min(w, h) * 0.96f

        val nVerts = mesh.verts.size
        val camX = FloatArray(nVerts); val camY = FloatArray(nVerts); val camZ = FloatArray(nVerts)
        val scrX = FloatArray(nVerts); val scrY = FloatArray(nVerts); val scrInvZ = FloatArray(nVerts)

        for (i in 0 until nVerts) {
            val v = mesh.verts[i]
            val xx = v.x * cy + v.z * sy
            val zz0 = -v.x * sy + v.z * cy
            val yy = v.y * cp - zz0 * sp
            val zz = v.y * sp + zz0 * cp
            camX[i] = xx; camY[i] = yy; camZ[i] = zz
            val depth = if (isOrtho) dist else max(0.10f, dist - zz)
            val invD = 1.0f / depth
            scrX[i] = w * 0.5f + xx * focal * invD
            scrY[i] = h * 0.5f - yy * focal * invD
            scrInvZ[i] = if (isOrtho) (zz + 4f) * 0.1f else invD
        }

        val zBuf = FloatArray(w * h) { -1e10f }
        val lightX = 0.35f; val lightY = 0.55f; val lightZ = 0.76f
        val lightLen = sqrt(lightX * lightX + lightY * lightY + lightZ * lightZ)
        val lx = lightX / lightLen; val ly = lightY / lightLen; val lz = lightZ / lightLen
        val doCull = scene.backFaceCull && scene.objectKind != "tesseract" && scene.objectKind != "wave"
        val mono = !scene.color

        if (scene.surfaceShading && mesh.tris.isNotEmpty() && scene.objectKind != "tesseract") {
            for (tri in mesh.tris) {
                val ia = tri.a; val ib = tri.b; val ic = tri.c
                val e1x = camX[ib] - camX[ia]; val e1y = camY[ib] - camY[ia]; val e1z = camZ[ib] - camZ[ia]
                val e2x = camX[ic] - camX[ia]; val e2y = camY[ic] - camY[ia]; val e2z = camZ[ic] - camZ[ia]
                val nx = e1y * e2z - e1z * e2y
                val ny = e1z * e2x - e1x * e2z
                val nz = e1x * e2y - e1y * e2x
                if (doCull && nz <= 0f) continue
                val nLen = sqrt(nx * nx + ny * ny + nz * nz)
                if (nLen < 1e-8f) continue
                val ndotl = abs((nx * lx + ny * ly + nz * lz) / nLen)
                val intensity = (0.14f + 0.86f * ndotl).coerceIn(0.12f, 1.0f)

                val ax = scrX[ia]; val ay = scrY[ia]; val az = scrInvZ[ia]
                val bx = scrX[ib]; val by = scrY[ib]; val bz = scrInvZ[ib]
                val cx = scrX[ic]; val cy2 = scrY[ic]; val cz = scrInvZ[ic]
                val area = (bx - ax) * (cy2 - ay) - (by - ay) * (cx - ax)
                if (abs(area) < 1e-6f) continue
                val invArea = 1.0f / area

                val yMin = max(0, floor(min(ay, min(by, cy2))).toInt())
                val yMax = min(h - 1, ceil(max(ay, max(by, cy2))).toInt())
                val xMin = max(0, floor(min(ax, min(bx, cx))).toInt())
                val xMax = min(w - 1, ceil(max(ax, max(bx, cx))).toInt())
                val litCol = shadeRgb(tri.tintArgb, intensity, mono)

                for (py in yMin..yMax) {
                    val fpy = py + 0.5f
                    val rowOff = py * w
                    for (px in xMin..xMax) {
                        val fpx = px + 0.5f
                        val wa = ((bx - fpx) * (cy2 - fpy) - (by - fpy) * (cx - fpx)) * invArea
                        val wb = ((cx - fpx) * (ay - fpy) - (cy2 - fpy) * (ax - fpx)) * invArea
                        val wc = 1.0f - wa - wb
                        if (wa < -1e-4f || wb < -1e-4f || wc < -1e-4f) continue
                        val z = wa * az + wb * bz + wc * cz
                        val idx = rowOff + px
                        if (z > zBuf[idx]) {
                            zBuf[idx] = z
                            outPixels[idx] = litCol
                            if (outLitMask != null) {
                                val thresh = (BAYER4[py and 3][px and 3] + 0.5f) / 16.0f
                                outLitMask[idx] = intensity > thresh
                            }
                        }
                    }
                }
            }
        } else {
            // Clean culled or 4D wireframe rasterization
            val wireCol = if (mono) 0xFFE2F7FB.toInt() else mesh.baseHueRgb
            val visibleEdges = if (doCull && mesh.tris.isNotEmpty()) {
                val set = HashSet<Long>(mesh.tris.size * 2)
                for (tri in mesh.tris) {
                    val e1x = camX[tri.b] - camX[tri.a]; val e1y = camY[tri.b] - camY[tri.a]
                    val e2x = camX[tri.c] - camX[tri.a]; val e2y = camY[tri.c] - camY[tri.a]
                    val nz = e1x * e2y - e1y * e2x
                    if (nz > 0f) {
                        val pairs = arrayOf(tri.a to tri.b, tri.b to tri.c, tri.c to tri.a)
                        for ((p0, p1) in pairs) {
                            val lo = min(p0, p1); val hi = max(p0, p1)
                            set.add((lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL))
                        }
                    }
                }
                set
            } else {
                null
            }
            for (e in mesh.edges) {
                if (visibleEdges != null) {
                    val lo = min(e.a, e.b); val hi = max(e.a, e.b)
                    val key = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
                    if (key !in visibleEdges) continue
                }
                val edgeCol = if (!mono && scene.objectKind == "tesseract") {
                    if (e.a < 8 && e.b < 8) 0xFF38BDF8.toInt() else if (e.a >= 8 && e.b >= 8) 0xFFF59E0B.toInt() else 0xFF34D399.toInt()
                } else {
                    wireCol
                }
                bresenhamLine(
                    scrX[e.a].roundToInt(), scrY[e.a].roundToInt(),
                    scrX[e.b].roundToInt(), scrY[e.b].roundToInt(),
                    w, h,
                ) { px, py ->
                    val idx = py * w + px
                    outPixels[idx] = edgeCol
                    if (outLitMask != null) outLitMask[idx] = true
                }
            }
        }

        // Animated rising thermal steam above Teacup when Tea is hot!
        if (scene.objectKind == "teacup" && teaSteamOverride01 > 0.10f) {
            val steam = teaSteamOverride01.coerceIn(0f, 1f)
            val wisps = if (steam > 0.55f) 3 else 1
            val steamCol = 0xFFE2F7FB.toInt()
            for (k in 0 until wisps) {
                val baseX = (w * 0.5f + (k - (wisps - 1) * 0.5f) * w * 0.11f).roundToInt()
                val startY = (h * 0.34f).roundToInt()
                val heightPx = (h * (0.14f + 0.16f * steam)).roundToInt().coerceAtLeast(4)
                for (s in 0 until heightPx) {
                    val u = s.toFloat() / heightPx.toFloat()
                    val sx = (baseX + sin(timeSec * 3.4f + u * 5.0f + k * 1.9f) * (w * 0.035f)).roundToInt()
                    val sy = startY - s
                    if (sx in 0 until w && sy in 0 until h) {
                        outPixels[sy * w + sx] = steamCol
                        if (outLitMask != null) outLitMask[sy * w + sx] = true
                    }
                }
            }
        }

        val degY = (((yaw * 180f / PI.toFloat()) % 360f) + 360f) % 360f
        val modeTag = "${scene.surfaceKind().label} • ${if (scene.surfaceShading) "SHADED" else "WIRE"}"
        return String.format(
            Locale.US,
            "%s %s • %s • %.0f° • d=%.1f",
            scene.stateBadge.badge,
            mesh.label,
            modeTag,
            degY,
            dist,
        )
    }

    /**
     * Renders a crisp text frame (Braille 2x4 with Bayer dithering OR Solid Shaded ASCII) for chat,
     * terminal, tools, and HTTP APIs.
     */
    fun renderFrame(
        scene: AsciiSceneInstruction,
        timeSec: Float = 0f,
        cols: Int = 42,
        rows: Int = 18,
    ): AsciiRenderedFrame {
        val c = cols.coerceIn(18, 96)
        val r = rows.coerceIn(9, 44)
        val surface = scene.surfaceKind()
        if (surface == SpatialRenderSurface.BRAILLE) {
            val pw = c * 2
            val ph = r * 4
            val px = IntArray(pw * ph)
            val mask = BooleanArray(pw * ph)
            val stats = rasterizeToPixelBuffer(scene, timeSec, pw, ph, px, mask)
            val lines = ArrayList<String>(r)
            val cellColors = if (scene.color) IntArray(c * r) { 0xFFD8F3F8.toInt() } else null
            for (row in 0 until r) {
                val chars = CharArray(c)
                val y0 = row * 4
                for (col in 0 until c) {
                    val x0 = col * 2
                    var bits = 0
                    if (mask[(y0 + 0) * pw + x0 + 0]) bits = bits or 1
                    if (mask[(y0 + 1) * pw + x0 + 0]) bits = bits or 2
                    if (mask[(y0 + 2) * pw + x0 + 0]) bits = bits or 4
                    if (mask[(y0 + 3) * pw + x0 + 0]) bits = bits or 64
                    if (mask[(y0 + 0) * pw + x0 + 1]) bits = bits or 8
                    if (mask[(y0 + 1) * pw + x0 + 1]) bits = bits or 16
                    if (mask[(y0 + 2) * pw + x0 + 1]) bits = bits or 32
                    if (mask[(y0 + 3) * pw + x0 + 1]) bits = bits or 128
                    chars[col] = (0x2800 + bits).toChar()
                    if (cellColors != null && bits != 0) {
                        cellColors[row * c + col] = px[(y0 + 1) * pw + x0]
                    }
                }
                lines.add(String(chars))
            }
            return AsciiRenderedFrame(c, r, lines, cellColors, stats, scene.toJson().toString())
        }

        // Solid Z-buffered ASCII character rasterization (` .:-=+*#%@`)
        val px = IntArray(c * r)
        val stats = rasterizeToPixelBuffer(scene, timeSec, c, r, px, null)
        val lines = ArrayList<String>(r)
        val cellColors = if (scene.color) IntArray(c * r) { 0xFFD8F3F8.toInt() } else null
        for (row in 0 until r) {
            val chars = CharArray(c)
            val rowOff = row * c
            for (col in 0 until c) {
                val argb = px[rowOff + col]
                if (argb == 0xFF061117.toInt()) {
                    chars[col] = ' '
                } else {
                    val luma = (0.299f * Color.red(argb) + 0.587f * Color.green(argb) + 0.114f * Color.blue(argb)) / 255f
                    val idx = (luma.coerceIn(0.08f, 1f) * (SHADE_RAMP.length - 1)).roundToInt()
                        .coerceIn(1, SHADE_RAMP.length - 1)
                    chars[col] = SHADE_RAMP[idx]
                    if (cellColors != null) cellColors[rowOff + col] = argb
                }
            }
            lines.add(String(chars))
        }
        return AsciiRenderedFrame(c, r, lines, cellColors, stats, scene.toJson().toString())
    }
}

/**
 * Scalable Interactive 3D/4D Viewport supporting:
 *  - True lit RGB/Monochrome Pixels (`SpatialRenderSurface.PIXELS`)
 *  - 2x4 Bayer-Dithered Unicode Braille (`SpatialRenderSurface.BRAILLE`)
 *  - Solid Z-Buffered ASCII (`SpatialRenderSurface.ASCII`)
 *  - Direct touch drag orbit (yaw & pitch) + camera zoom distance!
 */
class SentiaAsciiSpatialViewportView(context: Context) : View(context) {

    var scene: AsciiSceneInstruction = AsciiSceneInstruction()
        set(value) {
            field = value
            invalidate()
        }

    var playing: Boolean = true
        set(value) {
            field = value
            if (value) scheduleTick() else removeCallbacks(frameTicker)
            invalidate()
        }

    var manualAngleRad: Float = 0.55f
        set(value) {
            field = value
            invalidate()
        }

    var manualPitchRad: Float = 0.25f
        set(value) {
            field = value.coerceIn(-1.45f, 1.45f)
            invalidate()
        }

    private var simTimeSec: Float = 0f
    private var lastFrameMs: Long = 0L
    private var latestFrame: AsciiRenderedFrame? = null
    private var lastTouchX: Float = 0f
    private var lastTouchY: Float = 0f

    private var pixelBmp: Bitmap? = null
    private var pixelBuf: IntArray = IntArray(0)
    private val srcRect = Rect()
    private val dstRect = RectF()

    private val bgPaint = Paint().apply { color = 0xFF061117.toInt(); style = Paint.Style.FILL }
    private val bmpPaint = Paint().apply { isFilterBitmap = false; isDither = false }
    private val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF38BDF8.toInt()
        typeface = Typeface.MONOSPACE
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE2F7FB.toInt()
        typeface = Typeface.MONOSPACE
    }

    private val frameTicker = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || !playing) return
            val now = System.currentTimeMillis()
            val dt = if (lastFrameMs == 0L) 0.066f else ((now - lastFrameMs) / 1000f).coerceIn(0.01f, 0.20f)
            lastFrameMs = now
            if (scene.animationType != "static") simTimeSec += dt
            invalidate()
            val delay = (1000L / scene.fps.coerceIn(1, 30)).coerceIn(33L, 500L)
            postDelayed(this, delay)
        }
    }

    private fun scheduleTick() {
        removeCallbacks(frameTicker)
        lastFrameMs = System.currentTimeMillis()
        postDelayed(frameTicker, (1000L / scene.fps.coerceIn(1, 30)).coerceIn(33L, 500L))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (playing) scheduleTick()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTicker)
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x; lastTouchY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                val dy = event.y - lastTouchY
                lastTouchX = event.x; lastTouchY = event.y
                manualAngleRad += dx * 0.014f
                manualPitchRad = (manualPitchRad + dy * 0.012f).coerceIn(-1.45f, 1.45f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    fun latestRenderedFrame(): AsciiRenderedFrame? = latestFrame

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 8f || h <= 8f) return
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val headerH = 16f * d
        val activeScene = scene.copy(rotY = manualAngleRad, rotX = manualPitchRad)
        val surface = activeScene.surfaceKind()

        if (surface == SpatialRenderSurface.PIXELS) {
            // Scalable aspect-correct pixel buffer: sharp at compact, medium, large, and fullscreen sizes!
            val availW = (w - 12f * d).coerceAtLeast(16f)
            val availH = (h - headerH - 6f * d).coerceAtLeast(16f)
            val targetH = (availH / (2.2f * d)).roundToInt().coerceIn(56, 160)
            val targetW = ((targetH * (availW / availH)).roundToInt()).coerceIn(64, 240)
            if (pixelBmp == null || pixelBmp!!.width != targetW || pixelBmp!!.height != targetH) {
                pixelBmp?.recycle()
                pixelBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                pixelBuf = IntArray(targetW * targetH)
            }
            val stats = SentiaAsciiSpatialRenderer.rasterizeToPixelBuffer(activeScene, simTimeSec, targetW, targetH, pixelBuf, null)
            pixelBmp!!.setPixels(pixelBuf, 0, targetW, 0, 0, targetW, targetH)
            headerPaint.textSize = 9.2f * d
            canvas.drawText(stats, 8f * d, headerH - 3f * d, headerPaint)
            srcRect.set(0, 0, targetW, targetH)
            dstRect.set(6f * d, headerH, w - 6f * d, h - 4f * d)
            canvas.drawBitmap(pixelBmp!!, srcRect, dstRect, bmpPaint)
            return
        }

        // Scalable Braille or Solid ASCII grid adapting dynamically to viewport dimensions!
        val availW = (w - 14f * d).coerceAtLeast(16f)
        val availH = (h - headerH - 6f * d).coerceAtLeast(16f)
        val rows = (availH / (9.5f * d)).roundToInt().coerceIn(11, 34)
        val cols = (availW / (5.8f * d)).roundToInt().coerceIn(24, 72)
        val frame = SentiaAsciiSpatialRenderer.renderFrame(activeScene, simTimeSec, cols, rows)
        latestFrame = frame

        headerPaint.textSize = 9.2f * d
        canvas.drawText(frame.statsLine, 8f * d, headerH - 3f * d, headerPaint)

        val cellW = availW / cols.toFloat()
        val cellH = availH / rows.toFloat()
        glyphPaint.textSize = min(cellH * 0.96f, cellW * 1.66f).coerceIn(6f, 24f * d)

        val colors = frame.cellColorsArgb
        if (colors == null) {
            glyphPaint.color = 0xFFE2F7FB.toInt()
            for (r in 0 until frame.rows) {
                canvas.drawText(frame.lines[r], 7f * d, headerH + (r + 0.85f) * cellH, glyphPaint)
            }
        } else {
            val single = CharArray(1)
            for (r in 0 until frame.rows) {
                val line = frame.lines[r]
                val y = headerH + (r + 0.85f) * cellH
                val rowOff = r * frame.cols
                for (c in 0 until line.length) {
                    val ch = line[c]
                    if (ch != ' ' && ch != '\u2800') {
                        single[0] = ch
                        glyphPaint.color = colors[rowOff + c]
                        canvas.drawText(single, 0, 1, 7f * d + c * cellW, y, glyphPaint)
                    }
                }
            }
        }
    }
}
