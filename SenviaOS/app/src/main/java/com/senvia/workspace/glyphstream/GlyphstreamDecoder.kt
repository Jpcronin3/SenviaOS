package com.senvia.workspace.glyphstream

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Hardened Stage B Cross-Modal Glyphstream Decoder (`GD-0.3.0`):
 *
 * GD1 — Decoder Integrity:
 *   - GD1.1 Explicit CalibrationCheckState (PASS / FAIL / UNTESTED) per subsystem; missing data never passes
 *   - GD1.2 Deterministic 5-tier evidence ranking independent of input observation ordering
 *   - GD1.3 Shared normalizeConfidence() & finite validation (zero artificial lower-confidence clamps)
 *   - GD1.4 Overflow-safe 250 ms temporal synchronization with explicit INVALID_TIMESTAMP vs OUT_OF_WINDOW
 *   - GD1.5 Structured GlyphstreamEvidenceLedger (DIRECT_OBSERVATION vs DERIVED_INFERENCE, rationale & conflicts)
 *
 * GD2 — Instance Attribution:
 *   - GD2.1 Instance-owned GlyphstreamMotionEvidence (one entity's motion never overwrites another's)
 *   - GD2.2 Multi-instance spatial binding across all (fauna, water_region) pairs with deterministic ranking
 *   - GD2.3 Acoustic emitter attribution requiring AUTHORITATIVE_SOURCE_IDENTITY or INDEPENDENT_CORROBORATION for EMITS
 *   - GD2.4 Source-, time-, frequency-, and class-aware acoustic conflict integrity (pairwise, order-invariant)
 *   - GD2.5 Strict cross-modal branch independence (Fauna/Audio, Water/Water-Audio, Kinematics/Spatial)
 */
object GlyphstreamDecoder {
    const val VERSION = "GD-0.3.0"
    const val CROSS_MODAL_MAX_SKEW_MS = 250L
    private const val CROSS_MODAL_MIN_TEMPORAL_FIT = 0.40f
    private const val CROSS_MODAL_EMIT_THRESHOLD = 0.45f
    private const val FEATURE_GROUNDING_THRESHOLD = 0.75f
    private const val FEATURE_MARGIN_THRESHOLD = 0.22f
    private const val MOTION_SPEED_THRESHOLD_MPS = 0.035

    private val SUPPORTED_ACOUSTIC_CLASSES = setOf(
        "BIO_VOCAL",
        "WATER_FLOW",
        "MECHANICAL",
        "TRANSIENT_SHOCK",
        "AMBIENT",
    )

    enum class TemporalSyncStatus(val badge: String) {
        SYNCHRONIZED("SYNCHRONIZED"),
        BELOW_MIN_FIT("BELOW_MIN_FIT"),
        OUT_OF_WINDOW("OUT_OF_WINDOW"),
        INVALID_TIMESTAMP("INVALID_TIMESTAMP"),
    }

    data class TemporalSyncResult(
        val status: TemporalSyncStatus,
        val skewMs: Long?,
        val temporalFit: Float,
    ) {
        val isSynchronized: Boolean get() = status == TemporalSyncStatus.SYNCHRONIZED
    }

    private data class EvidenceRankKey(
        val validatedConfidence: Float,
        val timestampMs: Long,
        val stableObservationId: String,
        val canonicalSourceId: String,
        val tieBreaker: String,
    ) : Comparable<EvidenceRankKey> {
        override fun compareTo(other: EvidenceRankKey): Int {
            val cDiff = other.validatedConfidence - validatedConfidence
            if (abs(cDiff) > 1e-5f) return if (cDiff > 0f) 1 else -1
            val aValid = isTimestampValid(timestampMs)
            val bValid = isTimestampValid(other.timestampMs)
            if (aValid != bValid) return if (aValid) -1 else 1
            if (timestampMs != other.timestampMs) return other.timestampMs.compareTo(timestampMs)
            val idCmp = stableObservationId.compareTo(other.stableObservationId)
            if (idCmp != 0) return idCmp
            val srcCmp = canonicalSourceId.compareTo(other.canonicalSourceId)
            if (srcCmp != 0) return srcCmp
            return tieBreaker.compareTo(other.tieBreaker)
        }
    }

    data class GroundedConceptEvidence<T : SenviaObservation>(
        val concept: GlyphstreamConcept,
        val instance: GlyphstreamConceptInstance,
        val observation: T,
        val obsOrderKey: String,
        val rawConfidence: Float = observation.confidence,
        val stableObservationId: String = obsOrderKey,
        val canonicalSourceId: String = observation.source.trim().uppercase(Locale.US),
    )

    private data class NormalizedObsEntry(
        val obs: SenviaObservation,
        val validatedConf: Float,
        val stableId: String,
        val canonicalSource: String,
        val fingerprint: String,
        val rankKey: EvidenceRankKey,
    )

    /**
     * GD1.3 Shared confidence normalization:
     * Rejects NaN, Infinite, and negative values; preserves legitimate measured probabilities in [0.0, 1.0]
     * without inflating weak evidence via an artificial lower bound.
     */
    fun normalizeConfidence(raw: Float): Float? {
        if (!raw.isFinite() || raw < 0.0f) return null
        return raw.coerceIn(0.0f, 1.0f)
    }

    /**
     * GD1.4 Timestamp validity & overflow-safe delta calculation across the full signed 64-bit range.
     */
    fun isTimestampValid(tsMs: Long): Boolean = tsMs > 0L

    private fun safeAbsDiff(a: Long, b: Long): Long {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        if (lo < 0L && hi > 0L && hi > Long.MAX_VALUE + lo) {
            return Long.MAX_VALUE
        }
        return hi - lo
    }

    fun evaluateTemporalSync(firstTimestampMs: Long, secondTimestampMs: Long): TemporalSyncResult {
        if (!isTimestampValid(firstTimestampMs) || !isTimestampValid(secondTimestampMs)) {
            return TemporalSyncResult(TemporalSyncStatus.INVALID_TIMESTAMP, null, 0.0f)
        }
        val skew = safeAbsDiff(firstTimestampMs, secondTimestampMs)
        if (skew > CROSS_MODAL_MAX_SKEW_MS) {
            return TemporalSyncResult(TemporalSyncStatus.OUT_OF_WINDOW, skew, 0.0f)
        }
        val fit = ((CROSS_MODAL_MAX_SKEW_MS - skew).toDouble() / CROSS_MODAL_MAX_SKEW_MS.toDouble())
            .toFloat()
            .coerceIn(0.0f, 1.0f)
        val status = if (fit >= CROSS_MODAL_MIN_TEMPORAL_FIT) {
            TemporalSyncStatus.SYNCHRONIZED
        } else {
            TemporalSyncStatus.BELOW_MIN_FIT
        }
        return TemporalSyncResult(status, skew, fit)
    }

    fun isWithinSyncWindow(firstTimestampMs: Long, secondTimestampMs: Long): Boolean =
        evaluateTemporalSync(firstTimestampMs, secondTimestampMs).isSynchronized

    fun temporalAlignment(firstTimestampMs: Long, secondTimestampMs: Long): Float =
        evaluateTemporalSync(firstTimestampMs, secondTimestampMs).temporalFit

    private fun <T : SenviaObservation> rankKeyForEvidence(ev: GroundedConceptEvidence<T>): EvidenceRankKey =
        EvidenceRankKey(
            validatedConfidence = ev.concept.confidence,
            timestampMs = ev.observation.timestampMs,
            stableObservationId = ev.stableObservationId,
            canonicalSourceId = ev.canonicalSourceId,
            tieBreaker = ev.obsOrderKey,
        )

    private fun <T : SenviaObservation> pickStrongerEvidence(
        current: GroundedConceptEvidence<T>?,
        candidate: GroundedConceptEvidence<T>,
    ): GroundedConceptEvidence<T> {
        if (current == null) return candidate
        return if (rankKeyForEvidence(candidate) < rankKeyForEvidence(current)) candidate else current
    }

    private fun stableObservationId(obs: SenviaObservation): String {
        val src = obs.source.trim().uppercase(Locale.US)
        return when (obs) {
            is Vector2DObservation -> String.format(
                Locale.US,
                "v2d:%s:%s:%s:%s:%d",
                src,
                obs.domain.trim().lowercase(Locale.US),
                obs.name.trim().lowercase(Locale.US),
                obs.entityTag.trim().lowercase(Locale.US).ifEmpty { "anon" },
                obs.timestampMs,
            )
            is SpatialRegionObservation -> String.format(
                Locale.US,
                "reg:%s:%s:%s:%d",
                src,
                obs.regionType.trim().lowercase(Locale.US),
                obs.label.trim().lowercase(Locale.US),
                obs.timestampMs,
            )
            is AcousticObservation -> obs.observationId.trim().ifBlank {
                String.format(
                    Locale.US,
                    "ac:%s:%s:%d:%s:%d",
                    src,
                    obs.acousticClass.trim().uppercase(Locale.US),
                    obs.dominantFreqHz,
                    obs.emitterEntityTag?.trim()?.lowercase(Locale.US) ?: "-",
                    obs.timestampMs,
                )
            }
            is ScalarObservation -> String.format(
                Locale.US,
                "sca:%s:%s:%s:%d",
                src,
                obs.domain.trim().lowercase(Locale.US),
                obs.name.trim().lowercase(Locale.US),
                obs.timestampMs,
            )
            is IntegrityToleranceObservation -> String.format(
                Locale.US,
                "int:%s:%s:%d",
                src,
                obs.ledgerName.trim(),
                obs.timestampMs,
            )
            is UnresolvedFeatureObservation -> String.format(
                Locale.US,
                "unk:%s:%s:%s:%d",
                src,
                obs.featureId.trim().uppercase(Locale.US),
                obs.seenLayer.trim(),
                obs.timestampMs,
            )
        }
    }

    private fun canonicalFingerprint(obs: SenviaObservation): String {
        val base = "${obs.source.trim().uppercase(Locale.US)}|${obs.timestampMs}|${String.format(Locale.US, "%.6f", obs.confidence)}"
        return when (obs) {
            is Vector2DObservation -> String.format(
                Locale.US,
                "$base|V2D|%s|%s|%s|%.5f|%.5f|%.5f|%.5f",
                obs.domain, obs.name, obs.entityTag, obs.posX, obs.posZ, obs.vx, obs.vz,
            )
            is SpatialRegionObservation -> String.format(
                Locale.US,
                "$base|REG|%s|%s|%.5f|%.5f|%.5f",
                obs.regionType, obs.label, obs.centerX, obs.centerZ, obs.radiusM,
            )
            is AcousticObservation -> String.format(
                Locale.US,
                "$base|AC|%s|%s|%d|%.5f|%.5f|%.5f|%s|%s|%s|%s",
                obs.observationId,
                obs.acousticClass.trim().uppercase(Locale.US),
                obs.dominantFreqHz,
                obs.harmonicity01,
                obs.rmsAmplitude01,
                obs.transientFlux01,
                obs.motifLabel,
                obs.emitterEntityTag.orEmpty(),
                obs.sourcePosX?.let { String.format(Locale.US, "%.5f", it) } ?: "null",
                obs.sourcePosZ?.let { String.format(Locale.US, "%.5f", it) } ?: "null",
            )
            is ScalarObservation -> String.format(
                Locale.US,
                "$base|SCA|%s|%s|%.6f",
                obs.domain, obs.name, obs.value,
            )
            is IntegrityToleranceObservation -> String.format(
                Locale.US,
                "$base|INT|%s|%.6f|%.6f|%s",
                obs.ledgerName, obs.errorJoules, obs.relativeDriftRatio, obs.withinTolerance,
            )
            is UnresolvedFeatureObservation -> {
                val cStr = obs.candidateScores.sortedWith(compareByDescending<Pair<String, Float>> { it.second }.thenBy { it.first })
                    .joinToString(",") { "${it.first}:${String.format(Locale.US, "%.5f", it.second)}" }
                "$base|UNK|${obs.featureId}|${obs.seenLayer}|$cStr"
            }
        }
    }

