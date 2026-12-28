package com.senvia.workspace.ui

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.senvia.workspace.apps.SenviaAppsActivity
import com.senvia.workspace.audio.SenviaAudioActivity
import com.senvia.workspace.config.SenviaConfigActivity
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.audio.EngineEarBridge
import com.senvia.workspace.audio.SenviaTopPageDspMediaBannerView
import com.senvia.workspace.crypto.SenviaArk64GlyphstreamBridge
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.firewall.SenviaFirewallActivity
import com.senvia.workspace.glyphstream.GlyphstreamLatentObservatoryOverlay
import com.senvia.workspace.glyphstream.GlyphstreamTraceConsoleOverlay
import com.senvia.workspace.grove.GroveSelfObserverBridge
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.vision.AlpheuVisionBridge
import com.senvia.workspace.grove.SenviaGroveActivity
import com.senvia.workspace.keypad.SenviaKeypadActivity
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import com.senvia.workspace.shell.SenviaHomeActivity
import com.senvia.workspace.terminal.SenviaTerminalActivity
import com.senvia.workspace.webui.SenviaWebUiActivity

object WorkspaceNavBar {
    fun create(activity: Activity, activeTab: String): LinearLayout {
        SenviaLocaleManager.applyLocaleAndDirectionToActivity(activity)
        SenviaUiChrome.applyImmersiveSystemBars(activity)
        SenviaLockScreenGuard.attachToWorkspaceActivity(activity)
        val tf = SenviaPreferences.activeTypeface(activity)

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(
                fillColor = SenviaUiChrome.CARD_BOTTOM,
                strokeColor = SenviaUiChrome.BORDER_TEAL,
                radiusPx = 22f,
                strokeWidthPx = 2,
            )
            setPadding(6, 6, 6, 6)
        }

