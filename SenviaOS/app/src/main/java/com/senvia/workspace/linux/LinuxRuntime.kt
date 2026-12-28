package com.senvia.workspace.linux

import com.senvia.workspace.core.SenviaPath
import com.senvia.workspace.core.WorkspaceCapability
import com.senvia.workspace.core.WorkspaceLocation
import com.senvia.workspace.core.WorkspacePaths
import java.io.File

enum class LinuxDisplayMode { TERMINAL_ONLY, ROOTLESS_APPLICATIONS, XFCE_DESKTOP }

data class LinuxMount(val androidPath: File, val linuxPath: String, val readOnly: Boolean = false)
data class LinuxMountPlan(val mounts: List<LinuxMount>)

data class LinuxProfile(
    val id: String,
    val displayName: String,
    val rootfs: File,
    val shell: String,
    val home: String,
    val environment: Map<String, String>,
    val mountPlan: LinuxMountPlan,
)

data class LinuxLaunchSpec(
    val executable: String,
    val arguments: List<String>,
    val workingDirectory: String,
    val environment: Map<String, String>,
)

class LinuxRuntime(private val paths: WorkspacePaths) {
    val defaultProfile: LinuxProfile = buildDefaultProfile()

    fun buildShellLaunchSpec(
        targetPath: SenviaPath? = null,
        profile: LinuxProfile = defaultProfile,
    ): LinuxLaunchSpec {
        val prootBin = listOf(
            "/system_ext/bin/proot",
            "/data/local/senvia/bin/proot",
            "/data/data/com.termux/files/usr/bin/proot",
        ).firstOrNull { File(it).canExecute() }

        val activeRoot = if (File("/data/local/senvia/rootfs/bin/sh").exists()) {
            File("/data/local/senvia/rootfs")
        } else {
            profile.rootfs
        }

        val resolvedTarget = targetPath?.let { runCatching { paths.resolve(it) }.getOrNull() }
        val linuxCwd = if (resolvedTarget != null &&
            WorkspaceCapability.LINUX_EXPORT in resolvedTarget.capabilities &&
            WorkspaceCapability.TERMINAL_CWD in resolvedTarget.capabilities
        ) {
            resolvedTarget.linuxPath
        } else {
            profile.home
        }

        if (prootBin != null && File(activeRoot, "bin/sh").exists()) {
            val args = ArrayList<String>()
            args.add("--kill-on-exit")
            args.add("-0")
            args.add("-r")
            args.add(activeRoot.absolutePath)
            for (m in profile.mountPlan.mounts) {
                args.add("-b")
                args.add("${m.androidPath.absolutePath}:${m.linuxPath}")
            }
            args.add("-w")
            args.add(linuxCwd)
            args.add(profile.shell)
            args.add("-l")
            return LinuxLaunchSpec(prootBin, args, activeRoot.absolutePath, profile.environment)
        }

        val fallbackDir = resolvedTarget?.androidFile?.absolutePath
            ?: paths.androidFile(SenviaPath.root(WorkspaceLocation.PROJECTS)).absolutePath
        return LinuxLaunchSpec(
            executable = "/system/bin/sh",
            arguments = emptyList(),
            workingDirectory = fallbackDir,
            environment = profile.environment + mapOf(
                "SENVIA_LINUX_STATUS" to "rootfs_not_installed_run_senvia_ctl",
            ),
        )
    }

    private fun buildDefaultProfile(): LinuxProfile {
        val mounts = paths.linuxRoots().map { wp ->
            LinuxMount(
                androidPath = wp.androidFile,
                linuxPath = wp.linuxPath,
                readOnly = !wp.can(WorkspaceCapability.WRITE),
            )
        }
        val env = linkedMapOf(
            "HOME" to "/home/senvia",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "SENVIA_WORKSPACE" to WorkspacePaths.LINUX_MOUNT_ROOT,
            "SENVIA_MODELS" to paths[WorkspaceLocation.MODELS].linuxPath,
            "SENVIA_PROJECTS" to paths[WorkspaceLocation.PROJECTS].linuxPath,
            "XDG_CONFIG_HOME" to "/home/senvia/.config",
            "XDG_CACHE_HOME" to "/home/senvia/.cache",
            "XDG_DATA_HOME" to "/home/senvia/.local/share",
            "XDG_DOCUMENTS_DIR" to paths[WorkspaceLocation.DOCUMENTS].linuxPath,
            "XDG_DOWNLOAD_DIR" to paths[WorkspaceLocation.DOWNLOADS].linuxPath,
            "XDG_PICTURES_DIR" to "${paths[WorkspaceLocation.MEDIA].linuxPath}/Images",
            "XDG_MUSIC_DIR" to "${paths[WorkspaceLocation.MEDIA].linuxPath}/Audio",
            "XDG_VIDEOS_DIR" to "${paths[WorkspaceLocation.MEDIA].linuxPath}/Video",
        )
        return LinuxProfile(
            id = "linux-default",
            displayName = "Senvia Linux",
            rootfs = paths.linuxPrivateRoot,
            shell = "/bin/bash",
            home = "/home/senvia",
            environment = env,
            mountPlan = LinuxMountPlan(mounts),
        )
    }
}
