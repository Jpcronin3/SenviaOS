package com.senvia.workspace.audio

import android.media.audiofx.Visualizer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// === BEGIN SENVIA_PATCH_176_CUMULATIVE_TOPLEVEL ===
enum class StudioGenrePreset(val code: Int, val label: String) {
    DEEP_HOUSE(0, "DEEP HOUSE"),
    BLUES_12BAR(1, "12-BAR BLUES");

    companion object {
        @JvmStatic
        fun fromCode(code: Int): StudioGenrePreset =
            if (code == 1) BLUES_12BAR else DEEP_HOUSE
    }
}

/**
 * Atomic non-overwriting file manager for EngineEar recordings, MIDI exports, and stem bounces.
 * Guarantees existing takes are never truncated when pressing Record repeatedly.
 */
object EngineEarSafeArchive {
    private val sessionSeq = AtomicInteger(1)

    @JvmStatic
    fun resolveDir(baseDir: File, category: String = "recordings"): File {
        val dir = File(baseDir, "EngineEar/$category")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    @JvmStatic
    fun nextUniqueTargetFile(
        baseDir: File,
        category: String = "recordings",
        prefix: String = "rec",
        extension: String = "wav"
    ): File {
        val dir = resolveDir(baseDir, category)
        val ext = extension.trimStart('.')
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val seq = sessionSeq.getAndIncrement()
        var candidate = File(dir, String.format(Locale.US, "%s_%s_%04d.%s", prefix, stamp, seq, ext))
        var bump = 1
        while (candidate.exists() || File(dir, "${candidate.name}.part").exists()) {
            candidate = File(dir, String.format(Locale.US, "%s_%s_%04d_%d.%s", prefix, stamp, seq, bump++, ext))
        }
        return candidate
    }

    @JvmStatic
    fun openStagingPartFile(finalTarget: File): File {
        finalTarget.parentFile?.let { if (!it.exists()) it.mkdirs() }
        return File(finalTarget.parentFile, "${finalTarget.name}.part")
    }

    @JvmStatic
    fun commitStagingRecording(
        baseDir: File,
        stagingPart: File,
        finalTarget: File,
        durationMs: Long,
        sampleRate: Int = 44100
    ): File {
        var safeDest = finalTarget
        if (safeDest.exists()) {
            safeDest = nextUniqueTargetFile(baseDir, safeDest.parentFile?.name ?: "recordings", "rec_rescued", safeDest.extension)
        }
        val committed = if (stagingPart.renameTo(safeDest)) safeDest else stagingPart
        try {
            val manifest = File(resolveDir(baseDir, "meta"), "engine_ear_manifest.jsonl")
            FileOutputStream(manifest, true).use { fos ->
                val entry = "{\"ts\":${System.currentTimeMillis()},\"file\":\"${committed.name}\"," +
                    "\"bytes\":${committed.length()},\"duration_ms\":$durationMs,\"sr\":$sampleRate}\n"
                fos.write(entry.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
        } catch (_: Throwable) {}
        return committed
    }

    /** Writes mono or stereo 16-bit PCM safely without ever overwriting an older recording. */
    @JvmStatic
    fun savePcm16WavAtomically(
        baseDir: File,
        pcm16Interleaved: ShortArray,
        channels: Int = 2,
        sampleRate: Int = 44100,
        prefix: String = "rec"
    ): File {
        val target = nextUniqueTargetFile(baseDir, "recordings", prefix, "wav")
        val part = openStagingPartFile(target)
        val dataBytes = pcm16Interleaved.size * 2
        val byteRate = sampleRate * channels * 2
        val blockAlign = (channels * 2).toShort()

        FileOutputStream(part, false).use { fos ->
            val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
            hdr.putInt(36 + dataBytes)
            hdr.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            hdr.putInt(16)
            hdr.putShort(1) // PCM
            hdr.putShort(channels.toShort())
            hdr.putInt(sampleRate)
            hdr.putInt(byteRate)
            hdr.putShort(blockAlign)
            hdr.putShort(16)
            hdr.put("data".toByteArray(Charsets.US_ASCII))
            hdr.putInt(dataBytes)
            fos.write(hdr.array())

            val pcmBuf = ByteBuffer.allocate(min(8192, dataBytes)).order(ByteOrder.LITTLE_ENDIAN)
            var idx = 0
            while (idx < pcm16Interleaved.size) {
                pcmBuf.clear()
                val chunkShorts = min(pcmBuf.capacity() / 2, pcm16Interleaved.size - idx)
                for (s in 0 until chunkShorts) {
                    pcmBuf.putShort(pcm16Interleaved[idx + s])
                }
                fos.write(pcmBuf.array(), 0, chunkShorts * 2)
                idx += chunkShorts
            }
            fos.fd.sync()
        }
        val durMs = ((pcm16Interleaved.size / max(1, channels)) * 1000L) / max(1, sampleRate)
        return commitStagingRecording(baseDir, part, target, durMs, sampleRate)
    }
}

/**
 * 16-Band Log-Spaced Systemwide + Internal EQ Analyzer (25 Hz .. 20 kHz).
 * Supports Android Session 0 (systemwide mix) and direct PCM / AudioPlaybackCapture blocks.
 */
class SystemWideSpectrumBridge(private val sampleRate: Int = 44100) {
    val bandDb = FloatArray(16) { -90f }
    val bandNorm = FloatArray(16) { 0f }

    @Volatile
    var isSystemSessionZeroActive: Boolean = false
        private set

    private var globalVisualizer: Visualizer? = null
    private val bandEdgesHz = floatArrayOf(
        25f, 45f, 75f, 120f, 190f, 300f, 470f, 730f,
        1150f, 1800f, 2800f, 4200f, 6200f, 9000f, 12800f, 16500f, 20000f
    )

    fun setSystemWideEnabled(enable: Boolean): Boolean {
        if (!enable) {
            stopSystemWideCapture()
            return false
        }
        if (isSystemSessionZeroActive) return true
        return try {
            val range = Visualizer.getCaptureSizeRange()
            val capSize = min(1024, range[1]).coerceAtLeast(range[0])
            val viz = Visualizer(0) // Global output mix session 0
            viz.captureSize = capSize
            viz.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        if (fft != null && fft.size >= 32) {
                            val srHz = if (samplingRate > 100000) samplingRate / 1000 else sampleRate
                            ingestVisualizerFftBytes(fft, srHz)
                        }
                    }
                },
                Visualizer.getMaxCaptureRate() / 2,
                false,
                true
            )
            viz.enabled = true
            globalVisualizer = viz
            isSystemSessionZeroActive = true
            true
        } catch (_: Throwable) {
            isSystemSessionZeroActive = false
            false
        }
    }

