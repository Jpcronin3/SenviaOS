package com.senvia.workspace.audio

import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Phase 3B.1: a value snapshot. Lists are copied on construction by the analyzer. */
enum class SenviaAnalysisSource {
    PCM_DECODER, WAV_FAST_PATH, ENGINEEAR_SYNTH, MIDI_SYNTH,
    EXTERNAL_VISUALIZER, UNAVAILABLE
}

enum class SenviaMeasurementStatus { LIVE, HELD, UNAVAILABLE }

data class SenviaAudioAnalysisFrame(
    val sessionId: Long,
    val sequence: Long,
    val presentationTimeUs: Long,
    val capturedAtNs: Long,
    val sampleRateHz: Int,
    val channels: Int,
    val rms: Float,
    val peak: Float,
    val waveform: List<Float>,
    val bands16: List<Float> = emptyList(),
    val source: SenviaAnalysisSource,
    val status: SenviaMeasurementStatus
)

/** Phase 3B.2: PCM16 amplitude and bounded waveform measurements only.
 * No FFT, smoothing, global state, UI callbacks, or playback mutations.
 * Input is interleaved little-endian signed 16-bit PCM.
 */
object SenviaPcmAmplitudeAnalyzer {
    const val DEFAULT_WAVEFORM_POINTS = 256

    fun analyze(
        pcm: ByteArray,
        validBytes: Int,
        sampleRateHz: Int,
        channels: Int,
        sessionId: Long,
        sequence: Long,
        presentationTimeUs: Long,
        source: SenviaAnalysisSource,
        waveformPoints: Int = DEFAULT_WAVEFORM_POINTS,
        capturedAtNs: Long = System.nanoTime()
    ): SenviaAudioAnalysisFrame {
        require(sampleRateHz in 1..384000) { "Invalid sample rate" }
        require(channels in 1..32) { "Invalid channel count" }
        require(validBytes in 0..pcm.size) { "Invalid PCM byte count" }
        require(waveformPoints in 1..4096) { "Invalid waveform point count" }
        require(validBytes % (channels * 2) == 0) { "PCM must contain complete frames" }
        require(sessionId >= 0 && sequence >= 0) { "Negative session or sequence" }
        require(source != SenviaAnalysisSource.UNAVAILABLE) { "Live PCM requires a valid source" }

        val frames = validBytes / (channels * 2)
        if (frames == 0) {
            return SenviaAudioAnalysisFrame(
                sessionId, sequence, presentationTimeUs, capturedAtNs,
                sampleRateHz, channels, 0f, 0f, emptyList(), emptyList(),
                source, SenviaMeasurementStatus.UNAVAILABLE
            )
        }

        // RMS and peak are calculated over every channel sample. The waveform
        // is a mono channel-average for visualization, not an RMS substitute.
        var energy = 0.0
        var peak = 0f
        val waveformSum = DoubleArray(minOf(frames, waveformPoints))
        val waveformCount = IntArray(waveformSum.size)
        var offset = 0
        for (frame in 0 until frames) {
            var mono = 0.0
            for (ch in 0 until channels) {
                val lo = pcm[offset].toInt() and 0xff
                val hi = pcm[offset + 1].toInt() and 0xff
                val signed = ((hi shl 8) or lo).toShort().toInt()
                val v = signed / 32768.0
                energy += v * v
                peak = max(peak, abs(v).toFloat())
                mono += v
                offset += 2
            }
            val bin = (frame.toLong() * waveformSum.size / frames).toInt()
            waveformSum[bin] += mono / channels
            waveformCount[bin]++
        }
        val waveform = List(waveformSum.size) { i ->
            (waveformSum[i] / waveformCount[i].coerceAtLeast(1)).toFloat().coerceIn(-1f, 1f)
        }
        return SenviaAudioAnalysisFrame(
            sessionId = sessionId,
            sequence = sequence,
            presentationTimeUs = presentationTimeUs,
            capturedAtNs = capturedAtNs,
            sampleRateHz = sampleRateHz,
            channels = channels,
            rms = sqrt(energy / (frames.toDouble() * channels)).toFloat().coerceIn(0f, 1f),
            peak = peak.coerceIn(0f, 1f),
            waveform = waveform,
            bands16 = emptyList(), // Phase 3B.3 spectral bus provided by SenviaPlaybackSpectrumBus.
            source = source,
            status = SenviaMeasurementStatus.LIVE
        )
    }
}

