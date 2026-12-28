package com.senvia.workspace.files

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Crash-Hardened Sovereign Line-Numbered Text & Code Editor View (`v1.2.9`).
 *
 * NOTE ON ANDROID AOSP LIFECYCLE: `EditText(context)` -> `TextView(context)` invokes
 * `setText("")` -> `onTextChanged` / `onSelectionChanged` BEFORE subclass field initializers
 * execute. All overridden hooks guard on `viewConstructed` (and lazy/nullable check) so
 * `super(context)` never touches an uninitialized `Paint` or `Rect`.
 */
class LineNumberedEditText(context: Context) : EditText(context) {

    private var viewConstructed: Boolean = false

    private val gutterBgPaint: Paint = Paint().apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#040D11")
    }
    private val gutterRulePaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = SenviaUiChrome.BORDER_TEAL
    }
    private val activeLinePaint: Paint = Paint().apply {
        style = Paint.Style.FILL
        color = 0x26195863
    }
    private val lineNumberPaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.RIGHT
        color = SenviaUiChrome.MUTED_SLATE
    }
    private val lineBoundsRect: Rect = Rect()

    var wordWrapEnabled: Boolean = false
        private set

    private var gutterWidthPx: Int = 88
    var onCursorOrStatsChanged: (() -> Unit)? = null

    init {
        this.gravity = Gravity.TOP or Gravity.START
        this.typeface = Typeface.MONOSPACE
        this.textSize = 13f
        this.minLines = 10
        this.setTextColor(SenviaUiChrome.TEXT_ICE)
        this.setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        this.setBackgroundColor(Color.parseColor("#061317"))
        this.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        this.isSingleLine = false
        this.setHorizontallyScrolling(true)
        this.setLineSpacing(0f, 1.16f)
        viewConstructed = true
        recomputeGutterPadding()
    }

    fun setWordWrap(enabled: Boolean) {
        wordWrapEnabled = enabled
        this.setHorizontallyScrolling(!enabled)
        this.requestLayout()
        this.invalidate()
    }

    fun applyEditorFontSp(sp: Float) {
        val clamped = sp.coerceIn(9.5f, 24f)
        this.textSize = clamped
        recomputeGutterPadding()
        this.requestLayout()
        this.invalidate()
    }

    fun countLogicalLines(): Int {
        val raw = this.text?.toString().orEmpty()
        if (raw.isEmpty()) return 1
        var count = 1
        for (i in 0 until raw.length) {
            if (raw[i] == '\n') count++
        }
        return count
    }

    fun cursorLineCol(): Pair<Int, Int> {
        val raw = this.text?.toString().orEmpty()
        val sel = this.selectionStart.coerceIn(0, raw.length)
        var ln = 1
        var lastNewlineIdx = -1
        for (i in 0 until sel) {
            if (raw[i] == '\n') {
                ln++
                lastNewlineIdx = i
            }
        }
        val col = sel - lastNewlineIdx
        return ln to col
    }

    fun gotoLine(targetOneBased: Int): Boolean {
        val raw = this.text?.toString().orEmpty()
        val target = targetOneBased.coerceAtLeast(1)
        var curLn = 1
        var offset = 0
        while (offset < raw.length && curLn < target) {
            if (raw[offset] == '\n') curLn++
            offset++
        }
        val safeOffset = offset.coerceIn(0, raw.length)
        this.requestFocus()
        this.setSelection(safeOffset)
        this.invalidate()
        onCursorOrStatsChanged?.invoke()
        return curLn == target
    }

    fun findNextText(query: String): Int {
        if (query.isEmpty()) return -1
        val raw = this.text?.toString().orEmpty()
        if (raw.isEmpty()) return -1
        val startFrom = this.selectionEnd.coerceIn(0, raw.length)
        var idx = raw.indexOf(query, startIndex = startFrom, ignoreCase = true)
        if (idx < 0 && startFrom > 0) {
            idx = raw.indexOf(query, startIndex = 0, ignoreCase = true)
        }
        if (idx >= 0) {
            this.requestFocus()
            this.setSelection(idx, (idx + query.length).coerceAtMost(raw.length))
            this.invalidate()
            onCursorOrStatsChanged?.invoke()
        }
        return idx
    }

    fun recomputeGutterPadding() {
        if (!viewConstructed) return
        val digits = max(3, countLogicalLines().toString().length)
        val scaledPx = (this.textSize * 0.86f).coerceAtLeast(18f)
        lineNumberPaint.textSize = scaledPx
        val charW = lineNumberPaint.measureText("8")
        val desired = (digits * charW + 28f).roundToInt().coerceAtLeast(74)
        if (desired != gutterWidthPx || this.paddingLeft != desired + 16) {
            gutterWidthPx = desired
            this.setPadding(gutterWidthPx + 16, 16, 20, 28)
        }
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!viewConstructed) return
        this.invalidate()
        onCursorOrStatsChanged?.invoke()
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        if (!viewConstructed) return
        recomputeGutterPadding()
        onCursorOrStatsChanged?.invoke()
    }

    override fun onDraw(canvas: Canvas) {
        if (!viewConstructed) {
            super.onDraw(canvas)
            return
        }
        recomputeGutterPadding()
        val sx = this.scrollX.toFloat()
        val sy = this.scrollY.toFloat()
        val viewH = max(this.height, this.measuredHeight).toFloat()
        val viewW = max(this.width, this.measuredWidth).toFloat()
        val gutterRight = sx + gutterWidthPx.toFloat()

        val lay = this.layout
        val raw = this.text?.toString().orEmpty()
        val selPos = this.selectionStart.coerceIn(0, raw.length)
        val activeVisualLine = lay?.getLineForOffset(selPos) ?: 0

        if (lay != null && this.lineCount > 0 && activeVisualLine in 0 until this.lineCount) {
            this.getLineBounds(activeVisualLine, lineBoundsRect)
            canvas.drawRect(
                sx,
                lineBoundsRect.top.toFloat(),
                sx + viewW,
                lineBoundsRect.bottom.toFloat(),
                activeLinePaint,
            )
        }

        super.onDraw(canvas)

        canvas.drawRect(sx, sy, gutterRight, sy + viewH, gutterBgPaint)
        gutterRulePaint.color = SenviaUiChrome.BORDER_TEAL
        canvas.drawLine(gutterRight, sy, gutterRight, sy + viewH, gutterRulePaint)

        if (lay == null) return
        val totalVis = this.lineCount
        if (totalVis <= 0) return

        val minVisY = sy - this.lineHeight * 2f
        val maxVisY = sy + viewH + this.lineHeight * 2f
        val numX = gutterRight - 12f

        var logicalLine = 1
        for (vLine in 0 until totalVis) {
            val lineStart = lay.getLineStart(vLine)
            val isLogicalHead = (vLine == 0) || (lineStart > 0 && lineStart <= raw.length && raw[lineStart - 1] == '\n')
            if (vLine > 0 && isLogicalHead) {
                logicalLine++
            }
            val baseline = this.getLineBounds(vLine, lineBoundsRect)
            if (lineBoundsRect.bottom.toFloat() < minVisY || lineBoundsRect.top.toFloat() > maxVisY) {
                continue
            }
            val isCursorLine = (vLine == activeVisualLine)
            if (isLogicalHead) {
                lineNumberPaint.color = if (isCursorLine) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
                lineNumberPaint.isFakeBoldText = isCursorLine
                canvas.drawText(logicalLine.toString(), numX, baseline.toFloat(), lineNumberPaint)
            } else {
                lineNumberPaint.color = SenviaUiChrome.MUTED_SLATE
                lineNumberPaint.isFakeBoldText = false
                canvas.drawText("·", numX, baseline.toFloat(), lineNumberPaint)
            }
        }
    }
}
