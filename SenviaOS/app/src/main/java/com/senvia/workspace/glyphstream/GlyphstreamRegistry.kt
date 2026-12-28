package com.senvia.workspace.glyphstream

import android.util.Log
import java.util.Locale

/**
 * Canonical SenviaOS Glyphstream Ontology & Symbol Registry (`GR-0.2.1`).
 * Separates acoustic harmonic geometry (`HARMONIC_STRUCTURE`) from biological candidate (`BIO_VOCAL_CANDIDATE`)
 * and confirmed biological vocalization (`HARMONIC_VOICE`), while keeping relation predicates & evidential
 * states off the entity/process concept map.
 */
object GlyphstreamRegistry {
    const val VERSION = "GR-0.2.1"
    private const val LOG_TAG = "GlyphstreamRegistry"

    data class OntologySpec(
        val conceptId: String,
        val glyphCode: String,
        val glyphSymbol: String,
        val category: GlyphConceptCategory,
        val description: String,
    )

    @Volatile
    var technicalFaultMessage: String? = null
        private set

    private val specsById: LinkedHashMap<String, OntologySpec> = linkedMapOf(
        "ANIMAL" to OntologySpec("ANIMAL", "G:0041", "🦌", GlyphConceptCategory.ENTITY, "Living fauna entity observed in world or vision"),
        "STEWARD" to OntologySpec("STEWARD", "G:0048", "◈", GlyphConceptCategory.ENTITY, "Human Steward presence in world space"),
        "BRANCHING_OBJECT" to OntologySpec("BRANCHING_OBJECT", "G:0084", "Ψ", GlyphConceptCategory.ENTITY, "Arboreal or fractal branching structure"),
        "MOTION" to OntologySpec("MOTION", "G:0172", "↝", GlyphConceptCategory.PROCESS, "Active translational or kinematic displacement"),
        "WATER" to OntologySpec("WATER", "G:0204", "≈", GlyphConceptCategory.ENTITY, "Standing pond, stream, or hydrologic basin"),
        "TOWARD" to OntologySpec("TOWARD", "G:0210", "➔", GlyphConceptCategory.DIRECTION, "Radial distance decreasing toward target anchor"),
        "AWAY" to OntologySpec("AWAY", "G:0211", "⇠", GlyphConceptCategory.DIRECTION, "Radial distance increasing away from target anchor"),
        "NORTH" to OntologySpec("NORTH", "G:0301", "↑", GlyphConceptCategory.DIRECTION, "Cardinal -Z world bearing"),
        "EAST" to OntologySpec("EAST", "G:0302", "→", GlyphConceptCategory.DIRECTION, "Cardinal +X world bearing"),
        "SOUTH" to OntologySpec("SOUTH", "G:0303", "↓", GlyphConceptCategory.DIRECTION, "Cardinal +Z world bearing"),
        "WEST" to OntologySpec("WEST", "G:0304", "←", GlyphConceptCategory.DIRECTION, "Cardinal -X world bearing"),
        "TEMP_RISE" to OntologySpec("TEMP_RISE", "G:0401", "△Θ", GlyphConceptCategory.ENVIRONMENT, "Positive thermal gradient dT/dt > threshold"),
        "TEMP_FALL" to OntologySpec("TEMP_FALL", "G:0402", "▽Θ", GlyphConceptCategory.ENVIRONMENT, "Negative thermal gradient dT/dt < -threshold"),
        "TEMP_STABLE" to OntologySpec("TEMP_STABLE", "G:0403", "≡Θ", GlyphConceptCategory.ENVIRONMENT, "Thermal equilibrium within deadband"),
        "HUMIDITY_ELEVATED" to OntologySpec("HUMIDITY_ELEVATED", "G:0410", "◌H", GlyphConceptCategory.ENVIRONMENT, "Elevated psychrometric relative humidity"),
        "AIRFLOW" to OntologySpec("AIRFLOW", "G:0420", "≋V", GlyphConceptCategory.PROCESS, "Advective Boussinesq wind/plume transport"),
        "INTEGRITY" to OntologySpec("INTEGRITY", "G:0501", "⚖", GlyphConceptCategory.INTEGRITY, "First-principles conservation & invariant gate"),
        "DEVIATION" to OntologySpec("DEVIATION", "G:0502", "⚡", GlyphConceptCategory.INTEGRITY, "Out-of-tolerance conservation or invariant drift"),
        "ACOUSTIC_SIGNAL" to OntologySpec("ACOUSTIC_SIGNAL", "G:0601", "♫", GlyphConceptCategory.PROCESS, "Active acoustic waveform envelope observed by EngineEar"),
        "HARMONIC_VOICE" to OntologySpec("HARMONIC_VOICE", "G:0602", "∿", GlyphConceptCategory.PROCESS, "Confirmed biological harmonic vocalization"),
        "ACOUSTIC_TRANSIENT" to OntologySpec("ACOUSTIC_TRANSIENT", "G:0603", "✦", GlyphConceptCategory.PROCESS, "Rapid spectral flux or impulsive acoustic onset"),
        "HARMONIC_STRUCTURE" to OntologySpec("HARMONIC_STRUCTURE", "G:0604", "≋", GlyphConceptCategory.PROCESS, "Periodic harmonic spectrum without assumed biological origin"),
        "BIO_VOCAL_CANDIDATE" to OntologySpec("BIO_VOCAL_CANDIDATE", "G:0605", "◌", GlyphConceptCategory.PROCESS, "Biological vocalization class candidate awaiting harmonic confirmation"),
    )

    private val learnedSpecsById = LinkedHashMap<String, OntologySpec>()
    private val learnedAcousticClassToConcept = LinkedHashMap<String, String>()
    private val learnedFeatureIdToConcept = LinkedHashMap<String, String>()