    fun stopSystemWideCapture() {
        try {
            globalVisualizer?.enabled = false
            globalVisualizer?.release()
        } catch (_: Throwable) {}
        globalVisualizer = null
        isSystemSessionZeroActive = false
    }

    fun ingestVisualizerFftBytes(fft: ByteArray, srHz: Int = sampleRate) {
        val nBins = fft.size / 2
        if (nBins <= 2) return
        val binHz = (srHz * 0.5f) / nBins.toFloat()

        for (b in 0 until 16) {
            val lo = max(1, (bandEdgesHz[b] / binHz).toInt())
            val hi = min(nBins - 1, max(lo, (bandEdgesHz[b + 1] / binHz).toInt()))
            var sumSq = 0f
            var cnt = 0
            for (k in lo..hi) {
                val re = fft[2 * k].toFloat() / 128f
                val im = fft[2 * k + 1].toFloat() / 128f
                sumSq += (re * re + im * im)
                cnt++
            }
            val rms = if (cnt > 0) sqrt(sumSq / cnt) else 0f
            pushBandMagnitude(b, rms)
        }
    }

    /** Allocation-free 16-band Goertzel analyzer for internal synth, mic, or AudioPlaybackCapture PCM. */
    fun ingestPcmBlock(pcmMono: FloatArray, frameCount: Int = pcmMono.size) {
        val n = min(frameCount, pcmMono.size)
        if (n <= 16) return
        val invN = 2.0f / n.toFloat()

        for (b in 0 until 16) {
            val centerHz = sqrt(bandEdgesHz[b] * bandEdgesHz[b + 1])
            val w = (2.0 * Math.PI * centerHz / sampleRate.toDouble()).toFloat()
            val coeff = 2.0f * cos(w)
            var s1 = 0f
            var s2 = 0f
            for (i in 0 until n) {
                val s0 = pcmMono[i] + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            val power = max(0f, s1 * s1 + s2 * s2 - coeff * s1 * s2)
            pushBandMagnitude(b, sqrt(power) * invN)
        }
    }

    private fun pushBandMagnitude(band: Int, mag: Float) {
        val rawDb = if (mag <= 1e-5f) -90f else (20.0 * log10(mag.toDouble())).toFloat()
        val prev = bandDb[band]
        val alpha = if (rawDb > prev) 0.45f else 0.14f
        bandDb[band] = (prev + alpha * (rawDb - prev)).coerceIn(-90f, 6f)
        bandNorm[band] = ((bandDb[band] + 72f) / 72f).coerceIn(0f, 1f)
    }
}

/**
 * Reference-sample sound matcher with anti-false-positive Cat Meow veto gates.
 * Supports enrolling real 16-bit PCM WAV reference files from `EngineEar/reference_samples/`.
 */
class ReferenceSoundMatcher(private val sampleRate: Int = 44100) {

    data class SoundArchetype(
        val id: String,
        val label: String,
        val template16: FloatArray,
        val minCosineSim: Float,
        val maxLowChestRatio: Float,   // Vetoes Cat when human chest/bass energy (<190Hz) is present
        val minTonalProminence: Float, // Peak-to-mean ratio to reject broadband hiss/rustle
        val minConsecutiveFrames: Int,
        val isNegativeVetoClass: Boolean = false
    )

    data class MatchVerdict(
        val matchedId: String?,
        val matchedLabel: String,
        val similarity: Float
    )

    private val archetypes = ArrayList<SoundArchetype>(8)
    private val frameStreaks = HashMap<String, Int>()
    private val scratchVec = FloatArray(16)

    init {
        resetToCalibratedDefaults()
    }

    private fun l2Normalize(src: FloatArray): FloatArray {
        var s = 0f
        for (v in src) s += v * v
        val inv = if (s > 1e-8f) 1.0f / sqrt(s) else 1.0f
        return FloatArray(16) { i -> if (i < src.size) src[i] * inv else 0f }
    }

    fun resetToCalibratedDefaults() {
        archetypes.clear()
        frameStreaks.clear()

        // 1. Calibrated Cat Meow: Strong F0 (500..950Hz, bands 7..8) + 2F0/3F0 harmonics (bands 9..10),
        //    near-zero <190Hz chest energy, 4-frame persistence (~180ms+)
        archetypes.add(
            SoundArchetype(
                id = "cat_meow",
                label = "Cat Meow",
                template16 = l2Normalize(floatArrayOf(
                    0.00f, 0.00f, 0.01f, 0.02f, 0.04f, 0.12f, 0.38f, 0.88f,
                    0.96f, 0.66f, 0.42f, 0.18f, 0.06f, 0.02f, 0.01f, 0.00f
                )),
                minCosineSim = 0.88f,
                maxLowChestRatio = 0.14f,
                minTonalProminence = 2.35f,
                minConsecutiveFrames = 4
            )
        )

        // 2. Negative Veto Archetype: Human Speech Vowel ('ah'/'eh' F0=110..220Hz + F1/F2 formants)
        //    Prevents human voice or singing from ever triggering Cat Meow
        archetypes.add(
            SoundArchetype(
                id = "human_speech_veto",
                label = "Speech / Vocal",
                template16 = l2Normalize(floatArrayOf(
                    0.04f, 0.18f, 0.52f, 0.78f, 0.65f, 0.58f, 0.72f, 0.64f,
                    0.48f, 0.34f, 0.22f, 0.12f, 0.05f, 0.02f, 0.01f, 0.00f
                )),
                minCosineSim = 0.80f,
                maxLowChestRatio = 1.00f,
                minTonalProminence = 1.45f,
                minConsecutiveFrames = 2,
                isNegativeVetoClass = true
            )
        )

        // 3. Dog Bark (Low-mid punch 180..900 Hz, rapid burst)
        archetypes.add(
            SoundArchetype(
                id = "dog_bark",
                label = "Dog Bark",
                template16 = l2Normalize(floatArrayOf(
                    0.02f, 0.10f, 0.32f, 0.68f, 0.92f, 0.86f, 0.64f, 0.38f,
                    0.20f, 0.10f, 0.04f, 0.02f, 0.01f, 0.00f, 0.00f, 0.00f
                )),
                minCosineSim = 0.86f,
                maxLowChestRatio = 0.55f,
                minTonalProminence = 1.90f,
                minConsecutiveFrames = 2
            )
        )

        // 4. Kick / Sub Bass Pulse
        archetypes.add(
            SoundArchetype(
                id = "sub_kick",
                label = "Sub / Kick",
                template16 = l2Normalize(floatArrayOf(
                    0.82f, 0.96f, 0.74f, 0.35f, 0.12f, 0.04f, 0.02f, 0.01f,
                    0.00f, 0.00f, 0.00f, 0.00f, 0.00f, 0.00f, 0.00f, 0.00f
                )),
                minCosineSim = 0.86f,
                maxLowChestRatio = 1.00f,
                minTonalProminence = 2.40f,
                minConsecutiveFrames = 1
            )
        )
    }

