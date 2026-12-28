package com.senvia.workspace.glyphstream

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private fun sinF(value: Float): Float = sin(value.toDouble()).toFloat()
private fun cosF(value: Float): Float = cos(value.toDouble()).toFloat()

enum class LatentProjectionMode(val label: String) {
    UMAP("UMAP"),
    TSNE("t-SNE"),
    PCA("PCA");

    fun next(): LatentProjectionMode = when (this) {
        UMAP -> TSNE
        TSNE -> PCA
        PCA -> UMAP
    }
}

enum class ObservatoryStageTab(val indexNum: Int, val title: String, val subtitle: String) {
    LATENT_FIELD(1, "Latent Field", "Explore the raw activation space"),
    CONCEPT_GRAPH(2, "Concept Graph", "See detected concepts and relations"),
    GLYPHSTREAM_VIEW(3, "Glyphstream View", "Structured symbolic representation"),
    HUMAN_INTERPRETATION(4, "Human Interpretation", "Plain-language explanation"),
    EXPLORER_V01(5, "Explorer v0.1", "Observe → Hypothesize → Research → Test → Remember"),
}

data class IntegrityUiState(
    val title: String,
    val compactBadge: String,
    val fillArgb: Int,
    val strokeArgb: Int,
    val textArgb: Int,
)

fun integrityUiState(frame: GlyphstreamFrame?): IntegrityUiState {
    return when (frame?.integrity?.resultStatus) {
        GlyphstreamResultStatus.COMPLETE_STABLE -> IntegrityUiState(
            title = "SIMULATION INTEGRITY ACTIVE",
            compactBadge = "COMPLETE",
            fillArgb = 0xFF062118.toInt(),
            strokeArgb = 0xFF10B981.toInt(),
            textArgb = 0xFF34D399.toInt(),
        )
        GlyphstreamResultStatus.PARTIAL_STABLE -> IntegrityUiState(
            title = "INTEGRITY: PARTIAL / STABLE",
            compactBadge = "PARTIAL",
            fillArgb = 0xFF221A07.toInt(),
            strokeArgb = 0xFFF59E0B.toInt(),
            textArgb = 0xFFFCD34D.toInt(),
        )
        GlyphstreamResultStatus.PARTIAL_PROVISIONAL -> IntegrityUiState(
            title = "INTEGRITY: PROVISIONAL",
            compactBadge = "PROVISIONAL",
            fillArgb = 0xFF241806.toInt(),
            strokeArgb = 0xFFF59E0B.toInt(),
            textArgb = 0xFFFBBF24.toInt(),
        )
        GlyphstreamResultStatus.CONFLICTED -> IntegrityUiState(
            title = "INTEGRITY CONFLICT",
            compactBadge = "CONFLICT",
            fillArgb = 0xFF280A0E.toInt(),
            strokeArgb = 0xFFEF4444.toInt(),
            textArgb = 0xFFFCA5A5.toInt(),
        )
        GlyphstreamResultStatus.INVALID -> IntegrityUiState(
            title = "INTEGRITY FAULT",
            compactBadge = "FAULT",
            fillArgb = 0xFF280A0E.toInt(),
            strokeArgb = 0xFFEF4444.toInt(),
            textArgb = 0xFFF87171.toInt(),
        )
        null -> IntegrityUiState(
            title = "AWAITING INTEGRITY FRAME",
            compactBadge = "AWAITING",
            fillArgb = 0xFF0F172A.toInt(),
            strokeArgb = 0xFF64748B.toInt(),
            textArgb = 0xFF94A3B8.toInt(),
        )
    }
}

data class GraphNodeUi(
    val id: String,
    val monogram: String,
    val label: String,
    val confidence: Float,
    val status: GlyphGroundingStatus?,
    val colorArgb: Int,
    val unknown: Boolean,
    val normX: Float,
    val normY: Float,
)

data class GraphEdgeUi(
    val subjectId: String,
    val predicateId: String,
    val objectId: String,
    val label: String,
    val confidence: Float,
    val provisional: Boolean,
    val colorArgb: Int,
)

/**
 * Compact zero-coupling Home Shell renderer for the `TRIADIC RGB(Y)` node slot (`314 x 240` design space).
 */
object GlyphstreamHomeCardRenderer {
    private val cardRect = RectF()
    private val pillRect = RectF()
    private val subRect = RectF()
    private val dashEffect = DashPathEffect(floatArrayOf(4.5f, 3.5f), 0f)

    fun drawCompactHomeCard(
        c: Canvas,
        bounds: RectF,
        fill: Paint,
        stroke: Paint,
        text: Paint,
        fs: Float,
        scratchPath: Path,
    ) {
        if (!GlyphstreamBus.livePaused) {
            GlyphstreamBus.ensureSeededOrSampled()
        }
        val features = GlyphstreamBus.latestObservatoryFeatures()
        val timeline = GlyphstreamBus.recentTimelineSamples(10)
        val frame = GlyphstreamBus.latestFrame()
        val intUi = integrityUiState(frame)

        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0.04f
        text.textSize = 15.0f * fs
        text.color = if (GlyphstreamBus.livePaused) 0xFF94A3B8.toInt() else 0xFFE2E8F0.toInt()
        c.drawText(if (GlyphstreamBus.livePaused) "GLYPHSTREAM • STANDBY" else "GLYPHSTREAM", bounds.left + 14f, bounds.top + 28f, text)
        text.letterSpacing = 0f

        drawHeaderMiniPill(
            c = c,
            left = bounds.right - 154f,
            top = bounds.top + 9f,
            right = bounds.right - 88f,
            bottom = bounds.top + 33f,
            label = "⤢ OPEN",
            accent = 0xFF38BDF8.toInt(),
            fill = fill,
            stroke = stroke,
            text = text,
            fs = fs,
        )
        drawHeaderMiniPill(
            c = c,
            left = bounds.right - 82f,
            top = bounds.top + 9f,
            right = bounds.right - 12f,
            bottom = bounds.top + 33f,
            label = "⇄ RGB",
            accent = 0xFF22C55E.toInt(),
            fill = fill,
            stroke = stroke,
            text = text,
            fs = fs,
        )

        val bodyTop = bounds.top + 40f
        val bodyBot = bounds.bottom - 12f
        val splitX = bounds.left + bounds.width() * 0.50f

        // Left Mini-Pane: 2D Latent Activation Field
        subRect.set(bounds.left + 12f, bodyTop, splitX - 4f, bodyBot)
        fill.shader = null
        fill.color = 0xFF060C16.toInt()
        c.drawRoundRect(subRect, 10f, 10f, fill)
        stroke.pathEffect = null
        stroke.strokeWidth = 1.1f
        stroke.color = 0xFF1E3A5F.toInt()
        c.drawRoundRect(subRect, 10f, 10f, stroke)

        fill.color = 0x4494A3B8
        for (i in 0 until 28) {
            val h1 = ((i * 73 + 19) % 97) / 97f
            val h2 = ((i * 41 + 53) % 89) / 89f
            val px = subRect.left + 8f + h1 * (subRect.width() - 16f)
            val py = subRect.top + 18f + h2 * (subRect.height() - 26f)
            c.drawCircle(px, py, 1.1f, fill)
        }

        text.textAlign = Paint.Align.LEFT
        text.textSize = 8.5f * fs
        text.color = 0xFF94A3B8.toInt()
        c.drawText("LATENT UMAP", subRect.left + 7f, subRect.top + 12f, text)

        for (idx in 0 until min(5, features.size)) {
            val f = features[idx]
            val cx = subRect.left + 14f + f.umapNormX * (subRect.width() - 28f)
            val cy = subRect.top + 22f + f.umapNormY * (subRect.height() - 34f)
            val rad = (10f + 7f * f.activation)

            fill.color = (f.colorArgb and 0x00FFFFFF) or 0x2A000000
            c.drawCircle(cx, cy, rad, fill)

            stroke.strokeWidth = 1.0f
            stroke.color = (f.colorArgb and 0x00FFFFFF) or 0xAA000000.toInt()
            stroke.pathEffect = dashEffect
            c.drawCircle(cx, cy, rad, stroke)
            stroke.pathEffect = null

            fill.color = f.colorArgb
            for (p in 0 until 6) {
                val ang = p * 1.047f + idx * 0.5f
                val rr = rad * (0.25f + 0.35f * ((p and 1).toFloat()))
                c.drawCircle(cx + cosF(ang) * rr, cy + sinF(ang) * rr, 1.7f, fill)
            }
            text.textSize = 7.8f * fs
            text.color = f.colorArgb
            c.drawText(f.featureCode, cx - 11f, cy - rad - 2f, text)
        }

        // Upper-Right Mini-Pane: Frame-driven Concept Graph
        val rightTopH = (bodyBot - bodyTop) * 0.54f
        cardRect.set(splitX + 4f, bodyTop, bounds.right - 12f, bodyTop + rightTopH - 3f)
        fill.color = 0xFF070E1A.toInt()
        c.drawRoundRect(cardRect, 10f, 10f, fill)
        stroke.strokeWidth = 1.1f
        stroke.color = 0xFF1E3A5F.toInt()
        c.drawRoundRect(cardRect, 10f, 10f, stroke)

        val hasAnimal = frame?.concepts?.any { it.conceptId == "ANIMAL" } == true
        val hasWater = frame?.concepts?.any { it.conceptId == "WATER" } == true
        val hasUnk = frame?.unknowns?.isNotEmpty() == true
        val hasWaterRel = frame?.relations?.any { it.objectId == "WATER" } == true

        val ax = cardRect.left + cardRect.width() * 0.23f
        val ay = cardRect.top + cardRect.height() * 0.56f
        val wx = cardRect.left + cardRect.width() * 0.56f
        val wy = cardRect.top + cardRect.height() * 0.64f
        val ux = cardRect.left + cardRect.width() * 0.82f
        val uy = cardRect.top + cardRect.height() * 0.38f

        if (hasAnimal && hasWater && hasWaterRel) {
            stroke.strokeWidth = 1.6f
            stroke.color = 0xFF22C55E.toInt()
            c.drawLine(ax + 11f, ay, wx - 11f, wy, stroke)
        }
        if (hasAnimal) drawMiniGraphNode(c, ax, ay, 11f, "A", 0xFF38BDF8.toInt(), fill, stroke, text, fs)
        if (hasWater) drawMiniGraphNode(c, wx, wy, 11f, "W", 0xFF22C55E.toInt(), fill, stroke, text, fs)
        if (hasUnk) drawMiniGraphNode(c, ux, uy, 10f, "?", 0xFFA855F7.toInt(), fill, stroke, text, fs)

        text.textAlign = Paint.Align.LEFT
        text.textSize = 7.9f * fs
        text.color = intUi.textArgb
        val srcCount = frame?.sources?.size ?: 0
        c.drawText("GS/1 (${srcCount}SRC) • ${intUi.compactBadge}", cardRect.left + 7f, cardRect.top + 12f, text)

        // Lower-Right Mini-Pane: 10-Step Multi-Feature Activation Timeline
        cardRect.set(splitX + 4f, bodyTop + rightTopH + 3f, bounds.right - 12f, bodyBot)
        fill.color = 0xFF070E1A.toInt()
        c.drawRoundRect(cardRect, 10f, 10f, fill)
        stroke.strokeWidth = 1.1f
        stroke.color = 0xFF1E3A5F.toInt()
        c.drawRoundRect(cardRect, 10f, 10f, stroke)

        text.textSize = 7.8f * fs
        text.color = 0xFF94A3B8.toInt()
        c.drawText("TIMELINE (10 STEPS)", cardRect.left + 7f, cardRect.top + 11f, text)

        if (timeline.size >= 2) {
            val pL = cardRect.left + 8f
            val pR = cardRect.right - 8f
            val pT = cardRect.top + 16f
            val pB = cardRect.bottom - 7f
            val dx = (pR - pL) / (timeline.size - 1).toFloat()
            val seriesCols = intArrayOf(0xFFF59E0B.toInt(), 0xFF38BDF8.toInt(), 0xFF22C55E.toInt(), 0xFF06B6D4.toInt(), 0xFFA855F7.toInt())
            for (sIdx in seriesCols.indices) {
                scratchPath.reset()
                for (i in timeline.indices) {
                    val smp = timeline[i]
                    val v = when (sIdx) {
                        0 -> smp.f8842Branching
                        1 -> smp.f1023Animal
                        2 -> smp.f3710Motion
                        3 -> smp.f4410Acoustic
                        else -> smp.f7730Unknown
                    }
                    val px = pL + i * dx
                    val py = pB - v.coerceIn(0.04f, 0.98f) * (pB - pT)
                    if (i == 0) scratchPath.moveTo(px, py) else scratchPath.lineTo(px, py)
                }
                stroke.strokeWidth = 1.4f
                stroke.color = seriesCols[sIdx]
                c.drawPath(scratchPath, stroke)
            }
        }
        text.textAlign = Paint.Align.LEFT
    }

