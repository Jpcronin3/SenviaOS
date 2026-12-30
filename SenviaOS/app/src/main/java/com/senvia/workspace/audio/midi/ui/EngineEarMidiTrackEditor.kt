package com.senvia.workspace.audio

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin arrangement & ensemble editing helpers backing the interactive MIDI Track Editor.
 * Zero `org.json.*` dependencies so every helper is host-JVM unit testable.
 */
object EngineEarMidiTrackEditorEngine {

    private val MAJOR_PENT_PHRASES: Array<IntArray> = arrayOf(
        intArrayOf(0, 2, 4, 7, 9, 12, 9, 7),
        intArrayOf(9, 7, 4, 2, 0, 4, 7, 9),
        intArrayOf(0, 4, 7, 9, 12, 9, 7, 4),
        intArrayOf(2, 4, 7, 9, 7, 4, 2, 0),
    )

    private fun commitIfInitialized() {
        val eng = EngineEarMidiEngine
        if (eng.banksInitialized) eng.saveWorkingBuffersToBank(eng.activeSongBank)
        eng.publishPatternSnapshot()
    }

    fun seedMajorPentatonicArpOnPage(
        layer: Int,
        page: Int,
        rootMidi: Int = 72,
        patternVariant: Int = page,
    ) {
        val eng = EngineEarMidiEngine
        val l = layer.coerceIn(0, EngineEarMidiEngine.SYNTH_VOICE_COUNT - 1)
        val p = page.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
        val off = p * EngineEarMidiEngine.STEPS_PER_PAGE
        val phr = MAJOR_PENT_PHRASES[patternVariant.mod(MAJOR_PENT_PHRASES.size)]
        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            eng.synthLayerNotes[l][off + s] = -1
            eng.synthLayerStepGates[l][off + s] = 1
        }
        for (k in phr.indices) {
            eng.synthLayerNotes[l][off + k * 2] = (rootMidi + phr[k]).coerceIn(24, 96)
            eng.synthLayerStepGates[l][off + k * 2] = 2
        }
        eng.arpMode = EngineEarMidiEngine.ArpMode.MAJ_PENT_ARP
        commitIfInitialized()
    }

    fun rotateEnsembleVoicesAcrossPages(layer: Int): List<EngineEarMidiEngine.InstrumentPreset> {
        val eng = EngineEarMidiEngine
        val l = layer.coerceIn(0, EngineEarMidiEngine.SYNTH_VOICE_COUNT - 1)
        val cast = when (l) {
            0 -> listOf(
                EngineEarMidiEngine.InstrumentPreset.DEEP_SUB_BASS,
                EngineEarMidiEngine.InstrumentPreset.MOOG_LADDER_BASS,
                EngineEarMidiEngine.InstrumentPreset.FM_ORGAN_BASS,
                EngineEarMidiEngine.InstrumentPreset.PLUCK_HOUSE_BASS,
            )
            1 -> listOf(
                EngineEarMidiEngine.InstrumentPreset.TINE_EPIANO,
                EngineEarMidiEngine.InstrumentPreset.WARM_PAD,
                EngineEarMidiEngine.InstrumentPreset.GRAND_PIANO,
                EngineEarMidiEngine.InstrumentPreset.DRAWBAR_ORGAN,
            )
            else -> listOf(
                EngineEarMidiEngine.InstrumentPreset.PLUCK_HARP,
                EngineEarMidiEngine.InstrumentPreset.JUNGLE_MARIMBA,
                EngineEarMidiEngine.InstrumentPreset.CRYSTAL_BELL,
                EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR,
            )
        }
        for (p in 0 until EngineEarMidiEngine.NUM_PAGES) {
            eng.pageLayerInstruments[l][p] = cast[p % cast.size]
        }
        commitIfInitialized()
        return cast
    }

    fun transposeTrackPage(layer: Int, page: Int, semitones: Int) {
        val eng = EngineEarMidiEngine
        val l = layer.coerceIn(0, EngineEarMidiEngine.SYNTH_VOICE_COUNT - 1)
        val p = page.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
        val off = p * EngineEarMidiEngine.STEPS_PER_PAGE
        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            val n = eng.synthLayerNotes[l][off + s]
            if (n in 12..108) {
                eng.synthLayerNotes[l][off + s] = (n + semitones).coerceIn(24, 96)
            }
        }
        commitIfInitialized()
    }

    fun copyBarAcrossAllPages(layer: Int, srcPage: Int) {
        val eng = EngineEarMidiEngine
        val l = layer.coerceIn(0, EngineEarMidiEngine.SYNTH_VOICE_COUNT - 1)
        val sp = srcPage.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
        val sOff = sp * EngineEarMidiEngine.STEPS_PER_PAGE
        val srcInst = eng.pageLayerInstruments[l][sp]
        for (p in 0 until EngineEarMidiEngine.NUM_PAGES) {
            if (p == sp) continue
            val dOff = p * EngineEarMidiEngine.STEPS_PER_PAGE
            for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
                eng.synthLayerNotes[l][dOff + s] = eng.synthLayerNotes[l][sOff + s]
                eng.synthLayerStepGates[l][dOff + s] = eng.synthLayerStepGates[l][sOff + s]
            }
            eng.pageLayerInstruments[l][p] = srcInst
        }
        commitIfInitialized()
    }

    fun toggleStepNoteNoOverlap(layer: Int, page: Int, stepInBar: Int, midiNote: Int, hold: Int = 1) {
        val eng = EngineEarMidiEngine
        val l = layer.coerceIn(0, EngineEarMidiEngine.SYNTH_VOICE_COUNT - 1)
        val p = page.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
        val s = stepInBar.coerceIn(0, EngineEarMidiEngine.STEPS_PER_PAGE - 1)
        val off = p * EngineEarMidiEngine.STEPS_PER_PAGE
        val g = off + s
        if (eng.synthLayerNotes[l][g] == midiNote) {
            eng.synthLayerNotes[l][g] = -1
            eng.synthLayerStepGates[l][g] = 1
        } else {
            // Trim upstream holding note so step gates never overlap
            for (prev in 0 until s) {
                val pg = off + prev
                if (eng.synthLayerNotes[l][pg] >= 12) {
                    val end = prev + eng.synthLayerStepGates[l][pg]
                    if (end > s) {
                        eng.synthLayerStepGates[l][pg] = (s - prev).coerceAtLeast(1)
                    }
                }
            }
            val safeHold = hold.coerceIn(1, EngineEarMidiEngine.STEPS_PER_PAGE - s)
            eng.synthLayerNotes[l][g] = midiNote.coerceIn(24, 96)
            eng.synthLayerStepGates[l][g] = safeHold
            for (k in 1 until safeHold) {
                if (s + k < EngineEarMidiEngine.STEPS_PER_PAGE) {
                    eng.synthLayerNotes[l][off + s + k] = -1
                    eng.synthLayerStepGates[l][off + s + k] = 1
                }
            }
        }
        commitIfInitialized()
    }

    fun seedGuitarSoloBar(page: Int, style: String = "hendrix") {
        val eng = EngineEarMidiEngine
        val p = page.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
        val off = p * EngineEarMidiEngine.STEPS_PER_PAGE
        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            eng.synthLayerNotes[2][off + s] = -1
            eng.synthLayerStepGates[2][off + s] = 1
        }
        val triples = if (style.lowercase() == "prince") {
            intArrayOf(0, 81, 3, 4, 84, 3, 8, 88, 4, 12, 86, 2, 14, 84, 2)
        } else {
            intArrayOf(0, 76, 2, 2, 79, 2, 4, 81, 2, 6, 84, 2, 8, 86, 2, 10, 88, 3, 14, 84, 2)
        }
        for (i in 0 until (triples.size / 3)) {
            val s = triples[i * 3]
            val note = triples[i * 3 + 1]
            val hold = triples[i * 3 + 2]
            eng.synthLayerNotes[2][off + s] = note
            eng.synthLayerStepGates[2][off + s] = hold
        }
        eng.pageLayerInstruments[2][p] = EngineEarMidiEngine.InstrumentPreset.ELECTRIC_GUITAR
        eng.cutoffLaneEnabled = true
        for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
            val wave = 0.5f + 0.5f * kotlin.math.sin((s / 16.0) * 4.0 * kotlin.math.PI).toFloat()
            eng.stepCutoffNorm[off + s] = (0.26f + 0.68f * wave).coerceIn(0.24f, 0.95f)
        }
        commitIfInitialized()
    }

    fun seedPocketBreakBar(page: Int) {
        val eng = EngineEarMidiEngine
        val p = page.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
        val off = p * EngineEarMidiEngine.STEPS_PER_PAGE
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            for (s in 0 until EngineEarMidiEngine.STEPS_PER_PAGE) {
                eng.synthLayerNotes[l][off + s] = -1
                eng.synthLayerStepGates[l][off + s] = 1
            }
        }
        for (dr in 0 until 8) {
            eng.pattern[dr].fill(false, off, off + EngineEarMidiEngine.STEPS_PER_PAGE)
        }
        eng.pattern[0][off + 0] = true; eng.patternVelocity[0][off + 0] = 0.95f
        eng.pattern[0][off + 8] = true; eng.patternVelocity[0][off + 8] = 0.90f
        eng.pattern[4][off + 4] = true; eng.patternVelocity[4][off + 4] = 0.94f
        eng.pattern[4][off + 12] = true; eng.patternVelocity[4][off + 12] = 0.96f
        eng.pattern[5][off + 2] = true; eng.patternVelocity[5][off + 2] = 0.66f
        eng.pattern[5][off + 10] = true; eng.patternVelocity[5][off + 10] = 0.68f
        eng.pattern[3][off + 14] = true; eng.patternVelocity[3][off + 14] = 0.62f
        for (s in 0..14 step 2) {
            eng.pattern[2][off + s] = true
            eng.patternVelocity[2][off + s] = if (s % 4 == 0) 0.72f else 0.48f
        }
        eng.pattern[6][off + 13] = true; eng.patternVelocity[6][off + 13] = 0.78f
        eng.pattern[1][off + 15] = true; eng.patternVelocity[1][off + 15] = 0.88f
        commitIfInitialized()
    }

    fun trackSummaryJson(): String {
        val eng = EngineEarMidiEngine
        val curBank = eng.activeSongBank.coerceIn(0, EngineEarMidiEngine.MAX_SONG_BANKS - 1)
        val activeBanks = eng.activeBankCountForSong()
        val barStart = curBank * 4 + 1
        val barEnd = (curBank + 1) * 4
        val section = EngineEarMastersWalkthrough.sectionTitleForBank(curBank).replace("\"", "")
        return buildString {
            append("{\"ok\":true,\"module\":\"midi_tracks\"")
            append(",\"defaultArpMode\":\"").append(eng.DEFAULT_ARP_MODE.shortLabel).append('"')
            append(",\"arpMode\":\"").append(eng.arpMode.shortLabel).append('"')
            append(",\"songLengthBars\":").append(eng.songLengthBars)
            append(",\"activeBankCount\":").append(activeBanks)
            append(",\"activeBank\":").append(curBank)
            append(",\"barStart\":").append(barStart)
            append(",\"barEnd\":").append(barEnd)
            append(",\"sectionTitle\":\"").append(section).append('"')
            append(",\"stage\":").append(EngineEarMastersWalkthrough.currentStageIndex)
            append(",\"tracks\":[")
            for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
                if (l > 0) append(',')
                val noteCnt = eng.synthLayerNotes[l].count { it >= 12 }
                val voices = (0 until EngineEarMidiEngine.NUM_PAGES).joinToString(",") { p ->
                    "\"${eng.pageLayerInstruments[l][p].shortTitle.replace("\"", "")}\""
                }
                append("{\"layer\":").append(l)
                append(",\"label\":\"").append(EngineEarMidiEngine.SYNTH_LAYER_LABELS[l]).append('"')
                append(",\"muted\":").append(eng.synthLayerMuted[l])
                append(",\"voicing\":\"").append(eng.synthLayerVoicing[l].shortLabel).append('"')
                append(",\"noteCount\":").append(noteCnt)
                append(",\"barVoices\":[").append(voices).append("]}")
            }
            append("]}")
        }
    }
}

