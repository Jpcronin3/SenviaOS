package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generative Cymatic Audio-Visual Synth (`GenerativeAvInterferenceCanvasView`).
 */
class GenerativeAvInterferenceCanvasView(context: Context) : View(context) {

    enum class InterferenceTopology(val label: String) {
        CHLADNI_CYMATIC_PLATE("Chladni Cymatics"),
        BESSEL_WATER_CYMATICS("Water Cymatics"),
        RADIAL_TRIPLE_FRINGE("Radial 3-Pole"),
        HARMONIC_ORBITAL_CAUSTIC("Orbital Caustic"),
        MOIRE_LISSAJOUS_VORTEX("Moiré Vortex");

        fun next(): InterferenceTopology = values()[(ordinal + 1) % values().size]
    }

    enum class ColorPaletteMode(val label: String) {
        FIFTHS_HARMONIC("5ths Harmonic"),
        BIOLUMINESCENT("Biolum Reef"),
        SOLAR_PLASMA("Solar Plasma"),
        TWILIGHT_AURORA("Twilight Aurora");

        fun next(): ColorPaletteMode = values()[(ordinal + 1) % values().size]
    }

    enum class TouchScaleQuantizer(val label: String, val pitchClasses: IntArray) {
        CIRCLE_OF_FIFTHS("5ths", intArrayOf(0, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10, 5)),
        MAJOR_PENT_CHORDS("Maj Pent Chords", intArrayOf(0, 4, 7, 9, 12, 14)),
        MAJOR_PENTATONIC("Maj Pent", intArrayOf(0, 2, 4, 7, 9, 12)),
        MINOR_PENTATONIC("Min Pent", intArrayOf(0, 3, 5, 7, 10, 12)),
        MAJOR_IONIAN("Major (Ionian)", intArrayOf(0, 2, 4, 5, 7, 9, 11)),
        NATURAL_MINOR("Nat Minor", intArrayOf(0, 2, 3, 5, 7, 8, 10)),
        HARMONIC_MINOR("Harm Minor", intArrayOf(0, 2, 3, 5, 7, 8, 11)),
        MELODIC_MINOR("Mel Minor", intArrayOf(0, 2, 3, 5, 7, 9, 11)),
        DORIAN_MODAL("Dorian", intArrayOf(0, 2, 3, 5, 7, 9, 10, 12)),
        PHRYGIAN("Phrygian", intArrayOf(0, 1, 3, 5, 7, 8, 10)),
        LYDIAN_DREAM("Lydian", intArrayOf(0, 2, 4, 6, 7, 9, 11, 12)),
        MIXOLYDIAN("Mixolydian", intArrayOf(0, 2, 4, 5, 7, 9, 10)),
        BLUES_HEXATONIC("Blues", intArrayOf(0, 3, 5, 6, 7, 10)),
        WHOLE_TONE("Whole Tone", intArrayOf(0, 2, 4, 6, 8, 10)),
        CHROMATIC("Chromatic", intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11));

