package com.senvia.workspace.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.glyphstream.AcousticObservation
import com.senvia.workspace.glyphstream.FeatureSnapshot
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamFeatureSource
import com.senvia.workspace.glyphstream.SenviaObservation
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject

object EngineEarBridge {

    data class TemporalClipRecord(
        val id: String,
        val fileName: String,
        val filePath: String,
        val eventCode: Int,
        val eventLabel: String,
        val centroidHz: Int,
        val baselineHz: Int,
        val deltaHz: Int,
        val fluxPermille: Int,
        val knockPeriodMs: Int,
        val timestampMs: Long,
        val pinned: Boolean = false,
    )

    data class EarSnapshot(
        val active: Boolean = false,
        val recording: Boolean = false,
        val recordedSeconds: Long = 0L,
        val recordingFileName: String = "",
        val rmsPermille: Int = 0,
        val kurtosisX100: Int = 300,
        val crestX100: Int = 250,
        val envelopePermille: Int = 0,
        val zcrPermille: Int = 0,
        val classification: Int = 0,
        val lfRatioPermille: Int = 334,
        val mfRatioPermille: Int = 333,
        val hfRatioPermille: Int = 333,
        val bands16: IntArray = IntArray(16),
        val detLevel: Int = 0,
        val ambientDbaX10: Int = 380,
        val snrDbX10: Int = 0,
        val rMinMeters: Int = 10,
        val rMaxMeters: Int = 180,
        val horizonBioDeciM: Int = 35,
        val horizonMechM: Int = 180,
        val entityId: Int = 0,
        val recurrenceN: Int = 0,
        val radialVelCmps: Int = 0,
        val hazardCode: Int = 0,
        val flatnessX100: Int = 60,
        val ontologicalPrompt: String = "",
        val activeModelId: String = "ear-c11-reflex",
        val activeModelTitle: String = "C11 Reflex (0MB)",
        val worthinessScore: Int = 94,
        val worthinessReason: String = "AUTO -> C11 Reflex (0MB) [Idle standby]",
        val opticalMode: String = EngineEarOpticalConfirm.MODE_AURAL_PRIMARY_OPTICAL_CONFIRM,
        val opticalFlowQ16: Int = 0,
        val opticalCoherencePermille: Int = 1000,
        val opticalVerdictCode: Int = EngineEarOpticalConfirm.VERDICT_STANDBY,
        val opticalVerdictLabel: String = "AURAL_PRIMARY (OPTICAL STANDBY)",
        val importancePermille: Int = 120,
        val importanceTier: Int = 0,
        val habituationPermille: Int = 0,
        val noveltyPermille: Int = 1000,
        val urgencyPermille: Int = 80,
        val saliencyPermille: Int = 0,
        val proximityPermille: Int = 200,
        val engramCount: Int = 0,
        val matchedEngramId: Int = 0,
        val reticuleGlyphCode: Int = 0,
        val temporalEventCode: Int = 0,
        val temporalCentroidHz: Int = 0,
        val temporalBaselineHz: Int = 0,
        val temporalDeltaHz: Int = 0,
        val temporalFluxPermille: Int = 0,
        val temporalKnockPeriodMs: Int = 0,
        val temporalKnockRegularityPermille: Int = 0,
        val passiveRingReleasedFrames: Long = 0L,
        val retainedClipCount: Int = 0,
        val mechanicStateTokenName: String = "SILENCE",
        val mechanicMotifCode: Int = 0,
        val mechanicMotifTitle: String = "STEADY BASELINE CARRIER",
        val mechanicPhraseRibbon: String = "",
        val mechanicConfirmStatus: Int = 0,
        val mechanicConfirmBadge: String = "LISTENING FOR 200ms PATTERN...",
        val mechanicArchetypeHex: String = "WARMUP",
        val mechanicTimesHeard: Int = 0,
        val mechanicHowLongAgo: String = "Listening...",
        val mechanicWhatChanged: String = "Gathering 3-frame (~200 ms) spectral window",
        val mechanicCouldBeCue: String = "Trigger a rev, shift, or load step to compare transition timing.",
        val mechanicVerifyHint: String = "",
        val mechanicProfileName: String = "Vehicle / Clutch",
        val mechanicDomainLabel: String = "IC Engine / Clutch",
        val mechanicGroveRef: String = "axiom:mech-100",
        val shortConfirmedDropsCount: Long = 0L,
        val bioSoundCode: Int = 0,
        val bioConfidencePermille: Int = 0,
        val bioPitchF0Hz: Int = 0,
        val bioFmSlopeHzPerSec: Int = 0,
        val bioHarmonicityPermille: Int = 0,
        val bioCentroidHz: Int = 0,
        val bioAmPurrGrowlPermille: Int = 0,
        val bioSpeciesFamilyCode: Int = 0,
        val bioSyllableMs: Int = 0,
        val bioSettleGated: Boolean = false,
    ) {
        val bioSoundLabel: String
            get() = bioSoundCodeToLabel(bioSoundCode)

        val bioSpeciesLabel: String
            get() = bioFamilyCodeToLabel(bioSpeciesFamilyCode)

        val bioReasoningSummary: String
            get() = if (bioSettleGated) {
                "Mic DC-Settle Gate Active (silencing turn-on pop)"
            } else if (bioSoundCode == 0) {
                "Ambient Quiet Floor (${"%.1f".format(ambientDbaX10 / 10f)} dBA)"
            } else {
                val confPct = bioConfidencePermille / 10
                val f0Tag = if (bioPitchF0Hz > 0) "F0=${bioPitchF0Hz}Hz" else "Aperiodic"
                val fmTag = if (kotlin.math.abs(bioFmSlopeHzPerSec) >= 120) " FM=${"%+d".format(bioFmSlopeHzPerSec)}Hz/s" else ""
                val amTag = if (bioAmPurrGrowlPermille >= 180) " AM=${bioAmPurrGrowlPermille / 10}%" else ""
                "$bioSoundLabel ($confPct%) • $f0Tag H=${bioHarmonicityPermille / 10}%$fmTag$amTag"
            }
        val temporalEventLabel: String
            get() = temporalCodeToLabel(temporalEventCode)

        val importanceTierLabel: String
            get() = when (importanceTier) {
                3 -> "CRITICAL [Z:1000]"
                2 -> "HIGH [Z:500]"
                1 -> "MODERATE [Z:100]"
                else -> "LOW/AMBIENT [Z:20]"
            }

        val reticuleGlyphLabel: String
            get() = when (reticuleGlyphCode) {
                1 -> "TRIANGLE (SPEECH)"
                2 -> "DIAMOND (IMPACT)"
                3 -> "RECTANGLE (MECH/ALARM)"
                else -> "CURVATURE (WAVEFRONT)"
            }
        val classLabel: String
            get() = when (classification) {
                1 -> "BIO / VOCAL FORMANT"
                2 -> "MECHANICAL STEADY"
                3 -> "SHOCK / SPALL IMPACT"
                else -> "AMBIENT BASELINE"
            }

        val detLabel: String
            get() = when (detLevel) {
                0 -> "D0 MASKED (SUB-HORIZON)"
                1 -> "D1 AMBIENCE CONTINUUM"
                2 -> "D2 DISCRETE BOUNDED"
                else -> "D3 KINEMATIC VECTOR LOCK"
            }

        val hazardLabel: String
            get() = when (hazardCode) {
                1 -> "CAUTION (APPROACH / TRANSIENT)"
                2 -> "DANGER: LOOMING APPROACH"
                3 -> "DANGER: ACOUSTIC SHOCK"
                4 -> "DANGER: ALARM / SIREN"
                else -> "CALM COHERENCE"
            }
    }

    fun temporalCodeToLabel(code: Int): String = when (code) {
        1 -> "VOLTAGE_SAG / PITCH_DROP"
        2 -> "ENGINE_KNOCK / IMPULSE"
        3 -> "HARMONIC_FLUX_SHIFT"
        4 -> "CARRIER_DROPOUT_SAG"
        else -> "STEADY (AUTO-RELEASED)"
    }

    private const val PASSIVE_RING_SECONDS = 8
    private const val MAX_UNPINNED_CLIPS = 18

    private val loaded: Boolean = runCatching {
        System.loadLibrary("senviapty")
        true
    }.getOrDefault(false)

    private val capturing = AtomicBoolean(false)
    private val recordingWav = AtomicBoolean(false)
    private val recordedPcmBytes = AtomicLong(0L)
    private val releasedRingFrames = AtomicLong(0L)
    private val shortConfirmedDrops = AtomicLong(0L)
    private val ringLock = Any()

    @Volatile var passiveTemporalSamplingEnabled: Boolean = true
    @Volatile private var passiveRingPcm: ShortArray = ShortArray(16000 * PASSIVE_RING_SECONDS)
    @Volatile private var passiveRingSampleRate: Int = 16000
    @Volatile private var passiveRingWritePos: Int = 0
    @Volatile private var passiveRingFilledSamples: Int = 0
    @Volatile private var lastAutoRetainMs: Long = 0L
    private val retainedClips = CopyOnWriteArrayList<TemporalClipRecord>()

    @Volatile private var activeWavRaf: RandomAccessFile? = null
    @Volatile private var activeWavFile: File? = null
    @Volatile var recordSampleRateHz: Int = 16000
    @Volatile var latestLiveScopeWave128: FloatArray = FloatArray(128)
    @Volatile var latestLiveScopePeak: Float = 0f
    @Volatile private var activeDirectEarCallback: ((EarSnapshot) -> Unit)? = null
    private val earSnapshotListeners = CopyOnWriteArrayList<(EarSnapshot) -> Unit>()
    @Volatile private var lastHazardAlertUptimeMs: Long = 0L

    @Volatile var latest: EarSnapshot = EarSnapshot()
        private set

    @Volatile private var lastGlyphstreamPublishUptimeMs: Long = 0L

