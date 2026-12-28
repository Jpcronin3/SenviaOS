package com.senvia.workspace.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.EngineEarMastersWalkthrough
import com.senvia.workspace.audio.EngineEarMidiEngine
import com.senvia.workspace.audio.SenviaAudioActivity
import com.senvia.workspace.audio.SenviaInstrumentPackManager
import com.senvia.workspace.audio.latestAudioUnderrunCount
import com.senvia.workspace.audio.latestMbLowGrDb
import com.senvia.workspace.audio.latestMidiScopeWave128
import com.senvia.workspace.cad.SenviaCadMastersAndViewpoints
import com.senvia.workspace.cad.SenviaCadSketchAndLatheStudio
import com.senvia.workspace.cad.SenviaRasterVectorTextureStudio
import com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay
import com.senvia.workspace.config.SenviaConfigActivity
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.firewall.SenviaFirewallActivity
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.SenviaGroveActivity
import com.senvia.workspace.net.SenviaClusterMeshEngine
import com.senvia.workspace.net.SenviaClusterMeshOverlay
import com.senvia.workspace.net.SenviaClusterNetworkAndNas
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.webui.SenviaWebUiActivity
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Canonical QuickNav router (for users, Sentia RAG, and ADB automation) plus zero-screenshot
 * structured telemetry & ASCII EQ/oscilloscope stream (`adb logcat -s SENVIA_STREAM:I`).
 */
object SenviaQuickNavAndAdbStream {
    const val EXTRA_NAV = "senvia_nav"
    const val EXTRA_CMD = "senvia_cmd"
    const val STREAM_TAG = "SENVIA_STREAM"

    val CANONICAL_ROUTES: List<Pair<String, String>> = listOf(
        "home" to "Home Canopy Shell",
        "grove" to "Sanctuary Grove 3D World",
        "library" to "Grove Canonical Library (75 Works)",
        "timelines" to "Grove Predicate Timelines & Contexts",
        "cad" to "Wavefront .OBJ CAD Studio",
        "cad_sketch" to "CAD 2D→3D Lathe/Extrude/Sweep",
        "cad_paint" to "First-Principles Raster, Vector & Texture Studio",
        "cad_masters" to "Masters of CAD 6-Stage Guide",
        "cab_designer" to "CAB Multi-Level Generative Assembly Designer",
        "circuit_lab" to "Circuit Design & Manufacturing Callout Lab",
        "masters" to "Masters of Arts & Sciences, Eng & Design",
        "audio" to "Engine Ear & MIDI Studio",
        "vdj" to "VDJ Multi-Codec Audio/Video Mixer",
        "midi_walkthrough" to "MIDI Masters 6-Stage Walkthrough",
        "flight" to "Flight Simulator",
        "drive" to "Track Car Drive Sim",
        "space" to "Orbital ISS Space Sim",
        "mech" to "MechWarrior Combat Sim",
        "reef" to "Underwater Reef & Submersible",
        "cluster" to "Compute Cluster Mesh (:8105)",
        "nas" to "Cluster Topology, NetBIOS & NAS",
        "robot" to "Sub-480p Displays & Cell Phone Robot",
        "abstain_walkthrough" to "Epistemic Abstain Orientation & Pinouts",
        "obd" to "OBD-II Cockpit & Live Telemetry",
        "obd_dtc" to "OBD-II DTC Fault Scanner & Lookup",
        "sentia" to "Sentia AI WebUI & RAG",
        "files" to "Senvia Files Manager",
        "guard" to "Guard Firewall & Audit",
        "apps" to "Installed Apps Launcher",
        "term" to "Senvia Local Terminal",
        "phone" to "Phone Keypad & Dialer",
        "cfg" to "Settings, Credits & Donate",
    )

    private val SPARK_BLOCKS = charArrayOf(' ', '▁', '▂', '▃', '▄', '▅', '▆', '▇', '█')
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile var lastRoute: String = "home"
        private set
    @Volatile var streamEnabled: Boolean = false
        private set
    private var streamAppContext: Context? = null

    private val streamTickRunnable = object : Runnable {
        override fun run() {
            if (!streamEnabled) return
            val ctx = streamAppContext ?: return
            emitAdbTelemetryFrame(ctx, "tick")
            mainHandler.postDelayed(this, 500L)
        }
    }

