package com.senvia.workspace.core

import java.io.File

/**
 * String-backed location identity preparing SenviaWorkspace for future dynamic roots
 * (`usb:4A17-22F1`, `saf:work-drive`) alongside built-in `WorkspaceLocation` roots.
 */
@JvmInline
value class WorkspaceLocationId(val value: String) {
    init {
        require(value.isNotBlank() && '/' !in value && '\u0000' !in value) {
            "Invalid WorkspaceLocationId"
        }
    }
}

enum class WorkspaceCapability {
    READ,
    WRITE,
    CREATE,
    DELETE,
    RENAME,
    COPY,
    MOVE,
    SHARE,
    ANDROID_EXPORT,
    LINUX_EXPORT,
    TERMINAL_CWD,
}

enum class StorageBadge {
    SHARED,
    ANDROID,
    LINUX,
    READ_ONLY,
    PROTECTED,
}

enum class WorkspaceLocation(
    val id: WorkspaceLocationId,
    val dirName: String,
    val linuxRel: String,
    val title: String,
    val visible: Boolean,
    val defaultCapabilities: Set<WorkspaceCapability>,
) {
    HOME(
        id = WorkspaceLocationId("senvia:home"),
        dirName = "Home",
        linuxRel = "home",
        title = "Senvia Home",
        visible = true,
        defaultCapabilities = CapSets.FULL_EXPORTED,
    ),
    DOCUMENTS(
        id = WorkspaceLocationId("senvia:documents"),
        dirName = "Documents",
        linuxRel = "documents",
        title = "Senvia Documents",
        visible = true,
        defaultCapabilities = CapSets.WORKSPACE_RW,
    ),
    DOWNLOADS(
        id = WorkspaceLocationId("senvia:downloads"),
        dirName = "Downloads",
        linuxRel = "downloads",
        title = "Senvia Downloads",
        visible = true,
        defaultCapabilities = CapSets.WORKSPACE_RW,
    ),
    PROJECTS(
        id = WorkspaceLocationId("senvia:projects"),
        dirName = "Projects",
        linuxRel = "projects",
        title = "Senvia Projects",
        visible = true,
        defaultCapabilities = CapSets.FULL_EXPORTED,
    ),
    MODELS(
        id = WorkspaceLocationId("senvia:models"),
        dirName = "Models",
        linuxRel = "models",
        title = "Senvia Models",
        visible = true,
        defaultCapabilities = CapSets.FULL_EXPORTED,
    ),
    MEDIA(
        id = WorkspaceLocationId("senvia:media"),
        dirName = "Media",
        linuxRel = "media",
        title = "Senvia Media",
        visible = true,
        defaultCapabilities = CapSets.FULL_EXPORTED,
    ),
    GROVE(
        id = WorkspaceLocationId("senvia:grove"),
        dirName = "Grove",
        linuxRel = "grove",
        title = "Senvia Grove",
        visible = true,
        defaultCapabilities = CapSets.FULL_EXPORTED,
    ),
    ALPHEU_VISION(
        id = WorkspaceLocationId("senvia:alpheu"),
        dirName = "Alpheu-Vision",
        linuxRel = "alpheu-vision",
        title = "Alpheu Vision",
        visible = true,
        defaultCapabilities = CapSets.WORKSPACE_RW,
    ),
    EXCHANGE(
        id = WorkspaceLocationId("senvia:exchange"),
        dirName = "Exchange",
        linuxRel = "exchange",
        title = "Senvia Exchange",
        visible = true,
        defaultCapabilities = CapSets.FULL_EXPORTED,
    ),
    TRASH(
        id = WorkspaceLocationId("senvia:trash"),
        dirName = "Trash",
        linuxRel = "trash",
        title = "Senvia Trash",
        visible = false,
        defaultCapabilities = CapSets.TRASH_INTERNAL,
    );

    private object CapSets {
        val FULL_EXPORTED: Set<WorkspaceCapability> = setOf(
            WorkspaceCapability.READ,
            WorkspaceCapability.WRITE,
            WorkspaceCapability.CREATE,
            WorkspaceCapability.DELETE,
            WorkspaceCapability.RENAME,
            WorkspaceCapability.COPY,
            WorkspaceCapability.MOVE,
            WorkspaceCapability.SHARE,
            WorkspaceCapability.ANDROID_EXPORT,
            WorkspaceCapability.LINUX_EXPORT,
            WorkspaceCapability.TERMINAL_CWD,
        )

        val WORKSPACE_RW: Set<WorkspaceCapability> = setOf(
            WorkspaceCapability.READ,
            WorkspaceCapability.WRITE,
            WorkspaceCapability.CREATE,
            WorkspaceCapability.DELETE,
            WorkspaceCapability.RENAME,
            WorkspaceCapability.COPY,
            WorkspaceCapability.MOVE,
            WorkspaceCapability.SHARE,
            WorkspaceCapability.LINUX_EXPORT,
            WorkspaceCapability.TERMINAL_CWD,
        )

        val READ_ONLY_ARCHIVE: Set<WorkspaceCapability> = setOf(
            WorkspaceCapability.READ,
            WorkspaceCapability.COPY,
            WorkspaceCapability.SHARE,
            WorkspaceCapability.LINUX_EXPORT,
            WorkspaceCapability.TERMINAL_CWD,
        )

        val TRASH_INTERNAL: Set<WorkspaceCapability> = setOf(
            WorkspaceCapability.READ,
            WorkspaceCapability.WRITE,
            WorkspaceCapability.CREATE,
            WorkspaceCapability.DELETE,
            WorkspaceCapability.MOVE,
        )
    }

    companion object {
        private val BY_ID = values().associateBy { it.id }
        private val BY_NAME = values().associateBy { it.name }

        fun fromId(id: WorkspaceLocationId): WorkspaceLocation? = BY_ID[id]
        fun fromWireName(name: String): WorkspaceLocation? = BY_NAME[name.trim().uppercase()]
    }
}

data class WorkspacePath(
    val location: WorkspaceLocation,
    val androidFile: File,
    val linuxPath: String,
    val visible: Boolean,
    val capabilities: Set<WorkspaceCapability>,
) {
    fun can(capability: WorkspaceCapability): Boolean = capability in capabilities
}

data class ResolvedWorkspacePath(
    val canonical: SenviaPath,
    val androidFile: File,
    val linuxPath: String,
    val capabilities: Set<WorkspaceCapability>,
)

fun ResolvedWorkspacePath.can(capability: WorkspaceCapability): Boolean =
    capability in capabilities
