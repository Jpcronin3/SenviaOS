package com.senvia.workspace.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import com.senvia.workspace.config.SenviaHardwareProfileManager
import com.senvia.workspace.config.SenviaPreferences
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lush Winding Vine, Clustered Wildflower, Seed-Reed & Social Feeding AI Bird Garland attached
 * beneath `WorkspaceNavBar` across all Workspace tabs when the Nature Modifier is active.
 */
class LivingCanopyNavGarlandView(context: Context) : View(context) {

    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val vinePath = Path()
    private val leafPath = Path()
    private val wingPath = Path()

    private var bird1X: Float = 0.16f
    private var bird1TargetX: Float = 0.46f
    private var bird1PauseSec: Float = 0f

    private var bird2X: Float = 0.84f
    private var bird2TargetX: Float = 0.49f
    private var bird2PauseSec: Float = 0.4f

    private var lastMs: Long = 0L

    init {
        val density = context.resources.displayMetrics.density
        val hPx = (24f * density).toInt().coerceAtLeast(26)
        this.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            hPx,
        ).apply {
            setMargins(4, 2, 4, 0)
        }
        this.isClickable = false
        this.isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 16f || h <= 6f) return

        val now = SystemClock.uptimeMillis()
        val dt = if (lastMs == 0L) 0.045f else ((now - lastMs) / 1000f).coerceIn(0.01f, 0.12f)
        lastMs = now
        val tSec = (now % 3_600_000L) / 1000f
        val dusk = SenviaPreferences.themePreset(context) == SenviaThemePreset.AFTER_DUSK

        val midY = h * 0.58f
        val amp = h * 0.22f

        // 1. Twin intertwined naturally curving S-bend vine stems
        for (strand in 0..1) {
            vinePath.reset()
            val yShift = if (strand == 0) 0f else 1.8f
            vinePath.moveTo(8f, midY + yShift)
            val segs = 7
            val segW = (w - 16f) / segs
            for (i in 0 until segs) {
                val sx = 8f + i * segW
                val ex = sx + segW
                val dir = if ((i + strand) % 2 == 0) -1f else 1f
                val sway = sin(tSec * 1.25f + i + strand) * 1.8f
                vinePath.cubicTo(
                    sx + segW * 0.33f, midY + dir * amp + sway,
                    sx + segW * 0.67f, midY - dir * amp * 0.55f - sway,
                    ex, midY + yShift,
                )
            }
            if (strand == 0) {
                stemPaint.strokeWidth = 3.1f
                stemPaint.color = if (dusk) 0xCC123020.toInt() else 0xCC164628.toInt()
                canvas.drawPath(vinePath, stemPaint)
                stemPaint.strokeWidth = 1.9f
                stemPaint.color = if (dusk) 0xEE3B885C.toInt() else 0xEE4ADE80.toInt()
                canvas.drawPath(vinePath, stemPaint)
            } else {
                stemPaint.strokeWidth = 1.15f
                stemPaint.color = if (dusk) 0xBB2C6A47.toInt() else 0xCC34A85E.toInt()
                canvas.drawPath(vinePath, stemPaint)
            }
        }

        // 2. Swaying reed seed-plumes at left, center-feed, and right pockets
        val reedAnchors = floatArrayOf(0.08f, 0.47f, 0.92f)
        for ((rIdx, rf) in reedAnchors.withIndex()) {
            val rx = 10f + rf * (w - 20f)
            for (s in -1..1) {
                val bx = rx + s * 4.5f
                val lean = (s * 3.5f) + sin(tSec * 1.6f + rIdx + s) * 2.5f
                stemPaint.strokeWidth = 1.2f
                stemPaint.color = if (dusk) 0xCC3E6B50.toInt() else 0xDD4E9460.toInt()
                canvas.drawLine(bx, h - 1f, bx + lean, h * 0.16f, stemPaint)
                stemPaint.strokeWidth = 2.8f
                stemPaint.color = if (dusk) 0xDDBB9457.toInt() else 0xEED8AA52.toInt()
                canvas.drawLine(bx + lean * 0.7f, h * 0.36f, bx + lean, h * 0.16f, stemPaint)
            }
        }

        // 3. Dense compound leaf sprays along the winding garland
        val leafNodes = 22
        for (i in 1 until leafNodes) {
            val frac = i.toFloat() / leafNodes.toFloat()
            val lx = 10f + frac * (w - 20f)
            val ly = midY + sin(frac * 7.0 * Math.PI).toFloat() * (-amp * 0.55f)
            val side = if (i % 2 == 0) -1f else 1f
            val baseAng = side * 0.62f + sin(tSec * 1.65f + i) * 0.12f
            val len = h * 0.35f
            drawMiniLeaf(canvas, lx, ly, baseAng, len, side, i % 3, dusk)
            if (i % 3 == 0) {
                drawMiniLeaf(canvas, lx, ly, baseAng + 0.45f, len * 0.75f, side, (i + 1) % 3, dusk)
            }
        }

        // 4. Naturally clustered wildflowers + companion buds (unequal organic spacing)
        val palette = when (SenviaPreferences.natureFlowerStyle(context)) {
            SenviaPreferences.FLOWER_STYLE_JASMINE -> intArrayOf(0xFFFFFDF5.toInt(), 0xFFD9F9E5.toInt(), 0xFFFFEFA8.toInt())
            SenviaPreferences.FLOWER_STYLE_SUNLIT -> intArrayOf(0xFFFFDE73.toInt(), 0xFFFF9E8A.toInt(), 0xFFD8B4FE.toInt())
            else -> intArrayOf(0xFFFFFBEB.toInt(), 0xFFFFB3C8.toInt(), 0xFFFFE074.toInt(), 0xFFCBB2FE.toInt())
        }
        val clusterSlots = floatArrayOf(0.14f, 0.31f, 0.48f, 0.69f, 0.86f)
        for ((idx, f) in clusterSlots.withIndex()) {
            val cx = 10f + f * (w - 20f)
            val cy = midY + (if (idx % 2 == 0) -2.2f else 1.8f)
            val r = (h * 0.19f).coerceIn(3.5f, 5.2f)
            drawMiniFlower(canvas, cx, cy, r, palette[idx % palette.size], tSec, idx)
            // Companion smaller blossom & tiny bud beside it for natural clustering!
            val offX = if (idx % 2 == 0) 7.5f else -7.5f
            drawMiniFlower(canvas, cx + offX, cy + 2.0f, r * 0.72f, palette[(idx + 1) % palette.size], tSec, idx + 3)
            fillPaint.color = palette[(idx + 2) % palette.size]
            canvas.drawCircle(cx - offX * 0.8f, cy - 2.4f, r * 0.38f, fillPaint)
        }

        // 5. Two social AI birds + iridescent hovering hummingbird visiting garland blossoms
        val feedSpots = floatArrayOf(0.09f, 0.31f, 0.47f, 0.69f, 0.91f)
        stepAndDrawMiniBird(canvas, w, midY, dt, tSec, isFirst = true, feedSpots = feedSpots, mateX = bird2X)
        if (SenviaPreferences.natureBirdCount(context) >= 2) {
            stepAndDrawMiniBird(canvas, w, midY, dt, tSec, isFirst = false, feedSpots = feedSpots, mateX = bird1X)
        }
        drawGarlandHummingbird(canvas, w, midY, tSec, dusk)
        if (dusk) {
            for (fi in 0 until 6) {
                val fx = 16f + ((fi * 0.17f + sin(tSec * 0.6f + fi) * 0.04f).coerceIn(0.02f, 0.98f)) * (w - 32f)
                val fy = midY + cos(tSec * 1.1f + fi * 1.7f) * (h * 0.28f)
                val pulse = 0.4f + 0.6f * sin(tSec * 2.8f + fi * 1.3f)
                val ha = (pulse * 75f).toInt().coerceIn(18, 95)
                fillPaint.color = (ha shl 24) or 0x00FDE047
                canvas.drawCircle(fx, fy, 7.5f, fillPaint)
                fillPaint.color = 0xEEFEF9C3.toInt()
                canvas.drawCircle(fx, fy, 1.8f, fillPaint)
            }
        }

        val sentiaActive = SenviaPreferences.sentiaCoreActive(context)
        if (sentiaActive && this.isAttachedToWindow && this.windowVisibility == View.VISIBLE) {
            val frameDelayMs = if (SenviaHardwareProfileManager.effectiveProfile(context).prefer24BitDepth) 48L else 88L
            this.postInvalidateDelayed(frameDelayMs)
        }
    }

    private fun drawMiniLeaf(
        c: Canvas,
        lx: Float,
        ly: Float,
        ang: Float,
        len: Float,
        side: Float,
        variant: Int,
        dusk: Boolean,
    ) {
        val tx = lx + cos(ang) * len
        val ty = ly + sin(ang) * len
        leafPath.reset()
        leafPath.moveTo(lx, ly)
        leafPath.quadTo((lx + tx) * 0.5f, ly - side * 3.1f, tx, ty)
        leafPath.quadTo((lx + tx) * 0.5f, ly + side * 2.3f, lx, ly)
        leafPath.close()
        fillPaint.color = if (dusk) {
            if (variant == 0) 0xDC2B6E4A.toInt() else 0xDC3C8A5E.toInt()
        } else {
            if (variant == 0) 0xE0349E5A.toInt() else 0xE056CC7C.toInt()
        }
        c.drawPath(leafPath, fillPaint)
    }

    private fun drawMiniFlower(c: Canvas, fx: Float, fy: Float, r: Float, col: Int, tSec: Float, idx: Int) {
        fillPaint.color = col
        for (p in 0 until 5) {
            val a = idx * 0.5f + p * 1.2566f + sin(tSec + idx) * 0.08f
            c.drawCircle(fx + cos(a) * r * 0.62f, fy + sin(a) * r * 0.62f, r * 0.52f, fillPaint)
        }
        fillPaint.color = 0xFFFACC15.toInt()
        c.drawCircle(fx, fy, r * 0.36f, fillPaint)
    }

    private fun stepAndDrawMiniBird(
        c: Canvas,
        w: Float,
        midY: Float,
        dt: Float,
        tSec: Float,
        isFirst: Boolean,
        feedSpots: FloatArray,
        mateX: Float,
    ) {
        val curBx = if (isFirst) bird1X else bird2X
        val curTx = if (isFirst) bird1TargetX else bird2TargetX
        val curPause = if (isFirst) bird1PauseSec else bird2PauseSec

        val flying = curPause <= 0f && abs(curTx - curBx) > (dt * 0.25f)
        val facing = if (curPause > 0f) {
            if (abs(mateX - curBx) < 0.08f) {
                if (mateX >= curBx) 1f else -1f
            } else if (curBx < 0.5f) {
                1f
            } else {
                -1f
            }
        } else {
            if (curTx >= curBx) 1f else -1f
        }
        val pause = if (curPause > 0f) {
            (curPause - dt).coerceAtLeast(0f)
        } else if (!flying) {
            if (isFirst) 2.6f else 2.9f
        } else {
            0f
        }
        val bx = if (curPause > 0f) {
            curBx
        } else if (!flying) {
            curTx
        } else {
            curBx + facing * dt * 0.25f
        }
        val tx = if (curPause > 0f && pause <= 0f) {
            val roll = ((SystemClock.uptimeMillis().toInt() ushr (if (isFirst) 2 else 4)) and 0x7FFFFFFF)
            // Often gather right next to the companion bird to feed together!
            if (!isFirst && roll % 2 == 0) {
                (mateX + 0.035f).coerceIn(0.08f, 0.92f)
            } else {
                val cand = feedSpots[roll % feedSpots.size]
                if (abs(cand - bx) < 0.12f) feedSpots[(roll + 2) % feedSpots.size] else cand
            }
        } else {
            curTx
        }

        if (isFirst) {
            bird1X = bx; bird1TargetX = tx; bird1PauseSec = pause
        } else {
            bird2X = bx; bird2TargetX = tx; bird2PauseSec = pause
        }

        val px = 12f + bx * (w - 24f)
        val pecking = !flying && sin(tSec * 7.2f + (if (isFirst) 0f else 1.9f)) > 0.3f
        val arcY = if (flying) -abs(sin(bx * 9.4f)) * 5.4f - 2.0f else -1.6f
        val py = midY + arcY

        c.save()
        c.translate(px, py)
        c.scale(facing, 1f)
        if (pecking) c.rotate(18f)
        fillPaint.color = if (isFirst) 0xFF34D399.toInt() else 0xFF5EEAD4.toInt()
        c.drawCircle(0f, 0f, 3.6f, fillPaint)
        c.drawCircle(3.4f, -1.8f, 2.3f, fillPaint)
        stemPaint.strokeWidth = 1.3f
        stemPaint.color = 0xFF166534.toInt()
        c.drawLine(-3.0f, 0.2f, -7.2f, -1.2f, stemPaint)
        fillPaint.color = 0xFFFACC15.toInt()
        c.drawCircle(5.8f, -1.7f, 1.1f, fillPaint)
        if (flying) {
            val flap = sin(tSec * 22f + (if (isFirst) 0f else 2f)) * 5.6f
            wingPath.reset()
            wingPath.moveTo(-1.2f, -0.8f)
            wingPath.lineTo(-3.2f, -4.5f - flap)
            wingPath.lineTo(2.0f, -1.2f)
            wingPath.close()
            fillPaint.color = 0xEEA7F3D0.toInt()
            c.drawPath(wingPath, fillPaint)
        }
        c.restore()
    }

    private fun drawGarlandHummingbird(c: Canvas, w: Float, midY: Float, tSec: Float, dusk: Boolean) {
        val flowerIdx = ((tSec / 3.4f).toInt() % 5)
        val nextIdx = (flowerIdx + 1) % 5
        val slots = floatArrayOf(0.14f, 0.31f, 0.48f, 0.69f, 0.86f)
        val frac = (tSec % 3.4f) / 3.4f
        val moveU = ((frac - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val hxNorm = slots[flowerIdx] + (slots[nextIdx] - slots[flowerIdx]) * moveU
        val hx = 10f + hxNorm * (w - 20f)
        val hy = midY - 4.2f + sin(tSec * 11f) * 1.4f
        val facing = if (slots[nextIdx] >= slots[flowerIdx]) 1f else -1f

        c.save()
        c.translate(hx, hy)
        c.scale(facing, 1f)
        if (dusk) {
            fillPaint.color = 0x33A7F3D0
            c.drawCircle(0f, 0f, 8.5f, fillPaint)
        }
        val blur = sin(tSec * 52f)
        fillPaint.color = 0x77D1FAE5
        c.drawOval(-2.2f, -6.5f - blur * 1.5f, 2.8f, 0.4f, fillPaint)
        fillPaint.color = 0xFF10B981.toInt()
        c.drawOval(-3.4f, -1.8f, 3.0f, 1.8f, fillPaint)
        fillPaint.color = 0xFFE11D48.toInt()
        c.drawCircle(2.4f, 0.3f, 1.35f, fillPaint)
        fillPaint.color = 0xFF059669.toInt()
        c.drawCircle(3.3f, -1.2f, 1.6f, fillPaint)
        stemPaint.strokeWidth = 0.9f
        stemPaint.color = 0xFF1E293B.toInt()
        c.drawLine(4.6f, -1.2f, 8.8f, -0.7f, stemPaint)
        c.restore()
    }
}