    /**
     * Enrolls a real 16-bit PCM WAV sample file from disk by averaging its active 16-band spectrum,
     * allowing custom field recordings to replace or refine default reference templates.
     */
    fun enrollReferenceWavSample(
        id: String,
        label: String,
        wavFile: File,
        minCosineSim: Float = 0.88f,
        maxLowChestRatio: Float = if (id == "cat_meow") 0.14f else 0.85f,
        minTonalProminence: Float = 2.20f,
        minConsecutiveFrames: Int = 3,
        isNegativeVetoClass: Boolean = false
    ): Boolean {
        if (!wavFile.exists() || wavFile.length() <= 128L) return false
        return try {
            val bytes = FileInputStream(wavFile).use { it.readBytes() }
            if (bytes.size <= 44) return false
            val pcmCount = (bytes.size - 44) / 2
            val bb = ByteBuffer.wrap(bytes, 44, pcmCount * 2).order(ByteOrder.LITTLE_ENDIAN)
            val analyzer = SystemWideSpectrumBridge(sampleRate)
            val accum = FloatArray(16)
            val block = FloatArray(1024)
            var activeBlocks = 0
            var idx = 0
            while (idx + 1024 <= pcmCount) {
                var rms = 0f
                for (i in 0 until 1024) {
                    val s = bb.getShort((idx + i) * 2) / 32768f
                    block[i] = s
                    rms += s * s
                }
                rms = sqrt(rms / 1024f)
                if (rms > 0.015f) {
                    analyzer.ingestPcmBlock(block, 1024)
                    for (b in 0 until 16) accum[b] += analyzer.bandNorm[b]
                    activeBlocks++
                }
                idx += 512
            }
            if (activeBlocks == 0) return false
            val normTemplate = l2Normalize(accum)
            archetypes.removeAll { it.id == id }
            archetypes.add(
                SoundArchetype(
                    id = id,
                    label = label,
                    template16 = normTemplate,
                    minCosineSim = minCosineSim,
                    maxLowChestRatio = maxLowChestRatio,
                    minTonalProminence = minTonalProminence,
                    minConsecutiveFrames = minConsecutiveFrames,
                    isNegativeVetoClass = isNegativeVetoClass
                )
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Evaluates current 16-band spectrum frame with anti-false-positive harmonic & chest-energy vetoes. */
    fun evaluateSpectrum16(bandNorm: FloatArray): MatchVerdict {
        if (bandNorm.size < 16) return MatchVerdict(null, "Idle", 0f)

        var totalEnergy = 0f
        var lowChestEnergy = 0f
        var peakBand = 0f
        var sumSq = 0f

        for (b in 0 until 16) {
            val v = max(0f, bandNorm[b])
            scratchVec[b] = v
            totalEnergy += v
            if (b <= 3) lowChestEnergy += v
            if (v > peakBand) peakBand = v
            sumSq += v * v
        }

        // Silence floor gate
        if (totalEnergy < 0.85f || peakBand < 0.18f || sumSq <= 1e-6f) {
            frameStreaks.clear()
            return MatchVerdict(null, "Quiet", 0f)
        }

        val invNorm = 1.0f / sqrt(sumSq)
        for (b in 0 until 16) scratchVec[b] *= invNorm

        val meanBand = totalEnergy / 16f
        val tonalProminence = if (meanBand > 1e-5f) peakBand / meanBand else 0f
        val lowChestRatio = lowChestEnergy / totalEnergy

        // Check negative speech/vocal veto first so conversational vowels never accumulate Cat streaks
        for (arch in archetypes) {
            if (arch.isNegativeVetoClass) {
                var dot = 0f
                for (b in 0 until 16) dot += scratchVec[b] * arch.template16[b]
                if (dot >= arch.minCosineSim && lowChestRatio > 0.16f) {
                    frameStreaks["cat_meow"] = 0
                }
            }
        }

        var bestConfirmed: SoundArchetype? = null
        var bestSim = 0f

        for (arch in archetypes) {
            if (arch.isNegativeVetoClass) continue
            var dot = 0f
            for (b in 0 until 16) dot += scratchVec[b] * arch.template16[b]

            val passesGates = (dot >= arch.minCosineSim) &&
                (lowChestRatio <= arch.maxLowChestRatio) &&
                (tonalProminence >= arch.minTonalProminence)

            val streak = if (passesGates) (frameStreaks[arch.id] ?: 0) + 1 else 0
            frameStreaks[arch.id] = streak

            if (passesGates && streak >= arch.minConsecutiveFrames && dot > bestSim) {
                bestSim = dot
                bestConfirmed = arch
            }
        }

        return if (bestConfirmed != null) {
            MatchVerdict(bestConfirmed.id, bestConfirmed.label, bestSim)
        } else {
            MatchVerdict(null, "---", 0f)
        }
    }
}

object MidiStepCodec {
    const val GATE_1_16 = 1
    const val GATE_1_8  = 2
    const val GATE_1_4  = 4
    const val GATE_1_2  = 8

    private const val MASK_7BIT = 0x7F
    private const val MASK_4BIT = 0x0F
    private const val BIT_TIE   = 1 shl 18

    @JvmStatic
    fun pack(pitch: Int, velocity: Int, gateSteps: Int, isTieContinuation: Boolean = false): Int {
        val p = pitch and MASK_7BIT
        val v = velocity and MASK_7BIT
        val g = gateSteps.coerceIn(1, 15) and MASK_4BIT
        val tie = if (isTieContinuation) BIT_TIE else 0
        return p or (v shl 7) or (g shl 14) or tie
    }

    @JvmStatic
    fun unpackPitch(cell: Int): Int = cell and MASK_7BIT

    @JvmStatic
    fun unpackVelocity(cell: Int): Int = (cell ushr 7) and MASK_7BIT

    @JvmStatic
    fun unpackGateSteps(cell: Int): Int = ((cell ushr 14) and MASK_4BIT).coerceAtLeast(1)

    @JvmStatic
    fun isTieContinuation(cell: Int): Boolean = (cell and BIT_TIE) != 0

    @JvmStatic
    fun isTrigger(cell: Int): Boolean = unpackVelocity(cell) > 0 && !isTieContinuation(cell)

    @JvmStatic
    fun writeNoteSpan(laneGrid: IntArray, startStep: Int, pitch: Int, velocity: Int, gateSteps: Int) {
        if (laneGrid.isEmpty()) return
        val totalSteps = laneGrid.size
        val idx0 = ((startStep % totalSteps) + totalSteps) % totalSteps

        val prevGate = unpackGateSteps(laneGrid[idx0])
        for (offset in 1 until prevGate) {
            val clearIdx = (idx0 + offset) % totalSteps
            if (isTieContinuation(laneGrid[clearIdx])) laneGrid[clearIdx] = 0
        }

        if (velocity <= 0) {
            laneGrid[idx0] = 0
            return
        }

        val clampedGate = gateSteps.coerceIn(1, 8)
        laneGrid[idx0] = pack(pitch, velocity, clampedGate, isTieContinuation = false)
        for (offset in 1 until clampedGate) {
            val tieIdx = (idx0 + offset) % totalSteps
            laneGrid[tieIdx] = pack(pitch, velocity, 1, isTieContinuation = true)
        }
    }
}

object EngineEarEqTaper {
    const val MAX_EQ_DB = 12.0f

    @JvmStatic
    fun sliderToEqDb(u: Float, maxDb: Float = MAX_EQ_DB): Float =
        (u.coerceIn(0.0f, 1.0f) - 0.5f) * 2.0f * maxDb

    @JvmStatic
    fun eqDbToSlider(db: Float, maxDb: Float = MAX_EQ_DB): Float =
        ((db / (2.0f * maxDb)) + 0.5f).coerceIn(0.0f, 1.0f)

    @JvmStatic
    fun sliderToFxSend(u: Float, maxSendLinear: Float = 0.707f): Float {
        val c = u.coerceIn(0.0f, 1.0f)
        return if (c < 0.01f) 0.0f else c * c * c * maxSendLinear
    }
}

class LaneThreeBandEq(private val sampleRate: Float = 44100f) {
    private val coeffs = FloatArray(15)
    private val zState = FloatArray(6)

    init { updateFromSliders(0.5f, 0.5f, 0.5f) }

    fun updateFromSliders(lowSlider: Float, midSlider: Float, highSlider: Float) {
        computeLowShelf(0, 110f, EngineEarEqTaper.sliderToEqDb(lowSlider))
        computePeaking(5, 1100f, 1.0f, EngineEarEqTaper.sliderToEqDb(midSlider))
        computeHighShelf(10, 6500f, EngineEarEqTaper.sliderToEqDb(highSlider))
    }

    private fun setBypass(offset: Int) {
        coeffs[offset] = 1.0f; coeffs[offset + 1] = 0.0f; coeffs[offset + 2] = 0.0f
        coeffs[offset + 3] = 0.0f; coeffs[offset + 4] = 0.0f
    }

    private fun computePeaking(offset: Int, freq: Float, q: Float, dbGain: Float) {
        if (abs(dbGain) < 0.05f) { setBypass(offset); return }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0f * q)
        val invA0 = 1.0f / (1.0f + alpha / a)
        coeffs[offset] = (1.0f + alpha * a) * invA0
        coeffs[offset + 1] = (-2.0f * cosW0) * invA0
        coeffs[offset + 2] = (1.0f - alpha * a) * invA0
        coeffs[offset + 3] = (-2.0f * cosW0) * invA0
        coeffs[offset + 4] = (1.0f - alpha / a) * invA0
    }

    private fun computeLowShelf(offset: Int, freq: Float, dbGain: Float) {
        if (abs(dbGain) < 0.05f) { setBypass(offset); return }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))
        val ap1 = a + 1.0f; val am1 = a - 1.0f
        val invA0 = 1.0f / (ap1 + am1 * cosW0 + twoSqrtAAlpha)
        coeffs[offset] = (a * (ap1 - am1 * cosW0 + twoSqrtAAlpha)) * invA0
        coeffs[offset + 1] = (2.0f * a * (am1 - ap1 * cosW0)) * invA0
        coeffs[offset + 2] = (a * (ap1 - am1 * cosW0 - twoSqrtAAlpha)) * invA0
        coeffs[offset + 3] = (-2.0f * (am1 + ap1 * cosW0)) * invA0
        coeffs[offset + 4] = (ap1 + am1 * cosW0 - twoSqrtAAlpha) * invA0
    }

