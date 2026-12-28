package com.senvia.workspace.ui

import android.view.MotionEvent
import kotlin.math.abs

data class InterpretiveTouchSample(
    val velocity01: Float,
    val timbreBrightness01: Float,
    val pressure01: Float,
    val tapStreak: Int,
    val isDoubleTap: Boolean,
    val isTripleTap: Boolean,
)

/**
 * Shared system-wide multi-tap detector and interpretive touch dynamics mapper.
 * Converts touch Y-position, reported pressure/size, and rapid tap cadence into expressive
 * velocity/brightness/dynamics values for MIDI Studio, Sanctuary Grove, and Simulators.
 */
class SenviaMultiTapTracker(
    private val multiTapWindowMs: Long = 310L,
    private val doubleTapDistPx: Float = 96f,
) {
    private var lastTapMs: Long = 0L
    private var lastTapX: Float = 0f
    private var lastTapY: Float = 0f
    private var streak: Int = 0

    fun registerTapDown(
        x: Float,
        y: Float,
        viewHeight: Float,
        event: MotionEvent,
        pointerIndex: Int,
        nowMs: Long = event.eventTime,
        invertY: Boolean = false,
    ): InterpretiveTouchSample {
        val dt = nowMs - lastTapMs
        val near = abs(x - lastTapX) <= doubleTapDistPx && abs(y - lastTapY) <= doubleTapDistPx
        if (dt in 1L..multiTapWindowMs && near) {
            streak = (streak + 1).coerceAtMost(4)
        } else {
            streak = 1
        }
        lastTapMs = nowMs
        lastTapX = x
        lastTapY = y

        val rawP = runCatching { event.getPressure(pointerIndex) }.getOrDefault(0.65f)
        val rawS = runCatching { event.getSize(pointerIndex) }.getOrDefault(0.25f)
        val normY = (y / viewHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val posExpr = if (invertY) (1f - normY) else normY
        val pressure01 = if (rawP in 0.05f..1.5f && rawP != 1.0f) {
            rawP.coerceIn(0.15f, 1.0f)
        } else {
            (0.45f + rawS.coerceIn(0f, 0.8f) * 0.55f).coerceIn(0.30f, 1.0f)
        }
        val streakAccent = if (streak >= 2) 0.10f else 0f
        val velocity01 = (posExpr * 0.52f + pressure01 * 0.48f + streakAccent).coerceIn(0.22f, 1.0f)
        val brightness01 = (0.20f + (1f - normY) * 0.65f + pressure01 * 0.15f).coerceIn(0.15f, 1.0f)
        return InterpretiveTouchSample(
            velocity01 = velocity01,
            timbreBrightness01 = brightness01,
            pressure01 = pressure01,
            tapStreak = streak,
            isDoubleTap = (streak == 2),
            isTripleTap = (streak >= 3),
        )
    }

    companion object {
        /** Smooth cubic fine-aim response preserving precision near stick center and full authority at edges. */
        fun cubicStickCurve(rawAxisMinus1To1: Float): Float {
            val v = rawAxisMinus1To1.coerceIn(-1f, 1f)
            return v * 0.38f + v * v * v * 0.62f
        }
    }
}
