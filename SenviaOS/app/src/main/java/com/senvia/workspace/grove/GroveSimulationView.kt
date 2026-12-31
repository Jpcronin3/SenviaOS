package com.senvia.workspace.grove

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.sims.PredictiveCalculationScheduler
import com.senvia.workspace.sims.SenviaSimulatorConfig
import com.senvia.workspace.sims.SimConfigListener
import com.senvia.workspace.sims.SimLodPreset
import com.senvia.workspace.sims.SimPredictorMode
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class GroveSimBrushMode(val label: String) {
    ORBIT("Traverse / Look"),
    HEAT("+Heat"),
    WIND("+Wind"),
    DROPLET("+Droplet"),
}

/**
 * Dual-trace sparkline telemetry chart plotting rolling Avg T (warm orange),
 * Avg |U| (cyan), Avg RH, and live Energy Ledger status badge.
 */
class ThermoFluidSparklineView(
    context: Context,
    private val sim: SanctuaryGroveSimulation,
    private val tf: Typeface,
) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF071519.toInt()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = SenviaUiChrome.BORDER_TEAL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x33407A82
    }
    private val tempLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        color = 0xFFFF9E5E.toInt()
    }
    private val speedLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        color = 0xFF33D6FF.toInt()
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = 10.2f * resources.displayMetrics.scaledDensity
        color = SenviaUiChrome.TEXT_ICE
    }

    private val tempBuf = FloatArray(AirThermoSolver.SPARKLINE_CAPACITY)
    private val speedBuf = FloatArray(AirThermoSolver.SPARKLINE_CAPACITY)
    private val tempPath = Path()
    private val speedPath = Path()
    private val boxRect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return

        val d = resources.displayMetrics.density
        labelPaint.typeface = SenviaPreferences.activeTypeface(context)
        labelPaint.textSize = 10.2f * resources.displayMetrics.scaledDensity * SenviaPreferences.fontScale(context)
        boxRect.set(1f, 1f, w - 1f, h - 1f)
        canvas.drawRoundRect(boxRect, 12f * d, 12f * d, bgPaint)
        canvas.drawRoundRect(boxRect, 12f * d, 12f * d, borderPaint)

        val padL = 12f * d
        val padR = 12f * d
        val padT = 24f * d
        val padB = 9f * d
        val plotW = (w - padL - padR).coerceAtLeast(10f)
        val plotH = (h - padT - padB).coerceAtLeast(10f)

        for (g in 1..3) {
            val gy = padT + plotH * (g / 4.0f)
            canvas.drawLine(padL, gy, padL + plotW, gy, gridPaint)
        }

        val count = sim.solver.copySparklineHistory(tempBuf, speedBuf)
        if (count >= 2) {
            var tMin = tempBuf[0]
            var tMax = tempBuf[0]
            var vMax = 0.02f
            for (i in 0 until count) {
                if (tempBuf[i] < tMin) tMin = tempBuf[i]
                if (tempBuf[i] > tMax) tMax = tempBuf[i]
                if (speedBuf[i] > vMax) vMax = speedBuf[i]
            }
            val tSpan = max(0.35f, tMax - tMin)

            tempPath.reset()
            speedPath.reset()
            for (i in 0 until count) {
                val px = padL + (i.toFloat() / (count - 1).toFloat()) * plotW
                val tNorm = ((tempBuf[i] - tMin) / tSpan).coerceIn(0f, 1f)
                val vNorm = (speedBuf[i] / vMax).coerceIn(0f, 1f)
                val ty = padT + plotH * (1.0f - tNorm)
                val vy = padT + plotH * (1.0f - vNorm)
                if (i == 0) {
                    tempPath.moveTo(px, ty)
                    speedPath.moveTo(px, vy)
                } else {
                    tempPath.lineTo(px, ty)
                    speedPath.lineTo(px, vy)
                }
            }
            canvas.drawPath(tempPath, tempLinePaint)
            canvas.drawPath(speedPath, speedLinePaint)
        }

        val s = sim.solver
        val led = sim.fieldRegistry.energyLedger
        labelPaint.color = 0xFFFF9E5E.toInt()
        val tStr = String.format(
            Locale.US,
            "AvgT %.2f°C (RH %.0f%%)",
            s.avgTemperature,
            s.avgRelativeHumidity * 100f,
        )
        canvas.drawText(tStr, padL, 16f * d, labelPaint)

        labelPaint.color = if (led.integrityFlagged) 0xFFFF5252.toInt() else 0xFF33D6FF.toInt()
        val vStr = String.format(
            Locale.US,
            "|U|=%.2fm/s • Div=%.4f • E_err=%+.1fJ (%.2f%% %s)",
            s.avgSpeed,
            s.postProjectionRmsDiv,
            led.energyErrorJ,
            led.relativeErrorRatio * 100f,
            if (led.integrityFlagged) "FLAG" else "OK",
        )
        val tw = labelPaint.measureText(tStr)
        canvas.drawText(vStr, padL + tw + 10f * d, 16f * d, labelPaint)
    }
}

/**
 * Traversable Multi-Camera Sanctuary Grove Viewport:
 * - THIRD_PERSON: Perspective follow-camera behind the Steward with tactile Walk/Steer Thumbstick + Tap-to-Walk
 * - TOP_DOWN_ORTHO: True orthographic ecological & microclimate plan map with 6-field heatmaps + Tap-to-Walk
 * - FREE_ORBIT: Classic 3D perspective domain orbit
 *
 * Renders undulating topography, Reflecting Pond Thermal Reservoir, Sanctuary Candle Lantern (65W flickering plume),
 * Autumn Harvest Gourd & Maple Litter, LOD 1..4 Endpoint-Addressed Adaptive Fractal Trees, Subsurface Tap-Root &
 * Hydrotropic Lateral Root X-Ray, 3D Streamlines, Resonance Web, and 5 Keystone Entities.
 */