    fun handleIncomingIntent(activity: Activity, intent: Intent?): Boolean {
        com.senvia.workspace.webui.SentiaNavigableBackendAndCreativity.registerActiveActivity(activity)
        if (intent == null) return false
        val route = intent.getStringExtra(EXTRA_NAV)?.trim()?.lowercase(Locale.US).orEmpty()
        val cmdRaw = intent.getStringExtra(EXTRA_CMD)?.trim().orEmpty()
        if (route.isEmpty() && cmdRaw.isEmpty()) return false
        intent.removeExtra(EXTRA_NAV)
        intent.removeExtra(EXTRA_CMD)
        mainHandler.postDelayed({
            if (route.isNotEmpty()) {
                dispatchRoute(activity, route)
                if (cmdRaw.isNotEmpty()) {
                    mainHandler.postDelayed({ executeDebugCommand(activity, cmdRaw) }, 180L)
                }
            } else if (cmdRaw.isNotEmpty()) {
                executeDebugCommand(activity, cmdRaw)
            }
        }, 120L)
        return true
    }

    fun executeDebugCommand(context: Context, cmdRaw: String): String {
        val cmd = cmdRaw.trim().lowercase(Locale.US)
        val sim = GroveSimulationHub.simulation
        val result = when {
            cmd == "lantern_on" -> {
                com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.hasBrassLantern = true
                sim.steward.lanternLit = true
                sim.sanctuaryCandleLit = true
                com.senvia.workspace.grove.StewardLanternLighting.stepFuelAndSyncState(sim.steward, true, 0f, 0f)
                "lantern=LIT fuel=${(com.senvia.workspace.grove.StewardLanternLighting.fuelLevel01 * 100f).roundToInt()}%"
            }
            cmd == "lantern_off" -> {
                sim.steward.lanternLit = false
                sim.sanctuaryCandleLit = false
                com.senvia.workspace.grove.StewardLanternLighting.stepFuelAndSyncState(sim.steward, true, 0f, 0f)
                "lantern=OFF fuel=${(com.senvia.workspace.grove.StewardLanternLighting.fuelLevel01 * 100f).roundToInt()}%"
            }
            cmd.startsWith("midi_play_stage_") -> {
                val idx = cmd.removePrefix("midi_play_stage_").toIntOrNull()?.coerceIn(0, 5) ?: 0
                EngineEarMastersWalkthrough.applyWalkthroughStage(idx, context, startPlayback = true)
                "midi_stage=$idx seqPlaying=${EngineEarMidiEngine.seqPlaying}"
            }
            cmd == "midi_stop" -> {
                EngineEarMidiEngine.stopSequencerAndPad()
                "midi_stopped"
            }
            cmd == "pack_synth" -> {
                SenviaInstrumentPackManager.activateBuiltinSynth(context)
                "pack=${SenviaInstrumentPackManager.activePackName}"
            }
            cmd == "pack_bake_studio" -> {
                val bank = SenviaInstrumentPackManager.bakeOfflineStudioPack(context)
                SenviaInstrumentPackManager.activateBank(bank, context)
                "pack=${bank.packName} presets=${bank.presetCount} samples=${bank.sampleCount}"
            }
            cmd == "pack_download_vintage" -> {
                SenviaInstrumentPackManager.downloadSf2PackAsync(
                    context,
                    "VintageDreamsWaves-v2.sf2",
                    listOf(SenviaInstrumentPackManager.URL_VINTAGE_SF2),
                ) { ok, msg ->
                    Log.i(STREAM_TAG, "{\"event\":\"pack_download\",\"ok\":$ok,\"pack\":${JSONObject.quote(SenviaInstrumentPackManager.activePackName)},\"msg\":${JSONObject.quote(msg)}}")
                }
                "pack_download_started=VintageDreamsWaves-v2.sf2"
            }
            cmd == "pack_download_timgm" -> {
                SenviaInstrumentPackManager.downloadSf2PackAsync(
                    context,
                    "TimGM6mb.sf2",
                    listOf(SenviaInstrumentPackManager.URL_TIMGM6MB_SF2, SenviaInstrumentPackManager.URL_TIMGM6MB_FALLBACK),
                ) { ok, msg ->
                    Log.i(STREAM_TAG, "{\"event\":\"pack_download\",\"ok\":$ok,\"pack\":${JSONObject.quote(SenviaInstrumentPackManager.activePackName)},\"msg\":${JSONObject.quote(msg)}}")
                }
                "pack_download_started=TimGM6mb.sf2"
            }
            cmd == "stream_on" -> {
                setTelemetryStreamEnabled(context, true)
                "stream=ON"
            }
            cmd == "stream_off" -> {
                setTelemetryStreamEnabled(context, false)
                "stream=OFF"
            }
            cmd == "whoami_report" -> {
                com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot
                    .evaluateEpistemicSelfDiscovery(context, null).summaryText
            }
            cmd == "cab01_cad_demo" -> {
                com.senvia.workspace.webui.SentiaNavigableBackendAndCreativity
                    .toolCadSketchProfileTo3d(
                        context,
                        JSONObject().put("title", "Glass_Alembic_Demo").put("preset_profile", "glass_alembic").put("scale_meters", 0.28),
                    ).optString("summary")
            }
            cmd == "creative_midi_demo" -> {
                com.senvia.workspace.webui.SentiaNavigableBackendAndCreativity
                    .toolCreativeComposeExpression(
                        context,
                        JSONObject().put("medium", "midi_motif").put("theme", "backyard morning dew").put("mood", "contemplative").put("play_now", true),
                    ).optString("summary")
            }
            cmd.startsWith("vdj_load_a:") || cmd.startsWith("vdj_load_b:") -> {
                val isDeckA = cmd.startsWith("vdj_load_a:")
                val rawPath = cmdRaw.trim().substringAfter(':').trim()
                val f = File(rawPath)
                if (!f.isFile) {
                    "vdj_load_err: missing file $rawPath"
                } else {
                    com.senvia.workspace.audio.EngineEarVdjController.loadLocalFileIntoDeck(context, isDeckA, f) { msg ->
                        Log.i(STREAM_TAG, "{\"event\":\"vdj_ready\",\"deck\":\"${if (isDeckA) "A" else "B"}\",\"msg\":${JSONObject.quote(msg)}}")
                    }
                    "vdj_loading_${if (isDeckA) "a" else "b"}:${f.name}"
                }
            }
            cmd == "vdj_status" -> {
                val a = com.senvia.workspace.audio.EngineEarVdjController.deckSessionA
                val b = com.senvia.workspace.audio.EngineEarVdjController.deckSessionB
                JSONObject()
                    .put("deckA", JSONObject()
                        .put("loaded", a.isLoaded).put("playing", a.isPlaying).put("label", a.loadedTitle)
                        .put("codec", a.codecBadge).put("visualMode", a.visualMode.name)
                        .put("w", a.videoWidth).put("h", a.videoHeight)
                        .put("posMs", a.positionMs()).put("durMs", a.durationMs)
                        .put("framesDecoded", a.framesDecoded).put("energy", a.sampleRealEnvelopeEnergy().toDouble()))
                    .put("deckB", JSONObject()
                        .put("loaded", b.isLoaded).put("playing", b.isPlaying).put("label", b.loadedTitle)
                        .put("codec", b.codecBadge).put("visualMode", b.visualMode.name)
                        .put("w", b.videoWidth).put("h", b.videoHeight)
                        .put("posMs", b.positionMs()).put("durMs", b.durationMs)
                        .put("framesDecoded", b.framesDecoded).put("energy", b.sampleRealEnvelopeEnergy().toDouble()))
                    .put("specSubBass", com.senvia.workspace.audio.EngineEarVdjController.specSubBass.toDouble())
                    .toString()
            }
            cmd == "vdj_stop" -> {
                com.senvia.workspace.audio.EngineEarVdjController.stopAllDecks()
                "vdj_stopped"
            }
            cmd == "quicknav" -> {
                if (context is Activity) showQuickNavDialog(context, SenviaPreferences.activeTypeface(context))
                "quicknav=OPEN"
            }
            cmd == "dump_state" -> emitAdbTelemetryFrame(context, "dump_state")
            else -> SenviaAllModulesAdbInspector.tryExecuteModuleCommand(context, cmdRaw) ?: "unknown_cmd:$cmd"
        }
        val renderedVal = if (result.trimStart().startsWith("{")) result else JSONObject.quote(result)
        Log.i(STREAM_TAG, "{\"event\":\"cmd\",\"cmd\":${JSONObject.quote(cmd)},\"result\":$renderedVal}")
        return result
    }