/**
 * Full-screen interactive 4-Track × 4-Bar Arrangement & Piano-Roll / Drum-Lane Editor.
 */
object EngineEarMidiTrackEditorOverlay {
    private val openDialogs = WeakHashMap<Context, WeakReference<Dialog>>()
    private val DRUM_SHORT_NAMES = arrayOf("KCK", "SNR", "CHH", "OHH", "CLP", "RIM", "TOM", "PRC")
    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val C_MAJ_PC = setOf(0, 2, 4, 5, 7, 9, 11)
    private val C_PENT_PC = setOf(0, 2, 4, 7, 9)

    fun closeIfOpen(context: Context): Boolean {
        val dlg = openDialogs[context]?.get() ?: return false
        openDialogs.remove(context)
        return runCatching { if (dlg.isShowing) { dlg.dismiss(); true } else false }.getOrDefault(false)
    }

    fun open(context: Context, onChanged: (() -> Unit)? = null) {
        val act = context as? Activity ?: return
        if (!SenviaSafeUi.isActivityAlive(act)) return
        closeIfOpen(context)
        val dlg = TrackEditorDialog(act, onChanged)
        openDialogs[context] = WeakReference(dlg)
        dlg.setOnDismissListener { if (openDialogs[context]?.get() === dlg) openDialogs.remove(context) }
        runCatching { dlg.show() }
    }

