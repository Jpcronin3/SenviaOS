package com.senvia.workspace.webui

import com.senvia.workspace.ui.SenviaSafeUi
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Environment
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.firewall.SenviaGuardEngine
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.charset.StandardCharsets
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import com.senvia.workspace.audio.EngineEarBridge
import com.senvia.workspace.glyphstream.GlyphConceptCategory
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamRegistry
import com.senvia.workspace.glyphstream.UnrecognizedModality
import com.senvia.workspace.glyphstream.UnrecognizedPhenomenonQuery
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.cad.CadSimHotSwapTarget
import com.senvia.workspace.cad.CompiledCadPhysicsAsset
import com.senvia.workspace.cad.ObjDesignElementKind
import com.senvia.workspace.cad.ObjRemodelOperation
import com.senvia.workspace.cad.SenviaCadPhysicsCompiler
import com.senvia.workspace.cad.SenviaGroveObjStudioBridge
import com.senvia.workspace.cad.SenviaObjDesignWorkshop
import com.senvia.workspace.cad.SenviaWavefrontObjIo
import com.senvia.workspace.cad.WavefrontObjMesh
import com.senvia.workspace.grove.GeneratedProposal
import com.senvia.workspace.grove.GroveCab01Gate
import com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables
import com.senvia.workspace.grove.GroveObjectType
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.GroveSnowfallIntensity
import com.senvia.workspace.grove.GroveTrackLoopCarSimulation
import com.senvia.workspace.grove.GroveWeatherMode
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.sims.SenviaFlightSimulatorEngine
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.sims.SimLodPreset
import com.senvia.workspace.sims.SimPredictorMode
import com.senvia.workspace.vision.AlpheuVisionBridge
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject


// Extracted from SentiaBrainConfig.kt to stay under 100 declarations per file.

object SentiaEngineeringToolPipeline {

    private val generatedAssets = ConcurrentHashMap<String, CompiledCadPhysicsAsset>()
    private val sharedTrackCarSim: GroveTrackLoopCarSimulation
        get() = SenviaSimulatorsStudioOverlay.sharedTrackCarEngine

    @Volatile var lastLoopReport: DesignRefineLoopReport? = null

    data class DesignIterationTrace(
        val iteration: Int,
        val assetId: String,
        val materialName: String,
        val scaleMeters: Float,
        val shellFill01: Float,
        val cab01Passed: Boolean,
        val cab01Summary: String,
        val keyMetricsSummary: String,
        val issuesDetected: List<String>,
        val refinementApplied: String,
    )

    data class DesignRefineLoopReport(
        val brief: String,
        val target: CadSimHotSwapTarget,
        val converged: Boolean,
        val totalIterations: Int,
        val finalAsset: CompiledCadPhysicsAsset,
        val finalTelemetryJson: JSONObject,
        val weatherSummary: String,
        val traces: List<DesignIterationTrace>,
        val reportFilePath: String,
        val lastSavedObjPath: String = "",
    ) {
        fun formatHumanSummary(): String = buildString {
            appendLine("=== SENTIA ENGINEERING DESIGN-TEST-REFINE REPORT ===")
            appendLine("Brief: $brief")
            appendLine("Target: ${target.label} (${target.roleSummary}) | Status: ${if (converged) "CONVERGED ✓" else "BEST ITERATION"} (${totalIterations} pass(es))")
            appendLine("Weather: $weatherSummary")
            appendLine("Final Asset: ${finalAsset.title} [${finalAsset.material.name}]")
            appendLine("  Mesh: ${finalAsset.mesh.vertexCount} verts / ${finalAsset.mesh.triangleCount} tris")
            appendLine(
                String.format(
                    Locale.US,
                    "  Mass=%.1f kg | V=%.4f m³ | I=(%.1f, %.1f, %.1f) kg·m² | L/D=%.1f | Buoy=%.2f× | Crush=%.0fm",
                    finalAsset.massKg, finalAsset.displacedVolumeM3,
                    finalAsset.ixx, finalAsset.iyy, finalAsset.izz,
                    finalAsset.maxLiftToDrag, finalAsset.netBuoyancyRatio, finalAsset.crushDepthM,
                ),
            )
            if (lastSavedObjPath.isNotBlank()) {
                appendLine("  OBJ File: $lastSavedObjPath")
            }
            appendLine()
            for (tr in traces) {
                appendLine("── Pass #${tr.iteration}: ${tr.materialName} (scale=${String.format(Locale.US, "%.2fm", tr.scaleMeters)}, fill=${(tr.shellFill01 * 100f).roundToInt()}%)")
                appendLine("   CAB-01: ${tr.cab01Summary}")
                appendLine("   Telemetry: ${tr.keyMetricsSummary}")
                if (tr.issuesDetected.isEmpty()) {
                    appendLine("   Audit: ALL ACCEPTANCE BOUNDS PASSED ✓")
                } else {
                    appendLine("   Issues: ${tr.issuesDetected.joinToString("; ")}")
                    appendLine("   Revision: ${tr.refinementApplied}")
                }
            }
            if (reportFilePath.isNotBlank()) {
                appendLine()
                append("Saved Artifact: $reportFilePath")
            }
        }

        fun toJson(): JSONObject = JSONObject().apply {
            put("brief", brief)
            put("target", target.name)
            put("converged", converged)
            put("totalIterations", totalIterations)
            put("weatherSummary", weatherSummary)
            put("finalAsset", finalAsset.toJson())
            put("finalTelemetry", finalTelemetryJson)
            put("reportFilePath", reportFilePath)
            val tArr = JSONArray()
            for (tr in traces) {
                tArr.put(
                    JSONObject()
                        .put("iteration", tr.iteration)
                        .put("assetId", tr.assetId)
                        .put("materialName", tr.materialName)
                        .put("scaleMeters", tr.scaleMeters.toDouble())
                        .put("shellFill01", tr.shellFill01.toDouble())
                        .put("cab01Passed", tr.cab01Passed)
                        .put("cab01Summary", tr.cab01Summary)
                        .put("keyMetricsSummary", tr.keyMetricsSummary)
                        .put("issues", JSONArray(tr.issuesDetected))
                        .put("refinementApplied", tr.refinementApplied),
                )
            }
            put("iterations", tArr)
        }
    }

    /**
     * Structured JSON tool-calling contract served on `GET http://127.0.0.1:8088/api/tools/schema`.
     */
    fun toolSchemaJson(): JSONObject = JSONObject().apply {
        put("contractVersion", "senvia.phase3.tools.v1")
        put("loopbackEndpoint", "http://127.0.0.1:${SenviaWebUiServer.DEFAULT_PORT}/api/tools/call")
        put("designLoopEndpoint", "http://127.0.0.1:${SenviaWebUiServer.DEFAULT_PORT}/api/tools/design-loop")
        put("cab01GateRequired", true)
        put(
            "tools",
            JSONArray().apply {
                put(
                    JSONObject()
                        .put("name", "cad_generate_parametric_mesh")
                        .put("description", "Generate a validated parametric 3D Wavefront .obj mesh, bind SI material from GroveEngineeringAndMaterialsTables, run CAB-01 7-D SI verification, and compile rigid-body physics.")
                        .put("parameters", JSONObject()
                            .put("title", "string")
                            .put("archetype", "wing_drone|delta_jet|track_chassis|mech_frame|rov_hull|lander_capsule|beam_truss|vessel_spire")
                            .put("material_id", "string (e.g. mat:6061, mat:7075, mat:ti64, mat:cfqi, mat:316l, mat:a36, mat:oak)")
                            .put("scale_meters", "number (0.2..40.0)")
                            .put("shell_fill_01", "number (0.06..1.0)")
                            .put("aspect_stretch_x", "number (0.5..3.0)")
                            .put("height_scale_y", "number (0.4..2.5)")
                            .put("depth_scale_z", "number (0.5..3.0)")
                            .put("taper_ratio", "number (0.0..0.8)")),
                )
                put(
                    JSONObject()
                        .put("name", "weather_set_synoptic_scenario")
                        .put("description", "Configure deterministic NOAA weather history->forecast replay or storm stress-test across Sanctuary Grove and Flight Simulator.")
                        .put("parameters", JSONObject()
                            .put("noaa_station", "string ICAO (e.g. KBLI, KSEA, KDEN, PAJN)")
                            .put("history_hours", "integer (1..12)")
                            .put("storm_profile", "noaa_replay|clear|rain_shower|storm_gale|light_snow|blizzard")
                            .put("wind_mps", "number optional")),
                )
                put(
                    JSONObject()
                        .put("name", "sim_spawn_scenario")
                        .put("description", "Hot-swap a compiled CAD physics asset into a simulator (SANCTUARY_GROVE, FLIGHT_SIM, DRIVING_SIM, MECH_WARRIOR, UNDERSEA_REEF, SPACE_SIM), apply initial conditions, and step physics.")
                        .put("parameters", JSONObject()
                            .put("sim_target", "SANCTUARY_GROVE|FLIGHT_SIM|DRIVING_SIM|MECH_WARRIOR|UNDERSEA_REEF|SPACE_SIM")
                            .put("asset_id", "string optional (defaults to latest compiled CAD asset)")
                            .put("initial_conditions", "object (altitude_m, airspeed_mps, depth_m, step_seconds)")),
                )
                put(
                    JSONObject()
                        .put("name", "sim_read_telemetry_snapshot")
                        .put("description", "Stream live forces, energy ledger error, structural stress, flight stability, hydrostatic margins, or ecological telemetry from active simulators.")
                        .put("parameters", JSONObject().put("sim_target", "ALL|SANCTUARY_GROVE|FLIGHT_SIM|DRIVING_SIM|MECH_WARRIOR|UNDERSEA_REEF|SPACE_SIM")),
                )
                put(
                    JSONObject()
                        .put("name", "cab01_validate_equation")
                        .put("description", "Run 7-D SI dimensional analysis & physical safety bounds check via GroveCab01Gate before executing any engineering calculation.")
                        .put("parameters", JSONObject()
                            .put("equation", "string (e.g. lift = 0.5 * rho * v^2 * s_wing * cl)")
                            .put("category", "aero|structural|hydrostatic|orbital|pid|thermal")
                            .put("params", "object of numeric SI values")),
                )
                put(
                    JSONObject()
                        .put("name", "engineering_design_refine_loop")
                        .put("description", "Run an autonomous iterative Design -> CAB-01 Verify -> Compile -> Simulate -> Telemetry Inspect -> Refine loop from a plain-English engineering brief.")
                        .put("parameters", JSONObject()
                            .put("brief", "string")
                            .put("max_iterations", "integer (1..4)")),
                )
                put(
                    JSONObject()
                        .put("name", "ascii_render_scene")
                        .put("description", "Render a compact 2D/3D/4D spatial ASCII scene or SENVIA_ASCII_EXPRESSION_V1 state (monochrome by default).")
                        .put("parameters", JSONObject()
                            .put("object", "cube|tesseract|teacup|torus|sphere|pyramid|wave|obj_mesh")
                            .put("projection", "perspective|orthographic")
                            .put("render", "ascii")
                            .put("rotation", "array [rx,ry,rz]")
                            .put("animation", "object {type:continuous|orbit|pulse|static, fps:1..24}")
                            .put("color", "boolean (default false monochrome)")
                            .put("state", "READY|THINKING|CURIOUS|CONFIRMED|WARNING|UNCERTAIN|IDLE|REFLECTION")),
                )
                put(
                    JSONObject()
                        .put("name", "object_inspect_adapt")
                        .put("description", "Inspect or adapt any SenviaOS/Sanctuary physical object's SI properties, thermodynamics (e.g. 'Is the Tea hot?'), texture, material, or scale.")
                        .put("parameters", JSONObject()
                            .put("query", "string (e.g. 'Is the tea hot?', 'tea', 'hearth', 'lantern', 'stele', 'pond', 'all')")
                            .put("action", "inspect|reheat|cool|adapt_material|adapt_scale")
                            .put("value", "string or number optional")),
                )
                put(
                    JSONObject()
                        .put("name", "quadrivium_grow_structure")
                        .put("description", "Run the deterministic Shunya-Eka-Phi-Pi Quadrivium growth kernel with SHA-256 integrity gate and output ASCII/Braille/OBJ or Glyphstream provenance.")
                        .put("parameters", JSONObject()
                            .put("depth", "integer (1..7, default 5)")
                            .put("angleDeg", "number (10..65, default 32)")
                            .put("phi", "number (0.400..0.800, default 0.618)")
                            .put("phaseDeg", "number (-20..20, default 0)")
                            .put("exportObj", "boolean optional")
                            .put("publishGlyphstream", "boolean optional")),
                )
                put(
                    JSONObject()
                        .put("name", "grove_pin_artifact")
                        .put("description", "Pin, unpin, clear, or list Grove artifact IDs so key scrolls and axioms stay pinned in the RAG recall window across follow-up turns.")
                        .put("parameters", JSONObject()
                            .put("action", "pin|unpin|clear|list")
                            .put("id", "string optional (e.g. 'axiom:nsb-18800', 'document:scroll-potos-heritage-covena-p2')")),
                )
                put(
                    JSONObject()
                        .put("name", "grove_lookup_artifact")
                        .put("description", "Retrieve a specific Grove scroll, axiom, or document on demand by exact ID or title/keyword query (optionally pinning it).")
                        .put("parameters", JSONObject()
                            .put("id_or_query", "string")
                            .put("limit", "integer (1..8, default 4)")
                            .put("pin_on_hit", "boolean optional")),
                )
                put(
                    JSONObject()
                        .put("name", "grove_list_artifacts")
                        .put("description", "Return a compact grouped title/ID directory index of the 200+ Grove artifacts filtered optionally by domain tag (PHYSICS_MATH, AUDIO_MIDI, HERITAGE_SCROLL, CLASSICAL_LEXICON, GROVE_ECOLOGY, ENGINEERING_CAD, SYSTEM_OS).")
                        .put("parameters", JSONObject()
                            .put("domain", "string optional")
                            .put("limit", "integer (6..80, default 36)")),
                )
                SentiaNavigableBackendAndCreativity.appendNewToolSchemas(this)
            },
        )
    }

    /**
     * Compact directive injected into Sentia's system prompt when an engineering/CAD/simulation or Grove RAG query is active.
     */
    fun toolCallingSystemPromptDirective(): String =
        "Engineering & Grove Knowledge Tool-Calling Contract (127.0.0.1:${SenviaWebUiServer.DEFAULT_PORT}/api/tools/call, CAB-01 7-D SI gated): " +
            "You may emit one or more <tool_call>{\"tool\":\"...\",\"arguments\":{...}}</tool_call> blocks using: " +
            "cad_generate_parametric_mesh(title,archetype,material_id,scale_meters,shell_fill_01,aspect_stretch_x), " +
            "weather_set_synoptic_scenario(noaa_station,history_hours,storm_profile), " +
            "sim_spawn_scenario(sim_target,asset_id,initial_conditions), " +
            "sim_read_telemetry_snapshot(sim_target), " +
            "user_state_set_override(state), " +
            "grove_pin_artifact(action,id), " +
            "grove_lookup_artifact(id_or_query,limit,pin_on_hit), " +
            "grove_list_artifacts(domain,limit), " +
            "cab01_validate_equation(equation,category,params), " +
            "engineering_design_refine_loop(brief,max_iterations), " +
            "ascii_render_scene(object,projection,render,rotation,animation,color,state), " +
            "object_inspect_adapt(query,action,value), " +
            "quadrivium_grow_structure(depth,angleDeg,phi,phaseDeg,exportObj,publishGlyphstream), " +
            "system_navigate_or_command(route,cmd), " +
            "epistemic_self_discover(include_arduino_ino), " +
            "library_query_predicate_timeline(query,domain), " +
            "cad_sketch_profile_to_3d(title,mode,preset_profile,material_id,scale_meters), " +
            "cad_audit_active_drawing(scale_meters), " +
            "creative_compose_expression(medium,theme,mood,tempo_bpm,play_now), " +
            "epistemic_propose_and_orient(board_id,domain,attested), " +
            "cab_generative_assembly_walkthrough(archetype,explode01,refine_mode), " +
            "circuit_design_and_callout(template_id,inject_fault), " +
            "masters_academy_guide(pillar_num), " +
            "composite_image_to_cab_cad_workflow(image_path_or_preset,layout_mode,material_id,envelope_mm,emboss_mm,explode01), " +
            "stylus_studio_compose_document(exercise_id,title,substrate), " +
            "integrated_core_verify_or_ingest(action,target_dir), " +
            "world_atlas_and_statespace_inspect(action,param). " +
            "Every equation/load/PID/burn must satisfy 7-D SI dimensional homogeneity (AXIOM_NSB_18800). " +
            "Label creative outputs CREATIVE_SYNTHESIS, never invent unverified hardware facts, and cross-reference OpenLibre OER with primary witnesses. " +
            com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.systemPromptDirective()

    fun shouldInjectEngineeringTools(promptText: String): Boolean {
        val p = promptText.lowercase(Locale.US)
        val triggers = listOf(
            "design", "cad", ".obj", "mesh", "drone", "airframe", "wing", "hull", "rov", "submarine",
            "chassis", "mech", "turret", "spacecraft", "lander", "beam", "stress", "yield", "inertia",
            "buoyancy", "stall", "lift", "drag", "noaa", "storm", "weather", "simulate", "simulator",
            "telemetry", "pid", "cab-01", "equation", "dimension", "orbital", "delta-v", "refine",
            "ascii", "tesseract", "cube", "wireframe", "tea", "hearth", "lantern", "inspect", "hot",
            "quadrivium", "shunya", "eka", "phi", "phyllotaxis", "branch",
            "grove", "artifact", "scroll", "axiom", "pin", "unpin", "directory", "index", "lookup",
            "recall", "user state", "at home", "squirrel", "fox", "wildlife",
            "who am i", "where am i", "what could i do", "robot", "arduino", "oled", "128x64",
            "sub-480", "timeline", "predicate", "talos", "aesop", "fable", "ethics", "psychology",
            "glass", "chemistry", "backyard", "ranger rick", "compose", "create", "sketch", "lathe",
            "abstain", "pinout", "cab", "assembly", "manufacture", "circuit", "schematic", "callout",
            "masters", "guard", "obd",
            "navigate", "open ",
        )
        return triggers.any { it in p }
    }

