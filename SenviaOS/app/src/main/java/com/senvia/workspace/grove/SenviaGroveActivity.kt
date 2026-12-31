package com.senvia.workspace.grove
import kotlin.math.sqrt

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.audio.MidiJungleSanctuaryBannerView
import com.senvia.workspace.audio.SenviaSpeechCommandOverlay
import com.senvia.workspace.audio.SenviaSystemTts
import com.senvia.workspace.config.SenviaSystemUpdateOverlay
import com.senvia.workspace.hardware.SenviaHardwareCatalogOverlay
import com.senvia.workspace.docs.SenviaDocsAndRegistry
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.ui.SenviaDialerAndRolesConciergeOverlay
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.ui.WorkspaceNavBar
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class SenviaGroveActivity : Activity() {
    private var currentSearch: String = ""
    private var activeTypeFilter: GroveObjectType? = null
    private var heritageModeActive: Boolean = false
    private var locusLibraryModeActive: Boolean = true
    private var encyclopediaModeActive: Boolean = false
    private var engTablesModeActive: Boolean = false
    private var selectedEngSection: GroveEngineeringAndMaterialsTables.EngReferenceSection? = null
    private var axiomsPageIndex: Int = 0
    private var selectedEncyclopediaTier: GroveFirstPrinciplesEncyclopedia.CurriculumTier =
        GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL
    private var showSavedJungleDiorama: Boolean = false
    private var dictionaryModeActive: Boolean = false
    private var translateModeActive: Boolean = false
    private var timelinesModeActive: Boolean = false
    private var selectedTimelineDomain: GrovePredicateTimelinesAndFoundations.ContextFrameDomain? = null
    private var rootScaffoldRef: LinearLayout? = null
    private var navBarViewRef: View? = null
    private var actionScrollRef: View? = null
    private var filterScrollRef: View? = null
    private var mainScrollRef: ScrollView? = null
    private var selectedLibraryShelf: String = "ALL"
    private var selectedAxiomTier: GroveFirstPrinciplesEncyclopedia.CurriculumTier = GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL
    private var autoSeededAxiomHierarchyOnce: Boolean = false
    private var selectedLibrarySort: String = "SHELF"
    private var selectedLocusDomain: String? = null
    private var expandedWorkId: String? = null
    private var selectedEbPrefix: String? = null
    private var selectedChapterGroup: String? = null
    private var selectedDictLang: String? = null
    private val expandedTileIds = HashSet<String>()
    private var lastAutoQueriedOpenDictWord: String = ""
    private var openDictLookupBusy: Boolean = false
    private var translateSourceText: String = "Ἐν τοῖς ὀρθογωνίοις τριγώνοις τὸ ἀπὸ τῆς τὴν ὀρθὴν γωνίαν ὑποτεινούσης πλευρᾶς τετράγωνον ἴσον ἐστὶ τοῖς ἀπὸ τῶν τὴν ὀρθὴν γωνίαν περιεχουσῶν πλευρῶν τετραγώνοις."
    private var translateSrcLang: String = "auto"
    private var translateTgtLang: String = "eng"
    private var translateTgtNllb: String = "eng_Latn"
    private var translateAttachedNodeId: Long? = null
    private var translateAttachedLabel: String? = "Euclid I.47 (Pythagorean Theorem)"
    private var lastTranslationResult: GroveLocusRepository.OfflineTranslationResult? = null
    private var primaryHubRowRef: LinearLayout? = null
    private val heritageIoExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-grove-heritage-io").apply { isDaemon = true }
    }
    private val corpusSearchGen = AtomicInteger(0)
    @Volatile private var cachedCorpusSearchQuery: String = ""
    @Volatile private var cachedCorpusSearchHits: Map<String, PotosHeritageDocumentReader.CorpusSearchMatch> = emptyMap()
    private lateinit var listColumn: LinearLayout
    private lateinit var statusHeader: TextView
    private lateinit var filterRow: SenviaWrapFlowLayout
    private lateinit var searchBoxRef: EditText
    private val legacyHideToolsToken = "▴ Hide Tools"

    override fun onResume() {
        super.onResume()
        com.senvia.workspace.audio.SentiaMindSharedBus.userState.setForegroundModule("GROVE")
        window?.decorView?.findViewById<View>(android.R.id.content)?.let {
            SenviaPreferences.applyGlobalTypography(it, this)
        }
    }

    private var backInvokedCallback: Any? = null

    private fun consumeCustomBackPress(): Boolean {
        if (SenviaDocsAndRegistry.closeCustomTileOverlayIfOpen(this)) {
            return true
        }
        if (SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(this)) {
            return true
        }
        if (SenviaObdDashboardOverlay.closeOverlayIfOpen(this)) {
            return true
        }
        if (GroveLocusReaderOverlay.closeOverlayIfOpen(this)) {
            return true
        }
        if (PotosHeritageDocumentReader.closeOverlayIfOpen(this)) {
            return true
        }
        if (SenviaSystemUpdateOverlay.closeIfOpen(this)) {
            return true
        }
        if (SenviaSpeechCommandOverlay.closeIfOpen(this)) {
            return true
        }
        if (SenviaHardwareCatalogOverlay.closeIfOpen(this)) {
            return true
        }
        if (SenviaDialerAndRolesConciergeOverlay.closeIfOpen(this)) {
            return true
        }
        return false
    }

    private fun registerModernBackCallbackIfSupported() {
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback == null) {
            val cb = OnBackInvokedCallback {
                if (!consumeCustomBackPress()) {
                    SenviaNavigation.switchToTab(this, com.senvia.workspace.shell.SenviaHomeActivity::class.java)
                }
            }
            backInvokedCallback = cb
            this.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
        }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = backInvokedCallback as? OnBackInvokedCallback
            if (cb != null) {
                runCatching { this.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb) }
            }
            backInvokedCallback = null
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (consumeCustomBackPress()) return
        SenviaNavigation.switchToTab(this, com.senvia.workspace.shell.SenviaHomeActivity::class.java)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        SenviaUiChrome.applyImmersiveSystemBars(this)
        registerModernBackCallbackIfSupported()
        buildScaffold()
        applyIncomingIntentQuery(intent)
        refreshContent()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (applyIncomingIntentQuery(intent)) {
            refreshContent()
        }
    }

    private fun applyIncomingIntentQuery(srcIntent: Intent?): Boolean {
        val q = srcIntent?.getStringExtra(EXTRA_INITIAL_QUERY)?.trim().orEmpty()
        if (q.isEmpty()) return false
        currentSearch = q
        if (q.startsWith("COMP_", ignoreCase = true)) {
            heritageModeActive = false
            locusLibraryModeActive = false
            encyclopediaModeActive = false
            engTablesModeActive = false
            dictionaryModeActive = false
            translateModeActive = false
            activeTypeFilter = GroveObjectType.AXIOM
            axiomsPageIndex = 0
        } else if (
            q.startsWith("sim:", ignoreCase = true) ||
            q.equals("sim", ignoreCase = true) ||
            q.equals("simulation", ignoreCase = true) ||
            q.startsWith("thermo:", ignoreCase = true) ||
            q.startsWith("flight:", ignoreCase = true)
        ) {
            // Simulators now live outside the Grove in the dedicated top-level Sims Studio!
            val targetSimTab = when {
                q.startsWith("flight:", ignoreCase = true) -> SenviaSimulatorsStudioOverlay.TAB_FLIGHT
                q.contains("track", ignoreCase = true) || q.contains("car", ignoreCase = true) -> SenviaSimulatorsStudioOverlay.TAB_TRACK_CAR
                else -> SenviaSimulatorsStudioOverlay.TAB_SANCTUARY
            }
            currentSearch = ""
            rootScaffoldRef?.post { SenviaSimulatorsStudioOverlay.open(this, targetSimTab) }
            return false
        } else if (q.startsWith("atlas:", ignoreCase = true)) {
            currentSearch = ""
            rootScaffoldRef?.post { SenviaWorldAtlasAndNavigationLineage.showWorldAtlasDialog(this) }
            return false
        } else if (q.startsWith("heritage:", ignoreCase = true)) {
            heritageModeActive = true
            locusLibraryModeActive = false
            encyclopediaModeActive = false
            engTablesModeActive = false
            dictionaryModeActive = false
            translateModeActive = false
        } else if (q.startsWith("dict:", ignoreCase = true)) {
            dictionaryModeActive = true
            locusLibraryModeActive = false
            encyclopediaModeActive = false
            engTablesModeActive = false
            heritageModeActive = false
            translateModeActive = false
        } else if (q.startsWith("translate:", ignoreCase = true)) {
            translateModeActive = true
            locusLibraryModeActive = false
            encyclopediaModeActive = false
            engTablesModeActive = false
            dictionaryModeActive = false
            heritageModeActive = false
        } else if (q.startsWith("timelines:", ignoreCase = true)) {
            timelinesModeActive = true
            locusLibraryModeActive = false
            encyclopediaModeActive = false
            engTablesModeActive = false
            dictionaryModeActive = false
            translateModeActive = false
            heritageModeActive = false
        } else if (q.startsWith("locus:", ignoreCase = true)) {
            locusLibraryModeActive = true
            encyclopediaModeActive = false
            engTablesModeActive = false
            dictionaryModeActive = false
            translateModeActive = false
            heritageModeActive = false
        }
        if (::searchBoxRef.isInitialized) {
            searchBoxRef.setText(q)
        }
        return true
    }

    private fun buildScaffold() {
        val tf = SenviaPreferences.activeTypeface(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(16, 28, 16, 16)
        }
        rootScaffoldRef = root
        val navView = WorkspaceNavBar.create(this, activeTab = "grove")
        navBarViewRef = navView
        root.addView(navView)

        statusHeader = TextView(this).apply {
            typeface = tf
            textSize = 12f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(6, 12, 6, 6)
        }
        root.addView(statusHeader)

        // Pinned Multi-Shelf Library Hub Bar (organized cleanly into 2 balanced rows)
        val hubRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 2, 0, 8)
        }
        primaryHubRowRef = hubRow
        root.addView(hubRow)

        GroveSelfObserverBridge.bindWorkspaceContext(this)
        // Clean, zero-hunt Library Utility Bar (strictly Library/Scrolls/Axioms — zero Sims, RPi PID, 3D CAD, or ARK-64 links!)
        val toolsWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 6)
        }
        val quickRow = SenviaWrapFlowLayout(this, 5f, 5f)
        quickRow.addView(pillBtn("+ Ingest Docs", SenviaUiChrome.ACCENT_GOLD) {
            GroveKnowledgeIngestor.showIngestHubDialog(
                activity = this,
                onPickFileRequested = { openGroveDocPicker() },
                onIngested = { refreshContent() },
            )
        })
        quickRow.addView(pillBtn("+ New Axiom", SenviaUiChrome.PRIMARY_CYAN) {
            showAxiomEditorDialog(existing = null)
        })
        quickRow.addView(pillBtn("Heritage (23)", SenviaUiChrome.BORDER_TEAL) {
            SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_HERITAGE_SOURCES)
        })
        quickRow.addView(pillBtn("🗺 World Atlas", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaWorldAtlasAndNavigationLineage.showWorldAtlasDialog(this)
        })
        val groveToolboxBtn = pillBtn("⚙ Options & Tools ▾", SenviaUiChrome.ACCENT_GOLD) {}
        groveToolboxBtn.setOnClickListener { anchorView ->
            SenviaTwoLayerToolboxPopup.show(
                context = this,
                anchor = anchorView,
                title = "LIBRARY // OPTIONS & TOOLS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Shelves, Axioms & Proofs",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "📐 Browse 18,000 Axioms" },
                                activeProvider = { activeTypeFilter == GroveObjectType.AXIOM && !locusLibraryModeActive && !engTablesModeActive },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { activateGroveHubMode("AXIOMS") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⚙ Engineering & Materials Tables" },
                                activeProvider = { engTablesModeActive },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { activateGroveHubMode("ENG_TABLES") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Heritage Library" },
                                activeProvider = { heritageModeActive },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { activateGroveHubMode("HERITAGE") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Heritage Covenant" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_HERITAGE_COVENANT) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "CAB-01 & Ledger" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { showCab01LedgerDialog() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "📖 Field Guides & Handbooks (6 Vols)" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                com.senvia.workspace.docs.SenviaFieldGuidesAndHandbooks.showFieldGuidesDialog(this, SenviaPreferences.activeTypeface(this))
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🗺 World Atlas & Global Lineage" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) {
                                SenviaWorldAtlasAndNavigationLineage.showWorldAtlasDialog(this)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Build Physics Pack (${GroveAxiomCatalog.CORE_PACK.size})" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) {
                                runCatching {
                                    val n = SenviaWorkspaceRoot.get(this).grove.buildEngineeringPhysicsPack()
                                    heritageModeActive = false
                                    locusLibraryModeActive = false
                                    encyclopediaModeActive = false
                                    engTablesModeActive = false
                                    dictionaryModeActive = false
                                    translateModeActive = false
                                    activeTypeFilter = GroveObjectType.AXIOM
                                    axiomsPageIndex = 0
                                    Toast.makeText(this, "Built $n Engineering & Physics Axioms in ACCEPTED_K", Toast.LENGTH_SHORT).show()
                                    refreshContent()
                                }.onFailure { err ->
                                    Toast.makeText(this, "Build failed: ${err.message}", Toast.LENGTH_LONG).show()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Compile 18k Axioms" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                runCatching {
                                    val ws = SenviaWorkspaceRoot.get(this)
                                    val rep = GroveAxiom18kPackageEngine.compileEncodeAndIngestFull18kSuite(ws.paths.sharedRoot, ws.grove)
                                    heritageModeActive = false
                                    locusLibraryModeActive = false
                                    encyclopediaModeActive = false
                                    engTablesModeActive = false
                                    dictionaryModeActive = false
                                    translateModeActive = false
                                    activeTypeFilter = GroveObjectType.AXIOM
                                    axiomsPageIndex = 0
                                    Toast.makeText(this, "Compiled & Ingested ${rep.ingestedCount} Axioms in ${rep.elapsedMs} ms!", Toast.LENGTH_LONG).show()
                                    refreshContent()
                                }.onFailure { err ->
                                    Toast.makeText(this, "18,000-Axiom build failed: ${err.message}", Toast.LENGTH_LONG).show()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Demo Proposal" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                                closeOnSelect = true,
                            ) { stageSampleProposal() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "+ Test Falsify" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                                closeOnSelect = true,
                            ) { stageInvalidDimensionalProposal() },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Library Vault & Repair",
                        accentArgb = SenviaUiChrome.BORDER_TEAL,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Export Axioms JSON" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) {
                                runCatching {
                                    val p = SenviaWorkspaceRoot.get(this).grove.exportAxiomsJson()
                                    Toast.makeText(this, "Exported to Senvia/Grove/${p.relativePath}", Toast.LENGTH_LONG).show()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Import Axioms JSON" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) {
                                runCatching {
                                    val n = SenviaWorkspaceRoot.get(this).grove.importAxiomsJson()
                                    Toast.makeText(this, "Imported $n entries from senvia_axioms_v1.json", Toast.LENGTH_SHORT).show()
                                    refreshContent()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Repair Grove DB" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                val st = SenviaWorkspaceRoot.get(this).grove.repairOrReseed()
                                Toast.makeText(this, "Grove: ${st.state}", Toast.LENGTH_SHORT).show()
                                refreshContent()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧘 Inner Peace, SQL Net & Vision Poller" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller.showVisionPollerAndPeaceDialog(this)
                            },
                        ),
                    ),
                ),
            )
        }
        quickRow.addView(groveToolboxBtn)
        toolsWrap.addView(quickRow)
        actionScrollRef = toolsWrap
        root.addView(toolsWrap)

        filterRow = SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 0, 0, 8)
        }
        filterScrollRef = filterRow
        root.addView(filterRow)

        val searchBox = EditText(this).apply {
            hint = "Search Heritage Lineages, Original Scripts, Axioms & Scrolls..."
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            typeface = tf
            textSize = 12.5f
            setSingleLine(true)
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.CARD_TOP,
                strokeColor = SenviaUiChrome.BORDER_TEAL,
                radiusPx = 18f,
                strokeWidthPx = 1,
            )
            setPadding(20, 13, 20, 13)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    currentSearch = s?.toString().orEmpty()
                    axiomsPageIndex = 0
                    refreshContent()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        searchBoxRef = searchBox
        root.addView(searchBox)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = 10
            }
        }
        mainScrollRef = scroll
        listColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listColumn)
        root.addView(scroll)

        setContentView(root)
    }

    private fun activateGroveHubMode(mode: String) {
        locusLibraryModeActive = mode == "LIBRARY"
        encyclopediaModeActive = mode == "ENCYCLOPEDIA"
        engTablesModeActive = mode == "ENG_TABLES"
        dictionaryModeActive = mode == "DICTIONARY"
        translateModeActive = mode == "TRANSLATE"
        heritageModeActive = mode == "HERITAGE"
        timelinesModeActive = mode == "TIMELINES"
        if (mode == "AXIOMS") {
            activeTypeFilter = GroveObjectType.AXIOM
            axiomsPageIndex = 0
        } else if (mode == "OBJECTS") {
            activeTypeFilter = null
        }
        refreshContent()
    }

    private fun rebuildPrimaryHubBar(workTotal: Int, lemmaTotal: Int) {
        val hub = primaryHubRowRef ?: return
        hub.removeAllViews()
        val tf = SenviaPreferences.activeTypeface(this)
        val objMode = !locusLibraryModeActive && !encyclopediaModeActive && !engTablesModeActive && !dictionaryModeActive && !translateModeActive && !heritageModeActive && !timelinesModeActive

        fun hubTab(title: String, selected: Boolean, accentCol: Int, onClick: () -> Unit): Button =
            Button(this).apply {
                text = title
                typeface = tf
                textSize = 9.9f
                isAllCaps = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(6, 9, 6, 9)
                background = SenviaUiChrome.roundedPanel(
                    fillColor = if (selected) 0xFF1A4D55.toInt() else 0xFF0A1B1F.toInt(),
                    strokeColor = if (selected) accentCol else SenviaUiChrome.BORDER_TEAL,
                    radiusPx = 12f,
                    strokeWidthPx = if (selected) 2 else 1,
                )
                setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(3, 0, 3, 0)
                }
                setOnClickListener { onClick() }
            }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, 4)
        }
        row1.addView(hubTab("Library ($workTotal)", locusLibraryModeActive, SenviaUiChrome.ACCENT_GOLD) {
            activateGroveHubMode("LIBRARY")
        })
        row1.addView(hubTab("18k Axioms", objMode, SenviaUiChrome.ACCENT_GOLD) {
            activateGroveHubMode("AXIOMS")
        })
        row1.addView(hubTab("Eng & Materials", engTablesModeActive, SenviaUiChrome.PRIMARY_CYAN) {
            activateGroveHubMode("ENG_TABLES")
        })
        row1.addView(hubTab("Encyclopedia", encyclopediaModeActive, SenviaUiChrome.PRIMARY_CYAN) {
            activateGroveHubMode("ENCYCLOPEDIA")
        })
        hub.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row2.addView(hubTab("Heritage (23)", heritageModeActive, SenviaUiChrome.ACCENT_GOLD) {
            activateGroveHubMode("HERITAGE")
        })
        row2.addView(hubTab("Dictionary ($lemmaTotal)", dictionaryModeActive, SenviaUiChrome.PRIMARY_CYAN) {
            activateGroveHubMode("DICTIONARY")
        })
        row2.addView(hubTab("Translate", translateModeActive, SenviaUiChrome.ACCENT_GOLD) {
            activateGroveHubMode("TRANSLATE")
        })
        row2.addView(hubTab("⏳ Timelines", timelinesModeActive, SenviaUiChrome.ACCENT_GOLD) {
            activateGroveHubMode("TIMELINES")
        })
        hub.addView(row2)
    }

    private fun rebuildFilterChips() {
        filterRow.removeAllViews()
        val inAxiomsOrDbMode = !heritageModeActive && !locusLibraryModeActive && !encyclopediaModeActive && !engTablesModeActive && !dictionaryModeActive && !translateModeActive
        filterRow.visibility = if (inAxiomsOrDbMode) View.VISIBLE else View.GONE
        if (!inAxiomsOrDbMode) return
        val filters: List<Pair<String, GroveObjectType?>> = listOf(
            "All (18k + DB)" to null,
            "18k Axioms" to GroveObjectType.AXIOM,
            "Documents" to GroveObjectType.DOCUMENT,
            "Ambience" to GroveObjectType.AMBIENCE,
            "Environment" to GroveObjectType.ENVIRONMENT,
            "Scrolls" to GroveObjectType.SCROLL,
            "Concepts" to GroveObjectType.CONCEPT,
            "Protocols" to GroveObjectType.PROTOCOL,
        )
        for ((lbl, fType) in filters) {
            val active = activeTypeFilter == fType
            filterRow.addView(
                pillBtn(
                    label = lbl,
                    borderCol = if (active) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                    selected = active,
                ) {
                    heritageModeActive = false
                    locusLibraryModeActive = false
                    encyclopediaModeActive = false
                    engTablesModeActive = false
                    dictionaryModeActive = false
                    translateModeActive = false
                    activeTypeFilter = fType
                    axiomsPageIndex = 0
                    refreshContent()
                }
            )
        }
    }

    private fun refreshContent() {
        val (workTotal, nodeTotal, lemmaTotal) = GroveLocusRepository.libraryTotals(this)
        rebuildPrimaryHubBar(workTotal, lemmaTotal)
        rebuildFilterChips()
        listColumn.removeAllViews()

        if (::searchBoxRef.isInitialized) {
            searchBoxRef.hint = when {
                locusLibraryModeActive -> "Search $workTotal Canonical Library Books & $nodeTotal Loci (Bible, Newton Latin, Greek, Chinese, Science)..."
                engTablesModeActive -> "Filter Engineering & Materials Tables (Steel, 7075, Ti-6Al-4V, PEEK, Fluids, Beams, ISO Torque, AWG)..."
                encyclopediaModeActive -> "Search 9-Volume Grove Encyclopedia (72 Articles & 64 First-Principles Physics Axioms)..."
                dictionaryModeActive -> "Lookup any word for Phonetic Spelling (/IPA/ • [Respelling]), morphology & gloss..."
                translateModeActive -> "Search Library to load a passage into Offline Translate Studio..."
                heritageModeActive -> "Search 23 Unabridged POTOS Heritage Documents & Scripts..."
                timelinesModeActive -> "Search Predicate Timelines & Composite Contexts (Talos, Glass, Chemistry, Aesop, Backyard)..."
                else -> "Search all 18,000 Axioms (MATH/MECH/FLUID/THERM/EMAG/QREL), Scrolls & Documents..."
            }
            searchBoxRef.visibility = if (translateModeActive) View.GONE else View.VISIBLE
        }

        val grove = SenviaWorkspaceRoot.get(this).grove
        val st = runCatching { grove.status() }.getOrElse { err ->
            GroveStatus(GroveState.QUARANTINED, null, diagnostic = err.message)
        }

        val diagNote = st.diagnostic ?: GroveLocusRepository.lastBootstrapDiagnostic
        statusHeader.text = "LIBRARY ${SenviaAppVersion.bannerTag(this)} • $workTotal WORKS ($nodeTotal LOCI) • 18,000 AXIOMS • ${GroveEngineeringAndMaterialsTables.ENTRIES.size} ENG TABLES • DICT ($lemmaTotal) • DB=${st.objectCount ?: 0}" +
            (diagNote?.let { "\n$it" } ?: "")

        if (timelinesModeActive) {
            GrovePredicateTimelinesAndFoundations.renderTimelinesAndCompositeSection(
                activity = this,
                container = listColumn,
                query = currentSearch,
                selectedDomain = selectedTimelineDomain,
                onSelectDomain = { dom -> selectedTimelineDomain = dom; refreshContent() },
            )
            return
        }
        if (locusLibraryModeActive) {
            renderCanonicalLocusLibrarySection()
            return
        }
        if (engTablesModeActive) {
            renderEngineeringTablesSection()
            return
        }
        if (encyclopediaModeActive) {
            renderGroveEncyclopediaHubSection()
            return
        }
        if (dictionaryModeActive) {
            renderLexiconDictionarySection()
            return
        }
        if (translateModeActive) {
            renderOfflineTranslateStudioSection()
            return
        }
        if (heritageModeActive) {
            renderHeritageLibrarySection()
            return
        }

        val pending = runCatching { grove.listPendingProposals() }.getOrElse { emptyList() }
        if (pending.isNotEmpty() || activeTypeFilter == null) {
            listColumn.addView(sectionHeader("PENDING AI PROPOSALS (${pending.size})"))
            if (pending.isEmpty()) {
                listColumn.addView(infoLine("No pending proposals. WebUI & AI outputs stage here (N !=> K) before promotion."))
            } else {
                for (p in pending) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(
                            fillColor = 0xEE142327.toInt(),
                            strokeColor = SenviaUiChrome.ACCENT_GOLD,
                            radiusPx = 18f,
                            strokeWidthPx = 1,
                        )
                        setPadding(18, 16, 18, 14)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { setMargins(0, 6, 0, 6) }
                    }
                    val preDim = GroveCab01Gate.evaluateEquationDimensions(p.symbolicRepr)
                    card.addView(
                        TextView(this).apply {
                            typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                            textSize = 12f
                            setTextColor(SenviaUiChrome.ACCENT_GOLD)
                            text = "[${p.status.name}] ${p.proposedTitle} (${p.proposedType.name})\n" +
                                "Generator: ${p.provenance.engine}/${p.provenance.model} • ${p.id.value}" +
                                (p.symbolicRepr?.let { "\nEq: $it\n7-D SI Pre-Audit: ${preDim.witness}" } ?: "") +
                                "\n\n${p.bodyText}"
                        }
                    )
                    val btnRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.END
                        setPadding(0, 10, 0, 0)
                    }
                    btnRow.addView(pillBtn("Accept -> ACCEPTED_K", SenviaUiChrome.PRIMARY_CYAN) {
                        runCatching {
                            val newId = grove.acceptProposal(p.id)
                            Toast.makeText(this, "Promoted ${newId.value}", Toast.LENGTH_SHORT).show()
                        }.onFailure { e ->
                            Toast.makeText(this, "Accept failed: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                        refreshContent()
                    })
                    btnRow.addView(pillBtn("Reject", SenviaUiChrome.MUTED_SLATE) {
                        runCatching { grove.rejectProposal(p.id, "Rejected in Grove UI") }
                        refreshContent()
                    })
                    card.addView(btnRow)
                    listColumn.addView(card)
                }
            }
        }

        if (!autoSeededAxiomHierarchyOnce) {
            autoSeededAxiomHierarchyOnce = true
            val existingAxiomCnt = runCatching {
                grove.search(GroveQuery(text = "", typeFilter = GroveObjectType.AXIOM, limit = 220)).size
            }.getOrDefault(0)
            if (existingAxiomCnt < GroveAxiomCatalog.CORE_PACK.size) {
                runCatching { grove.buildEngineeringPhysicsPack() }
            }
        }

        val rawAccepted = runCatching {
            grove.search(GroveQuery(text = currentSearch, typeFilter = activeTypeFilter, limit = 320))
        }.getOrElse { emptyList() }

        val tierScroll = if (activeTypeFilter == null || activeTypeFilter == GroveObjectType.AXIOM) {
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, 4, 0, 8)
            }
        } else null
        if (tierScroll != null) {
            val tierRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (tier in GroveFirstPrinciplesEncyclopedia.CurriculumTier.values()) {
                val tSel = selectedAxiomTier == tier
                val chipTxt = if (tier == GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL) "All Tiers (18,000)" else tier.chipLabel
                tierRow.addView(
                    pillBtn(
                        chipTxt,
                        if (tSel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                        selected = tSel,
                    ) {
                        selectedAxiomTier = tier
                        axiomsPageIndex = 0
                        if (tier != GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL) {
                            activeTypeFilter = GroveObjectType.AXIOM
                        }
                        refreshContent()
                    }
                )
            }
            tierScroll.addView(tierRow)
            listColumn.addView(tierScroll)
        }

        // Full 18,000-Axiom Compiled Corpus Browser + Custom/Accepted DB Axioms (zero < 400 cap!)
        if (activeTypeFilter == null || activeTypeFilter == GroveObjectType.AXIOM) {
            val dbCustomAxioms = rawAccepted
                .filter { it.type == GroveObjectType.AXIOM }
                .map {
                    GroveAxiomCatalog.AxiomSpec(
                        id = it.id.value,
                        title = it.title,
                        domain = it.domain,
                        symbolicRepr = it.symbolicRepr ?: "",
                        bodyText = it.bodyText,
                    )
                }
            val corpusPage = GroveAxiom18kPackageEngine.query18000Axioms(
                query = currentSearch,
                tier = selectedAxiomTier,
                pageIndex = axiomsPageIndex,
                pageSize = 50,
                extraCustomAxioms = dbCustomAxioms,
            )
            axiomsPageIndex = corpusPage.pageIndex
            val pageStart = if (corpusPage.matchedCount == 0) 0 else corpusPage.pageIndex * 50 + 1
            val pageEnd = (corpusPage.pageIndex * 50 + corpusPage.items.size).coerceAtMost(corpusPage.matchedCount)

            val pagerCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF0A2025.toInt(), SenviaUiChrome.ACCENT_GOLD, 16f, 1)
                setPadding(14, 10, 14, 10)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 4, 0, 8) }
            }
            pagerCard.addView(TextView(this).apply {
                typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                textSize = 11.2f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "18,000-AXIOM CORPUS • Showing $pageStart–$pageEnd of ${corpusPage.matchedCount} matched (${corpusPage.totalCorpusSize} total • Page ${corpusPage.pageIndex + 1}/${corpusPage.totalPages})"
            })
            val pagerRow = SenviaWrapFlowLayout(this, 6f, 6f).apply { setPadding(0, 6, 0, 0) }
            pagerRow.addView(pillBtn("◀ Prev 50", if (corpusPage.pageIndex > 0) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.MUTED_SLATE) {
                if (axiomsPageIndex > 0) {
                    axiomsPageIndex--
                    mainScrollRef?.scrollTo(0, 0)
                    refreshContent()
                }
            })
            pagerRow.addView(pillBtn("Next 50 ▶", if (corpusPage.pageIndex + 1 < corpusPage.totalPages) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.MUTED_SLATE) {
                if (axiomsPageIndex + 1 < corpusPage.totalPages) {
                    axiomsPageIndex++
                    mainScrollRef?.scrollTo(0, 0)
                    refreshContent()
                }
            })
            pagerRow.addView(pillBtn("Jump Page...", SenviaUiChrome.ACCENT_GOLD) {
                val pageInput = EditText(this).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    hint = "1 .. ${corpusPage.totalPages}"
                    setText("${corpusPage.pageIndex + 1}")
                }
                AlertDialog.Builder(this)
                    .setTitle("Jump to Axiom Page (1–${corpusPage.totalPages})")
                    .setView(pageInput)
                    .setPositiveButton("Go") { _, _ ->
                        val p1 = pageInput.text?.toString()?.trim()?.toIntOrNull() ?: 1
                        axiomsPageIndex = (p1 - 1).coerceIn(0, corpusPage.totalPages - 1)
                        mainScrollRef?.scrollTo(0, 0)
                        refreshContent()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
            pagerRow.addView(pillBtn("Sync 18k -> SQLite DB", SenviaUiChrome.PRIMARY_CYAN) {
                Thread {
                    val inserted = runCatching {
                        GroveAxiom18kPackageEngine.batchIngestIntoGrove(grove, GroveAxiom18kPackageEngine.cached18000Corpus)
                    }.getOrDefault(0)
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#sync18k") {
                        Toast.makeText(this, "Synced $inserted axioms into cortex.db!", Toast.LENGTH_SHORT).show()
                        refreshContent()
                    }
                }.start()
            })
            val activeLangCode = com.senvia.workspace.config.SenviaLocaleManager.activeLanguageCode(this).let {
                if (it == com.senvia.workspace.config.SenviaLocaleManager.LANG_AUTO) "en" else it
            }
            pagerRow.addView(pillBtn("⚖ 36 Proofs & Open Refs", SenviaUiChrome.ACCENT_GOLD) {
                val laws = GroveAxiomOrderAndProofs.CANONICAL_LAWS_WITH_PROOFS
                val items = laws.map { e ->
                    "[${e.opClass.code}] ${e.title}\n${e.formula}"
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(GroveAxiomOrderAndProofs.localizedUiTerm(activeLangCode, "ordered_axioms"))
                    .setItems(items) { _, which ->
                        val picked = laws[which]
                        AlertDialog.Builder(this)
                            .setTitle(picked.title)
                            .setMessage(GroveAxiomOrderAndProofs.formatLocalizedLawCard(activeLangCode, picked))
                            .setPositiveButton("Translate") { _, _ ->
                                translateSourceText = "${picked.title}. ${picked.formula}. ${picked.proofSketch}"
                                translateSrcLang = "en"
                                translateAttachedNodeId = null
                                translateAttachedLabel = picked.title
                                activateGroveHubMode("TRANSLATE")
                            }
                            .setNegativeButton("Close", null)
                            .show()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            })
            pagerCard.addView(pagerRow)
            // 8 Operational Order Summary Chips (Pedagogical 01..08 ordering across 18,000+ axioms)
            val opStrip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(0, 6, 0, 0) }
            val opRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val opCounts = GroveAxiomOrderAndProofs.orderedOperationalCounts(GroveAxiom18kPackageEngine.cached18000Corpus)
            for ((op, cnt) in opCounts) {
                opRow.addView(pillBtn("${GroveAxiomOrderAndProofs.localizedOpClassName(activeLangCode, op)} ($cnt)", SenviaUiChrome.BORDER_TEAL) {
                    val orderedPage = GroveAxiomOrderAndProofs.queryOrderedAxioms(
                        opClass = op,
                        query = currentSearch,
                        pageIndex = 0,
                        pageSize = 30,
                    )
                    val msg = orderedPage.items.take(8).joinToString("\n\n") { a ->
                        "${a.title}\n  ${a.symbolicRepr}"
                    }
                    AlertDialog.Builder(this)
                        .setTitle("${GroveAxiomOrderAndProofs.localizedOpClassName(activeLangCode, op)} — ${orderedPage.matchedCount} Axioms")
                        .setMessage("${op.operationsSummary}\n\n$msg")
                        .setNegativeButton("Close", null)
                        .show()
                })
            }
            opStrip.addView(opRow)
            pagerCard.addView(opStrip)
            listColumn.addView(pagerCard)

            val dbById = rawAccepted.associateBy { it.id.value }
            for (ax in corpusPage.items) {
                val dbObj = dbById[ax.id]
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        fillColor = SenviaUiChrome.CARD_TOP,
                        strokeColor = SenviaUiChrome.ACCENT_GOLD,
                        radiusPx = 16f,
                        strokeWidthPx = 1,
                    )
                    setPadding(16, 12, 16, 12)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { setMargins(0, 4, 0, 4) }
                    setOnClickListener {
                        if (dbObj != null) showObjectInspector(dbObj) else showCompiledAxiomInspector(ax)
                    }
                }
                card.addView(TextView(this).apply {
                    typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                    textSize = 12.0f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "[AXIOM] ${ax.title}"
                })
                card.addView(TextView(this).apply {
                    typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                    textSize = 10.8f
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setPadding(0, 3, 0, 3)
                    text = "${ax.id} • ${ax.domain}" + if (ax.symbolicRepr.isNotBlank()) "\nEq: ${ax.symbolicRepr}" else ""
                })
                card.addView(TextView(this).apply {
                    typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                    textSize = 11.0f
                    setLineSpacing(2f, 1.1f)
                    setTextColor(0xFFB8DCE0.toInt())
                    maxLines = 4
                    ellipsize = TextUtils.TruncateAt.END
                    text = ax.bodyText
                })
                listColumn.addView(card)
            }
        }

        val accepted = rawAccepted
            .filter { obj ->
                if (activeTypeFilter == null && obj.type == GroveObjectType.AXIOM) {
                    false // already rendered inside the full paginated 18,000-axiom browser above
                } else if (activeTypeFilter == GroveObjectType.AXIOM) {
                    false
                } else if (selectedAxiomTier == GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL || obj.type != GroveObjectType.AXIOM) {
                    true
                } else {
                    selectedAxiomTier.matchesDomain(obj.domain)
                }
            }
            .sortedWith(
                compareBy<GroveObject> { obj ->
                    when {
                        obj.id.value.startsWith("axiom:found-") -> 0
                        obj.type == GroveObjectType.AXIOM -> 1
                        else -> 2
                    }
                }.thenBy { it.id.value }
            )

        val hdrTitle = if (activeTypeFilter == GroveObjectType.AXIOM) {
            ""
        } else if (activeTypeFilter != null) {
            "${activeTypeFilter?.name} DATABASE (${accepted.size})"
        } else {
            "NON-AXIOM GROVE RECORDS (${accepted.size})"
        }
        if (hdrTitle.isNotEmpty() && accepted.isNotEmpty()) {
            listColumn.addView(sectionHeader(hdrTitle))
        }

        for (obj in accepted) {
            val isAxiom = obj.type == GroveObjectType.AXIOM
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    fillColor = SenviaUiChrome.CARD_TOP,
                    strokeColor = if (isAxiom) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    radiusPx = 18f,
                    strokeWidthPx = 1,
                )
                setPadding(18, 14, 18, 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 5, 0, 5) }
                setOnClickListener { showObjectInspector(obj) }
            }
            card.addView(
                TextView(this).apply {
                    typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                    textSize = 12.5f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "[${obj.type.name}] ${obj.title}"
                }
            )
            card.addView(
                TextView(this).apply {
                    typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                    textSize = 11f
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setPadding(0, 4, 0, 4)
                    text = "${obj.id.value} • ${obj.domain} • ${obj.provenance.kindWire}" +
                        (obj.symbolicRepr?.let { "\nEq: $it" } ?: "")
                }
            )
            val tileKey = "obj:${obj.id.value}"
            val isTileExpanded = tileKey in expandedTileIds
            val needsExpandToggle = obj.bodyText.length > 210 || obj.bodyText.count { it == '\n' } >= 5
            card.addView(
                TextView(this).apply {
                    typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
                    textSize = 11.5f
                    setLineSpacing(3f, 1.12f)
                    setTextColor(0xFFB8DCE0.toInt())
                    if (!isTileExpanded) {
                        maxLines = 7
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    text = obj.bodyText
                }
            )
            if (needsExpandToggle) {
                val actionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 8, 0, 0)
                }
                actionRow.addView(pillBtn(if (isTileExpanded) "▴ Collapse Text" else "▾ Expand Full Text", SenviaUiChrome.PRIMARY_CYAN, selected = isTileExpanded) {
                    if (isTileExpanded) expandedTileIds.remove(tileKey) else expandedTileIds.add(tileKey)
                    refreshContent()
                })
                actionRow.addView(pillBtn("Inspect / Edit", SenviaUiChrome.BORDER_TEAL) {
                    showObjectInspector(obj)
                })
                card.addView(actionRow)
            }
            listColumn.addView(card)
        }
    }

    private fun renderHeritageLibrarySection() {
        val tf = SenviaPreferences.activeTypeface(this)
        val allRecords = PotosHeritageGovernance.loadRegistry(this)
        val rawQuery = currentSearch.trim()
        val needle = rawQuery.lowercase(Locale.ROOT)
        if (rawQuery.length >= 2 && cachedCorpusSearchQuery != rawQuery) {
            val gen = corpusSearchGen.incrementAndGet()
            val appCtx = applicationContext
            heritageIoExecutor.execute {
                val hits = PotosHeritageDocumentReader.searchAcrossPermittedCorpus(appCtx, rawQuery)
                if (corpusSearchGen.get() == gen) {
                    cachedCorpusSearchQuery = rawQuery
                    cachedCorpusSearchHits = hits
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#corpusSearch") {
                        if (heritageModeActive && currentSearch.trim() == rawQuery) {
                            refreshContent()
                        }
                    }
                }
            }
        } else if (rawQuery.length < 2) {
            cachedCorpusSearchQuery = ""
            cachedCorpusSearchHits = emptyMap()
        }
        val activeHitsMap = if (cachedCorpusSearchQuery == rawQuery) cachedCorpusSearchHits else emptyMap()
        val filtered = if (needle.isEmpty()) {
            allRecords
        } else {
            allRecords.filter { r ->
                activeHitsMap.containsKey(r.artifactId) ||
                    needle in r.title.lowercase(Locale.ROOT) ||
                    needle in r.preferredCommunityName.lowercase(Locale.ROOT) ||
                    needle in r.umbrellaCategory.lowercase(Locale.ROOT) ||
                    needle in r.traditionOrPeople.lowercase(Locale.ROOT) ||
                    needle in r.originalLanguage.lowercase(Locale.ROOT) ||
                    needle in r.originalScript.lowercase(Locale.ROOT) ||
                    needle in r.consentStatus.name.lowercase(Locale.ROOT) ||
                    (PotosHeritageGovernance.canExposeContent(r) && needle in r.originalWitnessText.lowercase(Locale.ROOT))
            }
        }

        // Constitutional Ethics Banner Card (Preservation Ethics BEFORE the Corpus)
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF10282E.toInt(), SenviaUiChrome.ACCENT_GOLD, 18f, 2)
            setPadding(18, 14, 18, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, 4, 0, 10) }
        }
        banner.addView(TextView(this).apply {
            typeface = tf
            textSize = 12.5f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "POTOS CULTURAL HERITAGE COVENANT // ${PotosHeritageGovernance.CONSTITUTIONAL_MOTTO}"
        })
        banner.addView(TextView(this).apply {
            typeface = tf
            textSize = 10.8f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, 6, 0, 8)
            text = "Preservation does not confer ownership. Legal rights and cultural authority are tracked independently (CARE Principles • UNESCO FPIC • Local Contexts TK/BC). " +
                "UNKNOWN consent NEVER means OPEN; community-restricted sacred records preserve existence & provenance with content = NOT STORED; " +
                "cross-cultural hypotheses carry [COMPARATIVE INTERPRETATION]."
        })
        val bannerScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val bannerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bannerRow.addView(pillBtn("Read Full Covenant", SenviaUiChrome.ACCENT_GOLD) {
            SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_HERITAGE_COVENANT)
        })
        bannerRow.addView(pillBtn("Sources Index (23)", SenviaUiChrome.PRIMARY_CYAN) {
            SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_HERITAGE_SOURCES)
        })
        bannerRow.addView(pillBtn("Stage Sources -> Files", SenviaUiChrome.PRIMARY_CYAN) {
            Toast.makeText(this, "Staging 23 unabridged full documents to workspace…", Toast.LENGTH_SHORT).show()
            val appCtx = applicationContext
            heritageIoExecutor.execute {
                val staged = PotosHeritageGovernance.stagePermittedSourcesToWorkspace(appCtx)
                val extDir = PotosHeritageGovernance.userHeritageSourcesDir()
                val targetDir = if (extDir.isDirectory && extDir.canRead()) extDir else PotosHeritageGovernance.internalHeritageSourcesDir(appCtx)
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#stageSources") {
                    Toast.makeText(this, "Staged $staged unabridged full documents to ${targetDir.absolutePath}", Toast.LENGTH_LONG).show()
                    SenviaNavigation.switchToTab(this, SenviaFilesActivity::class.java) { intent ->
                        intent.putExtra(SenviaFilesActivity.EXTRA_BROWSE_ABS_PATH, targetDir.absolutePath)
                    }
                }
            }
        })
        bannerRow.addView(pillBtn("Sync ${allRecords.size} Records -> Grove ACCEPTED_K", SenviaUiChrome.PRIMARY_CYAN) {
            Toast.makeText(this, "Indexing 23 full documents & chapters into Grove FTS4…", Toast.LENGTH_SHORT).show()
            val appCtx = applicationContext
            heritageIoExecutor.execute {
                val n = PotosHeritageGovernance.syncHeritageLibraryToGrove(appCtx)
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#syncHeritage") {
                    Toast.makeText(this, "Synced $n governed Heritage records & all chapter scrolls into Grove ACCEPTED_K!", Toast.LENGTH_LONG).show()
                    refreshContent()
                }
            }
        })
        bannerRow.addView(pillBtn("Credits", SenviaUiChrome.BORDER_TEAL) {
            SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_CREDITS)
        })
        bannerScroll.addView(bannerRow)
        banner.addView(bannerScroll)
        listColumn.addView(banner)

        val groups: List<Pair<String, List<PotosHeritageGovernance.HeritageArtifactRecord>>> = listOf(
            "FOUNDATIONAL / RECOVERED LINEAGES" to filtered.filter { it.lineageTier == PotosHeritageGovernance.LineageTier.FOUNDATIONAL },
            "ADDITIONAL HERITAGE LINEAGES & ANCIENT EGYPTIAN WITNESSES" to filtered.filter { it.lineageTier == PotosHeritageGovernance.LineageTier.EXPANDED },
            "NON-CONFLATING NAVIGATION UMBRELLAS (BRANCH INTO SPECIFIC PEOPLES)" to filtered.filter { it.lineageTier == PotosHeritageGovernance.LineageTier.NAVIGATION_UMBRELLA },
            "COMPARATIVE EPISTEMIC LAYER (AI HUMILITY PROTOCOL)" to filtered.filter { it.lineageTier == PotosHeritageGovernance.LineageTier.COMPARATIVE_STUDY },
        )

        for ((groupTitle, items) in groups) {
            if (items.isEmpty()) continue
            listColumn.addView(sectionHeader("$groupTitle (${items.size})"))
            for (rec in items) {
                listColumn.addView(buildHeritageCard(rec, tf, activeHitsMap[rec.artifactId]))
            }
        }
    }

    private fun buildHeritageCard(
        rec: PotosHeritageGovernance.HeritageArtifactRecord,
        tf: android.graphics.Typeface,
        corpusHit: PotosHeritageDocumentReader.CorpusSearchMatch? = null,
    ): LinearLayout {
        val exposes = PotosHeritageGovernance.canExposeContent(rec)
        val hasFullDoc = PotosHeritageGovernance.hasBundledSourceDossier(rec)
        val stroke = when {
            rec.epistemicLayer == PotosHeritageGovernance.EpistemicLayer.COMPARATIVE_INTERPRETATION -> Color.parseColor("#F59E0B")
            rec.isNavigationUmbrellaOnly -> SenviaUiChrome.PRIMARY_CYAN
            exposes -> SenviaUiChrome.ACCENT_GOLD
            else -> SenviaUiChrome.BORDER_TEAL
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, stroke, 18f, 1)
            setPadding(18, 14, 18, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, 5, 0, 5) }
            setOnClickListener {
                if (hasFullDoc) {
                    showFullHeritageSourceReaderDialog(rec, initialSectionIndex = corpusHit?.sectionIndex ?: 0)
                } else {
                    showHeritageInspectorDialog(rec)
                }
            }
        }

        val roleTag = when {
            rec.isNavigationUmbrellaOnly -> "UMBRELLA ONLY"
            rec.epistemicLayer == PotosHeritageGovernance.EpistemicLayer.COMPARATIVE_INTERPRETATION -> "COMPARATIVE INTERPRETATION"
            else -> rec.epistemicLayer.name
        }
        card.addView(TextView(this).apply {
            typeface = tf
            textSize = 12.3f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "[$roleTag • ${rec.consentStatus.name}] ${rec.preferredCommunityName.ifBlank { rec.title }}"
        })

        card.addView(TextView(this).apply {
            typeface = tf
            textSize = 10.6f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, 4, 0, 4)
            val srcBadge = if (hasFullDoc) " • [FULL DOCUMENT]" else ""
            text = "${rec.umbrellaCategory} • ${rec.originalLanguage} (${rec.originalScript}) • ${rec.witnessVersion}$srcBadge"
        })

        val previewText = when {
            rec.isNavigationUmbrellaOnly -> "Navigation Umbrella: ${rec.contextAnswers.whatIsThis}"
            exposes -> rec.originalWitnessText
            else -> "content = NOT STORED — ${rec.notStoredReason.ifBlank { rec.consentStatus.summary }}"
        }
        val hTileKey = "her:${rec.artifactId}"
        val hExpanded = hTileKey in expandedTileIds
        card.addView(TextView(this).apply {
            typeface = tf
            textSize = 11.5f
            setLineSpacing(3.5f, 1.14f)
            setTextColor(if (exposes) 0xFFD9F3F5.toInt() else SenviaUiChrome.MUTED_SLATE)
            if (!hExpanded) {
                maxLines = 6
                ellipsize = TextUtils.TruncateAt.END
            }
            this.setTextDirection(if (rec.isRtlScript && exposes) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR)
            text = previewText
        })

        if (corpusHit != null) {
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.8f
                setLineSpacing(2.5f, 1.10f)
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(0, 6, 0, 2)
                if (!hExpanded) {
                    maxLines = 5
                    ellipsize = TextUtils.TruncateAt.END
                }
                text = "Match in ${corpusHit.sectionTitle} (${corpusHit.totalMatchesInDoc} hits): ${corpusHit.snippet}"
            })
        }

        val quickRow = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 8, 0, 0)
        }
        val quickInner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (hasFullDoc) {
            val btnLabel = if (corpusHit != null) "Open at Match (${corpusHit.totalMatchesInDoc})" else "Read Full Document"
            quickInner.addView(pillBtn(btnLabel, SenviaUiChrome.ACCENT_GOLD) {
                showFullHeritageSourceReaderDialog(rec, initialSectionIndex = corpusHit?.sectionIndex ?: 0)
            })
            quickInner.addView(pillBtn("Open in Files Editor", SenviaUiChrome.PRIMARY_CYAN) {
                openHeritageSourceInFilesEditor(rec)
            })
        }
        if (previewText.length > 180) {
            val hTileKey2 = "her:${rec.artifactId}"
            val isExp2 = hTileKey2 in expandedTileIds
            quickInner.addView(pillBtn(if (isExp2) "▴ Collapse" else "▾ Full Preview", SenviaUiChrome.PRIMARY_CYAN, selected = isExp2) {
                if (isExp2) expandedTileIds.remove(hTileKey2) else expandedTileIds.add(hTileKey2)
                refreshContent()
            })
        }
        quickInner.addView(pillBtn("Governance & Provenance", SenviaUiChrome.BORDER_TEAL) {
            showHeritageInspectorDialog(rec)
        })
        quickRow.addView(quickInner)
        card.addView(quickRow)
        return card
    }

    private fun showHeritageInspectorDialog(rec: PotosHeritageGovernance.HeritageArtifactRecord) {
        val tf = SenviaPreferences.activeTypeface(this)
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 20, 30, 16)
        }

        val bodyTv = TextView(this).apply {
            typeface = tf
            textSize = 11.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setTextIsSelectable(true)
            text = PotosHeritageGovernance.renderFormattedWitnessCard(rec)
        }
        col.addView(bodyTv)

        val actionRow = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 14, 0, 4)
        }
        val actionInner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val dlgHolder = arrayOfNulls<AlertDialog>(1)

        if (PotosHeritageGovernance.hasBundledSourceDossier(rec)) {
            actionInner.addView(pillBtn("Read Full Source Text", SenviaUiChrome.ACCENT_GOLD) {
                dlgHolder[0]?.dismiss()
                showFullHeritageSourceReaderDialog(rec)
            })
            actionInner.addView(pillBtn("Open in Files Editor", SenviaUiChrome.PRIMARY_CYAN) {
                dlgHolder[0]?.dismiss()
                openHeritageSourceInFilesEditor(rec)
            })
        }
        actionInner.addView(pillBtn("Right of Correction", SenviaUiChrome.PRIMARY_CYAN) {
            dlgHolder[0]?.dismiss()
            showHeritageCorrectionDialog(rec)
        })
        actionInner.addView(pillBtn("Protocol / Withdraw", SenviaUiChrome.ACCENT_GOLD) {
            dlgHolder[0]?.dismiss()
            showHeritageWithdrawalDialog(rec)
        })
        if (PotosHeritageGovernance.canExposeContent(rec) && rec.epistemicLayer == PotosHeritageGovernance.EpistemicLayer.SOURCE) {
            actionInner.addView(pillBtn("+ Witness v2 (No Overwrite)", SenviaUiChrome.BORDER_TEAL) {
                dlgHolder[0]?.dismiss()
                showAppendWitnessVersionDialog(rec)
            })
        }
        actionRow.addView(actionInner)
        col.addView(actionRow)
        scroll.addView(col)

        val dlg = SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle(rec.preferredCommunityName.ifBlank { rec.title })
                .setView(scroll)
                .setPositiveButton("Close", null)
        }
        dlgHolder[0] = dlg
    }

    private fun openHeritageSourceInFilesEditor(rec: PotosHeritageGovernance.HeritageArtifactRecord) {
        if (!PotosHeritageGovernance.hasBundledSourceDossier(rec)) {
            Toast.makeText(this, "Source text blocked by consent protocol (${rec.consentStatus.name})", Toast.LENGTH_SHORT).show()
            return
        }
        val appCtx = applicationContext
        heritageIoExecutor.execute {
            val stagedFile = PotosHeritageGovernance.stageSingleSourceToFile(appCtx, rec)
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#openInFiles") {
                if (stagedFile == null) {
                    Toast.makeText(this, "Source text blocked by consent protocol (${rec.consentStatus.name})", Toast.LENGTH_SHORT).show()
                } else {
                    PotosHeritageDocumentReader.closeOverlayIfOpen(this)
                    SenviaNavigation.switchToTab(this, SenviaFilesActivity::class.java) { intent ->
                        intent.putExtra(SenviaFilesActivity.EXTRA_EDIT_FILE_PATH, stagedFile.absolutePath)
                    }
                }
            }
        }
    }

    private fun showFullHeritageSourceReaderDialog(
        rec: PotosHeritageGovernance.HeritageArtifactRecord,
        initialSectionIndex: Int = 0,
    ) {
        if (!PotosHeritageGovernance.hasBundledSourceDossier(rec)) {
            Toast.makeText(this, "No permitted textual source available (${rec.consentStatus.name})", Toast.LENGTH_SHORT).show()
            return
        }
        PotosHeritageDocumentReader.open(
            activity = this,
            record = rec,
            initialQuery = currentSearch.trim(),
            initialSectionIndex = initialSectionIndex,
            onOpenInFiles = { target -> openHeritageSourceInFilesEditor(target) },
        )
    }

    private fun showHeritageCorrectionDialog(rec: PotosHeritageGovernance.HeritageArtifactRecord) {
        val tf = SenviaPreferences.activeTypeface(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 12)
        }
        val reviewerIn = EditText(this).apply {
            hint = "Community / Custodian / Reviewer"
            setText(rec.community)
            typeface = tf; textSize = 12f
        }
        val typeIn = EditText(this).apply {
            hint = "Challenge Type (colonial_naming, attribution, mistranslation, ai_interpretation)"
            setText("preferred_community_naming")
            typeface = tf; textSize = 12f
        }
        val prefNameIn = EditText(this).apply {
            hint = "Preferred Community Name / Self-Designation"
            setText(rec.preferredCommunityName)
            typeface = tf; textSize = 12f
        }
        val noteIn = EditText(this).apply {
            hint = "Community correction rationale (retained in audit history)"
            typeface = tf; textSize = 12f; minLines = 2
        }
        form.addView(reviewerIn)
        form.addView(typeIn)
        form.addView(prefNameIn)
        form.addView(noteIn)

        AlertDialog.Builder(this)
            .setTitle("Right of Correction (Article VI)")
            .setView(form)
            .setPositiveButton("Record Correction") { _, _ ->
                val res = PotosHeritageGovernance.recordCommunityCorrection(
                    context = this,
                    artifactId = rec.artifactId,
                    communityOrReviewer = reviewerIn.text?.toString().orEmpty(),
                    challengeType = typeIn.text?.toString().orEmpty(),
                    newPreferredCommunityName = prefNameIn.text?.toString().orEmpty(),
                    note = noteIn.text?.toString().orEmpty(),
                )
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                refreshContent()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showHeritageWithdrawalDialog(rec: PotosHeritageGovernance.HeritageArtifactRecord) {
        val options = arrayOf(
            "RESTRICTED (Keep visible under restricted reuse protocol)",
            "REFERENCE_ONLY (Withhold content -> NOT STORED; preserve provenance)",
            "CONSULTATION_REQUIRED (Pause content access pending community consultation)",
            "WITHDRAWN (Withdraw content at cultural authority request; retain provenance)",
        )
        AlertDialog.Builder(this)
            .setTitle("Change Protocol / Withdraw Access (Article VII)")
            .setItems(options) { _, which ->
                val (nextConsent, nextVis, reason) = when (which) {
                    0 -> Triple(
                        PotosHeritageGovernance.ConsentState.RESTRICTED,
                        PotosHeritageGovernance.VisibilityState.RESTRICTED,
                        "Marked RESTRICTED (no redistribution or AI training)",
                    )
                    1 -> Triple(
                        PotosHeritageGovernance.ConsentState.REFERENCE_ONLY,
                        PotosHeritageGovernance.VisibilityState.REFERENCE_ONLY,
                        "Transitioned to REFERENCE_ONLY (existence & provenance retained; content NOT STORED)",
                    )
                    2 -> Triple(
                        PotosHeritageGovernance.ConsentState.CONSULTATION_REQUIRED,
                        PotosHeritageGovernance.VisibilityState.REFERENCE_ONLY,
                        "Placed under CONSULTATION_REQUIRED pending custodian review",
                    )
                    else -> Triple(
                        PotosHeritageGovernance.ConsentState.WITHDRAWN,
                        PotosHeritageGovernance.VisibilityState.REFERENCE_ONLY,
                        "Content access withdrawn at request of cultural authority",
                    )
                }
                val res = PotosHeritageGovernance.transitionProtocolOrWithdraw(
                    context = this,
                    artifactId = rec.artifactId,
                    newConsent = nextConsent,
                    newVisibility = nextVis,
                    authorityName = rec.culturalAuthority,
                    reason = reason,
                )
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                refreshContent()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAppendWitnessVersionDialog(rec: PotosHeritageGovernance.HeritageArtifactRecord) {
        val tf = SenviaPreferences.activeTypeface(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 12)
        }
        val editionIn = EditText(this).apply {
            hint = "New Witness Edition Identifier (e.g. Diplomatic-Rev-2)"
            setText("${rec.editionIdentifier}-rev2")
            typeface = tf; textSize = 12f
        }
        val bodyIn = EditText(this).apply {
            hint = "Original-language witness text (appends witness_vN; never overwrites witness_v1)"
            setText(rec.originalWitnessText)
            typeface = tf; textSize = 12f; minLines = 3
        }
        val noteIn = EditText(this).apply {
            hint = "Provenance note connecting this witness to ${rec.witnessVersion}"
            typeface = tf; textSize = 12f
        }
        form.addView(editionIn)
        form.addView(bodyIn)
        form.addView(noteIn)

        AlertDialog.Builder(this)
            .setTitle("Append New Witness Version (Article XIII — No Overwrite)")
            .setView(form)
            .setPositiveButton("Append Witness") { _, _ ->
                val res = PotosHeritageGovernance.appendNewWitnessVersion(
                    context = this,
                    sourceArtifactId = rec.artifactId,
                    proposedLayer = PotosHeritageGovernance.EpistemicLayer.SOURCE,
                    newOriginalWitnessText = bodyIn.text?.toString().orEmpty(),
                    newEditionIdentifier = editionIn.text?.toString().orEmpty(),
                    provenanceNote = noteIn.text?.toString().orEmpty(),
                )
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
                refreshContent()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAxiomEditorDialog(existing: GroveObject?) {
        val tf = SenviaPreferences.activeTypeface(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 12)
        }

        fun field(hintText: String, initial: String, singleLine: Boolean = true): EditText =
            EditText(this).apply {
                hint = hintText
                setText(initial)
                typeface = tf
                textSize = 12.5f
                setSingleLine(singleLine)
                if (!singleLine) minLines = 3
            }

        val idInput = field("ID (optional, e.g. axiom:eng-021)", existing?.id?.value ?: "")
        if (existing != null) idInput.isEnabled = false
        val titleInput = field("Title (e.g. Bernoulli Energy Equation)", existing?.title ?: "")
        val domainInput = field("Domain (e.g. physics.fluids, eng.structural)", existing?.domain ?: "eng.physics")
        val symInput = field("Equation / Invariant (e.g. F = m * a)", existing?.symbolicRepr ?: "")
        val bodyInput = field("Physical Axiom Statement & Boundary Conditions", existing?.bodyText ?: "", singleLine = false)

        form.addView(idInput)
        form.addView(titleInput)
        form.addView(domainInput)
        form.addView(symInput)
        form.addView(bodyInput)

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "New Engineering / Physics Axiom" else "Edit ${existing.id.value}")
            .setView(form)
            .setPositiveButton("Save to ACCEPTED_K") { _, _ ->
                runCatching {
                    val saved = SenviaWorkspaceRoot.get(this).grove.upsertAxiom(
                        idRaw = idInput.text?.toString(),
                        type = existing?.type ?: GroveObjectType.AXIOM,
                        title = titleInput.text?.toString().orEmpty(),
                        domain = domainInput.text?.toString().orEmpty(),
                        symbolicRepr = symInput.text?.toString(),
                        bodyText = bodyInput.text?.toString().orEmpty(),
                    )
                    Toast.makeText(this, "Saved ${saved.id.value}", Toast.LENGTH_SHORT).show()
                    refreshContent()
                }.onFailure { err ->
                    Toast.makeText(this, "Save failed: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showObjectInspector(obj: GroveObject) {
        val grove = SenviaWorkspaceRoot.get(this).grove
        val rels = runCatching { grove.related(obj.id) }.getOrElse { emptyList() }
        val detail = buildString {
            appendLine("ID:         ${obj.id.value}")
            appendLine("Type:       ${obj.type.name}")
            appendLine("Domain:     ${obj.domain}")
            appendLine("Integrity:  ${obj.integrity.name}")
            appendLine("Provenance: ${obj.provenance.kindWire} (${obj.provenance.refWire})")
            if (!obj.symbolicRepr.isNullOrBlank()) {
                appendLine("Equation:   ${obj.symbolicRepr}")
            }
            if (rels.isNotEmpty()) {
                appendLine("Relations:  " + rels.joinToString(", ") { "${it.srcId.value}->${it.dstId.value} (${it.relType})" })
            }
            appendLine()
            append(obj.bodyText)
        }
        AlertDialog.Builder(this)
            .setTitle(obj.title)
            .setMessage(detail)
            .setPositiveButton("Edit") { _, _ -> showAxiomEditorDialog(existing = obj) }
            .setNeutralButton("Remove") { _, _ -> confirmRemoveObject(obj) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCompiledAxiomInspector(ax: GroveAxiomCatalog.AxiomSpec) {
        val cab = GroveCab01Gate.evaluateEquationDimensions(ax.symbolicRepr)
        val detail = buildString {
            appendLine("ID:         ${ax.id}")
            appendLine("Domain:     ${ax.domain}")
            if (ax.symbolicRepr.isNotBlank()) {
                appendLine("Equation:   ${ax.symbolicRepr}")
            }
            appendLine("SI / CAB01: ${cab.witness}")
            appendLine()
            append(ax.bodyText)
        }
        AlertDialog.Builder(this)
            .setTitle(ax.title)
            .setMessage(detail)
            .setPositiveButton("Copy Equation") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(ax.title, "${ax.title}\n${ax.symbolicRepr}\n${ax.bodyText}"))
                Toast.makeText(this, "Copied axiom & equation", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderEngineeringTablesSection() {
        val tf = SenviaPreferences.activeTypeface(this)
        val entries = GroveEngineeringAndMaterialsTables.searchEntries(currentSearch, selectedEngSection)
        listColumn.addView(
            sectionHeader("⚙ ENGINEERING & MATERIALS REFERENCE CHARTS (${entries.size} / ${GroveEngineeringAndMaterialsTables.ENTRIES.size} ENTRIES)")
        )

        val secRow = SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 0, 0, 8)
        }
        secRow.addView(
            pillBtn(
                "All Charts (${GroveEngineeringAndMaterialsTables.ENTRIES.size})",
                if (selectedEngSection == null) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                selected = selectedEngSection == null,
            ) {
                selectedEngSection = null
                refreshContent()
            }
        )
        secRow.addView(
            pillBtn("🌐 Full Public Works & Links (${GrovePublicDomainFullWorkCatalog.WORKS.size})", SenviaUiChrome.PRIMARY_CYAN) {
                showPublicDomainFullWorksDialog()
            }
        )
        for (sec in GroveEngineeringAndMaterialsTables.EngReferenceSection.values()) {
            val active = selectedEngSection == sec
            secRow.addView(
                pillBtn(
                    sec.shortLabel,
                    if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    selected = active,
                ) {
                    selectedEngSection = sec
                    refreshContent()
                }
            )
        }
        listColumn.addView(secRow)

        if (entries.isEmpty()) {
            listColumn.addView(infoLine("No engineering reference entries matched '${currentSearch.trim()}'. Clear the filter to browse all charts."))
            return
        }

        var lastSec: GroveEngineeringAndMaterialsTables.EngReferenceSection? = null
        for (entry in entries) {
            if (entry.section != lastSec) {
                lastSec = entry.section
                listColumn.addView(sectionHeader(entry.section.bannerTitle))
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 16f, 1)
                setPadding(16, 12, 16, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 4, 0, 4) }
                setOnClickListener { showEngReferenceDetailDialog(entry) }
            }
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 12.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "${entry.name}  •  [${entry.specCode}]"
            })
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.8f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, 4, 0, 3)
                text = entry.summaryRow
            })
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.6f
                setTextColor(0xFFB8DCE0.toInt())
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                val linkHint = if (entry.officialPublicUrl.isNotBlank()) "  •  [Official PDF/TXT Download]" else ""
                text = "Applications: ${entry.applications}$linkHint"
            })
            listColumn.addView(card)
        }
    }

    private fun showPublicDomainFullWorksDialog() {
        val tf = SenviaPreferences.activeTypeface(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 16)
        }
        for (wk in GrovePublicDomainFullWorkCatalog.WORKS) {
            val localFile = GrovePublicDomainFullWorkCatalog.localFileFor(this, wk)
            val isSaved = localFile.isFile && localFile.length() > 128L
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, if (isSaved) Color.parseColor("#34D399") else SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setPadding(16, 12, 16, 12)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 10
                }
            }
            row.addView(TextView(this).apply {
                typeface = tf; textSize = 11.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "${if (isSaved) "✓ [OFFLINE] " else "⬇ "}${wk.title}"
            })
            row.addView(TextView(this).apply {
                typeface = tf; textSize = 10.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "${wk.authority} • ${wk.license} • ${wk.formatExt.uppercase(Locale.US)}"
            })
            row.addView(TextView(this).apply {
                typeface = tf; textSize = 9.8f; setTextColor(0xFFB8DCE0.toInt())
                text = wk.summary + "\n" + wk.officialUrl
            })
            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 6, 0, 0) }
            btnRow.addView(pillBtn(if (isSaved) "📖 Read / Re-Download" else "⬇ Download Full Work", Color.parseColor("#34D399")) {
                if (isSaved && wk.formatExt.equals("txt", ignoreCase = true)) {
                    val txt = runCatching { localFile.readText(java.nio.charset.StandardCharsets.UTF_8).take(60000) }.getOrDefault("")
                    val tv = TextView(this).apply {
                        typeface = android.graphics.Typeface.MONOSPACE; textSize = 10.0f; setTextColor(SenviaUiChrome.TEXT_ICE)
                        setTextIsSelectable(true); setPadding(24, 16, 24, 16); text = txt
                    }
                    AlertDialog.Builder(this).setTitle(wk.title).setView(ScrollView(this).apply { addView(tv) }).setPositiveButton("Close", null).show()
                } else {
                    Toast.makeText(this, "Downloading ${wk.title}…", Toast.LENGTH_SHORT).show()
                    GrovePublicDomainFullWorkCatalog.downloadFullWorkToLibrary(this, wk) { _, msg ->
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            })
            btnRow.addView(pillBtn("🌐 Open Link", SenviaUiChrome.PRIMARY_CYAN) {
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(wk.officialUrl)))
                }.onFailure { Toast.makeText(this, "Cannot open URL: ${it.message}", Toast.LENGTH_SHORT).show() }
            })
            row.addView(btnRow)
            col.addView(row)
        }
        AlertDialog.Builder(this)
            .setTitle("Complete Public-Domain Works & Official Standards")
            .setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showEngReferenceDetailDialog(entry: GroveEngineeringAndMaterialsTables.EngReferenceEntry) {
        val fullMsg = buildString {
            appendLine(entry.section.bannerTitle)
            appendLine("Standard / Spec: ${entry.specCode}")
            if (entry.officialPublicUrl.isNotBlank()) appendLine("Official Source: ${entry.officialPublicUrl}")
            appendLine()
            appendLine(entry.detailsBody)
            appendLine()
            append("Typical Applications: ${entry.applications}")
        }
        val tv = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 10.4f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setTextIsSelectable(true)
            setPadding(28, 18, 28, 18)
            text = fullMsg
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Copy Table Sheet") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(entry.name, "${entry.name}\n$fullMsg"))
                Toast.makeText(this, "Copied ${entry.name} datasheet", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
        if (entry.officialPublicUrl.isNotBlank()) {
            dlg.setNeutralButton("🌐 Open Official PDF/TXT") { _, _ ->
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(entry.officialPublicUrl)))
                }.onFailure { Toast.makeText(this, "Cannot open URL: ${it.message}", Toast.LENGTH_SHORT).show() }
            }
        }
        dlg.show()
    }

    private fun confirmRemoveObject(obj: GroveObject) {
        AlertDialog.Builder(this)
            .setTitle("Remove ${obj.id.value}?")
            .setMessage("Delete '${obj.title}' from GroveObjects and clean up its user artifact?")
            .setPositiveButton("Delete") { _, _ ->
                val ok = SenviaWorkspaceRoot.get(this).grove.deleteObject(obj.id)
                Toast.makeText(this, if (ok) "Removed ${obj.id.value}" else "Not found", Toast.LENGTH_SHORT).show()
                refreshContent()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun stageSampleProposal() {
        runCatching {
            val grove = SenviaWorkspaceRoot.get(this).grove
            val pid = grove.proposeGenerated(
                GeneratedProposal(
                    proposedType = GroveObjectType.AXIOM,
                    proposedTitle = "Helmholtz Resonator Acoustic Notch Frequency",
                    domain = "eng.vibro_acoustics",
                    symbolicRepr = "f_H = (c / (2 * pi)) * sqrt(A / (V_0 * L_eq))",
                    bodyText = "Cavity volume V_0 coupled through neck cross-section A and effective length L_eq attenuates narrowband acoustic carrier energy at f_H.",
                    engine = "sentia-local",
                    model = SenviaAppVersion.bannerTag(this),
                    sourceRefs = listOf(GroveId("scroll:004")),
                )
            )
            Toast.makeText(this, "Staged ${pid.value} in Archive/Proposals/", Toast.LENGTH_SHORT).show()
            refreshContent()
        }.onFailure { err ->
            Toast.makeText(this, "Proposal error: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showCab01LedgerDialog() {
        val report = SenviaWorkspaceRoot.get(this).grove.formatCab01Report()
        AlertDialog.Builder(this)
            .setTitle("CAB-01 Audit Gate, Contradictions & .jan/LEDGER.csv")
            .setMessage(report)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun stageInvalidDimensionalProposal() {
        runCatching {
            val grove = SenviaWorkspaceRoot.get(this).grove
            val pid = grove.proposeGenerated(
                GeneratedProposal(
                    proposedType = GroveObjectType.AXIOM,
                    proposedTitle = "Unverified Momentum-Energy Hypothesis",
                    domain = "eng.mechanics",
                    symbolicRepr = "E = m * v",
                    bodyText = "Test hypothesis asserting energy equals mass times linear velocity (intentionally violates 7-D SI vector M^1 L^2 T^-2 vs M^1 L^1 T^-1).",
                    engine = "sentia-audit-test",
                    model = SenviaAppVersion.bannerTag(this),
                )
            )
            Toast.makeText(this, "Staged $pid (tap Accept to watch CAB-01 7-D SI Gate catch E = m*v!)", Toast.LENGTH_LONG).show()
            refreshContent()
        }
    }

    private fun shelfForDomain(domainCode: String, workId: String = ""): Pair<String, String> = when {
        workId.startsWith("grove.encyc.") -> "FIRST_PRINCIPLES" to "SHELF 0 • FIRST-PRINCIPLES ENCYCLOPEDIA (LOGIC -> MATH -> PHYSICS -> CHEMISTRY -> LIFE)"
        domainCode == "FORMAL" || domainCode == "LOGIC" -> "MATH_LOGIC" to "SHELF I • MATHEMATICS, GEOMETRY & SYMBOLIC LOGIC"
        domainCode == "NAT_PHIL" || domainCode == "MECH" || domainCode == "LIFE" -> "PHYS_NATURE" to "SHELF II • PHYSICS, MECHANICS, OPTICS & NATURAL SCIENCE"
        domainCode == "SACRED" || domainCode == "TALMUD" -> "SACRED_TALMUD" to "SHELF III • SACRED SCRIPTURE, WISDOM & TALMUD FOLIOS"
        else -> "LIT_HIST_ENCYC" to "SHELF IV • WORLD VERSE, CLASSICAL HISTORY & ENCYCLOPEDIA"
    }

    private fun renderCanonicalLocusLibrarySection() {
        val tf = SenviaPreferences.activeTypeface(this)
        val (workTotal, nodeTotal, lemmaTotal) = GroveLocusRepository.libraryTotals(this)
        listColumn.addView(
            sectionHeader("ORGANIZED GROVE LIBRARY ($workTotal WORKS • $nodeTotal LOCI • $lemmaTotal DICTIONARY LEMMAS)")
        )

        // 1. Curated 5-Shelf Library Collection Bar
        val shelfScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 6)
        }
        val shelfRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val shelfSpecs = listOf(
            "ALL" to "All Library Shelves ($workTotal)",
            "SACRED_TALMUD" to "📜 Bible, Wisdom & Talmud",
            "MATH_LOGIC" to "📐 Greek Math & Logic",
            "PHYS_NATURE" to "🔭 Newton Latin & Physics",
            "LIT_HIST_ENCYC" to "🌏 Chinese & World Classics",
            "FIRST_PRINCIPLES" to "★ First-Principles Encyclopedia (9)",
        )
        for ((sKey, sLbl) in shelfSpecs) {
            val sel = selectedLibraryShelf == sKey && selectedLocusDomain == null
            shelfRow.addView(
                pillBtn(sLbl, if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    selectedLibraryShelf = sKey
                    selectedLocusDomain = null
                    refreshContent()
                }
            )
        }
        shelfRow.addView(pillBtn("POTOS Heritage (23)", SenviaUiChrome.PRIMARY_CYAN) {
            activateGroveHubMode("HERITAGE")
        })
        shelfRow.addView(pillBtn("Axioms & Scrolls", SenviaUiChrome.PRIMARY_CYAN) {
            activateGroveHubMode("OBJECTS")
        })
        shelfScroll.addView(shelfRow)
        listColumn.addView(shelfScroll)

        // 2. Sort Order & Fine Domain Filter Row
        val domScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 8)
        }
        val domRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((sortKey, sortLbl) in listOf(
            "SHELF" to "Sort: Curated Shelf",
            "ERA" to "Sort: Era (BCE→CE)",
            "TITLE" to "Sort: Title A–Z",
            "LOCI" to "Sort: Most Loci",
        )) {
            val sActive = selectedLibrarySort == sortKey
            domRow.addView(pillBtn(sortLbl, if (sActive) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = sActive) {
                selectedLibrarySort = sortKey
                refreshContent()
            })
        }
        for ((dCode, dLabel) in GroveLocusRepository.DOMAIN_LABELS) {
            val sel = selectedLocusDomain == dCode
            domRow.addView(
                pillBtn(dLabel, if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    selectedLocusDomain = if (sel) null else dCode
                    refreshContent()
                }
            )
        }
        domScroll.addView(domRow)
        listColumn.addView(domScroll)

        val q = currentSearch.removePrefix("locus:").trim()
        if (q.isNotEmpty()) {
            val hits = GroveLocusRepository.searchLocusFts(this, q, selectedLocusDomain, limit = 45)
            listColumn.addView(sectionHeader("DIACRITIC-AGNOSTIC FTS5 MATCHES (${hits.size}) FOR \"$q\""))
            if (hits.isEmpty()) {
                listColumn.addView(infoLine("No matching canonical loci found for \"$q\". Try switching to [Dictionary] to parse inflected forms."))
            } else {
                for (hit in hits) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 16f, 1)
                        setPadding(16, 12, 16, 12)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = 10
                        }
                        setOnClickListener {
                            GroveLocusReaderOverlay.openNode(this@SenviaGroveActivity, hit.nodeId)
                        }
                    }
                    card.addView(TextView(this).apply {
                        typeface = tf
                        textSize = 11.6f
                        setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        text = "${hit.workTitle} — ${hit.shortRef} [${hit.langCode.uppercase(Locale.US)} • ${hit.provenance}]"
                    })
                    card.addView(TextView(this).apply {
                        typeface = tf
                        textSize = 11.2f
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        setPadding(0, 4, 0, 6)
                        text = hit.snippetText
                    })
                    val hitActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    hitActions.addView(pillBtn("Open Locus", SenviaUiChrome.ACCENT_GOLD) {
                        GroveLocusReaderOverlay.openNode(this@SenviaGroveActivity, hit.nodeId)
                    })
                    hitActions.addView(pillBtn("Translate Offline", SenviaUiChrome.PRIMARY_CYAN) {
                        openNodeInTranslateStudio(hit.nodeId)
                    })
                    card.addView(hitActions)
                    listColumn.addView(card)
                }
            }
            return
        }

        val rawWorks = GroveLocusRepository.listWorks(this, selectedLocusDomain).filter { w ->
            selectedLibraryShelf == "ALL" || shelfForDomain(w.domainCode, w.workId).first == selectedLibraryShelf
        }
        if (rawWorks.isEmpty()) {
            listColumn.addView(infoLine("No works in this filter. Tap [All Shelves] or [Repair DB] above."))
            return
        }

        val shelfRank = mapOf("FIRST_PRINCIPLES" to 0, "MATH_LOGIC" to 1, "PHYS_NATURE" to 2, "SACRED_TALMUD" to 3, "LIT_HIST_ENCYC" to 4)
        val works = when (selectedLibrarySort) {
            "ERA" -> rawWorks.sortedBy { it.eraYear ?: 9999 }
            "TITLE" -> rawWorks.sortedBy { it.canonicalTitle.lowercase(Locale.ROOT) }
            "LOCI" -> rawWorks.sortedByDescending { it.nodeCount }
            else -> rawWorks.sortedWith(
                compareBy<GroveLocusRepository.GroveWorkSummary> { shelfRank[shelfForDomain(it.domainCode, it.workId).first] ?: 9 }
                    .thenBy { if (it.workId.startsWith("grove.encyc.")) it.workId else "" }
                    .thenBy { it.eraYear ?: 9999 }
                    .thenBy { it.canonicalTitle }
            )
        }

        var currentRenderedShelf = ""
        for (w in works) {
            val (shelfKey, shelfHeading) = shelfForDomain(w.domainCode, w.workId)
            if (selectedLibrarySort == "SHELF" && shelfKey != currentRenderedShelf) {
                currentRenderedShelf = shelfKey
                val shelfCount = works.count { shelfForDomain(it.domainCode, it.workId).first == shelfKey }
                listColumn.addView(sectionHeader("$shelfHeading ($shelfCount WORKS)"))
            }

            val isExpanded = expandedWorkId == w.workId
            val eraStr = w.eraYear?.let { yr -> if (yr < 0) "${-yr} BCE" else "$yr CE" } ?: "Classical"
            val domFriendly = GroveLocusRepository.DOMAIN_LABELS[w.domainCode] ?: w.domainCode
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    SenviaUiChrome.CARD_TOP,
                    if (isExpanded) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    16f,
                    if (isExpanded) 2 else 1,
                )
                setPadding(16, 14, 16, 14)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 10
                }
            }
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 12.6f
                setLineSpacing(2.5f, 1.10f)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                text = w.canonicalTitle
            })
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.6f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, 4, 0, 2)
                text = "${w.author} • $eraStr • $domFriendly"
            })
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.1f
                setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(0, 0, 0, 8)
                text = "Script: ${w.origLang.uppercase(Locale.US)} • ${w.nodeCount} Readable Loci • ${w.formCode} • ${w.licenseTag}"
            })

            val btnScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(pillBtn("Open Reader", SenviaUiChrome.ACCENT_GOLD) {
                val first = GroveLocusRepository.listWorkReadableNodes(this, w.workId, limit = 1).firstOrNull()
                if (first != null) {
                    GroveLocusReaderOverlay.openNode(this, first.nodeId)
                }
            })
            btnRow.addView(pillBtn(if (isExpanded) "Hide Loci (${w.nodeCount})" else "Browse Loci (${w.nodeCount})", SenviaUiChrome.PRIMARY_CYAN, selected = isExpanded) {
                expandedWorkId = if (isExpanded) null else w.workId
                selectedEbPrefix = null
                selectedChapterGroup = null
                refreshContent()
            })
            btnRow.addView(pillBtn("Translate", SenviaUiChrome.ACCENT_GOLD) {
                val first = GroveLocusRepository.listWorkReadableNodes(this, w.workId, limit = 1).firstOrNull()
                if (first != null) {
                    openNodeInTranslateStudio(first.nodeId)
                }
            })
            btnRow.addView(pillBtn("Dictionary (${w.origLang.uppercase(Locale.US)})", SenviaUiChrome.BORDER_TEAL) {
                selectedDictLang = w.origLang
                activateGroveHubMode("DICTIONARY")
            })
            btnScroll.addView(btnRow)
            card.addView(btnScroll)

            if (isExpanded) {
                val prefixes = GroveLocusRepository.listAlphaPrefixes(this, w.workId)
                if (prefixes.isNotEmpty()) {
                    val pScroll = HorizontalScrollView(this).apply {
                        isHorizontalScrollBarEnabled = false
                        setPadding(0, 8, 0, 4)
                    }
                    val pRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    pRow.addView(pillBtn("ALL", if (selectedEbPrefix == null) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = selectedEbPrefix == null) {
                        selectedEbPrefix = null
                        selectedChapterGroup = null
                        refreshContent()
                    })
                    for ((pfx, cnt) in prefixes) {
                        val pSel = selectedEbPrefix == pfx
                        pRow.addView(pillBtn("$pfx ($cnt)", if (pSel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, selected = pSel) {
                            selectedEbPrefix = pfx
                            selectedChapterGroup = null
                            refreshContent()
                        })
                    }
                    pScroll.addView(pRow)
                    card.addView(pScroll)
                }

                val allNodesWithPreview = GroveLocusRepository.listWorkReadableNodesWithPreview(this, w.workId, alphaPrefix = selectedEbPrefix, limit = 340)
                val chapterGroups = allNodesWithPreview
                    .groupBy { (nd, _) -> GroveLocusRepository.extractChapterGroupLabel(nd.shortRef) }
                if (chapterGroups.size in 2..40 && allNodesWithPreview.size > 10) {
                    val cScroll = HorizontalScrollView(this).apply {
                        isHorizontalScrollBarEnabled = false
                        setPadding(0, 6, 0, 6)
                    }
                    val cRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    cRow.addView(pillBtn("All Sections (${allNodesWithPreview.size})", if (selectedChapterGroup == null) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = selectedChapterGroup == null) {
                        selectedChapterGroup = null
                        refreshContent()
                    })
                    for ((cName, cItems) in chapterGroups) {
                        val cSel = selectedChapterGroup == cName
                        cRow.addView(pillBtn("$cName (${cItems.size})", if (cSel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, selected = cSel) {
                            selectedChapterGroup = cName
                            refreshContent()
                        })
                    }
                    cScroll.addView(cRow)
                    card.addView(cScroll)
                }

                val visibleNodes = if (selectedChapterGroup != null && chapterGroups.containsKey(selectedChapterGroup)) {
                    chapterGroups[selectedChapterGroup].orEmpty()
                } else {
                    allNodesWithPreview.take(90)
                }

                for ((nd, previewLine) in visibleNodes) {
                    val figTag = if (nd.hasFigure) " • [Vector SVG]" else ""
                    val locusTile = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(0xDD07191E.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                        setPadding(12, 9, 12, 9)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = 6
                        }
                        setOnClickListener {
                            GroveLocusReaderOverlay.openNode(this@SenviaGroveActivity, nd.nodeId)
                        }
                    }
                    val topLocusRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    topLocusRow.addView(TextView(this).apply {
                        typeface = tf
                        textSize = 11.2f
                        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        text = "▸ ${nd.shortRef} (${nd.nodeKind})$figTag"
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    topLocusRow.addView(pillBtn("Translate", SenviaUiChrome.ACCENT_GOLD) {
                        openNodeInTranslateStudio(nd.nodeId)
                    })
                    locusTile.addView(topLocusRow)
                    if (previewLine.isNotBlank()) {
                        locusTile.addView(TextView(this).apply {
                            typeface = tf
                            textSize = 10.6f
                            setLineSpacing(2f, 1.10f)
                            setTextColor(0xFFCBE8EC.toInt())
                            setPadding(0, 4, 0, 0)
                            maxLines = 3
                            ellipsize = TextUtils.TruncateAt.END
                            text = previewLine
                        })
                    }
                    card.addView(locusTile)
                }
            }

            listColumn.addView(card)
        }
    }

    /**
     * Dedicated First-Class Grove Encyclopedia Section inside `Library`:
     * Organizes all 9 Volumes (`grove.encyc.01..09`, 72 step-by-step articles), the 12-Tier Foundations-to-Frontiers
     * Axiom Curriculum (`FOUND_001..064`), and the saved **🌴 Mesoamerican Jungle Sanctuary Diorama**
     * (`MidiJungleSanctuaryBannerView`, relocated cleanly out of MIDI Studio!).
     */
    private fun renderGroveEncyclopediaHubSection() {
        val tf = SenviaPreferences.activeTypeface(this)
        val encycWorks = GroveLocusRepository.listWorks(this, null)
            .filter { it.workId.startsWith("grove.encyc.") }
            .sortedBy { it.workId }
        val totalArticles = encycWorks.sumOf { it.nodeCount }
        listColumn.addView(
            sectionHeader("🏛 GROVE ENCYCLOPEDIA (${encycWorks.size} VOLUMES • $totalArticles ARTICLES • 64 FIRST-PRINCIPLES AXIOMS)")
        )

        // 1. Saved Mesoamerican Jungle Sanctuary Diorama Showcase (relocated out of MIDI Studio!)
        val dioramaBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8)
        }
        dioramaBar.addView(
            pillBtn(
                if (showSavedJungleDiorama) "🌴 Hide Mesoamerican Jungle Diorama" else "🌴 View Saved Mesoamerican Jungle Diorama",
                android.graphics.Color.parseColor("#34D399"),
                selected = showSavedJungleDiorama,
            ) {
                showSavedJungleDiorama = !showSavedJungleDiorama
                refreshContent()
            }
        )

        listColumn.addView(dioramaBar)

        if (showSavedJungleDiorama) {
            val dioramaCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, android.graphics.Color.parseColor("#34D399"), 16f, 2)
                setPadding(12, 10, 12, 12)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 10
                }
            }
            dioramaCard.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.8f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(4, 0, 4, 6)
                text = "🌴 MESOAMERICAN JUNGLE SANCTUARY DIORAMA — Stepped Temple Pyramid, Black Panther, Canopy Monkeys, Parrot, Hummingbirds & Fireflies"
            })
            dioramaCard.addView(MidiJungleSanctuaryBannerView(this))
            listColumn.addView(dioramaCard)
        }

        // 2. 12-Tier Foundations-to-Frontiers Curriculum Filter Chips
        val tierScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 8)
        }
        val tierRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (tier in GroveFirstPrinciplesEncyclopedia.CurriculumTier.values()) {
            val sel = selectedEncyclopediaTier == tier
            tierRow.addView(
                pillBtn(tier.chipLabel, if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    selectedEncyclopediaTier = tier
                    refreshContent()
                }
            )
        }
        tierScroll.addView(tierRow)
        listColumn.addView(tierScroll)

        val q = currentSearch.trim()
        val qLow = q.lowercase(Locale.US)

        // 3. 9 Structured Encyclopedia Volumes with Expandable Chapter Articles
        listColumn.addView(sectionHeader("ENCYCLOPEDIA VOLUMES I – IX (TAP ANY VOLUME TO READ ARTICLES)"))
        for (w in encycWorks) {
            if (qLow.isNotEmpty() &&
                !w.canonicalTitle.lowercase(Locale.US).contains(qLow) &&
                !w.domainCode.lowercase(Locale.US).contains(qLow)
            ) {
                val matchingLoci = GroveLocusRepository.listWorkReadableNodesWithPreview(this, w.workId, null, 24)
                    .any { (nd, prev) -> nd.shortRef.lowercase(Locale.US).contains(qLow) || prev.lowercase(Locale.US).contains(qLow) }
                if (!matchingLoci) continue
            }
            val isExpanded = expandedWorkId == w.workId
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    SenviaUiChrome.CARD_TOP,
                    if (isExpanded) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                    16f,
                    if (isExpanded) 2 else 1,
                )
                setPadding(16, 13, 16, 13)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 9
                }
            }
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 12.4f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                text = w.canonicalTitle
            })
            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.2f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, 3, 0, 7)
                text = "${w.author} • ${w.nodeCount} Articles • ${w.licenseTag}"
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(pillBtn("Open Volume Reader", SenviaUiChrome.ACCENT_GOLD) {
                val first = GroveLocusRepository.listWorkReadableNodes(this, w.workId, limit = 1).firstOrNull()
                if (first != null) GroveLocusReaderOverlay.openNode(this, first.nodeId)
            })
            row.addView(pillBtn(if (isExpanded) "Hide Articles (${w.nodeCount})" else "Browse Articles (${w.nodeCount})", SenviaUiChrome.PRIMARY_CYAN, selected = isExpanded) {
                expandedWorkId = if (isExpanded) null else w.workId
                refreshContent()
            })
            card.addView(row)

            if (isExpanded) {
                val nodes = GroveLocusRepository.listWorkReadableNodesWithPreview(this, w.workId, null, 32)
                for ((nd, preview) in nodes) {
                    if (qLow.isNotEmpty() && !nd.shortRef.lowercase(Locale.US).contains(qLow) && !preview.lowercase(Locale.US).contains(qLow)) continue
                    val artTile = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(0xDD07191E.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                        setPadding(12, 9, 12, 9)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = 6
                        }
                        setOnClickListener { GroveLocusReaderOverlay.openNode(this@SenviaGroveActivity, nd.nodeId) }
                    }
                    artTile.addView(TextView(this).apply {
                        typeface = tf
                        textSize = 11.1f
                        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        text = "▸ ${nd.shortRef}"
                    })
                    if (preview.isNotBlank()) {
                        artTile.addView(TextView(this).apply {
                            typeface = tf
                            textSize = 10.4f
                            setTextColor(0xFFCBE8EC.toInt())
                            setPadding(0, 3, 0, 0)
                            maxLines = 4
                            ellipsize = TextUtils.TruncateAt.END
                            text = preview
                        })
                    }
                    card.addView(artTile)
                }
            }
            listColumn.addView(card)
        }

        // 4. Filtered First-Principles Axioms (`FOUND_001` .. `FOUND_064`) for the selected Curriculum Tier
        val tierAxioms = GroveFirstPrinciplesEncyclopedia.FOUNDATIONAL_AXIOMS.filter { ax ->
            selectedEncyclopediaTier.matchesDomain(ax.domain) &&
                (qLow.isEmpty() ||
                    ax.title.lowercase(Locale.US).contains(qLow) ||
                    ax.symbolicRepr.lowercase(Locale.US).contains(qLow) ||
                    ax.bodyText.lowercase(Locale.US).contains(qLow))
        }
        listColumn.addView(sectionHeader("${selectedEncyclopediaTier.bannerTitle} (${tierAxioms.size} AXIOMS)"))
        for (ax in tierAxioms) {
            val axCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xEE081B21.toInt(), SenviaUiChrome.BORDER_TEAL, 14f, 1)
                setPadding(14, 11, 14, 11)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 8
                }
            }
            axCard.addView(TextView(this).apply {
                typeface = tf
                textSize = 11.4f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = ax.title
            })
            axCard.addView(TextView(this).apply {
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = 10.4f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(0, 3, 0, 3)
                text = "Equation: ${ax.symbolicRepr}"
            })
            axCard.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.5f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                text = ax.bodyText
            })
            listColumn.addView(axCard)
        }
    }

    private fun renderLexiconDictionarySection() {
        val tf = SenviaPreferences.activeTypeface(this)
        val langCounts = GroveLocusRepository.lexiconCountsByLang(this)
        val totalLemmas = langCounts.values.sum()
        listColumn.addView(
            sectionHeader("PHONETIC & MORPHOLOGICAL DICTIONARY ($totalLemmas LEMMAS • /IPA/ + [PHONETIC RESPELLING] • LSJ / L&S / BDB)")
        )

        // 1. Language / Dictionary Tradition Filter Chips
        val langScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 6)
        }
        val langRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        langRow.addView(
            pillBtn("All Scripts ($totalLemmas)", if (selectedDictLang == null) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = selectedDictLang == null) {
                selectedDictLang = null
                refreshContent()
            }
        )
        for ((lCode, lLabel) in GroveLocusRepository.LEXICON_LANG_LABELS) {
            val cnt = langCounts[lCode] ?: 0
            val sel = selectedDictLang == lCode
            langRow.addView(
                pillBtn("$lLabel ($cnt)", if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    selectedDictLang = lCode
                    refreshContent()
                }
            )
        }
        langScroll.addView(langRow)
        listColumn.addView(langScroll)

        // 2. Quick 1-Tap Morphological Parse Examples (inflected & proclitic forms!)
        val sampleScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 8)
        }
        val sampleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val demoTokens = listOf(
            "ὑποτεινούσης" to "grc",
            "τετράγωνον" to "grc",
            "virumque" to "lat",
            "litora" to "lat",
            "אַשְׁרֵי" to "heb",
            "בתורתו" to "heb",
            "מֵאֵימָתַי" to "arc",
            "בתרומתן" to "arc",
            "Gleichzeitigkeit" to "deu",
            "明月" to "zho",
        )
        for ((tok, lc) in demoTokens) {
            sampleRow.addView(pillBtn("Parse: $tok", SenviaUiChrome.BORDER_TEAL) {
                selectedDictLang = lc
                currentSearch = tok
                if (::searchBoxRef.isInitialized) {
                    searchBoxRef.setText(tok)
                } else {
                    refreshContent()
                }
            })
        }
        if (currentSearch.isNotBlank()) {
            sampleRow.addView(pillBtn("Clear Search", SenviaUiChrome.ACCENT_GOLD) {
                currentSearch = ""
                if (::searchBoxRef.isInitialized) {
                    searchBoxRef.setText("")
                } else {
                    refreshContent()
                }
            })
        }
        sampleScroll.addView(sampleRow)
        listColumn.addView(sampleScroll)

        val q = currentSearch.removePrefix("dict:").trim()
        val entries = GroveLocusRepository.searchDictionary(this, q, selectedDictLang, limit = 90)

        // Open-Source / Free-License Dictionary Lookup Bar (Wiktionary CC BY-SA 4.0 + Free Dictionary API CC BY-SA)
        if (q.isNotEmpty()) {
            val openDictRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 2, 0, 6)
            }
            openDictRow.addView(
                pillBtn(
                    if (openDictLookupBusy) "🌐 Querying Wiktionary / FreeDict…" else "🌐 Query Open Dictionaries (Wiktionary / FreeDict CC BY-SA)",
                    SenviaUiChrome.ACCENT_GOLD,
                    selected = true,
                ) {
                    if (openDictLookupBusy) return@pillBtn
                    openDictLookupBusy = true
                    refreshContent()
                    heritageIoExecutor.execute {
                        val found = GroveLocusRepository.lookupOpenDictionaryAndCache(this, q, selectedDictLang)
                        SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#openDictManual") {
                            openDictLookupBusy = false
                            if (found.isNotEmpty()) {
                                selectedDictLang = null
                                Toast.makeText(this, "Cached ${found.size} open-license definition(s) for \"$q\" into cortex.db!", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(this, "No online Wiktionary/FreeDict match for \"$q\" (check connection or spelling)", Toast.LENGTH_SHORT).show()
                            }
                            refreshContent()
                        }
                    }
                }
            )
            listColumn.addView(openDictRow)
        }

        val hdrTitle = if (q.isEmpty()) {
            "DICTIONARY HEADWORDS (${entries.size} SHOWN)"
        } else {
            "MORPHOLOGICAL & OPEN-DICTIONARY MATCHES (${entries.size}) FOR \"$q\""
        }
        listColumn.addView(sectionHeader(hdrTitle))

        if (entries.isEmpty()) {
            if (q.length >= 2 && !openDictLookupBusy && lastAutoQueriedOpenDictWord != q) {
                lastAutoQueriedOpenDictWord = q
                openDictLookupBusy = true
                listColumn.addView(infoLine("Querying open-license dictionaries (Wiktionary REST & Free Dictionary API — CC BY-SA) for \"$q\"…"))
                heritageIoExecutor.execute {
                    GroveLocusRepository.lookupOpenDictionaryAndCache(this, q, selectedDictLang)
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#openDictAuto") {
                        openDictLookupBusy = false
                        if (selectedDictLang != null) selectedDictLang = null
                        refreshContent()
                    }
                }
                return
            }
            listColumn.addView(infoLine("No local lemma matched \"$q\" yet. Tap [🌐 Query Open Dictionaries] above to fetch & cache Wiktionary / Free Dictionary (CC BY-SA 4.0) definitions, or tap [All Scripts]."))
            return
        }

        for (entry in entries) {
            val isRtl = entry.langCode == "heb" || entry.langCode == "arc"
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    SenviaUiChrome.CARD_TOP,
                    if (entry.matchedSurfaceNote != null) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    16f,
                    if (entry.matchedSurfaceNote != null) 2 else 1,
                )
                setPadding(16, 12, 16, 12)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 10
                }
            }

            if (!entry.matchedSurfaceNote.isNullOrBlank()) {
                card.addView(TextView(this).apply {
                    typeface = tf
                    textSize = 10.4f
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setPadding(0, 0, 0, 4)
                    text = "✦ ${entry.matchedSurfaceNote}"
                })
            }

            card.addView(TextView(this).apply {
                typeface = tf
                textSize = if (isRtl || entry.langCode == "grc" || entry.langCode == "zho") 14.5f else 13.2f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                val rootBadge = entry.rootForm?.let { " • Root/Stem: $it" }.orEmpty()
                text = "${entry.lemma}  [${entry.langCode.uppercase(Locale.US)} • ${entry.posTag} • ${entry.sourceDict}$rootBadge]"
            })

            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 11.4f
                setTextColor(android.graphics.Color.parseColor("#34D399"))
                setPadding(0, 3, 0, 2)
                text = "🔊 Phonetic: ${entry.phoneticSpelling}"
            })

            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 11.8f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, 2, 0, 4)
                text = "Gloss: ${entry.shortGloss}"
            })

            card.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.8f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                text = entry.fullEntry
            })

            if (entry.surfaceForms.isNotEmpty()) {
                val formsSummary = entry.surfaceForms.take(8).joinToString(" • ") { (surf, mCode) -> "$surf ($mCode)" }
                card.addView(TextView(this).apply {
                    typeface = tf
                    textSize = 9.8f
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    setPadding(0, 6, 0, 6)
                    text = "Indexed Forms: $formsSummary"
                })
            }

            val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actRow.addView(pillBtn("Find in Library", SenviaUiChrome.PRIMARY_CYAN) {
                selectedLocusDomain = null
                locusLibraryModeActive = true
                dictionaryModeActive = false
                translateModeActive = false
                heritageModeActive = false
                currentSearch = entry.lemmaBare
                if (::searchBoxRef.isInitialized) {
                    searchBoxRef.setText(entry.lemmaBare)
                } else {
                    refreshContent()
                }
            })
            actRow.addView(pillBtn("Translate Word", SenviaUiChrome.ACCENT_GOLD) {
                translateSourceText = entry.lemma
                translateSrcLang = entry.langCode
                translateAttachedNodeId = null
                translateAttachedLabel = "${entry.sourceDict} Headword: ${entry.lemma}"
                lastTranslationResult = null
                activateGroveHubMode("TRANSLATE")
            })
            actRow.addView(pillBtn("🔊 Pronounce", SenviaUiChrome.BORDER_TEAL) {
                SenviaSystemTts.speak(this@SenviaGroveActivity, entry.lemma, urgentFlush = true)
            })
            card.addView(actRow)
            listColumn.addView(card)
        }
    }

    private fun openNodeInTranslateStudio(nodeId: Long) {
        val bundle = GroveLocusRepository.loadNodeBundle(this, nodeId)
        if (bundle != null) {
            val primaryVar = bundle.variants.firstOrNull { it.provenance == "PRIMARY" } ?: bundle.variants.firstOrNull()
            if (primaryVar != null) {
                translateSourceText = primaryVar.bodyText
                translateSrcLang = primaryVar.langCode
                translateAttachedNodeId = nodeId
                translateAttachedLabel = "${bundle.work.canonicalTitle} — ${bundle.node.shortRef}"
                lastTranslationResult = GroveLocusRepository.translatePassageOffline(
                    context = this,
                    sourceText = primaryVar.bodyText,
                    sourceLangCode = primaryVar.langCode,
                    targetLangCode = translateTgtLang,
                    targetNllbCode = translateTgtNllb,
                    attachToNodeId = null,
                )
            }
        }
        activateGroveHubMode("TRANSLATE")
    }

    private fun renderOfflineTranslateStudioSection() {
        val tf = SenviaPreferences.activeTypeface(this)
        listColumn.addView(sectionHeader("OFFLINE TRANSLATION & MORPHOLOGICAL GLOSS BRIDGE (NLLB-200 / SENTIA / LEXICON)"))

        // 1. Engine Readiness Card
        val engineCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xEE081D22.toInt(), SenviaUiChrome.PRIMARY_CYAN, 14f, 1)
            setPadding(14, 10, 14, 10)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 10
            }
        }
        val engineStatusTv = TextView(this).apply {
            typeface = tf
            textSize = 10.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Offline Bridge: Offline Morphological Lexicon & Parallel Corpus Bridge ACTIVE (100% On-Device)"
        }
        engineCard.addView(engineStatusTv)
        heritageIoExecutor.execute {
            val probed = GroveLocusRepository.probeOfflineEngineStatus(this)
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#probeOfflineEngine") {
                engineStatusTv.text = "Offline Bridge: $probed"
            }
        }
        listColumn.addView(engineCard)

        // 2. Quick Preset Passages & Library Locus Picker
        val presetScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 8)
        }
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presetRow.addView(pillBtn("Pick Locus from Library…", SenviaUiChrome.ACCENT_GOLD) {
            showTranslateLocusPickerDialog()
        })
        val presets = listOf(
            Triple("Euclid I.47 (Greek)", "grc", "Ἐν τοῖς ὀρθογωνίοις τριγώνοις τὸ ἀπὸ τῆς τὴν ὀρθὴν γωνίαν ὑποτεινούσης πλευρᾶς τετράγωνον ἴσον ἐστὶ τοῖς ἀπὸ τῶν τὴν ὀρθὴν γωνίαν περιεχουσῶν πλευρῶν τετραγώνοις."),
            Triple("Psalm 23:1 (Hebrew)", "heb", "מִזְמוֹר לְדָוִד יְהוָה רֹעִי לֹא אֶחְסָר"),
            Triple("Berakhot 2a:1 (Aramaic)", "arc", "מֵאֵימָתַי קוֹרִין אֶת שְׁמַע בְּעַרְבִית מִשָּׁעָה שֶׁהַכֹּהֲנִים נִכְנָסִים לֶאֱכוֹל בִּתְרוּמָתָן"),
            Triple("Newton Principia Lex II (Latin)", "lat", "Mutationem motus proportionalem esse vi motrici impressae, et fieri secundum lineam rectam qua vis illa imprimitur."),
            Triple("Newton Fluxions (Latin)", "lat", "Data aequatione fluentes quotcunque quantitates involvente, fluxiones invenire; et contra, datis fluxionibus fluentes restituere."),
            Triple("Archimedes Floating I.5 (Greek)", "grc", "Τῶν στερεῶν μεγεθέων τὰ ἰσοβαρῆ τῷ ὑγρῷ ἀφεθέντα ἐς τὸ ὑγρὸν βαπτισθήσεται."),
            Triple("John 1:1 Logos (Greek)", "grc", "Ἐν ἀρχῇ ἦν ὁ λόγος, καὶ ὁ λόγος ἦν πρὸς τὸν θεόν, καὶ θεὸς ἦν ὁ λόγος."),
            Triple("Genesis 1:1–3 (Hebrew)", "heb", "בְּרֵאשִׁית בָּרָא אֱלֹהִים אֵת הַשָּׁמַיִם וְאֵת הָאָרֶץ וַיֹּאמֶר אֱלֹהִים יְהִי אוֹר וַיְהִי־אוֹר"),
            Triple("Yijing & Mojing (Chinese)", "zho", "一陰一陽之謂道。力，刑之所以奮也。上善若水，水善利萬物而不爭。"),
            Triple("Aeneid 1.1 (Latin)", "lat", "Arma virumque canō, Trōiae quī prīmus ab ōrīs Ītaliam fātō profugus Lāvīniaque vēnit lītora"),
            Triple("Einstein §9 (German)", "deu", "Ereignisse, welche in bezug auf den Bezugskörper K gleichzeitig sind, sind in bezug auf den bewegten Bezugskörper K' nicht gleichzeitig (Relativität der Gleichzeitigkeit)."),
            Triple("Li Bai (Chinese)", "zho", "牀前明月光，疑是地上霜。舉頭望明月，低頭思故鄉。"),
        )
        for ((lbl, lc, sampleTxt) in presets) {
            presetRow.addView(pillBtn(lbl, SenviaUiChrome.BORDER_TEAL) {
                translateSourceText = sampleTxt
                translateSrcLang = lc
                translateAttachedNodeId = null
                translateAttachedLabel = lbl
                lastTranslationResult = GroveLocusRepository.translatePassageOffline(
                    context = this,
                    sourceText = sampleTxt,
                    sourceLangCode = lc,
                    targetLangCode = translateTgtLang,
                    targetNllbCode = translateTgtNllb,
                )
                refreshContent()
            })
        }
        presetScroll.addView(presetRow)
        listColumn.addView(presetScroll)

        // 3. Source & Target Language Selector Chips
        val srcScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 6)
        }
        val srcRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        srcRow.addView(pillBtn("From: Auto", if (translateSrcLang == "auto") SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = translateSrcLang == "auto") {
            translateSrcLang = "auto"
            refreshContent()
        })
        for ((sIso, sNllb) in GroveLocusRepository.SOURCE_LANG_OPTIONS) {
            val sel = translateSrcLang == sIso
            srcRow.addView(pillBtn("From: ${sIso.uppercase(Locale.US)} ($sNllb)", if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                translateSrcLang = sIso
                refreshContent()
            })
        }
        srcScroll.addView(srcRow)
        listColumn.addView(srcScroll)

        val tgtScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, 8)
        }
        val tgtRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((tIso, tNllb) in GroveLocusRepository.NLLB_TARGET_OPTIONS) {
            val sel = translateTgtLang == tIso
            tgtRow.addView(pillBtn("To: ${tIso.uppercase(Locale.US)} ($tNllb)", if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                translateTgtLang = tIso
                translateTgtNllb = tNllb
                refreshContent()
            })
        }
        tgtScroll.addView(tgtRow)
        listColumn.addView(tgtScroll)

        if (!translateAttachedLabel.isNullOrBlank()) {
            listColumn.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.6f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(6, 0, 6, 6)
                text = "Passage Source: $translateAttachedLabel"
            })
        }

        // 4. Multi-line Editable Source Text Input
        val srcEdit = EditText(this).apply {
            setText(translateSourceText)
            hint = "Enter or paste Greek, Hebrew, Aramaic, Latin, German, Chinese, or English text to translate & parse offline…"
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            typeface = tf
            textSize = 13.5f
            minLines = 3
            maxLines = 7
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 16f, 1)
            setPadding(18, 14, 18, 14)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    translateSourceText = s?.toString().orEmpty()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        listColumn.addView(srcEdit)

        // 5. Execute Offline Translation & Save Buttons
        val runRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 10, 0, 10)
        }
        runRow.addView(pillBtn("Translate & Parse Morphology Offline", SenviaUiChrome.ACCENT_GOLD, selected = true) {
            val inputTxt = srcEdit.text?.toString().orEmpty().trim()
            if (inputTxt.isEmpty()) {
                Toast.makeText(this, "Enter or pick a passage first", Toast.LENGTH_SHORT).show()
                return@pillBtn
            }
            translateSourceText = inputTxt
            Toast.makeText(this, "Running offline translation & morphological parse…", Toast.LENGTH_SHORT).show()
            heritageIoExecutor.execute {
                val res = GroveLocusRepository.translatePassageOffline(
                    context = this,
                    sourceText = inputTxt,
                    sourceLangCode = translateSrcLang,
                    targetLangCode = translateTgtLang,
                    targetNllbCode = translateTgtNllb,
                    attachToNodeId = null,
                    allowOpenDictionaryWebFallback = true,
                )
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#translateDone") {
                    lastTranslationResult = res
                    refreshContent()
                }
            }
        })
        translateAttachedNodeId?.let { attachedNid ->
            runRow.addView(pillBtn("Save to Locus [INTERNAL_MT]", SenviaUiChrome.PRIMARY_CYAN) {
                val inputTxt = srcEdit.text?.toString().orEmpty().trim()
                heritageIoExecutor.execute {
                    val res = GroveLocusRepository.translatePassageOffline(
                        context = this,
                        sourceText = inputTxt,
                        sourceLangCode = translateSrcLang,
                        targetLangCode = translateTgtLang,
                        targetNllbCode = translateTgtNllb,
                        attachToNodeId = attachedNid,
                    )
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaGroveActivity#saveInternalMt") {
                        lastTranslationResult = res
                        Toast.makeText(this, "Saved [INTERNAL_MT] variant to cortex.db!", Toast.LENGTH_SHORT).show()
                        refreshContent()
                    }
                }
            })
        }
        runRow.addView(pillBtn("Clear", SenviaUiChrome.BORDER_TEAL) {
            translateSourceText = ""
            translateAttachedNodeId = null
            translateAttachedLabel = null
            lastTranslationResult = null
            refreshContent()
        })
        listColumn.addView(runRow)

        // Auto-populate initial demo translation if none run yet so user sees live output immediately!
        val shownResult = lastTranslationResult ?: if (translateSourceText.isNotBlank()) {
            GroveLocusRepository.translatePassageOffline(
                context = this,
                sourceText = translateSourceText,
                sourceLangCode = translateSrcLang,
                targetLangCode = translateTgtLang,
                targetNllbCode = translateTgtNllb,
                attachToNodeId = null,
            ).also { lastTranslationResult = it }
        } else null

        if (shownResult != null) {
            val outCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xF00B2228.toInt(), SenviaUiChrome.ACCENT_GOLD, 16f, 2)
                setPadding(16, 14, 16, 14)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 10
                }
            }
            outCard.addView(TextView(this).apply {
                typeface = tf
                textSize = 10.6f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "TRANSLATION OUTPUT // ${shownResult.sourceLang.uppercase(Locale.US)} (${shownResult.sourceNllb}) -> ${shownResult.targetLang.uppercase(Locale.US)} (${shownResult.targetNllb})\nEngine: ${shownResult.engineLabel}"
            })
            outCard.addView(TextView(this).apply {
                typeface = tf
                textSize = 12.6f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(0, 8, 0, 8)
                setTextIsSelectable(true)
                text = shownResult.translatedText
            })
            val outBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            outBtns.addView(pillBtn("Copy Translation", SenviaUiChrome.PRIMARY_CYAN) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Senvia Offline Translation", shownResult.translatedText))
                Toast.makeText(this, "Copied offline translation", Toast.LENGTH_SHORT).show()
            })
            translateAttachedNodeId?.let { nid ->
                outBtns.addView(pillBtn("Open Full Locus Reader", SenviaUiChrome.ACCENT_GOLD) {
                    GroveLocusReaderOverlay.openNode(this, nid)
                })
            }
            outCard.addView(outBtns)
            listColumn.addView(outCard)

            if (shownResult.wordByWordParses.isNotEmpty()) {
                listColumn.addView(sectionHeader("WORD-BY-WORD MORPHOLOGICAL DICTIONARY BREAKDOWN (${shownResult.wordByWordParses.size} PARSED TOKENS)"))
                for (wp in shownResult.wordByWordParses) {
                    val wpCard = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
                        setPadding(14, 10, 14, 10)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = 8
                        }
                    }
                    val procNote = wp.procliticNote?.let { " [$it + stem]" }.orEmpty()
                    wpCard.addView(TextView(this).apply {
                        typeface = tf
                        textSize = 11.8f
                        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                        text = "\"${wp.surfaceToken}\" -> ${wp.lemma} (${wp.posTag} • ${wp.morphCode})$procNote — ${wp.shortGloss}"
                    })
                    wpCard.addView(TextView(this).apply {
                        typeface = tf
                        textSize = 10.2f
                        setTextColor(SenviaUiChrome.MUTED_SLATE)
                        setPadding(0, 3, 0, 0)
                        val rStr = wp.rootForm?.let { "Root: $it • " }.orEmpty()
                        text = "${rStr}${wp.sourceDict}: ${wp.fullEntry}"
                    })
                    listColumn.addView(wpCard)
                }
            }
        }
    }

    private fun showTranslateLocusPickerDialog() {
        val works = GroveLocusRepository.listWorks(this, null)
        if (works.isEmpty()) return
        val wLabels = works.map { "${it.canonicalTitle} (${it.origLang.uppercase(Locale.US)} • ${it.nodeCount} loci)" }.toTypedArray()
        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle("Pick Canonical Work to Translate")
                .setItems(wLabels) { _, which ->
                    val pickedWork = works.getOrNull(which) ?: return@setItems
                    val nodes = GroveLocusRepository.listWorkReadableNodes(this, pickedWork.workId, limit = 160)
                    if (nodes.isEmpty()) return@setItems
                    val nLabels = nodes.map { "${it.shortRef} (${it.nodeKind})" }.toTypedArray()
                    SenviaSafeUi.showDialogSafely(this) { nb ->
                        nb.setTitle("Pick Locus — ${pickedWork.canonicalTitle}")
                            .setItems(nLabels) { _, nWhich ->
                                nodes.getOrNull(nWhich)?.let { openNodeInTranslateStudio(it.nodeId) }
                            }
                            .setNegativeButton("Cancel", null)
                    }
                }
                .setNegativeButton("Cancel", null)
        }
    }

    private fun pillBtn(
        label: String,
        borderCol: Int,
        selected: Boolean = false,
        onClick: () -> Unit,
    ): Button =
        Button(this).apply {
            text = label
            typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(18, 10, 18, 10)
            background = SenviaUiChrome.roundedPanel(
                fillColor = if (selected) 0xFF194B53.toInt() else 0xFF0C1E22.toInt(),
                strokeColor = borderCol,
                radiusPx = 14f,
                strokeWidthPx = if (selected) 2 else 1,
            )
            setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(4, 0, 4, 0) }
            setOnClickListener { onClick() }
        }

    private fun sectionHeader(title: String): TextView =
        TextView(this).apply {
            typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
            textSize = 11.5f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(6, 16, 6, 8)
            text = title
        }

    private fun infoLine(msg: String): TextView =
        TextView(this).apply {
            typeface = SenviaPreferences.activeTypeface(this@SenviaGroveActivity)
            textSize = 11.5f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(8, 6, 8, 8)
            text = msg
        }

    private fun openGroveDocPicker() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(pick, REQ_PICK_GROVE_DOC)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_GROVE_DOC && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                val n = GroveKnowledgeIngestor.ingestUri(this, uri)
                SenviaSafeUi.runOnUiIfAlive(this@SenviaGroveActivity, "SenviaGroveActivity#ingestUri") {
                    Toast.makeText(
                        this,
                        if (n > 0) "Ingested $n chunk(s) into Grove ACCEPTED_K!" else "Selected file had no readable text",
                        Toast.LENGTH_LONG,
                    ).show()
                    heritageModeActive = false
                    activeTypeFilter = GroveObjectType.DOCUMENT
                    refreshContent()
                }
            }.start()
        }
    }

    companion object {
        private const val REQ_PICK_GROVE_DOC = 6301
        const val EXTRA_INITIAL_QUERY = "senvia.grove.initial_query"
    }
}
