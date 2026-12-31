package com.senvia.workspace.shell

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin

/**
 * Home Hex Core instrument bezel (v1.8.6).
 *
 * Visual-communication intent: the hexagon is the identity mark, the bezel is the instrument.
 * One hairline dial, one data layer and one time layer, each with a single job:
 *   - 60-step hairline minute dial (structure / precision cue, static so it costs nothing to read),
 *   - 12-segment diurnal Dodecagram ring: the active two-hour segment glows gold and matches the
 *     Sanctuary Grove's live activeDodecagramSegment (same virtue, same hour),
 *   - CPU (left) and MEM (right) load arcs as quiet peripheral data, never competing with the core,
 *   - Quadrivium marks 0 · 1 · φ · π on the diagonals, between the hex vertices.
 * Drawn only when the Hex Core node redraws (no extra animation loop, zero allocations per frame).
 */
object SenviaHomeInstrumentBezel {

    private val QUADRIVIUM = arrayOf("0", "1", "φ", "π")
    private val arcRect = RectF()
    private val chevron = Path()

    /** Local-time diurnal segment 0..11 (two-hour Dodecagram steps, segment 0 = 00:00 at the top). */
    fun currentDiurnalSegment(nowMs: Long = System.currentTimeMillis()): Int {
        val tz = java.util.TimeZone.getDefault()
        val localHours = (((nowMs + tz.getOffset(nowMs)) % 86_400_000L + 86_400_000L) % 86_400_000L) / 3_600_000.0
        return (localHours / 2.0).toInt().coerceIn(0, 11)
    }

