package com.senvia.workspace.docs

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.min
import org.json.JSONObject

/**
 * Explicit trust-gated, bounded-output, timeout-enforced shell execution boundary
 * for `SHELL_OUTPUT_PAGE` custom tiles.
 *
 * Security invariants:
 * - Commands never auto-run on tile open; caller must trigger `runCommandAsync` explicitly.
 * - Trust is keyed by `tileId -> sha256("$kind\n${payload.trim()}")` in internal `filesDir`,
 *   so editing a command or importing an external registry with the same `tileId` invalidates trust.
 * - Duplicate concurrent executions for the same `tileId` are suppressed.
 * - Stdout/stderr capture is bounded (`MAX_OUTPUT_BYTES`) and execution is bounded (`DEFAULT_TIMEOUT_MS`).
 */
object ShellTileRunner {
    const val DEFAULT_TIMEOUT_MS = 12_000L
    const val MAX_OUTPUT_BYTES = 64 * 1024
    private const val TRUST_STORE_FILE = "senvia_shell_tile_trust.json"
    private const val TRUST_SCHEMA_VERSION = 1

    data class ShellRunOutcome(
        val exitCode: Int,
        val timedOut: Boolean,
        val cancelled: Boolean,
        val truncated: Boolean,
        val duplicateSuppressed: Boolean,
        val durationMs: Long,
        val outputText: String,
    )

    private val runnerPool = Executors.newCachedThreadPool()
    private val activeProcesses = ConcurrentHashMap<String, Process>()
    private val cancelledTiles = ConcurrentHashMap.newKeySet<String>()

