package com.senvia.workspace.audio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.firewall.SenviaFirewallActivity
import com.senvia.workspace.firewall.SenviaGuardEngine
import com.senvia.workspace.firewall.SystemPackageGuide
import com.senvia.workspace.obd.CognitiveCoreObdGaugeTileView
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.reticlePanelDrawable
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt

object EngineEarActiveBus {
    const val MOD_RECORDER = "RECORDER"
    const val MOD_PLAYER = "PLAYER"
    const val MOD_VDJ = "VDJ"
    const val MOD_MIDI = "MIDI"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var appContextRef: Context? = null

    fun bindAppContext(ctx: Context) {
        appContextRef = ctx.applicationContext
    }

    @Volatile var recorderInUse: Boolean = false
        private set
    @Volatile var recorderStatus: String = "IDLE"
        private set
    @Volatile var playerInUse: Boolean = false
        private set
    @Volatile var playerPinnedPaused: Boolean = false
        private set
    @Volatile var playerStatus: String = "STOPPED"
        private set
    @Volatile var vdjInUse: Boolean = false
        private set
    @Volatile var vdjStatus: String = "STANDBY"
        private set
    @Volatile var midiInUse: Boolean = false
        private set
    @Volatile var midiStatus: String = "STANDBY"
        private set
    @Volatile var lastPromotedModule: String = MOD_MIDI
        private set

    fun anyActive(): Boolean = recorderInUse || playerInUse || playerPinnedPaused || vdjInUse || midiInUse

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    fun setRecorderState(active: Boolean, label: String) {
        recorderInUse = active
        recorderStatus = label
        if (active) lastPromotedModule = MOD_RECORDER
        notifyUi()
    }

    @Volatile var playerBannerDismissed: Boolean = false

    fun setPlayerState(active: Boolean, label: String, keepPinnedWhenPaused: Boolean = false) {
        playerInUse = active
        if (active) {
            playerBannerDismissed = false
        }
        playerPinnedPaused = !active && keepPinnedWhenPaused && label != "STOPPED"
        playerStatus = label
        if (active || playerPinnedPaused) lastPromotedModule = MOD_PLAYER
        notifyUi()
    }

    fun dismissPinnedPlayer() {
        playerPinnedPaused = false
        playerBannerDismissed = true
        notifyUi()
    }

    fun clearBannerDismissedForActivePlayback() {
        playerBannerDismissed = false
        notifyUi()
    }

    fun setVdjState(active: Boolean, label: String) {
        vdjInUse = active
        vdjStatus = label
        if (active) lastPromotedModule = MOD_VDJ
        notifyUi()
    }

    fun setMidiState(active: Boolean, label: String) {
        midiInUse = active
        midiStatus = label
        if (active) {
            playerBannerDismissed = false
            lastPromotedModule = MOD_MIDI
        }
        notifyUi()
    }

    fun notifyChanged() {
        notifyUi()
    }

    private fun notifyUi() {
        appContextRef?.let { ctx ->
            runCatching { com.senvia.workspace.ui.SenviaPersistentSystemService.syncServiceState(ctx) }
        }
        mainHandler.post {
            for (l in listeners) runCatching { l() }
        }
    }
}

class CognitiveCoreHomeBarView(context: Context) : LinearLayout(context) {
    private val refreshFn: () -> Unit = { rebuild() }
    private var lastObdShown: Boolean = false
    private var lastObdLive: Boolean = false
    private var lastObdMil: Boolean = false
    private var lastObdDtcCount: Int = 0
    private var lastObdStyle: String = ""
    private val obdStructuralListener: (SenviaObdEngine.ObdTelemetrySnapshot) -> Unit = { snap ->
        val nowShown = SenviaObdEngine.shouldShowInCognitiveCore(context)
        val nowLive = SenviaObdEngine.isTelemetryLive()
        val nowStyle = SenviaObdEngine.tileLayoutStyleCached
        if (nowShown != lastObdShown ||
            nowLive != lastObdLive ||
            nowStyle != lastObdStyle ||
            snap.milIlluminated != lastObdMil ||
            snap.dtcs.size != lastObdDtcCount
        ) {
            rebuild()
        }
    }

