package com.senvia.workspace.shell

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.EngineEarVdjController
import com.senvia.workspace.audio.SentiaMindSharedBus
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.SenviaBiomeStructuresAndWorldHeritage
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.net.SenviaClusterMeshEngine
import com.senvia.workspace.render.SenviaProceduralSurfaceTextures
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class HomeFormFactorMode(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    STANDARD_PHONE("phone", "Phone"),
    FOLDABLE_DUAL_PANE("foldable", "Foldable Dual-Pane"),
    WATCH_COMPACT("watch", "Watch Compact"),
}

enum class EcoPerformanceTier(val label: String, val textureRes: Int, val idleFps: Int, val lightweightSim: Boolean) {
    COMPACT_LOW_RAM("Eco Low-Spec", 48, 0, true),
    BALANCED("Balanced", 64, 8, false),
    HIGH_THROUGHPUT("Full Throughput", 128, 16, false),
}

/**
 * Foldable Dual-Pane & Watch Compact homescreen organizer, Adaptive Environment Governor,
 * and centralized SentiaCore Zero-Background Eco Pause coordinator.
 */
object SenviaAdaptiveFormFactorAndEcoGovernor {
    private const val PREFS_NAME = "senvia_ui_prefs"
    private const val KEY_FORM_FACTOR = "senvia_home_form_factor_mode"

