package com.senvia.workspace.glyphstream

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * GD1.5 Semantic Evidence Ledger:
 * Structured, non-mutating audit record linking every decoded relationship and cross-modal
 * inference back to its contributing direct observations, timestamps, sources, compatibilities,
 * attribution rationale, and any detected contradiction references.
 */
enum class EvidenceDerivationKind(val badge: String) {
    DIRECT_OBSERVATION("DIRECT_OBSERVATION"),
    DERIVED_INFERENCE("DERIVED_INFERENCE"),
}

data class AcousticConflictRecord(
    val leftObservationId: String,
    val rightObservationId: String,
    val leftSource: String,
    val rightSource: String,
    val leftFreqHz: Int,
    val rightFreqHz: Int,
    val leftClass: String,
    val rightClass: String,
    val skewMs: Long,
    val summary: String,
)

data class GlyphstreamEvidenceRecord(
    val frameId: Long,
    val relationshipId: String,
    val subjectInstanceId: String,
    val predicateId: String,
    val objectInstanceId: String,
    val derivationKind: EvidenceDerivationKind,
    val contributingObservationIds: List<String>,
    val observationTimestamps: List<Long>,
    val sourceIdentities: List<String>,
    val rawConfidences: List<Float>,
    val derivedConfidence: Float,
    val temporalCompatibility: Float?,
    val spatialCompatibility: Float?,
    val groundingStatus: GlyphGroundingStatus,
    val attributionRationale: String,
    val contradictionRefs: List<String> = emptyList(),
)

data class GlyphstreamEvidenceLedger(
    val frameId: Long,
    val decoderVersion: String,
    val records: List<GlyphstreamEvidenceRecord>,
    val acousticConflicts: List<AcousticConflictRecord> = emptyList(),
    val rejectedObservations: List<String> = emptyList(),
) {
    fun findForRelation(rel: GlyphstreamRelation): GlyphstreamEvidenceRecord? =
        records.firstOrNull {
            it.subjectInstanceId == rel.subjectInstanceId &&
                it.predicateId == rel.predicateId &&
                it.objectInstanceId == rel.objectInstanceId
        }

    fun crossModalRecords(): List<GlyphstreamEvidenceRecord> =
        records.filter { it.derivationKind == EvidenceDerivationKind.DERIVED_INFERENCE }

    fun exportAuditLines(): List<String> {
        val out = ArrayList<String>(records.size + acousticConflicts.size + 4)
        out.add("EVIDENCE_LEDGER frame=#$frameId decoder=$decoderVersion records=${records.size} conflicts=${acousticConflicts.size} rejected=${rejectedObservations.size}")
        for (rec in records) {
            val obsTxt = rec.contributingObservationIds.joinToString(",")
            val tsTxt = rec.observationTimestamps.joinToString(",")
            val srcTxt = rec.sourceIdentities.joinToString(",")
            val rawTxt = rec.rawConfidences.joinToString(",") { String.format(Locale.US, "%.3f", it) }
            val tFit = rec.temporalCompatibility?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            val sFit = rec.spatialCompatibility?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            val cRefs = if (rec.contradictionRefs.isEmpty()) "none" else rec.contradictionRefs.joinToString(",")
            out.add(
                String.format(
                    Locale.US,
                    "  [%s] %s (%s %s -> %s) obs=[%s] ts=[%s] src=[%s] raw=[%s] derived=%.3f tFit=%s sFit=%s status=%s rationale=%s contradictions=[%s]",
                    rec.derivationKind.badge,
                    rec.relationshipId,
                    rec.subjectInstanceId,
                    rec.predicateId,
                    rec.objectInstanceId,
                    obsTxt,
                    tsTxt,
                    srcTxt,
                    rawTxt,
                    rec.derivedConfidence,
                    tFit,
                    sFit,
                    rec.groundingStatus.badge,
                    rec.attributionRationale,
                    cRefs,
                )
            )
        }
        for (cf in acousticConflicts) {
            out.add("  [ACOUSTIC_CONFLICT] ${cf.leftObservationId} vs ${cf.rightObservationId}: ${cf.summary}")
        }
        for (rej in rejectedObservations) {
            out.add("  [REJECTED_OBS] $rej")
        }
        return out
    }

    fun exportAuditReport(): String = exportAuditLines().joinToString("\n")

    companion object {
        private fun sanitizeToken(raw: String): String =
            raw.replace("|", "/").replace("\n", " ").replace(";", ",")

        fun toGs1WireLine(rec: GlyphstreamEvidenceRecord): String {
            val obsJoined = rec.contributingObservationIds.joinToString(",") { sanitizeToken(it) }
            val tsJoined = rec.observationTimestamps.joinToString(",") { it.toString() }
            val srcJoined = rec.sourceIdentities.joinToString(",") { sanitizeToken(it) }
            val rawJoined = rec.rawConfidences.joinToString(",") { String.format(Locale.US, "%.4f", it) }
            val tFitStr = rec.temporalCompatibility?.let { String.format(Locale.US, "%.4f", it) } ?: "NA"
            val sFitStr = rec.spatialCompatibility?.let { String.format(Locale.US, "%.4f", it) } ?: "NA"
            val contrJoined = rec.contradictionRefs.joinToString(",") { sanitizeToken(it) }
            return String.format(
                Locale.US,
                "EVIDENCE|%s|%s|%s|%s|%s|%s|%s|%s|%s|%.4f|%s|%s|%s|%s|%s",
                sanitizeToken(rec.relationshipId),
                sanitizeToken(rec.subjectInstanceId),
                sanitizeToken(rec.predicateId),
                sanitizeToken(rec.objectInstanceId),
                rec.derivationKind.name,
                obsJoined,
                tsJoined,
                srcJoined,
                rawJoined,
                rec.derivedConfidence,
                tFitStr,
                sFitStr,
                rec.groundingStatus.name,
                sanitizeToken(rec.attributionRationale),
                contrJoined,
            )
        }

        fun fromGs1WireLine(frameId: Long, ln: String): GlyphstreamEvidenceRecord? {
            if (!ln.startsWith("EVIDENCE|")) return null
            val parts = ln.split("|")
            if (parts.size < 16) return null
            val deriv = runCatching { EvidenceDerivationKind.valueOf(parts[5]) }.getOrDefault(EvidenceDerivationKind.DERIVED_INFERENCE)
            val obsIds = if (parts[6].isBlank()) emptyList() else parts[6].split(",")
            val obsTs = if (parts[7].isBlank()) emptyList() else parts[7].split(",").mapNotNull { it.toLongOrNull() }
            val srcs = if (parts[8].isBlank()) emptyList() else parts[8].split(",")
            val rawConfs = if (parts[9].isBlank()) emptyList() else parts[9].split(",").mapNotNull { it.toFloatOrNull() }
            val derivedConf = parts[10].toFloatOrNull() ?: return null
            val tFit = if (parts[11] == "NA") null else parts[11].toFloatOrNull()
            val sFit = if (parts[12] == "NA") null else parts[12].toFloatOrNull()
            val gStatus = runCatching { GlyphGroundingStatus.valueOf(parts[13]) }.getOrDefault(GlyphGroundingStatus.PROVISIONAL)
            val contr = if (parts[15].isBlank()) emptyList() else parts[15].split(",")
            return GlyphstreamEvidenceRecord(
                frameId = frameId,
                relationshipId = parts[1],
                subjectInstanceId = parts[2],
                predicateId = parts[3],
                objectInstanceId = parts[4],
                derivationKind = deriv,
                contributingObservationIds = obsIds,
                observationTimestamps = obsTs,
                sourceIdentities = srcs,
                rawConfidences = rawConfs,
                derivedConfidence = derivedConf,
                temporalCompatibility = tFit,
                spatialCompatibility = sFit,
                groundingStatus = gStatus,
                attributionRationale = parts[14],
                contradictionRefs = contr,
            )
        }
    }
}

