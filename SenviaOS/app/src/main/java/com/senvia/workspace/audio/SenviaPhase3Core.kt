package com.senvia.workspace.audio

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*

/** Phase 3: latest-frame bus. Only the current session may publish. */
object SenviaPhase3Bus {
    private val generation = AtomicLong(0L)
    private val latestRef = AtomicReference<SenviaAudioAnalysisFrame?>(null)
    fun beginSession(): Long { val id = generation.incrementAndGet(); latestRef.set(null); return id }
    fun stopSession(id: Long) { if (generation.compareAndSet(id, id + 1)) latestRef.set(null) }
    fun publish(frame: SenviaAudioAnalysisFrame): Boolean {
        if (frame.sessionId != generation.get()) return false
        latestRef.set(frame)
        return frame.sessionId == generation.get()
    }
    fun latest(): SenviaAudioAnalysisFrame? = latestRef.get()?.takeIf { it.sessionId == generation.get() }
    fun sessionId(): Long = generation.get()
}

/** 2048-point radix-2 FFT, Hann window, 16 logarithmic power bands. */
object SenviaPhase3Spectrum {
    const val FFT_SIZE = 2048
    fun bands(pcmMono: FloatArray, sampleRate: Int): List<Float> {
        require(sampleRate in 8000..384000)
        require(pcmMono.size >= FFT_SIZE)
        val re = DoubleArray(FFT_SIZE) { i ->
            pcmMono[i].toDouble().coerceIn(-1.0, 1.0) * (0.5 - 0.5 * cos(2.0 * PI * i / (FFT_SIZE - 1)))
        }
        val im = DoubleArray(FFT_SIZE)
        var j = 0
        for (i in 1 until FFT_SIZE) {
            var bit = FFT_SIZE shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val temp = re[i]; re[i] = re[j]; re[j] = temp
            }
        }
        var len = 2
        while (len <= FFT_SIZE) {
            val theta = -2.0 * PI / len
            for (base in 0 until FFT_SIZE step len) {
                for (k in 0 until len / 2) {
                    val angle = theta * k
                    val wr = cos(angle); val wi = sin(angle)
                    val a = base + k; val b = a + len / 2
                    val tr = wr * re[b] - wi * im[b]
                    val ti = wr * im[b] + wi * re[b]
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
            }
            len = len shl 1
        }
        val nyquist = sampleRate / 2.0
        val low = 40.0
        val high = min(18000.0, nyquist)
        val sums = DoubleArray(16)
        val counts = IntArray(16)
        for (bin in 1 until FFT_SIZE / 2) {
            val hz = bin.toDouble() * sampleRate / FFT_SIZE
            if (hz < low || hz > high) continue
            val frac = ln(hz / low) / ln(high / low)
            val band = floor(frac * 16).toInt().coerceIn(0, 15)
            sums[band] += re[bin] * re[bin] + im[bin] * im[bin]
            counts[band]++
        }
        return List(16) { i ->
            // Fixed reference scale, not per-frame automatic normalization.
            val magnitude = sqrt(sums[i] / counts[i].coerceAtLeast(1)) / (FFT_SIZE * 0.25)
            magnitude.toFloat().coerceIn(0f, 1f)
        }
    }
}

enum class SenviaVisualizationMode { ANALYTICAL, ARTISTIC, MATHEMATICAL }

/** Per-view smoothing state. Renderer owns this, not the global DSP singleton. */
class SenviaPhase3VisualizationState {
    var mode: SenviaVisualizationMode = SenviaVisualizationMode.ARTISTIC
    private val smooth = FloatArray(16)
    private val peaks = FloatArray(16)
    fun update(bands: List<Float>?, dtSec: Float): Pair<List<Float>, List<Float>> {
        val dt = dtSec.coerceIn(0f, 0.1f)
        for (i in 0 until 16) {
            val target = (bands?.getOrNull(i) ?: 0f).coerceIn(0f, 1f)
            val tau = if (target > smooth[i]) 0.035f else 0.24f
            val alpha = (1.0 - exp((-dt / tau).toDouble())).toFloat()
            smooth[i] += (target - smooth[i]) * alpha
            peaks[i] = max(smooth[i], peaks[i] - dt * 0.45f)
        }
        return smooth.toList() to peaks.toList()
    }
    fun reset() { smooth.fill(0f); peaks.fill(0f) }
}

/** Diagnostics intentionally expose no private paths. */
data class SenviaPhase3Diagnostics(
    val sessionId: Long,
    val source: SenviaAnalysisSource,
    val sampleRateHz: Int,
    val channels: Int,
    val rms: Float,
    val peak: Float,
    val analysisAgeMs: Long
)
object SenviaPhase3DiagnosticsReader {
    fun snapshot(nowNs: Long = System.nanoTime()): SenviaPhase3Diagnostics? {
        val f = SenviaPhase3Bus.latest() ?: return null
        return SenviaPhase3Diagnostics(f.sessionId, f.source, f.sampleRateHz, f.channels,
            f.rms, f.peak, ((nowNs - f.capturedAtNs).coerceAtLeast(0L) / 1000000L))
    }
}
