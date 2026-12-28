package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import com.senvia.workspace.config.SenviaPreferences
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Dependency-free native Android Canvas renderer for `locus_figures.svg_payload`
 * (Euclid geometric constructions, Archimedes lever equilibrium, Newton prism dispersion,
 * Einstein Minkowski light-cones, Galileo parabolic trajectories, Aristotle syllogisms, Darwin trees).
 */
class GroveSvgCanvasView(context: Context) : View(context) {

    private sealed class SvgPrimitive {
        data class LineCmd(
            val x1: Float,
            val y1: Float,
            val x2: Float,
            val y2: Float,
            val strokeColor: Int,
            val strokeWidth: Float,
            val dashed: Boolean,
        ) : SvgPrimitive()

        data class CircleCmd(
            val cx: Float,
            val cy: Float,
            val r: Float,
            val fillColor: Int?,
            val strokeColor: Int?,
            val strokeWidth: Float,
        ) : SvgPrimitive()

        data class RectCmd(
            val x: Float,
            val y: Float,
            val w: Float,
            val h: Float,
            val fillColor: Int?,
            val strokeColor: Int?,
            val strokeWidth: Float,
        ) : SvgPrimitive()

        data class PolyCmd(
            val points: FloatArray,
            val closed: Boolean,
            val fillColor: Int?,
            val strokeColor: Int?,
            val strokeWidth: Float,
        ) : SvgPrimitive()

        data class TextCmd(
            val x: Float,
            val y: Float,
            val label: String,
            val fillColor: Int,
            val fontSize: Float,
        ) : SvgPrimitive()
    }

