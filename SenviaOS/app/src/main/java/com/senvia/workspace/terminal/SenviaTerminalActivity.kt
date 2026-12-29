package com.senvia.workspace.terminal

import android.view.ViewGroup

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaPath
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.core.WorkspaceLocation
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.files.SenviaOcrEngine
import com.senvia.workspace.keypad.KeypadAlphabetEngine
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.ui.WorkspaceNavBar
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

class SenviaTerminalActivity : Activity() {

    private enum class SpaceLayout { DIR_TERM_SPLIT, DUAL_SPLIT, ALL_THREE, SSH_ONLY, LOG_ONLY }

    private val uiHandler = Handler(Looper.getMainLooper())
    private var currentSession: TerminalSession? = null
    private var spaceLayout = SpaceLayout.DIR_TERM_SPLIT
    private var logFilter = "ALL"
    private var showInlineKeypad = false

    private var termBrowseDir: File = File("/storage/emulated/0/Senvia")
    private var selectedTermEntry: File? = null
    private var lastObservedSessionCwd: String = ""
    private var autoSyncShellCwd: Boolean = true

    private var kpKey: Char = '\u0000'
    private var kpIdx: Int = 0
    private var kpLastMs: Long = 0L
    private val kpCommitRunnable = Runnable {
        if (kpKey != '\u0000') {
            val ch = KeypadAlphabetEngine.cycleCharForKey(kpKey, kpIdx, KeypadAlphabetEngine.CaseState.LOWER, false)
            kpKey = '\u0000'; kpIdx = 0
            insertAtCursor(ch.toString())
        }
    }

    private lateinit var dirPaneWrap: LinearLayout
    private lateinit var dirPathLabel: TextView
    private lateinit var dirProcessStripScroll: HorizontalScrollView
    private lateinit var dirProcessStripRow: LinearLayout
    private lateinit var dirEntriesListCol: LinearLayout

    private lateinit var logPaneWrap: LinearLayout
    private lateinit var logScrollView: ScrollView
    private lateinit var logTextView: TextView

    private lateinit var sshPaneWrap: LinearLayout
    private lateinit var sshHeaderTitle: TextView
    private lateinit var screenView: TextView
    private lateinit var scrollContainer: ScrollView
    private lateinit var hiddenImeBridge: EditText
    private lateinit var suggestionRow: LinearLayout
    private lateinit var inlineKeypadContainer: LinearLayout
    private lateinit var zoomBadge: TextView

    private var suppressWatcher = false
    private var historyCursor = -1
    private var fontSizeSp = 12.5f
    private var pinchActive = false