    fun drawTriadicHeaderSwitchPill(
        c: Canvas,
        bounds: RectF,
        fill: Paint,
        stroke: Paint,
        text: Paint,
        fs: Float,
    ) {
        drawHeaderMiniPill(
            c = c,
            left = bounds.right - 144f,
            top = bounds.top + 9f,
            right = bounds.right - 74f,
            bottom = bounds.top + 33f,
            label = "⇄ GLYPH",
            accent = 0xFF818CF8.toInt(),
            fill = fill,
            stroke = stroke,
            text = text,
            fs = fs,
        )
    }

    private fun drawHeaderMiniPill(
        c: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        label: String,
        accent: Int,
        fill: Paint,
        stroke: Paint,
        text: Paint,
        fs: Float,
    ) {
        pillRect.set(left, top, right, bottom)
        fill.shader = null
        fill.color = (accent and 0x00FFFFFF) or 0x24000000
        c.drawRoundRect(pillRect, 8f, 8f, fill)
        stroke.pathEffect = null
        stroke.strokeWidth = 1.2f
        stroke.color = (accent and 0x00FFFFFF) or 0xCC000000.toInt()
        c.drawRoundRect(pillRect, 8f, 8f, stroke)
        text.textAlign = Paint.Align.CENTER
        text.textSize = 9.5f * fs
        text.color = accent
        c.drawText(label, (left + right) * 0.5f, (top + bottom) * 0.5f + 3.4f, text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawMiniGraphNode(
        c: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        glyph: String,
        col: Int,
        fill: Paint,
        stroke: Paint,
        text: Paint,
        fs: Float,
    ) {
        fill.color = (col and 0x00FFFFFF) or 0x28000000
        c.drawCircle(cx, cy, r, fill)
        stroke.strokeWidth = 1.4f
        stroke.color = col
        c.drawCircle(cx, cy, r, stroke)
        text.textAlign = Paint.Align.CENTER
        text.textSize = 9.0f * fs
        text.color = 0xFFE2E8F0.toInt()
        c.drawText(glyph, cx, cy + 3.2f, text)
    }
}

/**
 * Panel 1 Canvas: 2D Latent Activation Field with scroll-safe touch slop & accessibility descriptions.
 */
class LatentActivationFieldView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    @Suppress("DEPRECATION")
    private val sp = context.resources.displayMetrics.scaledDensity.coerceIn(d * 0.85f, d * 1.25f)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hullPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.35f * d
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val hullPath = Path()
    private val barRect = RectF()
    private val dashEffect = DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)

    var projectionMode: LatentProjectionMode = LatentProjectionMode.UMAP
        set(value) {
            field = value
            refreshAccessibilityDescription()
            invalidate()
        }

    var selectedFeatureCode: String = "F8842"
        set(value) {
            field = value
            refreshAccessibilityDescription()
            invalidate()
        }

    var onFeatureSelected: ((String) -> Unit)? = null
    private var features: List<ObservatoryFeatureRow> = emptyList()

    init {
        this.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = (210 * d).roundToInt()
        refreshAccessibilityDescription()
    }

    private fun refreshAccessibilityDescription() {
        val unresolvedCount = features.count { it.statusBadge == "Unknown" }
        this.contentDescription = "Latent activation field (${projectionMode.label}) with ${features.size} active features, $unresolvedCount unresolved. Selected feature $selectedFeatureCode."
    }

    fun updateFeatures(rows: List<ObservatoryFeatureRow>) {
        features = rows
        refreshAccessibilityDescription()
        invalidate()
    }

    private fun projectedCenter(row: ObservatoryFeatureRow, idx: Int, w: Float, h: Float): Pair<Float, Float> {
        val padX = 34f * d
        val topPad = 18f * d
        val botPad = 38f * d
        val spanW = (w - padX * 2f).coerceAtLeast(40f)
        val spanH = (h - topPad - botPad).coerceAtLeast(40f)
        var nx = row.umapNormX
        var ny = row.umapNormY
        when (projectionMode) {
            LatentProjectionMode.UMAP -> {
                nx = row.umapNormX
                ny = row.umapNormY
            }
            LatentProjectionMode.TSNE -> {
                val ang = idx * 1.05f + 0.4f
                nx = (0.50f + 0.31f * cosF(ang)).coerceIn(0.16f, 0.84f)
                ny = (0.50f + 0.30f * sinF(ang)).coerceIn(0.18f, 0.82f)
            }
            LatentProjectionMode.PCA -> {
                nx = (0.14f + idx * 0.13f).coerceIn(0.14f, 0.86f)
                ny = (0.82f - row.activation * 0.62f).coerceIn(0.18f, 0.82f)
            }
        }
        return Pair(padX + nx * spanW, topPad + ny * spanH)
    }

    private fun selectNearestFeature(tx: Float, ty: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        var bestCode: String? = null
        var bestDist = 52f * d
        val visCount = min(7, features.size)
        for (idx in 0 until visCount) {
            val f = features[idx]
            val (cx, cy) = projectedCenter(f, idx, w, h)
            val dist = hypot((tx - cx).toDouble(), (ty - cy).toDouble()).toFloat()
            if (dist < bestDist) {
                bestDist = dist
                bestCode = f.featureCode
            }
        }
        if (bestCode != null && bestCode != selectedFeatureCode) {
            selectedFeatureCode = bestCode
            onFeatureSelected?.invoke(bestCode)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val moved = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()).toFloat()
                if (moved <= touchSlop) {
                    selectNearestFeature(event.x, event.y)
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        bgPaint.shader = null
        bgPaint.color = 0xFF050A14.toInt()
        barRect.set(0f, 0f, w, h)
        canvas.drawRoundRect(barRect, 10f * d, 10f * d, bgPaint)

        hullPaint.pathEffect = null
        hullPaint.strokeWidth = 0.7f * d
        hullPaint.color = 0x1638BDF8
        for (g in 1..3) {
            val gx = w * (g / 4f)
            val gy = (h - 34f * d) * (g / 4f)
            canvas.drawLine(gx, 8f * d, gx, h - 34f * d, hullPaint)
            canvas.drawLine(8f * d, gy, w - 8f * d, gy, hullPaint)
        }

        for (i in 0 until 170) {
            val sx = ((i * 97 + 31) % 251) / 251f
            val sy = ((i * 61 + 83) % 239) / 239f
            val alpha = 35 + ((i * 29) % 85)
            dotPaint.color = Color.argb(alpha, 165, 185, 215)
            val r = (0.8f + (i % 3) * 0.45f) * d
            canvas.drawCircle(10f * d + sx * (w - 20f * d), 10f * d + sy * (h - 46f * d), r, dotPaint)
        }

        val visCount = min(7, features.size)
        for (idx in 0 until visCount) {
            val f = features[idx]
            val (cx, cy) = projectedCenter(f, idx, w, h)
            val baseR = (20f + 16f * f.activation) * d
            val isSel = (f.featureCode == selectedFeatureCode)

            glowPaint.shader = RadialGradient(
                cx,
                cy,
                baseR * 1.45f,
                intArrayOf(
                    (f.colorArgb and 0x00FFFFFF) or (if (isSel) 0x72000000 else 0x4E000000),
                    (f.colorArgb and 0x00FFFFFF) or 0x18000000,
                    0x00000000,
                ),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, baseR * 1.45f, glowPaint)
            glowPaint.shader = null

            hullPath.reset()
            val lobes = 24
            for (s in 0 until lobes) {
                val theta = (s.toFloat() / lobes.toFloat()) * (2f * PI.toFloat())
                val wobble = 1.0f + 0.14f * sinF(theta * 3f + idx * 1.3f) + 0.08f * cosF(theta * 2f - idx.toFloat())
                val hx = cx + cosF(theta) * baseR * wobble
                val hy = cy + sinF(theta) * baseR * 0.84f * wobble
                if (s == 0) hullPath.moveTo(hx, hy) else hullPath.lineTo(hx, hy)
            }
            hullPath.close()
            hullPaint.pathEffect = if (isSel) null else dashEffect
            hullPaint.strokeWidth = (if (isSel) 2.1f else 1.3f) * d
            hullPaint.color = (f.colorArgb and 0x00FFFFFF) or (if (isSel) 0xEE000000.toInt() else 0xAA000000.toInt())
            canvas.drawPath(hullPath, hullPaint)
            hullPaint.pathEffect = null

            for (pt in 0 until 32) {
                val ang = pt * 2.39996f + idx * 0.8f
                val normDist = sqrt(((pt + 0.5f) / 32.5f).toDouble()).toFloat()
                val px = cx + cosF(ang) * baseR * 0.80f * normDist
                val py = cy + sinF(ang) * baseR * 0.66f * normDist
                val coreBright = pt < 9
                dotPaint.color = if (coreBright) 0xFFFFFFFF.toInt() else f.colorArgb
                canvas.drawCircle(px, py, (if (coreBright) 2.0f else 1.5f) * d, dotPaint)
            }

            textPaint.textSize = 9.8f * sp
            textPaint.color = f.colorArgb
            val labelX = if (cx > w * 0.62f) (cx - baseR * 0.45f) else (cx + baseR * 0.62f)
            val labelY = if (cy < h * 0.34f) (cy - baseR * 0.55f) else (cy + baseR * 0.72f)
            val actStr = String.format(Locale.US, "(%.2f)", f.activation)
            canvas.drawText(f.featureCode, labelX, labelY, textPaint)
            canvas.drawText(actStr, labelX, labelY + 11.5f * sp, textPaint)
            if (f.statusBadge == "Unknown") {
                textPaint.textSize = 8.6f * sp
                textPaint.color = 0xFFC084FC.toInt()
                canvas.drawText("Unresolved", labelX, labelY + 22f * sp, textPaint)
            }
        }

        textPaint.textSize = 8.4f * sp
        textPaint.color = 0xFF94A3B8.toInt()
        canvas.drawText("Each point = activation vector (token/patch/component)", 10f * d, h - 20f * d, textPaint)

        textPaint.color = 0xFFCBD5E1.toInt()
        canvas.drawText("Low activation", 10f * d, h - 6f * d, textPaint)
        val barL = 88f * d
        val barR = (198f * d).coerceAtMost(w - 88f * d)
        if (barR > barL + 16f) {
            barRect.set(barL, h - 13f * d, barR, h - 6f * d)
            bgPaint.shader = LinearGradient(
                barL,
                0f,
                barR,
                0f,
                intArrayOf(0xFF0F172A.toInt(), 0xFF0284C7.toInt(), 0xFF38BDF8.toInt(), 0xFFFACC15.toInt()),
                floatArrayOf(0f, 0.35f, 0.68f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(barRect, 3f * d, 3f * d, bgPaint)
            bgPaint.shader = null
            canvas.drawText("High activation", barR + 6f * d, h - 6f * d, textPaint)
        }
    }
}

/**
 * Panel 3 Canvas: 100% Frame-Driven Inferred Concept Graph (`GraphNodeUi` / `GraphEdgeUi`).
 * Never renders phantom concepts, never conflates Water with Tree, never defaults missing relations to
 * "moving toward", and uses durable geometric monogram symbols instead of OEM-dependent color emojis.
 */
class InferredConceptGraphView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    @Suppress("DEPRECATION")
    private val sp = context.resources.displayMetrics.scaledDensity.coerceIn(d * 0.85f, d * 1.25f)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF }
    private val edgePath = Path()
    private val dashEffect = DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)
    private val boxRect = RectF()

