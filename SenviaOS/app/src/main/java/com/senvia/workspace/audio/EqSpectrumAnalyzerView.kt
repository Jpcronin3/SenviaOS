package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Real-Time Spectral Music, Tempo (BPM), Tonality & 7-Genre Classifier (`SenviaMusicGenreDetector`, `vSovereign`):
 * Evaluates 16-band Goertzel energy distribution, spectral flatness (Wiener entropy), positive spectral-flux
 * onset periodicity (`68..176 BPM`), crest/rhythmic pulse depth, and harmonic centroid to distinguish live
 * Music vs. Voice/Ambient Noise and classify across 7 musical genres!
 */
object SenviaMusicGenreDetector {

    enum class DetectedGenre(val badge: String, val accentArgb: Int) {
        SILENCE_IDLE("STANDBY / QUIET", 0xFF64748B.toInt()),
        VOICE_SPEECH("VOICE / SPEECH FORMANT", 0xFF38BDF8.toInt()),
        AMBIENT_NOISE("BROADBAND / AMBIENT", 0xFF94A3B8.toInt()),
        ELECTRONIC_SYNTH("ELECTRONIC / SYNTH", 0xFF22D3EE.toInt()),
        HIPHOP_SUBBASS("HIP-HOP / SUB-BASS", 0xFFF59E0B.toInt()),
        ROCK_DRIVE("ROCK / OVERDRIVE", 0xFFEF4444.toInt()),
        JAZZ_SWING("JAZZ / SWING HARMONIC", 0xFFA78BFA.toInt()),
        CLASSICAL_ORCHESTRAL("CLASSICAL / ORCHESTRAL", 0xFFFACC15.toInt()),
        AMBIENT_DRONE("AMBIENT / HARMONIC PAD", 0xFF2DD4BF.toInt()),
        FOLK_ACOUSTIC("FOLK / ACOUSTIC", 0xFF4ADE80.toInt()),
    }

    enum class CertaintyGatePreset(val thresholdPct: Int, val label: String) {
        BALANCED_68(68, "68% Balanced"),
        STRICT_78(78, "78% Strict"),
        ULTRA_85(85, "85% High-Cert"),
        SENSITIVE_58(58, "58% Sensitive");

        fun next(): CertaintyGatePreset = values()[(ordinal + 1) % values().size]
    }

    const val DETECTION_HOLD_MS: Long = 7_000L
    private const val MIN_CONFIRM_FRAMES: Int = 4

    data class MusicGenreSnapshot(
        val isMusic: Boolean = false,
        val musicConfidencePct: Int = 0,
        val genre: DetectedGenre = DetectedGenre.SILENCE_IDLE,
        val estimatedBpm: Int = 0,
        val estimatedKey: String = "--",
        val subBassRatio: Float = 0f,
        val midHarmonicRatio: Float = 0f,
        val airRatio: Float = 0f,
        val isHeldObservation: Boolean = false,
        val holdRemainingSec: Float = 0f,
        val thresholdPct: Int = 68,
    ) {
        fun hudLine(): String {
            if (genre == DetectedGenre.SILENCE_IDLE) {
                return "🎵 SPECTRUM CORTEX (Gate ≥${thresholdPct}%) // Quiet — awaiting ≥${thresholdPct}% confirmed signal…"
            }
            val holdPrefix = if (isHeldObservation) {
                String.format(Locale.US, "📌 HELD (%.1fs) • ", holdRemainingSec.coerceAtLeast(0.1f))
            } else {
                "✓ CONFIRMED • "
            }
            return if (isMusic) {
                val bpmStr = if (estimatedBpm in 58..195) "$estimatedBpm BPM" else "Free-Time"
                "${holdPrefix}MUSIC ($musicConfidencePct%) • ${genre.badge} • $bpmStr • ~$estimatedKey"
            } else {
                "${holdPrefix}${genre.badge} ($musicConfidencePct% ≥ ${thresholdPct}% gate)"
            }
        }
    }

