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
import com.senvia.workspace.audio.EngineEarMidiEngine.ArpDirection
import com.senvia.workspace.audio.EngineEarMidiEngine.ArpMode
import com.senvia.workspace.audio.EngineEarMidiEngine.AudioBusDiagnosticsSnapshot
import com.senvia.workspace.audio.EngineEarMidiEngine.DrumKitPreset
import com.senvia.workspace.audio.EngineEarMidiEngine.InstrumentPreset
import com.senvia.workspace.audio.EngineEarMidiEngine.LiveRecordScope
import com.senvia.workspace.audio.EngineEarMidiEngine.MidiLoopMode
import com.senvia.workspace.audio.EngineEarMidiEngine.SynthChordVoicing

// Extracted from EngineEarMidiStudio.kt to stay under 100 declarations per file.

internal class RetainedSessionCapture(
    val bankCount: Int,
    val encodedBanks: Array<ByteArray>,
    val patternNameSnap: String,
    val songBarsSnap: Int,
    val activeBankSnap: Int,
    val activePageSnap: Int,
    val activeLayerSnap: Int,
    val loopModeOrdSnap: Int,
    val chain4pSnap: Boolean,
    val swingSnap: Int,
    val octSnap: Int,
    val rootSnap: Int,
    val genRateSnap: Float,
    val fxCsvSnap: String,
    val velCsvSnap: String,
)

internal fun EngineEarMidiEngine.ensureRetainHandler(): Handler {
    var h = retainHandler
    if (h == null) {
        val t = HandlerThread("senvia-midi-retain").apply { isDaemon = true; start() }
        retainThread = t
        h = Handler(t.looper)
        retainHandler = h
    }
    return h
}

internal fun EngineEarMidiEngine.commitCurrentSongState(immediate: Boolean = false) {
    if (suppressAutoRetain || cachedAppContext == null) return
    val h = ensureRetainHandler()
    h.removeCallbacks(retainSaveRunnable)
    if (immediate) h.post(retainSaveRunnable) else h.postDelayed(retainSaveRunnable, 320L)
}

@Synchronized
internal fun EngineEarMidiEngine.captureBankSnapshot(bankIdx: Int): MidiPatternSnapshot {
    val b = bankIdx.coerceIn(0, MAX_SONG_BANKS - 1)
    if (b == activeSongBank) return capturePatternSnapshot()
    return MidiPatternSnapshot(
        activeInstrument = bankPageLayerInstruments[b][0][activePage.coerceIn(0, NUM_PAGES - 1)],
        activeDrumKit = activeDrumKit,
        pageInstrumentsIn = bankPageLayerInstruments[b][0],
        bpm = bpm,
        arpMode = arpMode,
        cutoffLaneEnabled = cutoffLaneEnabled,
        drumGridIn = bankPatterns[b],
        synthNotesIn = bankSynthLayerNotes[b][0],
        stepCutoffNormIn = bankStepCutoffs[b],
        synthLayerNotesIn = bankSynthLayerNotes[b],
        pageLayerInstrumentsIn = bankPageLayerInstruments[b],
        synthLayerVoicingIn = synthLayerVoicing,
        synthLayerMutedIn = synthLayerMuted,
        synthLayerVolumeIn = synthLayerVolume,
        sidechainAmountIn = sidechainAmount,
        synthLayerStepGatesIn = bankSynthLayerStepGates[b],
    )
}

internal fun EngineEarMidiEngine.persistRetainedCurrentSongBlocking() {
    val ctx = cachedAppContext ?: return
    if (suppressAutoRetain) return
    val sessionDir = File(ctx.filesDir, "midi_current_session")
    runCatching { sessionDir.mkdirs() }
    val cap = synchronized(this) {
        if (banksInitialized) {
            saveWorkingBuffersToBank(activeSongBank)
        }
        val bankCount = activeBankCountForSong().coerceIn(1, MAX_SONG_BANKS)
        val encodedBanks = Array(bankCount) { b -> SenviaMidiCodec.encode(captureBankSnapshot(b)) }
        val fxVals = ArrayList<Float>(24).apply {
            add(driveAmount); add(phaserAmount); add(flangerAmount); add(delayAmount)
            add(reverbAmount); add(compressorAmount); add(sidechainAmount); add(stereoPan)
            add(formantX); add(formantY); add(if (formantBypass) 1f else 0f)
            for (c in 0 until 4) {
                add(channelEqLow[c]); add(channelEqMid[c]); add(channelEqHigh[c])
            }
        }
        val velSb = StringBuilder(TOTAL_STEPS * 8 * 5)
        for (v in 0 until 8) {
            for (st in 0 until TOTAL_STEPS) {
                if (v > 0 || st > 0) velSb.append(',')
                velSb.append((patternVelocity[v][st].coerceIn(0.2f, 1.0f) * 100f).roundToInt())
            }
        }
        RetainedSessionCapture(
            bankCount = bankCount,
            encodedBanks = encodedBanks,
            patternNameSnap = loadedPatternName,
            songBarsSnap = songLengthBars,
            activeBankSnap = activeSongBank.coerceIn(0, MAX_SONG_BANKS - 1),
            activePageSnap = activePage.coerceIn(0, NUM_PAGES - 1),
            activeLayerSnap = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1),
            loopModeOrdSnap = loopMode.ordinal,
            chain4pSnap = chainAll4Pages,
            swingSnap = swingPercent,
            octSnap = keyboardOctave,
            rootSnap = rootMidiNote,
            genRateSnap = generativeRateHz,
            fxCsvSnap = fxVals.joinToString(",") { String.format(Locale.US, "%.4f", it) },
            velCsvSnap = velSb.toString(),
        )
    }

    for (b in 0 until cap.bankCount) {
        val bytes = cap.encodedBanks[b]
        val out = File(sessionDir, "retained_bank_$b.mid")
        val tmp = File(sessionDir, "retained_bank_$b.mid.tmp")
        runCatching {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            if (!tmp.renameTo(out)) {
                FileOutputStream(out).use { fos ->
                    fos.write(bytes)
                    fos.fd.sync()
                }
                tmp.delete()
            }
        }
    }
    val prefs = ctx.getSharedPreferences(RETAIN_PREFS_NAME, Context.MODE_PRIVATE)
    prefs.edit()
        .putBoolean("retained_has_current", true)
        .putString("retained_pattern_name", cap.patternNameSnap)
        .putInt("retained_song_bars", cap.songBarsSnap)
        .putInt("retained_active_bank", cap.activeBankSnap)
        .putInt("retained_bank_count", cap.bankCount)
        .putInt("retained_active_page", cap.activePageSnap)
        .putInt("retained_active_layer", cap.activeLayerSnap)
        .putInt("retained_loop_mode", cap.loopModeOrdSnap)
        .putBoolean("retained_chain_4p", cap.chain4pSnap)
        .putInt("retained_swing_pct", cap.swingSnap)
        .putInt("retained_octave", cap.octSnap)
        .putInt("retained_root_note", cap.rootSnap)
        .putFloat("retained_gen_rate_hz", cap.genRateSnap)
        .putString("retained_fx_csv", cap.fxCsvSnap)
        .putString("retained_vel_csv", cap.velCsvSnap)
        .apply()
}

@Synchronized
internal fun EngineEarMidiEngine.restoreRetainedCurrentSongIfNeeded(context: Context) {
    if (currentSongRestoredFromDisk) return
    currentSongRestoredFromDisk = true
    val appCtx = context.applicationContext ?: context
    val prefs = appCtx.getSharedPreferences(RETAIN_PREFS_NAME, Context.MODE_PRIVATE)
    val hasCurrent = prefs.getBoolean("retained_has_current", false)
    val sessionDir = File(appCtx.filesDir, "midi_current_session")
    val bank0File = File(sessionDir, "retained_bank_0.mid")
    val prevSuppress = suppressAutoRetain
    suppressAutoRetain = true
    try {
        if (!hasCurrent || !bank0File.isFile || bank0File.length() < 18L) {
            seedDeepHouseStarterSong()
            return
        }
        val savedBankCount = prefs.getInt("retained_bank_count", 1).coerceIn(1, MAX_SONG_BANKS)
        var restoredAny = false
        for (b in 0 until savedBankCount) {
            val bf = File(sessionDir, "retained_bank_$b.mid")
            if (!bf.isFile || bf.length() < 18L) continue
            val decoded = runCatching { SenviaMidiCodec.decode(bf.readBytes()) }.getOrNull() ?: continue
            restoredAny = true
            for (v in 0 until 8) {
                System.arraycopy(decoded.drumGrid[v], 0, bankPatterns[b][v], 0, TOTAL_STEPS)
            }
            for (l in 0 until SYNTH_VOICE_COUNT) {
                System.arraycopy(decoded.synthLayerNotes[l], 0, bankSynthLayerNotes[b][l], 0, TOTAL_STEPS)
                System.arraycopy(decoded.synthLayerStepGates[l], 0, bankSynthLayerStepGates[b][l], 0, TOTAL_STEPS)
                for (p in 0 until NUM_PAGES) {
                    bankPageLayerInstruments[b][l][p] = decoded.pageLayerInstruments[l][p]
                }
            }
            System.arraycopy(decoded.synthLayerNotes[0], 0, bankSynthNotes[b], 0, TOTAL_STEPS)
            System.arraycopy(decoded.stepCutoffNorm, 0, bankStepCutoffs[b], 0, TOTAL_STEPS)
            if (b == 0) applyPatternSnapshot(decoded)
        }
        if (!restoredAny) {
            seedDeepHouseStarterSong()
            return
        }
        songLengthBars = prefs.getInt("retained_song_bars", 4).coerceIn(4, 32)
        activeSongBank = prefs.getInt("retained_active_bank", 0).coerceIn(0, (savedBankCount - 1).coerceAtLeast(0))
        banksInitialized = true
        loadWorkingBuffersFromBank(activeSongBank)
        activePage = prefs.getInt("retained_active_page", 0).coerceIn(0, NUM_PAGES - 1)
        activeSynthLayer = prefs.getInt("retained_active_layer", 0).coerceIn(0, SYNTH_VOICE_COUNT - 1)
        val lmOrd = prefs.getInt("retained_loop_mode", MidiLoopMode.LOOP_SONG.ordinal)
        loopMode = MidiLoopMode.values().getOrElse(lmOrd) { MidiLoopMode.LOOP_SONG }
        chainAll4Pages = prefs.getBoolean("retained_chain_4p", true)
        swingPercent = prefs.getInt("retained_swing_pct", 54).coerceIn(50, 68)
        keyboardOctave = prefs.getInt("retained_octave", 3).coerceIn(1, 6)
        rootMidiNote = prefs.getInt("retained_root_note", 48).coerceIn(24, 96)
        generativeRateHz = prefs.getFloat("retained_gen_rate_hz", 4.50f).coerceIn(0.50f, 16.00f)
        loadedPatternName = prefs.getString("retained_pattern_name", loadedPatternName)?.takeIf { it.isNotBlank() } ?: loadedPatternName
        val fxTokens = prefs.getString("retained_fx_csv", null)?.split(",")
        if (fxTokens != null && fxTokens.size >= 23) {
            driveAmount = (fxTokens[0].toFloatOrNull() ?: driveAmount).coerceIn(0f, 1f)
            phaserAmount = (fxTokens[1].toFloatOrNull() ?: phaserAmount).coerceIn(0f, 1f)
            flangerAmount = (fxTokens[2].toFloatOrNull() ?: flangerAmount).coerceIn(0f, 1f)
            delayAmount = (fxTokens[3].toFloatOrNull() ?: delayAmount).coerceIn(0f, 1f)
            reverbAmount = (fxTokens[4].toFloatOrNull() ?: reverbAmount).coerceIn(0f, 1f)
            compressorAmount = (fxTokens[5].toFloatOrNull() ?: compressorAmount).coerceIn(0f, 1f)
            sidechainAmount = (fxTokens[6].toFloatOrNull() ?: sidechainAmount).coerceIn(0f, 1f)
            stereoPan = (fxTokens[7].toFloatOrNull() ?: stereoPan).coerceIn(-1f, 1f)
            formantX = (fxTokens[8].toFloatOrNull() ?: formantX).coerceIn(0f, 1f)
            formantY = (fxTokens[9].toFloatOrNull() ?: formantY).coerceIn(0f, 1f)
            formantBypass = (fxTokens[10].toFloatOrNull() ?: 0f) >= 0.5f
            for (c in 0 until 4) {
                val baseIdx = 11 + c * 3
                channelEqLow[c] = (fxTokens[baseIdx].toFloatOrNull() ?: 1f).coerceIn(0f, 2f)
                channelEqMid[c] = (fxTokens[baseIdx + 1].toFloatOrNull() ?: 1f).coerceIn(0f, 2f)
                channelEqHigh[c] = (fxTokens[baseIdx + 2].toFloatOrNull() ?: 1f).coerceIn(0f, 2f)
            }
        }
        val velTokens = prefs.getString("retained_vel_csv", null)?.split(",")
        if (velTokens != null && velTokens.size == TOTAL_STEPS * 8) {
            var vi = 0
            for (v in 0 until 8) {
                for (st in 0 until TOTAL_STEPS) {
                    val parsed = (velTokens[vi++].toIntOrNull() ?: 90) / 100f
                    patternVelocity[v][st] = parsed.coerceIn(0.2f, 1.0f)
                    bankVelocities[activeSongBank][v][st] = patternVelocity[v][st]
                }
            }
        }
        activeInstrument = pageLayerInstruments[activeSynthLayer][activePage]
        publishPatternSnapshot()
    } finally {
        suppressAutoRetain = prevSuppress
    }
}

internal fun EngineEarMidiEngine.quantizeMidiToActiveAvScale(rawMidi: Int): Int {
    if (!avScaleLockEnabled) return rawMidi.coerceIn(12, 108)
    val ivs = avScaleIntervals
    if (ivs.isEmpty() || ivs.size >= 12) return rawMidi.coerceIn(12, 108)
    val root = ((avRootKeySemitone % 12) + 12) % 12
    val rel = ((rawMidi - root) % 12 + 12) % 12
    var bestPc = ivs[0] % 12
    var bestDist = 99
    for (rawIv in ivs) {
        val pc = ((rawIv % 12) + 12) % 12
        val dUp = (pc - rel + 12) % 12
        val dDn = (rel - pc + 12) % 12
        val dist = minOf(dUp, dDn)
        if (dist < bestDist) {
            bestDist = dist
            bestPc = pc
        }
    }
    val octave = Math.floorDiv(rawMidi - root, 12)
    val cand = octave * 12 + root + bestPc
    val diff = cand - rawMidi
    val snapped = when {
        diff > 6 -> cand - 12
        diff < -6 -> cand + 12
        else -> cand
    }
    return snapped.coerceIn(12, 108)
}

internal fun EngineEarMidiEngine.resolveDirectionalArpInterval(intervals: IntArray, stepIndex: Int, dir: ArpDirection = arpDirection): Int {
    if (intervals.isEmpty()) return 0
    val n = intervals.size
    if (n == 1) return intervals[0]
    return when (dir) {
        ArpDirection.UP -> intervals[stepIndex.mod(n)]
        ArpDirection.DOWN -> intervals[(n - 1) - stepIndex.mod(n)]
        ArpDirection.UP_DOWN -> {
            val period = (n * 2 - 2).coerceAtLeast(1)
            val k = stepIndex.mod(period)
            val idx = if (k < n) k else (period - k)
            intervals[idx.coerceIn(0, n - 1)]
        }
    }
}

internal fun EngineEarMidiEngine.applyChannelEqPreset(ch: Int, low: Float, mid: Float, high: Float) {
    val c = ch.coerceIn(0, 3)
    channelEqLow[c] = low.coerceIn(0.0f, 2.0f)
    channelEqMid[c] = mid.coerceIn(0.0f, 2.0f)
    channelEqHigh[c] = high.coerceIn(0.0f, 2.0f)
}

internal data class FullEngineRuntimeState(
    val snapshot: MidiPatternSnapshot,
    val arpFifthsIndex: Int,
    val arpFifthsOffset: Int,
    val arpChordCursor: Int,
    val arpStepCounter: Int,
    val activePage: Int,
    val chainAll4Pages: Boolean,
    val rootMidiNote: Int,
    val keyboardOctave: Int,
    val stepRecordArmed: Boolean,
    val loadedPatternName: String,
)

private val EXPECTED_DEMO_STEMS = listOf(
    "00_midnight_deep_house",
    "01_canopy_epiano_808",
    "02_acid_303_909",
    "03_koto_harp_studio",
    "04_chiptune_arcade",
    "05_circle_of_fifths_arp",
    "06_electric_guitar_sanctuary",
)

@Synchronized
internal fun EngineEarMidiEngine.saveWorkingBuffersToBank(bankIdx: Int = activeSongBank) {
    val b = bankIdx.coerceIn(0, MAX_SONG_BANKS - 1)
    for (v in 0 until 8) {
        System.arraycopy(pattern[v], 0, bankPatterns[b][v], 0, TOTAL_STEPS)
        System.arraycopy(patternVelocity[v], 0, bankVelocities[b][v], 0, TOTAL_STEPS)
    }
    System.arraycopy(synthNotes, 0, bankSynthNotes[b], 0, TOTAL_STEPS)
    for (l in 0 until SYNTH_VOICE_COUNT) {
        System.arraycopy(synthLayerNotes[l], 0, bankSynthLayerNotes[b][l], 0, TOTAL_STEPS)
        System.arraycopy(synthLayerStepGates[l], 0, bankSynthLayerStepGates[b][l], 0, TOTAL_STEPS)
        for (p in 0 until NUM_PAGES) {
            bankPageLayerInstruments[b][l][p] = pageLayerInstruments[l][p]
        }
    }
    System.arraycopy(stepCutoffNorm, 0, bankStepCutoffs[b], 0, TOTAL_STEPS)
    for (p in 0 until NUM_PAGES) {
        bankPageInstruments[b][p] = pageInstruments[p]
    }
}