    private var currentFrame: GlyphstreamFrame? = null
    private var nodesUi: List<GraphNodeUi> = emptyList()
    private var edgesUi: List<GraphEdgeUi> = emptyList()

    init {
        this.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = (176 * d).roundToInt()
        this.contentDescription = "Inferred concept graph awaiting Glyphstream frame."
    }

    fun updateFrame(frame: GlyphstreamFrame?) {
        currentFrame = frame
        if (frame == null) {
            nodesUi = emptyList()
            edgesUi = emptyList()
            this.contentDescription = "Inferred concept graph: no Glyphstream frame available."
            invalidate()
            return
        }

        val builtNodes = ArrayList<GraphNodeUi>()
        val animalC = frame.concepts.firstOrNull { it.conceptId == "ANIMAL" }
        if (animalC != null) {
            builtNodes.add(GraphNodeUi("ANIMAL", "A", "Animal", animalC.confidence, animalC.status, 0xFF38BDF8.toInt(), false, 0.20f, 0.34f))
        }
        val motionC = frame.concepts.firstOrNull { it.conceptId == "MOTION" }
        if (motionC != null) {
            builtNodes.add(GraphNodeUi("MOTION", "M", "Motion", motionC.confidence, motionC.status, 0xFF22C55E.toInt(), false, 0.44f, 0.24f))
        }
        val waterC = frame.concepts.firstOrNull { it.conceptId == "WATER" }
        if (waterC != null) {
            builtNodes.add(GraphNodeUi("WATER", "W", "Water", waterC.confidence, waterC.status, 0xFF10B981.toInt(), false, 0.68f, 0.44f))
        }
        val branchC = frame.concepts.firstOrNull { it.conceptId == "BRANCHING_OBJECT" }
        if (branchC != null) {
            builtNodes.add(GraphNodeUi("BRANCHING_OBJECT", "B", "Branching", branchC.confidence, branchC.status, 0xFFF59E0B.toInt(), false, 0.80f, 0.72f))
        }
        val audioC = frame.concepts.firstOrNull {
            it.conceptId == "HARMONIC_VOICE" ||
                it.conceptId == "BIO_VOCAL_CANDIDATE" ||
                it.conceptId == "HARMONIC_STRUCTURE" ||
                it.conceptId == "ACOUSTIC_SIGNAL"
        }
        if (audioC != null) {
            val aTitle = when (audioC.conceptId) {
                "HARMONIC_VOICE" -> "Bio Voice"
                "BIO_VOCAL_CANDIDATE" -> "Bio Cand."
                "HARMONIC_STRUCTURE" -> "Harmonic"
                else -> "Audio"
            }
            builtNodes.add(GraphNodeUi("ACOUSTIC_SIGNAL", "S", aTitle, audioC.confidence, audioC.status, 0xFF06B6D4.toInt(), false, 0.45f, 0.76f))
        }
        val envC = frame.concepts.firstOrNull { it.conceptId.startsWith("TEMP_") }
        if (envC != null) {
            builtNodes.add(GraphNodeUi(envC.conceptId, "E", "Env", envC.confidence, envC.status, 0xFF64748B.toInt(), false, 0.18f, 0.78f))
        }
        val topUnk = frame.unknowns.maxByOrNull { it.activation }
        if (topUnk != null) {
            builtNodes.add(GraphNodeUi("UNKNOWN", "?", topUnk.displayCode(), topUnk.activation, null, 0xFFA855F7.toInt(), true, 0.82f, 0.22f))
        }

        val nodeMap = builtNodes.associateBy { it.id }
        val builtEdges = ArrayList<GraphEdgeUi>()
        for (r in frame.relations) {
            val srcKey = if (r.subjectId in nodeMap) r.subjectId else null
            val dstKey = if (r.objectId in nodeMap) r.objectId else null
            if (srcKey != null && dstKey != null && srcKey != dstKey) {
                val edgeText = when {
                    r.predicateId == "MOTION" -> "moving"
                    r.vectorTag == "TOWARD" -> "moving toward"
                    r.vectorTag == "AWAY" -> "moving away"
                    r.vectorTag == "TANGENT" -> "moving across"
                    r.predicateId == "CO_OCCURS_WITH" -> "co-occurs"
                    r.predicateId == "POSSIBLE_EMITTER" -> "possible emitter"
                    r.predicateId == "EMITS" -> "emits"
                    r.predicateId == "ASSOCIATED_WITH" -> "water-flow sync"
                    else -> r.predicateId.lowercase(Locale.US)
                }
                val edgeCol = when {
                    r.evidenceState == RelationEvidenceState.CONFLICTED -> 0xFFEF4444.toInt()
                    r.evidenceState == RelationEvidenceState.AMBIGUOUS || r.provisional -> 0xFFF59E0B.toInt()
                    r.provenance.contains("CROSS_MODAL") -> 0xFF06B6D4.toInt()
                    r.provenance.contains("SPATIAL") -> 0xFF38BDF8.toInt()
                    else -> 0xFF22C55E.toInt()
                }
                builtEdges.add(GraphEdgeUi(srcKey, r.predicateId, dstKey, edgeText, r.confidence, r.provisional, edgeCol))
            }
        }

        nodesUi = builtNodes
        edgesUi = builtEdges
        this.contentDescription = "Inferred concept graph: ${builtNodes.size} nodes, ${builtEdges.size} relations, ${frame.integrity.conflictedCount} conflicts."
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        boxRect.set(0f, 0f, w, h)
        fillPaint.shader = null
        fillPaint.color = 0xFF060B15.toInt()
        canvas.drawRoundRect(boxRect, 10f * d, 10f * d, fillPaint)

        if (currentFrame == null || nodesUi.isEmpty()) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = 10.5f * sp
            textPaint.color = 0xFF94A3B8.toInt()
            canvas.drawText("NO GLYPHSTREAM FRAME", w * 0.5f, h * 0.46f, textPaint)
            textPaint.textSize = 8.8f * sp
            canvas.drawText("AWAITING OBSERVATIONS", w * 0.5f, h * 0.58f, textPaint)
            return
        }

        val graphW = w * 0.72f
        val rNode = (min(graphW, h) * 0.125f).coerceIn(15f * d, 25f * d)
        val posById = HashMap<String, Pair<Float, Float>>()
        for (n in nodesUi) {
            val cx = (rNode + 8f * d) + n.normX * (graphW - 2f * rNode - 16f * d).coerceAtLeast(24f)
            val cy = (rNode + 8f * d) + n.normY * (h - 2f * rNode - 24f * d).coerceAtLeast(24f)
            posById[n.id] = Pair(cx, cy)
        }

        for ((eIdx, edge) in edgesUi.withIndex()) {
            val p0 = posById[edge.subjectId] ?: continue
            val p1 = posById[edge.objectId] ?: continue
            val dx = p1.first - p0.first
            val dy = p1.second - p0.second
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
            val ux = dx / dist
            val uy = dy / dist
            val bend = (if (eIdx % 2 == 0) -12f else 12f) * d
            drawCurvedArrow(
                canvas = canvas,
                x0 = p0.first + ux * rNode,
                y0 = p0.second + uy * rNode,
                x1 = p1.first - ux * rNode,
                y1 = p1.second - uy * rNode,
                bend = bend,
                color = edge.colorArgb,
                dashed = edge.provisional,
                label = edge.label,
            )
        }

        for (n in nodesUi) {
            val pos = posById[n.id] ?: continue
            val provisionalRing = (n.status == GlyphGroundingStatus.PROVISIONAL || n.unknown)
            drawConceptCircle(
                canvas = canvas,
                cx = pos.first,
                cy = pos.second,
                r = if (n.unknown) rNode * 0.88f else rNode,
                monogram = n.monogram,
                title = n.label,
                conf = n.confidence,
                color = n.colorArgb,
                dashedRing = provisionalRing,
            )
        }

        // Right-hand Relation Legend
        val legX = w * 0.73f
        var legY = h * 0.34f
        val legItems = listOf(
            Triple("Kinematic / Action", 0xFF22C55E.toInt(), false),
            Triple("Spatial Relation", 0xFF38BDF8.toInt(), false),
            Triple("Cross-Modal Sync", 0xFF06B6D4.toInt(), false),
            Triple("Provisional / Co-Occur", 0xFFF59E0B.toInt(), true),
        )
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 8.0f * sp
        for ((lbl, col, dashed) in legItems) {
            strokePaint.strokeWidth = 1.6f * d
            strokePaint.color = col
            strokePaint.pathEffect = if (dashed) dashEffect else null
            canvas.drawLine(legX, legY, legX + 14f * d, legY, strokePaint)
            strokePaint.pathEffect = null
            textPaint.color = 0xFFCBD5E1.toInt()
            canvas.drawText(lbl, legX + 18f * d, legY + 3f * d, textPaint)
            legY += 14f * d
        }
    }

    private fun drawCurvedArrow(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        bend: Float,
        color: Int,
        dashed: Boolean,
        label: String,
    ) {
        val mx = (x0 + x1) * 0.5f
        val my = (y0 + y1) * 0.5f + bend
        edgePath.reset()
        edgePath.moveTo(x0, y0)
        edgePath.quadTo(mx, my, x1, y1)
        strokePaint.strokeWidth = 1.65f * d
        strokePaint.color = color
        strokePaint.pathEffect = if (dashed) dashEffect else null
        canvas.drawPath(edgePath, strokePaint)
        strokePaint.pathEffect = null

        val ang = atan2((y1 - my).toDouble(), (x1 - mx).toDouble()).toFloat()
        val aLen = 6.0f * d
        canvas.drawLine(x1, y1, x1 - cosF(ang - 0.45f) * aLen, y1 - sinF(ang - 0.45f) * aLen, strokePaint)
        canvas.drawLine(x1, y1, x1 - cosF(ang + 0.45f) * aLen, y1 - sinF(ang + 0.45f) * aLen, strokePaint)

        if (label.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = 8.0f * sp
            textPaint.color = color
            canvas.drawText(label, mx, my - 3.5f * d, textPaint)
        }
    }

    private fun drawConceptCircle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        monogram: String,
        title: String,
        conf: Float,
        color: Int,
        dashedRing: Boolean,
    ) {
        fillPaint.shader = RadialGradient(
            cx,
            cy,
            r * 1.4f,
            intArrayOf((color and 0x00FFFFFF) or 0x44000000, 0x00000000),
            floatArrayOf(0.2f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r * 1.4f, fillPaint)
        fillPaint.shader = null

        fillPaint.color = 0xFF0B1324.toInt()
        canvas.drawCircle(cx, cy, r, fillPaint)
        strokePaint.strokeWidth = 1.9f * d
        strokePaint.color = color
        strokePaint.pathEffect = if (dashedRing) dashEffect else null
        canvas.drawCircle(cx, cy, r, strokePaint)
        strokePaint.pathEffect = null

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.typeface = Typeface.MONOSPACE
        textPaint.textSize = 11.2f * sp
        textPaint.color = color
        canvas.drawText(monogram, cx, cy - 0.5f * d, textPaint)

        textPaint.typeface = Typeface.SANS_SERIF
        textPaint.textSize = 7.8f * sp
        textPaint.color = 0xFFE2E8F0.toInt()
        canvas.drawText(title, cx, cy + 9.0f * d, textPaint)

        val cTxt = String.format(Locale.US, "%.2f", conf)
        textPaint.textSize = 8.0f * sp
        textPaint.color = 0xFF94A3B8.toInt()
        canvas.drawText(cTxt, cx, cy + r + 10.0f * d, textPaint)
    }
}

/**
 * Panel 5 Canvas: 10-Step Multi-Feature Activation Timeline (`-9 .. 0` smooth cubic Bezier curves).
 */