    /**
     * Master local-loopback tool dispatcher (`POST /api/tools/call` & in-process LLM `<tool_call>` runner).
     */
    fun executeToolCall(context: Context, toolName: String, args: JSONObject): JSONObject {
        val appCtx = context.applicationContext
        return when (toolName.trim().lowercase(Locale.US)) {
            "cad_generate_parametric_mesh" -> toolCadGenerateParametricMesh(appCtx, args)
            "weather_set_synoptic_scenario" -> toolWeatherSetSynopticScenario(appCtx, args)
            "sim_spawn_scenario" -> toolSimSpawnScenario(appCtx, args)
            "sim_read_telemetry_snapshot" -> toolSimReadTelemetrySnapshot(args)
            "user_state_set_override" -> toolUserStateSetOverride(args)
            "grove_pin_artifact" -> toolGrovePinArtifact(appCtx, args)
            "grove_lookup_artifact" -> toolGroveLookupArtifact(appCtx, args)
            "grove_list_artifacts" -> toolGroveListArtifacts(appCtx, args)
            "cab01_validate_equation" -> toolCab01ValidateEquation(args)
            "engineering_design_refine_loop" -> {
                val brief = args.optString("brief", "Design a high-L/D carbon fiber drone for Storm Gale flight testing")
                val iters = args.optInt("max_iterations", 3).coerceIn(1, 4)
                val rep = runDesignTestRefineLoop(appCtx, brief, iters)
                JSONObject().put("ok", true).put("report", rep.toJson()).put("summary", rep.formatHumanSummary())
            }
            "world_transition_corridor" -> {
                val rawC = SentiaBrainConfig.safeJsonString(args, "corridor", "FLIGHT_TO_SPACE")
                val cor = com.senvia.workspace.sims.SenviaWorldCorridor.fromIdOrName(rawC)
                    ?: return JSONObject().put("ok", false).put("error", "Unknown corridor '$rawC'")
                com.senvia.workspace.sims.SenviaWorldContinuityEngine.executeCorridorTransition(appCtx, cor)
            }
            "sim_package_scenario_bundle" -> {
                val act = SentiaBrainConfig.safeJsonString(args, "action", "export").lowercase(Locale.US)
                val argVal = SentiaBrainConfig.safeJsonString(args, "title_or_path", "sentia_world_snapshot")
                when (act) {
                    "list" -> com.senvia.workspace.sims.SenviaWorldContinuityEngine.buildWorldContinuityStatusJson(appCtx)
                    "import" -> {
                        val f = File(argVal)
                        com.senvia.workspace.sims.SenviaWorldContinuityEngine.importScenarioBundle(appCtx, f).fold(
                            onSuccess = { tab -> JSONObject().put("ok", true).put("restoredTab", tab).put("summary", "Restored ${f.name} -> $tab") },
                            onFailure = { e -> JSONObject().put("ok", false).put("error", e.message ?: "import failed") },
                        )
                    }
                    else -> {
                        val outF = com.senvia.workspace.sims.SenviaWorldContinuityEngine.exportScenarioBundle(appCtx, argVal)
                        JSONObject().put("ok", true).put("path", outF.absolutePath).put("name", outF.name).put("summary", "Exported ${outF.name} (${outF.length()} bytes)")
                    }
                }
            }
            "ascii_render_scene" -> {
                val scene = com.senvia.workspace.audio.AsciiSceneInstruction.fromJson(args)
                val frame = com.senvia.workspace.audio.SentiaAsciiSpatialRenderer.renderFrame(scene, timeSec = 0.6f, cols = 38, rows = 15)
                val formatted = com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.formatStructuredResponse(
                    state = scene.stateBadge,
                    naturalText = "Scene JSON: ${frame.compactJson}",
                    scene = scene,
                    timeSec = 0.6f,
                    cols = 38,
                    rows = 15,
                )
                JSONObject()
                    .put("ok", true)
                    .put("protocol", com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.PROTOCOL_ID)
                    .put("scene", scene.toJson())
                    .put("stats", frame.statsLine)
                    .put("ascii", frame.lines.joinToString("\n"))
                    .put("summary", formatted)
            }
            "object_inspect_adapt" -> {
                val q = SentiaBrainConfig.safeJsonString(args, "query", "tea")
                val act = SentiaBrainConfig.safeJsonString(args, "action", "inspect").lowercase(Locale.US)
                val valueStr = SentiaBrainConfig.safeJsonString(args, "value", "")
                val reg = com.senvia.workspace.grove.SenviaWorldObjectRegistry
                val target = reg.findObjectByQuery(q) ?: reg.getObject(reg.ID_SANCTUARY_TEA)!!
                when (act) {
                    "reheat" -> {
                        val t = valueStr.toDoubleOrNull() ?: 82.0
                        if (target.id == reg.ID_SANCTUARY_TEA) reg.reheatTea(t) else target.adaptTemperature(t)
                    }
                    "cool" -> {
                        val t = valueStr.toDoubleOrNull() ?: 24.0
                        if (target.id == reg.ID_SANCTUARY_TEA) reg.coolTea(t) else target.adaptTemperature(t)
                    }
                    "adapt_scale" -> {
                        val sc = valueStr.toFloatOrNull() ?: 1.25f
                        target.adaptScale(sc)
                    }
                    "adapt_material" -> {
                        val preset = reg.MATERIAL_PRESETS.firstOrNull {
                            it.id.equals(valueStr, ignoreCase = true) ||
                                it.label.lowercase(Locale.US).contains(valueStr.lowercase(Locale.US))
                        }
                        if (preset != null) target.adaptMaterial(preset)
                    }
                }
                val summary = if (act == "inspect") reg.answerPropertyQuery(q) else target.formatInspectionReport()
                reg.saveAdaptedStatesToDisk(appCtx)
                JSONObject()
                    .put("ok", true)
                    .put("object", target.toJson())
                    .put("summary", summary)
            }
            "quadrivium_grow_structure" -> {
                val spec = com.senvia.workspace.grove.QuadriviumSpec(
                    seed = args.optLong("seed", 16180339L),
                    maxDepth = args.optInt("depth", 5).coerceIn(1, 7),
                    scaleRatio = args.optDouble("phi", 0.61803398875),
                    angleRad = Math.toRadians(args.optDouble("angleDeg", 32.0)),
                    angularPhaseRad = Math.toRadians(args.optDouble("phaseDeg", 0.0)),
                    spatial3D = args.optBoolean("spatial3D", false),
                )
                val snap = com.senvia.workspace.grove.SenviaQuadriviumService.generate(spec)
                var objPath = ""
                if (args.optBoolean("exportObj", false) && snap.integrityPassed) {
                    val cadDir = File(com.senvia.workspace.android.AndroidWorkspaceStorage(appCtx).sharedRoot(), "CAD").apply { this.mkdirs() }
                    val out = File(cadDir, "quadrivium_d${spec.maxDepth}_${snap.integrity.sha256Digest.take(6)}.obj")
                    com.senvia.workspace.grove.SenviaQuadriviumService.exportSnapshotToWavefrontObj(snap, out)?.let { objPath = it.absolutePath }
                }
                if (args.optBoolean("publishGlyphstream", false)) {
                    com.senvia.workspace.grove.SenviaQuadriviumService.publishProvenanceToGlyphstream(snap, "SENTIA_TOOL")
                }
                val summary = com.senvia.workspace.grove.SenviaQuadriviumService.formatDeterministicSummary(
                    snap,
                    includeBraille = args.optBoolean("braille", false),
                )
                snap.toJson()
                    .put("ok", true)
                    .put("objPath", objPath)
                    .put("summary", summary)
            }
            "system_navigate_or_command" -> SentiaNavigableBackendAndCreativity.toolSystemNavigateOrCommand(appCtx, args)
            "epistemic_self_discover" -> SentiaNavigableBackendAndCreativity.toolEpistemicSelfDiscover(appCtx, args)
            "library_query_predicate_timeline" -> SentiaNavigableBackendAndCreativity.toolLibraryQueryPredicateTimeline(args)
            "cad_sketch_profile_to_3d" -> SentiaNavigableBackendAndCreativity.toolCadSketchProfileTo3d(appCtx, args)
            "cad_audit_active_drawing" -> SentiaNavigableBackendAndCreativity.toolCadAuditActiveDrawing(appCtx, args)
            "creative_compose_expression" -> SentiaNavigableBackendAndCreativity.toolCreativeComposeExpression(appCtx, args)
            "epistemic_propose_and_orient" -> SentiaNavigableBackendAndCreativity.toolEpistemicProposeAndOrient(args)
            "cab_generative_assembly_walkthrough" -> SentiaNavigableBackendAndCreativity.toolCabGenerativeAssemblyWalkthrough(appCtx, args)
            "circuit_design_and_callout" -> SentiaNavigableBackendAndCreativity.toolCircuitDesignAndCallout(args)
            "masters_academy_guide" -> SentiaNavigableBackendAndCreativity.toolMastersAcademyGuide(args)
            "composite_image_to_cab_cad_workflow" -> SentiaNavigableBackendAndCreativity.toolCompositeImageToCabCadWorkflow(appCtx, args)
            "stylus_studio_compose_document" -> SentiaNavigableBackendAndCreativity.toolStylusStudioComposeDocument(appCtx, args)
            "integrated_core_verify_or_ingest" -> SentiaNavigableBackendAndCreativity.toolIntegratedCoreVerifyOrIngest(appCtx, args)
            "world_atlas_and_statespace_inspect" -> SentiaNavigableBackendAndCreativity.toolWorldAtlasAndStateSpaceInspect(appCtx, args)
            "braille_and_advisement_bridge" -> SentiaNavigableBackendAndCreativity.toolBrailleAndAdvisementBridge(appCtx, args)
            "terminal_pty_and_ssh" -> SentiaNavigableBackendAndCreativity.toolTerminalPtyAndSsh(appCtx, args)
            "system_process_and_netstat_inspect" -> SentiaNavigableBackendAndCreativity.toolSystemProcessAndNetstatInspect(appCtx, args)
            "homescreen_and_tiles_control" -> SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(appCtx, args)
            "apps_discover_and_launch" -> SentiaNavigableBackendAndCreativity.toolAppsDiscoverAndLaunch(appCtx, args)
            "network_sql_and_whois_inspect" -> SentiaNavigableBackendAndCreativity.toolNetworkSqlAndWhoisInspect(appCtx, args)
            "vision_poller_and_inner_peace_control" -> SentiaNavigableBackendAndCreativity.toolVisionPollerAndInnerPeaceControl(appCtx, args)
            "inspect_ram_disk_and_rom_forge" -> SentiaNavigableBackendAndCreativity.toolInspectRamDiskAndRomForge(appCtx, args)
            else -> JSONObject()
                .put("ok", false)
                .put("error", "Unknown tool '$toolName'. Supported: cad_generate_parametric_mesh, weather_set_synoptic_scenario, sim_spawn_scenario, sim_read_telemetry_snapshot, cab01_validate_equation, engineering_design_refine_loop, world_transition_corridor, sim_package_scenario_bundle, ascii_render_scene, object_inspect_adapt, quadrivium_grow_structure, system_navigate_or_command, epistemic_self_discover, library_query_predicate_timeline, cad_sketch_profile_to_3d, cad_audit_active_drawing, creative_compose_expression, epistemic_propose_and_orient, cab_generative_assembly_walkthrough, circuit_design_and_callout, masters_academy_guide, composite_image_to_cab_cad_workflow, stylus_studio_compose_document, integrated_core_verify_or_ingest, world_atlas_and_statespace_inspect, braille_and_advisement_bridge, terminal_pty_and_ssh, system_process_and_netstat_inspect, homescreen_and_tiles_control, apps_discover_and_launch, network_sql_and_whois_inspect, vision_poller_and_inner_peace_control, inspect_ram_disk_and_rom_forge")
        }
    }

    // ── Tool 1: cad_generate_parametric_mesh(spec) ────────────────────────────────────────────────
    fun toolCadGenerateParametricMesh(context: Context, spec: JSONObject): JSONObject {
        val title = spec.optString("title", "Sentia_Parametric_Design").trim().ifBlank { "Sentia_Parametric_Design" }
        val archetype = spec.optString("archetype", "wing_drone").trim().lowercase(Locale.US)
        val matId = spec.optString("material_id", defaultMaterialForArchetype(archetype))
        val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(matId)
        val scaleM = spec.optDouble("scale_meters", defaultScaleForArchetype(archetype).toDouble()).toFloat().coerceIn(0.20f, 40.0f)
        val fill01 = spec.optDouble("shell_fill_01", defaultFillForArchetype(archetype).toDouble()).toFloat().coerceIn(0.05f, 1.0f)
        val stretchX = spec.optDouble("aspect_stretch_x", 1.0).toFloat().coerceIn(0.5f, 3.2f)
        val scaleY = spec.optDouble("height_scale_y", 1.0).toFloat().coerceIn(0.35f, 2.5f)
        val scaleZ = spec.optDouble("depth_scale_z", 1.0).toFloat().coerceIn(0.45f, 3.2f)
        val taper = spec.optDouble("taper_ratio", 0.25).toFloat().coerceIn(0.0f, 0.85f)
        val doSmooth = spec.optBoolean("smooth", true)

        // Pre-compile CAB-01 7-D SI density/mass dimensional gate: m = rho * vol
        val cabGate = GroveCab01Gate.validateEngineeringCalculation(
            equation = "m = rho * vol",
            category = "cad_mass_compilation",
            numericParams = mapOf("density_kg_m3" to mat.densityKgM3),
        )
        if (!cabGate.passed) {
            return JSONObject().put("ok", false).put("cab01", cabGate.summary).put("error", cabGate.failedReasons.joinToString("; "))
        }

        val mesh = buildParametricMeshForArchetype(title, archetype, stretchX, scaleY, scaleZ, taper, doSmooth)
        val compiled = SenviaCadPhysicsCompiler.compile(mesh, mat, scaleM, fill01)
        generatedAssets[compiled.assetId] = compiled
        SenviaGroveObjStudioBridge.lastCompiledAsset = compiled

        val savedPath = runCatching {
            val dir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/Compiled").apply { mkdirs() }
            val safe = compiled.assetId.replace(Regex("[^A-Za-z0-9_]+"), "_")
            val objFile = File(dir, "$safe.obj")
            objFile.writeText(SenviaWavefrontObjIo.exportToWavefrontObjString(compiled.mesh), StandardCharsets.UTF_8)
            File(dir, "$safe.physics.json").writeText(compiled.toJson().toString(2), StandardCharsets.UTF_8)
            objFile.absolutePath
        }.getOrDefault("")

        // Estimated 1G stall speed V_stall = sqrt(2 * W / (rho_air * S * CL_max))
        val clMax = (compiled.aeroPolars.maxOfOrNull { it.cl } ?: 1.25f).coerceIn(0.65f, 1.85f)
        val stallSpeedMps = sqrt(
            (2.0f * compiled.massKg * 9.80665f) /
                (1.225f * compiled.planformAreaM2.coerceAtLeast(0.15f) * clMax),
        )

        return JSONObject().apply {
            put("ok", true)
            put("tool", "cad_generate_parametric_mesh")
            put("asset_id", compiled.assetId)
            put("archetype", archetype)
            put("obj_path", savedPath)
            put("cab01_gate", cabGate.summary)
            put("estimated_stall_speed_mps", stallSpeedMps.toDouble())
            put("compiled_physics", compiled.toJson())
        }
    }

    private fun defaultMaterialForArchetype(arch: String): String = when (arch) {
        "wing_drone", "quad_drone", "delta_jet" -> "mat:cfqi"
        "rov_hull" -> "mat:316l"
        "mech_frame" -> "mat:ti64"
        "track_chassis" -> "mat:6061"
        "lander_capsule" -> "mat:7075"
        "beam_truss" -> "mat:a36"
        "grove_lantern" -> "mat:granite"
        "grove_bench", "grove_boat", "grove_table", "grove_bridge" -> "mat:oak"
        else -> "mat:oak"
    }

    private fun defaultScaleForArchetype(arch: String): Float = when (arch) {
        "wing_drone" -> 7.2f
        "quad_drone" -> 2.4f
        "delta_jet" -> 11.5f
        "track_chassis" -> 4.45f
        "mech_frame" -> 11.0f
        "rov_hull" -> 3.2f
        "lander_capsule" -> 5.2f
        "beam_truss" -> 6.0f
        "grove_bench" -> 1.65f
        "grove_lantern" -> 1.48f
        "grove_boat" -> 3.45f
        "grove_table" -> 1.15f
        "grove_bridge" -> 4.40f
        else -> 1.15f
    }

    private fun defaultFillForArchetype(arch: String): Float = when (arch) {
        "wing_drone", "quad_drone", "delta_jet" -> 0.11f
        "rov_hull" -> 0.14f
        "mech_frame" -> 0.24f
        "track_chassis" -> 0.18f
        "lander_capsule" -> 0.14f
        "grove_boat" -> 0.12f
        "grove_bench", "grove_table", "grove_bridge" -> 0.42f
        "grove_lantern" -> 0.48f
        else -> 0.32f
    }

    /** Multi-part 3D CAD mesh builder aligned to `+X = right/wingspan`, `+Y = up`, `+Z = forward nose`. */
    private class ParametricMeshScratchBuilder {
        private val verts = ArrayList<Float>(1024)
        private val tris = ArrayList<Int>(2048)

        fun addV(x: Float, y: Float, z: Float): Int {
            val idx = verts.size / 3
            verts.add(x); verts.add(y); verts.add(z)
            return idx
        }

        fun addTri(a: Int, b: Int, c: Int) {
            if (a != b && b != c && a != c) {
                tris.add(a); tris.add(b); tris.add(c)
            }
        }

        fun addQuad(a: Int, b: Int, c: Int, d: Int) {
            addTri(a, b, c); addTri(a, c, d)
        }

        fun addBox(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, topTaperX: Float = 1f, topTaperZ: Float = 1f) {
            val b0 = addV(cx - hx, cy - hy, cz - hz); val b1 = addV(cx + hx, cy - hy, cz - hz)
            val b2 = addV(cx + hx, cy - hy, cz + hz); val b3 = addV(cx - hx, cy - hy, cz + hz)
            val t0 = addV(cx - hx * topTaperX, cy + hy, cz - hz * topTaperZ)
            val t1 = addV(cx + hx * topTaperX, cy + hy, cz - hz * topTaperZ)
            val t2 = addV(cx + hx * topTaperX, cy + hy, cz + hz * topTaperZ)
            val t3 = addV(cx - hx * topTaperX, cy + hy, cz + hz * topTaperZ)
            addQuad(b0, b1, b2, b3); addQuad(t0, t3, t2, t1)
            addQuad(b0, t0, t1, b1); addQuad(b1, t1, t2, b2)
            addQuad(b2, t2, t3, b3); addQuad(b3, t3, t0, b0)
        }

        fun addSweptWingPair(rootX: Float, tipX: Float, rootZFront: Float, rootZBack: Float, tipZFront: Float, tipZBack: Float, yRoot: Float, yTip: Float, thick: Float) {
            for (s in intArrayOf(-1, 1)) {
                val rX = s * rootX
                val tX = s * tipX
                val rbF = addV(rX, yRoot - thick * 0.5f, rootZFront); val rbB = addV(rX, yRoot - thick * 0.5f, rootZBack)
                val tbF = addV(tX, yTip - thick * 0.3f, tipZFront); val tbB = addV(tX, yTip - thick * 0.3f, tipZBack)
                val rtF = addV(rX, yRoot + thick * 0.6f, rootZFront); val rtB = addV(rX, yRoot + thick * 0.6f, rootZBack)
                val ttF = addV(tX, yTip + thick * 0.35f, tipZFront); val ttB = addV(tX, yTip + thick * 0.35f, tipZBack)
                if (s > 0) {
                    addQuad(rtF, ttF, ttB, rtB); addQuad(rbF, rbB, tbB, tbF)
                    addQuad(rbF, tbF, ttF, rtF); addQuad(rbB, rtB, ttB, tbB)
                    addQuad(tbF, tbB, ttB, ttF)
                } else {
                    addQuad(rtF, rtB, ttB, ttF); addQuad(rbF, tbF, tbB, rbB)
                    addQuad(rbF, rtF, ttF, tbF); addQuad(rbB, tbB, ttB, rtB)
                    addQuad(tbF, ttF, ttB, tbB)
                }
            }
        }

        fun addFrustumZ(z0: Float, z1: Float, rx0: Float, ry0: Float, rx1: Float, ry1: Float, cy0: Float = 0f, cy1: Float = 0f, sides: Int = 10, cx: Float = 0f) {
            val r0 = IntArray(sides); val r1 = IntArray(sides)
            for (k in 0 until sides) {
                val th = (k.toFloat() / sides) * (2.0f * Math.PI.toFloat())
                r0[k] = addV(cx + cos(th) * rx0, cy0 + sin(th) * ry0, z0)
                r1[k] = addV(cx + cos(th) * rx1, cy1 + sin(th) * ry1, z1)
            }
            val c0 = addV(cx, cy0, z0); val c1 = addV(cx, cy1, z1)
            for (k in 0 until sides) {
                val kn = (k + 1) % sides
                addTri(c0, r0[kn], r0[k]); addTri(c1, r1[k], r1[kn])
                addQuad(r0[k], r0[kn], r1[kn], r1[k])
            }
        }

        fun addCylinderY(cx: Float, cz: Float, y0: Float, y1: Float, r0: Float, r1: Float = r0, sides: Int = 10) {
            val b = IntArray(sides); val t = IntArray(sides)
            for (k in 0 until sides) {
                val th = (k.toFloat() / sides) * (2.0f * Math.PI.toFloat())
                b[k] = addV(cx + cos(th) * r0, y0, cz + sin(th) * r0)
                t[k] = addV(cx + cos(th) * r1, y1, cz + sin(th) * r1)
            }
            val cb = addV(cx, y0, cz); val ct = addV(cx, y1, cz)
            for (k in 0 until sides) {
                val kn = (k + 1) % sides
                addTri(cb, b[kn], b[k]); addTri(ct, t[k], t[kn])
                addQuad(b[k], b[kn], t[kn], t[k])
            }
        }

        fun addCylinderX(cx0: Float, cx1: Float, cy: Float, cz: Float, rad: Float, sides: Int = 10) {
            val r0 = IntArray(sides); val r1 = IntArray(sides)
            for (k in 0 until sides) {
                val th = (k.toFloat() / sides) * (2.0f * Math.PI.toFloat())
                r0[k] = addV(cx0, cy + sin(th) * rad, cz + cos(th) * rad)
                r1[k] = addV(cx1, cy + sin(th) * rad, cz + cos(th) * rad)
            }
            val c0 = addV(cx0, cy, cz); val c1 = addV(cx1, cy, cz)
            for (k in 0 until sides) {
                val kn = (k + 1) % sides
                addTri(c0, r0[kn], r0[k]); addTri(c1, r1[k], r1[kn])
                addQuad(r0[k], r0[kn], r1[kn], r1[k])
            }
        }