    private fun validateObservation(obs: SenviaObservation): String? {
        if (normalizeConfidence(obs.confidence) == null) {
            return "Rejected ${obs.source} observation: invalid confidence (${obs.confidence})"
        }
        return when (obs) {
            is Vector2DObservation -> {
                if (!obs.posX.isFinite() || !obs.posZ.isFinite() || !obs.vx.isFinite() || !obs.vz.isFinite()) {
                    "Rejected Vector2DObservation(${obs.entityTag}): non-finite coordinates or velocity"
                } else null
            }
            is SpatialRegionObservation -> {
                if (!obs.centerX.isFinite() || !obs.centerZ.isFinite() || !obs.radiusM.isFinite() || obs.radiusM <= 0.0 || obs.label.isBlank()) {
                    "Rejected SpatialRegionObservation(${obs.label}): invalid geometry or blank label"
                } else null
            }
            is AcousticObservation -> {
                val sxOk = obs.sourcePosX == null || obs.sourcePosX.isFinite()
                val szOk = obs.sourcePosZ == null || obs.sourcePosZ.isFinite()
                if (obs.dominantFreqHz <= 0 ||
                    !obs.harmonicity01.isFinite() || obs.harmonicity01 < 0f ||
                    !obs.rmsAmplitude01.isFinite() || obs.rmsAmplitude01 < 0f ||
                    !obs.transientFlux01.isFinite() || obs.transientFlux01 < 0f ||
                    !sxOk || !szOk
                ) {
                    "Rejected AcousticObservation(${obs.dominantFreqHz}Hz): invalid spectral or spatial scalar"
                } else null
            }
            is ScalarObservation -> {
                if (!obs.value.isFinite()) "Rejected ScalarObservation(${obs.name}): non-finite value" else null
            }
            is IntegrityToleranceObservation -> {
                if (!obs.errorJoules.isFinite() || !obs.relativeDriftRatio.isFinite()) {
                    "Rejected IntegrityToleranceObservation(${obs.ledgerName}): non-finite drift metric"
                } else null
            }
            is UnresolvedFeatureObservation -> {
                if (obs.featureId.isBlank() || obs.candidateScores.any { !it.second.isFinite() || it.second < 0f }) {
                    "Rejected UnresolvedFeatureObservation(${obs.featureId}): invalid candidate score"
                } else null
            }
        }
    }

    private fun areAcousticClassesIncompatible(classA: String, classB: String): Boolean {
        if (classA == classB) return false
        val pair = if (classA < classB) classA to classB else classB to classA
        return when (pair) {
            "BIO_VOCAL" to "MECHANICAL",
            "BIO_VOCAL" to "WATER_FLOW",
            "MECHANICAL" to "WATER_FLOW" -> true
            else -> false
        }
    }