@Synchronized
internal fun EngineEarMidiEngine.loadWorkingBuffersFromBank(bankIdx: Int) {
    val b = bankIdx.coerceIn(0, MAX_SONG_BANKS - 1)
    for (v in 0 until 8) {
        System.arraycopy(bankPatterns[b][v], 0, pattern[v], 0, TOTAL_STEPS)
        System.arraycopy(bankVelocities[b][v], 0, patternVelocity[v], 0, TOTAL_STEPS)
    }
    for (l in 0 until SYNTH_VOICE_COUNT) {
        System.arraycopy(bankSynthLayerNotes[b][l], 0, synthLayerNotes[l], 0, TOTAL_STEPS)
        System.arraycopy(bankSynthLayerStepGates[b][l], 0, synthLayerStepGates[l], 0, TOTAL_STEPS)
        for (p in 0 until NUM_PAGES) {
            pageLayerInstruments[l][p] = bankPageLayerInstruments[b][l][p]
        }
    }
    System.arraycopy(bankStepCutoffs[b], 0, stepCutoffNorm, 0, TOTAL_STEPS)
    activeInstrument = pageLayerInstruments[activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)][activePage.coerceIn(0, NUM_PAGES - 1)]
    publishPatternSnapshot()
}

@Synchronized
internal fun EngineEarMidiEngine.ensureAllSongBanksSeeded() {
    if (banksInitialized) return
    for (b in 0 until MAX_SONG_BANKS) {
        saveWorkingBuffersToBank(b)
    }
    banksInitialized = true
}

@Synchronized
internal fun EngineEarMidiEngine.recordLiveMelodyNote(midiNote: Int): Int {
    if (liveRecordScope == LiveRecordScope.OFF || midiNote !in 12..108) return -1
    if (!seqPlaying) {
        startPlayback()
    }
    val cur = currentStep.get().coerceIn(0, TOTAL_STEPS - 1)
    val targetStep = if (liveRecordScope == LiveRecordScope.REC_ONE_PAGE) {
        activePage.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE + (cur % STEPS_PER_PAGE)
    } else {
        cur
    }
    val l = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
    synthLayerNotes[l][targetStep] = midiNote
    synthLayerStepGates[l][targetStep] = 1
    saveWorkingBuffersToBank(activeSongBank)
    publishPatternSnapshot()
    return targetStep
}

internal fun EngineEarMidiEngine.dispatchStepToUiListeners(globalStep: Int) {
    if (stepListeners.isEmpty()) return
    uiHandler.post {
        for (listener in stepListeners) {
            runCatching { listener(globalStep) }
        }
    }
}

@Synchronized
internal fun EngineEarMidiEngine.capturePatternSnapshot(): MidiPatternSnapshot =
    MidiPatternSnapshot(
        activeInstrument = activeInstrument,
        activeDrumKit = activeDrumKit,
        pageInstrumentsIn = pageInstruments,
        bpm = bpm,
        arpMode = arpMode,
        cutoffLaneEnabled = cutoffLaneEnabled,
        drumGridIn = pattern,
        synthNotesIn = synthNotes,
        stepCutoffNormIn = stepCutoffNorm,
        synthLayerNotesIn = synthLayerNotes,
        pageLayerInstrumentsIn = pageLayerInstruments,
        synthLayerVoicingIn = synthLayerVoicing,
        synthLayerMutedIn = synthLayerMuted,
        synthLayerVolumeIn = synthLayerVolume,
        sidechainAmountIn = sidechainAmount,
        synthLayerStepGatesIn = synthLayerStepGates,
    )

internal fun EngineEarMidiEngine.currentPatternSnapshot(): MidiPatternSnapshot =
    publishedSnapshotRef.get() ?: publishPatternSnapshot()

@Synchronized
internal fun EngineEarMidiEngine.applyPatternSnapshot(snap: MidiPatternSnapshot) {
    activeDrumKit = snap.activeDrumKit
    bpm = snap.bpm
    arpMode = snap.arpMode
    cutoffLaneEnabled = snap.cutoffLaneEnabled
    sidechainAmount = snap.sidechainAmount
    for (v in 0 until 8) {
        System.arraycopy(snap.drumGrid[v], 0, pattern[v], 0, TOTAL_STEPS)
    }
    for (l in 0 until SYNTH_VOICE_COUNT) {
        System.arraycopy(snap.synthLayerNotes[l], 0, synthLayerNotes[l], 0, TOTAL_STEPS)
        for (p in 0 until NUM_PAGES) {
            pageLayerInstruments[l][p] = snap.pageLayerInstruments[l][p]
        }
        synthLayerVoicing[l] = snap.synthLayerVoicing[l]
        synthLayerMuted[l] = snap.synthLayerMuted[l]
        synthLayerVolume[l] = snap.synthLayerVolume[l]
        System.arraycopy(snap.synthLayerStepGates[l], 0, synthLayerStepGates[l], 0, TOTAL_STEPS)
    }
    System.arraycopy(snap.stepCutoffNorm, 0, stepCutoffNorm, 0, TOTAL_STEPS)
    val curLayer = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
    val curPage = activePage.coerceIn(0, NUM_PAGES - 1)
    activeInstrument = if (curLayer == 0) snap.activeInstrument else pageLayerInstruments[curLayer][curPage]
    publishedSnapshotRef.set(snap)
}

internal fun EngineEarMidiEngine.stepDurationSamples(globalStep: Int, base16th: Double): Double {
    val sw = swingPercent.coerceIn(50, 68)
    if (sw == 50) return base16th
    val ratio = (sw - 50) / 50.0
    return if ((globalStep and 1) == 0) base16th * (1.0 + ratio) else base16th * (1.0 - ratio)
}

@Synchronized
internal fun EngineEarMidiEngine.clearPageTrack(pageIdx: Int, voiceIdx: Int) {
    // Completely clears the selected track across ALL pages and song banks so no stale bars keep playing!
    clearTrackAllPages(voiceIdx)
}

@Synchronized
internal fun EngineEarMidiEngine.captureFullRuntimeState(): FullEngineRuntimeState =
    FullEngineRuntimeState(
        snapshot = capturePatternSnapshot(),
        arpFifthsIndex = arpFifthsIndex,
        arpFifthsOffset = arpFifthsOffset,
        arpChordCursor = arpChordCursor,
        arpStepCounter = arpStepCounter,
        activePage = activePage,
        chainAll4Pages = chainAll4Pages,
        rootMidiNote = rootMidiNote,
        keyboardOctave = keyboardOctave,
        stepRecordArmed = stepRecordArmed,
        loadedPatternName = loadedPatternName,
    )

@Synchronized
internal fun EngineEarMidiEngine.restoreFullRuntimeState(state: FullEngineRuntimeState) {
    applyPatternSnapshot(state.snapshot)
    arpFifthsIndex = state.arpFifthsIndex
    arpFifthsOffset = state.arpFifthsOffset
    arpChordCursor = state.arpChordCursor
    arpStepCounter = state.arpStepCounter
    activePage = state.activePage
    chainAll4Pages = state.chainAll4Pages
    rootMidiNote = state.rootMidiNote
    keyboardOctave = state.keyboardOctave
    stepRecordArmed = state.stepRecordArmed
    loadedPatternName = state.loadedPatternName
}

internal fun EngineEarMidiEngine.autoFrameOctaveForPage(pageIdx: Int, context: Context? = null) {
    val span = if (context != null) activeKeyboardKeyCount(context) else KEYBOARD_KEY_COUNT
    val pOff = pageIdx.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE
    val layerBuf = activeLayerNotes()
    val pageNotes = (0 until STEPS_PER_PAGE).map { layerBuf[pOff + it] }.filter { it >= 0 }
    if (pageNotes.isEmpty()) return
    val curBase = baseMidiNoteForOctave()
    val curTop = curBase + span - 1
    if (pageNotes.none { it in curBase..curTop }) {
        val minNote = pageNotes.minOrNull() ?: return
        val targetOct = ((minNote / 12) - 1).coerceIn(1, 6)
        keyboardOctave = targetOct
    }
}

@Synchronized
internal fun EngineEarMidiEngine.seedDefault4PagePattern() {
    seedSimpleClapBassStarterSong()
}

@Synchronized
internal fun EngineEarMidiEngine.cycleArpMode(): ArpMode {
    arpMode = arpMode.next()
    arpChordCursor = 0
    arpStepCounter = 0
    publishPatternSnapshot()
    publishBus()
    return arpMode
}

internal fun EngineEarMidiEngine.triggerCircleOfFifthsStep(globalStep: Int, snapOverride: MidiPatternSnapshot? = null): Int {
    val snap = currentPatternSnapshot()
    val activeSnap = snapOverride ?: snap
    val mode = activeSnap.arpMode
    val curLayer = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
    if (mode == ArpMode.OFF || mode.intervals.isEmpty()) return activeSnap.synthLayerNotes[curLayer][globalStep]
    if (arpStepCounter > 0 && arpStepCounter % STEPS_PER_PAGE == 0) {
        arpFifthsIndex = (arpFifthsIndex + 1) % CIRCLE_OF_FIFTHS.size
    } else if (arpStepCounter == 0) {
        arpFifthsIndex = ((globalStep / STEPS_PER_PAGE) + arpFifthsOffset).mod(CIRCLE_OF_FIFTHS.size)
    }
    val base = baseMidiNoteForOctave()
    val root = if (avScaleLockEnabled && avScaleIntervals.isNotEmpty() && avScaleIntervals.size < 12) {
        base + avRootKeySemitone + CIRCLE_OF_FIFTHS[arpFifthsIndex]
    } else {
        base + CIRCLE_OF_FIFTHS[arpFifthsIndex]
    }
    val semi = resolveDirectionalArpInterval(mode.intervals, arpChordCursor, arpDirection)
    val rawNote = (root + semi).coerceIn(24, 102)
    val note = if (avScaleLockEnabled) quantizeMidiToActiveAvScale(rawNote) else rawNote
    val cycleLen = if (arpDirection == ArpDirection.UP_DOWN) (mode.intervals.size * 2 - 2).coerceAtLeast(1) else mode.intervals.size
    arpChordCursor = (arpChordCursor + 1) % cycleLen
    arpStepCounter++
    return note
}

internal fun EngineEarMidiEngine.areAllDemoFilesPresent(dir: File): Boolean =
    EXPECTED_DEMO_STEMS.all { stem ->
        val f = File(dir, "$stem.mid")
        f.isFile && f.length() > 32L
    }