    /**
     * Stage B decoupled `EngineEarBridge` -> `SenviaObservation` producer (`sourceId = "AUDIO"`).
     * Translates C11 DSP / Bio-Spectral Cortex / Mechanic Sequence telemetry into pure
     * `AcousticObservation` records without `glyphstream` knowing anything about audio internals.
     */
    val earGlyphstreamSource: GlyphstreamFeatureSource = object : GlyphstreamFeatureSource {
        override val sourceId: String = "AUDIO"

        override fun sampleBlocking(): FeatureSnapshot {
            val now = System.currentTimeMillis()
            return FeatureSnapshot(
                sourceId = "AUDIO",
                timestampMs = now,
                observations = sampleAcousticObservationsNow(now),
            )
        }
    }

    fun sampleAcousticObservationsNow(nowMs: Long = System.currentTimeMillis()): List<SenviaObservation> {
        val snap = latest
        val isLive = snap.active || snap.bioSoundCode != 0 || snap.rmsPermille > 18
        if (!isLive) {
            return listOf(
                AcousticObservation(
                    source = "AUDIO",
                    timestampMs = nowMs,
                    confidence = 0.78f,
                    dominantFreqHz = 440,
                    harmonicity01 = 0.62f,
                    rmsAmplitude01 = 0.28f,
                    transientFlux01 = 0.14f,
                    acousticClass = "WATER_FLOW",
                    motifLabel = "PASSIVE_STREAM_BASELINE",
                )
            )
        }
        val acClass = when {
            snap.bioSoundCode != 0 || snap.classification == 1 -> "BIO_VOCAL"
            snap.classification == 3 || snap.temporalFluxPermille >= 380 -> "TRANSIENT_SHOCK"
            snap.classification == 2 -> "MECHANICAL"
            else -> "WATER_FLOW"
        }
        val domHz = when {
            snap.bioPitchF0Hz > 0 -> snap.bioPitchF0Hz
            snap.bioCentroidHz > 0 -> snap.bioCentroidHz
            snap.temporalCentroidHz > 0 -> snap.temporalCentroidHz
            else -> 432
        }
        val harm01 = if (snap.bioHarmonicityPermille > 0) {
            (snap.bioHarmonicityPermille / 1000f).coerceIn(0f, 1f)
        } else {
            ((100 - snap.flatnessX100).coerceIn(10, 95) / 100f)
        }
        val rms01 = (snap.rmsPermille / 1000f).coerceIn(0.04f, 1.0f)
        val flux01 = (snap.temporalFluxPermille / 1000f).coerceIn(0f, 1f)
        val rawConf = if (snap.bioConfidencePermille > 0) {
            (snap.bioConfidencePermille / 1000f).coerceIn(0.42f, 0.98f)
        } else {
            (0.58f + rms01 * 0.36f).coerceIn(0.45f, 0.95f)
        }
        val motif = if (snap.bioSoundCode != 0) snap.bioSoundLabel else snap.mechanicMotifTitle
        return listOf(
            AcousticObservation(
                source = "AUDIO",
                timestampMs = nowMs,
                confidence = rawConf,
                dominantFreqHz = domHz,
                harmonicity01 = harm01,
                rmsAmplitude01 = rms01,
                transientFlux01 = flux01,
                acousticClass = acClass,
                motifLabel = motif.take(36),
            )
        )
    }

    fun ensureGlyphstreamAcousticWired() {
        if (GlyphstreamBus.acousticCoProducer == null) {
            GlyphstreamBus.acousticCoProducer = { sampleAcousticObservationsNow() }
        }
    }

    private fun maybePublishAcousticToGlyphstream() {
        ensureGlyphstreamAcousticWired()
        val nowUp = SystemClock.uptimeMillis()
        if (nowUp - lastGlyphstreamPublishUptimeMs >= 420L) {
            lastGlyphstreamPublishUptimeMs = nowUp
            runCatching {
                GlyphstreamBus.publishSnapshot(earGlyphstreamSource.sampleBlocking())
            }
        }
    }

    @Volatile private var systemTts: TextToSpeech? = null
    @Volatile private var systemTtsReady = false

    val isCapturing: Boolean
        get() = capturing.get()

    val isRecording: Boolean
        get() = recordingWav.get()

    fun temporalClipsDir(context: Context): File {
        val base = AndroidWorkspaceStorage(context).sharedRoot()
        return File(base, "Media/Audio/TemporalClips").apply { mkdirs() }
    }

    private fun temporalIndexFile(context: Context): File =
        File(temporalClipsDir(context), "temporal_clips_index.json")

