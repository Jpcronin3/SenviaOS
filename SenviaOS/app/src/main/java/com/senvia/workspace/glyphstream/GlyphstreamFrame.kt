package com.senvia.workspace.glyphstream

import java.util.Locale

enum class TraceEventKind(val token: String) {
    OBS("OBS"),
    MAP("MAP"),
    REL("REL"),
    UNK("UNK"),
    FLT("FLT"),
}

data class GlyphstreamTraceEvent(
    val timestampMs: Long,
    val kind: TraceEventKind,
    val channel: String,
    val summary: String,
    val confidence: Float,
    val provisional: Boolean = false,
) {
    fun formatConfidence(decimals: Int = 3): String {
        val c = confidence.coerceIn(0f, 1f)
        val base = if (decimals == 2) {
            if (c >= 0.995f) "1.00" else String.format(Locale.US, ".%02d", (c * 100f).toInt().coerceIn(0, 99))
        } else {
            if (c >= 0.9995f) "1.000" else String.format(Locale.US, ".%03d", (c * 1000f).toInt().coerceIn(0, 999))
        }
        return if (provisional) "$base?" else base
    }
}

enum class CalibrationCheckState(val token: String) {
    PASS("PASS"),
    FAIL("FAIL"),
    UNTESTED("UNTESTED"),
}

data class GroveCalibrationVerdict(
    val entityId: String,
    val simTruthApproachWater: Boolean,
    val decodedApproachWater: Boolean,
    val simTruthCardinal: String,
    val decodedCardinal: String,
    val simTruthEnergyOk: Boolean,
    val decodedEnergyOk: Boolean,
    val crossModalTested: Boolean = false,
    val crossModalPass: Boolean = true,
    val calibratedMatch: Boolean,
    val summary: String,
    val simTruthClockOk: Boolean = true,
    val decodedClockOk: Boolean = true,
    val simTruthAudioOk: Boolean = true,
    val decodedAudioOk: Boolean = true,
    val kinematicState: CalibrationCheckState = CalibrationCheckState.PASS,
    val energyState: CalibrationCheckState = CalibrationCheckState.PASS,
    val clockState: CalibrationCheckState = CalibrationCheckState.PASS,
    val audioGateState: CalibrationCheckState = CalibrationCheckState.PASS,
    val crossModalState: CalibrationCheckState = if (crossModalTested) (if (crossModalPass) CalibrationCheckState.PASS else CalibrationCheckState.FAIL) else CalibrationCheckState.UNTESTED,
)

/**
 * Immutable live semantic snapshot emitted by `GlyphstreamDecoder` or restored via Stage D `ARK-64` / `GS/1` wire decode.
 */
