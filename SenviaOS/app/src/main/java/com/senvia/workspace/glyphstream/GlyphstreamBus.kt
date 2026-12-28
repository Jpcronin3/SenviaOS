package com.senvia.workspace.glyphstream

import android.os.SystemClock
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

data class ObservatoryFeatureRow(
    val featureCode: String,
    val activation: Float,
    val proposedConcept: String,
    val statusBadge: String, // "Grounded", "Provisional", "Unknown"
    val colorArgb: Int,
    val umapNormX: Float,
    val umapNormY: Float,
)

data class ObservatoryTimelineSample(
    val frameId: Long,
    val f8842Branching: Float,
    val f1023Animal: Float,
    val f3710Motion: Float,
    val f4410Acoustic: Float,
    val f5901Proximity: Float,
    val f7730Unknown: Float,
    val f0211Environment: Float,
)

/**
 * `SenviaObservationBus` (`GlyphstreamBus`):
 * Single semantic junction inside SenviaOS (strictly separate from Android Logcat).
 * Zero mock or demo seed frames — every frame on this bus originates from live subsystem measurements
 * (`GROVE`, `AUDIO`, `ALPHEU_VISION`) or verified Stage D `ARK-64` / `GS/1` wire restoration.
 */
object GlyphstreamBus {
    private const val MAX_FRAME_HISTORY = 256
    private const val MAX_EVENT_LOG = 320
    private const val MAX_TIMELINE_STEPS = 12

    fun interface FrameListener {
        fun onFrameDecoded(frame: GlyphstreamFrame)
    }

    val sessionHex: String = run {
        val seed = (System.currentTimeMillis() xor SystemClock.elapsedRealtimeNanos()).toInt()
        val hi = (seed ushr 16) and 0xFFFF
        val lo = seed and 0xFFFF
        String.format(Locale.US, "%04X:%04X", hi, lo)
    }

    private val frameSequence = AtomicLong(0L)
    private val frameRing = ArrayList<GlyphstreamFrame>(MAX_FRAME_HISTORY)
    private val eventRing = ArrayList<GlyphstreamTraceEvent>(MAX_EVENT_LOG)
    private val timelineRing = ArrayList<ObservatoryTimelineSample>(MAX_TIMELINE_STEPS)
    private val sourceCounts = LinkedHashMap<String, Long>()
    private val listeners = CopyOnWriteArrayList<FrameListener>()

    @Volatile
    var livePaused: Boolean = false

    @Volatile
    var activeFilterToken: String = "ALL"

    /**
     * Analysis domain mode controlled from Sentia Core:
     * - "AI_MODEL": prioritizes Sentia internal AI model reasoning, routing, RAG, context & token dynamics.
     * - "REALITY": grounds TRACE & Glyphstream strictly in live acoustic spectral analysis + real visual frames.
     * - "SIMULATION": grounds TRACE & Glyphstream in live 3D simulated environment telemetry.
     */
    @Volatile
    var analysisDomainMode: String = "AI_MODEL"

    @Volatile
    var latestAiModelState: AiModelCognitiveState = AiModelCognitiveState()

    @Volatile
    var aiModelCoProducer: GlyphstreamFeatureSource? = null

    @Volatile
    var onRequestDomainSample: ((String) -> String)? = null

    @Volatile
    var onRequestCalibrationStep: (() -> Unit)? = null

    /**
     * Live cold-boot sampler wired by `SenviaApplication` / `SenviaHomeActivity` to step & sample
     * actual live `SanctuaryGroveSimulation` + `EngineEarBridge` + `AlpheuVisionBridge` observations
     * immediately without synthetic demo seeds.
     */
    @Volatile
    var liveBootstrapSampler: (() -> Unit)? = null

    /**
     * Stage B zero-coupling acoustic co-producer registered by `EngineEarBridge`.
     */
    @Volatile
    var acousticCoProducer: (() -> List<SenviaObservation>)? = null

    /**
     * Stage C zero-coupling computer-vision co-producer registered by `AlpheuVisionBridge`.
     */
    @Volatile
    var visionCoProducer: GlyphstreamFeatureSource? = null

