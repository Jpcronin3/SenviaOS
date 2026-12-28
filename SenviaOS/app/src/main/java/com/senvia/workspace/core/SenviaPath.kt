package com.senvia.workspace.core

/**
 * SenviaPath is the canonical identity of a workspace object.
 *
 * Android paths, Linux paths, SAF document IDs and content URIs
 * are projections of SenviaPath.
 *
 * No subsystem stores a projected path as identity when a
 * SenviaPath can be stored instead.
 *
 * SenviaPath must never contain:
 *   - /storage/emulated/... or /data/...
 *   - /mnt/senvia/...
 *   - content://... or file://...
 *   - SAF document IDs, user IDs, mount IDs, permissions, File, or Uri objects
 */
data class SenviaPath private constructor(
    val location: WorkspaceLocation,
    val relativePath: String,
) {

    val isRoot: Boolean
        get() = relativePath.isEmpty()

    val name: String
        get() =
            if (relativePath.isEmpty()) {
                location.dirName
            } else {
                relativePath.substringAfterLast('/')
            }

    val depth: Int
        get() =
            if (relativePath.isEmpty()) {
                0
            } else {
                relativePath.count { it == '/' } + 1
            }

    fun parent(): SenviaPath? {
        if (relativePath.isEmpty()) {
            return null
        }
        val slash = relativePath.lastIndexOf('/')
        return if (slash < 0) {
            root(location)
        } else {
            create(location, relativePath.substring(0, slash))
        }
    }

    fun child(name: String): SenviaPath {
        validateComponent(name)
        return create(
            location = location,
            relativePath = if (relativePath.isEmpty()) name else "$relativePath/$name",
        )
    }

    fun resolve(relative: String): SenviaPath {
        if (relative.isEmpty()) {
            return this
        }
        val addition = normalize(relative)
        return create(
            location = location,
            relativePath = if (relativePath.isEmpty()) addition else "$relativePath/$addition",
        )
    }

    fun components(): List<String> =
        if (relativePath.isEmpty()) emptyList() else relativePath.split('/')

    fun isAncestorOf(other: SenviaPath): Boolean {
        if (location != other.location || this == other) {
            return false
        }
        val parentComponents = components()
        val childComponents = other.components()
        if (parentComponents.size >= childComponents.size) {
            return false
        }
        return childComponents.take(parentComponents.size) == parentComponents
    }

    companion object {
        fun root(location: WorkspaceLocation): SenviaPath =
            SenviaPath(location = location, relativePath = "")

        fun create(location: WorkspaceLocation, relativePath: String): SenviaPath =
            SenviaPath(location = location, relativePath = normalize(relativePath))

        internal fun validateComponent(component: String) {
            require(component.isNotEmpty()) { "Empty path component" }
            require(component != ".") { "Dot component not permitted" }
            require(component != "..") { "Parent traversal not permitted" }
            require('/' !in component) { "Path separator not permitted" }
            require('\\' !in component) { "Backslash not permitted" }
            require('\u0000' !in component) { "NUL not permitted" }
        }

        private fun normalize(input: String): String {
            if (input.isEmpty()) {
                return ""
            }
            require(!input.startsWith('/')) { "Absolute path not permitted" }
            require(!input.startsWith('\\')) { "Absolute path not permitted" }
            require('\u0000' !in input) { "NUL not permitted" }

            val components = input.split('/')
            require(components.none { it.isEmpty() }) { "Empty path component" }
            components.forEach { validateComponent(it) }
            return components.joinToString("/")
        }
    }
}
