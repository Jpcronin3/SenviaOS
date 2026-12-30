package com.senvia.workspace.audio

import android.app.AlertDialog
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Foundations of Music Composition ("Study the Masters First") & 6-Stage Basic Song Walkthrough.
 *
 * Teaches clean, static-free, non-overlapping production on EngineEarMidiEngine by enforcing:
 *   - Octave register separation (C2 Bass / C4 Harmony / C5 Melody)
 *   - Complementary rhythm (soprano melody breathes between downbeat chord transients)
 *   - Clean -6 dBFS gain staging (zero overdrive, zero phaser/flanger smear on starter slate)
 *   - True diatonic 4-bar cadence (I - vi - IV - V in C Major)
 */
object EngineEarMastersWalkthrough {

    data class MasterMusicPrinciple(
        val id: Int,
        val master: String,
        val title: String,
        val ruleSummary: String,
        val studioPractice: String,
    )

    data class SongWalkthroughStep(
        val stageIndex: Int,
        val badgeTitle: String,
        val masterRef: String,
        val registerHint: String,
        val coachNote: String,
        val focusVoice: Int,
    )

    val MASTERS_OF_MUSIC_STUDY: List<MasterMusicPrinciple> = listOf(
        MasterMusicPrinciple(
            1,
            "J.S. Bach (1685–1750)",
            "Counterpoint & Register Separation",
            "Give every voice its own pitch highway and rhythmic contour so melodies never mask or collide.",
            "Keep V1 BASS in C2 (MIDI 29–43), V2 KEYS in C4 (MIDI 53–60), and V3 LEAD in C5 (MIDI 69–81) — at least 1.5 octaves apart.",
        ),
        MasterMusicPrinciple(
            2,
            "W.A. Mozart & L. van Beethoven (1756–1827)",
            "Motif Economy & 4-Bar Cadence",
            "Great songs say more with fewer notes: repeat a short 4-note cell over an antecedent–consequent I–vi–IV–V arc.",
            "Build one clean bar first, then let P1 (C), P2 (Am), P3 (F), and P4 (G -> C) unfold harmonic tension and resolution.",
        ),
        MasterMusicPrinciple(
            3,
            "Frédéric Chopin & Claude Debussy (1810–1918)",
            "Open Fifth Voicings & Velocity Shading",
            "Close low-octave triads turn muddy; open fifths and octaves leave luminous room for the upper melody to supply the third.",
            "Voice V2 KEYS with 5th+8v (OPEN_FIFTH [0,7,12]) and let the melody sing the expressive 3rd (E5) and 6th (A5).",
        ),
        MasterMusicPrinciple(
            4,
            "Miles Davis, Bill Evans & Quincy Jones",
            "Pocket, Space & Sacred -6 dBFS Headroom",
            "Silence is an instrument. Placing melodic phrases off the downbeat creates groove, and headroom preserves clarity.",
            "Keep FX dry while writing (Drive 4%, Phaser 0%, Flanger 0%) and place Lead attacks on steps 2, 6, 10, 14 between kick/chord hits.",
        ),
        MasterMusicPrinciple(
            5,
            "Wendy Carlos, Kraftwerk & Jean-Michel Jarre",
            "Timbral Contrast & Clean Subtractive Path",
            "Pair warm rounded lows against clear midrange keys and crisp acoustic/bell transients so every track pops without boosting volume.",
            "Assign distinct timbres: V1 Deep Sub (pure sine/2nd), V2 Tine E-Piano (warm bell), V3 Grand Piano (articulate attack), Studio Kit.",
        ),
        MasterMusicPrinciple(
            6,
            "Duke Ellington, Herbie Hancock, Jimi Hendrix & Prince",
            "Working With Others — 128-Bar Ensemble, Breaks & Solos",
            "Great ensembles build dramatic tension with stop-time breaks, naked drums, expressive wah-guitar solos, and call-and-response. The C Major Pentatonic scale (C–D–E–G–A) weaves effortlessly over I–vi–IV–V.",
            "Run Stage 6 for 128 bars (32 banks × 4 bars): Overture, All-18 Ensemble, Prince Pocket & Drum Breaks, 24-bar Hendrix Wah Solo, Whisper Breakdown, 24-bar Prince Funk/Soaring Solo, Bass/Keys Cadenza & Grand Finale.",
        ),
    )

    val WALKTHROUGH_STEPS: List<SongWalkthroughStep> = listOf(
        SongWalkthroughStep(
            0,
            "0/6 • Clean Slate",
            "Quincy Jones / Carlos",
            "Headroom: -6 dBFS • 100 BPM • C Maj Arp",
            "Clear all 32 banks & silence playback to hear zero static. Drive 0%, Phaser/Flanger 0%, default Arp C Maj.",
            0,
        ),
        SongWalkthroughStep(
            1,
            "1/6 • Pulse & Pocket",
            "Quincy Jones / Kraftwerk",
            "Drums: Kick 0,8 • Backbeat 4,12 • Shaded Hats",
            "Start with a breathable 1-page Studio Kit groove: gentle velocity shading gives instant pocket.",
            0,
        ),
        SongWalkthroughStep(
            2,
            "2/6 • Root-Fifth Bass",
            "J.S. Bach (C2 Register)",
            "V1 BASS: MIDI 31–43 • MONO • Oct 2",
            "Anchor downbeat C2 (hold 4), leave snare beat 4 open, answer with G2 & G1 turnaround.",
            EngineEarMidiEngine.TRACK_SYNTH_MELODY,
        ),
        SongWalkthroughStep(
            3,
            "3/6 • Open Fifth Harmony",
            "Chopin / Bill Evans (C4)",
            "V2 KEYS: C4 • 5th+8v [0,7,12] • Oct 4",
            "Add warm Tine E-Piano two octaves above the bass — open fifths leave clear air for melody.",
            EngineEarMidiEngine.TRACK_SYNTH_MELODY,
        ),
        SongWalkthroughStep(
            4,
            "4/6 • Off-Beat Melody",
            "Mozart / Miles Davis (C5)",
            "V3 LEAD: Steps 2,6,10,14 • Oct 5",
            "Enter *after* chord downbeats with E5–G5–A5–G5 so every voice speaks cleanly with zero overlap.",
            EngineEarMidiEngine.TRACK_SYNTH_MELODY,
        ),
        SongWalkthroughStep(
            5,
            "5/6 • 4-Bar I–vi–IV–V Song",
            "All 5 Masters United",
            "4P Song: C • Am • F • G -> C (.MID Saved)",
            "Expand P1 into a full diatonic cadence across 4 pages with voice-led bass, keys, melody & fill.",
            EngineEarMidiEngine.TRACK_SYNTH_MELODY,
        ),
        SongWalkthroughStep(
            6,
            "6/6 • 128-Bar Hendrix & Prince",
            "Ellington / Hancock / Hendrix / Prince",
            "32 Banks • 128 Bars • 18 Voices • Solos & Breaks",
            "Full 8-movement arrangement: Overture, All-18 Ensemble, Prince Stop-Time & Drum Break, 24-bar Hendrix Wah Solo, Whisper Breakdown, 24-bar Prince Funk/Cry Solo, Bass Break, Keys Cadenza & Finale.",
            EngineEarMidiEngine.TRACK_SYNTH_MELODY,
        ),
    )