    /**
     * Latest analyzed live frame pixel buffer & measured 32x20 Sobel/DoG/Optical-Flow saliency tensor.
     */
    @Volatile
    var latestVisionPreview: VisionFramePreviewSnapshot? = null

    /**
     * Decoupled Stage C & Stage D UI action callbacks wired by `AlpheuVisionBridge` and `SenviaArk64GlyphstreamBridge`.
     */
    @Volatile
    var onRequestVisionCapture: (() -> String)? = null

    @Volatile
    var onSealLatestFrameToArk64: ((Any) -> String)? = null

    @Volatile
    var onLoadLatestArk64Frame: ((Any) -> String)? = null

    /**
     * Zero-coupling GroveSelfObserver soak & calibration hooks (keeps glyphstream/ free of upward grove imports).
     */
    @Volatile
    var onCalibrationVerdictDecoded: ((GroveCalibrationVerdict) -> Unit)? = null

    @Volatile
    var onQuerySoakSummary: (() -> String)? = null

    @Volatile
    var onExportSoakTelemetry: ((Any) -> String)? = null

    @Volatile
    var latestUnrecognizedQueries: List<UnrecognizedPhenomenonQuery> = emptyList()

    @Volatile
    var onPromptUserForUnrecognizedPhenomenon: ((Any, UnrecognizedPhenomenonQuery?, (() -> Unit)?) -> Unit)? = null

    /**
     * Zero-coupling downward suppliers for Glyphstream Explorer v0.1 (GE1-GE7) so `glyphstream/`
     * remains free of upward `.grove.`, `.audio.`, `.vision.`, `.crypto.`, or `.shell.` imports.
     */
    @Volatile
    var explorerFilesDirSupplier: (() -> java.io.File?)? = null

    @Volatile
    var explorerGeoLocationSupplier: (() -> Pair<Double, Double>)? = null

    @Volatile
    var explorerAmbientSensorSupplier: (() -> Map<String, Double>)? = null

    @Volatile
    var explorerLocalAxiomQueryHook: ((String) -> List<String>)? = null

    fun addListener(listener: FrameListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: FrameListener) {
        listeners.remove(listener)
    }

    fun publishSnapshot(snapshot: FeatureSnapshot, verifyRoundTrip: Boolean = false): GlyphstreamFrame {
        val mergedObs = ArrayList<SenviaObservation>(snapshot.observations.size + 8)
        mergedObs.addAll(snapshot.observations)

        val hasAudio = snapshot.observations.any { it.source.equals("AUDIO", ignoreCase = true) }
        if (!hasAudio) {
            val coAudio = runCatching { acousticCoProducer?.invoke() }.getOrNull().orEmpty()
                .filter { GlyphstreamDecoder.isWithinSyncWindow(it.timestampMs, snapshot.timestampMs) }
            mergedObs.addAll(coAudio)
        }

        val hasVision = snapshot.observations.any { it.source.equals("ALPHEU_VISION", ignoreCase = true) }
        if (!hasVision && !snapshot.sourceId.equals("ALPHEU_VISION", ignoreCase = true)) {
            val vSource = visionCoProducer
            if (vSource != null) {
                val vSnap = runCatching { vSource.sampleBlocking() }.getOrNull()
                if (vSnap != null) {
                    val coVis = vSnap.observations.filter {
                        GlyphstreamDecoder.isWithinSyncWindow(it.timestampMs, snapshot.timestampMs)
                    }
                    mergedObs.addAll(coVis)
                }
            }
        }

        val composedSnapshot = if (mergedObs.size != snapshot.observations.size) {
            snapshot.copy(observations = mergedObs)
        } else {
            snapshot
        }

        val nextId = frameSequence.incrementAndGet()
        val frame = GlyphstreamDecoder.decode(
            frameId = nextId,
            sessionHex = sessionHex,
            snapshot = composedSnapshot,
            verifyRoundTrip = verifyRoundTrip,
        )
        commitFrameToRingsAndNotify(frame)
        return frame
    }