    fun draw(
        c: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        cpuPermille: Int,
        memPermille: Int,
        primary: Int,
        accent: Int,
        secondary: Int,
        textColor: Int,
        coreReady: Boolean,
        brandingVisible: Boolean,
        stroke: Paint,
        fill: Paint,
        text: Paint,
        fs: Float,
    ) {
        val prevCap = stroke.strokeCap
        val prevAlign = text.textAlign
        val prevSize = text.textSize
        val prevSpacing = text.letterSpacing
        val prevTextColor = text.color

        val dialR = radius * 1.20f
        val segR = radius * 1.285f
        val sc = (radius / 170f).coerceIn(0.45f, 1.15f)
        val dimSecondary = (secondary and 0x00FFFFFF) or 0x55000000
        val faintPrimary = (primary and 0x00FFFFFF) or 0x3A000000

        // 1) Hairline outer ring + 60-step minute dial (every 5th tick longer)
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeWidth = 1.1f
        stroke.color = dimSecondary
        c.drawCircle(cx, cy, dialR, stroke)
        for (i in 0 until 60) {
            val a = Math.toRadians(6.0 * i - 90.0)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            val major = i % 5 == 0
            val len = (if (major) 11f else 5f) * sc
            stroke.strokeWidth = if (major) 1.6f else 1.0f
            stroke.color = if (major) faintPrimary else dimSecondary
            c.drawLine(cx + ca * dialR, cy + sa * dialR, cx + ca * (dialR - len), cy + sa * (dialR - len), stroke)
        }

        // 2) Peripheral load arcs: CPU on the left (150°..210°), MEM on the right (330°..30°)
        val loadR = radius * 1.135f
        arcRect.set(cx - loadR, cy - loadR, cx + loadR, cy + loadR)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeWidth = 3.0f
        stroke.color = (secondary and 0x00FFFFFF) or 0x30000000
        c.drawArc(arcRect, 150f, 60f, false, stroke)
        c.drawArc(arcRect, 330f, 60f, false, stroke)
        val cpuFrac = (cpuPermille / 1000f).coerceIn(0f, 1f)
        val memFrac = (memPermille / 1000f).coerceIn(0f, 1f)
        stroke.color = if (cpuFrac > 0.85f) 0xFFF59E0B.toInt() else primary
        if (cpuFrac > 0.01f) c.drawArc(arcRect, 210f, -60f * cpuFrac, false, stroke)
        stroke.color = if (memFrac > 0.85f) 0xFFF59E0B.toInt() else accent
        if (memFrac > 0.01f) c.drawArc(arcRect, 330f, 60f * memFrac, false, stroke)

        // 3) 12-segment diurnal Dodecagram ring with a fading two-segment trail behind the active hour
        val seg = currentDiurnalSegment()
        for (k in 0 until 12) {
            val a = Math.toRadians(30.0 * k - 90.0 + 15.0)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            val behind = (seg - k + 12) % 12
            val isActive = behind == 0
            val size = (if (isActive) 10.5f else 5.5f) * sc
            val col = when (behind) {
                0 -> if (coreReady) accent else textColor
                1 -> (accent and 0x00FFFFFF) or 0x99000000.toInt()
                2 -> (accent and 0x00FFFFFF) or 0x55000000
                else -> dimSecondary
            }
            // Inward-pointing chevron: tip toward the core, base on the segment ring
            val tipX = cx + ca * (segR - size * 1.25f)
            val tipY = cy + sa * (segR - size * 1.25f)
            val px = -sa * size * 0.62f
            val py = ca * size * 0.62f
            chevron.reset()
            chevron.moveTo(tipX, tipY)
            chevron.lineTo(cx + ca * segR + px, cy + sa * segR + py)
            chevron.lineTo(cx + ca * segR - px, cy + sa * segR - py)
            chevron.close()
            fill.shader = null
            fill.color = col
            c.drawPath(chevron, fill)
            if (isActive) {
                fill.color = (accent and 0x00FFFFFF) or 0x33000000
                c.drawCircle(cx + ca * (segR - size * 0.4f), cy + sa * (segR - size * 0.4f), size * 1.9f, fill)
            }
        }

        // 4) Quadrivium marks on the diagonals (between hex vertices) + active virtue caption
        text.textAlign = Paint.Align.CENTER
        text.letterSpacing = 0.04f
        text.textSize = 15f * fs
        val qR = radius * 1.38f
        for (q in 0 until 4) {
            val a = Math.toRadians(90.0 * q - 45.0)
            val qx = cx + (cos(a) * qR).toFloat()
            val qy = cy + (sin(a) * qR).toFloat()
            text.color = if (q % 2 == 0) (textColor and 0x00FFFFFF) or 0xAA000000.toInt() else (accent and 0x00FFFFFF) or 0xAA000000.toInt()
            c.drawText(QUADRIVIUM[q], qx, qy + text.textSize * 0.35f, text)
        }
        val captionBlocked = brandingVisible && seg in 5..7
        val showVirtueCaption = !captionBlocked && radius >= 140f
        if (showVirtueCaption) {
            // Nudge caption off the 45°/135°/225°/315° Quadrivium diagonals (0·1·φ·π) so labels never cross marks.
            val diagNudgeDeg = when (seg) {
                1, 4, 7, 10 -> 13.0
                11 -> -14.0
                else -> 0.0
            }
            val a = Math.toRadians(30.0 * seg - 90.0 + 15.0 + diagNudgeDeg)
            val capR = radius * 1.46f
            text.textSize = 11.5f * fs
            text.letterSpacing = 0.14f
            text.color = (accent and 0x00FFFFFF) or 0xCC000000.toInt()
            val label = com.senvia.workspace.grove.GroveOriginAndDodecagramSanctuary.virtueTitle(seg).uppercase(java.util.Locale.US)
            c.drawText(label, cx + (cos(a) * capR).toFloat(), cy + (sin(a) * capR).toFloat() + text.textSize * 0.35f, text)
        }

        stroke.strokeCap = prevCap
        text.textAlign = prevAlign
        text.textSize = prevSize
        text.letterSpacing = prevSpacing
        text.color = prevTextColor
    }
}
