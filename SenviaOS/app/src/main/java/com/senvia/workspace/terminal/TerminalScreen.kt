package com.senvia.workspace.terminal

/**
 * In-surface ANSI/VT100 screen buffer that keeps the active prompt line, live input buffer,
 * and block cursor (`█`) linked inside the terminal surface rather than breaking out into a detached box.
 */
class TerminalScreen(private val maxScrollbackLines: Int = 1200) {
    private val lines = ArrayList<StringBuilder>().apply { add(StringBuilder()) }
    private var inEscape = false
    private var inOsc = false
    private val escBuf = StringBuilder()

    @Synchronized
    fun appendUtf8(text: String) {
        for (ch in text) {
            if (inOsc) {
                // Swallow Operating System Command (`ESC ] ... BEL` or `ESC \`)
                if (ch == '\u0007' || ch == '\n') {
                    inOsc = false
                }
                continue
            }
            if (inEscape) {
                escBuf.append(ch)
                if (escBuf.length == 1 && ch == ']') {
                    inEscape = false
                    inOsc = true
                    escBuf.clear()
                    continue
                }
                if (ch in '@'..'~' && escBuf.length >= 2) {
                    if (escBuf.endsWith("2J") || escBuf.endsWith("c") || escBuf.endsWith("H")) {
                        if (escBuf.endsWith("2J") || escBuf.endsWith("c")) {
                            lines.clear()
                            lines.add(StringBuilder())
                        }
                    }
                    escBuf.clear()
                    inEscape = false
                } else if (escBuf.length > 32) {
                    escBuf.clear()
                    inEscape = false
                }
                continue
            }
            when (ch) {
                '\u001b' -> { inEscape = true; escBuf.clear() }
                '\r' -> Unit
                '\u0007' -> Unit
                '\n' -> {
                    lines.add(StringBuilder())
                    while (lines.size > maxScrollbackLines) lines.removeAt(0)
                }
                '\b', '\u007f' -> {
                    val cur = lines.last()
                    if (cur.isNotEmpty()) cur.deleteCharAt(cur.length - 1)
                }
                else -> if (ch >= ' ' || ch == '\t') lines.last().append(ch)
            }
        }
    }

    /**
     * Renders the terminal scrollback with the live composing input and `█` block cursor
     * spliced directly onto the active prompt tail so focus never visually leaves the shell.
     */
    @Synchronized
    fun renderWithInlineCursor(liveBuffer: String, cursorPos: Int, showCursor: Boolean = true): String {
        val sb = StringBuilder(lines.size * 48 + liveBuffer.length + 8)
        val lastIdx = lines.lastIndex
        for (i in 0 until lastIdx) {
            sb.append(lines[i]).append('\n')
        }
        val promptTail = lines[lastIdx]
        sb.append(promptTail)

        val clampedCursor = cursorPos.coerceIn(0, liveBuffer.length)
        if (showCursor) {
            sb.append(liveBuffer.substring(0, clampedCursor))
            sb.append('█')
            if (clampedCursor < liveBuffer.length) {
                sb.append(liveBuffer.substring(clampedCursor))
            }
        } else {
            sb.append(liveBuffer)
        }
        return sb.toString()
    }

    @Synchronized
    fun snapshotText(): String = lines.joinToString("\n") { it.toString() }
}