/**
 * Real-time 512-point Hann-windowed Radix-2 FFT + log-spaced 16-band spectrum bus for
 * playback codecs (`MediaCodec`, WAV fast-path, `EngineEarMidiStudio`, and Android `Visualizer`).
 */
object SenviaPlaybackSpectrumBus {
    fun interface SpectrumListener {
        fun onSpectrum16(bands16: IntArray, rmsPermille: Int)
    }

    private const val FFT_N = 512
    private const val LOG_N = 9
    private const val NUM_BANDS = 16
    private const val NOTIFY_MIN_INTERVAL_MS = 32L

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<SpectrumListener>()

    private val hannWindow = FloatArray(FFT_N) { i ->
        (0.5 - 0.5 * cos((2.0 * PI * i) / (FFT_N - 1))).toFloat()
    }
    private val bitRev = IntArray(FFT_N) { i ->
        var x = i
        var r = 0
        for (b in 0 until LOG_N) {
            r = (r shl 1) or (x and 1)
            x = x ushr 1
        }
        r
    }
    private val cosTable = FloatArray(FFT_N / 2) { k -> cos(2.0 * PI * k / FFT_N).toFloat() }
    private val sinTable = FloatArray(FFT_N / 2) { k -> (-sin(2.0 * PI * k / FFT_N)).toFloat() }

    private val ringPcm = FloatArray(FFT_N)
    private val fftRe = FloatArray(FFT_N)
    private val fftIm = FloatArray(FFT_N)
    private val magBins = FloatArray(FFT_N / 2)
    private val scratchBands = IntArray(NUM_BANDS)
    private val latestBandsInternal = IntArray(NUM_BANDS)
    private var lastNotifyMs: Long = 0L

    @Volatile var latestRmsPermille: Int = 0
        private set
    @Volatile var lastFrameUptimeMs: Long = 0L
        private set

    fun addListener(listener: SpectrumListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: SpectrumListener) {
        listeners.remove(listener)
    }

    fun hasRecentLiveSpectrum(maxAgeMs: Long = 480L): Boolean {
        val t = lastFrameUptimeMs
        return t > 0L && (SystemClock.uptimeMillis() - t) <= maxAgeMs
    }

    fun latestBandsCopy(): IntArray = synchronized(lock) {
        latestBandsInternal.copyOf()
    }

    fun resetSilence() {
        synchronized(lock) {
            latestBandsInternal.fill(0)
            ringPcm.fill(0f)
            latestRmsPermille = 0
            lastFrameUptimeMs = 0L
        }
        for (l in listeners) runCatching { l.onSpectrum16(IntArray(NUM_BANDS), 0) }
    }

    fun publishExternalBands16(bands16: IntArray, rmsPermille: Int) {
        val snapCopy: IntArray?
        val clampedRms = rmsPermille.coerceIn(0, 1000)
        synchronized(lock) {
            for (i in 0 until NUM_BANDS) {
                val target = bands16.getOrElse(i) { 0 }.coerceIn(0, 1000)
                val prev = latestBandsInternal[i]
                latestBandsInternal[i] = if (target >= prev) target else ((prev * 7 + target * 3) / 10)
            }
            latestRmsPermille = clampedRms
            lastFrameUptimeMs = SystemClock.uptimeMillis()
            snapCopy = maybePrepareNotifyLocked(lastFrameUptimeMs)
        }
        if (snapCopy != null) dispatchLockedCopy(snapCopy, clampedRms)
    }

