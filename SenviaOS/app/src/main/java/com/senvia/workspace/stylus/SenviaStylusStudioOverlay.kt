package com.senvia.workspace.stylus

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Senvia Stylus Studio (SSD-001) — Modular Application-Level Overlay Workspace.
 *
 * Keeps the 11-Activity `AndroidManifest.xml` contract untouched, handles active stylus
 * pressure/tilt/orientation/eraser + palm rejection + touch/mouse fallback, two-finger
 * pinch-zoom/pan, lossless `.senvia-ink.json` + `.svg` round-trip, Grove curriculum/craft
 * sync, 2D→3D CAD export, and strictly opt-in local Alpheu-Vision inspection.
 */
object SenviaStylusStudioOverlay {
    private val openDialogs = WeakHashMap<Activity, WeakReference<Dialog>>()
    val activeSession = StylusDocumentSession(
        docId = "ssd001_field_notebook",
        title = "Senvia Field Notebook",
    )

    fun isOpen(activity: Activity): Boolean = openDialogs[activity]?.get()?.isShowing == true

    fun closeIfOpen(activity: Activity): Boolean {
        val dlg = openDialogs[activity]?.get() ?: return false
        openDialogs.remove(activity)
        return runCatching {
            if (dlg.isShowing) { dlg.dismiss(); true } else false
        }.getOrDefault(false)
    }