        fun build(title: String): WavefrontObjMesh =
            SenviaWavefrontObjIo.buildMeshFromRaw(
                title = title,
                verts = FloatArray(verts.size) { verts[it] },
                tris = IntArray(tris.size) { tris[it] },
                normalize = true,
            )
    }

    private fun buildParametricMeshForArchetype(
        title: String,
        archetype: String,
        stretchX: Float,
        scaleY: Float,
        scaleZ: Float,
        taper: Float,
        doSmooth: Boolean,
    ): WavefrontObjMesh {
        val b = ParametricMeshScratchBuilder()
        when (archetype) {
            "wing_drone" -> {
                // Streamlined UAV fuselage pod (+Z nose), optical sensor dome, swept high-aspect wings + winglets, V-tail & pusher shroud
                b.addFrustumZ(-0.92f, -0.35f, 0.08f, 0.07f, 0.16f, 0.14f, 0.02f, 0.01f, 10)
                b.addFrustumZ(-0.35f, 0.50f, 0.16f, 0.14f, 0.18f, 0.15f, 0.01f, 0.0f, 12)
                b.addFrustumZ(0.50f, 0.96f, 0.18f, 0.15f, 0.03f, 0.03f, 0.0f, -0.02f, 12)
                // Electro-optical nose dome underneath
                b.addCylinderY(0f, 0.60f, -0.19f, -0.08f, 0.08f, 0.09f, 8)
                // High-aspect swept tapered wings + upturned winglets
                val span = 1.62f * stretchX.coerceIn(0.8f, 2.4f)
                b.addSweptWingPair(0.14f, span, 0.24f, -0.22f, -0.14f, -0.38f, 0.05f, 0.14f, 0.065f)
                b.addBox(span, 0.24f, -0.26f, 0.022f, 0.14f, 0.11f, 0.7f, 0.6f)
                b.addBox(-span, 0.24f, -0.26f, 0.022f, 0.14f, 0.11f, 0.7f, 0.6f)
                // Twin V-tail stabilizers & pusher prop nacelle
                b.addSweptWingPair(0.05f, 0.44f, -0.68f, -0.92f, -0.80f, -1.00f, 0.06f, 0.36f, 0.036f)
                b.addCylinderX(-0.22f, 0.22f, 0.03f, -0.94f, 0.025f, 6)
                b.addFrustumZ(-0.98f, -0.88f, 0.05f, 0.05f, 0.065f, 0.065f, 0.02f, 0.02f, 8)
            }
            "quad_drone" -> {
                // Faceted carbon central body + 4 X-arms + motor pods + rotor rings + landing skids + gimbal dome
                b.addBox(0f, 0.04f, 0f, 0.26f, 0.09f, 0.34f, 0.85f, 0.82f)
                b.addCylinderY(0f, 0.18f, -0.14f, -0.02f, 0.09f, 0.08f, 10)
                val armCoords = listOf(-0.62f to 0.56f, 0.62f to 0.56f, -0.62f to -0.56f, 0.62f to -0.56f)
                for ((ax, az) in armCoords) {
                    b.addBox(ax * 0.5f, 0.05f, az * 0.5f, abs(ax) * 0.52f, 0.028f, 0.032f)
                    b.addCylinderY(ax, az, 0.02f, 0.14f, 0.065f, 0.065f, 10)
                    b.addCylinderY(ax, az, 0.14f, 0.16f, 0.28f, 0.28f, 12)
                }
                for (sx in floatArrayOf(-0.26f, 0.26f)) {
                    b.addBox(sx, -0.22f, 0f, 0.024f, 0.024f, 0.44f)
                    b.addBox(sx * 0.82f, -0.11f, 0.18f, 0.02f, 0.12f, 0.02f)
                    b.addBox(sx * 0.82f, -0.11f, -0.18f, 0.02f, 0.12f, 0.02f)
                }
            }
            "delta_jet" -> {
                b.addFrustumZ(-1.05f, 0.20f, 0.16f, 0.11f, 0.24f, 0.15f, 0f, 0f, 10)
                b.addFrustumZ(0.20f, 1.15f, 0.24f, 0.15f, 0.02f, 0.02f, 0f, -0.02f, 10)
                b.addFrustumZ(0.05f, 0.62f, 0.12f, 0.09f, 0.08f, 0.06f, 0.15f, 0.10f, 8)
                b.addSweptWingPair(0.18f, 1.05f * stretchX.coerceIn(0.8f, 2.0f), 0.38f, -0.82f, -0.45f, -0.92f, 0.0f, -0.03f, 0.05f)
                b.addSweptWingPair(0.12f, 0.34f, -0.60f, -1.00f, -0.82f, -1.06f, 0.06f, 0.40f, 0.032f)
                b.addFrustumZ(-1.12f, -0.92f, 0.075f, 0.075f, 0.085f, 0.085f, 0.0f, 0.0f, 8, cx = -0.10f)
                b.addFrustumZ(-1.12f, -0.92f, 0.075f, 0.075f, 0.085f, 0.085f, 0.0f, 0.0f, 8, cx = 0.10f)
            }
            "rov_hull" -> {
                b.addFrustumZ(-0.62f, 0.62f, 0.36f, 0.34f, 0.36f, 0.34f, -0.06f, -0.06f, 12)
                b.addFrustumZ(0.62f, 0.80f, 0.36f, 0.34f, 0.14f, 0.14f, -0.06f, -0.06f, 12)
                for (sx in floatArrayOf(-0.46f, 0.46f)) {
                    b.addBox(sx, 0.30f, 0f, 0.18f, 0.14f, 0.68f, 0.85f, 0.90f)
                    b.addBox(sx, -0.18f, 0.72f, 0.05f, 0.05f, 0.30f)
                    b.addCylinderY(sx * 1.15f, -0.58f, -0.18f, 0.08f, 0.14f, 0.14f, 10)
                }
                b.addBox(0f, 0.42f, -0.10f, 0.48f, 0.05f, 0.50f)
            }
            "mech_frame" -> {
                // Armored torso, shoulder pods, twin cannon arms, pelvis & reverse-joint legs
                b.addBox(0f, 0.46f, 0.08f, 0.38f, 0.30f, 0.34f, 0.88f, 0.82f)
                b.addBox(0f, 0.56f, 0.38f, 0.20f, 0.14f, 0.16f, 0.72f, 0.72f)
                for (sx in floatArrayOf(-0.50f, 0.50f)) {
                    b.addBox(sx, 0.78f, 0.0f, 0.16f, 0.14f, 0.24f)
                    b.addBox(sx * 1.08f, 0.34f, 0.24f, 0.10f, 0.10f, 0.46f)
                    b.addCylinderY(sx * 0.58f, -0.02f, -0.78f, 0.18f, 0.11f, 0.14f, 8)
                    b.addBox(sx * 0.58f, -0.84f, 0.12f, 0.16f, 0.08f, 0.28f)
                }
                b.addBox(0f, 0.14f, 0f, 0.26f, 0.10f, 0.22f)
            }
            "track_chassis" -> {
                // Multi-part aerodynamic GT sports car: low-CG floorpan, sculpted nose/hood, side skirts,
                // greenhouse cabin, rear diffuser, GT rear wing, axles & 4 independent cylindrical wheels/tires!
                b.addBox(0f, -0.02f, 0f, 0.56f, 0.12f, 1.06f, 0.96f, 0.96f) // Lower monocoque floorpan
                b.addBox(0f, 0.08f, 0.48f, 0.52f, 0.09f, 0.44f, 0.86f, 0.72f) // Sloped front hood & splitter
                b.addBox(0f, 0.10f, -0.60f, 0.54f, 0.10f, 0.38f, 0.90f, 0.85f) // Rear deck & diffuser tail
                b.addBox(0f, 0.27f, -0.08f, 0.41f, 0.16f, 0.46f, 0.74f, 0.62f) // Cabin greenhouse
                b.addBox(0f, 0.39f, -0.94f, 0.56f, 0.026f, 0.13f) // GT rear wing airfoil
                b.addBox(-0.32f, 0.28f, -0.92f, 0.024f, 0.11f, 0.06f) // Wing pylon L
                b.addBox(0.32f, 0.28f, -0.92f, 0.024f, 0.11f, 0.06f) // Wing pylon R
                b.addCylinderX(-0.56f, 0.56f, -0.08f, 0.64f, 0.045f, 8) // Front axle
                b.addCylinderX(-0.56f, 0.56f, -0.08f, -0.64f, 0.045f, 8) // Rear axle
                for (sx in floatArrayOf(-0.60f, 0.60f)) {
                    for (sz in floatArrayOf(-0.64f, 0.64f)) {
                        b.addCylinderX(sx - 0.10f, sx + 0.10f, -0.08f, sz, 0.22f, 14)
                    }
                }
            }
            "grove_bench" -> {
                // Real-world cedar Sanctuary garden bench (slatted seat, reclined backrest, armrests & 4 legs)
                b.addBox(0f, 0.02f, 0.04f, 0.90f, 0.045f, 0.28f) // Seat slab
                b.addBox(0f, 0.28f, -0.24f, 0.90f, 0.20f, 0.04f) // Backrest
                for (sx in floatArrayOf(-0.82f, 0.82f)) {
                    b.addBox(sx, -0.18f, 0.22f, 0.055f, 0.22f, 0.055f) // Front leg
                    b.addBox(sx, 0.02f, -0.22f, 0.055f, 0.42f, 0.055f) // Rear leg + back post
                    b.addBox(sx, 0.18f, 0.02f, 0.06f, 0.04f, 0.28f) // Armrest
                }
                b.addBox(0f, -0.22f, 0f, 0.80f, 0.035f, 0.04f) // Lower stretcher beam
            }
            "grove_lantern" -> {
                // Traditional carved stone Tōrō garden lantern (base plinth, shaft, fire-box pillars, curved roof & finial)
                b.addCylinderY(0f, 0f, -0.78f, -0.60f, 0.44f, 0.36f, 6) // Hex base
                b.addCylinderY(0f, 0f, -0.60f, 0.02f, 0.16f, 0.13f, 8) // Pedestal shaft
                b.addCylinderY(0f, 0f, 0.02f, 0.14f, 0.36f, 0.40f, 6) // Hearth platform
                for (k in 0 until 4) {
                    val a = (k * 0.5f + 0.25f) * Math.PI.toFloat()
                    b.addBox(cos(a) * 0.22f, 0.30f, sin(a) * 0.22f, 0.04f, 0.16f, 0.04f) // Fire-box corner pillars
                }
                b.addCylinderY(0f, 0f, 0.46f, 0.68f, 0.52f, 0.14f, 6) // Curved pagoda roof
                b.addCylinderY(0f, 0f, 0.68f, 0.84f, 0.10f, 0.02f, 8) // Lotus jewel finial
            }
            "grove_boat" -> {
                // Wooden Sanctuary cedar skiff / rowboat (tapered bow & stern hull, gunwales & 3 seated thwarts)
                b.addFrustumZ(-0.95f, -0.45f, 0.28f, 0.14f, 0.46f, 0.20f, -0.05f, -0.08f, 8)
                b.addFrustumZ(-0.45f, 0.45f, 0.46f, 0.20f, 0.46f, 0.20f, -0.08f, -0.08f, 8)
                b.addFrustumZ(0.45f, 1.02f, 0.46f, 0.20f, 0.04f, 0.14f, -0.08f, 0.02f, 8)
                for (tz in floatArrayOf(-0.42f, 0.0f, 0.42f)) {
                    b.addBox(0f, 0.06f, tz, 0.40f, 0.025f, 0.11f) // Rowing benches
                }
            }
            "grove_table" -> {
                // Low Hinoki tea & garden table
                b.addBox(0f, 0.18f, 0f, 0.72f, 0.045f, 0.46f)
                for (sx in floatArrayOf(-0.60f, 0.60f)) {
                    for (sz in floatArrayOf(-0.34f, 0.34f)) {
                        b.addBox(sx, -0.06f, sz, 0.05f, 0.22f, 0.05f)
                    }
                }
            }
            "grove_bridge" -> {
                // Arched cedar Sanctuary footbridge with handrail stanchions
                for (seg in -3..3) {
                    val zc = seg * 0.28f
                    val archY = (0.24f - (seg * seg) * 0.024f)
                    b.addBox(0f, archY, zc, 0.44f, 0.045f, 0.15f)
                    for (sx in floatArrayOf(-0.42f, 0.42f)) {
                        b.addBox(sx, archY + 0.18f, zc, 0.032f, 0.16f, 0.032f)
                        b.addBox(sx, archY + 0.34f, zc, 0.038f, 0.035f, 0.16f)
                    }
                }
            }
            "lander_capsule" -> {
                b.addCylinderY(0f, 0f, -0.16f, 0.24f, 0.58f, 0.58f, 8)
                b.addCylinderY(0f, 0f, 0.24f, 0.86f, 0.48f, 0.22f, 10)
                b.addCylinderY(0f, 0f, -0.48f, -0.16f, 0.24f, 0.14f, 10)
                for (k in 0 until 4) {
                    val a = (k * 0.5f + 0.25f) * Math.PI.toFloat()
                    val lx = cos(a) * 0.72f
                    val lz = sin(a) * 0.72f
                    b.addBox(lx * 0.72f, -0.34f, lz * 0.72f, 0.045f, 0.24f, 0.045f)
                    b.addCylinderY(lx, lz, -0.60f, -0.54f, 0.16f, 0.16f, 8)
                }
            }
            "beam_truss" -> {
                val len = 1.25f * stretchX.coerceIn(0.8f, 2.2f)
                b.addBox(0f, 0.18f, 0f, len, 0.05f, 0.16f)
                b.addBox(0f, -0.18f, 0f, len, 0.05f, 0.16f)
                for (k in -3..3) {
                    b.addBox(k * len * 0.28f, 0f, 0f, 0.04f, 0.18f, 0.08f)
                }
            }
            else -> {
                b.addCylinderY(0f, 0f, -0.65f, 0.22f, 0.46f, 0.34f, 12)
                b.addCylinderY(0f, 0f, 0.22f, 0.85f, 0.32f, 0.08f, 12)
                b.addBox(0f, -0.70f, 0f, 0.56f, 0.07f, 0.56f)
            }
        }
        var mesh = b.build(title)

        // Apply parametric axis scaling & taper remodeling
        val allVerts = (0 until mesh.vertexCount).toSet()
        if (abs(stretchX - 1f) > 0.02f || abs(scaleY - 1f) > 0.02f || abs(scaleZ - 1f) > 0.02f) {
            mesh = SenviaWavefrontObjIo.scaleSelectedVerticesAxes(mesh, allVerts, stretchX, scaleY, scaleZ)
        }
        if (taper > 0.05f) {
            mesh = SenviaObjDesignWorkshop.applyRemodelOperation(mesh, ObjRemodelOperation.TAPER_APEX, taper * 0.35f)
        }
        if (doSmooth) {
            mesh = SenviaObjDesignWorkshop.applyRemodelOperation(mesh, ObjRemodelOperation.LAPLACIAN_SMOOTH, 0.14f)
        }
        return SenviaWavefrontObjIo.centerAndGroundToBuildPlate(mesh)
    }

    // ── Tool 2: weather_set_synoptic_scenario(noaa_station, history_hours, storm_profile) ─────────
    fun toolWeatherSetSynopticScenario(context: Context, spec: JSONObject): JSONObject {
        val station = spec.optString("noaa_station", "KBLI").trim().uppercase(Locale.US).ifBlank { "KBLI" }
        val historyHours = spec.optInt("history_hours", 6).coerceIn(1, 12)
        val profile = spec.optString("storm_profile", "noaa_replay").trim().lowercase(Locale.US)
        val windMps = spec.optDouble("wind_mps", if (profile.contains("gale") || profile.contains("blizzard")) 22.0 else 6.5).toFloat().coerceIn(0f, 55f)

        // CAB-01 7-D SI dynamic pressure validation: q_dyn = 0.5 * rho * v^2
        val cabWeather = GroveCab01Gate.validateEngineeringCalculation(
            equation = "q_dyn = 0.5 * rho * v^2",
            category = "synoptic_wind_load",
            numericParams = mapOf("density_kg_m3" to 1.225f),
        )
        if (!cabWeather.passed) {
            return JSONObject().put("ok", false).put("cab01", cabWeather.summary)
        }

        val groveSim = GroveSimulationHub.simulation
        val flightEng = SenviaSimulatorsStudioOverlay.sharedFlightEngine

        when {
            profile.contains("blizzard") -> {
                groveSim.skyClouds.weatherMode = GroveWeatherMode.TEMPEST_GALE
                groveSim.skyClouds.snowfallIntensity = GroveSnowfallIntensity.BLIZZARD_STORM
                groveSim.skyClouds.seedSnowAccumulationForPreset(GroveSnowfallIntensity.BLIZZARD_STORM)
                flightEng.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.BLIZZARD_STORM
            }
            profile.contains("snow") -> {
                groveSim.skyClouds.weatherMode = GroveWeatherMode.RAIN_SHOWER
                groveSim.skyClouds.snowfallIntensity = GroveSnowfallIntensity.MODERATE_SNOW
                groveSim.skyClouds.seedSnowAccumulationForPreset(GroveSnowfallIntensity.MODERATE_SNOW)
                flightEng.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.LIGHT_SNOW
            }
            profile.contains("gale") || profile.contains("storm") -> {
                groveSim.skyClouds.weatherMode = GroveWeatherMode.TEMPEST_GALE
                groveSim.skyClouds.snowfallIntensity = GroveSnowfallIntensity.NONE
                flightEng.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.STORM_GALE_LIGHTNING
            }
            profile.contains("rain") || profile.contains("squall") -> {
                groveSim.skyClouds.weatherMode = GroveWeatherMode.RAIN_SHOWER
                groveSim.skyClouds.snowfallIntensity = GroveSnowfallIntensity.NONE
                flightEng.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.RAIN_SHOWER
            }
            profile.contains("clear") -> {
                groveSim.skyClouds.weatherMode = GroveWeatherMode.CLEAR_DAWN_DEW
                groveSim.skyClouds.snowfallIntensity = GroveSnowfallIntensity.NONE
                flightEng.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.CLEAR_SKIES
            }
            else -> {
                groveSim.skyClouds.weatherMode = GroveWeatherMode.AUTO_HYDROLOGICAL
                SenviaNoaaBiomeAndWorldManager.buildOfflineSynopticTimeline(SenviaNoaaBiomeAndWorldManager.activeBiome)
                if (!SenviaNoaaBiomeAndWorldManager.noaaTimelinePlaybackActive) {
                    SenviaNoaaBiomeAndWorldManager.toggleNoaaTimelinePlayback()
                }
                flightEng.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.NOAA_SYNC
            }
        }

        // Kick off non-blocking live NOAA history->forecast refresh if network permits
        runCatching { SenviaNoaaBiomeAndWorldManager.syncLiveNoaaWeatherAsync(context, groveSim, SenviaNoaaBiomeAndWorldManager.activeBiome, null) }
        val snap = SenviaNoaaBiomeAndWorldManager.currentSynopticSnapshot()
        val dynPressurePa = 0.5f * 1.225f * windMps * windMps

        return JSONObject().apply {
            put("ok", true)
            put("tool", "weather_set_synoptic_scenario")
            put("noaa_station", station)
            put("history_hours", historyHours)
            put("storm_profile", profile)
            put("grove_weather_mode", groveSim.skyClouds.weatherMode.name)
            put("flight_weather_preset", flightEng.weatherPreset.name)
            put("synoptic_label", snap.label)
            put("wind_mps", windMps.toDouble())
            put("dynamic_wind_pressure_pa", dynPressurePa.toDouble())
            put("cab01_gate", cabWeather.summary)
        }
    }

