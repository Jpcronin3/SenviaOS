package com.senvia.workspace.grove

import com.senvia.workspace.core.SenviaPath

enum class GroveProposalStatus { PROPOSED, ACCEPTED, REJECTED, SUPERSEDED }

data class GeneratedProposal(
    val proposedType: GroveObjectType,
    val proposedTitle: String,
    val domain: String,
    val symbolicRepr: String? = null,
    val bodyText: String,
    val engine: String,
    val model: String,
    val targetArtifactRelativePath: String? = null,
    val sourceRefs: List<GroveId> = emptyList(),
)

data class GroveProposal(
    val id: GroveProposalId,
    val proposedType: GroveObjectType,
    val proposedTitle: String,
    val domain: String,
    val symbolicRepr: String?,
    val bodyText: String,
    val artifact: SenviaPath?,
    val artifactSha256: String,
    val targetArtifactRelativePath: String?,
    val sourceRefs: List<GroveId>,
    val provenance: GroveProvenance.Generated,
    val status: GroveProposalStatus,
    val rejectionReason: String? = null,
    val promotedObjectId: GroveId? = null,
    val createdAtMs: Long,
    val decidedAtMs: Long? = null,
)
