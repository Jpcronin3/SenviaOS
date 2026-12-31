package com.senvia.workspace.shell


import com.senvia.workspace.audio.SentiaMindSharedBus
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.graphics.RectF
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telecom.Call
import android.telecom.TelecomManager
import android.util.Log
import android.view.Choreographer
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.View
import android.widget.Toast
import com.senvia.workspace.apps.SenviaAppsActivity
import com.senvia.workspace.audio.EngineEarBridge
import com.senvia.workspace.audio.SenviaAudioActivity
import com.senvia.workspace.config.SenviaConfigActivity
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.crypto.SenviaArk64GlyphstreamBridge
import com.senvia.workspace.files.SenviaFilesActivity
import com.senvia.workspace.firewall.SenviaFirewallActivity
import com.senvia.workspace.glyphstream.GlyphstreamLatentObservatoryOverlay
import com.senvia.workspace.glyphstream.GlyphstreamTraceConsoleOverlay
import com.senvia.workspace.grove.GroveSelfObserverBridge
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.vision.AlpheuVisionBridge
import com.senvia.workspace.grove.GroveState
import com.senvia.workspace.grove.SenviaGroveActivity
import com.senvia.workspace.keypad.KeypadAlphabetEngine
import com.senvia.workspace.keypad.SenviaInCallService
import com.senvia.workspace.keypad.SenviaKeypadActivity
import com.senvia.workspace.keypad.SenviaScientificCalculator
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.terminal.SenviaLocalShellServer
import com.senvia.workspace.terminal.SenviaTerminalActivity
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.senvia.workspace.ui.SenviaLockScreenGuard
import com.senvia.workspace.ui.SenviaDialerAndRolesConciergeOverlay
import com.senvia.workspace.ui.SenviaNavigation
import com.senvia.workspace.ui.SenviaPreferredAppsAndPermissionsManager
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.concurrent.Executors
import com.senvia.workspace.webui.SenviaLlmBridge
import com.senvia.workspace.webui.SenviaWebUiActivity
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.min
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.senvia.workspace.audio.CognitiveCoreHomeBarView
import com.senvia.workspace.audio.SenviaSystemTts
import com.senvia.workspace.docs.SenviaDocsAndRegistry
import com.senvia.workspace.firewall.GuardInlineBannerView
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.obd.SenviaObdEngine

class SenviaHomeActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingReasons = AtomicInteger(SenviaReason.NONE)

    private var surfaceView: View? = null
    private var safeOrientationListener: OrientationEventListener? = null
    private var rootCanopyStack: SenviaRootCanopyStack? = null
    private var fixedVineCanopyView: FixedVineCanopyView? = null
    private var homeHeaderContainer: FrameLayout? = null
    private var topHudContainer: LinearLayout? = null
    private var homeMediaBanner: com.senvia.workspace.audio.SenviaTopPageDspMediaBannerView? = null
    private var homeGuardBanner: GuardInlineBannerView? = null
    private var homeCognitiveBar: CognitiveCoreHomeBarView? = null
    private var keypadOverlayProxy: View? = null
    private var customStripContainer: FrameLayout? = null
    private var simpleHomeView: SimpleShellHomeView? = null
    private var renderedTileStripRevision: Long = -1L
    private val bgInitWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-home-init").apply { isDaemon = true }
    }
    private var surfaceReady = false
    private var resumed = false
    private var choreographerArmed = false
    private var lastFrameMs = 0L
    private var isCompactLowRamTier = false

    // Brief-hold (~0.5s) on Cube/Lower Deck + swipe-up sliding phone & scientific calculator state
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var holdSwipeLatched = false
    private var holdSlideDragging = false
    private var swipeDownClosing = false
    private var keypadTarget = 0f
    private var keypadAnimating = false

    // Multi-tap / T9 state for the Main Page Sliding Keypad
    private var pendingMultiKey: Char = '\u0000'
    private var pendingMultiIdx: Int = 0
    private var pendingMultiMs: Long = 0L
    private var t9DigitBuffer: String = ""
    private var t9CandidateIdx: Int = 0
    private var pendingCallTarget: String = ""

    private var toneGen: ToneGenerator? = null

    private val commitMultiTapRunnable = Runnable {
        val ws = SenviaWorkspaceRoot.get(this@SenviaHomeActivity)
        commitPendingMultiTap(ws)
        invalidateSurface(SenviaReason.TOUCH)
    }

    private val holdLatchRunnable = Runnable {
        holdSwipeLatched = true
        surfaceView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private val keypadAnimRunnable = object : Runnable {
        override fun run() {
            if (!keypadAnimating || !resumed) return
            val ws = SenviaWorkspaceRoot.get(this@SenviaHomeActivity)
            val cur = ws.shellRenderer.keypadSlideProgress
            val diff = keypadTarget - cur
            if (abs(diff) <= 0.012f) {
                ws.shellRenderer.keypadSlideProgress = keypadTarget
                keypadOverlayProxy?.let { kp -> rootCanopyStack?.setKeypadRevealFraction(kp, keypadTarget) }
                keypadAnimating = false
                invalidateSurface(SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                return
            }
            val nextProg = (cur + diff * 0.34f).coerceIn(0f, 1f)
            ws.shellRenderer.keypadSlideProgress = nextProg
            keypadOverlayProxy?.let { kp -> rootCanopyStack?.setKeypadRevealFraction(kp, nextProg) }
            invalidateSurface(SenviaReason.TOUCH)
            mainHandler.postDelayed(this, 16L)
        }
    }

    private val wakeListener = SenviaTelemetry.WakeListener { mask ->
        invalidateSurface(mask)
    }

    private var backInvokedCallback: Any? = null

    private val prefListener = SenviaPreferences.Listener {
        applyShellOrientation()
        SenviaLockScreenGuard.applyToHomeActivity(this)
        val ws = SenviaWorkspaceRoot.get(this)
        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
        syncShellHomeModeUi()
        invalidateSurface(SenviaReason.CONFIG or SenviaReason.TRIADIC or SenviaReason.FORCE_REDRAW)
    }

    private val obdWakeListener: (SenviaObdEngine.ObdTelemetrySnapshot) -> Unit = {
        invalidateSurface(SenviaReason.SAMPLES or SenviaReason.FORCE_REDRAW)
    }

    private val callStateListener = SenviaInCallService.CallStateListener {
        val c = SenviaInCallService.activeCall
        if (c != null && SenviaInCallService.callStateOf(c) == Call.STATE_RINGING) {
            val ws = SenviaWorkspaceRoot.get(this@SenviaHomeActivity)
            ws.shellRenderer.keypadCalcActive = false
            animateKeypadTo(1f)
        }
        invalidateSurface(SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
    }

    private val natureTickRunnable: Runnable = Runnable {
        if (resumed && surfaceReady) {
            invalidateSurface(SenviaReason.IDLE_TICK)
        }
    }

    private val frameCallback: Choreographer.FrameCallback = Choreographer.FrameCallback {
        choreographerArmed = false
        val ws = SenviaWorkspaceRoot.get(this)
        val snap = ws.shellConfig.current
        if (!resumed || !surfaceReady || !snap.enabled) return@FrameCallback

        val minIntervalMs = if (keypadAnimating || holdSlideDragging || swipeDownClosing) {
            16L
        } else {
            1000L / snap.fps.coerceIn(1, 120)
        }
        val urgentSizeOrRedraw = (pendingReasons.get() and (SenviaReason.SURFACE_SIZE or SenviaReason.FORCE_REDRAW or SenviaReason.VISIBILITY)) != 0
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastFrameMs
        if (!urgentSizeOrRedraw && elapsed < minIntervalMs) {
            scheduleDelayedVSync(minIntervalMs - elapsed)
            return@FrameCallback
        }

        val extra = pendingReasons.getAndSet(SenviaReason.NONE)
        val inv = ws.shellRenderer.evaluateInvalidation(snap, ws.telemetry, extra)
        if (inv.changed) {
            lastFrameMs = now
            drawFrame(snap, ws)
        }

        val coreReady = ws.telemetry.ai == SenviaTelemetry.AI_READY
        if (pendingReasons.get() != SenviaReason.NONE) {
            mainHandler.removeCallbacks(postVSyncRunnable)
            mainHandler.postDelayed(postVSyncRunnable, minIntervalMs)
        } else if (coreReady && snap.idleFps > 0) {
            mainHandler.removeCallbacks(natureTickRunnable)
            mainHandler.postDelayed(natureTickRunnable, 1000L / snap.idleFps)
        } else if (coreReady && SenviaPreferences.natureModifierEnabled(this)) {
            if (isCompactLowRamTier) {
                mainHandler.removeCallbacks(natureTickRunnable)
                mainHandler.postDelayed(natureTickRunnable, 1500L)
            } else {
                mainHandler.removeCallbacks(natureTickRunnable)
                mainHandler.postDelayed(natureTickRunnable, 42L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isCompactLowRamTier = SenviaAdaptiveFormFactorAndEcoGovernor.currentDeviceTier(this) == EcoPerformanceTier.COMPACT_LOW_RAM
        applyShellOrientation()
        SenviaUiChrome.applyImmersiveSystemBars(this)
        SenviaLockScreenGuard.applyToHomeActivity(this)
        SenviaLockScreenGuard.syncStartupPolicyIfEnabled(this)
        registerModernBackCallbackIfSupported()
        SenviaPreferences.hideHomeBranding(this)
        SenviaPreferences.homeGlyphstreamSystemView(this)
        SenviaPreferredAppsAndPermissionsManager.hasSeenDialerIntro(this)
        GroveSelfObserverBridge.bindWorkspaceContext(this)
        EngineEarBridge.ensureGlyphstreamAcousticWired()
        AlpheuVisionBridge.ensureGlyphstreamVisionWired()
        SenviaArk64GlyphstreamBridge.ensureGlyphstreamArk64Wired()
        SenviaSystemTts.init(this)
        SenviaActivityLog.start(this)
        SenviaLocalShellServer.ensureStarted(this)
        SenviaObdEngine.ensureAutoConnectWatcherRegistered(this)
        SenviaWallpaperSync.ensureSyncedAsync(this)
        val ws = SenviaWorkspaceRoot.get(this)

        ws.shellConfig.load { snapshot ->
            SenviaSafeUi.runOnUiIfAlive(this@SenviaHomeActivity, "SenviaHomeActivity#shellConfigLoad") {
                ws.telemetry.sampleIntervalMs = snapshot.sampleMs
                ws.shellRenderer.invalidateAll(snapshot)
                invalidateSurface(SenviaReason.CONFIG or SenviaReason.FORCE_REDRAW)
            }
        }

        val gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    val sv = surfaceView ?: return false
                    val snap = ws.shellConfig.current

                    // 1. Acoustic Danger HUD Banner Tap-to-Acknowledge
                    if (ws.shellRenderer.hitHazardBanner(e.x, e.y, sv.width, sv.height, snap, ws.telemetry)) {
                        sv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        EngineEarBridge.acknowledgeHazard(this@SenviaHomeActivity)
                        Toast.makeText(this@SenviaHomeActivity, "Acoustic danger alert acknowledged", Toast.LENGTH_SHORT).show()
                        invalidateSurface(SenviaReason.AUDIO or SenviaReason.FORCE_REDRAW)
                        return true
                    }

                    // 2. Sliding Phone & Scientific Calculator Tap Handling (when keypad is exposed)
                    val keyToken = ws.shellRenderer.hitKeypadToken(e.x, e.y, sv.width, sv.height, snap)
                    if (keyToken != null) {
                        sv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        handleKeypadToken(keyToken, ws)
                        return true
                    }

                    if (SenviaPreferences.natureModifierEnabled(this@SenviaHomeActivity)) {
                        ws.shellRenderer.toCanonicalDesignPoint(e.x, e.y, sv.width, sv.height, snap)?.let { (dx, dy) ->
                            LivingCanopyNatureEngine.notifyTouchRipple(dx, dy, sv.width > sv.height)
                        }
                    }

                    // 2B. First-Boot Orientation Cube [?] Help Icon Tap -> Launch Live Visual Home Screen Gesture Coach
                    if (ws.shellRenderer.hitFirstBootOrientationCubeHelp(e.x, e.y, sv.width, sv.height, snap)) {
                        sv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        openLiveHomeDialerGestureCoach(ws)
                        invalidateSurface(SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                        return true
                    }

                    // 3. Standard Canopy Node Hit
                    val hit = ws.shellRenderer.hit(e.x, e.y, sv.width, sv.height, snap)
                        ?: return false
                    invalidateSurface(SenviaReason.TOUCH)
                    if (hit.type == SenviaNodeType.WAVEFORM) {
                        val pt = ws.shellRenderer.toCanonicalDesignPoint(e.x, e.y, sv.width, sv.height, snap)
                        val wfCtrl = pt?.let { (dx, dy) -> hit.hitWaveformControl(dx, dy) }
                        if (wfCtrl != null) {
                            sv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            handleWaveformControlTap(wfCtrl, ws)
                            return true
                        }
                    }
                    if (hit.type == SenviaNodeType.TRIADIC_MATRIX) {
                        val pt = ws.shellRenderer.toCanonicalDesignPoint(e.x, e.y, sv.width, sv.height, snap)
                        val sysCtrl = pt?.let { (dx, dy) -> hit.hitTriadicSystemViewControl(dx, dy) }
                        if (sysCtrl == "TOGGLE_GLYPHSTREAM" || sysCtrl == "TOGGLE_RGB") {
                            sv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            val activeGs = SenviaPreferences.toggleHomeGlyphstreamSystemView(this@SenviaHomeActivity)
                            if (activeGs) {
                                EngineEarBridge.ensureGlyphstreamAcousticWired()
                                GroveSimulationHub.ensureGlyphstreamCalibrationWired()
                            }
                            ws.shellRenderer.invalidateAll(snap)
                            invalidateSurface(SenviaReason.TRIADIC or SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                            return true
                        }
                        if (sysCtrl == "OPEN_OBSERVATORY") {
                            sv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            EngineEarBridge.ensureGlyphstreamAcousticWired()
                            AlpheuVisionBridge.ensureGlyphstreamVisionWired()
                            SenviaArk64GlyphstreamBridge.ensureGlyphstreamArk64Wired()
                            GroveSimulationHub.ensureGlyphstreamCalibrationWired()
                            AlpheuVisionBridge.captureAndPublishLiveVision(this@SenviaHomeActivity)
                            GlyphstreamLatentObservatoryOverlay.open(this@SenviaHomeActivity) {
                                SenviaPreferences.setHomeGlyphstreamSystemView(this@SenviaHomeActivity, false)
                                applyShellOrientation()
                                ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                                invalidateSurface(SenviaReason.TRIADIC or SenviaReason.FORCE_REDRAW)
                            }
                            return true
                        }
                        val cellIdx = pt?.let { (dx, dy) -> hit.hitTriadicCell(dx, dy) } ?: -1
                        if (cellIdx >= 0) {
                            showTriadicComponentDialog(ws.telemetry.describeTriadicComponent(cellIdx), ws)
                            return true
                        }
                    }
                    if (hit.type == SenviaNodeType.INTEGRITY) {
                        sv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        showOrientationCubeCalibrationDialog(ws)
                        return true
                    }
                    dispatchAction(hit.action, ws)
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float,
                ): Boolean {
                    if (holdSwipeLatched || holdSlideDragging || swipeDownClosing) return false
                    if (e1 != null && ws.shellRenderer.keypadSlideProgress < 0.1f) {
                        val dy = e1.y - e2.y
                        val dx = abs(e1.x - e2.x)
                        if (dy > 110f && dy > dx * 1.25f && velocityY < -250f) {
                            SenviaNavigation.switchToTab(this@SenviaHomeActivity, SenviaAppsActivity::class.java)
                            return true
                        }
                    }
                    return false
                }

                override fun onScroll(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    distanceX: Float,
                    distanceY: Float,
                ): Boolean {
                    if (holdSwipeLatched || holdSlideDragging || ws.shellRenderer.keypadSlideProgress > 0.15f) {
                        return false
                    }
                    val sv = surfaceView ?: return false
                    if (e1 != null && abs(distanceX) > abs(distanceY)) {
                        val hitNode = ws.shellRenderer.hit(e1.x, e1.y, sv.width, sv.height, ws.shellConfig.current)
                        val pt = ws.shellRenderer.toCanonicalDesignPoint(e1.x, e1.y, sv.width, sv.height, ws.shellConfig.current)
                        if (hitNode?.type == SenviaNodeType.INTEGRITY || (pt != null && pt.second >= 1180f)) {
                            ws.telemetry.nudgeHeadingDeg(-distanceX * 0.42f)
                            invalidateSurface(SenviaReason.COMPASS or SenviaReason.TOUCH)
                            return true
                        }
                    }
                    return false
                }

                override fun onLongPress(e: MotionEvent) {
                    val sv = surfaceView ?: return
                    if (holdSlideDragging) return
                    val snap = ws.shellConfig.current
                    if (ws.shellRenderer.keypadSlideProgress > 0.75f) {
                        val kt = ws.shellRenderer.hitKeypadToken(e.x, e.y, sv.width, sv.height, snap)
                        if (ws.shellRenderer.keypadCalcActive) {
                            if (kt == "CALC_DEL" || kt == "CALC_AC") {
                                SenviaScientificCalculator.handleToken("CALC_AC")
                                invalidateSurface(SenviaReason.TOUCH)
                                return
                            } else if (kt == "CALC_ANS" || kt == "CALC_COPY") {
                                copyCalculatorResultToClipboard()
                                return
                            }
                        } else if (kt == "0") {
                            commitPendingMultiTap(ws)
                            commitPendingT9(ws)
                            if (ws.shellRenderer.keypadDigits.length < 64) {
                                ws.shellRenderer.keypadDigits += "+"
                                invalidateSurface(SenviaReason.TOUCH)
                            }
                            return
                        } else if (kt == "DEL") {
                            resetComposingBuffers(ws)
                            ws.shellRenderer.keypadDigits = ""
                            invalidateSurface(SenviaReason.TOUCH)
                            return
                        }
                    }
                    if (ws.shellRenderer.keypadSlideProgress < 0.25f &&
                        ws.shellRenderer.isLowerDeckTouch(e.x, e.y, sv.width, sv.height, snap)
                    ) {
                        return
                    }
                    val hit = ws.shellRenderer.hit(e.x, e.y, sv.width, sv.height, snap)
                    if (hit != null) {
                        dispatchAction(hit.action, ws)
                    }
                }
            },
            mainHandler,
        )

        val sv = object : View(this) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                surfaceReady = true
                invalidateSurface(SenviaReason.VISIBILITY or SenviaReason.FORCE_REDRAW)
            }

            override fun onDetachedFromWindow() {
                surfaceReady = false
                mainHandler.removeCallbacks(postVSyncRunnable)
                ws.shellRenderer.release()
                super.onDetachedFromWindow()
            }

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (w > 0 && h > 0) {
                    surfaceReady = true
                    ws.shellRenderer.invalidateAll(ws.shellConfig.current)
                    postInvalidate()
                }
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                ws.shellRenderer.render(canvas, width, height, ws.shellConfig.current, ws.telemetry)
            }
            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        touchDownX = event.x
                        touchDownY = event.y
                        holdSwipeLatched = false
                        holdSlideDragging = false
                        swipeDownClosing = false
                        mainHandler.removeCallbacks(holdLatchRunnable)
                        if (ws.shellRenderer.keypadSlideProgress < 0.1f) {
                            mainHandler.postDelayed(holdLatchRunnable, HOLD_LATCH_MS)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - touchDownX
                        val dy = event.y - touchDownY
                        if (!holdSwipeLatched && (abs(dx) > 34f || abs(dy) > 34f)) {
                            mainHandler.removeCallbacks(holdLatchRunnable)
                        }
                        val gestureSpan = (min(width, height) * 0.36f).coerceAtLeast(160f)
                        if (holdSwipeLatched && dy < -24f) {
                            holdSlideDragging = true
                            keypadAnimating = false
                            mainHandler.removeCallbacks(keypadAnimRunnable)
                            val dragProg = ((-dy - 24f) / gestureSpan).coerceIn(0f, 1f)
                            ws.shellRenderer.keypadSlideProgress = dragProg
                            keypadOverlayProxy?.let { kp -> rootCanopyStack?.setKeypadRevealFraction(kp, dragProg) }
                            invalidateSurface(SenviaReason.TOUCH)
                            return true
                        } else if (ws.shellRenderer.keypadSlideProgress > 0.85f &&
                            dy > 44f &&
                            abs(dy) > abs(dx) * 1.4f &&
                            (ws.shellRenderer.isLowerDeckTouch(touchDownX, touchDownY, width, height, ws.shellConfig.current) || touchDownY < height * 0.62f)
                        ) {
                            swipeDownClosing = true
                            keypadAnimating = false
                            mainHandler.removeCallbacks(keypadAnimRunnable)
                            val closeProg = (1f - ((dy - 44f) / gestureSpan)).coerceIn(0f, 1f)
                            ws.shellRenderer.keypadSlideProgress = closeProg
                            keypadOverlayProxy?.let { kp -> rootCanopyStack?.setKeypadRevealFraction(kp, closeProg) }
                            invalidateSurface(SenviaReason.TOUCH)
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(holdLatchRunnable)
                        if (holdSlideDragging) {
                            holdSlideDragging = false
                            holdSwipeLatched = false
                            val target = if (ws.shellRenderer.keypadSlideProgress >= 0.20f) 1f else 0f
                            animateKeypadTo(target)
                            return true
                        }
                        if (swipeDownClosing) {
                            swipeDownClosing = false
                            val target = if (ws.shellRenderer.keypadSlideProgress <= 0.78f) 0f else 1f
                            animateKeypadTo(target)
                            return true
                        }
                        holdSwipeLatched = false
                    }
                }
                return gestureDetector.onTouchEvent(event)
            }
        }
        surfaceView = sv
        val vineFrameView = FixedVineCanopyView(this)
        fixedVineCanopyView = vineFrameView

        val headerHost = FrameLayout(this)
        homeHeaderContainer = headerHost
        val stripHost = FrameLayout(this)
        customStripContainer = stripHost
        renderedTileStripRevision = SenviaDocsAndRegistry.tileRegistryRevision

        fun rebuildTopHeaderAndTiles() {
            headerHost.removeAllViews()
            stripHost.removeAllViews()
            headerHost.addView(
                SenviaDocsAndRegistry.buildHomeTopActionHeader(this) {
                    rebuildTopHeaderAndTiles()
                }
            )
            if (SenviaDocsAndRegistry.listCustomTiles(this).isNotEmpty()) {
                stripHost.addView(
                    SenviaDocsAndRegistry.buildStaticCustomStrip(
                        activity = this,
                        deckWidthOverridePx = rootCanopyStack?.activeCognitiveCoreWidthPx() ?: 0,
                    ) {
                        rebuildTopHeaderAndTiles()
                    }
                )
            }
        }
        rebuildTopHeaderAndTiles()

        val mediaBanner = com.senvia.workspace.audio.SenviaTopPageDspMediaBannerView(this@SenviaHomeActivity).apply {
            isHomeSurfaceBanner = true
            onOpenHomeObjectsManager = {
                SenviaHomeObjectTileHandler.showHomeObjectsDialog(this@SenviaHomeActivity) {
                    applyHomeObjectPlacement()
                    onResumeRefreshTiles()
                }
            }
        }
        val guardBanner = GuardInlineBannerView(this@SenviaHomeActivity, screenTag = "HOME")
        val cogBar = CognitiveCoreHomeBarView(this@SenviaHomeActivity)
        homeMediaBanner = mediaBanner
        homeGuardBanner = guardBanner
        homeCognitiveBar = cogBar

        val topHud = LinearLayout(this).apply {
            tag = "v116_home_hud"
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.END
            addView(headerHost)
            addView(mediaBanner)
            addView(guardBanner)
            addView(cogBar)
        }
        topHudContainer = topHud
        applyHomeObjectPlacement()

        // GPU-composited sliding keypad overlay anchor (translationY ONLY; never triggers sibling requestLayout)
        val kpOverlay = FrameLayout(this).apply {
            isClickable = false
            isFocusable = false
            minimumHeight = (320 * resources.displayMetrics.density).toInt()
        }
        keypadOverlayProxy = kpOverlay

        val homeStack = SenviaRootCanopyStack(this)
        rootCanopyStack = homeStack
        homeStack.bindLayers(
            vineView = vineFrameView,
            headerBar = topHud,
            tileContainer = stripHost,
            keypadOverlay = kpOverlay,
            canopySurface = sv,
            onViewportLocked = { safeTopPx, safeBottomPx ->
                ws.shellRenderer.lockSafeViewportBounds(safeTopPx, safeBottomPx)
                invalidateSurface(SenviaReason.SURFACE_SIZE or SenviaReason.FORCE_REDRAW)
            },
        )
        homeStack.setOnDeckOrientationChangedListener {
            ws.shellRenderer.invalidateAll(ws.shellConfig.current)
            SenviaDialerAndRolesConciergeOverlay.homeGestureCoachLauncher = { act ->
            if (act is SenviaHomeActivity) {
                act.openLiveHomeDialerGestureCoach(SenviaWorkspaceRoot.get(act))
                true
            } else {
                false
            }
        }
        if (intent?.getBooleanExtra("senvia.home.show_gesture_coach", false) == true) {
            intent?.removeExtra("senvia.home.show_gesture_coach")
            openLiveHomeDialerGestureCoach(SenviaWorkspaceRoot.get(this))
        }
        onResumeRefreshTiles()
            invalidateSurface(SenviaReason.SURFACE_SIZE or SenviaReason.FORCE_REDRAW)
        }
        homeStack.setKeypadRevealFraction(kpOverlay, ws.shellRenderer.keypadSlideProgress)
        val shv = SimpleShellHomeView(this)
        shv.onSwitchToCanopy = {
            syncShellHomeModeUi()
        }
        shv.onOpenAllApps = {
            SenviaNavigation.switchToTab(this, SenviaAppsActivity::class.java)
        }
        shv.onOpenSettings = {
            SenviaNavigation.switchToTab(this, SenviaConfigActivity::class.java)
        }
        shv.onOpenDialer = {
            SenviaNavigation.switchToTab(this, SenviaKeypadActivity::class.java)
        }
        shv.onOpenSentia = {
            SenviaNavigation.switchToTab(this, SenviaWebUiActivity::class.java)
        }
        shv.onOpenSenviaModule = { actionId ->
            when (actionId) {
                "open_sanctuary" -> com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.open(this, com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_SANCTUARY)
                "open_sims" -> com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.open(this, com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_FLIGHT)
                "open_cad" -> com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.open(this, null)
                "open_webui" -> dispatchAction(SenviaActionId.OPEN_WEBUI, ws)
                "open_workspace" -> dispatchAction(SenviaActionId.OPEN_WORKSPACE, ws)
                "open_terminal" -> dispatchAction(SenviaActionId.OPEN_TERMINAL, ws)
                "open_audio" -> dispatchAction(SenviaActionId.OPEN_AUDIO, ws)
                "open_grove" -> dispatchAction(SenviaActionId.OPEN_GROVE, ws)
                "open_firewall" -> dispatchAction(SenviaActionId.OPEN_FIREWALL, ws)
                "open_keypad" -> dispatchAction(SenviaActionId.OPEN_KEYPAD, ws)
                "open_config" -> dispatchAction(SenviaActionId.OPEN_CONFIG, ws)
                else -> dispatchAction(SenviaActionId.OPEN_APPS, ws)
            }
        }
        simpleHomeView = shv
        homeStack.overlayHostContainer().addView(
            shv,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        syncShellHomeModeUi()
        setContentView(homeStack)

        safeOrientationListener = object : OrientationEventListener(this, SensorManager.SENSOR_DELAY_UI) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN || !resumed) return
                if (com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.isOverlayOpen(this@SenviaHomeActivity)) return
                val mode = SenviaPreferences.shellOrientationMode(this@SenviaHomeActivity)
                if (mode != SenviaPreferences.ORIENT_AUTO) return
                val sysAutoRotateOn = runCatching {
                    Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 1
                }.getOrDefault(true)
                if (!sysAutoRotateOn) {
                    if (rootCanopyStack?.setVirtualDeckRotation(0f) == true) {
                        SenviaLockScreenGuard.onHomeOrientationTransition(this@SenviaHomeActivity)
                    }
                    return
                }
                // Pre-arm keep-awake grace as soon as the user tilts > 18 deg so rotating back from
                // Landscape -> Portrait never blanks into Display.STATE_OFF + Moto lift-to-wake Keyguard!
                if (orientation in 18..342) {
                    SenviaLockScreenGuard.onHomeOrientationTransition(this@SenviaHomeActivity)
                }
                val stack = rootCanopyStack
                if (stack != null && stack.isPhysicalWindowLandscape()) {
                    if (stack.virtualDeckRotationDeg != 0f) {
                        stack.setVirtualDeckRotation(0f)
                    }
                    return
                }
                val curDeg = stack?.virtualDeckRotationDeg ?: 0f
                val nextDeg = when {
                    orientation >= 332 || orientation <= 28 -> 0f
                    orientation in 62..118 -> -90f
                    orientation in 242..298 -> 90f
                    else -> curDeg
                }
                if (nextDeg != curDeg) {
                    SenviaLockScreenGuard.onHomeOrientationTransition(this@SenviaHomeActivity)
                    stack?.setVirtualDeckRotation(nextDeg)
                }
            }
        }

        val bootPrefs = getSharedPreferences("senvia_boot_perm_once", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R &&
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED &&
            !bootPrefs.getBoolean("legacy_storage_prompted", false)
        ) {
            bootPrefs.edit().putBoolean("legacy_storage_prompted", true).apply()
            requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                7101,
            )
        }
        SenviaQuickNavAndAdbStream.handleIncomingIntent(this, intent)
        if (!intent.hasExtra(SenviaQuickNavAndAdbStream.EXTRA_NAV) &&
            !intent.hasExtra(SenviaQuickNavAndAdbStream.EXTRA_CMD)
        ) {
            mainHandler.post { com.senvia.workspace.audio.PotosBiometricVisorOverlay.maybeRunColdBootCeremony(this) }
        }
    }

    private fun copyCalculatorResultToClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val res = SenviaScientificCalculator.displayResult
        cm.setPrimaryClip(ClipData.newPlainText("Senvia Calculator", res))
        Toast.makeText(this, "Copied $res to clipboard", Toast.LENGTH_SHORT).show()
    }

    private fun openLiveHomeDialerGestureCoach(ws: SenviaWorkspaceRoot) {
        if (ws.shellRenderer.keypadSlideProgress > 0.02f) {
            keypadTarget = 0f
            keypadAnimating = true
            mainHandler.removeCallbacks(keypadAnimRunnable)
            mainHandler.post(keypadAnimRunnable)
        }
        SenviaDialerAndRolesConciergeOverlay.openHomeGestureCoach(
            activity = this,
            cubeBoundsProvider = { outRect ->
                val sv = surfaceView
                val content = findViewById<ViewGroup>(android.R.id.content)
                if (sv != null && sv.width > 0 && sv.height > 0) {
                    val ok = ws.shellRenderer.getOrientationCubeScreenBounds(
                        sv.width,
                        sv.height,
                        ws.shellConfig.current,
                        outRect,
                    )
                    if (ok && content != null) {
                        val svLoc = IntArray(2)
                        val cLoc = IntArray(2)
                        sv.getLocationInWindow(svLoc)
                        content.getLocationInWindow(cLoc)
                        outRect.offset((svLoc[0] - cLoc[0]).toFloat(), (svLoc[1] - cLoc[1]).toFloat())
                    }
                    ok
                } else {
                    false
                }
            },
            onRevealDialerNow = {
                animateKeypadTo(1f)
            },
            onOpenRolesAndSetup = {
                SenviaDialerAndRolesConciergeOverlay.open(this) {
                    ws.shellRenderer.keypadDefaultPhoneActive =
                        SenviaPreferredAppsAndPermissionsManager.isDefaultPhoneApp(this)
                    invalidateSurface(SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                }
            },
            onTareCompassZero = {
                ws.telemetry.tareCurrentPoseAsZeroLevel()
                invalidateSurface(SenviaReason.COMPASS or SenviaReason.FORCE_REDRAW)
                Toast.makeText(this, "Compass Cube tared to 0° Pitch / 0° Roll", Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun animateKeypadTo(target: Float) {
        val clamped = target.coerceIn(0f, 1f)
        if (clamped >= 0.95f) {
            val ws = SenviaWorkspaceRoot.get(this)
            ws.shellRenderer.keypadDefaultPhoneActive =
                SenviaPreferredAppsAndPermissionsManager.isDefaultPhoneApp(this)
            if (!SenviaPreferredAppsAndPermissionsManager.hasSeenDialerIntro(this)) {
                SenviaDialerAndRolesConciergeOverlay.maybeShowFirstTimeDialerIntro(this) {
                    ws.shellRenderer.keypadDefaultPhoneActive =
                        SenviaPreferredAppsAndPermissionsManager.isDefaultPhoneApp(this)
                    invalidateSurface(SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                }
            }
        }
        keypadTarget = clamped
        keypadAnimating = true
        mainHandler.removeCallbacks(keypadAnimRunnable)
        mainHandler.post(keypadAnimRunnable)
    }

    private fun playDtmf(ch: Char) {
        val tone = when (ch) {
            '0' -> ToneGenerator.TONE_DTMF_0
            '1' -> ToneGenerator.TONE_DTMF_1
            '2' -> ToneGenerator.TONE_DTMF_2
            '3' -> ToneGenerator.TONE_DTMF_3
            '4' -> ToneGenerator.TONE_DTMF_4
            '5' -> ToneGenerator.TONE_DTMF_5
            '6' -> ToneGenerator.TONE_DTMF_6
            '7' -> ToneGenerator.TONE_DTMF_7
            '8' -> ToneGenerator.TONE_DTMF_8
            '9' -> ToneGenerator.TONE_DTMF_9
            '*' -> ToneGenerator.TONE_DTMF_S
            '#' -> ToneGenerator.TONE_DTMF_P
            else -> -1
        }
        if (tone >= 0) {
            runCatching {
                val tg = toneGen ?: ToneGenerator(AudioManager.STREAM_DTMF, 65).also { toneGen = it }
                tg.startTone(tone, 65)
            }
            SenviaInCallService.sendCallDtmf(ch)
        }
    }

    private fun isSentenceStart(cur: String): Boolean {
        val t = cur.trimEnd()
        return t.isEmpty() || t.endsWith(".") || t.endsWith("!") || t.endsWith("?")
    }

    private fun resetComposingBuffers(ws: SenviaWorkspaceRoot) {
        mainHandler.removeCallbacks(commitMultiTapRunnable)
        mainHandler.removeCallbacks(natureTickRunnable)
        pendingMultiKey = '\u0000'
        pendingMultiIdx = 0
        t9DigitBuffer = ""
        t9CandidateIdx = 0
        ws.shellRenderer.keypadPreviewHint = ""
    }

    private fun commitPendingMultiTap(ws: SenviaWorkspaceRoot) {
        mainHandler.removeCallbacks(commitMultiTapRunnable)
        if (pendingMultiKey != '\u0000') {
            val ch = KeypadAlphabetEngine.cycleCharForKey(
                pendingMultiKey,
                pendingMultiIdx,
                ws.shellRenderer.keypadCase,
                isSentenceStart(ws.shellRenderer.keypadDigits),
            )
            if (ws.shellRenderer.keypadDigits.length < 160) {
                ws.shellRenderer.keypadDigits += ch
            }
            pendingMultiKey = '\u0000'
            pendingMultiIdx = 0
            ws.shellRenderer.keypadPreviewHint = ""
        }
    }

    private fun commitPendingT9(ws: SenviaWorkspaceRoot) {
        if (t9DigitBuffer.isNotEmpty()) {
            val preds = KeypadAlphabetEngine.predictT9(
                t9DigitBuffer,
                ws.shellRenderer.keypadCase,
                isSentenceStart(ws.shellRenderer.keypadDigits),
            )
            val chosen = preds.getOrElse(t9CandidateIdx % preds.size.coerceAtLeast(1)) { t9DigitBuffer }
            if (ws.shellRenderer.keypadDigits.length < 160) {
                ws.shellRenderer.keypadDigits += chosen
            }
            KeypadAlphabetEngine.recordWordSelection(chosen)
            t9DigitBuffer = ""
            t9CandidateIdx = 0
            ws.shellRenderer.keypadPreviewHint = ""
        }
    }

    private fun handleKeypadToken(token: String, ws: SenviaWorkspaceRoot) {
        if (token == "CALC_MOD") {
            commitPendingMultiTap(ws)
            commitPendingT9(ws)
            ws.shellRenderer.keypadCalcActive = !ws.shellRenderer.keypadCalcActive
            invalidateSurface(SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
            return
        }
        if (token == "CALC_COPY") {
            copyCalculatorResultToClipboard()
            return
        }
        if (token.startsWith("CALC_")) {
            SenviaScientificCalculator.handleToken(token)
            invalidateSurface(SenviaReason.TOUCH)
            return
        }

        when (token) {
            "INTRO" -> {
                commitPendingMultiTap(ws)
                commitPendingT9(ws)
                openLiveHomeDialerGestureCoach(ws)
                return
            }
            "MODE" -> {
                commitPendingMultiTap(ws)
                commitPendingT9(ws)
                ws.shellRenderer.keypadMode = when (ws.shellRenderer.keypadMode) {
                    KeypadAlphabetEngine.InputMode.DIAL_123 -> KeypadAlphabetEngine.InputMode.ABC_MULTITAP
                    KeypadAlphabetEngine.InputMode.ABC_MULTITAP -> KeypadAlphabetEngine.InputMode.T9_PREDICT
                    KeypadAlphabetEngine.InputMode.T9_PREDICT -> KeypadAlphabetEngine.InputMode.DIAL_123
                }
                invalidateSurface(SenviaReason.TOUCH)
            }
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "#" -> {
                val ch = token[0]
                playDtmf(ch)
                when (ws.shellRenderer.keypadMode) {
                    KeypadAlphabetEngine.InputMode.DIAL_123 -> {
                        if (ws.shellRenderer.keypadDigits.length < 32) {
                            ws.shellRenderer.keypadDigits += ch
                        }
                    }
                    KeypadAlphabetEngine.InputMode.ABC_MULTITAP -> {
                        when (ch) {
                            '*' -> {
                                commitPendingMultiTap(ws)
                                ws.shellRenderer.keypadCase = when (ws.shellRenderer.keypadCase) {
                                    KeypadAlphabetEngine.CaseState.SENTENCE -> KeypadAlphabetEngine.CaseState.LOWER
                                    KeypadAlphabetEngine.CaseState.LOWER -> KeypadAlphabetEngine.CaseState.UPPER
                                    KeypadAlphabetEngine.CaseState.UPPER -> KeypadAlphabetEngine.CaseState.SENTENCE
                                }
                            }
                            '#' -> commitPendingMultiTap(ws)
                            else -> {
                                val now = SystemClock.uptimeMillis()
                                if (pendingMultiKey == ch && (now - pendingMultiMs) <= 760L) {
                                    pendingMultiIdx++
                                } else {
                                    commitPendingMultiTap(ws)
                                    pendingMultiKey = ch
                                    pendingMultiIdx = 0
                                }
                                pendingMultiMs = now
                                val preview = KeypadAlphabetEngine.cycleCharForKey(
                                    pendingMultiKey,
                                    pendingMultiIdx,
                                    ws.shellRenderer.keypadCase,
                                    isSentenceStart(ws.shellRenderer.keypadDigits),
                                )
                                ws.shellRenderer.keypadPreviewHint = "[$preview]"
                                mainHandler.postDelayed(commitMultiTapRunnable, 760L)
                            }
                        }
                    }
                    KeypadAlphabetEngine.InputMode.T9_PREDICT -> {
                        when (ch) {
                            '*' -> {
                                ws.shellRenderer.keypadCase = when (ws.shellRenderer.keypadCase) {
                                    KeypadAlphabetEngine.CaseState.SENTENCE -> KeypadAlphabetEngine.CaseState.LOWER
                                    KeypadAlphabetEngine.CaseState.LOWER -> KeypadAlphabetEngine.CaseState.UPPER
                                    KeypadAlphabetEngine.CaseState.UPPER -> KeypadAlphabetEngine.CaseState.SENTENCE
                                }
                                updateT9Preview(ws)
                            }
                            '#' -> {
                                if (t9DigitBuffer.isNotEmpty()) {
                                    t9CandidateIdx++
                                    updateT9Preview(ws)
                                }
                            }
                            '0' -> {
                                commitPendingT9(ws)
                                if (ws.shellRenderer.keypadDigits.length < 160) {
                                    ws.shellRenderer.keypadDigits += " "
                                }
                            }
                            '1' -> {
                                commitPendingT9(ws)
                                if (ws.shellRenderer.keypadDigits.length < 160) {
                                    ws.shellRenderer.keypadDigits += "."
                                }
                            }
                            else -> {
                                if (t9DigitBuffer.length < 24) {
                                    t9DigitBuffer += ch
                                    t9CandidateIdx = 0
                                    updateT9Preview(ws)
                                }
                            }
                        }
                    }
                }
                invalidateSurface(SenviaReason.TOUCH)
            }
            "DEL" -> {
                if (pendingMultiKey != '\u0000') {
                    resetComposingBuffers(ws)
                } else if (t9DigitBuffer.isNotEmpty()) {
                    t9DigitBuffer = t9DigitBuffer.dropLast(1)
                    updateT9Preview(ws)
                } else if (ws.shellRenderer.keypadDigits.isNotEmpty()) {
                    ws.shellRenderer.keypadDigits = ws.shellRenderer.keypadDigits.dropLast(1)
                }
                invalidateSurface(SenviaReason.TOUCH)
            }
            "CLR" -> {
                val activeCall = SenviaInCallService.activeCall
                if (activeCall != null && SenviaInCallService.callStateOf(activeCall) != Call.STATE_DISCONNECTED) {
                    SenviaInCallService.hangUpCall(this)
                    Toast.makeText(this, "Ended call", Toast.LENGTH_SHORT).show()
                } else {
                    resetComposingBuffers(ws)
                    ws.shellRenderer.keypadDigits = ""
                }
                invalidateSurface(SenviaReason.TOUCH)
            }
            "CLOSE" -> {
                commitPendingMultiTap(ws)
                commitPendingT9(ws)
                animateKeypadTo(0f)
            }
            "DIAL" -> {
                commitPendingMultiTap(ws)
                commitPendingT9(ws)
                val activeCall = SenviaInCallService.activeCall
                if (activeCall != null && SenviaInCallService.callStateOf(activeCall) == Call.STATE_RINGING) {
                    SenviaInCallService.answerRingingCall(this)
                    invalidateSurface(SenviaReason.TOUCH)
                    return
                }
                val raw = ws.shellRenderer.keypadDigits.trim()
                // Safety guard: if user typed text letters in ABC/T9 mode, route to SMS Composer instead of dialing!
                if (ws.shellRenderer.keypadMode != KeypadAlphabetEngine.InputMode.DIAL_123 && raw.any { it.isLetter() }) {
                    SenviaNavigation.switchToTab(this, SenviaKeypadActivity::class.java) { intent ->
                        intent.putExtra(SenviaKeypadActivity.EXTRA_START_SMS_MODE, true)
                        intent.putExtra(SenviaKeypadActivity.EXTRA_INITIAL_SMS_BODY, raw)
                    }
                    return
                }
                val dialTarget = raw.filter { it.isDigit() || it in setOf('+', '*', '#') }
                if (dialTarget.isEmpty()) {
                    SenviaNavigation.switchToTab(this, SenviaKeypadActivity::class.java)
                    return
                }
                placeFunctionalCall(dialTarget)
            }
            "SMS" -> {
                commitPendingMultiTap(ws)
                commitPendingT9(ws)
                val buf = ws.shellRenderer.keypadDigits.trim()
                val isPhoneOnly = buf.isNotEmpty() && buf.all { it.isDigit() || it in setOf('+', '-', ' ') }
                SenviaNavigation.switchToTab(this, SenviaKeypadActivity::class.java) { intent ->
                    intent.putExtra(SenviaKeypadActivity.EXTRA_START_SMS_MODE, true)
                    if (isPhoneOnly) {
                        intent.putExtra(SenviaKeypadActivity.EXTRA_INITIAL_PHONE, buf)
                    } else if (buf.isNotEmpty()) {
                        intent.putExtra(SenviaKeypadActivity.EXTRA_INITIAL_SMS_BODY, buf)
                    }
                }
            }
        }
    }

    private fun updateT9Preview(ws: SenviaWorkspaceRoot) {
        if (t9DigitBuffer.isEmpty()) {
            ws.shellRenderer.keypadPreviewHint = ""
            return
        }
        val preds = KeypadAlphabetEngine.predictT9(
            t9DigitBuffer,
            ws.shellRenderer.keypadCase,
            isSentenceStart(ws.shellRenderer.keypadDigits),
        )
        val word = preds.getOrElse(t9CandidateIdx % preds.size.coerceAtLeast(1)) { t9DigitBuffer }
        ws.shellRenderer.keypadPreviewHint = "[$word]"
    }

    private fun placeFunctionalCall(number: String) {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            pendingCallTarget = number
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQ_CALL_PHONE)
            return
        }
        val uri = Uri.fromParts("tel", number, null)
        val placedViaTelecom = runCatching {
            val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            if (tm != null) {
                tm.placeCall(uri, Bundle())
                true
            } else false
        }.getOrDefault(false)

        if (!placedViaTelecom) {
            runCatching {
                startActivity(Intent(Intent.ACTION_CALL, uri))
            }.onFailure {
                runCatching {
                    startActivity(Intent(Intent.ACTION_DIAL, uri))
                }.onFailure {
                    Toast.makeText(this, "Telephony unavailable on this device", Toast.LENGTH_SHORT).show()
                }
            }
        }
        SenviaActivityLog.emit(SenviaActivityLog.Tag.MSG, "Dialing cellular call -> $number")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CALL_PHONE && pendingCallTarget.isNotEmpty()) {
            val num = pendingCallTarget
            pendingCallTarget = ""
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                placeFunctionalCall(num)
            } else {
                runCatching {
                    startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", num, null)))
                }
            }
        }
    }

    fun collapseHomeOverlaysToCleanCanopy() {
        GlyphstreamLatentObservatoryOverlay.closeIfOpen(this)
        GlyphstreamTraceConsoleOverlay.closeIfOpen(this)
        SenviaDocsAndRegistry.closeCustomTileOverlayIfOpen(this)
        com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(this)
        SenviaObdDashboardOverlay.closeOverlayIfOpen(this)
        SenviaDialerAndRolesConciergeOverlay.closeIfOpen(this)
        val ws = SenviaWorkspaceRoot.get(this)
        if (ws.shellRenderer.keypadSlideProgress > 0.05f || ws.shellRenderer.keypadCalcActive) {
            ws.shellRenderer.keypadCalcActive = false
            commitPendingMultiTap(ws)
            commitPendingT9(ws)
            animateKeypadTo(0f)
        }
        applyShellOrientation()
        SenviaUiChrome.applyImmersiveSystemBars(this)
        onResumeRefreshTiles()
        syncShellHomeModeUi()
        invalidateSurface(SenviaReason.CONFIG or SenviaReason.FORCE_REDRAW)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            val isHomeButton = (intent.action == Intent.ACTION_MAIN) ||
                (intent.categories?.contains(Intent.CATEGORY_HOME) == true) ||
                intent.getBooleanExtra(com.senvia.workspace.ui.SenviaNavigation.EXTRA_RETURN_HOME_CLEAN, false)
            if (isHomeButton) {
                collapseHomeOverlaysToCleanCanopy()
            }
            SenviaQuickNavAndAdbStream.handleIncomingIntent(this, intent)
        }
    }

    private fun consumeCustomBackPress(): Boolean {
        if (GlyphstreamLatentObservatoryOverlay.closeIfOpen(this)) {
            applyShellOrientation()
            return true
        }
        if (GlyphstreamTraceConsoleOverlay.closeIfOpen(this)) {
            applyShellOrientation()
            return true
        }
        if (SenviaDocsAndRegistry.closeCustomTileOverlayIfOpen(this)) {
            applyShellOrientation()
            return true
        }
        if (com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(this)) {
            applyShellOrientation()
            return true
        }
        if (SenviaObdDashboardOverlay.closeOverlayIfOpen(this)) {
            applyShellOrientation()
            return true
        }
        val ws = SenviaWorkspaceRoot.get(this)
        if (ws.shellRenderer.keypadSlideProgress > 0.1f) {
            if (ws.shellRenderer.keypadCalcActive) {
                ws.shellRenderer.keypadCalcActive = false
                invalidateSurface(SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                return true
            }
            commitPendingMultiTap(ws)
            commitPendingT9(ws)
            animateKeypadTo(0f)
            return true
        }
        return false
    }

    private fun registerModernBackCallbackIfSupported() {
        if (Build.VERSION.SDK_INT >= 33 && backInvokedCallback == null) {
            val cb = OnBackInvokedCallback {
                // Home Shell Launcher never finishes itself on Back even after FLAG_ACTIVITY_REORDER_TO_FRONT!
                consumeCustomBackPress()
            }
            backInvokedCallback = cb
            this.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
        }
    }

    private fun unregisterModernBackCallbackIfSupported() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = backInvokedCallback as? OnBackInvokedCallback ?: return
            runCatching { this.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb) }
            backInvokedCallback = null
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (consumeCustomBackPress()) return
        // Keep SenviaHomeActivity alive as foreground shell rather than popping to system lock screen
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            SenviaLockScreenGuard.onHomeWindowFocusChanged(this, true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        SenviaUiChrome.applyImmersiveSystemBars(this)
        SenviaLockScreenGuard.onHomeOrientationTransition(this)
        val ws = SenviaWorkspaceRoot.get(this)
        ws.shellRenderer.lockSafeViewportBounds(0, 0)
        rootCanopyStack?.refreshBoundsForCurrentSize()
        ws.telemetry.setVirtualDeckRotationDeg(rootCanopyStack?.effectiveDeckRotationDeg() ?: 0f)
        onResumeRefreshTiles()
        fixedVineCanopyView?.invalidate()
        ws.shellRenderer.invalidateAll(ws.shellConfig.current)
        invalidateSurface(SenviaReason.SURFACE_SIZE or SenviaReason.FORCE_REDRAW)
    }

    private fun applyShellOrientation() {
        if (com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.isOverlayOpen(this)) return
        val mode = SenviaPreferences.shellOrientationMode(this)
        if (mode != SenviaPreferences.ORIENT_AUTO) {
            rootCanopyStack?.setVirtualDeckRotation(0f)
        }
        // ORIENT_AUTO keeps Android WindowManager/SystemUI locked in SCREEN_ORIENTATION_PORTRAIT
        // and rotates deckHost in-process on the GPU — making SystemUI rotation lock bugs impossible!
        val targetOrient = when (mode) {
            SenviaPreferences.ORIENT_AUTO -> ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
            SenviaPreferences.ORIENT_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            SenviaPreferences.ORIENT_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            SenviaPreferences.ORIENT_SYSTEM_AUTO -> ActivityInfo.SCREEN_ORIENTATION_USER
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (requestedOrientation != targetOrient) {
            requestedOrientation = targetOrient
        }
    }

    override fun onResume() {
        super.onResume()
        SenviaDocsAndRegistry.setWebcamPollingPaused(false)
        applyShellOrientation()
        SenviaLockScreenGuard.applyToHomeActivity(this)
        resumed = true
        val ws = SenviaWorkspaceRoot.get(this)
        ws.telemetry.setVirtualDeckRotationDeg(rootCanopyStack?.effectiveDeckRotationDeg() ?: 0f)
        bgInitWorker.execute {
            runCatching { ws.ensureUserSpaceInitialized() }
        }
        val curTileRev = SenviaDocsAndRegistry.tileRegistryRevision
        homeHeaderContainer?.let { hdr ->
            hdr.removeAllViews()
            hdr.addView(SenviaDocsAndRegistry.buildHomeTopActionHeader(this) { onResumeRefreshTiles() })
        }
        if (renderedTileStripRevision != curTileRev) {
            renderedTileStripRevision = curTileRev
            onResumeRefreshTiles()
        }
        fixedVineCanopyView?.invalidate()
        val gState = ws.grove.status().state
        ws.telemetry.setGroveStatusCode(
            when (gState) {
                GroveState.READY -> 1000
                GroveState.SAFE_MODE, GroveState.MIGRATING, GroveState.INITIALIZING -> 500
                GroveState.QUARANTINED -> 0
            }
        )
        runCatching {
            if (safeOrientationListener?.canDetectOrientation() == true) {
                safeOrientationListener?.enable()
            }
        }
        SenviaInCallService.addListener(callStateListener)
        SenviaPreferences.addListener(prefListener)
        SenviaObdEngine.addListener(obdWakeListener)
        ws.telemetry.addWakeListener(wakeListener)
        ws.telemetry.start()
        if (ws.telemetry.ai == SenviaTelemetry.AI_READY) {
            SentiaMindSharedBus.setCoreSuspended(this, false)
        } else {
            SentiaMindSharedBus.setCoreSuspended(this, true)
        }
        applyHomeObjectPlacement()
        syncShellHomeModeUi()
        invalidateSurface(SenviaReason.VISIBILITY or SenviaReason.FORCE_REDRAW)
    }

    private fun syncShellHomeModeUi() {
        val simple = SenviaPreferences.isSimpleHomeMode(this)
        val shv = simpleHomeView
        if (simple) {
            surfaceView?.visibility = View.GONE
            fixedVineCanopyView?.visibility = View.GONE
            topHudContainer?.visibility = View.GONE
            customStripContainer?.visibility = View.GONE
            if (shv != null) {
                shv.visibility = View.VISIBLE
                shv.bringToFront()
                shv.refreshHomeGrid()
            }
        } else {
            shv?.visibility = View.GONE
            surfaceView?.visibility = View.VISIBLE
            fixedVineCanopyView?.visibility = View.VISIBLE
            topHudContainer?.visibility = View.VISIBLE
            applyHomeObjectPlacement()
        }
    }

    private fun applyHomeObjectPlacement() {
        val hud = topHudContainer ?: return
        val hdr = homeHeaderContainer ?: return
        val media = homeMediaBanner ?: return
        val guard = homeGuardBanner ?: return
        val cog = homeCognitiveBar ?: return
        val strip = customStripContainer ?: return

        val st = com.senvia.workspace.audio.SenviaAudioPlayer.state
        val mediaPlaying = st.playing || com.senvia.workspace.audio.EngineEarActiveBus.playerInUse
        media.homeAlwaysShowWhilePlaying = SenviaHomeObjectTileHandler.isAlwaysShowMediaWhilePlaying(this)
        media.homeHandlerAllowsVisible = SenviaHomeObjectTileHandler.isObjectVisible(this, SenviaHomeObjectTileHandler.OBJ_MEDIA)
        if (mediaPlaying && media.homeAlwaysShowWhilePlaying &&
            com.senvia.workspace.audio.EngineEarActiveBus.playerBannerDismissed
        ) {
            com.senvia.workspace.audio.EngineEarActiveBus.clearBannerDismissedForActivePlayback()
        }

        SenviaHomeObjectTileHandler.applyToHomeHud(
            ctx = this,
            topHud = hud,
            headerView = hdr,
            mediaView = media,
            guardView = guard,
            cognitiveView = cog,
            tileStripHost = strip,
            mediaIsPlaying = mediaPlaying,
        )
        media.syncNow()
        cog.rebuild()
        rootCanopyStack?.refreshBoundsForCurrentSize()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.actionMasked == MotionEvent.ACTION_DOWN) {
            SentiaMindSharedBus.notifyUserTouch("HOME")
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun onResumeRefreshTiles() {
        homeHeaderContainer?.let { hdr ->
            hdr.removeAllViews()
            hdr.addView(SenviaDocsAndRegistry.buildHomeTopActionHeader(this) { onResumeRefreshTiles() })
        }
        customStripContainer?.let { host ->
            host.removeAllViews()
            if (SenviaDocsAndRegistry.listCustomTiles(this).isNotEmpty()) {
                host.addView(
                    SenviaDocsAndRegistry.buildStaticCustomStrip(
                        activity = this,
                        deckWidthOverridePx = rootCanopyStack?.activeCognitiveCoreWidthPx() ?: 0,
                    ) { onResumeRefreshTiles() }
                )
            }
        }
        applyHomeObjectPlacement()
    }

    override fun onPause() {
        resumed = false
        mainHandler.removeCallbacks(holdLatchRunnable)
        mainHandler.removeCallbacks(keypadAnimRunnable)
        mainHandler.removeCallbacks(commitMultiTapRunnable)
        runCatching { safeOrientationListener?.disable() }
        val ws = SenviaWorkspaceRoot.get(this)
        SenviaInCallService.removeListener(callStateListener)
        SenviaPreferences.removeListener(prefListener)
        SenviaObdEngine.removeListener(obdWakeListener)
        ws.telemetry.removeWakeListener(wakeListener)
        ws.telemetry.stop()
        SentiaMindSharedBus.detachMotionTelemetry()
        mainHandler.removeCallbacks(natureTickRunnable)
        mainHandler.removeCallbacks(postVSyncRunnable)
        if (choreographerArmed) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            choreographerArmed = false
        }
        super.onPause()
    }

    override fun onStop() {
        SenviaDocsAndRegistry.setWebcamPollingPaused(true)
        super.onStop()
    }

    override fun onDestroy() {
        unregisterModernBackCallbackIfSupported()
        runCatching { toneGen?.release() }
        toneGen = null
        super.onDestroy()
    }

    private val postVSyncRunnable: Runnable = Runnable {
        if (!resumed || !surfaceReady || choreographerArmed) return@Runnable
        choreographerArmed = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun scheduleDelayedVSync(delayMs: Long) {
        mainHandler.removeCallbacks(postVSyncRunnable)
        mainHandler.postDelayed(postVSyncRunnable, delayMs)
    }

    private fun invalidateSurface(reasons: Int) {
        pendingReasons.getAndUpdate { it or reasons }
        if (resumed && surfaceReady && !choreographerArmed) {
            mainHandler.removeCallbacks(postVSyncRunnable)
            postVSyncRunnable.run()
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun drawFrame(snap: SenviaConfig.Snapshot, ws: SenviaWorkspaceRoot) {
        surfaceView?.invalidate()
    }

    private fun showTriadicComponentDialog(
        insight: SenviaTelemetry.TriadicComponentInsight,
        ws: SenviaWorkspaceRoot,
    ) {
        val msg = buildString {
            appendLine("Component:  ${insight.name} [${insight.code}]")
            appendLine("State:      ${insight.stateName}")
            appendLine("Glyph LED:  ${insight.colorLabel}")
            appendLine()
            append(insight.summary)
        }
        SenviaSafeUi.showDialogSafely(this) { dlg ->
            dlg.setTitle("Triadic Insight // ${insight.code}")
                .setMessage(msg)
                .setNeutralButton("Tare 0° Cube") { _, _ ->
                    ws.telemetry.tareCurrentPoseAsZeroLevel()
                    invalidateSurface(SenviaReason.COMPASS or SenviaReason.FORCE_REDRAW)
                    Toast.makeText(this, "Zeroed 3D Cube to 0° Pitch / 0° Roll", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Close", null)
            if (insight.targetAction != SenviaActionId.NONE && insight.targetAction != SenviaActionId.SHOW_TELEMETRY) {
                dlg.setPositiveButton("Open ${insight.code}") { _, _ ->
                    dispatchAction(insight.targetAction, ws)
                }
            }
        }
    }

    private fun showOrientationCubeCalibrationDialog(ws: SenviaWorkspaceRoot) {
        val t = ws.telemetry
        val hdgInt = t.azimuthDeg.toInt() % 360
        val baroStr = if (t.pressureHpa > 300f) "${"%.1f".format(t.pressureHpa)} hPa" else "—"
        val magLine = if (t.hasPhysicalMagnetometer) {
            "Magnetometer: Hardware compass active (live North)"
        } else {
            "Magnetometer: Not installed on device PCB\n" +
                "Heading uses persisted [${t.headingSourceTag}] or passive GPS course when moving.\n" +
                "Drag the cube left/right or choose your current direction:"
        }
        val items = arrayOf(
            "Pointing North (000° N)",
            "Pointing East (090° E)",
            "Pointing South (180° S)",
            "Pointing West (270° W)",
            "Nudge Heading -15°",
            "Nudge Heading +15°",
            "Tare Current Pose as 0° Level",
            "Reset Pitch/Roll Tare to Raw 0°",
            "Sync Canopy Wallpaper",
        )
        val title = "Orientation Cube • HDG ${"%03d".format(hdgInt)}° [${t.headingSourceTag}] • P${"%+.1f".format(t.pitchDeg)}° R${"%+.1f".format(t.rollDeg)}°"
        SenviaSafeUi.showDialogSafely(this) { dlg ->
            dlg.setTitle(title)
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> t.setManualHeadingDeg(0f, persist = true, sourceTag = "REF")
                        1 -> t.setManualHeadingDeg(90f, persist = true, sourceTag = "REF")
                        2 -> t.setManualHeadingDeg(180f, persist = true, sourceTag = "REF")
                        3 -> t.setManualHeadingDeg(270f, persist = true, sourceTag = "REF")
                        4 -> t.nudgeHeadingDeg(-15f)
                        5 -> t.nudgeHeadingDeg(15f)
                        6 -> {
                            t.tareCurrentPoseAsZeroLevel()
                            Toast.makeText(this, "Zeroed 3D Cube to 0° Level", Toast.LENGTH_SHORT).show()
                        }
                        7 -> {
                            SenviaPreferences.setImuPitchTareDeg(this, 0f)
                            SenviaPreferences.setImuRollTareDeg(this, 0f)
                            t.forceBumpAll()
                            Toast.makeText(this, "Reset IMU Pitch/Roll Tare to raw 0°", Toast.LENGTH_SHORT).show()
                        }
                        8 -> dispatchAction(SenviaActionId.SYNC_WALLPAPER, ws)
                    }
                    invalidateSurface(SenviaReason.COMPASS or SenviaReason.FORCE_REDRAW)
                }
                .setNegativeButton("Close", null)
                .setNeutralButton("Sensor Info") { _, _ ->
                    SenviaSafeUi.showDialogSafely(this) { info ->
                        info.setTitle("Orientation Sensor Status")
                            .setMessage("$magLine\n\nBarometer: $baroStr\nGyroscope: ${if (t.hasPhysicalGyroscope) "Present" else "Not installed"}")
                            .setPositiveButton("OK", null)
                    }
                }
        }
    }

    private fun dispatchAction(action: SenviaActionId, ws: SenviaWorkspaceRoot) {
        when (action) {
            SenviaActionId.NONE -> Unit
            SenviaActionId.TOGGLE_AI -> {
                val next = ws.telemetry.toggleAi()
                SenviaAiTileService.requestTileSync(this)
                surfaceView?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (next == SenviaTelemetry.AI_READY) {
                    Toast.makeText(this, "SentiaCore ON — Simulation & Glyphstream active", Toast.LENGTH_SHORT).show()
                } else {
                    mainHandler.removeCallbacks(natureTickRunnable)
                    Toast.makeText(this, "SentiaCore OFF (Inner Peace) — AI & sims paused; calm homepage stats active", Toast.LENGTH_SHORT).show()
                }
                invalidateSurface(SenviaReason.AI or SenviaReason.TRIADIC or SenviaReason.FORCE_REDRAW)
            }
            SenviaActionId.OPEN_APPS ->
                SenviaNavigation.switchToTab(this, SenviaAppsActivity::class.java)
            SenviaActionId.OPEN_WORKSPACE ->
                SenviaNavigation.switchToTab(this, SenviaFilesActivity::class.java)
            SenviaActionId.OPEN_GROVE ->
                SenviaNavigation.switchToTab(this, SenviaGroveActivity::class.java)
            SenviaActionId.OPEN_TERMINAL ->
                SenviaNavigation.switchToTab(this, SenviaTerminalActivity::class.java)
            SenviaActionId.OPEN_WEBUI ->
                SenviaNavigation.switchToTab(this, SenviaWebUiActivity::class.java)
            SenviaActionId.OPEN_FIREWALL ->
                SenviaNavigation.switchToTab(this, SenviaFirewallActivity::class.java)
            SenviaActionId.OPEN_AUDIO ->
                SenviaNavigation.switchToTab(this, SenviaAudioActivity::class.java)
            SenviaActionId.OPEN_MEDIA_PLAYER -> {
                val intent = Intent(this, com.senvia.workspace.audio.SenviaAudioActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    putExtra("senvia.ear_focus", com.senvia.workspace.audio.EngineEarActiveBus.MOD_PLAYER)
                }
                startActivity(intent)
            }
            SenviaActionId.OPEN_CONFIG ->
                SenviaNavigation.switchToTab(this, SenviaConfigActivity::class.java)
            SenviaActionId.OPEN_KEYPAD ->
                SenviaNavigation.switchToTab(this, SenviaKeypadActivity::class.java)
            SenviaActionId.RELOAD_CONFIG -> {
                ws.shellConfig.requestReload()
                Toast.makeText(this, "Reloaded senvia_root.json", Toast.LENGTH_SHORT).show()
            }
            SenviaActionId.SHOW_TELEMETRY -> {
                showPerCoreTelemetryDialog(ws)
            }
            SenviaActionId.SYNC_WALLPAPER -> {
                SenviaWallpaperSync.ensureSyncedAsync(this, force = true) { ok ->
                    SenviaSafeUi.runOnUiIfAlive(this@SenviaHomeActivity, "SenviaHomeActivity#wallpaperSync") {
                        Toast.makeText(this, if (ok) "Wallpaper synced" else "Wallpaper sync skipped", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            else -> Unit
        }
    }

    private fun handleWaveformControlTap(ctrl: String, ws: SenviaWorkspaceRoot) {
        when (ctrl) {
            "CPU_MODE" -> {
                val nextMode = SenviaPreferences.toggleCpuGraphMode(this)
                ws.telemetry.syncCpuGraphPrefs()
                invalidateSurface(SenviaReason.SAMPLES or SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                val label = if (nextMode == SenviaPreferences.CPU_GRAPH_LANES) "Split Per-Core Lanes" else "Per-Core Overlay + Aggregate"
                Toast.makeText(this, "CPU Graph: $label", Toast.LENGTH_SHORT).show()
            }
            "THR_DEC", "THR_INC" -> {
                val curT = SenviaPreferences.llmThreads(this)
                val nextT = (curT + if (ctrl == "THR_INC") 1 else -1).coerceIn(1, 8)
                if (nextT != curT) {
                    val curTb = SenviaPreferences.llmBatchThreads(this)
                    SenviaLlmBridge.applyLiveThreadScaling(this, nextT, curTb) { note ->
                        SenviaSafeUi.runOnUiIfAlive(this@SenviaHomeActivity, "SenviaHomeActivity#llmThreads") {
                            ws.telemetry.syncCpuGraphPrefs()
                            invalidateSurface(SenviaReason.SAMPLES or SenviaReason.LLM)
                            if (note.isNotBlank()) {
                                Toast.makeText(this, note, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    ws.telemetry.syncCpuGraphPrefs()
                    invalidateSurface(SenviaReason.SAMPLES or SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
                }
            }
            "THR_BATCH_CYCLE" -> {
                val nextTb = SenviaPreferences.cycleLlmBatchThreads(this)
                val curT = SenviaPreferences.llmThreads(this)
                SenviaLlmBridge.applyLiveThreadScaling(this, curT, nextTb) { note ->
                    SenviaSafeUi.runOnUiIfAlive(this@SenviaHomeActivity, "SenviaHomeActivity#llmBatchThreads") {
                        ws.telemetry.syncCpuGraphPrefs()
                        invalidateSurface(SenviaReason.SAMPLES or SenviaReason.LLM)
                        if (note.isNotBlank()) {
                            Toast.makeText(this, note, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                ws.telemetry.syncCpuGraphPrefs()
                invalidateSurface(SenviaReason.SAMPLES or SenviaReason.TOUCH or SenviaReason.FORCE_REDRAW)
            }
        }
    }

    private fun showPerCoreTelemetryDialog(ws: SenviaWorkspaceRoot) {
        SenviaSafeUi.showDialogSafely(this) { b ->
            b.setTitle("Per-Core CPU & LLM Thread Telemetry")
                .setMessage(ws.telemetry.formatPerCoreTelemetryReport())
                .setNeutralButton("Toggle Lanes/Overlay") { _, _ ->
                    SenviaPreferences.toggleCpuGraphMode(this)
                    ws.telemetry.syncCpuGraphPrefs()
                    invalidateSurface(SenviaReason.SAMPLES or SenviaReason.FORCE_REDRAW)
                }
                .setPositiveButton("Open WEB") { _, _ ->
                    SenviaNavigation.switchToTab(this, SenviaWebUiActivity::class.java)
                }
                .setNegativeButton("Close", null)
        }
    }

    companion object {
        private const val TAG = "SenviaHome"
        private const val HOLD_LATCH_MS = 380L
        private const val REQ_CALL_PHONE = 7109
    }

    // === BEGIN SENVIA_PATCH_176_HOME_ACTIVITY_MIND_HOOK ===
    /**
     * Call inside SenviaHomeActivity once your pinned COGNITIVE_CORE card ViewGroup is bound:
     *   mountSentiaMindOnCognitiveCoreCard(cognitiveCoreCardViewGroup) { openMidiStudio() }
     */
    fun mountSentiaMindOnCognitiveCoreCard(
        cognitiveCoreCard: ViewGroup,
        enableSystemAudio: Boolean = true,
        onOpenStudio: (() -> Unit)? = null
    ): View {
        return SentiaMindSharedBus.mountIntoHomeContainer(
            cardContainer = cognitiveCoreCard,
            heightDp = 116,
            refreshMs = 200L,
            enableSystemAudio = enableSystemAudio,
            onLongPressLaunchStudio = onOpenStudio
        )
    }

    /** Forwards live WEBCAM_TILE MIE optical-flow & spoof verdicts into Sentia's home canvas. */
    fun forwardWebcamMieToSentiaMind(
        flowMagQ16: Int,
        mieVerdict: String,
        ambientLuxNorm: Float = -1f
    ) {
        SentiaMindSharedBus.pushHomeMieVerdict(
            flowMagQ16 = flowMagQ16,
            mieVerdict = mieVerdict,
            ambientLuxNorm = ambientLuxNorm
        )
    }

    /**
     * Mounts the Operator State Tile below or alongside Sentia's World Mind tile in COGNITIVE_CORE.
     * Long-pressing automatically dispatches the inferred need (e.g. RECORDER when hands are busy).
     */
    fun mountSentiaUserStateOnCognitiveCoreCard(
        cognitiveCoreCard: ViewGroup,
        onPromoteSuggestedTool: ((String) -> Unit)? = null
    ): View {
        return SentiaMindSharedBus.mountUserStateIntoHomeContainer(
            cardContainer = cognitiveCoreCard,
            heightDp = 116,
            refreshMs = 250L
        ) { suggestedModule, _ ->
            onPromoteSuggestedTool?.invoke(suggestedModule)
        }
    }
    // === END SENVIA_PATCH_176_HOME_ACTIVITY_MIND_HOOK ===

}
