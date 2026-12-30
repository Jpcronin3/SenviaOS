package com.senvia.workspace.audio

import java.util.Locale
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure-Kotlin standalone engine for the Generative AV Cymatic Synth instrument.
 *
 * Manages 4-pointer multi-touch transducer poles, 4 expressive play modes (Poly Pad,
 * continuous fretless Ribbon Glide, Cymatic Arp, Nodal Strum), 6 curated patches, an
 * independent instrument voice/voicing pair (without clobbering MIDI Studio tracks),
 * continuous tri-harmonic + 5th/sub-octave Ribbon/Theremin synthesis, and a dedicated
 * Y-axis resonant 2-pole SVF filter.
 */
object SenviaAvCymaticInstrumentEngine {

    enum class AvPlayMode(val id: String, val shortLabel: String, val description: String) {
        POLY_PAD("poly", "🎹 Poly Pad", "4-finger polyphonic scale pad & multi-pole wave interference"),
        RIBBON_GLIDE("ribbon", "🎻 Ribbon Glide", "Continuous fretless theremin glide + 5th/octave drone"),
        CYMATIC_ARP("arp", "✨ Cymatic Arp", "Tempo-synced chord arpeggiator + multi-touch XY steering"),
        NODAL_STRUM("strum", "🪕 Nodal Strum", "Sweeping across Chladni nodal lines plucks harmonic strings");

        fun next(): AvPlayMode = values()[(ordinal + 1) % values().size]

        companion object {
            fun fromId(raw: String): AvPlayMode =
                values().firstOrNull { it.id.equals(raw.trim(), ignoreCase = true) } ?: POLY_PAD
        }
    }

    data class TouchPole(
        var active: Boolean = false,
        var pointerId: Int = -1,
        var normX: Float = 0.5f,
        var normY: Float = 0.5f,
        var midiNote: Int = -1,
        var targetHz: Float = 261.63f,
        var lastFieldSign: Int = 0,
    )

    data class AvPatchSpec(
        val name: String,
        val voice: EngineEarMidiEngine.InstrumentPreset,
        val voicing: EngineEarMidiEngine.SynthChordVoicing,
        val mode: AvPlayMode,
        val topologyName: String,
        val paletteName: String,
        val scaleName: String,
        val latchDefault: Boolean = false,
    )

    val AV_PATCHES: List<AvPatchSpec> = listOf(
        AvPatchSpec(
            name = "Sanctuary Koshi & Reef",
            voice = EngineEarMidiEngine.InstrumentPreset.KOSHI_BELL,
            voicing = EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH,
            mode = AvPlayMode.POLY_PAD,
            topologyName = "BESSEL_WATER_CYMATICS",
            paletteName = "BIOLUMINESCENT",
            scaleName = "MAJOR_PENTATONIC",
        ),
        AvPatchSpec(
            name = "Solar Chladni Theremin",
            voice = EngineEarMidiEngine.InstrumentPreset.VOX_FORMANT,
            voicing = EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH,
            mode = AvPlayMode.RIBBON_GLIDE,
            topologyName = "CHLADNI_CYMATIC_PLATE",
            paletteName = "SOLAR_PLASMA",
            scaleName = "LYDIAN_DREAM",
        ),
        AvPatchSpec(
            name = "Twilight Harp Nodal Strum",
            voice = EngineEarMidiEngine.InstrumentPreset.PLUCK_HARP,
            voicing = EngineEarMidiEngine.SynthChordVoicing.SUS9_PAD,
            mode = AvPlayMode.NODAL_STRUM,
            topologyName = "CHLADNI_CYMATIC_PLATE",
            paletteName = "TWILIGHT_AURORA",
            scaleName = "MAJOR_PENT_CHORDS",
        ),
        AvPatchSpec(
            name = "Orbital Wah Guitar",
            voice = EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR,
            voicing = EngineEarMidiEngine.SynthChordVoicing.MONO,
            mode = AvPlayMode.POLY_PAD,
            topologyName = "HARMONIC_ORBITAL_CAUSTIC",
            paletteName = "FIFTHS_HARMONIC",
            scaleName = "BLUES_HEXATONIC",
        ),
        AvPatchSpec(
            name = "Deep Vortex Sus9 Drone",
            voice = EngineEarMidiEngine.InstrumentPreset.WARM_PAD,
            voicing = EngineEarMidiEngine.SynthChordVoicing.SUS9_PAD,
            mode = AvPlayMode.RIBBON_GLIDE,
            topologyName = "MOIRE_LISSAJOUS_VORTEX",
            paletteName = "TWILIGHT_AURORA",
            scaleName = "DORIAN_MODAL",
            latchDefault = true,
        ),
        AvPatchSpec(
            name = "Temple Marimba Cymatic Arp",
            voice = EngineEarMidiEngine.InstrumentPreset.JUNGLE_MARIMBA,
            voicing = EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH,
            mode = AvPlayMode.CYMATIC_ARP,
            topologyName = "RADIAL_TRIPLE_FRINGE",
            paletteName = "FIFTHS_HARMONIC",
            scaleName = "MAJOR_PENTATONIC",
        ),
    )