@Synchronized
internal fun EngineEarMidiEngine.ensureDemoPresetsSeeded(context: Context) {
    val dir = midiPatternDir(context)
    val prefs = context.applicationContext.getSharedPreferences(RETAIN_PREFS_NAME, Context.MODE_PRIVATE)
    if (prefs.getBoolean(DEMO_PACK_SEED_KEY, false) && areAllDemoFilesPresent(dir)) {
        return
    }
    val savedFullState = captureFullRuntimeState()
    val prevSuppress = suppressAutoRetain
    suppressAutoRetain = true
    try {
        fun resetLayersAndDrums() {
            for (l in 0 until SYNTH_VOICE_COUNT) {
                synthLayerNotes[l].fill(-1)
                synthLayerStepGates[l].fill(1)
                synthLayerMuted[l] = false
                synthLayerVoicing[l] = SynthChordVoicing.MONO
            }
            synthLayerVolume[0] = 0.96f; synthLayerVolume[1] = 0.78f; synthLayerVolume[2] = 0.72f
            for (v in 0 until 8) {
                pattern[v].fill(false)
                patternVelocity[v].fill(0.88f)
            }
            for (st in 0 until TOTAL_STEPS) {
                stepCutoffNorm[st] = (0.34f + 0.56f * ((sin(st * PI / 16.0) + 1.0) * 0.5)).toFloat().coerceIn(0.18f, 0.95f)
            }
            arpMode = ArpMode.OFF
            cutoffLaneEnabled = true
            sidechainAmount = 0.34f
        }
        fun setNote(layer: Int, step: Int, midi: Int, hold: Int = 1) {
            if (step in 0 until TOTAL_STEPS) {
                synthLayerNotes[layer][step] = midi
                synthLayerStepGates[layer][step] = hold.coerceIn(1, STEPS_PER_PAGE)
            }
        }
        fun setDrum(v: Int, step: Int, vel: Float = 0.92f) {
            if (v in 0..7 && step in 0 until TOTAL_STEPS) {
                pattern[v][step] = true
                patternVelocity[v][step] = vel.coerceIn(0.35f, 1.0f)
            }
        }

        runCatching {
            // Demo 0: Signature Multi-Voice HD Deep House Starter
            seedDeepHouseStarterSong()
            saveMidPattern(context, "00_midnight_deep_house", speakTts = false)

            // Demo 1: Canopy Suitcase E-Piano + Deep Sub + Koshi Bell (808)
            resetLayersAndDrums()
            for (p in 0 until NUM_PAGES) {
                pageLayerInstruments[0][p] = InstrumentPreset.DEEP_SUB_BASS
                pageLayerInstruments[1][p] = if (p == 2) InstrumentPreset.WARM_PAD else InstrumentPreset.TINE_EPIANO
                pageLayerInstruments[2][p] = if (p >= 2) InstrumentPreset.KOSHI_BELL else InstrumentPreset.JUNGLE_MARIMBA
            }
            synthLayerVoicing[0] = SynthChordVoicing.MONO
            synthLayerVoicing[1] = SynthChordVoicing.MIN7_STAB
            synthLayerVoicing[2] = SynthChordVoicing.MONO
            activeInstrument = InstrumentPreset.TINE_EPIANO
            activeDrumKit = DrumKitPreset.KIT_808
            bpm = 114; swingPercent = 56; sidechainAmount = 0.38f
            val subRoots = intArrayOf(36, 36, 32, 34)
            val chordRoots = intArrayOf(48, 48, 44, 46)
            for (p in 0 until NUM_PAGES) {
                val b = p * 16
                setNote(0, b + 0, subRoots[p], 4); setNote(0, b + 6, subRoots[p] + 7, 2); setNote(0, b + 10, subRoots[p] + 3, 4)
                setNote(1, b + 0, chordRoots[p], 6); setNote(1, b + 8, chordRoots[p] + (if (p == 3) 2 else 0), 6)
                setNote(2, b + 3, chordRoots[p] + 15, 2); setNote(2, b + 7, chordRoots[p] + 19, 3); setNote(2, b + 13, chordRoots[p] + 22, 2)
                for (s in intArrayOf(0, 6, 10)) setDrum(0, b + s, if (s == 0) 1.0f else 0.84f)
                for (s in intArrayOf(4, 12)) { setDrum(1, b + s, 0.90f); setDrum(4, b + s, 0.72f) }
                for (s in 0 until 16 step 2) setDrum(2, b + s, if (s % 4 == 0) 0.84f else 0.52f)
                setDrum(3, b + 14, 0.82f); setDrum(5, b + 9, 0.74f)
                if (p == 3) { setDrum(6, b + 13, 0.84f); setDrum(6, b + 15, 0.92f); setDrum(7, b + 14, 0.78f) }
            }
            System.arraycopy(synthLayerNotes[0], 0, synthNotes, 0, TOTAL_STEPS)
            publishPatternSnapshot()
            saveMidPattern(context, "01_canopy_epiano_808", speakTts = false)

            // Demo 2: Acid 303 + Moog Sub + Brass Stabs (909 Punch)
            resetLayersAndDrums()
            for (p in 0 until NUM_PAGES) {
                pageLayerInstruments[0][p] = InstrumentPreset.ACID_303
                pageLayerInstruments[1][p] = if (p == 2) InstrumentPreset.WARM_PAD else InstrumentPreset.BRASS_LEAD
                pageLayerInstruments[2][p] = InstrumentPreset.MOOG_LADDER_BASS
            }
            synthLayerVoicing[1] = SynthChordVoicing.SUS9_PAD
            activeInstrument = InstrumentPreset.ACID_303
            activeDrumKit = DrumKitPreset.KIT_909
            bpm = 128; swingPercent = 54; sidechainAmount = 0.48f
            val acidSeq = intArrayOf(
                36, 36, 48, 36, 39, -1, 41, 43, 36, 48, 36, 46, 43, 41, 39, 36,
                36, 36, 48, 36, 39, -1, 43, 46, 48, 46, 43, 41, 39, 36, 34, 36,
                32, 32, 44, 32, 36, -1, 39, 41, 34, 34, 46, 34, 38, 41, 43, 46,
                36, 48, 36, 48, 51, 48, 46, 43, 41, 43, 46, 48, 51, 53, 55, 48,
            )
            for (st in 0 until TOTAL_STEPS) {
                if (acidSeq[st] > 0) setNote(0, st, acidSeq[st], 1)
                stepCutoffNorm[st] = (0.22f + 0.72f * (st / 63f)).coerceIn(0.20f, 0.96f)
                if (st % 4 == 0 && (st < 32 || st >= 40)) setDrum(0, st, 1.0f)
                if (st % 8 == 4) { setDrum(1, st, 0.94f); setDrum(4, st, 0.88f) }
                if (st % 2 == 1) setDrum(2, st, 0.78f)
                if (st % 4 == 2) setDrum(3, st, 0.84f)
            }
            for (p in 0 until NUM_PAGES) {
                val b = p * 16
                val r = if (p == 2) 44 else 48
                setNote(1, b + 0, r, 4); setNote(1, b + 10, r + 3, 4)
                setNote(2, b + 0, r - 12, 3); setNote(2, b + 8, r - 12, 3)
                if (p == 2) { setDrum(1, b + 12, 0.80f); setDrum(1, b + 14, 0.92f); setDrum(1, b + 15, 0.98f) }
            }
            System.arraycopy(synthLayerNotes[0], 0, synthNotes, 0, TOTAL_STEPS)
            publishPatternSnapshot()
            saveMidPattern(context, "02_acid_303_909", speakTts = false)

            // Demo 3: Koto Pluck Harp + Grand Piano + Crystal Bell (Studio Kit)
            resetLayersAndDrums()
            for (p in 0 until NUM_PAGES) {
                pageLayerInstruments[0][p] = InstrumentPreset.PLUCK_HARP
                pageLayerInstruments[1][p] = InstrumentPreset.GRAND_PIANO
                pageLayerInstruments[2][p] = InstrumentPreset.CRYSTAL_BELL
            }
            synthLayerVoicing[1] = SynthChordVoicing.MAJ7_STAB
            activeInstrument = InstrumentPreset.PLUCK_HARP
            activeDrumKit = DrumKitPreset.KIT_STUDIO
            bpm = 96; swingPercent = 54; sidechainAmount = 0.16f
            val kotoLine = intArrayOf(
                60, -1, 63, -1, 67, -1, 70, -1, 72, -1, 70, -1, 67, -1, 63, -1,
                56, -1, 60, -1, 63, -1, 67, -1, 68, -1, 67, -1, 63, -1, 60, -1,
                58, -1, 62, -1, 65, -1, 68, -1, 70, -1, 68, -1, 65, -1, 62, -1,
                60, -1, 67, -1, 72, -1, 75, -1, 74, -1, 72, -1, 67, -1, 63, -1,
            )
            for (st in 0 until TOTAL_STEPS) if (kotoLine[st] > 0) setNote(0, st, kotoLine[st], 2)
            val pianoChords = intArrayOf(48, 44, 46, 48)
            for (p in 0 until NUM_PAGES) {
                val b = p * 16
                setNote(1, b + 0, pianoChords[p], 8); setNote(1, b + 8, pianoChords[p] + 2, 6)
                setNote(2, b + 4, pianoChords[p] + 24, 4); setNote(2, b + 12, pianoChords[p] + 27, 4)
                setDrum(0, b + 0, 0.94f); setDrum(0, b + 10, 0.82f)
                setDrum(1, b + 4, 0.88f); setDrum(1, b + 12, 0.92f)
                for (s in 0 until 16 step 2) setDrum(2, b + s, if (s % 4 == 0) 0.78f else 0.48f)
                setDrum(5, b + 7, 0.70f); setDrum(7, b + 14, 0.66f)
            }
            System.arraycopy(synthLayerNotes[0], 0, synthNotes, 0, TOTAL_STEPS)
            publishPatternSnapshot()
            saveMidPattern(context, "03_koto_harp_studio", speakTts = false)

            // Demo 4: Chiptune 8-Bit Arcade + FM Organ Bass + Crystal Chords (Chip CR-78)
            resetLayersAndDrums()
            for (p in 0 until NUM_PAGES) {
                pageLayerInstruments[0][p] = InstrumentPreset.CHIP_PULSE
                pageLayerInstruments[1][p] = InstrumentPreset.FM_ORGAN_BASS
                pageLayerInstruments[2][p] = InstrumentPreset.CRYSTAL_BELL
            }
            synthLayerVoicing[2] = SynthChordVoicing.OCTAVE_STACK
            activeInstrument = InstrumentPreset.CHIP_PULSE
            activeDrumKit = DrumKitPreset.KIT_CHIP
            bpm = 138; swingPercent = 50; sidechainAmount = 0.24f
            val chipLine = intArrayOf(
                60, 64, 67, 72, 67, 64, 60, 67, 65, 69, 72, 77, 72, 69, 65, 72,
                67, 71, 74, 79, 74, 71, 67, 74, 60, 64, 67, 72, 76, 72, 67, 64,
                57, 60, 64, 69, 64, 60, 57, 64, 53, 57, 60, 65, 60, 57, 53, 60,
                55, 59, 62, 67, 71, 74, 79, 74, 72, -1, 67, -1, 60, -1, -1, -1,
            )
            for (st in 0 until TOTAL_STEPS) {
                if (chipLine[st] > 0) setNote(0, st, chipLine[st], 1)
                if (st % 4 == 0) setDrum(0, st, 0.96f)
                if (st % 8 == 4) setDrum(1, st, 0.92f)
                if (st % 2 == 0) setDrum(2, st, 0.72f)
            }
            val chipBass = intArrayOf(36, 43, 33, 31)
            for (p in 0 until NUM_PAGES) {
                val b = p * 16
                for (s in intArrayOf(0, 2, 4, 6, 8, 10, 12, 14)) setNote(1, b + s, chipBass[p] + (if (s % 4 == 2) 12 else 0), 1)
                setNote(2, b + 0, chipBass[p] + 24, 4); setNote(2, b + 8, chipBass[p] + 29, 4)
                setDrum(6, b + 14, 0.84f); setDrum(7, b + 15, 0.88f)
            }
            System.arraycopy(synthLayerNotes[0], 0, synthNotes, 0, TOTAL_STEPS)
            publishPatternSnapshot()
            saveMidPattern(context, "04_chiptune_arcade", speakTts = false)

            // Demo 5: Circle of Fifths Harmonic Arp + Reese Bass + Warm Pad (808)
            resetLayersAndDrums()
            for (p in 0 until NUM_PAGES) {
                pageLayerInstruments[0][p] = InstrumentPreset.VOX_FORMANT
                pageLayerInstruments[1][p] = InstrumentPreset.WARM_PAD
                pageLayerInstruments[2][p] = InstrumentPreset.REESE_BASS
            }
            synthLayerVoicing[1] = SynthChordVoicing.MIN7_STAB
            activeInstrument = InstrumentPreset.VOX_FORMANT
            activeDrumKit = DrumKitPreset.KIT_808
            bpm = 120; swingPercent = 54; sidechainAmount = 0.36f
            arpMode = ArpMode.FIFTHS_MIN7
            bakeCircleOfFifthsTo4Pages()
            arpMode = ArpMode.OFF
            for (p in 0 until NUM_PAGES) {
                val b = p * 16
                val r = 48 + CIRCLE_OF_FIFTHS[p % 12]
                setNote(1, b + 0, r, 8); setNote(1, b + 8, r, 8)
                setNote(2, b + 0, r - 12, 6); setNote(2, b + 8, r - 12, 6)
                for (s in intArrayOf(0, 4, 8, 12)) setDrum(0, b + s, 0.96f)
                for (s in intArrayOf(4, 12)) setDrum(4, b + s, 0.82f)
                for (s in intArrayOf(2, 6, 10, 14)) setDrum(3, b + s, 0.78f)
            }
            System.arraycopy(synthLayerNotes[0], 0, synthNotes, 0, TOTAL_STEPS)
            publishPatternSnapshot()
            saveMidPattern(context, "05_circle_of_fifths_arp", speakTts = false)

            // Demo 6: Electric Guitar Sanctuary + Drawbar Organ + Pluck Bass (Studio Kit)
            resetLayersAndDrums()
            for (p in 0 until NUM_PAGES) {
                pageLayerInstruments[0][p] = InstrumentPreset.PLUCK_HOUSE_BASS
                pageLayerInstruments[1][p] = InstrumentPreset.DRAWBAR_ORGAN
                pageLayerInstruments[2][p] = InstrumentPreset.ELECTRIC_GUITAR
            }
            synthLayerVoicing[1] = SynthChordVoicing.MAJ7_STAB
            activeInstrument = InstrumentPreset.ELECTRIC_GUITAR
            activeDrumKit = DrumKitPreset.KIT_STUDIO
            bpm = 108; swingPercent = 56; sidechainAmount = 0.28f
            val gtrRoots = intArrayOf(40, 45, 43, 47)
            for (p in 0 until NUM_PAGES) {
                val b = p * 16
                val r = gtrRoots[p]
                setNote(0, b + 0, r - 4, 3); setNote(0, b + 6, r - 4, 2); setNote(0, b + 10, r - 1, 4)
                setNote(1, b + 0, r + 12, 6); setNote(1, b + 8, r + 12, 6)
                setNote(2, b + 2, r + 19, 3); setNote(2, b + 7, r + 24, 3); setNote(2, b + 12, r + 22, 3)
                setDrum(0, b + 0, 0.98f); setDrum(0, b + 6, 0.80f); setDrum(0, b + 10, 0.88f)
                setDrum(1, b + 4, 0.94f); setDrum(1, b + 12, 0.96f)
                for (s in 0 until 16 step 2) setDrum(2, b + s, if (s % 4 == 0) 0.82f else 0.56f)
                setDrum(3, b + 14, 0.84f); setDrum(5, b + 11, 0.72f)
            }
            System.arraycopy(synthLayerNotes[0], 0, synthNotes, 0, TOTAL_STEPS)
            publishPatternSnapshot()
            saveMidPattern(context, "06_electric_guitar_sanctuary", speakTts = false)
        }
    } finally {
        suppressAutoRetain = prevSuppress
        restoreFullRuntimeState(savedFullState)
    }
    if (areAllDemoFilesPresent(dir)) {
        prefs.edit()
            .putBoolean("demo_pack_seeded", true)
            .putBoolean(DEMO_PACK_SEED_KEY, true)
            .apply()
    }
}

internal fun EngineEarMidiEngine.isDirectoryActuallyWritable(dir: File): Boolean {
    return runCatching {
        if (!dir.exists()) dir.mkdirs()
        if (!dir.isDirectory || !dir.canWrite()) return@runCatching false
        val probe = File(dir, ".senvia_midi_probe")
        probe.writeBytes(byteArrayOf(0x4D))
        probe.delete()
        true
    }.getOrDefault(false)
}

internal fun EngineEarMidiEngine.ensureRenderThreadRunning() {
    val ctx = cachedAppContext
    if (ctx != null && !running.get()) {
        ensureStarted(ctx)
        return
    }
    if (running.compareAndSet(false, true)) {
        renderThread = Thread({ audioLoop() }, "senvia-midi-dsp").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }
}

internal fun EngineEarMidiEngine.setKeyboardKeyTouch(active: Boolean, midiNote: Int) {
    if (active) {
        noteOnKeyboardPoly(midiNote)
    } else if (midiNote < 0) {
        releaseAllKeyboardPolyNotes()
    } else {
        noteOffKeyboardPoly(midiNote)
    }
}

internal fun EngineEarMidiEngine.exportMidFile(context: Context): File? = saveMidPattern(context, null)

internal fun EngineEarMidiEngine.loadAndPlayMidFile(file: File, context: Context?, autoStart: Boolean): Boolean = runCatching {
    val decoded = SenviaMidiCodec.decode(file.readBytes()) ?: return false
    loadAndPlayDecodedSnapshot(decoded, file.name, context, autoStart)
}.getOrDefault(false)

internal fun EngineEarMidiEngine.publishBus() {
    val active = seqPlaying || padGate || keyboardGate
    val pageLabel = if (chainAll4Pages) "4P•64ST" else "P${activePage + 1}•16ST"
    val status = when {
        seqPlaying -> "${activeInstrument.shortTitle} • $loadedPatternName ($pageLabel • $bpm BPM)"
        keyboardGate -> "${activeInstrument.shortTitle} (${midiNoteName(rootMidiNote)})"
        padGate -> "${activeInstrument.shortTitle} XY (${midiNoteName(rootMidiNote)})"
        else -> "STANDBY"
    }
    EngineEarActiveBus.setMidiState(active, status)
}

internal fun EngineEarMidiEngine.sendMidiProgramChange(gmProg: Int) {
    val p = midiPort ?: return
    val msg = byteArrayOf(0xC0.toByte(), (gmProg and 0x7F).toByte())
    runCatching { p.send(msg, 0, 2) }
}

@Synchronized
internal fun EngineEarMidiEngine.sendMidi(statusByte: Int, data1: Int, data2: Int) {
    val p = midiPort ?: return
    midiBuf[0] = statusByte.toByte()
    midiBuf[1] = (data1 and 0x7F).toByte()
    midiBuf[2] = (data2 and 0x7F).toByte()
    runCatching { p.send(midiBuf, 0, 3) }
}

internal class SynthVoiceDspState {
    var osc1 = 0.0
    var osc2 = 0.0
    var osc3 = 0.0
    var subP = 0.0
    var chOsc1 = 0.0
    var chOsc2 = 0.0
    var chOsc3 = 0.0
    var chOsc4 = 0.0
    var ampEnv = 0f
    var percDecayEnv = 0f
    var filtEnv = 0f
    var pitchEnv = 0f
    var bp1 = 0f; var lp1 = 0f
    var bp2 = 0f; var lp2 = 0f
    var bp3 = 0f; var lp3 = 0f
    var acidLp = 0f; var acidBp = 0f
    var lad1 = 0f; var lad2 = 0f; var lad3 = 0f; var lad4 = 0f
    val ksMax = 2048
    val ksBuf = FloatArray(ksMax)
    val ksBuf2 = FloatArray(ksMax)
    var ksIdx = 0; var ksIdx2 = 0
    var ksLen = 128; var ksLen2 = 129
    var ksFracDelay = 0f; var ksApPrev = 0f
    var bodyLp = 0f; var chSvfLp = 0f; var chSvfBp = 0f
    var gtrCabLp = 0f; var gtrCabBp = 0f
    var gtrVibPhase = 0.0
    var seqNote = 41
    var activeSeqMidi = -1
    var gateSamples = 0
    var holdStepsRemaining = 0
    var trigPending = false
    var lastOutLevel = 0f
}

internal class LivePolyKeyVoice {
    val dsp = SynthVoiceDspState()
    @Volatile var activeMidiNote: Int = -1
    @Volatile var held: Boolean = false
    @Volatile var activatedOrder: Long = 0L
    @Volatile var trigPending: Boolean = false
    @Volatile var holdRecordStartStep: Int = -1
    @Volatile var holdRecordLayer: Int = 0
    @Volatile var heldSamplesCount: Int = 0
}

internal fun EngineEarMidiEngine.polyBlep(t: Double, dt: Double): Float {
    if (dt <= 0.0 || dt >= 0.5) return 0f
    return when {
        t < dt -> {
            val x = t / dt
            (x + x - x * x - 1.0).toFloat()
        }
        t > 1.0 - dt -> {
            val x = (t - 1.0) / dt
            (x * x + x + x + 1.0).toFloat()
        }
        else -> 0f
    }
}

internal fun EngineEarMidiEngine.blepSaw(phase: Double, inc: Double): Float =
    (2.0 * phase - 1.0).toFloat() - polyBlep(phase, inc)

internal fun EngineEarMidiEngine.blepPulse(phase: Double, inc: Double, duty: Double = 0.5): Float {
    val raw = if (phase < duty) 1f else -1f
    val shifted = (phase + 1.0 - duty) % 1.0
    return raw + polyBlep(phase, inc) - polyBlep(shifted, inc)
}

internal fun EngineEarMidiEngine.readKsAllPass(st: SynthVoiceDspState, rawOut: Float): Float {
    val c = ((1f - st.ksFracDelay) / (1f + st.ksFracDelay)).coerceIn(-0.85f, 0.85f)
    val y = c * rawOut + st.ksApPrev
    st.ksApPrev = rawOut - c * y
    return y
}

internal fun EngineEarMidiEngine.primeVoiceWaveguide(st: SynthVoiceDspState, hz: Double, fx: Float) {
    st.percDecayEnv = 1.0f
    st.filtEnv = 1.0f
    st.pitchEnv = 1.0f
    val exactPeriod = (SAMPLE_RATE / hz.coerceAtLeast(32.0))
    val intPeriod = exactPeriod.toInt().coerceIn(16, st.ksMax - 4)
    st.ksLen = intPeriod
    st.ksFracDelay = (exactPeriod - intPeriod).toFloat().coerceIn(0f, 0.99f)
    st.ksApPrev = 0f
    st.ksLen2 = (SAMPLE_RATE / (hz * 1.0032).coerceAtLeast(32.0)).toInt().coerceIn(16, st.ksMax - 4)
    val bright = 0.42f + fx * 0.58f
    val pickComb = (st.ksLen * (0.14f + (1f - fx) * 0.18f)).toInt().coerceAtLeast(2)
    var prevEx = 0f
    for (k in 0 until maxOf(st.ksLen, st.ksLen2)) {
        val r = (((k * 1103515245 + 12345) ushr 16) and 0x7FFF) / 16384f - 1f
        prevEx += bright * (r - prevEx)
        val comb = if (k >= pickComb && k - pickComb < st.ksLen) prevEx - st.ksBuf[k - pickComb] * 0.45f else prevEx
        if (k < st.ksLen) st.ksBuf[k] = comb.coerceIn(-1.2f, 1.2f) * 0.96f
        if (k < st.ksLen2) st.ksBuf2[k] = (-comb).coerceIn(-1.2f, 1.2f) * 0.94f
    }
    st.ksIdx = 0
    st.ksIdx2 = 0
}