    fun sectionTitleForBank(bankIdx: Int, totalBars: Int = EngineEarMidiEngine.songLengthBars): String {
        if (totalBars < 128) return "Pattern Bank ${bankIdx + 1}"
        return when (bankIdx) {
            in 0..3 -> "I. Overture & Voice Introductions"
            in 4..7 -> "II. All 18 Voices Ensemble"
            8 -> "IIIa. Prince Stop-Time Pocket Break"
            9 -> "IIIb. Naked Drum & Clap Break + Fill"
            in 10..11 -> "IVa. Hendrix Lyrical Chord-Melody Solo"
            in 12..13 -> "IVb. Hendrix Wah-Filter Climb Solo"
            in 14..15 -> "IVc. Hendrix High-Neck Pentatonic Peak"
            in 16..17 -> "V. Whisper Breakdown (Choir & Koshi)"
            in 18..19 -> "VIa. Prince Minneapolis Funk Guitar & Brass"
            in 20..21 -> "VIb. Prince Soaring Sustained Guitar Cry"
            in 22..23 -> "VIc. Guitar ⇄ Brass/Organ Call & Response"
            24 -> "VIIa. Bass & Handclap Funk Break"
            25 -> "VIIb. Unaccompanied Keys Cadenza & Snare Riser"
            in 26..30 -> "VIIIa. Grand Finale — All Voices Reunited"
            31 -> "VIIIb. Final C Major Ensemble Resolution"
            else -> "Ensemble Bank ${bankIdx + 1}"
        }
    }

    @Volatile
    var currentStageIndex: Int = 0
        private set