    /**
     * Stage D: Ingests a verified `GlyphstreamFrame` restored from an `ARK-64` `.ark.png` optical vault
     * or `.gs1` canonical wire file directly onto the live bus.
     */
    fun ingestRestoredFrame(restored: GlyphstreamFrame): GlyphstreamFrame {
        val assignedId = maxOf(frameSequence.incrementAndGet(), restored.frameId)
        val taggedSources = if (restored.sources.contains("ARK64")) restored.sources else (restored.sources + "ARK64")
        val updated = restored.copy(
            frameId = assignedId,
            sources = taggedSources,
        )
        commitFrameToRingsAndNotify(updated)
        return updated
    }

    private fun commitFrameToRingsAndNotify(frame: GlyphstreamFrame) {
        val detectedUnknowns = frame.detectUnrecognizedPhenomena()
        latestUnrecognizedQueries = detectedUnknowns
        synchronized(this) {
            if (frameRing.size >= MAX_FRAME_HISTORY) {
                frameRing.removeAt(0)
            }
            frameRing.add(frame)
            for (src in frame.sources) {
                sourceCounts[src] = (sourceCounts[src] ?: 0L) + 1L
            }
            recordObservatorySampleLocked(frame)
            if (!livePaused) {
                for (ev in frame.traceEvents) {
                    if (eventRing.size >= MAX_EVENT_LOG) {
                        eventRing.removeAt(0)
                    }
                    eventRing.add(ev)
                }
            }
        }
        frame.calibration?.let { cal ->
            runCatching { onCalibrationVerdictDecoded?.invoke(cal) }
        }
        if (!livePaused) {
            for (l in listeners) {
                l.onFrameDecoded(frame)
            }
        }
    }