    fun dispatchRoute(activity: Activity, routeRaw: String) {
        val route = routeRaw.trim().lowercase(Locale.US)
        lastRoute = route
        val tf = SenviaPreferences.activeTypeface(activity)
        if (route in setOf(
                "home", "library", "timelines", "audio", "vdj", "midi_walkthrough",
                "apps", "term", "phone", "sentia", "files", "guard", "cfg",
                "cluster", "nas", "obd", "obd_dtc",
            )
        ) {
            SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(activity)
            SenviaWavefrontObjCadStudioOverlay.closeIfOpen(activity)
            com.senvia.workspace.obd.SenviaObdDashboardOverlay.closeOverlayIfOpen(activity)
            SenviaClusterMeshOverlay.closeIfOpen(activity)
        }
        when (route) {
            "home" -> SenviaNavigation.switchToTab(activity, SenviaHomeActivity::class.java)
            "grove", "sanctuary", "grove3d" -> SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
            "library" -> SenviaNavigation.switchToTab(activity, SenviaGroveActivity::class.java)
            "timelines" -> {
                val i = Intent(activity, SenviaGroveActivity::class.java).apply {
                    putExtra("q", "timelines:")
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                activity.startActivity(i)
            }
            "robot" -> {
                com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.showEmbeddedAndCellRobotDialog(activity, tf)
            }
            "audio" -> SenviaNavigation.switchToTab(activity, SenviaAudioActivity::class.java)
            "vdj" -> {
                val i = Intent(activity, SenviaAudioActivity::class.java).apply {
                    putExtra("senvia.ear_focus", com.senvia.workspace.audio.EngineEarActiveBus.MOD_VDJ)
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                activity.startActivity(i)
            }
            "midi_walkthrough" -> {
                EngineEarMastersWalkthrough.applyWalkthroughStage(2, activity, startPlayback = true)
                SenviaNavigation.switchToTab(activity, SenviaAudioActivity::class.java)
            }
            "cad" -> SenviaWavefrontObjCadStudioOverlay.open(activity)
            "cad_sketch" -> {
                SenviaWavefrontObjCadStudioOverlay.open(activity)
                mainHandler.postDelayed({
                    SenviaCadSketchAndLatheStudio.showSketchTo3dStudioDialog(activity, tf) { _, _ -> }
                }, 180L)
            }
            "cad_paint" -> {
                SenviaWavefrontObjCadStudioOverlay.open(activity)
                mainHandler.postDelayed({
                    SenviaRasterVectorTextureStudio.showPaintAndTextureStudioDialog(activity, tf) { _, _, _ -> }
                }, 180L)
            }
            "cad_masters" -> {
                SenviaWavefrontObjCadStudioOverlay.open(activity)
                mainHandler.postDelayed({
                    SenviaCadMastersAndViewpoints.showMastersOfCadDialog(activity, tf) { _, _ -> }
                }, 180L)
            }
            "cab_designer" -> {
                SenviaWavefrontObjCadStudioOverlay.open(activity)
                mainHandler.postDelayed({
                    com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.showDesignerWalkthroughDialog(activity, tf) { asm ->
                        SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(asm)
                    }
                }, 180L)
            }
            "circuit_lab" -> {
                SenviaWavefrontObjCadStudioOverlay.open(activity)
                mainHandler.postDelayed({
                    com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab.showCircuitLabDialog(activity, tf) { pcbAsm ->
                        SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(pcbAsm)
                    }
                }, 180L)
            }
            "masters" -> {
                com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy.showAcademyDialog(activity, tf)
            }
            "abstain_walkthrough" -> {
                com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.showWalkthroughDialog(activity, tf)
            }
            "obd" -> com.senvia.workspace.obd.SenviaObdDashboardOverlay.open(activity, com.senvia.workspace.obd.SenviaObdDashboardOverlay.TAB_COCKPIT)
            "obd_dtc" -> com.senvia.workspace.obd.SenviaObdDashboardOverlay.open(activity, com.senvia.workspace.obd.SenviaObdDashboardOverlay.TAB_DTC)
            "apps" -> SenviaNavigation.switchToTab(activity, com.senvia.workspace.apps.SenviaAppsActivity::class.java)
            "term" -> SenviaNavigation.switchToTab(activity, com.senvia.workspace.terminal.SenviaTerminalActivity::class.java)
            "phone" -> SenviaNavigation.switchToTab(activity, com.senvia.workspace.keypad.SenviaKeypadActivity::class.java)
            "flight" -> SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_FLIGHT)
            "drive" -> SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_TRACK_CAR)
            "space" -> SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_SPACE_ISS)
            "mech" -> SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_MECH_WARRIOR)
            "reef" -> SenviaSimulatorsStudioOverlay.open(activity, SenviaSimulatorsStudioOverlay.TAB_UNDERWATER)
            "cluster" -> SenviaClusterMeshOverlay.open(activity)
            "nas" -> {
                SenviaClusterMeshOverlay.open(activity)
                mainHandler.postDelayed({
                    SenviaClusterNetworkAndNas.showClusterConfigAndNetbiosDialog(activity, tf) {}
                }, 180L)
            }
            "sentia" -> SenviaNavigation.switchToTab(activity, SenviaWebUiActivity::class.java)
            "files" -> SenviaNavigation.switchToTab(activity, SenviaFilesActivity::class.java)
            "guard" -> SenviaNavigation.switchToTab(activity, SenviaFirewallActivity::class.java)
            "cfg" -> SenviaNavigation.switchToTab(activity, SenviaConfigActivity::class.java)
            else -> Toast.makeText(activity, "Unknown QuickNav route: $route", Toast.LENGTH_SHORT).show()
        }
        emitAdbTelemetryFrame(activity, "nav:$route")
    }

    fun setTelemetryStreamEnabled(context: Context, enabled: Boolean) {
        streamAppContext = context.applicationContext
        streamEnabled = enabled
        mainHandler.removeCallbacks(streamTickRunnable)
        if (enabled) {
            emitAdbTelemetryFrame(context, "stream_start")
            mainHandler.postDelayed(streamTickRunnable, 500L)
        }
    }

    fun eqSparkline16(bandsPermille: IntArray): String {
        val sb = StringBuilder(16)
        for (i in 0 until 16) {
            val v = if (i < bandsPermille.size) bandsPermille[i].coerceIn(0, 1000) else 0
            val idx = ((v / 1000f) * (SPARK_BLOCKS.size - 1)).roundToInt().coerceIn(0, SPARK_BLOCKS.size - 1)
            sb.append(SPARK_BLOCKS[idx])
        }
        return sb.toString()
    }

    fun waveSparkline32(wave128: FloatArray): String {
        val sb = StringBuilder(32)
        for (i in 0 until 32) {
            val s = if (i * 4 < wave128.size) wave128[i * 4].coerceIn(-1f, 1f) else 0f
            val norm = ((s + 1f) * 0.5f).coerceIn(0f, 1f)
            val idx = (norm * (SPARK_BLOCKS.size - 1)).roundToInt().coerceIn(0, SPARK_BLOCKS.size - 1)
            sb.append(SPARK_BLOCKS[idx])
        }
        return sb.toString()
    }

    fun emitAdbTelemetryFrame(context: Context, reason: String = "manual"): String {
        val sim = GroveSimulationHub.simulation
        val diag = EngineEarMidiEngine.latestBusDiagnostics
        val obd = com.senvia.workspace.obd.SenviaObdEngine.snapshot
        val cab = com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.lastAssembly
        val cLab = com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab
        val obj = JSONObject()
            .put("ts", System.currentTimeMillis())
            .put("reason", reason)
            .put("route", lastRoute)
            .put("grove_lantern_lit", com.senvia.workspace.grove.StewardLanternLighting.lanternEnabled)
            .put("grove_fuel_pct", (com.senvia.workspace.grove.StewardLanternLighting.fuelLevel01 * 100f).roundToInt())
            .put("midi_seq_playing", EngineEarMidiEngine.seqPlaying)
            .put("midi_rms_dbfs", String.format(Locale.US, "%.1f", diag.rmsDbfs).toDouble())
            .put("midi_peak_dbfs", String.format(Locale.US, "%.1f", diag.peakDbfs).toDouble())
            .put("midi_clip_samples", diag.clipSamples)
            .put("midi_underruns", latestAudioUnderrunCount)
            .put("midi_pack", SenviaInstrumentPackManager.activePackName)
            .put("midi_mb_low_gr_db", String.format(Locale.US, "%.2f", latestMbLowGrDb).toDouble())
            .put("midi_blocker", diag.blockerSummary)
            .put("eq_ascii", eqSparkline16(EngineEarMidiEngine.synthBands16Out))
            .put("wave_ascii", waveSparkline32(latestMidiScopeWave128))
            .put("cluster_nodes", SenviaClusterMeshEngine.activeRoster().size)
            .put("cluster_worker", SenviaClusterMeshEngine.workerRunning)
            .put("guard_posture", com.senvia.workspace.firewall.SenviaGuardEngine.activePosture.id)
            .put("guard_rules", com.senvia.workspace.firewall.SenviaGuardEngine.rememberedRuleCount(context))
            .put("guard_pending", com.senvia.workspace.firewall.SenviaGuardEngine.listPendingAlerts(context).size)
            .put("obd_live", com.senvia.workspace.obd.SenviaObdEngine.isTelemetryLive())
            .put("obd_rpm", obd.rpm)
            .put("obd_kmh", obd.speedKmh)
            .put("obd_mil", obd.milIlluminated)
            .put("obd_dtc_count", obd.storedDtcCount)
            .put("cab_level", cab?.hierarchyLevel?.code.orEmpty())
            .put("cab_parts", cab?.components?.size ?: 0)
            .put("cab_rev", cab?.revisionTag.orEmpty())
            .put("circuit_board", cLab.activeDesign.id)
            .put("circuit_erc_ok", cLab.lastSolveReport?.ercPassed ?: true)
            .put("abstain_boards", com.senvia.workspace.hardware.SenviaEpistemicAbstainWalkthrough.BOARD_PROFILES.size)
            .put("masters_pillars", com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy.PILLARS.size)
        val json = obj.toString()
        Log.i(STREAM_TAG, json)
        runCatching {
            File(context.applicationContext.filesDir, "senvia_live_telemetry.json")
                .writeText(json, StandardCharsets.UTF_8)
        }
        return json
    }

    fun buildSentiaRagSystemMap(context: Context): String {
        val diag = EngineEarMidiEngine.latestBusDiagnostics
        val routesStr = CANONICAL_ROUTES.joinToString(", ") { it.first }
        val obd = com.senvia.workspace.obd.SenviaObdEngine.snapshot
        return "QuickNav Routes: $routesStr | Manuals: senvia(1), user_guide(7), engine_ear(1), music_masters(7), cad_masters(7), masters_arts_sciences(7), guard(8), credits(7) | Live: route=$lastRoute lantern=${com.senvia.workspace.grove.StewardLanternLighting.lanternEnabled}(${(com.senvia.workspace.grove.StewardLanternLighting.fuelLevel01 * 100f).roundToInt()}%) midiPlaying=${EngineEarMidiEngine.seqPlaying} peak=${"%.1f".format(Locale.US, diag.peakDbfs)}dBFS bassLim=${"%.1f".format(Locale.US, latestMbLowGrDb)}dB guard=${com.senvia.workspace.firewall.SenviaGuardEngine.activePosture.id}(rules=${com.senvia.workspace.firewall.SenviaGuardEngine.rememberedRuleCount(context)}) obd=${obd.rpm}rpm/${obd.storedDtcCount}dtc clusterNodes=${SenviaClusterMeshEngine.activeRoster().size}"
    }

    fun showQuickNavDialog(activity: Activity, tf: Typeface) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val items = CANONICAL_ROUTES.map { (id, label) -> "$id — $label" }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("🧭 Senvia QuickNav & Telemetry Stream")
            .setItems(items) { _, which -> dispatchRoute(activity, CANONICAL_ROUTES[which].first) }
            .setPositiveButton(if (streamEnabled) "⏹ Stop ADB Stream" else "📡 Start ADB Stream") { _, _ ->
                setTelemetryStreamEnabled(activity, !streamEnabled)
                Toast.makeText(activity, "ADB Stream (logcat -s $STREAM_TAG): ${if (streamEnabled) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("📋 Dump All Modules JSON") { _, _ ->
                val f = SenviaAllModulesAdbInspector.buildAllModulesReport(activity).toString(2)
                Log.i(STREAM_TAG, f)
                AlertDialog.Builder(activity).setTitle("SENVIA All Modules Snapshot").setView(ScrollView(activity).apply {
                    addView(col.apply { addView(TextView(activity).apply { typeface = Typeface.MONOSPACE; textSize = 8.4f; setTextIsSelectable(true); text = f }) })
                }).setPositiveButton("OK", null).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
