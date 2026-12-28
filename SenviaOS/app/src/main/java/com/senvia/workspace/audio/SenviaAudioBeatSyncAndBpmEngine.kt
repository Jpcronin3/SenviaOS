package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Musical beat divisions linking the Generative AV Synth, MIDI Sequencer, and VDJ Master Clock.
 */
enum class AvBeatDivision(
    val shortLabel: String,
    val sixteenthsPerTrigger: Double,
    val stepsPerTriggerInt: Int,
) {
    BAR_1("1 Bar", 16.0, 16),
    HALF_1_2("1/2", 8.0, 8),
    BEAT_1_4("1/4 Beat", 4.0, 4),
    EIGHTH_1_8("1/8", 2.0, 2),
    TRIPLET_1_8T("1/8T", 1.3333333333, 0),
    SIXTEENTH_1_16("1/16", 1.0, 1),
    THIRTYSECOND_1_32("1/32", 0.5, 0);

    fun periodSamples(sampleRate: Int, bpm: Int): Double {
        val sr = sampleRate.coerceIn(8000, 192000).toDouble()
        val base16th = (sr * 60.0) / (bpm.coerceIn(40, 240).toDouble() * 4.0)
        return base16th * sixteenthsPerTrigger
    }

    fun frequencyHz(bpm: Int): Float =
        (44100.0 / periodSamples(44100, bpm).coerceAtLeast(1.0)).toFloat().coerceIn(0.25f, 32.0f)

    fun periodMs(bpm: Int): Float =
        ((periodSamples(44100, bpm) * 1000.0) / 44100.0).toFloat()

    companion object {
        fun fromIndex(idx: Int): AvBeatDivision = values()[idx.coerceIn(0, values().lastIndex)]
    }
}

/**
 * Shared real-time tempo clock coordinating MIDI synthesis, AV Generative Synth beat-locking,
 * and VDJ deck tempo sync without adding declarations to `EngineEarMidiStudio.kt`.
 */
object SenviaMasterBeatClock {
    @Volatile var avBeatSyncEnabled: Boolean = true
    @Volatile var avBeatDivision: AvBeatDivision = AvBeatDivision.SIXTEENTH_1_16
    @Volatile var vdjToMidiTempoLink: Boolean = true
    @Volatile var latestBeatPhase01: Float = 0f
    @Volatile var latestTriggerLatencyEstMs: Float = 0f
    @Volatile var latestAudioTrackBufferFrames: Int = 0
    @Volatile var latestAudioTrackLowLatencyActive: Boolean = false
    @Volatile var latestAdaptiveBufferTier: Int = 0

    fun setBeatDivision(div: AvBeatDivision) {
        avBeatDivision = div
        if (avBeatSyncEnabled) {
            EngineEarMidiEngine.generativeRateHz = div.frequencyHz(EngineEarMidiEngine.bpm).coerceIn(0.50f, 16.0f)
        }
    }

    fun cycleBeatDivision(): AvBeatDivision {
        val vals = AvBeatDivision.values()
        val next = vals[(avBeatDivision.ordinal + 1) % vals.size]
        setBeatDivision(next)
        return next
    }

    fun syncMidiAndAvToBpm(targetBpm: Float): Int {
        val clamped = targetBpm.roundToInt().coerceIn(55, 210)
        EngineEarMidiEngine.bpm = clamped
        if (avBeatSyncEnabled) {
            EngineEarMidiEngine.generativeRateHz = avBeatDivision.frequencyHz(clamped).coerceIn(0.50f, 16.0f)
        }
        EngineEarMidiEngine.publishPatternSnapshot()
        return clamped
    }

    fun syncVdjDecksToMidiBpm() {
        val target = EngineEarMidiEngine.bpm.toFloat().coerceIn(55f, 210f)
        val rA = EngineEarVdjController.computeBeatMatchRate(EngineEarVdjController.channelA.baseBpm, target)
        val rB = EngineEarVdjController.computeBeatMatchRate(EngineEarVdjController.channelB.baseBpm, target)
        EngineEarVdjController.applyDeckPlaybackRate(true, rA)
        EngineEarVdjController.applyDeckPlaybackRate(false, rB)
        EngineEarVdjController.onUiStateChangedListener?.invoke()
    }

    /** Opt-in heart-to-tempo lock: strictly refuses unvalidated or low-SQI signals (`sqi01 < 0.65f`). */
    fun syncMasterBpmToValidatedPotosHeart(bpm: Float, sqi01: Float): Float? {
        if (sqi01 < PotosPpgSignalValidator.MIN_ACCEPT_SQI || bpm !in 55f..210f) return null
        val applied = syncMidiAndAvToBpm(bpm).toFloat()
        return applied
    }

    fun formatAvRateHud(bpm: Int = EngineEarMidiEngine.bpm): String {
        return if (avBeatSyncEnabled) {
            val ms = avBeatDivision.periodMs(bpm).roundToInt()
            "SYNC: ${avBeatDivision.shortLabel} @ $bpm BPM ($ms ms)"
        } else {
            val hz = EngineEarMidiEngine.generativeRateHz.coerceIn(0.50f, 16.0f)
            val ms = (1000.0 / hz.toDouble()).roundToInt()
            String.format(Locale.US, "FREE: %.2f Hz (%d ms)", hz, ms)
        }
    }