    // ── Tool 3: sim_spawn_scenario(sim_target, asset_bundle, initial_conditions) ──────────────────
    fun toolSimSpawnScenario(context: Context, spec: JSONObject): JSONObject {
        val target = parseHotSwapTarget(spec.optString("sim_target", "FLIGHT_SIM"))
        val assetId = spec.optString("asset_id", "").trim()
        val assetBundle = spec.optJSONObject("asset_bundle")
        val initCond = spec.optJSONObject("initial_conditions") ?: JSONObject()

        val asset: CompiledCadPhysicsAsset = when {
            assetId.isNotEmpty() && generatedAssets.containsKey(assetId) -> generatedAssets[assetId]!!
            assetBundle != null -> {
                val gen = toolCadGenerateParametricMesh(context, assetBundle)
                val gid = gen.optString("asset_id", "")
                generatedAssets[gid] ?: SenviaGroveObjStudioBridge.lastCompiledAsset
            }
            else -> SenviaGroveObjStudioBridge.lastCompiledAsset
        } ?: run {
            val fallbackGen = toolCadGenerateParametricMesh(context, JSONObject().put("archetype", defaultArchetypeForTarget(target)))
            generatedAssets[fallbackGen.optString("asset_id", "")]!!
        }

        val savedMeta = SenviaGroveObjStudioBridge.deployCompiledAssetToSim(context, target, asset)
        val stepSeconds = initCond.optDouble("step_seconds", 1.2).toFloat().coerceIn(0.2f, 5.0f)
        val stepCount = (stepSeconds / 0.033f).roundToInt().coerceIn(6, 150)

        when (target) {
            CadSimHotSwapTarget.SANCTUARY_GROVE -> {
                val sim = GroveSimulationHub.simulation
                for (i in 0 until min(stepCount, 24)) sim.stepSimulation()
            }
            CadSimHotSwapTarget.FLIGHT_SIM -> {
                val eng = SenviaSimulatorsStudioOverlay.sharedFlightEngine
                for (i in 0 until min(stepCount, 45)) {
                    eng.stepFrame(SimLodPreset.LOD_MEDIUM, SimPredictorMode.BALANCED_ADAPTIVE)
                }
            }
            CadSimHotSwapTarget.DRIVING_SIM -> {
                val carSim = sharedTrackCarSim
                carSim.playerCar.throttle01 = initCond.optDouble("throttle01", 0.78).toFloat().coerceIn(0f, 1f)
                for (i in 0 until min(stepCount, 45)) carSim.step(0.033f)
            }
            CadSimHotSwapTarget.MECH_WARRIOR -> {
                val mech = SenviaSimulatorsStudioOverlay.sharedMechEngine
                for (i in 0 until min(stepCount, 40)) mech.stepSimulation(0.033f)
            }
            CadSimHotSwapTarget.UNDERSEA_REEF -> {
                val sub = SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine
                for (i in 0 until min(stepCount, 40)) sub.stepUnderwaterPhysics(0.033f)
            }
            CadSimHotSwapTarget.SPACE_SIM -> {
                val sp = SenviaSimulatorsStudioOverlay.sharedSpaceEngine
                for (i in 0 until min(stepCount, 40)) sp.stepOrbitalPhysics(0.033f)
            }
        }

        val telemetry = toolSimReadTelemetrySnapshot(JSONObject().put("sim_target", target.name))
        return JSONObject().apply {
            put("ok", true)
            put("tool", "sim_spawn_scenario")
            put("sim_target", target.name)
            put("asset_id", asset.assetId)
            put("asset_title", asset.title)
            put("material", asset.material.name)
            put("mass_kg", asset.massKg.toDouble())
            put("saved_physics_json", savedMeta?.absolutePath ?: "")
            put("steps_executed", stepCount)
            put("telemetry", telemetry)
        }
    }

