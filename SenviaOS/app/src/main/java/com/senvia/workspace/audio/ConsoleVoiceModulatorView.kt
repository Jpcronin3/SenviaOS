package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Sovereign 3-Column Center-Outward Segmented Console Voice Modulator (`v1.8.3`).
 * Renders three vertical LED-segment columns (Left = Chest Low-Mid, Center = Primary
 * Vocal Envelope, Right = High-Mid Diction) stepping symmetrically outward from the
 * horizontal center axis in real time as the 48 kHz Male Baritone Formant Vocalizer speaks.
 */
class ConsoleVoiceModulatorView(context: Context) : View(context) {

    private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 20f
        isFakeBoldText = true
    }

    private val outerRect = RectF()
    private val segRect = RectF()

    private var colLowPerm: Float = 0f
    private var colMidPerm: Float = 0f
    private var colHighPerm: Float = 0f
    private var activeVoiceTag: String = "CONSOLE BARITONE • 102 Hz"
    private var primaryBarColor: Int = Color.parseColor("#EF4444")
    private var peakBarColor: Int = Color.parseColor("#F59E0B")

    fun setModulatorPalette(presetId: String) {
        when (presetId) {
            "DRY_TACTICAL" -> {
                primaryBarColor = SenviaUiChrome.PRIMARY_CYAN
                peakBarColor = SenviaUiChrome.TEXT_ICE
                activeVoiceTag = "DRY TACTICAL • 96 Hz"
            }
            "DEEP_STEWARD" -> {
                primaryBarColor = SenviaUiChrome.ACCENT_GOLD
                peakBarColor = Color.parseColor("#FDE68A")
                activeVoiceTag = "DEEP STEWARD • 90 Hz"
            }
            "INTERCEPT_ALERT" -> {
                primaryBarColor = Color.parseColor("#F97316")
                peakBarColor = Color.parseColor("#EF4444")
                activeVoiceTag = "INTERCEPT ALERT • 112 Hz"
            }
            else -> {
                primaryBarColor = Color.parseColor("#DC2626")
                peakBarColor = SenviaUiChrome.ACCENT_GOLD
                activeVoiceTag = "CONSOLE BARITONE • 102 Hz"
            }
        }
        postInvalidateOnAnimation()
    }

    fun updateBars(lowPermille: Int, midPermille: Int, highPermille: Int) {
        val targetL = lowPermille.coerceIn(0, 1000).toFloat()
        val targetM = midPermille.coerceIn(0, 1000).toFloat()
        val targetH = highPermille.coerceIn(0, 1000).toFloat()
        colLowPerm = if (targetL >= colLowPerm) targetL else max(0f, colLowPerm * 0.72f)
        colMidPerm = if (targetM >= colMidPerm) targetM else max(0f, colMidPerm * 0.74f)
        colHighPerm = if (targetH >= colHighPerm) targetH else max(0f, colHighPerm * 0.72f)
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 16f || h <= 16f) return

        outerRect.set(2f, 2f, w - 2f, h - 2f)
        bezelPaint.color = Color.parseColor("#050B0E")
        canvas.drawRoundRect(outerRect, 18f, 18f, bezelPaint)

        borderPaint.color = SenviaUiChrome.BORDER_TEAL
        canvas.drawRoundRect(outerRect, 18f, 18f, borderPaint)

        labelPaint.color = SenviaUiChrome.MUTED_SLATE
        labelPaint.textSize = (h * 0.105f).coerceIn(16f, 24f)
        canvas.drawText("VOICE MODULATOR", 18f, labelPaint.textSize + 10f, labelPaint)

        val rightTxt = activeVoiceTag
        val rw = labelPaint.measureText(rightTxt)
        labelPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawText(rightTxt, w - rw - 18f, labelPaint.textSize + 10f, labelPaint)

        val topPad = labelPaint.textSize + 20f
        val botPad = 14f
        val availH = (h - topPad - botPad).coerceAtLeast(36f)
        val centerY = topPad + availH * 0.5f

        val halfPairs = 8
        val segGap = 3.5f
        val segH = ((availH * 0.5f) / halfPairs.toFloat() - segGap).coerceAtLeast(3.5f)

        val colW = (w * 0.135f).coerceIn(28f, 68f)
        val colSpacing = (colW * 0.42f).coerceIn(12f, 30f)
        val groupW = colW * 3f + colSpacing * 2f
        val startX = (w - groupW) * 0.5f

        val levels = floatArrayOf(colLowPerm / 1000f, colMidPerm / 1000f, colHighPerm / 1000f)
        val maxPairsPerCol = intArrayOf(halfPairs - 2, halfPairs, halfPairs - 2)

        for (c in 0..2) {
            val x0 = startX + c * (colW + colSpacing)
            val x1 = x0 + colW
            val capPairs = maxPairsPerCol[c]
            val activePairs = if (levels[c] <= 0.015f) {
                if (c == 1) 1 else 0
            } else {
                (levels[c] * capPairs.toFloat()).roundToInt().coerceIn(1, capPairs)
            }

            for (p in 0 until capPairs) {
                val lit = p < activePairs
                val isStandby = (levels[c] <= 0.015f && p == 0 && c == 1)
                segPaint.color = when {
                    isStandby -> Color.argb(115, Color.red(primaryBarColor), Color.green(primaryBarColor), Color.blue(primaryBarColor))
                    lit && p >= capPairs - 2 -> peakBarColor
                    lit -> primaryBarColor
                    else -> Color.parseColor("#0D1B21")
                }

                val dyTop = (p + 1) * (segH + segGap)
                segRect.set(x0, centerY - dyTop, x1, centerY - dyTop + segH)
                canvas.drawRoundRect(segRect, 3f, 3f, segPaint)

                val dyBot = p * (segH + segGap) + segGap
                segRect.set(x0, centerY + dyBot, x1, centerY + dyBot + segH)
                canvas.drawRoundRect(segRect, 3f, 3f, segPaint)
            }
        }
    }
}