    private var viewBoxW: Float = 360f
    private var viewBoxH: Float = 240f
    private var primitives: List<SvgPrimitive> = emptyList()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = SenviaPreferences.activeTypeface(context)
    }
    private val dashEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    private val workPath = Path()
    private val workRect = RectF()

    init {
        val d = resources.displayMetrics.density
        minimumHeight = (196 * d).roundToInt()
    }

    fun setSvgPayload(svgXml: String) {
        val parsed = ArrayList<SvgPrimitive>()
        var vbW = 360f
        var vbH = 240f
        runCatching {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = false
            val xpp = factory.newPullParser()
            xpp.setInput(StringReader(svgXml))
            var ev = xpp.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (xpp.name.lowercase()) {
                        "svg" -> {
                            val vb = xpp.getAttributeValue(null, "viewBox")
                            if (!vb.isNullOrBlank()) {
                                val parts = vb.trim().split(Regex("[\\s,]+"))
                                if (parts.size >= 4) {
                                    vbW = parts[2].toFloatOrNull()?.takeIf { it > 1f } ?: 360f
                                    vbH = parts[3].toFloatOrNull()?.takeIf { it > 1f } ?: 240f
                                }
                            }
                        }
                        "line" -> {
                            val x1 = attrFloat(xpp, "x1")
                            val y1 = attrFloat(xpp, "y1")
                            val x2 = attrFloat(xpp, "x2")
                            val y2 = attrFloat(xpp, "y2")
                            val stroke = parseSvgColor(xpp.getAttributeValue(null, "stroke"), 1f) ?: 0xFF63D5D8.toInt()
                            val sw = attrFloat(xpp, "stroke-width", 2f)
                            val dashed = !xpp.getAttributeValue(null, "stroke-dasharray").isNullOrBlank()
                            parsed.add(SvgPrimitive.LineCmd(x1, y1, x2, y2, stroke, sw, dashed))
                        }
                        "circle" -> {
                            val cx = attrFloat(xpp, "cx")
                            val cy = attrFloat(xpp, "cy")
                            val r = attrFloat(xpp, "r", 4f)
                            val fOp = attrFloat(xpp, "fill-opacity", 1f)
                            val fill = parseSvgColor(xpp.getAttributeValue(null, "fill"), fOp)
                            val stroke = parseSvgColor(xpp.getAttributeValue(null, "stroke"), 1f)
                            val sw = attrFloat(xpp, "stroke-width", 2f)
                            parsed.add(SvgPrimitive.CircleCmd(cx, cy, r, fill, stroke, sw))
                        }
                        "rect" -> {
                            val x = attrFloat(xpp, "x")
                            val y = attrFloat(xpp, "y")
                            val w = attrFloat(xpp, "width")
                            val h = attrFloat(xpp, "height")
                            val fOp = attrFloat(xpp, "fill-opacity", 1f)
                            val fill = parseSvgColor(xpp.getAttributeValue(null, "fill"), fOp)
                            val stroke = parseSvgColor(xpp.getAttributeValue(null, "stroke"), 1f)
                            val sw = attrFloat(xpp, "stroke-width", 2f)
                            parsed.add(SvgPrimitive.RectCmd(x, y, w, h, fill, stroke, sw))
                        }
                        "polygon", "polyline" -> {
                            val closed = xpp.name.equals("polygon", ignoreCase = true)
                            val ptsRaw = xpp.getAttributeValue(null, "points").orEmpty().trim()
                            val nums = ptsRaw.split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
                            if (nums.size >= 4) {
                                val fOp = attrFloat(xpp, "fill-opacity", 1f)
                                val fill = parseSvgColor(xpp.getAttributeValue(null, "fill"), fOp)
                                val stroke = parseSvgColor(xpp.getAttributeValue(null, "stroke"), 1f)
                                val sw = attrFloat(xpp, "stroke-width", 2f)
                                parsed.add(SvgPrimitive.PolyCmd(nums.toFloatArray(), closed, fill, stroke, sw))
                            }
                        }
                        "text" -> {
                            val x = attrFloat(xpp, "x")
                            val y = attrFloat(xpp, "y")
                            val fill = parseSvgColor(xpp.getAttributeValue(null, "fill"), 1f) ?: 0xFFE4F9FA.toInt()
                            val fs = attrFloat(xpp, "font-size", 13f)
                            val txt = xpp.nextText().trim()
                            if (txt.isNotEmpty()) {
                                parsed.add(SvgPrimitive.TextCmd(x, y, txt, fill, fs))
                            }
                        }
                    }
                }
                ev = xpp.next()
            }
        }
        viewBoxW = vbW
        viewBoxH = vbH
        primitives = parsed
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(180)
        val desiredH = ((w * (viewBoxH / viewBoxW.coerceAtLeast(1f)))).roundToInt()
            .coerceIn((150 * resources.displayMetrics.density).roundToInt(), (260 * resources.displayMetrics.density).roundToInt())
        val h = View.resolveSize(desiredH, heightMeasureSpec)
        this.setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        // Subtle dark blueprint backdrop
        workRect.set(2f, 2f, w - 2f, h - 2f)
        fillPaint.color = 0xFF06161A.toInt()
        canvas.drawRoundRect(workRect, 16f, 16f, fillPaint)
        strokePaint.pathEffect = null
        strokePaint.strokeWidth = 1.5f
        strokePaint.color = 0xFF1F5E66.toInt()
        canvas.drawRoundRect(workRect, 16f, 16f, strokePaint)

        if (primitives.isEmpty()) return

        val pad = 12f
        val sx = (w - pad * 2f) / viewBoxW.coerceAtLeast(1f)
        val sy = (h - pad * 2f) / viewBoxH.coerceAtLeast(1f)
        val s = min(sx, sy)
        val dx = (w - viewBoxW * s) * 0.5f
        val dy = (h - viewBoxH * s) * 0.5f

        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(s, s)

        for (cmd in primitives) {
            when (cmd) {
                is SvgPrimitive.LineCmd -> {
                    strokePaint.color = cmd.strokeColor
                    strokePaint.strokeWidth = cmd.strokeWidth
                    strokePaint.pathEffect = if (cmd.dashed) dashEffect else null
                    canvas.drawLine(cmd.x1, cmd.y1, cmd.x2, cmd.y2, strokePaint)
                    strokePaint.pathEffect = null
                }
                is SvgPrimitive.CircleCmd -> {
                    if (cmd.fillColor != null) {
                        fillPaint.color = cmd.fillColor
                        canvas.drawCircle(cmd.cx, cmd.cy, cmd.r, fillPaint)
                    }
                    if (cmd.strokeColor != null) {
                        strokePaint.pathEffect = null
                        strokePaint.color = cmd.strokeColor
                        strokePaint.strokeWidth = cmd.strokeWidth
                        canvas.drawCircle(cmd.cx, cmd.cy, cmd.r, strokePaint)
                    }
                }
                is SvgPrimitive.RectCmd -> {
                    workRect.set(cmd.x, cmd.y, cmd.x + cmd.w, cmd.y + cmd.h)
                    if (cmd.fillColor != null) {
                        fillPaint.color = cmd.fillColor
                        canvas.drawRect(workRect, fillPaint)
                    }
                    if (cmd.strokeColor != null) {
                        strokePaint.pathEffect = null
                        strokePaint.color = cmd.strokeColor
                        strokePaint.strokeWidth = cmd.strokeWidth
                        canvas.drawRect(workRect, strokePaint)
                    }
                }
                is SvgPrimitive.PolyCmd -> {
                    val pts = cmd.points
                    if (pts.size >= 4) {
                        workPath.reset()
                        workPath.moveTo(pts[0], pts[1])
                        var i = 2
                        while (i + 1 < pts.size) {
                            workPath.lineTo(pts[i], pts[i + 1])
                            i += 2
                        }
                        if (cmd.closed) workPath.close()
                        if (cmd.fillColor != null) {
                            fillPaint.color = cmd.fillColor
                            canvas.drawPath(workPath, fillPaint)
                        }
                        if (cmd.strokeColor != null) {
                            strokePaint.pathEffect = null
                            strokePaint.color = cmd.strokeColor
                            strokePaint.strokeWidth = cmd.strokeWidth
                            canvas.drawPath(workPath, strokePaint)
                        }
                    }
                }
                is SvgPrimitive.TextCmd -> {
                    textPaint.color = cmd.fillColor
                    textPaint.textSize = cmd.fontSize
                    textPaint.typeface = Typeface.MONOSPACE
                    canvas.drawText(cmd.label, cmd.x, cmd.y, textPaint)
                }
            }
        }
        canvas.restore()
    }

    private fun attrFloat(xpp: XmlPullParser, name: String, fallback: Float = 0f): Float =
        xpp.getAttributeValue(null, name)?.trim()?.removeSuffix("px")?.toFloatOrNull() ?: fallback

    private fun parseSvgColor(raw: String?, opacity: Float): Int? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty() || t.equals("none", ignoreCase = true) || t.equals("transparent", ignoreCase = true)) {
            return null
        }
        val base = runCatching {
            if (t.startsWith("#") && t.length == 4) {
                val r = t[1]; val g = t[2]; val b = t[3]
                Color.parseColor("#$r$r$g$g$b$b")
            } else {
                Color.parseColor(t)
            }
        }.getOrNull() ?: return null
        val alpha = ((Color.alpha(base) * opacity.coerceIn(0f, 1f))).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (base and 0x00FFFFFF)
    }
}