    // ── Tool 4: sim_read_telemetry_snapshot(sim_target) ───────────────────────────────────────────
    fun toolSimReadTelemetrySnapshot(spec: JSONObject = JSONObject()): JSONObject {
        val req = spec.optString("sim_target", "ALL").trim().uppercase(Locale.US)
        val out = JSONObject().put("ok", true).put("tool", "sim_read_telemetry_snapshot").put("timestampMs", System.currentTimeMillis())

        fun include(name: String): Boolean = req == "ALL" || req == name

        if (include("SANCTUARY_GROVE")) {
            val sim = GroveSimulationHub.simulation
            val led = sim.fieldRegistry.energyLedger
            val cad = SenviaGroveObjStudioBridge.activeAssetFor(CadSimHotSwapTarget.SANCTUARY_GROVE)
            val biome = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome
            val activeAnimals = sim.animalGraphs.filter {
                com.senvia.workspace.grove.GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, biome)
            }
            val speciesCounts = JSONObject()
            val foxesArr = JSONArray()
            val squirrelsArr = JSONArray()
            val interactionsArr = JSONArray()
            val liveFoxes = activeAnimals.filter {
                val s = it.species.speciesId
                s.contains("vulpes") || s.contains("lycalopex")
            }
            for (ag in activeAnimals) {
                val cName = ag.species.commonName
                speciesCounts.put(cName, speciesCounts.optInt(cName, 0) + 1)
                val spLow = ag.species.speciesId
                val st = sim.wildlifePostures.stateFor(ag.animalId)
                if (spLow.contains("vulpes") || spLow.contains("lycalopex")) {
                    foxesArr.put(
                        JSONObject()
                            .put("id", ag.animalId)
                            .put("name", ag.displayName)
                            .put("x", (ag.rootX * 100f).roundToInt() / 100.0)
                            .put("z", (ag.rootZ * 100f).roundToInt() / 100.0)
                            .put("behavior", ag.activeBehavior.name)
                            .put("taskStage", ag.activeTaskStage)
                            .put("posture", st.mode.name),
                    )
                } else if (spLow.contains("tamiasciurus")) {
                    var minFoxD = 99.0
                    for (fx in liveFoxes) {
                        val dF = kotlin.math.hypot((fx.rootX - ag.rootX).toDouble(), (fx.rootZ - ag.rootZ).toDouble())
                        if (dF < minFoxD) minFoxD = dF
                    }
                    squirrelsArr.put(
                        JSONObject()
                            .put("id", ag.animalId)
                            .put("name", ag.displayName)
                            .put("x", (ag.rootX * 100f).roundToInt() / 100.0)
                            .put("z", (ag.rootZ * 100f).roundToInt() / 100.0)
                            .put("altitudeM", (ag.airborneAltitudeM * 100f).roundToInt() / 100.0)
                            .put("onTree", ag.airborneAltitudeM > 0.35f || ag.activeTaskStage == "SQUIRREL_CLIMB_TREE")
                            .put("chattering", ag.activeTaskStage == "SQUIRREL_FOX_CHATTER" || ag.activeTaskStage == "SQUIRREL_CLIMB_TREE")
                            .put("nearestFoxDistM", if (minFoxD < 90.0) (minFoxD * 100.0).roundToInt() / 100.0 else -1.0)
                            .put("taskStage", ag.activeTaskStage),
                    )
                }
                if (st.interactionActiveSec > 0.1f && st.interactionPartnerName.isNotBlank() && interactionsArr.length() < 8) {
                    interactionsArr.put("${ag.displayName} ${st.interactionVerb} ${st.interactionPartnerName}")
                }
            }
            out.put(
                "SANCTUARY_GROVE",
                JSONObject()
                    .put("biome", biome.title)
                    .put("treeCount", sim.treeEntities.size)
                    .put("activeAnimalCount", activeAnimals.size)
                    .put("wildlifeCountsBySpecies", speciesCounts)
                    .put("foxes", foxesArr)
                    .put("squirrels", squirrelsArr)
                    .put("activeWildlifeInteractions", interactionsArr)
                    .put("stewardHasBrassLantern", com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.hasBrassLantern)
                    .put("weatherMode", sim.skyClouds.weatherMode.name)
                    .put("cloudCoverage01", sim.skyClouds.cloudCoverageFraction.toDouble())
                    .put("rainfallMmHr", sim.skyClouds.rainfallRateMmPerHr.toDouble())
                    .put("snowDepthM", sim.skyClouds.snowAccumulationMeters.toDouble())
                    .put("energyErrorJ", led.energyErrorJ)
                    .put("energyIntegrityFlagged", led.integrityFlagged)
                    .put("placedObjProps", SenviaGroveObjStudioBridge.interactiveProps.size)
                    .put("activeCadAsset", cad?.title ?: "Default"),
            )
        }
        if (include("FLIGHT_SIM")) {
            val fl = SenviaSimulatorsStudioOverlay.sharedFlightEngine
            val cad = SenviaGroveObjStudioBridge.activeAssetFor(CadSimHotSwapTarget.FLIGHT_SIM)
            val clMax = (cad?.aeroPolars?.maxOfOrNull { it.cl } ?: 1.35f).coerceIn(0.65f, 1.85f)
            val estStallMps = if (cad != null) {
                sqrt((2.0f * cad.massKg * 9.80665f) / (1.225f * cad.planformAreaM2.coerceAtLeast(0.5f) * clMax))
            } else 34.0f
            out.put(
                "FLIGHT_SIM",
                JSONObject()
                    .put("altitudeM", fl.posY.toDouble())
                    .put("airspeedMps", fl.airspeedMps.toDouble())
                    .put("aoaDeg", (fl.angleOfAttackRad * 57.29578f).toDouble())
                    .put("gLoadFactor", fl.gLoadFactor.toDouble())
                    .put("stallWarningActive", fl.stallWarningActive)
                    .put("estimatedStallSpeedMps", estStallMps.toDouble())
                    .put("weatherPreset", fl.weatherPreset.name)
                    .put("precipIntensity01", fl.flightPrecipIntensity01.toDouble())
                    .put("snowAccum01", fl.flightSnowAccum01.toDouble())
                    .put("activeCadAsset", cad?.title ?: "Default Jet")
                    .put("cadMassKg", cad?.massKg?.toDouble() ?: 9400.0)
                    .put("cadMaxLD", cad?.maxLiftToDrag?.toDouble() ?: 11.2),
            )
        }
        if (include("DRIVING_SIM")) {
            val car = sharedTrackCarSim.playerCar
            val cad = SenviaGroveObjStudioBridge.activeAssetFor(CadSimHotSwapTarget.DRIVING_SIM)
            out.put(
                "DRIVING_SIM",
                JSONObject()
                    .put("speedKmh", (abs(car.vxLocalFwd) * 3.6f).toDouble())
                    .put("lateralGs", car.lateralGs.toDouble())
                    .put("longitudinalGs", car.longitudinalGs.toDouble())
                    .put("peakSlipRad", car.peakSlipRad.toDouble())
                    .put("gear", car.gearIndex)
                    .put("rpm", car.engineRpm)
                    .put("activeCadAsset", cad?.title ?: "Senvia GT-π")
                    .put("cadMassKg", cad?.massKg?.toDouble() ?: 1295.0)
                    .put("cadDragAreaM2", if (cad != null) (cad.cd0 * cad.frontalAreaM2).toDouble() else 0.6355),
            )
        }
        if (include("MECH_WARRIOR")) {
            val mech = SenviaSimulatorsStudioOverlay.sharedMechEngine
            val cad = SenviaGroveObjStudioBridge.activeAssetFor(CadSimHotSwapTarget.MECH_WARRIOR)
            out.put(
                "MECH_WARRIOR",
                JSONObject()
                    .put("hp", mech.hp.toDouble())
                    .put("maxHp", mech.effectiveMaxHp().toDouble())
                    .put("heat01", mech.heat01.toDouble())
                    .put("coolingPerSec", mech.effectiveCoolingPerSec().toDouble())
                    .put("maxSpeedMps", mech.effectiveMaxSpeedMps().toDouble())
                    .put("activeCadAsset", cad?.title ?: mech.chassis.shortLabel)
                    .put("cadYieldMpa", cad?.material?.yieldStrengthMpa?.toDouble() ?: 450.0)
                    .put("cadThermalCondWmK", cad?.material?.thermalConductivityWmK?.toDouble() ?: 45.0),
            )
        }
        if (include("UNDERSEA_REEF")) {
            val sub = SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine
            val cad = SenviaGroveObjStudioBridge.activeAssetFor(CadSimHotSwapTarget.UNDERSEA_REEF)
            val crushM = cad?.crushDepthM ?: 420.0f
            out.put(
                "UNDERSEA_REEF",
                JSONObject()
                    .put("depthM", sub.depthMeters.toDouble())
                    .put("pressureKpa", sub.pressureKpa.toDouble())
                    .put("pressureAtm", sub.pressureAtm.toDouble())
                    .put("waterTempC", sub.waterTempC.toDouble())
                    .put("currentSpeedMps", sub.currentSpeedMps.toDouble())
                    .put("activeCadAsset", cad?.title ?: "Triton ROV")
                    .put("cadNetBuoyancyRatio", cad?.netBuoyancyRatio?.toDouble() ?: 1.0)
                    .put("cadCrushDepthM", crushM.toDouble())
                    .put("crushSafetyFactor", (crushM / max(sub.depthMeters, 15.0f)).toDouble()),
            )
        }
        if (include("SPACE_SIM")) {
            val sp = SenviaSimulatorsStudioOverlay.sharedSpaceEngine
            val cad = SenviaGroveObjStudioBridge.activeAssetFor(CadSimHotSwapTarget.SPACE_SIM)
            val effRcsAccel = if (cad != null) (4800.0f / cad.massKg.coerceIn(350f, 38000f)).coerceIn(0.45f, 2.15f) * 0.92f else 0.92f
            out.put(
                "SPACE_SIM",
                JSONObject()
                    .put("simMode", sp.simMode.name)
                    .put("targetRangeM", sp.pma2RangeM.toDouble())
                    .put("closureMps", sp.pma2ClosureMps.toDouble())
                    .put("rcsPropellantKg", sp.rcsPropellantKg.toDouble())
                    .put("activeCadAsset", cad?.title ?: "Orbital Shuttle/Capsule")
                    .put("cadMassKg", cad?.massKg?.toDouble() ?: 4800.0)
                    .put("effectiveRcsAccelMps2", effRcsAccel.toDouble()),
            )
        }
        return out
    }

    // ── Tool 4B: user_state_set_override(state) ───────────────────────────────────────────────────
    fun toolUserStateSetOverride(spec: JSONObject = JSONObject()): JSONObject {
        val raw = spec.optString("state", "AUTO").trim().uppercase(Locale.US)
        val uState = com.senvia.workspace.audio.SentiaMindSharedBus.userState
        val mapped: com.senvia.workspace.audio.SentiaUserStateModel.OccupationState? = when (raw) {
            "", "AUTO", "SENSOR", "CLEAR", "NONE" -> null
            "AT_HOME", "HOME", "INDOORS", "AVAILABLE", "OPEN" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.AVAILABLE
            "RELAXING", "RESTING", "TEA", "BREAK", "RECHARGING_BREAK" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.RECHARGING_BREAK
            "DEEP_FOCUS", "FOCUS", "WORKING", "CODING" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.DEEP_FOCUS
            "LISTENING_MUSIC", "MUSIC" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.LISTENING_MUSIC
            "WATCHING_VIDEO", "VIDEO" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.WATCHING_VIDEO
            "DRIVING" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.DRIVING
            "SLEEPING", "SLEEP" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.SLEEPING
            "READING_STUDYING", "READING", "STUDYING" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.READING_STUDYING
            "EXERCISING", "WORKOUT" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.EXERCISING
            "COOKING_CRAFTING", "COOKING", "CRAFTING" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.COOKING_CRAFTING
            "HANDS_OCCUPIED" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.HANDS_OCCUPIED
            "IN_CONVERSATION", "TALKING" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.IN_CONVERSATION
            "IN_TRANSIT", "WALKING" -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.IN_TRANSIT
            else -> com.senvia.workspace.audio.SentiaUserStateModel.OccupationState.AVAILABLE
        }
        uState.setManualStateOverride(mapped)
        uState.evaluateAndRender(com.senvia.workspace.audio.SentiaMindSharedBus.mind, false)
        return JSONObject()
            .put("ok", true)
            .put("tool", "user_state_set_override")
            .put("mode", if (mapped == null) "AUTO_SENSORS" else "MANUAL_OVERRIDE")
            .put("activeOccupation", uState.occupation.name)
            .put("shortTag", uState.occupation.shortTag)
            .put("caption", uState.statusCaption)
    }

    // ── Tool 4C: Grove Artifact Pinning, Direct Lookup & Compact Directory ───────────────────────
    fun toolGrovePinArtifact(context: Context, spec: JSONObject = JSONObject()): JSONObject {
        val act = spec.optString("action", "pin").trim().lowercase(Locale.US)
        val id = spec.optString("id", "").trim()
        val ok = when (act) {
            "pin" -> com.senvia.workspace.grove.GroveKnowledgeIngestor.pinArtifact(context, id)
            "unpin" -> com.senvia.workspace.grove.GroveKnowledgeIngestor.unpinArtifact(context, id)
            "clear" -> { com.senvia.workspace.grove.GroveKnowledgeIngestor.clearPinnedArtifacts(context); true }
            else -> true
        }
        val pins = com.senvia.workspace.grove.GroveKnowledgeIngestor.listPinnedArtifactIds(context)
        return JSONObject()
            .put("ok", ok)
            .put("tool", "grove_pin_artifact")
            .put("action", act)
            .put("pinnedIds", JSONArray(pins))
            .put("count", pins.size)
    }

    fun toolGroveLookupArtifact(context: Context, spec: JSONObject = JSONObject()): JSONObject {
        val query = spec.optString("id_or_query", "").trim()
        val limit = spec.optInt("limit", 4).coerceIn(1, 8)
        val pinOnHit = spec.optBoolean("pin_on_hit", false)
        val hits = com.senvia.workspace.grove.GroveKnowledgeIngestor.lookupArtifactByIdOrQuery(context, query, limit)
        val arr = JSONArray()
        for (h in hits) {
            if (pinOnHit) com.senvia.workspace.grove.GroveKnowledgeIngestor.pinArtifact(context, h.id.value)
            arr.put(
                JSONObject()
                    .put("id", h.id.value)
                    .put("domain", h.domain)
                    .put("topicDomain", com.senvia.workspace.grove.GroveKnowledgeIngestor.classifyArtifactDomain(h).label)
                    .put("title", h.title)
                    .put("symbolicRepr", h.symbolicRepr ?: "")
                    .put("bodyText", h.bodyText.take(1600)),
            )
        }
        return JSONObject()
            .put("ok", hits.isNotEmpty())
            .put("tool", "grove_lookup_artifact")
            .put("query", query)
            .put("pinnedOnHit", pinOnHit)
            .put("hits", arr)
            .put("pinnedIds", JSONArray(com.senvia.workspace.grove.GroveKnowledgeIngestor.listPinnedArtifactIds(context)))
    }

    fun toolGroveListArtifacts(context: Context, spec: JSONObject = JSONObject()): JSONObject {
        val dom = spec.optString("domain", "").trim()
        val limit = spec.optInt("limit", 36).coerceIn(6, 80)
        val dir = com.senvia.workspace.grove.GroveKnowledgeIngestor.buildCompactDirectoryIndex(context, dom, limit)
        return JSONObject()
            .put("ok", true)
            .put("tool", "grove_list_artifacts")
            .put("domainFilter", dom.ifEmpty { "ALL" })
            .put("directory", dir)
            .put("pinnedIds", JSONArray(com.senvia.workspace.grove.GroveKnowledgeIngestor.listPinnedArtifactIds(context)))
    }

    // ── Tool 5: cab01_validate_equation ───────────────────────────────────────────────────────────
    fun toolCab01ValidateEquation(spec: JSONObject): JSONObject {
        val eq = spec.optString("equation", "f = m * a")
        val cat = spec.optString("category", "general")
        val pObj = spec.optJSONObject("params")
        val pMap = HashMap<String, Float>()
        if (pObj != null) {
            val keys = pObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = pObj.optDouble(k, Double.NaN)
                if (v.isFinite()) pMap[k] = v.toFloat()
            }
        }
        val res = GroveCab01Gate.validateEngineeringCalculation(eq, cat, pMap)
        return JSONObject()
            .put("ok", res.passed)
            .put("tool", "cab01_validate_equation")
            .put("category", res.category)
            .put("equation", res.equation)
            .put("safetyMarginRatio", res.safetyMarginRatio.toDouble())
            .put("summary", res.summary)
            .put("failedReasons", JSONArray(res.failedReasons))
    }

    // ── Iterative Design-Test-Refine Autonomous Loop (Upgraded with Web/API LLM + Unified SI Rigid-Body Bench) ──
    fun runDesignTestRefineLoop(
        context: Context,
        userBrief: String,
        maxIterations: Int = 3,
    ): DesignRefineLoopReport {
        val appCtx = context.applicationContext
        val bLow = userBrief.lowercase(Locale.US)
        var target = inferTargetFromBrief(bLow)
        var archetype = defaultArchetypeForTarget(target, bLow)
        var matId = inferMaterialFromBrief(bLow, archetype)
        var scaleM = defaultScaleForArchetype(archetype)
        var fill01 = defaultFillForArchetype(archetype)
        var stretchX = if (target == CadSimHotSwapTarget.FLIGHT_SIM) 1.15f else 1.0f
        var scaleY = 1.0f
        var scaleZ = 1.0f
        var taper = 0.22f
        var paintHex = when {
            "red" in bLow || "crimson" in bLow || "ruby" in bLow -> "#D9383A"
            "blue" in bLow || "cobalt" in bLow -> "#2563EB"
            "green" in bLow || "emerald" in bLow -> "#15803D"
            "gold" in bLow || "amber" in bLow -> "#D97706"
            "black" in bLow || "obsidian" in bLow || "carbon" in bLow -> "#1F2937"
            "white" in bLow || "pearl" in bLow -> "#F1F5F9"
            "cedar" in bLow || "wood" in bLow || "oak" in bLow -> "#A1623B"
            "stone" in bLow || "basalt" in bLow -> "#475569"
            else -> ""
        }
        var textureKind = when {
            "stone" in bLow || "basalt" in bLow || "lantern" in bLow -> com.senvia.workspace.grove.ProceduralTextureKind.BASALT_STONE
            "bronze" in bLow || "brass" in bLow -> com.senvia.workspace.grove.ProceduralTextureKind.BRUSHED_BRONZE
            "iron" in bLow -> com.senvia.workspace.grove.ProceduralTextureKind.CAST_IRON
            "ceramic" in bLow || "tea" in bLow -> com.senvia.workspace.grove.ProceduralTextureKind.CERAMIC_GLAZE
            "glass" in bLow -> com.senvia.workspace.grove.ProceduralTextureKind.GLASS_QUARTZ
            else -> com.senvia.workspace.grove.ProceduralTextureKind.CEDAR_WOOD
        }

        // Optional Web/API LLM Engineering Blueprint Consultation (when remote API model is ready & idle!)
        if (SenviaPhase0Router.isWebOffloadReady(appCtx) && !SenviaLlmBridge.isInferringNow) {
            runCatching {
                val bpPrompt = buildString {
                    append("Design brief: \"").append(userBrief).append("\"\n")
                    append("Reply ONLY with one compact JSON object with keys: ")
                    append("archetype (one of: track_chassis, wing_drone, quad_drone, delta_jet, rov_hull, mech_frame, lander_capsule, grove_bench, grove_lantern, grove_boat, grove_table, grove_bridge, beam_truss, vessel_spire), ")
                    append("material_id (mat:6061, mat:cfqi, mat:ti64, mat:316l, mat:7075, mat:a36, mat:oak, mat:granite, mat:boroglass), ")
                    append("color_hex (#RRGGBB), scale_meters (real-world SI number), shell_fill_01 (0.08..0.60).")
                }
                val req = JSONObject()
                    .put("ephemeral", true)
                    .put("useGroveAxioms", false)
                    .put("enableThinking", false)
                    .put("max_tokens", 180)
                    .put("temperature", 0.2)
                    .put(
                        "messages",
                        JSONArray()
                            .put(JSONObject().put("role", "system").put("content", "You are a SenviaOS CAD physics architect. Output strictly valid JSON."))
                            .put(JSONObject().put("role", "user").put("content", bpPrompt)),
                    )
                val resp = SenviaLlmBridge.executeChatCompletion(appCtx, req)
                val txt = resp.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content", "").orEmpty()
                val jStart = txt.indexOf('{')
                val jEnd = txt.lastIndexOf('}')
                if (jStart >= 0 && jEnd > jStart) {
                    val bp = JSONObject(txt.substring(jStart, jEnd + 1))
                    val apiArch = bp.optString("archetype", "").trim().lowercase(Locale.US)
                    if (apiArch in setOf(
                            "track_chassis", "wing_drone", "quad_drone", "delta_jet", "rov_hull", "mech_frame",
                            "lander_capsule", "grove_bench", "grove_lantern", "grove_boat", "grove_table", "grove_bridge", "beam_truss", "vessel_spire",
                        )
                    ) {
                        archetype = apiArch
                        if (apiArch == "track_chassis") target = CadSimHotSwapTarget.DRIVING_SIM
                        else if (apiArch.startsWith("grove_")) target = CadSimHotSwapTarget.SANCTUARY_GROVE
                    }
                    val apiMat = bp.optString("material_id", "").trim()
                    if (apiMat.startsWith("mat:")) matId = apiMat
                    val apiCol = bp.optString("color_hex", "").trim()
                    if (apiCol.startsWith("#") && apiCol.length == 7) paintHex = apiCol
                    val apiScale = bp.optDouble("scale_meters", Double.NaN)
                    if (apiScale.isFinite() && apiScale in 0.25..24.0) scaleM = apiScale.toFloat()
                    val apiFill = bp.optDouble("shell_fill_01", Double.NaN)
                    if (apiFill.isFinite() && apiFill in 0.06..0.75) fill01 = apiFill.toFloat()
                }
            }
        }

        val targetDepthM = Regex("(\\d{2,4})\\s*m").find(bLow)?.groupValues?.get(1)?.toFloatOrNull()
            ?: if (target == CadSimHotSwapTarget.UNDERSEA_REEF) 120f else 35f

        val stormProfile = when {
            "blizzard" in bLow -> "blizzard"
            "snow" in bLow -> "light_snow"
            "gale" in bLow || "storm" in bLow || "lightning" in bLow -> "storm_gale"
            "rain" in bLow -> "rain_shower"
            "clear" in bLow -> "clear"
            else -> "noaa_replay"
        }
        val weatherRes = toolWeatherSetSynopticScenario(
            appCtx,
            JSONObject().put("noaa_station", "KBLI").put("history_hours", 6).put("storm_profile", stormProfile),
        )
        val weatherSummary = "${weatherRes.optString("storm_profile")} / ${weatherRes.optString("synoptic_label")} (${weatherRes.optString("flight_weather_preset")})"

        val traces = ArrayList<DesignIterationTrace>(maxIterations)
        var converged = false
        var finalAsset: CompiledCadPhysicsAsset? = null
        var finalTelemetry = JSONObject()
        var lastObjPath = ""

        val iters = maxIterations.coerceIn(1, 4)
        for (iter in 1..iters) {
            val designTitle = "${archetype.uppercase(Locale.US)}_R$iter"
            val cadRes = toolCadGenerateParametricMesh(
                appCtx,
                JSONObject()
                    .put("title", designTitle)
                    .put("archetype", archetype)
                    .put("material_id", matId)
                    .put("scale_meters", scaleM.toDouble())
                    .put("shell_fill_01", fill01.toDouble())
                    .put("aspect_stretch_x", stretchX.toDouble())
                    .put("height_scale_y", scaleY.toDouble())
                    .put("depth_scale_z", scaleZ.toDouble())
                    .put("taper_ratio", taper.toDouble()),
            )
            val savedPath = cadRes.optString("obj_path", "")
            if (savedPath.isNotBlank()) lastObjPath = savedPath
            val assetId = cadRes.optString("asset_id", "")
            val asset = generatedAssets[assetId] ?: SenviaGroveObjStudioBridge.lastCompiledAsset!!
            finalAsset = asset

            // Domain-specific 7-D SI CAB-01 Safety Gate check
            val cabGate = when (target) {
                CadSimHotSwapTarget.FLIGHT_SIM -> GroveCab01Gate.validateEngineeringCalculation(
                    equation = "lift = 0.5 * rho * v^2 * s_wing * cl",
                    category = "aero_lift_polar",
                    numericParams = mapOf(
                        "mass_kg" to asset.massKg,
                        "density_kg_m3" to 1.225f,
                        "stress_mpa" to (asset.massKg * 9.81f * 4.5f / max(asset.surfaceAreaM2 * 0.015f, 0.002f) / 1e6f),
                        "yield_mpa" to asset.material.yieldStrengthMpa,
                    ),
                )
                CadSimHotSwapTarget.UNDERSEA_REEF -> GroveCab01Gate.validateEngineeringCalculation(
                    equation = "buoyancy = rho * vol * g",
                    category = "hydrostatic_hull",
                    numericParams = mapOf(
                        "mass_kg" to asset.massKg,
                        "density_kg_m3" to 1025f,
                        "depth_m" to targetDepthM,
                        "crush_depth_m" to asset.crushDepthM,
                    ),
                )
                CadSimHotSwapTarget.MECH_WARRIOR -> GroveCab01Gate.validateEngineeringCalculation(
                    equation = "stress = force / area",
                    category = "mech_structural_thermal",
                    numericParams = mapOf(
                        "mass_kg" to asset.massKg,
                        "stress_mpa" to (asset.massKg * 9.81f * 3.2f / max(asset.planformAreaM2 * 0.04f, 0.01f) / 1e6f),
                        "yield_mpa" to asset.material.yieldStrengthMpa,
                    ),
                )
                CadSimHotSwapTarget.DRIVING_SIM -> GroveCab01Gate.validateEngineeringCalculation(
                    equation = "drag = 0.5 * rho * v^2 * area * cd",
                    category = "chassis_aero_drag",
                    numericParams = mapOf("mass_kg" to asset.massKg, "density_kg_m3" to 1.225f),
                )
                CadSimHotSwapTarget.SPACE_SIM -> GroveCab01Gate.validateEngineeringCalculation(
                    equation = "dv = a * t",
                    category = "orbital_rcs_burn",
                    numericParams = mapOf("mass_kg" to asset.massKg, "isp_s" to 310f, "delta_v_mps" to 145f),
                )
                CadSimHotSwapTarget.SANCTUARY_GROVE -> GroveCab01Gate.validateEngineeringCalculation(
                    equation = "torque = force * l",
                    category = "grove_rigid_ecology",
                    numericParams = mapOf("mass_kg" to asset.massKg),
                )
            }

            // Spawn & run real physics step + capture live telemetry
            val spawnRes = toolSimSpawnScenario(
                appCtx,
                JSONObject()
                    .put("sim_target", target.name)
                    .put("asset_id", asset.assetId)
                    .put("initial_conditions", JSONObject().put("step_seconds", 1.2)),
            )
            finalTelemetry = spawnRes.optJSONObject("telemetry") ?: toolSimReadTelemetrySnapshot(JSONObject().put("sim_target", target.name))
            val secTel = finalTelemetry.optJSONObject(target.name) ?: JSONObject()

            val issues = ArrayList<String>()
            var refinement = "None — converged"
            if (!cabGate.passed) issues.addAll(cabGate.failedReasons)

            var keySummary = ""
            when (target) {
                CadSimHotSwapTarget.FLIGHT_SIM -> {
                    val vStall = secTel.optDouble("estimatedStallSpeedMps", 45.0).toFloat()
                    val ld = asset.maxLiftToDrag
                    keySummary = String.format(Locale.US, "V_stall=%.1f m/s | L/D=%.1f | Mass=%.0f kg | AoA=%.1f°", vStall, ld, asset.massKg, secTel.optDouble("aoaDeg", 0.0))
                    if (vStall > 42.0f) issues.add("Stall speed too high (${String.format(Locale.US, "%.1f", vStall)} m/s > 42 m/s)")
                    if (ld < 6.0f) issues.add("Aero L/D too low (${String.format(Locale.US, "%.1f", ld)} < 6.0)")
                    if (issues.isNotEmpty() && iter < iters) {
                        stretchX = (stretchX + 0.34f).coerceAtMost(2.6f)
                        fill01 = (fill01 * 0.78f).coerceAtLeast(0.06f)
                        scaleY = (scaleY * 0.88f).coerceAtLeast(0.55f)
                        if (matId != "mat:cfqi" && matId != "mat:cfud") matId = "mat:cfqi"
                        refinement = "Widened wingspan (X×${String.format(Locale.US, "%.2f", stretchX)}), thinned monocoque fill (${(fill01 * 100f).roundToInt()}%), switched to CFRP laminate"
                    }
                }
                CadSimHotSwapTarget.UNDERSEA_REEF -> {
                    val fos = asset.crushDepthM / max(targetDepthM, 20f)
                    keySummary = String.format(Locale.US, "Crush=%.0fm (FoS=%.2f× @%.0fm) | Buoy=%.2f× | Mass=%.0f kg", asset.crushDepthM, fos, targetDepthM, asset.netBuoyancyRatio, asset.massKg)
                    if (fos < 1.6f) issues.add("Crush margin too thin (FoS=${String.format(Locale.US, "%.2f", fos)} < 1.6×)")
                    if (asset.netBuoyancyRatio < 0.72f) issues.add("Excess negative buoyancy (${String.format(Locale.US, "%.2f", asset.netBuoyancyRatio)}×)")
                    if (issues.isNotEmpty() && iter < iters) {
                        if (fos < 1.6f) {
                            matId = "mat:ti64"
                            fill01 = (fill01 + 0.06f).coerceAtMost(0.32f)
                            refinement = "Upgraded pressure hull to Ti-6Al-4V Grade 5 & increased wall fill to ${(fill01 * 100f).roundToInt()}%"
                        } else {
                            matId = "mat:6061"
                            fill01 = (fill01 * 0.75f).coerceAtLeast(0.07f)
                            refinement = "Lightened hull to Al 6061-T6 (${(fill01 * 100f).roundToInt()}% shell) to restore neutral buoyancy"
                        }
                    }
                }
                CadSimHotSwapTarget.MECH_WARRIOR -> {
                    val cool = secTel.optDouble("coolingPerSec", 0.14).toFloat()
                    val spd = secTel.optDouble("maxSpeedMps", 18.0).toFloat()
                    keySummary = String.format(Locale.US, "Cooling=%.3f/s | Spd=%.1fm/s | σ_y=%.0fMPa | Mass=%.0fkg", cool, spd, asset.material.yieldStrengthMpa, asset.massKg)
                    if (cool < 0.155f) issues.add("Reactor heat-sink cooling below 0.155/s (${String.format(Locale.US, "%.3f", cool)})")
                    if (asset.material.yieldStrengthMpa < 350f) issues.add("Armor yield below 350 MPa")
                    if (issues.isNotEmpty() && iter < iters) {
                        matId = if (cool < 0.155f) "mat:7075" else "mat:ti64"
                        fill01 = (fill01 * 0.84f).coerceAtLeast(0.14f)
                        refinement = "Switched armor/chassis alloy to ${GroveEngineeringAndMaterialsTables.findMaterialSpec(matId).name} & trimmed mass fill to ${(fill01 * 100f).roundToInt()}%"
                    }
                }
                CadSimHotSwapTarget.DRIVING_SIM -> {
                    val carRig = asset.toVehicleDynamicsRig()
                    val bench = com.senvia.workspace.physics.SenviaRigidBodyWorld.runEngineeringBench(asset.toRigidBodyState())
                    val cda = carRig.dragCoeffCd * carRig.frontalAreaM2
                    keySummary = String.format(
                        Locale.US,
                        "WB=%.2fm | Mass=%.0fkg | CdA=%.2fm² | μ=%.2f | Top≈%.0fkm/h | 0-100≈%.1fs | Tip=%.0f°",
                        carRig.wheelbaseM, carRig.massKg, cda, carRig.tireGripMu,
                        carRig.estimatedTopSpeedKmh, carRig.estimatedZeroTo100Sec, bench.tippingAngleDeg,
                    )
                    if (cda > 1.18f) issues.add("Aero drag area CdA too high (${String.format(Locale.US, "%.2f", cda)} m²)")
                    if (asset.massKg > 1850f) issues.add("Chassis mass too heavy (${asset.massKg.roundToInt()} kg)")
                    if (bench.tippingAngleDeg < 28f) issues.add("CG too tall — tipping angle ${bench.tippingAngleDeg.roundToInt()}° < 28°")
                    if (issues.isNotEmpty() && iter < iters) {
                        scaleY = (scaleY * 0.85f).coerceAtLeast(0.55f)
                        fill01 = (fill01 * 0.78f).coerceAtLeast(0.10f)
                        matId = "mat:cfqi"
                        refinement = "Lowered CG & canopy (Y×${String.format(Locale.US, "%.2f", scaleY)}) & switched chassis to CFRP monocoque"
                    }
                }
                CadSimHotSwapTarget.SPACE_SIM -> {
                    val rcsA = secTel.optDouble("effectiveRcsAccelMps2", 0.9).toFloat()
                    keySummary = String.format(Locale.US, "RCS a=%.2fm/s² | Mass=%.0fkg | I=(%.0f,%.0f,%.0f)", rcsA, asset.massKg, asset.ixx, asset.iyy, asset.izz)
                    if (rcsA < 0.75f || asset.massKg > 6800f) issues.add("RCS thrust-to-mass low (a=${String.format(Locale.US, "%.2f", rcsA)} m/s²)")
                    if (issues.isNotEmpty() && iter < iters) {
                        fill01 = (fill01 * 0.72f).coerceAtLeast(0.08f)
                        matId = "mat:7075"
                        refinement = "Reduced structural shell fill to ${(fill01 * 100f).roundToInt()}% Al 7075-T6 for higher RCS Δv authority"
                    }
                }
                CadSimHotSwapTarget.SANCTUARY_GROVE -> {
                    val bench = com.senvia.workspace.physics.SenviaRigidBodyWorld.runEngineeringBench(asset.toRigidBodyState())
                    val errJ = secTel.optDouble("energyErrorJ", 0.0)
                    keySummary = String.format(
                        Locale.US,
                        "%.2f×%.2f×%.2fm | Mass=%.1fkg | SlopeHold=%s | Buoy=%.2f× | Tip=%.0f° | Err=%.2fJ",
                        asset.widthM, asset.heightM, asset.depthM, asset.massKg,
                        if (bench.holds15DegSlopeStatic) "YES" else "SLIP",
                        bench.buoyancyRatio, bench.tippingAngleDeg, errJ,
                    )
                    if (secTel.optBoolean("energyIntegrityFlagged", false)) issues.add("Energy ledger drift flagged")
                    if (archetype == "grove_boat" && !bench.floatsInFreshWater) {
                        issues.add("Boat hull sinks (buoyancy ${String.format(Locale.US, "%.2f", bench.buoyancyRatio)}× < 1.0×)")
                        if (iter < iters) {
                            matId = "mat:oak"
                            fill01 = (fill01 * 0.65f).coerceAtLeast(0.07f)
                            refinement = "Thinned cedar boat hull shell to ${(fill01 * 100f).roundToInt()}% for positive buoyancy"
                        }
                    }
                }
            }

            traces.add(
                DesignIterationTrace(
                    iteration = iter,
                    assetId = asset.assetId,
                    materialName = asset.material.name,
                    scaleMeters = asset.scaleMeters,
                    shellFill01 = asset.shellFillFactor01,
                    cab01Passed = cabGate.passed,
                    cab01Summary = cabGate.summary,
                    keyMetricsSummary = keySummary,
                    issuesDetected = issues,
                    refinementApplied = refinement,
                ),
            )
            if (issues.isEmpty()) {
                converged = true
                break
            }
        }

        val resolvedAsset = finalAsset ?: SenviaGroveObjStudioBridge.lastCompiledAsset!!
        val resolvedColorArgb = runCatching {
            if (paintHex.isNotBlank()) android.graphics.Color.parseColor(paintHex) else resolvedAsset.material.previewArgb
        }.getOrDefault(resolvedAsset.material.previewArgb)

        // Link finalized physics asset directly into the target simulator, write companion .MTL, & register SI Object!
        runCatching {
            SenviaGroveObjStudioBridge.deployCompiledAssetToSim(appCtx, target, resolvedAsset)
            val subs = SenviaWavefrontObjIo.discoverConnectedSubcomponents(resolvedAsset.mesh).onEach {
                it.materialId = resolvedAsset.material.id
                it.customColorArgb = resolvedColorArgb
                it.textureKind = textureKind
            }
            if (lastObjPath.isNotBlank()) {
                val objF = File(lastObjPath)
                val mtlF = File(objF.parentFile, "${objF.nameWithoutExtension}.mtl")
                mtlF.writeText(SenviaWavefrontObjIo.exportCompanionMtlString(resolvedAsset.title, subs), StandardCharsets.UTF_8)
                objF.writeText(SenviaWavefrontObjIo.exportToWavefrontObjStringWithSubcomponents(resolvedAsset.mesh, subs, mtlF.name), StandardCharsets.UTF_8)
            }
            com.senvia.workspace.grove.SenviaWorldObjectRegistry.registerPhysicalCadObject(
                idSlug = resolvedAsset.assetId,
                displayName = resolvedAsset.title,
                category = "DTR Lab (${target.label})",
                widthM = resolvedAsset.widthM, heightM = resolvedAsset.heightM, depthM = resolvedAsset.depthM,
                massKg = resolvedAsset.massKg, volumeM3 = resolvedAsset.displacedVolumeM3,
                materialId = resolvedAsset.material.id,
                albedoArgb = resolvedColorArgb,
                textureKind = textureKind,
                objFilePath = lastObjPath,
            )
            if (target == CadSimHotSwapTarget.SANCTUARY_GROVE) {
                val beh = when (archetype) {
                    "grove_lantern" -> com.senvia.workspace.cad.GroveInteractiveObjBehavior.LANTERN_BEACON
                    else -> com.senvia.workspace.cad.GroveInteractiveObjBehavior.INSCRIBED_LORE_OBELISK
                }
                val prop = SenviaGroveObjStudioBridge.placeInteractiveObjInGrove(
                    context = appCtx,
                    sim = GroveSimulationHub.simulation,
                    mesh = resolvedAsset.mesh,
                    behavior = beh,
                    scaleMeters = resolvedAsset.scaleMeters.coerceIn(0.45f, 3.2f),
                    primaryArgb = resolvedColorArgb,
                    customInscription = "${resolvedAsset.title} • ${String.format(Locale.US, "%.1f", resolvedAsset.massKg)}kg • ${textureKind.label}",
                )
                prop.compiledPhysics = resolvedAsset
                prop.rigidBody = resolvedAsset.toRigidBodyState(prop.worldX, prop.worldY, prop.worldZ)
            }
        }
        val reportPath = runCatching {
            val dir = File(AndroidWorkspaceStorage(appCtx).sharedRoot(), "CAD/Compiled").apply { mkdirs() }
            val f = File(dir, "last_design_loop_report.json")
            f.absolutePath
        }.getOrDefault("")

        val report = DesignRefineLoopReport(
            brief = userBrief,
            target = target,
            converged = converged,
            totalIterations = traces.size,
            finalAsset = resolvedAsset,
            finalTelemetryJson = finalTelemetry,
            weatherSummary = weatherSummary,
            traces = traces,
            reportFilePath = reportPath,
            lastSavedObjPath = lastObjPath,
        )
        runCatching {
            if (reportPath.isNotBlank()) File(reportPath).writeText(report.toJson().toString(2), StandardCharsets.UTF_8)
            GroveCab01Gate.appendLedgerAndProvenanceGlyph(
                eventKind = "PHASE3_DESIGN_LOOP",
                scopeOrDetail = "DesignLoop(${target.name}): ${resolvedAsset.title} [${resolvedAsset.assetId}]",
                transmuteBreachGlyph = !converged,
            )
        }
        lastLoopReport = report
        return report
    }

    data class ToolCallExecutionResult(
        val hasToolCalls: Boolean,
        val toolSummary: String,
        val toolLogForModel: String,
        val cleanedDisplayReply: String,
        val executedToolNames: List<String>,
    )

    /**
     * Structured parser & executor for `<tool_call>{...}</tool_call>` blocks emitted by local
     * llama.cpp / Ollama OR Gemini API models, returning both clean prose and a compact trace for
     * closed-loop 2nd-pass synthesis and collapsible chat UI chips!
     */
    fun executeEmbeddedToolCallsStructured(context: Context, llmReply: String): ToolCallExecutionResult {
        val regex = Regex("<tool_call>\\s*(\\{[\\s\\S]*?\\})\\s*</tool_call>", RegexOption.IGNORE_CASE)
        val matches = regex.findAll(llmReply).toList()
        if (matches.isEmpty()) {
            return ToolCallExecutionResult(false, "", "", llmReply.trim(), emptyList())
        }
        val names = ArrayList<String>()
        val traceSb = StringBuilder()
        val modelSb = StringBuilder()
        for ((idx, m) in matches.withIndex()) {
            val rawJson = m.groupValues[1]
            val parsed = runCatching { JSONObject(rawJson) }.getOrNull()
            if (parsed == null) {
                traceSb.appendLine("[Tool #${idx + 1}] Invalid JSON payload skipped.")
                continue
            }
            val toolName = SentiaBrainConfig.safeJsonString(parsed, "tool", SentiaBrainConfig.safeJsonString(parsed, "name", ""))
            val args = parsed.optJSONObject("arguments") ?: parsed.optJSONObject("args") ?: JSONObject()
            val res = executeToolCall(context, toolName, args)
            val ok = res.optBoolean("ok", false)
            val status = if (ok) "PASS ✓" else "BLOCKED ✕"
            names.add(toolName.ifBlank { "tool_${idx + 1}" })
            traceSb.appendLine("[Tool #${idx + 1}: $toolName] $status")
            val sum = SentiaBrainConfig.safeJsonString(res, "summary", "")
            val payload = if (sum.isNotBlank()) sum else res.toString(2).take(900)
            traceSb.appendLine(payload)
            modelSb.appendLine("TOOL_RESULT[$toolName] ($status): ${res.toString().take(1200)}")
        }
        val stripped = regex.replace(llmReply, "").replace(Regex("\n{3,}"), "\n\n").trim()
        return ToolCallExecutionResult(
            hasToolCalls = true,
            toolSummary = traceSb.toString().trim(),
            toolLogForModel = modelSb.toString().trim(),
            cleanedDisplayReply = stripped,
            executedToolNames = names,
        )
    }

    /**
     * Parses and executes any `<tool_call>{...}</tool_call>` blocks emitted by Sentia's local LLM,
     * returning the original text enriched with CAB-01 & simulator execution telemetry!
     */
    fun interceptAndExecuteToolCalls(context: Context, llmReply: String): String {
        val exec = executeEmbeddedToolCallsStructured(context, llmReply)
        if (!exec.hasToolCalls) return llmReply
        val sb = StringBuilder(exec.cleanedDisplayReply.ifBlank { llmReply.trim() })
        sb.appendLine()
        sb.appendLine()
        sb.appendLine("─── ⚙ SENTIA TOOL PIPELINE EXECUTION (127.0.0.1 • CAB-01 GATED) ───")
        sb.append(exec.toolSummary)
        return sb.toString().trim()
    }

    /**
     * Direct slash-command handler inside Sentia Chat (`/design ...`, `/cab01 ...`, `/telemetry`, `/weather ...`)
     * so engineers can invoke the Phase 3 pipeline deterministically even while GGUF models are cold.
     */
    fun tryHandleDirectSlashCommand(context: Context, promptText: String): String? {
        val trimmed = promptText.trim()
        val low = trimmed.lowercase(Locale.US)
        return when {
            low.startsWith("/design ") -> {
                val brief = trimmed.substring(8).trim()
                runDesignTestRefineLoop(context, brief, maxIterations = 3).formatHumanSummary()
            }
            low == "/whoami" || low == "/whoami_robot" -> {
                SentiaNavigableBackendAndCreativity.toolEpistemicSelfDiscover(context, JSONObject()).optString("summary")
            }
            low == "/abstain" || low.startsWith("/abstain ") || low == "/pinout" || low.startsWith("/pinout ") -> {
                val b = trimmed.substringAfter(' ', "esp32_devkitc_3v3").trim().ifBlank { "esp32_devkitc_3v3" }
                SentiaNavigableBackendAndCreativity.toolEpistemicProposeAndOrient(JSONObject().put("board_id", b)).optString("summary")
            }
            low == "/cab" || low.startsWith("/cab ") -> {
                val parts = trimmed.substringAfter(' ', "cell_phone_robot_rover").trim().split(' ')
                val arch = parts.getOrNull(0).orEmpty().ifBlank { "cell_phone_robot_rover" }
                val ref = parts.getOrNull(1).orEmpty()
                SentiaNavigableBackendAndCreativity.toolCabGenerativeAssemblyWalkthrough(
                    context,
                    JSONObject().put("archetype", arch).put("refine_mode", ref),
                ).optString("summary")
            }
            low == "/circuit" || low.startsWith("/circuit ") -> {
                val tpl = trimmed.substringAfter(' ', "cellbot_power_and_estop").trim().ifBlank { "cellbot_power_and_estop" }
                SentiaNavigableBackendAndCreativity.toolCircuitDesignAndCallout(JSONObject().put("template_id", tpl)).optString("summary")
            }
            low == "/masters" || low.startsWith("/masters ") -> {
                val num = trimmed.substringAfter(' ', "0").trim().toIntOrNull() ?: 0
                SentiaNavigableBackendAndCreativity.toolMastersAcademyGuide(JSONObject().put("pillar_num", num)).optString("summary")
            }
            low == "/guard" || low.startsWith("/guard ") -> {
                val sub = trimmed.substringAfter(' ', "status").trim()
                val cmd = if (sub.equals("status", true)) "guard_status" else "guard_diagnose:$sub"
                com.senvia.workspace.shell.SenviaAllModulesAdbInspector.tryExecuteModuleCommand(context, cmd)
                    ?: "Guard inspector unavailable"
            }
            low == "/ps" || low.startsWith("/ps ") -> {
                val arg = trimmed.substringAfter("/ps", "").trim()
                val inclThreads = arg.contains("-t", true) || arg.contains("threads", true)
                val filt = arg.replace(Regex("-[a-zA-Z]+"), "").replace("threads", "", true).trim()
                SentiaNavigableBackendAndCreativity.toolSystemProcessAndNetstatInspect(
                    context,
                    JSONObject().put("domain", "ps").put("filter", filt).put("include_threads", inclThreads),
                ).optString("summary")
            }
            low == "/netstat" || low.startsWith("/netstat ") || low == "/firewall" || low.startsWith("/firewall ") -> {
                val rest = trimmed.substringAfter(' ', "").trim()
                val toks = rest.split(' ', limit = 2)
                val act = if (rest.isEmpty()) "status" else toks[0].lowercase(Locale.US)
                val known = setOf("status", "posture", "diagnose", "eval", "allow", "deny")
                val (effAct, effParam) = if (act in known) act to toks.getOrElse(1) { "" } else "status" to rest
                SentiaNavigableBackendAndCreativity.toolSystemProcessAndNetstatInspect(
                    context,
                    JSONObject().put("domain", "netstat").put("action", effAct).put("filter", effParam),
                ).optString("summary")
            }
            low == "/term" || low.startsWith("/term ") || low == "/pty" || low.startsWith("/pty ") -> {
                val rest = trimmed.substringAfter(' ', "").trim()
                val (mode, cmd, sid) = when {
                    rest.isEmpty() || rest.equals("list", true) -> Triple("pty_list", "", "")
                    rest.startsWith("open", true) -> Triple("pty_open", rest.substringAfter(' ', "/system/bin/sh"), "")
                    rest.startsWith("send ", true) -> {
                        val parts = rest.removePrefix("send ").split(' ', limit = 2)
                        Triple("pty_send", parts.getOrElse(1) { "" }, parts.getOrElse(0) { "" })
                    }
                    rest.startsWith("read ", true) -> Triple("pty_read", "", rest.substringAfter(' ').trim())
                    rest.startsWith("close ", true) -> Triple("pty_close", "", rest.substringAfter(' ').trim())
                    rest.startsWith("signal ", true) -> {
                        val parts = rest.removePrefix("signal ").split(' ', limit = 2)
                        Triple("pty_signal", parts.getOrElse(1) { "SIGINT" }, parts.getOrElse(0) { "" })
                    }
                    else -> Triple("pty_exec", rest, "")
                }
                SentiaNavigableBackendAndCreativity.toolTerminalPtyAndSsh(
                    context,
                    JSONObject().put("mode", mode).put("command", cmd).put("session_id", sid),
                ).optString("summary")
            }
            low == "/ssh" || low.startsWith("/ssh ") -> {
                val rest = trimmed.substringAfter(' ', "").trim()
                val payload = when {
                    rest.isEmpty() || rest.equals("bookmarks", true) -> JSONObject().put("mode", "ssh_bookmarks")
                    rest.startsWith("probe ", true) -> JSONObject().put("mode", "ssh_probe").put("target", rest.substringAfter(' ').trim())
                    else -> {
                        val parts = rest.split(' ', limit = 2)
                        JSONObject().put("mode", "ssh_exec").put("target", parts[0]).put("command", parts.getOrElse(1) { "" })
                    }
                }
                SentiaNavigableBackendAndCreativity.toolTerminalPtyAndSsh(context, payload).optString("summary")
            }
            low == "/tiles" || low.startsWith("/tiles ") -> {
                val rest = trimmed.substringAfter(' ', "").trim()
                val parts = rest.split(' ', limit = 2)
                SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(
                    context,
                    JSONObject().put("domain", "tiles").put("action", parts.getOrElse(0) { "list" }.ifBlank { "list" }).put("target", parts.getOrElse(1) { "" }),
                ).optString("summary")
            }
            low == "/home" || low.startsWith("/home ") -> {
                val rest = trimmed.substringAfter(' ', "").trim()
                val parts = rest.split(' ', limit = 2)
                SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(
                    context,
                    JSONObject().put("domain", "home").put("action", parts.getOrElse(0) { "status" }.ifBlank { "status" }).put("target", parts.getOrElse(1) { "" }),
                ).optString("summary")
            }
            low == "/apps" || low.startsWith("/apps ") -> {
                val q = trimmed.substringAfter("/apps", "").trim()
                SentiaNavigableBackendAndCreativity.toolAppsDiscoverAndLaunch(
                    context,
                    JSONObject().put("action", "discover").put("query", q),
                ).optString("summary")
            }
            low.startsWith("/open ") -> {
                val q = trimmed.substring(6).trim()
                SentiaNavigableBackendAndCreativity.toolAppsDiscoverAndLaunch(
                    context,
                    JSONObject().put("action", "open").put("query", q),
                ).optString("summary")
            }
            low == "/netdb" || low.startsWith("/netdb ") -> {
                val rest = trimmed.substringAfter("/netdb", "").trim()
                val parts = rest.split(' ', limit = 2)
                SentiaNavigableBackendAndCreativity.toolNetworkSqlAndWhoisInspect(
                    context,
                    JSONObject().put("action", parts.getOrElse(0) { "status" }.ifBlank { "status" }).put("param", parts.getOrElse(1) { "" }),
                ).optString("summary")
            }
            low.startsWith("/whois ") -> {
                SentiaNavigableBackendAndCreativity.toolNetworkSqlAndWhoisInspect(
                    context,
                    JSONObject().put("action", "whois").put("param", trimmed.substring(7).trim()),
                ).optString("summary")
            }
            low == "/peace" -> {
                SentiaNavigableBackendAndCreativity.toolVisionPollerAndInnerPeaceControl(
                    context,
                    JSONObject().put("action", "peace"),
                ).optString("summary")
            }
            low == "/rammap" || low == "/treemap" || low == "/diskio" -> {
                val dom = if (low == "/treemap") "treemap" else if (low == "/diskio") "disk_io" else "ram"
                SentiaNavigableBackendAndCreativity.toolInspectRamDiskAndRomForge(
                    context,
                    JSONObject().put("domain", dom),
                ).optString("summary")
            }
            low == "/romforge" -> {
                SentiaNavigableBackendAndCreativity.toolInspectRamDiskAndRomForge(
                    context,
                    JSONObject().put("domain", "rom_forge"),
                ).optString("summary")
            }
            low == "/sim_pause" || low.startsWith("/sim_pause ") -> {
                SentiaNavigableBackendAndCreativity.toolVisionPollerAndInnerPeaceControl(
                    context,
                    JSONObject().put("action", "sim_pause").put("param", trimmed.substringAfter("/sim_pause", "toggle").trim()),
                ).optString("summary")
            }
            low == "/screen_poll" || low.startsWith("/screen_poll ") -> {
                val arg = trimmed.substringAfter("/screen_poll", "shot").trim().ifBlank { "shot" }
                val isAuto = arg.toIntOrNull() != null
                SentiaNavigableBackendAndCreativity.toolVisionPollerAndInnerPeaceControl(
                    context,
                    JSONObject().put("action", if (isAuto) "screen_auto" else "screen_shot").put("param", arg),
                ).optString("summary")
            }
            low == "/cam_poll" || low.startsWith("/cam_poll ") -> {
                val arg = trimmed.substringAfter("/cam_poll", "shot").trim().ifBlank { "shot" }
                val isAuto = arg.toIntOrNull() != null
                SentiaNavigableBackendAndCreativity.toolVisionPollerAndInnerPeaceControl(
                    context,
                    JSONObject().put("action", if (isAuto) "cam_auto" else "cam_shot").put("param", arg),
                ).optString("summary")
            }
            low == "/obd" || low.startsWith("/obd ") -> {
                val sub = trimmed.substringAfter(' ', "status").trim().lowercase(Locale.US)
                val cmd = when {
                    sub == "status" -> "obd_status"
                    sub.startsWith("p") && sub.length >= 5 -> "obd_dtc_lookup:$sub"
                    else -> "obd_$sub"
                }
                com.senvia.workspace.shell.SenviaAllModulesAdbInspector.tryExecuteModuleCommand(context, cmd)
                    ?: "OBD inspector unavailable"
            }
            low.startsWith("/timeline") -> {
                val q = trimmed.substringAfter("/timeline", "").trim()
                SentiaNavigableBackendAndCreativity.toolLibraryQueryPredicateTimeline(JSONObject().put("query", q)).optString("summary")
            }
            low.startsWith("/create ") -> {
                val rest = trimmed.substring(8).trim()
                val med = rest.substringBefore(' ').lowercase(Locale.US)
                val theme = rest.substringAfter(' ', "morning light over a mossy talus garden").trim()
                val medium = when (med) { "cad", "sculpture" -> "cad_sculpture"; "fable", "ascii" -> "ascii_fable"; "oled", "face" -> "oled_128x64_face"; else -> "midi_motif" }
                SentiaNavigableBackendAndCreativity.toolCreativeComposeExpression(
                    context,
                    JSONObject().put("medium", medium).put("theme", theme).put("play_now", medium == "midi_motif"),
                ).optString("summary")
            }
            low == "/cab01 cad" -> {
                SentiaNavigableBackendAndCreativity.toolCadAuditActiveDrawing(context, JSONObject()).optString("summary")
            }
            low.startsWith("/cab01 ") -> {
                val eq = trimmed.substring(7).trim()
                val r = toolCab01ValidateEquation(JSONObject().put("equation", eq).put("category", "manual_cab01"))
                "⚖ CAB-01 7-D SI Gate\nEquation: $eq\nResult: ${r.optString("summary")}"
            }
            low == "/telemetry" || low.startsWith("/telemetry ") -> {
                val tgt = trimmed.substringAfter("/telemetry", "ALL").trim().ifBlank { "ALL" }
                "📡 Live Simulator Telemetry ($tgt):\n" + toolSimReadTelemetrySnapshot(JSONObject().put("sim_target", tgt)).toString(2)
            }
            low.startsWith("/weather ") -> {
                val prof = trimmed.substring(9).trim()
                val r = toolWeatherSetSynopticScenario(context, JSONObject().put("storm_profile", prof))
                "🌦 Synoptic Weather Updated:\n${r.toString(2)}"
            }
            low.startsWith("/world ") -> {
                val rawC = trimmed.substring(7).trim()
                val r = executeToolCall(context, "world_transition_corridor", JSONObject().put("corridor", rawC))
                "🌍 World Corridor Transition:\n${r.toString(2)}"
            }
            low == "/bundle" || low.startsWith("/bundle ") -> {
                val arg = trimmed.substringAfter("/bundle", "").trim()
                val payload = if (arg.equals("list", ignoreCase = true)) {
                    JSONObject().put("action", "list")
                } else {
                    JSONObject().put("action", "export").put("title_or_path", arg.ifBlank { "sentia_world_snapshot" })
                }
                val r = executeToolCall(context, "sim_package_scenario_bundle", payload)
                "📦 Scenario Bundle:\n${r.toString(2)}"
            }
            low == "/ascii" || low.startsWith("/ascii ") -> {
                val arg = trimmed.substringAfter("/ascii", "").trim()
                val argLow = arg.lowercase(Locale.US)
                when {
                    argLow == "gbnf-on" -> {
                        com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm = true
                        "🔒 llama.cpp GBNF grammar enforcement ENABLED for local GGUF inference."
                    }
                    argLow == "gbnf-off" -> {
                        com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm = false
                        "🔓 llama.cpp GBNF grammar enforcement DISABLED."
                    }
                    argLow == "export-dataset" || argLow == "dataset" -> {
                        val dsDir = File(com.senvia.workspace.android.AndroidWorkspaceStorage(context).sharedRoot(), "Sentia/datasets")
                        val out = com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.exportTrlJsonlDataset(
                            File(dsDir, "senvia_ascii_expression_v1.jsonl"),
                        )
                        "📦 Exported TRL SFTTrainer JSONL dataset to ${out.absolutePath} (${out.length()} bytes)."
                    }
                    argLow == "gbnf" || argLow == "grammar" -> {
                        "📐 ${com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.PROTOCOL_ID} llama.cpp GBNF Grammar:\n```gbnf\n" +
                            com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.LLAMA_CPP_GBNF_GRAMMAR + "\n```"
                    }
                    argLow == "off" || argLow == "disable" -> {
                        com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.expressionEnabled = false
                        "ASCII expression protocol disabled (Rule 7)."
                    }
                    argLow == "on" || argLow == "enable" -> {
                        com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.expressionEnabled = true
                        com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.formatStructuredResponse(
                            state = com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.AsciiExpressionState.READY,
                            naturalText = "ASCII expression protocol enabled (monochrome default).",
                        )
                    }
                    else -> {
                        val scene = com.senvia.workspace.audio.AsciiSceneInstruction.fromPromptOrJson(arg.ifBlank { "cube" })
                        com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.formatStructuredResponse(
                            state = scene.stateBadge,
                            naturalText = "Compact Scene JSON:\n${scene.toJson().toString(2)}",
                            scene = scene,
                            timeSec = 0.6f,
                            cols = 38,
                            rows = 15,
                        )
                    }
                }
            }
            low == "/inspect" || low.startsWith("/inspect ") -> {
                val q = trimmed.substringAfter("/inspect", "").trim().ifBlank { "tea" }
                com.senvia.workspace.grove.SenviaWorldObjectRegistry.loadAdaptedStatesFromDisk(context)
                val ans = com.senvia.workspace.grove.SenviaWorldObjectRegistry.answerPropertyQuery(q)
                com.senvia.workspace.grove.SenviaWorldObjectRegistry.saveAdaptedStatesToDisk(context)
                ans
            }
            low == "/quadrivium" || low.startsWith("/quadrivium ") -> {
                val arg = trimmed.substringAfter("/quadrivium", "").trim()
                val argLow = arg.lowercase(Locale.US)
                val depthM = Regex("depth\\s*=\\s*(\\d+)").find(argLow)?.groupValues?.get(1)?.toIntOrNull() ?: 5
                val angM = Regex("angle\\s*=\\s*([\\d.]+)").find(argLow)?.groupValues?.get(1)?.toDoubleOrNull() ?: 32.0
                val phiM = Regex("phi\\s*=\\s*([\\d.]+)").find(argLow)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.61803398875
                val phsM = Regex("phase\\s*=\\s*(-?[\\d.]+)").find(argLow)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                val argsJson = JSONObject()
                    .put("depth", depthM)
                    .put("angleDeg", angM)
                    .put("phi", phiM)
                    .put("phaseDeg", phsM)
                    .put("braille", "braille" in argLow)
                    .put("exportObj", "obj" in argLow)
                    .put("publishGlyphstream", "glyph" in argLow)
                val res = executeToolCall(context, "quadrivium_grow_structure", argsJson)
                val objNote = res.optString("objPath", "").takeIf { it.isNotBlank() }?.let { "\nExported .OBJ: $it" }.orEmpty()
                res.optString("summary") + objNote
            }
            else -> null
        }
    }

    private fun hasAnyWord(textLow: String, vararg words: String): Boolean {
        val pat = words.joinToString("|") { Regex.escape(it) }
        return Regex("\\b(?:$pat)\\b").containsMatchIn(textLow)
    }

    private fun parseHotSwapTarget(raw: String): CadSimHotSwapTarget {
        val u = raw.trim().uppercase(Locale.US)
        val low = u.lowercase(Locale.US)
        return CadSimHotSwapTarget.values().firstOrNull { it.name == u } ?: when {
            hasAnyWord(low, "drone", "uav", "quadcopter", "multirotor", "wing", "airframe", "airfoil", "aircraft", "plane", "glider", "jet", "flight", "aviation") -> CadSimHotSwapTarget.FLIGHT_SIM
            hasAnyWord(low, "grove", "sanctuary", "sculpture", "lantern", "obelisk", "truss", "bridge", "pavilion") -> CadSimHotSwapTarget.SANCTUARY_GROVE
            hasAnyWord(low, "sub", "submarine", "rov", "undersea", "underwater", "ocean", "reef", "dive", "bathysphere") -> CadSimHotSwapTarget.UNDERSEA_REEF
            hasAnyWord(low, "mech", "turret", "walker", "battlemech") -> CadSimHotSwapTarget.MECH_WARRIOR
            hasAnyWord(low, "space", "orbit", "orbital", "lunar", "moon", "lander", "capsule", "shuttle", "reentry", "iss") -> CadSimHotSwapTarget.SPACE_SIM
            hasAnyWord(low, "car", "truck", "bike", "motorcycle", "motocross", "offroad", "baja", "chassis", "track", "race", "driving", "rover") -> CadSimHotSwapTarget.DRIVING_SIM
            else -> CadSimHotSwapTarget.FLIGHT_SIM
        }
    }

    internal fun inferTargetFromBrief(bLow: String): CadSimHotSwapTarget = when {
        // Aerospace / Drone words evaluated FIRST so material words like "carbon" never collide with "car"!
        hasAnyWord(bLow, "drone", "uav", "quadcopter", "multirotor", "wing", "airframe", "airfoil", "aircraft", "plane", "glider", "jet", "flight", "aviation") || "l/d" in bLow -> CadSimHotSwapTarget.FLIGHT_SIM
        hasAnyWord(bLow, "sub", "submarine", "rov", "undersea", "underwater", "ocean", "reef", "dive", "bathysphere") -> CadSimHotSwapTarget.UNDERSEA_REEF
        hasAnyWord(bLow, "mech", "turret", "walker", "battlemech") -> CadSimHotSwapTarget.MECH_WARRIOR
        hasAnyWord(bLow, "space", "orbit", "orbital", "lunar", "moon", "lander", "capsule", "shuttle", "reentry", "iss") -> CadSimHotSwapTarget.SPACE_SIM
        hasAnyWord(bLow, "car", "coupe", "sedan", "suv", "vehicle", "truck", "bike", "motorcycle", "motocross", "offroad", "baja", "chassis", "track", "race", "driving", "rover") -> CadSimHotSwapTarget.DRIVING_SIM
        hasAnyWord(bLow, "grove", "sanctuary", "bench", "chair", "table", "boat", "skiff", "rowboat", "canoe", "sculpture", "lantern", "toro", "obelisk", "truss", "bridge", "pavilion", "gazebo") -> CadSimHotSwapTarget.SANCTUARY_GROVE
        else -> CadSimHotSwapTarget.FLIGHT_SIM
    }

    internal fun defaultArchetypeForTarget(target: CadSimHotSwapTarget, bLow: String = ""): String = when (target) {
        CadSimHotSwapTarget.FLIGHT_SIM -> when {
            hasAnyWord(bLow, "quad", "quadcopter", "multirotor") -> "quad_drone"
            hasAnyWord(bLow, "jet", "delta", "fighter") -> "delta_jet"
            else -> "wing_drone"
        }
        CadSimHotSwapTarget.UNDERSEA_REEF -> "rov_hull"
        CadSimHotSwapTarget.MECH_WARRIOR -> "mech_frame"
        CadSimHotSwapTarget.DRIVING_SIM -> "track_chassis"
        CadSimHotSwapTarget.SPACE_SIM -> "lander_capsule"
        CadSimHotSwapTarget.SANCTUARY_GROVE -> when {
            hasAnyWord(bLow, "bench", "chair", "seat") -> "grove_bench"
            hasAnyWord(bLow, "lantern", "toro", "lamp") -> "grove_lantern"
            hasAnyWord(bLow, "boat", "skiff", "rowboat", "canoe") -> "grove_boat"
            hasAnyWord(bLow, "table", "desk") -> "grove_table"
            hasAnyWord(bLow, "bridge", "footbridge") -> "grove_bridge"
            hasAnyWord(bLow, "beam", "truss") -> "beam_truss"
            else -> "vessel_spire"
        }
    }

    private fun inferMaterialFromBrief(bLow: String, archetype: String): String = when {
        "titanium" in bLow || "ti-6" in bLow || "ti64" in bLow -> "mat:ti64"
        "carbon" in bLow || "cfrp" in bLow -> "mat:cfqi"
        "7075" in bLow -> "mat:7075"
        "aluminum" in bLow || "6061" in bLow -> "mat:6061"
        "stainless" in bLow || "316" in bLow -> "mat:316l"
        "inconel" in bLow -> "mat:in718"
        "copper" in bLow -> "mat:cu110"
        "brass" in bLow -> "mat:c360"
        "steel" in bLow -> "mat:a36"
        "wood" in bLow || "oak" in bLow || "cedar" in bLow || "timber" in bLow -> "mat:oak"
        "glass" in bLow -> "mat:boroglass"
        else -> defaultMaterialForArchetype(archetype)
    }

    private fun studioTabForTarget(target: CadSimHotSwapTarget): String = when (target) {
        CadSimHotSwapTarget.SANCTUARY_GROVE -> SenviaSimulatorsStudioOverlay.TAB_SANCTUARY
        CadSimHotSwapTarget.FLIGHT_SIM -> SenviaSimulatorsStudioOverlay.TAB_FLIGHT
        CadSimHotSwapTarget.DRIVING_SIM -> SenviaSimulatorsStudioOverlay.TAB_TRACK_CAR
        CadSimHotSwapTarget.MECH_WARRIOR -> SenviaSimulatorsStudioOverlay.TAB_MECH_WARRIOR
        CadSimHotSwapTarget.UNDERSEA_REEF -> SenviaSimulatorsStudioOverlay.TAB_UNDERWATER
        CadSimHotSwapTarget.SPACE_SIM -> SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS
    }

    /**
     * Interactive Sentia Engineering Design-Test-Refine Lab dialog launched from Sentia Core Tools.
     */
    fun showEngineeringDesignLabDialog(activity: Activity) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFF06161C.toInt())
        }
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Describe a vehicle, structure, or scenario in plain English. Sentia will synthesize parametric CAD, gate equations through CAB-01 7-D SI analysis, compile physics, simulate, inspect telemetry, and auto-refine."
        })

        val briefInput = EditText(activity).apply {
            typeface = tf; textSize = 10.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            hint = "e.g. Design a high-L/D carbon fiber drone for a Storm Gale flight test"
            setText("Design a high-L/D carbon fiber drone for a Storm Gale flight test")
            minLines = 2
            background = SenviaUiChrome.roundedPanel(0xFF0B232B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (8 * d).roundToInt() }
        }

        val previewHolder = object : View(activity) {
            private var yawRad = 0.58f
            private var pitchRad = 0.34f
            private var lastX = 0f
            private var lastY = 0f
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val wireP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * d }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; textSize = 9.5f * d; color = 0xFFE2F9FF.toInt() }
            var meshRef: WavefrontObjMesh? = lastLoopReport?.finalAsset?.mesh
            var targetLabel: String = lastLoopReport?.target?.label ?: "Flight Sim"
            var metaLine: String = "Drag to orbit 3D preview"

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y; parent?.requestDisallowInterceptTouchEvent(true); return true }
                    MotionEvent.ACTION_MOVE -> {
                        yawRad += (event.x - lastX) * 0.012f
                        pitchRad = (pitchRad + (event.y - lastY) * 0.010f).coerceIn(-1.2f, 1.2f)
                        lastX = event.x; lastY = event.y
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
                }
                return super.onTouchEvent(event)
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvas.drawColor(0xFF071A22.toInt())
                val m = meshRef
                if (m == null || m.vertexCount == 0) {
                    canvas.drawText("No preview mesh yet", 16f * d, height * 0.5f, txtP)
                    return
                }
                val cx = width * 0.5f
                val cy = height * 0.54f
                val sc = min(width, height) * 0.36f
                val cyw = cos(yawRad); val syw = sin(yawRad)
                val cp = cos(pitchRad); val sp = sin(pitchRad)
                val vCount = m.vertexCount
                val px = FloatArray(vCount); val py = FloatArray(vCount); val pz = FloatArray(vCount)
                val verts = m.verticesXYZ
                for (i in 0 until vCount) {
                    val x0 = verts[i * 3]; val y0 = verts[i * 3 + 1]; val z0 = verts[i * 3 + 2]
                    val x1 = x0 * cyw - z0 * syw
                    val z1 = x0 * syw + z0 * cyw
                    val y2 = y0 * cp - z1 * sp
                    val z2 = y0 * sp + z1 * cp
                    val persp = 3.6f / (3.6f - z2 * 0.65f).coerceAtLeast(1.1f)
                    px[i] = cx + x1 * sc * persp
                    py[i] = cy - y2 * sc * persp
                    pz[i] = z2
                }
                val tCount = m.triangleCount
                val tris = m.triIndices
                val order = IntArray(tCount) { it }
                val depth = FloatArray(tCount) { t ->
                    (pz[tris[t * 3]] + pz[tris[t * 3 + 1]] + pz[tris[t * 3 + 2]]) / 3f
                }
                for (i in 1 until tCount) {
                    val kt = order[i]; val kd = depth[kt]
                    var j = i - 1
                    while (j >= 0 && depth[order[j]] > kd) { order[j + 1] = order[j]; j-- }
                    order[j + 1] = kt
                }
                val triPath = android.graphics.Path()
                wireP.color = 0x9938F8FF.toInt()
                for (idx in 0 until tCount) {
                    val t = order[idx]
                    val a = tris[t * 3]; val b = tris[t * 3 + 1]; val c = tris[t * 3 + 2]
                    val light = (0.45f + 0.50f * ((depth[t] + 1f) * 0.5f)).coerceIn(0.25f, 1.0f)
                    fillP.color = Color.argb(215, (28 * light).roundToInt(), (110 * light).roundToInt(), (145 * light).roundToInt())
                    triPath.reset()
                    triPath.moveTo(px[a], py[a]); triPath.lineTo(px[b], py[b]); triPath.lineTo(px[c], py[c]); triPath.close()
                    canvas.drawPath(triPath, fillP)
                    canvas.drawPath(triPath, wireP)
                }
                txtP.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawText("3D OBJ PREVIEW • $targetLabel (${m.vertexCount}v / ${m.triangleCount}t)", 10f * d, 16f * d, txtP)
                txtP.color = SenviaUiChrome.TEXT_ICE
                canvas.drawText(metaLine, 10f * d, height - 10f * d, txtP)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (210 * d).roundToInt())
                .apply { topMargin = (8 * d).roundToInt() }
        }

        fun refreshPreviewForBrief(rawBrief: String) {
            val bLow = rawBrief.lowercase(Locale.US)
            val tgt = inferTargetFromBrief(bLow)
            val arch = defaultArchetypeForTarget(tgt, bLow)
            val mat = inferMaterialFromBrief(bLow, arch)
            val mesh = buildParametricMeshForArchetype(arch.uppercase(Locale.US), arch, if (tgt == CadSimHotSwapTarget.FLIGHT_SIM) 1.15f else 1.0f, 1f, 1f, 0.22f, true)
            previewHolder.meshRef = mesh
            previewHolder.targetLabel = tgt.label
            previewHolder.metaLine = "Archetype: $arch • Material: $mat • Drag to orbit"
            previewHolder.invalidate()
        }

        col.addView(briefInput)

        val presetRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val presets = listOf(
            "✈ Storm Drone" to "Design a high-L/D carbon fiber drone for a Storm Gale flight test",
            "🌊 450m ROV" to "Build a titanium deep-sea ROV rated to 450m undersea reef depth",
            "🤖 Heat Mech" to "Design an armored titanium mech frame with high thermal cooling",
            "🛰 Lunar Lander" to "Design a lightweight aluminum 7075 lunar lander capsule",
        )
        for ((lbl, prompt) in presets) {
            presetRow.addView(Button(activity).apply {
                typeface = tf; textSize = 8.8f; isAllCaps = false; text = lbl; setTextColor(SenviaUiChrome.TEXT_ICE)
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF0E2A33.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { rightMargin = (3 * d).roundToInt(); topMargin = (6 * d).roundToInt() }
                setOnClickListener {
                    briefInput.setText(prompt)
                    refreshPreviewForBrief(prompt)
                }
            })
        }
        col.addView(presetRow)
        col.addView(previewHolder)
        if (lastLoopReport == null) {
            refreshPreviewForBrief(briefInput.text?.toString().orEmpty())
        } else {
            val r = lastLoopReport!!
            previewHolder.meshRef = r.finalAsset.mesh
            previewHolder.targetLabel = r.target.label
            previewHolder.metaLine = "${r.finalAsset.title} • ${r.finalAsset.material.name} • ${String.format(Locale.US, "%.1f kg • L/D=%.1f", r.finalAsset.massKg, r.finalAsset.maxLiftToDrag)}"
            previewHolder.invalidate()
        }

        val outputTv = TextView(activity).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setBackgroundColor(0xFF0B232B.toInt())
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
            text = lastLoopReport?.formatHumanSummary()
                ?: "Ready — Loopback API active at http://127.0.0.1:${SenviaWebUiServer.DEFAULT_PORT}/api/tools/call\nTap 'Run Design-Test-Refine' below to execute a closed-loop engineering run."
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (8 * d).roundToInt() }
        }
        col.addView(outputTv)

        val openCadBtn = Button(activity).apply {
            typeface = tf; textSize = 10.0f; isAllCaps = false; setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "📐 Open & Edit in 3D .OBJ CAD Studio"
            background = SenviaUiChrome.roundedPanel(0xFF0E2A33.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (6 * d).roundToInt() }
        }
        col.addView(openCadBtn)

        val launchSimBtn = Button(activity).apply {
            typeface = tf; textSize = 10.2f; isAllCaps = false; setTextColor(0xFF04141A.toInt())
            text = lastLoopReport?.let { "🚀 Launch ${it.target.label} with '${it.finalAsset.title}'" }
                ?: "🚀 Launch Target Simulator with Compiled CAD Asset"
            background = SenviaUiChrome.roundedPanel(Color.parseColor("#34D399"), Color.parseColor("#34D399"), 10f * d, 1)
            isEnabled = lastLoopReport != null
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (6 * d).roundToInt() }
        }
        col.addView(launchSimBtn)

        val sv = ScrollView(activity).apply { addView(col) }
        val dlg = AlertDialog.Builder(activity)
            .setTitle("⚙ Sentia Engineering Design-Test-Refine Lab")
            .setView(sv)
            .setPositiveButton("▶ Run Design-Test-Refine", null)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()

        openCadBtn.setOnClickListener {
            val savedPath = lastLoopReport?.lastSavedObjPath.orEmpty()
            val objFile = if (savedPath.isNotBlank()) File(savedPath).takeIf { it.isFile } else null
            dlg.dismiss()
            com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.open(activity, objFile)
        }

        launchSimBtn.setOnClickListener {
            val rep = lastLoopReport ?: return@setOnClickListener
            SenviaGroveObjStudioBridge.deployCompiledAssetToSim(activity.applicationContext, rep.target, rep.finalAsset)
            if (rep.target == CadSimHotSwapTarget.FLIGHT_SIM) {
                SenviaSimulatorsStudioOverlay.sharedFlightEngine.cameraMode = com.senvia.workspace.sims.FlightCameraMode.CHASE_3D
            } else if (rep.target == CadSimHotSwapTarget.DRIVING_SIM) {
                SenviaSimulatorsStudioOverlay.sharedTrackCarEngine.cameraMode = com.senvia.workspace.grove.TrackCameraMode.CHASE_3D
            }
            Toast.makeText(activity, "Loaded '${rep.finalAsset.title}' into ${rep.target.label}", Toast.LENGTH_SHORT).show()
            dlg.dismiss()
            SenviaSimulatorsStudioOverlay.open(activity, initialTab = studioTabForTarget(rep.target))
        }

        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { runBtn ->
            val brief = briefInput.text?.toString()?.trim().orEmpty()
            if (brief.isEmpty()) return@setOnClickListener
            runBtn.isEnabled = false
            outputTv.setTextColor(SenviaUiChrome.ACCENT_GOLD)
            outputTv.text = "Running Phase 3 Closed-Loop Engineering Pipeline (CAB-01 SI Gate -> CAD -> Physics -> Sim Telemetry -> Auto-Refine)..."
            Thread({
                val rep = runDesignTestRefineLoop(activity.applicationContext, brief, maxIterations = 3)
                SenviaSafeUi.runOnUiIfAlive(activity, "SentiaDesignLab#done") {
                    runBtn.isEnabled = true
                    outputTv.setTextColor(SenviaUiChrome.TEXT_ICE)
                    outputTv.text = rep.formatHumanSummary()
                    previewHolder.meshRef = rep.finalAsset.mesh
                    previewHolder.targetLabel = rep.target.label
                    previewHolder.metaLine = "${rep.finalAsset.title} • ${rep.finalAsset.material.name} • ${String.format(Locale.US, "%.1f kg • L/D=%.1f", rep.finalAsset.massKg, rep.finalAsset.maxLiftToDrag)}"
                    previewHolder.invalidate()
                    launchSimBtn.isEnabled = true
                    launchSimBtn.text = "🚀 Launch ${rep.target.label} with '${rep.finalAsset.title}'"
                }
            }, "sentia-design-loop").apply { isDaemon = true; start() }
        }
    }

    /**
     * Interactive 7-D SI CAB-01 Equation & Safety Gate Verifier dialog.
     */
    fun showCab01EquationVerifierDialog(activity: Activity) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFF06161C.toInt())
        }
        val eqInput = EditText(activity).apply {
            typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setText("lift = 0.5 * rho * v^2 * s_wing * cl")
            background = SenviaUiChrome.roundedPanel(0xFF0B232B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
        }
        val resTv = TextView(activity).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
        }
        fun verifyNow() {
            val eq = eqInput.text?.toString()?.trim().orEmpty()
            val out = GroveCab01Gate.validateEngineeringCalculation(eq, "interactive_audit")
            resTv.setTextColor(if (out.passed) Color.parseColor("#34D399") else Color.parseColor("#EF4444"))
            resTv.text = out.summary
        }
        val presetRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val eqPresets = listOf(
            "✈ Lift" to "lift = 0.5 * rho * v^2 * s_wing * cl",
            "🌊 Buoy" to "buoyancy = rho * vol * g",
            "⚙ Stress" to "stress = force / area",
            "🚀 Δv" to "dv = a * t",
            "❌ Mismatch" to "force = mass * vel",
        )
        for ((lbl, eq) in eqPresets) {
            presetRow.addView(Button(activity).apply {
                typeface = tf; textSize = 8.4f; isAllCaps = false; text = lbl; setTextColor(SenviaUiChrome.TEXT_ICE)
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((4 * d).roundToInt(), (5 * d).roundToInt(), (4 * d).roundToInt(), (5 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF0E2A33.toInt(), SenviaUiChrome.BORDER_TEAL, 6f * d, 1)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = (2 * d).roundToInt(); topMargin = (6 * d).roundToInt()
                }
                setOnClickListener { eqInput.setText(eq); verifyNow() }
            })
        }
        col.addView(eqInput)
        col.addView(presetRow)
        col.addView(resTv)
        verifyNow()
        val dlg = AlertDialog.Builder(activity)
            .setTitle("⚖ CAB-01 7-D SI Dimensional Safety Gate")
            .setView(col)
            .setPositiveButton("Verify 7-D SI", null)
            .setNeutralButton("⚙ Open .OBJ Design Lab") { _, _ -> showEngineeringDesignLabDialog(activity) }
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { verifyNow() }
    }
}