    private class ArrangementOverviewCanvas(
        context: Context,
        private val onSelectCell: (trackIdx: Int, barIdx: Int) -> Unit,
    ) : View(context) {
        var selTrack: Int = 2
        var selBar: Int = 0
        var playStep: Int = -1
        private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        private val rectTmp = RectF()
        private val laneColors = intArrayOf(0xFF0EA5E9.toInt(), 0xFFA78BFA.toInt(), 0xFF34D399.toInt(), 0xFFF59E0B.toInt())
        private val laneLabels = arrayOf("V1 BASS", "V2 KEYS", "V3 LEAD", "DRUMS")

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val lblW = 58f * d
                val gridW = (width - lblW - 6f * d).coerceAtLeast(1f)
                val bar = (((event.x - lblW) / gridW) * 4f).toInt().coerceIn(0, 3)
                val track = ((event.y / height.toFloat().coerceAtLeast(1f)) * 4f).toInt().coerceIn(0, 3)
                selTrack = track; selBar = bar
                onSelectCell(track, bar)
                invalidate()
                return true
            }
            return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val eng = EngineEarMidiEngine
            val w = width.toFloat(); val h = height.toFloat()
            canvas.drawColor(0xFF041016.toInt())
            val lblW = 58f * d
            val colW = (w - lblW - 6f * d) / 4f
            val rowH = h / 4f

