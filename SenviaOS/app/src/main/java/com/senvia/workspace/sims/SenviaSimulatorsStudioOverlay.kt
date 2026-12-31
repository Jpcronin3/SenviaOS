package com.senvia.workspace.sims
import kotlin.math.sqrt
import kotlin.math.min

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.GroveSimulationPanel
import com.senvia.workspace.grove.GroveTrackLoopCarSimPanel
import com.senvia.workspace.audio.SenviaSpeechCommandOverlay
import com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay
import com.senvia.workspace.crypto.SenviaArk64CryptoStudioOverlay
import com.senvia.workspace.hardware.SenviaRpiHardwareControlOverlay
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.shell.SenviaRootCanopyStack
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Orientation-responsive root container for `SenviaSimulatorsStudioOverlay` that detects live
 * Portrait vs. Widescreen Landscape dimensions on physical rotation or Virtual Canopy rotation.
 */
/**
 * PiP-safe & Lock-Screen-safe Full-Viewport Adaptive Deck (`SimStudioAdaptiveRootLayout`):
 * Measures and renders the inner vertical `stageDeck` at 100% of the physical window bounds —
 * seamlessly rotating `stageDeck` 90 deg in GPU space (`(fullH x fullW)`) whenever virtual
 * landscape is requested on a portrait window (`fullW < fullH`), so Android 15/16 PiP or
 * multi-window modes NEVER letterbox-squish the simulator into the top 18% of the display!
 */
