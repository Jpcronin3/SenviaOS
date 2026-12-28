package com.senvia.workspace.cad

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.app.AlertDialog
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.crypto.Ark64UniversalFilePickerDialog
import com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.BufferedReader
import java.io.File
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt


// Extracted from SenviaWavefrontObjCadStudio.kt to stay under 100 declarations per file.

class WavefrontObjCadCanvasView(context: Context, private val tf: Typeface) : View(context) {
    var mesh: WavefrontObjMesh = SenviaWavefrontObjIo.buildBuiltinMesh(CadBuiltinPreset.TIRE_MOLD_32_SEG)
        set(value) {
            field = value
            ensureScratchCapacity(value.vertexCount, value.triangleCount)
            refreshSubcomponentsAndMaterials(preservePrevious = true)
            invalidate()
        }

    val subcomponents = ArrayList<CadSubcomponentObject>()
    var selectedSubcomponentId: Int = -1
    var faceMaterialArgb: IntArray = IntArray(0)
    val customPaintedFaceColors: HashMap<Int, Int> = HashMap()
    var stickySubcomponentDragEnabled: Boolean = false
    var tripleTapSubcomponentDragActive: Boolean = false
    var concentricReticlePulseMs: Long = 0L
    var subcomponentStatusMessage: String = ""
    var onSubcomponentChanged: (() -> Unit)? = null

    private val gestureHandler = Handler(Looper.getMainLooper())
    private var longPressFired = false
    private var tapCount = 0
    private var lastTapMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private val longPressRunnable = Runnable {
        longPressFired = true
        performTapHoldSubcomponentPick(touchDownX, touchDownY)
    }

    fun refreshSubcomponentsAndMaterials(preservePrevious: Boolean = true) {
        val prevList = if (preservePrevious && subcomponents.isNotEmpty()) ArrayList(subcomponents) else emptyList()
        val rebuilt = SenviaWavefrontObjIo.discoverConnectedSubcomponents(mesh, prevList)
        subcomponents.clear()
        subcomponents.addAll(rebuilt)
        if (subcomponents.none { it.id == selectedSubcomponentId }) {
            selectedSubcomponentId = -1
        }
        val fc = IntArray(mesh.triangleCount)
        for (sub in subcomponents) {
            val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(sub.materialId)
            val tint = if (sub.customColorArgb != 0) sub.customColorArgb else mat.previewArgb
            for (f in sub.faceIndices) {
                if (f in fc.indices) fc[f] = tint
            }
        }
        for ((fIdx, colArgb) in customPaintedFaceColors) {
            if (fIdx in fc.indices && colArgb != 0) fc[fIdx] = colArgb
        }
        faceMaterialArgb = fc
    }

    fun paintColorAndTexture(
        colorArgb: Int,
        textureKind: com.senvia.workspace.grove.ProceduralTextureKind?,
        materialId: String? = null,
        applyWholeObject: Boolean = false,
    ) {
        if (subcomponents.isEmpty()) refreshSubcomponentsAndMaterials(false)
        if (!applyWholeObject && selectedFaces.isNotEmpty() && selectedSubcomponentId < 0) {
            for (f in selectedFaces) customPaintedFaceColors[f] = colorArgb
        } else {
            val targets = if (applyWholeObject || selectedSubcomponentId < 0) {
                subcomponents
            } else {
                subcomponents.filter { it.id == selectedSubcomponentId }
            }
            for (sub in targets) {
                if (colorArgb != 0) sub.customColorArgb = colorArgb
                if (textureKind != null) sub.textureKind = textureKind
                if (!materialId.isNullOrBlank()) sub.materialId = materialId
                for (f in sub.faceIndices) customPaintedFaceColors.remove(f)
            }
        }
        refreshSubcomponentsAndMaterials(preservePrevious = true)
        onSubcomponentChanged?.invoke()
        onRequestGlSync?.invoke()
        invalidate()
    }

    fun activeSelectedSubcomponent(): CadSubcomponentObject? =
        subcomponents.firstOrNull { it.id == selectedSubcomponentId }

    fun selectSubcomponent(sub: CadSubcomponentObject?) {
        selectedFaces.clear()
        selectedVertices.clear()
        if (sub == null) {
            selectedSubcomponentId = -1
            subcomponentStatusMessage = ""
        } else {
            selectedSubcomponentId = sub.id
            selectedFaces.addAll(sub.faceIndices)
            selectedVertices.addAll(sub.vertexIndices)
            concentricReticlePulseMs = System.currentTimeMillis()
            val matName = GroveEngineeringAndMaterialsTables.findMaterialSpec(sub.materialId).name.take(18)
            val texTag = sub.textureKind?.let { " • ${it.label.take(12)}" } ?: ""
            val lockTag = if (sub.surfaceLock != null) " • LOCKED:${sub.surfaceLock!!.targetLabel}" else ""
            subcomponentStatusMessage = "${sub.name} [$matName$texTag]$lockTag"
        }
        onSelectionChanged?.invoke()
        onSubcomponentChanged?.invoke()
        onRequestGlSync?.invoke()
        invalidate()
    }

    fun bindMaterialToSubcomponent(subId: Int, materialId: String) {
        val sub = subcomponents.firstOrNull { it.id == subId } ?: return
        sub.materialId = materialId
        refreshSubcomponentsAndMaterials(preservePrevious = true)
        selectSubcomponent(sub)
    }

    private fun findSubcomponentAtScreen(px: Float, py: Float): CadSubcomponentObject? {
        val m = mesh
        val tr = m.triIndices
        var bestFace = -1
        var bestZ = -999f
        for (t in 0 until m.triangleCount) {
            if (!triFront[t] && !sectionCutEnabled) continue
            if (px < triMinSx[t] - 6f || px > triMaxSx[t] + 6f || py < triMinSy[t] - 6f || py > triMaxSy[t] + 6f) continue
            val i0 = tr[t * 3]; val i1 = tr[t * 3 + 1]; val i2 = tr[t * 3 + 2]
            val zHit = sampleTriangleZAtScreen(px, py, scrX[i0], scrY[i0], rotZ[i0], scrX[i1], scrY[i1], rotZ[i1], scrX[i2], scrY[i2], rotZ[i2])
            if (zHit > -900f && zHit > bestZ) { bestZ = zHit; bestFace = t }
        }
        if (bestFace >= 0) {
            return subcomponents.firstOrNull { bestFace in it.faceIndices }
        }
        // Fallback: closest vertex within 28dp
        val maxD2 = (28f * resources.displayMetrics.density).let { it * it }
        var bestV = -1; var bestD2 = maxD2
        for (v in 0 until m.vertexCount) {
            val dx = scrX[v] - px; val dy = scrY[v] - py
            val d2 = dx * dx + dy * dy
            if (d2 < bestD2) { bestD2 = d2; bestV = v }
        }
        return if (bestV >= 0) subcomponents.firstOrNull { bestV in it.vertexIndices } else null
    }

    private fun performTapHoldSubcomponentPick(px: Float, py: Float) {
        if (subcomponents.isEmpty()) refreshSubcomponentsAndMaterials(false)
        val hit = findSubcomponentAtScreen(px, py) ?: return
        this.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        selectSubcomponent(hit)
        Toast.makeText(
            context,
            "◎ Selected ${hit.name} (${hit.vertexIndices.size}V) — Triple-tap & drag to move subcomponent",
            Toast.LENGTH_SHORT,
        ).show()
    }

    var renderMode: CadRenderMode = CadRenderMode.ISO_128_HIDDEN_LINE
    var editToolMode: CadEditToolMode = CadEditToolMode.ORBIT_VIEW
    var multiSelectEnabled: Boolean = false
    var surfaceCreaseDeg: Float = 28.0f
    var lastPickedSeedFace: Int = -1
    var cutAxisIndex: Int = 1 // 0=X, 1=Y, 2=Z
    val selectedVertices = HashSet<Int>()
    val selectedFaces = HashSet<Int>()

