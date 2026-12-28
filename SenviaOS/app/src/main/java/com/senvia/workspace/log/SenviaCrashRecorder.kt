package com.senvia.workspace.log

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-Wide Crash & UI-Callback Fault Recorder for SenviaOS.
 *
 * Captures uncaught exceptions on ANY thread (`Thread.UncaughtExceptionHandler`) as well as
 * non-fatal guarded UI/dialog callback exceptions, persisting structured reports (with active
 * screen breadcrumbs, navigation history, JVM/heap pressure, and full cause stack traces) to:
 *   1. App-private internal storage: `filesDir/logs/crash_last.txt` & rolling `crash_history.log`
 *      (always writable even under strict SELinux / zero storage permissions)
 *   2. Shared workspace mirror: `/storage/emulated/0/Senvia/Logs/crash_last.txt` & `crash_history.log`
 *      (when writable, inspectable from Files, Terminal, or ADB)
 */
object SenviaCrashRecorder {

    private const val MAX_HISTORY_BYTES = 131_072
    private const val MAX_BREADCRUMBS = 24
    private val installed = AtomicBoolean(false)
    private val breadcrumbs = ConcurrentLinkedDeque<String>()

    @Volatile var activeScreenName: String = "boot"
        private set

    fun markScreenEvent(screenName: String, lifecycleOrNavEvent: String) {
        activeScreenName = screenName
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        breadcrumbs.addLast("$ts [$screenName] $lifecycleOrNavEvent")
        while (breadcrumbs.size > MAX_BREADCRUMBS) {
            breadcrumbs.pollFirst()
        }
    }

