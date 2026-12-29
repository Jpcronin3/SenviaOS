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
import com.senvia.workspace.config.SenviaAppVersion

/**
 * Instructable Backend Instruction Layer & Grounded Creative Expression Engine for Sentia (`v1.8.5`).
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
        appendLine("=== SENVIAOS ${SenviaAppVersion.bannerTag(context).uppercase(Locale.US)} NAVIGABLE & INSTRUCTABLE BACKEND ===")
        appendLine("1. Epistemic Non-Assumption Rule: If uncertain, state UNDETERMINED_ABSTAIN. Never invent sensor values, toggle unmapped GPIO/PWM pins, or trust single-source OpenLibre OER without a primary witness.")
        appendLine("2. Self-Discovery: Call `epistemic_self_discover` to answer Who Am I / Where Am I / What Could I Do safely (passive read-only, includes sub-480p displays 16x2..480x320 & Cell Phone Robot safety manifest).")
        appendLine("3. Predicate Timelines & Contexts: Call `library_query_predicate_timeline(query,domain)` to retrieve cross-referenced Ethics, Psychology, History, Talos, Aesop, Glass, Chemistry, and Backyard Ecology facts framed across multiple contexts.")
        appendLine("4. Navigation & Commands: Routes = ${SenviaQuickNavAndAdbStream.CANONICAL_ROUTES.joinToString(", ") { it.first }}. Call `system_navigate_or_command(route,cmd)`.")
        appendLine("5. CAD Drawings + CAB-01: Call `cad_sketch_profile_to_3d(title,mode,material_id,scale_meters)` or `cad_audit_active_drawing(scale_meters)` for watertightness, 4-View mm bounds & 7-D SI checks.")
        appendLine("6. Creative Expression (label output CREATIVE_SYNTHESIS): Call `creative_compose_expression(medium,theme,mood,tempo_bpm)` for `midi_motif`, `cad_sculpture`, `ascii_fable`, or `oled_128x64_face`.")
        appendLine("7. Abstain Orientation & Pinouts: Call `epistemic_propose_and_orient(board_id,domain,topology,attested)` for explicit UNDETERMINED_ABSTAIN checklists and 6 hardware pinout profiles (Uno/Nano, Mega2560, ESP32, RP2040, RPi 40-pin, Bus Ref).")
        appendLine("8. Multi-Level CAB Assemblies: Call `cab_generative_assembly_walkthrough(archetype,explode01,refine_mode)` to choose L0..L4 hierarchy depth, synthesize disjoint parts, BOM CSV, Op 10..Op N manufacture plan & CAB-01 audit.")
        appendLine("9. Circuit Design & Callouts: Call `circuit_design_and_callout(template_id,inject_fault)` for DC MNA solve, IPC-2221 trace width, ERC/DFM checks, callouts ①..⑧, BOM/CPL/Netlist & 3D PCB handoff.")
        appendLine("10. Masters of Arts & Sciences, Engineering & Design: Call `masters_academy_guide(pillar_num)` to browse all 7 discipline pillars linking classics directly to live studios.")
        appendLine("11. Composite Image → Textures/CAD/CAB: Call `composite_image_to_cab_cad_workflow(image_path_or_preset,layout_mode,material_id,envelope_mm,emboss_mm,explode01)` to convert Solid Diffusion/CGI/local images into 4-layer textures, watertight embossed CAD meshes, and CAB-01 multi-part assemblies.")
        appendLine("12. Senvia Stylus Studio (SSD-001): Call `stylus_studio_compose_document(exercise_id,title,substrate)` to generate portable `.senvia-ink.json` + `.svg` technical diagrams, geometry studies, or calligraphic broadsheets without altering user raw ink files.")
        appendLine("13. Integrated Core Packages & Keep/Drive Classifier: Call `integrated_core_verify_or_ingest(action,target_dir)` (`verify` or `keep_scan`) to audit TVM/VISA, Shinbashira Kuramoto damper, TLA+ allocator, SNV_SFS extents, SpectralALU, and offline Keep/Drive exports (refusing superseded binaries and UNDETERMINED_ABSTAIN notes).")
        appendLine("14. Sentia Triad State Space & World Atlas Lineage: Call `world_atlas_and_statespace_inspect(action,param)` (`mind_status`, `mind_scenario`, `atlas_status`, or `atlas_lineage`) to inspect the formal 3-component ENV[6D]/USER[10D]/SYS[6D] state space, run self-test scenarios, or query the 18-biome World Atlas and 16-node Simple-Machines-to-One-World lexical DAG.")
        appendLine("15. Braille, USB/HID/Parallel/BT Peripherals & Worth-Saying Gate: Call `braille_and_advisement_bridge(action,text,mode,posture,topic,tier,confidence)` (`status`, `translate`, `eval`) to translate UEB Grade 1/2, 8-dot .BRF, or Intl Braille, inspect attached peripherals, and evaluate whether proactive advice/TTS is worth speaking.")
        appendLine("16. Terminal, Native POSIX PTY & SSH Bridge: Call `terminal_pty_and_ssh(mode,command,target,session_id,rows,cols,timeout_ms)` (`pty_exec`, `pty_open`, `pty_send`, `pty_read`, `pty_resize`, `pty_signal`, `pty_close`, `pty_list`, `ssh_probe`, `ssh_exec`, `ssh_bookmarks`). All commands pass safety audit; SSH honestly reports `[NO_LOCAL_SSH_BINARY]` or `[CLUSTER_MESH_8105_BRIDGE]` when OpenSSH is absent.")
        appendLine("17. Process (`ps -a`) & Netstat/Firewall Diagnostics: Call `system_process_and_netstat_inspect(domain,action,filter,include_threads)` (`ps` or `netstat`/`firewall`; actions `status`, `posture`, `diagnose`, `eval`, `allow`, `deny`). Note Android SELinux UID-scoped `ps` bounds.")
        appendLine("18. Active Canopy Tiles & Homescreen Control: Call `homescreen_and_tiles_control(domain,action,target)` (`tiles`: `list`, `trigger`, `glyphstream`, `cpu_mode`, `zero_imu`, `core`, `reload`; `home`: `status`, `layout`, `theme`, `form_factor`, `watch_face`, `nature`, `soft_specs`, `pin`, `unpin`, `move_pinned`, `reset_pinned`, `altar_note`).")
        appendLine("19. Installed Apps & Studio Launcher: Call `apps_discover_and_launch(action,query)` (`discover` or `open`) across all SenviaOS canonical routes and launchable Android apps.")
        appendLine("20. SQLite Network DB & WHOIS (LLM-Independent): Call `network_sql_and_whois_inspect(action,param)` (`status`, `poll`, `inspect`, `types`, `list`, `packets`, `whois`, `auto`, `prune`).")
        appendLine("21. Alpheu Vision Poller, Sim Pause & Inner Peace: Call `vision_poller_and_inner_peace_control(action,param)` (`peace`, `screen_shot`, `screen_auto`, `cam_shot`, `cam_auto`, `sim_pause`).")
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
        arr.put(
            JSONObject()
                .put("name", "epistemic_propose_and_orient")
                .put("description", "Guide an UNDETERMINED_ABSTAIN case through explicit orientation steps, common MCU pin assignment profiles, and bench attestation CRC-16.")
                .put("parameters", JSONObject()
                    .put("board_id", "arduino_uno_nano_5v|arduino_mega2560_5v|esp32_devkitc_3v3|rp2040_pico_3v3|rpi_40pin_3v3|peripheral_bus_reference")
                    .put("domain", "MCU_PIN_MAP|ROBOT_POSE|POWER_BUDGET|SENSOR_BUS|ACTUATION_LIMIT optional")
                    .put("attested", "boolean optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "cab_generative_assembly_walkthrough")
                .put("description", "Decide generative hierarchy depth (L0..L4), synthesize multi-component disjoint CAD assembly, BOM CSV, Op 10..Op N manufacture plan, and optional Rev B refinement.")
                .put("parameters", JSONObject()
                    .put("archetype", "monolithic_gusset_bracket|sealed_sensor_node|stewardship_optical_lantern|cell_phone_robot_rover|micro_hydro_pelton_unit")
                    .put("explode01", "number optional (0..1)")
                    .put("refine_mode", "lightweight|reinforce|isolation optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "circuit_design_and_callout")
                .put("description", "Load a circuit template, solve DC Modified Nodal Analysis (MNA), compute IPC-2221 trace width, audit ERC/DFM faults, and emit numbered manufacturing callouts (1..8).")
                .put("parameters", JSONObject()
                    .put("template_id", "cellbot_power_and_estop|solar_lantern_charge_led|engine_ear_preamp_filter|obd_can_kline_interface")
                    .put("inject_fault", "boolean optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "masters_academy_guide")
                .put("description", "Return the 7-pillar Masters of Arts and Sciences, Engineering and Design curriculum (or one specific pillar 1..7) linked to live SenviaOS studios.")
                .put("parameters", JSONObject().put("pillar_num", "integer optional (1..7)")),
        )
        arr.put(
            JSONObject()
                .put("name", "composite_image_to_cab_cad_workflow")
                .put("description", "Process a Solid Diffusion, CGI, local image, or preset into composite Albedo/Height/Normal/Mask textures, a watertight embossed CAD mesh, and a CAB-01 multi-part assembly.")
                .put("parameters", JSONObject()
                    .put("image_path_or_preset", "indian_temple_lotus_frieze|ellora_elephants_and_pilasters|meghalaya_living_root_truss|savanna_acacia_sun_relief|solid_diffusion_gear_housing|absolute_path")
                    .put("layout_mode", "planar_frieze|cylindrical_column|solid_shell optional")
                    .put("material_id", "mat:basalt|mat:limestone|mat:6061|mat:c360|mat:cedar optional")
                    .put("envelope_mm", "number optional")
                    .put("emboss_mm", "number optional")
                    .put("explode01", "number optional (0..1)")),
        )
        arr.put(
            JSONObject()
                .put("name", "stylus_studio_compose_document")
                .put("description", "Compose a portable senvia.stylus.document.v1 (.senvia-ink.json + .svg) diagram, geometry exercise, or calligraphic broadsheet inside Senvia Stylus Studio (SSD-001).")
                .put("parameters", JSONObject()
                    .put("exercise_id", "euclidean_perpendicular_bisector|golden_ratio_fibonacci_spiral|reed_qalam_flax_manuscript|woodblock_movable_type_broadsheet")
                    .put("title", "string optional")
                    .put("substrate", "ark_dark|flax_rag|nile_papyrus|mulberry_xuan optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "integrated_core_verify_or_ingest")
                .put("description", "Verify SenviaOS integrated core subsystems (TVM/VISA, Shinbashira Kuramoto damper, TLA+ allocator, SNV_SFS extents, SpectralALU) or classify offline Google Keep/Drive exports.")
                .put("parameters", JSONObject()
                    .put("action", "verify|keep_scan|ram_sfs_status|ram_sfs_bench|ram_sfs_trim")
                    .put("target_dir", "string optional local directory path")),
        )
        arr.put(
            JSONObject()
                .put("name", "world_atlas_and_statespace_inspect")
                .put("description", "Inspect Sentia's formal 3-component Triad State Space (ENV[6D], USER[10D], SYS[6D]), inject a deterministic self-test scenario, or query the World Atlas & Simple-Machines-to-One-World prerequisite lexical DAG.")
                .put("parameters", JSONObject()
                    .put("action", "mind_status|mind_scenario|atlas_status|atlas_lineage")
                    .put("param", "string optional scenario id or lineage track")),
        )
        arr.put(
            JSONObject()
                .put("name", "braille_and_advisement_bridge")
                .put("description", "Translate text to/from UEB Grade 1/2, 8-dot .BRF, or Intl Braille, probe USB/HID/Parallel/BT peripherals, or evaluate whether a proactive utterance is worth saying.")
                .put("parameters", JSONObject()
                    .put("action", "status|translate|eval")
                    .put("text", "string optional")
                    .put("mode", "grade1|grade2|brf8|intl optional")
                    .put("posture", "silent|minimal|blind_nav|socratic optional")
                    .put("topic", "string optional")
                    .put("tier", "SAFETY_CRITICAL|USER_INVITED|NAVIGATION_ORIENTATION|PROACTIVE_ADVICE_OFFER|AMBIENT_TRIVIA optional")
                    .put("confidence", "number optional (0..1)")),
        )
        arr.put(
            JSONObject()
                .put("name", "terminal_pty_and_ssh")
                .put("description", "Run audited shell commands in native POSIX PTY (`libsenviapty.so`), manage interactive PTY sessions, or probe/bridge SSH hosts (Tier 1 OpenSSH PTY, Tier 2 LAN Cluster :8105, Tier 3 RFC-4253 probe).")
                .put("parameters", JSONObject()
                    .put("mode", "pty_exec|pty_open|pty_send|pty_read|pty_resize|pty_signal|pty_close|pty_list|ssh_probe|ssh_exec|ssh_bookmarks")
                    .put("command", "string optional")
                    .put("target", "string optional user@host[:port]")
                    .put("session_id", "string optional")
                    .put("rows", "integer optional")
                    .put("cols", "integer optional")
                    .put("timeout_ms", "integer optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "system_process_and_netstat_inspect")
                .put("description", "Inspect `ps -a` / `/proc` processes and threads, inspect `netstat` sockets/listeners/interfaces, or query/update Guard Firewall posture and canonical port rules.")
                .put("parameters", JSONObject()
                    .put("domain", "ps|netstat|firewall")
                    .put("action", "status|posture|diagnose|eval|allow|deny optional")
                    .put("filter", "string optional filter or parameter")
                    .put("include_threads", "boolean optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "homescreen_and_tiles_control")
                .put("description", "Inspect or control active Living Canopy tiles (glyphstream, cpu_mode, zero_imu, core, trigger, reload) and homescreen layout, theme, form factor, watch face, nature modifier, pinned apps, and Steward Altar notes.")
                .put("parameters", JSONObject()
                    .put("domain", "tiles|home")
                    .put("action", "status|list|trigger|glyphstream|cpu_mode|zero_imu|core|reload|layout|theme|form_factor|watch_face|nature|soft_specs|pin|unpin|move_pinned|reset_pinned|altar_note")
                    .put("target", "string optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "apps_discover_and_launch")
                .put("description", "Discover installed launchable Android apps and SenviaOS studios, or open/launch the best matching app or canonical studio route.")
                .put("parameters", JSONObject()
                    .put("action", "discover|open")
                    .put("query", "string optional")),
        )
        arr.put(
            JSONObject()
                .put("name", "network_sql_and_whois_inspect")
                .put("description", "Poll, classify, sort, inspect packets, and query offline/port-43 WHOIS in SenviaOS's SQLite network intelligence database (`senvia_network_intel.db`, zero LLM dependency).")
                .put("parameters", JSONObject()
                    .put("action", "status|poll|inspect|types|list|packets|whois|auto|prune")
                    .put("param", "string optional ip/type/seconds")),
        )
        arr.put(
            JSONObject()
                .put("name", "vision_poller_and_inner_peace_control")
                .put("description", "Run deterministic Inner Peace awareness report, toggle global 0-Hz simulation pause, or trigger/schedule compact screenshot or Camera2 burst polling into Alpheu Vision.")
                .put("parameters", JSONObject()
                    .put("action", "peace|screen_shot|screen_auto|cam_shot|cam_auto|sim_pause")
                    .put("param", "string optional on|off|toggle|seconds")),
        )
        arr.put(
            JSONObject()
                .put("name", "inspect_ram_disk_and_rom_forge")
                .put("description", "Inspect live CPU cluster clocks, Disk Read/Write I/O (/proc/self/io), WinDirStat Mind/RAM & Filespace treemap breakdown, or Project Treble / Custom ROM Forge topology.")
                .put("parameters", JSONObject()
                    .put("domain", "ram|treemap|disk_io|rom_forge")),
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

    fun toolEpistemicProposeAndOrient(args: JSONObject): JSONObject {
        val boardId = args.optString("board_id", "esp32_devkitc_3v3").trim().ifBlank { "esp32_devkitc_3v3" }
        val attested = args.optBoolean("attested", false)
        val bp = com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.findBoardProfile(boardId)
        val bundle = com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.buildProposition(
            boardId = bp.id,
            driverTopology = com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.DRIVER_TOPOLOGIES.first(),
            checks = List(com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.DEFAULT_CHECKLIST_ITEMS.size) { attested },
        )
        return JSONObject()
            .put("ok", true)
            .put("tool", "epistemic_propose_and_orient")
            .put("boardId", bp.id)
            .put("stage", bundle.stage.badge)
            .put("crc16", bundle.verifiedPinMapCrc16)
            .put("pinCount", bp.assignments.size)
            .put("summary", bundle.formatMarkdownSummary())
    }

    fun toolCabGenerativeAssemblyWalkthrough(context: Context, args: JSONObject): JSONObject {
        val arch = args.optString("archetype", "cell_phone_robot_rover").trim().ifBlank { "cell_phone_robot_rover" }
        val explode = args.optDouble("explode01", 0.08).toFloat().coerceIn(0f, 1f)
        val refine = args.optString("refine_mode", "").trim()
        val brief = com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.defaultBriefForArchetype(arch)
        var asm = com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(brief, explode01 = explode, context = context)
        if (refine.isNotEmpty()) {
            asm = com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.refineAssembly(asm, refine, context = context)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "cab_generative_assembly_walkthrough")
            .put("level", asm.hierarchyLevel.code)
            .put("revision", asm.revisionTag)
            .put("parts", asm.components.size)
            .put("massKg", asm.estimatedTotalMassKg.toDouble())
            .put("cab01Passed", asm.cab01Audit.cab01Passed)
            .put("summary", "${asm.levelRationale}\nRev=${asm.revisionTag} | ${asm.components.size} parts | ${String.format(Locale.US, "%.3f kg", asm.estimatedTotalMassKg)} | CAB-01=${asm.cab01Audit.cab01Passed}\n${asm.manufacturePlanMd.take(900)}")
    }

    fun toolCircuitDesignAndCallout(args: JSONObject): JSONObject {
        val tpl = args.optString("template_id", "cellbot_power_and_estop").trim().ifBlank { "cellbot_power_and_estop" }
        val inject = args.optBoolean("inject_fault", false)
        var design = com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab.loadTemplate(tpl)
        if (inject) design = com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab.injectDemoFault(design)
        val rep = com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab.solveCircuitAndAuditErc(design)
        return JSONObject()
            .put("ok", true)
            .put("tool", "circuit_design_and_callout")
            .put("boardId", design.id)
            .put("ercPassed", rep.ercPassed)
            .put("ercViolationCount", rep.ercViolations.size)
            .put("traceWidthMm", rep.ipc2221TraceWidthMm.toDouble())
            .put("calloutCount", rep.callouts.size)
            .put("summary", rep.formatReportText())
    }

    fun toolMastersAcademyGuide(args: JSONObject): JSONObject {
        val num = args.optInt("pillar_num", 0)
        val list = if (num in 1..7) {
            com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy.PILLARS.filter { it.pillarNum == num }
        } else {
            com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy.PILLARS
        }
        val txt = buildString {
            appendLine("🏛 Masters of Arts and Sciences, Engineering and Design (${list.size} pillar${if (list.size == 1) "" else "s"}):")
            for (p in list) {
                appendLine("${p.pillarNum}. [${p.disciplineBadge}] ${p.title} — ${p.mastersLineage}")
                appendLine("   Principle: ${p.corePrinciple}")
                appendLine("   Capstone → route '${p.targetRoute}': ${p.capstoneExercise}")
            }
        }.trim()
        return JSONObject()
            .put("ok", true)
            .put("tool", "masters_academy_guide")
            .put("pillarCount", list.size)
            .put("summary", txt)
    }

    fun toolCompositeImageToCabCadWorkflow(context: Context, args: JSONObject): JSONObject {
        val src = args.optString("image_path_or_preset", "indian_temple_lotus_frieze").trim().ifBlank { "indian_temple_lotus_frieze" }
        val mode = com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.CompositeEmbossLayoutMode.fromId(
            args.optString("layout_mode", "planar_frieze"),
        )
        val matId = args.optString("material_id", "mat:basalt").trim().ifBlank { "mat:basalt" }
        val envMm = args.optDouble("envelope_mm", 480.0).toFloat().coerceIn(100f, 12000f)
        val embMm = args.optDouble("emboss_mm", 48.0).toFloat().coerceIn(8f, 400f)
        val exp = args.optDouble("explode01", 0.08).toFloat().coerceIn(0f, 1f)
        val res = com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.processCompositeImageWorkflow(
            sourcePathOrPreset = src,
            layoutMode = mode,
            materialId = matId,
            envelopeMm = envMm,
            embossMm = embMm,
            explode01 = exp,
            context = context,
            applyToGrove = false,
        )
        return JSONObject()
            .put("ok", true)
            .put("tool", "composite_image_to_cab_cad_workflow")
            .put("title", res.channels.title)
            .put("layoutMode", res.layoutMode.id)
            .put("triangles", res.cadMesh.triangleCount)
            .put("parts", res.cabAssembly.components.size)
            .put("watertight", res.cabAssembly.cab01Audit.watertight)
            .put("cab01Passed", res.cabAssembly.cab01Audit.cab01Passed)
            .put("summary", res.summaryMd)
    }

    fun toolStylusStudioComposeDocument(context: Context, args: JSONObject): JSONObject {
        val exId = args.optString("exercise_id", "reed_qalam_flax_manuscript").trim().ifBlank { "reed_qalam_flax_manuscript" }
        val customTitle = args.optString("title", "").trim()
        val subId = args.optString("substrate", "").trim().lowercase(Locale.US)
        val sess = com.senvia.workspace.stylus.StylusDocumentSession(
            docId = "sentia_${exId}_${System.currentTimeMillis() % 10000L}",
            title = customTitle.ifBlank { exId },
        )
        com.senvia.workspace.stylus.DefaultStylusGroveAdapter.loadCurriculumExercise(sess, exId)
        if (customTitle.isNotBlank()) sess.title = customTitle
        val subMatch = com.senvia.workspace.stylus.StylusPaperSubstrate.values().firstOrNull { it.id == subId }
        if (subMatch != null) sess.substrate = subMatch
        val (inkF, svgF) = com.senvia.workspace.stylus.DefaultStylusGroveAdapter.saveDocumentFiles(context, sess)
        return JSONObject()
            .put("ok", true)
            .put("tool", "stylus_studio_compose_document")
            .put("schema", com.senvia.workspace.stylus.StylusDocumentCodec.SCHEMA_VERSION)
            .put("label", "CREATIVE_SYNTHESIS")
            .put("title", sess.title)
            .put("strokes", sess.totalStrokeCount())
            .put("entities", sess.totalEntityCount())
            .put("inkPath", inkF?.absolutePath ?: "")
            .put("svgPath", svgF?.absolutePath ?: "")
    }

    fun toolIntegratedCoreVerifyOrIngest(context: Context, args: JSONObject): JSONObject {
        val action = args.optString("action", "verify").trim().lowercase(Locale.US)
        val targetDir = args.optString("target_dir", "").trim()
        val rawJson = when (action) {
            "keep_scan" -> {
                val dirs = if (targetDir.isNotBlank()) listOf(java.io.File(targetDir))
                else com.senvia.workspace.core.SenviaIntegratedCorePackages.defaultKeepScanDirs(context)
                com.senvia.workspace.core.SenviaIntegratedCorePackages.SenviaKeepAndDrivePackageIngestor.scanReportJson(dirs)
            }
            "ram_sfs_status" -> com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.statusJson(includeNativeBench = false)
            "ram_sfs_bench" -> com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.statusJson(includeNativeBench = true)
            "ram_sfs_trim" -> {
                val n = com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.trimForMemoryPressure(
                    com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(context), emptySet(),
                )
                "{\"ok\":true,\"trimmed\":$n,\"status\":${com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.statusJson(false)}}"
            }
            else -> com.senvia.workspace.core.SenviaIntegratedCorePackages.runAllAudits(includeJni = true).toJsonString()
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "integrated_core_verify_or_ingest")
            .put("action", action)
            .put("report", rawJson)
    }

    fun toolWorldAtlasAndStateSpaceInspect(context: Context, args: JSONObject): JSONObject {
        val action = args.optString("action", "mind_status").trim().lowercase(Locale.US)
        val param = args.optString("param", "").trim()
        val rawJson = when (action) {
            "mind_scenario" -> com.senvia.workspace.audio.SentiaTriadStateSpaceEngine.applyScenario(param.ifBlank { "live_auto" }).toJson()
            "atlas_status" -> com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.formatCompactStatusJson()
            "atlas_lineage" -> com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.formatLineageDigestJson(param)
            else -> com.senvia.workspace.audio.SentiaTriadStateSpaceEngine.captureSnapshot(context, 0.35f).toJson()
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "world_atlas_and_statespace_inspect")
            .put("action", action)
            .put("report", rawJson)
    }

    fun toolBrailleAndAdvisementBridge(context: Context, args: JSONObject): JSONObject {
        val action = args.optString("action", "status").trim().lowercase(Locale.US)
        val postureArg = args.optString("posture", "").trim()
        if (postureArg.isNotEmpty()) {
            com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.activePosture =
                com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementPosture.fromId(postureArg)
        }
        return when (action) {
            "translate" -> {
                val txt = args.optString("text", "")
                val mode = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.BrailleGradeMode.fromId(args.optString("mode", "grade2"))
                val cells = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.translateToBrailleCells(txt, mode)
                JSONObject()
                    .put("ok", true)
                    .put("tool", "braille_and_advisement_bridge")
                    .put("mode", mode.id)
                    .put("unicode", com.senvia.workspace.hardware.SenviaBrailleTranslationCore.cellsToUnicodeString(cells))
                    .put("brf", com.senvia.workspace.hardware.SenviaBrailleTranslationCore.translateToBrfAscii(txt))
                    .put("reverse", com.senvia.workspace.hardware.SenviaBrailleTranslationCore.translateFromBrailleCells(cells, mode))
            }
            "eval" -> {
                val txt = args.optString("text", "Need guidance?")
                val topic = args.optString("topic", "sentia_advice")
                val tier = runCatching {
                    com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.valueOf(args.optString("tier", "PROACTIVE_ADVICE_OFFER").uppercase(Locale.US))
                }.getOrDefault(com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER)
                val conf = args.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f)
                val dec = com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.deliverCandidate(
                    context = context,
                    candidate = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(topic, tier, txt, txt, 0.85f, conf, 0.68f),
                )
                JSONObject()
                    .put("ok", true)
                    .put("tool", "braille_and_advisement_bridge")
                    .put("verdict", dec.verdict.name)
                    .put("braille40", dec.braillePayload40)
                    .put("rationale", dec.rationale)
            }
            else -> JSONObject()
                .put("ok", true)
                .put("tool", "braille_and_advisement_bridge")
                .put("report", com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.statusJsonString(context))
        }
    }

    fun toolTerminalPtyAndSsh(context: Context, args: JSONObject): JSONObject {
        val mode = args.optString("mode", "pty_exec").trim().lowercase(Locale.US)
        val cmd = args.optString("command", "").trim()
        val target = args.optString("target", "").trim()
        val sid = args.optString("session_id", "").trim()
        val rows = args.optInt("rows", 24)
        val cols = args.optInt("cols", 80)
        val timeoutMs = args.optLong("timeout_ms", 8_000L)
        val bridge = com.senvia.workspace.terminal.SentiaTerminalPtyAndSshBridge
        val summary = when (mode) {
            "pty_open" -> bridge.ptySessionOpen(context, cmd.ifBlank { "/system/bin/sh" }, rows, cols)
            "pty_send" -> bridge.ptySessionSend(sid, cmd, appendNewline = true)
            "pty_read" -> bridge.ptySessionRead(sid, clear = false)
            "pty_resize" -> bridge.ptySessionResize(sid, rows, cols)
            "pty_signal" -> bridge.ptySessionSignal(sid, cmd.ifBlank { "SIGINT" })
            "pty_close" -> bridge.ptySessionClose(sid)
            "pty_list" -> bridge.ptySessionListSummary()
            "ssh_probe" -> bridge.probeSshServer(context, target.ifBlank { cmd })
            "ssh_exec" -> bridge.sshExecuteOrBridge(context, target, cmd, timeoutMs)
            "ssh_bookmarks" -> {
                val bms = bridge.listSshBookmarks(context)
                if (bms.isEmpty()) "No saved SSH host bookmarks." else "Saved SSH hosts (no passwords):\n" + bms.joinToString("\n") { "• $it" }
            }
            else -> {
                val res = bridge.execInNativePty(context, cmd.ifBlank { "uname -a && id" }, rows = rows, cols = cols, timeoutMs = timeoutMs)
                "[${res.backend} exit=${res.exitCode} ${res.durationMs}ms ${res.safetyNote}]\n${res.output}"
            }
        }
        return JSONObject()
            .put("ok", !summary.startsWith("[COMMAND_BLOCKED]") && !summary.startsWith("[INVALID_"))
            .put("tool", "terminal_pty_and_ssh")
            .put("mode", mode)
            .put("summary", summary)
    }

    fun toolSystemProcessAndNetstatInspect(context: Context, args: JSONObject): JSONObject {
        val domain = args.optString("domain", "ps").trim().lowercase(Locale.US)
        val action = args.optString("action", "status").trim().lowercase(Locale.US)
        val filter = args.optString("filter", "").trim()
        val threads = args.optBoolean("include_threads", false)
        val bridge = com.senvia.workspace.terminal.SentiaTerminalPtyAndSshBridge
        val summary = if (domain == "netstat" || domain == "firewall" || domain == "guard" || domain == "ss") {
            bridge.inspectAndControlFirewallNetstat(context, action, filter)
        } else {
            bridge.inspectProcessesPsAll(context, filter, threads)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "system_process_and_netstat_inspect")
            .put("domain", domain)
            .put("summary", summary)
    }

    fun toolHomescreenAndTilesControl(context: Context, args: JSONObject): JSONObject {
        val domain = args.optString("domain", "home").trim().lowercase(Locale.US)
        val action = args.optString("action", "status").trim().lowercase(Locale.US)
        val target = args.optString("target", "").trim()
        val ctrl = com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController
        val summary = if (domain == "tiles" || domain == "tile") {
            ctrl.controlActiveTile(context, action, target)
        } else {
            ctrl.controlHomescreen(context, action, target)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "homescreen_and_tiles_control")
            .put("domain", domain)
            .put("action", action)
            .put("summary", summary)
    }

    fun toolAppsDiscoverAndLaunch(context: Context, args: JSONObject): JSONObject {
        val action = args.optString("action", "discover").trim().lowercase(Locale.US)
        val query = args.optString("query", "").trim()
        val ctrl = com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController
        return if (action == "open" || action == "launch") {
            val res = ctrl.openAppOrStudio(context, query)
            JSONObject()
                .put("ok", res.startsWith("OPENED_") || res.startsWith("LAUNCHED_"))
                .put("tool", "apps_discover_and_launch")
                .put("action", "open")
                .put("summary", res)
        } else {
            val list = ctrl.discoverAppsAndStudios(context, query)
            val txt = buildString {
                appendLine("Found ${list.size} app/studio candidate(s)${if (query.isNotBlank()) " matching '$query'" else ""}:")
                for (c in list.take(35)) {
                    appendLine("• [${c.kind}] ${c.label} -> ${c.routeOrPackage}")
                }
                if (list.size > 35) appendLine("... (+${list.size - 35} more)")
            }.trimEnd()
            JSONObject()
                .put("ok", true)
                .put("tool", "apps_discover_and_launch")
                .put("action", "discover")
                .put("count", list.size)
                .put("summary", txt)
        }
    }

    fun toolNetworkSqlAndWhoisInspect(context: Context, args: JSONObject): JSONObject {
        val act = args.optString("action", "status").trim().lowercase(Locale.US)
        val param = args.optString("param", "").trim()
        val eng = com.senvia.workspace.firewall.SenviaNetworkSqlAndWhoisEngine
        val summary = when (act) {
            "poll" -> eng.pollNetworkSnapshotOnce(context, runOccasionalDeepInspect = false)
            "inspect" -> eng.pollNetworkSnapshotOnce(context, runOccasionalDeepInspect = true)
            "list" -> {
                val flows = eng.queryTrackedFlows(context, param, "type", 40)
                if (flows.isEmpty()) "No tracked flows yet. Run action='poll'."
                else flows.joinToString("\n") { "${it.trafficType.badge} ${it.appLabel} ${it.protocol}:${it.remotePort} [R${it.riskScore}] ${it.whoisOrg} | ${it.purpose}" }
            }
            "packets" -> {
                val pkts = eng.queryRecentPacketInspections(context, 15)
                if (pkts.isEmpty()) "No occasional packet inspections logged yet."
                else pkts.joinToString("\n") { "${it.protocol} ${it.dstEp} (${it.pktLen}B) ${it.flagsOrHint} | ${it.payloadHint}" }
            }
            "whois" -> {
                val w = eng.resolveWhois(context, param.ifBlank { "1.1.1.1" }, allowNetworkPort43 = true)
                "WHOIS ${w.ipKey}: org=${w.orgName} asn=${w.asn} cidr=${w.cidr} cc=${w.country} src=${w.source}\n${w.rawExcerpt}"
            }
            "auto" -> {
                eng.setAutoPollIntervalSec(context, param.toIntOrNull() ?: 0)
                "SQLite network auto-poll set to ${eng.autoPollIntervalSec(context)}s"
            }
            "prune" -> "Pruned ${eng.pruneDatabase(context)} stale row(s)."
            else -> eng.queryTypeBreakdownSummary(context)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "network_sql_and_whois_inspect")
            .put("action", act)
            .put("summary", summary)
    }

    fun toolVisionPollerAndInnerPeaceControl(context: Context, args: JSONObject): JSONObject {
        val act = args.optString("action", "peace").trim().lowercase(Locale.US)
        val param = args.optString("param", "").trim().lowercase(Locale.US)
        val pol = com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller
        val cfg = com.senvia.workspace.sims.SenviaSimulatorConfig
        val summary = when (act) {
            "screen_shot" -> pol.pollScreenshotOnce(context)
            "screen_auto" -> { pol.setScreenshotPollIntervalSec(context, param.toIntOrNull() ?: 0); "Screen auto-poll -> ${pol.screenshotPollIntervalSec(context)}s" }
            "cam_shot" -> pol.pollCameraOnce(context)
            "cam_auto" -> { pol.setCameraPollIntervalSec(context, param.toIntOrNull() ?: 0); "Camera auto-poll -> ${pol.cameraPollIntervalSec(context)}s" }
            "sim_pause" -> {
                when (param) {
                    "on", "true", "1", "pause" -> cfg.setSimulationsPaused(true)
                    "off", "false", "0", "resume" -> cfg.setSimulationsPaused(false)
                    "toggle", "" -> cfg.toggleSimulationsPaused()
                }
                "Simulations paused (0 Hz): ${cfg.simulationsPaused}"
            }
            else -> pol.buildInnerPeaceAwarenessReport(context)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "vision_poller_and_inner_peace_control")
            .put("action", act)
            .put("summary", summary)
    }

    fun toolInspectRamDiskAndRomForge(context: Context, args: JSONObject): JSONObject {
        val domain = args.optString("domain", "ram").trim().lowercase(Locale.US)
        val raw = if (domain == "rom_forge" || domain == "rom") {
            com.senvia.workspace.core.SenviaCustomRomForge.statusJson()
        } else {
            com.senvia.workspace.files.SenviaSquarifiedTreemapEngine.statusJson(context)
        }
        return JSONObject()
            .put("ok", true)
            .put("tool", "inspect_ram_disk_and_rom_forge")
            .put("domain", domain)
            .put("summary", raw)
    }
}