// =================================================================================================
// SenviaOS Glyphstream Explorer v0.1 (GE1-GE7 Epistemic Investigation Loop & External Research)
// =================================================================================================

enum class ExplorerInvestigationStage(val stepNum: Int, val title: String) {
    OBSERVE(1, "Observe"),
    HYPOTHESIZE(2, "Hypothesize"),
    RESEARCH(3, "Research"),
    TEST(4, "Test"),
    EVALUATE(5, "Evaluate"),
    REMEMBER(6, "Remember"),
}

enum class ExplorerAgreementStatus(val label: String) {
    AGREEMENT("AGREEMENT"),
    PARTIAL_DIVERGENCE("PARTIAL DIVERGENCE"),
    CONTRADICTION_DIRECT_WINS("CONTRADICTION (DIRECT OBSERVATION PRESERVED)"),
    INSUFFICIENT_EXTERNAL_DATA("INSUFFICIENT EXTERNAL DATA"),
}

data class ExplorerHypothesis(
    val id: String,
    val statement: String,
    val priorConfidence: Float,
    val supportingFeatures: List<String>,
    val testablePrediction: String,
)

data class ExplorerEvidenceItem(
    val sourceId: String,
    val sourceKind: String, // DIRECT_CAMERA, NOAA_STATION_OBS, NOAA_FORECAST_MODEL, NOAA_ALERT, NOAA_OFFLINE_CACHE, DEVICE_SENSOR, LOCAL_AXIOM
    val claim: String,
    val metrics: Map<String, String>,
    val reliability01: Float,
    val timestampMs: Long,
    val isDirectObservation: Boolean,
)

data class DirectCameraWeatherObservation(
    val hasVisionFrame: Boolean,
    val sourceLabel: String,
    val upperSkyMeanLuma01: Float,
    val skyBlueExcess01: Float,
    val skyOvercastDesat01: Float,
    val horizonHazeContrastLoss01: Float,
    val edgeContrast01: Float,
    val predictedVisualCondition: String,
    val confidence01: Float,
    val summary: String,
)

data class ExplorerCorrelationOutcome(
    val agreementStatus: ExplorerAgreementStatus,
    val agreementScore01: Float,
    val directObservationSummary: String,
    val externalResearchSummary: String,
    val discrepancies: List<String>,
    val conclusion: String,
    val preserveDirectDiscrepancyNote: String,
)

data class ExplorerCuriosityCandidate(
    val questionId: String,
    val question: String,
    val uncertainty01: Float,
    val relevance01: Float,
    val expectedInfoGain01: Float,
    val priority01: Float,
    val rationale: String,
)

data class ExplorerInvestigationRecord(
    val investigationId: String,
    val timestampUtcIso: String,
    val question: String,
    val latDeg: Double,
    val lonDeg: Double,
    val curiosityPriority01: Float,
    val stagesCompleted: List<ExplorerInvestigationStage>,
    val directObservation: DirectCameraWeatherObservation,
    val hypotheses: List<ExplorerHypothesis>,
    val evidenceItems: List<ExplorerEvidenceItem>,
    val outcome: ExplorerCorrelationOutcome,
    val updatedConceptPriors: Map<String, Float>,
)

/**
 * GE2 Modular Knowledge Provider boundary.
 */
interface GlyphstreamKnowledgeProvider {
    val providerId: String
    val displayName: String
    fun query(topic: String, contextParams: Map<String, String>): List<ExplorerEvidenceItem>
}

/**
 * GE2a Real NOAA / National Weather Service API Knowledge Provider (`api.weather.gov`).
 * Strictly distinguishes station measurements from forecast models, caches last valid JSON on disk,
 * and explicitly reports offline status without ever fabricating verified observations.
 */
class NoaaNwsWeatherKnowledgeProvider : GlyphstreamKnowledgeProvider {
    override val providerId: String = "noaa_nws_api"
    override val displayName: String = "NOAA / National Weather Service (api.weather.gov)"

    private fun httpGetJson(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4500
            readTimeout = 4500
            setRequestProperty("User-Agent", "SenviaOS-GlyphstreamExplorer/0.1 (local-steward)")
            setRequestProperty("Accept", "application/geo+json, application/json")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use { br -> br.readText() } }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("HTTP $code from NOAA")
            body
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun cacheFile(): File? {
        val dir = GlyphstreamBus.explorerFilesDirSupplier?.invoke() ?: return null
        return File(dir, "glyphstream_noaa_cache_v1.json")
    }