class SimStudioAdaptiveRootLayout(
    context: Context,
    private val onLandscapeChanged: (Boolean) -> Unit,
) : FrameLayout(context) {
    val stageDeck: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    var virtualLandscapeRequested: Boolean = false
        private set
    private var lastReportedLandscape: Boolean? = null

    init {
        clipChildren = false
        clipToPadding = false
        addView(stageDeck, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun isEffectiveDeckLandscape(w: Int = width, h: Int = height): Boolean {
        if (w > 120 && h > 120) {
            return (w > h) || virtualLandscapeRequested
        }
        val dm = resources.displayMetrics
        return (dm.widthPixels > dm.heightPixels) || virtualLandscapeRequested
    }

    fun setVirtualLandscape(enabled: Boolean) {
        if (virtualLandscapeRequested == enabled) return
        virtualLandscapeRequested = enabled
        requestLayout()
        post {
            val nowLand = isEffectiveDeckLandscape()
            if (lastReportedLandscape != nowLand) {
                lastReportedLandscape = nowLand
                onLandscapeChanged(nowLand)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fullW = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val fullH = View.MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(1)
        val useVirtual90 = virtualLandscapeRequested && fullW < fullH
        val deckW = if (useVirtual90) fullH else fullW
        val deckH = if (useVirtual90) fullW else fullH
        stageDeck.measure(
            View.MeasureSpec.makeMeasureSpec(deckW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(deckH, View.MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(fullW, fullH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val fullW = (right - left).coerceAtLeast(1)
        val fullH = (bottom - top).coerceAtLeast(1)
        if (fullW > fullH && virtualLandscapeRequested) {
            virtualLandscapeRequested = false
        }
        val useVirtual90 = virtualLandscapeRequested && fullW < fullH
        val deckW = if (useVirtual90) fullH else fullW
        val deckH = if (useVirtual90) fullW else fullH
        val dl = ((fullW - deckW) * 0.5f).roundToInt()
        val dt = ((fullH - deckH) * 0.5f).roundToInt()
        stageDeck.layout(dl, dt, dl + deckW, dt + deckH)
        stageDeck.pivotX = deckW * 0.5f
        stageDeck.pivotY = deckH * 0.5f
        val targetRot = if (useVirtual90) 90f else 0f
        if (stageDeck.rotation != targetRot) {
            stageDeck.rotation = targetRot
        }
        val dm = resources.displayMetrics
        val minDispPx = min(dm.widthPixels, dm.heightPixels)
        if (fullW > fullH && fullH < minDispPx * 0.62f) {
            post {
                val act = context as? Activity
                if (act != null && !act.isFinishing && !act.isDestroyed) {
                    runCatching { act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
                }
            }
        }
        if (fullW > 120 && fullH > 120) {
            val nowLand = (fullW > fullH) || useVirtual90
            if (lastReportedLandscape != nowLand) {
                lastReportedLandscape = nowLand
                post { onLandscapeChanged(nowLand) }
            }
        }
    }
}

/**
 * Top-Level Standalone 3D Simulators Studio (`SenviaSimulatorsStudioOverlay`):
 * Houses all SenviaOS 3D real-time physics & celestial engines in one dedicated workspace
 * outside the Grove Knowledge Library:
 *   1. `TAB_FLIGHT` (`✈ Flight Sim`): 6-DOF Fixed-Wing Flight Simulator — fly below, *through* misted
 *      3D volumetric clouds, and break out *above* a sunlit/moonlit cloud sea under a 24h Day/Night starfield!
 *   2. `TAB_TRACK_CAR` (`🏎 Track Car`): Closed-Loop pi-Fourier 3D Circuit Car Simulator with live OBD-II ECU bridge.
 *   3. `TAB_SANCTUARY` (`🌲 Sanctuary`): 4D Thermo-Fluid, Botanical & Biomechanical Fauna Sanctuary World Simulator.
 *   4. `TAB_PERF_CONFIG` (`⚙ FPS / LOD / Calc`): Live Target FPS (`24..120 FPS` + `Auto`), 5-Tier Level of Detail,
 *      and Richardson-Taylor / CFL Predictive Calculation Cadence workbench & telemetry inspector.
 */
object SenviaSimulatorsStudioOverlay {

    const val OVERLAY_TAG = "senvia_simulators_studio_overlay"
    const val TAB_FLIGHT = "FLIGHT"
    const val TAB_TRACK_CAR = "TRACK_CAR"
    const val TAB_SPACE_ISS = "SPACE_ISS"
    const val TAB_UNDERWATER = "UNDERWATER_REEF"
    const val TAB_MECH_WARRIOR = "MECH_WARRIOR"
    const val TAB_SANCTUARY = "SANCTUARY"
    const val TAB_OBJ_CAD = "OBJ_CAD"
    const val TAB_PERF_CONFIG = "PERF_CONFIG"

    val sharedFlightEngine: SenviaFlightSimulatorEngine = SenviaFlightSimulatorEngine()
    val sharedTrackCarEngine: com.senvia.workspace.grove.GroveTrackLoopCarSimulation by lazy {
        com.senvia.workspace.grove.GroveTrackLoopCarSimulation(GroveSimulationHub.simulation)
    }
    val sharedSpaceEngine: OrbitalIssSpaceEngine = OrbitalIssSpaceEngine()
    val sharedUnderwaterEngine: UnderwaterReefShipwreckEngine = UnderwaterReefShipwreckEngine()
    val sharedMechEngine: SenviaMechWarriorEngine = SenviaMechWarriorEngine()

    private var activeTabState: String = TAB_FLIGHT
    private var openDrivingEditorNext: Boolean = false
    private var forcedLandscapeSavedOrientation: Int? = null
    private var activeRebuildStudioRef: (() -> Unit)? = null

    fun currentActiveTab(): String = activeTabState

    fun switchActiveTabAndRebuild(activity: Activity, targetTab: String) {
        activeTabState = targetTab
        val liveRebuild = activeRebuildStudioRef
        if (isOverlayOpen(activity) && liveRebuild != null) {
            liveRebuild()
        } else {
            open(activity, targetTab)
        }
    }

    /**
     * Unified 1-Tap Categorized Simulation Quick-Settings Sheet (`SenviaSimulatorsStudioOverlay.showQuickSettingsDialog`):
     * Replaces endless horizontal chip scrolling with 3 clean, scannable cards:
     *   1) Controls & Steering Feel (Wheel Side, Bank-Into-Turn vs Suspension Lean, Flight Pitch Invert)
     *   2) Performance, Priority & Render Scaling (Target FPS, LOD, Sanctuary Render Scale, Physics Predictor)
     *   3) Quick Simulator & Scenario Jumpers (Flight, Driving, Track Editor, Space Race, Reef, Sanctuary)
     */
    fun showQuickSettingsDialog(context: Context, onChanged: (() -> Unit)? = null) {
        SenviaSimulatorConfig.sync(context)
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)

        val sv = ScrollView(context).apply {
            setBackgroundColor(0xFF041016.toInt())
        }
        val rootCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        sv.addView(rootCol)

        var dialogRef: AlertDialog? = null
        var rebuildSheet: (() -> Unit)? = null

        fun sectionCard(title: String, accent: Int): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF081B22.toInt(), accent, 13f * d, 1)
            val p = (11 * d).roundToInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (10 * d).roundToInt() }
            addView(TextView(context).apply {
                typeface = tf
                textSize = 11.0f
                setTextColor(accent)
                text = title
                setPadding(0, 0, 0, (6 * d).roundToInt())
            })
        }

        val fs = SenviaPreferences.fontScale(context)
        val screenW = context.resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val qMinW = (screenW * 0.25f).roundToInt()

        fun optBtn(lbl: String, active: Boolean, col: Int, onClick: () -> Unit): Button = Button(context).apply {
            text = lbl
            typeface = tf
            textSize = 12.8f * fs
            isAllCaps = false
            minHeight = 0; minimumHeight = 0
            minWidth = qMinW; minimumWidth = qMinW
            setPadding((12 * d).roundToInt(), (9 * d).roundToInt(), (12 * d).roundToInt(), (9 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF194C56.toInt() else 0xFF061318.toInt(),
                if (active) col else SenviaUiChrome.BORDER_TEAL,
                10f * d,
                if (active) 2 else 1,
            )
            setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { rightMargin = (5 * d).roundToInt() }
            setOnClickListener { onClick() }
        }

        fun hStrip(builder: (LinearLayout) -> Unit): HorizontalScrollView {
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, (3 * d).roundToInt(), 0, (5 * d).roundToInt())
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            builder(row)
            hs.addView(row)
            return hs
        }

        rebuildSheet = {
            rootCol.removeAllViews()

            // Header Banner
            rootCol.addView(TextView(context).apply {
                typeface = tf
                textSize = 12.2f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "⚙ SIMULATION SETTINGS // CONTROLS, SCALING & WORLD"
                setPadding(0, 0, 0, (8 * d).roundToInt())
            })

            // Card 1: Controls & Vehicle Physics Feel
            val ctrlCard = sectionCard("1. CONTROLS & DRIVING / FLIGHT FEEL", SenviaUiChrome.PRIMARY_CYAN)
            ctrlCard.addView(hStrip { row ->
                val leftWheel = SenviaSimulatorConfig.carWheelOnLeftCached
                row.addView(optBtn("Wheel: RIGHT (Gas Left)", !leftWheel, SenviaUiChrome.ACCENT_GOLD) {
                    SenviaSimulatorConfig.setCarWheelOnLeft(context, false)
                    onChanged?.invoke(); rebuildSheet?.invoke()
                })
                row.addView(optBtn("Wheel: LEFT (Gas Right)", leftWheel, SenviaUiChrome.ACCENT_GOLD) {
                    SenviaSimulatorConfig.setCarWheelOnLeft(context, true)
                    onChanged?.invoke(); rebuildSheet?.invoke()
                })
            })
            ctrlCard.addView(Switch(context).apply {
                text = "Driving Roll: Lean Into Turn (Steer Left = Lean Left, Steer Right = Lean Right) "
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                isChecked = SenviaSimulatorConfig.carRollIntoTurnCached
                setOnCheckedChangeListener { _, checked ->
                    SenviaSimulatorConfig.setCarRollIntoTurn(context, checked)
                    onChanged?.invoke()
                }
            })
            ctrlCard.addView(Switch(context).apply {
                text = "Flight Twin-Thumb Pitch: Invert Vertical Yoke (Pull Down = Dive) "
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                isChecked = SenviaSimulatorConfig.invertFlightPitchCached
                setOnCheckedChangeListener { _, checked ->
                    SenviaSimulatorConfig.setInvertFlightPitch(context, checked)
                    onChanged?.invoke()
                }
            })
            ctrlCard.addView(Switch(context).apply {
                text = "Flight Airflow Streamlines: Show 3D Airfoil & Vortex Streamlines "
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                isChecked = SenviaSimulatorConfig.flightStreamlinesCached
                setOnCheckedChangeListener { _, checked ->
                    SenviaSimulatorConfig.setFlightStreamlines(context, checked)
                    onChanged?.invoke()
                }
            })
            rootCol.addView(ctrlCard)

            // Card 2: 3D Graphics Backend (OpenGL ES 2.0 vs Software 3D+), Frame Rate, LOD & Priority Cadence
            val perfCard = sectionCard("2. PERFORMANCE, PRIORITY LOOP & RENDER SCALING", SenviaUiChrome.ACCENT_GOLD)
            perfCard.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "3D Graphics Engine (Universal Hardware OpenGL ES 2.0 vs Z-Sorted Software 3D+):"
            })
            perfCard.addView(hStrip { row ->
                for (rb in Sim3dRenderBackend.values()) {
                    val sel = rb == SenviaSimulatorConfig.renderBackendCached
                    row.addView(optBtn(rb.shortLabel, sel, Color.parseColor("#38BDF8")) {
                        SenviaSimulatorConfig.setRenderBackend(context, rb)
                        onChanged?.invoke(); rebuildSheet?.invoke()
                    })
                }
            })
            perfCard.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "Anti-Aliasing (Hardware OpenGL MSAA + Software Bilinear AA):"
            })
            perfCard.addView(hStrip { row ->
                for (aa in SimAntiAliasingMode.values()) {
                    val sel = aa == SenviaSimulatorConfig.antiAliasingModeCached
                    row.addView(optBtn(aa.shortLabel, sel, Color.parseColor("#34D399")) {
                        SenviaSimulatorConfig.setAntiAliasingMode(context, aa)
                        onChanged?.invoke(); rebuildSheet?.invoke()
                    })
                }
            })
            perfCard.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "Target Frame Rate:"
            })
            perfCard.addView(hStrip { row ->
                for (fp in SimTargetFpsPreset.values()) {
                    val sel = fp == SenviaSimulatorConfig.targetFpsCached
                    row.addView(optBtn(fp.shortLabel, sel, SenviaUiChrome.ACCENT_GOLD) {
                        SenviaSimulatorConfig.setTargetFpsPreset(context, fp)
                        onChanged?.invoke(); rebuildSheet?.invoke()
                    })
                }
            })
            perfCard.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "World Level of Detail (Trees / Clouds / Terrain):"
            })
            perfCard.addView(hStrip { row ->
                for (lp in SimLodPreset.values()) {
                    val sel = lp == SenviaSimulatorConfig.lodPresetCached
                    row.addView(optBtn(lp.shortLabel, sel, SenviaUiChrome.PRIMARY_CYAN) {
                        SenviaSimulatorConfig.setLodPreset(context, lp)
                        onChanged?.invoke(); rebuildSheet?.invoke()
                    })
                }
            })
            perfCard.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "Sanctuary Render Resolution Scale (Speeds up heavy foliage & terrain fillrate):"
            })
            perfCard.addView(hStrip { row ->
                for (sp in SanctuaryRenderScalePreset.values()) {
                    val sel = sp == SenviaSimulatorConfig.sanctuaryRenderScaleCached
                    row.addView(optBtn(sp.shortLabel, sel, Color.parseColor("#34D399")) {
                        SenviaSimulatorConfig.setSanctuaryRenderScale(context, sp)
                        onChanged?.invoke(); rebuildSheet?.invoke()
                    })
                }
            })
            perfCard.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "Physics & Ecology Priority Solver Cadence:"
            })
            perfCard.addView(hStrip { row ->
                for (pm in SimPredictorMode.values()) {
                    val sel = pm == SenviaSimulatorConfig.predictorModeCached
                    row.addView(optBtn(pm.shortLabel, sel, Color.parseColor("#38BDF8")) {
                        SenviaSimulatorConfig.setPredictorMode(context, pm)
                        onChanged?.invoke(); rebuildSheet?.invoke()
                    })
                }
            })
            rootCol.addView(perfCard)

            // Card 3: Instant Simulator Switcher (when inside an Activity)
            val act = context as? Activity
            if (act != null) {
                val navCard = sectionCard("3. JUMP TO SIMULATOR OR SCENARIO", Color.parseColor("#34D399"))
                navCard.addView(hStrip { row ->
                    row.addView(optBtn("✈ Flight Dogfight", activeTabState == TAB_FLIGHT, SenviaUiChrome.PRIMARY_CYAN) {
                        dialogRef?.dismiss()
                        open(act, TAB_FLIGHT)
                    })
                    row.addView(optBtn("🏎 Driving Sim", activeTabState == TAB_TRACK_CAR, SenviaUiChrome.ACCENT_GOLD) {
                        dialogRef?.dismiss()
                        open(act, TAB_TRACK_CAR)
                    })
                    row.addView(optBtn("✏ Track Editor", false, SenviaUiChrome.ACCENT_GOLD) {
                        dialogRef?.dismiss()
                        openDrivingEditorNext = true
                        open(act, TAB_TRACK_CAR)
                    })
                    row.addView(optBtn("🚀 Asteroid Race", activeTabState == TAB_SPACE_ISS, Color.parseColor("#F43F5E")) {
                        dialogRef?.dismiss()
                        sharedSpaceEngine.selectScenario("ASTEROID_RACE")
                        open(act, TAB_SPACE_ISS)
                    })
                    row.addView(optBtn("🤿 Reef & Wreck", activeTabState == TAB_UNDERWATER && !sharedUnderwaterEngine.surfaceBoatingMode, Color.parseColor("#2DD4BF")) {
                        dialogRef?.dismiss()
                        SenviaWorldContinuityEngine.pendingUnderseaStartInBoatingMode = false
                        sharedUnderwaterEngine.surfaceBoatingMode = false
                        open(act, TAB_UNDERWATER)
                    })
                row.addView(optBtn("⛵ Salish Boat", activeTabState == TAB_UNDERWATER && sharedUnderwaterEngine.surfaceBoatingMode, Color.parseColor("#38BDF8")) {
                        dialogRef?.dismiss()
                        SenviaWorldContinuityEngine.pendingUnderseaStartInBoatingMode = true
                        SenviaWorldContinuityEngine.pendingBoatingSpawnNearDock = false
                        sharedUnderwaterEngine.enterBoatingFromSurface()
                        open(act, TAB_UNDERWATER)
                    })
                    row.addView(optBtn("🤖 MechWarrior Sim", activeTabState == TAB_MECH_WARRIOR, Color.parseColor("#F97316")) {
                        dialogRef?.dismiss()
                        open(act, TAB_MECH_WARRIOR)
                    })
                    row.addView(optBtn("🌲 Sanctuary Grove", activeTabState == TAB_SANCTUARY, Color.parseColor("#81C784")) {
                        dialogRef?.dismiss()
                        open(act, TAB_SANCTUARY)
                    })
                    row.addView(optBtn("📐 .OBJ Modeler", activeTabState == TAB_OBJ_CAD, SenviaUiChrome.PRIMARY_CYAN) {
                        dialogRef?.dismiss()
                        open(act, TAB_OBJ_CAD)
                    })
                })
                rootCol.addView(navCard)
            }

            rootCol.addView(optBtn("✓ Done / Return to Simulation", true, SenviaUiChrome.ACCENT_GOLD) {
                dialogRef?.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            })
        }

        rebuildSheet?.invoke()
        SenviaPreferences.applyGlobalTypography(sv, context, forceTraversal = true)
        dialogRef = AlertDialog.Builder(context)
            .setView(sv)
            .create()
        dialogRef?.show()
    }

    fun isOverlayOpen(activity: Activity): Boolean {
        val decor = activity.window?.decorView ?: return false
        return decor.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveFullScreen(activity: Activity, enableFullScreen: Boolean) {
        val win = activity.window ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ctrl = win.insetsController
                if (ctrl != null) {
                    if (enableFullScreen) {
                        ctrl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    } else {
                        ctrl.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    }
                }
            } else {
                val decor = win.decorView
                decor.systemUiVisibility = if (enableFullScreen) {
                    (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
                } else {
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                }
            }
        }
    }

    private fun resolveOverlayHost(activity: Activity): Pair<FrameLayout, SenviaRootCanopyStack?>? {
        val content = activity.window?.decorView?.findViewById<FrameLayout>(android.R.id.content) ?: return null
        val canopyStack = (0 until content.childCount)
            .asSequence()
            .mapNotNull { content.getChildAt(it) as? SenviaRootCanopyStack }
            .firstOrNull()
        val host = canopyStack?.overlayHostContainer() ?: content
        return host to canopyStack
    }

    fun closeOverlayIfOpen(activity: Activity): Boolean {
        val decor = activity.window?.decorView ?: return false
        val existing = decor.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        (existing.parent as? ViewGroup)?.removeView(existing)
        applyImmersiveFullScreen(activity, enableFullScreen = false)
        activity.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        SenviaUiChrome.applyImmersiveSystemBars(activity)
        val savedOrient = forcedLandscapeSavedOrientation
        if (savedOrient != null) {
            forcedLandscapeSavedOrientation = null
            runCatching { activity.requestedOrientation = savedOrient }
        }
        return true
    }

    fun open(activity: Activity, initialTab: String = activeTabState) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        runCatching {
            val pDir = com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(activity)
            com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.mountPack(
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.SIMULATORS_STATE_RING, pDir,
            )
            if (initialTab == TAB_SANCTUARY) {
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.mountPack(
                    com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.SANCTUARY_SECTOR_SIM, pDir,
                )
            }
        }
        // Dismiss any active soft keyboard / EditText focus left behind by underlying activities (e.g., Apps filter)
        activity.currentFocus?.let { focused ->
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
        // Close sibling full-screen overlays cleanly so GLSurfaceView layers never stack
        SenviaObdDashboardOverlay.closeOverlayIfOpen(activity)
        SenviaWavefrontObjCadStudioOverlay.closeIfOpen(activity)
        com.senvia.workspace.net.SenviaClusterMeshOverlay.closeIfOpen(activity)

        val (hostContainer, canopyStack) = resolveOverlayHost(activity) ?: return
        activity.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // CRITICAL FOR WIDESCREEN/LANDSCAPE OPENGL:
        // Android GLSurfaceView (SurfaceView) ignores View.rotation! Never trap a simulator inside
        // SenviaRootCanopyStack's 90-deg virtual GPU rotation — switch to native Android landscape instead!
        val wasVirtuallyRotated = (canopyStack != null && abs(canopyStack.virtualDeckRotationDeg) > 45f)
        if (wasVirtuallyRotated) {
            canopyStack?.setVirtualDeckRotation(0f)
            if (forcedLandscapeSavedOrientation == null) {
                forcedLandscapeSavedOrientation = activity.requestedOrientation
            }
            runCatching { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR }
        } else if (activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_NOSENSOR) {
            // Allow smooth physical portrait <-> widescreen landscape rotation while Simulators Studio is open!
            if (forcedLandscapeSavedOrientation == null) {
                forcedLandscapeSavedOrientation = activity.requestedOrientation
            }
            runCatching { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR }
        }
        activity.window?.decorView?.findViewWithTag<View>(OVERLAY_TAG)?.let {
            (it.parent as? ViewGroup)?.removeView(it)
        }
        SenviaSimulatorConfig.sync(activity)
        activeTabState = initialTab

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)

        var rootRef: SimStudioAdaptiveRootLayout? = null

        fun detectLandscapeNow(): Boolean {
            val r = rootRef
            if (r != null && r.width > 120 && r.height > 120) {
                return r.isEffectiveDeckLandscape(r.width, r.height)
            }
            val hw = hostContainer.width
            val hh = hostContainer.height
            if (hw > 120 && hh > 120) return hw > hh
            if (canopyStack != null) return canopyStack.isCurrentlyLandscapeDeck()
            val dm = activity.resources.displayMetrics
            return dm.widthPixels > dm.heightPixels
        }

        var isLandscapeMode = detectLandscapeNow()
        var rebuildStudioRef: (() -> Unit)? = null

        val root = SimStudioAdaptiveRootLayout(activity) { nowLandscape ->
            if (isLandscapeMode != nowLandscape) {
                isLandscapeMode = nowLandscape
                rebuildStudioRef?.invoke()
            }
        }.apply {
            tag = OVERLAY_TAG
            isClickable = true
            isFocusable = true
            setBackgroundColor(0xFF02070C.toInt())
        }
        rootRef = root

        val fsStudio = SenviaPreferences.fontScale(activity)
        val screenWStudio = activity.resources.displayMetrics.widthPixels.coerceAtLeast(320)
        val qMinWStudio = (screenWStudio * 0.25f).roundToInt()

        fun pill(
            lbl: String,
            strokeCol: Int,
            selected: Boolean = false,
            compact: Boolean = false,
            onClick: () -> Unit,
        ): Button = Button(activity).apply {
            this.text = lbl
            this.typeface = tf
            this.textSize = (if (compact) 11.2f else 13.0f) * fsStudio
            this.isAllCaps = false
            this.maxLines = 1
            this.ellipsize = android.text.TextUtils.TruncateAt.END
            this.minHeight = 0; this.minimumHeight = 0
            val minPillW = if (compact) 0 else qMinWStudio
            this.minWidth = minPillW; this.minimumWidth = minPillW
            val ph = ((if (compact) 8 else 12) * d).roundToInt()
            val pv = ((if (compact) 5 else 10) * d).roundToInt()
            this.setPadding(ph, pv, ph, pv)
            this.background = SenviaUiChrome.roundedPanel(
                if (selected) 0xFF1A525C.toInt() else 0xFF0A1E26.toInt(),
                strokeCol,
                (if (compact) 9f else 12f) * d,
                2,
            )
            this.setTextColor(if (selected) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt())
            this.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                this.leftMargin = (3 * d).roundToInt()
            }
            this.setOnClickListener { onClick() }
        }

        fun toggleForcedFullScreenLandscape() {
            // Use TRUE native Android orientation changes so GLSurfaceView / SurfaceView renders crisp
            // unclipped widescreen landscape instead of broken View.rotation(90f)!
            val currentlyLandscape = detectLandscapeNow()
            canopyStack?.setVirtualDeckRotation(0f)
            root.setVirtualLandscape(false)
            if (forcedLandscapeSavedOrientation == null) {
                forcedLandscapeSavedOrientation = activity.requestedOrientation
            }
            runCatching {
                activity.requestedOrientation = if (currentlyLandscape) {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
            }
            root.postDelayed({
                isLandscapeMode = detectLandscapeNow()
                rebuildStudioRef?.invoke()
            }, 90L)
        }

        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tabBarScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
        }
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        tabBarScroll.addView(tabBar)
        val stageHost = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val mediaBanner = com.senvia.workspace.audio.SenviaTopPageDspMediaBannerView(activity)
        root.stageDeck.addView(topBar)
        root.stageDeck.addView(tabBarScroll)
        root.stageDeck.addView(mediaBanner)
        root.stageDeck.addView(stageHost)

        fun buildPerfAndPredictorConfigView(): ScrollView {
            val sv = ScrollView(activity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((6 * d).roundToInt(), (4 * d).roundToInt(), (6 * d).roundToInt(), (20 * d).roundToInt())
            }

            fun card(borderCol: Int = SenviaUiChrome.BORDER_TEAL): LinearLayout = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, borderCol, 14f * d, 1)
                setPadding((13 * d).roundToInt(), (11 * d).roundToInt(), (13 * d).roundToInt(), (11 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (9 * d).roundToInt() }
            }

            fun hdr(txt: String, colArgb: Int = SenviaUiChrome.PRIMARY_CYAN): TextView = TextView(activity).apply {
                typeface = tf
                textSize = 11.4f
                setTextColor(colArgb)
                text = txt
                setPadding(0, 0, 0, (5 * d).roundToInt())
            }

            // 1. Live Telemetry & Mathematical Predictive Cadence Card
            val activeLod = SenviaSimulatorConfig.resolveActiveLodTier(sharedFlightEngine.scheduler.emaFrameCpuMs)
            val liveCard = card(SenviaUiChrome.ACCENT_GOLD)
            liveCard.addView(hdr("PREDICTIVE MULTI-RATE CALCULATION CADENCE (RICHARDSON-TAYLOR + CFL)", SenviaUiChrome.ACCENT_GOLD))
            liveCard.addView(TextView(activity).apply {
                typeface = tf
                textSize = 10.2f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setLineSpacing(2f, 1.12f)
                text = sharedFlightEngine.scheduler.formatDetailedReport(
                    activeLod = activeLod,
                    fpsPreset = SenviaSimulatorConfig.targetFpsCached,
                    mode = SenviaSimulatorConfig.predictorModeCached,
                ) + "\n\nPredictor Law: dt_k* = clamp(min(sqrt(2 * tau_tol / ||d²y/dt²||), c_CFL / ||dy/dt||), dt_min, dt_max)\n" +
                    "• Stratum 0 (Fast 18..180 Hz): 6-DOF Flight Aerodynamics, Pacejka Tire Slip & Hill Muscle IK\n" +
                    "• Stratum 1 (Medium 6..45 Hz): 3D Cloud Advection, In-Cloud Vapor Immersion, Collisions & Pond Waves\n" +
                    "• Stratum 2 (Slow 1.2..15 Hz): 24h Solar/Lunar/Star Precession, Rayleigh/Mie Atmosphere & Fog"
            })
            col.addView(liveCard)

            // 2. Target Frames Per Second (FPS) Configuration Card
            val fpsCard = card(SenviaUiChrome.PRIMARY_CYAN)
            fpsCard.addView(hdr("1. TARGET FRAMES PER SECOND (FPS) — ACTIVE: ${SenviaSimulatorConfig.targetFpsCached.detailLabel}"))
            val fpsScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val fpsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (fp in SimTargetFpsPreset.values()) {
                val sel = fp == SenviaSimulatorConfig.targetFpsCached
                fpsRow.addView(pill(fp.shortLabel, if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    SenviaSimulatorConfig.setTargetFpsPreset(activity, fp)
                    rebuildStudioRef?.invoke()
                })
            }
            fpsScroll.addView(fpsRow)
            fpsCard.addView(fpsScroll)
            col.addView(fpsCard)

            // 3. 5-Tier Level of Detail (LOD) Configuration Card
            val lodCard = card(SenviaUiChrome.PRIMARY_CYAN)
            lodCard.addView(
                hdr(
                    "2. LEVEL OF DETAIL (LOD) — ${SenviaSimulatorConfig.lodPresetCached.shortLabel} " +
                        "(${activeLod.cloudClusterCount} 3D Clouds × ${activeLod.lobesPerCloud} Lobes • ${activeLod.starCatalogCount} Stars • ${activeLod.terrainGridRadius * 2}×${activeLod.terrainGridRadius * 2} Terrain)"
                )
            )
            val lodScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val lodRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (lp in SimLodPreset.values()) {
                val sel = lp == SenviaSimulatorConfig.lodPresetCached
                lodRow.addView(pill(lp.shortLabel, if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    SenviaSimulatorConfig.setLodPreset(activity, lp)
                    rebuildStudioRef?.invoke()
                })
            }
            lodScroll.addView(lodRow)
            lodCard.addView(lodScroll)
            col.addView(lodCard)

            // 4. Predictive Calculation Cadence Mode & Flight Controls Card
            val predCard = card(SenviaUiChrome.BORDER_TEAL)
            predCard.addView(hdr("3. CALCULATION FREQUENCY PREDICTOR POLICY & FLIGHT CONTROLS"))
            val predScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val predRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (pm in SimPredictorMode.values()) {
                val sel = pm == SenviaSimulatorConfig.predictorModeCached
                predRow.addView(pill(pm.shortLabel, if (sel) Color.parseColor("#34D399") else SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    SenviaSimulatorConfig.setPredictorMode(activity, pm)
                    rebuildStudioRef?.invoke()
                })
            }
            predScroll.addView(predRow)
            predCard.addView(predScroll)

            predCard.addView(Switch(activity).apply {
                text = "Car Controls: Place Rotary Steering Wheel on Left & Up/Down Gas-Brake on Right "
                typeface = tf
                textSize = 10.6f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding((4 * d).roundToInt(), (10 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
                isChecked = SenviaSimulatorConfig.carWheelOnLeftCached
                setOnCheckedChangeListener { _, checked ->
                    SenviaSimulatorConfig.setCarWheelOnLeft(activity, checked)
                }
            })

            predCard.addView(Switch(activity).apply {
                text = "Invert Flight & Parachute Twin-Thumb Pitch (Default: Both UP = Dive, Both DOWN = Lift) "
                typeface = tf
                textSize = 10.6f
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setPadding((4 * d).roundToInt(), (6 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
                isChecked = SenviaSimulatorConfig.invertFlightPitchCached
                setOnCheckedChangeListener { _, checked ->
                    SenviaSimulatorConfig.setInvertFlightPitch(activity, checked)
                }
            })
            col.addView(predCard)

            // 5. Quick Scenario Launchers Card
            val launchCard = card(SenviaUiChrome.ACCENT_GOLD)
            launchCard.addView(hdr("4. INSTANT 3D FLIGHT & WORLD SCENARIO LAUNCHERS", SenviaUiChrome.ACCENT_GOLD))
            val lScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val lRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            lRow.addView(pill("🎯 F-35 Ace Dogfight", Color.parseColor("#EF4444"), selected = true) {
                sharedFlightEngine.resetFlightScenario("F35_ACE_DOGFIGHT")
                activeTabState = TAB_FLIGHT
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🦅 F-117 Stealth Mission", SenviaUiChrome.ACCENT_GOLD) {
                sharedFlightEngine.resetFlightScenario("F117_STEALTH_STRIKE")
                activeTabState = TAB_FLIGHT
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🛡 Sky Shield CAP", Color.parseColor("#34D399")) {
                sharedFlightEngine.resetFlightScenario("SKY_SHIELD_CAP")
                activeTabState = TAB_FLIGHT
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🌤 Fly Through Clouds", Color.parseColor("#38BDF8")) {
                sharedFlightEngine.resetFlightScenario("CLIMB_THROUGH_CLOUDS")
                activeTabState = TAB_FLIGHT
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("☀ Sunlit Cloud Sea", SenviaUiChrome.ACCENT_GOLD) {
                sharedFlightEngine.resetFlightScenario("ABOVE_CLOUDS_DAY")
                activeTabState = TAB_FLIGHT
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("★ Night Sky & Stars", Color.parseColor("#A78BFA")) {
                sharedFlightEngine.resetFlightScenario("NIGHT_STARS_ABOVE_CLOUDS")
                activeTabState = TAB_FLIGHT
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🌅 Golden Dusk Skim", Color.parseColor("#FB923C")) {
                sharedFlightEngine.resetFlightScenario("GOLDEN_DUSK_SKIM")
                activeTabState = TAB_FLIGHT
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🏎 Driving Simulator", SenviaUiChrome.PRIMARY_CYAN) {
                activeTabState = TAB_TRACK_CAR
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("✏ Driving Track Editor", SenviaUiChrome.ACCENT_GOLD) {
                openDrivingEditorNext = true
                activeTabState = TAB_TRACK_CAR
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🌲 Sanctuary World", Color.parseColor("#81C784")) {
                activeTabState = TAB_SANCTUARY
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🛰 Space / ISS + 7-Continent Earth", Color.parseColor("#38BDF8")) {
                sharedSpaceEngine.selectScenario("VBAR_FINAL")
                activeTabState = TAB_SPACE_ISS
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🚀 Asteroid Photon Race", Color.parseColor("#F43F5E"), selected = true) {
                sharedSpaceEngine.selectScenario("ASTEROID_RACE")
                activeTabState = TAB_SPACE_ISS
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🤿 Reef & Shipwreck", Color.parseColor("#2DD4BF")) {
                sharedUnderwaterEngine.surfaceBoatingMode = false
                activeTabState = TAB_UNDERWATER
                rebuildStudioRef?.invoke()
            })
        lRow.addView(pill("⛵ Salish Boat", Color.parseColor("#38BDF8")) {
                sharedUnderwaterEngine.enterBoatingFromSurface()
                activeTabState = TAB_UNDERWATER
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🤖 MechWarrior 3D Sim", Color.parseColor("#F97316"), selected = true) {
                activeTabState = TAB_MECH_WARRIOR
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("📐 3D .OBJ & CAD Studio", SenviaUiChrome.ACCENT_GOLD) {
                activeTabState = TAB_OBJ_CAD
                rebuildStudioRef?.invoke()
            })
            lRow.addView(pill("🛡 ARK-64 Crypto Vault", SenviaUiChrome.PRIMARY_CYAN) {
                closeOverlayIfOpen(activity)
                SenviaArk64CryptoStudioOverlay.open(activity)
            })
            lRow.addView(pill("🤖 RPi PID / Servo", SenviaUiChrome.ACCENT_GOLD) {
                closeOverlayIfOpen(activity)
                SenviaRpiHardwareControlOverlay.open(activity)
            })
            lRow.addView(pill("🎤 Voice Command", SenviaUiChrome.PRIMARY_CYAN) {
                closeOverlayIfOpen(activity)
                SenviaSpeechCommandOverlay.open(activity)
            })
            lScroll.addView(lRow)
            launchCard.addView(lScroll)
            col.addView(launchCard)

            val continuityCard = card(0xFF34D399.toInt())
            continuityCard.addView(hdr("🌍 PHASE 4 WORLD CONTINUITY & SCENARIO BUNDLES", 0xFF34D399.toInt()))
            val liveCoord = SenviaWorldContinuityEngine.currentGeodeticForTab(activeTabState)
            continuityCard.addView(TextView(activity).apply {
                typeface = tf
                textSize = 10.2f * SenviaPreferences.fontScaleCached
                setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "WGS-84 Anchor: ${liveCoord.formatCompact()}\nBundles: /sdcard/Senvia/Sims/Scenarios/*.senvia.sim.json"
                setPadding(0, 0, 0, (6 * d).roundToInt())
            })
            val cScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val cRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            cRow.addView(pill("🌍 Corridors & Bundles...", 0xFF34D399.toInt(), selected = true) {
                SenviaWorldContinuityEngine.showWorldContinuityAndBundleDialog(activity) { targetTab ->
                    activeTabState = targetTab
                    rebuildStudioRef?.invoke()
                }
            })
            cRow.addView(pill("💾 Export .senvia.sim.json", SenviaUiChrome.PRIMARY_CYAN) {
                val out = runCatching { SenviaWorldContinuityEngine.exportScenarioBundle(activity) }.getOrNull()
                android.widget.Toast.makeText(
                    activity,
                    if (out != null) "Exported ${out.name}" else "Export failed",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            })
            cRow.addView(pill("🔐 Seal → ARK64 PNG", SenviaUiChrome.ACCENT_GOLD) {
                val out = runCatching { SenviaWorldContinuityEngine.exportScenarioBundle(activity, "ark64_sim_bundle") }.getOrNull()
                if (out != null) {
                    closeOverlayIfOpen(activity)
                    SenviaArk64CryptoStudioOverlay.open(activity, out)
                }
            })
            cScroll.addView(cRow)
            continuityCard.addView(cScroll)
            col.addView(continuityCard)

            sv.addView(col)
            return sv
        }

        fun rebuildStudio() {
            isLandscapeMode = detectLandscapeNow()
            applyImmersiveFullScreen(activity, enableFullScreen = isLandscapeMode)

            val padH = ((if (isLandscapeMode) 6 else 11) * d).roundToInt()
            val padTop = ((if (isLandscapeMode) 5 else 22) * d).roundToInt()
            val padBot = ((if (isLandscapeMode) 5 else 8) * d).roundToInt()
            root.stageDeck.setPadding(padH, padTop, padH, padBot)

            topBar.removeAllViews()
            tabBar.removeAllViews()
            stageHost.removeAllViews()

            val tabSpecs = listOf(
                TAB_SANCTUARY to "🌲 Grove",
                TAB_FLIGHT to "✈ Flight",
                TAB_TRACK_CAR to "🏎 Drive",
                TAB_MECH_WARRIOR to "🤖 Mech",
                TAB_SPACE_ISS to "🛰 Space",
                TAB_UNDERWATER to "🤿 Reef",
                TAB_OBJ_CAD to "📐 CAD",
                TAB_PERF_CONFIG to "⚙ Perf",
            )

            fun showStudioQuickToolbox(anchor: View) {
                SenviaTwoLayerToolboxPopup.show(
                    context = activity,
                    anchor = anchor,
                    title = "SIMULATORS // OPTIONS & STUDIOS",
                    categories = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "Render & FPS",
                            accentArgb = 0xFF38BDF8.toInt(),
                            items = listOf(
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🖥 Renderer: ${SenviaSimulatorConfig.renderBackendCached.shortLabel}" }, { SenviaSimulatorConfig.shouldUseOpenGlHardware() }) {
                                    SenviaSimulatorConfig.cycleRenderBackend(activity)
                                    rebuildStudio()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "✨ ${SenviaSimulatorConfig.antiAliasingModeCached.shortLabel}" }, { SenviaSimulatorConfig.antiAliasingModeCached != SimAntiAliasingMode.OFF }, 0xFF34D399.toInt()) {
                                    SenviaSimulatorConfig.cycleAntiAliasingMode(activity)
                                    rebuildStudio()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "⏱ Target FPS: ${SenviaSimulatorConfig.targetFpsCached.shortLabel}" }, { false }) {
                                    val vals = SimTargetFpsPreset.values()
                                    val nxt = vals[(SenviaSimulatorConfig.targetFpsCached.ordinal + 1) % vals.size]
                                    SenviaSimulatorConfig.setTargetFpsPreset(activity, nxt)
                                    rebuildStudio()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🧬 LOD Tier: ${SenviaSimulatorConfig.lodPresetCached.shortLabel}" }, { false }) {
                                    val vals = SimLodPreset.values()
                                    val nxt = vals[(SenviaSimulatorConfig.lodPresetCached.ordinal + 1) % vals.size]
                                    SenviaSimulatorConfig.setLodPreset(activity, nxt)
                                    rebuildStudio()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚙ Full Quick Settings / FPS / LOD..." }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                    showQuickSettingsDialog(activity) { rebuildStudio() }
                                },
                            ),
                        ),
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "External Studios",
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            items = listOf(
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "📊 OBD Cockpit" }, { false }, closeOnSelect = true) {
                                    closeOverlayIfOpen(activity)
                                    SenviaObdDashboardOverlay.open(activity, SenviaObdDashboardOverlay.TAB_COCKPIT)
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🧊 Open Fullscreen CAD Studio" }, { activeTabState == TAB_OBJ_CAD }) {
                                    activeTabState = TAB_OBJ_CAD; rebuildStudio()
                                },
                            ),
                        ),
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "World Continuity & Bundles",
                            accentArgb = 0xFF34D399.toInt(),
                            items = listOf(
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌍 World Continuity & Corridors..." }, { false }, 0xFF34D399.toInt(), closeOnSelect = true) {
                                    SenviaWorldContinuityEngine.showWorldContinuityAndBundleDialog(activity) { targetTab ->
                                        activeTabState = targetTab
                                        rebuildStudio()
                                    }
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({
                                    if (activeTabState == TAB_SPACE_ISS) "🛬 Re-enter (Space → Flight)" else "🚀 Ascend (Flight → Space)"
                                }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                    val c = if (activeTabState == TAB_SPACE_ISS) SenviaWorldCorridor.SPACE_REENTRY_TO_FLIGHT else SenviaWorldCorridor.FLIGHT_ASCENT_TO_ORBIT
                                    val res = SenviaWorldContinuityEngine.executeCorridorTransition(activity, c)
                                    android.widget.Toast.makeText(activity, res.optString("summary", c.label), android.widget.Toast.LENGTH_SHORT).show()
                                    activeTabState = c.targetTab
                                    rebuildStudio()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({
                                    if (activeTabState == TAB_SANCTUARY) "✈ Lift Off Over Sanctuary" else "🌲 Descend to Sanctuary Sector"
                                }, { false }, 0xFF34D399.toInt(), closeOnSelect = true) {
                                    val c = if (activeTabState == TAB_SANCTUARY) SenviaWorldCorridor.SANCTUARY_TO_COASTAL_FLIGHT else SenviaWorldCorridor.FLIGHT_OVER_SANCTUARY
                                    val res = SenviaWorldContinuityEngine.executeCorridorTransition(activity, c)
                                    android.widget.Toast.makeText(activity, res.optString("summary", c.label), android.widget.Toast.LENGTH_SHORT).show()
                                    activeTabState = c.targetTab
                                    rebuildStudio()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "💾 Export .senvia.sim.json Bundle" }, { false }, SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) {
                                    val out = runCatching { SenviaWorldContinuityEngine.exportScenarioBundle(activity) }.getOrNull()
                                    android.widget.Toast.makeText(activity, if (out != null) "Saved ${out.name}" else "Export failed", android.widget.Toast.LENGTH_LONG).show()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🔐 Seal Bundle → ARK64 PNG" }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                    val out = runCatching { SenviaWorldContinuityEngine.exportScenarioBundle(activity, "ark64_world_bundle") }.getOrNull()
                                    if (out != null) {
                                        closeOverlayIfOpen(activity)
                                        SenviaArk64CryptoStudioOverlay.open(activity, out)
                                    }
                                },
                            ),
                        ),
                    ),
                )
            }

            if (isLandscapeMode) {
                // Single ultra-sleek horizontal landscape control + tab bar (~34dp total height) so the 3D simulator
                // claims ~90% of the widescreen display height with zero cramping!
                mediaBanner.visibility = View.GONE
                tabBarScroll.visibility = View.GONE
                topBar.orientation = LinearLayout.HORIZONTAL
                topBar.gravity = Gravity.CENTER_VERTICAL
                topBar.setPadding(0, 0, 0, (2 * d).roundToInt())

                val toolsBtnLand = pill("⚙", SenviaUiChrome.ACCENT_GOLD, selected = true, compact = true) {}
                toolsBtnLand.setOnClickListener { v -> showStudioQuickToolbox(v) }
                topBar.addView(toolsBtnLand)

                val landTabsScroll = HorizontalScrollView(activity).apply {
                    this.isHorizontalScrollBarEnabled = false
                    this.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        this.leftMargin = (3 * d).roundToInt()
                        this.rightMargin = (3 * d).roundToInt()
                    }
                }
                val landTabsRow = LinearLayout(activity).apply {
                    this.orientation = LinearLayout.HORIZONTAL
                    this.gravity = Gravity.CENTER_VERTICAL
                }
                for ((tKey, tLbl) in tabSpecs) {
                    val sel = activeTabState == tKey
                    landTabsRow.addView(pill(tLbl, if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL, selected = sel, compact = true) {
                        activeTabState = tKey
                        rebuildStudio()
                    })
                }
                landTabsScroll.addView(landTabsRow)
                topBar.addView(landTabsScroll)

                topBar.addView(pill(if (SenviaSimulatorConfig.simulationsPaused) "▶" else "⏸", if (SenviaSimulatorConfig.simulationsPaused) 0xFF34D399.toInt() else SenviaUiChrome.ACCENT_GOLD, selected = SenviaSimulatorConfig.simulationsPaused, compact = true) {
                    SenviaSimulatorConfig.toggleSimulationsPaused()
                    rebuildStudio()
                })
                topBar.addView(pill("⛶ Port", SenviaUiChrome.PRIMARY_CYAN, compact = true) {
                    toggleForcedFullScreenLandscape()
                })
                topBar.addView(pill("✕", Color.parseColor("#EF4444"), compact = true) {
                    closeOverlayIfOpen(activity)
                })
            } else {
                mediaBanner.visibility = View.VISIBLE
                topBar.orientation = LinearLayout.VERTICAL
                topBar.setPadding(0, 0, 0, (4 * d).roundToInt())
                val hdrRowPort = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val toolsBtnPort = pill("Quick", SenviaUiChrome.ACCENT_GOLD, selected = true, compact = true) {}
                toolsBtnPort.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                }
                toolsBtnPort.setOnClickListener { v -> showStudioQuickToolbox(v) }
                hdrRowPort.addView(toolsBtnPort)
                val simsPausedNow = SenviaSimulatorConfig.simulationsPaused
                hdrRowPort.addView(pill(if (simsPausedNow) "▶ Resume" else "⏸ Pause", if (simsPausedNow) 0xFF34D399.toInt() else SenviaUiChrome.PRIMARY_CYAN, selected = simsPausedNow, compact = true) {
                    SenviaSimulatorConfig.toggleSimulationsPaused()
                    rebuildStudio()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                    }
                })
                hdrRowPort.addView(pill("⛶ Rotate", SenviaUiChrome.ACCENT_GOLD, compact = true) {
                    toggleForcedFullScreenLandscape()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                    }
                })
                hdrRowPort.addView(pill("✕ Close", Color.parseColor("#EF4444"), compact = true) {
                    closeOverlayIfOpen(activity)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                    }
                })
                topBar.addView(hdrRowPort)

                // 100%-Visible Simulator Switcher Grid (3 rows x <=3 cols so every button is >= 1/3 screen width!)
                tabBarScroll.visibility = View.VISIBLE
                tabBar.orientation = LinearLayout.VERTICAL
                tabBar.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                tabBarScroll.isFillViewport = true
                tabBar.setPadding(0, 0, 0, (4 * d).roundToInt())
                val colsPerRow = 3
                var idxTab = 0
                while (idxTab < tabSpecs.size) {
                    val endTab = min(idxTab + colsPerRow, tabSpecs.size)
                    val gridRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { if (endTab < tabSpecs.size) bottomMargin = (3 * d).roundToInt() }
                    }
                    for (tIdx in idxTab until endTab) {
                        val (tKey, tLbl) = tabSpecs[tIdx]
                        val sel = activeTabState == tKey
                        val tabBtn = Button(activity).apply {
                            text = tLbl
                            typeface = tf
                            textSize = 12.6f * fsStudio
                            isAllCaps = false
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            minHeight = 0; minimumHeight = 0
                            minWidth = qMinWStudio; minimumWidth = qMinWStudio
                            setPadding((6 * d).roundToInt(), (9 * d).roundToInt(), (6 * d).roundToInt(), (9 * d).roundToInt())
                            background = SenviaUiChrome.roundedPanel(
                                if (sel) 0xFF1A525C.toInt() else 0xFF0A1E26.toInt(),
                                if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                                9f * d,
                                2,
                            )
                            setTextColor(if (sel) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt())
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                            }
                            setOnClickListener {
                                activeTabState = tKey
                                rebuildStudio()
                            }
                        }
                        gridRow.addView(tabBtn)
                    }
                    tabBar.addView(gridRow)
                    idxTab = endTab
                }
            }

            when (activeTabState) {
                TAB_FLIGHT -> {
                    val flightPanel = SenviaFlightSimulatorPanel(
                        context = activity,
                        tf = tf,
                        fillHeight = true,
                        engine = sharedFlightEngine,
                    )
                    stageHost.addView(
                        flightPanel,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }

                TAB_TRACK_CAR -> {
                    val trackPanel = GroveTrackLoopCarSimPanel(
                        context = activity,
                        groveHost = GroveSimulationHub.simulation,
                        tf = tf,
                        fillHeight = true,
                        sharedEngine = sharedTrackCarEngine,
                    )
                    if (openDrivingEditorNext) {
                        openDrivingEditorNext = false
                        trackPanel.carSim.trackEditorActive = true
                        trackPanel.carSim.cameraMode = com.senvia.workspace.grove.TrackCameraMode.TOP_MAP
                    }
                    stageHost.addView(
                        trackPanel,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }

                TAB_SPACE_ISS -> {
                    val spacePanel = SenviaOrbitalIssSpacePanel(
                        context = activity,
                        tf = tf,
                        engine = sharedSpaceEngine,
                    )
                    stageHost.addView(
                        spacePanel,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }

                TAB_UNDERWATER -> {
                    val reefPanel = SenviaUnderwaterReefPanel(
                        context = activity,
                        tf = tf,
                        engine = sharedUnderwaterEngine,
                    )
                    stageHost.addView(
                        reefPanel,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }

                TAB_MECH_WARRIOR -> {
                    val mechPanel = SenviaMechWarriorPanel(
                        context = activity,
                        tf = tf,
                        engine = sharedMechEngine,
                    )
                    stageHost.addView(
                        mechPanel,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }

                TAB_SANCTUARY -> {
                    val sanctuaryPanel = GroveSimulationPanel(activity).apply {
                        attachFullScreenController(true) {
                            toggleForcedFullScreenLandscape()
                        }
                    }
                    stageHost.addView(
                        sanctuaryPanel,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }

                TAB_OBJ_CAD -> {
                    val cadPanel = SenviaWavefrontObjCadStudioOverlay.buildEmbeddedPanel(
                        activity = activity,
                        tf = tf,
                        initialObjFile = null,
                        onClose = null,
                        includeMediaBanner = false,
                    )
                    stageHost.addView(
                        cadPanel,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }

                else -> {
                    stageHost.addView(buildPerfAndPredictorConfigView())
                }
            }
        }

        rebuildStudioRef = {
            rebuildStudio()
            SenviaPreferences.applyGlobalTypography(root, activity, forceTraversal = true)
        }
        activeRebuildStudioRef = rebuildStudioRef
        rebuildStudio()
        SenviaPreferences.applyGlobalTypography(root, activity, forceTraversal = true)
        val prefListener = SenviaPreferences.Listener {
            if (root.isAttachedToWindow && SenviaSafeUi.isActivityAlive(activity)) {
                rebuildStudioRef?.invoke()
            }
        }
        SenviaPreferences.addListener(prefListener)
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                SenviaPreferences.applyGlobalTypography(root, activity, forceTraversal = true)
            }
            override fun onViewDetachedFromWindow(v: View) {
                SenviaPreferences.removeListener(prefListener)
                if (activeRebuildStudioRef === rebuildStudioRef) activeRebuildStudioRef = null
            }
        })
        hostContainer.addView(
            root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    fun formatCliReport(context: Context): String {
        SenviaSimulatorConfig.sync(context)
        val e = sharedFlightEngine
        val lod = SenviaSimulatorConfig.resolveActiveLodTier(e.scheduler.emaFrameCpuMs)
        val knots = (e.airspeedMps * 1.94384f).roundToInt()
        val altFt = (e.posY * 3.28084f).roundToInt()
        return String.format(
            Locale.US,
            "Senvia 3D Simulators Studio [Standalone Top-Level Hub — Decoupled from Grove]\n" +
                "  Flight Sim : %d KT (%.1f m/s, Mach %.2f) • Alt %d ft (%.0f m) • %s • In-Cloud %.0f%% • Above-Clouds %.0f%%\n" +
                "  Celestial  : Clock %05.2fh • Sun El %+.1f° • Stars %.0f%% (%d/%d active) • Pitch %+.1f° • Bank %+.1f° • HDG %03.0f°\n" +
                "  %s\n",
            knots,
            e.airspeedMps,
            e.machNumber,
            altFt,
            e.posY,
            e.cloudStratumStatusLabel(),
            e.inCloudImmersion01 * 100f,
            e.aboveCloudFraction01 * 100f,
            e.localClockHours,
            e.sunElevationDeg,
            e.starVisibility01 * 100f,
            lod.starCatalogCount,
            SenviaFlightSimulatorEngine.MAX_STARS,
            e.pitchDeg,
            e.bankRollDeg,
            e.headingCompassDeg,
            e.scheduler.formatDetailedReport(
                activeLod = lod,
                fpsPreset = SenviaSimulatorConfig.targetFpsCached,
                mode = SenviaSimulatorConfig.predictorModeCached,
            ),
        )
    }
}
