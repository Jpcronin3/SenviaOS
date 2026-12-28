package com.senvia.workspace.audio

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Zero-allocation 32-bit bit-packed sequencer cell for EngineEarMidiEngine:
 * - Bits  0..6  (7 bits) : MIDI pitch (0..127)
 * - Bits  7..13 (7 bits) : MIDI velocity (0..127; 0 = inactive)
 * - Bits 14..17 (4 bits) : Gate duration in 1/16th steps (1=1/16, 2=1/8, 4=1/4, 8=1/2)
 * - Bit  18     (1 bit)  : Tie continuation flag (1 = sustained tail of prior trigger)
 */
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

    /**
     * Writes a multi-step note span (1/16, 1/8, 1/4, or 1/2) into a lane's flat IntArray
     * and marks trailing covered cells as tie continuations so NoteOff is suppressed until
     * the full span completes—including across bar wrap-arounds.
     */
    @JvmStatic
    fun writeNoteSpan(
        laneGrid: IntArray,
        startStep: Int,
        pitch: Int,
        velocity: Int,
        gateSteps: Int
    ) {
        if (laneGrid.isEmpty()) return
        val totalSteps = laneGrid.size
        val idx0 = ((startStep % totalSteps) + totalSteps) % totalSteps

        // Clear orphaned tie flags left behind if overwriting an older longer span
        val prevGate = unpackGateSteps(laneGrid[idx0])
        for (offset in 1 until prevGate) {
            val clearIdx = (idx0 + offset) % totalSteps
            if (isTieContinuation(laneGrid[clearIdx])) {
                laneGrid[clearIdx] = 0
            }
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

/**
 * Perceptual dB EQ and cubic FX tapers + zero-alloc RBJ 3-band Biquad lane processor.
 */
object EngineEarEqTaper {
    const val MAX_EQ_DB = 12.0f
    const val DEFAULT_UNITY_SLIDER = 0.5f

    /** Maps UI slider [0.0f..1.0f] symmetrically to [-12 dB..+12 dB] where 0.5f == 0.0 dB flat. */
    @JvmStatic
    fun sliderToEqDb(u: Float, maxDb: Float = MAX_EQ_DB): Float {
        val clamped = u.coerceIn(0.0f, 1.0f)
        return (clamped - 0.5f) * 2.0f * maxDb
    }

    /** Inverse helper to restore UI knob position from stored dB values. */
    @JvmStatic
    fun eqDbToSlider(db: Float, maxDb: Float = MAX_EQ_DB): Float {
        return ((db / (2.0f * maxDb)) + 0.5f).coerceIn(0.0f, 1.0f)
    }

    /**
     * Cubic send taper for Reverb / Delay / Chorus / Flanger lanes:
     * u = 0.00 -> muted
     * u = 0.50 -> ~0.088 linear (-21.1 dB comfortable mix level instead of bus saturation)
     * u = 1.00 -> 0.707 linear (-3.0 dB max wet ceiling)
     */
    @JvmStatic
    fun sliderToFxSend(u: Float, maxSendLinear: Float = 0.707f): Float {
        val clamped = u.coerceIn(0.0f, 1.0f)
        return if (clamped < 0.01f) 0.0f else clamped * clamped * clamped * maxSendLinear
    }

    /** Per-voice headroom scalar (~ -12 dB to -15 dB) to keep polyphonic chord stabs clean. */
    @JvmStatic
    fun polyVoiceHeadroom(maxVoices: Int, trim: Float = 0.24f): Float {
        val norm = 1.0f / kotlin.math.sqrt(max(1, maxVoices).toFloat())
        return min(trim, norm * 0.55f)
    }
}

/**
 * Allocation-free 3-band RBJ Biquad EQ (Low Shelf 110 Hz, Mid Peak 1.1 kHz, High Shelf 6.5 kHz).
 * Embed one instance per synth/drum lane inside EngineEarMidiEngine.
 */
class LaneThreeBandEq(private val sampleRate: Float = 44100f) {
    // Packed coefficients per band: [b0, b1, b2, a1, a2] * 3 bands = 15 floats
    private val coeffs = FloatArray(15)
    private val zState = FloatArray(6) // [z1, z2] * 3 bands

    init {
        updateFromSliders(0.5f, 0.5f, 0.5f)
    }

    fun updateFromSliders(lowSlider: Float, midSlider: Float, highSlider: Float) {
        computeLowShelf(0, 110f, EngineEarEqTaper.sliderToEqDb(lowSlider))
        computePeaking(5, 1100f, 1.0f, EngineEarEqTaper.sliderToEqDb(midSlider))
        computeHighShelf(10, 6500f, EngineEarEqTaper.sliderToEqDb(highSlider))
    }

    private fun setBypass(offset: Int) {
        coeffs[offset] = 1.0f
        coeffs[offset + 1] = 0.0f
        coeffs[offset + 2] = 0.0f
        coeffs[offset + 3] = 0.0f
        coeffs[offset + 4] = 0.0f
    }

    private fun computePeaking(offset: Int, freq: Float, q: Float, dbGain: Float) {
        if (kotlin.math.abs(dbGain) < 0.05f) {
            setBypass(offset)
            return
        }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0f * q)

        val b0 = 1.0f + alpha * a
        val b1 = -2.0f * cosW0
        val b2 = 1.0f - alpha * a
        val invA0 = 1.0f / (1.0f + alpha / a)
        val a1 = -2.0f * cosW0
        val a2 = 1.0f - alpha / a

        coeffs[offset] = b0 * invA0
        coeffs[offset + 1] = b1 * invA0
        coeffs[offset + 2] = b2 * invA0
        coeffs[offset + 3] = a1 * invA0
        coeffs[offset + 4] = a2 * invA0
    }

    private fun computeLowShelf(offset: Int, freq: Float, dbGain: Float) {
        if (kotlin.math.abs(dbGain) < 0.05f) {
            setBypass(offset)
            return
        }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * kotlin.math.sqrt(a) * (sin(w0) * 0.5f * kotlin.math.sqrt(2.0f))

        val aPlus1 = a + 1.0f
        val aMinus1 = a - 1.0f
        val b0 = a * (aPlus1 - aMinus1 * cosW0 + twoSqrtAAlpha)
        val b1 = 2.0f * a * (aMinus1 - aPlus1 * cosW0)
        val b2 = a * (aPlus1 - aMinus1 * cosW0 - twoSqrtAAlpha)
        val invA0 = 1.0f / (aPlus1 + aMinus1 * cosW0 + twoSqrtAAlpha)
        val a1 = -2.0f * (aMinus1 + aPlus1 * cosW0)
        val a2 = aPlus1 + aMinus1 * cosW0 - twoSqrtAAlpha

        coeffs[offset] = b0 * invA0
        coeffs[offset + 1] = b1 * invA0
        coeffs[offset + 2] = b2 * invA0
        coeffs[offset + 3] = a1 * invA0
        coeffs[offset + 4] = a2 * invA0
    }

    private fun computeHighShelf(offset: Int, freq: Float, dbGain: Float) {
        if (kotlin.math.abs(dbGain) < 0.05f) {
            setBypass(offset)
            return
        }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * kotlin.math.sqrt(a) * (sin(w0) * 0.5f * kotlin.math.sqrt(2.0f))

        val aPlus1 = a + 1.0f
        val aMinus1 = a - 1.0f
        val b0 = a * (aPlus1 + aMinus1 * cosW0 + twoSqrtAAlpha)
        val b1 = -2.0f * a * (aMinus1 + aPlus1 * cosW0)
        val b2 = a * (aPlus1 + aMinus1 * cosW0 - twoSqrtAAlpha)
        val invA0 = 1.0f / (aPlus1 - aMinus1 * cosW0 + twoSqrtAAlpha)
        val a1 = 2.0f * (aMinus1 - aPlus1 * cosW0)
        val a2 = aPlus1 - aMinus1 * cosW0 - twoSqrtAAlpha

        coeffs[offset] = b0 * invA0
        coeffs[offset + 1] = b1 * invA0
        coeffs[offset + 2] = b2 * invA0
        coeffs[offset + 3] = a1 * invA0
        coeffs[offset + 4] = a2 * invA0
    }

    /** Direct Form II Transposed in-place mono block filter (zero heap churn). */
    fun processInPlace(buffer: FloatArray, frameCount: Int = buffer.size) {
        for (band in 0..2) {
            val cOff = band * 5
            val b0 = coeffs[cOff]
            val b1 = coeffs[cOff + 1]
            val b2 = coeffs[cOff + 2]
            val a1 = coeffs[cOff + 3]
            val a2 = coeffs[cOff + 4]
            if (b0 == 1.0f && b1 == 0.0f && a1 == 0.0f) continue

            val sOff = band * 2
            var z1 = zState[sOff]
            var z2 = zState[sOff + 1]
            for (i in 0 until frameCount) {
                val x = buffer[i]
                val y = b0 * x + z1
                z1 = b1 * x - a1 * y + z2
                z2 = b2 * x - a2 * y
                buffer[i] = y
            }
            zState[sOff] = z1
            zState[sOff + 1] = z2
        }
    }
}