    override fun query(topic: String, contextParams: Map<String, String>): List<ExplorerEvidenceItem> {
        val lat = contextParams["lat"]?.toDoubleOrNull() ?: 47.6062
        val lon = contextParams["lon"]?.toDoubleOrNull() ?: -122.3321
        val nowMs = System.currentTimeMillis()
        val latStr = String.format(Locale.US, "%.4f", lat)
        val lonStr = String.format(Locale.US, "%.4f", lon)
        val out = ArrayList<ExplorerEvidenceItem>(4)

        try {
            val pointsRaw = httpGetJson("https://api.weather.gov/points/$latStr,$lonStr")
            val pointsProps = JSONObject(pointsRaw).optJSONObject("properties") ?: JSONObject()
            val stationsUrl = pointsProps.optString("observationStations", "")
            val forecastUrl = pointsProps.optString("forecastHourly", pointsProps.optString("forecast", ""))

            var stationId = "Unknown"
            var stationDesc = ""
            var tempC = Double.NaN
            var rhPct = Double.NaN
            var windKmh = Double.NaN
            var cloudCoverStr = ""
            if (stationsUrl.isNotBlank()) {
                runCatching {
                    val stJson = JSONObject(httpGetJson(stationsUrl))
                    val firstFeat = stJson.optJSONArray("features")?.optJSONObject(0)
                    val firstUrl = firstFeat?.optString("id", "").orEmpty()
                    val stProps = firstFeat?.optJSONObject("properties")
                    stationId = stProps?.optString("stationIdentifier", stationId).orEmpty().ifBlank { stationId }
                    if (firstUrl.isNotBlank()) {
                        val obsRaw = httpGetJson("$firstUrl/observations/latest")
                        val obsProps = JSONObject(obsRaw).optJSONObject("properties") ?: JSONObject()
                        stationDesc = obsProps.optString("textDescription", "").trim()
                        tempC = obsProps.optJSONObject("temperature")?.optDouble("value", Double.NaN) ?: Double.NaN
                        rhPct = obsProps.optJSONObject("relativeHumidity")?.optDouble("value", Double.NaN) ?: Double.NaN
                        windKmh = obsProps.optJSONObject("windSpeed")?.optDouble("value", Double.NaN) ?: Double.NaN
                        val layers = obsProps.optJSONArray("cloudLayers")
                        if (layers != null && layers.length() > 0) {
                            cloudCoverStr = (0 until layers.length()).joinToString(",") { idx ->
                                layers.optJSONObject(idx)?.optString("amount", "").orEmpty()
                            }.trim(',')
                        }
                    }
                }
            }

            if (stationDesc.isNotBlank() || !tempC.isNaN()) {
                val metrics = linkedMapOf(
                    "station" to stationId,
                    "description" to stationDesc.ifBlank { "Reported" },
                    "tempC" to if (tempC.isNaN()) "NA" else String.format(Locale.US, "%.1f", tempC),
                    "rhPct" to if (rhPct.isNaN()) "NA" else String.format(Locale.US, "%.0f", rhPct),
                    "windKmh" to if (windKmh.isNaN()) "NA" else String.format(Locale.US, "%.1f", windKmh),
                    "cloudLayers" to cloudCoverStr.ifBlank { "NA" },
                )
                out.add(
                    ExplorerEvidenceItem(
                        sourceId = "noaa:station:$stationId",
                        sourceKind = "NOAA_STATION_OBS",
                        claim = "Station $stationId measured '${stationDesc.ifBlank { "sky/temp telemetry" }}' (${metrics["tempC"]}°C, RH ${metrics["rhPct"]}%, clouds=${metrics["cloudLayers"]})",
                        metrics = metrics,
                        reliability01 = 0.78f,
                        timestampMs = nowMs,
                        isDirectObservation = false,
                    )
                )
            }

            if (forecastUrl.isNotBlank()) {
                runCatching {
                    val fcJson = JSONObject(httpGetJson(forecastUrl))
                    val p0 = fcJson.optJSONObject("properties")?.optJSONArray("periods")?.optJSONObject(0)
                    if (p0 != null) {
                        val shortFc = p0.optString("shortForecast", "").trim()
                        val tempF = p0.optInt("temperature", Int.MIN_VALUE)
                        val tUnit = p0.optString("temperatureUnit", "F")
                        val pop = p0.optJSONObject("probabilityOfPrecipitation")?.optInt("value", -1) ?: -1
                        val fcMetrics = linkedMapOf(
                            "shortForecast" to shortFc,
                            "temp" to if (tempF == Int.MIN_VALUE) "NA" else "$tempF$tUnit",
                            "precipProbPct" to if (pop < 0) "NA" else "$pop%",
                        )
                        out.add(
                            ExplorerEvidenceItem(
                                sourceId = "noaa:forecast:$latStr,$lonStr",
                                sourceKind = "NOAA_FORECAST_MODEL",
                                claim = "NWS forecast period: '$shortFc' (${fcMetrics["temp"]}, precip ${fcMetrics["precipProbPct"]})",
                                metrics = fcMetrics,
                                reliability01 = 0.60f,
                                timestampMs = nowMs,
                                isDirectObservation = false,
                            )
                        )
                    }
                }
            }

            runCatching {
                val alJson = JSONObject(httpGetJson("https://api.weather.gov/alerts/active?point=$latStr,$lonStr"))
                val feats = alJson.optJSONArray("features")
                if (feats != null && feats.length() > 0) {
                    val head = feats.optJSONObject(0)?.optJSONObject("properties")?.optString("headline", "Active Weather Advisory").orEmpty()
                    out.add(
                        ExplorerEvidenceItem(
                            sourceId = "noaa:alerts:$latStr,$lonStr",
                            sourceKind = "NOAA_ALERT",
                            claim = "Active NWS Alert (${feats.length()}): $head",
                            metrics = mapOf("alertCount" to feats.length().toString(), "headline" to head),
                            reliability01 = 0.82f,
                            timestampMs = nowMs,
                            isDirectObservation = false,
                        )
                    )
                }
            }

            if (out.isNotEmpty()) {
                runCatching {
                    val cacheObj = JSONObject().apply {
                        put("savedAtMs", nowMs)
                        put("lat", latStr)
                        put("lon", lonStr)
                        val arr = JSONArray()
                        for (ev in out) {
                            arr.put(JSONObject().apply {
                                put("sourceId", ev.sourceId)
                                put("sourceKind", ev.sourceKind)
                                put("claim", ev.claim)
                                put("metrics", JSONObject(ev.metrics))
                            })
                        }
                        put("items", arr)
                    }
                    cacheFile()?.writeText(cacheObj.toString())
                }
            }
        } catch (t: Throwable) {
            val cached = runCatching {
                val cf = cacheFile() ?: return@runCatching null
                if (!cf.isFile) return@runCatching null
                JSONObject(cf.readText())
            }.getOrNull()
            if (cached != null) {
                val savedMs = cached.optLong("savedAtMs", 0L)
                val ageMin = ((nowMs - savedMs).coerceAtLeast(0L) / 60000L)
                val arr = cached.optJSONArray("items")
                if (arr != null && arr.length() > 0) {
                    val first = arr.getJSONObject(0)
                    val mObj = first.optJSONObject("metrics") ?: JSONObject()
                    val mMap = linkedMapOf<String, String>()
                    val keys = mObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        mMap[k] = mObj.optString(k, "")
                    }
                    mMap["cacheAgeMin"] = ageMin.toString()
                    out.add(
                        ExplorerEvidenceItem(
                            sourceId = first.optString("sourceId", "noaa:cache"),
                            sourceKind = "NOAA_OFFLINE_CACHE",
                            claim = "[OFFLINE CACHE ${ageMin}m old] ${first.optString("claim")}",
                            metrics = mMap,
                            reliability01 = 0.42f,
                            timestampMs = savedMs,
                            isDirectObservation = false,
                        )
                    )
                }
            } else {
                out.add(
                    ExplorerEvidenceItem(
                        sourceId = "noaa:unavailable",
                        sourceKind = "NOAA_UNAVAILABLE_OFFLINE",
                        claim = "NOAA NWS API unavailable offline (${t.javaClass.simpleName}: ${t.message ?: "network unreachable"}); direct observation remains authoritative.",
                        metrics = mapOf("status" to "OFFLINE_UNAVAILABLE", "coords" to "$latStr,$lonStr"),
                        reliability01 = 0f,
                        timestampMs = nowMs,
                        isDirectObservation = false,
                    )
                )
            }
        }
        return out
    }
}

