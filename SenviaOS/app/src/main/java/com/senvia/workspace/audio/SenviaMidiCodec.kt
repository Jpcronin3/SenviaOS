package com.senvia.workspace.audio
import kotlin.math.roundToInt

import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs

// =============================================================================
// Co-located MidiPatternSnapshot & SenviaMidiCodec
// =============================================================================

/**
 * Immutable copy-on-write musical & modulation snapshot for Engine Ear 4-Page (64-step) MIDI patterns.
 *
 * Implements explicit deep-copy construction and deep value-based `equals` / `hashCode` / `musicallyEquivalentTo`
 * across all primitive and typed arrays so snapshots can be safely published across the UI <-> audio thread
 * boundary via `AtomicReference<MidiPatternSnapshot>` and round-tripped through `SenviaMidiCodec`.
 */
class MidiPatternSnapshot(
    val activeInstrument: EngineEarMidiEngine.InstrumentPreset,
    val activeDrumKit: EngineEarMidiEngine.DrumKitPreset,
    pageInstrumentsIn: Array<EngineEarMidiEngine.InstrumentPreset>,
    val bpm: Int,
    val arpMode: EngineEarMidiEngine.ArpMode,
    val cutoffLaneEnabled: Boolean,
    drumGridIn: Array<BooleanArray>,
    synthNotesIn: IntArray,
    stepCutoffNormIn: FloatArray,
    synthLayerNotesIn: Array<IntArray>? = null,
    pageLayerInstrumentsIn: Array<Array<EngineEarMidiEngine.InstrumentPreset>>? = null,
    synthLayerVoicingIn: Array<EngineEarMidiEngine.SynthChordVoicing>? = null,
    synthLayerMutedIn: BooleanArray? = null,
    synthLayerVolumeIn: FloatArray? = null,
    sidechainAmountIn: Float = 0.36f,
    synthLayerStepGatesIn: Array<IntArray>? = null,
    drumVelocitiesIn: Array<FloatArray>? = null,
    swingPercentIn: Int = 52,
) {
    val sidechainAmount: Float = sidechainAmountIn.coerceIn(0f, 1f)
    val swingPercent: Int = swingPercentIn.coerceIn(50, 68)

    val drumVelocities: Array<FloatArray> =
        Array(8) { v ->
            val srcRow = drumVelocitiesIn?.getOrNull(v)
            FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { st ->
                (srcRow?.getOrNull(st) ?: 0.86f).coerceIn(0.15f, 1.0f)
            }
        }

    val synthLayerStepGates: Array<IntArray> =
        Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
            val src = synthLayerStepGatesIn?.getOrNull(layer)
            IntArray(EngineEarMidiEngine.TOTAL_STEPS) { st ->
                (src?.getOrNull(st) ?: 1).coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
            }
        }

    val drumGrid: Array<BooleanArray> =
        Array(8) { v ->
            val srcRow = drumGridIn.getOrNull(v)
            BooleanArray(EngineEarMidiEngine.TOTAL_STEPS) { st ->
                srcRow?.getOrNull(st) == true
            }
        }

    val synthLayerNotes: Array<IntArray> =
        Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
            val layerSrc = synthLayerNotesIn?.getOrNull(layer)
            IntArray(EngineEarMidiEngine.TOTAL_STEPS) { st ->
                if (layer == 0) {
                    layerSrc?.getOrNull(st) ?: synthNotesIn.getOrNull(st) ?: -1
                } else {
                    layerSrc?.getOrNull(st) ?: -1
                }
            }
        }

    val synthNotes: IntArray = synthLayerNotes[0].copyOf()

    val pageLayerInstruments: Array<Array<EngineEarMidiEngine.InstrumentPreset>> =
        Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
            val layerSrc = pageLayerInstrumentsIn?.getOrNull(layer)
            Array(EngineEarMidiEngine.NUM_PAGES) { p ->
                if (layer == 0) {
                    layerSrc?.getOrNull(p) ?: pageInstrumentsIn.getOrNull(p) ?: activeInstrument
                } else {
                    layerSrc?.getOrNull(p) ?: EngineEarMidiEngine.defaultLayerInstrument(layer)
                }
            }
        }

    val pageInstruments: Array<EngineEarMidiEngine.InstrumentPreset> = pageLayerInstruments[0].copyOf()

    val synthLayerVoicing: Array<EngineEarMidiEngine.SynthChordVoicing> =
        Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
            synthLayerVoicingIn?.getOrNull(layer) ?: EngineEarMidiEngine.defaultLayerVoicing(layer)
        }

    val synthLayerMuted: BooleanArray =
        BooleanArray(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
            synthLayerMutedIn?.getOrNull(layer) ?: false
        }

    val synthLayerVolume: FloatArray =
        FloatArray(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
            (synthLayerVolumeIn?.getOrNull(layer) ?: when (layer) {
                0 -> 0.95f
                1 -> 0.78f
                else -> 0.70f
            }).coerceIn(0.0f, 1.25f)
        }

    val stepCutoffNorm: FloatArray =
        FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { st ->
            (stepCutoffNormIn.getOrNull(st)
                ?: EngineEarMidiEngine.DEFAULT_STEP_CUTOFF_ROW[st % EngineEarMidiEngine.STEPS_PER_PAGE])
                .coerceIn(0.05f, 1.0f)
        }

    fun musicallyEquivalentTo(other: MidiPatternSnapshot, cutoffQuantTolerance: Float = 0.015f): Boolean {
        if (activeInstrument != other.activeInstrument) return false
        if (activeDrumKit != other.activeDrumKit) return false
        if (bpm != other.bpm) return false
        if (arpMode != other.arpMode) return false
        if (cutoffLaneEnabled != other.cutoffLaneEnabled) return false
        if (!pageInstruments.contentEquals(other.pageInstruments)) return false
        if (!synthNotes.contentEquals(other.synthNotes)) return false
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            if (!synthLayerNotes[l].contentEquals(other.synthLayerNotes[l])) return false
            if (!synthLayerStepGates[l].contentEquals(other.synthLayerStepGates[l])) return false
            if (!pageLayerInstruments[l].contentEquals(other.pageLayerInstruments[l])) return false
            if (synthLayerVoicing[l] != other.synthLayerVoicing[l]) return false
        }
        for (v in 0 until 8) {
            if (!drumGrid[v].contentEquals(other.drumGrid[v])) return false
        }
        for (st in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
            if (abs(stepCutoffNorm[st] - other.stepCutoffNorm[st]) > cutoffQuantTolerance) {
                return false
            }
        }
        return true
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MidiPatternSnapshot) return false
        if (activeInstrument != other.activeInstrument) return false
        if (activeDrumKit != other.activeDrumKit) return false
        if (bpm != other.bpm) return false
        if (arpMode != other.arpMode) return false
        if (cutoffLaneEnabled != other.cutoffLaneEnabled) return false
        if (sidechainAmount.toBits() != other.sidechainAmount.toBits()) return false
        if (!pageInstruments.contentEquals(other.pageInstruments)) return false
        if (!synthNotes.contentEquals(other.synthNotes)) return false
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            if (!synthLayerNotes[l].contentEquals(other.synthLayerNotes[l])) return false
            if (!synthLayerStepGates[l].contentEquals(other.synthLayerStepGates[l])) return false
            if (!pageLayerInstruments[l].contentEquals(other.pageLayerInstruments[l])) return false
        }
        if (!synthLayerVoicing.contentEquals(other.synthLayerVoicing)) return false
        if (!synthLayerMuted.contentEquals(other.synthLayerMuted)) return false
        if (!synthLayerVolume.contentEquals(other.synthLayerVolume)) return false
        if (!stepCutoffNorm.contentEquals(other.stepCutoffNorm)) return false
        for (v in 0 until 8) {
            if (!drumGrid[v].contentEquals(other.drumGrid[v])) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = activeInstrument.hashCode()
        result = 31 * result + activeDrumKit.hashCode()
        result = 31 * result + pageInstruments.contentHashCode()
        result = 31 * result + bpm
        result = 31 * result + arpMode.hashCode()
        result = 31 * result + cutoffLaneEnabled.hashCode()
        result = 31 * result + sidechainAmount.toBits()
        for (v in 0 until 8) {
            result = 31 * result + drumGrid[v].contentHashCode()
        }
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            result = 31 * result + synthLayerNotes[l].contentHashCode()
            result = 31 * result + synthLayerStepGates[l].contentHashCode()
            result = 31 * result + pageLayerInstruments[l].contentHashCode()
        }
        result = 31 * result + synthLayerVoicing.contentHashCode()
        result = 31 * result + synthLayerMuted.contentHashCode()
        result = 31 * result + synthLayerVolume.contentHashCode()
        result = 31 * result + stepCutoffNorm.contentHashCode()
        return result
    }
}