    fun formatAudioDiagnosticsText(): String {
        val a = EngineEarVdjController.channelA
        val b = EngineEarVdjController.channelB
        val sa = EngineEarVdjController.deckSessionA
        val sb = EngineEarVdjController.deckSessionB
        val bands = EngineEarBridge.latest.bands16.joinToString(",")
        return buildString {
            appendLine("AUDIO_STATUS v1.8.4")
            appendLine(
                String.format(
                    Locale.US,
                    "MIDI: bpm=%d seqPlaying=%s avArp=%s avSync=%s div=%s latMs=%.1f bufFrames=%d lowLat=%s tier=%d underruns=%d",
                    EngineEarMidiEngine.bpm,
                    EngineEarMidiEngine.seqPlaying,
                    EngineEarMidiEngine.avGenerativeArpPlaying,
                    avBeatSyncEnabled,
                    avBeatDivision.shortLabel,
                    latestTriggerLatencyEstMs,
                    latestAudioTrackBufferFrames,
                    latestAudioTrackLowLatencyActive,
                    latestAdaptiveBufferTier,
                    latestAudioUnderrunCount,
                ),
            )
            appendLine(
                String.format(
                    Locale.US,
                    "VDJ_A: loaded=%s playing=%s baseBpm=%.1f effBpm=%.1f autoBpm=%s src=%s phaseMs=%d loop=%s",
                    sa.isLoaded, sa.isPlaying, a.baseBpm, a.effectiveBpm,
                    sa.detectedTrackBpm?.let { String.format(Locale.US, "%.1f", it) } ?: "none",
                    sa.detectedBpmSource.ifBlank { "manual" },
                    a.phaseOffsetMs, EngineEarVdjController.beatChop.loopActiveA,
                ),
            )
            appendLine(
                String.format(
                    Locale.US,
                    "VDJ_B: loaded=%s playing=%s baseBpm=%.1f effBpm=%.1f autoBpm=%s src=%s phaseMs=%d loop=%s",
                    sb.isLoaded, sb.isPlaying, b.baseBpm, b.effectiveBpm,
                    sb.detectedTrackBpm?.let { String.format(Locale.US, "%.1f", it) } ?: "none",
                    sb.detectedBpmSource.ifBlank { "manual" },
                    b.phaseOffsetMs, EngineEarVdjController.beatChop.loopActiveB,
                ),
            )
            appendLine(
                String.format(
                    Locale.US,
                    "LIVE_EQ: capturing=%s sr=%d eqOn=%s low=%.1fdB mid=%.1fdB high=%.1fdB peak=%.3f bands16=[%s]",
                    EngineEarBridge.isCapturing,
                    EngineEarBridge.recordSampleRateHz,
                    SenviaLiveAudioEqProcessor.liveMicEqEnabled,
                    SenviaLiveAudioEqProcessor.liveLowGainDb,
                    SenviaLiveAudioEqProcessor.liveMidGainDb,
                    SenviaLiveAudioEqProcessor.liveHighGainDb,
                    EngineEarBridge.latestLiveScopePeak,
                    bands,
                ),
            )
        }.trimEnd()
    }

    /** Generates a deterministic 16-bit mono PCM WAV groove (kick/snare/hat) in cache for live BPM verification. */
    fun generateTestBeatWav(outFile: File, bpm: Float, durationSec: Float = 16.0f, sampleRate: Int = 44100): File {
        val totalFrames = (sampleRate * durationSec).toInt().coerceAtLeast(sampleRate)
        val samples = ShortArray(totalFrames)
        val beatSamples = (sampleRate.toDouble() * 60.0 / bpm.toDouble()).coerceAtLeast(4000.0)
        var lfsr = 0xACE1u
        for (i in 0 until totalFrames) {
            val beatPos = i / beatSamples
            val beatIdx = beatPos.toInt()
            val beatFrac = beatPos - beatIdx
            val tSec = (beatFrac * 60.0 / bpm.toDouble())
            // Four-on-the-floor kick on every beat with pitch sweep 135 -> 48 Hz
            val kickEnv = exp(-tSec * 22.0)
            val kickPhase = 2.0 * PI * (48.0 * tSec + (87.0 / 28.0) * (1.0 - exp(-tSec * 28.0)))
            var sig = sin(kickPhase) * kickEnv * 0.78
            // Snare/clap on beats 2 & 4
            if ((beatIdx and 1) == 1 && tSec < 0.16) {
                val lsb = lfsr and 1u; lfsr = lfsr shr 1; if (lsb != 0u) lfsr = lfsr xor 0xB400u
                val noise = ((lfsr.toInt() and 0xFFFF) / 32768.0) - 1.0
                val snEnv = exp(-tSec * 28.0)
                sig += (noise * 0.42 + sin(2.0 * PI * 195.0 * tSec) * 0.25) * snEnv
            }
            // Off-beat closed hat
            val halfFrac = (beatPos + 0.5) - floor(beatPos + 0.5)
            val hSec = halfFrac * 60.0 / bpm.toDouble()
            if (hSec < 0.06) {
                val lsb = lfsr and 1u; lfsr = lfsr shr 1; if (lsb != 0u) lfsr = lfsr xor 0xB400u
                val noise = ((lfsr.toInt() and 0xFFFF) / 32768.0) - 1.0
                sig += noise * exp(-hSec * 65.0) * 0.16
            }
            samples[i] = (sig.coerceIn(-0.98, 0.98) * 30000.0).toInt().toShort()
        }
        outFile.parentFile?.mkdirs()
        RandomAccessFile(outFile, "rw").use { raf ->
            raf.setLength(0L)
            val dataBytes = totalFrames * 2
            val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            hdr.put("RIFF".toByteArray())
            hdr.putInt(36 + dataBytes)
            hdr.put("WAVE".toByteArray())
            hdr.put("fmt ".toByteArray())
            hdr.putInt(16)
            hdr.putShort(1)
            hdr.putShort(1)
            hdr.putInt(sampleRate)
            hdr.putInt(sampleRate * 2)
            hdr.putShort(2)
            hdr.putShort(16)
            hdr.put("data".toByteArray())
            hdr.putInt(dataBytes)
            raf.write(hdr.array())
            val buf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) buf.putShort(s)
            raf.write(buf.array())
        }
        return outFile
    }
}