class ActivationTimelineView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    @Suppress("DEPRECATION")
    private val sp = context.resources.displayMetrics.scaledDensity.coerceIn(d * 0.85f, d * 1.25f)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * d
        color = 0x2894A3B8
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val curvePath = Path()
    private val boxRect = RectF()

    private var samples: List<ObservatoryTimelineSample> = emptyList()
    var highlightedFeature: String = ""
        set(value) {
            field = value
            invalidate()
        }

    init {
        this.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = (120 * d).roundToInt()
        this.contentDescription = "Activation timeline across last 10 Glyphstream frames."
    }

    fun updateTimeline(list: List<ObservatoryTimelineSample>) {
        samples = list
        this.contentDescription = "Activation timeline showing ${list.size} historical Glyphstream steps."
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        boxRect.set(0f, 0f, w, h)
        bgPaint.color = 0xFF060B15.toInt()
        canvas.drawRoundRect(boxRect, 10f * d, 10f * d, bgPaint)

        val legW = (124f * d).coerceAtMost(w * 0.36f)
        val pL = 30f * d
        val pR = (w - legW - 10f * d).coerceAtLeast(pL + 40f)
        val pT = 12f * d
        val pB = (h - 22f * d).coerceAtLeast(pT + 24f)

        textPaint.textSize = 8.2f * sp
        textPaint.color = 0xFF94A3B8.toInt()
        textPaint.textAlign = Paint.Align.RIGHT
        val yTicks = floatArrayOf(1.0f, 0.5f, 0.0f)
        for (yt in yTicks) {
            val gy = pB - yt * (pB - pT)
            canvas.drawLine(pL, gy, pR, gy, gridPaint)
            val lbl = String.format(Locale.US, "%.1f", yt)
            canvas.drawText(lbl, pL - 5f * d, gy + 3f * d, textPaint)
        }

        val pts = samples
        val n = pts.size
        if (n >= 2) {
            val dx = (pR - pL) / (n - 1).toFloat()
            textPaint.textAlign = Paint.Align.CENTER
            for (i in 0 until n) {
                val relStep = i - (n - 1)
                val gx = pL + i * dx
                canvas.drawLine(gx, pT, gx, pB, gridPaint)
                canvas.drawText(relStep.toString(), gx, pB + 12f * d, textPaint)
            }

            val specs = listOf(
                Triple("F8842", "F8842 (Branch)", 0xFFF59E0B.toInt()),
                Triple("F1023", "F1023 (Animal)", 0xFF38BDF8.toInt()),
                Triple("F3710", "F3710 (Motion)", 0xFF22C55E.toInt()),
                Triple("F4410", "F4410 (Audio)", 0xFF06B6D4.toInt()),
                Triple("F7730", "F7730 (Unknown)", 0xFFA855F7.toInt()),
            )

            for ((sIdx, spec) in specs.withIndex()) {
                val (code, legTitle, col) = spec
                curvePath.reset()
                var prevX = 0f
                var prevY = 0f
                for (i in 0 until n) {
                    val s = pts[i]
                    val v = when (sIdx) {
                        0 -> s.f8842Branching
                        1 -> s.f1023Animal
                        2 -> s.f3710Motion
                        3 -> s.f4410Acoustic
                        else -> s.f7730Unknown
                    }.coerceIn(0.02f, 0.98f)
                    val px = pL + i * dx
                    val py = pB - v * (pB - pT)
                    if (i == 0) {
                        curvePath.moveTo(px, py)
                    } else {
                        val cpx = (prevX + px) * 0.5f
                        curvePath.cubicTo(cpx, prevY, cpx, py, px, py)
                    }
                    prevX = px
                    prevY = py
                }

                val isHi = (highlightedFeature == code)
                linePaint.strokeWidth = (if (isHi) 4.4f else 2.8f) * d
                linePaint.color = (col and 0x00FFFFFF) or 0x34000000
                canvas.drawPath(curvePath, linePaint)

                linePaint.strokeWidth = (if (isHi) 2.3f else 1.6f) * d
                linePaint.color = col
                canvas.drawPath(curvePath, linePaint)

                dotPaint.color = col
                canvas.drawCircle(prevX, prevY, 2.5f * d, dotPaint)

                val ly = pT + 9f * d + sIdx * 15f * d
                val lx = pR + 8f * d
                linePaint.strokeWidth = 2.0f * d
                canvas.drawLine(lx, ly, lx + 10f * d, ly, linePaint)
                textPaint.textAlign = Paint.Align.LEFT
                textPaint.textSize = 7.9f * sp
                textPaint.color = if (isHi) 0xFFFFFFFF.toInt() else 0xFFCBD5E1.toInt()
                canvas.drawText(legTitle, lx + 13f * d, ly + 3f * d, textPaint)
            }
        }
    }
}

/**
 * Panel 6 Canvas: Frame-aware `Current Frame` & `Interpretive Feature Overlay` (honestly labeled simulated saliency).
 */
class SceneAndAttentionDualView(context: Context) : View(context) {
    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    @Suppress("DEPRECATION")
    private val sp = context.resources.displayMetrics.scaledDensity.coerceIn(d * 0.85f, d * 1.25f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF }
    private val rect = RectF()
    private val cellRect = RectF()
    private var activeFrame: GlyphstreamFrame? = null

    init {
        this.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        minimumHeight = (128 * d).roundToInt()
        this.contentDescription = "Live vision frame and measured Sobel/DoG saliency overlay."
    }

    fun updateFrame(frame: GlyphstreamFrame?) {
        activeFrame = frame
        val pv = GlyphstreamBus.latestVisionPreview
        val srcLbl = pv?.sourceLabel ?: "Awaiting Vision Capture"
        this.contentDescription = if (frame == null) {
            "Vision preview awaiting live Glyphstream frame."
        } else {
            "Live vision frame ${frame.frameId} from $srcLbl with measured 32x20 Sobel and DoG saliency field."
        }
        invalidate()
    }

