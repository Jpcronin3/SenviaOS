package com.senvia.workspace.audio





import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import android.media.audiofx.Visualizer
import kotlin.math.log10
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.Bitmap
import java.util.Calendar
import kotlin.math.min
import kotlin.math.sqrt
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.midi.MidiDevice
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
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
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Process-scoped real-time MIDI & 10-voice physical/FM synth engine.
 *
 * Lifetime & Ownership (Section 3):
 * - Intentionally process-wide so active 4-page sequences continue playing across workspace tabs
 *   until stopped from MIDI Transport or Home Cognitive Core (`stopSequencerAndPad()`).
 * - UI views attach/detach transient step listeners via `registerStepListener` / `unregisterStepListener`
 *   in `onAttachedToWindow` / `onDetachedFromWindow` so no View is ever retained by this singleton.
 * - Call `shutdown()` for full deterministic teardown of the DSP render thread and Android MidiDevice port.
 */
object EngineEarMidiEngine {
    const val NUM_PAGES = 4
    const val STEPS_PER_PAGE = 16
    const val TOTAL_STEPS = NUM_PAGES * STEPS_PER_PAGE // 64 steps across 4 pages
    const val KEYBOARD_KEY_COUNT = 18 // Portrait: 11 white + 7 black (1.5 octaves)
    const val KEYBOARD_LANDSCAPE_KEY_COUNT = 30 // Landscape: 18 white + 12 black (2.5 octaves, C..F+2oct)
    fun activeKeyboardKeyCount(context: Context): Int =
        if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            KEYBOARD_LANDSCAPE_KEY_COUNT
        } else {
            KEYBOARD_KEY_COUNT
        }
    const val TRACK_SYNTH_MELODY = -1
    const val SYNTH_VOICE_COUNT = 3
    val SYNTH_LAYER_LABELS = arrayOf("V1 BASS", "V2 KEYS", "V3 LEAD")
    const val MIN_CUTOFF_HZ = 200f
    const val CUTOFF_SPAN_HZ = 4000f // 200 .. 4200 Hz per-step filter cutoff matrix

    val CIRCLE_OF_FIFTHS: IntArray = intArrayOf(0, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10, 5)
    val DEFAULT_STEP_CUTOFF_ROW: FloatArray = floatArrayOf(
        0.80f, 0.30f, 0.90f, 0.50f, 0.20f, 0.70f, 0.40f, 1.00f,
        0.60f, 0.30f, 0.80f, 0.40f, 0.90f, 0.50f, 0.20f, 0.10f,
    )
    val DEFAULT_ARP_GATE_ROW: IntArray = intArrayOf(
        1, 0, 1, 1, 0, 1, 0, 1, 1, 0, 1, 0, 1, 1, 0, 0,
    )
    val FIFTHS_PALETTE_COLORS: IntArray = intArrayOf(
        0xFF284888.toInt(), // Deep Indigo / Slate
        0xFF167864.toInt(), // Deep Teal / Forest
        0xFF882868.toInt(), // Deep Crimson / Wine
        0xFF8A6E2F.toInt(), // Warm Amber / Bronze
    )

    enum class ArpMode(val id: Int, val shortLabel: String, val intervals: IntArray) {
        OFF(0, "ARP: OFF", intArrayOf()),
        CMAJ_ARP(10, "C Maj", intArrayOf(0, 4, 7, 12)),
        MAJ_PENT_ARP(11, "Maj Pent", intArrayOf(0, 2, 4, 7, 9, 12)),
        FIFTHS_MIN7(1, "5THS m7", intArrayOf(0, 3, 7, 10)),
        FIFTHS_MAJ9(2, "5THS Maj9", intArrayOf(0, 4, 7, 11, 14)),
        FIFTHS_SUS4(3, "5THS Sus4", intArrayOf(0, 5, 7, 10)),
        FIFTHS_OCT(4, "5THS Oct", intArrayOf(0, 7, 12, 19)),
        KEY_UP_TRIAD(5, "ARP UP", intArrayOf(0, 4, 7, 12)),
        KEY_DOWN_MIN(6, "ARP DOWN", intArrayOf(12, 7, 3, 0)),
        KEY_UP_DOWN(7, "ARP UP/DN", intArrayOf(0, 4, 7, 12, 7, 4)),
        MAJ_PENT_CHORD(8, "MajPent 6/9", intArrayOf(0, 4, 7, 9, 12, 14)),
        FIFTHS_MAJ_PENT(9, "5THS MajPent", intArrayOf(0, 2, 4, 7, 9, 12));

        val walksCircleOfFifths: Boolean
            get() = id in 1..4 || id == 9

        fun next(): ArpMode = values()[(ordinal + 1) % values().size]

        companion object {
            fun fromId(id: Int): ArpMode = values().firstOrNull { it.id == id } ?: OFF
        }
    }

    val DEFAULT_ARP_MODE: ArpMode = ArpMode.CMAJ_ARP

    enum class ArpDirection(val label: String) {
        UP("▲ Up"),
        DOWN("▼ Down"),
        UP_DOWN("▲▼ Up/Down");

        fun next(): ArpDirection = values()[(ordinal + 1) % values().size]
    }

    enum class MidiLoopMode(val label: String) {
        LOOP_SONG("🔁 Loop Song"),
        LOOP_PAGE("🔁 Loop 1P"),
        ONE_SHOT("▶ One-Shot");

        fun next(): MidiLoopMode = values()[(ordinal + 1) % values().size]
    }

    enum class LiveRecordScope(val label: String) {
        OFF("● Rec: OFF"),
        REC_ONE_PAGE("● REC 1-Page"),
        REC_ENTIRE_SONG("● REC Song");

        fun next(): LiveRecordScope = values()[(ordinal + 1) % values().size]
    }

    enum class SynthChordVoicing(val id: Int, val shortLabel: String, val intervals: IntArray) {
        MONO(0, "Mono", intArrayOf(0)),
        MIN7_STAB(1, "m7 Stab", intArrayOf(0, 3, 7, 10)),
        MAJ7_STAB(2, "M7 Stab", intArrayOf(0, 4, 7, 11)),
        SUS9_PAD(3, "Sus9", intArrayOf(0, 5, 7, 14)),
        OCTAVE_STACK(4, "Oct+12", intArrayOf(0, 12)),
        OPEN_FIFTH(5, "5th+8v", intArrayOf(0, 7, 12));

        fun next(): SynthChordVoicing = values()[(ordinal + 1) % values().size]

        companion object {
            fun fromId(id: Int): SynthChordVoicing = values().firstOrNull { it.id == id } ?: MONO
        }
    }

    enum class InstrumentPreset(
        val id: Int,
        val shortTitle: String,
        val fullTitle: String,
        val gmProgram: Int,
        val xyHint: String,
    ) {
        VOX_FORMANT(0, "Vox Choir", "Vox Formant Choir (SVF)", 52, "XY: Vowel Morph [I-E-A-O-U]"),
        GRAND_PIANO(1, "Grand Piano", "Grand Piano (Harmonic Hammer)", 0, "XY: Hammer Brilliance / Sustain"),
        TINE_EPIANO(2, "Tine EPiano", "Tine E-Piano (FM Rhodes)", 4, "XY: Bell Tine Bite / Warmth"),
        ACID_303(3, "Acid 303", "Acid 303 Mono Bass", 87, "XY: Cutoff Sweep / Resonance"),
        WARM_PAD(4, "Warm Pad", "Warm Supersaw Poly Pad", 89, "XY: Detune Width / Air Filter"),
        PLUCK_HARP(5, "Koto Harp", "Karplus-Strong Pluck Harp", 46, "XY: Pick Brightness / String Decay"),
        DRAWBAR_ORGAN(6, "Drawbar Org", "Tonewheel Drawbar Organ", 16, "XY: Upper Drawbars / Rotary"),
        BRASS_LEAD(7, "Brass Lead", "Analog Synth Brass Lead", 61, "XY: Brass Bite / Filter Swell"),
        CRYSTAL_BELL(8, "Crystal Bell", "Crystal FM Bell / Celesta", 98, "XY: Chime Ratio / Shimmer Tail"),
        CHIP_PULSE(9, "Chiptune", "8-Bit Pulse + Sub Arp", 80, "XY: Pulse Width / Sub Mix"),
        KOSHI_BELL(10, "Koshi Bells", "Koshi Bamboo Bell & Wind Chimes", 14, "XY: Overtone Shimmer / Decay Tail"),
        JUNGLE_MARIMBA(11, "Jungle Temple", "Jungle Pyramid Marimba & Kalimba", 12, "XY: Mallet Warmth / Canopy Echo"),
        ELECTRIC_GUITAR(12, "🎸 Elec Guitar", "Electric Guitar (Dual-String Tube Drive + 4x12 Cab)", 29, "XY: Tube Overdrive Bite / Sustain & Vibrato"),
        DEEP_SUB_BASS(13, "Deep Sub", "Deep House Sub Bass (Pure Sine + 2nd Harmonic Punch)", 33, "X: Warm Drive  •  Y: Sub Decay / Punch"),
        REESE_BASS(14, "Reese Bass", "Detuned Dual-Saw Reese Bass (Phasing Low-End Growl)", 39, "X: Detune & Cutoff  •  Y: Filter Resonance"),
        FM_ORGAN_BASS(15, "FM Organ B", "Deep House FM Organ / M1 Percussive Bass", 17, "X: FM Bite / Harmonics  •  Y: Pluck Tightness"),
        MOOG_LADDER_BASS(16, "Moog Bass", "Fat 3-Osc Analog Ladder Bass (24dB Warm Drive)", 38, "X: Filter Cutoff  •  Y: Resonance & Envelope"),
        PLUCK_HOUSE_BASS(17, "House Pluck", "Punchy Deep House Analog Pluck Bass", 36, "X: Pluck Brightness  •  Y: Filter Decay");

        val isBassPreset: Boolean
            get() = when (this) {
                ACID_303, DEEP_SUB_BASS, REESE_BASS, FM_ORGAN_BASS, MOOG_LADDER_BASS, PLUCK_HOUSE_BASS -> true
                else -> false
            }

        /** 0 = Bass Synths, 1 = Keys & Pads, 2 = Leads & Plucks */
        val categoryIndex: Int
            get() = when {
                isBassPreset -> 0
                this == GRAND_PIANO || this == TINE_EPIANO || this == WARM_PAD || this == DRAWBAR_ORGAN || this == VOX_FORMANT -> 1
                else -> 2
            }

        companion object {
            fun fromId(id: Int): InstrumentPreset = values().firstOrNull { it.id == id } ?: VOX_FORMANT
            fun fromGmProgram(prog: Int): InstrumentPreset = when (prog) {
                12 -> JUNGLE_MARIMBA
                14 -> KOSHI_BELL
                17 -> FM_ORGAN_BASS
                33 -> DEEP_SUB_BASS
                36 -> PLUCK_HOUSE_BASS
                38 -> MOOG_LADDER_BASS
                39 -> REESE_BASS
                87 -> ACID_303
                in 0..3 -> GRAND_PIANO
                in 4..7 -> TINE_EPIANO
                in 8..15, in 96..103 -> CRYSTAL_BELL
                in 16..23 -> DRAWBAR_ORGAN
                in 24..31 -> ELECTRIC_GUITAR
                in 32..39 -> ACID_303
                in 40..47, in 104..111 -> PLUCK_HARP
                in 48..55 -> VOX_FORMANT
                in 56..63 -> BRASS_LEAD
                in 80..87 -> CHIP_PULSE
                else -> WARM_PAD
            }
        }
    }

    fun defaultLayerInstrument(layerIdx: Int): InstrumentPreset = when (layerIdx) {
        0 -> InstrumentPreset.MOOG_LADDER_BASS
        1 -> InstrumentPreset.TINE_EPIANO
        else -> InstrumentPreset.PLUCK_HARP
    }

    fun defaultLayerVoicing(layerIdx: Int): SynthChordVoicing = when (layerIdx) {
        1 -> SynthChordVoicing.MIN7_STAB
        else -> SynthChordVoicing.MONO
    }

    enum class DrumKitPreset(val id: Int, val shortTitle: String, val fullTitle: String) {
        KIT_808(0, "808 Sub", "808 Sub Analog Kit"),
        KIT_909(1, "909 Punch", "909 Club Punch Kit"),
        KIT_STUDIO(2, "Studio Kit", "Acoustic Studio Kit"),
        KIT_CHIP(3, "Chip CR-78", "Retro Chip / CR-78 Kit");

        companion object {
            fun fromId(id: Int): DrumKitPreset = values().firstOrNull { it.id == id } ?: KIT_808
        }
    }

    internal const val SAMPLE_RATE = 48000
    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    internal val running = AtomicBoolean(false)
    internal var renderThread: Thread? = null
    private var openDevice: MidiDevice? = null
    internal var midiPort: MidiInputPort? = null
    internal val midiBuf = ByteArray(3)
    internal val midiIoLock = Any()
    internal val uiHandler = Handler(Looper.getMainLooper())

    @Volatile var activeInstrument: InstrumentPreset = InstrumentPreset.MOOG_LADDER_BASS
    @Volatile var activeDrumKit: DrumKitPreset = DrumKitPreset.KIT_909
    @Volatile var activeSynthLayer: Int = 0
    val synthLayerNotes: Array<IntArray> = Array(SYNTH_VOICE_COUNT) { IntArray(TOTAL_STEPS) { -1 } }
    val synthLayerStepGates: Array<IntArray> = Array(SYNTH_VOICE_COUNT) { IntArray(TOTAL_STEPS) { 1 } }
    val synthNotes: IntArray = synthLayerNotes[0]
    val pageLayerInstruments: Array<Array<InstrumentPreset>> = Array(SYNTH_VOICE_COUNT) { layer ->
        Array(NUM_PAGES) { defaultLayerInstrument(layer) }
    }
    val pageInstruments: Array<InstrumentPreset> = pageLayerInstruments[0]
    val synthLayerMuted: BooleanArray = BooleanArray(SYNTH_VOICE_COUNT) { false }
    val synthLayerVolume: FloatArray = floatArrayOf(0.68f, 0.66f, 0.64f)
    val synthLayerVoicing: Array<SynthChordVoicing> = Array(SYNTH_VOICE_COUNT) { layer -> defaultLayerVoicing(layer) }
    val synthLayerLastSeqNote: IntArray = IntArray(SYNTH_VOICE_COUNT) { -1 }
    @Volatile var liveSequencerMidiNote: Int = -1

    @Volatile var padGate: Boolean = false
    @Volatile var keyboardGate: Boolean = false
    @Volatile var activeKeyboardMidiNote: Int = -1
    @Volatile var seqNoteGateSamples: Int = 0
    internal val voiceTriggerPending = AtomicBoolean(false)

    @Volatile var formantX: Float = 0.44f
    @Volatile var formantY: Float = 0.62f
    @Volatile var formantBypass: Boolean = false
    @Volatile var rootMidiNote: Int = 60
    @Volatile var keyboardOctave: Int = 2 // C2..F3 for Deep House bass starter
    @Volatile var stepRecordArmed: Boolean = false
    @Volatile var chainAll4Pages: Boolean = true
    @Volatile var loopMode: MidiLoopMode = MidiLoopMode.LOOP_SONG
    @Volatile var liveRecordScope: LiveRecordScope = LiveRecordScope.OFF
    @Volatile var keyboardArpEnabled: Boolean = true
    @Volatile var heldKeyboardBaseNote: Int = 60
    @Volatile var stutterDivision: Int = 0 // 0=OFF, 8=1/8, 16=1/16, 32=1/32 coupled with AV Synth
    @Volatile var stutterFreezeLocked: Boolean = false
    @Volatile var stutterSweepEnabled: Boolean = false
    @Volatile var stutterRateNorm: Float = 0.42f // 0.0 (320ms slow chop) .. 1.0 (14ms granular sweep)
    @Volatile internal var dspFlushRequested: Boolean = false

    fun toggleFormantBypass(): Boolean {
        formantBypass = !formantBypass
        publishBus()
        return formantBypass
    }

    fun computeStutterPeriodSec(rate01: Float = stutterRateNorm): Float {
        // Smooth exponential sweep: 320 ms (3.1 Hz) -> 14 ms (71.4 Hz)
        return (0.320f * 0.04375f.pow(rate01.coerceIn(0f, 1f))).coerceIn(0.014f, 0.340f)
    }

    fun isStutterOrFreezeActive(): Boolean =
        stutterDivision > 0 || stutterSweepEnabled || stutterFreezeLocked

    // Extended Multi-Bank Song Architecture (`4, 16, 32, 64, 96, 128` Bars across 32 independent 4-page banks!)
    const val MAX_SONG_BANKS = 32
    val SONG_BAR_OPTIONS: IntArray = intArrayOf(4, 16, 32, 64, 96, 128)
    @Volatile var songLengthBars: Int = 4
    @Volatile var activeSongBank: Int = 0
    internal val bankPatterns: Array<Array<BooleanArray>> = Array(MAX_SONG_BANKS) { Array(8) { BooleanArray(TOTAL_STEPS) } }
    internal val bankVelocities: Array<Array<FloatArray>> = Array(MAX_SONG_BANKS) { Array(8) { FloatArray(TOTAL_STEPS) { 0.90f } } }
    internal val bankSynthNotes: Array<IntArray> = Array(MAX_SONG_BANKS) { IntArray(TOTAL_STEPS) { -1 } }
    internal val bankSynthLayerNotes: Array<Array<IntArray>> = Array(MAX_SONG_BANKS) {
        Array(SYNTH_VOICE_COUNT) { IntArray(TOTAL_STEPS) { -1 } }
    }
    internal val bankSynthLayerStepGates: Array<Array<IntArray>> = Array(MAX_SONG_BANKS) {
        Array(SYNTH_VOICE_COUNT) { IntArray(TOTAL_STEPS) { 1 } }
    }
    internal val bankStepCutoffs: Array<FloatArray> = Array(MAX_SONG_BANKS) {
        FloatArray(TOTAL_STEPS) { idx -> DEFAULT_STEP_CUTOFF_ROW[idx % STEPS_PER_PAGE] }
    }
    internal val bankPageInstruments: Array<Array<InstrumentPreset>> = Array(MAX_SONG_BANKS) {
        Array(NUM_PAGES) { InstrumentPreset.MOOG_LADDER_BASS }
    }
    internal val bankPageLayerInstruments: Array<Array<Array<InstrumentPreset>>> = Array(MAX_SONG_BANKS) {
        Array(SYNTH_VOICE_COUNT) { layer -> Array(NUM_PAGES) { defaultLayerInstrument(layer) } }
    }
    internal var banksInitialized: Boolean = false

    @Volatile var activePage: Int = 0
    @Volatile var loadedPatternName: String = "Deep House — Midnight Sanctuary"

    @Volatile var driveAmount: Float = 0.0f
    @Volatile var phaserAmount: Float = 0.0f
    @Volatile var phaserRateHz: Float = 0.42f
    @Volatile var phaserFeedback: Float = 0.46f
    @Volatile var flangerAmount: Float = 0.0f
    @Volatile var delayAmount: Float = 0.03f
    @Volatile var sidechainAmount: Float = 0.14f
    @Volatile var compressorAmount: Float = 0.52f
    @Volatile var reverbAmount: Float = 0.06f
    @Volatile var stereoPan: Float = 0.0f // -1.0 (L) .. 0.0 (C) .. +1.0 (R)
    @Volatile var playbackRateScale: Float = 1.0f // Legacy compatibility field (Song Sequencer is locked to song BPM)
    @Volatile var generativeRateHz: Float = 4.50f // Independent Generative AV Synth rate (0.50 .. 16.00 Hz, decoupled from song BPM)
    @Volatile var avGenerativeArpPlaying: Boolean = false
    const val DEMO_PACK_SEED_KEY = "demo_pack_seeded_v177_hd"
    internal const val RETAIN_PREFS_NAME = "senvia_midi_pack_v120"
    @Volatile internal var currentSongRestoredFromDisk: Boolean = false
    @Volatile internal var suppressAutoRetain: Boolean = false
    internal var retainThread: HandlerThread? = null
    internal var retainHandler: Handler? = null
    internal val retainSaveRunnable = Runnable { persistRetainedCurrentSongBlocking() }


    fun updateGenerativeRateHz(hz: Float): Float {
        val clamped = hz.coerceIn(0.50f, 16.00f)
        generativeRateHz = clamped
        commitCurrentSongState(immediate = false)
        return clamped
    }

    @Synchronized
    fun stopGenerativeAvArp() {
        avGenerativeArpPlaying = false
        if (!seqPlaying) {
            liveSequencerMidiNote = -1
        }
        publishBus()
    }



    fun commitExternalPatternEdit() {
        if (banksInitialized) {
            saveWorkingBuffersToBank(activeSongBank)
        }
        publishPatternSnapshot()
        commitCurrentSongState(immediate = false)
    }

    @Synchronized
    fun flushRetainedCurrentSongNow() {
        if (suppressAutoRetain || cachedAppContext == null) return
        retainHandler?.removeCallbacks(retainSaveRunnable)
        persistRetainedCurrentSongBlocking()
    }



    val CHANNEL_EQ_NAMES: Array<String> = arrayOf("Ch1 Bass", "Ch2 Keys", "Ch3 Lead", "Ch4 Drums")
    val channelEqLow: FloatArray = FloatArray(4) { 1.0f }
    val channelEqMid: FloatArray = FloatArray(4) { 1.0f }
    val channelEqHigh: FloatArray = FloatArray(4) { 1.0f }
    @Volatile var activeEqChannel: Int = 0
    @Volatile var seqPlaying: Boolean = false
    @Volatile var bpm: Int = 122
    @Volatile var swingPercent: Int = 50

    @Volatile var arpMode: ArpMode = ArpMode.CMAJ_ARP
    @Volatile var arpDirection: ArpDirection = ArpDirection.UP
    @Volatile var arpFifthsIndex: Int = 0
    @Volatile var arpFifthsOffset: Int = 0
    @Volatile var arpChordCursor: Int = 0
    @Volatile var arpStepCounter: Int = 0
    @Volatile var avRootKeySemitone: Int = 0
    @Volatile var avScaleIntervals: IntArray = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    @Volatile var avScaleLockEnabled: Boolean = true



    fun resetChannelEq(ch: Int = activeEqChannel) {
        val c = ch.coerceIn(0, 3)
        channelEqLow[c] = 1.0f
        channelEqMid[c] = 1.0f
        channelEqHigh[c] = 1.0f
    }


    @Volatile var cutoffLaneEnabled: Boolean = true
    @Volatile var liveCutoffHz: Float = 1800f

    val currentStep = AtomicInteger(0)
    val pattern: Array<BooleanArray> = Array(8) { BooleanArray(TOTAL_STEPS) }
    val patternVelocity: Array<FloatArray> = Array(8) { FloatArray(TOTAL_STEPS) { 0.90f } }
    val stepCutoffNorm: FloatArray = FloatArray(TOTAL_STEPS) { idx ->
        DEFAULT_STEP_CUTOFF_ROW[idx % STEPS_PER_PAGE]
    }

    internal val drumEnv = FloatArray(8)
    internal val drumPitchEnv = FloatArray(8)
    internal val drumVel = FloatArray(8) { 0.9f }
    private val gmDrumNotes = intArrayOf(36, 38, 42, 46, 39, 37, 45, 56)
    data class AudioBusDiagnosticsSnapshot(
        val renderThreadAlive: Boolean = false,
        val audioTrackHealthy: Boolean = false,
        val seqPlaying: Boolean = false,
        val arpModeLabel: String = "OFF",
        val keyboardGate: Boolean = false,
        val padGate: Boolean = false,
        val stutterDiv: Int = 0,
        val activeMidiNote: Int = -1,
        val rmsDbfs: Float = -96.0f,
        val peakDbfs: Float = -96.0f,
        val clipSamples: Int = 0,
        val writeErrors: Int = 0,
        val blocksRendered: Long = 0L,
        val blockerSummary: String = "STANDBY",
    ) {
        fun shortOverlayLine(streamMusicVolPct: Int): String {
            val volWarn = if (streamMusicVolPct <= 0) "⚠ MEDIA VOL 0% (MUTED)" else "VOL ${streamMusicVolPct}%"
            val gateStr = when {
                seqPlaying && (keyboardGate || padGate) -> "⚠ GATE OVERRIDE"
                stutterDiv > 0 -> "STUTTER 1/$stutterDiv"
                seqPlaying -> "ARP:$arpModeLabel"
                keyboardGate || padGate -> "LIVE KEY/XY"
                else -> "IDLE"
            }
            val busOk = if (!renderThreadAlive) "DSP:STOPPED" else if (!audioTrackHealthy || writeErrors > 0) "⚠ TRACK ERR($writeErrors)" else "✓ TRACK OK"
            return String.format(
                Locale.US,
                "🩺 %s • %s • %s • RMS %.1f / PK %.1f dBFS • CLIP %d",
                busOk,
                volWarn,
                gateStr,
                rmsDbfs,
                peakDbfs,
                clipSamples,
            )
        }
    }

    internal val stepListeners = CopyOnWriteArrayList<(Int) -> Unit>()
    internal val synthSpectrumListeners = CopyOnWriteArrayList<(IntArray, AudioBusDiagnosticsSnapshot) -> Unit>()
    internal val synthBands16Out = IntArray(16)
    @Volatile var latestBusDiagnostics: AudioBusDiagnosticsSnapshot = AudioBusDiagnosticsSnapshot()
        internal set
    @Volatile internal var diagForceMonitor: Boolean = false
    @Volatile internal var testToneRemainingSamples: Int = 0
    internal var testTonePhase: Double = 0.0
    internal val publishedSnapshotRef = AtomicReference<MidiPatternSnapshot>()

    fun registerSynthSpectrumListener(listener: (IntArray, AudioBusDiagnosticsSnapshot) -> Unit) {
        if (!synthSpectrumListeners.contains(listener)) synthSpectrumListeners.add(listener)
    }

    fun unregisterSynthSpectrumListener(listener: (IntArray, AudioBusDiagnosticsSnapshot) -> Unit) {
        synthSpectrumListeners.remove(listener)
    }

    fun setDiagnosticsMonitorActive(active: Boolean, context: Context? = null) {
        diagForceMonitor = active
        if (active) {
            if (context != null) ensureStarted(context) else ensureRenderThreadRunning()
        }
    }

    @Synchronized
    fun startFifthsArpFromAvSynth(context: Context) {
        ensureStarted(context)
        keyboardGate = false
        padGate = false
        activeKeyboardMidiNote = -1
        if (arpMode == ArpMode.OFF) {
            arpMode = DEFAULT_ARP_MODE
        }
        publishPatternSnapshot()
        avGenerativeArpPlaying = true
        wakeMidiDspThreadNow()
        publishBus()
    }

    @Synchronized
    fun unblockAndResetAudioBus(context: Context?): String {
        keyboardGate = false
        padGate = false
        activeKeyboardMidiNote = -1
        stutterDivision = 0
        stutterFreezeLocked = false
        stutterSweepEnabled = false
        publishPatternSnapshot()
        if (context != null) {
            ensureStarted(context)
        } else {
            ensureRenderThreadRunning()
        }
        val alive = renderThread?.isAlive == true && running.get()
        if (!alive) {
            running.set(false)
            if (context != null) ensureStarted(context) else ensureRenderThreadRunning()
        }
        // Trigger a clean 180ms 440Hz/660Hz fifth diagnostic confirmation chime so user & EQ analyzer verify live output!
        testToneRemainingSamples = (SAMPLE_RATE * 0.22).toInt()
        publishBus()
        return "✓ Audio Bus Unblocked: Gates cleared, Stutter reset, Snapshot synced, 440/660Hz test pulse sent."
    }


    init {
        seedDefault4PagePattern()
        ensureAllSongBanksSeeded()
    }




    fun activeBankCountForSong(): Int =
        ((songLengthBars.coerceIn(4, MAX_SONG_BANKS * NUM_PAGES) + NUM_PAGES - 1) / NUM_PAGES)
            .coerceIn(1, MAX_SONG_BANKS)

    @Synchronized
    fun selectSongBank(bankIdx: Int) {
        ensureAllSongBanksSeeded()
        val clamped = bankIdx.coerceIn(0, MAX_SONG_BANKS - 1)
        if (clamped == activeSongBank) {
            saveWorkingBuffersToBank(activeSongBank)
            SenviaGmWavetableSequencer.onBankSelectedByUser(clamped)
            return
        }
        saveWorkingBuffersToBank(activeSongBank)
        activeSongBank = clamped
        loadWorkingBuffersFromBank(clamped)
        SenviaGmWavetableSequencer.onBankSelectedByUser(clamped)
    }

    @Synchronized
    fun cycleSongLengthBars(): Int {
        val idx = SONG_BAR_OPTIONS.indexOf(songLengthBars)
        songLengthBars = SONG_BAR_OPTIONS[(idx + 1).mod(SONG_BAR_OPTIONS.size)]
        if (songLengthBars > 4 && loopMode == MidiLoopMode.LOOP_PAGE) {
            loopMode = MidiLoopMode.LOOP_SONG
            chainAll4Pages = true
        }
        SenviaGmWavetableSequencer.notifyPatternOrTransportEdited()
        publishBus()
        return songLengthBars
    }

    @Synchronized
    fun cycleLoopMode(): MidiLoopMode {
        loopMode = loopMode.next()
        chainAll4Pages = (loopMode != MidiLoopMode.LOOP_PAGE)
        SenviaGmWavetableSequencer.notifyPatternOrTransportEdited()
        publishBus()
        return loopMode
    }

    @Synchronized
    fun cycleLiveRecordScope(): LiveRecordScope {
        liveRecordScope = liveRecordScope.next()
        if (liveRecordScope == LiveRecordScope.REC_ONE_PAGE) {
            loopMode = MidiLoopMode.LOOP_PAGE
            chainAll4Pages = false
        } else if (liveRecordScope == LiveRecordScope.REC_ENTIRE_SONG) {
            loopMode = MidiLoopMode.LOOP_SONG
            chainAll4Pages = true
        }
        publishBus()
        return liveRecordScope
    }

    @Synchronized
    fun recordLiveDrumHit(voiceIdx: Int, vel01: Float): Int {
        if (liveRecordScope == LiveRecordScope.OFF || voiceIdx !in 0..7) return -1
        if (!seqPlaying) {
            startPlayback()
        }
        val cur = currentStep.get().coerceIn(0, TOTAL_STEPS - 1)
        val targetStep = if (liveRecordScope == LiveRecordScope.REC_ONE_PAGE) {
            activePage.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE + (cur % STEPS_PER_PAGE)
        } else {
            cur
        }
        pattern[voiceIdx][targetStep] = true
        patternVelocity[voiceIdx][targetStep] = vel01.coerceIn(0.35f, 1.0f)
        saveWorkingBuffersToBank(activeSongBank)
        publishPatternSnapshot()
        return targetStep
    }

    fun activeLayerInstrument(
        pageIdx: Int = activePage,
        layerIdx: Int = activeSynthLayer,
    ): InstrumentPreset {
        val l = layerIdx.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        val p = pageIdx.coerceIn(0, NUM_PAGES - 1)
        return pageLayerInstruments[l][p]
    }

    fun activeLayerNotes(layerIdx: Int = activeSynthLayer): IntArray =
        synthLayerNotes[layerIdx.coerceIn(0, SYNTH_VOICE_COUNT - 1)]

    @Synchronized
    fun selectSynthLayer(layerIdx: Int, context: Context? = null) {
        val clamped = layerIdx.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        activeSynthLayer = clamped
        val inst = pageLayerInstruments[clamped][activePage.coerceIn(0, NUM_PAGES - 1)]
        activeInstrument = inst
        autoFrameOctaveForPage(activePage, context)
        publishPatternSnapshot()
        sendMidiProgramChange(inst.gmProgram)
        publishBus()
    }

    @Synchronized
    fun toggleSynthLayerMute(layerIdx: Int): Boolean {
        val l = layerIdx.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        synthLayerMuted[l] = !synthLayerMuted[l]
        publishPatternSnapshot()
        publishBus()
        return synthLayerMuted[l]
    }

    @Synchronized
    fun cycleSynthLayerVoicing(layerIdx: Int): SynthChordVoicing {
        val l = layerIdx.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        synthLayerVoicing[l] = synthLayerVoicing[l].next()
        publishPatternSnapshot()
        publishBus()
        return synthLayerVoicing[l]
    }


    fun registerStepListener(listener: (Int) -> Unit) {
        stepListeners.addIfAbsent(listener)
    }

    fun unregisterStepListener(listener: (Int) -> Unit) {
        stepListeners.remove(listener)
    }



    @Synchronized
    fun publishPatternSnapshot(): MidiPatternSnapshot {
        val snap = capturePatternSnapshot()
        publishedSnapshotRef.set(snap)
        commitCurrentSongState(immediate = false)
        SenviaGmWavetableSequencer.notifyPatternOrTransportEdited()
        return snap
    }



    @Synchronized
    fun setSynthStepNote(globalStep: Int, midiNote: Int, gateSteps: Int = 1) {
        if (globalStep in 0 until TOTAL_STEPS) {
            val l = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
            val pageStart = (globalStep / STEPS_PER_PAGE) * STEPS_PER_PAGE
            val pageEnd = pageStart + STEPS_PER_PAGE
            val clampedGate = if (midiNote >= 0) gateSteps.coerceIn(1, STEPS_PER_PAGE) else 1
            if (midiNote >= 0) {
                for (prev in (globalStep - 1) downTo pageStart) {
                    if (synthLayerNotes[l][prev] >= 12) {
                        val maxAllowed = globalStep - prev
                        if (synthLayerStepGates[l][prev] > maxAllowed) {
                            synthLayerStepGates[l][prev] = maxAllowed.coerceAtLeast(1)
                        }
                        break
                    }
                }
                val endClear = minOf(pageEnd, globalStep + clampedGate)
                for (clr in (globalStep + 1) until endClear) {
                    synthLayerNotes[l][clr] = -1
                    synthLayerStepGates[l][clr] = 1
                }
            }
            synthLayerNotes[l][globalStep] = midiNote
            synthLayerStepGates[l][globalStep] = clampedGate
            publishPatternSnapshot()
        }
    }

    @Synchronized
    fun setSynthStepHoldCount(layer: Int, globalStep: Int, holdCounts: Int) {
        val l = layer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        if (globalStep in 0 until TOTAL_STEPS) {
            synthLayerStepGates[l][globalStep] = holdCounts.coerceIn(1, STEPS_PER_PAGE)
            publishPatternSnapshot()
        }
    }

    /**
     * Extends a single crafted Page (`sourcePage`: Hook Beat + Bass + Lead Voice) across all 4 Song Pages
     * into a structured progressive arrangement:
     *   - P1: Hook Groove (original Beat + Bass + Voice hook)
     *   - P2: Driving Groove Lift (adds off-beat Wood Block / open-hat momentum + modulated cutoff)
     *   - P3: Progressive Break (mutes heavy kick on steps 0..11, builds snare/tom tension 12..15, sweeps filter 0.18->0.96, harmonic voice variation)
     *   - P4: Return to Hook (restores full original Hook + bar-16 turnaround pickup back into P1)
     */
    @Synchronized
    fun extendPageToProgressiveSong(sourcePage: Int = activePage): String {
        val src = sourcePage.coerceIn(0, NUM_PAGES - 1)
        ensureAllSongBanksSeeded()
        val sOff = src * STEPS_PER_PAGE

        // 1. Capture clean source page snapshot first in case src != 0
        val srcDrums = Array(8) { v -> BooleanArray(STEPS_PER_PAGE) { st -> pattern[v][sOff + st] } }
        val srcDrumVel = Array(8) { v -> FloatArray(STEPS_PER_PAGE) { st -> patternVelocity[v][sOff + st] } }
        val srcNotes = Array(SYNTH_VOICE_COUNT) { l -> IntArray(STEPS_PER_PAGE) { st -> synthLayerNotes[l][sOff + st] } }
        val srcGates = Array(SYNTH_VOICE_COUNT) { l -> IntArray(STEPS_PER_PAGE) { st -> synthLayerStepGates[l][sOff + st] } }
        val srcCutoff = FloatArray(STEPS_PER_PAGE) { st -> stepCutoffNorm[sOff + st] }
        val srcInst = Array(SYNTH_VOICE_COUNT) { l -> pageLayerInstruments[l][src] }

        for (dst in 0 until NUM_PAGES) {
            val dOff = dst * STEPS_PER_PAGE
            for (l in 0 until SYNTH_VOICE_COUNT) {
                pageLayerInstruments[l][dst] = srcInst[l]
            }
            for (st in 0 until STEPS_PER_PAGE) {
                for (v in 0 until 8) {
                    pattern[v][dOff + st] = srcDrums[v][st]
                    patternVelocity[v][dOff + st] = srcDrumVel[v][st]
                }
                for (l in 0 until SYNTH_VOICE_COUNT) {
                    synthLayerNotes[l][dOff + st] = srcNotes[l][st]
                    synthLayerStepGates[l][dOff + st] = srcGates[l][st]
                }
                stepCutoffNorm[dOff + st] = srcCutoff[st]
            }

            when (dst) {
                1 -> { // P2: Groove Lift (percussive wood-block / hat sparkle + gentle filter lift)
                    if (pattern[7].sliceArray(dOff until dOff + STEPS_PER_PAGE).none { it }) {
                        pattern[7][dOff + 6] = true; patternVelocity[7][dOff + 6] = 0.68f
                        pattern[7][dOff + 14] = true; patternVelocity[7][dOff + 14] = 0.74f
                    }
                    pattern[3][dOff + 14] = true
                    patternVelocity[3][dOff + 14] = 0.84f
                    for (st in 0 until STEPS_PER_PAGE) {
                        stepCutoffNorm[dOff + st] = (srcCutoff[st] * 0.90f + 0.12f * (st / 15f)).coerceIn(0.12f, 0.96f)
                    }
                }
                2 -> { // P3: Progressive Break (drop kick 0..11, filter sweep build + snare/tom roll + progressive voice variation)
                    for (st in 0 until 12) {
                        pattern[0][dOff + st] = false
                    }
                    // Snare & tom progressive riser on steps 12..15
                    for (st in 12..15) {
                        pattern[1][dOff + st] = true
                        patternVelocity[1][dOff + st] = (0.55f + (st - 12) * 0.14f).coerceIn(0.5f, 1.0f)
                    }
                    pattern[6][dOff + 14] = true; patternVelocity[6][dOff + 14] = 0.86f
                    pattern[7][dOff + 15] = true; patternVelocity[7][dOff + 15] = 0.92f
                    // Filter sweep from muted dark -> wide bright riser
                    for (st in 0 until STEPS_PER_PAGE) {
                        stepCutoffNorm[dOff + st] = (0.18f + (st / 15.0f) * 0.78f).coerceIn(0.15f, 0.98f)
                    }
                    // Thin bass in first half of break; elevate lead/keys melody on second half
                    for (st in 0 until 8) {
                        if (st % 4 != 0) {
                            synthLayerNotes[0][dOff + st] = -1
                            synthLayerStepGates[0][dOff + st] = 1
                        }
                    }
                    for (l in 1 until SYNTH_VOICE_COUNT) {
                        for (st in 8 until STEPS_PER_PAGE) {
                            val n = srcNotes[l][st]
                            if (n in 12..96) {
                                synthLayerNotes[l][dOff + st] = (n + if (st >= 12) 12 else 7).coerceIn(12, 102)
                            }
                        }
                    }
                }
                3 -> { // P4: Climax Return to Hook (original Hook + open punch + 4-beat turnaround into P1)
                    for (st in 0 until STEPS_PER_PAGE) {
                        stepCutoffNorm[dOff + st] = (srcCutoff[st].coerceAtLeast(0.68f) + if (st >= 12) 0.12f else 0f).coerceIn(0.25f, 1.0f)
                    }
                    pattern[4][dOff + 12] = true; patternVelocity[4][dOff + 12] = 0.95f
                    pattern[6][dOff + 15] = true; patternVelocity[6][dOff + 15] = 0.90f
                }
            }
        }

        chainAll4Pages = true
        loopMode = MidiLoopMode.LOOP_SONG
        saveWorkingBuffersToBank(activeSongBank)
        publishPatternSnapshot()
        publishBus()
        return "Extended P${src + 1} -> 4-Page Song (P1 Hook • P2 Groove • P3 Progressive Break • P4 Return to Hook)"
    }

    @Synchronized
    fun toggleDrumStep(voiceIdx: Int, globalStep: Int): Boolean {
        if (voiceIdx !in 0..7 || globalStep !in 0 until TOTAL_STEPS) return false
        val next = !pattern[voiceIdx][globalStep]
        pattern[voiceIdx][globalStep] = next
        publishPatternSnapshot()
        return next
    }

    @Synchronized
    fun setStepCutoff(globalStep: Int, norm: Float) {
        if (globalStep in 0 until TOTAL_STEPS) {
            val clamped = norm.coerceIn(0.05f, 1.0f)
            stepCutoffNorm[globalStep] = clamped
            liveCutoffHz = stepCutoffHz(clamped)
            publishPatternSnapshot()
        }
    }

    @Synchronized
    fun updateBpm(newBpm: Int): Int {
        val clamped = newBpm.coerceIn(60, 200)
        bpm = clamped
        publishPatternSnapshot()
        SenviaGmWavetableSequencer.notifyPatternOrTransportEdited()
        return clamped
    }

    fun cycleSwingPercent(): Int {
        val next = when (swingPercent) {
            50 -> 54
            54 -> 58
            58 -> 62
            62 -> 66
            else -> 50
        }
        swingPercent = next
        return next
    }


    @Synchronized
    fun applyEuclideanDrumPattern(voice: Int, pulses: Int, steps: Int = STEPS_PER_PAGE) {
        ensureAllSongBanksSeeded()
        val v = voice.coerceIn(0, 7)
        val n = steps.coerceIn(1, STEPS_PER_PAGE)
        val k = pulses.coerceIn(0, n)
        val pageOff = activePage.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE
        for (s in 0 until STEPS_PER_PAGE) {
            val g = pageOff + s
            val hit = (s < n) && (k > 0) && (((s * k) % n) < k)
            pattern[v][g] = hit
            patternVelocity[v][g] = if ((s % 4) == 0) 0.92f else 0.78f
        }
        saveWorkingBuffersToBank(activeSongBank)
        publishPatternSnapshot()
    }

    @Synchronized
    fun setCutoffLaneActive(enabled: Boolean) {
        cutoffLaneEnabled = enabled
        publishPatternSnapshot()
    }


    @Synchronized
    fun clearTrackAllPages(voiceIdx: Int) {
        ensureAllSongBanksSeeded()
        if (voiceIdx == TRACK_SYNTH_MELODY) {
            val l = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
            for (s in 0 until TOTAL_STEPS) {
                synthLayerNotes[l][s] = -1
                synthLayerStepGates[l][s] = 1
                if (l == 0) stepCutoffNorm[s] = DEFAULT_STEP_CUTOFF_ROW[s % STEPS_PER_PAGE]
            }
            for (b in 0 until MAX_SONG_BANKS) {
                for (s in 0 until TOTAL_STEPS) {
                    bankSynthLayerNotes[b][l][s] = -1
                    bankSynthLayerStepGates[b][l][s] = 1
                    if (l == 0) {
                        bankSynthNotes[b][s] = -1
                        bankStepCutoffs[b][s] = DEFAULT_STEP_CUTOFF_ROW[s % STEPS_PER_PAGE]
                    }
                }
            }
            synthLayerLastSeqNote[l] = -1
            liveSequencerMidiNote = -1
            seqNoteGateSamples = 0
        } else if (voiceIdx in 0..7) {
            for (s in 0 until TOTAL_STEPS) {
                pattern[voiceIdx][s] = false
                patternVelocity[voiceIdx][s] = 0.90f
            }
            for (b in 0 until MAX_SONG_BANKS) {
                for (s in 0 until TOTAL_STEPS) {
                    bankPatterns[b][voiceIdx][s] = false
                    bankVelocities[b][voiceIdx][s] = 0.90f
                }
            }
            drumEnv[voiceIdx] = 0f
        }
        saveWorkingBuffersToBank(activeSongBank)
        publishPatternSnapshot()
    }

    @Synchronized
    fun clearAllTracksAllPages(clearDrums: Boolean = true, clearMelody: Boolean = true) {
        ensureAllSongBanksSeeded()
        if (clearDrums) {
            for (v in 0 until 8) {
                for (s in 0 until TOTAL_STEPS) {
                    pattern[v][s] = false
                    patternVelocity[v][s] = 0.90f
                }
                drumEnv[v] = 0f
            }
            for (b in 0 until MAX_SONG_BANKS) {
                for (v in 0 until 8) {
                    for (s in 0 until TOTAL_STEPS) {
                        bankPatterns[b][v][s] = false
                        bankVelocities[b][v][s] = 0.90f
                    }
                }
            }
        }
        if (clearMelody) {
            for (s in 0 until TOTAL_STEPS) {
                for (l in 0 until SYNTH_VOICE_COUNT) {
                    synthLayerNotes[l][s] = -1
                    synthLayerStepGates[l][s] = 1
                }
                stepCutoffNorm[s] = DEFAULT_STEP_CUTOFF_ROW[s % STEPS_PER_PAGE]
            }
            for (b in 0 until MAX_SONG_BANKS) {
                for (s in 0 until TOTAL_STEPS) {
                    bankSynthNotes[b][s] = -1
                    for (l in 0 until SYNTH_VOICE_COUNT) {
                        bankSynthLayerNotes[b][l][s] = -1
                        bankSynthLayerStepGates[b][l][s] = 1
                    }
                    bankStepCutoffs[b][s] = DEFAULT_STEP_CUTOFF_ROW[s % STEPS_PER_PAGE]
                }
            }
            for (l in 0 until SYNTH_VOICE_COUNT) synthLayerLastSeqNote[l] = -1
            liveSequencerMidiNote = -1
            seqNoteGateSamples = 0
        }
        saveWorkingBuffersToBank(activeSongBank)
        publishPatternSnapshot()
    }



    @Synchronized
    fun selectInstrument(preset: InstrumentPreset) {
        activeInstrument = preset
        val l = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        val pg = activePage.coerceIn(0, NUM_PAGES - 1)
        pageLayerInstruments[l][pg] = preset
        publishPatternSnapshot()
        sendMidiProgramChange(preset.gmProgram)
        publishBus()
    }

    @Synchronized
    fun selectPage(pageIdx: Int, context: Context? = null) {
        val clamped = pageIdx.coerceIn(0, NUM_PAGES - 1)
        activePage = clamped
        val l = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        activeInstrument = pageLayerInstruments[l][clamped]
        publishPatternSnapshot()
        sendMidiProgramChange(activeInstrument.gmProgram)
        autoFrameOctaveForPage(clamped, context)
        publishBus()
    }


    @Synchronized
    fun selectDrumKit(kit: DrumKitPreset) {
        activeDrumKit = kit
        publishPatternSnapshot()
        publishBus()
    }


    @Synchronized
    fun seedSimpleClapBassStarterSong() {
        bpm = 104
        swingPercent = 50
        activeDrumKit = DrumKitPreset.KIT_808
        arpMode = DEFAULT_ARP_MODE
        cutoffLaneEnabled = false
        sidechainAmount = 0.14f
        delayAmount = 0.03f
        phaserAmount = 0.0f
        flangerAmount = 0.0f
        driveAmount = 0.0f
        compressorAmount = 0.52f
        reverbAmount = 0.06f
        chainAll4Pages = false
        loopMode = MidiLoopMode.LOOP_PAGE
        activePage = 0
        activeSongBank = 0
        songLengthBars = 4
        loadedPatternName = "Simple 1-2 Clap & Bass Riff"

        for (v in 0 until 8) {
            pattern[v].fill(false)
            patternVelocity[v].fill(0.90f)
        }
        for (l in 0 until SYNTH_VOICE_COUNT) {
            synthLayerNotes[l].fill(-1)
            synthLayerStepGates[l].fill(1)
            synthLayerMuted[l] = false
        }
        synthLayerVolume[0] = 0.68f
        synthLayerVolume[1] = 0.66f
        synthLayerVolume[2] = 0.64f
        synthLayerVoicing[0] = SynthChordVoicing.MONO
        synthLayerVoicing[1] = SynthChordVoicing.MONO
        synthLayerVoicing[2] = SynthChordVoicing.MONO

        for (p in 0 until NUM_PAGES) {
            pageLayerInstruments[0][p] = InstrumentPreset.MOOG_LADDER_BASS
            pageLayerInstruments[1][p] = InstrumentPreset.TINE_EPIANO
            pageLayerInstruments[2][p] = InstrumentPreset.PLUCK_HARP
        }

        // Simple 1, 2 Drum & Clap (Kick on 1 & 3, Clap on 2 & 4)
        pattern[0][0] = true; patternVelocity[0][0] = 0.92f
        pattern[0][8] = true; patternVelocity[0][8] = 0.88f
        pattern[4][4] = true; patternVelocity[4][4] = 0.84f
        pattern[4][12] = true; patternVelocity[4][12] = 0.84f

        // Short punchy C Major bass riff with held counts (C2 x3, D2 x1, E2 x2, C2 x2, G1 x1, A1 x2)
        synthLayerNotes[0][0] = 36; synthLayerStepGates[0][0] = 3
        synthLayerNotes[0][3] = 38; synthLayerStepGates[0][3] = 1
        synthLayerNotes[0][4] = 40; synthLayerStepGates[0][4] = 2
        synthLayerNotes[0][8] = 36; synthLayerStepGates[0][8] = 2
        synthLayerNotes[0][11] = 31; synthLayerStepGates[0][11] = 1
        synthLayerNotes[0][12] = 33; synthLayerStepGates[0][12] = 2

        activeSynthLayer = 0
        activeInstrument = pageLayerInstruments[0][0]
        rootMidiNote = 36
        keyboardOctave = 2
        if (banksInitialized) {
            saveWorkingBuffersToBank(0)
        }
        publishPatternSnapshot()
        publishBus()
    }

    @Synchronized
    fun seedDeepHouseStarterSong() {
        bpm = 122
        swingPercent = 54
        activeDrumKit = DrumKitPreset.KIT_909
        arpMode = ArpMode.OFF
        cutoffLaneEnabled = true
        sidechainAmount = 0.14f
        delayAmount = 0.03f
        phaserAmount = 0.0f
        flangerAmount = 0.0f
        driveAmount = 0.0f
        compressorAmount = 0.52f
        reverbAmount = 0.06f
        chainAll4Pages = true
        loopMode = MidiLoopMode.LOOP_SONG
        activePage = 0
        activeSongBank = 0
        songLengthBars = 4
        loadedPatternName = "Deep House — Midnight Sanctuary"

        for (v in 0 until 8) {
            pattern[v].fill(false)
            patternVelocity[v].fill(0.90f)
        }
        for (l in 0 until SYNTH_VOICE_COUNT) {
            synthLayerNotes[l].fill(-1)
            synthLayerStepGates[l].fill(1)
            synthLayerMuted[l] = false
        }
        synthLayerVolume[0] = 0.68f
        synthLayerVolume[1] = 0.66f
        synthLayerVolume[2] = 0.64f
        synthLayerVoicing[0] = SynthChordVoicing.MONO
        synthLayerVoicing[1] = SynthChordVoicing.MIN7_STAB
        synthLayerVoicing[2] = SynthChordVoicing.MONO

        // Multi-voice per-page instruments: 3 concurrent voices on EVERY page!
        pageLayerInstruments[0][0] = InstrumentPreset.MOOG_LADDER_BASS
        pageLayerInstruments[0][1] = InstrumentPreset.MOOG_LADDER_BASS
        pageLayerInstruments[0][2] = InstrumentPreset.FM_ORGAN_BASS
        pageLayerInstruments[0][3] = InstrumentPreset.DEEP_SUB_BASS

        pageLayerInstruments[1][0] = InstrumentPreset.TINE_EPIANO
        pageLayerInstruments[1][1] = InstrumentPreset.TINE_EPIANO
        pageLayerInstruments[1][2] = InstrumentPreset.WARM_PAD
        pageLayerInstruments[1][3] = InstrumentPreset.TINE_EPIANO

        pageLayerInstruments[2][0] = InstrumentPreset.PLUCK_HARP
        pageLayerInstruments[2][1] = InstrumentPreset.PLUCK_HARP
        pageLayerInstruments[2][2] = InstrumentPreset.CRYSTAL_BELL
        pageLayerInstruments[2][3] = InstrumentPreset.WARM_PAD

        fun dHit(pg: Int, voice: Int, step: Int, vel: Float) {
            val g = pg * STEPS_PER_PAGE + (step and 15)
            pattern[voice][g] = true
            patternVelocity[voice][g] = vel.coerceIn(0.30f, 1.0f)
        }

        // Deep House 909 four-on-the-floor drums + swung hats + crisp claps + organic percussion
        for (p in 0 until NUM_PAGES) {
            for (s in intArrayOf(0, 4, 8, 12)) dHit(p, 0, s, 0.98f)
            if (p == 1) dHit(p, 0, 15, 0.62f)
            if (p == 3) { dHit(p, 0, 14, 0.76f); dHit(p, 1, 14, 0.56f); dHit(p, 1, 15, 0.72f) }

            for (s in intArrayOf(4, 12)) {
                dHit(p, 1, s, 0.62f)
                dHit(p, 4, s, 0.92f)
            }
            if (p == 1 || p == 3) dHit(p, 4, 15, 0.54f)

            for (s in intArrayOf(0, 3, 4, 7, 8, 11, 12, 15)) {
                val hv = when (s % 4) { 0 -> 0.58f; 3 -> 0.72f; else -> 0.45f }
                dHit(p, 2, s, hv)
            }
            for (s in intArrayOf(2, 6, 10, 14)) {
                dHit(p, 3, s, if (s == 14 && p == 3) 0.90f else 0.80f)
            }
            dHit(p, 5, 3, 0.56f); dHit(p, 5, 9, 0.52f)
            if (p >= 1) dHit(p, 5, 13, 0.58f)
            if (p == 1 || p == 3) {
                dHit(p, 6, 7, 0.72f); dHit(p, 6, 11, 0.76f)
            }
            for (s in intArrayOf(1, 5, 9, 13)) dHit(p, 7, s, 0.44f)
        }

        // Voice 1 (Layer 0): Rolling F-Minor Deep House Bassline (F2=41, Ab2=44, C3=48, Eb2=39, Db2=37)
        val deepBass64 = intArrayOf(
            41, -1, -1, 41, -1, -1, 44, -1, 48, -1, 39, -1, 41, -1, 44, -1,
            41, -1, -1, 41, -1, 44, 48, -1, 39, -1, 46, -1, 44, -1, 39, -1,
            37, -1, 49, -1, 37, -1, 39, -1, 41, -1, 53, -1, 41, -1, 44, -1,
            41, -1, -1, 53, -1, -1, 48, -1, 39, -1, 46, -1, 44, -1, 43, -1,
        )
        // Voice 2 (Layer 1): Syncopated Minor-7th House Chord Stabs
        val chordRoots64 = intArrayOf(
            53, -1, -1, 53, -1, -1, -1, 56, -1, -1, 51, -1, -1, -1, -1, 53,
            -1, -1, 53, -1, -1, -1, 58, -1, -1, -1, 56, -1, -1, 51, -1, -1,
            49, -1, -1, -1, -1, -1, 51, -1, 53, -1, -1, -1, -1, -1, 56, -1,
            53, -1, -1, 56, -1, -1, 51, -1, -1, -1, 55, -1, 53, -1, -1, -1,
        )
        // Voice 3 (Layer 2): Airy Sanctuary Lead & Glass Pluck Motif
        val leadMotif64 = intArrayOf(
            -1, -1, -1, -1, 68, -1, 72, -1, -1, -1, 75, -1, -1, 72, -1, -1,
            -1, -1, 77, -1, -1, 75, -1, 72, -1, -1, 70, -1, 68, -1, -1, -1,
            73, -1, -1, 77, -1, -1, 75, -1, 72, -1, -1, -1, -1, 75, 72, -1,
            72, -1, -1, -1, 75, -1, -1, -1, 79, -1, -1, -1, 77, -1, 75, -1,
        )
        val houseCutoffRow = floatArrayOf(
            0.34f, 0.38f, 0.56f, 0.64f, 0.44f, 0.48f, 0.72f, 0.78f,
            0.40f, 0.46f, 0.66f, 0.74f, 0.52f, 0.60f, 0.84f, 0.42f,
        )
        for (i in 0 until TOTAL_STEPS) {
            synthLayerNotes[0][i] = deepBass64[i]
            synthLayerNotes[1][i] = chordRoots64[i]
            synthLayerNotes[2][i] = leadMotif64[i]
            val barLift = (i / STEPS_PER_PAGE) * 0.04f
            stepCutoffNorm[i] = (houseCutoffRow[i % STEPS_PER_PAGE] + barLift).coerceIn(0.10f, 0.96f)
        }
        activeSynthLayer = 0
        activeInstrument = pageLayerInstruments[0][activePage.coerceIn(0, NUM_PAGES - 1)]
        rootMidiNote = 41
        keyboardOctave = 2
        if (banksInitialized) {
            saveWorkingBuffersToBank(activeSongBank)
        }
        publishPatternSnapshot()
        publishBus()
    }

    fun stepCutoffHz(norm: Float): Float =
        MIN_CUTOFF_HZ + norm.coerceIn(0.05f, 1.0f) * CUTOFF_SPAN_HZ


    fun advanceFifthsRootOffset(): Int {
        arpFifthsOffset = (arpFifthsOffset + 1) % CIRCLE_OF_FIFTHS.size
        arpFifthsIndex = arpFifthsOffset
        return CIRCLE_OF_FIFTHS[arpFifthsOffset]
    }

    fun currentFifthsRootNote(): Int {
        val base = baseMidiNoteForOctave()
        return (base + CIRCLE_OF_FIFTHS[arpFifthsIndex.mod(CIRCLE_OF_FIFTHS.size)]).coerceIn(24, 96)
    }

    @Synchronized
    fun extendAvLoopThroughSong(): String {
        val srcPage = activePage.coerceIn(0, NUM_PAGES - 1)
        val sOff = srcPage * STEPS_PER_PAGE
        val layer = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        val hasMelNotes = (0 until STEPS_PER_PAGE).any { synthLayerNotes[layer][sOff + it] in 12..108 }
        if (!hasMelNotes) {
            val effMode = if (arpMode == ArpMode.OFF) DEFAULT_ARP_MODE else arpMode
            val intervals = effMode.intervals
            val base = rootMidiNote.coerceIn(36, 76)
            var cursor = 0
            for (st in 0 until STEPS_PER_PAGE) {
                if (DEFAULT_ARP_GATE_ROW[st] != 0) {
                    val semi = resolveDirectionalArpInterval(intervals, cursor, arpDirection)
                    synthLayerNotes[layer][sOff + st] = (base + semi).coerceIn(24, 102)
                    synthLayerStepGates[layer][sOff + st] = 1
                    cursor++
                }
            }
            pageLayerInstruments[layer][srcPage] = activeInstrument
        }
        val msg = extendPageToProgressiveSong(srcPage)
        val totalBanks = activeBankCountForSong().coerceIn(1, MAX_SONG_BANKS)
        val curBank = activeSongBank.coerceIn(0, MAX_SONG_BANKS - 1)
        saveWorkingBuffersToBank(curBank)
        for (b in 0 until totalBanks) {
            if (b == curBank) continue
            val cutoffLift = ((b % 4) * 0.05f)
            for (v in 0 until 8) {
                System.arraycopy(bankPatterns[curBank][v], 0, bankPatterns[b][v], 0, TOTAL_STEPS)
                System.arraycopy(bankVelocities[curBank][v], 0, bankVelocities[b][v], 0, TOTAL_STEPS)
            }
            for (l in 0 until SYNTH_VOICE_COUNT) {
                System.arraycopy(bankSynthLayerNotes[curBank][l], 0, bankSynthLayerNotes[b][l], 0, TOTAL_STEPS)
                System.arraycopy(bankSynthLayerStepGates[curBank][l], 0, bankSynthLayerStepGates[b][l], 0, TOTAL_STEPS)
                for (p in 0 until NUM_PAGES) {
                    bankPageLayerInstruments[b][l][p] = bankPageLayerInstruments[curBank][l][p]
                }
            }
            System.arraycopy(bankSynthNotes[curBank], 0, bankSynthNotes[b], 0, TOTAL_STEPS)
            for (p in 0 until NUM_PAGES) bankPageInstruments[b][p] = bankPageInstruments[curBank][p]
            for (st in 0 until TOTAL_STEPS) {
                bankStepCutoffs[b][st] = (bankStepCutoffs[curBank][st] + cutoffLift).coerceIn(0.12f, 0.98f)
            }
        }
        chainAll4Pages = true
        loopMode = MidiLoopMode.LOOP_SONG
        publishPatternSnapshot()
        return "$msg • Extended across $totalBanks bank(s) ($songLengthBars bars)"
    }


    @Synchronized
    fun bakeCircleOfFifthsTo4Pages() {
        val mode = if (arpMode == ArpMode.OFF) DEFAULT_ARP_MODE else arpMode
        val intervals = mode.intervals
        val base = baseMidiNoteForOctave()
        val curLayer = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        val layerBuf = synthLayerNotes[curLayer]
        val gateBuf = synthLayerStepGates[curLayer]
        var chordIdx = 0
        for (p in 0 until NUM_PAGES) {
            val root = if (mode.walksCircleOfFifths) {
                base + CIRCLE_OF_FIFTHS[(p + arpFifthsOffset) % CIRCLE_OF_FIFTHS.size]
            } else {
                base + avRootKeySemitone
            }
            val pOff = p * STEPS_PER_PAGE
            for (s in 0 until STEPS_PER_PAGE) {
                val g = pOff + s
                stepCutoffNorm[g] = DEFAULT_STEP_CUTOFF_ROW[s]
                gateBuf[g] = 1
                if (DEFAULT_ARP_GATE_ROW[s] != 0) {
                    val semi = resolveDirectionalArpInterval(intervals, chordIdx, arpDirection)
                    layerBuf[g] = (root + semi).coerceIn(24, 102)
                    chordIdx++
                } else {
                    layerBuf[g] = -1
                }
            }
        }
        publishPatternSnapshot()
    }

    @Synchronized
    fun applyCutoffPresetShape(page: Int, shape: String) {
        val pOff = page.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE
        for (s in 0 until STEPS_PER_PAGE) {
            stepCutoffNorm[pOff + s] = when (shape) {
                "WAVE" -> DEFAULT_STEP_CUTOFF_ROW[s]
                "RAMP" -> (0.12f + (s.toFloat() / (STEPS_PER_PAGE - 1).toFloat()) * 0.88f).coerceIn(0.05f, 1.0f)
                "DROP" -> (1.0f - (s.toFloat() / (STEPS_PER_PAGE - 1).toFloat()) * 0.88f).coerceIn(0.05f, 1.0f)
                else -> 0.65f
            }
        }
        publishPatternSnapshot()
    }



    fun midiNoteName(note: Int): String {
        if (note < 0) return "--"
        val oct = (note / 12) - 1
        return "${NOTE_NAMES[note.mod(12)]}$oct"
    }

    fun baseMidiNoteForOctave(oct: Int = keyboardOctave): Int =
        ((oct.coerceIn(1, 6) + 1) * 12)

    fun shiftOctave(delta: Int): Int {
        keyboardOctave = (keyboardOctave + delta).coerceIn(1, 6)
        commitCurrentSongState(immediate = false)
        return keyboardOctave
    }

    @Volatile internal var cachedAppContext: Context? = null


    fun midiPatternDir(context: Context? = null): File {
        val ctx = context?.applicationContext ?: cachedAppContext
        if (ctx != null && cachedAppContext == null) {
            cachedAppContext = ctx
        }
        val sharedBase = File(Environment.getExternalStorageDirectory(), "Senvia/Media/Audio/Midi")
        if (isDirectoryActuallyWritable(sharedBase)) {
            return sharedBase
        }
        if (ctx != null) {
            val extScoped = ctx.getExternalFilesDir("Midi")
            if (extScoped != null && isDirectoryActuallyWritable(extScoped)) {
                return extScoped
            }
            val internalDir = File(ctx.filesDir, "midi_patterns")
            runCatching { internalDir.mkdirs() }
            return internalDir
        }
        runCatching { sharedBase.mkdirs() }
        return sharedBase
    }

    fun listSavedMidFiles(context: Context? = null): List<File> {
        val ctx = context?.applicationContext ?: cachedAppContext
        if (ctx != null) {
            cachedAppContext = ctx
            ensureDemoPresetsSeeded(ctx)
        }
        val dirs = ArrayList<File>()
        dirs.add(midiPatternDir(ctx))
        if (ctx != null) {
            ctx.getExternalFilesDir("Midi")?.let { dirs.add(it) }
            dirs.add(File(ctx.filesDir, "midi_patterns"))
        }
        dirs.add(File(Environment.getExternalStorageDirectory(), "Senvia/Media/Audio/Midi"))
        dirs.add(File(Environment.getExternalStorageDirectory(), "Senvia/Media/Audio"))
        dirs.add(File(Environment.getExternalStorageDirectory(), "Music"))
        dirs.add(File(Environment.getExternalStorageDirectory(), "Download"))
        val out = ArrayList<File>()
        for (d in dirs.distinctBy { it.absolutePath }) {
            if (!d.isDirectory) continue
            runCatching {
                d.listFiles()?.forEach { f ->
                    val low = f.name.lowercase(Locale.US)
                    if (f.isFile && f.length() >= 18L && (low.endsWith(".mid") || low.endsWith(".midi"))) {
                        out.add(f)
                    }
                }
            }
        }
        return out.distinctBy { it.name.lowercase(Locale.US) }.sortedBy { it.name.lowercase(Locale.US) }
    }


    fun ensureStarted(context: Context) {
        val appCtx = context.applicationContext ?: context
        cachedAppContext = appCtx
        ensureDemoPresetsSeeded(context)
        restoreRetainedCurrentSongIfNeeded(context)
        SenviaGmWavetableSequencer.restorePrefsIfNeeded(appCtx)
        SenviaInstrumentPackManager.ensureDefaultStudioPackAsync(appCtx)
        val mgr = context.applicationContext.getSystemService(Context.MIDI_SERVICE) as? MidiManager
        if (mgr != null && openDevice == null) {
            val midiCandidates = if (Build.VERSION.SDK_INT >= 33) {
                mgr.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM)
            } else {
                @Suppress("DEPRECATION")
                mgr.devices.toList()
            }
            val target = midiCandidates.firstOrNull { it.inputPortCount > 0 }
            if (target != null) {
                mgr.openDevice(target, { dev ->
                    openDevice = dev
                    midiPort = dev?.openInputPort(0)
                    sendMidiProgramChange(activeInstrument.gmProgram)
                }, uiHandler)
            }
        }
        if (!running.compareAndSet(false, true)) return
        renderThread = Thread({ audioLoop() }, "senvia-midi-dsp").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }


    @Synchronized
    fun noteOnKeyboardPoly(midiNote: Int) {
        ensureRenderThreadRunning()
        val clamped = midiNote.coerceIn(12, 108)
        heldKeyboardBaseNote = clamped
        rootMidiNote = clamped
        activeKeyboardMidiNote = clamped
        keyboardGate = true
        arpChordCursor = 0

        val curStepNow = currentStep.get().coerceIn(0, TOTAL_STEPS - 1)
        val recTargetStep = if (seqPlaying && liveRecordScope != LiveRecordScope.OFF) {
            if (liveRecordScope == LiveRecordScope.REC_ONE_PAGE) {
                activePage.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE + (curStepNow % STEPS_PER_PAGE)
            } else {
                curStepNow
            }
        } else -1

        // Allocate or reuse a polyphonic voice slot (stealing the oldest held voice cleanly if all 4 are active)
        val slot = polyKeyVoices.firstOrNull { it.activeMidiNote == clamped && it.held }
            ?: polyKeyVoices.firstOrNull { !it.held && it.dsp.lastOutLevel < 0.01f }
            ?: polyKeyVoices.filter { !it.held }.minByOrNull { it.activatedOrder }
            ?: polyKeyVoices.minByOrNull { it.activatedOrder }
            ?: polyKeyVoices[0]

        if (slot.held && slot.activeMidiNote in 0..127 && slot.activeMidiNote != clamped) {
            if (slot.holdRecordStartStep in 0 until TOTAL_STEPS && liveRecordScope != LiveRecordScope.OFF) {
                val base16thSamples = (SAMPLE_RATE * 60.0) / (bpm.coerceIn(55, 210) * 4.0)
                val stepsHeld = (slot.heldSamplesCount / base16thSamples).roundToInt().coerceIn(1, STEPS_PER_PAGE)
                synthLayerStepGates[slot.holdRecordLayer][slot.holdRecordStartStep] = stepsHeld
            }
            sendMidi(0x80 + slot.holdRecordLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1), slot.activeMidiNote, 0)
        }

        val curLayer = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
        slot.activeMidiNote = clamped
        slot.held = true
        slot.activatedOrder = ++polyOrderCounter
        slot.trigPending = true
        slot.holdRecordStartStep = recTargetStep
        slot.holdRecordLayer = curLayer
        slot.heldSamplesCount = 0

        voiceTriggerPending.set(true)
        if (!keyboardArpEnabled || arpMode == ArpMode.OFF) {
            sendMidi(0x90 + curLayer, clamped, 112)
        }
        if (recTargetStep >= 0 && (!keyboardArpEnabled || arpMode == ArpMode.OFF)) {
            synthLayerNotes[curLayer][recTargetStep] = clamped
            synthLayerStepGates[curLayer][recTargetStep] = 1
            saveWorkingBuffersToBank(activeSongBank)
            publishPatternSnapshot()
        }
        wakeMidiDspThreadNow()
        publishBus()
    }

    @Synchronized
    fun noteOffKeyboardPoly(midiNote: Int) {
        if (midiNote < 0) {
            releaseAllKeyboardPolyNotes()
            return
        }
        val clamped = midiNote.coerceIn(12, 108)
        for (pv in polyKeyVoices) {
            if (pv.activeMidiNote == clamped && pv.held) {
                pv.held = false
                if (pv.holdRecordStartStep in 0 until TOTAL_STEPS && liveRecordScope != LiveRecordScope.OFF) {
                    val base16thSamples = (SAMPLE_RATE * 60.0) / (bpm.coerceIn(55, 210) * 4.0)
                    val stepsHeld = (pv.heldSamplesCount / base16thSamples).roundToInt().coerceIn(1, STEPS_PER_PAGE)
                    synthLayerStepGates[pv.holdRecordLayer][pv.holdRecordStartStep] = stepsHeld
                    saveWorkingBuffersToBank(activeSongBank)
                    publishPatternSnapshot()
                }
                pv.holdRecordStartStep = -1
                if (!keyboardArpEnabled || arpMode == ArpMode.OFF) {
                    sendMidi(0x80 + pv.holdRecordLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1), clamped, 0)
                }
            }
        }
        val stillHeld = polyKeyVoices.filter { it.held }.maxByOrNull { it.activatedOrder }
        keyboardGate = (stillHeld != null)
        activeKeyboardMidiNote = stillHeld?.activeMidiNote ?: -1
        if (stillHeld != null) {
            heldKeyboardBaseNote = stillHeld.activeMidiNote
        }
        publishBus()
    }

    @Synchronized
    fun releaseAllKeyboardPolyNotes() {
        for (pv in polyKeyVoices) {
            if (pv.held) {
                pv.held = false
                pv.holdRecordStartStep = -1
                if (pv.activeMidiNote >= 0 && (!keyboardArpEnabled || arpMode == ArpMode.OFF)) {
                    sendMidi(0x80 + pv.holdRecordLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1), pv.activeMidiNote, 0)
                }
            }
        }
        keyboardGate = false
        activeKeyboardMidiNote = -1
        publishBus()
    }

    fun setPadTouch(active: Boolean, nx: Float, ny: Float) {
        if (active) ensureRenderThreadRunning()
        formantX = nx.coerceIn(0f, 1f)
        formantY = ny.coerceIn(0f, 1f)
        val wasActive = padGate
        padGate = active
        if (active && !wasActive) {
            voiceTriggerPending.set(true)
            sendMidi(0x90, rootMidiNote, 108)
            wakeMidiDspThreadNow()
        }
        if (!active && wasActive) sendMidi(0x80, rootMidiNote, 0)
        if (active && !formantBypass) {
            sendMidi(0xB0, 74, (formantX * 127f).roundToInt())
            sendMidi(0xB0, 71, (formantY * 127f).roundToInt())
        }
        publishBus()
    }

    fun toggleSequencer(): Boolean {
        ensureRenderThreadRunning()
        seqPlaying = !seqPlaying
        if (seqPlaying) {
            if (!SenviaMasterBeatClock.avBeatSyncEnabled) {
                avGenerativeArpPlaying = false
            }
            if (!SenviaAudioPlayer.internalSmfFallbackActive && SenviaAudioPlayer.state.playing) {
                SenviaAudioPlayer.stop()
            }
            wakeMidiDspThreadNow()
            SenviaGmWavetableSequencer.syncSequencerPlayback(seekToActiveBank = true)
        } else {
            seqNoteGateSamples = 0
            liveSequencerMidiNote = -1
            SenviaGmWavetableSequencer.stopGmPlayerOnly()
        }
        publishBus()
        return seqPlaying
    }

    fun startPlayback() {
        ensureRenderThreadRunning()
        if (!SenviaMasterBeatClock.avBeatSyncEnabled) {
            avGenerativeArpPlaying = false
        }
        if (!SenviaAudioPlayer.internalSmfFallbackActive && SenviaAudioPlayer.state.playing) {
            SenviaAudioPlayer.stop()
        }
        seqPlaying = true
        wakeMidiDspThreadNow()
        commitCurrentSongState(immediate = false)
        SenviaGmWavetableSequencer.syncSequencerPlayback(seekToActiveBank = true)
        publishBus()
    }

    fun hasActiveSoundOrHold(): Boolean =
        avGenerativeArpPlaying || seqPlaying || padGate || keyboardGate || isStutterOrFreezeActive() ||
                polyKeyVoices.any { it.held || it.dsp.lastOutLevel > 0.015f }

    @Synchronized
    fun stopAllAvSynthAndVoices() {
        stopSequencerAndPad()
    }

    @Synchronized
    fun stopSequencerAndPad() {
        if (padGate) {
            sendMidi(0x80, rootMidiNote, 0)
        }
        releaseAllKeyboardPolyNotes()
        avGenerativeArpPlaying = false
        seqPlaying = false
        padGate = false
        keyboardGate = false
        activeKeyboardMidiNote = -1
        liveSequencerMidiNote = -1
        seqNoteGateSamples = 0
        stutterFreezeLocked = false
        stutterSweepEnabled = false
        stutterDivision = 0
        testToneRemainingSamples = 0
        dspFlushRequested = true
        SenviaGmWavetableSequencer.stopGmPlayerOnly()
        publishBus()
    }

    /**
     * Explicit engine teardown (Section 3): stops sequencer/gates, terminates the audio render thread,
     * closes any opened Android MidiInputPort / MidiDevice, and clears UI step listeners.
     */
    fun shutdown() {
        stopSequencerAndPad()
        stepListeners.clear()
        if (running.compareAndSet(true, false)) {
            val t = renderThread
            renderThread = null
            if (t != null && t !== Thread.currentThread()) {
                runCatching { t.join(500L) }
            }
        }
        val port = midiPort
        midiPort = null
        runCatching { port?.close() }
        val dev = openDevice
        openDevice = null
        runCatching { dev?.close() }
    }

    @Synchronized
    fun copyPageToPage(srcPage: Int, dstPage: Int) {
        if (srcPage !in 0 until NUM_PAGES || dstPage !in 0 until NUM_PAGES || srcPage == dstPage) return
        val sOff = srcPage * STEPS_PER_PAGE
        val dOff = dstPage * STEPS_PER_PAGE
        for (st in 0 until STEPS_PER_PAGE) {
            for (v in 0 until 8) {
                pattern[v][dOff + st] = pattern[v][sOff + st]
                patternVelocity[v][dOff + st] = patternVelocity[v][sOff + st]
            }
            for (l in 0 until SYNTH_VOICE_COUNT) {
                synthLayerNotes[l][dOff + st] = synthLayerNotes[l][sOff + st]
                synthLayerStepGates[l][dOff + st] = synthLayerStepGates[l][sOff + st]
            }
            stepCutoffNorm[dOff + st] = stepCutoffNorm[sOff + st]
        }
        for (l in 0 until SYNTH_VOICE_COUNT) {
            pageLayerInstruments[l][dstPage] = pageLayerInstruments[l][srcPage]
        }
        saveWorkingBuffersToBank(activeSongBank)
        publishPatternSnapshot()
    }

    fun triggerDrumVoice(voiceIdx: Int, vel01: Float, userTriggered: Boolean) {
        ensureRenderThreadRunning()
        if (voiceIdx !in 0..7) return
        val v = vel01.coerceIn(0.2f, 1.0f)
        drumVel[voiceIdx] = v
        drumEnv[voiceIdx] = 1.0f
        drumPitchEnv[voiceIdx] = 1.0f
        if (voiceIdx == 2) drumEnv[3] = 0f
        if (SenviaInstrumentPackManager.hasActiveSamplePack()) {
            SenviaInstrumentPackManager.triggerSampledDrumVoice(voiceIdx, v, activeDrumKit)
        }
        if (userTriggered) wakeMidiDspThreadNow()
        sendMidi(0x99, gmDrumNotes[voiceIdx], (v * 127f).roundToInt())
        if (userTriggered) {
            EngineEarActiveBus.setMidiState(true, "${activeDrumKit.shortTitle} + ${activeInstrument.shortTitle} ($bpm BPM)")
        }
    }

    /**
     * Saves pure Standard MIDI Pattern (.mid, Format 0 MThd + MTrk) via SenviaMidiCodec,
     * including General MIDI Program Change (`0xC0 <gmProgram>`), `PINST:` per-page instruments,
     * Channel 1 synth notes, CC74 cutoff modulation, and Channel 10 GM drums across all 4 pages.
     */
    fun saveMidPattern(context: Context, customBaseName: String? = null, speakTts: Boolean = true): File? = runCatching {
        val dir = midiPatternDir(context)
        val stem = customBaseName?.trim()
            ?.replace(Regex("[^A-Za-z0-9_.-]"), "_")
            ?.removeSuffix(".mid")
            ?.ifEmpty { null }
            ?: "senvia_4p_${System.currentTimeMillis() / 1000L}"
        val out = File(dir, "$stem.mid")
        val tmp = File(dir, "$stem.mid.tmp")
        if (banksInitialized) saveWorkingBuffersToBank(activeSongBank)
        val bankCnt = if (banksInitialized) activeBankCountForSong() else 1
        val encodedBytes = if (bankCnt > 1) {
            SenviaMidiCodec.encodeMultiBank((0 until bankCnt).map { captureBankSnapshot(it) })
        } else {
            SenviaMidiCodec.encode(publishPatternSnapshot())
        }
        FileOutputStream(tmp).use { fos ->
            fos.write(encodedBytes)
            fos.fd.sync()
        }
        val persisted = if (tmp.renameTo(out)) {
            out.isFile && out.length() == encodedBytes.size.toLong()
        } else {
            FileOutputStream(out).use { fos ->
                fos.write(encodedBytes)
                fos.fd.sync()
            }
            tmp.delete()
            out.isFile && out.length() == encodedBytes.size.toLong()
        }
        if (!persisted) return@runCatching null
        loadedPatternName = out.name
        if (speakTts) {
            SenviaSystemTts.speak(context, "Saved MIDI pattern ${out.name}", urgentFlush = false)
        }
        out
    }.getOrNull()


    fun loadMidPatternFile(context: Context, file: File, startPlay: Boolean): Boolean = runCatching {
        val decoded = SenviaMidiCodec.decode(file.readBytes()) ?: return false
        activeSongBank = 0
        songLengthBars = 4
        applyPatternSnapshot(decoded)
        val firstPlayableNote = decoded.synthLayerNotes.asSequence().flatMap { it.asSequence() }.firstOrNull { it in 12..108 }
            ?: decoded.synthNotes.firstOrNull { it in 12..108 }
        if (firstPlayableNote != null) {
            rootMidiNote = firstPlayableNote
        }
        loadedPatternName = file.name
        activePage = 0
        activeInstrument = pageLayerInstruments[activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)][0]
        saveWorkingBuffersToBank(0)
        publishPatternSnapshot()
        autoFrameOctaveForPage(0, context)
        chainAll4Pages = true
        ensureStarted(context)
        sendMidiProgramChange(activeInstrument.gmProgram)
        if (startPlay) {
            avGenerativeArpPlaying = false
            if (!SenviaAudioPlayer.internalSmfFallbackActive && SenviaAudioPlayer.state.playing) {
                SenviaAudioPlayer.stop()
            }
            seqPlaying = true
            publishBus()
        }
        true
    }.getOrDefault(false)

    fun loadAndPlayDecodedSnapshot(decoded: MidiPatternSnapshot, trackName: String, context: Context?, autoStart: Boolean): Boolean = runCatching {
        activeSongBank = 0
        songLengthBars = 4
        applyPatternSnapshot(decoded)
        val firstPlayableNote = decoded.synthLayerNotes.asSequence().flatMap { it.asSequence() }.firstOrNull { it in 12..108 }
            ?: decoded.synthNotes.firstOrNull { it in 12..108 }
        if (firstPlayableNote != null) {
            rootMidiNote = firstPlayableNote
        }
        loadedPatternName = trackName
        activePage = 0
        activeInstrument = pageLayerInstruments[activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)][0]
        saveWorkingBuffersToBank(0)
        publishPatternSnapshot()
        if (context != null) {
            autoFrameOctaveForPage(0, context)
            ensureStarted(context)
        } else {
            ensureRenderThreadRunning()
        }
        chainAll4Pages = true
        sendMidiProgramChange(activeInstrument.gmProgram)
        if (autoStart) {
            startPlayback()
        }
        true
    }.getOrDefault(false)







    internal val polyKeyVoices = Array(4) { LivePolyKeyVoice() }
    private var polyOrderCounter: Long = 0L


















    // === BEGIN SENVIA_PATCH_176_CUMULATIVE_ENGINE_HOOKS ===
    internal val patchMaxLanes = 16
    internal val activeLanePitchSpan = IntArray(patchMaxLanes) { -1 }
    internal val remainingLaneGateSteps = IntArray(patchMaxLanes) { 0 }
    internal val calibratedLaneEqs = Array(patchMaxLanes) { LaneThreeBandEq(SAMPLE_RATE.toFloat()) }
    internal val calibratedLaneFxSend = FloatArray(patchMaxLanes) { EngineEarEqTaper.sliderToFxSend(0.35f) }
    internal val leadArticulationSteps = IntArray(128 * 16)

    val spectrumBridge = SystemWideSpectrumBridge(SAMPLE_RATE)
    val soundMatcher = ReferenceSoundMatcher(SAMPLE_RATE)

    @Volatile
    var latestMatchedSoundLabel: String = "---"
        internal set

    @Volatile
    var latestMatchedConfidence: Float = 0f
        internal set

    var activeStudioGenre: StudioGenrePreset = StudioGenrePreset.DEEP_HOUSE
        internal set
    var activeKeySemitone: Int = 0
        internal set








    // === END SENVIA_PATCH_176_CUMULATIVE_ENGINE_HOOKS ===


    // === BEGIN SENVIA_PATCH_176_SENTIA_ENGINE_MEMBER ===
    @Volatile
    internal var sentiaBridgeInstance: SentiaCognitiveCoreBridge? = null

    fun getOrInitSentiaBridge(baseDir: File): SentiaCognitiveCoreBridge {
        var inst = sentiaBridgeInstance
        if (inst == null) {
            synchronized(this) {
                inst = sentiaBridgeInstance
                if (inst == null) {
                    inst = SentiaCognitiveCoreBridge(baseDir, soundMatcher)
                    sentiaBridgeInstance = inst
                }
            }
        }
        return inst!!
    }
    val sentiaMind: SentiaSituationalMind get() = SentiaMindSharedBus.mind


    // === END SENVIA_PATCH_176_SENTIA_ENGINE_MEMBER ===

}