/**
 * Pure-Kotlin onset-flux autocorrelation + beat-comb tempo & downbeat detector.
 */
object VdjAudioBpmDetector {
    data class BpmDetectionResult(
        val bpm: Float,
        val confidence01: Float,
        val firstDownbeatMs: Long,
        val sourceTag: String,
    )

    private val bpmHintRx1 = Regex("""(?i)(?:^|[^0-9])([5-9]\d|1\d\d|20\d|210)(?:\.\d)?[\s_\-]*bpm(?:[^a-z]|$)""")
    private val bpmHintRx2 = Regex("""(?i)(?:^|[^a-z])bpm[\s_\-:=]*([5-9]\d|1\d\d|20\d|210)(?:\.\d)?(?:[^0-9]|$)""")

    fun parseBpmHintFromText(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim()
        t.toFloatOrNull()?.let { direct ->
            if (direct in 55f..210f) return direct
        }
        val m1 = bpmHintRx1.find(t) ?: bpmHintRx2.find(t) ?: return null
        val v = m1.groupValues.getOrNull(1)?.toFloatOrNull() ?: return null
        return if (v in 55f..210f) v else null
    }

    fun detectFromMonoPcm16(
        pcm: ShortArray,
        length: Int,
        sampleRate: Int,
        windowStartMs: Long = 0L,
    ): BpmDetectionResult? {
        val sr = sampleRate.coerceIn(8000, 96000)
        val n = min(length, pcm.size)
        if (n < sr * 3) return null

        val hop = (sr / 100).coerceIn(128, 1024)
        val envLen = n / hop
        if (envLen < 180) return null
        val envRate = sr.toDouble() / hop.toDouble()

        val lpAlpha = (1.0 - exp(-2.0 * PI * 210.0 / sr.toDouble())).toFloat()
        var lpState = 0f
        val energy = FloatArray(envLen)
        var maxEnergy = 1e-6f
        for (h in 0 until envLen) {
            val base = h * hop
            var sumSqLow = 0.0
            var sumSqFull = 0.0
            for (k in 0 until hop) {
                val s = pcm[base + k] / 32768f
                lpState += lpAlpha * (s - lpState)
                sumSqLow += (lpState * lpState).toDouble()
                sumSqFull += (s * s).toDouble()
            }
            val lowRms = sqrt(sumSqLow / hop).toFloat()
            val fullRms = sqrt(sumSqFull / hop).toFloat()
            val e = 0.72f * lowRms + 0.28f * fullRms
            energy[h] = e
            if (e > maxEnergy) maxEnergy = e
        }
        if (maxEnergy < 0.008f) return null

        // Half-wave rectified positive onset flux minus local adaptive mean
        val rawFlux = FloatArray(envLen)
        val invMax = 1f / maxEnergy
        var prev = energy[0] * invMax
        for (h in 1 until envLen) {
            val cur = energy[h] * invMax
            val diff = cur - prev
            rawFlux[h] = if (diff > 0f) diff else 0f
            prev = cur
        }
        val flux = FloatArray(envLen)
        var fluxSumSq = 0.0
        val winHalf = 10
        for (h in 0 until envLen) {
            val lo = max(0, h - winHalf)
            val hi = min(envLen - 1, h + winHalf)
            var sum = 0f
            for (k in lo..hi) sum += rawFlux[k]
            val mean = sum / (hi - lo + 1).toFloat()
            val v = max(0f, rawFlux[h] - mean * 0.58f)
            flux[h] = v
            fluxSumSq += (v * v).toDouble()
        }
        if (fluxSumSq < 1e-4) return null

        fun evalCombScore(bpmCand: Double): Double {
            val lagF = envRate * 60.0 / bpmCand
            if (lagF < 8.0 || lagF * 4.0 >= envLen - 2) return 0.0
            var acc = 0.0
            val weights = doubleArrayOf(0.54, 0.30, 0.16)
            val mults = doubleArrayOf(1.0, 2.0, 4.0)
            for (mIdx in 0 until 3) {
                val lag = lagF * mults[mIdx]
                val l0 = lag.toInt()
                val frac = lag - l0
                var dot = 0.0
                var count = 0
                val limit = envLen - l0 - 1
                var t = 0
                while (t < limit) {
                    val fDelayed = flux[t + l0] * (1.0 - frac) + flux[t + l0 + 1] * frac
                    dot += flux[t].toDouble() * fDelayed
                    count++
                    t++
                }
                if (count > 0) {
                    val norm = (dot / count.toDouble()) * (envLen.toDouble() / fluxSumSq)
                    acc += norm * weights[mIdx]
                }
            }
            // Gentle perceptual tempo prior centered around 118 BPM (favor 84..152 over 64 / 256 octaves)
            val logDist = (kotlin.math.ln(bpmCand / 118.0) / kotlin.math.ln(2.0))
            val prior = exp(-(logDist * logDist) / (2.0 * 0.58 * 0.58))
            return acc * (0.78 + 0.22 * prior)
        }

        // Coarse search 68..184 BPM in 0.5 BPM steps
        var bestBpm = 120.0
        var bestScore = -1.0
        var secondScore = 0.0
        var cand = 68.0
        while (cand <= 184.0) {
            val sc = evalCombScore(cand)
            if (sc > bestScore) {
                secondScore = bestScore
                bestScore = sc
                bestBpm = cand
            } else if (sc > secondScore && abs(cand - bestBpm) > 4.0) {
                secondScore = sc
            }
            cand += 0.5
        }
        if (bestScore <= 0.02) return null

        // Fine refinement +-1.5 BPM in 0.125 BPM steps
        var fineBestBpm = bestBpm
        var fineBestScore = bestScore
        var fc = (bestBpm - 1.5).coerceAtLeast(60.0)
        val fEnd = (bestBpm + 1.5).coerceAtMost(195.0)
        while (fc <= fEnd) {
            val sc = evalCombScore(fc)
            if (sc > fineBestScore) {
                fineBestScore = sc
                fineBestBpm = fc
            }
            fc += 0.125
        }

        // Octave check (prefer fundamental pulse if half/double scores >= 94% and sits in core range)
        val halfBpm = fineBestBpm * 0.5
        val dblBpm = fineBestBpm * 2.0
        if (fineBestBpm < 86.0 && dblBpm in 90.0..172.0) {
            val dblSc = evalCombScore(dblBpm)
            if (dblSc >= fineBestScore * 0.90) {
                fineBestBpm = dblBpm
                fineBestScore = dblSc
            }
        } else if (fineBestBpm > 162.0 && halfBpm in 80.0..115.0) {
            val halfSc = evalCombScore(halfBpm)
            if (halfSc >= fineBestScore * 0.92) {
                fineBestBpm = halfBpm
                fineBestScore = halfSc
            }
        }

        // Downbeat phase alignment modulo winning beat period
        val beatLag = envRate * 60.0 / fineBestBpm
        val bins = max(8, beatLag.roundToInt())
        val phaseHist = DoubleArray(bins)
        for (h in 0 until envLen) {
            val pIdx = (((h.toDouble() % beatLag) / beatLag) * bins.toDouble()).toInt().coerceIn(0, bins - 1)
            phaseHist[pIdx] += flux[h].toDouble()
        }
        var bestPhaseBin = 0
        var bestPhaseVal = -1.0
        for (p in 0 until bins) {
            if (phaseHist[p] > bestPhaseVal) {
                bestPhaseVal = phaseHist[p]
                bestPhaseBin = p
            }
        }
        val beatMs = 60_000.0 / fineBestBpm
        val localOffsetMs = (bestPhaseBin.toDouble() / bins.toDouble()) * beatMs
        val rawFirstDownbeatMs = (windowStartMs + localOffsetMs.roundToInt()).toLong()
        val wrappedPhaseMs = (((rawFirstDownbeatMs.toDouble() % beatMs) + beatMs) % beatMs).roundToInt().toLong()

        val margin = ((fineBestScore - max(0.0, secondScore)) / max(0.05, fineBestScore)).toFloat()
        val conf = (0.35f + margin * 0.65f + min(0.25f, (fineBestScore * 0.25).toFloat())).coerceIn(0.20f, 0.99f)
        val roundedBpm = ((fineBestBpm * 2.0).roundToInt() / 2.0).toFloat().coerceIn(55f, 210f)
        return BpmDetectionResult(
            bpm = roundedBpm,
            confidence01 = conf,
            firstDownbeatMs = wrappedPhaseMs,
            sourceTag = "AUTO",
        )
    }