internal fun EngineEarMidiEngine.renderSynthPresetSample(
    st: SynthVoiceDspState,
    inst: InstrumentPreset,
    voicing: SynthChordVoicing,
    midiNote: Int,
    gateOn: Boolean,
    fx: Float,
    fy: Float,
    bypassFormant: Boolean,
    noise: Float,
    svf1: Float,
    svf2: Float,
    svf3: Float,
    qDamp: Float,
): Float {
    val baseHz = 440.0 * Math.pow(2.0, (midiNote.coerceIn(12, 108) - 69) / 12.0)
    val atkRate = when (inst) {
        InstrumentPreset.WARM_PAD -> 0.0022f
        InstrumentPreset.BRASS_LEAD -> 0.0055f
        InstrumentPreset.DEEP_SUB_BASS, InstrumentPreset.REESE_BASS -> 0.012f
        else -> 0.022f
    }
    val relRate = when (inst) {
        InstrumentPreset.WARM_PAD -> 0.00075f + (1f - fy) * 0.0009f
        InstrumentPreset.GRAND_PIANO, InstrumentPreset.TINE_EPIANO, InstrumentPreset.CRYSTAL_BELL -> 0.0011f
        InstrumentPreset.DEEP_SUB_BASS, InstrumentPreset.MOOG_LADDER_BASS, InstrumentPreset.PLUCK_HOUSE_BASS -> 0.0042f
        else -> 0.0026f
    }
    val tgt = if (gateOn) 1f else 0f
    st.ampEnv += (tgt - st.ampEnv) * (if (tgt > st.ampEnv) atkRate else relRate)
    val decayCoeff = when (inst) {
        InstrumentPreset.FM_ORGAN_BASS, InstrumentPreset.PLUCK_HOUSE_BASS -> (0.99875f + fy * 0.00095f).coerceAtMost(0.99975f)
        else -> (0.99935f + fy * 0.00048f).coerceAtMost(0.99988f)
    }
    st.percDecayEnv *= decayCoeff
    st.filtEnv *= when (inst) {
        InstrumentPreset.PLUCK_HOUSE_BASS -> (0.9983f + fy * 0.0012f)
        InstrumentPreset.MOOG_LADDER_BASS -> (0.9988f + fx * 0.0008f)
        else -> 0.9990f
    }
    st.pitchEnv *= 0.9945f

    val activeLevel = maxOf(
        st.ampEnv,
        if (inst == InstrumentPreset.PLUCK_HARP || inst == InstrumentPreset.ELECTRIC_GUITAR || inst == InstrumentPreset.CRYSTAL_BELL) {
            st.percDecayEnv
        } else {
            0f
        },
    )
    st.lastOutLevel = activeLevel
    if (activeLevel <= 0.0004f) return 0f

    val detuneSpread = if (inst == InstrumentPreset.REESE_BASS) (0.006 + fx * 0.016) else (0.004 + fx * 0.008)
    val inc1 = baseHz / SAMPLE_RATE
    val inc2 = (baseHz * (1.0 + detuneSpread)) / SAMPLE_RATE
    val inc3 = (baseHz * (1.0 - detuneSpread * 0.92)) / SAMPLE_RATE
    val incSub = (baseHz * 0.5) / SAMPLE_RATE

    st.osc1 += inc1; if (st.osc1 >= 1.0) st.osc1 -= 1.0
    st.osc2 += inc2; if (st.osc2 >= 1.0) st.osc2 -= 1.0
    st.osc3 += inc3; if (st.osc3 >= 1.0) st.osc3 -= 1.0
    st.subP += incSub; if (st.subP >= 1.0) st.subP -= 1.0

    val primarySig = when (inst) {
        InstrumentPreset.VOX_FORMANT -> {
            val glot = blepSaw(st.osc1, inc1) * 0.46f + blepSaw(st.osc2, inc2) * 0.44f + blepPulse(st.subP, incSub, 0.5) * 0.22f + noise * 0.03f
            if (bypassFormant) {
                glot * st.ampEnv * 0.48f
            } else {
                val h1 = glot - st.lp1 - qDamp * st.bp1; st.bp1 += svf1 * h1; st.lp1 += svf1 * st.bp1
                val h2 = glot - st.lp2 - qDamp * st.bp2; st.bp2 += svf2 * h2; st.lp2 += svf2 * st.bp2
                val h3 = glot - st.lp3 - qDamp * 1.25f * st.bp3; st.bp3 += svf3 * h3; st.lp3 += svf3 * st.bp3
                (st.bp1 * 0.56f + st.bp2 * 0.44f + st.bp3 * 0.24f) * st.ampEnv * 0.68f
            }
        }
        InstrumentPreset.GRAND_PIANO -> {
            val pEnv = st.ampEnv * (0.34f + 0.66f * st.percDecayEnv)
            val d2 = st.percDecayEnv * st.percDecayEnv
            val w1 = sin(2.0 * PI * st.osc1).toFloat() * 0.62f
            val w2 = sin(4.0012 * PI * st.osc2).toFloat() * (0.38f + fx * 0.22f) * st.percDecayEnv
            val w3 = sin(6.0038 * PI * st.osc1).toFloat() * (0.20f + fx * 0.18f) * d2
            val w4 = if (baseHz * 4.0 < 18500.0) sin(8.0085 * PI * st.osc3).toFloat() * (0.11f + fx * 0.12f) * d2 * st.percDecayEnv else 0f
            val hammer = noise * (st.filtEnv * st.filtEnv * st.filtEnv) * 0.18f
            val rawPiano = w1 + w2 + w3 + w4 + hammer
            st.bodyLp += 0.26f * (rawPiano - st.bodyLp)
            (rawPiano * 0.72f + st.bodyLp * 0.34f) * pEnv * 0.74f
        }
        InstrumentPreset.TINE_EPIANO -> {
            val nyqScale = (1.0f - (baseHz.toFloat() / 6400f)).coerceIn(0.18f, 1.0f)
            val tineIdx = (0.75f + fx * 2.85f) * nyqScale * (st.percDecayEnv * st.percDecayEnv)
            val tineMod = sin(2.0 * PI * st.osc1 * 7.0).toFloat() * tineIdx
            val bodyMod = sin(2.0 * PI * st.osc2 * 2.0).toFloat() * (0.38f + fy * 0.46f) * st.percDecayEnv
            val carrier = sin(2.0 * PI * st.osc1 + bodyMod + tineMod * 0.32f).toFloat()
            val chorus = sin(2.0 * PI * st.osc3 + bodyMod * 0.6f).toFloat() * 0.24f
            (carrier * 0.82f + chorus) * st.ampEnv * (0.44f + 0.56f * st.percDecayEnv) * 0.74f
        }
        InstrumentPreset.ACID_303 -> {
            val saw = blepSaw(st.osc1, inc1)
            val sq = blepPulse(st.osc1, inc1, 0.5) * 0.88f
            val raw = saw * (1f - fy * 0.5f) + sq * (fy * 0.5f)
            val cutHz = (140f + fx * 1900f + st.filtEnv * (750f + fx * 2500f)).coerceIn(90f, 7600f)
            val f = (2.0 * sin(PI * cutHz / SAMPLE_RATE)).toFloat().coerceIn(0.02f, 0.86f)
            val q = (0.36f - fy * 0.28f).coerceAtLeast(0.06f)
            val hp = raw - st.acidLp - q * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.5f, 2.5f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.5f, 2.5f)
            kotlin.math.tanh((st.acidLp * 1.18f).toDouble()).toFloat() * st.ampEnv * 0.74f
        }
        InstrumentPreset.WARM_PAD -> {
            val s1 = blepSaw(st.osc1, inc1)
            val s2 = blepSaw(st.osc2, inc2)
            val s3 = blepSaw(st.osc3, inc3)
            val sub = sin(2.0 * PI * st.subP).toFloat() * 0.38f
            val mix = (s1 + s2 + s3) * 0.27f + sub
            val g = (PI * (380f + fy * 3100f) / SAMPLE_RATE).toFloat().coerceIn(0.015f, 0.52f)
            val fb = kotlin.math.tanh((mix - 0.35f * st.lad4).toDouble()).toFloat()
            st.lad1 += g * (fb - st.lad1)
            st.lad2 += g * (st.lad1 - st.lad2)
            st.lad3 += g * (st.lad2 - st.lad3)
            st.lad4 += g * (st.lad3 - st.lad4)
            st.lad4 * st.ampEnv * 0.78f
        }
        InstrumentPreset.PLUCK_HARP -> {
            val nextIdx = (st.ksIdx + 1) % st.ksLen
            val damp = (0.988f + fy * 0.0108f).coerceAtMost(0.9988f)
            val avg = (st.ksBuf[st.ksIdx] + st.ksBuf[nextIdx]) * 0.5f * damp
            val rawOut = st.ksBuf[st.ksIdx]
            st.ksBuf[st.ksIdx] = avg
            st.ksIdx = nextIdx
            readKsAllPass(st, rawOut) * 0.84f
        }
        InstrumentPreset.DRAWBAR_ORGAN -> {
            val d16 = sin(2.0 * PI * st.subP).toFloat() * 0.36f
            val d8 = sin(2.0 * PI * st.osc1).toFloat() * 0.42f
            val d5 = if (baseHz * 1.5 < 18500.0) sin(2.0 * PI * st.osc1 * 1.498).toFloat() * (0.18f + fx * 0.22f) else 0f
            val d4 = if (baseHz * 2.0 < 18500.0) sin(2.0 * PI * st.osc2 * 2.0).toFloat() * (0.20f + fy * 0.26f) else 0f
            val d2 = if (baseHz * 4.0 < 18500.0) sin(2.0 * PI * st.osc1 * 4.0).toFloat() * (fx * 0.22f) else 0f
            val click = noise * (st.filtEnv * st.filtEnv * st.filtEnv * st.filtEnv) * 0.14f
            (d16 + d8 + d5 + d4 + d2 + click) * st.ampEnv * 0.58f
        }
        InstrumentPreset.BRASS_LEAD -> {
            val s1 = blepSaw(st.osc1, inc1)
            val s2 = blepSaw(st.osc2, inc2)
            val swell = (1.0f - st.filtEnv * 0.45f).coerceIn(0.2f, 1.0f)
            val f = (2.0 * sin(PI * (340f + swell * (900f + fx * 2600f)) / SAMPLE_RATE)).toFloat().coerceIn(0.03f, 0.84f)
            val hp = (s1 + s2) * 0.45f - st.acidLp - 0.22f * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.2f, 2.2f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.2f, 2.2f)
            st.acidLp * st.ampEnv * 0.72f
        }
        InstrumentPreset.CRYSTAL_BELL -> {
            val ratio = 3.51 + fx * 0.04
            val mod = sin(2.0 * PI * st.osc1 * ratio).toFloat() * (1.8f * st.percDecayEnv + 0.25f)
            val car = sin(2.0 * PI * st.osc1 + mod).toFloat()
            val subChime = sin(2.0 * PI * st.osc2 * 2.0).toFloat() * 0.25f * st.percDecayEnv
            (car * 0.65f + subChime) * maxOf(st.ampEnv * st.percDecayEnv, st.percDecayEnv * 0.7f) * 0.68f
        }
        InstrumentPreset.CHIP_PULSE -> {
            val duty = (0.125 + fx * 0.375).coerceIn(0.125, 0.5)
            val pulse = blepPulse(st.osc1, inc1, duty) * 0.56f
            val triSub = (if (st.subP < 0.5) (st.subP * 4.0 - 1.0) else (3.0 - st.subP * 4.0)).toFloat() * (0.25f + fy * 0.40f)
            (pulse + triSub) * st.ampEnv * 0.62f
        }
        InstrumentPreset.KOSHI_BELL -> {
            val h1 = sin(2.0 * PI * st.osc1).toFloat()
            val h2 = if (baseHz * 2.0 < 18500.0) sin(2.0 * PI * st.osc1 * 2.0).toFloat() * (0.38f + fx * 0.25f) else 0f
            val h3 = if (baseHz * 2.756 < 18500.0) sin(2.0 * PI * st.osc1 * 2.756).toFloat() * (0.22f + fy * 0.20f) else 0f
            val h4 = if (baseHz * 3.0 < 18500.0) sin(2.0 * PI * st.osc2 * 3.0).toFloat() * 0.14f else 0f
            (h1 + h2 + h3 + h4) * maxOf(st.ampEnv, st.percDecayEnv * 0.85f) * 0.58f
        }
        InstrumentPreset.JUNGLE_MARIMBA -> {
            val fundamental = sin(2.0 * PI * st.osc1).toFloat()
            val fourth = if (baseHz * 3.98 < 18500.0) sin(2.0 * PI * st.osc1 * 3.98).toFloat() * (0.32f * st.percDecayEnv) else 0f
            val woodClick = sin(2.0 * PI * st.osc2 * 1.5).toFloat() * (0.18f + fx * 0.22f)
            (fundamental * 0.72f + fourth + woodClick) * maxOf(st.ampEnv * st.percDecayEnv, st.percDecayEnv * 0.75f) * 0.74f
        }
        InstrumentPreset.ELECTRIC_GUITAR -> {
            st.gtrVibPhase += 5.4 / SAMPLE_RATE; if (st.gtrVibPhase >= 1.0) st.gtrVibPhase -= 1.0
            val next1 = (st.ksIdx + 1) % st.ksLen
            val next2 = (st.ksIdx2 + 1) % st.ksLen2
            val sustainDamp = (0.9885f + fy * 0.0108f).coerceAtMost(0.9994f)
            val s1 = readKsAllPass(st, st.ksBuf[st.ksIdx])
            val s2 = st.ksBuf2[st.ksIdx2]
            st.ksBuf[st.ksIdx] = (st.ksBuf[st.ksIdx] * 0.56f + st.ksBuf[next1] * 0.44f) * sustainDamp
            st.ksBuf2[st.ksIdx2] = (s2 * 0.54f + st.ksBuf2[next2] * 0.46f) * sustainDamp
            st.ksIdx = next1
            st.ksIdx2 = next2
            val vibMod = sin(2.0 * PI * st.gtrVibPhase).toFloat() * (0.008f * fy)
            val pickupBody = sin(2.0 * PI * (st.osc1 + vibMod)).toFloat() * 0.24f * st.ampEnv +
                    sin(4.0 * PI * (st.osc2 - vibMod)).toFloat() * (0.14f + fx * 0.18f) * st.ampEnv
            val rawString = (s1 * 0.58f + s2 * 0.48f) + pickupBody + noise * (st.filtEnv * st.filtEnv * st.filtEnv * st.filtEnv) * 0.16f
            val preGain = 1.6f + fx * 7.8f
            val drivenIn = (rawString * preGain + 0.12f * fx).coerceIn(-3.2f, 3.2f)
            val d2 = drivenIn * drivenIn
            val tubeOut = ((drivenIn * (27f + d2)) / (27f + 9f * d2)) - (0.08f * fx)
            val cabCutHz = 2150f + fx * 1650f
            val fCab = (2.0 * sin(PI * cabCutHz / SAMPLE_RATE)).toFloat().coerceIn(0.08f, 0.78f)
            val hpCab = tubeOut - st.gtrCabLp - 0.34f * st.gtrCabBp
            st.gtrCabBp = (st.gtrCabBp + fCab * hpCab).coerceIn(-2.4f, 2.4f)
            st.gtrCabLp = (st.gtrCabLp + fCab * st.gtrCabBp).coerceIn(-2.4f, 2.4f)
            (st.gtrCabLp * 0.82f + st.gtrCabBp * 0.28f) * maxOf(st.ampEnv, st.percDecayEnv * 0.85f) * 0.78f
        }
        InstrumentPreset.DEEP_SUB_BASS -> {
            val pBump = sin(2.0 * PI * (st.osc1 + st.pitchEnv * 0.08)).toFloat()
            val warm2nd = sin(4.0 * PI * st.osc1).toFloat() * (0.14f + fx * 0.28f) * (0.45f + 0.55f * st.percDecayEnv)
            val subBody = sin(2.0 * PI * st.subP).toFloat() * 0.22f
            val raw = pBump * 0.78f + warm2nd + subBody
            val drive = 1.15f + fx * 2.2f
            val sat = kotlin.math.tanh((raw * drive).toDouble()).toFloat()
            val fSub = (2.0 * sin(PI * (160f + fx * 420f + st.filtEnv * 380f) / SAMPLE_RATE)).toFloat().coerceIn(0.015f, 0.36f)
            st.acidLp += fSub * (sat - st.acidLp)
            st.acidLp * st.ampEnv * (0.58f + 0.42f * st.percDecayEnv) * 0.96f
        }
        InstrumentPreset.REESE_BASS -> {
            val s1 = blepSaw(st.osc1, inc1)
            val s2 = blepSaw(st.osc2, inc2)
            val s3 = blepSaw(st.osc3, inc3)
            val sub = sin(2.0 * PI * st.subP).toFloat() * 0.42f
            val mix = (s1 + s2 + s3) * 0.30f + sub
            val cutHz = (130f + fx * 1550f + st.filtEnv * 850f).coerceIn(85f, 5200f)
            val f = (2.0 * sin(PI * cutHz / SAMPLE_RATE)).toFloat().coerceIn(0.018f, 0.72f)
            val q = (0.44f - fy * 0.28f).coerceIn(0.10f, 0.52f)
            val hp = mix - st.acidLp - q * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.2f, 2.2f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.2f, 2.2f)
            kotlin.math.tanh((st.acidLp * 1.45).toDouble()).toFloat() * st.ampEnv * 0.84f
        }
        InstrumentPreset.FM_ORGAN_BASS -> {
            val modIdx = (0.9f + fx * 3.4f) * (st.percDecayEnv * st.percDecayEnv * st.percDecayEnv) + 0.18f
            val mod2 = sin(4.0 * PI * st.osc1).toFloat() * modIdx
            val car = sin(2.0 * PI * st.osc1 + mod2).toFloat()
            val overtone = sin(2.0 * PI * st.osc2 * 3.0).toFloat() * (0.20f + fx * 0.28f) * (st.percDecayEnv * st.percDecayEnv)
            val subFund = sin(2.0 * PI * st.subP).toFloat() * 0.28f
            val click = noise * (st.filtEnv * st.filtEnv * st.filtEnv * st.filtEnv) * 0.14f
            val env = st.ampEnv * (0.28f + 0.72f * st.percDecayEnv)
            (car * 0.72f + overtone + subFund + click) * env * 0.90f
        }
        InstrumentPreset.MOOG_LADDER_BASS -> {
            val saw = blepSaw(st.osc1, inc1)
            val pulse2 = blepPulse(st.osc2, inc2, 0.34 + fx * 0.18) * 0.78f
            val subSq = sin(2.0 * PI * st.subP).toFloat() * 0.45f
            val src = (saw * 0.55f + pulse2 * 0.38f + subSq)
            val envCut = (st.filtEnv * st.filtEnv) * (580f + fx * 1950f)
            val cutHz = (110f + fx * 1150f + envCut).coerceIn(75f, 4800f)
            val g = (PI * cutHz / SAMPLE_RATE).toFloat().coerceIn(0.015f, 0.58f)
            val kRes = (0.4f + fy * 2.8f).coerceIn(0.2f, 3.2f)
            val fb = kotlin.math.tanh((src - kRes * st.lad4).toDouble()).toFloat()
            st.lad1 += g * (fb - st.lad1)
            st.lad2 += g * (st.lad1 - st.lad2)
            st.lad3 += g * (st.lad2 - st.lad3)
            st.lad4 += g * (st.lad3 - st.lad4)
            (st.lad4 * 1.15f + subSq * 0.22f) * st.ampEnv * 0.92f
        }
        InstrumentPreset.PLUCK_HOUSE_BASS -> {
            val saw1 = blepSaw(st.osc1, inc1)
            val saw2 = blepSaw(st.osc2, inc2)
            val triSub = (if (st.subP < 0.5) (st.subP * 4.0 - 1.0) else (3.0 - st.subP * 4.0)).toFloat() * 0.44f
            val raw = (saw1 + saw2) * 0.36f + triSub
            val snapCut = 120f + (st.filtEnv * st.filtEnv) * (950f + fx * 2600f)
            val f = (2.0 * sin(PI * snapCut.coerceIn(90f, 5600f) / SAMPLE_RATE)).toFloat().coerceIn(0.016f, 0.68f)
            val q = (0.38f - fy * 0.20f).coerceIn(0.12f, 0.50f)
            val hp = raw - st.acidLp - q * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.2f, 2.2f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.2f, 2.2f)
            st.acidLp * st.ampEnv * (0.35f + 0.65f * st.percDecayEnv) * 0.92f
        }
    }

    if (voicing == SynthChordVoicing.MONO || voicing.intervals.size <= 1) {
        return primarySig
    }

    // Band-limited Polyphonic Chord Voices (Intervals[1..3]: m7 / M7 / Sus9 / Oct+12) with warm SVF
    var chordSum = 0f
    val ivs = voicing.intervals
    val chCount = minOf(3, ivs.size - 1)
    for (cIdx in 0 until chCount) {
        val semi = ivs[cIdx + 1]
        val cHz = baseHz * Math.pow(2.0, semi / 12.0)
        val cInc = cHz / SAMPLE_RATE
        val ph = when (cIdx) {
            0 -> { st.chOsc1 += cInc; if (st.chOsc1 >= 1.0) st.chOsc1 -= 1.0; st.chOsc1 }
            1 -> { st.chOsc2 += cInc; if (st.chOsc2 >= 1.0) st.chOsc2 -= 1.0; st.chOsc2 }
            else -> { st.chOsc3 += cInc; if (st.chOsc3 >= 1.0) st.chOsc3 -= 1.0; st.chOsc3 }
        }
        val wave = when (inst) {
            InstrumentPreset.TINE_EPIANO -> {
                val m = sin(4.0 * PI * ph).toFloat() * (0.4f + fy * 0.4f) * st.percDecayEnv
                sin(2.0 * PI * ph + m).toFloat() * (0.44f + 0.56f * st.percDecayEnv)
            }
            InstrumentPreset.WARM_PAD -> {
                blepSaw(ph, cInc) * 0.55f + sin(2.0 * PI * ph).toFloat() * 0.45f
            }
            InstrumentPreset.DRAWBAR_ORGAN -> {
                sin(2.0 * PI * ph).toFloat() * 0.65f + sin(4.0 * PI * ph).toFloat() * 0.25f
            }
            else -> {
                sin(2.0 * PI * ph).toFloat() * 0.72f + blepSaw(ph, cInc) * 0.22f
            }
        }
        chordSum += wave * st.ampEnv * 0.34f
    }
    val chCut = (780f + fx * 2900f + fy * 1400f).coerceIn(420f, 6400f)
    val chF = (2.0 * sin(PI * chCut / SAMPLE_RATE)).toFloat().coerceIn(0.03f, 0.72f)
    val chHp = chordSum - st.chSvfLp - 0.55f * st.chSvfBp
    st.chSvfBp = (st.chSvfBp + chF * chHp).coerceIn(-2.2f, 2.2f)
    st.chSvfLp = (st.chSvfLp + chF * st.chSvfBp).coerceIn(-2.2f, 2.2f)
    return (primarySig * 0.72f + st.chSvfLp)
}