    private fun computeHighShelf(offset: Int, freq: Float, dbGain: Float) {
        if (abs(dbGain) < 0.05f) { setBypass(offset); return }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))
        val ap1 = a + 1.0f; val am1 = a - 1.0f
        val invA0 = 1.0f / (ap1 - am1 * cosW0 + twoSqrtAAlpha)
        coeffs[offset] = (a * (ap1 + am1 * cosW0 + twoSqrtAAlpha)) * invA0
        coeffs[offset + 1] = (-2.0f * a * (am1 + ap1 * cosW0)) * invA0
        coeffs[offset + 2] = (a * (ap1 + am1 * cosW0 - twoSqrtAAlpha)) * invA0
        coeffs[offset + 3] = (2.0f * (am1 - ap1 * cosW0)) * invA0
        coeffs[offset + 4] = (ap1 - am1 * cosW0 - twoSqrtAAlpha) * invA0
    }

    fun processInPlace(buffer: FloatArray, frameCount: Int = buffer.size) {
        for (band in 0..2) {
            val cOff = band * 5
            val b0 = coeffs[cOff]; val b1 = coeffs[cOff + 1]; val b2 = coeffs[cOff + 2]
            val a1 = coeffs[cOff + 3]; val a2 = coeffs[cOff + 4]
            if (b0 == 1.0f && b1 == 0.0f && a1 == 0.0f) continue
            val sOff = band * 2
            var z1 = zState[sOff]; var z2 = zState[sOff + 1]
            for (i in 0 until frameCount) {
                val x = buffer[i]
                val y = b0 * x + z1
                z1 = b1 * x - a1 * y + z2
                z2 = b2 * x - a2 * y
                buffer[i] = y
            }
            zState[sOff] = z1; zState[sOff + 1] = z2
        }
    }
}

