package com.senvia.workspace.core

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.firewall.SenviaFirewallRules
import com.senvia.workspace.grove.GroveDatabase
import com.senvia.workspace.grove.GroveService
import com.senvia.workspace.grove.LocalGroveService
import com.senvia.workspace.linux.LinuxRuntime
import com.senvia.workspace.shell.SenviaConfig
import com.senvia.workspace.shell.SenviaRenderer
import com.senvia.workspace.shell.SenviaTelemetry
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.terminal.TerminalManager
import com.senvia.workspace.webui.SenviaWebUiServer
import java.io.File

class SenviaWorkspaceRoot private constructor(
    private val appContext: Context,
    @Volatile var paths: WorkspacePaths,
    @Volatile var index: WorkspaceIndex,
    val grove: GroveService,
    val linux: LinuxRuntime,
    val terminals: TerminalManager,
    val firewallRules: SenviaFirewallRules,
    val webUiServer: SenviaWebUiServer,
    val telemetry: SenviaTelemetry,
    val shellConfig: SenviaConfig,
    val shellRenderer: SenviaRenderer,
) {
    @Synchronized
    fun ensureUserSpaceInitialized() {
        val storage = AndroidWorkspaceStorage(appContext)
        val freshRoot = storage.sharedRoot()
        if (freshRoot.absolutePath != paths.sharedRoot.absolutePath || !freshRoot.isDirectory) {
            val freshPaths = WorkspacePaths.create(storage)
            WorkspaceInitializer.initialize(freshPaths)
            paths = freshPaths
            index = WorkspaceIndex(freshPaths)
        } else {
            WorkspaceInitializer.initialize(paths)
        }
    }

    companion object {
        @Volatile private var instance: SenviaWorkspaceRoot? = null

        fun get(context: Context): SenviaWorkspaceRoot =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        private fun create(appContext: Context): SenviaWorkspaceRoot {
            val bgThread = HandlerThread("senvia-shell-bg").apply { start() }
            val bgHandler = Handler(bgThread.looper)

            SenviaUiChrome.syncFromContext(appContext)
            SenviaRuntimeBootstrap.ensureExtracted(appContext)

            val storage = AndroidWorkspaceStorage(appContext)
            val paths = WorkspacePaths.create(storage)
            WorkspaceInitializer.initialize(paths)
            val index = WorkspaceIndex(paths)

            val privateGroveDir = File(appContext.filesDir, "grove")
            val groveDb = GroveDatabase(privateGroveDir)
            val groveService = LocalGroveService(
                paths = paths,
                index = index,
                dbEngine = groveDb,
                fallbackSeedDir = SenviaRuntimeBootstrap.bundledVendorGroveDir(appContext),
            ).also { it.initialize() }

            val linux = LinuxRuntime(paths)
            val terminals = TerminalManager(appContext, paths, linux)
            val fwRules = SenviaFirewallRules(appContext)
            val webUi = SenviaWebUiServer(appContext)

            val telemetry = SenviaTelemetry(appContext, bgHandler)
            val shellConfig = SenviaConfig(appContext, bgHandler)
            val shellRenderer = SenviaRenderer(appContext)

            return SenviaWorkspaceRoot(
                appContext = appContext,
                paths = paths,
                index = index,
                grove = groveService,
                linux = linux,
                terminals = terminals,
                firewallRules = fwRules,
                webUiServer = webUi,
                telemetry = telemetry,
                shellConfig = shellConfig,
                shellRenderer = shellRenderer,
            )
        }
    }
}