    /**
     * Publishes live Sentia AI model internal cognitive state (routing, context budget, RAG axiom hits,
     * token/thought stream cadence, confidence/entropy, CAB-01 tool gates, and transport faults).
     */
    fun publishAiModelCognitiveState(
        state: AiModelCognitiveState,
        emitFrame: Boolean = true,
    ): GlyphstreamFrame? {
        latestAiModelState = state
        if (!emitFrame) return null

        val ts = if (state.timestampMs > 0L) state.timestampMs else System.currentTimeMillis()
        val hasErr = state.transportError.isNotBlank()
        val obsList = ArrayList<SenviaObservation>(6)
        obsList.add(
            ScalarObservation(
                source = "SENTIA_AI",
                timestampMs = ts,
                confidence = if (hasErr) 0.25f else 0.92f,
                domain = "ai_model",
                name = "context_load",
                value = state.contextUtilization01.toDouble(),
            )
        )
        obsList.add(
            ScalarObservation(
                source = "SENTIA_AI",
                timestampMs = ts,
                confidence = state.confidence01.coerceIn(0.15f, 0.99f),
                domain = "ai_model",
                name = "rag_hits",
                value = state.ragAxiomHits.toDouble(),
            )
        )
        obsList.add(
            ScalarObservation(
                source = "SENTIA_AI",
                timestampMs = ts,
                confidence = state.confidence01.coerceIn(0.15f, 0.99f),
                domain = "ai_model",
                name = "tokens_per_sec",
                value = state.tokensPerSec.toDouble(),
            )
        )
        if (hasErr) {
            obsList.add(
                IntegrityToleranceObservation(
                    source = "SENTIA_AI",
                    timestampMs = ts,
                    confidence = 0.95f,
                    ledgerName = "ai_transport_${state.providerLabel.replace(' ', '_').lowercase(Locale.US)}",
                    errorJoules = 1.0,
                    relativeDriftRatio = 1.0,
                    withinTolerance = false,
                )
            )
        }
        val preFeats = ArrayList<GlyphstreamFeature>(7)
        preFeats.add(
            GlyphstreamFeature(
                featureId = "9101",
                status = if (hasErr) FeatureGroundingState.UNRESOLVED else FeatureGroundingState.GROUNDED,
                activation = if (state.phase == "IDLE") 0.35f else 0.92f,
                seenLayer = "ai.route",
                candidates = listOf(FeatureCandidate("${state.intentCategory}/${state.providerLabel.take(18)}", if (hasErr) 0.35f else 0.92f)),
                groundingVerdict = if (hasErr) "TRANSPORT_FAULT" else "ROUTED",
                actionTaken = state.phase,
                mappedConceptId = "AI_ROUTING_TIER",
            )
        )
        preFeats.add(
            GlyphstreamFeature(
                featureId = "9102",
                status = if (state.contextUtilization01 > 0.85f) FeatureGroundingState.PROVISIONAL else FeatureGroundingState.GROUNDED,
                activation = state.contextUtilization01.coerceIn(0.08f, 0.99f),
                seenLayer = "ai.context",
                candidates = listOf(FeatureCandidate("KV ${state.promptTokensEst + state.responseTokensEst}/${state.contextBudgetTokens}t", state.contextUtilization01)),
                groundingVerdict = "MEASURED",
                actionTaken = "BUDGET_TRACKED",
                mappedConceptId = "CONTEXT_WINDOW",
            )
        )
        val ragAct = (if (state.ragAxiomHits > 0) (0.55f + state.ragAxiomHits * 0.08f) else 0.18f).coerceIn(0.18f, 0.98f)
        preFeats.add(
            GlyphstreamFeature(
                featureId = "9103",
                status = if (state.ragAxiomHits > 0) FeatureGroundingState.GROUNDED else FeatureGroundingState.PROVISIONAL,
                activation = ragAct,
                seenLayer = "ai.rag",
                candidates = listOf(FeatureCandidate("RAG ${state.ragAxiomHits} axioms", ragAct)),
                groundingVerdict = if (state.ragAxiomHits > 0) "GROUNDED" else "NO_HITS",
                actionTaken = state.ragTopAxiomSummary.take(28),
                mappedConceptId = "RAG_AXIOM_RECALL",
            )
        )
        val velAct = (state.tokensPerSec / 60f).coerceIn(0.12f, 0.99f)
        preFeats.add(
            GlyphstreamFeature(
                featureId = "9104",
                status = if (hasErr) FeatureGroundingState.UNRESOLVED else FeatureGroundingState.GROUNDED,
                activation = if (state.phase in listOf("STREAMING", "COMPLETE")) velAct.coerceAtLeast(0.42f) else 0.22f,
                seenLayer = "ai.stream",
                candidates = listOf(FeatureCandidate(String.format(Locale.US, "%.1f tok/s • TTFT %dms", state.tokensPerSec, state.ttftMs), velAct)),
                groundingVerdict = state.phase,
                actionTaken = "TOKEN_STREAM",
                mappedConceptId = "TOKEN_VELOCITY",
            )
        )
        preFeats.add(
            GlyphstreamFeature(
                featureId = "9105",
                status = if (state.thinkingRatio01 > 0.02f) FeatureGroundingState.GROUNDED else FeatureGroundingState.PROVISIONAL,
                activation = state.thinkingRatio01.coerceIn(0.10f, 0.98f),
                seenLayer = "ai.think",
                candidates = listOf(FeatureCandidate("<think> ${state.thinkingTokensEst}t", state.thinkingRatio01.coerceAtLeast(0.10f))),
                groundingVerdict = "INTERNAL_TRACE",
                actionTaken = state.latestThoughtPreview.take(28),
                mappedConceptId = "CHAIN_OF_THOUGHT",
            )
        )

        val snap = FeatureSnapshot(
            sourceId = "SENTIA_AI",
            timestampMs = ts,
            observations = obsList,
            preExtractedFeatures = preFeats,
        )
        val nextId = frameSequence.incrementAndGet()
        val decoded = GlyphstreamDecoder.decode(
            frameId = nextId,
            sessionHex = sessionHex,
            snapshot = snap,
            verifyRoundTrip = false,
        )
        val aiEvents = ArrayList<GlyphstreamTraceEvent>(4)
        aiEvents.add(
            GlyphstreamTraceEvent(
                timestampMs = ts,
                kind = if (hasErr) TraceEventKind.FLT else TraceEventKind.OBS,
                channel = "SENTIA_AI",
                summary = if (hasErr) "ERR ${state.transportError.take(24)}" else "${state.phase} ${state.modelId.take(18)}",
                confidence = if (hasErr) 0.25f else state.confidence01.coerceIn(0.45f, 0.99f),
                provisional = state.phase == "PRE_DISPATCH" || state.phase == "THINKING",
            )
        )
        aiEvents.add(
            GlyphstreamTraceEvent(
                timestampMs = ts + 2L,
                kind = TraceEventKind.MAP,
                channel = "SENTIA_AI",
                summary = "INTENT:${state.intentCategory} ctx=${state.promptTokensEst}+${state.responseTokensEst}t",
                confidence = state.contextUtilization01.coerceIn(0.25f, 0.98f),
            )
        )
        aiEvents.add(
            GlyphstreamTraceEvent(
                timestampMs = ts + 4L,
                kind = TraceEventKind.REL,
                channel = "SENTIA_AI",
                summary = "MODEL->${state.providerLabel.take(10)} rag=${state.ragAxiomHits} ${String.format(Locale.US, "%.1ft/s", state.tokensPerSec)}",
                confidence = if (hasErr) 0.20f else state.confidence01.coerceIn(0.40f, 0.99f),
                provisional = state.phase == "PRE_DISPATCH",
            )
        )
        val enriched = decoded.copy(
            traceEvents = aiEvents + decoded.traceEvents.takeLast(6),
            relations = listOf(
                GlyphstreamRelation(
                    subjectId = "SENTIA_MODEL",
                    predicateId = if (hasErr) "FAULTED_ON" else "ROUTES_VIA",
                    objectId = state.providerLabel.uppercase(Locale.US).replace(' ', '_').take(16).ifBlank { "STANDBY" },
                    vectorTag = state.phase,
                    confidence = if (hasErr) 0.22f else 0.94f,
                    provisional = state.phase == "PRE_DISPATCH",
                ),
                GlyphstreamRelation(
                    subjectId = "SENTIA_MODEL",
                    predicateId = "GROUNDS_IN",
                    objectId = if (state.ragAxiomHits > 0) "GROVE_AXIOMS_${state.ragAxiomHits}" else "PARAMETRIC_MEM",
                    vectorTag = state.intentCategory,
                    confidence = ragAct,
                    provisional = state.ragAxiomHits == 0,
                ),
            ) + decoded.relations,
        )
        commitFrameToRingsAndNotify(enriched)
        return enriched
    }