    val poles: Array<TouchPole> = Array(4) { TouchPole() }

    @Volatile var playMode: AvPlayMode = AvPlayMode.POLY_PAD
    @Volatile var voicePreset: EngineEarMidiEngine.InstrumentPreset = EngineEarMidiEngine.InstrumentPreset.KOSHI_BELL
    @Volatile var chordVoicing: EngineEarMidiEngine.SynthChordVoicing = EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH
    @Volatile var droneLatchEnabled: Boolean = false
    @Volatile var droneLatched: Boolean = false
    @Volatile var ribbonTargetHz: Float = 261.63f
    @Volatile var ribbonSmoothHz: Float = 261.63f
    @Volatile var ribbonGateAmp: Float = 0f
    @Volatile var avFilterNormY: Float = 0.62f
    @Volatile var activePatchIndex: Int = 0

    // Ribbon/theremin oscillator phases & dedicated 2-pole SVF state (DSP thread)
    private var ribP1: Double = 0.0
    private var ribP2: Double = 0.0
    private var ribP3: Double = 0.0
    private var ribSub: Double = 0.0
    private var ribVib: Double = 0.0
    private var svfLp: Float = 0f
    private var svfBp: Float = 0f

    fun anyPoleActive(): Boolean {
        for (p in poles) if (p.active) return true
        return false
    }

    fun activePoleCount(): Int {
        var c = 0
        for (p in poles) if (p.active) c++
        return c
    }

    fun isDroneOrTouchActive(): Boolean = anyPoleActive() || (droneLatchEnabled && droneLatched)

    fun applyPatch(index: Int): AvPatchSpec {
        val safeIdx = ((index % AV_PATCHES.size) + AV_PATCHES.size) % AV_PATCHES.size
        val patch = AV_PATCHES[safeIdx]
        activePatchIndex = safeIdx
        voicePreset = patch.voice
        chordVoicing = patch.voicing
        playMode = patch.mode
        droneLatchEnabled = patch.latchDefault
        if (!patch.latchDefault) {
            droneLatched = false
        }
        EngineEarMidiEngine.publishBus()
        return patch
    }

    fun resetAvFilterState() {
        svfLp = 0f
        svfBp = 0f
    }

    fun releaseAllPolesAndDrone(clearLatch: Boolean = true) {
        for (p in poles) {
            if (p.active && p.midiNote in 12..108) {
                EngineEarMidiEngine.noteOffKeyboardPoly(p.midiNote)
            }
            p.active = false
            p.pointerId = -1
            p.midiNote = -1
            p.lastFieldSign = 0
        }
        if (clearLatch) {
            droneLatched = false
        }
        EngineEarMidiEngine.publishBus()
    }

