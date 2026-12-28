package com.senvia.workspace.glyphstream

/**
 * Hardware-agnostic intermediate feature representation, pure-data Vision preview tensor,
 * and FeatureSource adapter contract (zero upstream package or Bitmap coupling).
 */
data class FeatureCandidate(
    val label: String,
    val score: Float,
)

enum class FeatureGroundingState(val badge: String) {
    GROUNDED("GROUNDED"),
    PROVISIONAL("PROVISIONAL"),
    UNRESOLVED("UNRESOLVED"),
}

data class GlyphstreamFeature(
    val featureId: String,
    val status: FeatureGroundingState,
    val activation: Float,
    val seenLayer: String,
    val candidates: List<FeatureCandidate>,
    val groundingVerdict: String,
    val actionTaken: String,
    val mappedConceptId: String? = null,
) {
    fun normalizedId(): String = featureId.removePrefix("F:").removePrefix("f:").uppercase()
    fun displayCode(): String = "F:${normalizedId()}"
}

/**
 * Pure-data analyzed frame buffer & measured 2D Sobel/DoG/Optical-Flow saliency grid published by
 * `AlpheuVisionBridge` so `SceneAndAttentionDualView` renders real analyzed pixels & real computer-vision
 * saliency without `glyphstream` importing `com.senvia.workspace.vision.*`.
 */
data class VisionFramePreviewSnapshot(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray,
    val saliencyCols: Int,
    val saliencyRows: Int,
    val saliencyGrid01: FloatArray,
    val sourceLabel: String,
    val timestampMs: Long,
)

data class FeatureSnapshot(
    val sourceId: String,
    val timestampMs: Long,
    val observations: List<SenviaObservation>,
    val preExtractedFeatures: List<GlyphstreamFeature> = emptyList(),
    val calibrationTruth: SimulatorCalibrationTruth? = null,
)

enum class UnrecognizedModality(val label: String) {
    ACOUSTIC_SOUND("NEW SOUND"),
    VISUAL_OBJECT("UNRECOGNIZED VISUAL OBJECT"),
    MULTIMODAL_FEATURE("UNRESOLVED FEATURE"),
}

data class UnrecognizedPhenomenonQuery(
    val queryId: String,
    val frameId: Long,
    val timestampMs: Long,
    val modality: UnrecognizedModality,
    val featureId: String,
    val sourceChannel: String,
    val observedCueSummary: String,
    val candidateHints: List<String>,
    val activation01: Float,
)

interface GlyphstreamFeatureSource {
    val sourceId: String
    suspend fun sample(): FeatureSnapshot = sampleBlocking()
    fun sampleBlocking(): FeatureSnapshot
}

/**
 * Pure-data snapshot of Sentia's internal AI model cognitive state (zero upward `webui` coupling).
 */
data class AiModelCognitiveState(
    val phase: String = "IDLE",
    val providerLabel: String = "Standby",
    val modelId: String = "",
    val intentCategory: String = "DIALOGUE",
    val preDispatchRoute: String = "",
    val promptTokensEst: Int = 0,
    val responseTokensEst: Int = 0,
    val thinkingTokensEst: Int = 0,
    val contextBudgetTokens: Int = 2048,
    val contextUtilization01: Float = 0.0f,
    val ragAxiomHits: Int = 0,
    val ragTopAxiomSummary: String = "",
    val tokensPerSec: Float = 0.0f,
    val ttftMs: Long = 0L,
    val totalLatencyMs: Long = 0L,
    val confidence01: Float = 0.0f,
    val lexicalEntropy01: Float = 0.0f,
    val thinkingRatio01: Float = 0.0f,
    val activeToolOrGate: String = "CAB-01 NOMINAL",
    val latestThoughtPreview: String = "",
    val latestOutputPreview: String = "",
    val transportError: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)