        fun next(): TouchScaleQuantizer = values()[(ordinal + 1) % values().size]
    }

    enum class PhaseMotionPreset(val label: String, val rateScale: Float) {
        SMOOTH_FLOW("Flow 1x", 1.0f),
        GENTLE_DRIFT("Calm 0.45x", 0.45f),
        ENERGETIC("Drive 1.6x", 1.60f),
        FROZEN_STANDING("Freeze", 0.0f);

        fun next(): PhaseMotionPreset = values()[(ordinal + 1) % values().size]
    }

    enum class StutterRepeatMode(val label: String, val audioDivision: Int, val periodSec: Float) {
        OFF("⚡ Stutter: OFF", 0, 0f),
        STUTTER_1_8("⚡ Stutter 1/8", 8, 0.24f),
        STUTTER_1_16("⚡ Stutter 1/16", 16, 0.12f),
        STUTTER_1_32("⚡ Stutter 1/32", 32, 0.06f);

        fun next(): StutterRepeatMode = values()[(ordinal + 1) % values().size]
    }

    companion object {
        private const val FB_W = 136
        private const val FB_H = 136
        private const val LUT_SIZE = 1024
        private const val LUT_MASK = LUT_SIZE - 1
        private val SIN_LUT = FloatArray(LUT_SIZE) { i ->
            sin(i.toDouble() * 2.0 * PI / LUT_SIZE.toDouble()).toFloat()
        }
        private val NOTE_LABELS = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

        private fun fastSin(rad: Float): Float {
            val idx = ((rad * (LUT_SIZE / (2f * PI.toFloat()))).toInt()) and LUT_MASK
            return SIN_LUT[idx]
        }

        private fun fastCos(rad: Float): Float {
            val idx = (((rad + (PI.toFloat() * 0.5f)) * (LUT_SIZE / (2f * PI.toFloat()))).toInt()) and LUT_MASK
            return SIN_LUT[idx]
        }
    }

    var topology: InterferenceTopology = InterferenceTopology.CHLADNI_CYMATIC_PLATE
        set(value) {
            field = value
            invalidate()
        }

    var cymaticSandEnabled: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var cymaticCouplingSign: Float = -1f
        set(value) {
            field = value
            invalidate()
        }

    var paletteMode: ColorPaletteMode = ColorPaletteMode.FIFTHS_HARMONIC
        set(value) {
            field = value
            invalidate()
        }

    var touchTriggersMidi: Boolean = true
    var holdXyLatch: Boolean = true
    var showNoteGridGuide: Boolean = true
    var rootKeySemitone: Int = 0
        set(value) {
            val wrapped = ((value % 12) + 12) % 12
            field = wrapped
            EngineEarMidiEngine.avRootKeySemitone = wrapped
            EngineEarMidiEngine.rootMidiNote = (48 + wrapped).coerceIn(36, 72)
            EngineEarMidiEngine.arpFifthsOffset = wrapped
            invalidate()
        }

    fun rootKeyLabel(): String = NOTE_LABELS[((rootKeySemitone % 12) + 12) % 12]

    var scaleQuantizer: TouchScaleQuantizer = TouchScaleQuantizer.MAJOR_IONIAN
        set(value) {
            field = value
            EngineEarMidiEngine.avScaleIntervals = value.pitchClasses
            invalidate()
        }
    var motionPreset: PhaseMotionPreset = PhaseMotionPreset.SMOOTH_FLOW
        set(value) {
            field = value
            invalidate()
        }
    var frameStepperFrozen: Boolean = false
        private set
    var steppedFrameNumber: Int = 0
        private set
    var stutterMode: StutterRepeatMode = StutterRepeatMode.OFF
        private set
    private var stutterAnchorPhaseSec: Float = 0f
    private var stutterAccumSec: Float = 0f

    fun toggleFrameFreeze(): Boolean {
        frameStepperFrozen = !frameStepperFrozen
        EngineEarMidiEngine.stutterFreezeLocked = frameStepperFrozen
        if (frameStepperFrozen) {
            stutterAnchorPhaseSec = phaseTimeSec
        }
        invalidate()
        return frameStepperFrozen
    }

    fun stepSingleFrame(deltaFrames: Int = 1) {
        if (!frameStepperFrozen) {
            frameStepperFrozen = true
            EngineEarMidiEngine.stutterFreezeLocked = true
        }
        steppedFrameNumber = (steppedFrameNumber + deltaFrames).coerceAtLeast(0)
        // Deterministic 1/30 s standing-wave phase step + sequencer step cursor preview!
        phaseTimeSec += (deltaFrames.toFloat() * (1.0f / 30.0f))
        stutterAnchorPhaseSec = phaseTimeSec
        val nextPreviewStep = (EngineEarMidiEngine.currentStep.get() + deltaFrames).mod(EngineEarMidiEngine.TOTAL_STEPS)
        if (!EngineEarMidiEngine.seqPlaying) {
            EngineEarMidiEngine.currentStep.set(nextPreviewStep)
        }
        targetShockAmp = 0.62f
        touchShockAmp = 0.62f
        invalidate()
    }

    fun cycleStutterMode(): StutterRepeatMode {
        stutterMode = stutterMode.next()
        stutterAnchorPhaseSec = phaseTimeSec
        stutterAccumSec = 0f
        EngineEarMidiEngine.stutterDivision = stutterMode.audioDivision
        when (stutterMode) {
            StutterRepeatMode.OFF -> {
                EngineEarMidiEngine.stutterSweepEnabled = false
            }
            StutterRepeatMode.STUTTER_1_8 -> {
                EngineEarMidiEngine.stutterRateNorm = 0.22f
                EngineEarMidiEngine.stutterSweepEnabled = true
            }
            StutterRepeatMode.STUTTER_1_16 -> {
                EngineEarMidiEngine.stutterRateNorm = 0.48f
                EngineEarMidiEngine.stutterSweepEnabled = true
            }
            StutterRepeatMode.STUTTER_1_32 -> {
                EngineEarMidiEngine.stutterRateNorm = 0.72f
                EngineEarMidiEngine.stutterSweepEnabled = true
            }
        }
        invalidate()
        return stutterMode
    }
    var activeRunLoop: Boolean = true
        set(value) {
            field = value
            if (value) postInvalidateOnAnimation()
        }

    private val fbPixels = IntArray(FB_W * FB_H)
    private val fbBitmap = Bitmap.createBitmap(FB_W, FB_H, Bitmap.Config.ARGB_8888)
    private val srcRect = Rect(0, 0, FB_W, FB_H)
    private val visCheckRect = Rect()
    private val dstRect = RectF()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val sandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sandX = FloatArray(360) { i -> 0.06f + ((i * 73 + 19) % 251) / 251f * 0.88f }
    private val sandY = FloatArray(360) { i -> 0.06f + ((i * 41 + 53) % 239) / 239f * 0.88f }
    private val sandVx = FloatArray(360)
    private val sandVy = FloatArray(360)
    private val diagBandCenterHz = floatArrayOf(
        60f, 110f, 170f, 260f, 380f, 560f, 820f, 1200f,
        1600f, 2250f, 3000f, 3900f, 4900f, 5800f, 6700f, 7500f,
    )

    private var targetFocusX: Float = 0.36f
    private var targetFocusY: Float = 0.46f
    private var focusNormX: Float = 0.36f
    private var focusNormY: Float = 0.46f
    private var secondaryNormX: Float = 0.68f
    private var secondaryNormY: Float = 0.54f
    private var isFingerDown: Boolean = false
    private var touchShockAmp: Float = 0.24f
    private var targetShockAmp: Float = 0.24f
    private var phaseTimeSec: Float = 0f
    private var smoothDtSec: Float = 0.0167f
    private var lastFrameNs: Long = 0L
    private var lastTriggeredMidiNote: Int = -1
    private var lastZoneIndex: Int = -1

    // Exponentially-smoothed wave & spectral state integrators (eliminates 100% of ring snapping & FFT jitter!)
    private var smoothKBase: Float = 26.0f
    private var smoothKBio: Float = 3.2f
    private var smoothChladniM: Float = 3.0f
    private var smoothChladniN: Float = 4.0f
    private var smoothCutoffNorm: Float = 0.45f
    private var smoothRms: Float = 0.08f
    private var smoothLf: Float = 0.20f
    private var smoothMf: Float = 0.20f
    private var smoothHf: Float = 0.15f
    private val smoothBands16 = FloatArray(16) { 0.08f }
    private val trailX = FloatArray(10) { 0.36f }
    private val trailY = FloatArray(10) { 0.46f }
    private var trailHead: Int = 0

    private val midiStepListener: (Int) -> Unit = { _ ->
        // Gentle non-jarring envelope swell (no competing postInvalidate timer!)
        targetShockAmp = (targetShockAmp + 0.16f).coerceAtMost(0.85f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameNs = System.nanoTime()
        EngineEarMidiEngine.registerStepListener(midiStepListener)
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        EngineEarMidiEngine.unregisterStepListener(midiStepListener)
        if (frameStepperFrozen) {
            EngineEarMidiEngine.stutterFreezeLocked = false
        }
        releaseTouchMidiNote()
        super.onDetachedFromWindow()
    }

    fun triggerPulseBurst() {
        targetShockAmp = 0.88f
        postInvalidateOnAnimation()
    }

    fun recenterPoles() {
        targetFocusX = 0.50f
        targetFocusY = 0.50f
        targetShockAmp = 0.55f
        postInvalidateOnAnimation()
    }

    fun resetFreezeAndStutterUiState() {
        frameStepperFrozen = false
        stutterMode = StutterRepeatMode.OFF
        stutterAccumSec = 0f
        targetShockAmp = 0.05f
        releaseTouchMidiNote()
        invalidate()
    }

    private fun releaseTouchMidiNote() {
        SenviaAvCymaticInstrumentEngine.releaseAllPolesAndDrone(clearLatch = !SenviaAvCymaticInstrumentEngine.droneLatchEnabled)
        EngineEarMidiEngine.releaseAllKeyboardPolyNotes()
        lastTriggeredMidiNote = -1
    }

    private fun mapTouchToScaleNote(nx: Float, ny: Float, isDown: Boolean, prevZone: Int): Pair<Int, Int> {
        val pitches = scaleQuantizer.pitchClasses
        val nZones = pitches.size
        val scaledX = (nx - 0.05f) / 0.90f
        val rawZone = (scaledX * nZones).toInt().coerceIn(0, nZones - 1)
        val zoneIdx = if (!isDown && prevZone in 0 until nZones && abs(rawZone - prevZone) == 1) {
            val borderX = max(rawZone, prevZone).toFloat() / nZones.toFloat()
            if (abs(scaledX - borderX) < (0.14f / nZones.toFloat())) prevZone else rawZone
        } else {
            rawZone
        }
        val pitchClass = pitches[zoneIdx]
        val octaveOffset = when {
            ny < 0.30f -> 12
            ny > 0.72f -> -12
            else -> 0
        }
        val baseRoot = 60 + rootKeySemitone
        return ((baseRoot + pitchClass + octaveOffset).coerceIn(36, 84)) to zoneIdx
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width <= 0 || height <= 0) return false
        val avEng = SenviaAvCymaticInstrumentEngine
        val action = event.actionMasked
        val actionIdx = event.actionIndex

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val pid = event.getPointerId(actionIdx)
                val nx = (event.getX(actionIdx) / width.toFloat()).coerceIn(0.05f, 0.95f)
                val ny = (event.getY(actionIdx) / height.toFloat()).coerceIn(0.06f, 0.94f)
                val slot = avEng.poles.firstOrNull { it.active && it.pointerId == pid }
                    ?: avEng.poles.firstOrNull { !it.active }
                    ?: avEng.poles[actionIdx.coerceIn(0, avEng.poles.lastIndex)]
                slot.active = true
                slot.pointerId = pid
                slot.normX = nx
                slot.normY = ny
                isFingerDown = true
                targetFocusX = nx
                targetFocusY = ny
                targetShockAmp = max(targetShockAmp, 0.72f)
                EngineEarMidiEngine.ensureStarted(context)
                EngineEarMidiEngine.avRootKeySemitone = rootKeySemitone
                EngineEarMidiEngine.avScaleIntervals = scaleQuantizer.pitchClasses
                avEng.avFilterNormY = (1f - ny).coerceIn(0f, 1f)
                val cutoff = (EngineEarMidiEngine.MIN_CUTOFF_HZ + (1f - ny) * EngineEarMidiEngine.CUTOFF_SPAN_HZ)
                    .coerceIn(220f, 4200f)
                EngineEarMidiEngine.liveCutoffHz = cutoff
                if (!EngineEarMidiEngine.formantBypass) {
                    EngineEarMidiEngine.formantX = nx
                    EngineEarMidiEngine.formantY = 1f - ny
                }
                if (touchTriggersMidi) {
                    when (avEng.playMode) {
                        SenviaAvCymaticInstrumentEngine.AvPlayMode.RIBBON_GLIDE -> {
                            val contMidi = 36f + ((nx - 0.05f) / 0.90f).coerceIn(0f, 1f) * 36f + (if (ny < 0.30f) 12f else if (ny > 0.72f) -12f else 0f)
                            val hz = (440.0 * 2.0.pow((contMidi.coerceIn(36f, 90f) - 69.0) / 12.0)).toFloat()
                            slot.targetHz = hz
                            avEng.ribbonTargetHz = hz
                            avEng.ribbonSmoothHz = hz
                            if (avEng.droneLatchEnabled) avEng.droneLatched = true
                            wakeMidiDspThreadNow()
                            EngineEarMidiEngine.publishBus()
                        }
                        SenviaAvCymaticInstrumentEngine.AvPlayMode.NODAL_STRUM -> {
                            val curSign = if (evaluateCymaticFieldAt(nx, ny) >= 0f) 1 else -1
                            slot.lastFieldSign = curSign
                            val (note, zIdx) = mapTouchToScaleNote(nx, ny, true, lastZoneIndex)
                            lastZoneIndex = zIdx
                            slot.midiNote = note
                            lastTriggeredMidiNote = note
                            EngineEarMidiEngine.noteOnKeyboardPoly(note)
                        }
                        else -> {
                            val (note, zIdx) = mapTouchToScaleNote(nx, ny, true, lastZoneIndex)
                            lastZoneIndex = zIdx
                            if (scaleQuantizer == TouchScaleQuantizer.CIRCLE_OF_FIFTHS) {
                                EngineEarMidiEngine.arpFifthsIndex = zIdx % 12
                                EngineEarMidiEngine.arpFifthsOffset = rootKeySemitone
                            } else {
                                EngineEarMidiEngine.arpFifthsOffset = (rootKeySemitone + scaleQuantizer.pitchClasses[zIdx]) % 12
                            }
                            slot.midiNote = note
                            lastTriggeredMidiNote = note
                            if (avEng.playMode == SenviaAvCymaticInstrumentEngine.AvPlayMode.CYMATIC_ARP && (EngineEarMidiEngine.avGenerativeArpPlaying || EngineEarMidiEngine.seqPlaying)) {
                                EngineEarMidiEngine.keyboardGate = false
                                EngineEarMidiEngine.rootMidiNote = note
                            } else {
                                EngineEarMidiEngine.noteOnKeyboardPoly(note)
                            }
                        }
                    }
                }
                postInvalidateOnAnimation()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                var filterSum = 0f
                var activeCnt = 0
                for (pi in 0 until event.pointerCount) {
                    val pid = event.getPointerId(pi)
                    val slot = avEng.poles.firstOrNull { it.active && it.pointerId == pid } ?: continue
                    val nx = (event.getX(pi) / width.toFloat()).coerceIn(0.05f, 0.95f)
                    val ny = (event.getY(pi) / height.toFloat()).coerceIn(0.06f, 0.94f)
                    slot.normX = nx
                    slot.normY = ny
                    filterSum += (1f - ny)
                    activeCnt++
                    if (pi == 0) {
                        targetFocusX = nx
                        targetFocusY = ny
                        targetShockAmp = max(targetShockAmp, 0.40f)
                        val cutoff = (EngineEarMidiEngine.MIN_CUTOFF_HZ + (1f - ny) * EngineEarMidiEngine.CUTOFF_SPAN_HZ)
                            .coerceIn(220f, 4200f)
                        EngineEarMidiEngine.liveCutoffHz = EngineEarMidiEngine.liveCutoffHz * 0.45f + cutoff * 0.55f
                        if (!EngineEarMidiEngine.formantBypass) {
                            EngineEarMidiEngine.formantX = nx
                            EngineEarMidiEngine.formantY = 1f - ny
                        }
                    }
                    if (touchTriggersMidi) {
                        when (avEng.playMode) {
                            SenviaAvCymaticInstrumentEngine.AvPlayMode.RIBBON_GLIDE -> {
                                if (pi == 0) {
                                    val contMidi = 36f + ((nx - 0.05f) / 0.90f).coerceIn(0f, 1f) * 36f + (if (ny < 0.30f) 12f else if (ny > 0.72f) -12f else 0f)
                                    val hz = (440.0 * 2.0.pow((contMidi.coerceIn(36f, 90f) - 69.0) / 12.0)).toFloat()
                                    slot.targetHz = hz
                                    avEng.ribbonTargetHz = hz
                                    wakeMidiDspThreadNow()
                                }
                            }
                            SenviaAvCymaticInstrumentEngine.AvPlayMode.NODAL_STRUM -> {
                                val curSign = if (evaluateCymaticFieldAt(nx, ny) >= 0f) 1 else -1
                                if (slot.lastFieldSign != 0 && curSign != slot.lastFieldSign) {
                                    slot.lastFieldSign = curSign
                                    val (note, zIdx) = mapTouchToScaleNote(nx, ny, false, lastZoneIndex)
                                    lastZoneIndex = zIdx
                                    if (slot.midiNote in 12..108) EngineEarMidiEngine.noteOffKeyboardPoly(slot.midiNote)
                                    slot.midiNote = note
                                    lastTriggeredMidiNote = note
                                    targetShockAmp = max(targetShockAmp, 0.72f)
                                    EngineEarMidiEngine.noteOnKeyboardPoly(note)
                                } else {
                                    slot.lastFieldSign = curSign
                                }
                            }
                            else -> {
                                val (note, zIdx) = mapTouchToScaleNote(nx, ny, false, lastZoneIndex)
                                if (pi == 0) lastZoneIndex = zIdx
                                if (note != slot.midiNote) {
                                    if (slot.midiNote in 12..108) EngineEarMidiEngine.noteOffKeyboardPoly(slot.midiNote)
                                    slot.midiNote = note
                                    lastTriggeredMidiNote = note
                                    if (avEng.playMode == SenviaAvCymaticInstrumentEngine.AvPlayMode.CYMATIC_ARP && (EngineEarMidiEngine.avGenerativeArpPlaying || EngineEarMidiEngine.seqPlaying)) {
                                        EngineEarMidiEngine.keyboardGate = false
                                        EngineEarMidiEngine.rootMidiNote = note
                                    } else {
                                        EngineEarMidiEngine.noteOnKeyboardPoly(note)
                                    }
                                }
                            }
                        }
                    }
                }
                if (activeCnt > 0) avEng.avFilterNormY = (filterSum / activeCnt).coerceIn(0f, 1f)
                postInvalidateOnAnimation()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pid = event.getPointerId(actionIdx)
                val slot = avEng.poles.firstOrNull { it.active && it.pointerId == pid }
                if (slot != null) {
                    if (slot.midiNote in 12..108) EngineEarMidiEngine.noteOffKeyboardPoly(slot.midiNote)
                    slot.active = false
                    slot.pointerId = -1
                    slot.midiNote = -1
                    slot.lastFieldSign = 0
                }
                isFingerDown = avEng.anyPoleActive()
                if (!isFingerDown) EngineEarMidiEngine.publishBus()
                postInvalidateOnAnimation()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isFingerDown = false
                lastZoneIndex = -1
                if (avEng.playMode == SenviaAvCymaticInstrumentEngine.AvPlayMode.RIBBON_GLIDE && avEng.droneLatchEnabled) {
                    for (p in avEng.poles) { p.active = false; p.pointerId = -1; p.midiNote = -1 }
                    avEng.droneLatched = true
                } else {
                    releaseTouchMidiNote()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                postInvalidateOnAnimation()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = View.MeasureSpec.getSize(widthMeasureSpec)
        val resp = SenviaResponsiveMetrics.of(context)
        val targetSide = if (availW > 64) kotlin.math.min(availW, resp.squareSynthSidePx) else resp.squareSynthSidePx
        setMeasuredDimension(targetSide, targetSide)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        if (!isShown || !getGlobalVisibleRect(visCheckRect)) {
            if (activeRunLoop && isAttachedToWindow && windowVisibility == View.VISIBLE) {
                postInvalidateDelayed(220L)
            }
            return
        }

        val nowNs = System.nanoTime()
        val rawDt = if (lastFrameNs == 0L) 0.0167f else (((nowNs - lastFrameNs).coerceIn(4_000_000L, 65_000_000L)) / 1_000_000_000f)
        lastFrameNs = nowNs
        smoothDtSec = smoothDtSec * 0.82f + rawDt * 0.18f
        val dt = smoothDtSec

        val snap = EngineEarBridge.latest
        val rawRms = (snap.rmsPermille / 1000f).coerceIn(0f, 1f)
        val rawLf = (snap.lfRatioPermille / 1000f).coerceIn(0f, 1f)
        val rawMf = (snap.mfRatioPermille / 1000f).coerceIn(0f, 1f)
        val rawHf = (snap.hfRatioPermille / 1000f).coerceIn(0f, 1f)
        val bioF0 = snap.bioPitchF0Hz.coerceIn(0, 4200)

        // Asymmetric fast-attack / silky-release spectral envelopes (eliminates all meter & wave lurching!)
        val envAlpha = 1f - exp(-dt * 7.5f)
        smoothRms += (rawRms - smoothRms) * (if (rawRms > smoothRms) (1f - exp(-dt * 15f)) else envAlpha)
        smoothLf += (rawLf - smoothLf) * envAlpha
        smoothMf += (rawMf - smoothMf) * envAlpha
        smoothHf += (rawHf - smoothHf) * envAlpha

        val cutoffHz = EngineEarMidiEngine.liveCutoffHz.coerceIn(200f, 4200f)
        val targetCutoffNorm = ((cutoffHz - 200f) / 4000f).coerceIn(0f, 1f)
        smoothCutoffNorm += (targetCutoffNorm - smoothCutoffNorm) * (1f - exp(-dt * 10.5f))

        val fifthIdx = ((EngineEarMidiEngine.arpFifthsIndex + EngineEarMidiEngine.arpFifthsOffset) % 12 + 12) % 12
        val fifthSemitone = EngineEarMidiEngine.CIRCLE_OF_FIFTHS[fifthIdx]
        val stepIdx = EngineEarMidiEngine.currentStep.get() and 63

        // When XY Hold is off and finger is lifted, gently orbit pole around harmonic golden ellipse
        if (!isFingerDown && !holdXyLatch) {
            targetFocusX = 0.50f + 0.22f * cos(phaseTimeSec * 0.42f)
            targetFocusY = 0.50f + 0.20f * sin(phaseTimeSec * 0.35f)
        }
        val poleGlide = 1f - exp(-dt * 14.5f)
        focusNormX += (targetFocusX - focusNormX) * poleGlide
        focusNormY += (targetFocusY - focusNormY) * poleGlide
        val targetSecX = (1.0f - focusNormX * 0.72f).coerceIn(0.10f, 0.90f)
        val targetSecY = (1.0f - focusNormY * 0.68f).coerceIn(0.10f, 0.90f)
        secondaryNormX += (targetSecX - secondaryNormX) * (1f - exp(-dt * 10.0f))
        secondaryNormY += (targetSecY - secondaryNormY) * (1f - exp(-dt * 10.0f))

        // Record silky ribbon trail behind primary touch pole
        trailHead = (trailHead + 1) % trailX.size
        trailX[trailHead] = focusNormX
        trailY[trailHead] = focusNormY

        // Continuous wavenumber & frequency-tied cymatic-mode integrators (zero spatial ring discontinuities!)
        var peakBandIdx = 3
        var peakBandVal = 0
        for (b in 0 until 16) {
            val bv = snap.bands16.getOrElse(b) { 0 }
            if (bv > peakBandVal) {
                peakBandVal = bv
                peakBandIdx = b
            }
        }
        val spectralPeakHz = if (peakBandVal >= 110) diagBandCenterHz[peakBandIdx] else 0f
        val activeMidi = if (lastTriggeredMidiNote >= 0) {
            lastTriggeredMidiNote
        } else if (EngineEarMidiEngine.liveSequencerMidiNote >= 0 && (EngineEarMidiEngine.avGenerativeArpPlaying || EngineEarMidiEngine.seqPlaying)) {
            EngineEarMidiEngine.liveSequencerMidiNote
        } else {
            EngineEarMidiEngine.rootMidiNote + fifthSemitone
        }
        val activeCymaticHz = resolveCymaticFrequencyHz(activeMidi, bioF0, spectralPeakHz)
        val (tgtM, tgtN) = resolveCymaticModePair(activeMidi, bioF0, activeCymaticHz)
        val desiredKBase = (13f + smoothCutoffNorm * 24f + ((activeCymaticHz / 220f).coerceIn(0.4f, 4.0f) * 3.2f))
        val desiredKBio = if (bioF0 > 80 && snap.bioConfidencePermille >= 320) {
            (bioF0 / 210f).coerceIn(0.8f, 11f)
        } else {
            2.4f + smoothHf * 4.5f
        }
        val waveGlide = 1f - exp(-dt * 5.2f)
        smoothKBase += (desiredKBase - smoothKBase) * waveGlide
        smoothKBio += (desiredKBio - smoothKBio) * waveGlide
        smoothChladniM += (tgtM - smoothChladniM) * waveGlide
        smoothChladniN += (tgtN - smoothChladniN) * waveGlide

        val beatLocked = SenviaMasterBeatClock.avBeatSyncEnabled
        val rateScale = if (beatLocked) {
            (EngineEarMidiEngine.bpm / 120.0f).coerceIn(0.45f, 2.0f)
        } else {
            (EngineEarMidiEngine.generativeRateHz / 4.50f).coerceIn(0.15f, 3.60f)
        }
        val genOrSeqActive = EngineEarMidiEngine.avGenerativeArpPlaying || EngineEarMidiEngine.seqPlaying
        val beatPulse = if (beatLocked && genOrSeqActive) {
            (1.0f - (SenviaMasterBeatClock.latestBeatPhase01 * 2.2f).coerceIn(0f, 1f)) * 0.42f
        } else 0f
        val speedMul = (0.92f + smoothRms * 1.15f + (if (genOrSeqActive) 0.48f else 0f)) * motionPreset.rateScale * rateScale
        if (frameStepperFrozen) {
            // When Freeze is active + Sweep Stutter is engaged, pulse caustic shock rings at the swept grain rate!
            if (EngineEarMidiEngine.stutterSweepEnabled || stutterMode != StutterRepeatMode.OFF) {
                val sliceSec = EngineEarMidiEngine.computeStutterPeriodSec().coerceAtLeast(0.018f)
                stutterAccumSec += dt
                if (stutterAccumSec >= sliceSec) {
                    stutterAccumSec %= sliceSec
                    touchShockAmp = 0.74f
                }
                phaseTimeSec = stutterAnchorPhaseSec + stutterAccumSec * 0.85f
            }
        } else if (EngineEarMidiEngine.stutterSweepEnabled || stutterMode != StutterRepeatMode.OFF) {
            val sliceSec = EngineEarMidiEngine.computeStutterPeriodSec().coerceAtLeast(0.018f)
            stutterAccumSec += dt
            if (stutterAccumSec >= sliceSec) {
                stutterAccumSec %= sliceSec
                touchShockAmp = 0.72f
            }
            phaseTimeSec = stutterAnchorPhaseSec + stutterAccumSec * 1.35f
        } else {
            phaseTimeSec += dt * speedMul
            stutterAnchorPhaseSec = phaseTimeSec
        }
        targetShockAmp = max(beatPulse, (targetShockAmp * exp(-dt * 3.0f)).coerceAtLeast(smoothRms * 0.45f))
        touchShockAmp += (targetShockAmp - touchShockAmp) * (1f - exp(-dt * 12.0f))

        renderInterferenceFramebuffer(
            fifthIdx = fifthIdx,
            fifthSemitone = fifthSemitone,
            cutoffNorm = smoothCutoffNorm,
            rmsNorm = smoothRms,
            lfNorm = smoothLf,
            mfNorm = smoothMf,
            hfNorm = smoothHf,
            bioF0Hz = bioF0,
        )

        fbBitmap.setPixels(fbPixels, 0, FB_W, 0, 0, FB_W, FB_H)
        dstRect.set(0f, 0f, w, h)
        canvas.drawBitmap(fbBitmap, srcRect, dstRect, bmpPaint)

        val d = resources.displayMetrics.density

        // Kinetic Chladni / Faraday Cymatic Nodal Sand Grains converging onto zero-amplitude lines
        if (cymaticSandEnabled && (topology == InterferenceTopology.CHLADNI_CYMATIC_PLATE || topology == InterferenceTopology.BESSEL_WATER_CYMATICS)) {
            stepAndDrawCymaticSand(canvas, w, h, d, dt)
        }

        // Subtle Musical Scale / Pitch Column & Octave Band Guide for intuitive live playing!
        if (showNoteGridGuide) {
            val pitches = scaleQuantizer.pitchClasses
            val nCols = pitches.size
            val usableL = w * 0.05f
            val usableW = w * 0.90f
            ringPaint.strokeWidth = 0.8f * d
            ringPaint.color = 0x2638F8FF
            for (c in 1 until nCols) {
                val gx = usableL + (c.toFloat() / nCols.toFloat()) * usableW
                canvas.drawLine(gx, 22f * d, gx, h - 20f * d, ringPaint)
            }
            // Octave guide lines (+1 Oct above 30%, Root 30..72%, -1 Oct below 72%)
            ringPaint.color = 0x22FACC15
            canvas.drawLine(usableL, h * 0.30f, usableL + usableW, h * 0.30f, ringPaint)
            canvas.drawLine(usableL, h * 0.72f, usableL + usableW, h * 0.72f, ringPaint)

            hudPaint.textSize = 8.0f * d
            for (c in 0 until nCols) {
                val noteClass = ((rootKeySemitone + pitches[c]) % 12 + 12) % 12
                val cxCol = usableL + ((c + 0.5f) / nCols.toFloat()) * usableW
                val isActiveCol = (c == lastZoneIndex && isFingerDown)
                hudPaint.color = if (isActiveCol) SenviaUiChrome.ACCENT_GOLD else 0x8894A3B8.toInt()
                canvas.drawText(NOTE_LABELS[noteClass], cxCol - 4.5f * d, 31f * d, hudPaint)
            }
        }

        // Smoothed 16-Band Polar Spectral Corona (zero raw-bin flicker!)
        val cxMid = w * 0.5f
        val cyMid = h * 0.5f
        val baseCoronaR = min(w, h) * (0.19f + 0.05f * touchShockAmp)
        ringPaint.strokeWidth = 1.8f * d
        for (b in 0 until 16) {
            val rawBand = (snap.bands16.getOrElse(b) { 0 } / 1000f).coerceIn(0.03f, 1f)
            val bAlpha = if (rawBand > smoothBands16[b]) (1f - exp(-dt * 16f)) else (1f - exp(-dt * 6.0f))
            smoothBands16[b] += (rawBand - smoothBands16[b]) * bAlpha
            val bandE = smoothBands16[b]
            val ang = phaseTimeSec * 0.45f + b * (2f * PI.toFloat() / 16f)
            val ca = cos(ang.toDouble()).toFloat()
            val sa = sin(ang.toDouble()).toFloat()
            val rIn = baseCoronaR * 0.88f
            val rOut = baseCoronaR * (0.95f + 0.50f * bandE + 0.18f * touchShockAmp)
            ringPaint.color = if (b % 2 == 0) 0xAA38F8FF.toInt() else 0xAAFACC15.toInt()
            canvas.drawLine(cxMid + ca * rIn, cyMid + sa * rIn, cxMid + ca * rOut, cyMid + sa * rOut, ringPaint)
        }

        // Silky glide trail + focal emitter reticle & counter-orbiting secondary pole
        for (ti in 0 until trailX.size - 1) {
            val iA = (trailHead - ti + trailX.size) % trailX.size
            val iB = (trailHead - ti - 1 + trailX.size) % trailX.size
            val alpha = ((1f - ti.toFloat() / trailX.size) * 120f).toInt().coerceIn(10, 130)
            ringPaint.color = Color.argb(alpha, 56, 248, 255)
            ringPaint.strokeWidth = (2.4f - ti * 0.18f).coerceAtLeast(0.8f) * d
            canvas.drawLine(trailX[iA] * w, trailY[iA] * h, trailX[iB] * w, trailY[iB] * h, ringPaint)
        }

        val fx = focusNormX * w
        val fy = focusNormY * h
        ringPaint.strokeWidth = 1.7f * d
        ringPaint.color = if (isFingerDown) SenviaUiChrome.ACCENT_GOLD else 0xCC38F8FF.toInt()
        canvas.drawCircle(fx, fy, (11f + 16f * touchShockAmp) * d, ringPaint)
        canvas.drawLine(fx - 7f * d, fy, fx + 7f * d, fy, ringPaint)
        canvas.drawLine(fx, fy - 7f * d, fx, fy + 7f * d, ringPaint)
        ringPaint.color = 0xAAF4C95D.toInt()
        canvas.drawCircle(secondaryNormX * w, secondaryNormY * h, (8.5f + 11f * smoothMf) * d, ringPaint)

        // Multi-touch chord connector lines & transducer rings for all active finger poles
        val activePoles = SenviaAvCymaticInstrumentEngine.poles.filter { it.active }
        if (activePoles.size >= 2) {
            ringPaint.strokeWidth = 1.3f * d
            ringPaint.color = 0x8834D399.toInt()
            for (i in 0 until activePoles.size - 1) {
                canvas.drawLine(
                    activePoles[i].normX * w, activePoles[i].normY * h,
                    activePoles[i + 1].normX * w, activePoles[i + 1].normY * h,
                    ringPaint,
                )
            }
        }
        hudPaint.textSize = 8.4f * d
        for (p in activePoles) {
            val px = p.normX * w
            val py = p.normY * h
            ringPaint.strokeWidth = 1.9f * d
            ringPaint.color = 0xEE34D399.toInt()
            canvas.drawCircle(px, py, (13f + 8f * touchShockAmp) * d, ringPaint)
            val tag = if (SenviaAvCymaticInstrumentEngine.playMode == SenviaAvCymaticInstrumentEngine.AvPlayMode.RIBBON_GLIDE) {
                "${p.targetHz.roundToInt()}Hz"
            } else if (p.midiNote in 12..108) {
                NOTE_LABELS[p.midiNote % 12] + ((p.midiNote / 12) - 1)
            } else ""
            if (tag.isNotEmpty()) {
                hudPaint.color = 0xFFECFDF5.toInt()
                canvas.drawText(tag, px + 14f * d, py - 8f * d, hudPaint)
            }
        }

        // Subtle telemetry overlay strip at top & bottom of AV synth canvas
        hudPaint.color = 0xC2041014.toInt()
        canvas.drawRect(0f, 0f, w, 20f * d, hudPaint)
        canvas.drawRect(0f, h - 19f * d, w, h, hudPaint)

        hudPaint.textSize = 9.0f * d
        hudPaint.color = SenviaUiChrome.PRIMARY_CYAN
        val noteName = NOTE_LABELS[((activeMidi % 12) + 12) % 12] + ((activeMidi / 12) - 1)
        val avVoiceShort = SenviaAvCymaticInstrumentEngine.voicePreset.shortTitle
        val freezeOrStutterTag = when {
            frameStepperFrozen -> "⏸ #${steppedFrameNumber}"
            stutterMode != StutterRepeatMode.OFF -> stutterMode.label
            SenviaAvCymaticInstrumentEngine.droneLatched -> "📌 ${SenviaAvCymaticInstrumentEngine.ribbonSmoothHz.roundToInt()}Hz"
            else -> "${activeCymaticHz.roundToInt()}Hz m${smoothChladniM.roundToInt()}:n${smoothChladniN.roundToInt()}"
        }
        val topHud = "$avVoiceShort • $noteName • $freezeOrStutterTag"
        canvas.drawText(topHud, 8f * d, 13.5f * d, hudPaint)

        hudPaint.color = SenviaUiChrome.ACCENT_GOLD
        val latchTag = if (SenviaAvCymaticInstrumentEngine.droneLatched) "Drone" else if (holdXyLatch) "XY Held" else "Orbit"
        val botHud = "${SenviaAvCymaticInstrumentEngine.playMode.shortLabel} • ${topology.label} • ${rootKeyLabel()} ${scaleQuantizer.label} • $latchTag"
        canvas.drawText(botHud, 8f * d, h - 5.5f * d, hudPaint)

        if (activeRunLoop && isAttachedToWindow && this.windowVisibility == View.VISIBLE) {
            val isActiveAudio = EngineEarMidiEngine.avGenerativeArpPlaying || EngineEarMidiEngine.seqPlaying || EngineEarBridge.isCapturing || SenviaAudioPlayer.state.playing || isFingerDown
            if (isActiveAudio || motionPreset != PhaseMotionPreset.FROZEN_STANDING || touchShockAmp > 0.03f) {
                this.postInvalidateOnAnimation()
            } else {
                this.postInvalidateDelayed(48L)
            }
        }
    }

    private fun resolveCymaticFrequencyHz(midiNote: Int, bioF0Hz: Int, spectralPeakHz: Float = 0f): Float {
        val activeMidiHz = (440.0 * 2.0.pow((midiNote.coerceIn(24, 96) - 69) / 12.0)).toFloat()
        return when {
            isFingerDown || EngineEarMidiEngine.avGenerativeArpPlaying || EngineEarMidiEngine.seqPlaying || EngineEarMidiEngine.keyboardGate -> activeMidiHz
            bioF0Hz > 70 -> bioF0Hz.toFloat().coerceIn(70f, 3600f)
            spectralPeakHz > 55f -> spectralPeakHz.coerceIn(60f, 3600f)
            else -> activeMidiHz
        }
    }

    private fun resolveCymaticModePair(midiNote: Int, bioF0Hz: Int, activeHz: Float = 0f): Pair<Float, Float> {
        val effHz = if (activeHz > 40f) activeHz else resolveCymaticFrequencyHz(midiNote, bioF0Hz)
        // Continuous Chladni frequency -> eigenmode (m, n) mapping with m != n so nodal lines never vanish
        val octAboveA1 = (kotlin.math.ln((effHz / 55.0).coerceIn(0.5, 64.0)) / kotlin.math.ln(2.0)).toFloat()
        val modeIdx = (octAboveA1 * 3.0f).roundToInt().coerceIn(0, 17)
        val modePairs = arrayOf(
            2 to 3, 2 to 4, 2 to 5, 3 to 4, 3 to 5, 3 to 6,
            3 to 7, 4 to 5, 4 to 6, 4 to 7, 5 to 6, 5 to 7,
            4 to 8, 5 to 8, 6 to 7, 5 to 9, 6 to 8, 6 to 9,
        )
        val (mInt, nInt) = modePairs[modeIdx]
        return mInt.toFloat() to nInt.toFloat()
    }

    private fun evaluateCymaticFieldAt(nx: Float, ny: Float): Float {
        val m = smoothChladniM
        val n = smoothChladniN
        val t = phaseTimeSec
        val dx = nx - focusNormX
        val dy = ny - focusNormY
        val rTouch = sqrt(dx * dx + dy * dy + 0.0009f)
        val touchRipple = fastSin(rTouch * smoothKBase * 0.55f - t * 2.4f) * (touchShockAmp * 0.24f)
        return if (topology == InterferenceTopology.BESSEL_WATER_CYMATICS) {
            val u = nx - 0.5f
            val v = ny - 0.5f
            val r = sqrt(u * u + v * v + 0.0004f)
            val ang = atan2(v, u)
            val radial = fastCos(r * (m * 7.6f + n * 4.4f))
            val azimuthal = fastCos(m.roundToInt().coerceAtLeast(2) * ang)
            radial * azimuthal * 0.90f + touchRipple * 0.45f
        } else {
            // Spatially anchored physical Chladni plate standing-wave eigenmode (zero horizontal drift!)
            val cxN = fastCos(n * PI.toFloat() * nx)
            val cyM = fastCos(m * PI.toFloat() * ny)
            val cxM = fastCos(m * PI.toFloat() * nx)
            val cyN = fastCos(n * PI.toFloat() * ny)
            (cxN * cyM + cymaticCouplingSign * cxM * cyN) * 0.88f + touchRipple * 0.25f
        }
    }

    private fun stepAndDrawCymaticSand(canvas: Canvas, w: Float, h: Float, d: Float, dt: Float) {
        val activeSound = EngineEarMidiEngine.avGenerativeArpPlaying || EngineEarMidiEngine.seqPlaying || EngineEarMidiEngine.hasActiveSoundOrHold() || isFingerDown || SenviaAudioPlayer.state.playing || EngineEarBridge.isCapturing
        val vibEnergy = if (frameStepperFrozen) {
            0f
        } else if (activeSound) {
            (0.65f + smoothRms * 1.45f + touchShockAmp * 0.95f).coerceIn(0.45f, 2.40f)
        } else {
            (0.28f + touchShockAmp * 0.55f).coerceIn(0.20f, 1.10f)
        }
        val eps = 0.011f
        val gradAccel = dt * 0.52f * vibEnergy
        val jitterBase = dt * 0.065f * vibEnergy
        val damp = exp(-dt * 8.5f)
        val grainR = 1.60f * d

        for (i in 0 until sandX.size) {
            var gx = sandX[i]
            var gy = sandY[i]
            val u0 = evaluateCymaticFieldAt(gx, gy)
            if (vibEnergy > 0.02f) {
                val ux = evaluateCymaticFieldAt((gx + eps).coerceAtMost(0.97f), gy)
                val uy = evaluateCymaticFieldAt(gx, (gy + eps).coerceAtMost(0.97f))
                val e0 = u0 * u0
                val dEx = ((ux * ux - e0) / eps).coerceIn(-16f, 16f)
                val dEy = ((uy * uy - e0) / eps).coerceIn(-16f, 16f)

                val jHash = (((i * 2654435761L + (phaseTimeSec * 240f).toLong()) and 0xFFFFL).toFloat() / 32768f) - 1f
                val jHashY = (((i * 1597334677L - (phaseTimeSec * 190f).toLong()) and 0xFFFFL).toFloat() / 32768f) - 1f
                val antinodeBounce = if (abs(u0) < 0.045f) 0f else (e0.coerceIn(0f, 1f) * jitterBase)

                val vx = (sandVx[i] * damp - dEx * gradAccel * 0.055f + jHash * antinodeBounce).coerceIn(-0.045f, 0.045f)
                val vy = (sandVy[i] * damp - dEy * gradAccel * 0.055f + jHashY * antinodeBounce).coerceIn(-0.045f, 0.045f)
                sandVx[i] = vx
                sandVy[i] = vy
                gx = (gx + vx).coerceIn(0.03f, 0.97f)
                gy = (gy + vy).coerceIn(0.03f, 0.97f)
                sandX[i] = gx
                sandY[i] = gy
            }
            val settled = (1.0f - (abs(u0) * 2.2f).coerceIn(0f, 1f))
            sandPaint.color = Color.argb((175 + (settled * 75f).toInt()).coerceIn(160, 250), 255, (236 + settled * 18f).toInt(), (182 + settled * 46f).toInt())
            canvas.drawCircle(gx * w, gy * h, grainR * (0.90f + settled * 0.25f), sandPaint)
        }
    }

    private fun renderInterferenceFramebuffer(
        fifthIdx: Int,
        fifthSemitone: Int,
        cutoffNorm: Float,
        rmsNorm: Float,
        lfNorm: Float,
        mfNorm: Float,
        hfNorm: Float,
        bioF0Hz: Int,
    ) {
        var baseColA = 0xFF284888.toInt()
        var baseColB = 0xFF167864.toInt()
        var accentCol = 0xFF38F8FF.toInt()
        when (paletteMode) {
            ColorPaletteMode.FIFTHS_HARMONIC -> {
                val pIdx = fifthIdx % EngineEarMidiEngine.FIFTHS_PALETTE_COLORS.size
                val nIdx = (pIdx + 1) % EngineEarMidiEngine.FIFTHS_PALETTE_COLORS.size
                baseColA = EngineEarMidiEngine.FIFTHS_PALETTE_COLORS[pIdx]
                baseColB = EngineEarMidiEngine.FIFTHS_PALETTE_COLORS[nIdx]
                accentCol = 0xFF38F8FF.toInt()
            }
            ColorPaletteMode.BIOLUMINESCENT -> {
                baseColA = 0xFF063B4C.toInt()
                baseColB = 0xFF0F8B74.toInt()
                accentCol = 0xFF6FFFE9.toInt()
            }
            ColorPaletteMode.SOLAR_PLASMA -> {
                baseColA = 0xFF3D1238.toInt()
                baseColB = 0xFFB84A27.toInt()
                accentCol = 0xFFFFD166.toInt()
            }
            ColorPaletteMode.TWILIGHT_AURORA -> {
                baseColA = 0xFF141B2D.toInt()
                baseColB = 0xFF2E6F5E.toInt()
                accentCol = 0xFFA7F3D0.toInt()
            }
        }

        val ar = Color.red(baseColA)
        val ag = Color.green(baseColA)
        val ab = Color.blue(baseColA)
        val br = Color.red(baseColB)
        val bg = Color.green(baseColB)
        val bb = Color.blue(baseColB)
        val cr = Color.red(accentCol)
        val cg = Color.green(accentCol)
        val cb = Color.blue(accentCol)

        @Suppress("UNUSED_PARAMETER")
        val unusedBio = bioF0Hz + fifthSemitone + hfNorm.toInt()
        val kBase = smoothKBase
        val kBio = smoothKBio
        val t = phaseTimeSec
        val p1x = focusNormX
        val p1y = focusNormY
        val p2x = secondaryNormX
        val p2y = secondaryNormY
        val p3x = 0.5f + 0.26f * fastCos(t * 0.52f)
        val p3y = 0.5f + 0.24f * fastSin(t * 0.67f)

        val chladniM = smoothChladniM
        val chladniN = smoothChladniN
        val invW = 1f / FB_W.toFloat()
        val invH = 1f / FB_H.toFloat()
        val aspect = FB_W.toFloat() / FB_H.toFloat()

        var outIdx = 0
        for (py in 0 until FB_H) {
            val ny = py * invH
            val dy1 = ny - p1y
            val dy2 = ny - p2y
            val dy3 = ny - p3y
            val cyM = fastCos(chladniM * PI.toFloat() * ny + t * 0.45f)
            val cyN = fastCos(chladniN * PI.toFloat() * ny - t * 0.35f)

            for (px in 0 until FB_W) {
                val nx = px * invW
                val dx1 = (nx - p1x) * aspect
                val dx2 = (nx - p2x) * aspect
                val dx3 = (nx - p3x) * aspect

                val field: Float = when (topology) {
                    InterferenceTopology.RADIAL_TRIPLE_FRINGE -> {
                        val r1 = sqrt(dx1 * dx1 + dy1 * dy1 + 0.0004f)
                        val r2 = sqrt(dx2 * dx2 + dy2 * dy2 + 0.0004f)
                        val r3 = sqrt(dx3 * dx3 + dy3 * dy3 + 0.0004f)
                        val w1 = fastSin(r1 * kBase - t * 3.4f)
                        val w2 = fastSin(r2 * (kBase * 0.86f + kBio) - t * 2.7f)
                        val w3 = fastCos(r3 * (kBase * 0.64f) + t * 1.9f) * (0.45f + lfNorm * 0.55f)
                        (w1 + w2 + w3) * 0.42f
                    }
                    InterferenceTopology.CHLADNI_CYMATIC_PLATE -> {
                        val cxN = fastCos(chladniN * PI.toFloat() * nx + t * 0.35f)
                        val cxM = fastCos(chladniM * PI.toFloat() * nx - t * 0.45f)
                        val plate = cxN * cyM + cymaticCouplingSign * cxM * cyN
                        val r1 = sqrt(dx1 * dx1 + dy1 * dy1 + 0.0009f)
                        val ripple = fastSin(r1 * kBase * 0.75f - t * 2.9f) * (0.28f + touchShockAmp * 0.42f)
                        (plate * 0.76f + ripple)
                    }
                    InterferenceTopology.BESSEL_WATER_CYMATICS -> {
                        val u = (nx - 0.5f) * aspect
                        val v = ny - 0.5f
                        val rCenter = sqrt(u * u + v * v + 0.0004f)
                        val theta = atan2(v, u)
                        val mOrder = chladniM.roundToInt().coerceIn(2, 10)
                        val standing = fastCos(rCenter * (chladniM * 8.0f + chladniN * 4.2f) - t * 3.4f) *
                            fastCos(mOrder * theta + t * 0.35f)
                        val dishWall = fastCos((0.48f - rCenter) * (kBase * 0.65f) + t * 2.4f) * (0.30f + lfNorm * 0.35f)
                        val r1 = sqrt(dx1 * dx1 + dy1 * dy1 + 0.0006f)
                        val ripple = fastSin(r1 * kBase * 0.85f - t * 3.6f) * (0.26f + touchShockAmp * 0.45f)
                        (standing * 0.64f + dishWall * 0.28f + ripple)
                    }
                    InterferenceTopology.HARMONIC_ORBITAL_CAUSTIC -> {
                        val r1 = sqrt(dx1 * dx1 + dy1 * dy1 + 0.0006f)
                        val r2 = sqrt(dx2 * dx2 + dy2 * dy2 + 0.0006f)
                        val sumR = r1 + r2
                        val diffR = abs(r1 - r2)
                        val ellip = fastSin(sumR * kBase * 0.78f - t * 3.1f)
                        val hyper = fastCos(diffR * (kBase * 1.15f + kBio) + t * 2.2f)
                        (ellip * 0.58f + hyper * 0.56f)
                    }
                    InterferenceTopology.MOIRE_LISSAJOUS_VORTEX -> {
                        val cx0 = nx - 0.5f
                        val cy0 = ny - 0.5f
                        val r0 = sqrt(cx0 * cx0 + cy0 * cy0 + 0.0005f)
                        val swirl = fastSin(r0 * kBase * 1.25f - t * 4.2f + (cx0 * dy1 - cy0 * dx1) * 26f)
                        val liss = fastCos((nx * chladniN + fastSin(t * 0.9f) * 0.25f) * PI.toFloat() * 3.2f) *
                            fastSin((ny * chladniM + fastCos(t * 1.1f) * 0.25f) * PI.toFloat() * 3.2f)
                        val shock = fastCos(sqrt(dx1 * dx1 + dy1 * dy1 + 0.0004f) * (kBase + kBio * 2.2f) - t * 5.0f)
                        (swirl * 0.46f + liss * 0.44f + shock * (0.28f + 0.35f * touchShockAmp))
                    }
                }

                val multiExtra = run {
                    var mSum = 0f
                    val polesArr = SenviaAvCymaticInstrumentEngine.poles
                    for (pi in 1 until polesArr.size) {
                        val mp = polesArr[pi]
                        if (mp.active) {
                            val mdx = (nx - mp.normX) * aspect
                            val mdy = ny - mp.normY
                            val mr = sqrt(mdx * mdx + mdy * mdy + 0.0007f)
                            mSum += fastSin(mr * (kBase * 0.92f) - t * 3.1f) * 0.24f
                        }
                    }
                    mSum
                }
                val combinedField = field + multiExtra
                val norm = (combinedField * 0.5f + 0.5f).coerceIn(0f, 1f)
                val nodal = (1f - abs(combinedField).coerceIn(0f, 1f))
                val caustic = nodal * nodal * nodal * (0.38f + 0.62f * cutoffNorm + 0.45f * touchShockAmp)
                val glow = (0.16f + 0.84f * norm)

                val r = ((ar * (1f - norm) + br * norm) * glow + cr * caustic).toInt().coerceIn(6, 255)
                val g = ((ag * (1f - norm) + bg * norm) * glow + cg * caustic).toInt().coerceIn(10, 255)
                val b = ((ab * (1f - norm) + bb * norm) * glow + cb * caustic).toInt().coerceIn(14, 255)
                fbPixels[outIdx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
}

class GenerativeAvInterferenceSynthPanel(context: Context) : LinearLayout(context) {

    val canvasView = GenerativeAvInterferenceCanvasView(context)

    init {
        orientation = VERTICAL
        val tf = SenviaPreferences.activeTypeface(context)
        val d = context.resources.displayMetrics.density

        val statusTv = TextView(context).apply {
            typeface = tf
            textSize = 10.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, 0, 0, (4 * d).toInt())
            text = "Touch XY plate to sculpt cymatic nodal waves (X = pitch, Y = filter)."
        }
        addView(statusTv)

        lateinit var modeBtn: Button
        lateinit var patchBtn: Button
        lateinit var voicingBtn: Button
        lateinit var latchBtn: Button
        lateinit var arpPlayBtn: Button
        lateinit var stopSoundBtn: Button
        lateinit var instrumentMenuBtn: Button
        lateinit var sweepToggleBtn: Button
        lateinit var sweepRateReadoutTv: TextView
        lateinit var sweepSeekBar: SeekBar
        lateinit var cymaticsMenuBtn: Button
        lateinit var harmonyMenuBtn: Button
        lateinit var fxFreezeMenuBtn: Button

        fun formatSweepReadout(): String {
            val ms = (EngineEarMidiEngine.computeStutterPeriodSec() * 1000f)
            val hz = (1000f / ms.coerceAtLeast(1f))
            val onOff = if (EngineEarMidiEngine.isStutterOrFreezeActive()) "ACTIVE" else "READY"
            return java.lang.String.format(java.util.Locale.US, "%s • %.0fms (%.1fHz)", onOff, ms, hz)
        }

        fun syncPanelControls() {
            val av = SenviaAvCymaticInstrumentEngine
            val genOn = EngineEarMidiEngine.avGenerativeArpPlaying
            modeBtn.text = "${av.playMode.shortLabel} ▾"
            val pName = av.AV_PATCHES.getOrElse(av.activePatchIndex) { av.AV_PATCHES.first() }.name.substringBefore(" ")
            patchBtn.text = "✨ $pName ▾"
            voicingBtn.text = "${av.chordVoicing.shortLabel} ▾"
            latchBtn.text = if (av.droneLatched) "📌 ON" else if (av.droneLatchEnabled) "📌 Arm" else "📌 Latch"
            latchBtn.background = SenviaUiChrome.roundedPanel(
                if (av.droneLatchEnabled || av.droneLatched) 0xFF18463F.toInt() else 0xFF08171B.toInt(),
                if (av.droneLatched) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
                10f * d,
                if (av.droneLatchEnabled) 2 else 1,
            )
            arpPlayBtn.text = if (genOn) "■ Stop Arp" else "▶ Play Arp"
            arpPlayBtn.background = SenviaUiChrome.roundedPanel(
                if (genOn) 0xFF17444C.toInt() else 0xFF0A2026.toInt(),
                SenviaUiChrome.PRIMARY_CYAN,
                11f * d,
                if (genOn) 2 else 1,
            )
            instrumentMenuBtn.text = "🎹 ${av.voicePreset.shortTitle} ▾"
            sweepToggleBtn.text = if (EngineEarMidiEngine.stutterSweepEnabled) "🌊 Sweep: ON" else "🌊 Sweep: OFF"
            sweepSeekBar.progress = (EngineEarMidiEngine.stutterRateNorm * 1000f).toInt().coerceIn(0, 1000)
            sweepRateReadoutTv.text = formatSweepReadout()
            cymaticsMenuBtn.text = "🌀 ${canvasView.topology.label.take(10)} ▾"
            harmonyMenuBtn.text = "🎼 ${canvasView.rootKeyLabel()} ${canvasView.scaleQuantizer.label.take(7)} ▾"
            fxFreezeMenuBtn.text = if (canvasView.frameStepperFrozen) "⚡ Frozen ▾" else "⚡ FX ▾"
        }

        // Independent AV Instrument Mode / Patch / Voicing / Drone Latch Row
        val modePatchRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (4 * d).toInt())
        }
        modeBtn = makePill(context, tf, "${SenviaAvCymaticInstrumentEngine.playMode.shortLabel} ▾", 0xFF34D399.toInt(), true) {
            val modes = SenviaAvCymaticInstrumentEngine.AvPlayMode.values()
            android.app.AlertDialog.Builder(context)
                .setTitle("AV Cymatic Play Mode")
                .setItems(modes.map { "${it.shortLabel} — ${it.description}" }.toTypedArray()) { _, which ->
                    SenviaAvCymaticInstrumentEngine.playMode = modes[which]
                    if (modes[which] == SenviaAvCymaticInstrumentEngine.AvPlayMode.CYMATIC_ARP) {
                        EngineEarMidiEngine.startFifthsArpFromAvSynth(context)
                    }
                    syncPanelControls()
                    canvasView.triggerPulseBurst()
                }.show()
        }.apply { layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = (4 * d).toInt() } }

        patchBtn = makePill(context, tf, "✨ Patch ▾", SenviaUiChrome.ACCENT_GOLD, true) {
            val patches = SenviaAvCymaticInstrumentEngine.AV_PATCHES
            android.app.AlertDialog.Builder(context)
                .setTitle("6 Curated AV Cymatic Patches")
                .setItems(patches.map { "${it.name} (${it.voice.shortTitle} • ${it.mode.shortLabel})" }.toTypedArray()) { _, which ->
                    val p = SenviaAvCymaticInstrumentEngine.applyPatch(which)
                    runCatching { canvasView.topology = GenerativeAvInterferenceCanvasView.InterferenceTopology.valueOf(p.topologyName) }
                    runCatching { canvasView.paletteMode = GenerativeAvInterferenceCanvasView.ColorPaletteMode.valueOf(p.paletteName) }
                    runCatching { canvasView.scaleQuantizer = GenerativeAvInterferenceCanvasView.TouchScaleQuantizer.valueOf(p.scaleName) }
                    if (p.mode == SenviaAvCymaticInstrumentEngine.AvPlayMode.CYMATIC_ARP) {
                        EngineEarMidiEngine.startFifthsArpFromAvSynth(context)
                    }
                    syncPanelControls()
                    canvasView.triggerPulseBurst()
                }.show()
        }.apply { layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.05f).apply { rightMargin = (4 * d).toInt() } }

        voicingBtn = makePill(context, tf, "${SenviaAvCymaticInstrumentEngine.chordVoicing.shortLabel} ▾", SenviaUiChrome.PRIMARY_CYAN, false) {
            val vs = EngineEarMidiEngine.SynthChordVoicing.values()
            android.app.AlertDialog.Builder(context)
                .setTitle("AV Synth Chord Voicing")
                .setItems(vs.map { it.shortLabel }.toTypedArray()) { _, which ->
                    SenviaAvCymaticInstrumentEngine.chordVoicing = vs[which]
                    syncPanelControls()
                }.show()
        }.apply { layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f).apply { rightMargin = (4 * d).toInt() } }

        latchBtn = makePill(context, tf, "📌 Latch", SenviaUiChrome.PRIMARY_CYAN, false) {
            val av = SenviaAvCymaticInstrumentEngine
            av.droneLatchEnabled = !av.droneLatchEnabled
            if (!av.droneLatchEnabled) {
                av.droneLatched = false
            } else if (av.playMode == SenviaAvCymaticInstrumentEngine.AvPlayMode.RIBBON_GLIDE) {
                av.droneLatched = true
                EngineEarMidiEngine.ensureStarted(context)
                wakeMidiDspThreadNow()
            }
            EngineEarMidiEngine.publishBus()
            syncPanelControls()
        }.apply { layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.72f) }

        modePatchRow.addView(modeBtn)
        modePatchRow.addView(patchBtn)
        modePatchRow.addView(voicingBtn)
        modePatchRow.addView(latchBtn)
        addView(modePatchRow)

        // Top Always-Visible Control Row: [▶ Play Arp] [■ Stop] [🎹 Independent AV Voice ▾]
        val topControlRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).toInt())
        }
        arpPlayBtn = makePill(context, tf, if (EngineEarMidiEngine.avGenerativeArpPlaying) "■ Stop Arp" else "▶ Play Arp", SenviaUiChrome.PRIMARY_CYAN, EngineEarMidiEngine.avGenerativeArpPlaying) {
            if (!EngineEarMidiEngine.avGenerativeArpPlaying) {
                EngineEarMidiEngine.startFifthsArpFromAvSynth(context)
                canvasView.triggerPulseBurst()
            } else {
                EngineEarMidiEngine.stopGenerativeAvArp()
                canvasView.resetFreezeAndStutterUiState()
            }
            syncPanelControls()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.0f).apply { rightMargin = (5 * d).toInt() }
        }
        stopSoundBtn = makePill(context, tf, "■ Stop", Color.parseColor("#EF4444"), false) {
            EngineEarMidiEngine.stopGenerativeAvArp()
            SenviaAvCymaticInstrumentEngine.releaseAllPolesAndDrone(clearLatch = true)
            canvasView.resetFreezeAndStutterUiState()
            syncPanelControls()
        }.apply {
            background = SenviaUiChrome.roundedPanel(0xFF3A1216.toInt(), Color.parseColor("#EF4444"), 11f * d, 2)
            setTextColor(Color.parseColor("#FCA5A5"))
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.74f).apply { rightMargin = (5 * d).toInt() }
        }
        instrumentMenuBtn = makePill(context, tf, "🎹 ${SenviaAvCymaticInstrumentEngine.voicePreset.shortTitle} ▾", SenviaUiChrome.ACCENT_GOLD, true) {
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = instrumentMenuBtn,
                title = "AV SYNTH // INDEPENDENT VOICE",
                initialCategoryIdx = SenviaAvCymaticInstrumentEngine.voicePreset.categoryIndex.coerceIn(0, 2),
                categories = listOf(0 to "Bass (6)", 1 to "Keys (5)", 2 to "Lead (7)").map { (catId, catTitle) ->
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = catTitle,
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = EngineEarMidiEngine.InstrumentPreset.values().filter { it.categoryIndex == catId }.map { preset ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "${preset.shortTitle} — ${preset.xyHint.take(28)}" },
                                activeProvider = { SenviaAvCymaticInstrumentEngine.voicePreset == preset },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                closeOnSelect = true,
                            ) {
                                EngineEarMidiEngine.ensureStarted(context)
                                SenviaAvCymaticInstrumentEngine.voicePreset = preset
                                EngineEarMidiEngine.publishBus()
                                syncPanelControls()
                                canvasView.triggerPulseBurst()
                            }
                        },
                    )
                },
            )
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.35f)
        }
        topControlRow.addView(arpPlayBtn)
        topControlRow.addView(stopSoundBtn)
        topControlRow.addView(instrumentMenuBtn)
        addView(topControlRow)

        val resp = SenviaResponsiveMetrics.of(context)
        val frame = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            background = SenviaUiChrome.roundedPanel(0xFF041014.toInt(), SenviaUiChrome.PRIMARY_CYAN, 16f, 2)
            setPadding((4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt(), (4 * d).toInt())
            layoutParams = LayoutParams(resp.squareSynthSidePx, resp.squareSynthSidePx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        canvasView.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        frame.addView(canvasView)
        addView(frame)

        // Smooth Stutter / Freeze Rate Sweep Bar
        val sweepCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF071B21.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
            setPadding((10 * d).toInt(), (7 * d).toInt(), (10 * d).toInt(), (7 * d).toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (8 * d).toInt()
            }
        }
        val sweepHdrRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sweepToggleBtn = makePill(
            context,
            tf,
            if (EngineEarMidiEngine.stutterSweepEnabled) "🌊 Sweep Stutter: ON" else "🌊 Sweep Stutter: OFF",
            SenviaUiChrome.PRIMARY_CYAN,
            EngineEarMidiEngine.stutterSweepEnabled,
        ) {
            EngineEarMidiEngine.ensureStarted(context)
            val nextSweep = !EngineEarMidiEngine.stutterSweepEnabled
            EngineEarMidiEngine.stutterSweepEnabled = nextSweep
            if (!nextSweep) {
                EngineEarMidiEngine.stutterDivision = 0
            }
            sweepToggleBtn.text = if (nextSweep) "🌊 Sweep Stutter: ON" else "🌊 Sweep Stutter: OFF"
            sweepRateReadoutTv.text = formatSweepReadout()
            canvasView.invalidate()
        }
        sweepHdrRow.addView(sweepToggleBtn)

        sweepRateReadoutTv = TextView(context).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            text = formatSweepReadout()
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        sweepHdrRow.addView(sweepRateReadoutTv)
        sweepCard.addView(sweepHdrRow)

        sweepSeekBar = SeekBar(context).apply {
            max = 1000
            progress = (EngineEarMidiEngine.stutterRateNorm * 1000f).toInt().coerceIn(0, 1000)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (4 * d).toInt()
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    if (fromUser) {
                        EngineEarMidiEngine.ensureStarted(context)
                        EngineEarMidiEngine.stutterRateNorm = (prog / 1000f).coerceIn(0f, 1f)
                        if (!EngineEarMidiEngine.stutterSweepEnabled && !EngineEarMidiEngine.stutterFreezeLocked) {
                            EngineEarMidiEngine.stutterSweepEnabled = true
                            sweepToggleBtn.text = "🌊 Sweep Stutter: ON"
                        }
                        sweepRateReadoutTv.text = formatSweepReadout()
                        canvasView.invalidate()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        sweepCard.addView(sweepSeekBar)
        addView(sweepCard)

        // Stereo Pan Knob, Playback Rate, Arp Direction & Loop-to-Song Extender Card
        val mixRateCard = LinearLayout(context).apply {
            orientation = VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF071B21.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
            setPadding((10 * d).toInt(), (7 * d).toInt(), (10 * d).toInt(), (7 * d).toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).toInt()
            }
        }
        fun formatPanLabel(): String {
            val pct = (EngineEarMidiEngine.stereoPan * 100f).roundToInt()
            return when {
                abs(pct) <= 3 -> "PAN: C"
                pct < 0 -> "PAN: L${-pct}"
                else -> "PAN: R$pct"
            }
        }
        fun formatRateLabel(): String = SenviaMasterBeatClock.formatAvRateHud(EngineEarMidiEngine.bpm)
        val beatSyncHdr = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (4 * d).toInt())
        }
        lateinit var beatSyncToggleBtn: Button
        lateinit var rateSeekBarRef: SeekBar
        lateinit var rateReadoutTv: TextView
        beatSyncToggleBtn = makePill(
            context,
            tf,
            if (SenviaMasterBeatClock.avBeatSyncEnabled) "🔗 Beat Sync: ON" else "⏱ Free Hz Mode",
            SenviaUiChrome.ACCENT_GOLD,
            SenviaMasterBeatClock.avBeatSyncEnabled,
        ) {
            SenviaMasterBeatClock.avBeatSyncEnabled = !SenviaMasterBeatClock.avBeatSyncEnabled
            if (SenviaMasterBeatClock.avBeatSyncEnabled) {
                SenviaMasterBeatClock.setBeatDivision(SenviaMasterBeatClock.avBeatDivision)
                rateSeekBarRef.max = AvBeatDivision.values().lastIndex
                rateSeekBarRef.progress = SenviaMasterBeatClock.avBeatDivision.ordinal
            } else {
                rateSeekBarRef.max = 310
                rateSeekBarRef.progress = ((EngineEarMidiEngine.generativeRateHz - 0.50f) * 20f).roundToInt().coerceIn(0, 310)
            }
            beatSyncToggleBtn.text = if (SenviaMasterBeatClock.avBeatSyncEnabled) "🔗 Beat Sync: ON" else "⏱ Free Hz Mode"
            rateReadoutTv.text = formatRateLabel()
            canvasView.invalidate()
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = (5 * d).toInt() }
        }
        val playWithMidiBtn = makePill(context, tf, "▶ +MIDI Beat", SenviaUiChrome.PRIMARY_CYAN, true) {
            SenviaMasterBeatClock.avBeatSyncEnabled = true
            SenviaMasterBeatClock.setBeatDivision(SenviaMasterBeatClock.avBeatDivision)
            EngineEarMidiEngine.ensureStarted(context)
            if (!EngineEarMidiEngine.seqPlaying) EngineEarMidiEngine.startPlayback()
            EngineEarMidiEngine.startFifthsArpFromAvSynth(context)
            beatSyncToggleBtn.text = "🔗 Beat Sync: ON"
            rateSeekBarRef.max = AvBeatDivision.values().lastIndex
            rateSeekBarRef.progress = SenviaMasterBeatClock.avBeatDivision.ordinal
            rateReadoutTv.text = formatRateLabel()
            syncPanelControls()
            canvasView.triggerPulseBurst()
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.0f)
        }
        beatSyncHdr.addView(beatSyncToggleBtn)
        beatSyncHdr.addView(playWithMidiBtn)
        mixRateCard.addView(beatSyncHdr)

        val panRateHdr = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val panReadoutTv = TextView(context).apply {
            typeface = tf; textSize = 9.6f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = formatPanLabel()
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.72f)
        }
        rateReadoutTv = TextView(context).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            gravity = Gravity.END
            text = formatRateLabel()
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.48f)
        }
        panRateHdr.addView(panReadoutTv)
        panRateHdr.addView(rateReadoutTv)
        mixRateCard.addView(panRateHdr)

        val panRateSliders = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (2 * d).toInt(), 0, (4 * d).toInt())
        }
        val panSeekBar = SeekBar(context).apply {
            max = 200
            progress = ((EngineEarMidiEngine.stereoPan + 1.0f) * 100f).roundToInt().coerceIn(0, 200)
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.85f).apply { rightMargin = (6 * d).toInt() }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    if (fromUser) {
                        EngineEarMidiEngine.stereoPan = ((prog - 100) / 100f).coerceIn(-1f, 1f)
                        panReadoutTv.text = formatPanLabel()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    EngineEarMidiEngine.commitExternalPatternEdit()
                }
            })
        }
        rateSeekBarRef = SeekBar(context).apply {
            max = if (SenviaMasterBeatClock.avBeatSyncEnabled) AvBeatDivision.values().lastIndex else 310
            progress = if (SenviaMasterBeatClock.avBeatSyncEnabled) {
                SenviaMasterBeatClock.avBeatDivision.ordinal
            } else {
                ((EngineEarMidiEngine.generativeRateHz - 0.50f) * 20f).roundToInt().coerceIn(0, 310)
            }
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.15f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    if (fromUser) {
                        if (SenviaMasterBeatClock.avBeatSyncEnabled) {
                            SenviaMasterBeatClock.setBeatDivision(AvBeatDivision.fromIndex(prog))
                        } else {
                            EngineEarMidiEngine.updateGenerativeRateHz(0.50f + prog * 0.05f)
                        }
                        rateReadoutTv.text = formatRateLabel()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    EngineEarMidiEngine.commitExternalPatternEdit()
                }
            })
        }
        panRateSliders.addView(panSeekBar)
        panRateSliders.addView(rateSeekBarRef)
        mixRateCard.addView(panRateSliders)

        val loopArpRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lateinit var arpDirBtn: Button
        arpDirBtn = makePill(context, tf, "Arp: ${EngineEarMidiEngine.arpDirection.label}", SenviaUiChrome.PRIMARY_CYAN, true) {
            EngineEarMidiEngine.arpDirection = EngineEarMidiEngine.arpDirection.next()
            arpDirBtn.text = "Arp: ${EngineEarMidiEngine.arpDirection.label}"
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (5 * d).toInt() }
        }
        val extendLoopBtn = makePill(context, tf, "🔁 Extend Loop → Song", SenviaUiChrome.ACCENT_GOLD, true) {
            EngineEarMidiEngine.ensureStarted(context)
            val msg = EngineEarMidiEngine.extendAvLoopThroughSong()
            if (!EngineEarMidiEngine.seqPlaying) {
                EngineEarMidiEngine.seqPlaying = true
                EngineEarMidiEngine.publishPatternSnapshot()
            }
            syncPanelControls()
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.35f)
        }
        loopArpRow.addView(arpDirBtn)
        loopArpRow.addView(extendLoopBtn)
        mixRateCard.addView(loopArpRow)
        addView(mixRateCard)

        // Studio Dynamics (Compressor + Reverb) & Per-Channel 3-Band EQ Collapsible Strip
        var studioFxOpen = false
        val studioFxDrawer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.GONE
            background = SenviaUiChrome.roundedPanel(0xFF06151B.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
            setPadding((10 * d).toInt(), (7 * d).toInt(), (10 * d).toInt(), (7 * d).toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (4 * d).toInt()
            }
        }
        fun makeStudioSliderRow(label: String, initPct: Int, maxVal: Int = 100, onChange: (Int) -> Unit): Pair<LinearLayout, SeekBar> {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (2 * d).toInt(), 0, (2 * d).toInt())
            }
            val tv = TextView(context).apply {
                typeface = tf; textSize = 9.0f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = label
                layoutParams = LayoutParams((84 * d).toInt(), LayoutParams.WRAP_CONTENT)
            }
            val sb = SeekBar(context).apply {
                max = maxVal
                progress = initPct.coerceIn(0, maxVal)
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) onChange(p)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) = Unit
                    override fun onStopTrackingTouch(s: SeekBar?) = Unit
                })
            }
            row.addView(tv); row.addView(sb)
            return row to sb
        }
        val (compRow, _) = makeStudioSliderRow("COMP", (EngineEarMidiEngine.compressorAmount * 100f).roundToInt()) { p ->
            EngineEarMidiEngine.compressorAmount = (p / 100f).coerceIn(0f, 1f)
        }
        val (revRow, _) = makeStudioSliderRow("REVERB", (EngineEarMidiEngine.reverbAmount * 100f).roundToInt()) { p ->
            EngineEarMidiEngine.reverbAmount = (p / 100f).coerceIn(0f, 1f)
        }
        studioFxDrawer.addView(compRow)
        studioFxDrawer.addView(revRow)

        lateinit var eqLowSb: SeekBar
        lateinit var eqMidSb: SeekBar
        lateinit var eqHighSb: SeekBar
        lateinit var eqChBtn: Button
        fun syncEqSliders() {
            val ch = EngineEarMidiEngine.activeEqChannel.coerceIn(0, 3)
            eqChBtn.text = "EQ: ${EngineEarMidiEngine.CHANNEL_EQ_NAMES[ch]} ▾"
            eqLowSb.progress = (EngineEarMidiEngine.channelEqLow[ch] * 100f).roundToInt().coerceIn(0, 200)
            eqMidSb.progress = (EngineEarMidiEngine.channelEqMid[ch] * 100f).roundToInt().coerceIn(0, 200)
            eqHighSb.progress = (EngineEarMidiEngine.channelEqHigh[ch] * 100f).roundToInt().coerceIn(0, 200)
        }
        val eqHdrRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * d).toInt(), 0, (2 * d).toInt())
        }
        eqChBtn = makePill(context, tf, "EQ: ${EngineEarMidiEngine.CHANNEL_EQ_NAMES[EngineEarMidiEngine.activeEqChannel]} ▾", SenviaUiChrome.ACCENT_GOLD, true) {
            EngineEarMidiEngine.activeEqChannel = (EngineEarMidiEngine.activeEqChannel + 1) % 4
            syncEqSliders()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.3f).apply { rightMargin = (5 * d).toInt() }
        }
        val eqFlatBtn = makePill(context, tf, "Flat 0dB", SenviaUiChrome.BORDER_TEAL, false) {
            EngineEarMidiEngine.resetChannelEq(EngineEarMidiEngine.activeEqChannel)
            syncEqSliders()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 0.8f)
        }
        eqHdrRow.addView(eqChBtn); eqHdrRow.addView(eqFlatBtn)
        studioFxDrawer.addView(eqHdrRow)

        val (eqLRow, sbL) = makeStudioSliderRow("EQ LOW", (EngineEarMidiEngine.channelEqLow[0] * 100f).roundToInt(), 200) { p ->
            EngineEarMidiEngine.channelEqLow[EngineEarMidiEngine.activeEqChannel.coerceIn(0, 3)] = (p / 100f).coerceIn(0f, 2f)
        }
        val (eqMRow, sbM) = makeStudioSliderRow("EQ MID", (EngineEarMidiEngine.channelEqMid[0] * 100f).roundToInt(), 200) { p ->
            EngineEarMidiEngine.channelEqMid[EngineEarMidiEngine.activeEqChannel.coerceIn(0, 3)] = (p / 100f).coerceIn(0f, 2f)
        }
        val (eqHRow, sbH) = makeStudioSliderRow("EQ HIGH", (EngineEarMidiEngine.channelEqHigh[0] * 100f).roundToInt(), 200) { p ->
            EngineEarMidiEngine.channelEqHigh[EngineEarMidiEngine.activeEqChannel.coerceIn(0, 3)] = (p / 100f).coerceIn(0f, 2f)
        }
        eqLowSb = sbL; eqMidSb = sbM; eqHighSb = sbH
        studioFxDrawer.addView(eqLRow); studioFxDrawer.addView(eqMRow); studioFxDrawer.addView(eqHRow)

        lateinit var studioFxToggleBtn: Button
        studioFxToggleBtn = makePill(context, tf, "🎛 Compressor • Reverb • Per-Ch EQ ▾", SenviaUiChrome.PRIMARY_CYAN, false) {
            studioFxOpen = !studioFxOpen
            studioFxDrawer.visibility = if (studioFxOpen) View.VISIBLE else View.GONE
            studioFxToggleBtn.text = if (studioFxOpen) "🎛 Compressor • Reverb • Per-Ch EQ ▴" else "🎛 Compressor • Reverb • Per-Ch EQ ▾"
            if (studioFxOpen) syncEqSliders()
        }.apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).toInt()
            }
        }
        addView(studioFxToggleBtn)
        addView(studioFxDrawer)

        // Clean 3-Button Menu Dialogue Strip (replaces horizontal scroll bar)
        val menuBtnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * d).toInt(), 0, 2)
        }
        cymaticsMenuBtn = makePill(context, tf, "🌀 ${canvasView.topology.label.take(12)} ▾", SenviaUiChrome.PRIMARY_CYAN, true) {
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = cymaticsMenuBtn,
                title = "AV SYNTH // CYMATICS & VISUALS",
                onAnyActionApplied = { syncPanelControls() },
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Cymatic Plate",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = GenerativeAvInterferenceCanvasView.InterferenceTopology.values().map { topo ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Wave Mode: ${topo.label}" },
                                activeProvider = { canvasView.topology == topo },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                canvasView.topology = topo
                                canvasView.triggerPulseBurst()
                            }
                        } + listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (canvasView.cymaticSandEnabled) "✨ Sand Nodal Grains: ON" else "✨ Sand Nodal Grains: OFF" },
                                activeProvider = { canvasView.cymaticSandEnabled },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) { canvasView.cymaticSandEnabled = !canvasView.cymaticSandEnabled },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (canvasView.cymaticCouplingSign < 0f) "Symmetry: Antisym Star (-)" else "Symmetry: Sym Cross (+)" },
                                activeProvider = { true },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) { canvasView.cymaticCouplingSign = if (canvasView.cymaticCouplingSign < 0f) 1f else -1f },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "◎ Recenter Transducer Poles" },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) { canvasView.recenterPoles() },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Color & Flow",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = GenerativeAvInterferenceCanvasView.ColorPaletteMode.values().map { pal ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Palette: ${pal.label}" },
                                activeProvider = { canvasView.paletteMode == pal },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) { canvasView.paletteMode = pal }
                        } + GenerativeAvInterferenceCanvasView.PhaseMotionPreset.values().map { mp ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Motion: ${mp.label}" },
                                activeProvider = { canvasView.motionPreset == mp },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                if (canvasView.frameStepperFrozen) canvasView.toggleFrameFreeze()
                                canvasView.motionPreset = mp
                            }
                        } + listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (canvasView.showNoteGridGuide) "🎹 Pitch Grid Guide: ON" else "🎹 Pitch Grid Guide: OFF" },
                                activeProvider = { canvasView.showNoteGridGuide },
                                accentArgb = SenviaUiChrome.BORDER_TEAL,
                            ) {
                                canvasView.showNoteGridGuide = !canvasView.showNoteGridGuide
                                canvasView.invalidate()
                            },
                        ),
                    ),
                ),
            )
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.0f).apply { rightMargin = (5 * d).toInt() }
        }

        val keyLabels = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        harmonyMenuBtn = makePill(context, tf, "🎼 ${canvasView.rootKeyLabel()} ${canvasView.scaleQuantizer.label.take(9)} ▾", SenviaUiChrome.ACCENT_GOLD, true) {
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = harmonyMenuBtn,
                title = "AV SYNTH // KEY, SCALE & HARMONY",
                onAnyActionApplied = { syncPanelControls() },
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Root Key (C–B)",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = (0 until 12).map { kIdx ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Key: ${keyLabels[kIdx]}" },
                                activeProvider = { canvasView.rootKeySemitone == kIdx },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                canvasView.rootKeySemitone = kIdx
                                EngineEarMidiEngine.publishPatternSnapshot()
                                canvasView.triggerPulseBurst()
                            }
                        } + listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (EngineEarMidiEngine.avScaleLockEnabled) "🔒 Lock Patterns to Key/Scale: ON" else "🔓 Lock Patterns to Key/Scale: OFF" },
                                activeProvider = { EngineEarMidiEngine.avScaleLockEnabled },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                EngineEarMidiEngine.avScaleLockEnabled = !EngineEarMidiEngine.avScaleLockEnabled
                                EngineEarMidiEngine.avScaleIntervals = canvasView.scaleQuantizer.pitchClasses
                                EngineEarMidiEngine.avRootKeySemitone = canvasView.rootKeySemitone
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Touch Scale",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = GenerativeAvInterferenceCanvasView.TouchScaleQuantizer.values().map { sc ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Scale: ${sc.label}" },
                                activeProvider = { canvasView.scaleQuantizer == sc },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                canvasView.scaleQuantizer = sc
                                if (sc == GenerativeAvInterferenceCanvasView.TouchScaleQuantizer.MAJOR_PENT_CHORDS) {
                                    EngineEarMidiEngine.arpMode = EngineEarMidiEngine.ArpMode.MAJ_PENT_CHORD
                                    EngineEarMidiEngine.publishPatternSnapshot()
                                } else if (sc == GenerativeAvInterferenceCanvasView.TouchScaleQuantizer.MAJOR_PENTATONIC) {
                                    EngineEarMidiEngine.arpMode = EngineEarMidiEngine.ArpMode.MAJ_PENT_ARP
                                    EngineEarMidiEngine.publishPatternSnapshot()
                                } else if (sc == GenerativeAvInterferenceCanvasView.TouchScaleQuantizer.MAJOR_IONIAN) {
                                    EngineEarMidiEngine.arpMode = EngineEarMidiEngine.ArpMode.CMAJ_ARP
                                    EngineEarMidiEngine.publishPatternSnapshot()
                                }
                            }
                        } + listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (canvasView.touchTriggersMidi) "Touch->MIDI Trigger: ON" else "Touch->MIDI Trigger: OFF" },
                                activeProvider = { canvasView.touchTriggersMidi },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { canvasView.touchTriggersMidi = !canvasView.touchTriggersMidi },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Arp & 5ths",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = EngineEarMidiEngine.ArpMode.values().map { mode ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Chord: ${mode.shortLabel}" },
                                activeProvider = { EngineEarMidiEngine.arpMode == mode },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                EngineEarMidiEngine.ensureStarted(context)
                                EngineEarMidiEngine.arpMode = mode
                                EngineEarMidiEngine.publishPatternSnapshot()
                                canvasView.triggerPulseBurst()
                            }
                        } + EngineEarMidiEngine.ArpDirection.values().map { dir ->
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Direction: ${dir.label}" },
                                activeProvider = { EngineEarMidiEngine.arpDirection == dir },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                EngineEarMidiEngine.arpDirection = dir
                                canvasView.triggerPulseBurst()
                            }
                        } + listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Step +5th Root (${EngineEarMidiEngine.midiNoteName(EngineEarMidiEngine.currentFifthsRootNote())})" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                EngineEarMidiEngine.arpFifthsIndex = (EngineEarMidiEngine.arpFifthsIndex + 1) % 12
                                canvasView.triggerPulseBurst()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "🔁 Extend Loop Through Song" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                closeOnSelect = true,
                            ) {
                                EngineEarMidiEngine.ensureStarted(context)
                                val msg = EngineEarMidiEngine.extendAvLoopThroughSong()
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            },
                        ),
                    ),
                ),
            )
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.0f).apply { rightMargin = (5 * d).toInt() }
        }

        fxFreezeMenuBtn = makePill(context, tf, "⚡ Freeze/FX ▾", SenviaUiChrome.PRIMARY_CYAN, false) {
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = fxFreezeMenuBtn,
                title = "AV SYNTH // FREEZE, STUTTER & FILTER",
                onAnyActionApplied = { syncPanelControls() },
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Freeze & XY",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (canvasView.frameStepperFrozen) "▶ Unfreeze Standing Wave" else "⏸ Freeze Standing Wave" },
                                activeProvider = { canvasView.frameStepperFrozen },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                EngineEarMidiEngine.ensureStarted(context)
                                canvasView.toggleFrameFreeze()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "⏭ Step +1 (#${canvasView.steppedFrameNumber})" },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) { canvasView.stepSingleFrame(1) },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (canvasView.holdXyLatch) "📌 Hold XY Latch: ON" else "🌀 Auto-Orbit Poles" },
                                activeProvider = { canvasView.holdXyLatch },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) { canvasView.holdXyLatch = !canvasView.holdXyLatch },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "■ Stop All Audio & Reset Freeze" },
                                accentArgb = Color.parseColor("#EF4444"),
                                closeOnSelect = true,
                            ) {
                                EngineEarMidiEngine.stopAllAvSynthAndVoices()
                                canvasView.resetFreezeAndStutterUiState()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Stutter & Formant",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { canvasView.stutterMode.label },
                                activeProvider = { canvasView.stutterMode != GenerativeAvInterferenceCanvasView.StutterRepeatMode.OFF },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                EngineEarMidiEngine.ensureStarted(context)
                                canvasView.cycleStutterMode()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { if (EngineEarMidiEngine.formantBypass) "🎛 Formant: BYPASS" else "🎛 Formant: ON" },
                                activeProvider = { EngineEarMidiEngine.formantBypass },
                                accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            ) {
                                EngineEarMidiEngine.toggleFormantBypass()
                            },
                        ),
                    ),
                ),
            )
        }.apply {
            maxLines = 1
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.0f)
        }

        menuBtnRow.addView(cymaticsMenuBtn)
        menuBtnRow.addView(harmonyMenuBtn)
        menuBtnRow.addView(fxFreezeMenuBtn)
        addView(menuBtnRow)
        syncPanelControls()
    }

    private fun makePill(
        context: Context,
        tf: Typeface,
        label: String,
        borderCol: Int,
        selected: Boolean,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        typeface = tf
        textSize = 9.4f
        isAllCaps = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        text = label
        setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        background = SenviaUiChrome.roundedPanel(
            if (selected) 0xFF14353C.toInt() else 0xFF08171B.toInt(),
            borderCol,
            10f * d,
            1,
        )
        setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (4 * d).roundToInt()
        }
        setOnClickListener { onClick() }
    }
}
