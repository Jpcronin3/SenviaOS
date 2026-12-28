package com.senvia.workspace.audio

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.Equalizer
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// =============================================================================
// SenviaOS Unified GLES 3.0 + YouTube VDJ Mixer Studio
// Features:
//  - Unified Master Output Stage (Audio + Video + Aspect-Correct Scaling)
//  - Aspect-Ratio Preserving Fit/Fill Video Scaling for Recorded Phone & Landscape Videos
//  - Live Dual-Deck Visual Beatgrid, BPM Beat-Matching (SYNC) & Phase Nudge
//  - Per-Channel 3-Band EQ (LOW/MID/HIGH), Band Kills, Filter Sweep & Instant CUT Switch
//  - 7 Real-Time GLES3 VDJ Blend & Club FX + 1/4-Beat Stutter Roll
//  - YouTube Cue Mix / Playlist Queue & Official IFrame Deck Integration
// =============================================================================

data class VdjYouTubeCueItem(
    val id: String,
    val title: String,
    val videoId: String? = null,
    val playlistId: String? = null,
)

class VdjChannelStripState(val deckLabel: String) {
    @Volatile var gainFader01: Float = 0.90f
    @Volatile var eqLow01: Float = 0.50f   // 0.0 = -15dB, 0.5 = 0dB, 1.0 = +12dB
    @Volatile var eqMid01: Float = 0.50f
    @Volatile var eqHigh01: Float = 0.50f
    @Volatile var killLow: Boolean = false
    @Volatile var killMid: Boolean = false
    @Volatile var killHigh: Boolean = false
    @Volatile var cutoffSwitchActive: Boolean = false // Hard channel mute / DJ transform cut!
    @Volatile var filterSweep01: Float = 0.50f // 0.0 = LPF dark, 0.5 = OPEN, 1.0 = HPF bright
    @Volatile var baseBpm: Float = 124.0f
    @Volatile var playbackRate: Float = 1.0f
    @Volatile var phaseOffsetMs: Long = 0L

    val effectiveBpm: Float
        get() = (baseBpm * playbackRate).coerceIn(50f, 240f)

    fun effectiveLowLevel01(): Float {
        if (killLow) return 0f
        val hpfCut = ((filterSweep01 - 0.54f) / 0.46f).coerceIn(0f, 1f)
        return (eqLow01 * (1f - hpfCut)).coerceIn(0f, 1f)
    }

    fun effectiveMidLevel01(): Float {
        if (killMid) return 0f
        val extremeCut = (abs(filterSweep01 - 0.5f) * 0.65f).coerceIn(0f, 0.55f)
        return (eqMid01 * (1f - extremeCut)).coerceIn(0f, 1f)
    }

    fun effectiveHighLevel01(): Float {
        if (killHigh) return 0f
        val lpfCut = ((0.46f - filterSweep01) / 0.46f).coerceIn(0f, 1f)
        return (eqHigh01 * (1f - lpfCut)).coerceIn(0f, 1f)
    }

    /** Broadband gain scaling when a channel lacks hardware Equalizer bands (e.g. YouTube IFrame). */
    fun broadbandEqFactor(): Float {
        if (cutoffSwitchActive) return 0f
        val l = effectiveLowLevel01()
        val m = effectiveMidLevel01()
        val h = effectiveHighLevel01()
        if (l <= 0.01f && m <= 0.01f && h <= 0.01f) return 0f
        val avg = (l * 0.36f + m * 0.38f + h * 0.26f)
        return (avg * 1.85f).coerceIn(0.0f, 1.15f)
    }
}

enum class VdjQuantizeDiv(val divisionsPerBar: Int, val label: String) {
    SIXTEENTH(16, "Q: 1/16"),
    EIGHTH(8, "Q: 1/8"),
    QUARTER(4, "Q: 1/4");

    fun next(): VdjQuantizeDiv = values()[(ordinal + 1) % values().size]
}

data class VdjBeatChopStepEvent(
    val stepIndex: Int,
    val deckAActive: Boolean,
    val deckBActive: Boolean,
    val seekDeckA: Boolean,
    val seekDeckB: Boolean,
    val offsetMsA: Long,
    val offsetMsB: Long,
)

/**
 * Quantized Left/Right Deck Beat-Chopping Loop Buffer & Single-Line 16-Bar Sample Loop Sequencer.
 * Supports:
 *  - Independent Left Deck (Deck A) & Right Deck (Deck B) loop capture & loop enable.
 *  - 1-Bar (1/16th), 2-Bar, 4-Bar, and Single-Line 16-Bar Sample Loop (1 bar per pad!).
 *  - Live Tap-to-Play Pad Performance mode (tap any pad 1..16 to immediately jump & play that slice)
 *    as well as Pattern Edit mode (toggle/paint active steps in single-line or 2x16 dual-deck grid).
 */
class VdjBeatChopSequencer {
    val steps: Array<BooleanArray> = Array(2) { BooleanArray(16) }

    @Volatile var quantizeDiv: VdjQuantizeDiv = VdjQuantizeDiv.SIXTEENTH
    @Volatile var loopBars: Int = 16 // 16-Bar Sample Loop (default), or 1 / 2 / 4 Bars
    @Volatile var loopStartMsA: Long = 0L
    @Volatile var loopStartMsB: Long = 0L
    @Volatile var bufferedA: Boolean = false
    @Volatile var bufferedB: Boolean = false
    @Volatile var loopActiveA: Boolean = false
    @Volatile var loopActiveB: Boolean = false
    @Volatile var remixLoopActive: Boolean = false
    @Volatile var singleLineMode: Boolean = true
    @Volatile var liveTapPlayMode: Boolean = true
    /** When true, live pad taps snap cleanly onto the next beat boundary so performance never drifts off-beat! */
    @Volatile var quantizeLiveTap: Boolean = true
    /** Target deck for single-line 16-pad sampler: 0 = Left Deck A, 1 = Right Deck B, 2 = Dual A+B. */
    @Volatile var activeSamplerDeck: Int = 0
    @Volatile var currentStep: Int = 0
    @Volatile var chopGateOpenA: Boolean = true
    @Volatile var chopGateOpenB: Boolean = true
    @Volatile var activePresetName: String = "16-Bar Loop"
    @Volatile var lastTriggeredPadDeck: Int = -1
    @Volatile var lastTriggeredPadCol: Int = -1
    @Volatile var lastTriggeredPadAtMs: Long = 0L
    @Volatile var pendingLivePadDeck: Int = -1
    @Volatile var pendingLivePadCol: Int = -1
    @Volatile var pendingLivePadFireMs: Long = 0L

    private var clockEpochMs: Long = 0L
    private var lastEvaluatedStep: Int = -1

    init {
        // Default: all 16 bars active on both decks for immediate seamless 16-bar sample looping
        for (i in 0 until 16) {
            steps[0][i] = true
            steps[1][i] = true
        }
    }

    fun isStepActive(deckRow: Int, stepIdx: Int): Boolean {
        if (deckRow !in 0..1 || stepIdx !in 0..15) return false
        return steps[deckRow][stepIdx]
    }

    fun setStep(deckRow: Int, stepIdx: Int, active: Boolean) {
        if (deckRow !in 0..1 || stepIdx !in 0..15) return
        steps[deckRow][stepIdx] = active
        activePresetName = "Custom"
    }

    fun toggleStep(deckRow: Int, stepIdx: Int): Boolean {
        if (deckRow !in 0..1 || stepIdx !in 0..15) return false
        val next = !steps[deckRow][stepIdx]
        steps[deckRow][stepIdx] = next
        activePresetName = "Custom"
        return next
    }