        val fs = SenviaPreferences.fontScale(activity)
        // Clean 2-Row Balanced 6x2 Cockpit Navigation Grid — every destination visible at once with ZERO horizontal hunting!
        // (TRACE & Glyphstream now live directly inside Sentia Core!)
        val row1 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val row2 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4, 0, 0)
        }

        val tabs = listOf(
            Triple("shell", "Shell", SenviaHomeActivity::class.java),
            Triple("keypad", "Phone", SenviaKeypadActivity::class.java),
            Triple("apps", "Apps", SenviaAppsActivity::class.java),
            Triple("files", "Files", SenviaFilesActivity::class.java),
            Triple("grove", "Library", SenviaGroveActivity::class.java),
            Triple("webui", "Sentia", SenviaWebUiActivity::class.java),
            Triple("audio", "Audio", SenviaAudioActivity::class.java),
            Triple("terminal", "Term", SenviaTerminalActivity::class.java),
            Triple("firewall", "Guard", SenviaFirewallActivity::class.java),
            Triple("config", "Config", SenviaConfigActivity::class.java),
        )

        fun buildActivityTabBtn(key: String, title: String, cls: Class<out Activity>): Button {
            val active = key == activeTab
            return Button(activity).apply {
                text = SenviaLocaleManager.localizeNavTab(activity, key, title)
                typeface = tf
                textSize = 9.6f * fs
                isAllCaps = true
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(6, 9, 6, 9)
                background = SenviaUiChrome.roundedPanel(
                    fillColor = if (active) SenviaUiChrome.CARD_TOP else SenviaUiChrome.BG_DEEP,
                    strokeColor = if (active) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                    radiusPx = 13f,
                    strokeWidthPx = if (active) 2 else 1,
                )
                setTextColor(if (active) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.MUTED_SLATE)
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { setMargins(2, 0, 2, 0) }
                setOnClickListener {
                    GlyphstreamLatentObservatoryOverlay.closeIfOpen(activity)
                    GlyphstreamTraceConsoleOverlay.closeIfOpen(activity)
                    if (key == "shell") {
                        SenviaNavigation.returnToHomeScreen(activity)
                    } else if (!active || SenviaNavigation.hasAnyOpenOverlay(activity)) {
                        SenviaNavigation.dismissAllOverlaysOn(activity)
                        if (!active) {
                            val navFlags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION
                            SenviaNavigation.switchToTab(activity, cls) { it.addFlags(navFlags) }
                        }
                    }
                }
            }
        }

        // Row 1: Shell | Phone | Apps | Files | Library | Sentia | Nav (7 primary workspace columns — QuickNav always reachable!)
        for (idx in 0 until 6) {
            val (key, title, cls) = tabs[idx]
            row1.addView(buildActivityTabBtn(key, title, cls))
        }
        row1.addView(
            Button(activity).apply {
                text = SenviaLocaleManager.localizeNavTab(activity, "nav", "🧭Nav")
                typeface = tf
                textSize = 8.8f * fs
                isAllCaps = false
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(4, 9, 4, 9)
                background = SenviaUiChrome.roundedPanel(
                    fillColor = SenviaUiChrome.CARD_TOP,
                    strokeColor = SenviaUiChrome.ACCENT_GOLD,
                    radiusPx = 13f,
                    strokeWidthPx = 2,
                )
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.96f).apply {
                    setMargins(2, 0, 2, 0)
                }
                setOnClickListener { btn ->
                    com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.showQuickNavDialog(activity, tf, btn)
                }
            }
        )

        // Row 2: Ear | Sims | OBD | Term | Guard | Cfg (6 studio & system columns)
        row2.addView(buildActivityTabBtn(tabs[6].first, tabs[6].second, tabs[6].third)) // Ear

        val simsOpen = SenviaSimulatorsStudioOverlay.isOverlayOpen(activity)
        row2.addView(
            Button(activity).apply {
                text = SenviaLocaleManager.localizeNavTab(activity, "sims", "Sims")
                typeface = tf
                textSize = 9.6f * fs
                isAllCaps = true
                maxLines = 1
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(6, 9, 6, 9)
                background = SenviaUiChrome.roundedPanel(
                    fillColor = if (simsOpen) SenviaUiChrome.CARD_TOP else SenviaUiChrome.BG_DEEP,
                    strokeColor = if (simsOpen) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                    radiusPx = 13f,
                    strokeWidthPx = if (simsOpen) 2 else 1,
                )
                setTextColor(if (simsOpen) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(2, 0, 2, 0)
                }
                setOnClickListener {
                    SenviaSimulatorsStudioOverlay.open(activity)
                }
            }
        )

        val obdSnap = SenviaObdEngine.snapshot
        val obdLive = SenviaObdEngine.isTelemetryLive()
        val obdStroke = when {
            obdSnap.milIlluminated -> 0xFFF59E0B.toInt()
            obdLive -> SenviaUiChrome.ACCENT_GOLD
            else -> SenviaUiChrome.BORDER_TEAL
        }
        row2.addView(
            Button(activity).apply {
                text = SenviaLocaleManager.localizeNavTab(activity, "obd", "OBD")
                typeface = tf
                textSize = 9.6f * fs
                isAllCaps = true
                maxLines = 1
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(6, 9, 6, 9)
                background = SenviaUiChrome.roundedPanel(
                    fillColor = if (obdLive || obdSnap.milIlluminated) SenviaUiChrome.CARD_TOP else SenviaUiChrome.BG_DEEP,
                    strokeColor = obdStroke,
                    radiusPx = 13f,
                    strokeWidthPx = if (obdLive || obdSnap.milIlluminated) 2 else 1,
                )
                setTextColor(
                    when {
                        obdSnap.milIlluminated -> 0xFFFCD34D.toInt()
                        obdLive -> SenviaUiChrome.ACCENT_GOLD
                        else -> SenviaUiChrome.MUTED_SLATE
                    }
                )
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(2, 0, 2, 0)
                }
                setOnClickListener {
                    SenviaObdDashboardOverlay.open(activity, SenviaObdDashboardOverlay.TAB_COCKPIT)
                }
            }
        )

        for (idx in 7 until tabs.size) {
            val (key, title, cls) = tabs[idx]
            row2.addView(buildActivityTabBtn(key, title, cls)) // Term, Guard, Cfg
        }

        outer.addView(row1)
        outer.addView(row2)
        outer.addView(SenviaTopPageDspMediaBannerView(activity))
        if (SenviaPreferences.natureModifierEnabled(activity) ||
            SenviaPreferences.themePreset(activity) == SenviaThemePreset.AFTER_DUSK
        ) {
            outer.addView(LivingCanopyNavGarlandView(activity))
        }

        outer.post {
            if (SenviaSafeUi.isActivityAlive(activity)) {
                val rootContent = activity.window?.decorView?.findViewById<android.view.View>(android.R.id.content)
                if (rootContent != null) {
                    SenviaPreferences.applyGlobalTypography(rootContent, activity, forceTraversal = true)
                    if (rootContent is android.view.ViewGroup && SenviaLocaleManager.effectiveLanguageCode(activity) != "en") {
                        var localizeQueued = false
                        val pendingLocalize = Runnable {
                            localizeQueued = false
                            if (SenviaSafeUi.isActivityAlive(activity)) {
                                SenviaLocaleManager.localizeViewTreeLabels(rootContent, activity)
                            }
                        }
                        rootContent.setOnHierarchyChangeListener(object : android.view.ViewGroup.OnHierarchyChangeListener {
                            override fun onChildViewAdded(parent: android.view.View?, child: android.view.View?) {
                                if (!localizeQueued) {
                                    localizeQueued = true
                                    rootContent.postDelayed(pendingLocalize, 45L)
                                }
                            }
                            override fun onChildViewRemoved(parent: android.view.View?, child: android.view.View?) = Unit
                        })
                    }
                }
                SenviaAmbientThemeOverlayView.attachToActivity(activity)
            }
        }
        return outer
    }
}
