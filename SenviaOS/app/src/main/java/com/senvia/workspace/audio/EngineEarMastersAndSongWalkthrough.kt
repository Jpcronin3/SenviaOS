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
import kotlin.math.roundToInt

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
            "Duke Ellington, Herbie Hancock & Ensemble Tradition",
            "Working With Others — Passing the Voice & Major Pentatonic Space",
            "Great ensembles share one groove by passing phrases across distinct instruments. The C Major Pentatonic scale (C–D–E–G–A) weaves smoothly over every chord of I–vi–IV–V without avoid-note tension.",
            "Run Stage 6 to bring all 18 instruments in bar-by-bar across 16 bars while a C Major Pentatonic arpeggio leads the ensemble.",
        ),
    )

    val WALKTHROUGH_STEPS: List<SongWalkthroughStep> = listOf(
        SongWalkthroughStep(
            0,
            "0/6 • Clean Slate",
            "Quincy Jones / Carlos",
            "Headroom: -6 dBFS • 100 BPM • C Maj Arp",
            "Clear all 8 banks & silence playback to hear zero static. Drive 0%, Phaser/Flanger 0%, default Arp C Maj.",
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
            "6/6 • Working With Others",
            "Ellington / Hancock Ensemble",
            "C Maj Pent Arp [C-D-E-G-A] • All 18 Voices (16 Bars)",
            "Bring the other instruments in: weave a C Major Pentatonic arpeggio while bass, keys & lead trade voices bar-by-bar across I–vi–IV–V.",
            EngineEarMidiEngine.TRACK_SYNTH_MELODY,
        ),
    )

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
        }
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
        eng.songLengthBars = 16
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
                // Stage 6: Working With Others — 16-Bar (4 Banks x 4 Bars) Ensemble Showcase
                // with C Major Pentatonic arpeggio weaving cleanly over I -> vi -> IV -> V
                eng.songLengthBars = 16
                eng.arpMode = EngineEarMidiEngine.ArpMode.MAJ_PENT_ARP
                eng.avRootKeySemitone = 0
                eng.avScaleIntervals = intArrayOf(0, 2, 4, 7, 9)
                val pentPhrases = arrayOf(
                    intArrayOf(72, 74, 76, 79, 81, 84, 81, 79), // I  C Maj Pent
                    intArrayOf(81, 79, 76, 74, 72, 76, 79, 81), // vi A Min / C Pent
                    intArrayOf(72, 76, 79, 81, 84, 81, 79, 76), // IV F Maj / C Pent
                    intArrayOf(74, 76, 79, 81, 79, 76, 74, 72), // V  G -> C Pent
                )
                val bassBars = arrayOf(
                    intArrayOf(36, 43, 36, 35),
                    intArrayOf(33, 40, 33, 31),
                    intArrayOf(29, 36, 41, 40),
                    intArrayOf(31, 38, 43, 35),
                )
                val keyRoots = intArrayOf(60, 57, 53, 55)
                val pInst = EngineEarMidiEngine.InstrumentPreset.values()
                val ensembleCast: Array<Array<Array<EngineEarMidiEngine.InstrumentPreset>>> = arrayOf(
                    arrayOf(
                        arrayOf(pInst[13], pInst[16], pInst[15], pInst[17]), // Bank 0 V1: DeepSub, Moog, FMOrgB, HousePluck
                        arrayOf(pInst[2], pInst[4], pInst[1], pInst[6]),     // Bank 0 V2: Tine, WarmPad, Grand, DrawbarOrg
                        arrayOf(pInst[5], pInst[11], pInst[8], pInst[12]),   // Bank 0 V3: KotoHarp, Marimba, CrystalBell, ElecGtr
                    ),
                    arrayOf(
                        arrayOf(pInst[14], pInst[3], pInst[16], pInst[13]),  // Bank 1 V1: Reese, Acid303, Moog, DeepSub
                        arrayOf(pInst[0], pInst[2], pInst[4], pInst[1]),     // Bank 1 V2: VoxChoir, Tine, WarmPad, Grand
                        arrayOf(pInst[7], pInst[10], pInst[9], pInst[1]),    // Bank 1 V3: BrassLead, KoshiBell, Chiptune, Grand
                    ),
                    arrayOf(
                        arrayOf(pInst[15], pInst[17], pInst[13], pInst[14]), // Bank 2 V1: FMOrgB, HousePluck, DeepSub, Reese
                        arrayOf(pInst[6], pInst[0], pInst[2], pInst[4]),     // Bank 2 V2: DrawbarOrg, VoxChoir, Tine, WarmPad
                        arrayOf(pInst[10], pInst[5], pInst[12], pInst[8]),   // Bank 2 V3: KoshiBell, KotoHarp, ElecGtr, CrystalBell
                    ),
                    arrayOf(
                        arrayOf(pInst[16], pInst[13], pInst[17], pInst[3]),  // Bank 3 V1: Moog, DeepSub, HousePluck, Acid303
                        arrayOf(pInst[1], pInst[4], pInst[0], pInst[2]),     // Bank 3 V2: Grand, WarmPad, VoxChoir, Tine
                        arrayOf(pInst[11], pInst[7], pInst[5], pInst[10]),   // Bank 3 V3: Marimba, BrassLead, KotoHarp, KoshiBell
                    ),
                )
                for (b in 0 until 4) {
                    for (v in 0 until 8) {
                        eng.pattern[v].fill(false)
                        eng.patternVelocity[v].fill(0.82f)
                    }
                    for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                        eng.synthLayerNotes[l].fill(-1)
                        eng.synthLayerStepGates[l].fill(1)
                    }
                    for (p in 0 until EngineEarMidiEngine.NUM_PAGES) {
                        seedStudioDrumBar(p, withCadenceFill = (p == 3))
                        val off = p * EngineEarMidiEngine.STEPS_PER_PAGE
                        // Bass & Keys foundation
                        val bArr = bassBars[p]
                        setNote(0, off + 0, bArr[0], 4)
                        setNote(0, off + 6, bArr[1], 2)
                        setNote(0, off + 8, bArr[2], 4)
                        setNote(0, off + 14, bArr[3], 2)
                        setNote(1, off + 0, keyRoots[p], 6)
                        setNote(1, off + 8, keyRoots[p], 6)
                        // Lead C Major Pentatonic arpeggio (8 non-overlapping 2-step notes)
                        val phr = pentPhrases[p]
                        for (k in phr.indices) {
                            setNote(2, off + k * 2, phr[k], 2)
                        }
                        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                            eng.pageLayerInstruments[l][p] = ensembleCast[b][l][p]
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
                eng.loadedPatternName = "Masters 6/6 — Working With Others (Maj Pent)"
            }

            if (eng.banksInitialized && stage < 6) {
                eng.saveWorkingBuffersToBank(0)
            }
            eng.publishPatternSnapshot()
            if (context != null && stage == 5) {
                runCatching { eng.saveMidPattern(context, "00_masters_basic_song_etude", speakTts = false) }
            } else if (context != null && stage == 6) {
                runCatching { eng.saveMidPattern(context, "00_masters_working_with_others_pentatonic", speakTts = false) }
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
                    LinearLayout.LayoutParams(0, (32 * d).roundToInt(), weight).apply { rightMargin = (4 * d).roundToInt() }
                } else {
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (30 * d).roundToInt())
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
            layoutParams = LinearLayout.LayoutParams(0, (32 * d).roundToInt(), 1.55f).apply { rightMargin = (4 * d).roundToInt() }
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
