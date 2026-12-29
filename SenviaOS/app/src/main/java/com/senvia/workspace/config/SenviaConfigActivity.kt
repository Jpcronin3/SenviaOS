package com.senvia.workspace.config

import android.text.TextUtils
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.R
import com.senvia.workspace.android.SenviaOpenSourceManager
import com.senvia.workspace.audio.EngineEarArbitrator
import com.senvia.workspace.audio.EngineEarModelCatalog
import com.senvia.workspace.audio.SenviaSpeechCommandOverlay
import com.senvia.workspace.audio.SenviaSystemTts
import com.senvia.workspace.hardware.SenviaHardwareCatalogOverlay
import com.senvia.workspace.hardware.SenviaRpiHardwareControlOverlay
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.docs.SenviaDocsAndRegistry
import com.senvia.workspace.files.SenviaOcrEngine
import com.senvia.workspace.log.SenviaCrashRecorder
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.shell.SenviaWallpaperSync
import com.senvia.workspace.ui.SenviaDialerAndRolesConciergeOverlay
import com.senvia.workspace.ui.SenviaLockScreenGuard
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaThemePreset
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaWrapFlowLayout
import com.senvia.workspace.ui.WorkspaceNavBar
import com.senvia.workspace.webui.SentiaBrainConfig
import com.senvia.workspace.webui.SenviaLlmBridge
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONObject

class SenviaConfigActivity : Activity() {

    private var activeScrollView: ScrollView? = null
    private var selectedDomainFilter: String = DOMAIN_ALL
    private val collapsedSections: HashSet<String> = HashSet()

