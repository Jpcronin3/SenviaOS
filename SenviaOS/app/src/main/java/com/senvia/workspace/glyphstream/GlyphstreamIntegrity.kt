package com.senvia.workspace.glyphstream

/**
 * Epistemic & Structural Integrity Model for Glyphstream (`GD-0.2.1`).
 */
enum class GlyphstreamResultStatus(val displayLabel: String, val headerBadge: String) {
    COMPLETE_STABLE("COMPLETE / STABLE", "NOMINAL"),
    PARTIAL_STABLE("PARTIAL / STABLE", "NOMINAL"),
    PARTIAL_PROVISIONAL("PARTIAL / PROVISIONAL", "PROVISIONAL"),
    CONFLICTED("CONFLICTED", "CONFLICTED"),
    INVALID("INVALID", "FAULT"),
}

enum class IntegrityGateVerdict(val label: String) {
    PASS("PASS"),
    FAIL("FAIL"),
    NOT_TESTED("NOT TESTED"),
}

data class GlyphstreamIntegrityReport(
    val decoderVersion: String,
    val registryVersion: String,
    val observationCount: Int,
    val groundedCount: Int,
    val provisionalCount: Int,
    val conflictedCount: Int,
    val unknownCount: Int,
    val orphanedCount: Int,
    val groundingGate: IntegrityGateVerdict,
    val provenanceGate: IntegrityGateVerdict,
    val relationsGate: IntegrityGateVerdict,
    val glyphParityGate: IntegrityGateVerdict,
    val serializationGate: IntegrityGateVerdict,
    val roundTripGate: IntegrityGateVerdict,
    val resultStatus: GlyphstreamResultStatus,
    val diagnosticNotes: List<String> = emptyList(),
)

object GlyphstreamIntegrityEvaluator {

    fun evaluate(
        decoderVersion: String,
        observations: List<SenviaObservation>,
        concepts: List<GlyphstreamConcept>,
        relations: List<GlyphstreamRelation>,
        unknowns: List<GlyphstreamFeature>,
        explicitConflicts: List<String>,
        roundTripVerdict: IntegrityGateVerdict = IntegrityGateVerdict.NOT_TESTED,
    ): GlyphstreamIntegrityReport {
        val notes = ArrayList<String>()
        notes.addAll(explicitConflicts)

        val regFault = GlyphstreamRegistry.technicalFaultMessage
        if (regFault != null) {
            notes.add("Registry technical fault: $regFault")
        }

        val unresolvedMapped = unknowns.any { it.status == FeatureGroundingState.UNRESOLVED && it.mappedConceptId != null }
        val invalidGrounded = concepts.any {
            (it.status == GlyphGroundingStatus.GROUNDED || it.status == GlyphGroundingStatus.VERIFIED) && it.confidence < 0.50f
        }
        val groundingGate = if (!unresolvedMapped && !invalidGrounded && regFault == null) {
            IntegrityGateVerdict.PASS
        } else {
            if (unresolvedMapped) notes.add("Ungrounded feature illegally promoted to concept")
            if (invalidGrounded) notes.add("Concept marked GROUNDED below 0.50 threshold")
            IntegrityGateVerdict.FAIL
        }

        val provenanceOk = concepts.all { it.provenance.isNotBlank() } && relations.all { it.provenance.isNotBlank() }
        val provenanceGate = if (provenanceOk) IntegrityGateVerdict.PASS else {
            notes.add("Missing provenance tag on concept or relation")
            IntegrityGateVerdict.FAIL
        }

        val parityOk = concepts.all { GlyphstreamRegistry.verifyConceptParity(it) }
        val glyphParityGate = if (parityOk) IntegrityGateVerdict.PASS else {
            notes.add("Glyph-to-label parity fault in concept set")
            IntegrityGateVerdict.FAIL
        }

        val conceptIds = concepts.map { it.conceptId }.toSet()
        var orphaned = 0
        for (rel in relations) {
            val subjPresent = rel.subjectId in conceptIds
            val objPresent = rel.objectId in conceptIds
            if (!subjPresent || !objPresent) {
                if (!rel.provisional) {
                    orphaned++
                }
            }
        }
        val relationsGate = if (orphaned == 0) IntegrityGateVerdict.PASS else {
            notes.add("Detected $orphaned orphaned non-provisional relation(s)")
            IntegrityGateVerdict.FAIL
        }

        val groundedCnt = concepts.count {
            it.status == GlyphGroundingStatus.GROUNDED || it.status == GlyphGroundingStatus.VERIFIED
        }
        val provisionalCnt = concepts.count { it.status == GlyphGroundingStatus.PROVISIONAL } +
            relations.count { it.provisional || it.evidenceState == RelationEvidenceState.AMBIGUOUS }
        val conflictedCnt = explicitConflicts.size +
            relations.count { it.evidenceState == RelationEvidenceState.CONFLICTED }
        val unknownCnt = unknowns.count { it.status == FeatureGroundingState.UNRESOLVED }

        val serializationGate = if (concepts.isNotEmpty() || unknowns.isNotEmpty() || observations.isNotEmpty()) {
            IntegrityGateVerdict.PASS
        } else {
            IntegrityGateVerdict.FAIL
        }

        val hardFailure = groundingGate == IntegrityGateVerdict.FAIL ||
            provenanceGate == IntegrityGateVerdict.FAIL ||
            glyphParityGate == IntegrityGateVerdict.FAIL ||
            relationsGate == IntegrityGateVerdict.FAIL ||
            serializationGate == IntegrityGateVerdict.FAIL ||
            roundTripVerdict == IntegrityGateVerdict.FAIL

        val resultStatus = when {
            hardFailure -> GlyphstreamResultStatus.INVALID
            conflictedCnt > 0 -> GlyphstreamResultStatus.CONFLICTED
            provisionalCnt > 0 -> GlyphstreamResultStatus.PARTIAL_PROVISIONAL
            unknownCnt > 0 -> GlyphstreamResultStatus.PARTIAL_STABLE
            else -> GlyphstreamResultStatus.COMPLETE_STABLE
        }

        return GlyphstreamIntegrityReport(
            decoderVersion = decoderVersion,
            registryVersion = GlyphstreamRegistry.VERSION,
            observationCount = observations.size,
            groundedCount = groundedCnt,
            provisionalCount = provisionalCnt,
            conflictedCount = conflictedCnt,
            unknownCount = unknownCnt,
            orphanedCount = orphaned,
            groundingGate = groundingGate,
            provenanceGate = provenanceGate,
            relationsGate = relationsGate,
            glyphParityGate = glyphParityGate,
            serializationGate = serializationGate,
            roundTripGate = roundTripVerdict,
            resultStatus = resultStatus,
            diagnosticNotes = notes,
        )
    }
}
