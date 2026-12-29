package com.senvia.workspace.terminal

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.senvia.workspace.android.SenviaOpenSourceManager
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.firewall.GuardLogRepository
import com.senvia.workspace.firewall.SenviaFirewallRules
import com.senvia.workspace.firewall.SenviaGuardEngine
import com.senvia.workspace.firewall.SenviaGuardPolicyV3
import com.senvia.workspace.hardware.SenviaRpiControlEngine
import com.senvia.workspace.net.SenviaClusterMeshEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class CommandSafetyVerdict(
    val allowed: Boolean,
    val risk: String,
    val reason: String,
)

data class SshEndpointSpec(
    val user: String,
    val host: String,
    val port: Int,
    val rawTarget: String,
    val remoteCommand: String = "",
)

data class PtyExecResult(
    val ok: Boolean,
    val backend: String,
    val exitCode: Int,
    val output: String,
    val durationMs: Long,
    val truncated: Boolean,
    val safetyNote: String = "",
)

data class ActivePtySession(
    val sessionId: String,
    val handle: PtyHandle,
    val command: String,
    val rows: Int,
    val cols: Int,
    val startedAtMs: Long,
    val outputBuffer: StringBuilder = StringBuilder(),
    val alive: AtomicBoolean = AtomicBoolean(true),
    @Volatile var exitCode: Int? = null,
)

/**
 * Sentia Terminal, Native POSIX PTY (`libsenviapty.so`), Multi-Tier SSH Bridge,
 * `ps -a` Process Inspector & `netstat` / Guard Firewall Controller (`v1.8.5`).
 *
 * Hostnames/SSH bookmarks are stored in `senvia_ui_prefs` (never passwords) to keep
 * `SenviaPreferences.kt` untouched (`97/99` declarations).
 */
object SentiaTerminalPtyAndSshBridge {
    private const val PREFS_UI = "senvia_ui_prefs"
    private const val KEY_SAVED_SSH_HOSTS = "sentia_saved_ssh_hosts_v1"
    private const val MAX_OUTPUT_CHARS = 32_768
    private const val MAX_PTY_SESSIONS = 4
    private const val SIGINT = 2
    private const val SIGTERM = 15
    private const val SIGKILL = 9

    private val sessionSeq = AtomicInteger(1)
    private val sessions = ConcurrentHashMap<String, ActivePtySession>()
    private val ansiRegex = Regex("\u001B\\[[;?0-9]*[ -/]*[@-~]|\u001B\\][^\u0007]*\u0007")

    private val blockedCommandPatterns = listOf(
        Regex("\\brm\\s+-[a-zA-Z]*r[a-zA-Z]*f?[a-zA-Z]*\\s+/(\\s|\$|\\*)"),
        Regex("\\brm\\s+-[a-zA-Z]*f[a-zA-Z]*r[a-zA-Z]*\\s+/(\\s|\$|\\*)"),
        Regex("\\bmkfs(\\.[a-z0-9]+)?\\b"),
        Regex("\\bdd\\b.*\\bof=/dev/"),
        Regex("\\b(reboot|poweroff|shutdown|halt|fastboot|wipefs)\\b"),
        Regex(":\\(\\)\\s*\\{\\s*:\\|:\\&\\s*\\};:"),
        Regex("\\bchmod\\s+(-r\\s+)?[0-7]{3,4}\\s+/(\\s|\$|\\*)"),
        Regex("\\bchown\\s+-r\\b.*\\s+/(\\s|\$|\\*)"),
        Regex("\\bsetenforce\\s+0\\b"),
        Regex("\\bformat\\s+/[a-zA-Z]"),
    )

    private val mediumRiskPatterns = listOf(
        Regex("\\b(rm|mv|dd|kill|pkill|killall|chmod|chown|curl|wget|ssh|scp|nc|netcat|iptables)\\b"),
    )

    private val invalidHostChars = Regex("[\\s;|&$`'\"\\\\<>()\\[\\]{}!*?\r\n]")

    fun stripAnsiCodes(text: String): String =
        text.replace(ansiRegex, "").replace("\r\n", "\n").replace('\r', '\n')

    fun auditCommandSafety(rawCmd: String): CommandSafetyVerdict {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return CommandSafetyVerdict(false, "INVALID", "Empty command")
        if (cmd.length > 2048) return CommandSafetyVerdict(false, "BLOCKED", "Command exceeds 2048 chars")
        val low = cmd.lowercase(Locale.US)
        for (rx in blockedCommandPatterns) {
            if (rx.containsMatchIn(low)) {
                return CommandSafetyVerdict(false, "BLOCKED", "Blocked destructive/privileged pattern: ${rx.pattern}")
            }
        }
        val isMed = mediumRiskPatterns.any { it.containsMatchIn(low) }
        return CommandSafetyVerdict(true, if (isMed) "MEDIUM" else "LOW", if (isMed) "Reviewed mutating/network command" else "Read-only / standard command")
    }