    companion object {
        const val DOMAIN_ALL = "ALL"
        const val DOMAIN_CANOPY = "CANOPY"
        const val DOMAIN_LANG_VOICE = "LANG_VOICE"
        const val DOMAIN_SIMS_OBD = "SIMS_OBD"
        const val DOMAIN_AI_CODE = "AI_CODE"
        const val DOMAIN_SYSTEM_DOCS = "SYSTEM_DOCS"
        private const val REQ_PICK_LOCK_WALLPAPER = 4109
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SenviaUiChrome.applyImmersiveSystemBars(this)
        renderUi()
        triggerBackgroundProbeRefresh()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_LOCK_WALLPAPER && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                this.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            com.senvia.workspace.ui.SenviaCustomLockScreenPrefs.setCustomWallpaperUri(this, uri.toString())
            com.senvia.workspace.ui.SenviaCustomLockScreenPrefs.setBackdropStyle(
                this,
                com.senvia.workspace.ui.SenviaLockBackdropStyle.WALLPAPER_SCRIM,
            )
            Toast.makeText(this, "🖼 Custom Lock Screen wallpaper saved!", Toast.LENGTH_SHORT).show()
            renderUi()
        }
    }

    @Suppress("DEPRECATION")
    private fun launchCustomLockWallpaperPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            this.addCategory(Intent.CATEGORY_OPENABLE)
            this.type = "image/*"
            this.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        runCatching {
            this.startActivityForResult(intent, REQ_PICK_LOCK_WALLPAPER)
        }.onFailure {
            Toast.makeText(this, "No image picker available on device", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        triggerBackgroundProbeRefresh()
    }

    private fun triggerBackgroundProbeRefresh() {
        SenviaComponentManager.refreshProbeCacheAsync(this) {
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#componentProbeRefresh") {
                renderUi()
            }
        }
        SenviaOpenSourceManager.refreshToolsCacheAsync(this) {
            SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#ossToolsProbeRefresh") {
                renderUi()
            }
        }
    }

    private fun renderUi() {
        if (!SenviaSafeUi.isActivityAlive(this)) return
        val savedScrollY = activeScrollView?.scrollY ?: 0
        SenviaUiChrome.applyImmersiveSystemBars(this)
        val ws = SenviaWorkspaceRoot.get(this)
        val tf = SenviaPreferences.activeTypeface(this)
        val snap = ws.shellConfig.current

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            setPadding(16, 28, 16, 16)
        }
        root.addView(WorkspaceNavBar.create(this, activeTab = "config"))

        // Organized 6-Domain Configuration Hub Bar + Collapse/Expand Controls
        val domainSummaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.PRIMARY_CYAN, 16f, 1)
            setPadding(14, 10, 14, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 8 }
        }
        val topHdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topHdrRow.addView(TextView(this).apply {
            typeface = tf
            textSize = 11.0f
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "SYSTEM CONFIGURATION // ORGANIZED BY DOMAIN (${SenviaAppVersion.bannerTag(context)})"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val allSectionKeys = listOf("S0", "S0A", "S0B", "S0C", "S0D", "S0E", "S1", "S2", "S3", "S4", "S5", "S5B", "S6")
        val anyCollapsed = collapsedSections.isNotEmpty()
        topHdrRow.addView(choicePill(if (anyCollapsed) "▾ Expand All" else "▴ Compact Cards", anyCollapsed, tf) {
            if (anyCollapsed) {
                collapsedSections.clear()
            } else {
                collapsedSections.addAll(allSectionKeys)
            }
            activeScrollView?.scrollTo(0, 0)
            renderUi()
        })
        val domainTabs = listOf(
            DOMAIN_ALL to "⊞ All Domains (13)",
            DOMAIN_CANOPY to "🎨 Canopy & Display",
            DOMAIN_LANG_VOICE to "🌐 Language & Voice",
            DOMAIN_SIMS_OBD to "🏎 Sims & OBD Cockpit",
            DOMAIN_AI_CODE to "🧠 Sentia AI & Runtimes",
            DOMAIN_SYSTEM_DOCS to "🛡 System, Audio & Docs",
        )
        val cfgToolboxBtn = choicePill("⚙ Options ▾", true, tf) {}
        cfgToolboxBtn.setOnClickListener { anchorView ->
            SenviaTwoLayerToolboxPopup.show(
                context = this,
                anchor = anchorView,
                title = "CONFIG HUB // OPTIONS & ACTIONS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "View Options",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "▾ Expand All Domain Cards" },
                                activeProvider = { collapsedSections.isEmpty() },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                collapsedSections.clear()
                                activeScrollView?.scrollTo(0, 0)
                                renderUi()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "▴ Compact All Domain Cards" },
                                activeProvider = { collapsedSections.isNotEmpty() },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                                closeOnSelect = true,
                            ) {
                                collapsedSections.addAll(allSectionKeys)
                                activeScrollView?.scrollTo(0, 0)
                                renderUi()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Hardware, Roles & Tools",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🏠 Preferred Home & Phone Roles" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { SenviaDialerAndRolesConciergeOverlay.open(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🔄 Check System Update" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { SenviaSystemUpdateOverlay.open(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🎤 Voice Command & Inference" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { SenviaSpeechCommandOverlay.open(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🤖 RPi PID / Servo / Motor" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) { SenviaRpiHardwareControlOverlay.open(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🖧 Compute Cluster Mesh (:8105)" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { com.senvia.workspace.net.SenviaClusterMeshOverlay.open(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧭 Limit Stops & Component Catalog" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                                closeOnSelect = true,
                            ) { SenviaHardwareCatalogOverlay.open(this) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🧠 Mind/RAM Treemap & Disk I/O" },
                                accentArgb = 0xFF2DD4BF.toInt(),
                                closeOnSelect = true,
                            ) { com.senvia.workspace.files.SenviaDiskIoAndTreemapStudioOverlay.open(this, "RAM_MIND") },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "💿 Custom ROM & Treble GSI Forge" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { com.senvia.workspace.core.SenviaCustomRomForgeOverlay.open(this) },
                        ),
                    ),
                ),
            )
        }
        topHdrRow.addView(cfgToolboxBtn)
        domainSummaryCard.addView(topHdrRow)

        val domRow = SenviaWrapFlowLayout(this, 5f, 5f).apply {
            setPadding(0, 6, 0, 2)
        }
        for ((dKey, dTitle) in domainTabs) {
            val isSel = selectedDomainFilter == dKey
            domRow.addView(choicePill(dTitle, isSel, tf) {
                selectedDomainFilter = dKey
                collapsedSections.clear()
                activeScrollView?.scrollTo(0, 0)
                renderUi()
            })
        }
        domainSummaryCard.addView(domRow)
        root.addView(domainSummaryCard)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = 10
            }
        }
        activeScrollView = scroll
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setPadding(4, 4, 4, 28)
        }

        fun attachDomainSection(secKey: String, domainTag: String, domainBadge: String, headerView: TextView, bodyCard: LinearLayout) {
            val domainMatch = (selectedDomainFilter == DOMAIN_ALL || selectedDomainFilter == domainTag)
            if (!domainMatch) {
                headerView.visibility = android.view.View.GONE
                bodyCard.visibility = android.view.View.GONE
            } else {
                val isCollapsed = collapsedSections.contains(secKey)
                val rawTitle = headerView.text.toString()
                headerView.text = "${if (isCollapsed) "[+] " else "[-] "}$rawTitle  [$domainBadge]"
                headerView.background = SenviaUiChrome.roundedPanel(0xFF081A20.toInt(), SenviaUiChrome.BORDER_TEAL, 13f, 1)
                headerView.setPadding(14, 11, 14, 11)
                (headerView.layoutParams as? LinearLayout.LayoutParams)?.apply {
                    topMargin = 8
                    bottomMargin = 4
                } ?: run {
                    headerView.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = 8
                        bottomMargin = 4
                    }
                }
                bodyCard.visibility = if (isCollapsed) android.view.View.GONE else android.view.View.VISIBLE
                headerView.setOnClickListener {
                    if (collapsedSections.contains(secKey)) collapsedSections.remove(secKey) else collapsedSections.add(secKey)
                    renderUi()
                }
            }
            col.addView(headerView)
            col.addView(bodyCard)
        }

        // Section 0: Systemwide Visual Themes & Global Typography (applies live across Shell, Workspace & All 3D Simulators)
        val hdrS0 = sectionHeader("0. SYSTEMWIDE VISUAL THEMES & GLOBAL FONTS", tf)
        val themeCard = cardContainer()
        val curTheme = SenviaPreferences.themePreset(this)
        themeCard.addView(subLabel("Active Theme: ${curTheme.label}", tf))

        for (preset in SenviaThemePreset.values()) {
            val selected = preset == curTheme
            val swatchBorder = Color.parseColor(preset.primaryHex)
            val swatchFill = if (selected) preset.cardTopArgb else Color.parseColor(preset.deepHex)
            themeCard.addView(
                Button(this).apply {
                    text = "${if (selected) "● " else "○ "}${preset.label}  [${preset.primaryHex} / ${preset.accentHex}]"
                    typeface = tf
                    textSize = 11f
                    isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    minHeight = 0; minimumHeight = 0
                    setPadding(16, 12, 16, 12)
                    background = SenviaUiChrome.roundedPanel(
                        fillColor = swatchFill,
                        strokeColor = swatchBorder,
                        radiusPx = 15f,
                        strokeWidthPx = if (selected) 2 else 1,
                    )
                    setTextColor(Color.parseColor(preset.textHex))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { setMargins(0, 4, 0, 4) }
                    setOnClickListener {
                        SenviaPreferences.setThemePreset(this@SenviaConfigActivity, preset, ws.shellConfig.configFile)
                        ws.shellConfig.reloadNow()
                        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                        ws.telemetry.forceBumpAll()
                        Toast.makeText(this@SenviaConfigActivity, "Applied theme: ${preset.label}", Toast.LENGTH_SHORT).show()
                        renderUi()
                    }
                }
            )
        }

        val crtQuickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 6, 0, 6)
        }
        crtQuickRow.addView(choicePill("Amber CRT + Digital Font", curTheme == SenviaThemePreset.RETRO_AMBER_CRT, tf) {
            SenviaPreferences.setThemePreset(this, SenviaThemePreset.RETRO_AMBER_CRT, ws.shellConfig.configFile)
            ws.shellConfig.reloadNow()
            ws.shellRenderer.invalidateAll(ws.shellConfig.current)
            ws.telemetry.forceBumpAll()
            Toast.makeText(this, "Amber CRT (Orange & Black) + Retro Digital Font active!", Toast.LENGTH_SHORT).show()
            renderUi()
        })
        crtQuickRow.addView(choicePill("Green CRT + Digital Font", curTheme == SenviaThemePreset.RETRO_GREEN_CRT, tf) {
            SenviaPreferences.setThemePreset(this, SenviaThemePreset.RETRO_GREEN_CRT, ws.shellConfig.configFile)
            ws.shellConfig.reloadNow()
            ws.shellRenderer.invalidateAll(ws.shellConfig.current)
            ws.telemetry.forceBumpAll()
            Toast.makeText(this, "Green CRT (Phosphor & Black) + Retro Digital Font active!", Toast.LENGTH_SHORT).show()
            renderUi()
        })
        themeCard.addView(crtQuickRow)

        val curHomeMode = SenviaPreferences.shellHomeMode(this)
        val homeModeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.ACCENT_GOLD, 14f, 1)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, 8, 0, 8) }
        }
        homeModeBox.addView(subLabel("Shell Homescreen Mode: ${com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.homeLayoutMode(this).label}", tf))
        val homeModeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        homeModeRow.addView(choicePill("Canopy Cockpit (3D Core)", curHomeMode == SenviaPreferences.HOME_MODE_CANOPY, tf) {
            com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(this, com.senvia.workspace.shell.AlternateHomeLayoutMode.LIVING_CANOPY)
            renderUi()
        })
        homeModeRow.addView(choicePill("Simple Tile Grid (+ Apps)", curHomeMode == SenviaPreferences.HOME_MODE_SIMPLE && com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.homeLayoutMode(this) == com.senvia.workspace.shell.AlternateHomeLayoutMode.SIMPLE_TILE_GRID, tf) {
            com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(this, com.senvia.workspace.shell.AlternateHomeLayoutMode.SIMPLE_TILE_GRID)
            renderUi()
        })
        homeModeBox.addView(homeModeRow)
        val altHomeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 6, 0, 2) }
        val activeAlt = com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.homeLayoutMode(this)
        altHomeRow.addView(choicePill("⬡ Cognitive Hex Cockpit", activeAlt == com.senvia.workspace.shell.AlternateHomeLayoutMode.COGNITIVE_HEX_COCKPIT, tf) {
            com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(this, com.senvia.workspace.shell.AlternateHomeLayoutMode.COGNITIVE_HEX_COCKPIT)
            renderUi()
        })
        altHomeRow.addView(choicePill("✦ Steward Console Altar", activeAlt == com.senvia.workspace.shell.AlternateHomeLayoutMode.STEWARD_CONSOLE_ALTAR, tf) {
            com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.setHomeLayoutMode(this, com.senvia.workspace.shell.AlternateHomeLayoutMode.STEWARD_CONSOLE_ALTAR)
            renderUi()
        })
        homeModeBox.addView(altHomeRow)
        val activeWatch = com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.watchFaceStyle(this)
        homeModeBox.addView(subLabel("Watch Face Style (Compact / Wearable): ${activeWatch.label}", tf))
        val watchFaceRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 2, 0, 6) }
        for (wf in com.senvia.workspace.shell.WatchFaceStyle.values()) {
            watchFaceRow.addView(choicePill(wf.label.substringBefore(" "), activeWatch == wf, tf) {
                com.senvia.workspace.shell.SenviaWatchFaceAndHomeLayouts.setWatchFaceStyle(this, wf)
                renderUi()
            })
        }
        homeModeBox.addView(watchFaceRow)
        homeModeBox.addView(actionBtn("+ Add / Manage Simple Homescreen Apps...", SenviaUiChrome.PRIMARY_CYAN, tf) {
            com.senvia.workspace.shell.SimpleShellHomeView.showAddAppsDialog(this) { renderUi() }
        })
        themeCard.addView(homeModeBox)

        val softSpecsOn = SenviaPreferences.softHomeSpecsDisplay(this)
        themeCard.addView(
            Switch(this).apply {
                text = "Softer Low-Glare Computer Spec Display on Home Page (After-Dusk Comfort) "
                typeface = tf
                textSize = 11.4f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 10, 4, 8)
                isChecked = softSpecsOn
                setOnCheckedChangeListener { _, enabled ->
                    SenviaPreferences.setSoftHomeSpecsDisplay(this@SenviaConfigActivity, enabled)
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    ws.telemetry.forceBumpAll()
                    renderUi()
                }
            }
        )

        val natureOn = SenviaPreferences.natureModifierEnabled(this)
        val birdCount = SenviaPreferences.natureBirdCount(this)
        val flowerStyle = SenviaPreferences.natureFlowerStyle(this)
        themeCard.addView(
            subLabel(
                "Living Canopy Nature Modifier: ${if (natureOn) "ACTIVE (Forest Emerald + Vines, Wildflowers & $birdCount AI Birds)" else "OFF"}",
                tf,
            )
        )
        themeCard.addView(
            actionBtn(
                if (natureOn) "● Living Canopy Green Modifier: ON (Vines, Small Flowers & AI Birds)"
                else "○ Activate Living Canopy Green Modifier (Vines, Small Flowers & AI Birds)",
                if (natureOn) Color.parseColor("#5EE08E") else SenviaUiChrome.ACCENT_GOLD,
                tf,
            ) {
                val next = !natureOn
                if (next && curTheme != SenviaThemePreset.NATURAL_GREENS) {
                    SenviaPreferences.setThemePreset(this, SenviaThemePreset.NATURAL_GREENS, ws.shellConfig.configFile)
                }
                SenviaPreferences.setNatureModifierEnabled(this, next, ws.shellConfig.configFile)
                ws.shellConfig.reloadNow()
                ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                ws.telemetry.forceBumpAll()
                Toast.makeText(
                    this,
                    if (next) "Living Canopy Nature Modifier active: vines, wildflowers & animated AI birds online!"
                    else "Living Canopy Nature Modifier disabled",
                    Toast.LENGTH_SHORT,
                ).show()
                renderUi()
            }
        )
        themeCard.addView(
            Switch(this).apply {
                text = "Overlay Green Vine, Wildflower & AI Bird Modifier on Current Theme "
                typeface = tf
                textSize = 11.4f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 8, 4, 8)
                isChecked = natureOn
                setOnCheckedChangeListener { _, enabled ->
                    SenviaPreferences.setNatureModifierEnabled(this@SenviaConfigActivity, enabled, ws.shellConfig.configFile)
                    ws.shellConfig.reloadNow()
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    ws.telemetry.forceBumpAll()
                    renderUi()
                }
            }
        )
        val aiBirdsOn = SenviaPreferences.aiBirdsEnabled(this)
        themeCard.addView(
            Switch(this).apply {
                text = "Show Autonomous AI Birds & Hummingbirds in Theme "
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 6, 4, 6)
                isChecked = aiBirdsOn
                setOnCheckedChangeListener { _, enabled ->
                    SenviaPreferences.setAiBirdsEnabled(this@SenviaConfigActivity, enabled)
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    ws.telemetry.forceBumpAll()
                    renderUi()
                }
            }
        )
        val birdRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (bc in listOf(0, 2, 4, 6)) {
            val lbl = if (bc == 0) "0 (Off)" else "$bc AI Birds"
            birdRow.addView(choicePill(lbl, birdCount == bc, tf) {
                SenviaPreferences.setNatureBirdCount(this, bc)
                ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                ws.telemetry.forceBumpAll()
                renderUi()
            })
        }
        themeCard.addView(birdRow)

        val flowerScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val flowerRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((fId, fLbl) in listOf(
            SenviaPreferences.FLOWER_STYLE_WILDFLOWER to "Wildflowers (Pink/Gold/White/Violet)",
            SenviaPreferences.FLOWER_STYLE_JASMINE to "Forest Jasmine (White/Dew)",
            SenviaPreferences.FLOWER_STYLE_SUNLIT to "Sunlit Nectar (Gold/Coral)",
        )) {
            flowerRow.addView(choicePill(fLbl, flowerStyle == fId, tf) {
                SenviaPreferences.setNatureFlowerStyle(this, fId)
                ws.telemetry.forceBumpAll()
                renderUi()
            })
        }
        flowerScroll.addView(flowerRow)
        themeCard.addView(flowerScroll)

        themeCard.addView(
            actionBtn(
                "Activate After Dusk + Living Canopy Nature (Fireflies, Reeds & Soft Specs)",
                Color.parseColor("#C7A67B"),
                tf,
            ) {
                SenviaPreferences.setThemePreset(this, SenviaThemePreset.AFTER_DUSK, ws.shellConfig.configFile)
                SenviaPreferences.setSoftHomeSpecsDisplay(this, true)
                SenviaPreferences.setNatureModifierEnabled(this, true, ws.shellConfig.configFile)
                ws.shellConfig.reloadNow()
                ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                ws.telemetry.forceBumpAll()
                Toast.makeText(this, "After Dusk + Living Canopy Nature (Soft Specs, Reeds & Fireflies) active!", Toast.LENGTH_SHORT).show()
                renderUi()
            }
        )

        // Global Font Family & Scale directly inside the Theme Card (applies live across Home, Workspace & All 3D Sims!)
        val fontSubBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF071920.toInt(), SenviaUiChrome.PRIMARY_CYAN, 14f, 1)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 10 }
        }
        val activePreset = SenviaPreferences.fontPreset(this)
        fontSubBox.addView(subLabel("Global Font Family (Systemwide + All 3D Simulators):", tf))

        val presetScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (preset in SenviaPreferences.FontPreset.values()) {
            val sel = preset == activePreset
            presetRow.addView(choicePill(preset.label.substringBefore(" ("), sel, tf) {
                SenviaPreferences.setFontPreset(this, preset)
                ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                ws.telemetry.forceBumpAll()
                renderUi()
            })
        }
        presetScroll.addView(presetRow)
        fontSubBox.addView(presetScroll)

        val customFonts = SenviaPreferences.discoverCustomFonts()
        if (customFonts.isNotEmpty()) {
            fontSubBox.addView(subLabel("Discovered TTF/OTF in /sdcard/Senvia/Config/fonts/:", tf))
            val cfRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val curCustom = SenviaPreferences.customFontPath(this)
            for (f in customFonts.take(4)) {
                cfRow.addView(choicePill(f.name, curCustom == f.absolutePath, tf) {
                    SenviaPreferences.setCustomFontPath(this, f.absolutePath)
                    SenviaPreferences.setFontPreset(this, SenviaPreferences.FontPreset.CUSTOM_TTF)
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    ws.telemetry.forceBumpAll()
                    renderUi()
                })
            }
            fontSubBox.addView(cfRow)
        } else {
            fontSubBox.addView(hintLabel("Tip: Drop any .ttf or .otf into /sdcard/Senvia/Config/fonts/ to load custom fonts.", tf))
        }

        val curScale = SenviaPreferences.fontScale(this)
        fontSubBox.addView(subLabel("Global Font Scale (Systemwide & Simulator HUDs): ${(curScale * 100f).roundToInt()}%", tf))
        val scaleScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val scaleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (pct in listOf(85, 95, 100, 110, 120, 130)) {
            val target = pct / 100f
            scaleRow.addView(choicePill("$pct%", abs(curScale - target) < 0.03f, tf) {
                SenviaPreferences.setFontScale(this, target)
                ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                ws.telemetry.forceBumpAll()
                renderUi()
            })
        }
        scaleScroll.addView(scaleRow)
        fontSubBox.addView(scaleScroll)
        themeCard.addView(fontSubBox)

        attachDomainSection("S0", DOMAIN_CANOPY, "Canopy & Display", hdrS0, themeCard)

        // Section 0A: Human Language & Regional Locale (UI, Google TTS, Tesseract OCR & Sentia AI)
        val hdrS0A = sectionHeader("0A. HUMAN LANGUAGE & REGIONAL LOCALE (13 LANGUAGES + RTL)", tf)
        val langCard = cardContainer()
        val curLangSetting = SenviaLocaleManager.configuredLanguageSetting(this)
        val activeLang = SenviaLocaleManager.activeLanguageSpec(this)
        val langModeTag = if (curLangSetting == SenviaLocaleManager.LANG_AUTO) "System Auto -> ${activeLang.nativeName}" else activeLang.nativeName
        langCard.addView(subLabel("Active Language: $langModeTag (${activeLang.englishName} • ${activeLang.bcp47Tag} • OCR:${activeLang.tesseractCode}${if (activeLang.isRtl) " • RTL" else ""})", tf))

        val quickLangScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 2, 0, 6)
        }
        val quickLangRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickLangRow.addView(choicePill("Auto", curLangSetting == SenviaLocaleManager.LANG_AUTO, tf) {
            SenviaLocaleManager.setConfiguredLanguage(this, SenviaLocaleManager.LANG_AUTO)
            SenviaSystemTts.init(this, forceRebind = false)
            val spec = SenviaLocaleManager.activeLanguageSpec(this)
            SenviaSystemTts.speak(this, spec.ttsReadyGreeting, urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
            renderUi()
        })
        for (spec in SenviaLocaleManager.ALL_LANGUAGES) {
            val isSel = curLangSetting == spec.code
            quickLangRow.addView(choicePill(spec.nativeName, isSel, tf) {
                SenviaLocaleManager.setConfiguredLanguage(this, spec.code)
                SenviaSystemTts.init(this, forceRebind = false)
                SenviaSystemTts.speak(this, spec.ttsReadyGreeting, urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
                Toast.makeText(this, "${spec.nativeName} (${spec.bcp47Tag}) active across UI, TTS, OCR & Sentia", Toast.LENGTH_SHORT).show()
                renderUi()
            })
        }
        quickLangScroll.addView(quickLangRow)
        langCard.addView(quickLangScroll)

        langCard.addView(actionBtn("Choose Human Language (${SenviaLocaleManager.ALL_LANGUAGES.size} Languages incl. HE/YI/AR/EL/UK)...", SenviaUiChrome.PRIMARY_CYAN, tf) {
            SenviaLocaleManager.showLanguagePickerDialog(this) { chosen ->
                SenviaSystemTts.init(this, forceRebind = false)
                SenviaSystemTts.speak(this, chosen.ttsReadyGreeting, urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
                renderUi()
            }
        })
        val curSpecLex = SenviaI18nLexiconAndPhonemes.lexiconFor(SenviaLocaleManager.effectiveLanguageCode(this))
        langCard.addView(actionBtn("🔊 Audition Phonemes: ${curSpecLex.senviaNative} (${curSpecLex.senviaTtsPhoneme}) / ${curSpecLex.sentiaNative} (${curSpecLex.sentiaTtsPhoneme})", SenviaUiChrome.BORDER_TEAL, tf) {
            val phrase = "${curSpecLex.senviaNative} — ${curSpecLex.senviaMeaningGloss}. ${curSpecLex.sentiaNative} — ${curSpecLex.sentiaMeaningGloss}."
            SenviaSystemTts.speak(this, phrase, urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
            Toast.makeText(this, "TTS Phonemes: ${curSpecLex.senviaTtsPhoneme} / ${curSpecLex.sentiaTtsPhoneme}", Toast.LENGTH_SHORT).show()
        })
        langCard.addView(actionBtn("♥ POTOS Biometric Visor & Heartbeat Boot Sync...", 0xFFFF4D6D.toInt(), tf) {
            com.senvia.workspace.audio.PotosBiometricVisorOverlay.openInteractiveVisor(this)
        })
        val ocrPref = SenviaLocaleManager.preferredOcrTesseractCode(this)
        val ocrReadyCount = SenviaOcrEngine.installedOcrPacks(this).size
        langCard.addView(actionBtn("Tesseract OCR Language Packs (Active: $ocrPref • $ocrReadyCount/13 Staged)...", SenviaUiChrome.ACCENT_GOLD, tf) {
            SenviaOcrEngine.showOcrLanguagePacksDialog(this) { renderUi() }
        })
        attachDomainSection("S0A", DOMAIN_LANG_VOICE, "Language & Voice", hdrS0A, langCard)

        // Section 0B: Home Branding, System TTS, Static Tile/Page Builder & Man/License Suite
        val hdrS0B = sectionHeader("0B. HOME BRANDING, TTS, CUSTOM PAGES & MAN/LICENSES", tf)
        val v115Card = cardContainer()
        v115Card.addView(
            Switch(this).apply {
                text = "Remove Branding from Home Page "
                typeface = tf
                textSize = 11.5f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 8, 4, 8)
                isChecked = SenviaPreferences.hideHomeBranding(this@SenviaConfigActivity)
                setOnCheckedChangeListener { _, hide ->
                    SenviaPreferences.setHideHomeBranding(this@SenviaConfigActivity, hide)
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    ws.telemetry.forceBumpAll()
                }
            }
        )
        v115Card.addView(
            Switch(this).apply {
                text = "Enable System TTS Communication "
                typeface = tf
                textSize = 11.5f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 8, 4, 10)
                isChecked = SenviaPreferences.systemTtsEnabled(this@SenviaConfigActivity)
                setOnCheckedChangeListener { _, enabled ->
                    SenviaPreferences.setSystemTtsEnabled(this@SenviaConfigActivity, enabled)
                    if (enabled) SenviaSystemTts.speak(this@SenviaConfigActivity, "Google TTS voice online.", urgentFlush = true)
                }
            }
        )
        val curTtsEng = SenviaPreferences.ttsEngineMode(this)
        val curGender = SenviaPreferences.ttsVoiceGender(this)
        v115Card.addView(subLabel("TTS Engine: $curTtsEng • Voice: $curGender (${String.format(java.util.Locale.US, "%.2fx", SenviaPreferences.ttsGooglePitch(this))} pitch)", tf))
        val ttsEngRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((eId, eLbl) in listOf(
            SenviaPreferences.TTS_ENGINE_GOOGLE to "Google TTS (com.google.android.tts)",
            SenviaPreferences.TTS_ENGINE_ANDROID_SYSTEM to "System Default TTS",
        )) {
            ttsEngRow.addView(choicePill(eLbl, curTtsEng == eId, tf) {
                SenviaPreferences.setTtsEngineMode(this, eId)
                SenviaSystemTts.init(this, forceRebind = true)
                SenviaSystemTts.speak(this, "Google speech engine active.", urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
                renderUi()
            })
        }
        v115Card.addView(ttsEngRow)
        val ttsVoiceRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((gId, gLbl) in listOf(
            SenviaPreferences.TTS_GENDER_MALE to "Male Voice",
            SenviaPreferences.TTS_GENDER_FEMALE to "Female Voice",
        )) {
            ttsVoiceRow.addView(choicePill(gLbl, curGender == gId, tf) {
                SenviaPreferences.setTtsVoiceGender(this, gId)
                SenviaSystemTts.speak(this, "Google ${gId.lowercase(java.util.Locale.US)} voice selected.", urgentFlush = true, forceSpeakEvenIfSystemMuted = true)
                renderUi()
            })
        }
        v115Card.addView(ttsVoiceRow)

        val pitchTare = SenviaPreferences.imuPitchTareDeg(this)
        val rollTare = SenviaPreferences.imuRollTareDeg(this)
        v115Card.addView(subLabel("3D Horizon Cube Zero-Level Tare: Pitch ${String.format(java.util.Locale.US, "%+.1f°", pitchTare)} • Roll ${String.format(java.util.Locale.US, "%+.1f°", rollTare)} (SO(3) No-Flip)", tf))
        val imuTareRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        imuTareRow.addView(choicePill("Tare 0° Flat Now", false, tf) {
            ws.telemetry.tareCurrentPoseAsZeroLevel()
            Toast.makeText(this, "Zeroed 3D Orientation Cube to 0° Pitch / 0° Roll", Toast.LENGTH_SHORT).show()
            renderUi()
        })
        imuTareRow.addView(choicePill("-7° Cam Bump", kotlin.math.abs(pitchTare + 7.0f) < 0.2f, tf) {
            SenviaPreferences.setImuPitchTareDeg(this, -7.0f)
            SenviaPreferences.setImuRollTareDeg(this, 0.0f)
            ws.telemetry.forceBumpAll()
            renderUi()
        })
        imuTareRow.addView(choicePill("0° Raw Sensor", kotlin.math.abs(pitchTare) < 0.2f && kotlin.math.abs(rollTare) < 0.2f, tf) {
            SenviaPreferences.setImuPitchTareDeg(this, 0.0f)
            SenviaPreferences.setImuRollTareDeg(this, 0.0f)
            ws.telemetry.forceBumpAll()
            renderUi()
        })
        v115Card.addView(imuTareRow)
        val curEarMode = SenviaPreferences.engineEarMode(this)
        v115Card.addView(subLabel("Engine Ear Spoof Arbitration: $curEarMode", tf))
        val earModeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((mId, mLbl) in listOf(
            SenviaPreferences.EAR_MODE_AURAL_PRIMARY_OPTICAL to "Aural Primary + Q15.16 Optical",
            SenviaPreferences.EAR_MODE_AURAL_ONLY to "Aural Primary Only",
        )) {
            earModeRow.addView(choicePill(mLbl, curEarMode == mId, tf) {
                SenviaPreferences.setEngineEarMode(this, mId)
                renderUi()
            })
        }
        v115Card.addView(earModeRow)
        v115Card.addView(subLabel("Custom Canopy Tiles (Tap Open • ▲/▼ Rearrange • Edit • ✕ Remove):", tf))
        v115Card.addView(SenviaDocsAndRegistry.buildCfgTileManagerList(this) {
            renderUi()
        })
        v115Card.addView(actionBtn("+ Add Static Tile / Custom Page (Registry)", SenviaUiChrome.PRIMARY_CYAN, tf) {
            SenviaDocsAndRegistry.showAddTileDialog(this) {
                Toast.makeText(this, "Saved static tile to Home Canopy", Toast.LENGTH_SHORT).show()
                renderUi()
            }
        })
        v115Card.addView(actionBtn("Load Optional Diagnostic Starter Tiles (senvia_custom_pages.json)", SenviaUiChrome.BORDER_TEAL, tf) {
            val count = SenviaDocsAndRegistry.seedStarterTiles(this, overwrite = true)
            Toast.makeText(this, "Loaded $count optional diagnostic tiles", Toast.LENGTH_SHORT).show()
            renderUi()
        })
        v115Card.addView(actionBtn("⊞ Home Objects & Media Slot...", SenviaUiChrome.PRIMARY_CYAN, tf) {
            com.senvia.workspace.shell.SenviaHomeObjectTileHandler.showHomeObjectsDialog(this) {
                renderUi()
            }
        })
        v115Card.addView(actionBtn("Simple Homescreen Apps (+ Add / Remove)...", SenviaUiChrome.ACCENT_GOLD, tf) {
            com.senvia.workspace.shell.SimpleShellHomeView.showAddAppsDialog(this) {
                renderUi()
            }
        })
        if (SenviaDocsAndRegistry.listCustomTiles(this).isNotEmpty()) {
            v115Card.addView(actionBtn("Clear All Active Home Tiles", SenviaUiChrome.MUTED_SLATE, tf) {
                SenviaDocsAndRegistry.writeAllTiles(this, emptyList())
                Toast.makeText(this, "Cleared all custom tiles from Home Canopy", Toast.LENGTH_SHORT).show()
                renderUi()
            })
        }
        v115Card.addView(actionBtn("Edit Sentia AI Introduction & System Script (sentia_intro_script.md)", SenviaUiChrome.PRIMARY_CYAN, tf) {
            SentiaBrainConfig.showIntroScriptDialog(this)
        })
        v115Card.addView(actionBtn("Open Documentation, Man Pages & Package/Language Licenses", SenviaUiChrome.ACCENT_GOLD, tf) {
            SenviaDocsAndRegistry.openDocsOverlay(this)
        })
        v115Card.addView(actionBtn("Open POTOS Cultural Heritage Preservation Covenant", SenviaUiChrome.PRIMARY_CYAN, tf) {
            SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_HERITAGE_COVENANT)
        })
        v115Card.addView(actionBtn("Open POTOS Heritage Bundled Textual Sources Index (23 Dossiers)", SenviaUiChrome.PRIMARY_CYAN, tf) {
            SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_HERITAGE_SOURCES)
        })
        v115Card.addView(actionBtn("Open Credits & Lineage (John Patrick Cronin III • M365 Copilot • Gemini • Claude • Antigravity • All Before Us)", SenviaUiChrome.ACCENT_GOLD, tf) {
            SenviaDocsAndRegistry.openDocsOverlay(this, SenviaDocsAndRegistry.DOC_ASSET_CREDITS)
        })
        v115Card.addView(com.senvia.workspace.docs.buildSquareDonateEmbedView(this))
        attachDomainSection("S0B", DOMAIN_LANG_VOICE, "Voice, Tiles & Docs", hdrS0B, v115Card)

        // Section 0C: Crash Recorder & Navigation Lifecycle Diagnostics
        val hdrS0C = sectionHeader("0C. CRASH RECORDER & NAVIGATION DIAGNOSTICS", tf)
        val crashCard = cardContainer()
        val hasCrash = SenviaCrashRecorder.hasRecordedCrash(this)
        val crashStatusBadge = if (hasCrash) "RECORDED FAULT AVAILABLE" else "CLEAN (0 CRASHES / 0 UI FAULTS)"
        crashCard.addView(
            subLabel(
                "Diagnostics Status: $crashStatusBadge\n" +
                    "Navigation Mode: singleTop + REORDER_TO_FRONT (0ms Transition • Off-UI Cache)\n" +
                    "Internal Log: ${SenviaCrashRecorder.internalLastCrashFile(this).absolutePath}",
                tf,
            )
        )
        crashCard.addView(
            actionBtn(
                if (hasCrash) "View Recorded Crash & UI Fault Diagnostics Log..." else "View Crash Diagnostics & Navigation Breadcrumbs...",
                if (hasCrash) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                tf,
            ) {
                SenviaCrashRecorder.showCrashLogViewerDialog(this) { renderUi() }
            }
        )
        if (hasCrash) {
            crashCard.addView(
                actionBtn("Clear Recorded Crash & Fault Logs", SenviaUiChrome.BORDER_TEAL, tf) {
                    SenviaCrashRecorder.clearCrashLogs(this)
                    Toast.makeText(this, "Cleared recorded crash logs", Toast.LENGTH_SHORT).show()
                    renderUi()
                }
            )
        }
        attachDomainSection("S0C", DOMAIN_SYSTEM_DOCS, "System & Diagnostics", hdrS0C, crashCard)

        // Section 0D: Bluetooth OBD-II Connection-Found Auto-Toggle & Display Configuration
        val hdrS0D = sectionHeader("0D. BLUETOOTH OBD-II TELEMETRY, CEL DIAGNOSTICS & COGNITIVE CORE TILE", tf)
        val obdCfgCard = cardContainer()
        val obdSnap = SenviaObdEngine.snapshot
        val obdImp = SenviaObdEngine.useImperialUnits(this)
        val curDispMode = SenviaObdEngine.displayMode(this)
        val autoConn = SenviaObdEngine.autoConnectOnFound(this)
        val keepOnCel = SenviaObdEngine.keepVisibleOnCel(this)
        val curTileStyle = SenviaObdEngine.tileLayoutStyle(this)
        val curStatsPreset = SenviaObdEngine.secondaryStatsPreset(this)
        val showLeds = SenviaObdEngine.showShiftLights(this)
        val showHexArc = SenviaObdEngine.showHexCoreArc(this)
        val showCelPill = SenviaObdEngine.showCelAlertBadge(this)
        val curRedline = SenviaObdEngine.redlineRpm(this)

        val milDesc = if (obdSnap.milIlluminated) "ON (${obdSnap.dtcs.size} DTC)" else "OFF"
        val logDesc = if (obdSnap.loggingActive) "REC (${obdSnap.loggedRows} rows)" else "Standby"
        val visibleNowDesc = if (SenviaObdEngine.shouldShowInCognitiveCore(this)) "SHOWN ON HOME" else "HIDDEN UNTIL CONNECTION FOUND"
        obdCfgCard.addView(
            subLabel(
                "Link: ${obdSnap.connectionState} (${obdSnap.transportKind}) • Home Display: $visibleNowDesc\n" +
                    "Adapter: ${obdSnap.adapterName} • ${obdSnap.rpm} RPM • ${obdSnap.speedDisplay(obdImp)} ${obdSnap.speedUnit(obdImp)} • " +
                    "MIL: $milDesc • CSV Log: $logDesc",
                tf,
            )
        )

        obdCfgCard.addView(subLabel("Home Cognitive Core Visibility Mode:", tf))
        val dispModeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val dispModeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((mVal, mLbl) in listOf(
            SenviaObdEngine.DISPLAY_MODE_AUTO_ON_CONNECT to "Bluetooth Car Only (Auto)",
            SenviaObdEngine.DISPLAY_MODE_HIDDEN to "Hidden (Cockpit Only)",
        )) {
            dispModeRow.addView(choicePill(mLbl, curDispMode == mVal, tf) {
                SenviaObdEngine.setDisplayMode(this, mVal)
                ws.telemetry.forceBumpAll()
                renderUi()
            })
        }
        dispModeScroll.addView(dispModeRow)
        obdCfgCard.addView(dispModeScroll)

        obdCfgCard.addView(
            Switch(this).apply {
                text = "Auto-Connect & Toggle Display ON When Paired Bluetooth OBD-II Dongle Found "
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 8, 4, 6)
                isChecked = autoConn
                setOnCheckedChangeListener { _, on ->
                    SenviaObdEngine.setAutoConnectOnFound(this@SenviaConfigActivity, on)
                    renderUi()
                }
            }
        )
        obdCfgCard.addView(
            Switch(this).apply {
                text = "Keep Display Visible If Check Engine Light (MIL / DTC) Is Active "
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 6, 4, 8)
                isChecked = keepOnCel
                setOnCheckedChangeListener { _, on ->
                    SenviaObdEngine.setKeepVisibleOnCel(this@SenviaConfigActivity, on)
                    ws.telemetry.forceBumpAll()
                    renderUi()
                }
            }
        )

        obdCfgCard.addView(subLabel("Cognitive Core Gauge Layout Style:", tf))
        val styleScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val styleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((sVal, sLbl) in listOf(
            SenviaObdEngine.STYLE_BIO_SPIRAL to "Bio-Spiral Canopy (Concept HUD)",
            SenviaObdEngine.STYLE_TWIN_ARC to "Twin-Arc Gauges (Tach + Speedo)",
            SenviaObdEngine.STYLE_COMPACT_HUD to "Compact HUD Strip",
            SenviaObdEngine.STYLE_HERO_CLUSTER to "Expanded Hero Cluster",
        )) {
            styleRow.addView(choicePill(sLbl, curTileStyle == sVal, tf) {
                SenviaObdEngine.setTileLayoutStyle(this, sVal)
                renderUi()
            })
        }
        styleScroll.addView(styleRow)
        obdCfgCard.addView(styleScroll)

        val curSpeedoMode = SenviaObdEngine.speedometerMode(this)
        obdCfgCard.addView(subLabel("Cockpit Speedometer Display Mode:", tf))
        val speedoModeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((mVal, mLbl) in listOf(
            SenviaObdEngine.SPEEDO_MODE_ANALOG to "Analog Dial (270° Needle)",
            SenviaObdEngine.SPEEDO_MODE_DIGITAL to "Digital HUD Readout",
        )) {
            speedoModeRow.addView(choicePill(mLbl, curSpeedoMode == mVal, tf) {
                SenviaObdEngine.setSpeedometerMode(this, mVal)
                renderUi()
            })
        }
        obdCfgCard.addView(speedoModeRow)

        obdCfgCard.addView(subLabel("Displayed Center Telemetry Fields:", tf))
        val statsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val statsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((pVal, pLbl) in listOf(
            SenviaObdEngine.STATS_THERMAL_ELEC to "Coolant + Volts + Load + MPG",
            SenviaObdEngine.STATS_PERFORMANCE to "Boost/MAP + Timing + Fuel Trims",
            SenviaObdEngine.STATS_MINIMAL to "Minimal (Speed & RPM Only)",
        )) {
            statsRow.addView(choicePill(pLbl, curStatsPreset == pVal, tf) {
                SenviaObdEngine.setSecondaryStatsPreset(this, pVal)
                renderUi()
            })
        }
        statsScroll.addView(statsRow)
        obdCfgCard.addView(statsScroll)

        obdCfgCard.addView(
            Switch(this).apply {
                text = "Show 12-LED Progressive Shift-Light Crown "
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 6, 4, 6)
                isChecked = showLeds
                setOnCheckedChangeListener { _, on ->
                    SenviaObdEngine.setShowShiftLights(this@SenviaConfigActivity, on)
                    renderUi()
                }
            }
        )
        obdCfgCard.addView(
            Switch(this).apply {
                text = "Show Concentric RPM Sweep Ring & Readout on Central Hex Core "
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 6, 4, 6)
                isChecked = showHexArc
                setOnCheckedChangeListener { _, on ->
                    SenviaObdEngine.setShowHexCoreArc(this@SenviaConfigActivity, on)
                    ws.telemetry.forceBumpAll()
                    renderUi()
                }
            }
        )
        obdCfgCard.addView(
            Switch(this).apply {
                text = "Show Check Engine Light (MIL / DTC) Alert Pill on Tile "
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 6, 4, 8)
                isChecked = showCelPill
                setOnCheckedChangeListener { _, on ->
                    SenviaObdEngine.setShowCelAlertBadge(this@SenviaConfigActivity, on)
                    renderUi()
                }
            }
        )

        obdCfgCard.addView(subLabel("Shift-Light & Tachometer Redline RPM: $curRedline RPM", tf))
        val redlineRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (rl in listOf(5500, 6000, 6500, 7000)) {
            redlineRow.addView(choicePill("$rl RPM", curRedline == rl, tf) {
                SenviaObdEngine.setRedlineRpm(this, rl)
                ws.telemetry.forceBumpAll()
                renderUi()
            })
        }
        obdCfgCard.addView(redlineRow)

        val obdUnitRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        obdUnitRow.addView(choicePill("Imperial (MPH / °F / PSI / MPG)", obdImp, tf) {
            SenviaObdEngine.setUseImperialUnits(this, true)
            renderUi()
        })
        obdUnitRow.addView(choicePill("Metric (KM/H / °C / kPa / L/100)", !obdImp, tf) {
            SenviaObdEngine.setUseImperialUnits(this, false)
            renderUi()
        })
        obdCfgCard.addView(obdUnitRow)

        obdCfgCard.addView(actionBtn("Open OBD-II Cockpit Dashboard, CEL / DTC Scanner & Bluetooth Pairing...", SenviaUiChrome.PRIMARY_CYAN, tf) {
            SenviaObdDashboardOverlay.open(this, SenviaObdDashboardOverlay.TAB_COCKPIT)
        })
        obdCfgCard.addView(
            actionBtn(
                if (SenviaObdEngine.isTelemetryLive()) "Disconnect Stream (Toggles Auto Display OFF)" else "Test Connection-Found Auto-Toggle (Start 10 Hz Bench Sim)",
                SenviaUiChrome.ACCENT_GOLD,
                tf,
            ) {
                if (SenviaObdEngine.isTelemetryLive()) {
                    SenviaObdEngine.disconnect()
                } else {
                    SenviaObdEngine.startBenchSimulator(this, injectSampleCelFaults = false)
                }
                ws.telemetry.forceBumpAll()
                renderUi()
            }
        )
        attachDomainSection("S0D", DOMAIN_SIMS_OBD, "Sims & OBD Cockpit", hdrS0D, obdCfgCard)

        // Section 0E: 3D Simulators Studio — Target FPS, Level of Detail & Predictive Calculation Cadence
        com.senvia.workspace.sims.SenviaSimulatorConfig.sync(this)
        val hdrS0E = sectionHeader("0E. 3D SIMULATORS STUDIO — TARGET FPS, LEVEL OF DETAIL & PREDICTIVE CADENCE", tf)
        val simsCfgCard = cardContainer()
        val curSimFps = com.senvia.workspace.sims.SenviaSimulatorConfig.targetFpsCached
        val curSimLod = com.senvia.workspace.sims.SenviaSimulatorConfig.lodPresetCached
        val curSimPred = com.senvia.workspace.sims.SenviaSimulatorConfig.predictorModeCached
        simsCfgCard.addView(
            subLabel(
                "Target FPS: ${curSimFps.detailLabel} • ${curSimLod.shortLabel} • ${curSimPred.shortLabel}",
                tf,
            )
        )

        val simFpsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val simFpsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (fp in com.senvia.workspace.sims.SimTargetFpsPreset.values()) {
            simFpsRow.addView(choicePill(fp.shortLabel, fp == curSimFps, tf) {
                com.senvia.workspace.sims.SenviaSimulatorConfig.setTargetFpsPreset(this, fp)
                renderUi()
            })
        }
        simFpsScroll.addView(simFpsRow)
        simsCfgCard.addView(simFpsScroll)

        val simLodScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val simLodRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (lp in com.senvia.workspace.sims.SimLodPreset.values()) {
            simLodRow.addView(choicePill(lp.shortLabel, lp == curSimLod, tf) {
                com.senvia.workspace.sims.SenviaSimulatorConfig.setLodPreset(this, lp)
                renderUi()
            })
        }
        simLodScroll.addView(simLodRow)
        simsCfgCard.addView(simLodScroll)

        val simPredScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val simPredRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (pm in com.senvia.workspace.sims.SimPredictorMode.values()) {
            simPredRow.addView(choicePill(pm.shortLabel, pm == curSimPred, tf) {
                com.senvia.workspace.sims.SenviaSimulatorConfig.setPredictorMode(this, pm)
                renderUi()
            })
        }
        simPredScroll.addView(simPredRow)
        simsCfgCard.addView(simPredScroll)

        simsCfgCard.addView(
            Switch(this).apply {
                text = "Invert Flight Simulator Yoke Pitch Axis (Push Up = Pitch Up) "
                typeface = tf
                textSize = 11.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 8, 4, 8)
                isChecked = com.senvia.workspace.sims.SenviaSimulatorConfig.invertFlightPitchCached
                setOnCheckedChangeListener { _, enabled ->
                    com.senvia.workspace.sims.SenviaSimulatorConfig.setInvertFlightPitch(this@SenviaConfigActivity, enabled)
                }
            }
        )

        simsCfgCard.addView(
            actionBtn(
                "✈ Launch 3D Flight Simulator (Through & Above Clouds + Day/Night Starfield)...",
                SenviaUiChrome.ACCENT_GOLD,
                tf,
            ) {
                com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.open(
                    this,
                    com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_FLIGHT,
                )
            }
        )
        simsCfgCard.addView(
            actionBtn(
                "🏎 Launch 3D Closed-Loop Circuit Car Simulator & Sanctuary World...",
                SenviaUiChrome.PRIMARY_CYAN,
                tf,
            ) {
                com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.open(
                    this,
                    com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_TRACK_CAR,
                )
            }
        )
        attachDomainSection("S0E", DOMAIN_SIMS_OBD, "Sims & OBD Cockpit", hdrS0E, simsCfgCard)

        // Global Typography & Font Scale are consolidated directly inside Section 0 Theme Card above!

        // Section 2: Canopy Surface & Frame Pacing
        val hdrS2 = sectionHeader("2. CANOPY SURFACE & FRAME PACING", tf)
        val canopyCard = cardContainer()

        canopyCard.addView(subLabel("Card Corner Radius: ${snap.cornerRadius.roundToInt()} px", tf))
        val radRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (rVal in listOf(0, 10, 18, 26, 34)) {
            radRow.addView(choicePill("${rVal}px", abs(snap.cornerRadius - rVal) < 2f, tf) {
                mutateRootJsonSurface("cornerRadius", rVal)
                renderUi()
            })
        }
        canopyCard.addView(radRow)

        val curOrient = SenviaPreferences.shellOrientationMode(this)
        canopyCard.addView(subLabel("Canopy Rotation Layout: $curOrient (Lock-Safe GPU Widescreen Split-Deck)", tf))
        canopyCard.addView(
            hintLabel(
                "Android API ${Build.VERSION.SDK_INT} (Rel ${Build.VERSION.RELEASE}) • Target SDK ${applicationInfo.targetSdkVersion} (Edge-to-Edge + 16KB ELF Aligned)",
                tf,
            )
        )
        val orientScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val orientRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((oId, oLbl) in listOf(
            SenviaPreferences.ORIENT_AUTO to "Auto (Lock-Safe)",
            SenviaPreferences.ORIENT_SYSTEM_AUTO to "System Rotate",
            SenviaPreferences.ORIENT_PORTRAIT to "Portrait Lock",
            SenviaPreferences.ORIENT_LANDSCAPE to "Landscape Lock",
        )) {
            orientRow.addView(choicePill(oLbl, curOrient == oId, tf) {
                SenviaPreferences.setShellOrientationMode(this, oId)
                renderUi()
            })
        }
        orientScroll.addView(orientRow)
        canopyCard.addView(orientScroll)

        canopyCard.addView(subLabel("Active Frame Ceiling: ${snap.fps} FPS (0 FPS Idle Dirty-Gate)", tf))
        val fpsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (fpsVal in listOf(15, 24, 30, 60)) {
            fpsRow.addView(choicePill("${fpsVal}fps", snap.fps == fpsVal, tf) {
                mutateRootJsonSurface("fps", fpsVal)
                renderUi()
            })
        }
        canopyCard.addView(fpsRow)

        canopyCard.addView(subLabel("Telemetry Poll Interval: ${snap.sampleMs} ms", tf))
        val pollRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (msVal in listOf(125L, 250L, 500L, 1000L)) {
            pollRow.addView(choicePill("${msVal}ms", snap.sampleMs == msVal, tf) {
                mutateRootJsonSurface("sampleMs", msVal.toInt())
                ws.telemetry.sampleIntervalMs = msVal
                renderUi()
            })
        }
        canopyCard.addView(pollRow)

        // Manufacturer Hardware Compatibility Profiles + Interactive Compass Cube Gesture Guide
        val hwBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF07171D.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f, 1)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 10 }
        }
        val curHwProfile = SenviaHardwareProfileManager.selectedProfile(this)
        val effHwProfile = SenviaHardwareProfileManager.effectiveProfile(this)
        hwBox.addView(subLabel("Manufacturer Hardware Compatibility Profile: ${curHwProfile.shortLabel}", tf))
        hwBox.addView(hintLabel(SenviaHardwareProfileManager.hardwareDiagnosticSummary(this), tf))
        hwBox.addView(hintLabel(effHwProfile.detailSummary, tf))

        val hwScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val hwRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (prof in ManufacturerHardwareProfile.values()) {
            hwRow.addView(choicePill(prof.shortLabel, curHwProfile == prof, tf) {
                SenviaHardwareProfileManager.setSelectedProfile(this, prof)
                Toast.makeText(
                    this,
                    "Hardware Profile: ${SenviaHardwareProfileManager.effectiveProfile(this).shortLabel}",
                    Toast.LENGTH_SHORT,
                ).show()
                renderUi()
            })
        }
        hwScroll.addView(hwRow)
        hwBox.addView(hwScroll)

        hwBox.addView(actionBtn("🧭 Launch Interactive Compass Cube Gesture Guide on Home", SenviaUiChrome.ACCENT_GOLD, tf) {
            val intent = android.content.Intent()
            intent.setClassName(packageName, "com.senvia.workspace.shell.SenviaHomeActivity")
            intent.putExtra("senvia.home.show_gesture_coach", true)
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            runCatching { startActivity(intent) }
        })
        canopyCard.addView(hwBox)

        val lockBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF07171D.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = 10 }
        }
        lockBox.addView(subLabel("Lock Screen & Wake Policy: Passive Stock Android Default (Opt-In Only)", tf))
        lockBox.addView(hintLabel("Background lock/wake processes disabled by default • " + SenviaLockScreenGuard.statusSummary(this), tf))

        lockBox.addView(Switch(this).apply {
            text = "Suppress Pickup / Lift-to-Wake Lock Screen (Android & Moto Display)"
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            isChecked = SenviaLockScreenGuard.suppressPickupLockEnabled(this@SenviaConfigActivity)
            setPadding(4, 6, 4, 6)
            setOnCheckedChangeListener { _, checked ->
                SenviaLockScreenGuard.applySystemPickupPolicyAsync(this@SenviaConfigActivity, checked) { msg ->
                    SenviaSafeUi.runOnUiIfAlive(this@SenviaConfigActivity, "Cfg#pickupPolicy") {
                        Toast.makeText(this@SenviaConfigActivity, msg, Toast.LENGTH_SHORT).show()
                        renderUi()
                    }
                }
            }
        })
        lockBox.addView(Switch(this).apply {
            text = "Auto-Dismiss Non-Secure Swipe Lock Screen on Canopy Wake"
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            isChecked = SenviaLockScreenGuard.dismissNonSecureKeyguardEnabled(this@SenviaConfigActivity)
            setPadding(4, 6, 4, 6)
            setOnCheckedChangeListener { _, checked ->
                SenviaLockScreenGuard.setDismissNonSecureKeyguardEnabled(this@SenviaConfigActivity, checked)
            }
        })
        lockBox.addView(Switch(this).apply {
            text = "Keep Screen Awake While Canopy Home Shell Is Foremost"
            typeface = tf
            textSize = 11f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            isChecked = SenviaLockScreenGuard.keepCanopyAwakeEnabled(this@SenviaConfigActivity)
            setPadding(4, 6, 4, 6)
            setOnCheckedChangeListener { _, checked ->
                SenviaLockScreenGuard.setKeepCanopyAwakeEnabled(this@SenviaConfigActivity, checked)
                SenviaPreferences.setShellOrientationMode(
                    this@SenviaConfigActivity,
                    SenviaPreferences.shellOrientationMode(this@SenviaConfigActivity),
                )
            }
        })
        val notifAccessOk = com.senvia.workspace.ui.SenviaLockNotificationStore.isNotificationAccessGranted(this)
        lockBox.addView(Switch(this).apply {
            this.text = "Enable Senvia Custom Lock Screen Replacement (Retains Android Notifications & PIN/Biometrics)"
            this.typeface = tf
            this.textSize = 11f
            this.setTextColor(SenviaUiChrome.ACCENT_GOLD)
            this.isChecked = com.senvia.workspace.ui.SenviaCustomLockScreenPrefs.isEnabled(this@SenviaConfigActivity)
            this.setPadding(4, 6, 4, 6)
            this.setOnCheckedChangeListener { _, checked ->
                com.senvia.workspace.ui.SenviaCustomLockScreenPrefs.setEnabled(this@SenviaConfigActivity, checked)
                Toast.makeText(
                    this@SenviaConfigActivity,
                    if (checked) "Senvia Custom Lock Screen ACTIVE — grant Notification Access below for live lock alerts" else "Senvia Custom Lock Screen disabled",
                    Toast.LENGTH_LONG,
                ).show()
                renderUi()
            }
        })
        val lockActionsRow = LinearLayout(this).apply { this.orientation = LinearLayout.HORIZONTAL }
        lockActionsRow.addView(
            actionBtn(
                if (notifAccessOk) "🔔 Notif Access: GRANTED ✓" else "🔔 Grant Notification Access",
                if (notifAccessOk) Color.parseColor("#22C55E") else SenviaUiChrome.ACCENT_GOLD,
                tf,
            ) {
                com.senvia.workspace.ui.SenviaLockNotificationStore.openNotificationAccessSettings(this)
            }.apply {
                this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { this.rightMargin = 6 }
            },
        )
        lockActionsRow.addView(
            actionBtn("🎨 Customize Lock Screen", SenviaUiChrome.ACCENT_GOLD, tf) {
                com.senvia.workspace.ui.SenviaCustomLockScreenPrefs.showCustomizationDialog(
                    context = this,
                    onPickWallpaper = { launchCustomLockWallpaperPicker() },
                    onChanged = { renderUi() },
                )
            }.apply {
                this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply { this.rightMargin = 6 }
            },
        )
        lockActionsRow.addView(
            actionBtn("👁 Preview", SenviaUiChrome.PRIMARY_CYAN, tf) {
                com.senvia.workspace.ui.SenviaCustomLockScreenPrefs.launchPreviewNow(this)
            }.apply {
                this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f)
            },
        )
        lockBox.addView(lockActionsRow)
        lockBox.addView(actionBtn("Sync Lock Screen & Home Wallpaper", SenviaUiChrome.BORDER_TEAL, tf) {
            SenviaWallpaperSync.ensureSyncedAsync(this, force = true) { ok ->
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#wallpaperSync") {
                    Toast.makeText(this, if (ok) "Wallpaper & Lock Screen synced!" else "Wallpaper sync skipped", Toast.LENGTH_SHORT).show()
                }
            }
        })
        canopyCard.addView(lockBox)
        attachDomainSection("S2", DOMAIN_CANOPY, "Canopy & Display", hdrS2, canopyCard)

        // Section 3: Battery Thermal & 3D Geospatial Magnetometer Cube
        val hdrS3 = sectionHeader("3. BATTERY THERMAL & 3D GEOSPATIAL CUBE", tf)
        val sensorCard = cardContainer()

        val useF = SenviaPreferences.useFahrenheit(this)
        sensorCard.addView(subLabel("Battery Temp Readout (${ws.telemetry.formattedBatteryTemp()}):", tf))
        val unitRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        unitRow.addView(choicePill("Fahrenheit (°F)", useF, tf) {
            SenviaPreferences.setUseFahrenheit(this, true)
            ws.telemetry.forceBumpAll()
            renderUi()
        })
        unitRow.addView(choicePill("Celsius (°C)", !useF, tf) {
            SenviaPreferences.setUseFahrenheit(this, false)
            ws.telemetry.forceBumpAll()
            renderUi()
        })
        sensorCard.addView(unitRow)

        sensorCard.addView(
            Switch(this).apply {
                text = "Enable 3D Magnetometer North & Horizon Cube  "
                typeface = tf
                textSize = 11.5f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding(4, 14, 4, 8)
                isChecked = SenviaPreferences.compassEnabled(this@SenviaConfigActivity)
                setOnCheckedChangeListener { _, checked ->
                    SenviaPreferences.setCompassEnabled(this@SenviaConfigActivity, checked)
                    ws.telemetry.stop()
                    ws.telemetry.start()
                }
            }
        )

        val decl = SenviaPreferences.magneticDeclinationDeg(this)
        sensorCard.addView(subLabel("Compass Declination Offset: ${"%+.1f".format(decl)}°", tf))
        val declScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val declRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((lbl, dVal) in listOf("0.0° Mag North" to 0.0f, "+15.5° True N (PNW)" to 15.5f, "+12.0° US West" to 12.0f)) {
            declRow.addView(choicePill(lbl, abs(decl - dVal) < 0.3f, tf) {
                SenviaPreferences.setMagneticDeclinationDeg(this, dVal)
                ws.telemetry.forceBumpAll()
                renderUi()
            })
        }
        declScroll.addView(declRow)
        sensorCard.addView(declScroll)
        attachDomainSection("S3", DOMAIN_SIMS_OBD, "Sensors & Horizon", hdrS3, sensorCard)

        // Section 4: Sentia LLM Runtime & Maintenance
        val hdrS4 = sectionHeader("4. SENTIA LLM RUNTIME & MAINTENANCE", tf)
        val maintCard = cardContainer()

        val curGraphMode = SenviaPreferences.cpuGraphMode(this)
        maintCard.addView(subLabel("Canopy CPU Graph Mode: $curGraphMode (${ws.telemetry.maxTrackedCores} Cores)", tf))
        val gmRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((gId, gLbl) in listOf(SenviaPreferences.CPU_GRAPH_LANES to "Split Lanes (C0..CN)", SenviaPreferences.CPU_GRAPH_OVERLAY to "Overlay + Aggregate")) {
            gmRow.addView(choicePill(gLbl, curGraphMode == gId, tf) {
                SenviaPreferences.setCpuGraphMode(this, gId)
                ws.telemetry.syncCpuGraphPrefs()
                renderUi()
            })
        }
        maintCard.addView(gmRow)

        val curThreads = SenviaPreferences.llmThreads(this)
        val curBatchThreads = SenviaPreferences.llmBatchThreads(this)
        maintCard.addView(subLabel("Live Decode Threads (-t): $curThreads", tf))
        val thRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (th in listOf(1, 2, 3, 4, 6, 8)) {
            thRow.addView(choicePill("-t $th", curThreads == th, tf) {
                SenviaLlmBridge.applyLiveThreadScaling(this, th, curBatchThreads) { msg ->
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#llmThreads") {
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        renderUi()
                    }
                }
                renderUi()
            })
        }
        maintCard.addView(thRow)

        maintCard.addView(subLabel("Live Prefill Batch Threads (-tb): $curBatchThreads", tf))
        val tbRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (tb in listOf(2, 4, 6, 8)) {
            tbRow.addView(choicePill("-tb $tb", curBatchThreads == tb, tf) {
                SenviaLlmBridge.applyLiveThreadScaling(this, curThreads, tb) { msg ->
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#llmBatchThreads") {
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        renderUi()
                    }
                }
                renderUi()
            })
        }
        maintCard.addView(tbRow)

        val curCtx = SenviaPreferences.llmCtxSize(this)
        maintCard.addView(subLabel("Context Window Tokens: $curCtx (supports 6K / 8K with KV q8_0 & Flash-Attn)", tf))
        val ctxRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (cx in listOf(1024, 2048, 4096, 6144, 8192)) {
            val lbl = when (cx) {
                1024 -> "1K"
                2048 -> "2K"
                4096 -> "4K"
                6144 -> "6K"
                8192 -> "8K"
                else -> "$cx"
            }
            ctxRow.addView(choicePill(lbl, curCtx == cx, tf) {
                SenviaPreferences.setLlmCtxSize(this, cx)
                SenviaLlmBridge.ensureInitializedAsync(this, forceRestartServer = true) { msg ->
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#ctxResize") {
                        Toast.makeText(this, "Context set to $lbl ($cx tokens) • $msg", Toast.LENGTH_SHORT).show()
                        renderUi()
                    }
                }
                renderUi()
            })
        }
        maintCard.addView(ctxRow)

        val btnCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 0)
        }
        btnCol.addView(actionBtn("Provision Engine: Verify NDK / Stage ARM64 llama-server & llama-cli", SenviaUiChrome.ACCENT_GOLD, tf) {
            Toast.makeText(this, "Downloading official Android ARM64 llama.cpp...", Toast.LENGTH_SHORT).show()
            SenviaLlmBridge.ensureInitializedAsync(this, forceInstallBinaries = true) { msg ->
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#provisionLlama") {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        })
        btnCol.addView(actionBtn("Repair / Reseed Grove Knowledge Store (ACCEPTED_K)", SenviaUiChrome.PRIMARY_CYAN, tf) {
            val st = ws.grove.repairOrReseed()
            Toast.makeText(this, "Grove: ${st.state.name} (${st.objectCount ?: 0} objects)", Toast.LENGTH_LONG).show()
        })
        // Lock Screen wallpaper sync consolidated into Section 2 Lock Screen & Wake Policy
        btnCol.addView(actionBtn("Reset Desktop Layout to Default (${SenviaAppVersion.bannerTag(this)}) senvia_root.json", SenviaUiChrome.BORDER_TEAL, tf) {
            runCatching {
                val raw = resources.openRawResource(R.raw.senvia_root).bufferedReader().use { it.readText() }
                val cfgFile = ws.shellConfig.configFile
                cfgFile.parentFile?.mkdirs()
                cfgFile.writeText(raw, Charsets.UTF_8)
                SenviaPreferences.setThemePreset(this, SenviaPreferences.themePreset(this), cfgFile)
                ws.shellConfig.reloadNow()
                ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                Toast.makeText(this, "Reset senvia_root.json to default layout", Toast.LENGTH_SHORT).show()
                renderUi()
            }
        })
        maintCard.addView(btnCol)
        attachDomainSection("S4", DOMAIN_AI_CODE, "Sentia AI & Runtimes", hdrS4, maintCard)

        // Section 5: Packed Installers: curl, wget, ollama & EngineEar Models
        val hdrS5 = sectionHeader("5. PACKED INSTALLERS: CURL, WGET, OLLAMA & AUDIO MODELS", tf)
        val packCard = cardContainer()
        val compLines = SenviaComponentManager.peekCorePackCached(this).joinToString("\n") { c ->
            val mark = when {
                c.activeOrRunning -> "[RUN  ]"
                c.installed || c.builtInActive -> "[READY]"
                else -> "[PACK ]"
            }
            "$mark ${c.spec.title} (~${c.spec.sizeEstimateMb} MB)"
        }
        packCard.addView(subLabel(compLines, tf))

        packCard.addView(actionBtn("Install Core Pack: Static ARM64 curl + wget + ollama", SenviaUiChrome.ACCENT_GOLD, tf) {
            Toast.makeText(this, "Staging curl, wget, cacert.pem & ollama...", Toast.LENGTH_SHORT).show()
            SenviaComponentManager.installCorePackAsync(this) { _, msg ->
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#installCorePack") {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    renderUi()
                }
            }
        })

        val ollamaLive = SenviaComponentManager.peekOllamaRunningCached()
        packCard.addView(actionBtn(
            if (ollamaLive) "Stop Local Ollama Daemon (127.0.0.1:11434 LIVE)" else "Start Local Ollama Daemon (127.0.0.1:11434)",
            SenviaUiChrome.PRIMARY_CYAN,
            tf,
        ) {
            SenviaComponentManager.toggleOllamaDaemonAsync(this) { msg ->
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#toggleOllama") {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    renderUi()
                }
            }
        })

        val earDec = EngineEarArbitrator.latestDecision
        packCard.addView(subLabel("EngineEar Worthiness Loop:\n${earDec.reason}", tf))
        val earScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val earRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val autoMode = EngineEarArbitrator.selectionMode(this) == EngineEarArbitrator.Mode.AUTO_WORTHINESS
        earRow.addView(choicePill("AUTO Loop", autoMode, tf) {
            EngineEarArbitrator.setAutoMode(this)
            renderUi()
        })
        for (m in EngineEarModelCatalog.ALL_MODELS) {
            val inst = EngineEarModelCatalog.isInstalled(m)
            val locked = !autoMode && EngineEarArbitrator.lockedModelId(this) == m.id
            earRow.addView(choicePill("${m.shortName} ${if (inst) "✓" else "↓"}", locked, tf) {
                if (inst) {
                    EngineEarArbitrator.lockModel(this, m.id)
                    renderUi()
                } else {
                    Toast.makeText(this, "Downloading ${m.title}...", Toast.LENGTH_SHORT).show()
                    SenviaComponentManager.installAudioModelAsync(this@SenviaConfigActivity, m.id, m.downloadUrl, m.fileName) { _, msg ->
                        SenviaSafeUi.runOnUiIfAlive(this@SenviaConfigActivity, "SenviaConfigActivity#installAudioModel") {
                            Toast.makeText(this@SenviaConfigActivity, msg, Toast.LENGTH_LONG).show()
                            renderUi()
                        }
                    }
                }
            })
        }
        earScroll.addView(earRow)
        packCard.addView(earScroll)
        attachDomainSection("S5", DOMAIN_SYSTEM_DOCS, "Audio Models & Daemons", hdrS5, packCard)

        // Section 5B: On-Device Programming Language Runtimes (Python 3, JavaScript, Lua 5.4, C11 & Shell)
        val hdrS5B = sectionHeader("5B. PROGRAMMING LANGUAGE RUNTIMES (PYTHON 3, JS, LUA, C & SHELL)", tf)
        val langRtCard = cardContainer()
        val rtStates = SenviaComponentManager.peekLanguageRuntimesCached(this)
        val rtSummaryLines = rtStates.joinToString("\n") { st ->
            val badge = when {
                st.installed -> "[READY]"
                st.builtInActive -> "[SHELL]"
                else -> "[PACK ]"
            }
            "$badge ${st.spec.title} (~${st.spec.sizeEstimateMb} MB)\n       -> ${st.resolvedPath}"
        }
        langRtCard.addView(subLabel(rtSummaryLines, tf))

        val rtPillScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 4, 0, 6)
        }
        val rtPillRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (st in rtStates) {
            val shortLbl = when (st.spec.id) {
                "python3" -> "Python 3 ${if (st.installed) "✓" else "↓"}"
                "javascript" -> "JS (qjs/node) ${if (st.installed) "✓" else "↓"}"
                "lua" -> "Lua 5.4 ${if (st.installed) "✓" else "↓"}"
                else -> "C11 (tcc/clang) ${if (st.installed) "✓" else "↓"}"
            }
            rtPillRow.addView(choicePill(shortLbl, st.installed, tf) {
                Toast.makeText(this, "Staging ${st.spec.title}...", Toast.LENGTH_SHORT).show()
                SenviaComponentManager.installLanguageRuntimesAsync(this, listOf(st.spec.id)) { _, msg ->
                    SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#installSingleLangRuntime") {
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        renderUi()
                    }
                }
            })
        }
        rtPillScroll.addView(rtPillRow)
        langRtCard.addView(rtPillScroll)

        langRtCard.addView(actionBtn("Install All Programming Runtimes (Python 3 + QuickJS/Node + Lua 5.4 + C11)", SenviaUiChrome.ACCENT_GOLD, tf) {
            Toast.makeText(this, "Staging Python 3, QuickJS/Node, Lua 5.4 & C11 toolchain...", Toast.LENGTH_SHORT).show()
            SenviaComponentManager.installLanguageRuntimesAsync(this) { _, msg ->
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#installAllLangRuntimes") {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    renderUi()
                }
            }
        })
        attachDomainSection("S5B", DOMAIN_AI_CODE, "Sentia AI & Runtimes", hdrS5B, langRtCard)

        // Section 6: Open-Source Suite & Native Uninstaller
        val hdrS6 = sectionHeader("6. OPEN-SOURCE SUITE & NATIVE UNINSTALLER", tf)
        val ossCard = cardContainer()
        val tools = SenviaOpenSourceManager.peekInstalledToolsCached(this)
        val statusLines = tools.joinToString("\n") { t ->
            val mark = if (t.installedPath != null) "[READY]" else "[STBY ]"
            "$mark ${t.name} — ${t.license}"
        }
        ossCard.addView(subLabel(statusLines, tf))

        ossCard.addView(actionBtn("Install Open-Source CLI Suite (GNU Bash 5.2 + jq + rg + fd)", SenviaUiChrome.ACCENT_GOLD, tf) {
            Toast.makeText(this, "Downloading GNU Bash 5.2, jq, ripgrep & fd (ARM64)...", Toast.LENGTH_SHORT).show()
            SenviaOpenSourceManager.installOpenSourceSuiteAsync(this) { msg ->
                SenviaSafeUi.runOnUiIfAlive(this, "SenviaConfigActivity#installOssSuite") {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    renderUi()
                }
            }
        })

        ossCard.addView(actionBtn("Unload & Uninstall SenviaOS (Preserves Senvia User Files)", Color.parseColor("#EF4444"), tf) {
            SenviaSafeUi.showDialogSafely(this) { b ->
                b.setTitle("Unload & Uninstall SenviaOS?")
                    .setMessage(
                        "This stops Guard VPN & LLM daemons, archives senvia_root.json, marks the Magisk senvia_os_runtime module for removal (if rooted), and opens Android's native package uninstaller so you can cleanly downgrade or remove SenviaOS.\n\n" +
                            "Your models, recordings, and files in /storage/emulated/0/Senvia/ are preserved."
                    )
                    .setPositiveButton("Unload & Uninstall") { _, _ ->
                        SenviaOpenSourceManager.triggerNativeUnloadAndUninstall(this)
                    }
                    .setNegativeButton("Cancel", null)
            }
        })
        attachDomainSection("S6", DOMAIN_SYSTEM_DOCS, "Open-Source & Lifecycle", hdrS6, ossCard)

        scroll.addView(col)
        root.addView(scroll)
        setContentView(root)
        SenviaPreferences.applyGlobalTypography(root, this, forceTraversal = true)
        if (savedScrollY > 0) {
            scroll.post {
                if (SenviaSafeUi.isActivityAlive(this@SenviaConfigActivity)) {
                    scroll.scrollTo(0, savedScrollY)
                }
            }
        }
    }

    private fun mutateRootJsonSurface(field: String, value: Int) {
        val ws = SenviaWorkspaceRoot.get(this)
        val cfgFile: File = ws.shellConfig.configFile
        runCatching {
            val raw = if (cfgFile.isFile && cfgFile.length() > 0L) {
                cfgFile.readText(Charsets.UTF_8)
            } else {
                resources.openRawResource(R.raw.senvia_root).bufferedReader().use { it.readText() }
            }
            val rootObj = JSONObject(raw)
            val surfObj = rootObj.optJSONObject("surface") ?: JSONObject().also { rootObj.put("surface", it) }
            surfObj.put(field, value)
            cfgFile.parentFile?.mkdirs()
            val tmp = File(cfgFile.parentFile, "${cfgFile.name}.cfg.tmp")
            tmp.writeText(rootObj.toString(2), Charsets.UTF_8)
            tmp.renameTo(cfgFile)
            ws.shellConfig.reloadNow()
            ws.shellRenderer.invalidateAll(ws.shellConfig.current)
        }.onFailure { err ->
            Toast.makeText(this, "Config write failed: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun cardContainer(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.CARD_TOP,
                strokeColor = SenviaUiChrome.BORDER_TEAL,
                radiusPx = 20f,
                strokeWidthPx = 1,
            )
            setPadding(16, 14, 16, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 10 }
        }

    private fun sectionHeader(title: String, tf: Typeface): TextView =
        TextView(this).apply {
            typeface = tf
            textSize = 12f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(6, 12, 6, 6)
            text = title
        }

    private fun subLabel(title: String, tf: Typeface): TextView =
        TextView(this).apply {
            typeface = tf
            textSize = 11.5f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(4, 10, 4, 6)
            text = title
        }

    private fun hintLabel(msg: String, tf: Typeface): TextView =
        TextView(this).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(4, 6, 4, 4)
            text = msg
        }

    private fun choicePill(
        label: String,
        selected: Boolean,
        tf: Typeface,
        onClick: () -> Unit,
    ): Button =
        Button(this).apply {
            text = label
            typeface = tf
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding(18, 10, 18, 10)
            background = SenviaUiChrome.roundedPanel(
                fillColor = if (selected) SenviaUiChrome.BG_DEEP else SenviaUiChrome.CARD_BOTTOM,
                strokeColor = if (selected) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                radiusPx = 14f,
                strokeWidthPx = if (selected) 2 else 1,
            )
            setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(4, 2, 4, 2) }
            setOnClickListener { onClick() }
        }

    private fun actionBtn(
        label: String,
        borderCol: Int,
        tf: Typeface,
        onClick: () -> Unit,
    ): Button =
        Button(this).apply {
            text = label
            typeface = tf
            textSize = 11f
            isAllCaps = false
            gravity = Gravity.CENTER
            minHeight = 0; minimumHeight = 0
            setPadding(18, 13, 18, 13)
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.BG_DEEP,
                strokeColor = borderCol,
                radiusPx = 16f,
                strokeWidthPx = 1,
            )
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, 5, 0, 5) }
            setOnClickListener { onClick() }
        }
}
