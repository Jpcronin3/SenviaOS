package com.senvia.workspace.audio




import android.graphics.Bitmap
import android.graphics.Rect
import com.senvia.workspace.audio.StudioGenrePreset
import com.senvia.workspace.audio.MidiStepCodec
import com.senvia.workspace.audio.EngineEarEqTaper
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Engine Ear Polyphonic MIDI Studio & 8-Pad MPC Drum Kit.
 */
class EngineEarMidiWorkstationView(context: Context, private val onActivated: () -> Unit) : LinearLayout(context) {

    enum class StudioFocusMode(val label: String) {
        DRUM_FOCUS("🥁 Big Drum Kit"),
        SYNTH_KEYS_FOCUS("🎹 Keys & XY"),
        FULL_STUDIO("🎛 Full Studio"),
    }

    private val drumNames = arrayOf("KICK", "SNARE", "CH HAT", "OP HAT", "CLAP", "RIM", "FM TOM", "WOOD BLK")
    private val drumRoleHints = arrayOf("Sub Boom", "Crack", "Tight 16th", "Sizzle", "Snap", "Side Stick", "Tuned Tom", "Wood Block")
    private val drumAccentColors = intArrayOf(
        0xFF38BDF8.toInt(),
        0xFFFACC15.toInt(),
        0xFF2DD4BF.toInt(),
        0xFF34D399.toInt(),
        0xFFF472B6.toInt(),
        0xFFA78BFA.toInt(),
        0xFFFB923C.toInt(),
        0xFF60A5FA.toInt(),
    )

    private var studioFocusMode = StudioFocusMode.FULL_STUDIO
    private var selectedVoice: Int = EngineEarMidiEngine.TRACK_SYNTH_MELODY
    private var selectedStepCursor: Int = 0
    private val lastDrumHitUptimeMs = LongArray(8)
    private val layerColors = intArrayOf(
        0xFF38BDF8.toInt(), // V1 BASS (Sky)
        0xFFA78BFA.toInt(), // V2 KEYS (Violet)
        0xFF34D399.toInt(), // V3 LEAD (Emerald)
    )

    private val focusButtons = Array(StudioFocusMode.values().size) { Button(context) }
    private val layerSelectButtons = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { Button(context) }
    private val layerVoicingButtons = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { Button(context) }
    private val layerMuteButtons = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { Button(context) }
    private val kitButtons = Array(EngineEarMidiEngine.DrumKitPreset.values().size) { Button(context) }