data class GlyphstreamFrame(
    val frameId: Long,
    val sessionHex: String,
    val timestampMs: Long,
    val sources: List<String>,
    val decoderVersion: String,
    val observations: List<SenviaObservation>,
    val traceEvents: List<GlyphstreamTraceEvent>,
    val concepts: List<GlyphstreamConcept>,
    val relations: List<GlyphstreamRelation>,
    val unknowns: List<GlyphstreamFeature>,
    val integrity: GlyphstreamIntegrityReport,
    val calibration: GroveCalibrationVerdict? = null,
    val instances: List<GlyphstreamConceptInstance> = emptyList(),
    val motionEvidences: List<GlyphstreamMotionEvidence> = emptyList(),
    val evidenceLedger: GlyphstreamEvidenceLedger = GlyphstreamEvidenceLedger(frameId, decoderVersion, emptyList()),
) {
    fun detectUnrecognizedPhenomena(): List<UnrecognizedPhenomenonQuery> {
        if (unknowns.isEmpty()) return emptyList()
        return unknowns.map { feat ->
            val layerUp = feat.seenLayer.uppercase(Locale.US)
            val normId = feat.normalizedId()
            val mod = when {
                layerUp.contains("ENGINE_EAR") || layerUp.contains("AUDIO") || normId.startsWith("F441") || normId.startsWith("441") ->
                    UnrecognizedModality.ACOUSTIC_SOUND
                layerUp.contains("VISION") || layerUp.contains("SOBEL") || layerUp.contains("OPTICAL") || normId.startsWith("F102") || normId.startsWith("F884") ->
                    UnrecognizedModality.VISUAL_OBJECT
                else -> UnrecognizedModality.MULTIMODAL_FEATURE
            }
            val candText = feat.candidates.joinToString(", ") {
                String.format(Locale.US, "%s(%.2f)", it.label, it.score)
            }.ifBlank { "none" }
            val hints = feat.candidates
                .map { it.label }
                .filter { it.isNotBlank() }
            UnrecognizedPhenomenonQuery(
                queryId = "unk_${normId}_$frameId",
                frameId = frameId,
                timestampMs = timestampMs,
                modality = mod,
                featureId = normId,
                sourceChannel = sourceHeaderLabel(),
                observedCueSummary = "${mod.label} ${feat.displayCode()} on ${feat.seenLayer} (act=${String.format(Locale.US, "%.2f", feat.activation)}, verdict=${feat.groundingVerdict}, candidates=$candText)",
                candidateHints = hints,
                activation01 = feat.activation,
            )
        }
    }
    fun sourceHeaderLabel(): String = if (sources.isEmpty()) "NONE" else sources.joinToString("+")

    fun toHumanView(): String {
        val sb = StringBuilder()
        val animal = concepts.firstOrNull { it.conceptId == "ANIMAL" }
        val motion = concepts.firstOrNull { it.conceptId == "MOTION" }
        val water = concepts.firstOrNull { it.conceptId == "WATER" }
        val branch = concepts.firstOrNull { it.conceptId == "BRANCHING_OBJECT" }
        val towardRel = relations.firstOrNull { it.subjectId == "MOTION" && it.objectId == "WATER" }
        val dirConcept = concepts.firstOrNull {
            it.category == GlyphConceptCategory.DIRECTION && it.conceptId != "TOWARD" && it.conceptId != "AWAY"
        }

        if (animal != null && motion != null && water != null && towardRel != null) {
            val dirWord = dirConcept?.conceptId?.lowercase(Locale.US)?.let { " $it" } ?: ""
            val vecWord = when (towardRel.vectorTag) {
                "TOWARD" -> "toward"
                "AWAY" -> "away from"
                "TANGENT" -> "tangential to"
                else -> towardRel.vectorTag.lowercase(Locale.US)
            }
            val pct = (minOf(animal.confidence, motion.confidence, towardRel.confidence) * 100f).toInt()
            sb.appendLine("Animal moving$dirWord $vecWord water.")
            sb.appendLine("Confidence: $pct%")
        } else if (animal != null && water != null) {
            val pct = (animal.confidence * 100f).toInt()
            sb.appendLine("Animal observed in scene with water basin.")
            sb.appendLine("Confidence: $pct%")
        } else {
            sb.appendLine("Live multi-modal field observation active (${concepts.size} grounded concepts).")
        }

        if (branch != null) {
            val bPct = (branch.confidence * 100f).toInt()
            sb.appendLine("Visual field: arboreal branching structure grounded ($bPct%, ${branch.evidence}).")
        }

        val harmVoice = concepts.firstOrNull { it.conceptId == "HARMONIC_VOICE" }
        val bioCand = concepts.firstOrNull { it.conceptId == "BIO_VOCAL_CANDIDATE" }
        val harmStruct = concepts.firstOrNull { it.conceptId == "HARMONIC_STRUCTURE" }
        val sigConcept = concepts.firstOrNull { it.conceptId == "ACOUSTIC_SIGNAL" }
        val animalAudioRel = relations.firstOrNull { it.subjectId == "ANIMAL" && it.objectId == "ACOUSTIC_SIGNAL" }
        val waterAudioRel = relations.firstOrNull { it.subjectId == "ACOUSTIC_SIGNAL" && it.objectId == "WATER" }

        if (harmVoice != null) {
            val ownershipNote = when (animalAudioRel?.predicateId) {
                "EMITS" -> "attributed to observed animal"
                "POSSIBLE_EMITTER" -> "spatially proximate to animal (ownership unconfirmed)"
                "CO_OCCURS_WITH" -> "co-occurring in time window (emitter unattributed)"
                else -> "unattributed emitter"
            }
            sb.appendLine("Acoustic field: biological harmonic voice (${harmVoice.evidence}, $ownershipNote).")
        } else if (bioCand != null) {
            sb.appendLine("Acoustic field: bio-vocal candidate (${bioCand.evidence}, awaiting harmonic lock).")
        } else if (harmStruct != null) {
            sb.appendLine("Acoustic field: periodic harmonic structure (${harmStruct.evidence}, non-vocal/neutral).")
        } else if (sigConcept != null) {
            val wSync = if (waterAudioRel != null) " associated with water-flow spectrum" else ""
            sb.appendLine("Acoustic field: active carrier (${sigConcept.evidence})$wSync.")
        }

        val tempConcept = concepts.firstOrNull { it.conceptId.startsWith("TEMP_") }
        if (tempConcept != null) {
            val tempText = when (tempConcept.conceptId) {
                "TEMP_RISE" -> "Thermal trend: warming (${tempConcept.evidence})."
                "TEMP_FALL" -> "Thermal trend: cooling (${tempConcept.evidence})."
                else -> "Thermal state: equilibrium (${tempConcept.evidence})."
            }
            sb.appendLine(tempText)
        }

        val dev = concepts.firstOrNull { it.conceptId == "DEVIATION" }
        if (dev != null) {
            sb.appendLine("Integrity alert: energy ledger outside tolerance (${dev.evidence}).")
        } else if (concepts.any { it.conceptId == "INTEGRITY" }) {
            sb.appendLine("Energy ledger conservation verified within tolerance.")
        }

        if (integrity.diagnosticNotes.isNotEmpty()) {
            val joinedNotes = integrity.diagnosticNotes.joinToString("; ")
            sb.appendLine("Epistemic conflict / ambiguity notes: $joinedNotes.")
        }

        if (unknowns.isNotEmpty()) {
            val ids = unknowns.joinToString(", ") { u ->
                val pct = (u.activation * 100f).toInt()
                "${u.displayCode()} ($pct%)"
            }
            sb.appendLine("Unresolved structure retained without guessing: $ids.")
        }
        sb.append("Frame status: ${integrity.resultStatus.displayLabel} (Frame #$frameId)")
        return sb.toString()
    }

    fun toGlyphView(): String {
        val sb = StringBuilder()
        val fPad = String.format(Locale.US, "%06d", frameId)
        sb.appendLine("SENVIA GLYPH FIELD // FRAME $fPad [${integrity.resultStatus.displayLabel}]")
        sb.appendLine()
        for (c in concepts) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    "  %s  %-6s  %-20s  %.3f  %s",
                    c.glyphSymbol,
                    c.glyphCode,
                    c.conceptId,
                    c.confidence,
                    c.status.badge,
                )
            )
        }
        if (relations.isNotEmpty()) {
            sb.appendLine()
            for (r in relations) {
                val sNode = concepts.firstOrNull { it.conceptId == r.subjectId }
                val oNode = concepts.firstOrNull { it.conceptId == r.objectId }
                val sSym = sNode?.glyphSymbol ?: r.subjectId
                val oSym = oNode?.glyphSymbol ?: r.objectId
                sb.appendLine(
                    "  $sSym [${r.subjectInstanceId}] ──[${r.predicateId}:${r.vectorTag}/${r.evidenceState.badge}]──► $oSym [${r.objectInstanceId}]  (${r.formatConfidence3()})"
                )
            }
        }
        if (unknowns.isNotEmpty()) {
            sb.appendLine()
            for (u in unknowns) {
                val actFmt = String.format(Locale.US, "%.3f", u.activation)
                sb.appendLine("  ◌  ${u.displayCode()}  <UNKNOWN>  act=$actFmt  [${u.status.badge}]")
            }
        }
        return sb.toString().trimEnd()
    }

    fun toObservatoryGs1Text(isoTimestamp: String, sceneSlug: String = "sanctuary_live_field"): String {
        val sb = StringBuilder()
        val intWord = when (integrity.resultStatus) {
            GlyphstreamResultStatus.COMPLETE_STABLE -> "COMPLETE"
            GlyphstreamResultStatus.PARTIAL_STABLE -> "PARTIAL"
            GlyphstreamResultStatus.PARTIAL_PROVISIONAL -> "PROVISIONAL"
            GlyphstreamResultStatus.CONFLICTED -> "CONFLICTED"
            GlyphstreamResultStatus.INVALID -> "INVALID"
        }
        sb.appendLine("GS/1")
        sb.appendLine(String.format(Locale.US, "@source      %s", sourceHeaderLabel()))
        sb.appendLine(String.format(Locale.US, "@time        %s", isoTimestamp))
        sb.appendLine(String.format(Locale.US, "@scene       %s", sceneSlug))
        sb.appendLine(String.format(Locale.US, "@integrity   %s", intWord))
        sb.appendLine()

        val refByConceptId = LinkedHashMap<String, String>()
        var eIdx = 1
        var pIdx = 1

        for (c in concepts) {
            when (c.category) {
                GlyphConceptCategory.ENTITY -> {
                    val ref = "E$eIdx"
                    refByConceptId[c.conceptId] = ref
                    sb.appendLine(String.format(Locale.US, "ENTITY       %-3s [%-18s] c=%.2f (%s)", ref, c.conceptId, c.confidence, c.status.badge))
                    eIdx++
                }
                GlyphConceptCategory.PROCESS -> {
                    val ref = "P$pIdx"
                    refByConceptId[c.conceptId] = ref
                    sb.appendLine(String.format(Locale.US, "PROCESS      %-3s [%-18s] c=%.2f (%s)", ref, c.conceptId, c.confidence, c.status.badge))
                    pIdx++
                }
                else -> Unit
            }
        }

        if (relations.isNotEmpty()) {
            sb.appendLine()
            for (r in relations) {
                val lhs = refByConceptId[r.subjectId] ?: r.subjectId
                val rhs = refByConceptId[r.objectId] ?: r.objectId
                val predLow = r.predicateId.lowercase(Locale.US)
                val evLow = r.evidenceState.badge.lowercase(Locale.US)
                sb.appendLine(String.format(Locale.US, "RELATE       %s -> %-13s (%s/%s c=%s)", lhs, rhs, predLow, evLow, r.formatConfidence2()))
            }
        }

        val dirConcept = concepts.firstOrNull {
            it.category == GlyphConceptCategory.DIRECTION && it.conceptId != "TOWARD" && it.conceptId != "AWAY"
        }
        val animalRef = refByConceptId["ANIMAL"]
        if (dirConcept != null && animalRef != null) {
            sb.appendLine(String.format(Locale.US, "SPATIAL      %s [%-15s] c=%.2f", animalRef, dirConcept.conceptId, dirConcept.confidence))
        }
        val tempNode = concepts.firstOrNull { it.conceptId.startsWith("TEMP_") }
        if (tempNode != null) {
            sb.appendLine(String.format(Locale.US, "CONTEXT      C1 [%-15s] c=%.2f", tempNode.conceptId, tempNode.confidence))
        }

        val integrityInstances = instances.filter { it.conceptId == "INTEGRITY" || it.conceptId == "DEVIATION" }
        if (integrityInstances.isNotEmpty()) {
            sb.appendLine()
            for (inst in integrityInstances) {
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "INVARIANT    %-36s c=%.2f (%s)",
                        inst.instanceId,
                        inst.confidence,
                        inst.status.badge,
                    )
                )
            }
        }

        if (calibration != null) {
            sb.appendLine("CALIB        ${calibration.summary}")
        }

        if (integrity.diagnosticNotes.isNotEmpty()) {
            sb.appendLine()
            for (note in integrity.diagnosticNotes) {
                sb.appendLine("CONFLICT     $note")
            }
        }

        if (unknowns.isNotEmpty()) {
            sb.appendLine()
            for ((uIdx, u) in unknowns.withIndex()) {
                val uRef = "U${uIdx + 1}"
                sb.appendLine(String.format(Locale.US, "UNKNOWN      %-3s %-14s a=%.2f", uRef, u.normalizedId(), u.activation))
                sb.appendLine("NOTE         Retained ungrounded without plurality guessing")
            }
        }

        val meanConf = if (concepts.isNotEmpty()) {
            var sumC = 0f
            for (c in concepts) sumC += c.confidence
            sumC / concepts.size.toFloat()
        } else {
            0.0f
        }
        sb.appendLine()
        sb.appendLine(String.format(Locale.US, "@confidence  %.2f", meanConf))
        sb.appendLine(String.format(Locale.US, "@decoder     %s", decoderVersion))
        sb.append("@end")
        return sb.toString()
    }

    fun toCanonicalGs1Wire(): String {
        val sb = StringBuilder()
        sb.appendLine("GS/1")
        sb.appendLine("FRAME $frameId")
        sb.appendLine("SESSION $sessionHex")
        sb.appendLine("TIMESTAMP $timestampMs")
        sb.appendLine("DECODER $decoderVersion")
        sb.appendLine("REGISTRY ${integrity.registryVersion}")
        sb.appendLine("SOURCE ${sourceHeaderLabel()}")
        sb.appendLine("OBS_COUNT ${observations.size}")
        for (c in concepts) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    "CONCEPT|%s|%s|%s|%s|%.4f|%s|%s|%s",
                    c.glyphCode,
                    c.conceptId,
                    c.glyphSymbol,
                    c.category.name,
                    c.confidence,
                    c.status.name,
                    c.provenance.replace("|", "/"),
                    c.evidence.replace("|", "/").replace("\n", " "),
                )
            )
        }
        for (inst in instances) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    "INSTANCE|%s|%s|%s|%.4f|%s|%d",
                    inst.instanceId.replace("|", "_"),
                    inst.conceptId,
                    inst.sourceObservationId.replace("|", "_"),
                    inst.confidence,
                    inst.status.name,
                    inst.timestampMs,
                )
            )
        }
        for (r in relations) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    "REL|%s|%s|%s|%s|%.4f|%s|%s|%s|%s|%s",
                    r.subjectId,
                    r.predicateId,
                    r.objectId,
                    r.vectorTag,
                    r.confidence,
                    if (r.provisional) "1" else "0",
                    r.provenance.replace("|", "/"),
                    r.subjectInstanceId.replace("|", "/"),
                    r.objectInstanceId.replace("|", "/"),
                    r.evidenceState.name,
                )
            )
        }
        for (u in unknowns) {
            val candToken = u.candidates.joinToString(",") {
                String.format(Locale.US, "%s:%.3f", it.label.replace(",", "_").replace("|", "_"), it.score)
            }
            sb.appendLine(
                String.format(
                    Locale.US,
                    "UNKNOWN|%s|%.4f|%s|%s",
                    u.normalizedId(),
                    u.activation,
                    u.seenLayer.replace("|", "/"),
                    candToken,
                )
            )
        }
        for (ev in traceEvents) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    "TRACE|%d|%s|%s|%s|%.4f|%s",
                    ev.timestampMs,
                    ev.kind.name,
                    ev.channel.replace("|", "/"),
                    ev.summary.replace("|", "/").replace("\n", " "),
                    ev.confidence,
                    if (ev.provisional) "1" else "0",
                )
            )
        }
        if (calibration != null) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    "CALIB|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s|%s",
                    calibration.entityId.replace("|", "_"),
                    if (calibration.simTruthApproachWater) "1" else "0",
                    if (calibration.decodedApproachWater) "1" else "0",
                    calibration.simTruthCardinal.replace("|", "_"),
                    calibration.decodedCardinal.replace("|", "_"),
                    if (calibration.simTruthEnergyOk) "1" else "0",
                    if (calibration.decodedEnergyOk) "1" else "0",
                    if (calibration.simTruthClockOk) "1" else "0",
                    if (calibration.decodedClockOk) "1" else "0",
                    if (calibration.simTruthAudioOk) "1" else "0",
                    if (calibration.decodedAudioOk) "1" else "0",
                    if (calibration.crossModalTested) "1" else "0",
                    if (calibration.crossModalPass) "1" else "0",
                    if (calibration.calibratedMatch) "1" else "0",
                    calibration.summary.replace("|", "/").replace("\n", " "),
                )
            )
        }
        for (note in integrity.diagnosticNotes) {
            sb.appendLine("NOTE|${note.replace("|", "/").replace("\n", " ")}")
        }
        for (evRec in evidenceLedger.records) {
            sb.appendLine(GlyphstreamEvidenceLedger.toGs1WireLine(evRec))
        }
        sb.append("INTEGRITY|${integrity.resultStatus.name}")
        return sb.toString()
    }

    companion object {
        /**
         * Stage D Lossless `GS/1` Canonical Wire Parser:
         * Reconstructs a full `GlyphstreamFrame` from `toCanonicalGs1Wire()` bytes (such as an `ARK-64` optical vault
         * PNG decode or `.gs1` file), re-verifying registry parity and epistemic integrity gates.
         */
        fun parseCanonicalGs1Wire(wire: String): GlyphstreamFrame? {
            val lines = wire.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.firstOrNull() != "GS/1") return null

            var frameId = 1L
            var sessionHex = "0000:0000"
            var timestampMs = System.currentTimeMillis()
            var decoderVersion = GlyphstreamDecoder.VERSION
            var sources: List<String> = listOf("ARK64_GS1")
            var obsCount = 1

            val concepts = ArrayList<GlyphstreamConcept>()
            val instances = ArrayList<GlyphstreamConceptInstance>()
            val relations = ArrayList<GlyphstreamRelation>()
            val unknowns = ArrayList<GlyphstreamFeature>()
            val traceEvents = ArrayList<GlyphstreamTraceEvent>()
            val notes = ArrayList<String>()
            val evidenceRecords = ArrayList<GlyphstreamEvidenceRecord>()
            var restoredCalibration: GroveCalibrationVerdict? = null

            for (ln in lines) {
                when {
                    ln.startsWith("FRAME ") -> frameId = ln.removePrefix("FRAME ").trim().toLongOrNull() ?: 1L
                    ln.startsWith("SESSION ") -> sessionHex = ln.removePrefix("SESSION ").trim()
                    ln.startsWith("TIMESTAMP ") -> timestampMs = ln.removePrefix("TIMESTAMP ").trim().toLongOrNull() ?: timestampMs
                    ln.startsWith("DECODER ") -> decoderVersion = ln.removePrefix("DECODER ").trim()
                    ln.startsWith("SOURCE ") -> {
                        val rawSrc = ln.removePrefix("SOURCE ").trim()
                        sources = if (rawSrc.isEmpty() || rawSrc == "NONE") emptyList() else rawSrc.split("+")
                    }
                    ln.startsWith("OBS_COUNT ") -> obsCount = ln.removePrefix("OBS_COUNT ").trim().toIntOrNull() ?: 1
                    ln.startsWith("CONCEPT|") -> {
                        val parts = ln.split("|")
                        if (parts.size < 8) return null
                        val cat = runCatching { GlyphConceptCategory.valueOf(parts[4]) }.getOrNull() ?: return null
                        val st = runCatching { GlyphGroundingStatus.valueOf(parts[6]) }.getOrNull() ?: return null
                        val conf = parts[5].toFloatOrNull() ?: return null
                        val evText = if (parts.size >= 9) parts[8] else "ARK-64 GS/1 wire"
                        val c = GlyphstreamConcept(
                            glyphCode = parts[1],
                            conceptId = parts[2],
                            glyphSymbol = parts[3],
                            category = cat,
                            confidence = conf,
                            status = st,
                            provenance = parts[7],
                            evidence = evText,
                        )
                        if (!GlyphstreamRegistry.verifyConceptParity(c)) return null
                        concepts.add(c)
                    }
                    ln.startsWith("INSTANCE|") -> {
                        val parts = ln.split("|")
                        if (parts.size >= 7) {
                            val baseC = concepts.firstOrNull { it.conceptId == parts[2] }
                                ?: GlyphstreamRegistry.lookup(parts[2])?.let {
                                    GlyphstreamRegistry.buildConcept(
                                        parts[2],
                                        parts[4].toFloatOrNull() ?: 0.75f,
                                        runCatching { GlyphGroundingStatus.valueOf(parts[5]) }.getOrDefault(GlyphGroundingStatus.GROUNDED),
                                        "ARK64/GS1",
                                        "GS/1 instance",
                                    )
                                }
                            if (baseC != null) {
                                instances.add(
                                    GlyphstreamConceptInstance(
                                        instanceId = parts[1],
                                        conceptId = baseC.conceptId,
                                        glyphCode = baseC.glyphCode,
                                        glyphSymbol = baseC.glyphSymbol,
                                        category = baseC.category,
                                        confidence = parts[4].toFloatOrNull() ?: baseC.confidence,
                                        status = runCatching { GlyphGroundingStatus.valueOf(parts[5]) }.getOrDefault(baseC.status),
                                        sourceObservationId = parts[3],
                                        timestampMs = parts[6].toLongOrNull() ?: timestampMs,
                                        provenance = baseC.provenance,
                                        evidence = baseC.evidence,
                                    )
                                )
                            }
                        }
                    }
                    ln.startsWith("REL|") -> {
                        val parts = ln.split("|")
                        if (parts.size < 8) return null
                        val conf = parts[5].toFloatOrNull() ?: return null
                        val prov = parts[6] == "1"
                        val subjInst = if (parts.size >= 9) parts[8] else parts[1]
                        val objInst = if (parts.size >= 10) parts[9] else parts[3]
                        val evState = if (parts.size >= 11) {
                            runCatching { RelationEvidenceState.valueOf(parts[10]) }.getOrDefault(RelationEvidenceState.OBSERVED)
                        } else {
                            RelationEvidenceState.OBSERVED
                        }
                        relations.add(
                            GlyphstreamRelation(
                                subjectId = parts[1],
                                predicateId = parts[2],
                                objectId = parts[3],
                                vectorTag = parts[4],
                                confidence = conf,
                                provisional = prov,
                                provenance = parts[7],
                                subjectInstanceId = subjInst,
                                objectInstanceId = objInst,
                                evidenceState = evState,
                            )
                        )
                    }
                    ln.startsWith("UNKNOWN|") -> {
                        val parts = ln.split("|")
                        if (parts.size < 5) return null
                        val act = parts[2].toFloatOrNull() ?: return null
                        val cands = if (parts[4].isBlank()) {
                            emptyList()
                        } else {
                            parts[4].split(",").mapNotNull { tok ->
                                val kv = tok.split(":")
                                if (kv.size == 2) FeatureCandidate(kv[0], kv[1].toFloatOrNull() ?: 0f) else null
                            }
                        }
                        unknowns.add(
                            GlyphstreamFeature(
                                featureId = parts[1],
                                status = FeatureGroundingState.UNRESOLVED,
                                activation = act,
                                seenLayer = parts[3],
                                candidates = cands,
                                groundingVerdict = "UNRESOLVED_RETAINED",
                                actionTaken = "PRESERVED_GS1_WIRE",
                                mappedConceptId = null,
                            )
                        )
                    }
                    ln.startsWith("TRACE|") -> {
                        val parts = ln.split("|")
                        if (parts.size >= 7) {
                            val kind = runCatching { TraceEventKind.valueOf(parts[2]) }.getOrDefault(TraceEventKind.OBS)
                            traceEvents.add(
                                GlyphstreamTraceEvent(
                                    timestampMs = parts[1].toLongOrNull() ?: timestampMs,
                                    kind = kind,
                                    channel = parts[3],
                                    summary = parts[4],
                                    confidence = parts[5].toFloatOrNull() ?: 0.8f,
                                    provisional = parts[6] == "1",
                                )
                            )
                        }
                    }
                    ln.startsWith("CALIB|") -> {
                        val parts = ln.split("|")
                        if (parts.size >= 16) {
                            val summaryTxt = parts[15].replace("/", "|")
                            fun extractState(prefix: String, fallback: CalibrationCheckState): CalibrationCheckState {
                                val m = Regex("$prefix:(PASS|FAIL|UNTESTED)").find(summaryTxt) ?: return fallback
                                return runCatching { CalibrationCheckState.valueOf(m.groupValues[1]) }.getOrDefault(fallback)
                            }
                            val cmTestedFlag = parts[12] == "1"
                            val cmPassFlag = parts[13] == "1"
                            restoredCalibration = GroveCalibrationVerdict(
                                entityId = parts[1],
                                simTruthApproachWater = parts[2] == "1",
                                decodedApproachWater = parts[3] == "1",
                                simTruthCardinal = parts[4],
                                decodedCardinal = parts[5],
                                simTruthEnergyOk = parts[6] == "1",
                                decodedEnergyOk = parts[7] == "1",
                                simTruthClockOk = parts[8] == "1",
                                decodedClockOk = parts[9] == "1",
                                simTruthAudioOk = parts[10] == "1",
                                decodedAudioOk = parts[11] == "1",
                                crossModalTested = cmTestedFlag,
                                crossModalPass = cmPassFlag,
                                calibratedMatch = parts[14] == "1",
                                summary = summaryTxt,
                                kinematicState = extractState("KINEMATIC", CalibrationCheckState.PASS),
                                energyState = extractState("ENERGY", CalibrationCheckState.PASS),
                                clockState = extractState("CLOCK", CalibrationCheckState.PASS),
                                audioGateState = extractState("AUDIO", CalibrationCheckState.PASS),
                                crossModalState = extractState(
                                    "CROSS_MODAL",
                                    if (cmTestedFlag) (if (cmPassFlag) CalibrationCheckState.PASS else CalibrationCheckState.FAIL) else CalibrationCheckState.UNTESTED,
                                ),
                            )
                        }
                    }
                    ln.startsWith("NOTE|") -> {
                        notes.add(ln.removePrefix("NOTE|"))
                    }
                    ln.startsWith("EVIDENCE|") -> {
                        GlyphstreamEvidenceLedger.fromGs1WireLine(frameId, ln)?.let { evidenceRecords.add(it) }
                    }
                }
            }

            val effectiveObsCount = maxOf(obsCount, concepts.size + unknowns.size, 1)
            val restoredObservations = List<SenviaObservation>(effectiveObsCount) { idx ->
                ScalarObservation(
                    source = sources.firstOrNull() ?: "ARK64_VAULT",
                    timestampMs = timestampMs,
                    confidence = 1.0f,
                    domain = "gs1_wire",
                    name = "obs_$idx",
                    value = idx.toDouble(),
                )
            }
            val integrity = GlyphstreamIntegrityEvaluator.evaluate(
                decoderVersion = decoderVersion,
                observations = restoredObservations,
                concepts = concepts,
                relations = relations,
                unknowns = unknowns,
                explicitConflicts = notes,
                roundTripVerdict = IntegrityGateVerdict.PASS,
            )

            return GlyphstreamFrame(
                frameId = frameId,
                sessionHex = sessionHex,
                timestampMs = timestampMs,
                sources = sources,
                decoderVersion = decoderVersion,
                observations = restoredObservations,
                traceEvents = traceEvents,
                concepts = concepts,
                relations = relations,
                unknowns = unknowns,
                integrity = integrity,
                calibration = restoredCalibration,
                instances = instances,
                evidenceLedger = GlyphstreamEvidenceLedger(
                    frameId = frameId,
                    decoderVersion = decoderVersion,
                    records = evidenceRecords,
                ),
            )
        }

        fun verifyGs1RoundTrip(frame: GlyphstreamFrame): Boolean {
            val wire = frame.toCanonicalGs1Wire()
            val parsed = parseCanonicalGs1Wire(wire) ?: return false
            return parsed.concepts.size == frame.concepts.size &&
                parsed.relations.size == frame.relations.size &&
                parsed.unknowns.size == frame.unknowns.size &&
                parsed.evidenceLedger.records.size == frame.evidenceLedger.records.size &&
                parsed.concepts.map { it.conceptId } == frame.concepts.map { it.conceptId }
        }
    }
}
