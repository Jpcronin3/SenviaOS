package com.senvia.workspace.core

import java.io.File

/**
 * Authoritative bidirectional projection layer between canonical `SenviaPath` identities
 * and physical Android `File`s / Linux `/mnt/senvia/<location>` mount paths.
 *
 * - Enforces component-boundary canonical containment (`root.path + File.separator`) so sibling
 *   prefix collisions (e.g. `Projects` vs `Projects-Evil/file`) and symlinks escaping a root fail.
 * - Never parses or emits SAF document IDs (`SenviaDocumentIdCodec` owns SAF encoding).
 */
class WorkspacePaths private constructor(
    val sharedRoot: File,
    val linuxPrivateRoot: File,
    private val entries: Map<WorkspaceLocation, WorkspacePath>,
) {

    operator fun get(location: WorkspaceLocation): WorkspacePath =
        requireNotNull(entries[location]) { "Missing WorkspaceLocation: $location" }

    fun all(): Collection<WorkspacePath> = entries.values

    fun visibleRoots(): List<WorkspacePath> =
        entries.values.filter { it.visible }

    fun safRoots(): List<WorkspacePath> =
        entries.values.filter { it.visible && it.can(WorkspaceCapability.ANDROID_EXPORT) }

    fun linuxRoots(): List<WorkspacePath> =
        entries.values.filter { it.can(WorkspaceCapability.LINUX_EXPORT) }

    fun resolve(path: SenviaPath): ResolvedWorkspacePath {
        val root = this[path.location]
        val androidFile = resolveContained(
            base = root.androidFile,
            relative = path.relativePath,
        )
        val linuxPath = if (path.relativePath.isEmpty()) {
            root.linuxPath
        } else {
            "${root.linuxPath}/${path.relativePath}"
        }
        return ResolvedWorkspacePath(
            canonical = path,
            androidFile = androidFile,
            linuxPath = linuxPath,
            capabilities = root.capabilities,
        )
    }

    fun androidFile(path: SenviaPath): File =
        resolve(path).androidFile

    fun linuxPath(path: SenviaPath): String =
        resolve(path).linuxPath

    fun contains(path: SenviaPath): Boolean =
        try {
            resolve(path)
            true
        } catch (_: Throwable) {
            false
        }

    fun fromAndroidFile(file: File): SenviaPath? {
        val candidate = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
        val matchingRoot = entries.values
            .map { it to it.androidFile.canonicalFile }
            .filter { (_, base) -> isInsideCanonical(base, candidate) }
            .maxByOrNull { (_, base) -> base.path.length }
            ?: return null

        val workspace = matchingRoot.first
        val base = matchingRoot.second
        val relative = if (candidate == base) {
            ""
        } else {
            candidate.path
                .removePrefix(base.path + File.separator)
                .replace(File.separatorChar, '/')
        }
        return try {
            SenviaPath.create(workspace.location, relative)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun fromLinuxPath(value: String): SenviaPath? {
        require(value.startsWith('/')) { "Linux path must be absolute" }
        val trimmed = if (value.length > 1) value.trimEnd('/') else value
        val matchingRoot = entries.values
            .filter { entry ->
                trimmed == entry.linuxPath || trimmed.startsWith(entry.linuxPath + "/")
            }
            .maxByOrNull { it.linuxPath.length }
            ?: return null

        val relative = if (trimmed == matchingRoot.linuxPath) {
            ""
        } else {
            trimmed.removePrefix(matchingRoot.linuxPath + "/")
        }
        return SenviaPath.create(matchingRoot.location, relative)
    }

    private fun resolveContained(base: File, relative: String): File {
        val canonicalBase = base.canonicalFile
        val target = if (relative.isEmpty()) {
            canonicalBase
        } else {
            File(canonicalBase, relative).canonicalFile
        }
        require(isInsideCanonical(canonicalBase, target)) {
            "Path outside workspace root"
        }
        return target
    }

    private fun isInsideCanonical(canonicalBase: File, canonicalTarget: File): Boolean {
        val basePrefix = if (canonicalBase.path.endsWith(File.separator)) {
            canonicalBase.path
        } else {
            canonicalBase.path + File.separator
        }
        return canonicalTarget == canonicalBase || canonicalTarget.path.startsWith(basePrefix)
    }

    companion object {
        const val LINUX_MOUNT_ROOT = "/mnt/senvia"

        fun create(storage: WorkspaceStorageResolver): WorkspacePaths {
            val senviaShared = storage.sharedRoot()
            val linuxRoot = storage.linuxPrivateRoot()
            val map = LinkedHashMap<WorkspaceLocation, WorkspacePath>()
            for (loc in WorkspaceLocation.values()) {
                map[loc] = WorkspacePath(
                    location = loc,
                    androidFile = storage.rootFor(loc),
                    linuxPath = "$LINUX_MOUNT_ROOT/${loc.linuxRel}",
                    visible = loc.visible,
                    capabilities = loc.defaultCapabilities,
                )
            }
            return WorkspacePaths(
                sharedRoot = senviaShared,
                linuxPrivateRoot = linuxRoot,
                entries = map,
            )
        }
    }
}