/**
 * GE2b Device Sensor & Live Multi-Modal Telemetry Provider.
 */
class DeviceAmbientSensorKnowledgeProvider : GlyphstreamKnowledgeProvider {
    override val providerId: String = "device_sensors_and_frame"
    override val displayName: String = "Device Sensors & Glyphstream Frame"

    override fun query(topic: String, contextParams: Map<String, String>): List<ExplorerEvidenceItem> {
        val nowMs = System.currentTimeMillis()
        val items = ArrayList<ExplorerEvidenceItem>(2)
        val sensorMap = runCatching { GlyphstreamBus.explorerAmbientSensorSupplier?.invoke() }.getOrNull().orEmpty()
        if (sensorMap.isNotEmpty()) {
            val formatted = sensorMap.entries.associate { it.key to String.format(Locale.US, "%.2f", it.value) }
            items.add(
                ExplorerEvidenceItem(
                    sourceId = "sensor:ambient",
                    sourceKind = "DEVICE_SENSOR",
                    claim = "On-device telemetry: " + formatted.entries.joinToString(", ") { "${it.key}=${it.value}" },
                    metrics = formatted,
                    reliability01 = 0.85f,
                    timestampMs = nowMs,
                    isDirectObservation = true,
                )
            )
        }
        val frame = GlyphstreamBus.latestFrame()
        if (frame != null) {
            val topConcepts = frame.concepts.sortedByDescending { it.confidence }.take(3)
                .joinToString(", ") { "${it.conceptId}(${(it.confidence * 100f).roundToInt()}%)" }
            if (topConcepts.isNotBlank()) {
                items.add(
                    ExplorerEvidenceItem(
                        sourceId = "glyphstream:frame:${frame.frameId}",
                        sourceKind = "GLYPHSTREAM_CONCEPTS",
                        claim = "Active frame #${frame.frameId} grounded concepts: $topConcepts",
                        metrics = mapOf("frameId" to frame.frameId.toString(), "sources" to frame.sources.joinToString("+")),
                        reliability01 = 0.72f,
                        timestampMs = frame.timestampMs,
                        isDirectObservation = true,
                    )
                )
            }
        }
        return items
    }
}

/**
 * GE2c Local SenviaOS Axioms Knowledge Provider (first-principles sky/fog/precipitation physics).
 */
class LocalAxiomKnowledgeProvider : GlyphstreamKnowledgeProvider {
    override val providerId: String = "local_grove_axioms"
    override val displayName: String = "Local Physical & Atmospheric Axioms"

    override fun query(topic: String, contextParams: Map<String, String>): List<ExplorerEvidenceItem> {
        val q = contextParams["axiomQuery"] ?: "fog cloud scattering dew rain"
        val axioms = runCatching { GlyphstreamBus.explorerLocalAxiomQueryHook?.invoke(q) }.getOrNull().orEmpty()
        val nowMs = System.currentTimeMillis()
        val fallbackAxioms = if (axioms.isNotEmpty()) {
            axioms
        } else {
            listOf(
                "Rayleigh Scattering (clear sky): I_scat ~ lambda^-4 -> high blue/red upper-sky ratio.",
                "Mie Droplet Scattering (overcast/fog): I_scat ~ r^2, spectral-neutral white-grey desaturation + Koschmieder contrast decay.",
            )
        }
        return fallbackAxioms.take(3).mapIndexed { idx, line ->
            ExplorerEvidenceItem(
                sourceId = "axiom:atmo:$idx",
                sourceKind = "LOCAL_AXIOM",
                claim = line,
                metrics = mapOf("query" to q),
                reliability01 = 0.90f,
                timestampMs = nowMs,
                isDirectObservation = false,
            )
        }
    }
}

/**
 * GE3 Correlator comparing direct visual camera metrics against external NOAA station & forecast claims.
 * Epistemic Rule: External reports NEVER override contradictory direct camera evidence; discrepancies are preserved.
 */
object GlyphstreamWeatherEvidenceCorrelator {

