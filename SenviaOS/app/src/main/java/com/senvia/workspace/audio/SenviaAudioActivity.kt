package com.senvia.workspace.audio

import android.text.TextUtils
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.config.SenviaComponentManager
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.grove.GroveObjectType
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.ui.WorkspaceNavBar
import com.senvia.workspace.webui.SenviaWebUiActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class SenviaAudioActivity : Activity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    @Volatile private var uiActive = false
    private var lastObservedRetainedClipCount: Int = -1
    private var activeScrollView: ScrollView? = null
    private val openModules = LinkedHashSet<String>()
    private var verboseSpectralOpen = false

    private val tileHeaderButtons = HashMap<String, Pair<Button, String>>()
    private val tileBodyCards = HashMap<String, LinearLayout>()
    private val tileWrappers = HashMap<String, LinearLayout>()
    private var activeMediaDeck: SenviaMediaDeckView? = null
    private var pendingMediaFolder: File? = null
    private var pendingMediaFolderLabel: String = ""
    private var srRowContainer: LinearLayout? = null
    private var activeMachineHeaderTv: TextView? = null
    private var profBarRowContainer: LinearLayout? = null
    private var modelPillsRowContainer: LinearLayout? = null
    private var ttsEngineSummaryTv: TextView? = null
    private var ttsGenderRowContainer: LinearLayout? = null
    private var ttsSpeakBtn: Button? = null
    private val mediaHudTicker: Runnable = object : Runnable {
        override fun run() {
            if (isUiReadyForUpdates() && openModules.contains(EngineEarActiveBus.MOD_PLAYER)) {
                activeMediaDeck?.refreshHud(SenviaAudioPlayer.state)
                uiHandler.postDelayed(this, if (SenviaAudioPlayer.state.playing) 240L else 2500L)
            }
        }
    }

    private lateinit var earStatusText: TextView
    private lateinit var earMetricsText: TextView
    private lateinit var temporalLiveText: TextView
    private lateinit var temporalClipsCol: LinearLayout
    private lateinit var arbStatusText: TextView
    private lateinit var ontoPromptText: TextView
    private lateinit var earToggleBtn: Button
    private lateinit var recWavBtn: Button
    private lateinit var eqSpectrumView: EqSpectrumAnalyzerView
    private var spectrumHoldSummaryTv: TextView? = null
    private var certaintyGatePillBtn: Button? = null

    private lateinit var ttsInput: EditText
    private lateinit var voiceModulatorView: ConsoleVoiceModulatorView
    private var voicePreset: String = SenviaPreferences.TTS_VOICE_CONSOLE_BARITONE

    private fun isUiReadyForUpdates(): Boolean =
        uiActive && !isFinishing && !isDestroyed

    private var audioDiagModeActive: Boolean = false

    private fun queryMusicStreamVolumePct(): Int = runCatching {
        val am = getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return@runCatching 100
        val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        val maxV = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        ((cur * 100f) / maxV).roundToInt().coerceIn(0, 100)
    }.getOrDefault(100)

    private fun formatFullAudioDiagnosticsSummary(diag: EngineEarMidiEngine.AudioBusDiagnosticsSnapshot): String {
        val volPct = queryMusicStreamVolumePct()
        val micState = if (EngineEarBridge.isCapturing) "MIC:LIVE" else "MIC:OFF"
        val playerSt = if (SenviaAudioPlayer.state.playing) "PLAYER:PLAYING" else "PLAYER:IDLE"
        return buildString {
            append(diag.shortOverlayLine(volPct))
            appendLine()
            append("Streams: ").append(micState).append(" • ").append(playerSt)
            append(" • SynthSeq:").append(if (diag.seqPlaying) "ON(${diag.arpModeLabel})" else "OFF")
            append(" • Gate(K=").append(if (diag.keyboardGate) "1" else "0")
            append(",XY=").append(if (diag.padGate) "1" else "0").append(")")
            append(" • Bus: ").append(diag.blockerSummary)
        }
    }

    private val synthSpectrumUiListener: (IntArray, EngineEarMidiEngine.AudioBusDiagnosticsSnapshot) -> Unit = { bands16, diag ->
        if (isUiReadyForUpdates() && ::eqSpectrumView.isInitialized) {
            val volPct = queryMusicStreamVolumePct()
            eqSpectrumView.diagnosticsBannerLine = diag.shortOverlayLine(volPct)
            eqSpectrumView.diagnosticsHealthy = diag.audioTrackHealthy && volPct > 0 && !diag.blockerSummary.startsWith("Gate")
            if (!EngineEarBridge.isCapturing && !SenviaAudioPlayer.state.playing) {
                eqSpectrumView.pushSpectrum(bands16)
            } else if (audioDiagModeActive) {
                eqSpectrumView.invalidate()
            }
            if (audioDiagModeActive) {
                spectrumHoldSummaryTv?.text = formatFullAudioDiagnosticsSummary(diag)
            }
        }
    }

    private val playbackSpectrumUiListener = SenviaPlaybackSpectrumBus.SpectrumListener { bands16, _ ->
        uiHandler.post {
            if (isUiReadyForUpdates() && !EngineEarBridge.isCapturing && ::eqSpectrumView.isInitialized) {
                eqSpectrumView.pushSpectrum(bands16)
            }
        }
    }

    private val earLiveSnapshotUiListener: (EngineEarBridge.EarSnapshot) -> Unit = { snap ->
        onEarMicFrame(snap)
    }

    private val modulatorUiListener = EngineEarBridge.ModulatorListener { low, mid, high ->
        uiHandler.post {
            if (isUiReadyForUpdates() && ::voiceModulatorView.isInitialized) {
                voiceModulatorView.updateBars(low, mid, high)
            }
        }
    }

    private val playerCallback: (SenviaAudioPlayer.PlayerState, EngineEarBridge.EarSnapshot?) -> Unit = { _, earSnap ->
        uiHandler.post {
            if (isUiReadyForUpdates()) {
                if (earSnap != null && !EngineEarBridge.isCapturing) {
                    if (::eqSpectrumView.isInitialized) {
                        eqSpectrumView.pushSpectrum(earSnap.bands16)
                    }
                    if (::earMetricsText.isInitialized) {
                        earMetricsText.text = formatSnapshot(earSnap)
                    }
                    if (::temporalLiveText.isInitialized) {
                        temporalLiveText.text = formatTemporalSummary(earSnap)
                    }
                    if (::arbStatusText.isInitialized) {
                        arbStatusText.text = earSnap.worthinessReason
                    }
                    if (::ontoPromptText.isInitialized && earSnap.ontologicalPrompt.isNotBlank()) {
                        ontoPromptText.text = earSnap.ontologicalPrompt
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        uiActive = true
    }

    override fun onResume() {
        super.onResume()
        uiActive = true
        SentiaMindSharedBus.userState.setForegroundModule("AUDIO")
        voicePreset = SenviaPreferences.ttsVoicePreset(this)
        EngineEarBridge.addEarSnapshotListener(earLiveSnapshotUiListener)
        EngineEarBridge.addModulatorListener(modulatorUiListener)
        EngineEarMidiEngine.registerSynthSpectrumListener(synthSpectrumUiListener)
        SenviaPlaybackSpectrumBus.addListener(playbackSpectrumUiListener)
        if (::voiceModulatorView.isInitialized) {
            voiceModulatorView.setModulatorPalette(voicePreset)
        }
        window?.decorView?.findViewById<View>(android.R.id.content)?.let {
            SenviaPreferences.applyGlobalTypography(it, this)
        }
        activeMediaDeck?.refreshQueue()
        activeMediaDeck?.refreshHud(SenviaAudioPlayer.state)
        syncPlayerViewportState()
    }

    override fun onPause() {
        EngineEarBridge.removeEarSnapshotListener(earLiveSnapshotUiListener)
        EngineEarBridge.removeModulatorListener(modulatorUiListener)
        EngineEarMidiEngine.unregisterSynthSpectrumListener(synthSpectrumUiListener)
        SenviaPlaybackSpectrumBus.removeListener(playbackSpectrumUiListener)
        EngineEarMidiEngine.flushRetainedCurrentSongNow()
        EngineEarMidiEngine.setDiagnosticsMonitorActive(false)
        uiHandler.removeCallbacks(mediaHudTicker)
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = false
        super.onPause()
    }

    override fun onStop() {
        uiActive = false
        EngineEarBridge.removeEarSnapshotListener(earLiveSnapshotUiListener)
        EngineEarBridge.removeModulatorListener(modulatorUiListener)
        SenviaPlaybackSpectrumBus.removeListener(playbackSpectrumUiListener)
        uiHandler.removeCallbacks(mediaHudTicker)
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = false
        super.onStop()
    }

    override fun onDestroy() {
        uiActive = false
        EngineEarBridge.removeEarSnapshotListener(earLiveSnapshotUiListener)
        EngineEarBridge.removeModulatorListener(modulatorUiListener)
        uiHandler.removeCallbacksAndMessages(null)
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = false
        activeMediaDeck = null
        tileHeaderButtons.clear()
        tileBodyCards.clear()
        tileWrappers.clear()
        srRowContainer = null
        activeMachineHeaderTv = null
        profBarRowContainer = null
        modelPillsRowContainer = null
        ttsEngineSummaryTv = null
        ttsGenderRowContainer = null
        ttsSpeakBtn = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            intent.getStringExtra("senvia.ear_focus")?.takeIf { it.isNotBlank() }?.let { focusKey ->
                expandTileIfClosed(focusKey)
                val d = resources.displayMetrics.density.coerceAtLeast(1f)
                activeScrollView?.post {
                    tileWrappers[focusKey]?.let { wView ->
                        activeScrollView?.smoothScrollTo(0, (wView.top - (4 * d).toInt()).coerceAtLeast(0))
                    }
                }
            }
            intent.getStringExtra("senvia_cmd")?.takeIf { it.isNotBlank() }?.let { cmd ->
                com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.executeDebugCommand(this, cmd)
            }
            activeMediaDeck?.refreshQueue()
            activeMediaDeck?.refreshHud(SenviaAudioPlayer.state)
            syncPlayerViewportState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SenviaUiChrome.applyImmersiveSystemBars(this)
        // Permissions are strictly contextual: RECORD_AUDIO is requested only when tapping Listen/Record,
        // and external file picking uses SAF ACTION_OPEN_DOCUMENT without startup storage popups.
        if (SenviaAudioPlayer.queueSnapshot().isEmpty()) {
            val folders = SenviaAudioPlayer.discoverAudioFolders(this)
            for ((_, dir) in folders) {
                if (SenviaAudioPlayer.isSharedPublicAudioFolder(dir) && !SenviaAudioPlayer.hasSharedAudioReadAccess(this)) {
                    continue
                }
                if (SenviaAudioPlayer.loadFolderQueue(dir, this) > 0) break
            }
        }
        // Only open a specific module on launch if explicitly deep-linked from Home Cognitive Core;
        // otherwise all collapsible modules start closed cleanly in fixed order!
        intent?.getStringExtra("senvia.ear_focus")?.takeIf { it.isNotBlank() }?.let {
            openModules.add(it)
        }
        renderUi()
    }

    private fun renderUi() {
        val savedScrollY = activeScrollView?.scrollY ?: 0
        val tf = SenviaPreferences.activeTypeface(this)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val basePadH = (10 * d).toInt()
        val basePadTop = (12 * d).toInt()
        val basePadBot = (10 * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(basePadH, basePadTop, basePadH, basePadBot)
        }
        root.addView(WorkspaceNavBar.create(this, activeTab = "audio"))

        tileWrappers.clear()
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = (6 * d).toInt()
            }
        }
        activeScrollView = scroll

        // Sim-style 100%-visible wrapped control bar + Persistent 2-Layer Audio Toolbox
        val hubFlow = SenviaWrapFlowLayout(this, 6f, 6f).apply {
            setPadding(0, (6 * d).toInt(), 0, (4 * d).toInt())
        }
        fun focusAndScrollToModule(targetKey: String) {
            expandTileIfClosed(targetKey)
            scroll.post {
                tileWrappers[targetKey]?.let { wView ->
                    scroll.smoothScrollTo(0, (wView.top - (4 * d).toInt()).coerceAtLeast(0))
                }
            }
        }
        val quickHubSpecs = listOf(
            Triple(EngineEarActiveBus.MOD_PLAYER, "🎵 Media Player", SenviaUiChrome.PRIMARY_CYAN),
            Triple(EngineEarActiveBus.MOD_VDJ, "🎛 VDJ Mixer", 0xFFE879F9.toInt()),
            Triple(EngineEarActiveBus.MOD_RECORDER, "📊 Live EQ", SenviaUiChrome.PRIMARY_CYAN),
            Triple(EngineEarActiveBus.MOD_MIDI, "🥁 Drum & MIDI", SenviaUiChrome.ACCENT_GOLD),
            Triple("AV_SYNTH", "🌀 AV Synth", 0xFF34D399.toInt()),
            Triple("TTS", "🗣 Voice TTS", SenviaUiChrome.ACCENT_GOLD),
        )
        for ((mKey, mLabel, mCol) in quickHubSpecs) {
            hubFlow.addView(smallPill(mLabel, mCol, openModules.contains(mKey), tf) {
                focusAndScrollToModule(mKey)
            })
        }
        val audioToolboxBtn = smallPill("⚙ Options ▾", SenviaUiChrome.ACCENT_GOLD, true, tf) {}
        audioToolboxBtn.setOnClickListener { anchorView ->
            SenviaTwoLayerToolboxPopup.show(
                context = this,
                anchor = anchorView,
                title = "AUDIO STUDIO // OPTIONS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Extra Studios & Layout",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "✨ Generative AV Synth" },
                                activeProvider = { openModules.contains("AV_SYNTH") },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) { focusAndScrollToModule("AV_SYNTH") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧠 Sentia Mind & Pixel" },
                                activeProvider = { openModules.contains("SENTIA_MIND") },
                                accentArgb = 0xFF22C55E.toInt(),
                            ) { focusAndScrollToModule("SENTIA_MIND") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🔧 Mechanic's Ear Profiles" },
                                activeProvider = { openModules.contains("TEMPORAL") },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { focusAndScrollToModule("TEMPORAL") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧠 Engine Models & Arbitrator" },
                                activeProvider = { openModules.contains("MODELS") },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) { focusAndScrollToModule("MODELS") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⊟ Collapse All Tiles" },
                                activeProvider = { openModules.isEmpty() },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) {
                                openModules.clear()
                                for ((k, body) in tileBodyCards) {
                                    body.visibility = View.GONE
                                    tileHeaderButtons[k]?.let { (b, t) -> b.text = "[+] $t" }
                                }
                                syncPlayerViewportState()
                                scroll.smoothScrollTo(0, 0)
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Media & Video Deck",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (SenviaAudioPlayer.state.playing) "⏸ Pause Playback" else "▶ Play Track" },
                                activeProvider = { SenviaAudioPlayer.state.playing },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                SenviaAudioPlayer.togglePlayPause()
                                val st = SenviaAudioPlayer.state
                                EngineEarActiveBus.setPlayerState(st.playing, st.trackTitle, keepPinnedWhenPaused = true)
                                renderPlayerState()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⏭ Next Track" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                SenviaAudioPlayer.nextTrack()
                                renderPlayerState()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⏮ Previous Track" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                SenviaAudioPlayer.prevTrack()
                                renderPlayerState()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Open Audio / Video File" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { launchAudioMediaFilePicker() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⧉ Pop Video Window" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { SenviaVideoPlayerUi.showCognitiveCoreVideoPopupDialog(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⛶ Fullscreen Video" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { SenviaVideoPlayerUi.showFullscreenVideoDialog(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "EQ f(x) Visualizer Equation" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { SenviaDspEquationEngine.showDspEquationEditorDialog(this, tf) { activeMediaDeck?.refreshHud() } },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Mic & Voice Controls",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (EngineEarBridge.isCapturing) "⏹ Stop Live Mic" else "🎙 Listen (Live Mic)" },
                                activeProvider = { EngineEarBridge.isCapturing },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { toggleEngineEar(startRec = false) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (EngineEarBridge.isRecording) "⏹ Save WAV Clip" else "⏺ Record Studio WAV" },
                                activeProvider = { EngineEarBridge.isRecording },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) { toggleWavRecording() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🎤 Sentia Voice Command" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { SenviaSpeechCommandOverlay.open(this) },
                        ),
                    ),
                ),
            )
        }
        hubFlow.addView(audioToolboxBtn)
        root.addView(hubFlow)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setPadding((2 * d).toInt(), (4 * d).toInt(), (2 * d).toInt(), (24 * d).toInt())
        }

        // Fixed-order collapsible Engine Ear tile helper (reads authoritative `openModules` directly so auto-expand never desyncs!)
        fun wrapCollapsibleEarTile(
            hostCol: LinearLayout,
            modKey: String,
            headerTitle: String,
            bodyCard: LinearLayout,
        ): LinearLayout {
            val wrapper = LinearLayout(this).apply {
                tag = "ear_tile_$modKey"
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (9 * d).toInt() }
            }
            val initOpen = openModules.contains(modKey)
            bodyCard.visibility = if (initOpen) View.VISIBLE else View.GONE
            val hdrBtn = Button(this).apply {
                typeface = tf
                textSize = 9.8f
                isAllCaps = false
                setSingleLine(true)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.PRIMARY_CYAN, 14f * d, 2)
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "${if (initOpen) "[-] " else "[+] "}$headerTitle"
                setOnClickListener {
                    val nowOpen = !openModules.contains(modKey)
                    if (nowOpen) openModules.add(modKey) else openModules.remove(modKey)
                    bodyCard.visibility = if (nowOpen) View.VISIBLE else View.GONE
                    text = "${if (nowOpen) "[-] " else "[+] "}$headerTitle"
                    if (modKey == EngineEarActiveBus.MOD_PLAYER) syncPlayerViewportState()
                    if (modKey == "AV_SYNTH" && !nowOpen) {
                        if (EngineEarMidiEngine.seqPlaying) {
                            EngineEarMidiEngine.stopGenerativeAvArp()
                        } else {
                            EngineEarMidiEngine.stopAllAvSynthAndVoices()
                        }
                    }
                }
            }
            tileHeaderButtons[modKey] = hdrBtn to headerTitle
            tileBodyCards[modKey] = bodyCard
            tileWrappers[modKey] = wrapper
            wrapper.addView(hdrBtn)
            wrapper.addView(bodyCard)
            hostCol.addView(wrapper)
            return wrapper
        }

        // Module 1: EQ Spectrum Analyzer & Listen/Record (Verbose Spectral Reasoning collapsed inside!)
        val earCard = cardPanel()
        earStatusText = TextView(this).apply {
            typeface = tf
            textSize = 10.0f
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = currentEarHeaderText(EngineEarBridge.latest)
        }
        earCard.addView(earStatusText)

        val respProfile = SenviaResponsiveMetrics.of(this)
        eqSpectrumView = EqSpectrumAnalyzerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, respProfile.spectrumHeightPx).apply {
                topMargin = (6 * d).toInt()
                bottomMargin = (5 * d).toInt()
            }
        }
        earCard.addView(eqSpectrumView)

        // Certainty Threshold Gate & 7.0s Detection Hold Banner (wraps whole pills cleanly on compact widths!)
        val certHoldBar = com.senvia.workspace.ui.SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 0, 0, (6 * d).toInt())
        }
        val gateBtn = smallPill(
            "🎯 Gate: ${SenviaMusicGenreDetector.certaintyPreset.label}",
            SenviaUiChrome.ACCENT_GOLD,
            true,
            tf,
        ) {
            val nextGate = SenviaMusicGenreDetector.cycleCertaintyPreset()
            certaintyGatePillBtn?.text = "🎯 Gate: ${nextGate.label}"
            spectrumHoldSummaryTv?.text = EngineEarBridge.formatHeldBioOrSpectrumSummary()
            eqSpectrumView.invalidate()
        }
        certaintyGatePillBtn = gateBtn
        certHoldBar.addView(gateBtn)
        certHoldBar.addView(smallPill("✕ Clear Hold", SenviaUiChrome.BORDER_TEAL, false, tf) {
            SenviaMusicGenreDetector.clearHeldObservation()
            EngineEarBridge.clearHeldBioDetection()
            spectrumHoldSummaryTv?.text = SenviaMusicGenreDetector.recentDetectionsSummary()
            eqSpectrumView.invalidate()
        })
        lateinit var diagBtn: Button
        diagBtn = smallPill(
            if (audioDiagModeActive) "🩺 Diag: ON" else "🩺 Audio Diag",
            SenviaUiChrome.PRIMARY_CYAN,
            audioDiagModeActive,
            tf,
        ) {
            audioDiagModeActive = !audioDiagModeActive
            eqSpectrumView.diagnosticsModeEnabled = audioDiagModeActive
            EngineEarMidiEngine.setDiagnosticsMonitorActive(audioDiagModeActive, this@SenviaAudioActivity)
            val snap = EngineEarMidiEngine.latestBusDiagnostics
            eqSpectrumView.diagnosticsBannerLine = snap.shortOverlayLine(queryMusicStreamVolumePct())
            diagBtn.text = if (audioDiagModeActive) "🩺 Diag: ON" else "🩺 Audio Diag"
            spectrumHoldSummaryTv?.text = if (audioDiagModeActive) {
                formatFullAudioDiagnosticsSummary(snap)
            } else {
                EngineEarBridge.formatHeldBioOrSpectrumSummary()
            }
            eqSpectrumView.invalidate()
        }
        certHoldBar.addView(diagBtn)
        certHoldBar.addView(smallPill("⚡ Unblock Bus", SenviaUiChrome.ACCENT_GOLD, true, tf) {
            val msg = EngineEarMidiEngine.unblockAndResetAudioBus(this@SenviaAudioActivity)
            audioDiagModeActive = true
            eqSpectrumView.diagnosticsModeEnabled = true
            diagBtn.text = "🩺 Diag: ON"
            EngineEarMidiEngine.setDiagnosticsMonitorActive(true, this@SenviaAudioActivity)
            spectrumHoldSummaryTv?.text = msg + " • " + formatFullAudioDiagnosticsSummary(EngineEarMidiEngine.latestBusDiagnostics)
            eqSpectrumView.invalidate()
        })
        earCard.addView(certHoldBar)

        val holdTv = TextView(this).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            background = SenviaUiChrome.roundedPanel(0xFF071A20.toInt(), SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
            setPadding((10 * d).toInt(), (7 * d).toInt(), (10 * d).toInt(), (7 * d).toInt())
            text = EngineEarBridge.formatHeldBioOrSpectrumSummary()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        spectrumHoldSummaryTv = holdTv
        earCard.addView(holdTv)

        // Primary Listen / Record Controls always visible right beneath Spectrum EQ!
        val captureRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }
        earToggleBtn = Button(this).apply {
            typeface = tf
            textSize = 11f
            isAllCaps = false
            text = if (EngineEarBridge.isCapturing) "Stop Listen" else "Listen (Live Mic)"
            background = SenviaUiChrome.roundedPanel(0xFF13333A.toInt(), SenviaUiChrome.PRIMARY_CYAN, 16f, 2)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(16, 13, 16, 13)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 6 }
            setOnClickListener { toggleEngineEar(startRec = false) }
        }
        captureRow.addView(earToggleBtn)

        recWavBtn = Button(this).apply {
            typeface = tf
            textSize = 11f
            isAllCaps = false
            val recOn = EngineEarBridge.isRecording
            text = if (recOn) "■ STOP WAV" else "● REC WAV"
            background = SenviaUiChrome.roundedPanel(
                if (recOn) 0xFF3B1218.toInt() else 0xFF221317.toInt(),
                Color.parseColor("#EF4444"),
                16f,
                2,
            )
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(16, 13, 16, 13)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 6 }
            setOnClickListener { toggleWavRecording() }
        }
        captureRow.addView(recWavBtn)
        earCard.addView(captureRow)

        // Live Audio 3-Band EQ Strip (applies RBJ zero-latency Low/Mid/High shaping to Live Mic + Recorded WAV!)
        val liveEqBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF06161C.toInt(), SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
            setPadding((9 * d).toInt(), (6 * d).toInt(), (9 * d).toInt(), (6 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (6 * d).toInt() }
        }
        val liveEqHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val liveEqSummaryTv = TextView(this).apply {
            typeface = tf; textSize = 9.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = String.format(
                java.util.Locale.US,
                "LIVE 3-BAND EQ  LO %+.0f • MID %+.0f • HI %+.0f dB",
                SenviaLiveAudioEqProcessor.liveLowGainDb,
                SenviaLiveAudioEqProcessor.liveMidGainDb,
                SenviaLiveAudioEqProcessor.liveHighGainDb,
            )
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val eqSeekRefs = ArrayList<android.widget.SeekBar>(3)
        liveEqHdr.addView(liveEqSummaryTv)
        liveEqHdr.addView(smallPill("0 dB Flat", SenviaUiChrome.BORDER_TEAL, false, tf) {
            SenviaLiveAudioEqProcessor.resetFlat()
            for (sb in eqSeekRefs) sb.progress = 15
            liveEqSummaryTv.text = "LIVE 3-BAND EQ  LO +0 • MID +0 • HI +0 dB"
            eqSpectrumView.invalidate()
        })
        liveEqBox.addView(liveEqHdr)
        val liveEqSlidersRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bandMeta = arrayOf(
            "LO" to SenviaLiveAudioEqProcessor.liveLowGainDb,
            "MID" to SenviaLiveAudioEqProcessor.liveMidGainDb,
            "HI" to SenviaLiveAudioEqProcessor.liveHighGainDb,
        )
        for ((bIdx, pair) in bandMeta.withIndex()) {
            val colB = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val bLbl = TextView(this).apply {
                typeface = tf; textSize = 8.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
                gravity = Gravity.CENTER_HORIZONTAL
                text = String.format(java.util.Locale.US, "%s %+.0fdB", pair.first, pair.second)
            }
            val sb = android.widget.SeekBar(this).apply {
                max = 30
                progress = (pair.second + 15f).roundToInt().coerceIn(0, 30)
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val db = (p - 15).toFloat()
                        when (bIdx) {
                            0 -> SenviaLiveAudioEqProcessor.liveLowGainDb = db
                            1 -> SenviaLiveAudioEqProcessor.liveMidGainDb = db
                            else -> SenviaLiveAudioEqProcessor.liveHighGainDb = db
                        }
                        bLbl.text = String.format(java.util.Locale.US, "%s %+.0fdB", pair.first, db)
                        liveEqSummaryTv.text = String.format(
                            java.util.Locale.US,
                            "LIVE 3-BAND EQ  LO %+.0f • MID %+.0f • HI %+.0f dB",
                            SenviaLiveAudioEqProcessor.liveLowGainDb,
                            SenviaLiveAudioEqProcessor.liveMidGainDb,
                            SenviaLiveAudioEqProcessor.liveHighGainDb,
                        )
                        if (::eqSpectrumView.isInitialized) eqSpectrumView.invalidate()
                    }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: android.widget.SeekBar?) = Unit
                })
            }
            eqSeekRefs.add(sb)
            colB.addView(bLbl)
            colB.addView(sb)
            liveEqSlidersRow.addView(colB)
        }
        liveEqBox.addView(liveEqSlidersRow)
        earCard.addView(liveEqBox)

        // Inner Collapsible Drawer for Verbose Spectral Reasoning, Sample Rate & Engrams
        val verboseBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (verboseSpectralOpen) View.VISIBLE else View.GONE
            setPadding(0, 8, 0, 0)
        }
        val verboseToggleBtn = Button(this).apply {
            typeface = tf
            textSize = 10f
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minHeight = 0; minimumHeight = 0
            setPadding(14, 9, 14, 9)
            background = SenviaUiChrome.roundedPanel(0xFF07161A.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "${if (verboseSpectralOpen) "[-] " else "[+] "}Verbose Spectral Reasoning & Engram Controls"
            setOnClickListener {
                verboseSpectralOpen = !verboseSpectralOpen
                verboseBody.visibility = if (verboseSpectralOpen) View.VISIBLE else View.GONE
                text = "${if (verboseSpectralOpen) "[-] " else "[+] "}Verbose Spectral Reasoning & Engram Controls"
            }
        }
        earCard.addView(verboseToggleBtn)

        earMetricsText = TextView(this).apply {
            typeface = tf
            textSize = 9.5f
            setLineSpacing(2.0f, 1.08f)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, 6, 0, 8)
            text = formatSnapshot(EngineEarBridge.latest)
        }
        verboseBody.addView(earMetricsText)

        ontoPromptText = TextView(this).apply {
            typeface = tf
            textSize = 9.4f
            setLineSpacing(2.0f, 1.08f)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            background = SenviaUiChrome.roundedPanel(0xFF051215.toInt(), SenviaUiChrome.BORDER_TEAL, 14f, 1)
            setPadding(12, 9, 12, 9)
            setTextIsSelectable(true)
            text = EngineEarBridge.pollCurrentSoundPrompt().ifBlank {
                "[ENV_HORIZON: standby | tap Listen (Live Mic) or Play Audio to compute D0-D3 determinism & awareness bounds]"
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 10 }
        }
        verboseBody.addView(ontoPromptText)

        val ontoScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 8)
        }
        val ontoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ontoRow.addView(smallPill("Send Sound -> Sentia", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            val sp = EngineEarBridge.pollCurrentSoundPrompt().ifBlank { ontoPromptText.text?.toString().orEmpty() }
            startActivity(
                Intent(this, SenviaWebUiActivity::class.java).apply {
                    putExtra(SenviaWebUiActivity.EXTRA_SOUND_PROMPT, sp)
                }
            )
        })
        ontoRow.addView(smallPill("Engrams (Memory)", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            showEngramRegistryDialog()
        })
        ontoRow.addView(smallPill("Dream Prune (0.85x)", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            val pruned = EngineEarBridge.pruneWeakEngrams()
            val rem = EngineEarBridge.latest.engramCount
            Toast.makeText(this, "Dream cycle: pruned $pruned weak engram(s), $rem retained", Toast.LENGTH_SHORT).show()
            earMetricsText.text = formatSnapshot(EngineEarBridge.latest)
        })
        ontoRow.addView(smallPill("Log Ambience/Env -> Grove", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            logAcousticFieldToGrove()
        })
        ontoRow.addView(smallPill("Ack Hazard", Color.parseColor("#EF4444"), false, tf) {
            EngineEarBridge.acknowledgeHazard(this)
            Toast.makeText(this, "Cleared acoustic hazard latch", Toast.LENGTH_SHORT).show()
            renderRecorderState()
        })
        ontoScroll.addView(ontoRow)
        verboseBody.addView(ontoScroll)

        val srRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        srRowContainer = srRow
        populateSampleRatePills(srRow, tf)
        verboseBody.addView(srRow)
        earCard.addView(verboseBody)

        wrapCollapsibleEarTile(
            col,
            EngineEarActiveBus.MOD_RECORDER,
            "EQ SPECTRUM ANALYZER // LISTEN & RECORD",
            earCard,
        )

        // Module 2: Mechanic's & Electrician's Ear (Multi-Machine Profiles: Engines, AC/BLDC Motors & Compressors)
        val temporalCard = cardPanel()
        val curProf = MechanicsTrainedEarEngine.activeProfile(this)
        val machHdr = TextView(this).apply {
            typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "ACTIVE MACHINE PROFILE: ${curProf.name}  [${curProf.domain.shortLabel}]"
            setPadding(2, 0, 2, 4)
        }
        activeMachineHeaderTv = machHdr
        temporalCard.addView(machHdr)
        val profBarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 6)
        }
        val profBarRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        profBarRowContainer = profBarRow
        populateMachineProfilePills(profBarRow, tf)
        profBarScroll.addView(profBarRow)
        temporalCard.addView(profBarScroll)
        temporalCard.addView(
            Switch(this).apply {
                text = "Passive 8s RAM Ring Sampler (Auto-Release Steady / Retain Transitions) "
                typeface = tf
                textSize = 11f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                isChecked = EngineEarBridge.passiveTemporalSamplingEnabled
                setOnCheckedChangeListener { _, on ->
                    EngineEarBridge.passiveTemporalSamplingEnabled = on
                    Toast.makeText(
                        this@SenviaAudioActivity,
                        if (on) "Passive 8s ring sampler active during Live Mic" else "Passive ring sampler paused",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        )
        temporalLiveText = TextView(this).apply {
            typeface = tf
            textSize = 10.8f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            background = SenviaUiChrome.roundedPanel(0xFF051317.toInt(), SenviaUiChrome.BORDER_TEAL, 14f, 1)
            setPadding(12, 10, 12, 10)
            text = formatTemporalSummary(EngineEarBridge.latest)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 8; bottomMargin = 8 }
        }
        temporalCard.addView(temporalLiveText)

        val tempBtnScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val tempBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tempBtnRow.addView(smallPill("Retain Last 8s Now", SenviaUiChrome.PRIMARY_CYAN, true, tf) {
            val s = EngineEarBridge.latest
            val saved = EngineEarBridge.retainPassiveRingClip(
                context = this,
                eventCode = s.temporalEventCode,
                centroidHz = s.temporalCentroidHz,
                baselineHz = s.temporalBaselineHz,
                deltaHz = s.temporalDeltaHz,
                fluxPermille = s.temporalFluxPermille,
                knockPeriodMs = s.temporalKnockPeriodMs,
                manualSnap = true,
            )
            if (saved != null) {
                Toast.makeText(this, "Retained ${saved.fileName}", Toast.LENGTH_SHORT).show()
                refreshTemporalClipsList()
            } else {
                Toast.makeText(this, "Start Listen (Live Mic) first so the 8s RAM buffer has audio", Toast.LENGTH_SHORT).show()
            }
        })
        tempBtnRow.addView(smallPill("Test Clutch Shift", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            val snap = EngineEarBridge.simulateClutchShiftSequence(this, injectBearingDrift = false)
            eqSpectrumView.pushSpectrum(snap.bands16)
            temporalLiveText.text = formatTemporalSummary(snap)
            refreshTemporalClipsList()
            Toast.makeText(this, "${snap.mechanicConfirmBadge} (${snap.mechanicHowLongAgo})", Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("Test Drifted Shift (+Whine/Slip)", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            val snap = EngineEarBridge.simulateClutchShiftSequence(this, injectBearingDrift = true)
            eqSpectrumView.pushSpectrum(snap.bands16)
            temporalLiveText.text = formatTemporalSummary(snap)
            refreshTemporalClipsList()
            Toast.makeText(this, "Drift caught: ${snap.mechanicWhatChanged.take(72)}", Toast.LENGTH_LONG).show()
        })
        tempBtnRow.addView(smallPill("Test AC Motor Stall (120Hz)", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            MechanicsTrainedEarEngine.selectProfile(this, "ac_motor_60hz"); renderMachineProfileState()
            val snap = EngineEarBridge.simulateElectricMotorSequence(this, mode = 0)
            eqSpectrumView.pushSpectrum(snap.bands16)
            temporalLiveText.text = formatTemporalSummary(snap)
            Toast.makeText(this, "${snap.mechanicMotifTitle}", Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("Test Rotor Slip-Beat", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            MechanicsTrainedEarEngine.selectProfile(this, "ac_motor_60hz"); renderMachineProfileState()
            val snap = EngineEarBridge.simulateElectricMotorSequence(this, mode = 1)
            eqSpectrumView.pushSpectrum(snap.bands16)
            temporalLiveText.text = formatTemporalSummary(snap)
            Toast.makeText(this, "${snap.mechanicMotifTitle}", Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("Test Brush Arc / BLDC Cog", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            MechanicsTrainedEarEngine.selectProfile(this, "bldc_vfd_tool"); renderMachineProfileState()
            val snap = EngineEarBridge.simulateElectricMotorSequence(this, mode = 2)
            eqSpectrumView.pushSpectrum(snap.bands16)
            temporalLiveText.text = formatTemporalSummary(snap)
            Toast.makeText(this, "${snap.mechanicMotifTitle}", Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("🐕 Test Dog Bark", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            val snap = EngineEarBridge.simulateBioAcousticProfile(this, bioMode = 0)
            renderMachineProfileState()
            eqSpectrumView.pushSpectrum(snap.bands16)
            earMetricsText.text = formatSnapshot(snap)
            temporalLiveText.text = formatTemporalSummary(snap)
            Toast.makeText(this, snap.bioReasoningSummary, Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("🐈 Test Cat Meow", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            val snap = EngineEarBridge.simulateBioAcousticProfile(this, bioMode = 1)
            renderMachineProfileState()
            eqSpectrumView.pushSpectrum(snap.bands16)
            earMetricsText.text = formatSnapshot(snap)
            temporalLiveText.text = formatTemporalSummary(snap)
            Toast.makeText(this, snap.bioReasoningSummary, Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("🐈 Test Cat 26Hz Purr", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            val snap = EngineEarBridge.simulateBioAcousticProfile(this, bioMode = 2)
            renderMachineProfileState()
            eqSpectrumView.pushSpectrum(snap.bands16)
            earMetricsText.text = formatSnapshot(snap)
            temporalLiveText.text = formatTemporalSummary(snap)
            Toast.makeText(this, snap.bioReasoningSummary, Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("🐦 Test Bird FM Song", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            val snap = EngineEarBridge.simulateBioAcousticProfile(this, bioMode = 3)
            renderMachineProfileState()
            eqSpectrumView.pushSpectrum(snap.bands16)
            earMetricsText.text = formatSnapshot(snap)
            temporalLiveText.text = formatTemporalSummary(snap)
            Toast.makeText(this, snap.bioReasoningSummary, Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("History Ledger", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            AlertDialog.Builder(this)
                .setTitle("Mechanic's Ear — Last Heard & What Changed")
                .setMessage(MechanicsTrainedEarEngine.formatEpisodicLedgerReport(this))
                .setPositiveButton("Ask Sentia Mechanic") { _, _ ->
                    launchSentiaMechanicConsult()
                }
                .setNeutralButton("Reset Ledger") { _, _ ->
                    EngineEarBridge.resetMechanicMemory(this)
                    if (::temporalLiveText.isInitialized) {
                        temporalLiveText.text = formatTemporalSummary(EngineEarBridge.latest)
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        })
        tempBtnRow.addView(smallPill("OBD-II Cockpit", SenviaUiChrome.ACCENT_GOLD, false, tf) {
            SenviaObdDashboardOverlay.open(this, SenviaObdDashboardOverlay.TAB_COCKPIT)
        })
        tempBtnRow.addView(smallPill("Ask Sentia Mechanic", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            launchSentiaMechanicConsult()
        })
        tempBtnRow.addView(smallPill("Re-Zero Baseline", SenviaUiChrome.BORDER_TEAL, false, tf) {
            EngineEarBridge.resetTemporalBaseline()
            Toast.makeText(this, "Re-zeroed rolling baseline frequency & knock tracker", Toast.LENGTH_SHORT).show()
        })
        tempBtnRow.addView(smallPill("Release Unpinned", Color.parseColor("#EF4444"), false, tf) {
            val dropped = EngineEarBridge.releaseAllUnpinnedTemporalClips(this)
            Toast.makeText(this, "Released $dropped unpinned clip(s)", Toast.LENGTH_SHORT).show()
            refreshTemporalClipsList()
        })
        tempBtnScroll.addView(tempBtnRow)
        temporalCard.addView(tempBtnScroll)

        temporalClipsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 0)
        }
        temporalCard.addView(temporalClipsCol)
        refreshTemporalClipsList()
        wrapCollapsibleEarTile(
            col,
            "TEMPORAL",
            "MECHANIC'S EAR // SEQUENCE GRAMMAR, 200ms CONFIRM & DRIFT + BIO PROFILES",
            temporalCard,
        )

        // Module 3: MIDI Studio (18-Key Portrait / 2.5-Octave 30-Key Landscape)
        val midiCard = cardPanel()
        midiCard.addView(EngineEarMidiWorkstationView(this) {
            // Fixed in-place layout: never promotes or rearranges tiles on touch!
        })
        wrapCollapsibleEarTile(
            col,
            EngineEarActiveBus.MOD_MIDI,
            "MIDI STUDIO",
            midiCard,
        )

        // Module 3B: Generative AV Interference Synth (Cymatics & Touch Plate)
        val avSynthCard = cardPanel()
        avSynthCard.addView(GenerativeAvInterferenceSynthPanel(this))
        wrapCollapsibleEarTile(
            col,
            "AV_SYNTH",
            "GENERATIVE AV SYNTH // CYMATICS",
            avSynthCard,
        )

        // (Sentia Situational Mind, User State & 3D/4D Spatial Lab now live in Sentia Core -> 🧠 Mind tab!)

        // Module 4: Integrated Media & Video Player (Audio + Common Video Codecs + Pop/Fullscreen + EQ)
        val playerCard = cardPanel().apply { setPadding(0, 0, 0, 0) }
        val mediaDeck = SenviaMediaDeckView(
            activity = this,
            tf = tf,
            nestedInOuterScroll = true,
            onOpenFileClick = { launchAudioMediaFilePicker() },
            onRequestFolderPermission = { dir, lbl ->
                pendingMediaFolder = dir
                pendingMediaFolderLabel = lbl
                SenviaAudioPlayer.requestSharedAudioReadAccessIfNeeded(this, REQ_MEDIA_STORAGE)
            },
        )
        activeMediaDeck = mediaDeck
        playerCard.addView(mediaDeck)
        wrapCollapsibleEarTile(
            col,
            EngineEarActiveBus.MOD_PLAYER,
            "MEDIA & VIDEO PLAYER // AUDIO + MP4/MKV/WEBM/MOV + POPUP + EQ",
            playerCard,
        )

        // Module 4B: Dedicated VDJ Studio & Unified Video/YouTube Mixer (directly below Media Player!)
        val vdjCard = cardPanel()
        vdjCard.addView(EngineEarVdjStudioView(this) {
            EngineEarActiveBus.setVdjState(true, "VDJ MIX LIVE")
        })
        wrapCollapsibleEarTile(
            col,
            EngineEarActiveBus.MOD_VDJ,
            "VDJ AUDIO, VIDEO & YOUTUBE MIXER // MP3•OGG•FLAC•MPG•AVI•MP4 + BEATGRID + EQ + FX",
            vdjCard,
        )

        // Module 5: Engine Ear Small & Large Models + Worthiness Loop
        val arbCard = cardPanel()
        val curMode = EngineEarArbitrator.selectionMode(this)
        val lockedId = EngineEarArbitrator.lockedModelId(this)
        val dec = EngineEarArbitrator.latestDecision

        arbStatusText = TextView(this).apply {
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, 2, 0, 8)
            text = dec.reason
        }
        arbCard.addView(arbStatusText)

        val mScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val mRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modelPillsRowContainer = mRow
        val unusedMode = curMode.ordinal + lockedId.length
        if (unusedMode >= 0) populateModelArbitratorPills(mRow, tf)
        mScroll.addView(mRow)
        arbCard.addView(mScroll)
        wrapCollapsibleEarTile(
            col,
            "MODELS",
            "ENGINE EAR MODELS // WORTHINESS ARBITRATOR",
            arbCard,
        )

        // Module 6: Google TTS Engine (Male & Female Voices) + 3-Column Voice Modulator
        val prevPhrase = if (::ttsInput.isInitialized) ttsInput.text?.toString().orEmpty() else ""
        val ttsHandles = TtsConsolePanel.build(this, tf, prevPhrase) { renderTtsState() }
        voiceModulatorView = ttsHandles.modulatorView
        ttsEngineSummaryTv = ttsHandles.engineSummaryTv
        ttsGenderRowContainer = ttsHandles.genderRow
        ttsInput = ttsHandles.ttsInput
        ttsSpeakBtn = ttsHandles.speakBtn
        val ttsCard = ttsHandles.card
        wrapCollapsibleEarTile(
            col,
            "TTS",
            "SENTIA TTS // GOOGLE TTS ENGINE (MALE & FEMALE VOICES)",
            ttsCard,
        )

        scroll.addView(col)
        root.addView(scroll)
        setContentView(root)
        val initialFocus = intent?.getStringExtra("senvia.ear_focus")?.takeIf { it.isNotBlank() }
        if (initialFocus != null) {
            scroll.post {
                tileWrappers[initialFocus]?.let { wView ->
                    scroll.smoothScrollTo(0, (wView.top - (4 * d).toInt()).coerceAtLeast(0))
                }
            }
        } else if (savedScrollY > 0) {
            scroll.post { scroll.scrollTo(0, savedScrollY) }
        }
        syncPlayerViewportState()
    }

    private fun formatTemporalSummary(s: EngineEarBridge.EarSnapshot): String = buildString {
        appendLine("Cortex Determination: ${s.bioReasoningSummary}")
        appendLine("Machine:     ${s.mechanicProfileName}  [${s.mechanicDomainLabel}]")
        appendLine("Phrase:      ${s.mechanicPhraseRibbon.ifBlank { "[${s.mechanicStateTokenName}]" }}")
        appendLine("Motif:       ${s.mechanicMotifTitle}  [${s.mechanicArchetypeHex}]")
        appendLine("Confirm:     ${s.mechanicConfirmBadge}")
        appendLine("Recency:     Heard ${s.mechanicTimesHeard}x  •  Prior: ${s.mechanicHowLongAgo}")
        appendLine("What Changed: ${s.mechanicWhatChanged}")
        appendLine("Could Be (${s.mechanicGroveRef}): ${s.mechanicCouldBeCue}")
        if (s.mechanicVerifyHint.isNotBlank()) {
            appendLine("Quick Check: ${s.mechanicVerifyHint}")
        }
        appendLine("ECU <-> Ear: ${SenviaObdEngine.computeAcousticRpmCorrelation(s.temporalCentroidHz.toFloat(), 4)}")
        append("Zero-Bloat:  200ms-confirmed drops=${s.shortConfirmedDropsCount}  |  Steady released=${s.passiveRingReleasedFrames}  |  Clips=${s.retainedClipCount}")
    }

    private fun launchSentiaMechanicConsult() {
        val obs = MechanicsTrainedEarEngine.buildObservationFromSnapshot(this, EngineEarBridge.latest)
        val prompt = MechanicsTrainedEarEngine.buildSentiaMechanicConsultPrompt(this, obs)
        startActivity(Intent(this, SenviaWebUiActivity::class.java).putExtra(SenviaWebUiActivity.EXTRA_SOUND_PROMPT, prompt))
    }

    private fun expandTileIfClosed(modKey: String) {
        openModules.add(modKey)
        tileBodyCards[modKey]?.visibility = View.VISIBLE
        tileHeaderButtons[modKey]?.let { (btn, title) ->
            btn.text = "[-] $title"
        }
        syncPlayerViewportState()
    }

    private fun syncPlayerViewportState() {
        val attached = uiActive && openModules.contains(EngineEarActiveBus.MOD_PLAYER)
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = attached
        uiHandler.removeCallbacks(mediaHudTicker)
        if (attached) uiHandler.post(mediaHudTicker)
        EngineEarActiveBus.notifyChanged()
    }

    fun launchVdjDeckFilePicker(isDeckA: Boolean) {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching {
            startActivityForResult(pick, if (isDeckA) REQ_PICK_VDJ_DECK_A else REQ_PICK_VDJ_DECK_B)
        }
    }

    private fun launchAudioMediaFilePicker() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching { startActivityForResult(pick, REQ_PICK_MEDIA) }
    }

    private fun populateSampleRatePills(row: LinearLayout, tf: Typeface) {
        row.removeAllViews()
        for ((hz, lbl) in listOf(16000 to "16 kHz Diagnostic", 48000 to "48 kHz Studio WAV")) {
            val sel = EngineEarBridge.recordSampleRateHz == hz
            row.addView(smallPill(lbl, if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, sel, tf) {
                EngineEarBridge.recordSampleRateHz = hz
                renderRecorderState()
            })
        }
    }

    private fun populateMachineProfilePills(row: LinearLayout, tf: Typeface) {
        row.removeAllViews()
        val curProf = MechanicsTrainedEarEngine.activeProfile(this)
        for (mp in MechanicsTrainedEarEngine.listProfiles(this)) {
            val isSel = mp.id == curProf.id
            row.addView(smallPill(mp.name, if (isSel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, isSel, tf) {
                MechanicsTrainedEarEngine.selectProfile(this, mp.id)
                renderMachineProfileState()
            })
        }
        row.addView(smallPill("+ Add Machine", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
            MechanicsTrainedEarEngine.showAddMachineProfileDialog(this) {
                renderMachineProfileState()
            }
        })
    }

    private fun populateModelArbitratorPills(row: LinearLayout, tf: Typeface) {
        row.removeAllViews()
        val curMode = EngineEarArbitrator.selectionMode(this)
        val lockedId = EngineEarArbitrator.lockedModelId(this)
        val autoSel = curMode == EngineEarArbitrator.Mode.AUTO_WORTHINESS
        row.addView(smallPill("AUTO Worthiness Loop", if (autoSel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, autoSel, tf) {
            EngineEarArbitrator.setAutoMode(this)
            EngineEarArbitrator.evaluate(this, 0, 0, 300, 333, 0, 200, 300)
            renderModelState()
        })
        for (spec in EngineEarModelCatalog.ALL_MODELS) {
            val inst = EngineEarModelCatalog.isInstalled(spec)
            val sel = curMode == EngineEarArbitrator.Mode.MANUAL_LOCK && lockedId == spec.id
            val badge = if (inst) "[READY]" else "[GET]"
            row.addView(smallPill("${spec.tier.label}: ${spec.shortName} $badge", if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, sel, tf) {
                if (inst) {
                    EngineEarArbitrator.lockModel(this, spec.id)
                    EngineEarArbitrator.evaluate(this, 0, 0, 300, 333, 0, 200, 300)
                    renderModelState()
                } else {
                    Toast.makeText(this, "Staging ${spec.title}...", Toast.LENGTH_SHORT).show()
                    SenviaComponentManager.installAudioModelAsync(this@SenviaAudioActivity, spec.id, spec.downloadUrl, spec.fileName) { _, msg ->
                        uiHandler.post {
                            if (isUiReadyForUpdates()) {
                                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                                renderModelState()
                            }
                        }
                    }
                }
            })
        }
    }

    private fun populateTtsVoicePills(row: LinearLayout, tf: Typeface) {
        TtsConsolePanel.populateTtsGenderRow(this, row, tf) { renderTtsState() }
    }

    private fun renderRecorderState() {
        val snap = EngineEarBridge.latest
        val tf = SenviaPreferences.activeTypeface(this)
        if (::earStatusText.isInitialized) earStatusText.text = currentEarHeaderText(snap)
        if (::earMetricsText.isInitialized) earMetricsText.text = formatSnapshot(snap)
        if (::earToggleBtn.isInitialized) {
            earToggleBtn.text = if (EngineEarBridge.isCapturing) "Stop Listen" else "Listen (Live Mic)"
        }
        if (::recWavBtn.isInitialized) {
            val recOn = EngineEarBridge.isRecording
            recWavBtn.text = if (recOn) "■ STOP WAV" else "● REC WAV"
            recWavBtn.background = SenviaUiChrome.roundedPanel(
                if (recOn) 0xFF3B1218.toInt() else 0xFF221317.toInt(),
                Color.parseColor("#EF4444"),
                16f,
                2,
            )
        }
        srRowContainer?.let { populateSampleRatePills(it, tf) }
    }

    private fun renderMachineProfileState() {
        val curProf = MechanicsTrainedEarEngine.activeProfile(this)
        val tf = SenviaPreferences.activeTypeface(this)
        activeMachineHeaderTv?.text = "ACTIVE MACHINE PROFILE: ${curProf.name}  [${curProf.domain.shortLabel}]"
        profBarRowContainer?.let { populateMachineProfilePills(it, tf) }
        if (::temporalLiveText.isInitialized) {
            temporalLiveText.text = formatTemporalSummary(EngineEarBridge.latest)
        }
    }

    private fun renderPlayerState() {
        activeMediaDeck?.refreshHud(SenviaAudioPlayer.state)
        activeMediaDeck?.refreshQueue()
        syncPlayerViewportState()
    }

    private fun renderModelState() {
        val tf = SenviaPreferences.activeTypeface(this)
        if (::arbStatusText.isInitialized) {
            arbStatusText.text = EngineEarArbitrator.latestDecision.reason
        }
        modelPillsRowContainer?.let { populateModelArbitratorPills(it, tf) }
    }

    private fun renderTtsState() {
        val tf = SenviaPreferences.activeTypeface(this)
        val curGender = SenviaPreferences.ttsVoiceGender(this)
        val isMale = curGender == SenviaPreferences.TTS_GENDER_MALE
        if (::voiceModulatorView.isInitialized) {
            voiceModulatorView.setModulatorPalette(if (!isMale) "DRY_TACTICAL" else "CONSOLE_BARITONE")
        }
        ttsEngineSummaryTv?.text = "ACTIVE ENGINE: ${SenviaSystemTts.activeVoiceSummary}"
        ttsGenderRowContainer?.let { populateTtsVoicePills(it, tf) }
        ttsSpeakBtn?.text = "Speak (Google ${if (isMale) "Male" else "Female"} • ${SenviaLocaleManager.activeLanguageSpec(this).bcp47Tag})"
    }

    private fun refreshTemporalClipsList() {
        if (!::temporalClipsCol.isInitialized) return
        temporalClipsCol.removeAllViews()
        val tf = SenviaPreferences.activeTypeface(this)
        val clips = EngineEarBridge.listRetainedTemporalClips(this)
        lastObservedRetainedClipCount = clips.size
        if (clips.isEmpty()) {
            temporalClipsCol.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 10.2f
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = "No retained temporal anomaly clips yet. Steady audio is continuously overwritten in RAM; voltage sags, engine knocks, or 'Retain Last 8s Now' save 8s transition WAVs here."
                }
            )
            return
        }
        val df = SimpleDateFormat("MM/dd HH:mm:ss", Locale.US)
        for (clip in clips.take(12)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    if (clip.pinned) 0xFF142D33.toInt() else 0xFF08171B.toInt(),
                    if (clip.pinned) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    12f,
                    1,
                )
                setPadding(12, 8, 10, 8)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = 5 }
            }
            val knockTag = if (clip.knockPeriodMs > 0) " • Knock ${clip.knockPeriodMs}ms" else ""
            row.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 10f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${if (clip.pinned) "★ " else ""}${clip.eventLabel} (${df.format(Date(clip.timestampMs))})\nΔf=${"%+d".format(clip.deltaHz)}Hz (${clip.baselineHz}->${clip.centroidHz}Hz) • Flux ${clip.fluxPermille / 10}%$knockTag"
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            row.addView(smallPill("▶", SenviaUiChrome.PRIMARY_CYAN, false, tf) {
                val f = File(clip.filePath)
                if (f.isFile) {
                    SenviaAudioPlayer.enqueueSingleFile(f, playImmediately = true, onFrame = playerCallback)
                    Toast.makeText(this, "Playing ${f.name}", Toast.LENGTH_SHORT).show()
                }
            })
            row.addView(smallPill(if (clip.pinned) "★" else "☆", SenviaUiChrome.ACCENT_GOLD, clip.pinned, tf) {
                EngineEarBridge.togglePinTemporalClip(this, clip.id)
                refreshTemporalClipsList()
            })
            row.addView(smallPill("AI", SenviaUiChrome.BORDER_TEAL, false, tf) {
                val prompt = "Analyze Engine Ear temporal sound transition clip ${clip.fileName}: event=${clip.eventLabel}, baseline=${clip.baselineHz}Hz -> current=${clip.centroidHz}Hz (delta=${clip.deltaHz}Hz), spectralFlux=${clip.fluxPermille / 10}%, knockPeriodMs=${clip.knockPeriodMs}. Diagnose probable mechanical/knock or electrical voltage-sag cause."
                startActivity(Intent(this, SenviaWebUiActivity::class.java).putExtra(SenviaWebUiActivity.EXTRA_SOUND_PROMPT, prompt))
            })
            row.addView(smallPill("✕", Color.parseColor("#EF4444"), false, tf) {
                EngineEarBridge.releaseTemporalClip(this, clip.id)
                refreshTemporalClipsList()
            })
            temporalClipsCol.addView(row)
        }
    }

    private fun toggleWavRecording() {
        if (EngineEarBridge.isRecording) {
            val saved = EngineEarBridge.stopWavRecording()
            if (saved != null) {
                Toast.makeText(this, "Saved ${saved.name} (${saved.length() / 1024L} KB)", Toast.LENGTH_LONG).show()
                SenviaAudioPlayer.enqueueSingleFile(saved, playImmediately = false)
            }
            renderRecorderState()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_REC_WAV)
            return
        }
        expandTileIfClosed(EngineEarActiveBus.MOD_RECORDER)
        val out = EngineEarBridge.startWavRecording(this) { snap -> onEarMicFrame(snap) }
        if (out != null) {
            Toast.makeText(this, "Recording lossless WAV -> ${out.name}", Toast.LENGTH_SHORT).show()
            renderRecorderState()
        } else {
            Toast.makeText(this, "WAV recording failed to open file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleEngineEar(startRec: Boolean) {
        if (EngineEarBridge.isCapturing && !startRec) {
            EngineEarBridge.stopCapture()
            renderRecorderState()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), if (startRec) REQ_REC_WAV else REQ_MIC)
            return
        }
        expandTileIfClosed(EngineEarActiveBus.MOD_RECORDER)
        val ok = EngineEarBridge.startCapture(this) { snap -> onEarMicFrame(snap) }
        if (!ok) {
            Toast.makeText(this, "Unable to open microphone for Engine Ear", Toast.LENGTH_SHORT).show()
        } else {
            renderRecorderState()
        }
    }

    private fun onEarMicFrame(snap: EngineEarBridge.EarSnapshot) {
        // Never touch Views on the capture thread; marshal strictly to main thread and gate on uiActive!
        uiHandler.post {
            if (!isUiReadyForUpdates()) return@post
            if (::earStatusText.isInitialized) earStatusText.text = currentEarHeaderText(snap)
            if (::eqSpectrumView.isInitialized) eqSpectrumView.pushSpectrum(snap.bands16)
            spectrumHoldSummaryTv?.text = EngineEarBridge.formatHeldBioOrSpectrumSummary()
            if (::earMetricsText.isInitialized) earMetricsText.text = formatSnapshot(snap)
            if (::temporalLiveText.isInitialized) {
                temporalLiveText.text = formatTemporalSummary(snap)
            }
            if (snap.retainedClipCount != lastObservedRetainedClipCount) {
                refreshTemporalClipsList()
            }
            if (::arbStatusText.isInitialized) {
                arbStatusText.text = snap.worthinessReason
            }
            if (::ontoPromptText.isInitialized && snap.ontologicalPrompt.isNotBlank()) {
                ontoPromptText.text = snap.ontologicalPrompt
            }
            if (::earToggleBtn.isInitialized) {
                earToggleBtn.text = if (snap.active) "Stop Listen" else "Listen (Live Mic)"
            }
            if (::recWavBtn.isInitialized) {
                recWavBtn.text = if (snap.recording) "■ STOP (${formatClock(snap.recordedSeconds.toInt())})" else "● REC WAV"
            }
        }
    }

    private fun currentEarHeaderText(s: EngineEarBridge.EarSnapshot): String = when {
        s.recording -> "● REC ${formatClock(s.recordedSeconds.toInt())} -> ${s.recordingFileName} • ${s.temporalEventLabel}"
        s.active -> "LIVE (${EngineEarBridge.recordSampleRateHz / 1000} kHz) • ${s.classLabel} • ${s.temporalEventLabel}"
        else -> "STANDBY • Tap Listen (Live Mic) or REC WAV"
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_MEDIA && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val resolved = SenviaVideoPlayerUi.resolvePickedMediaUriToFile(this, uri)
            if (resolved != null) {
                SenviaAudioPlayer.enqueueSingleFile(resolved, playImmediately = true)
                val st = SenviaAudioPlayer.state
                EngineEarActiveBus.setPlayerState(st.playing, st.trackTitle, keepPinnedWhenPaused = true)
                expandTileIfClosed(EngineEarActiveBus.MOD_PLAYER)
                renderPlayerState()
            } else {
                Toast.makeText(this, "Could not open selected media file", Toast.LENGTH_SHORT).show()
            }
        } else if ((requestCode == REQ_PICK_VDJ_DECK_A || requestCode == REQ_PICK_VDJ_DECK_B) && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val isDeckA = (requestCode == REQ_PICK_VDJ_DECK_A)
            expandTileIfClosed(EngineEarActiveBus.MOD_VDJ)
            EngineEarVdjController.loadUriIntoDeck(this, isDeckA, uri) { msg ->
                uiHandler.post {
                    if (isUiReadyForUpdates()) {
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (requestCode == REQ_MEDIA_STORAGE) {
            val targetDir = pendingMediaFolder
            val targetLbl = pendingMediaFolderLabel.ifBlank { targetDir?.name ?: "Music / Downloads" }
            pendingMediaFolder = null
            pendingMediaFolderLabel = ""
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED } || SenviaAudioPlayer.hasSharedAudioReadAccess(this)) {
                if (targetDir != null) {
                    val n = SenviaAudioPlayer.loadFolderQueue(targetDir, this)
                    Toast.makeText(this, "Queued $n media file(s) from $targetLbl", Toast.LENGTH_SHORT).show()
                    renderPlayerState()
                }
            } else {
                Toast.makeText(this, "Storage media permission denied — use '+ Open File' or grant Music/Audio access.", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (granted) {
            when (requestCode) {
                REQ_MIC -> toggleEngineEar(startRec = false)
                REQ_REC_WAV -> toggleWavRecording()
            }
        } else if (requestCode == REQ_MIC || requestCode == REQ_REC_WAV) {
            Toast.makeText(
                this,
                "Microphone permission denied — MIDI Studio, Audio Player & Google TTS remain ready.",
                Toast.LENGTH_LONG,
            ).show()
            renderRecorderState()
        }
    }

    private fun logAcousticFieldToGrove() {
        val snap = EngineEarBridge.latest
        val onto = EngineEarBridge.pollCurrentSoundPrompt()
        val gType = if (snap.detLevel == 1) GroveObjectType.AMBIENCE else GroveObjectType.ENVIRONMENT
        val title = if (snap.detLevel == 1) {
            "D1 Ambience Continuum (${"%.1f".format(snap.ambientDbaX10 / 10f)} dBA, [${snap.rMinMeters}..${snap.rMaxMeters}m])"
        } else {
            "Environment Envelope (${snap.detLabel}, Horizon Bio<=${"%.1f".format(snap.horizonBioDeciM / 10f)}m)"
        }
        runCatching {
            val saved = SenviaWorkspaceRoot.get(this).grove.upsertAxiom(
                idRaw = null,
                type = gType,
                title = title,
                domain = if (gType == GroveObjectType.AMBIENCE) "env.ambience" else "env.horizon",
                symbolicRepr = "r_bound=[${snap.rMinMeters}..${snap.rMaxMeters}m] ; delta_hz=${snap.temporalDeltaHz} ; n=${snap.recurrenceN}",
                bodyText = onto.ifBlank { formatSnapshot(snap) },
            )
            Toast.makeText(this, "Logged ${saved.id.value} (${gType.name}) to Grove!", Toast.LENGTH_LONG).show()
        }.onFailure { err ->
            Toast.makeText(this, "Grove log failed: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun formatSnapshot(s: EngineEarBridge.EarSnapshot): String = buildString {
        // Guaranteed <= 42-char lines so narrow 360dp portrait cards NEVER overflow or mid-token wrap!
        appendLine("Det: ${s.detLabel.take(20)} | ${s.hazardLabel.take(14)}")
        appendLine("Floor: ${"%.1f".format(s.ambientDbaX10 / 10f)}dBA (SNR ${"%+.1f".format(s.snrDbX10 / 10f)}dB) R=[${s.rMinMeters}..${s.rMaxMeters}m]")
        appendLine("Horizon: Bio<=${"%.1f".format(s.horizonBioDeciM / 10f)}m | Mech<=${s.horizonMechM}m | n=${s.recurrenceN}")
        appendLine("Sound: ${s.bioSoundLabel.take(18)} (${s.bioConfidencePermille / 10}%) | F0 ${s.bioPitchF0Hz}Hz")
        appendLine("Class: ${s.classLabel.take(18)} | RMS ${"%.1f".format(s.rmsPermille / 10f)}%")
        appendLine("Bands LF/MF/HF: ${s.lfRatioPermille / 10}/${s.mfRatioPermille / 10}/${s.hfRatioPermille / 10}% | Flux ${s.temporalFluxPermille / 10}%")
        appendLine("Temp Δ: ${s.temporalEventLabel.take(17)} | ${s.temporalBaselineHz}->${s.temporalCentroidHz}Hz")
        val egTag = if (s.matchedEngramId > 0) "0x%04X".format(s.matchedEngramId) else "NEW"
        appendLine("Importance (I): ${"%.2f".format(s.importancePermille / 1000f)} [${s.importanceTierLabel.take(11)}] N=${"%.2f".format(s.noveltyPermille / 1000f)}")
        appendLine("Engrams: ${s.engramCount}/24 ($egTag) | ${s.reticuleGlyphLabel.take(14)}")
        append("Confirm: ${s.opticalVerdictLabel.take(22)} (${s.opticalCoherencePermille / 10}%)")
    }

    private fun showEngramRegistryDialog() {
        EngineEarBridge.consolidateEngrams()
        val report = EngineEarBridge.formatEngramRegistry()
        AlertDialog.Builder(this)
            .setTitle("Engine Ear Long-Term Engrams (CAcousticEngram)")
            .setMessage(report)
            .setPositiveButton("Dream Prune (0.85x)") { _, _ ->
                val pruned = EngineEarBridge.pruneWeakEngrams()
                Toast.makeText(this, "Pruned $pruned weak engram(s) (E < 0.35)", Toast.LENGTH_SHORT).show()
                earMetricsText.text = formatSnapshot(EngineEarBridge.latest)
            }
            .setNeutralButton("Reset Memory") { _, _ ->
                EngineEarBridge.resetEngramMemory()
                Toast.makeText(this, "Cleared acoustic engrams & habituation timers", Toast.LENGTH_SHORT).show()
                earMetricsText.text = formatSnapshot(EngineEarBridge.latest)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun formatClock(totalSec: Int): String {
        val s = totalSec.coerceAtLeast(0)
        return "%02d:%02d".format(s / 60, s % 60)
    }

    private fun cardPanel(): LinearLayout = AudioPanelChrome.cardPanel(this)

    private fun transportBtn(label: String, tf: Typeface, highlight: Boolean = false, onClick: () -> Unit): Button =
        AudioPanelChrome.transportBtn(this, label, tf, highlight, onClick)

    private fun smallPill(
        label: String,
        borderCol: Int,
        selected: Boolean,
        tf: Typeface,
        onClick: () -> Unit,
    ): Button = AudioPanelChrome.smallPill(this, label, borderCol, selected, tf, onClick)

    companion object {
        private const val REQ_MIC = 5102
        private const val REQ_REC_WAV = 5103
        private const val REQ_PICK_MEDIA = 5104
        private const val REQ_MEDIA_STORAGE = 5105
        private const val REQ_PICK_VDJ_DECK_A = 5106
        private const val REQ_PICK_VDJ_DECK_B = 5107
    }
}
