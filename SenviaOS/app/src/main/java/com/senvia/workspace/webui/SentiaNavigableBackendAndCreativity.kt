package com.senvia.workspace.webui

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.audio.AsciiSceneInstruction
import com.senvia.workspace.audio.EngineEarMidiEngine
import com.senvia.workspace.audio.MidiPatternSnapshot
import com.senvia.workspace.audio.SentiaAsciiExpressionProtocol
import com.senvia.workspace.audio.SentiaAsciiSpatialRenderer
import com.senvia.workspace.audio.SenviaMidiCodec
import com.senvia.workspace.audio.applyPatternSnapshot
import com.senvia.workspace.cad.CadSketchProcessMode
import com.senvia.workspace.cad.SenviaCadCab01PipelineBridge
import com.senvia.workspace.cad.SenviaCadSketchAndLatheStudio
import com.senvia.workspace.cad.SenviaGroveObjStudioBridge
import com.senvia.workspace.cad.SenviaWavefrontObjIo
import com.senvia.workspace.grove.GrovePredicateTimelinesAndFoundations
import com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot
import com.senvia.workspace.shell.SenviaHomeActivity
import com.senvia.workspace.shell.SenviaQuickNavAndAdbStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Instructable Backend Instruction Layer & Grounded Creative Expression Engine for Sentia (`v1.8.2`).
 *
 * Teaches the local LLM:
 *   1. Epistemic non-assumption rules ("Who Am I / Where Am I / What Could I Do").
 *   2. Cross-referenced Predicate Timelines & Composite Context Framing.
 *   3. Navigable routes & commands across every SenviaOS studio.
 *   4. CAD Drawings + CAB-01 7-D SI verification bridge.
 *   5. Expressive & Creative Synthesis (explicitly labeled CREATIVE_SYNTHESIS, never fake fact).
 */
object SentiaNavigableBackendAndCreativity {

    @Volatile var lastActiveActivityRef: java.lang.ref.WeakReference<Activity>? = null

    fun registerActiveActivity(activity: Activity) {
        lastActiveActivityRef = java.lang.ref.WeakReference(activity)
    }

    fun buildInstructableBackendPromptBlock(context: Context): String = buildString {
        appendLine("=== SENVIAOS v1.8.2 NAVIGABLE & INSTRUCTABLE BACKEND ===")
        appendLine("1. Epistemic Non-Assumption Rule: If uncertain, state UNDETERMINED_ABSTAIN. Never invent sensor values, toggle unmapped GPIO/PWM pins, or trust single-source OpenLibre OER without a primary witness.")
        appendLine("2. Self-Discovery: Call `epistemic_self_discover` to answer Who Am I / Where Am I / What Could I Do safely (passive read-only, includes sub-480p displays 16x2..480x320 & Cell Phone Robot safety manifest).")
        appendLine("3. Predicate Timelines & Contexts: Call `library_query_predicate_timeline(query,domain)` to retrieve cross-referenced Ethics, Psychology, History, Talos, Aesop, Glass, Chemistry, and Backyard Ecology facts framed across multiple contexts.")
        appendLine("4. Navigation & Commands: Routes = ${SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.joinToString(", ") { it.first }}. Call `system_navigate_or_command(route,cmd)`.")
        appendLine("5. CAD Drawings + CAB-01: Call `cad_sketch_profile_to_3d(title,mode,material_id,scale_meters)` or `cad_audit_active_drawing(scale_meters)` for watertightness, 4-View mm bounds & 7-D SI checks.")
        appendLine("6. Creative Expression (label output CREATIVE_SYNTHESIS): Call `creative_compose_expression(medium,theme,mood,tempo_bpm)` for `midi_motif`, `cad_sculpture`, `ascii_fable`, or `oled_128x64_face`.")
    }.trim()

