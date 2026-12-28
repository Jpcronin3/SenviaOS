package com.senvia.workspace.ui

import android.graphics.Canvas
import android.graphics.Paint

/**
 * HUD text that always fits its box: instead of overflowing (Drive lap line overlapping the "Labels" button) or being
 * clipped (Flight "PASSING CLOUD LAYER • 16:12 (" cut off), the text is horizontally condensed down to [minScaleX]
 * and finally ellipsized.
 */
object SenviaHudText {
    fun drawFitted(
        canvas: Canvas,
        text: String,
        x: Float,
        baselineY: Float,
        paint: Paint,
        maxWidth: Float,
        minScaleX: Float = 0.58f,
    ) {
        if (maxWidth <= 4f) return
        val natural = paint.measureText(text)
        if (natural <= maxWidth) {
            canvas.drawText(text, x, baselineY, paint)
            return
        }
        val oldScale = paint.textScaleX
        paint.textScaleX = oldScale * (maxWidth / natural).coerceAtLeast(minScaleX)
        var s = text
        if (paint.measureText(s) > maxWidth) {
            val ell = "…"
            var end = s.length
            while (end > 1 && paint.measureText(s.substring(0, end) + ell) > maxWidth) end--
            s = s.substring(0, end).trimEnd() + ell
        }
        canvas.drawText(s, x, baselineY, paint)
        paint.textScaleX = oldScale
    }
}