    fun installGlobalHandler(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val report = formatDiagnosticsReport(
                    context = appCtx,
                    kind = "UNCAUGHT_FATAL_CRASH",
                    threadName = thread.name,
                    where = activeScreenName,
                    throwable = throwable,
                )
                persistReportAtomically(appCtx, report)
            }
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, throwable)
            }
        }
    }

    fun recordGuardedUiFault(context: Context, where: String, throwable: Throwable) {
        val appCtx = context.applicationContext
        runCatching {
            val report = formatDiagnosticsReport(
                context = appCtx,
                kind = "GUARDED_NON_FATAL_UI_FAULT",
                threadName = Thread.currentThread().name,
                where = where,
                throwable = throwable,
            )
            persistReportAtomically(appCtx, report)
            SenviaActivityLog.emit(
                SenviaActivityLog.Tag.STAGE,
                "Guarded UI fault in $where: ${throwable.javaClass.simpleName}: ${throwable.message}",
            )
        }
    }

    fun internalLastCrashFile(context: Context): File =
        File(File(context.applicationContext.filesDir, "logs"), "crash_last.txt")

    fun internalHistoryFile(context: Context): File =
        File(File(context.applicationContext.filesDir, "logs"), "crash_history.log")

    fun sharedLogsDir(): File =
        File(Environment.getExternalStorageDirectory(), "Senvia/Logs")

    fun hasRecordedCrash(context: Context): Boolean {
        val f = internalLastCrashFile(context)
        if (f.isFile && f.length() > 16L) return true
        val ext = File(sharedLogsDir(), "crash_last.txt")
        return ext.isFile && ext.length() > 16L
    }

    fun readLatestCrashReport(context: Context): String {
        val internal = internalLastCrashFile(context)
        if (internal.isFile && internal.length() > 0L) {
            return runCatching { internal.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        }
        val ext = File(sharedLogsDir(), "crash_last.txt")
        if (ext.isFile && ext.length() > 0L) {
            return runCatching { ext.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        }
        return "No crashes or guarded UI faults recorded.\n\nActive screen: $activeScreenName\nRecent navigation breadcrumbs:\n" +
            breadcrumbs.joinToString("\n").ifBlank { "(none yet)" }
    }

    fun readCrashHistory(context: Context): String {
        val hist = internalHistoryFile(context)
        if (hist.isFile && hist.length() > 0L) {
            return runCatching { hist.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        }
        return readLatestCrashReport(context)
    }

    fun clearCrashLogs(context: Context) {
        runCatching { internalLastCrashFile(context).delete() }
        runCatching { internalHistoryFile(context).delete() }
        runCatching { File(sharedLogsDir(), "crash_last.txt").delete() }
        runCatching { File(sharedLogsDir(), "crash_history.log").delete() }
    }

    fun showCrashLogViewerDialog(activity: Activity, onCleared: (() -> Unit)? = null) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val tf = SenviaPreferences.activeTypeface(activity)
        val reportText = readCrashHistory(activity)

        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 18, 28, 14)
        }
        val tv = TextView(activity).apply {
            typeface = tf
            textSize = 10.6f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setTextIsSelectable(true)
            text = reportText
        }
        val hScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = true
            addView(tv)
        }
        col.addView(hScroll)
        scroll.addView(col)

        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle("SenviaOS Crash & Fault Diagnostics")
                .setView(scroll)
                .setPositiveButton("Copy Log") { _, _ ->
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("senvia_crash_log", reportText))
                    Toast.makeText(activity, "Copied crash log to clipboard", Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton("Clear Logs") { _, _ ->
                    clearCrashLogs(activity)
                    Toast.makeText(activity, "Cleared recorded crash logs", Toast.LENGTH_SHORT).show()
                    onCleared?.invoke()
                }
                .setNegativeButton("Close", null)
        }
    }

    private fun formatDiagnosticsReport(
        context: Context,
        kind: String,
        threadName: String,
        where: String,
        throwable: Throwable,
    ): String {
        val ts = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val maxMb = rt.maxMemory() / (1024L * 1024L)
        val sw = StringWriter()
        PrintWriter(sw).use { pw -> throwable.printStackTrace(pw) }
        val crumbs = breadcrumbs.toList().joinToString("\n  ")

        return buildString {
            appendLine("======================================================================")
            appendLine("SENVIAOS DIAGNOSTIC REPORT [$kind]")
            appendLine("Timestamp:     $ts")
            appendLine("Version:       ${SenviaAppVersion.fullVersionName(context)}")
            appendLine("Device / SDK:  ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT} • ${Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64"})")
            appendLine("Active Screen: $where")
            appendLine("Thread:        $threadName")
            appendLine("JVM Heap:      ${usedMb} MB used / ${maxMb} MB max")
            appendLine("Breadcrumbs:")
            appendLine("  ${crumbs.ifBlank { "(none)" }}")
            appendLine("Stack Trace:")
            append(sw.toString().trim())
            appendLine()
            appendLine("======================================================================")
        }
    }

    @Synchronized
    private fun persistReportAtomically(context: Context, report: String) {
        val bytes = (report + "\n").toByteArray(StandardCharsets.UTF_8)
        val logsDir = File(context.applicationContext.filesDir, "logs").apply { mkdirs() }
        val lastTmp = File(logsDir, ".crash_last.txt.tmp")
        val lastDest = File(logsDir, "crash_last.txt")
        lastTmp.writeBytes(bytes)
        if (!lastTmp.renameTo(lastDest)) {
            lastDest.writeBytes(bytes)
            lastTmp.delete()
        }

        val histFile = File(logsDir, "crash_history.log")
        val prevBytes = if (histFile.isFile) runCatching { histFile.readBytes() }.getOrDefault(ByteArray(0)) else ByteArray(0)
        val combined = bytes + prevBytes
        val capped = if (combined.size > MAX_HISTORY_BYTES) combined.copyOfRange(0, MAX_HISTORY_BYTES) else combined
        val histTmp = File(logsDir, ".crash_history.log.tmp")
        histTmp.writeBytes(capped)
        if (!histTmp.renameTo(histFile)) {
            histFile.writeBytes(capped)
            histTmp.delete()
        }

        // Best-effort mirror to /storage/emulated/0/Senvia/Logs/ for Files/Terminal/ADB inspection
        runCatching {
            val extDir = sharedLogsDir()
            if (extDir.isDirectory || extDir.mkdirs()) {
                if (extDir.canWrite()) {
                    File(extDir, "crash_last.txt").writeBytes(bytes)
                    File(extDir, "crash_history.log").writeBytes(capped)
                }
            }
        }
    }
}