internal fun EngineEarMidiEngine.audioLoop() {
    var track: AudioTrack? = null
    var lastLiveArpMidiNote = -1
    var lastLiveArpChannel = 0
    try {
        val block = 256
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(block * 8)
        val tb = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            tb.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        val builtTrack = runCatching { tb.build() }.getOrNull() ?: return
        track = builtTrack

        val pcmStereo = ShortArray(block * 2)
        val pcm = ShortArray(block)

        val voiceDsp = Array(SYNTH_VOICE_COUNT) { SynthVoiceDspState() }
        val genVoiceDsp = SynthVoiceDspState()
        var genStepSamples = 0.0
        var genStepCounter = 0
        var genActiveMidi = -1
        var cutoffSvfLp = 0f; var cutoffSvfBp = 0f
        var smoothedCutoffHz = 1800f
        var targetStepCutoffHz = 1800f
        var sidechainEnv = 0f

        // Per-channel 3-band EQ crossover states (0..2 = Synth Layers, 3 = Drums)
        val eqLowState = FloatArray(4)
        val eqHighState = FloatArray(4)
        val eqAlphaLow = (1.0 - kotlin.math.exp(-2.0 * PI * 240.0 / SAMPLE_RATE)).toFloat()
        val eqAlphaHigh = (1.0 - kotlin.math.exp(-2.0 * PI * 3200.0 / SAMPLE_RATE)).toFloat()

        // Dynamics bus compressor envelope follower
        var compEnv = 0f

        // Stereo Schroeder Reverb (4 parallel damped comb filters + 1 all-pass diffuser per L/R channel)
        val combLensL = intArrayOf(1557, 1617, 1491, 1422)
        val combLensR = intArrayOf(1580, 1640, 1514, 1445)
        val combBufL = Array(4) { c -> FloatArray(combLensL[c]) }
        val combBufR = Array(4) { c -> FloatArray(combLensR[c]) }
        val combIdxL = IntArray(4)
        val combIdxR = IntArray(4)
        val combLpL = FloatArray(4)
        val combLpR = FloatArray(4)
        val revApLenL = 556; val revApLenR = 579
        val revApBufL = FloatArray(revApLenL); val revApBufR = FloatArray(revApLenR)
        var revApIdxL = 0; var revApIdxR = 0

        // Independent metallic hi-hat oscillator phases
        var hatOsc1 = 0.0; var hatOsc2 = 0.0; var hatOsc3 = 0.0

        // Live Keyboard Arpeggiator sample clock + Audio Stutter Grain Buffer
        var keyArpSamples = 0.0
        var keyArpStepIdx = 0
        val stutterMaxLen = 44100 // Full 1.0-second circular audio freeze/stutter ring
        val stutterBuf = FloatArray(stutterMaxLen)
        var stutterWrite = 0
        var stutterPhase01 = 0f
        var smoothGrainSamples = 4800f
        var stutterPrimedEnergy = 0f

        // 16-band real-time IIR resonator bank (60 Hz .. 7.5 kHz) for EQ Spectral Analyzer & Audio Bus Diagnostics!
        val diagFreqs = floatArrayOf(
            60f, 110f, 170f, 260f, 380f, 560f, 820f, 1200f,
            1600f, 2250f, 3000f, 3900f, 4900f, 5800f, 6700f, 7500f,
        )
        val diagF = FloatArray(16) { b ->
            (2.0 * sin(PI * diagFreqs[b] / SAMPLE_RATE)).toFloat().coerceIn(0.008f, 0.88f)
        }
        val diagLp = FloatArray(16)
        val diagBp = FloatArray(16)
        val diagEnv = FloatArray(16)
        var diagBlockCounter = 0L
        var diagWriteErrors = 0
        var diagClipAccum = 0

        var kickP = 0.0; var snP1 = 0.0; var snP2 = 0.0; var hatBp = 0f; var hatLp = 0f
        var tomP = 0.0; var percP = 0.0; var percP2 = 0.0; var lfsr = 0xACE1u
        var phsLfo = 0.0
        var apX1 = 0f; var apY1 = 0f
        var apX2 = 0f; var apY2 = 0f
        var apX3 = 0f; var apY3 = 0f
        var apX4 = 0f; var apY4 = 0f
        var phsFbSample = 0f
        val flgLen = 1024; val flgBuf = FloatArray(flgLen); var flgW = 0; var flgLfo = 0.0
        val dlyLen = 44100; val dlyBuf = FloatArray(dlyLen); var dlyW = 0; var dlyLp = 0f
        var stepSamples = 0.0; var stepIdx = 0

        builtTrack.play()
        while (running.get()) {
            if (dspFlushRequested) {
                dspFlushRequested = false
                if (lastLiveArpMidiNote >= 0) {
                    sendMidi(0x80 + lastLiveArpChannel, lastLiveArpMidiNote, 0)
                    lastLiveArpMidiNote = -1
                }
                stutterBuf.fill(0f)
                dlyBuf.fill(0f)
                flgBuf.fill(0f)
                for (c in 0 until 4) {
                    combBufL[c].fill(0f)
                    combBufR[c].fill(0f)
                    combLpL[c] = 0f
                    combLpR[c] = 0f
                }
                revApBufL.fill(0f)
                revApBufR.fill(0f)
                eqLowState.fill(0f)
                eqHighState.fill(0f)
                compEnv = 0f
                stutterPrimedEnergy = 0f
                stutterPhase01 = 0f
                dlyLp = 0f
                for (v in 0 until 8) drumEnv[v] = 0f
                for (l in 0 until SYNTH_VOICE_COUNT) {
                    val vs = voiceDsp[l]
                    if (vs.activeSeqMidi >= 0) {
                        sendMidi(0x80 + l, vs.activeSeqMidi, 0)
                        vs.activeSeqMidi = -1
                    }
                    synthLayerLastSeqNote[l] = -1
                    vs.ampEnv = 0f
                    vs.percDecayEnv = 0f
                    vs.filtEnv = 0f
                    vs.gateSamples = 0
                    vs.holdStepsRemaining = 0
                    vs.lastOutLevel = 0f
                }
                for (pv in polyKeyVoices) {
                    pv.held = false
                    pv.dsp.ampEnv = 0f
                    pv.dsp.percDecayEnv = 0f
                    pv.dsp.filtEnv = 0f
                    pv.dsp.lastOutLevel = 0f
                }
            }
            var snap = currentPatternSnapshot()
            // Song Sequencer clock is strictly locked to song BPM (independent of Generative Synth rate!)
            var base16th = (SAMPLE_RATE * 60.0) / (snap.bpm.coerceIn(55, 210) * 4.0)
            // Generative AV Synth clock is strictly independent of song BPM (0.50 .. 16.00 Hz)
            val genPeriodSamples = SAMPLE_RATE.toDouble() / generativeRateHz.coerceIn(0.50f, 16.00f).toDouble()
            val blockPage = if (seqPlaying && chainAll4Pages) {
                (currentStep.get().coerceIn(0, TOTAL_STEPS - 1) / STEPS_PER_PAGE)
            } else {
                activePage.coerceIn(0, NUM_PAGES - 1)
            }
            val editLayer = activeSynthLayer.coerceIn(0, SYNTH_VOICE_COUNT - 1)
            var kit = snap.activeDrumKit
            val bypassFormant = formantBypass
            val fx = if (bypassFormant) 0.35f else formantX.coerceIn(0f, 1f)
            val fy = if (bypassFormant) 0.50f else formantY.coerceIn(0f, 1f)

            val svf1 = (2.0 * sin(PI * (260f + fx * 620f) / SAMPLE_RATE)).toFloat().coerceIn(0.01f, 0.85f)
            val svf2 = (2.0 * sin(PI * (750f + fy * 1700f) / SAMPLE_RATE)).toFloat().coerceIn(0.01f, 0.85f)
            val svf3 = (2.0 * sin(PI * (2350f + fy * 650f) / SAMPLE_RATE)).toFloat().coerceIn(0.01f, 0.85f)
            val qDamp = 0.095f

            val drv = 1.0f + driveAmount.coerceIn(0f, 1f) * 9.5f
            val phs = phaserAmount.coerceIn(0f, 1f)
            val phsInc = (0.18 + phaserRateHz.coerceIn(0.08f, 4.5f) * (0.45 + phs * 1.15)) / SAMPLE_RATE
            val phsFb = phaserFeedback.coerceIn(0f, 0.86f)
            val flg = flangerAmount.coerceIn(0f, 1f)
            val flgInc = (0.25 + flg * 2.2) / SAMPLE_RATE
            val dly = delayAmount.coerceIn(0f, 1f)
            val dlySamps = 12300
            val dlyFb = 0.25f + dly * 0.52f
            val compAmt = compressorAmount.coerceIn(0f, 1f)
            val revAmt = reverbAmount.coerceIn(0f, 1f)
            val panVal = stereoPan.coerceIn(-1f, 1f)
            val panRad = (panVal + 1.0f) * (PI.toFloat() * 0.25f)
            val panGainL = kotlin.math.cos(panRad.toDouble()).toFloat() * 1.4142f
            val panGainR = kotlin.math.sin(panRad.toDouble()).toFloat() * 1.4142f

            for (i in 0 until block) {
                val lsb = lfsr and 1u; lfsr = lfsr shr 1; if (lsb != 0u) lfsr = lfsr xor 0xB400u
                val noise = ((lfsr.toInt() and 0xFFFF) / 32768f) - 1f

                if (seqPlaying) {
                    if (stepSamples <= 0.0) {
                        val globalStep = if (chainAll4Pages) {
                            stepIdx % TOTAL_STEPS
                        } else {
                            (activePage.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE) + (stepIdx % STEPS_PER_PAGE)
                        }
                        currentStep.set(globalStep)
                        val curStepSamples = stepDurationSamples(globalStep, base16th)

                        for (v in 0 until 8) {
                            if (snap.drumGrid[v][globalStep]) {
                                val stepVel = patternVelocity[v][globalStep].coerceIn(0.32f, 1.0f)
                                triggerDrumVoice(v, stepVel, false)
                            }
                        }
                        val cutNorm = snap.stepCutoffNorm[globalStep].coerceIn(0.05f, 1.0f)
                        targetStepCutoffHz = stepCutoffHz(cutNorm)
                        if (snap.cutoffLaneEnabled) {
                            sendMidi(0xB0, 74, (cutNorm * 127f).roundToInt().coerceIn(1, 127))
                        }

                        // Trigger ALL 3 concurrent synth voices for this step (preserving swung multi-step ties!)
                        for (l in 0 until SYNTH_VOICE_COUNT) {
                            val vs = voiceDsp[l]
                            if (snap.synthLayerMuted[l]) {
                                if (vs.activeSeqMidi >= 0) {
                                    sendMidi(0x80 + l, vs.activeSeqMidi, 0)
                                    vs.activeSeqMidi = -1
                                    synthLayerLastSeqNote[l] = -1
                                }
                                vs.gateSamples = 0
                                vs.holdStepsRemaining = 0
                                continue
                            }
                            val rawNote = snap.synthLayerNotes[l][globalStep]
                            val layerHasGate = rawNote in 12..108 ||
                                    (l == editLayer && snap.arpMode != ArpMode.OFF && DEFAULT_ARP_GATE_ROW[globalStep % STEPS_PER_PAGE] != 0)
                            val melNote = if (l == editLayer && snap.arpMode != ArpMode.OFF && layerHasGate) {
                                triggerCircleOfFifthsStep(globalStep, snap)
                            } else {
                                rawNote
                            }
                            val gateFrac = when (l) {
                                0 -> 0.88
                                1 -> 0.90
                                else -> 0.86
                            }
                            if (melNote in 12..108 && !(l == editLayer && (keyboardGate || padGate))) {
                                if (vs.activeSeqMidi >= 0) {
                                    sendMidi(0x80 + l, vs.activeSeqMidi, 0)
                                }
                                val stepGateLen = snap.synthLayerStepGates[l][globalStep].coerceIn(1, STEPS_PER_PAGE)
                                if (l == editLayer) {
                                    rootMidiNote = melNote
                                    liveSequencerMidiNote = melNote
                                }
                                synthLayerLastSeqNote[l] = melNote
                                vs.seqNote = melNote
                                vs.activeSeqMidi = melNote
                                vs.holdStepsRemaining = (stepGateLen - 1).coerceAtLeast(0)
                                // For multi-step held notes, keep gate bridged past this step into the tie continuation;
                                // for 1-step notes, size strictly against the actual swung step duration.
                                vs.gateSamples = if (vs.holdStepsRemaining > 0) {
                                    (curStepSamples + 64.0).toInt().coerceAtLeast(160)
                                } else {
                                    (curStepSamples * gateFrac).toInt().coerceAtLeast(160)
                                }
                                if (l == editLayer) seqNoteGateSamples = vs.gateSamples
                                val noteHz = 440.0 * Math.pow(2.0, (melNote - 69) / 12.0)
                                primeVoiceWaveguide(vs, noteHz, fx)
                                sendMidi(0x90 + l, melNote, 104)
                            } else if (vs.holdStepsRemaining > 0 && vs.activeSeqMidi >= 0 && !(l == editLayer && (keyboardGate || padGate))) {
                                // Sustain held note cleanly across empty tie continuation steps using actual swung step duration!
                                vs.holdStepsRemaining -= 1
                                vs.gateSamples = if (vs.holdStepsRemaining > 0) {
                                    (curStepSamples + 64.0).toInt().coerceAtLeast(160)
                                } else {
                                    (curStepSamples * gateFrac).toInt().coerceAtLeast(160)
                                }
                                if (l == editLayer) {
                                    liveSequencerMidiNote = vs.activeSeqMidi
                                    seqNoteGateSamples = vs.gateSamples
                                }
                            } else {
                                if (vs.activeSeqMidi >= 0) {
                                    sendMidi(0x80 + l, vs.activeSeqMidi, 0)
                                    vs.activeSeqMidi = -1
                                }
                                if (l == editLayer) {
                                    liveSequencerMidiNote = -1
                                    seqNoteGateSamples = 0
                                }
                                synthLayerLastSeqNote[l] = -1
                                vs.gateSamples = 0
                                vs.holdStepsRemaining = 0
                            }
                        }

                        dispatchStepToUiListeners(globalStep)
                        val curMode = loopMode
                        val playAllPages = (curMode != MidiLoopMode.LOOP_PAGE) && chainAll4Pages
                        if (playAllPages) {
                            val nextStep = globalStep + 1
                            if (nextStep >= TOTAL_STEPS) {
                                val totalBanks = activeBankCountForSong()
                                if (totalBanks > 1) {
                                    val nextBank = activeSongBank + 1
                                    if (nextBank >= totalBanks) {
                                        if (curMode == MidiLoopMode.ONE_SHOT) {
                                            seqPlaying = false
                                            stepIdx = 0
                                            publishBus()
                                        } else {
                                            selectSongBank(0)
                                            snap = currentPatternSnapshot()
                                            kit = snap.activeDrumKit
                                            base16th = (SAMPLE_RATE * 60.0) / (snap.bpm.coerceIn(55, 210) * 4.0)
                                            stepIdx = 0
                                        }
                                    } else {
                                        selectSongBank(nextBank)
                                        snap = currentPatternSnapshot()
                                        kit = snap.activeDrumKit
                                        base16th = (SAMPLE_RATE * 60.0) / (snap.bpm.coerceIn(55, 210) * 4.0)
                                        stepIdx = 0
                                    }
                                } else if (curMode == MidiLoopMode.ONE_SHOT) {
                                    seqPlaying = false
                                    stepIdx = 0
                                    publishBus()
                                } else {
                                    stepIdx = 0
                                }
                            } else {
                                stepIdx = nextStep
                            }
                        } else {
                            val nextLocal = (stepIdx + 1)
                            if (nextLocal >= STEPS_PER_PAGE && curMode == MidiLoopMode.ONE_SHOT) {
                                seqPlaying = false
                                stepIdx = 0
                                publishBus()
                            } else {
                                stepIdx = nextLocal % STEPS_PER_PAGE
                            }
                        }
                        stepSamples += curStepSamples
                    }
                    stepSamples -= 1.0
                    for (l in 0 until SYNTH_VOICE_COUNT) {
                        val vs = voiceDsp[l]
                        if (vs.gateSamples > 0) {
                            vs.gateSamples--
                            if (vs.gateSamples == 0) {
                                if (vs.activeSeqMidi >= 0) {
                                    sendMidi(0x80 + l, vs.activeSeqMidi, 0)
                                    vs.activeSeqMidi = -1
                                }
                                synthLayerLastSeqNote[l] = -1
                                if (l == editLayer) {
                                    liveSequencerMidiNote = -1
                                    seqNoteGateSamples = 0
                                }
                            }
                        }
                    }
                    seqNoteGateSamples = voiceDsp[editLayer].gateSamples
                } else {
                    for (l in 0 until SYNTH_VOICE_COUNT) {
                        val vs = voiceDsp[l]
                        if (vs.activeSeqMidi >= 0) {
                            sendMidi(0x80 + l, vs.activeSeqMidi, 0)
                            vs.activeSeqMidi = -1
                        }
                        synthLayerLastSeqNote[l] = -1
                        vs.gateSamples = 0
                        vs.holdStepsRemaining = 0
                    }
                    if (liveSequencerMidiNote != -1) {
                        liveSequencerMidiNote = -1
                    }
                    stepSamples = 0.0
                    stepIdx = 0
                    seqNoteGateSamples = 0
                }

                // Live Keyboard Arpeggiator: runs tempo-synced on pressed keyboard key even when sequencer is stopped!
                if (keyboardGate && keyboardArpEnabled && snap.arpMode != ArpMode.OFF && snap.arpMode.intervals.isNotEmpty()) {
                    if (keyArpSamples <= 0.0) {
                        if (lastLiveArpMidiNote >= 0) {
                            sendMidi(0x80 + lastLiveArpChannel, lastLiveArpMidiNote, 0)
                        }
                        val ivs = snap.arpMode.intervals
                        val arpSemi = resolveDirectionalArpInterval(ivs, keyArpStepIdx, arpDirection)
                        val rawArpNote = (heldKeyboardBaseNote + arpSemi).coerceIn(24, 102)
                        val arpNote = if (avScaleLockEnabled) quantizeMidiToActiveAvScale(rawArpNote) else rawArpNote
                        rootMidiNote = arpNote
                        activeKeyboardMidiNote = arpNote
                        voiceTriggerPending.set(true)
                        sendMidi(0x90 + editLayer, arpNote, 110)
                        lastLiveArpMidiNote = arpNote
                        lastLiveArpChannel = editLayer
                        if (liveRecordScope != LiveRecordScope.OFF && seqPlaying) {
                            recordLiveMelodyNote(arpNote)
                        }
                        val cycleLen = if (arpDirection == ArpDirection.UP_DOWN) (ivs.size * 2 - 2).coerceAtLeast(1) else ivs.size
                        keyArpStepIdx = (keyArpStepIdx + 1) % cycleLen
                        keyArpSamples += base16th
                    }
                    keyArpSamples -= 1.0
                } else {
                    if (lastLiveArpMidiNote >= 0) {
                        sendMidi(0x80 + lastLiveArpChannel, lastLiveArpMidiNote, 0)
                        lastLiveArpMidiNote = -1
                    }
                    keyArpSamples = 0.0
                    keyArpStepIdx = 0
                }

                if (voiceTriggerPending.compareAndSet(true, false)) {
                    val liveHz = 440.0 * Math.pow(2.0, (rootMidiNote - 69) / 12.0)
                    primeVoiceWaveguide(voiceDsp[editLayer], liveHz, fx)
                }

                // Render ALL 3 concurrent synth voices for the current page + 4-Voice Polyphonic Live Keyboard Pool!
                val pageForPlay = if (seqPlaying) (currentStep.get().coerceIn(0, TOTAL_STEPS - 1) / STEPS_PER_PAGE) else blockPage
                val liveArpRunning = (keyboardGate && keyboardArpEnabled && snap.arpMode != ArpMode.OFF && snap.arpMode.intervals.isNotEmpty())
                var fSig = 0f
                var maxVoiceLevel = 0f
                for (l in 0 until SYNTH_VOICE_COUNT) {
                    val vs = voiceDsp[l]
                    val isLiveSolo = (l == editLayer) && (padGate || liveArpRunning)
                    val layerInst = if (isLiveSolo) {
                        snap.pageLayerInstruments[l][activePage.coerceIn(0, NUM_PAGES - 1)]
                    } else {
                        snap.pageLayerInstruments[l][pageForPlay]
                    }
                    val layerMidi = if (isLiveSolo) rootMidiNote else vs.seqNote
                    val layerGate = if (snap.synthLayerMuted[l] && !isLiveSolo) {
                        false
                    } else {
                        isLiveSolo || (vs.gateSamples > 0)
                    }
                    val vOut = renderSynthPresetSample(
                        st = vs,
                        inst = layerInst,
                        voicing = snap.synthLayerVoicing[l],
                        midiNote = layerMidi,
                        gateOn = layerGate,
                        fx = fx,
                        fy = fy,
                        bypassFormant = bypassFormant,
                        noise = noise,
                        svf1 = svf1,
                        svf2 = svf2,
                        svf3 = svf3,
                        qDamp = qDamp,
                    )
                    val layerGain = snap.synthLayerVolume[l].coerceIn(0.0f, 1.25f)
                    val vRaw = vOut * layerGain
                    eqLowState[l] += eqAlphaLow * (vRaw - eqLowState[l])
                    eqHighState[l] += eqAlphaHigh * (vRaw - eqHighState[l])
                    val vLow = eqLowState[l]
                    val vHigh = vRaw - eqHighState[l]
                    val vMid = vRaw - vLow - vHigh
                    val vEq = vLow * channelEqLow[l] + vMid * channelEqMid[l] + vHigh * channelEqHigh[l]
                    fSig += vEq
                    if (vs.lastOutLevel > maxVoiceLevel) maxVoiceLevel = vs.lastOutLevel
                }

                // Mix held/releasing multi-tap polyphonic keyboard voices (True Note-Hold Sustain until finger release!)
                if (!liveArpRunning) {
                    val livePage = activePage.coerceIn(0, NUM_PAGES - 1)
                    val liveInst = snap.pageLayerInstruments[editLayer][livePage]
                    val liveGain = snap.synthLayerVolume[editLayer].coerceIn(0.0f, 1.25f) * 0.72f
                    for (pv in polyKeyVoices) {
                        if (pv.trigPending) {
                            pv.trigPending = false
                            val m = pv.activeMidiNote
                            if (m in 12..108) {
                                primeVoiceWaveguide(pv.dsp, 440.0 * Math.pow(2.0, (m - 69) / 12.0), fx)
                            }
                        }
                        if (pv.held) {
                            pv.heldSamplesCount++
                            if (pv.dsp.percDecayEnv < 0.72f && (
                                        liveInst == InstrumentPreset.PLUCK_HARP ||
                                                liveInst == InstrumentPreset.ELECTRIC_GUITAR ||
                                                liveInst == InstrumentPreset.TINE_EPIANO ||
                                                liveInst == InstrumentPreset.GRAND_PIANO ||
                                                liveInst == InstrumentPreset.CRYSTAL_BELL ||
                                                liveInst == InstrumentPreset.JUNGLE_MARIMBA
                                        )
                            ) {
                                pv.dsp.percDecayEnv += (0.72f - pv.dsp.percDecayEnv) * 0.0025f
                            }
                        }
                        val mNote = pv.activeMidiNote
                        if (mNote in 12..108 && (pv.held || pv.dsp.ampEnv > 0.0005f || pv.dsp.lastOutLevel > 0.0005f)) {
                            val polySample = renderSynthPresetSample(
                                st = pv.dsp,
                                inst = liveInst,
                                voicing = SynthChordVoicing.MONO,
                                midiNote = mNote,
                                gateOn = pv.held,
                                fx = fx,
                                fy = fy,
                                bypassFormant = bypassFormant,
                                noise = noise,
                                svf1 = svf1,
                                svf2 = svf2,
                                svf3 = svf3,
                                qDamp = qDamp,
                            )
                            fSig += polySample * liveGain
                            if (pv.dsp.lastOutLevel > maxVoiceLevel) maxVoiceLevel = pv.dsp.lastOutLevel
                        }
                    }
                }
                // Independent Generative AV Synth Arpeggiator (runs strictly at generativeRateHz, decoupled from song BPM!)
                if (avGenerativeArpPlaying) {
                    if (genStepSamples <= 0.0) {
                        if (genActiveMidi >= 0) {
                            sendMidi(0x83, genActiveMidi, 0)
                        }
                        val genNote = triggerCircleOfFifthsStep(genStepCounter % TOTAL_STEPS, snap)
                        if (genNote in 12..108) {
                            genVoiceDsp.seqNote = genNote
                            genVoiceDsp.gateSamples = (genPeriodSamples * 0.72).toInt().coerceAtLeast(120)
                            primeVoiceWaveguide(genVoiceDsp, 440.0 * Math.pow(2.0, (genNote - 69) / 12.0), fx)
                            sendMidi(0x93, genNote, 108)
                            genActiveMidi = genNote
                            if (!seqPlaying) liveSequencerMidiNote = genNote
                        }
                        genStepCounter++
                        genStepSamples += genPeriodSamples
                    }
                    genStepSamples -= 1.0
                    if (genVoiceDsp.gateSamples > 0) {
                        genVoiceDsp.gateSamples--
                        if (genVoiceDsp.gateSamples == 0 && genActiveMidi >= 0) {
                            sendMidi(0x83, genActiveMidi, 0)
                            genActiveMidi = -1
                        }
                    }
                    val genOut = renderSynthPresetSample(
                        st = genVoiceDsp,
                        inst = activeInstrument,
                        voicing = SynthChordVoicing.MONO,
                        midiNote = genVoiceDsp.seqNote,
                        gateOn = genVoiceDsp.gateSamples > 0,
                        fx = fx,
                        fy = fy,
                        bypassFormant = bypassFormant,
                        noise = noise,
                        svf1 = svf1,
                        svf2 = svf2,
                        svf3 = svf3,
                        qDamp = qDamp,
                    )
                    fSig += genOut * 0.80f
                    if (genVoiceDsp.lastOutLevel > maxVoiceLevel) maxVoiceLevel = genVoiceDsp.lastOutLevel
                } else if (genActiveMidi >= 0 || genVoiceDsp.ampEnv > 0.001f) {
                    if (genActiveMidi >= 0) {
                        sendMidi(0x83, genActiveMidi, 0)
                        genActiveMidi = -1
                    }
                    genStepSamples = 0.0
                    genVoiceDsp.gateSamples = 0
                    val genTail = renderSynthPresetSample(
                        st = genVoiceDsp,
                        inst = activeInstrument,
                        voicing = SynthChordVoicing.MONO,
                        midiNote = genVoiceDsp.seqNote,
                        gateOn = false,
                        fx = fx,
                        fy = fy,
                        bypassFormant = bypassFormant,
                        noise = noise,
                        svf1 = svf1,
                        svf2 = svf2,
                        svf3 = svf3,
                        qDamp = qDamp,
                    )
                    fSig += genTail * 0.80f
                }
                val activeLevel = maxVoiceLevel

                // Independent 808/909 Metallic Hi-Hat Oscs + 4-Kit Drum Synthesis Engine:
                hatOsc1 += 318.0 / SAMPLE_RATE; if (hatOsc1 >= 1.0) hatOsc1 -= 1.0
                hatOsc2 += 543.0 / SAMPLE_RATE; if (hatOsc2 >= 1.0) hatOsc2 -= 1.0
                hatOsc3 += 812.0 / SAMPLE_RATE; if (hatOsc3 >= 1.0) hatOsc3 -= 1.0
                var dSum = 0f
                val metalSq = (if (((hatOsc1 * 2.13) % 1.0) < 0.5) 0.35f else -0.35f) +
                        (if (((hatOsc2 * 1.93) % 1.0) < 0.5) 0.33f else -0.33f) +
                        (if (((hatOsc3 * 2.71) % 1.0) < 0.5) 0.32f else -0.32f)
                val hCut = when (kit) {
                    DrumKitPreset.KIT_808 -> 0.56f
                    DrumKitPreset.KIT_909 -> 0.68f
                    DrumKitPreset.KIT_STUDIO -> 0.48f
                    DrumKitPreset.KIT_CHIP -> 0.76f
                }
                val rawHatSrc = when (kit) {
                    DrumKitPreset.KIT_808 -> noise * 0.45f + metalSq * 0.68f
                    DrumKitPreset.KIT_909 -> noise * 0.68f + metalSq * 0.46f
                    DrumKitPreset.KIT_STUDIO -> noise * 0.82f + metalSq * 0.22f
                    DrumKitPreset.KIT_CHIP -> (if (noise > 0.15f) 0.75f else if (noise < -0.15f) -0.75f else 0f) * 0.6f + metalSq * 0.5f
                }
                val hatHp = rawHatSrc - hatLp - 0.28f * hatBp
                hatBp = (hatBp + hCut * hatHp).coerceIn(-2.0f, 2.0f)
                hatLp = (hatLp + hCut * hatBp).coerceIn(-2.0f, 2.0f)

                // Voice 0: KICK
                if (drumEnv[0] > 0.001f) {
                    when (kit) {
                        DrumKitPreset.KIT_808 -> {
                            kickP += (40.5 + 115.0 * drumPitchEnv[0] * drumPitchEnv[0]) / SAMPLE_RATE; if (kickP >= 1.0) kickP -= 1.0
                            val subSin = sin(2.0 * PI * kickP).toFloat()
                            val warm2nd = sin(4.0 * PI * kickP).toFloat() * 0.16f * drumPitchEnv[0]
                            dSum += (subSin + warm2nd) * drumEnv[0] * drumVel[0] * 1.04f
                            drumEnv[0] *= 0.99952f; drumPitchEnv[0] *= 0.9925f
                        }
                        DrumKitPreset.KIT_909 -> {
                            kickP += (55.0 + 245.0 * drumPitchEnv[0]) / SAMPLE_RATE; if (kickP >= 1.0) kickP -= 1.0
                            val punch = sin(2.0 * PI * kickP).toFloat() * 1.15f
                            val beaterClick = noise * (drumPitchEnv[0] * drumPitchEnv[0] * drumPitchEnv[0]) * 0.55f
                            dSum += (punch.coerceIn(-0.95f, 0.95f) + beaterClick) * drumEnv[0] * drumVel[0] * 0.98f
                            drumEnv[0] *= 0.99875f; drumPitchEnv[0] *= 0.9885f
                        }
                        DrumKitPreset.KIT_STUDIO -> {
                            kickP += (61.0 + 92.0 * drumPitchEnv[0]) / SAMPLE_RATE; if (kickP >= 1.0) kickP -= 1.0
                            val shell = sin(2.0 * PI * kickP).toFloat() * 0.82f + sin(2.0 * PI * kickP * 1.58).toFloat() * 0.24f * drumPitchEnv[0]
                            val feltThump = (hatLp * 0.45f) * (drumPitchEnv[0] * drumPitchEnv[0])
                            dSum += (shell + feltThump) * drumEnv[0] * drumVel[0] * 0.94f
                            drumEnv[0] *= 0.99825f; drumPitchEnv[0] *= 0.9910f
                        }
                        DrumKitPreset.KIT_CHIP -> {
                            kickP += (68.0 + 290.0 * drumPitchEnv[0]) / SAMPLE_RATE; if (kickP >= 1.0) kickP -= 1.0
                            val tri = (if (kickP < 0.5) (kickP * 4.0 - 1.0) else (3.0 - kickP * 4.0)).toFloat()
                            val q4bit = (tri * 6f).roundToInt() / 6f
                            dSum += q4bit * drumEnv[0] * drumVel[0] * 0.90f
                            drumEnv[0] *= 0.99770f; drumPitchEnv[0] *= 0.9860f
                        }
                    }
                }
                // Voice 1: SNARE
                if (drumEnv[1] > 0.001f) {
                    when (kit) {
                        DrumKitPreset.KIT_808 -> {
                            snP1 += (178.0 + 65.0 * drumPitchEnv[1]) / SAMPLE_RATE; if (snP1 >= 1.0) snP1 -= 1.0
                            val body = sin(2.0 * PI * snP1).toFloat() * drumPitchEnv[1] * 0.58f
                            dSum += (hatHp * 0.62f + body) * drumEnv[1] * drumVel[1] * 0.82f
                            drumEnv[1] *= 0.99825f; drumPitchEnv[1] *= 0.9940f
                        }
                        DrumKitPreset.KIT_909 -> {
                            snP1 += (195.0 + 95.0 * drumPitchEnv[1]) / SAMPLE_RATE; if (snP1 >= 1.0) snP1 -= 1.0
                            snP2 += (332.0 + 110.0 * drumPitchEnv[1]) / SAMPLE_RATE; if (snP2 >= 1.0) snP2 -= 1.0
                            val dualBody = (sin(2.0 * PI * snP1).toFloat() * 0.45f + sin(2.0 * PI * snP2).toFloat() * 0.32f) * drumPitchEnv[1]
                            dSum += (noise * 0.78f + dualBody) * drumEnv[1] * drumVel[1] * 0.86f
                            drumEnv[1] *= 0.99800f; drumPitchEnv[1] *= 0.9920f
                        }
                        DrumKitPreset.KIT_STUDIO -> {
                            snP1 += (186.0 + 42.0 * drumPitchEnv[1]) / SAMPLE_RATE; if (snP1 >= 1.0) snP1 -= 1.0
                            snP2 += 284.0 / SAMPLE_RATE; if (snP2 >= 1.0) snP2 -= 1.0
                            val mapleShell = (sin(2.0 * PI * snP1).toFloat() * 0.52f + sin(2.0 * PI * snP2).toFloat() * 0.26f) * drumPitchEnv[1]
                            val wireSnap = (hatBp * 0.65f + hatHp * 0.55f)
                            dSum += (mapleShell + wireSnap) * drumEnv[1] * drumVel[1] * 0.88f
                            drumEnv[1] *= 0.99775f; drumPitchEnv[1] *= 0.9935f
                        }
                        DrumKitPreset.KIT_CHIP -> {
                            val crushedNoise = ((noise * 4f).roundToInt() / 4f)
                            dSum += crushedNoise * drumEnv[1] * drumVel[1] * 0.76f
                            drumEnv[1] *= 0.99720f; drumPitchEnv[1] *= 0.9900f
                        }
                    }
                }
                // Voice 2: CLOSED HI-HAT
                if (drumEnv[2] > 0.001f) {
                    val chDecay = when (kit) {
                        DrumKitPreset.KIT_808 -> 0.9936f
                        DrumKitPreset.KIT_909 -> 0.9950f
                        DrumKitPreset.KIT_STUDIO -> 0.9944f
                        DrumKitPreset.KIT_CHIP -> 0.9922f
                    }
                    dSum += hatHp * 0.64f * drumEnv[2] * drumVel[2]
                    drumEnv[2] *= chDecay
                }
                // Voice 3: OPEN HI-HAT / RIDE CYMBAL
                if (drumEnv[3] > 0.001f) {
                    val ohDecay = when (kit) {
                        DrumKitPreset.KIT_808 -> 0.99895f
                        DrumKitPreset.KIT_909 -> 0.99925f
                        DrumKitPreset.KIT_STUDIO -> 0.99935f
                        DrumKitPreset.KIT_CHIP -> 0.99830f
                    }
                    val cymSig = if (kit == DrumKitPreset.KIT_STUDIO) (hatHp * 0.52f + hatBp * 0.34f) else (hatHp * 0.58f)
                    dSum += cymSig * drumEnv[3] * drumVel[3]
                    drumEnv[3] *= ohDecay
                }
                // Voice 4: MULTI-BURST HANDCLAP
                if (drumEnv[4] > 0.001f) {
                    val burstGate = if (drumEnv[4] > 0.74f) {
                        val bPhase = ((1.0f - drumEnv[4]) * 95f).toInt()
                        if (bPhase % 2 == 0) 1.15f else 0.25f
                    } else 0.72f
                    val clapSrc = if (kit == DrumKitPreset.KIT_STUDIO) hatBp * 0.95f else (hatBp * 0.65f + noise * 0.45f)
                    dSum += clapSrc * burstGate * drumEnv[4] * drumVel[4] * 0.74f
                    drumEnv[4] *= (if (kit == DrumKitPreset.KIT_909) 0.9987f else 0.9983f)
                }
                // Voice 5: RIMSHOT / WOOD CROSS-STICK
                if (drumEnv[5] > 0.001f) {
                    val rimSig = when (kit) {
                        DrumKitPreset.KIT_808 -> sin(2.0 * PI * 1720.0 * (1.0 - drumEnv[5])).toFloat() * 0.55f
                        DrumKitPreset.KIT_909 -> (sin(2.0 * PI * 980.0 * (1.0 - drumEnv[5])).toFloat() + hatBp * 0.35f) * 0.52f
                        DrumKitPreset.KIT_STUDIO -> (sin(2.0 * PI * 640.0 * (1.0 - drumEnv[5])).toFloat() * 0.5f + sin(2.0 * PI * 1380.0 * (1.0 - drumEnv[5])).toFloat() * 0.4f)
                        DrumKitPreset.KIT_CHIP -> if (((drumEnv[5] * 60f).toInt() and 1) == 0) 0.52f else -0.52f
                    }
                    dSum += rimSig * drumEnv[5] * drumVel[5]
                    drumEnv[5] *= 0.9932f
                }
                // Voice 6: TUNED TOM
                if (drumEnv[6] > 0.001f) {
                    val tBase = when (kit) {
                        DrumKitPreset.KIT_808 -> 96.0
                        DrumKitPreset.KIT_909 -> 114.0
                        DrumKitPreset.KIT_STUDIO -> 104.0
                        DrumKitPreset.KIT_CHIP -> 138.0
                    }
                    val tSweep = if (kit == DrumKitPreset.KIT_909) 98.0 else if (kit == DrumKitPreset.KIT_CHIP) 165.0 else 58.0
                    tomP += (tBase + tSweep * drumPitchEnv[6]) / SAMPLE_RATE; if (tomP >= 1.0) tomP -= 1.0
                    val tomWave = when (kit) {
                        DrumKitPreset.KIT_STUDIO -> sin(2.0 * PI * tomP).toFloat() * 0.78f + sin(2.0 * PI * tomP * 1.52).toFloat() * 0.26f * drumPitchEnv[6]
                        DrumKitPreset.KIT_CHIP -> sin(2.0 * PI * tomP + sin(2.82 * PI * tomP) * 1.4).toFloat()
                        else -> sin(2.0 * PI * tomP).toFloat()
                    }
                    dSum += tomWave * drumEnv[6] * drumVel[6] * 0.82f
                    drumEnv[6] *= (if (kit == DrumKitPreset.KIT_808) 0.9991f else 0.9987f); drumPitchEnv[6] *= 0.9958f
                }
                // Voice 7: WOOD BLOCK / PERC
                if (drumEnv[7] > 0.001f) {
                    when (kit) {
                        DrumKitPreset.KIT_808 -> {
                            percP += (640.0 + 180.0 * drumPitchEnv[7]) / SAMPLE_RATE; if (percP >= 1.0) percP -= 1.0
                            percP2 += (940.0 + 240.0 * drumPitchEnv[7]) / SAMPLE_RATE; if (percP2 >= 1.0) percP2 -= 1.0
                            val cb = (if (percP < 0.5) 0.44f else -0.44f) + (if (percP2 < 0.5) 0.40f else -0.40f)
                            dSum += cb * drumEnv[7] * drumVel[7] * 0.52f
                            drumEnv[7] *= 0.9968f; drumPitchEnv[7] *= 0.972f
                        }
                        DrumKitPreset.KIT_909 -> {
                            val wbFreq = 860.0 + 380.0 * drumPitchEnv[7]
                            percP += wbFreq / SAMPLE_RATE; if (percP >= 1.0) percP -= 1.0
                            percP2 += (wbFreq * 1.48) / SAMPLE_RATE; if (percP2 >= 1.0) percP2 -= 1.0
                            val body = sin(2.0 * PI * percP).toFloat() * 0.72f + sin(2.0 * PI * percP2).toFloat() * 0.32f
                            dSum += (body + hatBp * 0.16f * drumPitchEnv[7]) * drumEnv[7] * drumVel[7] * 0.74f
                            drumEnv[7] *= 0.9962f; drumPitchEnv[7] *= 0.968f
                        }
                        DrumKitPreset.KIT_STUDIO -> {
                            val wbFreq = 765.0 + 340.0 * drumPitchEnv[7]
                            percP += wbFreq / SAMPLE_RATE; if (percP >= 1.0) percP -= 1.0
                            percP2 += (wbFreq * 1.47) / SAMPLE_RATE; if (percP2 >= 1.0) percP2 -= 1.0
                            val wood = sin(2.0 * PI * percP).toFloat() * 0.78f + sin(2.0 * PI * percP2).toFloat() * 0.30f
                            val mallet = hatBp * 0.22f * drumPitchEnv[7]
                            dSum += (wood + mallet) * drumEnv[7] * drumVel[7] * 0.78f
                            drumEnv[7] *= 0.9966f; drumPitchEnv[7] *= 0.966f
                        }
                        DrumKitPreset.KIT_CHIP -> {
                            val coinHz = if (drumEnv[7] > 0.62f) 987.77 else 1318.51
                            percP += coinHz / SAMPLE_RATE; if (percP >= 1.0) percP -= 1.0
                            dSum += (if (percP < 0.5) 0.55f else -0.55f) * drumEnv[7] * drumVel[7]
                            drumEnv[7] *= 0.9966f
                        }
                    }
                }

                // Kick-triggered Deep House Sidechain Ducking Envelope on Synth Bus!
                val kickDuckTarget = drumEnv[0].coerceIn(0f, 1f)
                sidechainEnv += (kickDuckTarget - sidechainEnv) * (if (kickDuckTarget > sidechainEnv) 0.085f else 0.0012f)
                val scGain = (1.0f - sidechainEnv * snap.sidechainAmount.coerceIn(0f, 1f) * 0.56f).coerceIn(0.32f, 1.0f)

                if (snap.cutoffLaneEnabled && activeLevel > 0.0005f) {
                    val tgtCut = if (seqPlaying) targetStepCutoffHz else stepCutoffHz(0.15f + fx * 0.85f)
                    smoothedCutoffHz += (tgtCut - smoothedCutoffHz) * 0.0045f
                    liveCutoffHz = smoothedCutoffHz
                    val fCut = (2.0 * sin(PI * smoothedCutoffHz.coerceIn(180f, 8000f) / SAMPLE_RATE)).toFloat().coerceIn(0.02f, 0.88f)
                    val qRes = (0.48f - fy * 0.30f).coerceIn(0.10f, 0.55f)
                    val hpCut = fSig - cutoffSvfLp - qRes * cutoffSvfBp
                    cutoffSvfBp = (cutoffSvfBp + fCut * hpCut).coerceIn(-2.5f, 2.5f)
                    cutoffSvfLp = (cutoffSvfLp + fCut * cutoffSvfBp).coerceIn(-2.5f, 2.5f)
                    fSig = cutoffSvfLp
                }
                // Per-channel 3-band EQ on Drums bus (Channel 4 / index 3)
                eqLowState[3] += eqAlphaLow * (dSum - eqLowState[3])
                eqHighState[3] += eqAlphaHigh * (dSum - eqHighState[3])
                val dLow = eqLowState[3]
                val dHigh = dSum - eqHighState[3]
                val dMid = dSum - dLow - dHigh
                val dEq = dLow * channelEqLow[3] + dMid * channelEqMid[3] + dHigh * channelEqHigh[3]

                var sig = (fSig * scGain) + dEq
                val xd = (sig * drv).coerceIn(-3f, 3f); val xd2 = xd * xd
                sig = (xd * (27f + xd2)) / (27f + 9f * xd2)

                // 4-Stage Cascaded First-Order All-Pass LFO Stereo-Notch Phaser (260 Hz .. 3400 Hz sweep)
                if (phs > 0.01f) {
                    phsLfo += phsInc; if (phsLfo >= 1.0) phsLfo -= 1.0
                    val sweep01 = (0.5 + 0.5 * sin(2.0 * PI * phsLfo)).toFloat()
                    val fNotch = 260f + sweep01 * sweep01 * 3140f
                    val tana = kotlin.math.tan(PI * fNotch / SAMPLE_RATE).toFloat()
                    val a1 = ((1f - tana) / (1f + tana)).coerceIn(-0.96f, 0.96f)
                    val x0 = (sig + phsFbSample * phsFb).coerceIn(-1.8f, 1.8f)
                    val y1 = a1 * x0 + apX1 - a1 * apY1; apX1 = x0; apY1 = y1
                    val y2 = a1 * y1 + apX2 - a1 * apY2; apX2 = y1; apY2 = y2
                    val y3 = a1 * y2 + apX3 - a1 * apY3; apX3 = y2; apY3 = y3
                    val y4 = a1 * y3 + apX4 - a1 * apY4; apX4 = y3; apY4 = y4
                    phsFbSample = y4.coerceIn(-1.4f, 1.4f)
                    sig = sig * (1f - phs * 0.42f) + y4 * (phs * 0.68f)
                }

                if (flg > 0.01f) {
                    flgLfo += flgInc; if (flgLfo >= 1.0) flgLfo -= 1.0
                    val ds = 38f + (0.5 + 0.5 * sin(2.0 * PI * flgLfo)).toFloat() * 240f
                    val rp = if (flgW - ds < 0f) flgW - ds + flgLen else flgW - ds
                    val iA = rp.toInt() % flgLen; val iB = (iA + 1) % flgLen; val fr = rp - rp.toInt()
                    val fd = flgBuf[iA] * (1f - fr) + flgBuf[iB] * fr
                    flgBuf[flgW] = (sig + fd * 0.58f).coerceIn(-1.5f, 1.5f)
                    flgW = (flgW + 1) % flgLen
                    sig = sig * (1f - flg * 0.5f) + fd * flg * 0.7f
                }

                if (dly > 0.01f) {
                    val rIdx = if (dlyW - dlySamps < 0) dlyW - dlySamps + dlyLen else dlyW - dlySamps
                    val dl = dlyBuf[rIdx]
                    dlyLp += 0.36f * (dl - dlyLp)
                    dlyBuf[dlyW] = (sig + dlyLp * dlyFb).coerceIn(-1.5f, 1.5f)
                    dlyW = (dlyW + 1) % dlyLen
                    sig = sig * (1f - dly * 0.35f) + dl * dly
                }

                // Dynamics Bus Compressor (soft-knee envelope follower + auto makeup gain)
                if (compAmt > 0.01f) {
                    val absIn = kotlin.math.abs(sig)
                    compEnv += (absIn - compEnv) * (if (absIn > compEnv) 0.035f else 0.00045f)
                    val thresh = 0.78f - compAmt * 0.48f
                    if (compEnv > thresh) {
                        val ratio = 1.0f + compAmt * 5.0f
                        val over = compEnv - thresh
                        val targetLvl = thresh + over / ratio
                        val compGain = (targetLvl / compEnv.coerceAtLeast(1e-4f)).coerceIn(0.22f, 1.0f)
                        sig *= compGain
                    }
                    sig *= (1.0f + compAmt * 0.38f)
                }

                // Optional 1-tap Diagnostic Confirmation Harmonic Chime (440 Hz + 660 Hz fifth)
                if (testToneRemainingSamples > 0) {
                    val envT = (testToneRemainingSamples.toFloat() / (SAMPLE_RATE * 0.22f)).coerceIn(0f, 1f)
                    testTonePhase += 440.0 / SAMPLE_RATE
                    if (testTonePhase >= 1.0) testTonePhase -= 1.0
                    val chime = (sin(2.0 * PI * testTonePhase) * 0.65 + sin(2.0 * PI * testTonePhase * 1.5) * 0.35).toFloat()
                    sig += chime * envT * 0.36f
                    testToneRemainingSamples--
                }

                // Continuous Smooth-Sweep Grain Freeze & Stutter Engine (320 ms .. 14 ms click-free Tukey grain window!)
                val stDiv = stutterDivision
                val freezeHold = stutterFreezeLocked
                val sweepOn = stutterSweepEnabled
                val absPreStutter = kotlin.math.abs(sig)

                if (!freezeHold || stutterPrimedEnergy < 0.006f) {
                    stutterBuf[stutterWrite] = sig
                    stutterWrite = (stutterWrite + 1) % stutterMaxLen
                    stutterPrimedEnergy = stutterPrimedEnergy * 0.9994f + absPreStutter * 0.0006f
                    if (absPreStutter > stutterPrimedEnergy) {
                        stutterPrimedEnergy = stutterPrimedEnergy * 0.90f + absPreStutter * 0.10f
                    }
                }

                val stutterEngaged = (stDiv > 0 || sweepOn || freezeHold)
                if (stutterEngaged && stutterPrimedEnergy >= 0.004f) {
                    val targetGrainF = if (sweepOn || freezeHold) {
                        (computeStutterPeriodSec(stutterRateNorm) * SAMPLE_RATE).coerceIn(580f, (stutterMaxLen - 64).toFloat())
                    } else {
                        (SAMPLE_RATE.toDouble() / (generativeRateHz.coerceIn(0.50f, 16.00f).toDouble() * (stDiv / 4.0)))
                            .toFloat().coerceIn(580f, (stutterMaxLen - 64).toFloat())
                    }
                    smoothGrainSamples += (targetGrainF - smoothGrainSamples) * 0.0018f
                    val gLen = smoothGrainSamples.coerceIn(580f, (stutterMaxLen - 64).toFloat())

                    stutterPhase01 += (1.0f / gLen)
                    if (stutterPhase01 >= 1.0f) {
                        stutterPhase01 -= 1.0f
                    }

                    var readPosF = stutterWrite.toFloat() - gLen + (stutterPhase01 * gLen)
                    while (readPosF < 0f) readPosF += stutterMaxLen.toFloat()
                    while (readPosF >= stutterMaxLen.toFloat()) readPosF -= stutterMaxLen.toFloat()
                    val idx0 = readPosF.toInt() % stutterMaxLen
                    val idx1 = (idx0 + 1) % stutterMaxLen
                    val frac = readPosF - readPosF.toInt().toFloat()
                    val interpSample = stutterBuf[idx0] + (stutterBuf[idx1] - stutterBuf[idx0]) * frac

                    val edgeZone = 0.12f
                    val grainWin = when {
                        stutterPhase01 < edgeZone -> {
                            val u = (stutterPhase01 / edgeZone).coerceIn(0f, 1f)
                            (0.5 - 0.5 * kotlin.math.cos(PI * u)).toFloat()
                        }
                        stutterPhase01 > (1.0f - edgeZone) -> {
                            val u = ((1.0f - stutterPhase01) / edgeZone).coerceIn(0f, 1f)
                            (0.5 - 0.5 * kotlin.math.cos(PI * u)).toFloat()
                        }
                        else -> 1.0f
                    }
                    sig = interpSample * grainWin
                } else {
                    stutterPhase01 = 0f
                }

                // Equal-Power Stereo Pan + Stereo Schroeder Reverb
                var sigL = sig * panGainL
                var sigR = sig * panGainR
                if (revAmt > 0.01f) {
                    val revFb = 0.72f + revAmt * 0.16f
                    var wetL = 0f
                    var wetR = 0f
                    for (c in 0 until 4) {
                        val bL = combBufL[c]; val idxL = combIdxL[c]
                        val outL = bL[idxL]
                        combLpL[c] = combLpL[c] * 0.30f + outL * 0.70f
                        bL[idxL] = (sigL * 0.28f + combLpL[c] * revFb).coerceIn(-1.4f, 1.4f)
                        combIdxL[c] = (idxL + 1) % combLensL[c]
                        wetL += outL

                        val bR = combBufR[c]; val idxR = combIdxR[c]
                        val outR = bR[idxR]
                        combLpR[c] = combLpR[c] * 0.30f + outR * 0.70f
                        bR[idxR] = (sigR * 0.28f + combLpR[c] * revFb).coerceIn(-1.4f, 1.4f)
                        combIdxR[c] = (idxR + 1) % combLensR[c]
                        wetR += outR
                    }
                    val apOutL = revApBufL[revApIdxL]
                    val apInL = wetL * 0.25f + apOutL * 0.45f
                    revApBufL[revApIdxL] = apInL.coerceIn(-1.4f, 1.4f)
                    revApIdxL = (revApIdxL + 1) % revApLenL
                    val diffL = apOutL - apInL * 0.45f

                    val apOutR = revApBufR[revApIdxR]
                    val apInR = wetR * 0.25f + apOutR * 0.45f
                    revApBufR[revApIdxR] = apInR.coerceIn(-1.4f, 1.4f)
                    revApIdxR = (revApIdxR + 1) % revApLenR
                    val diffR = apOutR - apInR * 0.45f

                    sigL = sigL * (1.0f - revAmt * 0.32f) + diffL * revAmt * 0.92f
                    sigR = sigR * (1.0f - revAmt * 0.32f) + diffR * revAmt * 0.92f
                }

                val sigMono = (sigL + sigR) * 0.5f
                if (kotlin.math.abs(sigL) > 0.985f || kotlin.math.abs(sigR) > 0.985f) diagClipAccum++
                if ((i and 1) == 0) {
                    for (b in 0 until 16) {
                        val f = diagF[b]
                        val hp = sigMono - diagLp[b] - 0.34f * diagBp[b]
                        val bp = (diagBp[b] + f * hp).coerceIn(-2.5f, 2.5f)
                        val lp = (diagLp[b] + f * bp).coerceIn(-2.5f, 2.5f)
                        diagBp[b] = bp
                        diagLp[b] = lp
                        val ab = kotlin.math.abs(bp)
                        diagEnv[b] = if (ab > diagEnv[b]) (diagEnv[b] * 0.82f + ab * 0.18f) else (diagEnv[b] * 0.9965f)
                    }
                }

                pcmStereo[i * 2] = (sigL.coerceIn(-0.98f, 0.98f) * 32760f).toInt().toShort()
                pcmStereo[i * 2 + 1] = (sigR.coerceIn(-0.98f, 0.98f) * 32760f).toInt().toShort()
                pcm[i] = (sigMono.coerceIn(-0.98f, 0.98f) * 32760f).toInt().toShort()
            }
            val written = builtTrack.write(pcmStereo, 0, block * 2)
            if (written < 0) {
                diagWriteErrors++
                break
            }
            diagBlockCounter++
            if ((diagBlockCounter % 8L) == 0L) {
                var sumSq = 0.0
                var peakAbs = 0.0f
                for (sIdx in 0 until block) {
                    val v = pcm[sIdx] / 32768.0f
                    sumSq += (v * v).toDouble()
                    val av = kotlin.math.abs(v)
                    if (av > peakAbs) peakAbs = av
                }
                val rms = kotlin.math.sqrt(sumSq / block).toFloat()
                val rmsDb = if (rms > 1e-5f) (20.0 * kotlin.math.log10(rms.toDouble())).toFloat().coerceIn(-96f, 0f) else -96f
                val peakDb = if (peakAbs > 1e-5f) (20.0 * kotlin.math.log10(peakAbs.toDouble())).toFloat().coerceIn(-96f, 0f) else -96f
                val allSynthLayersEmpty = snap.synthLayerNotes.all { layer -> layer.none { it in 12..108 } }
                val blocker = when {
                    seqPlaying && (keyboardGate || padGate) -> "Gate overriding Sequencer"
                    stutterDivision > 0 && stutterPrimedEnergy <= 0.003f -> "Stutter awaiting input signal"
                    seqPlaying && snap.arpMode == ArpMode.OFF && allSynthLayersEmpty && snap.drumGrid.all { r -> r.none { it } } ->
                        "Empty pattern (enable 5ths Arp)"
                    seqPlaying || keyboardGate || padGate || rms > 0.002f -> "OK — Streaming Active PCM"
                    else -> "Idle / Standby"
                }
                val diagSnap = AudioBusDiagnosticsSnapshot(
                    renderThreadAlive = running.get(),
                    audioTrackHealthy = (builtTrack.playState == AudioTrack.PLAYSTATE_PLAYING && diagWriteErrors == 0),
                    seqPlaying = seqPlaying,
                    arpModeLabel = snap.arpMode.shortLabel,
                    keyboardGate = keyboardGate,
                    padGate = padGate,
                    stutterDiv = stutterDivision,
                    activeMidiNote = if (keyboardGate) activeKeyboardMidiNote else if (seqPlaying) liveSequencerMidiNote else rootMidiNote,
                    rmsDbfs = rmsDb,
                    peakDbfs = peakDb,
                    clipSamples = diagClipAccum,
                    writeErrors = diagWriteErrors,
                    blocksRendered = diagBlockCounter,
                    blockerSummary = blocker,
                )
                latestBusDiagnostics = diagSnap
                val activeSoundNow = seqPlaying || keyboardGate || padGate || testToneRemainingSamples > 0 || diagForceMonitor || peakAbs > 0.004f
                if (!EngineEarBridge.isCapturing && activeSoundNow) {
                    SenviaPlaybackSpectrumBus.ingestPcm16Mono(pcm, block, SAMPLE_RATE)
                }
                if (synthSpectrumListeners.isNotEmpty() && activeSoundNow) {
                    val snapshotBands = IntArray(16)
                    for (b in 0 until 16) {
                        val norm = (kotlin.math.sqrt((diagEnv[b] * 3.4f).coerceIn(0f, 1f).toDouble())).toFloat()
                        val perm = (norm * 1000f).toInt().coerceIn(0, 1000)
                        synthBands16Out[b] = perm
                        snapshotBands[b] = perm
                    }
                    uiHandler.post {
                        for (ls in synthSpectrumListeners) {
                            ls(snapshotBands, diagSnap)
                        }
                    }
                }
            }
        }
    } finally {
        if (lastLiveArpMidiNote >= 0) {
            sendMidi(0x80 + lastLiveArpChannel, lastLiveArpMidiNote, 0)
        }
        running.set(false)
        runCatching {
            track?.stop()
            track?.release()
        }
    }
}