    private fun thermalColorForSaliency(v01: Float): Int {
        val v = v01.coerceIn(0f, 1f)
        return when {
            v < 0.25f -> {
                val t = v / 0.25f
                Color.rgb(
                    (14 + 22 * t).roundToInt(),
                    (32 + 110 * t).roundToInt(),
                    (92 + 145 * t).roundToInt(),
                )
            }
            v < 0.55f -> {
                val t = (v - 0.25f) / 0.30f
                Color.rgb(
                    (36 + 18 * t).roundToInt(),
                    (142 + 78 * t).roundToInt(),
                    (237 - 135 * t).roundToInt(),
                )
            }
            v < 0.80f -> {
                val t = (v - 0.55f) / 0.25f
                Color.rgb(
                    (54 + 196 * t).roundToInt(),
                    (220 - 16 * t).roundToInt(),
                    (102 - 80 * t).roundToInt(),
                )
            }
            else -> {
                val t = (v - 0.80f) / 0.20f
                Color.rgb(
                    250,
                    (204 - 146 * t).roundToInt().coerceIn(28, 220),
                    (22 + 24 * t).roundToInt(),
                )
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 8f || h <= 8f) return

        val gap = 8f * d
        val barW = 28f * d
        val panelW = ((w - gap - barW) * 0.5f).coerceAtLeast(36f)
        val topY = 16f * d
        val botY = (h - 14f * d).coerceAtLeast(topY + 28f)
        val panelH = (botY - topY).coerceAtLeast(16f)

        val frame = activeFrame
        val fId = frame?.frameId ?: 0L
        val pv = GlyphstreamBus.latestVisionPreview

        textPaint.textSize = 8.4f * sp
        textPaint.color = 0xFFE2E8F0.toInt()
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("Live Vision Frame", 2f * d, 11f * d, textPaint)
        // Keep exact stage audit label "Interpretive Feature Overlay" / measured saliency caption
        canvas.drawText("Interpretive Feature Overlay (Sobel+DoG)", panelW + gap + 2f * d, 11f * d, textPaint)

        rect.set(0f, topY, panelW, botY)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0xFF0A1424.toInt()
        canvas.drawRoundRect(rect, 8f * d, 8f * d, paint)

        val rx0 = panelW + gap
        rect.set(rx0, topY, rx0 + panelW, botY)
        paint.color = 0xFF091634.toInt()
        canvas.drawRoundRect(rect, 8f * d, 8f * d, paint)

        if (pv != null && pv.width > 4 && pv.height > 4 && pv.argbPixels.size >= pv.width * pv.height) {
            // Left Pane: Render actual analyzed pixel grid (`40 x 25` crisp subsampled tiles from `160 x 100` live frame)
            val colsL = 40
            val rowsL = 25
            val cwL = panelW / colsL.toFloat()
            val chL = panelH / rowsL.toFloat()
            for (ry in 0 until rowsL) {
                val srcY = ((ry * pv.height) / rowsL).coerceIn(0, pv.height - 1)
                val y0 = topY + ry * chL
                for (rx in 0 until colsL) {
                    val srcX = ((rx * pv.width) / colsL).coerceIn(0, pv.width - 1)
                    paint.color = pv.argbPixels[srcY * pv.width + srcX] or -0x1000000
                    cellRect.set(rx * cwL, y0, (rx + 1) * cwL + 0.45f, y0 + chL + 0.45f)
                    canvas.drawRect(cellRect, paint)
                }
            }

            // Right Pane: Render actual measured `32 x 20` Sobel + DoG + Optical-Flow Saliency Grid
            val sCols = pv.saliencyCols.coerceAtLeast(1)
            val sRows = pv.saliencyRows.coerceAtLeast(1)
            if (pv.saliencyGrid01.size >= sCols * sRows) {
                val cwR = panelW / sCols.toFloat()
                val chR = panelH / sRows.toFloat()
                for (sy in 0 until sRows) {
                    val y0 = topY + sy * chR
                    for (sx in 0 until sCols) {
                        val sal = pv.saliencyGrid01[sy * sCols + sx]
                        paint.color = thermalColorForSaliency(sal)
                        cellRect.set(rx0 + sx * cwR, y0, rx0 + (sx + 1) * cwR + 0.45f, y0 + chR + 0.45f)
                        canvas.drawRect(cellRect, paint)
                    }
                }
            }
        } else {
            textPaint.textSize = 8.0f * sp
            textPaint.color = 0xFF94A3B8.toInt()
            canvas.drawText("Tap Vision Capture for live pixels", 8f * d, topY + panelH * 0.52f, textPaint)
            canvas.drawText("Awaiting live Sobel/DoG tensor", rx0 + 8f * d, topY + panelH * 0.52f, textPaint)
        }

        // Crisp subtle panel borders
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * d
        paint.color = 0xFF1E293B.toInt()
        rect.set(0f, topY, panelW, botY)
        canvas.drawRoundRect(rect, 8f * d, 8f * d, paint)
        rect.set(rx0, topY, rx0 + panelW, botY)
        canvas.drawRoundRect(rect, 8f * d, 8f * d, paint)
        paint.style = Paint.Style.FILL

        val srcTag = pv?.sourceLabel ?: "Live Bus"
        textPaint.textSize = 7.7f * sp
        textPaint.color = 0xFF94A3B8.toInt()
        val fTag = String.format(Locale.US, "Frame t = %03d • %s", fId, srcTag)
        canvas.drawText(fTag, 2f * d, h - 2f * d, textPaint)

        val cbL = rx0 + panelW + 6f * d
        val cbR = cbL + 7f * d
        rect.set(cbL, topY + 2f * d, cbR, botY - 2f * d)
        paint.shader = LinearGradient(
            0f,
            rect.top,
            0f,
            rect.bottom,
            intArrayOf(0xFFEF4444.toInt(), 0xFFFACC15.toInt(), 0xFF22C55E.toInt(), 0xFF38BDF8.toInt(), 0xFF1E3A8A.toInt()),
            floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(rect, 3f * d, 3f * d, paint)
        paint.shader = null
        textPaint.textSize = 7.4f * sp
        textPaint.color = 0xFFCBD5E1.toInt()
        canvas.drawText("High", cbR + 3f * d, topY + 9f * d, textPaint)
        canvas.drawText("Low", cbR + 3f * d, botY - 2f * d, textPaint)
    }
}

/**
 * Full-Screen `Glyphstream Latent Observatory` System View Overlay (`GD-0.2.1`).
 */
object GlyphstreamLatentObservatoryOverlay {
    const val OVERLAY_TAG = "senvia_glyphstream_latent_observatory_overlay"

    fun isOverlayOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        return content.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    fun closeIfOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        content.removeView(existing)
        return true
    }

    fun open(
        activity: Activity,
        initialTab: ObservatoryStageTab = ObservatoryStageTab.LATENT_FIELD,
        onSwitchToTriadicRgb: (() -> Unit)? = null,
        embeddedHost: ViewGroup? = null,
        onSwitchToTraceEmbedded: (() -> Unit)? = null,
    ) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val isEmbedded = embeddedHost != null
        val content = embeddedHost ?: activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (isEmbedded) {
            content.removeAllViews()
        } else {
            closeIfOpen(activity)
            GlyphstreamTraceConsoleOverlay.closeIfOpen(activity)
        }

        if (!isEmbedded) {
            activity.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            GlyphstreamTraceConsoleOverlay.closeIfOpen(activity)
        }

        GlyphstreamBus.ensureSeededOrSampled()

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val fontScaleFactor = (activity.resources.configuration.fontScale * com.senvia.workspace.config.SenviaPreferences.fontScale(activity)).coerceIn(0.80f, 1.55f)
        val monoTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(activity)
        val sansTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(activity)
        val uiHandler = Handler(Looper.getMainLooper())

        val previousRequestedOrientation = activity.requestedOrientation
        var orientationChangedByOverlay = false

        val dmOpen = activity.resources.displayMetrics
        val contentW = content.width.takeIf { it > 100 } ?: dmOpen.widthPixels
        val contentH = content.height.takeIf { it > 100 } ?: dmOpen.heightPixels
        val isLandscape = (contentW > contentH) ||
            (activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        var activeTab = initialTab
        var selectedFeature = "F8842"
        var activePipelineStage = 1
        var lastSampleReceivedMs = System.currentTimeMillis()
        var calibrationRequestInFlight = false
        var calibrationRequestSentAtMs = 0L

        val latentFieldView = LatentActivationFieldView(activity)
        val conceptGraphView = InferredConceptGraphView(activity)
        val timelineView = ActivationTimelineView(activity)
        val dualSceneView = SceneAndAttentionDualView(activity)

        val liveClockTv = TextView(activity).apply {
            typeface = monoTf
            textSize = 9.5f
            setTextColor(0xFF94A3B8.toInt())
        }
        val liveBadgeBtn = Button(activity).apply {
            typeface = sansTf
            textSize = 9.5f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((9 * d).roundToInt(), (3 * d).roundToInt(), (9 * d).roundToInt(), (3 * d).roundToInt())
        }
        val projBtn = Button(activity).apply {
            typeface = monoTf
            textSize = 9.2f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((9 * d).roundToInt(), (3 * d).roundToInt(), (9 * d).roundToInt(), (3 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0F172A.toInt(), 0xFF334155.toInt(), 7f * d, 1)
            setTextColor(0xFFE2E8F0.toInt())
        }
        val integrityPill = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF062118.toInt(), 0xFF10B981.toInt(), 8f * d, 1)
            setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
        }
        val integrityTitleTv = TextView(activity).apply {
            text = "SIMULATION INTEGRITY ACTIVE"
            typeface = monoTf
            textSize = 8.4f
            setTextColor(0xFF34D399.toInt())
        }
        integrityPill.addView(integrityTitleTv)
        integrityPill.addView(TextView(activity).apply {
            text = "Observe • Interpret • Explain • Never Assume"
            typeface = sansTf
            textSize = 7.6f
            setTextColor(0xFF94A3B8.toInt())
        })

        val featuresTableCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val gs1TextView = TextView(activity).apply {
            typeface = monoTf
            textSize = 10.0f
            setLineSpacing(1.5f * d, 1.05f)
            setTextColor(0xFFE2E8F0.toInt())
            setTextIsSelectable(true)
        }
        val humanDetailTv = TextView(activity).apply {
            typeface = sansTf
            textSize = 11.5f
            setLineSpacing(2.5f * d, 1.08f)
            setTextColor(0xFFE2E8F0.toInt())
        }

        val stageTabButtons = ArrayList<Pair<ObservatoryStageTab, LinearLayout>>()
        val pipelineStepRows = ArrayList<Pair<Int, LinearLayout>>()
        val stageBodyHost = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        var latestGs1ClipboardCache = ""
        var refreshObservatoryRef: (() -> Unit)? = null

        fun styleCard(bgArgb: Int = 0xFF0B1220.toInt(), strokeArgb: Int = 0xFF1E293B.toInt()): LinearLayout =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(bgArgb, strokeArgb, 12f * d, 1)
                setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (10 * d).roundToInt())
            }

        fun formatColoredGs1(rawGs1: String): SpannableStringBuilder {
            val sb = SpannableStringBuilder()
            for (ln in rawGs1.lines()) {
                val col = when {
                    ln == "GS/1" || ln == "@end" -> 0xFF94A3B8.toInt()
                    ln.startsWith("@integrity") -> when {
                        ln.contains("CONFLICT") || ln.contains("INVALID") -> 0xFFEF4444.toInt()
                        ln.contains("COMPLETE") -> 0xFF34D399.toInt()
                        else -> 0xFFF59E0B.toInt()
                    }
                    ln.startsWith("CONFLICT") -> 0xFFEF4444.toInt()
                    ln.startsWith("@") -> 0xFF94A3B8.toInt()
                    ln.startsWith("ENTITY") -> 0xFF38BDF8.toInt()
                    ln.startsWith("PROCESS") -> 0xFF22C55E.toInt()
                    ln.startsWith("RELATE") || ln.startsWith("SPATIAL") -> 0xFFA78BFA.toInt()
                    ln.startsWith("CONTEXT") -> 0xFF2DD4BF.toInt()
                    ln.startsWith("UNKNOWN") || ln.startsWith("NOTE") -> 0xFFC084FC.toInt()
                    else -> 0xFFE2E8F0.toInt()
                }
                GlyphstreamTraceColorizer.appendLineColored(sb, ln, col)
            }
            return sb
        }

        fun rebuildFeaturesRows(features: List<ObservatoryFeatureRow>) {
            featuresTableCol.removeAllViews()
            val hdr = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, (4 * d).roundToInt())
            }
            fun hdrCell(lbl: String, weight: Float): TextView = TextView(activity).apply {
                text = lbl
                typeface = sansTf
                textSize = 9.0f
                setTextColor(0xFF64748B.toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
            }
            hdr.addView(hdrCell("ID", 0.85f))
            hdr.addView(hdrCell("Activation", 0.90f))
            hdr.addView(hdrCell("Proposed Concept", 1.95f))
            hdr.addView(hdrCell("Status", 1.05f))
            featuresTableCol.addView(hdr)

            if (features.isEmpty()) {
                featuresTableCol.addView(TextView(activity).apply {
                    text = "Awaiting feature activations..."
                    typeface = sansTf
                    textSize = 9.6f
                    setTextColor(0xFF94A3B8.toInt())
                    setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
                })
                return
            }

            for (f in features) {
                val isSel = (f.featureCode == selectedFeature)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
                    if (isSel) {
                        background = SenviaUiChrome.roundedPanel(0xFF132038.toInt(), f.colorArgb, 7f * d, 1)
                    }
                    setOnClickListener {
                        selectedFeature = f.featureCode
                        latentFieldView.selectedFeatureCode = f.featureCode
                        timelineView.highlightedFeature = f.featureCode
                        rebuildFeaturesRows(features)
                    }
                }

                val idTv = TextView(activity).apply {
                    text = f.featureCode
                    typeface = monoTf
                    textSize = 9.8f
                    setTextColor(f.colorArgb)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
                }
                val actStr = String.format(Locale.US, "%.2f", f.activation)
                val actTv = TextView(activity).apply {
                    text = actStr
                    typeface = monoTf
                    textSize = 9.8f
                    setTextColor(0xFFE2E8F0.toInt())
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.90f)
                }
                val propTv = TextView(activity).apply {
                    text = f.proposedConcept
                    typeface = sansTf
                    textSize = 9.8f
                    setTextColor(0xFFCBD5E1.toInt())
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.95f)
                }
                val badgeCol = when (f.statusBadge) {
                    "Grounded" -> 0xFF22C55E.toInt()
                    "Provisional" -> 0xFFF59E0B.toInt()
                    else -> 0xFF94A3B8.toInt()
                }
                val badgeWrap = FrameLayout(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f)
                }
                val badgeTv = TextView(activity).apply {
                    text = f.statusBadge
                    typeface = sansTf
                    textSize = 8.6f
                    gravity = Gravity.CENTER
                    setPadding((7 * d).roundToInt(), (2 * d).roundToInt(), (7 * d).roundToInt(), (2 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel((badgeCol and 0x00FFFFFF) or 0x26000000, badgeCol, 6f * d, 1)
                    setTextColor(badgeCol)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    if (f.statusBadge == "Unknown") {
                        setOnClickListener {
                            val qMatch = GlyphstreamBus.latestUnrecognizedQueries.firstOrNull {
                                "F${it.featureId}" == f.featureCode || it.featureId == f.featureCode
                            }
                            GlyphstreamBus.onPromptUserForUnrecognizedPhenomenon?.invoke(activity, qMatch) {
                                refreshObservatoryRef?.invoke()
                            }
                        }
                    }
                }
                badgeWrap.addView(badgeTv)

                row.addView(idTv)
                row.addView(actTv)
                row.addView(propTv)
                row.addView(badgeWrap)
                featuresTableCol.addView(row)
            }
        }

        val latentCard = styleCard().apply {
            val hdrRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleCol.addView(TextView(activity).apply {
                text = "Latent Activation Field"
                typeface = sansTf
                textSize = 12.0f
                setTextColor(0xFFF8FAFC.toInt())
            })
            titleCol.addView(TextView(activity).apply {
                text = "2D projection (t-SNE/UMAP/PCA) of high-dimensional activations"
                typeface = sansTf
                textSize = 8.8f
                setTextColor(0xFF94A3B8.toInt())
            })
            hdrRow.addView(titleCol)
            hdrRow.addView(projBtn)
            addView(hdrRow)

            val panelH = (((if (isLandscape) 248 else 224) * d) * max(1f, fontScaleFactor * 0.96f)).roundToInt()
            latentFieldView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                panelH,
            ).apply { setMargins(0, (6 * d).roundToInt(), 0, 0) }
            addView(latentFieldView)
        }

        val featuresCard = styleCard().apply {
            addView(TextView(activity).apply {
                text = "Top Activated Features"
                typeface = sansTf
                textSize = 11.5f
                setTextColor(0xFFF8FAFC.toInt())
                setPadding(0, 0, 0, (5 * d).roundToInt())
            })
            addView(featuresTableCol)
        }

        val graphCard = styleCard().apply {
            addView(TextView(activity).apply {
                text = "Inferred Concept Graph"
                typeface = sansTf
                textSize = 11.5f
                setTextColor(0xFFF8FAFC.toInt())
                setPadding(0, 0, 0, (4 * d).roundToInt())
            })
            val gH = ((182 * d) * max(1f, fontScaleFactor * 0.96f)).roundToInt()
            conceptGraphView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                gH,
            )
            addView(conceptGraphView)
        }

        val gs1Card = styleCard().apply {
            val hdr = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, (6 * d).roundToInt())
            }
            hdr.addView(TextView(activity).apply {
                text = "Glyphstream Representation"
                typeface = sansTf
                textSize = 11.5f
                setTextColor(0xFFF8FAFC.toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val copyBtn = Button(activity).apply {
                text = "📋 Copy"
                typeface = sansTf
                textSize = 8.8f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((8 * d).roundToInt(), (3 * d).roundToInt(), (8 * d).roundToInt(), (3 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF0F172A.toInt(), 0xFF334155.toInt(), 6f * d, 1)
                setTextColor(0xFFCBD5E1.toInt())
                setOnClickListener {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (cm != null && latestGs1ClipboardCache.isNotBlank()) {
                        cm.setPrimaryClip(ClipData.newPlainText("Glyphstream GS/1", latestGs1ClipboardCache))
                        Toast.makeText(activity, "Copied GS/1 representation to clipboard", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            hdr.addView(copyBtn)
            addView(hdr)

            val codeBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF060A13.toInt(), 0xFF1E293B.toInt(), 8f * d, 1)
                setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            }
            codeBox.addView(gs1TextView)
            addView(codeBox)
        }

        val timelineCard = styleCard().apply {
            addView(TextView(activity).apply {
                text = "Activation Timeline (last 10 steps)"
                typeface = sansTf
                textSize = 11.0f
                setTextColor(0xFFF8FAFC.toInt())
                setPadding(0, 0, 0, (4 * d).roundToInt())
            })
            val tH = ((126 * d) * max(1f, fontScaleFactor * 0.96f)).roundToInt()
            timelineView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                tH,
            )
            addView(timelineView)
        }

        val dualSceneCard = styleCard().apply {
            val sH = ((134 * d) * max(1f, fontScaleFactor * 0.96f)).roundToInt()
            dualSceneView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                sH,
            )
            addView(dualSceneView)
        }

        val humanCard = styleCard().apply {
            addView(TextView(activity).apply {
                text = "Human Interpretation & Epistemic Calibration"
                typeface = sansTf
                textSize = 12.0f
                setTextColor(0xFFF8FAFC.toInt())
                setPadding(0, 0, 0, (6 * d).roundToInt())
            })
            addView(humanDetailTv)
        }

        // GE7: SenviaOS Glyphstream Explorer v0.1 Interactive Investigation Panel
        var explorerActiveStage: ExplorerInvestigationStage? = null
        var explorerLiveStatus = "Ready — tap Investigate to correlate direct camera cues with NOAA NWS weather & Grove axioms."
        val explorerStagePills = LinkedHashMap<ExplorerInvestigationStage, TextView>()

        val explorerStatusTv = TextView(activity).apply {
            typeface = monoTf
            textSize = 9.4f
            setTextColor(0xFF38BDF8.toInt())
            text = explorerLiveStatus
            setPadding(0, (4 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        val explorerDetailTv = TextView(activity).apply {
            typeface = monoTf
            textSize = 9.4f
            setTextColor(0xFFE2E8F0.toInt())
            setTextIsSelectable(true)
            background = SenviaUiChrome.roundedPanel(0xFF060A13.toInt(), 0xFF1E293B.toInt(), 8f * d, 1)
            setPadding((9 * d).roundToInt(), (8 * d).roundToInt(), (9 * d).roundToInt(), (8 * d).roundToInt())
        }

        fun refreshExplorerPanel() {
            val running = GlyphstreamExplorerEngine.isRunning()
            explorerStatusTv.text = explorerLiveStatus
            explorerStatusTv.setTextColor(if (running) 0xFFF59E0B.toInt() else 0xFF34D399.toInt())
            val rec = GlyphstreamExplorerEngine.latestRecord
            for ((stage, pill) in explorerStagePills) {
                val isCur = (explorerActiveStage == stage)
                val isDone = rec?.stagesCompleted?.contains(stage) == true
                val col = when {
                    isCur -> 0xFFF59E0B.toInt()
                    isDone -> 0xFF22C55E.toInt()
                    else -> 0xFF475569.toInt()
                }
                pill.background = SenviaUiChrome.roundedPanel((col and 0x00FFFFFF) or 0x20000000, col, 6f * d, 1)
                pill.setTextColor(if (isCur || isDone) 0xFFF8FAFC.toInt() else 0xFF94A3B8.toInt())
            }

            val candidates = GlyphstreamExplorerEngine.curiosityCandidates()
            val priors = GlyphstreamExperienceRepository.conceptPriorsSnapshot()
            val totalSaved = GlyphstreamExperienceRepository.totalPersistedCount()
            explorerDetailTv.text = buildString {
                if (rec == null) {
                    val direct = GlyphstreamWeatherEvidenceCorrelator.extractDirectCameraWeather(GlyphstreamBus.latestVisionPreview)
                    appendLine("=== GLYPHSTREAM EXPLORER v0.1 (${GlyphstreamExplorerEngine.VERSION}) ===")
                    appendLine("Current Camera Frame Cue: ${direct.summary}")
                    appendLine("Experience Memory Records Saved: $totalSaved")
                    appendLine()
                    appendLine("--- Ranked Curiosity Queue (U * R * InfoGain) ---")
                    for ((i, c) in candidates.withIndex()) {
                        appendLine(String.format(Locale.US, " %d. [P=%.2f] %s", i + 1, c.priority01, c.question))
                        appendLine("    Why: ${c.rationale}")
                    }
                    appendLine()
                    append("Tap '🌦 Investigate Weather vs Camera' above to execute Observe -> Hypothesize -> Research -> Test -> Evaluate -> Remember.")
                } else {
                    appendLine("=== INVESTIGATION #${rec.investigationId} (${rec.timestampUtcIso}) ===")
                    appendLine("Question: ${rec.question}")
                    appendLine(String.format(Locale.US, "Coordinates: %.4f, %.4f • Priority: %.2f • Stages: %d/6", rec.latDeg, rec.lonDeg, rec.curiosityPriority01, rec.stagesCompleted.size))
                    appendLine()
                    appendLine("[1. DIRECT OBSERVATION (PRIMARY)]")
                    appendLine("  • ${rec.outcome.directObservationSummary}")
                    appendLine()
                    appendLine("[2. HYPOTHESES]")
                    for (h in rec.hypotheses) {
                        appendLine(String.format(Locale.US, "  • %s (prior=%.0f%%): %s", h.id, h.priorConfidence * 100f, h.statement))
                    }
                    appendLine()
                    appendLine("[3. RESEARCH EVIDENCE (${rec.evidenceItems.size} items)]")
                    for (ev in rec.evidenceItems) {
                        val tag = if (ev.isDirectObservation) "DIRECT" else ev.sourceKind
                        appendLine(String.format(Locale.US, "  • [%s | rel=%.0f%%] %s", tag, ev.reliability01 * 100f, ev.claim))
                    }
                    appendLine()
                    appendLine("[4-5. CORRELATION VERDICT: ${rec.outcome.agreementStatus.label} (${(rec.outcome.agreementScore01 * 100f).roundToInt()}%)]")
                    appendLine("  Conclusion: ${rec.outcome.conclusion}")
                    appendLine("  Rule: ${rec.outcome.preserveDirectDiscrepancyNote}")
                    if (rec.outcome.discrepancies.isNotEmpty()) {
                        appendLine("  Discrepancies Preserved:")
                        for (disc in rec.outcome.discrepancies) {
                            appendLine("   ! $disc")
                        }
                    }
                    appendLine()
                    appendLine("[6. EXPERIENCE MEMORY ($totalSaved persisted records)]")
                    if (priors.isNotEmpty()) {
                        appendLine("  Priors: " + priors.entries.joinToString(" | ") { "${it.key}=${String.format(Locale.US, "%.2f", it.value)}" })
                    }
                    appendLine("  Top Curiosity Next: ${candidates.firstOrNull()?.question ?: "--"}")
                }
            }
        }

        val explorerCard = styleCard(0xFF07111F.toInt(), 0xFF1D4ED8.toInt()).apply {
            addView(TextView(activity).apply {
                text = "GLYPHSTREAM EXPLORER v0.1 (${GlyphstreamExplorerEngine.VERSION}) // EPISTEMIC INVESTIGATION"
                typeface = sansTf
                textSize = 11.8f
                setTextColor(0xFFFACC15.toInt())
                setPadding(0, 0, 0, (4 * d).roundToInt())
            })
            val stageScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val stageRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (st in ExplorerInvestigationStage.values()) {
                val sp = TextView(activity).apply {
                    text = "${st.stepNum}. ${st.title}"
                    typeface = monoTf
                    textSize = 8.6f
                    setPadding((7 * d).roundToInt(), (4 * d).roundToInt(), (7 * d).roundToInt(), (4 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(0xFF0F172A.toInt(), 0xFF475569.toInt(), 6f * d, 1)
                    setTextColor(0xFF94A3B8.toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = (4 * d).roundToInt() }
                }
                explorerStagePills[st] = sp
                stageRow.addView(sp)
            }
            stageScroll.addView(stageRow)
            addView(stageScroll)

            val expBtnRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (7 * d).roundToInt(), 0, (2 * d).roundToInt())
            }
            fun expBtn(lbl: String, stroke: Int, fill: Int, onClick: () -> Unit): Button = Button(activity).apply {
                text = lbl
                typeface = sansTf
                textSize = 9.4f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
                setTextColor(0xFFF8FAFC.toInt())
                background = SenviaUiChrome.roundedPanel(fill, stroke, 8f * d, 1)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = (5 * d).roundToInt() }
                setOnClickListener { onClick() }
            }
            expBtnRow.addView(expBtn("🌦 Investigate Weather vs Camera", 0xFF22C55E.toInt(), 0xFF0B2E1E.toInt()) {
                if (GlyphstreamExplorerEngine.isRunning()) {
                    Toast.makeText(activity, "Investigation already running...", Toast.LENGTH_SHORT).show()
                    return@expBtn
                }
                explorerLiveStatus = "Capturing visual frame & launching 6-stage epistemic investigation..."
                refreshExplorerPanel()
                runCatching { GlyphstreamBus.onRequestVisionCapture?.invoke() }
                val topQ = GlyphstreamExplorerEngine.curiosityCandidates().firstOrNull()?.question
                    ?: "What is the weather outside, and does the camera observation agree?"
                GlyphstreamExplorerEngine.runWeatherAgreementInvestigationAsync(
                    customQuestion = topQ,
                    onProgress = { stage, msg ->
                        SenviaSafeUi.runOnUiIfAlive(activity, "GlyphstreamExplorer#progress") {
                            explorerActiveStage = stage
                            explorerLiveStatus = "[${stage.stepNum}/6 ${stage.title}] $msg"
                            refreshExplorerPanel()
                        }
                    },
                    onComplete = { rec ->
                        SenviaSafeUi.runOnUiIfAlive(activity, "GlyphstreamExplorer#done") {
                            explorerActiveStage = null
                            explorerLiveStatus = "Complete: ${rec.outcome.agreementStatus.label} (${rec.timestampUtcIso})"
                            refreshExplorerPanel()
                        }
                    },
                )
            })
            expBtnRow.addView(expBtn("📷 Capture Camera Cue", 0xFF38BDF8.toInt(), 0xFF0E233A.toInt()) {
                val msg = runCatching { GlyphstreamBus.onRequestVisionCapture?.invoke() }.getOrNull() ?: "Vision capture refreshed"
                explorerLiveStatus = msg
                refreshExplorerPanel()
            })
            expBtnRow.addView(expBtn("🧭 Refresh Queue", 0xFFF59E0B.toInt(), 0xFF291D0A.toInt()) {
                explorerLiveStatus = "Curiosity queue re-scored by U * R * InfoGain"
                refreshExplorerPanel()
            })
            addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(expBtnRow)
            })
            addView(explorerStatusTv)
            addView(explorerDetailTv)
        }

        fun detachFromParent(v: View) {
            (v.parent as? ViewGroup)?.removeView(v)
        }

        fun mountStageLayout() {
            stageBodyHost.removeAllViews()
            for (c in listOf(latentCard, featuresCard, graphCard, gs1Card, timelineCard, dualSceneCard, humanCard, explorerCard)) {
                detachFromParent(c)
            }
            val gap = (8 * d).roundToInt()

            when (activeTab) {
                ObservatoryStageTab.LATENT_FIELD -> {
                    val master = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    if (isLandscape) {
                        val topGrid = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                        latentCard.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                            setMargins(0, 0, gap, 0)
                        }
                        val midCol = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f).apply {
                                setMargins(0, 0, gap, 0)
                            }
                        }
                        featuresCard.layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { setMargins(0, 0, 0, gap) }
                        graphCard.layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        midCol.addView(featuresCard)
                        midCol.addView(graphCard)

                        gs1Card.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f)
                        topGrid.addView(latentCard)
                        topGrid.addView(midCol)
                        topGrid.addView(gs1Card)
                        master.addView(topGrid)

                        val botRow = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { setMargins(0, gap, 0, 0) }
                        }
                        timelineCard.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.45f).apply {
                            setMargins(0, 0, gap, 0)
                        }
                        dualSceneCard.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
                        botRow.addView(timelineCard)
                        botRow.addView(dualSceneCard)
                        master.addView(botRow)
                    } else {
                        for (c in listOf(latentCard, featuresCard, graphCard, gs1Card, timelineCard, dualSceneCard)) {
                            c.layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { setMargins(0, 0, 0, gap) }
                            master.addView(c)
                        }
                    }
                    stageBodyHost.addView(master)
                }

                ObservatoryStageTab.CONCEPT_GRAPH -> {
                    val wrap = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    graphCard.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { setMargins(0, 0, 0, gap) }
                    featuresCard.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    wrap.addView(graphCard)
                    wrap.addView(featuresCard)
                    stageBodyHost.addView(wrap)
                }

                ObservatoryStageTab.GLYPHSTREAM_VIEW -> {
                    val wrap = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    gs1Card.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { setMargins(0, 0, 0, gap) }
                    timelineCard.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    wrap.addView(gs1Card)
                    wrap.addView(timelineCard)
                    stageBodyHost.addView(wrap)
                }

                ObservatoryStageTab.HUMAN_INTERPRETATION -> {
                    val wrap = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    humanCard.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { setMargins(0, 0, 0, gap) }
                    dualSceneCard.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    wrap.addView(humanCard)
                    wrap.addView(dualSceneCard)
                    stageBodyHost.addView(wrap)
                }

                ObservatoryStageTab.EXPLORER_V01 -> {
                    val wrap = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    explorerCard.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    wrap.addView(explorerCard)
                    stageBodyHost.addView(wrap)
                }
            }
        }

        val localFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val utcIsoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        fun refreshObservatoryData() {
            val frame = GlyphstreamBus.latestFrame()
            val features = GlyphstreamBus.latestObservatoryFeatures()
            val timeline = GlyphstreamBus.recentTimelineSamples(10)

            val nowDate = Date(frame?.timestampMs ?: System.currentTimeMillis())
            val uiTime = localFormatter.format(nowDate)
            val isoTime = utcIsoFormatter.format(nowDate)
            val pvLbl = GlyphstreamBus.latestVisionPreview?.sourceLabel ?: (frame?.sourceHeaderLabel() ?: "Sanctuary Live")
            liveClockTv.text = "$uiTime   •   Source: $pvLbl"

            val intState = integrityUiState(frame)
            integrityTitleTv.text = intState.title
            integrityTitleTv.setTextColor(intState.textArgb)
            integrityPill.background = SenviaUiChrome.roundedPanel(intState.fillArgb, intState.strokeArgb, 8f * d, 1)

            val paused = GlyphstreamBus.livePaused
            liveBadgeBtn.text = if (paused) "● Paused" else "● Live"
            val badgeCol = if (paused) 0xFFF59E0B.toInt() else 0xFF22C55E.toInt()
            liveBadgeBtn.background = SenviaUiChrome.roundedPanel((badgeCol and 0x00FFFFFF) or 0x26000000, badgeCol, 99f * d, 1)
            liveBadgeBtn.setTextColor(badgeCol)

            val projName = latentFieldView.projectionMode.label
            projBtn.text = "Projection: $projName ▾"

            latentFieldView.selectedFeatureCode = selectedFeature
            latentFieldView.updateFeatures(features)
            timelineView.highlightedFeature = selectedFeature
            timelineView.updateTimeline(timeline)
            conceptGraphView.updateFrame(frame)
            dualSceneView.updateFrame(frame)
            rebuildFeaturesRows(features)
            refreshExplorerPanel()

            if (frame != null) {
                val rawGs1 = frame.toObservatoryGs1Text(isoTime)
                latestGs1ClipboardCache = rawGs1
                gs1TextView.text = formatColoredGs1(rawGs1)

                val calLine = frame.calibration?.summary ?: "Awaiting live Sanctuary Grove comparison"
                val glyphPreview = frame.toGlyphView()
                val ledgerBlock = if (frame.evidenceLedger.records.isNotEmpty() || frame.evidenceLedger.acousticConflicts.isNotEmpty()) {
                    "\n\nEvidence Ledger (${frame.evidenceLedger.records.size} relations):\n" + frame.evidenceLedger.exportAuditReport()
                } else {
                    ""
                }
                humanDetailTv.text = frame.toHumanView() +
                    "\n\nCalibration Verdict:\n  " + calLine +
                    "\n\nSymbolic Glyph Lattice:\n" + glyphPreview +
                    ledgerBlock
            } else {
                latestGs1ClipboardCache = ""
                gs1TextView.text = "NO GLYPHSTREAM FRAME — AWAITING OBSERVATIONS"
                humanDetailTv.text = "No Glyphstream frame decoded yet."
            }

            for ((tab, card) in stageTabButtons) {
                val sel = (tab == activeTab)
                card.background = SenviaUiChrome.roundedPanel(
                    fillColor = if (sel) 0xFF10203B.toInt() else 0xFF0A101D.toInt(),
                    strokeColor = if (sel) 0xFF38BDF8.toInt() else 0xFF1E293B.toInt(),
                    radiusPx = 10f * d,
                    strokeWidthPx = if (sel) 2 else 1,
                )
            }
            for ((stepNum, row) in pipelineStepRows) {
                val sel = (stepNum == activePipelineStage)
                row.background = SenviaUiChrome.roundedPanel(
                    fillColor = if (sel) 0xFF132340.toInt() else Color.TRANSPARENT,
                    strokeColor = if (sel) 0xFF38BDF8.toInt() else Color.TRANSPARENT,
                    radiusPx = 8f * d,
                    strokeWidthPx = 1,
                )
            }
        }
        refreshObservatoryRef = { refreshObservatoryData() }

        latentFieldView.onFeatureSelected = { code ->
            selectedFeature = code
            refreshObservatoryData()
        }
        projBtn.setOnClickListener {
            latentFieldView.projectionMode = latentFieldView.projectionMode.next()
            refreshObservatoryData()
        }
        liveBadgeBtn.setOnClickListener {
            GlyphstreamBus.livePaused = !GlyphstreamBus.livePaused
            refreshObservatoryData()
        }

        val busListener = GlyphstreamBus.FrameListener {
            calibrationRequestInFlight = false
            lastSampleReceivedMs = System.currentTimeMillis()
            if (GlyphstreamBus.livePaused) {
                return@FrameListener
            }
            SenviaSafeUi.runOnUiIfAlive(activity, "GlyphstreamObservatory#frame") {
                refreshObservatoryData()
            }
        }
        GlyphstreamBus.addListener(busListener)

        fun requestCalibrationStepSafely(nowMs: Long) {
            if (calibrationRequestInFlight && (nowMs - calibrationRequestSentAtMs) < 1800L) return
            val callback = GlyphstreamBus.onRequestCalibrationStep ?: return
            calibrationRequestInFlight = true
            calibrationRequestSentAtMs = nowMs
            runCatching { callback.invoke() }.onFailure { calibrationRequestInFlight = false }
        }

        val overlayRoot = object : FrameLayout(activity) {
            private val ticker = object : Runnable {
                override fun run() {
                    if (!isAttachedToWindow) return
                    val now = System.currentTimeMillis()
                    if (!GlyphstreamBus.livePaused && (now - lastSampleReceivedMs) >= 560L) {
                        requestCalibrationStepSafely(now)
                    }
                    uiHandler.postDelayed(this, 600L)
                }
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                uiHandler.postDelayed(ticker, 600L)
            }

            override fun onDetachedFromWindow() {
                uiHandler.removeCallbacks(ticker)
                GlyphstreamBus.removeListener(busListener)
                if (orientationChangedByOverlay && SenviaSafeUi.isActivityAlive(activity)) {
                    runCatching { activity.requestedOrientation = previousRequestedOrientation }
                }
                super.onDetachedFromWindow()
            }
        }.apply {
            tag = OVERLAY_TAG
            setBackgroundColor(0xFF040812.toInt())
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    closeIfOpen(activity)
                    true
                } else {
                    false
                }
            }
        }

        val outerScroll = ScrollView(activity).apply {
            isFillViewport = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val statusBarPx = if (isEmbedded) 0 else (
            activity.resources.getIdentifier("status_bar_height", "dimen", "android")
                .takeIf { it > 0 }
                ?.let { activity.resources.getDimensionPixelSize(it) }
                ?: (36 * d).roundToInt()
            )
        val topPadPx = if (isEmbedded) (6 * d).roundToInt() else max(statusBarPx + (10 * d).roundToInt(), (44 * d).roundToInt())
        val botPadPx = (14 * d).roundToInt()
        val sidePadPx = (10 * d).roundToInt()
        val pageCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sidePadPx, topPadPx, sidePadPx, botPadPx)
            if (!isEmbedded) {
                @Suppress("DEPRECATION")
                setOnApplyWindowInsetsListener { v, insets ->
                    val insetTop = max(insets.systemWindowInsetTop, statusBarPx) + (10 * d).roundToInt()
                    val insetBot = max(insets.systemWindowInsetBottom, botPadPx)
                    v.setPadding(sidePadPx, insetTop, sidePadPx, insetBot)
                    insets
                }
            }
        }

        // Top Observatory Header Bar
        val headerCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF080F1E.toInt(), 0xFF1E293B.toInt(), 12f * d, 1)
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
        }
        val topHeaderRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val emblemTv = TextView(activity).apply {
            text = "◉"
            typeface = sansTf
            textSize = 18f
            setTextColor(0xFF818CF8.toInt())
            setPadding(0, 0, (8 * d).roundToInt(), 0)
        }
        val titleStack = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleStack.addView(TextView(activity).apply {
            text = "SenviaOS  •  Glyphstream Latent Observatory"
            typeface = sansTf
            textSize = 13.5f
            setTextColor(0xFFF8FAFC.toInt())
        })
        titleStack.addView(TextView(activity).apply {
            text = "From latent state to understanding — with integrity."
            typeface = sansTf
            textSize = 9.4f
            setTextColor(0xFF94A3B8.toInt())
        })
        topHeaderRow.addView(emblemTv)
        topHeaderRow.addView(titleStack)

        if (isLandscape) {
            topHeaderRow.addView(integrityPill)
        }
        headerCard.addView(topHeaderRow)

        val subHeaderScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * d).roundToInt(), 0, 0)
        }
        val subHeaderRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        subHeaderRow.addView(TextView(activity).apply {
            val aiNow = GlyphstreamBus.latestAiModelState
            val domLbl = when (GlyphstreamBus.analysisDomainMode) {
                "AI_MODEL" -> "AI Model [${aiNow.phase}: ${aiNow.providerLabel}/${aiNow.modelId.ifBlank { "standby" }} • RAG ${aiNow.ragAxiomHits}]"
                "SIMULATION" -> "Simulation Bus"
                else -> "Reality Spectral+Vision"
            }
            text = "Sentia $domLbl + Grove + Ear + ARK-64   ${GlyphstreamDecoder.VERSION}   "
            typeface = monoTf
            textSize = 9.2f
            setTextColor(0xFFCBD5E1.toInt())
        })
        subHeaderRow.addView(liveBadgeBtn)
        subHeaderRow.addView(TextView(activity).apply { text = "   "; textSize = 9f })
        subHeaderRow.addView(liveClockTv)

        fun headerActionBtn(label: String, strokeCol: Int, textCol: Int, onClick: () -> Unit): Button =
            Button(activity).apply {
                text = label
                typeface = sansTf
                textSize = 9.2f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((9 * d).roundToInt(), (4 * d).roundToInt(), (9 * d).roundToInt(), (4 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF0F172A.toInt(), strokeCol, 8f * d, 1)
                setTextColor(textCol)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins((5 * d).roundToInt(), 0, 0, 0) }
                setOnClickListener { onClick() }
            }

        subHeaderRow.addView(
            headerActionBtn(
                label = "📷 Vision Capture",
                strokeCol = 0xFF38BDF8.toInt(),
                textCol = 0xFFBAE6FD.toInt(),
            ) {
                val msg = GlyphstreamBus.onRequestVisionCapture?.invoke()
                    ?: "AlpheuVision sampled live scene"
                refreshObservatoryData()
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            }
        )
        subHeaderRow.addView(
            headerActionBtn(
                label = "🔐 Seal ARK-64",
                strokeCol = 0xFFA855F7.toInt(),
                textCol = 0xFFE9D5FF.toInt(),
            ) {
                val msg = GlyphstreamBus.onSealLatestFrameToArk64?.invoke(activity)
                    ?: "ARK-64 Glyphstream bridge unavailable"
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            }
        )
        subHeaderRow.addView(
            headerActionBtn(
                label = "📂 Load ARK-64",
                strokeCol = 0xFF14B8A6.toInt(),
                textCol = 0xFF99F6E4.toInt(),
            ) {
                val msg = GlyphstreamBus.onLoadLatestArk64Frame?.invoke(activity)
                    ?: "No saved ARK-64 GS/1 frame found yet"
                refreshObservatoryData()
                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
            }
        )
        subHeaderRow.addView(
            headerActionBtn(
                label = "📊 Soak Log",
                strokeCol = 0xFF10B981.toInt(),
                textCol = 0xFFA7F3D0.toInt(),
            ) {
                val msg = GlyphstreamBus.onExportSoakTelemetry?.invoke(activity)
                    ?: "GroveSelfObserver soak telemetry unavailable"
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            }
        )
        subHeaderRow.addView(
            headerActionBtn(
                label = "senvia:trace> CLI",
                strokeCol = 0xFF22C55E.toInt(),
                textCol = 0xFF86EFAC.toInt(),
            ) {
                if (onSwitchToTraceEmbedded != null) {
                    onSwitchToTraceEmbedded.invoke()
                } else {
                    closeIfOpen(activity)
                    GlyphstreamTraceConsoleOverlay.open(activity)
                }
            }
        )
        subHeaderRow.addView(
            headerActionBtn(
                label = "❓ Identify Unknown",
                strokeCol = 0xFFF43F5E.toInt(),
                textCol = 0xFFFECDD3.toInt(),
            ) {
                val latestQ = GlyphstreamBus.latestUnrecognizedQueries.firstOrNull()
                val cb = GlyphstreamBus.onPromptUserForUnrecognizedPhenomenon
                if (cb != null) {
                    cb.invoke(activity, latestQ) {
                        refreshObservatoryData()
                    }
                } else {
                    Toast.makeText(activity, "Open Sentia WebUI to teach & grow structural DB", Toast.LENGTH_SHORT).show()
                }
            }
        )
        subHeaderRow.addView(
            headerActionBtn(
                label = "⇄ Triadic RGB",
                strokeCol = 0xFFF59E0B.toInt(),
                textCol = 0xFFFDE68A.toInt(),
            ) {
                onSwitchToTriadicRgb?.invoke()
                closeIfOpen(activity)
            }
        )
        if (!isEmbedded) {
            subHeaderRow.addView(
                headerActionBtn(
                    label = "× Close",
                    strokeCol = 0xFF64748B.toInt(),
                    textCol = 0xFFE2E8F0.toInt(),
                ) {
                    closeIfOpen(activity)
                }
            )
        }
        subHeaderScroll.addView(subHeaderRow)
        headerCard.addView(subHeaderScroll)
        if (!isLandscape) {
            integrityPill.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, (6 * d).roundToInt(), 0, 0) }
            headerCard.addView(integrityPill)
        }
        pageCol.addView(headerCard)

        val tabScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        val tabRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        for (tab in ObservatoryStageTab.values()) {
            val tCard = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (12 * d).roundToInt(), (7 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0) }
                setOnClickListener {
                    activeTab = tab
                    activePipelineStage = when (tab) {
                        ObservatoryStageTab.LATENT_FIELD -> 1
                        ObservatoryStageTab.CONCEPT_GRAPH -> 4
                        ObservatoryStageTab.GLYPHSTREAM_VIEW -> 5
                        ObservatoryStageTab.HUMAN_INTERPRETATION -> 6
                        ObservatoryStageTab.EXPLORER_V01 -> 6
                    }
                    mountStageLayout()
                    refreshObservatoryData()
                }
            }
            val numBadge = TextView(activity).apply {
                text = tab.indexNum.toString()
                typeface = monoTf
                textSize = 9.5f
                gravity = Gravity.CENTER
                setPadding((6 * d).roundToInt(), (2 * d).roundToInt(), (6 * d).roundToInt(), (2 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF1D4ED8.toInt(), 0xFF60A5FA.toInt(), 5f * d, 1)
                setTextColor(0xFFFFFFFF.toInt())
            }
            val txtCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((8 * d).roundToInt(), 0, 0, 0)
            }
            txtCol.addView(TextView(activity).apply {
                text = tab.title
                typeface = sansTf
                textSize = 10.5f
                setTextColor(0xFFF8FAFC.toInt())
            })
            txtCol.addView(TextView(activity).apply {
                text = tab.subtitle
                typeface = sansTf
                textSize = 8.2f
                setTextColor(0xFF94A3B8.toInt())
            })
            tCard.addView(numBadge)
            tCard.addView(txtCol)
            stageTabButtons.add(Pair(tab, tCard))
            tabRow.addView(tCard)
        }
        tabScroll.addView(tabRow)
        pageCol.addView(tabScroll)

        val pipelineSteps = listOf(
            Triple(1, "Latent State", "Raw activations from the model"),
            Triple(2, "Feature Extraction", "Sparse features (SAE / probes)"),
            Triple(3, "Concept Mapping", "Grounded concepts with confidence"),
            Triple(4, "Relation Building", "Entities, actions, spatial & temporal"),
            Triple(5, "Glyphstream", "Structured representation"),
            Triple(6, "Human Interpretation", "Plain-language explanation"),
        )

        fun buildPipelineRail(vertical: Boolean): View {
            val rail = LinearLayout(activity).apply {
                orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                background = SenviaUiChrome.roundedPanel(0xFF080E1C.toInt(), 0xFF1E293B.toInt(), 12f * d, 1)
                setPadding((8 * d).roundToInt(), (8 * d).roundToInt(), (8 * d).roundToInt(), (8 * d).roundToInt())
            }
            for ((num, stTitle, stSub) in pipelineSteps) {
                val item = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((6 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())
                    setOnClickListener {
                        activePipelineStage = num
                        activeTab = when (num) {
                            1, 2, 3 -> ObservatoryStageTab.LATENT_FIELD
                            4 -> ObservatoryStageTab.CONCEPT_GRAPH
                            5 -> ObservatoryStageTab.GLYPHSTREAM_VIEW
                            else -> ObservatoryStageTab.HUMAN_INTERPRETATION
                        }
                        mountStageLayout()
                        refreshObservatoryData()
                    }
                }
                item.addView(TextView(activity).apply {
                    text = num.toString()
                    typeface = monoTf
                    textSize = 9.0f
                    gravity = Gravity.CENTER
                    setPadding((6 * d).roundToInt(), (2 * d).roundToInt(), (6 * d).roundToInt(), (2 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(0xFF0F172A.toInt(), 0xFF38BDF8.toInt(), 99f * d, 1)
                    setTextColor(0xFFBAE6FD.toInt())
                })
                val c = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((7 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
                }
                c.addView(TextView(activity).apply {
                    text = stTitle
                    typeface = sansTf
                    textSize = 9.6f
                    setTextColor(0xFFE2E8F0.toInt())
                })
                if (vertical) {
                    c.addView(TextView(activity).apply {
                        text = stSub
                        typeface = sansTf
                        textSize = 7.8f
                        setTextColor(0xFF64748B.toInt())
                    })
                }
                item.addView(c)
                pipelineStepRows.add(Pair(num, item))
                rail.addView(item)
            }
            if (vertical) {
                rail.addView(TextView(activity).apply {
                    text = "\nDifferent layers.\nSame truth.\nMore clarity."
                    typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                    textSize = 9.2f
                    setTextColor(0xFF94A3B8.toInt())
                    setPadding((6 * d).roundToInt(), (8 * d).roundToInt(), 0, 0)
                })
            }
            return if (vertical) {
                rail
            } else {
                HorizontalScrollView(activity).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding(0, 0, 0, (6 * d).roundToInt())
                    addView(rail)
                }
            }
        }

        if (isLandscape) {
            val midRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val leftRail = buildPipelineRail(vertical = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    (156 * d).roundToInt(),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 0, (8 * d).roundToInt(), 0) }
            }
            stageBodyHost.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            midRow.addView(leftRail)
            midRow.addView(stageBodyHost)
            pageCol.addView(midRow)
        } else {
            pageCol.addView(buildPipelineRail(vertical = false))
            pageCol.addView(stageBodyHost)
        }

        val guideContainer = styleCard(0xFF070D19.toInt(), 0xFF1E293B.toInt()).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, (8 * d).roundToInt(), 0, 0) }
        }
        guideContainer.addView(TextView(activity).apply {
            text = "How to Read This Visualization"
            typeface = sansTf
            textSize = 11.5f
            setTextColor(0xFFF8FAFC.toInt())
            setPadding(0, 0, 0, (6 * d).roundToInt())
        })
        val guideScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
        }
        val guideRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val guideSpecs = listOf(
            arrayOf("1", "Start with the Latent Field", "Clusters show patterns in internal state. Colors indicate activation strength.", "These are not concepts yet — just structure in the activations.", "#38BDF8"),
            arrayOf("2", "Check the Features", "Each feature is a discovered pattern. Status shows our current level of grounding.", "Some features are well understood; others stay provisional or unknown.", "#22C55E"),
            arrayOf("3", "Explore the Concept Graph", "Nodes show frame-present concepts. Arrows show verified, spatial, or co-occurring links.", "Only concepts and relations present in the active frame are drawn.", "#A855F7"),
            arrayOf("4", "Read the Glyphstream Output", "A structured, UTC-timestamped GS/1 record preserving meaning and provenance.", "Glyphstream keeps both what we know and what we do not know.", "#FB7185"),
            arrayOf("5", "See the Human Interpretation", "A plain-language summary for people that distinguishes co-occurrence from emission.", "This is a helpful translation, not a claim of absolute truth.", "#F59E0B"),
        )
        for (gs in guideSpecs) {
            val accent = Color.parseColor(gs[4])
            val gCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF0B1324.toInt(), 0xFF1E293B.toInt(), 10f * d, 1)
                setPadding((9 * d).roundToInt(), (8 * d).roundToInt(), (9 * d).roundToInt(), (8 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(
                    (206 * d).roundToInt(),
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 0, (6 * d).roundToInt(), 0) }
            }
            gCard.addView(TextView(activity).apply {
                val stepNo = gs[0]
                val stepTitle = gs[1]
                text = "$stepNo  $stepTitle"
                typeface = sansTf
                textSize = 10.0f
                setTextColor(accent)
            })
            gCard.addView(TextView(activity).apply {
                text = gs[2]
                typeface = sansTf
                textSize = 8.4f
                setTextColor(0xFF94A3B8.toInt())
                setPadding(0, (3 * d).roundToInt(), 0, (5 * d).roundToInt())
            })
            val meanBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SenviaUiChrome.roundedPanel((accent and 0x00FFFFFF) or 0x16000000, (accent and 0x00FFFFFF) or 0x55000000, 7f * d, 1)
                setPadding((7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt())
            }
            meanBox.addView(TextView(activity).apply {
                text = "What this means:"
                typeface = sansTf
                textSize = 8.2f
                setTextColor(accent)
            })
            meanBox.addView(TextView(activity).apply {
                text = gs[3]
                typeface = sansTf
                textSize = 8.2f
                setTextColor(0xFFE2E8F0.toInt())
            })
            gCard.addView(meanBox)
            guideRow.addView(gCard)
        }
        guideScroll.addView(guideRow)
        guideContainer.addView(guideScroll)

        val footerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * d).roundToInt(), 0, 0)
        }
        footerRow.addView(TextView(activity).apply {
            text = "SenviaOS   Human-AI understanding, by design."
            typeface = sansTf
            textSize = 8.8f
            setTextColor(0xFF94A3B8.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        footerRow.addView(TextView(activity).apply {
            text = "\"Interpretation is a bridge, not a replacement for reality.\" — Senvia Principle"
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            textSize = 8.6f
            setTextColor(0xFF34D399.toInt())
        })
        guideContainer.addView(footerRow)
        pageCol.addView(guideContainer)

        outerScroll.addView(pageCol)
        overlayRoot.addView(outerScroll)
        SenviaPreferences.applyGlobalTypography(overlayRoot, activity, forceTraversal = true)
        content.addView(overlayRoot)
        if (!isEmbedded) overlayRoot.requestFocus()

        mountStageLayout()
        refreshObservatoryData()
    }
}
