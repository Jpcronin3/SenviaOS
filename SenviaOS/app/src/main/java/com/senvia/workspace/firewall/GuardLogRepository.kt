package com.senvia.workspace.firewall

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Synchronized, device-protected internal repository for security-sensitive Guard activity logs.
 *
 * Security invariants (Section 19):
 * - Authoritative log storage lives in internal device-protected storage (`deContext.filesDir/guard/`),
 *   never in world-writable shared `/sdcard/` storage.
 * - Append, tail-read, rotation, and clear operations share a single monitor lock so concurrent
 *   worker threads and UI clear actions cannot race or corrupt log lines.
 * - Shared external exports (`exportRedactedLog`) are explicit user actions and redact credentials,
 *   Basic-Auth userinfo, bearer tokens, and query secrets.
 */
object GuardLogRepository {
    private const val LOG_DIR_NAME = "guard"
    private const val LOG_FILE_NAME = "senvia_guard_activity.log"
    private const val ROTATED_FILE_NAME = "senvia_guard_activity.log.1"
    private const val MAX_LOG_BYTES = 512 * 1024L

    @Volatile private var cachedLogDir: File? = null
    private val inMemoryRing = ArrayDeque<String>(256)

    @Synchronized
    fun bindContext(context: Context) {
        if (cachedLogDir != null) return
        val deCtx = context.applicationContext.createDeviceProtectedStorageContext()
        val dir = File(deCtx.filesDir, LOG_DIR_NAME)
        runCatching { dir.mkdirs() }
        cachedLogDir = dir
    }

    @Synchronized
    fun authoritativeLogFile(context: Context? = null): File? {
        if (context != null) bindContext(context)
        val dir = cachedLogDir ?: return null
        if (!dir.isDirectory) runCatching { dir.mkdirs() }
        return File(dir, LOG_FILE_NAME)
    }

    @Synchronized
    fun append(context: Context?, tag: String, message: String): String {
        if (context != null) bindContext(context)
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val sanitizedMsg = message.replace('\r', ' ').replace('\n', ' ')
        val line = "$ts [GUARD/$tag] $sanitizedMsg"
        if (inMemoryRing.size >= 256) {
            inMemoryRing.removeFirst()
        }
        inMemoryRing.addLast(line)

        val file = authoritativeLogFile(context)
        if (file != null) {
            runCatching {
                if (file.isFile && file.length() > MAX_LOG_BYTES) {
                    val rotated = File(file.parentFile, ROTATED_FILE_NAME)
                    runCatching { rotated.delete() }
                    if (!file.renameTo(rotated)) {
                        file.copyTo(rotated, overwrite = true)
                        FileOutputStream(file, false).use { it.fd.sync() }
                    }
                }
                FileOutputStream(file, true).use { fos ->
                    fos.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                }
            }
        }
        return line
    }

    @Synchronized
    fun readTail(context: Context? = null, maxLines: Int = 220): String {
        if (context != null) bindContext(context)
        val capped = maxLines.coerceIn(1, 1000)
        val file = authoritativeLogFile(context)
        if (file != null && file.isFile) {
            val fromDisk = runCatching {
                val lines = file.readLines(StandardCharsets.UTF_8)
                if (lines.isEmpty()) "" else lines.takeLast(capped).joinToString("\n") + "\n"
            }.getOrDefault("")
            if (fromDisk.isNotBlank()) return fromDisk
        }
        if (inMemoryRing.isNotEmpty()) {
            return inMemoryRing.takeLast(capped).joinToString("\n") + "\n"
        }
        return "[GUARD /activity] Network testing, live socket monitor, SSRF CIDR validator & package dependency rules ready.\n"
    }

    @Synchronized
    fun clear(context: Context? = null): Boolean {
        if (context != null) bindContext(context)
        inMemoryRing.clear()
        val file = authoritativeLogFile(context) ?: return true
        val rotated = File(file.parentFile, ROTATED_FILE_NAME)
        return runCatching {
            if (rotated.isFile) rotated.delete()
            if (file.isFile) {
                FileOutputStream(file, false).use { fos ->
                    fos.write(ByteArray(0))
                    fos.fd.sync()
                }
            }
            true
        }.getOrDefault(false)
    }

    fun redactSensitiveTokens(raw: String): String =
        raw
            .replace(Regex("(https?://[^/:@\\s]+):[^@\\s]+@"), "$1:***@")
            .replace(Regex("(?i)(authorization|bearer|token|password|passwd|secret|api_key)\\s*[:=]\\s*\\S+"), "$1=[REDACTED]")

    @Synchronized
    fun exportRedactedLog(context: Context): SenviaGuardEngine.GuardOpResult {
        bindContext(context)
        val rawTail = readTail(context, maxLines = 1000)
        val redacted = redactSensitiveTokens(rawTail)
        val extDir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
        val targetDir = if ((extDir.isDirectory || runCatching { extDir.mkdirs() }.getOrDefault(false)) && extDir.canWrite()) {
            extDir
        } else {
            context.applicationContext.filesDir
        }
        val out = File(targetDir, "guard_activity_redacted_export.log")
        val tmp = File(targetDir, "guard_activity_redacted_export.log.tmp")
        return runCatching {
            val bytes = redacted.toByteArray(StandardCharsets.UTF_8)
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            val ok = if (tmp.renameTo(out)) {
                out.isFile
            } else {
                FileOutputStream(out).use { fos ->
                    fos.write(bytes)
                    fos.fd.sync()
                }
                tmp.delete()
                out.isFile
            }
            if (ok) {
                SenviaGuardEngine.GuardOpResult.Success("Exported redacted Guard log -> ${out.name}")
            } else {
                SenviaGuardEngine.GuardOpResult.Failure("Failed to persist redacted Guard log export")
            }
        }.getOrElse { err ->
            runCatching { tmp.delete() }
            SenviaGuardEngine.GuardOpResult.Failure("Redacted log export error: ${err.message}")
        }
    }
}