    init {
        orientation = VERTICAL
        val pad = (6 * resources.displayMetrics.density).roundToInt()
        setPadding(pad, 0, pad, pad)
        visibility = View.GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        EngineEarActiveBus.bindAppContext(context)
        SenviaObdEngine.syncPrefs(context)
        EngineEarActiveBus.addListener(refreshFn)
        SenviaGuardEngine.addBannerListener(refreshFn)
        SenviaObdEngine.addListener(obdStructuralListener)
        rebuild()
    }

    override fun onDetachedFromWindow() {
        EngineEarActiveBus.removeListener(refreshFn)
        SenviaGuardEngine.removeBannerListener(refreshFn)
        SenviaObdEngine.removeListener(obdStructuralListener)
        super.onDetachedFromWindow()
    }

    fun rebuild() {
        removeAllViews()
        val pendingNet = SenviaGuardEngine.listPendingAlerts(context)
        val hasVideoPopup = SenviaAudioPlayer.isCurrentTrackVideo() &&
            !SenviaVideoPlayerUi.isFullscreenActive &&
            SenviaVideoPlayerUi.cognitiveCorePopupVisible
        val hasAudio = EngineEarActiveBus.recorderInUse || EngineEarActiveBus.midiInUse || EngineEarActiveBus.vdjInUse || hasVideoPopup
        val showObd = SenviaObdEngine.shouldShowInCognitiveCore(context)
        val showSentiaMind = com.senvia.workspace.shell.SenviaHomeObjectTileHandler.isObjectVisible(
            context,
            com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND,
        )
        val showUserState = com.senvia.workspace.shell.SenviaHomeObjectTileHandler.isObjectVisible(
            context,
            com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE,
        )
        val obdSnap = SenviaObdEngine.snapshot
        val obdLive = SenviaObdEngine.isTelemetryLive()
        val obdStyle = SenviaObdEngine.tileLayoutStyleCached
        lastObdShown = showObd
        lastObdLive = obdLive
        lastObdStyle = obdStyle
        lastObdMil = obdSnap.milIlluminated
        lastObdDtcCount = obdSnap.dtcs.size

        if (!hasAudio && pendingNet.isEmpty() && !showObd && !showSentiaMind && !showUserState) {
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE
        val tf = SenviaPreferences.activeTypeface(context)
        val d = resources.displayMetrics.density

        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            val borderCol = if (obdSnap.milIlluminated) Color.parseColor("#F59E0B") else SenviaUiChrome.PRIMARY_CYAN
            background = SenviaUiChrome.reticlePanelDrawable(
                fillTopArgb = 0xEE0B2228.toInt(),
                fillBotArgb = 0xF4061418.toInt(),
                borderArgb = SenviaUiChrome.BORDER_TEAL,
                accentArgb = borderCol,
                cornerRadiusPx = 14f * d,
                density = d,
                topGlowBar = true,
            )
            setPadding(if (hasVideoPopup) 0 else 14, 8, if (hasVideoPopup) 0 else 14, 8)
        }
        val hdrRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (hasVideoPopup) setPadding(14, 0, 14, 0)
        }
        val uiLang = com.senvia.workspace.config.SenviaLocaleManager.effectiveLanguageCode(context)
        hdrRow.addView(
            TextView(context).apply {
                typeface = tf
                textSize = 9.4f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                val rawHdr = when {
                    (showSentiaMind || showUserState) && !showObd && !hasAudio && pendingNet.isEmpty() ->
                        "COGNITIVE CORE // SENTIA MIND & USER STATE"
                    showObd && !hasAudio && pendingNet.isEmpty() ->
                        "COGNITIVE CORE // OBD-II TELEMETRY & DIAGNOSTICS"
                    else ->
                        "COGNITIVE CORE // TELEMETRY, AUDIO & NETWORK"
                }
                text = com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(uiLang, rawHdr) ?: rawHdr
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        if (showObd) {
            hdrRow.addView(
                makeDecisionBtn(
                    if (obdLive) "■ Stop" else "▶ Sim",
                    if (obdLive) 0xFF3F1519.toInt() else 0xFF10333B.toInt(),
                    if (obdLive) Color.parseColor("#EF4444") else SenviaUiChrome.PRIMARY_CYAN,
                    tf,
                ) {
                    if (SenviaObdEngine.isTelemetryLive()) {
                        SenviaObdEngine.disconnect()
                    } else {
                        SenviaObdEngine.startBenchSimulator(context, injectSampleCelFaults = false)
                    }
                }
            )
            val celActive = obdSnap.milIlluminated || obdSnap.dtcs.isNotEmpty()
            hdrRow.addView(
                makeDecisionBtn(
                    if (celActive) "⚠ CEL (${obdSnap.dtcs.size})" else "CEL",
                    if (celActive) 0xFF422006.toInt() else 0xFF0E242A.toInt(),
                    if (celActive) Color.parseColor("#F59E0B") else SenviaUiChrome.BORDER_TEAL,
                    tf,
                ) {
                    val act = context as? Activity
                    if (act != null) {
                        SenviaObdDashboardOverlay.open(act, SenviaObdDashboardOverlay.TAB_DTC)
                    }
                }
            )
            hdrRow.addView(
                makeDecisionBtn("Cockpit", 0xFF0E2930.toInt(), SenviaUiChrome.ACCENT_GOLD, tf) {
                    val act = context as? Activity
                    if (act != null) {
                        SenviaObdDashboardOverlay.open(act, SenviaObdDashboardOverlay.TAB_COCKPIT)
                    }
                }
            )
        }
        val showCorePanel = showSentiaMind || showUserState
        hdrRow.addView(
            makeDecisionBtn(
                run {
                    val rawCoreBtn = if (showCorePanel) "💓 Core ON" else "💓 Core OFF"
                    com.senvia.workspace.config.SenviaI18nLexiconAndPhonemes.translateUiText(uiLang, rawCoreBtn) ?: rawCoreBtn
                },
                if (showCorePanel) 0xFF0F2D33.toInt() else 0xFF0A181E.toInt(),
                if (showCorePanel) 0xFF34D399.toInt() else SenviaUiChrome.BORDER_TEAL,
                tf,
            ) {
                val nextVis = !showCorePanel
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.setObjectVisible(
                    context,
                    com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND,
                    nextVis,
                )
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.setObjectVisible(
                    context,
                    com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE,
                    nextVis,
                )
                EngineEarActiveBus.notifyChanged()
            }
        )
        card.addView(hdrRow)

        if (showSentiaMind || showUserState) {
            val sentiaBanner = LinearLayout(context).apply {
                orientation = VERTICAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (5 * d).roundToInt()
                    bottomMargin = if (showObd || hasAudio || pendingNet.isNotEmpty()) (5 * d).roundToInt() else 0
                }
            }
            SentiaPanoramicSystemHeart.mountConsolidatedHomeTileIntoContainer(
                cardContainer = sentiaBanner,
                heightDp = 206,
                refreshMs = 95L,
                onInspect = {
                    val act = context as? Activity
                    if (act != null) {
                        SentiaMindSharedBus.showDeepInspectorDialog(act)
                    } else {
                        context.startActivity(
                            Intent(context, com.senvia.workspace.webui.SenviaWebUiActivity::class.java)
                                .putExtra(
                                    com.senvia.workspace.webui.SenviaWebUiActivity.EXTRA_INITIAL_CORE_MODE,
                                    com.senvia.workspace.webui.SenviaWebUiActivity.MODE_MIND_LAB,
                                )
                                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                        )
                    }
                },
                onLongPressAction = { _, _ ->
                    android.widget.Toast.makeText(
                        context,
                        if (SentiaPanoramicSystemHeart.useBrailleHeartMode) "Heart Style: Unicode Braille" else "Heart Style: Glowing Pixels",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
            )
            card.addView(sentiaBanner)
        }

        if (showObd) {
            val obdTileHeightDp = when (obdStyle) {
                SenviaObdEngine.STYLE_COMPACT_HUD -> 68
                SenviaObdEngine.STYLE_HERO_CLUSTER -> 154
                SenviaObdEngine.STYLE_BIO_SPIRAL -> 148
                else -> 112
            }
            card.addView(
                CognitiveCoreObdGaugeTileView(context, compactTileMode = false, heroClusterMode = false).apply {
                    layoutParams = LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (obdTileHeightDp * d).roundToInt(),
                    ).apply {
                        topMargin = (5 * d).roundToInt()
                        bottomMargin = if (hasAudio || pendingNet.isNotEmpty()) (4 * d).roundToInt() else 0
                    }
                    setOnClickListener {
                        val act = context as? Activity
                        if (act != null) {
                            SenviaObdDashboardOverlay.open(act, SenviaObdDashboardOverlay.TAB_COCKPIT)
                        }
                    }
                }
            )
        }

        if (EngineEarActiveBus.recorderInUse) {
            card.addView(makeChannelRow("REC", EngineEarActiveBus.recorderStatus, Color.parseColor("#EF4444"), "Stop WAV", EngineEarActiveBus.MOD_RECORDER) {
                EngineEarBridge.stopWavRecording()
                EngineEarActiveBus.setRecorderState(false, "SAVED")
            })
        }
        if (hasVideoPopup) {
            if (false) makeHomeMusicPlayerTransportRow(tf)
            val vidBox = SenviaEmbeddedVideoScreenView(
                context = context,
                tf = tf,
                compactMode = true,
                isFullscreenHost = false,
                onRequestFullscreen = {
                    val act = context as? Activity
                    if (act != null) SenviaVideoPlayerUi.showFullscreenVideoDialog(act)
                },
                onDismissPopup = {
                    SenviaVideoPlayerUi.cognitiveCorePopupVisible = false
                    rebuild()
                },
            )
            val vLp = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (5 * d).roundToInt()
                bottomMargin = (4 * d).roundToInt()
            }
            card.addView(vidBox, vLp)
        }
        if (EngineEarActiveBus.vdjInUse) {
            val vdjPlayingNow = EngineEarVdjController.deckAPlaying || EngineEarVdjController.deckBPlaying || EngineEarVdjController.beatChop.remixLoopActive
            val vdjRow = LinearLayout(context).apply {
                this.orientation = HORIZONTAL
                this.gravity = Gravity.CENTER_VERTICAL
                this.background = SenviaUiChrome.roundedPanel(0xEE180D24.toInt(), Color.parseColor("#E879F9"), 10f, 1)
                this.setPadding(10, 6, 10, 6)
                this.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    this.topMargin = 5
                }
            }
            vdjRow.addView(
                TextView(context).apply {
                    this.typeface = tf
                    this.textSize = 10.4f
                    this.setTextColor(Color.parseColor("#F5D0FE"))
                    this.text = "[VDJ] ${EngineEarActiveBus.vdjStatus}"
                    this.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    this.setOnClickListener {
                        context.startActivity(
                            Intent(context, SenviaAudioActivity::class.java)
                                .putExtra("senvia.ear_focus", EngineEarActiveBus.MOD_VDJ)
                                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                        )
                    }
                },
            )
            vdjRow.addView(
                makeDecisionBtn(
                    if (vdjPlayingNow) "⏸" else "▶",
                    0xFF2E1065.toInt(),
                    Color.parseColor("#E879F9"),
                    tf,
                ) {
                    EngineEarVdjController.togglePauseResumeAllActive()
                },
            )
            vdjRow.addView(
                makeDecisionBtn(
                    "■ Stop",
                    0xFF4C0519.toInt(),
                    Color.parseColor("#F43F5E"),
                    tf,
                ) {
                    EngineEarVdjController.stopAllDecks()
                },
            )
            card.addView(vdjRow)
        }
        if (EngineEarActiveBus.midiInUse) {
            card.addView(makeChannelRow("MIDI", EngineEarActiveBus.midiStatus, SenviaUiChrome.PRIMARY_CYAN, "Stop Seq", EngineEarActiveBus.MOD_MIDI) {
                EngineEarMidiEngine.stopSequencerAndPad()
            })
        }

