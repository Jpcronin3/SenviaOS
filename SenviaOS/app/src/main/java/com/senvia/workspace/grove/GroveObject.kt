package com.senvia.workspace.grove

import com.senvia.workspace.core.SenviaPath

enum class GroveObjectType { AXIOM, AMBIENCE, ENVIRONMENT, CONCEPT, DOCUMENT, SCROLL, GLYPH, PROTOCOL, CURRICULUM, ARTIFACT }
enum class IntegrityState { ACCEPTED_K, SUPERSEDED }
enum class GroveState { INITIALIZING, READY, MIGRATING, QUARANTINED, SAFE_MODE }

data class GroveStatus(
    val state: GroveState,
    val objectCount: Long?,
    val schemaRevision: Int? = null,
    val diagnostic: String? = null,
)

data class GroveObject(
    val id: GroveId,
    val type: GroveObjectType,
    val title: String,
    val domain: String,
    val symbolicRepr: String?,
    val bodyText: String,
    val artifact: SenviaPath?,
    val artifactMime: String?,
    val integrity: IntegrityState,
    val provenance: GroveProvenance,
    val derivedFrom: GroveId? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

data class GroveRelation(val srcId: GroveId, val dstId: GroveId, val relType: String, val weight: Double)
data class GroveQuery(val text: String, val typeFilter: GroveObjectType? = null, val limit: Int = 20)