    fun ingestPcm16Mono(pcm: ShortArray, length: Int, sampleRateHz: Int = 48000): IntArray {
        val valid = min(length, pcm.size)
        if (valid <= 0) return IntArray(NUM_BANDS)
        val sr = sampleRateHz.coerceIn(8000, 192000).toFloat()

        val resultCopy: IntArray
        val notifyCopy: IntArray?
        val rmsPerm: Int

        synchronized(lock) {
            if (valid >= FFT_N) {
                val start = valid - FFT_N
                for (i in 0 until FFT_N) {
                    ringPcm[i] = pcm[start + i] / 32768f
                }
            } else {
                val keep = FFT_N - valid
                System.arraycopy(ringPcm, valid, ringPcm, 0, keep)
                for (i in 0 until valid) {
                    ringPcm[keep + i] = pcm[i] / 32768f
                }
            }

            // DC offset removal & RMS over ring window
            var dc = 0.0
            for (i in 0 until FFT_N) dc += ringPcm[i]
            val mean = (dc / FFT_N).toFloat()
            var energy = 0.0
            for (i in 0 until FFT_N) {
                val centered = ringPcm[i] - mean
                energy += centered * centered
                val rev = bitRev[i]
                fftRe[rev] = centered * hannWindow[i]
                fftIm[rev] = 0f
            }
            val rms = sqrt(energy / FFT_N).toFloat()
            rmsPerm = (rms * 1450f).roundToInt().coerceIn(0, 1000)

            runRadix2FftInPlace()
            val scale = 3.8f / FFT_N
            for (k in 1 until FFT_N / 2) {
                magBins[k] = hypot(fftRe[k], fftIm[k]) * scale
            }
            mapMagnitudesTo16LogBands(magBins, FFT_N / 2, sr, scratchBands)

            val nowMs = SystemClock.uptimeMillis()
            val hasEnergy = rmsPerm >= 2 || scratchBands.any { it >= 8 }
            for (b in 0 until NUM_BANDS) {
                val tgt = scratchBands[b]
                val prev = latestBandsInternal[b]
                latestBandsInternal[b] = when {
                    tgt >= prev -> ((prev * 2 + tgt * 8) / 10).coerceIn(0, 1000)
                    else -> ((prev * 6 + tgt * 4) / 10).coerceIn(0, 1000)
                }
            }
            latestRmsPermille = rmsPerm
            if (hasEnergy || lastFrameUptimeMs > 0L) {
                lastFrameUptimeMs = nowMs
            }
            resultCopy = latestBandsInternal.copyOf()
            notifyCopy = maybePrepareNotifyLocked(nowMs)
        }
        if (notifyCopy != null) dispatchLockedCopy(notifyCopy, rmsPerm)
        return resultCopy
    }

    fun ingestVisualizerWaveform(waveformUnsigned: ByteArray, length: Int, sampleRateHz: Int = 48000): IntArray {
        val valid = min(length, waveformUnsigned.size)
        if (valid <= 0) return IntArray(NUM_BANDS)
        val tmp = ShortArray(valid)
        for (i in 0 until valid) {
            val centered = (waveformUnsigned[i].toInt() and 0xFF) - 128
            tmp[i] = (centered shl 8).toShort()
        }
        val srHz = if (sampleRateHz > 500_000) sampleRateHz / 1000 else sampleRateHz
        return ingestPcm16Mono(tmp, valid, srHz)
    }

    fun ingestVisualizerFft(fftBytes: ByteArray, length: Int, sampleRateHz: Int = 48000): IntArray {
        val valid = min(length, fftBytes.size)
        if (valid < 8) return IntArray(NUM_BANDS)
        val srHz = (if (sampleRateHz > 500_000) sampleRateHz / 1000 else sampleRateHz).coerceIn(8000, 192000).toFloat()
        val halfBins = (valid / 2).coerceIn(4, FFT_N / 2)

        val resultCopy: IntArray
        val notifyCopy: IntArray?
        val rmsPerm: Int

        synchronized(lock) {
            var sumMag = 0f
            val normScale = 1f / 110f
            for (k in 1 until halfBins) {
                val re = fftBytes[2 * k].toInt().toFloat()
                val im = fftBytes[2 * k + 1].toInt().toFloat()
                val m = hypot(re, im) * normScale
                magBins[k] = m
                sumMag += m
            }
            rmsPerm = ((sumMag / halfBins.coerceAtLeast(1)) * 1800f).roundToInt().coerceIn(0, 1000)
            mapMagnitudesTo16LogBands(magBins, halfBins, srHz, scratchBands)
            val nowMs = SystemClock.uptimeMillis()
            for (b in 0 until NUM_BANDS) {
                val tgt = scratchBands[b]
                val prev = latestBandsInternal[b]
                latestBandsInternal[b] = if (tgt >= prev) tgt else ((prev * 6 + tgt * 4) / 10)
            }
            latestRmsPermille = rmsPerm
            lastFrameUptimeMs = nowMs
            resultCopy = latestBandsInternal.copyOf()
            notifyCopy = maybePrepareNotifyLocked(nowMs)
        }
        if (notifyCopy != null) dispatchLockedCopy(notifyCopy, rmsPerm)
        return resultCopy
    }

