package com.senvia.workspace.webui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.widget.FrameLayout
import android.widget.PopupMenu
import com.senvia.workspace.crypto.SenviaArk64GlyphstreamBridge
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamLatentObservatoryOverlay
import com.senvia.workspace.glyphstream.GlyphstreamTraceConsoleOverlay
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.vision.AlpheuVisionBridge
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.audio.EngineEarBridge
import com.senvia.workspace.audio.SenviaSystemTts
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.grove.GeneratedProposal
import com.senvia.workspace.grove.GroveKnowledgeIngestor
import com.senvia.workspace.grove.GroveObjectType
import com.senvia.workspace.grove.SenviaGroveActivity
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.ui.WorkspaceNavBar
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import com.senvia.workspace.config.SenviaAppVersion

/**
 * Low-RAM Native Sentia Cognitive Console (`v1.8.5`) with Structured Runtime-State HUD UI.
 * Converts all setup, provisioning, model-loading, and recovery conditions into clean
 * interactive Runtime-State Cards instead of raw error strings in chat history.
 */
class SenviaWebUiActivity : Activity() {

    private data class DiscoveredEntry(val label: String, val value: String)

    private val uiHandler = Handler(Looper.getMainLooper())
    private val statusWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var lastCachedStatusJson: String = ""
    private var suppressDraftWatcher = false
    private lateinit var sessionsBtn: Button
    private val sessionStoreListener: () -> Unit = {
        if (SenviaSafeUi.isActivityAlive(this)) {
            syncFromPersistentSession(restoreDraft = false)
            refreshBridgeStatus()
        }
    }
    private var discoveredEntries: List<DiscoveredEntry> = emptyList()
    private var selectedModelPath: String = ""
    private var zoomScaleFactor = 1.0f
    private var textZoom = 100

    private lateinit var runtimeCard: LinearLayout
    private lateinit var stateBadgeView: TextView
    private lateinit var statusHeadlineView: TextView
    private lateinit var statusDetailView: TextView
    private lateinit var runtimeProgressBar: ProgressBar
    private lateinit var pipeBanner: TextView
    private lateinit var stateActionsScroll: HorizontalScrollView
    private lateinit var stateActionsRow: LinearLayout

    private lateinit var modelPickerBtn: Button
    private lateinit var offloadPickerBtn: Button
    private lateinit var thinkCheckBox: CheckBox
    private lateinit var ragCheckBox: CheckBox
    private lateinit var speakCheckBox: CheckBox
    private lateinit var zoomBadge: TextView
    private lateinit var chatScroll: ScrollView
    private lateinit var chatListCol: LinearLayout
    private lateinit var pinnedRagScroll: HorizontalScrollView
    private lateinit var pinnedRagRow: LinearLayout
    private lateinit var promptInput: EditText
    private lateinit var sendBtn: Button
    private var activeCoreMode: String = MODE_CHAT
    private var activeAnalysisDomain: String = "AI_MODEL"
    private lateinit var chatModeContainer: LinearLayout
    private lateinit var glyphstreamHostFrame: FrameLayout
    private lateinit var traceHostFrame: FrameLayout
    private lateinit var whatIsThisScroll: ScrollView
    private lateinit var whatIsThisCol: LinearLayout
    private lateinit var mindLabScroll: ScrollView
    private val coreModeButtons = LinkedHashMap<String, Button>()
    private lateinit var domainAiBtn: Button
    private lateinit var domainRealityBtn: Button
    private lateinit var domainSimBtn: Button
    private lateinit var liveMicBtn: Button
    private lateinit var loadVisualBtn: Button
    private lateinit var domainSummaryTv: TextView