    fun parseSshTarget(specRaw: String, defaultPort: Int = 22): SshEndpointSpec? {
        var clean = specRaw.trim()
        if (clean.isEmpty()) return null
        if (clean.startsWith("ssh://", ignoreCase = true)) {
            clean = clean.substring(6).substringBefore('/')
        }
        val firstSpace = clean.indexOf(' ')
        val endpointPart: String
        val remoteCmd: String
        if (firstSpace > 0) {
            endpointPart = clean.substring(0, firstSpace).trim()
            remoteCmd = clean.substring(firstSpace + 1).trim()
        } else {
            endpointPart = clean
            remoteCmd = ""
        }
        if (endpointPart.isEmpty() || endpointPart.contains('\n') || endpointPart.contains('\r')) return null

        val userPart: String
        val hostPortPart: String
        val atIdx = endpointPart.lastIndexOf('@')
        if (atIdx >= 0) {
            userPart = endpointPart.substring(0, atIdx).trim()
            hostPortPart = endpointPart.substring(atIdx + 1).trim()
            if (userPart.isEmpty() || invalidHostChars.containsMatchIn(userPart)) return null
        } else {
            userPart = "root"
            hostPortPart = endpointPart
        }

        val host: String
        val port: Int
        if (hostPortPart.startsWith("[") && hostPortPart.contains("]")) {
            val closeBracket = hostPortPart.indexOf(']')
            host = hostPortPart.substring(1, closeBracket).trim()
            val after = hostPortPart.substring(closeBracket + 1)
            port = if (after.startsWith(":")) after.substring(1).toIntOrNull() ?: return null else defaultPort
            if (host.isEmpty() || !host.all { it.isLetterOrDigit() || it == ':' || it == '.' }) return null
        } else {
            val colonCount = hostPortPart.count { it == ':' }
            if (colonCount == 1) {
                host = hostPortPart.substringBefore(':').trim()
                port = hostPortPart.substringAfter(':').trim().toIntOrNull() ?: return null
            } else if (colonCount == 0) {
                host = hostPortPart
                port = defaultPort
            } else {
                // Bare IPv6 address without port
                host = hostPortPart
                port = defaultPort
            }
            if (host.isEmpty() || invalidHostChars.containsMatchIn(host)) return null
        }
        if (port !in 1..65535) return null
        return SshEndpointSpec(userPart, host, port, "$userPart@$host:$port", remoteCmd)
    }

    private fun buildDefaultPtyEnv(context: Context): Map<String, String> {
        val rtBin = SenviaRuntimeBootstrap.runtimeBinDir(context)
        val rtRoot = rtBin.parentFile ?: context.filesDir
        val env = LinkedHashMap<String, String>()
        env["HOME"] = context.filesDir.absolutePath
        env["TERM"] = "xterm-256color"
        env["LANG"] = "en_US.UTF-8"
        env["PATH"] = "${rtBin.absolutePath}:/data/local/senvia/bin:/system/bin:/system/xbin:/data/data/com.termux/files/usr/bin"
        env["LD_LIBRARY_PATH"] = "/data/local/senvia/lib:${rtRoot.absolutePath}/lib:${rtRoot.absolutePath}/python/lib"
        return env
    }