    fun cycleLoopBars(): Int {
        loopBars = when (loopBars) {
            1 -> 2
            2 -> 4
            4 -> 16
            else -> 1
        }
        return loopBars
    }

    fun cycleActiveSamplerDeck(): Int {
        activeSamplerDeck = (activeSamplerDeck + 1) % 3
        return activeSamplerDeck
    }

    fun activeSamplerDeckLabel(): String = when (activeSamplerDeck) {
        0 -> "L: Deck A"
        1 -> "R: Deck B"
        else -> "L+R: Dual"
    }

    /** Snaps a deck playback timestamp to the nearest quantized beat/bar grid anchor. */
    fun quantizeAnchorMs(rawPosMs: Long, bpm: Float): Long {
        val safePos = rawPosMs.coerceAtLeast(0L)
        val beatMs = 60_000.0 / bpm.toDouble().coerceIn(50.0, 220.0)
        val gridMs = if (loopBars >= 16) {
            beatMs * 4.0 // Snap 16-bar sample loop starts cleanly to bar downbeats
        } else {
            (beatMs * 4.0) / quantizeDiv.divisionsPerBar.toDouble()
        }
        if (gridMs <= 1.0) return safePos
        val snapped = kotlin.math.round(safePos.toDouble() / gridMs) * gridMs
        return snapped.toLong().coerceAtLeast(0L)
    }

    /** Duration in milliseconds of one pad/square across the active loop span (1, 2, 4, or 16 bars). */
    fun stepDurationMs(bpm: Float): Long {
        val beatMs = 60_000.0 / bpm.toDouble().coerceIn(50.0, 220.0)
        val safeBars = when (loopBars) {
            1, 2, 4, 16 -> loopBars
            else -> loopBars.coerceIn(1, 16)
        }
        val totalLoopMs = beatMs * 4.0 * safeBars.toDouble()
        return (totalLoopMs / 16.0).toLong().coerceAtLeast(45L)
    }

    /** Quantized slice offset from a deck's buffered loop start for pad index `0..15`. */
    fun sliceOffsetMs(stepIdx: Int, bpm: Float): Long {
        val safeIdx = stepIdx.coerceIn(0, 15)
        if (loopBars >= 16) {
            // 16-bar single-line sample loop: each pad = 1 exact full bar!
            return safeIdx.toLong() * stepDurationMs(bpm)
        }
        val quantStepGroup = (16 / quantizeDiv.divisionsPerBar).coerceAtLeast(1)
        val quantizedIdx = (safeIdx / quantStepGroup) * quantStepGroup
        return quantizedIdx.toLong() * stepDurationMs(bpm)
    }

    fun captureDeckBuffer(isDeckA: Boolean, posMs: Long, bpm: Float) {
        if (isDeckA) {
            loopStartMsA = quantizeAnchorMs(posMs, bpm)
            bufferedA = true
        } else {
            loopStartMsB = quantizeAnchorMs(posMs, bpm)
            bufferedB = true
        }
        resetClock(SystemClock.uptimeMillis())
    }

    fun captureBuffers(posMsA: Long, posMsB: Long, bpmA: Float, bpmB: Float, hasDeckA: Boolean, hasDeckB: Boolean) {
        if (hasDeckA) {
            loopStartMsA = quantizeAnchorMs(posMsA, bpmA)
            bufferedA = true
        }
        if (hasDeckB) {
            loopStartMsB = quantizeAnchorMs(posMsB, bpmB)
            bufferedB = true
        }
        resetClock(SystemClock.uptimeMillis())
    }

    fun computeLivePadTargetMs(deckRow: Int, stepIdx: Int, bpm: Float): Long {
        val safeIdx = stepIdx.coerceIn(0, 15)
        val base = if (deckRow == 0) loopStartMsA else loopStartMsB
        lastTriggeredPadDeck = deckRow
        lastTriggeredPadCol = safeIdx
        lastTriggeredPadAtMs = SystemClock.uptimeMillis()
        return base + sliceOffsetMs(safeIdx, bpm)
    }

    /** Queues a live pad trigger to fire cleanly on the next beat boundary (zero off-beat drift!). */
    fun scheduleQuantizedPadTrigger(targetDeckMode: Int, stepIdx: Int, nowMs: Long, bpm: Float): Long {
        val beatMs = (60_000.0 / bpm.toDouble().coerceIn(50.0, 220.0)).toLong().coerceAtLeast(180L)
        if (clockEpochMs <= 0L) clockEpochMs = nowMs
        val elapsed = (nowMs - clockEpochMs).coerceAtLeast(0L)
        val rem = beatMs - (elapsed % beatMs)
        val waitMs = if (rem < 35L) rem + beatMs else rem
        val fireAt = nowMs + waitMs
        pendingLivePadDeck = targetDeckMode
        pendingLivePadCol = stepIdx.coerceIn(0, 15)
        pendingLivePadFireMs = fireAt
        return waitMs
    }

    /** Returns `(targetDeckMode, stepIdx)` when a quantized pad trigger is due, else null. */
    fun pollDueQuantizedPadTrigger(nowMs: Long): Pair<Int, Int>? {
        val col = pendingLivePadCol
        val deck = pendingLivePadDeck
        val fireAt = pendingLivePadFireMs
        if (col !in 0..15 || deck < 0 || fireAt <= 0L) return null
        if (nowMs < fireAt) return null
        pendingLivePadDeck = -1
        pendingLivePadCol = -1
        pendingLivePadFireMs = 0L
        return deck to col
    }

    fun resetClock(nowMs: Long = SystemClock.uptimeMillis()) {
        clockEpochMs = nowMs
        lastEvaluatedStep = -1
        currentStep = 0
    }

    fun applyPreset(presetIdx: Int): String {
        for (i in 0 until 16) {
            steps[0][i] = false
            steps[1][i] = false
        }
        when (presetIdx % 6) {
            0 -> {
                // Full 16-Bar / Dual Continuous Sample Loop
                activePresetName = "16-Bar Loop"
                for (i in 0 until 16) {
                    steps[0][i] = true
                    steps[1][i] = true
                }
            }
            1 -> {
                // Alternating 2-step A/B beat chop
                activePresetName = "A/B Chop"
                for (i in 0 until 16) {
                    val isA = ((i / 2) % 2) == 0
                    steps[0][i] = isA
                    steps[1][i] = !isA
                }
            }
            2 -> {
                // Half-Bar swap (first 8 steps Deck A, last 8 steps Deck B)
                activePresetName = "Half-Bar"
                for (i in 0 until 8) steps[0][i] = true
                for (i in 8 until 16) steps[1][i] = true
            }
            3 -> {
                // Syncopated Breakbeat remix chop across both decks
                activePresetName = "Breakbeat"
                val aMask = intArrayOf(0, 1, 2, 6, 7, 10, 12, 13)
                val bMask = intArrayOf(3, 4, 5, 8, 9, 11, 14, 15)
                for (i in aMask) steps[0][i] = true
                for (i in bMask) steps[1][i] = true
            }
            4 -> {
                // Rapid 1-step ping-pong stutter chop
                activePresetName = "Stutter"
                for (i in 0 until 16) {
                    steps[0][i] = (i % 2) == 0
                    steps[1][i] = (i % 2) == 1
                }
            }
            else -> {
                activePresetName = "Clear"
            }
        }
        return activePresetName
    }