    fun configuredMode(context: Context): HomeFormFactorMode {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FORM_FACTOR, HomeFormFactorMode.AUTO.id)
        return HomeFormFactorMode.values().firstOrNull { it.id == raw } ?: HomeFormFactorMode.AUTO
    }

    fun setConfiguredMode(context: Context, mode: HomeFormFactorMode) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_FORM_FACTOR, mode.id).apply()
    }

    fun classifyDimensions(
        widthDp: Float,
        heightDp: Float,
        smallestWidthDp: Float,
        isWatchUiMode: Boolean,
        overrideMode: HomeFormFactorMode = HomeFormFactorMode.AUTO,
    ): HomeFormFactorMode {
        if (overrideMode != HomeFormFactorMode.AUTO) return overrideMode
        val minDim = min(widthDp, heightDp)
        val maxDim = max(widthDp, heightDp).coerceAtLeast(1f)
        val aspect = widthDp / heightDp.coerceAtLeast(1f)
        return when {
            isWatchUiMode || minDim <= 290f -> HomeFormFactorMode.WATCH_COMPACT
            smallestWidthDp >= 580f || (widthDp >= 540f && aspect in 0.78f..1.38f) || (widthDp >= 720f && maxDim >= 600f) ->
                HomeFormFactorMode.FOLDABLE_DUAL_PANE
            else -> HomeFormFactorMode.STANDARD_PHONE
        }
    }

    fun resolveActiveMode(context: Context, wPx: Int = 0, hPx: Int = 0): HomeFormFactorMode {
        val dm = context.resources.displayMetrics
        val d = dm.density.coerceAtLeast(1f)
        val wDp = (if (wPx > 0) wPx else dm.widthPixels) / d
        val hDp = (if (hPx > 0) hPx else dm.heightPixels) / d
        val cfg = context.resources.configuration
        val isWatch = (cfg.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_WATCH
        return classifyDimensions(wDp, hDp, cfg.smallestScreenWidthDp.toFloat(), isWatch, configuredMode(context))
    }

    fun evaluateEcoTier(
        totalRamMb: Long,
        cpuCores: Int,
        powerSaveMode: Boolean,
        sentiaCoreConnected: Boolean,
    ): EcoPerformanceTier {
        if (!sentiaCoreConnected || powerSaveMode || totalRamMb in 1L..3600L || cpuCores <= 4) {
            return EcoPerformanceTier.COMPACT_LOW_RAM
        }
        return if (totalRamMb >= 7000L && cpuCores >= 8) {
            EcoPerformanceTier.HIGH_THROUGHPUT
        } else {
            EcoPerformanceTier.BALANCED
        }
    }

    fun currentDeviceTier(context: Context): EcoPerformanceTier {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        if (am != null) runCatching { am.getMemoryInfo(mi) }
        val totalMb = if (mi.totalMem > 0L) mi.totalMem / (1024L * 1024L) else 4096L
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val pSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
        val tier = evaluateEcoTier(totalMb, Runtime.getRuntime().availableProcessors(), pSave, SenviaPreferences.sentiaCoreActiveCached)
        SenviaProceduralSurfaceTextures.defaultResolution = tier.textureRes
        return tier
    }

    fun onCognitiveCoreActiveChanged(context: Context, active: Boolean) {
        val appCtx = context.applicationContext
        val tier = currentDeviceTier(appCtx)
        SenviaProceduralSurfaceTextures.defaultResolution = tier.textureRes
        runCatching { GroveSimulationHub.setSentiaCoreActive(active) }
        runCatching { SentiaMindSharedBus.setCoreSuspended(appCtx, !active) }
        if (!active) {
            runCatching { EngineEarVdjController.pauseIdleClockIfNotPlaying() }
            runCatching { SenviaClusterMeshEngine.pauseBackgroundActivity() }
            runCatching { SenviaQuickNavAndAdbStream.setTelemetryStreamEnabled(appCtx, false) }
            runCatching {
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.trimForMemoryPressure(
                    com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(appCtx),
                    emptySet(),
                )
            }
        }
    }

    fun toggleSentiaCoreEverywhere(context: Context): Boolean {
        val next = !SenviaPreferences.sentiaCoreActiveCached
        runCatching {
            SenviaWorkspaceRoot.get(context).telemetry.setAiState(
                if (next) SenviaTelemetry.AI_READY else SenviaTelemetry.AI_PAUSED,
            )
        }
        SenviaPreferences.setSentiaCoreActive(context, next)
        return next
    }

    /**
     * Renders the compact radial/2x2 Watch Homescreen face (wearables & external small displays).
     */
    fun populateWatchCompactHome(
        activity: Activity,
        targetCol: LinearLayout,
        clockText: String,
        tf: Typeface,
        onExitWatch: () -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val coreOn = SenviaPreferences.sentiaCoreActiveCached
        targetCol.removeAllViews()
        targetCol.gravity = Gravity.CENTER_HORIZONTAL
        targetCol.addView(TextView(activity).apply {
            text = clockText
            typeface = Typeface.create(tf, Typeface.BOLD)
            textSize = 30f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            gravity = Gravity.CENTER
            setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
        })
        targetCol.addView(Button(activity).apply {
            text = if (coreOn) "● Sentia ON" else "○ Eco Sleep"
            typeface = tf; textSize = 10.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0
            setPadding((14 * d).roundToInt(), (6 * d).roundToInt(), (14 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(if (coreOn) 0xFF12362C.toInt() else 0xFF281A12.toInt(), if (coreOn) 0xFF34D399.toInt() else SenviaUiChrome.ACCENT_GOLD, 16f * d, 2)
            setTextColor(if (coreOn) 0xFF6EE7B7.toInt() else SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (10 * d).roundToInt() }
            setOnClickListener {
                val next = toggleSentiaCoreEverywhere(activity)
                Toast.makeText(activity, if (next) "SentiaCore active" else "Eco Pause: background halted", Toast.LENGTH_SHORT).show()
                populateWatchCompactHome(activity, targetCol, clockText, tf, onExitWatch)
            }
        })
        val tiles = listOf(
            "🌿 Grove" to "grove",
            "📐 CAD" to "cad",
            "🎹 Audio" to "audio",
            "🧭 Nav" to "quicknav",
        )
        for (r in 0..1) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (8 * d).roundToInt()
                }
            }
            for (c in 0..1) {
                val (lbl, route) = tiles[r * 2 + c]
                row.addView(Button(activity).apply {
                    text = lbl; typeface = tf; textSize = 13f; isAllCaps = false
                    minHeight = (62 * d).roundToInt()
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.PRIMARY_CYAN, 16f * d, 2)
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    layoutParams = LinearLayout.LayoutParams(0, (62 * d).roundToInt(), 1f).apply {
                        setMargins((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
                    }
                    setOnClickListener {
                        if (route == "quicknav") SenviaQuickNavAndAdbStream.showQuickNavDialog(activity, tf, this)
                        else SenviaQuickNavAndAdbStream.dispatchRoute(activity, route)
                    }
                })
            }
            targetCol.addView(row)
        }
        targetCol.addView(Button(activity).apply {
            text = "↺ Auto Form Factor"
            typeface = tf; textSize = 10f; isAllCaps = false
            minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setOnClickListener {
                setConfiguredMode(activity, HomeFormFactorMode.AUTO)
                onExitWatch()
            }
        })
    }

    /**
     * Populates the right-hand Cognitive & Studio Deck panel on unfolded foldable displays.
     */
    fun buildFoldableCompanionDeck(activity: Activity, tf: Typeface, onRefresh: () -> Unit): ScrollView {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tier = currentDeviceTier(activity)
        val coreOn = SenviaPreferences.sentiaCoreActiveCached
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * d).roundToInt(); setPadding(p, p, p, p)
            background = SenviaUiChrome.roundedPanel(0xFF07161C.toInt(), SenviaUiChrome.BORDER_TEAL, 14f * d, 1)
        }
        col.addView(TextView(activity).apply {
            text = "FOLDABLE DUAL-PANE DECK"
            typeface = Typeface.create(tf, Typeface.BOLD); textSize = 11.2f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
        })
        col.addView(TextView(activity).apply {
            text = "Governor: ${tier.label} (${tier.textureRes}px tex) • SentiaCore: ${if (coreOn) "ACTIVE" else "ECO PAUSED (0 Hz)"}"
            typeface = Typeface.MONOSPACE; textSize = 8.6f
            setTextColor(if (coreOn) 0xFF6EE7B7.toInt() else 0xFFFCD34D.toInt())
            setPadding(0, (4 * d).roundToInt(), 0, (6 * d).roundToInt())
        })
        val biome = SenviaNoaaBiomeAndWorldManager.activeBiome
        val cards = listOf(
            Triple("🌿 Sanctuary Grove", SenviaBiomeStructuresAndWorldHeritage.activeStructureSummary(biome), "grove"),
            Triple("📖 Field Guides & Handbooks", "6 volumes: Flora, 9-Biome Fauna, Adobe/Salish, Heritage", "field_guides"),
            Triple("🏗 Live CAB Build (Adobe Hut)", "Animated sketch -> texture -> 3D assembly", "cab_live_adobe"),
            Triple("🏛 World Heritage Locales", "Cave Paintings • Stonehenge • Giza • Göbekli Tepe", "world_heritage"),
            Triple("🎹 Engine-Ear MIDI & VDJ", "Multi-tap polyphonic pads + expressive dynamics", "audio"),
            Triple("⚡ Toggle SentiaCore Eco", if (coreOn) "Tap to pause ALL background loops" else "Tap to resume SentiaCore telemetry", "toggle_eco"),
        )
        for ((title, sub, action) in cards) {
            col.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
                setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (6 * d).roundToInt()
                }
                addView(TextView(activity).apply { text = title; typeface = Typeface.create(tf, Typeface.BOLD); textSize = 10.8f; setTextColor(SenviaUiChrome.PRIMARY_CYAN) })
                addView(TextView(activity).apply { text = sub; typeface = tf; textSize = 8.8f; setTextColor(SenviaUiChrome.MUTED_SLATE) })
                setOnClickListener {
                    when (action) {
                        "toggle_eco" -> {
                            toggleSentiaCoreEverywhere(activity)
                            onRefresh()
                        }
                        "cab_live_adobe" -> SenviaQuickNavAndAdbStream.executeDebugCommand(activity, "cab_live_build:sonoran_desert_adobe_hut")
                        else -> SenviaQuickNavAndAdbStream.dispatchRoute(activity, action)
                    }
                }
            })
        }
        return ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
    }
}