    fun execInNativePty(
        context: Context,
        command: String,
        cwdPath: String? = null,
        rows: Int = 24,
        cols: Int = 80,
        timeoutMs: Long = 8_000L,
    ): PtyExecResult {
        val t0 = System.nanoTime()
        val verdict = auditCommandSafety(command)
        if (!verdict.allowed) {
            return PtyExecResult(
                ok = false,
                backend = "SAFETY_GATE",
                exitCode = 126,
                output = "[COMMAND_BLOCKED] ${verdict.reason}",
                durationMs = 0L,
                truncated = false,
                safetyNote = "${verdict.risk}: ${verdict.reason}",
            )
        }
        val cleanCwd = cwdPath?.takeIf { File(it).isDirectory }
            ?: context.filesDir.takeIf { it.isDirectory }?.absolutePath
            ?: "/"
        val safeRows = rows.coerceIn(8, 120)
        val safeCols = cols.coerceIn(24, 240)
        val effTimeout = timeoutMs.coerceIn(500L, 30_000L)
        val env = buildDefaultPtyEnv(context)
        val (bestSh, _) = runCatching { SenviaOpenSourceManager.findBestInteractiveShell(context) }.getOrDefault("/system/bin/sh" to false)
        val exe = if (bestSh.startsWith("/") && !bestSh.startsWith("/data/user/") && !bestSh.startsWith("/data/data/com.senvia.") && File(bestSh).canExecute()) {
            bestSh
        } else {
            "/system/bin/sh"
        }

        val ptyHandle = runCatching {
            PtyBridge.create(exe, listOf("-c", command), env, cleanCwd, safeRows, safeCols)
        }.getOrNull()

        if (ptyHandle != null) {
            val outBuf = StringBuilder()
            var truncated = false
            val readerDone = AtomicBoolean(false)
            val readerThread = Thread({
                val chunk = ByteArray(1024)
                try {
                    while (!readerDone.get()) {
                        val n = PtyBridge.read(ptyHandle.masterFd, chunk, 0, chunk.size)
                        if (n <= 0) break
                        val str = String(chunk, 0, n, StandardCharsets.UTF_8)
                        synchronized(outBuf) {
                            val rem = MAX_OUTPUT_CHARS - outBuf.length
                            if (rem > 0) {
                                outBuf.append(if (str.length <= rem) str else str.substring(0, rem))
                            }
                            if (str.length > rem) truncated = true
                        }
                    }
                } catch (_: Throwable) {
                }
            }, "sentia-pty-read").apply { isDaemon = true; start() }

            val deadline = System.currentTimeMillis() + effTimeout
            var timedOut = false
            while (readerThread.isAlive && System.currentTimeMillis() < deadline) {
                try {
                    readerThread.join(100L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            if (readerThread.isAlive) {
                timedOut = true
                runCatching { PtyBridge.signal(ptyHandle.childPid, SIGINT) }
                readerThread.join(250L)
                if (readerThread.isAlive) {
                    runCatching { PtyBridge.signal(ptyHandle.childPid, SIGKILL) }
                }
                readerDone.set(true)
            }
            runCatching { PtyBridge.close(ptyHandle.masterFd) }
            val exitCode = if (timedOut) 124 else runCatching { PtyBridge.waitFor(ptyHandle.childPid) }.getOrDefault(-1)
            val cleaned = stripAnsiCodes(synchronized(outBuf) { outBuf.toString() }).trimEnd()
            val durMs = (System.nanoTime() - t0) / 1_000_000L
            val note = buildString {
                append(verdict.risk)
                if (timedOut) append(" • TIMEOUT_${effTimeout}ms")
                if (truncated) append(" • TRUNCATED_32KB")
            }
            return PtyExecResult(
                ok = exitCode == 0,
                backend = "NATIVE_PTY_LIBSENVIAPTY",
                exitCode = exitCode,
                output = if (cleaned.isEmpty() && timedOut) "[PTY timed out after ${effTimeout}ms]" else cleaned,
                durationMs = durMs,
                truncated = truncated,
                safetyNote = note,
            )
        }

        // Fallback to ProcessBuilder when /dev/ptmx is denied or native PTY cannot open
        return try {
            val pb = ProcessBuilder(exe, "-c", command).apply {
                directory(File(cleanCwd))
                environment().putAll(env)
                redirectErrorStream(true)
            }
            val proc = pb.start()
            val outBuf = StringBuilder()
            var truncated = false
            val rt = Thread({
                val buf = ByteArray(1024)
                val ins = proc.inputStream
                try {
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        val str = String(buf, 0, n, StandardCharsets.UTF_8)
                        synchronized(outBuf) {
                            val rem = MAX_OUTPUT_CHARS - outBuf.length
                            if (rem > 0) outBuf.append(if (str.length <= rem) str else str.substring(0, rem))
                            if (str.length > rem) truncated = true
                        }
                    }
                } catch (_: Throwable) {
                }
            }, "sentia-pb-read").apply { isDaemon = true; start() }

            val finished = proc.waitFor(effTimeout, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) proc.destroyForcibly()
            rt.join(300L)
            val exitCode = if (finished) proc.exitValue() else 124
            val cleaned = stripAnsiCodes(synchronized(outBuf) { outBuf.toString() }).trimEnd()
            val durMs = (System.nanoTime() - t0) / 1_000_000L
            PtyExecResult(
                ok = exitCode == 0,
                backend = "PROCESS_BUILDER_FALLBACK",
                exitCode = exitCode,
                output = cleaned,
                durationMs = durMs,
                truncated = truncated,
                safetyNote = "${verdict.risk} • PTY unavailable, used ProcessBuilder",
            )
        } catch (t: Throwable) {
            PtyExecResult(false, "EXEC_ERROR", 127, "exec error: ${t.message}", (System.nanoTime() - t0) / 1_000_000L, false)
        }
    }

    fun ptySessionOpen(
        context: Context,
        command: String = "/system/bin/sh",
        rows: Int = 24,
        cols: Int = 80,
    ): String {
        val verdict = auditCommandSafety(command)
        if (!verdict.allowed) return "[COMMAND_BLOCKED] ${verdict.reason}"
        if (sessions.size >= MAX_PTY_SESSIONS) {
            val stale = sessions.values.firstOrNull { !it.alive.get() }
            if (stale != null) ptySessionClose(stale.sessionId)
            else return "[PTY_LIMIT] Maximum $MAX_PTY_SESSIONS concurrent PTY sessions active"
        }
        val cleanCmd = command.trim().ifBlank { "/system/bin/sh" }
        val exe = if (cleanCmd.startsWith("/") && !cleanCmd.contains(' ')) cleanCmd else "/system/bin/sh"
        val args = if (exe == cleanCmd) emptyList() else listOf("-c", cleanCmd)
        val cwd = context.filesDir.absolutePath
        val handle = runCatching {
            PtyBridge.create(exe, args, buildDefaultPtyEnv(context), cwd, rows.coerceIn(8, 120), cols.coerceIn(24, 240))
        }.getOrNull() ?: return "[PTY_UNAVAILABLE] Native /dev/ptmx session failed to open (use one-shot pty_exec)"

        val id = "pty-${sessionSeq.getAndIncrement()}"
        val sess = ActivePtySession(id, handle, cleanCmd, rows, cols, System.currentTimeMillis())
        sessions[id] = sess

        Thread({
            val buf = ByteArray(1024)
            try {
                while (sess.alive.get()) {
                    val n = PtyBridge.read(handle.masterFd, buf, 0, buf.size)
                    if (n <= 0) break
                    val str = String(buf, 0, n, StandardCharsets.UTF_8)
                    synchronized(sess.outputBuffer) {
                        if (sess.outputBuffer.length + str.length > MAX_OUTPUT_CHARS) {
                            sess.outputBuffer.delete(0, (sess.outputBuffer.length + str.length - MAX_OUTPUT_CHARS).coerceAtLeast(0))
                        }
                        sess.outputBuffer.append(str)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                sess.alive.set(false)
                sess.exitCode = runCatching { PtyBridge.waitFor(handle.childPid) }.getOrDefault(-1)
                runCatching { PtyBridge.close(handle.masterFd) }
            }
        }, "sentia-$id").apply { isDaemon = true; start() }

        return "OPENED $id pid=${handle.childPid} (${cols}x${rows}) cmd='$cleanCmd'"
    }

    fun ptySessionSend(sessionId: String, input: String, appendNewline: Boolean = true): String {
        val sess = sessions[sessionId] ?: return "[NOT_FOUND] $sessionId"
        if (!sess.alive.get()) return "[EXITED] $sessionId code=${sess.exitCode}"
        val payload = (if (appendNewline && !input.endsWith("\n")) "$input\n" else input).toByteArray(StandardCharsets.UTF_8)
        val n = runCatching { PtyBridge.write(sess.handle.masterFd, payload, 0, payload.size) }.getOrDefault(-1)
        return if (n >= 0) "SENT $n bytes to $sessionId" else "[WRITE_FAILED] $sessionId"
    }

    fun ptySessionRead(sessionId: String, clear: Boolean = false): String {
        val sess = sessions[sessionId] ?: return "[NOT_FOUND] $sessionId"
        val txt = synchronized(sess.outputBuffer) {
            val s = sess.outputBuffer.toString()
            if (clear) sess.outputBuffer.setLength(0)
            s
        }
        val state = if (sess.alive.get()) "ALIVE" else "EXITED(${sess.exitCode})"
        return "[$sessionId $state pid=${sess.handle.childPid}]\n${stripAnsiCodes(txt)}"
    }

    fun ptySessionResize(sessionId: String, rows: Int, cols: Int): String {
        val sess = sessions[sessionId] ?: return "[NOT_FOUND] $sessionId"
        runCatching { PtyBridge.resize(sess.handle.masterFd, rows.coerceIn(8, 120), cols.coerceIn(24, 240)) }
        return "RESIZED $sessionId to ${cols}x${rows}"
    }

    fun ptySessionSignal(sessionId: String, signalName: String = "SIGINT"): String {
        val sess = sessions[sessionId] ?: return "[NOT_FOUND] $sessionId"
        val sig = when (signalName.uppercase(Locale.US)) {
            "SIGTERM", "TERM", "15" -> SIGTERM
            "SIGKILL", "KILL", "9" -> SIGKILL
            else -> SIGINT
        }
        runCatching { PtyBridge.signal(sess.handle.childPid, sig) }
        return "SIGNALED $sessionId pid=${sess.handle.childPid} sig=$sig ($signalName)"
    }

    fun ptySessionClose(sessionId: String): String {
        val sess = sessions.remove(sessionId) ?: return "[NOT_FOUND] $sessionId"
        sess.alive.set(false)
        runCatching { PtyBridge.signal(sess.handle.childPid, SIGTERM) }
        runCatching { PtyBridge.close(sess.handle.masterFd) }
        return "CLOSED $sessionId"
    }

    fun ptySessionListSummary(): String {
        if (sessions.isEmpty()) return "No active interactive PTY sessions (max $MAX_PTY_SESSIONS)."
        return sessions.values.sortedBy { it.sessionId }.joinToString("\n") { s ->
            val st = if (s.alive.get()) "ALIVE" else "EXITED(${s.exitCode})"
            "• ${s.sessionId} pid=${s.handle.childPid} $st ${s.cols}x${s.rows} cmd='${s.command}' buf=${s.outputBuffer.length}B"
        }
    }

    fun closeAllPtySessions() {
        for (id in sessions.keys.toList()) ptySessionClose(id)
    }

    fun discoverSshBinary(context: Context): String? {
        val rtBin = SenviaRuntimeBootstrap.runtimeBinDir(context)
        val candidates = listOf(
            "/system/bin/ssh",
            "/system/xbin/ssh",
            "/data/local/senvia/bin/ssh",
            "/data/data/com.termux/files/usr/bin/ssh",
            File(rtBin, "ssh").absolutePath,
            File(context.filesDir, "bin/ssh").absolutePath,
        )
        return candidates.firstOrNull { path ->
            val f = File(path)
            f.isFile && f.length() > 1024L && f.canExecute()
        }
    }

    fun saveSshBookmark(context: Context, specRaw: String): Boolean {
        val spec = parseSshTarget(specRaw) ?: return false
        val sp = context.applicationContext.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
        val cur = listSshBookmarks(context).toMutableList()
        val key = "${spec.user}@${spec.host}:${spec.port}"
        cur.remove(key)
        cur.add(0, key)
        sp.edit().putString(KEY_SAVED_SSH_HOSTS, cur.take(12).joinToString(",")).apply()
        return true
    }

    fun listSshBookmarks(context: Context): List<String> {
        val raw = context.applicationContext.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)
            .getString(KEY_SAVED_SSH_HOSTS, "").orEmpty()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun <T> runOffMainIfNeeded(timeoutMs: Long = 3500L, fallback: T, block: () -> T): T {
        val mainLooper = runCatching { android.os.Looper.getMainLooper() }.getOrNull()
        if (mainLooper == null || Thread.currentThread() != mainLooper.thread) {
            return block()
        }
        val ref = java.util.concurrent.atomic.AtomicReference<T>(fallback)
        val latch = java.util.concurrent.CountDownLatch(1)
        Thread({
            runCatching { ref.set(block()) }
            latch.countDown()
        }, "sentia-net-probe").apply { isDaemon = true; start() }
        latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        return ref.get()
    }

    private fun httpClusterJson(host: String, port: Int, path: String, method: String = "GET", body: JSONObject? = null): JSONObject? {
        if (!SenviaClusterMeshEngine.isStrictLanOrLoopback("$host:$port")) return null
        return runOffMainIfNeeded(timeoutMs = 3000L, fallback = null) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("http://$host:$port$path").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1800
                    readTimeout = 2500
                    requestMethod = method
                    setRequestProperty("X-Senvia-Edge-Auth", SenviaClusterMeshEngine.computeEdgeV1Sig(SenviaRpiControlEngine.edgeSharedSecretToken, "$method:$path"))
                    if (body != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        val bytes = body.toString().toByteArray(StandardCharsets.UTF_8)
                        outputStream.use { it.write(bytes) }
                    }
                }
                if (conn.responseCode !in 200..299) null
                else JSONObject(conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() })
            } catch (_: Throwable) {
                null
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun probeSshServer(context: Context, specRaw: String): String {
        val spec = parseSshTarget(specRaw)
            ?: return "[INVALID_SSH_TARGET] Use user@host[:port] (no shell metacharacters or passwords)."
        val pol = SenviaGuardEngine.evaluatePolicyV3(
            context = context,
            packageName = context.packageName,
            protocol = "TCP",
            port = spec.port,
            endpoint = "${spec.host}:${spec.port}",
            isSystemPackage = true,
        )
        if (pol.decision == SenviaGuardPolicyV3.Decision.DENY) {
            return "[GUARD_BLOCKED] ${spec.host}:${spec.port} denied by Guard Policy V3 (${pol.reason})"
        }
        val sshBin = discoverSshBinary(context)
        val sb = StringBuilder()
        sb.appendLine("=== SSH Probe: ${spec.user}@${spec.host}:${spec.port} ===")
        sb.appendLine("Guard Policy : ${pol.decision.name} (${pol.reason})")
        sb.appendLine("Local SSH Bin: ${sshBin ?: "[NO_LOCAL_SSH_BINARY]"}")

        val tcpResult = runOffMainIfNeeded(timeoutMs = 2600L, fallback = "UNREACHABLE (probe timed out)") {
            try {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(spec.host, spec.port), 1800)
                    sock.soTimeout = 1500
                    val br = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.US_ASCII))
                    val banner = br.readLine().orEmpty().trim()
                    "OPEN | RFC-4253 Banner: ${banner.ifBlank { "(none)" }}"
                }
            } catch (t: Throwable) {
                "UNREACHABLE (${t.javaClass.simpleName}: ${t.message})"
            }
        }
        sb.appendLine("TCP :${spec.port}   : $tcpResult")