    private val logListener = SenviaActivityLog.Listener {
        SenviaSafeUi.runOnUiIfAlive(this@SenviaTerminalActivity, "SenviaTerminalActivity#logListener") {
            refreshActivityLogPane()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SenviaUiChrome.applyImmersiveSystemBars(this)
        SenviaActivityLog.start(this)
        SenviaLocalShellServer.ensureStarted(this)

        val prefs = getSharedPreferences(PREFS_TERM, Context.MODE_PRIVATE)
        fontSizeSp = prefs.getFloat(KEY_FONT_SP, 12.5f * SenviaPreferences.fontScale(this)).coerceIn(MIN_FONT_SP, MAX_FONT_SP)

        val ws = SenviaWorkspaceRoot.get(this)
        ws.ensureUserSpaceInitialized()
        termBrowseDir = ws.paths.sharedRoot

        val requestedDomain = when (intent?.getStringExtra(EXTRA_DOMAIN)) {
            "LINUX_WORKSPACE" -> TerminalDomain.LINUX_WORKSPACE
            "ROOT_SU" -> TerminalDomain.ROOT_SU
            else -> TerminalDomain.ANDROID_USER
        }
        val requestedPath: SenviaPath? = intent?.getStringExtra(EXTRA_LOCATION)?.let { rawLoc ->
            val loc = WorkspaceLocation.fromWireName(rawLoc) ?: return@let null
            val rel = intent?.getStringExtra(EXTRA_REL_PATH)?.trim('/') ?: ""
            runCatching { if (rel.isEmpty()) SenviaPath.root(loc) else SenviaPath.create(loc, rel) }.getOrNull()
        }
        val requestedInitialDir = intent?.getStringExtra(EXTRA_INITIAL_DIR)?.trim()?.takeIf { it.isNotEmpty() }
        val requestedSelectFile = intent?.getStringExtra(EXTRA_SELECT_FILE)?.trim()?.takeIf { it.isNotEmpty() }

        if (requestedInitialDir != null) {
            val fDir = File(requestedInitialDir)
            if (fDir.isDirectory) termBrowseDir = fDir
        } else if (requestedPath != null) {
            runCatching { ws.paths.resolve(requestedPath).androidFile }.getOrNull()?.let { resolvedDir ->
                if (resolvedDir.isDirectory) termBrowseDir = resolvedDir
            }
        }
        if (requestedSelectFile != null) {
            val selF = File(requestedSelectFile)
            if (selF.exists()) {
                selectedTermEntry = selF
                selF.parentFile?.takeIf { it.isDirectory }?.let { termBrowseDir = it }
            }
        }

        val tf = SenviaPreferences.activeTypeface(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(16, 28, 16, 12)
        }
        root.addView(WorkspaceNavBar.create(this, activeTab = "terminal"))

        val sessionFlow = SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 6, 0, 8)
        }
        sessionFlow.addView(pillButton("DIR + TERM", accent = true) { setSpaceMode(SpaceLayout.DIR_TERM_SPLIT) })
        sessionFlow.addView(pillButton("DUAL SPLIT") { setSpaceMode(SpaceLayout.DUAL_SPLIT) })
        sessionFlow.addView(pillButton("3-PANE") { setSpaceMode(SpaceLayout.ALL_THREE) })
        zoomBadge = TextView(this).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD); setPadding(8, 4, 8, 4)
            text = "${fontSizeSp.roundToInt()}sp"
        }
        sessionFlow.addView(zoomBadge)
        val termToolboxBtn = pillButton("⚙ Options ▾", accent = true) {}
        termToolboxBtn.setOnClickListener { anchorView ->
            SenviaTwoLayerToolboxPopup.show(
                context = this,
                anchor = anchorView,
                title = "TERMINAL // OPTIONS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Focused Panes",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "TERM ONLY" },
                                activeProvider = { spaceLayout == SpaceLayout.SSH_ONLY },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { setSpaceMode(SpaceLayout.SSH_ONLY) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "LOG ONLY" },
                                activeProvider = { spaceLayout == SpaceLayout.LOG_ONLY },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) { setSpaceMode(SpaceLayout.LOG_ONLY) },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Spawn Shell Sessions",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Local Android Shell" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { spawn(TerminalDomain.ANDROID_USER, null, termBrowseDir.absolutePath) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Root su Shell" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) { spawn(TerminalDomain.ROOT_SU, null, termBrowseDir.absolutePath) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Linux PRoot Shell" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { spawn(TerminalDomain.LINUX_WORKSPACE, null, termBrowseDir.absolutePath) },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Font & Keypad Input",
                        accentArgb = SenviaUiChrome.BORDER_TEAL,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (showInlineKeypad) "Hide 12-KEY ABC Pad" else "Show 12-KEY ABC Pad" },
                                activeProvider = { showInlineKeypad },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                showInlineKeypad = !showInlineKeypad
                                inlineKeypadContainer.visibility = if (showInlineKeypad) View.VISIBLE else View.GONE
                                if (showInlineKeypad) {
                                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                    imm?.hideSoftInputFromWindow(hiddenImeBridge.windowToken, 0)
                                } else {
                                    focusShellKeyboard()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "A+ Increase Terminal Font (${fontSizeSp.roundToInt()}sp)" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { applyFontZoom(fontSizeSp + 1.5f) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "A- Decrease Terminal Font" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { applyFontZoom(fontSizeSp - 1.5f) },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Spatial ASCII, Objects & Quadrivium",
                        accentArgb = 0xFF34D399.toInt(),
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧊 2D/3D/4D Monochrome ASCII Console" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) {
                                val vp = com.senvia.workspace.audio.SentiaAsciiSpatialViewportView(this).apply {
                                    layoutParams = LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        (210 * resources.displayMetrics.density).roundToInt(),
                                    )
                                }
                                android.app.AlertDialog.Builder(this)
                                    .setTitle("SENVIA_ASCII_EXPRESSION_V1 (Monochrome)")
                                    .setView(vp)
                                    .setNeutralButton("Next 3D/4D Shape") { _, _ ->
                                        val objs = listOf("cube", "tesseract", "teacup", "torus", "sphere", "wave")
                                        val nextIdx = (objs.indexOf(vp.scene.objectKind) + 1) % objs.size
                                        vp.scene = vp.scene.copy(objectKind = objs[nextIdx])
                                    }
                                    .setPositiveButton("Close", null)
                                    .show()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🌿 Quadrivium Growth Lab (0·1·φ·π)" },
                                accentArgb = 0xFF34D399.toInt(),
                                closeOnSelect = true,
                            ) {
                                com.senvia.workspace.grove.SenviaQuadriviumService.showQuadriviumGrowthLabDialog(this)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🍵 Inspect Objects (Is the Tea Hot?)" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                com.senvia.workspace.grove.SenviaWorldObjectRegistry.showObjectInspectorDialog(this)
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "🖥 System, PTY/SSH & Sentia",
                        accentArgb = 0xFF38BDF8.toInt(),
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "📊 ps -a (Processes & RAM)" },
                                accentArgb = 0xFF38BDF8.toInt(),
                                closeOnSelect = true,
                            ) { executeTerminalProcess("ps -a") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🛡 netstat (Sockets & Guard)" },
                                accentArgb = 0xFF34D399.toInt(),
                                closeOnSelect = true,
                            ) { executeTerminalProcess("netstat") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⌨ pty uname -a && id" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { executeTerminalProcess("pty uname -a && id") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🔐 ssh bookmarks" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { executeTerminalProcess("ssh bookmarks") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⬡ tiles list" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { executeTerminalProcess("tiles list") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🏠 home-ctl status" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { executeTerminalProcess("home-ctl status") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🚀 apps (List Apps & Studios)" },
                                accentArgb = 0xFF34D399.toInt(),
                                closeOnSelect = true,
                            ) { executeTerminalProcess("apps") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🗄 netdb (SQL Flows & WHOIS)" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { executeTerminalProcess("netdb poll") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "📸 screen-poll shot" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { executeTerminalProcess("screen-poll shot") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⏸ sim-pause toggle" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { executeTerminalProcess("sim-pause toggle") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧘 peace (Inner Peace Report)" },
                                accentArgb = 0xFF34D399.toInt(),
                                closeOnSelect = true,
                            ) { executeTerminalProcess("peace") },
                        ),
                    ),
                ),
            )
        }
        sessionFlow.addView(termToolboxBtn)
        root.addView(sessionFlow)

        // SPACE 1A // INTERACTIVE DIRECTORY BROWSER & COMMON FILE PROCESSES
        dirPaneWrap = buildTerminalDirectoryBrowserPane(tf, ws)
        root.addView(dirPaneWrap)

        // SPACE 1B // SYSTEMWIDE ACTIVITY LOG
        logPaneWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF2061317.toInt(), SenviaUiChrome.ACCENT_GOLD, 18f, 1)
            setPadding(12, 8, 12, 8)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.75f).apply { bottomMargin = 8 }
        }
        val logHeaderScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val logHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        logHeader.addView(TextView(this).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD); setPadding(4, 0, 10, 0)
            text = "SPACE 1 // SYSTEMWIDE ACTIVITY LOG"
        })
        for ((fKey, fLbl) in listOf("ALL" to "All", "STAGE" to "Stage/Net", "SSH" to "SSH", "AI_GUARD" to "AI/Guard", "LOGCAT" to "Logcat")) {
            logHeader.addView(miniChip(fLbl, tf) { logFilter = fKey; refreshActivityLogPane() })
        }
        logHeader.addView(miniChip("Logcat ON/OFF", tf) {
            SenviaActivityLog.includeLogcatStream = !SenviaActivityLog.includeLogcatStream
            refreshActivityLogPane()
        })
        logHeader.addView(miniChip("Clear", tf) { SenviaActivityLog.clear(); refreshActivityLogPane() })
        logHeaderScroll.addView(logHeader)
        logPaneWrap.addView(logHeaderScroll)

        logScrollView = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 4 }
        }
        logTextView = TextView(this).apply {
            typeface = tf; textSize = (fontSizeSp - 1.5f).coerceAtLeast(8.5f); setLineSpacing(0f, 1.12f)
            setTextColor(0xFFB8E6EA.toInt()); setPadding(6, 4, 6, 8)
        }
        logScrollView.addView(logTextView)
        logPaneWrap.addView(logScrollView)
        root.addView(logPaneWrap)

        // SPACE 2 // ACTIVE LOCAL TERMINAL
        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { pinchActive = true; return true }
                override fun onScale(detector: ScaleGestureDetector): Boolean { applyFontZoom(fontSizeSp * detector.scaleFactor); return true }
                override fun onScaleEnd(detector: ScaleGestureDetector) { pinchActive = false }
            },
        )

        sshPaneWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF4040D10.toInt(), SenviaUiChrome.PRIMARY_CYAN, 20f, 2)
            setPadding(12, 8, 12, 8)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.15f)
        }
        sshHeaderTitle = TextView(this).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.PRIMARY_CYAN); setPadding(4, 0, 4, 4)
            text = "SPACE 2 // ACTIVE LOCAL TERMINAL (127.0.0.1:${SenviaLocalShellServer.activePort} • Zero-Crypto)"
        }
        sshPaneWrap.addView(sshHeaderTitle)

        val terminalFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        hiddenImeBridge = EditText(this).apply {
            background = null; setTextColor(Color.TRANSPARENT); isCursorVisible = false
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = FrameLayout.LayoutParams(2, 2, Gravity.BOTTOM or Gravity.START)

            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!suppressWatcher) refreshScreenAndSuggestions()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })

            setOnEditorActionListener { _, actionId, event ->
                val enterPressed = actionId == EditorInfo.IME_ACTION_SEND ||
                    actionId == EditorInfo.IME_ACTION_DONE ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (enterPressed) { commitCurrentLine(); true } else false
            }

            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_ENTER -> { commitCurrentLine(); true }
                        KeyEvent.KEYCODE_TAB -> { applyTopAutocomplete(); true }
                        KeyEvent.KEYCODE_DPAD_UP -> { navigateHistory(-1); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { navigateHistory(+1); true }
                        else -> false
                    }
                } else false
            }
        }
        terminalFrame.addView(hiddenImeBridge)

        scrollContainer = object : ScrollView(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                scaleDetector.onTouchEvent(ev)
                if (ev.pointerCount > 1) return true
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isFillViewport = true
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            setOnClickListener { if (!pinchActive && !showInlineKeypad) focusShellKeyboard() }
        }

        screenView = TextView(this).apply {
            typeface = tf; textSize = fontSizeSp; setLineSpacing(0f, 1.15f)
            setTextColor(SenviaUiChrome.TEXT_ICE); setPadding(8, 6, 8, 16)
            setOnClickListener { if (!pinchActive && !showInlineKeypad) focusShellKeyboard() }
        }
        scrollContainer.addView(screenView)
        terminalFrame.addView(scrollContainer)
        sshPaneWrap.addView(terminalFrame)
        root.addView(sshPaneWrap)

        val suggestionScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(0, 6, 0, 4) }
        suggestionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        suggestionScroll.addView(suggestionRow)
        root.addView(suggestionScroll)

        inlineKeypadContainer = buildInlineKeypadDrawer(tf).apply { visibility = View.GONE }
        root.addView(inlineKeypadContainer)

        val extraScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val extraRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val extraKeys = listOf(
            "TAB ↹" to { applyTopAutocomplete() },
            "HIST ▲" to { navigateHistory(-1) },
            "HIST ▼" to { navigateHistory(+1) },
            "CTRL-C" to { setComposingLine(""); currentSession?.sendInterrupt() ?: Unit },
            "SLASH /" to { insertAtCursor("/") },
            "DASH -" to { insertAtCursor("-") },
            "Test curl" to { setComposingLine("curl --version && wget --version"); commitCurrentLine() },
            "CLEAR" to { setComposingLine("clear"); commitCurrentLine() },
            "ENTER ↵" to { commitCurrentLine() },
        )
        for ((lbl, fn) in extraKeys) {
            extraRow.addView(pillButton(lbl) { fn(); if (!showInlineKeypad) focusShellKeyboard() })
        }
        extraScroll.addView(extraRow)
        root.addView(extraScroll)

        setContentView(root)
        setSpaceMode(spaceLayout)

        val existing = ws.terminals.sessions().lastOrNull()
        if (existing != null && requestedPath == null && requestedInitialDir == null && existing.state == TerminalSession.State.RUNNING) {
            currentSession = existing
            sshHeaderTitle.text = "SPACE 2 // ACTIVE TERMINAL (${existing.title})"
            val liveDir = File(existing.currentCwd)
            if (requestedSelectFile == null && liveDir.isDirectory) {
                termBrowseDir = liveDir
            }
            lastObservedSessionCwd = existing.currentCwd
            refreshScreenAndSuggestions()
        } else {
            spawn(requestedDomain, requestedPath, requestedInitialDir ?: termBrowseDir.absolutePath)
        }

        val prefill = intent?.getStringExtra(EXTRA_PREFILL_CMD).orEmpty()
        if (prefill.isNotBlank()) {
            setComposingLine(prefill)
        }

        refreshDirectoryBrowserPane()
        refreshActivityLogPane()
        root.post { if (!showInlineKeypad) focusShellKeyboard() }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        val ws = SenviaWorkspaceRoot.get(this)
        val requestedInitialDir = intent.getStringExtra(EXTRA_INITIAL_DIR)?.trim()?.takeIf { it.isNotEmpty() }
        val requestedSelectFile = intent.getStringExtra(EXTRA_SELECT_FILE)?.trim()?.takeIf { it.isNotEmpty() }
        val requestedPath: SenviaPath? = intent.getStringExtra(EXTRA_LOCATION)?.let { rawLoc ->
            val loc = WorkspaceLocation.fromWireName(rawLoc) ?: return@let null
            val rel = intent.getStringExtra(EXTRA_REL_PATH)?.trim('/') ?: ""
            runCatching { if (rel.isEmpty()) SenviaPath.root(loc) else SenviaPath.create(loc, rel) }.getOrNull()
        }
        val targetDir = when {
            requestedInitialDir != null && File(requestedInitialDir).isDirectory -> File(requestedInitialDir)
            requestedPath != null -> runCatching { ws.paths.resolve(requestedPath).androidFile }.getOrNull()?.takeIf { it.isDirectory }
            else -> null
        }
        if (targetDir != null) {
            browseTerminalDir(targetDir, cdInShell = true)
        }
        if (requestedSelectFile != null) {
            val selF = File(requestedSelectFile)
            if (selF.exists()) {
                selectedTermEntry = selF
                selF.parentFile?.takeIf { it.isDirectory }?.let { termBrowseDir = it }
                refreshDirectoryBrowserPane()
            }
        }
        val prefill = intent.getStringExtra(EXTRA_PREFILL_CMD).orEmpty()
        if (prefill.isNotBlank()) {
            setComposingLine(prefill)
        }
    }

    override fun onResume() {
        super.onResume()
        com.senvia.workspace.audio.SentiaMindSharedBus.userState.setForegroundModule("TERMINAL")
        runCatching { SenviaWorkspaceRoot.get(this).webUiServer.ensureStarted() }
        SenviaActivityLog.addListener(logListener)
        refreshDirectoryBrowserPane()
        refreshActivityLogPane()
    }

    override fun onPause() {
        SenviaActivityLog.removeListener(logListener)
        super.onPause()
    }

    private fun buildTerminalDirectoryBrowserPane(tf: Typeface, ws: SenviaWorkspaceRoot): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF207181D.toInt(), SenviaUiChrome.PRIMARY_CYAN, 18f, 1)
            setPadding(12, 8, 12, 8)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.92f).apply { bottomMargin = 8 }
        }

        val topScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD); setPadding(2, 0, 8, 0)
            text = "DIR & FILE PROCESSES"
        })
        topRow.addView(termDirChip(".. Up", accent = true, tf = tf) {
            termBrowseDir.parentFile?.let { browseTerminalDir(it, cdInShell = autoSyncShellCwd) }
        })
        topRow.addView(termDirChip("Sync CWD", accent = false, tf = tf) {
            val cwdFile = currentSession?.currentCwd?.let { File(it) }
            if (cwdFile != null && cwdFile.isDirectory) {
                termBrowseDir = cwdFile
                selectedTermEntry = null
                refreshDirectoryBrowserPane()
            } else {
                executeTerminalProcess("cd '${escapeSingleQuotes(termBrowseDir.absolutePath)}' && pwd")
            }
        })
        topRow.addView(termDirChip("cd & ls -la", accent = false, tf = tf) {
            executeTerminalProcess("cd '${escapeSingleQuotes(termBrowseDir.absolutePath)}' && ls -la")
        })
        val sdRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: File("/storage/emulated/0")
        val quickRoots = listOf(
            "Senvia" to ws.paths.sharedRoot,
            "Home" to ws.paths[WorkspaceLocation.HOME].androidFile,
            "Projects" to ws.paths[WorkspaceLocation.PROJECTS].androidFile,
            "Grove" to ws.paths[WorkspaceLocation.GROVE].androidFile,
            "Runtime" to this.filesDir,
            "/sdcard" to sdRoot,
            "/system/bin" to File("/system/bin"),
        )
        for ((lbl, rootDir) in quickRoots) {
            topRow.addView(termDirChip(lbl, accent = false, tf = tf) {
                browseTerminalDir(rootDir, cdInShell = autoSyncShellCwd)
            })
        }
        topRow.addView(termDirChip("+ mkdir", accent = false, tf = tf) { promptTermMkdirDialog() })
        topRow.addView(termDirChip("+ Script", accent = true, tf = tf) { promptTermNewScriptDialog() })
        topRow.addView(termDirChip("⚙ Tools API", accent = true, tf = tf) {
            executeTerminalProcess("curl -s http://127.0.0.1:8088/api/tools/schema")
        })
        topRow.addView(termDirChip("📡 Sim Telemetry", accent = false, tf = tf) {
            executeTerminalProcess("curl -s http://127.0.0.1:8088/api/tools/telemetry")
        })
        topRow.addView(termDirChip("↻", accent = false, tf = tf) { refreshDirectoryBrowserPane() })
        topScroll.addView(topRow)
        wrap.addView(topScroll)

        dirPathLabel = TextView(this).apply {
            typeface = tf
            textSize = 10f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(4, 4, 4, 3)
        }
        wrap.addView(dirPathLabel)

        dirProcessStripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 2, 0, 4)
        }
        dirProcessStripRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dirProcessStripScroll.addView(dirProcessStripRow)
        wrap.addView(dirProcessStripScroll)

        val entriesScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        dirEntriesListCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        entriesScroll.addView(dirEntriesListCol)
        wrap.addView(entriesScroll)

        return wrap
    }

    private fun browseTerminalDir(target: File, cdInShell: Boolean) {
        termBrowseDir = target
        selectedTermEntry = null
        refreshDirectoryBrowserPane()
        if (cdInShell && target.isDirectory) {
            currentSession?.submitCommand("cd '${escapeSingleQuotes(target.absolutePath)}'")
        }
    }

    private fun refreshDirectoryBrowserPane() {
        if (!::dirPaneWrap.isInitialized) return
        val tf = SenviaPreferences.activeTypeface(this)
        val entries = runCatching { termBrowseDir.listFiles()?.toList() }.getOrNull().orEmpty()
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))

        val sel = selectedTermEntry
        val selSuffix = if (sel != null) "  •  SELECTED: ${sel.name}" else "  •  Tap any file for common processes"
        dirPathLabel.text = "CWD: ${termBrowseDir.absolutePath} (${entries.size} items)$selSuffix"

        // Rebuild Common File / Directory Process Links Bar
        dirProcessStripRow.removeAllViews()
        val activeTarget = selectedTermEntry ?: termBrowseDir
        val qPath = escapeSingleQuotes(activeTarget.absolutePath)

        if (activeTarget.isDirectory) {
            val dirProcs = listOf(
                "ls -la" to { executeTerminalProcess("ls -la '$qPath'") },
                "du -sh (Size)" to { executeTerminalProcess("du -sh '$qPath'") },
                "find (2-lvl)" to { executeTerminalProcess("find '$qPath' -maxdepth 2") },
                "grep -rn" to { promptGrepInTarget(activeTarget) },
                "tar.gz Dir" to {
                    val outTar = escapeSingleQuotes("${activeTarget.absolutePath}.tar.gz")
                    executeTerminalProcess("tar -czf '$outTar' -C '${escapeSingleQuotes(activeTarget.parent ?: "/")}' '${escapeSingleQuotes(activeTarget.name)}' && ls -lh '$outTar'")
                },
                "ps -A (Procs)" to { executeTerminalProcess("ps -A | head -n 35") },
                "netstat / ss" to { executeTerminalProcess("cat /proc/net/tcp | head -n 20") },
                "Open in Files" to {
                    startActivity(
                        Intent(this, SenviaFilesActivity::class.java)
                            .putExtra(SenviaFilesActivity.EXTRA_BROWSE_ABS_PATH, activeTarget.absolutePath)
                    )
                },
            )
            for ((lbl, fn) in dirProcs) {
                dirProcessStripRow.addView(termDirChip(lbl, accent = (lbl == "Open in Files"), tf = tf) { fn() })
            }
        } else {
            val lowName = activeTarget.name.lowercase(Locale.US)
            dirProcessStripRow.addView(termDirChip("Edit in Files ✎", accent = true, tf = tf) {
                startActivity(
                    Intent(this, SenviaFilesActivity::class.java)
                        .putExtra(SenviaFilesActivity.EXTRA_EDIT_FILE_PATH, activeTarget.absolutePath)
                )
            })
            if (SenviaOcrEngine.isOcrSupportedFile(activeTarget)) {
                val ocrLang = SenviaLocaleManager.preferredOcrTesseractCode(this)
                dirProcessStripRow.addView(termDirChip("OCR ($ocrLang)", accent = true, tf = tf) {
                    val tessBin = SenviaOcrEngine.locateTesseractBinary(this)?.absolutePath ?: "tesseract"
                    val tessDir = (SenviaOcrEngine.locateTessdataDirForLang(this, ocrLang) ?: SenviaOcrEngine.locateTessdataDirWithEng(this))?.absolutePath
                    val tdFlag = if (tessDir != null) " --tessdata-dir '${escapeSingleQuotes(tessDir)}'" else ""
                    executeTerminalProcess("'$tessBin' '$qPath' stdout$tdFlag -l $ocrLang --psm 3")
                })
            }
            dirProcessStripRow.addView(termDirChip("cat", accent = false, tf = tf) {
                executeTerminalProcess("cat '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("nl (Lines)", accent = false, tf = tf) {
                executeTerminalProcess("nl -ba '$qPath' || cat -n '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("head -40", accent = false, tf = tf) {
                executeTerminalProcess("head -n 40 '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("tail -25", accent = false, tf = tf) {
                executeTerminalProcess("tail -n 25 '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("tail -f (Live)", accent = false, tf = tf) {
                executeTerminalProcess("tail -f '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("grep", accent = false, tf = tf) {
                promptGrepInTarget(activeTarget)
            })
            dirProcessStripRow.addView(termDirChip("wc / stat", accent = false, tf = tf) {
                executeTerminalProcess("wc -lwc '$qPath' && ls -lh '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("sha256", accent = false, tf = tf) {
                executeTerminalProcess("sha256sum '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("chmod +x", accent = false, tf = tf) {
                executeTerminalProcess("chmod 755 '$qPath' && ls -l '$qPath'")
            })
            dirProcessStripRow.addView(termDirChip("Run sh", accent = lowName.endsWith(".sh"), tf = tf) {
                executeTerminalProcess("sh '$qPath'")
            })
            if (lowName.endsWith(".py")) {
                dirProcessStripRow.addView(termDirChip("Run py", accent = true, tf = tf) {
                    executeTerminalProcess("python3 '$qPath'")
                })
            }
            if (lowName.endsWith(".js") || lowName.endsWith(".mjs")) {
                dirProcessStripRow.addView(termDirChip("Run js", accent = true, tf = tf) {
                    executeTerminalProcess("senvia-js '$qPath'")
                })
            }
            if (lowName.endsWith(".lua")) {
                dirProcessStripRow.addView(termDirChip("Run lua", accent = true, tf = tf) {
                    executeTerminalProcess("senvia-lua '$qPath'")
                })
            }
            if (lowName.endsWith(".c")) {
                dirProcessStripRow.addView(termDirChip("Compile & Run C", accent = true, tf = tf) {
                    executeTerminalProcess("senvia-cc '$qPath'")
                })
            }
            if (lowName.endsWith(".zip") || lowName.endsWith(".tar.gz") || lowName.endsWith(".tgz") || lowName.endsWith(".tar")) {
                dirProcessStripRow.addView(termDirChip("Extract", accent = true, tf = tf) {
                    val parentEsc = escapeSingleQuotes(activeTarget.parent ?: termBrowseDir.absolutePath)
                    val extractCmd = when {
                        lowName.endsWith(".zip") -> "unzip -o '$qPath' -d '$parentEsc'"
                        lowName.endsWith(".tar") -> "tar -xf '$qPath' -C '$parentEsc'"
                        else -> "tar -xzf '$qPath' -C '$parentEsc'"
                    }
                    executeTerminalProcess(extractCmd)
                })
            }
            dirProcessStripRow.addView(termDirChip("ps / lsof", accent = false, tf = tf) {
                val stem = escapeSingleQuotes(activeTarget.nameWithoutExtension.take(24))
                executeTerminalProcess("ps -A | grep -i '$stem' || echo 'No active process matching $stem'")
            })
            dirProcessStripRow.addView(termDirChip("Insert Path", accent = false, tf = tf) {
                insertAtCursor("'$qPath' ")
            })
        }

        // Populate Directory & File Rows
        dirEntriesListCol.removeAllViews()
        if (entries.isEmpty()) {
            dirEntriesListCol.addView(
                TextView(this).apply {
                    typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.MUTED_SLATE); setPadding(8, 10, 8, 10)
                    text = if (termBrowseDir.canRead()) {
                        "(Empty folder — tap '+ Script' or '+ mkdir' above, or run commands below)"
                    } else {
                        "(Protected path — tap '+ Root' above or 'ls -la' to query via shell)"
                    }
                }
            )
            return
        }

        for (entry in entries) {
            val isDir = entry.isDirectory
            val isSel = selectedTermEntry?.absolutePath == entry.absolutePath
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    fillColor = if (isSel) 0xFF14353C.toInt() else 0xFF0A1B20.toInt(),
                    strokeColor = when {
                        isSel -> SenviaUiChrome.ACCENT_GOLD
                        isDir -> SenviaUiChrome.PRIMARY_CYAN
                        else -> SenviaUiChrome.BORDER_TEAL
                    },
                    radiusPx = 12f,
                    strokeWidthPx = 1,
                )
                setPadding(10, 6, 8, 6)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = 4 }
            }

            val sizeTag = if (isDir) "[DIR]" else "[${shortBytes(entry.length())}]"
            row.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 11.5f
                    setTextColor(if (isDir) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.TEXT_ICE)
                    text = "$sizeTag ${entry.name}${if (isDir) "/" else ""}"
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        if (isDir) {
                            browseTerminalDir(entry, cdInShell = autoSyncShellCwd)
                        } else {
                            selectedTermEntry = entry
                            refreshDirectoryBrowserPane()
                        }
                    }
                }
            )

            val entryEsc = escapeSingleQuotes(entry.absolutePath)
            if (isDir) {
                row.addView(termDirChip("cd", accent = false, tf = tf) {
                    browseTerminalDir(entry, cdInShell = true)
                })
                row.addView(termDirChip("ls", accent = false, tf = tf) {
                    executeTerminalProcess("ls -la '$entryEsc'")
                })
            } else {
                row.addView(termDirChip("cat", accent = false, tf = tf) {
                    selectedTermEntry = entry
                    refreshDirectoryBrowserPane()
                    executeTerminalProcess("cat '$entryEsc'")
                })
                val low = entry.name.lowercase(Locale.US)
                if (low.endsWith(".sh") || low.endsWith(".py") || low.endsWith(".js") || low.endsWith(".mjs") || low.endsWith(".lua") || low.endsWith(".c")) {
                    row.addView(termDirChip("Run", accent = true, tf = tf) {
                        selectedTermEntry = entry
                        refreshDirectoryBrowserPane()
                        val runner = when {
                            low.endsWith(".py") -> "python3"
                            low.endsWith(".js") || low.endsWith(".mjs") -> "senvia-js"
                            low.endsWith(".lua") -> "senvia-lua"
                            low.endsWith(".c") -> "senvia-cc"
                            else -> "sh"
                        }
                        executeTerminalProcess("$runner '$entryEsc'")
                    })
                } else {
                    row.addView(termDirChip("tail", accent = false, tf = tf) {
                        selectedTermEntry = entry
                        refreshDirectoryBrowserPane()
                        executeTerminalProcess("tail -n 25 '$entryEsc'")
                    })
                }
                row.addView(termDirChip("Procs", accent = isSel, tf = tf) {
                    selectedTermEntry = entry
                    refreshDirectoryBrowserPane()
                    showAllFileProcessesDialog(entry)
                })
                row.addView(termDirChip("Edit", accent = false, tf = tf) {
                    startActivity(
                        Intent(this, SenviaFilesActivity::class.java)
                            .putExtra(SenviaFilesActivity.EXTRA_EDIT_FILE_PATH, entry.absolutePath)
                    )
                })
            }
            dirEntriesListCol.addView(row)
        }
    }

    private fun showAllFileProcessesDialog(file: File) {
        val q = escapeSingleQuotes(file.absolutePath)
        val options = arrayOf(
            "cat (Print entire file)",
            "nl -ba (Print with line numbers)",
            "head -n 40 (First 40 lines)",
            "tail -n 30 (Last 30 lines)",
            "tail -f (Follow live updates)",
            "grep -n (Search pattern in file)",
            "wc -lwc & stat (Line/word/byte stats)",
            "sha256sum (Verify integrity digest)",
            "chmod +x (Make executable)",
            "sh (Execute as shell script)",
            "python3 (Execute as Python 3 script)",
            "senvia-js (Execute as JavaScript — QuickJS / Node)",
            "senvia-lua (Execute as Lua 5.4 script)",
            "senvia-cc (Compile & Run C11 source)",
            "Edit in Files (Line-Numbered Text Editor)",
            "Insert Quoted Path into Command Line",
        )
        AlertDialog.Builder(this)
            .setTitle("Processes // ${file.name}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> executeTerminalProcess("cat '$q'")
                    1 -> executeTerminalProcess("nl -ba '$q' || cat -n '$q'")
                    2 -> executeTerminalProcess("head -n 40 '$q'")
                    3 -> executeTerminalProcess("tail -n 30 '$q'")
                    4 -> executeTerminalProcess("tail -f '$q'")
                    5 -> promptGrepInTarget(file)
                    6 -> executeTerminalProcess("wc -lwc '$q' && ls -lh '$q'")
                    7 -> executeTerminalProcess("sha256sum '$q'")
                    8 -> executeTerminalProcess("chmod 755 '$q' && ls -l '$q'")
                    9 -> executeTerminalProcess("sh '$q'")
                    10 -> executeTerminalProcess("python3 '$q'")
                    11 -> executeTerminalProcess("senvia-js '$q'")
                    12 -> executeTerminalProcess("senvia-lua '$q'")
                    13 -> executeTerminalProcess("senvia-cc '$q'")
                    14 -> startActivity(
                        Intent(this, SenviaFilesActivity::class.java)
                            .putExtra(SenviaFilesActivity.EXTRA_EDIT_FILE_PATH, file.absolutePath)
                    )
                    15 -> insertAtCursor("'$q' ")
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun promptGrepInTarget(target: File) {
        val input = EditText(this).apply {
            typeface = SenviaPreferences.activeTypeface(this@SenviaTerminalActivity)
            hint = "Pattern to grep..."
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(26, 20, 26, 20)
        }
        AlertDialog.Builder(this)
            .setTitle("grep in ${target.name}")
            .setView(input)
            .setPositiveButton("Run grep") { _, _ ->
                val pat = input.text?.toString()?.trim().orEmpty()
                if (pat.isNotEmpty()) {
                    val pEsc = escapeSingleQuotes(pat)
                    val tEsc = escapeSingleQuotes(target.absolutePath)
                    val flag = if (target.isDirectory) "-rn" else "-n"
                    executeTerminalProcess("grep $flag '$pEsc' '$tEsc'")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptTermMkdirDialog() {
        val input = EditText(this).apply {
            typeface = SenviaPreferences.activeTypeface(this@SenviaTerminalActivity)
            hint = "Directory name"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(26, 20, 26, 20)
        }
        AlertDialog.Builder(this)
            .setTitle("mkdir in ${termBrowseDir.name.ifEmpty { "/" }}")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val nm = input.text?.toString()?.trim()?.replace('/', '_').orEmpty()
                if (nm.isNotEmpty()) {
                    val d = File(termBrowseDir, nm)
                    if (!d.mkdirs()) {
                        executeTerminalProcess("mkdir -p '${escapeSingleQuotes(d.absolutePath)}'")
                    }
                    uiHandler.postDelayed({ refreshDirectoryBrowserPane() }, 220L)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptTermNewScriptDialog() {
        val input = EditText(this).apply {
            typeface = SenviaPreferences.activeTypeface(this@SenviaTerminalActivity)
            hint = "Filename (e.g. inspect.sh, probe.py, calc.js, rule.lua, dsp.c)"
            setText("inspect.sh")
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(26, 20, 26, 20)
        }
        AlertDialog.Builder(this)
            .setTitle("New File / Script in ${termBrowseDir.name.ifEmpty { "/" }}")
            .setView(input)
            .setPositiveButton("Create & Edit") { _, _ ->
                val nm = input.text?.toString()?.trim()?.replace('/', '_').orEmpty()
                if (nm.isNotEmpty()) {
                    val f = File(termBrowseDir, nm)
                    runCatching {
                        if (!f.exists()) {
                            val body = when {
                                nm.endsWith(".sh") -> "#!/system/bin/sh\necho \"Running $nm\"\n"
                                nm.endsWith(".py") -> "#!/usr/bin/env python3\nprint('Running $nm')\n"
                                nm.endsWith(".js") || nm.endsWith(".mjs") -> "console.log('Running $nm');\n"
                                nm.endsWith(".lua") -> "print('Running $nm')\n"
                                nm.endsWith(".c") -> "#include <stdio.h>\nint main(void) { printf(\"Running $nm\\n\"); return 0; }\n"
                                else -> ""
                            }
                            f.writeText(body)
                            if (nm.endsWith(".sh")) f.setExecutable(true)
                        }
                    }
                    selectedTermEntry = f
                    refreshDirectoryBrowserPane()
                    startActivity(
                        Intent(this, SenviaFilesActivity::class.java)
                            .putExtra(SenviaFilesActivity.EXTRA_EDIT_FILE_PATH, f.absolutePath)
                    )
                }
            }
            .setNeutralButton("Touch Only") { _, _ ->
                val nm = input.text?.toString()?.trim()?.replace('/', '_').orEmpty()
                if (nm.isNotEmpty()) {
                    val f = File(termBrowseDir, nm)
                    if (!runCatching { f.createNewFile() }.getOrDefault(false)) {
                        executeTerminalProcess("touch '${escapeSingleQuotes(f.absolutePath)}'")
                    }
                    uiHandler.postDelayed({ refreshDirectoryBrowserPane() }, 220L)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun executeTerminalProcess(cmd: String) {
        if (spaceLayout == SpaceLayout.LOG_ONLY) {
            setSpaceMode(SpaceLayout.DIR_TERM_SPLIT)
        }
        setComposingLine("")
        historyCursor = -1
        currentSession?.submitCommand(cmd) ?: Toast.makeText(this, "No active shell session", Toast.LENGTH_SHORT).show()
        refreshScreenAndSuggestions()
    }

    private fun setSpaceMode(mode: SpaceLayout) {
        spaceLayout = mode
        when (mode) {
            SpaceLayout.DIR_TERM_SPLIT -> {
                dirPaneWrap.visibility = View.VISIBLE
                logPaneWrap.visibility = View.GONE
                sshPaneWrap.visibility = View.VISIBLE
                (dirPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 0.92f
                (sshPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 1.08f
            }
            SpaceLayout.DUAL_SPLIT -> {
                dirPaneWrap.visibility = View.GONE
                logPaneWrap.visibility = View.VISIBLE
                sshPaneWrap.visibility = View.VISIBLE
                (logPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 0.85f
                (sshPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 1.15f
            }
            SpaceLayout.ALL_THREE -> {
                dirPaneWrap.visibility = View.VISIBLE
                logPaneWrap.visibility = View.VISIBLE
                sshPaneWrap.visibility = View.VISIBLE
                (dirPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 0.78f
                (logPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 0.52f
                (sshPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 0.95f
            }
            SpaceLayout.SSH_ONLY -> {
                dirPaneWrap.visibility = View.GONE
                logPaneWrap.visibility = View.GONE
                sshPaneWrap.visibility = View.VISIBLE
                (sshPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 2.0f
            }
            SpaceLayout.LOG_ONLY -> {
                dirPaneWrap.visibility = View.GONE
                logPaneWrap.visibility = View.VISIBLE
                sshPaneWrap.visibility = View.GONE
                (logPaneWrap.layoutParams as LinearLayout.LayoutParams).weight = 2.0f
            }
        }
        dirPaneWrap.requestLayout()
        logPaneWrap.requestLayout()
        sshPaneWrap.requestLayout()
    }

    private fun buildInlineKeypadDrawer(tf: Typeface): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF07161A.toInt(), SenviaUiChrome.BORDER_TEAL, 16f, 1)
            setPadding(8, 6, 8, 6)
            for (rowCaps in KeypadAlphabetEngine.KEYPAD_GRID) {
                val r = LinearLayout(this@SenviaTerminalActivity).apply { orientation = LinearLayout.HORIZONTAL }
                for (cap in rowCaps) {
                    r.addView(Button(this@SenviaTerminalActivity).apply {
                        text = "${cap.primary} ${cap.sub}"; typeface = tf; textSize = 10f; isAllCaps = false
                        minHeight = 0; minimumHeight = 0; setPadding(6, 8, 6, 8)
                        background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(2, 2, 2, 2) }
                        setOnClickListener {
                            uiHandler.removeCallbacks(kpCommitRunnable)
                            when (cap.key) {
                                '#' -> { kpCommitRunnable.run(); commitCurrentLine() }
                                '*' -> {
                                    kpCommitRunnable.run()
                                    val cur = hiddenImeBridge.text?.toString().orEmpty()
                                    if (cur.isNotEmpty()) setComposingLine(cur.dropLast(1))
                                }
                                else -> {
                                    val now = SystemClock.uptimeMillis()
                                    if (kpKey == cap.key && (now - kpLastMs) <= 780L) kpIdx++
                                    else { kpCommitRunnable.run(); kpKey = cap.key; kpIdx = 0 }
                                    kpLastMs = now
                                    uiHandler.postDelayed(kpCommitRunnable, 780L)
                                }
                            }
                        }
                    })
                }
                addView(r)
            }
        }

    private fun refreshActivityLogPane() {
        logTextView.text = SenviaActivityLog.renderFiltered(logFilter)
        logScrollView.post { logScrollView.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun applyFontZoom(targetSp: Float) {
        val clamped = targetSp.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
        if (kotlin.math.abs(clamped - fontSizeSp) < 0.05f) return
        fontSizeSp = clamped
        screenView.textSize = fontSizeSp
        logTextView.textSize = (fontSizeSp - 1.5f).coerceAtLeast(8.5f)
        zoomBadge.text = "${fontSizeSp.roundToInt()}sp"
        getSharedPreferences(PREFS_TERM, Context.MODE_PRIVATE).edit().putFloat(KEY_FONT_SP, fontSizeSp).apply()
    }

    private fun termDirChip(label: String, accent: Boolean, tf: Typeface, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; typeface = tf; textSize = 9.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0; setPadding(12, 6, 12, 6)
            background = SenviaUiChrome.roundedPanel(
                fillColor = if (accent) 0xFF17363D.toInt() else 0xFF0E252B.toInt(),
                strokeColor = if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                radiusPx = 11f,
                strokeWidthPx = 1,
            )
            setTextColor(if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { onClick() }
        }

    private fun miniChip(label: String, tf: Typeface, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; typeface = tf; textSize = 9.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0; setPadding(12, 6, 12, 6)
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { onClick() }
        }

    private fun pillButton(label: String, accent: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; typeface = SenviaPreferences.activeTypeface(this@SenviaTerminalActivity); textSize = 10.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0; setPadding(16, 10, 16, 10)
            background = SenviaUiChrome.roundedPanel(
                fillColor = if (accent) 0xFF173136.toInt() else SenviaUiChrome.CARD_TOP,
                strokeColor = if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                radiusPx = 15f, strokeWidthPx = 1,
            )
            setTextColor(if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { onClick() }
        }

    private fun focusShellKeyboard() {
        hiddenImeBridge.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(hiddenImeBridge, InputMethodManager.SHOW_IMPLICIT)
        refreshScreenAndSuggestions()
    }

    private fun setComposingLine(text: String) {
        suppressWatcher = true; hiddenImeBridge.setText(text); hiddenImeBridge.setSelection(text.length); suppressWatcher = false
        refreshScreenAndSuggestions()
    }

    private fun insertAtCursor(fragment: String) {
        val cur = hiddenImeBridge.text?.toString().orEmpty()
        val pos = hiddenImeBridge.selectionStart.coerceIn(0, cur.length)
        val updated = cur.substring(0, pos) + fragment + cur.substring(pos)
        suppressWatcher = true; hiddenImeBridge.setText(updated); hiddenImeBridge.setSelection(pos + fragment.length); suppressWatcher = false
        refreshScreenAndSuggestions()
    }

    private fun commitCurrentLine() {
        val cmd = hiddenImeBridge.text?.toString().orEmpty()
        suppressWatcher = true; hiddenImeBridge.setText(""); suppressWatcher = false
        historyCursor = -1
        currentSession?.submitCommand(cmd)
        refreshScreenAndSuggestions()
    }

    private fun applyTopAutocomplete() {
        val s = currentSession ?: return
        val cur = hiddenImeBridge.text?.toString().orEmpty()
        val comp = TerminalAutocomplete.suggest(cur, s.currentCwd)
        val best = comp.candidates.firstOrNull() ?: return
        setComposingLine(comp.applyCandidate(cur, best))
    }

    private fun navigateHistory(delta: Int) {
        val hist = currentSession?.history ?: return
        if (hist.isEmpty()) return
        historyCursor = if (historyCursor < 0) (if (delta < 0) hist.lastIndex else 0) else (historyCursor + delta).coerceIn(0, hist.lastIndex)
        setComposingLine(hist[historyCursor])
    }

    private fun spawn(domain: TerminalDomain, targetPath: SenviaPath?, overrideDir: String? = null) {
        val s = SenviaWorkspaceRoot.get(this).terminals.openSession(domain, targetPath, overrideDir) {
            SenviaSafeUi.runOnUiIfAlive(this@SenviaTerminalActivity, "SenviaTerminalActivity#sessionOutput") {
                val liveSession = currentSession
                if (liveSession != null && liveSession.currentCwd != lastObservedSessionCwd) {
                    lastObservedSessionCwd = liveSession.currentCwd
                    val nextDir = File(liveSession.currentCwd)
                    if (nextDir.isDirectory && nextDir.absolutePath != termBrowseDir.absolutePath) {
                        termBrowseDir = nextDir
                        selectedTermEntry = null
                        refreshDirectoryBrowserPane()
                    }
                }
                refreshScreenAndSuggestions()
            }
        }
        currentSession = s
        lastObservedSessionCwd = s.currentCwd
        sshHeaderTitle.text = "SPACE 2 // ACTIVE TERMINAL (${s.title})"
        refreshScreenAndSuggestions()
    }

    private fun refreshScreenAndSuggestions() {
        val s = currentSession ?: return
        val liveBuf = hiddenImeBridge.text?.toString().orEmpty()
        val curPos = hiddenImeBridge.selectionStart.coerceIn(0, liveBuf.length)
        screenView.text = s.screen.renderWithInlineCursor(liveBuf, curPos, true)

        val comp = TerminalAutocomplete.suggest(liveBuf, s.currentCwd)
        suggestionRow.removeAllViews()
        for (cand in comp.candidates) {
            suggestionRow.addView(Button(this).apply {
                text = cand; typeface = SenviaPreferences.activeTypeface(this@SenviaTerminalActivity); textSize = 10.5f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0; setPadding(16, 7, 16, 7)
                background = SenviaUiChrome.roundedPanel(0xFF0A1D22.toInt(), SenviaUiChrome.PRIMARY_CYAN, 13f, 1)
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(3, 0, 3, 0) }
                setOnClickListener {
                    setComposingLine(comp.applyCandidate(liveBuf, cand))
                    if (!showInlineKeypad) focusShellKeyboard()
                }
            })
        }
        scrollContainer.post { scrollContainer.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun shortBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fK", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1fM", bytes / (1024.0 * 1024.0))
    }

    private fun escapeSingleQuotes(raw: String): String = raw.replace("'", "'\\''")

    companion object {
        const val EXTRA_DOMAIN = "senvia.term.domain"
        const val EXTRA_LOCATION = "senvia.term.location"
        const val EXTRA_REL_PATH = "senvia.term.rel_path"
        const val EXTRA_PREFILL_CMD = "senvia.term.prefill_cmd"
        const val EXTRA_INITIAL_DIR = "senvia.term.initial_dir"
        const val EXTRA_SELECT_FILE = "senvia.term.select_file"
        private const val PREFS_TERM = "senvia_terminal_prefs"
        private const val KEY_FONT_SP = "terminal_font_sp"
        private const val MIN_FONT_SP = 8.5f
        private const val MAX_FONT_SP = 28.0f
    }
}