class GroveViewportCanvasView(
    context: Context,
    private val sim: SanctuaryGroveSimulation,
    private val tf: Typeface,
) : View(context) {
    var cameraMode: GroveCameraMode = GroveCameraMode.THIRD_PERSON
    var fieldOverlayMode: GroveFieldOverlayMode = GroveFieldOverlayMode.NONE
    var brushMode: GroveSimBrushMode = GroveSimBrushMode.ORBIT
    var anatomyDisplayMode: AnimalAnatomyDisplayMode = AnimalAnatomyDisplayMode.COAT_FUR_FEATHERS
    var showActiveSprites: Boolean = true
    var showTapRootsXRay: Boolean = false
    var showAnimalSkeletonXRay: Boolean = false
    var showStreamlines: Boolean = false
    var showPlumeParticles: Boolean = true
    var showCanopyTrees: Boolean = true
    var showResonanceWeb: Boolean = false
    var showZonesAndEntities: Boolean = true
    var openGlOverlayOnlyMode: Boolean = false
    var cleanViewMode: Boolean = false
    var showAnimalNames: Boolean = false
    var onCleanViewToggled: (() -> Unit)? = null
    var onOpenMathExplorerRequested: (() -> Unit)? = null
    val activeOrbitYawRad: Float
        get() = orbitYawRad
    val activeOrbitPitchRad: Float
        get() = orbitPitchRad
    var activeFrameCpuMsHint: Float = 8.5f
    var activeRenderScale: Float = 1.0f
        private set
    private var scaledSceneBitmap: Bitmap? = null
    private var scaledSceneCanvas: Canvas? = null
    private val scaledSrcRect = Rect()
    private val scaledDstRect = RectF()
    private val upscaleBlitPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    private var orbitYawRad: Float = 0.68f
    private var orbitPitchRad: Float = 0.48f
    var cameraZoom: Float = 1.0f
        private set
    private var targetCameraZoom: Float = 1.0f
    private var orthoPanWorldX: Float = 0f
    private var orthoPanWorldZ: Float = 0f
    private var pinchActive: Boolean = false
    private var activeZoneId: String = ""
    private var activeZoneName: String = ""
    private var zoneBannerRemainingSec: Float = 0f
    private var vignetteShader: RadialGradient? = null
    private var vignetteCachedW: Float = 0f
    private var vignetteCachedH: Float = 0f
    private var vignetteCachedDay: Boolean = true
    private val projCorner10 = FloatArray(4)
    private val projCorner11 = FloatArray(4)
    private val projCorner01 = FloatArray(4)
    private val unprojWorldXZ = FloatArray(2)
    private val zoomInBtnRect = RectF()
    private val zoomResetBtnRect = RectF()
    private val zoomOutBtnRect = RectF()
    private val lookDownBtnRect = RectF()
    private val camFramingBtnRect = RectF()
    private val mathExplorerBtnRect = RectF()
    private val cleanViewBtnRect = RectF()
    private val viewportMultiTap = com.senvia.workspace.ui.SenviaMultiTapTracker()
    private val teaActionBtnRect = RectF()
    private val stewardshipActionBtnRect = RectF()
    private val stewardshipJournalBtnRect = RectF()
    private var activeStewardshipPrompt: SanctuaryStewardshipQuestEngine.StewardshipPrompt? = null
    private val sailBoatBtnRect = RectF()
    private val depthSortPoolPrimary = Array(384) { DepthSortableSlot() }
    private val depthSortPoolOverflow = Array(256) { DepthSortableSlot() }
    private val depthSortPool = Array(640) { idx ->
        if (idx < 384) depthSortPoolPrimary[idx] else depthSortPoolOverflow[idx - 384]
    }

    private val pinchZoomDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinchActive = true
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                setCameraZoomLevel(cameraZoom * detector.scaleFactor)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinchActive = false
            }
        },
    )

    fun setCameraZoomLevel(targetZoom: Float) {
        cameraZoom = targetZoom.coerceIn(0.55f, 24.0f)
        targetCameraZoom = cameraZoom
        sim.resolutionHierarchy.activeCameraZoom = cameraZoom
        if (cameraZoom <= 1.04f) {
            orthoPanWorldX = 0f
            orthoPanWorldZ = 0f
        }
        invalidate()
    }

    fun animateCameraZoomTo(targetZoom: Float) {
        targetCameraZoom = targetZoom.coerceIn(0.55f, 24.0f)
        invalidate()
    }

    fun focusOrthoOnWorldXZ(wx: Float, wz: Float, targetZoom: Float) {
        cameraMode = GroveCameraMode.TOP_DOWN_ORTHO
        val clampedZ = targetZoom.coerceIn(0.8f, 24.0f)
        val anchorX = if (clampedZ > 1.15f) sim.steward.x else sim.solver.worldExtentX() * 0.5f
        val anchorZ = if (clampedZ > 1.15f) sim.steward.z else sim.solver.worldExtentZ() * 0.5f
        orthoPanWorldX = (wx - anchorX).coerceIn(-sim.solver.worldExtentX(), sim.solver.worldExtentX())
        orthoPanWorldZ = (wz - anchorZ).coerceIn(-sim.solver.worldExtentZ(), sim.solver.worldExtentZ())
        cameraZoom = clampedZ
        targetCameraZoom = clampedZ
        sim.resolutionHierarchy.activeCameraZoom = clampedZ
        invalidate()
    }

    val activeOrthoPanX: Float get() = orthoPanWorldX
    val activeOrthoPanZ: Float get() = orthoPanWorldZ

    fun isUserDraggingLookGesture(): Boolean =
        lookPointerId != -1 && lookDragged && brushMode == GroveSimBrushMode.ORBIT

    fun stepSmoothCameraState(dtSec: Float) {
        val zoomDiff = targetCameraZoom - cameraZoom
        if (abs(zoomDiff) > 0.0015f) {
            val alpha = (1.0f - exp(-11.5f * dtSec)).coerceIn(0.06f, 1.0f)
            cameraZoom = (cameraZoom + zoomDiff * alpha).coerceIn(0.55f, 24.0f)
            sim.resolutionHierarchy.activeCameraZoom = cameraZoom
        } else if (cameraZoom != targetCameraZoom) {
            cameraZoom = targetCameraZoom
            sim.resolutionHierarchy.activeCameraZoom = cameraZoom
        }
        if (cameraZoom <= 1.04f && (abs(orthoPanWorldX) > 0.005f || abs(orthoPanWorldZ) > 0.005f)) {
            val panDecay = exp(-10.0f * dtSec)
            orthoPanWorldX *= panDecay
            orthoPanWorldZ *= panDecay
            if (abs(orthoPanWorldX) < 0.005f) orthoPanWorldX = 0f
            if (abs(orthoPanWorldZ) < 0.005f) orthoPanWorldZ = 0f
        }

        val stX = sim.steward.x
        val stZ = sim.steward.z
        var matchedZone: GroveZoneState? = null
        for (i in sim.zones.indices) {
            val z = sim.zones[i]
            if (stX in z.minX..z.maxX && stZ in z.minZ..z.maxZ) {
                matchedZone = z
                break
            }
        }
        if (matchedZone != null && matchedZone.zoneId != activeZoneId) {
            activeZoneId = matchedZone.zoneId
            activeZoneName = matchedZone.zoneName
            zoneBannerRemainingSec = 3.8f
        } else if (zoneBannerRemainingSec > 0f) {
            zoneBannerRemainingSec = max(0f, zoneBannerRemainingSec - dtSec)
        }
    }

    fun toggleLookDownGroundInspection() {
        if (cameraMode == GroveCameraMode.THIRD_PERSON) {
            sim.thirdPersonRig.toggleLookDownInspection()
        } else if (cameraMode == GroveCameraMode.FREE_ORBIT) {
            orbitPitchRad = if (orbitPitchRad < 0.95f) 1.35f else 0.48f
        } else {
            // In Top-Down Ortho, smoothly glide between 1x full map and 3.5x close-up centered on Steward!
            if (targetCameraZoom < 2.0f) {
                orthoPanWorldX = sim.steward.x - sim.solver.worldExtentX() * 0.5f
                orthoPanWorldZ = sim.steward.z - sim.solver.worldExtentZ() * 0.5f
                animateCameraZoomTo(3.5f)
            } else {
                animateCameraZoomTo(1.0f)
            }
        }
        invalidate()
    }

    // Multi-touch state: thumbstick pad (bottom-left) vs look/tap/brush gesture
    private var stickPointerId: Int = -1
    private var stickCenterX: Float = 0f
    private var stickCenterY: Float = 0f
    private var stickKnobX: Float = 0f
    private var stickKnobY: Float = 0f
    private var stickMaxR: Float = 44f
    private var stickAnchorCamAz: Float = Float.NaN
    private var lastStickUpdateMs: Long = 0L

    private var lookPointerId: Int = -1
    private var downLookX: Float = 0f
    private var downLookY: Float = 0f
    private var lastLookX: Float = 0f
    private var lastLookY: Float = 0f
    private var lookDragged: Boolean = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.FILL }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = 10.0f * resources.displayMetrics.scaledDensity
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = 9.0f * resources.displayMetrics.scaledDensity
    }

    private val projOut = FloatArray(4)
    private val projOut2 = FloatArray(4)
    private val perimXZ = FloatArray(2)
    private val dockPath = Path()
    private var projW = 1f
    private var projH = 1f
    private var projExtX = 1f
    private var projExtY = 1f
    private var projExtZ = 1f
    private val activeProjector: (Float, Float, Float, FloatArray) -> Unit = { wx, wy, wz, outArr ->
        projectWorld(wx, wy, wz, projW, projH, projExtX, projExtY, projExtZ, outArr)
    }
    private val filamentPath = Path()
    private val wispSpineX = FloatArray(9)
    private val wispSpineY = FloatArray(9)
    private val wispSpineZ = FloatArray(9)
    private val wispScrX = FloatArray(9)
    private val wispScrY = FloatArray(9)
    private val wispScrVis = BooleanArray(9)

    init {
        com.senvia.workspace.sky.SenviaSkyCatalog.preload(context)
        com.senvia.workspace.sky.SenviaSkyDebug.init(context)
        cleanViewMode = true
    }
    private val projOut3 = FloatArray(4)
    var isFullScreenActive: Boolean = false
    var onToggleFullScreenRequested: (() -> Unit)? = null
    var onCleanViewChanged: ((Boolean) -> Unit)? = null
    private val fullScreenBtnRect = RectF()
    private val webSample = FloatArray(2)
    private val frameRect = RectF()
    private val tileRect = RectF()
    private val streamPath = Path()
    private var cachedStreamlines: List<StreamlinePath> = emptyList()
    private var lastStreamlineStep: Long = -1L

    /**
     * Unified camera projection supporting THIRD_PERSON follow perspective, TOP_DOWN_ORTHO plan projection,
     * and FREE_ORBIT 3D domain inspection.
     */
    private fun projectWorld(
        wx: Float,
        wy: Float,
        wz: Float,
        wScreen: Float,
        hScreen: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        out: FloatArray,
    ) {
        val zFactor = cameraZoom.coerceIn(0.55f, 24.0f)
        val dens = (resources.displayMetrics.density * activeRenderScale).coerceAtLeast(0.35f)
        when (cameraMode) {
            GroveCameraMode.TOP_DOWN_ORTHO -> {
                val padTop = 42f * dens
                val padBot = 16f * dens
                val availW = (wScreen - 32f * dens).coerceAtLeast(20f)
                val availH = (hScreen - padTop - padBot).coerceAtLeast(20f)
                val baseScale = min(availW / extX, availH / extZ)
                val scale = baseScale * zFactor
                val anchorX = if (zFactor > 1.15f) sim.steward.x else extX * 0.5f
                val anchorZ = if (zFactor > 1.15f) sim.steward.z else extZ * 0.5f
                val focusX = (anchorX + orthoPanWorldX).coerceIn(0.5f, extX - 0.5f)
                val focusZ = (anchorZ + orthoPanWorldZ).coerceIn(0.5f, extZ - 0.5f)
                val cxScreen = wScreen * 0.5f
                val cyScreen = padTop + availH * 0.5f
                out[0] = cxScreen + (wx - focusX) * scale
                out[1] = cyScreen + (wz - focusZ) * scale
                out[2] = (scale / (ThirdPersonCameraRig.PX_PER_METER_AT_UNIT_SCALE * dens)).coerceIn(0.04f, 24.0f)
                out[3] = if (out[0] in -180f..(wScreen + 180f) && out[1] in -180f..(hScreen + 180f)) 1f else -1f
            }
            GroveCameraMode.THIRD_PERSON -> {
                sim.thirdPersonRig.projectPoint(wx, wy, wz, wScreen, hScreen, zFactor, out, dens)
            }
            GroveCameraMode.FREE_ORBIT -> {
                val maxSpan = max(extX, max(extY, extZ))
                val scalePx = ((min(wScreen, hScreen) * 0.78f) / maxSpan) * zFactor
                val cxScreen = wScreen * 0.50f
                val cyScreen = hScreen * 0.56f

                val nx = wx - extX * 0.5f
                val ny = wy - extY * 0.30f
                val nz = wz - extZ * 0.5f

                val cosY = cos(orbitYawRad)
                val sinY = sin(orbitYawRad)
                val rx = -nx * cosY + nz * sinY
                val rz = nx * sinY + nz * cosY

                val cosP = cos(orbitPitchRad)
                val sinP = sin(orbitPitchRad)
                val ry = ny * cosP - rz * sinP
                val depth = ny * sinP + rz * cosP

                val camDist = max(extX, extZ) * 2.15f
                val metricDepth = camDist + depth + extZ * 0.25f
                val persp = camDist / metricDepth.coerceAtLeast(0.6f)
                val truePxPerMeter = scalePx * persp
                out[0] = cxScreen + rx * truePxPerMeter
                out[1] = cyScreen - ry * truePxPerMeter
                out[2] = (truePxPerMeter / (ThirdPersonCameraRig.PX_PER_METER_AT_UNIT_SCALE * dens)).coerceIn(0.04f, 24.0f)
                out[3] = if (metricDepth > 0.35f) metricDepth else -1f
            }
        }
    }

    private fun cameraDepthWorld(wx: Float, wy: Float, wz: Float, extX: Float, extY: Float, extZ: Float): Float {
        return when (cameraMode) {
            GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.cameraDepthOf(wx, wy, wz)
            GroveCameraMode.FREE_ORBIT -> {
                val nx = wx - extX * 0.5f
                val ny = wy - extY * 0.36f
                val nz = wz - extZ * 0.5f
                val rz = nx * sin(orbitYawRad) + nz * cos(orbitYawRad)
                ny * sin(orbitPitchRad) + rz * cos(orbitPitchRad) + max(extX, extZ) * 2.25f
            }
            GroveCameraMode.TOP_DOWN_ORTHO -> -wy
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return false
        val d = resources.displayMetrics.density

        stickMaxR = 58f * d
        stickCenterX = 76f * d
        stickCenterY = h - 76f * d

        pinchZoomDetector.onTouchEvent(event)
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val px = event.getX(idx)
                val py = event.getY(idx)
                if (cleanViewBtnRect.contains(px, py)) {
                    cleanViewMode = !cleanViewMode
                    onCleanViewToggled?.invoke()
                    invalidate()
                    return true
                }
                if (GroveWorldInspectorAndMicroEcology.activeInspection != null) {
                    val rec = GroveWorldInspectorAndMicroEcology.activeInspection!!
                    if (GroveWorldInspectorAndMicroEcology.cardCloseBtnRect.contains(px, py)) {
                        GroveWorldInspectorAndMicroEcology.activeInspection = null
                        invalidate()
                        return true
                    }
                    if (GroveWorldInspectorAndMicroEcology.cardCloserBtnRect.contains(px, py)) {
                        focusOrthoOnWorldXZ(rec.worldX, rec.worldZ, rec.lookCloserZoom)
                        onCleanViewToggled?.invoke()
                        return true
                    }
                    if (GroveWorldInspectorAndMicroEcology.cardWalkBtnRect.contains(px, py)) {
                        sim.commandStewardWalkTo(rec.worldX, rec.worldZ)
                        Toast.makeText(context, "Walking to ${rec.title}…", Toast.LENGTH_SHORT).show()
                        invalidate()
                        return true
                    }
                }
                if (fullScreenBtnRect.contains(px, py) && onToggleFullScreenRequested != null) {
                    onToggleFullScreenRequested?.invoke()
                    invalidate()
                    return true
                }
                if (zoomInBtnRect.contains(px, py)) {
                    animateCameraZoomTo(targetCameraZoom * 1.45f)
                    return true
                }
                if (zoomOutBtnRect.contains(px, py)) {
                    animateCameraZoomTo(targetCameraZoom / 1.45f)
                    return true
                }
                if (zoomResetBtnRect.contains(px, py)) {
                    animateCameraZoomTo(1.0f)
                    return true
                }
                if (lookDownBtnRect.contains(px, py)) {
                    toggleLookDownGroundInspection()
                    return true
                }
                if (mathExplorerBtnRect.contains(px, py)) {
                    onOpenMathExplorerRequested?.invoke()
                    return true
                }
                if (teaActionBtnRect.contains(px, py) && (sim.kyotoTeahouse.isStewardNear(sim.steward, 5.0f) || sim.steward.isSittingForTea)) {
                    val teaMsg = sim.kyotoTeahouse.toggleStewardTeaSession(sim)
                    Toast.makeText(context, teaMsg, Toast.LENGTH_SHORT).show()
                    invalidate()
                    return true
                }
                if (stewardshipActionBtnRect.contains(px, py) && !stewardshipActionBtnRect.isEmpty) {
                    val pr = activeStewardshipPrompt
                    if (pr != null) {
                        val res = SanctuaryStewardshipQuestEngine.executeAction(
                            context,
                            sim,
                            SenviaNoaaBiomeAndWorldManager.sectorX,
                            SenviaNoaaBiomeAndWorldManager.sectorZ,
                            pr,
                        )
                        val act = context as? Activity
                        if (act != null) {
                            SanctuaryStewardshipQuestEngine.showActionResultDialog(act, res)
                        } else {
                            Toast.makeText(context, res.shortToast, Toast.LENGTH_LONG).show()
                        }
                        invalidate()
                        return true
                    }
                }
                if (stewardshipJournalBtnRect.contains(px, py) && !stewardshipJournalBtnRect.isEmpty) {
                    val act = context as? Activity
                    if (act != null) {
                        SanctuaryStewardshipQuestEngine.showStewardFieldJournalDialog(
                            act,
                            SenviaNoaaBiomeAndWorldManager.sectorX,
                            SenviaNoaaBiomeAndWorldManager.sectorZ,
                        )
                    }
                    invalidate()
                    return true
                }
                if (sailBoatBtnRect.contains(px, py) && !sailBoatBtnRect.isEmpty) {
                    launchSalishBoatAndDiveOverlay()
                    return true
                }
                if (camFramingBtnRect.contains(px, py) && cameraMode == GroveCameraMode.THIRD_PERSON) {
                    if (abs(sim.thirdPersonRig.yawOffsetRad) > 0.18f) {
                        sim.thirdPersonRig.snapBehindSteward(sim.steward, sim.fieldRegistry, sim.volumetricCycle, cameraZoom)
                    } else {
                        sim.cycleThirdPersonFraming()
                    }
                    invalidate()
                    return true
                }
                val distStick = sqrt((px - stickCenterX) * (px - stickCenterX) + (py - stickCenterY) * (py - stickCenterY))

                if (cameraMode != GroveCameraMode.FREE_ORBIT && stickPointerId == -1 && distStick <= stickMaxR * 1.45f) {
                    stickPointerId = pid
                    updateStickFromTouch(px, py)
                } else if (lookPointerId == -1) {
                    lookPointerId = pid
                    downLookX = px
                    downLookY = py
                    lastLookX = px
                    lastLookY = py
                    lookDragged = false
                    if (brushMode == GroveSimBrushMode.ORBIT) {
                        val tap = viewportMultiTap.registerTapDown(px, py, h, event, idx)
                        if (tap.isTripleTap) {
                            cleanViewMode = !cleanViewMode
                            onCleanViewToggled?.invoke()
                        } else if (tap.isDoubleTap && cameraMode == GroveCameraMode.THIRD_PERSON) {
                            sim.thirdPersonRig.pitchRad = 0.24f
                        }
                    } else {
                        applyWorldBrushAtScreen(px, py, 0f, 0f, isDown = true)
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                for (p in 0 until event.pointerCount) {
                    val curId = event.getPointerId(p)
                    val px = event.getX(p)
                    val py = event.getY(p)
                    if (curId == stickPointerId) {
                        updateStickFromTouch(px, py)
                    } else if (curId == lookPointerId) {
                        val dx = px - lastLookX
                        val dy = py - lastLookY
                        if (abs(px - downLookX) + abs(py - downLookY) > 10f * d) {
                            lookDragged = true
                        }
                        lastLookX = px
                        lastLookY = py
                        if (pinchActive && stickPointerId == -1) {
                            // Two-finger pinch zoom active: suppress single-finger camera swing jitter
                        } else if (brushMode == GroveSimBrushMode.ORBIT) {
                            val panSens = (1.0f / sqrt(cameraZoom.coerceAtLeast(1f)))
                            when (cameraMode) {
                                GroveCameraMode.FREE_ORBIT -> {
                                    orbitYawRad += dx * 0.0075f * panSens
                                    // Allow full overhead look-down up to 1.52 rad (~87 deg) as well as horizon view (0.05 rad)!
                                    orbitPitchRad = (orbitPitchRad + dy * 0.0068f).coerceIn(0.05f, 1.52f)
                                }
                                GroveCameraMode.THIRD_PERSON -> {
                                    sim.thirdPersonRig.applyLookDrag(dx, dy, cameraZoom)
                                }
                                GroveCameraMode.TOP_DOWN_ORTHO -> {
                                    if (lookDragged && cameraZoom > 1.05f) {
                                        // Smooth drag-pan across zoomed-in Top-Down Orthographic topographic map!
                                        val extX = sim.solver.worldExtentX()
                                        val extZ = sim.solver.worldExtentZ()
                                        val availW = (w - 32f * d).coerceAtLeast(20f)
                                        val availH = (h - 58f * d).coerceAtLeast(20f)
                                        val scale = min(availW / extX, availH / extZ) * cameraZoom
                                        orthoPanWorldX = (orthoPanWorldX - dx / scale).coerceIn(-extX, extX)
                                        orthoPanWorldZ = (orthoPanWorldZ - dy / scale).coerceIn(-extZ, extZ)
                                    } else if (lookDragged) {
                                        handleTapToWalkScreen(px, py, w, h, allowEntitySelect = false)
                                    }
                                }
                            }
                        } else {
                            applyWorldBrushAtScreen(px, py, dx, dy, isDown = false)
                        }
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (action == MotionEvent.ACTION_CANCEL) {
                    resetStick()
                    lookPointerId = -1
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    return true
                }
                if (pid == stickPointerId) {
                    resetStick()
                } else if (pid == lookPointerId) {
                    val px = event.getX(idx)
                    val py = event.getY(idx)
                    if (!lookDragged && brushMode == GroveSimBrushMode.ORBIT && cameraMode != GroveCameraMode.FREE_ORBIT) {
                        handleTapToWalkScreen(px, py, w, h)
                    }
                    lookPointerId = -1
                }
                if (stickPointerId == -1 && lookPointerId == -1) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateStickFromTouch(px: Float, py: Float) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val driftLimitX = max(stickMaxR, w / 3.0f)
        val driftLimitY = max(stickMaxR, h / 3.0f)
        val rawDx = (px - stickCenterX).coerceIn(-driftLimitX, driftLimitX)
        val rawDy = (py - stickCenterY).coerceIn(-driftLimitY, driftLimitY)
        val dist = sqrt(rawDx * rawDx + rawDy * rawDy)
        val visDist = min(dist, stickMaxR)
        val scaleVis = if (dist > 1e-4f) visDist / dist else 0f
        stickKnobX = stickCenterX + rawDx * scaleVis
        stickKnobY = stickCenterY + rawDy * scaleVis

        val normX = (rawDx / stickMaxR).coerceIn(-1f, 1f)
        val normY = (-rawDy / stickMaxR).coerceIn(-1f, 1f) // Up on pad = forward (+1)

        val deadzone = 0.09f
        val rawMag = sqrt(normX * normX + normY * normY).coerceIn(0f, 1f)
        if (rawMag <= deadzone) {
            sim.setThumbstickAxes(0f, 0f, 0f)
            return
        }
        val scaledMag = ((rawMag - deadzone) / (1.0f - deadzone)).coerceIn(0f, 1f)
        val curvedMag = scaledMag * (0.45f + 0.55f * scaledMag)
        val dirScale = curvedMag / rawMag
        val curvedX = (normX * dirScale).coerceIn(-1f, 1f)
        val curvedY = (normY * dirScale).coerceIn(-1f, 1f)

        val nowMs = System.currentTimeMillis()
        val dtStick = if (lastStickUpdateMs == 0L) 0.016f else ((nowMs - lastStickUpdateMs) / 1000f).coerceIn(0.008f, 0.060f)
        lastStickUpdateMs = nowMs

        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            // Direct world-space cardinal walking in Top-Down Ortho mode
            sim.steward.headingRad = atan2(-curvedY, curvedX)
            sim.setThumbstickAxes(forward = curvedMag, turn = 0f, strafe = 0f)
        } else {
            // Latch camera heading on stick engagement to break the camera-heading spin-out loop!
            val liveCamAz = atan2(sim.thirdPersonRig.fwdZ, sim.thirdPersonRig.fwdX)
            if (stickAnchorCamAz.isNaN()) {
                stickAnchorCamAz = liveCamAz
            } else if (curvedY > 0.65f && abs(curvedX) < 0.30f) {
                var azDelta = liveCamAz - stickAnchorCamAz
                while (azDelta > PI.toFloat()) azDelta -= (2f * PI.toFloat())
                while (azDelta < -PI.toFloat()) azDelta += (2f * PI.toFloat())
                stickAnchorCamAz += azDelta * (2.2f * dtStick).coerceIn(0.02f, 0.14f)
            }
            val stickRelAngle = atan2(curvedX, curvedY)
            val targetHeading = stickAnchorCamAz + stickRelAngle
            var diff = targetHeading - sim.steward.headingRad
            while (diff > PI.toFloat()) diff -= (2f * PI.toFloat())
            while (diff < -PI.toFloat()) diff += (2f * PI.toFloat())
            val maxTurnStep = (6.2f * dtStick).coerceIn(0.05f, 0.24f)
            sim.steward.headingRad += diff.coerceIn(-maxTurnStep, maxTurnStep)
            if (curvedY > 0.30f && abs(sim.thirdPersonRig.yawOffsetRad) > 0.02f) {
                sim.thirdPersonRig.yawOffsetRad *= 0.96f
            }
            // Modulate forward stride while pivoting sharply so direction changes feel grounded
            val strideMag = curvedMag * (0.36f + 0.64f * cos(diff).coerceAtLeast(0f))
            sim.setThumbstickAxes(forward = strideMag, turn = 0f, strafe = 0f)
        }
    }

    private fun resetStick() {
        stickPointerId = -1
        stickKnobX = stickCenterX
        stickKnobY = stickCenterY
        stickAnchorCamAz = Float.NaN
        lastStickUpdateMs = 0L
        sim.setThumbstickAxes(0f, 0f, 0f)
    }

    private fun handleTapToWalkScreen(
        sx: Float,
        sy: Float,
        wScreen: Float,
        hScreen: Float,
        allowEntitySelect: Boolean = true,
    ) {
        val extX = sim.solver.worldExtentX()
        val extZ = sim.solver.worldExtentZ()
        val d = resources.displayMetrics.density

        var tapWx = 0f
        var tapWz = 0f
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            val padTop = 42f * d
            val padBot = 16f * d
            val availW = (wScreen - 32f * d).coerceAtLeast(20f)
            val availH = (hScreen - padTop - padBot).coerceAtLeast(20f)
            val scale = min(availW / extX, availH / extZ) * cameraZoom
            val anchorX = if (cameraZoom > 1.15f) sim.steward.x else extX * 0.5f
            val anchorZ = if (cameraZoom > 1.15f) sim.steward.z else extZ * 0.5f
            val focusX = (anchorX + orthoPanWorldX).coerceIn(0.5f, extX - 0.5f)
            val focusZ = (anchorZ + orthoPanWorldZ).coerceIn(0.5f, extZ - 0.5f)
            tapWx = (focusX + (sx - wScreen * 0.5f) / scale).coerceIn(0.10f, extX - 0.10f)
            tapWz = (focusZ + (sy - (padTop + availH * 0.5f)) / scale).coerceIn(0.10f, extZ - 0.10f)
        } else if (cameraMode == GroveCameraMode.THIRD_PERSON) {
            sim.thirdPersonRig.unprojectScreenToTerrain(sx, sy, wScreen, hScreen, cameraZoom, sim.fieldRegistry, unprojWorldXZ)
            tapWx = unprojWorldXZ[0]
            tapWz = unprojWorldXZ[1]
        } else {
            return
        }
        if (allowEntitySelect) {
            if (GroveWorldInspectorAndMicroEcology.inspectModeEnabled || cameraZoom >= 3.5f) {
                val rec = GroveWorldInspectorAndMicroEcology.inspectNearestAtWorldXZ(sim, tapWx, tapWz, cameraZoom)
                if (rec != null && (GroveWorldInspectorAndMicroEcology.inspectModeEnabled || rec.id.startsWith("bug:"))) {
                    invalidate()
                    return
                }
            }
            val propMsg = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactWithPropNear(sim, tapWx, tapWz, maxRadiusM = 1.15f)
            if (propMsg != null) {
                Toast.makeText(context, propMsg, Toast.LENGTH_SHORT).show()
                return
            }
            val handledMsg = SanctuaryInteractiveWorldDirector.handleWorldTapInteraction(context, sim, tapWx, tapWz)
            val tappedWisp = sim.entities.any { hypot(it.x - tapWx, it.z - tapWz) <= 0.55f }
            if (handledMsg != null && (tappedWisp || handledMsg.startsWith("🍵"))) {
                return
            }
            val lib = sim.stoneGroveLibrary
            if (lib.presentInSector && abs(tapWx - lib.centerX) <= 3.35f && abs(tapWz - lib.centerZ) <= 2.65f) {
                sim.commandStewardWalkTo(lib.centerX, lib.centerZ + 2.95f)
                return
            }
        }
        sim.commandStewardWalkTo(tapWx, tapWz)
    }

    private fun applyWorldBrushAtScreen(sx: Float, sy: Float, dxPx: Float, dyPx: Float, isDown: Boolean) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val extX = sim.solver.worldExtentX()
        val extY = sim.solver.worldExtentY()
        val extZ = sim.solver.worldExtentZ()

        var localX = 0f
        var localZ = 0f
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            val d = resources.displayMetrics.density
            val availW = (w - 32f * d).coerceAtLeast(20f)
            val availH = (h - 58f * d).coerceAtLeast(20f)
            val scale = min(availW / extX, availH / extZ)
            val left = (w - extX * scale) * 0.5f
            val top = 42f * d + (availH - extZ * scale) * 0.5f
            localX = ((sx - left) / scale).coerceIn(0.5f, extX - 0.5f)
            localZ = ((sy - top) / scale).coerceIn(0.5f, extZ - 0.5f)
        } else if (cameraMode == GroveCameraMode.THIRD_PERSON) {
            sim.thirdPersonRig.unprojectScreenToTerrain(sx, sy, w, h, cameraZoom, sim.fieldRegistry, unprojWorldXZ)
            localX = unprojWorldXZ[0]
            localZ = unprojWorldXZ[1]
        } else {
            val uScreen = ((sx / w) - 0.5f) * 2.0f
            val vScreen = (0.55f - (sy / h)) * 2.0f
            val cosY = cos(-orbitYawRad)
            val sinY = sin(-orbitYawRad)
            localX = ((uScreen * cosY - vScreen * sinY) * extX * 0.45f + extX * 0.5f).coerceIn(0.5f, extX - 0.5f)
            localZ = ((uScreen * sinY + vScreen * cosY) * extZ * 0.45f + extZ * 0.5f).coerceIn(0.5f, extZ - 0.5f)
        }
        val surfY = sim.fieldRegistry.terrainHeightAt(localX, localZ)

        when (brushMode) {
            GroveSimBrushMode.HEAT -> {
                sim.moveStewardAndInteract(
                    worldX = localX,
                    worldY = surfY + 0.55f,
                    worldZ = localZ,
                    dt = 0.033f,
                    injectHeatDelta = if (isDown) 6.5f else 3.0f,
                )
            }
            GroveSimBrushMode.WIND -> {
                sim.moveStewardAndInteract(
                    worldX = localX,
                    worldY = surfY + 1.1f,
                    worldZ = localZ,
                    dt = 0.033f,
                    impulseX = (dxPx * 0.04f).coerceIn(-2.2f, 2.2f),
                    impulseY = 0.35f,
                    impulseZ = (dyPx * 0.04f).coerceIn(-2.2f, 2.2f),
                )
            }
            GroveSimBrushMode.DROPLET -> {
                if (isDown) {
                    sim.moveStewardAndInteract(
                        worldX = localX,
                        worldY = extY * 0.85f,
                        worldZ = localZ,
                        dt = 0.033f,
                        spawnDroplet = true,
                    )
                }
            }
            GroveSimBrushMode.ORBIT -> Unit
        }
    }

    override fun onDraw(screenCanvas: Canvas) {
        super.onDraw(screenCanvas)
        SenviaSimulatorConfig.applySoftwareCanvasAa(screenCanvas)
        val screenW = width.toFloat()
        val screenH = height.toFloat()
        if (screenW <= 12f || screenH <= 12f) return
        GroveFrameProfiler.begin()
        val screenD = resources.displayMetrics.density.coerceAtLeast(1f)
        val liveTf = SenviaPreferences.activeTypeface(context)
        val fs = SenviaPreferences.fontScale(context)
        hudPaint.typeface = liveTf
        badgePaint.typeface = liveTf
        hudPaint.textSize = 10.0f * resources.displayMetrics.scaledDensity * fs
        badgePaint.textSize = 9.0f * resources.displayMetrics.scaledDensity * fs
        if (sim.hostContextRef == null) {
            sim.hostContextRef = context.applicationContext
            GroveAuthenticFaunaAudioBank.bindContext(context.applicationContext)
        }
        if (sim.consumeBoardSalishBoatFromDockRequest()) {
            post { launchSalishBoatAndDiveOverlay() }
        }
        if (openGlOverlayOnlyMode) {
            // Hardware OpenGL ES 2.0 GLSurfaceView renders the 3D depth-buffered Sanctuary world underneath!
            // Update 3rd-person camera rig smoothly and render vignette, HUD, Compass, Banner & Thumbstick on top.
            sim.resolutionHierarchy.activeCameraZoom = cameraZoom
            if (cameraMode == GroveCameraMode.THIRD_PERSON) {
                sim.thirdPersonRig.updateRig(
                    steward = sim.steward,
                    registry = sim.fieldRegistry,
                    vol = sim.volumetricCycle,
                    zoom = cameraZoom,
                    userDraggingLook = isUserDraggingLookGesture(),
                )
            }
            drawAtmosphericVignetteOverlay(screenCanvas, screenW, screenH, screenD)
            val extXGl = sim.fieldRegistry.worldExtentX()
            val extYGl = sim.fieldRegistry.worldExtentY()
            val extZGl = sim.fieldRegistry.worldExtentZ()
            projW = screenW; projH = screenH; projExtX = extXGl; projExtY = extYGl; projExtZ = extZGl
            // Render tap-interaction 3D aura rings & kinship badges over OpenGL viewport
            SanctuaryInteractiveWorldDirector.drawEnhancedArtifactDetailsAndInteractionAura(
                canvas = screenCanvas,
                sim = sim,
                cleanViewMode = cleanViewMode,
                d = screenD,
                projector = activeProjector,
                fillPaint = fillPaint,
                linePaint = linePaint,
                badgePaint = badgePaint,
            )
            SanctuaryInteractiveWorldDirector.drawAreaInteractionIndicatorArrow(
                canvas = screenCanvas,
                sim = sim,
                w = screenW,
                h = screenH,
                cleanViewMode = cleanViewMode,
                d = screenD,
                projector = activeProjector,
                fillPaint = fillPaint,
                linePaint = linePaint,
                badgePaint = badgePaint,
            )
            // Pop-up bubbles for animals and wisps removed for clean, uncluttered immersion.
            frameRect.set(1f, 1f, screenW - 1f, screenH - 1f)
            linePaint.strokeWidth = 1.6f
            linePaint.color = SenviaUiChrome.BORDER_TEAL
            screenCanvas.drawRoundRect(frameRect, 16f * screenD, 16f * screenD, linePaint)
            drawSmoothSectorTransitionMistOverlay(screenCanvas, screenW, screenH, screenD)
            if (cameraMode != GroveCameraMode.FREE_ORBIT) {
                drawTraversalThumbstickOverlay(screenCanvas, screenH, screenD)
            }
            drawRightCameraPillsAndTelemetry(screenCanvas, screenW, screenH, screenD, isOpenGlMode = true)
            drawCompassRoseAndZoneBannerHud(screenCanvas, screenW, screenH, screenD)
            projW = screenW; projH = screenH
            projExtX = sim.solver.worldExtentX()
            projExtY = sim.solver.worldExtentY()
            projExtZ = sim.solver.worldExtentZ()
            GroveWorldInspectorAndMicroEcology.drawOrthoScaleAndInspectionHudSw(
                canvas = screenCanvas, sim = sim, w = screenW, h = screenH, d = screenD,
                cameraMode = cameraMode, cameraZoom = cameraZoom, tf = tf, projector = activeProjector,
            )
            return
        }
        GroveFrameProfiler.mark("init")
        GroveTexturePack.ensureLoaded(context)

        // Render natively onto the hardware-accelerated Skia Ganesh screenCanvas when SCALE_AUTO or SCALE_100_NATIVE
        // is selected so Software 3D+ runs fast & crisp at full panel resolution; only allocate an offscreen CPU Bitmap
        // when the user explicitly selects a lower resolution scale preset (< 0.96f).
        val scalePreset = SenviaSimulatorConfig.sanctuaryRenderScaleCached
        val desiredScale = when {
            cameraMode == GroveCameraMode.TOP_DOWN_ORTHO -> 1.0f
            scalePreset == com.senvia.workspace.sims.SanctuaryRenderScalePreset.SCALE_AUTO ||
                scalePreset == com.senvia.workspace.sims.SanctuaryRenderScalePreset.SCALE_100 -> 1.0f
            else -> SenviaSimulatorConfig.resolveEffectiveSanctuaryScale(activeFrameCpuMsHint, activeRenderScale)
        }
        activeRenderScale = desiredScale
        val useScaledOffscreen = desiredScale < 0.96f
        var canvas = screenCanvas
        var w = screenW
        var h = screenH
        var d = screenD
        if (useScaledOffscreen) {
            val bw = (screenW * desiredScale).roundToInt().coerceAtLeast(96)
            val bh = (screenH * desiredScale).roundToInt().coerceAtLeast(96)
            var bmp = scaledSceneBitmap
            if (bmp == null || bmp.width != bw || bmp.height != bh) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                scaledSceneBitmap = bmp
                scaledSceneCanvas = Canvas(bmp)
            }
            val offC = scaledSceneCanvas
            if (offC != null && bmp != null) {
                SenviaSimulatorConfig.applySoftwareCanvasAa(offC)
                canvas = offC
                w = bw.toFloat()
                h = bh.toFloat()
                d = (screenD * desiredScale).coerceAtLeast(0.5f)
            }
        }
        val activeLod = SenviaSimulatorConfig.resolveActiveLodTier(activeFrameCpuMsHint)
        val priorityFastMode = (activeFrameCpuMsHint > 17.5f) || (activeLod == SimLodPreset.LOD_LOW)
        showAnimalSkeletonXRay = (anatomyDisplayMode == AnimalAnatomyDisplayMode.SKELETON_MUSCLE_XRAY)

        sim.resolutionHierarchy.activeCameraZoom = cameraZoom
        if (cameraMode == GroveCameraMode.THIRD_PERSON) {
            sim.thirdPersonRig.updateRig(
                steward = sim.steward,
                registry = sim.fieldRegistry,
                vol = sim.volumetricCycle,
                zoom = cameraZoom,
                userDraggingLook = (lookPointerId != -1 && lookDragged && brushMode == GroveSimBrushMode.ORBIT),
            )
        }
        val activePitch = if (cameraMode == GroveCameraMode.THIRD_PERSON) sim.thirdPersonRig.pitchRad else orbitPitchRad
        val opticalHorizonY = when (cameraMode) {
            GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.computeRawHorizonScreenY(w, h, cameraZoom)
            GroveCameraMode.FREE_ORBIT -> h * (0.44f - (orbitPitchRad - 0.28f) * 0.62f)
            GroveCameraMode.TOP_DOWN_ORTHO -> Float.NaN
        }
        val lockedHorizonY = if (opticalHorizonY.isNaN()) -1.0f else opticalHorizonY.coerceIn(h * 0.03f, h * 0.88f)
        GroveFrameProfiler.mark("prep")
        GroveBotanicalAndTopographyArtist.drawAtmosphericSkyAndGroundHorizon(
            canvas = canvas,
            w = w,
            h = h,
            cameraMode = cameraMode,
            cameraPitchRad = activePitch,
            solar = sim.solarTracker,
            sky = sim.skyClouds,
            vol = sim.volumetricCycle,
            fillPaint = fillPaint,
            linePaint = linePaint,
            d = d,
            explicitHorizonY = opticalHorizonY,
        )
        frameRect.set(1f, 1f, w - 1f, h - 1f)
        linePaint.strokeWidth = 1.6f
        linePaint.color = SenviaUiChrome.BORDER_TEAL
        canvas.drawRoundRect(frameRect, 16f * d, 16f * d, linePaint)

        if (sim.hostContextRef == null) {
            sim.hostContextRef = context.applicationContext
            GroveAuthenticFaunaAudioBank.bindContext(context.applicationContext)
        }
        val solver = sim.solver
        val extX = solver.worldExtentX().coerceAtLeast(1f)
        val extY = solver.worldExtentY().coerceAtLeast(1f)
        val extZ = solver.worldExtentZ().coerceAtLeast(1f)
        GroveFrameProfiler.mark("skyGround")
        GroveSceneDepthBuffer.beginFrame(w, h, cameraMode != GroveCameraMode.TOP_DOWN_ORTHO)

        // 0) Traversing Sun Disk & Compass-Locked High-Canopy Cloud Deck
        val camWorldAz = currentWorldCameraAzimuthRad()
        GroveFrameProfiler.mark("depthBuf")
        GroveEcologyViewportRenderer.drawSkySunAndRelativeClouds(
            canvas = canvas,
            w = w,
            h = h,
            solar = sim.solarTracker,
            sky = sim.skyClouds,
            cameraMode = cameraMode,
            stewardHeadingRad = camWorldAz,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
            orbitViewAzRad = camWorldAz,
            simTimeSec = sim.solver.simTimeSec,
            horizonScreenY = opticalHorizonY,
            cleanViewMode = cleanViewMode,
            horizFocalPx = currentSkyHorizontalFocalPx(w, h),
            skyCam = buildRealSkyCamera(w, h),
        )

        val camLookX = when (cameraMode) {
            GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.fwdX
            GroveCameraMode.FREE_ORBIT -> sin(orbitYawRad)
            GroveCameraMode.TOP_DOWN_ORTHO -> 0.0f
        }
        val camLookZ = when (cameraMode) {
            GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.fwdZ
            GroveCameraMode.FREE_ORBIT -> cos(orbitYawRad)
            GroveCameraMode.TOP_DOWN_ORTHO -> -1.0f
        }

        // 1) Continuous Hillshaded 3D Topography Mesh (Pure Ground) + Translucent Fresnel Water Surface
        GroveFrameProfiler.mark("sunClouds")
        drawTopographyPondAndFieldOverlay(canvas, w, h, extX, extY, extZ, d, camLookX, camLookZ)
        if (!priorityFastMode) {
            drawPondSolarGlitterAndShoreFoam(canvas, w, h, extX, extY, extZ, d)
        }

        // 1.1) Always-on lightweight Pond Fresnel/Reflection & BVH Shadows Pass
        GroveFrameProfiler.mark("topoPond")
        sim.rasterEffects.renderRayTracedLightingAndPondPass(
            canvas = canvas,
            w = w,
            h = h,
            reg = sim.fieldRegistry,
            lights = sim.lightRegistry,
            rayTracer = sim.cleanRayTracer,
            trees = sim.treeEntities,
            vol = sim.volumetricCycle,
            cameraMode = cameraMode,
            cameraZoom = cameraZoom,
            simTimeSec = sim.solver.simTimeSec,
            projectFn = { wx, wy, wz, outArr ->
                projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr)
            },
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
            camLookX = camLookX,
            camLookZ = camLookZ,
            thirdPersonRig = sim.thirdPersonRig,
        )

        // 1.1b) Multi-Light Terrain-Projected Shadows (Astronomical Sun/Moon + 65W Sanctuary Candle + Steward Brass Lantern + Contact Umbra!)
        val cArt = sim.sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" }
        val cX = cArt?.x ?: (extX * 0.24f)
        val cY = (cArt?.y ?: 0.6f) + 0.55f
        val cZ = cArt?.z ?: (extZ * 0.76f)
        GroveFrameProfiler.mark("rayTraceLight")
        projW = w; projH = h; projExtX = extX; projExtY = extY; projExtZ = extZ
        if (cameraMode == GroveCameraMode.THIRD_PERSON) {
            val rig = sim.thirdPersonRig
            val foc = rig.focalPixels(w, h, cameraZoom).coerceAtLeast(1f)
            com.senvia.workspace.render.SenviaFrustum3D.configure(
                rig.eyeX, rig.eyeY, rig.eyeZ,
                rig.fwdX, rig.fwdY, rig.fwdZ,
                rig.rightX, rig.rightY, rig.rightZ,
                rig.upX, rig.upY, rig.upZ,
                (w * 0.5f / foc) * 1.25f + 0.14f,
                (h * 0.5f / foc) * 1.25f + 0.18f,
            )
        } else {
            com.senvia.workspace.render.SenviaFrustum3D.disable()
        }
        sim.shadowEngine.renderAllLightSourceShadows(
            canvas = canvas,
            reg = sim.fieldRegistry,
            solar = sim.solarTracker,
            sky = sim.skyClouds,
            fog = sim.fogEngine,
            trees = sim.treeEntities,
            animals = sim.animalGraphs,
            boulders = sim.volumetricCycle.basaltBoulders,
            steward = sim.steward,
            candleX = cX,
            candleY = cY,
            candleZ = cZ,
            candleLit = sim.sanctuaryCandleLit,
            showTrees = showCanopyTrees,
            d = d,
            projectFn = activeProjector,
            fillPaint = fillPaint,
            linePaint = linePaint,
        )

        GroveFrameProfiler.mark("shadows")
        StewardLanternLighting.drawGroundLanternPool(
            canvas = canvas,
            steward = sim.steward,
            sunAboveHorizon = sim.solarTracker.sunAboveHorizon,
            d = d,
            projector = activeProjector,
            fillPaint = fillPaint,
        )
        GroveFrameProfiler.mark("lanternPool")
        StewardLanternLighting.drawWispGroundLightPoolsSw(
            canvas = canvas,
            entities = sim.entities,
            reg = sim.fieldRegistry,
            sunAboveHorizon = sim.solarTracker.sunAboveHorizon,
            d = d,
            projector = activeProjector,
            fillPaint = fillPaint,
        )
        if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
            drawVolumetricCanopyLightShaftsSw(canvas, w, h, extX, extY, extZ, d)
        }
        sim.pondFishSystem.drawPondFish3D(
            canvas = canvas,
            reg = sim.fieldRegistry,
            solar = sim.solarTracker,
            cameraMode = cameraMode,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
        sim.pondFrogSystem.drawLilyPadsAndFrogs3D(
            canvas = canvas,
            reg = sim.fieldRegistry,
            solar = sim.solarTracker,
            simTimeSec = sim.solver.simTimeSec,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
        GroveFrameProfiler.mark("wispPools")
        SenviaNoaaBiomeAndWorldManager.drawBiomeRiverAndDesertFeatures(
            canvas = canvas,
            sim = sim,
            simTimeSec = sim.solver.simTimeSec,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            sim.stoneGroveLibrary.drawStoneGroveLibrary3D(
                canvas = canvas,
                reg = sim.fieldRegistry,
                solar = sim.solarTracker,
                simTimeSec = sim.solver.simTimeSec,
                cameraMode = cameraMode,
                d = d,
                projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
                badgePaint = badgePaint,
                cleanViewMode = cleanViewMode,
            )
        }

        val perspectiveSortActive = (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO)
        // 1a) Moss on Rock & Wood, Crawling Decomposer Bugs & 4D Worldtubes (Boulders depth-sorted with trees/Steward/fauna in 3D!)
        GroveBotanicalAndTopographyArtist.drawRocksMossBugsAnd4DWorldtubes(
            canvas = canvas,
            reg = sim.fieldRegistry,
            vol = sim.volumetricCycle,
            cameraMode = cameraMode,
            cameraZoom = cameraZoom,
            mipEnabled = sim.resolutionHierarchy.mipFilteringEnabled,
            projectFn = { wx, wy, wz, outArr ->
                projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr)
            },
            projA = projOut,
            projB = projOut2,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
            includeBoulders = !perspectiveSortActive,
            includeLabels = !cleanViewMode,
        )

        // 1b) Forest-Floor Micro-Ecology: Decaying Fallen Branches, Spreading Mushrooms, Bunched Grasses & Wild Rose Petal Dew!
        GroveFrameProfiler.mark("biomeFeatures")
        GroveEcologyViewportRenderer.drawForestFloorMicroEcology(
            canvas = canvas,
            micro = sim.microEcology,
            projectFn = { wx, wySentinel, wz, outArr ->
                val actualY = when {
                    wySentinel <= -998.5f -> sim.fieldRegistry.terrainHeightAt(wx, wz) + 0.02f
                    wySentinel <= -997.5f -> sim.fieldRegistry.terrainHeightAt(wx, wz) + 0.48f
                    else -> wySentinel
                }
                projectWorld(wx, actualY, wz, w, h, extX, extY, extZ, outArr)
            },
            projA = projOut,
            projB = projOut2,
            cameraMode = cameraMode,
            mipEnabled = sim.resolutionHierarchy.mipFilteringEnabled,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
            showLabels = !cleanViewMode,
            includeLogsMushroomsRoses = !perspectiveSortActive,
        )

        // 1c) 28 Meadow & Pond-Margin Trifoliate Clover & Clover Flower Patches + Dispersed Petal Dew & Topographic Low-Spot Rain Puddles!
        GroveFrameProfiler.mark("floorMicro")
        sim.floraAndCollisions.drawCloverFlowerPatches(
            canvas = canvas,
            reg = sim.fieldRegistry,
            season = sim.microEcology.currentSeason,
            simTimeSec = sim.solver.simTimeSec,
            cameraZoom = cameraZoom,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
        GroveFrameProfiler.mark("clover")
        sim.dewAndRainEngine.drawLowSpotRainPuddlesAndFlowerDewCanvas(
            canvas = canvas,
            reg = sim.fieldRegistry,
            solar = sim.solarTracker,
            sky = sim.skyClouds,
            simTimeSec = sim.solver.simTimeSec,
            cameraZoom = cameraZoom,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
        )

        // 2) Polar Resonance Spiderweb (hidden in Clean View)
        if (!cleanViewMode && (showResonanceWeb || sim.rasterEffects.shaderMode == GroveShaderProgramMode.RESONANCE_WEB_GLSL)) {
            drawPolarResonanceWeb(canvas, w, h, extX, extY, extZ)
        }

        // 3) Subsurface Tap-Root & Hydrotropic Lateral Root X-Ray (hidden in Clean View)
        if (!cleanViewMode && showTapRootsXRay && showCanopyTrees) {
            drawSubsurfaceTapRoots(canvas, w, h, extX, extY, extZ, d)
        }

        // 5) Ground Ripples, Seasonal Droplets, 3D Streamlines & Buoyant Plume Particles (streamlines/plumes hidden in Clean View!)
        if (!cleanViewMode) {
            drawSeasonalDroplets(canvas, w, h, extX, extY, extZ, d)
        }
        if (!cleanViewMode && showStreamlines) {
            drawStreamlines3D(canvas, w, h, extX, extY, extZ)
        }
        if (!cleanViewMode && showPlumeParticles) {
            drawPlumeParticles(canvas, w, h, extX, extY, extZ, d)
        }

        if (!perspectiveSortActive) {
            SenviaNoaaBiomeAndWorldManager.drawPerimeterDenseOvergrowthSw(
                canvas = canvas,
                sim = sim,
                cameraMode = cameraMode,
                d = d,
                projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
            sim.kyotoTeahouse.drawKyotoTeahouse3D(
                canvas = canvas,
                sim = sim,
                cameraMode = cameraMode,
                d = d,
                projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
                badgePaint = badgePaint,
                cleanViewMode = cleanViewMode,
            )
            SanctuaryStewardshipQuestEngine.drawStewardshipObjectsSw(
                canvas = canvas,
                sim = sim,
                sx = SenviaNoaaBiomeAndWorldManager.sectorX,
                sz = SenviaNoaaBiomeAndWorldManager.sectorZ,
                d = d,
                projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
                badgePaint = badgePaint,
            )
        }

        if (perspectiveSortActive) {
            // 6–8b) True Back-to-Front Painter's Depth-Sorted 3D Entities (Boulders, Artifacts, 34 Trees, 7 Fauna, Steward & Keystones)
            GroveFrameProfiler.mark("puddlesEtc")
            drawDepthSorted3DEntities(canvas, w, h, extX, extY, extZ, d)
        } else {
            sim.sanctuaryArchitecture.drawSteppedPlinthMosaicAndGardenPath(
                canvas = canvas,
                reg = sim.fieldRegistry,
                solar = sim.solarTracker,
                d = d,
                projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
                hasLibrary = sim.stoneGroveLibrary.presentInSector,
                libX = sim.stoneGroveLibrary.centerX,
                libZ = sim.stoneGroveLibrary.centerZ,
                hasTeahouse = sim.kyotoTeahouse.presentInSector,
                teaX = sim.kyotoTeahouse.centerX,
                teaZ = sim.kyotoTeahouse.centerZ,
                badgePaint = badgePaint,
                cleanViewMode = cleanViewMode,
            )
            sim.sanctuaryArchitecture.drawCentralBrazierAltarAndAxiomStelae(
                canvas = canvas,
                solar = sim.solarTracker,
                candleLit = sim.sanctuaryCandleLit,
                simTimeSec = sim.solver.simTimeSec,
                fogAlpha = 0,
                d = d,
                projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
            GroveFrameProfiler.mark("puddlesEtc")
            drawSanctuaryObjects(canvas, w, h, extX, extY, extZ, d)
            for (bush in sim.floraAndCollisions.woodlandBushes) {
                sim.floraAndCollisions.drawSingleWoodlandBush(
                    canvas = canvas,
                    reg = sim.fieldRegistry,
                    bush = bush,
                    solar = sim.solarTracker,
                    season = sim.microEcology.currentSeason,
                    fogAlpha = 0,
                    simTimeSec = sim.solver.simTimeSec,
                    d = d,
                    projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
            }
            for (pIdx in com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactiveProps.indices) {
                com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawInteractiveProp3D(
                    canvas = canvas,
                    propIndex = pIdx,
                    sim = sim,
                    cameraMode = cameraMode,
                    d = d,
                    projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                    badgePaint = badgePaint,
                    cleanViewMode = cleanViewMode,
                )
            }
            SenviaBiomeStructuresAndWorldHeritage.drawActiveBiomeVernacularAndHeritage3D(
                canvas = canvas,
                sim = sim,
                biome = SenviaNoaaBiomeAndWorldManager.activeBiome,
                cleanViewMode = cleanViewMode,
                d = d,
                projectFn = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
                badgePaint = badgePaint,
            )
            if (showCanopyTrees) {
                drawFibonacciCanopyTrees(canvas, w, h, extX, extY, extZ, d)
            }
            drawAnimalStructuralGraphs(canvas, w, h, extX, extY, extZ, d)
            if (showZonesAndEntities) {
                drawOnlyStewardCharacter(canvas, w, h, extX, extY, extZ, d)
                if (!cleanViewMode) {
                    for (eIdx in sim.entities.indices) {
                        drawOnlyKeystoneEntity(canvas, eIdx, w, h, extX, extY, extZ, d)
                    }
                }
            }
        }

        // 7a) Origin Bioluminescent Orb, Winding Moss-Rune Trail, 3D Cyan Dodecagram Lattice & Contact Effects
        GroveFrameProfiler.mark("entitiesAndObjects")
        GroveOriginAndDodecagramSanctuary.drawOriginOrbTrailAndDodecagramLatticeSw(
            canvas = canvas,
            sim = sim,
            cleanViewMode = cleanViewMode,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
        )
        sim.floraAndCollisions.drawCollisionContactEffects(
            canvas = canvas,
            fogR = sim.fogEngine.fogColorR,
            fogG = sim.fogEngine.fogColorG,
            fogB = sim.fogEngine.fogColorB,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
        )

        // 7b) Physics-Coupled Active World Sprites (tumbling maple leaves & hovering pond dragonflies/pollen)
        if (showActiveSprites) {
            drawActiveWorldSprites(canvas, w, h, extX, extY, extZ, d)
        }

        // Pop-up animal social interaction bubbles removed for unobstructed Sanctuary observation.

        // 8c) Storm Rain Sheets, Splash Crowns, Wind-Mist Ribbons, Sector Frontier Cairns & Spatial Raindrops!
        GroveFrameProfiler.mark("contactFx")
        GroveStormWindAndRainEngine.drawStormRainMistSplashesAndFrontierHud(
            canvas = canvas,
            sim = sim,
            w = w,
            h = h,
            cameraMode = cameraMode,
            cleanViewMode = cleanViewMode,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
            textPaint = badgePaint,
        )
        GroveEcologyViewportRenderer.drawSpatialRaindrops3D(
            canvas = canvas,
            sky = sim.skyClouds,
            projectFn = { wx, wy, wz, outArr ->
                projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr)
            },
            projA = projOut,
            projB = projOut2,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
        )

        // 8c.2) Psychrometric Humidity, Temperature & Time-of-Day Atmospheric Fog Band + Wind-Advected Pond-Hollow Mist!
        GroveFrameProfiler.mark("stormRain")
        sim.fogEngine.renderAtmosphericFogVeilAndValleyMist(
            canvas = canvas,
            w = w,
            h = h,
            reg = sim.fieldRegistry,
            cameraMode = cameraMode,
            horizonY = opticalHorizonY,
            d = d,
            projectFn = activeProjector,
            fillPaint = fillPaint,
        )

        // 8d) Priority-Gated Volumetric Sunbeams & Raster Post-FX
        if (!priorityFastMode || sim.rasterEffects.rasterMode == GroveRasterEffectMode.SUPEREAGLE_2X_BLOOM) {
            sim.rasterEffects.renderVolumetricBeamsAndRasterPostFx(
                canvas = canvas,
                w = w,
                h = h,
                reg = sim.fieldRegistry,
                lights = sim.lightRegistry,
                rayTracer = sim.cleanRayTracer,
                vol = sim.volumetricCycle,
                rhp = sim.resolutionHierarchy,
                cameraMode = cameraMode,
                simTimeSec = sim.solver.simTimeSec,
                projectFn = activeProjector,
                d = d,
                fillPaint = fillPaint,
            )
        }

        // Sanctuary Salish Shore coastline, lapping ocean crests, timber pier dock & moored dive boat — Salish Seashore biome ONLY!
        if (SenviaNoaaBiomeAndWorldManager.activeBiome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW) {
            val shoreZ = extZ - 2.95f
            val dockCx = extX * 0.50f
            val tSec = sim.solver.simTimeSec
            val seaY = sim.fieldRegistry.terrainHeightAt(dockCx, shoreZ) - 0.08f
            val deckY = sim.fieldRegistry.terrainHeightAt(dockCx, shoreZ) + 0.28f
            val waveCols = 10
            val dxW = (extX - 1f) / waveCols.toFloat()
            for (i in 0 until waveCols) {
                val x0 = 0.5f + i * dxW; val x1 = x0 + dxW
                val wy = seaY + sin(x0 * 0.65f + tSec * 1.9f) * 0.06f
                projectWorld(x0, wy, shoreZ + 0.25f, w, h, extX, extY, extZ, projOut)
                val sx0 = projOut[0]; val sy0 = projOut[1]; val z0 = projOut[3]
                projectWorld(x1, wy, shoreZ + 0.25f, w, h, extX, extY, extZ, projOut)
                if (z0 > 0.2f && projOut[3] > 0.2f) {
                    linePaint.strokeWidth = 3.0f * d
                    linePaint.color = if (sin(x0 * 0.9f + tSec * 2.4f) > 0.35f) 0xDDF0F9FF.toInt() else 0xAA0284C7.toInt()
                    canvas.drawLine(sx0, sy0, projOut[0], projOut[1], linePaint)
                }
            }
            projectWorld(dockCx - 1.05f, deckY, shoreZ, w, h, extX, extY, extZ, projOut)
            val dL0x = projOut[0]; val dL0y = projOut[1]; val dOk0 = projOut[3] > 0.2f
            projectWorld(dockCx + 1.05f, deckY, shoreZ, w, h, extX, extY, extZ, projOut)
            val dR0x = projOut[0]; val dR0y = projOut[1]; val dOk1 = projOut[3] > 0.2f
            projectWorld(dockCx + 1.05f, deckY, extZ - 0.35f, w, h, extX, extY, extZ, projOut)
            val dR1x = projOut[0]; val dR1y = projOut[1]; val dOk2 = projOut[3] > 0.2f
            projectWorld(dockCx - 1.05f, deckY, extZ - 0.35f, w, h, extX, extY, extZ, projOut)
            if (dOk0 && dOk1 && dOk2 && projOut[3] > 0.2f) {
                dockPath.reset()
                dockPath.moveTo(dL0x, dL0y)
                dockPath.lineTo(dR0x, dR0y)
                dockPath.lineTo(dR1x, dR1y)
                dockPath.lineTo(projOut[0], projOut[1])
                dockPath.close()
                fillPaint.shader = null; fillPaint.color = 0xFF8C6239.toInt()
                canvas.drawPath(dockPath, fillPaint)
                linePaint.strokeWidth = 1.6f * d; linePaint.color = 0xFF4A321E.toInt()
                canvas.drawPath(dockPath, linePaint)
            }
            val bx = dockCx + 0.42f; val bz = extZ - 0.24f
            val bob = sin(tSec * 2.1f) * 0.06f
            // Cedar boarding gangplank from pier seaward edge directly onto Salish Boat deck
            projectWorld(dockCx + 0.10f, deckY, extZ - 0.72f, w, h, extX, extY, extZ, projOut)
            val gx0 = projOut[0]; val gy0 = projOut[1]; val gOk0 = projOut[3] > 0.2f
            projectWorld(bx, seaY + 0.36f + bob, bz - 0.55f, w, h, extX, extY, extZ, projOut)
            if (gOk0 && projOut[3] > 0.2f) {
                linePaint.strokeWidth = 6.5f * d
                linePaint.color = 0xFFA47148.toInt()
                canvas.drawLine(gx0, gy0, projOut[0], projOut[1], linePaint)
            }
            projectWorld(bx, seaY + 0.32f + bob, bz, w, h, extX, extY, extZ, projOut)
            if (projOut[3] > 0.2f) {
                val scB = (projOut[2] * 0.55f * d).coerceIn(6f * d, 42f * d)
                fillPaint.color = 0xFFF8FAFC.toInt()
                canvas.drawOval(projOut[0] - scB * 1.1f, projOut[1] - scB * 0.45f, projOut[0] + scB * 1.1f, projOut[1] + scB * 0.45f, fillPaint)
                fillPaint.color = 0xFF1E3A5F.toInt()
                canvas.drawRect(projOut[0] - scB * 0.42f, projOut[1] - scB * 0.55f, projOut[0] + scB * 0.42f, projOut[1] + scB * 0.1f, fillPaint)
                if (!cleanViewMode) {
                    badgePaint.color = 0xFF7DD3FC.toInt()
                    canvas.drawText("Salish Boat (Walk Off Dock)", projOut[0] - 48f * d, projOut[1] - scB * 0.7f, badgePaint)
                }
            }
        }

        GroveFrameProfiler.mark("fogVeilAndDock")
        // Composite scaled 3D world buffer with soft radiometric light-reflection post-processing so HUD stays razor-sharp!
        if (useScaledOffscreen && canvas !== screenCanvas) {
            val bmp = scaledSceneBitmap
            if (bmp != null) {
                if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
                    val baseFilter = GroveSoftRadiometricPipeline.configureScenePostProcessFilter(
                        sim.solarTracker,
                        sim.skyClouds,
                        sim.fogEngine,
                    )
                    GroveForegroundMipHarmonizer.compositeHarmonizedForeground(
                        outCanvas = screenCanvas,
                        sceneBmp = bmp,
                        screenW = screenW,
                        screenH = screenH,
                        baseFilter = baseFilter,
                        isDaylight = sim.solarTracker.sunAboveHorizon,
                        fogDensity01 = sim.fogEngine.fogDensityNorm,
                    )
                } else {
                    scaledSrcRect.set(0, 0, bmp.width, bmp.height)
                    scaledDstRect.set(0f, 0f, screenW, screenH)
                    upscaleBlitPaint.colorFilter = null
                    screenCanvas.drawBitmap(bmp, scaledSrcRect, scaledDstRect, upscaleBlitPaint)
                }
            }
            canvas = screenCanvas
            w = screenW
            h = screenH
            d = screenD
            frameRect.set(1f, 1f, w - 1f, h - 1f)
            linePaint.strokeWidth = 1.6f
            linePaint.color = SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(frameRect, 16f * d, 16f * d, linePaint)
            activeRenderScale = desiredScale
        }
        // Soft atmospheric sky-harmony light diffusion unifying foreground & background (kept on both native & scaled paths)
        if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
            val isDayHarmony = sim.solarTracker.sunAboveHorizon
            val harmonyRgb = if (isDayHarmony) 0x00EAECE8 else 0x008A9AB0
            val harmonyA = if (isDayHarmony) 16 else 12
            fillPaint.shader = RadialGradient(
                w * 0.5f,
                h * 0.28f,
                max(w, h) * 0.85f,
                harmonyRgb or (harmonyA shl 24),
                harmonyRgb,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            fillPaint.shader = null
        }

        // 9) Nocturnal & Rainstorm Ambient Darkening Pass + Soft Atmospheric Vignette + Smooth Ecotone Transition Mist + Shared HUD
        GroveFrameProfiler.mark("compositeScaled")
        drawNightAndRainstormAmbientDarkeningOverlay(canvas, w, h, extX, extY, extZ, d)
        drawAtmosphericVignetteOverlay(canvas, w, h, d)
        drawSmoothSectorTransitionMistOverlay(canvas, w, h, d)
        GroveFrameProfiler.mark("ambientDarkVignetteMist")
        if (cameraMode != GroveCameraMode.FREE_ORBIT) {
            drawTraversalThumbstickOverlay(canvas, h, d)
        }
        GroveFrameProfiler.mark("thumbstick")
        drawRightCameraPillsAndTelemetry(canvas, w, h, d, isOpenGlMode = false)
        drawCompassRoseAndZoneBannerHud(canvas, w, h, d)
        GroveWorldInspectorAndMicroEcology.drawOrthoScaleAndInspectionHudSw(
            canvas = canvas, sim = sim, w = w, h = h, d = d,
            cameraMode = cameraMode, cameraZoom = cameraZoom, tf = tf, projector = activeProjector,
        )
        GroveFrameProfiler.mark("hudCompass"); GroveFrameProfiler.end()
    }

    private fun drawSmoothSectorTransitionMistOverlay(canvas: Canvas, w: Float, h: Float, d: Float) {
        val sectorFade = SenviaNoaaBiomeAndWorldManager.sectorTransitionFade01
        if (sectorFade <= 0.01f) return
        val smooth = sectorFade * sectorFade * (3f - 2f * sectorFade)
        val veilAlpha = (smooth * 172f).roundToInt().coerceIn(0, 178)
        fillPaint.shader = RadialGradient(
            w * 0.5f, h * 0.5f, max(w, h) * 0.72f,
            intArrayOf(
                Color.argb((veilAlpha * 0.65f).roundToInt(), 184, 214, 216),
                Color.argb(veilAlpha, 28, 52, 58),
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null

        val biome = SenviaNoaaBiomeAndWorldManager.activeBiome
        val titleAlpha = (smooth * 245f).roundToInt().coerceIn(0, 245)
        val bannerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = SenviaPreferences.activeTypeface(context)
            color = Color.argb(titleAlpha, 224, 247, 250)
            textSize = 15.5f * d
            setShadowLayer(4f * d, 0f, 1.5f * d, Color.argb(titleAlpha, 6, 18, 24))
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = SenviaPreferences.activeTypeface(context)
            color = Color.argb((titleAlpha * 0.85f).roundToInt(), 167, 243, 208)
            textSize = 10.5f * d
        }
        canvas.drawText("Entering ${biome.title}", w * 0.5f, h * 0.42f, bannerPaint)
        canvas.drawText(
            "Sector (${SenviaNoaaBiomeAndWorldManager.sectorX}, ${SenviaNoaaBiomeAndWorldManager.sectorZ}) • Ecotone Crossing",
            w * 0.5f,
            h * 0.42f + 18f * d,
            subPaint,
        )
    }

    private val realSkyCamBasis = com.senvia.workspace.sky.SkyCameraBasis()

    /**
     * Pinhole camera for the real-time celestial sphere. Supports THIRD_PERSON and FREE_ORBIT using
     * the exact projection basis of terrain/trees/fauna so stars, Milky Way, planets, Moon and Sun
     * stay locked to the world while turning, pitching and zooming.
     */
    private fun buildRealSkyCamera(w: Float, h: Float): com.senvia.workspace.sky.SkyCameraBasis? {
        return when (cameraMode) {
            GroveCameraMode.THIRD_PERSON -> {
                val r = sim.thirdPersonRig
                realSkyCamBasis.set(
                    r.fwdX, r.fwdY, r.fwdZ,
                    r.rightX, r.rightY, r.rightZ,
                    r.upX, r.upY, r.upZ,
                    r.focalPixels(w, h, cameraZoom),
                    w * 0.5f,
                    h * ThirdPersonCameraRig.SCREEN_CENTER_Y_FRAC,
                )
                realSkyCamBasis
            }
            GroveCameraMode.FREE_ORBIT -> {
                val extX = sim.solver.worldExtentX().coerceAtLeast(1f)
                val extY = sim.solver.worldExtentY().coerceAtLeast(1f)
                val extZ = sim.solver.worldExtentZ().coerceAtLeast(1f)
                val maxSpan = max(extX, max(extY, extZ))
                val scalePx = ((min(w, h) * 0.78f) / maxSpan) * cameraZoom.coerceIn(0.55f, 16.0f)
                val focal = (scalePx * max(extX, extZ) * 2.15f).coerceIn(min(w, h) * 0.65f, max(w, h) * 4.0f)
                realSkyCamBasis.setFromOrbit(orbitYawRad, orbitPitchRad, focal, w * 0.50f, h * 0.56f)
                realSkyCamBasis
            }
            GroveCameraMode.TOP_DOWN_ORTHO -> null
        }
    }

    private fun currentWorldCameraAzimuthRad(): Float = when (cameraMode) {
        GroveCameraMode.THIRD_PERSON -> atan2(sim.thirdPersonRig.fwdZ, sim.thirdPersonRig.fwdX)
        GroveCameraMode.FREE_ORBIT -> atan2(cos(orbitYawRad), sin(orbitYawRad))
        GroveCameraMode.TOP_DOWN_ORTHO -> -PI.toFloat() * 0.5f
    }

    private fun currentSkyHorizontalFocalPx(w: Float, h: Float): Float = when (cameraMode) {
        GroveCameraMode.THIRD_PERSON -> {
            val horizLen = hypot(sim.thirdPersonRig.fwdX, sim.thirdPersonRig.fwdZ).coerceAtLeast(0.35f)
            (sim.thirdPersonRig.focalPixels(w, h, cameraZoom) / horizLen).coerceAtLeast(w * 0.45f)
        }
        GroveCameraMode.FREE_ORBIT -> (min(w, h) * 0.88f * cameraZoom.coerceIn(0.65f, 1.8f)).coerceAtLeast(w * 0.45f)
        GroveCameraMode.TOP_DOWN_ORTHO -> w * 0.72f
    }

    private fun drawViewportEdgeCardinalDirections(canvas: Canvas, w: Float, h: Float, d: Float) {
        val viewAzRad = currentWorldCameraAzimuthRad()
        val labels = arrayOf("N", "E", "S", "W")
        val cardAz = floatArrayOf(-PI.toFloat() * 0.5f, 0f, PI.toFloat() * 0.5f, PI.toFloat())
        val leftX = 16f * d
        val rightX = w - 16f * d
        val topY = if (cleanViewMode) 16f * d else 48f * d
        val botY = h - 14f * d
        val cx = w * 0.5f
        val cy = h * 0.5f
        val rEdge = 10.5f * d
        for (i in 0 until 4) {
            val rel = GrovePiTessellationMath.wrapAngleSignedPi(cardAz[i] - viewAzRad)
            val sx = sin(rel)
            val sy = -cos(rel)
            var tMin = Float.MAX_VALUE
            if (sx > 0.001f) tMin = min(tMin, (rightX - cx) / sx)
            if (sx < -0.001f) tMin = min(tMin, (leftX - cx) / sx)
            if (sy > 0.001f) tMin = min(tMin, (botY - cy) / sy)
            if (sy < -0.001f) tMin = min(tMin, (topY - cy) / sy)
            var px = (cx + sx * tMin).coerceIn(leftX, rightX)
            var py = (cy + sy * tMin).coerceIn(topY, botY)
            // Keep clear of top-right camera pills if a cardinal badge projects near that corner
            val cornerAvoidH = if (cleanViewMode) 74f * d else 225f * d
            if (px > cleanViewBtnRect.left - 14f * d && py < cornerAvoidH) {
                py = cornerAvoidH + 6f * d
            }
            fillPaint.shader = null
            fillPaint.color = if (i == 0) 0xCC7F1D1D.toInt() else 0xBB071920.toInt()
            canvas.drawCircle(px, py, rEdge, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = if (i == 0) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL
            linePaint.strokeWidth = 1.15f * d
            canvas.drawCircle(px, py, rEdge, linePaint)
            badgePaint.color = if (i == 0) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE
            val tw = badgePaint.measureText(labels[i])
            canvas.drawText(labels[i], px - tw * 0.5f, py + 3.2f * d, badgePaint)
        }
    }

    private fun drawAtmosphericVignetteOverlay(canvas: Canvas, w: Float, h: Float, d: Float) {
        val isDay = sim.solarTracker.sunDirY > 0.02f
        if (vignetteShader == null || abs(vignetteCachedW - w) > 2f || abs(vignetteCachedH - h) > 2f || vignetteCachedDay != isDay) {
            val cx = w * 0.5f
            val cy = h * 0.5f
            val rad = max(w, h) * 0.72f
            val edgeAlpha = if (isDay) 0x2E061116 else 0x52040914
            vignetteShader = RadialGradient(
                cx, cy, rad.coerceAtLeast(16f),
                intArrayOf(0x00000000, 0x00000000, edgeAlpha),
                floatArrayOf(0.0f, 0.58f, 1.0f),
                Shader.TileMode.CLAMP,
            )
            vignetteCachedW = w
            vignetteCachedH = h
            vignetteCachedDay = isDay
        }
        fillPaint.shader = vignetteShader
        canvas.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null
    }

    private fun drawNightAndRainstormAmbientDarkeningOverlay(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val ambExposure = sim.skyClouds.evaluateAmbientExposureScale(sim.solarTracker)
        val isNight = !sim.solarTracker.sunAboveHorizon
        val isHeavyStorm = sim.skyClouds.weatherMode == GroveWeatherMode.TEMPEST_GALE ||
            sim.skyClouds.weatherMode == GroveWeatherMode.HEAVY_SQUALL ||
            sim.skyClouds.snowfallIntensity == GroveSnowfallIntensity.BLIZZARD_STORM
        if (!isNight && !isHeavyStorm) return
        val lightningRelief = GroveStormWindAndRainEngine.lightningFlash01.coerceIn(0f, 1f) * 0.72f
        val gloom01 = ((1.0f - ambExposure) - lightningRelief).coerceIn(0.0f, 0.89f)
        if (gloom01 <= 0.08f) return

        val ov01 = sim.skyClouds.effectivePrecipitationOvercast01()
        val isSnow = sim.skyClouds.isWinterSnowActive()
        val darkAlpha = ((gloom01 * (if (isNight) 168f else if (isSnow) 58f else if (sim.skyClouds.weatherMode == GroveWeatherMode.TEMPEST_GALE) 118f else 64f))).roundToInt().coerceIn(0, 165)
        if (darkAlpha < 8) return

        val baseR = if (isNight) 4 else 11
        val baseG = if (isNight) 9 else 17
        val baseB = if (isNight) 22 else (18 + (10 * ov01).toInt()).coerceIn(18, 32)
        val ambientCol = Color.argb(darkAlpha, baseR, baseG, baseB)

        // On crystal-clear calm nights leave the upper sky un-darkened so real stars, constellations & Milky Way stay crisp,
        // widening the horizon feather (`horizonTop - 48dp .. horizonTop + 36dp`). When mist or overcast is active,
        // darken uniformly from y=0 so there is zero horizontal band step across the upper viewport!
        val leaveSkyClear = isNight && !isHeavyStorm && !sim.fogEngine.cinematicMistEnabled && ov01 < 0.32f && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO
        val horizonTop = if (leaveSkyClear) {
            when (cameraMode) {
                GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.computeHorizonScreenY(w, h, cameraZoom)
                GroveCameraMode.FREE_ORBIT -> (h * (0.44f - (orbitPitchRad - 0.28f) * 0.42f).coerceIn(0.06f, 0.68f))
                GroveCameraMode.TOP_DOWN_ORTHO -> 0f
            }
        } else {
            0f
        }
        val skyTopY = if (leaveSkyClear) (horizonTop - 48f * d).coerceIn(0f, h) else 0f
        val skyFullY = if (leaveSkyClear) (horizonTop + 36f * d).coerceIn(skyTopY + 1f, h) else 0f

        // Carve warm local relief over Steward Lantern, Sanctuary Candle, or nearest glowing wisp!
        val lanternOn = StewardLanternLighting.lanternEnabled
        val nearestWisp = if (!lanternOn && !sim.sanctuaryCandleLit) {
            sim.entities.minByOrNull { hypot(it.x - sim.steward.x, it.z - sim.steward.z) }
        } else {
            null
        }
        val lightWx = if (lanternOn) StewardLanternLighting.worldX else if (sim.sanctuaryCandleLit) (sim.sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" }?.x ?: -1f) else (nearestWisp?.x ?: -1f)
        val lightWy = if (lanternOn) StewardLanternLighting.worldY else if (sim.sanctuaryCandleLit) ((sim.sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" }?.y ?: 0.5f) + 0.5f) else (nearestWisp?.renderY ?: -1f)
        val lightWz = if (lanternOn) StewardLanternLighting.worldZ else if (sim.sanctuaryCandleLit) (sim.sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" }?.z ?: -1f) else (nearestWisp?.z ?: -1f)
        val hasWarmCutout = (lanternOn || sim.sanctuaryCandleLit || nearestWisp != null) && lightWx >= 0f
        if (leaveSkyClear) {
            fillPaint.shader = android.graphics.LinearGradient(
                0f, skyTopY, 0f, skyFullY,
                Color.argb(0, baseR, baseG, baseB),
                ambientCol,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, skyTopY, w, skyFullY, fillPaint)
            fillPaint.shader = null
            canvas.save()
            canvas.clipRect(0f, skyFullY, w, h)
        }
        if (hasWarmCutout) {
            projectWorld(lightWx, lightWy, lightWz, w, h, extX, extY, extZ, projOut)
            if (projOut[3] > 0.25f) {
                val glowR = (135f * d * projOut[2].coerceIn(0.35f, 2.8f)).coerceIn(68f * d, max(w, h) * 0.55f)
                val coreR = if (nearestWisp != null) ((nearestWisp.accentArgb ushr 16) and 0xFF) / 5 else 36
                val coreG = if (nearestWisp != null) ((nearestWisp.accentArgb ushr 8) and 0xFF) / 5 else 26
                val coreB = if (nearestWisp != null) (nearestWisp.accentArgb and 0xFF) / 5 else 14
                fillPaint.shader = RadialGradient(
                    projOut[0],
                    projOut[1],
                    glowR,
                    intArrayOf(
                        Color.argb((darkAlpha * 0.14f).toInt(), coreR, coreG, coreB),
                        Color.argb((darkAlpha * 0.58f).toInt(), baseR, baseG, baseB),
                        ambientCol,
                    ),
                    floatArrayOf(0f, 0.42f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, if (leaveSkyClear) skyFullY else 0f, w, h, fillPaint)
                fillPaint.shader = null
                if (leaveSkyClear) canvas.restore()
                return
            }
        }
        fillPaint.shader = null
        fillPaint.color = ambientCol
        canvas.drawRect(0f, if (leaveSkyClear) skyFullY else 0f, w, h, fillPaint)
        if (leaveSkyClear) canvas.restore()
    }

    private var cachedProximityMathLabel: String? = null
    private var lastProxEvalStewardX: Float = -999f
    private var lastProxEvalStewardZ: Float = -999f
    private var lastProxEvalSimSec: Float = -999f

    private fun resolveActiveProximityMathChipLabel(): String? {
        val st = sim.steward
        val tNow = sim.solver.simTimeSec
        val moved = hypot(st.x - lastProxEvalStewardX, st.z - lastProxEvalStewardZ)
        if (moved > 0.25f || abs(tNow - lastProxEvalSimSec) > 0.45f) {
            lastProxEvalStewardX = st.x
            lastProxEvalStewardZ = st.z
            lastProxEvalSimSec = tNow
            val top = detectStewardProximityMathTopics(sim).firstOrNull { it.isProximityActive }
            cachedProximityMathLabel = top?.chipLabel
        }
        return cachedProximityMathLabel
    }

    private fun drawRightCameraPillsAndTelemetry(canvas: Canvas, w: Float, h: Float, d: Float, isOpenGlMode: Boolean) {
        val pillH = 34f * d
        val qMinW = w * 0.25f
        val fsHud = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        badgePaint.textSize = 11.4f * d * fsHud
        var curTopY = 8f * d
        val cleanPillW = max(qMinW, if (cleanViewMode) 96f * d else 118f * d)
        cleanViewBtnRect.set(w - cleanPillW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
        fillPaint.shader = null
        fillPaint.color = if (cleanViewMode) 0xCC133B44.toInt() else 0xD80B2028.toInt()
        canvas.drawRoundRect(cleanViewBtnRect, 9f * d, 9f * d, fillPaint)
        linePaint.color = if (cleanViewMode) 0xFFFDE047.toInt() else SenviaUiChrome.PRIMARY_CYAN
        linePaint.strokeWidth = 1.5f * d
        canvas.drawRoundRect(cleanViewBtnRect, 9f * d, 9f * d, linePaint)
        run {
            val rk = 3.5f * d
            linePaint.color = if (cleanViewMode) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.SPECULAR_CYAN
            linePaint.strokeWidth = 1.2f * d
            canvas.drawLine(cleanViewBtnRect.left + 6f * d, cleanViewBtnRect.top + 1.0f * d, cleanViewBtnRect.right - 6f * d, cleanViewBtnRect.top + 1.0f * d, linePaint)
            canvas.drawLine(cleanViewBtnRect.left + 1.5f * d, cleanViewBtnRect.top + 1.5f * d, cleanViewBtnRect.left + 1.5f * d + rk, cleanViewBtnRect.top + 1.5f * d, linePaint)
            canvas.drawLine(cleanViewBtnRect.left + 1.5f * d, cleanViewBtnRect.top + 1.5f * d, cleanViewBtnRect.left + 1.5f * d, cleanViewBtnRect.top + 1.5f * d + rk, linePaint)
            canvas.drawLine(cleanViewBtnRect.right - 1.5f * d, cleanViewBtnRect.bottom - 1.5f * d, cleanViewBtnRect.right - 1.5f * d - rk, cleanViewBtnRect.bottom - 1.5f * d, linePaint)
            canvas.drawLine(cleanViewBtnRect.right - 1.5f * d, cleanViewBtnRect.bottom - 1.5f * d, cleanViewBtnRect.right - 1.5f * d, cleanViewBtnRect.bottom - 1.5f * d - rk, linePaint)
        }
        badgePaint.color = if (cleanViewMode) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt()
        val clnLbl = if (cleanViewMode) "✦ Clean" else "✦ Labels ON"
        canvas.drawText(
            clnLbl,
            cleanViewBtnRect.centerX() - badgePaint.measureText(clnLbl) * 0.5f,
            cleanViewBtnRect.centerY() + 4.2f * d * fsHud,
            badgePaint,
        )
        curTopY += pillH + 5f * d

        fun drawMiniHudPill(rect: RectF, label: String, active: Boolean) {
            fillPaint.shader = null
            fillPaint.color = if (active) 0xDD174B55.toInt() else 0xCC0B2028.toInt()
            canvas.drawRoundRect(rect, 9f * d, 9f * d, fillPaint)
            linePaint.color = if (active) 0xFFFDE047.toInt() else SenviaUiChrome.BORDER_TEAL
            linePaint.strokeWidth = 1.4f * d
            canvas.drawRoundRect(rect, 9f * d, 9f * d, linePaint)
            val rk = 3.5f * d
            linePaint.color = if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
            linePaint.strokeWidth = 1.15f * d
            canvas.drawLine(rect.left + 6f * d, rect.top + 1.0f * d, rect.right - 6f * d, rect.top + 1.0f * d, linePaint)
            canvas.drawLine(rect.left + 1.5f * d, rect.top + 1.5f * d, rect.left + 1.5f * d + rk, rect.top + 1.5f * d, linePaint)
            canvas.drawLine(rect.left + 1.5f * d, rect.top + 1.5f * d, rect.left + 1.5f * d, rect.top + 1.5f * d + rk, linePaint)
            canvas.drawLine(rect.right - 1.5f * d, rect.bottom - 1.5f * d, rect.right - 1.5f * d - rk, rect.bottom - 1.5f * d, linePaint)
            canvas.drawLine(rect.right - 1.5f * d, rect.bottom - 1.5f * d, rect.right - 1.5f * d, rect.bottom - 1.5f * d - rk, linePaint)
            badgePaint.color = if (active) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt()
            canvas.drawText(label, rect.centerX() - badgePaint.measureText(label) * 0.5f, rect.centerY() + 4.2f * d * fsHud, badgePaint)
        }

        // Proximity-Driven Summation Math Pill: dynamically reflects what the Steward is currently inside or close to!
        val proxLabel = resolveActiveProximityMathChipLabel()

        if (cleanViewMode) {
            // Truly uncluttered Clean View: hide top telemetry lines, chronometer, and stacked zoom/camera pills.
            // Keep ONLY outer edge N/S/E/W directions, [✦ Clean], movement thumbstick, and the contextual proximity [∑ ...] badge!
            fullScreenBtnRect.setEmpty()
            zoomInBtnRect.setEmpty()
            zoomResetBtnRect.setEmpty()
            zoomOutBtnRect.setEmpty()
            lookDownBtnRect.setEmpty()
            camFramingBtnRect.setEmpty()
            if (proxLabel != null) {
                val pW = max(qMinW, (badgePaint.measureText(proxLabel) + 20f * d).coerceIn(96f * d, w * 0.42f))
                mathExplorerBtnRect.set(w - pW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
                drawMiniHudPill(mathExplorerBtnRect, proxLabel, true)
                curTopY += pillH + 5f * d
            } else {
                mathExplorerBtnRect.setEmpty()
            }
            if (sim.kyotoTeahouse.isStewardNear(sim.steward, 5.0f) || sim.steward.isSittingForTea) {
                val tLbl = if (sim.steward.isSittingForTea) "🍵 Stand Up" else "🍵 Have Tea"
                val tW = max(qMinW, (badgePaint.measureText(tLbl) + 20f * d).coerceIn(96f * d, w * 0.42f))
                teaActionBtnRect.set(w - tW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
                drawMiniHudPill(teaActionBtnRect, tLbl, sim.steward.isSittingForTea)
                curTopY += pillH + 5f * d
            } else {
                teaActionBtnRect.setEmpty()
            }
            SanctuaryStewardshipQuestEngine.ensureLoaded(context)
            val jLbl = "🎒 Journal ${SanctuaryStewardshipQuestEngine.completedQuestCount()}/4 • Craft ${SenviaStewardshipCraftAndScriptorium.completedCraftChapterCount()}/4"
            val jW = max(qMinW, (badgePaint.measureText(jLbl) + 20f * d).coerceIn(112f * d, w * 0.56f))
            stewardshipJournalBtnRect.set(w - jW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
            drawMiniHudPill(stewardshipJournalBtnRect, jLbl, SanctuaryStewardshipQuestEngine.completedQuestCount() > 0 || SenviaStewardshipCraftAndScriptorium.completedCraftChapterCount() > 0)
            val nearAct = SanctuaryStewardshipQuestEngine.findNearestAction(
                sim,
                SenviaNoaaBiomeAndWorldManager.sectorX,
                SenviaNoaaBiomeAndWorldManager.sectorZ,
            )
            activeStewardshipPrompt = nearAct
            if (nearAct != null) {
                val aLbl = nearAct.buttonLabel
                val aW = (badgePaint.measureText(aLbl) + 28f * d).coerceIn(138f * d, w * 0.64f)
                val aH = max(pillH * 1.25f, 34f * d)
                val ax0 = (w - aW) * 0.5f
                val ay0 = h - aH - 18f * d
                stewardshipActionBtnRect.set(ax0, ay0, ax0 + aW, ay0 + aH)
                drawMiniHudPill(stewardshipActionBtnRect, aLbl, true)
            } else {
                stewardshipActionBtnRect.setEmpty()
            }
            if (SenviaEnterableBuildingInteriors.isStewardInside(sim)) {
                val fp = SenviaEnterableBuildingInteriors.computePlacement(sim.fieldRegistry, SenviaNoaaBiomeAndWorldManager.activeBiome)
                val availW = (w - 138f * d).coerceAtLeast(120f * d)
                var indoorLbl = "🏛 Inside: ${fp.title}"
                val maxTextW = (availW - 28f * d).coerceAtLeast(72f * d)
                if (badgePaint.measureText(indoorLbl) > maxTextW) {
                    while (indoorLbl.length > 10 && badgePaint.measureText("$indoorLbl…") > maxTextW) {
                        indoorLbl = indoorLbl.dropLast(1)
                    }
                    indoorLbl = "$indoorLbl…"
                }
                val iW = (badgePaint.measureText(indoorLbl) + 20f * d).coerceAtMost(availW - 12f * d)
                val ix0 = 12f * d
                val iy0 = 32f * d
                drawMiniHudPill(RectF(ix0, iy0, ix0 + iW, iy0 + 21f * d), indoorLbl, true)
            }
            return
        }

        hudPaint.color = SenviaUiChrome.ACCENT_GOLD
        val topHud = if (isOpenGlMode) {
            String.format(
                Locale.US,
                "🎮 GL 3D • %s • %s (%.1fx) • Sun %.0f° • Dew %d • Puddles %d",
                sim.microEcology.currentSeason.shortCode,
                cameraMode.label,
                cameraZoom,
                sim.solarTracker.solarElevationDeg,
                sim.dewAndRainEngine.activeClingingDewCount,
                sim.dewAndRainEngine.activePuddleCellCount,
            )
        } else {
            String.format(
                Locale.US,
                "%s • %s (%.1fx) • %.1fpsi (%.2fkg/m³) • Sun %.0f° • Cloud %.0f%%%s",
                sim.microEcology.currentSeason.shortCode,
                cameraMode.label,
                cameraZoom,
                sim.volumetricCycle.surfacePressurePsi,
                sim.volumetricCycle.meanAirDensityKgM3,
                sim.solarTracker.solarElevationDeg,
                sim.skyClouds.cloudCoverageFraction * 100f,
                if (sim.skyClouds.isPrecipitating) " RAIN" else "",
            )
        }
        canvas.drawText(topHud, 12f * d, 18f * d, hudPaint)

        if (onToggleFullScreenRequested != null) {
            val pillW = max(qMinW, 112f * d)
            fullScreenBtnRect.set(w - pillW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
            drawMiniHudPill(fullScreenBtnRect, if (isFullScreenActive) "Exit Full" else "Full Screen", isFullScreenActive)
            curTopY += pillH + 5f * d
        } else {
            fullScreenBtnRect.setEmpty()
        }

        val zBtnW = max(qMinW, 104f * d)
        zoomInBtnRect.set(w - zBtnW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
        drawMiniHudPill(zoomInBtnRect, "Zoom +", cameraZoom > 1.15f)
        curTopY += pillH + 4f * d
        zoomResetBtnRect.set(w - zBtnW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
        drawMiniHudPill(zoomResetBtnRect, String.format(Locale.US, "%.1fx", cameraZoom), abs(cameraZoom - 1.0f) > 0.1f)
        curTopY += pillH + 4f * d
        zoomOutBtnRect.set(w - zBtnW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
        drawMiniHudPill(zoomOutBtnRect, "Zoom -", cameraZoom < 0.92f)
        curTopY += pillH + 4f * d
        val lookingDown = (cameraMode == GroveCameraMode.THIRD_PERSON && sim.thirdPersonRig.pitchRad > 0.85f) ||
            (cameraMode == GroveCameraMode.FREE_ORBIT && orbitPitchRad > 0.95f)
        lookDownBtnRect.set(w - zBtnW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
        drawMiniHudPill(lookDownBtnRect, if (lookingDown) "Level Eye" else "Look Down", lookingDown)
        curTopY += pillH + 4f * d
        if (cameraMode == GroveCameraMode.THIRD_PERSON) {
            val orbited = abs(sim.thirdPersonRig.yawOffsetRad) > 0.18f
            val camLbl = if (orbited) "Recenter" else when (sim.thirdPersonRig.framingPreset) {
                ThirdPersonFramingPreset.OVER_SHOULDER -> "Shoulder"
                ThirdPersonFramingPreset.CLOSE_EXPLORER -> "Close 3P"
                ThirdPersonFramingPreset.WIDE_VISTA -> "Wide 3P"
            }
            camFramingBtnRect.set(w - zBtnW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
            drawMiniHudPill(camFramingBtnRect, camLbl, orbited || sim.thirdPersonRig.framingPreset != ThirdPersonFramingPreset.OVER_SHOULDER)
            curTopY += pillH + 4f * d
        } else {
            camFramingBtnRect.setEmpty()
        }
        val mathChipTxt = proxLabel ?: "∑ Math"
        val mathPillW = (badgePaint.measureText(mathChipTxt) + 18f * d).coerceAtLeast(zBtnW)
        mathExplorerBtnRect.set(w - mathPillW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
        drawMiniHudPill(mathExplorerBtnRect, mathChipTxt, proxLabel != null)
        curTopY += pillH + 4f * d
        if (sim.kyotoTeahouse.isStewardNear(sim.steward, 5.0f) || sim.steward.isSittingForTea) {
            val tLbl = if (sim.steward.isSittingForTea) "🍵 Stand Up" else "🍵 Have Tea"
            val tW = (badgePaint.measureText(tLbl) + 18f * d).coerceAtLeast(zBtnW)
            teaActionBtnRect.set(w - tW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
            drawMiniHudPill(teaActionBtnRect, tLbl, sim.steward.isSittingForTea)
            curTopY += pillH + 4f * d
        } else {
            teaActionBtnRect.setEmpty()
        }
        // Sierra-Style Steward Field Journal & Contextual Real-Tool Action Prompt!
        SanctuaryStewardshipQuestEngine.ensureLoaded(context)
        val jLbl = "🎒 Journal ${SanctuaryStewardshipQuestEngine.completedQuestCount()}/4 • Craft ${SenviaStewardshipCraftAndScriptorium.completedCraftChapterCount()}/4"
        val jW = (badgePaint.measureText(jLbl) + 18f * d).coerceAtLeast(zBtnW)
        stewardshipJournalBtnRect.set(w - jW - 10f * d, curTopY, w - 10f * d, curTopY + pillH)
        drawMiniHudPill(stewardshipJournalBtnRect, jLbl, SanctuaryStewardshipQuestEngine.completedQuestCount() > 0 || SenviaStewardshipCraftAndScriptorium.completedCraftChapterCount() > 0)
        curTopY += pillH + 4f * d

        val nearAct = SanctuaryStewardshipQuestEngine.findNearestAction(
            sim,
            SenviaNoaaBiomeAndWorldManager.sectorX,
            SenviaNoaaBiomeAndWorldManager.sectorZ,
        )
        activeStewardshipPrompt = nearAct
        if (nearAct != null) {
            val aLbl = nearAct.buttonLabel
            val aW = (badgePaint.measureText(aLbl) + 28f * d).coerceIn(138f * d, w * 0.64f)
            val aH = max(pillH * 1.25f, 34f * d)
            val ax0 = (w - aW) * 0.5f
            val ay0 = h - aH - 18f * d
            stewardshipActionBtnRect.set(ax0, ay0, ax0 + aW, ay0 + aH)
            drawMiniHudPill(stewardshipActionBtnRect, aLbl, true)
        } else {
            stewardshipActionBtnRect.setEmpty()
        }

        val distSalishDock = hypot(sim.steward.x - sim.fieldRegistry.worldExtentX() * 0.50f, sim.steward.z - (sim.fieldRegistry.worldExtentZ() - 1.5f))
        if (SenviaNoaaBiomeAndWorldManager.activeBiome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW && distSalishDock < 4.5f) {
            val bLbl = "⛵ Board Salish Boat"
            val bW = (badgePaint.measureText(bLbl) + 20f * d).coerceAtLeast(w * 0.25f)
            sailBoatBtnRect.set(w - bW - 10f * d, curTopY, w - 10f * d, curTopY + pillH * 1.15f)
            drawMiniHudPill(sailBoatBtnRect, bLbl, true)
        } else {
            sailBoatBtnRect.setEmpty()
        }

        hudPaint.color = SenviaUiChrome.PRIMARY_CYAN
        val pondMc = sim.ecologySolver.microclimates.firstOrNull { it.zoneId == "POND_HOLLOW" }
        val clearMc = sim.ecologySolver.microclimates.firstOrNull { it.zoneId == "SUNLIT_CLEARING" }
        val subHud = if (isOpenGlMode) {
            "${anatomyDisplayMode.label} • ${sim.integralCalculusHub.formatCompactCalculusReadout()}"
        } else if (pondMc != null && clearMc != null) {
            String.format(
                Locale.US,
                "Pond %.1f°C/%.0f%%RH vs Clearing %.1f°C/%.0f%%RH • %s",
                pondMc.airTempC, pondMc.relHumidityPct,
                clearMc.airTempC, clearMc.relHumidityPct,
                sim.wildlifePostures.formatWildlifePostureSummary(sim.animalGraphs),
            )
        } else {
            "Coupled 6-Field Registry Active"
        }
        canvas.drawText(subHud, 12f * d, 33f * d, hudPaint)
        if (!cleanViewMode && SenviaEnterableBuildingInteriors.isStewardInside(sim)) {
            val fp = SenviaEnterableBuildingInteriors.computePlacement(sim.fieldRegistry, SenviaNoaaBiomeAndWorldManager.activeBiome)
            val indoorLbl = "🏛 Inside: ${fp.title} • ${fp.interiorNote}"
            val iW = (badgePaint.measureText(indoorLbl) + 24f * d).coerceAtMost(w - 24f * d)
            val ix0 = (w - iW) * 0.5f
            val iy0 = 40f * d
            cleanViewBtnRect.let {
                val r = RectF(ix0, iy0, ix0 + iW, iy0 + 22f * d)
                drawMiniHudPill(r, indoorLbl, true)
            }
        }

        // Compact Back-Carried Material & Shed Deposit HUD Pill (shown when carrying Wood/Stone or Shed has stock)
        val cWood = SanctuaryStewardshipQuestEngine.carriedWoodLogs
        val cStone = SanctuaryStewardshipQuestEngine.carriedCutStones
        val shedWood = SanctuaryStewardshipQuestEngine.shedStoredWoodLogs
        if (!cleanViewMode && (cWood > 0 || cStone > 0 || shedWood > 0)) {
            val matTxt = buildString {
                append("🎒 Back Pack: ")
                append("🪵 ").append(cWood)
                append("  🪨 ").append(cStone)
                if (shedWood > 0) append("  | 🏠 Shed: ").append(shedWood)
            }
            val mw = badgePaint.measureText(matTxt) + 18f * d
            val mx0 = 12f * d
            val my0 = 40f * d
            val my1 = my0 + 20f * d
            fillPaint.shader = null
            fillPaint.color = 0xCC071A22.toInt()
            frameRect.set(mx0, my0, mx0 + mw, my1)
            canvas.drawRoundRect(frameRect, 10f * d, 10f * d, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = 1.15f * d
            linePaint.color = if (cWood > 0 || cStone > 0) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(frameRect, 10f * d, 10f * d, linePaint)
            badgePaint.color = if (cWood > 0 || cStone > 0) 0xFFFEF08A.toInt() else SenviaUiChrome.TEXT_ICE
            canvas.drawText(matTxt, mx0 + 9f * d, my0 + 13.5f * d, badgePaint)
        }

        sim.solarTracker.chronometer.drawSolarChronometerCompassHud(
            canvas = canvas,
            fog = sim.fogEngine,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
            textPaint = badgePaint,
        )
    }

    private fun drawCompassRoseAndZoneBannerHud(canvas: Canvas, w: Float, h: Float, d: Float) {
        // 4 Viewport Edge Cardinal Direction Badges (`N`, `S`, `E`, `W`) always clear of HUD & pill controls
        drawViewportEdgeCardinalDirections(canvas, w, h, d)

        if (cleanViewMode) return

        // 3D Sanctuary Compass Rose (shown only in detailed HUD view; Clean View uses pure outer N/S/E/W edges)
        run {
            val compR = 17f * d
            val compCx = (cleanViewBtnRect.left - compR - 12f * d).coerceAtLeast(w * 0.55f)
            val compCy = 10f * d + compR
            val viewHeading = currentWorldCameraAzimuthRad()
            val northAngle = -PI.toFloat() * 0.5f - viewHeading - PI.toFloat() * 0.5f
            fillPaint.shader = null
            fillPaint.color = 0xBB071920.toInt()
            canvas.drawCircle(compCx, compCy, compR, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = SenviaUiChrome.BORDER_TEAL
            linePaint.strokeWidth = 1.3f * d
            canvas.drawCircle(compCx, compCy, compR, linePaint)

            val nx = cos(northAngle)
            val ny = sin(northAngle)
            linePaint.strokeCap = Paint.Cap.ROUND
            linePaint.strokeWidth = 2.2f * d
            linePaint.color = 0xFFEF4444.toInt()
            canvas.drawLine(compCx, compCy, compCx + nx * compR * 0.72f, compCy + ny * compR * 0.72f, linePaint)
            linePaint.color = 0xFF94A3B8.toInt()
            canvas.drawLine(compCx, compCy, compCx - nx * compR * 0.58f, compCy - ny * compR * 0.58f, linePaint)
            linePaint.strokeCap = Paint.Cap.BUTT

            badgePaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText("N", compCx + nx * compR * 0.82f - 3.5f * d, compCy + ny * compR * 0.82f + 3.2f * d, badgePaint)
            val hdgDeg = (((Math.toDegrees((viewHeading + PI * 0.5)).toInt()) % 360) + 360) % 360
            badgePaint.color = SenviaUiChrome.TEXT_ICE
            canvas.drawText(String.format(Locale.US, "%03d°", hdgDeg), compCx - 11f * d, compCy + compR + 10f * d, badgePaint)
        }

        // Animated Sanctuary Zone Discovery Banner when Steward steps into a named ecological zone
        if (zoneBannerRemainingSec > 0.01f && activeZoneName.isNotEmpty()) {
            val fadeIn = ((3.8f - zoneBannerRemainingSec) / 0.45f).coerceIn(0f, 1f)
            val fadeOut = (zoneBannerRemainingSec / 0.65f).coerceIn(0f, 1f)
            val alphaFrac = min(fadeIn, fadeOut)
            val bgA = (alphaFrac * 205f).toInt().coerceIn(0, 220)
            val txtA = (alphaFrac * 255f).toInt().coerceIn(0, 255)
            val bannerText = "✦ $activeZoneName ✦"
            val textW = hudPaint.measureText(bannerText)
            val bx0 = (w - textW) * 0.5f - 16f * d
            val bx1 = (w + textW) * 0.5f + 16f * d
            val by0 = 44f * d
            val by1 = by0 + 24f * d
            fillPaint.shader = null
            fillPaint.color = (bgA shl 24) or 0x091C22
            frameRect.set(bx0, by0, bx1, by1)
            canvas.drawRoundRect(frameRect, 12f * d, 12f * d, fillPaint)
            linePaint.color = (bgA shl 24) or (SenviaUiChrome.ACCENT_GOLD and 0x00FFFFFF)
            linePaint.strokeWidth = 1.15f * d
            canvas.drawRoundRect(frameRect, 12f * d, 12f * d, linePaint)
            hudPaint.color = (txtA shl 24) or (SenviaUiChrome.ACCENT_GOLD and 0x00FFFFFF)
            canvas.drawText(bannerText, (w - textW) * 0.5f, by0 + 15.5f * d, hudPaint)
        }

        // Sector Transition Toast Banner, Stone Grove Library Prompt & Live Same-Species / Interspecies Dialogue Ticker!
        if (SenviaNoaaBiomeAndWorldManager.lastTransitionBannerAgeSec < 4.5f) {
            badgePaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText(SenviaNoaaBiomeAndWorldManager.lastTransitionBanner, 14f * d, h - 18f * d, badgePaint)
        } else if (sim.stoneGroveLibrary.isStewardAtEntrance(sim.steward)) {
            badgePaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText("🏛 At The Stone Grove Library — Open ⚙ Options & Tools → Stone Grove Library", 14f * d, h - 18f * d, badgePaint)
        }
        // Draw crisp Area Interaction Indicator Arrow in Software mode as well
        val hudExtX = sim.fieldRegistry.worldExtentX()
        val hudExtY = sim.fieldRegistry.worldExtentY()
        val hudExtZ = sim.fieldRegistry.worldExtentZ()
        // Subtle proximity horizon guidance pill when approaching an open-world biome gateway or Salish Pier
        run {
            val sx = SenviaNoaaBiomeAndWorldManager.sectorX
            val sz = SenviaNoaaBiomeAndWorldManager.sectorZ
            val activeBiome = SenviaNoaaBiomeAndWorldManager.activeBiome
            var nearestDist = 8.5f
            var pillText = ""
            val gXZ = FloatArray(2)
            val dirArrows = arrayOf("↑ NORTH", "→ EAST", "↓ SOUTH", "← WEST")
            for (dir in 0 until 4) {
                if (GroveOpenWorldGatewaysAndBorders.isGatewayActive(activeBiome, dir)) {
                    GroveOpenWorldGatewaysAndBorders.gatewayCenterXZ(dir, hudExtX, hudExtZ, gXZ)
                    val dist = hypot(gXZ[0] - sim.steward.x, gXZ[1] - sim.steward.z)
                    if (dist < nearestDist) {
                        nearestDist = dist
                        val nb = SenviaNoaaBiomeAndWorldManager.deterministicSectorBiome(
                            sx + GroveOpenWorldGatewaysAndBorders.DIR_DX[dir],
                            sz + GroveOpenWorldGatewaysAndBorders.DIR_DZ[dir],
                        )
                        pillText = String.format(Locale.US, "%s GATEWAY • %s (%.1fm)", dirArrows[dir], nb.title, dist)
                    }
                }
            }
            if (sx == 0 && sz == 1) {
                val pierDist = hypot(hudExtX * 0.50f - sim.steward.x, (hudExtZ - 0.8f) - sim.steward.z)
                if (pierDist < nearestDist) {
                    pillText = String.format(Locale.US, "↓ SALISH PIER • Board RV Salish Skipper (%.1fm)", pierDist)
                }
            }
            if (pillText.isNotEmpty()) {
                val tw = hudPaint.measureText(pillText)
                val px0 = (w - tw) * 0.5f - 14f * d
                val px1 = (w + tw) * 0.5f + 14f * d
                val py0 = if (zoneBannerRemainingSec > 0.01f && activeZoneName.isNotEmpty()) 72f * d else 44f * d
                val py1 = py0 + 22f * d
                fillPaint.shader = null
                fillPaint.color = 0xC8071920.toInt()
                frameRect.set(px0, py0, px1, py1)
                canvas.drawRoundRect(frameRect, 11f * d, 11f * d, fillPaint)
                linePaint.color = 0xCC38BDF8.toInt()
                linePaint.strokeWidth = 1.0f * d
                canvas.drawRoundRect(frameRect, 11f * d, 11f * d, linePaint)
                hudPaint.color = 0xFFE0F2FE.toInt()
                canvas.drawText(pillText, (w - tw) * 0.5f, py0 + 14.5f * d, hudPaint)
            }
        }
        SanctuaryInteractiveWorldDirector.drawAreaInteractionIndicatorArrow(
            canvas = canvas,
            sim = sim,
            w = w,
            h = h,
            cleanViewMode = cleanViewMode,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, hudExtX, hudExtY, hudExtZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
        )
    }

    private fun drawAnimalSocialInteractionCues(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val activeBiomeCue = SenviaNoaaBiomeAndWorldManager.activeBiome
        var cuesDrawn = 0
        for (ag in sim.animalGraphs) {
            if (cuesDrawn >= 4) break
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeCue)) continue
            val st = sim.wildlifePostures.stateFor(ag.animalId)
            if (st.interactionActiveSec <= 0.05f || st.interactionPartnerName.isEmpty() || st.interactionVerb.isEmpty()) continue
            val yA = ag.rootY + ag.airborneAltitudeM + ag.effectiveShoulderHeightM() * 1.45f
            projectWorld(ag.rootX, yA, ag.rootZ, w, h, extX, extY, extZ, projOut)
            projectWorld(st.interactionPartnerX, st.interactionPartnerY + 0.45f, st.interactionPartnerZ, w, h, extX, extY, extZ, projOut2)
            if (projOut[3] <= 0.35f || projOut[0] !in 20f..(w - 20f) || projOut[1] !in 38f..(h - 50f)) continue
            val cueCol = if (st.isSameSpeciesInteraction) 0xCC34D399.toInt() else 0xCCFBBF24.toInt()
            if (projOut2[3] > 0.35f && projOut2[0] in -40f..(w + 40f) && projOut2[1] in -40f..(h + 40f)) {
                linePaint.strokeWidth = 1.2f * d
                linePaint.color = cueCol
                canvas.drawLine(projOut[0], projOut[1], projOut2[0], projOut2[1], linePaint)
            }
            val label = "${ag.displayName} → ${st.interactionPartnerName}: ${st.interactionVerb}"
            val tw = badgePaint.measureText(label)
            val lx = (projOut[0] - tw * 0.5f).coerceIn(10f * d, (w - tw - 10f * d).coerceAtLeast(10f * d))
            val ly = (projOut[1] - 14f * d).coerceIn(48f * d, h - 32f * d)
            fillPaint.shader = null
            fillPaint.color = 0xAA061820.toInt()
            frameRect.set(lx - 5f * d, ly - 10f * d, lx + tw + 5f * d, ly + 4f * d)
            canvas.drawRoundRect(frameRect, 6f * d, 6f * d, fillPaint)
            badgePaint.color = cueCol
            canvas.drawText(label, lx, ly, badgePaint)
            cuesDrawn++
        }
    }

    private fun drawTopographyPondAndFieldOverlay(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
        camLookX: Float,
        camLookZ: Float,
    ) {
        val reg = sim.fieldRegistry
        val mipEnabled = sim.resolutionHierarchy.mipFilteringEnabled
        GroveBotanicalAndTopographyArtist.drawContinuousTopographyMesh(
            canvas = canvas,
            reg = reg,
            solar = sim.solarTracker,
            fieldOverlayMode = fieldOverlayMode,
            cameraMode = cameraMode,
            cameraZoom = cameraZoom,
            mipEnabled = mipEnabled,
            simTimeSec = sim.solver.simTimeSec,
            projectFn = { wx, wy, wz, outArr ->
                projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr)
            },
            p00 = projOut,
            p10 = projCorner10,
            p11 = projCorner11,
            p01 = projCorner01,
            fieldColorFn = { gx, gz, alpha -> computeCellFieldColor(reg, gx, gz, alpha) },
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
            wScreen = w,
            hScreen = h,
            camLookX = camLookX,
            camLookZ = camLookZ,
            thirdPersonRig = sim.thirdPersonRig,
            pondWaves = sim.pondWaveforms,
            ambientExposure = sim.skyClouds.evaluateAmbientExposureScale(sim.solarTracker),
            directSunScale = sim.skyClouds.evaluateDirectSolarBeamScale(sim.solarTracker),
            sky = sim.skyClouds,
            cameraPitchRad = if (cameraMode == GroveCameraMode.THIRD_PERSON) sim.thirdPersonRig.pitchRad else orbitPitchRad,
        )
        if (!cleanViewMode && cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            for (mc in sim.ecologySolver.microclimates) {
                projectWorld(mc.centerX, 0.5f, mc.centerZ, w, h, extX, extY, extZ, projOut)
                if (projOut[3] > 0f) {
                    badgePaint.color = 0xDDFFF3D1.toInt()
                    val tag = String.format(Locale.US, "%s %.1f°C", mc.zoneId.take(6), mc.airTempC)
                    canvas.drawText(tag, projOut[0] - 22f * d, projOut[1], badgePaint)
                }
            }
        }
    }

    private fun drawPondSolarGlitterAndShoreFoam(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val reg = sim.fieldRegistry
        val tSec = sim.solver.simTimeSec
        val isDay = sim.solarTracker.sunAboveHorizon
        fillPaint.shader = null
        val step = 2
        for (gz in 1 until reg.sizeZ - 1 step step) {
            for (gx in 1 until reg.sizeX - 1 step step) {
                val i2 = reg.idx2D(gx, gz)
                val wd = reg.waterDepthM[i2]
                if (wd <= 0.02f) continue
                val wx = (gx + 0.5f) * reg.cellSizeX
                val wz = (gz + 0.5f) * reg.cellSizeZ
                val wy = reg.terrainElevationM[i2] + wd + 0.02f
                projectWorld(wx, wy, wz, w, h, extX, extY, extZ, projOut)
                if (projOut[3] <= 0.5f || projOut[0] !in 4f..(w - 4f) || projOut[1] !in 4f..(h - 4f)) continue

                val wVx = reg.waterVelX[i2]
                val wVz = reg.waterVelZ[i2]
                val flowSpd = sqrt(wVx * wVx + wVz * wVz)
                val shimmer = sin(tSec * (4.2f + flowSpd * 3.1f) + (gx - wVx * tSec * 1.3f) * 1.9f + (gz - wVz * tSec * 1.3f) * 2.3f)
                if (wd > 0.08f && (shimmer > 0.55f || flowSpd > 0.12f)) {
                    val alpha = (((shimmer.coerceAtLeast(0.18f)) / 0.88f) * (if (isDay) 180f else 92f)).toInt().coerceIn(20, 190)
                    val gR = (1.6f * d * (projOut[2] / 26f).coerceIn(0.6f, 1.9f))
                    fillPaint.color = if (isDay) Color.argb(alpha, 255, 248, 214) else Color.argb(alpha, 168, 218, 255)
                    canvas.drawCircle(projOut[0], projOut[1], gR, fillPaint)
                    linePaint.strokeWidth = 0.9f * d
                    linePaint.color = fillPaint.color
                    val riffleX = if (flowSpd > 0.08f) (wVx / flowSpd) * gR * 3.2f else gR * 2.1f
                    canvas.drawLine(projOut[0] - riffleX, projOut[1], projOut[0] + riffleX, projOut[1], linePaint)
                } else if (wd in 0.02f..0.11f) {
                    val foamA = (48 + (shimmer * 24f)).toInt().coerceIn(22, 82)
                    fillPaint.color = Color.argb(foamA, 212, 244, 252)
                    canvas.drawCircle(projOut[0], projOut[1], 1.8f * d, fillPaint)
                }
            }
        }
    }
    private fun computeCellFieldColor(reg: GroveFieldRegistry, x: Int, z: Int, alpha: Int): Int {
        val i2 = reg.idx2D(x, z)
        val hw = reg.waterDepthM[i2]
        val surfY = reg.terrainElevationM[i2] + hw
        val ay = ((surfY + 0.95f) / reg.cellSizeY).toInt().coerceIn(1, reg.sizeY - 2)
        val i3 = reg.idx3D(x, ay, z)

        return when (fieldOverlayMode) {
            GroveFieldOverlayMode.NONE -> {
                if (hw > 0.015f) Color.argb(alpha, 24, 118, 168)
                else {
                    val elevNorm = (reg.terrainElevationM[i2] / 1.5f).coerceIn(0f, 1f)
                    Color.argb(alpha, (26 + 48 * elevNorm).toInt(), (58 + 34 * (1f - elevNorm)).toInt(), (42 + 25 * elevNorm).toInt())
                }
            }
            GroveFieldOverlayMode.MICROCLIMATE_TH -> {
                if (hw > 0.02f) {
                    Color.argb(alpha, 32, 148, 210)
                } else {
                    val tNorm = ((reg.tempAirC[i3] - (sim.solver.ambientTemperature - 1.2f)) / 3.8f).coerceIn(0f, 1f)
                    val rhNorm = reg.relHumidity[i3].coerceIn(0f, 1f)
                    val r = (36 + 210 * tNorm).toInt().coerceIn(0, 255)
                    val g = (95 + 85 * rhNorm - 25 * tNorm).toInt().coerceIn(0, 255)
                    val b = (75 + 165 * rhNorm * (1f - 0.6f * tNorm)).toInt().coerceIn(0, 255)
                    Color.argb(alpha, r, g, b)
                }
            }
            GroveFieldOverlayMode.SOLAR_SHADOW -> {
                val sunFrac = (1.0f - reg.canopyShadow2D[i2]).coerceIn(0f, 1f)
                val r = (22 + 225 * sunFrac).toInt()
                val g = (38 + 185 * sunFrac).toInt()
                val b = (68 + 45 * (1f - sunFrac)).toInt()
                Color.argb(alpha, r, g, b)
            }
            GroveFieldOverlayMode.SOIL_MOISTURE -> {
                val wSoil = reg.soilMoistureW[reg.idxSoil(x, 0, z)].coerceIn(0f, 1f)
                val r = (128 * (1f - wSoil) + 20).toInt()
                val g = (96 * (1f - wSoil) + 145 * wSoil).toInt()
                val b = (55 * (1f - wSoil) + 235 * wSoil).toInt()
                Color.argb(alpha, r, g, b)
            }
            GroveFieldOverlayMode.POROUS_CANOPY -> {
                var colLad = 0f
                for (ky in 1 until reg.sizeY - 1) {
                    colLad = max(colLad, reg.leafAreaDensity[reg.idx3D(x, ky, z)])
                }
                val lNorm = (colLad / 1.8f).coerceIn(0f, 1f)
                Color.argb(alpha, (24 + 95 * lNorm).toInt(), (42 + 190 * lNorm).toInt(), (48 + 65 * lNorm).toInt())
            }
            GroveFieldOverlayMode.SOIL_FOOTFALL -> {
                val fNorm = (reg.soilFootfallCompactionPa[i2] / 65000f).coerceIn(0f, 1f)
                Color.argb(alpha, (35 + 215 * fNorm).toInt(), (58 + 115 * fNorm).toInt(), (64 + 30 * (1f - fNorm)).toInt())
            }
            GroveFieldOverlayMode.RHP_MULTIRES_EF -> {
                val efNorm = (reg.thermoFluidColumnMaxError2D[i2] / 2.2f).coerceIn(0f, 1f)
                Color.argb(alpha, (28 + 225 * efNorm).toInt(), (45 + 150 * (1f - abs(efNorm - 0.5f) * 1.6f)).toInt().coerceIn(0, 255), (195 * (1f - efNorm) + 40).toInt())
            }
        }
    }

    private fun pushDepthSlot(slotCount: Int, kind: Int, index: Int, depthM: Float): Int {
        if (slotCount >= depthSortPool.size) return slotCount
        val s = depthSortPool[slotCount]
        s.kind = kind
        s.index = index
        s.camDepthM = depthM
        return slotCount + 1
    }

    private fun drawDepthSorted3DEntities(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        projW = w; projH = h; projExtX = extX; projExtY = extY; projExtZ = extZ
        val isTp = (cameraMode == GroveCameraMode.THIRD_PERSON)
        var slotCount = 0
        val boulders = sim.volumetricCycle.basaltBoulders
        for (i in boulders.indices) {
            val b = boulders[i]
            val by = sim.fieldRegistry.terrainHeightAt(b.x, b.z) + b.radiusY * 0.45f
            slotCount = pushDepthSlot(slotCount, 0, i, cameraDepthWorld(b.x, by, b.z, extX, extY, extZ))
        }
        for (i in sim.sanctuaryArtifacts.indices) {
            val art = sim.sanctuaryArtifacts[i]
            if (art.id == "reflecting_pond_basin") continue
            slotCount = pushDepthSlot(slotCount, 1, i, cameraDepthWorld(art.x, art.y + 0.30f, art.z, extX, extY, extZ))
        }
        if (showCanopyTrees) {
            for (i in sim.treeEntities.indices) {
                val te = sim.treeEntities[i]
                val ty = sim.fieldRegistry.terrainHeightAt(te.baseX, te.baseZ) + 0.85f
                if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(te.baseX, ty + 1.4f, te.baseZ, 4.5f, nearM = -3.5f, farM = 120f)) continue
                slotCount = pushDepthSlot(slotCount, 2, i, cameraDepthWorld(te.baseX, ty, te.baseZ, extX, extY, extZ))
            }
        }
        val activeBiomeView = SenviaNoaaBiomeAndWorldManager.activeBiome
        for (i in sim.animalGraphs.indices) {
            val ag = sim.animalGraphs[i]
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeView)) continue
            slotCount = pushDepthSlot(slotCount, 3, i, cameraDepthWorld(ag.rootX, ag.rootY + ag.airborneAltitudeM + 0.25f, ag.rootZ, extX, extY, extZ))
        }
        val bushes = sim.floraAndCollisions.woodlandBushes
        for (i in bushes.indices) {
            val bush = bushes[i]
            val by = sim.fieldRegistry.terrainHeightAt(bush.x, bush.z) + bush.heightM * 0.45f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(bush.x, by, bush.z, 1.8f, nearM = -3.5f, farM = 90f)) continue
            slotCount = pushDepthSlot(slotCount, 6, i, cameraDepthWorld(bush.x, by, bush.z, extX, extY, extZ))
        }
        // Walkable 3D Architectural Sanctuary Pavilion + Out-of-Bounds Open-World Terrain Skirts
        GroveOpenWorldGatewaysAndBorders.drawTerrainSkirtsSw(
            canvas = canvas,
            sim = sim,
            cameraMode = cameraMode,
            projector = activeProjector,
            fillPaint = fillPaint,
        )
        val sanct = sim.sanctuaryArchitecture
        sim.sanctuaryArchitecture.drawSteppedPlinthMosaicAndGardenPath(
            canvas = canvas,
            reg = sim.fieldRegistry,
            solar = sim.solarTracker,
            d = d,
            projector = activeProjector,
            fillPaint = fillPaint,
            linePaint = linePaint,
            hasLibrary = sim.stoneGroveLibrary.presentInSector,
            libX = sim.stoneGroveLibrary.centerX,
            libZ = sim.stoneGroveLibrary.centerZ,
            hasTeahouse = sim.kyotoTeahouse.presentInSector,
            teaX = sim.kyotoTeahouse.centerX,
            teaZ = sim.kyotoTeahouse.centerZ,
            badgePaint = badgePaint,
            cleanViewMode = cleanViewMode,
        )
        for (pIdx in 0 until GroveSanctuaryArchitecture.PILLAR_COUNT) {
            val px = sanct.pillarWorldX[pIdx]
            val pz = sanct.pillarWorldZ[pIdx]
            slotCount = pushDepthSlot(slotCount, 8, pIdx, cameraDepthWorld(px, sanct.baseGroundY + 1.45f, pz, extX, extY, extZ))
        }
        slotCount = pushDepthSlot(slotCount, 9, 0, cameraDepthWorld(sanct.centerX, sanct.baseGroundY + 0.85f, sanct.centerZ, extX, extY, extZ))
        slotCount = pushDepthSlot(slotCount, 10, 0, cameraDepthWorld(sanct.centerX, sanct.baseGroundY + 3.15f, sanct.centerZ, extX, extY, extZ) + 0.35f)
        if (sim.stoneGroveLibrary.presentInSector) {
            val lib = sim.stoneGroveLibrary
            slotCount = pushDepthSlot(slotCount, 14, 0, cameraDepthWorld(lib.centerX, lib.baseGroundY + 1.5f, lib.centerZ, extX, extY, extZ))
        }
        if (sim.kyotoTeahouse.presentInSector) {
            val tea = sim.kyotoTeahouse
            slotCount = pushDepthSlot(slotCount, 17, 0, cameraDepthWorld(tea.centerX, tea.baseGroundY + 1.4f, tea.centerZ, extX, extY, extZ))
        }
        for (pIdx in 0 until 116) {
            if (SenviaNoaaBiomeAndWorldManager.perimeterTreeWorldCoords(pIdx, extX, extZ, perimXZ)) {
                val py = sim.fieldRegistry.terrainHeightAt(perimXZ[0], perimXZ[1]) + 1.2f
                if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(perimXZ[0], py + 1.5f, perimXZ[1], 3.8f, nearM = -3.5f, farM = 135f)) continue
                slotCount = pushDepthSlot(slotCount, 16, pIdx, cameraDepthWorld(perimXZ[0], py, perimXZ[1], extX, extY, extZ))
            }
        }
        for (dir in 0 until 4) {
            if (!GroveOpenWorldGatewaysAndBorders.isGatewayActive(activeBiomeView, dir)) continue
            GroveOpenWorldGatewaysAndBorders.gatewayCenterXZ(dir, extX, extZ, perimXZ)
            val gy = sim.fieldRegistry.terrainHeightAt(perimXZ[0].coerceIn(0.2f, extX - 0.2f), perimXZ[1].coerceIn(0.2f, extZ - 0.2f)) + 1.6f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(perimXZ[0], gy, perimXZ[1], 5.5f, nearM = -3.5f, farM = 135f)) continue
            slotCount = pushDepthSlot(slotCount, 24, dir, cameraDepthWorld(perimXZ[0], gy, perimXZ[1], extX, extY, extZ))
        }
        for (rSlot in 0 until GroveOpenWorldGatewaysAndBorders.EDGE_ROCK_SLOTS) {
            if (!GroveOpenWorldGatewaysAndBorders.edgeRockClusterCoords(rSlot, extX, extZ, SenviaNoaaBiomeAndWorldManager.sectorSeed, perimXZ)) continue
            val ry = sim.fieldRegistry.terrainHeightAt(perimXZ[0], perimXZ[1]) + 1.0f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(perimXZ[0], ry, perimXZ[1], 3.2f, nearM = -3.5f, farM = 135f)) continue
            slotCount = pushDepthSlot(slotCount, 25, rSlot, cameraDepthWorld(perimXZ[0], ry, perimXZ[1], extX, extY, extZ))
        }
        for (bIdx in sim.microEcology.fallenBranches.indices) {
            val fb = sim.microEcology.fallenBranches[bIdx]
            val bx = (fb.x0 + fb.x1) * 0.5f; val by = (fb.y0 + fb.y1) * 0.5f; val bz = (fb.z0 + fb.z1) * 0.5f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(bx, by, bz, 1.8f, nearM = -3.5f, farM = 75f)) continue
            slotCount = pushDepthSlot(slotCount, 18, bIdx, cameraDepthWorld(bx, by, bz, extX, extY, extZ))
        }
        for (mIdx in sim.microEcology.mushroomColonies.indices) {
            val mc = sim.microEcology.mushroomColonies[mIdx]
            val my = sim.fieldRegistry.terrainHeightAt(mc.centerX, mc.centerZ) + 0.08f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(mc.centerX, my, mc.centerZ, 1.8f, nearM = -3.5f, farM = 65f)) continue
            slotCount = pushDepthSlot(slotCount, 19, mIdx, cameraDepthWorld(mc.centerX, my, mc.centerZ, extX, extY, extZ))
        }
        for (rIdx in sim.microEcology.wildRoses.indices) {
            val rs = sim.microEcology.wildRoses[rIdx]
            val ry = sim.fieldRegistry.terrainHeightAt(rs.x, rs.z) + 0.42f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(rs.x, ry, rs.z, 1.8f, nearM = -3.5f, farM = 65f)) continue
            slotCount = pushDepthSlot(slotCount, 20, rIdx, cameraDepthWorld(rs.x, ry, rs.z, extX, extY, extZ))
        }
        if (showActiveSprites) {
            val spStride = if (sim.resolutionHierarchy.decorativeParticleScale < 0.5f) 2 else 1
            val wsList = sim.activeSprites.worldSprites
            for (sIdx in wsList.indices step spStride) {
                val sp = wsList[sIdx]
                slotCount = pushDepthSlot(slotCount, 21, sIdx, cameraDepthWorld(sp.x, sp.y, sp.z, extX, extY, extZ))
            }
        }
        val biomeAnchorX = if (activeBiomeView == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) 0.2f else extX * 0.5f
        val biomeAnchorZ = if (activeBiomeView == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID) -4.8f else extZ * 0.24f
        slotCount = pushDepthSlot(slotCount, 22, 0, cameraDepthWorld(biomeAnchorX, 1.5f, biomeAnchorZ, extX, extY, extZ))
        val shelters = sim.floraAndCollisions.faunaShelters
        for (shIdx in shelters.indices) {
            val sh = shelters[shIdx]
            val shy = sim.fieldRegistry.terrainHeightAt(sh.x, sh.z) + 0.18f
            slotCount = pushDepthSlot(slotCount, 23, shIdx, cameraDepthWorld(sh.x, shy, sh.z, extX, extY, extZ))
        }
        val customProps = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactiveProps
        for (pIdx in customProps.indices) {
            val pr = customProps[pIdx]
            slotCount = pushDepthSlot(slotCount, 15, pIdx, cameraDepthWorld(pr.worldX, pr.worldY + pr.scaleMeters * 0.5f, pr.worldZ, extX, extY, extZ))
        }

        val ferns = sim.logarithmicFlora.swordFerns
        for (i in ferns.indices) {
            val fn = ferns[i]
            val fy = sim.fieldRegistry.terrainHeightAt(fn.x, fn.z) + 0.16f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(fn.x, fy, fn.z, 1.8f, nearM = -3.5f, farM = 65f)) continue
            slotCount = pushDepthSlot(slotCount, 11, i, cameraDepthWorld(fn.x, fy, fn.z, extX, extY, extZ))
        }
        val reeds = sim.logarithmicFlora.riparianCattails
        for (i in reeds.indices) {
            val rd = reeds[i]
            val ry = sim.fieldRegistry.terrainHeightAt(rd.x, rd.z) + rd.stalkHeightM * 0.45f
            if (isTp && !com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(rd.x, ry, rd.z, 1.8f, nearM = -3.5f, farM = 65f)) continue
            slotCount = pushDepthSlot(slotCount, 12, i, cameraDepthWorld(rd.x, ry, rd.z, extX, extY, extZ))
        }
        if (showZonesAndEntities) {
            val st = sim.steward
            slotCount = pushDepthSlot(slotCount, 4, 0, cameraDepthWorld(st.x, st.y + 0.75f, st.z, extX, extY, extZ))
            for (i in sim.entities.indices) {
                val e = sim.entities[i]
                slotCount = pushDepthSlot(slotCount, 5, i, cameraDepthWorld(e.x, e.renderY, e.z, extX, extY, extZ))
            }
        }

        // In-place insertion sort from farthest camera depth to nearest camera depth (zero allocations!)
        for (i in 1 until slotCount) {
            val key = depthSortPool[i]
            val keyDepth = key.camDepthM
            var j = i - 1
            while (j >= 0 && depthSortPool[j].camDepthM < keyDepth) {
                depthSortPool[j + 1] = depthSortPool[j]
                j -= 1
            }
            depthSortPool[j + 1] = key
        }

        val mipEnabled = sim.resolutionHierarchy.mipFilteringEnabled
        val flicker = 0.88f + 0.12f * sin(sim.solver.simTimeSec * 9.5f)
        GroveWalkableStairsAndPerchedOwl.drawStairsAndTerracesSw(canvas, sim, activeProjector, fillPaint, linePaint)
        val leafSprQueue = GroveTexturePack.sprite(GroveSpriteSheetId.FALLING_MAPLE_LEAVES)
        val moteSprQueue = GroveTexturePack.sprite(GroveSpriteSheetId.POLLEN_FIREFLIES)
        for (k in 0 until slotCount) {
            val s = depthSortPool[k]
            if (s.camDepthM < ThirdPersonCameraRig.NEAR_CLIP_M) continue
            when (s.kind) {
                16 -> SenviaNoaaBiomeAndWorldManager.drawSinglePerimeterTreeSw(
                    idx = s.index, canvas = canvas, sim = sim, cameraMode = cameraMode, d = d,
                    projector = activeProjector,
                    fillPaint = fillPaint, linePaint = linePaint,
                )
                17 -> sim.kyotoTeahouse.drawKyotoTeahouse3D(
                    canvas = canvas, sim = sim, cameraMode = cameraMode, d = d,
                    projector = activeProjector,
                    fillPaint = fillPaint, linePaint = linePaint, badgePaint = badgePaint, cleanViewMode = cleanViewMode,
                )
                18 -> GroveEcologyViewportRenderer.drawSingleFallenBranch(
                    canvas = canvas, fb = sim.microEcology.fallenBranches[s.index],
                    projectFn = activeProjector,
                    projA = projOut, projB = projOut2, mipEnabled = mipEnabled, d = d, fillPaint = fillPaint, linePaint = linePaint,
                )
                19 -> GroveEcologyViewportRenderer.drawSingleMushroomColony(
                    canvas = canvas, colonySlot = s.index, mc = sim.microEcology.mushroomColonies[s.index],
                    projectFn = { wx, wySentinel, wz, outArr ->
                        projectWorld(wx, if (wySentinel <= -998.5f) sim.fieldRegistry.terrainHeightAt(wx, wz) + 0.02f else wySentinel, wz, w, h, extX, extY, extZ, outArr)
                    },
                    projA = projOut, d = d, fillPaint = fillPaint, linePaint = linePaint,
                )
                20 -> GroveEcologyViewportRenderer.drawSingleWildRose(
                    canvas = canvas, rose = sim.microEcology.wildRoses[s.index], season = sim.microEcology.currentSeason,
                    projectFn = { wx, wySentinel, wz, outArr ->
                        val ay = when {
                            wySentinel <= -998.5f -> sim.fieldRegistry.terrainHeightAt(wx, wz) + 0.02f
                            wySentinel <= -997.5f -> sim.fieldRegistry.terrainHeightAt(wx, wz) + 0.48f
                            else -> wySentinel
                        }
                        projectWorld(wx, ay, wz, w, h, extX, extY, extZ, outArr)
                    },
                    projA = projOut, projB = projOut2, mipEnabled = mipEnabled, d = d, fillPaint = fillPaint, linePaint = linePaint,
                )
                21 -> {
                    val sp = sim.activeSprites.worldSprites[s.index]
                    projectWorld(sp.x, sp.y, sp.z, w, h, extX, extY, extZ, projOut)
                    if (projOut[3] > 0f && !GroveSceneDepthBuffer.isOccluded(projOut[0], projOut[1], s.camDepthM, 0.20f)) {
                        val scSp = projOut[2].coerceIn(0.03f, 18.0f)
                        val halfPx = (sp.scaleMeters * 30f * d * scSp).coerceIn(1.8f * d, 32f * d)
                        fillPaint.shader = null; fillPaint.color = 0xFFFFFFFF.toInt()
                        when (sp.kind) {
                            ActiveWorldSpriteKind.FALLING_MAPLE_LEAF -> leafSprQueue?.drawFrame(canvas, sp.animPhase.toInt(), projOut[0], projOut[1], halfPx, halfPx, tileRect, fillPaint, sp.spinDeg)
                            ActiveWorldSpriteKind.POLLEN_DRAGONFLY -> moteSprQueue?.drawFrame(canvas, sp.animPhase.toInt(), projOut[0], projOut[1], halfPx, halfPx, tileRect, fillPaint, 0f)
                        }
                    }
                }
                22 -> GroveBiomesFlocksAndJungle.drawBiomeOverlay(
                    canvas = canvas, biome = activeBiomeView,
                    projectFn = { wx, wy, wz, outArr ->
                        val worldX = extX * 0.5f + wx
                        val worldZ = extZ * 0.5f + wz
                        val worldY = sim.fieldRegistry.terrainHeightAt(worldX, worldZ) + wy
                        projectWorld(worldX, worldY, worldZ, w, h, extX, extY, extZ, outArr)
                    },
                    d = d, isNight = !sim.solarTracker.sunAboveHorizon,
                )
                23 -> sim.floraAndCollisions.drawSingleFaunaShelterSw(
                    canvas = canvas,
                    shelter = sim.floraAndCollisions.faunaShelters[s.index],
                    reg = sim.fieldRegistry,
                    solar = sim.solarTracker,
                    cameraMode = cameraMode,
                    cleanViewMode = cleanViewMode,
                    d = d,
                    projector = activeProjector,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                    badgePaint = badgePaint,
                )
                24 -> GroveOpenWorldGatewaysAndBorders.drawSingleOvergrowthGatewaySw(
                    dirIdx = s.index,
                    canvas = canvas,
                    sim = sim,
                    cameraMode = cameraMode,
                    d = d,
                    projector = activeProjector,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                    badgePaint = badgePaint,
                    cleanViewMode = cleanViewMode,
                )
                25 -> GroveOpenWorldGatewaysAndBorders.drawSingleEdgeRockFaceSw(
                    slot = s.index,
                    canvas = canvas,
                    sim = sim,
                    cameraMode = cameraMode,
                    d = d,
                    projector = activeProjector,
                    fillPaint = fillPaint,
                )
                15 -> {
                    com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawInteractiveProp3D(
                        canvas = canvas,
                        propIndex = s.index,
                        sim = sim,
                        cameraMode = cameraMode,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                        badgePaint = badgePaint,
                        cleanViewMode = cleanViewMode,
                    )
                }
                14 -> {
                    sim.stoneGroveLibrary.drawStoneGroveLibrary3D(
                        canvas = canvas,
                        reg = sim.fieldRegistry,
                        solar = sim.solarTracker,
                        simTimeSec = sim.solver.simTimeSec,
                        cameraMode = cameraMode,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                        badgePaint = badgePaint,
                        cleanViewMode = cleanViewMode,
                        rig = sim.thirdPersonRig,
                        steward = sim.steward,
                    )
                }
                0 -> {
                    val bRock = boulders[s.index]
                    GroveBotanicalAndTopographyArtist.drawSingleBasaltBoulder(
                        canvas = canvas,
                        reg = sim.fieldRegistry,
                        rock = bRock,
                        mipEnabled = mipEnabled,
                        projectFn = activeProjector,
                        projA = projOut,
                        d = d,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                    val bGroundY = sim.fieldRegistry.terrainHeightAt(bRock.x, bRock.z)
                    projectWorld(bRock.x, bGroundY + bRock.radiusY * 0.5f, bRock.z, w, h, extX, extY, extZ, projOut)
                    if (projOut[3] > 0.25f) {
                        val brPx = (max(bRock.radiusX, bRock.radiusZ) * 28f * d * projOut[2].coerceIn(0.15f, 8.0f)).coerceAtLeast(3.5f * d)
                        GroveSceneDepthBuffer.writeSolidScreenCircle(projOut[0], projOut[1], brPx, projOut[3])
                    }
                }
                1 -> drawSingleSanctuaryArtifact(canvas, sim.sanctuaryArtifacts[s.index], flicker, w, h, extX, extY, extZ, d)
                2 -> {
                    val te = sim.treeEntities[s.index]
                    val texMip = sim.resolutionHierarchy.resolutionForTree(te.entityIndex)?.textureMip ?: 1
                    GroveBotanicalAndTopographyArtist.drawSplitAndSlipBotanicalTree(
                        canvas = canvas,
                        te = te,
                        solar = sim.solarTracker,
                        season = sim.microEcology.currentSeason,
                        dimMode = sim.volumetricCycle.dimensionalMode,
                        cameraMode = cameraMode,
                        cameraZoom = cameraZoom,
                        texMip = texMip,
                        mipEnabled = mipEnabled,
                        projectFn = activeProjector,
                        p0 = projOut,
                        p1 = projOut2,
                        d = d,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                        terrainHeightFn = { rx, rz -> sim.fieldRegistry.terrainHeightAt(rx, rz) },
                    )
                }
                3 -> drawSingleAnimalGraph(canvas, sim.animalGraphs[s.index], w, h, extX, extY, extZ, d, s.camDepthM)
                4 -> drawOnlyStewardCharacter(canvas, w, h, extX, extY, extZ, d)
                5 -> drawOnlyKeystoneEntity(canvas, s.index, w, h, extX, extY, extZ, d)
                6 -> {
                    val fAlpha = sim.fogEngine.aerialFogAlphaForDepth(s.camDepthM)
                    sim.floraAndCollisions.drawSingleWoodlandBush(
                        canvas = canvas,
                        reg = sim.fieldRegistry,
                        bush = bushes[s.index],
                        solar = sim.solarTracker,
                        season = sim.microEcology.currentSeason,
                        fogAlpha = fAlpha,
                        simTimeSec = sim.solver.simTimeSec,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
                8 -> {
                    val fAlpha = sim.fogEngine.aerialFogAlphaForDepth(s.camDepthM)
                    sim.sanctuaryArchitecture.drawSingleSanctuaryColumn(
                        canvas = canvas,
                        pillarIndex = s.index,
                        solar = sim.solarTracker,
                        fogAlpha = fAlpha,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                    val pWx = sanct.pillarWorldX[s.index]
                    val pWz = sanct.pillarWorldZ[s.index]
                    projectWorld(pWx, sanct.baseGroundY + 1.35f, pWz, w, h, extX, extY, extZ, projOut)
                    if (projOut[3] > 0.25f) {
                        val pRadPx = (0.28f * 32f * d * projOut[2].coerceIn(0.15f, 8.0f)).coerceAtLeast(3f * d)
                        GroveSceneDepthBuffer.writeSolidScreenRect(projOut[0] - pRadPx, projOut[1] - pRadPx * 4.2f, projOut[0] + pRadPx, projOut[1] + pRadPx * 4.2f, projOut[3])
                    }
                }
                9 -> {
                    val fAlpha = sim.fogEngine.aerialFogAlphaForDepth(s.camDepthM)
                    sim.sanctuaryArchitecture.drawCentralBrazierAltarAndAxiomStelae(
                        canvas = canvas,
                        solar = sim.solarTracker,
                        candleLit = sim.effectiveHearthBrazierLit,
                        simTimeSec = sim.solver.simTimeSec,
                        fogAlpha = fAlpha,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
                10 -> {
                    val fAlpha = sim.fogEngine.aerialFogAlphaForDepth(s.camDepthM)
                    val archCut = sim.thirdPersonRig.shouldCutawayStructureRoof(
                        sanct.centerX, sanct.centerZ, 3.45f, 3.45f, sanct.baseGroundY, sanct.baseGroundY + 3.65f, sim.steward,
                    )
                    sim.sanctuaryArchitecture.drawVaultedTimberOculusDome(
                        canvas = canvas,
                        solar = sim.solarTracker,
                        fogAlpha = fAlpha,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                        cutawayActive = archCut,
                    )
                }
                11 -> {
                    val fAlpha = sim.fogEngine.aerialFogAlphaForDepth(s.camDepthM)
                    sim.logarithmicFlora.drawSingleSwordFernRosette(
                        canvas = canvas,
                        reg = sim.fieldRegistry,
                        fern = ferns[s.index],
                        season = sim.microEcology.currentSeason,
                        simTimeSec = sim.solver.simTimeSec,
                        fogAlpha = fAlpha,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
                12 -> {
                    val fAlpha = sim.fogEngine.aerialFogAlphaForDepth(s.camDepthM)
                    sim.logarithmicFlora.drawSingleRiparianCattailCluster(
                        canvas = canvas,
                        reg = sim.fieldRegistry,
                        reed = reeds[s.index],
                        season = sim.microEcology.currentSeason,
                        simTimeSec = sim.solver.simTimeSec,
                        fogAlpha = fAlpha,
                        d = d,
                        projector = activeProjector,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
            }
            // Distant aerial fog is handled continuously by Navier-Stokes fog veil (zero 2D fog circles!)
        }
        fillPaint.shader = null
        fillPaint.colorFilter = null
    }

    private fun drawSanctuaryObjects(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val flicker = 0.88f + 0.12f * sin(sim.solver.simTimeSec * 9.5f)
        for (art in sim.sanctuaryArtifacts) {
            drawSingleSanctuaryArtifact(canvas, art, flicker, w, h, extX, extY, extZ, d)
        }
    }

    private fun drawSingleSanctuaryArtifact(
        canvas: Canvas,
        art: SanctuaryArtifactObject,
        flicker: Float,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        run {
            when (art.id) {
                "sanctuary_candle_lantern" -> {
                    // Stone pedestal + bronze lantern frame + warm flickering Oct-Nov Bellingham candle flame
                    projectWorld(art.x, art.y, art.z, w, h, extX, extY, extZ, projOut)
                    projectWorld(art.x, art.y + 0.55f, art.z, w, h, extX, extY, extZ, projOut2)
                    if (projOut[3] <= 0f || projOut2[3] <= 0f) return

                    val sc = projOut2[2].coerceIn(0.03f, 18.0f)
                    linePaint.color = 0xFF8D99AE.toInt()
                    linePaint.strokeWidth = 4.2f * d * sc
                    canvas.drawLine(projOut[0], projOut[1], projOut2[0], projOut2[1], linePaint)

                    val lanternDryLit = sim.effectiveCandleLanternLit
                    if (lanternDryLit) {
                        val flameSpr = GroveTexturePack.sprite(GroveSpriteSheetId.CANDLE_FLAME)
                        val flameFrame = ((sim.solver.simTimeSec * 11.0f).toInt()) and 3
                        if (flameSpr != null) {
                            fillPaint.shader = null
                            fillPaint.color = 0xFFFFFFFF.toInt()
                            val fHalf = (14.5f * d * sc * flicker).coerceIn(6f * d, 32f * d)
                            flameSpr.drawFrame(canvas, flameFrame, projOut2[0], projOut2[1] - fHalf * 0.25f, fHalf, fHalf, tileRect, fillPaint)
                        } else {
                            fillPaint.color = 0xFFFFD54F.toInt()
                            canvas.drawCircle(projOut2[0], projOut2[1], 4.8f * d * sc, fillPaint)
                        }
                    } else {
                        fillPaint.color = 0xFF546E7A.toInt()
                        canvas.drawCircle(projOut2[0], projOut2[1], 3.5f * d * sc, fillPaint)
                    }
                    if (!cleanViewMode) {
                        badgePaint.color = if (lanternDryLit) 0xFFFFCC80.toInt() else 0xFF93C5FD.toInt()
                        val candleSubmerged = sim.isPositionInWaterFeature(sim.fieldRegistry, art.x, art.z, art.y + 0.45f)
                        canvas.drawText(
                            if (lanternDryLit) "Candle 65W" else if (candleSubmerged) "Quenched (Water)" else "Candle Off",
                            projOut2[0] + 6f * d, projOut2[1], badgePaint,
                        )
                    }
                }
                "autumn_harvest_gourd_litter" -> {
                    projectWorld(art.x, art.y + 0.16f, art.z, w, h, extX, extY, extZ, projOut)
                    if (projOut[3] <= 0f) return
                    val sc = projOut[2].coerceIn(0.03f, 18.0f)
                    // Fallen crimson/amber maple leaf litter ring
                    for (k in 0 until 7) {
                        val ang = k * 0.9f
                        val lx = art.x + 0.42f * cos(ang)
                        val lz = art.z + 0.42f * sin(ang)
                        projectWorld(lx, sim.fieldRegistry.terrainHeightAt(lx, lz) + 0.03f, lz, w, h, extX, extY, extZ, projOut2)
                        if (projOut2[3] > 0f) {
                            fillPaint.color = if (k % 2 == 0) 0xCCD97724.toInt() else 0xCCB84A27.toInt()
                            canvas.drawCircle(projOut2[0], projOut2[1], 2.4f * d * sc, fillPaint)
                        }
                    }
                    // Harvest pumpkin/gourd body
                    fillPaint.color = 0xFFE67E22.toInt()
                    canvas.drawCircle(projOut[0], projOut[1], 5.2f * d * sc, fillPaint)
                }
                "windward_basalt_cairn" -> {
                    GrovePiTessellationMath.beginTriangleBatch()
                    sim.sanctuaryArchitecture.push3dModeledObeliskWorld(
                        wx = art.x,
                        yBase = art.y,
                        wz = art.z,
                        totalHeightM = 0.88f,
                        baseHalfWidthM = 0.13f,
                        solar = sim.solarTracker,
                        alpha = 255,
                        projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    )
                    GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
                }
            }
        }
    }

    private fun drawSubsurfaceTapRoots(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        for (te in sim.treeEntities) {
            val roots = te.currentPhysicalState.rootSegments
            for (seg in roots) {
                projectWorld(seg.x0, seg.y0, seg.z0, w, h, extX, extY, extZ, projOut)
                projectWorld(seg.x1, seg.y1, seg.z1, w, h, extX, extY, extZ, projOut2)
                if (projOut[3] <= 0f || projOut2[3] <= 0f) continue
                linePaint.color = if (seg.isTapRootCore) 0xCCFFB74D.toInt() else 0x994FC3F7.toInt()
                linePaint.strokeWidth = (if (seg.isTapRootCore) 2.2f else 1.25f) * d * projOut[2].coerceIn(0.45f, 1.8f)
                canvas.drawLine(projOut[0], projOut[1], projOut2[0], projOut2[1], linePaint)
            }
        }
    }

    private fun drawFibonacciCanopyTrees(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val mipEnabled = sim.resolutionHierarchy.mipFilteringEnabled
        for (te in sim.treeEntities) {
            val rhpVec = sim.resolutionHierarchy.resolutionForTree(te.entityIndex)
            val texMip = rhpVec?.textureMip ?: 1
            GroveBotanicalAndTopographyArtist.drawSplitAndSlipBotanicalTree(
                canvas = canvas,
                te = te,
                solar = sim.solarTracker,
                season = sim.microEcology.currentSeason,
                dimMode = sim.volumetricCycle.dimensionalMode,
                cameraMode = cameraMode,
                cameraZoom = cameraZoom,
                texMip = texMip,
                mipEnabled = mipEnabled,
                projectFn = { wx, wy, wz, outArr ->
                    projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr)
                },
                p0 = projOut,
                p1 = projOut2,
                d = d,
                fillPaint = fillPaint,
                linePaint = linePaint,
                terrainHeightFn = { rx, rz -> sim.fieldRegistry.terrainHeightAt(rx, rz) },
            )
        }
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            GroveBiomesFlocksAndJungle.drawBiomeOverlay(
                canvas = canvas,
                biome = SenviaNoaaBiomeAndWorldManager.activeBiome,
                projectFn = { wx, wy, wz, outArr ->
                    val worldX = extX * 0.5f + wx
                    val worldZ = extZ * 0.5f + wz
                    val worldY = sim.fieldRegistry.terrainHeightAt(worldX, worldZ) + wy
                    projectWorld(worldX, worldY, worldZ, w, h, extX, extY, extZ, outArr)
                },
                d = d,
                isNight = !sim.solarTracker.sunAboveHorizon,
            )
        }
        fillPaint.shader = null
    }
    private fun drawActiveWorldSprites(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val leafSpr = GroveTexturePack.sprite(GroveSpriteSheetId.FALLING_MAPLE_LEAVES)
        val moteSpr = GroveTexturePack.sprite(GroveSpriteSheetId.POLLEN_FIREFLIES)
        val stride = if (sim.resolutionHierarchy.decorativeParticleScale < 0.5f) 2 else 1
        fillPaint.shader = null
        fillPaint.color = 0xFFFFFFFF.toInt()

        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            val list = sim.activeSprites.worldSprites
            for (i in list.indices step stride) {
                val sp = list[i]
                projectWorld(sp.x, sp.y, sp.z, w, h, extX, extY, extZ, projOut)
                if (projOut[3] <= 0f) continue
                if (GroveSceneDepthBuffer.isOccluded(projOut[0], projOut[1], projOut[3], 0.20f)) continue
                val sc = projOut[2].coerceIn(0.03f, 18.0f)
                val halfPx = (sp.scaleMeters * 30f * d * sc).coerceIn(1.8f * d, 32f * d)
                val frame = sp.animPhase.toInt()
                when (sp.kind) {
                    ActiveWorldSpriteKind.FALLING_MAPLE_LEAF -> {
                        leafSpr?.drawFrame(canvas, frame, projOut[0], projOut[1], halfPx, halfPx, tileRect, fillPaint, sp.spinDeg)
                    }
                    ActiveWorldSpriteKind.POLLEN_DRAGONFLY -> {
                        moteSpr?.drawFrame(canvas, frame, projOut[0], projOut[1], halfPx, halfPx, tileRect, fillPaint, 0f)
                    }
                }
            }
        }
        sim.windFallingLeaves.drawPhyllotacticCanopyDispersionAndFallingLeaves(
            canvas = canvas,
            sim = sim,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
        SanctuaryInteractiveWorldDirector.drawEnhancedArtifactDetailsAndInteractionAura(
            canvas = canvas,
            sim = sim,
            cleanViewMode = cleanViewMode,
            d = d,
            projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
            fillPaint = fillPaint,
            linePaint = linePaint,
            badgePaint = badgePaint,
        )
    }

    private fun drawStreamlines3D(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
    ) {
        val solver = sim.solver
        if (solver.stepCount != lastStreamlineStep || cachedStreamlines.isEmpty()) {
            cachedStreamlines = solver.traceStreamlines(
                seedCount = 28,
                maxSteps = 32,
                stepMeters = solver.minCellSize() * 0.65f,
                speedClamp = 1.35f,
            )
            lastStreamlineStep = solver.stepCount
        }
        linePaint.strokeWidth = 1.55f
        for (sl in cachedStreamlines) {
            streamPath.reset()
            var started = false
            for (i in 0 until sl.count) {
                projectWorld(sl.pointsX[i], sl.pointsY[i], sl.pointsZ[i], w, h, extX, extY, extZ, projOut)
                if (projOut[3] <= 0f) {
                    started = false
                    continue
                }
                if (!started) {
                    streamPath.moveTo(projOut[0], projOut[1])
                    started = true
                } else {
                    streamPath.lineTo(projOut[0], projOut[1])
                }
            }
            val tWarm = ((sl.avgTemp - solver.ambientTemperature) / 5.0f).coerceIn(0f, 1f)
            val rC = (80 + 175 * tWarm).toInt().coerceIn(40, 255)
            val gC = (205 - 50 * tWarm).toInt().coerceIn(70, 245)
            val bC = (235 * (1f - tWarm * 0.65f)).toInt().coerceIn(60, 255)
            linePaint.color = Color.argb((95 + (110 * sl.intensity).toInt()).coerceIn(80, 220), rC, gC, bC)
            canvas.drawPath(streamPath, linePaint)
        }
    }

    private fun drawPlumeParticles(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val amb = sim.solver.ambientTemperature
        val stride = if (sim.resolutionHierarchy.decorativeParticleScale < 0.5f) 3 else 1
        for (idxP in sim.plumeParticles.indices step stride) {
            val p = sim.plumeParticles[idxP]
            projectWorld(p.x, p.y, p.z, w, h, extX, extY, extZ, projOut)
            if (projOut[3] <= 0f) continue
            val tNorm = ((p.tempC - amb) / 5.0f).coerceIn(0f, 1f)
            val rC = (45 + 210 * tNorm).toInt().coerceIn(0, 255)
            val gC = (215 - 95 * tNorm).toInt().coerceIn(0, 255)
            val bC = (245 - 185 * tNorm).toInt().coerceIn(0, 255)
            fillPaint.color = Color.argb((65 + (155 * p.life).toInt()).coerceIn(40, 225), rC, gC, bC)
            val pr = (2.0f + 2.2f * tNorm) * d * projOut[2].coerceIn(0.03f, 18.0f)
            canvas.drawCircle(projOut[0], projOut[1], pr, fillPaint)
        }
    }


    /**
     * Renders Sanctuary Grove's articulated AnimalStructuralGraphs:
     * - When showAnimalSkeletonXRay == false: renders organic External Morphology (fur pelage, plumage airfoils,
     *   dermal scales, and pond wading ripples) hiding the underlying skeletal construction graph.
     * - When showAnimalSkeletonXRay == true: reveals the internal BoneNodes, JointNodes (including closed kinematic loops),
     *   live Hill-muscle activation tension lines, ground reaction contact vectors, and non-omniscient Vision FOV cones.
     */
    private val animSx0 = FloatArray(32)
    private val animSy0 = FloatArray(32)
    private val animSx1 = FloatArray(32)
    private val animSy1 = FloatArray(32)
    private val animSc = FloatArray(32)
    private val animVis = BooleanArray(32)

    private fun drawAnimalStructuralGraphs(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val activeBiomeSpr = SenviaNoaaBiomeAndWorldManager.activeBiome
        for (ag in sim.animalGraphs) {
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeSpr)) continue
            drawSingleAnimalGraph(canvas, ag, w, h, extX, extY, extZ, d)
        }
    }

    private fun drawSingleAnimalGraph(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
        camDepthM: Float = 6.0f,
    ) {
        val mipEnabled = sim.resolutionHierarchy.mipFilteringEnabled
        val rippleSpr = GroveTexturePack.sprite(GroveSpriteSheetId.WATER_RIPPLES)
        run {
            val nb = ag.bones.size
            if (nb == 0 || nb > animSx0.size) return
            val rhpEntry = sim.resolutionHierarchy.entryForAnimal(ag.animalId)
            val rGeom = rhpEntry?.resolution?.geometry ?: 4
            val texMip = rhpEntry?.resolution?.textureMip ?: 0
            if (rGeom == 0 && anatomyDisplayMode == AnimalAnatomyDisplayMode.COAT_FUR_FEATHERS && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
                return
            }

            val coatRgb = ag.species.primaryCoatArgb and 0x00FFFFFF
            val coatChain = GroveTexturePack.chain(AnatomicalFaunaRenderer.coatTextureForSpecies(ag.species.speciesId, ag.species.coatType))

            // Active Pond Water Ripple Sprite when wading in the Reflecting Pond
            if (ag.wadingWaterDepthM > 0.02f) {
                val surfY = sim.fieldRegistry.terrainHeightAt(ag.rootX, ag.rootZ) + ag.wadingWaterDepthM
                projectWorld(ag.rootX, surfY + 0.02f, ag.rootZ, w, h, extX, extY, extZ, projOut)
                if (projOut[3] > 0f) {
                    val scW = projOut[2].coerceIn(0.03f, 18.0f)
                    val ripHalf = (15f * d * scW).coerceIn(5f * d, 32f * d)
                    val rFrame = ((sim.solver.simTimeSec * 4.5f).toInt()) and 3
                    if (rippleSpr != null) {
                        fillPaint.shader = null
                        fillPaint.color = 0xFFFFFFFF.toInt()
                        rippleSpr.drawFrame(canvas, rFrame, projOut[0], projOut[1], ripHalf, ripHalf * 0.65f, tileRect, fillPaint)
                    }
                }
            }

            // Project all articulated bones once into screen scratch arrays
            for (i in 0 until nb) {
                val b = ag.bones[i]
                projectWorld(b.startX, b.startY, b.startZ, w, h, extX, extY, extZ, projOut)
                projectWorld(b.endX, b.endY, b.endZ, w, h, extX, extY, extZ, projOut2)
                animVis[i] = (projOut[3] > 0f && projOut2[3] > 0f)
                animSx0[i] = projOut[0]
                animSy0[i] = projOut[1]
                animSx1[i] = projOut2[0]
                animSy1[i] = projOut2[1]
                animSc[i] = projOut[2].coerceIn(0.06f, 22.0f)
            }

            val isExposedMuscles = (anatomyDisplayMode == AnimalAnatomyDisplayMode.EXPOSED_MUSCLES)
            val isPureSkeleton = (anatomyDisplayMode == AnimalAnatomyDisplayMode.PURE_SKELETON)
            val isXRay = (anatomyDisplayMode == AnimalAnatomyDisplayMode.SKELETON_MUSCLE_XRAY)
            val pState = sim.wildlifePostures.states[ag.animalId]
            val bushCoverDim = if (pState?.mode == AnimalPostureMode.HIDE_IN_BUSH && ag.activeTaskStage == "HIDDEN_IN_BUSH") 58 else 0
            val fogFade = (sim.fogEngine.aerialFogAlphaForDepth(camDepthM) * 0.45f).toInt()
            val envAlpha = if (isXRay) 68 else (246 - fogFade - bushCoverDim).coerceIn(115, 246)

            val vDirX = when (cameraMode) {
                GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.fwdX
                GroveCameraMode.TOP_DOWN_ORTHO -> 0.0f
                GroveCameraMode.FREE_ORBIT -> sin(orbitYawRad) * cos(orbitPitchRad)
            }
            val vDirY = when (cameraMode) {
                GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.fwdY
                GroveCameraMode.TOP_DOWN_ORTHO -> -1.0f
                GroveCameraMode.FREE_ORBIT -> -sin(orbitPitchRad)
            }
            val vDirZ = when (cameraMode) {
                GroveCameraMode.THIRD_PERSON -> sim.thirdPersonRig.fwdZ
                GroveCameraMode.TOP_DOWN_ORTHO -> -0.02f
                GroveCameraMode.FREE_ORBIT -> cos(orbitYawRad) * cos(orbitPitchRad)
            }

            // Layer 0: 3D Circular-Extrusion Animal Skin Mesh along Skeleton Line + Curved Splined Depressions!
            if (!isExposedMuscles && !isPureSkeleton) {
                GroveBotanicalAndTopographyArtist.drawContinuousAnatomicalFaunaBody(
                    canvas = canvas,
                    ag = ag,
                    sx0 = animSx0,
                    sy0 = animSy0,
                    sx1 = animSx1,
                    sy1 = animSy1,
                    scArr = animSc,
                    visArr = animVis,
                    coatChain = coatChain,
                    texMip = if (cameraZoom >= 2.0f) 0 else texMip,
                    mipEnabled = mipEnabled,
                    envAlpha = envAlpha,
                    d = d,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                    projectFn = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    camViewDirX = vDirX,
                    camViewDirY = vDirY,
                    camViewDirZ = vDirZ,
                    sunDirX = sim.solarTracker.sunDirX,
                    sunDirY = sim.solarTracker.sunDirY,
                    sunDirZ = sim.solarTracker.sunDirZ,
                )
            }

            // Layer 1: True 3D Multi-Faceted Anatomical Skeletal Musculature & Silver-White Aponeurosis/Tendons
            if (isExposedMuscles || isXRay) {
                if (isXRay) {
                    AnatomicalFaunaRenderer.draw3dVertebrateOsteologyWorld(
                        canvas = canvas,
                        ag = ag,
                        sunDirX = sim.solarTracker.sunDirX,
                        sunDirY = sim.solarTracker.sunDirY,
                        sunDirZ = sim.solarTracker.sunDirZ,
                        envAlpha = 215,
                        projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                } else {
                    // Render underlying 3D bone scaffold softly inside exposed musculature so joints & ribs anchor muscles physically!
                    AnatomicalFaunaRenderer.draw3dVertebrateOsteologyWorld(
                        canvas = canvas,
                        ag = ag,
                        sunDirX = sim.solarTracker.sunDirX,
                        sunDirY = sim.solarTracker.sunDirY,
                        sunDirZ = sim.solarTracker.sunDirZ,
                        envAlpha = 185,
                        projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
                AnatomicalFaunaRenderer.draw3dSculptedAnatomicalMusculatureWorld(
                    canvas = canvas,
                    ag = ag,
                    sunDirX = sim.solarTracker.sunDirX,
                    sunDirY = sim.solarTracker.sunDirY,
                    sunDirZ = sim.solarTracker.sunDirZ,
                    envAlpha = if (isXRay) 128 else 244,
                    projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
            }

            // Layer 2: Explicit Directional Mammalian Hair/Fur Tufts & Layered Avian Slotted Wing Remiges/Plumage
            if (anatomyDisplayMode == AnimalAnatomyDisplayMode.COAT_FUR_FEATHERS) {
                val gx = (ag.rootX / sim.fieldRegistry.cellSizeX).toInt().coerceIn(0, sim.fieldRegistry.sizeX - 1)
                val gz = (ag.rootZ / sim.fieldRegistry.cellSizeZ).toInt().coerceIn(0, sim.fieldRegistry.sizeZ - 1)
                val windScreenX = (sim.fieldRegistry.uAir[sim.fieldRegistry.idx3D(gx, 2, gz)] * 2.4f * d).coerceIn(-4f * d, 4f * d)

                // Only non-CC0 procedural fauna need joint-capsule fillets; CC0 1.0 3D meshes are continuous triangulated surfaces!
                if (GroveCc0ArticulatedFaunaMeshes.meshForSpeciesId(ag.species.speciesId) == null) {
                    fillPaint.shader = null
                    for (i in 1 until nb) {
                        if (!animVis[i]) continue
                        val b = ag.bones[i]
                        if (b.limbGroupIndex in 0..3) {
                            val jRad = (b.radiusM * 33f * d * animSc[i].coerceIn(0.20f, 2.4f)).coerceIn(1.2f * d, 16f * d)
                            val sunShade = (0.76f + 0.24f * sim.solarTracker.sunDirY.coerceIn(0f, 1f))
                            fillPaint.color = GrovePiTessellationMath.scaleColorRgb(ag.species.primaryCoatArgb, sunShade, envAlpha)
                            canvas.drawCircle(animSx0[i], animSy0[i], jRad * 1.06f, fillPaint)
                        }
                    }
                }

                when (ag.species.coatType) {
                    CoatMorphologyType.FUR_PELAGE -> {
                        AnatomicalFaunaRenderer.drawMammalianHairAndFur(
                            canvas, ag, animSx0, animSy0, animSx1, animSy1, animSc, animVis, windScreenX, rGeom, d, fillPaint, linePaint
                        )
                    }
                    CoatMorphologyType.FEATHER_PLUMAGE -> {
                        AnatomicalFaunaRenderer.drawAvianFeatherPlumage(
                            canvas, ag, animSx0, animSy0, animSx1, animSy1, animSc, animVis, rGeom, d, fillPaint, linePaint
                        )
                    }
                    CoatMorphologyType.ECTOTHERM_SCALES -> Unit
                }
                AnatomicalFaunaRenderer.drawDetailedSpeciesAnatomyFeatures(
                    canvas = canvas,
                    ag = ag,
                    sx0 = animSx0,
                    sy0 = animSy0,
                    sx1 = animSx1,
                    sy1 = animSy1,
                    scArr = animSc,
                    visArr = animVis,
                    simTimeSec = sim.solver.simTimeSec,
                    envAlpha = envAlpha,
                    d = d,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
                com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawRemodeledAnimalObjOverlay(
                    canvas = canvas,
                    ag = ag,
                    solar = sim.solarTracker,
                    envAlpha = envAlpha,
                    d = d,
                    projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
            }

            if (isExposedMuscles || isXRay) {
                AnatomicalFaunaRenderer.drawHingePivotTendonsAndLigaments(
                    canvas = canvas,
                    ag = ag,
                    boneScreenX0 = animSx0,
                    boneScreenY0 = animSy0,
                    boneScreenX1 = animSx1,
                    boneScreenY1 = animSy1,
                    boneScale = animSc,
                    boneVis = animVis,
                    d = d,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
            }

            // Layer 2b: True 3D Depth-Sorted Triangulated Vertebrate Osteology Skeleton!
            if (isPureSkeleton) {
                AnatomicalFaunaRenderer.draw3dVertebrateOsteologyWorld(
                    canvas = canvas,
                    ag = ag,
                    sunDirX = sim.solarTracker.sunDirX,
                    sunDirY = sim.solarTracker.sunDirY,
                    sunDirZ = sim.solarTracker.sunDirZ,
                    envAlpha = envAlpha,
                    projector = { wx, wy, wz, outArr -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
            }

            // Layer 3: Full Internal Bone Shafts, Joint Pivots, Hill Tendon Vectors & Ground Reaction Loads (in Bone+Muscle X-Ray)
            if (isXRay) {
                fillPaint.shader = null
                for (i in 0 until nb) {
                    if (!animVis[i]) continue
                    val b = ag.bones[i]
                    val sc = animSc[i]
                    val isImpaired = ag.impairments.any { it.affectedNodeId == b.id }
                    linePaint.color = if (isImpaired) 0xFFFF5252.toInt() else 0xFFF5F5DC.toInt()
                    linePaint.strokeWidth = max(1.3f, 2.2f * d * sc)
                    canvas.drawLine(animSx0[i], animSy0[i], animSx1[i], animSy1[i], linePaint)
                    // 2D joint circles removed (3D condyles rendered in osteology mesh)
                    if (b.inGroundContact && b.currentLoadN > 1f) {
                        val forceBarPx = ((b.currentLoadN / 220f) * 12f * d * sc).coerceIn(3f * d, 18f * d)
                        linePaint.color = 0xFFFFD54F.toInt()
                        linePaint.strokeWidth = 1.8f
                        canvas.drawLine(animSx1[i], animSy1[i], animSx1[i], animSy1[i] - forceBarPx, linePaint)
                    }
                }
                for (act in ag.actuators) {
                    val oId = act.origins.firstOrNull()?.boneId ?: -1
                    if (oId !in 0 until nb || !animVis[oId]) continue
                    val ox = 0.5f * (animSx0[oId] + animSx1[oId])
                    val oy = 0.5f * (animSy0[oId] + animSy1[oId])
                    val aNorm = act.activation.coerceIn(0f, 1f)
                    linePaint.color = Color.argb(220, (55 + 200 * aNorm).toInt(), (210 - 130 * aNorm).toInt(), (185 * (1f - aNorm)).toInt())
                    linePaint.strokeWidth = (1.1f + 1.5f * aNorm) * d
                    for (ins in act.insertions) {
                        val iId = ins.boneId
                        if (iId !in 0 until nb || !animVis[iId]) continue
                        val ix = animSx0[iId] + (animSx1[iId] - animSx0[iId]) * ins.normalizedAlongBone
                        val iy = animSy0[iId] + (animSy1[iId] - animSy0[iId]) * ins.normalizedAlongBone
                        canvas.drawLine(ox, oy, ix, iy, linePaint)
                    }
                }
            }

            // 3D Wading Water-Surface Submersion Layer: animals stand on solid benthic ground beneath the water surface!
            if (ag.wadingWaterDepthM > 0.018f && ag.airborneAltitudeM <= 0.03f) {
                val bedY = sim.fieldRegistry.terrainHeightAt(ag.rootX, ag.rootZ)
                val bodySpanR = (ag.effectiveShoulderHeightM() * 0.42f).coerceIn(0.14f, 0.52f)
                GroveCornerLockedGroundAndParticulates.drawWadingWaterSubmersionOverlay(
                    canvas = canvas,
                    worldX = ag.rootX,
                    groundY = bedY,
                    worldZ = ag.rootZ,
                    waterDepthM = ag.wadingWaterDepthM,
                    bodyRadiusM = bodySpanR,
                    simTimeSec = sim.solver.simTimeSec,
                    d = d,
                    projector = { wx: Float, wy: Float, wz: Float, outArr: FloatArray -> projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr) },
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
            }

            // Register animal 3D depth silhouette in GroveSceneDepthBuffer so background motes/circles never draw over the Fox/fauna!
            projectWorld(ag.rootX, ag.rootY + ag.effectiveShoulderHeightM() * 0.35f, ag.rootZ, w, h, extX, extY, extZ, projOut)
            if (projOut[3] > 0.20f) {
                val bodyRadPx = (ag.effectiveShoulderHeightM() * 0.48f * 32f * d * projOut[2].coerceIn(0.15f, 8.0f)).coerceAtLeast(3.0f * d)
                GroveSceneDepthBuffer.writeSolidScreenCircle(projOut[0], projOut[1], bodyRadPx, projOut[3])
            }

            // Animal pop-up text badges removed for unobstructed visual immersion.
        }
        fillPaint.shader = null
    }

    private fun drawStewardAndKeystoneEntities(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        drawOnlyStewardCharacter(canvas, w, h, extX, extY, extZ, d)
        for (eIdx in sim.entities.indices) {
            drawOnlyKeystoneEntity(canvas, eIdx, w, h, extX, extY, extZ, d)
        }
    }

    private fun drawOnlyStewardCharacter(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val st = sim.steward
        if (st.hasTapTarget && !openGlOverlayOnlyMode) {
            val ty = sim.fieldRegistry.terrainHeightAt(st.targetX, st.targetZ) + 0.06f
            projectWorld(st.targetX, ty, st.targetZ, w, h, extX, extY, extZ, projOut)
            if (projOut[3] > 0f) {
                val pulse = 0.5f + 0.5f * sin(sim.solver.simTimeSec * 4.2f)
                linePaint.color = SenviaUiChrome.ACCENT_GOLD
                linePaint.strokeWidth = 2.0f
                canvas.drawCircle(projOut[0], projOut[1], (7.5f + 3.5f * pulse) * d, linePaint)
                linePaint.color = 0xAA38F8FF.toInt()
                linePaint.strokeWidth = 1.4f
                canvas.drawCircle(projOut[0], projOut[1], (4.2f + 1.8f * (1f - pulse)) * d, linePaint)
                fillPaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawCircle(projOut[0], projOut[1], 2.2f * d, fillPaint)
            }
        }
        GroveEcologyViewportRenderer.drawArticulatedStewardCharacter(
            canvas = canvas,
            steward = st,
            registry = sim.fieldRegistry,
            projectFn = { wx, wy, wz, outArr ->
                projectWorld(wx, wy, wz, w, h, extX, extY, extZ, outArr)
            },
            projA = projOut,
            projB = projOut2,
            projC = projOut3,
            cameraMode = cameraMode,
            simTimeSec = sim.solver.simTimeSec,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
    }

    private fun drawVolumetricCanopyLightShaftsSw(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val overcast01 = sim.skyClouds.cloudCoverageFraction.coerceIn(0f, 1f)
        val fogDens = sim.fogEngine.fogDensityNorm.coerceIn(0f, 1f)
        val airScale = (sim.volumetricCycle.meanAirDensityKgM3 / 1.204f).coerceIn(0.85f, 2.2f)
        val isDay = sim.solarTracker.sunAboveHorizon
        val visFade = ((1.0f - 0.55f * overcast01) * (0.45f + 0.85f * fogDens) * (0.78f + 0.22f * airScale)).coerceIn(0.0f, 1.0f)
        if (visFade < 0.08f) return

        val dirX = if (isDay) sim.solarTracker.sunDirX else -0.32f
        val dirY = if (isDay) sim.solarTracker.sunDirY.coerceAtLeast(0.28f) else 0.78f
        val dirZ = if (isDay) sim.solarTracker.sunDirZ else -0.26f
        val tSec = sim.solver.simTimeSec
        val shaftBaseRgb = if (isDay) 0x00FFE3A6 else 0x0094C6FF
        val sites = arrayOf(
            floatArrayOf(0.50f, 0.50f),
            floatArrayOf(0.32f, 0.42f),
            floatArrayOf(0.68f, 0.44f),
            floatArrayOf(0.42f, 0.68f),
            floatArrayOf(0.60f, 0.30f),
        )
        fillPaint.flags = fillPaint.flags or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG
        for (i in sites.indices) {
            val sx = extX * sites[i][0]
            val sz = extZ * sites[i][1]
            val gy = sim.fieldRegistry.terrainHeightAt(sx, sz)
            val shimmer = 0.84f + 0.16f * sin(tSec * 0.65f + i * 1.4f)
            val topX = sx + dirX * 9.0f
            val topY = gy + dirY * 10.5f + 2.0f
            val topZ = sz + dirZ * 9.0f
            projectWorld(topX, topY, topZ, w, h, extX, extY, extZ, projOut)
            projectWorld(sx, gy + 0.08f, sz, w, h, extX, extY, extZ, projOut2)
            if (projOut[3] <= 0.25f || projOut2[3] <= 0.25f) continue
            val halfWTop = (16f * d * projOut[2].coerceIn(0.18f, 3.2f))
            val halfWBot = (42f * d * projOut2[2].coerceIn(0.22f, 4.0f))
            filamentPath.reset()
            filamentPath.moveTo(projOut[0] - halfWTop, projOut[1])
            filamentPath.lineTo(projOut[0] + halfWTop, projOut[1])
            filamentPath.lineTo(projOut2[0] + halfWBot, projOut2[1])
            filamentPath.lineTo(projOut2[0] - halfWBot, projOut2[1])
            filamentPath.close()
            val alpha = ((if (isDay) 22f else 14f) * visFade * shimmer).toInt().coerceIn(3, 30)
            fillPaint.shader = RadialGradient(
                projOut2[0],
                projOut2[1] - halfWBot * 0.35f,
                max(12f * d, hypot(projOut[0] - projOut2[0], projOut[1] - projOut2[1]) * 0.85f),
                shaftBaseRgb or (alpha shl 24),
                shaftBaseRgb,
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(filamentPath, fillPaint)
        }
        fillPaint.shader = null
    }

    private fun drawOnlyKeystoneEntity(
        canvas: Canvas,
        eIdx: Int,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val ksSpr = GroveTexturePack.sprite(GroveSpriteSheetId.KEYSTONE_AURAS)
        val e = sim.entities[eIdx]
        val wx = e.x
        val wy = e.renderY
        val wz = e.z
        projectWorld(wx, wy, wz, w, h, extX, extY, extZ, projOut)
        if (projOut[3] <= 0f) return
        if (GroveSceneDepthBuffer.isOccluded(projOut[0], projOut[1], projOut[3], 0.22f)) return
        val bond = e.stewardBond01.coerceIn(0f, 1f)
        val amp = 1.0f + 0.45f * bond + (if (e.swirlFlourishSec > 0f) 0.55f else 0f)
        val eAlpha = (e.alpha * (225f + 27f * bond)).toInt().coerceIn(55, 252)
        val baseRgb = e.accentArgb and 0x00FFFFFF
        val tSec = sim.solver.simTimeSec
        val pulse = 0.88f + 0.12f * sin(e.undulationPhaseRad * 1.4f + eIdx)
        val rad = 7.8f * d * projOut[2].coerceIn(0.03f, 18.0f) * pulse
        val fwdX = cos(e.headingRad)
        val fwdZ = sin(e.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX

        // 1) Radiant multi-stop emitted glow aura with white-hot inner core & wide soft outer bloom
        val haloRad = max(12f * d, rad * (3.6f + 0.75f * bond))
        val glowCoreR = min(255, ((baseRgb ushr 16) and 0xFF) + 110)
        val glowCoreG = min(255, ((baseRgb ushr 8) and 0xFF) + 110)
        val glowCoreB = min(255, (baseRgb and 0xFF) + 110)
        fillPaint.flags = fillPaint.flags or Paint.DITHER_FLAG or Paint.FILTER_BITMAP_FLAG
        fillPaint.shader = RadialGradient(
            projOut[0],
            projOut[1],
            haloRad,
            intArrayOf(
                Color.argb((eAlpha * 0.78f).toInt().coerceIn(48, 224), glowCoreR, glowCoreG, glowCoreB),
                baseRgb or ((eAlpha * 0.48f).toInt().coerceIn(22, 138) shl 24),
                baseRgb or ((eAlpha * 0.18f).toInt().coerceIn(8, 58) shl 24),
                0x00000000,
            ),
            floatArrayOf(0.0f, 0.22f, 0.56f, 1.0f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(projOut[0], projOut[1], haloRad, fillPaint)
        fillPaint.shader = null

        // 2) 8-Segment 3D Projected Traveling-Wave Ribbon Body & Spine
        for (s in 0..8) {
            val u = s / 8.0f
            val waveArg = e.undulationPhaseRad * 1.70f - u * 4.5f
            val dy = sin(waveArg) * (0.02f + 0.15f * u) * amp
            val dLat = cos(waveArg * 0.85f + 0.55f) * (0.02f + 0.13f * u) * amp
            val back = u * 0.86f
            wispSpineX[s] = wx - fwdX * back + rightX * dLat
            wispSpineY[s] = wy + dy
            wispSpineZ[s] = wz - fwdZ * back + rightZ * dLat
            projectWorld(wispSpineX[s], wispSpineY[s], wispSpineZ[s], w, h, extX, extY, extZ, projOut2)
            wispScrVis[s] = projOut2[3] > 0.15f
            wispScrX[s] = projOut2[0]
            wispScrY[s] = projOut2[1]
        }

        // Paired undulating lateral wing-fin veils (segments 1..4)
        for (side in intArrayOf(-1, 1)) {
            for (s in 1..4) {
                if (!wispScrVis[s] || !wispScrVis[s + 1]) continue
                val flap0 = sin(e.undulationPhaseRad * 2.15f - s * 0.72f) * 0.11f * amp
                val flap1 = sin(e.undulationPhaseRad * 2.15f - (s + 1) * 0.72f) * 0.11f * amp
                val span0 = (0.14f + 0.10f * sin((s / 4.0f) * PI.toFloat())) * amp
                val span1 = (0.14f + 0.10f * sin(((s + 1) / 5.0f) * PI.toFloat())) * amp
                projectWorld(wispSpineX[s] + rightX * side * span0, wispSpineY[s] + flap0, wispSpineZ[s] + rightZ * side * span0, w, h, extX, extY, extZ, projOut2)
                val fx0 = projOut2[0]; val fy0 = projOut2[1]; val v0 = projOut2[3] > 0.15f
                projectWorld(wispSpineX[s + 1] + rightX * side * span1, wispSpineY[s + 1] + flap1, wispSpineZ[s + 1] + rightZ * side * span1, w, h, extX, extY, extZ, projOut2)
                val fx1 = projOut2[0]; val fy1 = projOut2[1]; val v1 = projOut2[3] > 0.15f
                if (v0 && v1) {
                    filamentPath.reset()
                    filamentPath.moveTo(wispScrX[s], wispScrY[s])
                    filamentPath.lineTo(fx0, fy0)
                    filamentPath.lineTo(fx1, fy1)
                    filamentPath.lineTo(wispScrX[s + 1], wispScrY[s + 1])
                    filamentPath.close()
                    fillPaint.color = baseRgb or ((eAlpha * 0.34f).toInt().coerceIn(14, 96) shl 24)
                    canvas.drawPath(filamentPath, fillPaint)
                }
            }
        }

        // Traveling-wave ribbon spine strokes tapering back to the tail
        linePaint.flags = linePaint.flags or Paint.DITHER_FLAG
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        for (s in 0 until 8) {
            if (!wispScrVis[s] || !wispScrVis[s + 1]) continue
            val u = s / 8.0f
            linePaint.strokeWidth = max(0.9f * d, rad * (0.95f - u * 0.78f))
            linePaint.color = baseRgb or (((1.0f - u * 0.72f) * eAlpha * 0.78f).toInt().coerceIn(18, 200) shl 24)
            canvas.drawLine(wispScrX[s], wispScrY[s], wispScrX[s + 1], wispScrY[s + 1], linePaint)
        }

        // 4 Wave-rippling silk filaments trailing behind bell
        for (f in 0 until 4) {
            val latOff = (f - 1.5f) * 0.055f
            filamentPath.reset()
            var started = false
            for (seg in 0..5) {
                val u = seg / 5.0f
                val back = 0.05f + u * 0.68f
                val wPh = e.undulationPhaseRad * 2.0f + f * 1.35f - u * 4.8f
                val fx = wx - fwdX * back + rightX * (latOff + sin(wPh) * 0.14f * u * amp)
                val fy = wy - 0.05f * u + cos(wPh * 0.9f) * 0.12f * u * amp
                val fz = wz - fwdZ * back + rightZ * (latOff + sin(wPh) * 0.14f * u * amp)
                projectWorld(fx, fy, fz, w, h, extX, extY, extZ, projOut2)
                if (projOut2[3] > 0.15f) {
                    if (!started) {
                        filamentPath.moveTo(projOut2[0], projOut2[1])
                        started = true
                    } else {
                        filamentPath.lineTo(projOut2[0], projOut2[1])
                    }
                }
            }
            if (started) {
                linePaint.strokeWidth = max(0.75f * d, rad * 0.13f)
                linePaint.color = baseRgb or ((eAlpha * 0.44f).toInt().coerceIn(18, 128) shl 24)
                canvas.drawPath(filamentPath, linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT

        // 3) Steward Communion Shimmer Motes arcing gently when bonded close
        if (bond > 0.38f) {
            val stX = sim.steward.x
            val stY = sim.steward.y + 1.10f
            val stZ = sim.steward.z
            val arcAlpha = ((bond - 0.35f) * 235f).toInt().coerceIn(45, 220)
            fillPaint.color = baseRgb or (arcAlpha shl 24)
            for (m in 1..3) {
                val u = ((m * 0.28f) + tSec * 0.65f) % 0.90f + 0.05f
                val ax = wx + (stX - wx) * u + rightX * sin(tSec * 4.2f + m * 2.1f) * 0.14f
                val ay = wy + (stY - wy) * u + sin(u * PI.toFloat()) * 0.24f
                val az = wz + (stZ - wz) * u + rightZ * cos(tSec * 4.2f + m * 2.1f) * 0.14f
                projectWorld(ax, ay, az, w, h, extX, extY, extZ, projOut2)
                if (projOut2[3] > 0.15f) {
                    canvas.drawCircle(projOut2[0], projOut2[1], max(1.6f * d, rad * 0.20f), fillPaint)
                }
            }
        }

        // 4) Soft-knee emissive bell core / sprite + 5 drifting luminous trail ember motes
        for (em in 0 until 5) {
            val u = ((em * 0.19f) + tSec * 0.55f) % 1.0f
            val exW = wx - fwdX * (0.18f + u * 0.95f) + rightX * sin(tSec * 3.8f + em * 1.9f) * 0.18f
            val eyW = wy + cos(tSec * 3.1f + em * 1.3f) * 0.12f - 0.08f * u
            val ezW = wz - fwdZ * (0.18f + u * 0.95f) + rightZ * sin(tSec * 3.8f + em * 1.9f) * 0.18f
            projectWorld(exW, eyW, ezW, w, h, extX, extY, extZ, projOut2)
            if (projOut2[3] > 0.15f) {
                val mA = ((1.0f - u) * eAlpha * 0.85f).toInt().coerceIn(16, 220)
                fillPaint.color = baseRgb or (mA shl 24)
                canvas.drawCircle(projOut2[0], projOut2[1], max(1.6f * d, rad * (0.28f - u * 0.14f)), fillPaint)
            }
        }
        if (ksSpr != null && showActiveSprites) {
            fillPaint.shader = null
            fillPaint.color = Color.argb(eAlpha, 255, 255, 255)
            val kf = ((tSec * 6.0f + eIdx).toInt()) and 3
            ksSpr.drawFrame(canvas, kf, projOut[0], projOut[1], rad * 0.95f, rad * 0.95f, tileRect, fillPaint)
        } else {
            fillPaint.color = baseRgb or (eAlpha shl 24)
            canvas.drawCircle(projOut[0], projOut[1], rad * 0.54f, fillPaint)
            fillPaint.color = Color.argb((eAlpha * 0.88f).toInt().coerceIn(35, 245), 255, 255, 255)
            canvas.drawCircle(projOut[0], projOut[1], rad * 0.24f, fillPaint)
        }
        // Wisp pop-up text labels removed for uncluttered luminous immersion.
    }

    private fun unwrapHostActivity(): android.app.Activity? {
        var ctx: android.content.Context? = context
        while (ctx is android.content.ContextWrapper) {
            if (ctx is android.app.Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }

    private fun launchSalishBoatAndDiveOverlay() {
        com.senvia.workspace.sims.SenviaWorldContinuityEngine.pendingUnderseaStartInBoatingMode = true
        com.senvia.workspace.sims.SenviaWorldContinuityEngine.pendingBoatingSpawnNearDock = true
        com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.sharedUnderwaterEngine.enterBoatingFromSurface()
        Toast.makeText(
            context,
            "⛵ Boarded RV Salish Skipper — head to the SS Salish Star buoy & tap 🤿 Dive!",
            Toast.LENGTH_SHORT,
        ).show()
        unwrapHostActivity()?.let { act ->
            com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.open(
                act,
                com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_UNDERWATER,
            )
        }
    }

    private fun drawTraversalThumbstickOverlay(canvas: Canvas, hScreen: Float, d: Float) {
        val r = 58f * d
        val cx = 76f * d
        val cy = hScreen - 76f * d
        val kx = if (stickPointerId != -1) stickKnobX else cx
        val ky = if (stickPointerId != -1) stickKnobY else cy

        fillPaint.shader = null
        fillPaint.color = 0x66081B20
        canvas.drawCircle(cx, cy, r, fillPaint)
        linePaint.color = if (stickPointerId != -1) SenviaUiChrome.ACCENT_GOLD else 0xCC63D5D8.toInt()
        linePaint.strokeWidth = 2.2f * d
        canvas.drawCircle(cx, cy, r, linePaint)
        linePaint.color = 0x4463D5D8
        linePaint.strokeWidth = 1.1f * d
        canvas.drawCircle(cx, cy, r * 0.52f, linePaint)

        fillPaint.color = if (stickPointerId != -1) SenviaUiChrome.ACCENT_GOLD else 0xDD63D5D8.toInt()
        canvas.drawCircle(kx, ky, 21f * d, fillPaint)

        if (!cleanViewMode) {
            badgePaint.color = SenviaUiChrome.TEXT_ICE
            canvas.drawText("WALK / STEER", cx - 30f * d, cy - r - 6f * d, badgePaint)
            canvas.drawText("Pinch or +/- to zoom • Drag sky/ground to look", cx + r + 12f * d, cy + 4f * d, badgePaint)
        }
    }

    private fun drawPolarResonanceWeb(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
    ) {
        val spokes = 24
        val rings = 10
        val maxR = min(extX, extZ) * 0.45f
        val centerX = extX * 0.5f
        val centerZ = extZ * 0.5f
        val pulse = (0.20f * sin(sim.solver.simTimeSec * 5.0f * 2.0f * PI.toFloat()) + 1.0f).coerceIn(0.8f, 1.25f)

        linePaint.strokeWidth = 1.0f
        for (rIdx in 1..rings) {
            val r = (rIdx.toFloat() / rings.toFloat()) * maxR
            var prevX = 0f
            var prevY = 0f
            var prevVis = false
            for (sIdx in 0..spokes) {
                val theta = (sIdx.toFloat() / spokes.toFloat()) * 2.0f * PI.toFloat()
                val wx = centerX + r * cos(theta)
                val wz = centerZ + r * sin(theta)
                sim.samplePolarWebField(wx / extX, wz / extZ, webSample)
                val dispY = sim.fieldRegistry.terrainHeightAt(wx, wz) + 0.06f + webSample[0] * 0.35f
                projectWorld(wx, dispY, wz, w, h, extX, extY, extZ, projOut)
                val vis = projOut[3] > 0f
                if (sIdx > 0 && vis && prevVis) {
                    linePaint.color = resonanceShaderColor(webSample[1], pulse)
                    canvas.drawLine(prevX, prevY, projOut[0], projOut[1], linePaint)
                }
                prevX = projOut[0]
                prevY = projOut[1]
                prevVis = vis
            }
        }
    }

    private fun resonanceShaderColor(res: Float, pulse: Float): Int {
        val c = res.coerceIn(0f, 1f)
        val gain = if (c > sim.forgivenessThreshold) pulse else 1.0f
        val r = ((76 * (1f - c) + 35 * c) * gain).toInt().coerceIn(0, 255)
        val g = ((76 * (1f - c) + 225 * c) * gain).toInt().coerceIn(0, 255)
        val b = ((82 * (1f - c) + 250 * c) * gain).toInt().coerceIn(0, 255)
        val a = (24 + (150 * c).toInt()).coerceIn(20, 185)
        return Color.argb(a, r, g, b)
    }

    private fun drawSeasonalDroplets(
        canvas: Canvas,
        w: Float,
        h: Float,
        extX: Float,
        extY: Float,
        extZ: Float,
        d: Float,
    ) {
        val windU = GroveStormWindAndRainEngine.baseWindU
        val windW = GroveStormWindAndRainEngine.baseWindW
        linePaint.strokeCap = Paint.Cap.ROUND
        for (drop in sim.droplets) {
            val surfY = sim.fieldRegistry.terrainHeightAt(drop.x, drop.z) + sim.fieldRegistry.waterDepthAt(drop.x, drop.z)
            if (drop.y > surfY + 0.07f) {
                projectWorld(drop.x, drop.y, drop.z, w, h, extX, extY, extZ, projOut)
                projectWorld(drop.x - windU * 0.045f, drop.y + 0.24f, drop.z - windW * 0.045f, w, h, extX, extY, extZ, projOut2)
                if (projOut[3] > 0.15f && projOut2[3] > 0.15f) {
                    val scD = projOut[2].coerceIn(0.03f, 18.0f)
                    linePaint.color = 0xAA8FE3FA.toInt()
                    linePaint.strokeWidth = max(0.85f, 1.15f * d * scD.coerceAtMost(1.8f))
                    canvas.drawLine(projOut2[0], projOut2[1], projOut[0], projOut[1], linePaint)
                    fillPaint.color = 0xDDF0FCFF.toInt()
                    canvas.drawCircle(projOut[0], projOut[1], max(0.75f, 0.016f * 32f * d * scD), fillPaint)
                }
            } else if (drop.rippleAge > 0f) {
                projectWorld(drop.impactX, surfY + 0.03f, drop.impactZ, w, h, extX, extY, extZ, projOut)
                if (projOut[3] > 0.15f) {
                    GroveOriginAndDodecagramSanctuary.drawDropletCrownImpactSw(
                        canvas = canvas,
                        sx = projOut[0],
                        sy = projOut[1],
                        rippleAge = drop.rippleAge,
                        projScale = projOut[2],
                        d = d,
                        fillPaint = fillPaint,
                        linePaint = linePaint,
                    )
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}

/**
 * Self-contained Sanctuary Grove 4-Solver & 6-Field Workbench mounted inside SenviaGroveActivity (`Sim` tab).
 */
class GroveSimulationPanel(
    context: Context,
    private val sim: SanctuaryGroveSimulation = GroveSimulationHub.simulation,
) : LinearLayout(context) {
    private val tf: Typeface = SenviaPreferences.activeTypeface(context)
    private val d: Float = context.resources.displayMetrics.density
    private val choreographer: Choreographer = Choreographer.getInstance()
    private var vsyncPosted: Boolean = false
    private var lastVsyncFrameNs: Long = 0L
    private var lastSimStepNs: Long = 0L
    private var running: Boolean = true
    private var attached: Boolean = false
    private var panelWindowVisible: Boolean = false
    private var registeredAudibleForeground: Boolean = false

    private fun updateForegroundAudioRegistration(shouldRegister: Boolean) {
        if (shouldRegister && !registeredAudibleForeground) {
            registeredAudibleForeground = true
            GroveSoundSynthesizer.onSanctuaryPanelVisibilityChanged(true)
        } else if (!shouldRegister && registeredAudibleForeground) {
            registeredAudibleForeground = false
            GroveSoundSynthesizer.onSanctuaryPanelVisibilityChanged(false)
        }
    }
    private var isFullScreen: Boolean = false
    private var onToggleFullScreen: (() -> Unit)? = null
    private var telemCardRef: LinearLayout? = null
    private var activeSanctuaryCategoryTab: Int = 0 // 0=Walk & World, 1=Biome & Sky, 2=Fields & Lab, 3=Shaders & Perf
    val scheduler = PredictiveCalculationScheduler()
    private val stepDtScratch = FloatArray(1)

    private val selfGrovePanelView: View = this
    private val cfgListener: SimConfigListener = object : SimConfigListener {
        override fun onSimConfigChanged() {
            openGlHardware3dEnabled = SenviaSimulatorConfig.shouldUseOpenGlHardware(scheduler.emaFrameCpuMs)
            syncOpenGlStageMode()
            if (selfGrovePanelView.isAttachedToWindow) {
                rebuildControlRows()
                viewportView.invalidate()
            }
        }
    }

    fun attachFullScreenController(fullScreen: Boolean, onToggle: () -> Unit) {
        isFullScreen = fullScreen
        onToggleFullScreen = onToggle
        layoutParams = if (fullScreen) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        viewportView.isFullScreenActive = fullScreen
        viewportView.onToggleFullScreenRequested = onToggle
        viewportStageFrame.layoutParams = if (fullScreen) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = (4f * d).roundToInt() }
        } else {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (364f * d).roundToInt()).apply { bottomMargin = (8f * d).roundToInt() }
        }
        applyCleanViewPanelVisibility()
        rebuildControlRows()
    }

    fun applyOrthoFocusFromCmd(wx: Float, wz: Float, targetZoom: Float) {
        viewportView.focusOrthoOnWorldXZ(wx, wz, targetZoom)
        syncOpenGlStageMode()
        rebuildControlRows()
        openGlSurfaceView?.requestRender()
        viewportView.invalidate()
        postDelayed({
            syncOpenGlStageMode()
            openGlSurfaceView?.requestRender()
            viewportView.invalidate()
        }, 160L)
    }

    private fun applyCleanViewPanelVisibility() {
        val hideChrome = isFullScreen || viewportView.cleanViewMode
        sparklineView.visibility = if (hideChrome) View.GONE else View.VISIBLE
        telemCardRef?.visibility = if (hideChrome) View.GONE else View.VISIBLE
        controlsContainer.visibility = View.VISIBLE
    }

    private var openGlHardware3dEnabled: Boolean = SenviaSimulatorConfig.shouldUseOpenGlHardware()
    private var lanternChipView: TextView? = null
    private var lastLanternChipText: String = ""
    private var lastLanternLitRendered: Boolean = StewardLanternLighting.lanternEnabled
    private val openGlSurfaceView: GroveOpenGlSurfaceView? = runCatching {
        GroveOpenGlSurfaceView(context, sim)
    }.getOrNull()
    private val viewportView = GroveViewportCanvasView(context, sim, tf)
    private val viewportStageFrame = FrameLayout(context)
    private val sparklineView = ThermoFluidSparklineView(context, sim, tf)

    private var glSurfaceResumed: Boolean = false

    private fun syncOpenGlStageMode() {
        val glView = openGlSurfaceView
        val activeGl = openGlHardware3dEnabled && glView != null
        viewportView.openGlOverlayOnlyMode = activeGl
        glView?.visibility = if (activeGl) View.VISIBLE else View.GONE
        if (activeGl && glView != null) {
            if (!glSurfaceResumed && attached && panelWindowVisible) {
                runCatching { glView.onResume() }
                glSurfaceResumed = true
            }
            glView.syncCameraAndModes(
                cameraMode = viewportView.cameraMode,
                cameraZoom = viewportView.cameraZoom,
                orbitYawRad = viewportView.activeOrbitYawRad,
                orbitPitchRad = viewportView.activeOrbitPitchRad,
                anatomyMode = viewportView.anatomyDisplayMode,
                showCanopy = viewportView.showCanopyTrees,
                showTapRoots = viewportView.showTapRootsXRay,
                showStreamlines = viewportView.showStreamlines,
                orthoPanX = viewportView.activeOrthoPanX,
                orthoPanZ = viewportView.activeOrthoPanZ,
            )
            glView.requestRender()
        } else if (glView != null && glSurfaceResumed) {
            runCatching { glView.onPause() }
            glSurfaceResumed = false
        }
        viewportView.invalidate()
    }
    private val ledgerReadout = TextView(context)
    private val microclimateReadout = TextView(context)
    private val entityReadout = TextView(context)
    private val controlsContainer = LinearLayout(context).apply { orientation = VERTICAL }

    private val globalPauseListener: (Boolean) -> Unit = { isPaused ->
        if (isPaused) {
            stopVsyncLoop()
            updateForegroundAudioRegistration(false)
        } else if (running && attached && panelWindowVisible) {
            updateForegroundAudioRegistration(true)
            startVsyncLoop()
        }
    }

    private val vsyncFrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!attached || !panelWindowVisible || !running || SenviaSimulatorConfig.simulationsPaused) {
                vsyncPosted = false
                if (SenviaSimulatorConfig.simulationsPaused) updateForegroundAudioRegistration(false)
                return
            }
            val dtSec = if (lastVsyncFrameNs == 0L) {
                0.0167f
            } else {
                ((frameTimeNanos - lastVsyncFrameNs) * 1.0e-9f).coerceIn(0.004f, 0.065f)
            }
            lastVsyncFrameNs = frameTimeNanos

            val frameStartNs = System.nanoTime()
            val activeLod = SenviaSimulatorConfig.resolveActiveLodTier(scheduler.emaFrameCpuMs)
            val predMode = SenviaSimulatorConfig.predictorModeCached
            sim.resolutionHierarchy.budgetPreset = when (activeLod) {
                SimLodPreset.LOD_LOW -> RhpBudgetPreset.CONSTRAINED_LOAD
                SimLodPreset.LOD_MEDIUM -> RhpBudgetPreset.BALANCED_GROVE
                else -> RhpBudgetPreset.MICROSCOPE_BENCH
            }

            if (running) {
                val nearbyWater = sim.fieldRegistry.waterDepthAt(sim.steward.x, sim.steward.z)
                val rainLevel = if (sim.skyClouds.isPrecipitating) 0.72f else 0f
                GroveSoundSynthesizer.updateSanctuaryNatureSoundscape(
                    biome = SenviaNoaaBiomeAndWorldManager.activeBiome,
                    windMps = SenviaNoaaBiomeAndWorldManager.noaaWindSpeedMps,
                    rain01 = rainLevel,
                    sunDirY = sim.solarTracker.sunDirY,
                    nearbyWaterDepthM = nearbyWater,
                    simTimeSec = sim.solver.simTimeSec,
                )
                val minStepIntervalNs = SenviaSimulatorConfig.computeEffectiveFrameDelayMs(scheduler.emaFrameCpuMs) * 1_000_000L
                val shouldStepPhysics = lastSimStepNs == 0L || (frameTimeNanos - lastSimStepNs) >= minStepIntervalNs
                synchronized(sim.renderSyncLock) {
                    viewportView.stepSmoothCameraState(dtSec)
                    if (shouldStepPhysics) {
                        lastSimStepNs = frameTimeNanos
                        scheduler.beginRenderedFrame()
                        val due = scheduler.pollDueSubsteps(PredictiveCalculationScheduler.STRATUM_FAST_DYNAMICS, predMode, stepDtScratch)
                        if (due > 0) {
                            sim.stepSimulation()
                            scheduler.commitStateAndPredictNextInterval(
                                stratum = PredictiveCalculationScheduler.STRATUM_FAST_DYNAMICS,
                                mode = predMode,
                                s0 = sim.steward.x / 36.0f,
                                s1 = sim.steward.z / 36.0f,
                                s2 = sim.solarTracker.sunDirY,
                                s3 = sim.fogEngine.fogDensityNorm,
                            )
                        }
                        scheduler.endRenderedFrame(frameStartNs)
                        viewportView.activeFrameCpuMsHint = scheduler.emaFrameCpuMs
                    }

                    // Update 3rd-person camera rig BEFORE triggering OpenGL ES 2.0 frame so view & Steward stay 0-lag locked!
                    if (viewportView.cameraMode == GroveCameraMode.THIRD_PERSON) {
                        sim.thirdPersonRig.updateRig(
                            steward = sim.steward,
                            registry = sim.fieldRegistry,
                            vol = sim.volumetricCycle,
                            zoom = viewportView.cameraZoom,
                            userDraggingLook = viewportView.isUserDraggingLookGesture(),
                        )
                    }

                    if (openGlHardware3dEnabled && openGlSurfaceView != null) {
                        openGlSurfaceView.syncCameraAndModes(
                            cameraMode = viewportView.cameraMode,
                            cameraZoom = viewportView.cameraZoom,
                            orbitYawRad = viewportView.activeOrbitYawRad,
                            orbitPitchRad = viewportView.activeOrbitPitchRad,
                            anatomyMode = viewportView.anatomyDisplayMode,
                            showCanopy = viewportView.showCanopyTrees,
                            showTapRoots = viewportView.showTapRootsXRay,
                            showStreamlines = viewportView.showStreamlines,
                            orthoPanX = viewportView.activeOrthoPanX,
                            orthoPanZ = viewportView.activeOrthoPanZ,
                        )
                    }
                }
                if (openGlHardware3dEnabled && openGlSurfaceView != null) {
                    openGlSurfaceView.requestRender()
                }
                viewportView.invalidate()
                if (shouldStepPhysics && sparklineView.visibility == View.VISIBLE && sim.solver.stepCount % 2L == 0L) {
                    sparklineView.invalidate()
                }
                if (shouldStepPhysics && telemCardRef?.visibility == View.VISIBLE && sim.solver.stepCount % 12L == 0L) {
                    refreshReadouts()
                }
                if (shouldStepPhysics && sim.solver.stepCount % 10L == 0L) {
                    val curLanLbl = StewardLanternLighting.chipLabel()
                    val curLanLit = StewardLanternLighting.lanternEnabled
                    if (curLanLit != lastLanternLitRendered) {
                        rebuildControlRows()
                    } else if (curLanLbl != lastLanternChipText) {
                        lastLanternChipText = curLanLbl
                        lanternChipView?.text = curLanLbl
                    }
                }
            }

            if (attached && panelWindowVisible) {
                choreographer.postFrameCallback(this)
            } else {
                vsyncPosted = false
            }
        }
    }

    private fun startVsyncLoop() {
        if (!vsyncPosted && attached && panelWindowVisible) {
            vsyncPosted = true
            lastVsyncFrameNs = 0L
            choreographer.postFrameCallback(vsyncFrameCallback)
        }
    }

    private fun stopVsyncLoop() {
        if (vsyncPosted) {
            choreographer.removeFrameCallback(vsyncFrameCallback)
            vsyncPosted = false
        }
    }

    init {
        orientation = VERTICAL
        SenviaSimulatorConfig.sync(context)
        openGlHardware3dEnabled = SenviaSimulatorConfig.shouldUseOpenGlHardware()
        layoutParams = if (isFullScreen) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        viewportView.isFullScreenActive = isFullScreen
        viewportView.onToggleFullScreenRequested = onToggleFullScreen
        viewportView.onCleanViewToggled = {
            applyCleanViewPanelVisibility()
            rebuildControlRows()
        }
        viewportStageFrame.layoutParams = if (isFullScreen) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = (4f * d).roundToInt() }
        } else {
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (364f * d).roundToInt(),
            ).apply { bottomMargin = (8f * d).roundToInt() }
        }
        if (openGlSurfaceView != null) {
            openGlSurfaceView.visibility = View.GONE
            viewportStageFrame.addView(
                openGlSurfaceView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        viewportView.setBackgroundColor(Color.TRANSPARENT)
        viewportStageFrame.addView(
            viewportView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        addView(viewportStageFrame)
        syncOpenGlStageMode()

        sparklineView.visibility = if (isFullScreen) View.GONE else View.VISIBLE
        sparklineView.layoutParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (82f * d).roundToInt(),
        ).apply { bottomMargin = (8f * d).roundToInt() }
        addView(sparklineView)

        addView(controlsContainer)
        rebuildControlRows()

        val telemCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 16f, 1)
            setPadding((14f * d).roundToInt(), (10f * d).roundToInt(), (14f * d).roundToInt(), (10f * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6f * d).roundToInt()
            }
        }
        ledgerReadout.apply {
            typeface = tf
            textSize = 10.8f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
        }
        microclimateReadout.apply {
            typeface = tf
            textSize = 10.4f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, (5f * d).roundToInt(), 0, 0)
        }
        entityReadout.apply {
            typeface = tf
            textSize = 10.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (5f * d).roundToInt(), 0, 0)
        }
        telemCardRef = telemCard
        telemCard.visibility = if (isFullScreen) View.GONE else View.VISIBLE
        telemCard.addView(ledgerReadout)
        telemCard.addView(microclimateReadout)
        telemCard.addView(entityReadout)
        addView(telemCard)

        refreshReadouts()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        GroveWorldInspectorAndMicroEcology.activePanelRef = java.lang.ref.WeakReference(this)
        attached = true
        panelWindowVisible = (this.windowVisibility == View.VISIBLE)
        updateForegroundAudioRegistration(panelWindowVisible)
        if (openGlHardware3dEnabled && !glSurfaceResumed) {
            runCatching { openGlSurfaceView?.onResume() }
            glSurfaceResumed = (openGlSurfaceView != null)
        }
        SenviaSimulatorConfig.addListener(cfgListener)
        SenviaSimulatorConfig.registerSimPauseListener(globalPauseListener)
        stopVsyncLoop()
        if (running && !SenviaSimulatorConfig.simulationsPaused) startVsyncLoop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        panelWindowVisible = (visibility == View.VISIBLE)
        val isVis = panelWindowVisible && attached
        updateForegroundAudioRegistration(isVis)
        if (!isVis) {
            stopVsyncLoop()
            if (glSurfaceResumed) {
                runCatching { openGlSurfaceView?.onPause() }
                glSurfaceResumed = false
            }
        } else if (attached) {
            if (openGlHardware3dEnabled && !glSurfaceResumed) {
                runCatching { openGlSurfaceView?.onResume() }
                glSurfaceResumed = (openGlSurfaceView != null)
            }
            rebuildControlRows()
            startVsyncLoop()
        }
    }

    override fun onDetachedFromWindow() {
        attached = false
        stopVsyncLoop()
        updateForegroundAudioRegistration(false)
        if (glSurfaceResumed) {
            runCatching { openGlSurfaceView?.onPause() }
            glSurfaceResumed = false
        }
        SenviaSimulatorConfig.removeListener(cfgListener)
        SenviaSimulatorConfig.unregisterSimPauseListener(globalPauseListener)
        sim.setThumbstickAxes(0f, 0f, 0f)
        super.onDetachedFromWindow()
    }

    private fun chip(label: String, active: Boolean, strokeCol: Int, onClick: () -> Unit): Button {
        val liveTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        val fs = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val qMinW = (resources.displayMetrics.widthPixels.coerceAtLeast(320) * 0.25f).roundToInt()
        return Button(context).apply {
            text = label
            typeface = liveTf
            textSize = 13.0f * fs
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            minWidth = qMinW
            minimumWidth = qMinW
            setPadding((10f * d).roundToInt(), (9f * d).roundToInt(), (10f * d).roundToInt(), (9f * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                fillColor = if (active) 0xFF1A525C.toInt() else 0xFF0A1E26.toInt(),
                strokeColor = if (active) strokeCol else SenviaUiChrome.BORDER_TEAL,
                radiusPx = 12f * d,
                strokeWidthPx = 2,
            )
            setTextColor(if (active) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins((3f * d).roundToInt(), 0, (3f * d).roundToInt(), 0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun hRow(): Pair<HorizontalScrollView, LinearLayout> {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sc = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (2f * d).roundToInt(), 0, (4f * d).roundToInt())
            addView(row)
        }
        return sc to row
    }

    private fun wRow(): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, (2 * d).roundToInt(), 0, (2 * d).roundToInt())
    }

    private fun flexChip(label: String, active: Boolean, strokeCol: Int, onClick: () -> Unit): Button =
        chip(label, active, strokeCol, onClick).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding((6 * d).roundToInt(), (9 * d).roundToInt(), (6 * d).roundToInt(), (9 * d).roundToInt())
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
            }
        }

    private fun showGroveLayersAndShadersDialog() {
        val s = sim.solver
        val sv = android.widget.ScrollView(context).apply { setBackgroundColor(0xFF051218.toInt()) }
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        sv.addView(col)
        var refreshDialog: (() -> Unit)? = null

        fun secHdr(title: String) {
            col.addView(TextView(context).apply {
                typeface = tf
                textSize = 10.6f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = title
                setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
            })
        }

        fun gridRow(items: List<Triple<String, Boolean, () -> Unit>>) {
            val row = wRow()
            for ((lbl, act, fn) in items) {
                row.addView(flexChip(lbl, act, if (act) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN) {
                    fn()
                    rebuildControlRows()
                    viewportView.invalidate()
                    sparklineView.invalidate()
                    refreshReadouts()
                    refreshDialog?.invoke()
                })
            }
            col.addView(row)
        }

        refreshDialog = {
            col.removeAllViews()
            secHdr("WORLD LAYERS, WEATHER & ATMOSPHERE (Tab $activeSanctuaryCategoryTab)")
            gridRow(listOf(
                Triple("Field: ${viewportView.fieldOverlayMode.label}", viewportView.fieldOverlayMode != GroveFieldOverlayMode.NONE) {
                    val modes = GroveFieldOverlayMode.values()
                    viewportView.fieldOverlayMode = modes[(viewportView.fieldOverlayMode.ordinal + 1) % modes.size]
                },
                Triple("Canopy", viewportView.showCanopyTrees) { viewportView.showCanopyTrees = !viewportView.showCanopyTrees },
                Triple("Roots X-Ray", viewportView.showTapRootsXRay) { viewportView.showTapRootsXRay = !viewportView.showTapRootsXRay },
            ))
            gridRow(listOf(
                Triple("Sprites", viewportView.showActiveSprites) { viewportView.showActiveSprites = !viewportView.showActiveSprites },
                Triple("Streamlines", viewportView.showStreamlines) { viewportView.showStreamlines = !viewportView.showStreamlines },
                Triple("Plumes", viewportView.showPlumeParticles) { viewportView.showPlumeParticles = !viewportView.showPlumeParticles },
                Triple("Resonance", viewportView.showResonanceWeb) { viewportView.showResonanceWeb = !viewportView.showResonanceWeb },
            ))
            gridRow(listOf(
                Triple(GroveStormWindAndRainEngine.stormBadgeLabel(sim.skyClouds), GroveStormWindAndRainEngine.stormIntensity01 > 0.30f) {
                    val msg = GroveStormWindAndRainEngine.cycleStormBoostPreset(sim)
                    sim.stepSimulation()
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                },
                Triple(if (sim.sanctuaryCandleLit) "Candle: 65W" else "Candle: OFF", sim.sanctuaryCandleLit) {
                    sim.sanctuaryCandleLit = !sim.sanctuaryCandleLit
                },
                Triple("+Grow Trees", false) {
                    sim.advanceTreeGrowthSeason(1.0f)
                    viewportView.invalidate()
                    openGlSurfaceView?.requestRender()
                    refreshReadouts()
                    Toast.makeText(context, "Grew & remodeled grove trees (Season +${sim.grownSeasonsCount})", Toast.LENGTH_SHORT).show()
                },
            ))

            secHdr("SHADERS, LIGHT RIG & RAY-TRACE PIPELINE")
            gridRow(listOf(
                Triple(sim.rasterEffects.shaderMode.label, true) { sim.cycleShaderMode() },
                Triple(sim.lightRegistry.lightRigPreset.label, true) { sim.cycleLightRigPreset() },
            ))
            gridRow(listOf(
                Triple(sim.cleanRayTracer.mirrorMode.label, sim.cleanRayTracer.mirrorMode == GroveRayTraceMirrorMode.RAY_TRACED_REFLECTIONS) { sim.cycleRayTraceMirrorMode() },
                Triple(sim.rasterEffects.rasterMode.label, sim.rasterEffects.rasterMode == GroveRasterEffectMode.SUPEREAGLE_2X_BLOOM) { sim.cycleRasterEffectMode() },
            ))
            gridRow(listOf(
                Triple(sim.rasterEffects.toneProfile.label, sim.rasterEffects.toneProfile != GroveDisplayFidelityProfile.WARM_BALANCED) { sim.cycleDisplayFidelityProfile() },
                Triple("Inspect WGSL/GLSL", false) {
                    val preview = sim.rasterEffects.inspectBundledShaderSource(context)
                    Toast.makeText(context, preview, Toast.LENGTH_LONG).show()
                },
            ))

            secHdr("INTERACTION BRUSH & MULTIGRAPH / SOLVER")
            gridRow(GroveSimBrushMode.values().map { bm ->
                Triple(bm.label, viewportView.brushMode == bm) { viewportView.brushMode = bm }
            })
            val doe = sim.animalGraphs.firstOrNull()
            val doeStrained = doe != null && doe.impairments.isNotEmpty()
            gridRow(listOf(
                Triple(sim.resolutionHierarchy.budgetPreset.label, true) {
                    val presets = RhpBudgetPreset.values()
                    sim.resolutionHierarchy.budgetPreset = presets[(sim.resolutionHierarchy.budgetPreset.ordinal + 1) % presets.size]
                    sim.stepSimulation()
                },
                Triple(if (sim.resolutionHierarchy.mipFilteringEnabled) "Mip: Trilinear" else "Mip: OFF (768x1080)", !sim.resolutionHierarchy.mipFilteringEnabled) {
                    sim.resolutionHierarchy.mipFilteringEnabled = !sim.resolutionHierarchy.mipFilteringEnabled
                    sim.stepSimulation()
                },
                Triple("Graph: ${sim.activeGraphLayerView.label}", true) {
                    val views = AnimalGraphLayerView.values()
                    sim.activeGraphLayerView = views[(sim.activeGraphLayerView.ordinal + 1) % views.size]
                },
            ))
            gridRow(listOf(
                Triple(if (doeStrained) "Heal Doe Limb" else "Sim Limb Strain", doeStrained) {
                    if (doe != null) {
                        if (doe.impairments.isNotEmpty()) doe.clearImpairments()
                        else doe.applyLimbImpairment(limbBoneId = 7, label = "Front-Left Fetlock Strain")
                    }
                },
                Triple("Sigmoid: ${sim.sigmoidModel.label}", true) {
                    val vals = SigmoidFidelityModel.values()
                    sim.sigmoidModel = vals[(sim.sigmoidModel.ordinal + 1) % vals.size]
                },
                Triple(sim.volumetricCycle.barometricPreset.label, sim.volumetricCycle.surfacePressurePsi > 20f) {
                    sim.cycleBarometricPressure()
                },
            ))
            gridRow(listOf(
                Triple(sim.volumetricCycle.dimensionalMode.label, sim.volumetricCycle.dimensionalMode != GroveDimensionalModelMode.DIM_3D_VOLUMETRIC) {
                    sim.cycleDimensionalModelMode()
                },
                Triple(sim.solarTracker.chronometer.mode.label, sim.solarTracker.chronometer.mode == SolarChronometryMode.LIVE_WALL_CLOCK_SYNC) {
                    sim.cycleSolarChronometryMode()
                },
                Triple(sim.thirdPersonRig.framingPreset.label, true) {
                    sim.cycleThirdPersonFraming()
                },
            ))

            secHdr("PDE GRID, VALIDATION & DATA EXPORT")
            gridRow(intArrayOf(16, 24, 32).map { gSize ->
                val activeGrid = s.sizeX == gSize && s.sizeZ == gSize
                Triple("Grid ${gSize}x16x${gSize}", activeGrid) {
                    val cellXZ = 36.0f / gSize.toFloat()
                    s.reallocateGrid(gSize, 16, gSize, cellXZ, 1.25f, cellXZ, useTrilinear = true)
                    sim.fractalGrowthSolver.step(sim.fieldRegistry, sim.treeEntities, sim.steward, dt = 0.04f, forceFullRebuild = true, rhpManager = sim.resolutionHierarchy)
                    sim.fieldRegistry.energyLedger.resetBaseline(sim.fieldRegistry.computeTotalStoredEnergyJoules())
                }
            })
            gridRow(listOf(
                Triple("📊 Soak Lattice", false) {
                    val act = context as? android.app.Activity
                    if (act != null) GroveSelfObserverBridge.openIntegrityLatticeDialog(act, sim)
                    else Toast.makeText(context, sim.selfObserver.flushImmediateJsonlSnapshot(sim, context), Toast.LENGTH_LONG).show()
                },
                Triple("Validate World", false) {
                    val issues = sim.validateWorld()
                    val msg = if (issues.isEmpty()) {
                        "Sanctuary Grove valid (${s.getCellCount()} cells, Energy Ledger E_err=${String.format(Locale.US, "%+.2fJ", sim.fieldRegistry.energyLedger.energyErrorJ)})."
                    } else issues.joinToString("\n")
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                },
                Triple("Export CSV + World JSON", false) {
                    runCatching {
                        val res = sim.exportSnapshot(context)
                        Toast.makeText(
                            context,
                            "Exported temperature.csv, velocity.csv, humidity.csv & energy_ledger.json (${res.cellCount} cells) -> ${res.exportDirPath}",
                            Toast.LENGTH_LONG,
                        ).show()
                    }.onFailure { err ->
                        Toast.makeText(context, "Export failed: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                },
            ))
            gridRow(listOf(
                Triple("Step +1", false) { sim.stepSimulation() },
                Triple("Reset Grove", false) {
                    s.resetFields()
                    sim.seedCanonicalSanctuaryWorld()
                },
            ))
        }

        refreshDialog?.invoke()
        android.app.AlertDialog.Builder(context)
            .setTitle("🔬 Sanctuary Layers, Shaders & Solver")
            .setView(sv)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun rebuildControlRows() {
        viewportView.onCleanViewChanged = {
            applyCleanViewPanelVisibility()
            rebuildControlRows()
        }
        viewportView.onOpenMathExplorerRequested = {
            showStewardMathematicalFieldExplorerDialog()
        }
        applyCleanViewPanelVisibility()
        controlsContainer.removeAllViews()
        val s = sim.solver

        // 100%-Visible Single-Row Toggle Bar + 🧰 Toolbox Dropdown for All Non-Toggle Actions (Zero Off-Screen Overflow!)
        val topVisRow1 = wRow()
        topVisRow1.addView(flexChip(SenviaSimulatorConfig.renderBackendCached.shortLabel, openGlHardware3dEnabled, 0xFF38BDF8.toInt()) {
            if (openGlSurfaceView == null) {
                Toast.makeText(context, "OpenGL ES 2.0 unavailable — running Enhanced Software 3D+", Toast.LENGTH_SHORT).show()
            } else {
                SenviaSimulatorConfig.cycleRenderBackend(context)
                openGlHardware3dEnabled = SenviaSimulatorConfig.shouldUseOpenGlHardware(scheduler.emaFrameCpuMs)
                syncOpenGlStageMode()
                rebuildControlRows()
            }
        })
        topVisRow1.addView(flexChip(if (GroveSoundSynthesizer.enabled) "🔊 Sound" else "🔇 Mute", GroveSoundSynthesizer.enabled, 0xFF69F0AE.toInt()) {
            GroveSoundSynthesizer.enabled = !GroveSoundSynthesizer.enabled
            GroveSoundSynthesizer.userMutedSanctuaryAudio = !GroveSoundSynthesizer.enabled
            if (GroveSoundSynthesizer.enabled) {
                GroveSoundSynthesizer.triggerPacificChorusFrogRibbit(1.0f)
            } else {
                SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.SANCTUARY_NATURE)
            }
            rebuildControlRows()
        })
        val lanternLbl = StewardLanternLighting.chipLabel()
        val lanternLitNow = StewardLanternLighting.lanternEnabled
        val lanternAccent = if (StewardLanternLighting.state == StewardLanternLighting.LanternState.EMPTY_NEEDS_FUEL) {
            0xFFEF4444.toInt()
        } else {
            SenviaUiChrome.ACCENT_GOLD
        }
        val lanternChip = flexChip(lanternLbl, lanternLitNow, lanternAccent) {
            val statusMsg = StewardLanternLighting.toggleOrRefillFromUi(sim)
            if (statusMsg.contains("Refilled")) {
                Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
            }
            rebuildControlRows()
            openGlSurfaceView?.requestRender()
            viewportView.invalidate()
        }
        lanternChipView = lanternChip
        lastLanternChipText = lanternLbl
        lastLanternLitRendered = lanternLitNow
        topVisRow1.addView(lanternChip)
        topVisRow1.addView(flexChip(if (viewportView.cleanViewMode) "✦ Clean View" else "✦ Labels ON", viewportView.cleanViewMode, SenviaUiChrome.ACCENT_GOLD) {
            viewportView.cleanViewMode = !viewportView.cleanViewMode
            applyCleanViewPanelVisibility()
            rebuildControlRows()
            viewportView.invalidate()
        })
        val cinMistOn = sim.fogEngine.cinematicMistEnabled || (openGlSurfaceView?.glRenderer?.cinematicForestEnabled == true)
        topVisRow1.addView(flexChip(if (cinMistOn) "🌫 Mist ON" else "🌫 Mist", cinMistOn, 0xFF22D3EE.toInt()) {
            val nextMist = !cinMistOn
            sim.fogEngine.cinematicMistEnabled = nextMist
            val r = openGlSurfaceView?.glRenderer
            if (r != null) {
                r.cinematicForestEnabled = nextMist
                openGlSurfaceView?.requestRender()
            }
            rebuildControlRows()
            viewportView.invalidate()
        })
        topVisRow1.addView(flexChip(if (running) "❚❚ Hold" else "▶ Play", running, SenviaUiChrome.PRIMARY_CYAN) {
            running = !running
            if (running && !SenviaSimulatorConfig.simulationsPaused) startVsyncLoop() else stopVsyncLoop()
            rebuildControlRows()
        })

        val stage116CompatToolboxTag = "🧰 Toolbox ▾"
        val toolboxBtn = flexChip("⚙ Tools ▾", true, SenviaUiChrome.ACCENT_GOLD) {}.apply { tag = stage116CompatToolboxTag }
        toolboxBtn.setOnClickListener { anchor ->
            val s = sim.fieldRegistry
            val cats = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "🧭 View & Fauna",
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                val topMath = detectStewardProximityMathTopics(sim).firstOrNull()
                                if (topMath != null) "${topMath.chipLabel} — ${topMath.title}" else "∑ Math — Proximity Explorer"
                            },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) { showStewardMathematicalFieldExplorerDialog() },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🗺 Orthographic Map" },
                            activeProvider = { viewportView.cameraMode == GroveCameraMode.TOP_DOWN_ORTHO },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            viewportView.cameraMode = GroveCameraMode.TOP_DOWN_ORTHO
                            viewportView.setCameraZoomLevel(1.25f)
                            syncOpenGlStageMode()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🔍 Inspect Mode: ${if (GroveWorldInspectorAndMicroEcology.inspectModeEnabled) "ON" else "OFF"}" },
                            activeProvider = { GroveWorldInspectorAndMicroEcology.inspectModeEnabled },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            GroveWorldInspectorAndMicroEcology.inspectModeEnabled = !GroveWorldInspectorAndMicroEcology.inspectModeEnabled
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🐛 Find Millipede / 🕷 Spider" },
                            accentArgb = 0xFF34D399.toInt(),
                            closeOnSelect = true,
                        ) {
                            val nextKind = if (GroveWorldInspectorAndMicroEcology.activeInspection?.id?.startsWith("bug:") == true &&
                                GroveWorldInspectorAndMicroEcology.activeInspection?.title?.contains("Millipede") == true
                            ) "spider" else "millipede"
                            GroveWorldInspectorAndMicroEcology.inspectTargetByKind(sim, nextKind)?.let { rec ->
                                viewportView.focusOrthoOnWorldXZ(rec.worldX, rec.worldZ, rec.lookCloserZoom)
                                syncOpenGlStageMode()
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏛 View Sanctuary Citadel" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            GroveWorldInspectorAndMicroEcology.inspectTargetByKind(sim, "citadel")?.let { rec ->
                                viewportView.focusOrthoOnWorldXZ(rec.worldX, rec.worldZ, 2.8f)
                                syncOpenGlStageMode()
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📷 Camera: ${viewportView.cameraMode.label}" },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            val modes = GroveCameraMode.values()
                            viewportView.cameraMode = modes[(viewportView.cameraMode.ordinal + 1) % modes.size]
                            if (viewportView.cameraMode == GroveCameraMode.THIRD_PERSON) {
                                sim.thirdPersonRig.updateRig(sim.steward, sim.fieldRegistry, sim.volumetricCycle, viewportView.cameraZoom, false)
                            }
                            syncOpenGlStageMode()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                val anatLabel = if (viewportView.showAnimalSkeletonXRay) "Skeleton X-Ray" else viewportView.anatomyDisplayMode.label
                                "🦴 Anatomy: $anatLabel"
                            },
                            activeProvider = { viewportView.anatomyDisplayMode != AnimalAnatomyDisplayMode.COAT_FUR_FEATHERS },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            val modes = AnimalAnatomyDisplayMode.values()
                            viewportView.anatomyDisplayMode = modes[(viewportView.anatomyDisplayMode.ordinal + 1) % modes.size]
                            viewportView.showAnimalSkeletonXRay = (viewportView.anatomyDisplayMode == AnimalAnatomyDisplayMode.SKELETON_MUSCLE_XRAY)
                            syncOpenGlStageMode()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏷 Animal Names: ${if (viewportView.showAnimalNames) "ON" else "OFF"}" },
                            activeProvider = { viewportView.showAnimalNames },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            viewportView.showAnimalNames = !viewportView.showAnimalNames
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🛢 Refill Lantern Oil (${(StewardLanternLighting.fuelLevel01 * 100f).roundToInt()}% → 100%)" },
                            activeProvider = { StewardLanternLighting.fuelLevel01 < 0.99f },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            SanctuaryStewardshipQuestEngine.hasBrassLantern = true
                            StewardLanternLighting.refillFuel(1.0f)
                            StewardLanternLighting.stepFuelAndSyncState(sim.steward, hasEquippedLantern = true, dtSec = 0f, simTimeSec = sim.solver.simTimeSec)
                            rebuildControlRows()
                            viewportView.invalidate()
                            Toast.makeText(context, "🛢 Lantern oil refilled to 100%", Toast.LENGTH_SHORT).show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📖 Field Guides & Handbooks" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            (context as? Activity)?.let { act ->
                                com.senvia.workspace.docs.SenviaFieldGuidesAndHandbooks.showFieldGuidesDialog(
                                    act,
                                    SenviaPreferences.activeTypeface(act),
                                    onNavigateBiome = { b ->
                                        SenviaNoaaBiomeAndWorldManager.activeBiome = b
                                        SenviaNoaaBiomeAndWorldManager.noaaStationCode = b.noaaStationId
                                        SenviaNoaaBiomeAndWorldManager.noaaTempC = b.defaultTempC
                                        SenviaNoaaBiomeAndWorldManager.noaaHumidity01 = b.defaultHumidity01
                                        SenviaNoaaBiomeAndWorldManager.noaaWindSpeedMps = b.defaultWindMps
                                        SenviaNoaaBiomeAndWorldManager.applyProceduralSectorToSimulation(sim, SenviaNoaaBiomeAndWorldManager.sectorX, SenviaNoaaBiomeAndWorldManager.sectorZ)
                                        viewportView.invalidate()
                                    },
                                    onLaunchCabLive = { archId ->
                                        com.senvia.workspace.cad.SenviaCabLiveBuildAnimator.startLiveAnimatedCabBuild(
                                            act,
                                            SenviaPreferences.activeTypeface(act),
                                            archId,
                                        )
                                    },
                                )
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏛 World Heritage Monument" },
                            activeProvider = { SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId != null },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            val opts = listOf(null to "Biome Vernacular Structure (Default)") +
                                SenviaBiomeStructuresAndWorldHeritage.WORLD_HERITAGE_LOCALES.map { it.id to it.title }
                            android.app.AlertDialog.Builder(context)
                                .setTitle("🏛 Place World Heritage Site")
                                .setItems(opts.map { it.second }.toTypedArray()) { _, which ->
                                    SenviaWorldHeritageAndSiteGrading.activateHeritageOrBiomeSite(sim, opts[which].first)
                                    viewportView.invalidate()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🧭 Walk → Landmark / Gateways ▾" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            SanctuaryTraversalDropdownMenu.showDropdown(
                                context = context,
                                anchor = anchor,
                                viewportView = viewportView,
                                sim = sim,
                                initialCategoryIdx = 2,
                            ) {
                                syncOpenGlStageMode()
                                rebuildControlRows()
                                openGlSurfaceView?.requestRender()
                                viewportView.invalidate()
                                refreshReadouts()
                            }
                        },
                    ),
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "🌍 World & Seasons",
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    items = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🧭 Traverse Area: ${SenviaNoaaBiomeAndWorldManager.activeBiome.title} (${SenviaNoaaBiomeAndWorldManager.sectorX},${SenviaNoaaBiomeAndWorldManager.sectorZ}) ▾" },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            SanctuaryTraversalDropdownMenu.showDropdown(
                                context = context,
                                anchor = anchor,
                                viewportView = viewportView,
                                sim = sim,
                                initialCategoryIdx = 0,
                            ) {
                                syncOpenGlStageMode()
                                rebuildControlRows()
                                openGlSurfaceView?.requestRender()
                                viewportView.invalidate()
                                refreshReadouts()
                            }
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                val ph = sim.microEcology.phenology
                                val modeTag = if (sim.microEcology.calendarSynced) "📅 ${ph.calendarDateLabel}" else "Manual"
                                "🌦 ${ph.season.shortCode} ($modeTag • Bud ${(ph.budSwelling01 * 100f).roundToInt()}%)"
                            },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            sim.cycleSeason()
                            SenviaNoaaBiomeAndWorldManager.activeSeason = sim.microEcology.currentSeason
                            sim.stepSimulation()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "☔ Weather: ${sim.skyClouds.weatherMode.label}" },
                            activeProvider = { true },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            sim.cycleWeatherMode()
                            sim.stepSimulation()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                val cm = (sim.skyClouds.snowAccumulationMeters * 100f).roundToInt()
                                if (!SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()) {
                                    "❄ Snowfall: Warm Biome (0 cm)"
                                } else {
                                    "❄ ${sim.skyClouds.snowfallIntensity.label} ($cm cm)"
                                }
                            },
                            activeProvider = { sim.skyClouds.snowfallIntensity != GroveSnowfallIntensity.NONE },
                            accentArgb = 0xFFE0F2FE.toInt(),
                        ) {
                            val nextSnow = sim.cycleSnowfallIntensity()
                            sim.stepSimulation()
                            openGlSurfaceView?.requestRender()
                            val msg = if (!SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()) {
                                "No snowfall in Desert / Tropical Jungle biomes"
                            } else {
                                "${nextSnow.label} (accumulating to ${(nextSnow.targetDepthM * 100f).roundToInt()} cm)"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = {
                                val play = SenviaNoaaBiomeAndWorldManager.noaaTimelinePlaybackActive
                                if (play) "⏪▶ NOAA Timeline: PLAYING (${SenviaNoaaBiomeAndWorldManager.currentSynopticSnapshot().label})"
                                else "⏪▶ NOAA History→Forecast Playback: OFF"
                            },
                            activeProvider = { SenviaNoaaBiomeAndWorldManager.noaaTimelinePlaybackActive },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            val active = SenviaNoaaBiomeAndWorldManager.toggleNoaaTimelinePlayback()
                            Toast.makeText(
                                context,
                                if (active) "Playing NOAA History → Forecast forward (clouds & fronts roll in dynamically)" else "NOAA Timeline Playback paused",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📦 Drop Physics Obj (Toss in Grove)" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            val dropped = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.dropPhysicsPropInFrontOfSteward(context, sim, tossForwardSpeedMps = 2.6f)
                            openGlSurfaceView?.requestRender()
                            Toast.makeText(
                                context,
                                "📦 Dropped '${dropped.title}' with live gravity, friction & buoyancy!",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌳 +Grow Trees (Season +${sim.grownSeasonsCount})" },
                            accentArgb = 0xFF34D399.toInt(),
                        ) {
                            sim.advanceTreeGrowthSeason(1.0f)
                            openGlSurfaceView?.requestRender()
                            Toast.makeText(context, "Remodeled grove trees (Season +${sim.grownSeasonsCount})", Toast.LENGTH_SHORT).show()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "☀ Sun +2h • Moon: ${GroveCelestialNightSkyAndLunarPhases.activePreset.shortChip}" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        ) {
                            sim.advanceSolarClockHours(2.0f)
                            GroveCelestialNightSkyAndLunarPhases.cycleMoonPhasePreset()
                        },
                        SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌍 Biome & NOAA Weather Editor (${SenviaNoaaBiomeAndWorldManager.activeBiome.noaaStationId})" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            (context as? Activity)?.let { act ->
                                SenviaNoaaBiomeAndWorldManager.showWorldAndBiomeEditorDialog(act, sim) {
                                    rebuildControlRows()
                                    viewportView.invalidate()
                                }
                            }
                        },
                    ),
                ),
                SenviaTwoLayerToolboxPopup.ToolboxCategory(
                    title = "🔬 Studios & Tools",
                    accentArgb = 0xFF38BDF8.toInt(),
                    items = buildList {
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🔍 Inspect & Adapt Objects (Is the Tea Hot?)" },
                            accentArgb = 0xFF34D399.toInt(),
                            closeOnSelect = true,
                        ) {
                            (context as? Activity)?.let { act ->
                                SenviaWorldObjectRegistry.showObjectInspectorDialog(act) {
                                    viewportView.invalidate()
                                }
                            }
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🌿 Quadrivium Growth Lab (0·1·φ·π)" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            (context as? Activity)?.let { act ->
                                SenviaQuadriviumService.showQuadriviumGrowthLabDialog(act, sim) { objFile ->
                                    com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.open(act, objFile)
                                }
                            }
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🐸 Call Frogs • 🎐 Wind Chimes • 🔔 Bells" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        ) {
                            GroveSoundSynthesizer.enabled = true
                            sim.pondFrogSystem.triggerChorusCallAndLeap(sim.fieldRegistry, -1)
                            GroveSoundSynthesizer.triggerWindChimes(0.75f)
                            GroveSoundSynthesizer.triggerKoshiBell(((System.currentTimeMillis() / 1000L) % 4L).toInt())
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🔬 Layers, Shaders, Brushes & Export..." },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) { showGroveLayersAndShadersDialog() })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "📐 3D .OBJ Studio / Animals" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            (context as? Activity)?.let { act ->
                                com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay.open(act)
                            }
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "✦ Walk to The Origin (0·1·φ·π)" },
                            accentArgb = 0xFF38F8FF.toInt(),
                            closeOnSelect = true,
                        ) {
                            val xz = FloatArray(2)
                            GroveOriginAndDodecagramSanctuary.originWorldXZ(sim.fieldRegistry, xz, sim)
                            sim.steward.targetX = xz[0] + 1.15f
                            sim.steward.targetZ = xz[1] + 1.05f
                            sim.steward.hasTapTarget = true
                            GroveOriginAndDodecagramSanctuary.triggerOriginPulse(sim)
                            Toast.makeText(context, "✦ Walking to The Origin in the NW Moss Glade…", Toast.LENGTH_SHORT).show()
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "✡ Walk to 12-Point Dodecagram" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            val xz = FloatArray(2)
                            GroveOriginAndDodecagramSanctuary.dodecagramShrineWorldXZ(sim.fieldRegistry, xz)
                            sim.steward.targetX = xz[0]
                            sim.steward.targetZ = xz[1] + 1.55f
                            sim.steward.hasTapTarget = true
                            val seg = (sim.activeDodecagramSegment + 1) % 12
                            sim.activeDodecagramSegment = seg
                            GroveOriginAndDodecagramSanctuary.lastLabelRevealUntilSimSec = sim.solver.simTimeSec + 4.0f
                            GroveSoundSynthesizer.triggerDodecagramTone(seg, 0.85f)
                            Toast.makeText(context, "✡ Walking to 3D Dodecagram {12/5} — ${GroveOriginAndDodecagramSanctuary.virtueTitle(seg)}", Toast.LENGTH_SHORT).show()
                        })
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "🏛 Open Stone Grove Library" },
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            closeOnSelect = true,
                        ) {
                            runCatching {
                                context.startActivity(Intent(context, SenviaGroveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                            }
                        })
                        if (onToggleFullScreen != null) {
                            add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (isFullScreen) "⊡ Exit Full Screen" else "⛶ Full Screen" },
                                activeProvider = { isFullScreen },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) { onToggleFullScreen?.invoke() })
                        }
                        add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                            labelProvider = { "⚙ Quick Settings / FPS / LOD" },
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            closeOnSelect = true,
                        ) {
                            com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.showQuickSettingsDialog(context) {
                                rebuildControlRows()
                                viewportView.invalidate()
                            }
                        })
                    },
                ),
            )
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = anchor,
                title = "🌲 SANCTUARY GROVE // OPTIONS & TOOLS",
                categories = cats,
                onAnyActionApplied = {
                    rebuildControlRows()
                    viewportView.invalidate()
                    refreshReadouts()
                },
            )
        }
        val traverseBtn = flexChip("🧭 Area ▾", true, 0xFF34D399.toInt()) {}
        traverseBtn.setOnClickListener { anchor ->
            SanctuaryTraversalDropdownMenu.showDropdown(
                context = context,
                anchor = anchor,
                viewportView = viewportView,
                sim = sim,
                initialCategoryIdx = 0,
            ) {
                syncOpenGlStageMode()
                rebuildControlRows()
                openGlSurfaceView?.requestRender()
                viewportView.invalidate()
                refreshReadouts()
            }
        }
        val topVisRow2 = wRow()
        val r1Children = ArrayList<View>()
        for (i in 0 until topVisRow1.childCount) r1Children.add(topVisRow1.getChildAt(i))
        topVisRow1.removeAllViews()
        for (i in r1Children.indices) {
            if (i < 4) topVisRow1.addView(r1Children[i]) else topVisRow2.addView(r1Children[i])
        }
        topVisRow2.addView(traverseBtn)
        topVisRow2.addView(toolboxBtn)
        controlsContainer.addView(topVisRow1)
        controlsContainer.addView(topVisRow2)
    }

    private fun refreshReadouts() {
        val led = sim.fieldRegistry.energyLedger
        ledgerReadout.text = scheduler.formatCompactBadge() + " • " + SenviaSimulatorConfig.lodPresetCached.shortLabel +
            " • " + sim.integralCalculusHub.formatCompactCalculusReadout() + "\n" +
            String.format(
                Locale.US,
                "Flower Dew: %d clinging beads (avg %.2f mm) • Low-Spot Rain Puddles: %d hollows (avg %.1f mm)\n",
                sim.dewAndRainEngine.activeClingingDewCount,
                sim.dewAndRainEngine.meanDewRadiusMm,
                sim.dewAndRainEngine.activePuddleCellCount,
                sim.dewAndRainEngine.meanLowSpotPuddleMm,
            ) +
            led.formatCompactLine() + "\n" +
            sim.resolutionHierarchy.formatCompactHudLine() + "\n" +
            sim.microEcology.formatCompactEcologyStatus(sim.solarTracker, sim.skyClouds) + "\n" +
            sim.volumetricCycle.formatVolumetricAndCycleReadout() + "\n" +
            sim.rasterEffects.formatShaderRayRasterReadout(sim.lightRegistry, sim.cleanRayTracer) + "\n" +
            sim.thirdPersonRig.formatCompactCameraStatus() + "\n" +
            sim.solarTracker.chronometer.formatTelemetryLine()

        val sbMc = StringBuilder()
        sbMc.append("EMERGENT MICROCLIMATES (6-Field Coupled PDEs) • ")
        sbMc.append(
            String.format(
                Locale.US,
                "LOD Hierarchy: %d/%d segs • Steward (%.1f, %.1f)m\n",
                sim.fractalGrowthSolver.activeRenderedSegmentCount,
                sim.fractalGrowthSolver.fullDepthTheoreticalSegmentCount,
                sim.steward.x,
                sim.steward.z,
            )
        )
        sbMc.append(sim.ecologySolver.formatMicroclimateSummary())
        microclimateReadout.text = sbMc.toString()

        val sbEnt = StringBuilder()
        val layerView = sim.activeGraphLayerView
        val sampleDoe = sim.animalGraphs.firstOrNull()
        val layerEdgeCount = sampleDoe?.viewLayer(layerView)?.size ?: 0
        sbEnt.append(String.format(Locale.US, "ANIMAL MULTIGRAPHS [%s View: %d edges on Doe] • X-Ray=%s\n", layerView.label, layerEdgeCount, if (viewportView.showAnimalSkeletonXRay) "ON" else "HIDDEN"))
        val activeBiomeEnt = SenviaNoaaBiomeAndWorldManager.activeBiome
        for (ag in sim.animalGraphs) {
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeEnt)) continue
            sbEnt.append("• ").append(ag.formatCompactStatus()).append("\n")
        }
        sbEnt.append(String.format(Locale.US, "KEYSTONES (Sc=%.2f, γ=%.5f N/m): ", sim.crownShynessComplementaritySc, sim.surfaceTensionNPerM))
        sim.entities.forEachIndexed { idx, e ->
            if (idx > 0) sbEnt.append(" • ")
            sbEnt.append(String.format(Locale.US, "%s [%s]", e.name, e.statusTag))
        }
        entityReadout.text = sbEnt.toString()
    }

    private fun buildStewardMathExplorerReport(): String {
        val topics = detectStewardProximityMathTopics(sim)
        val st = sim.steward
        val sb = StringBuilder()
        sb.append("══ STEWARD PROXIMITY MATHEMATICAL EXPLORER ══\n")
        sb.append(String.format(
            Locale.US,
            "Steward: (%.1fm, %.1fm, %.2fm) • Biome: %s [%d, %d]\n\n",
            st.x, st.z, st.y,
            SenviaNoaaBiomeAndWorldManager.activeBiome.title,
            SenviaNoaaBiomeAndWorldManager.sectorX,
            SenviaNoaaBiomeAndWorldManager.sectorZ,
        ))
        for ((idx, topic) in topics.withIndex()) {
            sb.append("${idx + 1}. ${topic.title.uppercase(Locale.US)} [${topic.proximityBadge}]\n")
            sb.append(topic.equationsAndLiveReadings).append("\n\n")
        }
        return sb.toString()
    }

    private fun showStewardMathematicalFieldExplorerDialog(selectedTopicId: String? = null) {
        val topics = detectStewardProximityMathTopics(sim)
        var currentId = selectedTopicId ?: topics.firstOrNull()?.id ?: "ALL"

        val root = LinearLayout(context).apply {
            orientation = VERTICAL
            setBackgroundColor(0xFF051218.toInt())
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
        }

        val headerTv = TextView(context).apply {
            typeface = tf
            textSize = 11.4f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding((2 * d).roundToInt(), 0, (2 * d).roundToInt(), (6 * d).roundToInt())
        }
        root.addView(headerTv)

        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        val chipRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll)

        val bodyScroll = android.widget.ScrollView(context)
        val bodyTv = TextView(context).apply {
            typeface = tf
            textSize = 11.0f
            setTextColor(0xFFE2E8F0.toInt())
            setLineSpacing(2.5f, 1.12f)
            setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (6 * d).roundToInt())
        }
        bodyScroll.addView(bodyTv)
        root.addView(bodyScroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (320 * d).roundToInt()))

        var renderSelection: (() -> Unit)? = null
        renderSelection = {
            val liveTopics = detectStewardProximityMathTopics(sim)
            chipRow.removeAllViews()
            for (tp in liveTopics) {
                val active = currentId == tp.id
                chipRow.addView(chip("${tp.chipLabel} (${tp.proximityBadge})", active, if (tp.isProximityActive) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN) {
                    currentId = tp.id
                    renderSelection?.invoke()
                })
            }
            chipRow.addView(chip("∑ All Equations", currentId == "ALL", SenviaUiChrome.PRIMARY_CYAN) {
                currentId = "ALL"
                renderSelection?.invoke()
            })

            val chosen = liveTopics.firstOrNull { it.id == currentId }
            if (chosen != null) {
                headerTv.text = "${chosen.chipLabel} • ${chosen.title} [${chosen.proximityBadge}]"
                bodyTv.text = chosen.equationsAndLiveReadings
            } else {
                headerTv.text = "∑ Complete Sanctuary Field & Equation Ledger"
                bodyTv.text = buildStewardMathExplorerReport()
            }
            bodyScroll.scrollTo(0, 0)
        }
        renderSelection.invoke()

        android.app.AlertDialog.Builder(context)
            .setTitle("∑ Steward Proximity Math Explorer")
            .setView(root)
            .setPositiveButton("Close", null)
            .setNeutralButton("Step +5s") { _, _ ->
                for (k in 0 until 20) sim.stepSimulation()
                viewportView.invalidate()
                sparklineView.invalidate()
                refreshReadouts()
                showStewardMathematicalFieldExplorerDialog(currentId)
            }
            .show()
    }
}

