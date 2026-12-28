package com.senvia.workspace.sky

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import java.io.File

/**
 * Developer switches for the sky renderers, active only in debuggable builds. Create/delete marker files with
 * `adb shell run-as com.senvia.workspace touch files/sky_debug_clear` (force a perfectly clear sky, ignoring
 * the live weather overcast) and `... rm files/sky_debug_clear`.
 */
object SenviaSkyDebug {
    @Volatile private var dir: File? = null
    @Volatile var forceClear: Boolean = false
        private set
    private var lastPollMs = 0L

    fun init(context: Context) {
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        dir = if (debuggable) context.filesDir else null
    }

    fun poll() {
        val d = dir ?: return
        val now = SystemClock.uptimeMillis()
        if (now - lastPollMs < 1500L) return
        lastPollMs = now
        forceClear = File(d, "sky_debug_clear").exists()
    }
}
