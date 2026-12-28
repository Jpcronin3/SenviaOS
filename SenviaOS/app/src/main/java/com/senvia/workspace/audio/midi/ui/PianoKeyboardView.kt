package com.senvia.workspace.audio

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome

typealias PianoKeyboardView = PianoKeyboard18View

class PianoKeyboard18View(
    context: Context,
    private val onNoteTriggered: (Int) -> Unit,
) : View(context) {
    private val d = resources.displayMetrics.density
    private val keyRect = RectF()

    // Portrait: 18 chromatic keys = 1.5 octaves (11 white + 7 black: C..F+1)
    private val whiteSemis = intArrayOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17)
    private val blackSemis = intArrayOf(1, 3, 6, 8, 10, 13, 15)
    private val blackAfterWhiteIdx = intArrayOf(0, 1, 3, 4, 5, 7, 8)

    // Landscape: 30 chromatic keys = 2.5 octaves (18 white + 12 black: C..F+2)
    private val landscapeWhiteSemis = intArrayOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23, 24, 26, 28, 29)
    private val landscapeBlackSemis = intArrayOf(1, 3, 6, 8, 10, 13, 15, 18, 20, 22, 25, 27)
    private val landscapeBlackAfterWhiteIdx = intArrayOf(0, 1, 3, 4, 5, 7, 8, 10, 11, 12, 14, 15)

    private fun isLandscapeSpan(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || width > (520f * d)

    private fun activeWhiteSemis(): IntArray = if (isLandscapeSpan()) landscapeWhiteSemis else whiteSemis
    private fun activeBlackSemis(): IntArray = if (isLandscapeSpan()) landscapeBlackSemis else blackSemis
    private fun activeBlackAfterIdx(): IntArray = if (isLandscapeSpan()) landscapeBlackAfterWhiteIdx else blackAfterWhiteIdx

    var highlightedStepCursor: Int = 0
    var onPolyNoteDown: ((Int) -> Unit)? = null
    var onPolyNoteUp: ((Int) -> Unit)? = null
    private val pointerToMidiNote = HashMap<Int, Int>()
    private val heldMidiNotes = LinkedHashSet<Int>()
    private val multiTapTracker = com.senvia.workspace.ui.SenviaMultiTapTracker()
    private val bgPaint = Paint().apply { style = Paint.Style.FILL; color = 0xFF06161A.toInt() }
    private val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val blackFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pageDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * d
        color = 0xFF06161A.toInt()
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.0f * d
    }

    override fun isOpaque(): Boolean = true

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat().coerceAtLeast(18f)
        val h = height.toFloat().coerceAtLeast(24f)
        // Paint every pixel of the canvas opaque before drawing rounded key faces & gutters
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        labelPaint.typeface = SenviaPreferences.activeTypeface(context)

        val baseMidi = EngineEarMidiEngine.baseMidiNoteForOctave()
        val pressedMidi = EngineEarMidiEngine.activeKeyboardMidiNote
        val seqMidi = if (EngineEarMidiEngine.seqPlaying && EngineEarMidiEngine.seqNoteGateSamples > 0) {
            EngineEarMidiEngine.liveSequencerMidiNote
        } else -1

        // Collect all MIDI notes written onto the active page (`P1..P4`) + active step cursor note for current voice layer!
        val layerNotes = EngineEarMidiEngine.activeLayerNotes()
        val pageOff = EngineEarMidiEngine.activePage.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1) * EngineEarMidiEngine.STEPS_PER_PAGE
        val cursorStepNote = layerNotes[(pageOff + highlightedStepCursor.coerceIn(0, EngineEarMidiEngine.STEPS_PER_PAGE - 1))]
        val pageStepForNote = HashMap<Int, Int>()
        for (st in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            val n = layerNotes[pageOff + st]
            if (n >= 0 && !pageStepForNote.containsKey(n)) {
                pageStepForNote[n] = st + 1
            }
        }

        val whites = activeWhiteSemis()
        val blacks = activeBlackSemis()
        val blackAfter = activeBlackAfterIdx()
        val whiteW = w / whites.size.toFloat()
        val pad = 1.2f * d

        for (wi in whites.indices) {
            val semi = whites[wi]
            val midi = baseMidi + semi
            val inPageStep = pageStepForNote[midi]
            val isCursorKey = (!EngineEarMidiEngine.seqPlaying && midi == cursorStepNote)
            val left = wi * whiteW + pad * 0.5f
            val right = (wi + 1) * whiteW - pad * 0.5f
            keyRect.set(left, pad, right, h - pad)

            whiteFill.color = when {
                midi in heldMidiNotes || midi == pressedMidi -> SenviaUiChrome.PRIMARY_CYAN
                midi == seqMidi -> SenviaUiChrome.ACCENT_GOLD
                isCursorKey -> 0xFFA7EAF2.toInt()
                inPageStep != null -> 0xFFC5EEF2.toInt()
                else -> 0xFFE6F4F6.toInt()
            }
            canvas.drawRoundRect(keyRect, 5f * d, 5f * d, whiteFill)
            borderPaint.color = if (isCursorKey) SenviaUiChrome.ACCENT_GOLD else 0xFF06161A.toInt()
            borderPaint.strokeWidth = if (isCursorKey) 2.2f * d else 1.2f * d
            canvas.drawRoundRect(keyRect, 5f * d, 5f * d, borderPaint)
            borderPaint.strokeWidth = 1.2f * d
            borderPaint.color = 0xFF06161A.toInt()

            val cx = (left + right) * 0.5f
            if (inPageStep != null) {
                pageDotPaint.color = if (isCursorKey) SenviaUiChrome.ACCENT_GOLD else 0xFF0E7490.toInt()
                canvas.drawCircle(cx, h - 19f * d, 3.8f * d, pageDotPaint)
            }
            if (semi % 12 == 0 || semi % 12 == 5 || inPageStep != null) {
                labelPaint.color = 0xFF071E24.toInt()
                canvas.drawText(
                    EngineEarMidiEngine.midiNoteName(midi),
                    cx,
                    h - 5.8f * d,
                    labelPaint,
                )
            }
        }

        val blackW = whiteW * 0.62f
        val blackH = h * 0.59f
        for (bi in blacks.indices) {
            val semi = blacks[bi]
            val midi = baseMidi + semi
            val inPageStep = pageStepForNote[midi]
            val isCursorKey = (!EngineEarMidiEngine.seqPlaying && midi == cursorStepNote)
            val boundaryX = (blackAfter[bi] + 1) * whiteW
            val left = boundaryX - blackW * 0.5f
            val right = boundaryX + blackW * 0.5f
            keyRect.set(left, pad, right, blackH)

            blackFill.color = when {
                midi in heldMidiNotes || midi == pressedMidi -> SenviaUiChrome.ACCENT_GOLD
                midi == seqMidi -> SenviaUiChrome.PRIMARY_CYAN
                isCursorKey -> 0xFF1B5E68.toInt()
                inPageStep != null -> 0xFF123842.toInt()
                else -> 0xFF081418.toInt()
            }
            canvas.drawRoundRect(keyRect, 4f * d, 4f * d, blackFill)
            borderPaint.color = when {
                isCursorKey -> SenviaUiChrome.ACCENT_GOLD
                inPageStep != null -> SenviaUiChrome.PRIMARY_CYAN
                else -> SenviaUiChrome.BORDER_TEAL
            }
            canvas.drawRoundRect(keyRect, 4f * d, 4f * d, borderPaint)
            if (inPageStep != null) {
                pageDotPaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawCircle((left + right) * 0.5f, blackH - 8f * d, 3.2f * d, pageDotPaint)
            }
            borderPaint.color = 0xFF06161A.toInt()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        invalidate()
    }

    private fun hitSemitoneAt(x: Float, y: Float): Int {
        val whites = activeWhiteSemis()
        val blacks = activeBlackSemis()
        val blackAfter = activeBlackAfterIdx()
        val w = width.toFloat().coerceAtLeast(18f)
        val h = height.toFloat().coerceAtLeast(24f)
        val whiteW = w / whites.size.toFloat()
        val blackW = whiteW * 0.62f
        val blackH = h * 0.59f

        if (y <= blackH) {
            for (bi in blacks.indices) {
                val boundaryX = (blackAfter[bi] + 1) * whiteW
                if (x >= boundaryX - blackW * 0.5f && x <= boundaryX + blackW * 0.5f) {
                    return blacks[bi]
                }
            }
        }
        val wi = (x / whiteW).toInt().coerceIn(0, whites.lastIndex)
        return whites[wi]
    }

    private fun rebuildHeldNotesSet() {
        heldMidiNotes.clear()
        heldMidiNotes.addAll(pointerToMidiNote.values)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        val base = EngineEarMidiEngine.baseMidiNoteForOctave()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                EngineEarMidiEngine.ensureStarted(context)
                val pIdx = event.actionIndex
                val pid = event.getPointerId(pIdx)
                val px = event.getX(pIdx).coerceIn(0f, width.toFloat())
                val py = event.getY(pIdx).coerceIn(0f, height.toFloat())
                val dyn = multiTapTracker.registerTapDown(px, py, height.toFloat(), event, pIdx)
                val semi = hitSemitoneAt(px, py)
                val midi = base + semi
                pointerToMidiNote[pid] = midi
                rebuildHeldNotesSet()
                // Interpretive touch dynamics: vertical Y / pressure shapes formant brightness & velocity
                EngineEarMidiEngine.formantY = (EngineEarMidiEngine.formantY * 0.45f + dyn.timbreBrightness01 * 0.55f).coerceIn(0.10f, 1.0f)
                EngineEarMidiEngine.noteOnKeyboardPoly(midi)
                onPolyNoteDown?.invoke(midi)
                onNoteTriggered(midi)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                var changed = false
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val semi = hitSemitoneAt(event.getX(i).coerceIn(0f, width.toFloat()), event.getY(i).coerceIn(0f, height.toFloat()))
                    val midi = base + semi
                    val oldMidi = pointerToMidiNote[pid]
                    if (oldMidi != midi) {
                        pointerToMidiNote[pid] = midi
                        rebuildHeldNotesSet()
                        if (oldMidi != null && !pointerToMidiNote.containsValue(oldMidi)) {
                            EngineEarMidiEngine.noteOffKeyboardPoly(oldMidi)
                            onPolyNoteUp?.invoke(oldMidi)
                        }
                        EngineEarMidiEngine.noteOnKeyboardPoly(midi)
                        onPolyNoteDown?.invoke(midi)
                        onNoteTriggered(midi)
                        changed = true
                    }
                }
                if (changed) invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pIdx = event.actionIndex
                val pid = event.getPointerId(pIdx)
                val oldMidi = pointerToMidiNote.remove(pid)
                rebuildHeldNotesSet()
                if (oldMidi != null && !pointerToMidiNote.containsValue(oldMidi)) {
                    EngineEarMidiEngine.noteOffKeyboardPoly(oldMidi)
                    onPolyNoteUp?.invoke(oldMidi)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pointerToMidiNote.clear()
                val released = heldMidiNotes.toList()
                heldMidiNotes.clear()
                EngineEarMidiEngine.releaseAllKeyboardPolyNotes()
                for (m in released) onPolyNoteUp?.invoke(m)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
