package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale

class FormantXYPadView(context: Context, private val onActivated: () -> Unit) : View(context) {
    private val d = resources.displayMetrics.density
    private val bgPaint = Paint().apply { style = Paint.Style.FILL; color = 0xFF051115.toInt() }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d; color = 0xFF1A464D.toInt() }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * d; color = SenviaUiChrome.PRIMARY_CYAN }
    private val puckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = SenviaUiChrome.ACCENT_GOLD }
    private val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * d; color = SenviaUiChrome.TEXT_ICE }

    override fun isOpaque(): Boolean = true

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        txtPaint.typeface = SenviaPreferences.activeTypeface(context)
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        for (k in 1..3) {
            canvas.drawLine(w * k / 4f, 0f, w * k / 4f, h, gridPaint)
            canvas.drawLine(0f, h * k / 4f, w, h * k / 4f, gridPaint)
        }
        val inst = EngineEarMidiEngine.activeInstrument
        val bypassed = EngineEarMidiEngine.formantBypass
        val hdrLine = if (bypassed) {
            "${inst.shortTitle.uppercase(Locale.US)} • FORMANT BYPASSED (PURE TONE — TAP PAD TO TRIGGER NOTE)"
        } else {
            "${inst.shortTitle.uppercase(Locale.US)} • ${inst.xyHint}"
        }
        txtPaint.color = if (bypassed) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE
        canvas.drawText(hdrLine, 10f * d, 17f * d, txtPaint)
        txtPaint.color = SenviaUiChrome.TEXT_ICE
        if (inst == EngineEarMidiEngine.InstrumentPreset.VOX_FORMANT) {
            canvas.drawText("[I]", w * 0.10f, h * 0.34f, txtPaint)
            canvas.drawText("[E]", w * 0.42f, h * 0.40f, txtPaint)
            canvas.drawText("[A]", w * 0.80f, h * 0.56f, txtPaint)
            canvas.drawText("[O]", w * 0.62f, h * 0.80f, txtPaint)
            canvas.drawText("[U]", w * 0.14f, h * 0.88f, txtPaint)
        }

        val cx = EngineEarMidiEngine.formantX * w
        val cy = (1f - EngineEarMidiEngine.formantY) * h
        canvas.drawLine(cx, 0f, cx, h, crossPaint)
        canvas.drawLine(0f, cy, w, cy, crossPaint)
        canvas.drawCircle(cx, cy, if (EngineEarMidiEngine.padGate) 9f * d else 5.5f * d, puckPaint)
        canvas.drawRect(1f, 1f, w - 1f, h - 1f, crossPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        val pIdx = event.actionIndex
        val nx = (event.getX(pIdx) / w).coerceIn(0f, 1f)
        val ny = (1f - (event.getY(pIdx) / h)).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                EngineEarMidiEngine.ensureStarted(context)
                val multiRatio = event.pointerCount.coerceIn(1, 4)
                val effY = (ny * (0.85f + 0.05f * multiRatio)).coerceIn(0f, 1f)
                EngineEarMidiEngine.setPadTouch(true, nx, effY)
                if (event.pointerCount >= 2) {
                    val fifthMidi = (EngineEarMidiEngine.baseMidiNoteForOctave() + 7).coerceIn(36, 96)
                    EngineEarMidiEngine.noteOnKeyboardPoly(fifthMidi)
                }
                onActivated()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val x0 = (event.getX(0) / w).coerceIn(0f, 1f)
                val y0 = (1f - (event.getY(0) / h)).coerceIn(0f, 1f)
                EngineEarMidiEngine.setPadTouch(true, x0, y0)
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) {
                    val fifthMidi = (EngineEarMidiEngine.baseMidiNoteForOctave() + 7).coerceIn(36, 96)
                    EngineEarMidiEngine.noteOffKeyboardPoly(fifthMidi)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                EngineEarMidiEngine.setPadTouch(false, nx, ny)
                val fifthMidi = (EngineEarMidiEngine.baseMidiNoteForOctave() + 7).coerceIn(36, 96)
                EngineEarMidiEngine.noteOffKeyboardPoly(fifthMidi)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