        // Network Traffic Prompts inside Cognitive Core:
        //   - 1..3 items: shown individually with [Approve] / [Reject]
        //   - > 3 items: collapsed into a single prompt linking to Guard with [Approve All] / [Reject All]
        if (pendingNet.size > SenviaGuardEngine.COGNITIVE_CORE_COLLAPSE_LIMIT) {
            val collapsedRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(0xEE241418.toInt(), Color.parseColor("#F59E0B"), 12f, 1)
                setPadding(10, 7, 10, 7)
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = 5
                }
            }
            collapsedRow.addView(
                TextView(context).apply {
                    typeface = tf
                    textSize = 10.5f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "[NET] ${pendingNet.size} Restricted Connections Pending — Tap to Review"
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        context.startActivity(
                            Intent(context, SenviaFirewallActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        )
                    }
                }
            )
            collapsedRow.addView(makeDecisionBtn("Approve All", 0xFF14532D.toInt(), Color.parseColor("#22C55E"), tf) {
                SenviaGuardEngine.resolveAllPendingAlerts(context, approveAll = true, sourceScreen = "COGNITIVE_CORE")
            })
            collapsedRow.addView(makeDecisionBtn("Reject All", 0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), tf) {
                SenviaGuardEngine.resolveAllPendingAlerts(context, approveAll = false, sourceScreen = "COGNITIVE_CORE")
            })
            card.addView(collapsedRow)
        } else {
            for (a in pendingNet) {
                val ins = SystemPackageGuide.explainPackage(a.packageName.ifBlank { a.shortAppName })
                val row = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 4, 0, 2)
                }
                row.addView(
                    TextView(context).apply {
                        typeface = tf
                        textSize = 10.4f
                        setTextColor(Color.parseColor("#FCD34D"))
                        text = "[NET] ${ins.friendlyTitle} (${a.protocol}:${a.port})"
                        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener {
                            val act = context as? Activity
                            if (act != null) {
                                SenviaGuardEngine.showConnectionDecisionDialog(
                                    activity = act,
                                    packageName = a.packageName.ifBlank { a.shortAppName },
                                    appLabel = ins.friendlyTitle,
                                    isSystemPackage = a.packageName.startsWith("com.android.") || a.packageName.startsWith("com.google."),
                                    endpointSummary = "${a.protocol} -> ${a.destination}",
                                    alertKey = a.key,
                                ) { rebuild() }
                            } else {
                                context.startActivity(Intent(context, SenviaFirewallActivity::class.java))
                            }
                        }
                    }
                )
                row.addView(makeDecisionBtn("Approve", 0xFF14532D.toInt(), Color.parseColor("#22C55E"), tf) {
                    SenviaGuardEngine.resolveAppPortAlert(context, a.key, approve = true, sourceScreen = "COGNITIVE_CORE")
                })
                row.addView(makeDecisionBtn("Reject", 0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), tf) {
                    SenviaGuardEngine.resolveAppPortAlert(context, a.key, approve = false, sourceScreen = "COGNITIVE_CORE")
                })
                card.addView(row)
            }
        }

        addView(card)
    }

    private fun makeDecisionBtn(
        label: String,
        fillCol: Int,
        strokeCol: Int,
        tf: android.graphics.Typeface,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        text = label
        typeface = tf
        textSize = 9.2f
        isAllCaps = false
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(12, 6, 12, 6)
        background = SenviaUiChrome.roundedPanel(fillCol, strokeCol, 10f, 1)
        setTextColor(Color.WHITE)
        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = 5
        }
        setOnClickListener { onClick() }
    }

    private fun ensureHomePlayerQueueReady() {
        if (SenviaAudioPlayer.queueSnapshot().isEmpty()) {
            val folders = SenviaAudioPlayer.discoverAudioFolders(context)
            for ((_, dir) in folders) {
                if (SenviaAudioPlayer.isSharedPublicAudioFolder(dir) && !SenviaAudioPlayer.hasSharedAudioReadAccess(context)) {
                    continue
                }
                if (SenviaAudioPlayer.loadFolderQueue(dir, context) > 0) break
            }
        }
    }

    private fun makeHomeMusicPlayerTransportRow(tf: android.graphics.Typeface): LinearLayout {
        val isPlaying = SenviaAudioPlayer.state.playing && EngineEarActiveBus.playerInUse
        val accent = if (isPlaying) Color.parseColor("#22C55E") else SenviaUiChrome.ACCENT_GOLD
        val trackText = SenviaAudioPlayer.state.trackTitle.takeIf { it.isNotBlank() && it != "(No track loaded)" }
            ?: EngineEarActiveBus.playerStatus
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 4, 14, 3)
            addView(
                TextView(context).apply {
                    typeface = tf
                    textSize = 10.8f
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(accent)
                    text = "[${if (isPlaying) "PLAY" else "PAUSED"}] $trackText"
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        context.startActivity(
                            Intent(context, SenviaAudioActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                                .putExtra("senvia.ear_focus", EngineEarActiveBus.MOD_PLAYER)
                        )
                    }
                }
            )
            // Back / Previous Track button (`⏮`)
            addView(makeDecisionBtn("⏮", 0xFF0F2930.toInt(), SenviaUiChrome.PRIMARY_CYAN, tf) {
                ensureHomePlayerQueueReady()
                SenviaAudioPlayer.prevTrack()
                val st = SenviaAudioPlayer.state
                if (st.queueSize > 0) {
                    EngineEarActiveBus.setPlayerState(true, st.trackTitle, keepPinnedWhenPaused = true)
                }
            })
            // Play / Pause button (`⏸` / `▶`)
            addView(makeDecisionBtn(if (isPlaying) "⏸" else "▶", 0xFF123629.toInt(), accent, tf) {
                ensureHomePlayerQueueReady()
                SenviaAudioPlayer.togglePlayPause()
                val st = SenviaAudioPlayer.state
                EngineEarActiveBus.setPlayerState(st.playing, st.trackTitle, keepPinnedWhenPaused = true)
            })
            // Forward / Next Track button (`⏭`)
            addView(makeDecisionBtn("⏭", 0xFF0F2930.toInt(), SenviaUiChrome.PRIMARY_CYAN, tf) {
                ensureHomePlayerQueueReady()
                SenviaAudioPlayer.nextTrack()
                val st = SenviaAudioPlayer.state
                if (st.queueSize > 0) {
                    EngineEarActiveBus.setPlayerState(true, st.trackTitle, keepPinnedWhenPaused = true)
                }
            })
            // Video Pop-Up Screen button (`🎬`)
            addView(makeDecisionBtn("🎬", 0xFF102B36.toInt(), SenviaUiChrome.ACCENT_GOLD, tf) {
                val act = context as? Activity
                if (SenviaVideoPlayerUi.cognitiveCorePopupVisible && act != null) {
                    SenviaVideoPlayerUi.showCognitiveCoreVideoPopupDialog(act)
                } else {
                    SenviaVideoPlayerUi.cognitiveCorePopupVisible = true
                    rebuild()
                }
            })
            // Fullscreen Video button (`⛶`)
            addView(makeDecisionBtn("⛶", 0xFF102B36.toInt(), SenviaUiChrome.PRIMARY_CYAN, tf) {
                val act = context as? Activity
                if (act != null) SenviaVideoPlayerUi.showFullscreenVideoDialog(act)
            })
            // Stop / Close button (`✕`)
            addView(makeDecisionBtn("✕", 0xFF261418.toInt(), Color.parseColor("#EF4444"), tf) {
                SenviaAudioPlayer.stop()
                SenviaVideoPlayerUi.cognitiveCorePopupVisible = false
                EngineEarActiveBus.dismissPinnedPlayer()
            })
        }
    }

    private fun makeChannelRow(
        tag: String,
        detail: String,
        accent: Int,
        btnText: String,
        focusMod: String,
        onQuickAction: () -> Unit,
    ): LinearLayout {
        val tf = SenviaPreferences.activeTypeface(context)
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4, 0, 2)
            addView(
                TextView(context).apply {
                    typeface = tf
                    textSize = 11f
                    setTextColor(accent)
                    text = "[$tag] $detail"
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        context.startActivity(
                            Intent(context, SenviaAudioActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                                .putExtra("senvia.ear_focus", focusMod)
                        )
                    }
                }
            )
            addView(
                Button(context).apply {
                    text = btnText
                    typeface = tf
                    textSize = 9.5f
                    isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding(14, 6, 14, 6)
                    background = SenviaUiChrome.roundedPanel(0xFF0F2930.toInt(), accent, 10f, 1)
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    setOnClickListener { onQuickAction() }
                }
            )
        }
    }
}
