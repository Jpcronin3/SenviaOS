package com.senvia.workspace.core

import java.io.File

/**
 * Decouples physical volume selection (including removable microSD overflow for large
 * `.gguf` models and media on 32 GB devices) from `WorkspacePaths` canonical identity logic.
 */
interface WorkspaceStorageResolver {
    fun sharedRoot(): File
    fun linuxPrivateRoot(): File
    fun rootFor(location: WorkspaceLocation): File =
        File(sharedRoot(), location.dirName)
}