    fun computePayloadDigest(kind: String, payload: String): String {
        val canonical = "${kind.trim().uppercase(Locale.US)}\n${payload.trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun trustFile(context: Context): File =
        File(context.applicationContext.filesDir, TRUST_STORE_FILE)

    @Synchronized
    private fun loadTrustMap(context: Context): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val f = trustFile(context)
        if (!f.isFile) return out
        runCatching {
            val root = JSONObject(f.readText(StandardCharsets.UTF_8))
            val entries = root.optJSONObject("trustedDigests") ?: return out
            val keys = entries.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = entries.optString(k, "").trim()
                if (k.isNotBlank() && v.length == 64) {
                    out[k] = v
                }
            }
        }
        return out
    }

    @Synchronized
    private fun saveTrustMap(context: Context, map: Map<String, String>): Boolean {
        val f = trustFile(context)
        val parent = f.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val tmp = File(parent, "${f.name}.tmp")
        val entriesObj = JSONObject()
        for ((k, v) in map) {
            entriesObj.put(k, v)
        }
        val root = JSONObject().apply {
            put("schemaVersion", TRUST_SCHEMA_VERSION)
            put("updatedAtMs", System.currentTimeMillis())
            put("trustedDigests", entriesObj)
        }
        return runCatching {
            FileOutputStream(tmp).use { fos ->
                fos.write((root.toString(2) + "\n").toByteArray(StandardCharsets.UTF_8))
                fos.fd.sync()
            }
            if (tmp.renameTo(f)) {
                true
            } else {
                FileOutputStream(f).use { fos ->
                    fos.write(tmp.readBytes())
                    fos.fd.sync()
                }
                tmp.delete()
                f.isFile && f.length() > 0L
            }
        }.getOrElse {
            runCatching { tmp.delete() }
            false
        }
    }

    @Synchronized
    fun isTileTrusted(context: Context, tileId: String, kind: String, payload: String): Boolean {
        if (tileId.isBlank() || payload.isBlank()) return false
        val expected = computePayloadDigest(kind, payload)
        val stored = loadTrustMap(context)[tileId] ?: return false
        return stored.equals(expected, ignoreCase = true)
    }

    @Synchronized
    fun grantTileTrust(context: Context, tileId: String, kind: String, payload: String): Boolean {
        if (tileId.isBlank() || payload.isBlank()) return false
        val map = loadTrustMap(context)
        map[tileId] = computePayloadDigest(kind, payload)
        return saveTrustMap(context, map)
    }

    @Synchronized
    fun revokeTileTrust(context: Context, tileId: String): Boolean {
        if (tileId.isBlank()) return false
        val map = loadTrustMap(context)
        map.remove(tileId)
        return saveTrustMap(context, map)
    }

    fun isRunning(tileId: String): Boolean = activeProcesses.containsKey(tileId)

    fun cancel(tileId: String) {
        cancelledTiles.add(tileId)
        val proc = activeProcesses.remove(tileId)
        if (proc != null) {
            runCatching { proc.destroyForcibly() }
        }
    }

    private fun readBoundedStream(stream: InputStream, maxBytes: Int): Pair<ByteArray, Boolean> {
        val buf = ByteArray(4096)
        val acc = java.io.ByteArrayOutputStream(min(maxBytes, 8192))
        var truncated = false
        while (true) {
            val n = runCatching { stream.read(buf) }.getOrDefault(-1)
            if (n < 0) break
            if (n == 0) continue
            val remaining = maxBytes - acc.size()
            if (remaining > 0) {
                val toWrite = min(n, remaining)
                acc.write(buf, 0, toWrite)
                if (toWrite < n) truncated = true
            } else {
                truncated = true
            }
        }
        return acc.toByteArray() to truncated
    }

    fun runCommandAsync(
        tileId: String,
        command: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        maxOutputBytes: Int = MAX_OUTPUT_BYTES,
        onComplete: (ShellRunOutcome) -> Unit,
    ) {
        if (activeProcesses.containsKey(tileId)) {
            onComplete(
                ShellRunOutcome(
                    exitCode = -1,
                    timedOut = false,
                    cancelled = false,
                    truncated = false,
                    duplicateSuppressed = true,
                    durationMs = 0L,
                    outputText = "[ShellTileRunner] Command is already running for this tile.",
                )
            )
            return
        }
        val trimmedCmd = command.trim()
        if (trimmedCmd.isEmpty()) {
            onComplete(
                ShellRunOutcome(
                    exitCode = 0,
                    timedOut = false,
                    cancelled = false,
                    truncated = false,
                    duplicateSuppressed = false,
                    durationMs = 0L,
                    outputText = "(empty command payload)",
                )
            )
            return
        }

        runnerPool.execute {
            val t0 = System.currentTimeMillis()
            cancelledTiles.remove(tileId)
            val outcome = runCatching {
                val shellBin = if (File("/system/bin/sh").canExecute()) "/system/bin/sh" else "/bin/sh"
                val proc = ProcessBuilder(shellBin, "-c", trimmedCmd)
                    .redirectErrorStream(true)
                    .start()
                val prev = activeProcesses.putIfAbsent(tileId, proc)
                if (prev != null) {
                    runCatching { proc.destroyForcibly() }
                    return@runCatching ShellRunOutcome(
                        exitCode = -1,
                        timedOut = false,
                        cancelled = false,
                        truncated = false,
                        duplicateSuppressed = true,
                        durationMs = 0L,
                        outputText = "[ShellTileRunner] Command is already running for this tile.",
                    )
                }

                var streamBytes = ByteArray(0)
                var wasTruncated = false
                val readerThread = Thread({
                    val pair = readBoundedStream(proc.inputStream, maxOutputBytes)
                    streamBytes = pair.first
                    wasTruncated = pair.second
                }, "senvia-shell-tile-reader").apply {
                    isDaemon = true
                    start()
                }

                val finishedInTime = proc.waitFor(timeoutMs.coerceIn(500L, 60_000L), TimeUnit.MILLISECONDS)
                if (!finishedInTime) {
                    runCatching { proc.destroyForcibly() }
                }
                readerThread.join(1500L)
                activeProcesses.remove(tileId, proc)

                val wasCancelled = cancelledTiles.remove(tileId)
                val exit = if (finishedInTime && !wasCancelled) runCatching { proc.exitValue() }.getOrDefault(-1) else -1
                val dt = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                val rawOut = String(streamBytes, StandardCharsets.UTF_8)
                val suffix = buildString {
                    if (wasTruncated) append("\n[output truncated at ${maxOutputBytes / 1024} KB]")
                    if (!finishedInTime && !wasCancelled) append("\n[timed out after ${timeoutMs} ms]")
                    if (wasCancelled) append("\n[cancelled]")
                }
                val body = (rawOut + suffix).ifBlank { "(exit $exit, empty stdout/stderr)" }
                ShellRunOutcome(
                    exitCode = exit,
                    timedOut = !finishedInTime && !wasCancelled,
                    cancelled = wasCancelled,
                    truncated = wasTruncated,
                    duplicateSuppressed = false,
                    durationMs = dt,
                    outputText = body,
                )
            }.getOrElse { err ->
                activeProcesses.remove(tileId)
                val dt = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                ShellRunOutcome(
                    exitCode = -1,
                    timedOut = false,
                    cancelled = false,
                    truncated = false,
                    duplicateSuppressed = false,
                    durationMs = dt,
                    outputText = "Execution failed: ${err.message}",
                )
            }
            onComplete(outcome)
        }
    }
}
