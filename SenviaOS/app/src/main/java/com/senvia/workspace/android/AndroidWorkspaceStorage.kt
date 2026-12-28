package com.senvia.workspace.android

import android.content.Context
import android.os.Build
import android.os.Environment
import com.senvia.workspace.core.WorkspaceLocation
import com.senvia.workspace.core.WorkspaceStorageResolver
import java.io.File

class AndroidWorkspaceStorage(
    private val context: Context,
) : WorkspaceStorageResolver {

    override fun sharedRoot(): File {
        val primary = File(Environment.getExternalStorageDirectory(), "Senvia")
        val hasAllFilesAccess = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        if (hasAllFilesAccess &&
            (primary.isDirectory || runCatching { primary.mkdirs() }.getOrDefault(false)) &&
            primary.canWrite()
        ) {
            return primary
        }
        @Suppress("DEPRECATION")
        val appScopedBase = context.getExternalFilesDir(null)
            ?: context.externalMediaDirs?.firstOrNull()
            ?: context.filesDir
        return File(appScopedBase, "Senvia").apply { mkdirs() }
    }

    override fun linuxPrivateRoot(): File =
        File(context.filesDir, "linux_rootfs")

    override fun rootFor(location: WorkspaceLocation): File {
        if (location == WorkspaceLocation.MODELS || location == WorkspaceLocation.MEDIA) {
            findRemovableSdSenviaRoot()?.let { sdRoot ->
                return File(sdRoot, location.dirName)
            }
        }
        return File(sharedRoot(), location.dirName)
    }

    private fun findRemovableSdSenviaRoot(): File? {
        val dirs = context.getExternalFilesDirs(null) ?: return null
        for (appExtDir in dirs) {
            if (appExtDir == null) continue
            val mounted = Environment.getExternalStorageState(appExtDir) == Environment.MEDIA_MOUNTED
            val removable = runCatching { Environment.isExternalStorageRemovable(appExtDir) }.getOrDefault(false)
            if (mounted && removable) {
                val volRoot = appExtDir.parentFile?.parentFile?.parentFile?.parentFile
                if (volRoot != null && volRoot.canWrite()) {
                    return File(volRoot, "Senvia")
                }
                return File(appExtDir, "Senvia")
            }
        }
        return null
    }
}