internal fun EngineEarMidiEngine.setSystemWideAnalyzerEnabled(enabled: Boolean): Boolean =
    spectrumBridge.setSystemWideEnabled(enabled)

/** Call on internal master bus or mic block when system Session 0 capture is off/unavailable. */
internal fun EngineEarMidiEngine.pushAudioBlockToAnalyzerAndMatcher(pcmMono: FloatArray, frameCount: Int = pcmMono.size) {
    if (!spectrumBridge.isSystemSessionZeroActive) {
        spectrumBridge.ingestPcmBlock(pcmMono, frameCount)
    }
    val verdict = soundMatcher.evaluateSpectrum16(spectrumBridge.bandNorm)
    latestMatchedSoundLabel = verdict.matchedLabel
    latestMatchedConfidence = verdict.similarity
    sentiaMind.updateFromSpectrumAndMatch(spectrumBridge.bandNorm, verdict.matchedId, verdict.matchedLabel, verdict.similarity)
    SentiaMindSharedBus.notifyEngineFrameUpdated()
    sentiaBridgeInstance?.onLiveAcousticVerdict(verdict)
}

/** Loads any reference audio archetypes found in `<baseDir>/EngineEar/reference_samples/`. */
internal fun EngineEarMidiEngine.loadReferenceSamplesFromDisk(baseDir: File): Int =
    SentiaAcousticReferenceLoader.loadDefaultArchetypes(soundMatcher, baseDir)