    fun extractDirectCameraWeather(preview: VisionFramePreviewSnapshot?): DirectCameraWeatherObservation {
        if (preview == null || preview.width <= 4 || preview.height <= 4 || preview.argbPixels.isEmpty()) {
            return DirectCameraWeatherObservation(
                hasVisionFrame = false,
                sourceLabel = "No Vision Frame",
                upperSkyMeanLuma01 = 0f,
                skyBlueExcess01 = 0f,
                skyOvercastDesat01 = 0f,
                horizonHazeContrastLoss01 = 0f,
                edgeContrast01 = 0f,
                predictedVisualCondition = "NO_CAMERA_FRAME",
                confidence01 = 0.15f,
                summary = "No live camera/scene frame buffered yet; visual condition undetermined.",
            )
        }

        val w = preview.width
        val h = preview.height
        val px = preview.argbPixels
        val skyRows = (h * 0.42f).toInt().coerceIn(2, h)
        var sumLuma = 0f
        var sumBlueExcess = 0f
        var desatGreyCount = 0
        var sampleCount = 0
        val step = max(1, (w * skyRows) / 1600)

        var idx = 0
        while (idx < w * skyRows && idx < px.size) {
            val c = px[idx]
            val r = Color.red(c) / 255f
            val g = Color.green(c) / 255f
            val b = Color.blue(c) / 255f
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            val blueExcess = (b - max(r, g)).coerceAtLeast(0f)
            val chromaSpan = max(r, max(g, b)) - min(r, min(g, b))
            sumLuma += luma
            sumBlueExcess += blueExcess
            if (chromaSpan < 0.13f && luma in 0.22f..0.88f) desatGreyCount++
            sampleCount++
            idx += step
        }

        val n = sampleCount.coerceAtLeast(1)
        val meanLuma = (sumLuma / n).coerceIn(0f, 1f)
        val meanBlue = (sumBlueExcess / n).coerceIn(0f, 1f)
        val overcastDesat = (desatGreyCount.toFloat() / n).coerceIn(0f, 1f)

        val sal = preview.saliencyGrid01
        val meanSal = if (sal.isNotEmpty()) (sal.sum() / sal.size).coerceIn(0f, 1f) else 0.35f
        val hazeContrastLoss = (1f - (meanSal * 1.8f)).coerceIn(0f, 1f)

        val (cond, conf) = when {
            meanBlue >= 0.09f && meanLuma >= 0.32f && overcastDesat < 0.45f ->
                "CLEAR_OR_PARTLY_SUNNY" to (0.66f + meanBlue * 1.2f).coerceIn(0.60f, 0.94f)
            meanLuma < 0.26f && overcastDesat >= 0.38f ->
                "DARK_STORM_OR_DUSK_OVERCAST" to (0.62f + (0.3f - meanLuma)).coerceIn(0.55f, 0.90f)
            overcastDesat >= 0.56f && hazeContrastLoss >= 0.55f ->
                "FOG_MIST_OR_HEAVY_OVERCAST" to (0.64f + overcastDesat * 0.28f).coerceIn(0.58f, 0.92f)
            overcastDesat >= 0.48f ->
                "CLOUDY_OVERCAST" to (0.60f + overcastDesat * 0.3f).coerceIn(0.56f, 0.88f)
            else ->
                "MIXED_SKY_LIGHT" to 0.52f
        }
        val summary = String.format(
            Locale.US,
            "%s [src=%s • luma=%.0f%%, blueExcess=%.0f%%, greyOvercast=%.0f%%, contrast=%.0f%%]",
            cond,
            preview.sourceLabel,
            meanLuma * 100f,
            meanBlue * 100f,
            overcastDesat * 100f,
            meanSal * 100f,
        )
        return DirectCameraWeatherObservation(
            hasVisionFrame = true,
            sourceLabel = preview.sourceLabel,
            upperSkyMeanLuma01 = meanLuma,
            skyBlueExcess01 = meanBlue,
            skyOvercastDesat01 = overcastDesat,
            horizonHazeContrastLoss01 = hazeContrastLoss,
            edgeContrast01 = meanSal,
            predictedVisualCondition = cond,
            confidence01 = conf,
            summary = summary,
        )
    }

    private fun classifyWeatherTextBucket(rawText: String): String {
        val t = rawText.lowercase(Locale.US)
        return when {
            t.contains("thunder") || t.contains("storm") || t.contains("heavy rain") -> "STORM_RAIN"
            t.contains("rain") || t.contains("shower") || t.contains("drizzle") -> "PRECIP_RAIN"
            t.contains("snow") || t.contains("sleet") || t.contains("flurr") -> "PRECIP_SNOW"
            t.contains("fog") || t.contains("mist") || t.contains("haze") -> "FOG_HAZE"
            t.contains("overcast") || t.contains("mostly cloudy") || t.contains("cloudy") -> "CLOUDY_OVERCAST"
            t.contains("partly") || t.contains("mostly sunny") || t.contains("few clouds") -> "PARTLY_CLOUDY"
            t.contains("clear") || t.contains("sunny") || t.contains("fair") -> "CLEAR_SUNNY"
            else -> "UNKNOWN"
        }
    }