    private val statePollRunnable = object : Runnable {
        override fun run() {
            if (!SenviaSafeUi.isActivityAlive(this@SenviaWebUiActivity)) return
            refreshBridgeStatus()
            if (SenviaLlmBridge.isBusy) {
                uiHandler.postDelayed(this, 650L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SenviaUiChrome.applyImmersiveSystemBars(this)

        // Storage permissions are never requested automatically on Sentia startup;
        // SAF document pickers (Browse .gguf / + Ingest Grove) and internal workspace storage work without broad prompts.

        val prefs = getSharedPreferences(PREFS_WEBUI, Context.MODE_PRIVATE)
        zoomScaleFactor = prefs.getFloat(KEY_TEXT_SCALE, SenviaPreferences.fontScale(this)).coerceIn(MIN_SCALE, MAX_SCALE)
        textZoom = (zoomScaleFactor * 100f).roundToInt()

        val ws = SenviaWorkspaceRoot.get(this)
        ws.webUiServer.ensureStarted()

        val tf = SenviaPreferences.activeTypeface(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(16, 28, 16, 16)
        }
        root.addView(WorkspaceNavBar.create(this, activeTab = "webui"))

        // Wire decoupled observation bridges for Sentia Core Reality & Simulation analysis
        EngineEarBridge.ensureGlyphstreamAcousticWired()
        AlpheuVisionBridge.ensureGlyphstreamVisionWired()
        SenviaArk64GlyphstreamBridge.ensureGlyphstreamArk64Wired()
        GroveSimulationHub.ensureGlyphstreamCalibrationWired()
        GlyphstreamBus.onRequestDomainSample = { domain ->
            sampleActiveAnalysisDomain(domain, publish = true)
        }

        // 1. Sentia Core 4-Mode Primary Switcher (Chat | Glyphstream | TRACE | What Is This?)
        val coreModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 4)
        }
        for ((modeId, modeLbl) in listOf(
            MODE_CHAT to "💬 Chat",
            MODE_MIND_LAB to "🧠 Mind",
            MODE_GLYPHSTREAM to "🔬 Glyph",
            MODE_TRACE to "📡 TRACE",
            MODE_WHAT_IS_THIS to "❓ What?",
        )) {
            val btn = Button(this).apply {
                text = modeLbl
                typeface = tf
                textSize = 10.2f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(10, 9, 10, 9)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(3, 0, 3, 0)
                }
                setOnClickListener { switchSentiaCoreMode(modeId) }
            }
            coreModeButtons[modeId] = btn
            coreModeRow.addView(btn)
        }
        root.addView(coreModeRow)

        // 2. Adaptive Analysis Domain & Live Sensor Bar (Reality [Spectral + Visual] vs. Simulated Worlds)
        val domainCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 13f, 1)
            setPadding(10, 7, 10, 7)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 6 }
        }
        val domainBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        domainAiBtn = Button(this).apply {
            text = "🧠 AI Model"
            typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(9, 7, 9, 7)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f).apply { rightMargin = 4 }
            setOnClickListener { setSentiaAnalysisDomain("AI_MODEL") }
        }
        domainRealityBtn = Button(this).apply {
            text = "🌐 Reality"
            typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(9, 7, 9, 7)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f).apply { rightMargin = 4 }
            setOnClickListener { setSentiaAnalysisDomain("REALITY") }
        }
        domainSimBtn = Button(this).apply {
            text = "🕹 Sims"
            typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(9, 7, 9, 7)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.72f).apply { rightMargin = 4 }
            setOnClickListener { setSentiaAnalysisDomain("SIMULATION") }
        }
        liveMicBtn = Button(this).apply {
            text = "🎙 Mic"
            typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(9, 7, 9, 7)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = 4 }
            setOnClickListener { toggleLiveSpectralMic() }
        }
        loadVisualBtn = Button(this).apply {
            text = "📷 Frame"
            typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(9, 7, 9, 7)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { openRealityVisualPicker() }
        }
        domainBtnRow.addView(domainAiBtn)
        domainBtnRow.addView(domainRealityBtn)
        domainBtnRow.addView(domainSimBtn)
        domainBtnRow.addView(liveMicBtn)
        domainBtnRow.addView(loadVisualBtn)
        domainCard.addView(domainBtnRow)

        domainSummaryTv = TextView(this).apply {
            typeface = tf
            textSize = 9.4f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(2, 4, 2, 0)
            text = "Domain: General Reality (16-Band Spectral + Optical Vision)"
        }
        domainCard.addView(domainSummaryTv)
        root.addView(domainCard)

        // 3A. Sentia Chat Mode Container (Compact Non-Scrolling Action Bar + Runtime HUD + Dialogue + Composer)
        chatModeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val ctrlBar = SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 2, 0, 6)
        }
        modelPickerBtn = pillButton("Model: (scan...)", accent = true) { -> showModelSelectorDialog() }.apply {
            maxLines = 1
        }
        ctrlBar.addView(modelPickerBtn)

        offloadPickerBtn = pillButton("🌐 Offload: ...", accent = true) { ->
            SenviaPhase0Router.showPhase0Dialog(this) { refreshBridgeStatus() }
        }.apply { maxLines = 1 }
        ctrlBar.addView(offloadPickerBtn)

        sessionsBtn = pillButton("Sessions", accent = true) { -> showSessionsDialog() }
        ctrlBar.addView(sessionsBtn)

        ctrlBar.addView(pillButton("+ New Chat") { ->
            SenviaWebUiSessionStore.startNewSession(this, selectedModelPath)
            syncFromPersistentSession(restoreDraft = true)
            Toast.makeText(this, "Started new persistent dialogue", Toast.LENGTH_SHORT).show()
        })

        zoomBadge = TextView(this).apply {
            typeface = tf
            textSize = 10f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(6, 4, 6, 4)
            text = "$textZoom%"
        }
        ctrlBar.addView(zoomBadge)

        val optionsMenuBtn = pillButton("⚙ Options ▾", accent = true) { anchorView ->
            showSentiaChatOptionsPopup(anchorView)
        }
        ctrlBar.addView(optionsMenuBtn)

        val toolsMenuBtn = pillButton("🧰 Tools ▾", accent = true) { anchorView ->
            showSentiaChatToolsPopup(anchorView)
        }
        ctrlBar.addView(toolsMenuBtn)
        chatModeContainer.addView(ctrlBar)

        // Pinned Grove RAG Artifact Chip Bar (`📌 axiom:nsb-18800 ×` + `+ Pin` directory picker!)
        pinnedRagScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 4 }
        }
        pinnedRagRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pinnedRagScroll.addView(pinnedRagRow)
        chatModeContainer.addView(pinnedRagScroll)
        refreshPinnedRagChips()

        // Structured Runtime-State HUD Card (replaces raw red error text)
        runtimeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 16f, 1)
            setPadding(14, 10, 14, 10)
        }

        val topStatusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stateBadgeView = TextView(this).apply {
            typeface = tf
            textSize = 9.5f
            setPadding(12, 4, 12, 4)
            text = "INITIALIZING"
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 10f, 1)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
        }
        topStatusRow.addView(stateBadgeView)

        statusHeadlineView = TextView(this).apply {
            typeface = tf
            textSize = 11.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(10, 0, 4, 0)
            text = "Inspecting local NDK & GGUF runtime..."
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topStatusRow.addView(statusHeadlineView)

        thinkCheckBox = CheckBox(this).apply {
            text = "Think"
            typeface = tf
            textSize = 10f
            isChecked = SentiaBrainConfig.thinkingEnabled(this@SenviaWebUiActivity)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setOnCheckedChangeListener { _, checked ->
                SentiaBrainConfig.setThinkingEnabled(this@SenviaWebUiActivity, checked)
            }
        }
        topStatusRow.addView(thinkCheckBox)

        ragCheckBox = CheckBox(this).apply {
            text = "Grove"
            typeface = tf
            textSize = 10f
            isChecked = SenviaWebUiSessionStore.activeSession(this@SenviaWebUiActivity).useGroveAxioms
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setOnCheckedChangeListener { _, checked ->
                SenviaWebUiSessionStore.updateComposerState(this@SenviaWebUiActivity, useGroveAxioms = checked)
            }
        }
        topStatusRow.addView(ragCheckBox)

        speakCheckBox = CheckBox(this).apply {
            text = "Voice"
            typeface = tf
            textSize = 10f
            isChecked = SenviaPreferences.webUiAutoSpeakReplies(this@SenviaWebUiActivity)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setOnCheckedChangeListener { _, checked ->
                SenviaPreferences.setWebUiAutoSpeakReplies(this@SenviaWebUiActivity, checked)
                if (!checked) SenviaSystemTts.stop()
            }
        }
        topStatusRow.addView(speakCheckBox)
        runtimeCard.addView(topStatusRow)

        runtimeProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 20
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 10).apply {
                topMargin = 6
                bottomMargin = 2
            }
        }
        runtimeCard.addView(runtimeProgressBar)

        statusDetailView = TextView(this).apply {
            typeface = tf
            textSize = 10.2f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(2, 4, 2, 2)
            text = "Checking APK nativeLibraryDir, /data/local/senvia & Ollama :11434..."
        }
        runtimeCard.addView(statusDetailView)

        pipeBanner = TextView(this).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(2, 2, 2, 2)
            text = "Engine: probing... • Pipe: 127.0.0.1:8088 -> :8081"
        }
        runtimeCard.addView(pipeBanner)

        stateActionsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            setPadding(0, 6, 0, 0)
        }
        stateActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stateActionsScroll.addView(stateActionsRow)
        runtimeCard.addView(stateActionsScroll)
        chatModeContainer.addView(runtimeCard)

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    applyWebZoom(zoomScaleFactor * detector.scaleFactor)
                    return true
                }
            },
        )

        chatScroll = object : ScrollView(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                scaleDetector.onTouchEvent(ev)
                if (ev.pointerCount > 1) return true
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 20f, 2)
            setPadding(12, 12, 12, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = 8
                bottomMargin = 8
            }
        }
        chatListCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chatScroll.addView(chatListCol)
        chatModeContainer.addView(chatScroll)

        val composerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        promptInput = EditText(this).apply {
            typeface = tf
            textSize = 12.5f * zoomScaleFactor
            hint = "Ask Sentia AI (local GGUF, Ollama, or Phase 0)..."
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            minLines = 2
            maxLines = 4
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.BORDER_TEAL, 16f, 1)
            setPadding(16, 12, 16, 12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = 8
            }
        }
        composerRow.addView(promptInput)

        sendBtn = Button(this).apply {
            text = "SEND"
            typeface = tf
            textSize = 11.5f
            isAllCaps = false
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 16f, 2)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(22, 18, 22, 18)
            setOnClickListener {
                if (SenviaLlmBridge.isBusy || SenviaWebUiSessionStore.inferringSessionId.isNotEmpty()) {
                    SenviaWebUiSessionStore.cancelActiveInference()
                    Toast.makeText(this@SenviaWebUiActivity, "Stopping token stream...", Toast.LENGTH_SHORT).show()
                } else {
                    submitPrompt()
                }
            }
        }
        promptInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!suppressDraftWatcher) {
                    SenviaWebUiSessionStore.updateComposerState(
                        this@SenviaWebUiActivity,
                        draftPrompt = s?.toString().orEmpty(),
                    )
                }
            }
        })
        composerRow.addView(sendBtn)
        chatModeContainer.addView(composerRow)
        root.addView(chatModeContainer)

        // 3B. Embedded Glyphstream Latent Observatory Host inside Sentia Core
        glyphstreamHostFrame = FrameLayout(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(glyphstreamHostFrame)

        // 3C. Embedded TRACE Console Host inside Sentia Core
        traceHostFrame = FrameLayout(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(traceHostFrame)

        // 3D. Embedded "What Is This?" Epistemic Classifier & Learning Component Database Stream
        whatIsThisScroll = ScrollView(this).apply {
            visibility = View.GONE
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 16f, 1)
            setPadding(12, 10, 12, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        whatIsThisCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        whatIsThisScroll.addView(whatIsThisCol)
        root.addView(whatIsThisScroll)

        // 3E. Embedded Sentia Situational Mind, User State Model, Persistent Companion Memory, 3D/4D Renderer & Quadrivium Lab
        mindLabScroll = ScrollView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val act = this
        val mindLabWrap = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val memActionRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 8, 12, 4)
        }
        memActionRow.addView(Button(act).apply {
            text = "💛 Companion Memory & State"
            typeface = tf; textSize = 10.2f; isAllCaps = false
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            background = SenviaUiChrome.roundedPanel(0xFF132D36.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f, 1)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 6 }
            setOnClickListener {
                com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.showUserMemoryDialog(act)
            }
        })
        memActionRow.addView(Button(act).apply {
            val curC = SenviaPreferences.llmCtxSize(act)
            text = "🧠 Ctx: ${curC / 1024}K"
            typeface = tf; textSize = 10.2f; isAllCaps = false
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f, 1)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.72f)
            setOnClickListener {
                val tiers = intArrayOf(2048, 4096, 6144, 8192)
                val now = SenviaPreferences.llmCtxSize(act)
                val next = tiers[(tiers.indexOfFirst { it == now }.let { if (it < 0) 1 else it } + 1) % tiers.size]
                SenviaPreferences.setLlmCtxSize(act, next)
                this.text = "🧠 Ctx: ${next / 1024}K"
                Toast.makeText(act, "Context set to ${next / 1024}K ($next tok) — restarting engine...", Toast.LENGTH_SHORT).show()
                SenviaLlmBridge.ensureInitializedAsync(act, forceRestartServer = true) {
                    SenviaSafeUi.runOnUiIfAlive(act, "SenviaWebUiActivity#ctxToggle") { refreshBridgeStatus() }
                }
            }
        })
        mindLabWrap.addView(memActionRow)
        val mindLabPanel = com.senvia.workspace.audio.SentiaMindAndPixelRendererPanel(this) { objFile ->
            com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.open(this, objFile)
        }
        mindLabWrap.addView(mindLabPanel)
        mindLabScroll.addView(mindLabWrap)
        root.addView(mindLabScroll)

        setContentView(root)
        setSentiaAnalysisDomain(activeAnalysisDomain, refreshActivePane = false)
        val requestedMode = intent?.getStringExtra(EXTRA_INITIAL_CORE_MODE)?.takeIf { it.isNotBlank() } ?: MODE_CHAT
        switchSentiaCoreMode(requestedMode)
        SenviaWebUiSessionStore.ensureLoaded(this)
        syncFromPersistentSession(restoreDraft = true)
        consumeIncomingSoundPrompt(intent)

        triggerModelRescan(showToast = false)
        armStatePoller()
        SenviaLlmBridge.ensureInitializedAsync(this) {
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#initAsync") { refreshBridgeStatus() }
        }
    }

    override fun onResume() {
        super.onResume()
        com.senvia.workspace.audio.SentiaMindSharedBus.userState.setForegroundModule("SENTIA")
        runCatching { SenviaWorkspaceRoot.get(this).webUiServer.ensureStarted() }
        SenviaWebUiSessionStore.addListener(sessionStoreListener)
        syncFromPersistentSession(restoreDraft = promptInput.text.isNullOrBlank())
        refreshBridgeStatus()
        if (SenviaLlmBridge.isBusy || SenviaWebUiSessionStore.inferringSessionId.isNotEmpty()) {
            armStatePoller()
        }
    }

    override fun onPause() {
        SenviaWebUiSessionStore.updateComposerState(
            this,
            draftPrompt = promptInput.text?.toString().orEmpty(),
            selectedModelPath = selectedModelPath.takeIf { it.isNotBlank() },
            useGroveAxioms = ragCheckBox.isChecked,
        )
        uiHandler.removeCallbacks(statePollRunnable)
        SenviaWebUiSessionStore.removeListener(sessionStoreListener)
        super.onPause()
    }

    private fun syncFromPersistentSession(restoreDraft: Boolean) {
        val cur = SenviaWebUiSessionStore.activeSession(this)
        val allCount = SenviaWebUiSessionStore.listSessions(this).size
        if (::sessionsBtn.isInitialized) {
            sessionsBtn.text = "Sessions ($allCount)"
        }
        if (cur.selectedModelPath.isNotBlank() && selectedModelPath.isBlank()) {
            selectedModelPath = cur.selectedModelPath
        }
        if (::thinkCheckBox.isInitialized) {
            val thOn = SentiaBrainConfig.thinkingEnabled(this)
            if (thinkCheckBox.isChecked != thOn) thinkCheckBox.isChecked = thOn
        }
        if (::ragCheckBox.isInitialized && ragCheckBox.isChecked != cur.useGroveAxioms) {
            ragCheckBox.isChecked = cur.useGroveAxioms
        }
        if (restoreDraft && ::promptInput.isInitialized && cur.draftPrompt.isNotBlank()) {
            suppressDraftWatcher = true
            promptInput.setText(cur.draftPrompt)
            promptInput.setSelection(promptInput.text?.length ?: 0)
            suppressDraftWatcher = false
        }
        val inf = SenviaWebUiSessionStore.inferringSessionId == cur.id
        if (::sendBtn.isInitialized) {
            sendBtn.isEnabled = true
            sendBtn.text = if (inf) "■ STOP" else "SEND"
        }
        renderChatTurns()
    }

    private fun showSessionsDialog() {
        val all = SenviaWebUiSessionStore.listSessions(this)
        val curId = SenviaWebUiSessionStore.activeSession(this).id
        val labels = (
            all.map { s ->
                val mark = if (s.id == curId) "● " else "○ "
                "$mark${s.title} (${s.turns.size} msgs)"
            } + listOf(
                "+ Start New Dialogue Session",
                "Export Current Dialogue -> Markdown (Grove/Exports)",
                "Clear Current Dialogue Messages",
                "Delete Current Dialogue Session",
            )
        ).toTypedArray()

        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle("Persistent Sentia Dialogues")
            .setItems(labels) { _, which ->
                when {
                    which < all.size -> {
                        val target = all[which]
                        SenviaWebUiSessionStore.switchSession(this, target.id)
                        selectedModelPath = target.selectedModelPath
                        syncFromPersistentSession(restoreDraft = true)
                        updateModelButtonLabel()
                    }
                    which == all.size -> {
                        SenviaWebUiSessionStore.startNewSession(this, selectedModelPath)
                        syncFromPersistentSession(restoreDraft = true)
                    }
                    which == all.size + 1 -> {
                        val out = SenviaWebUiSessionStore.exportActiveSessionMarkdown(this)
                        if (out != null) {
                            Toast.makeText(this, "Exported ${out.name} to Grove/Exports", Toast.LENGTH_LONG).show()
                        }
                    }
                    which == all.size + 2 -> {
                        SenviaWebUiSessionStore.clearActiveSessionTurns(this)
                        syncFromPersistentSession(restoreDraft = false)
                    }
                    which == all.size + 3 -> {
                        SenviaWebUiSessionStore.deleteSession(this, curId)
                        syncFromPersistentSession(restoreDraft = true)
                    }
                }
            }
                .setNegativeButton("Close", null)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val reqMode = intent?.getStringExtra(EXTRA_INITIAL_CORE_MODE)
        if (!reqMode.isNullOrBlank()) {
            switchSentiaCoreMode(reqMode)
        }
        consumeIncomingSoundPrompt(intent)
    }

    private fun armStatePoller() {
        uiHandler.removeCallbacks(statePollRunnable)
        uiHandler.postDelayed(statePollRunnable, 500L)
    }

    private fun openGgufFilePicker() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(pick, REQ_PICK_GGUF)
    }

    private fun openIngestDocPicker() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(pick, REQ_PICK_INGEST_DOC)
    }

    private fun triggerIntroGreetingHandshake() {
        promptInput.setText("Run our Sentia Introduction Handshake: introduce yourself, confirm active model and Grove ACCEPTED_K count, and summarize ready capabilities.")
        submitPrompt()
    }

    private fun triggerModelRescan(showToast: Boolean) {
        SenviaLlmBridge.invalidateModelScanCache()
        Thread({
            val entries = scanAllAvailableModels()
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#rescanModels") {
                discoveredEntries = entries
                updateModelButtonLabel()
                refreshBridgeStatus()
                if (showToast) {
                    Toast.makeText(this, "Discovered ${entries.size} local GGUF / Ollama model(s)", Toast.LENGTH_SHORT).show()
                }
            }
        }, "senvia-webui-rescan").apply { isDaemon = true; start() }
    }

    private fun startEngineWithSelectedModel() {
        val reqPath = selectedModelPath.takeIf { it.isNotBlank() }
        armStatePoller()
        SenviaLlmBridge.ensureInitializedAsync(this, requestedModelPath = reqPath, forceRestartServer = true) {
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#startSelected") { refreshBridgeStatus() }
        }
    }

    private fun triggerProvisionEngine() {
        armStatePoller()
        SenviaLlmBridge.ensureInitializedAsync(this, forceInstallBinaries = true) {
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#provisionEngine") { refreshBridgeStatus() }
        }
    }

    private fun triggerStarterDownload(catalogId: String = "qwen2.5-0.5b-q4") {
        armStatePoller()
        SenviaLlmBridge.downloadCatalogGgufAsync(this, catalogId, autoStartAfterDownload = true) { ok, _ ->
            val freshEntries = if (ok) scanAllAvailableModels() else emptyList()
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#starterDownload") {
                if (ok) {
                    selectedModelPath = SenviaLlmBridge.activeModelPath
                    discoveredEntries = freshEntries
                    updateModelButtonLabel()
                }
                refreshBridgeStatus()
            }
        }
    }

    private fun consumeIncomingSoundPrompt(src: Intent?) {
        val sp = src?.getStringExtra(EXTRA_SOUND_PROMPT)?.trim().orEmpty()
        if (sp.isNotEmpty() && ::promptInput.isInitialized) {
            promptInput.setText(buildString { appendLine(sp); append("Deduce physical state, object recurrence, and awareness bounds:") })
        }
    }

    private fun scanAllAvailableModels(): List<DiscoveredEntry> {
        val list = ArrayList<DiscoveredEntry>()
        for (f in SenviaLlmBridge.discoverGgufModels(this)) {
            val mb = f.length() / (1024L * 1024L)
            val fit = if (mb <= 1250L) "3GB SAFE" else "4GB+ RAM"
            list.add(DiscoveredEntry("[GGUF] ${f.name} ($mb MB • $fit)", f.absolutePath))
        }
        for (tag in SenviaLlmBridge.discoverOllamaModels()) {
            list.add(DiscoveredEntry("[Ollama :11434] $tag", "ollama:$tag"))
        }
        return list
    }

    private fun updateModelButtonLabel() {
        if (selectedModelPath.isBlank()) {
            selectedModelPath = SenviaLlmBridge.activeModelPath.ifBlank {
                discoveredEntries.firstOrNull()?.value.orEmpty()
            }
        }
        val shortName = when {
            selectedModelPath.startsWith("ollama:") -> "Ollama: " + selectedModelPath.removePrefix("ollama:").take(14)
            selectedModelPath.isNotBlank() -> "GGUF: " + File(selectedModelPath).name.take(16)
            else -> "Model: (Select)"
        }
        modelPickerBtn.text = shortName
    }

    private fun showModelSelectorDialog() {
        Thread({
            val entries = scanAllAvailableModels()
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#modelSelector") {
                discoveredEntries = entries
                updateModelButtonLabel()
                if (entries.isEmpty()) {
                    showCuratedCatalogDialog()
                    return@runOnUiIfAlive
                }
                val labels = (entries.map { it.label } + listOf("+ Discover & Download Curated GGUF Models...", "+ Browse .gguf via File Picker...")).toTypedArray()
                SenviaSafeUi.showDialogSafely(this) { b ->
                    b.setTitle("Select Local GGUF or Ollama Model")
                        .setItems(labels) { _, which ->
                            when (which) {
                                entries.size -> showCuratedCatalogDialog()
                                entries.size + 1 -> openGgufFilePicker()
                                else -> {
                                    val chosen = entries[which]
                                    selectedModelPath = chosen.value
                                    updateModelButtonLabel()
                                    armStatePoller()
                                    SenviaLlmBridge.ensureInitializedAsync(this, requestedModelPath = chosen.value, forceRestartServer = true) {
                                        SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#switchModel") { refreshBridgeStatus() }
                                    }
                                }
                            }
                        }
                        .setNegativeButton("Cancel", null)
                }
            }
        }, "senvia-webui-models").apply { isDaemon = true; start() }
    }

    private fun showCuratedCatalogDialog() {
        val specs = SenviaLlmBridge.CURATED_GGUF_CATALOG
        val labels = specs.map { sp ->
            val existing = SenviaLlmBridge.isCatalogModelInstalled(this, sp)
            val mark = if (existing != null) "[READY ✓]" else "[STAGE ${sp.sizeMb}MB]"
            "$mark ${sp.title}\n   ${sp.ramHint}"
        }.toTypedArray()

        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle("Discover & Stage Local GGUF Models")
                .setItems(labels) { _, which ->
                    val chosen = specs[which]
                    val existing = SenviaLlmBridge.isCatalogModelInstalled(this, chosen)
                    if (existing != null) {
                        selectedModelPath = existing.absolutePath
                        updateModelButtonLabel()
                        armStatePoller()
                        SenviaLlmBridge.ensureInitializedAsync(this, requestedModelPath = existing.absolutePath, forceRestartServer = true) {
                            SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#catalogModel") { refreshBridgeStatus() }
                        }
                    } else {
                        triggerStarterDownload(chosen.id)
                    }
                }
                .setNegativeButton("Close", null)
        }
    }

    private fun refreshBridgeStatus() {
        val appCtx = applicationContext
        statusWorker.execute {
            val jsonStr = runCatching { String(SenviaLlmBridge.buildStatusJson(appCtx), Charsets.UTF_8) }.getOrDefault("{}")
            lastCachedStatusJson = jsonStr
            val parsed = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return@execute
            SenviaSafeUi.runOnUiIfAlive(this@SenviaWebUiActivity, "SenviaWebUiActivity#bridgeStatus") {
                applyBridgeStatusOnUi(parsed)
            }
        }
    }

    private fun applyBridgeStatusOnUi(raw: JSONObject) {
        val stage = raw.optString("stage", "UNPROVISIONED")
        val stageLabel = raw.optString("stageLabel", stage)
        val headline = raw.optString("headline", stageLabel)
        val detail = raw.optString("detail", "")
        val progress = raw.optInt("progressPct", 0)
        val engineSrc = raw.optString("engineSource", "Unprovisioned")
        val freeRam = raw.optLong("freeRamMb", 0L)
        val ctxSize = raw.optInt("ctxSize", 1024)
        val decThr = raw.optInt("decodeThreads", 4)
        val batThr = raw.optInt("batchThreads", 4)
        val pipe = raw.optString("portPipe", "")
        val busy = raw.optBoolean("initializing", false) || raw.optBoolean("downloadingModel", false) || raw.optBoolean("inferring", false)
        val ready = raw.optBoolean("readyForPrompt", false)

        updateModelButtonLabel()
        val offloadSum = raw.optString("offloadSummary", SenviaPhase0Router.activeOffloadSummary(this))
        offloadPickerBtn.text = "🌐 ${offloadSum.take(18)}"

        val webReady = SenviaPhase0Router.isWebOffloadReady(this)
        val effStage = if (webReady && (stage == "UNPROVISIONED" || stage == "AWAITING_MODEL")) "READY_INFER" else stage
        val effStageLabel = if (webReady && (stage == "UNPROVISIONED" || stage == "AWAITING_MODEL")) "READY • AI STUDIO" else stageLabel
        val effHeadline = if (webReady && (stage == "UNPROVISIONED" || stage == "AWAITING_MODEL")) {
            "Cloud AI Ready (${SenviaPhase0Router.remoteProvider(this).uppercase(Locale.US)} / ${SenviaPhase0Router.remoteModel(this)})"
        } else headline
        val effDetail = if (webReady && (stage == "UNPROVISIONED" || stage == "AWAITING_MODEL")) {
            SenviaPhase0Router.lastWebOffloadError.ifBlank { "Google AI Studio / Cloud offload active — send a prompt to chat or open Glyphstream/TRACE." }
        } else detail

        val badgeCol = when (effStage) {
            "READY_INFER" -> Color.parseColor("#22C55E")
            "PROVISIONING", "DOWNLOADING_MODEL", "STARTING_ENGINE", "WARMING_MODEL", "INFERRING" -> Color.parseColor("#38BDF8")
            "AWAITING_MODEL", "UNPROVISIONED" -> SenviaUiChrome.ACCENT_GOLD
            "RECOVERY_NEEDED" -> Color.parseColor("#F59E0B")
            else -> SenviaUiChrome.PRIMARY_CYAN
        }

        runtimeCard.background = SenviaUiChrome.roundedPanel(
            SenviaUiChrome.CARD_TOP,
            if (effStage == "RECOVERY_NEEDED") Color.parseColor("#F59E0B") else SenviaUiChrome.BORDER_TEAL,
            16f,
            if (effStage == "RECOVERY_NEEDED") 2 else 1,
        )
        stateBadgeView.text = effStageLabel
        stateBadgeView.setTextColor(badgeCol)
        stateBadgeView.background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, badgeCol, 10f, 1)

        statusHeadlineView.text = effHeadline
        statusDetailView.text = effDetail.ifBlank { "Ready" }
        statusDetailView.visibility = if (effDetail.isBlank()) View.GONE else View.VISIBLE

        if (busy) {
            runtimeProgressBar.visibility = View.VISIBLE
            runtimeProgressBar.progress = progress.coerceIn(5, 98)
        } else {
            runtimeProgressBar.visibility = View.GONE
        }

        pipeBanner.text = "Engine: $engineSrc • Free RAM: ${freeRam}MB • Ctx: $ctxSize • -t $decThr/-tb $batThr • $pipe"

        // Contextual Runtime-State Action Pills
        stateActionsRow.removeAllViews()
        when (stage) {
            "UNPROVISIONED" -> {
                stateActionsRow.addView(miniActionPill("Provision ARM64 Engine", accent = true) { triggerProvisionEngine() })
                stateActionsRow.addView(miniActionPill("Rescan Ollama :11434") { triggerModelRescan(showToast = true) })
            }
            "AWAITING_MODEL" -> {
                stateActionsRow.addView(miniActionPill("Get Starter 0.5B GGUF (398MB)", accent = true) { triggerStarterDownload("qwen2.5-0.5b-q4") })
                stateActionsRow.addView(miniActionPill("Get SmolLM2 360M (386MB)") { triggerStarterDownload("smollm2-360m-q8") })
                stateActionsRow.addView(miniActionPill("Browse .gguf") { openGgufFilePicker() })
            }
            "READY_INFER" -> {
                val srvLive = raw.optBoolean("llamaServerLive", false)
                if (srvLive) {
                    stateActionsRow.addView(miniActionPill("Restart Server", accent = true) { startEngineWithSelectedModel() })
                    stateActionsRow.addView(miniActionPill("Stop Server") {
                        SenviaLlmBridge.stopManagedServer()
                        SenviaLlmBridge.clearDiagnosticState(this)
                        refreshBridgeStatus()
                    })
                    stateActionsRow.addView(miniActionPill("Switch Model") { showModelSelectorDialog() })
                } else {
                    stateActionsRow.addView(miniActionPill("Start Server (:8081)", accent = true) { startEngineWithSelectedModel() })
                    stateActionsRow.addView(miniActionPill("Switch / Discover Model") { showModelSelectorDialog() })
                }
            }
            "RECOVERY_NEEDED" -> {
                stateActionsRow.addView(miniActionPill("Start Server (:8081)", accent = true) {
                    SenviaLlmBridge.clearDiagnosticState(this)
                    startEngineWithSelectedModel()
                })
                stateActionsRow.addView(miniActionPill("Retry Safe 512-Ctx Mode") {
                    armStatePoller()
                    SenviaLlmBridge.enableSafeLowRamAndRestartAsync(this, selectedModelPath.takeIf { it.isNotBlank() }) {
                        SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#safeLowRam") { refreshBridgeStatus() }
                    }
                })
                stateActionsRow.addView(miniActionPill("Starter 0.5B GGUF") { triggerStarterDownload("qwen2.5-0.5b-q4") })
                stateActionsRow.addView(miniActionPill("Re-Provision Engine") { triggerProvisionEngine() })
                stateActionsRow.addView(miniActionPill("Copy Diagnostic") {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Sentia Diagnostic", "$headline\n$detail"))
                    Toast.makeText(this, "Diagnostic copied", Toast.LENGTH_SHORT).show()
                })
                stateActionsRow.addView(miniActionPill("Dismiss") {
                    SenviaLlmBridge.clearDiagnosticState(this)
                    refreshBridgeStatus()
                })
            }
        }
        stateActionsScroll.visibility = if (stateActionsRow.childCount > 0) View.VISIBLE else View.GONE

        sendBtn.text = when {
            raw.optBoolean("inferring", false) -> "■ STOP"
            ready -> "SEND"
            stage == "UNPROVISIONED" -> "SETUP"
            stage == "AWAITING_MODEL" -> "MODEL"
            else -> "SEND"
        }
    }

    private fun submitPrompt() {
        val text = promptInput.text?.toString()?.trim().orEmpty()
        val cachedStr = lastCachedStatusJson
        val statusSnap = if (cachedStr.isNotBlank()) {
            runCatching { JSONObject(cachedStr) }.getOrElse { JSONObject() }
        } else {
            JSONObject().put("stage", SenviaLlmBridge.currentStage.name).put("readyForPrompt", true)
        }
        val stage = statusSnap.optString("stage", SenviaLlmBridge.currentStage.name)
        val ready = statusSnap.optBoolean("readyForPrompt", SenviaLlmBridge.currentStage.readyForPrompt)

        val isDirectToolSlash = text.startsWith("/design ", ignoreCase = true) ||
            text.startsWith("/cab01 ", ignoreCase = true) ||
            text.equals("/telemetry", ignoreCase = true) ||
            text.startsWith("/telemetry ", ignoreCase = true) ||
            text.startsWith("/weather ", ignoreCase = true) ||
            SentiaPreDispatchParser.canFulfillWithoutLocalGguf(this, text)
        val offloadReady = statusSnap.optBoolean("offloadReady", false) || SenviaPhase0Router.isAnyOffloadReady(this)

        if (!isDirectToolSlash && !offloadReady && !ready && stage == "UNPROVISIONED") {
            SenviaWebUiSessionStore.updateComposerState(this, draftPrompt = text)
            Toast.makeText(this, "Provisioning local ARM64 engine first — your prompt is saved", Toast.LENGTH_SHORT).show()
            triggerProvisionEngine()
            return
        }
        if (!isDirectToolSlash && !offloadReady && !ready && stage == "AWAITING_MODEL") {
            SenviaWebUiSessionStore.updateComposerState(this, draftPrompt = text)
            showCuratedCatalogDialog()
            return
        }
        if (text.isEmpty()) return

        suppressDraftWatcher = true
        promptInput.setText("")
        suppressDraftWatcher = false

        sendBtn.isEnabled = true
        sendBtn.text = "■ STOP"
        armStatePoller()

        SenviaWebUiSessionStore.submitPromptAsync(
            context = applicationContext,
            promptText = text,
            modelPath = selectedModelPath,
            useGroveAxioms = ragCheckBox.isChecked,
            enableThinking = thinkCheckBox.isChecked,
        ) { ok ->
            if (SenviaSafeUi.isActivityAlive(this@SenviaWebUiActivity)) {
                sendBtn.isEnabled = true
                syncFromPersistentSession(restoreDraft = !ok)
                refreshBridgeStatus()
                if (!ok) {
                    val diag = SenviaWebUiSessionStore.lastErrorDiagnostic
                    if (diag.isNotBlank()) {
                        Toast.makeText(this@SenviaWebUiActivity, diag.take(140), Toast.LENGTH_LONG).show()
                    }
                }
                if (ok && SenviaPreferences.webUiAutoSpeakReplies(this@SenviaWebUiActivity)) {
                    val lastAns = SenviaWebUiSessionStore.activeSession(this@SenviaWebUiActivity)
                        .turns.lastOrNull { it.role == "assistant" }?.content.orEmpty()
                    if (lastAns.isNotBlank()) {
                        SenviaSystemTts.speak(this@SenviaWebUiActivity, lastAns.take(420), urgentFlush = true)
                    }
                }
            }
        }
    }

    private fun refreshPinnedRagChips() {
        if (!::pinnedRagRow.isInitialized) return
        pinnedRagRow.removeAllViews()
        val tf = SenviaPreferences.activeTypeface(this)
        val pins = GroveKnowledgeIngestor.listPinnedArtifactIds(this)
        pinnedRagRow.addView(
            Button(this).apply {
                typeface = tf
                textSize = 9.2f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(10, 4, 10, 4)
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.ACCENT_GOLD, 10f, 1)
                text = if (pins.isEmpty()) "📌 + Pin Grove Artifact" else "📌 + Pin"
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { rightMargin = 6 }
                setOnClickListener { showQuickPinArtifactDialog() }
            }
        )
        for (pid in pins) {
            pinnedRagRow.addView(
                Button(this).apply {
                    typeface = tf
                    textSize = 9.2f
                    isAllCaps = false
                    minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                    setPadding(10, 4, 10, 4)
                    setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    background = SenviaUiChrome.roundedPanel(0xFF0A242E.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f, 1)
                    text = "📌 $pid ×"
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { rightMargin = 6 }
                    setOnClickListener {
                        GroveKnowledgeIngestor.unpinArtifact(this@SenviaWebUiActivity, pid)
                        refreshPinnedRagChips()
                        Toast.makeText(this@SenviaWebUiActivity, "Unpinned $pid", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }

    private fun showQuickPinArtifactDialog() {
        val tf = SenviaPreferences.activeTypeface(this)
        val dirTxt = GroveKnowledgeIngestor.buildCompactDirectoryIndex(this, "", 28)
        val lines = dirTxt.lines().filter { it.startsWith("- ") }
        val ids = ArrayList<String>()
        val labels = ArrayList<String>()
        val idRx = Regex("\\[([^\\]]+)\\]")
        for (ln in lines) {
            val m = idRx.find(ln) ?: continue
            ids.add(m.groupValues[1])
            labels.add(ln.removePrefix("- "))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 14, 20, 10)
        }
        val manualEt = EditText(this).apply {
            typeface = tf
            hint = "Enter exact artifact ID (e.g. axiom:nsb-18800)"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }
        box.addView(manualEt)
        val dlg = AlertDialog.Builder(this)
            .setTitle("📌 Pin Grove Artifact Across Turns")
            .setView(box)
            .setPositiveButton("Pin ID") { _, _ ->
                val raw = manualEt.text.toString().trim()
                if (raw.isNotEmpty()) {
                    GroveKnowledgeIngestor.pinArtifact(this, raw)
                    refreshPinnedRagChips()
                }
            }
            .setNeutralButton("Clear All Pins") { _, _ ->
                GroveKnowledgeIngestor.clearPinnedArtifacts(this)
                refreshPinnedRagChips()
            }
            .setNegativeButton("Cancel", null)
        if (labels.isNotEmpty()) {
            dlg.setItems(labels.toTypedArray()) { _, which ->
                GroveKnowledgeIngestor.pinArtifact(this, ids[which])
                refreshPinnedRagChips()
                Toast.makeText(this, "Pinned ${ids[which]}", Toast.LENGTH_SHORT).show()
            }
        }
        dlg.show()
    }

    private fun renderChatTurns() {
        refreshPinnedRagChips()
        chatListCol.removeAllViews()
        val tf = SenviaPreferences.activeTypeface(this)
        val baseSize = 12.5f * zoomScaleFactor
        val curSession = SenviaWebUiSessionStore.activeSession(this)
        val turns = curSession.turns
        val isSessionInferring = SenviaWebUiSessionStore.inferringSessionId == curSession.id

        if (turns.isEmpty() && !isSessionInferring) {
            chatListCol.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = baseSize * 0.92f
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    setPadding(8, 8, 8, 8)
                    text = "SENTIA AI ${SenviaAppVersion.bannerTag(this@SenviaWebUiActivity)} // Sovereign Cognitive Console (Local GGUF • Ollama • Grove Recall).\n" +
                        "• Tap 'Intro Script' -> 'Save & Run Intro' to customize Sentia's identity and trigger a greeting handshake.\n" +
                        "• Toggle 'Think' above to inspect Sentia's step-by-step process of thought in collapsible cards.\n" +
                        "• Tap '+ Ingest Grove' to feed notes, .md/.txt/.json/.csv files, or folders into Grove ACCEPTED_K (or prefix '@grove' to query)."
                }
            )
            return
        }

        val expandThoughtsDefault = SentiaBrainConfig.thinkingEnabled(this)
        var lastUserPrompt = "Sentia Note"
        for (turn in turns) {
            if (turn.role == "user") {
                lastUserPrompt = turn.content
                chatListCol.addView(
                    TextView(this).apply {
                        typeface = tf
                        textSize = baseSize
                        setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        setPadding(10, 12, 10, 4)
                        setTextIsSelectable(true)
                        text = ">>> ${turn.content}"
                    }
                )
            } else if (turn.role == "assistant") {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
                    setPadding(14, 10, 14, 10)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { setMargins(0, 4, 0, 8) }
                }
                if (turn.backend.isNotBlank()) {
                    card.addView(
                        TextView(this).apply {
                            typeface = tf
                            textSize = baseSize * 0.78f
                            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                            setPadding(0, 0, 0, 4)
                            text = turn.backend
                        }
                    )
                }
                if (turn.groveRefs.isNotBlank()) {
                    val firstRef = turn.groveRefs.substringBefore(',').trim()
                    card.addView(
                        TextView(this).apply {
                            typeface = tf
                            textSize = baseSize * 0.76f
                            setTextColor(SenviaUiChrome.ACCENT_GOLD)
                            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.ACCENT_GOLD, 10f, 1)
                            setPadding(10, 4, 10, 4)
                            text = "Grove Recall: ${turn.groveRefs}"
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                            ).apply { bottomMargin = 6 }
                            setOnClickListener {
                                SenviaNavigation.switchToTab(this@SenviaWebUiActivity, SenviaGroveActivity::class.java) { intent ->
                                    intent.putExtra(SenviaGroveActivity.EXTRA_INITIAL_QUERY, firstRef)
                                }
                            }
                        }
                    )
                }
                if (turn.toolTrace.isNotBlank()) {
                    val toolLines = turn.toolTrace.lines().count { it.startsWith("[Tool #") }.coerceAtLeast(1)
                    var toolExpanded = false
                    val toolBody = TextView(this).apply {
                        typeface = tf
                        textSize = baseSize * 0.84f
                        setTextColor(0xFF86EFAC.toInt())
                        background = SenviaUiChrome.roundedPanel(0xFF07211A.toInt(), 0xFF34D399.toInt(), 10f, 1)
                        setPadding(12, 8, 12, 8)
                        setTextIsSelectable(true)
                        text = turn.toolTrace
                        visibility = View.GONE
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = 8 }
                    }
                    val toolToggleBtn = Button(this).apply {
                        typeface = tf
                        textSize = 9.4f * zoomScaleFactor
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0
                        setPadding(12, 6, 12, 6)
                        background = SenviaUiChrome.roundedPanel(0xFF07211A.toInt(), 0xFF34D399.toInt(), 10f, 1)
                        setTextColor(0xFF34D399.toInt())
                        text = "▶ ⚙ Tool Used ($toolLines)"
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = 6 }
                        setOnClickListener {
                            toolExpanded = !toolExpanded
                            toolBody.visibility = if (toolExpanded) View.VISIBLE else View.GONE
                            text = if (toolExpanded) "▼ ⚙ Hide Tool Output ($toolLines)" else "▶ ⚙ Tool Used ($toolLines)"
                        }
                    }
                    card.addView(toolToggleBtn)
                    card.addView(toolBody)
                }
                if (turn.thinking.isNotBlank()) {
                    val wordCount = turn.thinking.split(Regex("\\s+")).count { it.isNotEmpty() }
                    var expanded = expandThoughtsDefault
                    val thinkBody = TextView(this).apply {
                        typeface = tf
                        textSize = baseSize * 0.88f
                        setTextColor(SenviaUiChrome.MUTED_SLATE)
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, Color.parseColor("#38BDF8"), 10f, 1)
                        setPadding(12, 8, 12, 8)
                        setTextIsSelectable(true)
                        text = turn.thinking
                        visibility = if (expanded) View.VISIBLE else View.GONE
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = 8 }
                    }
                    val toggleBtn = Button(this).apply {
                        typeface = tf
                        textSize = 9.5f * zoomScaleFactor
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0
                        setPadding(12, 6, 12, 6)
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 10f, 1)
                        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        text = if (expanded) "▼ Hide Thinking Process ($wordCount words)" else "▶ Thinking... ($wordCount words)"
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = 6 }
                        setOnClickListener {
                            expanded = !expanded
                            thinkBody.visibility = if (expanded) View.VISIBLE else View.GONE
                            text = if (expanded) "▼ Hide Thinking Process ($wordCount words)" else "▶ Thinking... ($wordCount words)"
                        }
                    }
                    card.addView(toggleBtn)
                    card.addView(thinkBody)
                }
                card.addView(
                    TextView(this).apply {
                        typeface = tf
                        textSize = baseSize
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        setTextIsSelectable(true)
                        text = turn.content
                    }
                )
                val capturedTitle = lastUserPrompt.take(72)
                val capturedBody = turn.content
                val replyActionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = 8 }
                }
                replyActionRow.addView(
                    Button(this).apply {
                        text = "▶ Speak"
                        typeface = tf
                        textSize = 10f * zoomScaleFactor
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0
                        setPadding(14, 8, 14, 8)
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 12f, 1)
                        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { rightMargin = 8 }
                        setOnClickListener {
                            if (SenviaSystemTts.isSpeaking) {
                                SenviaSystemTts.stop()
                            } else {
                                SenviaSystemTts.speak(this@SenviaWebUiActivity, capturedBody.take(520), urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
                            }
                        }
                    }
                )
                card.addView(replyActionRow)
                card.addView(
                    Button(this).apply {
                        text = "+ Stage Reply to Grove Proposals"
                        typeface = tf
                        textSize = 10f * zoomScaleFactor
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0
                        setPadding(14, 8, 14, 8)
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.ACCENT_GOLD, 12f, 1)
                        setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = 8 }
                        setOnClickListener {
                            runCatching {
                                val pid = SenviaWorkspaceRoot.get(this@SenviaWebUiActivity).grove.proposeGenerated(
                                    GeneratedProposal(
                                        proposedType = GroveObjectType.AXIOM,
                                        proposedTitle = capturedTitle,
                                        domain = "eng.sentia_console",
                                        bodyText = capturedBody,
                                        engine = "sentia-native",
                                        model = File(selectedModelPath.ifBlank { "local-gguf" }).name,
                                    )
                                )
                                Toast.makeText(this@SenviaWebUiActivity, "Staged ${pid.value} in Grove!", Toast.LENGTH_SHORT).show()
                            }.onFailure { e ->
                                Toast.makeText(this@SenviaWebUiActivity, "Stage skipped: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
                chatListCol.addView(card)
            }
        }

        if (isSessionInferring) {
            val liveThink = SenviaWebUiSessionStore.streamingThinkingPreview
            val liveAns = SenviaWebUiSessionStore.streamingAnswerPreview
            val liveRefs = SenviaLlmBridge.liveStreamGroveRefs
            val streamCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, Color.parseColor("#38BDF8"), 14f, 1)
                setPadding(14, 10, 14, 10)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 4, 0, 8) }
            }
            streamCard.addView(TextView(this).apply {
                typeface = tf; textSize = baseSize * 0.78f
                setTextColor(Color.parseColor("#38BDF8"))
                text = "● LIVE SSE STREAMING (tap ■ STOP to halt)"
            })
            if (liveRefs.isNotBlank()) {
                streamCard.addView(TextView(this).apply {
                    typeface = tf; textSize = baseSize * 0.76f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    text = "Grove Recall: $liveRefs"
                    setPadding(0, 4, 0, 4)
                })
            }
            if (liveThink.isNotBlank()) {
                streamCard.addView(TextView(this).apply {
                    typeface = tf; textSize = baseSize * 0.86f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 10f, 1)
                    setPadding(10, 8, 10, 8)
                    text = buildString { appendLine("▼ Thinking (live):"); append(liveThink) }
                })
            }
            streamCard.addView(TextView(this).apply {
                typeface = tf; textSize = baseSize
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(0, 6, 0, 2)
                text = liveAns.ifBlank {
                    if (SentiaBrainConfig.thinkingEnabled(this@SenviaWebUiActivity)) {
                        "Thinking... streaming reasoning tokens from llama-server..."
                    } else {
                        "Streaming tokens from local engine..."
                    }
                }
            })
            chatListCol.addView(streamCard)
        }
        chatScroll.post { chatScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun applyWebZoom(targetScale: Float) {
        val clamped = targetScale.coerceIn(MIN_SCALE, MAX_SCALE)
        if (abs(clamped - zoomScaleFactor) < 0.01f) return
        zoomScaleFactor = clamped
        textZoom = (zoomScaleFactor * 100f).roundToInt()
        zoomBadge.text = "$textZoom%"
        promptInput.textSize = 12.5f * zoomScaleFactor
        renderChatTurns()
        getSharedPreferences(PREFS_WEBUI, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_TEXT_SCALE, zoomScaleFactor)
            .apply()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_GGUF && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val resolvedPath = resolveSafGgufPath(uri)
            if (resolvedPath != null) {
                selectedModelPath = resolvedPath
                discoveredEntries = scanAllAvailableModels()
                updateModelButtonLabel()
                armStatePoller()
                SenviaLlmBridge.ensureInitializedAsync(this, requestedModelPath = resolvedPath, forceRestartServer = true) {
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#pickedGguf") { refreshBridgeStatus() }
                }
            }
        } else if (requestCode == REQ_PICK_REALITY_IMAGE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                val bmp = runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    contentResolver.openInputStream(uri)?.use { ins -> BitmapFactory.decodeStream(ins, null, opts) }
                }.getOrNull()
                if (bmp != null) {
                    val leaf = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.take(28) ?: "VisualFrame"
                    AlpheuVisionBridge.loadRealityVisualBitmap(bmp, leaf)
                    AlpheuVisionBridge.cacheLoadedRealityBitmapToFile(this, bmp, leaf)
                    bmp.recycle()
                    AlpheuVisionBridge.runTesseractOcrOnActiveVisualAsync(this) { _, _ ->
                        SenviaSafeUi.runOnUiIfAlive(this@SenviaWebUiActivity, "SenviaWebUiActivity#autoOcr") {
                            if (activeCoreMode == MODE_WHAT_IS_THIS) rebuildWhatIsThisPane()
                        }
                    }
                }
                SenviaSafeUi.runOnUiIfAlive(this@SenviaWebUiActivity, "SenviaWebUiActivity#realityImg") {
                    if (bmp != null) {
                        setSentiaAnalysisDomain("REALITY", refreshActivePane = true)
                        Toast.makeText(this, "Analyzed visual frame in Sentia Core", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Could not decode selected image", Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        } else if (requestCode == REQ_PICK_INGEST_DOC && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                val n = GroveKnowledgeIngestor.ingestUri(this, uri)
                SenviaSafeUi.runOnUiIfAlive(this@SenviaWebUiActivity, "SenviaWebUiActivity#ingestDoc") {
                    Toast.makeText(
                        this,
                        if (n > 0) "Ingested $n chunk(s) into Grove ACCEPTED_K!" else "Selected file had no readable text",
                        Toast.LENGTH_LONG,
                    ).show()
                    refreshBridgeStatus()
                }
            }.start()
        }
    }

    private fun resolveSafGgufPath(uri: Uri): String? {
        runCatching {
            if (DocumentsContract.isDocumentUri(this, uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                if (docId.startsWith("primary:")) {
                    val f = File("/storage/emulated/0/" + docId.removePrefix("primary:"))
                    if (f.exists() && f.canRead()) return f.absolutePath
                } else if (docId.startsWith("senvia:")) {
                    val rel = docId.substringAfter('/', "")
                    val cand = File("/storage/emulated/0/Senvia/$rel")
                    if (cand.exists() && cand.canRead()) return cand.absolutePath
                } else if (':' in docId) {
                    val vol = docId.substringBefore(':')
                    val rel = docId.substringAfter(':')
                    val sd = File("/storage/$vol/$rel")
                    if (sd.exists() && sd.canRead()) return sd.absolutePath
                }
            }
        }
        return runCatching {
            val destDir = File(SenviaRuntimeBootstrap.runtimeRoot(this), "models").apply { mkdirs() }
            val leaf = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "selected_model.gguf"
            val cleanLeaf = if (leaf.endsWith(".gguf", true)) leaf else "$leaf.gguf"
            val dest = File(destDir, cleanLeaf)
            contentResolver.openInputStream(uri)?.use { ins -> dest.outputStream().use { outs -> ins.copyTo(outs) } }
            dest.takeIf { it.length() > 1024L }?.absolutePath
        }.getOrNull()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC_PERM) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                EngineEarBridge.startCapture(this)
                updateDomainAndSensorChrome()
                if (activeCoreMode == MODE_WHAT_IS_THIS) rebuildWhatIsThisPane()
            }
            return
        }
        if (requestCode == REQ_STORAGE_PERM) {
            triggerModelRescan(showToast = false)
            SenviaLlmBridge.ensureInitializedAsync(this) {
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#permInitAsync") { refreshBridgeStatus() }
            }
        }
    }

    private fun miniActionPill(label: String, accent: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            typeface = SenviaPreferences.activeTypeface(this@SenviaWebUiActivity)
            textSize = 10f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(14, 8, 14, 8)
            background = SenviaUiChrome.roundedPanel(
                if (accent) SenviaUiChrome.BG_DEEP else SenviaUiChrome.CARD_BOTTOM,
                if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                12f,
                1,
            )
            setTextColor(if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, 0, 8, 0) }
            setOnClickListener { onClick() }
        }

    private fun showSentiaChatOptionsPopup(anchorView: View) {
        SenviaTwoLayerToolboxPopup.show(
            context = this,
            anchor = anchorView,
            title = "SENTIA CORE // OPTIONS",
            categories = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "Dialogue & Display",
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "A+ Larger Chat Text (${(zoomScaleFactor * 100).roundToInt()}%)" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) { applyWebZoom(zoomScaleFactor + 0.12f) },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "A- Smaller Chat Text" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) { applyWebZoom(zoomScaleFactor - 0.12f) },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { if (activeAnalysisDomain == "REALITY") "Domain: 🌐 Reality" else "Domain: 🕹 Simulation" },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) { setSentiaAnalysisDomain(if (activeAnalysisDomain == "REALITY") "SIMULATION" else "REALITY") },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "Intro Script" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) { SentiaBrainConfig.showIntroScriptDialog(this) { triggerIntroGreetingHandshake() } },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                if (com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm) {
                                    "🔒 GBNF ASCII Grammar: ON"
                                } else {
                                    "🔓 GBNF ASCII Grammar: OFF"
                                }
                            },
                            activeProvider = { com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm },
                            accentArgb = 0xFF34D399.toInt(),
                        ) {
                            val nextG = !com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm
                            com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm = nextG
                            Toast.makeText(this, if (nextG) "llama.cpp GBNF ASCII Grammar ENABLED" else "GBNF Grammar DISABLED", Toast.LENGTH_SHORT).show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                if (com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.recordTrainingTurns) {
                                    "📝 Record Turns → JSONL: ON"
                                } else {
                                    "📝 Record Turns → JSONL: OFF"
                                }
                            },
                            activeProvider = { com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.recordTrainingTurns },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            val nextR = !com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.recordTrainingTurns
                            com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.recordTrainingTurns = nextR
                            Toast.makeText(this, if (nextR) "Recording Sentia turns to TRL JSONL dataset" else "Stopped JSONL recording", Toast.LENGTH_SHORT).show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📦 Export TRL Fine-Tune JSONL" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            val dsDir = File(com.senvia.workspace.android.AndroidWorkspaceStorage(this).sharedRoot(), "Sentia/datasets")
                            val out = com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.exportTrlJsonlDataset(
                                File(dsDir, "senvia_ascii_expression_v1.jsonl"),
                            )
                            Toast.makeText(this, "Exported ${out.name} (${out.length()} bytes) to Sentia/datasets/", Toast.LENGTH_LONG).show()
                        },
                    ),
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "Engine Runtime",
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📂 Browse Local .gguf" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) { openGgufFilePicker() },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🔄 Rescan Models" },
                            accentArgb = SenviaUiChrome.BORDER_TEAL,
                        ) { triggerModelRescan(showToast = true) },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "▶ Start / Restart Server" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) { startEngineWithSelectedModel() },
                    ),
                ),
            ),
        )
    }

    private fun showSentiaChatToolsPopup(anchorView: View) {
        SenviaTwoLayerToolboxPopup.show(
            context = this,
            anchor = anchorView,
            title = "SENTIA CORE // TOOLS",
            categories = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "Knowledge, Vision & Sensors",
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "+ Ingest Grove" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            GroveKnowledgeIngestor.showIngestHubDialog(
                                activity = this,
                                onPickFileRequested = { openIngestDocPicker() },
                                onIngested = { refreshBridgeStatus() },
                            )
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🎙 + Audio Sound-to-Prompt" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            val sp = EngineEarBridge.pollCurrentSoundPrompt()
                            if (sp.isBlank()) {
                                Toast.makeText(this, "Enable 🎙 Mic above or play audio in Audio first", Toast.LENGTH_SHORT).show()
                            } else {
                                val existing = promptInput.text?.toString()?.trim().orEmpty()
                                promptInput.setText(buildString {
                                    if (existing.isNotEmpty()) appendLine(existing)
                                    appendLine(sp)
                                    append("Interpret physical state & bounds:")
                                })
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🧭 Phase 0 Router" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) { SenviaPhase0Router.showPhase0Dialog(this) { refreshBridgeStatus() } },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🔬 Open Glyphstream Observatory" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            com.senvia.workspace.glyphstream.GlyphstreamLatentObservatoryOverlay.open(this)
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌦 Glyphstream Explorer v0.1 (Weather/Vision)" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            com.senvia.workspace.glyphstream.GlyphstreamLatentObservatoryOverlay.open(
                                activity = this,
                                initialTab = com.senvia.workspace.glyphstream.ObservatoryStageTab.EXPLORER_V01,
                            )
                        },
                    ),
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "⚙ Engineering Lab (Phase 3)",
                    accentArgb = Color.parseColor("#34D399"),
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⚙ Design-Test-Refine Lab" },
                            accentArgb = Color.parseColor("#34D399"),
                            closeOnSelect = true,
                        ) {
                            SentiaEngineeringToolPipeline.showEngineeringDesignLabDialog(this)
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "💛 Companion Memory & Care (${com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.listMemories(this).size})" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.showUserMemoryDialog(this)
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🧠 Cycle Context Size (${SenviaPreferences.llmCtxSize(this) / 1024}K -> 6K/8K)" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = false,
                        ) {
                            val tiers = intArrayOf(2048, 4096, 6144, 8192)
                            val now = SenviaPreferences.llmCtxSize(this)
                            val next = tiers[(tiers.indexOfFirst { it == now }.let { if (it < 0) 1 else it } + 1) % tiers.size]
                            SenviaPreferences.setLlmCtxSize(this, next)
                            Toast.makeText(this, "Sentia context set to ${next / 1024}K ($next tok)", Toast.LENGTH_SHORT).show()
                            SenviaLlmBridge.ensureInitializedAsync(this, forceRestartServer = true) {
                                SenviaSafeUi.runOnUiIfAlive(this, "SenviaWebUiActivity#ctxToolbox") { refreshBridgeStatus() }
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🍵 Inspect Objects (Is the Tea Hot?)" },
                            accentArgb = 0xFF34D399.toInt(),
                            closeOnSelect = true,
                        ) {
                            com.senvia.workspace.grove.SenviaWorldObjectRegistry.showObjectInspectorDialog(this)
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌿 Quadrivium Growth Lab (0·1·φ·π)" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            com.senvia.workspace.grove.SenviaQuadriviumService.showQuadriviumGrowthLabDialog(this) { objFile ->
                                com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.open(this, objFile)
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⚖ CAB-01 7-D SI Gate" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            SentiaEngineeringToolPipeline.showCab01EquationVerifierDialog(this)
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📡 + Live Sim Telemetry" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            val snap = SentiaEngineeringToolPipeline.toolSimReadTelemetrySnapshot().toString(2).take(1200)
                            promptInput.setText("Analyze live SenviaOS simulator telemetry & propose engineering refinements:\n$snap")
                        },
                    ),
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "🖥 System, PTY/SSH, Tiles & Apps",
                    accentArgb = Color.parseColor("#38BDF8"),
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📊 ps -a Process Inspection" },
                            accentArgb = Color.parseColor("#38BDF8"),
                            closeOnSelect = true,
                        ) {
                            promptInput.setText("/ps -t")
                            submitPrompt()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🛡 netstat & Firewall Audit" },
                            accentArgb = Color.parseColor("#34D399"),
                            closeOnSelect = true,
                        ) {
                            promptInput.setText("/netstat")
                            submitPrompt()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⌨ PTY / SSH Command" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            val input = android.widget.EditText(this).apply {
                                hint = "uname -a && id  OR  ssh user@host"
                                setText("uname -a && id")
                            }
                            AlertDialog.Builder(this)
                                .setTitle("Sentia Native PTY / SSH")
                                .setView(input)
                                .setPositiveButton("Run in PTY") { _, _ ->
                                    val c = input.text?.toString()?.trim().orEmpty()
                                    if (c.isNotEmpty()) {
                                        promptInput.setText(if (c.startsWith("ssh ", true)) "/$c" else "/pty $c")
                                        submitPrompt()
                                    }
                                }
                                .setNeutralButton("SSH Probe") { _, _ ->
                                    val t = input.text?.toString()?.trim().orEmpty().removePrefix("ssh ").ifBlank { "127.0.0.1:22" }
                                    promptInput.setText("/ssh probe $t")
                                    submitPrompt()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⬡ Active Tiles & Homescreen" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            val actions = arrayOf(
                                "Inspect Active Canopy Tiles" to "/tiles list",
                                "Toggle Glyphstream System View" to "/tiles glyphstream toggle",
                                "Cycle CPU Graph Mode" to "/tiles cpu_mode",
                                "Tare / Zero IMU Horizon" to "/tiles zero_imu",
                                "Homescreen Status" to "/home status",
                                "Layout: Cognitive Hex Cockpit" to "/home layout cognitive_hex_cockpit",
                                "Layout: Steward Console Altar" to "/home layout steward_console_altar",
                                "Layout: Living Canopy (3D)" to "/home layout living_canopy",
                                "Theme: Cognitive Hex Gold" to "/home theme cognitive_hex_gold",
                                "Theme: Canopy Cyan" to "/home theme canopy_cyan",
                            )
                            AlertDialog.Builder(this)
                                .setTitle("Active Tiles & Homescreen")
                                .setItems(actions.map { it.first }.toTypedArray()) { _, idx ->
                                    promptInput.setText(actions[idx].second)
                                    submitPrompt()
                                }
                                .setNegativeButton("Close", null)
                                .show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🚀 App & Studio Launcher" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            val cands = com.senvia.workspace.shell.SentiaSystemTilesHomeAndAppsController.discoverAppsAndStudios(this, "").take(40)
                            val labels = cands.map { "[${it.kind}] ${it.label}" }.toTypedArray()
                            AlertDialog.Builder(this)
                                .setTitle("Open App or Studio (${cands.size})")
                                .setItems(labels) { _, idx ->
                                    promptInput.setText("/open ${cands[idx].routeOrPackage}")
                                    submitPrompt()
                                }
                                .setNeutralButton("List All") { _, _ ->
                                    promptInput.setText("/apps")
                                    submitPrompt()
                                }
                                .setNegativeButton("Close", null)
                                .show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🗄 SQL Network DB & WHOIS" },
                            accentArgb = 0xFF34D399.toInt(),
                            closeOnSelect = true,
                        ) { com.senvia.workspace.firewall.SenviaNetworkSqlConsoleOverlay.open(this) },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📷 Vision Poller & Inner Peace" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) { com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller.showVisionPollerAndPeaceDialog(this) },
                    ),
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "Provision & Models",
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌐 Discover Curated Models" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) { showCuratedCatalogDialog() },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⚙ Provision Native Engine" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) { triggerProvisionEngine() },
                    ),
                ),
            ),
        )
    }

    private fun sampleActiveAnalysisDomain(domain: String, publish: Boolean): String {
        return when (domain) {
            "AI_MODEL" -> {
                val aiNow = com.senvia.workspace.glyphstream.GlyphstreamBus.latestAiModelState
                val effProv = if (SenviaPhase0Router.isWebOffloadReady(this)) {
                    SenviaPhase0Router.remoteProvider(this).uppercase(Locale.US)
                } else aiNow.providerLabel
                val effModel = if (SenviaPhase0Router.isWebOffloadReady(this)) {
                    SenviaPhase0Router.remoteModel(this)
                } else aiNow.modelId.ifBlank { selectedModelPath.substringAfterLast('/') }
                val refreshed = aiNow.copy(
                    providerLabel = effProv,
                    modelId = effModel,
                    timestampMs = System.currentTimeMillis(),
                )
                if (publish) {
                    com.senvia.workspace.glyphstream.GlyphstreamBus.publishAiModelCognitiveState(refreshed, emitFrame = true)
                }
                "Sampled Sentia AI Model (${refreshed.phase} • $effProv/$effModel)"
            }
            "REALITY" -> {
                AlpheuVisionBridge.analysisRealityMode = true
                val ear = EngineEarBridge.latest
                val domHz = when {
                    ear.bioPitchF0Hz > 0 -> ear.bioPitchF0Hz
                    ear.temporalCentroidHz > 0 -> ear.temporalCentroidHz
                    else -> 440
                }
                val snap = AlpheuVisionBridge.sampleRealitySpectralOrVisual(
                    bands16 = ear.bands16,
                    rmsPermille = ear.rmsPermille,
                    centroidHz = domHz,
                    micActive = ear.active,
                    publishDirectly = publish,
                )
                "Sampled General Reality (${snap.observations.size} spectral/visual obs)"
            }
            else -> {
                AlpheuVisionBridge.analysisRealityMode = false
                runCatching { GlyphstreamBus.liveBootstrapSampler?.invoke() }
                AlpheuVisionBridge.captureAndPublishLiveVision(null)
                "Sampled Simulated World telemetry"
            }
        }
    }

    private fun setSentiaAnalysisDomain(domain: String, refreshActivePane: Boolean = true) {
        activeAnalysisDomain = when (domain) {
            "AI_MODEL" -> "AI_MODEL"
            "SIMULATION" -> "SIMULATION"
            else -> "REALITY"
        }
        GlyphstreamBus.analysisDomainMode = activeAnalysisDomain
        AlpheuVisionBridge.analysisRealityMode = (activeAnalysisDomain == "REALITY")
        sampleActiveAnalysisDomain(activeAnalysisDomain, publish = true)
        updateDomainAndSensorChrome()
        if (refreshActivePane) {
            when (activeCoreMode) {
                MODE_GLYPHSTREAM -> mountEmbeddedGlyphstream()
                MODE_TRACE -> mountEmbeddedTrace()
                MODE_WHAT_IS_THIS -> rebuildWhatIsThisPane()
            }
        }
    }

    private fun toggleLiveSpectralMic() {
        if (EngineEarBridge.latest.active) {
            EngineEarBridge.stopCapture()
            updateDomainAndSensorChrome()
            if (activeCoreMode == MODE_WHAT_IS_THIS) rebuildWhatIsThisPane()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_PERM)
            return
        }
        EngineEarBridge.startCapture(this) {
            if (activeAnalysisDomain == "REALITY") {
                sampleActiveAnalysisDomain("REALITY", publish = true)
            }
        }
        updateDomainAndSensorChrome()
        if (activeCoreMode == MODE_WHAT_IS_THIS) rebuildWhatIsThisPane()
    }

    private fun openRealityVisualPicker() {
        runCatching {
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            startActivityForResult(pick, REQ_PICK_REALITY_IMAGE)
        }.onFailure {
            Toast.makeText(this, "Document image picker unavailable on this host", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateDomainAndSensorChrome() {
        val isAi = activeAnalysisDomain == "AI_MODEL"
        val isReal = activeAnalysisDomain == "REALITY"
        val isSim = activeAnalysisDomain == "SIMULATION"
        domainAiBtn.background = SenviaUiChrome.roundedPanel(
            if (isAi) 0xFF133D46.toInt() else SenviaUiChrome.CARD_BOTTOM,
            if (isAi) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
            10f,
            if (isAi) 2 else 1,
        )
        domainAiBtn.setTextColor(if (isAi) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)

        domainRealityBtn.background = SenviaUiChrome.roundedPanel(
            if (isReal) 0xFF133D46.toInt() else SenviaUiChrome.CARD_BOTTOM,
            if (isReal) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
            10f,
            if (isReal) 2 else 1,
        )
        domainRealityBtn.setTextColor(if (isReal) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)

        domainSimBtn.background = SenviaUiChrome.roundedPanel(
            if (isSim) 0xFF133D46.toInt() else SenviaUiChrome.CARD_BOTTOM,
            if (isSim) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
            10f,
            if (isSim) 2 else 1,
        )
        domainSimBtn.setTextColor(if (isSim) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)

        val micLive = EngineEarBridge.latest.active
        liveMicBtn.text = if (micLive) "🎙 Mic: LIVE" else "🎙 Mic"
        liveMicBtn.background = SenviaUiChrome.roundedPanel(
            if (micLive) 0xFF103B2A.toInt() else SenviaUiChrome.CARD_BOTTOM,
            if (micLive) Color.parseColor("#22C55E") else SenviaUiChrome.PRIMARY_CYAN,
            10f,
            if (micLive) 2 else 1,
        )
        liveMicBtn.setTextColor(if (micLive) Color.parseColor("#86EFAC") else SenviaUiChrome.PRIMARY_CYAN)

        val hasVis = AlpheuVisionBridge.hasDedicatedRealityVisual()
        loadVisualBtn.text = if (hasVis) "📷 Visual ✓" else "📷 Frame"
        loadVisualBtn.background = SenviaUiChrome.roundedPanel(
            if (hasVis) 0xFF172554.toInt() else SenviaUiChrome.CARD_BOTTOM,
            if (hasVis) Color.parseColor("#38BDF8") else SenviaUiChrome.PRIMARY_CYAN,
            10f,
            1,
        )
        loadVisualBtn.setTextColor(Color.parseColor("#BAE6FD"))

        val visLbl = AlpheuVisionBridge.latestVisualMetrics.sourceLabel
        val aiSt = com.senvia.workspace.glyphstream.GlyphstreamBus.latestAiModelState
        domainSummaryTv.text = when {
            isAi -> "AI Model Internals • ${aiSt.phase} • ${aiSt.providerLabel} (${aiSt.modelId.ifBlank { "standby" }}) • RAG ${aiSt.ragAxiomHits} • ${String.format(Locale.US, "%.1f tok/s", aiSt.tokensPerSec)}"
            isReal -> "Reality Analysis • ${if (micLive) "16-Band Mic LIVE" else "Mic Standby"} • Visual: $visLbl"
            else -> "Simulation Analysis • Live 3D Sanctuary / Flight / Driving / Undersea / Orbital Bus"
        }
    }

    private fun switchSentiaCoreMode(mode: String) {
        activeCoreMode = when (mode) {
            MODE_MIND_LAB, MODE_GLYPHSTREAM, MODE_TRACE, MODE_WHAT_IS_THIS -> mode
            else -> MODE_CHAT
        }
        for ((id, btn) in coreModeButtons) {
            val active = (id == activeCoreMode)
            btn.background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF17454E.toInt() else SenviaUiChrome.CARD_TOP,
                if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                12f,
                if (active) 2 else 1,
            )
            btn.setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }

        chatModeContainer.visibility = if (activeCoreMode == MODE_CHAT) View.VISIBLE else View.GONE
        mindLabScroll.visibility = if (activeCoreMode == MODE_MIND_LAB) View.VISIBLE else View.GONE
        glyphstreamHostFrame.visibility = if (activeCoreMode == MODE_GLYPHSTREAM) View.VISIBLE else View.GONE
        traceHostFrame.visibility = if (activeCoreMode == MODE_TRACE) View.VISIBLE else View.GONE
        whatIsThisScroll.visibility = if (activeCoreMode == MODE_WHAT_IS_THIS) View.VISIBLE else View.GONE

        if (activeCoreMode != MODE_GLYPHSTREAM) glyphstreamHostFrame.removeAllViews()
        if (activeCoreMode != MODE_TRACE) traceHostFrame.removeAllViews()

        updateDomainAndSensorChrome()
        when (activeCoreMode) {
            MODE_GLYPHSTREAM -> mountEmbeddedGlyphstream()
            MODE_TRACE -> mountEmbeddedTrace()
            MODE_WHAT_IS_THIS -> rebuildWhatIsThisPane()
        }
    }

    private fun mountEmbeddedGlyphstream() {
        sampleActiveAnalysisDomain(activeAnalysisDomain, publish = true)
        GlyphstreamLatentObservatoryOverlay.open(
            activity = this,
            embeddedHost = glyphstreamHostFrame,
            onSwitchToTraceEmbedded = { switchSentiaCoreMode(MODE_TRACE) },
        )
    }

    private fun mountEmbeddedTrace() {
        sampleActiveAnalysisDomain(activeAnalysisDomain, publish = true)
        GlyphstreamTraceConsoleOverlay.open(
            activity = this,
            embeddedHost = traceHostFrame,
            onSwitchToObservatoryEmbedded = { switchSentiaCoreMode(MODE_GLYPHSTREAM) },
        )
    }

    private fun rebuildWhatIsThisPane() {
        whatIsThisCol.removeAllViews()
        sampleActiveAnalysisDomain(activeAnalysisDomain, publish = true)
        updateDomainAndSensorChrome()

        val tf = SenviaPreferences.activeTypeface(this)
        val report = SentiaLearningComponentDb.evaluateWhatIsThis(this, activeAnalysisDomain)
        val verdictColor = report.verdict.accentArgb

        // 1. Epistemic Status Banner (KNOWN | UNDETERMINED | UNKNOWN)
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, verdictColor, 14f, 2)
            setPadding(14, 12, 14, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 8 }
        }
        statusCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 9.6f
            setTextColor(verdictColor)
            text = "EPISTEMIC STATE // ${report.verdict.badge}"
        })
        statusCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 13.0f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, 4, 0, 4)
            text = report.headline
        })
        statusCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 10.4f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            text = report.epistemicExplanation
        })

        // Action Bar inside Status Card
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10, 0, 0)
        }
        actRow.addView(miniActionPill("🔄 Re-Analyze") {
            rebuildWhatIsThisPane()
        })
        val pendingUnknowns = GlyphstreamBus.latestUnrecognizedQueries
        val showIdentifyPrompt = (report.verdict == SentiaLearningComponentDb.EpistemicVerdict.UNKNOWN) || pendingUnknowns.isNotEmpty()
        actRow.addView(miniActionPill(if (showIdentifyPrompt) "❓ What Is This? (Grow DB)" else "❓ Teach Unknown (LLM)", accent = true) {
            SentiaStructuralGrowthEngine.showUnknownPhenomenonQueryDialog(
                activity = this,
                query = pendingUnknowns.firstOrNull(),
                liveVector = report.liveVector,
            ) {
                rebuildWhatIsThisPane()
            }
        })
        actRow.addView(miniActionPill("🧠 Ask Sentia AI", accent = true) {
            val inquiry = SentiaLearningComponentDb.buildSentiaInquiryPrompt(report)
            switchSentiaCoreMode(MODE_CHAT)
            promptInput.setText(inquiry)
            submitPrompt()
        })
        actRow.addView(miniActionPill("➕ Teach & Save", accent = true) {
            SentiaLearningComponentDb.showTeachComponentDialog(this, report.liveVector) {
                rebuildWhatIsThisPane()
            }
        })
        actRow.addView(miniActionPill("📚 DB (${report.totalCatalogCount})") {
            SentiaLearningComponentDb.showComponentDatabaseDialog(this) {
                rebuildWhatIsThisPane()
            }
        })
        actRow.addView(miniActionPill("🤖 Who/Where/What (Robot)", accent = true) {
            com.senvia.workspace.hardware.SenviaEmbeddedDisplaysAndCellRobot.showEmbeddedAndCellRobotDialog(this, tf)
        })
        val actScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actRow)
        }
        statusCard.addView(actScroll)
        whatIsThisCol.addView(statusCard)

        // 2. "How Do I Find Out?" Concrete Epistemic Logic Stream
        val howCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.ACCENT_GOLD, 14f, 1)
            setPadding(14, 10, 14, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 8 }
        }
        howCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 11.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🧭 HOW DO I FIND OUT? — ACTIVE INVESTIGATION STREAM"
            setPadding(0, 0, 0, 6)
        })
        for (step in report.howToFindOutSteps) {
            howCard.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.4f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(0, 3, 0, 3)
                text = step
            })
        }
        whatIsThisCol.addView(howCard)

        // 3. Measured Live Multi-Modal Evidence Card (Spectral + Visual)
        val v = report.liveVector
        val evCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.PRIMARY_CYAN, 14f, 1)
            setPadding(14, 10, 14, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 8 }
        }
        evCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 11.0f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "📊 MEASURED SPECTRAL & VISUAL RESOURCES (${v.domainMode})"
            setPadding(0, 0, 0, 4)
        })
        evCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 10.0f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = buildString {
                appendLine("• Acoustic: ${v.acousticSummary}")
                appendLine(
                    String.format(
                        java.util.Locale.US,
                        "• Visual (%s): RGB=(%.2f, %.2f, %.2f) • Luma %.0f%% • Sobel Edge %.0f%% • Contour %.0f%% • 8-Bin Anisotropy %.0f%%",
                        v.visualSourceLabel,
                        v.meanR01,
                        v.meanG01,
                        v.meanB01,
                        v.meanLuma01 * 100f,
                        v.edgeDensity01 * 100f,
                        v.foregroundContour01 * 100f,
                        v.orientAnisotropy01 * 100f,
                    )
                )
                append("• Context: ${v.simContextSummary}")
            }
        })
        if (AlpheuVisionBridge.hasDedicatedRealityVisual()) {
            evCard.addView(miniActionPill("✕ Clear Loaded Visual Frame") {
                AlpheuVisionBridge.clearLoadedRealityVisual()
                rebuildWhatIsThisPane()
            }.apply { setPadding(10, 6, 10, 6) })
        }
        whatIsThisCol.addView(evCard)

        // 3B. 4-Layer Visual Cortex & Tesseract OCR Deep Image Pipeline Card
        val visionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, Color.parseColor("#38BDF8"), 14f, 1)
            setPadding(14, 10, 14, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 8 }
        }
        visionCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 11.0f
            setTextColor(Color.parseColor("#38BDF8"))
            text = "👁 4-LAYER VISUAL CORTEX & TESSERACT OCR PIPELINE"
            setPadding(0, 0, 0, 5)
        })
        visionCard.addView(TextView(this).apply {
            typeface = tf
            textSize = 9.9f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = buildString {
                appendLine(String.format(java.util.Locale.US, "L1 V1 Gabor/Contrast: Michelson %.0f%% • Hi-Freq Texture %.0f%% • Sobel %.0f%%", v.michelsonContrast01 * 100f, v.highFreqTexture01 * 100f, v.edgeDensity01 * 100f))
                appendLine(String.format(java.util.Locale.US, "L2 V2 Geometry/Contour: DoG %.0f%% • Symmetry %.0f%% • Rectilinear %.0f%% • Motion %.2fm/s", v.foregroundContour01 * 100f, v.bilateralSymmetry01 * 100f, v.rectilinearRatio01 * 100f, v.opticalMotionMps))
                appendLine(String.format(java.util.Locale.US, "L3 V4 Color/Specular: Warmth %.0f%% • Specular Glint %.0f%% • RGB (%.2f, %.2f, %.2f)", v.chromaticWarmth01 * 100f, v.specularHighlight01 * 100f, v.meanR01, v.meanG01, v.meanB01))
                appendLine(String.format(java.util.Locale.US, "L4 IT Semantic/OCR: Text Likelihood %.0f%% • %s", v.textStrokeLikelihood01 * 100f, v.spatialLayoutSummary))
                append("Tesseract OCR (${v.ocrStatusLabel}): ${if (v.ocrDetectedText.isNotBlank()) v.ocrDetectedText else "(tap Run Tesseract OCR to extract printed text)"}")
            }
        })
        val visActRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 0)
        }
        visActRow.addView(miniActionPill("🔤 Run Tesseract OCR", accent = true) {
            Toast.makeText(this, "Running Tesseract OCR on active frame...", Toast.LENGTH_SHORT).show()
            AlpheuVisionBridge.runTesseractOcrOnActiveVisualAsync(this) { _, msg ->
                SenviaSafeUi.runOnUiIfAlive(this@SenviaWebUiActivity, "SenviaWebUiActivity#manualOcr") {
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    rebuildWhatIsThisPane()
                }
            }
        })
        visActRow.addView(miniActionPill("🌐 OCR Packs") {
            com.senvia.workspace.files.SenviaOcrEngine.showOcrLanguagePacksDialog(this)
        })
        visActRow.addView(miniActionPill("🧠 Deep Vision+OCR -> Sentia", accent = true) {
            val refreshed = SentiaLearningComponentDb.evaluateWhatIsThis(this, activeAnalysisDomain)
            val inquiry = SentiaLearningComponentDb.buildSentiaInquiryPrompt(refreshed)
            switchSentiaCoreMode(MODE_CHAT)
            promptInput.setText(inquiry)
            submitPrompt()
        })
        visionCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(visActRow)
        })
        whatIsThisCol.addView(visionCard)

        // 4. Top Candidate Hypotheses from Learning Component Database
        if (report.topMatches.isNotEmpty()) {
            val matchCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
                setPadding(14, 10, 14, 10)
            }
            matchCard.addView(TextView(this).apply {
                typeface = tf
                textSize = 11.0f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "🔬 CLOSEST COMPONENT DATABASE HYPOTHESES (${report.userLearnedCount} user-taught)"
                setPadding(0, 0, 0, 6)
            })
            for (m in report.topMatches) {
                matchCard.addView(TextView(this).apply {
                    typeface = tf
                    textSize = 10.2f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    setPadding(0, 3, 0, 3)
                    text = String.format(
                        java.util.Locale.US,
                        "%s %s — %.0f%% [%s]\n   %s",
                        if (m.component.userTaught) "★" else "◈",
                        m.component.name,
                        m.similarity01 * 100f,
                        m.component.category,
                        m.matchRationale,
                    )
                })
            }
            whatIsThisCol.addView(matchCard)
        }
        SenviaPreferences.applyGlobalTypography(whatIsThisCol, this, forceTraversal = true)
    }

    private fun pillButton(label: String, accent: Boolean = false, onClick: (View) -> Unit): Button =
        Button(this).apply {
            text = label
            typeface = SenviaPreferences.activeTypeface(this@SenviaWebUiActivity)
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(14, 9, 14, 9)
            background = SenviaUiChrome.roundedPanel(
                if (accent) SenviaUiChrome.BG_DEEP else SenviaUiChrome.CARD_TOP,
                if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                15f,
                1,
            )
            setTextColor(if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { v -> onClick(v) }
        }

    private fun pillButton(label: String, accent: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            typeface = SenviaPreferences.activeTypeface(this@SenviaWebUiActivity)
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(16, 10, 16, 10)
            background = SenviaUiChrome.roundedPanel(
                if (accent) SenviaUiChrome.BG_DEEP else SenviaUiChrome.CARD_TOP,
                if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                15f,
                1,
            )
            setTextColor(if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(4, 0, 4, 0) }
            setOnClickListener { onClick() }
        }

    companion object {
        private const val PREFS_WEBUI = "senvia_webui_prefs"
        private const val KEY_TEXT_SCALE = "webui_text_scale"
        private const val MIN_SCALE = 0.65f
        private const val MAX_SCALE = 2.20f
        private const val REQ_PICK_GGUF = 6201
        private const val REQ_STORAGE_PERM = 6202
        private const val REQ_PICK_INGEST_DOC = 6203
        private const val REQ_PICK_REALITY_IMAGE = 6204
        private const val REQ_MIC_PERM = 6205
        const val EXTRA_SOUND_PROMPT = "senvia.webui.sound_prompt"
        const val EXTRA_INITIAL_CORE_MODE = "senvia.webui.initial_core_mode"
        const val MODE_CHAT = "CHAT"
        const val MODE_MIND_LAB = "MIND_LAB"
        const val MODE_GLYPHSTREAM = "GLYPHSTREAM"
        const val MODE_TRACE = "TRACE"
        const val MODE_WHAT_IS_THIS = "WHAT_IS_THIS"
    }
}