    private fun runRadix2FftInPlace() {
        var len = 2
        while (len <= FFT_N) {
            val half = len ushr 1
            val step = FFT_N / len
            var i = 0
            while (i < FFT_N) {
                var j = 0
                var tw = 0
                while (j < half) {
                    val wr = cosTable[tw]
                    val wi = sinTable[tw]
                    val p = i + j
                    val q = p + half
                    val tr = wr * fftRe[q] - wi * fftIm[q]
                    val ti = wr * fftIm[q] + wi * fftRe[q]
                    fftRe[q] = fftRe[p] - tr
                    fftIm[q] = fftIm[p] - ti
                    fftRe[p] += tr
                    fftIm[p] += ti
                    j++
                    tw += step
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun mapMagnitudesTo16LogBands(mags: FloatArray, halfBins: Int, sampleRateHz: Float, outBands: IntArray) {
        val nyquist = (sampleRateHz * 0.5f).coerceAtLeast(4000f)
        val df = nyquist / halfBins.coerceAtLeast(1)
        val minHz = 42f
        val maxHz = min(14500f, nyquist * 0.92f).coerceAtLeast(minHz * 4f)
        val logRatio = ln((maxHz / minHz).toDouble())

        for (b in 0 until NUM_BANDS) {
            val fLo = (minHz * exp(logRatio * (b.toDouble() / NUM_BANDS))).toFloat()
            val fHi = (minHz * exp(logRatio * ((b + 1).toDouble() / NUM_BANDS))).toFloat()
            val binLoF = (fLo / df).coerceIn(1f, (halfBins - 1).toFloat())
            val binHiF = (fHi / df).coerceIn(binLoF, (halfBins - 1).toFloat())
            val kStart = binLoF.toInt().coerceIn(1, halfBins - 1)
            val kEnd = kotlin.math.ceil(binHiF.toDouble()).toInt().coerceIn(kStart, halfBins - 1)

            var peakMag = 0f
            var sumSq = 0f
            var count = 0
            for (k in kStart..kEnd) {
                val m = mags[k]
                if (m > peakMag) peakMag = m
                sumSq += m * m
                count++
            }
            val rmsBand = if (count > 0) sqrt(sumSq / count) else peakMag
            val blended = 0.65f * peakMag + 0.35f * rmsBand
            // Subtle high-frequency perceptual shelf so percussion hats/air register vibrantly alongside sub-bass
            val tiltGain = 1.0f + b * 0.14f
            val db = 20f * log10((blended * tiltGain + 1e-5f).toDouble()).toFloat()
            val norm = ((db + 52f) / 48f).coerceIn(0f, 1f)
            outBands[b] = (norm * 1000f).roundToInt().coerceIn(0, 1000)
        }
    }

    private fun maybePrepareNotifyLocked(nowMs: Long): IntArray? {
        if (listeners.isEmpty()) return null
        if (nowMs - lastNotifyMs < NOTIFY_MIN_INTERVAL_MS) return null
        lastNotifyMs = nowMs
        return latestBandsInternal.copyOf()
    }

    private fun dispatchLockedCopy(bandsCopy: IntArray, rmsPermille: Int) {
        for (l in listeners) {
            runCatching { l.onSpectrum16(bandsCopy, rmsPermille) }
        }
    }
}
