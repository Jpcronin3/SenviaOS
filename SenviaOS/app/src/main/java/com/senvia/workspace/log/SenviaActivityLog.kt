package com.senvia.workspace.log

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Systemwide Activity Log (`v1.8.5`) feeding Terminal Space 1 in real time.
 * Aggregates Senvia subsystem events (SSH, Binary Stager, Network HTTP/TLS, Guard VPN,
 * Sentia LLM, EngineEar Arbitrator, Keypad Messaging) + live Android `logcat` stream.
 */
object SenviaActivityLog {

    enum class Tag(val code: String) {
        SYS("SYS"),
        SSH("SSH"),
        STAGE("STAGE"),
        NET("NET"),
        GUARD("GUARD"),
        LLM("LLM"),
        EAR("EAR"),
        MSG("MSG"),
        LOGCAT("LOGCAT"),
    }

    data class Entry(
        val seq: Long,
        val timeStr: String,
        val tag: Tag,
        val message: String,
    ) {
        fun formatted(): String = "$timeStr [${tag.code.padEnd(6, ' ')}] $message"
    }

    fun interface Listener {
        fun onLogUpdated()
    }

    private const val MAX_ENTRIES = 600
    private val entries = ArrayList<Entry>(MAX_ENTRIES + 16)
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val started = AtomicBoolean(false)
    @Volatile var includeLogcatStream: Boolean = true
    @Volatile var paused: Boolean = false
    private var nextSeq = 1L

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        emit(Tag.SYS, "SenviaOS v1.8.5 Systemwide Activity Log online (uid=${android.os.Process.myUid()})")
        startLogcatCollector(appCtx)
    }

    fun addListener(l: Listener) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun emit(tag: Tag, message: String) {
        val clean = message.replace('\r', ' ').trim()
        if (clean.isEmpty()) return
        val nowStr = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val entry: Entry = synchronized(entries) {
            val created = Entry(nextSeq++, nowStr, tag, clean)
            entries.add(created)
            while (entries.size > MAX_ENTRIES) {
                entries.removeAt(0)
            }
            created
        }
        appendPersistentLine(entry.formatted())
        if (!paused) {
            for (l in listeners) {
                runCatching { l.onLogUpdated() }
            }
        }
    }

    fun clear() {
        synchronized(entries) {
            entries.clear()
        }
        emit(Tag.SYS, "Cleared Systemwide Activity Log buffer")
    }

    fun renderFiltered(filterGroup: String): String {
        val snap: List<Entry> = synchronized(entries) { ArrayList(entries) }
        val sb = StringBuilder(snap.size * 64 + 64)
        for (e in snap) {
            if (!includeLogcatStream && e.tag == Tag.LOGCAT) continue
            val keep = when (filterGroup) {
                "SSH" -> e.tag == Tag.SSH || e.tag == Tag.SYS
                "STAGE" -> e.tag == Tag.STAGE || e.tag == Tag.NET
                "AI_GUARD" -> e.tag == Tag.LLM || e.tag == Tag.EAR || e.tag == Tag.GUARD || e.tag == Tag.MSG
                "LOGCAT" -> e.tag == Tag.LOGCAT
                else -> true
            }
            if (keep) {
                sb.append(e.formatted()).append('\n')
            }
        }
        if (sb.isEmpty()) {
            sb.append("-- Waiting for events in filter [$filterGroup] --\n")
        }
        return sb.toString()
    }

    private fun appendPersistentLine(line: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) return
            val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
            if (dir.isDirectory || dir.mkdirs()) {
                val f = File(dir, "senvia_activity.log")
                if (f.exists() && f.length() > 512 * 1024L) {
                    val bak = File(dir, "senvia_activity.log.1")
                    bak.delete()
                    f.renameTo(bak)
                }
                FileOutputStream(f, true).use { fos ->
                    fos.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                }
            }
        }
    }

    private fun startLogcatCollector(context: Context) {
        Thread({
            val hasRootLogcat = runCatching {
                val p = ProcessBuilder("su", "-c", "id -u").start()
                val out = p.inputStream.bufferedReader().readText().trim()
                p.waitFor() == 0 && out == "0"
            }.getOrDefault(false)

            val cmd = if (hasRootLogcat) {
                emit(Tag.SYS, "Attaching root systemwide logcat stream (all processes)")
                listOf("su", "-c", "logcat -v brief -T 25 *:I")
            } else {
                emit(Tag.SYS, "Attaching user-space logcat + kernel telemetry stream")
                listOf("/system/bin/logcat", "-v", "brief", "-T", "25", "*:I")
            }

            runCatching {
                val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
                proc.inputStream.bufferedReader(StandardCharsets.UTF_8).useLines { seq ->
                    var throttle = 0L
                    for (raw in seq) {
                        val trimmed = raw.trim()
                        if (trimmed.isEmpty() || trimmed.startsWith("--------- beginning")) continue
                        if (trimmed.contains("Choreographer") || trimmed.contains("ViewRootImpl")) continue
                        val now = System.currentTimeMillis()
                        if (now - throttle >= 60L || trimmed.contains("senvia", ignoreCase = true) || trimmed.startsWith("E/")) {
                            throttle = now
                            emit(Tag.LOGCAT, trimmed.take(200))
                        }
                    }
                }
            }.onFailure { err ->
                emit(Tag.SYS, "Logcat stream fallback (${err.message ?: "restricted"}); Senvia internal bus active")
            }
            if (context.packageName.isEmpty()) Unit
        }, "senvia-activity-logcat").apply { isDaemon = true; start() }
    }
}