    fun cycleSurfaceCreasePreset(): Float {
        surfaceCreaseDeg = when {
            surfaceCreaseDeg < 20f -> 28.0f
            surfaceCreaseDeg < 36f -> 45.0f
            else -> 15.0f
        }
        if (editToolMode == CadEditToolMode.SELECT_SURFACE && lastPickedSeedFace in 0 until mesh.triangleCount) {
            selectedVertices.clear()
            selectedFaces.clear()
            val (surfV, surfF) = SenviaWavefrontObjIo.findContiguousSurfaceFaces(mesh, lastPickedSeedFace, surfaceCreaseDeg)
            selectedVertices.addAll(surfV)
            selectedFaces.addAll(surfF)
            onSelectionChanged?.invoke()
            invalidate()
        }
        return surfaceCreaseDeg
    }
    var onBeforeInteractiveMeshEdit: (() -> Unit)? = null
    var openGlHardwareActive: Boolean = false
    var onRequestGlSync: (() -> Unit)? = null
    var onSelectionChanged: (() -> Unit)? = null
    private var dragSnapshotTaken = false
    private var touchDownX = 0f
    private var touchDownY = 0f
    var yawRad: Float = 0.62f
    var pitchRad: Float = 0.42f
    var forceOrthographic3D: Boolean = false
    var turntableActive: Boolean = false
    var lastUserTouchMs: Long = 0L
    var customAlbedoBitmap: android.graphics.Bitmap? = null
    var zoomScale: Float = 1.0f
    var sectionCutEnabled: Boolean = false
    var sectionCutZ: Float = 0.15f
    var activeCamArtifact: CamGcodeArtifact? = null
    var activePhysicsAsset: CompiledCadPhysicsAsset? = null
    var showPhysicsOverlay: Boolean = true
    var assemblyExplodeFactor01: Float = 0.0f
    var showMoldedRubberCavityPreview: Boolean = false
    var activeMoldFillAnalysis: SenviaWavefrontObjIo.MoldFillVolumeAnalysis? = null
    private var vertExplodeDy = FloatArray(4096)
    private val gcodeCutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val gcodeRapidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(8f, 7f), 0f)
        color = 0xAAFB923C.toInt()
    } // -1..+1 in view/model space

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val visibleLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hiddenDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val centerChainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
    private val triPath = Path()
    private val vpRect = RectF()

    private var rotX = FloatArray(4096)
    private var rotY = FloatArray(4096)
    private var rotZ = FloatArray(4096)
    private var scrX = FloatArray(4096)
    private var scrY = FloatArray(4096)
    private var triOrder = IntArray(6000)
    private var triDepth = FloatArray(6000)
    private var triFront = BooleanArray(6000)
    private var triMinSx = FloatArray(6000)
    private var triMaxSx = FloatArray(6000)
    private var triMinSy = FloatArray(6000)
    private var triMaxSy = FloatArray(6000)

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(0.42f, 3.8f)
                invalidate()
                return true
            }
        },
    )

    init {
        ensureScratchCapacity(mesh.vertexCount, mesh.triangleCount)
    }

    private fun ensureScratchCapacity(vN: Int, tN: Int) {
        if (rotX.size < vN) {
            rotX = FloatArray(vN + 256); rotY = FloatArray(vN + 256); rotZ = FloatArray(vN + 256)
            scrX = FloatArray(vN + 256); scrY = FloatArray(vN + 256)
            vertExplodeDy = FloatArray(vN + 256)
        }
        if (triOrder.size < tN) {
            triOrder = IntArray(tN + 256); triDepth = FloatArray(tN + 256); triFront = BooleanArray(tN + 256)
            triMinSx = FloatArray(tN + 256); triMaxSx = FloatArray(tN + 256)
            triMinSy = FloatArray(tN + 256); triMaxSy = FloatArray(tN + 256)
        }
    }

    private fun activeMoveVertexSet(): Set<Int> {
        if (selectedVertices.isNotEmpty()) return selectedVertices
        if (selectedFaces.isNotEmpty()) {
            val out = HashSet<Int>(selectedFaces.size * 3)
            val tr = mesh.triIndices
            for (f in selectedFaces) {
                if (f in 0 until mesh.triangleCount) {
                    out.add(tr[f * 3]); out.add(tr[f * 3 + 1]); out.add(tr[f * 3 + 2])
                }
            }
            return out
        }
        return emptySet()
    }

    private fun performViewportPick(px: Float, py: Float) {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val m = mesh
        when (editToolMode) {
            CadEditToolMode.ORBIT_VIEW -> Unit
            CadEditToolMode.SELECT_POINT -> {
                var bestV = -1
                var bestDistSq = (26f * d) * (26f * d)
                var bestZ = -999f
                for (i in 0 until m.vertexCount) {
                    val dx = scrX[i] - px
                    val dy = scrY[i] - py
                    val d2 = dx * dx + dy * dy
                    if (d2 < bestDistSq || (d2 < bestDistSq * 1.15f && rotZ[i] > bestZ + 0.1f)) {
                        bestDistSq = d2
                        bestZ = rotZ[i]
                        bestV = i
                    }
                }
                if (!multiSelectEnabled) {
                    selectedVertices.clear()
                    selectedFaces.clear()
                }
                if (bestV >= 0) {
                    if (multiSelectEnabled && bestV in selectedVertices) selectedVertices.remove(bestV)
                    else selectedVertices.add(bestV)
                }
                onSelectionChanged?.invoke()
                invalidate()
            }
            CadEditToolMode.SELECT_FACE, CadEditToolMode.SELECT_SURFACE, CadEditToolMode.SELECT_ELEMENT -> {
                var bestFace = -1
                var bestZ = -999f
                val tr = m.triIndices
                for (t in 0 until m.triangleCount) {
                    if (!triFront[t] && !sectionCutEnabled) continue
                    if (px < triMinSx[t] - 3f || px > triMaxSx[t] + 3f || py < triMinSy[t] - 3f || py > triMaxSy[t] + 3f) continue
                    val i0 = tr[t * 3]; val i1 = tr[t * 3 + 1]; val i2 = tr[t * 3 + 2]
                    val zHit = sampleTriangleZAtScreen(
                        px, py,
                        scrX[i0], scrY[i0], rotZ[i0],
                        scrX[i1], scrY[i1], rotZ[i1],
                        scrX[i2], scrY[i2], rotZ[i2],
                    )
                    if (zHit > -900f && zHit > bestZ) {
                        bestZ = zHit
                        bestFace = t
                    }
                }
                if (!multiSelectEnabled) {
                    selectedVertices.clear()
                    selectedFaces.clear()
                }
                if (bestFace >= 0) {
                    lastPickedSeedFace = bestFace
                    when (editToolMode) {
                        CadEditToolMode.SELECT_SURFACE -> {
                            val (surfV, surfF) = SenviaWavefrontObjIo.findContiguousSurfaceFaces(m, bestFace, surfaceCreaseDeg)
                            if (multiSelectEnabled && bestFace in selectedFaces) {
                                selectedFaces.removeAll(surfF)
                                selectedVertices.clear()
                                for (rf in selectedFaces) {
                                    if (rf in 0 until m.triangleCount) {
                                        selectedVertices.add(tr[rf * 3])
                                        selectedVertices.add(tr[rf * 3 + 1])
                                        selectedVertices.add(tr[rf * 3 + 2])
                                    }
                                }
                            } else {
                                selectedVertices.addAll(surfV)
                                selectedFaces.addAll(surfF)
                            }
                        }
                        CadEditToolMode.SELECT_ELEMENT -> {
                            val seedV = tr[bestFace * 3]
                            val (compV, compF) = SenviaWavefrontObjIo.findConnectedElementVertices(m, seedV)
                            selectedVertices.addAll(compV)
                            selectedFaces.addAll(compF)
                        }
                        else -> {
                            if (multiSelectEnabled && bestFace in selectedFaces) selectedFaces.remove(bestFace)
                            else selectedFaces.add(bestFace)
                        }
                    }
                }
                onSelectionChanged?.invoke()
                invalidate()
            }
        }
    }

    var snapGridStep: Float = 0.0f // 0=Off, 0.05=5mm, 0.10=10mm, 0.25=25mm
    var showReferenceGrid: Boolean = true
    private var pendingDragX: Float = 0f
    private var pendingDragY: Float = 0f
    private var pendingDragZ: Float = 0f

    fun cycleSnapGridStep(): Float {
        snapGridStep = when {
            snapGridStep < 0.01f -> 0.05f
            snapGridStep < 0.08f -> 0.10f
            snapGridStep < 0.18f -> 0.25f
            else -> 0.0f
        }
        return snapGridStep
    }

    fun setStandardCameraView(yaw: Float, pitch: Float, zoom: Float = 1.0f) {
        yawRad = yaw
        pitchRad = pitch
        zoomScale = zoom
        onRequestGlSync?.invoke()
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        val slopPx = 12f * resources.displayMetrics.density.coerceAtLeast(1f)
        val multiTapPx = 36f * resources.displayMetrics.density.coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastUserTouchMs = System.currentTimeMillis()
                val nowMs = lastUserTouchMs
                touchDownX = event.x
                touchDownY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                pendingDragX = 0f; pendingDragY = 0f; pendingDragZ = 0f
                dragSnapshotTaken = false
                longPressFired = false
                val nearLastTap = abs(event.x - lastTapX) <= multiTapPx && abs(event.y - lastTapY) <= multiTapPx
                if (nowMs - lastTapMs <= 620L && nearLastTap) {
                    tapCount++
                } else {
                    tapCount = 1
                }
                lastTapMs = nowMs
                lastTapX = event.x
                lastTapY = event.y
                if (tapCount >= 3) {
                    tapCount = 0
                    gestureHandler.removeCallbacks(longPressRunnable)
                    if (activeSelectedSubcomponent() == null) {
                        findSubcomponentAtScreen(event.x, event.y)?.let { selectSubcomponent(it) }
                    }
                    if (activeSelectedSubcomponent() != null || selectedVertices.isNotEmpty()) {
                        tripleTapSubcomponentDragActive = true
                        concentricReticlePulseMs = nowMs
                        this.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        Toast.makeText(context, "✥ Triple-Tap Subcomponent Move Active — Drag to reposition", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    gestureHandler.removeCallbacks(longPressRunnable)
                    if (event.pointerCount == 1) {
                        gestureHandler.postDelayed(longPressRunnable, 380L)
                    }
                    if (editToolMode != CadEditToolMode.ORBIT_VIEW && renderMode != CadRenderMode.FOUR_VIEW_BLUEPRINT) {
                        performViewportPick(event.x, event.y)
                    }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                gestureHandler.removeCallbacks(longPressRunnable)
                tripleTapSubcomponentDragActive = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    if (abs(event.x - touchDownX) > slopPx || abs(event.y - touchDownY) > slopPx) {
                        gestureHandler.removeCallbacks(longPressRunnable)
                    }
                    if (longPressFired && !tripleTapSubcomponentDragActive && !stickySubcomponentDragEnabled) {
                        lastTouchX = event.x; lastTouchY = event.y
                        return true
                    }
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    val activeSub = activeSelectedSubcomponent()
                    val moveSubNow = tripleTapSubcomponentDragActive || stickySubcomponentDragEnabled
                    val moveSet = when {
                        moveSubNow && activeSub != null -> activeSub.vertexIndices
                        moveSubNow && selectedVertices.isNotEmpty() -> selectedVertices
                        editToolMode != CadEditToolMode.ORBIT_VIEW -> activeMoveVertexSet()
                        else -> emptySet()
                    }
                    if (moveSet.isNotEmpty() && (abs(event.x - touchDownX) > 4f || abs(event.y - touchDownY) > 4f || dragSnapshotTaken)) {
                        if (!dragSnapshotTaken) {
                            onBeforeInteractiveMeshEdit?.invoke()
                            dragSnapshotTaken = true
                        }
                        val radPx = (min(width.toFloat(), height.toFloat()) * 0.39f * zoomScale).coerceAtLeast(24f)
                        val sxModel = dx / radPx
                        val syModel = -dy / radPx
                        val cyaw = cos(yawRad); val syaw = sin(yawRad)
                        val cp = cos(pitchRad); val sp = sin(pitchRad)
                        var yWorld = syModel * cp
                        val z1 = -syModel * sp
                        var xWorld = sxModel * cyaw - z1 * syaw
                        var zWorld = sxModel * syaw + z1 * cyaw
                        // When a subcomponent is Surface-Locked, project drag tangentially along the locked plane!
                        val lock = activeSub?.surfaceLock
                        if (moveSubNow && lock != null) {
                            val dotN = xWorld * lock.planeNormalX + yWorld * lock.planeNormalY + zWorld * lock.planeNormalZ
                            xWorld -= lock.planeNormalX * dotN
                            yWorld -= lock.planeNormalY * dotN
                            zWorld -= lock.planeNormalZ * dotN
                        }
                        if (snapGridStep > 0.001f) {
                            pendingDragX += xWorld; pendingDragY += yWorld; pendingDragZ += zWorld
                            val sxSnap = ((pendingDragX / snapGridStep).toInt()) * snapGridStep
                            val sySnap = ((pendingDragY / snapGridStep).toInt()) * snapGridStep
                            val szSnap = ((pendingDragZ / snapGridStep).toInt()) * snapGridStep
                            if (sxSnap != 0f || sySnap != 0f || szSnap != 0f) {
                                pendingDragX -= sxSnap; pendingDragY -= sySnap; pendingDragZ -= szSnap
                                mesh = SenviaWavefrontObjIo.translateVertices(mesh, moveSet, sxSnap, sySnap, szSnap)
                            }
                        } else {
                            mesh = SenviaWavefrontObjIo.translateVertices(mesh, moveSet, xWorld, yWorld, zWorld)
                        }
                    } else {
                        yawRad += dx * 0.009f
                        pitchRad = (pitchRad + dy * 0.009f).coerceIn(-1.48f, 1.48f)
                        invalidate()
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                gestureHandler.removeCallbacks(longPressRunnable)
                tripleTapSubcomponentDragActive = false
                dragSnapshotTaken = false
                pendingDragX = 0f; pendingDragY = 0f; pendingDragZ = 0f
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val liveTf = SenviaPreferences.activeTypeface(context)
        val fs = SenviaPreferences.fontScale(context)
        textPaint.typeface = liveTf
        textPaint.textSize = 10.2f * d * fs
        val useGlForCurrentMode = openGlHardwareActive &&
            assemblyExplodeFactor01 <= 0.001f &&
            !showMoldedRubberCavityPreview &&
            !forceOrthographic3D &&
            customAlbedoBitmap == null && (
                renderMode == CadRenderMode.LIT_PHONG_SOLID ||
                    renderMode == CadRenderMode.PI_TESSELLATED_WIRE ||
                    renderMode == CadRenderMode.CAM_GCODE_TOOLPATH
                )
        if (useGlForCurrentMode) {
            onRequestGlSync?.invoke()
        } else {
            canvas.drawColor(0xFF040D12.toInt())
        }
        hiddenDashPaint.pathEffect = DashPathEffect(floatArrayOf(7.5f * d, 5.0f * d), 0f)
        centerChainPaint.pathEffect = DashPathEffect(floatArrayOf(14f * d, 4f * d, 3f * d, 4f * d), 0f)

        if (renderMode == CadRenderMode.FOUR_VIEW_BLUEPRINT) {
            val hw = w * 0.5f; val hh = h * 0.5f
            renderViewport(canvas, 0f, 0f, hw, hh, d, 0f, (PI * 0.5).toFloat(), ortho = true, badge = "TOP (XY/XZ)")
            renderViewport(canvas, hw, 0f, hw, hh, d, 0f, 0f, ortho = true, badge = "FRONT (XY)")
            renderViewport(canvas, 0f, hh, hw, hh, d, (PI * 0.5).toFloat(), 0f, ortho = true, badge = "RIGHT (ZY)")
            renderViewport(canvas, hw, hh, hw, hh, d, yawRad, pitchRad, ortho = false, badge = "3D ISO")
            visibleLinePaint.color = SenviaUiChrome.BORDER_TEAL
            visibleLinePaint.strokeWidth = 1f * d
            canvas.drawLine(hw, 0f, hw, h, visibleLinePaint)
            canvas.drawLine(0f, hh, w, hh, visibleLinePaint)
        } else {
            renderViewport(canvas, 0f, 0f, w, h, d, yawRad, pitchRad, ortho = forceOrthographic3D, badge = "${mesh.title} • ${renderMode.shortLabel}${if (forceOrthographic3D) " [ORTHO]" else ""}")
        }
    }

    private fun renderViewport(
        canvas: Canvas,
        vx: Float,
        vy: Float,
        vw: Float,
        vh: Float,
        d: Float,
        yaw: Float,
        pitch: Float,
        ortho: Boolean,
        badge: String,
    ) {
        val m = mesh
        val vCount = m.vertexCount
        val tCount = m.triangleCount
        ensureScratchCapacity(vCount, tCount)

        canvas.save()
        vpRect.set(vx + 1f, vy + 1f, vx + vw - 1f, vy + vh - 1f)
        canvas.clipRect(vpRect)

        // Subtle engineering blueprint build-plate XZ reference grid + symmetry centerlines (ISO 128-2 thin long-short chain)
        val cx = vx + vw * 0.5f
        val cy = vy + vh * 0.52f
        val cyaw = cos(yaw); val syaw = sin(yaw)
        val cp = cos(pitch); val sp = sin(pitch)
        val radPx = min(vw, vh) * 0.39f * zoomScale
        val camDist = 3.15f

        if (showReferenceGrid && !ortho) {
            visibleLinePaint.strokeWidth = 0.85f * d
            visibleLinePaint.color = 0x3322D3EE
            val gridSteps = 4
            val gridExtent = 1.0f
            fun projGrid(gx: Float, gy: Float, gz: Float, outArr: FloatArray) {
                val x1 = gx * cyaw + gz * syaw
                val z1 = -gx * syaw + gz * cyaw
                val y2 = gy * cp - z1 * sp
                val z2 = gy * sp + z1 * cp
                val persp = camDist / (camDist - z2).coerceAtLeast(0.45f)
                outArr[0] = cx + x1 * radPx * persp
                outArr[1] = cy - y2 * radPx * persp
            }
            val gpA = FloatArray(2); val gpB = FloatArray(2)
            for (g in -gridSteps..gridSteps) {
                val pos = (g.toFloat() / gridSteps.toFloat()) * gridExtent
                visibleLinePaint.color = if (g == 0) 0x5538BDF8 else 0x2622D3EE
                projGrid(pos, 0f, -gridExtent, gpA); projGrid(pos, 0f, gridExtent, gpB)
                canvas.drawLine(gpA[0], gpA[1], gpB[0], gpB[1], visibleLinePaint)
                projGrid(-gridExtent, 0f, pos, gpA); projGrid(gridExtent, 0f, pos, gpB)
                canvas.drawLine(gpA[0], gpA[1], gpB[0], gpB[1], visibleLinePaint)
            }
        }

        centerChainPaint.color = 0x55EAB308
        centerChainPaint.strokeWidth = 0.9f * d
        canvas.drawLine(vx + 10f * d, cy, vx + vw - 10f * d, cy, centerChainPaint)
        canvas.drawLine(cx, vy + 10f * d, cx, vy + vh - 10f * d, centerChainPaint)

        val verts = m.verticesXYZ
        for (i in 0 until vCount) vertExplodeDy[i] = 0f
        if (assemblyExplodeFactor01 > 0.001f && subcomponents.size > 1) {
            var meshMeanY = 0f
            for (i in 0 until vCount) meshMeanY += verts[i * 3 + 1]
            meshMeanY /= vCount.coerceAtLeast(1).toFloat()
            val sortedSubs = subcomponents.sortedBy { s ->
                var sy = 0f
                for (vi in s.vertexIndices) if (vi in 0 until vCount) sy += verts[vi * 3 + 1]
                sy / s.vertexIndices.size.coerceAtLeast(1).toFloat()
            }
            val midRank = (sortedSubs.size - 1) * 0.5f
            for ((rank, sub) in sortedSubs.withIndex()) {
                val dy = (rank - midRank) * 0.42f * assemblyExplodeFactor01
                for (vi in sub.vertexIndices) if (vi in 0 until vCount) vertExplodeDy[vi] = dy
            }
        }
        for (i in 0 until vCount) {
            val x = verts[i * 3]; val y = verts[i * 3 + 1] + vertExplodeDy[i]; val z = verts[i * 3 + 2]
            val x1 = x * cyaw + z * syaw
            val z1 = -x * syaw + z * cyaw
            val y2 = y * cp - z1 * sp
            val z2 = y * sp + z1 * cp
            rotX[i] = x1; rotY[i] = y2; rotZ[i] = z2
            val persp = if (ortho) 1.0f else (camDist / (camDist - z2).coerceAtLeast(0.45f))
            scrX[i] = cx + x1 * radPx * persp
            scrY[i] = cy - y2 * radPx * persp
        }

        // Classify triangles (front-facing, section-cut clipping, painter depth)
        val tris = m.triIndices
        val fNorms = m.faceNormalsXYZ
        var activeTriN = 0
        for (t in 0 until tCount) {
            val i0 = tris[t * 3]; val i1 = tris[t * 3 + 1]; val i2 = tris[t * 3 + 2]
            if (sectionCutEnabled) {
                val origZAvg = (verts[i0 * 3 + 2] + verts[i1 * 3 + 2] + verts[i2 * 3 + 2]) / 3f
                if (origZAvg > sectionCutZ) {
                    triFront[t] = false
                    triDepth[t] = -999f
                    continue
                }
            }
            val ax = scrX[i0]; val ay = scrY[i0]
            val bx = scrX[i1]; val by = scrY[i1]
            val cxS = scrX[i2]; val cyS = scrY[i2]
            // Screen-space signed area (Y points down -> negative cross = CCW front face)
            val area2 = (bx - ax) * (cyS - ay) - (by - ay) * (cxS - ax)
            val isFront = area2 < 0f
            triFront[t] = isFront
            triDepth[t] = (rotZ[i0] + rotZ[i1] + rotZ[i2]) / 3f
            triMinSx[t] = min(ax, min(bx, cxS)); triMaxSx[t] = max(ax, max(bx, cxS))
            triMinSy[t] = min(ay, min(by, cyS)); triMaxSy[t] = max(ay, max(by, cyS))
            triOrder[activeTriN++] = t
        }

        val useHiddenLine = (renderMode == CadRenderMode.ISO_128_HIDDEN_LINE || renderMode == CadRenderMode.FOUR_VIEW_BLUEPRINT)
        val skipCpuMeshFillForOpenGl = openGlHardwareActive && !useHiddenLine && !ortho && assemblyExplodeFactor01 <= 0.001f && customAlbedoBitmap == null

        if (skipCpuMeshFillForOpenGl) {
            // Hardware OpenGL ES 2.0 Z-buffered mesh & 3D CAM toolpath rendered underneath on CadObjOpenGlSurfaceView!
        } else if (!useHiddenLine) {
            // Painter's back-to-front sort on active triangles
            val sorted = triOrder.copyOf(activeTriN).sortedBy { triDepth[it] }
            GrovePiTessellationMath.beginTriangleBatch()
            for (t in sorted) {
                val i0 = tris[t * 3]; val i1 = tris[t * 3 + 1]; val i2 = tris[t * 3 + 2]
                if (!triFront[t] && !sectionCutEnabled) continue
                val nx = fNorms[t * 3]; val ny = fNorms[t * 3 + 1]; val nz = fNorms[t * 3 + 2]
                val rnx = nx * cyaw + nz * syaw
                val rnz1 = -nx * syaw + nz * cyaw
                val rny = ny * cp - rnz1 * sp
                val rnz = ny * sp + rnz1 * cp
                val ndotl = max(0f, rnx * 0.44f + rny * 0.62f + rnz * 0.65f)
                val spec = ndotl * ndotl * ndotl * 0.35f
                val shade = (0.24f + 0.72f * ndotl + spec).coerceIn(0.18f, 1.32f)
                val matTint = if (t < faceMaterialArgb.size && faceMaterialArgb[t] != 0) faceMaterialArgb[t] else 0xFF1F7A8C.toInt()
                val texBmp = customAlbedoBitmap
                val baseArgb = if (!triFront[t]) {
                    0xFF7A3E26.toInt()
                } else if (texBmp != null && texBmp.width > 1 && texBmp.height > 1) {
                    val cxU = ((verts[i0 * 3] + verts[i1 * 3] + verts[i2 * 3]) / 3f + 1f) * 0.5f
                    val cyV = (1f - ((verts[i0 * 3 + 1] + verts[i1 * 3 + 1] + verts[i2 * 3 + 1]) / 3f + 1f) * 0.5f)
                    val tx = (cxU * (texBmp.width - 1)).roundToInt().coerceIn(0, texBmp.width - 1)
                    val ty = (cyV * (texBmp.height - 1)).roundToInt().coerceIn(0, texBmp.height - 1)
                    texBmp.getPixel(tx, ty)
                } else {
                    matTint
                }
                val col = GrovePiTessellationMath.scaleColorRgb(baseArgb, shade, 255)
                GrovePiTessellationMath.pushTriangle(scrX[i0], scrY[i0], col, scrX[i1], scrY[i1], col, scrX[i2], scrY[i2], col)
            }
            GrovePiTessellationMath.flushTriangleBatch(
                canvas = canvas,
                fillPaint = fillPaint,
                drawWireEdges = (renderMode == CadRenderMode.PI_TESSELLATED_WIRE),
                wireColor = 0x6638F8FF,
                wireWidthPx = 0.85f * d,
                linePaint = visibleLinePaint,
            )
        } else {
            // ISO 128-2 / ASME Y14.2M Hidden-Line Engineering Renderer:
            //   1. Light technical blueprint silhouette wash over front triangles
            //   2. Evaluate sharp crease, boundary, section-cut, and silhouette edges (`sign(frontA) != sign(frontB)`)
            //   3. Ray-depth test edge midpoint against front-facing triangles:
            //      - Unoccluded -> Thick continuous Visible Line (`1.85dp`, Cyan/Ice)
            //      - Occluded   -> Medium evenly-dashed Hidden Line (`1.05dp`, Amber/Teal, preserving internal cavities & lugs!)
            val frontTris = IntArray(activeTriN)
            var frontN = 0
            for (k in 0 until activeTriN) {
                val t = triOrder[k]
                if (triFront[t]) {
                    frontTris[frontN++] = t
                    val i0 = tris[t * 3]; val i1 = tris[t * 3 + 1]; val i2 = tris[t * 3 + 2]
                    triPath.reset()
                    triPath.moveTo(scrX[i0], scrY[i0])
                    triPath.lineTo(scrX[i1], scrY[i1])
                    triPath.lineTo(scrX[i2], scrY[i2])
                    triPath.close()
                    fillPaint.color = 0x161E5F70
                    canvas.drawPath(triPath, fillPaint)
                }
            }

            val eVerts = m.edgeVertPairs
            val eTris = m.edgeTriPairs
            val eSharp = m.edgeIsSharpCrease
            hiddenDashPaint.color = 0xAA38A3A5.toInt()
            hiddenDashPaint.strokeWidth = 1.05f * d
            visibleLinePaint.strokeWidth = 1.85f * d

            // Draw dashed hidden lines in pass 1, then continuous visible lines in pass 2 (ISO 128-2 precedence rule!)
            val edgeStatus = IntArray(m.edgeCount) // 0=skip, 1=hidden dashed, 2=visible solid, 3=section-cut gold
            for (e in 0 until m.edgeCount) {
                val tA = eTris[e * 2]
                val tB = eTris[e * 2 + 1]
                val aAlive = tA >= 0 && triDepth[tA] > -900f
                val bAlive = tB >= 0 && triDepth[tB] > -900f
                if (!aAlive && !bAlive) continue

                val isSectionCutBoundary = sectionCutEnabled && (aAlive != bAlive) && tB >= 0
                val isSilhouette = aAlive && bAlive && (triFront[tA] != triFront[tB])
                if (!eSharp[e] && !isSilhouette && !isSectionCutBoundary) continue

                val v0 = eVerts[e * 2]; val v1 = eVerts[e * 2 + 1]
                val mx = 0.5f * (scrX[v0] + scrX[v1])
                val my = 0.5f * (scrY[v0] + scrY[v1])
                val mz = 0.5f * (rotZ[v0] + rotZ[v1])

                val frontIncident = (aAlive && triFront[tA]) || (bAlive && triFront[tB])
                var occluded = !frontIncident
                if (!occluded) {
                    // Test if any closer front-facing triangle covers `(mx, my)` with `z > mz + eps`
                    for (fi in 0 until frontN) {
                        val ft = frontTris[fi]
                        if (ft == tA || ft == tB) continue
                        if (triDepth[ft] <= mz - 0.14f) continue
                        if (mx < triMinSx[ft] || mx > triMaxSx[ft] || my < triMinSy[ft] || my > triMaxSy[ft]) continue
                        val j0 = tris[ft * 3]; val j1 = tris[ft * 3 + 1]; val j2 = tris[ft * 3 + 2]
                        val zHit = sampleTriangleZAtScreen(
                            mx, my,
                            scrX[j0], scrY[j0], rotZ[j0],
                            scrX[j1], scrY[j1], rotZ[j1],
                            scrX[j2], scrY[j2], rotZ[j2],
                        )
                        if (zHit > mz + 0.028f) {
                            occluded = true
                            break
                        }
                    }
                }
                edgeStatus[e] = when {
                    isSectionCutBoundary && !occluded -> 3
                    occluded -> 1
                    else -> 2
                }
            }

            // Pass 1: Hidden dashed edges
            for (e in 0 until m.edgeCount) {
                if (edgeStatus[e] == 1) {
                    val v0 = eVerts[e * 2]; val v1 = eVerts[e * 2 + 1]
                    canvas.drawLine(scrX[v0], scrY[v0], scrX[v1], scrY[v1], hiddenDashPaint)
                }
            }
            // Pass 2: Visible object & section-plane edges (strictly override hidden lines per ISO 128-2!)
            for (e in 0 until m.edgeCount) {
                val st = edgeStatus[e]
                if (st >= 2) {
                    val v0 = eVerts[e * 2]; val v1 = eVerts[e * 2 + 1]
                    visibleLinePaint.color = if (st == 3) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
                    visibleLinePaint.strokeWidth = if (st == 3) (2.3f * d) else (1.8f * d)
                    canvas.drawLine(scrX[v0], scrY[v0], scrX[v1], scrY[v1], visibleLinePaint)
                }
            }
        }

        // 3D CAM G-Code & M-Code Toolpath Overlay when CAM_GCODE_TOOLPATH is active!
        if (renderMode == CadRenderMode.CAM_GCODE_TOOLPATH && activeCamArtifact == null) {
            activeCamArtifact = SenviaObjCamGcodeEngine.generateCamProgram(m)
            onRequestGlSync?.invoke()
        }
        if (!skipCpuMeshFillForOpenGl && renderMode == CadRenderMode.CAM_GCODE_TOOLPATH) {
            val cam = activeCamArtifact ?: SenviaObjCamGcodeEngine.generateCamProgram(m).also { activeCamArtifact = it }
            gcodeRapidPaint.strokeWidth = 1.15f * d
            gcodeCutPaint.strokeWidth = 1.95f * d
            val totalLayers = max(1, cam.layerCount)
            for (seg in cam.toolpathSegments) {
                val x0r = seg.x0Norm * cyaw + seg.z0Norm * syaw
                val z0t = -seg.x0Norm * syaw + seg.z0Norm * cyaw
                val y0r = seg.y0Norm * cp - z0t * sp
                val z0r = seg.y0Norm * sp + z0t * cp

                val x1r = seg.x1Norm * cyaw + seg.z1Norm * syaw
                val z1t = -seg.x1Norm * syaw + seg.z1Norm * cyaw
                val y1r = seg.y1Norm * cp - z1t * sp
                val z1r = seg.y1Norm * sp + z1t * cp

                val p0 = if (ortho) 1.0f else (camDist / (camDist - z0r).coerceAtLeast(0.45f))
                val p1 = if (ortho) 1.0f else (camDist / (camDist - z1r).coerceAtLeast(0.45f))
                val sx0 = cx + x0r * radPx * p0
                val sy0 = cy - y0r * radPx * p0
                val sx1 = cx + x1r * radPx * p1
                val sy1 = cy - y1r * radPx * p1

                if (seg.isRapidTravel) {
                    canvas.drawLine(sx0, sy0, sx1, sy1, gcodeRapidPaint)
                } else {
                    val lf = (seg.layerIndex.toFloat() / totalLayers.toFloat()).coerceIn(0f, 1f)
                    val rr = (34 + lf * 210f).roundToInt().coerceIn(0, 255)
                    val gg = (228 - lf * 48f).roundToInt().coerceIn(0, 255)
                    val bb = (242 - lf * 168f).roundToInt().coerceIn(0, 255)
                    gcodeCutPaint.color = Color.argb(235, rr, gg, bb)
                    canvas.drawLine(sx0, sy0, sx1, sy1, gcodeCutPaint)
                }
            }
        }

        // Interactive Selection Overlay: Highlight selected CAD surface / faces with unified outer boundary contour!
        if (selectedFaces.isNotEmpty()) {
            val isSurfaceRegion = selectedFaces.size > 1
            fillPaint.color = if (isSurfaceRegion) 0x5E38BDF8 else 0x55F59E0B
            visibleLinePaint.color = if (isSurfaceRegion) 0x557DD3FC else 0xFFFBBF24.toInt()
            visibleLinePaint.strokeWidth = (if (isSurfaceRegion) 0.75f else 2.0f) * d
            for (f in selectedFaces) {
                if (f !in 0 until tCount) continue
                val a = tris[f * 3]; val b = tris[f * 3 + 1]; val c = tris[f * 3 + 2]
                triPath.reset()
                triPath.moveTo(scrX[a], scrY[a])
                triPath.lineTo(scrX[b], scrY[b])
                triPath.lineTo(scrX[c], scrY[c])
                triPath.close()
                canvas.drawPath(triPath, fillPaint)
                canvas.drawPath(triPath, visibleLinePaint)
            }
            if (isSurfaceRegion) {
                // Bold glowing gold perimeter outline around the entire selected CAD surface!
                visibleLinePaint.color = 0xFFFACC15.toInt()
                visibleLinePaint.strokeWidth = 2.35f * d
                val eVerts = m.edgeVertPairs
                val eTris = m.edgeTriPairs
                for (ei in 0 until m.edgeCount) {
                    val tA = eTris[ei * 2]
                    val tB = eTris[ei * 2 + 1]
                    val aSel = tA in selectedFaces
                    val bSel = tB >= 0 && tB in selectedFaces
                    if (aSel xor bSel) {
                        val v0 = eVerts[ei * 2]
                        val v1 = eVerts[ei * 2 + 1]
                        canvas.drawLine(scrX[v0], scrY[v0], scrX[v1], scrY[v1], visibleLinePaint)
                    }
                }
            }
        }
        if (editToolMode == CadEditToolMode.SELECT_POINT || selectedVertices.isNotEmpty()) {
            val strideV = max(1, vCount / 650)
            if (editToolMode == CadEditToolMode.SELECT_POINT) {
                fillPaint.color = 0xAA38BDF8.toInt()
                var vi = 0
                while (vi < vCount) {
                    if (vi !in selectedVertices) {
                        canvas.drawCircle(scrX[vi], scrY[vi], 2.5f * d, fillPaint)
                    }
                    vi += strideV
                }
            }
            fillPaint.color = 0xFFFACC15.toInt()
            visibleLinePaint.color = 0xFF040D12.toInt()
            visibleLinePaint.strokeWidth = 1.1f * d
            for (sv in selectedVertices) {
                if (sv in 0 until vCount) {
                    canvas.drawCircle(scrX[sv], scrY[sv], 4.6f * d, fillPaint)
                    canvas.drawCircle(scrX[sv], scrY[sv], 4.6f * d, visibleLinePaint)
                }
            }
        }

        // Corner 3D RGB XYZ World-Axis Triad Indicator (X=Red, Y=Green, Z=Blue)
        val triCx = vx + vw - 28f * d
        val triCy = vy + 28f * d
        val triLen = 17f * d
        val axisCols = intArrayOf(0xFFEF4444.toInt(), 0xFF22C55E.toInt(), 0xFF38BDF8.toInt())
        val axisLbls = arrayOf("X", "Y", "Z")
        visibleLinePaint.strokeWidth = 1.6f * d
        textPaint.textSize = 8.4f * d
        for (aIdx in 0..2) {
            val ax = if (aIdx == 0) 1f else 0f
            val ay = if (aIdx == 1) 1f else 0f
            val az = if (aIdx == 2) 1f else 0f
            val x1 = ax * cyaw + az * syaw
            val z1 = -ax * syaw + az * cyaw
            val y2 = ay * cp - z1 * sp
            val ex = triCx + x1 * triLen
            val ey = triCy - y2 * triLen
            visibleLinePaint.color = axisCols[aIdx]
            canvas.drawLine(triCx, triCy, ex, ey, visibleLinePaint)
            textPaint.color = axisCols[aIdx]
            canvas.drawText(axisLbls[aIdx], ex + 2.5f * d, ey + 3f * d, textPaint)
        }

        // Phase 2 Compiled Physics Overlay: 3D Center-of-Mass Crosshair (⊕ CoM), Convex Hull Vertices & SI Telemetry
        val phys = activePhysicsAsset
        if (phys != null && showPhysicsOverlay && phys.scaleMeters > 0.01f) {
            val invSc = 1.0f / phys.scaleMeters
            val cxM = phys.comX * invSc; val cyM = phys.comY * invSc; val czM = phys.comZ * invSc
            val rx1 = cxM * cyaw + czM * syaw
            val rz1 = -cxM * syaw + czM * cyaw
            val ry2 = cyM * cp - rz1 * sp
            val rz2 = cyM * sp + rz1 * cp
            val comPersp = if (ortho) 1f else camDist / (camDist - rz2).coerceAtLeast(0.45f)
            val comSx = cx + rx1 * radPx * comPersp
            val comSy = cy - ry2 * radPx * comPersp
            visibleLinePaint.color = 0xFF34D399.toInt()
            visibleLinePaint.strokeWidth = 1.8f * d
            canvas.drawCircle(comSx, comSy, 6.2f * d, visibleLinePaint)
            canvas.drawLine(comSx - 9f * d, comSy, comSx + 9f * d, comSy, visibleLinePaint)
            canvas.drawLine(comSx, comSy - 9f * d, comSx, comSy + 9f * d, visibleLinePaint)
            textPaint.color = 0xFF34D399.toInt()
            textPaint.textSize = 8.4f * d
            canvas.drawText("⊕CoM", comSx + 7f * d, comSy - 3f * d, textPaint)

            // Draw simplified 26-DOP convex hull vertex dots
            fillPaint.color = 0xBBFACC15.toInt()
            val hv = phys.convexHullVertsXYZ
            var hi = 0
            while (hi + 2 < hv.size) {
                val hx = hv[hi] * invSc; val hy = hv[hi + 1] * invSc; val hz = hv[hi + 2] * invSc
                val hx1 = hx * cyaw + hz * syaw
                val hz1 = -hx * syaw + hz * cyaw
                val hy2 = hy * cp - hz1 * sp
                val hz2 = hy * sp + hz1 * cp
                val hPersp = if (ortho) 1f else camDist / (camDist - hz2).coerceAtLeast(0.45f)
                canvas.drawCircle(cx + hx1 * radPx * hPersp, cy - hy2 * radPx * hPersp, 2.3f * d, fillPaint)
                hi += 3
            }

            textPaint.color = 0xFF34D399.toInt()
            textPaint.textSize = 8.4f * d
            canvas.drawText(
                String.format(
                    Locale.US,
                    "⚛ %s • %.1fkg • I=(%.1f,%.1f,%.1f) • L/D=%.1f • Buoy=%.2f× • Hull=%dv",
                    phys.material.name.take(18),
                    phys.massKg,
                    phys.ixx, phys.iyy, phys.izz,
                    phys.maxLiftToDrag,
                    phys.netBuoyancyRatio,
                    phys.convexHullVertexCount,
                ),
                vx + 8f * d,
                vy + vh - 20f * d,
                textPaint,
            )
        }

        // Stage 136: Concentric-Circle Subcomponent Selection Reticle & 3D Concentric Surface-Lock Alignment Rings!
        val selSub = activeSelectedSubcomponent()
        if (selSub != null && selSub.vertexIndices.isNotEmpty()) {
            var sxC = 0f; var syC = 0f; var szC = 0f
            var cntC = 0
            for (vi in selSub.vertexIndices) {
                if (vi in 0 until m.vertexCount) {
                    sxC += m.verticesXYZ[vi * 3]
                    syC += m.verticesXYZ[vi * 3 + 1]
                    szC += m.verticesXYZ[vi * 3 + 2]
                    cntC++
                }
            }
            if (cntC > 0) {
                sxC /= cntC; syC /= cntC; szC /= cntC
                var maxR = 0.14f
                for (vi in selSub.vertexIndices) {
                    if (vi in 0 until m.vertexCount) {
                        val dx = m.verticesXYZ[vi * 3] - sxC
                        val dy = m.verticesXYZ[vi * 3 + 1] - syC
                        val dz = m.verticesXYZ[vi * 3 + 2] - szC
                        val r = sqrt(dx * dx + dy * dy + dz * dz)
                        if (r > maxR) maxR = r
                    }
                }
                val r1x = sxC * cyaw + szC * syaw
                val r1z = -sxC * syaw + szC * cyaw
                val r2y = syC * cp - r1z * sp
                val r2z = syC * sp + r1z * cp
                val perspC = if (ortho) 1f else camDist / (camDist - r2z).coerceAtLeast(0.45f)
                val cenX = cx + r1x * radPx * perspC
                val cenY = cy - r2y * radPx * perspC
                val baseRadPx = (maxR * radPx * perspC * 0.88f).coerceIn(24f * d, min(vw, vh) * 0.42f)
                val isMovingSub = tripleTapSubcomponentDragActive || stickySubcomponentDragEnabled
                val ringCol = if (isMovingSub) 0xFF34D399.toInt() else SenviaUiChrome.ACCENT_GOLD
                visibleLinePaint.style = Paint.Style.STROKE
                // 3 Crisp Concentric Target Circles + 4 Cardinal Crosshair Ticks
                visibleLinePaint.color = ringCol
                visibleLinePaint.strokeWidth = 2.0f * d
                canvas.drawCircle(cenX, cenY, baseRadPx, visibleLinePaint)
                visibleLinePaint.color = (ringCol and 0x00FFFFFF) or 0xAA000000.toInt()
                visibleLinePaint.strokeWidth = 1.3f * d
                canvas.drawCircle(cenX, cenY, baseRadPx * 0.68f, visibleLinePaint)
                visibleLinePaint.color = if (isMovingSub) 0xFF34D399.toInt() else SenviaUiChrome.PRIMARY_CYAN
                canvas.drawCircle(cenX, cenY, baseRadPx * 0.34f, visibleLinePaint)
                val tickIn = baseRadPx * 0.82f; val tickOut = baseRadPx * 1.12f
                canvas.drawLine(cenX - tickOut, cenY, cenX - tickIn, cenY, visibleLinePaint)
                canvas.drawLine(cenX + tickIn, cenY, cenX + tickOut, cenY, visibleLinePaint)
                canvas.drawLine(cenX, cenY - tickOut, cenX, cenY - tickIn, visibleLinePaint)
                canvas.drawLine(cenX, cenY + tickIn, cenX, cenY + tickOut, visibleLinePaint)
                val matLabel = GroveEngineeringAndMaterialsTables.findMaterialSpec(selSub.materialId).name.take(18)
                val moveHint = if (isMovingSub) " [✥ DRAG MOVE]" else " [3×Tap Move]"
                textPaint.color = ringCol
                textPaint.textSize = 9.0f * d
                canvas.drawText("◎ ${selSub.name} • $matLabel$moveHint", cenX - baseRadPx * 0.6f, cenY - baseRadPx - 6f * d, textPaint)
            }
        }
        // Render 4 Concentric 3D Alignment Circles on every active Surface-Locked mating plane!
        for (sub in subcomponents) {
            val lk = sub.surfaceLock ?: continue
            val nl = sqrt(lk.planeNormalX * lk.planeNormalX + lk.planeNormalY * lk.planeNormalY + lk.planeNormalZ * lk.planeNormalZ).coerceAtLeast(1e-4f)
            val nx = lk.planeNormalX / nl; val ny = lk.planeNormalY / nl; val nz = lk.planeNormalZ / nl
            var upX = 0f; var upY = 1f; var upZ = 0f
            if (abs(ny) > 0.88f) { upX = 1f; upY = 0f; upZ = 0f }
            var t1x = ny * upZ - nz * upY; var t1y = nz * upX - nx * upZ; var t1z = nx * upY - ny * upX
            val t1l = sqrt(t1x * t1x + t1y * t1y + t1z * t1z).coerceAtLeast(1e-4f)
            t1x /= t1l; t1y /= t1l; t1z /= t1l
            val t2x = ny * t1z - nz * t1y; val t2y = nz * t1x - nx * t1z; val t2z = nx * t1y - ny * t1x
            val segs = 28
            fun projW(wx: Float, wy: Float, wz: Float): Pair<Float, Float> {
                val x1 = wx * cyaw + wz * syaw
                val z1 = -wx * syaw + wz * cyaw
                val y2 = wy * cp - z1 * sp
                val z2 = wy * sp + z1 * cp
                val ps = if (ortho) 1f else camDist / (camDist - z2).coerceAtLeast(0.45f)
                return (cx + x1 * radPx * ps) to (cy - y2 * radPx * ps)
            }
            for ((ri, ringFrac) in floatArrayOf(0.14f, 0.28f, 0.44f, 0.62f).withIndex()) {
                visibleLinePaint.color = if ((ri and 1) == 0) 0xDD38BDF8.toInt() else 0xCCFACC15.toInt()
                visibleLinePaint.strokeWidth = (if (ri == 1) 1.9f else 1.2f) * d
                var prev = projW(lk.planePointX + t1x * ringFrac, lk.planePointY + t1y * ringFrac, lk.planePointZ + t1z * ringFrac)
                for (si in 1..segs) {
                    val a = (si.toFloat() / segs) * 2f * PI.toFloat()
                    val ca = cos(a) * ringFrac; val sa = sin(a) * ringFrac
                    val cur = projW(lk.planePointX + t1x * ca + t2x * sa, lk.planePointY + t1y * ca + t2y * sa, lk.planePointZ + t1z * ca + t2z * sa)
                    canvas.drawLine(prev.first, prev.second, cur.first, cur.second, visibleLinePaint)
                    prev = cur
                }
            }
            val p0 = projW(lk.planePointX, lk.planePointY, lk.planePointZ)
            val pN = projW(lk.planePointX + nx * 0.34f, lk.planePointY + ny * 0.34f, lk.planePointZ + nz * 0.34f)
            visibleLinePaint.color = 0xFF34D399.toInt()
            visibleLinePaint.strokeWidth = 2.1f * d
            canvas.drawLine(p0.first, p0.second, pN.first, pN.second, visibleLinePaint)
        }

        // Optional Translucent Injection-Molded Rubber Tire & Sprue/Runner Cavity Fill Overlay
        if (showMoldedRubberCavityPreview) {
            val mf = activeMoldFillAnalysis ?: SenviaWavefrontObjIo.computeInjectionMoldFillAnalysis(m, subcomponents)
            val rIn = mf.cavityInnerRadiusNorm
            val rOut = mf.cavityOuterRadiusNorm
            val cavSegs = 28
            fun projCav(wx: Float, wy: Float, wz: Float): Pair<Float, Float> {
                val x1 = wx * cyaw + wz * syaw
                val z1 = -wx * syaw + wz * cyaw
                val y2 = wy * cp - z1 * sp
                val z2 = wy * sp + z1 * cp
                val ps = if (ortho) 1f else camDist / (camDist - z2).coerceAtLeast(0.45f)
                return (cx + x1 * radPx * ps) to (cy - y2 * radPx * ps)
            }
            visibleLinePaint.style = Paint.Style.STROKE
            visibleLinePaint.strokeWidth = 2.1f * d
            visibleLinePaint.color = 0xCC10B981.toInt()
            for (tierY in floatArrayOf(-0.22f, 0.0f, 0.22f)) {
                for (rRing in floatArrayOf(rIn, rOut)) {
                    var prev = projCav(rRing, tierY, 0f)
                    for (si in 1..cavSegs) {
                        val a = (si.toFloat() / cavSegs) * 2f * PI.toFloat()
                        val cur = projCav(rRing * cos(a), tierY, rRing * sin(a))
                        canvas.drawLine(prev.first, prev.second, cur.first, cur.second, visibleLinePaint)
                        prev = cur
                    }
                }
            }
            // Radial molded rubber tread ribs connecting inner bead ring to outer engraved tread
            visibleLinePaint.color = 0x7710B981.toInt()
            visibleLinePaint.strokeWidth = 1.2f * d
            for (si in 0 until 16) {
                val a = (si.toFloat() / 16f) * 2f * PI.toFloat()
                val ca = cos(a); val sa = sin(a)
                val pA = projCav(rIn * ca, 0.0f, rIn * sa)
                val pB = projCav(rOut * ca, 0.0f, rOut * sa)
                canvas.drawLine(pA.first, pA.second, pB.first, pB.second, visibleLinePaint)
            }
            // Central molten elastomer sprue + 4 radial runner gates feeding the tire bead cavity
            visibleLinePaint.color = 0xEE38BDF8.toInt()
            visibleLinePaint.strokeWidth = 2.6f * d
            val spTop = projCav(0f, 0.56f + 0.42f * assemblyExplodeFactor01, 0f)
            val spMid = projCav(0f, 0.16f, 0f)
            canvas.drawLine(spTop.first, spTop.second, spMid.first, spMid.second, visibleLinePaint)
            for (ri in 0 until 4) {
                val ra = ri * (PI.toFloat() * 0.5f)
                val gate = projCav(rIn * cos(ra), 0.16f, rIn * sin(ra))
                canvas.drawLine(spMid.first, spMid.second, gate.first, gate.second, visibleLinePaint)
            }
            textPaint.color = 0xFF34D399.toInt()
            textPaint.textSize = 8.6f * d
            canvas.drawText(
                String.format(
                    Locale.US,
                    "💉 Fill: %.1f cm³ (+%.1f sprue) • %s %.1f g • Clamp %.1f t",
                    mf.netCavityFillCm3,
                    mf.sprueAndRunnerCm3,
                    mf.polymerLabel,
                    mf.shotWeightGrams,
                    mf.requiredClampForceTons,
                ),
                vx + 8f * d,
                vy + vh - 32f * d,
                textPaint,
            )
        }

        // Viewport engineering title block + live mm bounding box readout
        textPaint.color = SenviaUiChrome.ACCENT_GOLD
        textPaint.textSize = 9.8f * d
        canvas.drawText(badge, vx + 8f * d, vy + 16f * d, textPaint)
        textPaint.color = SenviaUiChrome.MUTED_SLATE
        textPaint.textSize = 8.8f * d
        val meas = SenviaWavefrontObjIo.measureMesh(m, selectedVertices)
        val snapStr = if (snapGridStep > 0.001f) " • Snap:${(snapGridStep * 100f).roundToInt()}mm" else ""
        val selSummary = if (selectedVertices.isNotEmpty() || selectedFaces.isNotEmpty()) {
            " • Sel:${selectedVertices.size}V/${selectedFaces.size}F"
        } else ""
        canvas.drawText(
            "${String.format(Locale.US, "%.0f×%.0f×%.0fmm", meas.widthMm, meas.heightMm, meas.depthMm)} • V=${m.vertexCount}/F=${m.triangleCount} • ${editToolMode.shortLabel}$snapStr$selSummary",
            vx + 8f * d,
            vy + vh - 8f * d,
            textPaint,
        )
        canvas.restore()
    }

    private fun sampleTriangleZAtScreen(
        px: Float, py: Float,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
    ): Float {
        val denom = (y1 - y2) * (x0 - x2) + (x2 - x1) * (y0 - y2)
        if (abs(denom) < 1e-4f) return -999f
        val w0 = ((y1 - y2) * (px - x2) + (x2 - x1) * (py - y2)) / denom
        val w1 = ((y2 - y0) * (px - x2) + (x0 - x2) * (py - y2)) / denom
        val w2 = 1.0f - w0 - w1
        if (w0 < -0.005f || w1 < -0.005f || w2 < -0.005f) return -999f
        return w0 * z0 + w1 * z1 + w2 * z2
    }
}

object SenviaWavefrontObjCadStudioOverlay {
    const val OVERLAY_TAG = "senvia_wavefront_obj_cad_overlay"
    @Volatile private var activeCanvasRef: java.lang.ref.WeakReference<WavefrontObjCadCanvasView>? = null
    @Volatile private var activeRefreshChromeRef: (() -> Unit)? = null
    @Volatile private var cachedDiscoveredObjFiles: List<File> = emptyList()
    @Volatile private var objDiscoveryRunning: Boolean = false

    fun activeCanvas(): WavefrontObjCadCanvasView? = activeCanvasRef?.get()

    fun applyCabAssemblyToActiveStudio(
        asm: SenviaCabGenerativeAssemblyDesigner.CabGeneratedAssembly,
        paintedFaceColors: Map<Int, Int>? = null,
    ): Boolean {
        val canvas = activeCanvasRef?.get() ?: return false
        canvas.customPaintedFaceColors.clear()
        canvas.subcomponents.clear()
        canvas.mesh = asm.combinedMesh
        // Map disjoint triangle-index islands back to exact component names & SI material IDs
        val assigned = HashSet<Int>()
        for (i in asm.componentRanges.indices) {
            val range = asm.componentRanges[i]
            val (label, matId) = asm.subcomponentLabels.getOrNull(i) ?: continue
            val match = canvas.subcomponents.firstOrNull { sub ->
                sub.id !in assigned && sub.faceIndices.any { it in range }
            }
            if (match != null) {
                assigned.add(match.id)
                match.name = label
                match.materialId = matId
            }
        }
        val fc = IntArray(canvas.mesh.triangleCount)
        for (sub in canvas.subcomponents) {
            val mat = com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables.findMaterialSpec(sub.materialId)
            val tint = if (sub.customColorArgb != 0) sub.customColorArgb else mat.previewArgb
            for (f in sub.faceIndices) if (f in fc.indices) fc[f] = tint
        }
        // Guarantee 100% of every component's triangle range carries its exact material tint in Canvas & GLES3
        for (i in asm.componentRanges.indices) {
            val range = asm.componentRanges[i]
            val matId = asm.subcomponentLabels.getOrNull(i)?.second ?: continue
            val tint = com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables.findMaterialSpec(matId).previewArgb
            for (f in range) if (f in fc.indices) fc[f] = tint
        }
        if (paintedFaceColors != null) {
            for ((f, c) in paintedFaceColors) {
                if (f in fc.indices) {
                    fc[f] = c
                    canvas.customPaintedFaceColors[f] = c
                }
            }
        }
        canvas.faceMaterialArgb = fc
        canvas.renderMode = CadRenderMode.LIT_PHONG_SOLID
        canvas.setStandardCameraView(0.78f, 0.50f, 1.05f)
        canvas.onSelectionChanged?.invoke()
        activeRefreshChromeRef?.invoke()
        canvas.onRequestGlSync?.invoke()
        canvas.invalidate()
        return true
    }

    fun closeIfOpen(activity: Activity): Boolean {
        SenviaCabLiveBuildAnimator.stopActiveAnimation(activity)
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        content.removeView(existing)
        return true
    }

    fun buildEmbeddedPanel(
        activity: Activity,
        tf: Typeface,
        initialObjFile: File? = null,
        onClose: (() -> Unit)? = null,
        includeMediaBanner: Boolean = (onClose != null),
    ): LinearLayout {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }

        val cadCanvas = WavefrontObjCadCanvasView(activity, tf).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        activeCanvasRef = java.lang.ref.WeakReference(cadCanvas)
        if (initialObjFile != null && initialObjFile.isFile) {
            runCatching {
                val txt = initialObjFile.readText(StandardCharsets.UTF_8)
                cadCanvas.mesh = SenviaWavefrontObjIo.parseObjText(initialObjFile.name, txt)
            }.onFailure {
                Toast.makeText(activity, "Failed to parse ${initialObjFile.name}: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        }

        fun pill(lbl: String, stroke: Int, selected: Boolean = false, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 9.6f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (selected) 0xFF194852.toInt() else 0xFF091B22.toInt(),
                if (selected) SenviaUiChrome.ACCENT_GOLD else stroke,
                11f * d,
                if (selected) 2 else 1,
            )
            setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (5 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        if (onClose != null) {
            val hdr = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, (5 * d).roundToInt())
            }
            hdr.addView(pill("← Back", SenviaUiChrome.PRIMARY_CYAN) { onClose() })
            hdr.addView(TextView(activity).apply {
                typeface = tf
                textSize = 11.2f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "3D WAVEFRONT *.OBJ & ISO 128-2 HIDDEN-LINE CAD STUDIO"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = (4 * d).roundToInt()
                }
            })
            hdr.addView(pill("✕ Close", Color.parseColor("#EF4444")) { onClose() })
            panel.addView(hdr)
            if (includeMediaBanner) {
                panel.addView(com.senvia.workspace.audio.SenviaTopPageDspMediaBannerView(activity))
            }
        }

        val undoStack = ArrayDeque<WavefrontObjMesh>(24)
        val redoStack = ArrayDeque<WavefrontObjMesh>(24)
        var newFileCounter = 1
        var appendDesignMode = true
        var activeCadTab = 0 // 0=Select&View, 1=Primitives, 2=Transform, 3=Model, 4=Measure&CAM
        var offsetPresetIdx = 0 // 0=Center, 1=+TopY, 2=+RightX, 3=+FrontZ
        val offsetLabels = arrayOf("Anchor: Center", "Anchor: +Top Y", "Anchor: +Side X", "Anchor: +Front Z")
        val offsetCoords = arrayOf(
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(0f, 0.58f, 0f),
            floatArrayOf(0.58f, 0f, 0f),
            floatArrayOf(0f, 0f, 0.58f),
        )
        var activePreset: CadBuiltinPreset? = if (initialObjFile == null) CadBuiltinPreset.TIRE_MOLD_32_SEG else null

        fun pushUndoSnapshot() {
            if (undoStack.size >= 24) undoStack.removeFirst()
            undoStack.addLast(cadCanvas.mesh)
            redoStack.clear()
            cadCanvas.activeCamArtifact = null
        }
        cadCanvas.onBeforeInteractiveMeshEdit = { pushUndoSnapshot() }

        // Row 1: Top Mode Bar (Render Backend, +New, Import, Undo/Redo, RenderModes, SectionCut, CAM, Save)
        val modeScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val modeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (3 * d).roundToInt())
        }
        val sectionBarWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((6 * d).roundToInt(), (2 * d).roundToInt(), (6 * d).roundToInt(), (3 * d).roundToInt())
        }

        lateinit var rebuildModeRow: () -> Unit
        lateinit var rebuildPresetRow: () -> Unit
        lateinit var rebuildCadToolbox: () -> Unit

        val cadGlView: com.senvia.workspace.sims.CadObjOpenGlSurfaceView? = runCatching {
            com.senvia.workspace.sims.CadObjOpenGlSurfaceView(activity)
        }.getOrNull()

        fun syncCadOpenGlBackend() {
            com.senvia.workspace.sims.SenviaSimulatorConfig.sync(activity)
            val glSupportedMode = !cadCanvas.forceOrthographic3D && cadCanvas.customAlbedoBitmap == null && (
                cadCanvas.renderMode == CadRenderMode.LIT_PHONG_SOLID ||
                    cadCanvas.renderMode == CadRenderMode.PI_TESSELLATED_WIRE ||
                    cadCanvas.renderMode == CadRenderMode.CAM_GCODE_TOOLPATH
                )
            val useGl = com.senvia.workspace.sims.SenviaSimulatorConfig.shouldUseOpenGlHardware() && cadGlView != null
            cadCanvas.openGlHardwareActive = useGl
            val wasHidden = cadGlView?.visibility != View.VISIBLE
            cadGlView?.visibility = if (useGl && glSupportedMode) View.VISIBLE else View.GONE
            if (useGl && glSupportedMode && cadGlView != null) {
                cadGlView.syncState(
                    mesh = cadCanvas.mesh,
                    renderMode = cadCanvas.renderMode,
                    yawRad = cadCanvas.yawRad,
                    pitchRad = cadCanvas.pitchRad,
                    zoomScale = cadCanvas.zoomScale,
                    sectionCutEnabled = cadCanvas.sectionCutEnabled,
                    sectionCutZ = cadCanvas.sectionCutZ,
                    camArtifact = cadCanvas.activeCamArtifact,
                    selectedFaces = cadCanvas.selectedFaces,
                    selectedVertices = cadCanvas.selectedVertices,
                    showGizmoAxes = cadCanvas.selectedVertices.isNotEmpty() || cadCanvas.selectedFaces.isNotEmpty(),
                    showDimensionBox = true,
                    faceColorsArgb = cadCanvas.faceMaterialArgb,
                )
                cadGlView.requestRender()
                if (wasHidden) {
                    cadGlView.post { cadGlView.requestRender() }
                    cadGlView.postDelayed({ cadGlView.requestRender() }, 96L)
                }
            }
        }
        cadCanvas.onRequestGlSync = { syncCadOpenGlBackend() }

        fun activeSelectionVertices(): Set<Int> {
            if (cadCanvas.selectedVertices.isNotEmpty()) return cadCanvas.selectedVertices
            val s = HashSet<Int>()
            for (f in cadCanvas.selectedFaces) {
                if (f in 0 until cadCanvas.mesh.triangleCount) {
                    s.add(cadCanvas.mesh.triIndices[f * 3])
                    s.add(cadCanvas.mesh.triIndices[f * 3 + 1])
                    s.add(cadCanvas.mesh.triIndices[f * 3 + 2])
                }
            }
            return s
        }

        fun promptNumericTriplet(
            title: String,
            hintX: String,
            hintY: String,
            hintZ: String,
            defX: String,
            defY: String,
            defZ: String,
            onApply: (Float, Float, Float) -> Unit,
        ) {
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).roundToInt(), (8 * d).roundToInt(), (14 * d).roundToInt(), (4 * d).roundToInt())
            }
            fun mkEd(hintTxt: String, defTxt: String): EditText = EditText(activity).apply {
                typeface = tf; textSize = 11.5f; hint = hintTxt; setText(defTxt)
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                setTextColor(SenviaUiChrome.TEXT_ICE)
            }
            val ex = mkEd(hintX, defX); val ey = mkEd(hintY, defY); val ez = mkEd(hintZ, defZ)
            box.addView(ex); box.addView(ey); box.addView(ez)
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("Apply") { _, _ ->
                    val vx = ex.text?.toString()?.toFloatOrNull() ?: defX.toFloat()
                    val vy = ey.text?.toString()?.toFloatOrNull() ?: defY.toFloat()
                    val vz = ez.text?.toString()?.toFloatOrNull() ?: defZ.toFloat()
                    onApply(vx, vy, vz)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        rebuildModeRow = {
            syncCadOpenGlBackend()
            modeRow.removeAllViews()
            modeRow.addView(pill(com.senvia.workspace.sims.SenviaSimulatorConfig.renderBackendCached.shortLabel, Color.parseColor("#38BDF8"), selected = cadCanvas.openGlHardwareActive) {
                com.senvia.workspace.sims.SenviaSimulatorConfig.cycleRenderBackend(activity)
                syncCadOpenGlBackend()
                rebuildModeRow()
                cadCanvas.invalidate()
            })
            modeRow.addView(pill("📄 +New .OBJ", Color.parseColor("#38BDF8")) {
                pushUndoSnapshot()
                activePreset = null
                cadCanvas.selectedVertices.clear()
                cadCanvas.selectedFaces.clear()
                val name = String.format(Locale.US, "senvia_design_%02d", newFileCounter++)
                cadCanvas.mesh = SenviaObjDesignWorkshop.createNewBlankObjMesh(name, seedPlinth = true)
                rebuildModeRow()
                rebuildPresetRow()
                Toast.makeText(activity, "Started new .OBJ file '$name.obj'", Toast.LENGTH_SHORT).show()
            })
            if (undoStack.isNotEmpty()) {
                modeRow.addView(pill("↶ Undo (${undoStack.size})", Color.parseColor("#F59E0B")) {
                    if (undoStack.isNotEmpty()) {
                        if (redoStack.size >= 24) redoStack.removeFirst()
                        redoStack.addLast(cadCanvas.mesh)
                        cadCanvas.mesh = undoStack.removeLast()
                        cadCanvas.selectedFaces.clear()
                        cadCanvas.selectedVertices.clear()
                        rebuildModeRow(); rebuildCadToolbox()
                    }
                })
            }
            if (redoStack.isNotEmpty()) {
                modeRow.addView(pill("↷ Redo (${redoStack.size})", Color.parseColor("#38BDF8")) {
                    if (redoStack.isNotEmpty()) {
                        if (undoStack.size >= 24) undoStack.removeFirst()
                        undoStack.addLast(cadCanvas.mesh)
                        cadCanvas.mesh = redoStack.removeLast()
                        rebuildModeRow(); rebuildCadToolbox()
                    }
                })
            }
            for (rm in CadRenderMode.values()) {
                val sel = cadCanvas.renderMode == rm
                modeRow.addView(pill(rm.shortLabel, SenviaUiChrome.PRIMARY_CYAN, selected = sel) {
                    cadCanvas.renderMode = rm
                    rebuildModeRow()
                    cadCanvas.invalidate()
                })
            }
            modeRow.addView(pill("🏭 Mfg", Color.parseColor("#F59E0B"), selected = cadCanvas.showMoldedRubberCavityPreview) {
                cadCanvas.activeMoldFillAnalysis = SenviaWavefrontObjIo.computeInjectionMoldFillAnalysis(cadCanvas.mesh, cadCanvas.subcomponents)
                cadCanvas.showMoldedRubberCavityPreview = !cadCanvas.showMoldedRubberCavityPreview
                rebuildModeRow(); cadCanvas.invalidate()
            })
            modeRow.addView(pill("⚛ Physics / Sim", Color.parseColor("#34D399"), selected = cadCanvas.activePhysicsAsset != null) {
                SenviaGroveObjStudioBridge.showPhysicsCompilerAndHotSwapDialog(
                    activity = activity,
                    currentMeshProvider = { cadCanvas.mesh },
                    onCompiledUpdated = { compiled ->
                        cadCanvas.activePhysicsAsset = compiled
                        cadCanvas.showPhysicsOverlay = true
                        rebuildModeRow(); rebuildCadToolbox(); cadCanvas.invalidate()
                    },
                )
            })
            modeRow.addView(pill("💾 Save .OBJ", Color.parseColor("#34D399")) {
                runCatching {
                    val cadDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "CAD").apply { this.mkdirs() }
                    val safeName = cadCanvas.mesh.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_')
                    val outFile = File(cadDir, "${safeName.ifBlank { "senvia_model" }}.obj")
                    outFile.writeText(SenviaWavefrontObjIo.exportToWavefrontObjStringWithSubcomponents(cadCanvas.mesh, cadCanvas.subcomponents), StandardCharsets.UTF_8)
                    rebuildPresetRow()
                    Toast.makeText(activity, "Saved Wavefront .OBJ -> ${outFile.absolutePath}", Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(activity, "Save failed: ${it.message}", Toast.LENGTH_SHORT).show()
                }
            })
        }
        rebuildModeRow()
        modeScroll.addView(modeRow)
        panel.addView(modeScroll)

        // Stage 136 Interactive Pop-Up Dialogs: Material Binding, Merge Subcomponents, Surface Locking (Concentric Rings) & Machine-Screw Threads!
        fun showSubcomponentMaterialBindingDialog() {
            if (cadCanvas.subcomponents.isEmpty()) cadCanvas.refreshSubcomponentsAndMaterials(false)
            val subs = cadCanvas.subcomponents
            if (subs.isEmpty()) {
                Toast.makeText(activity, "No subcomponents detected.", Toast.LENGTH_SHORT).show()
                return
            }
            val subLabels = subs.map { s ->
                val m = GroveEngineeringAndMaterialsTables.findMaterialSpec(s.materialId)
                "${s.name}  (${s.vertexIndices.size}V/${s.faceIndices.size}F) — [${m.name.take(22)}]"
            }.toTypedArray()
            val selIdx = subs.indexOfFirst { it.id == cadCanvas.selectedSubcomponentId }.coerceAtLeast(0)
            var chosenSub = subs[selIdx]
            AlertDialog.Builder(activity)
                .setTitle("Bind Material to Subcomponent")
                .setSingleChoiceItems(subLabels, selIdx) { _, which ->
                    chosenSub = subs[which]
                    cadCanvas.selectSubcomponent(chosenSub)
                }
                .setPositiveButton("Choose Material…") { _, _ ->
                    val mats = GroveEngineeringAndMaterialsTables.PHYSICAL_MATERIALS
                    val matLabels = mats.map { m ->
                        "${m.name}  [ρ=${m.densityKgM3.roundToInt()} kg/m³ | E=${m.youngsModulusGpa} GPa | σ_y=${m.yieldStrengthMpa} MPa]"
                    }.toTypedArray()
                    val curMatIdx = mats.indexOfFirst { it.id == chosenSub.materialId }.coerceAtLeast(0)
                    AlertDialog.Builder(activity)
                        .setTitle("Material for ${chosenSub.name}")
                        .setSingleChoiceItems(matLabels, curMatIdx) { dMat, mIdx ->
                            val mat = mats[mIdx]
                            cadCanvas.bindMaterialToSubcomponent(chosenSub.id, mat.id)
                            cadCanvas.activePhysicsAsset = SenviaCadPhysicsCompiler.compileSubcomponentAssembly(
                                cadCanvas.mesh,
                                cadCanvas.subcomponents,
                                cadCanvas.activePhysicsAsset?.scaleMeters ?: 1.0f,
                                cadCanvas.activePhysicsAsset?.shellFillFactor01 ?: 0.25f,
                            )
                            rebuildModeRow()
                            cadCanvas.invalidate()
                            dMat.dismiss()
                            Toast.makeText(activity, "Bound ${mat.name} → ${chosenSub.name}", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                .setNeutralButton("Assembly BOM") { _, _ ->
                    val bom = buildString {
                        appendLine("Subcomponent Multi-Material Assembly BOM:")
                        for (s in subs) {
                            val m = GroveEngineeringAndMaterialsTables.findMaterialSpec(s.materialId)
                            appendLine("• ${s.name}: ${m.name} (${m.specCode}) — ρ=${m.densityKgM3.roundToInt()} kg/m³, E=${m.youngsModulusGpa} GPa${if (s.surfaceLock != null) " [LOCKED]" else ""}")
                        }
                    }
                    AlertDialog.Builder(activity).setTitle("Assembly Material BOM").setMessage(bom).setPositiveButton("Close", null).show()
                }
                .setNegativeButton("Close", null)
                .show()
        }

        fun showColorAndTexturePainterDialog() {
            if (cadCanvas.subcomponents.isEmpty()) cadCanvas.refreshSubcomponentsAndMaterials(false)
            val selSub = cadCanvas.activeSelectedSubcomponent()
            val targetLabel = when {
                selSub != null -> "Part: ${selSub.name}"
                cadCanvas.selectedFaces.isNotEmpty() -> "Selected Faces (${cadCanvas.selectedFaces.size}F)"
                else -> "Whole Object (${cadCanvas.subcomponents.size} parts)"
            }
            val swatchNames = arrayOf(
                "Ruby Red (#D9383A)",
                "Cobalt Blue (#2563EB)",
                "Emerald Forest (#15803D)",
                "Obsidian Carbon (#1F2937)",
                "Pearl White (#F1F5F9)",
                "Racing Gold (#D97706)",
                "Brushed Titanium (#94A3B8)",
                "Hinoki Cedar (#A1623B)",
                "Carved Basalt (#475569)",
                "Patina Bronze (#8B693D)",
                "Terracotta Clay (#C2593F)",
                "Quartz Ice (#38BDF8)",
            )
            val swatchArgbs = intArrayOf(
                0xFFD9383A.toInt(), 0xFF2563EB.toInt(), 0xFF15803D.toInt(), 0xFF1F2937.toInt(),
                0xFFF1F5F9.toInt(), 0xFFD97706.toInt(), 0xFF94A3B8.toInt(), 0xFFA1623B.toInt(),
                0xFF475569.toInt(), 0xFF8B693D.toInt(), 0xFFC2593F.toInt(), 0xFF38BDF8.toInt(),
            )
            val texKinds = com.senvia.workspace.grove.ProceduralTextureKind.values()
            val texLabels = texKinds.map { it.label }.toTypedArray()

            var pickedColorArgb = selSub?.customColorArgb?.takeIf { it != 0 } ?: swatchArgbs[0]
            var pickedTex = selSub?.textureKind ?: com.senvia.workspace.grove.ProceduralTextureKind.CEDAR_WOOD

            val root = ScrollView(activity)
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val p = (12 * d).roundToInt()
                setPadding(p, p, p, p)
            }
            root.addView(col)
            col.addView(TextView(activity).apply {
                typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "🎨 Target: $targetLabel"
            })
            val hexInput = EditText(activity).apply {
                this.hint = "#RRGGBB (e.g. #D9383A)"
                setText(String.format(Locale.US, "#%06X", pickedColorArgb and 0xFFFFFF))
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setHintTextColor(0xFF88AABB.toInt())
                this.textSize = 11f
            }
            val colorSpinner = Spinner(activity).apply {
                this.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, swatchNames)
                this.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        pickedColorArgb = swatchArgbs[pos]
                        hexInput.setText(String.format(Locale.US, "#%06X", pickedColorArgb and 0xFFFFFF))
                    }
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                }
            }
            val texSpinner = Spinner(activity).apply {
                this.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, texLabels)
                setSelection(texKinds.indexOf(pickedTex).coerceAtLeast(0))
                this.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        pickedTex = texKinds[pos]
                    }
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                }
            }
            val wholeChk = CheckBox(activity).apply {
                this.text = "Apply color & texture to entire object"
                this.isChecked = (selSub == null && cadCanvas.selectedFaces.isEmpty())
                setTextColor(SenviaUiChrome.TEXT_ICE)
            }
            col.addView(TextView(activity).apply { this.text = "Color Swatch:"; setTextColor(SenviaUiChrome.TEXT_ICE); this.textSize = 10f })
            col.addView(colorSpinner)
            col.addView(TextView(activity).apply { this.text = "Custom Hex (#RRGGBB):"; setTextColor(SenviaUiChrome.TEXT_ICE); this.textSize = 10f })
            col.addView(hexInput)
            col.addView(TextView(activity).apply { this.text = "Procedural Material Texture:"; setTextColor(SenviaUiChrome.TEXT_ICE); this.textSize = 10f })
            col.addView(texSpinner)
            col.addView(wholeChk)

            fun resolveChosenArgb(): Int {
                val raw = hexInput.text?.toString()?.trim().orEmpty()
                return runCatching { Color.parseColor(if (raw.startsWith("#")) raw else "#$raw") }.getOrDefault(pickedColorArgb)
            }

            AlertDialog.Builder(activity)
                .setTitle("🎨 Color & Procedural Texture Painter")
                .setView(root)
                .setPositiveButton("Apply Paint & Texture") { _, _ ->
                    val argb = resolveChosenArgb()
                    cadCanvas.paintColorAndTexture(argb, pickedTex, applyWholeObject = wholeChk.isChecked)
                    if (cadCanvas.renderMode == CadRenderMode.ISO_128_HIDDEN_LINE) {
                        cadCanvas.renderMode = CadRenderMode.LIT_PHONG_SOLID
                        rebuildModeRow()
                    }
                    Toast.makeText(activity, "Applied ${pickedTex.label} (#${String.format(Locale.US, "%06X", argb and 0xFFFFFF)})", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Save .OBJ + .MTL") { _, _ ->
                    val argb = resolveChosenArgb()
                    cadCanvas.paintColorAndTexture(argb, pickedTex, applyWholeObject = wholeChk.isChecked)
                    runCatching {
                        val cadDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "CAD").apply { mkdirs() }
                        val base = cadCanvas.mesh.title.replace(Regex("[^A-Za-z0-9_]+"), "_").ifBlank { "Senvia_Model" }
                        val mtlFile = File(cadDir, "$base.mtl")
                        val objFile = File(cadDir, "$base.obj")
                        mtlFile.writeText(SenviaWavefrontObjIo.exportCompanionMtlString(cadCanvas.mesh.title, cadCanvas.subcomponents), StandardCharsets.UTF_8)
                        objFile.writeText(SenviaWavefrontObjIo.exportToWavefrontObjStringWithSubcomponents(cadCanvas.mesh, cadCanvas.subcomponents, mtlFile.name), StandardCharsets.UTF_8)
                        val asset = cadCanvas.activePhysicsAsset ?: SenviaCadPhysicsCompiler.compileSubcomponentAssembly(cadCanvas.mesh, cadCanvas.subcomponents, 1.2f, 0.25f)
                        com.senvia.workspace.grove.SenviaWorldObjectRegistry.registerPhysicalCadObject(
                            idSlug = base,
                            displayName = cadCanvas.mesh.title,
                            category = "Painted CAD Object",
                            widthM = asset.widthM, heightM = asset.heightM, depthM = asset.depthM,
                            massKg = asset.massKg, volumeM3 = asset.displacedVolumeM3,
                            materialId = asset.material.id,
                            albedoArgb = argb,
                            textureKind = pickedTex,
                            objFilePath = objFile.absolutePath,
                        )
                        Toast.makeText(activity, "Saved ${objFile.name} + ${mtlFile.name} & registered SI Object!", Toast.LENGTH_LONG).show()
                    }.onFailure { err ->
                        Toast.makeText(activity, "Export error: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        }

        fun showRigidBodyPhysicsTestBenchDialog() {
            if (cadCanvas.subcomponents.isEmpty()) cadCanvas.refreshSubcomponentsAndMaterials(false)
            val baseScale = cadCanvas.activePhysicsAsset?.scaleMeters ?: 1.25f
            val baseFill = cadCanvas.activePhysicsAsset?.shellFillFactor01 ?: 0.22f
            val asset = cadCanvas.activePhysicsAsset ?: SenviaCadPhysicsCompiler.compileSubcomponentAssembly(
                cadCanvas.mesh, cadCanvas.subcomponents, baseScale, baseFill,
            )
            cadCanvas.activePhysicsAsset = asset
            val rb = asset.toRigidBodyState()
            val bench = com.senvia.workspace.physics.SenviaRigidBodyWorld.runEngineeringBench(rb)
            val carRig = asset.toVehicleDynamicsRig()
            val selColor = cadCanvas.subcomponents.firstOrNull { it.customColorArgb != 0 }?.customColorArgb ?: asset.material.previewArgb
            val selTex = cadCanvas.subcomponents.firstOrNull { it.textureKind != null }?.textureKind ?: com.senvia.workspace.grove.ProceduralTextureKind.CEDAR_WOOD

            val report = buildString {
                append(bench.formatSummary())
                appendLine()
                appendLine("── REAL-WORLD SI PROPERTIES ──")
                appendLine(String.format(Locale.US, "• Dimensions: %.2fm W × %.2fm H × %.2fm D", asset.widthM, asset.heightM, asset.depthM))
                appendLine(String.format(Locale.US, "• Volume: %.4f m³ | Density: %.0f kg/m³ | Mass: %.2f kg", asset.displacedVolumeM3, asset.material.densityKgM3, asset.massKg))
                appendLine(String.format(Locale.US, "• Friction: μ_s=%.2f (static) | μ_k=%.2f (kinetic) | e=%.2f | C_d=%.2f", rb.staticFrictionMuS, rb.kineticFrictionMuK, rb.restitution01, rb.dragCoeffCd))
                appendLine(String.format(Locale.US, "• Inertia: Ixx=%.2f | Iyy=%.2f | Izz=%.2f kg·m²", rb.ixx, rb.iyy, rb.izz))
                appendLine()
                appendLine("── 4-WHEEL VEHICLE DYNAMICS RIG (IF DRIVEN AS CAR) ──")
                appendLine(carRig.formatSpecSummary())
            }

            AlertDialog.Builder(activity)
                .setTitle("🧪 Rigid-Body Physics Bench — ${asset.title}")
                .setMessage(report)
                .setPositiveButton("🌲 Spawn Solid Body in Grove") { _, _ ->
                    val sim = com.senvia.workspace.grove.GroveSimulationHub.simulation
                    val prop = SenviaGroveObjStudioBridge.placeInteractiveObjInGrove(
                        context = activity,
                        sim = sim,
                        mesh = cadCanvas.mesh,
                        behavior = GroveInteractiveObjBehavior.INSCRIBED_LORE_OBELISK,
                        scaleMeters = asset.scaleMeters.coerceIn(0.35f, 2.8f),
                        primaryArgb = selColor,
                        customInscription = "${asset.title} • ${String.format(Locale.US, "%.1f", asset.massKg)}kg • μ_s=${rb.staticFrictionMuS}",
                    )
                    prop.compiledPhysics = asset
                    prop.rigidBody = asset.toRigidBodyState(prop.worldX, prop.worldY, prop.worldZ)
                    com.senvia.workspace.grove.SenviaWorldObjectRegistry.registerPhysicalCadObject(
                        idSlug = asset.assetId,
                        displayName = asset.title,
                        category = "Sanctuary Solid Body",
                        widthM = asset.widthM, heightM = asset.heightM, depthM = asset.depthM,
                        massKg = asset.massKg, volumeM3 = asset.displacedVolumeM3,
                        materialId = asset.material.id,
                        albedoArgb = selColor,
                        textureKind = selTex,
                    )
                    Toast.makeText(activity, "Spawned ${asset.title} (${asset.massKg.roundToInt()} kg) into Sanctuary Grove with live solid-body physics!", Toast.LENGTH_LONG).show()
                }
                .setNeutralButton("🏎 Link Car to Track Sim") { _, _ ->
                    val carAsset = if (asset.scaleMeters < 2.2f) {
                        SenviaCadPhysicsCompiler.compileSubcomponentAssembly(cadCanvas.mesh, cadCanvas.subcomponents, 4.45f, 0.18f)
                    } else asset
                    cadCanvas.activePhysicsAsset = carAsset
                    SenviaGroveObjStudioBridge.deployCompiledAssetToSim(activity, CadSimHotSwapTarget.DRIVING_SIM, carAsset)
                    val linkedRig = carAsset.toVehicleDynamicsRig()
                    com.senvia.workspace.grove.SenviaWorldObjectRegistry.registerPhysicalCadObject(
                        idSlug = carAsset.assetId,
                        displayName = carAsset.title,
                        category = "Drivable Vehicle",
                        widthM = linkedRig.widthM, heightM = linkedRig.heightM, depthM = linkedRig.lengthM,
                        massKg = linkedRig.massKg, volumeM3 = carAsset.displacedVolumeM3,
                        materialId = carAsset.material.id,
                        albedoArgb = selColor,
                        textureKind = selTex,
                    )
                    Toast.makeText(activity, "Linked to Track Car Sim: ${linkedRig.formatSpecSummary()}", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Close", null)
                .show()
        }

        fun showMergeSubcomponentsDialog() {
            if (cadCanvas.subcomponents.isEmpty()) cadCanvas.refreshSubcomponentsAndMaterials(false)
            val subs = cadCanvas.subcomponents
            if (subs.size < 2) {
                Toast.makeText(activity, "Add or import a 2nd subcomponent to merge.", Toast.LENGTH_SHORT).show()
                return
            }
            val checked = BooleanArray(subs.size) { i ->
                subs[i].id == cadCanvas.selectedSubcomponentId || i == 0 || (subs.size == 2)
            }
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).roundToInt(), (8 * d).roundToInt(), (14 * d).roundToInt(), (6 * d).roundToInt())
            }
            val boxes = ArrayList<CheckBox>(subs.size)
            for (i in subs.indices) {
                val cb = CheckBox(activity).apply {
                    typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${subs[i].name} (${subs[i].vertexIndices.size}V/${subs[i].faceIndices.size}F) — ${GroveEngineeringAndMaterialsTables.findMaterialSpec(subs[i].materialId).name.take(18)}"
                    isChecked = checked[i]
                }
                boxes.add(cb); col.addView(cb)
            }
            col.addView(TextView(activity).apply {
                typeface = tf; textSize = 10.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, (8 * d).roundToInt(), 0, (4 * d).roundToInt())
                text = "Weld Tolerance (merges vertices closer than tolerance):"
            })
            val tolSpinner = Spinner(activity).apply {
                this.adapter = ArrayAdapter(
                    activity,
                    android.R.layout.simple_spinner_dropdown_item,
                    arrayOf("Keep Distinct Seam (0.0 mm)", "Precision Weld (0.5 mm)", "Structural Weld (2.0 mm)"),
                )
                setSelection(1)
            }
            col.addView(tolSpinner)
            AlertDialog.Builder(activity)
                .setTitle("🔗 Merge Subcomponents & Weld Seam")
                .setView(ScrollView(activity).apply { addView(col) })
                .setPositiveButton("Merge Selected") { _, _ ->
                    val chosen = subs.filterIndexed { idx, _ -> boxes[idx].isChecked }
                    if (chosen.size < 2) {
                        Toast.makeText(activity, "Select at least 2 subcomponents.", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    val tolNorm = when (tolSpinner.selectedItemPosition) {
                        0 -> 0.0f
                        1 -> 0.005f
                        else -> 0.02f
                    }
                    pushUndoSnapshot()
                    val vUnion = HashSet<Int>()
                    for (c in chosen) vUnion.addAll(c.vertexIndices)
                    if (tolNorm > 0f) {
                        cadCanvas.mesh = SenviaWavefrontObjIo.mergeAndWeldSubcomponents(cadCanvas.mesh, vUnion, tolNorm)
                    }
                    val masterMat = chosen.first().materialId
                    cadCanvas.refreshSubcomponentsAndMaterials(preservePrevious = true)
                    cadCanvas.subcomponents.firstOrNull { it.vertexIndices.any { v -> v in vUnion } }?.let {
                        it.materialId = masterMat
                        it.name = "Merged_${chosen.first().name}"
                        cadCanvas.selectSubcomponent(it)
                    }
                    rebuildModeRow(); cadCanvas.invalidate()
                    Toast.makeText(activity, "🔗 Merged ${chosen.size} subcomponents (tol=${tolNorm * 100f}mm)", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        fun showSurfaceLockDialog() {
            if (cadCanvas.subcomponents.isEmpty()) cadCanvas.refreshSubcomponentsAndMaterials(false)
            val src = cadCanvas.activeSelectedSubcomponent() ?: cadCanvas.subcomponents.firstOrNull()
            if (src == null) {
                Toast.makeText(activity, "Tap-and-hold a subcomponent first to select it.", Toast.LENGTH_SHORT).show()
                return
            }
            val targetOptions = ArrayList<String>()
            val targetSubList = cadCanvas.subcomponents.filter { it.id != src.id }
            targetOptions.add("Ground Datum Plane XZ (Y = -0.80)")
            targetOptions.add("Front Datum Plane XY (Z = 0.00)")
            targetOptions.add("Side Datum Plane YZ (X = 0.00)")
            for (ts in targetSubList) targetOptions.add("Flush Mate → ${ts.name}")

            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).roundToInt(), (8 * d).roundToInt(), (14 * d).roundToInt(), (6 * d).roundToInt())
            }
            col.addView(TextView(activity).apply {
                typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "Lock '${src.name}' contact surface with 3D Concentric Alignment Rings:"
            })
            val targetSpin = Spinner(activity).apply {
                this.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, targetOptions)
            }
            col.addView(targetSpin)
            val concentricCb = CheckBox(activity).apply {
                typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "Snap Concentric Centers (Coaxial Boss / Fastener Alignment)"
                isChecked = true
            }
            col.addView(concentricCb)
            val clearEd = EditText(activity).apply {
                typeface = tf; textSize = 11f; hint = "Clearance Offset (mm)"; setText("0.0")
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                setTextColor(SenviaUiChrome.TEXT_ICE)
            }
            col.addView(clearEd)

            AlertDialog.Builder(activity)
                .setTitle("🎯 Surface Lock & Concentric Mate")
                .setView(col)
                .setPositiveButton("Lock Flush") { _, _ ->
                    val idx = targetSpin.selectedItemPosition
                    val clearMm = clearEd.text?.toString()?.toFloatOrNull() ?: 0f
                    val clearNorm = clearMm / 100f
                    val verts = cadCanvas.mesh.verticesXYZ
                    var scx = 0f; var scy = 0f; var scz = 0f
                    var sMinX = Float.POSITIVE_INFINITY; var sMinY = Float.POSITIVE_INFINITY; var sMinZ = Float.POSITIVE_INFINITY
                    for (vi in src.vertexIndices) {
                        val vx = verts[vi * 3]; val vy = verts[vi * 3 + 1]; val vz = verts[vi * 3 + 2]
                        scx += vx; scy += vy; scz += vz
                        if (vx < sMinX) sMinX = vx; if (vy < sMinY) sMinY = vy; if (vz < sMinZ) sMinZ = vz
                    }
                    val invS = 1f / src.vertexIndices.size.coerceAtLeast(1)
                    scx *= invS; scy *= invS; scz *= invS

                    pushUndoSnapshot()
                    var dx = 0f; var dy = 0f; var dz = 0f
                    val lockSpec: CadSurfaceLockSpec = when (idx) {
                        0 -> {
                            dy = (-0.80f + clearNorm) - sMinY
                            CadSurfaceLockSpec("Ground XZ", 0f, 1f, 0f, scx, -0.80f + clearNorm, scz, clearMm, concentricCb.isChecked)
                        }
                        1 -> {
                            dz = clearNorm - sMinZ
                            CadSurfaceLockSpec("Front XY", 0f, 0f, 1f, scx, scy, clearNorm, clearMm, concentricCb.isChecked)
                        }
                        2 -> {
                            dx = clearNorm - sMinX
                            CadSurfaceLockSpec("Side YZ", 1f, 0f, 0f, clearNorm, scy, scz, clearMm, concentricCb.isChecked)
                        }
                        else -> {
                            val tgt = targetSubList[(idx - 3).coerceIn(0, targetSubList.lastIndex)]
                            var tcx = 0f; var tcy = 0f; var tcz = 0f; var tMaxY = Float.NEGATIVE_INFINITY
                            for (vi in tgt.vertexIndices) {
                                val vx = verts[vi * 3]; val vy = verts[vi * 3 + 1]; val vz = verts[vi * 3 + 2]
                                tcx += vx; tcy += vy; tcz += vz
                                if (vy > tMaxY) tMaxY = vy
                            }
                            val invT = 1f / tgt.vertexIndices.size.coerceAtLeast(1)
                            tcx *= invT; tcy *= invT; tcz *= invT
                            dy = (tMaxY + clearNorm) - sMinY
                            if (concentricCb.isChecked) { dx = tcx - scx; dz = tcz - scz }
                            CadSurfaceLockSpec(tgt.name, 0f, 1f, 0f, tcx, tMaxY + clearNorm, tcz, clearMm, concentricCb.isChecked)
                        }
                    }
                    cadCanvas.mesh = SenviaWavefrontObjIo.translateVertices(cadCanvas.mesh, src.vertexIndices, dx, dy, dz)
                    cadCanvas.refreshSubcomponentsAndMaterials(preservePrevious = true)
                    val refreshed = cadCanvas.subcomponents.firstOrNull { it.id == src.id } ?: cadCanvas.subcomponents.firstOrNull()
                    if (refreshed != null) {
                        refreshed.surfaceLock = lockSpec
                        cadCanvas.selectSubcomponent(refreshed)
                    }
                    rebuildModeRow(); cadCanvas.invalidate()
                    Toast.makeText(activity, "🎯 Locked ${src.name} flush to ${lockSpec.targetLabel} (concentric rings ON)", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Unlock") { _, _ ->
                    src.surfaceLock = null
                    cadCanvas.selectSubcomponent(src)
                    Toast.makeText(activity, "Unlocked ${src.name}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        fun showMachineScrewThreadDialog() {
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).roundToInt(), (8 * d).roundToInt(), (14 * d).roundToInt(), (6 * d).roundToInt())
            }
            val stdSpin = Spinner(activity).apply {
                this.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, arrayOf("ISO Metric (ISO 261/262/68-1)", "ANSI/ASME B1.1 Imperial (UNC/UNF)"))
            }
            val sizeSpin = Spinner(activity)
            val styleSpin = Spinner(activity).apply {
                this.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, FastenerHeadStyle.values().map { it.label })
            }
            val lenEd = EditText(activity).apply {
                typeface = tf; textSize = 11f; hint = "Length (mm)"; setText("24")
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setTextColor(SenviaUiChrome.TEXT_ICE)
            }
            val specReadout = TextView(activity).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setPadding(0, (6 * d).roundToInt(), 0, (4 * d).roundToInt())
            }
            fun currentList(): List<FastenerThreadSpec> =
                if (stdSpin.selectedItemPosition == 0) SenviaFastenerThreadGenerator.METRIC_ISO_SPECS else SenviaFastenerThreadGenerator.IMPERIAL_ANSI_SPECS
            fun updateReadout() {
                val sp = currentList()[sizeSpin.selectedItemPosition.coerceIn(0, currentList().lastIndex)]
                specReadout.text = String.format(
                    Locale.US,
                    "%s (%s)\nMajor Ø=%.3fmm | Pitch Ø=%.3fmm | Minor Ø=%.3fmm\nPitch/TPI=%s | Tap Drill=%s | Close Clear=%.1fmm\nA_t=%.2fmm² | Hex AF=%.2fmm | Proof Torque=%.2f N·m",
                    sp.designation, sp.standard, sp.majorDiaMm, sp.pitchDiaMm, sp.minorDiaMm,
                    sp.tpiLabel, sp.tapDrillLabel, sp.clearanceCloseMm, sp.tensileStressAreaMm2, sp.hexHeadAcrossFlatsMm, sp.proofTorqueNm,
                )
            }
            fun refreshSizes() {
                val list = currentList()
                sizeSpin.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, list.map { "${it.designation}  (Ø${String.format(Locale.US, "%.2f", it.majorDiaMm)}mm)" })
                sizeSpin.setSelection(6)
                updateReadout()
            }
            stdSpin.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) { refreshSizes() }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) = Unit
            }
            sizeSpin.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) { updateReadout() }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) = Unit
            }
            refreshSizes()
            val appendCb = CheckBox(activity).apply {
                typeface = tf; textSize = 10.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "Append as separate selectable subcomponent (bind steel 4140)"
                isChecked = true
            }
            col.addView(TextView(activity).apply { typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.PRIMARY_CYAN); text = "Thread Standard:" })
            col.addView(stdSpin)
            col.addView(TextView(activity).apply { typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.PRIMARY_CYAN); text = "Fastener Size:" })
            col.addView(sizeSpin)
            col.addView(TextView(activity).apply { typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.PRIMARY_CYAN); text = "Head / Nut Style:" })
            col.addView(styleSpin)
            col.addView(lenEd)
            col.addView(specReadout)
            col.addView(appendCb)
            AlertDialog.Builder(activity)
                .setTitle("🔩 Machine Screw & Helical Thread Generator")
                .setView(ScrollView(activity).apply { addView(col) })
                .setPositiveButton("Generate 3D Thread") { _, _ ->
                    val sp = currentList()[sizeSpin.selectedItemPosition.coerceIn(0, currentList().lastIndex)]
                    val st = FastenerHeadStyle.values()[styleSpin.selectedItemPosition]
                    val lenMm = lenEd.text?.toString()?.toFloatOrNull()?.coerceIn(4f, 160f) ?: (sp.majorDiaMm * 3f)
                    val built = SenviaFastenerThreadGenerator.buildThreadedFastenerMesh(sp, st, lenMm)
                    pushUndoSnapshot()
                    activePreset = null
                    if (appendCb.isChecked) {
                        val off = offsetCoords[offsetPresetIdx]
                        val (merged, addedV) = SenviaWavefrontObjIo.mergeMeshes(cadCanvas.mesh, built, off[0] + 0.35f, off[1], off[2], 0.50f)
                        cadCanvas.mesh = merged
                        cadCanvas.subcomponents.firstOrNull { it.vertexIndices.any { v -> v in addedV } }?.let {
                            it.name = sp.designation
                            it.materialId = "mat:4140"
                            cadCanvas.refreshSubcomponentsAndMaterials(preservePrevious = true)
                            cadCanvas.selectSubcomponent(it)
                        }
                    } else {
                        cadCanvas.mesh = built
                        cadCanvas.subcomponents.firstOrNull()?.let {
                            it.name = sp.designation
                            it.materialId = "mat:4140"
                            cadCanvas.refreshSubcomponentsAndMaterials(preservePrevious = true)
                            cadCanvas.selectSubcomponent(it)
                        }
                    }
                    rebuildModeRow(); rebuildPresetRow(); cadCanvas.invalidate()
                    Toast.makeText(activity, "🔩 Generated 3D helical ${sp.designation} ${st.label}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // Row 2 & 3: 6 Organized Category CAD Toolboxes (100% of existing tools preserved, >= 1/4 screen-width buttons!)
        val fsCad = SenviaPreferences.fontScale(activity)
        val tfCad = SenviaPreferences.activeTypeface(activity)
        val qMinWCad = (activity.resources.displayMetrics.widthPixels.coerceAtLeast(320) * 0.25f).roundToInt()
        val axisNames = arrayOf("X", "Y", "Z")

        var mfgMoldScaleMm = 200.0f
        var mfgPolymerIdx = 0
        var mfgStockShapeIdx = 0 // 0=Billet Block, 1=Round Bar
        var mfgStockMarginMm = 8.0f
        var mfgCncToolIdx = 0
        var mfgPrintLayerMm = 0.20f
        var mfgPrintInfillPct = 25
        var mfgPrintProcIdx = 0 // 0=FFF Filament, 1=SLA Resin, 2=SLS Nylon

        fun showAdvancedManufacturingWorkbenchDialog(initialTab: Int = 0) {
            if (cadCanvas.subcomponents.isEmpty()) cadCanvas.refreshSubcomponentsAndMaterials(false)
            val dlgRoot = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(SenviaUiChrome.BG_ABYSS)
                val p = (10 * d).roundToInt()
                setPadding(p, p, p, p)
            }
            val tabRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, (8 * d).roundToInt())
            }
            val bodyScroll = ScrollView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (360 * d).roundToInt())
            }
            val bodyCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt())
            }
            bodyScroll.addView(bodyCol)
            dlgRoot.addView(tabRow)
            dlgRoot.addView(bodyScroll)

            var curTab = initialTab.coerceIn(0, 3)
            val tabNames = arrayOf("💉 Mold", "🪚 CNC", "🧱 3D Print", "🔩 Assembly")

            fun mkInfoLine(txt: String, colArgb: Int = SenviaUiChrome.TEXT_ICE, sp: Float = 11.2f): TextView = TextView(activity).apply {
                typeface = tfCad
                textSize = sp * fsCad
                setTextColor(colArgb)
                text = txt
                setPadding(0, (2 * d).roundToInt(), 0, (3 * d).roundToInt())
            }

            fun mkActionBtn(lbl: String, stroke: Int, onClick: () -> Unit): Button = Button(activity).apply {
                text = lbl
                typeface = tfCad
                textSize = 11.2f * fsCad
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setTextColor(0xFFF8FAFC.toInt())
                background = SenviaUiChrome.roundedPanel(0xFF0A242E.toInt(), stroke, 9f * d, 2)
                setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (5 * d).roundToInt()
                }
                setOnClickListener { onClick() }
            }

            fun mkChipRow(labels: List<String>, activeIdx: Int, accent: Int, onPick: (Int) -> Unit): LinearLayout {
                val r = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, (3 * d).roundToInt(), 0, (5 * d).roundToInt())
                }
                for ((i, lb) in labels.withIndex()) {
                    val sel = i == activeIdx
                    r.addView(Button(activity).apply {
                        text = lb
                        typeface = tfCad
                        textSize = 10.0f * fsCad
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                        maxLines = 1
                        setPadding((6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt())
                        setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                        background = SenviaUiChrome.roundedPanel(if (sel) 0xFF194852.toInt() else 0xFF081B22.toInt(), if (sel) SenviaUiChrome.ACCENT_GOLD else accent, 8f * d, if (sel) 2 else 1)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                        }
                        setOnClickListener { onPick(i) }
                    })
                }
                return r
            }

            lateinit var renderTab: () -> Unit
            renderTab = {
                tabRow.removeAllViews()
                for (ti in tabNames.indices) {
                    val sel = ti == curTab
                    tabRow.addView(Button(activity).apply {
                        text = tabNames[ti]
                        typeface = tfCad
                        textSize = 10.5f * fsCad
                        isAllCaps = false
                        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                        maxLines = 1
                        setPadding((4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt())
                        setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
                        background = SenviaUiChrome.roundedPanel(if (sel) 0xFF194852.toInt() else 0xFF081B22.toInt(), if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN, 8f * d, if (sel) 2 else 1)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                        }
                        setOnClickListener { curTab = ti; renderTab() }
                    })
                }

                bodyCol.removeAllViews()
                val m = cadCanvas.mesh
                val subs = cadCanvas.subcomponents
                val polyList = SenviaWavefrontObjIo.MOLD_POLYMER_PRESETS
                val poly = polyList[mfgPolymerIdx.coerceIn(0, polyList.lastIndex)]
                val mf = SenviaWavefrontObjIo.computeInjectionMoldFillAnalysis(m, subs, mfgMoldScaleMm, poly)
                cadCanvas.activeMoldFillAnalysis = mf

                when (curTab) {
                    0 -> {
                        bodyCol.addView(mkInfoLine("INJECTION MOLD CAVITY & FILL VOLUME", SenviaUiChrome.ACCENT_GOLD, 12.2f))
                        bodyCol.addView(mkInfoLine("Model: ${m.title} (${mf.pieceCount} piece${if (mf.pieceCount == 1) "" else "s"}${if (mf.isMultiPieceMold) " • 3-Piece Tire Mold" else ""})", SenviaUiChrome.PRIMARY_CYAN))
                        bodyCol.addView(mkInfoLine("Mold Outer Diameter Scale (mm):", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        val scaleOpts = listOf(100f, 200f, 300f, 500f)
                        bodyCol.addView(mkChipRow(scaleOpts.map { "${it.roundToInt()}mm" }, scaleOpts.indexOfFirst { abs(it - mfgMoldScaleMm) < 1f }.coerceAtLeast(1), 0xFF38BDF8.toInt()) { idx ->
                            mfgMoldScaleMm = scaleOpts[idx]; renderTab(); cadCanvas.invalidate()
                        })
                        bodyCol.addView(mkInfoLine("Molded Polymer / Elastomer:", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        val shortPolys = listOf("SBR", "EPDM", "TPU", "LSR", "ABS", "PA66")
                        bodyCol.addView(mkChipRow(shortPolys, mfgPolymerIdx, 0xFF34D399.toInt()) { idx ->
                            mfgPolymerIdx = idx; renderTab(); cadCanvas.invalidate()
                        })
                        val draftPct = if (mf.totalTriangleCount > 0) (mf.draftRiskTriangleCount * 100f / mf.totalTriangleCount) else 0f
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Steel Tooling Vol: %.1f cm³", mf.toolingVolumeCm3)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Clamped Platen Envelope: %.1f cm³", mf.envelopeVolumeCm3)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• NET CAVITY FILL VOL: %.1f cm³ (mL)", mf.netCavityFillCm3), 0xFF34D399.toInt(), 11.8f))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Sprue & 4-Runner Gates: %.1f cm³", mf.sprueAndRunnerCm3)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• TOTAL SHOT VOL: %.1f cm³  •  Mass: %.1f g", mf.totalShotVolumeCm3, mf.shotWeightGrams), SenviaUiChrome.ACCENT_GOLD, 11.6f))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Linear Shrinkage (${poly.label}): %.1f%%", mf.shrinkagePct)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Projected Area: %.1f cm²  •  Clamp Force: %.1f metric tons", mf.projectedPartingAreaCm2, mf.requiredClampForceTons)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• ±Y Draft Check (<2°): %d / %d tris (%.1f%% vertical walls)", mf.draftRiskTriangleCount, mf.totalTriangleCount, draftPct), if (draftPct > 28f) 0xFFF59E0B.toInt() else 0xFF86EFAC.toInt()))
                        bodyCol.addView(mkInfoLine("Mold Open / Clamp Explode (${(cadCanvas.assemblyExplodeFactor01 * 100f).roundToInt()}%):", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        bodyCol.addView(SeekBar(activity).apply {
                            max = 100
                            progress = (cadCanvas.assemblyExplodeFactor01 * 100f).roundToInt().coerceIn(0, 100)
                            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                                    cadCanvas.assemblyExplodeFactor01 = p / 100f
                                    cadCanvas.invalidate()
                                }
                                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                            })
                        })
                        bodyCol.addView(mkActionBtn(if (cadCanvas.showMoldedRubberCavityPreview) "💉 Molded Rubber Cavity Preview: ON" else "💉 Show Molded Rubber Cavity Preview", 0xFF10B981.toInt()) {
                            cadCanvas.showMoldedRubberCavityPreview = !cadCanvas.showMoldedRubberCavityPreview
                            cadCanvas.invalidate()
                            renderTab()
                        })
                    }
                    1 -> {
                        val ms = SenviaWavefrontObjIo.measureMesh(m, emptySet(), mfgMoldScaleMm * 0.5f)
                        bodyCol.addView(mkInfoLine("SUBTRACTIVE CNC MILLING PLANNER", SenviaUiChrome.ACCENT_GOLD, 12.2f))
                        bodyCol.addView(mkInfoLine("Raw Stock Geometry:", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        bodyCol.addView(mkChipRow(listOf("Billet Block", "Round Bar"), mfgStockShapeIdx, 0xFF38BDF8.toInt()) { idx -> mfgStockShapeIdx = idx; renderTab() })
                        val marginOpts = listOf(4f, 8f, 15f)
                        bodyCol.addView(mkInfoLine("Stock Allowance Margin:", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        bodyCol.addView(mkChipRow(marginOpts.map { "+${it.roundToInt()}mm" }, marginOpts.indexOfFirst { abs(it - mfgStockMarginMm) < 0.5f }.coerceAtLeast(1), 0xFFF59E0B.toInt()) { idx -> mfgStockMarginMm = marginOpts[idx]; renderTab() })
                        val tools = listOf("6mm Flat", "3mm Ball", "1.5mm Fin", "90° V-Bit")
                        val mrrCm3Min = floatArrayOf(18.5f, 8.2f, 3.1f, 5.4f)[mfgCncToolIdx]
                        bodyCol.addView(mkInfoLine("Cutting Tool Library:", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        bodyCol.addView(mkChipRow(tools, mfgCncToolIdx, 0xFF22C55E.toInt()) { idx -> mfgCncToolIdx = idx; renderTab() })

                        val sx = ms.widthMm + 2f * mfgStockMarginMm
                        val sy = ms.heightMm + 2f * mfgStockMarginMm
                        val sz = ms.depthMm + 2f * mfgStockMarginMm
                        val stockCm3 = if (mfgStockShapeIdx == 0) {
                            (sx * sy * sz) / 1000f
                        } else {
                            val r = max(sx, sz) * 0.5f
                            (PI.toFloat() * r * r * sy) / 1000f
                        }
                        val partCm3 = mf.toolingVolumeCm3.coerceAtMost(stockCm3 * 0.96f)
                        val chipCm3 = (stockCm3 - partCm3).coerceAtLeast(0f)
                        val baseMat = GroveEngineeringAndMaterialsTables.findMaterialSpec(subs.firstOrNull()?.materialId ?: "mat:4140")
                        val chipMassG = chipCm3 * (baseMat.densityKgM3 / 1000f)
                        val estMin = (chipCm3 / mrrCm3Min).coerceAtLeast(0.5f) * 1.45f
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Stock Envelope: %.0f × %.0f × %.0f mm (%.1f cm³)", sx, sy, sz, stockCm3)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Finished Part Vol: %.1f cm³  •  Chips Removed: %.1f cm³", partCm3, chipCm3), 0xFF38BDF8.toInt()))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Chip Mass (${baseMat.name.take(16)}): %.1f g", chipMassG)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Tool: %s  •  Est. Cycle: %.1f min", tools[mfgCncToolIdx], estMin), SenviaUiChrome.ACCENT_GOLD))
                        bodyCol.addView(mkActionBtn("⚙ Launch CNC G-Code / M-Code Toolpath ->", 0xFF22C55E.toInt()) {
                            SenviaObjCamGcodeEngine.showCamGcodePostProcessorDialog(activity, cadCanvas.mesh) { cam ->
                                cadCanvas.activeCamArtifact = cam
                                cadCanvas.renderMode = CadRenderMode.CAM_GCODE_TOOLPATH
                                rebuildModeRow(); cadCanvas.invalidate()
                            }
                        })
                    }
                    2 -> {
                        bodyCol.addView(mkInfoLine("ADDITIVE 3D PRINTING / SLICER ESTIMATOR", SenviaUiChrome.ACCENT_GOLD, 12.2f))
                        val procs = listOf("FFF Filament", "SLA Resin", "SLS Nylon")
                        bodyCol.addView(mkChipRow(procs, mfgPrintProcIdx, 0xFFA78BFA.toInt()) { idx -> mfgPrintProcIdx = idx; renderTab() })
                        val layerOpts = listOf(0.12f, 0.20f, 0.28f)
                        bodyCol.addView(mkInfoLine("Layer Height:", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        bodyCol.addView(mkChipRow(layerOpts.map { "${it}mm" }, layerOpts.indexOfFirst { abs(it - mfgPrintLayerMm) < 0.01f }.coerceAtLeast(1), 0xFF38BDF8.toInt()) { idx -> mfgPrintLayerMm = layerOpts[idx]; renderTab() })
                        val infOpts = listOf(15, 25, 50, 100)
                        bodyCol.addView(mkInfoLine("Internal Infill Density:", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        bodyCol.addView(mkChipRow(infOpts.map { "$it%" }, infOpts.indexOf(mfgPrintInfillPct).coerceAtLeast(1), 0xFF34D399.toInt()) { idx -> mfgPrintInfillPct = infOpts[idx]; renderTab() })

                        var overhangTris = 0
                        val fn = m.faceNormalsXYZ
                        for (f in 0 until m.triangleCount) {
                            if (fn[f * 3 + 1] < -0.7071f) overhangTris++ // >45 deg downward overhang
                        }
                        val partCm3 = mf.toolingVolumeCm3
                        val effVolCm3 = partCm3 * (0.28f + 0.72f * (mfgPrintInfillPct / 100f))
                        val supportCm3 = partCm3 * (overhangTris.toFloat() / m.triangleCount.coerceAtLeast(1)) * 0.22f
                        val totCm3 = effVolCm3 + supportCm3
                        val matMassG = totCm3 * floatArrayOf(1.24f, 1.12f, 1.02f)[mfgPrintProcIdx]
                        val filMeters = totCm3 / (PI.toFloat() * 0.0875f * 0.0875f * 100f) // 1.75mm filament in m
                        val rateCm3Hr = floatArrayOf(11.5f, 18.0f, 24.0f)[mfgPrintProcIdx] * (mfgPrintLayerMm / 0.20f)
                        val estHrs = (totCm3 / rateCm3Hr.coerceAtLeast(1f)).coerceAtLeast(0.15f)
                        val ms = SenviaWavefrontObjIo.measureMesh(m, emptySet(), mfgMoldScaleMm * 0.5f)
                        val layers = (ms.heightMm / mfgPrintLayerMm).roundToInt().coerceAtLeast(1)
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Layers: %d  •  Part + Infill: %.1f cm³  •  Supports: %.1f cm³", layers, effVolCm3, supportCm3)))
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• >45° Overhang Faces: %d / %d (support check)", overhangTris, m.triangleCount), if (overhangTris > m.triangleCount / 8) 0xFFF59E0B.toInt() else 0xFF86EFAC.toInt()))
                        if (mfgPrintProcIdx == 0) {
                            bodyCol.addView(mkInfoLine(String.format(Locale.US, "• 1.75mm Filament: %.2f m  •  Mass: %.1f g", filMeters, matMassG), 0xFF38BDF8.toInt()))
                        } else {
                            bodyCol.addView(mkInfoLine(String.format(Locale.US, "• ${procs[mfgPrintProcIdx]} Volume: %.1f mL  •  Mass: %.1f g", totCm3, matMassG), 0xFF38BDF8.toInt()))
                        }
                        bodyCol.addView(mkInfoLine(String.format(Locale.US, "• Estimated Print Time: %.1f hr", estHrs), SenviaUiChrome.ACCENT_GOLD))
                        bodyCol.addView(mkActionBtn("🧱 Generate Additive Slice / G-Code ->", 0xFFA78BFA.toInt()) {
                            SenviaObjCamGcodeEngine.showCamGcodePostProcessorDialog(activity, cadCanvas.mesh) { cam ->
                                cadCanvas.activeCamArtifact = cam
                                cadCanvas.renderMode = CadRenderMode.CAM_GCODE_TOOLPATH
                                rebuildModeRow(); cadCanvas.invalidate()
                            }
                        })
                    }
                    else -> {
                        bodyCol.addView(mkInfoLine("MULTI-PART ASSEMBLY, BOM & CLEARANCE", SenviaUiChrome.ACCENT_GOLD, 12.2f))
                        bodyCol.addView(mkInfoLine("Explode View (${(cadCanvas.assemblyExplodeFactor01 * 100f).roundToInt()}%):", SenviaUiChrome.MUTED_SLATE, 10.2f))
                        bodyCol.addView(SeekBar(activity).apply {
                            max = 100
                            progress = (cadCanvas.assemblyExplodeFactor01 * 100f).roundToInt().coerceIn(0, 100)
                            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                                    cadCanvas.assemblyExplodeFactor01 = p / 100f
                                    cadCanvas.invalidate()
                                }
                                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                            })
                        })
                        bodyCol.addView(mkActionBtn("↺ Reset Home (Clamped 0%)", SenviaUiChrome.PRIMARY_CYAN) {
                            cadCanvas.assemblyExplodeFactor01 = 0f
                            cadCanvas.invalidate(); renderTab()
                        })
                        bodyCol.addView(mkInfoLine("Bill of Materials (BOM — ${subs.size} subcomponent${if (subs.size == 1) "" else "s"}):", SenviaUiChrome.PRIMARY_CYAN, 11.0f))
                        val normToCm = mfgMoldScaleMm / 10f
                        val norm3ToCm3 = normToCm * normToCm * normToCm
                        val vArr = m.verticesXYZ
                        val boxes = ArrayList<FloatArray>(subs.size)
                        for (s in subs) {
                            var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE
                            var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
                            var z0 = Float.MAX_VALUE; var z1 = -Float.MAX_VALUE
                            for (vi in s.vertexIndices) {
                                if (vi in 0 until m.vertexCount) {
                                    val x = vArr[vi * 3]; val y = vArr[vi * 3 + 1]; val z = vArr[vi * 3 + 2]
                                    if (x < x0) x0 = x; if (x > x1) x1 = x
                                    if (y < y0) y0 = y; if (y > y1) y1 = y
                                    if (z < z0) z0 = z; if (z > z1) z1 = z
                                }
                            }
                            boxes.add(floatArrayOf(x0, x1, y0, y1, z0, z1))
                            val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(s.materialId)
                            val volCm3 = SenviaWavefrontObjIo.computeSubcomponentVolumeUnits3(m, s.faceIndices) * norm3ToCm3
                            val massG = volCm3 * (mat.densityKgM3 / 1000f)
                            bodyCol.addView(mkInfoLine(String.format(Locale.US, "• %s [%s] — %.1f cm³ • %.0f g (%dV/%dF)", s.name, mat.name.take(14), volCm3, massG, s.vertexIndices.size, s.faceIndices.size), 0xFFE2E8F0.toInt(), 10.4f))
                        }
                        if (subs.size >= 2) {
                            bodyCol.addView(mkInfoLine("Pairwise AABB Clearance / Interference:", SenviaUiChrome.PRIMARY_CYAN, 11.0f))
                            for (i in 0 until subs.size) {
                                for (j in i + 1 until subs.size) {
                                    val a = boxes[i]; val b = boxes[j]
                                    val ox = min(a[1], b[1]) - max(a[0], b[0])
                                    val oy = min(a[3], b[3]) - max(a[2], b[2])
                                    val oz = min(a[5], b[5]) - max(a[4], b[4])
                                    val status = if (ox > 0.002f && oy > 0.002f && oz > 0.002f) {
                                        "OVERLAP (%.1fmm Y)".format(Locale.US, oy * mfgMoldScaleMm * 0.5f)
                                    } else {
                                        val gap = max(0f, max(-ox, max(-oy, -oz))) * mfgMoldScaleMm * 0.5f
                                        if (gap < 0.8f) "CONTACT" else "CLEAR (%.1fmm)".format(Locale.US, gap)
                                    }
                                    val col = if (status.startsWith("OVERLAP")) 0xFFF59E0B.toInt() else 0xFF86EFAC.toInt()
                                    bodyCol.addView(mkInfoLine("  ${subs[i].name.take(14)} ↔ ${subs[j].name.take(14)}: $status", col, 10.2f))
                                }
                            }
                        }
                        bodyCol.addView(mkActionBtn("🎯 Open Concentric Surface Lock / Mate…", 0xFF38BDF8.toInt()) { showSurfaceLockDialog() })
                        bodyCol.addView(mkActionBtn("🧪 Bind Subcomponent Material…", 0xFF34D399.toInt()) { showSubcomponentMaterialBindingDialog() })
                    }
                }
            }

            renderTab()
            AlertDialog.Builder(activity)
                .setTitle("🏭 Advanced Manufacturing Workbench")
                .setView(dlgRoot)
                .setPositiveButton("Done", null)
                .show()
        }

        val viewSelectCat = SenviaTwoLayerToolboxPopup.ToolboxCategory(
            title = "📐 View & Mode",
            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
            items = buildList {
                for (rm in CadRenderMode.values()) {
                    add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                        labelProvider = { "Render: ${rm.shortLabel}" },
                        activeProvider = { cadCanvas.renderMode == rm },
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                    ) { cadCanvas.renderMode = rm; rebuildModeRow(); cadCanvas.invalidate() })
                }
                for (tm in CadEditToolMode.values()) {
                    add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                        labelProvider = { "Tool: ${tm.shortLabel}" },
                        activeProvider = { cadCanvas.editToolMode == tm },
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    ) { cadCanvas.editToolMode = tm; cadCanvas.invalidate() })
                }
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "Crease: ${cadCanvas.surfaceCreaseDeg.roundToInt()}°" },
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                ) { cadCanvas.cycleSurfaceCreasePreset(); cadCanvas.invalidate() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "✂ Section Cut Z: ${if (cadCanvas.sectionCutEnabled) "ON" else "OFF"}" },
                    activeProvider = { cadCanvas.sectionCutEnabled },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                ) {
                    cadCanvas.sectionCutEnabled = !cadCanvas.sectionCutEnabled
                    sectionBarWrap.visibility = if (cadCanvas.sectionCutEnabled) View.VISIBLE else View.GONE
                    rebuildModeRow(); cadCanvas.invalidate()
                })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "◎ Snap Grid: ${if (cadCanvas.snapGridStep > 0.001f) "${(cadCanvas.snapGridStep * 100f).roundToInt()}mm" else "OFF"}" },
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                ) { cadCanvas.cycleSnapGridStep(); cadCanvas.invalidate() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "View: Front" },
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                ) { cadCanvas.setStandardCameraView(0.0f, 0.0f, 1.05f) })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "View: Top" },
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                ) { cadCanvas.setStandardCameraView(0.0f, 1.50f, 1.05f) })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "↺ Reset Isometric Camera" },
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                ) { cadCanvas.setStandardCameraView(0.62f, 0.42f, 1.0f) })
            },
        )

        val createPartsCat = SenviaTwoLayerToolboxPopup.ToolboxCategory(
            title = "➕ Create & Parts",
            accentArgb = 0xFF38BDF8.toInt(),
            items = buildList {
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "✏ Draw 2D → 3D (Lathe / Extrude / Tube)…" },
                    activeProvider = { true },
                    accentArgb = 0xFF34D399.toInt(),
                    closeOnSelect = true,
                ) {
                    SenviaCadSketchAndLatheStudio.showSketchTo3dStudioDialog(activity, tfCad) { built, append ->
                        pushUndoSnapshot(); activePreset = null
                        if (append) {
                            val off = offsetCoords[offsetPresetIdx]
                            val (merged, addedV) = SenviaWavefrontObjIo.mergeMeshes(cadCanvas.mesh, built, off[0], off[1], off[2], 0.62f)
                            cadCanvas.mesh = merged
                            cadCanvas.subcomponents.firstOrNull { it.vertexIndices.any { v -> v in addedV } }?.let { cadCanvas.selectSubcomponent(it) }
                        } else {
                            cadCanvas.mesh = built
                        }
                        rebuildModeRow(); rebuildPresetRow(); cadCanvas.invalidate()
                    }
                })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🔩 ISO Metric & ANSI Imperial Screws / Nuts…" },
                    activeProvider = { true },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    closeOnSelect = true,
                ) { showMachineScrewThreadDialog() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "Placement: ${if (appendDesignMode) "Append Subcomponent" else "Replace Scene"} (${offsetLabels[offsetPresetIdx]})" },
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                ) {
                    if (appendDesignMode) offsetPresetIdx = (offsetPresetIdx + 1) % offsetLabels.size
                    appendDesignMode = !appendDesignMode || offsetPresetIdx != 0
                })
                for (prim in CadStandardPrimitive.values()) {
                    add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                        labelProvider = { "+ Primitive: ${prim.label}" },
                        accentArgb = 0xFF38BDF8.toInt(),
                    ) {
                        pushUndoSnapshot(); activePreset = null
                        val built = SenviaWavefrontObjIo.buildStandardPrimitive(prim)
                        if (appendDesignMode) {
                            val off = offsetCoords[offsetPresetIdx]
                            val (merged, addedV) = SenviaWavefrontObjIo.mergeMeshes(cadCanvas.mesh, built, off[0], off[1], off[2], 0.58f)
                            cadCanvas.mesh = merged
                            cadCanvas.subcomponents.firstOrNull { it.vertexIndices.any { v -> v in addedV } }?.let { cadCanvas.selectSubcomponent(it) }
                        } else {
                            cadCanvas.mesh = built
                        }
                        rebuildModeRow(); rebuildPresetRow(); cadCanvas.invalidate()
                    })
                }
                for (el in ObjDesignElementKind.values()) {
                    add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                        labelProvider = { "+ Engineering Part: ${el.label}" },
                        accentArgb = SenviaUiChrome.BORDER_TEAL,
                    ) {
                        pushUndoSnapshot(); activePreset = null
                        val off = offsetCoords[offsetPresetIdx]
                        cadCanvas.mesh = if (appendDesignMode) {
                            SenviaObjDesignWorkshop.appendElementToMesh(cadCanvas.mesh, el, off[0], off[1], off[2], 0.44f)
                        } else {
                            SenviaObjDesignWorkshop.buildDesignElementMesh(el.label, el, 0f, 0f, 0f, 0.72f)
                        }
                        rebuildModeRow(); rebuildPresetRow(); cadCanvas.invalidate()
                    })
                }
            },
        )

        val materialsCat = SenviaTwoLayerToolboxPopup.ToolboxCategory(
            title = "🧪 Materials",
            accentArgb = 0xFF34D399.toInt(),
            items = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🎨 Paint Color & Texture (.MTL)…" },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    closeOnSelect = true,
                ) { showColorAndTexturePainterDialog() },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🧪 Bind Material to Subcomponent…" },
                    accentArgb = 0xFF34D399.toInt(),
                    closeOnSelect = true,
                ) { showSubcomponentMaterialBindingDialog() },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "◎ Select Next Subcomponent (${cadCanvas.subcomponents.size})" },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                ) {
                    if (cadCanvas.subcomponents.isEmpty()) cadCanvas.refreshSubcomponentsAndMaterials(false)
                    if (cadCanvas.subcomponents.isNotEmpty()) {
                        val cur = cadCanvas.subcomponents.indexOfFirst { it.id == cadCanvas.selectedSubcomponentId }
                        cadCanvas.selectSubcomponent(cadCanvas.subcomponents[(cur + 1) % cadCanvas.subcomponents.size])
                    }
                },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "✥ Sticky Subcomponent Drag: ${if (cadCanvas.stickySubcomponentDragEnabled) "ON" else "OFF"}" },
                    activeProvider = { cadCanvas.stickySubcomponentDragEnabled },
                    accentArgb = 0xFF34D399.toInt(),
                ) { cadCanvas.stickySubcomponentDragEnabled = !cadCanvas.stickySubcomponentDragEnabled; cadCanvas.invalidate() },
            ),
        )

        val assembleCat = SenviaTwoLayerToolboxPopup.ToolboxCategory(
            title = "🧩 Merge & Lock",
            accentArgb = SenviaUiChrome.ACCENT_GOLD,
            items = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🔩 Assembly BOM, Explode & Interference…" },
                    accentArgb = 0xFF34D399.toInt(),
                    closeOnSelect = true,
                ) { showAdvancedManufacturingWorkbenchDialog(3) },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🔗 Merge Subcomponents Dialog…" },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    closeOnSelect = true,
                ) { showMergeSubcomponentsDialog() },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🎯 Surface Lock & Concentric Mate Dialog…" },
                    accentArgb = 0xFF38BDF8.toInt(),
                    closeOnSelect = true,
                ) { showSurfaceLockDialog() },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🔓 Clear All Surface Locks" },
                    accentArgb = 0xFFEF4444.toInt(),
                ) {
                    for (s in cadCanvas.subcomponents) s.surfaceLock = null
                    cadCanvas.invalidate()
                },
            ),
        )

        val sculptCat = SenviaTwoLayerToolboxPopup.ToolboxCategory(
            title = "↔ Sculpt & Edit",
            accentArgb = 0xFFA78BFA.toInt(),
            items = buildList {
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "Move Selection XYZ…" },
                    accentArgb = 0xFF38BDF8.toInt(),
                    closeOnSelect = true,
                ) {
                    promptNumericTriplet("Translate Selection (mm)", "dX mm", "dY mm", "dZ mm", "10", "0", "0") { dxMm, dyMm, dzMm ->
                        pushUndoSnapshot()
                        val activeV = activeSelectionVertices()
                        val selSet = if (activeV.isNotEmpty()) activeV else (0 until cadCanvas.mesh.vertexCount).toSet()
                        cadCanvas.mesh = SenviaWavefrontObjIo.translateVertices(cadCanvas.mesh, selSet, dxMm / 100f, dyMm / 100f, dzMm / 100f)
                        rebuildModeRow()
                    }
                })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "Rotate +90° (${axisNames[cadCanvas.cutAxisIndex]})" },
                    accentArgb = 0xFFF59E0B.toInt(),
                ) { pushUndoSnapshot(); cadCanvas.mesh = SenviaWavefrontObjIo.rotateSelectedVertices(cadCanvas.mesh, activeSelectionVertices(), cadCanvas.cutAxisIndex, 90f); rebuildModeRow() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "Cycle Axis (${axisNames[cadCanvas.cutAxisIndex]})" },
                    accentArgb = SenviaUiChrome.BORDER_TEAL,
                ) { cadCanvas.cutAxisIndex = (cadCanvas.cutAxisIndex + 1) % 3 })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "⇪ Extrude Selection" },
                    accentArgb = 0xFF22C55E.toInt(),
                ) {
                    pushUndoSnapshot(); activePreset = null
                    val (extM, newCap) = SenviaWavefrontObjIo.extrudeSelectedFaces(cadCanvas.mesh, cadCanvas.selectedFaces, cadCanvas.selectedVertices, 0.18f, 0.04f)
                    cadCanvas.mesh = extM; cadCanvas.selectedVertices.clear(); cadCanvas.selectedFaces.clear(); cadCanvas.selectedFaces.addAll(newCap)
                    rebuildModeRow()
                })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "▣ Bevel / Inset" },
                    accentArgb = 0xFF38BDF8.toInt(),
                ) {
                    pushUndoSnapshot(); activePreset = null
                    val (insM, newCap) = SenviaWavefrontObjIo.bevelSelectedFaces(cadCanvas.mesh, cadCanvas.selectedFaces, cadCanvas.selectedVertices, 0.28f, 0.06f)
                    cadCanvas.mesh = insM; cadCanvas.selectedVertices.clear(); cadCanvas.selectedFaces.clear(); cadCanvas.selectedFaces.addAll(newCap)
                    rebuildModeRow()
                })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "✦ Subdivide (4× faces)" },
                    accentArgb = 0xFFA78BFA.toInt(),
                ) { pushUndoSnapshot(); cadCanvas.mesh = SenviaWavefrontObjIo.subdivideAndSmoothMesh(cadCanvas.mesh, 0.0f); rebuildModeRow() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "〰 Laplacian Smooth" },
                    accentArgb = 0xFFA78BFA.toInt(),
                ) { pushUndoSnapshot(); cadCanvas.mesh = SenviaWavefrontObjIo.subdivideAndSmoothMesh(cadCanvas.mesh, 0.45f); rebuildModeRow() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "✂ Loop Cut (${axisNames[cadCanvas.cutAxisIndex]})" },
                    accentArgb = 0xFFF59E0B.toInt(),
                ) {
                    pushUndoSnapshot()
                    val cutCoord = if (cadCanvas.sectionCutEnabled) cadCanvas.sectionCutZ else 0.0f
                    val (cutM, seamV) = SenviaWavefrontObjIo.planeLoopCutMesh(cadCanvas.mesh, cadCanvas.cutAxisIndex, cutCoord)
                    cadCanvas.mesh = cutM; cadCanvas.selectedFaces.clear(); cadCanvas.selectedVertices.clear(); cadCanvas.selectedVertices.addAll(seamV)
                    rebuildModeRow()
                })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🪞 Mirror (${axisNames[cadCanvas.cutAxisIndex]})" },
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                ) { pushUndoSnapshot(); cadCanvas.mesh = SenviaWavefrontObjIo.mirrorMeshAcrossAxis(cadCanvas.mesh, cadCanvas.cutAxisIndex); rebuildModeRow() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "⇄ Flip Face Normals" },
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                ) { pushUndoSnapshot(); cadCanvas.mesh = SenviaWavefrontObjIo.flipFaceNormals(cadCanvas.mesh, cadCanvas.selectedFaces); rebuildModeRow() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "⤓ Ground Y=0" },
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                ) { pushUndoSnapshot(); cadCanvas.mesh = SenviaWavefrontObjIo.centerAndGroundToBuildPlate(cadCanvas.mesh); rebuildModeRow() })
                add(SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🗑 Delete Selected Faces / Vertices" },
                    accentArgb = 0xFFEF4444.toInt(),
                ) {
                    if (cadCanvas.selectedFaces.isNotEmpty() || cadCanvas.selectedVertices.isNotEmpty()) {
                        pushUndoSnapshot()
                        cadCanvas.mesh = SenviaWavefrontObjIo.deleteSelectedFacesOrVertices(cadCanvas.mesh, cadCanvas.selectedFaces, cadCanvas.selectedVertices)
                        cadCanvas.selectedFaces.clear(); cadCanvas.selectedVertices.clear()
                        rebuildModeRow()
                    }
                })
            },
        )

        val inspectCamCat = SenviaTwoLayerToolboxPopup.ToolboxCategory(
            title = "🏭 Inspect & Mfg",
            accentArgb = 0xFF22C55E.toInt(),
            items = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🏭 Manufacturing Workbench (Mold/CNC/Print/BOM)…" },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    closeOnSelect = true,
                ) { showAdvancedManufacturingWorkbenchDialog(0) },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "💉 Injection Mold Fill Volume & Rubber Preview…" },
                    accentArgb = 0xFF10B981.toInt(),
                    closeOnSelect = true,
                ) { showAdvancedManufacturingWorkbenchDialog(0) },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🪚 Subtractive CNC Milling Planner…" },
                    accentArgb = 0xFF22C55E.toInt(),
                    closeOnSelect = true,
                ) { showAdvancedManufacturingWorkbenchDialog(1) },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🧱 Additive 3D Print Estimator…" },
                    accentArgb = 0xFFA78BFA.toInt(),
                    closeOnSelect = true,
                ) { showAdvancedManufacturingWorkbenchDialog(2) },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🔩 Assemblies, Explode & Interference…" },
                    accentArgb = 0xFF38BDF8.toInt(),
                    closeOnSelect = true,
                ) { showAdvancedManufacturingWorkbenchDialog(3) },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "📏 Inspect Dimensions & Volume" },
                    accentArgb = 0xFF38BDF8.toInt(),
                    closeOnSelect = true,
                ) {
                    val ms = SenviaWavefrontObjIo.measureMesh(cadCanvas.mesh, activeSelectionVertices())
                    AlertDialog.Builder(activity)
                        .setTitle("CAD Engineering Metrology")
                        .setMessage(String.format(Locale.US, "%s\nBox: %.2f × %.2f × %.2f mm\nArea: %.1f mm² | Vol: %.2f cm³\nWatertight: %s | Open: %d", cadCanvas.mesh.title, ms.widthMm, ms.heightMm, ms.depthMm, ms.surfaceAreaMm2, ms.volumeCm3, if (ms.isWatertight) "YES" else "NO", ms.openBoundaryEdges))
                        .setPositiveButton("Close", null).show()
                },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "⚙ CNC G-Code / M-Code Toolpath" },
                    accentArgb = 0xFF22C55E.toInt(),
                    closeOnSelect = true,
                ) {
                    SenviaObjCamGcodeEngine.showCamGcodePostProcessorDialog(activity, cadCanvas.mesh) { cam ->
                        cadCanvas.activeCamArtifact = cam
                        cadCanvas.renderMode = CadRenderMode.CAM_GCODE_TOOLPATH
                        rebuildModeRow(); cadCanvas.invalidate()
                    }
                },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🧪 Rigid-Body Physics Test Bench…" },
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                    closeOnSelect = true,
                ) { showRigidBodyPhysicsTestBenchDialog() },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "⚛ Compile Physics & Hot-Swap to Sim…" },
                    accentArgb = 0xFF34D399.toInt(),
                    closeOnSelect = true,
                ) {
                    SenviaGroveObjStudioBridge.showPhysicsCompilerAndHotSwapDialog(activity, { cadCanvas.mesh }) { compiled ->
                        cadCanvas.activePhysicsAsset = compiled
                        cadCanvas.showPhysicsOverlay = true
                        rebuildModeRow(); cadCanvas.invalidate()
                    }
                },
            ),
        )

        val fileBridgeCat = SenviaTwoLayerToolboxPopup.ToolboxCategory(
            title = "📂 File & Bridge",
            accentArgb = 0xFF34D399.toInt(),
            items = listOf(
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "📂 Browse / Import .OBJ" },
                    accentArgb = 0xFF34D399.toInt(),
                    closeOnSelect = true,
                ) {
                    val cadDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "CAD").apply { this.mkdirs() }
                    Ark64UniversalFilePickerDialog.showDirectoryBrowser(activity, false, "Import Wavefront .OBJ", cadDir, onPicked = { picked ->
                        if (picked.name.endsWith(".obj", ignoreCase = true)) {
                            runCatching {
                                val parsed = SenviaWavefrontObjIo.parseObjText(picked.nameWithoutExtension, picked.readText(StandardCharsets.UTF_8))
                                pushUndoSnapshot(); activePreset = null
                                val off = offsetCoords[offsetPresetIdx]
                                val (merged, impV) = SenviaWavefrontObjIo.mergeMeshes(cadCanvas.mesh, parsed, off[0] + 0.45f, off[1], off[2], 0.56f)
                                cadCanvas.mesh = merged
                                cadCanvas.subcomponents.firstOrNull { it.vertexIndices.any { v -> v in impV } }?.let { cadCanvas.selectSubcomponent(it) }
                                rebuildModeRow(); rebuildPresetRow()
                            }
                        }
                    })
                },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "📷 Photo → 3D .OBJ Relief…" },
                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                    closeOnSelect = true,
                ) {
                    com.senvia.workspace.audio.SentiaPhotoToObjEngine.showPhotoToObjDialog(activity) { res ->
                        runCatching {
                            val parsed = SenviaWavefrontObjIo.parseObjText(
                                res.file.nameWithoutExtension,
                                res.file.readText(StandardCharsets.UTF_8),
                            )
                            pushUndoSnapshot(); activePreset = null
                            cadCanvas.mesh = parsed
                            rebuildModeRow(); rebuildPresetRow()
                            cadCanvas.invalidate()
                        }
                    }
                },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🦌 Grove Animals & Props Library…" },
                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                    closeOnSelect = true,
                ) {
                    SenviaGroveObjStudioBridge.showGroveAnimalAndInteractivePropDialog(activity, { cadCanvas.mesh }) { loaded ->
                        pushUndoSnapshot(); activePreset = null
                        cadCanvas.mesh = loaded
                        rebuildModeRow(); rebuildPresetRow()
                    }
                },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🔖 Mint ARK-64 Optical Sticker & Spawn…" },
                    accentArgb = 0xFF2DD4BF.toInt(),
                    closeOnSelect = true,
                ) {
                    runCatching {
                        val mesh = cadCanvas.mesh
                        val slug = mesh.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "cad_model" }.take(36)
                        val objText = SenviaWavefrontObjIo.exportToWavefrontObjStringWithSubcomponents(mesh, cadCanvas.subcomponents)
                        val rawBytes = objText.toByteArray(StandardCharsets.UTF_8)
                        val tiles = com.senvia.workspace.crypto.SenviaArk64UniversalFileCodec.encodeAnyFileToStickerTiles(
                            fileName = "$slug.obj",
                            rawFileBytes = rawBytes,
                            profile = com.senvia.workspace.crypto.Ark64ModulationProfile.OPTICAL_CAMERA_6BPP,
                        )
                        val outDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "Ark64/Stickers").apply { mkdirs() }
                        for (tile in tiles) {
                            File(outDir, "${slug}_tile${tile.tileIndex + 1}of${tile.totalTiles}.sticker.png").writeBytes(tile.stickerPngBytes)
                        }
                        val firstTile = tiles.first()
                        val col = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            setPadding((14 * d).roundToInt(), (10 * d).roundToInt(), (14 * d).roundToInt(), (6 * d).roundToInt())
                        }
                        col.addView(android.widget.ImageView(activity).apply {
                            setImageBitmap(firstTile.stickerBitmap)
                            adjustViewBounds = true
                            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                            val sz = (196 * d).roundToInt()
                            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { bottomMargin = (8 * d).roundToInt() }
                        })
                        col.addView(TextView(activity).apply {
                            typeface = tf
                            textSize = 10.2f
                            setTextColor(SenviaUiChrome.TEXT_ICE)
                            text = "Encoded ${slug}.obj (${rawBytes.size} B) into ${tiles.size} ARK-64 64-color sticker tile(s).\nSHA-256: ${firstTile.fileSha256Hex.take(24)}…\nSaved: Ark64/Stickers/"
                        })
                        AlertDialog.Builder(activity)
                            .setTitle("🔖 ARK-64 Sticker Minted — ${mesh.title}")
                            .setView(col)
                            .setPositiveButton("🌲 Spawn in Grove") { _, _ ->
                                val sim = com.senvia.workspace.grove.GroveSimulationHub.simulation
                                val selColor = cadCanvas.subcomponents.firstOrNull()?.customColorArgb?.takeIf { it != 0 } ?: 0xFF38BDF8.toInt()
                                SenviaGroveObjStudioBridge.placeInteractiveObjInGrove(
                                    context = activity,
                                    sim = sim,
                                    mesh = mesh,
                                    behavior = GroveInteractiveObjBehavior.INSCRIBED_LORE_OBELISK,
                                    scaleMeters = 1.25f,
                                    primaryArgb = selColor,
                                    customInscription = "${mesh.title} • ARK-64:${firstTile.fileSha256Hex.take(10)}",
                                )
                                Toast.makeText(activity, "Spawned ${mesh.title} in Sanctuary Grove!", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Done", null)
                            .show()
                    }.onFailure { err ->
                        Toast.makeText(activity, "ARK-64 mint failed: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                },
                SenviaTwoLayerToolboxPopup.ToolboxItem(
                    labelProvider = { "🔄 Sort & Rebuild Grove Animals/Props" },
                    accentArgb = 0xFF38BDF8.toInt(),
                ) {
                    SenviaGroveObjStudioBridge.ensureAllAnimalObjFilesSaved(activity, forceRebuild = true)
                    val props = SenviaGroveObjStudioBridge.ensureAllGrovePropsSaved(activity, forceRebuild = true)
                    rebuildPresetRow()
                    Toast.makeText(activity, "Rebuilt sorted KernelCAD animals & ${props.size} GroveProps!", Toast.LENGTH_SHORT).show()
                },
            ),
        )

        fun cadBoxBtn(lbl: String, accent: Int, onClick: (View) -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tfCad
            textSize = 12.6f * fsCad
            isAllCaps = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0
            minWidth = qMinWCad; minimumWidth = qMinWCad
            setPadding((6 * d).roundToInt(), (9 * d).roundToInt(), (6 * d).roundToInt(), (9 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A242E.toInt(), accent, 10f * d, 2)
            setTextColor(0xFFF8FAFC.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
            }
            setOnClickListener { v -> onClick(v) }
        }

        val cadRow1 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (3 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        cadRow1.addView(cadBoxBtn("✏ Draw 2D→3D", 0xFF34D399.toInt()) {
            SenviaCadSketchAndLatheStudio.showSketchTo3dStudioDialog(activity, tfCad) { built, append ->
                pushUndoSnapshot(); activePreset = null
                if (append) {
                    val off = offsetCoords[offsetPresetIdx]
                    val (merged, addedV) = SenviaWavefrontObjIo.mergeMeshes(cadCanvas.mesh, built, off[0], off[1], off[2], 0.62f)
                    cadCanvas.mesh = merged
                    cadCanvas.subcomponents.firstOrNull { it.vertexIndices.any { v -> v in addedV } }?.let { cadCanvas.selectSubcomponent(it) }
                } else {
                    cadCanvas.mesh = built
                }
                rebuildModeRow(); rebuildPresetRow(); cadCanvas.invalidate()
            }
        })
        cadRow1.addView(cadBoxBtn("➕ Create & Parts ▾", 0xFF38BDF8.toInt()) { anchor ->
            SenviaTwoLayerToolboxPopup.show(activity, anchor, "CAD // Create & Parts", listOf(createPartsCat, viewSelectCat)) {
                rebuildModeRow(); cadCanvas.invalidate()
            }
        })
        cadRow1.addView(cadBoxBtn("↔ Sculpt & Edit ▾", 0xFFA78BFA.toInt()) { anchor ->
            SenviaTwoLayerToolboxPopup.show(activity, anchor, "CAD // Sculpt & Edit", listOf(sculptCat, materialsCat)) {
                rebuildModeRow(); cadCanvas.invalidate()
            }
        })
        cadRow1.addView(cadBoxBtn("🧩 Assemble & Mate ▾", SenviaUiChrome.ACCENT_GOLD) { anchor ->
            SenviaTwoLayerToolboxPopup.show(activity, anchor, "CAD // Assemble & Mate", listOf(assembleCat, materialsCat)) {
                rebuildModeRow(); cadCanvas.invalidate()
            }
        })

        val cadRow2 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (4 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        cadRow2.addView(cadBoxBtn("📐 View & Mode ▾", SenviaUiChrome.PRIMARY_CYAN) { anchor ->
            SenviaTwoLayerToolboxPopup.show(activity, anchor, "CAD // View & Mode", listOf(viewSelectCat, sculptCat)) {
                rebuildModeRow(); cadCanvas.invalidate()
            }
        })
        cadRow2.addView(cadBoxBtn("🏭 Inspect & Mfg ▾", 0xFF22C55E.toInt()) { anchor ->
            SenviaTwoLayerToolboxPopup.show(activity, anchor, "CAD // Inspect & Manufacturing", listOf(inspectCamCat, assembleCat)) {
                rebuildModeRow(); cadCanvas.invalidate()
            }
        })
        cadRow2.addView(cadBoxBtn("📂 File & Bridge ▾", 0xFF34D399.toInt()) { anchor ->
            SenviaTwoLayerToolboxPopup.show(activity, anchor, "CAD // File & Bridge", listOf(fileBridgeCat, createPartsCat)) {
                rebuildModeRow(); cadCanvas.invalidate()
            }
        })

        rebuildCadToolbox = {
            syncCadOpenGlBackend()
            cadCanvas.invalidate()
        }
        cadCanvas.onSelectionChanged = { rebuildCadToolbox() }
        panel.addView(cadRow1)
        panel.addView(cadRow2)
        panel.addView(
            SenviaCadMastersAndViewpoints.buildViewpointExplorerStrip(
                activity = activity,
                tf = tf,
                cadCanvas = cadCanvas,
                onOpenMasters = {
                    SenviaCadMastersAndViewpoints.showMastersOfCadDialog(activity, tf) { stage, mesh ->
                        pushUndoSnapshot()
                        activePreset = null
                        SenviaCadCab01PipelineBridge.lastDrawingOrigin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.MASTERS_BLUEPRINT_STAGE
                        cadCanvas.mesh = mesh
                        cadCanvas.renderMode = stage.recommendedMode
                        cadCanvas.setStandardCameraView(stage.recommendedYaw, stage.recommendedPitch, 1.0f)
                        rebuildModeRow(); rebuildPresetRow(); cadCanvas.invalidate()
                    }
                },
                onOpenPaintStudio = {
                    SenviaRasterVectorTextureStudio.showPaintAndTextureStudioDialog(activity, tf) { maybeMesh, texBmp, _ ->
                        cadCanvas.customAlbedoBitmap = texBmp
                        if (maybeMesh != null) {
                            pushUndoSnapshot()
                            activePreset = null
                            SenviaCadCab01PipelineBridge.lastDrawingOrigin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.RASTER_DIGITIZED_CONTOUR
                            cadCanvas.mesh = maybeMesh
                        }
                        cadCanvas.renderMode = CadRenderMode.LIT_PHONG_SOLID
                        rebuildModeRow(); rebuildPresetRow(); cadCanvas.invalidate()
                    }
                },
                onModeUpdated = { rebuildModeRow() },
                onOpenCabDesigner = {
                    SenviaCabGenerativeAssemblyDesigner.showDesignerWalkthroughDialog(activity, tf) { asm ->
                        pushUndoSnapshot()
                        activePreset = null
                        applyCabAssemblyToActiveStudio(asm)
                        rebuildModeRow(); rebuildPresetRow()
                    }
                },
                onOpenCircuitLab = {
                    SenviaCircuitDesignAndCalloutLab.showCircuitLabDialog(activity, tf) { pcbAsm ->
                        pushUndoSnapshot()
                        activePreset = null
                        applyCabAssemblyToActiveStudio(pcbAsm)
                        rebuildModeRow(); rebuildPresetRow()
                    }
                },
                onOpenAcademy = {
                    com.senvia.workspace.docs.SenviaMastersOfArtsSciencesAcademy.showAcademyDialog(activity, tf)
                },
            ),
        )


        sectionBarWrap.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Cut Plane Z:"
        })
        sectionBarWrap.addView(SeekBar(activity).apply {
            max = 200
            progress = 115
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    cadCanvas.sectionCutZ = (p - 100) / 100.0f
                    cadCanvas.invalidate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })
        panel.addView(sectionBarWrap)

        val cadStageFrame = android.widget.FrameLayout(activity).apply {
            layoutParams = cadCanvas.layoutParams
        }
        if (cadGlView != null) {
            cadStageFrame.addView(
                cadGlView,
                android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        cadCanvas.setBackgroundColor(Color.TRANSPARENT)
        cadCanvas.layoutParams = android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        cadStageFrame.addView(cadCanvas)
        syncCadOpenGlBackend()
        panel.addView(cadStageFrame)

        // Bottom Row: Parametric CAD Presets + Discover `.obj` files across CAD, GroveProps, Worlds, Downloads & Documents
        val presetScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (4 * d).roundToInt(), 0, 0)
        }
        val presetRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        rebuildPresetRow = {
            presetRow.removeAllViews()
            for (pr in CadBuiltinPreset.values()) {
                val sel = (activePreset == pr)
                presetRow.addView(pill(pr.label, SenviaUiChrome.BORDER_TEAL, selected = sel) {
                    pushUndoSnapshot()
                    activePreset = pr
                    cadCanvas.mesh = SenviaWavefrontObjIo.buildBuiltinMesh(pr)
                    rebuildModeRow()
                    rebuildPresetRow()
                })
            }
            val objFiles = cachedDiscoveredObjFiles
            for (f in objFiles) {
                presetRow.addView(pill("📂 ${f.name}", SenviaUiChrome.ACCENT_GOLD) {
                    runCatching {
                        pushUndoSnapshot()
                        activePreset = null
                        cadCanvas.mesh = SenviaWavefrontObjIo.parseObjText(f.name.removeSuffix(".obj"), f.readText(StandardCharsets.UTF_8))
                        rebuildModeRow()
                        rebuildPresetRow()
                    }.onFailure {
                        Toast.makeText(activity, "Could not load ${f.name}", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            if (!objDiscoveryRunning) {
                objDiscoveryRunning = true
                val appCtx = activity.applicationContext
                Thread({
                    val found = try {
                        SenviaGroveObjStudioBridge.ensureAllAnimalObjFilesSaved(appCtx)
                        val sharedRoot = AndroidWorkspaceStorage(appCtx).sharedRoot()
                        val candidateDirs = listOf(
                            File(sharedRoot, "CAD"),
                            File(sharedRoot, "CAD/Animals"),
                            File(sharedRoot, "CAD/GroveProps"),
                            File(sharedRoot, "Grove/Worlds"),
                            File("/storage/emulated/0/Download"),
                            File("/storage/emulated/0/Documents"),
                        )
                        candidateDirs
                            .flatMap { dir -> runCatching { dir.listFiles()?.filter { it.isFile && it.name.endsWith(".obj", ignoreCase = true) }.orEmpty() }.getOrDefault(emptyList()) }
                            .distinctBy { it.absolutePath }
                            .take(24)
                    } catch (_: Throwable) {
                        cachedDiscoveredObjFiles
                    } finally {
                        objDiscoveryRunning = false
                    }
                    if (found != cachedDiscoveredObjFiles) {
                        cachedDiscoveredObjFiles = found
                        activity.runOnUiThread {
                            if (SenviaSafeUi.isActivityAlive(activity)) {
                                rebuildPresetRow()
                            }
                        }
                    }
                }, "senvia-cad-obj-scan").apply { isDaemon = true; start() }
            }
        }
        rebuildPresetRow()
        activeRefreshChromeRef = {
            rebuildModeRow()
            rebuildPresetRow()
        }
        presetScroll.addView(presetRow)
        panel.addView(presetScroll)
        return panel
    }

    fun open(activity: Activity, initialObjFile: File? = null) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)
        com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(activity)
        com.senvia.workspace.obd.SenviaObdDashboardOverlay.closeOverlayIfOpen(activity)
        com.senvia.workspace.net.SenviaClusterMeshOverlay.closeIfOpen(activity)

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)

        var backCb: OnBackInvokedCallback? = null
        fun dismiss() {
            if (Build.VERSION.SDK_INT >= 33 && backCb != null) {
                runCatching { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCb!!) }
                backCb = null
            }
            closeIfOpen(activity)
        com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(activity)
        com.senvia.workspace.obd.SenviaObdDashboardOverlay.closeOverlayIfOpen(activity)
        com.senvia.workspace.net.SenviaClusterMeshOverlay.closeIfOpen(activity)
        }

        val host = object : LinearLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismiss()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            val pad = (12 * d).roundToInt()
            setPadding(pad, (44 * d).roundToInt(), pad, pad)
            this.setOnApplyWindowInsetsListener { v, insets ->
                val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetTop
                }
                val botInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                v.setPadding(pad, topInset + (8 * d).roundToInt(), pad, botInset + (8 * d).roundToInt())
                insets
            }
        }

        host.addView(
            buildEmbeddedPanel(activity, tf, initialObjFile = initialObjFile, onClose = { dismiss() }),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        content.addView(host, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        host.requestApplyInsets()
        host.requestFocus()
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { dismiss() }
            backCb = cb
            runCatching {
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            }
        }
    }
}
