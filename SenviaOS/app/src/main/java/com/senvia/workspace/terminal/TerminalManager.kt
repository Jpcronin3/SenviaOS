package com.senvia.workspace.terminal

import android.content.Context
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.core.SenviaPath
import com.senvia.workspace.core.WorkspaceCapability
import com.senvia.workspace.core.WorkspacePaths
import com.senvia.workspace.core.can
import com.senvia.workspace.linux.LinuxRuntime
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

enum class TerminalDomain { ANDROID_USER, ROOT_SU, LINUX_WORKSPACE }

class TerminalSession(
    val id: String,
    val title: String,
    private val port: Int,
    private val token: String,
    private val shellMode: String,
    private val initialCwd: String,
    private val onOutput: () -> Unit,
) {
    enum class State { STARTING, RUNNING, EXITED, FAILED, CLOSED }

    val screen = TerminalScreen()
    val history = CopyOnWriteArrayList<String>()
    @Volatile var currentCwd: String = initialCwd.ifBlank { "/storage/emulated/0/Senvia/Home" }
        private set
    @Volatile var state: State = State.STARTING
        private set
    @Volatile var exitCode: Int? = null
        private set
    private var client: SenviaLocalShellClient? = null

    fun start() {
        val c = SenviaLocalShellClient(
            port = port,
            token = token,
            shellMode = shellMode,
            initialCwd = currentCwd,
            onStdout = { chunk ->
                screen.appendUtf8(chunk)
                onOutput()
            },
            onCwdChanged = { nextCwd ->
                if (nextCwd.isNotBlank()) {
                    currentCwd = nextCwd
                    onOutput()
                }
            },
            onDisconnect = { code ->
                exitCode = code
                if (state != State.CLOSED) {
                    state = if (code < 0) State.FAILED else State.EXITED
                    onOutput()
                }
            },
        )
        client = c
        state = State.RUNNING
        c.connectAsync()
    }

    fun submitCommand(line: String) {
        val trimmed = line.trim()
        if (trimmed.isNotEmpty() && (history.isEmpty() || history.last() != trimmed)) {
            history.add(trimmed)
        }
        client?.sendLine(line)
    }

    fun sendInterrupt() {
        client?.sendInterrupt()
    }

    fun close() {
        state = State.CLOSED
        client?.close()
    }
}

class TerminalManager(
    private val appContext: Context,
    private val paths: WorkspacePaths,
    private val linux: LinuxRuntime,
) {
    private val seq = AtomicInteger(1)
    private val activeSessions = CopyOnWriteArrayList<TerminalSession>()

    fun sessions(): List<TerminalSession> = activeSessions

    fun openSession(
        domain: TerminalDomain,
        initialPath: SenviaPath? = null,
        overrideDir: String? = null,
        onUpdate: () -> Unit,
    ): TerminalSession {
        SenviaLocalShellServer.ensureStarted(appContext)
        val port = SenviaLocalShellServer.activePort
        val tok = SenviaLocalShellServer.sessionToken

        val resolved = initialPath?.let { runCatching { paths.resolve(it) }.getOrNull() }
            ?.takeIf { it.can(WorkspaceCapability.TERMINAL_CWD) }
        val sharedRoot = AndroidWorkspaceStorage(appContext).sharedRoot()
        val homeDir = File(sharedRoot, "Home").apply { mkdirs() }
        val overrideFile = overrideDir?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isDirectory }
        val candDir = overrideFile ?: resolved?.androidFile
        val startDir = if (candDir != null && candDir.isDirectory) {
            candDir.absolutePath
        } else {
            homeDir.absolutePath
        }

        val (title, mode) = when (domain) {
            TerminalDomain.ROOT_SU -> "Root Shell (127.0.0.1:$port)" to "ROOT"
            TerminalDomain.LINUX_WORKSPACE -> {
                val spec = linux.buildShellLaunchSpec(resolved?.canonical)
                if (spec.workingDirectory.isEmpty()) Unit
                "Linux Shell (127.0.0.1:$port)" to "LINUX"
            }
            TerminalDomain.ANDROID_USER -> "Local Shell (127.0.0.1:$port)" to "USER"
        }

        val id = "sh-${seq.getAndIncrement()}"
        return TerminalSession(id, title, port, tok, mode, startDir, onUpdate).also {
            activeSessions.add(it)
            it.start()
        }
    }
}