    fun renderRibbonSample(sampleRate: Int, fx: Float, fy: Float): Float {
        val gateOn = (playMode == AvPlayMode.RIBBON_GLIDE) && (anyPoleActive() || (droneLatchEnabled && droneLatched))
        val targetAmp = if (gateOn) 1.0f else 0.0f
        val rate = if (gateOn) 0.0065f else 0.00085f
        ribbonGateAmp += (targetAmp - ribbonGateAmp) * rate
        if (ribbonGateAmp < 0.0005f) {
            if (!gateOn) ribbonGateAmp = 0f
            return 0f
        }
        val safeSr = sampleRate.coerceAtLeast(8000).toDouble()
        val tgtHz = ribbonTargetHz.coerceIn(55f, 2093f)
        ribbonSmoothHz += (tgtHz - ribbonSmoothHz) * 0.0038f
        ribVib += 5.1 / safeSr
        if (ribVib >= 1.0) ribVib -= 1.0
        val vibDepth = 0.003 + fy.coerceIn(0f, 1f) * 0.006
        val effHz = ribbonSmoothHz * (1.0 + sin(2.0 * PI * ribVib) * vibDepth)

        ribP1 += effHz / safeSr; if (ribP1 >= 1.0) ribP1 -= 1.0
        ribP2 += (effHz * 1.004) / safeSr; if (ribP2 >= 1.0) ribP2 -= 1.0
        ribP3 += (effHz * 1.498) / safeSr; if (ribP3 >= 1.0) ribP3 -= 1.0
        ribSub += (effHz * 0.5) / safeSr; if (ribSub >= 1.0) ribSub -= 1.0

        val fund = sin(2.0 * PI * ribP1) * 0.52 + sin(2.0 * PI * ribP2) * 0.34
        val harm2 = sin(4.0 * PI * ribP1) * (0.14 + fx.coerceIn(0f, 1f) * 0.22)
        val fifth = sin(2.0 * PI * ribP3) * (0.18 + if (chordVoicing != EngineEarMidiEngine.SynthChordVoicing.MONO) 0.14 else 0.0)
        val sub = sin(2.0 * PI * ribSub) * 0.24
        val raw = tanh((fund + harm2 + fifth + sub) * 1.12).toFloat()
        return raw * ribbonGateAmp * 0.56f
    }

    fun applyAvResonantFilter(inSample: Float, sampleRate: Int): Float {
        val safeSr = sampleRate.coerceAtLeast(8000).toDouble()
        val yNorm = avFilterNormY.coerceIn(0f, 1f).toDouble()
        val cutHz = (240.0 * (5800.0 / 240.0).pow(yNorm)).coerceIn(200.0, safeSr * 0.42)
        val f = (2.0 * sin(PI * cutHz / safeSr)).toFloat().coerceIn(0.02f, 0.85f)
        val q = 0.42f
        val hp = inSample - svfLp - q * svfBp
        svfBp = (svfBp + f * hp).coerceIn(-3.0f, 3.0f)
        svfLp = (svfLp + f * svfBp).coerceIn(-3.0f, 3.0f)
        return svfLp
    }

    fun statusJson(): String {
        val patch = AV_PATCHES.getOrElse(activePatchIndex) { AV_PATCHES.first() }
        val escName = patch.name.replace("\"", "")
        return buildString {
            append("{\"ok\":true,\"module\":\"av_synth\"")
            append(",\"playMode\":\"").append(playMode.id).append('"')
            append(",\"playModeLabel\":\"").append(playMode.shortLabel).append('"')
            append(",\"voice\":\"").append(voicePreset.shortTitle.replace("\"", "")).append('"')
            append(",\"voicing\":\"").append(chordVoicing.shortLabel).append('"')
            append(",\"patchIndex\":").append(activePatchIndex)
            append(",\"patchName\":\"").append(escName).append('"')
            append(",\"arpPlaying\":").append(EngineEarMidiEngine.avGenerativeArpPlaying)
            append(",\"droneLatchEnabled\":").append(droneLatchEnabled)
            append(",\"droneLatched\":").append(droneLatched)
            append(",\"activePoles\":").append(activePoleCount())
            append(",\"filterNormY\":").append(String.format(Locale.US, "%.3f", avFilterNormY))
            append(",\"ribbonHz\":").append(String.format(Locale.US, "%.1f", ribbonSmoothHz))
            append(",\"beatSync\":").append(SenviaMasterBeatClock.avBeatSyncEnabled)
            append(",\"bpm\":").append(EngineEarMidiEngine.bpm)
            append('}')
        }
    }
}