    @Volatile var certaintyPreset: CertaintyGatePreset = CertaintyGatePreset.BALANCED_68
        private set
    val certaintyThresholdPct: Int
        get() = certaintyPreset.thresholdPct

    private val KEY_NAMES = arrayOf("C", "G", "D", "A", "E", "B", "F#", "C#", "G#", "D#", "A#", "F")
    private val prevBands = FloatArray(16)
    private val fluxHistory = FloatArray(64)
    private val onsetTimesMs = LongArray(24)
    private var onsetWriteIdx = 0
    private var onsetCount = 0
    private var fluxCursor = 0
    private val genreVotes = FloatArray(DetectedGenre.values().size)
    private var candidateGenreOrdinal: Int = DetectedGenre.SILENCE_IDLE.ordinal
    private var consecutiveCandidateFrames: Int = 0
    @Volatile private var lastConfirmedSnapshot: MusicGenreSnapshot? = null
    @Volatile private var lastConfirmedUptimeMs: Long = 0L
    private val recentHistoryRing = ArrayList<String>(4)
    @Volatile var latest: MusicGenreSnapshot = MusicGenreSnapshot()
        private set

    @Synchronized
    fun cycleCertaintyPreset(): CertaintyGatePreset {
        certaintyPreset = certaintyPreset.next()
        EngineEarBridge.certaintyFloorPermille = certaintyPreset.thresholdPct * 10
        consecutiveCandidateFrames = 0
        return certaintyPreset
    }

    @Synchronized
    fun clearHeldObservation() {
        lastConfirmedSnapshot = null
        lastConfirmedUptimeMs = 0L
        consecutiveCandidateFrames = 0
        for (i in genreVotes.indices) genreVotes[i] = 0f
        latest = MusicGenreSnapshot(thresholdPct = certaintyThresholdPct)
    }

    @Synchronized
    fun recentDetectionsSummary(): String =
        if (recentHistoryRing.isEmpty()) "No confirmed detections yet (Gate ≥${certaintyThresholdPct}%)"
        else "Recent: " + recentHistoryRing.joinToString("  •  ")

    private fun resolveHeldOrIdleSnapshot(nowUptimeMs: Long): MusicGenreSnapshot {
        val held = lastConfirmedSnapshot
        val ageMs = nowUptimeMs - lastConfirmedUptimeMs
        if (held != null && lastConfirmedUptimeMs > 0L && ageMs in 0L..DETECTION_HOLD_MS) {
            val remSec = ((DETECTION_HOLD_MS - ageMs).coerceAtLeast(0L)) / 1000f
            return held.copy(
                isHeldObservation = true,
                holdRemainingSec = remSec,
                thresholdPct = certaintyThresholdPct,
            )
        }
        return MusicGenreSnapshot(thresholdPct = certaintyThresholdPct)
    }