    /**
     * Advances the quantized 16-step beatgrid clock and returns a trigger event on step boundaries.
     * Supports independent Left Deck (A) and Right Deck (B) loop active flags so either deck or both
     * can run a quantized sample loop while the other plays freely!
     */
    fun evaluateStep(nowMs: Long, bpmA: Float, bpmB: Float): VdjBeatChopStepEvent? {
        val anyLoop = remixLoopActive || loopActiveA || loopActiveB
        if (!anyLoop) {
            chopGateOpenA = true
            chopGateOpenB = true
            return null
        }
        if (clockEpochMs <= 0L) clockEpochMs = nowMs
        val refBpm = if (loopActiveB && !loopActiveA) bpmB else bpmA
        val stepMs = stepDurationMs(refBpm)
        val elapsed = (nowMs - clockEpochMs).coerceAtLeast(0L)
        val idx = ((elapsed / stepMs) % 16L).toInt()
        if (idx == lastEvaluatedStep) return null

        val prevIdx = lastEvaluatedStep
        lastEvaluatedStep = idx
        currentStep = idx

        val runA = loopActiveA || (remixLoopActive && !loopActiveB)
        val runB = loopActiveB || (remixLoopActive && !loopActiveA)

        val actA = if (runA) steps[0][idx] else true
        val actB = if (runB) steps[1][idx] else true
        val prevActA = if (prevIdx in 0..15) steps[0][prevIdx] else false
        val prevActB = if (prevIdx in 0..15) steps[1][prevIdx] else false

        val quantStepGroup = if (loopBars >= 16) 1 else (16 / quantizeDiv.divisionsPerBar).coerceAtLeast(1)
        val onQuantBoundary = (idx % quantStepGroup) == 0
        val wrapped = (idx == 0)

        chopGateOpenA = actA
        chopGateOpenB = actB

        val seekA = runA && actA && (wrapped || !prevActA || (onQuantBoundary && quantStepGroup == 1 && !prevActA))
        val seekB = runB && actB && (wrapped || !prevActB || (onQuantBoundary && quantStepGroup == 1 && !prevActB))
        return VdjBeatChopStepEvent(
            stepIndex = idx,
            deckAActive = actA,
            deckBActive = actB,
            seekDeckA = seekA,
            seekDeckB = seekB,
            offsetMsA = sliceOffsetMs(idx, bpmA),
            offsetMsB = sliceOffsetMs(idx, bpmB),
        )
    }
}

object EngineEarVdjController {

    enum class BlendShaderMode(val id: Int, val label: String) {
        ALPHA_XFADE(0, "Alpha X-Fade"),
        LUMA_KEY_HI(1, "Luma Key (Bright)"),
        LUMA_KEY_LO(2, "Luma Key (Shadow)"),
        SPLIT_WIPE(3, "Split Wipe"),
        ADDITIVE_GLOW(4, "Additive Club"),
        KALEIDO_MIRROR(5, "Kaleido 4-Way"),
        GLITCH_SCAN(6, "Glitch / VHS");

        fun next(): BlendShaderMode = values()[(ordinal + 1) % values().size]
    }

    enum class StageSourceMode(val label: String) {
        GLES_LOCAL_DECKS("🎬 GLES3 Local Video"),
        YOUTUBE_DUAL_WEB("📺 YouTube / Playlists");

        fun next(): StageSourceMode = values()[(ordinal + 1) % values().size]
    }

    enum class VideoScaleMode(val label: String) {
        FIT_CONTAIN("📐 Fit Aspect"),
        FILL_CROP("🔲 Fill Crop");

        fun next(): VideoScaleMode = values()[(ordinal + 1) % values().size]
    }

    @Volatile var stageSourceMode: StageSourceMode = StageSourceMode.GLES_LOCAL_DECKS
    @Volatile var blendMode: BlendShaderMode = BlendShaderMode.ALPHA_XFADE
    @Volatile var videoScaleMode: VideoScaleMode = VideoScaleMode.FIT_CONTAIN
    @Volatile var unifiedYouTubeBlend: Boolean = true
    @Volatile var beatgridVisible: Boolean = true
    @Volatile var stutterRollActive: Boolean = false

    @Volatile var masterOutputGain01: Float = 0.92f
    @Volatile var crossfader01: Float = 0.50f
    @Volatile var lumaKeyBase: Float = 0.42f
    @Volatile var lumaSoftness: Float = 0.16f
    @Volatile var rgbSplitAmount: Float = 0.24f
    @Volatile var strobeSensitivity: Float = 0.35f
    @Volatile var beatReactiveEnabled: Boolean = true

    val channelA = VdjChannelStripState("A")
    val channelB = VdjChannelStripState("B")

    @Volatile var deckARate: Float = 1.0f
    @Volatile var deckBRate: Float = 1.0f

    // Persistent Multi-Codec Deck Sessions (live across page switches, Activity transitions, and Home screen!)
    val deckSessionA = VdjMultiCodecDeckSession(isDeckA = true)
    val deckSessionB = VdjMultiCodecDeckSession(isDeckA = false)
    @Volatile var deckAPlaying: Boolean = false
    @Volatile var deckBPlaying: Boolean = false
    @Volatile var deckAHasVideo: Boolean = false
    @Volatile var deckBHasVideo: Boolean = false
    @Volatile var deckALabel: String = "DECK A • Ready"
    @Volatile var deckBLabel: String = "DECK B • Ready"
    @Volatile var deckCodecBadgeA: String = "READY"
    @Volatile var deckCodecBadgeB: String = "READY"
    @Volatile var deckVisualModeA: VdjDeckVisualMode = VdjDeckVisualMode.IDLE_SYNTH
    @Volatile var deckVisualModeB: VdjDeckVisualMode = VdjDeckVisualMode.IDLE_SYNTH
    @Volatile var deckSpinAngleRadA: Float = 0f
    @Volatile var deckSpinAngleRadB: Float = 0f
    @Volatile var videoWidthA: Int = 16
    @Volatile var videoHeightA: Int = 9
    @Volatile var videoWidthB: Int = 16
    @Volatile var videoHeightB: Int = 9
    val hotCuesMsA = IntArray(4) { -1 }
    val hotCuesMsB = IntArray(4) { -1 }

    fun sessionFor(isDeckA: Boolean): VdjMultiCodecDeckSession = if (isDeckA) deckSessionA else deckSessionB

    fun isDeckLoaded(isDeckA: Boolean): Boolean =
        if (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB) ytPageLoaded else sessionFor(isDeckA).isLoaded

    fun pollPendingSoftFrame(isDeckA: Boolean): VdjSoftFrame? = sessionFor(isDeckA).pollPendingSoftFrame()

    fun toggleSingleDeckPlayPause(isDeckA: Boolean): Boolean {
        val next = sessionFor(isDeckA).togglePlayPause()
        if (isDeckA) deckAPlaying = next else deckBPlaying = next
        if (next) ensurePersistentClockRunning()
        publishBusState()
        onUiStateChangedListener?.invoke()
        return next
    }

    // Persistent YouTube Stage WebView (re-parented cleanly so YouTube mixes also survive page switches!)
    @Volatile var persistentYtWebView: WebView? = null
    @Volatile var ytPageLoaded: Boolean = false
    @Volatile var lastYtStatusText: String = ""

    // Quantized Buffer & 2x16 Beat-Chopping Remix Sequencer
    val beatChop = VdjBeatChopSequencer()
    @Volatile var stutterPhaseGateOpen: Boolean = true
    @Volatile var mixRecordingActive: Boolean = false

    // 64-slot scrolling dual-deck energy waveform history for live visual kick/drop spotting
    val waveformA = FloatArray(64)
    val waveformB = FloatArray(64)
    @Volatile var waveformCursor: Int = 0