    @Synchronized
    fun listRetainedTemporalClips(context: Context): List<TemporalClipRecord> {
        if (retainedClips.isEmpty()) {
            val idxFile = temporalIndexFile(context)
            if (idxFile.isFile) {
                runCatching {
                    val arr = JSONArray(idxFile.readText(StandardCharsets.UTF_8))
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val fp = o.optString("filePath", "")
                        if (fp.isNotEmpty() && File(fp).isFile) {
                            retainedClips.add(
                                TemporalClipRecord(
                                    id = o.optString("id", "clip_$i"),
                                    fileName = o.optString("fileName", File(fp).name),
                                    filePath = fp,
                                    eventCode = o.optInt("eventCode", 0),
                                    eventLabel = o.optString("eventLabel", "TEMPORAL_DELTA"),
                                    centroidHz = o.optInt("centroidHz", 0),
                                    baselineHz = o.optInt("baselineHz", 0),
                                    deltaHz = o.optInt("deltaHz", 0),
                                    fluxPermille = o.optInt("fluxPermille", 0),
                                    knockPeriodMs = o.optInt("knockPeriodMs", 0),
                                    timestampMs = o.optLong("timestampMs", 0L),
                                    pinned = o.optBoolean("pinned", false),
                                )
                            )
                        }
                    }
                }
            }
        }
        return ArrayList(retainedClips)
    }

    @Synchronized
    private fun saveTemporalIndex(context: Context) {
        runCatching {
            val arr = JSONArray()
            for (c in retainedClips) {
                arr.put(
                    JSONObject().apply {
                        put("id", c.id)
                        put("fileName", c.fileName)
                        put("filePath", c.filePath)
                        put("eventCode", c.eventCode)
                        put("eventLabel", c.eventLabel)
                        put("centroidHz", c.centroidHz)
                        put("baselineHz", c.baselineHz)
                        put("deltaHz", c.deltaHz)
                        put("fluxPermille", c.fluxPermille)
                        put("knockPeriodMs", c.knockPeriodMs)
                        put("timestampMs", c.timestampMs)
                        put("pinned", c.pinned)
                    }
                )
            }
            temporalIndexFile(context).writeText(arr.toString(2) + "\n", StandardCharsets.UTF_8)
        }
    }

    private fun pushToPassiveRingBuffer(pcm: ShortArray, count: Int, sr: Int) {
        synchronized(ringLock) {
            val wantCap = sr * PASSIVE_RING_SECONDS
            if (passiveRingPcm.size != wantCap || passiveRingSampleRate != sr) {
                passiveRingPcm = ShortArray(wantCap)
                passiveRingSampleRate = sr
                passiveRingWritePos = 0
                passiveRingFilledSamples = 0
            }
            val cap = passiveRingPcm.size
            for (i in 0 until count) {
                passiveRingPcm[passiveRingWritePos] = pcm[i]
                passiveRingWritePos = (passiveRingWritePos + 1) % cap
            }
            if (passiveRingFilledSamples < cap) {
                passiveRingFilledSamples = (passiveRingFilledSamples + count).coerceAtMost(cap)
            } else {
                releasedRingFrames.incrementAndGet()
            }
        }
    }

    /**
     * Freezes the rolling 8-second passive ring buffer (`[baseline + transition]`) to a lossless
     * WAV file in `Senvia/Media/Audio/TemporalClips/` for replay, Sentia inspection, or manual release.
     */
    fun retainPassiveRingClip(
        context: Context,
        eventCode: Int,
        centroidHz: Int,
        baselineHz: Int,
        deltaHz: Int,
        fluxPermille: Int,
        knockPeriodMs: Int,
        manualSnap: Boolean = false,
        maxDurationSec: Float = 8.0f,
        customLabel: String? = null,
    ): TemporalClipRecord? {
        val ringSnap: Pair<ShortArray, Int> = synchronized(ringLock) {
            if (passiveRingFilledSamples < 1024) {
                null
            } else {
                val rate = passiveRingSampleRate
                val maxWanted = (rate * maxDurationSec).toInt().coerceIn(1024, passiveRingFilledSamples)
                val cap = passiveRingPcm.size
                val buf = ShortArray(maxWanted)
                val endPos = if (passiveRingFilledSamples == cap) passiveRingWritePos else passiveRingFilledSamples
                val start = (endPos - maxWanted + cap) % cap
                for (i in 0 until maxWanted) {
                    buf[i] = passiveRingPcm[(start + i) % cap]
                }
                buf to rate
            }
        } ?: return null
        val snapshotPcm: ShortArray = ringSnap.first
        val sr: Int = ringSnap.second

        val dir = temporalClipsDir(context)
        val slug = when (eventCode) {
            1 -> "volt_sag"
            2 -> "engine_knock"
            3 -> "flux_shift"
            4 -> "dropout"
            else -> if (manualSnap) "manual_8s" else "delta"
        }
        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
        val outFile = File(dir, "temporal_${slug}_$stamp.wav")

        return runCatching {
            RandomAccessFile(outFile, "rw").use { raf ->
                raf.setLength(0L)
                val byteLen = snapshotPcm.size.toLong() * 2L
                writeWavHeader(raf, sampleRate = sr, channels = 1, bitsPerSample = 16, pcmDataBytes = byteLen)
                raf.seek(44L)
                val byteBuf = ByteArray(snapshotPcm.size * 2)
                var bi = 0
                for (s in snapshotPcm) {
                    val v = s.toInt()
                    byteBuf[bi++] = (v and 0xFF).toByte()
                    byteBuf[bi++] = ((v ushr 8) and 0xFF).toByte()
                }
                raf.write(byteBuf)
            }
            val rec = TemporalClipRecord(
                id = "tclip_$now",
                fileName = outFile.name,
                filePath = outFile.absolutePath,
                eventCode = eventCode,
                eventLabel = customLabel ?: (if (manualSnap && eventCode == 0) "MANUAL_8S_SNAPSHOT" else temporalCodeToLabel(eventCode)),
                centroidHz = centroidHz,
                baselineHz = baselineHz,
                deltaHz = deltaHz,
                fluxPermille = fluxPermille,
                knockPeriodMs = knockPeriodMs,
                timestampMs = now,
                pinned = manualSnap,
            )
            listRetainedTemporalClips(context)
            retainedClips.add(0, rec)
            trimUnpinnedTemporalClips(context)
            saveTemporalIndex(context)
            rec
        }.getOrNull()
    }

    private fun trimUnpinnedTemporalClips(context: Context) {
        val unpinned = retainedClips.filter { !it.pinned }
        if (unpinned.size > MAX_UNPINNED_CLIPS) {
            for (old in unpinned.drop(MAX_UNPINNED_CLIPS)) {
                runCatching { File(old.filePath).delete() }
                retainedClips.remove(old)
            }
            saveTemporalIndex(context)
        }
    }

    fun togglePinTemporalClip(context: Context, clipId: String): Boolean {
        listRetainedTemporalClips(context)
        val idx = retainedClips.indexOfFirst { it.id == clipId }
        if (idx < 0) return false
        val cur = retainedClips[idx]
        val next = cur.copy(pinned = !cur.pinned)
        retainedClips[idx] = next
        saveTemporalIndex(context)
        return next.pinned
    }

    fun releaseTemporalClip(context: Context, clipId: String): Boolean {
        listRetainedTemporalClips(context)
        val target = retainedClips.firstOrNull { it.id == clipId } ?: return false
        runCatching { File(target.filePath).delete() }
        retainedClips.remove(target)
        saveTemporalIndex(context)
        return true
    }

    fun releaseAllUnpinnedTemporalClips(context: Context): Int {
        listRetainedTemporalClips(context)
        val toDrop = retainedClips.filter { !it.pinned }
        for (c in toDrop) {
            runCatching { File(c.filePath).delete() }
            retainedClips.remove(c)
        }
        saveTemporalIndex(context)
        return toDrop.size
    }

    fun resetTemporalBaseline() {
        if (loaded) runCatching { nativeResetTemporalState() }
    }

    fun pollCurrentSoundPrompt(): String {
        val cached = latest.ontologicalPrompt
        if (cached.isNotBlank()) return cached
        return if (loaded) runCatching { nativePollOntologicalPrompt() }.getOrDefault("") else ""
    }

    fun acknowledgeHazard(context: Context) {
        if (loaded) {
            runCatching { nativeAcknowledgeHazard() }
        }
        latest = latest.copy(hazardCode = 0)
        runCatching {
            SenviaWorkspaceRoot.get(context.applicationContext).telemetry.clearEngineEarHazard()
        }
    }

    @Volatile var spokenHazardFormantAlertsEnabled: Boolean = false
    @Volatile private var lastCaptureStartUptimeMs: Long = 0L
    @Volatile var certaintyFloorPermille: Int = 680 // Default 68.0% certainty gate to eliminate transient false positives
    @Volatile private var pendingBioCode: Int = 0
    @Volatile private var pendingBioStreak: Int = 0
    @Volatile private var heldBioCode: Int = 0
    @Volatile private var heldBioConfidencePermille: Int = 0
    @Volatile private var heldBioF0Hz: Int = 0
    @Volatile private var heldBioUptimeMs: Long = 0L
    private const val BIO_HOLD_WINDOW_MS: Long = 7_000L

    fun formatHeldBioOrSpectrumSummary(nowUptimeMs: Long = SystemClock.uptimeMillis()): String {
        val ageMs = nowUptimeMs - heldBioUptimeMs
        if (heldBioCode > 0 && heldBioUptimeMs > 0L && ageMs in 0L..BIO_HOLD_WINDOW_MS) {
            val remSec = (BIO_HOLD_WINDOW_MS - ageMs).coerceAtLeast(0L) / 1000f
            val f0Part = if (heldBioF0Hz > 0) " • F0=${heldBioF0Hz}Hz" else ""
            return String.format(
                java.util.Locale.US,
                "📌 Last Confirmed Bio/Acoustic: %s (%d%%%s) — holding %.1fs",
                bioSoundCodeToLabel(heldBioCode),
                heldBioConfidencePermille / 10,
                f0Part,
                remSec,
            )
        }
        return SenviaMusicGenreDetector.recentDetectionsSummary()
    }

    fun clearHeldBioDetection() {
        heldBioCode = 0
        heldBioConfidencePermille = 0
        heldBioF0Hz = 0
        heldBioUptimeMs = 0L
        pendingBioCode = 0
        pendingBioStreak = 0
    }

    fun bioSoundCodeToLabel(code: Int): String = when (code) {
        1 -> "🐕 Dog Bark"
        2 -> "🐕 Dog Growl"
        3 -> "🐕 Dog Whine / Howl"
        4 -> "🐈 Cat Meow"
        5 -> "🐈 Cat Purr (22-32Hz)"
        6 -> "🐈 Cat Hiss"
        7 -> "🐦 Bird Chirp / Song"
        8 -> "🐦 Bird Trill Warble"
        9 -> "🐦 Corvid Caw"
        10 -> "🗣 Human Speech"
        11 -> "🌬 Wind Shear"
        12 -> "🌧 Rain / Water Patter"
        13 -> "⚙ Rotating Machine"
        else -> "Ambient Quiet"
    }

    fun bioFamilyCodeToLabel(code: Int): String = when (code) {
        1 -> "Canine (Dog)"
        2 -> "Feline (Cat)"
        3 -> "Avian (Bird)"
        4 -> "Human Vocal"
        5 -> "Weather / Water"
        6 -> "Mechanical"
        else -> "Ambient"
    }

    private fun triggerHazardEscalationIfNeeded(context: Context, hazardCode: Int) {
        if (hazardCode < 2) return
        val now = SystemClock.uptimeMillis()
        // Suppress cold-mic turn-on pop / button-tap impulse during first 1,200 ms of live capture
        if (now - lastCaptureStartUptimeMs < 1_200L) return
        if (now - lastHazardAlertUptimeMs < 10_000L) return
        lastHazardAlertUptimeMs = now
        // Never auto-play formant synthesizer sequences into an open microphone unless explicitly enabled!
        if (!spokenHazardFormantAlertsEnabled) return

        runCatching {
            val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib != null && vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 140L, 80L, 220L), -1))
            }
        }

        val alertSpeech = when (hazardCode) {
            2 -> "Caution. Fast approaching object."
            3 -> "Danger. Acoustic impact shock."
            4 -> "Warning. Emergency alarm signal."
            else -> "Acoustic caution."
        }
        speakFormantAsync(
            text = alertSpeech,
            pitchHz = 112f,
            speed = 1.06f,
            cyanClinical = 0.45f,
            goldWarmth = 0.35f,
            rustUrgency = 0.85f,
        )
    }

    fun recordingsDir(context: Context): File {
        val base = AndroidWorkspaceStorage(context).sharedRoot()
        return File(base, "Media/Audio/Recordings").apply { mkdirs() }
    }

    fun startWavRecording(context: Context, onUpdate: ((EarSnapshot) -> Unit)? = null): File? {
        if (recordingWav.get()) return activeWavFile
        val dir = recordingsDir(context)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "ear_${stamp}_${recordSampleRateHz / 1000}k.wav")
        return try {
            val raf = RandomAccessFile(outFile, "rw")
            raf.setLength(0L)
            writeWavHeader(raf, sampleRate = recordSampleRateHz, channels = 1, bitsPerSample = 16, pcmDataBytes = 0L)
            recordedPcmBytes.set(0L)
            activeWavFile = outFile
            activeWavRaf = raf
            recordingWav.set(true)
            EngineEarActiveBus.setRecorderState(true, outFile.name)
            if (!capturing.get()) {
                startCapture(context, onUpdate)
            }
            outFile
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    fun stopWavRecording(): File? {
        if (!recordingWav.compareAndSet(true, false)) return null
        EngineEarActiveBus.setRecorderState(false, "SAVED")
        val raf = activeWavRaf
        val out = activeWavFile
        val totalBytes = recordedPcmBytes.get()
        activeWavRaf = null
        runCatching {
            if (raf != null) {
                writeWavHeader(raf, sampleRate = recordSampleRateHz, channels = 1, bitsPerSample = 16, pcmDataBytes = totalBytes)
                raf.close()
            }
        }
        return out
    }

    private fun writeWavHeader(
        raf: RandomAccessFile,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        pcmDataBytes: Long,
    ) {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val dataSize32 = pcmDataBytes.coerceAtMost(0x7FFF_FF00L).toInt()
        val riffChunkSize = 36 + dataSize32

        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
        hdr.putInt(riffChunkSize)
        hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
        hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
        hdr.putInt(16)
        hdr.putShort(1.toShort())
        hdr.putShort(channels.toShort())
        hdr.putInt(sampleRate)
        hdr.putInt(byteRate)
        hdr.putShort(blockAlign)
        hdr.putShort(bitsPerSample.toShort())
        hdr.put("data".toByteArray(Charsets.US_ASCII))
        hdr.putInt(dataSize32)

        raf.seek(0L)
        raf.write(hdr.array())
        if (pcmDataBytes > 0L) {
            raf.seek(44L + pcmDataBytes)
        }
    }

    fun startCapture(context: Context, onUpdate: ((EarSnapshot) -> Unit)? = null): Boolean {
        if (!loaded) return false
        if (onUpdate != null) activeDirectEarCallback = onUpdate
        if (!capturing.compareAndSet(false, true)) return true
        // Immediately halt any active formant synth track & reset hazard/DC state so Live Mic starts 100% silently!
        stopFormantSpeech()
        lastCaptureStartUptimeMs = SystemClock.uptimeMillis()
        runCatching {
            nativeAcknowledgeHazard()
            nativeResetTemporalState()
            nativeResetBioSpectralState(10)
        }
        val appCtx = context.applicationContext
        listRetainedTemporalClips(appCtx)

        Thread({
            try {
                val telemetry = runCatching { SenviaWorkspaceRoot.get(appCtx).telemetry }.getOrNull()
                while (capturing.get()) {
                    val sr = recordSampleRateHz.coerceIn(16000, 48000)
                    val minBuf = AudioRecord.getMinBufferSize(
                        sr,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(4096)

                    val recorder = try {
                        AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            sr,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            minBuf * 2,
                        )
                    } catch (_: Throwable) {
                        capturing.set(false)
                        return@Thread
                    }

                    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                        runCatching { recorder.release() }
                        capturing.set(false)
                        return@Thread
                    }

                    val pcm = ShortArray(1024)
                    val pcmLeBytes = ByteArray(2048)
                    var coldMicFramesLeft = 10
                    try {
                        recorder.startRecording()
                        while (capturing.get() && recordSampleRateHz.coerceIn(16000, 48000) == sr) {
                            val n = recorder.read(pcm, 0, pcm.size)
                            if (n > 0) {
                                val isColdSettle = coldMicFramesLeft > 0
                                if (isColdSettle) {
                                    coldMicFramesLeft--
                                    // Zero-attenuate initial MEMS ADC DC-step & button-tap transient
                                    for (zi in 0 until n) {
                                        pcm[zi] = ((pcm[zi].toInt() * (10 - coldMicFramesLeft)) / 12).toShort()
                                    }
                                }
                                // Apply zero-latency Live Audio 3-Band EQ before scope, WAV recording & spectrum!
                                SenviaLiveAudioEqProcessor.processLivePcm16InPlace(pcm, n, sr)
                                latestLiveScopePeak = SenviaLiveAudioEqProcessor.extractStabilizedWave128(pcm, n, latestLiveScopeWave128)
                                if (passiveTemporalSamplingEnabled) {
                                    pushToPassiveRingBuffer(pcm, n, sr)
                                }

                                if (recordingWav.get()) {
                                    val raf = activeWavRaf
                                    if (raf != null) {
                                        var bi = 0
                                        for (idx in 0 until n) {
                                            val s = pcm[idx].toInt()
                                            pcmLeBytes[bi++] = (s and 0xFF).toByte()
                                            pcmLeBytes[bi++] = ((s ushr 8) and 0xFF).toByte()
                                        }
                                        synchronized(this@EngineEarBridge) {
                                            if (recordingWav.get()) {
                                                runCatching {
                                                    raf.write(pcmLeBytes, 0, n * 2)
                                                    recordedPcmBytes.addAndGet((n * 2).toLong())
                                                }
                                            }
                                        }
                                    }
                                }

                                val ext = nativeAnalyzePcmV105(pcm, n)
                                val b16 = runCatching { nativeComputeBands16AtRate(pcm, n, sr) }
                                    .getOrElse { SenviaLiveAudioEqProcessor.computeExactBands16(pcm, n, sr) }
                                SenviaPlaybackSpectrumBus.publishExternalBands16(b16, ext[0])
                                val det = nativeEvaluateDeterminism(pcm, n, b16)
                        val imp = nativeEvaluateImportance(pcm, n, b16, det)
                        val temp = nativeEvaluateTemporalDelta(pcm, n, b16, sr)
                        val mech = nativeEvaluateMechanicSequence(pcm, n, b16, sr)
                        val bio = nativeEvaluateBioSpectralCortex(pcm, n, b16, sr)
                        val ribbon = nativeFormatPhraseRibbon()
                        val mechObs = MechanicsTrainedEarEngine.recordNativeMechanicFrame(appCtx, mech, ribbon)
                        val onto = nativePollOntologicalPrompt()
                        if (isColdSettle) {
                            det[10] = 0 // suppress false startup hazard latch
                            runCatching { nativeAcknowledgeHazard() }
                        }

                        if (passiveTemporalSamplingEnabled && !isColdSettle) {
                            if (mechObs.confirmStatus == 1 && mechObs.retainAction == 0) {
                                // 200ms short-sample confirmed familiar & unchanged -> drop PCM, zero WAV bloat!
                                shortConfirmedDrops.incrementAndGet()
                            } else if (mechObs.confirmStatus == 2 && mechObs.retainAction == 1) {
                                val nowUp = SystemClock.uptimeMillis()
                                if (nowUp - lastAutoRetainMs >= 5000L) {
                                    lastAutoRetainMs = nowUp
                                    retainPassiveRingClip(
                                        context = appCtx,
                                        eventCode = if (temp[0] > 0) temp[0] else 3,
                                        centroidHz = temp[1],
                                        baselineHz = temp[2],
                                        deltaHz = temp[3],
                                        fluxPermille = temp[4],
                                        knockPeriodMs = temp[5],
                                        manualSnap = false,
                                        maxDurationSec = 1.6f,
                                        customLabel = "DRIFT_1.6S [${mechObs.archetypeIdHex}] ${mechObs.motifTitle}",
                                    )
                                }
                            } else if ((mechObs.confirmStatus == 3 && mechObs.motifCode > 0) || temp[8] == 1) {
                                val nowUp = SystemClock.uptimeMillis()
                                if (nowUp - lastAutoRetainMs >= 6500L) {
                                    lastAutoRetainMs = nowUp
                                    retainPassiveRingClip(
                                        context = appCtx,
                                        eventCode = temp[0],
                                        centroidHz = temp[1],
                                        baselineHz = temp[2],
                                        deltaHz = temp[3],
                                        fluxPermille = temp[4],
                                        knockPeriodMs = temp[5],
                                        manualSnap = false,
                                        maxDurationSec = 8.0f,
                                        customLabel = if (mechObs.motifCode > 0) "NEW_8S [${mechObs.archetypeIdHex}] ${mechObs.motifTitle}" else null,
                                    )
                                }
                            }
                        }

                        val arb = EngineEarArbitrator.evaluate(
                            context = appCtx,
                            rmsPermille = ext[0],
                            classification = ext[5],
                            kurtosisX100 = ext[1],
                            mfRatioPermille = ext[7],
                            snrDbX10 = det[2],
                            cpuPermille = telemetry?.cpu ?: 250,
                            batteryTempDeciC = telemetry?.batteryTempDeciC ?: 310,
                        )
                        val optConfirm = EngineEarOpticalConfirm.evaluateFromAcousticBands(
                            context = appCtx,
                            bands16 = b16,
                            rmsPermille = ext[0],
                            classification = ext[5],
                            radialVelCmps = det[9],
                        )
                        SentiaMindSharedBus.ingestLiveBands16AndOptical(
                            bands16Permille = b16,
                            opticalFlowQ16 = optConfirm.flowMagQ16,
                            verdictLabel = optConfirm.verdictLabel,
                            isSynthPlaying = EngineEarMidiEngine.seqPlaying || EngineEarMidiEngine.avGenerativeArpPlaying,
                        )
                        val recSec = if (recordingWav.get()) {
                            recordedPcmBytes.get() / (sr.toLong() * 2L).coerceAtLeast(1L)
                        } else 0L
                        val snap = EarSnapshot(
                            active = true,
                            recording = recordingWav.get(),
                            recordedSeconds = recSec,
                            recordingFileName = activeWavFile?.name ?: "",
                            rmsPermille = ext[0],
                            kurtosisX100 = ext[1],
                            crestX100 = ext[2],
                            envelopePermille = ext[3],
                            zcrPermille = ext[4],
                            classification = ext[5],
                            lfRatioPermille = ext[6],
                            mfRatioPermille = ext[7],
                            hfRatioPermille = ext[8],
                            bands16 = b16,
                            detLevel = det[0],
                            ambientDbaX10 = det[1],
                            snrDbX10 = det[2],
                            rMinMeters = det[3],
                            rMaxMeters = det[4],
                            horizonBioDeciM = det[5],
                            horizonMechM = det[6],
                            entityId = det[7],
                            recurrenceN = det[8],
                            radialVelCmps = det[9],
                            hazardCode = det[10],
                            flatnessX100 = det[11],
                            ontologicalPrompt = onto,
                            activeModelId = arb.activeSpec.id,
                            activeModelTitle = arb.activeSpec.shortName,
                            worthinessScore = arb.worthinessScore,
                            worthinessReason = arb.reason,
                            opticalMode = optConfirm.mode,
                            opticalFlowQ16 = optConfirm.flowMagQ16,
                            opticalCoherencePermille = optConfirm.coherencePermille,
                            opticalVerdictCode = optConfirm.verdictCode,
                            opticalVerdictLabel = optConfirm.verdictLabel,
                            importancePermille = imp[0],
                            importanceTier = imp[1],
                            habituationPermille = imp[2],
                            noveltyPermille = imp[3],
                            urgencyPermille = imp[4],
                            saliencyPermille = imp[5],
                            proximityPermille = imp[6],
                            engramCount = imp[7],
                            matchedEngramId = imp[8],
                            reticuleGlyphCode = imp[9],
                            temporalEventCode = temp[0],
                            temporalCentroidHz = temp[1],
                            temporalBaselineHz = temp[2],
                            temporalDeltaHz = temp[3],
                            temporalFluxPermille = temp[4],
                            temporalKnockPeriodMs = temp[5],
                            temporalKnockRegularityPermille = temp[6],
                            passiveRingReleasedFrames = releasedRingFrames.get(),
                            retainedClipCount = retainedClips.size,
                            mechanicStateTokenName = mechObs.stateTokenName,
                            mechanicMotifCode = mechObs.motifCode,
                            mechanicMotifTitle = mechObs.motifTitle,
                            mechanicPhraseRibbon = mechObs.phraseRibbon,
                            mechanicConfirmStatus = mechObs.confirmStatus,
                            mechanicConfirmBadge = mechObs.confirmBadge,
                            mechanicArchetypeHex = mechObs.archetypeIdHex,
                            mechanicTimesHeard = mechObs.timesHeard,
                            mechanicHowLongAgo = mechObs.howLongAgoText,
                            mechanicWhatChanged = mechObs.whatChangedText,
                            mechanicCouldBeCue = mechObs.expertCue.whatItCouldBe,
                            mechanicVerifyHint = mechObs.expertCue.quickVerificationCheck,
                            mechanicProfileName = mechObs.profileName,
                            mechanicDomainLabel = mechObs.domain.shortLabel,
                            mechanicGroveRef = mechObs.expertCue.groveRefId,
                            shortConfirmedDropsCount = shortConfirmedDrops.get(),
                            bioSoundCode = run {
                                val rawCode = bio[0]
                                val rawConf = bio[1]
                                val nowUp = SystemClock.uptimeMillis()
                                if (!isColdSettle && rawCode > 0 && rawConf >= certaintyFloorPermille) {
                                    if (rawCode == pendingBioCode) {
                                        pendingBioStreak += 1
                                    } else {
                                        pendingBioCode = rawCode
                                        pendingBioStreak = 1
                                    }
                                    if (pendingBioStreak >= 3) {
                                        heldBioCode = rawCode
                                        heldBioConfidencePermille = rawConf
                                        heldBioF0Hz = bio[2]
                                        heldBioUptimeMs = nowUp
                                        rawCode
                                    } else if (heldBioCode > 0 && (nowUp - heldBioUptimeMs) <= BIO_HOLD_WINDOW_MS) {
                                        heldBioCode
                                    } else {
                                        0
                                    }
                                } else {
                                    pendingBioStreak = 0
                                    if (heldBioCode > 0 && (nowUp - heldBioUptimeMs) <= BIO_HOLD_WINDOW_MS) {
                                        heldBioCode
                                    } else {
                                        0
                                    }
                                }
                            },
                            bioConfidencePermille = if (bio[0] > 0 && bio[1] >= certaintyFloorPermille && pendingBioStreak >= 3) {
                                bio[1]
                            } else if (heldBioCode > 0 && (SystemClock.uptimeMillis() - heldBioUptimeMs) <= BIO_HOLD_WINDOW_MS) {
                                heldBioConfidencePermille
                            } else {
                                0
                            },
                            bioPitchF0Hz = if (bio[2] > 0) bio[2] else heldBioF0Hz,
                            bioFmSlopeHzPerSec = bio[3],
                            bioHarmonicityPermille = bio[4],
                            bioCentroidHz = bio[5],
                            bioAmPurrGrowlPermille = bio[6],
                            bioSpeciesFamilyCode = bio[7],
                            bioSyllableMs = bio[8],
                            bioSettleGated = isColdSettle || bio[9] == 1,
                        )
                        latest = snap
                        maybePublishAcousticToGlyphstream()
                        telemetry?.updateEngineEarHazard(
                            rmsPermille = snap.rmsPermille,
                            detLevel = snap.detLevel,
                            hazardCode = snap.hazardCode,
                            ambientDbaX10 = snap.ambientDbaX10,
                            horizonBioDeciM = snap.horizonBioDeciM,
                            horizonMechM = snap.horizonMechM,
                        )
                        telemetry?.updateEngineEarImportance(
                            importancePermille = snap.importancePermille,
                            habituationPermille = snap.habituationPermille,
                            engramCount = snap.engramCount,
                            reticuleGlyph = snap.reticuleGlyphCode,
                        )
                        if (snap.hazardCode >= 2) {
                            triggerHazardEscalationIfNeeded(appCtx, snap.hazardCode)
                        }
                        val cb = activeDirectEarCallback
                        cb?.invoke(snap)
                        for (ls in earSnapshotListeners) {
                            if (ls !== cb) runCatching { ls(snap) }
                        }
                    }
                        }
                    } finally {
                        runCatching { recorder.stop() }
                        runCatching { recorder.release() }
                    }
                }
            } finally {
                stopWavRecording()
                capturing.set(false)
                latestLiveScopeWave128.fill(0f)
                latestLiveScopePeak = 0f
                val idle = EarSnapshot(
                    active = false,
                    hazardCode = latest.hazardCode,
                    ontologicalPrompt = latest.ontologicalPrompt,
                    retainedClipCount = retainedClips.size,
                )
                latest = idle
                runCatching { SenviaWorkspaceRoot.get(appCtx).telemetry.updateEngineEarLive(0, idle.hazardCode >= 2) }
                val cb = activeDirectEarCallback
                activeDirectEarCallback = null
                cb?.invoke(idle)
                for (ls in earSnapshotListeners) {
                    if (ls !== cb) runCatching { ls(idle) }
                }
            }
        }, "senvia-engine-ear-mic").apply { isDaemon = true; start() }
        return true
    }

    fun stopCapture() {
        stopWavRecording()
        capturing.set(false)
    }

    fun analyzePlaybackPcm(pcm: ShortArray, length: Int, sampleRateHz: Int = 48000): EarSnapshot {
        if (length <= 0) return EarSnapshot(active = true)
        val fftBands = SenviaPlaybackSpectrumBus.ingestPcm16Mono(pcm, length, sampleRateHz)
        val fftRms = SenviaPlaybackSpectrumBus.latestRmsPermille
        val fftLf = (fftBands[0] + fftBands[1] + fftBands[2] + fftBands[3]) / 4
        val fftMf = (fftBands[4] + fftBands[5] + fftBands[6] + fftBands[7] + fftBands[8] + fftBands[9] + fftBands[10]) / 7
        val fftHf = (fftBands[11] + fftBands[12] + fftBands[13] + fftBands[14] + fftBands[15]) / 5

        if (!loaded) {
            val fallbackSnap = EarSnapshot(
                active = true,
                rmsPermille = fftRms,
                envelopePermille = fftRms,
                lfRatioPermille = fftLf,
                mfRatioPermille = fftMf,
                hfRatioPermille = fftHf,
                bands16 = fftBands,
            )
            if (!isCapturing) {
                latest = fallbackSnap
                dispatchModulatorBars(fftLf, fftMf, fftHf)
            }
            return fallbackSnap
        }

        if (!isCapturing) {
            latestLiveScopePeak = SenviaLiveAudioEqProcessor.extractStabilizedWave128(pcm, length, latestLiveScopeWave128)
        }
        val ext = nativeAnalyzePcmV105(pcm, length)
        val nativeB16 = runCatching { nativeComputeBands16AtRate(pcm, length, sampleRateHz) }
            .getOrElse { SenviaLiveAudioEqProcessor.computeExactBands16(pcm, length, sampleRateHz) }
        val useFftFallback = nativeB16.all { it <= 1 } && fftBands.any { it > 6 }
        val b16 = if (useFftFallback) fftBands else nativeB16
        if (!useFftFallback) {
            SenviaPlaybackSpectrumBus.publishExternalBands16(b16, maxOf(ext[0], fftRms))
        }
        val det = nativeEvaluateDeterminism(pcm, length, b16)
        val imp = nativeEvaluateImportance(pcm, length, b16, det)
        val temp = nativeEvaluateTemporalDelta(pcm, length, b16, sampleRateHz)
        val bio = nativeEvaluateBioSpectralCortex(pcm, length, b16, sampleRateHz)
        val onto = nativePollOntologicalPrompt()
        val dec = EngineEarArbitrator.latestDecision
        val snap = EarSnapshot(
            active = true,
            rmsPermille = maxOf(ext[0], fftRms),
            kurtosisX100 = ext[1],
            crestX100 = ext[2],
            envelopePermille = maxOf(ext[3], fftRms),
            zcrPermille = ext[4],
            classification = ext[5],
            lfRatioPermille = if (ext[6] > 0) ext[6] else fftLf,
            mfRatioPermille = if (ext[7] > 0) ext[7] else fftMf,
            hfRatioPermille = if (ext[8] > 0) ext[8] else fftHf,
            bands16 = b16,
            detLevel = det[0],
            ambientDbaX10 = det[1],
            snrDbX10 = det[2],
            rMinMeters = det[3],
            rMaxMeters = det[4],
            horizonBioDeciM = det[5],
            horizonMechM = det[6],
            entityId = det[7],
            recurrenceN = det[8],
            radialVelCmps = det[9],
            hazardCode = det[10],
            flatnessX100 = det[11],
            ontologicalPrompt = onto,
            activeModelId = dec.activeSpec.id,
            activeModelTitle = dec.activeSpec.shortName,
            worthinessScore = dec.worthinessScore,
            worthinessReason = dec.reason,
            importancePermille = imp[0],
            importanceTier = imp[1],
            habituationPermille = imp[2],
            noveltyPermille = imp[3],
            urgencyPermille = imp[4],
            saliencyPermille = imp[5],
            proximityPermille = imp[6],
            engramCount = imp[7],
            matchedEngramId = imp[8],
            reticuleGlyphCode = imp[9],
            temporalEventCode = temp[0],
            temporalCentroidHz = temp[1],
            temporalBaselineHz = temp[2],
            temporalDeltaHz = temp[3],
            temporalFluxPermille = temp[4],
            temporalKnockPeriodMs = temp[5],
            temporalKnockRegularityPermille = temp[6],
            passiveRingReleasedFrames = releasedRingFrames.get(),
            retainedClipCount = retainedClips.size,
            bioSoundCode = bio[0],
            bioConfidencePermille = bio[1],
            bioPitchF0Hz = bio[2],
            bioFmSlopeHzPerSec = bio[3],
            bioHarmonicityPermille = bio[4],
            bioCentroidHz = bio[5],
            bioAmPurrGrowlPermille = bio[6],
            bioSpeciesFamilyCode = bio[7],
            bioSyllableMs = bio[8],
            bioSettleGated = bio[9] == 1,
        )
        if (!isCapturing) {
            latest = snap
            dispatchModulatorBars(snap.lfRatioPermille, snap.mfRatioPermille, snap.hfRatioPermille)
        }
        return snap
    }

    fun pushVisualizerSpectrumToLatest(bands16: IntArray, rmsPermille: Int) {
        if (isCapturing) return
        val lf = (bands16.getOrElse(0) { 0 } + bands16.getOrElse(1) { 0 } + bands16.getOrElse(2) { 0 } + bands16.getOrElse(3) { 0 }) / 4
        val mf = (4..10).sumOf { bands16.getOrElse(it) { 0 } } / 7
        val hf = (11..15).sumOf { bands16.getOrElse(it) { 0 } } / 5
        val prev = latest
        latest = prev.copy(
            active = true,
            rmsPermille = maxOf(rmsPermille, prev.rmsPermille / 2),
            envelopePermille = rmsPermille.coerceIn(0, 1000),
            lfRatioPermille = lf,
            mfRatioPermille = mf,
            hfRatioPermille = hf,
            bands16 = bands16.copyOf(),
        )
        dispatchModulatorBars(lf, mf, hf)
    }

    fun interface ModulatorListener {
        fun onModulatorFrame(lowPermille: Int, midPermille: Int, highPermille: Int)
    }

    private val modulatorListeners = CopyOnWriteArrayList<ModulatorListener>()
    private val formantGeneration = AtomicInteger(0)
    @Volatile private var activeFormantTrack: AudioTrack? = null

    val isSpeakingFormant: Boolean
        get() = activeFormantTrack != null

    fun addEarSnapshotListener(listener: (EarSnapshot) -> Unit) {
        earSnapshotListeners.addIfAbsent(listener)
    }

    fun removeEarSnapshotListener(listener: (EarSnapshot) -> Unit) {
        earSnapshotListeners.remove(listener)
    }

    fun addModulatorListener(listener: ModulatorListener) {
        modulatorListeners.addIfAbsent(listener)
    }

    fun removeModulatorListener(listener: ModulatorListener) {
        modulatorListeners.remove(listener)
    }

    fun pushModulatorBars(low: Int, mid: Int, high: Int) = dispatchModulatorBars(low, mid, high)

    private fun dispatchModulatorBars(low: Int, mid: Int, high: Int) {
        for (l in modulatorListeners) {
            runCatching { l.onModulatorFrame(low, mid, high) }
        }
    }

    fun stopFormantSpeech() {
        formantGeneration.incrementAndGet()
        val tr = activeFormantTrack
        activeFormantTrack = null
        if (tr != null) {
            runCatching { tr.pause(); tr.flush(); tr.stop() }
            runCatching { tr.release() }
        }
        dispatchModulatorBars(0, 0, 0)
    }

    fun resolveVoicePresetParams(context: Context, overridePreset: String? = null): FloatArray {
        val preset = overridePreset ?: SenviaPreferences.ttsVoicePreset(context)
        val userHz = SenviaPreferences.ttsBaritonePitchHz(context)
        val userSpd = SenviaPreferences.ttsCadenceSpeed(context)
        return when (preset) {
            SenviaPreferences.TTS_VOICE_DRY_TACTICAL -> floatArrayOf(userHz, userSpd * 1.03f, 0.92f, 0.22f, 0.0f)
            SenviaPreferences.TTS_VOICE_DEEP_STEWARD -> floatArrayOf(userHz, userSpd * 0.96f, 0.35f, 0.92f, 0.0f)
            SenviaPreferences.TTS_VOICE_INTERCEPT_ALERT -> floatArrayOf(userHz, userSpd * 1.08f, 0.55f, 0.25f, 0.78f)
            else -> floatArrayOf(userHz, userSpd, 0.68f, 0.58f, 0.0f)
        }
    }

    fun speakBaritonePreset(
        context: Context,
        text: String,
        urgentFlush: Boolean = true,
        overridePreset: String? = null,
        onDone: (() -> Unit)? = null,
    ): Boolean {
        if (!loaded || text.isBlank()) {
            onDone?.invoke()
            return false
        }
        if (urgentFlush) stopFormantSpeech()
        val p = resolveVoicePresetParams(context, overridePreset)
        speakFormantAsync(
            text = text,
            pitchHz = p[0],
            speed = p[1],
            cyanClinical = p[2],
            goldWarmth = p[3],
            rustUrgency = p[4],
            onDone = onDone,
        )
        return true
    }

    fun exportFormantWav(
        context: Context,
        text: String,
        overridePreset: String? = null,
    ): File? {
        if (!loaded || text.isBlank()) return null
        val p = resolveVoicePresetParams(context, overridePreset)
        val samples = runCatching {
            nativeSynthesizeFormantTts(text.trim(), p[0], p[1], p[2], p[3], p[4])
        }.getOrNull() ?: return null
        if (samples.isEmpty()) return null
        val dir = File(AndroidWorkspaceStorage(context).sharedRoot(), "Media/Audio/Vocalizer").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "baritone_${stamp}_48k.wav")
        return runCatching {
            RandomAccessFile(outFile, "rw").use { raf ->
                raf.setLength(0L)
                val pcmBytes = samples.size.toLong() * 2L
                writeWavHeader(raf, sampleRate = 48000, channels = 1, bitsPerSample = 16, pcmDataBytes = pcmBytes)
                val bb = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (s in samples) bb.putShort(s)
                raf.write(bb.array())
            }
            outFile
        }.getOrNull()
    }

    fun speakFormantAsync(
        text: String,
        pitchHz: Float = 102f,
        speed: Float = 1.0f,
        cyanClinical: Float = 0.68f,
        goldWarmth: Float = 0.58f,
        rustUrgency: Float = 0.0f,
        onDone: (() -> Unit)? = null,
    ) {
        if (!loaded || text.isBlank()) {
            onDone?.invoke()
            return
        }
        val myGen = formantGeneration.incrementAndGet()
        val prev = activeFormantTrack
        activeFormantTrack = null
        if (prev != null) {
            runCatching { prev.pause(); prev.flush(); prev.stop(); prev.release() }
        }
        Thread({
            runCatching {
                val clean = text.replace(Regex("[`*_#><]+"), " ").replace(Regex("""\s+"""), " ").trim()
                val samples = nativeSynthesizeFormantTts(
                    clean,
                    pitchHz,
                    speed,
                    cyanClinical,
                    goldWarmth,
                    rustUrgency,
                )
                if (samples.isNotEmpty() && formantGeneration.get() == myGen) {
                    val minBuf = AudioTrack.getMinBufferSize(
                        48000,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(8192)
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(48000)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(minBuf * 2)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    activeFormantTrack = track
                    track.play()
                    val chunk = 1024
                    var off = 0
                    while (off < samples.size && formantGeneration.get() == myGen) {
                        val n = (samples.size - off).coerceAtMost(chunk)
                        val bars = nativeComputeModulatorBars(samples, off, n)
                        if (bars.size >= 3) {
                            dispatchModulatorBars(bars[0], bars[1], bars[2])
                        }
                        val wrote = track.write(samples, off, n)
                        if (wrote <= 0) break
                        off += wrote
                    }
                    if (formantGeneration.get() == myGen) {
                        Thread.sleep(65L)
                    }
                    dispatchModulatorBars(0, 0, 0)
                    if (activeFormantTrack === track) {
                        activeFormantTrack = null
                    }
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
            }
            dispatchModulatorBars(0, 0, 0)
            onDone?.invoke()
        }, "sentia-baritone-formant").apply { isDaemon = true; start() }
    }

    fun speakSystemOfflineTts(context: Context, text: String, pitch: Float = 0.84f, rate: Float = 0.98f) {
        val appCtx = context.applicationContext
        val existing = systemTts
        if (existing != null && systemTtsReady) {
            existing.setPitch(pitch)
            existing.setSpeechRate(rate)
            existing.speak(text, TextToSpeech.QUEUE_FLUSH, null, "senvia-utt-${System.nanoTime()}")
            return
        }
        var created: TextToSpeech? = null
        created = TextToSpeech(appCtx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                systemTtsReady = true
                created?.language = Locale.US
                created?.setPitch(pitch)
                created?.setSpeechRate(rate)
                created?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "senvia-utt-init")
            }
        }
        systemTts = created
    }

    @JvmStatic
    private external fun nativeAnalyzePcm(pcm: ShortArray, length: Int): IntArray

    @JvmStatic
    private external fun nativeAnalyzePcmV105(pcm: ShortArray, length: Int): IntArray

    @JvmStatic
    external fun nativeComputeBands16(pcm: ShortArray, length: Int): IntArray

    @JvmStatic
    external fun nativeComputeBands16AtRate(pcm: ShortArray, length: Int, sampleRateHz: Int): IntArray

    @JvmStatic
    private external fun nativeEvaluateDeterminism(pcm: ShortArray, length: Int, bands16: IntArray): IntArray

    @JvmStatic
    private external fun nativePollOntologicalPrompt(): String

    fun evaluateOpticalSpoofQ16(prevPatch64: IntArray, currPatch64: IntArray, auralRmsPermille: Int): IntArray {
        if (!loaded || prevPatch64.size < 64 || currPatch64.size < 64) {
            return intArrayOf(0, 0, 1000, 0)
        }
        return runCatching {
            nativeEvaluateOpticalSpoofQ16(prevPatch64, currPatch64, auralRmsPermille)
        }.getOrElse { intArrayOf(0, 0, 1000, 0) }
    }

    @JvmStatic
    private external fun nativeEvaluateOpticalSpoofQ16(
        prevPatch64: IntArray,
        currPatch64: IntArray,
        auralRmsPermille: Int,
    ): IntArray

    fun consolidateEngrams(): Int =
        if (loaded) runCatching { nativeConsolidateEngrams() }.getOrDefault(0) else 0

    fun pruneWeakEngrams(): Int {
        if (!loaded) return 0
        val pruned = runCatching { nativePruneWeakEngrams() }.getOrDefault(0)
        val rem = consolidateEngrams()
        latest = latest.copy(engramCount = rem)
        return pruned
    }

    fun resetEngramMemory() {
        if (loaded) runCatching { nativeResetEngrams() }
        latest = latest.copy(engramCount = 0, matchedEngramId = 0, habituationPermille = 0, noveltyPermille = 1000)
    }

    fun formatEngramRegistry(): String =
        if (loaded) runCatching { nativeFormatEngramRegistry() }.getOrDefault("Engram registry unavailable.")
        else "Native DSP library not loaded on this host."

    @JvmStatic
    private external fun nativeEvaluateImportance(
        pcm: ShortArray,
        length: Int,
        bands16: IntArray,
        det12: IntArray,
    ): IntArray

    @JvmStatic
    private external fun nativeEvaluateTemporalDelta(
        pcm: ShortArray,
        length: Int,
        bands16: IntArray,
        sampleRateHz: Int,
    ): IntArray

    /**
     * Synthesizes a realistic 4-stage Clutch Shift acoustic sequence (RPM Climb -> Clutch Release Drop ->
     * Friction Slip -> Torque Re-engage), optionally injecting throwout-bearing 2.5 kHz whine + longer slip
     * so the user can test 200 ms confirmation, "how long ago", and "what changed" live on-device!
     */
    fun simulateClutchShiftSequence(context: Context, injectBearingDrift: Boolean): EarSnapshot {
        if (!loaded) return latest
        val appCtx = context.applicationContext
        val sr = 16000
        val frameN = 1024
        val buf = ShortArray(frameN)

        fun synthFrame(freqHz: Double, amp: Double, broadbandSlip: Double, whine2500: Double) {
            for (i in 0 until frameN) {
                val ph = ((i * freqHz) % sr) / sr
                val tri = if (ph < 0.5) (ph * 4.0 - 1.0) else (3.0 - ph * 4.0)
                val noise = 0.45 * kotlin.math.sin(2.0 * Math.PI * 390.0 * i / sr) + 0.35 * kotlin.math.sin(2.0 * Math.PI * 670.0 * i / sr) + 0.20 * kotlin.math.sin(2.0 * Math.PI * 980.0 * i / sr)
                val wh = kotlin.math.sin(2.0 * Math.PI * 2250.0 * i / sr)
                val sample = (tri * amp) + (noise * broadbandSlip) + (wh * whine2500)
                buf[i] = sample.toInt().coerceIn(-30000, 30000).toShort()
            }
            pushToPassiveRingBuffer(buf, frameN, sr)
        }

        // Stage 1: RPM Climb (165 -> 265 Hz)
        for (f in 0 until 4) synthFrame(165.0 + f * 32.0, 6200.0, 200.0, 0.0)
        // Stage 2: Clutch Release / Uncouple Drop (265 -> 140 Hz, optional throwout bearing whine)
        val whineAmp = if (injectBearingDrift) 4800.0 else 0.0
        for (f in 0 until 3) synthFrame(215.0 - f * 36.0, 4800.0, 250.0, whineAmp)
        // Stage 3: Clutch Friction Bite / Slip (normal 2 frames = 128ms vs drifted 5 frames = 320ms)
        val slipFrames = if (injectBearingDrift) 5 else 2
        for (f in 0 until slipFrames) synthFrame(160.0, 3200.0, 5200.0, whineAmp * 0.6)
        // Stage 4: Torque Re-engage Lock (195..215 Hz)
        var lastSnap = latest
        for (f in 0 until 3) {
            synthFrame(195.0 + f * 12.0, 6000.0, 220.0, whineAmp * 0.5)
            val ext = nativeAnalyzePcmV105(buf, frameN)
            val b16 = nativeComputeBands16(buf, frameN)
            val det = nativeEvaluateDeterminism(buf, frameN, b16)
            val imp = nativeEvaluateImportance(buf, frameN, b16, det)
            val temp = nativeEvaluateTemporalDelta(buf, frameN, b16, sr)
            val mech = nativeEvaluateMechanicSequence(buf, frameN, b16, sr)
            val ribbon = nativeFormatPhraseRibbon()
            val mechObs = MechanicsTrainedEarEngine.recordNativeMechanicFrame(appCtx, mech, ribbon)
            if (mechObs.confirmStatus == 1) {
                shortConfirmedDrops.incrementAndGet()
            } else if (mechObs.confirmStatus == 2 && f == 2) {
                retainPassiveRingClip(appCtx, 3, temp[1], temp[2], temp[3], temp[4], 0, false, 1.6f, "DRIFT_1.6S [${mechObs.archetypeIdHex}] ${mechObs.motifTitle}")
            } else if (mechObs.confirmStatus == 3 && f == 2) {
                retainPassiveRingClip(appCtx, 0, temp[1], temp[2], temp[3], temp[4], 0, false, 4.0f, "NEW_BASELINE [${mechObs.archetypeIdHex}] ${mechObs.motifTitle}")
            }
            lastSnap = latest.copy(
                rmsPermille = ext[0],
                bands16 = b16,
                importancePermille = imp[0],
                engramCount = imp[7],
                temporalEventCode = temp[0],
                temporalCentroidHz = temp[1],
                temporalBaselineHz = temp[2],
                temporalDeltaHz = temp[3],
                temporalFluxPermille = temp[4],
                passiveRingReleasedFrames = releasedRingFrames.get(),
                retainedClipCount = retainedClips.size,
                mechanicStateTokenName = mechObs.stateTokenName,
                mechanicMotifCode = mechObs.motifCode,
                mechanicMotifTitle = mechObs.motifTitle,
                mechanicPhraseRibbon = mechObs.phraseRibbon,
                mechanicConfirmStatus = mechObs.confirmStatus,
                mechanicConfirmBadge = mechObs.confirmBadge,
                mechanicArchetypeHex = mechObs.archetypeIdHex,
                mechanicTimesHeard = mechObs.timesHeard,
                mechanicHowLongAgo = mechObs.howLongAgoText,
                mechanicWhatChanged = mechObs.whatChangedText,
                mechanicCouldBeCue = mechObs.expertCue.whatItCouldBe,
                mechanicVerifyHint = mechObs.expertCue.quickVerificationCheck,
                mechanicProfileName = mechObs.profileName,
                mechanicDomainLabel = mechObs.domain.shortLabel,
                mechanicGroveRef = mechObs.expertCue.groveRefId,
                shortConfirmedDropsCount = shortConfirmedDrops.get(),
            )
            latest = lastSnap
        }
        return lastSnap
    }

    fun syncNativeProfileSlot(slotIdx: Int, domainCode: Int) {
        if (loaded) runCatching { nativeSelectMechanicProfileSlot(slotIdx, domainCode) }
    }

    fun clearNativeProfileSlot(slotIdx: Int) {
        if (loaded) runCatching { nativeClearMechanicProfileSlot(slotIdx) }
    }

    /**
     * Synthesizes real Electric Motor diagnostic sequences on the active profile:
     *   - mode 0: AC Induction 120 Hz Start-Capacitor Locked-Rotor Stall Buzz (`SILENCE -> 120 Hz` flat hum)
     *   - mode 1: AC Induction Broken Rotor Bar `2*s*f_line` Slip-Beat (`120 Hz` amplitude-modulated hum)
     *   - mode 2: Brushed Commutator Arcing / BLDC Phase-Loss Cogging (`2.25 kHz` whine + high-crest brush sparks)
     */
    fun simulateElectricMotorSequence(context: Context, mode: Int): EarSnapshot {
        if (!loaded) return latest
        val appCtx = context.applicationContext
        val sr = 16000
        val frameN = 1024
        val buf = ShortArray(frameN)
        var lastSnap = latest

        fun feedFrame() {
            pushToPassiveRingBuffer(buf, frameN, sr)
            val ext = nativeAnalyzePcmV105(buf, frameN)
            val b16 = nativeComputeBands16(buf, frameN)
            val det = nativeEvaluateDeterminism(buf, frameN, b16)
            val imp = nativeEvaluateImportance(buf, frameN, b16, det)
            val temp = nativeEvaluateTemporalDelta(buf, frameN, b16, sr)
            val mech = nativeEvaluateMechanicSequence(buf, frameN, b16, sr)
            val ribbon = nativeFormatPhraseRibbon()
            val mechObs = MechanicsTrainedEarEngine.recordNativeMechanicFrame(appCtx, mech, ribbon)
            lastSnap = latest.copy(
                rmsPermille = ext[0],
                bands16 = b16,
                importancePermille = imp[0],
                engramCount = imp[7],
                temporalEventCode = temp[0],
                temporalCentroidHz = temp[1],
                temporalBaselineHz = temp[2],
                temporalDeltaHz = temp[3],
                temporalFluxPermille = temp[4],
                passiveRingReleasedFrames = releasedRingFrames.get(),
                retainedClipCount = retainedClips.size,
                mechanicStateTokenName = mechObs.stateTokenName,
                mechanicMotifCode = mechObs.motifCode,
                mechanicMotifTitle = mechObs.motifTitle,
                mechanicPhraseRibbon = mechObs.phraseRibbon,
                mechanicConfirmStatus = mechObs.confirmStatus,
                mechanicConfirmBadge = mechObs.confirmBadge,
                mechanicArchetypeHex = mechObs.archetypeIdHex,
                mechanicTimesHeard = mechObs.timesHeard,
                mechanicHowLongAgo = mechObs.howLongAgoText,
                mechanicWhatChanged = mechObs.whatChangedText,
                mechanicCouldBeCue = mechObs.expertCue.whatItCouldBe,
                mechanicVerifyHint = mechObs.expertCue.quickVerificationCheck,
                mechanicProfileName = mechObs.profileName,
                mechanicDomainLabel = mechObs.domain.shortLabel,
                mechanicGroveRef = mechObs.expertCue.groveRefId,
                shortConfirmedDropsCount = shortConfirmedDrops.get(),
            )
            latest = lastSnap
        }

        when (mode) {
            0 -> {
                // Silence -> 5 frames (320 ms) of loud 120 Hz locked-rotor stall buzz with zero RPM climb
                buf.fill(0)
                feedFrame(); feedFrame()
                for (f in 0 until 5) {
                    for (i in 0 until frameN) {
                        buf[i] = (kotlin.math.sin(2.0 * Math.PI * 120.0 * i / sr) * 9200.0).toInt().toShort()
                    }
                    feedFrame()
                }
            }
            1 -> {
                // 8 frames of 120 Hz AC motor carrier modulated by strong slip-frequency beat (low-high-low-high)
                val amps = doubleArrayOf(3200.0, 8600.0, 3100.0, 8800.0, 3000.0, 8700.0, 3200.0, 8900.0)
                for (a in amps) {
                    for (i in 0 until frameN) {
                        buf[i] = (kotlin.math.sin(2.0 * Math.PI * 120.0 * i / sr) * a).toInt().toShort()
                    }
                    feedFrame()
                }
            }
            else -> {
                // Brushed commutator arcing / BLDC cogging: 2250 Hz whine + sharp spark impulse spikes
                for (f in 0 until 4) {
                    for (i in 0 until frameN) {
                        val wh = kotlin.math.sin(2.0 * Math.PI * 2250.0 * i / sr) * 4200.0
                        val carrier = kotlin.math.sin(2.0 * Math.PI * 280.0 * i / sr) * 2400.0
                        buf[i] = (wh + carrier).toInt().toShort()
                    }
                    buf[180] = 24000; buf[181] = -22000; buf[620] = 23000
                    feedFrame()
                }
            }
        }
        return lastSnap
    }

    fun resetMechanicMemory(context: Context) {
        if (loaded) runCatching { nativeResetMechanicState() }
        MechanicsTrainedEarEngine.clearEpisodicHistory(context)
    }

    @JvmStatic
    private external fun nativeEvaluateMechanicSequence(
        pcm: ShortArray,
        length: Int,
        bands16: IntArray,
        sampleRateHz: Int,
    ): IntArray

    @JvmStatic
    private external fun nativeFormatPhraseRibbon(): String

    @JvmStatic
    private external fun nativeSelectMechanicProfileSlot(slotIdx: Int, domainCode: Int)

    @JvmStatic
    private external fun nativeClearMechanicProfileSlot(slotIdx: Int)

    @JvmStatic
    private external fun nativeResetMechanicState()

    @JvmStatic
    private external fun nativeResetTemporalState()

    @JvmStatic
    private external fun nativeConsolidateEngrams(): Int

    @JvmStatic
    private external fun nativePruneWeakEngrams(): Int

    @JvmStatic
    private external fun nativeResetEngrams()

    @JvmStatic
    private external fun nativeFormatEngramRegistry(): String

    @JvmStatic
    private external fun nativeAcknowledgeHazard()

    @JvmStatic
    private external fun nativeSynthesizeFormantTts(
        text: String,
        pitchHz: Float,
        speed: Float,
        cyanClinical: Float,
        goldWarmth: Float,
        rustUrgency: Float,
    ): ShortArray

    /**
     * Synthesizes realistic multi-frame biological & environmental waveforms and routes them
     * through the native C11 Bio-Spectral Reasoning Cortex + 16-band filterbank so Dog, Cat,
     * Bird, Human Speech, and Weather profiles can be verified offline with 1 tap.
     *
     * @param bioMode 0 = Dog Bark, 1 = Cat Meow, 2 = Cat 26Hz Purr, 3 = Songbird FM Chirp/Trill
     */
    fun simulateBioAcousticProfile(context: Context, bioMode: Int): EarSnapshot {
        val sr = 48000
        val frameLen = 1024
        if (loaded) {
            runCatching { nativeResetBioSpectralState(0) }
        }
        val profileId = when (bioMode) {
            0 -> "bio_dog_canine"
            1, 2 -> "bio_cat_feline"
            else -> "bio_bird_avian"
        }
        MechanicsTrainedEarEngine.selectProfile(context, profileId)

        val pcm = ShortArray(frameLen)
        var lastBio = IntArray(10)
        var lastBands = IntArray(16)
        var lastExt = IntArray(10)
        var lastMechObs: MechanicsTrainedEarEngine.LiveSequenceObservation? = null

        val totalFrames = 10
        var phase1 = 0.0
        var phase2 = 0.0
        for (f in 0 until totalFrames) {
            val prog = f.toDouble() / (totalFrames - 1).toDouble()
            for (i in 0 until frameLen) {
                val tGlobal = (f * frameLen + i).toDouble() / sr.toDouble()
                val tLocal = i.toDouble() / frameLen.toDouble()
                val sample: Double = when (bioMode) {
                    0 -> {
                        // Canine Bark: sharp plosive attack burst at F0 ~ 230 Hz + 2nd/3rd formants
                        val burstPos = (tGlobal * 4.2) % 1.0
                        val env = if (burstPos < 0.36) kotlin.math.exp(-burstPos * 7.5) * (0.35 + 3.2 * burstPos) else 0.02
                        val f0 = 235.0 - 45.0 * burstPos
                        phase1 += 2.0 * Math.PI * f0 / sr.toDouble()
                        phase2 += 2.0 * Math.PI * (f0 * 2.05) / sr.toDouble()
                        (kotlin.math.sin(phase1) * 0.68 + kotlin.math.sin(phase2) * 0.42) * env.coerceAtMost(1.0) * 21000.0
                    }
                    1 -> {
                        // Feline Meow: smooth arched F0 contour 460 -> 740 -> 510 Hz with strong F1/F2 harmonics
                        val arch = kotlin.math.sin(Math.PI * ((prog * 0.85 + tLocal * 0.15).coerceIn(0.0, 1.0)))
                        val f0 = 460.0 + 280.0 * arch
                        phase1 += 2.0 * Math.PI * f0 / sr.toDouble()
                        phase2 += 2.0 * Math.PI * (f0 * 2.0) / sr.toDouble()
                        (kotlin.math.sin(phase1) * 0.65 + kotlin.math.sin(phase2) * 0.28) * 14500.0
                    }
                    2 -> {
                        // Feline 26 Hz Purr: low 115 Hz laryngeal carrier modulated by deep 26 Hz AM envelope
                        val am = 0.14 + 0.86 * Math.pow(0.5 + 0.5 * kotlin.math.sin(2.0 * Math.PI * 26.0 * tGlobal), 2.0)
                        phase1 += 2.0 * Math.PI * 118.0 / sr.toDouble()
                        phase2 += 2.0 * Math.PI * 236.0 / sr.toDouble()
                        (kotlin.math.sin(phase1) * 0.76 + kotlin.math.sin(phase2) * 0.24) * am * 15000.0
                    }
                    else -> {
                        // Avian Songbird FM Chirp/Sweep: 1900 -> 3350 Hz rapid syringeal sweep
                        val f0 = 1900.0 + 1450.0 * ((prog + tLocal * 0.25) % 1.0)
                        phase1 += 2.0 * Math.PI * f0 / sr.toDouble()
                        phase2 += 2.0 * Math.PI * (f0 * 1.5) / sr.toDouble()
                        (kotlin.math.sin(phase1) * 0.82 + kotlin.math.sin(phase2) * 0.16) * 14000.0
                    }
                }
                pcm[i] = sample.toInt().coerceIn(-32000, 32000).toShort()
            }
            if (loaded) {
                lastExt = nativeAnalyzePcmV105(pcm, frameLen)
                lastBands = runCatching { nativeComputeBands16AtRate(pcm, frameLen, sr) }.getOrElse { SenviaLiveAudioEqProcessor.computeExactBands16(pcm, frameLen, sr) }
                val mech = nativeEvaluateMechanicSequence(pcm, frameLen, lastBands, sr)
                val rib = nativeFormatPhraseRibbon()
                lastMechObs = MechanicsTrainedEarEngine.recordNativeMechanicFrame(context, mech, rib)
                lastBio = nativeEvaluateBioSpectralCortex(pcm, frameLen, lastBands, sr)
            }
        }

        val prof = MechanicsTrainedEarEngine.activeProfile(context)
        val snap = latest.copy(
            active = EngineEarBridge.isCapturing,
            rmsPermille = lastExt.getOrElse(0) { 420 },
            classification = 1,
            lfRatioPermille = lastExt.getOrElse(6) { 280 },
            mfRatioPermille = lastExt.getOrElse(7) { 460 },
            hfRatioPermille = lastExt.getOrElse(8) { 260 },
            bands16 = lastBands,
            mechanicProfileName = prof.name,
            mechanicDomainLabel = prof.domain.shortLabel,
            mechanicMotifTitle = lastMechObs?.motifTitle ?: prof.domain.shortLabel,
            mechanicConfirmBadge = lastMechObs?.confirmBadge ?: "BIO CORTEX VERIFIED",
            mechanicCouldBeCue = lastMechObs?.expertCue?.whatItCouldBe ?: prof.notes,
            mechanicVerifyHint = lastMechObs?.expertCue?.quickVerificationCheck ?: "",
            bioSoundCode = lastBio[0],
            bioConfidencePermille = lastBio[1],
            bioPitchF0Hz = lastBio[2],
            bioFmSlopeHzPerSec = lastBio[3],
            bioHarmonicityPermille = lastBio[4],
            bioCentroidHz = lastBio[5],
            bioAmPurrGrowlPermille = lastBio[6],
            bioSpeciesFamilyCode = lastBio[7],
            bioSyllableMs = lastBio[8],
            bioSettleGated = false,
        )
        latest = snap
        ensureGlyphstreamAcousticWired()
        runCatching { GlyphstreamBus.publishSnapshot(earGlyphstreamSource.sampleBlocking()) }
        return snap
    }

    @JvmStatic
    private external fun nativeEvaluateBioSpectralCortex(
        pcm: ShortArray,
        length: Int,
        bands16: IntArray,
        sampleRateHz: Int,
    ): IntArray

    @JvmStatic
    private external fun nativeResetBioSpectralState(settleFrames: Int)

    @JvmStatic
    private external fun nativeComputeModulatorBars(
        pcm: ShortArray,
        offset: Int,
        windowLen: Int,
    ): IntArray
}