data class StewardProximityMathTopic(
    val id: String,
    val chipLabel: String,
    val title: String,
    val proximityBadge: String,
    val equationsAndLiveReadings: String,
    val priorityScore: Float,
    val isProximityActive: Boolean,
)

fun detectStewardProximityMathTopics(sim: SanctuaryGroveSimulation): List<StewardProximityMathTopic> {
    val reg = sim.fieldRegistry
    val st = sim.steward
    val dew = sim.dewAndRainEngine
    val fog = sim.fogEngine

    val gx = (st.x / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
    val gz = (st.z / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
    val gy = ((st.y + 1.0f) / reg.cellSizeY).toInt().coerceIn(0, reg.sizeY - 1)
    val i3 = reg.idx3D(gx, gy, gz)
    val i2 = reg.idx2D(gx, gz)
    val iSoil = reg.idxSoil(gx, 0, gz)

    val tLocalC = reg.tempAirC[i3]
    val rhLocal = reg.relHumidity[i3]
    val esLocal = dew.saturationVaporPressureKPa(tLocalC)
    val dewPtLocal = dew.magnusDewPointC(tLocalC, rhLocal)
    val dewDepC = (tLocalC - dewPtLocal).coerceAtLeast(0f)
    val shadeLocal = reg.canopyShadow2D[i2]
    val windLocal = hypot(reg.uAir[i3], reg.wAir[i3])
    val soilLocal = reg.soilMoistureW[iSoil]
    val waterLocalM = reg.waterDepthM[i2]
    val visM = fog.meteorologicalVisibilityM.coerceAtLeast(1f)
    val extBeta = 3.912f / visM

    val topics = ArrayList<StewardProximityMathTopic>(8)

    // 1. Fog Creation, Dew-Point Psychrometrics & Optical Extinction (active whenever Steward is in fog, high RH, or dew)
    val inFogNow = fog.fogDensityNorm >= 0.22f || dewDepC <= 3.2f || rhLocal >= 0.78f
    if (inFogNow || dew.activeClingingDewCount > 0) {
        val fogPriority = when {
            fog.fogDensityNorm >= 0.34f || dewDepC <= 2.2f -> 108f
            inFogNow -> 92f
            else -> 46f
        }
        val fogSb = StringBuilder()
        fogSb.append("MAGNUS-TETENS PSYCHROMETRICS & FOG CONDENSATION:\n")
        fogSb.append("  • Saturation Vapor: e_s(T) = 0.61078 · exp(17.269·T / (T + 237.3)) kPa\n")
        fogSb.append("  • Actual Vapor: e = RH · e_s(T) • Dew-Point Depression: ΔT = T − T_dew\n")
        fogSb.append("  • Koschmieder Optical Extinction: I(d) = I₀·e^(−β·d),  V_met = 3.912 / β\n")
        fogSb.append("  • Young-Laplace Dew Retention: F_cap ≈ π·d·γ·(cos θ_R − cos θ_A)\n")
        fogSb.append("  • Incremental Kelvin Evap: dr/dt = −(k_rad·I_sun/C_sub + k_vpd·VPD·(0.45+0.85u))·f_K(r)\n\n")
        fogSb.append("LIVE SENSOR READINGS AT STEWARD:\n")
        fogSb.append(String.format(
            Locale.US,
            "  • T = %.2f°C • T_dew = %.2f°C • ΔT = %.2f°C • RH = %.0f%%\n",
            tLocalC, dewPtLocal, dewDepC, rhLocal * 100f,
        ))
        fogSb.append(String.format(
            Locale.US,
            "  • e_s = %.3f kPa • Fog Density = %.0f%% • β = %.4f m⁻¹ • Vis = %.0f m\n",
            esLocal, fog.fogDensityNorm * 100f, extBeta, visM,
        ))
        fogSb.append(String.format(
            Locale.US,
            "  • Surface γ = %.5f N/m • Active Dew Beads = %d (avg %.2f mm) • VPD = %.3f kPa • Evap = %.4f mm/s\n",
            sim.surfaceTensionNPerM, dew.activeClingingDewCount, dew.meanDewRadiusMm,
            dew.meanVpdKPa, dew.meanEvapRateMmPerSec,
        ))
        for (kind in DewSubstrateKind.values()) {
            val cnt = dew.clingingBySubstrate[kind.ordinal]
            if (cnt > 0) {
                fogSb.append(String.format(
                    Locale.US,
                    "    - %-24s %3d beads (avg %.2f mm, C=%.2fx, α=%.2f)\n",
                    kind.label + ":", cnt, dew.meanRadiusBySubstrateMm[kind.ordinal],
                    kind.heatCapacityMultiplier, kind.albedo,
                ))
            }
        }
        topics.add(
            StewardProximityMathTopic(
                id = "FOG_PSYCHROMETRICS",
                chipLabel = if (inFogNow) "∑ Fog" else "∑ Dew",
                title = if (inFogNow) "Fog Creation & Condensation Physics" else "Dew Psychrometrics & Evaporation",
                proximityBadge = if (inFogNow) String.format(Locale.US, "IN FOG • %.0fm VIS", visM) else String.format(Locale.US, "%d BEADS", dew.activeClingingDewCount),
                equationsAndLiveReadings = fogSb.toString(),
                priorityScore = fogPriority,
                isProximityActive = inFogNow,
            ),
        )
    }

    // 2. Nearest Tree Growth Patterns, Da Vinci Pipe Model & Golden-Angle Phyllotaxis
    var nearestTree: TreeEntity? = null
    var nearestTreeDist = Float.MAX_VALUE
    for (te in sim.treeEntities) {
        val dist = hypot(te.baseX - st.x, te.baseZ - st.z)
        if (dist < nearestTreeDist) {
            nearestTreeDist = dist
            nearestTree = te
        }
    }
    if (nearestTree != null && nearestTreeDist <= 6.2f) {
        val g = nearestTree.genome
        val isNear = nearestTreeDist <= 4.8f
        val treePrio = (106f - nearestTreeDist * 11.5f).coerceIn(55f, 106f)
        val treeSb = StringBuilder()
        treeSb.append("ARBOREAL GROWTH PATTERNS & PIPE-MODEL ALLOMETRY:\n")
        treeSb.append("  • Leonardo da Vinci Area Conservation: r_parent^α = Σ r_child^α  (α ≈ 2.49)\n")
        treeSb.append("  • Recursive Branch Scaling: r_(n+1) = α_r·r_n,  L_(n+1) = β_L·L_n\n")
        treeSb.append("  • Golden-Angle Phyllotaxis: θ_k = k · (2π / φ²) ≈ k · 137.5078°\n")
        treeSb.append("  • Apical Tropism Vector: g_tip = w_L·∇L − w_LAD·∇LAD + w_anti·ŷ − w_σ·σ_wind\n")
        treeSb.append("  • Tap-Root Hydrotropism: g_root = w_W·∇W_soil + w_N·∇N_soil − w_R·∇R_rock\n\n")
        treeSb.append("NEAREST SPECIMEN (${g.displayName.uppercase(Locale.US)}):\n")
        treeSb.append(String.format(
            Locale.US,
            "  • Distance: %.2f m • Age: %.1f yrs • Seasons of Branches: %d • Maturity: %.0f%%\n",
            nearestTreeDist, nearestTree.treeAgeYears, nearestTree.seasonsOfBranches, nearestTree.maturityScale * 100f,
        ))
        treeSb.append(String.format(
            Locale.US,
            "  • Quadrivium 3D Crown: Depth %d (%d 3D limbs, SHA=%s)\n",
            nearestTree.quadriviumBranchDepth, nearestTree.quadriviumSegmentCount, nearestTree.quadriviumSha256.ifBlank { "pending" },
        ))
        treeSb.append(String.format(
            Locale.US,
            "  • Trunk Height: %.2f m • Crown Radius: %.2f m • Base Trunk R₀: %.3f m\n",
            nearestTree.trunkHeight, nearestTree.effectiveCrownRadius, g.baseTrunkRadiusM * nearestTree.maturityScale,
        ))
        treeSb.append(String.format(
            Locale.US,
            "  • Genome Decay: α_r = %.2f, β_L = %.2f • Branch Angle = %.1f°\n",
            g.canopyAlphaRadius, g.canopyBetaLength, Math.toDegrees(g.baseBranchAngleRad.toDouble()),
        ))
        treeSb.append(String.format(
            Locale.US,
            "  • Rendered Canopy Segs: %d • Root Segs: %d • Attached Leaves: %d\n",
            nearestTree.canopySegments.size, nearestTree.rootSegments.size, nearestTree.attachedLeafCount,
        ))
        treeSb.append(String.format(
            Locale.US,
            "  • Local Shade: %.0f%% • Crown Shyness S_c = %.2f • Exposure [L=%.0f, W=%.2f, N=%.2f]",
            shadeLocal * 100f, sim.crownShynessComplementaritySc,
            nearestTree.environmentalHistory[0], nearestTree.environmentalHistory[1], nearestTree.environmentalHistory[2],
        ))
        topics.add(
            StewardProximityMathTopic(
                id = "TREE_GROWTH",
                chipLabel = "∑ Tree",
                title = "Tree Growth & Phyllotaxis (${g.displayName})",
                proximityBadge = String.format(Locale.US, "%.1fm", nearestTreeDist),
                equationsAndLiveReadings = treeSb.toString(),
                priorityScore = treePrio,
                isProximityActive = isNear,
            ),
        )
    }

    // 3. Reflecting Pond Shallow-Water Wave PDE & Topographic Rain Hydrology
    val pondCx = reg.worldExtentX() * 0.28f
    val pondCz = reg.worldExtentZ() * 0.34f
    val distPond = hypot(st.x - pondCx, st.z - pondCz)
    val nearWater = waterLocalM > 0.005f || distPond <= 5.4f || dew.activePuddleCellCount >= 4
    if (nearWater) {
        val wPrio = when {
            waterLocalM > 0.02f -> 109f
            distPond <= 4.6f -> (100f - distPond * 9f).coerceAtLeast(62f)
            else -> 58f
        }
        val waveSpeedC = kotlin.math.sqrt(9.81f * waterLocalM.coerceAtLeast(0.05f))
        val hydroPa = 101325f + 998.2f * 9.81f * waterLocalM
        val hydroSb = StringBuilder()
        hydroSb.append("SHALLOW-WATER WAVE PDE & BASIN HYDROLOGY:\n")
        hydroSb.append("  • 2D Damped Wave Equation: ∂²η/∂t² = c²∇²η − γ·∂η/∂t + S(x,z,t),  c = √(g·h)\n")
        hydroSb.append("  • Hydrostatic Pressure: P(h) = P₀ + ρ_w·g·h\n")
        hydroSb.append("  • Basin Concavity Storage: ∇²z_top > 0 + D8 steepest-descent sheet runoff\n")
        hydroSb.append("  • Surface Tension Capillarity: ΔP_Laplace = 2·γ / R_meniscus\n\n")
        hydroSb.append("LIVE HYDROLOGY AT STEWARD:\n")
        hydroSb.append(String.format(
            Locale.US,
            "  • Water Depth h = %.3f m • Wave Speed c = %.2f m/s • P = %.1f Pa\n",
            waterLocalM, waveSpeedC, hydroPa,
        ))
        hydroSb.append(String.format(
            Locale.US,
            "  • Pond Center Dist: %.1f m • Low-Spot Rain Puddles: %d cells (avg %.1f mm)\n",
            distPond, dew.activePuddleCellCount, dew.meanLowSpotPuddleMm,
        ))
        hydroSb.append(String.format(
            Locale.US,
            "  • Soil Moisture W = %.1f%% • Ripple Energy ∫E dt = %.3f J",
            soilLocal * 100f, sim.rippleEnergyIntegral,
        ))
        topics.add(
            StewardProximityMathTopic(
                id = "POND_HYDROLOGY",
                chipLabel = if (waterLocalM > 0.01f) "∑ Water" else "∑ Pond",
                title = "Pond Waves & Topographic Hydrology",
                proximityBadge = if (waterLocalM > 0.01f) String.format(Locale.US, "WADING %.2fm", waterLocalM) else String.format(Locale.US, "%.1fm", distPond),
                equationsAndLiveReadings = hydroSb.toString(),
                priorityScore = wPrio,
                isProximityActive = waterLocalM > 0.005f || distPond <= 4.8f,
            ),
        )
    }

    // 4. Nearest Wildlife Vertebrate Neuromechanics & Hill Muscle Kinetics
    var nearestAnimal: AnimalStructuralGraph? = null
    var nearestAnimalDist = Float.MAX_VALUE
    val activeBiomeMath = SenviaNoaaBiomeAndWorldManager.activeBiome
    for (ag in sim.animalGraphs) {
        if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeMath)) continue
        val dist = hypot(ag.rootX - st.x, ag.rootZ - st.z)
        if (dist < nearestAnimalDist) {
            nearestAnimalDist = dist
            nearestAnimal = ag
        }
    }
    if (nearestAnimal != null && nearestAnimalDist <= 6.8f) {
        val speedMps = hypot(nearestAnimal.rootVx, nearestAnimal.rootVz)
        val shortName = nearestAnimal.displayName.split(" ").lastOrNull()?.take(7) ?: "Fauna"
        val faunaPrio = (103f - nearestAnimalDist * 10.5f).coerceIn(50f, 103f)
        val fSb = StringBuilder()
        fSb.append("VERTEBRATE NEUROMECHANICS & HILL-TYPE MUSCLE KINETICS:\n")
        fSb.append("  • Hill Force Law: F_m = a(t)·F_max·f_L(ℓ_m)·f_V(v_m) + F_PE(ℓ_m)\n")
        fSb.append("  • Joint Torque Equilibrium: τ_j = Σ r_jk·F_m,k − b_j·θ̇_j − k_lig·(θ_j − θ₀)\n")
        fSb.append("  • Dynamic Gait Froude Number: Fr = v² / (g · L_leg)\n")
        fSb.append("  • Structural Multigraph: A(t) = (V, E, Θ, X(t), C, B)\n\n")
        fSb.append("NEAREST SPECIMEN (${nearestAnimal.displayName.uppercase(Locale.US)}):\n")
        fSb.append(String.format(
            Locale.US,
            "  • Distance: %.2f m • Speed: %.2f m/s • Maturity: %.0f%%\n",
            nearestAnimalDist, speedMps, nearestAnimal.maturityAge * 100f,
        ))
        fSb.append(String.format(
            Locale.US,
            "  • Skeleton Graph: %d Bones • %d Joints • %d Muscle Actuators • %d Edges\n",
            nearestAnimal.bones.size, nearestAnimal.joints.size, nearestAnimal.actuators.size, nearestAnimal.edges.size,
        ))
        fSb.append("  • Live Telemetry: ").append(nearestAnimal.formatCompactStatus())
        topics.add(
            StewardProximityMathTopic(
                id = "FAUNA_BIOMECHANICS",
                chipLabel = "∑ $shortName",
                title = "Fauna Biomechanics (${nearestAnimal.displayName})",
                proximityBadge = String.format(Locale.US, "%.1fm", nearestAnimalDist),
                equationsAndLiveReadings = fSb.toString(),
                priorityScore = faunaPrio,
                isProximityActive = nearestAnimalDist <= 5.2f,
            ),
        )
    }

    // 5. Sanctuary Pavilion Octagonal Sacred Geometry & Statics
    val sanct = sim.sanctuaryArchitecture
    val distPavilion = hypot(sanct.centerX - st.x, sanct.centerZ - st.z)
    if (distPavilion <= 6.5f) {
        val pSb = StringBuilder()
        pSb.append("OCTAGONAL SANCTUARY GEOMETRY & STRUCTURAL STATICS:\n")
        pSb.append("  • Dihedral D₈ Symmetry: θ_k = k·(2π/8) = 45°·k • Interior Angle = 135°\n")
        pSb.append("  • Axial Pillar Stress & Euler Buckling: σ = F/A,  P_cr = π²·E·I / (K·L)²\n")
        pSb.append("  • Oculus Solar Beam Projection: p_sun = p_oculus − h_dome · (ŝ_xz / s_y)\n\n")
        pSb.append("LIVE ARCHITECTURAL READINGS:\n")
        pSb.append(String.format(
            Locale.US,
            "  • Distance to Center: %.2f m • Columns: %d • Plinth Y: %.2f m\n",
            distPavilion, GroveSanctuaryArchitecture.PILLAR_COUNT, sanct.baseGroundY,
        ))
        pSb.append(String.format(
            Locale.US,
            "  • Solar Elevation: %.1f° • Sanctuary Candle Hearth: %s (%.0f W)",
            sim.solarTracker.solarElevationDeg,
            if (sim.sanctuaryCandleLit) "LIT" else "EXTINGUISHED",
            if (sim.sanctuaryCandleLit) sim.sanctuaryCandleWatts else 0f,
        ))
        topics.add(
            StewardProximityMathTopic(
                id = "SANCTUARY_GEOMETRY",
                chipLabel = "∑ Pavilion",
                title = "Sanctuary Octagonal Geometry & Statics",
                proximityBadge = String.format(Locale.US, "%.1fm", distPavilion),
                equationsAndLiveReadings = pSb.toString(),
                priorityScore = (100f - distPavilion * 10f).coerceIn(52f, 100f),
                isProximityActive = distPavilion <= 5.5f,
            ),
        )
    }

    // 5B. The Origin (0·1·φ·π) & 12-Point {12/5} Dodecagram Resonance Lattice
    run {
        val oXZ = FloatArray(2)
        GroveOriginAndDodecagramSanctuary.originWorldXZ(sim.fieldRegistry, oXZ, sim)
        val distO = hypot(oXZ[0] - st.x, oXZ[1] - st.z)
        if (distO <= 5.5f) {
            val oSb = StringBuilder()
            oSb.append("THE ORIGIN GLADE (0 • 1 • φ • π) & LOGARITHMIC SPIRAL:\n")
            oSb.append("  • Spiral Threshold: r(θ) = a · e^(b·θ)  •  Trail Nodes: 24 cyan moss-runes\n")
            oSb.append("  • Harmonic Source Pulse: C4 (261.6 Hz) + G4 (392.0 Hz) fifth propagation\n\n")
            oSb.append(String.format(
                Locale.US,
                "  • Distance: %.2f m • Pulse Wave: %.0f%% • Resonance: %.0f%%",
                distO,
                GroveOriginAndDodecagramSanctuary.originPulseWave01 * 100f,
                GroveOriginAndDodecagramSanctuary.originResonance01 * 100f,
            ))
            topics.add(
                StewardProximityMathTopic(
                    id = "ORIGIN_LOCUS",
                    chipLabel = "✦ Origin",
                    title = "The Origin (0·1·φ·π) Moss Glade",
                    proximityBadge = String.format(Locale.US, "%.1fm", distO),
                    equationsAndLiveReadings = oSb.toString(),
                    priorityScore = (101f - distO * 10f).coerceIn(54f, 100f),
                    isProximityActive = distO <= 5.5f,
                ),
            )
        }
        GroveOriginAndDodecagramSanctuary.dodecagramShrineWorldXZ(sim.fieldRegistry, oXZ)
        val distD = hypot(oXZ[0] - st.x, oXZ[1] - st.z)
        if (distD <= 5.5f) {
            val seg = ((sim.activeDodecagramSegment % 12) + 12) % 12
            val dSb = StringBuilder()
            dSb.append("DODECAGRAM {12/5} + {12/4} HARMONIC RESONANCE LATTICE:\n")
            dSb.append("  • Coprime Star Polygon: gcd(12, 5) = 1 (single 12-chord harmonic cycle)\n")
            dSb.append("  • Chromatic Frequency Mapping: f_k = 261.63 · 2^(k/12) Hz\n\n")
            dSb.append(String.format(
                Locale.US,
                "  • Active Vertex [%d/12]: %s (%s)\n  • Distance: %.2f m • Lattice Resonance: %.0f%%",
                seg + 1,
                GroveOriginAndDodecagramSanctuary.virtueTitle(seg),
                GroveOriginAndDodecagramSanctuary.virtueSubtitle(seg),
                distD,
                GroveOriginAndDodecagramSanctuary.latticeResonance01 * 100f,
            ))
            topics.add(
                StewardProximityMathTopic(
                    id = "DODECAGRAM_LATTICE",
                    chipLabel = "✡ Dodecagram",
                    title = "Dodecagram {12/5} Resonance Lattice",
                    proximityBadge = String.format(Locale.US, "%.1fm", distD),
                    equationsAndLiveReadings = dSb.toString(),
                    priorityScore = (101f - distD * 10f).coerceIn(54f, 100f),
                    isProximityActive = distD <= 5.5f,
                ),
            )
        }
    }

    // 6. Stone Grove Library Masonry & Acoustics
    if (sim.stoneGroveLibrary.presentInSector) {
        val lib = sim.stoneGroveLibrary
        val distLib = hypot(lib.centerX - st.x, lib.centerZ - st.z)
        if (distLib <= 6.5f) {
            val lSb = StringBuilder()
            lSb.append("STONE LIBRARY MASONRY, TRUSS & ACOUSTICS:\n")
            lSb.append("  • Gable Roof Pitch: tan(φ) = h_ridge / w_half • Axial Rafter Thrust H = W / (2·tan φ)\n")
            lSb.append("  • Stone Thermal Flywheel: C_th = m·c_p  (c_p ≈ 840 J/(kg·K))\n")
            lSb.append("  • Sabine Acoustic Reverberation: T₆₀ = 0.161 · V / Σ(α_i·S_i)\n\n")
            lSb.append(String.format(
                Locale.US,
                "  • Distance to Stone Library: %.2f m • Entrance Active: %s",
                distLib, if (lib.isStewardAtEntrance(st)) "YES" else "APPROACHING",
            ))
            topics.add(
                StewardProximityMathTopic(
                    id = "LIBRARY_ARCHITECTURE",
                    chipLabel = "∑ Library",
                    title = "Stone Library Statics & Acoustics",
                    proximityBadge = String.format(Locale.US, "%.1fm", distLib),
                    equationsAndLiveReadings = lSb.toString(),
                    priorityScore = (99f - distLib * 10f).coerceIn(50f, 99f),
                    isProximityActive = distLib <= 5.5f,
                ),
            )
        }
    }

    // 7. Nearest Basalt Outcrop Boulder / Woodland Bush Ecology
    var nearestBoulder: BasaltOutcropBoulder? = null
    var nearestBoulderDist = Float.MAX_VALUE
    for (b in sim.volumetricCycle.basaltBoulders) {
        val dB = hypot(b.x - st.x, b.z - st.z)
        if (dB < nearestBoulderDist) {
            nearestBoulderDist = dB
            nearestBoulder = b
        }
    }
    var nearestBush: WoodlandBushEntity? = null
    var nearestBushDist = Float.MAX_VALUE
    for (bush in sim.floraAndCollisions.woodlandBushes) {
        val dBu = hypot(bush.x - st.x, bush.z - st.z)
        if (dBu < nearestBushDist) {
            nearestBushDist = dBu
            nearestBush = bush
        }
    }
    if ((nearestBoulder != null && nearestBoulderDist <= 4.2f) || (nearestBush != null && nearestBushDist <= 3.8f)) {
        val boulderCloser = nearestBoulder != null && (nearestBush == null || nearestBoulderDist <= nearestBushDist)
        val eSb = StringBuilder()
        if (boulderCloser && nearestBoulder != null) {
            eSb.append("BASALT OUTCROP GEOMORPHOLOGY & NORTH-ASPECT BRYOPHYTES:\n")
            eSb.append("  • Ellipsoid Rock Mass: M = ρ_basalt · (0.72 · 4/3 · π · r_x · r_y · r_z)\n")
            eSb.append("  • Aspect Solar Insolation: I_aspect = I₀ · max(0, n̂ · ŝ_sun)\n")
            eSb.append("  • Moss Moisture Retention: shaded northern faces minimize evaporative VPD\n\n")
            eSb.append(String.format(
                Locale.US,
                "  • Distance: %.2f m • Volume: %.2f m³ • Mass: %.0f kg (ρ=%.0f kg/m³)\n",
                nearestBoulderDist, nearestBoulder.volumeM3(), nearestBoulder.massKg(), nearestBoulder.densityKgPerM3,
            ))
            eSb.append(String.format(
                Locale.US,
                "  • Dimensions: %.2f × %.2f × %.2f m • North-Face Moss Cover: %.0f%%",
                nearestBoulder.radiusX * 2f, nearestBoulder.radiusY * 2f, nearestBoulder.radiusZ * 2f,
                nearestBoulder.northMossCoverage * 100f,
            ))
            topics.add(
                StewardProximityMathTopic(
                    id = "FLORA_BOULDER_ECOLOGY",
                    chipLabel = "∑ Boulder",
                    title = "Basalt Geomorphology & Moss Insolation",
                    proximityBadge = String.format(Locale.US, "%.1fm", nearestBoulderDist),
                    equationsAndLiveReadings = eSb.toString(),
                    priorityScore = (97f - nearestBoulderDist * 12f).coerceIn(50f, 97f),
                    isProximityActive = nearestBoulderDist <= 3.6f,
                ),
            )
        } else if (nearestBush != null) {
            eSb.append("UNDERSTORY FLORA LOGISTIC BIOMASS & WIND ELASTICITY:\n")
            eSb.append("  • Verhulst Logistic Growth: dB/dt = r · B · (1 − B / K)\n")
            eSb.append("  • Damped Stem Wind Rustle: θ̈ + 2ζω₀θ̇ + ω₀²θ = τ_aero(u_wind)\n")
            eSb.append("  • Ecotone Smoothstep Perimeter: s(u) = 3u² − 2u³ over outer 4.8 m\n\n")
            eSb.append(String.format(
                Locale.US,
                "  • Specimen: %s • Distance: %.2f m\n",
                nearestBush.species.commonName, nearestBushDist,
            ))
            eSb.append(String.format(
                Locale.US,
                "  • Height: %.2f m • Crown Radius: %.2f m • Rustle Amp: %.3f rad • Wind: %.2f m/s",
                nearestBush.heightM, nearestBush.crownRadiusM, nearestBush.rustleAmplitude, windLocal,
            ))
            topics.add(
                StewardProximityMathTopic(
                    id = "FLORA_BOULDER_ECOLOGY",
                    chipLabel = "∑ Flora",
                    title = "Understory Ecology (${nearestBush.species.commonName})",
                    proximityBadge = String.format(Locale.US, "%.1fm", nearestBushDist),
                    equationsAndLiveReadings = eSb.toString(),
                    priorityScore = (96f - nearestBushDist * 12f).coerceIn(50f, 96f),
                    isProximityActive = nearestBushDist <= 3.4f,
                ),
            )
        }
    }

    // 8. 3D Navier-Stokes Atmosphere, Rain & Solar/Lunar Ephemeris (always inspectable; high priority during rain/wind)
    val isPrecip = sim.skyClouds.isPrecipitating
    val atmosPrio = when {
        isPrecip -> 98f
        windLocal > 1.8f -> 82f
        else -> 44f
    }
    val aSb = StringBuilder()
    aSb.append("3D BOUSSINESQ NAVIER-STOKES CFD & CELESTIAL EPHEMERIS:\n")
    aSb.append("  • Momentum: ∂u⃗/∂t + (u⃗·∇)u⃗ = −(1/ρ₀)∇p + ν∇²u⃗ + g·β·(T − T₀)·ŷ,  ∇·u⃗ = 0\n")
    aSb.append("  • Moist Ideal-Gas Density: ρ_air = P / (R_d · T_K · (1 + 0.608·q_v))\n")
    aSb.append("  • Ecotone Boundary Transition: s(u) = 3u² − 2u³  (C¹ continuous)\n\n")
    aSb.append("LIVE ATMOSPHERIC STATE:\n")
    aSb.append(String.format(
        Locale.US,
        "  • Weather: %s • Cloud Cover: %.0f%% • Wind: %.2f m/s\n",
        sim.skyClouds.weatherMode.label, sim.skyClouds.cloudCoverageFraction * 100f, windLocal,
    ))
    aSb.append(String.format(
        Locale.US,
        "  • Pressure: %.2f psi • Air Density: %.3f kg/m³ • Sun Elev: %.1f°",
        sim.volumetricCycle.surfacePressurePsi, sim.volumetricCycle.meanAirDensityKgM3, sim.solarTracker.solarElevationDeg,
    ))
    topics.add(
        StewardProximityMathTopic(
            id = "ATMOSPHERE_SKY",
            chipLabel = when {
                isPrecip -> "∑ Rain"
                windLocal > 1.8f -> "∑ Wind"
                else -> "∑ Sky"
            },
            title = if (isPrecip) "Precipitation & Atmospheric CFD" else "Atmosphere CFD & Solar Ephemeris",
            proximityBadge = if (isPrecip) "RAINING" else String.format(Locale.US, "%.1fm/s", windLocal),
            equationsAndLiveReadings = aSb.toString(),
            priorityScore = atmosPrio,
            isProximityActive = isPrecip || windLocal > 1.8f,
        ),
    )

    // 9B. Kyoto Bamboo Teahouse Newton Cooling & Tatami Geometry
    if (sim.kyotoTeahouse.presentInSector) {
        val teaDist = hypot(st.x - sim.kyotoTeahouse.centerX, st.z - sim.kyotoTeahouse.centerZ)
        if (teaDist <= 6.2f || st.isSittingForTea) {
            val teaSb = StringBuilder()
            teaSb.append("KYOTO CHASHITSU TEAHOUSE THERMODYNAMICS & MODULAR GEOMETRY:\n")
            teaSb.append("  • Newton's Law of Cooling: T_tea(t) = T_amb + (T_0 − T_amb)·exp(−k·t)\n")
            teaSb.append("  • Fickian Steam Plume Diffusion: J = −D·∇C_vapor\n")
            teaSb.append("  • Yojōhan 4.5-Mat Modular Proportion: 2:1 Tatami aspect, ~9.0 m² sanctuary\n\n")
            teaSb.append(String.format(
                Locale.US,
                "  • State: %s • Matcha Temp: %.1f°C • Session: %.0fs • Sips: %d",
                if (st.isSittingForTea) "SEATED" else "NEARBY",
                st.teaCupTempC, st.teaSessionSec, st.teaSipsTaken,
            ))
            topics.add(
                StewardProximityMathTopic(
                    id = "KYOTO_TEAHOUSE",
                    chipLabel = "∑ Tea",
                    title = "Arashiyama Bamboo Teahouse Thermodynamics",
                    proximityBadge = if (st.isSittingForTea) "SEATED" else String.format(Locale.US, "%.1fm", teaDist),
                    equationsAndLiveReadings = teaSb.toString(),
                    priorityScore = if (st.isSittingForTea) 115f else (104f - teaDist * 9f).coerceAtLeast(52f),
                    isProximityActive = st.isSittingForTea || teaDist <= 4.5f,
                ),
            )
        }
    }

    // 9C. Unified 7-Family Grove Object Process & Governing Equation Structure
    topics.add(
        StewardProximityMathTopic(
            id = "OBJECT_PROCESS_PIPELINE",
            chipLabel = "∑ Objects",
            title = "Grove Object Process Pipeline & Equations",
            proximityBadge = "7 FAMILIES",
            equationsAndLiveReadings = GroveObjectProcessPipeline.formatObjectProcessSummary(
                sim.volumetricCycle.surfacePressurePsi,
                sim.volumetricCycle.meanAirDensityKgM3,
            ),
            priorityScore = 24f,
            isProximityActive = false,
        ),
    )

    // 9D. Fauna Shelter Microclimate (Rabbit Burrow, Deer Bed, Fox Den & Hollow Log)
    val nearestShelter = sim.floraAndCollisions.faunaShelters.minByOrNull { hypot(it.x - st.x, it.z - st.z) }
    if (nearestShelter != null) {
        val shDist = hypot(nearestShelter.x - st.x, nearestShelter.z - st.z)
        if (shDist <= 5.0f) {
            val shSb = StringBuilder()
            shSb.append("SHELTER MICROCLIMATE & THERMOREGULATION (${nearestShelter.label}):\n")
            shSb.append("  • Conductive Ground Coupling: Q = k·A·(T_soil − T_air) / L_berm\n")
            shSb.append("  • Wind-Shield Attenuation: u_den ≈ u_free · exp(−α·z_cover)\n")
            shSb.append(String.format(Locale.US, "  • Distance: %.1fm • Radius: %.2fm • Storm Intensity: %.0f%%\n", shDist, nearestShelter.radiusM, GroveStormWindAndRainEngine.stormIntensity01 * 100f))
            topics.add(
                StewardProximityMathTopic(
                    id = "FAUNA_SHELTER_THERMOREGULATION",
                    chipLabel = "∑ Shelter",
                    title = "${nearestShelter.label} Microclimate",
                    proximityBadge = String.format(Locale.US, "%.1fm", shDist),
                    equationsAndLiveReadings = shSb.toString(),
                    priorityScore = (98f - shDist * 8f).coerceAtLeast(50f),
                    isProximityActive = true,
                ),
            )
        }
    }

    // 10. Global Event-Triggered Integral Calculus & Conservation Ledger (always selectable)
    val cSb = StringBuilder()
    cSb.append("EVENT-TRIGGERED INTEGRAL RATE & CONSERVATION LEDGER:\n")
    cSb.append("  • Field Deviation Integral: J(t) = ∫ ||∇f(x,t)|| · dt  (triggered on gradient threshold)\n")
    cSb.append("  • First-Law Energy Balance: E_err = E_in − E_out − ΔE_stored\n\n")
    cSb.append("  • ").append(sim.integralCalculusHub.formatCompactCalculusReadout()).append("\n")
    cSb.append("  • ").append(reg.energyLedger.formatCompactLine())
    topics.add(
        StewardProximityMathTopic(
            id = "INTEGRAL_CALCULUS",
            chipLabel = "∑ ∫Rate",
            title = "Integral Deviation Calculus & Energy Ledger",
            proximityBadge = "GLOBAL",
            equationsAndLiveReadings = cSb.toString(),
            priorityScore = 20f,
            isProximityActive = false,
        ),
    )

    topics.sortByDescending { it.priorityScore }
    return topics
}