        val clusterNode = httpClusterJson(spec.host, SenviaClusterMeshEngine.DEFAULT_HTTP_PORT, "/api/cluster/node")
        if (clusterNode != null) {
            sb.appendLine("Cluster :8105: ONLINE -> node=${clusterNode.optString("node_id")} target=${clusterNode.optString("target")} cores=${clusterNode.optInt("cores")} freeRam=${clusterNode.optInt("free_ram_mb")}MB")
        } else if (SenviaClusterMeshEngine.isStrictLanOrLoopback("${spec.host}:8105")) {
            sb.appendLine("Cluster :8105: not responding")
        }
        return sb.toString().trimEnd()
    }

    fun sshExecuteOrBridge(
        context: Context,
        specRaw: String,
        remoteCmd: String = "",
        timeoutMs: Long = 10_000L,
    ): String {
        val spec = parseSshTarget(specRaw)
            ?: return "[INVALID_SSH_TARGET] Expected [user@]host[:port]."
        val effectiveCmd = remoteCmd.trim().ifBlank { spec.remoteCommand }
        saveSshBookmark(context, "${spec.user}@${spec.host}:${spec.port}")

        val pol = SenviaGuardEngine.evaluatePolicyV3(
            context = context,
            packageName = context.packageName,
            protocol = "TCP",
            port = spec.port,
            endpoint = "${spec.host}:${spec.port}",
            isSystemPackage = true,
        )
        if (pol.decision == SenviaGuardPolicyV3.Decision.DENY) {
            return "[GUARD_BLOCKED] ${spec.host}:${spec.port} denied by Guard Policy V3 (${pol.reason})"
        }

        // Tier 1: Real local OpenSSH binary executed inside native POSIX PTY (key/agent auth only, zero password storage)
        val sshBin = discoverSshBinary(context)
        if (sshBin != null) {
            val escapedCmd = if (effectiveCmd.isEmpty()) "" else " '${effectiveCmd.replace("'", "'\\''")}'"
            val fullCmd = "'$sshBin' -o BatchMode=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=5 -p ${spec.port} '${spec.user}@${spec.host}'$escapedCmd"
            val res = execInNativePty(context, fullCmd, timeoutMs = timeoutMs)
            return "[TIER_1_OPENSSH_PTY exit=${res.exitCode} ${res.durationMs}ms]\n${res.output}"
        }

        // Tier 2: Authenticated SenviaOS Cluster Mesh (:8105) LAN bridge (honestly labeled)
        val clusterNode = httpClusterJson(spec.host, SenviaClusterMeshEngine.DEFAULT_HTTP_PORT, "/api/cluster/node")
        if (clusterNode != null) {
            val sb = StringBuilder()
            sb.appendLine("[CLUSTER_MESH_8105_BRIDGE] Peer=${clusterNode.optString("node_id")} target=${clusterNode.optString("target")} arch=${clusterNode.optString("arch")} cores=${clusterNode.optInt("cores")} ram=${clusterNode.optInt("free_ram_mb")}MB")
            if (effectiveCmd.contains("bench") || effectiveCmd.contains("quadrivium")) {
                val task = if (effectiveCmd.contains("quadrivium")) "quadrivium_world_sweep" else "compute_bench"
                val payload = JSONObject().put("task", task).put("shards", JSONArray().put(0).put(1))
                val shardRes = httpClusterJson(spec.host, SenviaClusterMeshEngine.DEFAULT_HTTP_PORT, "/api/cluster/exec_shard", "POST", payload)
                sb.appendLine("Shard Task '$task': ${shardRes?.toString() ?: "cluster exec failed"}")
            } else if (effectiveCmd.isNotBlank()) {
                sb.appendLine("Note: Cluster :8105 executes signed Senvia compute shards (not arbitrary POSIX shell). Install OpenSSH (Termux/rtBin) for arbitrary remote commands.")
            }
            return sb.toString().trimEnd()
        }

        // Tier 3: Honest reporting + live RFC-4253 probe
        val probe = probeSshServer(context, "${spec.user}@${spec.host}:${spec.port}")
        return buildString {
            appendLine("[NO_LOCAL_SSH_BINARY] No OpenSSH client executable found on device (checked /system/bin/ssh, Termux, runtime bin).")
            appendLine("Bookmark saved (host/user/port only, zero passwords): ${spec.user}@${spec.host}:${spec.port}")
            appendLine("Options: (1) Install Termux/OpenSSH client, or (2) Start Senvia Cluster Worker on :8105 for signed LAN compute.")
            append(probe)
        }
    }

    fun inspectProcessesPsAll(
        context: Context,
        filterQuery: String = "",
        includeThreads: Boolean = false,
    ): String {
        val filter = filterQuery.trim().lowercase(Locale.US)
        val sb = StringBuilder()
        sb.appendLine("=== SenviaOS Process Inspection (ps -a / /proc • Android SELinux UID-scoped) ===")

        val psRes = execInNativePty(
            context,
            "/system/bin/ps -A -o PID,USER,PRI,NI,VSZ,RSS,S,NAME 2>/dev/null || /system/bin/ps -a 2>/dev/null || /system/bin/ps 2>/dev/null",
            timeoutMs = 3_500L,
        )
        sb.appendLine("Backend: ${psRes.backend} (exit=${psRes.exitCode}, ${psRes.durationMs}ms)")
        val psLines = psRes.output.lines().filter { it.isNotBlank() }
        val filteredPs = if (filter.isEmpty()) psLines else psLines.filterIndexed { i, line -> i == 0 || line.lowercase(Locale.US).contains(filter) }
        for (l in filteredPs.take(40)) sb.appendLine("  $l")
        if (filteredPs.size > 40) sb.appendLine("  ... (+${filteredPs.size - 40} more rows)")

        // /proc/self/status summary
        runCatching {
            val statusLines = File("/proc/self/status").readLines()
            val pick = listOf("Name:", "State:", "Pid:", "PPid:", "Threads:", "VmSize:", "VmRSS:")
            val picked = statusLines.filter { l -> pick.any { l.startsWith(it) } }.joinToString(" | ") { it.replace(Regex("\\s+"), " ").trim() }
            if (picked.isNotEmpty()) sb.appendLine("Self /proc: $picked")
        }

        if (includeThreads) {
            val tasks = runCatching {
                File("/proc/self/task").listFiles()?.mapNotNull { dir ->
                    val comm = runCatching { File(dir, "comm").readText().trim() }.getOrNull().orEmpty()
                    if (comm.isEmpty()) null else "${dir.name}:$comm"
                }.orEmpty().sorted()
            }.getOrDefault(emptyList())
            val filtTasks = if (filter.isEmpty()) tasks else tasks.filter { it.lowercase(Locale.US).contains(filter) }
            sb.appendLine("Threads (${filtTasks.size}/${tasks.size}): ${filtTasks.take(36).joinToString(", ")}")
        }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am != null) {
            val mi = ActivityManager.MemoryInfo()
            runCatching { am.getMemoryInfo(mi) }
            sb.appendLine(
                String.format(
                    Locale.US,
                    "RAM: avail=%d MB / total=%d MB (lowMem=%s) • AppProcs=%d",
                    mi.availMem / (1024L * 1024L),
                    mi.totalMem / (1024L * 1024L),
                    mi.lowMemory,
                    runCatching { am.runningAppProcesses?.size ?: 0 }.getOrDefault(0),
                ),
            )
        }

        sb.appendLine(
            "SenviaOS Subsystems: localShell=127.0.0.1:${SenviaLocalShellServer.activePort} | " +
                "clusterWorker=${SenviaClusterMeshEngine.workerRunning}(:8105) | " +
                "ptySessions=${sessions.size}/$MAX_PTY_SESSIONS | " +
                "guard=${SenviaGuardEngine.activePosture.id} | " +
                "abi=${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}",
        )
        return sb.toString().trimEnd()
    }

    private fun readListeningSockets(context: Context): List<String> {
        val out = ArrayList<String>()
        out.add("TCP 127.0.0.1:${SenviaLocalShellServer.activePort} LISTEN (SenviaLocalShell)")
        if (SenviaClusterMeshEngine.workerRunning) {
            out.add("TCP 0.0.0.0:${SenviaClusterMeshEngine.DEFAULT_HTTP_PORT} LISTEN (ClusterMesh HTTP)")
            out.add("UDP 0.0.0.0:${SenviaClusterMeshEngine.DEFAULT_UDP_PORT} LISTEN (ClusterMesh Beacon)")
        }
        val conns = runCatching { SenviaGuardEngine.scanLiveAndRetainedConnections(context) }.getOrDefault(emptyList())
        for (c in conns.filter { it.socketState.equals("LISTEN", true) }.take(12)) {
            out.add("${c.protocol} ${c.localEndpoint} LISTEN (${c.packageName})")
        }
        return out
    }

    fun inspectAndControlFirewallNetstat(
        context: Context,
        action: String = "status",
        filterOrParam: String = "",
    ): String {
        SenviaGuardEngine.ensureLoaded(context)
        val act = action.trim().lowercase(Locale.US)
        val param = filterOrParam.trim()
        return when (act) {
            "posture" -> {
                val target = SenviaGuardEngine.GuardSecurityPosture.values().firstOrNull {
                    it.id.equals(param, true) || it.name.equals(param, true)
                } ?: return "Unknown posture '$param'. Valid: ${SenviaGuardEngine.GuardSecurityPosture.values().joinToString(", ") { it.id }}"
                SenviaGuardEngine.activePosture = target
                GuardLogRepository.append(context, "SENTIA", "Guard posture -> ${target.id}")
                "Guard posture updated -> ${target.id} (${target.badge})"
            }
            "diagnose" -> {
                val ep = param.ifBlank { "127.0.0.1:8088" }
                SenviaGuardEngine.diagnoseEndpointAndPortRule(context, ep)
            }
            "eval" -> {
                val parts = param.split(':', limit = 4)
                val pkg = parts.getOrNull(0).orEmpty().ifBlank { context.packageName }
                val proto = parts.getOrNull(1).orEmpty().ifBlank { "TCP" }
                val port = parts.getOrNull(2)?.toIntOrNull() ?: 443
                val ep = parts.getOrNull(3).orEmpty().ifBlank { "127.0.0.1:$port" }
                val r = SenviaGuardEngine.evaluatePolicyV3(context, pkg, proto, port, ep, isSystemPackage = false)
                "Guard V3 eval $pkg $proto/$port ($ep) -> ${r.decision.name} (${r.reason}, evidence=${r.evidence.name})"
            }
            "allow", "deny" -> {
                val parts = param.split(':', limit = 3)
                if (parts.size < 3) return "Use $act:<package>:<TCP|UDP>:<port>"
                val pkg = parts[0].trim()
                val proto = parts[1].trim().uppercase(Locale.US)
                val port = parts[2].trim().toIntOrNull() ?: return "Invalid port in '$param'"
                val key = SenviaGuardEngine.setExplicitCanonicalPortRule(context, pkg, proto, port, approve = (act == "allow"))
                "Guard rule saved: $key -> ${act.uppercase(Locale.US)}"
            }
            else -> {
                val sb = StringBuilder()
                val conns = runCatching { SenviaGuardEngine.scanLiveAndRetainedConnections(context) }.getOrDefault(emptyList())
                val filt = param.lowercase(Locale.US)
                val shown = if (filt.isEmpty()) conns else conns.filter {
                    it.packageName.lowercase(Locale.US).contains(filt) ||
                        it.remoteEndpoint.lowercase(Locale.US).contains(filt) ||
                        it.localEndpoint.lowercase(Locale.US).contains(filt) ||
                        it.protocol.lowercase(Locale.US).contains(filt) ||
                        it.socketState.lowercase(Locale.US).contains(filt)
                }
                sb.appendLine("=== SenviaOS Netstat & Guard Firewall Audit ===")
                val fwRules = SenviaFirewallRules(context)
                sb.appendLine(
                    "Posture: ${SenviaGuardEngine.activePosture.id} (${SenviaGuardEngine.activePosture.badge}) | " +
                        "Rules=${SenviaGuardEngine.rememberedRuleCount(context)} | " +
                        "PendingAlerts=${SenviaGuardEngine.listPendingAlerts(context).size} | " +
                        "Seal=${if (fwRules.isIntegritySealValid()) "VALID" else "WARN"}",
                )
                sb.appendLine(
                    "App Rules: blocked=${fwRules.blockedPackages().size} " +
                        "(wifi=${fwRules.blockedWifiPackages().size}, cell=${fwRules.blockedMobilePackages().size}) | " +
                        "approved=${fwRules.approvedPackages().size}",
                )
                val ifAddrs = runCatching {
                    val list = ArrayList<String>()
                    val ifs = NetworkInterface.getNetworkInterfaces()
                    if (ifs != null) {
                        for (ni in Collections.list(ifs)) {
                            if (!ni.isUp) continue
                            for (addr in Collections.list(ni.inetAddresses)) {
                                if (addr is Inet4Address) list.add("${ni.name}=${addr.hostAddress}")
                            }
                        }
                    }
                    list
                }.getOrDefault(emptyList())
                sb.appendLine("Interfaces: ${ifAddrs.joinToString(", ").ifBlank { "(none)" }}")
                val rates = runCatching { SenviaWorkspaceRoot.get(context).telemetry.wirelessRates }.getOrDefault(emptyList())
                if (rates.isNotEmpty()) {
                    sb.appendLine("Rates: ${rates.joinToString("; ") { "${it.name} rx=${it.rxBytesPerSec / 1024}KB/s tx=${it.txBytesPerSec / 1024}KB/s" }}")
                }
                sb.appendLine("Listeners:")
                for (l in readListeningSockets(context)) sb.appendLine("  $l")
                sb.appendLine("Active/Retained Sockets (${shown.size}/${conns.size}):")
                for (c in shown.take(24)) {
                    sb.appendLine("  ${c.protocol.padEnd(4)} ${c.localEndpoint} -> ${c.remoteEndpoint} [${c.socketState}] ${c.status} (${c.packageName})")
                }
                if (shown.size > 24) sb.appendLine("  ... (+${shown.size - 24} more sockets)")
                sb.toString().trimEnd()
            }
        }
    }

    fun formatStatusJson(context: Context): JSONObject = JSONObject()
        .put("sshBinary", discoverSshBinary(context) ?: "")
        .put("sshBookmarks", JSONArray(listSshBookmarks(context)))
        .put("activePtySessions", sessions.size)
        .put("maxPtySessions", MAX_PTY_SESSIONS)
        .put("localShellPort", SenviaLocalShellServer.activePort)
        .put("guardPosture", SenviaGuardEngine.activePosture.id)
        .put("guardRuleCount", SenviaGuardEngine.rememberedRuleCount(context))
}