    fun detectFromEnvelopeBins(bins: FloatArray, durationMs: Long): BpmDetectionResult? {
        if (bins.size < 64 || durationMs < 6000L) return null
        val envRate = bins.size.toDouble() / (durationMs.toDouble() / 1000.0)
        if (envRate < 4.0) return null
        val flux = FloatArray(bins.size)
        for (i in 1 until bins.size) {
            val d = bins[i] - bins[i - 1]
            flux[i] = if (d > 0f) d else 0f
        }
        var bestBpm = 120.0
        var bestSc = -1.0
        var cand = 75.0
        while (cand <= 170.0) {
            val lagF = envRate * 60.0 / cand
            if (lagF >= 2.0 && lagF < bins.size - 2) {
                val l0 = lagF.toInt()
                var dot = 0.0
                for (t in 0 until bins.size - l0) dot += flux[t] * flux[t + l0]
                if (dot > bestSc) {
                    bestSc = dot
                    bestBpm = cand
                }
            }
            cand += 1.0
        }
        return if (bestSc > 0.05) {
            BpmDetectionResult(bestBpm.roundToInt().toFloat(), 0.42f, 0L, "ENV")
        } else null
    }
}

/**
 * Sample-rate-invariant RBJ 3-band live audio EQ, 128-point stabilized oscilloscope extractor,
 * exact Hann-windowed 16-band Goertzel spectrum analyzer, and unity-centered millibel HAL mapper.
 */