    fun correlate(
        direct: DirectCameraWeatherObservation,
        evidence: List<ExplorerEvidenceItem>,
    ): ExplorerCorrelationOutcome {
        val stationItem = evidence.firstOrNull { it.sourceKind == "NOAA_STATION_OBS" }
        val forecastItem = evidence.firstOrNull { it.sourceKind == "NOAA_FORECAST_MODEL" }
        val cacheItem = evidence.firstOrNull { it.sourceKind == "NOAA_OFFLINE_CACHE" }
        val externalPrimary = stationItem ?: forecastItem ?: cacheItem

        if (externalPrimary == null || externalPrimary.sourceKind == "NOAA_UNAVAILABLE_OFFLINE") {
            return ExplorerCorrelationOutcome(
                agreementStatus = ExplorerAgreementStatus.INSUFFICIENT_EXTERNAL_DATA,
                agreementScore01 = 0f,
                directObservationSummary = direct.summary,
                externalResearchSummary = externalPrimary?.claim ?: "No external weather data available.",
                discrepancies = listOf("External NOAA station/forecast unreachable offline."),
                conclusion = "Direct camera state: ${direct.predictedVisualCondition}. External verification pending connectivity.",
                preserveDirectDiscrepancyNote = "Direct camera observation preserved as primary local measurement without external fabrication.",
            )
        }

        val extDesc = externalPrimary.metrics["description"]
            ?: externalPrimary.metrics["shortForecast"]
            ?: externalPrimary.claim
        val extBucket = classifyWeatherTextBucket(extDesc)
        val camCond = direct.predictedVisualCondition

        if (!direct.hasVisionFrame || camCond == "NO_CAMERA_FRAME") {
            return ExplorerCorrelationOutcome(
                agreementStatus = ExplorerAgreementStatus.INSUFFICIENT_EXTERNAL_DATA,
                agreementScore01 = 0.25f,
                directObservationSummary = direct.summary,
                externalResearchSummary = externalPrimary.claim,
                discrepancies = listOf("No camera frame captured yet to cross-check external station report."),
                conclusion = "NOAA reports $extBucket ($extDesc); capture a visual frame to test agreement.",
                preserveDirectDiscrepancyNote = "Awaiting direct visual observation; external claim unverified against camera.",
            )
        }

        val camClear = camCond == "CLEAR_OR_PARTLY_SUNNY"
        val camOvercast = camCond == "CLOUDY_OVERCAST" || camCond == "FOG_MIST_OR_HEAVY_OVERCAST" || camCond == "DARK_STORM_OR_DUSK_OVERCAST"
        val extClear = extBucket == "CLEAR_SUNNY"
        val extCloudyOrPrecip = extBucket in setOf("CLOUDY_OVERCAST", "FOG_HAZE", "PRECIP_RAIN", "STORM_RAIN", "PRECIP_SNOW")

        val discrepancies = ArrayList<String>(3)
        if (stationItem != null && forecastItem != null) {
            val stB = classifyWeatherTextBucket(stationItem.metrics["description"].orEmpty())
            val fcB = classifyWeatherTextBucket(forecastItem.metrics["shortForecast"].orEmpty())
            if (stB != "UNKNOWN" && fcB != "UNKNOWN" && stB != fcB) {
                discrepancies.add("NWS station ($stB) differs from hourly forecast model ($fcB).")
            }
        }

        val (status, score, conclusion) = when {
            (camClear && extClear) || (camOvercast && extCloudyOrPrecip) ||
                (camCond == "MIXED_SKY_LIGHT" && extBucket == "PARTLY_CLOUDY") ||
                (camClear && extBucket == "PARTLY_CLOUDY") -> {
                val base = if (camClear && extClear || (camCond == "CLOUDY_OVERCAST" && extBucket == "CLOUDY_OVERCAST")) 0.88f else 0.74f
                Triple(
                    ExplorerAgreementStatus.AGREEMENT,
                    base,
                    "Camera observation ($camCond) agrees with NOAA ($extBucket: '$extDesc').",
                )
            }
            camOvercast && extClear -> {
                discrepancies.add("Camera measures overcast/dim sky (${(direct.skyOvercastDesat01 * 100f).roundToInt()}% grey-cloud), contradicting NOAA '$extDesc'.")
                Triple(
                    ExplorerAgreementStatus.CONTRADICTION_DIRECT_WINS,
                    0.22f,
                    "Contradiction detected: camera sees $camCond while NOAA reports $extDesc. Local camera observation retained.",
                )
            }
            camClear && extCloudyOrPrecip -> {
                discrepancies.add("Camera measures clear blue sky (blueExcess=${(direct.skyBlueExcess01 * 100f).roundToInt()}%), contradicting NOAA '$extDesc'.")
                Triple(
                    ExplorerAgreementStatus.CONTRADICTION_DIRECT_WINS,
                    0.24f,
                    "Contradiction detected: camera sees clear sky while NOAA reports $extDesc. Local microclimate preserved.",
                )
            }
            else -> {
                discrepancies.add("Partial divergence between camera ($camCond) and NOAA '$extDesc'.")
                Triple(
                    ExplorerAgreementStatus.PARTIAL_DIVERGENCE,
                    0.52f,
                    "Partial alignment: camera=$camCond vs NOAA='$extDesc'.",
                )
            }
        }

        val note = if (discrepancies.isEmpty()) {
            "Direct camera observation and external station telemetry corroborate without conflict."
        } else {
            "EPISTEMIC RULE ACTIVE: External NOAA station/forecast claims NEVER overwrite direct camera measurements; discrepancies logged for steward review."
        }
        return ExplorerCorrelationOutcome(
            agreementStatus = status,
            agreementScore01 = score,
            directObservationSummary = direct.summary,
            externalResearchSummary = externalPrimary.claim,
            discrepancies = discrepancies,
            conclusion = conclusion,
            preserveDirectDiscrepancyNote = note,
        )
    }
}

/**
 * GE4 & GE5 Persistent Experience Memory Ledger (`glyphstream_explorer_ledger.jsonl`) & Concept Priors.
 */
object GlyphstreamExperienceRepository {
    private val lock = Any()
    private val historyRing = ArrayList<ExplorerInvestigationRecord>(64)
    private val conceptPriors = LinkedHashMap<String, Float>()
    @Volatile private var hydratedFromDisk = false

    private fun ledgerFile(): File? {
        val dir = GlyphstreamBus.explorerFilesDirSupplier?.invoke() ?: return null
        return File(dir, "glyphstream_explorer_ledger.jsonl")
    }

    private fun ensureHydratedLocked() {
        if (hydratedFromDisk) return
        hydratedFromDisk = true
        val f = ledgerFile() ?: return
        if (!f.isFile) return
        runCatching {
            val lines = f.readLines().takeLast(24)
            for (ln in lines) {
                if (ln.isBlank()) continue
                val j = JSONObject(ln)
                val priorsObj = j.optJSONObject("updatedConceptPriors")
                if (priorsObj != null) {
                    val keys = priorsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        conceptPriors[k] = priorsObj.optDouble(k, 0.5).toFloat().coerceIn(0.05f, 0.99f)
                    }
                }
            }
        }
    }

    fun recordInvestigation(recordWithoutUpdatedPriors: ExplorerInvestigationRecord): ExplorerInvestigationRecord {
        synchronized(lock) {
            ensureHydratedLocked()
            val camKey = "CAMERA:${recordWithoutUpdatedPriors.directObservation.predictedVisualCondition}"
            val agreeKey = "CORR:${recordWithoutUpdatedPriors.outcome.agreementStatus.name}"
            val prevCam = conceptPriors[camKey] ?: 0.50f
            val targetCam = if (recordWithoutUpdatedPriors.outcome.agreementStatus == ExplorerAgreementStatus.AGREEMENT) 0.90f else 0.35f
            conceptPriors[camKey] = (prevCam * 0.72f + targetCam * 0.28f).coerceIn(0.05f, 0.99f)
            conceptPriors[agreeKey] = ((conceptPriors[agreeKey] ?: 0.5f) * 0.70f + recordWithoutUpdatedPriors.outcome.agreementScore01 * 0.30f).coerceIn(0.05f, 0.99f)

            val updated = recordWithoutUpdatedPriors.copy(updatedConceptPriors = LinkedHashMap(conceptPriors))
            historyRing.add(updated)
            while (historyRing.size > 64) historyRing.removeAt(0)

            runCatching {
                val f = ledgerFile() ?: return@runCatching
                val j = JSONObject().apply {
                    put("investigationId", updated.investigationId)
                    put("timestampUtcIso", updated.timestampUtcIso)
                    put("question", updated.question)
                    put("latDeg", updated.latDeg)
                    put("lonDeg", updated.lonDeg)
                    put("agreementStatus", updated.outcome.agreementStatus.name)
                    put("agreementScore01", updated.outcome.agreementScore01)
                    put("conclusion", updated.outcome.conclusion)
                    put("discrepancies", JSONArray(updated.outcome.discrepancies))
                    put("updatedConceptPriors", JSONObject(updated.updatedConceptPriors.mapValues { it.value.toDouble() }))
                }
                f.appendText(j.toString() + "\n")
            }
            return updated
        }
    }

    fun recentRecords(): List<ExplorerInvestigationRecord> = synchronized(lock) {
        ensureHydratedLocked()
        historyRing.toList().asReversed()
    }

    fun conceptPriorsSnapshot(): Map<String, Float> = synchronized(lock) {
        ensureHydratedLocked()
        LinkedHashMap(conceptPriors)
    }

    fun totalPersistedCount(): Int = synchronized(lock) {
        ensureHydratedLocked()
        val diskCount = runCatching { ledgerFile()?.takeIf { it.isFile }?.readLines()?.count { it.isNotBlank() } ?: 0 }.getOrDefault(0)
        max(historyRing.size, diskCount)
    }
}