/**
 * Pure, filesystem-free Standard MIDI Format 0 (`MThd` + `MTrk`) encoder and decoder
 * for `MidiPatternSnapshot` (Section 6).
 */
object SenviaMidiCodec {
    const val DEFAULT_PPQ = 96
    val GM_DRUM_NOTES: IntArray = intArrayOf(36, 38, 42, 46, 39, 37, 45, 56)

    private class ScheduledMidiEvent(
        val tick: Int,
        val orderPriority: Int, // 0 = NoteOff, 1 = ProgramChange, 2 = CC, 3 = NoteOn
        val bytes: ByteArray,
    )

    private fun writeVarLen(out: ByteArrayOutputStream, value: Int) {
        val safeVal = value.coerceAtLeast(0)
        var buf = safeVal and 0x7F
        var v = safeVal ushr 7
        while (v > 0) {
            buf = (buf shl 8) or ((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        while (true) {
            out.write(buf and 0xFF)
            if ((buf and 0x80) != 0) buf = buf ushr 8 else break
        }
    }

    private fun readBeUInt32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFFL) shl 24) or
                ((b[off + 1].toLong() and 0xFFL) shl 16) or
                ((b[off + 2].toLong() and 0xFFL) shl 8) or
                (b[off + 3].toLong() and 0xFFL)

    /**
     * Reads a Standard MIDI variable-length quantity (up to 4 bytes / 28 bits per SMF 1.0 spec).
     * Returns `[parsedValue, nextOffset]`, or `null` if malformed/truncated.
     */
    private fun readVarLen(data: ByteArray, start: Int, limit: Int): IntArray? {
        var p = start
        var acc = 0L
        var count = 0
        while (p < limit && count < 4) {
            val b = data[p++].toInt() and 0xFF
            acc = (acc shl 7) or (b and 0x7F).toLong()
            count++
            if ((b and 0x80) == 0) {
                return if (acc <= 0x0FFF_FFFFL) intArrayOf(acc.toInt(), p) else null
            }
        }
        return null
    }

    fun encode(snapshot: MidiPatternSnapshot): ByteArray {
        val ppq = DEFAULT_PPQ
        val stepTicks = ppq / 4 // 24 ticks per 16th-note at 96 PPQ
        val totalSongTicks = EngineEarMidiEngine.TOTAL_STEPS * stepTicks
        val trk = ByteArrayOutputStream()

        // Always persist full 3-layer instruments, chord voicings, mute/volume/sidechain, and step gates
        val pInstCsv = snapshot.pageLayerInstruments[0].joinToString(",") { it.id.toString() }
        val l2Csv = snapshot.pageLayerInstruments[1].joinToString(",") { it.id.toString() }
        val l3Csv = snapshot.pageLayerInstruments[2].joinToString(",") { it.id.toString() }
        val voicCsv = snapshot.synthLayerVoicing.joinToString(",") { it.id.toString() }
        val muteCsv = snapshot.synthLayerMuted.joinToString(",") { if (it) "1" else "0" }
        val volCsv = snapshot.synthLayerVolume.joinToString(",") { String.format(Locale.US, "%.2f", it) }
        val scStr = String.format(Locale.US, "%.2f", snapshot.sidechainAmount)
        val g1Csv = snapshot.synthLayerStepGates[0].joinToString(",")
        val g2Csv = snapshot.synthLayerStepGates[1].joinToString(",")
        val g3Csv = snapshot.synthLayerStepGates[2].joinToString(",")

        val tagBytes = (
                "SENVIA_INST:${snapshot.activeInstrument.id};" +
                        "KIT:${snapshot.activeDrumKit.id};" +
                        "ARP:${snapshot.arpMode.id};" +
                        "COF:${if (snapshot.cutoffLaneEnabled) 1 else 0};" +
                        "PINST:$pInstCsv;" +
                        "P2INST:$l2Csv;" +
                        "P3INST:$l3Csv;" +
                        "VOIC:$voicCsv;" +
                        "MUTE:$muteCsv;" +
                        "VOL:$volCsv;" +
                        "SC:$scStr;" +
                        "G1:$g1Csv;G2:$g2Csv;G3:$g3Csv"
                ).toByteArray(Charsets.US_ASCII)

        writeVarLen(trk, 0)
        trk.write(0xFF)
        trk.write(0x03)
        writeVarLen(trk, tagBytes.size)
        trk.write(tagBytes)

        val clampedBpm = snapshot.bpm.coerceIn(50, 220)
        val mpqn = 60_000_000 / clampedBpm
        writeVarLen(trk, 0)
        trk.write(
            byteArrayOf(
                0xFF.toByte(), 0x51, 0x03,
                ((mpqn ushr 16) and 0xFF).toByte(),
                ((mpqn ushr 8) and 0xFF).toByte(),
                (mpqn and 0xFF).toByte(),
            )
        )

        val events = ArrayList<ScheduledMidiEvent>(512)
        val lastEmittedGmProg = IntArray(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { -1 }

        // Schedule per-page Program Changes, CC74 cutoff modulation, multi-step synth notes, and Channel 10 drums
        for (st in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
            val stepStartTick = st * stepTicks

            if (st % EngineEarMidiEngine.STEPS_PER_PAGE == 0) {
                val pageIdx = st / EngineEarMidiEngine.STEPS_PER_PAGE
                for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                    val gmProg = (if (l == 0 && pageIdx == 0) {
                        snapshot.activeInstrument.gmProgram
                    } else {
                        snapshot.pageLayerInstruments[l][pageIdx].gmProgram
                    }) and 0x7F
                    if (gmProg != lastEmittedGmProg[l]) {
                        events.add(
                            ScheduledMidiEvent(
                                tick = stepStartTick,
                                orderPriority = 1,
                                bytes = byteArrayOf((0xC0 + l).toByte(), gmProg.toByte()),
                            )
                        )
                        lastEmittedGmProg[l] = gmProg
                    }
                }
            }

            val cc74 = (snapshot.stepCutoffNorm[st].coerceIn(0.05f, 1.0f) * 127f).roundToInt().coerceIn(1, 127)
            events.add(
                ScheduledMidiEvent(
                    tick = stepStartTick,
                    orderPriority = 2,
                    bytes = byteArrayOf(0xB0.toByte(), 74.toByte(), cc74.toByte()),
                )
            )

            // 3 Synth Layers on MIDI Channels 1..3 (0x90..0x92 / 0x80..0x82) respecting multi-step gate lengths
            val layerVelocities = intArrayOf(108, 100, 96)
            for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                val note = snapshot.synthLayerNotes[l][st]
                if (note in 0..127) {
                    val requestedHoldSteps = snapshot.synthLayerStepGates[l][st]
                        .coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                    // Clamp hold before the next active note on this same layer so consecutive notes never overlap
                    var effectiveHoldSteps = 1
                    while (effectiveHoldSteps < requestedHoldSteps &&
                        (st + effectiveHoldSteps) < EngineEarMidiEngine.TOTAL_STEPS &&
                        snapshot.synthLayerNotes[l][st + effectiveHoldSteps] !in 0..127
                    ) {
                        effectiveHoldSteps++
                    }
                    val durationTicks = (effectiveHoldSteps - 1) * stepTicks + ((stepTicks * 2) / 3).coerceAtLeast(1)
                    val offTick = (stepStartTick + durationTicks).coerceAtMost(totalSongTicks)

                    events.add(
                        ScheduledMidiEvent(
                            tick = stepStartTick,
                            orderPriority = 3,
                            bytes = byteArrayOf((0x90 + l).toByte(), note.toByte(), layerVelocities[l].toByte()),
                        )
                    )
                    events.add(
                        ScheduledMidiEvent(
                            tick = offTick,
                            orderPriority = 0,
                            bytes = byteArrayOf((0x80 + l).toByte(), note.toByte(), 0),
                        )
                    )
                }
            }

            // 8 Drum Voices on MIDI Channel 10 (0x99 / 0x89)
            val drumGateTicks = ((stepTicks * 2) / 3).coerceAtLeast(1)
            for (v in 0 until 8) {
                if (snapshot.drumGrid[v][st]) {
                    val dn = GM_DRUM_NOTES[v] and 0x7F
                    events.add(
                        ScheduledMidiEvent(
                            tick = stepStartTick,
                            orderPriority = 3,
                            bytes = byteArrayOf(0x99.toByte(), dn.toByte(), 110.toByte()),
                        )
                    )
                    events.add(
                        ScheduledMidiEvent(
                            tick = (stepStartTick + drumGateTicks).coerceAtMost(totalSongTicks),
                            orderPriority = 0,
                            bytes = byteArrayOf(0x89.toByte(), dn.toByte(), 0),
                        )
                    )
                }
            }
        }

        events.sortWith(compareBy<ScheduledMidiEvent>({ it.tick }, { it.orderPriority }))

        var prevTick = 0
        for (ev in events) {
            val delta = (ev.tick - prevTick).coerceAtLeast(0)
            writeVarLen(trk, delta)
            trk.write(ev.bytes)
            prevTick = ev.tick
        }

        val endDelta = (totalSongTicks - prevTick).coerceAtLeast(0)
        writeVarLen(trk, endDelta)
        trk.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))

        val tb = trk.toByteArray()
        val full = ByteArrayOutputStream(22 + tb.size)
        full.write(
            byteArrayOf(
                'M'.code.toByte(), 'T'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte(),
                0, 0, 0, 6,
                0, 0,
                0, 1,
                ((ppq ushr 8) and 0x7F).toByte(), (ppq and 0xFF).toByte(),
            )
        )
        val ln = tb.size
        full.write(
            byteArrayOf(
                'M'.code.toByte(), 'T'.code.toByte(), 'r'.code.toByte(), 'k'.code.toByte(),
                ((ln ushr 24) and 0xFF).toByte(),
                ((ln ushr 16) and 0xFF).toByte(),
                ((ln ushr 8) and 0xFF).toByte(),
                (ln and 0xFF).toByte(),
            )
        )
        full.write(tb)
        return full.toByteArray()
    }

    /**
     * Encodes an arbitrary sequence of 4-bar `MidiPatternSnapshot` banks (e.g., 32 banks = 128 bars /
     * 2,048 16th-note steps) into a single continuous Standard MIDI Format 0 (`MThd` + `MTrk`) stream
     * with per-bar Program Changes, CC74 cutoff wah curves, gated multi-step synth notes/voicings,
     * and Channel 10 GM drums.
     */
    fun encodeMultiBank(banks: List<MidiPatternSnapshot>): ByteArray {
        if (banks.isEmpty()) {
            val emptyTrk = byteArrayOf(0x00, 0xFF.toByte(), 0x2F, 0x00)
            return byteArrayOf(
                'M'.code.toByte(), 'T'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte(),
                0, 0, 0, 6, 0, 0, 0, 1, 0, DEFAULT_PPQ.toByte(),
                'M'.code.toByte(), 'T'.code.toByte(), 'r'.code.toByte(), 'k'.code.toByte(),
                0, 0, 0, emptyTrk.size.toByte(),
            ) + emptyTrk
        }
        val first = banks.first()
        val ppq = DEFAULT_PPQ
        val stepTicks = ppq / 4
        val totalSteps = banks.size * EngineEarMidiEngine.TOTAL_STEPS
        val totalSongTicks = totalSteps * stepTicks
        val trk = ByteArrayOutputStream()

        val tagBytes = (
            "SENVIA_BANKS:${banks.size};" +
                "BARS:${banks.size * EngineEarMidiEngine.NUM_PAGES};" +
                "INST:${first.pageLayerInstruments[2][0].id};" +
                "KIT:${first.activeDrumKit.id};" +
                "ARP:${first.arpMode.id};" +
                "COF:${if (first.cutoffLaneEnabled) 1 else 0}"
            ).toByteArray(Charsets.US_ASCII)

        writeVarLen(trk, 0)
        trk.write(0xFF)
        trk.write(0x03)
        writeVarLen(trk, tagBytes.size)
        trk.write(tagBytes)

        val clampedBpm = first.bpm.coerceIn(50, 220)
        val mpqn = 60_000_000 / clampedBpm
        writeVarLen(trk, 0)
        trk.write(
            byteArrayOf(
                0xFF.toByte(), 0x51, 0x03,
                ((mpqn ushr 16) and 0xFF).toByte(),
                ((mpqn ushr 8) and 0xFF).toByte(),
                (mpqn and 0xFF).toByte(),
            )
        )

        val events = ArrayList<ScheduledMidiEvent>(banks.size * 640)
        val lastEmittedGmProg = IntArray(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { -1 }
        val layerVelocities = intArrayOf(108, 96, 102)
        val layerPan = intArrayOf(64, 52, 76)
        val layerReverb = intArrayOf(18, 40, 46)
        val layerChorus = intArrayOf(0, 22, 16)
        val drumGateTicks = ((stepTicks * 2) / 3).coerceAtLeast(1)

        // Expressive GM Mix Header at tick 0 (CC7 Vol, CC10 Stereo Pan, CC91 Reverb, CC93 Chorus)
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            val ch = 0xB0 + l
            val volCc = (first.synthLayerVolume[l].coerceIn(0f, 1.25f) * 102f).roundToInt().coerceIn(0, 127)
            events.add(ScheduledMidiEvent(0, 1, byteArrayOf(ch.toByte(), 7, volCc.toByte())))
            events.add(ScheduledMidiEvent(0, 1, byteArrayOf(ch.toByte(), 10, layerPan[l].toByte())))
            events.add(ScheduledMidiEvent(0, 1, byteArrayOf(ch.toByte(), 91, layerReverb[l].toByte())))
            events.add(ScheduledMidiEvent(0, 1, byteArrayOf(ch.toByte(), 93, layerChorus[l].toByte())))
        }
        events.add(ScheduledMidiEvent(0, 1, byteArrayOf(0xB9.toByte(), 91, 24)))
        if (!first.cutoffLaneEnabled) {
            events.add(ScheduledMidiEvent(0, 1, byteArrayOf(0xB0.toByte(), 74, 104)))
            events.add(ScheduledMidiEvent(0, 1, byteArrayOf(0xB2.toByte(), 74, 104)))
        }

        for (bIdx in banks.indices) {
            val snapshot = banks[bIdx]
            val bankStepOffset = bIdx * EngineEarMidiEngine.TOTAL_STEPS
            val swingTicks = (((snapshot.swingPercent - 50) / 50.0) * (stepTicks * 0.5))
                .roundToInt().coerceIn(0, stepTicks / 2)
            for (st in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
                val globalStep = bankStepOffset + st
                val stepStartTick = globalStep * stepTicks
                val swungStartTick = stepStartTick + if ((st and 1) == 1) swingTicks else 0

                if (st % EngineEarMidiEngine.STEPS_PER_PAGE == 0) {
                    val pageIdx = st / EngineEarMidiEngine.STEPS_PER_PAGE
                    for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                        val gmProg = snapshot.pageLayerInstruments[l][pageIdx].gmProgram and 0x7F
                        if (gmProg != lastEmittedGmProg[l]) {
                            events.add(
                                ScheduledMidiEvent(
                                    tick = stepStartTick,
                                    orderPriority = 1,
                                    bytes = byteArrayOf((0xC0 + l).toByte(), gmProg.toByte()),
                                )
                            )
                            lastEmittedGmProg[l] = gmProg
                        }
                    }
                }

                if (snapshot.cutoffLaneEnabled) {
                    val cc74 = (snapshot.stepCutoffNorm[st].coerceIn(0.05f, 1.0f) * 127f).roundToInt().coerceIn(1, 127)
                    events.add(
                        ScheduledMidiEvent(
                            tick = swungStartTick,
                            orderPriority = 2,
                            bytes = byteArrayOf(0xB0.toByte(), 74.toByte(), cc74.toByte()),
                        )
                    )
                    events.add(
                        ScheduledMidiEvent(
                            tick = swungStartTick,
                            orderPriority = 2,
                            bytes = byteArrayOf(0xB2.toByte(), 74.toByte(), cc74.toByte()),
                        )
                    )
                }

                for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                    if (snapshot.synthLayerMuted[l]) continue
                    val note = snapshot.synthLayerNotes[l][st]
                    if (note in 0..127) {
                        val requestedHold = snapshot.synthLayerStepGates[l][st]
                            .coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                        var effectiveHold = 1
                        while (effectiveHold < requestedHold &&
                            (st + effectiveHold) < EngineEarMidiEngine.TOTAL_STEPS &&
                            snapshot.synthLayerNotes[l][st + effectiveHold] !in 0..127
                        ) {
                            effectiveHold++
                        }
                        val durationTicks = (effectiveHold - 1) * stepTicks + ((stepTicks * 2) / 3).coerceAtLeast(1)
                        val offTick = (swungStartTick + durationTicks)
                            .coerceIn(swungStartTick + 1, totalSongTicks.coerceAtLeast(swungStartTick + 1))
                            .coerceAtMost(totalSongTicks)
                        if (l == 2) {
                            val modCc = if (effectiveHold >= 4) 38 else 4
                            events.add(
                                ScheduledMidiEvent(
                                    tick = swungStartTick,
                                    orderPriority = 2,
                                    bytes = byteArrayOf(0xB2.toByte(), 1, modCc.toByte()),
                                )
                            )
                        }
                        val intervals = snapshot.synthLayerVoicing[l].intervals
                        val vel = (layerVelocities[l] - if (intervals.size > 1) 8 else 0).coerceIn(48, 120)
                        for (semi in intervals) {
                            val vn = note + semi
                            if (vn in 0..127) {
                                events.add(
                                    ScheduledMidiEvent(
                                        tick = swungStartTick,
                                        orderPriority = 3,
                                        bytes = byteArrayOf((0x90 + l).toByte(), vn.toByte(), vel.toByte()),
                                    )
                                )
                                events.add(
                                    ScheduledMidiEvent(
                                        tick = offTick,
                                        orderPriority = 0,
                                        bytes = byteArrayOf((0x80 + l).toByte(), vn.toByte(), 0),
                                    )
                                )
                            }
                        }
                    }
                }

                for (v in 0 until 8) {
                    if (snapshot.drumGrid[v][st]) {
                        val dn = GM_DRUM_NOTES[v] and 0x7F
                        val dVel = (snapshot.drumVelocities[v][st] * 122f).roundToInt().coerceIn(28, 126)
                        events.add(
                            ScheduledMidiEvent(
                                tick = swungStartTick,
                                orderPriority = 3,
                                bytes = byteArrayOf(0x99.toByte(), dn.toByte(), dVel.toByte()),
                            )
                        )
                        events.add(
                            ScheduledMidiEvent(
                                tick = (swungStartTick + drumGateTicks).coerceAtMost(totalSongTicks),
                                orderPriority = 0,
                                bytes = byteArrayOf(0x89.toByte(), dn.toByte(), 0),
                            )
                        )
                    }
                }
            }
        }

        events.sortWith(compareBy<ScheduledMidiEvent>({ it.tick }, { it.orderPriority }))

        var prevTick = 0
        for (ev in events) {
            val delta = (ev.tick - prevTick).coerceAtLeast(0)
            writeVarLen(trk, delta)
            trk.write(ev.bytes)
            prevTick = ev.tick
        }

        val endDelta = (totalSongTicks - prevTick).coerceAtLeast(0)
        writeVarLen(trk, endDelta)
        trk.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))

        val tb = trk.toByteArray()
        val full = ByteArrayOutputStream(22 + tb.size)
        full.write(
            byteArrayOf(
                'M'.code.toByte(), 'T'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte(),
                0, 0, 0, 6,
                0, 0,
                0, 1,
                ((ppq ushr 8) and 0x7F).toByte(), (ppq and 0xFF).toByte(),
            )
        )
        val ln = tb.size
        full.write(
            byteArrayOf(
                'M'.code.toByte(), 'T'.code.toByte(), 'r'.code.toByte(), 'k'.code.toByte(),
                ((ln ushr 24) and 0xFF).toByte(),
                ((ln ushr 16) and 0xFF).toByte(),
                ((ln ushr 8) and 0xFF).toByte(),
                (ln and 0xFF).toByte(),
            )
        )
        full.write(tb)
        return full.toByteArray()
    }

    fun decode(data: ByteArray): MidiPatternSnapshot? {
        if (data.size < 18) return null
        if (data[0] != 'M'.code.toByte() || data[1] != 'T'.code.toByte() ||
            data[2] != 'h'.code.toByte() || data[3] != 'd'.code.toByte()
        ) return null

        return runCatching {
            val hdrLen = readBeUInt32(data, 4)
            if (hdrLen < 6L || 8L + hdrLen > data.size.toLong()) return null

            var parsedBpm = 118
            val rawDivHi = data[12].toInt() and 0xFF
            val rawDivLo = data[13].toInt() and 0xFF
            val isSmpteDivision = (rawDivHi and 0x80) != 0
            val smpteTicksPerSec = if (isSmpteDivision) {
                val fps = (-(rawDivHi.toByte().toInt())).coerceIn(24, 30)
                val ticksPerFrame = rawDivLo.coerceAtLeast(1)
                fps * ticksPerFrame
            } else {
                0
            }
            val ppqDivision = if (isSmpteDivision) {
                // Convert SMPTE ticks/sec into an equivalent quarter-note tick base at default 120 BPM
                (smpteTicksPerSec / 2).coerceAtLeast(24)
            } else {
                ((rawDivHi shl 8) or rawDivLo).coerceAtLeast(24)
            }
            var stepTicks = (ppqDivision / 4).coerceAtLeast(1)

            var parsedInst = EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO
            var parsedKit = EngineEarMidiEngine.DrumKitPreset.KIT_808
            val parsedPages = Array(EngineEarMidiEngine.NUM_PAGES) { EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO }
            val parsedLayerPages = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
                Array(EngineEarMidiEngine.NUM_PAGES) { EngineEarMidiEngine.defaultLayerInstrument(layer) }
            }
            val parsedLayerVoicings = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { layer ->
                EngineEarMidiEngine.defaultLayerVoicing(layer)
            }
            val parsedLayerMuted = BooleanArray(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { false }
            val parsedLayerVolume = floatArrayOf(0.95f, 0.78f, 0.70f)
            var parsedSidechain = 0.36f
            var parsedArp = EngineEarMidiEngine.ArpMode.OFF
            var parsedCutoffEnabled = true
            val parsedGrid = Array(8) { BooleanArray(EngineEarMidiEngine.TOTAL_STEPS) }
            val parsedLayerNotes = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                IntArray(EngineEarMidiEngine.TOTAL_STEPS) { -1 }
            }
            val parsedLayerGates = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                IntArray(EngineEarMidiEngine.TOTAL_STEPS) { 1 }
            }
            val hasExplicitGateTag = BooleanArray(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { false }
            val activeNoteStartTick = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { LongArray(128) { -1L } }
            val activeNoteStartStep = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { IntArray(128) { -1 } }

            val parsedCutoffs = FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { idx ->
                EngineEarMidiEngine.DEFAULT_STEP_CUTOFF_ROW[idx % EngineEarMidiEngine.STEPS_PER_PAGE]
            }
            var restoredExactTag = false
            val gmProgramSeenPerLayer = BooleanArray(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { false }
            var sawMTrk = false

            fun commitExternalNoteDuration(layer: Int, note: Int, endTick: Long) {
                if (layer !in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT || hasExplicitGateTag[layer]) return
                val startTick = activeNoteStartTick[layer][note]
                val startStep = activeNoteStartStep[layer][note]
                activeNoteStartTick[layer][note] = -1L
                activeNoteStartStep[layer][note] = -1
                if (startTick >= 0L && startStep in 0 until EngineEarMidiEngine.TOTAL_STEPS &&
                    parsedLayerNotes[layer][startStep] == note
                ) {
                    val durTicks = (endTick - startTick).coerceAtLeast(1L)
                    val holdSteps = ((durTicks + (stepTicks / 2)) / stepTicks).toInt()
                        .coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                    parsedLayerGates[layer][startStep] = holdSteps
                }
            }

            val extStreamNotes = LinkedHashMap<Int, MutableMap<Int, Int>>()
            val extStreamGates = LinkedHashMap<Int, MutableMap<Int, Int>>()
            val extStreamStartTick = LinkedHashMap<Int, LongArray>()
            val extStreamStartStep = LinkedHashMap<Int, IntArray>()
            val extStreamProgram = LinkedHashMap<Int, Int>()
            var trackIndex = 0

            fun commitStreamNoteDuration(streamKey: Int, note: Int, endTick: Long) {
                val ticks = extStreamStartTick[streamKey] ?: return
                val steps = extStreamStartStep[streamKey] ?: return
                val startTick = ticks[note]
                val startStep = steps[note]
                ticks[note] = -1L
                steps[note] = -1
                if (startTick >= 0L && startStep in 0 until EngineEarMidiEngine.TOTAL_STEPS &&
                    extStreamNotes[streamKey]?.get(startStep) == note
                ) {
                    val durTicks = (endTick - startTick).coerceAtLeast(1L)
                    val holdSteps = ((durTicks + (stepTicks / 2)) / stepTicks).toInt()
                        .coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                    extStreamGates.getOrPut(streamKey) { LinkedHashMap() }[startStep] = holdSteps
                }
            }

            var pos = (8L + hdrLen).toInt()
            while (pos.toLong() + 8L <= data.size.toLong()) {
                val isMTrk = data[pos] == 'M'.code.toByte() && data[pos + 1] == 'T'.code.toByte() &&
                        data[pos + 2] == 'r'.code.toByte() && data[pos + 3] == 'k'.code.toByte()
                val chunkLen = readBeUInt32(data, pos + 4)
                val chunkEnd = (pos.toLong() + 8L + chunkLen).coerceAtMost(data.size.toLong()).toInt()
                if (chunkEnd < pos + 8) return null

                if (isMTrk) {
                    val curTrackIdx = trackIndex++
                    sawMTrk = true
                    var p = pos + 8
                    var absTick = 0L
                    var runningStatus = 0
                    while (p < chunkEnd) {
                        val deltaRes = readVarLen(data, p, chunkEnd) ?: break
                        absTick += deltaRes[0].toLong()
                        p = deltaRes[1]
                        if (p >= chunkEnd) break

                        val peek = data[p].toInt() and 0xFF
                        if (peek < 0x80 && runningStatus < 0x80) break
                        val status = if (peek < 0x80) {
                            runningStatus
                        } else {
                            p++
                            runningStatus = if (peek < 0xF0) peek else 0 // Meta & SysEx cancel running status
                            peek
                        }

                        when {
                            status == 0xFF -> {
                                if (p >= chunkEnd) break
                                val metaType = data[p++].toInt() and 0xFF
                                val lenRes = readVarLen(data, p, chunkEnd) ?: break
                                val mLen = lenRes[0]
                                p = lenRes[1]
                                if (mLen < 0 || p.toLong() + mLen.toLong() > chunkEnd.toLong()) break

                                if (metaType == 0x51 && mLen == 3) {
                                    val mpqn = ((data[p].toInt() and 0xFF) shl 16) or
                                            ((data[p + 1].toInt() and 0xFF) shl 8) or
                                            (data[p + 2].toInt() and 0xFF)
                                    if (mpqn > 0) {
                                        parsedBpm = ((60_000_000 + mpqn / 2) / mpqn).coerceIn(50, 220)
                                        if (isSmpteDivision && smpteTicksPerSec > 0) {
                                            val effPpq = ((smpteTicksPerSec * 60.0) / parsedBpm).roundToInt().coerceAtLeast(24)
                                            stepTicks = (effPpq / 4).coerceAtLeast(1)
                                        }
                                    }
                                } else if (metaType == 0x03 && mLen > 0) {
                                    val txt = String(data, p, mLen, Charsets.US_ASCII)
                                    if (txt.startsWith("SENVIA_INST:")) {
                                        val instId = txt.substringAfter("SENVIA_INST:").substringBefore(';').toIntOrNull()
                                        val kitId = txt.substringAfter("KIT:", "").substringBefore(';').toIntOrNull()
                                        val arpId = txt.substringAfter("ARP:", "").substringBefore(';').toIntOrNull()
                                        val cofFlag = txt.substringAfter("COF:", "").substringBefore(';').toIntOrNull()
                                        if (instId != null) {
                                            val p0 = EngineEarMidiEngine.InstrumentPreset.fromId(instId)
                                            parsedInst = p0
                                            for (k in 0 until EngineEarMidiEngine.NUM_PAGES) {
                                                parsedPages[k] = p0
                                                parsedLayerPages[0][k] = p0
                                            }
                                            restoredExactTag = true
                                        }
                                        val pInstRaw = txt.substringAfter("PINST:", "").substringBefore(';')
                                        if (pInstRaw.isNotEmpty()) {
                                            restoredExactTag = true
                                            val toks = pInstRaw.split(',')
                                            for (k in 0 until minOf(EngineEarMidiEngine.NUM_PAGES, toks.size)) {
                                                toks[k].toIntOrNull()?.let { pid ->
                                                    val pr = EngineEarMidiEngine.InstrumentPreset.fromId(pid)
                                                    parsedPages[k] = pr
                                                    parsedLayerPages[0][k] = pr
                                                }
                                            }
                                            if (instId == null) parsedInst = parsedPages[0]
                                        }
                                        val p2Raw = txt.substringAfter("P2INST:", "").substringBefore(';')
                                        if (p2Raw.isNotEmpty()) {
                                            val toks = p2Raw.split(',')
                                            for (k in 0 until minOf(EngineEarMidiEngine.NUM_PAGES, toks.size)) {
                                                toks[k].toIntOrNull()?.let { pid ->
                                                    parsedLayerPages[1][k] = EngineEarMidiEngine.InstrumentPreset.fromId(pid)
                                                }
                                            }
                                        }
                                        val p3Raw = txt.substringAfter("P3INST:", "").substringBefore(';')
                                        if (p3Raw.isNotEmpty()) {
                                            val toks = p3Raw.split(',')
                                            for (k in 0 until minOf(EngineEarMidiEngine.NUM_PAGES, toks.size)) {
                                                toks[k].toIntOrNull()?.let { pid ->
                                                    parsedLayerPages[2][k] = EngineEarMidiEngine.InstrumentPreset.fromId(pid)
                                                }
                                            }
                                        }
                                        val voicRaw = txt.substringAfter("VOIC:", "").substringBefore(';')
                                        if (voicRaw.isNotEmpty()) {
                                            val toks = voicRaw.split(',')
                                            for (k in 0 until minOf(EngineEarMidiEngine.SYNTH_VOICE_COUNT, toks.size)) {
                                                toks[k].toIntOrNull()?.let { vid ->
                                                    parsedLayerVoicings[k] = EngineEarMidiEngine.SynthChordVoicing.fromId(vid)
                                                }
                                            }
                                        }
                                        val muteRaw = txt.substringAfter("MUTE:", "").substringBefore(';')
                                        if (muteRaw.isNotEmpty()) {
                                            val toks = muteRaw.split(',')
                                            for (k in 0 until minOf(EngineEarMidiEngine.SYNTH_VOICE_COUNT, toks.size)) {
                                                parsedLayerMuted[k] = (toks[k].trim() == "1")
                                            }
                                        }
                                        val volRaw = txt.substringAfter("VOL:", "").substringBefore(';')
                                        if (volRaw.isNotEmpty()) {
                                            val toks = volRaw.split(',')
                                            for (k in 0 until minOf(EngineEarMidiEngine.SYNTH_VOICE_COUNT, toks.size)) {
                                                toks[k].toFloatOrNull()?.let { fv ->
                                                    parsedLayerVolume[k] = fv.coerceIn(0.0f, 1.25f)
                                                }
                                            }
                                        }
                                        val scRaw = txt.substringAfter("SC:", "").substringBefore(';')
                                        scRaw.toFloatOrNull()?.let { scVal ->
                                            parsedSidechain = scVal.coerceIn(0f, 1f)
                                        }
                                        for (gi in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                                            val gKey = "G${gi + 1}:"
                                            val gRaw = txt.substringAfter(gKey, "").substringBefore(';')
                                            if (gRaw.isNotEmpty()) {
                                                hasExplicitGateTag[gi] = true
                                                val gToks = gRaw.split(',')
                                                for (k in 0 until minOf(EngineEarMidiEngine.TOTAL_STEPS, gToks.size)) {
                                                    gToks[k].toIntOrNull()?.let { gv ->
                                                        parsedLayerGates[gi][k] = gv.coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                                                    }
                                                }
                                            }
                                        }
                                        if (kitId != null) parsedKit = EngineEarMidiEngine.DrumKitPreset.fromId(kitId)
                                        if (arpId != null) parsedArp = EngineEarMidiEngine.ArpMode.fromId(arpId)
                                        if (cofFlag != null) parsedCutoffEnabled = (cofFlag != 0)
                                    }
                                }
                                p += mLen
                            }
                            status == 0xF0 || status == 0xF7 -> {
                                val lenRes = readVarLen(data, p, chunkEnd) ?: break
                                val sLen = lenRes[0]
                                p = lenRes[1]
                                if (sLen < 0 || p.toLong() + sLen.toLong() > chunkEnd.toLong()) break
                                p += sLen
                            }
                            (status and 0xF0) == 0xC0 -> {
                                if (p >= chunkEnd) break
                                val prog = data[p++].toInt() and 0x7F
                                val ch = status and 0x0F
                                if (!restoredExactTag && ch != 9) {
                                    val streamKey = (curTrackIdx shl 4) or ch
                                    extStreamProgram.putIfAbsent(streamKey, prog)
                                    val targetLayer = if (ch in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) ch else 0
                                    val preset = EngineEarMidiEngine.InstrumentPreset.fromGmProgram(prog)
                                    val rawStep = ((absTick + stepTicks / 2) / stepTicks).toInt()
                                    if (rawStep < EngineEarMidiEngine.TOTAL_STEPS) {
                                        val pageIdx = (rawStep / EngineEarMidiEngine.STEPS_PER_PAGE)
                                            .coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
                                        if (!gmProgramSeenPerLayer[targetLayer]) {
                                            gmProgramSeenPerLayer[targetLayer] = true
                                            for (pg in pageIdx until EngineEarMidiEngine.NUM_PAGES) {
                                                parsedLayerPages[targetLayer][pg] = preset
                                                if (targetLayer == 0) parsedPages[pg] = preset
                                            }
                                            if (targetLayer == 0) parsedInst = preset
                                        } else {
                                            for (pg in pageIdx until EngineEarMidiEngine.NUM_PAGES) {
                                                parsedLayerPages[targetLayer][pg] = preset
                                                if (targetLayer == 0) parsedPages[pg] = preset
                                            }
                                        }
                                    }
                                }
                            }
                            (status and 0xF0) == 0x90 -> {
                                if (p + 2 > chunkEnd) break
                                val note = data[p++].toInt() and 0x7F
                                val vel = data[p++].toInt() and 0x7F
                                val ch = status and 0x0F
                                if (vel == 0) {
                                    if (ch != 9) {
                                        val streamKey = (curTrackIdx shl 4) or ch
                                        commitStreamNoteDuration(streamKey, note, absTick)
                                        val targetLayer = if (ch in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) ch else 0
                                        commitExternalNoteDuration(targetLayer, note, absTick)
                                    }
                                } else {
                                    val rawStep = ((absTick + stepTicks / 2) / stepTicks).toInt()
                                    if (rawStep in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
                                        if (ch == 9) {
                                            val exactIdx = GM_DRUM_NOTES.indexOfFirst { it == note }
                                            val dIdx = if (exactIdx >= 0) exactIdx else when (note) {
                                                35, 36 -> 0 // Kick / Acoustic Bass Drum
                                                38, 40 -> 1 // Acoustic / Electric Snare
                                                42, 44, 51, 59 -> 2 // Closed / Pedal Hat / Ride
                                                46, 49, 52, 55, 57 -> 3 // Open Hat / Crash Cymbal
                                                39, 54, 58 -> 4 // Hand Clap / Tambourine
                                                37, 75, 76, 77 -> 5 // Side Stick / Rim / Woodblock
                                                41, 43, 45, 47, 48, 50 -> 6 // Low / Mid / High Toms
                                                else -> 7 // Cowbell / Shaker / Aux Perc
                                            }
                                            parsedGrid[dIdx][rawStep] = true
                                        } else {
                                            val streamKey = (curTrackIdx shl 4) or ch
                                            commitStreamNoteDuration(streamKey, note, absTick)
                                            extStreamNotes.getOrPut(streamKey) { LinkedHashMap() }[rawStep] = note
                                            extStreamStartTick.getOrPut(streamKey) { LongArray(128) { -1L } }[note] = absTick
                                            extStreamStartStep.getOrPut(streamKey) { IntArray(128) { -1 } }[note] = rawStep
                                            val targetLayer = if (ch in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) ch else 0
                                            commitExternalNoteDuration(targetLayer, note, absTick)
                                            parsedLayerNotes[targetLayer][rawStep] = note
                                            activeNoteStartTick[targetLayer][note] = absTick
                                            activeNoteStartStep[targetLayer][note] = rawStep
                                        }
                                    }
                                }
                            }
                            (status and 0xF0) == 0x80 -> {
                                if (p + 2 > chunkEnd) break
                                val note = data[p++].toInt() and 0x7F
                                p++ // release velocity
                                val ch = status and 0x0F
                                if (ch != 9) {
                                    val streamKey = (curTrackIdx shl 4) or ch
                                    commitStreamNoteDuration(streamKey, note, absTick)
                                    val targetLayer = if (ch in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) ch else 0
                                    commitExternalNoteDuration(targetLayer, note, absTick)
                                }
                            }
                            (status and 0xF0) == 0xB0 -> {
                                if (p + 2 > chunkEnd) break
                                val ccNum = data[p++].toInt() and 0x7F
                                val ccVal = data[p++].toInt() and 0x7F
                                if (ccNum == 74 && (status and 0x0F) != 9) {
                                    val rawStep = ((absTick + stepTicks / 2) / stepTicks).toInt()
                                    if (rawStep in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
                                        parsedCutoffs[rawStep] = (ccVal / 127f).coerceIn(0.05f, 1.0f)
                                    }
                                }
                            }
                            (status and 0xF0) == 0xA0 || (status and 0xF0) == 0xE0 -> {
                                if (p + 2 > chunkEnd) break
                                p += 2
                            }
                            (status and 0xF0) == 0xD0 -> {
                                if (p + 1 > chunkEnd) break
                                p += 1
                            }
                            else -> break
                        }
                    }
                }
                pos = chunkEnd
            }

            if (!sawMTrk) return null
            // External SMF Type-1 multi-track register separation: prevents tracks sharing channel 0 from overwriting V1 BASS!
            if (!restoredExactTag && extStreamNotes.size > 1) {
                for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                    parsedLayerNotes[l].fill(-1)
                    parsedLayerGates[l].fill(1)
                }
                val topStreams = extStreamNotes.entries
                    .filter { it.value.isNotEmpty() }
                    .sortedByDescending { it.value.size }
                    .take(EngineEarMidiEngine.SYNTH_VOICE_COUNT)
                    .sortedBy { (_, notesMap) ->
                        val sortedPitches = notesMap.values.sorted()
                        sortedPitches[sortedPitches.size / 2]
                    }
                for ((layerIdx, entry) in topStreams.withIndex()) {
                    val streamKey = entry.key
                    val gatesMap = extStreamGates[streamKey]
                    for ((step, note) in entry.value) {
                        if (step in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
                            parsedLayerNotes[layerIdx][step] = note
                            val g = gatesMap?.get(step) ?: 1
                            parsedLayerGates[layerIdx][step] = g.coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                        }
                    }
                    extStreamProgram[streamKey]?.let { prog ->
                        val preset = EngineEarMidiEngine.InstrumentPreset.fromGmProgram(prog)
                        for (pg in 0 until EngineEarMidiEngine.NUM_PAGES) {
                            parsedLayerPages[layerIdx][pg] = preset
                            if (layerIdx == 0) parsedPages[pg] = preset
                        }
                        if (layerIdx == 0) parsedInst = preset
                    }
                }
            }
            if (!restoredExactTag && !gmProgramSeenPerLayer[0]) {
                for (k in 0 until EngineEarMidiEngine.NUM_PAGES) {
                    parsedPages[k] = parsedInst
                    parsedLayerPages[0][k] = parsedInst
                }
            }
            MidiPatternSnapshot(
                activeInstrument = parsedInst,
                activeDrumKit = parsedKit,
                pageInstrumentsIn = parsedPages,
                bpm = parsedBpm,
                arpMode = parsedArp,
                cutoffLaneEnabled = parsedCutoffEnabled,
                drumGridIn = parsedGrid,
                synthNotesIn = parsedLayerNotes[0],
                stepCutoffNormIn = parsedCutoffs,
                synthLayerNotesIn = parsedLayerNotes,
                pageLayerInstrumentsIn = parsedLayerPages,
                synthLayerVoicingIn = parsedLayerVoicings,
                synthLayerMutedIn = parsedLayerMuted,
                synthLayerVolumeIn = parsedLayerVolume,
                sidechainAmountIn = parsedSidechain,
                synthLayerStepGatesIn = parsedLayerGates,
            )
        }.getOrNull()
    }
}