/**
 * Deterministic Pre-Dispatch Request Parser & Manager (Stage 135).
 * Parses every incoming Sentia request (both `/slash` commands and plain-English prompts) *before*
 * LLM dispatch to extract intents, execute safe deterministic CAB-01 / CAD / weather / telemetry tools,
 * enrich system context, and route complex engineering prompts to LAN/Web offload when enabled.
 */
object SentiaPreDispatchParser {

    enum class RequestIntent(val badge: String) {
        DIRECT_SLASH_COMMAND("SLASH•CMD"),
        CAD_OBJ_DESIGN_LOOP("CAD•DESIGN"),
        CAB01_DIMENSIONAL_AUDIT("CAB01•SI"),
        WEATHER_SYNOPTIC_CONTROL("WEATHER•NOAA"),
        SIM_TELEMETRY_OR_CORRIDOR("SIM•TEL"),
        GROVE_KNOWLEDGE_QUERY("GROVE•K"),
        SYSTEM_DIAGNOSTICS_OR_SHELL("SYS•PTY"),
        HOMESCREEN_OR_TILES_CONTROL("HOME•TILES"),
        APP_DISCOVERY_OR_LAUNCH("APP•LAUNCH"),
        COMPLEX_ENGINEERING_SYNTHESIS("ENG•OFFLOAD"),
        GENERAL_CHAT("CHAT"),
    }

