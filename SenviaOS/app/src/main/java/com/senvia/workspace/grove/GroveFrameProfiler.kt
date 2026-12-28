package com.senvia.workspace.grove

import android.util.Log

/**
 * Lightweight per-pass frame profiler for the Grove software renderer.
 *
 * Usage: call [begin] at the start of a frame, [mark] after each pass (the time since the previous mark is
 * attributed to the given label), and [end] when the frame finishes. Every [LOG_INTERVAL_NS] the averaged
 * per-pass milliseconds are written to logcat under the tag `SenviaProf`, sorted by cost.
 *
 * Enabled only when [enabled] is true (debug builds), so release builds pay nothing but a boolean check.
 */
object GroveFrameProfiler {
    @Volatile var enabled: Boolean = false
    private const val TAG = "SenviaProf"
    private const val LOG_INTERVAL_NS = 3_000_000_000L

    private val acc = LinkedHashMap<String, Long>()
    private var frames = 0
    private var last = 0L
    private var frameStart = 0L
    private var totalNs = 0L
    private var lastLog = 0L

    fun begin() {
        if (!enabled) return
        val now = System.nanoTime()
        frameStart = now
        last = now
        if (lastLog == 0L) lastLog = now
    }

    fun mark(label: String) {
        if (!enabled) return
        val now = System.nanoTime()
        acc[label] = (acc[label] ?: 0L) + (now - last)
        last = now
    }

    /** Adds [ns] nanoseconds to a sub-label without moving the pass marker (used for nested breakdowns). */
    fun addSub(label: String, ns: Long) {
        if (!enabled) return
        val k = "~$label"
        acc[k] = (acc[k] ?: 0L) + ns
    }

    fun end() {
        if (!enabled) return
        val now = System.nanoTime()
        mark("zz_tail")
        frames++
        totalNs += now - frameStart
        if (now - lastLog >= LOG_INTERVAL_NS && frames > 0) {
            val f = frames.toFloat()
            val sb = StringBuilder()
            sb.append("frames=").append(frames)
                .append(" avgFrameMs=").append("%.1f".format(totalNs / f / 1.0e6f))
                .append(" | ")
            acc.entries.sortedByDescending { it.value }.take(30).forEach {
                sb.append(it.key).append('=').append("%.1f".format(it.value / f / 1.0e6f)).append("ms ")
            }
            Log.i(TAG, sb.toString())
            acc.clear()
            frames = 0
            totalNs = 0L
            lastLog = now
        }
    }
}
