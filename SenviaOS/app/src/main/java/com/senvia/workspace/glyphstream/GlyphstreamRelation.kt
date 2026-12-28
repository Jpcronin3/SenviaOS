package com.senvia.workspace.glyphstream

import java.util.Locale

enum class RelationEvidenceState(val badge: String) {
    OBSERVED("OBSERVED"),
    INFERRED("INFERRED"),
    CO_OCCURRENT("CO_OCCURRENT"),
    ASSOCIATED("ASSOCIATED"),
    CORROBORATED("CORROBORATED"),
    AMBIGUOUS("AMBIGUOUS"),
    CONFLICTED("CONFLICTED"),
}

/**
 * Directed semantic relationship binding concepts (and specific concept instances) within a GlyphstreamFrame.
 * Evidential status (`evidenceState`, including `CORROBORATED`) lives on the individual relation it supports
 * rather than polluting the global concept table.
 */
data class GlyphstreamRelation(
    val subjectId: String,
    val predicateId: String,
    val objectId: String,
    val vectorTag: String,
    val confidence: Float,
    val provisional: Boolean = false,
    val provenance: String = "GD-0.3.0/BIND",
    val subjectInstanceId: String = subjectId,
    val objectInstanceId: String = objectId,
    val evidenceState: RelationEvidenceState = RelationEvidenceState.OBSERVED,
) {
    fun formatConfidence3(): String {
        val c = confidence.coerceIn(0f, 1f)
        val base = if (c >= 0.9995f) "1.000" else String.format(Locale.US, ".%03d", (c * 1000f).toInt().coerceIn(0, 999))
        return if (provisional) "$base?" else base
    }

    fun formatConfidence2(): String {
        val c = confidence.coerceIn(0f, 1f)
        val base = if (c >= 0.995f) "1.00" else String.format(Locale.US, ".%02d", (c * 100f).toInt().coerceIn(0, 99))
        return if (provisional) "$base?" else base
    }
}