    fun decode(
        frameId: Long,
        sessionHex: String,
        snapshot: FeatureSnapshot,
        verifyRoundTrip: Boolean = false,
    ): GlyphstreamFrame {
        val ts = snapshot.timestampMs
        val obsList = snapshot.observations
        val sources = LinkedHashSet<String>()
        sources.add(snapshot.sourceId.trim().uppercase(Locale.US))
        for (o in obsList) {
            sources.add(o.source.trim().uppercase(Locale.US))
        }

        val traceEvents = ArrayList<GlyphstreamTraceEvent>()
        val conceptsById = LinkedHashMap<String, GlyphstreamConcept>()
        val conceptRankById = HashMap<String, EvidenceRankKey>()
        val instances = ArrayList<GlyphstreamConceptInstance>()
        val relations = ArrayList<GlyphstreamRelation>()
        val unknowns = ArrayList<GlyphstreamFeature>()
        val conflicts = ArrayList<String>()
        val evidenceRecords = ArrayList<GlyphstreamEvidenceRecord>()
        val acousticConflictRecords = ArrayList<AcousticConflictRecord>()
        val rejectedObservations = ArrayList<String>()

        fun putRankedConcept(concept: GlyphstreamConcept, rank: EvidenceRankKey) {
            val existingRank = conceptRankById[concept.conceptId]
            if (existingRank == null || rank < existingRank) {
                conceptRankById[concept.conceptId] = rank
                conceptsById[concept.conceptId] = concept
            }
        }

        // Validate, deduplicate, and canonical-sort all input observations for 100% order independence (GD1.2, GD1.3)
        val seenFingerprints = HashSet<String>()
        val validEntries = ArrayList<NormalizedObsEntry>(obsList.size)
        for (rawObs in obsList) {
            val errMsg = validateObservation(rawObs)
            if (errMsg != null) {
                rejectedObservations.add(errMsg)
                conflicts.add(errMsg)
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = if (isTimestampValid(rawObs.timestampMs)) rawObs.timestampMs else ts,
                        kind = TraceEventKind.FLT,
                        channel = rawObs.source.ifBlank { "DECODER" },
                        summary = errMsg,
                        confidence = 0f,
                    )
                )
                continue
            }
            val validConf = normalizeConfidence(rawObs.confidence) ?: continue
            val fp = canonicalFingerprint(rawObs)
            if (!seenFingerprints.add(fp)) continue
            val stId = stableObservationId(rawObs)
            val canonSrc = rawObs.source.trim().uppercase(Locale.US)
            validEntries.add(
                NormalizedObsEntry(
                    obs = rawObs,
                    validatedConf = validConf,
                    stableId = stId,
                    canonicalSource = canonSrc,
                    fingerprint = fp,
                    rankKey = EvidenceRankKey(validConf, rawObs.timestampMs, stId, canonSrc, fp),
                )
            )
        }
        validEntries.sortWith { a, b -> a.rankKey.compareTo(b.rankKey) }

        val hasSimFaunaInBatch = validEntries.any {
            val o = it.obs
            o is Vector2DObservation && (o.domain.equals("fauna", ignoreCase = true) || o.name == "entity_motion")
        }

        val motionCandidatesByTag = LinkedHashMap<String, GroundedConceptEvidence<Vector2DObservation>>()
        val visionFaunaCorroborators = ArrayList<GroundedConceptEvidence<Vector2DObservation>>()
        val waterByLabel = LinkedHashMap<String, GroundedConceptEvidence<SpatialRegionObservation>>()
        val validAcousticEntries = ArrayList<NormalizedObsEntry>()

        var sawGroveSource = snapshot.sourceId.equals("GROVE", ignoreCase = true)

        var obsClockSkewRatio: Double? = null
        var obsClockConf: Float = 0.0f
        var obsClockSource: String = "GROVE_SELF"
        var obsClockTsMs: Long = ts
        var obsClockRank: EvidenceRankKey? = null
        var obsCflDtSec: Double? = null
        var obsCflRank: EvidenceRankKey? = null

        var obsSuppressionRatio: Double? = null
        var obsAudioGateConf: Float = 0.0f
        var obsAudioGateSource: String = "GROVE_SELF"
        var obsAudioGateTsMs: Long = ts
        var obsAudioSupRank: EvidenceRankKey? = null
        var obsTailClipRatio: Double? = null
        var obsAudioClipRank: EvidenceRankKey? = null

        var obsEnergyDriftSlopeWatts: Double? = null
        var obsSlopeRank: EvidenceRankKey? = null
        val pendingIntegrityByLedger = LinkedHashMap<String, Pair<EvidenceRankKey, IntegrityToleranceObservation>>()

        // 1. Normalize & classify direct observations across modalities deterministically
        for (entry in validEntries) {
            val obs = entry.obs
            val obsConf = entry.validatedConf
            val obsId = entry.stableId
            if (obs.source.equals("GROVE", ignoreCase = true)) sawGroveSource = true

            when (obs) {
                is Vector2DObservation -> {
                    val speed = hypot(obs.vx, obs.vz)
                    traceEvents.add(
                        GlyphstreamTraceEvent(
                            timestampMs = obs.timestampMs,
                            kind = TraceEventKind.OBS,
                            channel = obs.source,
                            summary = if (obs.name == "entity_motion") "entity_candidate (${obs.entityTag})" else obs.name,
                            confidence = obsConf,
                        )
                    )
                    val isFaunaDomain = obs.domain.equals("fauna", ignoreCase = true) || obs.name == "entity_motion"
                    val isVisionFauna = obs.domain.equals("vision_fauna", ignoreCase = true) && obsConf >= 0.50f
                    if (isFaunaDomain || isVisionFauna) {
                        val isStandAloneVision = isVisionFauna && !hasSimFaunaInBatch
                        val tagKey = obs.entityTag.trim().ifBlank { "vision_fauna" }.lowercase(Locale.US)
                        val fStatus = when {
                            obsConf >= (if (isVisionFauna) 0.72f else 0.70f) -> GlyphGroundingStatus.GROUNDED
                            else -> GlyphGroundingStatus.PROVISIONAL
                        }
                        val provTag = if (isVisionFauna) "${obs.source}/SOBEL_DOG" else "${obs.source}/FAUNA"
                        val evStr = if (isVisionFauna) {
                            String.format(Locale.US, "optical_contour=(%.1f,%.1f)m", obs.posX, obs.posZ)
                        } else {
                            String.format(Locale.US, "%s pos=(%.1f,%.1f)m", obs.entityTag, obs.posX, obs.posZ)
                        }
                        val animalConcept = GlyphstreamRegistry.buildConcept(
                            conceptId = "ANIMAL",
                            confidence = obsConf,
                            status = fStatus,
                            provenance = provTag,
                            evidence = evStr,
                        )
                        putRankedConcept(animalConcept, entry.rankKey)
                        if (isVisionFauna) {
                            traceEvents.add(
                                GlyphstreamTraceEvent(
                                    timestampMs = obs.timestampMs + 2L,
                                    kind = TraceEventKind.MAP,
                                    channel = obs.source,
                                    summary = "F1023 → ANIMAL (vision)",
                                    confidence = obsConf,
                                    provisional = fStatus == GlyphGroundingStatus.PROVISIONAL,
                                )
                            )
                        }
                        val inst = GlyphstreamRegistry.buildInstance(obs.entityTag.ifBlank { tagKey }, animalConcept, obsId, obs.timestampMs)
                        val ev = GroundedConceptEvidence(animalConcept, inst, obs, entry.fingerprint, obsConf, obsId, entry.canonicalSource)
                        if (isFaunaDomain || isStandAloneVision) {
                            val existing = motionCandidatesByTag[tagKey]
                            motionCandidatesByTag[tagKey] = pickStrongerEvidence(existing, ev)
                        } else {
                            visionFaunaCorroborators.add(ev)
                        }
                    } else if (obs.domain.equals("atmosphere", ignoreCase = true) && speed >= 0.08) {
                        val aStatus = if (obsConf >= 0.70f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL
                        putRankedConcept(
                            GlyphstreamRegistry.buildConcept(
                                conceptId = "AIRFLOW",
                                confidence = obsConf,
                                status = aStatus,
                                provenance = "${obs.source}/THERMO",
                                evidence = String.format(Locale.US, "wind=%.2f m/s", speed),
                            ),
                            entry.rankKey,
                        )
                    }
                }

                is SpatialRegionObservation -> {
                    traceEvents.add(
                        GlyphstreamTraceEvent(
                            timestampMs = obs.timestampMs + 4L,
                            kind = TraceEventKind.OBS,
                            channel = obs.source,
                            summary = "${obs.regionType}_region (${obs.label})",
                            confidence = obsConf,
                        )
                    )
                    if (obs.regionType.equals("water", ignoreCase = true)) {
                        val wStatus = when {
                            obsConf >= 0.99f -> GlyphGroundingStatus.VERIFIED
                            obsConf >= 0.70f -> GlyphGroundingStatus.GROUNDED
                            else -> GlyphGroundingStatus.PROVISIONAL
                        }
                        val wConcept = GlyphstreamRegistry.buildConcept(
                            conceptId = "WATER",
                            confidence = obsConf,
                            status = wStatus,
                            provenance = "${obs.source}/SIMULATION",
                            evidence = String.format(Locale.US, "%s center=(%.1f,%.1f)m", obs.label, obs.centerX, obs.centerZ),
                        )
                        putRankedConcept(wConcept, entry.rankKey)
                        val wKey = obs.label.trim().lowercase(Locale.US)
                        val inst = GlyphstreamRegistry.buildInstance(obs.label, wConcept, obsId, obs.timestampMs)
                        val ev = GroundedConceptEvidence(wConcept, inst, obs, entry.fingerprint, obsConf, obsId, entry.canonicalSource)
                        waterByLabel[wKey] = pickStrongerEvidence(waterByLabel[wKey], ev)
                    }
                }

                is ScalarObservation -> {
                    traceEvents.add(
                        GlyphstreamTraceEvent(
                            timestampMs = obs.timestampMs + 1L,
                            kind = TraceEventKind.OBS,
                            channel = obs.source,
                            summary = "${obs.domain}.${obs.name}",
                            confidence = obsConf,
                        )
                    )
                    val sStatus = if (obsConf >= 0.70f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL
                    when (obs.name) {
                        "temp_delta_c" -> {
                            val conceptId = when {
                                obs.value > 0.06 -> "TEMP_RISE"
                                obs.value < -0.06 -> "TEMP_FALL"
                                else -> "TEMP_STABLE"
                            }
                            putRankedConcept(
                                GlyphstreamRegistry.buildConcept(
                                    conceptId = conceptId,
                                    confidence = obsConf,
                                    status = sStatus,
                                    provenance = "${obs.source}/AIR_THERMO",
                                    evidence = String.format(Locale.US, "dT=%+.2f C", obs.value),
                                ),
                                entry.rankKey,
                            )
                        }
                        "relative_humidity" -> {
                            if (obs.value >= 0.66) {
                                putRankedConcept(
                                    GlyphstreamRegistry.buildConcept(
                                        conceptId = "HUMIDITY_ELEVATED",
                                        confidence = obsConf,
                                        status = sStatus,
                                        provenance = "${obs.source}/AIR_THERMO",
                                        evidence = String.format(Locale.US, "RH=%.1f%%", obs.value * 100.0),
                                    ),
                                    entry.rankKey,
                                )
                            }
                        }
                        "branching_edge_density" -> {
                            if (obs.value >= 0.18) {
                                val bStatus = if (obs.value >= 0.30 && obsConf >= 0.70f) {
                                    GlyphGroundingStatus.GROUNDED
                                } else {
                                    GlyphGroundingStatus.PROVISIONAL
                                }
                                putRankedConcept(
                                    GlyphstreamRegistry.buildConcept(
                                        conceptId = "BRANCHING_OBJECT",
                                        confidence = obsConf,
                                        status = bStatus,
                                        provenance = "${obs.source}/SOBEL_ORIENT",
                                        evidence = String.format(Locale.US, "edge_aniso=%.2f", obs.value),
                                    ),
                                    entry.rankKey,
                                )
                                traceEvents.add(
                                    GlyphstreamTraceEvent(
                                        timestampMs = obs.timestampMs + 2L,
                                        kind = TraceEventKind.MAP,
                                        channel = obs.source,
                                        summary = "F8842 → BRANCHING_OBJECT",
                                        confidence = obsConf,
                                        provisional = bStatus == GlyphGroundingStatus.PROVISIONAL,
                                    )
                                )
                            }
                        }
                        "clock_skew_ratio" -> {
                            if (obsClockRank == null || entry.rankKey < obsClockRank!!) {
                                obsClockRank = entry.rankKey
                                obsClockSkewRatio = obs.value
                                obsClockConf = obsConf
                                obsClockSource = obs.source
                                obsClockTsMs = obs.timestampMs
                            }
                        }
                        "cfl_dt_sec" -> {
                            if (obsCflRank == null || entry.rankKey < obsCflRank!!) {
                                obsCflRank = entry.rankKey
                                obsCflDtSec = obs.value
                                if (obsClockRank == null) {
                                    obsClockConf = obsConf
                                    obsClockSource = obs.source
                                    obsClockTsMs = obs.timestampMs
                                }
                            }
                        }
                        "tone_suppression_ratio" -> {
                            if (obsAudioSupRank == null || entry.rankKey < obsAudioSupRank!!) {
                                obsAudioSupRank = entry.rankKey
                                obsSuppressionRatio = obs.value
                                obsAudioGateConf = maxOf(obsAudioGateConf, obsConf)
                                obsAudioGateSource = obs.source
                                obsAudioGateTsMs = obs.timestampMs
                            }
                        }
                        "static_tail_clip_ratio" -> {
                            if (obsAudioClipRank == null || entry.rankKey < obsAudioClipRank!!) {
                                obsAudioClipRank = entry.rankKey
                                obsTailClipRatio = obs.value
                                obsAudioGateConf = maxOf(obsAudioGateConf, obsConf)
                                obsAudioGateSource = obs.source
                                obsAudioGateTsMs = obs.timestampMs
                            }
                        }
                        "energy_drift_slope_watts" -> {
                            if (obsSlopeRank == null || entry.rankKey < obsSlopeRank!!) {
                                obsSlopeRank = entry.rankKey
                                obsEnergyDriftSlopeWatts = obs.value
                            }
                        }
                    }
                }

                is AcousticObservation -> {
                    validAcousticEntries.add(entry)
                }

                is IntegrityToleranceObservation -> {
                    traceEvents.add(
                        GlyphstreamTraceEvent(
                            timestampMs = obs.timestampMs + 5L,
                            kind = TraceEventKind.OBS,
                            channel = obs.source,
                            summary = "energy_ledger (${obs.ledgerName})",
                            confidence = obsConf,
                        )
                    )
                    val curInt = pendingIntegrityByLedger[obs.ledgerName]
                    if (curInt == null || entry.rankKey < curInt.first) {
                        pendingIntegrityByLedger[obs.ledgerName] = Pair(entry.rankKey, obs)
                    }
                }

                is UnresolvedFeatureObservation -> {
                    val sorted = obs.candidateScores
                        .map { FeatureCandidate(it.first, it.second.coerceIn(0f, 1f)) }
                        .sortedWith(compareByDescending<FeatureCandidate> { it.score }.thenBy { it.label })
                    val top = sorted.firstOrNull()
                    val runnerUp = sorted.getOrNull(1)
                    val topScore: Float = top?.score ?: 0f
                    val runScore: Float = runnerUp?.score ?: 0f
                    val margin = topScore - runScore
                    val learnedSpec = GlyphstreamRegistry.resolveLearnedFeatureConcept(obs.featureId)
                    val topIsRealConcept = top != null && !top.label.startsWith("<") && GlyphstreamRegistry.lookup(top.label.uppercase(Locale.US)) != null
                    if (learnedSpec != null && obsConf >= 0.50f) {
                        val lStatus = if (obsConf >= 0.70f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL
                        putRankedConcept(
                            GlyphstreamRegistry.buildConcept(
                                conceptId = learnedSpec.conceptId,
                                confidence = obsConf,
                                status = lStatus,
                                provenance = "${obs.source}/STRUCTURAL_GROWTH",
                                evidence = "Matched user/LLM learned concept for ${obs.featureId}",
                            ),
                            entry.rankKey,
                        )
                        traceEvents.add(
                            GlyphstreamTraceEvent(
                                timestampMs = obs.timestampMs + 7L,
                                kind = TraceEventKind.MAP,
                                channel = obs.source,
                                summary = "${obs.featureId} → ${learnedSpec.conceptId}",
                                confidence = obsConf,
                                provisional = lStatus == GlyphGroundingStatus.PROVISIONAL,
                            )
                        )
                    } else if (top != null && topIsRealConcept && top.score >= FEATURE_GROUNDING_THRESHOLD && margin >= FEATURE_MARGIN_THRESHOLD) {
                        val cid = top.label.uppercase(Locale.US)
                        putRankedConcept(
                            GlyphstreamRegistry.buildConcept(
                                conceptId = cid,
                                confidence = top.score,
                                status = GlyphGroundingStatus.GROUNDED,
                                provenance = "${obs.source}/${obs.seenLayer}",
                                evidence = "Grounded from feature ${obs.featureId}",
                            ),
                            entry.rankKey,
                        )
                        traceEvents.add(
                            GlyphstreamTraceEvent(
                                timestampMs = obs.timestampMs + 7L,
                                kind = TraceEventKind.MAP,
                                channel = obs.source,
                                summary = "${obs.featureId} → $cid",
                                confidence = top.score,
                            )
                        )
                    } else {
                        val feat = GlyphstreamFeature(
                            featureId = obs.featureId.removePrefix("F:"),
                            status = FeatureGroundingState.UNRESOLVED,
                            activation = obsConf,
                            seenLayer = obs.seenLayer,
                            candidates = sorted,
                            groundingVerdict = "INSUFFICIENT",
                            actionTaken = "NONE",
                            mappedConceptId = null,
                        )
                        unknowns.add(feat)
                        traceEvents.add(
                            GlyphstreamTraceEvent(
                                timestampMs = obs.timestampMs + 8L,
                                kind = TraceEventKind.UNK,
                                channel = obs.source,
                                summary = feat.displayCode(),
                                confidence = feat.activation,
                            )
                        )
                    }
                }
            }
        }

        // GD2.4 Order-Invariant Pairwise Acoustic Conflict Integrity + Acoustic Concept Extraction
        val conflictedAudioObsIds = HashSet<String>()
        val acousticEntriesSorted = validAcousticEntries.sortedWith(
            compareBy<NormalizedObsEntry> { it.stableId }.thenBy { it.rankKey }
        )
        for (i in acousticEntriesSorted.indices) {
            val eA = acousticEntriesSorted[i]
            val obsA = eA.obs as AcousticObservation
            val classA = obsA.acousticClass.trim().uppercase(Locale.US)
            for (j in i + 1 until acousticEntriesSorted.size) {
                val eB = acousticEntriesSorted[j]
                val obsB = eB.obs as AcousticObservation
                val classB = obsB.acousticClass.trim().uppercase(Locale.US)
                if (!areAcousticClassesIncompatible(classA, classB)) continue

                // Same carrier proximity check
                val freqTol = maxOf(35, (minOf(obsA.dominantFreqHz, obsB.dominantFreqHz) * 0.05).toInt())
                if (abs(obsA.dominantFreqHz - obsB.dominantFreqHz) > freqTol) continue

                // Temporal overlap check (must lie inside 250ms window to conflict)
                val sync = evaluateTemporalSync(obsA.timestampMs, obsB.timestampMs)
                val skew = sync.skewMs ?: continue
                if (skew > CROSS_MODAL_MAX_SKEW_MS) continue

                // Independent sources or distinct localized/authoritative emitters can legitimately coexist at similar frequencies!
                if (eA.canonicalSource != eB.canonicalSource) continue
                val tagA = obsA.emitterEntityTag?.trim()?.lowercase(Locale.US).orEmpty()
                val tagB = obsB.emitterEntityTag?.trim()?.lowercase(Locale.US).orEmpty()
                if (tagA.isNotEmpty() && tagB.isNotEmpty() && tagA != tagB) continue
                if (obsA.sourcePosX != null && obsA.sourcePosZ != null && obsB.sourcePosX != null && obsB.sourcePosZ != null) {
                    val dSrc = hypot(obsA.sourcePosX - obsB.sourcePosX, obsA.sourcePosZ - obsB.sourcePosZ)
                    if (dSrc > 3.0) continue
                }

                conflictedAudioObsIds.add(eA.stableId)
                conflictedAudioObsIds.add(eB.stableId)
                val cfMsg = "AUDIO conflict [${eA.stableId} (${obsA.dominantFreqHz}Hz $classA) vs ${eB.stableId} (${obsB.dominantFreqHz}Hz $classB) skew=${skew}ms]"
                conflicts.add(cfMsg)
                acousticConflictRecords.add(
                    AcousticConflictRecord(
                        leftObservationId = eA.stableId,
                        rightObservationId = eB.stableId,
                        leftSource = eA.canonicalSource,
                        rightSource = eB.canonicalSource,
                        leftFreqHz = obsA.dominantFreqHz,
                        rightFreqHz = obsB.dominantFreqHz,
                        leftClass = classA,
                        rightClass = classB,
                        skewMs = skew,
                        summary = cfMsg,
                    )
                )
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = maxOf(obsA.timestampMs, obsB.timestampMs) + 3L,
                        kind = TraceEventKind.FLT,
                        channel = obsA.source,
                        summary = "AUDIO_CLASS_CONFLICT ($classA vs $classB)",
                        confidence = minOf(eA.validatedConf, eB.validatedConf),
                    )
                )
            }
        }

        val bioVocalEvidences = ArrayList<GroundedConceptEvidence<AcousticObservation>>()
        val waterFlowAudioEvidences = ArrayList<GroundedConceptEvidence<AcousticObservation>>()
        var bestGenericAudioEv: GroundedConceptEvidence<AcousticObservation>? = null
        var bestHarmonicStructEv: GroundedConceptEvidence<AcousticObservation>? = null
        var bestTransientAudioEv: GroundedConceptEvidence<AcousticObservation>? = null

        for (entry in validAcousticEntries) {
            val obs = entry.obs as AcousticObservation
            val sigConf = entry.validatedConf
            val obsId = entry.stableId
            val normClass = obs.acousticClass.trim().uppercase(Locale.US)
            val harm01 = obs.harmonicity01.coerceIn(0f, 1f)
            val flux01 = obs.transientFlux01.coerceIn(0f, 1f)
            val rms01 = obs.rmsAmplitude01.coerceIn(0f, 1f)

            traceEvents.add(
                GlyphstreamTraceEvent(
                    timestampMs = obs.timestampMs + 3L,
                    kind = TraceEventKind.OBS,
                    channel = obs.source,
                    summary = "acoustic_${normClass.lowercase(Locale.US)} (${obs.dominantFreqHz}Hz)",
                    confidence = sigConf,
                    provisional = sigConf < 0.72f,
                )
            )

            val learnedAudioSpec = if (normClass !in SUPPORTED_ACOUSTIC_CLASSES) {
                GlyphstreamRegistry.resolveLearnedAcousticConcept(normClass, obs.motifLabel)
            } else null

            if (normClass !in SUPPORTED_ACOUSTIC_CLASSES && learnedAudioSpec == null) {
                val unFeat = GlyphstreamFeature(
                    featureId = "F4419",
                    status = FeatureGroundingState.UNRESOLVED,
                    activation = sigConf,
                    seenLayer = "ENGINE_EAR/UNSUPPORTED_CLASS",
                    candidates = listOf(FeatureCandidate("<unsupported:$normClass>", sigConf)),
                    groundingVerdict = "UNSUPPORTED_ACOUSTIC_CLASS",
                    actionTaken = "RETAINED_UNRESOLVED",
                    mappedConceptId = null,
                )
                unknowns.add(unFeat)
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = obs.timestampMs + 4L,
                        kind = TraceEventKind.UNK,
                        channel = obs.source,
                        summary = unFeat.displayCode(),
                        confidence = sigConf,
                    )
                )
            } else if (learnedAudioSpec != null && sigConf >= 0.50f) {
                val lStatus = if (sigConf >= 0.72f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL
                val lConcept = GlyphstreamRegistry.buildConcept(
                    conceptId = learnedAudioSpec.conceptId,
                    confidence = sigConf,
                    status = lStatus,
                    provenance = "${obs.source}/STRUCTURAL_GROWTH",
                    evidence = String.format(Locale.US, "%s %dHz rms=%.2f", obs.motifLabel, obs.dominantFreqHz, rms01),
                )
                putRankedConcept(lConcept, entry.rankKey)
                instances.add(GlyphstreamRegistry.buildInstance(obsId, lConcept, obsId, obs.timestampMs))
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = obs.timestampMs + 4L,
                        kind = TraceEventKind.MAP,
                        channel = obs.source,
                        summary = "F4419 → ${learnedAudioSpec.conceptId}",
                        confidence = sigConf,
                        provisional = lStatus == GlyphGroundingStatus.PROVISIONAL,
                    )
                )
            } else if (sigConf >= 0.56f) {
                val sigStatus = if (sigConf >= 0.72f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL
                val sigConcept = GlyphstreamRegistry.buildConcept(
                    conceptId = "ACOUSTIC_SIGNAL",
                    confidence = sigConf,
                    status = sigStatus,
                    provenance = "${obs.source}/ENGINE_EAR",
                    evidence = String.format(Locale.US, "%s %dHz rms=%.2f", obs.motifLabel, obs.dominantFreqHz, rms01),
                )
                putRankedConcept(sigConcept, entry.rankKey)
                val sigInst = GlyphstreamRegistry.buildInstance(obsId, sigConcept, obsId, obs.timestampMs)
                instances.add(sigInst)
                val sigEv = GroundedConceptEvidence(sigConcept, sigInst, obs, entry.fingerprint, sigConf, obsId, entry.canonicalSource)
                bestGenericAudioEv = pickStrongerEvidence(bestGenericAudioEv, sigEv)

                if (normClass == "WATER_FLOW") {
                    waterFlowAudioEvidences.add(sigEv)
                }

                val hasHarmonicGeom = harm01 >= 0.42f
                val isBioClass = (normClass == "BIO_VOCAL")
                if (isBioClass && hasHarmonicGeom && sigConf >= 0.72f) {
                    val hConf = ((sigConf * 0.65f) + (harm01 * 0.35f)).coerceIn(0f, 1f)
                    val hStatus = if (hConf >= 0.72f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL
                    val hvConcept = GlyphstreamRegistry.buildConcept(
                        conceptId = "HARMONIC_VOICE",
                        confidence = hConf,
                        status = hStatus,
                        provenance = "${obs.source}/BIO_SPECTRAL",
                        evidence = String.format(Locale.US, "F0=%dHz H=%.0f%%", obs.dominantFreqHz, harm01 * 100f),
                    )
                    putRankedConcept(hvConcept, entry.rankKey)
                    val hvInst = GlyphstreamRegistry.buildInstance(obsId, hvConcept, obsId, obs.timestampMs)
                    instances.add(hvInst)
                    bioVocalEvidences.add(GroundedConceptEvidence(hvConcept, hvInst, obs, entry.fingerprint, sigConf, obsId, entry.canonicalSource))
                    traceEvents.add(
                        GlyphstreamTraceEvent(
                            timestampMs = obs.timestampMs + 4L,
                            kind = TraceEventKind.MAP,
                            channel = obs.source,
                            summary = "F4410 → HARMONIC_VOICE",
                            confidence = hConf,
                            provisional = hStatus == GlyphGroundingStatus.PROVISIONAL,
                        )
                    )
                } else if (isBioClass) {
                    val bcConcept = GlyphstreamRegistry.buildConcept(
                        conceptId = "BIO_VOCAL_CANDIDATE",
                        confidence = sigConf,
                        status = GlyphGroundingStatus.PROVISIONAL,
                        provenance = "${obs.source}/BIO_CLASSIFIER",
                        evidence = String.format(Locale.US, "%s F0=%dHz H=%.0f%%", obs.motifLabel, obs.dominantFreqHz, harm01 * 100f),
                    )
                    putRankedConcept(bcConcept, entry.rankKey)
                    val bcInst = GlyphstreamRegistry.buildInstance(obsId, bcConcept, obsId, obs.timestampMs)
                    instances.add(bcInst)
                    bioVocalEvidences.add(GroundedConceptEvidence(bcConcept, bcInst, obs, entry.fingerprint, sigConf, obsId, entry.canonicalSource))
                } else if (hasHarmonicGeom) {
                    val hsConf = ((sigConf * 0.62f) + (harm01 * 0.38f)).coerceIn(0f, 1f)
                    val hsStatus = GlyphGroundingStatus.weakest(sigStatus, if (hsConf >= 0.72f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL)
                    val hsConcept = GlyphstreamRegistry.buildConcept(
                        conceptId = "HARMONIC_STRUCTURE",
                        confidence = hsConf,
                        status = hsStatus,
                        provenance = "${obs.source}/SPECTRAL_GEOMETRY",
                        evidence = String.format(Locale.US, "F0=%dHz H=%.0f%% (%s)", obs.dominantFreqHz, harm01 * 100f, normClass),
                    )
                    putRankedConcept(hsConcept, entry.rankKey)
                    val hsInst = GlyphstreamRegistry.buildInstance(obsId, hsConcept, obsId, obs.timestampMs)
                    instances.add(hsInst)
                    bestHarmonicStructEv = pickStrongerEvidence(bestHarmonicStructEv, GroundedConceptEvidence(hsConcept, hsInst, obs, entry.fingerprint, sigConf, obsId, entry.canonicalSource))
                }

                if (flux01 >= 0.35f || normClass == "TRANSIENT_SHOCK") {
                    val tConf = ((sigConf * 0.60f) + (flux01 * 0.40f)).coerceIn(0f, 1f)
                    val tStatus = GlyphGroundingStatus.weakest(sigStatus, if (tConf >= 0.72f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL)
                    val trConcept = GlyphstreamRegistry.buildConcept(
                        conceptId = "ACOUSTIC_TRANSIENT",
                        confidence = tConf,
                        status = tStatus,
                        provenance = "${obs.source}/TEMPORAL_DELTA",
                        evidence = String.format(Locale.US, "flux=%.2f %s", flux01, obs.motifLabel),
                    )
                    putRankedConcept(trConcept, entry.rankKey)
                    val trInst = GlyphstreamRegistry.buildInstance(obsId, trConcept, obsId, obs.timestampMs)
                    instances.add(trInst)
                    bestTransientAudioEv = pickStrongerEvidence(bestTransientAudioEv, GroundedConceptEvidence(trConcept, trInst, obs, entry.fingerprint, sigConf, obsId, entry.canonicalSource))
                }
            } else {
                val acFeat = GlyphstreamFeature(
                    featureId = "F4410",
                    status = FeatureGroundingState.UNRESOLVED,
                    activation = sigConf,
                    seenLayer = "ENGINE_EAR/BAND16",
                    candidates = listOf(
                        FeatureCandidate("acoustic_signal", sigConf),
                        FeatureCandidate("<ambient_floor>", (1f - sigConf).coerceIn(0.0f, 1.0f)),
                    ),
                    groundingVerdict = "LOW_SNR_RETAINED",
                    actionTaken = "NONE",
                    mappedConceptId = null,
                )
                unknowns.add(acFeat)
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = obs.timestampMs + 4L,
                        kind = TraceEventKind.UNK,
                        channel = obs.source,
                        summary = acFeat.displayCode(),
                        confidence = acFeat.activation,
                    )
                )
            }
        }

        for (pf in snapshot.preExtractedFeatures) {
            if (pf.status == FeatureGroundingState.UNRESOLVED && unknowns.none { it.normalizedId() == pf.normalizedId() }) {
                unknowns.add(pf)
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = ts + 9L,
                        kind = TraceEventKind.UNK,
                        channel = snapshot.sourceId,
                        summary = pf.displayCode(),
                        confidence = pf.activation,
                    )
                )
            }
        }

        val hasTransientEv = bestTransientAudioEv != null
        val hasHarmStructEv = bestHarmonicStructEv != null
        val hasGenericAudioEv = bestGenericAudioEv != null
        if (hasTransientEv && !hasGenericAudioEv && !hasHarmStructEv) {
            // Retain typed slot visibility
        }

        // 2A. GD2.1 Instance-Owned Motion + GD2.2 Multi-Instance Spatial Binding (Branch 3)
        val faunaEvidences = motionCandidatesByTag.values.sortedWith { a, b -> rankKeyForEvidence(a).compareTo(rankKeyForEvidence(b)) }
        val waterEvidences = waterByLabel.values.sortedWith { a, b -> rankKeyForEvidence(a).compareTo(rankKeyForEvidence(b)) }
        val motionEvidences = ArrayList<GlyphstreamMotionEvidence>(faunaEvidences.size)
        val motionByEntityTag = LinkedHashMap<String, GlyphstreamMotionEvidence>(faunaEvidences.size)

        for (fe in faunaEvidences) {
            instances.add(fe.instance)
            val obs = fe.observation
            val speed = hypot(obs.vx, obs.vz)
            val isMoving = speed >= MOTION_SPEED_THRESHOLD_MPS
            val isVision = obs.domain.equals("vision_fauna", ignoreCase = true)
            val rawMotionConf = if (isVision) {
                (fe.rawConfidence * 0.94f).coerceIn(0.0f, 1.0f)
            } else {
                (fe.rawConfidence * (0.82f + 0.18f * (speed / 1.5).toFloat().coerceIn(0.0f, 1.0f))).coerceIn(0.0f, 1.0f)
            }
            val mConf = if (isMoving) rawMotionConf else 0.0f
            val mStatus = if (isMoving) {
                GlyphGroundingStatus.weakest(fe.concept.status, if (mConf >= 0.70f) GlyphGroundingStatus.GROUNDED else GlyphGroundingStatus.PROVISIONAL)
            } else {
                fe.concept.status
            }
            val cardDir = if (isMoving) cardinalFromVector(obs.vx, obs.vz) else "STATIONARY"
            val mInstId = "MOTION:${obs.entityTag.ifBlank { fe.instance.instanceId.substringAfter(':') }}"

            val mEv = GlyphstreamMotionEvidence(
                faunaInstance = fe.instance,
                faunaConcept = fe.concept,
                observationId = fe.stableObservationId,
                source = obs.source,
                entityTag = obs.entityTag,
                timestampMs = obs.timestampMs,
                posX = obs.posX,
                posZ = obs.posZ,
                vx = obs.vx,
                vz = obs.vz,
                speedMps = speed,
                isMoving = isMoving,
                cardinalDirection = cardDir,
                faunaConfidence = fe.concept.confidence,
                faunaStatus = fe.concept.status,
                motionConfidence = mConf,
                motionStatus = mStatus,
                motionInstanceId = mInstId,
            )
            motionEvidences.add(mEv)
            motionByEntityTag[obs.entityTag.trim().lowercase(Locale.US)] = mEv

            if (isMoving) {
                val mProvTag = if (isVision) "${obs.source}/OPTICAL_FLOW" else "${obs.source}/KINEMATICS"
                val mEvStr = if (isVision) String.format(Locale.US, "|v_opt|=%.2f m/s", speed) else String.format(Locale.US, "|v|=%.2f m/s", speed)
                val mConcept = GlyphstreamRegistry.buildConcept(
                    conceptId = "MOTION",
                    confidence = mConf,
                    status = mStatus,
                    provenance = mProvTag,
                    evidence = mEvStr,
                )
                val mRank = EvidenceRankKey(mConf, obs.timestampMs, fe.stableObservationId, fe.canonicalSourceId, fe.obsOrderKey)
                putRankedConcept(mConcept, mRank)
                instances.add(GlyphstreamRegistry.buildInstance(obs.entityTag.ifBlank { "entity" }, mConcept, fe.stableObservationId, obs.timestampMs))

                val cConf = (mConf * 0.96f).coerceIn(0.0f, 1.0f)
                putRankedConcept(
                    GlyphstreamRegistry.buildConcept(
                        conceptId = cardDir,
                        confidence = cConf,
                        status = mStatus,
                        provenance = mProvTag,
                        evidence = String.format(Locale.US, "%s v=(%.2f, %.2f) m/s", obs.entityTag, obs.vx, obs.vz),
                    ),
                    mRank.copy(validatedConfidence = cConf),
                )

                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = obs.timestampMs + 2L,
                        kind = TraceEventKind.OBS,
                        channel = obs.source,
                        summary = "motion_vector (${obs.entityTag})",
                        confidence = mConf,
                        provisional = mStatus == GlyphGroundingStatus.PROVISIONAL,
                    )
                )

                val bindConf = (minOf(fe.concept.confidence, mConf) * 0.985f).coerceIn(0.0f, 1.0f)
                val bindProv = (mStatus == GlyphGroundingStatus.PROVISIONAL) || bindConf < 0.70f
                val mRel = GlyphstreamRelation(
                    subjectId = "ANIMAL",
                    predicateId = "MOTION",
                    objectId = "MOTION",
                    vectorTag = cardDir,
                    confidence = bindConf,
                    provisional = bindProv,
                    provenance = mProvTag,
                    subjectInstanceId = fe.instance.instanceId,
                    objectInstanceId = mInstId,
                    evidenceState = RelationEvidenceState.OBSERVED,
                )
                relations.add(mRel)
                evidenceRecords.add(
                    GlyphstreamEvidenceRecord(
                        frameId = frameId,
                        relationshipId = "${mRel.subjectInstanceId}:MOTION:${mRel.objectInstanceId}",
                        subjectInstanceId = mRel.subjectInstanceId,
                        predicateId = mRel.predicateId,
                        objectInstanceId = mRel.objectInstanceId,
                        derivationKind = EvidenceDerivationKind.DIRECT_OBSERVATION,
                        contributingObservationIds = listOf(fe.stableObservationId),
                        observationTimestamps = listOf(obs.timestampMs),
                        sourceIdentities = listOf(fe.canonicalSourceId),
                        rawConfidences = listOf(fe.rawConfidence),
                        derivedConfidence = bindConf,
                        temporalCompatibility = 1.0f,
                        spatialCompatibility = 1.0f,
                        groundingStatus = mStatus,
                        attributionRationale = "INSTANCE_OWNED_KINEMATIC_VECTOR(|v|=${String.format(Locale.US, "%.2f", speed)}m/s, dir=$cardDir)",
                    )
                )
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = obs.timestampMs + 10L,
                        kind = TraceEventKind.REL,
                        channel = "BIND",
                        summary = "${fe.instance.instanceId} → motion",
                        confidence = bindConf,
                        provisional = bindProv,
                    )
                )
            }
        }

        for (we in waterEvidences) {
            instances.add(we.instance)
        }

        // GD2.2 Evaluate ALL moving (faunaInstance, waterRegionInstance) pairs deterministically
        data class SpatialCandidate(
            val motionEv: GlyphstreamMotionEvidence,
            val waterEv: GroundedConceptEvidence<SpatialRegionObservation>,
            val tSync: TemporalSyncResult,
            val vectorTag: String,
            val distM: Double,
            val cosAlign: Double,
            val derivedConf: Float,
            val isProvisional: Boolean,
            val status: GlyphGroundingStatus,
            val evidenceState: RelationEvidenceState,
            val rankKey: EvidenceRankKey,
        )
        val spatialCandidates = ArrayList<SpatialCandidate>()
        for (mEv in motionEvidences) {
            if (!mEv.isMoving) continue
            for (wEv in waterEvidences) {
                val tSync = evaluateTemporalSync(mEv.timestampMs, wEv.observation.timestampMs)
                if (!tSync.isSynchronized) {
                    val reason = if (tSync.status == TemporalSyncStatus.INVALID_TIMESTAMP) {
                        "INSUFFICIENT_TEMPORAL_EVIDENCE: ${mEv.observationId} vs ${wEv.stableObservationId} invalid timestamp"
                    } else {
                        "TEMPORAL_MISMATCH: ${mEv.observationId} vs ${wEv.stableObservationId} skew=${tSync.skewMs}ms"
                    }
                    conflicts.add(reason)
                    continue
                }
                val wObs = wEv.observation
                val toWaterX = wObs.centerX - mEv.posX
                val toWaterZ = wObs.centerZ - mEv.posZ
                val dist = hypot(toWaterX, toWaterZ).coerceAtLeast(1e-4)
                val cosAlign = (((toWaterX * mEv.vx) + (toWaterZ * mEv.vz)) / (dist * mEv.speedMps)).coerceIn(-1.0, 1.0)

                val (vecTag, spatialWeight, geomProv) = when {
                    cosAlign >= 0.22 -> Triple(
                        "TOWARD",
                        (0.72 + 0.26 * cosAlign).toFloat().coerceIn(0f, 1f),
                        cosAlign < 0.42,
                    )
                    cosAlign <= -0.25 -> Triple(
                        "AWAY",
                        (0.70 + 0.25 * abs(cosAlign)).toFloat().coerceIn(0f, 1f),
                        abs(cosAlign) < 0.42,
                    )
                    else -> Triple(
                        "TANGENT",
                        (0.62 + 0.16 * (1.0 - abs(cosAlign))).toFloat().coerceIn(0f, 1f),
                        true,
                    )
                }
                val floorConf = minOf(mEv.motionConfidence, wEv.concept.confidence)
                val relConf = (floorConf * spatialWeight * tSync.temporalFit).coerceIn(0.0f, 1.0f)
                val spPremise = GlyphGroundingStatus.weakest(mEv.motionStatus, wEv.concept.status)
                val isProv = geomProv || spPremise == GlyphGroundingStatus.PROVISIONAL || relConf < 0.70f
                val finalStatus = if (isProv) GlyphGroundingStatus.PROVISIONAL else spPremise
                val evState = if (vecTag == "TANGENT" || geomProv) RelationEvidenceState.AMBIGUOUS else RelationEvidenceState.INFERRED
                val rk = EvidenceRankKey(
                    validatedConfidence = relConf,
                    timestampMs = maxOf(mEv.timestampMs, wEv.observation.timestampMs),
                    stableObservationId = "${mEv.observationId}->${wEv.stableObservationId}",
                    canonicalSourceId = "${mEv.source}+${wEv.canonicalSourceId}",
                    tieBreaker = "${mEv.motionInstanceId}|${wEv.instance.instanceId}|$vecTag",
                )
                spatialCandidates.add(
                    SpatialCandidate(mEv, wEv, tSync, vecTag, dist, cosAlign, relConf, isProv, finalStatus, evState, rk)
                )
            }
        }
        spatialCandidates.sortWith { a, b -> a.rankKey.compareTo(b.rankKey) }
        val emittedSpatialPairs = HashSet<String>()
        for (sc in spatialCandidates) {
            val pairKey = "${sc.motionEv.motionInstanceId}|${sc.waterEv.instance.instanceId}"
            if (!emittedSpatialPairs.add(pairKey)) continue

            if (sc.vectorTag == "TOWARD" || sc.vectorTag == "AWAY") {
                putRankedConcept(
                    GlyphstreamRegistry.buildConcept(
                        conceptId = sc.vectorTag,
                        confidence = sc.derivedConf,
                        status = sc.status,
                        provenance = "$VERSION/SPATIAL_REL",
                        evidence = String.format(Locale.US, "%s align=%.2f dist=%.1fm", sc.motionEv.entityTag, sc.cosAlign, sc.distM),
                    ),
                    sc.rankKey,
                )
            }
            val spRel = GlyphstreamRelation(
                subjectId = "MOTION",
                predicateId = sc.vectorTag,
                objectId = "WATER",
                vectorTag = sc.vectorTag,
                confidence = sc.derivedConf,
                provisional = sc.isProvisional,
                provenance = "$VERSION/SPATIAL_REL",
                subjectInstanceId = sc.motionEv.motionInstanceId,
                objectInstanceId = sc.waterEv.instance.instanceId,
                evidenceState = sc.evidenceState,
            )
            relations.add(spRel)
            evidenceRecords.add(
                GlyphstreamEvidenceRecord(
                    frameId = frameId,
                    relationshipId = "${spRel.subjectInstanceId}:${spRel.predicateId}:${spRel.objectInstanceId}",
                    subjectInstanceId = spRel.subjectInstanceId,
                    predicateId = spRel.predicateId,
                    objectInstanceId = spRel.objectInstanceId,
                    derivationKind = EvidenceDerivationKind.DERIVED_INFERENCE,
                    contributingObservationIds = listOf(sc.motionEv.observationId, sc.waterEv.stableObservationId),
                    observationTimestamps = listOf(sc.motionEv.timestampMs, sc.waterEv.observation.timestampMs),
                    sourceIdentities = listOf(sc.motionEv.source, sc.waterEv.canonicalSourceId),
                    rawConfidences = listOf(sc.motionEv.faunaConfidence, sc.waterEv.concept.confidence),
                    derivedConfidence = sc.derivedConf,
                    temporalCompatibility = sc.tSync.temporalFit,
                    spatialCompatibility = abs(sc.cosAlign).toFloat().coerceIn(0.0f, 1.0f),
                    groundingStatus = sc.status,
                    attributionRationale = String.format(Locale.US, "KINEMATIC_SPATIAL_ALIGNMENT(cos=%.2f, dist=%.1fm, skew=%dms)", sc.cosAlign, sc.distM, sc.tSync.skewMs ?: 0L),
                )
            )
            traceEvents.add(
                GlyphstreamTraceEvent(
                    timestampMs = sc.rankKey.timestampMs + 12L,
                    kind = TraceEventKind.REL,
                    channel = "BIND",
                    summary = "${sc.motionEv.entityTag} motion → ${sc.waterEv.instance.instanceId} (${sc.vectorTag})",
                    confidence = sc.derivedConf,
                    provisional = sc.isProvisional,
                )
            )
        }

        // 2B. GD2.3 + GD2.5 Independent Branch 1: Fauna <-> Bio-Vocal / Harmonic Voice Attribution
        val noFaunaByTruth = (snapshot.calibrationTruth != null && snapshot.calibrationTruth.sceneFaunaCount <= 0)
        for (vocalEv in bioVocalEvidences) {
            val vObs = vocalEv.observation
            val vObsId = vocalEv.stableObservationId
            val sigInstId = "ACOUSTIC_SIGNAL:$vObsId"

            if (motionEvidences.isEmpty() || noFaunaByTruth) {
                if (sawGroveSource || noFaunaByTruth) {
                    val msg = "AUDIO BIO_VOCAL($vObsId) observed without matching GROVE fauna in binding window (retained without ownership)"
                    conflicts.add(msg)
                    traceEvents.add(
                        GlyphstreamTraceEvent(
                            timestampMs = ts + 13L,
                            kind = TraceEventKind.FLT,
                            channel = "CROSS",
                            summary = "CONFLICT: BIO_VOCAL without GROVE fauna ($vObsId)",
                            confidence = vocalEv.concept.confidence,
                        )
                    )
                }
                continue
            }

            if (vObsId in conflictedAudioObsIds) {
                val cRefs = acousticConflictRecords
                    .filter { it.leftObservationId == vObsId || it.rightObservationId == vObsId }
                    .map { "${it.leftObservationId}<>${it.rightObservationId}" }
                val primaryTarget = motionEvidences.first()
                val relConf = (minOf(primaryTarget.faunaConfidence, vocalEv.concept.confidence) * 0.50f).coerceIn(0f, 1f)
                val cfRel = GlyphstreamRelation(
                    subjectId = "ANIMAL",
                    predicateId = "CO_OCCURS_WITH",
                    objectId = "ACOUSTIC_SIGNAL",
                    vectorTag = "CONFLICTED_AUDIO_CLASS",
                    confidence = relConf,
                    provisional = true,
                    provenance = "$VERSION/CROSS_MODAL",
                    subjectInstanceId = primaryTarget.faunaInstance.instanceId,
                    objectInstanceId = sigInstId,
                    evidenceState = RelationEvidenceState.CONFLICTED,
                )
                relations.add(cfRel)
                evidenceRecords.add(
                    GlyphstreamEvidenceRecord(
                        frameId = frameId,
                        relationshipId = "${cfRel.subjectInstanceId}:CO_OCCURS_WITH:$sigInstId",
                        subjectInstanceId = cfRel.subjectInstanceId,
                        predicateId = cfRel.predicateId,
                        objectInstanceId = sigInstId,
                        derivationKind = EvidenceDerivationKind.DERIVED_INFERENCE,
                        contributingObservationIds = listOf(primaryTarget.observationId, vObsId),
                        observationTimestamps = listOf(primaryTarget.timestampMs, vObs.timestampMs),
                        sourceIdentities = listOf(primaryTarget.source, vocalEv.canonicalSourceId),
                        rawConfidences = listOf(primaryTarget.faunaConfidence, vocalEv.concept.confidence),
                        derivedConfidence = relConf,
                        temporalCompatibility = temporalAlignment(primaryTarget.timestampMs, vObs.timestampMs),
                        spatialCompatibility = null,
                        groundingStatus = GlyphGroundingStatus.PROVISIONAL,
                        attributionRationale = "${AcousticAttributionReason.AMBIGUOUS_EMITTER.code}:carrier_class_conflict",
                        contradictionRefs = cRefs,
                    )
                )
                continue
            }

            data class FaunaAudioScore(
                val fauna: GlyphstreamMotionEvidence,
                val tSync: TemporalSyncResult,
                val spatialFit: Float,
                val distanceM: Double?,
                val explicitTagMatch: Boolean,
                val independentVisionCorrob: Boolean,
                val score: Float,
                val rankKey: EvidenceRankKey,
            )

            val candidates = ArrayList<FaunaAudioScore>()
            var invalidTsSeen = false
            var worstSkewSeen = 0L
            for (fe in motionEvidences) {
                val sync = evaluateTemporalSync(fe.timestampMs, vObs.timestampMs)
                if (sync.status == TemporalSyncStatus.INVALID_TIMESTAMP) {
                    invalidTsSeen = true
                    continue
                }
                if (!sync.isSynchronized) {
                    val skew = sync.skewMs ?: 0L
                    if (skew > worstSkewSeen) worstSkewSeen = skew
                    continue
                }

                val explicitMatch = !vObs.emitterEntityTag.isNullOrBlank() &&
                    vObs.emitterEntityTag.equals(fe.entityTag, ignoreCase = true)
                val distM = if (vObs.sourcePosX != null && vObs.sourcePosZ != null) {
                    hypot(vObs.sourcePosX - fe.posX, vObs.sourcePosZ - fe.posZ)
                } else null

                // Check spatial contradiction if BOTH authoritative tag AND localized sourcePos are provided
                if (explicitMatch && distM != null && distM > 8.0) {
                    val contraMsg = "Contradictory emitter tag '${vObs.emitterEntityTag}' ($vObsId) vs localized distance ${String.format(Locale.US, "%.1f", distM)}m"
                    conflicts.add(contraMsg)
                    continue
                }

                val spatialFit = when {
                    explicitMatch -> 1.0f
                    distM != null -> when {
                        distM <= 2.5 -> 0.95f
                        distM <= 6.0 -> (0.90f - ((distM - 2.5) / 8.0).toFloat()).coerceIn(0.45f, 0.90f)
                        else -> 0.20f
                    }
                    else -> 0.76f
                }

                val visionCorrob = distM != null && distM <= 2.5 && visionFaunaCorroborators.any { vf ->
                    evaluateTemporalSync(vf.observation.timestampMs, vObs.timestampMs).isSynchronized &&
                        hypot(vf.observation.posX - fe.posX, vf.observation.posZ - fe.posZ) <= 2.5
                }

                val classFit = if (vocalEv.concept.conceptId == "HARMONIC_VOICE") 1.0f else 0.78f
                val floorC = minOf(fe.faunaConfidence, vocalEv.concept.confidence)
                val sc = (floorC * sync.temporalFit * spatialFit * classFit * 0.96f).coerceIn(0.0f, 1.0f)
                val rk = EvidenceRankKey(
                    validatedConfidence = sc,
                    timestampMs = maxOf(fe.timestampMs, vObs.timestampMs),
                    stableObservationId = "${fe.observationId}<>$vObsId",
                    canonicalSourceId = "${fe.source}+${vocalEv.canonicalSourceId}",
                    tieBreaker = "${fe.faunaInstance.instanceId}|$vObsId",
                )
                candidates.add(FaunaAudioScore(fe, sync, spatialFit, distM, explicitMatch, visionCorrob, sc, rk))
            }

            if (candidates.isEmpty()) {
                val msg = if (invalidTsSeen) {
                    "INSUFFICIENT_TEMPORAL_EVIDENCE: AUDIO BIO_VOCAL($vObsId) has invalid timestamp in cross-modal binding"
                } else {
                    "AUDIO BIO_VOCAL($vObsId) skew (${worstSkewSeen}ms) exceeds ${CROSS_MODAL_MAX_SKEW_MS}ms sync window"
                }
                conflicts.add(msg)
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = ts + 13L,
                        kind = TraceEventKind.FLT,
                        channel = "CROSS",
                        summary = if (invalidTsSeen) "INVALID_TIMESTAMP: BIO_VOCAL ($vObsId)" else "TEMPORAL_MISMATCH: BIO_VOCAL (${worstSkewSeen}ms)",
                        confidence = vocalEv.concept.confidence,
                    )
                )
                continue
            }

            candidates.sortWith { a, b -> a.rankKey.compareTo(b.rankKey) }
            val top = candidates[0]
            val second = candidates.getOrNull(1)
            val plausibleMulti = second != null && !top.explicitTagMatch &&
                (abs(top.score - second.score) < 0.10f || (top.distanceM == null && motionEvidences.size >= 2))

            if (top.score >= CROSS_MODAL_EMIT_THRESHOLD) {
                val isHarmonicVoice = (vocalEv.concept.conceptId == "HARMONIC_VOICE")
                val hasAuthoritativeIdentity = top.explicitTagMatch && isHarmonicVoice
                val hasIndependentCorrob = top.independentVisionCorrob && isHarmonicVoice && !plausibleMulti &&
                    (second == null || (second.distanceM ?: 999.0) > 8.0)

                val contribObs = ArrayList<String>(listOf(top.fauna.observationId, vObsId))
                val contribTs = ArrayList<Long>(listOf(top.fauna.timestampMs, vObs.timestampMs))
                val contribSrc = ArrayList<String>(listOf(top.fauna.source, vocalEv.canonicalSourceId))
                val contribConfs = ArrayList<Float>(listOf(top.fauna.faunaConfidence, vocalEv.concept.confidence))
                val relContra = ArrayList<String>()

                val (reason, predicate, vecTag) = when {
                    plausibleMulti -> {
                        val ambMsg = "Multiple plausible fauna emitters (${top.fauna.faunaInstance.instanceId} vs ${second?.fauna?.faunaInstance?.instanceId}) for $vObsId — retained without ownership"
                        conflicts.add(ambMsg)
                        relContra.add(ambMsg)
                        Triple(AcousticAttributionReason.AMBIGUOUS_EMITTER, "CO_OCCURS_WITH", "AMBIGUOUS_MULTI_FAUNA")
                    }
                    hasAuthoritativeIdentity -> Triple(
                        AcousticAttributionReason.AUTHORITATIVE_SOURCE_IDENTITY,
                        "EMITS",
                        "ATTRIBUTED_SOURCE",
                    )
                    hasIndependentCorrob -> {
                        val vCorrob = visionFaunaCorroborators.firstOrNull { vf ->
                            hypot(vf.observation.posX - top.fauna.posX, vf.observation.posZ - top.fauna.posZ) <= 2.5
                        }
                        if (vCorrob != null) {
                            contribObs.add(vCorrob.stableObservationId)
                            contribTs.add(vCorrob.observation.timestampMs)
                            contribSrc.add(vCorrob.canonicalSourceId)
                            contribConfs.add(vCorrob.concept.confidence)
                        }
                        Triple(AcousticAttributionReason.INDEPENDENT_CORROBORATION, "EMITS", "CORROBORATED_SOURCE")
                    }
                    vObs.sourcePosX != null && top.spatialFit >= 0.82f -> Triple(
                        AcousticAttributionReason.SPATIAL_ASSOCIATION,
                        "POSSIBLE_EMITTER",
                        "SPATIAL_PROXIMITY",
                    )
                    else -> Triple(
                        AcousticAttributionReason.TEMPORAL_COOCCURRENCE,
                        "CO_OCCURS_WITH",
                        "CROSS_MODAL_TEMPORAL",
                    )
                }
                val evState = when (reason) {
                    AcousticAttributionReason.AMBIGUOUS_EMITTER -> RelationEvidenceState.AMBIGUOUS
                    AcousticAttributionReason.AUTHORITATIVE_SOURCE_IDENTITY,
                    AcousticAttributionReason.INDEPENDENT_CORROBORATION -> RelationEvidenceState.CORROBORATED
                    AcousticAttributionReason.SPATIAL_ASSOCIATION -> RelationEvidenceState.ASSOCIATED
                    AcousticAttributionReason.TEMPORAL_COOCCURRENCE -> RelationEvidenceState.CO_OCCURRENT
                }

                val weakestPremise = GlyphGroundingStatus.weakest(
                    top.fauna.faunaStatus,
                    vocalEv.concept.status,
                    capAtGrounded = !(hasAuthoritativeIdentity || hasIndependentCorrob),
                )
                val isProv = plausibleMulti ||
                    weakestPremise == GlyphGroundingStatus.PROVISIONAL ||
                    evState != RelationEvidenceState.CORROBORATED ||
                    top.score < 0.72f
                val finalRelStatus = if (isProv) GlyphGroundingStatus.PROVISIONAL else weakestPremise

                val faunaAudioRel = GlyphstreamRelation(
                    subjectId = "ANIMAL",
                    predicateId = predicate,
                    objectId = "ACOUSTIC_SIGNAL",
                    vectorTag = vecTag,
                    confidence = top.score,
                    provisional = isProv,
                    provenance = "$VERSION/CROSS_MODAL",
                    subjectInstanceId = top.fauna.faunaInstance.instanceId,
                    objectInstanceId = sigInstId,
                    evidenceState = evState,
                )
                relations.add(faunaAudioRel)
                evidenceRecords.add(
                    GlyphstreamEvidenceRecord(
                        frameId = frameId,
                        relationshipId = "${faunaAudioRel.subjectInstanceId}:$predicate:$sigInstId",
                        subjectInstanceId = faunaAudioRel.subjectInstanceId,
                        predicateId = predicate,
                        objectInstanceId = sigInstId,
                        derivationKind = EvidenceDerivationKind.DERIVED_INFERENCE,
                        contributingObservationIds = contribObs,
                        observationTimestamps = contribTs,
                        sourceIdentities = contribSrc,
                        rawConfidences = contribConfs,
                        derivedConfidence = top.score,
                        temporalCompatibility = top.tSync.temporalFit,
                        spatialCompatibility = if (vObs.sourcePosX != null || hasAuthoritativeIdentity) top.spatialFit else null,
                        groundingStatus = finalRelStatus,
                        attributionRationale = "${reason.code}(tFit=${String.format(Locale.US, "%.2f", top.tSync.temporalFit)}, sFit=${String.format(Locale.US, "%.2f", top.spatialFit)})",
                        contradictionRefs = relContra,
                    )
                )
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = ts + 13L,
                        kind = TraceEventKind.REL,
                        channel = "CROSS",
                        summary = "${top.fauna.faunaInstance.instanceId} $predicate $sigInstId",
                        confidence = top.score,
                        provisional = isProv,
                    )
                )
            }
        }

        // 2C. GD2.5 Independent Branch 2: Water-Flow Audio <-> Water Region (ZERO kinematic leakage!)
        for (wfAudioEv in waterFlowAudioEvidences) {
            val wfObs = wfAudioEv.observation
            val wfObsId = wfAudioEv.stableObservationId
            val sigInstId = "ACOUSTIC_SIGNAL:$wfObsId"

            if (waterEvidences.isEmpty()) {
                if (sawGroveSource) {
                    val msg = "AUDIO WATER_FLOW($wfObsId) reported while GROVE contains no water region in scene"
                    conflicts.add(msg)
                    traceEvents.add(
                        GlyphstreamTraceEvent(
                            timestampMs = ts + 14L,
                            kind = TraceEventKind.FLT,
                            channel = "CROSS",
                            summary = "CONFLICT: WATER_FLOW without WATER region ($wfObsId)",
                            confidence = wfAudioEv.concept.confidence,
                        )
                    )
                }
                continue
            }

            if (wfObsId in conflictedAudioObsIds) {
                conflicts.add("AUDIO WATER_FLOW($wfObsId) flagged conflicted by carrier compatibility audit")
                continue
            }

            data class WaterAudioScore(
                val water: GroundedConceptEvidence<SpatialRegionObservation>,
                val tSync: TemporalSyncResult,
                val spatialFit: Float,
                val score: Float,
                val rankKey: EvidenceRankKey,
            )
            val wCandidates = ArrayList<WaterAudioScore>()
            var invalidWTs = false
            var worstWSkew = 0L

            for (we in waterEvidences) {
                val sync = evaluateTemporalSync(we.observation.timestampMs, wfObs.timestampMs)
                if (sync.status == TemporalSyncStatus.INVALID_TIMESTAMP) {
                    invalidWTs = true
                    continue
                }
                if (!sync.isSynchronized) {
                    val skew = sync.skewMs ?: 0L
                    if (skew > worstWSkew) worstWSkew = skew
                    continue
                }
                val sFit = if (wfObs.sourcePosX != null && wfObs.sourcePosZ != null) {
                    val dW = hypot(wfObs.sourcePosX - we.observation.centerX, wfObs.sourcePosZ - we.observation.centerZ)
                    if (dW <= we.observation.radiusM + 3.0) 0.96f else 0.35f
                } else {
                    0.84f
                }
                val floorC = minOf(we.concept.confidence, wfAudioEv.concept.confidence)
                val sc = (floorC * sync.temporalFit * sFit * 0.94f).coerceIn(0.0f, 1.0f)
                val rk = EvidenceRankKey(
                    validatedConfidence = sc,
                    timestampMs = maxOf(we.observation.timestampMs, wfObs.timestampMs),
                    stableObservationId = "$wfObsId->${we.stableObservationId}",
                    canonicalSourceId = "${wfAudioEv.canonicalSourceId}+${we.canonicalSourceId}",
                    tieBreaker = "$sigInstId|${we.instance.instanceId}",
                )
                wCandidates.add(WaterAudioScore(we, sync, sFit, sc, rk))
            }

            if (wCandidates.isEmpty()) {
                val msg = if (invalidWTs) {
                    "INSUFFICIENT_TEMPORAL_EVIDENCE: AUDIO WATER_FLOW($wfObsId) has invalid timestamp"
                } else {
                    "AUDIO WATER_FLOW($wfObsId) skew (${worstWSkew}ms) exceeds ${CROSS_MODAL_MAX_SKEW_MS}ms sync window"
                }
                conflicts.add(msg)
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = ts + 14L,
                        kind = TraceEventKind.FLT,
                        channel = "CROSS",
                        summary = if (invalidWTs) "INVALID_TIMESTAMP: WATER_FLOW ($wfObsId)" else "TEMPORAL_MISMATCH: WATER_FLOW (${worstWSkew}ms)",
                        confidence = wfAudioEv.concept.confidence,
                    )
                )
                continue
            }

            wCandidates.sortWith { a, b -> a.rankKey.compareTo(b.rankKey) }
            val topW = wCandidates[0]
            if (topW.score >= CROSS_MODAL_EMIT_THRESHOLD) {
                val weakestPremise = GlyphGroundingStatus.weakest(topW.water.concept.status, wfAudioEv.concept.status)
                val localized = (wfObs.sourcePosX != null && wfObs.sourcePosZ != null)
                val evState = if (localized && topW.score >= 0.72f && weakestPremise != GlyphGroundingStatus.PROVISIONAL) {
                    RelationEvidenceState.CORROBORATED
                } else {
                    RelationEvidenceState.ASSOCIATED
                }
                val isProv = (weakestPremise == GlyphGroundingStatus.PROVISIONAL) || topW.score < 0.72f
                val wfRel = GlyphstreamRelation(
                    subjectId = "ACOUSTIC_SIGNAL",
                    predicateId = "ASSOCIATED_WITH",
                    objectId = "WATER",
                    vectorTag = "WATER_FLOW_SPECTRUM",
                    confidence = topW.score,
                    provisional = isProv,
                    provenance = "$VERSION/CROSS_MODAL",
                    subjectInstanceId = sigInstId,
                    objectInstanceId = topW.water.instance.instanceId,
                    evidenceState = evState,
                )
                relations.add(wfRel)
                evidenceRecords.add(
                    GlyphstreamEvidenceRecord(
                        frameId = frameId,
                        relationshipId = "$sigInstId:ASSOCIATED_WITH:${topW.water.instance.instanceId}",
                        subjectInstanceId = sigInstId,
                        predicateId = wfRel.predicateId,
                        objectInstanceId = topW.water.instance.instanceId,
                        derivationKind = EvidenceDerivationKind.DERIVED_INFERENCE,
                        contributingObservationIds = listOf(wfObsId, topW.water.stableObservationId),
                        observationTimestamps = listOf(wfObs.timestampMs, topW.water.observation.timestampMs),
                        sourceIdentities = listOf(wfAudioEv.canonicalSourceId, topW.water.canonicalSourceId),
                        rawConfidences = listOf(wfAudioEv.concept.confidence, topW.water.concept.confidence),
                        derivedConfidence = topW.score,
                        temporalCompatibility = topW.tSync.temporalFit,
                        spatialCompatibility = if (localized) topW.spatialFit else null,
                        groundingStatus = if (isProv) GlyphGroundingStatus.PROVISIONAL else weakestPremise,
                        attributionRationale = if (localized) "LOCALIZED_WATER_FLOW_ASSOCIATION" else "TEMPORAL_WATER_FLOW_ASSOCIATION",
                    )
                )
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = ts + 14L,
                        kind = TraceEventKind.REL,
                        channel = "CROSS",
                        summary = "$sigInstId ASSOCIATED_WITH ${topW.water.instance.instanceId}",
                        confidence = topW.score,
                        provisional = isProv,
                    )
                )
            }
        }

        // 2b. Instance-Scoped Self-Observation Invariant Grounding (`EnvironmentalEnergyLedger`, `clock_sync`, `soundscape_gate`)
        fun emitScopedInvariantDomain(
            domainKey: String,
            sourceChannel: String,
            obsTsMs: Long,
            conf: Float,
            withinTolerance: Boolean,
            provisionalEarlyWarning: Boolean,
            evidenceText: String,
            conflictText: String,
            rankKey: EvidenceRankKey,
        ) {
            val iStatus = if (withinTolerance && !provisionalEarlyWarning) {
                GlyphGroundingStatus.VERIFIED
            } else {
                GlyphGroundingStatus.PROVISIONAL
            }
            val iConcept = GlyphstreamRegistry.buildConcept(
                conceptId = "INTEGRITY",
                confidence = conf,
                status = iStatus,
                provenance = "$sourceChannel/$domainKey",
                evidence = evidenceText,
            )
            putRankedConcept(iConcept, rankKey)
            instances.add(GlyphstreamRegistry.buildInstance(domainKey, iConcept, "int_$domainKey", obsTsMs))

            if (!withinTolerance) {
                conflicts.add(conflictText)
                val dConcept = GlyphstreamRegistry.buildConcept(
                    conceptId = "DEVIATION",
                    confidence = conf.coerceIn(0f, 1f),
                    status = GlyphGroundingStatus.VERIFIED,
                    provenance = "$sourceChannel/$domainKey",
                    evidence = conflictText,
                )
                putRankedConcept(dConcept, rankKey)
                instances.add(GlyphstreamRegistry.buildInstance(domainKey, dConcept, "dev_$domainKey", obsTsMs))
                traceEvents.add(
                    GlyphstreamTraceEvent(
                        timestampMs = obsTsMs + 6L,
                        kind = TraceEventKind.FLT,
                        channel = sourceChannel,
                        summary = "DEVIATION:$domainKey",
                        confidence = conf,
                    )
                )
            }
        }

        val sortedIntegrityEntries = pendingIntegrityByLedger.values.sortedWith { a, b -> a.first.compareTo(b.first) }
        for ((rankK, iObs) in sortedIntegrityEntries) {
            val slopeW = if (iObs.ledgerName == "EnvironmentalEnergyLedger") obsEnergyDriftSlopeWatts else null
            val earlySlopeWarn = slopeW != null && abs(slopeW) > 1.5
            val evTxt = if (slopeW != null) {
                String.format(Locale.US, "err=%.3f J (rel=%.5f, slope=%+.2f W)", iObs.errorJoules, iObs.relativeDriftRatio, slopeW)
            } else {
                String.format(Locale.US, "err=%.3f J (rel=%.5f)", iObs.errorJoules, iObs.relativeDriftRatio)
            }
            val fltTxt = String.format(
                Locale.US,
                "%s outside tolerance (drift=%.3f J, ratio=%.5f)",
                iObs.ledgerName,
                iObs.errorJoules,
                iObs.relativeDriftRatio,
            )
            emitScopedInvariantDomain(
                domainKey = iObs.ledgerName,
                sourceChannel = iObs.source,
                obsTsMs = iObs.timestampMs,
                conf = normalizeConfidence(iObs.confidence) ?: 0f,
                withinTolerance = iObs.withinTolerance,
                provisionalEarlyWarning = earlySlopeWarn,
                evidenceText = evTxt,
                conflictText = fltTxt,
                rankKey = rankK,
            )
        }

        if (obsClockSkewRatio != null || obsCflDtSec != null) {
            val skew = obsClockSkewRatio ?: 0.0
            val cflDt = obsCflDtSec ?: 0.020
            val clockOk = abs(skew) <= 0.25 && cflDt > 0.0051
            val clockWarn = abs(skew) > 0.12
            val evTxt = String.format(Locale.US, "skew=%+.1f%% dt=%.4fs", skew * 100.0, cflDt)
            val fltTxt = String.format(Locale.US, "clock_sync drift outside tolerance (%s)", evTxt)
            val clkRank = obsClockRank ?: obsCflRank ?: EvidenceRankKey(obsClockConf, obsClockTsMs, "clock_sync", obsClockSource, "clock_sync")
            emitScopedInvariantDomain(
                domainKey = "clock_sync",
                sourceChannel = obsClockSource,
                obsTsMs = obsClockTsMs,
                conf = obsClockConf,
                withinTolerance = clockOk,
                provisionalEarlyWarning = clockWarn,
                evidenceText = evTxt,
                conflictText = fltTxt,
                rankKey = clkRank,
            )
        }

        if (obsSuppressionRatio != null || obsTailClipRatio != null) {
            val sup = obsSuppressionRatio ?: 0.0
            val clip = obsTailClipRatio ?: 0.0
            val audioGateOk = sup <= 0.35 && clip <= 0.20
            val audioWarn = sup > 0.20 || clip > 0.10
            val evTxt = String.format(Locale.US, "sup=%.1f%% tail_clip=%.1f%%", sup * 100.0, clip * 100.0)
            val fltTxt = String.format(Locale.US, "soundscape_gate bottleneck (%s)", evTxt)
            val audRank = obsAudioSupRank ?: obsAudioClipRank ?: EvidenceRankKey(obsAudioGateConf, obsAudioGateTsMs, "soundscape_gate", obsAudioGateSource, "soundscape_gate")
            emitScopedInvariantDomain(
                domainKey = "soundscape_gate",
                sourceChannel = obsAudioGateSource,
                obsTsMs = obsAudioGateTsMs,
                conf = obsAudioGateConf,
                withinTolerance = audioGateOk,
                provisionalEarlyWarning = audioWarn,
                evidenceText = evTxt,
                conflictText = fltTxt,
                rankKey = audRank,
            )
        }

        val orderedConcepts = conceptsById.values.sortedWith(
            compareByDescending<GlyphstreamConcept> { it.confidence }.thenBy { it.conceptId }
        )

        // 3. GD1.1 Separate Instance-Scoped Kinematic, Energy, Clock, Audio & Cross-Modal Calibration Evaluation
        val truth = snapshot.calibrationTruth
        val calibration = if (truth != null) {
            val targetFaunaEv = motionByEntityTag[truth.entityId.trim().lowercase(Locale.US)]
                ?: motionEvidences.firstOrNull()
            val targetApproachWater = if (targetFaunaEv != null) {
                relations.any {
                    it.subjectInstanceId == targetFaunaEv.motionInstanceId &&
                        it.predicateId == "TOWARD" &&
                        it.objectId == "WATER"
                }
            } else {
                false
            }
            val decodedCard = targetFaunaEv?.cardinalDirection ?: "NONE"

            val hasKinematicEvidence = if (truth.sceneFaunaCount <= 0) {
                motionEvidences.isEmpty() || rejectedObservations.none { it.contains("Vector2D") }
            } else {
                targetFaunaEv != null && (!targetFaunaEv.isMoving || waterEvidences.isNotEmpty())
            }
            val kinematicMatch = hasKinematicEvidence &&
                (truth.trueMovingTowardWater == targetApproachWater) &&
                (truth.trueCardinalDirection == decodedCard)
            val kinematicState = when {
                !hasKinematicEvidence -> CalibrationCheckState.UNTESTED
                kinematicMatch -> CalibrationCheckState.PASS
                else -> CalibrationCheckState.FAIL
            }

            val hasEnergyEvidence = pendingIntegrityByLedger.containsKey("EnvironmentalEnergyLedger")
            val decodedEnergyOk = hasEnergyEvidence && instances.none { it.instanceId == "DEVIATION:EnvironmentalEnergyLedger" }
            val energyState = when {
                !hasEnergyEvidence -> CalibrationCheckState.UNTESTED
                decodedEnergyOk && truth.trueEnergyWithinTolerance -> CalibrationCheckState.PASS
                else -> CalibrationCheckState.FAIL
            }

            val hasClockEvidence = (obsClockSkewRatio != null && obsCflDtSec != null)
            val decodedClockOk = hasClockEvidence && instances.none { it.instanceId == "DEVIATION:clock_sync" }
            val clockState = when {
                !hasClockEvidence -> CalibrationCheckState.UNTESTED
                decodedClockOk && truth.trueClockSyncWithinTolerance -> CalibrationCheckState.PASS
                else -> CalibrationCheckState.FAIL
            }

            val hasAudioGateEvidence = (obsSuppressionRatio != null && obsTailClipRatio != null)
            val decodedAudioOk = hasAudioGateEvidence && instances.none { it.instanceId == "DEVIATION:soundscape_gate" }
            val audioGateState = when {
                !hasAudioGateEvidence -> CalibrationCheckState.UNTESTED
                decodedAudioOk && truth.trueAudioGateWithinTolerance -> CalibrationCheckState.PASS
                else -> CalibrationCheckState.FAIL
            }

            val cmExpected = truth.expectedCrossModalBindings
            val cmTested = cmExpected.isNotEmpty()
            val cmPass = if (!cmTested) {
                true
            } else {
                cmExpected.all { exp ->
                    relations.any { r ->
                        (r.subjectInstanceId == exp.subjectInstanceId || r.subjectId == exp.subjectInstanceId) &&
                            r.predicateId == exp.predicateId &&
                            (r.objectInstanceId == exp.objectInstanceId || r.objectId == exp.objectInstanceId)
                    }
                }
            }
            val crossModalState = when {
                !cmTested -> CalibrationCheckState.UNTESTED
                cmPass -> CalibrationCheckState.PASS
                else -> CalibrationCheckState.FAIL
            }

            val mandatoryChecks = listOf(kinematicState, energyState, clockState, audioGateState)
            val overallMatch = mandatoryChecks.all { it == CalibrationCheckState.PASS } &&
                crossModalState != CalibrationCheckState.FAIL
            val ovWord = when {
                overallMatch -> "CALIBRATED"
                mandatoryChecks.any { it == CalibrationCheckState.FAIL } || crossModalState == CalibrationCheckState.FAIL -> "DRIFT"
                mandatoryChecks.any { it == CalibrationCheckState.PASS } -> "PARTIAL"
                else -> "UNTESTED"
            }
            GroveCalibrationVerdict(
                entityId = truth.entityId,
                simTruthApproachWater = truth.trueMovingTowardWater,
                decodedApproachWater = targetApproachWater,
                simTruthCardinal = truth.trueCardinalDirection,
                decodedCardinal = decodedCard,
                simTruthEnergyOk = truth.trueEnergyWithinTolerance,
                decodedEnergyOk = decodedEnergyOk,
                crossModalTested = cmTested,
                crossModalPass = cmPass,
                calibratedMatch = overallMatch,
                summary = String.format(
                    Locale.US,
                    "KINEMATIC:%s | ENERGY:%s | CLOCK:%s | AUDIO:%s | CROSS_MODAL:%s | OVERALL:%s (%s dWater=%.1fm)",
                    kinematicState.token,
                    energyState.token,
                    clockState.token,
                    audioGateState.token,
                    crossModalState.token,
                    ovWord,
                    truth.entityId,
                    truth.trueDistanceToWaterM,
                ),
                simTruthClockOk = truth.trueClockSyncWithinTolerance,
                decodedClockOk = decodedClockOk,
                simTruthAudioOk = truth.trueAudioGateWithinTolerance,
                decodedAudioOk = decodedAudioOk,
                kinematicState = kinematicState,
                energyState = energyState,
                clockState = clockState,
                audioGateState = audioGateState,
                crossModalState = crossModalState,
            )
        } else {
            null
        }

        // Canonical deterministic ordering of evidence ledger records, unknowns, instances, and conflicts
        val sortedLedgerRecords = evidenceRecords.sortedWith(
            compareBy<GlyphstreamEvidenceRecord> { it.relationshipId }.thenByDescending { it.derivedConfidence }
        )
        val ledger = GlyphstreamEvidenceLedger(
            frameId = frameId,
            decoderVersion = VERSION,
            records = sortedLedgerRecords,
            acousticConflicts = acousticConflictRecords,
            rejectedObservations = rejectedObservations,
        )

        val initialIntegrity = GlyphstreamIntegrityEvaluator.evaluate(
            decoderVersion = VERSION,
            observations = obsList,
            concepts = orderedConcepts,
            relations = relations,
            unknowns = unknowns,
            explicitConflicts = conflicts,
            roundTripVerdict = IntegrityGateVerdict.NOT_TESTED,
        )

        val provisionalFrame = GlyphstreamFrame(
            frameId = frameId,
            sessionHex = sessionHex,
            timestampMs = ts,
            sources = sources.toList(),
            decoderVersion = VERSION,
            observations = obsList,
            traceEvents = traceEvents,
            concepts = orderedConcepts,
            relations = relations,
            unknowns = unknowns,
            integrity = initialIntegrity,
            calibration = calibration,
            instances = instances,
            motionEvidences = motionEvidences,
            evidenceLedger = ledger,
        )

        if (!verifyRoundTrip) {
            return provisionalFrame
        }

        val rtOk = GlyphstreamFrame.verifyGs1RoundTrip(provisionalFrame)
        val finalIntegrity = GlyphstreamIntegrityEvaluator.evaluate(
            decoderVersion = VERSION,
            observations = obsList,
            concepts = orderedConcepts,
            relations = relations,
            unknowns = unknowns,
            explicitConflicts = conflicts,
            roundTripVerdict = if (rtOk) IntegrityGateVerdict.PASS else IntegrityGateVerdict.FAIL,
        )
        return provisionalFrame.copy(integrity = finalIntegrity)
    }

    fun cardinalFromVector(vx: Double, vz: Double): String {
        return if (abs(vx) >= abs(vz)) {
            if (vx >= 0.0) "EAST" else "WEST"
        } else {
            if (vz >= 0.0) "SOUTH" else "NORTH"
        }
    }
}