    private fun clearAllBanksAndPages() {
        val eng = EngineEarMidiEngine
        for (v in 0 until 8) {
            eng.pattern[v].fill(false)
            eng.patternVelocity[v].fill(0.82f)
        }
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            eng.synthLayerNotes[l].fill(-1)
            eng.synthLayerStepGates[l].fill(1)
            eng.synthLayerMuted[l] = false
        }
        for (b in 0 until EngineEarMidiEngine.MAX_SONG_BANKS) {
            for (v in 0 until 8) {
                eng.bankPatterns[b][v].fill(false)
                eng.bankVelocities[b][v].fill(0.82f)
            }
            for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                eng.bankSynthLayerNotes[b][l].fill(-1)
                eng.bankSynthLayerStepGates[b][l].fill(1)
            }
            eng.bankSynthNotes[b].fill(-1)
            eng.bankStepCutoffs[b].fill(0.68f)
        }
        eng.stepCutoffNorm.fill(0.68f)
    }

    private fun configureCleanMasterBus() {
        val eng = EngineEarMidiEngine
        eng.bpm = 100
        eng.swingPercent = 52
        eng.activeDrumKit = EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO
        eng.arpMode = EngineEarMidiEngine.DEFAULT_ARP_MODE
        eng.avRootKeySemitone = 0
        eng.avScaleIntervals = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        eng.cutoffLaneEnabled = false
        eng.driveAmount = 0.0f
        eng.phaserAmount = 0.0f
        eng.flangerAmount = 0.0f
        eng.delayAmount = 0.03f
        eng.reverbAmount = 0.06f
        eng.sidechainAmount = 0.14f
        eng.compressorAmount = 0.52f
        eng.stereoPan = 0.0f
        eng.stutterDivision = 0
        eng.stutterFreezeLocked = false
        eng.stutterSweepEnabled = false
        eng.activeSongBank = 0
        eng.songLengthBars = 4
        eng.activePage = 0
        eng.synthLayerVolume[0] = 0.68f
        eng.synthLayerVolume[1] = 0.66f
        eng.synthLayerVolume[2] = 0.64f
        eng.synthLayerVoicing[0] = EngineEarMidiEngine.SynthChordVoicing.MONO
        eng.synthLayerVoicing[1] = EngineEarMidiEngine.SynthChordVoicing.OPEN_FIFTH
        eng.synthLayerVoicing[2] = EngineEarMidiEngine.SynthChordVoicing.MONO
        for (p in 0 until EngineEarMidiEngine.NUM_PAGES) {
            eng.pageLayerInstruments[0][p] = EngineEarMidiEngine.InstrumentPreset.DEEP_SUB_BASS
            eng.pageLayerInstruments[1][p] = EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO
            eng.pageLayerInstruments[2][p] = EngineEarMidiEngine.InstrumentPreset.GRAND_PIANO
        }
        eng.channelEqLow.fill(1.0f)
        eng.channelEqMid.fill(1.0f)
        eng.channelEqHigh.fill(1.0f)
    }

    private fun seedStudioDrumBar(pageIdx: Int, withCadenceFill: Boolean) {
        val eng = EngineEarMidiEngine
        val off = pageIdx * EngineEarMidiEngine.STEPS_PER_PAGE
        eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.90f
        eng.pattern[0][off + 8] = true; eng.patternVelocity[0][off + 8] = 0.84f
        eng.pattern[5][off + 4] = true; eng.patternVelocity[5][off + 4] = 0.72f
        eng.pattern[1][off + 4] = true; eng.patternVelocity[1][off + 4] = 0.76f
        eng.pattern[5][off + 12] = true; eng.patternVelocity[5][off + 12] = 0.76f
        eng.pattern[1][off + 12] = true; eng.patternVelocity[1][off + 12] = 0.82f
        for (st in 0..14 step 2) {
            eng.pattern[2][off + st] = true
            eng.patternVelocity[2][off + st] = if (st % 4 == 0) 0.66f else 0.42f
        }
        eng.pattern[3][off + 14] = true; eng.patternVelocity[3][off + 14] = 0.50f
        if (withCadenceFill) {
            eng.pattern[6][off + 14] = true; eng.patternVelocity[6][off + 14] = 0.66f
            eng.pattern[1][off + 15] = true; eng.patternVelocity[1][off + 15] = 0.62f
        }
    }

    private fun setNote(layer: Int, globalStep: Int, midi: Int, hold: Int) {
        EngineEarMidiEngine.synthLayerNotes[layer][globalStep] = midi
        EngineEarMidiEngine.synthLayerStepGates[layer][globalStep] = hold.coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
    }

    private fun seedBarHarmony(pageIdx: Int, bassNotes: IntArray, keyRoot: Int, leadNotes: IntArray) {
        val off = pageIdx * EngineEarMidiEngine.STEPS_PER_PAGE
        // Bass: steps 0 (hold 4), 6 (hold 2), 8 (hold 4), 14 (hold 2) -> rests on 4..5, 12..13
        setNote(0, off + 0, bassNotes[0], 4)
        setNote(0, off + 6, bassNotes[1], 2)
        setNote(0, off + 8, bassNotes[2], 4)
        setNote(0, off + 14, bassNotes[3], 2)
        // Keys (OPEN_FIFTH [0, 7, 12]): steps 0 (hold 6), 8 (hold 6) -> clean breathing room
        setNote(1, off + 0, keyRoot, 6)
        setNote(1, off + 8, keyRoot, 6)
        // Lead (complementary off-beats): steps 2 (3), 6 (2), 10 (3), 14 (2)
        setNote(2, off + 2, leadNotes[0], 3)
        setNote(2, off + 6, leadNotes[1], 2)
        setNote(2, off + 10, leadNotes[2], 3)
        setNote(2, off + 14, leadNotes[3], 2)
    }

    fun applyWalkthroughStage(stageIdx: Int, context: Context? = null, startPlayback: Boolean = true): String {
        val stage = stageIdx.coerceIn(0, WALKTHROUGH_STEPS.lastIndex)
        currentStageIndex = stage
        val eng = EngineEarMidiEngine

        synchronized(eng) {
            // Prevent a later cold-start ensureStarted() from overwriting the explicitly chosen Masters stage
            eng.currentSongRestoredFromDisk = true
            clearAllBanksAndPages()
            configureCleanMasterBus()
            eng.chainAll4Pages = (stage >= 5)
            eng.loopMode = if (stage >= 5) {
                EngineEarMidiEngine.MidiLoopMode.LOOP_SONG
            } else {
                EngineEarMidiEngine.MidiLoopMode.LOOP_PAGE
            }

            if (stage == 0) {
                eng.loadedPatternName = "Masters 0/6 — Clean -6 dBFS Slate"
                eng.activeSynthLayer = 0
                eng.activeInstrument = eng.pageLayerInstruments[0][0]
                eng.rootMidiNote = 36
                eng.keyboardOctave = 2
                eng.stopSequencerAndPad()
            } else if (stage in 1..4) {
                seedStudioDrumBar(0, withCadenceFill = false)
                val p1Bass = intArrayOf(36, 43, 36, 31)
                val p1Lead = intArrayOf(76, 79, 81, 79)
                if (stage >= 2) {
                    setNote(0, 0, p1Bass[0], 4)
                    setNote(0, 6, p1Bass[1], 2)
                    setNote(0, 8, p1Bass[2], 4)
                    setNote(0, 14, p1Bass[3], 2)
                }
                if (stage >= 3) {
                    setNote(1, 0, 60, 6)
                    setNote(1, 8, 60, 6)
                }
                if (stage >= 4) {
                    setNote(2, 2, p1Lead[0], 3)
                    setNote(2, 6, p1Lead[1], 2)
                    setNote(2, 10, p1Lead[2], 3)
                    setNote(2, 14, p1Lead[3], 2)
                }
                eng.synthLayerMuted[0] = (stage < 2)
                eng.synthLayerMuted[1] = (stage < 3)
                eng.synthLayerMuted[2] = (stage < 4)
                val layer = when (stage) {
                    1, 2 -> 0
                    3 -> 1
                    else -> 2
                }
                eng.activeSynthLayer = layer
                eng.activeInstrument = eng.pageLayerInstruments[layer][0]
                eng.keyboardOctave = when (layer) { 0 -> 2; 1 -> 4; else -> 5 }
                eng.rootMidiNote = when (layer) { 0 -> 36; 1 -> 60; else -> 76 }
                eng.loadedPatternName = "Masters ${WALKTHROUGH_STEPS[stage].badgeTitle}"
            } else if (stage == 5) {
                // Stage 5: Full 4-Bar Classical Cadence (I -> vi -> IV -> V in C Major)
                eng.songLengthBars = 4
                seedStudioDrumBar(0, withCadenceFill = false)
                seedStudioDrumBar(1, withCadenceFill = false)
                seedStudioDrumBar(2, withCadenceFill = false)
                seedStudioDrumBar(3, withCadenceFill = true)
                seedBarHarmony(0, intArrayOf(36, 43, 36, 35), 60, intArrayOf(76, 79, 81, 79)) // I  C Maj
                seedBarHarmony(1, intArrayOf(33, 40, 33, 31), 57, intArrayOf(72, 76, 79, 76)) // vi A Min
                seedBarHarmony(2, intArrayOf(29, 36, 41, 40), 53, intArrayOf(69, 72, 77, 76)) // IV F Maj
                seedBarHarmony(3, intArrayOf(31, 38, 43, 35), 55, intArrayOf(74, 71, 72, 74)) // V  G -> C
                eng.synthLayerMuted[0] = false
                eng.synthLayerMuted[1] = false
                eng.synthLayerMuted[2] = false
                eng.activeSynthLayer = 2
                eng.activeInstrument = eng.pageLayerInstruments[2][0]
                eng.keyboardOctave = 5
                eng.rootMidiNote = 76
                eng.loadedPatternName = "Masters 5/6 — I-vi-IV-V Etude"
            } else {
                // Stage 6: Working With Others — 128-Bar (32 Banks x 4 Bars) 8-Movement Ensemble
                // inspired by Ellington, Hancock, Jimi Hendrix & Prince.
                eng.songLengthBars = 128
                eng.cutoffLaneEnabled = true
                eng.arpMode = EngineEarMidiEngine.ArpMode.MAJ_PENT_ARP
                eng.avRootKeySemitone = 0
                eng.avScaleIntervals = intArrayOf(0, 2, 4, 7, 9)

                val pInst = EngineEarMidiEngine.InstrumentPreset.values()
                val bassBars = arrayOf(
                    intArrayOf(36, 43, 36, 35), // I  C Maj (C2, G2, C2, B1)
                    intArrayOf(33, 40, 33, 31), // vi A Min (A1, E2, A1, G1)
                    intArrayOf(29, 36, 41, 40), // IV F Maj (F1, C2, F2, E2)
                    intArrayOf(31, 38, 43, 35), // V  G -> C (G1, D2, G2, B1)
                )
                val keyRoots = intArrayOf(60, 57, 53, 55) // C4, A3, F3, G3 (OPEN_FIFTH)
                val pentPhrases = arrayOf(
                    intArrayOf(72, 74, 76, 79, 81, 84, 81, 79),
                    intArrayOf(81, 79, 76, 74, 72, 76, 79, 81),
                    intArrayOf(72, 76, 79, 81, 84, 81, 79, 76),
                    intArrayOf(74, 76, 79, 81, 79, 76, 74, 72),
                )
                val castCycleBass = arrayOf(
                    arrayOf(pInst[13], pInst[16], pInst[15], pInst[17]),
                    arrayOf(pInst[14], pInst[3], pInst[16], pInst[13]),
                    arrayOf(pInst[15], pInst[17], pInst[13], pInst[14]),
                    arrayOf(pInst[16], pInst[13], pInst[17], pInst[3]),
                )
                val castCycleKeys = arrayOf(
                    arrayOf(pInst[2], pInst[4], pInst[1], pInst[6]),
                    arrayOf(pInst[0], pInst[2], pInst[4], pInst[1]),
                    arrayOf(pInst[6], pInst[0], pInst[2], pInst[4]),
                    arrayOf(pInst[1], pInst[4], pInst[0], pInst[2]),
                )
                val castCycleLead = arrayOf(
                    arrayOf(pInst[5], pInst[11], pInst[8], pInst[12]),
                    arrayOf(pInst[7], pInst[10], pInst[9], pInst[1]),
                    arrayOf(pInst[10], pInst[5], pInst[12], pInst[8]),
                    arrayOf(pInst[11], pInst[7], pInst[9], pInst[5]),
                )

                fun clearWorkingBuf() {
                    for (v in 0 until 8) {
                        eng.pattern[v].fill(false)
                        eng.patternVelocity[v].fill(0.82f)
                    }
                    for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                        eng.synthLayerNotes[l].fill(-1)
                        eng.synthLayerStepGates[l].fill(1)
                    }
                    for (st in 0 until EngineEarMidiEngine.TOTAL_STEPS) {
                        eng.stepCutoffNorm[st] = 0.68f + 0.06f * sin(st * (PI / 8.0)).toFloat()
                    }
                }

                // Safely writes non-overlapping (step, midi, hold) triples within one 16-step bar
                fun writeBarPhrase(layer: Int, off: Int, vararg triples: Int) {
                    val count = triples.size / 3
                    for (i in 0 until count) {
                        val s = triples[i * 3].coerceIn(0, 15)
                        val note = triples[i * 3 + 1].coerceIn(29, 91)
                        val nextS = if (i + 1 < count) triples[(i + 1) * 3].coerceIn(s + 1, 16) else 16
                        val safeHold = triples[i * 3 + 2].coerceIn(1, (nextS - s).coerceAtLeast(1))
                        setNote(layer, off + s, note, safeHold)
                    }
                }

                fun setWahCurve(off: Int, lo: Float, hi: Float, sweepCycles: Float, phaseShift: Float) {
                    for (s in 0 until 16) {
                        val t = s / 16.0
                        val wave = (0.5 + 0.5 * sin(2.0 * PI * (sweepCycles * t) + phaseShift)).toFloat()
                        eng.stepCutoffNorm[off + s] = (lo + (hi - lo) * wave).coerceIn(0.24f, 0.95f)
                    }
                }

                fun seedFunkDrums(off: Int, withFill: Boolean, halfTime: Boolean = false) {
                    if (halfTime) {
                        eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.92f
                        eng.pattern[0][off + 10] = true; eng.patternVelocity[0][off + 10] = 0.78f
                        eng.pattern[1][off + 8] = true; eng.patternVelocity[1][off + 8] = 0.84f
                        eng.pattern[4][off + 8] = true; eng.patternVelocity[4][off + 8] = 0.80f
                        for (s in 0..14 step 2) {
                            eng.pattern[2][off + s] = true
                            eng.patternVelocity[2][off + s] = if (s % 4 == 0) 0.58f else 0.38f
                        }
                    } else {
                        eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.94f
                        eng.pattern[0][off + 6] = true; eng.patternVelocity[0][off + 6] = 0.68f
                        eng.pattern[0][off + 10] = true; eng.patternVelocity[0][off + 10] = 0.82f
                        eng.pattern[1][off + 4] = true; eng.patternVelocity[1][off + 4] = 0.84f
                        eng.pattern[1][off + 12] = true; eng.patternVelocity[1][off + 12] = 0.88f
                        eng.pattern[4][off + 4] = true; eng.patternVelocity[4][off + 4] = 0.78f
                        eng.pattern[4][off + 12] = true; eng.patternVelocity[4][off + 12] = 0.82f
                        eng.pattern[5][off + 2] = true; eng.patternVelocity[5][off + 2] = 0.50f
                        eng.pattern[5][off + 15] = true; eng.patternVelocity[5][off + 15] = 0.56f
                        for (s in 0..15) {
                            if (s % 2 == 0 || s == 7 || s == 13) {
                                eng.pattern[2][off + s] = true
                                eng.patternVelocity[2][off + s] = if (s % 4 == 0) 0.66f else 0.44f
                            }
                        }
                        eng.pattern[3][off + 14] = true; eng.patternVelocity[3][off + 14] = 0.54f
                    }
                    if (withFill) {
                        eng.pattern[6][off + 12] = true; eng.patternVelocity[6][off + 12] = 0.76f
                        eng.pattern[6][off + 13] = true; eng.patternVelocity[6][off + 13] = 0.80f
                        eng.pattern[1][off + 14] = true; eng.patternVelocity[1][off + 14] = 0.82f
                        eng.pattern[1][off + 15] = true; eng.patternVelocity[1][off + 15] = 0.90f
                    }
                }

                for (b in 0 until 32) {
                    clearWorkingBuf()
                    for (p in 0 until 4) {
                        val off = p * 16
                        val bArr = bassBars[p]
                        when (b) {
                            // I. Overture & Voice Introductions (Banks 0..3, Bars 1–16)
                            in 0..3 -> {
                                seedStudioDrumBar(p, withCadenceFill = (p == 3 && b == 3))
                                eng.pageLayerInstruments[0][p] = castCycleBass[b % 4][p]
                                eng.pageLayerInstruments[1][p] = castCycleKeys[b % 4][p]
                                eng.pageLayerInstruments[2][p] = castCycleLead[b % 4][p]
                                writeBarPhrase(0, off, 0, bArr[0], 4, 6, bArr[1], 2, 8, bArr[2], 4, 14, bArr[3], 2)
                                if (b >= 1 || p >= 1) writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                if (b == 0) {
                                    val phr = pentPhrases[p]
                                    writeBarPhrase(2, off, 2, phr[0], 3, 6, phr[2], 2, 10, phr[4], 3, 14, phr[3], 2)
                                } else {
                                    val phr = pentPhrases[(p + b) % 4]
                                    for (k in phr.indices) setNote(2, off + k * 2, phr[k], 2)
                                }
                            }

                            // II. All 18 Voices Ensemble (Banks 4..7, Bars 17–32)
                            in 4..7 -> {
                                seedStudioDrumBar(p, withCadenceFill = (p == 3))
                                if (p == 1 || p == 3) {
                                    eng.pattern[4][off + 4] = true; eng.patternVelocity[4][off + 4] = 0.72f
                                    eng.pattern[4][off + 12] = true; eng.patternVelocity[4][off + 12] = 0.78f
                                }
                                eng.pageLayerInstruments[0][p] = castCycleBass[(b + 1) % 4][p]
                                eng.pageLayerInstruments[1][p] = castCycleKeys[(b + 2) % 4][p]
                                eng.pageLayerInstruments[2][p] = castCycleLead[(b + 1) % 4][p]
                                writeBarPhrase(0, off, 0, bArr[0], 4, 6, bArr[1], 2, 8, bArr[2], 4, 12, bArr[3], 2, 14, bArr[1], 2)
                                writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                val phr = pentPhrases[(p + b) % 4]
                                if (b % 2 == 0) {
                                    for (k in phr.indices) setNote(2, off + k * 2, phr[k], 2)
                                } else {
                                    writeBarPhrase(2, off, 0, phr[0], 2, 3, phr[1], 2, 6, phr[3], 2, 8, phr[4], 3, 12, phr[6], 2, 14, phr[7], 2)
                                }
                            }

                            // IIIa. Prince Stop-Time Pocket Break (Bank 8, Bars 33–36)
                            8 -> {
                                eng.pageLayerInstruments[0][p] = pInst[17] // Pluck House Bass
                                eng.pageLayerInstruments[1][p] = pInst[6]  // Drawbar Organ
                                eng.pageLayerInstruments[2][p] = pInst[12] // Electric Guitar
                                if (p < 2) {
                                    eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.96f
                                    eng.pattern[4][off + 4] = true; eng.patternVelocity[4][off + 4] = 0.92f
                                    eng.pattern[5][off + 4] = true; eng.patternVelocity[5][off + 4] = 0.80f
                                    eng.pattern[0][off + 8] = true; eng.patternVelocity[0][off + 8] = 0.92f
                                    eng.pattern[4][off + 12] = true; eng.patternVelocity[4][off + 12] = 0.94f
                                    eng.pattern[3][off + 14] = true; eng.patternVelocity[3][off + 14] = 0.68f
                                    if (p == 0) {
                                        writeBarPhrase(2, off, 10, 76, 1, 14, 79, 1)
                                    } else {
                                        writeBarPhrase(2, off, 6, 79, 1, 10, 81, 1, 14, 84, 1)
                                    }
                                    setWahCurve(off, 0.36f, 0.86f, 2f, 0f)
                                } else {
                                    seedFunkDrums(off, withFill = (p == 3))
                                    writeBarPhrase(0, off, 0, bArr[0], 3, 6, bArr[1], 2, 10, bArr[2], 3, 14, bArr[3], 2)
                                    writeBarPhrase(1, off, 0, keyRoots[p], 4, 8, keyRoots[p], 4)
                                    writeBarPhrase(2, off, 2, 76, 2, 6, 79, 1, 10, 81, 2, 14, 76, 1)
                                    setWahCurve(off, 0.34f, 0.88f, 2f, 0.4f)
                                }
                            }

                            // IIIb. Naked Drum & Clap Break + Fill (Bank 9, Bars 37–40)
                            9 -> {
                                eng.pageLayerInstruments[0][p] = pInst[16]
                                eng.pageLayerInstruments[1][p] = pInst[2]
                                eng.pageLayerInstruments[2][p] = pInst[12]
                                eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.94f
                                eng.pattern[0][off + 8] = true; eng.patternVelocity[0][off + 8] = 0.90f
                                eng.pattern[4][off + 4] = true; eng.patternVelocity[4][off + 4] = 0.92f
                                eng.pattern[4][off + 12] = true; eng.patternVelocity[4][off + 12] = 0.95f
                                eng.pattern[5][off + 2] = true; eng.patternVelocity[5][off + 2] = 0.62f
                                eng.pattern[5][off + 10] = true; eng.patternVelocity[5][off + 10] = 0.68f
                                for (s in 0..15 step 2) {
                                    eng.pattern[2][off + s] = true
                                    eng.patternVelocity[2][off + s] = if (s % 4 == 0) 0.72f else 0.48f
                                }
                                if (p == 1 || p == 2) {
                                    eng.pattern[0][off + 6] = true; eng.patternVelocity[0][off + 6] = 0.74f
                                    eng.pattern[4][off + 14] = true; eng.patternVelocity[4][off + 14] = 0.68f
                                }
                                if (p == 2) {
                                    eng.pattern[6][off + 12] = true; eng.patternVelocity[6][off + 12] = 0.72f
                                    eng.pattern[6][off + 14] = true; eng.patternVelocity[6][off + 14] = 0.78f
                                }
                                if (p == 3) {
                                    for (s in 8..15) {
                                        val v = if (s < 12) 6 else 1
                                        eng.pattern[v][off + s] = true
                                        eng.patternVelocity[v][off + s] = (0.58f + (s - 8) * 0.055f).coerceAtMost(0.98f)
                                    }
                                    writeBarPhrase(0, off, 12, 31, 2, 14, 35, 2)
                                }
                            }

                            // IVa. Hendrix Lyrical Chord-Melody Solo (Banks 10..11, Bars 41–48)
                            in 10..11 -> {
                                seedFunkDrums(off, withFill = (b == 11 && p == 3))
                                eng.pageLayerInstruments[0][p] = if (b == 10) pInst[13] else pInst[16]
                                eng.pageLayerInstruments[1][p] = if (b == 10) pInst[2] else pInst[6]
                                eng.pageLayerInstruments[2][p] = pInst[12] // Electric Guitar
                                writeBarPhrase(0, off, 0, bArr[0], 4, 6, bArr[1], 2, 8, bArr[2], 4, 14, bArr[3], 2)
                                writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                if (b == 10) {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 72, 3, 4, 76, 3, 8, 79, 4, 13, 81, 3)
                                        1 -> writeBarPhrase(2, off, 0, 81, 4, 6, 79, 2, 8, 76, 3, 12, 74, 2, 14, 72, 2)
                                        2 -> writeBarPhrase(2, off, 2, 74, 2, 4, 76, 4, 10, 79, 2, 12, 81, 2, 14, 84, 2)
                                        else -> writeBarPhrase(2, off, 0, 84, 4, 6, 81, 2, 8, 79, 3, 12, 76, 4)
                                    }
                                    setWahCurve(off, 0.30f, 0.72f, 1.0f, p * 0.6f)
                                } else {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 76, 2, 2, 79, 2, 4, 81, 3, 8, 84, 3, 12, 81, 2, 14, 79, 2)
                                        1 -> writeBarPhrase(2, off, 0, 81, 2, 3, 84, 3, 6, 81, 2, 8, 79, 2, 10, 76, 2, 12, 74, 4)
                                        2 -> writeBarPhrase(2, off, 0, 72, 2, 4, 76, 2, 6, 79, 2, 8, 81, 4, 12, 84, 2, 14, 86, 2)
                                        else -> writeBarPhrase(2, off, 0, 86, 3, 4, 84, 2, 6, 81, 2, 8, 79, 4, 14, 76, 2)
                                    }
                                    setWahCurve(off, 0.28f, 0.80f, 1.5f, p * 0.8f)
                                }
                            }

                            // IVb. Hendrix Wah-Filter Climb Solo (Banks 12..13, Bars 49–56)
                            in 12..13 -> {
                                seedFunkDrums(off, withFill = (p == 3))
                                eng.pageLayerInstruments[0][p] = if (b == 12) pInst[14] else pInst[16]
                                eng.pageLayerInstruments[1][p] = if (p % 2 == 0) pInst[6] else pInst[4]
                                eng.pageLayerInstruments[2][p] = pInst[12] // Electric Guitar
                                writeBarPhrase(0, off, 0, bArr[0], 3, 4, bArr[0], 2, 6, bArr[1], 2, 8, bArr[2], 4, 12, bArr[3], 2, 14, bArr[1], 2)
                                writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                if (b == 12) {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 74, 2, 2, 76, 1, 4, 79, 2, 6, 81, 2, 8, 84, 2, 11, 81, 1, 12, 84, 2, 14, 86, 2)
                                        1 -> writeBarPhrase(2, off, 0, 86, 2, 2, 84, 1, 4, 81, 2, 6, 79, 1, 8, 81, 2, 10, 84, 2, 12, 86, 2, 14, 88, 2)
                                        2 -> writeBarPhrase(2, off, 0, 84, 2, 3, 81, 1, 4, 84, 2, 6, 86, 2, 8, 88, 3, 12, 86, 2, 14, 84, 2)
                                        else -> writeBarPhrase(2, off, 0, 86, 2, 2, 84, 2, 4, 81, 2, 6, 79, 2, 8, 81, 2, 10, 84, 2, 12, 86, 4)
                                    }
                                    setWahCurve(off, 0.24f, 0.90f, 2.0f, p * 0.5f)
                                } else {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 76, 1, 2, 79, 1, 4, 81, 2, 6, 84, 1, 8, 86, 2, 10, 88, 2, 12, 86, 2, 14, 84, 2)
                                        1 -> writeBarPhrase(2, off, 0, 81, 2, 2, 84, 1, 4, 86, 2, 6, 88, 2, 8, 86, 2, 11, 84, 1, 12, 81, 2, 14, 84, 2)
                                        2 -> writeBarPhrase(2, off, 0, 84, 1, 2, 86, 1, 4, 88, 2, 6, 86, 2, 8, 84, 2, 10, 86, 2, 12, 88, 4)
                                        else -> writeBarPhrase(2, off, 0, 88, 2, 2, 86, 2, 4, 84, 1, 6, 81, 1, 8, 84, 2, 10, 86, 2, 12, 88, 2, 14, 91, 2)
                                    }
                                    setWahCurve(off, 0.24f, 0.95f, 3.0f, p * 0.7f)
                                }
                            }

                            // IVc. Hendrix High-Neck Pentatonic Peak (Banks 14..15, Bars 57–64)
                            in 14..15 -> {
                                seedFunkDrums(off, withFill = (p == 3 || b == 15))
                                eng.pageLayerInstruments[0][p] = if (b == 14) pInst[16] else pInst[14]
                                eng.pageLayerInstruments[1][p] = pInst[6] // Drawbar Organ
                                eng.pageLayerInstruments[2][p] = pInst[12] // Electric Guitar
                                writeBarPhrase(0, off, 0, bArr[0], 3, 4, bArr[1], 2, 6, bArr[0], 2, 8, bArr[2], 3, 12, bArr[3], 2, 14, bArr[1], 2)
                                writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                if (b == 14) {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 84, 2, 2, 86, 2, 4, 88, 2, 6, 91, 2, 8, 88, 3, 12, 86, 2, 14, 84, 2)
                                        1 -> writeBarPhrase(2, off, 0, 88, 2, 3, 91, 3, 6, 88, 2, 8, 86, 2, 10, 84, 2, 12, 86, 2, 14, 88, 2)
                                        2 -> writeBarPhrase(2, off, 0, 91, 4, 6, 88, 2, 8, 86, 2, 10, 84, 2, 12, 86, 2, 14, 88, 2)
                                        else -> writeBarPhrase(2, off, 0, 86, 2, 2, 88, 2, 4, 91, 4, 10, 88, 2, 12, 86, 2, 14, 84, 2)
                                    }
                                    setWahCurve(off, 0.36f, 0.95f, 2.5f, p * 0.9f)
                                } else {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 91, 3, 4, 88, 2, 6, 86, 2, 8, 88, 2, 10, 91, 4, 14, 88, 2)
                                        1 -> writeBarPhrase(2, off, 0, 88, 2, 2, 86, 2, 4, 84, 2, 6, 86, 2, 8, 88, 2, 10, 91, 2, 12, 88, 4)
                                        2 -> writeBarPhrase(2, off, 0, 86, 2, 2, 84, 2, 4, 81, 2, 6, 84, 2, 8, 86, 2, 10, 88, 2, 12, 86, 2, 14, 84, 2)
                                        else -> writeBarPhrase(2, off, 0, 84, 4, 6, 81, 2, 8, 79, 4, 14, 76, 2)
                                    }
                                    setWahCurve(off, 0.38f, 0.95f, 2.0f, p * 0.4f)
                                }
                            }

                            // V. Whisper Breakdown — Choir & Koshi (Banks 16..17, Bars 65–72)
                            in 16..17 -> {
                                eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.56f
                                eng.pattern[5][off + 12] = true; eng.patternVelocity[5][off + 12] = 0.42f
                                eng.pattern[2][off + 4] = true; eng.patternVelocity[2][off + 4] = 0.34f
                                eng.pattern[2][off + 12] = true; eng.patternVelocity[2][off + 12] = 0.34f
                                if (b == 17 && p == 3) {
                                    eng.pattern[3][off + 14] = true; eng.patternVelocity[3][off + 14] = 0.46f
                                    eng.pattern[1][off + 15] = true; eng.patternVelocity[1][off + 15] = 0.56f
                                }
                                eng.pageLayerInstruments[0][p] = pInst[13] // Deep Sub
                                eng.pageLayerInstruments[1][p] = if (p % 2 == 0) pInst[0] else pInst[4] // Vox Choir & Warm Pad
                                eng.pageLayerInstruments[2][p] = if (b == 16) pInst[10] else pInst[8] // Koshi & Crystal Bell
                                writeBarPhrase(0, off, 0, bArr[0], 8)
                                writeBarPhrase(1, off, 0, keyRoots[p], 12)
                                val bellRoot = if (b == 16) 76 else 79
                                writeBarPhrase(2, off, 2, bellRoot + (p % 2) * 3, 4, 10, (bellRoot + 5).coerceAtMost(86), 4)
                            }

                            // VIa. Prince Minneapolis Funk Guitar & Brass (Banks 18..19, Bars 73–80)
                            in 18..19 -> {
                                seedFunkDrums(off, withFill = (b == 19 && p == 3))
                                eng.pageLayerInstruments[0][p] = if (p % 2 == 0) pInst[17] else pInst[16]
                                eng.pageLayerInstruments[1][p] = if (b == 18) pInst[2] else pInst[6]
                                eng.pageLayerInstruments[2][p] = if (p % 2 == 0) pInst[12] else pInst[7]
                                writeBarPhrase(0, off, 0, bArr[0], 2, 3, bArr[0], 1, 6, bArr[1], 2, 10, bArr[2], 2, 14, bArr[3], 2)
                                writeBarPhrase(1, off, 0, keyRoots[p], 3, 6, keyRoots[p], 2, 10, keyRoots[p], 3)
                                if (p % 2 == 0) {
                                    writeBarPhrase(2, off, 2, 76, 1, 5, 79, 1, 7, 76, 1, 10, 81, 1, 13, 84, 1, 15, 79, 1)
                                } else {
                                    writeBarPhrase(2, off, 0, 79, 2, 6, 81, 2, 12, 84, 3)
                                }
                                setWahCurve(off, 0.34f, 0.88f, 2.0f, p * 0.5f)
                            }

                            // VIb. Prince Soaring Sustained Guitar Cry (Banks 20..21, Bars 81–88)
                            in 20..21 -> {
                                seedFunkDrums(off, withFill = (b == 21 && p == 3), halfTime = true)
                                eng.pageLayerInstruments[0][p] = pInst[13] // Deep Sub
                                eng.pageLayerInstruments[1][p] = if (b == 20) pInst[4] else pInst[0] // Warm Pad / Vox Choir
                                eng.pageLayerInstruments[2][p] = pInst[12] // Electric Guitar
                                writeBarPhrase(0, off, 0, bArr[0], 8, 8, bArr[2], 6)
                                writeBarPhrase(1, off, 0, keyRoots[p], 8, 8, keyRoots[p], 6)
                                if (b == 20) {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 81, 8, 8, 84, 6)
                                        1 -> writeBarPhrase(2, off, 0, 84, 6, 8, 86, 6)
                                        2 -> writeBarPhrase(2, off, 0, 88, 8, 8, 86, 4, 12, 84, 4)
                                        else -> writeBarPhrase(2, off, 0, 86, 6, 8, 84, 4, 12, 81, 4)
                                    }
                                    setWahCurve(off, 0.28f, 0.88f, 0.75f, p * 0.6f)
                                } else {
                                    when (p) {
                                        0 -> writeBarPhrase(2, off, 0, 84, 6, 6, 86, 2, 8, 88, 8)
                                        1 -> writeBarPhrase(2, off, 0, 91, 8, 8, 88, 4, 12, 86, 4)
                                        2 -> writeBarPhrase(2, off, 0, 88, 6, 6, 86, 2, 8, 84, 8)
                                        else -> writeBarPhrase(2, off, 0, 81, 6, 8, 79, 6)
                                    }
                                    setWahCurve(off, 0.30f, 0.94f, 1.0f, p * 0.8f)
                                }
                            }

                            // VIc. Guitar ⇄ Brass/Organ Call & Response (Banks 22..23, Bars 89–96)
                            in 22..23 -> {
                                seedFunkDrums(off, withFill = (b == 23 && p == 3))
                                eng.pageLayerInstruments[0][p] = if (p % 2 == 0) pInst[16] else pInst[17]
                                eng.pageLayerInstruments[1][p] = if (p % 2 == 0) pInst[2] else pInst[1]
                                eng.pageLayerInstruments[2][p] = when (p) {
                                    0, 2 -> pInst[12] // Electric Guitar CALL
                                    1 -> pInst[7]     // Brass Lead RESPONSE
                                    else -> pInst[6]  // Drawbar Organ RESPONSE
                                }
                                writeBarPhrase(0, off, 0, bArr[0], 3, 6, bArr[1], 2, 8, bArr[2], 3, 14, bArr[3], 2)
                                writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                when (p) {
                                    0 -> writeBarPhrase(2, off, 0, 84, 2, 2, 86, 2, 4, 88, 3, 8, 84, 2, 12, 81, 2)
                                    1 -> writeBarPhrase(2, off, 2, 79, 2, 6, 81, 2, 10, 84, 4)
                                    2 -> writeBarPhrase(2, off, 0, 86, 2, 3, 88, 2, 6, 84, 2, 8, 86, 4, 12, 88, 2)
                                    else -> writeBarPhrase(2, off, 0, 81, 3, 4, 79, 3, 8, 76, 4, 13, 79, 3)
                                }
                                if (p % 2 == 0) {
                                    setWahCurve(off, 0.32f, 0.92f, 2.0f, 0.2f)
                                }
                            }

                            // VIIa. Bass & Handclap Funk Break (Bank 24, Bars 97–100)
                            24 -> {
                                eng.pageLayerInstruments[0][p] = if (p % 2 == 0) pInst[17] else pInst[16]
                                eng.pageLayerInstruments[1][p] = pInst[2]
                                eng.pageLayerInstruments[2][p] = pInst[12]
                                eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.92f
                                eng.pattern[0][off + 10] = true; eng.patternVelocity[0][off + 10] = 0.78f
                                eng.pattern[4][off + 4] = true; eng.patternVelocity[4][off + 4] = 0.92f
                                eng.pattern[4][off + 12] = true; eng.patternVelocity[4][off + 12] = 0.95f
                                if (p % 2 == 1) {
                                    eng.pattern[4][off + 14] = true; eng.patternVelocity[4][off + 14] = 0.70f
                                }
                                eng.pattern[5][off + 6] = true; eng.patternVelocity[5][off + 6] = 0.60f
                                eng.pattern[3][off + 14] = true; eng.patternVelocity[3][off + 14] = 0.56f
                                for (s in 0..14 step 2) {
                                    eng.pattern[2][off + s] = true
                                    eng.patternVelocity[2][off + s] = if (s % 4 == 0) 0.58f else 0.40f
                                }
                                writeBarPhrase(0, off, 0, bArr[0], 2, 3, bArr[1], 1, 6, bArr[2], 2, 9, bArr[3], 1, 10, bArr[0], 2, 13, bArr[1], 1, 14, bArr[2], 2)
                            }

                            // VIIb. Unaccompanied Keys Cadenza & Snare Riser (Bank 25, Bars 101–104)
                            25 -> {
                                eng.pageLayerInstruments[0][p] = pInst[13]
                                eng.pageLayerInstruments[1][p] = if (p % 2 == 0) pInst[1] else pInst[2]
                                eng.pageLayerInstruments[2][p] = pInst[5]
                                if (p < 2) {
                                    writeBarPhrase(1, off, 0, keyRoots[p], 4, 5, keyRoots[p], 3, 9, keyRoots[p], 3, 12, keyRoots[p], 4)
                                } else {
                                    writeBarPhrase(0, off, 0, bArr[0], 6, 8, bArr[2], 6)
                                    writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                    if (p == 2) {
                                        writeBarPhrase(2, off, 2, 76, 3, 6, 79, 3, 10, 81, 4)
                                        eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.72f
                                        eng.pattern[1][off + 8] = true; eng.patternVelocity[1][off + 8] = 0.56f
                                        eng.pattern[1][off + 12] = true; eng.patternVelocity[1][off + 12] = 0.62f
                                    } else {
                                        writeBarPhrase(2, off, 0, 79, 2, 4, 81, 2, 8, 84, 4, 12, 86, 4)
                                        for (s in 8..15) {
                                            eng.pattern[1][off + s] = true
                                            eng.patternVelocity[1][off + s] = (0.42f + (s - 8) * 0.078f).coerceAtMost(0.98f)
                                        }
                                        eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.86f
                                        eng.pattern[0][off + 8] = true; eng.patternVelocity[0][off + 8] = 0.92f
                                    }
                                }
                            }

                            // VIIIa. Grand Finale — All Voices Reunited (Banks 26..30, Bars 105–124)
                            in 26..30 -> {
                                seedFunkDrums(off, withFill = (p == 3))
                                eng.pageLayerInstruments[0][p] = castCycleBass[(b + 2) % 4][p]
                                eng.pageLayerInstruments[1][p] = castCycleKeys[(b + 1) % 4][p]
                                eng.pageLayerInstruments[2][p] = castCycleLead[(b + 3) % 4][p]
                                if (b == 30 && p == 2) eng.pageLayerInstruments[2][p] = pInst[12]
                                if (b == 30 && p == 3) eng.pageLayerInstruments[2][p] = pInst[7]
                                writeBarPhrase(0, off, 0, bArr[0], 4, 6, bArr[1], 2, 8, bArr[2], 4, 12, bArr[3], 2, 14, bArr[1], 2)
                                writeBarPhrase(1, off, 0, keyRoots[p], 6, 8, keyRoots[p], 6)
                                val phr = pentPhrases[(p + b) % 4]
                                if (b % 2 == 0) {
                                    for (k in phr.indices) setNote(2, off + k * 2, (phr[k] + if (b == 30 && k >= 4) 5 else 0).coerceAtMost(88), 2)
                                } else {
                                    writeBarPhrase(2, off, 0, phr[0], 2, 2, phr[2], 2, 6, phr[4], 2, 8, (phr[5] + 2).coerceAtMost(88), 3, 12, phr[6], 2, 14, phr[7], 2)
                                }
                            }

                            // VIIIb. Final C Major Ensemble Resolution (Bank 31, Bars 125–128)
                            else -> {
                                eng.pageLayerInstruments[0][p] = if (p < 3) pInst[16] else pInst[13]
                                eng.pageLayerInstruments[1][p] = if (p < 3) pInst[1] else pInst[4]
                                eng.pageLayerInstruments[2][p] = if (p < 3) pInst[7] else pInst[1]
                                if (p < 3) {
                                    seedStudioDrumBar(p, withCadenceFill = (p == 2))
                                    val cIdx = p + 1
                                    val rb = bassBars[cIdx]
                                    writeBarPhrase(0, off, 0, rb[0], 4, 6, rb[1], 2, 8, rb[2], 4, 14, rb[3], 2)
                                    writeBarPhrase(1, off, 0, keyRoots[cIdx], 6, 8, keyRoots[cIdx], 6)
                                    val phr = pentPhrases[cIdx]
                                    writeBarPhrase(2, off, 0, phr[0], 3, 4, phr[2], 3, 8, phr[4], 4, 14, phr[6], 2)
                                } else {
                                    eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.96f
                                    eng.pattern[5][off + 0] = true; eng.patternVelocity[5][off + 0] = 0.70f
                                    eng.pattern[3][off + 0] = true; eng.patternVelocity[3][off + 0] = 0.78f
                                    writeBarPhrase(0, off, 0, 36, 12)
                                    writeBarPhrase(1, off, 0, 60, 12)
                                    writeBarPhrase(2, off, 0, 72, 2, 2, 76, 2, 4, 84, 8)
                                }
                            }
                        }
                    }
                    eng.saveWorkingBuffersToBank(b)
                }

                // Restore Bank 0 into active working buffers so playback begins on Bar 1
                for (v in 0 until 8) {
                    System.arraycopy(eng.bankPatterns[0][v], 0, eng.pattern[v], 0, EngineEarMidiEngine.TOTAL_STEPS)
                    System.arraycopy(eng.bankVelocities[0][v], 0, eng.patternVelocity[v], 0, EngineEarMidiEngine.TOTAL_STEPS)
                }
                for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                    System.arraycopy(eng.bankSynthLayerNotes[0][l], 0, eng.synthLayerNotes[l], 0, EngineEarMidiEngine.TOTAL_STEPS)
                    System.arraycopy(eng.bankSynthLayerStepGates[0][l], 0, eng.synthLayerStepGates[l], 0, EngineEarMidiEngine.TOTAL_STEPS)
                    for (p in 0 until EngineEarMidiEngine.NUM_PAGES) {
                        eng.pageLayerInstruments[l][p] = eng.bankPageLayerInstruments[0][l][p]
                    }
                }
                System.arraycopy(eng.bankStepCutoffs[0], 0, eng.stepCutoffNorm, 0, EngineEarMidiEngine.TOTAL_STEPS)
                eng.banksInitialized = true
                eng.activeSongBank = 0
                eng.activePage = 0
                eng.synthLayerMuted[0] = false
                eng.synthLayerMuted[1] = false
                eng.synthLayerMuted[2] = false
                eng.activeSynthLayer = 2
                eng.activeInstrument = eng.pageLayerInstruments[2][0]
                eng.keyboardOctave = 5
                eng.rootMidiNote = 72
                eng.loadedPatternName = "Masters 6/6 — 128-Bar Hendrix & Prince Ensemble"
            }

            if (eng.banksInitialized && stage < 6) {
                eng.saveWorkingBuffersToBank(0)
            }
            eng.publishPatternSnapshot()
            if (context != null && stage == 5) {
                runCatching { eng.saveMidPattern(context, "00_masters_basic_song_etude", speakTts = false) }
            } else if (context != null && stage == 6) {
                runCatching {
                    val banks = (0 until 32).map { eng.captureBankSnapshot(it) }
                    val encoded = SenviaMidiCodec.encodeMultiBank(banks)
                    val dir = eng.midiPatternDir(context)
                    for (fileName in listOf(
                        "00_masters_working_with_others_128bar.mid",
                        "00_masters_working_with_others_pentatonic.mid",
                    )) {
                        val out = File(dir, fileName)
                        val tmp = File(dir, "$fileName.tmp")
                        FileOutputStream(tmp).use { fos ->
                            fos.write(encoded)
                            fos.fd.sync()
                        }
                        if (!tmp.renameTo(out)) {
                            FileOutputStream(out).use { fos ->
                                fos.write(encoded)
                                fos.fd.sync()
                            }
                            tmp.delete()
                        }
                    }
                }
            }
            if (stage > 0 && startPlayback) {
                eng.startPlayback()
            } else {
                eng.publishBus()
            }
        }
        val info = WALKTHROUGH_STEPS[stage]
        return "${info.badgeTitle} (${info.masterRef}) — ${info.coachNote}"
    }

    fun showMastersStudyDialog(context: Context, onStartWalkthrough: () -> Unit) {
        val tf = SenviaPreferences.activeTypeface(context)
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * d).roundToInt(), (10 * d).roundToInt(), (14 * d).roundToInt(), (10 * d).roundToInt())
            setBackgroundColor(0xFF061318.toInt())
        }
        for (p in MASTERS_OF_MUSIC_STUDY) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF0B2027.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (8 * d).roundToInt() }
            }
            card.addView(TextView(context).apply {
                typeface = tf; textSize = 11.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "${p.id}. ${p.master} — ${p.title}"
            })
            card.addView(TextView(context).apply {
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = p.ruleSummary
                setPadding(0, (3 * d).roundToInt(), 0, (2 * d).roundToInt())
            })
            card.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "Studio Practice: ${p.studioPractice}"
            })
            content.addView(card)
        }
        val scroll = ScrollView(context).apply { addView(content) }
        AlertDialog.Builder(context)
            .setTitle("Study the Masters of Music")
            .setView(scroll)
            .setPositiveButton("Start Step 1 (Drums)") { _, _ -> onStartWalkthrough() }
            .setNegativeButton("Close", null)
            .show()
    }

    fun buildMastersWalkthroughCard(
        context: Context,
        onStageApplied: (selectedVoice: Int) -> Unit,
    ): View {
        val tf = SenviaPreferences.activeTypeface(context)
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((9 * d).roundToInt(), (7 * d).roundToInt(), (9 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF071A21.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * d, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (6 * d).roundToInt() }
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            typeface = tf; textSize = 10.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🎼 Masters of Music & Basic Song Walkthrough"
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val coachTv = TextView(context).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (4 * d).roundToInt(), 0, (5 * d).roundToInt())
        }
        val applyBtn = Button(context)

        fun refreshCard() {
            val st = WALKTHROUGH_STEPS[currentStageIndex.coerceIn(0, WALKTHROUGH_STEPS.lastIndex)]
            coachTv.text = "${st.badgeTitle} • ${st.masterRef}\n${st.registerHint} — ${st.coachNote}"
            applyBtn.text = if (st.stageIndex == 0) "Apply Clean Slate" else "▶ Hear ${st.badgeTitle}"
        }

        fun runStage(idx: Int) {
            val clamped = idx.coerceIn(0, WALKTHROUGH_STEPS.lastIndex)
            val msg = applyWalkthroughStage(clamped, context, startPlayback = (clamped > 0))
            refreshCard()
            onStageApplied(WALKTHROUGH_STEPS[clamped].focusVoice)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }

        fun pill(lbl: String, fill: Int, stroke: Int, fg: Int, weight: Float, onClick: () -> Unit): Button =
            Button(context).apply {
                text = lbl; typeface = tf; textSize = 9.2f; isAllCaps = false; maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(fill, stroke, 8f * d, 1)
                setTextColor(fg)
                layoutParams = if (weight > 0f) {
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { rightMargin = (4 * d).roundToInt() }
                } else {
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                setOnClickListener { onClick() }
            }

        titleRow.addView(titleTv)
        titleRow.addView(pill("🎚 Tracks", 0xFF10323C.toInt(), SenviaUiChrome.PRIMARY_CYAN, SenviaUiChrome.PRIMARY_CYAN, 0f) {
            EngineEarMidiTrackEditorOverlay.open(context) { onStageApplied(EngineEarMidiEngine.TRACK_SYNTH_MELODY) }
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).rightMargin = (4 * d).roundToInt()
        })
        titleRow.addView(pill("📚 Masters", 0xFF14353E.toInt(), SenviaUiChrome.ACCENT_GOLD, SenviaUiChrome.ACCENT_GOLD, 0f) {
            showMastersStudyDialog(context) { runStage(1) }
        })
        card.addView(titleRow)
        card.addView(coachTv)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btnRow.addView(pill("◀ Prev", 0xFF0C222A.toInt(), SenviaUiChrome.BORDER_TEAL, SenviaUiChrome.TEXT_ICE, 0.72f) {
            runStage(currentStageIndex - 1)
        })
        applyBtn.apply {
            typeface = tf; textSize = 9.4f; isAllCaps = false; maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF18463F.toInt(), SenviaUiChrome.PRIMARY_CYAN, 8f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.55f).apply { rightMargin = (4 * d).roundToInt() }
            setOnClickListener { runStage(currentStageIndex) }
        }
        btnRow.addView(applyBtn)
        btnRow.addView(pill("Next ▶", 0xFF0C222A.toInt(), SenviaUiChrome.BORDER_TEAL, SenviaUiChrome.TEXT_ICE, 0.72f) {
            runStage(currentStageIndex + 1)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).rightMargin = 0
        })
        card.addView(btnRow)
        refreshCard()
        return card
    }
}