    fun pushWaveformEnergySample(energyA: Float, energyB: Float) {
        val idx = waveformCursor and 63
        waveformA[idx] = energyA.coerceIn(0f, 1f)
        waveformB[idx] = energyB.coerceIn(0f, 1f)
        waveformCursor = (waveformCursor + 1) and 63
    }

    private var activeSurfaceA: Surface? = null
    private var activeSurfaceB: Surface? = null
    private val persistentHandler = Handler(Looper.getMainLooper())
    private var persistentClockRunning = false
    @Volatile var onUiTickListener: (() -> Unit)? = null
    @Volatile var onUiStateChangedListener: (() -> Unit)? = null

    private val persistentClockRunnable = object : Runnable {
        override fun run() {
            val anyLive = deckAPlaying || deckBPlaying || beatChop.remixLoopActive
            if (!anyLive && (onUiTickListener == null || !com.senvia.workspace.config.SenviaPreferences.sentiaCoreActiveCached)) {
                persistentClockRunning = false
                return
            }
            val nowMs = SystemClock.uptimeMillis()
            var gainsDirty = false

            if (stutterRollActive) {
                val quarterMs = (60_000.0 / channelA.effectiveBpm.toDouble().coerceAtLeast(60.0) * 0.25).toLong().coerceAtLeast(45L)
                val openNow = ((nowMs / quarterMs) % 2L) == 0L
                if (openNow != stutterPhaseGateOpen) {
                    stutterPhaseGateOpen = openNow
                    gainsDirty = true
                }
            } else if (!stutterPhaseGateOpen) {
                stutterPhaseGateOpen = true
                gainsDirty = true
            }

            val duePad = beatChop.pollDueQuantizedPadTrigger(nowMs)
            if (duePad != null) {
                executeSamplerPadSeekNow(duePad.first, duePad.second)
                gainsDirty = true
            }

            if (beatChop.remixLoopActive) {
                val ev = beatChop.evaluateStep(nowMs, channelA.effectiveBpm, channelB.effectiveBpm)
                if (ev != null) {
                    gainsDirty = true
                    if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) {
                        if (ev.seekDeckA && beatChop.bufferedA) {
                            seekDeckExactMs(isDeckA = true, targetMs = beatChop.loopStartMsA + ev.offsetMsA)
                        }
                        if (ev.seekDeckB && beatChop.bufferedB) {
                            seekDeckExactMs(isDeckA = false, targetMs = beatChop.loopStartMsB + ev.offsetMsB)
                        }
                    } else if (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB) {
                        if (ev.seekDeckA && beatChop.bufferedA) {
                            val secA = (beatChop.loopStartMsA + ev.offsetMsA) / 1000.0
                            persistentYtWebView?.evaluateJavascript(String.format(Locale.US, "vdjSeekSec('A', %.3f);", secA), null)
                        }
                        if (ev.seekDeckB && beatChop.bufferedB) {
                            val secB = (beatChop.loopStartMsB + ev.offsetMsB) / 1000.0
                            persistentYtWebView?.evaluateJavascript(String.format(Locale.US, "vdjSeekSec('B', %.3f);", secB), null)
                        }
                    }
                }
            }

            if (gainsDirty) {
                applyPersistentDeckAudioGains()
                pushPersistentYouTubeMixState()
            }
            if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) {
                deckAPlaying = deckSessionA.isPlaying
                deckBPlaying = deckSessionB.isPlaying
                deckAHasVideo = deckSessionA.hasVideo
                deckBHasVideo = deckSessionB.hasVideo
                deckVisualModeA = deckSessionA.visualMode
                deckVisualModeB = deckSessionB.visualMode
                deckCodecBadgeA = deckSessionA.codecBadge
                deckCodecBadgeB = deckSessionB.codecBadge
                deckALabel = deckSessionA.loadedTitle
                deckBLabel = deckSessionB.loadedTitle
                videoWidthA = deckSessionA.videoWidth
                videoHeightA = deckSessionA.videoHeight
                videoWidthB = deckSessionB.videoWidth
                videoHeightB = deckSessionB.videoHeight
                if (deckAPlaying) deckSpinAngleRadA = (deckSpinAngleRadA + 0.125f * deckARate) % (PI.toFloat() * 2f)
                if (deckBPlaying) deckSpinAngleRadB = (deckSpinAngleRadB + 0.125f * deckBRate) % (PI.toFloat() * 2f)
            }
            val (gA, gB) = unifiedMasterDeckGains(stutterGateOpen = stutterPhaseGateOpen)
            val realEnvA = if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) deckSessionA.sampleRealEnvelopeEnergy() else 0f
            val realEnvB = if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) deckSessionB.sampleRealEnvelopeEnergy() else 0f
            val beatPulse = (specSubBass * 0.62f + specMidPunch * 0.38f + specBeatStrobe * 0.25f)
            val rawWaveA = if (realEnvA > 0.01f) realEnvA else (0.18f + beatPulse + 0.14f * abs(sin(nowMs * 0.006f)))
            val rawWaveB = if (realEnvB > 0.01f) realEnvB else (0.18f + beatPulse + 0.14f * abs(cos(nowMs * 0.0065f)))
            val beatWaveA = if (deckAPlaying) (rawWaveA * gA).coerceIn(0f, 1f) else 0.04f
            val beatWaveB = if (deckBPlaying) (rawWaveB * gB).coerceIn(0f, 1f) else 0.04f
            if (realEnvA > 0.01f || realEnvB > 0.01f) {
                val mixE = max(realEnvA * gA, realEnvB * gB).coerceIn(0f, 1f)
                specSubBass = specSubBass * 0.72f + mixE * 0.28f
                specMidPunch = specMidPunch * 0.76f + (mixE * 0.88f) * 0.24f
                specHighAir = specHighAir * 0.78f + (mixE * 0.70f) * 0.22f
            }
            pushWaveformEnergySample(beatWaveA, beatWaveB)
            onUiTickListener?.invoke()
            persistentHandler.postDelayed(this, 36L)
        }
    }

    fun pauseIdleClockIfNotPlaying() {
        val anyLive = deckAPlaying || deckBPlaying || beatChop.remixLoopActive
        if (!anyLive) {
            persistentClockRunning = false
            persistentHandler.removeCallbacks(persistentClockRunnable)
        }
    }

    fun ensurePersistentClockRunning() {
        if (!persistentClockRunning) {
            persistentClockRunning = true
            persistentHandler.removeCallbacks(persistentClockRunnable)
            persistentHandler.post(persistentClockRunnable)
        }
    }

    fun attachVideoSurfaces(sA: Surface?, sB: Surface?) {
        activeSurfaceA = sA
        activeSurfaceB = sB
        deckSessionA.attachSurface(sA)
        deckSessionB.attachSurface(sB)
    }

    /** Detaches GL surfaces without stopping or releasing active persistent VDJ audio playback! */
    fun detachVideoSurfaces(expectedA: Surface? = null, expectedB: Surface? = null) {
        if (expectedA == null || activeSurfaceA === expectedA) {
            activeSurfaceA = null
            deckSessionA.attachSurface(null)
        }
        if (expectedB == null || activeSurfaceB === expectedB) {
            activeSurfaceB = null
            deckSessionB.attachSurface(null)
        }
    }

    fun currentDeckPositionsMs(): Pair<Long, Long> {
        val pA = if (deckAPlaying) deckSessionA.positionMs() else 0L
        val pB = if (deckBPlaying) deckSessionB.positionMs() else 0L
        return pA to pB
    }

    fun seekDeckExactMs(isDeckA: Boolean, targetMs: Long) {
        sessionFor(isDeckA).seekExactMs(targetMs.coerceAtLeast(0L))
    }

    fun applyChannelEqualizer(isDeckA: Boolean) {
        sessionFor(isDeckA).applyChannelEq()
    }

    fun applyPersistentDeckAudioGains() {
        val (gA, gB) = unifiedMasterDeckGains(stutterGateOpen = stutterPhaseGateOpen)
        deckSessionA.applyGain(gA)
        deckSessionB.applyGain(gB)
    }

    fun pushPersistentYouTubeMixState() {
        val (gA, gB) = unifiedMasterDeckGains(stutterGateOpen = stutterPhaseGateOpen)
        val volA = (gA * 100f).roundToInt().coerceIn(0, 100)
        val volB = (gB * 100f).roundToInt().coerceIn(0, 100)
        val xfade = String.format(Locale.US, "%.3f", crossfader01)
        val unified = if (unifiedYouTubeBlend) "true" else "false"
        persistentYtWebView?.evaluateJavascript("vdjSetMix($volA, $volB, $xfade, $unified);", null)
    }

    fun applyDeckPlaybackRate(isDeckA: Boolean, rate: Float) {
        val clamped = rate.coerceIn(0.60f, 1.65f)
        if (isDeckA) {
            deckARate = clamped
            channelA.playbackRate = clamped
        } else {
            deckBRate = clamped
            channelB.playbackRate = clamped
        }
        if (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB) {
            val snapped = when {
                clamped < 0.88f -> 0.75f
                clamped < 1.12f -> 1.0f
                clamped < 1.38f -> 1.25f
                else -> 1.5f
            }
            persistentYtWebView?.evaluateJavascript("vdjSetRate('${if (isDeckA) "A" else "B"}', $snapped);", null)
            return
        }
        sessionFor(isDeckA).applyPlaybackRate(clamped)
    }

    fun loadUriIntoDeck(
        context: Context,
        isDeckA: Boolean,
        uri: android.net.Uri,
        onPreparedUi: (String) -> Unit = {},
    ) {
        val resolved = VdjMediaFormatCatalog.resolveSafUriToPlayableFile(context, uri)
        if (resolved == null) {
            Toast.makeText(context, "Could not resolve selected media URI", Toast.LENGTH_SHORT).show()
            return
        }
        loadLocalFileIntoDeck(context, isDeckA, resolved, onPreparedUi)
    }

    fun loadLocalFileIntoDeck(
        context: Context,
        isDeckA: Boolean,
        file: File,
        onPreparedUi: (String) -> Unit = {},
    ) {
        stageSourceMode = StageSourceMode.GLES_LOCAL_DECKS
        val session = sessionFor(isDeckA)
        session.attachSurface(if (isDeckA) activeSurfaceA else activeSurfaceB)
        if (isDeckA) hotCuesMsA.fill(-1) else hotCuesMsB.fill(-1)
        applyPersistentDeckAudioGains()
        session.loadFile(context, file) { msg ->
            if (isDeckA) {
                deckAHasVideo = session.hasVideo
                deckAPlaying = session.isPlaying
                deckALabel = session.loadedTitle
                deckCodecBadgeA = session.codecBadge
                deckVisualModeA = session.visualMode
                videoWidthA = session.videoWidth
                videoHeightA = session.videoHeight
                beatChop.loopStartMsA = 0L
                beatChop.bufferedA = true
            } else {
                deckBHasVideo = session.hasVideo
                deckBPlaying = session.isPlaying
                deckBLabel = session.loadedTitle
                deckCodecBadgeB = session.codecBadge
                deckVisualModeB = session.visualMode
                videoWidthB = session.videoWidth
                videoHeightB = session.videoHeight
                beatChop.loopStartMsB = 0L
                beatChop.bufferedB = true
            }
            applyPersistentDeckAudioGains()
            ensurePersistentClockRunning()
            publishBusState()
            onPreparedUi(msg)
            onUiStateChangedListener?.invoke()
        }
    }

    fun captureSingleDeckLoopBuffer(isDeckA: Boolean): String {
        val rawPos = if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) sessionFor(isDeckA).positionMs() else 0L
        val bpm = if (isDeckA) channelA.effectiveBpm else channelB.effectiveBpm
        beatChop.captureDeckBuffer(isDeckA = isDeckA, posMs = rawPos, bpm = bpm)
        beatChop.activeSamplerDeck = if (isDeckA) 0 else 1
        publishBusState()
        onUiStateChangedListener?.invoke()
        val anchorSec = (if (isDeckA) beatChop.loopStartMsA else beatChop.loopStartMsB) / 1000.0
        val deckTag = if (isDeckA) "Left Deck A" else "Right Deck B"
        return String.format(Locale.US, "📥 %s %d-Bar Sample Loop anchored @ %.2fs", deckTag, beatChop.loopBars, anchorSec)
    }

    fun toggleDeckSamplerLoop(isDeckA: Boolean): Boolean {
        if (isDeckA) {
            if (!beatChop.loopActiveA) {
                if (!beatChop.bufferedA) captureSingleDeckLoopBuffer(isDeckA = true)
                beatChop.loopActiveA = true
                beatChop.remixLoopActive = true
                beatChop.resetClock(SystemClock.uptimeMillis())
                ensurePersistentClockRunning()
            } else {
                beatChop.loopActiveA = false
                beatChop.chopGateOpenA = true
                if (!beatChop.loopActiveB) beatChop.remixLoopActive = false
                applyPersistentDeckAudioGains()
                pushPersistentYouTubeMixState()
            }
        } else {
            if (!beatChop.loopActiveB) {
                if (!beatChop.bufferedB) captureSingleDeckLoopBuffer(isDeckA = false)
                beatChop.loopActiveB = true
                beatChop.remixLoopActive = true
                beatChop.resetClock(SystemClock.uptimeMillis())
                ensurePersistentClockRunning()
            } else {
                beatChop.loopActiveB = false
                beatChop.chopGateOpenB = true
                if (!beatChop.loopActiveA) beatChop.remixLoopActive = false
                applyPersistentDeckAudioGains()
                pushPersistentYouTubeMixState()
            }
        }
        publishBusState()
        onUiStateChangedListener?.invoke()
        return if (isDeckA) beatChop.loopActiveA else beatChop.loopActiveB
    }

    /** Immediately jumps to & plays the tapped sampler pad slice (or snaps to next beat if Q-Snap is ON!). */
    fun triggerSamplerPadLive(targetDeckMode: Int, stepIdx: Int): String {
        val safeIdx = stepIdx.coerceIn(0, 15)
        val anyPlaying = deckAPlaying || deckBPlaying
        if (beatChop.quantizeLiveTap && anyPlaying) {
            val bpm = if (targetDeckMode == 1) channelB.effectiveBpm else channelA.effectiveBpm
            val waitMs = beatChop.scheduleQuantizedPadTrigger(targetDeckMode, safeIdx, SystemClock.uptimeMillis(), bpm)
            ensurePersistentClockRunning()
            onUiStateChangedListener?.invoke()
            val unitTag = if (beatChop.loopBars >= 16) "Bar ${safeIdx + 1}/16" else "Slice ${safeIdx + 1}/16"
            return "⏱ Q-Snap Armed: $unitTag (firing in ${waitMs}ms on next beat)"
        }
        return executeSamplerPadSeekNow(targetDeckMode, safeIdx)
    }

    fun executeSamplerPadSeekNow(targetDeckMode: Int, stepIdx: Int): String {
        val safeIdx = stepIdx.coerceIn(0, 15)
        val playA = (targetDeckMode == 0 || targetDeckMode == 2)
        val playB = (targetDeckMode == 1 || targetDeckMode == 2)
        var targetSecA = 0.0
        var targetSecB = 0.0

        if (playA) {
            if (!beatChop.bufferedA) captureSingleDeckLoopBuffer(isDeckA = true)
            val tgtMs = beatChop.computeLivePadTargetMs(0, safeIdx, channelA.effectiveBpm)
            targetSecA = tgtMs / 1000.0
            beatChop.chopGateOpenA = true
            if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) {
                seekDeckExactMs(isDeckA = true, targetMs = tgtMs)
                deckSessionA.resume()
                deckAPlaying = deckSessionA.isPlaying
            } else if (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB) {
                persistentYtWebView?.evaluateJavascript(String.format(Locale.US, "vdjSeekSec('A', %.3f); vdjSetPlaying('A', true);", targetSecA), null)
                deckAPlaying = true
            }
        }
        if (playB) {
            if (!beatChop.bufferedB) captureSingleDeckLoopBuffer(isDeckA = false)
            val tgtMs = beatChop.computeLivePadTargetMs(1, safeIdx, channelB.effectiveBpm)
            targetSecB = tgtMs / 1000.0
            beatChop.chopGateOpenB = true
            if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) {
                seekDeckExactMs(isDeckA = false, targetMs = tgtMs)
                deckSessionB.resume()
                deckBPlaying = deckSessionB.isPlaying
            } else if (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB) {
                persistentYtWebView?.evaluateJavascript(String.format(Locale.US, "vdjSeekSec('B', %.3f); vdjSetPlaying('B', true);", targetSecB), null)
                deckBPlaying = true
            }
        }
        applyPersistentDeckAudioGains()
        pushPersistentYouTubeMixState()
        ensurePersistentClockRunning()
        publishBusState()
        onUiStateChangedListener?.invoke()

        val unitTag = if (beatChop.loopBars >= 16) "Bar ${safeIdx + 1}/16" else "Slice ${safeIdx + 1}/16"
        return when {
            playA && playB -> String.format(Locale.US, "🎹 Live A+B • %s (A@%.2fs | B@%.2fs)", unitTag, targetSecA, targetSecB)
            playA -> String.format(Locale.US, "🎹 Live Left A • %s (%.2fs)", unitTag, targetSecA)
            else -> String.format(Locale.US, "🎹 Live Right B • %s (%.2fs)", unitTag, targetSecB)
        }
    }

    /** Skips active playing VDJ deck(s) forward or backward by `deltaMs` (for Lock Screen & Quick Transport controls). */
    fun skipActiveDecksByMs(deltaMs: Long) {
        if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) {
            if ((deckAPlaying || !deckBPlaying) && deckSessionA.isLoaded) {
                val cur = deckSessionA.positionMs()
                val dur = deckSessionA.durationMs.coerceAtLeast(1L)
                seekDeckExactMs(isDeckA = true, targetMs = (cur + deltaMs).coerceIn(0L, dur))
            }
            if (deckBPlaying && deckSessionB.isLoaded) {
                val cur = deckSessionB.positionMs()
                val dur = deckSessionB.durationMs.coerceAtLeast(1L)
                seekDeckExactMs(isDeckA = false, targetMs = (cur + deltaMs).coerceIn(0L, dur))
            }
        } else if (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB) {
            val deltaSec = deltaMs / 1000.0
            if (deckAPlaying || !deckBPlaying) {
                persistentYtWebView?.evaluateJavascript(
                    String.format(Locale.US, "if(window.playerA&&playerA.getCurrentTime){vdjSeekSec('A', Math.max(0, playerA.getCurrentTime() + (%.2f)));}", deltaSec),
                    null,
                )
            }
            if (deckBPlaying) {
                persistentYtWebView?.evaluateJavascript(
                    String.format(Locale.US, "if(window.playerB&&playerB.getCurrentTime){vdjSeekSec('B', Math.max(0, playerB.getCurrentTime() + (%.2f)));}", deltaSec),
                    null,
                )
            }
        }
        onUiStateChangedListener?.invoke()
    }

    fun captureQuantizedLoopBuffers(): String {
        val (posA, posB) = if (stageSourceMode == StageSourceMode.GLES_LOCAL_DECKS) {
            deckSessionA.positionMs() to deckSessionB.positionMs()
        } else {
            0L to 0L
        }
        val hasA = deckSessionA.isLoaded || deckAPlaying
        val hasB = deckSessionB.isLoaded || deckBPlaying
        beatChop.captureBuffers(
            posMsA = posA,
            posMsB = posB,
            bpmA = channelA.effectiveBpm,
            bpmB = channelB.effectiveBpm,
            hasDeckA = hasA || !hasB,
            hasDeckB = hasB || !hasA,
        )
        publishBusState()
        return String.format(
            Locale.US,
            "Buffered %d-Bar Quantized Loops (%s) • A@%.2fs | B@%.2fs",
            beatChop.loopBars,
            beatChop.quantizeDiv.label,
            beatChop.loopStartMsA / 1000.0,
            beatChop.loopStartMsB / 1000.0,
        )
    }

    fun toggleRemixLoop(): Boolean {
        if (!beatChop.remixLoopActive) {
            if (!beatChop.bufferedA && !beatChop.bufferedB) {
                captureQuantizedLoopBuffers()
            }
            beatChop.loopActiveA = true
            beatChop.loopActiveB = true
            beatChop.remixLoopActive = true
            beatChop.resetClock(SystemClock.uptimeMillis())
            ensurePersistentClockRunning()
        } else {
            beatChop.loopActiveA = false
            beatChop.loopActiveB = false
            beatChop.remixLoopActive = false
            beatChop.chopGateOpenA = true
            beatChop.chopGateOpenB = true
            applyPersistentDeckAudioGains()
            pushPersistentYouTubeMixState()
        }
        publishBusState()
        onUiStateChangedListener?.invoke()
        return beatChop.remixLoopActive
    }

    /** Toggles Pause/Resume for persistent Home-screen & cross-page VDJ controls. */
    fun togglePauseResumeAllActive() {
        val anyPlaying = deckAPlaying || deckBPlaying
        if (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB) {
            val next = !anyPlaying
            if (deckAPlaying || !deckBPlaying) {
                deckAPlaying = next
                persistentYtWebView?.evaluateJavascript("vdjSetPlaying('A', $next);", null)
            }
            if (deckBPlaying) {
                deckBPlaying = next
                persistentYtWebView?.evaluateJavascript("vdjSetPlaying('B', $next);", null)
            }
            publishBusState()
            onUiStateChangedListener?.invoke()
            return
        }
        if (anyPlaying) {
            deckSessionA.pause()
            deckSessionB.pause()
            deckAPlaying = false
            deckBPlaying = false
        } else {
            if (deckSessionA.isLoaded) { deckSessionA.resume(); deckAPlaying = deckSessionA.isPlaying }
            if (deckSessionB.isLoaded) { deckSessionB.resume(); deckBPlaying = deckSessionB.isPlaying }
            if (deckAPlaying || deckBPlaying) ensurePersistentClockRunning()
        }
        publishBusState()
        onUiStateChangedListener?.invoke()
    }

    /** Explicit Stop from Home/Cognitive Core bar or user action (releases players & clears bus). */
    fun stopAllDecks() {
        beatChop.remixLoopActive = false
        beatChop.chopGateOpenA = true
        beatChop.chopGateOpenB = true
        stutterRollActive = false
        stutterPhaseGateOpen = true
        deckSessionA.release()
        deckSessionB.release()
        deckAPlaying = false
        deckBPlaying = false
        deckAHasVideo = false
        deckBHasVideo = false
        deckVisualModeA = VdjDeckVisualMode.IDLE_SYNTH
        deckVisualModeB = VdjDeckVisualMode.IDLE_SYNTH
        deckCodecBadgeA = "READY"
        deckCodecBadgeB = "READY"
        deckALabel = "DECK A • Ready"
        deckBLabel = "DECK B • Ready"
        persistentYtWebView?.evaluateJavascript("vdjSetPlaying('A', false); vdjSetPlaying('B', false);", null)
        EngineEarActiveBus.setVdjState(false, "STANDBY")
        onUiStateChangedListener?.invoke()
    }

    fun publishBusState() {
        val active = deckAPlaying || deckBPlaying || beatChop.remixLoopActive
        val hasLoaded = deckSessionA.isLoaded || deckSessionB.isLoaded || (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB && ytPageLoaded)
        if (!active && !hasLoaded) {
            EngineEarActiveBus.setVdjState(false, "STANDBY")
            return
        }
        val tag = buildString {
            append(if (active) "LIVE" else "PAUSED")
            append(" • ")
            append(String.format(Locale.US, "%.0f BPM", channelA.effectiveBpm))
            if (beatChop.remixLoopActive) {
                append(" • 2×16 ").append(beatChop.activePresetName)
            } else if (deckAPlaying && deckBPlaying) {
                append(" • A+B MIX")
            } else if (deckAPlaying) {
                append(" • ").append(deckALabel.take(14))
            } else if (deckBPlaying) {
                append(" • ").append(deckBLabel.take(14))
            }
        }
        EngineEarActiveBus.setVdjState(true, tag)
    }

    @Volatile var specSubBass: Float = 0f
    @Volatile var specMidPunch: Float = 0f
    @Volatile var specHighAir: Float = 0f
    @Volatile var specBeatStrobe: Float = 0f
    private var prevBassFluxRef: Float = 0f

    val youtubeCueQueue = CopyOnWriteArrayList<VdjYouTubeCueItem>().apply {
        add(VdjYouTubeCueItem("cue_lofi_1", "Deep House Sunset Mix (Demo Cue)", videoId = "jfKfPfyJRdk"))
        add(VdjYouTubeCueItem("cue_synth_2", "Synthwave / Chillwave Radio (Demo Cue)", videoId = "4xDzrJKXOOY"))
    }

    private val tapTimestampsMs = LongArray(6)
    private var tapCount = 0

    fun ingest16BandSpectrum(bands16: IntArray) {
        if (bands16.size < 16) return
        val bassNow = ((bands16[0] * 1.15f + bands16[1] * 1.05f + bands16[2] * 0.80f) / 3000f).coerceIn(0f, 1f)
        val midNow = ((bands16[4] + bands16[5] + bands16[6] + bands16[7] + bands16[8] + bands16[9]) / 6000f).coerceIn(0f, 1f)
        val highNow = ((bands16[11] + bands16[12] + bands16[13] + bands16[14] + bands16[15]) / 5000f).coerceIn(0f, 1f)

        val positiveFlux = (bassNow - prevBassFluxRef).coerceAtLeast(0f)
        prevBassFluxRef = prevBassFluxRef * 0.84f + bassNow * 0.16f

        specSubBass = if (bassNow > specSubBass) (specSubBass * 0.35f + bassNow * 0.65f) else (specSubBass * 0.88f)
        specMidPunch = if (midNow > specMidPunch) (specMidPunch * 0.45f + midNow * 0.55f) else (specMidPunch * 0.90f)
        specHighAir = if (highNow > specHighAir) (specHighAir * 0.40f + highNow * 0.60f) else (specHighAir * 0.88f)

        val strobeTrig = if (positiveFlux > 0.16f) (positiveFlux * 2.6f).coerceIn(0f, 1f) else 0f
        specBeatStrobe = max(strobeTrig, specBeatStrobe * 0.78f).coerceIn(0f, 1f)
    }

    fun equalPowerGains(xfade: Float = crossfader01): Pair<Float, Float> {
        val t = xfade.coerceIn(0f, 1f)
        val rad = t * (PI.toFloat() * 0.5f)
        return Pair(cos(rad.toDouble()).toFloat(), sin(rad.toDouble()).toFloat())
    }

    /**
     * Unified Master Output gain stage for Deck A & Deck B incorporating:
     * Master volume, equal-power crossfader, per-channel fader, per-channel CUT switch,
     * EQ/filter attenuation, 1/4-beat stutter roll, and 2x16 Beat-Chop Remix slice gates.
     */
    fun unifiedMasterDeckGains(stutterGateOpen: Boolean = true): Pair<Float, Float> {
        val (xfA, xfB) = equalPowerGains(crossfader01)
        val gate = if (stutterGateOpen) 1.0f else 0.08f
        val chopA = if (!beatChop.remixLoopActive || beatChop.chopGateOpenA) 1.0f else 0.0f
        val chopB = if (!beatChop.remixLoopActive || beatChop.chopGateOpenB) 1.0f else 0.0f
        // When 2x16 remix loop is active, lift the crossfader floor slightly so both A & B beat chops punch cleanly
        val effXfA = if (beatChop.remixLoopActive) max(xfA, 0.72f) else xfA
        val effXfB = if (beatChop.remixLoopActive) max(xfB, 0.72f) else xfB
        val useBroadbandEq = (stageSourceMode == StageSourceMode.YOUTUBE_DUAL_WEB)
        val eqFactorA = if (useBroadbandEq) channelA.broadbandEqFactor() else 1.0f
        val eqFactorB = if (useBroadbandEq) channelB.broadbandEqFactor() else 1.0f
        val gA = if (channelA.cutoffSwitchActive || chopA <= 0.01f) 0f else {
            (masterOutputGain01 * effXfA * channelA.gainFader01 * eqFactorA * gate * chopA).coerceIn(0f, 1f)
        }
        val gB = if (channelB.cutoffSwitchActive || chopB <= 0.01f) 0f else {
            (masterOutputGain01 * effXfB * channelB.gainFader01 * eqFactorB * gate * chopB).coerceIn(0f, 1f)
        }
        return gA to gB
    }

    /**
     * Computes exact UV scaling multipliers `(scaleX, scaleY)` around UV center `(0.5, 0.5)` so recorded
     * portrait or landscape videos never stretch or distort inside any viewport aspect ratio.
     */
    fun computeAspectUvScale(
        videoWidth: Int,
        videoHeight: Int,
        viewportWidth: Int,
        viewportHeight: Int,
        scaleMode: VideoScaleMode,
    ): Pair<Float, Float> {
        if (videoWidth <= 0 || videoHeight <= 0 || viewportWidth <= 0 || viewportHeight <= 0) {
            return 1.0f to 1.0f
        }
        val vidAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val viewAspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val ratio = viewAspect / vidAspect
        return when (scaleMode) {
            VideoScaleMode.FIT_CONTAIN -> {
                if (ratio > 1.0f) {
                    // Viewport wider than video (e.g. portrait phone video on landscape stage): pillarbox X
                    ratio to 1.0f
                } else {
                    // Viewport taller than video (e.g. ultrawide cinema video): letterbox Y
                    1.0f to (1.0f / ratio.coerceAtLeast(1e-4f))
                }
            }
            VideoScaleMode.FILL_CROP -> {
                if (ratio > 1.0f) {
                    1.0f to (1.0f / ratio)
                } else {
                    ratio to 1.0f
                }
            }
        }
    }

    /**
     * Beat-matching rate solver: returns playback speed multiplier `targetBpm / sourceBaseBpm`
     * clamped to clean DJ pitch range `[0.60, 1.65]`.
     */
    fun computeBeatMatchRate(sourceBaseBpm: Float, targetEffectiveBpm: Float): Float {
        if (sourceBaseBpm <= 10f || targetEffectiveBpm <= 10f) return 1.0f
        return (targetEffectiveBpm / sourceBaseBpm).coerceIn(0.60f, 1.65f)
    }

    /** Returns normalized phase alignment delta in `[-0.5, +0.5]` beats between Deck A & Deck B beatgrids. */
    fun computeBeatPhaseDelta(posMsA: Long, posMsB: Long): Float {
        val beatMsA = 60_000.0 / channelA.effectiveBpm.toDouble().coerceAtLeast(40.0)
        val beatMsB = 60_000.0 / channelB.effectiveBpm.toDouble().coerceAtLeast(40.0)
        val phA = (((posMsA + channelA.phaseOffsetMs) % beatMsA) + beatMsA) % beatMsA / beatMsA
        val phB = (((posMsB + channelB.phaseOffsetMs) % beatMsB) + beatMsB) % beatMsB / beatMsB
        var d = phB - phA
        if (d > 0.5) d -= 1.0
        if (d < -0.5) d += 1.0
        return d.toFloat()
    }

    fun extractYouTubeVideoId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (Regex("^[A-Za-z0-9_-]{11}$").matches(trimmed)) return trimmed
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("embed/([A-Za-z0-9_-]{11})"),
            Regex("shorts/([A-Za-z0-9_-]{11})"),
            Regex("live/([A-Za-z0-9_-]{11})"),
        )
        for (rx in patterns) {
            val m = rx.find(trimmed)
            if (m != null) return m.groupValues[1]
        }
        return null
    }

    fun extractYouTubePlaylistId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val m = Regex("[?&]list=([A-Za-z0-9_-]{10,})").find(trimmed)
        if (m != null) return m.groupValues[1]
        if (Regex("^(PL|RD|OLAK5uy_|UU|LL)[A-Za-z0-9_-]{8,}$").matches(trimmed)) return trimmed
        return null
    }

    fun enqueueYouTubeInput(rawInput: String, customTitle: String = ""): VdjYouTubeCueItem? {
        val vid = extractYouTubeVideoId(rawInput)
        val listId = extractYouTubePlaylistId(rawInput)
        if (vid == null && listId == null) return null
        val label = customTitle.trim().ifBlank {
            when {
                listId != null && vid != null -> "Mix Playlist ($listId) + $vid"
                listId != null -> "YouTube Playlist ($listId)"
                else -> "YouTube Track ($vid)"
            }
        }
        val item = VdjYouTubeCueItem(
            id = "yt_${System.currentTimeMillis() % 100000L}_${youtubeCueQueue.size}",
            title = label,
            videoId = vid,
            playlistId = listId,
        )
        youtubeCueQueue.add(item)
        return item
    }

    fun registerTapTempo(): Int {
        val now = SystemClock.uptimeMillis()
        if (tapCount > 0 && (now - tapTimestampsMs[(tapCount - 1) % tapTimestampsMs.size]) > 2400L) {
            tapCount = 0
        }
        tapTimestampsMs[tapCount % tapTimestampsMs.size] = now
        tapCount++
        if (tapCount < 2) return EngineEarMidiEngine.bpm

        val samples = minOf(tapCount, tapTimestampsMs.size)
        val newestIdx = (tapCount - 1) % tapTimestampsMs.size
        val oldestIdx = (tapCount - samples) % tapTimestampsMs.size
        val spanMs = (tapTimestampsMs[newestIdx] - tapTimestampsMs[oldestIdx]).coerceAtLeast(1L)
        val avgIntervalMs = spanMs.toDouble() / (samples - 1).toDouble()
        val computedBpm = (60_000.0 / avgIntervalMs).roundToInt().coerceIn(60, 200)
        channelA.baseBpm = computedBpm.toFloat()
        channelB.baseBpm = computedBpm.toFloat()
        return EngineEarMidiEngine.updateBpm(computedBpm)
    }

    fun scanLocalMediaFiles(context: Context, includeAudio: Boolean = true, includeVideo: Boolean = true): List<File> {
        val extRoot = Environment.getExternalStorageDirectory()
        val roots = ArrayList<File>()
        if (includeAudio) {
            roots.add(File(extRoot, "Senvia/Media/Audio"))
            roots.add(File(extRoot, "Senvia/Media"))
            roots.add(File(extRoot, "Music"))
            roots.add(File(extRoot, "Podcasts"))
            roots.add(File(extRoot, "Audiobooks"))
            roots.add(File(extRoot, "Notifications"))
            roots.add(File(extRoot, "Ringtones"))
            context.getExternalFilesDir("Audio")?.let { roots.add(it) }
            roots.add(File(com.senvia.workspace.android.SenviaRuntimeBootstrap.runtimeRoot(context), "audio_cache"))
        }
        if (includeVideo) {
            roots.add(File(extRoot, "Senvia/Media/Video"))
            roots.add(File(extRoot, "Senvia/Media"))
            roots.add(File(extRoot, "Movies"))
            roots.add(File(extRoot, "DCIM/Camera"))
            roots.add(File(extRoot, "DCIM/Screen recordings"))
            context.getExternalFilesDir("Video")?.let { roots.add(it) }
        }
        roots.add(File(extRoot, "Download"))
        roots.add(File(extRoot, "Downloads"))

        val allowedExts = buildSet {
            if (includeAudio) addAll(VdjMediaFormatCatalog.AUDIO_EXTS)
            if (includeVideo) addAll(VdjMediaFormatCatalog.VIDEO_EXTS)
        }
        val found = ArrayList<File>()
        for (dir in roots.distinctBy { it.absolutePath }) {
            if (!dir.isDirectory) continue
            runCatching {
                dir.walkTopDown().maxDepth(2).forEach { f ->
                    val ext = f.extension.lowercase(Locale.US)
                    if (f.isFile && f.length() > 256L && ext in allowedExts) {
                        found.add(f)
                    }
                }
            }
        }
        if (SenviaAudioPlayer.hasSharedAudioReadAccess(context)) {
            val stores = buildList {
                if (includeAudio) add(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to android.provider.MediaStore.Audio.Media.DATA)
                if (includeVideo) add(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI to android.provider.MediaStore.Video.Media.DATA)
            }
            for ((uri, col) in stores) {
                runCatching {
                    context.contentResolver.query(uri, arrayOf(col), null, null, null)?.use { cur ->
                        val idx = cur.getColumnIndex(col)
                        while (cur.moveToNext()) {
                            val path = if (idx >= 0) cur.getString(idx).orEmpty() else ""
                            if (path.isNotBlank()) {
                                val f = File(path)
                                if (f.isFile && f.length() > 256L && f.extension.lowercase(Locale.US) in allowedExts) {
                                    found.add(f)
                                }
                            }
                        }
                    }
                }
            }
        }
        return found.distinctBy { it.absolutePath }.sortedBy { it.name.lowercase(Locale.US) }
    }

    fun scanLocalVideoFiles(context: Context): List<File> =
        scanLocalMediaFiles(context, includeAudio = false, includeVideo = true)
}

/**
 * Live Beatgrid, Phase-Match & Unified Master VU Meter overlay drawn smoothly on top of BOTH
 * the GLES3 local video mixer and the YouTube unified deck stage.
 */