    private class SquareMpcDrumPadButton(context: Context) : Button(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val wMode = View.MeasureSpec.getMode(widthMeasureSpec)
            val w = View.MeasureSpec.getSize(widthMeasureSpec)
            val h = View.MeasureSpec.getSize(heightMeasureSpec)
            val d = resources.displayMetrics.density.coerceAtLeast(1f)
            val maxPadH = (156f * d).roundToInt()
            val minPadH = (76f * d).roundToInt()
            if (wMode == View.MeasureSpec.EXACTLY && w > 0) {
                val padH = w.coerceIn(minOf(minPadH, w.coerceAtLeast((54f * d).roundToInt())), maxPadH)
                setMeasuredDimension(w, padH)
            } else {
                val avail = if (w > 0) w else h
                val floorSide = minOf(minPadH, avail.coerceAtLeast((54f * d).roundToInt()))
                val side = avail.coerceIn(floorSide, maxPadH)
                setMeasuredDimension(side, side)
            }
        }
    }

    private val drumPadButtons: Array<Button> = Array(8) { SquareMpcDrumPadButton(context) }
    private val pageButtons = Array(EngineEarMidiEngine.NUM_PAGES) { Button(context) }
    private val stepButtons = Array(EngineEarMidiEngine.STEPS_PER_PAGE) { Button(context) }

    private var activeProductionStage: Int = 0 // 0=Beat, 1=Bass, 2=Voice, 3=Extend/Song
    private var selectedHoldCounts: Int = 1
    private var fxDrawerExpanded: Boolean = false
    private var arpCutoffDrawerExpanded: Boolean = false
    private val prodStageButtons = Array(4) { Button(context) }

    private lateinit var drumAndInstSplitRow: LinearLayout
    private lateinit var synthKeyboardFxContainer: LinearLayout
    private lateinit var fxDrawerContainer: LinearLayout
    private lateinit var fxDrawerToggleBtn: Button
    private lateinit var arpCutoffDrawerContainer: LinearLayout
    private lateinit var arpCutoffDrawerToggleBtn: Button
    private lateinit var synthSectionContainer: LinearLayout
    private lateinit var drumSectionContainer: LinearLayout
    private lateinit var lowerDrumAndSeqRow: LinearLayout
    private lateinit var holdCountsLabelTv: TextView
    private lateinit var instMenuBtn: Button
    private lateinit var gmWaveToggleBtn: Button
    private lateinit var xyPadView: FormantXYPadView
    private lateinit var keyboardView: PianoKeyboard18View
    private lateinit var cutoffLaneView: StepCutoffLaneView
    private lateinit var arpModeBtn: Button
    private lateinit var cutoffToggleBtn: Button
    private lateinit var octLabel: TextView
    private lateinit var padTitle: TextView
    private lateinit var playBtn: Button
    private lateinit var topQuickPlayBtn: Button
    private lateinit var chainBtn: Button
    private lateinit var loopModeBtn: Button
    private lateinit var liveRecBtn: Button
    private lateinit var songBarsBtn: Button
    private lateinit var keyArpBtn: Button
    private lateinit var stepRecBtn: Button
    private lateinit var formantBypassBtn: Button
    private lateinit var songMenuBtn: Button
    private lateinit var bankMenuBtn: Button
    private lateinit var bankRowContainer: LinearLayout
    private lateinit var bpmTv: TextView
    private lateinit var topBpmBadgeTv: TextView
    private lateinit var writeTargetBannerTv: TextView
    private lateinit var patternStatusTv: TextView

    // Stored FX & 4-Channel EQ SeekBar references for deterministic state sync
    private lateinit var driveSeek: SeekBar
    private lateinit var phaserSeek: SeekBar
    private lateinit var flangerSeek: SeekBar
    private lateinit var delaySeek: SeekBar
    private lateinit var reverbSeek: SeekBar
    private lateinit var compSeek: SeekBar
    private lateinit var sidechainSeek: SeekBar
    private lateinit var panSeek: SeekBar
    private lateinit var eqLowSeek: SeekBar
    private lateinit var eqMidSeek: SeekBar
    private lateinit var eqHighSeek: SeekBar
    private lateinit var eqLowLabelTv: TextView
    private lateinit var eqMidLabelTv: TextView
    private lateinit var eqHighLabelTv: TextView

    init {
        orientation = VERTICAL
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)
        EngineEarMidiEngine.ensureStarted(context)

        // =========================================================================
        // 0A. Friendly Studio Focus Switcher + Instant Top Play/Stop & BPM Bar
        // =========================================================================
        val focusBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        for (fm in StudioFocusMode.values()) {
            val fBtn = focusButtons[fm.ordinal].apply {
                text = fm.label
                typeface = tf
                textSize = 10.2f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((8 * d).roundToInt(), (9 * d).roundToInt(), (8 * d).roundToInt(), (9 * d).roundToInt())
                layoutParams = LayoutParams(0, (40 * d).roundToInt(), 1f).apply {
                    setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                }
                setOnClickListener {
                    studioFocusMode = fm
                    if (fm == StudioFocusMode.DRUM_FOCUS && selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
                        selectedVoice = 0
                    } else if (fm == StudioFocusMode.SYNTH_KEYS_FOCUS) {
                        selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                    }
                    applyStudioFocusVisibility()
                    syncFxSlidersFromEngine()
                    updateTrackHeader()
                    refreshDrumPads(-1)
                    refreshSteps(-1)
                }
            }
            focusBar.addView(fBtn)
        }
        addView(focusBar)

        // Quick-Play, BPM & Top Clear All / Clear Track Reset Bar always visible at top!
        val topTransportRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        topQuickPlayBtn = Button(context).apply {
            typeface = tf
            textSize = 10.6f
            isAllCaps = false
            maxLines = 1
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF143C44.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f * d, 2)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (5 * d).roundToInt()
            }
            setOnClickListener { toggleMidiPlayback() }
        }
        topTransportRow.addView(topQuickPlayBtn)

        topBpmBadgeTv = TextView(context).apply {
            typeface = tf
            textSize = 10.0f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "${EngineEarMidiEngine.bpm} BPM"
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
        }
        topTransportRow.addView(miniBtn("-", tf) { adjustBpmBy(-4) })
        topTransportRow.addView(topBpmBadgeTv)
        topTransportRow.addView(miniBtn("+", tf) { adjustBpmBy(4) })

        val spacer = View(context).apply {
            layoutParams = LayoutParams(0, 1, 1f)
        }
        topTransportRow.addView(spacer)
        topTransportRow.addView(miniBtn("Clr Track", tf) {
            EngineEarMidiEngine.clearTrackAllPages(selectedVoice)
            val clearedName = if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
                EngineEarMidiEngine.SYNTH_LAYER_LABELS[EngineEarMidiEngine.activeSynthLayer]
            } else {
                drumNames[selectedVoice]
            }
            Toast.makeText(context, "Cleared $clearedName across all pages", Toast.LENGTH_SHORT).show()
            refreshLayerMixer()
            refreshDrumPads(-1)
            refreshPagePills(-1)
            refreshSteps(-1)
            keyboardView.invalidate()
            cutoffLaneView.invalidate()
        })
        topTransportRow.addView(miniBtn("Clr All", tf) {
            EngineEarMidiEngine.clearAllTracksAllPages(clearDrums = true, clearMelody = true)
            Toast.makeText(context, "Cleared all Drum & Melody tracks across all pages", Toast.LENGTH_SHORT).show()
            refreshLayerMixer()
            refreshDrumPads(-1)
            refreshPagePills(-1)
            refreshSteps(-1)
            keyboardView.invalidate()
            cutoffLaneView.invalidate()
        }.apply {
            background = SenviaUiChrome.roundedPanel(0xFF3A1216.toInt(), Color.parseColor("#EF4444"), 10f * d, 1)
            setTextColor(Color.parseColor("#FCA5A5"))
        })
        addView(topTransportRow)
        addView(
            EngineEarMastersWalkthrough.buildMastersWalkthroughCard(context) { targetVoice ->
                selectedVoice = targetVoice
                onActivated()
                syncAllUiFromEngine()
            },
        )

        // Production Cycle 4-Stage Guided Bar: 1. Beat -> 2. Bass -> 3. Voice -> 4. Record Loop & Extend Page -> Song
        val prodCycleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val prodLabels = arrayOf("① Beat", "② Bass", "③ Voice", "④ Extend->Song")
        for (psIdx in prodLabels.indices) {
            prodStageButtons[psIdx].apply {
                text = prodLabels[psIdx]
                typeface = tf; textSize = 9.6f; isAllCaps = false; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt())
                layoutParams = LayoutParams(0, (36 * d).roundToInt(), 1f).apply {
                    if (psIdx < 3) rightMargin = (4 * d).roundToInt()
                }
                setOnClickListener {
                    activeProductionStage = psIdx
                    when (psIdx) {
                        0 -> { // Stage 1: Lay down Beat on active Page loop
                            selectedVoice = 0
                            EngineEarMidiEngine.chainAll4Pages = false
                            EngineEarMidiEngine.loopMode = EngineEarMidiEngine.MidiLoopMode.LOOP_PAGE
                            if (studioFocusMode == StudioFocusMode.SYNTH_KEYS_FOCUS) studioFocusMode = StudioFocusMode.FULL_STUDIO
                        }
                        1 -> { // Stage 2: Apply Bassline (V1 BASS)
                            selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                            EngineEarMidiEngine.keyboardOctave = 2
                            EngineEarMidiEngine.selectSynthLayer(0, context)
                            if (studioFocusMode == StudioFocusMode.DRUM_FOCUS) studioFocusMode = StudioFocusMode.FULL_STUDIO
                        }
                        2 -> { // Stage 3: Add Voice / Chords / Lead (V2 KEYS / V3 LEAD)
                            selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                            val nextL = if (EngineEarMidiEngine.activeSynthLayer == 1) 2 else 1
                            EngineEarMidiEngine.keyboardOctave = 4
                            EngineEarMidiEngine.selectSynthLayer(nextL, context)
                            if (studioFocusMode == StudioFocusMode.DRUM_FOCUS) studioFocusMode = StudioFocusMode.FULL_STUDIO
                        }
                        3 -> { // Stage 4: Extend active Page loop -> Full 4-Page Song (Hook -> Groove -> Break -> Hook)
                            val msg = EngineEarMidiEngine.extendPageToProgressiveSong(EngineEarMidiEngine.activePage)
                            if (!EngineEarMidiEngine.seqPlaying) {
                                val started = EngineEarMidiEngine.toggleSequencer()
                                syncPlayButtonLabels(started)
                                if (started) onActivated()
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                    syncAllUiFromEngine()
                }
            }
            prodCycleRow.addView(prodStageButtons[psIdx])
        }
        addView(prodCycleRow)

        // Full-Width Enlarged Loop Keys, Live Rec & Multi-Bar Song Arrangement Bar
        val arrangeRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val loopKeyHeightPx = (46 * d).roundToInt()
        val loopKeyMarginPx = (2 * d).roundToInt()

        loopModeBtn = Button(context).apply {
            typeface = tf; textSize = 10.6f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt())
            text = EngineEarMidiEngine.loopMode.label
            background = SenviaUiChrome.roundedPanel(0xFF133940.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * d, 2)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LayoutParams(0, loopKeyHeightPx, 1.15f).apply {
                setMargins(0, 0, loopKeyMarginPx, 0)
            }
            setOnClickListener {
                EngineEarMidiEngine.cycleLoopMode()
                syncLiveRecordAndBarsUi()
            }
        }
        arrangeRow.addView(loopModeBtn)

        liveRecBtn = Button(context).apply {
            typeface = tf; textSize = 10.6f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LayoutParams(0, loopKeyHeightPx, 1.15f).apply {
                setMargins(loopKeyMarginPx, 0, loopKeyMarginPx, 0)
            }
            setOnClickListener {
                val scope = EngineEarMidiEngine.cycleLiveRecordScope()
                syncLiveRecordAndBarsUi()
                if (scope != EngineEarMidiEngine.LiveRecordScope.OFF && !EngineEarMidiEngine.seqPlaying) {
                    val started = EngineEarMidiEngine.toggleSequencer()
                    syncPlayButtonLabels(started)
                    if (started) onActivated()
                }
                Toast.makeText(
                    context,
                    when (scope) {
                        EngineEarMidiEngine.LiveRecordScope.OFF -> "Live Overdub Recording OFF"
                        EngineEarMidiEngine.LiveRecordScope.REC_ONE_PAGE -> "● LIVE REC (1-Page Loop): Play drum pads or keyboard in real time!"
                        EngineEarMidiEngine.LiveRecordScope.REC_ENTIRE_SONG -> "● LIVE REC (Entire ${EngineEarMidiEngine.songLengthBars}-Bar Song): Recording live across song!"
                    },
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        arrangeRow.addView(liveRecBtn)

        songBarsBtn = Button(context).apply {
            typeface = tf; textSize = 10.5f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            text = "Bars: ${EngineEarMidiEngine.songLengthBars}"
            setPadding((6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, loopKeyHeightPx, 0.90f).apply {
                setMargins(loopKeyMarginPx, 0, loopKeyMarginPx, 0)
            }
            setOnClickListener {
                val bars = EngineEarMidiEngine.cycleSongLengthBars()
                syncLiveRecordAndBarsUi()
                Toast.makeText(
                    context,
                    "Song Length: $bars Bars (${EngineEarMidiEngine.activeBankCountForSong()} Bank(s) × 4 Pages)",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        arrangeRow.addView(songBarsBtn)

        arrangeRow.addView(Button(context).apply {
            typeface = tf; textSize = 10.5f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            text = "Save .MID"
            setPadding((6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, loopKeyHeightPx, 0.85f).apply {
                setMargins(loopKeyMarginPx, 0, 0, 0)
            }
            setOnClickListener { showSaveMidDialog() }
        })
        addView(arrangeRow)

        // Multi-Bank Menu Dialogue Selector Row (`Bank A` .. `Bank H`)
        bankRowContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        fun stepBank(delta: Int) {
            val activeCnt = EngineEarMidiEngine.activeBankCountForSong().coerceAtLeast(1)
            val next = ((EngineEarMidiEngine.activeSongBank + delta) % activeCnt + activeCnt) % activeCnt
            EngineEarMidiEngine.selectSongBank(next)
            syncAllUiFromEngine()
        }
        bankRowContainer.addView(miniBtn("◄ Bank", tf) { stepBank(-1) })
        bankMenuBtn = Button(context).apply {
            typeface = tf; textSize = 9.4f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF123138.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
            }
            setOnClickListener {
                val activeCnt = EngineEarMidiEngine.activeBankCountForSong().coerceAtLeast(1)
                val labels = Array(activeCnt) { bIdx ->
                    val mark = if (bIdx == EngineEarMidiEngine.activeSongBank) "✓ " else ""
                    val barStart = bIdx * 4 + 1
                    val barEnd = (bIdx + 1) * 4
                    val section = EngineEarMastersWalkthrough.sectionTitleForBank(bIdx)
                    "${mark}Bank ${bIdx + 1}/$activeCnt (Bars $barStart–$barEnd) • $section"
                }
                AlertDialog.Builder(context)
                    .setTitle("Select Song Bank ($activeCnt Banks × 4 Bars)")
                    .setItems(labels) { _, which ->
                        EngineEarMidiEngine.selectSongBank(which)
                        syncAllUiFromEngine()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
        bankRowContainer.addView(bankMenuBtn)
        bankRowContainer.addView(miniBtn("Bank ►", tf) { stepBank(1) })
        addView(bankRowContainer)

        writeTargetBannerTv = TextView(context).apply {
            typeface = tf
            textSize = 10.2f
            setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF123138.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f * d, 2)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
            setOnClickListener {
                selectedVoice = if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) 0 else EngineEarMidiEngine.TRACK_SYNTH_MELODY
                syncFxSlidersFromEngine()
                refreshInstrumentStrip()
                updateTrackHeader()
                refreshDrumPads(-1)
                refreshSteps(-1)
                keyboardView.invalidate()
            }
        }
        addView(writeTargetBannerTv)

        // =========================================================================
        // 1. Voice Layers & Instrument Rack (Top Synth Header Card)
        // =========================================================================
        drumAndInstSplitRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, 0, 0, (6 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Build drumSectionContainer (attached below keyboard in lowerDrumAndSeqRow alongside 16-step matrix)
        drumSectionContainer = LinearLayout(context).apply {
            orientation = VERTICAL
        }

        val drumSectionHdr = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2 * d).roundToInt(), 0, (2 * d).roundToInt(), (4 * d).roundToInt())
        }
        drumSectionHdr.addView(TextView(context).apply {
            typeface = tf
            textSize = 9.8f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "DRUMS (KIT + 8 PADS)"
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        drumSectionContainer.addView(drumSectionHdr)

        // Single full-width 1x4 Drum Kit Selector (`808 Sub` / `909 Punch` / `Studio Kit` / `Chip CR-78`)
        val kitValues = EngineEarMidiEngine.DrumKitPreset.values()
        val kitRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        for (kIdx in kitValues.indices) {
            val kit = kitValues[kIdx]
            kitRow.addView(kitButtons[kit.ordinal].apply {
                text = kit.shortTitle
                typeface = tf; textSize = 9.4f; isAllCaps = false; isSingleLine = true; maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
                layoutParams = LayoutParams(0, (32 * d).roundToInt(), 1f).apply {
                    setMargins(
                        if (kIdx == 0) 0 else (2 * d).roundToInt(),
                        0,
                        if (kIdx == kitValues.lastIndex) 0 else (2 * d).roundToInt(),
                        0,
                    )
                }
                setOnClickListener {
                    EngineEarMidiEngine.selectDrumKit(kit)
                    if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) selectedVoice = 0
                    EngineEarMidiEngine.triggerDrumVoice(selectedVoice.coerceIn(0, 7), 0.88f, true)
                    onActivated()
                    syncFxSlidersFromEngine()
                    refreshDrumKitStrip()
                    updateTrackHeader()
                    refreshDrumPads(-1)
                }
            })
        }
        drumSectionContainer.addView(kitRow)

        // Full-Width 2 rows x 4 columns MPC Drum Kit Pad Matrix spanning 100% interface width
        val padMarginPx = (3 * d).roundToInt()
        for (r in 0..1) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            for (c in 0..3) {
                val vIdx = r * 4 + c
                val padBtn = drumPadButtons[vIdx].apply {
                    typeface = tf
                    textSize = 9.6f
                    isAllCaps = false
                    gravity = Gravity.CENTER
                    minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                    setPadding((2 * d).roundToInt(), (4 * d).roundToInt(), (2 * d).roundToInt(), (4 * d).roundToInt())
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(
                            if (c == 0) 0 else padMarginPx,
                            padMarginPx,
                            if (c == 3) 0 else padMarginPx,
                            padMarginPx,
                        )
                    }
                    val padDyn = com.senvia.workspace.ui.SenviaMultiTapTracker()
                    setOnTouchListener { v, ev ->
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                                val pIdx = ev.actionIndex
                                val dyn = padDyn.registerTapDown(ev.getX(pIdx), ev.getY(pIdx), v.height.toFloat(), ev, pIdx, invertY = true)
                                val vel = dyn.velocity01.coerceIn(0.35f, 1.0f)
                                lastDrumHitUptimeMs[vIdx] = SystemClock.uptimeMillis()
                                EngineEarMidiEngine.triggerDrumVoice(vIdx, vel, true)
                                if (dyn.isDoubleTap) {
                                    v.postDelayed({
                                        if (v.isAttachedToWindow) EngineEarMidiEngine.triggerDrumVoice(vIdx, (vel * 0.72f).coerceIn(0.28f, 0.9f), false)
                                    }, 58L)
                                }
                                if (EngineEarMidiEngine.liveRecordScope != EngineEarMidiEngine.LiveRecordScope.OFF) {
                                    EngineEarMidiEngine.recordLiveDrumHit(vIdx, vel)
                                }
                                val voiceChanged = (selectedVoice != vIdx)
                                selectedVoice = vIdx
                                v.post {
                                    if (!v.isAttachedToWindow) return@post
                                    if (EngineEarMidiEngine.liveRecordScope != EngineEarMidiEngine.LiveRecordScope.OFF) {
                                        syncPlayButtonLabels(EngineEarMidiEngine.seqPlaying)
                                    }
                                    if (voiceChanged) {
                                        syncFxSlidersFromEngine()
                                        updateTrackHeader()
                                        refreshSteps(-1)
                                    }
                                    onActivated()
                                    refreshDrumPads(-1)
                                }
                                v.postDelayed({ if (v.isAttachedToWindow) refreshDrumPads(-1) }, 145L)
                                true
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                v.parent?.requestDisallowInterceptTouchEvent(false)
                                true
                            }
                            else -> false
                        }
                    }
                }
                row.addView(padBtn)
            }
            drumSectionContainer.addView(row)
        }

        // Beat & Groove Menu Dialogue Row
        val grooveMenuRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * d).roundToInt(), 0, (2 * d).roundToInt())
        }
        lateinit var grooveMenuBtn: Button
        grooveMenuBtn = Button(context).apply {
            text = "🥁 Grooves ▾"
            typeface = tf; textSize = 9.6f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF123138.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f).apply {
                rightMargin = (4 * d).roundToInt()
            }
            setOnClickListener {
                SenviaTwoLayerToolboxPopup.show(
                    context = context,
                    anchor = grooveMenuBtn,
                    title = "DRUM GROOVES & EUCLIDEAN",
                    categories = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "Starter Beats",
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            items = listOf(
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🥁 Simple 1-2 Clap + Bass" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) {
                                    EngineEarMidiEngine.seedSimpleClapBassStarterSong()
                                    selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                                    if (!EngineEarMidiEngine.seqPlaying) toggleMidiPlayback() else onActivated()
                                    syncAllUiFromEngine()
                                    Toast.makeText(context, "Loaded Simple 1-2 Clap & Bass Riff (104 BPM)", Toast.LENGTH_SHORT).show()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎧 Deep House Starter" }, accentArgb = SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                    EngineEarMidiEngine.seedDeepHouseStarterSong()
                                    selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                                    if (!EngineEarMidiEngine.seqPlaying) toggleMidiPlayback() else onActivated()
                                    syncAllUiFromEngine()
                                    Toast.makeText(context, "Loaded Deep House Starter (122 BPM)", Toast.LENGTH_SHORT).show()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚡ Breakbeat" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { applyQuickDrumGroove("SOVEREIGN_BREAK") },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎛 Electro IDM" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { applyQuickDrumGroove("ELECTRO_IDM") },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🥁 Boom Bap" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { applyQuickDrumGroove("BOOM_BAP") },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌆 Synthwave Drive" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { applyQuickDrumGroove("SYNTHWAVE_DRIVE") },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌴 Jungle Pyramid" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { applyQuickDrumGroove("JUNGLE_PYRAMID") },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎷 Jazz Swing" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { applyQuickDrumGroove("JAZZ_SWING") },
                            ),
                        ),
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "Euclidean & Reset",
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            items = listOf(
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌀 Euclidean Poly" }, accentArgb = SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) { applyQuickDrumGroove("EUCLIDEAN_POLY") },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "Euclid E(5,16) on Pad" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) {
                                    val targetVoice = selectedVoice.coerceIn(0, 7)
                                    selectedVoice = targetVoice
                                    EngineEarMidiEngine.applyEuclideanDrumPattern(targetVoice, 5)
                                    syncFxSlidersFromEngine()
                                    updateTrackHeader()
                                    refreshDrumPads(-1)
                                    refreshPagePills(-1)
                                    refreshSteps(-1)
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "Clear Drums" }, accentArgb = Color.parseColor("#EF4444"), closeOnSelect = true) { applyQuickDrumGroove("CLEAR") },
                            ),
                        ),
                    ),
                )
            }
        }
        grooveMenuRow.addView(grooveMenuBtn)
        grooveMenuRow.addView(miniBtn("Euclid E(5,16)", tf) {
            val targetVoice = selectedVoice.coerceIn(0, 7)
            selectedVoice = targetVoice
            EngineEarMidiEngine.applyEuclideanDrumPattern(targetVoice, 5)
            syncFxSlidersFromEngine()
            updateTrackHeader()
            refreshDrumPads(-1)
            refreshPagePills(-1)
            refreshSteps(-1)
            Toast.makeText(context, "Applied E(5,16) to ${drumNames[targetVoice]} (P${EngineEarMidiEngine.activePage + 1})", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
        })
        drumSectionContainer.addView(grooveMenuRow)

        // =========================================================================
        // 2. 3-Voice Layers + Synth/Bass/Acoustic Voices
        // =========================================================================
        synthSectionContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
        }

        synthSectionContainer.addView(TextView(context).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "INSTRUMENTS & PAGE VOICES (BASS / KEYS / LEAD)"
            setPadding((2 * d).roundToInt(), 0, (2 * d).roundToInt(), (4 * d).roundToInt())
        })
        for (lIdx in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            val lRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, (3 * d).roundToInt())
            }
            val selBtn = layerSelectButtons[lIdx].apply {
                typeface = tf; textSize = 9.2f; isAllCaps = false; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt())
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply {
                    rightMargin = (3 * d).roundToInt()
                }
                setOnClickListener {
                    selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                    EngineEarMidiEngine.selectSynthLayer(lIdx, context)
                    syncFxSlidersFromEngine()
                    refreshLayerMixer()
                    refreshInstrumentStrip()
                    refreshDrumPads(-1)
                    refreshPagePills(-1)
                    updateOctaveLabel()
                    updateTrackHeader()
                    refreshSteps(-1)
                    keyboardView.invalidate()
                    xyPadView.invalidate()
                }
            }
            val voicBtn = layerVoicingButtons[lIdx].apply {
                typeface = tf; textSize = 8.8f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((6 * d).roundToInt(), (5 * d).roundToInt(), (6 * d).roundToInt(), (5 * d).roundToInt())
                layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (3 * d).roundToInt()
                }
                setOnClickListener {
                    EngineEarMidiEngine.cycleSynthLayerVoicing(lIdx)
                    refreshLayerMixer()
                    updateTrackHeader()
                }
            }
            val muteBtn = layerMuteButtons[lIdx].apply {
                typeface = tf; textSize = 8.8f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((6 * d).roundToInt(), (5 * d).roundToInt(), (6 * d).roundToInt(), (5 * d).roundToInt())
                setOnClickListener {
                    EngineEarMidiEngine.toggleSynthLayerMute(lIdx)
                    refreshLayerMixer()
                    refreshPagePills(-1)
                }
            }
            lRow.addView(selBtn)
            lRow.addView(voicBtn)
            lRow.addView(muteBtn)
            synthSectionContainer.addView(lRow)
        }

        // Instrument Selection Menu Dialogue + All Specs Button
        instMenuBtn = Button(context).apply {
            typeface = tf; textSize = 10.2f; isAllCaps = false; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (10 * d).roundToInt(), (10 * d).roundToInt(), (10 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF133940.toInt(), SenviaUiChrome.ACCENT_GOLD, 11f * d, 2)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (4 * d).roundToInt()
                bottomMargin = (4 * d).roundToInt()
            }
            setOnClickListener {
                SenviaTwoLayerToolboxPopup.show(
                    context = context,
                    anchor = instMenuBtn,
                    title = "SELECT VOICE INSTRUMENT (18)",
                    initialCategoryIdx = EngineEarMidiEngine.activeInstrument.categoryIndex.coerceIn(0, 2),
                    categories = listOf(0 to "Bass (6)", 1 to "Keys (5)", 2 to "Lead (7)").map { (catId, catTitle) ->
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = catTitle,
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            items = EngineEarMidiEngine.InstrumentPreset.values().filter { it.categoryIndex == catId }.map { preset ->
                                SenviaTwoLayerToolboxPopup.ToolboxItem(
                                    labelProvider = { "${preset.shortTitle} (${preset.xyHint.take(26)})" },
                                    activeProvider = { EngineEarMidiEngine.activeLayerInstrument() == preset },
                                    accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                                    closeOnSelect = true,
                                ) {
                                    selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                                    EngineEarMidiEngine.selectInstrument(preset)
                                    onActivated()
                                    syncFxSlidersFromEngine()
                                    refreshLayerMixer()
                                    refreshInstrumentStrip()
                                    refreshDrumPads(-1)
                                    refreshPagePills(-1)
                                    updateOctaveLabel()
                                    updateTrackHeader()
                                    refreshSteps(-1)
                                    keyboardView.invalidate()
                                    xyPadView.invalidate()
                                }
                            },
                        )
                    },
                )
            }
        }
        synthSectionContainer.addView(instMenuBtn)

        val instActionRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        instActionRow.addView(miniBtn("18 Voices…", tf) { showInstrumentCatalogDialog() }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
        })
        gmWaveToggleBtn = miniBtn("🎻 GM: ON", tf) {
            val now = com.senvia.workspace.audio.SenviaGmWavetableSequencer.toggleGmWavetableMode(context)
            Toast.makeText(
                context,
                if (now) "GM Wavetable Sequencer: ON (Native Multi-Sampled)" else "GM Wavetable: OFF (Live Synth / SF2)",
                Toast.LENGTH_SHORT,
            ).show()
            refreshInstrumentStrip()
        }.apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4 * d).roundToInt() }
        }
        instActionRow.addView(gmWaveToggleBtn)
        instActionRow.addView(miniBtn("📦 Packs", tf) {
            com.senvia.workspace.audio.SenviaInstrumentPackManager.showInstrumentPacksDialog(context, tf) {
                refreshInstrumentStrip()
            }
        }.apply {
            background = SenviaUiChrome.roundedPanel(0xFF102A36.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = (4 * d).roundToInt() }
        })
        instActionRow.addView(miniBtn("■ Silence", tf) {
            EngineEarMidiEngine.stopAllAvSynthAndVoices()
            syncPlayButtonLabels(false)
            refreshDrumPads(-1)
            keyboardView.invalidate()
        }.apply {
            background = SenviaUiChrome.roundedPanel(0xFF3A1216.toInt(), Color.parseColor("#EF4444"), 10f * d, 1)
            setTextColor(Color.parseColor("#FCA5A5"))
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        synthSectionContainer.addView(instActionRow)

        drumAndInstSplitRow.addView(synthSectionContainer)
        addView(drumAndInstSplitRow)

        // =========================================================================
        // 2B. Collapsible Effects Sliders & XY Formant Directly Above Keyboard!
        // =========================================================================
        synthKeyboardFxContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val fxBarHdr = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (1 * d).roundToInt(), 0, (2 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        fxDrawerToggleBtn = Button(context).apply {
            text = if (fxDrawerExpanded) "🎛 Effects • XY • CH EQ ▴" else "🎛 Effects • XY • CH EQ ▾"
            typeface = tf; textSize = 9.6f; isAllCaps = false; isSingleLine = true; maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0
            setPadding((9 * d).roundToInt(), (4 * d).roundToInt(), (9 * d).roundToInt(), (4 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LayoutParams(0, (34 * d).roundToInt(), 1f).apply {
                rightMargin = (4 * d).roundToInt()
            }
            setOnClickListener {
                fxDrawerExpanded = !fxDrawerExpanded
                if (fxDrawerExpanded) syncFxSlidersFromEngine()
                fxDrawerContainer.visibility = if (fxDrawerExpanded) View.VISIBLE else View.GONE
                text = if (fxDrawerExpanded) "🎛 Effects • XY • CH EQ ▴" else "🎛 Effects • XY • CH EQ ▾"
            }
        }
        formantBypassBtn = Button(context).apply {
            typeface = tf; textSize = 9.4f; isAllCaps = false; isSingleLine = true; maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0
            setPadding((9 * d).roundToInt(), (4 * d).roundToInt(), (9 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (34 * d).roundToInt())
            setOnClickListener {
                EngineEarMidiEngine.toggleFormantBypass()
                syncFormantBypassButton()
                xyPadView.invalidate()
            }
        }
        syncFormantBypassButton()
        fxBarHdr.addView(fxDrawerToggleBtn)
        fxBarHdr.addView(formantBypassBtn)
        synthKeyboardFxContainer.addView(fxBarHdr)

        fxDrawerContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = if (fxDrawerExpanded) View.VISIBLE else View.GONE
            background = SenviaUiChrome.roundedPanel(0xFF08171D.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
            setPadding((8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        xyPadView = FormantXYPadView(context, onActivated)
        fxDrawerContainer.addView(
            xyPadView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (150 * d).roundToInt()).apply { bottomMargin = (6 * d).roundToInt() },
        )
        fxDrawerContainer.addView(fxRow("DRIVE", (EngineEarMidiEngine.driveAmount * 100f).roundToInt(), { driveSeek = it }) { p ->
            EngineEarMidiEngine.driveAmount = p / 100f
        })
        fxDrawerContainer.addView(fxRow("PHASER", (EngineEarMidiEngine.phaserAmount * 100f).roundToInt(), { phaserSeek = it }) { p ->
            EngineEarMidiEngine.phaserAmount = p / 100f
            EngineEarMidiEngine.phaserRateHz = 0.25f + (p / 100f) * 1.45f
        })
        fxDrawerContainer.addView(fxRow("FLANGER", (EngineEarMidiEngine.flangerAmount * 100f).roundToInt(), { flangerSeek = it }) { p ->
            EngineEarMidiEngine.flangerAmount = p / 100f
        })
        fxDrawerContainer.addView(fxRow("DELAY", (EngineEarMidiEngine.delayAmount * 100f).roundToInt(), { delaySeek = it }) { p ->
            EngineEarMidiEngine.delayAmount = p / 100f
        })
        fxDrawerContainer.addView(fxRow("REVERB", (EngineEarMidiEngine.reverbAmount * 100f).roundToInt(), { reverbSeek = it }) { p ->
            EngineEarMidiEngine.reverbAmount = p / 100f
        })
        fxDrawerContainer.addView(fxRow("COMP", (EngineEarMidiEngine.compressorAmount * 100f).roundToInt(), { compSeek = it }) { p ->
            EngineEarMidiEngine.compressorAmount = p / 100f
        })
        fxDrawerContainer.addView(fxRow("PUMP/SC", (EngineEarMidiEngine.sidechainAmount * 100f).roundToInt(), { sidechainSeek = it }) { p ->
            EngineEarMidiEngine.sidechainAmount = p / 100f
            EngineEarMidiEngine.publishPatternSnapshot()
        })
        fxDrawerContainer.addView(fxRow("PAN L/R", ((EngineEarMidiEngine.stereoPan + 1.0f) * 50f).roundToInt(), { panSeek = it }) { p ->
            EngineEarMidiEngine.stereoPan = ((p - 50) / 50f).coerceIn(-1f, 1f)
        })
        fxDrawerContainer.addView(
            fxRow(
                lbl = "EQ LOW",
                initVal = (EngineEarMidiEngine.channelEqLow[activeEqChannelForSelection()] * 50f).roundToInt(),
                bindSeek = { eqLowSeek = it },
                bindLabel = { eqLowLabelTv = it },
            ) { p ->
                val ch = activeEqChannelForSelection()
                EngineEarMidiEngine.activeEqChannel = ch
                EngineEarMidiEngine.channelEqLow[ch] = (p / 50f).coerceIn(0f, 2f)
            }
        )
        fxDrawerContainer.addView(
            fxRow(
                lbl = "EQ MID",
                initVal = (EngineEarMidiEngine.channelEqMid[activeEqChannelForSelection()] * 50f).roundToInt(),
                bindSeek = { eqMidSeek = it },
                bindLabel = { eqMidLabelTv = it },
            ) { p ->
                val ch = activeEqChannelForSelection()
                EngineEarMidiEngine.activeEqChannel = ch
                EngineEarMidiEngine.channelEqMid[ch] = (p / 50f).coerceIn(0f, 2f)
            }
        )
        fxDrawerContainer.addView(
            fxRow(
                lbl = "EQ HIGH",
                initVal = (EngineEarMidiEngine.channelEqHigh[activeEqChannelForSelection()] * 50f).roundToInt(),
                bindSeek = { eqHighSeek = it },
                bindLabel = { eqHighLabelTv = it },
            ) { p ->
                val ch = activeEqChannelForSelection()
                EngineEarMidiEngine.activeEqChannel = ch
                EngineEarMidiEngine.channelEqHigh[ch] = (p / 50f).coerceIn(0f, 2f)
            }
        )
        synthKeyboardFxContainer.addView(fxDrawerContainer)

        val octBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (1 * d).roundToInt(), 0, (2 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        octBar.addView(miniBtn("OCT -", tf) {
            EngineEarMidiEngine.shiftOctave(-1)
            updateOctaveLabel()
            keyboardView.invalidate()
        }.apply {
            isSingleLine = true; maxLines = 1
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * d).roundToInt()).apply {
                rightMargin = (4 * d).roundToInt()
            }
        })
        octBar.addView(miniBtn("OCT +", tf) {
            EngineEarMidiEngine.shiftOctave(1)
            updateOctaveLabel()
            keyboardView.invalidate()
        }.apply {
            isSingleLine = true; maxLines = 1
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * d).roundToInt()).apply {
                rightMargin = (4 * d).roundToInt()
            }
        })
        octLabel = TextView(context).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            isSingleLine = true; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
            layoutParams = LayoutParams(0, (32 * d).roundToInt(), 1f)
        }
        updateOctaveLabel()
        octBar.addView(octLabel)

        keyArpBtn = Button(context).apply {
            typeface = tf; textSize = 9.2f; isAllCaps = false; isSingleLine = true; maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * d).roundToInt()).apply {
                rightMargin = (4 * d).roundToInt()
            }
            setOnClickListener {
                EngineEarMidiEngine.keyboardArpEnabled = !EngineEarMidiEngine.keyboardArpEnabled
                if (EngineEarMidiEngine.keyboardArpEnabled && EngineEarMidiEngine.arpMode == EngineEarMidiEngine.ArpMode.OFF) {
                    EngineEarMidiEngine.arpMode = EngineEarMidiEngine.DEFAULT_ARP_MODE
                    EngineEarMidiEngine.publishPatternSnapshot()
                    if (::arpModeBtn.isInitialized) arpModeBtn.text = "${EngineEarMidiEngine.arpMode.shortLabel} ▾"
                }
                syncLiveRecordAndBarsUi()
            }
        }
        octBar.addView(keyArpBtn)

        stepRecBtn = Button(context).apply {
            typeface = tf; textSize = 9.2f; isAllCaps = false; isSingleLine = true; maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (32 * d).roundToInt())
            text = if (EngineEarMidiEngine.stepRecordArmed) "STEP-WR: ON" else "STEP-WR: OFF"
            background = SenviaUiChrome.roundedPanel(0xFF12343B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setOnClickListener {
                EngineEarMidiEngine.stepRecordArmed = !EngineEarMidiEngine.stepRecordArmed
                text = if (EngineEarMidiEngine.stepRecordArmed) "STEP-WR: ON" else "STEP-WR: OFF"
            }
        }
        octBar.addView(stepRecBtn)
        synthKeyboardFxContainer.addView(octBar)

        keyboardView = PianoKeyboard18View(context) { midiNote ->
            onActivated()
            updateOctaveLabel()
            if (EngineEarMidiEngine.liveRecordScope != EngineEarMidiEngine.LiveRecordScope.OFF) {
                selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                syncFxSlidersFromEngine()
                updateTrackHeader()
                refreshSteps(-1)
            } else if (EngineEarMidiEngine.stepRecordArmed) {
                selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                val pageOff = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE
                val targetStep = if (EngineEarMidiEngine.seqPlaying) {
                    EngineEarMidiEngine.currentStep.get().coerceIn(0, EngineEarMidiEngine.TOTAL_STEPS - 1)
                } else {
                    (pageOff + selectedStepCursor).coerceIn(0, EngineEarMidiEngine.TOTAL_STEPS - 1)
                }
                trimUpstreamTieBeforeStep(EngineEarMidiEngine.activeSynthLayer, targetStep)
                EngineEarMidiEngine.setSynthStepNote(targetStep, midiNote, selectedHoldCounts)
                if (!EngineEarMidiEngine.seqPlaying) {
                    selectedStepCursor = (selectedStepCursor + selectedHoldCounts) % EngineEarMidiEngine.STEPS_PER_PAGE
                }
                syncFxSlidersFromEngine()
                updateTrackHeader()
                refreshDrumPads(-1)
                refreshSteps(-1)
            }
        }
        keyboardView.onPolyNoteUp = {
            if (EngineEarMidiEngine.liveRecordScope != EngineEarMidiEngine.LiveRecordScope.OFF) {
                refreshSteps(-1)
            }
        }
        synthKeyboardFxContainer.addView(
            keyboardView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (148 * d).roundToInt()).apply {
                topMargin = 0
                bottomMargin = (6 * d).roundToInt()
            },
        )
        addView(synthKeyboardFxContainer)

        // =========================================================================
        // 3. Below Keyboard: Full-Width 2×4 Drum Pad Bank ABOVE Pattern Sequencer!
        // =========================================================================
        lowerDrumAndSeqRow = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.TOP
            setPadding(0, (2 * d).roundToInt(), 0, (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        drumSectionContainer.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = (6 * d).roundToInt()
        }
        lowerDrumAndSeqRow.addView(drumSectionContainer)

        val seqSectionContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val trackHeaderRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2 * d).roundToInt(), (2 * d).roundToInt(), (2 * d).roundToInt(), (3 * d).roundToInt())
        }
        padTitle = TextView(context).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        trackHeaderRow.addView(padTitle)
        trackHeaderRow.addView(miniBtn("Cycle Voice", tf) {
            selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
            val nextL = (EngineEarMidiEngine.activeSynthLayer + 1) % EngineEarMidiEngine.SYNTH_VOICE_COUNT
            EngineEarMidiEngine.selectSynthLayer(nextL, context)
            syncFxSlidersFromEngine()
            refreshLayerMixer()
            refreshInstrumentStrip()
            updateOctaveLabel()
            updateTrackHeader()
            refreshDrumPads(-1)
            refreshPagePills(-1)
            refreshSteps(-1)
            keyboardView.invalidate()
            xyPadView.invalidate()
        })
        seqSectionContainer.addView(trackHeaderRow)

        // Note Hold Counts bar (`1..16` counts) for sustaining notes across steps!
        val holdRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (1 * d).roundToInt(), 0, (4 * d).roundToInt())
        }
        holdRow.addView(miniBtn("−", tf) {
            selectedHoldCounts = (selectedHoldCounts - 1).coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
            holdCountsLabelTv.text = "Hold: ${selectedHoldCounts} cnt"
            if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
                val gStep = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE + selectedStepCursor
                if (EngineEarMidiEngine.activeLayerNotes()[gStep] >= 12) {
                    EngineEarMidiEngine.setSynthStepHoldCount(EngineEarMidiEngine.activeSynthLayer, gStep, selectedHoldCounts)
                    refreshSteps(-1)
                }
            }
        })
        holdCountsLabelTv = TextView(context).apply {
            typeface = tf; textSize = 9.4f; gravity = Gravity.CENTER
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Hold: ${selectedHoldCounts} cnt"
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        holdRow.addView(holdCountsLabelTv)
        holdRow.addView(miniBtn("+", tf) {
            selectedHoldCounts = (selectedHoldCounts + 1).coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
            holdCountsLabelTv.text = "Hold: ${selectedHoldCounts} cnt"
            if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
                val gStep = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE + selectedStepCursor
                if (EngineEarMidiEngine.activeLayerNotes()[gStep] >= 12) {
                    EngineEarMidiEngine.setSynthStepHoldCount(EngineEarMidiEngine.activeSynthLayer, gStep, selectedHoldCounts)
                    refreshSteps(-1)
                }
            }
        })
        seqSectionContainer.addView(holdRow)

        val pageRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (2 * d).roundToInt(), 0, (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val pageKeyH = (48 * d).roundToInt()
        for (pIdx in 0 until EngineEarMidiEngine.NUM_PAGES) {
            pageRow.addView(pageButtons[pIdx].apply {
                text = "P${pIdx + 1}"
                typeface = tf; textSize = 9.6f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding((3 * d).roundToInt(), (6 * d).roundToInt(), (3 * d).roundToInt(), (6 * d).roundToInt())
                layoutParams = LayoutParams(0, pageKeyH, 1.0f).apply {
                    setMargins((1 * d).roundToInt(), 0, (1 * d).roundToInt(), 0)
                }
                setOnClickListener {
                    EngineEarMidiEngine.selectPage(pIdx, context)
                    refreshLayerMixer()
                    refreshInstrumentStrip()
                    updateOctaveLabel()
                    updateTrackHeader()
                    refreshDrumPads(-1)
                    refreshPagePills(-1)
                    refreshSteps(-1)
                    keyboardView.highlightedStepCursor = selectedStepCursor
                    keyboardView.invalidate()
                    xyPadView.invalidate()
                    cutoffLaneView.invalidate()
                }
            })
        }
        chainBtn = Button(context).apply {
            typeface = tf; textSize = 9.2f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            text = if (EngineEarMidiEngine.chainAll4Pages && EngineEarMidiEngine.loopMode != EngineEarMidiEngine.MidiLoopMode.LOOP_PAGE) "4P ALL" else "1P LOOP"
            setPadding((3 * d).roundToInt(), (6 * d).roundToInt(), (3 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF133940.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * d, 2)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, pageKeyH, 0.95f).apply {
                setMargins((2 * d).roundToInt(), 0, (1 * d).roundToInt(), 0)
            }
            setOnClickListener {
                val enableAllPages = !(EngineEarMidiEngine.chainAll4Pages && EngineEarMidiEngine.loopMode != EngineEarMidiEngine.MidiLoopMode.LOOP_PAGE)
                EngineEarMidiEngine.chainAll4Pages = enableAllPages
                EngineEarMidiEngine.loopMode = if (enableAllPages) {
                    EngineEarMidiEngine.MidiLoopMode.LOOP_SONG
                } else {
                    EngineEarMidiEngine.MidiLoopMode.LOOP_PAGE
                }
                syncLiveRecordAndBarsUi()
            }
        }
        pageRow.addView(chainBtn)
        pageRow.addView(Button(context).apply {
            typeface = tf; textSize = 9.2f; isAllCaps = false; minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            text = "Dup P->"
            setPadding((3 * d).roundToInt(), (6 * d).roundToInt(), (3 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 11f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, pageKeyH, 0.85f).apply {
                setMargins((1 * d).roundToInt(), 0, 0, 0)
            }
            setOnClickListener {
                val src = EngineEarMidiEngine.activePage
                val dst = (src + 1) % EngineEarMidiEngine.NUM_PAGES
                EngineEarMidiEngine.copyPageToPage(src, dst)
                EngineEarMidiEngine.selectPage(dst, context)
                Toast.makeText(context, "Copied Page ${src + 1} -> Page ${dst + 1}", Toast.LENGTH_SHORT).show()
                syncAllUiFromEngine()
            }
        })
        seqSectionContainer.addView(pageRow)

        // Spacious 4x4 Beat-Aligned Loop Step Key Matrix next to the Horizontal 2x4 Drum Pads!
        val stepHeightPx = (58 * d).roundToInt()
        val stepMarginPx = (2 * d).roundToInt()
        for (sr in 0..3) {
            val sRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            for (sc in 0..3) {
                val st = sr * 4 + sc
                sRow.addView(stepButtons[st].apply {
                    typeface = tf
                    textSize = 10.0f
                    isAllCaps = false
                    minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                    setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
                    layoutParams = LayoutParams(0, stepHeightPx, 1f).apply {
                        setMargins(stepMarginPx, stepMarginPx, stepMarginPx, stepMarginPx)
                    }
                    setOnClickListener {
                        selectedStepCursor = st
                        val gStep = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE + st
                        if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
                            val curLayer = EngineEarMidiEngine.activeSynthLayer
                            val notesBuf = EngineEarMidiEngine.activeLayerNotes(curLayer)
                            trimUpstreamTieBeforeStep(curLayer, gStep)
                            val nextNote = if (notesBuf[gStep] >= 0) -1 else EngineEarMidiEngine.rootMidiNote
                            EngineEarMidiEngine.setSynthStepNote(gStep, nextNote, selectedHoldCounts)
                            if (nextNote >= 0) {
                                holdCountsLabelTv.text = "Hold: ${selectedHoldCounts} cnt"
                            }
                        } else {
                            EngineEarMidiEngine.toggleDrumStep(selectedVoice, gStep)
                        }
                        keyboardView.highlightedStepCursor = selectedStepCursor
                        keyboardView.invalidate()
                        updateTrackHeader()
                        refreshLayerMixer()
                        refreshDrumPads(-1)
                        refreshSteps(-1)
                    }
                    setOnLongClickListener {
                        // Long-press selects step cursor & loads existing note/hold count for non-destructive editing
                        selectedStepCursor = st
                        val gStep = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE + st
                        if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
                            val curLayer = EngineEarMidiEngine.activeSynthLayer
                            val existingNote = EngineEarMidiEngine.activeLayerNotes(curLayer)[gStep]
                            if (existingNote in 12..108) {
                                EngineEarMidiEngine.rootMidiNote = existingNote
                                selectedHoldCounts = EngineEarMidiEngine.synthLayerStepGates[curLayer][gStep]
                                    .coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                                holdCountsLabelTv.text = "Hold: ${selectedHoldCounts} cnt"
                                Toast.makeText(
                                    context,
                                    "Selected Step ${st + 1}: ${EngineEarMidiEngine.midiNoteName(existingNote)} (Hold ×$selectedHoldCounts)",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                        keyboardView.highlightedStepCursor = selectedStepCursor
                        keyboardView.invalidate()
                        updateTrackHeader()
                        refreshSteps(-1)
                        true
                    }
                })
            }
            seqSectionContainer.addView(sRow)
        }
        lowerDrumAndSeqRow.addView(seqSectionContainer)
        addView(lowerDrumAndSeqRow)

        // Collapsible Circle-of-Fifths Arpeggiator & Per-Step Filter Cutoff Modulation Matrix (200..4200 Hz)
        arpCutoffDrawerToggleBtn = Button(context).apply {
            text = if (arpCutoffDrawerExpanded) "〰 Arp & Step Filter Matrix ▴" else "〰 Arp & Step Filter Cutoff Curve ▾"
            typeface = tf; textSize = 9.6f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (6 * d).roundToInt(), (10 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0B1F26.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (4 * d).roundToInt(); bottomMargin = (4 * d).roundToInt()
            }
            setOnClickListener {
                arpCutoffDrawerExpanded = !arpCutoffDrawerExpanded
                arpCutoffDrawerContainer.visibility = if (arpCutoffDrawerExpanded) View.VISIBLE else View.GONE
                text = if (arpCutoffDrawerExpanded) "〰 Arp & Step Filter Matrix ▴" else "〰 Arp & Step Filter Cutoff Curve ▾"
            }
        }
        addView(arpCutoffDrawerToggleBtn)

        arpCutoffDrawerContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = if (arpCutoffDrawerExpanded) View.VISIBLE else View.GONE
        }
        val arpCutoffBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
        }
        arpModeBtn = Button(context).apply {
            typeface = tf; textSize = 9.5f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((9 * d).roundToInt(), (7 * d).roundToInt(), (9 * d).roundToInt(), (7 * d).roundToInt())
            text = "${EngineEarMidiEngine.arpMode.shortLabel} ▾"
            background = SenviaUiChrome.roundedPanel(0xFF143940.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply { rightMargin = (4 * d).roundToInt() }
            setOnClickListener {
                SenviaTwoLayerToolboxPopup.show(
                    context = context,
                    anchor = arpModeBtn,
                    title = "ARPEGGIATOR & 5THS MENU",
                    categories = listOf(
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "Arp Mode",
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            items = EngineEarMidiEngine.ArpMode.values().map { m ->
                                SenviaTwoLayerToolboxPopup.ToolboxItem(
                                    labelProvider = { m.shortLabel },
                                    activeProvider = { EngineEarMidiEngine.arpMode == m },
                                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                    closeOnSelect = true,
                                ) {
                                    EngineEarMidiEngine.arpMode = m
                                    EngineEarMidiEngine.keyboardArpEnabled = (m != EngineEarMidiEngine.ArpMode.OFF)
                                    EngineEarMidiEngine.publishPatternSnapshot()
                                    arpModeBtn.text = "${m.shortLabel} ▾"
                                    syncLiveRecordAndBarsUi()
                                    onActivated()
                                    cutoffLaneView.invalidate()
                                }
                            },
                        ),
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "Arp Direction",
                            accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            items = EngineEarMidiEngine.ArpDirection.values().map { dir ->
                                SenviaTwoLayerToolboxPopup.ToolboxItem(
                                    labelProvider = { "Scale Order: ${dir.label}" },
                                    activeProvider = { EngineEarMidiEngine.arpDirection == dir },
                                    accentArgb = SenviaUiChrome.ACCENT_GOLD,
                                ) {
                                    EngineEarMidiEngine.arpDirection = dir
                                    EngineEarMidiEngine.publishPatternSnapshot()
                                    onActivated()
                                }
                            },
                        ),
                        SenviaTwoLayerToolboxPopup.ToolboxCategory(
                            title = "5ths Actions",
                            accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                            items = listOf(
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "5ths Root+ (${EngineEarMidiEngine.midiNoteName(EngineEarMidiEngine.currentFifthsRootNote())})" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN) {
                                    EngineEarMidiEngine.advanceFifthsRootOffset()
                                    cutoffLaneView.invalidate()
                                },
                                SenviaTwoLayerToolboxPopup.ToolboxItem({ "Bake 5ths->4P Arpeggio" }, accentArgb = SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                    EngineEarMidiEngine.bakeCircleOfFifthsTo4Pages()
                                    selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                                    syncFxSlidersFromEngine()
                                    updateTrackHeader()
                                    refreshDrumPads(-1)
                                    refreshPagePills(-1)
                                    refreshSteps(-1)
                                    cutoffLaneView.invalidate()
                                    Toast.makeText(context, "Baked 4-Page Circle-of-Fifths", Toast.LENGTH_SHORT).show()
                                },
                            ),
                        ),
                    ),
                )
            }
        }
        arpCutoffBar.addView(arpModeBtn)
        cutoffToggleBtn = miniBtn(if (EngineEarMidiEngine.cutoffLaneEnabled) "CUTOFF: ON" else "CUTOFF: OFF", tf) {
            EngineEarMidiEngine.setCutoffLaneActive(!EngineEarMidiEngine.cutoffLaneEnabled)
            cutoffToggleBtn.text = if (EngineEarMidiEngine.cutoffLaneEnabled) "CUTOFF: ON" else "CUTOFF: OFF"
            cutoffLaneView.invalidate()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { rightMargin = (4 * d).roundToInt() }
        }
        arpCutoffBar.addView(cutoffToggleBtn)
        val curveMenuBtn = miniBtn("〰 Curve ▾", tf) {
            val shapes = arrayOf("Wave (Sine Modulation)", "Ramp (Rising Filter)", "Drop (Sub Filter)")
            val keys = arrayOf("WAVE", "RAMP", "DROP")
            AlertDialog.Builder(context)
                .setTitle("Step Filter Cutoff Shape")
                .setItems(shapes) { _, which ->
                    EngineEarMidiEngine.applyCutoffPresetShape(EngineEarMidiEngine.activePage, keys[which])
                    cutoffLaneView.invalidate()
                }
                .setNegativeButton("Close", null)
                .show()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
        }
        arpCutoffBar.addView(curveMenuBtn)
        arpCutoffDrawerContainer.addView(arpCutoffBar)

        cutoffLaneView = StepCutoffLaneView(context) { gStep, norm ->
            onActivated()
            val hz = EngineEarMidiEngine.stepCutoffHz(norm).roundToInt()
            patternStatusTv.text = "Step ${gStep + 1} Cutoff -> ${hz} Hz"
        }
        arpCutoffDrawerContainer.addView(
            cutoffLaneView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (82 * d).roundToInt()).apply { bottomMargin = (6 * d).roundToInt() },
        )
        addView(arpCutoffDrawerContainer)

        // 4. Footer Row (Menu Dialogue + Play + Extend->Song)
        val transport = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (6 * d).roundToInt(), 0, (4 * d).roundToInt())
        }
        playBtn = Button(context).apply {
            typeface = tf; textSize = 10.0f; isAllCaps = false; minHeight = 0; minimumHeight = 0
            setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF13383F.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * d, 2)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f).apply { rightMargin = (4 * d).roundToInt() }
            setOnClickListener { toggleMidiPlayback() }
        }
        bpmTv = TextView(context).apply {
            typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), 0)
            text = "${EngineEarMidiEngine.bpm} BPM"
        }
        transport.addView(playBtn)
        transport.addView(miniBtn("✨ Extend->Song", tf) {
            val msg = EngineEarMidiEngine.extendPageToProgressiveSong(EngineEarMidiEngine.activePage)
            if (!EngineEarMidiEngine.seqPlaying) toggleMidiPlayback() else onActivated()
            syncAllUiFromEngine()
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }.apply {
            background = SenviaUiChrome.roundedPanel(0xFF1A3A28.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f * d, 2)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = (4 * d).roundToInt() }
        })
        songMenuBtn = miniBtn("⚙ Song & .MID ▾", tf) {
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = songMenuBtn,
                title = "MIDI SONG, SWING & .MID FILES",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Groove & Control",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem(
                                labelProvider = { "Swing: ${EngineEarMidiEngine.swingPercent}%" },
                                accentArgb = SenviaUiChrome.ACCENT_GOLD,
                            ) {
                                EngineEarMidiEngine.cycleSwingPercent()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎚 Track & Ensemble Editor" }, accentArgb = SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                EngineEarMidiTrackEditorOverlay.open(context) { syncAllUiFromEngine() }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "Save .MID" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { showSaveMidDialog() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "Load / Play .MID" }, accentArgb = SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) { showLoadPlayMidDialog() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "■ Silence All" }, accentArgb = Color.parseColor("#EF4444"), closeOnSelect = true) {
                                EngineEarMidiEngine.stopAllAvSynthAndVoices()
                                syncPlayButtonLabels(false)
                                refreshDrumPads(-1)
                                keyboardView.invalidate()
                            },
                        ),
                    ),
                ),
            )
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.10f)
        }
        transport.addView(songMenuBtn)
        transport.addView(bpmTv)
        addView(transport)

        patternStatusTv = TextView(context).apply {
            typeface = tf; textSize = 9.6f; setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding((4 * d).roundToInt(), (2 * d).roundToInt(), (4 * d).roundToInt(), (2 * d).roundToInt())
            text = "Voice: ${EngineEarMidiEngine.activeInstrument.fullTitle} • Kit: ${EngineEarMidiEngine.activeDrumKit.shortTitle}"
        }
        addView(patternStatusTv)

        syncAllUiFromEngine()
    }

    private fun activeEqChannelForSelection(): Int =
        if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
            EngineEarMidiEngine.activeSynthLayer.coerceIn(0, 2)
        } else {
            3 // Ch4 Drums Bus EQ
        }

    private fun trimUpstreamTieBeforeStep(layerIdx: Int, targetGlobalStep: Int) {
        val l = layerIdx.coerceIn(0, EngineEarMidiEngine.SYNTH_VOICE_COUNT - 1)
        val pageStart = (targetGlobalStep / EngineEarMidiEngine.STEPS_PER_PAGE) * EngineEarMidiEngine.STEPS_PER_PAGE
        val localStep = targetGlobalStep - pageStart
        if (localStep <= 0) return
        val notes = EngineEarMidiEngine.activeLayerNotes(l)
        for (prevLocal in (localStep - 1) downTo 0) {
            val prevGlobal = pageStart + prevLocal
            if (notes[prevGlobal] >= 12) {
                val gate = EngineEarMidiEngine.synthLayerStepGates[l][prevGlobal]
                val maxAllowed = localStep - prevLocal
                if (gate > maxAllowed) {
                    EngineEarMidiEngine.setSynthStepHoldCount(l, prevGlobal, maxAllowed)
                }
                break
            }
        }
    }

    private fun syncFormantBypassButton() {
        if (!::formantBypassBtn.isInitialized) return
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val byp = EngineEarMidiEngine.formantBypass
        formantBypassBtn.text = if (byp) "🎛 Formant: BYPASS" else "🎛 Formant: ON"
        formantBypassBtn.background = SenviaUiChrome.roundedPanel(
            if (byp) 0xFF3B2610.toInt() else 0xFF0E2B32.toInt(),
            if (byp) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN,
            10f * d,
            if (byp) 2 else 1,
        )
        formantBypassBtn.setTextColor(if (byp) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
    }

    private fun syncFxSlidersFromEngine() {
        if (!::driveSeek.isInitialized) return
        driveSeek.progress = (EngineEarMidiEngine.driveAmount * 100f).roundToInt().coerceIn(0, 100)
        phaserSeek.progress = (EngineEarMidiEngine.phaserAmount * 100f).roundToInt().coerceIn(0, 100)
        flangerSeek.progress = (EngineEarMidiEngine.flangerAmount * 100f).roundToInt().coerceIn(0, 100)
        delaySeek.progress = (EngineEarMidiEngine.delayAmount * 100f).roundToInt().coerceIn(0, 100)
        reverbSeek.progress = (EngineEarMidiEngine.reverbAmount * 100f).roundToInt().coerceIn(0, 100)
        compSeek.progress = (EngineEarMidiEngine.compressorAmount * 100f).roundToInt().coerceIn(0, 100)
        sidechainSeek.progress = (EngineEarMidiEngine.sidechainAmount * 100f).roundToInt().coerceIn(0, 100)
        panSeek.progress = ((EngineEarMidiEngine.stereoPan + 1.0f) * 50f).roundToInt().coerceIn(0, 100)

        val eqCh = activeEqChannelForSelection()
        EngineEarMidiEngine.activeEqChannel = eqCh
        val chShort = when (eqCh) {
            0 -> "V1"
            1 -> "V2"
            2 -> "V3"
            else -> "DRM"
        }
        if (::eqLowLabelTv.isInitialized) eqLowLabelTv.text = "$chShort EQ L".padEnd(8)
        if (::eqMidLabelTv.isInitialized) eqMidLabelTv.text = "$chShort EQ M".padEnd(8)
        if (::eqHighLabelTv.isInitialized) eqHighLabelTv.text = "$chShort EQ H".padEnd(8)
        eqLowSeek.progress = (EngineEarMidiEngine.channelEqLow[eqCh] * 50f).roundToInt().coerceIn(0, 100)
        eqMidSeek.progress = (EngineEarMidiEngine.channelEqMid[eqCh] * 50f).roundToInt().coerceIn(0, 100)
        eqHighSeek.progress = (EngineEarMidiEngine.channelEqHigh[eqCh] * 50f).roundToInt().coerceIn(0, 100)
    }

    private fun syncAllUiFromEngine() {
        applyStudioFocusVisibility()
        syncPlayButtonLabels(EngineEarMidiEngine.seqPlaying)
        val bpmTxt = "${EngineEarMidiEngine.bpm} BPM"
        if (::bpmTv.isInitialized) bpmTv.text = bpmTxt
        if (::topBpmBadgeTv.isInitialized) topBpmBadgeTv.text = bpmTxt
        if (::arpModeBtn.isInitialized) arpModeBtn.text = "${EngineEarMidiEngine.arpMode.shortLabel} ▾"
        if (::cutoffToggleBtn.isInitialized) {
            cutoffToggleBtn.text = if (EngineEarMidiEngine.cutoffLaneEnabled) "CUTOFF: ON" else "CUTOFF: OFF"
        }
        if (::stepRecBtn.isInitialized) {
            stepRecBtn.text = if (EngineEarMidiEngine.stepRecordArmed) "STEP-WR: ON" else "STEP-WR: OFF"
        }
        syncFormantBypassButton()
        syncFxSlidersFromEngine()
        syncLiveRecordAndBarsUi()
        refreshLayerMixer()
        refreshInstrumentStrip()
        refreshDrumKitStrip()
        updateOctaveLabel()
        updateTrackHeader()
        val curPlayStep = if (EngineEarMidiEngine.seqPlaying) EngineEarMidiEngine.currentStep.get() else -1
        val curPlayPage = if (curPlayStep >= 0) curPlayStep / EngineEarMidiEngine.STEPS_PER_PAGE else -1
        refreshDrumPads(curPlayStep)
        refreshPagePills(curPlayPage)
        refreshSteps(curPlayStep)
        if (::keyboardView.isInitialized) keyboardView.invalidate()
        if (::xyPadView.isInitialized) xyPadView.invalidate()
        if (::cutoffLaneView.isInitialized) cutoffLaneView.invalidate()
    }

    private fun syncLiveRecordAndBarsUi() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        if (::loopModeBtn.isInitialized) {
            loopModeBtn.text = EngineEarMidiEngine.loopMode.label
        }
        if (::chainBtn.isInitialized) {
            val allPages = EngineEarMidiEngine.chainAll4Pages &&
                    EngineEarMidiEngine.loopMode != EngineEarMidiEngine.MidiLoopMode.LOOP_PAGE
            chainBtn.text = if (allPages) "4P ALL" else "1P LOOP"
        }
        if (::liveRecBtn.isInitialized) {
            val sc = EngineEarMidiEngine.liveRecordScope
            val recOn = sc != EngineEarMidiEngine.LiveRecordScope.OFF
            liveRecBtn.text = sc.label
            liveRecBtn.background = SenviaUiChrome.roundedPanel(
                if (recOn) 0xFF4C1118.toInt() else 0xFF1A1518.toInt(),
                if (recOn) Color.parseColor("#EF4444") else SenviaUiChrome.BORDER_TEAL,
                10f * d,
                if (recOn) 2 else 1,
            )
            liveRecBtn.setTextColor(if (recOn) Color.parseColor("#FCA5A5") else SenviaUiChrome.TEXT_ICE)
        }
        if (::songBarsBtn.isInitialized) {
            songBarsBtn.text = "Bars: ${EngineEarMidiEngine.songLengthBars}"
        }
        if (::keyArpBtn.isInitialized) {
            val arpOn = EngineEarMidiEngine.keyboardArpEnabled && EngineEarMidiEngine.arpMode != EngineEarMidiEngine.ArpMode.OFF
            keyArpBtn.text = if (arpOn) "🎹 Key Arp: ${EngineEarMidiEngine.arpMode.shortLabel}" else "🎹 Key Arp: OFF"
            keyArpBtn.background = SenviaUiChrome.roundedPanel(
                if (arpOn) 0xFF19423B.toInt() else 0xFF0C1F24.toInt(),
                if (arpOn) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                10f * d,
                if (arpOn) 2 else 1,
            )
            keyArpBtn.setTextColor(if (arpOn) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }
        val activeBanks = EngineEarMidiEngine.activeBankCountForSong()
        if (::bankRowContainer.isInitialized) {
            bankRowContainer.visibility = if (activeBanks > 1) View.VISIBLE else View.GONE
            if (::bankMenuBtn.isInitialized) {
                val curBank = EngineEarMidiEngine.activeSongBank.coerceIn(0, EngineEarMidiEngine.MAX_SONG_BANKS - 1)
                val barStart = curBank * 4 + 1
                val barEnd = (curBank + 1) * 4
                val section = EngineEarMastersWalkthrough.sectionTitleForBank(curBank)
                bankMenuBtn.text = "🗂 Bk ${curBank + 1}/$activeBanks (B$barStart–$barEnd) • $section ▾"
            }
        }
    }

    private fun toggleMidiPlayback() {
        val on = EngineEarMidiEngine.toggleSequencer()
        syncPlayButtonLabels(on)
        if (on) onActivated()
        refreshDrumPads(-1)
        refreshPagePills(-1)
        refreshSteps(-1)
        keyboardView.invalidate()
    }

    private fun syncPlayButtonLabels(playing: Boolean) {
        if (::playBtn.isInitialized) {
            playBtn.text = if (playing) "■ STOP MIDI" else "▶ PLAY MIDI"
        }
        if (::topQuickPlayBtn.isInitialized) {
            topQuickPlayBtn.text = if (playing) "■ STOP BEAT" else "▶ PLAY BEAT"
        }
    }

    private fun adjustBpmBy(delta: Int) {
        EngineEarMidiEngine.updateBpm(EngineEarMidiEngine.bpm + delta)
        val txt = "${EngineEarMidiEngine.bpm} BPM"
        if (::bpmTv.isInitialized) bpmTv.text = txt
        if (::topBpmBadgeTv.isInitialized) topBpmBadgeTv.text = txt
    }

    private fun applyStudioFocusVisibility() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        for (fm in StudioFocusMode.values()) {
            val sel = fm == studioFocusMode
            focusButtons[fm.ordinal].background = SenviaUiChrome.roundedPanel(
                if (sel) 0xFF1A4B54.toInt() else 0xFF0A1B20.toInt(),
                if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                11f * d,
                if (sel) 2 else 1,
            )
            focusButtons[fm.ordinal].setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }
        for (ps in prodStageButtons.indices) {
            val sel = (ps == activeProductionStage)
            prodStageButtons[ps].background = SenviaUiChrome.roundedPanel(
                if (sel) 0xFF18463F.toInt() else 0xFF0A1A20.toInt(),
                if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.BORDER_TEAL,
                10f * d,
                if (sel) 2 else 1,
            )
            prodStageButtons[ps].setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }
        if (::lowerDrumAndSeqRow.isInitialized) {
            lowerDrumAndSeqRow.visibility = View.VISIBLE
        }
        if (::arpCutoffDrawerToggleBtn.isInitialized) {
            arpCutoffDrawerToggleBtn.visibility = View.VISIBLE
        }
        if (::drumSectionContainer.isInitialized && ::synthSectionContainer.isInitialized) {
            val hideSynth = (studioFocusMode == StudioFocusMode.DRUM_FOCUS)
            val hideDrums = (studioFocusMode == StudioFocusMode.SYNTH_KEYS_FOCUS)
            drumSectionContainer.visibility = if (hideDrums) View.GONE else View.VISIBLE
            synthSectionContainer.visibility = if (hideSynth) View.GONE else View.VISIBLE
            if (::drumAndInstSplitRow.isInitialized) {
                drumAndInstSplitRow.visibility = if (hideSynth) View.GONE else View.VISIBLE
            }
            if (::synthKeyboardFxContainer.isInitialized) {
                synthKeyboardFxContainer.visibility = if (hideSynth) View.GONE else View.VISIBLE
            }
        }
    }

    private fun applyQuickDrumGroove(presetKey: String) {
        if (presetKey == "CLEAR") {
            EngineEarMidiEngine.clearAllTracksAllPages(clearDrums = true, clearMelody = false)
            Toast.makeText(context, "Cleared all Drum Pads across all pages", Toast.LENGTH_SHORT).show()
            updateTrackHeader()
            refreshDrumPads(-1)
            refreshPagePills(-1)
            refreshSteps(-1)
            return
        }
        val pagesToProgram = (0 until EngineEarMidiEngine.NUM_PAGES).toList()
        for (pg in pagesToProgram) {
            val base = pg * EngineEarMidiEngine.STEPS_PER_PAGE
            for (v in 0 until 8) {
                for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
                    EngineEarMidiEngine.pattern[v][base + s] = false
                    EngineEarMidiEngine.patternVelocity[v][base + s] = 0.88f
                }
            }
        }

        fun hit(pg: Int, voice: Int, step: Int, vel: Float = 0.92f) {
            val g = pg * EngineEarMidiEngine.STEPS_PER_PAGE + (step and 15)
            EngineEarMidiEngine.pattern[voice][g] = true
            EngineEarMidiEngine.patternVelocity[voice][g] = vel.coerceIn(0.35f, 1.0f)
        }

        when (presetKey) {
            "SOVEREIGN_BREAK" -> {
                EngineEarMidiEngine.selectDrumKit(EngineEarMidiEngine.DrumKitPreset.KIT_909)
                EngineEarMidiEngine.updateBpm(134)
                for (pg in 0 until 4) {
                    for (s in intArrayOf(0, 2, 10)) hit(pg, 0, s, if (s == 0) 1.0f else 0.88f)
                    if (pg % 2 == 1) hit(pg, 0, 7, 0.78f)
                    hit(pg, 1, 4, 0.98f); hit(pg, 1, 12, 0.98f)
                    hit(pg, 1, 7, 0.50f); hit(pg, 1, 9, 0.54f); hit(pg, 1, 15, 0.62f)
                    for (s in 0 until 16) {
                        if (s != 6 && s != 14) hit(pg, 2, s, if (s % 4 == 0) 0.92f else 0.55f)
                    }
                    hit(pg, 3, 6, 0.85f); hit(pg, 3, 14, 0.88f)
                    hit(pg, 5, 3, 0.72f); hit(pg, 5, 11, 0.76f)
                    if (pg == 3) {
                        hit(pg, 4, 12, 0.96f); hit(pg, 6, 13, 0.86f); hit(pg, 6, 14, 0.94f); hit(pg, 7, 15, 0.95f)
                    }
                }
            }
            "ELECTRO_IDM" -> {
                EngineEarMidiEngine.selectDrumKit(EngineEarMidiEngine.DrumKitPreset.KIT_808)
                EngineEarMidiEngine.updateBpm(128)
                for (pg in 0 until 4) {
                    for (s in intArrayOf(0, 3, 8, 11)) hit(pg, 0, s, if (s == 0 || s == 8) 1.0f else 0.82f)
                    hit(pg, 1, 4, 0.95f); hit(pg, 4, 12, 0.96f)
                    for (s in intArrayOf(0, 1, 2, 4, 6, 8, 9, 10, 12, 14, 15)) {
                        hit(pg, 2, s, if (s % 2 == 0) 0.82f else 0.46f)
                    }
                    hit(pg, 5, 5, 0.78f); hit(pg, 5, 13, 0.84f)
                    hit(pg, 6, 7, 0.80f); hit(pg, 6, 14, 0.88f)
                    hit(pg, 7, 2, 0.65f); hit(pg, 7, 10, 0.72f)
                    if (pg >= 2) { hit(pg, 3, 15, 0.86f); hit(pg, 1, 14, 0.56f) }
                }
            }
            "BOOM_BAP" -> {
                EngineEarMidiEngine.selectDrumKit(EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO)
                EngineEarMidiEngine.updateBpm(92)
                for (pg in 0 until 4) {
                    for (s in intArrayOf(0, 3, 8, 10)) hit(pg, 0, s, if (s == 0 || s == 8) 1.0f else 0.80f)
                    if (pg % 2 == 1) hit(pg, 0, 15, 0.74f)
                    for (s in intArrayOf(4, 12)) { hit(pg, 1, s, 0.98f); hit(pg, 4, s, 0.78f) }
                    hit(pg, 1, 11, 0.44f)
                    for (s in 0 until 16 step 2) hit(pg, 2, s, if (s % 4 == 0) 0.88f else 0.62f)
                    hit(pg, 2, 7, 0.48f); hit(pg, 3, 14, 0.84f)
                    hit(pg, 7, 6, 0.60f)
                    if (pg == 3) { hit(pg, 6, 13, 0.82f); hit(pg, 6, 15, 0.90f) }
                }
            }
            "EUCLIDEAN_POLY" -> {
                EngineEarMidiEngine.selectDrumKit(EngineEarMidiEngine.DrumKitPreset.KIT_909)
                EngineEarMidiEngine.updateBpm(122)
                for (pg in 0 until 4) {
                    for (s in intArrayOf(0, 3, 6, 10, 13)) hit(pg, 0, s, if (s == 0) 1.0f else 0.86f)
                    for (s in intArrayOf(4, 12)) hit(pg, 1, s, 0.94f)
                    for (s in intArrayOf(1, 3, 5, 8, 10, 12, 14)) hit(pg, 5, s, 0.72f)
                    for (s in intArrayOf(0, 2, 4, 5, 7, 9, 11, 12, 14)) hit(pg, 2, s, 0.68f)
                    hit(pg, 6, 6, 0.80f); hit(pg, 6, 15, 0.88f)
                    hit(pg, 7, 2, 0.66f); hit(pg, 7, 9, 0.66f); hit(pg, 3, 11, 0.78f)
                }
            }
            "SYNTHWAVE_DRIVE" -> {
                EngineEarMidiEngine.selectDrumKit(EngineEarMidiEngine.DrumKitPreset.KIT_808)
                EngineEarMidiEngine.updateBpm(114)
                for (pg in 0 until 4) {
                    for (s in intArrayOf(0, 4, 8, 12)) hit(pg, 0, s, 1.0f)
                    if (pg % 2 == 1) hit(pg, 0, 14, 0.82f)
                    for (s in intArrayOf(4, 12)) { hit(pg, 1, s, 0.98f); hit(pg, 4, s, 0.92f) }
                    for (s in 0 until 16) {
                        if (s % 4 != 2) hit(pg, 2, s, if (s % 4 == 0) 0.86f else 0.54f)
                    }
                    for (s in intArrayOf(2, 6, 10, 14)) hit(pg, 3, s, 0.84f)
                    if (pg == 1 || pg == 3) {
                        hit(pg, 6, 11, 0.82f); hit(pg, 6, 13, 0.88f); hit(pg, 6, 14, 0.94f); hit(pg, 6, 15, 1.0f)
                    }
                }
            }
            "JUNGLE_PYRAMID" -> {
                EngineEarMidiEngine.selectDrumKit(EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO)
                val curL = EngineEarMidiEngine.activeSynthLayer.coerceIn(0, EngineEarMidiEngine.SYNTH_VOICE_COUNT - 1)
                for (pg in 0 until EngineEarMidiEngine.NUM_PAGES) {
                    EngineEarMidiEngine.pageLayerInstruments[curL][pg] = EngineEarMidiEngine.InstrumentPreset.JUNGLE_MARIMBA
                }
                EngineEarMidiEngine.selectInstrument(EngineEarMidiEngine.InstrumentPreset.JUNGLE_MARIMBA)
                EngineEarMidiEngine.updateBpm(114)
                for (pg in pagesToProgram) {
                    for (s in intArrayOf(0, 6, 8, 14)) hit(pg, 0, s, 0.90f)
                    for (s in intArrayOf(3, 11, 15)) hit(pg, 1, s, 0.78f)
                    for (s in intArrayOf(0, 2, 4, 7, 10, 12, 14)) hit(pg, 2, s, 0.65f)
                    for (s in intArrayOf(4, 9, 13)) hit(pg, 4, s, 0.84f)
                    for (s in intArrayOf(2, 6, 10, 14)) hit(pg, 5, s, 0.80f)
                }
            }
            "JAZZ_SWING" -> {
                EngineEarMidiEngine.selectDrumKit(EngineEarMidiEngine.DrumKitPreset.KIT_STUDIO)
                EngineEarMidiEngine.updateBpm(126)
                for (pg in 0 until 4) {
                    for (s in intArrayOf(0, 4, 8, 12)) hit(pg, 0, s, 0.58f)
                    hit(pg, 0, 11, 0.74f)
                    for (s in intArrayOf(0, 4, 7, 8, 12, 15)) hit(pg, 2, s, if (s % 4 == 0) 0.92f else 0.74f)
                    hit(pg, 3, 2, 0.68f); hit(pg, 3, 10, 0.68f)
                    hit(pg, 5, 4, 0.84f); hit(pg, 5, 9, 0.70f); hit(pg, 5, 12, 0.86f)
                    hit(pg, 1, 7, 0.48f); hit(pg, 1, 14, 0.64f)
                    if (pg == 3) { hit(pg, 6, 10, 0.78f); hit(pg, 6, 13, 0.86f); hit(pg, 1, 15, 0.90f) }
                }
            }
        }
        // Persist working buffers into active song bank so multi-bank songs retain the groove
        EngineEarMidiEngine.selectSongBank(EngineEarMidiEngine.activeSongBank)
        EngineEarMidiEngine.publishPatternSnapshot()

        if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
            selectedVoice = 0
        }
        if (!EngineEarMidiEngine.seqPlaying) {
            val started = EngineEarMidiEngine.toggleSequencer()
            syncPlayButtonLabels(started)
            if (started) onActivated()
        }
        syncAllUiFromEngine()
    }

    private fun countArmedDrumStepsOnActivePage(voiceIdx: Int): Int {
        val pageOff = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE
        var hits = 0
        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            if (EngineEarMidiEngine.pattern[voiceIdx][pageOff + s]) hits += 1
        }
        return hits
    }

    private fun refreshDrumPads(activeGlobalStep: Int) {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val nowMs = SystemClock.uptimeMillis()
        for (vIdx in 0 until 8) {
            val isSelected = selectedVoice == vIdx
            val seqTriggered = activeGlobalStep in 0 until EngineEarMidiEngine.TOTAL_STEPS &&
                    EngineEarMidiEngine.pattern[vIdx][activeGlobalStep]
            val touchTriggered = (nowMs - lastDrumHitUptimeMs[vIdx]) in 0L..150L
            val isFiring = seqTriggered || touchTriggered
            val hitCount = countArmedDrumStepsOnActivePage(vIdx)
            val accent = drumAccentColors[vIdx]

            val fill = when {
                isFiring -> 0xFF1F5D4A.toInt()
                isSelected -> 0xFF184049.toInt()
                hitCount > 0 -> 0xFF0E2930.toInt()
                else -> 0xFF091B20.toInt()
            }
            val stroke = when {
                isFiring -> 0xFFFACC15.toInt()
                isSelected -> SenviaUiChrome.ACCENT_GOLD
                hitCount > 0 -> accent
                else -> SenviaUiChrome.BORDER_TEAL
            }
            val strokeW = if (isFiring || isSelected) 3 else if (hitCount > 0) 2 else 1
            val hitBadge = if (hitCount > 0) "● $hitCount" else drumRoleHints[vIdx]
            val selPrefix = if (isSelected) "✎ " else ""

            drumPadButtons[vIdx].apply {
                text = "$selPrefix${drumNames[vIdx]}\n$hitBadge"
                background = SenviaUiChrome.roundedPanel(fill, stroke, 8f * d, strokeW)
                setTextColor(
                    when {
                        isFiring -> 0xFFFFF7CC.toInt()
                        isSelected -> SenviaUiChrome.ACCENT_GOLD
                        else -> SenviaUiChrome.TEXT_ICE
                    }
                )
            }
        }
    }

    private fun countArmedLayerStepsOnPage(layerIdx: Int, pageIdx: Int): Int {
        val pageOff = pageIdx.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1) * EngineEarMidiEngine.STEPS_PER_PAGE
        val notes = EngineEarMidiEngine.activeLayerNotes(layerIdx)
        var hits = 0
        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            if (notes[pageOff + s] >= 0) hits++
        }
        return hits
    }

    private fun refreshLayerMixer() {
        if (!::writeTargetBannerTv.isInitialized) return
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val curLayer = EngineEarMidiEngine.activeSynthLayer
        val curPage = EngineEarMidiEngine.activePage
        val melodyArmed = (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY)
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            val isSel = (l == curLayer)
            val muted = EngineEarMidiEngine.synthLayerMuted[l]
            val inst = EngineEarMidiEngine.activeLayerInstrument(curPage, l)
            val stepsOnPage = countArmedLayerStepsOnPage(l, curPage)
            val lColor = layerColors[l]
            val prefix = if (isSel && melodyArmed) "✎ " else if (isSel) "▸ " else ""
            layerSelectButtons[l].apply {
                text = "$prefix${EngineEarMidiEngine.SYNTH_LAYER_LABELS[l]} • ${inst.shortTitle} [${stepsOnPage}st]"
                background = SenviaUiChrome.roundedPanel(
                    if (isSel) 0xFF173D46.toInt() else 0xFF0A1B20.toInt(),
                    if (isSel) SenviaUiChrome.ACCENT_GOLD else lColor,
                    9f * d,
                    if (isSel) 2 else 1,
                )
                setTextColor(if (muted) SenviaUiChrome.MUTED_SLATE else if (isSel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            }
            val voic = EngineEarMidiEngine.synthLayerVoicing[l]
            layerVoicingButtons[l].apply {
                text = voic.shortLabel
                background = SenviaUiChrome.roundedPanel(
                    if (voic != EngineEarMidiEngine.SynthChordVoicing.MONO) 0xFF1B2E46.toInt() else 0xFF0B1F26.toInt(),
                    if (voic != EngineEarMidiEngine.SynthChordVoicing.MONO) lColor else SenviaUiChrome.BORDER_TEAL,
                    9f * d,
                    1,
                )
                setTextColor(SenviaUiChrome.TEXT_ICE)
            }
            layerMuteButtons[l].apply {
                text = if (muted) "🔇" else "🔊"
                background = SenviaUiChrome.roundedPanel(
                    if (muted) 0xFF3E191E.toInt() else 0xFF10312C.toInt(),
                    if (muted) Color.parseColor("#EF4444") else Color.parseColor("#22C55E"),
                    9f * d,
                    1,
                )
                setTextColor(SenviaUiChrome.TEXT_ICE)
            }
        }
    }

    private val boundStepListener: (Int) -> Unit = { activeGlobalStep ->
        if (isAttachedToWindow) {
            val playPage = activeGlobalStep / EngineEarMidiEngine.STEPS_PER_PAGE
            // Keep activePage anchored on the page the user chose to edit while `refreshPagePills(playPage)`
            // moves the ▶ playhead indicator across P1..P4 without hijacking edits or keyboard octave.
            syncPlayButtonLabels(EngineEarMidiEngine.seqPlaying)
            syncLiveRecordAndBarsUi()
            refreshLayerMixer()
            refreshInstrumentStrip()
            refreshDrumPads(activeGlobalStep)
            refreshPagePills(playPage)
            refreshSteps(activeGlobalStep)
            cutoffLaneView.playheadGlobalStep = activeGlobalStep
            cutoffLaneView.invalidate()
            keyboardView.invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        EngineEarMidiEngine.ensureStarted(context)
        EngineEarMidiEngine.registerStepListener(boundStepListener)
        syncAllUiFromEngine()
    }

    override fun onDetachedFromWindow() {
        EngineEarMidiEngine.flushRetainedCurrentSongNow()
        EngineEarMidiEngine.unregisterStepListener(boundStepListener)
        super.onDetachedFromWindow()
    }

    private fun refreshInstrumentStrip() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val cur = EngineEarMidiEngine.activeLayerInstrument()
        val melodyArmed = (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY)
        val curPage = EngineEarMidiEngine.activePage
        val curLayer = EngineEarMidiEngine.activeSynthLayer
        val layerLabel = EngineEarMidiEngine.SYNTH_LAYER_LABELS[curLayer]
        if (::instMenuBtn.isInitialized) {
            val packBadge = if (com.senvia.workspace.audio.SenviaInstrumentPackManager.hasActiveSamplePack()) {
                " [${com.senvia.workspace.audio.SenviaInstrumentPackManager.activePackName.removeSuffix(".sf2").take(12)}]"
            } else {
                ""
            }
            instMenuBtn.text = "🎹 $layerLabel: ${cur.shortTitle}$packBadge ▾"
            instMenuBtn.background = SenviaUiChrome.roundedPanel(
                if (melodyArmed) 0xFF17444C.toInt() else 0xFF0C2026.toInt(),
                if (melodyArmed) SenviaUiChrome.ACCENT_GOLD else layerColors[curLayer],
                11f * d,
                if (melodyArmed) 2 else 1,
            )
            instMenuBtn.setTextColor(if (melodyArmed) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }
        if (::gmWaveToggleBtn.isInitialized) {
            val gmOn = com.senvia.workspace.audio.SenviaGmWavetableSequencer.gmWavetableEnabled
            gmWaveToggleBtn.text = if (gmOn) "🎻 GM: ON" else "🎛 GM: OFF"
            gmWaveToggleBtn.background = SenviaUiChrome.roundedPanel(
                if (gmOn) 0xFF18463F.toInt() else 0xFF0E252B.toInt(),
                if (gmOn) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                10f * d,
                if (gmOn) 2 else 1,
            )
            gmWaveToggleBtn.setTextColor(if (gmOn) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }
        if (::writeTargetBannerTv.isInitialized) {
            if (melodyArmed) {
                writeTargetBannerTv.text = "WRITING TO PAGE P${curPage + 1} • $layerLabel (${cur.shortTitle})"
                writeTargetBannerTv.setTextColor(SenviaUiChrome.ACCENT_GOLD)
                writeTargetBannerTv.background = SenviaUiChrome.roundedPanel(0xFF17363D.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f * d, 2)
            } else {
                writeTargetBannerTv.text = "DRUM PAD P${curPage + 1} • ${drumNames[selectedVoice]} [Tap to edit $layerLabel]"
                writeTargetBannerTv.setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                writeTargetBannerTv.background = SenviaUiChrome.roundedPanel(0xFF102A30.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f * d, 2)
            }
        }
        if (::patternStatusTv.isInitialized) {
            patternStatusTv.text = "P${curPage + 1} ${cur.shortTitle} • ${EngineEarMidiEngine.activeDrumKit.shortTitle} • ${EngineEarMidiEngine.loadedPatternName}"
        }
    }

    private fun refreshDrumKitStrip() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val cur = EngineEarMidiEngine.activeDrumKit
        for (k in EngineEarMidiEngine.DrumKitPreset.values()) {
            val sel = k == cur
            kitButtons[k.ordinal].background = SenviaUiChrome.roundedPanel(
                if (sel) 0xFF163D45.toInt() else 0xFF09181C.toInt(),
                if (sel) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                11f * d,
                if (sel) 2 else 1,
            )
            kitButtons[k.ordinal].setTextColor(if (sel) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
        }
        if (::patternStatusTv.isInitialized) {
            patternStatusTv.text = "Voice: ${EngineEarMidiEngine.activeLayerInstrument().fullTitle} • Kit: ${cur.shortTitle} • ${EngineEarMidiEngine.loadedPatternName}"
        }
    }

    private fun showInstrumentCatalogDialog() {
        val presets = EngineEarMidiEngine.InstrumentPreset.values()
        val items = presets.map { "${it.fullTitle} [GM#${it.gmProgram}]\n   ${it.xyHint}" }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle("Engine Ear Instrument Pack (${presets.size} Voices)")
            .setItems(items) { _, which ->
                selectedVoice = EngineEarMidiEngine.TRACK_SYNTH_MELODY
                EngineEarMidiEngine.selectInstrument(presets[which])
                onActivated()
                syncAllUiFromEngine()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSaveMidDialog() {
        val tf = SenviaPreferences.activeTypeface(context)
        val defaultStem = EngineEarMidiEngine.loadedPatternName
            .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
            .trim('_')
            .ifBlank { "${EngineEarMidiEngine.activeInstrument.name.lowercase(Locale.US)}_${System.currentTimeMillis() / 1000L}" }
        val input = EditText(context).apply {
            typeface = tf; textSize = 12f
            setText(defaultStem)
            setTextColor(SenviaUiChrome.TEXT_ICE)
        }
        AlertDialog.Builder(context)
            .setTitle("Save 4-Page MIDI Pattern (.mid only)")
            .setView(input)
            .setPositiveButton("Save .MID") { _, _ ->
                val saved = EngineEarMidiEngine.saveMidPattern(context, input.text?.toString())
                if (saved != null) {
                    patternStatusTv.text = "Saved: ${saved.name} (${saved.length()} B) • ${EngineEarMidiEngine.activeInstrument.shortTitle}"
                    Toast.makeText(context, "Saved ${saved.name}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Failed to write .mid file", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showLoadPlayMidDialog() {
        val files = EngineEarMidiEngine.listSavedMidFiles(context)
        val builder = AlertDialog.Builder(context)
            .setTitle("Load & Play .MID Pattern (Restores Instrument & Kit)")
        if (files.isEmpty()) {
            builder.setMessage("No saved .mid files found. Tap 'Reset Demo Pack' to restore built-in showcase patterns.")
        } else {
            val labels = files.map { "${it.name} (${it.length()} B)" }.toTypedArray()
            builder.setItems(labels) { _, which ->
                val chosen = files[which]
                if (EngineEarMidiEngine.loadMidPatternFile(context, chosen, startPlay = true)) {
                    onActivated()
                    syncAllUiFromEngine()
                    Toast.makeText(context, "Playing ${chosen.name} (${EngineEarMidiEngine.activeInstrument.shortTitle})", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Invalid .mid file: ${chosen.name}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        builder
            .setNeutralButton("Reset Demo Pack") { _, _ ->
                context.applicationContext.getSharedPreferences("senvia_midi_pack_v120", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("demo_pack_seeded", false)
                    .putBoolean(EngineEarMidiEngine.DEMO_PACK_SEED_KEY, false)
                    .apply()
                EngineEarMidiEngine.ensureDemoPresetsSeeded(context)
                Toast.makeText(context, "Restored HD studio .mid demo pack (7 multi-layer songs)", Toast.LENGTH_SHORT).show()
                showLoadPlayMidDialog()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        updateOctaveLabel()
        updateTrackHeader()
        if (::keyboardView.isInitialized) keyboardView.invalidate()
    }

    private fun updateOctaveLabel() {
        if (!::octLabel.isInitialized) return
        val keyCnt = EngineEarMidiEngine.activeKeyboardKeyCount(context)
        val base = EngineEarMidiEngine.baseMidiNoteForOctave()
        val top = base + (keyCnt - 1)
        octLabel.text = "OCT ${EngineEarMidiEngine.keyboardOctave} • ${EngineEarMidiEngine.midiNoteName(base)}..${EngineEarMidiEngine.midiNoteName(top)}"
    }

    private fun updateTrackHeader() {
        if (!::padTitle.isInitialized) return
        val pg = EngineEarMidiEngine.activePage + 1
        val curLayer = EngineEarMidiEngine.activeSynthLayer
        val trkName = if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
            "✎ P$pg ${EngineEarMidiEngine.SYNTH_LAYER_LABELS[curLayer]} -> ${EngineEarMidiEngine.activeLayerInstrument(EngineEarMidiEngine.activePage, curLayer).shortTitle.uppercase(Locale.US)} (Step ${selectedStepCursor + 1})"
        } else {
            "✎ P$pg DRUMS -> ${EngineEarMidiEngine.activeDrumKit.shortTitle}: ${drumNames[selectedVoice]}"
        }
        padTitle.text = "16-STEP GRID: $trkName"
        if (::keyboardView.isInitialized) {
            keyboardView.highlightedStepCursor = selectedStepCursor
        }
        refreshLayerMixer()
        refreshInstrumentStrip()
    }

    private fun refreshPagePills(playingPage: Int) {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val curLayer = EngineEarMidiEngine.activeSynthLayer
        for (p in 0 until EngineEarMidiEngine.NUM_PAGES) {
            val isEditing = p == EngineEarMidiEngine.activePage
            val isPlaying = p == playingPage
            val instShort = EngineEarMidiEngine.activeLayerInstrument(p, curLayer).shortTitle.take(6)
            val otherActive = (0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT).count { l ->
                l != curLayer && !EngineEarMidiEngine.synthLayerMuted[l] && countArmedLayerStepsOnPage(l, p) > 0
            }
            val multiBadge = if (otherActive > 0) "+$otherActive" else ""
            val stroke = when {
                isPlaying -> SenviaUiChrome.ACCENT_GOLD
                isEditing -> SenviaUiChrome.PRIMARY_CYAN
                else -> SenviaUiChrome.BORDER_TEAL
            }
            val fill = if (isEditing) 0xFF163D45.toInt() else 0xFF0A1B20.toInt()
            pageButtons[p].background = SenviaUiChrome.roundedPanel(fill, stroke, 10f * d, if (isEditing || isPlaying) 2 else 1)
            pageButtons[p].setTextColor(if (isPlaying || isEditing) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            val prefix = when {
                isPlaying && isEditing -> "▶✎"
                isPlaying -> "▶"
                isEditing -> "✎"
                else -> ""
            }
            pageButtons[p].text = "${prefix}P${p + 1}•$instShort$multiBadge"
        }
    }

    private fun refreshSteps(activeGlobalStep: Int) {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val pageOff = EngineEarMidiEngine.activePage * EngineEarMidiEngine.STEPS_PER_PAGE
        val curLayer = EngineEarMidiEngine.activeSynthLayer
        val layerBuf = EngineEarMidiEngine.activeLayerNotes(curLayer)
        val activeFillColor = layerColors[curLayer]
        val heldCover = BooleanArray(EngineEarMidiEngine.STEPS_PER_PAGE)
        if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
            for (hs in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
                val hg = pageOff + hs
                if (layerBuf[hg] >= 12) {
                    val gLen = EngineEarMidiEngine.synthLayerStepGates[curLayer][hg].coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                    for (off in 1 until gLen) {
                        val tgt = hs + off
                        if (tgt < EngineEarMidiEngine.STEPS_PER_PAGE && layerBuf[pageOff + tgt] < 12) {
                            heldCover[tgt] = true
                        } else {
                            break
                        }
                    }
                }
            }
        }
        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            val gStep = pageOff + s
            val isPlayhead = gStep == activeGlobalStep
            val isBeatDownbeat = (s % 4 == 0)
            if (selectedVoice == EngineEarMidiEngine.TRACK_SYNTH_MELODY) {
                val note = layerBuf[gStep]
                val armed = note >= 0
                val isTie = !armed && heldCover[s]
                val isCursor = !EngineEarMidiEngine.seqPlaying && s == selectedStepCursor
                val fill = when {
                    isPlayhead && (armed || isTie) -> 0xFFFACC15.toInt()
                    isPlayhead -> 0xFF1F5E66.toInt()
                    armed -> activeFillColor
                    isTie -> 0xFF1A434D.toInt()
                    isCursor -> 0xFF14353D.toInt()
                    isBeatDownbeat -> 0xFF0F272E.toInt()
                    else -> 0xFF091B20.toInt()
                }
                val stroke = when {
                    isPlayhead -> SenviaUiChrome.ACCENT_GOLD
                    isCursor -> SenviaUiChrome.ACCENT_GOLD
                    armed -> 0xFFBAE6FD.toInt()
                    isTie -> SenviaUiChrome.ACCENT_GOLD
                    isBeatDownbeat -> SenviaUiChrome.PRIMARY_CYAN
                    else -> SenviaUiChrome.BORDER_TEAL
                }
                val gateSteps = EngineEarMidiEngine.synthLayerStepGates[curLayer][gStep].coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE)
                val gateTag = if (armed && gateSteps > 1) "×$gateSteps" else ""
                stepButtons[s].text = when {
                    armed -> "${EngineEarMidiEngine.midiNoteName(note)}$gateTag"
                    isTie -> "━━▶"
                    else -> "${s + 1}"
                }
                stepButtons[s].background = SenviaUiChrome.roundedPanel(fill, stroke, 9f * d, if (isPlayhead || armed || isTie || isCursor) 2 else 1)
                stepButtons[s].setTextColor(
                    when {
                        armed || (isPlayhead && isTie) -> 0xFF040D10.toInt()
                        isTie -> SenviaUiChrome.ACCENT_GOLD
                        else -> SenviaUiChrome.TEXT_ICE
                    }
                )
            } else {
                val armed = EngineEarMidiEngine.pattern[selectedVoice][gStep]
                val fill = when {
                    isPlayhead && armed -> 0xFFFACC15.toInt()
                    isPlayhead -> 0xFF1F5E66.toInt()
                    armed -> 0xFF22C55E.toInt()
                    isBeatDownbeat -> 0xFF0F272E.toInt()
                    else -> 0xFF091B20.toInt()
                }
                val stroke = when {
                    isPlayhead -> SenviaUiChrome.ACCENT_GOLD
                    armed -> 0xFF86EFAC.toInt()
                    isBeatDownbeat -> SenviaUiChrome.PRIMARY_CYAN
                    else -> SenviaUiChrome.BORDER_TEAL
                }
                stepButtons[s].text = if (armed) "●${s + 1}" else "${s + 1}"
                stepButtons[s].background = SenviaUiChrome.roundedPanel(fill, stroke, 9f * d, if (isPlayhead || armed) 2 else 1)
                stepButtons[s].setTextColor(if (armed) 0xFF040D10.toInt() else SenviaUiChrome.TEXT_ICE)
            }
        }
    }

    private fun fxRow(
        lbl: String,
        initVal: Int,
        bindSeek: ((SeekBar) -> Unit)? = null,
        bindLabel: ((TextView) -> Unit)? = null,
        onChange: (Int) -> Unit,
    ): LinearLayout {
        val tf = SenviaPreferences.activeTypeface(context)
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val labelTv = TextView(context).apply {
                typeface = tf
                textSize = 10f
                setTextColor(SenviaUiChrome.MUTED_SLATE)
                text = lbl.padEnd(8)
            }
            bindLabel?.invoke(labelTv)
            addView(labelTv)
            val seek = SeekBar(context).apply {
                max = 100
                progress = initVal.coerceIn(0, 100)
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        onChange(p)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        EngineEarMidiEngine.commitExternalPatternEdit()
                    }
                })
            }
            bindSeek?.invoke(seek)
            addView(seek)
        }
    }

    private fun miniBtn(lbl: String, tf: android.graphics.Typeface, fn: () -> Unit): Button {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        return Button(context).apply {
            text = lbl; typeface = tf; textSize = 9.8f; isAllCaps = false; maxLines = 1
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = (4 * d).roundToInt()
            }
            setOnClickListener { fn() }
        }
    }











    // === BEGIN SENVIA_PATCH_176_CUMULATIVE_WORKSTATION_UI ===
    private val patchMaxUiLanes = 16

    // Duration pills ([1/16] [1/8] [1/4] [1/2])
    private val gateOptions = intArrayOf(
        MidiStepCodec.GATE_1_16, MidiStepCodec.GATE_1_8, MidiStepCodec.GATE_1_4, MidiStepCodec.GATE_1_2
    )
    private val gateLabels = arrayOf("1/16", "1/8", "1/4", "1/2")
    private var selectedGateSteps: Int = MidiStepCodec.GATE_1_16
    private val durationPillRects = Array(4) { RectF() }

    // Genre & 12-Key bar + [SYS EQ] & [VDJ DECKS] pills
    private val genrePresets = arrayOf(StudioGenrePreset.DEEP_HOUSE, StudioGenrePreset.BLUES_12BAR)
    private val keyLabels = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    private var selectedGenrePreset: StudioGenrePreset = StudioGenrePreset.DEEP_HOUSE
    private var selectedKeySemitone: Int = 0
    private val genrePillRects = Array(2) { RectF() }
    private val keyPillRects = Array(12) { RectF() }
    private val sysEqToggleRect = RectF()
    private val vdjDeckToggleRect = RectF()

    var isSystemWideEqUiEnabled: Boolean = false
        private set
    var isVdjDecksVisible: Boolean = false
        private set

    private var dragAnchorStep: Int = -1
    private var dragActiveLane: Int = -1
    private val calibratedEqLowSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqMidSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqHighSlider = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedFxSendSlider = FloatArray(patchMaxUiLanes) { 0.35f }

    private fun applyCenterDetent(rawNorm: Float, radius: Float = 0.025f): Float {
        val c = rawNorm.coerceIn(0.0f, 1.0f)
        return if (abs(c - 0.5f) <= radius) 0.5f else c
    }

    fun formatEqDbLabel(sliderVal: Float): String {
        val db = EngineEarEqTaper.sliderToEqDb(sliderVal)
        return when {
            abs(db) < 0.05f -> "0.0 dB"
            db > 0f -> String.format(Locale.US, "+%.1f dB", db)
            else -> String.format(Locale.US, "%.1f dB", db)
        }
    }

    /**
     * Draws Genre ([DEEP HOUSE] [12-BAR BLUES]), 12 Chromatic Keys, [SYS EQ], and [VDJ DECKS] pills.
     */
    fun drawGenreKeyAndModeBar(
        canvas: Canvas,
        left: Float,
        top: Float,
        genreWidth: Float,
        keyWidth: Float,
        pillHeight: Float,
        gap: Float,
        fillPaint: Paint,
        textPaint: Paint
    ) {
        var cx = left
        for (i in genrePresets.indices) {
            val r = genrePillRects[i]
            r.set(cx, top, cx + genreWidth, top + pillHeight)
            val sel = (selectedGenrePreset == genrePresets[i])
            fillPaint.color = if (sel) 0xFFFFAB00.toInt() else 0xFF1E2630.toInt()
            canvas.drawRoundRect(r, 8f, 8f, fillPaint)
            textPaint.color = if (sel) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
            canvas.drawText(genrePresets[i].label, r.centerX(), r.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
            cx += genreWidth + gap
        }

        cx += gap
        for (k in keyLabels.indices) {
            val r = keyPillRects[k]
            r.set(cx, top, cx + keyWidth, top + pillHeight)
            val sel = (selectedKeySemitone == k)
            fillPaint.color = if (sel) 0xFF7C4DFF.toInt() else 0xFF182028.toInt()
            canvas.drawRoundRect(r, 6f, 6f, fillPaint)
            textPaint.color = if (sel) 0xFFFFFFFF.toInt() else 0xFFB0BCC8.toInt()
            canvas.drawText(keyLabels[k], r.centerX(), r.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
            cx += keyWidth + (gap * 0.7f)
        }

        cx += gap
        sysEqToggleRect.set(cx, top, cx + 96f, top + pillHeight)
        fillPaint.color = if (isSystemWideEqUiEnabled) 0xFF00C853.toInt() else 0xFF1E2630.toInt()
        canvas.drawRoundRect(sysEqToggleRect, 8f, 8f, fillPaint)
        textPaint.color = if (isSystemWideEqUiEnabled) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
        canvas.drawText("SYS EQ", sysEqToggleRect.centerX(), sysEqToggleRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)

        cx += 96f + gap
        vdjDeckToggleRect.set(cx, top, cx + 114f, top + pillHeight)
        fillPaint.color = if (isVdjDecksVisible) 0xFFFF1744.toInt() else 0xFF1E2630.toInt()
        canvas.drawRoundRect(vdjDeckToggleRect, 8f, 8f, fillPaint)
        textPaint.color = if (isVdjDecksVisible) 0xFFFFFFFF.toInt() else 0xFFD0D8E2.toInt()
        canvas.drawText("VDJ DECKS", vdjDeckToggleRect.centerX(), vdjDeckToggleRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
    }

    /**
     * Draws 16-band systemwide/internal EQ analyzer bars + verified sound match readout badge.
     */
    fun drawSystemSpectrumAndMatchHud(
        canvas: Canvas,
        bandNorm16: FloatArray,
        matchedLabel: String,
        matchedConfidence: Float,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        barPaint: Paint,
        bgPaint: Paint,
        textPaint: Paint
    ) {
        bgPaint.color = 0xFF10161D.toInt()
        canvas.drawRoundRect(left, top, left + width, top + height, 8f, 8f, bgPaint)

        val spectrumW = width * 0.68f
        val slotW = spectrumW / 16f
        for (b in 0 until min(16, bandNorm16.size)) {
            val lvl = bandNorm16[b].coerceIn(0.03f, 1.0f)
            val bh = (height - 12f) * lvl
            val x0 = left + 6f + b * slotW
            val x1 = x0 + slotW - 3f
            barPaint.color = when {
                b <= 2 -> 0xFFFF5252.toInt()   // Sub / Kick
                b <= 9 -> 0xFF00E5FF.toInt()   // Fundamental / Formant / Mids
                else -> 0xFF69F0AE.toInt()     // Air / Transients
            }
            canvas.drawRoundRect(x0, top + height - 6f - bh, x1, top + height - 6f, 3f, 3f, barPaint)
        }

        val badgeText = if (matchedConfidence >= 0.80f && matchedLabel != "---") {
            String.format(Locale.US, "MATCH: %s (%d%%)", matchedLabel, (matchedConfidence * 100f).toInt())
        } else {
            if (isSystemWideEqUiEnabled) "SYS MIX: LIVE" else "INT BUS: LIVE"
        }
        textPaint.color = if (matchedConfidence >= 0.80f) 0xFFFFD740.toInt() else 0xFF90A4AE.toInt()
        canvas.drawText(badgeText, left + spectrumW + (width - spectrumW) * 0.5f, top + height * 0.58f, textPaint)
    }

    fun drawDurationSelectorBar(
        canvas: Canvas, left: Float, top: Float, pillWidth: Float, pillHeight: Float, gap: Float,
        fillPaint: Paint, textPaint: Paint
    ) {
        for (i in gateOptions.indices) {
            val x0 = left + i * (pillWidth + gap)
            val r = durationPillRects[i]
            r.set(x0, top, x0 + pillWidth, top + pillHeight)
            val sel = (selectedGateSteps == gateOptions[i])
            fillPaint.color = if (sel) 0xFF00E5FF.toInt() else 0xFF1E2630.toInt()
            canvas.drawRoundRect(r, 8f, 8f, fillPaint)
            textPaint.color = if (sel) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
            canvas.drawText(gateLabels[i], r.centerX(), r.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
        }
    }

    fun drawLaneStepSpans(
        canvas: Canvas, laneGrid: IntArray, barOffsetStep: Int,
        gridLeft: Float, rowTop: Float, cellWidth: Float, rowHeight: Float, pad: Float,
        activePaint: Paint, emptyPaint: Paint
    ) {
        for (s in 0 until 16) {
            val x0 = gridLeft + s * cellWidth + pad
            val x1 = gridLeft + (s + 1) * cellWidth - pad
            canvas.drawRoundRect(x0, rowTop + pad, x1, rowTop + rowHeight - pad, 6f, 6f, emptyPaint)
        }
        for (s in 0 until 16) {
            val stepIdx = barOffsetStep + s
            if (stepIdx >= laneGrid.size) break
            val cell = laneGrid[stepIdx]
            if (MidiStepCodec.isTrigger(cell)) {
                val vis = min(MidiStepCodec.unpackGateSteps(cell), 16 - s)
                canvas.drawRoundRect(
                    gridLeft + s * cellWidth + pad, rowTop + pad,
                    gridLeft + (s + vis) * cellWidth - pad, rowTop + rowHeight - pad,
                    8f, 8f, activePaint
                )
            } else if (s == 0 && MidiStepCodec.isTieContinuation(cell)) {
                var tail = 1
                while (tail < 16 && barOffsetStep + tail < laneGrid.size &&
                    MidiStepCodec.isTieContinuation(laneGrid[barOffsetStep + tail])
                ) tail++
                canvas.drawRoundRect(
                    gridLeft + pad, rowTop + pad,
                    gridLeft + tail * cellWidth - pad, rowTop + rowHeight - pad,
                    8f, 8f, activePaint
                )
            }
        }
    }

    fun handleTopBarModeTouches(
        action: Int,
        touchX: Float,
        touchY: Float,
        onApplyGenreKey: (StudioGenrePreset, Int) -> Unit,
        onToggleSysEq: (Boolean) -> Boolean,
        onToggleVdjDecks: (Boolean) -> Unit
    ): Boolean {
        if (action != MotionEvent.ACTION_DOWN) return false
        for (i in genrePillRects.indices) {
            if (genrePillRects[i].contains(touchX, touchY)) {
                selectedGenrePreset = genrePresets[i]
                onApplyGenreKey(selectedGenrePreset, selectedKeySemitone)
                invalidate()
                return true
            }
        }
        for (k in keyPillRects.indices) {
            if (keyPillRects[k].contains(touchX, touchY)) {
                selectedKeySemitone = k
                onApplyGenreKey(selectedGenrePreset, selectedKeySemitone)
                invalidate()
                return true
            }
        }
        if (sysEqToggleRect.contains(touchX, touchY)) {
            val requested = !isSystemWideEqUiEnabled
            isSystemWideEqUiEnabled = onToggleSysEq(requested)
            invalidate()
            return true
        }
        if (vdjDeckToggleRect.contains(touchX, touchY)) {
            isVdjDecksVisible = !isVdjDecksVisible
            onToggleVdjDecks(isVdjDecksVisible)
            invalidate()
            return true
        }
        return false
    }

    fun handleDurationPillAndSpanTouch(
        action: Int, touchX: Float, touchY: Float,
        laneIndex: Int, stepInBar: Int, barOffsetStep: Int,
        laneGrid: IntArray?, activePitch: Int, defaultVelocity: Int = 104
    ): Boolean {
        if (action == MotionEvent.ACTION_DOWN) {
            for (i in durationPillRects.indices) {
                if (durationPillRects[i].contains(touchX, touchY)) {
                    selectedGateSteps = gateOptions[i]
                    invalidate()
                    return true
                }
            }
        }
        if (laneGrid == null || laneIndex !in 0 until patchMaxUiLanes || stepInBar !in 0..15) return false
        val absStep = barOffsetStep + stepInBar
        if (absStep !in laneGrid.indices) return false

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                if (MidiStepCodec.isTrigger(laneGrid[absStep])) {
                    MidiStepCodec.writeNoteSpan(laneGrid, absStep, 0, 0, 1)
                    dragAnchorStep = -1; dragActiveLane = -1
                } else {
                    MidiStepCodec.writeNoteSpan(laneGrid, absStep, activePitch, defaultVelocity, selectedGateSteps)
                    dragAnchorStep = absStep; dragActiveLane = laneIndex
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragActiveLane == laneIndex && dragAnchorStep >= 0 && absStep >= dragAnchorStep) {
                    val rawSpan = (absStep - dragAnchorStep) + 1
                    val snapped = when {
                        rawSpan >= 7 -> MidiStepCodec.GATE_1_2
                        rawSpan >= 4 -> MidiStepCodec.GATE_1_4
                        rawSpan >= 2 -> MidiStepCodec.GATE_1_8
                        else -> selectedGateSteps
                    }
                    MidiStepCodec.writeNoteSpan(laneGrid, dragAnchorStep, activePitch, defaultVelocity, snapped)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragAnchorStep = -1; dragActiveLane = -1; return true
            }
        }
        return false
    }

    fun updateCalibratedLaneMixer(
        lane: Int, bandIndex: Int, rawNormValue: Float,
        onSyncEngine: (Int, Float, Float, Float, Float) -> Unit,
        resetToDefault: Boolean = false
    ) {
        if (lane !in 0 until patchMaxUiLanes) return
        when (bandIndex) {
            0 -> calibratedEqLowSlider[lane]  = if (resetToDefault) 0.5f else applyCenterDetent(rawNormValue)
            1 -> calibratedEqMidSlider[lane]  = if (resetToDefault) 0.5f else applyCenterDetent(rawNormValue)
            2 -> calibratedEqHighSlider[lane] = if (resetToDefault) 0.5f else applyCenterDetent(rawNormValue)
            3 -> calibratedFxSendSlider[lane] = if (resetToDefault) 0.35f else rawNormValue.coerceIn(0f, 1f)
        }
        onSyncEngine(
            lane,
            calibratedEqLowSlider[lane],
            calibratedEqMidSlider[lane],
            calibratedEqHighSlider[lane],
            calibratedFxSendSlider[lane]
        )
        invalidate()
    }
    // === END SENVIA_PATCH_176_CUMULATIVE_WORKSTATION_UI ===


    // === BEGIN SENVIA_PATCH_176_SENTIA_INSPECTOR_UI ===
    var isSentiaInspectorVisible: Boolean = false
        private set

    private val sentiaTogglePillRect = RectF()
    private val sentiaNewNodeBtnRect = RectF()
    private val sentiaPagePrevRect = RectF()
    private val sentiaPageNextRect = RectF()
    private var sentiaScrollPage: Int = 0

    private val rowPlayRects = Array(4) { RectF() }
    private val rowConceptRects = Array(4) { RectF() }
    private val rowVisualRects = Array(4) { RectF() }

    fun drawSentiaCoreTogglePill(
        canvas: Canvas, left: Float, top: Float, width: Float, height: Float,
        fillPaint: Paint, textPaint: Paint
    ) {
        sentiaTogglePillRect.set(left, top, left + width, top + height)
        fillPaint.color = if (isSentiaInspectorVisible) 0xFFD500F9.toInt() else 0xFF1E2630.toInt()
        canvas.drawRoundRect(sentiaTogglePillRect, 8f, 8f, fillPaint)
        textPaint.color = if (isSentiaInspectorVisible) 0xFFFFFFFF.toInt() else 0xFFE1BEE7.toInt()
        val ty = sentiaTogglePillRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText("SENTIA CORE", sentiaTogglePillRect.centerX(), ty, textPaint)
    }

    fun drawSentiaCognitiveInspectorDrawer(
        canvas: Canvas,
        bridge: com.senvia.workspace.audio.SentiaCognitiveCoreBridge,
        left: Float, top: Float, width: Float, height: Float,
        bgPaint: Paint, accentPaint: Paint, textPaint: Paint
    ) {
        if (!isSentiaInspectorVisible) return
        bgPaint.color = 0xF20D1219.toInt()
        canvas.drawRoundRect(left, top, left + width, top + height, 12f, 12f, bgPaint)

        val exemplars = bridge.getExemplarsSnapshot()
        val act = bridge.latestActivation
        val hdrText = if (act != null && (System.currentTimeMillis() - act.timestampMs) < 4000L) {
            String.format(Locale.US, "SENTIA ACTIVE: %s -> %s (%d%%)", act.conceptTitle, act.visualUri, (act.confidence * 100f).toInt())
        } else {
            "SENTIA COGNITIVE CORE | ENROLLED EXEMPLARS: ${exemplars.size}"
        }
        textPaint.color = 0xFFE040FB.toInt()
        canvas.drawText(hdrText, left + width * 0.36f, top + 28f, textPaint)

        sentiaNewNodeBtnRect.set(left + width - 310f, top + 8f, left + width - 130f, top + 40f)
        accentPaint.color = 0xFF6200EA.toInt()
        canvas.drawRoundRect(sentiaNewNodeBtnRect, 8f, 8f, accentPaint)
        textPaint.color = 0xFFFFFFFF.toInt()
        val btnTy = sentiaNewNodeBtnRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText("+ NEW OBJECT", sentiaNewNodeBtnRect.centerX(), btnTy, textPaint)

        sentiaPagePrevRect.set(left + width - 120f, top + 8f, left + width - 68f, top + 40f)
        sentiaPageNextRect.set(left + width - 60f, top + 8f, left + width - 8f, top + 40f)
        accentPaint.color = 0xFF1E2630.toInt()
        canvas.drawRoundRect(sentiaPagePrevRect, 6f, 6f, accentPaint)
        canvas.drawRoundRect(sentiaPageNextRect, 6f, 6f, accentPaint)
        canvas.drawText("PREV", sentiaPagePrevRect.centerX(), btnTy, textPaint)
        canvas.drawText("NEXT", sentiaPageNextRect.centerX(), btnTy, textPaint)

        val maxPage = ((exemplars.size - 1).coerceAtLeast(0)) / 4
        sentiaScrollPage = sentiaScrollPage.coerceIn(0, maxPage)
        val startIdx = sentiaScrollPage * 4
        val rowTopBase = top + 50f
        val rowH = ((height - 60f) / 4f).coerceAtLeast(44f)

        for (slot in 0 until 4) {
            rowPlayRects[slot].setEmpty(); rowConceptRects[slot].setEmpty(); rowVisualRects[slot].setEmpty()
            val exIdx = startIdx + slot
            if (exIdx >= exemplars.size) continue
            val ex = exemplars[exIdx]
            val ry = rowTopBase + slot * rowH

            bgPaint.color = if (ex.isVeto) 0xFF1C1418.toInt() else 0xFF131B24.toInt()
            canvas.drawRoundRect(left + 10f, ry + 2f, left + width - 10f, ry + rowH - 4f, 8f, 8f, bgPaint)

            val isPlaying = (bridge.activeAuditionPath == ex.clipPath)
            val playR = rowPlayRects[slot]
            playR.set(left + 18f, ry + 8f, left + 96f, ry + rowH - 10f)
            accentPaint.color = if (isPlaying) 0xFFFF1744.toInt() else 0xFF00897B.toInt()
            canvas.drawRoundRect(playR, 6f, 6f, accentPaint)
            val rTy = playR.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            textPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawText(if (isPlaying) "STOP" else "PLAY", playR.centerX(), rTy, textPaint)

            val sparkLeft = left + 108f; val sparkW = 112f; val barW = sparkW / 16f
            for (b in 0 until 16) {
                val bh = (rowH - 18f) * ex.bandSignature16[b].coerceIn(0.05f, 1.0f)
                accentPaint.color = if (ex.isVeto) 0xFFFF8A80.toInt() else 0xFF00E5FF.toInt()
                canvas.drawRect(sparkLeft + b * barW, ry + rowH - 10f - bh, sparkLeft + (b + 1) * barW - 1.5f, ry + rowH - 10f, accentPaint)
            }

            val shortName = if (ex.clipName.length > 22) ex.clipName.take(19) + "..." else ex.clipName
            textPaint.color = 0xFFB0BEC5.toInt()
            canvas.drawText(shortName, sparkLeft + sparkW + 95f, rTy, textPaint)

            val cLeft = left + width * 0.50f; val cWidth = width * 0.23f
            val cRect = rowConceptRects[slot]
            cRect.set(cLeft, ry + 8f, cLeft + cWidth, ry + rowH - 10f)
            accentPaint.color = if (ex.isVeto) 0xFF4E342E.toInt() else 0xFF1A237E.toInt()
            canvas.drawRoundRect(cRect, 6f, 6f, accentPaint)
            textPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawText(ex.conceptTitle.take(18), cRect.centerX(), rTy, textPaint)

            val vLeft = cLeft + cWidth + 10f; val vWidth = (left + width - 18f) - vLeft
            val vRect = rowVisualRects[slot]
            vRect.set(vLeft, ry + 8f, vLeft + vWidth, ry + rowH - 10f)
            accentPaint.color = 0xFF311B92.toInt()
            canvas.drawRoundRect(vRect, 6f, 6f, accentPaint)
            textPaint.color = 0xFFB388FF.toInt()
            canvas.drawText("VIS: ${ex.visualUri.substringAfterLast('.').take(14)}", vRect.centerX(), rTy, textPaint)
        }
    }

    fun handleSentiaInspectorTouch(
        action: Int, touchX: Float, touchY: Float,
        engine: com.senvia.workspace.audio.EngineEarMidiEngine
    ): Boolean {
        if (action != MotionEvent.ACTION_DOWN) return false
        if (sentiaTogglePillRect.contains(touchX, touchY)) {
            isSentiaInspectorVisible = !isSentiaInspectorVisible
            val bridge = engine.getOrInitSentiaBridge(context.filesDir)
            if (isSentiaInspectorVisible) bridge.reloadCatalogAndSyncMatcher() else bridge.stopAudition()
            invalidate()
            return true
        }
        if (!isSentiaInspectorVisible) return false
        val bridge = engine.getOrInitSentiaBridge(context.filesDir)

        if (sentiaNewNodeBtnRect.contains(touchX, touchY)) {
            val minted = bridge.createNewConceptModel()
            val latestEx = bridge.getExemplarsSnapshot().firstOrNull()
            if (latestEx != null && latestEx.conceptId == "custom_user_ref") {
                bridge.assignExemplarToConcept(latestEx.clipPath, minted.conceptId, latestEx.bandSignature16)
            }
            invalidate()
            return true
        }
        if (sentiaPagePrevRect.contains(touchX, touchY)) { sentiaScrollPage = (sentiaScrollPage - 1).coerceAtLeast(0); invalidate(); return true }
        if (sentiaPageNextRect.contains(touchX, touchY)) { sentiaScrollPage++; invalidate(); return true }

        val exemplars = bridge.getExemplarsSnapshot()
        val concepts = bridge.getConceptsSnapshot()
        val visPresets = bridge.presetVisualModels
        val startIdx = sentiaScrollPage * 4

        for (slot in 0 until 4) {
            val exIdx = startIdx + slot
            if (exIdx >= exemplars.size) break
            val ex = exemplars[exIdx]
            if (rowPlayRects[slot].contains(touchX, touchY)) {
                if (bridge.activeAuditionPath == ex.clipPath) bridge.stopAudition()
                else bridge.auditionExemplarAsync(ex.clipPath) { postInvalidateOnAnimation() }
                invalidate(); return true
            }
            if (rowConceptRects[slot].contains(touchX, touchY) && concepts.isNotEmpty()) {
                val curIdx = concepts.indexOfFirst { it.conceptId == ex.conceptId }
                bridge.assignExemplarToConcept(ex.clipPath, concepts[(curIdx + 1) % concepts.size].conceptId, ex.bandSignature16)
                invalidate(); return true
            }
            if (rowVisualRects[slot].contains(touchX, touchY) && visPresets.isNotEmpty()) {
                val curVisIdx = visPresets.indexOfFirst { it.visualUri == ex.visualUri }
                bridge.bindConceptToVisualModel(ex.conceptId, visPresets[(curVisIdx + 1) % visPresets.size].visualUri)
                invalidate(); return true
            }
        }
        return false
    }
    // === END SENVIA_PATCH_176_SENTIA_INSPECTOR_UI ===

    // === BEGIN SENVIA_PATCH_176_SENTIA_MIND_TILE_UI ===
    private var mindTileBitmap: android.graphics.Bitmap? = null
    private val mindSrcRect = android.graphics.Rect(0, 0, 64, 32)
    private val mindDstRect = RectF()
    private val mindTileHitRect = RectF()
    private var mindTileBrailleOverlay: Boolean = false

    fun drawSentiaMindPixelTile(
        canvas: Canvas,
        engine: com.senvia.workspace.audio.EngineEarMidiEngine,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        panelPaint: Paint,
        pixelPaint: Paint,
        captionPaint: Paint
    ) {
        val mind = engine.sentiaMind
        mindTileHitRect.set(left, top, left + width, top + height)
        panelPaint.color = 0xF00B1017.toInt()
        canvas.drawRoundRect(mindTileHitRect, 10f, 10f, panelPaint)
        val artHeight = (height - 26f).coerceAtLeast(32f)
        mindDstRect.set(left + 6f, top + 6f, left + width - 6f, top + 6f + artHeight)
        if (!mindTileBrailleOverlay) {
            var bmp = mindTileBitmap
            if (bmp == null || bmp.width != mind.canvasW || bmp.height != mind.canvasH) {
                bmp = android.graphics.Bitmap.createBitmap(mind.canvasW, mind.canvasH, android.graphics.Bitmap.Config.ARGB_8888)
                mindTileBitmap = bmp
            }
            bmp.setPixels(mind.argbPixels, 0, mind.canvasW, 0, 0, mind.canvasW, mind.canvasH)
            val prevFilter = pixelPaint.isFilterBitmap
            pixelPaint.isFilterBitmap = false
            canvas.drawBitmap(bmp, mindSrcRect, mindDstRect, pixelPaint)
            pixelPaint.isFilterBitmap = prevFilter
        } else {
            val lines = mind.exportMindCanvasAsBrailleLines()
            captionPaint.color = 0xFF80D8FF.toInt()
            val rowStep = artHeight / lines.size.toFloat()
            for (i in lines.indices) {
                canvas.drawText(lines[i], left + width * 0.5f, top + 6f + (i + 0.85f) * rowStep, captionPaint)
            }
        }
        captionPaint.color = when (mind.spoofVerdict) {
            com.senvia.workspace.audio.SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA -> 0xFF40C4FF.toInt()
            com.senvia.workspace.audio.SentiaSituationalMind.SpoofVerdict.SPEAKER_SPOOF   -> 0xFFFFAB40.toInt()
            com.senvia.workspace.audio.SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE   -> 0xFF00E676.toInt()
            else -> 0xFFB0BEC5.toInt()
        }
        canvas.drawText(mind.thoughtSummary, left + width * 0.5f, top + height - 6f, captionPaint)
    }

    fun handleSentiaMindTileTouch(action: Int, touchX: Float, touchY: Float): Boolean {
        if (action == MotionEvent.ACTION_DOWN && mindTileHitRect.contains(touchX, touchY)) {
            mindTileBrailleOverlay = !mindTileBrailleOverlay
            invalidate()
            return true
        }
        return false
    }

    fun notifySentiaWorkstationInteraction(actionMasked: Int) {
        if (actionMasked == MotionEvent.ACTION_DOWN) {
            com.senvia.workspace.audio.SentiaMindSharedBus.notifyUserTouch("MIDI_KIT")
        }
    }
    // === END SENVIA_PATCH_176_SENTIA_MIND_TILE_UI ===

}