/**
 * GE6 Bounded Curiosity & Resource-Budget Controller:
 * Ranks exploratory questions by `uncertainty * relevance * expectedInformationGain`.
 */
object GlyphstreamCuriosityController {
    private val lastRunAtMs = AtomicLong(0L)
    private const val MIN_COOLDOWN_MS = 2_500L

    fun canStartInvestigation(forceInteractive: Boolean): Boolean {
        if (forceInteractive) return true
        val now = System.currentTimeMillis()
        return (now - lastRunAtMs.get()) >= MIN_COOLDOWN_MS
    }

    fun markInvestigationStarted() {
        lastRunAtMs.set(System.currentTimeMillis())
    }

    fun generateRankedCandidates(
        direct: DirectCameraWeatherObservation,
        latestFrame: GlyphstreamFrame?,
        recentRecords: List<ExplorerInvestigationRecord>,
    ): List<ExplorerCuriosityCandidate> {
        val out = ArrayList<ExplorerCuriosityCandidate>(4)

        val weatherUnc = when {
            !direct.hasVisionFrame -> 0.85f
            direct.predictedVisualCondition == "MIXED_SKY_LIGHT" -> 0.78f
            recentRecords.firstOrNull()?.outcome?.agreementStatus == ExplorerAgreementStatus.CONTRADICTION_DIRECT_WINS -> 0.82f
            recentRecords.isEmpty() -> 0.72f
            else -> 0.44f
        }
        out.add(
            ExplorerCuriosityCandidate(
                questionId = "Q_WEATHER_AGREE",
                question = "What is the weather outside, and does the camera observation agree?",
                uncertainty01 = weatherUnc,
                relevance01 = 0.94f,
                expectedInfoGain01 = 0.88f,
                priority01 = (weatherUnc * 0.94f * 0.88f).coerceIn(0f, 1f),
                rationale = "Correlates direct sky/contrast camera cues against live NOAA station observations & forecast.",
            )
        )

        val topUnknown = latestFrame?.unknowns?.maxByOrNull { it.activation }
        val unkUnc = (topUnknown?.activation ?: 0.35f).coerceIn(0.25f, 0.95f)
        out.add(
            ExplorerCuriosityCandidate(
                questionId = "Q_LATENT_UNKNOWN",
                question = if (topUnknown != null) {
                    "What physical phenomenon drives active latent feature ${topUnknown.displayCode()}?"
                } else {
                    "Which physical axioms explain current atmospheric contrast & acoustic state?"
                },
                uncertainty01 = unkUnc,
                relevance01 = 0.76f,
                expectedInfoGain01 = 0.74f,
                priority01 = (unkUnc * 0.76f * 0.74f).coerceIn(0f, 1f),
                rationale = "Tests ungrounded latent spikes against local Grove 18k atmospheric & optical axioms.",
            )
        )

        val hazeGain = (0.35f + direct.horizonHazeContrastLoss01 * 0.5f).coerceIn(0.2f, 0.9f)
        out.add(
            ExplorerCuriosityCandidate(
                questionId = "Q_VISIBILITY_MIE",
                question = "Is visibility limited by fog/aerosol Mie scattering or low cloud ceiling?",
                uncertainty01 = 0.62f,
                relevance01 = 0.72f,
                expectedInfoGain01 = hazeGain,
                priority01 = (0.62f * 0.72f * hazeGain).coerceIn(0f, 1f),
                rationale = "Pairs camera contrast loss with NOAA relative humidity & cloud layer bases.",
            )
        )

        return out.sortedByDescending { it.priority01 }
    }
}

/**
 * SenviaOS Glyphstream Explorer v0.1 (`GE-0.1.0`) Facade:
 * Runs the 6-stage epistemic investigation cycle (`OBSERVE -> HYPOTHESIZE -> RESEARCH -> TEST -> EVALUATE -> REMEMBER`).
 */
object GlyphstreamExplorerEngine {
    const val VERSION = "GE-0.1.0"

    private val runningFlag = AtomicBoolean(false)
    private val seqCounter = AtomicLong(0L)
    private val listeners = CopyOnWriteArrayList<(ExplorerInvestigationRecord) -> Unit>()
    private val providers: List<GlyphstreamKnowledgeProvider> = listOf(
        NoaaNwsWeatherKnowledgeProvider(),
        DeviceAmbientSensorKnowledgeProvider(),
        LocalAxiomKnowledgeProvider(),
    )

    @Volatile var latestRecord: ExplorerInvestigationRecord? = null
        private set