object BluesProgressionGenerator {
    private val QUICK_CHANGE_12BAR = intArrayOf(0, 5, 0, 0, 5, 5, 0, 0, 7, 5, 0, 7)
    private const val STEPS_PER_BAR = 16

    @JvmStatic
    fun packArticulation(bendCents: Int, vibratoCents: Int): Int =
        (bendCents.coerceIn(-1200, 1200) and 0xFFFF) or ((vibratoCents.coerceIn(0, 400) and 0xFFFF) shl 16)

    @JvmStatic
    fun unpackBendCents(articulation: Int): Int = (articulation shl 16) shr 16

    @JvmStatic
    fun unpackVibratoCents(articulation: Int): Int = (articulation ushr 16) and 0xFFFF

    @JvmStatic
    fun voiceLeadShell(pc0: Int, pc1: Int, pc2: Int, hasPrev: Boolean, prev: IntArray, out: IntArray) {
        val pcs = intArrayOf(pc0, pc1, pc2)
        if (!hasPrev) {
            out[0] = 60 + pc0; out[1] = 60 + pc1
            out[2] = if (60 + pc2 < 64) 72 + pc2 else 60 + pc2
            sort3(out); return
        }
        var used = 0
        for (v in 0..2) {
            var bestPitch = prev[v]; var bestIdx = 0; var bestDist = 999
            for (pIdx in 0..2) {
                if ((used and (1 shl pIdx)) != 0) continue
                for (oct in 3..5) {
                    val cand = oct * 12 + pcs[pIdx]
                    if (cand in 53..76 && abs(cand - prev[v]) < bestDist) {
                        bestDist = abs(cand - prev[v]); bestPitch = cand; bestIdx = pIdx
                    }
                }
            }
            out[v] = bestPitch; used = used or (1 shl bestIdx)
        }
        sort3(out)
    }

    private fun sort3(a: IntArray) {
        if (a[0] > a[1]) { val t = a[0]; a[0] = a[1]; a[1] = t }
        if (a[1] > a[2]) { val t = a[1]; a[1] = a[2]; a[2] = t }
        if (a[0] > a[1]) { val t = a[0]; a[0] = a[1]; a[1] = t }
    }