    fun appendNewToolSchemas(arr: JSONArray) {
        arr.put(
            JSONObject()
                .put("name", "system_navigate_or_command")
                .put("description", "Navigate SenviaOS QuickNav routes or execute an instructable backend command (lantern_on/off, midi_play_stage_5, pack_download_vintage, whoami_report, cab01_cad_demo, creative_midi_demo).")
                .put("parameters", JSONObject().put("route", "string optional").put("cmd", "string optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "epistemic_self_discover")
                .put("description", "Run passive non-assuming Who Am I / Where Am I / What Could I Do self-discovery across host hardware, sensors, USB MCU VID/PIDs, and sub-480p embedded displays.")
                .put("parameters", JSONObject().put("include_arduino_ino", "boolean optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "library_query_predicate_timeline")
                .put("description", "Query cross-referenced Predicate Timelines and Composite Context Frames (Ethics, Psychology, History, Talos, Aesop, Glass, Chemistry, Backyard Ecology).")
                .put("parameters", JSONObject().put("query", "string").put("domain", "ETHICS|PSYCH|HISTORY|ORAL|GLASS_CHEM|BACKYARD|AUTOMATA optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "cad_sketch_profile_to_3d")
                .put("description", "Build a 3D CAD mesh via Lathe/Extrude/Sweep profile pipeline, audit with CAB-01 7-D SI & 4-View mm drawings, and export .obj + .blueprint.json.")
                .put("parameters", JSONObject()
                    .put("title", "string")
                    .put("mode", "REVOLVE_LATHE_360|CLOSED_EXTRUDE_BEVEL|TUBE_PATH_SWEEP")
                    .put("preset_profile", "glass_alembic|talos_vessel|backyard_acorn_lantern|cell_robot_head|arch_handle|l_bracket")
                    .put("material_id", "string optional")
                    .put("scale_meters", "number optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "cad_audit_active_drawing")
                .put("description", "Run CAB-01 7-D SI homogeneity, watertightness, 4-View mm bounds, and UncertaintyVector5D audit on the active CAD/Grove bridge mesh.")
                .put("parameters", JSONObject().put("scale_meters", "number optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "creative_compose_expression")
                .put("description", "Create an original grounded creative artifact labeled CREATIVE_SYNTHESIS across native SenviaOS mediums: midi_motif, cad_sculpture, ascii_fable, or oled_128x64_face.")
                .put("parameters", JSONObject()
                    .put("medium", "midi_motif|cad_sculpture|ascii_fable|oled_128x64_face")
                    .put("theme", "string")
                    .put("mood", "contemplative|joyful|nocturnal|heroic")
                    .put("tempo_bpm", "integer optional")
                    .put("play_now", "boolean optional")),
        )
    }

    fun toolSystemNavigateOrCommand(context: Context, args: JSONObject): JSONObject {
        val route = args.optString("route", "").trim().lowercase(Locale.US)
        val cmd = args.optString("cmd", "").trim().lowercase(Locale.US)
        val cmdRes = if (cmd.isNotEmpty()) SenviaQuickNavAndAdbStream.executeDebugCommand(context, cmd) else ""
        var navDispatched = false
        if (route.isNotEmpty()) {
            val act = lastActiveActivityRef?.get()
            if (act != null && !act.isFinishing) {
                act.runOnUiThread { SenviaQuickNavAndAdbStream.dispatchRoute(act, route) }
                navDispatched = true
            } else {
                val i = Intent(context, SenviaHomeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(SenviaQuickNavAndAdbStream.EXTRA_NAV, route)
                    if (cmd.isNotEmpty()) putExtra(SenviaQuickNavAndAdbStream.EXTRA_CMD, cmd)
                }
                runCatching { context.startActivity(i); navDispatched = true }
            }
        }
        return JSONObject()
            .put("ok", route.isNotEmpty() || cmd.isNotEmpty())
            .put("route", route)
            .put("navDispatched", navDispatched)
            .put("cmd", cmd)
            .put("cmdResult", cmdRes)
            .put("summary", "Nav/Cmd dispatched (route=$route, cmd=$cmd): $cmdRes")
    }

    fun toolEpistemicSelfDiscover(context: Context, args: JSONObject): JSONObject {
        val report = SenviaEmbeddedDisplaysAndCellRobot.evaluateEpistemicSelfDiscovery(context, null)
        val out = report.toJson().put("ok", true).put("tool", "epistemic_self_discover")
        if (args.optBoolean("include_arduino_ino", false)) {
            val f = SenviaEmbeddedDisplaysAndCellRobot.exportCellRobotBundle(context)
            out.put("exportedInoPath", f.absolutePath)
        }
        return out
    }

    fun toolLibraryQueryPredicateTimeline(args: JSONObject): JSONObject {
        val q = args.optString("query", "").trim()
        val domRaw = args.optString("domain", "").trim().uppercase(Locale.US)
        val dom = GrovePredicateTimelinesAndFoundations.ContextFrameDomain.values().firstOrNull {
            it.code == domRaw || it.name == domRaw
        }
        val tls = GrovePredicateTimelinesAndFoundations.queryPredicateTimelines(q, dom)
        val comps = GrovePredicateTimelinesAndFoundations.queryCompositeConcepts(q)
        return JSONObject()
            .put("ok", true)
            .put("tool", "library_query_predicate_timeline")
            .put("timelineCount", tls.size)
            .put("compositeCount", comps.size)
            .put("timelines", JSONArray().apply { for (t in tls.take(12)) put(t.toJson()) })
            .put("composites", JSONArray().apply { for (c in comps.take(8)) put(c.toJson()) })
            .put("summary", GrovePredicateTimelinesAndFoundations.formatCompactDigest(q, dom))
    }

    private fun presetProfilePoints(preset: String): Pair<CadSketchProcessMode, List<Pair<Float, Float>>> =
        when (preset.lowercase(Locale.US)) {
            "glass_alembic" -> CadSketchProcessMode.REVOLVE_LATHE_360 to listOf(
                0f to -0.78f, 0.28f to -0.76f, 0.42f to -0.45f, 0.40f to -0.08f,
                0.18f to 0.25f, 0.14f to 0.55f, 0.22f to 0.72f, 0f to 0.72f,
            )
            "backyard_acorn_lantern" -> CadSketchProcessMode.REVOLVE_LATHE_360 to listOf(
                0f to -0.75f, 0.24f to -0.72f, 0.34f to -0.35f, 0.30f to 0.22f,
                0.44f to 0.32f, 0.38f to 0.56f, 0.14f to 0.74f, 0f to 0.76f,
            )
            "cell_robot_head" -> CadSketchProcessMode.REVOLVE_LATHE_360 to listOf(
                0f to -0.60f, 0.32f to -0.58f, 0.46f to -0.25f, 0.46f to 0.25f,
                0.34f to 0.56f, 0.12f to 0.64f, 0f to 0.65f,
            )
            "arch_handle" -> CadSketchProcessMode.TUBE_PATH_SWEEP to listOf(
                -0.55f to -0.1f, -0.40f to 0.42f, 0.0f to 0.62f, 0.40f to 0.42f, 0.55f to -0.1f,
            )
            "l_bracket" -> CadSketchProcessMode.CLOSED_EXTRUDE_BEVEL to listOf(
                -0.6f to -0.6f, 0.6f to -0.6f, 0.6f to -0.12f, -0.12f to -0.12f, -0.12f to 0.6f, -0.6f to 0.6f,
            )
            else -> CadSketchProcessMode.REVOLVE_LATHE_360 to listOf(
                0f to -0.80f, 0.28f to -0.78f, 0.18f to -0.45f, 0.44f to 0.0f,
                0.24f to 0.50f, 0.34f to 0.74f, 0f to 0.74f,
            )
        }

    fun toolCadSketchProfileTo3d(context: Context, args: JSONObject): JSONObject {
        val title = args.optString("title", "Sentia_Sketched_Vessel").trim().ifBlank { "Sentia_Sketched_Vessel" }
        val preset = args.optString("preset_profile", "talos_vessel")
        val (defaultMode, pts) = presetProfilePoints(preset)
        val modeName = args.optString("mode", defaultMode.name).uppercase(Locale.US)
        val mode = CadSketchProcessMode.values().firstOrNull { it.name == modeName } ?: defaultMode
        val scaleM = args.optDouble("scale_meters", 0.26).toFloat().coerceIn(0.05f, 20.0f)
        val fill01 = args.optDouble("shell_fill_01", 0.24).toFloat().coerceIn(0.05f, 1.0f)

        val mesh = SenviaCadSketchAndLatheStudio.buildSketchLayerMesh(
            title = title,
            mode = mode,
            points = pts,
            smoothIterations = 1,
            normalize = true,
        )
        SenviaCadCab01PipelineBridge.lastDrawingOrigin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.SKETCH_LATHE_EXTRUDE_SWEEP
        val audit = SenviaCadCab01PipelineBridge.auditMeshAndDrawings(
            context = context,
            mesh = mesh,
            scaleMeters = scaleM,
            shellFill01 = fill01,
            origin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.SKETCH_LATHE_EXTRUDE_SWEEP,
        )
        SenviaGroveObjStudioBridge.lastCompiledAsset = audit.compiledAsset

        val dir = runCatching {
            File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/Compiled").apply { mkdirs() }
        }.getOrElse { File(context.applicationContext.filesDir, "cad_compiled").apply { mkdirs() } }
        val safe = title.replace(Regex("[^A-Za-z0-9_]+"), "_")
        val objFile = File(dir, "$safe.obj")
        val bpFile = File(dir, "$safe.blueprint.json")
        runCatching {
            objFile.writeText(SenviaWavefrontObjIo.exportToWavefrontObjString(mesh), StandardCharsets.UTF_8)
            bpFile.writeText(audit.toJson().toString(2), StandardCharsets.UTF_8)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "cad_sketch_profile_to_3d")
            .put("epistemicLabel", "VERIFIED_CAB01_DRAWING")
            .put("objPath", objFile.absolutePath)
            .put("blueprintPath", bpFile.absolutePath)
            .put("audit", audit.toJson())
            .put("summary", "${audit.formatCompactBadge()}\n${audit.formatBlueprintTitleBlock()}")
    }

    fun toolCadAuditActiveDrawing(context: Context, args: JSONObject): JSONObject {
        val mesh = SenviaGroveObjStudioBridge.lastCompiledAsset?.mesh
            ?: SenviaCadSketchAndLatheStudio.buildSketchLayerMesh(
                "Active_Datum_Vessel",
                CadSketchProcessMode.REVOLVE_LATHE_360,
                presetProfilePoints("talos_vessel").second,
                smoothIterations = 1,
                normalize = true,
            )
        val scaleM = args.optDouble("scale_meters", 0.28).toFloat().coerceIn(0.05f, 20.0f)
        val audit = SenviaCadCab01PipelineBridge.auditMeshAndDrawings(context, mesh, scaleMeters = scaleM)
        return JSONObject()
            .put("ok", true)
            .put("tool", "cad_audit_active_drawing")
            .put("audit", audit.toJson())
            .put("summary", audit.formatBlueprintTitleBlock())
    }

    fun toolCreativeComposeExpression(context: Context, args: JSONObject): JSONObject {
        val medium = args.optString("medium", "midi_motif").trim().lowercase(Locale.US)
        val theme = args.optString("theme", "morning light over a mossy talus garden").trim()
        val mood = args.optString("mood", "contemplative").trim().lowercase(Locale.US)
        val bpm = args.optInt("tempo_bpm", when (mood) { "heroic" -> 118; "joyful" -> 112; "nocturnal" -> 86; else -> 96 }).coerceIn(60, 180)
        val playNow = args.optBoolean("play_now", false)

        return when (medium) {
            "cad_sculpture" -> {
                val preset = when {
                    "glass" in theme.lowercase(Locale.US) || "lens" in theme.lowercase(Locale.US) -> "glass_alembic"
                    "lantern" in theme.lowercase(Locale.US) || "backyard" in theme.lowercase(Locale.US) -> "backyard_acorn_lantern"
                    "robot" in theme.lowercase(Locale.US) -> "cell_robot_head"
                    else -> "talos_vessel"
                }
                val r = toolCadSketchProfileTo3d(
                    context,
                    JSONObject().put("title", "Creative_${preset}").put("preset_profile", preset).put("scale_meters", 0.24),
                )
                r.put("epistemicLabel", "CREATIVE_SYNTHESIS")
                    .put("medium", "cad_sculpture")
                    .put("theme", theme)
                    .put("summary", "[CREATIVE_SYNTHESIS • CAD Sculpture for '$theme']\n${r.optString("summary")}")
            }
            "ascii_fable" -> {
                val comps = GrovePredicateTimelinesAndFoundations.queryCompositeConcepts(theme)
                val anchor = comps.firstOrNull() ?: GrovePredicateTimelinesAndFoundations.COMPOSITE_CONCEPTS.first()
                val scene = AsciiSceneInstruction(
                    objectKind = if ("talos" in anchor.conceptId) "tesseract" else "sphere",
                    projection = "perspective",
                    renderMode = "ascii",
                    color = true,
                    stateBadge = SentiaAsciiExpressionProtocol.AsciiExpressionState.REFLECTION,
                )
                val frame = SentiaAsciiSpatialRenderer.renderFrame(scene, 0.7f, 38, 12)
                val moral = anchor.frames.values.joinToString(" | ")
                JSONObject()
                    .put("ok", true)
                    .put("epistemicLabel", "CREATIVE_SYNTHESIS")
                    .put("medium", "ascii_fable")
                    .put("theme", theme)
                    .put("ascii", frame.lines.joinToString("\n"))
                    .put("summary", "[CREATIVE_SYNTHESIS • ASCII Fable: ${anchor.title}]\n${frame.lines.joinToString("\n")}\n\nReflection: $moral")
            }
            "oled_128x64_face" -> {
                val st = when (mood) {
                    "joyful", "heroic" -> SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED
                    "nocturnal" -> SentiaAsciiExpressionProtocol.AsciiExpressionState.IDLE
                    else -> SentiaAsciiExpressionProtocol.AsciiExpressionState.CURIOUS
                }
                val pages = SenviaEmbeddedDisplaysAndCellRobot.renderExpressiveOled128x64Pages(
                    st,
                    "SENTIA:${mood.uppercase(Locale.US).take(10)}",
                    theme.uppercase(Locale.US).take(18),
                )
                val hdr = SenviaEmbeddedDisplaysAndCellRobot.exportSsd1306ProgmemHeader("sentia_creative_face", pages)
                val outFile = runCatching {
                    File(AndroidWorkspaceStorage(context).sharedRoot(), "Hardware/CellPhoneRobot").apply { mkdirs() }
                        .let { File(it, "sentia_creative_face.h").apply { writeText(hdr, StandardCharsets.UTF_8) } }
                }.getOrNull()
                JSONObject()
                    .put("ok", true)
                    .put("epistemicLabel", "CREATIVE_SYNTHESIS")
                    .put("medium", "oled_128x64_face")
                    .put("bytes", pages.size)
                    .put("headerPath", outFile?.absolutePath.orEmpty())
                    .put("summary", "[CREATIVE_SYNTHESIS • 128×64 SSD1306 Face (${pages.size} B)] state=${st.tag} mood=$mood theme='$theme' ${outFile?.let { "-> ${it.name}" } ?: ""}")
            }
            else -> {
                // Register-separated 4-bar expressive motif (Masters of Music rules: V1 C2, V2 C4 5ths, V3 C5 off-beats)
                val roots = when (mood) {
                    "joyful" -> intArrayOf(36, 41, 43, 36)       // I - IV - V - I
                    "nocturnal" -> intArrayOf(33, 38, 40, 33)    // i - iv - v - i (A minor)
                    "heroic" -> intArrayOf(38, 34, 41, 36)       // D - Bb - F - C
                    else -> intArrayOf(36, 33, 29, 31)           // C - Am - F - G
                }
                val total = EngineEarMidiEngine.TOTAL_STEPS
                val nPages = EngineEarMidiEngine.NUM_PAGES
                val drumGrid = Array(8) { BooleanArray(total) }
                val layerNotes = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { IntArray(total) { -1 } }
                val layerGates = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { IntArray(total) { 1 } }
                val pageLayerInst = arrayOf(
                    Array(nPages) { EngineEarMidiEngine.InstrumentPreset.DEEP_SUB_BASS },
                    Array(nPages) { EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO },
                    Array(nPages) { EngineEarMidiEngine.InstrumentPreset.GRAND_PIANO },
                )
                val cutoffs = FloatArray(total) { 0.62f }
                val leadOffsets = intArrayOf(0, 7, 12, 9, 7, 4, 7, 12)
                for (bar in 0 until 4) {
                    val base = bar * 16
                    val bassR = roots[bar]
                    drumGrid[0][base] = true; drumGrid[0][base + 8] = true
                    drumGrid[5][base + 4] = true; drumGrid[5][base + 12] = true
                    drumGrid[2][base + 2] = true; drumGrid[2][base + 6] = true
                    drumGrid[2][base + 10] = true; drumGrid[3][base + 14] = true
                    layerNotes[0][base] = bassR; layerGates[0][base] = 6
                    layerNotes[0][base + 8] = bassR + 7; layerGates[0][base + 8] = 4
                    layerNotes[1][base] = bassR + 24; layerGates[1][base] = 6
                    layerNotes[1][base + 8] = bassR + 24; layerGates[1][base + 8] = 6
                    layerNotes[2][base + 2] = (bassR + 24 + leadOffsets[(bar * 2) % leadOffsets.size]).coerceIn(60, 84)
                    layerGates[2][base + 2] = 3
                    layerNotes[2][base + 10] = (bassR + 24 + leadOffsets[(bar * 2 + 1) % leadOffsets.size]).coerceIn(60, 84)
                    layerGates[2][base + 10] = 4
                }
                val snap = MidiPatternSnapshot(
                    activeInstrument = EngineEarMidiEngine.InstrumentPreset.DEEP_SUB_BASS,
                    activeDrumKit = EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO,
                    pageInstrumentsIn = pageLayerInst[0],
                    bpm = bpm,
                    arpMode = EngineEarMidiEngine.ArpMode.OFF,
                    cutoffLaneEnabled = false,
                    drumGridIn = drumGrid,
                    synthNotesIn = layerNotes[0],
                    stepCutoffNormIn = cutoffs,
                    synthLayerNotesIn = layerNotes,
                    pageLayerInstrumentsIn = pageLayerInst,
                    synthLayerVoicingIn = arrayOf(
                        EngineEarMidiEngine.SynthChordVoicing.MONO,
                        EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH,
                        EngineEarMidiEngine.SynthChordVoicing.MONO,
                    ),
                    synthLayerStepGatesIn = layerGates,
                    sidechainAmountIn = 0.14f,
                )
                val midName = "sentia_${mood}_motif.mid"
                val outFile = runCatching {
                    File(AndroidWorkspaceStorage(context).sharedRoot(), "Audio/Compositions").apply { mkdirs() }
                        .let { File(it, midName).apply { writeBytes(SenviaMidiCodec.encode(snap)) } }
                }.getOrNull()
                if (playNow) {
                    EngineEarMidiEngine.driveAmount = 0f
                    EngineEarMidiEngine.phaserAmount = 0f
                    EngineEarMidiEngine.flangerAmount = 0f
                    EngineEarMidiEngine.delayAmount = 0.04f
                    EngineEarMidiEngine.reverbAmount = 0.08f
                    EngineEarMidiEngine.ensureStarted(context)
                    EngineEarMidiEngine.applyPatternSnapshot(snap)
                    EngineEarMidiEngine.loadedPatternName = midName
                    EngineEarMidiEngine.startPlayback()
                }
                JSONObject()
                    .put("ok", true)
                    .put("epistemicLabel", "CREATIVE_SYNTHESIS")
                    .put("medium", "midi_motif")
                    .put("mood", mood)
                    .put("bpm", bpm)
                    .put("theme", theme)
                    .put("midiPath", outFile?.absolutePath.orEmpty())
                    .put("playing", playNow)
                    .put("summary", "[CREATIVE_SYNTHESIS • 4-Bar MIDI Motif '$midName' @ $bpm BPM ($mood)] theme='$theme' register-separated V1/V2/V3 + Studio Kit${if (playNow) " • PLAYING" else ""}")
            }
        }
    }
}
