package com.senvia.workspace.firewall

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.senvia.workspace.android.SenviaPackageCache
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.ui.SenviaUiChrome
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Compact mobile Senvia Guard console integrated with per-app Wi-Fi/Mobile filtering,
 * newly-installed app prompts, live inspectable active connections & connection logs,
 * wireless radio capability auditing (Wi-Fi, Cellular, Bluetooth/BLE, NFC, Location),
 * V3 Policy/Evidence/Audit, and App Component Integrity Hardening.
 */
class SenviaGuardMobileConsoleV4(context: Context) : ScrollView(context) {
    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private fun dp(v: Int) = (v * density).roundToInt()
    private val tf = SenviaPreferences.activeTypeface(context)
    private val coordinator = SenviaGuardWorkCoordinatorV3()

    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(22))
        setBackgroundColor(SenviaUiChrome.BG_ABYSS)
    }
    private val shieldBannerCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = SenviaUiChrome.roundedPanel(0xFF071C23.toInt(), SenviaUiChrome.PRIMARY_CYAN, 13f * density, 2)
        setPadding(dp(11), dp(9), dp(11), dp(9))
    }
    private val shieldTitleTv = TextView(context).apply {
        typeface = tf
        textSize = 13f
        setTextColor(SenviaUiChrome.PRIMARY_CYAN)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val shieldSubTv = TextView(context).apply {
        typeface = tf
        textSize = 10.4f
        setTextColor(SenviaUiChrome.TEXT_ICE)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val shieldToggleBtn = Button(context).apply {
        typeface = tf
        isAllCaps = false
        textSize = 11f
        minHeight = dp(38)
        minimumHeight = dp(38)
        setPadding(dp(12), dp(6), dp(12), dp(6))
    }
    private val autoBlockBtn = Button(context).apply {
        typeface = tf
        isAllCaps = false
        textSize = 10.2f
        minHeight = dp(38)
        minimumHeight = dp(38)
        setPadding(dp(10), dp(6), dp(10), dp(6))
    }

    private val tabsHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val summary = TextView(context).apply {
        typeface = tf
        textSize = 11f
        setTextColor(SenviaUiChrome.TEXT_ICE)
        background = SenviaUiChrome.roundedPanel(0xFF081B22.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * density, 1)
        setPadding(dp(11), dp(8), dp(11), dp(8))
    }
    private val dashboardView = SenviaGuardDashboardV3(context).apply {
        background = SenviaUiChrome.roundedPanel(0xFF06171E.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f * density, 1)
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }
    private val categories = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val expanded = mutableSetOf("Approvals", "Per-App Wi-Fi / Mobile Firewall")
    private var activeCategory = "Overview"

    private var appFilterMode = "USER" // USER, SYSTEM, BLOCKED, ALL
    private var appSearchQuery = ""
    private var accessLogSubMode = "ACTIVE" // ACTIVE, HISTORY
    private var radioFilterMode = "BLUETOOTH" // BLUETOOTH, LOCATION, NFC, ALL
    private var cachedApps: List<SenviaPackageCache.InstalledPackageEntry> = SenviaPackageCache.peekInstalledPackages()
    private var cachedLiveConns: List<SenviaGuardEngine.NetworkConnectionEntry> = emptyList()
    private var cachedRadioAudits: List<SenviaGuardEngine.AppRadioAuditEntry> = emptyList()
    private var appsRowsHost: LinearLayout? = null
    private var accessLogHost: LinearLayout? = null
    private var radioAuditHost: LinearLayout? = null

    var onRequestPostureChange: ((SenviaGuardEngine.GuardSecurityPosture) -> Unit)? = null
    var onToggleGuardVpn: ((Boolean) -> Unit)? = null
    var onApplyRulesToService: (() -> Unit)? = null

    init {
        isFillViewport = true
        setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val shieldBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        shieldToggleBtn.setOnClickListener {
            val rules = SenviaWorkspaceRoot.get(context).firewallRules
            val nextEnabled = !rules.enabled
            onToggleGuardVpn?.invoke(nextEnabled) ?: run {
                rules.setEnabled(nextEnabled)
                onApplyRulesToService?.invoke()
            }
            refreshSummaryOnly()
        }
        autoBlockBtn.setOnClickListener {
            val rules = SenviaWorkspaceRoot.get(context).firewallRules
            rules.setPromptOnNewAppInstall(!rules.promptOnNewAppInstall)
            refreshSummaryOnly()
        }
        shieldBtnRow.addView(
            shieldToggleBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = dp(6) },
        )
        shieldBtnRow.addView(
            autoBlockBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) },
        )
        shieldBtnRow.addView(
            Button(context).apply {
                text = "🗄 SQL & WHOIS"
                typeface = tf
                isAllCaps = false
                textSize = 9.8f
                minHeight = dp(38)
                minimumHeight = dp(38)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                background = SenviaUiChrome.roundedPanel(0xFF0E2A33.toInt(), SenviaUiChrome.ACCENT_GOLD, 11f * density, 1)
                setOnClickListener {
                    (context as? Activity)?.let { SenviaNetworkSqlConsoleOverlay.open(it) }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        shieldBannerCard.addView(shieldTitleTv)
        shieldBannerCard.addView(shieldSubTv)
        shieldBannerCard.addView(shieldBtnRow)

        content.addView(
            shieldBannerCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7)
            },
        )
        content.addView(
            tabsHost,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )
        content.addView(
            summary,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )
        content.addView(
            dashboardView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )
        content.addView(
            categories,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        loadAppsCacheAsync()
        rebuild()
    }

    private fun loadAppsCacheAsync() {
        val act = context as? Activity
        SenviaPackageCache.loadInstalledPackagesAsync(
            context = context,
            force = false,
            activityForCallback = act,
        ) { fresh ->
            cachedApps = fresh
            val rules = SenviaWorkspaceRoot.get(context).firewallRules
            val sysMap = HashMap<String, Boolean>(fresh.size)
            val pairs = ArrayList<Pair<String, String>>(fresh.size)
            for (e in fresh) {
                sysMap[e.packageName] = e.isSystemPackage
                pairs.add(e.packageName to e.label)
            }
            val newlyDetected = rules.reconcileNewlyInstalledPackages(
                installedEntries = pairs,
                isSystemChecker = { pkg -> sysMap[pkg] == true },
                radioSummaryResolver = { pkg -> SenviaGuardEngine.summarizePackageRadioCapabilities(context, pkg) },
            )
            if (newlyDetected.isNotEmpty() && activeCategory == "Overview") {
                expanded.add("Approvals")
                rebuild()
            } else {
                if (activeCategory == "Apps") renderAppsRowsOnly()
                refreshSummaryOnly()
            }
        }
    }

    override fun onDetachedFromWindow() {
        coordinator.cancel()
        super.onDetachedFromWindow()
    }

    fun releaseResources() {
        coordinator.close()
    }

    private fun label(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        typeface = tf
        textSize = size
        setTextColor(color)
        setPadding(dp(4), dp(3), dp(4), dp(3))
    }

    private fun styledButton(
        value: String,
        active: Boolean = false,
        accent: Int = SenviaUiChrome.PRIMARY_CYAN,
        action: () -> Unit,
    ) = Button(context).apply {
        text = value
        typeface = tf
        isAllCaps = false
        textSize = 11f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else Color.WHITE)
        background = SenviaUiChrome.roundedPanel(
            if (active) 0xFF174B56.toInt() else 0xFF0A242D.toInt(),
            if (active) accent else SenviaUiChrome.BORDER_TEAL,
            11f * density,
            if (active) 2 else 1,
        )
        setPadding(dp(10), dp(7), dp(10), dp(7))
        minHeight = dp(38)
        minimumHeight = dp(38)
        setOnClickListener { action() }
    }

    private fun renderTabs() {
        tabsHost.removeAllViews()
        val tabs = listOf("Overview", "Apps", "Access Log", "Radios", "Rules", "Diagnostics")
        for (start in tabs.indices step 3) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (tab in tabs.subList(start, minOf(start + 3, tabs.size))) {
                val isSel = activeCategory == tab
                val btn = styledButton(tab, active = isSel, accent = SenviaUiChrome.ACCENT_GOLD) {
                    activeCategory = tab
                    expanded.add(
                        when (tab) {
                            "Overview" -> "Approvals"
                            "Apps" -> "Per-App Wi-Fi / Mobile Firewall"
                            "Access Log" -> "Active Connections & Inspectable Logs"
                            "Radios" -> "Device Wireless & Radio Security"
                            "Rules" -> "Security Posture Preset"
                            else -> "Security diagnostics"
                        },
                    )
                    rebuild()
                }.apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(7), dp(6), dp(7))
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.setMargins(dp(3), dp(3), dp(3), dp(3))
                row.addView(btn, lp)
            }
            tabsHost.addView(row)
        }
    }

    private fun section(title: String, buildBody: (LinearLayout) -> Unit) {
        val isOpen = title in expanded
        val header = styledButton("${if (isOpen) "▾" else "▸"}  $title", active = isOpen) {
            if (isOpen) expanded.remove(title) else expanded.add(title)
            rebuild()
        }
        val hLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        hLp.setMargins(0, dp(4), 0, dp(3))
        categories.addView(header, hLp)
        if (!isOpen) return
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = SenviaUiChrome.roundedPanel(0xFF06161C.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * density, 1)
        }
        buildBody(body)
        val bLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        bLp.bottomMargin = dp(6)
        categories.addView(body, bLp)
    }

    private fun action(parent: LinearLayout, title: String, accent: Int = SenviaUiChrome.PRIMARY_CYAN, run: () -> Unit) {
        val btn = styledButton(title, active = false, accent = accent, action = run)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(5)
        parent.addView(btn, lp)
    }

    private fun notifyText(message: String) {
        val act = context as? Activity
        if (act != null && !act.isFinishing && !act.isDestroyed) {
            AlertDialog.Builder(act)
                .setTitle("SenviaGuard")
                .setMessage(message.take(3500))
                .setPositiveButton("Close", null)
                .show()
        } else {
            summary.text = message
        }
    }

    private fun openAndroidAppDetailsSettings(pkg: String) {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            intent.data = Uri.parse("package:$pkg")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            notifyText("Could not open Android App Settings for $pkg")
        }
    }

    private fun formatShortTime(tsMs: Long): String =
        if (tsMs <= 0L) "--:--:--" else SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(tsMs))

    private fun approvals(parent: LinearLayout) {
        val rules = SenviaWorkspaceRoot.get(context).firewallRules
        val newApps = rules.listNewAppPrompts()
        val fwPending = rules.listAccessRequests()
        val alerts = SenviaGuardEngine.listPendingAlerts(context)
        if (newApps.isEmpty() && fwPending.isEmpty() && alerts.isEmpty()) {
            parent.addView(
                label(
                    "No pending approvals right now. Newly installed apps and blocked connection attempts appear here automatically for 1-tap Allow, Wi-Fi Only, or Block.",
                    10.4f,
                    SenviaUiChrome.MUTED_SLATE,
                ),
            )
            return
        }

        // 1) Newly Installed App Prompts
        for (np in newApps.take(8)) {
            val rowCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF0E2430.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * density, 2)
                setPadding(dp(9), dp(8), dp(9), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            }
            rowCard.addView(label("📦 NEW APP INSTALLED: ${np.appLabel}", 11.2f, SenviaUiChrome.ACCENT_GOLD))
            rowCard.addView(label("${np.packageName}\nRadios: ${np.radioSummary}", 9.8f, SenviaUiChrome.TEXT_ICE))
            val btnRow1 = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(5), 0, 0)
            }
            btnRow1.addView(
                styledButton("✓ Allow All", active = true, accent = Color.parseColor("#22C55E")) {
                    rules.approveAccessRequest(np.packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
            btnRow1.addView(
                styledButton("Wi-Fi Only", active = false, accent = SenviaUiChrome.PRIMARY_CYAN) {
                    rules.allowWifiOnly(np.packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
            btnRow1.addView(
                styledButton("✕ Block", active = false, accent = Color.parseColor("#EF4444")) {
                    rules.rejectAccessRequest(np.packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f),
            )
            rowCard.addView(btnRow1)
            parent.addView(rowCard)
        }

        // 2) Blocked App Access Requests
        for (req in fwPending.take(8)) {
            val appName = SenviaGuardEngine.shortAppName(req.packageName)
            val rowCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF1A140F.toInt(), SenviaUiChrome.ACCENT_GOLD, 11f * density, 1)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            }
            rowCard.addView(label("$appName (${req.packageName})", 11f, SenviaUiChrome.TEXT_ICE))
            rowCard.addView(label("Blocked ${req.attemptCount}x ${req.protocol} → ${req.destination}", 10f, SenviaUiChrome.ACCENT_GOLD))
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, 0)
            }
            btnRow.addView(
                styledButton("✓ Allow", active = true, accent = Color.parseColor("#22C55E")) {
                    rules.approveAccessRequest(req.packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
            btnRow.addView(
                styledButton("Wi-Fi Only", active = false, accent = SenviaUiChrome.PRIMARY_CYAN) {
                    rules.allowWifiOnly(req.packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
            btnRow.addView(
                styledButton("✕ Block", active = false, accent = Color.parseColor("#EF4444")) {
                    rules.rejectAccessRequest(req.packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f),
            )
            rowCard.addView(btnRow)
            parent.addView(rowCard)
        }

        // 3) Per-Port Alerts
        for (alert in alerts.take(8)) {
            val rowCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF101F25.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * density, 1)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
            }
            rowCard.addView(label("${alert.shortAppName} • ${alert.protocol}:${alert.port} (${alert.destination})", 10.8f, SenviaUiChrome.TEXT_ICE))
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, 0)
            }
            btnRow.addView(
                styledButton("✓ Allow", active = true, accent = Color.parseColor("#22C55E")) {
                    SenviaGuardEngine.resolveAppPortAlert(context, alert.key, approve = true, sourceScreen = "MOBILE_V4")
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
            btnRow.addView(
                styledButton("✕ Block", active = false, accent = Color.parseColor("#EF4444")) {
                    SenviaGuardEngine.resolveAppPortAlert(context, alert.key, approve = false, sourceScreen = "MOBILE_V4")
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
            btnRow.addView(
                styledButton("Inspect", active = false, accent = SenviaUiChrome.ACCENT_GOLD) {
                    val pol = SenviaGuardEngine.evaluatePolicyV3(
                        context = context,
                        packageName = alert.packageName,
                        protocol = alert.protocol,
                        port = alert.port,
                        endpoint = alert.destination,
                        isSystemPackage = alert.packageName.startsWith("com.android."),
                    )
                    val details = "Package: ${alert.packageName}\nDestination: ${alert.destination}\n" +
                        "Protocol: ${alert.protocol}:${alert.port}\nPolicy V3: ${pol.decision} (${pol.reason})"
                    val act = context as? Activity
                    if (act != null) {
                        SenviaGuardEngine.showConnectionDecisionDialog(
                            activity = act,
                            packageName = alert.packageName,
                            appLabel = alert.shortAppName,
                            isSystemPackage = alert.packageName.startsWith("com.android."),
                            endpointSummary = details,
                            alertKey = alert.key,
                        ) { rebuild() }
                    } else {
                        notifyText(details)
                    }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f),
            )
            rowCard.addView(btnRow)
            parent.addView(rowCard)
        }
        val totalPending = newApps.size + fwPending.size + alerts.size
        if (totalPending > 1) {
            action(parent, "✓ Allow All Pending ($totalPending)", Color.parseColor("#22C55E")) {
                rules.approveAllPendingRequests()
                SenviaGuardEngine.resolveAllPendingAlerts(context, approveAll = true, sourceScreen = "MOBILE_V4")
                if (rules.enabled) onApplyRulesToService?.invoke()
                rebuild()
            }
            action(parent, "✕ Block All Pending", Color.parseColor("#EF4444")) {
                rules.rejectAllPendingRequests()
                SenviaGuardEngine.resolveAllPendingAlerts(context, approveAll = false, sourceScreen = "MOBILE_V4")
                if (rules.enabled) onApplyRulesToService?.invoke()
                rebuild()
            }
        }
    }

    private fun buildPerAppFirewallSection(parent: LinearLayout) {
        val searchEt = EditText(context).apply {
            typeface = tf
            textSize = 11.4f
            hint = "Search installed apps or package name..."
            setText(appSearchQuery)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setSingleLine(true)
            background = SenviaUiChrome.roundedPanel(0xFF091D22.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * density, 1)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    appSearchQuery = s?.toString().orEmpty()
                    renderAppsRowsOnly()
                }
            })
        }
        parent.addView(
            searchEt,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            },
        )

        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        val filters = listOf("USER" to "User", "SYSTEM" to "System", "BLOCKED" to "Blocked", "ALL" to "All")
        for ((key, lbl) in filters) {
            val isSel = appFilterMode == key
            val b = styledButton(lbl, active = isSel, accent = SenviaUiChrome.ACCENT_GOLD) {
                appFilterMode = key
                rebuild()
            }.apply {
                gravity = Gravity.CENTER
                textSize = 10.2f
                setPadding(dp(4), dp(6), dp(4), dp(6))
                minHeight = dp(34)
                minimumHeight = dp(34)
            }
            filterRow.addView(
                b,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
        }
        parent.addView(filterRow)

        parent.addView(
            label(
                "Tap [Wi-Fi] or [Cell] per app — ✓ Allowed / ✕ Blocked (active transport: ${SenviaFirewallService.activeTransportLabel})",
                9.8f,
                SenviaUiChrome.MUTED_SLATE,
            ),
        )

        val rowsHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        appsRowsHost = rowsHost
        parent.addView(rowsHost)
        renderAppsRowsOnly()
    }

    private fun renderAppsRowsOnly() {
        val host = appsRowsHost ?: return
        host.removeAllViews()
        val rules = SenviaWorkspaceRoot.get(context).firewallRules
        val q = appSearchQuery.trim().lowercase(Locale.US)
        if (cachedApps.isEmpty()) {
            host.addView(label("Loading installed applications...", 10.5f, SenviaUiChrome.MUTED_SLATE))
            loadAppsCacheAsync()
            return
        }
        val filtered = cachedApps.filter { app ->
            val wifiBlk = rules.isPackageWifiBlocked(app.packageName, app.isSystemPackage)
            val cellBlk = rules.isPackageMobileBlocked(app.packageName, app.isSystemPackage)
            val matchesMode = when (appFilterMode) {
                "USER" -> !app.isSystemPackage
                "SYSTEM" -> app.isSystemPackage
                "BLOCKED" -> wifiBlk || cellBlk
                else -> true
            }
            if (!matchesMode) return@filter false
            q.isEmpty() || app.labelLower.contains(q) || app.packageLower.contains(q)
        }
        host.addView(
            label(
                "Showing ${filtered.take(120).size} of ${filtered.size} apps (Wi-Fi blocked: ${rules.blockedWifiPackages().size} • Cell blocked: ${rules.blockedMobilePackages().size})",
                9.8f,
                SenviaUiChrome.PRIMARY_CYAN,
            ),
        )
        for (app in filtered.take(120)) {
            val isProtected = SenviaAppIntegrityHardener.isProtectedSelfPackage(app.packageName)
            val wifiBlocked = rules.isPackageWifiBlocked(app.packageName, app.isSystemPackage)
            val cellBlocked = rules.isPackageMobileBlocked(app.packageName, app.isSystemPackage)
            val anyBlocked = wifiBlocked || cellBlocked

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    fillColor = when {
                        isProtected -> 0xFF0A2422.toInt()
                        anyBlocked -> 0xFF231116.toInt()
                        else -> 0xFF091B21.toInt()
                    },
                    strokeColor = when {
                        isProtected -> Color.parseColor("#22C55E")
                        anyBlocked -> Color.parseColor("#EF4444")
                        else -> SenviaUiChrome.BORDER_TEAL
                    },
                    radiusPx = 11f * density,
                    strokeWidthPx = 1,
                )
                setPadding(dp(9), dp(7), dp(8), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(5)
                }
            }

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(6)
                }
            }
            infoCol.addView(
                TextView(context).apply {
                    typeface = tf
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${if (app.isSystemPackage) "[SYS] " else ""}${app.label}"
                },
            )
            infoCol.addView(
                TextView(context).apply {
                    typeface = tf
                    textSize = 9.2f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(SenviaUiChrome.MUTED_SLATE)
                    text = app.packageName
                },
            )
            row.addView(infoCol)

            if (isProtected) {
                row.addView(
                    TextView(context).apply {
                        typeface = tf
                        textSize = 9.4f
                        setTextColor(Color.parseColor("#4ADE80"))
                        background = SenviaUiChrome.roundedPanel(0xFF0E3224.toInt(), Color.parseColor("#22C55E"), 9f * density, 1)
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                        text = "🔒 LOCKED"
                    },
                )
            } else {
                val wifiBtn = Button(context).apply {
                    typeface = tf
                    isAllCaps = false
                    textSize = 9.8f
                    minWidth = 0; minimumWidth = 0
                    minHeight = dp(34); minimumHeight = dp(34)
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                    text = if (wifiBlocked) "Wi-Fi ✕" else "Wi-Fi ✓"
                    setTextColor(Color.WHITE)
                    background = SenviaUiChrome.roundedPanel(
                        if (wifiBlocked) 0xFF7F1D1D.toInt() else 0xFF14532D.toInt(),
                        if (wifiBlocked) Color.parseColor("#EF4444") else Color.parseColor("#22C55E"),
                        9f * density,
                        1,
                    )
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = dp(4)
                    }
                    setOnClickListener {
                        rules.togglePackageWifiBlocked(app.packageName, app.isSystemPackage)
                        if (rules.enabled) onApplyRulesToService?.invoke()
                        renderAppsRowsOnly()
                        refreshSummaryOnly()
                    }
                }
                val cellBtn = Button(context).apply {
                    typeface = tf
                    isAllCaps = false
                    textSize = 9.8f
                    minWidth = 0; minimumWidth = 0
                    minHeight = dp(34); minimumHeight = dp(34)
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                    text = if (cellBlocked) "Cell ✕" else "Cell ✓"
                    setTextColor(Color.WHITE)
                    background = SenviaUiChrome.roundedPanel(
                        if (cellBlocked) 0xFF7F1D1D.toInt() else 0xFF14532D.toInt(),
                        if (cellBlocked) Color.parseColor("#EF4444") else Color.parseColor("#22C55E"),
                        9f * density,
                        1,
                    )
                    setOnClickListener {
                        rules.togglePackageMobileBlocked(app.packageName, app.isSystemPackage)
                        if (rules.enabled) onApplyRulesToService?.invoke()
                        renderAppsRowsOnly()
                        refreshSummaryOnly()
                    }
                }
                row.addView(wifiBtn)
                row.addView(cellBtn)
            }
            host.addView(row)
        }
    }

    private fun buildInspectableAccessLogSection(parent: LinearLayout) {
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        modeRow.addView(
            styledButton("Active Connections (${cachedLiveConns.size})", active = accessLogSubMode == "ACTIVE", accent = SenviaUiChrome.ACCENT_GOLD) {
                accessLogSubMode = "ACTIVE"
                scanLiveConnectionsInline()
                rebuild()
            }.apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
        )
        val histCount = SenviaWorkspaceRoot.get(context).firewallRules.listConnectionHistory(80).size
        modeRow.addView(
            styledButton("Connection Log ($histCount)", active = accessLogSubMode == "HISTORY", accent = SenviaUiChrome.ACCENT_GOLD) {
                accessLogSubMode = "HISTORY"
                rebuild()
            }.apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        parent.addView(modeRow)

        action(parent, "↻ Refresh Live Active Sockets Now", SenviaUiChrome.PRIMARY_CYAN) {
            scanLiveConnectionsInline()
        }

        val host = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        accessLogHost = host
        parent.addView(host)
        renderAccessLogRowsOnly()
        if (accessLogSubMode == "ACTIVE" && cachedLiveConns.isEmpty()) {
            scanLiveConnectionsInline()
        }
    }

    private fun scanLiveConnectionsInline() {
        coordinator.submit(
            work = {
                val scanned = SenviaGuardEngine.scanLiveAndRetainedConnections(context.applicationContext)
                cachedLiveConns = scanned
                "OK:${scanned.size}"
            },
            completed = {
                renderAccessLogRowsOnly()
                refreshSummaryOnly()
            },
        )
    }

    private fun renderAccessLogRowsOnly() {
        val host = accessLogHost ?: return
        host.removeAllViews()
        val rules = SenviaWorkspaceRoot.get(context).firewallRules
        if (accessLogSubMode == "ACTIVE") {
            if (cachedLiveConns.isEmpty()) {
                host.addView(label("Scanning active sockets... Tap Refresh if no active TCP/UDP sockets are currently visible.", 10.2f, SenviaUiChrome.MUTED_SLATE))
                return
            }
            host.addView(label("Tap any active connection to inspect endpoint, CIDR/SSRF classification & Wi-Fi/Cell rules:", 9.8f, SenviaUiChrome.PRIMARY_CYAN))
            for (c in cachedLiveConns.take(40)) {
                val isBlk = rules.isPackageBlocked(c.packageName, c.isSystemPackage)
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        if (isBlk) 0xFF231116.toInt() else 0xFF091B21.toInt(),
                        if (isBlk) Color.parseColor("#EF4444") else SenviaUiChrome.BORDER_TEAL,
                        10f * density,
                        1,
                    )
                    setPadding(dp(9), dp(7), dp(9), dp(7))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5)
                    }
                    setOnClickListener {
                        showInspectableConnectionDetail(
                            packageName = c.packageName,
                            appLabel = c.appLabel,
                            isSystem = c.isSystemPackage,
                            protocol = c.protocol,
                            localEndpoint = c.localEndpoint,
                            remoteEndpoint = c.remoteEndpoint,
                            statusLabel = "${c.socketState} / ${c.status}",
                        )
                    }
                }
                card.addView(label("${c.appLabel}  [${c.protocol} • ${c.socketState}]", 10.6f, SenviaUiChrome.TEXT_ICE))
                card.addView(label("${c.localEndpoint} → ${c.remoteEndpoint}", 9.6f, SenviaUiChrome.ACCENT_GOLD))
                host.addView(card)
            }
        } else {
            val hist = rules.listConnectionHistory(60)
            if (hist.isEmpty()) {
                host.addView(label("No logged connection events yet. Blocked attempts, new-app prompts, and rule changes appear here.", 10.2f, SenviaUiChrome.MUTED_SLATE))
                return
            }
            host.addView(label("Inspectable Connection & Policy History (${hist.size} entries — tap any entry to inspect):", 9.8f, SenviaUiChrome.PRIMARY_CYAN))
            for (h in hist) {
                val isBlockedRow = h.verdict == "BLOCKED"
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        if (isBlockedRow) 0xFF221216.toInt() else 0xFF081B22.toInt(),
                        if (isBlockedRow) Color.parseColor("#EF4444") else SenviaUiChrome.PRIMARY_CYAN,
                        10f * density,
                        1,
                    )
                    setPadding(dp(9), dp(7), dp(9), dp(7))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5)
                    }
                    setOnClickListener {
                        showInspectableConnectionDetail(
                            packageName = h.packageName,
                            appLabel = h.appLabel,
                            isSystem = h.packageName.startsWith("com.android."),
                            protocol = h.protocol,
                            localEndpoint = h.transport,
                            remoteEndpoint = h.destination,
                            statusLabel = "${h.verdict} @ ${formatShortTime(h.timestampMs)}",
                        )
                    }
                }
                card.addView(label("[${formatShortTime(h.timestampMs)}] ${h.appLabel} • ${h.verdict} (${h.transport})", 10.4f, if (isBlockedRow) Color.parseColor("#FCA5A5") else SenviaUiChrome.TEXT_ICE))
                card.addView(label("${h.protocol} → ${h.destination}", 9.5f, SenviaUiChrome.MUTED_SLATE))
                host.addView(card)
            }
        }
    }

    private fun showInspectableConnectionDetail(
        packageName: String,
        appLabel: String,
        isSystem: Boolean,
        protocol: String,
        localEndpoint: String,
        remoteEndpoint: String,
        statusLabel: String,
    ) {
        val rules = SenviaWorkspaceRoot.get(context).firewallRules
        val radioSummary = SenviaGuardEngine.summarizePackageRadioCapabilities(context, packageName)
        val diag = SenviaGuardEngine.diagnoseEndpointAndPortRule(context, remoteEndpoint, packageName, protocol)
        val wifiState = if (rules.isPackageWifiBlocked(packageName, isSystem)) "BLOCKED" else "ALLOWED"
        val cellState = if (rules.isPackageMobileBlocked(packageName, isSystem)) "BLOCKED" else "ALLOWED"
        val msg = buildString {
            append("App: $appLabel ($packageName)\n")
            append("Status: $statusLabel\n")
            append("Route: $protocol $localEndpoint → $remoteEndpoint\n")
            append("Current Policy: Wi-Fi=$wifiState • Mobile=$cellState\n")
            append("App Radio Permissions: $radioSummary\n\n")
            append(diag)
        }
        val act = context as? Activity
        if (act != null && !act.isFinishing && !act.isDestroyed) {
            AlertDialog.Builder(act)
                .setTitle("Inspect Connection — $appLabel")
                .setMessage(msg.take(3500))
                .setPositiveButton("✓ Allow All") { _, _ ->
                    rules.approveAccessRequest(packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                }
                .setNeutralButton("Wi-Fi Only") { _, _ ->
                    rules.allowWifiOnly(packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                }
                .setNegativeButton("✕ Block App") { _, _ ->
                    rules.rejectAccessRequest(packageName)
                    if (rules.enabled) onApplyRulesToService?.invoke()
                    rebuild()
                }
                .show()
        } else {
            notifyText(msg)
        }
    }

    private fun buildRadioSecuritySection(parent: LinearLayout) {
        val radios = SenviaGuardEngine.inspectDeviceRadios(context)
        for (r in radios) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(
                    if (r.active) 0xFF0A2229.toInt() else 0xFF07151A.toInt(),
                    if (r.active) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                    10f * density,
                    1,
                )
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(5)
                }
            }
            card.addView(label("${if (r.active) "● ON" else "○ OFF"}  ${r.label}", 10.6f, if (r.active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE))
            card.addView(label("${r.detail}\n↳ ${r.riskNote}", 9.5f, SenviaUiChrome.MUTED_SLATE))
            parent.addView(card)
        }

        parent.addView(label("PER-APP BLUETOOTH, LOCATION & NEARBY RADIO AUDIT:", 10.2f, SenviaUiChrome.PRIMARY_CYAN))
        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        val rFilters = listOf("BLUETOOTH" to "Bluetooth", "LOCATION" to "Location", "NFC" to "NFC/Nearby", "ALL" to "All")
        for ((k, lbl) in rFilters) {
            val b = styledButton(lbl, active = radioFilterMode == k, accent = SenviaUiChrome.ACCENT_GOLD) {
                radioFilterMode = k
                renderRadioAuditRowsOnly()
            }.apply {
                gravity = Gravity.CENTER
                textSize = 9.8f
                setPadding(dp(4), dp(5), dp(4), dp(5))
                minHeight = dp(34)
                minimumHeight = dp(34)
            }
            filterRow.addView(
                b,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
            )
        }
        parent.addView(filterRow)

        val host = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        radioAuditHost = host
        parent.addView(host)

        if (cachedRadioAudits.isEmpty() && cachedApps.isNotEmpty()) {
            coordinator.submit(
                work = {
                    cachedRadioAudits = SenviaGuardEngine.auditAppRadioCapabilities(context.applicationContext, cachedApps)
                    "OK"
                },
                completed = { renderRadioAuditRowsOnly() },
            )
        }
        renderRadioAuditRowsOnly()
    }

    private fun renderRadioAuditRowsOnly() {
        val host = radioAuditHost ?: return
        host.removeAllViews()
        val rules = SenviaWorkspaceRoot.get(context).firewallRules
        if (cachedRadioAudits.isEmpty()) {
            host.addView(label("Auditing app Bluetooth, Location & Nearby radio permissions...", 10.2f, SenviaUiChrome.MUTED_SLATE))
            return
        }
        val filtered = cachedRadioAudits.filter { e ->
            when (radioFilterMode) {
                "BLUETOOTH" -> e.hasBluetooth
                "LOCATION" -> e.hasLocationRadio
                "NFC" -> e.hasNfcOrNearby
                else -> true
            }
        }
        host.addView(label("Found ${filtered.size} apps with $radioFilterMode radio access (tap Settings to revoke BT/Nearby/Location OS permissions):", 9.6f, SenviaUiChrome.MUTED_SLATE))
        for (app in filtered.take(60)) {
            val isProtected = SenviaAppIntegrityHardener.isProtectedSelfPackage(app.packageName)
            val wifiBlocked = rules.isPackageWifiBlocked(app.packageName, app.isSystemPackage)
            val cellBlocked = rules.isPackageMobileBlocked(app.packageName, app.isSystemPackage)
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF091B21.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * density, 1)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(5)
                }
            }
            card.addView(label("${if (app.isSystemPackage) "[SYS] " else ""}${app.appLabel}", 10.6f, SenviaUiChrome.TEXT_ICE))
            card.addView(label("${app.packageName}  •  ${app.summary}", 9.3f, SenviaUiChrome.ACCENT_GOLD))
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, 0)
            }
            if (!isProtected) {
                btnRow.addView(
                    styledButton(if (wifiBlocked) "Wi-Fi ✕" else "Wi-Fi ✓", active = !wifiBlocked, accent = if (wifiBlocked) Color.parseColor("#EF4444") else Color.parseColor("#22C55E")) {
                        rules.togglePackageWifiBlocked(app.packageName, app.isSystemPackage)
                        if (rules.enabled) onApplyRulesToService?.invoke()
                        renderRadioAuditRowsOnly()
                        refreshSummaryOnly()
                    }.apply { gravity = Gravity.CENTER; textSize = 9.6f },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
                )
                btnRow.addView(
                    styledButton(if (cellBlocked) "Cell ✕" else "Cell ✓", active = !cellBlocked, accent = if (cellBlocked) Color.parseColor("#EF4444") else Color.parseColor("#22C55E")) {
                        rules.togglePackageMobileBlocked(app.packageName, app.isSystemPackage)
                        if (rules.enabled) onApplyRulesToService?.invoke()
                        renderRadioAuditRowsOnly()
                        refreshSummaryOnly()
                    }.apply { gravity = Gravity.CENTER; textSize = 9.6f },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) },
                )
            }
            btnRow.addView(
                styledButton("OS Radio Perms", active = false, accent = SenviaUiChrome.PRIMARY_CYAN) {
                    openAndroidAppDetailsSettings(app.packageName)
                }.apply { gravity = Gravity.CENTER; textSize = 9.6f },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f),
            )
            card.addView(btnRow)
            host.addView(card)
        }
    }

    fun refreshSummaryOnly() {
        val posture = SenviaGuardEngine.activePosture
        val rules = SenviaWorkspaceRoot.get(context).firewallRules
        val pending = rules.listNewAppPrompts().size + rules.listAccessRequests().size + SenviaGuardEngine.listPendingAlerts(context).size
        val evidence = SenviaGuardEnforcementEvidenceV3.snapshot()
        val confirmed = evidence.count { it.state == SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED }
        val tunnelActive = rules.enabled
        val transport = SenviaFirewallService.activeTransportLabel
        val statusLabel = when {
            confirmed > 0 && tunnelActive -> "ACTIVE ($transport • $confirmed ack)"
            tunnelActive -> "ACTIVE ($transport • VPN Ready)"
            else -> "STANDBY"
        }

        shieldBannerCard.background = SenviaUiChrome.roundedPanel(
            if (tunnelActive) 0xFF072320.toInt() else 0xFF091920.toInt(),
            if (tunnelActive) Color.parseColor("#22C55E") else SenviaUiChrome.PRIMARY_CYAN,
            13f * density,
            2,
        )
        shieldTitleTv.setTextColor(if (tunnelActive) Color.parseColor("#4ADE80") else SenviaUiChrome.PRIMARY_CYAN)
        shieldTitleTv.text = if (tunnelActive) {
            "🛡 Senvia Guard ACTIVE • $transport (${SenviaFirewallService.activeBlockedAppCount} filtered)"
        } else {
            "🛡 Senvia Guard STANDBY • Tap Start for Per-App Firewall"
        }
        shieldSubTv.text = "Posture: ${posture.badge} • Wi-Fi Blk=${rules.blockedWifiPackages().size} • Cell Blk=${rules.blockedMobilePackages().size} • Seal: ${rules.integrityStatusSummary()}"
        shieldToggleBtn.text = if (tunnelActive) "⏹ Stop Guard VPN" else "▶ Start Guard VPN"
        shieldToggleBtn.setTextColor(Color.WHITE)
        shieldToggleBtn.background = SenviaUiChrome.roundedPanel(
            if (tunnelActive) 0xFF7F1D1D.toInt() else 0xFF14532D.toInt(),
            if (tunnelActive) Color.parseColor("#EF4444") else Color.parseColor("#22C55E"),
            10f * density,
            1,
        )
        autoBlockBtn.text = if (rules.promptOnNewAppInstall) "New-App Prompt: ON" else "New-App Prompt: OFF"
        autoBlockBtn.setTextColor(if (rules.promptOnNewAppInstall) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        autoBlockBtn.background = SenviaUiChrome.roundedPanel(
            if (rules.promptOnNewAppInstall) 0xFF2E220D.toInt() else 0xFF0B222A.toInt(),
            if (rules.promptOnNewAppInstall) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
            10f * density,
            1,
        )

        summary.text = "Backend: $statusLabel • Dropped pkts: ${SenviaFirewallService.droppedPackets.get()}\n" +
            "Pending prompts/alerts: $pending  |  Port rules: ${SenviaGuardEngine.rememberedRuleCount(context)}  |  Evidence: ${evidence.size}"
        dashboardView.refresh()
    }

    fun rebuild() {
        appsRowsHost = null
        accessLogHost = null
        radioAuditHost = null
        renderTabs()
        refreshSummaryOnly()
        categories.removeAllViews()
        val posture = SenviaGuardEngine.activePosture
        val evidence = SenviaGuardEnforcementEvidenceV3.snapshot()
        val rules = SenviaWorkspaceRoot.get(context).firewallRules

        when (activeCategory) {
            "Overview" -> {
                section("Approvals") { approvals(it) }
                section("Security summary & component seal") { body ->
                    action(body, "📱 Per-App Wi-Fi & Mobile Radio Controls") {
                        activeCategory = "Apps"
                        expanded.add("Per-App Wi-Fi / Mobile Firewall")
                        rebuild()
                    }
                    action(body, "📡 Inspect Bluetooth, Wi-Fi, Cellular & NFC Radios") {
                        activeCategory = "Radios"
                        expanded.add("Device Wireless & Radio Security")
                        rebuild()
                    }
                    action(body, "🔒 Verify App Component & Tamper Seal") {
                        val report = SenviaAppIntegrityHardener.auditComponentIntegrity(context)
                        notifyText(report.summary)
                    }
                    action(body, "Inspect V3 Audit & Enforcement Proof") {
                        val confirmed = evidence.count { it.state == SenviaGuardEnforcementEvidenceV3.State.APPLIED_CONFIRMED }
                        val v3 = SenviaGuardAuditV3.assess(
                            tunnelConfirmed = confirmed > 0,
                            socketScanAvailable = true,
                            restrictedPortObserved = evidence.any { "RESTRICTED" in it.detail },
                        )
                        val bodyTxt = buildString {
                            append("Evidence records: ${evidence.size} (confirmed=$confirmed)\n\n")
                            for (f in v3) {
                                append("[${f.severity} / ${f.verification}] ${f.summary}\n")
                            }
                        }
                        notifyText(bodyTxt)
                    }
                }
            }
            "Apps" -> {
                section("Per-App Wi-Fi / Mobile Firewall") { body ->
                    buildPerAppFirewallSection(body)
                }
            }
            "Access Log" -> {
                section("Active Connections & Inspectable Logs") { body ->
                    buildInspectableAccessLogSection(body)
                }
            }
            "Radios" -> {
                section("Device Wireless & Radio Security") { body ->
                    buildRadioSecuritySection(body)
                }
            }
            "Rules" -> {
                section("Security Posture Preset") { body ->
                    for (p in SenviaGuardEngine.GuardSecurityPosture.values()) {
                        val sel = posture == p
                        action(body, "${if (sel) "✓ " else ""}${p.badge} — ${p.subtitle.take(48)}", p.accentArgb) {
                            onRequestPostureChange?.invoke(p) ?: run {
                                SenviaGuardEngine.activePosture = p
                                rebuild()
                            }
                        }
                    }
                }
                section("Rules & bulk Guard actions") { body ->
                    action(body, if (rules.defaultDenyThirdParty) "✓ Auto-Block New 3rd-Party Apps: ON" else "Auto-Block New 3rd-Party Apps: OFF", SenviaUiChrome.ACCENT_GOLD) {
                        rules.setDefaultDenyThirdParty(!rules.defaultDenyThirdParty)
                        if (rules.enabled) onApplyRulesToService?.invoke()
                        rebuild()
                    }
                    action(body, "Block All 3rd-Party Apps on Wi-Fi & Cell", Color.parseColor("#EF4444")) {
                        val userApps = cachedApps.filter { !it.isSystemPackage }.map { it.packageName }
                        rules.restrictAllPackages(userApps)
                        onToggleGuardVpn?.invoke(true)
                        rebuild()
                    }
                    action(body, "Clear All Per-App Restrictions", Color.parseColor("#22C55E")) {
                        rules.clearAllRestrictions()
                        if (rules.enabled) onApplyRulesToService?.invoke()
                        rebuild()
                    }
                    action(body, "Saved rule count (${SenviaGuardEngine.rememberedRuleCount(context)})") {
                        val v3Loaded = SenviaGuardRuleRepositoryV3(context).load()?.size ?: 0
                        notifyText(
                            "Port rules: ${SenviaGuardEngine.rememberedRuleCount(context)}\n" +
                                "Atomic V3 repo rules: $v3Loaded\n" +
                                "Wi-Fi blocked apps: ${rules.blockedWifiPackages().size}\n" +
                                "Mobile blocked apps: ${rules.blockedMobilePackages().size}\n" +
                                "Rule seal: ${rules.integrityStatusSummary()}",
                        )
                    }
                    action(body, "Export rules & connection list") {
                        val result = SenviaGuardEngine.exportNetworkRulesAndList(context)
                        notifyText("Export targets: ${result.first.name} and ${result.second.name}.")
                    }
                }
            }
            else -> {
                section("Security diagnostics") { body ->
                    action(body, "🔒 App Component & Integrity Seal Audit", Color.parseColor("#22C55E")) {
                        val report = SenviaAppIntegrityHardener.auditComponentIntegrity(context)
                        notifyText(report.summary)
                    }
                    action(body, "Run network socket test (Async)") {
                        SenviaGuardEngine.runNetworkSocketTestAsync(context) { notifyText(it) }
                    }
                    action(body, "Run Guard integrity scan (Async)") {
                        SenviaGuardEngine.runGuardIntegrityScanAsync(context) { notifyText(it.summary) }
                    }
                    action(body, "Run V3 Evidence-Aware Audit") {
                        val findings = SenviaGuardEngine.runZeroTrustSecurityAudit(context, rules, emptyList())
                        notifyText(findings.joinToString("\n\n") { "[${it.severity}] ${it.title}\n${it.detail}" })
                    }
                    action(body, "Local endpoint SSRF diagnostic (127.0.0.1:8088)") {
                        notifyText(SenviaGuardEngine.diagnoseEndpointAndPortRule(context, "127.0.0.1:8088"))
                    }
                    action(body, "Evaluate V3 policy for sample socket (:445)") {
                        val res = SenviaGuardEngine.evaluatePolicyV3(
                            context = context,
                            packageName = "com.example.probe",
                            protocol = "TCP",
                            port = 445,
                            endpoint = "192.168.1.42:445",
                            isSystemPackage = false,
                        )
                        notifyText("V3 Policy Evaluation (:445 LAN):\nDecision: ${res.decision}\nReason: ${res.reason}\nEvidence: ${res.evidence}")
                    }
                }
            }
        }
    }
}
