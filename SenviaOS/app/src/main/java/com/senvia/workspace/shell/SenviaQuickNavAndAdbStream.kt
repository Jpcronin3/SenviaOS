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
        "library" to "Grove Canonical Library (79 Works)",
        "timelines" to "Grove Predicate Timelines & Contexts",
        "atlas" to "🗺 World Atlas, Nav & Global Lineage",
        "sentia_mind" to "🧠 Sentia Triad State Space & Key",
        "cad" to "Wavefront .OBJ CAD Studio",
        "cad_sketch" to "CAD 2D→3D Lathe/Extrude/Sweep",
        "cad_paint" to "First-Principles Raster, Vector & Texture Studio",
        "cad_masters" to "Masters of CAD 6-Stage Guide",
        "cab_designer" to "CAB Multi-Level Generative Assembly Designer",
        "img_modeling" to "🖼 Img→CAB/CAD",
        "stylus" to "✒ Senvia Stylus Studio (SSD-001)",
        "core_packages" to "⚙ Core VM, Shinbashira & Keep",
        "ram_sfs" to "⚡ RAM SFS & Modular Workspace Packs",
        "circuit_lab" to "Circuit Design & Manufacturing Callout Lab",
        "masters" to "Masters of Arts & Sciences, Eng & Design",
        "field_guides" to "Field Guides & Handbooks (6 Vols)",
        "world_heritage" to "World Heritage Monuments (Cave/Stonehenge/Giza)",
        "audio" to "Engine Ear & MIDI Studio",
        "av_synth" to "🌀 Generative AV Cymatic Instrument",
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
        "foldable_mode" to "Homescreen: Foldable Dual-Pane Mode",
        "watch_mode" to "Homescreen: Watch Compact Mode",
        "abstain_walkthrough" to "Epistemic Abstain Orientation & Pinouts",
        "obd" to "OBD-II Cockpit & Live Telemetry",
        "obd_dtc" to "OBD-II DTC Fault Scanner & Lookup",
        "sentia" to "Sentia AI WebUI & RAG",
        "files" to "Senvia Files Manager",
        "guard" to "Guard Firewall & Audit",
        "net_sql" to "Guard SQL Network DB, Types & WHOIS",
        "vision_poll" to "Alpheu Camera/Screenshot Poller & Inner Peace",
        "apps" to "Installed Apps Launcher",
        "term" to "Senvia Local Terminal",
        "phone" to "Phone Keypad & Dialer",
        "potos_visor" to "♥ POTOS Biometric Invocation Visor",
        "potos_boot" to "♥ Replay POTOS Heartbeat Boot Sync",
        "braille" to "⠿ Braille, USB/HID/Parallel & Blind TTS",
        "config" to "Config — Settings, Language & POTOS",
        "cfg" to "Config — Settings, Language & POTOS",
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
            cmd == "audio_status" -> {
                com.senvia.workspace.audio.SenviaMasterBeatClock.formatAudioDiagnosticsText()
            }
            cmd == "audio_test_bpm" -> {
                val fA = File(context.cacheDir, "senvia_test_128bpm.wav")
                val fB = File(context.cacheDir, "senvia_test_120bpm.wav")
                com.senvia.workspace.audio.SenviaMasterBeatClock.generateTestBeatWav(fA, 128f, 16f, 44100)
                com.senvia.workspace.audio.SenviaMasterBeatClock.generateTestBeatWav(fB, 120f, 16f, 44100)
                com.senvia.workspace.audio.EngineEarVdjController.beatChop.loopBars = 4
                com.senvia.workspace.audio.EngineEarVdjController.beatChop.loopActiveA = true
                com.senvia.workspace.audio.EngineEarVdjController.beatChop.loopActiveB = true
                com.senvia.workspace.audio.EngineEarVdjController.loadLocalFileIntoDeck(context, true, fA) {}
                com.senvia.workspace.audio.EngineEarVdjController.loadLocalFileIntoDeck(context, false, fB) {}
                "audio_test_bpm_started:A=128,B=120"
            }
            cmd.startsWith("audio_av_sync:") -> {
                val spec = cmdRaw.trim().substringAfter(':').trim().uppercase(Locale.US)
                if (spec == "FREE" || spec == "OFF") {
                    com.senvia.workspace.audio.SenviaMasterBeatClock.avBeatSyncEnabled = false
                    "av_sync=OFF"
                } else {
                    com.senvia.workspace.audio.SenviaMasterBeatClock.avBeatSyncEnabled = true
                    val div = com.senvia.workspace.audio.AvBeatDivision.values()
                        .firstOrNull { it.name == spec || it.shortLabel.uppercase(Locale.US) == spec }
                        ?: com.senvia.workspace.audio.AvBeatDivision.SIXTEENTH_1_16
                    com.senvia.workspace.audio.SenviaMasterBeatClock.setBeatDivision(div)
                    "av_sync=ON div=${div.shortLabel} bpm=${com.senvia.workspace.audio.EngineEarMidiEngine.bpm}"
                }
            }
            cmd.startsWith("audio_live_eq:") -> {
                val parts = cmdRaw.trim().substringAfter(':').split(',')
                com.senvia.workspace.audio.SenviaLiveAudioEqProcessor.liveLowGainDb = parts.getOrNull(0)?.toFloatOrNull()?.coerceIn(-15f, 15f) ?: 0f
                com.senvia.workspace.audio.SenviaLiveAudioEqProcessor.liveMidGainDb = parts.getOrNull(1)?.toFloatOrNull()?.coerceIn(-15f, 15f) ?: 0f
                com.senvia.workspace.audio.SenviaLiveAudioEqProcessor.liveHighGainDb = parts.getOrNull(2)?.toFloatOrNull()?.coerceIn(-15f, 15f) ?: 0f
                "live_eq=${com.senvia.workspace.audio.SenviaLiveAudioEqProcessor.liveLowGainDb}/${com.senvia.workspace.audio.SenviaLiveAudioEqProcessor.liveMidGainDb}/${com.senvia.workspace.audio.SenviaLiveAudioEqProcessor.liveHighGainDb}"
            }
            cmd.startsWith("cab_live_build:") -> {
                val arch = cmdRaw.trim().substringAfter(':').trim().ifBlank { "sonoran_desert_adobe_hut" }
                if (context is Activity) {
                    mainHandler.post {
                        com.senvia.workspace.cad.SenviaCabLiveBuildAnimator.startLiveAnimatedCabBuild(
                            context,
                            SenviaPreferences.activeTypeface(context),
                            arch,
                        )
                    }
                    "cab_live_build_started:$arch"
                } else {
                    "cab_live_build_err:no_activity"
                }
            }
            cmd.startsWith("img_model:") -> {
                val rest = cmdRaw.trim().substringAfter(':').trim()
                val parts = rest.split(':')
                val src = parts.getOrNull(0)?.ifBlank { "indian_temple_lotus_frieze" } ?: "indian_temple_lotus_frieze"
                val layout = com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.CompositeEmbossLayoutMode.fromId(parts.getOrNull(1))
                val res = com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.processCompositeImageWorkflow(
                    sourcePathOrPreset = src,
                    layoutMode = layout,
                    context = context,
                    applyToGrove = true,
                )
                if (context is Activity) {
                    mainHandler.post {
                        SenviaWavefrontObjCadStudioOverlay.open(context)
                        mainHandler.postDelayed({
                            SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(res.cabAssembly)
                            val alb = android.graphics.Bitmap.createBitmap(res.paintDoc.layers[0], 128, 128, android.graphics.Bitmap.Config.ARGB_8888)
                            SenviaWavefrontObjCadStudioOverlay.activeCanvas()?.customAlbedoBitmap = alb
                            SenviaWavefrontObjCadStudioOverlay.activeCanvas()?.invalidate()
                        }, 240L)
                    }
                }
                JSONObject()
                    .put("cab01Passed", res.cabAssembly.cab01Audit.cab01Passed)
                    .put("parts", res.cabAssembly.components.size)
                    .put("watertight", res.cabAssembly.cab01Audit.watertight)
                    .put("tris", res.cadMesh.triangleCount)
                    .put("layout", res.layoutMode.id)
                    .put("obj", res.exportedObjFile?.absolutePath.orEmpty())
                    .toString()
            }
            cmd.startsWith("heritage:") -> {
                val hId = cmdRaw.trim().substringAfter(':').trim()
                val nextId = if (hId == "none" || hId == "off") null else hId
                com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, nextId)
                "heritage=${nextId ?: "biome_default"} biome=${com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome.id}"
            }
            cmd.startsWith("biome:") -> {
                val bId = cmdRaw.trim().substringAfter(':').trim()
                val b = com.senvia.workspace.grove.GroveBiomeEnvironment.fromId(bId)
                com.senvia.workspace.grove.SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, null, explicitBiome = b)
                "biome=${b.id}"
            }
            cmd.startsWith("form_factor:") -> {
                val mRaw = cmdRaw.trim().substringAfter(':').trim().lowercase(Locale.US)
                val mode = HomeFormFactorMode.values().firstOrNull { it.id == mRaw } ?: HomeFormFactorMode.AUTO
                SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(context, mode)
                SenviaPreferences.setShellHomeMode(
                    context,
                    if (mode == HomeFormFactorMode.AUTO) SenviaPreferences.HOME_MODE_CANOPY else SenviaPreferences.HOME_MODE_SIMPLE,
                )
                "form_factor=${mode.id}"
            }
            cmd.startsWith("home_layout:") -> {
                val id = cmdRaw.trim().substringAfter(':').trim()
                val mode = AlternateHomeLayoutMode.fromId(id)
                SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(context, mode)
                "home_layout=${mode.id}"
            }
            cmd.startsWith("watch_face:") -> {
                val id = cmdRaw.trim().substringAfter(':').trim()
                val wf = WatchFaceStyle.fromId(id)
                SenviaWatchFaceAndHomeLayouts.setWatchFaceStyle(context, wf)
                "watch_face=${wf.id}"
            }
            cmd.startsWith("theme:") -> {
                val id = cmdRaw.trim().substringAfter(':').trim()
                val preset = SenviaWatchFaceAndHomeLayouts.applyThemePresetById(context, id)
                "theme=${preset.id} label=${preset.label}"
            }
            cmd.startsWith("grove_sw_mist:") -> {
                val arg = cmdRaw.trim().substringAfter(':').trim()
                val pitch = arg.toFloatOrNull() ?: 0.24f
                com.senvia.workspace.sims.SenviaSimulatorConfig.setRenderBackend(
                    context,
                    com.senvia.workspace.sims.Sim3dRenderBackend.ENHANCED_SOFTWARE_3D,
                )
                sim.fogEngine.cinematicMistEnabled = true
                val extX = sim.solver.worldExtentX()
                val extZ = sim.solver.worldExtentZ()
                val tx = extX * 0.72f
                val tz = extZ * 0.34f
                sim.steward.x = extX * 0.50f
                sim.steward.z = extZ * 0.62f
                sim.steward.headingRad = kotlin.math.atan2(tz - sim.steward.z, tx - sim.steward.x)
                sim.thirdPersonRig.yawOffsetRad = 0f
                sim.thirdPersonRig.pitchRad = pitch
                "grove_sw_mist=ON pitch=$pitch"
            }
            cmd == "grove_origin" -> {
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorX = 0
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorZ = 0
                val xz = FloatArray(2)
                com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.originWorldXZ(sim.fieldRegistry, xz, sim)
                sim.steward.hasTapTarget = false; sim.steward.vx = 0f; sim.steward.vz = 0f
                sim.steward.x = (xz[0] + 2.3f).coerceIn(1.2f, sim.solver.worldExtentX() - 1.2f)
                sim.steward.z = (xz[1] + 2.1f).coerceIn(1.2f, sim.solver.worldExtentZ() - 1.2f)
                sim.steward.y = sim.fieldRegistry.terrainHeightAt(sim.steward.x, sim.steward.z)
                sim.steward.headingRad = kotlin.math.atan2(xz[1] - sim.steward.z, xz[0] - sim.steward.x)
                sim.thirdPersonRig.yawOffsetRad = 0f
                sim.thirdPersonRig.pitchRad = 0.24f
                com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.triggerOriginPulse(sim)
                "grove_origin=OK ${com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.statusSummaryJson(sim)}"
            }
            cmd == "grove_dodecagram" -> {
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorX = 0
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorZ = 0
                val xz = FloatArray(2)
                com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.dodecagramShrineWorldXZ(sim.fieldRegistry, xz)
                sim.steward.hasTapTarget = false; sim.steward.vx = 0f; sim.steward.vz = 0f
                sim.steward.x = (xz[0] + 1.25f).coerceIn(1.2f, sim.solver.worldExtentX() - 1.2f)
                sim.steward.z = (xz[1] + 3.4f).coerceIn(1.2f, sim.solver.worldExtentZ() - 1.2f)
                sim.steward.y = sim.fieldRegistry.terrainHeightAt(sim.steward.x, sim.steward.z)
                sim.steward.headingRad = kotlin.math.atan2(xz[1] - sim.steward.z, xz[0] - sim.steward.x)
                sim.thirdPersonRig.yawOffsetRad = 0f
                sim.thirdPersonRig.pitchRad = 0.18f
                val seg = (sim.activeDodecagramSegment + 1) % 12
                sim.activeDodecagramSegment = seg
                com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.lastLabelRevealUntilSimSec = sim.solver.simTimeSec + 4.5f
                com.senvia.workspace.grove.GroveSoundSynthesizer.triggerDodecagramTone(seg, 0.85f)
                "grove_dodecagram=OK ${com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.statusSummaryJson(sim)}"
            }
            cmd == "grove_pavilion_medallion" -> {
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorX = 0
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorZ = 0
                val sanct = sim.sanctuaryArchitecture
                sim.steward.hasTapTarget = false; sim.steward.vx = 0f; sim.steward.vz = 0f
                sim.steward.x = sanct.centerX
                sim.steward.z = (sanct.centerZ + 2.85f).coerceIn(1.2f, sim.solver.worldExtentZ() - 1.2f)
                sim.steward.y = sanct.walkableFloorElevationAt(sim.fieldRegistry, sim.steward.x, sim.steward.z)
                sim.steward.headingRad = -kotlin.math.PI.toFloat() * 0.5f
                sim.thirdPersonRig.yawOffsetRad = 0f
                sim.thirdPersonRig.pitchRad = 0.42f
                "grove_pavilion_medallion=OK ${com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.statusSummaryJson(sim)}"
            }
            cmd == "grove_origin_status" -> {
                com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.statusSummaryJson(sim)
            }
            cmd == "grove_citadel" -> {
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorX = 0
                com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorZ = 0
                val (fx, fz) = com.senvia.workspace.grove.GroveSanctuaryCitadelComplex.wingAnchorXZ(sim, "forecourt")
                sim.steward.hasTapTarget = false; sim.steward.vx = 0f; sim.steward.vz = 0f
                sim.steward.x = fx.coerceIn(1.2f, sim.solver.worldExtentX() - 1.2f)
                sim.steward.z = (fz + 5.8f).coerceIn(1.2f, sim.solver.worldExtentZ() - 1.2f)
                sim.steward.y = sim.fieldRegistry.terrainHeightAt(sim.steward.x, sim.steward.z)
                sim.steward.headingRad = -kotlin.math.PI.toFloat() * 0.5f
                sim.thirdPersonRig.yawOffsetRad = 0f
                sim.thirdPersonRig.pitchRad = 0.22f
                com.senvia.workspace.grove.GroveWorldInspectorAndMicroEcology.inspectTargetByKind(sim, "citadel")
                "grove_citadel=OK"
            }
            cmd.startsWith("grove_hour:") -> {
                val off = cmdRaw.trim().substringAfter(':').trim().toFloatOrNull() ?: 0f
                sim.solarTracker.chronometer.manualHourOffset = off
                sim.solarTracker.updateFromDiurnalAndSeason(sim.diurnalPhase, sim.microEcology.currentSeason)
                "grove_hour_offset=$off"
            }
            cmd == "grove_ortho" -> {
                val panel = com.senvia.workspace.grove.GroveWorldInspectorAndMicroEcology.activePanelRef?.get()
                com.senvia.workspace.grove.GroveWorldInspectorAndMicroEcology.activeInspection = null
                if (panel != null) {
                    panel.post {
                        val lib = sim.stoneGroveLibrary
                        panel.applyOrthoFocusFromCmd(lib.centerX, lib.centerZ + 1.0f, 1.35f)
                    }
                }
                "grove_ortho=OK"
            }
            cmd.startsWith("grove_inspect:") -> {
                val kind = cmdRaw.trim().substringAfter(':').trim()
                val rec = com.senvia.workspace.grove.GroveWorldInspectorAndMicroEcology.inspectTargetByKind(sim, kind)
                val panel = com.senvia.workspace.grove.GroveWorldInspectorAndMicroEcology.activePanelRef?.get()
                if (rec != null && panel != null) {
                    panel.post { panel.applyOrthoFocusFromCmd(rec.worldX, rec.worldZ, rec.lookCloserZoom) }
                }
                if (rec != null) "grove_inspect=OK ${rec.title} (${rec.worldX},${rec.worldZ})" else "grove_inspect=MISS:$kind"
            }
            cmd == "cab_citadel" -> {
                val act = context as? android.app.Activity
                if (act != null) {
                    val tf = SenviaPreferences.activeTypeface(act)
                    act.runOnUiThread {
                        com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.showDesignerWalkthroughDialog(
                            act, tf, initialArchetypeId = "sanctuary_citadel_complex", initialPhaseIdx = 3,
                        ) { asm ->
                            com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(asm)
                        }
                    }
                    "cab_citadel=OK"
                } else "cab_citadel=NO_ACTIVITY"
            }
            cmd.startsWith("circuit_mode:") -> {
                val arg = cmdRaw.trim().substringAfter(':').trim()
                val parts = arg.split(",")
                val m = com.senvia.workspace.cad.SenviaCircuitProcessFlowRenderer.CircuitViewMode.fromId(parts[0])
                com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab.pendingViewMode = m
                val sel = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab.pendingSelectedRefDes = sel
                com.senvia.workspace.cad.SenviaCircuitDesignAndCalloutLab.pendingSelectedNet = null
                "circuit_mode=${m.id} sel=${sel ?: "none"}"
            }
            cmd.startsWith("enter_building:") -> {
                val mode = cmdRaw.trim().substringAfter(':').trim().lowercase(Locale.US)
                val fp = com.senvia.workspace.grove.SenviaEnterableBuildingInteriors.computePlacement(
                    sim.fieldRegistry,
                    com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome,
                )
                sim.steward.hasTapTarget = false
                sim.steward.vx = 0f; sim.steward.vz = 0f
                com.senvia.workspace.grove.SenviaEnterableBuildingInteriors.evictAnimalsOutside(sim)
                when (mode) {
                    "inside" -> {
                        sim.steward.x = fp.centerX - 0.55f
                        sim.steward.z = if (fp.id == "classical_doric_sanctuary") fp.centerZ + 1.85f else fp.centerZ + fp.halfD - 0.95f
                        sim.steward.headingRad = -kotlin.math.PI.toFloat() * 0.44f
                        sim.thirdPersonRig.yawOffsetRad = 0f
                        sim.thirdPersonRig.pitchRad = 0.16f
                    }
                    "wide" -> {
                        val sx = (fp.centerX - fp.halfW - 3.6f).coerceAtLeast(2.0f)
                        val sz = (fp.centerZ + fp.halfD + 6.2f).coerceAtMost(sim.solver.worldExtentZ() - 1.8f)
                        sim.steward.x = sx
                        sim.steward.z = sz
                        sim.steward.headingRad = kotlin.math.atan2(fp.centerZ - sz, fp.centerX - sx)
                        sim.thirdPersonRig.yawOffsetRad = 0f
                        sim.thirdPersonRig.pitchRad = 0.12f
                    }
                    "pavilion" -> {
                        val px = sim.solver.worldExtentX() * 0.5f
                        val pz = sim.solver.worldExtentZ() * 0.5f
                        val sx = px - 6.4f
                        val sz = pz + 7.2f
                        sim.steward.x = sx
                        sim.steward.z = sz
                        sim.steward.headingRad = kotlin.math.atan2(pz - sz, px - sx)
                        sim.thirdPersonRig.yawOffsetRad = 0f
                        sim.thirdPersonRig.pitchRad = 0.14f
                    }
                    "bridge" -> {
                        val (bx, bz) = com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.bridgeXZ(sim.solver.worldExtentX(), sim.solver.worldExtentZ())
                        val sx = bx - 0.5f
                        val sz = (bz + 6.4f).coerceAtMost(sim.solver.worldExtentZ() - 1.2f)
                        sim.steward.x = sx
                        sim.steward.z = sz
                        sim.steward.headingRad = kotlin.math.atan2(bz - sz, bx - sx)
                        sim.thirdPersonRig.yawOffsetRad = 0f
                        sim.thirdPersonRig.pitchRad = 0.14f
                    }
                    else -> {
                        sim.steward.x = fp.centerX
                        sim.steward.z = (fp.centerZ + fp.halfD + 4.40f).coerceAtMost(sim.solver.worldExtentZ() - 0.8f)
                        sim.steward.headingRad = -kotlin.math.PI.toFloat() * 0.5f
                        sim.thirdPersonRig.yawOffsetRad = 0f
                        sim.thirdPersonRig.pitchRad = 0.16f
                    }
                }
                sim.steward.y = com.senvia.workspace.grove.SenviaEnterableBuildingInteriors.computeFloorElevation(sim, sim.steward.x, sim.steward.z)
                sim.thirdPersonRig.syncStructureZones(sim)
                sim.thirdPersonRig.snapBehindSteward(sim.steward, sim.fieldRegistry, sim.volumetricCycle, 1.0f)
                "enter_building=$mode inside=${com.senvia.workspace.grove.SenviaEnterableBuildingInteriors.isStewardInside(sim)} title=${fp.title}"
            }
            cmd.startsWith("tts_test:") -> {
                val lang = cmdRaw.trim().substringAfter(':').trim().ifBlank { "he" }
                com.senvia.workspace.config.SenviaLocaleManager.setConfiguredLanguage(context, lang)
                val spec = com.senvia.workspace.config.SenviaLocaleManager.activeLanguageSpec(context)
                com.senvia.workspace.audio.SenviaSystemTts.init(context, forceRebind = true)
                com.senvia.workspace.audio.SenviaSystemTts.speak(
                    context,
                    spec.ttsReadyGreeting,
                    urgentFlush = true,
                    forceSpeakEvenIfSystemMuted = true,
                )
                "tts_lang=${spec.code} summary=${com.senvia.workspace.audio.SenviaSystemTts.activeVoiceSummary}"
            }
            cmd == "stylus_demo" || cmd.startsWith("stylus_demo:") -> {
                val ex = cmdRaw.trim().substringAfter(':', "").trim().ifBlank { "reed_qalam_flax_manuscript" }
                val sess = com.senvia.workspace.stylus.SenviaStylusStudioOverlay.activeSession
                com.senvia.workspace.stylus.DefaultStylusGroveAdapter.loadCurriculumExercise(sess, ex)
                val (inkF, svgF) = com.senvia.workspace.stylus.DefaultStylusGroveAdapter.saveDocumentFiles(context, sess)
                JSONObject()
                    .put("ok", true).put("exercise", ex).put("schema", com.senvia.workspace.stylus.StylusDocumentCodec.SCHEMA_VERSION)
                    .put("strokes", sess.totalStrokeCount()).put("entities", sess.totalEntityCount())
                    .put("inkFile", inkF?.absolutePath ?: "").put("svgFile", svgF?.absolutePath ?: "")
                    .toString()
            }
            cmd == "core_verify_all" -> com.senvia.workspace.core.SenviaIntegratedCorePackages.runAllAudits(includeJni = true).toJsonString()
            cmd == "keep_scan" -> com.senvia.workspace.core.SenviaIntegratedCorePackages.SenviaKeepAndDrivePackageIngestor.scanReportJson(
                com.senvia.workspace.core.SenviaIntegratedCorePackages.defaultKeepScanDirs(context),
            )
            cmd == "ram_sfs_status" -> com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.statusJson(includeNativeBench = false)
            cmd == "ram_sfs_bench" -> com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.statusJson(includeNativeBench = true)
            cmd == "ram_sfs_trim" -> {
                val n = com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.trimForMemoryPressure(
                    com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(context),
                    emptySet(),
                )
                "{\"ok\":true,\"trimmed\":$n,\"status\":${com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.statusJson(false)}}"
            }
            cmd.startsWith("grove_traverse:") -> {
                val spec = cmdRaw.trim().substringAfter(':', "").trim()
                val sim = GroveSimulationHub.simulation
                val coordMatch = Regex("^(-?\\d+)[: ,](-?\\d+)$").find(spec)
                val targetCoords = coordMatch?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                val targetBiome = if (targetCoords == null && spec.isNotBlank()) {
                    com.senvia.workspace.grove.GroveBiomeEnvironment.fromId(spec)
                } else null
                com.senvia.workspace.grove.SanctuaryTraversalDropdownMenu.traverseToBiomeOrSector(
                    context = context,
                    sim = sim,
                    targetBiome = targetBiome,
                    targetCoords = targetCoords,
                )
                JSONObject()
                    .put("ok", true)
                    .put("biome", com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome.id)
                    .put("sectorX", com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorX)
                    .put("sectorZ", com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.sectorZ)
                    .put("heritage", com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId ?: "")
                    .put("banner", com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.lastTransitionBanner)
                    .toString()
            }
            cmd.startsWith("grove_showcase:") -> {
                val mode = cmdRaw.trim().substringAfter(':', "").trim().lowercase(Locale.US)
                when (mode) {
                    "stairs" -> {
                        sim.solarTracker.chronometer.manualHourOffset = -5.0f
                        sim.solarTracker.updateFromDiurnalAndSeason(sim.diurnalPhase, sim.microEcology.currentSeason)
                        val stairs = com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.collectActiveStairsAndTerraces(sim).first
                        val fl = stairs.firstOrNull { it.id == "canopy_overlook_stairs" }
                            ?: stairs.firstOrNull { it.id == "pavilion_south" }
                            ?: stairs.first()
                        val groundY = sim.fieldRegistry.terrainHeightAt(fl.centerX, 0.5f * (fl.startCoord + fl.endCoord))
                        sim.steward.x = fl.centerX
                        sim.steward.z = 0.5f * (fl.startCoord + fl.endCoord)
                        sim.steward.hasTapTarget = false
                        sim.steward.vx = 0f
                        sim.steward.vz = 0f
                        sim.steward.y = com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.resolveUnifiedWalkableElevationAt(
                            sim, sim.steward.x, sim.steward.z, fl.startY + 0.8f, groundY,
                        )
                        sim.steward.headingRad = -kotlin.math.PI.toFloat() * 0.5f
                        sim.thirdPersonRig.yawOffsetRad = 0f
                        sim.thirdPersonRig.pitchRad = 0.14f
                        sim.thirdPersonRig.snapBehindSteward(sim.steward, sim.fieldRegistry, sim.volumetricCycle, 1.0f)
                        JSONObject()
                            .put("mode", "stairs")
                            .put("stairId", fl.id)
                            .put("stewardY", sim.steward.y.toDouble())
                            .put("groundY", groundY.toDouble())
                            .put("riseM", (sim.steward.y - groundY).toDouble())
                            .toString()
                    }
                    "owl" -> {
                        sim.solarTracker.chronometer.manualHourOffset = -5.0f
                        sim.solarTracker.updateFromDiurnalAndSeason(sim.diurnalPhase, sim.microEcology.currentSeason)
                        val owl = sim.animalGraphs.firstOrNull {
                            it.species.speciesId.contains("strix_varia") &&
                                com.senvia.workspace.grove.GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager.activeBiome)
                        }
                        if (owl != null) {
                            owl.avianFlightState = com.senvia.workspace.grove.AvianFlightActivityState.PERCHED
                            owl.avianStateElapsedSec = 0f
                            com.senvia.workspace.grove.GroveWalkableStairsAndPerchedOwl.snapBirdToRealTreeLimb(owl, sim.fieldRegistry, sim.treeEntities, preferredNearCenter = true)
                            sim.steward.x = (owl.rootX - 0.6f).coerceIn(1.5f, sim.solver.worldExtentX() - 1.5f)
                            sim.steward.z = (owl.rootZ + 3.5f).coerceAtMost(sim.solver.worldExtentZ() - 1.5f)
                            sim.steward.y = sim.fieldRegistry.terrainHeightAt(sim.steward.x, sim.steward.z)
                            sim.steward.hasTapTarget = false
                            sim.steward.vx = 0f
                            sim.steward.vz = 0f
                            sim.steward.headingRad = kotlin.math.atan2(owl.rootZ - sim.steward.z, owl.rootX - sim.steward.x)
                            sim.thirdPersonRig.yawOffsetRad = 0f
                            sim.thirdPersonRig.pitchRad = -0.16f
                            sim.thirdPersonRig.snapBehindSteward(sim.steward, sim.fieldRegistry, sim.volumetricCycle, 1.0f)
                        }
                        JSONObject()
                            .put("mode", "owl")
                            .put("owlId", owl?.animalId.orEmpty())
                            .put("owlState", owl?.avianFlightState?.name.orEmpty())
                            .put("owlX", (owl?.rootX ?: 0f).toDouble())
                            .put("owlY", (owl?.rootY ?: 0f).toDouble())
                            .put("owlZ", (owl?.rootZ ?: 0f).toDouble())
                            .put("rabbitStage", com.senvia.workspace.grove.GroveFaunaLineOfSightAndEthology.lastRabbitAlertStage)
                            .toString()
                    }
                    else -> {
                        sim.solarTracker.chronometer.manualHourOffset = 0.0f
                        sim.solarTracker.updateFromDiurnalAndSeason(sim.diurnalPhase, sim.microEcology.currentSeason)
                        "grove_showcase=reset"
                    }
                }
            }
            cmd == "craft_status" -> {
                val c = com.senvia.workspace.grove.SenviaStewardshipCraftAndScriptorium
                JSONObject()
                    .put("craftChapters", c.completedCraftChapterCount())
                    .put("rawFlax", c.rawFlaxBundles).put("spunThread", c.spunLinenThread).put("linenCloth", c.wovenLinenCloth)
                    .put("hasQuill", c.hasQuillPen).put("hasReedPen", c.hasReedPen)
                    .put("paperSheets", c.handmadePaperSheets).put("inkVials", c.inkVials).put("folios", c.manuscriptFoliosWritten)
                    .put("woodblocks", c.carvedWoodblocks).put("formeLocked", c.typesetFormeLocked).put("broadsheets", c.printedBroadsheets)
                    .toString()
            }
            cmd == "craft_demo_all" -> {
                val c = com.senvia.workspace.grove.SenviaStewardshipCraftAndScriptorium
                com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.carriedWoodLogs = maxOf(com.senvia.workspace.grove.SanctuaryStewardshipQuestEngine.carriedWoodLogs, 1)
                for (aid in listOf(
                    "GATHER_FLAX", "SPIN_FLAX_LINEN", "SPIN_FLAX_LINEN", "WEAVE_LINEN_CLOTH",
                    "COLLECT_EAGLE_FEATHER", "CRAFT_QUILL_PEN",
                    "GATHER_RIVER_REED", "CRAFT_REED_PEN", "CRAFT_REED_PEN",
                    "MAKE_PAPER_SHEETS", "BREW_CARBON_GALL_INK", "WRITE_MANUSCRIPT_FOLIO",
                    "CARVE_WOODBLOCK_MATRIX", "COMPOSE_TYPESET_FORME", "PULL_PRINTED_BROADSHEET",
                )) {
                    c.executeCraftAction(context, aid) {}
                }
                JSONObject()
                    .put("ok", true).put("craftChapters", c.completedCraftChapterCount())
                    .put("linenCloth", c.wovenLinenCloth).put("hasQuill", c.hasQuillPen).put("hasReedPen", c.hasReedPen)
                    .put("folios", c.manuscriptFoliosWritten).put("broadsheets", c.printedBroadsheets)
                    .toString()
            }
            cmd == "mind_status" -> {
                com.senvia.workspace.audio.SentiaTriadStateSpaceEngine.captureSnapshot(context, 0.35f).toJson()
            }
            cmd.startsWith("mind_scenario:") -> {
                val scId = cmdRaw.trim().substringAfter(':').trim()
                val snap = com.senvia.workspace.audio.SentiaTriadStateSpaceEngine.applyScenario(scId)
                com.senvia.workspace.audio.EngineEarActiveBus.notifyChanged()
                snap.toJson()
            }
            cmd == "atlas_status" -> {
                com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.formatCompactStatusJson()
            }
            cmd == "atlas_lineage" || cmd.startsWith("atlas_lineage:") -> {
                val tr = cmdRaw.trim().substringAfter(':', "").trim()
                com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.formatLineageDigestJson(tr)
            }
            cmd == "quicknav" -> {
                if (context is Activity) showQuickNavDialog(context, SenviaPreferences.activeTypeface(context))
                "quicknav=OPEN"
            }
            cmd == "potos_status" -> com.senvia.workspace.audio.PotosBiometricEngine.statusJsonString(context)
            cmd == "potos_boot" -> {
                if (context is Activity) com.senvia.workspace.audio.PotosBiometricVisorOverlay.replayBootCeremony(context)
                com.senvia.workspace.audio.PotosBiometricEngine.statusJsonString(context)
            }
            cmd == "potos_visor" -> {
                if (context is Activity) com.senvia.workspace.audio.PotosBiometricVisorOverlay.openInteractiveVisor(context)
                com.senvia.workspace.audio.PotosBiometricEngine.statusJsonString(context)
            }
            cmd.startsWith("potos_tap_bpm:") -> {
                val bpm = cmd.removePrefix("potos_tap_bpm:").toFloatOrNull() ?: 64f
                com.senvia.workspace.audio.PotosBiometricEngine.setSimulatedOrTappedBpm(context, bpm, markAsTactile = true)
                com.senvia.workspace.audio.PotosBiometricEngine.statusJsonString(context)
            }
            cmd.startsWith("potos_consent:") -> {
                val wire = cmd.removePrefix("potos_consent:").trim()
                val mode = com.senvia.workspace.audio.PotosBiometricEngine.PotosConsentMode.values()
                    .firstOrNull { it.wire == wire }
                    ?: com.senvia.workspace.audio.PotosBiometricEngine.PotosConsentMode.TACTILE_CADENCE_ONLY
                com.senvia.workspace.audio.PotosBiometricEngine.setConsentMode(context, mode)
                com.senvia.workspace.audio.PotosBiometricEngine.statusJsonString(context)
            }
            cmd == "potos_audit" -> {
                com.senvia.workspace.audio.PotosHumanCoordinationHub.attachAmbientLightSensor(context)
                com.senvia.workspace.audio.PotosHumanCoordinationHub.buildLiveGapAuditJson(context)
            }
            cmd == "potos_zeroize" -> com.senvia.workspace.audio.PotosPrivacyAndRetentionGuard.zeroizeAllBiometricState(context)
            cmd == "potos_ppg_start" -> {
                val ok = com.senvia.workspace.audio.PotosPpgSignalValidator.startOptInFingerPpgSession(context, useTorch = true)
                "{\"event\":\"potos_ppg_start\",\"started\":$ok,\"active\":${com.senvia.workspace.audio.PotosPpgSignalValidator.sessionActive}}"
            }
            cmd == "potos_ppg_stop" -> {
                com.senvia.workspace.audio.PotosPpgSignalValidator.stopFingerPpgSession()
                "{\"event\":\"potos_ppg_stop\",\"active\":false}"
            }
            cmd.startsWith("potos_style:") -> {
                val style = com.senvia.workspace.audio.PotosHumanCoordinationHub.PotosCommunicationStyle.fromId(cmd.removePrefix("potos_style:"))
                com.senvia.workspace.audio.PotosHumanCoordinationHub.setCommunicationStyle(context, style)
                "{\"event\":\"potos_style\",\"style\":\"${style.id}\",\"ttsRateMult\":${style.ttsRateMultiplier}}"
            }
            cmd.startsWith("potos_audio_sync:") -> {
                val on = cmd.removePrefix("potos_audio_sync:").trim() in setOf("on", "true", "1")
                com.senvia.workspace.audio.PotosHumanCoordinationHub.setAdaptiveAudioSyncEnabled(context, on)
                "{\"event\":\"potos_audio_sync\",\"enabled\":$on}"
            }
            cmd == "memory_audit" || cmd == "potos_memory_audit" -> {
                com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.memoryGovernanceAuditJson(context)
            }
            cmd == "memory_clear" || cmd == "potos_memory_clear" -> {
                com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.clearAll(context)
                "{\"event\":\"memory_clear\",\"ok\":true}"
            }
            cmd.startsWith("memory_passive:") || cmd.startsWith("potos_memory_passive:") -> {
                val on = cmd.substringAfter(':').trim() in setOf("on", "true", "1")
                com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.setPassiveMemoryConsentEnabled(context, on)
                "{\"event\":\"memory_passive\",\"passiveConsentEnabled\":$on}"
            }
            cmd == "braille_status" -> com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.statusJsonString(context)
            cmd.startsWith("braille_translate:") -> {
                val rest = cmdRaw.trim().substringAfter(':')
                val modeStr = rest.substringBefore(':', "grade2")
                val textStr = rest.substringAfter(':', "")
                val mode = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.BrailleGradeMode.fromId(modeStr)
                val cells = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.translateToBrailleCells(textStr, mode)
                val rev = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.translateFromBrailleCells(cells, mode)
                val uni = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.cellsToUnicodeString(cells)
                com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.activeGradeMode = mode
                com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.activeDisplayText = textStr
                com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.activePageIndex = 0
                val brf = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.translateToBrfAscii(textStr)
                JSONObject()
                    .put("event", "braille_translate")
                    .put("mode", mode.id)
                    .put("input", textStr)
                    .put("cellCount", cells.size)
                    .put("unicode", uni)
                    .put("brf", brf)
                    .put("reverse", rev)
                    .toString()
            }
            cmd.startsWith("braille_chord:") -> {
                val csv = cmdRaw.trim().substringAfter(':').trim()
                val ov = com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay
                var lastRes: com.senvia.workspace.hardware.SenviaBrailleTranslationCore.ChordActionResult? = null
                for (tok in csv.split(',')) {
                    val m = tok.trim().removePrefix("0x").toIntOrNull(if (tok.trim().startsWith("0x", true)) 16 else 10) ?: continue
                    val r = com.senvia.workspace.hardware.SenviaBrailleTranslationCore.PerkinsChordEngine.applyChord(ov.perkinsCells, m, ov.activeGradeMode)
                    ov.perkinsCells = r.cells.toMutableList()
                    lastRes = r
                }
                JSONObject()
                    .put("event", "braille_chord")
                    .put("cellCount", ov.perkinsCells.size)
                    .put("translated", lastRes?.translatedText.orEmpty())
                    .put("ttsEcho", lastRes?.ttsEcho.orEmpty())
                    .toString()
            }
            cmd.startsWith("braille_posture:") -> {
                val pId = cmdRaw.trim().substringAfter(':').trim()
                val p = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.AdvisementPosture.fromId(pId)
                com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.activePosture = p
                JSONObject().put("event", "braille_posture").put("posture", p.id).put("label", p.label).toString()
            }
            cmd.startsWith("braille_eval:") -> {
                val parts = cmdRaw.trim().substringAfter(':').split(':', limit = 4)
                val tierStr = parts.getOrNull(0)?.trim()?.uppercase(Locale.US).orEmpty()
                val topic = parts.getOrNull(1)?.trim().orEmpty().ifBlank { "adb_eval" }
                val conf = parts.getOrNull(2)?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.85f
                val msg = parts.getOrNull(3)?.replace('_', ' ')?.trim().orEmpty().ifBlank { "Advisement evaluation" }
                val tier = runCatching { com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.valueOf(tierStr) }
                    .getOrDefault(com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceTier.PROACTIVE_ADVICE_OFFER)
                val dec = com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.deliverCandidate(
                    context = context,
                    candidate = com.senvia.workspace.audio.SentiaSalienceAndAdvisementGate.UtteranceCandidate(
                        topicKey = topic, tier = tier, spokenText = msg, brailleSummaryText = msg,
                        utility01 = 0.86f, confidence01 = conf, urgency01 = 0.70f,
                    ),
                    repeatFriction = 3,
                )
                JSONObject()
                    .put("event", "braille_eval")
                    .put("verdict", dec.verdict.name)
                    .put("netScore", dec.netScore.toDouble())
                    .put("braille40", dec.braillePayload40)
                    .put("rationale", dec.rationale)
                    .toString()
            }
            cmd == "lang_status" -> {
                val spec = com.senvia.workspace.config.SenviaLocaleManager.activeLanguageSpec(context)
                val lex = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.lexiconFor(spec.code)
                "{\"event\":\"lang_status\",\"code\":\"${spec.code}\",\"bcp47\":\"${spec.bcp47Tag}\",\"rtl\":${spec.isRtl},\"senvia\":\"${lex.senviaNative}\",\"sentia\":\"${lex.sentiaNative}\",\"senviaPhoneme\":\"${lex.senviaTtsPhoneme}\",\"sentiaPhoneme\":\"${lex.sentiaTtsPhoneme}\"}"
            }
            cmd.startsWith("set_lang:") -> {
                val langArg = cmdRaw.trim().substringAfter(':').trim()
                com.senvia.workspace.config.SenviaLocaleManager.setConfiguredLanguage(context, langArg)
                if (context is Activity) {
                    com.senvia.workspace.config.SenviaLocaleManager.applyLocaleAndDirectionToActivity(context)
                    context.window?.decorView?.let { dv ->
                        com.senvia.workspace.config.SenviaPreferences.applyGlobalTypography(dv, context, forceTraversal = true)
                    }
                    context.recreate()
                }
                val spec = com.senvia.workspace.config.SenviaLocaleManager.activeLanguageSpec(context)
                "{\"event\":\"set_lang\",\"code\":\"${spec.code}\",\"rtl\":${spec.isRtl},\"native\":\"${spec.nativeName}\"}"
            }
            cmd == "tts_brand_preview" -> {
                val spec = com.senvia.workspace.config.SenviaLocaleManager.activeLanguageSpec(context)
                val lex = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.lexiconFor(spec.code)
                val text = "${lex.senviaNative} — ${lex.senviaMeaningGloss}. ${lex.sentiaNative} — ${lex.sentiaMeaningGloss}."
                com.senvia.workspace.audio.SenviaSystemTts.speak(context, text, urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
                "{\"event\":\"tts_brand_preview\",\"code\":\"${spec.code}\",\"spoken\":\"$text\"}"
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
        if (route !in setOf("cad", "cad_sketch", "cad_paint", "cad_masters", "cab_designer", "img_modeling", "circuit_lab")) {
            com.senvia.workspace.cad.SenviaCabLiveBuildAnimator.stopActiveAnimation(activity)
        }
        if (route in setOf(
                "home", "library", "timelines", "audio", "av_synth", "cymatics", "vdj", "midi_walkthrough",
                "apps", "term", "phone", "sentia", "files", "guard", "cfg", "config",
                "cluster", "nas", "obd", "obd_dtc", "potos_visor", "potos_boot", "braille",
            )
        ) {
            SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(activity)
            SenviaWavefrontObjCadStudioOverlay.closeIfOpen(activity)
            com.senvia.workspace.obd.SenviaObdDashboardOverlay.closeOverlayIfOpen(activity)
            SenviaClusterMeshOverlay.closeIfOpen(activity)
        }
        if (route !in setOf("ram_map", "treemap", "disk_io")) {
            com.senvia.workspace.files.SenviaDiskIoAndTreemapStudioOverlay.closeIfOpen(activity)
        }
        if (route != "rom_forge") {
            com.senvia.workspace.core.SenviaCustomRomForgeOverlay.closeIfOpen(activity)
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
            "atlas" -> {
                com.senvia.workspace.grove.SenviaWorldAtlasAndNavigationLineage.showWorldAtlasDialog(activity)
            }
            "sentia_mind" -> {
                com.senvia.workspace.audio.SentiaMindSharedBus.showDeepInspectorDialog(activity)
            }
            "robot" -> {
                com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.showEmbeddedAndCellRobotDialog(activity, tf)
            }
            "braille" -> {
                com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.open(activity)
            }
            "audio" -> SenviaNavigation.switchToTab(activity, SenviaAudioActivity::class.java)
            "av_synth", "cymatics" -> {
                val i = Intent(activity, SenviaAudioActivity::class.java).apply {
                    putExtra("senvia.ear_focus", "AV_SYNTH")
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                activity.startActivity(i)
            }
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
            "midi_masters_6" -> {
                EngineEarMastersWalkthrough.applyWalkthroughStage(6, activity, startPlayback = true)
                val i = Intent(activity, SenviaAudioActivity::class.java).apply {
                    putExtra("senvia.ear_focus", com.senvia.workspace.audio.EngineEarActiveBus.MOD_MIDI)
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                activity.startActivity(i)
            }
            "midi_tracks", "track_editor" -> {
                com.senvia.workspace.audio.EngineEarMidiTrackEditorOverlay.open(activity)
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
            "field_guides" -> {
                com.senvia.workspace.docs.SenviaFieldGuidesAndHandbooks.showFieldGuidesDialog(
                    activity, tf,
                    onLaunchCabLive = { arch -> com.senvia.workspace.cad.SenviaCabLiveBuildAnimator.startLiveAnimatedCabBuild(activity, tf, arch) },
                )
            }
            "world_heritage" -> {
                com.senvia.workspace.docs.SenviaFieldGuidesAndHandbooks.showFieldGuidesDialog(
                    activity, tf, initialVolumeId = "heritage",
                    onLaunchCabLive = { arch -> com.senvia.workspace.cad.SenviaCabLiveBuildAnimator.startLiveAnimatedCabBuild(activity, tf, arch) },
                )
            }
            "foldable_mode" -> {
                SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(activity, HomeFormFactorMode.FOLDABLE_DUAL_PANE)
                SenviaPreferences.setShellHomeMode(activity, SenviaPreferences.HOME_MODE_SIMPLE)
                SenviaNavigation.switchToTab(activity, SenviaHomeActivity::class.java)
            }
            "watch_mode" -> {
                SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(activity, HomeFormFactorMode.WATCH_COMPACT)
                SenviaPreferences.setShellHomeMode(activity, SenviaPreferences.HOME_MODE_SIMPLE)
                SenviaNavigation.switchToTab(activity, SenviaHomeActivity::class.java)
            }
            "cab_designer" -> {
                SenviaWavefrontObjCadStudioOverlay.open(activity)
                mainHandler.postDelayed({
                    com.senvia.workspace.cad.SenviaCabGenerativeAssemblyDesigner.showDesignerWalkthroughDialog(activity, tf) { asm ->
                        SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(asm)
                    }
                }, 180L)
            }
            "img_modeling" -> {
                SenviaWavefrontObjCadStudioOverlay.open(activity)
                mainHandler.postDelayed({
                    com.senvia.workspace.cad.SenviaCompositeImageModelingWorkflow.showCompositeModelingDialog(activity, tf) { res, bmp ->
                        SenviaWavefrontObjCadStudioOverlay.activeCanvas()?.customAlbedoBitmap = bmp
                        SenviaWavefrontObjCadStudioOverlay.applyCabAssemblyToActiveStudio(res.cabAssembly)
                    }
                }, 180L)
            }
            "stylus" -> com.senvia.workspace.stylus.SenviaStylusStudioOverlay.open(activity)
            "core_packages" -> com.senvia.workspace.core.SenviaCorePackagesOverlay.open(activity)
            "ram_sfs" -> com.senvia.workspace.core.SenviaCorePackagesOverlay.open(activity, "ram_sfs")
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
            "net_sql" -> com.senvia.workspace.firewall.SenviaNetworkSqlConsoleOverlay.open(activity)
            "vision_poll" -> com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller.showVisionPollerAndPeaceDialog(activity)
            "ram_map" -> com.senvia.workspace.files.SenviaDiskIoAndTreemapStudioOverlay.open(activity, "RAM_MIND")
            "treemap" -> com.senvia.workspace.files.SenviaDiskIoAndTreemapStudioOverlay.open(activity, "FILES")
            "disk_io" -> com.senvia.workspace.files.SenviaDiskIoAndTreemapStudioOverlay.open(activity, "DISK_IO")
            "rom_forge" -> com.senvia.workspace.core.SenviaCustomRomForgeOverlay.open(activity)
            "potos_visor" -> com.senvia.workspace.audio.PotosBiometricVisorOverlay.openInteractiveVisor(activity)
            "potos_boot" -> com.senvia.workspace.audio.PotosBiometricVisorOverlay.replayBootCeremony(activity)
            "cfg", "config" -> SenviaNavigation.switchToTab(activity, SenviaConfigActivity::class.java)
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
        return "QuickNav Routes: $routesStr | Manuals: senvia(1), user_guide(7), world_atlas_navigation(7), engine_ear(1), music_masters(7), cad_masters(7), masters_arts_sciences(7), guard(8), credits(7) | Live: route=$lastRoute lantern=${com.senvia.workspace.grove.StewardLanternLighting.lanternEnabled}(${(com.senvia.workspace.grove.StewardLanternLighting.fuelLevel01 * 100f).roundToInt()}%) midiPlaying=${EngineEarMidiEngine.seqPlaying} peak=${"%.1f".format(Locale.US, diag.peakDbfs)}dBFS bassLim=${"%.1f".format(Locale.US, latestMbLowGrDb)}dB guard=${com.senvia.workspace.firewall.SenviaGuardEngine.activePosture.id}(rules=${com.senvia.workspace.firewall.SenviaGuardEngine.rememberedRuleCount(context)}) obd=${obd.rpm}rpm/${obd.storedDtcCount}dtc clusterNodes=${SenviaClusterMeshEngine.activeRoster().size}"
    }

    fun showQuickNavDialog(activity: Activity, tf: Typeface, anchor: android.view.View? = null) {
        val coreOn = SenviaPreferences.sentiaCoreActiveCached
        val cats = listOf(
            com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxCategory(
                title = "🌿 World & Guides",
                accentArgb = com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN,
                items = listOf(
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🏠 Home Canopy Shell" }, closeOnSelect = true) { dispatchRoute(activity, "home") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌲 Sanctuary Grove 3D" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) { dispatchRoute(activity, "grove") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "📖 Field Guides & Handbooks (6 Vols)" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) { dispatchRoute(activity, "field_guides") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🏛 World Heritage Locales" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { dispatchRoute(activity, "world_heritage") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "📚 Canonical Library (79 Works)" }, closeOnSelect = true) { dispatchRoute(activity, "library") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🗺 World Atlas & Global Lineage" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { dispatchRoute(activity, "atlas") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🧠 Sentia Triad State Space & Key" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) { dispatchRoute(activity, "sentia_mind") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "⏳ Predicate Timelines" }, closeOnSelect = true) { dispatchRoute(activity, "timelines") },
                ),
            ),
            com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxCategory(
                title = "📐 CAD & CAB",
                accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD,
                items = listOf(
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "▶ Live Build: Desert Adobe Hut" }, accentArgb = 0xFF34D399.toInt(), closeOnSelect = true) { executeDebugCommand(activity, "cab_live_build:sonoran_desert_adobe_hut") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "▶ Live Build: Salish Longhouse" }, accentArgb = 0xFF34D399.toInt(), closeOnSelect = true) { executeDebugCommand(activity, "cab_live_build:salish_cedar_longhouse") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "▶ Live Build: Giza Pyramid" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) { executeDebugCommand(activity, "cab_live_build:giza_pyramid_complex") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🧊 Wavefront .OBJ CAD Studio" }, closeOnSelect = true) { dispatchRoute(activity, "cad") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎨 Raster/Vector/Texture Studio" }, closeOnSelect = true) { dispatchRoute(activity, "cad_paint") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🏗 CAB Assembly Designer" }, closeOnSelect = true) { dispatchRoute(activity, "cab_designer") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🖼 Img→CAB/CAD Modeling" }, accentArgb = 0xFF2DD4BF.toInt(), closeOnSelect = true) { dispatchRoute(activity, "img_modeling") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚡ Circuit Design & Callout Lab" }, closeOnSelect = true) { dispatchRoute(activity, "circuit_lab") },
                ),
            ),
            com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxCategory(
                title = "🎹 Audio & Sims",
                accentArgb = com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN,
                items = listOf(
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎹 Engine-Ear MIDI Studio" }, closeOnSelect = true) { dispatchRoute(activity, "audio") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌀 Generative AV Cymatic Synth" }, closeOnSelect = true) { dispatchRoute(activity, "av_synth") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎚 VDJ Multi-Codec Mixer" }, closeOnSelect = true) { dispatchRoute(activity, "vdj") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "✈ Flight Simulator" }, closeOnSelect = true) { dispatchRoute(activity, "flight") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🏎 Track Car Drive Sim" }, closeOnSelect = true) { dispatchRoute(activity, "drive") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🛰 Orbital ISS Space Sim" }, closeOnSelect = true) { dispatchRoute(activity, "space") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🤖 MechWarrior Combat Sim" }, closeOnSelect = true) { dispatchRoute(activity, "mech") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🤿 Underwater Reef & Sub" }, closeOnSelect = true) { dispatchRoute(activity, "reef") },
                ),
            ),
            com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxCategory(
                title = "🔧 Sys & Form",
                accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD,
                items = listOf(
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "📱 Home: Standard / Auto" }, closeOnSelect = true) { SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(activity, HomeFormFactorMode.AUTO); dispatchRoute(activity, "home") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "📖 Home: Foldable Dual-Pane" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { dispatchRoute(activity, "foldable_mode") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "⌚ Home: Watch Compact" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) { dispatchRoute(activity, "watch_mode") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "⬡ Home: Cognitive Hex Cockpit" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(activity, HomeFormFactorMode.AUTO)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(activity, AlternateHomeLayoutMode.COGNITIVE_HEX_COCKPIT)
                        dispatchRoute(activity, "home")
                    },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "✦ Home: Steward Console Altar" }, accentArgb = com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                        SenviaAdaptiveFormFactorAndEcoGovernor.setConfiguredMode(activity, HomeFormFactorMode.AUTO)
                        SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(activity, AlternateHomeLayoutMode.STEWARD_CONSOLE_ALTAR)
                        dispatchRoute(activity, "home")
                    },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🧠 Sentia AI WebUI & RAG" }, closeOnSelect = true) { dispatchRoute(activity, "sentia") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🛡 Guard Firewall & Audit" }, closeOnSelect = true) { dispatchRoute(activity, "guard") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🚗 OBD-II Cockpit & DTC" }, closeOnSelect = true) { dispatchRoute(activity, "obd") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌐 Cluster Mesh & NAS" }, closeOnSelect = true) { dispatchRoute(activity, "cluster") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "♥ POTOS Biometric Visor" }, accentArgb = 0xFFFF4D6D.toInt(), closeOnSelect = true) { dispatchRoute(activity, "potos_visor") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "⠿ Braille, HID & Blind TTS" }, accentArgb = 0xFF38BDF8.toInt(), closeOnSelect = true) { dispatchRoute(activity, "braille") },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚙ Config, Language & Donate" }, closeOnSelect = true) { dispatchRoute(activity, "config") },
                ),
            ),
            com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxCategory(
                title = "📡 ADB & Eco",
                accentArgb = if (coreOn) 0xFF34D399.toInt() else com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD,
                items = listOf(
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem(
                        { if (SenviaPreferences.sentiaCoreActiveCached) "⚡ SentiaCore: ACTIVE (Tap to Eco Pause 0 Hz)" else "🌙 SentiaCore: ECO PAUSED (Tap to Resume)" },
                        activeProvider = { SenviaPreferences.sentiaCoreActiveCached },
                        accentArgb = if (coreOn) 0xFF34D399.toInt() else com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD,
                    ) {
                        SenviaAdaptiveFormFactorAndEcoGovernor.toggleSentiaCoreEverywhere(activity)
                    },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem(
                        { if (streamEnabled) "⏹ Stop ADB Telemetry Stream" else "📡 Start ADB Stream ($STREAM_TAG)" },
                        activeProvider = { streamEnabled },
                        accentArgb = com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN,
                    ) {
                        setTelemetryStreamEnabled(activity, !streamEnabled)
                        Toast.makeText(activity, "ADB Stream: ${if (streamEnabled) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
                    },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "📋 Dump All Modules JSON" }, closeOnSelect = true) {
                        val f = SenviaAllModulesAdbInspector.buildAllModulesReport(activity).toString(2)
                        Log.i(STREAM_TAG, f)
                        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
                        AlertDialog.Builder(activity).setTitle("SENVIA All Modules Snapshot").setView(ScrollView(activity).apply {
                            addView(LinearLayout(activity).apply {
                                val p = (12 * d).roundToInt(); setPadding(p, p, p, p)
                                addView(TextView(activity).apply { typeface = Typeface.MONOSPACE; textSize = 8.4f; setTextIsSelectable(true); text = f })
                            })
                        }).setPositiveButton("OK", null).show()
                    },
                    com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.ToolboxItem({ "🔬 Epistemic Abstain & Pinouts" }, closeOnSelect = true) { dispatchRoute(activity, "abstain_walkthrough") },
                ),
            ),
        )
        val realAnchor = anchor?.takeIf { it.isAttachedToWindow && it !== activity.window?.decorView?.rootView }
        if (realAnchor != null) {
            com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup.show(
                context = activity,
                anchor = realAnchor,
                title = "🧭 QUICKNAV // TWO-LAYER TOOLBOX",
                categories = cats,
            )
            return
        }
        // When invoked programmatically (e.g., ADB `quicknav`), show centered transparent-window Two-Layer Dialog
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val dm = activity.resources.displayMetrics
        val dlg = android.app.Dialog(activity)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xF606151B.toInt(), com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD, 14f * d, 2)
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
        }
        val hdr = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        hdr.addView(TextView(activity).apply {
            text = "🧭 QUICKNAV // TWO-LAYER TOOLBOX"; typeface = Typeface.create(tf, Typeface.BOLD); textSize = 12.2f
            setTextColor(com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdr.addView(android.widget.Button(activity).apply {
            text = "✕ Done"; isAllCaps = false; textSize = 10.5f; minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF281216.toInt(), 0xFFEF4444.toInt(), 9f * d, 1)
            setTextColor(android.graphics.Color.WHITE)
            setOnClickListener { dlg.dismiss() }
        })
        panel.addView(hdr)
        val catRow = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, (6 * d).roundToInt(), 0, (4 * d).roundToInt()) }
        val itemsCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val itemsScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.42f).roundToInt())
            addView(itemsCol)
        }
        panel.addView(catRow)
        panel.addView(android.view.View(activity).apply {
            setBackgroundColor(com.senvia.workspace.ui.SenviaUiChrome.BORDER_TEAL)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1f * d).roundToInt().coerceAtLeast(1)).apply { bottomMargin = (6 * d).roundToInt() }
        })
        panel.addView(itemsScroll)
        var selCat = 0
        fun rebuild() {
            catRow.removeAllViews(); itemsCol.removeAllViews()
            cats.chunked(3).forEachIndexed { rIdx, chunk ->
                val r = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (4 * d).roundToInt() }
                }
                chunk.forEachIndexed { cIdx, cat ->
                    val idx = rIdx * 3 + cIdx
                    val sel = idx == selCat
                    r.addView(android.widget.Button(activity).apply {
                        text = cat.title; typeface = tf; textSize = 9.4f; isAllCaps = false; maxLines = 1
                        minHeight = 0; minimumHeight = 0
                        setPadding((6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt())
                        background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(if (sel) 0xFF174A54.toInt() else 0xFF0A1D24.toInt(), if (sel) cat.accentArgb else com.senvia.workspace.ui.SenviaUiChrome.BORDER_TEAL, 9f * d, if (sel) 2 else 1)
                        setTextColor(if (sel) cat.accentArgb else com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0) }
                        setOnClickListener { selCat = idx; rebuild() }
                    })
                }
                repeat(3 - chunk.size) { r.addView(android.view.View(activity).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }) }
                catRow.addView(r)
            }
            cats[selCat].items.forEach { item ->
                itemsCol.addView(android.widget.Button(activity).apply {
                    text = item.labelProvider(); typeface = tf; textSize = 10.6f; isAllCaps = false
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                    minHeight = 0; minimumHeight = 0
                    setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
                    background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(0xFF0D242C.toInt(), item.accentArgb, 10f * d, 1)
                    setTextColor(com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (5 * d).roundToInt() }
                    setOnClickListener {
                        if (item.closeOnSelect) dlg.dismiss()
                        item.onSelect()
                        if (!item.closeOnSelect) rebuild()
                    }
                })
            }
        }
        rebuild()
        dlg.setContentView(panel)
        dlg.window?.setLayout((dm.widthPixels * 0.94f).roundToInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dlg.show()
    }
}