    fun open(activity: Activity, initialExerciseOrFile: String? = null) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        runCatching {
            com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.mountPack(
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.ModularSfsPackId.CAD_TEXTURES_STYLUS,
                com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine.persistDir(activity),
            )
        }
        closeIfOpen(activity)
        if (!initialExerciseOrFile.isNullOrBlank()) {
            val f = File(initialExerciseOrFile)
            if (f.isFile) {
                runCatching {
                    val snap = StylusDocumentCodec.decodePortableJson(f.readText(StandardCharsets.UTF_8))
                    activeSession.loadFromSnapshot(snap)
                }
            } else {
                DefaultStylusGroveAdapter.loadCurriculumExercise(activeSession, initialExerciseOrFile)
            }
        }
        val dlg = StylusStudioDialog(activity, activeSession)
        openDialogs[activity] = WeakReference(dlg)
        dlg.setOnDismissListener { openDialogs.remove(activity) }
        runCatching { dlg.show() }
    }

    private class StylusCanvasView(
        context: Context,
        private val session: StylusDocumentSession,
        private val inputEngine: StylusInputEngine,
        private val onStatus: (String) -> Unit,
    ) : View(context) {
        var activeTool: StylusToolKind = StylusToolKind.TECHNICAL_FINELINER
        var activeColorArgb: Int = session.substrate.defaultInkArgb
        var viewport = StylusViewportTransform(pxPerMm = context.resources.displayMetrics.density * 2.4f)
        private val currentPoints = mutableListOf<StylusCanvasPointMm>()
        private var geoStartMm: Pair<Float, Float>? = null
        private var geoCurMm: Pair<Float, Float>? = null
        private var lastTsMs: Long = 0L
        private var lastPinchDist: Float = 0f
        private var lastPanCenterX: Float = 0f
        private var lastPanCenterY: Float = 0f
        private var isPinching = false

        private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 14f * context.resources.displayMetrics.density
            isFakeBoldText = true
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        private val workPath = Path()

        fun renderSnapshotBitmap(): Bitmap {
            val w = width.coerceAtLeast(320)
            val h = height.coerceAtLeast(240)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            draw(c)
            return bmp
        }

        private fun classifySource(ev: MotionEvent, idx: Int): StylusInputSource = when (ev.getToolType(idx)) {
            MotionEvent.TOOL_TYPE_STYLUS -> StylusInputSource.ACTIVE_STYLUS
            MotionEvent.TOOL_TYPE_ERASER -> StylusInputSource.STYLUS_ERASER
            MotionEvent.TOOL_TYPE_MOUSE -> StylusInputSource.MOUSE_POINTER
            else -> StylusInputSource.TOUCH_FINGER
        }

        private fun sampleFromEvent(ev: MotionEvent, idx: Int, histIdx: Int?): StylusRawSample {
            val rx = if (histIdx != null) ev.getHistoricalX(idx, histIdx) else ev.getX(idx)
            val ry = if (histIdx != null) ev.getHistoricalY(idx, histIdx) else ev.getY(idx)
            val pr = if (histIdx != null) ev.getHistoricalPressure(idx, histIdx) else ev.getPressure(idx)
            val tilt = runCatching {
                if (histIdx != null) ev.getHistoricalAxisValue(MotionEvent.AXIS_TILT, idx, histIdx)
                else ev.getAxisValue(MotionEvent.AXIS_TILT, idx)
            }.getOrDefault(0f)
            val ori = runCatching {
                if (histIdx != null) ev.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, idx, histIdx)
                else ev.getAxisValue(MotionEvent.AXIS_ORIENTATION, idx)
            }.getOrDefault(0f)
            val maj = runCatching {
                if (histIdx != null) ev.getHistoricalTouchMajor(idx, histIdx) else ev.getTouchMajor(idx)
            }.getOrDefault(12f)
            val ts = if (histIdx != null) ev.getHistoricalEventTime(histIdx) else ev.eventTime
            return StylusRawSample(rx, ry, pr, tilt, ori, maj, ts, classifySource(ev, idx))
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (ev.pointerCount >= 2) {
                val x0 = ev.getX(0); val y0 = ev.getY(0)
                val x1 = ev.getX(1); val y1 = ev.getY(1)
                val dist = hypot(x1 - x0, y1 - y0).coerceAtLeast(10f)
                val cx = 0.5f * (x0 + x1); val cy = 0.5f * (y0 + y1)
                if (!isPinching) {
                    isPinching = true
                    currentPoints.clear()
                    geoStartMm = null
                    lastPinchDist = dist; lastPanCenterX = cx; lastPanCenterY = cy
                } else {
                    val ratio = (dist / lastPinchDist).coerceIn(0.85f, 1.18f)
                    val newZoom = (viewport.zoom * ratio).coerceIn(0.45f, 4.0f)
                    val eff = (viewport.pxPerMm * newZoom).coerceAtLeast(0.05f)
                    val panDxMm = (lastPanCenterX - cx) / eff
                    val panDyMm = (lastPanCenterY - cy) / eff
                    viewport = viewport.copy(zoom = newZoom, panXMm = viewport.panXMm + panDxMm, panYMm = viewport.panYMm + panDyMm)
                    lastPinchDist = dist; lastPanCenterX = cx; lastPanCenterY = cy
                    invalidate()
                }
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                    isPinching = false
                }
                return true
            }
            isPinching = false

            val idx = ev.actionIndex.coerceIn(0, (ev.pointerCount - 1).coerceAtLeast(0))
            val mainSample = sampleFromEvent(ev, idx, null)
            if (!inputEngine.shouldAcceptSample(mainSample)) {
                onStatus("Palm rejected (active stylus holdoff)")
                return true
            }
            val effectiveTool = if (mainSample.source == StylusInputSource.STYLUS_ERASER) StylusToolKind.VECTOR_ERASER else activeTool

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    currentPoints.clear()
                    lastTsMs = mainSample.timestampMs
                    val pt = inputEngine.convertSample(mainSample, viewport, effectiveTool, null, lastTsMs, session.gridMode)
                    when {
                        effectiveTool == StylusToolKind.VECTOR_ERASER -> {
                            val removed = session.eraseNearMm(pt.xMm, pt.yMm)
                            if (removed > 0) onStatus("Erased $removed item(s)")
                        }
                        effectiveTool == StylusToolKind.WOODBLOCK_TYPESET_STAMP -> {
                            promptStampText(pt.xMm, pt.yMm)
                        }
                        effectiveTool.isGeometryTool -> {
                            geoStartMm = pt.xMm to pt.yMm
                            geoCurMm = pt.xMm to pt.yMm
                        }
                        else -> currentPoints.add(pt)
                    }
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    for (h in 0 until ev.historySize) {
                        val hs = sampleFromEvent(ev, idx, h)
                        if (!inputEngine.shouldAcceptSample(hs)) continue
                        val ptH = inputEngine.convertSample(hs, viewport, effectiveTool, currentPoints.lastOrNull(), lastTsMs, session.gridMode)
                        lastTsMs = hs.timestampMs
                        if (effectiveTool == StylusToolKind.VECTOR_ERASER) {
                            session.eraseNearMm(ptH.xMm, ptH.yMm)
                        } else if (!effectiveTool.isGeometryTool) {
                            currentPoints.add(ptH)
                        }
                    }
                    val pt = inputEngine.convertSample(mainSample, viewport, effectiveTool, currentPoints.lastOrNull(), lastTsMs, session.gridMode)
                    lastTsMs = mainSample.timestampMs
                    when {
                        effectiveTool == StylusToolKind.VECTOR_ERASER -> session.eraseNearMm(pt.xMm, pt.yMm)
                        effectiveTool.isGeometryTool -> geoCurMm = pt.xMm to pt.yMm
                        else -> currentPoints.add(pt)
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (effectiveTool.isGeometryTool && effectiveTool != StylusToolKind.WOODBLOCK_TYPESET_STAMP) {
                        val st = geoStartMm; val en = geoCurMm
                        if (st != null && en != null && hypot(en.first - st.first, en.second - st.second) >= 1.2f) {
                            val kind = when (effectiveTool) {
                                StylusToolKind.GEOMETRY_CIRCLE_ARC -> "circle"
                                StylusToolKind.CAD_DIMENSION_CALLOUT -> "dimension"
                                else -> "line"
                            }
                            session.addGeometryEntity(kind, st.first, st.second, en.first, en.second, effectiveTool.baseWidthMm, activeColorArgb)
                            onStatus("Added $kind • ${session.totalEntityCount()} entities")
                        }
                        geoStartMm = null; geoCurMm = null
                    } else if (!effectiveTool.isGeometryTool && effectiveTool != StylusToolKind.VECTOR_ERASER && currentPoints.isNotEmpty()) {
                        session.addStroke(effectiveTool, activeColorArgb, currentPoints)
                        val srcLabel = if (mainSample.source == StylusInputSource.ACTIVE_STYLUS) "stylus" else mainSample.source.name.lowercase()
                        onStatus("${effectiveTool.label} ($srcLabel) • ${session.totalStrokeCount()} strokes")
                        currentPoints.clear()
                    }
                    invalidate()
                }
            }
            return true
        }

        private fun promptStampText(xMm: Float, yMm: Float) {
            val act = context as? Activity ?: return
            val edit = EditText(act).apply {
                setText("Senvia Field Note")
                setTextColor(SenviaUiChrome.TEXT_ICE)
                setBackgroundColor(0xFF0B222C.toInt())
            }
            AlertDialog.Builder(act)
                .setTitle("Woodblock / Typeset Stamp")
                .setView(edit)
                .setPositiveButton("Stamp") { _, _ ->
                    val txt = edit.text?.toString().orEmpty().trim().ifBlank { "Senvia" }
                    session.addGeometryEntity("stamp", xMm, yMm, xMm + txt.length * 3.2f, yMm, 0.55f, activeColorArgb, txt)
                    onStatus("Stamped \"$txt\"")
                    invalidate()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        override fun onDraw(canvas: Canvas) {
            val sub = session.substrate
            canvas.drawColor(sub.bgArgb)
            val eff = (viewport.pxPerMm * viewport.zoom).coerceAtLeast(0.05f)
            // 1) Engineering / Manuscript Grid
            if (session.gridMode != StylusGridMode.NONE) {
                gridPaint.color = sub.gridArgb
                val stepMm = session.gridMode.stepMm
                val startX = ((viewport.panXMm / stepMm).toInt() - 1) * stepMm
                val endX = viewport.panXMm + width / eff + stepMm
                val startY = ((viewport.panYMm / stepMm).toInt() - 1) * stepMm
                val endY = viewport.panYMm + height / eff + stepMm
                var y = startY
                while (y <= endY) {
                    val (_, py) = viewport.canvasMmToRawPx(0f, y)
                    canvas.drawLine(0f, py, width.toFloat(), py, gridPaint)
                    y += stepMm
                }
                if (session.gridMode == StylusGridMode.ISO_5MM_GRID) {
                    var x = startX
                    while (x <= endX) {
                        val (px, _) = viewport.canvasMmToRawPx(x, 0f)
                        canvas.drawLine(px, 0f, px, height.toFloat(), gridPaint)
                        x += stepMm
                    }
                } else if (session.gridMode == StylusGridMode.ISOMETRIC_30DEG) {
                    val stepIso = stepMm * 2.0f
                    var off = -height.toFloat() * 1.4f
                    while (off <= width.toFloat() * 1.6f) {
                        canvas.drawLine(off, 0f, off + height * 0.577f, height.toFloat(), gridPaint)
                        canvas.drawLine(off, 0f, off - height * 0.577f, height.toFloat(), gridPaint)
                        off += stepIso * eff
                    }
                }
            }
            // 2) Visible Layers (Vector Strokes + Geometry Entities)
            for (layer in session.layers) {
                if (!layer.visible) continue
                val alphaMul = (layer.opacity01.coerceIn(0f, 1f) * 255f).roundToInt()
                for (stk in layer.strokes) {
                    inkPaint.color = (stk.colorArgb and 0x00FFFFFF) or (alphaMul shl 24)
                    if (stk.points.size == 1) {
                        val p = stk.points[0]
                        val (px, py) = viewport.canvasMmToRawPx(p.xMm, p.yMm)
                        fillPaint.color = inkPaint.color
                        canvas.drawCircle(px, py, max(1.5f, p.widthMm * eff * 0.5f), fillPaint)
                    } else {
                        for (i in 0 until stk.points.lastIndex) {
                            val a = stk.points[i]; val b = stk.points[i + 1]
                            val (ax, ay) = viewport.canvasMmToRawPx(a.xMm, a.yMm)
                            val (bx, by) = viewport.canvasMmToRawPx(b.xMm, b.yMm)
                            inkPaint.strokeWidth = max(1.2f, 0.5f * (a.widthMm + b.widthMm) * eff)
                            canvas.drawLine(ax, ay, bx, by, inkPaint)
                        }
                    }
                }
                for (ent in layer.entities) {
                    val col = (ent.colorArgb and 0x00FFFFFF) or (alphaMul shl 24)
                    inkPaint.color = col
                    inkPaint.strokeWidth = max(1.2f, ent.strokeWidthMm * eff)
                    textPaint.color = col
                    val (x0, y0) = viewport.canvasMmToRawPx(ent.x0Mm, ent.y0Mm)
                    val (x1, y1) = viewport.canvasMmToRawPx(ent.x1Mm, ent.y1Mm)
                    when (ent.kind) {
                        "circle" -> canvas.drawCircle(x0, y0, hypot(x1 - x0, y1 - y0), inkPaint)
                        "dimension" -> {
                            canvas.drawLine(x0, y0, x1, y1, inkPaint)
                            canvas.drawText(ent.textLabel, 0.5f * (x0 + x1) - 24f, 0.5f * (y0 + y1) - 8f, textPaint)
                        }
                        "stamp" -> {
                            textPaint.textSize = (5.8f * eff).coerceIn(14f, 44f)
                            canvas.drawText(ent.textLabel, x0, y0, textPaint)
                        }
                        else -> canvas.drawLine(x0, y0, x1, y1, inkPaint)
                    }
                }
            }
            // 3) Live Active Stroke / Geometry Preview
            if (currentPoints.size >= 2) {
                inkPaint.color = activeColorArgb
                for (i in 0 until currentPoints.lastIndex) {
                    val a = currentPoints[i]; val b = currentPoints[i + 1]
                    val (ax, ay) = viewport.canvasMmToRawPx(a.xMm, a.yMm)
                    val (bx, by) = viewport.canvasMmToRawPx(b.xMm, b.yMm)
                    inkPaint.strokeWidth = max(1.4f, 0.5f * (a.widthMm + b.widthMm) * eff)
                    canvas.drawLine(ax, ay, bx, by, inkPaint)
                }
            }
            val gs = geoStartMm; val ge = geoCurMm
            if (gs != null && ge != null) {
                inkPaint.color = activeColorArgb
                inkPaint.strokeWidth = max(1.4f, activeTool.baseWidthMm * eff)
                val (x0, y0) = viewport.canvasMmToRawPx(gs.first, gs.second)
                val (x1, y1) = viewport.canvasMmToRawPx(ge.first, ge.second)
                if (activeTool == StylusToolKind.GEOMETRY_CIRCLE_ARC) {
                    canvas.drawCircle(x0, y0, hypot(x1 - x0, y1 - y0), inkPaint)
                } else {
                    canvas.drawLine(x0, y0, x1, y1, inkPaint)
                }
            }
        }
    }

    private class StylusStudioDialog(
        private val activity: Activity,
        private val session: StylusDocumentSession,
    ) : Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
        private val inputEngine = StylusInputEngine()
        private lateinit var canvasView: StylusCanvasView
        private lateinit var statusTv: TextView

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            val tf = SenviaPreferences.activeTypeface(activity)

            val fallbackTop = (42 * d).roundToInt()
            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF041118.toInt())
                setPadding(0, fallbackTop, 0, (16 * d).roundToInt())
                setOnApplyWindowInsetsListener { v, insets ->
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        val bars = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
                        )
                        v.setPadding(bars.left, max(bars.top, fallbackTop), bars.right, bars.bottom)
                    } else {
                        @Suppress("DEPRECATION")
                        v.setPadding(
                            insets.systemWindowInsetLeft,
                            max(insets.systemWindowInsetTop, fallbackTop),
                            insets.systemWindowInsetRight,
                            insets.systemWindowInsetBottom,
                        )
                    }
                    insets
                }
            }
            val hdr = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(0xFF041118.toInt())
                setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            }
            hdr.addView(TextView(activity).apply {
                typeface = tf; textSize = 12.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "✒ Senvia Stylus Studio · SSD-001"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdr.addView(Button(activity).apply {
                typeface = tf; textSize = 10f; isAllCaps = false; text = "Close"
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF1F2937.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                setOnClickListener { dismiss() }
            })
            root.addView(hdr)

            statusTv = TextView(activity).apply {
                typeface = tf; textSize = 9.4f; setTextColor(0xFF7DD3FC.toInt())
                text = DefaultStylusGroveAdapter.readCraftAvailability().badgeLine()
                setPadding((10 * d).roundToInt(), (3 * d).roundToInt(), (10 * d).roundToInt(), (4 * d).roundToInt())
            }
            root.addView(statusTv)

            fun chip(label: String, border: Int, onClick: () -> Unit): Button = Button(activity).apply {
                typeface = tf; textSize = 9.6f; isAllCaps = false; text = label
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), border, 10f * d, 1)
                setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (6 * d).roundToInt()
                }
                setOnClickListener { onClick() }
            }

            // Row 1: Ink, Nib & Geometry Tools
            val toolsScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; setPadding((8 * d).roundToInt(), 0, (8 * d).roundToInt(), (4 * d).roundToInt()) }
            val toolsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (t in StylusToolKind.values()) {
                toolsRow.addView(chip(t.label, SenviaUiChrome.PRIMARY_CYAN) {
                    canvasView.activeTool = t
                    statusTv.text = "Tool: ${t.label} (${t.baseWidthMm}mm) • Pinch to zoom/pan"
                })
            }
            toolsScroll.addView(toolsRow)
            root.addView(toolsScroll)

            // Row 2: Actions, Substrates, Grids, Persistence, CAD & Opt-in Vision
            val actScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; setPadding((8 * d).roundToInt(), 0, (8 * d).roundToInt(), (6 * d).roundToInt()) }
            val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            actRow.addView(chip("Undo", SenviaUiChrome.BORDER_TEAL) { if (session.undo()) { canvasView.invalidate(); statusTv.text = "Undid last edit (${session.totalStrokeCount()} strokes)" } })
            actRow.addView(chip("Redo", SenviaUiChrome.BORDER_TEAL) { if (session.redo()) { canvasView.invalidate(); statusTv.text = "Redid edit (${session.totalStrokeCount()} strokes)" } })
            actRow.addView(chip("Paper", SenviaUiChrome.ACCENT_GOLD) {
                val all = StylusPaperSubstrate.values()
                session.substrate = all[(session.substrate.ordinal + 1) % all.size]
                canvasView.activeColorArgb = session.substrate.defaultInkArgb
                canvasView.invalidate()
                statusTv.text = "Substrate: ${session.substrate.label}"
            })
            actRow.addView(chip("Grid", SenviaUiChrome.PRIMARY_CYAN) {
                val all = StylusGridMode.values()
                session.gridMode = all[(session.gridMode.ordinal + 1) % all.size]
                canvasView.invalidate()
                statusTv.text = "Grid: ${session.gridMode.label}"
            })
            actRow.addView(chip("Palm", 0xFF34D399.toInt()) {
                inputEngine.palmRejectionEnabled = !inputEngine.palmRejectionEnabled
                statusTv.text = "Palm rejection: ${if (inputEngine.palmRejectionEnabled) "ON" else "OFF (touch fallback)"}"
            })
            actRow.addView(chip("Layers", SenviaUiChrome.BORDER_TEAL) {
                val names = session.layers.mapIndexed { i, l -> "${if (i == session.activeLayerIndex) "▶ " else ""}${l.name} (${if (l.visible) "vis" else "hid"})" }.toTypedArray()
                AlertDialog.Builder(activity)
                    .setTitle("Layers")
                    .setItems(names) { _, which -> session.selectLayer(which); canvasView.invalidate() }
                    .setPositiveButton("Add Layer") { _, _ -> session.addLayer(); statusTv.text = "Layer ${session.layers.size} added"; canvasView.invalidate() }
                    .setNeutralButton("Toggle Vis") { _, _ -> session.toggleLayerVisibility(session.activeLayerIndex); canvasView.invalidate() }
                    .show()
            })
            actRow.addView(chip("Save .ink/.svg", 0xFF2DD4BF.toInt()) {
                val (inkF, svgF) = DefaultStylusGroveAdapter.saveDocumentFiles(activity, session)
                val msg = "Saved ${inkF?.name ?: "err"} + ${svgF?.name ?: "err"}"
                statusTv.text = msg; Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            })
            actRow.addView(chip("Open", SenviaUiChrome.BORDER_TEAL) {
                val dir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "StylusStudio")
                val files = dir.listFiles { f -> f.name.endsWith(".senvia-ink.json") }?.sortedByDescending { it.lastModified() }.orEmpty()
                if (files.isEmpty()) { statusTv.text = "No saved .senvia-ink.json files yet"; return@chip }
                AlertDialog.Builder(activity)
                    .setTitle("Open Stylus Document")
                    .setItems(files.map { it.name }.toTypedArray()) { _, which ->
                        runCatching {
                            val snap = StylusDocumentCodec.decodePortableJson(files[which].readText(StandardCharsets.UTF_8))
                            session.loadFromSnapshot(snap)
                            canvasView.activeColorArgb = session.substrate.defaultInkArgb
                            canvasView.invalidate()
                            statusTv.text = "Opened ${files[which].name}"
                        }
                    }.show()
            })
            actRow.addView(chip("Grove Lesson", SenviaUiChrome.ACCENT_GOLD) {
                val list = DefaultStylusGroveAdapter.listCurriculumExercises()
                AlertDialog.Builder(activity)
                    .setTitle("Grove Curriculum Exercises")
                    .setItems(list.map { it.second }.toTypedArray()) { _, which ->
                        DefaultStylusGroveAdapter.loadCurriculumExercise(session, list[which].first)
                        canvasView.activeColorArgb = session.substrate.defaultInkArgb
                        canvasView.invalidate()
                        statusTv.text = "Loaded: ${list[which].second}"
                    }.show()
            })
            actRow.addView(chip("→ 3D CAD", 0xFFF97316.toInt()) {
                val res = DefaultStylusCadSpatialAdapter.buildCadMeshFromLayer(activity, session, "lathe")
                val msg = "CAD Lathe: ${res.mesh.triangleCount} tris • CAB-01=${res.audit.cab01Passed}"
                statusTv.text = msg; Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            })
            actRow.addView(chip("Alpheu Opt-In", 0xFFA78BFA.toInt()) {
                AlertDialog.Builder(activity)
                    .setTitle("Optional Local Diagram & Alpheu-Vision Inspection")
                    .setMessage("Consent to run strictly local vector primitive & Alpheu-Vision inspection on a copy of this sheet? Raw .senvia-ink.json strokes are never modified.")
                    .setPositiveButton("Grant & Inspect") { _, _ ->
                        LocalConsentStylusVisionAdapter.userConsentGranted = true
                        val res = LocalConsentStylusVisionAdapter.inspectDocument(session, canvasView.renderSnapshotBitmap())
                        statusTv.text = res.recognizedSummary
                    }
                    .setNegativeButton("Keep Off") { _, _ ->
                        LocalConsentStylusVisionAdapter.userConsentGranted = false
                        statusTv.text = "Local Vision consent revoked (raw ink only)"
                    }.show()
            })
            actScroll.addView(actRow)
            root.addView(actScroll)

            canvasView = StylusCanvasView(activity, session, inputEngine) { msg -> statusTv.text = msg }
            root.addView(canvasView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            setContentView(root)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            root.requestApplyInsets()
        }
    }
}