object SenviaLiveAudioEqProcessor {
    val EQ_FREQS_HZ = doubleArrayOf(
        60.0, 110.0, 170.0, 260.0, 380.0, 560.0, 820.0, 1180.0,
        1650.0, 2250.0, 3000.0, 3900.0, 4900.0, 5800.0, 6700.0, 7500.0,
    )

    @Volatile var liveMicEqEnabled: Boolean = true
    @Volatile var liveLowGainDb: Float = 0f
    @Volatile var liveMidGainDb: Float = 0f
    @Volatile var liveHighGainDb: Float = 0f

    private var cachedSr: Int = 0
    private var cachedLowDb: Float = Float.NaN
    private var cachedMidDb: Float = Float.NaN
    private var cachedHighDb: Float = Float.NaN

    private var b0L = 1f; private var b1L = 0f; private var b2L = 0f; private var a1L = 0f; private var a2L = 0f
    private var b0M = 1f; private var b1M = 0f; private var b2M = 0f; private var a1M = 0f; private var a2M = 0f
    private var b0H = 1f; private var b1H = 0f; private var b2H = 0f; private var a1H = 0f; private var a2H = 0f

    private var z1L = 0f; private var z2L = 0f
    private var z1M = 0f; private var z2M = 0f
    private var z1H = 0f; private var z2H = 0f

    @Synchronized
    fun resetFilterState() {
        z1L = 0f; z2L = 0f; z1M = 0f; z2M = 0f; z1H = 0f; z2H = 0f
    }

    @Synchronized
    fun resetFlat() {
        liveLowGainDb = 0f
        liveMidGainDb = 0f
        liveHighGainDb = 0f
        resetFilterState()
    }