    data class PreDispatchDecision(
        val originalPrompt: String,
        val normalizedPrompt: String,
        val intent: RequestIntent,
        val routeBadge: String,
        val preferredOffloadTier: String,
        val immediateDeterministicReply: String? = null,
        val enrichedSystemNote: String = "",
        val executedToolsSummary: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("intent", intent.name)
            .put("routeBadge", routeBadge)
            .put("preferredOffloadTier", preferredOffloadTier)
            .put("hasImmediateReply", immediateDeterministicReply != null)
            .put("executedToolsSummary", executedToolsSummary)
    }

    private val designVerbRx = Regex("\\b(?:design|create|build|generate|fabricate|model|sketch)\\b")
    private val designNounRx = Regex("\\b(?:drone|uav|quadcopter|wing|airframe|jet|rov|submarine|mech|lander|capsule|chassis|truck|bike|motocross|obj|mesh|cad|truss|sculpture|hull)\\b")
    private val eqRx = Regex("([A-Za-z][A-Za-z0-9_]*\\s*=\\s*[^\\n;]{2,})")

    fun classifyIntent(rawPrompt: String): RequestIntent {
        val t = rawPrompt.trim()
        val low = t.lowercase(Locale.US)
        return when {
            low.startsWith("/design ") || low.startsWith("/cab01 ") || low == "/telemetry" ||
                low.startsWith("/telemetry ") || low.startsWith("/weather ") ||
                low.startsWith("/world ") || low == "/bundle" || low.startsWith("/bundle ") ||
                low == "/ascii" || low.startsWith("/ascii ") ||
                low == "/inspect" || low.startsWith("/inspect ") ||
                low == "/quadrivium" || low.startsWith("/quadrivium ") ||
                low == "/abstain" || low.startsWith("/abstain ") ||
                low == "/pinout" || low.startsWith("/pinout ") ||
                low == "/cab" || low.startsWith("/cab ") ||
                low == "/circuit" || low.startsWith("/circuit ") ||
                low == "/masters" || low.startsWith("/masters ") ||
                low == "/guard" || low.startsWith("/guard ") ||
                low == "/obd" || low.startsWith("/obd ") ||
                low == "/ps" || low.startsWith("/ps ") ||
                low == "/netstat" || low.startsWith("/netstat ") ||
                low == "/firewall" || low.startsWith("/firewall ") ||
                low == "/term" || low.startsWith("/term ") ||
                low == "/pty" || low.startsWith("/pty ") ||
                low == "/ssh" || low.startsWith("/ssh ") ||
                low == "/tiles" || low.startsWith("/tiles ") ||
                low == "/home" || low.startsWith("/home ") ||
                low == "/apps" || low.startsWith("/apps ") ||
                low.startsWith("/open ") ||
                low == "/netdb" || low.startsWith("/netdb ") ||
                low.startsWith("/whois ") ||
                low == "/peace" ||
                low == "/rammap" || low == "/treemap" || low == "/diskio" || low == "/romforge" ||
                low == "/sim_pause" || low.startsWith("/sim_pause ") ||
                low == "/screen_poll" || low.startsWith("/screen_poll ") ||
                low == "/cam_poll" || low.startsWith("/cam_poll ") ||
                low == "/offload" || low == "/status" -> RequestIntent.DIRECT_SLASH_COMMAND
            (("tea" in low && ("hot" in low || "warm" in low || "cold" in low || "temp" in low || "reheat" in low || "cool" in low || "steam" in low)) ||
                (("hearth" in low || "lantern" in low || "stele" in low || "pond" in low) && ("inspect" in low || "temp" in low || "hot" in low || "mass" in low || "material" in low))) -> RequestIntent.DIRECT_SLASH_COMMAND
            designVerbRx.containsMatchIn(low) && designNounRx.containsMatchIn(low) -> RequestIntent.CAD_OBJ_DESIGN_LOOP
            eqRx.containsMatchIn(t) && (
                "cab01" in low || "cab-01" in low || "verify" in low || "check" in low ||
                    "dimension" in low || "si " in low || low.startsWith("check ")
                ) -> RequestIntent.CAB01_DIMENSIONAL_AUDIT
            Regex("\\b(ps\\s+-[ae]|running processes|list processes|netstat|open sockets|listening ports|firewall status|guard posture|ssh probe)\\b").containsMatchIn(low) ->
                RequestIntent.SYSTEM_DIAGNOSTICS_OR_SHELL
            Regex("\\b(switch|change|set)\\s+(the\\s+)?(home|homescreen|layout|theme|watch\\s*face|form\\s*factor)\\b|\\b(list|show|toggle|tare|zero)\\s+(the\\s+)?(active\\s+)?(tiles|glyphstream|imu|cpu\\s*graph)\\b|\\b(pin|unpin)\\b.*\\b(home|homescreen)\\b").containsMatchIn(low) ->
                RequestIntent.HOMESCREEN_OR_TILES_CONTROL
            Regex("^(open|launch|start)\\s+(the\\s+)?(?!world|source|door|file|tab\\b)[a-z0-9_.\\s-]{2,36}$|\\b(list|show|discover)\\s+(installed\\s+)?apps\\b").containsMatchIn(low) ->
                RequestIntent.APP_DISCOVERY_OR_LAUNCH
            ("weather" in low || "storm" in low || "blizzard" in low || "snow" in low || "noaa" in low) &&
                Regex("\\b(?:set|switch|change|trigger|enable|simulate|make|replay)\\b").containsMatchIn(low) -> RequestIntent.WEATHER_SYNOPTIC_CONTROL
            ("telemetry" in low || "corridor" in low || "transition" in low) &&
                Regex("\\b(?:show|read|check|get|snapshot|open|switch|from)\\b").containsMatchIn(low) -> RequestIntent.SIM_TELEMETRY_OR_CORRIDOR
            low.startsWith("@grove") || "accepted_k" in low || "grove" in low -> RequestIntent.GROVE_KNOWLEDGE_QUERY
            Regex("\\b(?:algorithm|shader|kotlin|python|c\\+\\+|equation|integral|physics|aerodynamic|pid|stress|architecture|refactor|debug|compile)\\b").containsMatchIn(low) ||
                t.length >= 220 -> RequestIntent.COMPLEX_ENGINEERING_SYNTHESIS
            else -> RequestIntent.GENERAL_CHAT
        }
    }