    private fun recordObservatorySampleLocked(frame: GlyphstreamFrame) {
        val branchNode = frame.concepts.firstOrNull { it.conceptId == "BRANCHING_OBJECT" }
        val branchC: Float = branchNode?.confidence ?: 0.0f
        val animalNode = frame.concepts.firstOrNull { it.conceptId == "ANIMAL" }
        val animalC: Float = animalNode?.confidence ?: 0.0f
        val motionNode = frame.concepts.firstOrNull { it.conceptId == "MOTION" }
        val motionC: Float = motionNode?.confidence ?: 0.0f
        val audioNode = frame.concepts.firstOrNull {
            it.conceptId == "HARMONIC_VOICE" ||
                it.conceptId == "HARMONIC_STRUCTURE" ||
                it.conceptId == "BIO_VOCAL_CANDIDATE" ||
                it.conceptId == "ACOUSTIC_SIGNAL"
        }
        val audioC: Float = audioNode?.confidence ?: 0.0f
        val waterRel = frame.relations.firstOrNull { it.objectId == "WATER" && it.subjectId == "MOTION" }
        val proxC: Float = waterRel?.confidence ?: 0.0f
        val unkNode = frame.unknowns.firstOrNull()
        val unkC: Float = unkNode?.activation ?: 0.0f
        val envNode = frame.concepts.firstOrNull { it.conceptId.startsWith("TEMP_") }
        val envC: Float = envNode?.confidence ?: 0.0f

        if (timelineRing.size >= MAX_TIMELINE_STEPS) {
            timelineRing.removeAt(0)
        }
        timelineRing.add(
            ObservatoryTimelineSample(
                frameId = frame.frameId,
                f8842Branching = branchC.coerceIn(0.0f, 0.99f),
                f1023Animal = animalC.coerceIn(0.0f, 0.99f),
                f3710Motion = motionC.coerceIn(0.0f, 0.99f),
                f4410Acoustic = audioC.coerceIn(0.0f, 0.98f),
                f5901Proximity = proxC.coerceIn(0.0f, 0.96f),
                f7730Unknown = unkC.coerceIn(0.0f, 0.95f),
                f0211Environment = envC.coerceIn(0.0f, 0.95f),
            )
        )
    }

