package com.senvia.workspace.glyphstream

/**
 * Common Senvia Observation Contract (`GD-0.3.0`):
 * Subsystems publish observations. Glyphstream interprets them. The shell renders the interpretation.
 * Zero rendering, UI, crypto, or hardware-delegate assumptions exist in this layer.
 */
sealed interface SenviaObservation {
    val source: String
    val timestampMs: Long
    val confidence: Float
}

data class ScalarObservation(
    override val source: String,
    override val timestampMs: Long,
    override val confidence: Float,
    val domain: String,
    val name: String,
    val value: Double,
) : SenviaObservation

data class Vector2DObservation(
    override val source: String,
    override val timestampMs: Long,
    override val confidence: Float,
    val domain: String,
    val name: String,
    val entityTag: String,
    val posX: Double,
    val posZ: Double,
    val vx: Double,
    val vz: Double,
) : SenviaObservation

data class SpatialRegionObservation(
    override val source: String,
    override val timestampMs: Long,
    override val confidence: Float,
    val regionType: String,
    val label: String,
    val centerX: Double,
    val centerZ: Double,
    val radiusM: Double,
) : SenviaObservation

data class AcousticObservation(
    override val source: String,
    override val timestampMs: Long,
    override val confidence: Float,
    val dominantFreqHz: Int,
    val harmonicity01: Float,
    val rmsAmplitude01: Float,
    val transientFlux01: Float,
    val acousticClass: String,
    val motifLabel: String,
    val observationId: String = "",
    val emitterEntityTag: String? = null,
    val sourcePosX: Double? = null,
    val sourcePosZ: Double? = null,
) : SenviaObservation

data class IntegrityToleranceObservation(
    override val source: String,
    override val timestampMs: Long,
    override val confidence: Float,
    val ledgerName: String,
    val errorJoules: Double,
    val relativeDriftRatio: Double,
    val withinTolerance: Boolean,
) : SenviaObservation

data class UnresolvedFeatureObservation(
    override val source: String,
    override val timestampMs: Long,
    override val confidence: Float,
    val featureId: String,
    val seenLayer: String,
    val candidateScores: List<Pair<String, Float>>,
) : SenviaObservation

data class ExpectedModalBinding(
    val subjectInstanceId: String,
    val predicateId: String,
    val objectInstanceId: String,
)

/**
 * Independent simulator ground truth attached only for Grove calibration comparison
 * AFTER Glyphstream has decoded the observation batch purely from measurements.
 */
data class SimulatorCalibrationTruth(
    val entityId: String,
    val activeBehaviorLabel: String,
    val speedMps: Double,
    val trueMovingTowardWater: Boolean,
    val trueCardinalDirection: String,
    val trueDistanceToWaterM: Double,
    val trueEnergyWithinTolerance: Boolean,
    val sceneFaunaCount: Int = 1,
    val expectedCrossModalBindings: List<ExpectedModalBinding> = emptyList(),
    val trueClockSyncWithinTolerance: Boolean = true,
    val trueAudioGateWithinTolerance: Boolean = true,
)

enum class GlyphConceptCategory {
    ENTITY,
    PROCESS,
    DIRECTION,
    ENVIRONMENT,
    INTEGRITY,
}

enum class GlyphGroundingStatus(val badge: String) {
    VERIFIED("VERIFIED"),
    GROUNDED("GROUNDED"),
    PROVISIONAL("PROVISIONAL");

    companion object {
        fun weakest(a: GlyphGroundingStatus, b: GlyphGroundingStatus, capAtGrounded: Boolean = true): GlyphGroundingStatus {
            val raw = when {
                a == PROVISIONAL || b == PROVISIONAL -> PROVISIONAL
                a == VERIFIED && b == VERIFIED -> VERIFIED
                else -> GROUNDED
            }
            return if (capAtGrounded && raw == VERIFIED) GROUNDED else raw
        }
    }
}

data class GlyphstreamConcept(
    val glyphCode: String,
    val conceptId: String,
    val glyphSymbol: String,
    val category: GlyphConceptCategory,
    val confidence: Float,
    val status: GlyphGroundingStatus,
    val provenance: String,
    val evidence: String,
)

/**
 * Instance-scoped concept grounding (`ANIMAL:deer_01`, `WATER:nw_pond_hollow`, `AUDIO:sig_1`)
 * separating ontology concept type (`conceptId`) from scene entity/signal identity (`instanceId`).
 */
data class GlyphstreamConceptInstance(
    val instanceId: String,
    val conceptId: String,
    val glyphCode: String,
    val glyphSymbol: String,
    val category: GlyphConceptCategory,
    val confidence: Float,
    val status: GlyphGroundingStatus,
    val sourceObservationId: String,
    val timestampMs: Long,
    val provenance: String,
    val evidence: String,
)

/**
 * GD2.1 Instance-owned motion record linking kinematic velocity, displacement, and confidence
 * strictly to its originating fauna instance so one entity can never overwrite another's motion.
 */
data class GlyphstreamMotionEvidence(
    val faunaInstance: GlyphstreamConceptInstance,
    val faunaConcept: GlyphstreamConcept,
    val observationId: String,
    val source: String,
    val entityTag: String,
    val timestampMs: Long,
    val posX: Double,
    val posZ: Double,
    val vx: Double,
    val vz: Double,
    val speedMps: Double,
    val isMoving: Boolean,
    val cardinalDirection: String,
    val faunaConfidence: Float,
    val faunaStatus: GlyphGroundingStatus,
    val motionConfidence: Float,
    val motionStatus: GlyphGroundingStatus,
    val motionInstanceId: String,
)

/**
 * GD2.3 Explicit acoustic emitter attribution justification categories.
 */
enum class AcousticAttributionReason(val code: String) {
    AUTHORITATIVE_SOURCE_IDENTITY("AUTHORITATIVE_SOURCE_IDENTITY"),
    INDEPENDENT_CORROBORATION("INDEPENDENT_CORROBORATION"),
    SPATIAL_ASSOCIATION("SPATIAL_ASSOCIATION"),
    TEMPORAL_COOCCURRENCE("TEMPORAL_COOCCURRENCE"),
    AMBIGUOUS_EMITTER("AMBIGUOUS_EMITTER"),
}