    @JvmStatic
    fun populateBluesArrangement(
        rootMidi: Int, totalBars: Int,
        bassGrid: IntArray, compGrid0: IntArray, compGrid1: IntArray, compGrid2: IntArray,
        leadGrid: IntArray, leadArtGrid: IntArray? = null
    ) {
        val maxSteps = minOf(totalBars * STEPS_PER_BAR, bassGrid.size, compGrid0.size, compGrid1.size, compGrid2.size, leadGrid.size)
        val bars = maxSteps / STEPS_PER_BAR
        if (bars <= 0) return
        bassGrid.fill(0, 0, maxSteps); compGrid0.fill(0, 0, maxSteps)
        compGrid1.fill(0, 0, maxSteps); compGrid2.fill(0, 0, maxSteps); leadGrid.fill(0, 0, maxSteps)
        if (leadArtGrid != null && leadArtGrid.size >= maxSteps) leadArtGrid.fill(0, 0, maxSteps)

        val prev = IntArray(3); val curr = IntArray(3); var hasPrev = false
        val box = rootMidi + 24
        for (bar in 0 until bars) {
            val cb = bar % 12; val s0 = bar * STEPS_PER_BAR; val cRoot = rootMidi + QUICK_CHANGE_12BAR[cb]
            val bRoot = (cRoot - 12).coerceIn(28, 60)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 0,  bRoot,      98, MidiStepCodec.GATE_1_2)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 8,  bRoot + 7,  90, MidiStepCodec.GATE_1_4)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 12, bRoot + 10, 92, MidiStepCodec.GATE_1_4)

            voiceLeadShell((cRoot + 4) % 12, (cRoot + 10) % 12, (cRoot + 14) % 12, hasPrev, prev, curr)
            prev[0] = curr[0]; prev[1] = curr[1]; prev[2] = curr[2]; hasPrev = true
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 0, curr, 82, MidiStepCodec.GATE_1_4)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 6, curr, 75, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 8, curr, 78, MidiStepCodec.GATE_1_2)

            when {
                cb == 8 || cb == 11 -> {
                    writeLead(leadGrid, leadArtGrid, s0 + 0, box + 7, 108, MidiStepCodec.GATE_1_4, 200, 28)
                    writeLead(leadGrid, leadArtGrid, s0 + 4, box + 4, 100, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 6, box + 2, 98,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 8, box,     106, MidiStepCodec.GATE_1_2, 0, 36)
                }
                cb == 1 || cb == 4 -> {
                    writeLead(leadGrid, leadArtGrid, s0 + 2,  box - 3, 94,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 4,  box,     100, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 6,  box + 3, 106, MidiStepCodec.GATE_1_4, 45, 24)
                    writeLead(leadGrid, leadArtGrid, s0 + 10, box + 2, 96,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 12, box,     102, MidiStepCodec.GATE_1_4, 0, 30)
                }
                cb % 2 == 0 -> {
                    writeLead(leadGrid, leadArtGrid, s0 + 2,  box - 3, 94,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 4,  box,     100, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 6,  box + 2, 105, MidiStepCodec.GATE_1_4, 100, 18)
                    writeLead(leadGrid, leadArtGrid, s0 + 10, box + 3, 108, MidiStepCodec.GATE_1_8, 50, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 12, box,     104, MidiStepCodec.GATE_1_4, 0, 34)
                }
                else -> {
                    writeLead(leadGrid, leadArtGrid, s0 + 12, box - 3, 88, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 14, box,     96, MidiStepCodec.GATE_1_8, 0, 20)
                }
            }
        }
    }

    @JvmStatic
    fun populateDeepHouseArrangement(
        rootMidi: Int, totalBars: Int,
        bassGrid: IntArray, compGrid0: IntArray, compGrid1: IntArray, compGrid2: IntArray,
        leadGrid: IntArray, leadArtGrid: IntArray? = null
    ) {
        val maxSteps = minOf(totalBars * STEPS_PER_BAR, bassGrid.size, compGrid0.size, compGrid1.size, compGrid2.size, leadGrid.size)
        val bars = maxSteps / STEPS_PER_BAR
        if (bars <= 0) return
        bassGrid.fill(0, 0, maxSteps); compGrid0.fill(0, 0, maxSteps)
        compGrid1.fill(0, 0, maxSteps); compGrid2.fill(0, 0, maxSteps); leadGrid.fill(0, 0, maxSteps)
        if (leadArtGrid != null && leadArtGrid.size >= maxSteps) leadArtGrid.fill(0, 0, maxSteps)

        val degs = intArrayOf(0, 8, 5, 10)
        val thirds = intArrayOf(3, 4, 3, 4)
        val sevenths = intArrayOf(10, 11, 10, 10)
        val prev = IntArray(3); val curr = IntArray(3); var hasPrev = false
        val leadOct = rootMidi + 24

        for (bar in 0 until bars) {
            val idx = bar % 4; val s0 = bar * STEPS_PER_BAR; val cRoot = rootMidi + degs[idx]
            val bNote = (cRoot - 12).coerceIn(28, 58)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 2,  bNote,     96, MidiStepCodec.GATE_1_8)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 6,  bNote,     92, MidiStepCodec.GATE_1_4)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 10, bNote + 7, 86, MidiStepCodec.GATE_1_8)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 14, bNote,     90, MidiStepCodec.GATE_1_8)

            voiceLeadShell((cRoot + thirds[idx]) % 12, (cRoot + sevenths[idx]) % 12, (cRoot + 14) % 12, hasPrev, prev, curr)
            prev[0] = curr[0]; prev[1] = curr[1]; prev[2] = curr[2]; hasPrev = true
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 0, curr, 84, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 3, curr, 78, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 8, curr, 80, MidiStepCodec.GATE_1_2)

            if (bar % 2 == 0) {
                MidiStepCodec.writeNoteSpan(leadGrid, s0 + 4,  leadOct + 3, 88, MidiStepCodec.GATE_1_4)
                MidiStepCodec.writeNoteSpan(leadGrid, s0 + 10, leadOct + 7, 84, MidiStepCodec.GATE_1_8)
                MidiStepCodec.writeNoteSpan(leadGrid, s0 + 12, leadOct + 5, 86, MidiStepCodec.GATE_1_4)
            }
        }
    }

    private fun stampChord(g0: IntArray, g1: IntArray, g2: IntArray, s: Int, v: IntArray, vel: Int, gate: Int) {
        MidiStepCodec.writeNoteSpan(g0, s, v[0], vel, gate)
        MidiStepCodec.writeNoteSpan(g1, s, v[1], vel - 3, gate)
        MidiStepCodec.writeNoteSpan(g2, s, v[2], vel - 6, gate)
    }

    private fun writeLead(grid: IntArray, art: IntArray?, s: Int, p: Int, vel: Int, gate: Int, bend: Int, vib: Int) {
        MidiStepCodec.writeNoteSpan(grid, s, p.coerceIn(0, 127), vel, gate)
        if (art != null && s in art.indices) {
            val pk = packArticulation(bend, vib)
            for (o in 0 until gate) art[(s + o) % art.size] = pk
        }
    }
}


// === END SENVIA_PATCH_176_CUMULATIVE_TOPLEVEL ===