/** Non-overwriting atomic PCM recording save for the Record button. */
internal fun EngineEarMidiEngine.saveRecordingSafely(baseDir: File, pcm16: ShortArray, channels: Int = 2, sr: Int = 44100): File =
    EngineEarSafeArchive.savePcm16WavAtomically(baseDir, pcm16, channels, sr, "engineear_rec")

internal fun EngineEarMidiEngine.setLaneEqAndFxCalibrated(lane: Int, lowU: Float, midU: Float, highU: Float, fxU: Float) {
    if (lane !in 0 until patchMaxLanes) return
    calibratedLaneEqs[lane].updateFromSliders(lowU, midU, highU)
    calibratedLaneFxSend[lane] = EngineEarEqTaper.sliderToFxSend(fxU)
}

internal fun EngineEarMidiEngine.processCalibratedLaneEq(lane: Int, buffer: FloatArray, frameCount: Int = buffer.size) {
    if (lane in 0 until patchMaxLanes) calibratedLaneEqs[lane].processInPlace(buffer, frameCount)
}

internal fun EngineEarMidiEngine.stepSpanGateTick(
    lane: Int,
    cell: Int,
    onNoteOn: (Int, Int, Int) -> Unit,
    onNoteOff: (Int, Int) -> Unit
) {
    if (lane !in 0 until patchMaxLanes) return
    if (remainingLaneGateSteps[lane] > 0) {
        remainingLaneGateSteps[lane]--
        if (remainingLaneGateSteps[lane] == 0 && activeLanePitchSpan[lane] >= 0) {
            val continuesSame = MidiStepCodec.isTieContinuation(cell) &&
                MidiStepCodec.unpackPitch(cell) == activeLanePitchSpan[lane]
            if (!continuesSame) {
                onNoteOff(lane, activeLanePitchSpan[lane])
                activeLanePitchSpan[lane] = -1
            }
        }
    }
    if (MidiStepCodec.isTrigger(cell)) {
        val pitch = MidiStepCodec.unpackPitch(cell)
        val vel = MidiStepCodec.unpackVelocity(cell)
        val gateSteps = MidiStepCodec.unpackGateSteps(cell)
        if (activeLanePitchSpan[lane] >= 0) onNoteOff(lane, activeLanePitchSpan[lane])
        onNoteOn(lane, pitch, vel)
        activeLanePitchSpan[lane] = pitch
        remainingLaneGateSteps[lane] = gateSteps
    }
}

