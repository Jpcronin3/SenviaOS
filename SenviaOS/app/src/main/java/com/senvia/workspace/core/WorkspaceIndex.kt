package com.senvia.workspace.core

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArrayList

data class WorkspaceEntry(
    val path: SenviaPath,
    val name: String,
    val androidFile: File,
    val linuxPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val capabilities: Set<WorkspaceCapability>,
    val badges: Set<StorageBadge>,
)

class WorkspaceIndex(private val paths: WorkspacePaths) {
    fun interface Listener {
        fun onDirectoryChanged(directory: SenviaPath)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(l: Listener) { listeners.addIfAbsent(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    fun list(directory: SenviaPath): List<WorkspaceEntry> {
        val dirResolved = runCatching { paths.resolve(directory) }.getOrNull() ?: return emptyList()
        if (!dirResolved.can(WorkspaceCapability.READ) || !dirResolved.androidFile.isDirectory) {
            return emptyList()
        }

        val children = dirResolved.androidFile.listFiles() ?: return emptyList()
        return children
            .filter { !it.name.endsWith(".senvia.tmp") }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .mapNotNull { f ->
                val childPath = runCatching { directory.child(f.name) }.getOrNull() ?: return@mapNotNull null
                val childRes = runCatching { paths.resolve(childPath) }.getOrNull() ?: return@mapNotNull null
                val effectiveCaps = childRes.capabilities.toMutableSet()
                if (!f.canWrite()) {
                    effectiveCaps.remove(WorkspaceCapability.WRITE)
                    effectiveCaps.remove(WorkspaceCapability.CREATE)
                    effectiveCaps.remove(WorkspaceCapability.DELETE)
                    effectiveCaps.remove(WorkspaceCapability.RENAME)
                    effectiveCaps.remove(WorkspaceCapability.MOVE)
                }
                val badges = mutableSetOf(StorageBadge.SHARED, StorageBadge.ANDROID)
                if (childRes.can(WorkspaceCapability.LINUX_EXPORT)) badges.add(StorageBadge.LINUX)
                if (WorkspaceCapability.WRITE !in effectiveCaps) badges.add(StorageBadge.READ_ONLY)
                if (!childRes.can(WorkspaceCapability.ANDROID_EXPORT)) badges.add(StorageBadge.PROTECTED)

                WorkspaceEntry(
                    path = childPath,
                    name = childPath.name,
                    androidFile = childRes.androidFile,
                    linuxPath = childRes.linuxPath,
                    isDirectory = f.isDirectory,
                    sizeBytes = if (f.isFile) f.length() else 0L,
                    modifiedMs = f.lastModified(),
                    capabilities = effectiveCaps,
                    badges = badges,
                )
            }
    }

    fun writeAtomic(target: SenviaPath, bytes: ByteArray) {
        require(!target.isRoot) { "Cannot overwrite workspace root directory" }
        val resolved = paths.resolve(target)
        if (!resolved.can(WorkspaceCapability.WRITE)) {
            throw SecurityException("Write capability denied")
        }
        val dest = resolved.androidFile
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, ".${dest.name}.${System.nanoTime()}.senvia.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (!tmp.renameTo(dest)) {
            tmp.delete()
            throw IllegalStateException("Atomic rename failed")
        }
        target.parent()?.let { notifyChanged(it) }
    }

    fun moveToTrash(target: SenviaPath): Boolean {
        if (target.isRoot || target.location == WorkspaceLocation.TRASH) return false
        val resolved = runCatching { paths.resolve(target) }.getOrNull() ?: return false
        if (!resolved.can(WorkspaceCapability.DELETE) || !resolved.androidFile.exists()) {
            return false
        }
        val trashItem = SenviaPath.root(WorkspaceLocation.TRASH)
            .child("${System.currentTimeMillis()}_${target.name}")
        val trashDest = paths.resolve(trashItem).androidFile
        trashDest.parentFile?.mkdirs()
        val ok = resolved.androidFile.renameTo(trashDest)
        if (ok) {
            target.parent()?.let { notifyChanged(it) }
            notifyChanged(SenviaPath.root(WorkspaceLocation.TRASH))
        }
        return ok
    }

    private fun notifyChanged(dir: SenviaPath) {
        for (l in listeners) l.onDirectoryChanged(dir)
    }
}
