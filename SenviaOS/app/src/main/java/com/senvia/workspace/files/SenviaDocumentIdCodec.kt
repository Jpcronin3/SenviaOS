package com.senvia.workspace.files

import android.util.Base64
import com.senvia.workspace.core.SenviaPath
import com.senvia.workspace.core.WorkspaceLocation
import com.senvia.workspace.core.WorkspaceLocationId
import java.nio.charset.StandardCharsets

/**
 * Translates between canonical `SenviaPath` identities and opaque SAF provider document IDs.
 * Clients never see raw filesystem pathnames or `/` hierarchies inside document IDs.
 */
interface SenviaDocumentIdCodec {
    fun encode(path: SenviaPath): String
    fun decode(documentId: String): SenviaPath
}

object OpaqueSenviaDocumentIdCodec : SenviaDocumentIdCodec {
    private const val PREFIX = "sv1."
    private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

    override fun encode(path: SenviaPath): String {
        val wire = "${path.location.id.value}\n${path.relativePath}"
        val encoded = Base64.encodeToString(wire.toByteArray(StandardCharsets.UTF_8), FLAGS)
        return "$PREFIX$encoded"
    }

    override fun decode(documentId: String): SenviaPath {
        if (!documentId.startsWith(PREFIX)) {
            throw SecurityException("Unrecognized Senvia document identifier")
        }
        val payload = try {
            val raw = Base64.decode(documentId.substring(PREFIX.length), FLAGS)
            String(raw, StandardCharsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            throw SecurityException("Malformed Senvia document identifier")
        }
        val nl = payload.indexOf('\n')
        if (nl <= 0) {
            throw SecurityException("Malformed Senvia document payload")
        }
        val locId = WorkspaceLocationId(payload.substring(0, nl))
        val location = WorkspaceLocation.fromId(locId)
            ?: throw SecurityException("Unknown Senvia workspace root")
        val relative = payload.substring(nl + 1)
        return try {
            SenviaPath.create(location, relative)
        } catch (_: IllegalArgumentException) {
            throw SecurityException("Invalid canonical Senvia path")
        }
    }
}