    @Synchronized
    fun latestObservatoryFeatures(): List<ObservatoryFeatureRow> {
        val ai = latestAiModelState
        val frame = frameRing.lastOrNull()
        val prioritizeAi = (analysisDomainMode == "AI_MODEL") || (frame?.sources?.contains("SENTIA_AI") == true)
        if (prioritizeAi && (ai.phase != "IDLE" || ai.modelId.isNotBlank() || analysisDomainMode == "AI_MODEL")) {
            val hasErr = ai.transportError.isNotBlank()
            val tierBadge = if (hasErr) "Unknown" else if (ai.phase == "IDLE") "Provisional" else "Grounded"
            val rows = ArrayList<ObservatoryFeatureRow>(7)
            rows.add(
                ObservatoryFeatureRow(
                    "F9101",
                    if (hasErr) 0.28f else if (ai.phase == "IDLE") 0.45f else 0.94f,
                    "AI route: ${ai.providerLabel.ifBlank { "Standby" }} (${ai.intentCategory})",
                    tierBadge,
                    if (hasErr) 0xFFEF4444.toInt() else 0xFF38BDF8.toInt(),
                    0.22f,
                    0.24f,
                )
            )
            rows.add(
                ObservatoryFeatureRow(
                    "F9102",
                    ai.contextUtilization01.coerceIn(0.08f, 0.99f),
                    "Context KV: ${ai.promptTokensEst + ai.responseTokensEst}/${ai.contextBudgetTokens} tok",
                    if (ai.contextUtilization01 > 0.85f) "Provisional" else "Grounded",
                    0xFF22C55E.toInt(),
                    0.48f,
                    0.22f,
                )
            )
            rows.add(
                ObservatoryFeatureRow(
                    "F9103",
                    (if (ai.ragAxiomHits > 0) 0.55f + ai.ragAxiomHits * 0.08f else 0.22f).coerceIn(0.20f, 0.98f),
                    "RAG grounding: ${ai.ragAxiomHits} axiom hits",
                    if (ai.ragAxiomHits > 0) "Grounded" else "Provisional",
                    0xFF2DD4BF.toInt(),
                    0.72f,
                    0.34f,
                )
            )
            rows.add(
                ObservatoryFeatureRow(
                    "F9104",
                    (ai.tokensPerSec / 55f).coerceIn(0.14f, 0.99f),
                    String.format(Locale.US, "Stream: %.1f tok/s • TTFT %dms", ai.tokensPerSec, ai.ttftMs),
                    if (ai.tokensPerSec > 0f) "Grounded" else "Provisional",
                    0xFF06B6D4.toInt(),
                    0.50f,
                    0.52f,
                )
            )
            rows.add(
                ObservatoryFeatureRow(
                    "F9105",
                    ai.thinkingRatio01.coerceIn(0.12f, 0.98f),
                    "Reasoning <think>: ${ai.thinkingTokensEst} tok",
                    if (ai.thinkingTokensEst > 0) "Grounded" else "Provisional",
                    0xFFA855F7.toInt(),
                    0.28f,
                    0.66f,
                )
            )
            rows.add(
                ObservatoryFeatureRow(
                    "F9106",
                    ai.confidence01.coerceIn(0.12f, 0.99f),
                    String.format(Locale.US, "Confidence %.0f%% • Entropy %.2f", ai.confidence01 * 100f, ai.lexicalEntropy01),
                    if (hasErr) "Unknown" else "Grounded",
                    0xFFF59E0B.toInt(),
                    0.72f,
                    0.72f,
                )
            )
            rows.add(
                ObservatoryFeatureRow(
                    "F9107",
                    if (hasErr) 0.25f else 0.88f,
                    "Gate: ${ai.activeToolOrGate.take(26)}",
                    if (hasErr) "Unknown" else "Grounded",
                    if (hasErr) 0xFFEF4444.toInt() else 0xFFFB7185.toInt(),
                    0.46f,
                    0.82f,
                )
            )
            return rows
        }
        if (frame == null) return emptyList()
        val rows = ArrayList<ObservatoryFeatureRow>(7)

        val branchNode = frame.concepts.firstOrNull { it.conceptId == "BRANCHING_OBJECT" }
        val branchUnk = frame.unknowns.firstOrNull { u -> u.candidates.any { it.label.contains("branch", ignoreCase = true) } }
        if (branchNode != null) {
            val st = if (branchNode.status == GlyphGroundingStatus.PROVISIONAL) "Provisional" else "Grounded"
            rows.add(ObservatoryFeatureRow("F8842", branchNode.confidence, "Branching structure", st, 0xFFF59E0B.toInt(), 0.27f, 0.56f))
        } else if (branchUnk != null) {
            val bCand = branchUnk.candidates.firstOrNull { it.label.contains("branch", ignoreCase = true) }
            val bScore: Float = bCand?.score ?: 0.38f
            rows.add(ObservatoryFeatureRow("F8842", bScore, "Branching candidate (sub-threshold)", "Provisional", 0xFFF59E0B.toInt(), 0.27f, 0.56f))
        }

        val animalNode = frame.concepts.firstOrNull { it.conceptId == "ANIMAL" }
        if (animalNode != null) {
            val st = if (animalNode.status == GlyphGroundingStatus.PROVISIONAL) "Provisional" else "Grounded"
            rows.add(ObservatoryFeatureRow("F1023", animalNode.confidence, "Fauna entity", st, 0xFF38BDF8.toInt(), 0.21f, 0.25f))
        }

        val motionNode = frame.concepts.firstOrNull { it.conceptId == "MOTION" }
        if (motionNode != null) {
            val dirNode = frame.concepts.firstOrNull {
                it.category == GlyphConceptCategory.DIRECTION && it.conceptId != "TOWARD" && it.conceptId != "AWAY"
            }
            val dirText = dirNode?.conceptId?.lowercase(Locale.US) ?: "active"
            val st = if (motionNode.status == GlyphGroundingStatus.PROVISIONAL) "Provisional" else "Grounded"
            rows.add(ObservatoryFeatureRow("F3710", motionNode.confidence, "Motion ($dirText)", st, 0xFF22C55E.toInt(), 0.70f, 0.34f))
        }

        val audioNode = frame.concepts.firstOrNull {
            it.conceptId == "HARMONIC_VOICE" ||
                it.conceptId == "BIO_VOCAL_CANDIDATE" ||
                it.conceptId == "HARMONIC_STRUCTURE" ||
                it.conceptId == "ACOUSTIC_SIGNAL"
        }
        val audioUnk = frame.unknowns.firstOrNull { it.normalizedId().startsWith("F441") || it.normalizedId().startsWith("441") }
        if (audioNode != null) {
            val label = when (audioNode.conceptId) {
                "HARMONIC_VOICE" -> "Bio-harmonic voice"
                "BIO_VOCAL_CANDIDATE" -> "Bio-vocal candidate"
                "HARMONIC_STRUCTURE" -> "Harmonic structure"
                else -> "Acoustic signal"
            }
            val st = if (audioNode.status == GlyphGroundingStatus.PROVISIONAL) "Provisional" else "Grounded"
            rows.add(ObservatoryFeatureRow("F4410", audioNode.confidence, label, st, 0xFF06B6D4.toInt(), 0.50f, 0.49f))
        } else if (audioUnk != null) {
            rows.add(ObservatoryFeatureRow(audioUnk.normalizedId(), audioUnk.activation, "Unresolved acoustic pattern", "Unknown", 0xFF06B6D4.toInt(), 0.50f, 0.49f))
        }

        val waterRel = frame.relations.firstOrNull { it.objectId == "WATER" && it.subjectId == "MOTION" }
        if (waterRel != null) {
            val st = if (waterRel.provisional) "Provisional" else "Grounded"
            val relLabel = "Trajectory (${waterRel.vectorTag.lowercase(Locale.US)} water)"
            rows.add(ObservatoryFeatureRow("F5901", waterRel.confidence, relLabel, st, 0xFFFB7185.toInt(), 0.44f, 0.80f))
        }

        for (unk in frame.unknowns) {
            val code = if (unk.normalizedId().startsWith("F")) unk.normalizedId() else "F${unk.normalizedId()}"
            if (rows.none { it.featureCode == code }) {
                rows.add(ObservatoryFeatureRow(code, unk.activation, "Unresolved residual pattern", "Unknown", 0xFFA855F7.toInt(), 0.74f, 0.77f))
            }
        }

        val envNode = frame.concepts.firstOrNull { it.conceptId.startsWith("TEMP_") }
        if (envNode != null) {
            val st = if (envNode.status == GlyphGroundingStatus.PROVISIONAL) "Provisional" else "Grounded"
            rows.add(ObservatoryFeatureRow("F0211", envNode.confidence, "Thermal / environment", st, 0xFF2DD4BF.toInt(), 0.52f, 0.17f))
        }

        return rows
    }

