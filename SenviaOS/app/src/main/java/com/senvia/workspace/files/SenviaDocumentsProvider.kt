package com.senvia.workspace.files

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.senvia.workspace.core.ResolvedWorkspacePath
import com.senvia.workspace.core.SenviaPath
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.core.WorkspaceCapability
import com.senvia.workspace.core.can

/**
 * Storage Access Framework (SAF) provider strictly layered over `SenviaDocumentIdCodec` ->
 * `SenviaPath` -> `WorkspacePaths.resolve()`.
 *
 * Enforces `WorkspaceCapability.ANDROID_EXPORT` plus granular `WRITE` / `CREATE` / `DELETE`
 * capabilities on every provider entry point.
 */
class SenviaDocumentsProvider @JvmOverloads constructor(
    private val documentIds: SenviaDocumentIdCodec = OpaqueSenviaDocumentIdCodec,
) : DocumentsProvider() {

    private val defaultRootProjection = arrayOf(
        Root.COLUMN_ROOT_ID,
        Root.COLUMN_FLAGS,
        Root.COLUMN_TITLE,
        Root.COLUMN_SUMMARY,
        Root.COLUMN_DOCUMENT_ID,
    )

    private val defaultDocProjection = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_LAST_MODIFIED,
        Document.COLUMN_FLAGS,
        Document.COLUMN_SIZE,
    )

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val paths = SenviaWorkspaceRoot.get(requireNotNull(context)).paths
        val result = MatrixCursor(projection ?: defaultRootProjection)
        for (wp in paths.safRoots()) {
            val rootPath = SenviaPath.root(wp.location)
            var rootFlags = Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD
            if (wp.can(WorkspaceCapability.CREATE)) {
                rootFlags = rootFlags or Root.FLAG_SUPPORTS_CREATE
            }
            result.newRow().apply {
                add(Root.COLUMN_ROOT_ID, wp.location.id.value)
                add(Root.COLUMN_FLAGS, rootFlags)
                add(Root.COLUMN_TITLE, wp.location.title)
                add(Root.COLUMN_SUMMARY, wp.linuxPath)
                add(Root.COLUMN_DOCUMENT_ID, documentIds.encode(rootPath))
            }
        }
        return result
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val resolved = resolveExported(documentId)
        val result = MatrixCursor(projection ?: defaultDocProjection)
        includeResolved(result, resolved)
        return result
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val paths = SenviaWorkspaceRoot.get(requireNotNull(context)).paths
        val parent = resolveExported(parentDocumentId)
        val result = MatrixCursor(projection ?: defaultDocProjection)
        val children = parent.androidFile.listFiles() ?: emptyArray()
        for (f in children) {
            if (f.name.endsWith(".senvia.tmp")) continue
            val childSenvia = runCatching { parent.canonical.child(f.name) }.getOrNull() ?: continue
            val childResolved = runCatching { paths.resolve(childSenvia) }.getOrNull() ?: continue
            if (childResolved.can(WorkspaceCapability.ANDROID_EXPORT)) {
                includeResolved(result, childResolved)
            }
        }
        return result
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val resolved = resolveExported(documentId)
        val wantsWrite = mode.contains('w') || mode.contains('a') || mode.contains('t')
        if (wantsWrite && !resolved.can(WorkspaceCapability.WRITE)) {
            throw SecurityException("Write capability denied for workspace location")
        }
        return ParcelFileDescriptor.open(resolved.androidFile, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(
        parentDocumentId: String,
        mimeType: String,
        displayName: String,
    ): String {
        val paths = SenviaWorkspaceRoot.get(requireNotNull(context)).paths
        val parent = resolveExported(parentDocumentId)
        if (!parent.can(WorkspaceCapability.CREATE) || !parent.can(WorkspaceCapability.WRITE)) {
            throw SecurityException("Create capability denied for workspace location")
        }
        val safeName = displayName.replace("/", "_").replace("\\", "_").trim()
        val childPath = try {
            parent.canonical.child(safeName)
        } catch (_: IllegalArgumentException) {
            throw SecurityException("Rejected invalid document display name")
        }
        val childResolved = paths.resolve(childPath)
        val target = childResolved.androidFile
        val created = if (mimeType == Document.MIME_TYPE_DIR) {
            target.mkdirs() || target.isDirectory
        } else {
            target.createNewFile()
        }
        if (!created) {
            throw IllegalStateException("Unable to create document")
        }
        return documentIds.encode(childPath)
    }

    override fun deleteDocument(documentId: String) {
        val ws = SenviaWorkspaceRoot.get(requireNotNull(context))
        val resolved = resolveExported(documentId)
        if (resolved.canonical.isRoot || !resolved.can(WorkspaceCapability.DELETE)) {
            throw SecurityException("Delete capability denied")
        }
        if (!ws.index.moveToTrash(resolved.canonical)) {
            throw IllegalStateException("Unable to delete document")
        }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean {
        return try {
            val paths = SenviaWorkspaceRoot.get(requireNotNull(context)).paths
            val parentPath = documentIds.decode(parentDocumentId)
            val childPath = documentIds.decode(documentId)
            if (!parentPath.isAncestorOf(childPath)) return false
            val parentRes = paths.resolve(parentPath)
            val childRes = paths.resolve(childPath)
            parentRes.can(WorkspaceCapability.ANDROID_EXPORT) &&
                childRes.can(WorkspaceCapability.ANDROID_EXPORT)
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveExported(documentId: String): ResolvedWorkspacePath {
        val paths = SenviaWorkspaceRoot.get(requireNotNull(context)).paths
        val senviaPath = documentIds.decode(documentId)
        val resolved = try {
            paths.resolve(senviaPath)
        } catch (_: IllegalArgumentException) {
            throw SecurityException("Path outside workspace root")
        }
        if (!resolved.can(WorkspaceCapability.ANDROID_EXPORT) ||
            !resolved.can(WorkspaceCapability.READ)
        ) {
            throw SecurityException("Location is not exported")
        }
        return resolved
    }

    private fun includeResolved(cursor: MatrixCursor, resolved: ResolvedWorkspacePath) {
        val file = resolved.androidFile
        var flags = 0
        if (file.isDirectory && file.canWrite() && resolved.can(WorkspaceCapability.CREATE)) {
            flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        } else if (file.isFile && file.canWrite()) {
            if (resolved.can(WorkspaceCapability.WRITE)) {
                flags = flags or Document.FLAG_SUPPORTS_WRITE
            }
            if (resolved.can(WorkspaceCapability.DELETE) && !resolved.canonical.isRoot) {
                flags = flags or Document.FLAG_SUPPORTS_DELETE
            }
        }
        val mime = if (file.isDirectory) {
            Document.MIME_TYPE_DIR
        } else {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
                ?: "application/octet-stream"
        }
        cursor.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, documentIds.encode(resolved.canonical))
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_DISPLAY_NAME, resolved.canonical.name)
            add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            add(Document.COLUMN_FLAGS, flags)
            add(Document.COLUMN_SIZE, if (file.isFile) file.length() else 0L)
        }
    }
}
