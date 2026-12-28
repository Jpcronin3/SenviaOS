package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Animated Jungle Sanctuary Stage Banner for the Engine Ear MIDI Player:
 * Renders the stepped limestone Jungle Pyramid, swaying hanging liana vines,
 * prowling Black Panther, vine-swinging Monkeys, and Scarlet Macaw Parrot pulsing in sync with the MIDI beat.
 */
class MidiJungleSanctuaryBannerView(context: Context) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private var lastMs = 0L

    init {
        val d = context.resources.displayMetrics.density
        this.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (92f * d).toInt(),
        ).apply {
            setMargins(0, (4f * d).toInt(), 0, (6f * d).toInt())
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 40f || h < 20f) return
        val d = resources.displayMetrics.density
        val now = SystemClock.uptimeMillis()
        lastMs = now
        val tSec = (now % 3_600_000L) / 1000f
        val beatPulse = if (EngineEarMidiEngine.seqPlaying) {
            0.5f + 0.5f * sin(tSec * (EngineEarMidiEngine.bpm / 60f) * 2f * PI.toFloat())
        } else {
            0.2f + 0.15f * sin(tSec * 2.2f)
        }

        // 1. Deep emerald jungle dusk sky gradient
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            0xFF0A241A.toInt(),
            0xFF143C28.toInt(),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(0f, 0f, w, h, 12f * d, 12f * d, fillPaint)
        fillPaint.shader = null

        // 2. Stepped Mesoamerican Jungle Pyramid silhouette in center-left
        val px = w * 0.46f
        val baseY = h * 0.90f
        val tiers = 5
        for (i in 0 until tiers) {
            val tw = (68f - i * 11f) * d
            val tyTop = baseY - (i + 1) * (11.5f * d)
            val tyBot = baseY - i * (11.5f * d)
            fillPaint.color = if (i % 2 == 0) 0xFF6B6354.toInt() else 0xFF7D7462.toInt()
            canvas.drawRect(px - tw, tyTop, px + tw, tyBot, fillPaint)
            // Moss strip along ledge
            fillPaint.color = 0xAA2F855A.toInt()
            canvas.drawRect(px - tw, tyTop, px + tw, tyTop + 2.2f * d, fillPaint)
        }
        // Central staircase + glowing temple sun glyph pulsing to MIDI beat
        fillPaint.color = 0xFF9C917D.toInt()
        canvas.drawRect(px - 10f * d, baseY - 57f * d, px + 10f * d, baseY, fillPaint)
        val sunAlpha = (145 + (beatPulse * 105f).toInt()).coerceIn(130, 255)
        fillPaint.color = (sunAlpha shl 24) or 0x00FACC15
        canvas.drawCircle(px, baseY - 62f * d, (3.4f + beatPulse * 1.8f) * d, fillPaint)

        // 3. Swaying hanging liana vines from upper canopy
        val vineXs = floatArrayOf(0.11f, 0.24f, 0.72f, 0.88f)
        for ((idx, vxNorm) in vineXs.withIndex()) {
            val vx = w * vxNorm
            val sway = sin(tSec * (1.5f + idx * 0.2f) + idx) * (9f * d + beatPulse * 4f * d)
            strokePaint.strokeWidth = 2.0f * d
            strokePaint.color = 0xDD228B4E.toInt()
            path.reset()
            path.moveTo(vx, 0f)
            path.quadTo(vx + sway * 0.5f, h * 0.42f, vx + sway, h * 0.74f)
            canvas.drawPath(path, strokePaint)
            fillPaint.color = 0xDD4ADE80.toInt()
            for (k in 1..4) {
                val u = k / 5f
                canvas.drawCircle(vx + sway * u + (if (k % 2 == 0) 3f else -3f) * d, h * 0.74f * u, 2.3f * d, fillPaint)
            }
        }

        // 4. Vine-swinging Monkey on right-side vine
        val mVineX = w * 0.72f
        val mSway = sin(tSec * 2.1f + 2f) * (11f * d + beatPulse * 5f * d)
        val mx = mVineX + mSway * 0.82f
        val my = h * 0.44f + cos(tSec * 2.1f) * 3.5f * d
        strokePaint.strokeWidth = 1.6f * d
        strokePaint.color = 0xFF6B4423.toInt()
        canvas.drawLine(mx, my - 3f * d, mVineX + mSway * 0.65f, my - 12f * d, strokePaint)
        fillPaint.color = 0xFF7C4D2B.toInt()
        canvas.drawOval(mx - 4.5f * d, my - 3f * d, mx + 4.5f * d, my + 5.5f * d, fillPaint)
        canvas.drawCircle(mx + 0.5f * d, my - 5.2f * d, 3.2f * d, fillPaint)
        fillPaint.color = 0xFFD9B28B.toInt()
        canvas.drawCircle(mx + 1.4f * d, my - 5.0f * d, 1.9f * d, fillPaint)

        // 5. Prowling Black Panther gliding across jungle floor
        val pantherCycle = ((tSec * 0.09f) % 1.0f)
        val pX = w * (0.12f + 0.74f * (0.5f - 0.5f * cos(pantherCycle * 2f * PI.toFloat())))
        val pDir = if (sin(pantherCycle * 2f * PI.toFloat()) >= 0f) 1f else -1f
        val pY = baseY - 5f * d
        canvas.save()
        canvas.translate(pX, pY)
        canvas.scale(pDir, 1f)
        strokePaint.strokeWidth = 2.0f * d
        strokePaint.color = 0xFF11151C.toInt()
        canvas.drawLine(-10f * d, -1f * d, -18f * d, -6f * d + sin(tSec * 4f) * 2f * d, strokePaint)
        val leg = sin(tSec * 7.5f) * 3.5f * d
        canvas.drawLine(-6f * d, 0f, -7f * d - leg, 6.5f * d, strokePaint)
        canvas.drawLine(6f * d, 0f, 7f * d + leg, 6.5f * d, strokePaint)
        fillPaint.color = 0xFF0F131A.toInt()
        canvas.drawOval(-11f * d, -5f * d, 10f * d, 2.5f * d, fillPaint)
        canvas.drawCircle(11f * d, -3.2f * d, 3.6f * d, fillPaint)
        fillPaint.color = 0xFFFACC15.toInt()
        canvas.drawCircle(12.6f * d, -3.6f * d, 0.9f * d, fillPaint)
        canvas.restore()

        // 6. Scarlet Macaw Parrot soaring near upper canopy
        val macawX = w * (0.20f + 0.62f * (0.5f + 0.5f * sin(tSec * 0.45f)))
        val macawY = h * 0.24f + sin(tSec * 2.2f) * 5f * d
        val macawDir = if (cos(tSec * 0.45f) >= 0f) 1f else -1f
        val flap = sin(tSec * 13f) * 5.5f * d
        canvas.save()
        canvas.translate(macawX, macawY)
        canvas.scale(macawDir, 1f)
        strokePaint.strokeWidth = 1.8f * d
        strokePaint.color = 0xFF2563EB.toInt()
        canvas.drawLine(-3f * d, 1f * d, -12f * d, 5.5f * d, strokePaint)
        fillPaint.color = 0xFFEF4444.toInt()
        canvas.drawOval(-5f * d, -2.5f * d, 5f * d, 2.8f * d, fillPaint)
        fillPaint.color = 0xFFFACC15.toInt()
        canvas.drawOval(-3.5f * d, -2.5f * d - flap * 0.5f, 2.5f * d, 1.2f * d - flap * 0.5f, fillPaint)
        fillPaint.color = 0xFFDC2626.toInt()
        canvas.drawCircle(4.8f * d, -2.2f * d, 2.5f * d, fillPaint)
        fillPaint.color = 0xFFFEF3C7.toInt()
        canvas.drawCircle(7.2f * d, -1.9f * d, 1.3f * d, fillPaint)
        canvas.restore()

        // Frame border
        strokePaint.strokeWidth = 1.2f * d
        strokePaint.color = 0x8834D399.toInt()
        canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, 12f * d, 12f * d, strokePaint)

        if (this.isAttachedToWindow && this.windowVisibility == View.VISIBLE) {
            this.postInvalidateDelayed(48L)
        }
    }
}