internal fun EngineEarMidiEngine.applyGenreAndKeyPreset(
    genre: StudioGenrePreset,
    keySemitone: Int,
    bassGrid: IntArray,
    compGrid0: IntArray,
    compGrid1: IntArray,
    compGrid2: IntArray,
    leadGrid: IntArray,
    bars: Int = 128
) {
    activeStudioGenre = genre
    activeKeySemitone = ((keySemitone % 12) + 12) % 12
    val rootMidi = 48 + activeKeySemitone
    if (genre == StudioGenrePreset.BLUES_12BAR) {
        BluesProgressionGenerator.populateBluesArrangement(
            rootMidi, bars, bassGrid, compGrid0, compGrid1, compGrid2, leadGrid, leadArticulationSteps
        )
    } else {
        BluesProgressionGenerator.populateDeepHouseArrangement(
            rootMidi, bars, bassGrid, compGrid0, compGrid1, compGrid2, leadGrid, leadArticulationSteps
        )
    }
}

internal fun EngineEarMidiEngine.updateSentiaOpticalAndLuxContext(
    flowMagQ16: Int,
    globalLumaCutScore: Float = 0f,
    ambientLuxNorm: Float = -1f
) {
    sentiaMind.ingestOpticalFlowQ16(flowMagQ16, globalLumaCutScore, ambientLuxNorm)
}

internal fun EngineEarMidiEngine.buildAndBindPhotoReliefObj(baseDir: File, conceptId: String, photo: Bitmap, slug: String): File? {
    val outObj = SentiaPhotoToObjConverter.extrudeBitmapToReliefObj(baseDir, photo, slug) ?: return null
    val visUri = "vis.grove.$slug"
    getOrInitSentiaBridge(baseDir).bindConceptToVisualModel(conceptId, visUri)
    return outObj
}
