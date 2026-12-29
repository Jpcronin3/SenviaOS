package com.senvia.workspace.firewall

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.SenviaPackageCache
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.ui.WorkspaceNavBar
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class SenviaFirewallActivity : Activity() {

    enum class FilterTab(val label: String) {
        ALL_PACKAGES("ALL APPS & SYS"),
        LIVE_CONNECTIONS("LIVE / ACTIVE"),
        RESTRICTED_PENDING("RESTRICTED"),
        APPROVED("APPROVED"),
        SYSTEM_ONLY("com.android / SYS"),
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val connScanWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-guard-conn-scan").apply { isDaemon = true }
    }
    private val connScanInFlight = AtomicBoolean(false)
    @Volatile private var liveConnectionsCache: List<SenviaGuardEngine.NetworkConnectionEntry> = emptyList()

    private var cachedPackages: List<SenviaPackageCache.InstalledPackageEntry> = emptyList()
    private var activeFilter = FilterTab.ALL_PACKAGES
    private var searchQuery: String = ""
    private var activeScrollView: ScrollView? = null

    private lateinit var statusBanner: TextView
    private lateinit var requestsContainer: LinearLayout
    private lateinit var connectionsContainer: LinearLayout
    // SENVIA_GUARD_MOBILE_V4_INTEGRATION
    private var compactGuardMode = true
    private var mobileGuardConsole: SenviaGuardMobileConsoleV4? = null
    private var guardLegacyContainer: LinearLayout? = null
    private var guardCompactContainer: LinearLayout? = null
    private var guardModeButton: Button? = null
    private var guardSwitchRef: Switch? = null
    private var suppressSwitchCallback = false
    private var guardLogPanelRef: GuardTerminalLogPanel? = null
    private var searchCountBadgeTv: TextView? = null
    private var restrictAllBtn: Button? = null
    private var liveRefreshRunnable: Runnable? = null

    override fun onResume() {
        super.onResume()
        refreshPackagesOffUi(force = false)
        if (activeFilter == FilterTab.LIVE_CONNECTIONS) {
            requestLiveConnectionsScanAsync()
        }
        syncHeaderSwitchAndBanner()
        if (compactGuardMode) {
            guardCompactContainer?.visibility = View.VISIBLE
            guardLegacyContainer?.visibility = View.GONE
            mobileGuardConsole?.refreshSummaryOnly()
        } else {
            guardCompactContainer?.visibility = View.GONE
            guardLegacyContainer?.visibility = View.VISIBLE
            refreshDynamicSections()
        }
        window?.decorView?.findViewById<android.view.View>(android.R.id.content)?.let {
            SenviaPreferences.applyGlobalTypography(it, this)
        }
        val ticker = object : Runnable {
            override fun run() {
                if (SenviaSafeUi.isActivityAlive(this@SenviaFirewallActivity)) {
                    syncHeaderSwitchAndBanner()
                    if (compactGuardMode) {
                        mobileGuardConsole?.refreshSummaryOnly()
                    } else {
                        refreshRequestsSection()
                    }
                    if (activeFilter == FilterTab.LIVE_CONNECTIONS) {
                        requestLiveConnectionsScanAsync()
                    }
                    uiHandler.postDelayed(this, 2200L)
                }
            }
        }
        liveRefreshRunnable = ticker
        uiHandler.postDelayed(ticker, 2200L)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        guardCompactContainer?.visibility = if (compactGuardMode) View.VISIBLE else View.GONE
        guardLegacyContainer?.visibility = if (compactGuardMode) View.GONE else View.VISIBLE
        syncHeaderSwitchAndBanner()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("guard_compact_mode", compactGuardMode)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        liveRefreshRunnable?.let { uiHandler.removeCallbacks(it) }
        liveRefreshRunnable = null
        super.onPause()
    }

    override fun onDestroy() {
        mobileGuardConsole?.releaseResources()
        connScanWorker.shutdownNow()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // SENVIA_GUARD_V4_LIFECYCLE_STATE
        compactGuardMode = savedInstanceState?.getBoolean("guard_compact_mode") ?: true
        cachedPackages = SenviaPackageCache.peekInstalledPackages()
        renderFullUi()
        refreshPackagesOffUi(force = false)
        requestLiveConnectionsScanAsync()
    }

    private fun refreshPackagesOffUi(force: Boolean) {
        SenviaPackageCache.loadInstalledPackagesAsync(
            context = this,
            force = force,
            activityForCallback = this,
        ) { fresh ->
            val prevCount = cachedPackages.size
            cachedPackages = fresh
            restrictAllBtn?.text = "Restrict All (${fresh.size})"
            if (fresh.size != prevCount && activeFilter != FilterTab.LIVE_CONNECTIONS) {
                refreshConnectionsList()
                refreshRequestsSection()
            }
        }
    }

    private fun requestLiveConnectionsScanAsync() {
        if (!connScanInFlight.compareAndSet(false, true)) return
        val appCtx = this.applicationContext
        connScanWorker.execute {
            try {
                val scanned = runCatching {
                    SenviaGuardEngine.scanLiveAndRetainedConnections(appCtx)
                }.getOrDefault(emptyList())
                liveConnectionsCache = scanned
                SenviaSafeUi.runOnUiIfAlive(this@SenviaFirewallActivity, "SenviaFirewallActivity#liveConnections") {
                    if (activeFilter == FilterTab.LIVE_CONNECTIONS) {
                        refreshConnectionsList()
                    }
                }
            } finally {
                connScanInFlight.set(false)
            }
        }
    }

    private fun refreshDynamicSections() {
        updateBanner(SenviaWorkspaceRoot.get(this).firewallRules)
        refreshRequestsSection()
        refreshConnectionsList()
    }

    private fun renderFullUi() {
        val savedScrollY = activeScrollView?.scrollY ?: 0
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        val tf = SenviaPreferences.activeTypeface(this)
        if (cachedPackages.isEmpty()) {
            cachedPackages = SenviaPackageCache.peekInstalledPackages()
        }

        val resp = SenviaResponsiveMetrics.of(this)
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(resp.horizontalPadPx, (16 * resp.density).toInt(), resp.horizontalPadPx, (10 * resp.density).toInt())
        }
        outer.addView(
            WorkspaceNavBar.create(this, activeTab = "firewall"),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // Two-row stable Guard header: full-width capped status banner + single-row controls
        // so text scaling / narrow viewports can never wrap statusBanner vertically and push Guard UI off-screen.
        val headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4, (6 * resp.density).toInt(), 4, (6 * resp.density).toInt())
        }
        statusBanner = TextView(this).apply {
            typeface = tf
            textSize = 10.8f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (5 * resp.density).toInt() }
        }
        updateBanner(rules)
        headerCard.addView(statusBanner)

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val guardSwitch = Switch(this).apply {
            text = "Guard "
            typeface = tf
            textSize = 10.6f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            isChecked = rules.enabled
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallback) return@setOnCheckedChangeListener
                if (checked) startFirewallWithConsent() else stopFirewall()
                syncHeaderSwitchAndBanner()
                if (compactGuardMode) {
                    mobileGuardConsole?.refreshSummaryOnly()
                }
            }
        }
        guardSwitchRef = guardSwitch
        headerRow.addView(guardSwitch)

        val modeButton = Button(this).apply {
            isAllCaps = false
            typeface = tf
            textSize = 10f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = (34 * resp.density).toInt()
            minimumHeight = (34 * resp.density).toInt()
            minWidth = 0; minimumWidth = 0
            setPadding((9 * resp.density).toInt(), (5 * resp.density).toInt(), (9 * resp.density).toInt(), (5 * resp.density).toInt())
            setTextColor(Color.WHITE)
            background = SenviaUiChrome.roundedPanel(
                0xFF123640.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * resp.density, 1
            )
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = (6 * resp.density).toInt()
                rightMargin = (6 * resp.density).toInt()
            }
            setOnClickListener {
                compactGuardMode = !compactGuardMode
                guardCompactContainer?.visibility = if (compactGuardMode) View.VISIBLE else View.GONE
                guardLegacyContainer?.visibility = if (compactGuardMode) View.GONE else View.VISIBLE
                text = if (compactGuardMode) "Compact | Advanced" else "Advanced | Compact"
                if (compactGuardMode) mobileGuardConsole?.rebuild() else refreshDynamicSections()
            }
        }
        guardModeButton = modeButton
        modeButton.text = if (compactGuardMode) "Compact | Advanced" else "Advanced | Compact"
        headerRow.addView(modeButton)

        val guardToolsBtn = Button(this).apply {
            text = "⚙ Options & Tools ▾"
            typeface = tf
            textSize = 9.8f
            isAllCaps = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = (34 * resp.density).toInt()
            minimumHeight = (34 * resp.density).toInt()
            minWidth = 0; minimumWidth = 0
            setPadding((9 * resp.density).toInt(), (5 * resp.density).toInt(), (9 * resp.density).toInt(), (5 * resp.density).toInt())
            background = SenviaUiChrome.roundedPanel(0xFF14353D.toInt(), SenviaUiChrome.ACCENT_GOLD, 11f * resp.density, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        guardToolsBtn.setOnClickListener { anchorView ->
            SenviaTwoLayerToolboxPopup.show(
                context = this,
                anchor = anchorView,
                title = "SENVIA GUARD // OPTIONS & TOOLS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Security Posture",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = SenviaGuardEngine.GuardSecurityPosture.values().map { posture ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { posture.badge },
                                activeProvider = { SenviaGuardEngine.activePosture == posture },
                                accentArgb = posture.accentArgb,
                            ) { applySecurityPosturePreset(posture) }
                        },
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Audit & Inspection",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🔍 CIDR / Port Inspector" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { showEndpointAndPortDiagnosticDialog() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🛡 Security Audit & Port Matrix" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { showZeroTrustAuditAndPortMatrixDialog() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🗄 SQL Network DB, Types & WHOIS" },
                                accentArgb = 0xFF34D399.toInt(),
                                closeOnSelect = true,
                            ) { SenviaNetworkSqlConsoleOverlay.open(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "📷 Camera/Screen Poller & Inner Peace" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { com.senvia.workspace.vision.SenviaCameraAndScreenshotPoller.showVisionPollerAndPeaceDialog(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🔒 Component Integrity & Seal Audit" },
                                accentArgb = Color.parseColor("#22C55E"),
                                closeOnSelect = true,
                            ) {
                                val report = SenviaAppIntegrityHardener.auditComponentIntegrity(this)
                                AlertDialog.Builder(this)
                                    .setTitle("🔒 App Component & Integrity Audit")
                                    .setMessage(report.summary)
                                    .setPositiveButton("Close", null)
                                    .show()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Package Dependency Guide" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { SystemPackageGuide.showDependencyGuideDialog(this) },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Rules & Bulk Policy",
                        accentArgb = SenviaUiChrome.BORDER_TEAL,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (rules.enabled) "⏹ Stop Network Guard" else "▶ Start Network Guard" },
                                activeProvider = { rules.enabled },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                if (rules.enabled) stopFirewall() else startFirewallWithConsent()
                                updateBanner(rules)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Save / Export Rules JSON" },
                                accentArgb = Color.parseColor("#22C55E"),
                            ) {
                                val (jf, cf) = SenviaGuardEngine.exportNetworkRulesAndList(this)
                                Toast.makeText(this, "Exported ${jf.name} & ${cf.name} to Senvia/Config", Toast.LENGTH_LONG).show()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Import Rules JSON" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                val cnt = SenviaGuardEngine.importNetworkRulesList(this)
                                if (cnt >= 0) {
                                    if (rules.enabled) applyRulesToService()
                                    Toast.makeText(this, "Imported $cnt retained rules", Toast.LENGTH_SHORT).show()
                                    renderFullUi()
                                } else {
                                    Toast.makeText(this, "No guard_network_rules_export.json found yet", Toast.LENGTH_SHORT).show()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Restrict 3rd-Party Apps" },
                                accentArgb = Color.parseColor("#EF4444"),
                            ) {
                                val userApps = cachedPackages.filter { !it.isSystemPackage }.map { it.packageName }
                                val saved = rules.restrictAllPackages(userApps)
                                startFirewallWithConsent()
                                val msg = if (saved) {
                                    "Rule saved: restricted ${userApps.size} non-system apps (Play Services & OS network kept safe)"
                                } else {
                                    "Restricted ${userApps.size} non-system apps in memory, but rule persistence failed"
                                }
                                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                                renderFullUi()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Restrict All (${cachedPackages.size})" },
                                accentArgb = Color.parseColor("#EF4444"),
                            ) {
                                rules.restrictAllPackages(cachedPackages.map { it.packageName })
                                startFirewallWithConsent()
                                renderFullUi()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Approve All (Clear Restrictions)" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                rules.clearAllRestrictions()
                                SenviaGuardEngine.resolveAllPendingAlerts(this, approveAll = true, sourceScreen = "GUARD")
                                if (rules.enabled) applyRulesToService()
                                renderFullUi()
                            },
                        ),
                    ),
                ),
            )
        }
        headerRow.addView(guardToolsBtn)
        headerCard.addView(headerRow)
        outer.addView(
            headerCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        restrictAllBtn = null

        // Dedicated legacy Advanced container (no fragile child-reparenting loops!)
        val legacy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Live 60-FPS Packet & Zero-Trust Threat Telemetry Matrix
        val matrixView = GuardThreatTelemetryMatrixView(this, tf).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (94 * resp.density).toInt(),
            ).apply { bottomMargin = (6 * resp.density).toInt() }
        }
        matrixView.bindCounts(
            guardActive = rules.enabled,
            totalApps = cachedPackages.size,
            restrictedApps = cachedPackages.count { rules.isPackageBlocked(it.packageName, it.isSystemPackage) },
            pendingCount = rules.listAccessRequests().size,
            liveSockets = liveConnectionsCache.size,
            portRules = SenviaGuardEngine.rememberedRuleCount(this),
        )
        legacy.addView(matrixView)

        legacy.addView(GuardInlineBannerView(this, screenTag = "GUARD"))

        // Pinned Always-Visible Unified Guard Search Bar across Apps, System Packages, Live Socket Comms & Guard Logs!
        val pinnedSearchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * resp.density).toInt(), 0, (6 * resp.density).toInt())
        }
        lateinit var pinnedSearchEt: EditText
        pinnedSearchEt = EditText(this).apply {
            typeface = tf
            textSize = 11.6f
            hint = "🔍 Search apps, com.* packages, live comms, domains/IPs, or ports..."
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setSingleLine(true)
            setText(searchQuery)
            background = SenviaUiChrome.roundedPanel(0xFF091D22.toInt(), SenviaUiChrome.PRIMARY_CYAN, 14f * resp.density, 2)
            setPadding((14 * resp.density).toInt(), (10 * resp.density).toInt(), (14 * resp.density).toInt(), (10 * resp.density).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString().orEmpty()
                    if (searchQuery.isNotBlank() && liveConnectionsCache.isEmpty()) {
                        requestLiveConnectionsScanAsync()
                    }
                    guardLogPanelRef?.applyCommsSearchFilter(searchQuery)
                    refreshRequestsSection()
                    refreshConnectionsList()
                }
            })
        }
        pinnedSearchRow.addView(pinnedSearchEt)

        val matchBadge = TextView(this).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding((8 * resp.density).toInt(), 0, (6 * resp.density).toInt(), 0)
        }
        searchCountBadgeTv = matchBadge
        pinnedSearchRow.addView(matchBadge)

        pinnedSearchRow.addView(Button(this).apply {
            text = "✕"
            typeface = tf
            textSize = 10.5f
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((11 * resp.density).toInt(), (8 * resp.density).toInt(), (11 * resp.density).toInt(), (8 * resp.density).toInt())
            background = SenviaUiChrome.roundedPanel(0xFF142B32.toInt(), SenviaUiChrome.BORDER_TEAL, 11f * resp.density, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setOnClickListener {
                if (pinnedSearchEt.text?.isNotEmpty() == true) {
                    pinnedSearchEt.setText("")
                }
            }
        })
        legacy.addView(pinnedSearchRow)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        activeScrollView = scroll
        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }

        val logPanel = GuardTerminalLogPanel(this).also { it.applyCommsSearchFilter(searchQuery) }
        guardLogPanelRef = logPanel
        mainCol.addView(logPanel)

        requestsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mainCol.addView(requestsContainer)

        // Filter Tabs + Search Box
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 8, 0, 6)
        }
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (tab in FilterTab.values()) {
            val sel = activeFilter == tab
            filterRow.addView(Button(this).apply {
                text = tab.label; typeface = tf; textSize = 9.8f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; setPadding(13, 8, 13, 8)
                background = SenviaUiChrome.roundedPanel(
                    if (sel) 0xFF19454D.toInt() else 0xFF0A1B20.toInt(),
                    if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                    12f,
                    if (sel) 2 else 1,
                )
                setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = 5
                }
                setOnClickListener {
                    activeFilter = tab
                    if (tab == FilterTab.LIVE_CONNECTIONS) {
                        requestLiveConnectionsScanAsync()
                    }
                    renderFullUi()
                }
            })
        }
        filterScroll.addView(filterRow)
        mainCol.addView(filterScroll)

        // Unified Search Bar is now pinned above the ScrollView so Apps & Comms search is always immediately accessible!

        mainCol.addView(
            CheckBox(this).apply {
                text = "Auto-restrict newly installed third-party apps"
                typeface = tf
                textSize = 11f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                isChecked = rules.defaultDenyThirdParty
                setOnCheckedChangeListener { _, checked ->
                    rules.setDefaultDenyThirdParty(checked)
                    if (rules.enabled) applyRulesToService()
                    refreshConnectionsList()
                }
            }
        )

        connectionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 4, 0, 20)
        }
        mainCol.addView(connectionsContainer)

        refreshRequestsSection()
        refreshConnectionsList()

        scroll.addView(mainCol)
        legacy.addView(scroll)

        guardLegacyContainer = legacy
        val compact = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val mobile = SenviaGuardMobileConsoleV4(this).apply {
            onRequestPostureChange = { posture -> applySecurityPosturePreset(posture) }
            onToggleGuardVpn = { wantOn ->
                if (wantOn) startFirewallWithConsent() else stopFirewall()
                syncHeaderSwitchAndBanner()
            }
            onApplyRulesToService = { applyRulesToService() }
        }
        mobile.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        compact.addView(mobile)
        mobileGuardConsole = mobile
        guardCompactContainer = compact

        // Single dedicated FrameLayout viewport host ensures Guard UI always fills remaining screen height
        // and never collapses to 0px or loses views when switching modes or resuming.
        val guardContentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        guardContentHost.addView(compact)
        guardContentHost.addView(legacy)
        compact.visibility = if (compactGuardMode) View.VISIBLE else View.GONE
        legacy.visibility = if (compactGuardMode) View.GONE else View.VISIBLE
        outer.addView(guardContentHost)
        setContentView(
            outer,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        if (savedScrollY > 0) {
            scroll.post { scroll.scrollTo(0, savedScrollY) }
        }
    }

    private fun refreshRequestsSection() {
        if (!SenviaSafeUi.isActivityAlive(this) || !::requestsContainer.isInitialized) return
        requestsContainer.removeAllViews()
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        val qReq = searchQuery.trim().lowercase(Locale.US)
        val reqs = rules.listAccessRequests().filter { r ->
            qReq.isEmpty() ||
                r.packageName.lowercase(Locale.US).contains(qReq) ||
                r.destination.lowercase(Locale.US).contains(qReq) ||
                r.protocol.lowercase(Locale.US).contains(qReq)
        }
        val tf = SenviaPreferences.activeTypeface(this)
        if (reqs.isEmpty()) return

        val hdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(4, 8, 4, 4)
        }
        hdrRow.addView(TextView(this).apply {
            typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "RESTRICTED TRAFFIC AWAITING DECISION (${reqs.size}):"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdrRow.addView(decisionPill("Approve All", 0xFF14532D.toInt(), Color.parseColor("#22C55E"), tf) {
            SenviaGuardEngine.resolveAllPendingAlerts(this, approveAll = true, sourceScreen = "GUARD")
            if (rules.enabled) applyRulesToService()
            refreshDynamicSections()
        })
        hdrRow.addView(decisionPill("Reject All", 0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), tf) {
            SenviaGuardEngine.resolveAllPendingAlerts(this, approveAll = false, sourceScreen = "GUARD")
            if (rules.enabled) applyRulesToService()
            refreshDynamicSections()
        })
        requestsContainer.addView(hdrRow)

        val pkgMap = cachedPackages.associateBy { it.packageName }
        for (r in reqs) {
            val cached = pkgMap[r.packageName]
            val aiFallback = if (cached == null) runCatching { packageManager.getApplicationInfo(r.packageName, 0) }.getOrNull() else null
            val isSys = cached?.isSystemPackage
                ?: ((aiFallback != null && (aiFallback.flags and ApplicationInfo.FLAG_SYSTEM) != 0) || r.packageName.startsWith("com.android."))
            val appLabel = cached?.label
                ?: (aiFallback?.let { packageManager.getApplicationLabel(it).toString() } ?: r.packageName)
            val ins = SystemPackageGuide.explainPackage(r.packageName, appLabel, isSys)

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(0xEE1C1612.toInt(), SenviaUiChrome.ACCENT_GOLD, 14f, 2)
                setPadding(12, 10, 12, 10)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 3, 0, 5) }
                setOnClickListener {
                    SenviaGuardEngine.showConnectionDecisionDialog(
                        activity = this@SenviaFirewallActivity,
                        packageName = r.packageName,
                        appLabel = appLabel,
                        isSystemPackage = isSys,
                        endpointSummary = "${r.attemptCount}x ${r.protocol} -> ${r.destination}",
                    ) { refreshDynamicSections() }
                }
            }

            card.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 10.8f
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "$appLabel (${r.attemptCount}x ${r.protocol} -> ${r.destination})\n[${ins.tier.badge}] ${ins.plainSummary.take(68)}"
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            card.addView(decisionPill("Approve", 0xFF14532D.toInt(), Color.parseColor("#22C55E"), tf) {
                if (!rules.approveAccessRequest(r.packageName)) Toast.makeText(this, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                if (rules.enabled) applyRulesToService()
                refreshDynamicSections()
            })
            card.addView(decisionPill("Reject", 0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), tf) {
                if (!rules.rejectAccessRequest(r.packageName)) Toast.makeText(this, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                if (rules.enabled) applyRulesToService()
                refreshDynamicSections()
            })
            requestsContainer.addView(card)
        }
    }

    private fun refreshConnectionsList() {
        if (!SenviaSafeUi.isActivityAlive(this) || !::connectionsContainer.isInitialized) return
        connectionsContainer.removeAllViews()
        val tf = SenviaPreferences.activeTypeface(this)
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        val q = searchQuery.trim().lowercase(Locale.US)

        val matchedLiveComms = liveConnectionsCache.filter { c ->
            q.isEmpty() ||
                c.packageName.lowercase(Locale.US).contains(q) ||
                c.appLabel.lowercase(Locale.US).contains(q) ||
                c.remoteEndpoint.lowercase(Locale.US).contains(q) ||
                c.localEndpoint.lowercase(Locale.US).contains(q) ||
                c.protocol.lowercase(Locale.US).contains(q) ||
                c.socketState.lowercase(Locale.US).contains(q) ||
                c.status.lowercase(Locale.US).contains(q)
        }

        if (activeFilter == FilterTab.LIVE_CONNECTIONS) {
            val liveConns = matchedLiveComms
            searchCountBadgeTv?.text = if (q.isEmpty()) "${liveConns.size} comms" else "${liveConns.size} hits" 
            connectionsContainer.addView(TextView(this).apply {
                typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(4, 4, 4, 6)
                text = "LIVE & RETAINED CONNECTIONS (${liveConns.size}) — Tap any row for Dependency & Approve/Reject Dialogue:"
            })
            for (c in liveConns.take(120)) {
                val ins = SystemPackageGuide.explainPackage(c.packageName, c.appLabel, c.isSystemPackage)
                val isBlocked = rules.isPackageBlocked(c.packageName, c.isSystemPackage)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        if (isBlocked) 0xDD221115.toInt() else 0xDD08191E.toInt(),
                        if (isBlocked) Color.parseColor("#EF4444") else ins.tier.borderColor,
                        14f,
                        1,
                    )
                    setPadding(12, 9, 10, 9)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = 5 }
                    setOnClickListener {
                        SenviaGuardEngine.showConnectionDecisionDialog(
                            activity = this@SenviaFirewallActivity,
                            packageName = c.packageName,
                            appLabel = c.appLabel,
                            isSystemPackage = c.isSystemPackage,
                            endpointSummary = "${c.protocol} ${c.localEndpoint} -> ${c.remoteEndpoint} (${c.socketState})",
                        ) { refreshDynamicSections() }
                    }
                }
                row.addView(TextView(this).apply {
                    typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "[${if (isBlocked) "RESTRICTED" else c.socketState}] ${c.appLabel} (${c.protocol} -> ${c.remoteEndpoint})\n${c.packageName} • ${ins.tier.badge}"
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(decisionPill("Approve", 0xFF14532D.toInt(), Color.parseColor("#22C55E"), tf) {
                    if (!rules.approveAccessRequest(c.packageName)) Toast.makeText(this, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                row.addView(decisionPill("Reject", 0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), tf) {
                    if (!rules.rejectAccessRequest(c.packageName)) Toast.makeText(this, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                connectionsContainer.addView(row)
            }
            return
        }

        if (cachedPackages.isEmpty()) {
            connectionsContainer.addView(TextView(this).apply {
                typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(8, 16, 8, 16)
                text = "Indexing installed packages in background..."
            })
            return
        }

        // When searching from ANY tab (`q.isNotEmpty()`), also surface matching Live & Retained Comms right at the top!
        if (q.isNotEmpty() && matchedLiveComms.isNotEmpty()) {
            connectionsContainer.addView(TextView(this).apply {
                typeface = tf; textSize = 10.4f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(4, 4, 4, 4)
                text = "📡 MATCHING LIVE & RETAINED COMMS (${matchedLiveComms.size}):"
            })
            for (c in matchedLiveComms.take(25)) {
                val ins = SystemPackageGuide.explainPackage(c.packageName, c.appLabel, c.isSystemPackage)
                val isBlocked = rules.isPackageBlocked(c.packageName, c.isSystemPackage)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        if (isBlocked) 0xDD221115.toInt() else 0xDD081F26.toInt(),
                        if (isBlocked) Color.parseColor("#EF4444") else SenviaUiChrome.PRIMARY_CYAN,
                        13f,
                        1,
                    )
                    setPadding(12, 8, 10, 8)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = 5 }
                    setOnClickListener {
                        SenviaGuardEngine.showConnectionDecisionDialog(
                            activity = this@SenviaFirewallActivity,
                            packageName = c.packageName,
                            appLabel = c.appLabel,
                            isSystemPackage = c.isSystemPackage,
                            endpointSummary = "${c.protocol} ${c.localEndpoint} -> ${c.remoteEndpoint} (${c.socketState})",
                        ) { refreshDynamicSections() }
                    }
                }
                row.addView(TextView(this).apply {
                    typeface = tf; textSize = 10.3f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "[COMMS • ${if (isBlocked) "RESTRICTED" else c.socketState}] ${c.appLabel} (${c.protocol} -> ${c.remoteEndpoint})\n${c.packageName} • ${ins.tier.badge}"
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(decisionPill("Approve", 0xFF14532D.toInt(), Color.parseColor("#22C55E"), tf) {
                    rules.approveAccessRequest(c.packageName)
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                row.addView(decisionPill("Reject", 0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), tf) {
                    rules.rejectAccessRequest(c.packageName)
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                connectionsContainer.addView(row)
            }
        }

        val approvedSet = rules.approvedPackages()
        var shown = 0
        for (app in cachedPackages) {
            val isSys = app.isSystemPackage
            val isBlocked = rules.isPackageBlocked(app.packageName, isSys)
            val isApproved = approvedSet.contains(app.packageName) || !isBlocked

            val matchesTab = when (activeFilter) {
                FilterTab.ALL_PACKAGES -> true
                FilterTab.RESTRICTED_PENDING -> isBlocked
                FilterTab.APPROVED -> isApproved && !isBlocked
                FilterTab.SYSTEM_ONLY -> isSys
                FilterTab.LIVE_CONNECTIONS -> true
            }
            if (!matchesTab) continue

            val label = app.label
            val ins = SystemPackageGuide.explainPackage(app.packageName, label, isSys)
            if (q.isNotEmpty()) {
                val hay = "${app.packageLower} ${app.labelLower} ${ins.friendlyTitle} ${ins.plainSummary} ${ins.appDependencies} ${ins.tier.badge}".lowercase(Locale.US)
                if (!hay.contains(q)) continue
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(12, 10, 10, 10)
                background = SenviaUiChrome.roundedPanel(
                    fillColor = when {
                        isBlocked -> 0xDD221115.toInt()
                        isSys -> 0xDD071418.toInt()
                        else -> SenviaUiChrome.CARD_TOP
                    },
                    strokeColor = if (isBlocked) Color.parseColor("#EF4444") else ins.tier.borderColor,
                    radiusPx = 15f,
                    strokeWidthPx = 1,
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 3, 0, 4) }
                setOnClickListener {
                    SenviaGuardEngine.showConnectionDecisionDialog(
                        activity = this@SenviaFirewallActivity,
                        packageName = app.packageName,
                        appLabel = label,
                        isSystemPackage = isSys,
                        endpointSummary = if (isBlocked) "Currently Restricted" else "Currently Approved",
                    ) { refreshDynamicSections() }
                }
            }
            row.addView(
                TextView(this).apply {
                    typeface = tf
                    textSize = 10.6f
                    text = "${if (isSys) "[SYS]" else "[APP]"} $label  •  [${ins.tier.badge}]\n${app.packageName}\n↳ ${ins.appDependencies.take(86)}"
                    setTextColor(if (isSys) 0xFFCBD5E1.toInt() else SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            val isProtected = SenviaAppIntegrityHardener.isProtectedSelfPackage(app.packageName)
            val wifiBlocked = rules.isPackageWifiBlocked(app.packageName, isSys)
            val cellBlocked = rules.isPackageMobileBlocked(app.packageName, isSys)
            if (isProtected) {
                row.addView(decisionPill("🔒 Locked", 0xFF0E3224.toInt(), Color.parseColor("#22C55E"), tf) {
                    Toast.makeText(this, "SenviaOS core component is tamper-locked and protected", Toast.LENGTH_SHORT).show()
                })
            } else {
                val pillCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                }
                val netRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                netRow.addView(decisionPill(if (wifiBlocked) "Wi-Fi ✕" else "Wi-Fi ✓", if (wifiBlocked) 0xFF7F1D1D.toInt() else 0xFF14532D.toInt(), if (wifiBlocked) Color.parseColor("#EF4444") else Color.parseColor("#22C55E"), tf) {
                    rules.togglePackageWifiBlocked(app.packageName, isSys)
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                netRow.addView(decisionPill(if (cellBlocked) "Cell ✕" else "Cell ✓", if (cellBlocked) 0xFF7F1D1D.toInt() else 0xFF14532D.toInt(), if (cellBlocked) Color.parseColor("#EF4444") else Color.parseColor("#22C55E"), tf) {
                    rules.togglePackageMobileBlocked(app.packageName, isSys)
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                val actRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 4, 0, 0)
                }
                actRow.addView(decisionPill(if (!isBlocked) "✓ Allow" else "Allow", if (!isBlocked) 0xFF14532D.toInt() else 0xFF0C262B.toInt(), Color.parseColor("#22C55E"), tf) {
                    if (!rules.approveAccessRequest(app.packageName)) Toast.makeText(this, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                actRow.addView(decisionPill(if (isBlocked) "✕ Block" else "Block", if (isBlocked) 0xFF7F1D1D.toInt() else 0xFF1F1215.toInt(), Color.parseColor("#EF4444"), tf) {
                    if (!rules.rejectAccessRequest(app.packageName)) Toast.makeText(this, "Warning: rule persistence failed", Toast.LENGTH_SHORT).show()
                    if (rules.enabled) applyRulesToService()
                    refreshDynamicSections()
                })
                pillCol.addView(netRow)
                pillCol.addView(actRow)
                row.addView(pillCol)
            }
            connectionsContainer.addView(row)
            shown++
            if (shown >= 160 && q.isEmpty()) break
        }
        searchCountBadgeTv?.text = if (q.isEmpty()) {
            "${cachedPackages.size} apps"
        } else {
            "${shown} apps • ${matchedLiveComms.size} comms"
        }
    }

    private fun decisionPill(label: String, fillCol: Int, strokeCol: Int, tf: Typeface, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; typeface = tf; textSize = 9.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(12, 8, 12, 8)
            background = SenviaUiChrome.roundedPanel(fillCol, strokeCol, 11f, 1)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = 4
            }
            setOnClickListener { onClick() }
        }

    private fun syncHeaderSwitchAndBanner() {
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        updateBanner(rules)
        guardSwitchRef?.let { sw ->
            if (sw.isChecked != rules.enabled) {
                suppressSwitchCallback = true
                sw.isChecked = rules.enabled
                suppressSwitchCallback = false
            }
        }
    }

    private fun updateBanner(rules: SenviaFirewallRules) {
        if (!::statusBanner.isInitialized) return
        val state = if (rules.enabled) "ACTIVE" else "STANDBY"
        val modeStr = if (rules.useRootIptables) "IPTABLES" else "VPN-GUARD[${SenviaFirewallService.activeTransportLabel}]"
        statusBanner.text = "GUARD ($modeStr): $state • Wi-Fi Blk=${rules.blockedWifiPackages().size} • Cell Blk=${rules.blockedMobilePackages().size} • Dropped=${SenviaFirewallService.droppedPackets.get()}"
    }

    private fun startFirewallWithConsent() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4102)
        }
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        if (rules.useRootIptables) {
            applyRulesToService()
            return
        }
        val prep = VpnService.prepare(this)
        if (prep != null) {
            @Suppress("DEPRECATION")
            startActivityForResult(prep, REQ_VPN)
        } else {
            applyRulesToService()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN && resultCode == RESULT_OK) {
            applyRulesToService()
        }
        syncHeaderSwitchAndBanner()
        if (compactGuardMode) mobileGuardConsole?.refreshSummaryOnly()
    }

    private fun applyRulesToService() {
        startService(SenviaFirewallService.buildAuthorizedIntent(this, SenviaFirewallService.ACTION_APPLY))
    }

    private fun stopFirewall() {
        startService(SenviaFirewallService.buildAuthorizedIntent(this, SenviaFirewallService.ACTION_STOP))
    }

    companion object { private const val REQ_VPN = 4101 }

    private fun applySecurityPosturePreset(posture: SenviaGuardEngine.GuardSecurityPosture) {
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        SenviaGuardEngine.activePosture = posture
        when (posture) {
            SenviaGuardEngine.GuardSecurityPosture.SOVEREIGN_STRICT -> {
                val thirdParty = cachedPackages.filter { !it.isSystemPackage && it.packageName != packageName }.map { it.packageName }
                rules.setDefaultDenyThirdParty(true)
                rules.restrictAllPackages(thirdParty)
                startFirewallWithConsent()
            }
            SenviaGuardEngine.GuardSecurityPosture.BALANCED_SHIELD -> {
                rules.clearAllRestrictions()
                rules.setDefaultDenyThirdParty(false)
                if (rules.enabled) applyRulesToService()
            }
            SenviaGuardEngine.GuardSecurityPosture.LAN_DEV_STUDIO -> {
                val noisyThirdParty = cachedPackages.filter {
                    !it.isSystemPackage && it.packageName != packageName &&
                        !it.packageName.contains("termux") && !it.packageName.contains("adb")
                }.map { it.packageName }
                rules.setDefaultDenyThirdParty(false)
                rules.restrictAllPackages(noisyThirdParty)
                SenviaGuardEngine.setExplicitCanonicalPortRule(this, packageName, "TCP", 8088, true)
                SenviaGuardEngine.setExplicitCanonicalPortRule(this, packageName, "TCP", 8080, true)
                startFirewallWithConsent()
            }
            SenviaGuardEngine.GuardSecurityPosture.AIRGAP_LOCKDOWN -> {
                val allNonSelf = cachedPackages.filter { it.packageName != packageName }.map { it.packageName }
                rules.setDefaultDenyThirdParty(true)
                rules.restrictAllPackages(allNonSelf)
                startFirewallWithConsent()
            }
        }
        SenviaGuardEngine.appendGuardActivity("POSTURE", "Activated ${posture.badge}: ${posture.subtitle}", this)
        Toast.makeText(this, "${posture.badge} — ${posture.subtitle}", Toast.LENGTH_LONG).show()
        renderFullUi()
    }

    private fun showEndpointAndPortDiagnosticDialog() {
        val tf = SenviaPreferences.activeTypeface(this)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).toInt()
            setPadding(p, p, p, p)
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }
        val hostEt = EditText(this).apply {
            typeface = tf; textSize = 11.2f; setSingleLine(true)
            setText("192.168.1.10:8088")
            hint = "Endpoint / IPv4 / [IPv6]:port (e.g. [::ffff:127.0.0.1]:445 or api.weather.gov:443)"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF07171C.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
        }
        val pkgEt = EditText(this).apply {
            typeface = tf; textSize = 11.2f; setSingleLine(true)
            setText("com.senvia.workspace")
            hint = "Package name (e.g. com.android.chrome)"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF07171C.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).toInt()
            }
        }
        val resultTv = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 10f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            background = SenviaUiChrome.roundedPanel(0xFF041014.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).toInt(), (9 * d).toInt(), (10 * d).toInt(), (9 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (8 * d).toInt()
            }
        }
        fun evalNow() {
            resultTv.text = SenviaGuardEngine.diagnoseEndpointAndPortRule(
                context = this,
                rawEndpointOrHost = hostEt.text?.toString().orEmpty(),
                packageName = pkgEt.text?.toString().orEmpty(),
                protocol = "TCP",
            )
        }
        evalNow()
        col.addView(hostEt)
        col.addView(pkgEt)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        btnRow.addView(decisionPill("🔍 Audit CIDR/SSRF", 0xFF10343D.toInt(), SenviaUiChrome.PRIMARY_CYAN, tf) { evalNow() })
        btnRow.addView(decisionPill("✓ Pin ALLOW Port", 0xFF14532D.toInt(), Color.parseColor("#22C55E"), tf) {
            val parsed = SenviaGuardEngine.parseEndpointHostPort(hostEt.text?.toString().orEmpty())
            val port = parsed?.port?.takeIf { it > 0 } ?: 443
            SenviaGuardEngine.setExplicitCanonicalPortRule(this, pkgEt.text?.toString().orEmpty(), "TCP", port, true)
            evalNow()
            refreshDynamicSections()
        })
        btnRow.addView(decisionPill("✕ Pin BLOCK Port", 0xFF7F1D1D.toInt(), Color.parseColor("#EF4444"), tf) {
            val parsed = SenviaGuardEngine.parseEndpointHostPort(hostEt.text?.toString().orEmpty())
            val port = parsed?.port?.takeIf { it > 0 } ?: 443
            SenviaGuardEngine.setExplicitCanonicalPortRule(this, pkgEt.text?.toString().orEmpty(), "TCP", port, false)
            evalNow()
            refreshDynamicSections()
        })
        col.addView(btnRow)
        col.addView(resultTv)

        AlertDialog.Builder(this)
            .setTitle("🛡 Zero-Trust CIDR / SSRF & App:Port Rule Inspector")
            .setView(col)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showZeroTrustAuditAndPortMatrixDialog() {
        val tf = SenviaPreferences.activeTypeface(this)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val rules = SenviaWorkspaceRoot.get(this).firewallRules
        var dlgRef: AlertDialog? = null

        val sv = ScrollView(this).apply { setBackgroundColor(SenviaUiChrome.BG_ABYSS) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * d).toInt()
            setPadding(p, p, p, p)
        }
        sv.addView(col)

        fun rebuildAuditUi() {
            col.removeAllViews()
            val findings = SenviaGuardEngine.runZeroTrustSecurityAudit(this, rules, liveConnectionsCache)
            col.addView(TextView(this).apply {
                typeface = tf; textSize = 11.4f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "ZERO-TRUST FINDINGS (${findings.size})"
                setPadding(0, 0, 0, (6 * d).toInt())
            })
            for (f in findings) {
                val sevCol = when (f.severity) {
                    "CRITICAL" -> 0xFFEF4444.toInt()
                    "HIGH" -> 0xFFF97316.toInt()
                    "WARN" -> 0xFFF59E0B.toInt()
                    "PASS" -> 0xFF22C55E.toInt()
                    else -> SenviaUiChrome.PRIMARY_CYAN
                }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, sevCol, 12f * d, 1)
                    setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (6 * d).toInt()
                    }
                }
                card.addView(TextView(this).apply {
                    typeface = tf; textSize = 10.6f; setTextColor(sevCol)
                    text = "[${f.severity}] ${f.title}"
                })
                card.addView(TextView(this).apply {
                    typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${f.detail}\nAction: ${f.recommendedAction}"
                    setPadding(0, (3 * d).toInt(), 0, 0)
                })
                col.addView(card)
            }

            col.addView(TextView(this).apply {
                typeface = tf; textSize = 11.4f
                setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "1-TAP GLOBAL SERVICE PORT MATRIX"
                setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt())
            })
            val portSpecs = listOf(
                Triple("HTTP Cleartext :80", "TCP", 80),
                Triple("HTTPS TLS :443", "TCP", 443),
                Triple("DNS :53", "UDP", 53),
                Triple("DNS-over-TLS :853", "TCP", 853),
                Triple("SSH :22", "TCP", 22),
                Triple("Ollama / Local LLM :11434", "TCP", 11434),
            )
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for ((lbl, proto, port) in portSpecs) {
                val blocked = SenviaGuardEngine.isGlobalPortBlocked(this, port, proto)
                val rowBtn = Button(this).apply {
                    text = "$lbl  [$proto] — ${if (blocked) "BLOCKED" else "ALLOWED (Tap to Block)"}"
                    typeface = tf; textSize = 10.2f; isAllCaps = false
                    minHeight = 0; minimumHeight = 0
                    setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
                    background = SenviaUiChrome.roundedPanel(
                        if (blocked) 0xFF451218.toInt() else 0xFF0A242D.toInt(),
                        if (blocked) Color.parseColor("#EF4444") else SenviaUiChrome.BORDER_TEAL,
                        10f * d,
                        1,
                    )
                    setTextColor(if (blocked) Color.parseColor("#FECACA") else SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (5 * d).toInt()
                    }
                    setOnClickListener {
                        SenviaGuardEngine.toggleGlobalPortBlockRule(this@SenviaFirewallActivity, port, proto)
                        rebuildAuditUi()
                        refreshDynamicSections()
                    }
                }
                grid.addView(rowBtn)
            }
            col.addView(grid)

            col.addView(Button(this).apply {
                text = "🔒 Apply Strict Zero-Trust Now"
                typeface = tf; textSize = 10.8f; isAllCaps = false
                background = SenviaUiChrome.roundedPanel(0xFF174952.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f * d, 2)
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (8 * d).toInt()
                }
                setOnClickListener {
                    dlgRef?.dismiss()
                    applySecurityPosturePreset(SenviaGuardEngine.GuardSecurityPosture.SOVEREIGN_STRICT)
                }
            })
        }

        rebuildAuditUi()
        dlgRef = AlertDialog.Builder(this)
            .setTitle("🛡 Guard Security Audit & Port Matrix")
            .setView(sv)
            .setPositiveButton("Close", null)
            .show()
    }
}