    @Synchronized
    fun recentTimelineSamples(count: Int = 10): List<ObservatoryTimelineSample> =
        timelineRing.takeLast(count.coerceIn(2, MAX_TIMELINE_STEPS))

    @Synchronized
    fun latestFrame(): GlyphstreamFrame? = frameRing.lastOrNull()

    @Synchronized
    fun frameById(id: Long): GlyphstreamFrame? = frameRing.firstOrNull { it.frameId == id }

    @Synchronized
    fun recentFrames(limit: Int = 32): List<GlyphstreamFrame> =
        frameRing.takeLast(limit.coerceIn(1, MAX_FRAME_HISTORY))

    @Synchronized
    fun recentEvents(limit: Int = 48): List<GlyphstreamTraceEvent> =
        eventRing.takeLast(limit.coerceIn(1, MAX_EVENT_LOG))

    @Synchronized
    fun totalFramesDecoded(): Long = frameSequence.get()

    @Synchronized
    fun sourceStatistics(): Map<String, Long> = LinkedHashMap(sourceCounts)

    @Synchronized
    fun findFeatureAcrossRecentFrames(rawFeatureId: String): Pair<GlyphstreamFrame, GlyphstreamFeature>? {
        val norm = rawFeatureId.removePrefix("F:").removePrefix("f:").uppercase(Locale.US)
        for (i in frameRing.indices.reversed()) {
            val f = frameRing[i]
            val match = f.unknowns.firstOrNull { it.normalizedId() == norm || "F${it.normalizedId()}" == norm }
            if (match != null) return Pair(f, match)
        }
        return null
    }

    @Synchronized
    fun clearLiveStreamBuffer() {
        eventRing.clear()
    }

    /**
     * Triggers genuine live subsystem sampling (`SanctuaryGroveSimulation` + `EngineEarBridge` + `AlpheuVisionBridge`)
     * on cold startup — zero synthetic demo seeds!
     */
    fun ensureSeededOrSampled() {
        val boot = liveBootstrapSampler
        if (boot != null && (latestFrame() == null || latestVisionPreview == null)) {
            runCatching { boot.invoke() }
        }
        val calCb = onRequestCalibrationStep
        if (calCb != null) {
            val targetFrames = if (timelineRing.isEmpty()) 4 else if (timelineRing.size < 3) 2 else 0
            for (i in 0 until targetFrames) {
                runCatching { calCb.invoke() }
            }
        }
        if (latestFrame() == null) {
            val vSource = visionCoProducer
            if (vSource != null) {
                runCatching { publishSnapshot(vSource.sampleBlocking()) }
            }
        }
    }
}