    fun analyzeFrame(bands01: FloatArray, nowUptimeMs: Long = SystemClock.uptimeMillis()): MusicGenreSnapshot {
        var totalE = 0f
        var subE = 0f      // 60..110 Hz (bands 0..1)
        var bassMidE = 0f  // 170..380 Hz (bands 2..4)
        var coreMidE = 0f  // 560..2250 Hz (bands 5..9)
        var presE = 0f     // 3.0..4.9 kHz (bands 10..12)
        var airE = 0f      // 5.8..7.5 kHz (bands 13..15)
        var logSum = 0f
        var arithSum = 0f
        var posFlux = 0f
        var peakBand = 0
        var peakVal = 0f

        for (b in 0 until 16) {
            val v = bands01[b].coerceIn(0f, 1f)
            val e = v * v
            totalE += e
            when (b) {
                in 0..1 -> subE += e
                in 2..4 -> bassMidE += e
                in 5..9 -> coreMidE += e
                in 10..12 -> presE += e
                else -> airE += e
            }
            val safeV = v.coerceAtLeast(0.002f)
            logSum += ln(safeV)
            arithSum += safeV
            val diff = v - prevBands[b]
            if (diff > 0f) {
                posFlux += diff * (if (b <= 2 || b >= 12) 1.35f else 0.85f)
            }
            prevBands[b] = v
            if (v > peakVal) {
                peakVal = v
                peakBand = b
            }
        }

        // Also incorporate active MIDI Studio playback if mic is idle so MIDI beats show live genre/BPM!
        val midiActive = EngineEarMidiEngine.seqPlaying
        val gatePct = certaintyThresholdPct
        // Raised energy floor (0.032 vs prior 0.012) rejects room hiss / mic self-noise false positives,
        // while preserving the last confirmed detection on screen for 7.0 seconds so users can inspect it!
        if (totalE < 0.032f && !midiActive) {
            for (i in genreVotes.indices) genreVotes[i] *= 0.86f
            consecutiveCandidateFrames = 0
            val snap = resolveHeldOrIdleSnapshot(nowUptimeMs)
            latest = snap
            return snap
        }

        fluxHistory[fluxCursor] = posFlux
        fluxCursor = (fluxCursor + 1) % fluxHistory.size
        var meanFlux = 0f
        var maxFlux = 0f
        for (f in fluxHistory) {
            meanFlux += f
            if (f > maxFlux) maxFlux = f
        }
        meanFlux /= fluxHistory.size.toFloat()

        // Beat onset detection for real-time BPM estimation
        val lastOnset = if (onsetCount > 0) onsetTimesMs[(onsetWriteIdx - 1 + onsetTimesMs.size) % onsetTimesMs.size] else 0L
        if (posFlux > max(0.16f, meanFlux * 1.65f) && (nowUptimeMs - lastOnset) >= 260L) {
            onsetTimesMs[onsetWriteIdx] = nowUptimeMs
            onsetWriteIdx = (onsetWriteIdx + 1) % onsetTimesMs.size
            if (onsetCount < onsetTimesMs.size) onsetCount++
        }

        var estBpm = if (midiActive && totalE < 0.03f) EngineEarMidiEngine.bpm else 0
        var rhythmRegularity = if (midiActive) 0.86f else 0f
        if (onsetCount >= 4) {
            val intervals = ArrayList<Long>(onsetCount)
            val validN = min(onsetCount, onsetTimesMs.size)
            for (k in 1 until validN) {
                val tNew = onsetTimesMs[(onsetWriteIdx - k + onsetTimesMs.size) % onsetTimesMs.size]
                val tOld = onsetTimesMs[(onsetWriteIdx - k - 1 + onsetTimesMs.size) % onsetTimesMs.size]
                val dt = tNew - tOld
                if (dt in 280L..1100L) intervals.add(dt)
            }
            if (intervals.size >= 3) {
                intervals.sort()
                val medMs = intervals[intervals.size / 2].toFloat()
                var mad = 0f
                for (iv in intervals) mad += abs(iv - medMs)
                mad /= intervals.size.toFloat()
                rhythmRegularity = (1f - (mad / medMs.coerceAtLeast(1f)) * 2.2f).coerceIn(0f, 1f)
                var rawBpm = (60000f / medMs).roundToInt()
                while (rawBpm < 68) rawBpm *= 2
                while (rawBpm > 178) rawBpm /= 2
                estBpm = rawBpm
            }
        }

        val denom = totalE.coerceAtLeast(1e-4f)
        val subR = subE / denom
        val lowMidR = bassMidE / denom
        val midR = coreMidE / denom
        val presR = presE / denom
        val airR = airE / denom

        // Spectral flatness (geometric mean / arithmetic mean): tonal music/voice has structured peaks (0.28..0.78), white noise ~ 0.92+
        val geomMean = kotlin.math.exp((logSum / 16f).toDouble()).toFloat()
        val arithMean = (arithSum / 16f).coerceAtLeast(1e-4f)
        val flatness = (geomMean / arithMean).coerceIn(0f, 1f)
        val tonality = (1f - flatness).coerceIn(0f, 1f)

        // Distinguish Music vs Speech vs Noise:
        // Speech concentrates >68% energy in vocal formants (bands 4..10) with weak sub-bass (<7%) and irregular syllabic cadence.
        // Music combines multi-band harmonic spread (bass + mid + treble) OR rhythmic periodicity!
        val fullRangeSpread = (if (subR + lowMidR > 0.16f) 0.36f else 0.08f) +
            (if (midR > 0.18f) 0.28f else 0.10f) +
            (if (presR + airR > 0.10f) 0.22f else 0.05f)
        val speechLikely = (midR > 0.64f && subR < 0.065f && airR < 0.075f && rhythmRegularity < 0.45f)
        val noiseLikely = (flatness > 0.84f && rhythmRegularity < 0.32f && tonality < 0.20f)

        var musicScore01 = (fullRangeSpread * 0.52f + tonality * 0.28f + rhythmRegularity * 0.34f).coerceIn(0f, 0.99f)
        if (speechLikely) musicScore01 *= 0.42f
        if (noiseLikely) musicScore01 *= 0.35f
        if (midiActive && totalE < 0.04f) musicScore01 = 0.94f

        val musicGate01 = (gatePct / 100f).coerceIn(0.55f, 0.90f)
        val speechCert01 = if (speechLikely) (0.52f + midR * 0.36f + tonality * 0.18f).coerceIn(0f, 0.98f) else 0f
        val isMusic = musicScore01 >= musicGate01
        val isConfirmedSpeech = !isMusic && speechLikely && speechCert01 >= musicGate01
        // Reject ambiguous sub-threshold broadband frames instead of emitting false-positive genre/speech flashes!
        if (!isMusic && !isConfirmedSpeech) {
            consecutiveCandidateFrames = 0
            for (i in genreVotes.indices) genreVotes[i] *= 0.88f
            val heldSnap = resolveHeldOrIdleSnapshot(nowUptimeMs)
            latest = heldSnap
            return heldSnap
        }

        val targetGenre: DetectedGenre = if (!isMusic) {
            DetectedGenre.VOICE_SPEECH
        } else {
            when {
                subR >= 0.34f && airR >= 0.08f && (estBpm in 66..108 || meanFlux > 0.09f) ->
                    DetectedGenre.HIPHOP_SUBBASS
                (subR + lowMidR) >= 0.26f && (presR + airR) >= 0.18f && (rhythmRegularity >= 0.48f || estBpm >= 114) ->
                    DetectedGenre.ELECTRONIC_SYNTH
                midR >= 0.38f && presR >= 0.18f && meanFlux >= 0.11f ->
                    DetectedGenre.ROCK_DRIVE
                meanFlux < 0.055f && tonality >= 0.34f && airR < 0.16f ->
                    DetectedGenre.AMBIENT_DRONE
                lowMidR >= 0.24f && midR >= 0.34f && airR < 0.09f && meanFlux < 0.10f ->
                    DetectedGenre.CLASSICAL_ORCHESTRAL
                lowMidR >= 0.18f && presR >= 0.14f && rhythmRegularity in 0.22f..0.62f ->
                    DetectedGenre.JAZZ_SWING
                else ->
                    DetectedGenre.FOLK_ACOUSTIC
            }
        }

        if (targetGenre.ordinal == candidateGenreOrdinal) {
            consecutiveCandidateFrames++
        } else {
            candidateGenreOrdinal = targetGenre.ordinal
            consecutiveCandidateFrames = 1
        }
        // Require MIN_CONFIRM_FRAMES consecutive qualifying frames (unless internal MIDI Studio is playing)
        if (!midiActive && consecutiveCandidateFrames < MIN_CONFIRM_FRAMES) {
            val heldSnap = resolveHeldOrIdleSnapshot(nowUptimeMs)
            latest = heldSnap
            return heldSnap
        }

        // Exponential temporal smoothing across genre votes so genre readout never flickers frame-to-frame!
        for (i in genreVotes.indices) {
            genreVotes[i] = genreVotes[i] * 0.86f + (if (i == targetGenre.ordinal) 0.28f else 0f)
        }
        var bestIdx = targetGenre.ordinal
        var bestVote = -1f
        for (i in genreVotes.indices) {
            if (i == DetectedGenre.SILENCE_IDLE.ordinal || i == DetectedGenre.AMBIENT_NOISE.ordinal) continue
            if (genreVotes[i] > bestVote) {
                bestVote = genreVotes[i]
                bestIdx = i
            }
        }
        val stableGenre = DetectedGenre.values()[bestIdx]
        val finalIsMusic = stableGenre != DetectedGenre.VOICE_SPEECH &&
            stableGenre != DetectedGenre.AMBIENT_NOISE &&
            stableGenre != DetectedGenre.SILENCE_IDLE
        val certPct = ((if (finalIsMusic) musicScore01 else speechCert01) * 100f).roundToInt().coerceIn(gatePct, 99)

        val keyBase = KEY_NAMES[(peakBand + (if (lowMidR > midR) 3 else 0)) % KEY_NAMES.size]
        val modeSuffix = if (subR + lowMidR > midR * 0.92f) "m" else " Maj"

        val out = MusicGenreSnapshot(
            isMusic = finalIsMusic,
            musicConfidencePct = certPct,
            genre = stableGenre,
            estimatedBpm = estBpm,
            estimatedKey = "$keyBase$modeSuffix",
            subBassRatio = subR,
            midHarmonicRatio = midR,
            airRatio = airR,
            isHeldObservation = false,
            holdRemainingSec = DETECTION_HOLD_MS / 1000f,
            thresholdPct = gatePct,
        )
        lastConfirmedSnapshot = out
        lastConfirmedUptimeMs = nowUptimeMs
        val badgeItem = "${stableGenre.badge} (${certPct}%)"
        if (recentHistoryRing.lastOrNull()?.startsWith(stableGenre.badge) != true) {
            if (recentHistoryRing.size >= 3) recentHistoryRing.removeAt(0)
            recentHistoryRing.add(badgeItem)
        } else {
            recentHistoryRing[recentHistoryRing.lastIndex] = badgeItem
        }
        latest = out
        return out
    }
}