    fun canFulfillWithoutLocalGguf(context: Context, rawPrompt: String): Boolean {
        if (SenviaPhase0Router.isAnyOffloadReady(context)) return true
        return when (classifyIntent(rawPrompt)) {
            RequestIntent.DIRECT_SLASH_COMMAND,
            RequestIntent.CAD_OBJ_DESIGN_LOOP,
            RequestIntent.CAB01_DIMENSIONAL_AUDIT,
            RequestIntent.WEATHER_SYNOPTIC_CONTROL,
            RequestIntent.SIM_TELEMETRY_OR_CORRIDOR,
            RequestIntent.SYSTEM_DIAGNOSTICS_OR_SHELL,
            RequestIntent.HOMESCREEN_OR_TILES_CONTROL,
            RequestIntent.APP_DISCOVERY_OR_LAUNCH,
            -> true
            else -> false
        }
    }

    fun parseAndManageRequest(
        context: Context,
        rawPrompt: String,
        allowSideEffects: Boolean = true,
    ): PreDispatchDecision {
        val clean = rawPrompt.trim()
        val low = clean.lowercase(Locale.US)
        val intent = classifyIntent(clean)
        val offloadAvailable = runCatching { SenviaPhase0Router.isAnyOffloadReady(context) }.getOrDefault(false)

        if (!allowSideEffects) {
            val tier = if (intent == RequestIntent.COMPLEX_ENGINEERING_SYNTHESIS || offloadAvailable) "LAN_OR_WEB" else "AUTO"
            return PreDispatchDecision(clean, clean, intent, intent.badge, tier)
        }

        // 1. Direct slash commands
        if (intent == RequestIntent.DIRECT_SLASH_COMMAND) {
            val slashReply = when {
                low == "/offload" || low == "/status" -> {
                    "🌐 Sentia Offload & Runtime Status\n" +
                        "Active Offload: ${SenviaPhase0Router.activeOffloadSummary(context)}\n" +
                        SenviaPhase0Router.buildStatusJson(context, scanAllLanPorts = false).toString(2)
                }
                !low.startsWith("/") -> {
                    com.senvia.workspace.grove.SenviaWorldObjectRegistry.answerPropertyQuery(clean)
                }
                else -> SentiaEngineeringToolPipeline.tryHandleDirectSlashCommand(context, clean)
            }
            if (slashReply != null) {
                return PreDispatchDecision(
                    originalPrompt = clean,
                    normalizedPrompt = clean,
                    intent = intent,
                    routeBadge = intent.badge,
                    preferredOffloadTier = "DETERMINISTIC",
                    immediateDeterministicReply = slashReply,
                    executedToolsSummary = slashReply.take(260),
                )
            }
        }

        // 2. Natural-language CAD / .obj Engineering Design-Test-Refine request
        if (intent == RequestIntent.CAD_OBJ_DESIGN_LOOP) {
            val rep = SentiaEngineeringToolPipeline.runDesignTestRefineLoop(context, clean, maxIterations = 3)
            val summary = rep.formatHumanSummary()
            return PreDispatchDecision(
                originalPrompt = clean,
                normalizedPrompt = clean,
                intent = intent,
                routeBadge = "PRE•${rep.target.name}",
                preferredOffloadTier = "LAN_OR_WEB",
                immediateDeterministicReply = if (!offloadAvailable) summary else null,
                enrichedSystemNote = "Pre-Dispatch CAD Design Loop ALREADY EXECUTED & SAVED:\n$summary\nExplain the engineering tradeoffs concisely.",
                executedToolsSummary = summary,
            )
        }

        // 3. Natural-language CAB-01 7-D SI equation audit
        if (intent == RequestIntent.CAB01_DIMENSIONAL_AUDIT) {
            val eqMatch = eqRx.find(clean)?.groupValues?.get(1)?.trim().orEmpty()
            val out = GroveCab01Gate.validateEngineeringCalculation(eqMatch, "manual_cab01")
            val msg = "⚖ Pre-Dispatch CAB-01 7-D SI Audit\nEquation: $eqMatch\n${out.summary}"
            return PreDispatchDecision(
                originalPrompt = clean,
                normalizedPrompt = clean,
                intent = intent,
                routeBadge = intent.badge,
                preferredOffloadTier = "AUTO",
                immediateDeterministicReply = if (!offloadAvailable) msg else null,
                enrichedSystemNote = "Pre-Dispatch CAB-01 Gate result:\n$msg",
                executedToolsSummary = msg,
            )
        }

        // 4. Natural-language Weather / NOAA Synoptic control
        if (intent == RequestIntent.WEATHER_SYNOPTIC_CONTROL) {
            val profile = when {
                "blizzard" in low -> "blizzard"
                "snow" in low -> "light_snow"
                "gale" in low || "storm" in low -> "storm_gale"
                "rain" in low -> "rain_shower"
                "clear" in low -> "clear"
                else -> "noaa_replay"
            }
            val wRes = SentiaEngineeringToolPipeline.toolWeatherSetSynopticScenario(
                context,
                JSONObject().put("storm_profile", profile).put("noaa_station", "KBLI"),
            )
            val msg = "🌦 Pre-Dispatch Synoptic Weather Updated (${profile.uppercase(Locale.US)}):\n${wRes.toString(2)}"
            return PreDispatchDecision(
                originalPrompt = clean,
                normalizedPrompt = clean,
                intent = intent,
                routeBadge = intent.badge,
                preferredOffloadTier = "AUTO",
                immediateDeterministicReply = if (!offloadAvailable) msg else null,
                enrichedSystemNote = msg,
                executedToolsSummary = msg,
            )
        }

        // 5. Telemetry or world corridor query
        if (intent == RequestIntent.SIM_TELEMETRY_OR_CORRIDOR) {
            val snap = SentiaEngineeringToolPipeline.toolSimReadTelemetrySnapshot().toString(2)
            val note = "Live Simulator Telemetry Snapshot (Pre-Dispatch):\n${snap.take(1400)}"
            return PreDispatchDecision(
                originalPrompt = clean,
                normalizedPrompt = clean,
                intent = intent,
                routeBadge = intent.badge,
                preferredOffloadTier = "LAN_OR_WEB",
                immediateDeterministicReply = if (!offloadAvailable) "📡 $note" else null,
                enrichedSystemNote = note,
                executedToolsSummary = "Telemetry snapshot captured (${snap.length} chars)",
            )
        }

        // 5b. System diagnostics (`ps -a`, `netstat`, Guard firewall, SSH probe)
        if (intent == RequestIntent.SYSTEM_DIAGNOSTICS_OR_SHELL) {
            val isNet = "netstat" in low || "socket" in low || "port" in low || "firewall" in low || "guard" in low
            val summary = if (isNet) {
                SentiaNavigableBackendAndCreativity.toolSystemProcessAndNetstatInspect(context, JSONObject().put("domain", "netstat")).optString("summary")
            } else if ("ssh" in low) {
                val target = Regex("[A-Za-z0-9_.-]+@[A-Za-z0-9_.:-]+").find(clean)?.value ?: "127.0.0.1:22"
                SentiaNavigableBackendAndCreativity.toolTerminalPtyAndSsh(context, JSONObject().put("mode", "ssh_probe").put("target", target)).optString("summary")
            } else {
                SentiaNavigableBackendAndCreativity.toolSystemProcessAndNetstatInspect(context, JSONObject().put("domain", "ps")).optString("summary")
            }
            return PreDispatchDecision(
                originalPrompt = clean,
                normalizedPrompt = clean,
                intent = intent,
                routeBadge = intent.badge,
                preferredOffloadTier = "DETERMINISTIC",
                immediateDeterministicReply = if (!offloadAvailable) summary else null,
                enrichedSystemNote = summary.take(1500),
                executedToolsSummary = summary.take(260),
            )
        }

        // 5c. Active Canopy tiles & Homescreen controls
        if (intent == RequestIntent.HOMESCREEN_OR_TILES_CONTROL) {
            val summary = when {
                "glyphstream" in low -> SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(context, JSONObject().put("domain", "tiles").put("action", "glyphstream")).optString("summary")
                "imu" in low || "tare" in low -> SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(context, JSONObject().put("domain", "tiles").put("action", "zero_imu")).optString("summary")
                "cpu" in low && "graph" in low -> SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(context, JSONObject().put("domain", "tiles").put("action", "cpu_mode")).optString("summary")
                "tile" in low -> SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(context, JSONObject().put("domain", "tiles").put("action", "list")).optString("summary")
                else -> SentiaNavigableBackendAndCreativity.toolHomescreenAndTilesControl(context, JSONObject().put("domain", "home").put("action", "status")).optString("summary")
            }
            return PreDispatchDecision(
                originalPrompt = clean,
                normalizedPrompt = clean,
                intent = intent,
                routeBadge = intent.badge,
                preferredOffloadTier = "DETERMINISTIC",
                immediateDeterministicReply = if (!offloadAvailable) summary else null,
                enrichedSystemNote = summary.take(1200),
                executedToolsSummary = summary.take(260),
            )
        }

        // 5d. App & Studio discovery / launch
        if (intent == RequestIntent.APP_DISCOVERY_OR_LAUNCH) {
            val isList = Regex("\\b(list|show|discover)\\b").containsMatchIn(low)
            val summary = if (isList) {
                SentiaNavigableBackendAndCreativity.toolAppsDiscoverAndLaunch(context, JSONObject().put("action", "discover")).optString("summary")
            } else {
                val target = clean.replace(Regex("^(open|launch|start)\\s+(the\\s+)?(app\\s+|studio\\s+)?", RegexOption.IGNORE_CASE), "").trim()
                SentiaNavigableBackendAndCreativity.toolAppsDiscoverAndLaunch(context, JSONObject().put("action", "open").put("query", target)).optString("summary")
            }
            return PreDispatchDecision(
                originalPrompt = clean,
                normalizedPrompt = clean,
                intent = intent,
                routeBadge = intent.badge,
                preferredOffloadTier = "DETERMINISTIC",
                immediateDeterministicReply = summary,
                enrichedSystemNote = summary,
                executedToolsSummary = summary.take(260),
            )
        }

        // 6. Standard / complex reasoning routing hint
        val tier = if (intent == RequestIntent.COMPLEX_ENGINEERING_SYNTHESIS) "LAN_OR_WEB" else "AUTO"
        return PreDispatchDecision(
            originalPrompt = clean,
            normalizedPrompt = clean,
            intent = intent,
            routeBadge = intent.badge,
            preferredOffloadTier = tier,
            enrichedSystemNote = "Pre-Dispatch Route: ${intent.badge} | OffloadTier=$tier",
        )
    }
}