    private fun ensureCoeffs(sampleRateHz: Int, lowDb: Float, midDb: Float, highDb: Float) {
        if (sampleRateHz == cachedSr && abs(lowDb - cachedLowDb) < 0.05f && abs(midDb - cachedMidDb) < 0.05f && abs(highDb - cachedHighDb) < 0.05f) {
            return
        }
        if (sampleRateHz != cachedSr) {
            resetFilterState()
        }
        cachedSr = sampleRateHz
        cachedLowDb = lowDb
        cachedMidDb = midDb
        cachedHighDb = highDb
        val sr = sampleRateHz.coerceIn(8000, 192000).toDouble()

        // Low shelf @ 220 Hz
        run {
            val a = 10.0.pow(lowDb.toDouble() / 40.0)
            val w0 = 2.0 * PI * 220.0 / sr
            val cs = cos(w0); val alpha = sin(w0) * 0.70710678
            val sa = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cs + sa
            b0L = (a * ((a + 1.0) - (a - 1.0) * cs + sa) / a0).toFloat()
            b1L = (2.0 * a * ((a - 1.0) - (a + 1.0) * cs) / a0).toFloat()
            b2L = (a * ((a + 1.0) - (a - 1.0) * cs - sa) / a0).toFloat()
            a1L = (-2.0 * ((a - 1.0) + (a + 1.0) * cs) / a0).toFloat()
            a2L = (((a + 1.0) + (a - 1.0) * cs - sa) / a0).toFloat()
        }
        // Mid peaking @ 1100 Hz (Q = 0.85)
        run {
            val a = 10.0.pow(midDb.toDouble() / 40.0)
            val w0 = 2.0 * PI * 1100.0 / sr
            val cs = cos(w0); val alpha = sin(w0) / (2.0 * 0.85)
            val a0 = 1.0 + alpha / a
            b0M = ((1.0 + alpha * a) / a0).toFloat()
            b1M = ((-2.0 * cs) / a0).toFloat()
            b2M = ((1.0 - alpha * a) / a0).toFloat()
            a1M = ((-2.0 * cs) / a0).toFloat()
            a2M = ((1.0 - alpha / a) / a0).toFloat()
        }
        // High shelf @ 3600 Hz
        run {
            val a = 10.0.pow(highDb.toDouble() / 40.0)
            val w0 = 2.0 * PI * min(3600.0, sr * 0.42) / sr
            val cs = cos(w0); val alpha = sin(w0) * 0.70710678
            val sa = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cs + sa
            b0H = (a * ((a + 1.0) + (a - 1.0) * cs + sa) / a0).toFloat()
            b1H = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cs) / a0).toFloat()
            b2H = (a * ((a + 1.0) + (a - 1.0) * cs - sa) / a0).toFloat()
            a1H = (2.0 * ((a - 1.0) - (a + 1.0) * cs) / a0).toFloat()
            a2H = (((a + 1.0) - (a - 1.0) * cs - sa) / a0).toFloat()
        }
    }

    @Synchronized
    fun processLivePcm16InPlace(pcm: ShortArray, length: Int, sampleRateHz: Int) {
        if (!liveMicEqEnabled) return
        val low = liveLowGainDb.coerceIn(-15f, 15f)
        val mid = liveMidGainDb.coerceIn(-15f, 15f)
        val high = liveHighGainDb.coerceIn(-15f, 15f)
        if (abs(low) < 0.05f && abs(mid) < 0.05f && abs(high) < 0.05f) return

        ensureCoeffs(sampleRateHz, low, mid, high)
        val n = min(length, pcm.size)
        for (i in 0 until n) {
            val x = pcm[i] / 32768f
            val yL = b0L * x + z1L; z1L = b1L * x - a1L * yL + z2L; z2L = b2L * x - a2L * yL
            val yM = b0M * yL + z1M; z1M = b1M * yL - a1M * yM + z2M; z2M = b2M * yL - a2M * yM
            val yH = b0H * yM + z1H; z1H = b1H * yM - a1H * yH + z2H; z2H = b2H * yM - a2H * yH
            // Soft-knee saturation guard prevents Short wraparound static on hot EQ boosts
            val limited = if (abs(yH) <= 0.85f) yH else {
                val x2 = yH * yH
                (yH * (27f + x2) / (27f + 9f * x2)).coerceIn(-0.985f, 0.985f)
            }
            pcm[i] = (limited * 32767f).toInt().toShort()
        }
    }

    fun extractStabilizedWave128(pcm: ShortArray, length: Int, outWave128: FloatArray): Float {
        val n = min(length, pcm.size)
        val outLen = min(128, outWave128.size)
        if (n < 4 || outLen <= 0) {
            outWave128.fill(0f)
            return 0f
        }
        val stride = max(1, (n - outLen) / 256)
        var startIdx = 0
        val searchLimit = max(1, n - outLen)
        for (i in 1 until searchLimit) {
            if (pcm[i - 1] < 0 && pcm[i] >= 0) {
                startIdx = i
                break
            }
        }
        var peak = 0f
        for (i in 0 until outLen) {
            val idx = (startIdx + i * stride).coerceIn(0, n - 1)
            val s = (pcm[idx] / 32768f).coerceIn(-1f, 1f)
            outWave128[i] = s
            val av = abs(s)
            if (av > peak) peak = av
        }
        return peak
    }

    fun computeExactBands16(
        pcm: ShortArray,
        length: Int,
        sampleRateHz: Int,
        outBands16: IntArray? = null,
    ): IntArray {
        val out = outBands16 ?: IntArray(16)
        val n = min(length, pcm.size)
        if (n < 8) {
            out.fill(0)
            return out
        }
        val sr = sampleRateHz.coerceIn(8000, 192000).toDouble()
        val maxWin = if (sr >= 40000.0) 1024 else 512
        val win = min(n, maxWin)
        val winNormDenom = (win / 4).coerceAtLeast(1).toDouble()
        val hannStep = (2.0 * PI) / (win - 1).coerceAtLeast(1).toDouble()
        val windowed = DoubleArray(win)
        for (i in 0 until win) {
            val w = 0.5 * (1.0 - cos(hannStep * i))
            windowed[i] = (pcm[i] / 32768.0) * w
        }
        for (b in 0 until 16) {
            val freq = EQ_FREQS_HZ[b]
            if (freq >= sr * 0.485) {
                out[b] = 0
                continue
            }
            val omega = (2.0 * PI * freq) / sr
            val coeff = 2.0 * cos(omega)
            var s1 = 0.0
            var s2 = 0.0
            for (i in 0 until win) {
                val s0 = windowed[i] + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            val power = (s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(1e-12)
            val mag = sqrt(power) / winNormDenom
            val db = 20.0 * log10(mag + 1e-7) + 62.0
            out[b] = (db * (1000.0 / 62.0)).toInt().coerceIn(0, 1000)
        }
        return out
    }

    /**
     * Maps normalized EQ slider `[0.0 .. 1.0]` so that **`0.50f` ALWAYS maps to exact `0 mB` (0.0 dB unity)**
     * even on asymmetric Android AudioFX HAL ranges such as `[-10000, +1500]`.
     */
    fun mapNormalizedSliderToMillibels(
        norm01: Float,
        minMb: Int,
        maxMb: Int,
        kill: Boolean,
    ): Short {
        if (kill || norm01 <= 0.01f) return minMb.coerceIn(-15000, 15000).toShort()
        val n = norm01.coerceIn(0f, 1f)
        val mb = if (abs(n - 0.5f) < 0.012f) {
            0
        } else if (n > 0.5f) {
            val ceilMb = min(maxMb, 1500).coerceAtLeast(0)
            (((n - 0.5f) / 0.5f) * ceilMb).roundToInt()
        } else {
            val floorMb = max(minMb, -2400).coerceAtMost(0)
            (((0.5f - n) / 0.5f) * floorMb).roundToInt()
        }
        return mb.coerceIn(minMb, maxMb).toShort()
    }
}

/**
 * Side-by-side Dual-Deck Beat Grid & Active Loop Visualizer mounted directly below `decksRow`.
 * Left column aligns under Deck A (Cyan); Right column aligns under Deck B (Gold).
 */
class VdjDualDeckLoopBeatgridView(
    context: Context,
    private val onDeckScrubbed: (isDeckA: Boolean, targetMs: Long) -> Unit = { _, _ -> },
) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF040E13.toInt() }
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat().coerceAtLeast(10f)
        val h = height.toFloat().coerceAtLeast(10f)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        textPaint.typeface = SenviaPreferences.activeTypeface(context)

        canvas.drawRoundRect(0f, 0f, w, h, 8f * d, 8f * d, bgPaint)
        val gap = 4f * d
        val laneW = (w - gap) * 0.5f

        drawDeckLane(canvas, 0f, 0f, laneW, h, d, isDeckA = true)
        drawDeckLane(canvas, laneW + gap, 0f, laneW, h, d, isDeckA = false)
    }

    private fun drawDeckLane(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        lw: Float,
        lh: Float,
        d: Float,
        isDeckA: Boolean,
    ) {
        val ch = if (isDeckA) EngineEarVdjController.channelA else EngineEarVdjController.channelB
        val session = EngineEarVdjController.sessionFor(isDeckA)
        val accent = if (isDeckA) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.ACCENT_GOLD
        val accentFill = if (isDeckA) 0x3338BDF8 else 0x33FACC15
        val loopActive = if (isDeckA) EngineEarVdjController.beatChop.loopActiveA else EngineEarVdjController.beatChop.loopActiveB
        val loopStartMs = if (isDeckA) EngineEarVdjController.beatChop.loopStartMsA else EngineEarVdjController.beatChop.loopStartMsB
        val hotCues = if (isDeckA) EngineEarVdjController.hotCuesMsA else EngineEarVdjController.hotCuesMsB

        panelPaint.color = if (isDeckA) 0xFF07161C.toInt() else 0xFF171307.toInt()
        rect.set(x0, y0, x0 + lw, y0 + lh)
        canvas.drawRoundRect(rect, 7f * d, 7f * d, panelPaint)
        strokePaint.color = if (loopActive) accent else 0x6640606A
        strokePaint.strokeWidth = if (loopActive) 1.5f * d else 1.0f * d
        canvas.drawRoundRect(rect, 7f * d, 7f * d, strokePaint)

        val pad = 4f * d
        val hdrH = 14f * d
        val gridTop = y0 + hdrH + 2f * d
        val gridBot = y0 + lh - 12f * d
        val gridH = max(12f * d, gridBot - gridTop)
        val midY = (gridTop + gridBot) * 0.5f
        val innerX0 = x0 + pad
        val innerW = max(10f, lw - pad * 2f)

        val effBpm = ch.effectiveBpm.coerceIn(50f, 240f)
        val beatMs = 60_000.0 / effBpm.toDouble()
        val loopBars = EngineEarVdjController.beatChop.loopBars.coerceAtLeast(1)
        val loopDurMs = (beatMs * 4.0 * loopBars).coerceAtLeast(beatMs)
        val totalDurMs = if (session.durationMs > 200L) session.durationMs.toDouble() else max(loopDurMs * 2.0, 16_000.0)
        val curPosMs = session.positionMs().toDouble().coerceIn(0.0, totalDurMs)

        // Header line: deck badge + detected/manual BPM + loop state
        textPaint.textSize = 8.0f * d
        textPaint.color = accent
        val bpmSrc = if (session.detectedTrackBpm != null) "[AUTO]" else "[MAN]"
        val loopTag = if (loopActive) "LOOP ${loopBars}B ●" else "${loopBars}B LOOP"
        canvas.drawText(
            String.format(Locale.US, "%s %.1f %s • %s", if (isDeckA) "A" else "B", effBpm, bpmSrc, loopTag),
            innerX0 + 1f * d,
            y0 + 10.5f * d,
            textPaint,
        )

        // Waveform envelope across full track width (or subtle flat baseline)
        val bins = session.envelopeBins256
        fillPaint.color = if (isDeckA) 0x55229AB8 else 0x55C8A227
        val bars = 48
        val barW = (innerW / bars.toFloat())
        for (i in 0 until bars) {
            val e = if (bins != null && bins.isNotEmpty()) {
                val bi = ((i.toFloat() / bars) * (bins.size - 1)).toInt().coerceIn(0, bins.lastIndex)
                bins[bi].coerceIn(0.06f, 1.0f)
            } else {
                if (session.isPlaying) {
                    (0.18f + 0.35f * abs(sin((curPosMs * 0.004 + i * 0.45))).toFloat())
                } else 0.08f
            }
            val half = e * gridH * 0.46f
            val bx = innerX0 + i * barW
            canvas.drawRect(bx + 0.4f * d, midY - half, bx + max(1.2f * d, barW - 0.8f * d), midY + half, fillPaint)
        }

        // Quantized Beat & Bar Gridlines aligned to detected downbeat phase
        val phaseMs = ch.phaseOffsetMs.toDouble()
        val visBeats = (totalDurMs / beatMs).coerceIn(4.0, 64.0)
        val strideBeats = when {
            visBeats > 40.0 -> 4
            visBeats > 20.0 -> 2
            else -> 1
        }
        var bIdx = 0
        while (true) {
            val tMs = phaseMs + bIdx * beatMs
            if (tMs > totalDurMs) break
            if (tMs >= 0.0) {
                val bx = innerX0 + ((tMs / totalDurMs) * innerW).toFloat()
                val isBar = (bIdx % 4 == 0)
                strokePaint.color = if (isBar) 0x99E2E8F0.toInt() else 0x3394A3B8
                strokePaint.strokeWidth = if (isBar) 1.2f * d else 0.7f * d
                canvas.drawLine(bx, gridTop, bx, gridBot, strokePaint)
            }
            bIdx += strideBeats
        }

        // Active Loop Span Overlay & 16-slice loop markers
        val loopX0 = innerX0 + ((loopStartMs.toDouble().coerceIn(0.0, totalDurMs) / totalDurMs) * innerW).toFloat()
        val loopX1 = innerX0 + (((loopStartMs.toDouble() + loopDurMs).coerceIn(0.0, totalDurMs) / totalDurMs) * innerW).toFloat()
            .coerceAtLeast(loopX0 + 8f * d)
        val clampedX1 = loopX1.coerceAtMost(innerX0 + innerW)
        fillPaint.color = if (loopActive) accentFill else 0x1AFFFFFF
        canvas.drawRect(loopX0, gridTop, clampedX1, gridBot, fillPaint)
        strokePaint.color = accent
        strokePaint.strokeWidth = if (loopActive) 1.8f * d else 1.0f * d
        canvas.drawRect(loopX0, gridTop, clampedX1, gridBot, strokePaint)

        // Internal 16 slice ticks inside the loop span
        if (clampedX1 - loopX0 > 24f * d) {
            val stepW = (clampedX1 - loopX0) / 16f
            strokePaint.color = if (loopActive) (accent and 0x00FFFFFF) or 0x66000000 else 0x33FFFFFF
            strokePaint.strokeWidth = 0.7f * d
            for (s in 1 until 16) {
                val sx = loopX0 + s * stepW
                canvas.drawLine(sx, gridTop + gridH * 0.65f, sx, gridBot, strokePaint)
            }
        }

        // Hot Cue flags C1..C4
        for (slot in 0 until 4) {
            val cMs = hotCues[slot]
            if (cMs >= 0) {
                val cx = innerX0 + ((cMs.toDouble().coerceIn(0.0, totalDurMs) / totalDurMs) * innerW).toFloat()
                fillPaint.color = 0xFFF472B6.toInt()
                canvas.drawCircle(cx, gridTop + 3.5f * d, 2.5f * d, fillPaint)
            }
        }

        // Live Playhead Cursor
        val playX = innerX0 + ((curPosMs / totalDurMs) * innerW).toFloat()
        strokePaint.color = 0xFFFFFFFF.toInt()
        strokePaint.strokeWidth = 1.9f * d
        canvas.drawLine(playX, gridTop - 1f * d, playX, gridBot + 1f * d, strokePaint)

        // Bottom caption: loop span timing
        textPaint.textSize = 7.4f * d
        textPaint.color = 0xB8CBE3EA.toInt()
        val endSec = ((loopStartMs.toDouble() + loopDurMs).coerceAtMost(totalDurMs) / 1000.0)
        canvas.drawText(
            String.format(Locale.US, "IN %.1fs ── OUT %.1fs  |  NOW %.1fs", loopStartMs / 1000.0, endSec, curPosMs / 1000.0),
            innerX0 + 1f * d,
            y0 + lh - 2.6f * d,
            textPaint,
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val half = width * 0.5f
                val isDeckA = event.x < half
                val frac = if (isDeckA) {
                    (event.x / half.coerceAtLeast(1f)).coerceIn(0f, 1f)
                } else {
                    ((event.x - half) / half.coerceAtLeast(1f)).coerceIn(0f, 1f)
                }
                val session = EngineEarVdjController.sessionFor(isDeckA)
                val dur = session.durationMs
                if (dur > 200L) {
                    val targetMs = (dur * frac).toLong().coerceIn(0L, dur - 1L)
                    onDeckScrubbed(isDeckA, targetMs)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