// === BEGIN SENVIA_PATCH_176_SENTIA_COGNITIVE_BRIDGE ===
class SentiaCognitiveCoreBridge(
    private val baseDir: File,
    private val matcher: ReferenceSoundMatcher
) {
    data class VisualModelSpec(val visualUri: String, val label: String, val rendererKind: String)
    data class SentiaConceptNode(
        val conceptId: String,
        val title: String,
        val isNegativeVeto: Boolean,
        var visualUri: String,
        var exemplarCount: Int = 0
    )
    data class EnrolledExemplarRecord(
        val exemplarId: Long,
        val wavPath: String,
        val wavName: String,
        val conceptId: String,
        val conceptTitle: String,
        val visualUri: String,
        val isVeto: Boolean,
        val bandSignature16: FloatArray,
        val createdAtMs: Long
    ) {
        val clipPath: String get() = wavPath
        val clipName: String get() = wavName
    }
    data class CrossModalActivation(
        val timestampMs: Long,
        val conceptId: String,
        val conceptTitle: String,
        val visualUri: String,
        val confidence: Float
    )

    val presetVisualModels = arrayOf(
        VisualModelSpec("vis.grove.feline_quadruped", "3D Feline Mesh", "GROVE_OBJ"),
        VisualModelSpec("vis.flow.rotary_fan_guard", "Rotary Fan Flow", "OPTICAL_FLOW"),
        VisualModelSpec("vis.flow.vocal_lip_sync", "Lip-Flow Anchor", "OPTICAL_FLOW"),
        VisualModelSpec("vis.vdj.kick_pulse_ring", "VDJ Sub Ring", "VDJ_SHADER"),
        VisualModelSpec("vis.grove.custom_totem", "Custom 3D Totem", "GROVE_OBJ")
    )

    private val conceptCache = ArrayList<SentiaConceptNode>(16)
    private val exemplarCache = ArrayList<EnrolledExemplarRecord>(32)

    @Volatile var activeAuditionPath: String? = null; private set
    @Volatile var latestActivation: CrossModalActivation? = null; private set
    private var activeAudioTrack: android.media.AudioTrack? = null
    private val dbFile: File = File(
        File(baseDir, "Sentia/cognitive_core").also { dir -> if (!dir.exists()) dir.mkdirs() },
        "sentia_crossmodal.db"
    )

    init {
        initSqliteWalSchema()
        seedBuiltInConceptModelsIfEmpty()
        reloadCatalogAndSyncMatcher()
    }

    private fun openDb(): android.database.sqlite.SQLiteDatabase {
        val db = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.enableWriteAheadLogging()
        return db
    }

    private fun initSqliteWalSchema() {
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("PRAGMA synchronous = NORMAL;")
            db.execSQL("CREATE TABLE IF NOT EXISTS sentia_concepts (concept_id TEXT PRIMARY KEY, title TEXT NOT NULL, is_veto INTEGER NOT NULL DEFAULT 0, visual_uri TEXT NOT NULL, updated_ms INTEGER NOT NULL);")
            db.execSQL("CREATE TABLE IF NOT EXISTS sentia_audio_exemplars (exemplar_id INTEGER PRIMARY KEY AUTOINCREMENT, wav_path TEXT NOT NULL UNIQUE, concept_id TEXT NOT NULL, bands_csv TEXT NOT NULL, created_ms INTEGER NOT NULL);")
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS sentia_concepts_fts USING fts5(concept_id, title, visual_uri);")
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
    }

    private fun seedBuiltInConceptModelsIfEmpty() {
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            if (android.database.DatabaseUtils.queryNumEntries(db, "sentia_concepts") == 0L) {
                val now = System.currentTimeMillis()
                val defaults = arrayOf(
                    Triple("cat_meow", "Feline: Meow", 0 to "vis.grove.feline_quadruped"),
                    Triple("cat_purr", "Feline: Purr", 0 to "vis.grove.feline_quadruped"),
                    Triple("room_fan_veto", "Veto: Room Fan/HVAC", 1 to "vis.flow.rotary_fan_guard"),
                    Triple("human_speech_veto", "Veto: Human Speech", 1 to "vis.flow.vocal_lip_sync"),
                    Triple("sub_kick", "Percussion: Sub Kick", 0 to "vis.vdj.kick_pulse_ring")
                )
                db.beginTransaction()
                try {
                    for ((cid, title, meta) in defaults) {
                        db.execSQL("INSERT OR IGNORE INTO sentia_concepts VALUES(?,?,?,?,?)", arrayOf<Any>(cid, title, meta.first, meta.second, now))
                        db.execSQL("INSERT INTO sentia_concepts_fts VALUES(?,?,?)", arrayOf<Any>(cid, title, meta.second))
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
    }

    @Synchronized fun getConceptsSnapshot(): List<SentiaConceptNode> = ArrayList(conceptCache)
    @Synchronized fun getExemplarsSnapshot(): List<EnrolledExemplarRecord> = ArrayList(exemplarCache)

    @Synchronized
    fun createNewConceptModel(
        customTitle: String? = null,
        isVeto: Boolean = false,
        visualUri: String = "vis.grove.custom_totem"
    ): SentiaConceptNode {
        val idx = conceptCache.size + 1
        val slug = "obj.learned.node_${System.currentTimeMillis() % 100000}_$idx"
        val cleanTitle = customTitle?.takeIf { it.isNotBlank() } ?: "Learned Object #$idx"
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("INSERT OR REPLACE INTO sentia_concepts VALUES(?,?,?,?,?)", arrayOf<Any>(slug, cleanTitle, if (isVeto) 1 else 0, visualUri, System.currentTimeMillis()))
            db.execSQL("INSERT INTO sentia_concepts_fts VALUES(?,?,?)", arrayOf<Any>(slug, cleanTitle, visualUri))
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        reloadCatalogAndSyncMatcher()
        return conceptCache.firstOrNull { it.conceptId == slug } ?: SentiaConceptNode(slug, cleanTitle, isVeto, visualUri, 0)
    }

    @Synchronized
    fun bindConceptToVisualModel(conceptId: String, newVisualUri: String) {
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("UPDATE sentia_concepts SET visual_uri = ?, updated_ms = ? WHERE concept_id = ?", arrayOf<Any>(newVisualUri, System.currentTimeMillis(), conceptId))
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        reloadCatalogAndSyncMatcher()
    }

    @Synchronized
    fun assignExemplarToConcept(wavPath: String, targetConceptId: String, bands16: FloatArray? = null) {
        val sigCsv = (bands16 ?: extractWav16BandSignature(File(wavPath))).joinToString(",") { String.format(Locale.US, "%.4f", it) }
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.execSQL("DELETE FROM sentia_audio_exemplars WHERE wav_path = ?", arrayOf<Any>(wavPath))
            db.execSQL("INSERT INTO sentia_audio_exemplars(wav_path, concept_id, bands_csv, created_ms) VALUES(?,?,?,?)", arrayOf<Any>(wavPath, targetConceptId, sigCsv, System.currentTimeMillis()))
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        reloadCatalogAndSyncMatcher()
    }

    @Synchronized
    fun reloadCatalogAndSyncMatcher() {
        conceptCache.clear()
        exemplarCache.clear()
        val conceptMap = LinkedHashMap<String, SentiaConceptNode>()
        var db: android.database.sqlite.SQLiteDatabase? = null
        try {
            db = openDb()
            db.rawQuery("SELECT concept_id, title, is_veto, visual_uri FROM sentia_concepts ORDER BY updated_ms DESC", null).use { c ->
                while (c.moveToNext()) {
                    conceptMap[c.getString(0)] = SentiaConceptNode(c.getString(0), c.getString(1), c.getInt(2) != 0, c.getString(3), 0)
                }
            }
            val refDir = EngineEarSafeArchive.resolveDir(baseDir, "reference_samples")
            val diskWavs = refDir.listFiles { f -> f.isFile && f.name.endsWith(".wav", ignoreCase = true) } ?: emptyArray()
            for (wf in diskWavs) {
                val cnt = android.database.DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM sentia_audio_exemplars WHERE wav_path = ?", arrayOf(wf.absolutePath))
                if (cnt == 0L) {
                    val cid = when {
                        wf.name.startsWith("cat_meow") -> "cat_meow"
                        wf.name.startsWith("cat_purr") -> "cat_purr"
                        wf.name.contains("fan") || wf.name.contains("hum") -> "room_fan_veto"
                        wf.name.contains("speech") || wf.name.contains("vowel") -> "human_speech_veto"
                        wf.name.contains("kick") -> "sub_kick"
                        else -> conceptMap.keys.firstOrNull() ?: "cat_meow"
                    }
                    val csv = extractWav16BandSignature(wf).joinToString(",") { String.format(Locale.US, "%.4f", it) }
                    db.execSQL("INSERT OR IGNORE INTO sentia_audio_exemplars(wav_path, concept_id, bands_csv, created_ms) VALUES(?,?,?,?)", arrayOf<Any>(wf.absolutePath, cid, csv, wf.lastModified()))
                }
            }
            db.rawQuery("SELECT e.exemplar_id, e.wav_path, e.concept_id, e.bands_csv, e.created_ms, c.title, c.visual_uri, c.is_veto FROM sentia_audio_exemplars e LEFT JOIN sentia_concepts c ON e.concept_id = c.concept_id ORDER BY e.created_ms DESC", null).use { c ->
                while (c.moveToNext()) {
                    val f = File(c.getString(1))
                    if (!f.exists()) continue
                    val cid = c.getString(2)
                    val parts = c.getString(3).split(",")
                    val bands = FloatArray(16) { i -> parts.getOrNull(i)?.toFloatOrNull() ?: 0f }
                    conceptMap[cid]?.let { it.exemplarCount++ }
                    exemplarCache.add(
                        EnrolledExemplarRecord(
                            c.getLong(0), f.absolutePath, f.name, cid,
                            c.getString(5) ?: cid, c.getString(6) ?: "vis.grove.custom_totem",
                            c.getInt(7) != 0, bands, c.getLong(4)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        conceptCache.addAll(conceptMap.values)
        val synced = HashSet<String>()
        for (ex in exemplarCache) {
            if (synced.add(ex.conceptId)) {
                matcher.enrollReferenceWavSample(ex.conceptId, ex.conceptTitle, File(ex.wavPath), if (ex.isVeto) 0.82f else 0.87f, isNegativeVetoClass = ex.isVeto)
            }
        }
    }

    fun extractWav16BandSignature(wavFile: File): FloatArray {
        val out = FloatArray(16)
        if (!wavFile.exists() || wavFile.length() <= 44L) return out
        return try {
            val bytes = FileInputStream(wavFile).use { it.readBytes() }
            val pcmCount = (bytes.size - 44) / 2
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val bridge = SystemWideSpectrumBridge(44100)
            val block = FloatArray(1024)
            var count = 0; var idx = 0
            while (idx + 1024 <= pcmCount) {
                var rms = 0f
                for (i in 0 until 1024) {
                    val s = bb.getShort(44 + (idx + i) * 2) / 32768f
                    block[i] = s; rms += s * s
                }
                if (sqrt(rms / 1024f) > 0.010f) {
                    bridge.ingestPcmBlock(block, 1024)
                    for (b in 0 until 16) out[b] += bridge.bandNorm[b]
                    count++
                }
                idx += 512
            }
            if (count > 0) {
                var norm = 0f
                for (b in 0 until 16) norm += out[b] * out[b]
                val inv = if (norm > 1e-8f) 1f / sqrt(norm) else 1f
                for (b in 0 until 16) out[b] *= inv
            }
            out
        } catch (_: Throwable) { out }
    }

    fun auditionExemplarAsync(wavPath: String, onDoneUi: (() -> Unit)? = null) {
        stopAudition()
        val f = File(wavPath)
        if (!f.exists() || f.length() <= 44L) return
        activeAuditionPath = wavPath
        Thread({
            var track: android.media.AudioTrack? = null
            try {
                val bytes = FileInputStream(f).use { it.readBytes() }
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val channels = bb.getShort(22).toInt().coerceIn(1, 2)
                val sr = bb.getInt(24).coerceIn(8000, 96000)
                val pcmLen = (bytes.size - 44).coerceAtLeast(0)
                if (pcmLen > 0) {
                    val mask = if (channels == 2) android.media.AudioFormat.CHANNEL_OUT_STEREO else android.media.AudioFormat.CHANNEL_OUT_MONO
                    track = android.media.AudioTrack(android.media.AudioManager.STREAM_MUSIC, sr, mask, android.media.AudioFormat.ENCODING_PCM_16BIT, max(pcmLen, 4096), android.media.AudioTrack.MODE_STATIC)
                    activeAudioTrack = track
                    track.write(bytes, 44, pcmLen)
                    track.play()
                    Thread.sleep((((pcmLen / (2 * channels)) * 1000L) / sr + 60L).coerceIn(100L, 6000L))
                }
            } catch (_: Throwable) {
            } finally {
                try { track?.stop(); track?.release() } catch (_: Throwable) {}
                if (activeAuditionPath == wavPath) activeAuditionPath = null
                onDoneUi?.invoke()
            }
        }, "Sentia-Audition").start()
    }

    fun stopAudition() {
        activeAuditionPath = null
        try { activeAudioTrack?.stop(); activeAudioTrack?.release() } catch (_: Throwable) {}
        activeAudioTrack = null
    }

    @Synchronized
    fun onLiveAcousticVerdict(verdict: ReferenceSoundMatcher.MatchVerdict): CrossModalActivation? {
        val cid = verdict.matchedId ?: return null
        val node = conceptCache.firstOrNull { it.conceptId == cid } ?: return null
        if (node.isNegativeVeto) return null
        val act = CrossModalActivation(System.currentTimeMillis(), node.conceptId, node.title, node.visualUri, verdict.similarity)
        latestActivation = act
        return act
    }
}
// === END SENVIA_PATCH_176_SENTIA_COGNITIVE_BRIDGE ===

/** Loads default reference PCM archetypes from `<baseDir>/EngineEar/reference_samples/`. */
object SentiaAcousticReferenceLoader {
    @JvmStatic
    fun loadDefaultArchetypes(soundMatcher: ReferenceSoundMatcher, baseDir: File): Int {
        val refDir = EngineEarSafeArchive.resolveDir(baseDir, "reference_samples")
        val mapping = arrayOf(
            "cat_meow" to ("Cat Meow" to "cat_meow_ref.wav"),
            "human_speech_veto" to ("Speech / Vocal" to "human_vowel_veto_ref.wav"),
            "dog_bark" to ("Dog Bark" to "dog_bark_ref.wav"),
            "sub_kick" to ("Sub / Kick" to "kick_sub_ref.wav")
        )
        var loaded = 0
        for ((id, meta) in mapping) {
            val f = File(refDir, meta.second)
            if (f.exists() && soundMatcher.enrollReferenceWavSample(id, meta.first, f)) {
                loaded++
            }
        }
        return loaded
    }
}