/**
 * Hardware-accelerated 16-Band Segmented LED EQ Spectrum Analyzer, Live Music & Genre Detector,
 * and Waterfall Spectrogram.
 */
class EqSpectrumAnalyzerView(context: Context) : View(context) {

    private val currentBands = FloatArray(16)
    private val peakHolds = FloatArray(16)
    private val peakHoldVel = FloatArray(16)
    private val scopeWave = FloatArray(128)
    private val wavePath = Path()
    private var scopePeakAbs: Float = 0f
    var showOscilloscopeTrace: Boolean = true
    var latestMusicGenre: SenviaMusicGenreDetector.MusicGenreSnapshot = SenviaMusicGenreDetector.latest
        private set
    var diagnosticsModeEnabled: Boolean = false
    var diagnosticsBannerLine: String = ""
    var diagnosticsHealthy: Boolean = true

    private val wfCols = 96
    private val wfRows = 84
    private val wfBitmap: Bitmap = Bitmap.createBitmap(wfCols, wfRows, Bitmap.Config.ARGB_8888).apply {
        eraseColor(0xFF030B0E.toInt())
    }
    private val wfRowPixels = IntArray(wfCols)
    private val wfShiftPixels = IntArray(wfCols * (wfRows - 1))

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFF040D10.toInt() }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xCC081D24.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = 0x4427848A
    }
    private val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x3227848A }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF93BEC4.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val genrePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SenviaUiChrome.ACCENT_GOLD
        textAlign = Paint.Align.LEFT
    }
    private val bmpPaint = Paint().apply { isFilterBitmap = true }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xEE38F8FF.toInt()
    }
    private val zeroLinePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x55E2E8F0
    }
    private val tmpRect = RectF()
    private val dstRect = Rect()

    init {
        isClickable = true
        setOnClickListener {
            showOscilloscopeTrace = !showOscilloscopeTrace
            invalidate()
        }
    }

    fun pushWaveformSnapshot(samples128: FloatArray) {
        val n = min(scopeWave.size, samples128.size)
        var pk = 0f
        for (i in 0 until n) {
            val s = samples128[i].coerceIn(-1f, 1f)
            scopeWave[i] = s
            val av = abs(s)
            if (av > pk) pk = av
        }
        scopePeakAbs = pk
        postInvalidateOnAnimation()
    }

    fun pushSpectrum(bandsPermille: IntArray) {
        for (i in 0 until 16) {
            val target = (bandsPermille.getOrElse(i) { 0 }.coerceIn(0, 1000)) / 1000f
            currentBands[i] = if (target > currentBands[i]) {
                currentBands[i] * 0.30f + target * 0.70f
            } else {
                (currentBands[i] - 0.045f).coerceAtLeast(target)
            }

            if (currentBands[i] >= peakHolds[i]) {
                peakHolds[i] = currentBands[i]
                peakHoldVel[i] = 0.004f
            } else {
                peakHolds[i] = (peakHolds[i] - peakHoldVel[i]).coerceAtLeast(0f)
                peakHoldVel[i] = (peakHoldVel[i] + 0.0028f).coerceAtMost(0.05f)
            }
        }

        latestMusicGenre = SenviaMusicGenreDetector.analyzeFrame(currentBands)
        if (EngineEarBridge.isCapturing) {
            for (wi in 0 until 128) scopeWave[wi] = EngineEarBridge.latestLiveScopeWave128[wi].coerceIn(-1f, 1f)
            scopePeakAbs = EngineEarBridge.latestLiveScopePeak
        } else if (latestMidiScopePeak > 0.002f) {
            for (wi in 0 until 128) scopeWave[wi] = latestMidiScopeWave128[wi].coerceIn(-1f, 1f)
            scopePeakAbs = latestMidiScopePeak
        } else if (EngineEarBridge.latestLiveScopePeak > 0.002f) {
            for (wi in 0 until 128) scopeWave[wi] = EngineEarBridge.latestLiveScopeWave128[wi].coerceIn(-1f, 1f)
            scopePeakAbs = EngineEarBridge.latestLiveScopePeak
        }

        wfBitmap.getPixels(wfShiftPixels, 0, wfCols, 0, 0, wfCols, wfRows - 1)
        wfBitmap.setPixels(wfShiftPixels, 0, wfCols, 0, 1, wfCols, wfRows - 1)

        for (x in 0 until wfCols) {
            val pos = (x.toFloat() / (wfCols - 1)) * 15f
            val b0 = pos.toInt().coerceIn(0, 15)
            val b1 = (b0 + 1).coerceAtMost(15)
            val frac = pos - b0
            val v = (currentBands[b0] * (1f - frac) + currentBands[b1] * frac).coerceIn(0f, 1f)
            wfRowPixels[x] = spectrumWaterfallColor(v)
        }
        wfBitmap.setPixels(wfRowPixels, 0, wfCols, 0, 0, wfCols, 1)
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return

        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val sd = resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)
        labelPaint.typeface = tf
        labelPaint.textSize = 8.6f * sd
        genrePaint.typeface = tf
        genrePaint.textSize = 9.4f * sd

        val cornerR = 12f * d
        canvas.drawRoundRect(0f, 0f, w, h, cornerR, cornerR, bgPaint)
        canvas.drawRoundRect(0.75f, 0.75f, w - 0.75f, h - 0.75f, cornerR, cornerR, borderPaint)

        val pad = 10f * d
        // Live Music, BPM, Key & Genre Detection HUD pill across top of Spectrum Analyzer!
        val bannerH = 20f * d
        tmpRect.set(pad, 6f * d, w - pad, 6f * d + bannerH)
        canvas.drawRoundRect(tmpRect, 6f * d, 6f * d, badgeBgPaint)
        if (diagnosticsModeEnabled && diagnosticsBannerLine.isNotBlank()) {
            genrePaint.color = if (diagnosticsHealthy) 0xFF34D399.toInt() else 0xFFFBBF24.toInt()
            canvas.drawText(diagnosticsBannerLine.take(76), pad + 7f * d, 6f * d + 13.8f * d, genrePaint)
        } else {
            val mg = latestMusicGenre
            genrePaint.color = mg.genre.accentArgb
            canvas.drawText(mg.hudLine().take(68), pad + 7f * d, 6f * d + 13.8f * d, genrePaint)
        }

        val eqTop = 6f * d + bannerH + 5f * d
        val gutterH = 18f * d
        val eqBottom = (h * 0.56f).coerceAtLeast(eqTop + 28f * d)
        val labelBaselineY = eqBottom + 11.2f * d
        val wfTop = (eqBottom + gutterH).coerceAtMost(h - pad - 18f * d)
        val wfBottom = (h - pad).coerceAtLeast(wfTop + 8f * d)

        val numSegments = 16
        val colSpan = (w - pad * 2f) / 16f
        val barW = (colSpan * 0.74f).coerceAtLeast(4f * d)
        val eqH = max(20f * d, eqBottom - eqTop)
        val segStep = eqH / numSegments
        val segH = (segStep * 0.72f).coerceAtLeast(1.8f * d)

        canvas.drawLine(pad, eqBottom, w - pad, eqBottom, gridPaint)

        for (b in 0 until 16) {
            val bx = pad + b * colSpan + (colSpan - barW) * 0.5f
            val activeSegs = (currentBands[b] * numSegments).toInt().coerceIn(0, numSegments)

            for (s in 0 until numSegments) {
                val syBottom = eqBottom - s * segStep
                val syTop = syBottom - segH
                tmpRect.set(bx, syTop, bx + barW, syBottom)
                if (s < activeSegs) {
                    segPaint.color = when {
                        s >= 13 -> 0xFFEF4444.toInt()
                        s >= 8 -> 0xFFFACC15.toInt()
                        else -> 0xFF22C55E.toInt()
                    }
                } else {
                    segPaint.color = 0x24174047
                }
                canvas.drawRoundRect(tmpRect, 2f * d, 2f * d, segPaint)
            }

            if (peakHolds[b] > 0.015f || currentBands[b] > 0.015f) {
                val peakSeg = (peakHolds[b] * (numSegments - 1)).coerceIn(0f, (numSegments - 1).toFloat())
                val py = (eqBottom - peakSeg * segStep - segH).coerceAtLeast(eqTop)
                tmpRect.set(bx, py, bx + barW, py + max(2f, 1.8f * d))
                segPaint.color = 0xFFE4F9FA.toInt()
                canvas.drawRoundRect(tmpRect, 1.2f * d, 1.2f * d, segPaint)
            }

            if (b % 2 == 0) {
                val halfLw = labelPaint.measureText(FREQ_LABELS[b]) * 0.5f
                val lx = (bx + barW * 0.5f).coerceIn(pad + halfLw, (w - pad - halfLw).coerceAtLeast(pad + halfLw))
                canvas.drawText(FREQ_LABELS[b], lx, labelBaselineY, labelPaint)
            }
        }

        dstRect.set(pad.toInt(), wfTop.toInt(), (w - pad).toInt(), wfBottom.toInt())
        canvas.drawBitmap(wfBitmap, null, dstRect, bmpPaint)
        canvas.drawRect(pad, wfTop, w - pad, wfBottom, gridPaint)

        // Live PCM Oscilloscope Waveform Trace overlaid on waterfall viewport (tap analyzer to toggle)
        if (showOscilloscopeTrace && (wfBottom - wfTop) > 16f * d) {
            val wfMidY = (wfTop + wfBottom) * 0.5f
            val wfHalfH = (wfBottom - wfTop) * 0.44f
            canvas.drawLine(pad, wfMidY, w - pad, wfMidY, zeroLinePaint)
            wavePaint.strokeWidth = 1.6f * d
            wavePath.reset()
            val usableW = max(1f, (w - pad * 2f))
            for (i in 0 until 128) {
                val wx = pad + usableW * (i / 127f)
                val wy = wfMidY - scopeWave[i].coerceIn(-1f, 1f) * wfHalfH
                if (i == 0) wavePath.moveTo(wx, wy) else wavePath.lineTo(wx, wy)
            }
            canvas.drawPath(wavePath, wavePaint)
            val pkDb = if (scopePeakAbs > 1e-4f) (20.0 * ln(scopePeakAbs.toDouble()) / ln(10.0)).toFloat().coerceIn(-96f, 0f) else -96f
            val bassLimDb = latestMbLowGrDb
            val scopeLabel = if (EngineEarBridge.isCapturing) {
                String.format(
                    Locale.US,
                    "LIVE %dkHz PK %.1fdB • EQ %+.0f/%+.0f/%+.0f",
                    EngineEarBridge.recordSampleRateHz / 1000,
                    pkDb,
                    SenviaLiveAudioEqProcessor.liveLowGainDb,
                    SenviaLiveAudioEqProcessor.liveMidGainDb,
                    SenviaLiveAudioEqProcessor.liveHighGainDb,
                )
            } else {
                String.format(Locale.US, "SCOPE PK %.1fdB • BASS-LIM %.1fdB", pkDb, bassLimDb)
            }
            val prevAlign = genrePaint.textAlign
            val pillW = genrePaint.measureText(scopeLabel) + 10f * d
            tmpRect.set(w - pad - pillW - 3f * d, wfTop + 2f * d, w - pad - 3f * d, wfTop + 15f * d)
            canvas.drawRoundRect(tmpRect, 4f * d, 4f * d, badgeBgPaint)
            genrePaint.color = if (scopePeakAbs > 0.96f) 0xFFEF4444.toInt() else 0xEE38F8FF.toInt()
            genrePaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(scopeLabel, w - pad - 7f * d, wfTop + 12.2f * d, genrePaint)
            genrePaint.textAlign = prevAlign
        }
    }

    private fun spectrumWaterfallColor(v: Float): Int = when {
        v < 0.08f -> blend(0xFF030B0E.toInt(), 0xFF092338.toInt(), v / 0.08f)
        v < 0.30f -> blend(0xFF092338.toInt(), 0xFF1E88A8.toInt(), (v - 0.08f) / 0.22f)
        v < 0.55f -> blend(0xFF1E88A8.toInt(), 0xFF22C55E.toInt(), (v - 0.30f) / 0.25f)
        v < 0.80f -> blend(0xFF22C55E.toInt(), 0xFFFACC15.toInt(), (v - 0.55f) / 0.25f)
        else -> blend(0xFFFACC15.toInt(), 0xFFEF4444.toInt(), (v - 0.80f) / 0.20f)
    }

    private fun blend(c0: Int, c1: Int, tRaw: Float): Int {
        val t = tRaw.coerceIn(0f, 1f)
        val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * t).toInt()
        val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * t).toInt()
        val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * t).toInt()
        return Color.rgb(r, g, b)
    }

    companion object {
        private val FREQ_LABELS = arrayOf(
            "60", "110", "170", "260", "380", "560", "820", "1.2k",
            "1.6k", "2.2k", "3k", "3.9k", "4.9k", "5.8k", "6.7k", "7.5k",
        )
    }
}