    fun addRecordListener(listener: (ExplorerInvestigationRecord) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeRecordListener(listener: (ExplorerInvestigationRecord) -> Unit) {
        listeners.remove(listener)
    }

    fun isRunning(): Boolean = runningFlag.get()

    fun curiosityCandidates(): List<ExplorerCuriosityCandidate> {
        val direct = GlyphstreamWeatherEvidenceCorrelator.extractDirectCameraWeather(GlyphstreamBus.latestVisionPreview)
        return GlyphstreamCuriosityController.generateRankedCandidates(
            direct = direct,
            latestFrame = GlyphstreamBus.latestFrame(),
            recentRecords = GlyphstreamExperienceRepository.recentRecords(),
        )
    }

    fun runWeatherAgreementInvestigationAsync(
        customQuestion: String = "What is the weather outside, and does the camera observation agree?",
        latOverride: Double? = null,
        lonOverride: Double? = null,
        onProgress: ((ExplorerInvestigationStage, String) -> Unit)? = null,
        onComplete: (ExplorerInvestigationRecord) -> Unit,
    ) {
        if (!runningFlag.compareAndSet(false, true)) return
        Thread({
            try {
                val rec = runInvestigationBlocking(
                    customQuestion = customQuestion,
                    latOverride = latOverride,
                    lonOverride = lonOverride,
                    onProgress = onProgress,
                )
                onComplete(rec)
            } finally {
                runningFlag.set(false)
            }
        }, "senvia-glyphstream-explorer").apply {
            isDaemon = true
            start()
        }
    }

    fun runInvestigationBlocking(
        customQuestion: String = "What is the weather outside, and does the camera observation agree?",
        latOverride: Double? = null,
        lonOverride: Double? = null,
        onProgress: ((ExplorerInvestigationStage, String) -> Unit)? = null,
    ): ExplorerInvestigationRecord {
        GlyphstreamCuriosityController.markInvestigationStarted()
        val completedStages = ArrayList<ExplorerInvestigationStage>(6)

        // Stage 1: OBSERVE
        onProgress?.invoke(ExplorerInvestigationStage.OBSERVE, "Extracting camera sky luma, Rayleigh chroma & contrast cues...")
        val directObs = GlyphstreamWeatherEvidenceCorrelator.extractDirectCameraWeather(GlyphstreamBus.latestVisionPreview)
        completedStages.add(ExplorerInvestigationStage.OBSERVE)

        val candidates = GlyphstreamCuriosityController.generateRankedCandidates(
            direct = directObs,
            latestFrame = GlyphstreamBus.latestFrame(),
            recentRecords = GlyphstreamExperienceRepository.recentRecords(),
        )
        val topPriority = candidates.firstOrNull()?.priority01 ?: 0.65f

        // Stage 2: HYPOTHESIZE
        onProgress?.invoke(ExplorerInvestigationStage.HYPOTHESIZE, "Generating testable atmospheric & optical hypotheses...")
        val camCond = directObs.predictedVisualCondition
        val hypotheses = listOf(
            ExplorerHypothesis(
                id = "H1",
                statement = "Local atmosphere matches camera appearance ($camCond) and is corroborated by nearby NOAA station telemetry.",
                priorConfidence = if (directObs.hasVisionFrame) directObs.confidence01 else 0.35f,
                supportingFeatures = listOf("VISUAL:$camCond", "RAYLEIGH_CHROMA"),
                testablePrediction = "NOAA station textDescription and forecast agree with $camCond.",
            ),
            ExplorerHypothesis(
                id = "H2",
                statement = "Local microclimate / indoor-or-obstructed camera view diverges from regional NOAA station observations.",
                priorConfidence = if (directObs.hasVisionFrame) (1f - directObs.confidence01 * 0.6f) else 0.50f,
                supportingFeatures = listOf("MICROCLIMATE_DIVERGENCE"),
                testablePrediction = "Direct camera contrast/blueExcess conflicts with NOAA station report; direct evidence preserved.",
            ),
        )
        completedStages.add(ExplorerInvestigationStage.HYPOTHESIZE)

        // Stage 3: RESEARCH (NOAA + Device Sensors + Local 18k Axioms)
        val coords = if (latOverride != null && lonOverride != null) {
            latOverride to lonOverride
        } else {
            runCatching { GlyphstreamBus.explorerGeoLocationSupplier?.invoke() }.getOrNull() ?: (47.6062 to -122.3321)
        }
        onProgress?.invoke(ExplorerInvestigationStage.RESEARCH, "Querying NOAA NWS stations (${String.format(Locale.US, "%.2f, %.2f", coords.first, coords.second)}), sensors & Grove axioms...")
        val ctxParams = mapOf(
            "lat" to coords.first.toString(),
            "lon" to coords.second.toString(),
            "axiomQuery" to "fog cloud rain rayleigh scattering dew",
        )
        val allEvidence = ArrayList<ExplorerEvidenceItem>(8)
        allEvidence.add(
            ExplorerEvidenceItem(
                sourceId = "camera:alpheu_vision",
                sourceKind = "DIRECT_CAMERA",
                claim = directObs.summary,
                metrics = mapOf(
                    "condition" to directObs.predictedVisualCondition,
                    "luma01" to String.format(Locale.US, "%.2f", directObs.upperSkyMeanLuma01),
                    "blueExcess01" to String.format(Locale.US, "%.2f", directObs.skyBlueExcess01),
                    "overcastGrey01" to String.format(Locale.US, "%.2f", directObs.skyOvercastDesat01),
                ),
                reliability01 = directObs.confidence01,
                timestampMs = System.currentTimeMillis(),
                isDirectObservation = true,
            )
        )
        for (prov in providers) {
            runCatching { prov.query(customQuestion, ctxParams) }
                .onSuccess { allEvidence.addAll(it) }
        }
        completedStages.add(ExplorerInvestigationStage.RESEARCH)

        // Stage 4: TEST (Cross-check visual vs external predictions)
        onProgress?.invoke(ExplorerInvestigationStage.TEST, "Testing camera measurements against NOAA station & forecast evidence...")
        val outcome = GlyphstreamWeatherEvidenceCorrelator.correlate(directObs, allEvidence)
        completedStages.add(ExplorerInvestigationStage.TEST)

        // Stage 5: EVALUATE
        onProgress?.invoke(ExplorerInvestigationStage.EVALUATE, "Evaluating verdict: ${outcome.agreementStatus.label}...")
        completedStages.add(ExplorerInvestigationStage.EVALUATE)

        // Stage 6: REMEMBER
        onProgress?.invoke(ExplorerInvestigationStage.REMEMBER, "Persisting investigation record & bounded concept priors...")
        completedStages.add(ExplorerInvestigationStage.REMEMBER)

        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val rawRecord = ExplorerInvestigationRecord(
            investigationId = "exp_${seqCounter.incrementAndGet()}_${System.currentTimeMillis() % 100000L}",
            timestampUtcIso = isoFmt.format(Date()),
            question = customQuestion,
            latDeg = coords.first,
            lonDeg = coords.second,
            curiosityPriority01 = topPriority,
            stagesCompleted = completedStages,
            directObservation = directObs,
            hypotheses = hypotheses,
            evidenceItems = allEvidence,
            outcome = outcome,
            updatedConceptPriors = emptyMap(),
        )
        val persisted = GlyphstreamExperienceRepository.recordInvestigation(rawRecord)
        latestRecord = persisted
        for (l in listeners) runCatching { l(persisted) }
        return persisted
    }
}