    fun lookup(conceptId: String): OntologySpec? = synchronized(this) {
        val key = conceptId.uppercase(Locale.US)
        specsById[key] ?: learnedSpecsById[key]
    }

    fun allSpecs(): Collection<OntologySpec> = synchronized(this) {
        val combined = ArrayList<OntologySpec>(specsById.size + learnedSpecsById.size)
        combined.addAll(specsById.values)
        combined.addAll(learnedSpecsById.values)
        combined
    }

    fun registerStructuralGrowthConcept(
        conceptId: String,
        glyphSymbol: String,
        category: GlyphConceptCategory,
        description: String,
        acousticClassAlias: String? = null,
        featureIdAlias: String? = null,
    ): OntologySpec = synchronized(this) {
        val cleanId = conceptId.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9]+"), "_").trim('_').ifEmpty { "LEARNED_ENTITY" }
        val existing = specsById[cleanId] ?: learnedSpecsById[cleanId]
        val spec = existing ?: run {
            val hashIdx = ((cleanId.hashCode() and 0x7FFFFFFF) % 0xFFE) + 1
            val code = String.format(Locale.US, "G:8%03X", hashIdx)
            val created = OntologySpec(
                conceptId = cleanId,
                glyphCode = code,
                glyphSymbol = glyphSymbol.ifBlank { "◈" },
                category = category,
                description = description.ifBlank { "User-guided & LLM-enriched structural ontology entry." },
            )
            learnedSpecsById[cleanId] = created
            created
        }
        val acAlias = acousticClassAlias?.trim()?.uppercase(Locale.US).orEmpty()
        if (acAlias.isNotEmpty()) {
            learnedAcousticClassToConcept[acAlias] = spec.conceptId
        }
        val featAlias = featureIdAlias?.trim()?.removePrefix("F:")?.removePrefix("f:")?.uppercase(Locale.US).orEmpty()
        if (featAlias.isNotEmpty()) {
            learnedFeatureIdToConcept[featAlias] = spec.conceptId
        }
        spec
    }

    fun resolveLearnedAcousticConcept(normClass: String, motifLabel: String): OntologySpec? = synchronized(this) {
        val key = normClass.trim().uppercase(Locale.US)
        val byClass = learnedAcousticClassToConcept[key]
        if (byClass != null) return@synchronized lookup(byClass)
        val cleanMotif = motifLabel.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9]+"), "_").trim('_')
        if (cleanMotif.isNotEmpty()) {
            val byMotif = learnedAcousticClassToConcept[cleanMotif] ?: cleanMotif
            return@synchronized learnedSpecsById[byMotif] ?: specsById[byMotif]
        }
        null
    }

    fun resolveLearnedFeatureConcept(featureId: String): OntologySpec? = synchronized(this) {
        val norm = featureId.trim().removePrefix("F:").removePrefix("f:").uppercase(Locale.US)
        val cid = learnedFeatureIdToConcept[norm] ?: return@synchronized null
        lookup(cid)
    }

    fun buildConcept(
        conceptId: String,
        confidence: Float,
        status: GlyphGroundingStatus,
        provenance: String,
        evidence: String,
    ): GlyphstreamConcept {
        val spec = lookup(conceptId)
        if (spec == null) {
            reportTechnicalFault("Unregistered conceptId `$conceptId` requested from $VERSION")
            return GlyphstreamConcept(
                glyphCode = "G:FFFF",
                conceptId = conceptId,
                glyphSymbol = "?",
                category = GlyphConceptCategory.INTEGRITY,
                confidence = confidence.coerceIn(0f, 1f),
                status = GlyphGroundingStatus.PROVISIONAL,
                provenance = provenance,
                evidence = evidence,
            )
        }
        return GlyphstreamConcept(
            glyphCode = spec.glyphCode,
            conceptId = spec.conceptId,
            glyphSymbol = spec.glyphSymbol,
            category = spec.category,
            confidence = confidence.coerceIn(0f, 1f),
            status = status,
            provenance = provenance,
            evidence = evidence,
        )
    }

    fun buildInstance(
        instanceSuffix: String,
        concept: GlyphstreamConcept,
        sourceObservationId: String,
        timestampMs: Long,
    ): GlyphstreamConceptInstance {
        val cleanSuffix = instanceSuffix.trim().ifEmpty { "01" }.replace("|", "_")
        return GlyphstreamConceptInstance(
            instanceId = "${concept.conceptId}:$cleanSuffix",
            conceptId = concept.conceptId,
            glyphCode = concept.glyphCode,
            glyphSymbol = concept.glyphSymbol,
            category = concept.category,
            confidence = concept.confidence,
            status = concept.status,
            sourceObservationId = sourceObservationId,
            timestampMs = timestampMs,
            provenance = concept.provenance,
            evidence = concept.evidence,
        )
    }

    fun verifyConceptParity(concept: GlyphstreamConcept): Boolean {
        if (technicalFaultMessage != null) return false
        val spec = synchronized(this) {
            specsById[concept.conceptId] ?: learnedSpecsById[concept.conceptId]
        } ?: return false
        return spec.glyphCode == concept.glyphCode && spec.glyphSymbol == concept.glyphSymbol
    }

    fun reportTechnicalFault(message: String, cause: Throwable? = null) {
        technicalFaultMessage = message
        if (cause != null) {
            Log.e(LOG_TAG, "GlyphRegistry technical fault impairing semantic integrity: $message", cause)
        } else {
            Log.e(LOG_TAG, "GlyphRegistry technical fault impairing semantic integrity: $message")
        }
    }

    fun clearTechnicalFaultForSelfTest() {
        technicalFaultMessage = null
    }
}