/**
 * Hardware-Accelerated 60-FPS Zero-Trust Packet & Threat Telemetry Matrix View (`GuardThreatTelemetryMatrixView`).
 */
class GuardThreatTelemetryMatrixView(context: Context, private val tf: Typeface) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
    private val wavePathAllow = Path()
    private val wavePathBlock = Path()
    private val cardRect = RectF()

    private var guardActive = false
    private var totalApps = 0
    private var restrictedApps = 0
    private var pendingAlerts = 0
    private var liveSockets = 0
    private var portRules = 0

    fun bindCounts(
        guardActive: Boolean,
        totalApps: Int,
        restrictedApps: Int,
        pendingCount: Int,
        liveSockets: Int,
        portRules: Int,
    ) {
        this.guardActive = guardActive
        this.totalApps = totalApps
        this.restrictedApps = restrictedApps
        this.pendingAlerts = pendingCount
        this.liveSockets = liveSockets
        this.portRules = portRules
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(10f)
        val h = height.toFloat().coerceAtLeast(10f)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tSec = (SystemClock.uptimeMillis() % 60000L) / 1000f

        cardRect.set(1f, 1f, w - 1f, h - 1f)
        bgPaint.color = 0xFF051318.toInt()
        canvas.drawRoundRect(cardRect, 13f * d, 13f * d, bgPaint)
        val posture = SenviaGuardEngine.activePosture
        strokePaint.color = if (guardActive) posture.accentArgb else SenviaUiChrome.BORDER_TEAL
        strokePaint.strokeWidth = 1.5f * d
        canvas.drawRoundRect(cardRect, 13f * d, 13f * d, strokePaint)

        // Subtle animated radar grid + dual packet telemetry waves (emerald = verified egress, crimson = blocked attempts)
        strokePaint.strokeWidth = 0.8f * d
        strokePaint.color = 0x2227848A
        val waveTop = 26f * d
        val waveBot = h - 22f * d
        val waveMid = (waveTop + waveBot) * 0.5f
        canvas.drawLine(10f * d, waveMid, w - 10f * d, waveMid, strokePaint)

        wavePathAllow.reset()
        wavePathBlock.reset()
        val steps = 36
        val spanW = w - 20f * d
        val allowAmp = (4f + (liveSockets.coerceAtMost(24) * 0.42f)) * d
        val blockAmp = (2.5f + (restrictedApps.coerceAtMost(60) * 0.14f) + pendingAlerts * 1.8f) * d
        for (i in 0..steps) {
            val u = i.toFloat() / steps.toFloat()
            val px = 10f * d + u * spanW
            val env = kotlin.math.sin(u * Math.PI).toFloat()
            val yAllow = waveMid - env * allowAmp * kotlin.math.sin((u * 14f - tSec * 3.4f).toDouble()).toFloat()
            val yBlock = waveMid + env * blockAmp * kotlin.math.cos((u * 19f + tSec * 4.1f).toDouble()).toFloat()
            if (i == 0) {
                wavePathAllow.moveTo(px, yAllow)
                wavePathBlock.moveTo(px, yBlock)
            } else {
                wavePathAllow.lineTo(px, yAllow)
                wavePathBlock.lineTo(px, yBlock)
            }
        }
        strokePaint.strokeWidth = 1.5f * d
        strokePaint.color = 0xCC22C55E.toInt()
        canvas.drawPath(wavePathAllow, strokePaint)
        strokePaint.color = if (restrictedApps > 0 || pendingAlerts > 0) 0xCCEF4444.toInt() else 0x55F59E0B
        canvas.drawPath(wavePathBlock, strokePaint)

        textPaint.textSize = 9.8f * d
        textPaint.color = posture.accentArgb
        val shieldState = if (guardActive) "VPN ZERO-TRUST ACTIVE" else "PASSIVE AUDIT READY"
        canvas.drawText("${posture.badge.uppercase(Locale.US)} // $shieldState • COMP_091 SSRF LOCK", 10f * d, 16.5f * d, textPaint)

        textPaint.textSize = 9.2f * d
        textPaint.color = SenviaUiChrome.TEXT_ICE
        val approvedApps = (totalApps - restrictedApps).coerceAtLeast(0)
        canvas.drawText(
            "Approved: $approvedApps  •  Restricted: $restrictedApps  •  Alerts: $pendingAlerts  •  Sockets: $liveSockets  •  App:Port Rules: $portRules",
            10f * d,
            h - 7.5f * d,
            textPaint,
        )

        if (isAttachedToWindow && guardActive) {
            this.postInvalidateDelayed(50L)
        }
    }
}
