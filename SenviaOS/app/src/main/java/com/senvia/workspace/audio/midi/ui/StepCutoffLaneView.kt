package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.roundToInt

class StepCutoffLaneView(
    context: Context,
    private val onCutoffEdited: (Int, Float) -> Unit,
) : View(context) {
    private val d = resources.displayMetrics.density
    private val bgPaint = Paint().apply { style = Paint.Style.FILL; color = 0xFF061317.toInt() }
    private val barBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF0D242B.toInt() }
    private val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
        color = SenviaUiChrome.BORDER_TEAL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 8.6f * d
        color = SenviaUiChrome.TEXT_ICE
    }
    private val rect = RectF()
    var playheadGlobalStep: Int = -1

    override fun isOpaque(): Boolean = true

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat().coerceAtLeast(32f)
        val h = height.toFloat().coerceAtLeast(28f)
        labelPaint.typeface = SenviaPreferences.activeTypeface(context)
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val pageOff = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE
        val colW = w / EngineEarMidiEngine.STEPS_PER_PAGE.toFloat()
        val topPad = 14f * d
        val botPad = 3f * d
        val barMaxH = (h - topPad - botPad).coerceAtLeast(8f)

        val palIdx = EngineEarMidiEngine.arpFifthsIndex.mod(EngineEarMidiEngine.FIFTHS_PALETTE_COLORS.size)
        val fifthsTint = EngineEarMidiEngine.FIFTHS_PALETTE_COLORS[palIdx]
        val enabled = EngineEarMidiEngine.cutoffLaneEnabled

        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            val gStep = pageOff + s
            val norm = EngineEarMidiEngine.stepCutoffNorm[gStep].coerceIn(0.05f, 1.0f)
            val left = s * colW + 1.8f * d
            val right = (s + 1) * colW - 1.8f * d
            rect.set(left, topPad, right, h - botPad)
            canvas.drawRoundRect(rect, 3f * d, 3f * d, barBgPaint)

            val fillTop = (h - botPad) - (norm * barMaxH)
            rect.set(left, fillTop, right, h - botPad)
            barFillPaint.color = when {
                !enabled -> 0xFF284249.toInt()
                gStep == playheadGlobalStep -> SenviaUiChrome.ACCENT_GOLD
                EngineEarMidiEngine.arpMode != EngineEarMidiEngine.ArpMode.OFF -> fifthsTint
                else -> SenviaUiChrome.PRIMARY_CYAN
            }
            canvas.drawRoundRect(rect, 3f * d, 3f * d, barFillPaint)
        }

        val hzNow = EngineEarMidiEngine.liveCutoffHz.roundToInt()
        val arpRoot = EngineEarMidiEngine.midiNoteName(EngineEarMidiEngine.currentFifthsRootNote())
        val hdr = if (enabled) {
            "PER-STEP FILTER CUTOFF MATRIX (200..4200 Hz • Live ${hzNow} Hz • 5ths Root $arpRoot)"
        } else {
            "PER-STEP FILTER CUTOFF MATRIX (BYPASSED • Tap CUTOFF pill to enable)"
        }
        canvas.drawText(hdr, 6f * d, 10.5f * d, labelPaint)
        canvas.drawRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, borderPaint)
    }

    private fun updateAtTouch(x: Float, y: Float) {
        val w = width.toFloat().coerceAtLeast(16f)
        val h = height.toFloat().coerceAtLeast(24f)
        val topPad = 14f * d
        val botPad = 3f * d
        val usableH = (h - topPad - botPad).coerceAtLeast(8f)
        val stepInPage = ((x / w) * EngineEarMidiEngine.STEPS_PER_PAGE).toInt()
            .coerceIn(0, EngineEarMidiEngine.STEPS_PER_PAGE - 1)
        val norm = (1f - ((y - topPad) / usableH)).coerceIn(0.05f, 1.0f)
        val gStep = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE + stepInPage
        EngineEarMidiEngine.setStepCutoff(gStep, norm)
        onCutoffEdited(gStep, norm)
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                updateAtTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return super.onTouchEvent(event)
    }
}
