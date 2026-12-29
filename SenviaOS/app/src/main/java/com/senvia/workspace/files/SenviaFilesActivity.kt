package com.senvia.workspace.files

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.audio.EngineEarActiveBus
import com.senvia.workspace.audio.SenviaAudioActivity
import com.senvia.workspace.audio.SenviaAudioPlayer
import com.senvia.workspace.audio.SenviaEmbeddedVideoScreenView
import com.senvia.workspace.audio.SenviaMediaDeckView
import com.senvia.workspace.audio.SenviaVideoPlayerUi
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaPath
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.core.WorkspaceCapability
import com.senvia.workspace.core.WorkspaceLocation
import com.senvia.workspace.core.can
import com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay
import com.senvia.workspace.crypto.Ark64ChannelMode
import com.senvia.workspace.crypto.Ark64ResolutionTier
import com.senvia.workspace.crypto.Ark64UniversalFilePickerDialog
import com.senvia.workspace.crypto.SenviaArk64CryptoStudioOverlay
import com.senvia.workspace.firewall.SenviaAppIntegrityHardener
import com.senvia.workspace.crypto.SenviaArk64HighResOpticalEngine
import com.senvia.workspace.crypto.SenviaArk64UniversalFileCodec
import com.senvia.workspace.grove.GroveObjectType
import com.senvia.workspace.terminal.SenviaTerminalActivity
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.concurrent.Executors
import com.senvia.workspace.ui.WorkspaceNavBar
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class SenviaFilesActivity : Activity() {

    private enum class FilesPaneMode { SPLIT, BROWSER_ONLY, EDITOR_ONLY, MEDIA_PLAYER }
    private enum class SortOrder { NAME, RECENT, SIZE }

    private var currentPath: SenviaPath = SenviaPath.root(WorkspaceLocation.HOME)
    private var browseDir: File = File("/storage/emulated/0/Senvia")
    private var paneMode: FilesPaneMode = FilesPaneMode.SPLIT
    private var sortOrder: SortOrder = SortOrder.NAME
    private var filterQuery: String = ""
    private var skipNextResumeRender: Boolean = false
    private var lastRenderedSignature: String = ""
    private val bgInitWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-files-init").apply { isDaemon = true }
    }

    private var editingFile: File? = null
    private var editingFileCharset: Charset = StandardCharsets.UTF_8
    private var editorTextCache: String = ""
    private var editorSavedSnapshot: String = ""
    private var editorDirty: Boolean = false
    private var editorWordWrap: Boolean = false
    private var editorFontSp: Float = 13f
    private var lastSearchNeedle: String = ""
    private var suppressEditorDirtyEvent: Boolean = false

    private var activeEditorView: LineNumberedEditText? = null
    private var activeEditorTitleLabel: TextView? = null
    private var activeEditorStatusFooter: TextView? = null

    private val mediaUiHandler = Handler(Looper.getMainLooper())
    private var mediaDeckView: SenviaMediaDeckView? = null
    private var pendingMediaFolder: File? = null
    private var pendingMediaFolderLabel: String = ""
    private val mediaHudTicker: Runnable = object : Runnable {
        override fun run() {
            if (paneMode == FilesPaneMode.MEDIA_PLAYER) {
                updateMediaPlayerHud(SenviaAudioPlayer.state)
                mediaUiHandler.postDelayed(this, if (SenviaAudioPlayer.state.playing) 240L else 550L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SenviaUiChrome.applyImmersiveSystemBars(this)
        val prefs = getSharedPreferences(PREFS_FILES, Context.MODE_PRIVATE)
        editorFontSp = prefs.getFloat(KEY_EDITOR_FONT_SP, 13f * SenviaPreferences.fontScale(this)).coerceIn(9.5f, 24f)
        editorWordWrap = prefs.getBoolean(KEY_EDITOR_WRAP, false)

        val ws = SenviaWorkspaceRoot.get(this)
        ws.ensureUserSpaceInitialized()
        applyIncomingIntent(this.intent, wsInitial = true)
        skipNextResumeRender = true
        renderUi()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            this.setIntent(intent)
            applyIncomingIntent(intent, wsInitial = false)
            renderUi()
        }
    }

    private fun computeRenderSignature(): String {
        val dirMtime = runCatching { browseDir.lastModified() }.getOrDefault(0L)
        val editPath = editingFile?.absolutePath.orEmpty()
        val lang = SenviaLocaleManager.configuredLanguageSetting(this)
        val theme = SenviaPreferences.themePreset(this).id
        val font = SenviaPreferences.fontPreset(this).name
        val scale = (SenviaPreferences.fontScale(this) * 100f).roundToInt()
        return "${browseDir.absolutePath}|$dirMtime|$editPath|${paneMode.name}|${sortOrder.name}|$lang|$theme|$font|$scale"
    }

    override fun onResume() {
        super.onResume()
        com.senvia.workspace.audio.SentiaMindSharedBus.userState.setForegroundModule("FILES")
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = (paneMode == FilesPaneMode.MEDIA_PLAYER)
        val ws = SenviaWorkspaceRoot.get(this)
        bgInitWorker.execute {
            runCatching { ws.ensureUserSpaceInitialized() }
        }
        if (skipNextResumeRender) {
            skipNextResumeRender = false
            return
        }
        if (lastRenderedSignature.isNotEmpty() && computeRenderSignature() == lastRenderedSignature) {
            return
        }
        renderUi()
    }

    override fun onPause() {
        mediaUiHandler.removeCallbacks(mediaHudTicker)
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = false
        super.onPause()
    }

    override fun onDestroy() {
        mediaUiHandler.removeCallbacksAndMessages(null)
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = false
        super.onDestroy()
    }

    private fun applyIncomingIntent(srcIntent: Intent?, wsInitial: Boolean) {
        val ws = SenviaWorkspaceRoot.get(this)
        if (srcIntent?.getBooleanExtra(EXTRA_OPEN_MEDIA_PLAYER, false) == true) {
            startActivity(
                Intent(this, SenviaAudioActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra("senvia.ear_focus", EngineEarActiveBus.MOD_PLAYER)
            )
            return
        }
        val editPathRaw = srcIntent?.getStringExtra(EXTRA_EDIT_FILE_PATH)?.trim().orEmpty()
        val browsePathRaw = srcIntent?.getStringExtra(EXTRA_BROWSE_ABS_PATH)?.trim().orEmpty()
        val rawLoc = srcIntent?.getStringExtra(EXTRA_LOCATION)

        if (editPathRaw.isNotEmpty()) {
            val f = File(editPathRaw)
            if (f.parentFile?.isDirectory == true) {
                browseDir = f.parentFile ?: ws.paths.sharedRoot
                syncSenviaPathFromDir(browseDir)
            }
            stageFileBuffer(f, switchModeIfHidden = true)
            return
        }

        if (browsePathRaw.isNotEmpty()) {
            val bd = File(browsePathRaw)
            if (bd.isDirectory) {
                browseDir = bd
                syncSenviaPathFromDir(bd)
                return
            } else if (bd.isFile) {
                browseDir = bd.parentFile ?: ws.paths.sharedRoot
                syncSenviaPathFromDir(browseDir)
                stageFileBuffer(bd, switchModeIfHidden = true)
                return
            }
        }

        if (rawLoc != null) {
            val loc = WorkspaceLocation.fromWireName(rawLoc) ?: WorkspaceLocation.PROJECTS
            val rel = srcIntent.getStringExtra(EXTRA_REL_PATH)?.trim('/') ?: ""
            currentPath = runCatching {
                if (rel.isEmpty()) SenviaPath.root(loc) else SenviaPath.create(loc, rel)
            }.getOrElse { SenviaPath.root(WorkspaceLocation.PROJECTS) }
            browseDir = runCatching { ws.paths.resolve(currentPath).androidFile }.getOrElse { ws.paths.sharedRoot }
            return
        }

        if (wsInitial) {
            val preferred = ws.paths.sharedRoot
            browseDir = if (preferred.isDirectory && preferred.canRead()) preferred else this.filesDir
            currentPath = SenviaPath.root(WorkspaceLocation.HOME)
            val starter = File(ws.paths[WorkspaceLocation.HOME].androidFile, "Senvia_Workspace_Guide.md")
            if (editingFile == null && starter.isFile) {
                stageFileBuffer(starter, switchModeIfHidden = false)
            }
        }
    }

    private fun syncSenviaPathFromDir(dir: File) {
        val ws = SenviaWorkspaceRoot.get(this)
        val mapped = runCatching { ws.paths.fromAndroidFile(dir) }.getOrNull()
        if (mapped != null) {
            currentPath = mapped
        }
    }

    private fun renderUi(preserveLiveEditorText: Boolean = true) {
        if (!SenviaSafeUi.isActivityAlive(this)) return
        lastRenderedSignature = computeRenderSignature()
        if (preserveLiveEditorText) {
            activeEditorView?.let { ev ->
                editorTextCache = ev.text?.toString() ?: editorTextCache
            }
        }

        val ws = SenviaWorkspaceRoot.get(this)
        val tf = SenviaPreferences.activeTypeface(this)
        val mappedSenvia = runCatching { ws.paths.fromAndroidFile(browseDir) }.getOrNull()
        if (mappedSenvia != null) currentPath = mappedSenvia
        val resolvedSenvia = mappedSenvia?.let { runCatching { ws.paths.resolve(it) }.getOrNull() }

        val isPlayerMode = (paneMode == FilesPaneMode.MEDIA_PLAYER)
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(if (isPlayerMode) 0 else 16, 26, if (isPlayerMode) 0 else 16, 14)
        }
        val navView = WorkspaceNavBar.create(this, activeTab = "files")
        if (isPlayerMode) navView.setPadding(16, 0, 16, 0)
        rootLayout.addView(navView)

        // 1. Storage & Workspace Roots Strip
        val locStripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 8, 0, 4)
        }
        val locRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val senviaShared = ws.paths.sharedRoot
        locRow.addView(
            filesActionChip(
                label = "Senvia",
                selected = browseDir.absolutePath == senviaShared.absolutePath,
                accentGold = true,
                tf = tf,
            ) {
                navigateToDirectory(senviaShared)
            }
        )
        for (wp in ws.paths.visibleRoots()) {
            val isSel = browseDir.absolutePath == wp.androidFile.absolutePath
            locRow.addView(
                filesActionChip(
                    label = wp.location.dirName,
                    selected = isSel,
                    accentGold = false,
                    tf = tf,
                ) {
                    currentPath = SenviaPath.root(wp.location)
                    navigateToDirectory(wp.androidFile)
                }
            )
        }

        val sdRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: File("/storage/emulated/0")
        val dlRoot = File(sdRoot, "Download")
        val extraRoots = listOf(
            "SDCard" to sdRoot,
            "Downloads" to dlRoot,
            "Runtime" to this.filesDir,
            "/data/local" to File("/data/local/senvia"),
            "Root /" to File("/"),
        )
        for ((lbl, dirTarget) in extraRoots) {
            val isSel = browseDir.absolutePath == dirTarget.absolutePath
            locRow.addView(
                filesActionChip(lbl, selected = isSel, accentGold = false, tf = tf) {
                    navigateToDirectory(dirTarget)
                }
            )
        }
        locStripScroll.addView(locRow)
        rootLayout.addView(locStripScroll)

        // 2. Clean Primary Mode Bar + Single-Place 2-Layer Tools Menu
        val modeRow = SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 4, 0, 6)
        }
        modeRow.addView(filesActionChip("SPLIT VIEW", paneMode == FilesPaneMode.SPLIT, true, tf) {
            paneMode = FilesPaneMode.SPLIT; renderUi()
        })
        modeRow.addView(filesActionChip("BROWSER ONLY", paneMode == FilesPaneMode.BROWSER_ONLY, false, tf) {
            paneMode = FilesPaneMode.BROWSER_ONLY; renderUi()
        })
        modeRow.addView(filesActionChip("EDITOR ONLY", paneMode == FilesPaneMode.EDITOR_ONLY, false, tf) {
            paneMode = FilesPaneMode.EDITOR_ONLY; renderUi()
        })
        modeRow.addView(filesActionChip("OCR Scan", false, true, tf) { showOcrHubDialog() })
        modeRow.addView(filesActionChip("🧠 Treemap", false, true, tf) {
            SenviaDiskIoAndTreemapStudioOverlay.open(this, initialTab = "RAM_MIND", initialDir = browseDir)
        })
        val ocrCode = SenviaLocaleManager.preferredOcrTesseractCode(this)
        val filesToolboxBtn = filesActionChip("🧰 Tools ▾", true, true, tf) {}
        filesToolboxBtn.setOnClickListener { anchorView ->
            SenviaTwoLayerToolboxPopup.show(
                context = this,
                anchor = anchorView,
                title = "FILES // TOOLS & WORKFLOWS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Create & File Ops",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ New File" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { promptCreateNewFileDialog() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Folder" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                                closeOnSelect = true,
                            ) { promptCreateFolderDialog() },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Studios & Crypto",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "📐 3D .OBJ CAD Studio" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                val initObj = editingFile?.takeIf { it.name.endsWith(".obj", ignoreCase = true) }
                                SenviaWavefrontObjCadStudioOverlay.open(this, initObj)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧠 Mind & RAM Treemap (WinDirStat)" },
                                accentArgb = 0xFF2DD4BF.toInt(),
                                closeOnSelect = true,
                            ) {
                                SenviaDiskIoAndTreemapStudioOverlay.open(this, initialTab = "RAM_MIND", initialDir = browseDir)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🗂 Filespace Cushion Treemap" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) {
                                SenviaDiskIoAndTreemapStudioOverlay.open(this, initialTab = "FILES", initialDir = browseDir)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "💿 Disk Read/Write I/O (iostat)" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                SenviaDiskIoAndTreemapStudioOverlay.open(this, initialTab = "DISK_IO", initialDir = browseDir)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🛡 ARK-64 Sticker / Scan" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                val initAnyFile = editingFile?.takeIf { it.isFile }
                                SenviaArk64CryptoStudioOverlay.open(this, initAnyFile)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🎵 Open Audio Media Player" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) {
                                startActivity(
                                    Intent(this, SenviaAudioActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                                        .putExtra("senvia.ear_focus", EngineEarActiveBus.MOD_PLAYER)
                                )
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "OCR, Shell & Paths",
                        accentArgb = SenviaUiChrome.BORDER_TEAL,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "OCR Language Pack ($ocrCode)" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { SenviaOcrEngine.showOcrLanguagePacksDialog(this) { renderUi() } },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Open Android PTY Here" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { openTerminalAt(browseDir, domain = "ANDROID_USER", selectFile = null, prefillCmd = null) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Open Linux Shell Here" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { openTerminalAt(browseDir, domain = "LINUX_WORKSPACE", selectFile = null, prefillCmd = null) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Native Files APK" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                                closeOnSelect = true,
                            ) { launchNativeAndroidFilesApp() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Copy Current Path" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) {
                                val clipVal = resolvedSenvia?.linuxPath ?: browseDir.absolutePath
                                copyTextToClipboard("senvia-path", clipVal)
                            },
                        ),
                    ),
                ),
            )
        }
        modeRow.addView(filesToolboxBtn)
        rootLayout.addView(modeRow)

        // 3. Unconditionally construct BOTH panes on every control-flow path (definite initialization!)
        val isLandscape = this.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val splitContainer = LinearLayout(this).apply {
            orientation = if (isLandscape && paneMode == FilesPaneMode.SPLIT) {
                LinearLayout.HORIZONTAL
            } else {
                LinearLayout.VERTICAL
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val browserCard: LinearLayout = buildFileBrowserCard(tf, resolvedSenvia?.linuxPath)
        browserCard.visibility = if (paneMode == FilesPaneMode.EDITOR_ONLY || paneMode == FilesPaneMode.MEDIA_PLAYER) View.GONE else View.VISIBLE
        browserCard.layoutParams = if (isLandscape && paneMode == FilesPaneMode.SPLIT) {
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.95f).apply { rightMargin = 8 }
        } else {
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                if (paneMode == FilesPaneMode.SPLIT) 0.95f else 1f,
            ).apply { bottomMargin = if (paneMode == FilesPaneMode.SPLIT) 8 else 0 }
        }
        splitContainer.addView(browserCard)

        val editorCard: LinearLayout = buildLineNumberedEditorCard(tf)
        editorCard.visibility = if (paneMode == FilesPaneMode.BROWSER_ONLY || paneMode == FilesPaneMode.MEDIA_PLAYER) View.GONE else View.VISIBLE
        editorCard.layoutParams = if (isLandscape && paneMode == FilesPaneMode.SPLIT) {
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.05f)
        } else {
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                if (paneMode == FilesPaneMode.SPLIT) 1.05f else 1f,
            )
        }
        splitContainer.addView(editorCard)

        val mediaPlayerCard: LinearLayout = buildMediaPlayerCard(tf)
        mediaPlayerCard.visibility = if (paneMode == FilesPaneMode.MEDIA_PLAYER) View.VISIBLE else View.GONE
        SenviaVideoPlayerUi.primaryPlayerViewportAttached = (paneMode == FilesPaneMode.MEDIA_PLAYER)
        mediaPlayerCard.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT,
        )
        splitContainer.addView(mediaPlayerCard)

        rootLayout.addView(splitContainer)
        setContentView(rootLayout)
        refreshEditorHeaderAndStats()
        mediaUiHandler.removeCallbacks(mediaHudTicker)
        if (paneMode == FilesPaneMode.MEDIA_PLAYER) {
            mediaUiHandler.post(mediaHudTicker)
        }
    }

    private fun buildFileBrowserCard(tf: Typeface, linuxPathHint: String?): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF2071519.toInt(), SenviaUiChrome.BORDER_TEAL, 18f, 1)
            setPadding(12, 10, 12, 10)
        }

        val crumbScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val crumbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val parentDir = browseDir.parentFile
        if (parentDir != null) {
            crumbRow.addView(filesActionChip(".. Up", false, true, tf) { navigateToDirectory(parentDir) })
        }
        crumbRow.addView(filesActionChip("/", browseDir.absolutePath == "/", false, tf) {
            navigateToDirectory(File("/"))
        })
        val parts = browseDir.absolutePath.trim('/').split('/').filter { it.isNotEmpty() }
        var accum = ""
        for ((idx, seg) in parts.withIndex()) {
            accum += "/$seg"
            val segTarget = File(accum)
            val isLeaf = idx == parts.lastIndex
            crumbRow.addView(filesActionChip(seg, isLeaf, false, tf) {
                navigateToDirectory(segTarget)
            })
        }
        crumbScroll.addView(crumbRow)
        card.addView(crumbScroll)

        val filterBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 6, 0, 6)
        }
        val filterInput = EditText(this).apply {
            typeface = tf
            textSize = 11.5f
            hint = "Filter folder entries..."
            setText(filterQuery)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            isSingleLine = true
            background = SenviaUiChrome.roundedPanel(0xFF040D11.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
            setPadding(14, 7, 14, 7)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 6 }
        }
        filterBar.addView(filterInput)
        filterBar.addView(filesActionChip("Find", filterQuery.isNotEmpty(), false, tf) {
            filterQuery = filterInput.text?.toString()?.trim().orEmpty()
            renderUi()
        })
        if (filterQuery.isNotEmpty()) {
            filterBar.addView(filesActionChip("Clear", false, false, tf) {
                filterQuery = ""
                renderUi()
            })
        }
        val sortLabel = when (sortOrder) {
            SortOrder.NAME -> "Sort: A-Z"
            SortOrder.RECENT -> "Sort: Newest"
            SortOrder.SIZE -> "Sort: Size"
        }
        filterBar.addView(filesActionChip(sortLabel, false, false, tf) {
            sortOrder = when (sortOrder) {
                SortOrder.NAME -> SortOrder.RECENT
                SortOrder.RECENT -> SortOrder.SIZE
                SortOrder.SIZE -> SortOrder.NAME
            }
            renderUi()
        })
        filterBar.addView(filesActionChip("↻", false, false, tf) { renderUi() })
        card.addView(filterBar)

        val rawChildren = runCatching { browseDir.listFiles()?.toList() }.getOrNull().orEmpty()
        val filtered = if (filterQuery.isBlank()) {
            rawChildren
        } else {
            rawChildren.filter { it.name.contains(filterQuery, ignoreCase = true) }
        }
        val sortedEntries = when (sortOrder) {
            SortOrder.NAME -> filtered.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }))
            SortOrder.RECENT -> filtered.sortedWith(compareBy<File> { !it.isDirectory }.thenByDescending { it.lastModified() })
            SortOrder.SIZE -> filtered.sortedWith(compareBy<File> { !it.isDirectory }.thenByDescending { if (it.isFile) it.length() else 0L })
        }

        val dirCount = sortedEntries.count { it.isDirectory }
        val fileCount = sortedEntries.size - dirCount
        val rwBadge = if (browseDir.canWrite()) "RW" else "RO"
        val linuxSuffix = if (!linuxPathHint.isNullOrBlank()) "  •  LINUX: $linuxPathHint" else ""

        card.addView(
            TextView(this).apply {
                typeface = tf
                textSize = 10.5f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(4, 0, 4, 6)
                text = "PATH: ${browseDir.absolutePath} [$rwBadge]  •  $dirCount dirs, $fileCount files$linuxSuffix"
            }
        )

        val listScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        if (!browseDir.canRead()) {
            listCol.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 12f
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setPadding(12, 16, 12, 16)
                    text = "Directory requires elevated shell access to list directly: ${browseDir.absolutePath}\nTap below to inspect via Root Shell."
                }
            )
            listCol.addView(filesActionChip("Open Root Shell at ${browseDir.name.ifEmpty { "/" }}", false, true, tf) {
                openTerminalAt(browseDir, domain = "ROOT_SU", selectFile = null, prefillCmd = "ls -la '${shellEscapeSingle(browseDir.absolutePath)}'")
            })
        } else if (sortedEntries.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF0A1D22.toInt(), SenviaUiChrome.BORDER_TEAL, 14f, 1)
                setPadding(14, 14, 14, 14)
            }
            emptyBox.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 12f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = if (filterQuery.isNotEmpty()) {
                        "No entries matching '$filterQuery' in ${browseDir.name.ifEmpty { "/" }}."
                    } else {
                        "Directory is currently empty (${browseDir.absolutePath}). Quick-create an item right here:"
                    }
                }
            )
            val seedRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 8, 0, 0)
            }
            seedRow.addView(filesActionChip("+ Note (.md)", false, true, tf) {
                createAndOpenQuickFile("notes.md", "# ${browseDir.name} Notes\n\n")
            })
            seedRow.addView(filesActionChip("+ Script (.sh)", false, false, tf) {
                createAndOpenQuickFile("task.sh", "#!/system/bin/sh\necho \"Running in $(pwd)\"\n")
            })
            seedRow.addView(filesActionChip("+ Subfolder", false, false, tf) {
                promptCreateFolderDialog()
            })
            emptyBox.addView(seedRow)
            listCol.addView(emptyBox)
        } else {
            val detectedArkGroups = Ark64UniversalFilePickerDialog.scanGroupedImagesInDirectory(browseDir)
            if (detectedArkGroups.isNotEmpty()) {
                for (grp in detectedArkGroups) {
                    val grpRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = SenviaUiChrome.roundedPanel(0xFF14353C.toInt(), SenviaUiChrome.ACCENT_GOLD, 14f, 2)
                        setPadding(12, 9, 10, 9)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = 6 }
                    }
                    grpRow.addView(
                        TextView(this).apply {
                            typeface = tf
                            textSize = 11.5f
                            setTextColor(SenviaUiChrome.ACCENT_GOLD)
                            text = "[ARK GROUP ${grp.orderedFiles.size}/${grp.expectedFrames}] ${grp.displayBaseName}\n${grp.kindLabel} • ${formatFileBytes(grp.totalBytes)}"
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            setOnClickListener { decodeArk64GroupDirect(grp) }
                        }
                    )
                    grpRow.addView(filesActionChip("Decode Group", true, true, tf) {
                        decodeArk64GroupDirect(grp)
                    })
                    listCol.addView(grpRow)
                }
            }

            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            for (item in sortedEntries) {
                val isDir = item.isDirectory
                val isMedia = !isDir && isMediaFile(item)
                val isImage = !isDir && isImageFile(item)
                val isArkImg = !isDir && isArkImageFile(item)
                val isOcr = !isDir && SenviaOcrEngine.isOcrSupportedFile(item)
                val isBeingEdited = !isDir && editingFile?.absolutePath == item.absolutePath
                val rowStroke = when {
                    isBeingEdited -> SenviaUiChrome.ACCENT_GOLD
                    isDir -> SenviaUiChrome.PRIMARY_CYAN
                    else -> SenviaUiChrome.BORDER_TEAL
                }
                val rowFill = if (isBeingEdited) 0xFF14353C.toInt() else SenviaUiChrome.CARD_TOP
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SenviaUiChrome.roundedPanel(rowFill, rowStroke, 14f, 1)
                    setPadding(12, 9, 10, 9)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = 6 }
                }

                val metaLine = if (isDir) {
                    val subCount = runCatching { item.list()?.size }.getOrNull()
                    val countTxt = if (subCount != null) "$subCount items" else "protected"
                    "$countTxt  •  ${fmt.format(Date(item.lastModified()))}"
                } else {
                    "${formatFileBytes(item.length())}  •  ${fmt.format(Date(item.lastModified()))}"
                }

                val badge = classifyEntryBadge(item)
                row.addView(
                    TextView(this).apply {
                        typeface = tf
                        textSize = 12f
                        setTextColor(if (isDir) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.TEXT_ICE)
                        text = "$badge ${item.name}${if (isDir) "/" else ""}\n$metaLine"
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        setOnClickListener {
                            when {
                                isDir -> navigateToDirectory(item)
                                isMedia -> openMediaInPlayer(item)
                                isArkImg -> openArk64DecodeDialog(item)
                                isImage -> openImageFileDialog(item)
                                isOcr -> executeTesseractOcrOnFile(item)
                                else -> loadFileIntoEditor(item, switchModeIfHidden = true)
                            }
                        }
                    }
                )

                if (isDir) {
                    row.addView(filesActionChip("Open", false, false, tf) { navigateToDirectory(item) })
                    row.addView(filesActionChip("Term", false, false, tf) {
                        openTerminalAt(item, domain = "ANDROID_USER", selectFile = null, prefillCmd = null)
                    })
                } else if (isMedia) {
                    row.addView(filesActionChip("Play", false, true, tf) {
                        openMediaInPlayer(item)
                    })
                    row.addView(filesActionChip("ARK Enc", false, false, tf) {
                        openArk64EncodeDialog(item)
                    })
                } else if (isArkImg) {
                    row.addView(filesActionChip("ARK Dec", false, true, tf) {
                        openArk64DecodeDialog(item)
                    })
                    row.addView(filesActionChip("View", false, false, tf) {
                        openImageFileDialog(item)
                    })
                } else if (isImage) {
                    row.addView(filesActionChip("View", false, true, tf) {
                        openImageFileDialog(item)
                    })
                    row.addView(filesActionChip("ARK Dec", false, false, tf) {
                        openArk64DecodeDialog(item)
                    })
                } else if (isOcr) {
                    row.addView(filesActionChip("OCR", false, true, tf) {
                        executeTesseractOcrOnFile(item)
                    })
                    row.addView(filesActionChip("ARK Enc", false, false, tf) {
                        openArk64EncodeDialog(item)
                    })
                } else {
                    row.addView(filesActionChip("Edit", isBeingEdited, true, tf) {
                        loadFileIntoEditor(item, switchModeIfHidden = true)
                    })
                    row.addView(filesActionChip("ARK Enc", false, false, tf) {
                        openArk64EncodeDialog(item)
                    })
                }
                row.addView(filesActionChip("⋯", false, false, tf) {
                    showEntryOperationsDialog(item)
                })
                listCol.addView(row)
            }
        }

        listScroll.addView(listCol)
        card.addView(listScroll)
        return card
    }

    private fun buildLineNumberedEditorCard(tf: Typeface): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xF4051014.toInt(), SenviaUiChrome.PRIMARY_CYAN, 18f, 2)
            setPadding(12, 9, 12, 8)
        }

        val titleTv = TextView(this).apply {
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(4, 0, 4, 4)
        }
        activeEditorTitleLabel = titleTv
        card.addView(titleTv)

        val editorBox = LineNumberedEditText(this).apply {
            applyEditorFontSp(editorFontSp)
            setWordWrap(editorWordWrap)
            hint = "Tap any file in the browser above (or 'OCR' on an image/PDF) to edit with line numbers..."
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            suppressEditorDirtyEvent = true
            setText(editorTextCache)
            suppressEditorDirtyEvent = false
            onCursorOrStatsChanged = { refreshEditorHeaderAndStats() }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (!suppressEditorDirtyEvent) {
                        val nowTxt = s?.toString().orEmpty()
                        editorTextCache = nowTxt
                        editorDirty = (nowTxt != editorSavedSnapshot)
                        refreshEditorHeaderAndStats()
                    }
                }
            })
        }
        activeEditorView = editorBox

        val toolScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 6)
        }
        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolRow.addView(editorToolChip("Save", accent = true, tf = tf) { saveActiveEditorBuffer(forceSaveAs = false) })
        toolRow.addView(editorToolChip("Save As", accent = false, tf = tf) { saveActiveEditorBuffer(forceSaveAs = true) })
        toolRow.addView(editorToolChip("+ New Buf", accent = false, tf = tf) { startNewBlankBuffer() })
        toolRow.addView(editorToolChip("Find", accent = false, tf = tf) { promptFindInEditorDialog() })
        toolRow.addView(editorToolChip("Goto Ln", accent = false, tf = tf) { promptGotoLineDialog() })
        toolRow.addView(editorToolChip(if (editorWordWrap) "Wrap: ON" else "Wrap: OFF", accent = editorWordWrap, tf = tf) {
            editorWordWrap = !editorWordWrap
            getSharedPreferences(PREFS_FILES, Context.MODE_PRIVATE).edit().putBoolean(KEY_EDITOR_WRAP, editorWordWrap).apply()
            editorBox.setWordWrap(editorWordWrap)
            renderUi()
        })
        toolRow.addView(editorToolChip("A-", accent = false, tf = tf) { adjustEditorFont(-1.5f) })
        toolRow.addView(editorToolChip("A+", accent = false, tf = tf) { adjustEditorFont(+1.5f) })
        toolRow.addView(editorToolChip("+ Grove", accent = false, tf = tf) { ingestEditorBufferIntoGrove() })
        toolRow.addView(editorToolChip("Run in Term", accent = true, tf = tf) { runEditedFileInTerminal() })
        toolRow.addView(editorToolChip("Revert", accent = false, tf = tf) {
            val curFile = editingFile
            if (curFile != null && curFile.isFile) {
                loadFileIntoEditor(curFile, switchModeIfHidden = false, bypassUnsavedPrompt = true)
            } else {
                setEditorBufferClean("")
            }
        })
        toolScroll.addView(toolRow)
        card.addView(toolScroll)

        val editorVertScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val editorHostCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        editorHostCol.addView(editorBox)
        editorVertScroll.addView(editorHostCol)
        card.addView(editorVertScroll)

        val footerTv = TextView(this).apply {
            typeface = tf
            textSize = 10f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(4, 6, 4, 2)
        }
        activeEditorStatusFooter = footerTv
        card.addView(footerTv)
        return card
    }

    private fun refreshEditorHeaderAndStats() {
        val ev = activeEditorView ?: return
        val titleTv = activeEditorTitleLabel ?: return
        val footerTv = activeEditorStatusFooter ?: return

        val nameTxt = editingFile?.name ?: "untitled.txt (unsaved scratchpad)"
        val stateBadge = if (editorDirty) "● UNSAVED" else "✓ SAVED"
        titleTv.text = "TEXT EDITOR // $nameTxt  [$stateBadge]"
        titleTv.setTextColor(if (editorDirty) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN)

        val (ln, col) = ev.cursorLineCol()
        val totalLines = ev.countLogicalLines()
        val byteLen = (ev.text?.toString().orEmpty()).toByteArray(StandardCharsets.UTF_8).size
        val pathTail = editingFile?.absolutePath ?: "${browseDir.absolutePath}/untitled.txt"
        footerTv.text = "Ln $ln, Col $col  •  Lines: $totalLines  •  ${formatFileBytes(byteLen.toLong())}  •  ${editorFontSp.roundToInt()}sp  •  UTF-8  •  $pathTail"
    }

    private fun adjustEditorFont(delta: Float) {
        editorFontSp = (editorFontSp + delta).coerceIn(9.5f, 24f)
        getSharedPreferences(PREFS_FILES, Context.MODE_PRIVATE).edit().putFloat(KEY_EDITOR_FONT_SP, editorFontSp).apply()
        activeEditorView?.applyEditorFontSp(editorFontSp)
        refreshEditorHeaderAndStats()
    }

    private fun navigateToDirectory(target: File) {
        if (!target.exists() && target.absolutePath != "/") {
            runCatching { target.mkdirs() }
        }
        browseDir = target
        syncSenviaPathFromDir(target)
        renderUi()
    }

    private fun stageFileBuffer(file: File, switchModeIfHidden: Boolean, forceTextDecode: Boolean = false): Boolean {
        if (!file.exists() || !file.isFile) return false
        if (file.length() > MAX_EDITOR_FILE_BYTES) return false
        val rawBytes = runCatching { file.readBytes() }.getOrNull() ?: return false
        val sampleLen = rawBytes.size.coerceAtMost(4096)

        // Detect UTF-16LE / UTF-16BE / UTF-8 BOM & alternating-NUL UTF-16 heuristics
        var detectedCharset: Charset = StandardCharsets.UTF_8
        var contentOffset = 0
        when {
            rawBytes.size >= 3 &&
                rawBytes[0] == 0xEF.toByte() && rawBytes[1] == 0xBB.toByte() && rawBytes[2] == 0xBF.toByte() -> {
                detectedCharset = StandardCharsets.UTF_8
                contentOffset = 3
            }
            rawBytes.size >= 2 &&
                rawBytes[0] == 0xFF.toByte() && rawBytes[1] == 0xFE.toByte() -> {
                detectedCharset = StandardCharsets.UTF_16LE
                contentOffset = 2
            }
            rawBytes.size >= 2 &&
                rawBytes[0] == 0xFE.toByte() && rawBytes[1] == 0xFF.toByte() -> {
                detectedCharset = StandardCharsets.UTF_16BE
                contentOffset = 2
            }
            sampleLen >= 8 -> {
                var evenNul = 0; var oddNul = 0
                for (i in 0 until sampleLen) {
                    if (rawBytes[i].toInt() == 0) {
                        if ((i and 1) == 0) evenNul++ else oddNul++
                    }
                }
                val half = sampleLen / 2
                if (oddNul > half / 2 && evenNul <= 2) {
                    detectedCharset = StandardCharsets.UTF_16LE
                } else if (evenNul > half / 2 && oddNul <= 2) {
                    detectedCharset = StandardCharsets.UTF_16BE
                } else if (!forceTextDecode) {
                    val nulTotal = evenNul + oddNul
                    if (nulTotal > (sampleLen / 10).coerceAtLeast(1)) return false
                }
            }
        }

        val slice = if (contentOffset > 0) rawBytes.copyOfRange(contentOffset, rawBytes.size) else rawBytes
        val decoded = String(slice, detectedCharset)
        editingFile = file
        editingFileCharset = detectedCharset
        editorTextCache = decoded
        editorSavedSnapshot = decoded
        editorDirty = false
        activeEditorView?.let { ev ->
            suppressEditorDirtyEvent = true
            ev.setText(decoded)
            suppressEditorDirtyEvent = false
        }
        if (switchModeIfHidden && (paneMode == FilesPaneMode.BROWSER_ONLY || paneMode == FilesPaneMode.MEDIA_PLAYER)) {
            paneMode = FilesPaneMode.SPLIT
        }
        return true
    }

    private fun loadFileIntoEditor(file: File, switchModeIfHidden: Boolean, bypassUnsavedPrompt: Boolean = false) {
        if (!file.exists() || !file.isFile) {
            Toast.makeText(this, "File does not exist: ${file.name}", Toast.LENGTH_SHORT).show()
            return
        }
        if (editorDirty && !bypassUnsavedPrompt && editingFile?.absolutePath != file.absolutePath) {
            val curName = editingFile?.name ?: "Untitled buffer"
            SenviaSafeUi.showDialogSafely(this) { b ->
                b.setTitle("Unsaved Changes in $curName")
                    .setMessage("Save your current edits before opening ${file.name}?")
                    .setPositiveButton("Save & Open") { _, _ ->
                        val curTarget = editingFile
                        val curBody = activeEditorView?.text?.toString() ?: editorTextCache
                        if (curTarget != null) {
                            writeEditorBytesToFile(curTarget, curBody) {
                                loadFileIntoEditor(file, switchModeIfHidden, bypassUnsavedPrompt = true)
                            }
                        } else {
                            saveActiveEditorBuffer(forceSaveAs = true)
                        }
                    }
                    .setNeutralButton("Discard & Open") { _, _ ->
                        loadFileIntoEditor(file, switchModeIfHidden, bypassUnsavedPrompt = true)
                    }
                    .setNegativeButton("Cancel", null)
            }
            return
        }
        val lowerName = file.name.lowercase(Locale.US)
        if (lowerName.endsWith(".obj")) {
            stageFileBuffer(file, switchModeIfHidden)
            renderUi(preserveLiveEditorText = false)
            SenviaWavefrontObjCadStudioOverlay.open(this, file)
            return
        }
        if (lowerName.endsWith(".ark.png") || (lowerName.contains("ark64") && lowerName.endsWith(".png"))) {
            editingFile = file
            SenviaArk64CryptoStudioOverlay.open(this, file)
            return
        }
        if (lowerName.endsWith(".senvia.sim.json")) {
            val actions = arrayOf(
                "🚀 Restore & Launch in 3D Simulators",
                "🔐 Seal Bundle to ARK-64 Optical PNG",
                "📝 Edit Bundle JSON in Text Editor",
            )
            SenviaSafeUi.showDialogSafely(this) { b ->
                b.setTitle("Scenario Bundle // ${file.name}")
                    .setItems(actions) { _, which ->
                        when (which) {
                            0 -> {
                                val res = com.senvia.workspace.sims.SenviaWorldContinuityEngine.importScenarioBundle(this, file)
                                res.onSuccess { restoredTab ->
                                    Toast.makeText(this, "Restored world bundle -> $restoredTab", Toast.LENGTH_SHORT).show()
                                    com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.open(this, restoredTab)
                                }.onFailure { err ->
                                    Toast.makeText(this, "Bundle import failed: ${err.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                            1 -> {
                                editingFile = file
                                SenviaArk64CryptoStudioOverlay.open(this, file)
                            }
                            2 -> {
                                if (stageFileBuffer(file, switchModeIfHidden)) {
                                    renderUi(preserveLiveEditorText = false)
                                }
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
            }
            return
        }
        if (SenviaOcrEngine.isOcrSupportedFile(file)) {
            executeTesseractOcrOnFile(file)
            return
        }
        if (file.length() > MAX_EDITOR_FILE_BYTES) {
            Toast.makeText(
                this,
                "File is ${formatFileBytes(file.length())} (>4 MB limit) — use Term Ops (head/tail) to inspect.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        if (!stageFileBuffer(file, switchModeIfHidden)) {
            Toast.makeText(this, "${file.name} appears to be binary — use ⋯ -> Open Text (Force UTF-8) or Term Ops.", Toast.LENGTH_LONG).show()
            return
        }
        renderUi(preserveLiveEditorText = false)
    }

    private fun showOcrHubDialog() {
        val localOcrCandidates = runCatching {
            browseDir.listFiles()?.filter { SenviaOcrEngine.isOcrSupportedFile(it) }
                ?.sortedBy { it.name.lowercase(Locale.US) }
        }.getOrNull().orEmpty()

        val status = SenviaOcrEngine.statusSummary(this)
        val curPack = SenviaLocaleManager.preferredOcrTesseractCode(this)
        val candCount = localOcrCandidates.take(16).size
        val items = buildList {
            for (f in localOcrCandidates.take(16)) {
                add("OCR [$curPack] ${f.name} (${formatFileBytes(f.length())})")
            }
            add("Pick Image or PDF via Android Picker...")
            add("OCR Language Packs (Active: $curPack • 13 tessdata_fast Languages)...")
            add("Install / Update Tesseract OCR Pack ($curPack.traineddata + CLI)")
        }

        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle("Tesseract OCR // $status")
                .setItems(items.toTypedArray()) { _, which ->
                    when {
                        which < candCount -> executeTesseractOcrOnFile(localOcrCandidates[which])
                        which == candCount -> {
                            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "*/*"
                            }
                            @Suppress("DEPRECATION")
                            startActivityForResult(pick, REQ_PICK_OCR_FILE)
                        }
                        which == candCount + 1 -> SenviaOcrEngine.showOcrLanguagePacksDialog(this) { renderUi() }
                        else -> triggerTesseractInstall()
                    }
                }
                .setNegativeButton("Close", null)
        }
    }

    private fun triggerTesseractInstall() {
        Toast.makeText(this, "Staging Tesseract OCR + eng.traineddata...", Toast.LENGTH_SHORT).show()
        SenviaOcrEngine.provisionTesseractAsync(
            context = this,
            onProgress = null,
        ) { _, msg ->
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaFilesActivity#provisionTesseract") {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                renderUi()
            }
        }
    }

    private fun executeTesseractOcrOnFile(target: File) {
        Toast.makeText(this, "Running Tesseract OCR on ${target.name}...", Toast.LENGTH_SHORT).show()
        SenviaOcrEngine.runOcrAsync(
            context = this,
            sourceFile = target,
        ) { res ->
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaFilesActivity#runOcr") {
                editingFile = res.suggestedOutFile
                editorTextCache = res.extractedText
                editorSavedSnapshot = ""
                editorDirty = true
                activeEditorView?.let { ev ->
                    suppressEditorDirtyEvent = true
                    ev.setText(res.extractedText)
                    suppressEditorDirtyEvent = false
                }
                if (paneMode == FilesPaneMode.BROWSER_ONLY) {
                    paneMode = FilesPaneMode.SPLIT
                }
                renderUi(preserveLiveEditorText = false)
                if (res.needsProvisioning) {
                    val missCode = res.missingTesseractCode
                    SenviaSafeUi.showDialogSafely(this) { b ->
                        b.setTitle("Install Tesseract OCR Pack ($missCode)?")
                            .setMessage("Tesseract OCR binary or $missCode.traineddata is not staged yet. Download and stage it from tessdata_fast now?")
                            .setPositiveButton("Install OCR ($missCode)") { _, _ ->
                                Toast.makeText(this, "Staging Tesseract OCR + $missCode.traineddata...", Toast.LENGTH_SHORT).show()
                                SenviaOcrEngine.installOcrLanguagePackAsync(this, missCode, alsoEnsureCli = true) { _, msg ->
                                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaFilesActivity#installOcrPack") {
                                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                                        renderUi()
                                    }
                                }
                            }
                            .setNeutralButton("Pick OCR Language...") { _, _ ->
                                SenviaOcrEngine.showOcrLanguagePacksDialog(this) { renderUi() }
                            }
                            .setNegativeButton("Later", null)
                    }
                } else {
                    Toast.makeText(
                        this,
                        "OCR complete via ${res.backendUsed} — loaded into editor (tap Save to write ${res.suggestedOutFile.name})",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_OCR_FILE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val copied = copyPickedUriForOcr(uri)
            if (copied != null) {
                executeTesseractOcrOnFile(copied)
            } else {
                Toast.makeText(this, "Could not read selected file for OCR", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == REQ_PICK_MEDIA && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val resolved = SenviaVideoPlayerUi.resolvePickedMediaUriToFile(this, uri)
            if (resolved != null) {
                openMediaInPlayer(resolved)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val anyGranted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
        if (requestCode == REQ_MEDIA_STORAGE) {
            val targetDir = pendingMediaFolder
            val targetLbl = pendingMediaFolderLabel.ifBlank { targetDir?.name ?: "Music / Downloads" }
            pendingMediaFolder = null
            pendingMediaFolderLabel = ""
            if (anyGranted || SenviaAudioPlayer.hasSharedAudioReadAccess(this)) {
                if (targetDir != null) {
                    val n = SenviaAudioPlayer.loadFolderQueue(targetDir, this)
                    Toast.makeText(this, "Queued $n media file(s) from $targetLbl", Toast.LENGTH_SHORT).show()
                    updateMediaPlayerHud(SenviaAudioPlayer.state)
                    refreshMediaQueueList()
                }
            } else {
                Toast.makeText(this, "Storage media permission denied — use '+ Open File' or grant Music/Audio access.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun resolveMediaUriToFile(uri: Uri): File? {
        runCatching {
            if (DocumentsContract.isDocumentUri(this, uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                if (docId.startsWith("primary:")) {
                    val f = File("/storage/emulated/0/" + docId.removePrefix("primary:"))
                    if (f.isFile) return f
                }
            }
        }
        return runCatching {
            val cacheDir = File(SenviaRuntimeBootstrap.runtimeRoot(this), "audio_cache").apply { mkdirs() }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "media_${System.currentTimeMillis()}.mp3"
            val out = File(cacheDir, name)
            contentResolver.openInputStream(uri)?.use { ins -> out.outputStream().use { outs -> ins.copyTo(outs) } }
            out.takeIf { it.length() > 256L }
        }.getOrNull()
    }

    private fun copyPickedUriForOcr(uri: Uri): File? = runCatching {
        if (DocumentsContract.isDocumentUri(this, uri)) {
            val docId = DocumentsContract.getDocumentId(uri)
            if (docId.startsWith("primary:")) {
                val direct = File("/storage/emulated/0/" + docId.removePrefix("primary:"))
                if (direct.isFile && direct.canRead()) return direct
            }
        }
        val leaf = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "picked_scan.png"
        val outDir = File(SenviaRuntimeBootstrap.runtimeRoot(this), "ocr_imports").apply { mkdirs() }
        val dst = File(outDir, leaf)
        contentResolver.openInputStream(uri)?.use { ins -> dst.outputStream().use { outs -> ins.copyTo(outs) } }
        dst.takeIf { it.isFile && it.length() > 0L }
    }.getOrNull()

    private fun setEditorBufferClean(textVal: String) {
        editorTextCache = textVal
        editorSavedSnapshot = textVal
        editorDirty = false
        activeEditorView?.let { ev ->
            suppressEditorDirtyEvent = true
            ev.setText(textVal)
            suppressEditorDirtyEvent = false
        }
        refreshEditorHeaderAndStats()
    }

    private fun startNewBlankBuffer(bypassUnsavedPrompt: Boolean = false) {
        if (editorDirty && !bypassUnsavedPrompt) {
            val curName = editingFile?.name ?: "Untitled buffer"
            SenviaSafeUi.showDialogSafely(this) { b ->
                b.setTitle("Discard Unsaved Changes?")
                    .setMessage("Start a new blank buffer and discard unsaved edits in $curName?")
                    .setPositiveButton("Discard & New") { _, _ -> startNewBlankBuffer(bypassUnsavedPrompt = true) }
                    .setNegativeButton("Cancel", null)
            }
            return
        }
        editingFile = null
        setEditorBufferClean("")
        if (paneMode == FilesPaneMode.BROWSER_ONLY) paneMode = FilesPaneMode.SPLIT
        renderUi(preserveLiveEditorText = false)
    }

    private fun createAndOpenQuickFile(defaultName: String, starterBody: String) {
        val f = File(browseDir, defaultName)
        runCatching {
            browseDir.mkdirs()
            if (!f.exists()) f.writeText(starterBody, StandardCharsets.UTF_8)
        }.onSuccess {
            loadFileIntoEditor(f, switchModeIfHidden = true)
        }.onFailure { err ->
            Toast.makeText(this, "Could not create $defaultName: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveActiveEditorBuffer(forceSaveAs: Boolean) {
        val currentBody = activeEditorView?.text?.toString() ?: editorTextCache
        val target = editingFile
        if (target == null || forceSaveAs) {
            val suggested = target?.name ?: "notes.txt"
            promptSingleTextInput(
                title = "Save File in ${browseDir.name.ifEmpty { "/" }}",
                hint = "Filename (e.g. script.sh, notes.md, scan_ocr.txt)",
                initial = suggested,
            ) { chosenName ->
                val clean = chosenName.trim().replace('/', '_')
                if (clean.isNotEmpty()) {
                    val out = File(browseDir, clean)
                    if (out.exists() && out.absolutePath != target?.absolutePath) {
                        SenviaSafeUi.showDialogSafely(this) { b ->
                            b.setTitle("Overwrite Existing File?")
                                .setMessage("${out.name} already exists (${formatFileBytes(out.length())}). Overwrite it?")
                                .setPositiveButton("Overwrite") { _, _ -> writeEditorBytesToFile(out, currentBody) }
                                .setNegativeButton("Cancel", null)
                        }
                    } else {
                        writeEditorBytesToFile(out, currentBody)
                    }
                }
            }
        } else {
            writeEditorBytesToFile(target, currentBody)
        }
    }

    private fun writeEditorBytesToFile(
        dest: File,
        content: String,
        allowEmptyTruncate: Boolean = false,
        onSaved: (() -> Unit)? = null,
    ) {
        if (SenviaAppIntegrityHardener.isProtectedInternalPath(this, dest)) {
            Toast.makeText(
                this,
                "Blocked: ${dest.name} is a tamper-protected SenviaOS app/Guard component file.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        if (!allowEmptyTruncate && dest.isFile && dest.length() > 0L && content.isEmpty()) {
            SenviaSafeUi.showDialogSafely(this) { b ->
                b.setTitle("Confirm Empty File Overwrite")
                    .setMessage("${dest.name} currently has ${formatFileBytes(dest.length())}. Replace its contents with an empty file?")
                    .setPositiveButton("Write Empty") { _, _ ->
                        writeEditorBytesToFile(dest, content, allowEmptyTruncate = true, onSaved = onSaved)
                    }
                    .setNegativeButton("Cancel", null)
            }
            return
        }
        runCatching {
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, ".${dest.name}.senvia.tmp")
            val outBytes = content.toByteArray(editingFileCharset)
            tmp.writeBytes(outBytes)
            if (!tmp.renameTo(dest)) {
                dest.writeBytes(outBytes)
                tmp.delete()
            }
            val lowDest = dest.name.lowercase(Locale.US)
            if (lowDest.endsWith(".sh") || lowDest.endsWith(".py") || lowDest.endsWith(".js") || lowDest.endsWith(".lua")) {
                dest.setExecutable(true)
            }
        }.onSuccess {
            editingFile = dest
            editorTextCache = content
            editorSavedSnapshot = content
            editorDirty = false
            activeEditorView?.let { ev ->
                suppressEditorDirtyEvent = true
                if (ev.text?.toString() != content) ev.setText(content)
                suppressEditorDirtyEvent = false
            }
            Toast.makeText(this, "Saved ${dest.name} (${content.length} chars)", Toast.LENGTH_SHORT).show()
            if (onSaved != null) {
                onSaved()
            } else {
                renderUi(preserveLiveEditorText = false)
            }
        }.onFailure { err ->
            Toast.makeText(this, "Save failed: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun ingestEditorBufferIntoGrove() {
        val body = (activeEditorView?.text?.toString() ?: editorTextCache).trim()
        if (body.isEmpty()) {
            Toast.makeText(this, "Editor buffer is empty", Toast.LENGTH_SHORT).show()
            return
        }
        val title = editingFile?.nameWithoutExtension?.ifBlank { "Workspace Note" } ?: "Workspace Note"
        runCatching {
            val ws = SenviaWorkspaceRoot.get(this)
            ws.grove.upsertAxiom(
                idRaw = null,
                type = GroveObjectType.SCROLL,
                title = title,
                domain = "workspace.files",
                symbolicRepr = editingFile?.name,
                bodyText = body,
            )
        }.onSuccess { obj ->
            Toast.makeText(this, "Ingested into Grove as ${obj.id.value}", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(this, "Grove ingest failed: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun runEditedFileInTerminal() {
        val body = activeEditorView?.text?.toString() ?: editorTextCache
        val target = editingFile ?: File(browseDir, "scratch_run.sh")
        if (editingFile == null || editorDirty) {
            writeEditorBytesToFile(target, body)
        }
        val qPath = shellEscapeSingle(target.absolutePath)
        val cmd = when {
            target.name.endsWith(".py", ignoreCase = true) -> "python3 '$qPath'"
            target.name.endsWith(".js", ignoreCase = true) || target.name.endsWith(".mjs", ignoreCase = true) -> "senvia-js '$qPath'"
            target.name.endsWith(".lua", ignoreCase = true) -> "senvia-lua '$qPath'"
            target.name.endsWith(".c", ignoreCase = true) -> "senvia-cc '$qPath'"
            target.name.endsWith(".sh", ignoreCase = true) -> "sh '$qPath'"
            else -> "nl -ba '$qPath' || cat '$qPath'"
        }
        openTerminalAt(target.parentFile ?: browseDir, domain = "ANDROID_USER", selectFile = target, prefillCmd = cmd)
    }

    private fun promptFindInEditorDialog() {
        promptSingleTextInput(
            title = "Find Text in Editor",
            hint = "Search text...",
            initial = lastSearchNeedle,
        ) { q ->
            lastSearchNeedle = q
            val ev = activeEditorView
            if (ev != null) {
                val hit = ev.findNextText(q)
                if (hit >= 0) {
                    val (ln, col) = ev.cursorLineCol()
                    Toast.makeText(this, "Match at Ln $ln, Col $col", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No match for '$q'", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun promptGotoLineDialog() {
        val maxLn = activeEditorView?.countLogicalLines() ?: 1
        promptSingleTextInput(
            title = "Go to Line (1..$maxLn)",
            hint = "Line number",
            initial = "1",
        ) { raw ->
            val n = raw.trim().toIntOrNull()
            if (n != null) {
                activeEditorView?.gotoLine(n.coerceIn(1, maxLn))
            }
        }
    }

    private fun promptCreateNewFileDialog() {
        promptSingleTextInput(
            title = "New File in ${browseDir.name.ifEmpty { "/" }}",
            hint = "e.g. notes.md, check.sh, sensor.py, calc.js, probe.lua, filter.c",
            initial = "untitled.md",
        ) { rawName ->
            val clean = rawName.trim().replace('/', '_')
            if (clean.isNotEmpty()) {
                val starter = when {
                    clean.endsWith(".sh") -> "#!/system/bin/sh\n\n"
                    clean.endsWith(".py") -> "#!/usr/bin/env python3\n\n"
                    clean.endsWith(".js") || clean.endsWith(".mjs") -> "// SenviaOS JavaScript (run via Run in Term / senvia-js)\nconsole.log('SenviaOS JS ready');\n"
                    clean.endsWith(".lua") -> "-- SenviaOS Lua 5.4 (run via Run in Term / senvia-lua)\nprint('SenviaOS Lua ready')\n"
                    clean.endsWith(".c") -> "#include <stdio.h>\n\nint main(void) {\n    printf(\"SenviaOS C11 ready\\n\");\n    return 0;\n}\n"
                    clean.endsWith(".md") -> "# ${clean.removeSuffix(".md")}\n\n"
                    else -> ""
                }
                createAndOpenQuickFile(clean, starter)
            }
        }
    }

    private fun promptCreateFolderDialog() {
        promptSingleTextInput(
            title = "New Folder in ${browseDir.name.ifEmpty { "/" }}",
            hint = "Folder name",
            initial = "NewFolder",
        ) { rawName ->
            val clean = rawName.trim().replace('/', '_')
            if (clean.isNotEmpty()) {
                val dir = File(browseDir, clean)
                if (dir.mkdirs() || dir.isDirectory) {
                    Toast.makeText(this, "Created folder ${dir.name}", Toast.LENGTH_SHORT).show()
                    renderUi()
                } else {
                    Toast.makeText(this, "Could not create folder ${dir.name}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showEntryOperationsDialog(item: File) {
        val isDir = item.isDirectory
        val isMedia = !isDir && isMediaFile(item)
        val isImage = !isDir && isImageFile(item)
        val isOcr = !isDir && SenviaOcrEngine.isOcrSupportedFile(item)
        val actions = buildList {
            if (isDir) {
                add("Open Folder")
                add("Auto-Parse ARK-64 Grouped Images in Folder")
                add("Open in ARK-64 File Browser")
                add("Open in Terminal (cd + ls)")
            } else {
                if (isMedia) add("Play in Media Player")
                if (isImage) add("Open Image (In-App Viewer)")
                add("Open Text (Line-Numbered Editor)")
                add("Encode to ARK-64 PNG (256-2048px)")
                if (isImage) add("Decode ARK-64 PNG / Auto-Parse Group")
                if (isOcr) add("Run Tesseract OCR -> Editor")
                add("Terminal File Processes (cat/grep/tail/run/sha256)")
                add("Duplicate File")
                add("Ingest into Grove (+ Grove)")
            }
            add("Rename")
            add("Copy Full Path")
            add("Delete")
        }
        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle(item.name)
                .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "Open Folder" -> navigateToDirectory(item)
                    "Auto-Parse ARK-64 Grouped Images in Folder" -> autoParseArk64GroupsInFolder(item)
                    "Open in ARK-64 File Browser" -> {
                        Ark64UniversalFilePickerDialog.showDirectoryBrowser(
                            activity = this,
                            onlyImagesForDecode = false,
                            title = "ARK-64 File Browser (${item.name})",
                            initialDir = item,
                            onPicked = { picked ->
                                if (isImageFile(picked)) openArk64DecodeDialog(picked) else openArk64EncodeDialog(picked)
                            },
                            onGroupDecoded = { res ->
                                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                                res.savedFile?.parentFile?.let { navigateToDirectory(it) }
                            },
                        )
                    }
                    "Open in Terminal (cd + ls)" -> openTerminalAt(item, "ANDROID_USER", null, "ls -la")
                    "Play in Media Player" -> openMediaInPlayer(item)
                    "Open Image (In-App Viewer)" -> openImageFileDialog(item)
                    "Open Text (Line-Numbered Editor)" -> {
                        if (stageFileBuffer(item, switchModeIfHidden = true, forceTextDecode = true)) {
                            renderUi(preserveLiveEditorText = false)
                        } else {
                            Toast.makeText(this, "Could not open ${item.name} in editor (>4 MB)", Toast.LENGTH_SHORT).show()
                        }
                    }
                    "Encode to ARK-64 PNG (256-2048px)" -> openArk64EncodeDialog(item)
                    "Decode ARK-64 PNG / Auto-Parse Group" -> openArk64DecodeDialog(item)
                    "Run Tesseract OCR -> Editor" -> executeTesseractOcrOnFile(item)
                    "Terminal File Processes (cat/grep/tail/run/sha256)" ->
                        openTerminalAt(item.parentFile ?: browseDir, "ANDROID_USER", item, null)
                    "Duplicate File" -> duplicateFileEntry(item)
                    "Ingest into Grove (+ Grove)" -> ingestFileIntoGrove(item)
                    "Rename" -> promptRenameEntry(item)
                    "Copy Full Path" -> copyTextToClipboard("file-path", item.absolutePath)
                    "Delete" -> confirmDeleteEntry(item)
                }
            }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun isAudioFile(f: File): Boolean = Ark64UniversalFilePickerDialog.isAudioFile(f)

    private fun isVideoFile(f: File): Boolean =
        f.isFile && f.extension.lowercase(Locale.US) in SenviaAudioPlayer.VIDEO_EXTS

    private fun isMediaFile(f: File): Boolean = isAudioFile(f) || isVideoFile(f)

    private fun isImageFile(f: File): Boolean = Ark64UniversalFilePickerDialog.isImageFile(f)

    private fun isArkImageFile(f: File): Boolean {
        val low = f.name.lowercase(Locale.US)
        return low.endsWith(".ark64.png") ||
            low.endsWith(".sticker.png") ||
            low.endsWith(".ark64.gif") ||
            low.endsWith(".ark64.mp4") ||
            low.endsWith(".ark64.mkv")
    }

    private fun formatMillisMmSs(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val m = totalSec / 60
        val s = totalSec % 60
        return String.format(Locale.US, "%02d:%02d", m, s)
    }

    private fun formatClockSec(totalSec: Int): String {
        val s = totalSec.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    private fun openMediaInPlayer(file: File) {
        SenviaAudioPlayer.enqueueSingleFile(file, playImmediately = true)
        val st = SenviaAudioPlayer.state
        EngineEarActiveBus.setPlayerState(st.playing, st.trackTitle, keepPinnedWhenPaused = true)
        startActivity(
            Intent(this, SenviaAudioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("senvia.ear_focus", EngineEarActiveBus.MOD_PLAYER)
        )
    }

    private fun openAudioFileDialog(file: File) {
        openMediaInPlayer(file)
    }

    private fun buildMediaPlayerCard(tf: Typeface): LinearLayout {
        val videoDeck = SenviaEmbeddedVideoScreenView(
            context = this,
            tf = tf,
            compactMode = false,
            isFullscreenHost = false,
            onRequestFullscreen = { SenviaVideoPlayerUi.showFullscreenVideoDialog(this) },
            onDismissPopup = null,
        )
        val deck = SenviaMediaDeckView(
            activity = this,
            tf = tf,
            nestedInOuterScroll = false,
            onOpenFileClick = {
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*", "application/ogg"))
                }
                @Suppress("DEPRECATION")
                startActivityForResult(pick, REQ_PICK_MEDIA)
            },
            onRequestFolderPermission = { dir, lbl ->
                pendingMediaFolder = dir
                pendingMediaFolderLabel = lbl
                SenviaAudioPlayer.requestSharedAudioReadAccessIfNeeded(this, REQ_MEDIA_STORAGE)
            },
            videoDeck = videoDeck,
        )
        mediaDeckView = deck
        return deck
    }

    private fun updateMediaPlayerHud(pState: SenviaAudioPlayer.PlayerState) {
        mediaDeckView?.refreshHud(pState)
    }

    private fun refreshMediaQueueList() {
        mediaDeckView?.refreshQueue()
    }

    private fun openImageFileDialog(file: File) {
        val tf = SenviaPreferences.activeTypeface(this)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val origW = boundsOpts.outWidth.coerceAtLeast(1)
        val origH = boundsOpts.outHeight.coerceAtLeast(1)
        var sample = 1
        while ((origW / sample) > 2048 || (origH / sample) > 2048) sample *= 2
        val bmp = runCatching {
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }
        val infoTxt = TextView(this).apply {
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, 0, 0, (6 * d).roundToInt())
            text = "${file.name} • ${origW}x${origH} px • ${formatFileBytes(file.length())}"
        }
        box.addView(infoTxt)

        var zoomLevel = 0
        val imgView = ImageView(this).apply {
            this.adjustViewBounds = true
            this.scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (340 * d).roundToInt(),
            )
            if (bmp != null) this.setImageBitmap(bmp)
        }
        val imgScroll = ScrollView(this).apply { addView(imgView) }
        box.addView(imgScroll)

        val actRow = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (8 * d).roundToInt(), 0, 0)
        }
        val actInner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actInner.addView(filesActionChip("Zoom Fit/2x", false, false, tf) {
            zoomLevel = (zoomLevel + 1) % 3
            val targetH = when (zoomLevel) {
                1 -> (540 * d).roundToInt()
                2 -> (820 * d).roundToInt()
                else -> (340 * d).roundToInt()
            }
            imgView.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, targetH)
            imgView.requestLayout()
        })
        actInner.addView(filesActionChip("Decode ARK-64", false, true, tf) {
            openArk64DecodeDialog(file)
        })
        actInner.addView(filesActionChip("Encode ARK-64", false, false, tf) {
            openArk64EncodeDialog(file)
        })
        if (SenviaOcrEngine.isOcrSupportedFile(file)) {
            actInner.addView(filesActionChip("Run OCR", false, false, tf) {
                executeTesseractOcrOnFile(file)
            })
        }
        actRow.addView(actInner)
        box.addView(actRow)

        AlertDialog.Builder(this)
            .setTitle("Image Viewer")
            .setView(box)
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openArk64EncodeDialog(file: File) {
        val tf = SenviaPreferences.activeTypeface(this)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        var selectedTier = Ark64ResolutionTier.FHD_1024
        var selectedMode = Ark64ChannelMode.RGBA_32BIT

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }
        val summaryTxt = TextView(this).apply {
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, 0, 0, (8 * d).roundToInt())
            text = "Source: ${file.name} (${formatFileBytes(file.length())})\n${SenviaArk64HighResOpticalEngine.formatCapacitySummary(selectedTier, selectedMode)}"
        }
        box.addView(summaryTxt)

        val tierRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * d).roundToInt(), 0, 0)
        }
        fun rebuild() {
            tierRow.removeAllViews()
            for (t in Ark64ResolutionTier.values()) {
                tierRow.addView(filesActionChip(t.shortLabel, t == selectedTier, t == selectedTier, tf) {
                    selectedTier = t
                    summaryTxt.text = "Source: ${file.name} (${formatFileBytes(file.length())})\n${SenviaArk64HighResOpticalEngine.formatCapacitySummary(selectedTier, selectedMode)}"
                    rebuild()
                })
            }
            modeRow.removeAllViews()
            for (m in Ark64ChannelMode.values()) {
                modeRow.addView(filesActionChip(m.shortLabel, m == selectedMode, m == selectedMode, tf) {
                    selectedMode = m
                    summaryTxt.text = "Source: ${file.name} (${formatFileBytes(file.length())})\n${SenviaArk64HighResOpticalEngine.formatCapacitySummary(selectedTier, selectedMode)}"
                    rebuild()
                })
            }
        }
        rebuild()
        box.addView(HorizontalScrollView(this).apply { addView(tierRow) })
        box.addView(HorizontalScrollView(this).apply { addView(modeRow) })

        AlertDialog.Builder(this)
            .setTitle("Encode to ARK-64 (PNG / GIF / FFmpeg / Exhibit)")
            .setView(box)
            .setPositiveButton("Animated GIF / FFmpeg") { _, _ ->
                val streamOpts = arrayOf(
                    "Single Animated .ark64.gif (Lossless RGB332 Stream)",
                    "FFmpeg Lossless .ark64.mp4 Video Stream",
                    "Museum Exhibit PNG Plaques (Cumulative Steward Gathering)",
                )
                AlertDialog.Builder(this)
                    .setTitle("Select Large-File Container")
                    .setItems(streamOpts) { _, which ->
                        runCatching {
                            val wsRoot = (SenviaWorkspaceRoot.get(this)).paths.sharedRoot
                            val raw = file.readBytes()
                            if (which == 2) {
                                val (exDir, plaques) = com.senvia.workspace.crypto.Ark64StewardCollectionVault.exportMuseumExhibitPlaques(
                                    workspaceRoot = wsRoot,
                                    exhibitTitle = file.nameWithoutExtension,
                                    fileName = file.name,
                                    rawBytes = raw,
                                    tier = selectedTier,
                                    channelMode = selectedMode,
                                )
                                Toast.makeText(this, "Exported ${plaques.size} Exhibit PNG Plaque(s) -> ${exDir.name}/", Toast.LENGTH_LONG).show()
                                navigateToDirectory(exDir)
                            } else {
                                val ext = if (which == 1) "mp4" else "gif"
                                val outDir = File(wsRoot, "Ark64/Streams")
                                val (dst, msg) = SenviaArk64HighResOpticalEngine.encodeFileToGifOrFfmpegStream(
                                    outDir = outDir,
                                    fileName = file.name,
                                    rawBytes = raw,
                                    tier = selectedTier,
                                    preferVideoExt = ext,
                                )
                                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                                dst.parentFile?.let { navigateToDirectory(it) }
                            }
                        }.onFailure { err ->
                            Toast.makeText(this, "ARK-64 stream encode failed: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                    .show()
            }
            .setNeutralButton("PNG Frame(s)") { _, _ ->
                runCatching {
                    val frames = SenviaArk64HighResOpticalEngine.encodeFileToHdFrames(
                        fileName = file.name,
                        rawBytes = file.readBytes(),
                        tier = selectedTier,
                        channelMode = selectedMode,
                    )
                    val safeDirName = file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val outDir = File((SenviaWorkspaceRoot.get(this)).paths.sharedRoot, "Ark64/HighRes/$safeDirName").apply { mkdirs() }
                    for (fr in frames) {
                        val dst = File(outDir, "${file.name}_${fr.tier.dimPx}px_f${fr.frameIndex + 1}of${fr.totalFrames}.ark64.png")
                        dst.writeBytes(fr.pngBytes)
                    }
                    Toast.makeText(
                        this,
                        "Encoded ${frames.size} ARK-64 ${selectedTier.shortLabel} PNG(s) -> ${outDir.name}/",
                        Toast.LENGTH_LONG,
                    ).show()
                    navigateToDirectory(outDir)
                }.onFailure { err ->
                    Toast.makeText(this, "ARK-64 encode failed: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openArk64DecodeDialog(file: File) {
        val group = Ark64UniversalFilePickerDialog.findGroupContainingFile(file)
        if (group != null && group.orderedFiles.size > 1) {
            AlertDialog.Builder(this)
                .setTitle("Grouped ARK-64 Image Set Detected")
                .setMessage(
                    "${group.displayBaseName}\nDetected ${group.orderedFiles.size}/${group.expectedFrames} frames (${group.kindLabel}) in this folder. Auto-parse and reassemble the entire group?",
                )
                .setPositiveButton("Decode Entire Group (${group.orderedFiles.size})") { _, _ ->
                    decodeArk64GroupDirect(group)
                }
                .setNeutralButton("Single Frame Only") { _, _ ->
                    decodeSingleArk64FileDirect(file)
                }
                .setNegativeButton("Cancel", null)
                .show()
        } else {
            decodeSingleArk64FileDirect(file)
        }
    }

    private fun maybeOfferTilePackIntegration(decodedFile: File, statusMessage: String) {
        if (com.senvia.workspace.grove.GroveAxiom18kPackageEngine.isAxiom18kPackageFile(decodedFile)) {
            AlertDialog.Builder(this)
                .setTitle("18,000-Axiom Sovereign Package Ready")
                .setMessage("$statusMessage\n\nIngest all compiled axioms from ${decodedFile.name} into Grove SQLite (ACCEPTED_K)?")
                .setPositiveButton("Ingest into Grove") { _, _ ->
                    val cnt = com.senvia.workspace.grove.GroveAxiom18kPackageEngine.ingestPackageFileIntoGrove(
                        SenviaWorkspaceRoot.get(this).grove,
                        decodedFile,
                    )
                    Toast.makeText(this, "Ingested $cnt axioms into Grove ACCEPTED_K!", Toast.LENGTH_LONG).show()
                }
                .setNeutralButton("Open Folder") { _, _ ->
                    decodedFile.parentFile?.let { navigateToDirectory(it) }
                }
                .setNegativeButton("Close", null)
                .show()
            return
        }
        val isJson = decodedFile.extension.equals("json", ignoreCase = true)
        val raw = if (isJson) runCatching { decodedFile.readText() }.getOrDefault("") else ""
        if (isJson && com.senvia.workspace.docs.SenviaDocsAndRegistry.isTilePackJson(raw)) {
            AlertDialog.Builder(this)
                .setTitle("Tile Package Ready to Integrate")
                .setMessage("$statusMessage\n\nIntegrate these tiles directly into your Home Canopy registry and trust their webcam hosts?")
                .setPositiveButton("Integrate into Home Tiles") { _, _ ->
                    val imp = com.senvia.workspace.docs.SenviaDocsAndRegistry.importTilePackFile(this, decodedFile)
                    Toast.makeText(this, imp.message, Toast.LENGTH_LONG).show()
                }
                .setNeutralButton("Open Folder") { _, _ ->
                    decodedFile.parentFile?.let { navigateToDirectory(it) }
                }
                .setNegativeButton("Close", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("ARK-64 Decoded")
            .setMessage(statusMessage)
            .setPositiveButton("Open Decoded Folder") { _, _ ->
                decodedFile.parentFile?.let { navigateToDirectory(it) }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun decodeArk64GroupDirect(group: com.senvia.workspace.crypto.Ark64GroupedImageSet) {
        val res = Ark64UniversalFilePickerDialog.decodeGroupedImageSet(this, group, passphrase = "")
        Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
        if (res.ok && res.savedFile != null) {
            maybeOfferTilePackIntegration(res.savedFile, res.message)
        }
    }

    private fun decodeSingleArk64FileDirect(file: File) {
        val wsRoot = (SenviaWorkspaceRoot.get(this)).paths.sharedRoot
        val low = file.name.lowercase(Locale.US)
        if (low.endsWith(".gif") || low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm")) {
            val streamRes = SenviaArk64HighResOpticalEngine.decodeArk64MediaContainerFile(file)
            if (streamRes.ok) {
                val outDir = File(wsRoot, "Ark64/Decoded").apply { mkdirs() }
                val safeName = streamRes.fileName.ifBlank { "${file.nameWithoutExtension}.decoded.bin" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val dst = File(outDir, safeName)
                dst.writeBytes(streamRes.payloadBytes)
                Toast.makeText(this, "${streamRes.message} -> ${dst.name}", Toast.LENGTH_LONG).show()
                navigateToDirectory(outDir)
                maybeOfferTilePackIntegration(dst, "${streamRes.message} -> ${dst.name}")
                return
            }
        }
        val hdRes = SenviaArk64HighResOpticalEngine.decodeHdPngFile(file)
        if (hdRes.ok) {
            if (hdRes.totalFrames > 1) {
                val prog = com.senvia.workspace.crypto.Ark64StewardCollectionVault.collectDecodedFrame(wsRoot, hdRes)
                Toast.makeText(this, prog.statusMessage, Toast.LENGTH_LONG).show()
                val extracted = prog.extractedUpgradeFile
                if (prog.complete && extracted != null) {
                    extracted.parentFile?.let { navigateToDirectory(it) }
                    maybeOfferTilePackIntegration(extracted, prog.statusMessage)
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Exhibit Plaque Collected (${prog.collectedCount}/${prog.totalFrames})")
                        .setMessage(prog.statusMessage)
                        .setPositiveButton("Continue Gathering", null)
                        .show()
                }
                return
            }
            val outDir = File(wsRoot, "Ark64/Decoded").apply { mkdirs() }
            val safeName = hdRes.fileName.ifBlank { "${file.nameWithoutExtension}.decoded.bin" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dst = File(outDir, safeName)
            dst.writeBytes(hdRes.payloadBytes)
            Toast.makeText(this, "${hdRes.message} -> ${dst.name}", Toast.LENGTH_LONG).show()
            navigateToDirectory(outDir)
            maybeOfferTilePackIntegration(dst, "${hdRes.message} -> ${dst.name}")
            return
        }
        val stickerRes = SenviaArk64UniversalFileCodec.decodeSavedImageFile(this, file, passphrase = "")
        Toast.makeText(this, stickerRes.message, Toast.LENGTH_LONG).show()
        if (stickerRes.ok && stickerRes.savedFile != null) {
            stickerRes.savedFile.parentFile?.let { navigateToDirectory(it) }
        }
    }

    private fun autoParseArk64GroupsInFolder(dir: File) {
        val groups = Ark64UniversalFilePickerDialog.scanGroupedImagesInDirectory(dir)
        if (groups.isEmpty()) {
            Toast.makeText(this, "No grouped ARK-64 image sequences detected in ${dir.name}/", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = groups.map { "[${it.orderedFiles.size}/${it.expectedFrames}] ${it.displayBaseName} (${it.kindLabel})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Auto-Parsed ARK-64 Groups (${groups.size})")
            .setItems(labels) { _, which ->
                decodeArk64GroupDirect(groups[which])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun duplicateFileEntry(src: File) {
        val dot = src.name.lastIndexOf('.')
        val copyName = if (dot > 0) {
            "${src.name.substring(0, dot)}_copy${src.name.substring(dot)}"
        } else {
            "${src.name}_copy"
        }
        val dst = File(src.parentFile ?: browseDir, copyName)
        runCatching { src.copyTo(dst, overwrite = false) }
            .onSuccess {
                Toast.makeText(this, "Duplicated to ${dst.name}", Toast.LENGTH_SHORT).show()
                renderUi()
            }
            .onFailure { err ->
                Toast.makeText(this, "Duplicate failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun ingestFileIntoGrove(src: File) {
        if (SenviaOcrEngine.isOcrSupportedFile(src)) {
            executeTesseractOcrOnFile(src)
            return
        }
        if (src.length() > MAX_EDITOR_FILE_BYTES) {
            Toast.makeText(this, "File too large for Grove text ingestion", Toast.LENGTH_SHORT).show()
            return
        }
        val body = runCatching { src.readText(StandardCharsets.UTF_8).trim() }.getOrNull().orEmpty()
        if (body.isEmpty()) {
            Toast.makeText(this, "File is empty — write notes first before + Grove", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val ws = SenviaWorkspaceRoot.get(this)
            ws.grove.upsertAxiom(
                idRaw = null,
                type = GroveObjectType.SCROLL,
                title = src.nameWithoutExtension.ifBlank { src.name },
                domain = "workspace.files",
                symbolicRepr = src.name,
                bodyText = body,
            )
        }.onSuccess { obj ->
            Toast.makeText(this, "Ingested into Grove as ${obj.id.value}", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(this, "Grove ingest failed: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun promptRenameEntry(target: File) {
        if (SenviaAppIntegrityHardener.isProtectedInternalPath(this, target)) {
            Toast.makeText(this, "Blocked: ${target.name} is a tamper-protected SenviaOS component file.", Toast.LENGTH_LONG).show()
            return
        }
        promptSingleTextInput(
            title = "Rename ${target.name}",
            hint = "New name",
            initial = target.name,
        ) { newName ->
            val clean = newName.trim().replace('/', '_')
            if (clean.isNotEmpty() && clean != target.name) {
                val dst = File(target.parentFile ?: browseDir, clean)
                if (SenviaAppIntegrityHardener.isProtectedInternalPath(this, dst)) {
                    Toast.makeText(this, "Blocked: cannot overwrite protected SenviaOS component path.", Toast.LENGTH_LONG).show()
                    return@promptSingleTextInput
                }
                if (target.renameTo(dst)) {
                    if (editingFile?.absolutePath == target.absolutePath) editingFile = dst
                    Toast.makeText(this, "Renamed to ${dst.name}", Toast.LENGTH_SHORT).show()
                    renderUi()
                } else {
                    Toast.makeText(this, "Rename failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun confirmDeleteEntry(target: File) {
        if (SenviaAppIntegrityHardener.isProtectedInternalPath(this, target)) {
            Toast.makeText(this, "Blocked: ${target.name} is a tamper-protected SenviaOS component file.", Toast.LENGTH_LONG).show()
            return
        }
        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle("Delete ${target.name}?")
                .setMessage("Permanently remove ${target.absolutePath}?")
                .setPositiveButton("Delete") { _, _ ->
                val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
                if (ok) {
                    if (editingFile?.absolutePath == target.absolutePath) {
                        editingFile = null
                        setEditorBufferClean("")
                    }
                    Toast.makeText(this, "Deleted ${target.name}", Toast.LENGTH_SHORT).show()
                    renderUi(preserveLiveEditorText = false)
                } else {
                    Toast.makeText(this, "Could not delete ${target.name}", Toast.LENGTH_SHORT).show()
                }
            }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun openTerminalAt(dir: File, domain: String, selectFile: File?, prefillCmd: String?) {
        val ws = SenviaWorkspaceRoot.get(this)
        val mapped = runCatching { ws.paths.fromAndroidFile(dir) }.getOrNull()
        SenviaNavigation.switchToTab(this, SenviaTerminalActivity::class.java) { intent ->
            intent.putExtra(SenviaTerminalActivity.EXTRA_DOMAIN, domain)
            intent.putExtra(SenviaTerminalActivity.EXTRA_INITIAL_DIR, dir.absolutePath)
            if (mapped != null) {
                intent.putExtra(SenviaTerminalActivity.EXTRA_LOCATION, mapped.location.name)
                intent.putExtra(SenviaTerminalActivity.EXTRA_REL_PATH, mapped.relativePath)
            }
            if (selectFile != null) {
                intent.putExtra(SenviaTerminalActivity.EXTRA_SELECT_FILE, selectFile.absolutePath)
            }
            if (!prefillCmd.isNullOrBlank()) {
                intent.putExtra(SenviaTerminalActivity.EXTRA_PREFILL_CMD, prefillCmd)
            }
        }
    }

    private fun copyTextToClipboard(label: String, textVal: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, textVal))
        Toast.makeText(this, "Copied $textVal", Toast.LENGTH_SHORT).show()
    }

    private fun promptSingleTextInput(title: String, hint: String, initial: String, onAccept: (String) -> Unit) {
        val input = EditText(this).apply {
            typeface = SenviaPreferences.activeTypeface(this@SenviaFilesActivity)
            this.hint = hint
            setText(initial)
            setSelection(initial.length)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            inputType = InputType.TYPE_CLASS_TEXT
            setPadding(28, 22, 28, 22)
        }
        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle(title)
                .setView(input)
                .setPositiveButton("OK") { _, _ ->
                    val v = input.text?.toString().orEmpty()
                    if (v.isNotBlank()) onAccept(v)
                }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun filesActionChip(
        label: String,
        selected: Boolean,
        accentGold: Boolean,
        tf: Typeface,
        onTap: () -> Unit,
    ): Button =
        Button(this).apply {
            text = label
            typeface = tf
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding(14, 8, 14, 8)
            val fill = when {
                selected && accentGold -> 0xFF2B2614.toInt()
                selected -> 0xFF194B53.toInt()
                else -> SenviaUiChrome.CARD_TOP
            }
            val stroke = when {
                selected || accentGold -> if (accentGold) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
                else -> SenviaUiChrome.BORDER_TEAL
            }
            background = SenviaUiChrome.roundedPanel(fill, stroke, 14f, 1)
            setTextColor(if (accentGold) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(3, 2, 3, 2) }
            setOnClickListener { onTap() }
        }

    private fun editorToolChip(label: String, accent: Boolean, tf: Typeface, onTap: () -> Unit): Button =
        Button(this).apply {
            text = label
            typeface = tf
            textSize = 10f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding(13, 7, 13, 7)
            background = SenviaUiChrome.roundedPanel(
                fillColor = if (accent) 0xFF17363D.toInt() else 0xFF0B1F24.toInt(),
                strokeColor = if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                radiusPx = 12f,
                strokeWidthPx = 1,
            )
            setTextColor(if (accent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(3, 0, 3, 0) }
            setOnClickListener { onTap() }
        }

    private fun classifyEntryBadge(f: File): String {
        if (f.isDirectory) return "[DIR]"
        val n = f.name.lowercase(Locale.US)
        return when {
            n.endsWith(".obj") -> "[3D•OBJ]"
            n.endsWith(".senvia.sim.json") -> "[SIM•PKG]"
            n.endsWith(".ark.png") || (n.contains("ark64") && n.endsWith(".png")) -> "[ARK-64]"
            n.endsWith(".pdf") -> "[PDF•OCR]"
            SenviaOcrEngine.isOcrSupportedFile(f) -> "[IMG•OCR]"
            n.endsWith(".sh") -> "[SH]"
            n.endsWith(".py") -> "[PY]"
            n.endsWith(".kt") || n.endsWith(".java") || n.endsWith(".c") || n.endsWith(".cpp") ||
                n.endsWith(".h") || n.endsWith(".hpp") || n.endsWith(".js") || n.endsWith(".ts") ||
                n.endsWith(".rs") || n.endsWith(".go") || n.endsWith(".gradle") || n.endsWith(".kts") -> "[CODE]"
            n.endsWith(".md") || n.endsWith(".txt") || n.endsWith(".srt") || n.endsWith(".vtt") -> "[DOC]"
            n.endsWith(".json") || n.endsWith(".csv") || n.endsWith(".tsv") || n.endsWith(".xml") ||
                n.endsWith(".svg") || n.endsWith(".html") || n.endsWith(".htm") || n.endsWith(".css") ||
                n.endsWith(".yaml") || n.endsWith(".yml") || n.endsWith(".toml") || n.endsWith(".sql") -> "[DATA]"
            n.endsWith(".conf") || n.endsWith(".prop") || n.endsWith(".properties") || n.endsWith(".cfg") ||
                n.endsWith(".ini") || n.endsWith(".env") || n.endsWith(".gcode") || n.endsWith(".nc") -> "[CFG]"
            n.endsWith(".log") -> "[LOG]"
            n.endsWith(".zip") || n.endsWith(".tar") || n.endsWith(".gz") || n.endsWith(".tgz") -> "[ARC]"
            isVideoFile(f) -> "[VIDEO]"
            n.endsWith(".wav") || n.endsWith(".mp3") || isAudioFile(f) -> "[AUDIO]"
            else -> "[FILE]"
        }
    }

    private fun formatFileBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    private fun shellEscapeSingle(raw: String): String = raw.replace("'", "'\\''")

    private fun launchNativeAndroidFilesApp() {
        val locId = currentPath.location.id.value
        val senviaRootUri = DocumentsContract.buildRootUri(
            "com.senvia.workspace.documents",
            locId,
        )
        val docUiPackages = listOf(
            "com.google.android.documentsui",
            "com.android.documentsui",
            "com.google.android.apps.nbu.files",
        )
        for (pkg in docUiPackages) {
            val direct = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(senviaRootUri, DocumentsContract.Root.MIME_TYPE_ITEM)
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            if (runCatching { startActivity(direct); true }.getOrDefault(false)) return
            val launchPkg = packageManager.getLaunchIntentForPackage(pkg)
            if (launchPkg != null && runCatching { startActivity(launchPkg); true }.getOrDefault(false)) return
        }
        val viewDownloads = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { startActivity(viewDownloads); true }.getOrDefault(false)) return
        val safTree = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        runCatching { startActivity(safTree) }.onFailure { err ->
            Toast.makeText(this, "No native Files APK found: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_LOCATION = "senvia.location"
        const val EXTRA_REL_PATH = "senvia.rel_path"
        const val EXTRA_BROWSE_ABS_PATH = "senvia.files.browse_path"
        const val EXTRA_EDIT_FILE_PATH = "senvia.files.edit_path"
        const val EXTRA_OPEN_MEDIA_PLAYER = "senvia.files.open_media_player"
        private const val REQ_PICK_OCR_FILE = 6410
        private const val REQ_PICK_MEDIA = 6411
        private const val REQ_MEDIA_STORAGE = 6412
        private const val PREFS_FILES = "senvia_files_editor_prefs"
        private const val KEY_EDITOR_FONT_SP = "editor_font_sp"
        private const val KEY_EDITOR_WRAP = "editor_word_wrap"
        private const val MAX_EDITOR_FILE_BYTES = 4L * 1024L * 1024L
    }
}