            for (t in 0 until 4) {
                val y0 = t * rowH
                txtP.textAlign = Paint.Align.LEFT
                txtP.textSize = 9.0f * d
                txtP.color = laneColors[t]
                canvas.drawText(laneLabels[t], 4f * d, y0 + rowH * 0.54f, txtP)
                if (t < 3 && eng.synthLayerMuted[t]) {
                    txtP.textSize = 7.4f * d; txtP.color = 0xFFEF4444.toInt()
                    canvas.drawText("MUTED", 4f * d, y0 + rowH * 0.80f, txtP)
                }

                for (p in 0 until 4) {
                    val x0 = lblW + p * colW + 2f * d
                    val xr = x0 + colW - 4f * d
                    rectTmp.set(x0, y0 + 2f * d, xr, y0 + rowH - 2f * d)
                    val isSel = (t == selTrack && p == selBar)
                    fillP.color = if (isSel) 0xFF0F2D3A.toInt() else 0xFF081920.toInt()
                    canvas.drawRoundRect(rectTmp, 5f * d, 5f * d, fillP)

                    val off = p * 16
                    val globalBar = eng.activeSongBank * 4 + p + 1
                    if (t < 3) {
                        val instLabel = eng.pageLayerInstruments[t][p].shortTitle.take(10)
                        txtP.textSize = 7.2f * d; txtP.color = 0xFFE2E8F0.toInt()
                        canvas.drawText("B$globalBar $instLabel", x0 + 3f * d, y0 + 11f * d, txtP)
                        val noteAreaT = y0 + 15f * d
                        val noteAreaH = (rowH - 20f * d).coerceAtLeast(8f)
                        fillP.color = laneColors[t]
                        for (s in 0 until 16) {
                            val n = eng.synthLayerNotes[t][off + s]
                            if (n >= 12) {
                                val hold = eng.synthLayerStepGates[t][off + s].coerceIn(1, 16 - s)
                                val fracY = 1f - ((n - 24f) / 68f).coerceIn(0f, 1f)
                                val ny = noteAreaT + fracY * (noteAreaH - 3f * d)
                                val nx0 = x0 + 3f * d + (s / 16f) * (colW - 10f * d)
                                val nx1 = nx0 + max(2.5f * d, (hold / 16f) * (colW - 10f * d) - 1f)
                                canvas.drawRect(nx0, ny, min(nx1, xr - 2f * d), ny + 3.2f * d, fillP)
                            }
                        }
                    } else {
                        txtP.textSize = 7.2f * d; txtP.color = 0xFFE2E8F0.toInt()
                        canvas.drawText("B$globalBar ${eng.activeDrumKit.shortTitle.take(8)}", x0 + 3f * d, y0 + 11f * d, txtP)
                        fillP.color = laneColors[3]
                        for (dr in 0 until 8) {
                            val dy = y0 + 15f * d + dr * ((rowH - 19f * d) / 8f)
                            for (s in 0 until 16) {
                                if (eng.pattern[dr][off + s]) {
                                    val dx = x0 + 3f * d + (s / 16f) * (colW - 10f * d)
                                    canvas.drawRect(dx, dy, dx + 2.6f * d, dy + 2.4f * d, fillP)
                                }
                            }
                        }
                    }
                    strokeP.color = if (isSel) 0xFFFDE047.toInt() else 0x55334155
                    strokeP.strokeWidth = if (isSel) 1.8f * d else 0.8f * d
                    canvas.drawRoundRect(rectTmp, 5f * d, 5f * d, strokeP)
                }
            }
            if (playStep in 0 until 64) {
                val px = lblW + (playStep / 64f) * (w - lblW - 6f * d)
                strokeP.color = 0xCC38BDF8.toInt(); strokeP.strokeWidth = 1.6f * d
                canvas.drawLine(px, 0f, px, h, strokeP)
            }
        }
    }

    private class BarStepPianoRollCanvas(
        context: Context,
        private val onEdited: () -> Unit,
    ) : View(context) {
        var selTrack: Int = 2
        var selBar: Int = 0
        var baseOctave: Int = 5
        var playStep: Int = -1
        private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        private val laneColors = intArrayOf(0xFF0EA5E9.toInt(), 0xFFA78BFA.toInt(), 0xFF34D399.toInt())

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val lblW = 36f * d
                val gridW = (width - lblW - 4f * d).coerceAtLeast(1f)
                val step = (((event.x - lblW) / gridW) * 16f).toInt().coerceIn(0, 15)
                val eng = EngineEarMidiEngine
                if (selTrack < 3) {
                    val rows = 13
                    val rowFromTop = ((event.y / height.toFloat().coerceAtLeast(1f)) * rows).toInt().coerceIn(0, rows - 1)
                    val baseMidi = ((baseOctave + 1) * 12).coerceIn(24, 84)
                    val midiNote = (baseMidi + (rows - 1 - rowFromTop)).coerceIn(24, 96)
                    EngineEarMidiTrackEditorEngine.toggleStepNoteNoOverlap(selTrack, selBar, step, midiNote, hold = 2)
                } else {
                    val dr = ((event.y / height.toFloat().coerceAtLeast(1f)) * 8f).toInt().coerceIn(0, 7)
                    val g = selBar * 16 + step
                    eng.pattern[dr][g] = !eng.pattern[dr][g]
                    if (eng.banksInitialized) eng.saveWorkingBuffersToBank(eng.activeSongBank)
                    eng.publishPatternSnapshot()
                }
                onEdited()
                invalidate()
                return true
            }
            return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val eng = EngineEarMidiEngine
            val w = width.toFloat(); val h = height.toFloat()
            val lblW = 36f * d
            val cellW = (w - lblW - 4f * d) / 16f
            canvas.drawColor(0xFF030C11.toInt())

            if (selTrack == 3) {
                val cellH = h / 8f
                val off = selBar * 16
                for (dr in 0 until 8) {
                    val y0 = dr * cellH
                    txtP.textAlign = Paint.Align.LEFT; txtP.textSize = 9.0f * d; txtP.color = 0xFFF59E0B.toInt()
                    canvas.drawText(DRUM_SHORT_NAMES[dr], 4f * d, y0 + cellH * 0.65f, txtP)
                    for (s in 0 until 16) {
                        val x0 = lblW + s * cellW
                        val active = eng.pattern[dr][off + s]
                        fillP.color = when {
                            active -> 0xFFF59E0B.toInt()
                            s % 4 == 0 -> 0xFF0D2530.toInt()
                            else -> 0xFF07161E.toInt()
                        }
                        canvas.drawRect(x0 + 1f, y0 + 1.5f * d, x0 + cellW - 1f, y0 + cellH - 1.5f * d, fillP)
                    }
                }
            } else {
                val rows = 13
                val cellH = h / rows.toFloat()
                val baseMidi = ((baseOctave + 1) * 12).coerceIn(24, 84)
                val off = selBar * 16
                for (r in 0 until rows) {
                    val midi = baseMidi + (rows - 1 - r)
                    val pc = midi % 12
                    val y0 = r * cellH
                    val rowBg = when {
                        pc in C_PENT_PC -> 0xFF0C222B.toInt()
                        pc in C_MAJ_PC -> 0xFF081922.toInt()
                        else -> 0xFF040E14.toInt()
                    }
                    fillP.color = rowBg
                    canvas.drawRect(lblW, y0, w, y0 + cellH - 1f, fillP)
                    txtP.textAlign = Paint.Align.LEFT; txtP.textSize = 8.0f * d
                    txtP.color = if (pc in C_PENT_PC) 0xFF7DD3FC.toInt() else 0xFF64748B.toInt()
                    canvas.drawText("${NOTE_NAMES[pc]}${(midi / 12) - 1}", 3f * d, y0 + cellH * 0.72f, txtP)
                }
                for (s in 0 until 16) {
                    val x = lblW + s * cellW
                    strokeP.color = if (s % 4 == 0) 0x5538BDF8 else 0x22334155
                    strokeP.strokeWidth = if (s % 4 == 0) 1.1f * d else 0.7f * d
                    canvas.drawLine(x, 0f, x, h, strokeP)
                }
                // Ghost notes from other synth layers
                for (ol in 0 until 3) {
                    if (ol == selTrack) continue
                    fillP.color = (laneColors[ol] and 0x00FFFFFF) or 0x3A000000
                    for (s in 0 until 16) {
                        val n = eng.synthLayerNotes[ol][off + s]
                        val rowIdx = (rows - 1) - (n - baseMidi)
                        if (n >= 12 && rowIdx in 0 until rows) {
                            val hold = eng.synthLayerStepGates[ol][off + s].coerceIn(1, 16 - s)
                            canvas.drawRect(lblW + s * cellW + 1f, rowIdx * cellH + 2f, lblW + (s + hold) * cellW - 1f, (rowIdx + 1) * cellH - 2f, fillP)
                        }
                    }
                }
                // Active layer notes
                fillP.color = laneColors[selTrack]
                for (s in 0 until 16) {
                    val n = eng.synthLayerNotes[selTrack][off + s]
                    val rowIdx = (rows - 1) - (n - baseMidi)
                    if (n >= 12 && rowIdx in 0 until rows) {
                        val hold = eng.synthLayerStepGates[selTrack][off + s].coerceIn(1, 16 - s)
                        canvas.drawRoundRect(
                            RectF(lblW + s * cellW + 1f, rowIdx * cellH + 1.5f, lblW + (s + hold) * cellW - 1f, (rowIdx + 1) * cellH - 1.5f),
                            3f * d, 3f * d, fillP,
                        )
                    }
                }
            }
            if (playStep in (selBar * 16) until ((selBar + 1) * 16)) {
                val ps = playStep % 16
                strokeP.color = 0xDDFDE047.toInt(); strokeP.strokeWidth = 1.6f * d
                val px = lblW + ps * cellW
                canvas.drawLine(px, 0f, px, h, strokeP)
            }
        }
    }

    private class TrackEditorDialog(
        private val activity: Activity,
        private val onChanged: (() -> Unit)?,
    ) : Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar) {
        private val uiHandler = Handler(Looper.getMainLooper())
        private var selTrack: Int = 2
        private var selBar: Int = 0
        private var rollOctave: Int = 5
        private lateinit var arrangementView: ArrangementOverviewCanvas
        private lateinit var rollView: BarStepPianoRollCanvas
        private lateinit var selectionTv: TextView
        private lateinit var playBtn: Button
        private lateinit var arpBtn: Button
        private lateinit var bankBtn: Button
        private lateinit var voiceBtn: Button
        private lateinit var muteBtn: Button

        private var lastSeenBank: Int = -1
        private val stepListener: (Int) -> Unit = { gStep ->
            uiHandler.post {
                if (!isShowing) return@post
                val curB = EngineEarMidiEngine.activeSongBank
                if (curB != lastSeenBank) {
                    lastSeenBank = curB
                    refreshControls()
                }
                arrangementView.playStep = gStep
                rollView.playStep = gStep
                arrangementView.invalidate()
                rollView.invalidate()
            }
        }

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            val tf = SenviaPreferences.activeTypeface(activity)
            val fallbackTop = (40 * d).roundToInt()

            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFF041016.toInt())
                setPadding((8 * d).roundToInt(), fallbackTop, (8 * d).roundToInt(), (10 * d).roundToInt())
                setOnApplyWindowInsetsListener { v, insets ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                        v.setPadding(bars.left + (8 * d).roundToInt(), max(bars.top, fallbackTop), bars.right + (8 * d).roundToInt(), bars.bottom + (10 * d).roundToInt())
                    }
                    insets
                }
            }

            fun mkBtn(lbl: String, accent: Int, onClick: () -> Unit): Button = Button(activity).apply {
                text = lbl; typeface = tf; textSize = 9.0f; isAllCaps = false; maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), accent, 9f, 1)
                setPadding((8 * d).roundToInt(), (5 * d).roundToInt(), (8 * d).roundToInt(), (5 * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (30 * d).roundToInt()).apply {
                    rightMargin = (4 * d).roundToInt()
                }
                setOnClickListener { onClick() }
            }

            val topBar = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            topBar.addView(TextView(activity).apply {
                text = "Track Editor"
                typeface = tf; textSize = 12.2f; maxLines = 1; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            playBtn = mkBtn("▶ Play", SenviaUiChrome.PRIMARY_CYAN) {
                EngineEarMidiEngine.toggleSequencer()
                refreshControls()
            }
            fun stepEditorBank(delta: Int) {
                val eng = EngineEarMidiEngine
                val activeCnt = max(1, eng.activeBankCountForSong())
                val next = ((eng.activeSongBank + delta) % activeCnt + activeCnt) % activeCnt
                eng.selectSongBank(next)
                lastSeenBank = next
                refreshControls()
                onChanged?.invoke()
            }
            val prevBankBtn = mkBtn("◀Bk", 0xFFA78BFA.toInt()) { stepEditorBank(-1) }
            bankBtn = mkBtn("Bk 1/1", 0xFFA78BFA.toInt()) {
                val eng = EngineEarMidiEngine
                val activeCnt = max(1, eng.activeBankCountForSong())
                val banks = (0 until activeCnt).map { b ->
                    val mark = if (b == eng.activeSongBank) "✓ " else ""
                    val sec = EngineEarMastersWalkthrough.sectionTitleForBank(b)
                    "${mark}Bank ${b + 1}/$activeCnt (Bars ${b * 4 + 1}–${b * 4 + 4}) • $sec"
                }.toTypedArray()
                AlertDialog.Builder(activity)
                    .setTitle("Select 4-Bar Song Bank (${eng.songLengthBars} Bars)")
                    .setItems(banks) { _, which ->
                        eng.selectSongBank(which)
                        lastSeenBank = which
                        refreshControls()
                        onChanged?.invoke()
                    }.show()
            }
            val nextBankBtn = mkBtn("Bk▶", 0xFFA78BFA.toInt()) { stepEditorBank(+1) }
            arpBtn = mkBtn("Arp", SenviaUiChrome.ACCENT_GOLD) {
                val modes = EngineEarMidiEngine.ArpMode.values()
                AlertDialog.Builder(activity)
                    .setTitle("Arpeggiator Scale")
                    .setItems(modes.map { it.shortLabel }.toTypedArray()) { _, which ->
                        EngineEarMidiEngine.arpMode = modes[which]
                        EngineEarMidiEngine.keyboardArpEnabled = (modes[which] != EngineEarMidiEngine.ArpMode.OFF)
                        EngineEarMidiEngine.publishPatternSnapshot()
                        refreshControls()
                        onChanged?.invoke()
                    }.show()
            }
            topBar.addView(playBtn)
            topBar.addView(prevBankBtn)
            topBar.addView(bankBtn)
            topBar.addView(nextBankBtn)
            topBar.addView(arpBtn)
            topBar.addView(mkBtn("Close", SenviaUiChrome.BORDER_TEAL) { dismiss() }.apply {
                (layoutParams as LinearLayout.LayoutParams).rightMargin = 0
            })
            root.addView(topBar)

            selectionTv = TextView(activity).apply {
                typeface = Typeface.MONOSPACE; textSize = 9.0f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
            }
            root.addView(selectionTv)

            arrangementView = ArrangementOverviewCanvas(activity) { t, b ->
                selTrack = t; selBar = b
                rollOctave = when (t) { 0 -> 2; 1 -> 4; else -> 5 }
                if (t < 3) EngineEarMidiEngine.selectSynthLayer(t, activity)
                EngineEarMidiEngine.activePage = b
                refreshControls()
                onChanged?.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (176 * d).roundToInt())
            }
            root.addView(arrangementView)

            val actionScroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
            }
            val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            voiceBtn = mkBtn("Voice", SenviaUiChrome.ACCENT_GOLD) {
                if (selTrack >= 3) return@mkBtn
                val presets = EngineEarMidiEngine.InstrumentPreset.values()
                AlertDialog.Builder(activity)
                    .setTitle("Bar ${selBar + 1} Instrument (${EngineEarMidiEngine.SYNTH_LAYER_LABELS[selTrack]})")
                    .setItems(presets.map { it.shortTitle }.toTypedArray()) { _, which ->
                        EngineEarMidiEngine.pageLayerInstruments[selTrack][selBar] = presets[which]
                        if (selTrack == EngineEarMidiEngine.activeSynthLayer) {
                            EngineEarMidiEngine.activeInstrument = presets[which]
                        }
                        if (EngineEarMidiEngine.banksInitialized) EngineEarMidiEngine.saveWorkingBuffersToBank(EngineEarMidiEngine.activeSongBank)
                        EngineEarMidiEngine.publishPatternSnapshot()
                        refreshControls(); onChanged?.invoke()
                    }.show()
            }
            muteBtn = mkBtn("Mute", 0xFFEF4444.toInt()) {
                if (selTrack < 3) {
                    EngineEarMidiEngine.toggleSynthLayerMute(selTrack)
                    refreshControls(); onChanged?.invoke()
                }
            }
            actRow.addView(voiceBtn)
            actRow.addView(muteBtn)
            actRow.addView(mkBtn("✨ Maj Pent Arp", 0xFF34D399.toInt()) {
                if (selTrack < 3) {
                    val rootN = when (selTrack) { 0 -> 36; 1 -> 60; else -> 72 }
                    EngineEarMidiTrackEditorEngine.seedMajorPentatonicArpOnPage(selTrack, selBar, rootN, selBar)
                    refreshControls(); onChanged?.invoke()
                }
            })
            actRow.addView(mkBtn("🎸 Guitar Solo", 0xFFF97316.toInt()) {
                val style = if (EngineEarMidiEngine.activeSongBank in 18..23) "prince" else "hendrix"
                EngineEarMidiTrackEditorEngine.seedGuitarSoloBar(selBar, style)
                selTrack = 2; rollOctave = 5
                Toast.makeText(activity, "Seeded ${style.replaceFirstChar { it.uppercase() }} wah guitar solo on Bar ${EngineEarMidiEngine.activeSongBank * 4 + selBar + 1}", Toast.LENGTH_SHORT).show()
                refreshControls(); onChanged?.invoke()
            })
            actRow.addView(mkBtn("🥁 Funk Break", 0xFFF59E0B.toInt()) {
                EngineEarMidiTrackEditorEngine.seedPocketBreakBar(selBar)
                Toast.makeText(activity, "Seeded naked drum/clap pocket break on Bar ${EngineEarMidiEngine.activeSongBank * 4 + selBar + 1}", Toast.LENGTH_SHORT).show()
                refreshControls(); onChanged?.invoke()
            })
            actRow.addView(mkBtn("🎭 Rotate 4 Voices", SenviaUiChrome.ACCENT_GOLD) {
                if (selTrack < 3) {
                    EngineEarMidiTrackEditorEngine.rotateEnsembleVoicesAcrossPages(selTrack)
                    Toast.makeText(activity, "Rotated 4 distinct instruments across Bars 1–4", Toast.LENGTH_SHORT).show()
                    refreshControls(); onChanged?.invoke()
                }
            })
            actRow.addView(mkBtn("Oct-", SenviaUiChrome.BORDER_TEAL) { rollOctave = (rollOctave - 1).coerceIn(1, 6); refreshControls() })
            actRow.addView(mkBtn("Oct+", SenviaUiChrome.BORDER_TEAL) { rollOctave = (rollOctave + 1).coerceIn(1, 6); refreshControls() })
            actRow.addView(mkBtn("▼ -12", SenviaUiChrome.BORDER_TEAL) {
                if (selTrack < 3) { EngineEarMidiTrackEditorEngine.transposeTrackPage(selTrack, selBar, -12); refreshControls(); onChanged?.invoke() }
            })
            actRow.addView(mkBtn("▲ +12", SenviaUiChrome.BORDER_TEAL) {
                if (selTrack < 3) { EngineEarMidiTrackEditorEngine.transposeTrackPage(selTrack, selBar, +12); refreshControls(); onChanged?.invoke() }
            })
            actRow.addView(mkBtn("Copy->All 4", SenviaUiChrome.PRIMARY_CYAN) {
                if (selTrack < 3) { EngineEarMidiTrackEditorEngine.copyBarAcrossAllPages(selTrack, selBar); refreshControls(); onChanged?.invoke() }
            })
            actRow.addView(mkBtn("Clear Bar", 0xFFEF4444.toInt()) {
                val off = selBar * 16
                if (selTrack < 3) {
                    for (s in 0 until 16) {
                        EngineEarMidiEngine.synthLayerNotes[selTrack][off + s] = -1
                        EngineEarMidiEngine.synthLayerStepGates[selTrack][off + s] = 1
                    }
                } else {
                    for (dr in 0 until 8) EngineEarMidiEngine.pattern[dr].fill(false, off, off + 16)
                }
                if (EngineEarMidiEngine.banksInitialized) EngineEarMidiEngine.saveWorkingBuffersToBank(EngineEarMidiEngine.activeSongBank)
                EngineEarMidiEngine.publishPatternSnapshot()
                refreshControls(); onChanged?.invoke()
            })
            actionScroll.addView(actRow)
            root.addView(actionScroll)

            rollView = BarStepPianoRollCanvas(activity) {
                arrangementView.invalidate()
                onChanged?.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            root.addView(rollView)

            setContentView(root)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            root.requestApplyInsets()
            EngineEarMidiEngine.registerStepListener(stepListener)
            refreshControls()
        }

        private fun refreshControls() {
            val eng = EngineEarMidiEngine
            val activeCnt = max(1, eng.activeBankCountForSong())
            val curBank = eng.activeSongBank.coerceIn(0, EngineEarMidiEngine.MAX_SONG_BANKS - 1)
            val globalBar = curBank * 4 + selBar + 1
            val section = EngineEarMastersWalkthrough.sectionTitleForBank(curBank)
            lastSeenBank = curBank
            arrangementView.selTrack = selTrack; arrangementView.selBar = selBar
            rollView.selTrack = selTrack; rollView.selBar = selBar; rollView.baseOctave = rollOctave
            playBtn.text = if (eng.seqPlaying) "■ Stop" else "▶ Play"
            bankBtn.text = "Bk ${curBank + 1}/$activeCnt"
            arpBtn.text = "${eng.arpMode.shortLabel} ▾"
            if (selTrack < 3) {
                val inst = eng.pageLayerInstruments[selTrack][selBar]
                voiceBtn.text = "Voice: ${inst.shortTitle} ▾"
                muteBtn.text = if (eng.synthLayerMuted[selTrack]) "Unmute" else "Mute"
                selectionTv.text = "B$globalBar/${eng.songLengthBars} • $section\n${EngineEarMidiEngine.SYNTH_LAYER_LABELS[selTrack]} • ${inst.shortTitle} • Oct $rollOctave"
            } else {
                voiceBtn.text = "Kit: ${eng.activeDrumKit.shortTitle}"
                muteBtn.text = "Drums"
                selectionTv.text = "B$globalBar/${eng.songLengthBars} • $section\nDRUMS • ${eng.activeDrumKit.shortTitle} (tap grid to toggle hits)"
            }
            arrangementView.invalidate()
            rollView.invalidate()
        }

        override fun dismiss() {
            EngineEarMidiEngine.unregisterStepListener(stepListener)
            uiHandler.removeCallbacksAndMessages(null)
            super.dismiss()
        }
    }
}
