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
import java.util.concurrent.locks.LockSupport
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

/** Lock-free 128-point stereo-summed PCM oscilloscope waveform snapshot sampled from the live MIDI synth bus. */
internal val latestMidiScopeWave128 = FloatArray(128)
@Volatile internal var latestMidiScopePeak: Float = 0f
@Volatile internal var latestMbLowGrDb: Float = 0f
@Volatile internal var latestAudioUnderrunCount: Int = 0
@Volatile internal var midiDspThreadRef: Thread? = null

internal fun wakeMidiDspThreadNow() {
    midiDspThreadRef?.let { LockSupport.unpark(it) }
}

// Fast lookup tables & Padé rational tanh eliminate ~1.5M Double libm calls/sec inside the DSP thread.
private val FAST_SIN_4096 = FloatArray(4097) { i -> kotlin.math.sin(2.0 * PI * i / 4096.0).toFloat() }
private val MIDI_HZ_128 = DoubleArray(128) { m -> 440.0 * Math.pow(2.0, (m - 69) / 12.0) }
private val SEMI_RATIO_49 = DoubleArray(49) { i -> Math.pow(2.0, (i - 24) / 12.0) }

internal fun fastSin2Pi(phase: Double): Float {
    val wrapped = phase - kotlin.math.floor(phase)
    val fIdx = wrapped * 4096.0
    val idx = fIdx.toInt() and 4095
    val frac = (fIdx - idx).toFloat()
    val s0 = FAST_SIN_4096[idx]
    return s0 + (FAST_SIN_4096[idx + 1] - s0) * frac
}

internal fun fastTanh(x: Float): Float {
    if (x >= 3f) return 1f
    if (x <= -3f) return -1f
    val x2 = x * x
    return x * (27f + x2) / (27f + 9f * x2)
}

/**
 * Pure 3-band polarity-aligned LR2 crossover + 48 Hz subsonic HPF + per-band soft-knee limiter.
 * All filter coefficients are cached per sampleRate; zero `exp`/`tan`/`log10`/`tanh` calls per sample!
 */
internal class MultibandFrequencyLimiterState {
    var cachedSr = 0
    var hpfAlpha = 0.993f
    var b0L = 0f; var a1L = 0f; var a2L = 0f; var nL = 0f
    var b0H = 0f; var a1H = 0f; var a2H = 0f; var nH = 0f
    var atk = 0.022f; var rel = 0.00032f

    var hpfPrevIn = 0f
    var hpfPrevOut = 0f
    var lp1Z1 = 0f; var lp1Z2 = 0f
    var hp1Z1 = 0f; var hp1Z2 = 0f
    var lp2Z1 = 0f; var lp2Z2 = 0f
    var hp2Z1 = 0f; var hp2Z2 = 0f
    var envLow = 0f; var envMid = 0f; var envHigh = 0f
    var lastLowGain = 1f; var lastMidGain = 1f; var lastHighGain = 1f

    val lowGrDb: Float
        get() = if (lastLowGain < 0.999f) (-20.0 * log10(lastLowGain.toDouble())).toFloat().coerceAtLeast(0f) else 0f
    val midGrDb: Float
        get() = if (lastMidGain < 0.999f) (-20.0 * log10(lastMidGain.toDouble())).toFloat().coerceAtLeast(0f) else 0f
    val highGrDb: Float
        get() = if (lastHighGain < 0.999f) (-20.0 * log10(lastHighGain.toDouble())).toFloat().coerceAtLeast(0f) else 0f

    fun ensureCoeffs(sampleRate: Int) {
        val srInt = sampleRate.coerceAtLeast(8000)
        if (cachedSr == srInt) return
        cachedSr = srInt
        val sr = srInt.toFloat()
        hpfAlpha = kotlin.math.exp((-2.0 * PI * 48.0 / sr)).toFloat()
        val kL = kotlin.math.tan(PI * 230.0 / sr).toFloat()
        nL = 1f / (1f + 2f * kL + kL * kL)
        b0L = kL * kL * nL
        a1L = 2f * (kL * kL - 1f) * nL
        a2L = (1f - 2f * kL + kL * kL) * nL
        val kH = kotlin.math.tan(PI * 2800.0 / sr).toFloat()
        nH = 1f / (1f + 2f * kH + kH * kH)
        b0H = kH * kH * nH
        a1H = 2f * (kH * kH - 1f) * nH
        a2H = (1f - 2f * kH + kH * kH) * nH
        atk = (1.0 - kotlin.math.exp(-1.0 / (0.001 * sr))).toFloat()
        rel = (1.0 - kotlin.math.exp(-1.0 / (0.070 * sr))).toFloat()
    }

    fun reset() {
        hpfPrevIn = 0f; hpfPrevOut = 0f
        lp1Z1 = 0f; lp1Z2 = 0f; hp1Z1 = 0f; hp1Z2 = 0f
        lp2Z1 = 0f; lp2Z2 = 0f; hp2Z1 = 0f; hp2Z2 = 0f
        envLow = 0f; envMid = 0f; envHigh = 0f
        lastLowGain = 1f; lastMidGain = 1f; lastHighGain = 1f
    }
}

internal fun stepMultibandFrequencyLimiter(
    state: MultibandFrequencyLimiterState,
    input: Float,
    compAmt: Float,
    sampleRate: Int = 44100,
): Float {
    state.ensureCoeffs(sampleRate)
    val amt = compAmt.coerceIn(0f, 1f)
    val hpfOut = state.hpfAlpha * (state.hpfPrevOut + input - state.hpfPrevIn)
    state.hpfPrevIn = input
    val ho = if (hpfOut.isFinite()) hpfOut else 0f
    state.hpfPrevOut = ho
    if (amt <= 0.01f) {
        state.lastLowGain = 1f; state.lastMidGain = 1f; state.lastHighGain = 1f
        return ho
    }

    val b0L = state.b0L; val nL = state.nL; val a1L = state.a1L; val a2L = state.a2L
    val lowBand = (b0L * ho + state.lp1Z1).coerceIn(-4f, 4f)
    state.lp1Z1 = (2f * b0L * ho - a1L * lowBand + state.lp1Z2).coerceIn(-4f, 4f)
    state.lp1Z2 = (b0L * ho - a2L * lowBand).coerceIn(-4f, 4f)
    val upRaw = (nL * ho + state.hp1Z1).coerceIn(-4f, 4f)
    state.hp1Z1 = (-2f * nL * ho - a1L * upRaw + state.hp1Z2).coerceIn(-4f, 4f)
    state.hp1Z2 = (nL * ho - a2L * upRaw).coerceIn(-4f, 4f)
    val upper = -upRaw

    val b0H = state.b0H; val nH = state.nH; val a1H = state.a1H; val a2H = state.a2H
    val midBand = (b0H * upper + state.lp2Z1).coerceIn(-4f, 4f)
    state.lp2Z1 = (2f * b0H * upper - a1H * midBand + state.lp2Z2).coerceIn(-4f, 4f)
    state.lp2Z2 = (b0H * upper - a2H * midBand).coerceIn(-4f, 4f)
    val hiRaw = (nH * upper + state.hp2Z1).coerceIn(-4f, 4f)
    state.hp2Z1 = (-2f * nH * upper - a1H * hiRaw + state.hp2Z2).coerceIn(-4f, 4f)
    state.hp2Z2 = (nH * upper - a2H * hiRaw).coerceIn(-4f, 4f)
    val highBand = -hiRaw

    val atk = state.atk; val rel = state.rel
    val absL = abs(lowBand); val absM = abs(midBand); val absH = abs(highBand)
    state.envLow += (absL - state.envLow) * (if (absL > state.envLow) atk else rel)
    state.envMid += (absM - state.envMid) * (if (absM > state.envMid) atk else rel)
    state.envHigh += (absH - state.envHigh) * (if (absH > state.envHigh) atk else rel)

    val thL = 0.26f - amt * 0.11f; val rL = 1f + amt * 7f
    val gL = if (state.envLow > thL) ((thL + (state.envLow - thL) / rL) / state.envLow.coerceAtLeast(1e-5f)).coerceIn(0.08f, 1f) else 1f
    state.lastLowGain = gL
    val yL = 0.24f * fastTanh((lowBand * gL) * (1f / 0.24f))

    val thM = 0.36f - amt * 0.10f; val rM = 1f + amt * 4f
    val gM = if (state.envMid > thM) ((thM + (state.envMid - thM) / rM) / state.envMid.coerceAtLeast(1e-5f)).coerceIn(0.08f, 1f) else 1f
    state.lastMidGain = gM
    val yM = 0.44f * fastTanh((midBand * gM) * (1f / 0.44f))

    val thH = 0.24f - amt * 0.07f; val rH = 1f + amt * 5f
    val gH = if (state.envHigh > thH) ((thH + (state.envHigh - thH) / rH) / state.envHigh.coerceAtLeast(1e-5f)).coerceIn(0.08f, 1f) else 1f
    state.lastHighGain = gH
    val yH = 0.28f * fastTanh((highBand * gH) * (1f / 0.28f))

    return yL + yM + yH
}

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
        drumVelocitiesIn = bankVelocities[b],
        swingPercentIn = swingPercent,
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
        songLengthBars = prefs.getInt("retained_song_bars", 4).coerceIn(4, MAX_SONG_BANKS * NUM_PAGES)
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
        SenviaInstrumentPackManager.restoreLastActivePackIfPresent(appCtx)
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
    val pageStart = (targetStep / STEPS_PER_PAGE) * STEPS_PER_PAGE
    for (prev in (targetStep - 1) downTo pageStart) {
        if (synthLayerNotes[l][prev] >= 12) {
            val maxAllowed = targetStep - prev
            if (synthLayerStepGates[l][prev] > maxAllowed) {
                synthLayerStepGates[l][prev] = maxAllowed.coerceAtLeast(1)
            }
            break
        }
    }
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
        drumVelocitiesIn = patternVelocity,
        swingPercentIn = swingPercent,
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
    val base = baseMidiNoteForOctave()
    val root = if (mode.walksCircleOfFifths) {
        if (arpStepCounter > 0 && arpStepCounter % STEPS_PER_PAGE == 0) {
            arpFifthsIndex = (arpFifthsIndex + 1) % CIRCLE_OF_FIFTHS.size
        } else if (arpStepCounter == 0) {
            arpFifthsIndex = ((globalStep / STEPS_PER_PAGE) + arpFifthsOffset).mod(CIRCLE_OF_FIFTHS.size)
        }
        if (avScaleLockEnabled && avScaleIntervals.isNotEmpty() && avScaleIntervals.size < 12) {
            base + avRootKeySemitone + CIRCLE_OF_FIFTHS[arpFifthsIndex]
        } else {
            base + CIRCLE_OF_FIFTHS[arpFifthsIndex]
        }
    } else {
        base + avRootKeySemitone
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
    val avActive = avGenerativeArpPlaying || SenviaAvCymaticInstrumentEngine.isDroneOrTouchActive()
    val active = seqPlaying || avActive || padGate || keyboardGate
    val pageLabel = if (chainAll4Pages) "${songLengthBars.coerceAtLeast(4)}B" else "P${activePage + 1}•16ST"
    val gmPrefix = if (seqPlaying && SenviaGmWavetableSequencer.isActivelyDrivingAudio()) "🎻 GM • " else ""
    val status = when {
        seqPlaying && avActive -> "$gmPrefix+🌀AV • ${activeInstrument.shortTitle} • $loadedPatternName ($pageLabel • $bpm BPM)"
        seqPlaying -> "$gmPrefix${activeInstrument.shortTitle} • $loadedPatternName ($pageLabel • $bpm BPM)"
        avActive -> "🌀 AV (${SenviaAvCymaticInstrumentEngine.playMode.shortLabel}) • ${SenviaAvCymaticInstrumentEngine.voicePreset.shortTitle} ($bpm BPM)"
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

internal fun EngineEarMidiEngine.sendMidi(statusByte: Int, data1: Int, data2: Int) {
    val p = midiPort ?: return
    synchronized(midiIoLock) {
        midiBuf[0] = statusByte.toByte()
        midiBuf[1] = (data1 and 0x7F).toByte()
        midiBuf[2] = (data2 and 0x7F).toByte()
        runCatching { p.send(midiBuf, 0, 3) }
    }
}

internal class SynthVoiceDspState {
    var osc1 = 0.0
    var osc2 = 0.0
    var osc3 = 0.0
    var subP = 0.0
    var modP1 = 0.0
    var modP2 = 0.0
    var modP3 = 0.0
    var chOsc1 = 0.0
    var chOsc2 = 0.0
    var chOsc3 = 0.0
    var chOsc4 = 0.0
    var ampEnv = 0f
    var percDecayEnv = 0f
    var modSmoothEnv = 0f
    var filtEnv = 0f
    var pitchEnv = 0f
    var declickGain = 1f
    var hpPocketState = 0f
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
    var sf2Zone: Sf2SampleZone? = null
    var sf2Note = -1
    var sf2Prog = -1
    var samplePos = 0.0
    var sampleInc = 1.0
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

internal fun EngineEarMidiEngine.primeVoiceWaveguide(
    st: SynthVoiceDspState,
    hz: Double,
    fx: Float,
    inst: InstrumentPreset = InstrumentPreset.PLUCK_HARP,
) {
    st.percDecayEnv = 1.0f
    st.filtEnv = 1.0f
    st.pitchEnv = 1.0f
    st.declickGain = 0.15f
    if (inst != InstrumentPreset.PLUCK_HARP && inst != InstrumentPreset.ELECTRIC_GUITAR) {
        return
    }
    val exactPeriod = (SAMPLE_RATE / hz.coerceAtLeast(32.0))
    val intPeriod = exactPeriod.toInt().coerceIn(16, st.ksMax - 4)
    st.ksLen = intPeriod
    st.ksFracDelay = (exactPeriod - intPeriod).toFloat().coerceIn(0f, 0.99f)
    st.ksApPrev = 0f
    st.ksLen2 = (SAMPLE_RATE / (hz * 1.0032).coerceAtLeast(32.0)).toInt().coerceIn(16, st.ksMax - 4)
    val bright = 0.42f + fx * 0.58f
    val pickComb = (st.ksLen * (0.14f + (1f - fx) * 0.18f)).toInt().coerceAtLeast(2)
    val blendOld = st.ampEnv > 0.05f
    var prevEx = 0f
    for (k in 0 until maxOf(st.ksLen, st.ksLen2)) {
        val r = (((k * 1103515245 + 12345) ushr 16) and 0x7FFF) / 16384f - 1f
        prevEx += bright * (r - prevEx)
        val comb = if (k >= pickComb && k - pickComb < st.ksLen) prevEx - st.ksBuf[k - pickComb] * 0.45f else prevEx
        val fresh = comb.coerceIn(-1.1f, 1.1f) * 0.85f
        if (k < st.ksLen) {
            st.ksBuf[k] = if (blendOld) (st.ksBuf[k] * 0.25f + fresh * 0.75f) else fresh
        }
        if (k < st.ksLen2) {
            val fresh2 = (-comb).coerceIn(-1.1f, 1.1f) * 0.82f
            st.ksBuf2[k] = if (blendOld) (st.ksBuf2[k] * 0.25f + fresh2 * 0.75f) else fresh2
        }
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
    st.modSmoothEnv += (st.percDecayEnv - st.modSmoothEnv) * 0.045f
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
    // Early-out BEFORE any frequency/phase math when voice is silent!
    if (activeLevel <= 0.0004f) return 0f

    st.declickGain += (1.0f - st.declickGain) * 0.045f
    if (SenviaInstrumentPackManager.hasActiveSamplePack()) {
        val sampled = SenviaInstrumentPackManager.renderSampledInstrumentVoice(
            st = st, inst = inst, voicing = voicing, midiNote = midiNote,
            ampEnv = st.ampEnv, declickGain = st.declickGain, outSampleRate = SAMPLE_RATE,
        )
        if (sampled != null) return sampled
    }

    val mClamped = midiNote.coerceIn(12, 108)
    val baseHz = MIDI_HZ_128[mClamped]
    val detuneSpread = if (inst == InstrumentPreset.REESE_BASS) (0.006 + fx * 0.016) else (0.004 + fx * 0.008)
    val inc1 = baseHz / SAMPLE_RATE
    val inc2 = (baseHz * (1.0 + detuneSpread)) / SAMPLE_RATE
    val inc3 = (baseHz * (1.0 - detuneSpread * 0.92)) / SAMPLE_RATE
    val incSub = (baseHz * 0.5) / SAMPLE_RATE

    st.osc1 += inc1; if (st.osc1 >= 1.0) st.osc1 -= 1.0
    st.osc2 += inc2; if (st.osc2 >= 1.0) st.osc2 -= 1.0
    st.osc3 += inc3; if (st.osc3 >= 1.0) st.osc3 -= 1.0
    st.subP += incSub; if (st.subP >= 1.0) st.subP -= 1.0
    val mEnv = st.modSmoothEnv

    val rawPrimary = when (inst) {
        InstrumentPreset.VOX_FORMANT -> {
            val glot = blepSaw(st.osc1, inc1) * 0.46f + blepSaw(st.osc2, inc2) * 0.44f + blepPulse(st.subP, incSub, 0.5) * 0.22f + noise * 0.02f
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
            st.modP1 += (baseHz * 4.004) / SAMPLE_RATE; if (st.modP1 >= 1.0) st.modP1 -= 1.0
            val pEnv = st.ampEnv * (0.34f + 0.66f * mEnv)
            val d2 = mEnv * mEnv
            val w1 = fastSin2Pi(st.osc1) * 0.62f
            val w2 = fastSin2Pi(st.osc2 * 2.0) * (0.38f + fx * 0.22f) * mEnv
            val w3 = fastSin2Pi(st.osc3 * 3.0) * (0.20f + fx * 0.18f) * d2
            val w4 = if (baseHz * 4.004 < 18500.0) fastSin2Pi(st.modP1) * (0.11f + fx * 0.12f) * d2 * mEnv else 0f
            val hammer = noise * (st.filtEnv * st.filtEnv * st.filtEnv) * 0.05f
            val rawPiano = w1 + w2 + w3 + w4 + hammer
            st.bodyLp += 0.26f * (rawPiano - st.bodyLp)
            (rawPiano * 0.72f + st.bodyLp * 0.34f) * pEnv * 0.74f
        }
        InstrumentPreset.TINE_EPIANO -> {
            val nyqScale = (1.0f - (baseHz.toFloat() / 6400f)).coerceIn(0.18f, 1.0f)
            val tineIdx = (0.75f + fx * 2.85f) * nyqScale * (mEnv * mEnv)
            val tineMod = fastSin2Pi(st.osc1 * 7.0) * tineIdx
            val bodyMod = fastSin2Pi(st.osc2 * 2.0) * (0.38f + fy * 0.46f) * mEnv
            val carrier = fastSin2Pi(st.osc1 + (bodyMod + tineMod * 0.32f) * (1.0 / (2.0 * PI)))
            val chorus = fastSin2Pi(st.osc3 + bodyMod * (0.6 / (2.0 * PI))) * 0.24f
            (carrier * 0.82f + chorus) * st.ampEnv * (0.44f + 0.56f * mEnv) * 0.74f
        }
        InstrumentPreset.ACID_303 -> {
            val saw = blepSaw(st.osc1, inc1)
            val sq = blepPulse(st.osc1, inc1, 0.5) * 0.88f
            val raw = saw * (1f - fy * 0.5f) + sq * (fy * 0.5f)
            val cutHz = (140f + fx * 1900f + st.filtEnv * (750f + fx * 2500f)).coerceIn(90f, 7600f)
            val f = (2.0f * fastSin2Pi(cutHz / (2.0 * SAMPLE_RATE))).coerceIn(0.02f, 0.86f)
            val q = (0.36f - fy * 0.28f).coerceAtLeast(0.06f)
            val hp = raw - st.acidLp - q * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.5f, 2.5f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.5f, 2.5f)
            fastTanh(st.acidLp * 1.18f) * st.ampEnv * 0.74f
        }
        InstrumentPreset.WARM_PAD -> {
            val s1 = blepSaw(st.osc1, inc1)
            val s2 = blepSaw(st.osc2, inc2)
            val s3 = blepSaw(st.osc3, inc3)
            val sub = fastSin2Pi(st.subP) * 0.34f
            val mix = (s1 + s2 + s3) * 0.27f + sub
            val g = (PI * (380f + fy * 3100f) / SAMPLE_RATE).toFloat().coerceIn(0.015f, 0.52f)
            val fb = fastTanh(mix - 0.35f * st.lad4)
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
            val ksEnv = (st.ampEnv * 0.35f + mEnv * 0.65f) * (if (gateOn) 1f else st.ampEnv.coerceIn(0f, 1f))
            readKsAllPass(st, rawOut) * ksEnv * 0.72f
        }
        InstrumentPreset.DRAWBAR_ORGAN -> {
            st.modP1 += (baseHz * 1.4983) / SAMPLE_RATE; if (st.modP1 >= 1.0) st.modP1 -= 1.0
            val d16 = fastSin2Pi(st.subP) * 0.34f
            val d8 = fastSin2Pi(st.osc1) * 0.42f
            val d5 = if (baseHz * 1.4983 < 18500.0) fastSin2Pi(st.modP1) * (0.18f + fx * 0.22f) else 0f
            val d4 = if (baseHz * 2.0 < 18500.0) fastSin2Pi(st.osc2 * 2.0) * (0.20f + fy * 0.26f) else 0f
            val d2 = if (baseHz * 4.0 < 18500.0) fastSin2Pi(st.osc1 * 4.0) * (fx * 0.22f) else 0f
            (d16 + d8 + d5 + d4 + d2) * st.ampEnv * 0.58f
        }
        InstrumentPreset.BRASS_LEAD -> {
            val s1 = blepSaw(st.osc1, inc1)
            val s2 = blepSaw(st.osc2, inc2)
            val swell = (1.0f - st.filtEnv * 0.45f).coerceIn(0.2f, 1.0f)
            val f = (2.0f * fastSin2Pi((340f + swell * (900f + fx * 2600f)) / (2.0 * SAMPLE_RATE))).coerceIn(0.03f, 0.84f)
            val hp = (s1 + s2) * 0.45f - st.acidLp - 0.22f * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.2f, 2.2f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.2f, 2.2f)
            st.acidLp * st.ampEnv * 0.72f
        }
        InstrumentPreset.CRYSTAL_BELL -> {
            val ratio = 3.51 + fx * 0.04
            st.modP1 += (baseHz * ratio) / SAMPLE_RATE; if (st.modP1 >= 1.0) st.modP1 -= 1.0
            val mod = fastSin2Pi(st.modP1) * (1.8f * mEnv + 0.25f) * (1.0 / (2.0 * PI))
            val car = fastSin2Pi(st.osc1 + mod)
            val subChime = fastSin2Pi(st.osc2 * 2.0) * 0.25f * mEnv
            (car * 0.65f + subChime) * maxOf(st.ampEnv * mEnv, mEnv * 0.7f) * 0.68f
        }
        InstrumentPreset.CHIP_PULSE -> {
            val duty = (0.125 + fx * 0.375).coerceIn(0.125, 0.5)
            val pulse = blepPulse(st.osc1, inc1, duty) * 0.56f
            val triSub = (if (st.subP < 0.5) (st.subP * 4.0 - 1.0) else (3.0 - st.subP * 4.0)).toFloat() * (0.25f + fy * 0.40f)
            (pulse + triSub) * st.ampEnv * 0.62f
        }
        InstrumentPreset.KOSHI_BELL -> {
            st.modP1 += (baseHz * 2.756) / SAMPLE_RATE; if (st.modP1 >= 1.0) st.modP1 -= 1.0
            val h1 = fastSin2Pi(st.osc1)
            val h2 = if (baseHz * 2.0 < 18500.0) fastSin2Pi(st.osc1 * 2.0) * (0.38f + fx * 0.25f) else 0f
            val h3 = if (baseHz * 2.756 < 18500.0) fastSin2Pi(st.modP1) * (0.22f + fy * 0.20f) else 0f
            val h4 = if (baseHz * 3.0 < 18500.0) fastSin2Pi(st.osc2 * 3.0) * 0.14f else 0f
            (h1 + h2 + h3 + h4) * maxOf(st.ampEnv, mEnv * 0.85f) * 0.58f
        }
        InstrumentPreset.JUNGLE_MARIMBA -> {
            st.modP1 += (baseHz * 3.98) / SAMPLE_RATE; if (st.modP1 >= 1.0) st.modP1 -= 1.0
            st.modP2 += (baseHz * 1.5) / SAMPLE_RATE; if (st.modP2 >= 1.0) st.modP2 -= 1.0
            val fundamental = fastSin2Pi(st.osc1)
            val fourth = if (baseHz * 3.98 < 18500.0) fastSin2Pi(st.modP1) * (0.32f * mEnv) else 0f
            val woodClick = fastSin2Pi(st.modP2) * (0.18f + fx * 0.22f)
            (fundamental * 0.72f + fourth + woodClick) * maxOf(st.ampEnv * mEnv, mEnv * 0.75f) * 0.74f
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
            st.ksIdx = next1; st.ksIdx2 = next2
            val vibMod = fastSin2Pi(st.gtrVibPhase) * (0.008f * fy)
            val pickupBody = fastSin2Pi(st.osc1 + vibMod) * 0.24f * st.ampEnv +
                fastSin2Pi(st.osc2 * 2.0 - vibMod * 2.0) * (0.14f + fx * 0.18f) * st.ampEnv
            val rawString = (s1 * 0.58f + s2 * 0.48f) + pickupBody + noise * (st.filtEnv * st.filtEnv * st.filtEnv * st.filtEnv) * 0.10f
            val preGain = 1.6f + fx * 6.5f
            val tubeOut = fastTanh((rawString * preGain + 0.08f * fx).coerceIn(-3.0f, 3.0f))
            val fCab = (2.0f * fastSin2Pi((2150f + fx * 1650f) / (2.0 * SAMPLE_RATE))).coerceIn(0.08f, 0.78f)
            val hpCab = tubeOut - st.gtrCabLp - 0.34f * st.gtrCabBp
            st.gtrCabBp = (st.gtrCabBp + fCab * hpCab).coerceIn(-2.4f, 2.4f)
            st.gtrCabLp = (st.gtrCabLp + fCab * st.gtrCabBp).coerceIn(-2.4f, 2.4f)
            (st.gtrCabLp * 0.82f + st.gtrCabBp * 0.28f) * maxOf(st.ampEnv, mEnv * 0.85f) * 0.78f
        }
        InstrumentPreset.DEEP_SUB_BASS -> {
            val pBump = fastSin2Pi(st.osc1)
            val warm2nd = fastSin2Pi(st.osc1 * 2.0) * (0.12f + fx * 0.22f) * (0.45f + 0.55f * mEnv)
            val subBody = fastSin2Pi(st.subP) * 0.11f
            val raw = pBump * 0.78f + warm2nd + subBody
            val sat = fastTanh(raw * (1.0f + fx * 0.65f))
            val fSub = (2.0f * fastSin2Pi((160f + fx * 380f + st.filtEnv * 320f) / (2.0 * SAMPLE_RATE))).coerceIn(0.015f, 0.34f)
            st.acidLp += fSub * (sat - st.acidLp)
            st.acidLp * st.ampEnv * (0.58f + 0.42f * mEnv) * 0.88f
        }
        InstrumentPreset.REESE_BASS -> {
            val s1 = blepSaw(st.osc1, inc1); val s2 = blepSaw(st.osc2, inc2); val s3 = blepSaw(st.osc3, inc3)
            val sub = fastSin2Pi(st.subP) * 0.21f
            val mix = (s1 + s2 + s3) * 0.30f + sub
            val cutHz = (130f + fx * 1550f + st.filtEnv * 850f).coerceIn(85f, 5200f)
            val f = (2.0f * fastSin2Pi(cutHz / (2.0 * SAMPLE_RATE))).coerceIn(0.018f, 0.72f)
            val q = (0.44f - fy * 0.28f).coerceIn(0.10f, 0.52f)
            val hp = mix - st.acidLp - q * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.2f, 2.2f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.2f, 2.2f)
            fastTanh(st.acidLp * 1.25f) * st.ampEnv * 0.82f
        }
        InstrumentPreset.FM_ORGAN_BASS -> {
            val modIdx = (0.85f + fx * 2.8f) * (mEnv * mEnv * mEnv) + 0.16f
            val mod2 = fastSin2Pi(st.osc1 * 2.0) * modIdx * (1.0 / (2.0 * PI))
            val car = fastSin2Pi(st.osc1 + mod2)
            val overtone = fastSin2Pi(st.osc2 * 3.0) * (0.18f + fx * 0.24f) * (mEnv * mEnv)
            val subFund = fastSin2Pi(st.subP) * 0.14f
            (car * 0.72f + overtone + subFund) * st.ampEnv * (0.28f + 0.72f * mEnv) * 0.84f
        }
        InstrumentPreset.MOOG_LADDER_BASS -> {
            val saw = blepSaw(st.osc1, inc1)
            val pulse2 = blepPulse(st.osc2, inc2, 0.34 + fx * 0.18) * 0.72f
            val subSq = fastSin2Pi(st.subP) * 0.22f
            val src = (saw * 0.55f + pulse2 * 0.38f + subSq)
            val cutHz = (110f + fx * 1150f + (st.filtEnv * st.filtEnv) * (580f + fx * 1950f)).coerceIn(75f, 4800f)
            val g = (PI * cutHz / SAMPLE_RATE).toFloat().coerceIn(0.015f, 0.58f)
            val kRes = (0.4f + fy * 2.6f).coerceIn(0.2f, 3.0f)
            val fb = fastTanh(src - kRes * st.lad4)
            st.lad1 += g * (fb - st.lad1); st.lad2 += g * (st.lad1 - st.lad2)
            st.lad3 += g * (st.lad2 - st.lad3); st.lad4 += g * (st.lad3 - st.lad4)
            (st.lad4 * 1.08f + subSq * 0.11f) * st.ampEnv * 0.86f
        }
        InstrumentPreset.PLUCK_HOUSE_BASS -> {
            val saw1 = blepSaw(st.osc1, inc1); val saw2 = blepSaw(st.osc2, inc2)
            val triSub = (if (st.subP < 0.5) (st.subP * 4.0 - 1.0) else (3.0 - st.subP * 4.0)).toFloat() * 0.22f
            val raw = (saw1 + saw2) * 0.36f + triSub
            val snapCut = (120f + (st.filtEnv * st.filtEnv) * (950f + fx * 2600f)).coerceIn(90f, 5600f)
            val f = (2.0f * fastSin2Pi(snapCut / (2.0 * SAMPLE_RATE))).coerceIn(0.016f, 0.68f)
            val q = (0.38f - fy * 0.20f).coerceIn(0.12f, 0.50f)
            val hp = raw - st.acidLp - q * st.acidBp
            st.acidBp = (st.acidBp + f * hp).coerceIn(-2.2f, 2.2f)
            st.acidLp = (st.acidLp + f * st.acidBp).coerceIn(-2.2f, 2.2f)
            st.acidLp * st.ampEnv * (0.35f + 0.65f * mEnv) * 0.86f
        }
    }
    // Universal de-click gain across ALL 18 presets eliminates rapid/legato re-trigger pops.
    val primarySig = rawPrimary * st.declickGain

    if (voicing == SynthChordVoicing.MONO || voicing.intervals.size <= 1) {
        return primarySig
    }

    var chordSum = 0f
    val ivs = voicing.intervals
    val chCount = minOf(3, ivs.size - 1)
    for (cIdx in 0 until chCount) {
        val semiIdx = (ivs[cIdx + 1] + 24).coerceIn(0, 48)
        val cInc = (baseHz * SEMI_RATIO_49[semiIdx]) / SAMPLE_RATE
        val ph = when (cIdx) {
            0 -> { st.chOsc1 += cInc; if (st.chOsc1 >= 1.0) st.chOsc1 -= 1.0; st.chOsc1 }
            1 -> { st.chOsc2 += cInc; if (st.chOsc2 >= 1.0) st.chOsc2 -= 1.0; st.chOsc2 }
            else -> { st.chOsc3 += cInc; if (st.chOsc3 >= 1.0) st.chOsc3 -= 1.0; st.chOsc3 }
        }
        val wave = when (inst) {
            InstrumentPreset.TINE_EPIANO -> {
                val m = fastSin2Pi(ph * 2.0) * (0.4f + fy * 0.4f) * mEnv * (1.0 / (2.0 * PI))
                fastSin2Pi(ph + m) * (0.44f + 0.56f * mEnv)
            }
            InstrumentPreset.WARM_PAD -> blepSaw(ph, cInc) * 0.55f + fastSin2Pi(ph) * 0.45f
            InstrumentPreset.DRAWBAR_ORGAN -> fastSin2Pi(ph) * 0.65f + fastSin2Pi(ph * 2.0) * 0.25f
            else -> fastSin2Pi(ph) * 0.72f + blepSaw(ph, cInc) * 0.22f
        }
        chordSum += wave * st.ampEnv * st.declickGain * 0.34f
    }
    val chCut = (780f + fx * 2900f + fy * 1400f).coerceIn(420f, 6400f)
    val chF = (2.0f * fastSin2Pi(chCut / (2.0 * SAMPLE_RATE))).coerceIn(0.03f, 0.72f)
    val chHp = chordSum - st.chSvfLp - 0.55f * st.chSvfBp
    st.chSvfBp = (st.chSvfBp + chF * chHp).coerceIn(-2.2f, 2.2f)
    st.chSvfLp = (st.chSvfLp + chF * st.chSvfBp).coerceIn(-2.2f, 2.2f)
    return (primarySig * 0.72f + st.chSvfLp)
}

internal class DrumSynthState {
    var hatOsc1 = 0.0; var hatOsc2 = 0.0; var hatOsc3 = 0.0
    var kickP = 0.0; var kickP2 = 0.0
    var snP1 = 0.0; var snP2 = 0.0
    var hatBp = 0f; var hatLp = 0f
    var rimP1 = 0.0; var rimP2 = 0.0
    var tomP = 0.0; var tomP2 = 0.0
    var percP = 0.0; var percP2 = 0.0
    val smoothEnv = FloatArray(8)
    fun reset() {
        hatBp = 0f; hatLp = 0f
        smoothEnv.fill(0f)
    }
}

internal class SchroederReverbState {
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
    var outL = 0f; var outR = 0f
    fun reset() {
        for (c in 0 until 4) {
            combBufL[c].fill(0f); combBufR[c].fill(0f)
            combLpL[c] = 0f; combLpR[c] = 0f
            combIdxL[c] = 0; combIdxR[c] = 0
        }
        revApBufL.fill(0f); revApBufR.fill(0f)
        revApIdxL = 0; revApIdxR = 0
        outL = 0f; outR = 0f
    }
}

internal fun renderDrumKitSample(
    st: DrumSynthState,
    kit: DrumKitPreset,
    drumEnv: FloatArray,
    drumPitchEnv: FloatArray,
    drumVel: FloatArray,
    noise: Float,
    sampleRate: Int,
): Float {
    val invSr = 1.0 / sampleRate
    st.hatOsc1 += (318.0 * 2.13) * invSr; if (st.hatOsc1 >= 1.0) st.hatOsc1 -= 1.0
    st.hatOsc2 += (543.0 * 1.93) * invSr; if (st.hatOsc2 >= 1.0) st.hatOsc2 -= 1.0
    st.hatOsc3 += (812.0 * 2.71) * invSr; if (st.hatOsc3 >= 1.0) st.hatOsc3 -= 1.0
    val metalSq = (if (st.hatOsc1 < 0.5) 0.35f else -0.35f) +
        (if (st.hatOsc2 < 0.5) 0.33f else -0.33f) +
        (if (st.hatOsc3 < 0.5) 0.32f else -0.32f)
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
    val hatHp = rawHatSrc - st.hatLp - 0.28f * st.hatBp
    st.hatBp = (st.hatBp + hCut * hatHp).coerceIn(-2.0f, 2.0f)
    st.hatLp = (st.hatLp + hCut * st.hatBp).coerceIn(-2.0f, 2.0f)

    for (dv in 0 until 8) {
        val tgt = drumEnv[dv]
        st.smoothEnv[dv] += (tgt - st.smoothEnv[dv]) * (if (tgt > st.smoothEnv[dv]) 0.12f else 0.035f)
    }

    var dSum = 0f
    // Voice 0: KICK
    if (drumEnv[0] > 0.001f || st.smoothEnv[0] > 0.001f) {
        when (kit) {
            DrumKitPreset.KIT_808 -> {
                st.kickP += (40.5 + 115.0 * drumPitchEnv[0] * drumPitchEnv[0]) * invSr; if (st.kickP >= 1.0) st.kickP -= 1.0
                val subSin = fastSin2Pi(st.kickP)
                val warm2nd = fastSin2Pi(st.kickP * 2.0) * 0.16f * drumPitchEnv[0]
                dSum += (subSin + warm2nd) * st.smoothEnv[0] * drumVel[0] * 0.92f
                drumEnv[0] *= 0.99952f; drumPitchEnv[0] *= 0.9925f
            }
            DrumKitPreset.KIT_909 -> {
                st.kickP += (55.0 + 245.0 * drumPitchEnv[0]) * invSr; if (st.kickP >= 1.0) st.kickP -= 1.0
                val punch = fastSin2Pi(st.kickP) * 1.08f
                val beaterClick = noise * (drumPitchEnv[0] * drumPitchEnv[0] * drumPitchEnv[0]) * 0.35f
                dSum += (punch.coerceIn(-0.95f, 0.95f) + beaterClick) * st.smoothEnv[0] * drumVel[0] * 0.90f
                drumEnv[0] *= 0.99875f; drumPitchEnv[0] *= 0.9885f
            }
            DrumKitPreset.KIT_STUDIO -> {
                val kFreq = 61.0 + 92.0 * drumPitchEnv[0]
                st.kickP += kFreq * invSr; if (st.kickP >= 1.0) st.kickP -= 1.0
                st.kickP2 += (kFreq * 1.58) * invSr; if (st.kickP2 >= 1.0) st.kickP2 -= 1.0
                val shell = fastSin2Pi(st.kickP) * 0.82f + fastSin2Pi(st.kickP2) * 0.24f * drumPitchEnv[0]
                val feltThump = (st.hatLp * 0.40f) * (drumPitchEnv[0] * drumPitchEnv[0])
                dSum += (shell + feltThump) * st.smoothEnv[0] * drumVel[0] * 0.88f
                drumEnv[0] *= 0.99825f; drumPitchEnv[0] *= 0.9910f
            }
            DrumKitPreset.KIT_CHIP -> {
                st.kickP += (68.0 + 290.0 * drumPitchEnv[0]) * invSr; if (st.kickP >= 1.0) st.kickP -= 1.0
                val tri = (if (st.kickP < 0.5) (st.kickP * 4.0 - 1.0) else (3.0 - st.kickP * 4.0)).toFloat()
                val q4bit = (tri * 6f).roundToInt() / 6f
                dSum += q4bit * st.smoothEnv[0] * drumVel[0] * 0.84f
                drumEnv[0] *= 0.99770f; drumPitchEnv[0] *= 0.9860f
            }
        }
    }
    // Voice 1: SNARE
    if (drumEnv[1] > 0.001f || st.smoothEnv[1] > 0.001f) {
        when (kit) {
            DrumKitPreset.KIT_808 -> {
                st.snP1 += (178.0 + 65.0 * drumPitchEnv[1]) * invSr; if (st.snP1 >= 1.0) st.snP1 -= 1.0
                val body = fastSin2Pi(st.snP1) * drumPitchEnv[1] * 0.58f
                dSum += (hatHp * 0.62f + body) * st.smoothEnv[1] * drumVel[1] * 0.80f
                drumEnv[1] *= 0.99825f; drumPitchEnv[1] *= 0.9940f
            }
            DrumKitPreset.KIT_909 -> {
                st.snP1 += (195.0 + 95.0 * drumPitchEnv[1]) * invSr; if (st.snP1 >= 1.0) st.snP1 -= 1.0
                st.snP2 += (332.0 + 110.0 * drumPitchEnv[1]) * invSr; if (st.snP2 >= 1.0) st.snP2 -= 1.0
                val dualBody = (fastSin2Pi(st.snP1) * 0.45f + fastSin2Pi(st.snP2) * 0.32f) * drumPitchEnv[1]
                dSum += (noise * 0.72f + dualBody) * st.smoothEnv[1] * drumVel[1] * 0.82f
                drumEnv[1] *= 0.99800f; drumPitchEnv[1] *= 0.9920f
            }
            DrumKitPreset.KIT_STUDIO -> {
                st.snP1 += (186.0 + 42.0 * drumPitchEnv[1]) * invSr; if (st.snP1 >= 1.0) st.snP1 -= 1.0
                st.snP2 += 284.0 * invSr; if (st.snP2 >= 1.0) st.snP2 -= 1.0
                val mapleShell = (fastSin2Pi(st.snP1) * 0.52f + fastSin2Pi(st.snP2) * 0.26f) * drumPitchEnv[1]
                val wireSnap = (st.hatBp * 0.65f + hatHp * 0.55f)
                dSum += (mapleShell + wireSnap) * st.smoothEnv[1] * drumVel[1] * 0.84f
                drumEnv[1] *= 0.99775f; drumPitchEnv[1] *= 0.9935f
            }
            DrumKitPreset.KIT_CHIP -> {
                val crushedNoise = ((noise * 4f).roundToInt() / 4f)
                dSum += crushedNoise * st.smoothEnv[1] * drumVel[1] * 0.74f
                drumEnv[1] *= 0.99720f; drumPitchEnv[1] *= 0.9900f
            }
        }
    }
    // Voice 2: CLOSED HI-HAT
    if (drumEnv[2] > 0.001f || st.smoothEnv[2] > 0.001f) {
        val chDecay = when (kit) {
            DrumKitPreset.KIT_808 -> 0.9936f
            DrumKitPreset.KIT_909 -> 0.9950f
            DrumKitPreset.KIT_STUDIO -> 0.9944f
            DrumKitPreset.KIT_CHIP -> 0.9922f
        }
        dSum += hatHp * 0.60f * st.smoothEnv[2] * drumVel[2]
        drumEnv[2] *= chDecay
    }
    // Voice 3: OPEN HI-HAT / RIDE CYMBAL
    if (drumEnv[3] > 0.001f || st.smoothEnv[3] > 0.001f) {
        val ohDecay = when (kit) {
            DrumKitPreset.KIT_808 -> 0.99895f
            DrumKitPreset.KIT_909 -> 0.99925f
            DrumKitPreset.KIT_STUDIO -> 0.99935f
            DrumKitPreset.KIT_CHIP -> 0.99830f
        }
        val cymSig = if (kit == DrumKitPreset.KIT_STUDIO) (hatHp * 0.50f + st.hatBp * 0.32f) else (hatHp * 0.55f)
        dSum += cymSig * st.smoothEnv[3] * drumVel[3]
        drumEnv[3] *= ohDecay
    }
    // Voice 4: MULTI-BURST HANDCLAP (smoothed burst envelope eliminates square chop)
    if (drumEnv[4] > 0.001f || st.smoothEnv[4] > 0.001f) {
        val burstGate = if (drumEnv[4] > 0.74f) {
            0.65f + 0.45f * fastSin2Pi((1.0 - drumEnv[4]) * 24.0)
        } else 0.72f
        val clapSrc = if (kit == DrumKitPreset.KIT_STUDIO) st.hatBp * 0.95f else (st.hatBp * 0.65f + noise * 0.45f)
        dSum += clapSrc * burstGate * st.smoothEnv[4] * drumVel[4] * 0.72f
        drumEnv[4] *= (if (kit == DrumKitPreset.KIT_909) 0.9987f else 0.9983f)
    }
    // Voice 5: RIMSHOT / WOOD CROSS-STICK (true continuous phase accumulators — zero 413 kHz aliasing!)
    if (drumEnv[5] > 0.001f || st.smoothEnv[5] > 0.001f) {
        val rimSig = when (kit) {
            DrumKitPreset.KIT_808 -> {
                st.rimP1 += 1680.0 * invSr; if (st.rimP1 >= 1.0) st.rimP1 -= 1.0
                fastSin2Pi(st.rimP1) * 0.55f
            }
            DrumKitPreset.KIT_909 -> {
                st.rimP1 += 940.0 * invSr; if (st.rimP1 >= 1.0) st.rimP1 -= 1.0
                (fastSin2Pi(st.rimP1) + st.hatBp * 0.35f) * 0.52f
            }
            DrumKitPreset.KIT_STUDIO -> {
                st.rimP1 += 520.0 * invSr; if (st.rimP1 >= 1.0) st.rimP1 -= 1.0
                st.rimP2 += 1180.0 * invSr; if (st.rimP2 >= 1.0) st.rimP2 -= 1.0
                (fastSin2Pi(st.rimP1) * 0.50f + fastSin2Pi(st.rimP2) * 0.38f) * 0.85f
            }
            DrumKitPreset.KIT_CHIP -> {
                st.rimP1 += 880.0 * invSr; if (st.rimP1 >= 1.0) st.rimP1 -= 1.0
                if (st.rimP1 < 0.5) 0.46f else -0.46f
            }
        }
        dSum += rimSig * st.smoothEnv[5] * drumVel[5]
        drumEnv[5] *= 0.9932f
    }
    // Voice 6: TUNED TOM
    if (drumEnv[6] > 0.001f || st.smoothEnv[6] > 0.001f) {
        val tBase = when (kit) {
            DrumKitPreset.KIT_808 -> 96.0
            DrumKitPreset.KIT_909 -> 114.0
            DrumKitPreset.KIT_STUDIO -> 104.0
            DrumKitPreset.KIT_CHIP -> 138.0
        }
        val tSweep = if (kit == DrumKitPreset.KIT_909) 98.0 else if (kit == DrumKitPreset.KIT_CHIP) 165.0 else 58.0
        val tFreq = tBase + tSweep * drumPitchEnv[6]
        st.tomP += tFreq * invSr; if (st.tomP >= 1.0) st.tomP -= 1.0
        val tomWave = when (kit) {
            DrumKitPreset.KIT_STUDIO -> {
                st.tomP2 += (tFreq * 1.52) * invSr; if (st.tomP2 >= 1.0) st.tomP2 -= 1.0
                fastSin2Pi(st.tomP) * 0.78f + fastSin2Pi(st.tomP2) * 0.26f * drumPitchEnv[6]
            }
            DrumKitPreset.KIT_CHIP -> {
                st.tomP2 += (tFreq * 2.82) * invSr; if (st.tomP2 >= 1.0) st.tomP2 -= 1.0
                fastSin2Pi(st.tomP + fastSin2Pi(st.tomP2) * (1.4 / (2.0 * PI)))
            }
            else -> fastSin2Pi(st.tomP)
        }
        dSum += tomWave * st.smoothEnv[6] * drumVel[6] * 0.80f
        drumEnv[6] *= (if (kit == DrumKitPreset.KIT_808) 0.9991f else 0.9987f); drumPitchEnv[6] *= 0.9958f
    }
    // Voice 7: WOOD BLOCK / PERC
    if (drumEnv[7] > 0.001f || st.smoothEnv[7] > 0.001f) {
        when (kit) {
            DrumKitPreset.KIT_808 -> {
                st.percP += (640.0 + 180.0 * drumPitchEnv[7]) * invSr; if (st.percP >= 1.0) st.percP -= 1.0
                st.percP2 += (940.0 + 240.0 * drumPitchEnv[7]) * invSr; if (st.percP2 >= 1.0) st.percP2 -= 1.0
                val cb = (if (st.percP < 0.5) 0.44f else -0.44f) + (if (st.percP2 < 0.5) 0.40f else -0.40f)
                dSum += cb * st.smoothEnv[7] * drumVel[7] * 0.52f
                drumEnv[7] *= 0.9968f; drumPitchEnv[7] *= 0.972f
            }
            DrumKitPreset.KIT_909 -> {
                val wbFreq = 860.0 + 380.0 * drumPitchEnv[7]
                st.percP += wbFreq * invSr; if (st.percP >= 1.0) st.percP -= 1.0
                st.percP2 += (wbFreq * 1.48) * invSr; if (st.percP2 >= 1.0) st.percP2 -= 1.0
                val body = fastSin2Pi(st.percP) * 0.72f + fastSin2Pi(st.percP2) * 0.32f
                dSum += (body + st.hatBp * 0.16f * drumPitchEnv[7]) * st.smoothEnv[7] * drumVel[7] * 0.72f
                drumEnv[7] *= 0.9962f; drumPitchEnv[7] *= 0.968f
            }
            DrumKitPreset.KIT_STUDIO -> {
                val wbFreq = 765.0 + 340.0 * drumPitchEnv[7]
                st.percP += wbFreq * invSr; if (st.percP >= 1.0) st.percP -= 1.0
                st.percP2 += (wbFreq * 1.47) * invSr; if (st.percP2 >= 1.0) st.percP2 -= 1.0
                val wood = fastSin2Pi(st.percP) * 0.78f + fastSin2Pi(st.percP2) * 0.30f
                val mallet = st.hatBp * 0.22f * drumPitchEnv[7]
                dSum += (wood + mallet) * st.smoothEnv[7] * drumVel[7] * 0.76f
                drumEnv[7] *= 0.9966f; drumPitchEnv[7] *= 0.966f
            }
            DrumKitPreset.KIT_CHIP -> {
                val coinHz = if (drumEnv[7] > 0.62f) 987.77 else 1318.51
                st.percP += coinHz * invSr; if (st.percP >= 1.0) st.percP -= 1.0
                dSum += (if (st.percP < 0.5) 0.55f else -0.55f) * st.smoothEnv[7] * drumVel[7]
                drumEnv[7] *= 0.9966f
            }
        }
    }
    return SenviaInstrumentPackManager.renderSampledDrumsMix() ?: dSum
}

internal fun stepSchroederStereoReverb(
    rev: SchroederReverbState,
    inL: Float,
    inR: Float,
    revAmt: Float,
) {
    val revFb = 0.72f + revAmt * 0.16f
    var wetL = 0f
    var wetR = 0f
    for (c in 0 until 4) {
        val bL = rev.combBufL[c]; var idxL = rev.combIdxL[c]
        val outL = bL[idxL]
        rev.combLpL[c] = rev.combLpL[c] * 0.30f + outL * 0.70f
        bL[idxL] = (inL * 0.28f + rev.combLpL[c] * revFb).coerceIn(-1.4f, 1.4f)
        if (++idxL >= rev.combLensL[c]) idxL = 0
        rev.combIdxL[c] = idxL
        wetL += outL

        val bR = rev.combBufR[c]; var idxR = rev.combIdxR[c]
        val outR = bR[idxR]
        rev.combLpR[c] = rev.combLpR[c] * 0.30f + outR * 0.70f
        bR[idxR] = (inR * 0.28f + rev.combLpR[c] * revFb).coerceIn(-1.4f, 1.4f)
        if (++idxR >= rev.combLensR[c]) idxR = 0
        rev.combIdxR[c] = idxR
        wetR += outR
    }
    val apOutL = rev.revApBufL[rev.revApIdxL]
    val apInL = wetL * 0.25f + apOutL * 0.45f
    rev.revApBufL[rev.revApIdxL] = apInL.coerceIn(-1.4f, 1.4f)
    if (++rev.revApIdxL >= rev.revApLenL) rev.revApIdxL = 0
    val diffL = apOutL - apInL * 0.45f

    val apOutR = rev.revApBufR[rev.revApIdxR]
    val apInR = wetR * 0.25f + apOutR * 0.45f
    rev.revApBufR[rev.revApIdxR] = apInR.coerceIn(-1.4f, 1.4f)
    if (++rev.revApIdxR >= rev.revApLenR) rev.revApIdxR = 0
    val diffR = apOutR - apInR * 0.45f

    rev.outL = inL * (1.0f - revAmt * 0.32f) + diffL * revAmt * 0.92f
    rev.outR = inR * (1.0f - revAmt * 0.32f) + diffR * revAmt * 0.92f
}

internal class AudioDspLoopState(sampleRate: Int, synthVoiceCount: Int) {
    var lastLiveArpMidiNote = -1
    var lastLiveArpChannel = 0
    val voiceDsp = Array(synthVoiceCount) { SynthVoiceDspState() }
    val genVoiceDsp = SynthVoiceDspState()
    var genStepSamples = 0.0
    var genStepCounter = 0
    var genActiveMidi = -1
    var genSyncTriggerNow = false
    var genHalfStepFired = false
    var genBeatTripletIdx = 0
    var freeBeatPhase01 = 0.0
    var cutoffSvfLp = 0f; var cutoffSvfBp = 0f
    var smoothedCutoffHz = 1800f
    var targetStepCutoffHz = 1800f
    var sidechainEnv = 0f
    val eqLowState = FloatArray(4)
    val eqHighState = FloatArray(4)
    val eqAlphaLow = (1.0 - kotlin.math.exp(-2.0 * PI * 240.0 / sampleRate)).toFloat()
    val eqAlphaHigh = (1.0 - kotlin.math.exp(-2.0 * PI * 3200.0 / sampleRate)).toFloat()
    val hpAlphaKeys = (1.0 - kotlin.math.exp(-2.0 * PI * 115.0 / sampleRate)).toFloat()
    val hpAlphaLead = (1.0 - kotlin.math.exp(-2.0 * PI * 190.0 / sampleRate)).toFloat()
    val revState = SchroederReverbState()
    val drumState = DrumSynthState()
    var keyArpSamples = 0.0
    var keyArpStepIdx = 0
    val stutterMaxLen = sampleRate
    val stutterBuf = FloatArray(stutterMaxLen)
    var stutterWrite = 0
    var stutterPhase01 = 0f
    var smoothGrainSamples = 4800f
    var stutterPrimedEnergy = 0f
    private val diagFreqs = floatArrayOf(
        60f, 110f, 170f, 260f, 380f, 560f, 820f, 1200f,
        1600f, 2250f, 3000f, 3900f, 4900f, 5800f, 6700f, 7500f,
    )
    val diagF = FloatArray(16) { b ->
        (2.0f * fastSin2Pi(diagFreqs[b] / (2.0 * sampleRate))).coerceIn(0.008f, 0.88f)
    }
    val diagLp = FloatArray(16)
    val diagBp = FloatArray(16)
    val diagEnv = FloatArray(16)
    var diagClipAccum = 0
    var lastBlockPeak = 0f
    var lfsr = 0xACE1u
    val mbLimiter = MultibandFrequencyLimiterState()
    var dcPrevInL = 0f; var dcOutL = 0f; var dcPrevInR = 0f; var dcOutR = 0f
    var testTonePhase2 = 0.0
    var phsLfo = 0.0
    var apX1 = 0f; var apY1 = 0f
    var apX2 = 0f; var apY2 = 0f
    var apX3 = 0f; var apY3 = 0f
    var apX4 = 0f; var apY4 = 0f
    var phsFbSample = 0f
    val flgLen = 1024; val flgBuf = FloatArray(flgLen); var flgW = 0; var flgLfo = 0.0
    val dlyLen = sampleRate; val dlyBuf = FloatArray(dlyLen); var dlyW = 0; var dlyLp = 0f
    var stepSamples = 0.0; var stepIdx = 0
    var activeBase16th = 0.0
    var activeKit: DrumKitPreset = DrumKitPreset.KIT_STUDIO
    fun flushBuffers() {
        stutterBuf.fill(0f)
        dlyBuf.fill(0f)
        flgBuf.fill(0f)
        revState.reset()
        drumState.reset()
        eqLowState.fill(0f)
        eqHighState.fill(0f)
        stutterPrimedEnergy = 0f
        stutterPhase01 = 0f
        dlyLp = 0f
        mbLimiter.reset()
        lastBlockPeak = 0f
    }
}

internal fun EngineEarMidiEngine.audioLoop() {
    midiDspThreadRef = Thread.currentThread()
    var track: AudioTrack? = null
    val ctx = AudioDspLoopState(SAMPLE_RATE, SYNTH_VOICE_COUNT)
    try {
        val block = 256
        val hwMinBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(block * 4 * 2)
        val tierFrames = intArrayOf(1152, 2304, 4800) // 24 ms, 48 ms, 100 ms @ 48 kHz
        val tierBufBytes = intArrayOf(
            tierFrames[0] * 4,
            tierFrames[1] * 4,
            maxOf(hwMinBuf, tierFrames[2] * 4),
        )
        var bufferTier = SenviaMasterBeatClock.latestAdaptiveBufferTier.coerceIn(0, 2)
        fun openLowLatencyTrack(tier: Int): Pair<AudioTrack?, Boolean> {
            val reqBytes = tierBufBytes[tier.coerceIn(0, 2)]
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            val fastAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val lowLat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(fastAttrs)
                        .setAudioFormat(fmt)
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                        .setBufferSizeInBytes(reqBytes)
                        .build()
                }.getOrNull()
            } else null
            if (lowLat != null) return lowLat to true
            val mediaAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val std = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(mediaAttrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(maxOf(hwMinBuf, reqBytes))
                    .build()
            }.getOrNull()
            return std to false
        }

        val (opened, isLowLat) = openLowLatencyTrack(bufferTier)
        val builtTrackInit = opened ?: return
        var builtTrack = builtTrackInit
        track = builtTrack
        SenviaMasterBeatClock.latestAudioTrackLowLatencyActive = isLowLat
        SenviaMasterBeatClock.latestAdaptiveBufferTier = bufferTier
        var initFrames = if (Build.VERSION.SDK_INT >= 23) builtTrack.bufferSizeInFrames else tierFrames[bufferTier]
        if (Build.VERSION.SDK_INT >= 24) {
            val applied = runCatching { builtTrack.setBufferSizeInFrames(tierFrames[bufferTier]) }.getOrDefault(-1)
            if (applied > 0) initFrames = applied
        }
        SenviaMasterBeatClock.latestAudioTrackBufferFrames = initFrames
        SenviaMasterBeatClock.latestTriggerLatencyEstMs = (initFrames * 1000f) / SAMPLE_RATE.toFloat()

        val pcmStereo = ShortArray(block * 2)
        val pcm = ShortArray(block)
        var diagBlockCounter = 0L
        var diagWriteErrors = 0
        var idleBlocks = 0
        var trackPausedForIdle = false
        var prevUnderruns = 0
        var underrunStreak = 0

        builtTrack.play()
        while (running.get()) {
            if (dspFlushRequested) {
                dspFlushRequested = false
                if (ctx.lastLiveArpMidiNote >= 0) {
                    sendMidi(0x80 + ctx.lastLiveArpChannel, ctx.lastLiveArpMidiNote, 0)
                    ctx.lastLiveArpMidiNote = -1
                }
                ctx.flushBuffers()
                for (v in 0 until 8) drumEnv[v] = 0f
                latestMbLowGrDb = 0f
                idleBlocks = 0
                for (l in 0 until SYNTH_VOICE_COUNT) {
                    val vs = ctx.voiceDsp[l]
                    if (vs.activeSeqMidi >= 0) {
                        sendMidi(0x80 + l, vs.activeSeqMidi, 0)
                        vs.activeSeqMidi = -1
                    }
                    synthLayerLastSeqNote[l] = -1
                    vs.ampEnv = 0f; vs.percDecayEnv = 0f; vs.modSmoothEnv = 0f
                    vs.filtEnv = 0f; vs.gateSamples = 0; vs.holdStepsRemaining = 0; vs.lastOutLevel = 0f
                }
                for (pv in polyKeyVoices) {
                    pv.held = false
                    pv.dsp.ampEnv = 0f; pv.dsp.percDecayEnv = 0f; pv.dsp.filtEnv = 0f; pv.dsp.lastOutLevel = 0f
                }
            }
            var anyActive = seqPlaying || keyboardGate || padGate || avGenerativeArpPlaying ||
                SenviaAvCymaticInstrumentEngine.isDroneOrTouchActive() || SenviaAvCymaticInstrumentEngine.ribbonGateAmp > 0.001f ||
                testToneRemainingSamples > 0 || diagForceMonitor || stutterFreezeLocked || stutterSweepEnabled ||
                ctx.lastBlockPeak > 0.0004f || ctx.genVoiceDsp.ampEnv > 0.0005f || voiceTriggerPending.get()
            if (!anyActive) {
                for (l in 0 until SYNTH_VOICE_COUNT) {
                    if (ctx.voiceDsp[l].ampEnv > 0.0005f || ctx.voiceDsp[l].gateSamples > 0) { anyActive = true; break }
                }
            }
            if (!anyActive) {
                for (pv in polyKeyVoices) {
                    if (pv.held || pv.trigPending || pv.dsp.ampEnv > 0.0005f) { anyActive = true; break }
                }
            }
            if (!anyActive) {
                for (dv in 0 until 8) {
                    if (drumEnv[dv] > 0.001f || ctx.drumState.smoothEnv[dv] > 0.001f) { anyActive = true; break }
                }
            }
            if (!anyActive) {
                idleBlocks++
                if (idleBlocks >= 36) {
                    if (!trackPausedForIdle) {
                        runCatching { builtTrack.pause(); builtTrack.flush() }
                        trackPausedForIdle = true
                        latestMidiScopeWave128.fill(0f)
                        latestMidiScopePeak = 0f
                        latestMbLowGrDb = 0f
                        latestBusDiagnostics = latestBusDiagnostics.copy(
                            renderThreadAlive = running.get(),
                            audioTrackHealthy = true,
                            seqPlaying = false,
                            rmsDbfs = -96f,
                            peakDbfs = -96f,
                            blockerSummary = "Idle Auto-Sleep (<1ms unpark)",
                        )
                    }
                    LockSupport.parkNanos(18_000_000L)
                    continue
                }
            } else {
                idleBlocks = 0
                if (trackPausedForIdle) {
                    runCatching { builtTrack.play() }
                    trackPausedForIdle = false
                }
            }

            // Called ~172x/sec (5.8 ms block) with NO try/catch inside -> ART JIT compiles cleanly!
            val snap = renderAudioDspBlock(ctx, block, pcmStereo, pcm)

            val written = builtTrack.write(pcmStereo, 0, block * 2)
            if (written < 0) {
                diagWriteErrors++
                break
            }
            if (Build.VERSION.SDK_INT >= 24) {
                val curUr = builtTrack.underrunCount
                latestAudioUnderrunCount = curUr
                if (curUr > prevUnderruns && anyActive) {
                    underrunStreak++
                    prevUnderruns = curUr
                    if (underrunStreak >= 2 && bufferTier < 2) {
                        underrunStreak = 0
                        bufferTier++
                        SenviaMasterBeatClock.latestAdaptiveBufferTier = bufferTier
                        runCatching { builtTrack.setBufferSizeInFrames(tierFrames[bufferTier]) }.onSuccess { appliedFrames ->
                            SenviaMasterBeatClock.latestAudioTrackBufferFrames = appliedFrames
                            SenviaMasterBeatClock.latestTriggerLatencyEstMs = (appliedFrames * 1000f) / SAMPLE_RATE.toFloat()
                        }
                    }
                }
            }
            diagBlockCounter++
            run {
                val stride = (block / 128).coerceAtLeast(1)
                var blkPk = 0f
                for (wIdx in 0 until 128) {
                    val sample = pcm[(wIdx * stride).coerceAtMost(block - 1)] / 32768.0f
                    latestMidiScopeWave128[wIdx] = sample
                    val av = kotlin.math.abs(sample)
                    if (av > blkPk) blkPk = av
                }
                latestMidiScopePeak = blkPk
            }
            if ((diagBlockCounter % 16L) == 0L) {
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
                    stutterDivision > 0 && ctx.stutterPrimedEnergy <= 0.003f -> "Stutter awaiting input signal"
                    seqPlaying && snap.arpMode == ArpMode.OFF && allSynthLayersEmpty && snap.drumGrid.all { r -> r.none { it } } ->
                        "Empty pattern (enable 5ths Arp)"
                    seqPlaying || keyboardGate || padGate || rms > 0.002f -> "OK — Low-Lat (${SenviaMasterBeatClock.latestTriggerLatencyEstMs.roundToInt()}ms)"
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
                    clipSamples = ctx.diagClipAccum,
                    writeErrors = diagWriteErrors,
                    blocksRendered = diagBlockCounter,
                    blockerSummary = blocker,
                )
                latestBusDiagnostics = diagSnap
                val activeSoundNow = seqPlaying || keyboardGate || padGate || avGenerativeArpPlaying ||
                    SenviaAvCymaticInstrumentEngine.isDroneOrTouchActive() || SenviaAvCymaticInstrumentEngine.ribbonGateAmp > 0.001f ||
                    testToneRemainingSamples > 0 || diagForceMonitor || peakAbs > 0.004f
                if (!EngineEarBridge.isCapturing && activeSoundNow) {
                    val b16 = SenviaPlaybackSpectrumBus.ingestPcm16Mono(pcm, block, SAMPLE_RATE)
                    EngineEarBridge.pushVisualizerSpectrumToLatest(b16, SenviaPlaybackSpectrumBus.latestRmsPermille)
                }
                if (synthSpectrumListeners.isNotEmpty() && activeSoundNow) {
                    val snapshotBands = IntArray(16)
                    for (b in 0 until 16) {
                        val norm = (kotlin.math.sqrt((ctx.diagEnv[b] * 3.4f).coerceIn(0f, 1f).toDouble())).toFloat()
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
        midiDspThreadRef = null
        if (ctx.lastLiveArpMidiNote >= 0) {
            sendMidi(0x80 + ctx.lastLiveArpChannel, ctx.lastLiveArpMidiNote, 0)
        }
        running.set(false)
        runCatching {
            track?.stop()
            track?.release()
        }
    }
}

/** Exception-handler-free 512-sample DSP block kernel so ART JITs it cleanly without OSR thrashing. */
internal fun EngineEarMidiEngine.renderAudioDspBlock(
    ctx: AudioDspLoopState,
    block: Int,
    pcmStereo: ShortArray,
    pcm: ShortArray,
): MidiPatternSnapshot {
    val voiceDsp = ctx.voiceDsp
    val genVoiceDsp = ctx.genVoiceDsp
    val eqLowState = ctx.eqLowState
    val eqHighState = ctx.eqHighState
    val eqAlphaLow = ctx.eqAlphaLow
    val eqAlphaHigh = ctx.eqAlphaHigh
    val hpAlphaKeys = ctx.hpAlphaKeys
    val hpAlphaLead = ctx.hpAlphaLead
    val revState = ctx.revState
    val drumState = ctx.drumState
    val stutterMaxLen = ctx.stutterMaxLen
    val stutterBuf = ctx.stutterBuf
    val diagF = ctx.diagF
    val diagLp = ctx.diagLp
    val diagBp = ctx.diagBp
    val diagEnv = ctx.diagEnv
    val mbLimiter = ctx.mbLimiter
    val flgLen = ctx.flgLen
    val flgBuf = ctx.flgBuf
    val dlyLen = ctx.dlyLen
    val dlyBuf = ctx.dlyBuf

    var lastLiveArpMidiNote = ctx.lastLiveArpMidiNote
    var lastLiveArpChannel = ctx.lastLiveArpChannel
    var genStepSamples = ctx.genStepSamples
    var genStepCounter = ctx.genStepCounter
    var genActiveMidi = ctx.genActiveMidi
    var cutoffSvfLp = ctx.cutoffSvfLp
    var cutoffSvfBp = ctx.cutoffSvfBp
    var smoothedCutoffHz = ctx.smoothedCutoffHz
    var targetStepCutoffHz = ctx.targetStepCutoffHz
    var sidechainEnv = ctx.sidechainEnv
    var keyArpSamples = ctx.keyArpSamples
    var keyArpStepIdx = ctx.keyArpStepIdx
    var stutterWrite = ctx.stutterWrite
    var stutterPhase01 = ctx.stutterPhase01
    var smoothGrainSamples = ctx.smoothGrainSamples
    var stutterPrimedEnergy = ctx.stutterPrimedEnergy
    var diagClipAccum = ctx.diagClipAccum
    var lfsr = ctx.lfsr
    var dcPrevInL = ctx.dcPrevInL
    var dcOutL = ctx.dcOutL
    var dcPrevInR = ctx.dcPrevInR
    var dcOutR = ctx.dcOutR
    var testTonePhase2 = ctx.testTonePhase2
    var phsLfo = ctx.phsLfo
    var apX1 = ctx.apX1; var apY1 = ctx.apY1
    var apX2 = ctx.apX2; var apY2 = ctx.apY2
    var apX3 = ctx.apX3; var apY3 = ctx.apY3
    var apX4 = ctx.apX4; var apY4 = ctx.apY4
    var phsFbSample = ctx.phsFbSample
    var flgW = ctx.flgW; var flgLfo = ctx.flgLfo
    var dlyW = ctx.dlyW; var dlyLp = ctx.dlyLp
    var stepSamples = ctx.stepSamples; var stepIdx = ctx.stepIdx

    var snap = currentPatternSnapshot()
    var base16th = (SAMPLE_RATE * 60.0) / (snap.bpm.coerceIn(55, 210) * 4.0)
    val avBeatSync = SenviaMasterBeatClock.avBeatSyncEnabled
    val avBeatDiv = SenviaMasterBeatClock.avBeatDivision
    val genPeriodSamples = if (avBeatSync) {
        val synced = avBeatDiv.periodSamples(SAMPLE_RATE, snap.bpm)
        generativeRateHz = avBeatDiv.frequencyHz(snap.bpm).coerceIn(0.50f, 16.00f)
        synced
    } else {
        SAMPLE_RATE.toDouble() / generativeRateHz.coerceIn(0.50f, 16.00f).toDouble()
    }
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

    val svf1 = (2.0f * fastSin2Pi((260f + fx * 620f) / (2.0 * SAMPLE_RATE))).coerceIn(0.01f, 0.85f)
    val svf2 = (2.0f * fastSin2Pi((750f + fy * 1700f) / (2.0 * SAMPLE_RATE))).coerceIn(0.01f, 0.85f)
    val svf3 = (2.0f * fastSin2Pi((2350f + fy * 650f) / (2.0 * SAMPLE_RATE))).coerceIn(0.01f, 0.85f)
    val qDamp = 0.095f

    val drvNorm = driveAmount.coerceIn(0f, 1f)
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
    val panTurn = (panVal + 1.0f) * 0.125
    val panGainL = fastSin2Pi(0.25 + panTurn) * 1.4142f
    val panGainR = fastSin2Pi(panTurn) * 1.4142f
    val stDiv = stutterDivision
    val freezeHold = stutterFreezeLocked
    val sweepOn = stutterSweepEnabled
    val stutterEngaged = (stDiv > 0 || sweepOn || freezeHold)
    var blkPeakAbs = 0f

    for (i in 0 until block) {
        val lsb = lfsr and 1u; lfsr = lfsr shr 1; if (lsb != 0u) lfsr = lfsr xor 0xB400u
        val noise = ((lfsr.toInt() and 0xFFFF) / 32768f) - 1f

        if (seqPlaying && !SenviaGmWavetableSequencer.isActivelyDrivingAudio()) {
            if (stepSamples <= 0.0) {
                ctx.stepSamples = stepSamples
                ctx.stepIdx = stepIdx
                ctx.targetStepCutoffHz = targetStepCutoffHz
                ctx.activeBase16th = base16th
                ctx.activeKit = kit
                snap = advanceSequencerStepOnBoundary(ctx, snap, editLayer, fx)
                stepSamples = ctx.stepSamples
                stepIdx = ctx.stepIdx
                targetStepCutoffHz = ctx.targetStepCutoffHz
                base16th = ctx.activeBase16th
                kit = ctx.activeKit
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
                    val liveHz = MIDI_HZ_128[rootMidiNote.coerceIn(0, 127)]
                    primeVoiceWaveguide(voiceDsp[editLayer], liveHz, fx, snap.pageLayerInstruments[editLayer][activePage.coerceIn(0, NUM_PAGES - 1)])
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
                    val vRawPre = vOut * layerGain
                    val vRaw = when (l) {
                        1 -> { vs.hpPocketState += hpAlphaKeys * (vRawPre - vs.hpPocketState); vRawPre - vs.hpPocketState }
                        2 -> { vs.hpPocketState += hpAlphaLead * (vRawPre - vs.hpPocketState); vRawPre - vs.hpPocketState }
                        else -> vRawPre
                    }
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
                    val avTouch = SenviaAvCymaticInstrumentEngine.anyPoleActive()
                    val livePage = activePage.coerceIn(0, NUM_PAGES - 1)
                    val liveInst = if (avTouch) SenviaAvCymaticInstrumentEngine.voicePreset else snap.pageLayerInstruments[editLayer][livePage]
                    val liveVoicing = if (avTouch) SenviaAvCymaticInstrumentEngine.chordVoicing else SynthChordVoicing.MONO
                    val liveGain = if (avTouch) 0.74f else (snap.synthLayerVolume[editLayer].coerceIn(0.0f, 1.25f) * 0.72f)
                    for (pv in polyKeyVoices) {
                        if (pv.trigPending) {
                            pv.trigPending = false
                            val m = pv.activeMidiNote
                            if (m in 12..108) {
                                primeVoiceWaveguide(pv.dsp, MIDI_HZ_128[m], fx, liveInst)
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
                                voicing = liveVoicing,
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
                            val shaped = if (avTouch) {
                                SenviaAvCymaticInstrumentEngine.applyAvResonantFilter(polySample, SAMPLE_RATE)
                            } else polySample
                            fSig += shaped * liveGain
                            if (pv.dsp.lastOutLevel > maxVoiceLevel) maxVoiceLevel = pv.dsp.lastOutLevel
                        }
                    }
                }
                // Sample-accurate Beat-Locked Generative AV Synth Arpeggiator + Continuous Ribbon/Theremin
                val avEng = SenviaAvCymaticInstrumentEngine
                var avBusRaw = 0f
                if (avGenerativeArpPlaying) {
                    val lockedToSeq = avBeatSync && seqPlaying && !SenviaGmWavetableSequencer.isActivelyDrivingAudio()
                    var shouldFireGenNow = false
                    if (lockedToSeq) {
                        if (ctx.genSyncTriggerNow) {
                            ctx.genSyncTriggerNow = false
                            shouldFireGenNow = true
                            genStepSamples = genPeriodSamples
                        } else if (avBeatDiv == AvBeatDivision.THIRTYSECOND_1_32 && !ctx.genHalfStepFired && stepSamples <= base16th * 0.5) {
                            ctx.genHalfStepFired = true
                            shouldFireGenNow = true
                        } else if (avBeatDiv == AvBeatDivision.TRIPLET_1_8T) {
                            genStepSamples -= 1.0
                            if (genStepSamples <= 0.0 && ctx.genBeatTripletIdx < 2) {
                                ctx.genBeatTripletIdx++
                                shouldFireGenNow = true
                                genStepSamples += genPeriodSamples
                            }
                        }
                    } else {
                        if (genStepSamples <= 0.0) {
                            shouldFireGenNow = true
                            genStepSamples += genPeriodSamples
                        }
                        genStepSamples -= 1.0
                    }
                    if (shouldFireGenNow) {
                        if (genActiveMidi >= 0) {
                            sendMidi(0x83, genActiveMidi, 0)
                        }
                        val genNote = triggerCircleOfFifthsStep(genStepCounter % TOTAL_STEPS, snap)
                        if (genNote in 12..108) {
                            genVoiceDsp.seqNote = genNote
                            genVoiceDsp.gateSamples = (genPeriodSamples * 0.72).toInt().coerceAtLeast(120)
                            primeVoiceWaveguide(genVoiceDsp, MIDI_HZ_128[genNote], fx, avEng.voicePreset)
                            sendMidi(0x93, genNote, 108)
                            genActiveMidi = genNote
                            if (!seqPlaying) liveSequencerMidiNote = genNote
                        }
                        genStepCounter++
                    }
                    if (genVoiceDsp.gateSamples > 0) {
                        genVoiceDsp.gateSamples--
                        if (genVoiceDsp.gateSamples == 0 && genActiveMidi >= 0) {
                            sendMidi(0x83, genActiveMidi, 0)
                            genActiveMidi = -1
                        }
                    }
                    avBusRaw += renderSynthPresetSample(
                        st = genVoiceDsp,
                        inst = avEng.voicePreset,
                        voicing = avEng.chordVoicing,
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
                    ) * 0.80f
                    if (genVoiceDsp.lastOutLevel > maxVoiceLevel) maxVoiceLevel = genVoiceDsp.lastOutLevel
                } else if (genActiveMidi >= 0 || genVoiceDsp.ampEnv > 0.001f) {
                    if (genActiveMidi >= 0) {
                        sendMidi(0x83, genActiveMidi, 0)
                        genActiveMidi = -1
                    }
                    genStepSamples = 0.0
                    genVoiceDsp.gateSamples = 0
                    avBusRaw += renderSynthPresetSample(
                        st = genVoiceDsp,
                        inst = avEng.voicePreset,
                        voicing = avEng.chordVoicing,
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
                    ) * 0.80f
                }
                val ribbonOut = avEng.renderRibbonSample(SAMPLE_RATE, fx, fy)
                if (ribbonOut != 0f) {
                    avBusRaw += ribbonOut
                    val ra = kotlin.math.abs(ribbonOut)
                    if (ra > maxVoiceLevel) maxVoiceLevel = ra
                }
                if (avBusRaw != 0f) {
                    fSig += avEng.applyAvResonantFilter(avBusRaw, SAMPLE_RATE)
                }
                val activeLevel = maxVoiceLevel

                val dSum = renderDrumKitSample(drumState, kit, drumEnv, drumPitchEnv, drumVel, noise, SAMPLE_RATE)

                // Kick-triggered Deep House Sidechain Ducking Envelope on Synth Bus!
                val kickDuckTarget = drumEnv[0].coerceIn(0f, 1f)
                sidechainEnv += (kickDuckTarget - sidechainEnv) * (if (kickDuckTarget > sidechainEnv) 0.085f else 0.0012f)
                val scGain = (1.0f - sidechainEnv * snap.sidechainAmount.coerceIn(0f, 1f) * 0.56f).coerceIn(0.32f, 1.0f)

                if (snap.cutoffLaneEnabled && activeLevel > 0.0005f) {
                    val tgtCut = if (seqPlaying) targetStepCutoffHz else stepCutoffHz(0.15f + fx * 0.85f)
                    smoothedCutoffHz += (tgtCut - smoothedCutoffHz) * 0.0045f
                    liveCutoffHz = smoothedCutoffHz
                    val fCut = (2.0f * fastSin2Pi(smoothedCutoffHz.coerceIn(180f, 8000f) / (2.0 * SAMPLE_RATE))).coerceIn(0.02f, 0.88f)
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

                var sig = (fSig * 0.52f * scGain) + (dEq * 0.58f)
                if (drvNorm > 0.005f) {
                    val drv = 1.0f + drvNorm * drvNorm * 5.5f
                    sig = fastTanh(sig * drv)
                }

                // 4-Stage Cascaded First-Order All-Pass LFO Stereo-Notch Phaser (260 Hz .. 3400 Hz sweep)
                if (phs > 0.01f) {
                    phsLfo += phsInc; if (phsLfo >= 1.0) phsLfo -= 1.0
                    val sweep01 = 0.5f + 0.5f * fastSin2Pi(phsLfo)
                    val fNotch = 260f + sweep01 * sweep01 * 3140f
                    val halfPhase = fNotch / (2.0 * SAMPLE_RATE)
                    val sN = fastSin2Pi(halfPhase)
                    val cN = fastSin2Pi(0.25 + halfPhase).coerceAtLeast(0.05f)
                    val tana = sN / cN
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
                    val ds = 38f + (0.5f + 0.5f * fastSin2Pi(flgLfo)) * 240f
                    val rp = if (flgW - ds < 0f) flgW - ds + flgLen else flgW - ds
                    val iA = rp.toInt() and (flgLen - 1); val iB = (iA + 1) and (flgLen - 1); val fr = rp - rp.toInt()
                    val fd = flgBuf[iA] * (1f - fr) + flgBuf[iB] * fr
                    flgBuf[flgW] = (sig + fd * 0.58f).coerceIn(-1.5f, 1.5f)
                    if (++flgW >= flgLen) flgW = 0
                    sig = sig * (1f - flg * 0.5f) + fd * flg * 0.7f
                }

                if (dly > 0.01f) {
                    val rIdx = if (dlyW - dlySamps < 0) dlyW - dlySamps + dlyLen else dlyW - dlySamps
                    val dl = dlyBuf[rIdx]
                    dlyLp += 0.36f * (dl - dlyLp)
                    dlyBuf[dlyW] = (sig + dlyLp * dlyFb).coerceIn(-1.5f, 1.5f)
                    if (++dlyW >= dlyLen) dlyW = 0
                    sig = sig * (1f - dly * 0.35f) + dl * dly
                }

                // 3-Band Multiband Frequency-Limiting Compressor (48 Hz HPF + 230 Hz / 2.8 kHz LR2 crossover, zero makeup boost)
                sig = stepMultibandFrequencyLimiter(mbLimiter, sig, compAmt, SAMPLE_RATE)
                latestMbLowGrDb = max(latestMbLowGrDb * 0.9992f, mbLimiter.lowGrDb)

                // Optional 1-tap Diagnostic Confirmation Harmonic Chime (440 Hz + 660 Hz fifth)
                if (testToneRemainingSamples > 0) {
                    val envT = (testToneRemainingSamples.toFloat() / (SAMPLE_RATE * 0.22f)).coerceIn(0f, 1f)
                    testTonePhase += 440.0 / SAMPLE_RATE
                    if (testTonePhase >= 1.0) testTonePhase -= 1.0
                    testTonePhase2 += 660.0 / SAMPLE_RATE
                    if (testTonePhase2 >= 1.0) testTonePhase2 -= 1.0
                    val chime = fastSin2Pi(testTonePhase) * 0.65f + fastSin2Pi(testTonePhase2) * 0.35f
                    sig += chime * envT * 0.36f
                    testToneRemainingSamples--
                }

                // Continuous Smooth-Sweep Grain Freeze & Stutter Engine (320 ms .. 14 ms click-free Tukey grain window!)
                val absPreStutter = kotlin.math.abs(sig)

                if (!freezeHold || stutterPrimedEnergy < 0.006f) {
                    stutterBuf[stutterWrite] = sig
                    if (++stutterWrite >= stutterMaxLen) stutterWrite = 0
                    stutterPrimedEnergy = stutterPrimedEnergy * 0.9994f + absPreStutter * 0.0006f
                    if (absPreStutter > stutterPrimedEnergy) {
                        stutterPrimedEnergy = stutterPrimedEnergy * 0.90f + absPreStutter * 0.10f
                    }
                }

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
                    val idx0 = readPosF.toInt()
                    val idx1 = if (idx0 + 1 >= stutterMaxLen) 0 else idx0 + 1
                    val frac = readPosF - idx0.toFloat()
                    val interpSample = stutterBuf[idx0] + (stutterBuf[idx1] - stutterBuf[idx0]) * frac

                    val edgeZone = 0.12f
                    val grainWin = when {
                        stutterPhase01 < edgeZone -> {
                            val u = (stutterPhase01 / edgeZone).coerceIn(0f, 1f)
                            0.5f - 0.5f * fastSin2Pi(0.25 + u * 0.5)
                        }
                        stutterPhase01 > (1.0f - edgeZone) -> {
                            val u = ((1.0f - stutterPhase01) / edgeZone).coerceIn(0f, 1f)
                            0.5f - 0.5f * fastSin2Pi(0.25 + u * 0.5)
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
                    stepSchroederStereoReverb(revState, sigL, sigR, revAmt)
                    sigL = revState.outL
                    sigR = revState.outR
                }

                // Stereo 20 Hz DC Blocker + Fast Padé tanh Soft-Knee Master Limiter (zero hard clipping!)
                dcOutL = sigL - dcPrevInL + 0.9972f * dcOutL
                dcPrevInL = sigL
                dcOutR = sigR - dcPrevInR + 0.9972f * dcOutR
                dcPrevInR = sigR
                val limL = (fastTanh(dcOutL * 0.92f) / 0.92f).coerceIn(-0.97f, 0.97f)
                val limR = (fastTanh(dcOutR * 0.92f) / 0.92f).coerceIn(-0.97f, 0.97f)
                sigL = limL
                sigR = limR

                val sigMono = (sigL + sigR) * 0.5f
                val absMono = kotlin.math.abs(sigMono)
                if (absMono > blkPeakAbs) blkPeakAbs = absMono
                if (kotlin.math.abs(dcOutL) > 0.99f || kotlin.math.abs(dcOutR) > 0.99f) diagClipAccum++
                if ((i and 3) == 0) {
                    for (b in 0 until 16) {
                        val f = diagF[b]
                        val hp = sigMono - diagLp[b] - 0.34f * diagBp[b]
                        val bp = (diagBp[b] + f * hp).coerceIn(-2.5f, 2.5f)
                        val lp = (diagLp[b] + f * bp).coerceIn(-2.5f, 2.5f)
                        diagBp[b] = bp
                        diagLp[b] = lp
                        val ab = kotlin.math.abs(bp)
                        diagEnv[b] = if (ab > diagEnv[b]) (diagEnv[b] * 0.72f + ab * 0.28f) else (diagEnv[b] * 0.993f)
                    }
                }

                pcmStereo[i * 2] = (sigL * 32760f).toInt().toShort()
                pcmStereo[i * 2 + 1] = (sigR * 32760f).toInt().toShort()
                pcm[i] = (sigMono * 32760f).toInt().toShort()
            }

    ctx.lastLiveArpMidiNote = lastLiveArpMidiNote
    ctx.lastLiveArpChannel = lastLiveArpChannel
    ctx.genStepSamples = genStepSamples
    ctx.genStepCounter = genStepCounter
    ctx.genActiveMidi = genActiveMidi
    ctx.cutoffSvfLp = cutoffSvfLp
    ctx.cutoffSvfBp = cutoffSvfBp
    ctx.smoothedCutoffHz = smoothedCutoffHz
    ctx.targetStepCutoffHz = targetStepCutoffHz
    ctx.sidechainEnv = sidechainEnv
    ctx.keyArpSamples = keyArpSamples
    ctx.keyArpStepIdx = keyArpStepIdx
    ctx.stutterWrite = stutterWrite
    ctx.stutterPhase01 = stutterPhase01
    ctx.smoothGrainSamples = smoothGrainSamples
    ctx.stutterPrimedEnergy = stutterPrimedEnergy
    ctx.diagClipAccum = diagClipAccum
    ctx.lastBlockPeak = blkPeakAbs
    ctx.lfsr = lfsr
    ctx.dcPrevInL = dcPrevInL; ctx.dcOutL = dcOutL
    ctx.dcPrevInR = dcPrevInR; ctx.dcOutR = dcOutR
    ctx.testTonePhase2 = testTonePhase2
    ctx.phsLfo = phsLfo
    ctx.apX1 = apX1; ctx.apY1 = apY1
    ctx.apX2 = apX2; ctx.apY2 = apY2
    ctx.apX3 = apX3; ctx.apY3 = apY3
    ctx.apX4 = apX4; ctx.apY4 = apY4
    ctx.phsFbSample = phsFbSample
    ctx.flgW = flgW; ctx.flgLfo = flgLfo
    ctx.dlyW = dlyW; ctx.dlyLp = dlyLp
    ctx.stepSamples = stepSamples; ctx.stepIdx = stepIdx
    if (seqPlaying) {
        val frac16 = (1.0 - (stepSamples / base16th.coerceAtLeast(1.0))).coerceIn(0.0, 1.0)
        SenviaMasterBeatClock.latestBeatPhase01 = (((currentStep.get() % 4) + frac16) / 4.0).toFloat()
    } else {
        ctx.freeBeatPhase01 = (ctx.freeBeatPhase01 + (block.toDouble() / (base16th * 4.0).coerceAtLeast(1.0))) % 1.0
        SenviaMasterBeatClock.latestBeatPhase01 = ctx.freeBeatPhase01.toFloat()
    }
    return snap
}

/** Step-boundary sequencer trigger & song-bank advance (~8 Hz, kept outside the 44.1 kHz inner kernel). */
private fun EngineEarMidiEngine.advanceSequencerStepOnBoundary(
    ctx: AudioDspLoopState,
    snapIn: MidiPatternSnapshot,
    editLayer: Int,
    fx: Float,
): MidiPatternSnapshot {
    var snap = snapIn
    var base16th = ctx.activeBase16th
    var kit = ctx.activeKit
    var stepIdx = ctx.stepIdx
    val voiceDsp = ctx.voiceDsp

    val globalStep = if (chainAll4Pages) {
        stepIdx % TOTAL_STEPS
    } else {
        (activePage.coerceIn(0, NUM_PAGES - 1) * STEPS_PER_PAGE) + (stepIdx % STEPS_PER_PAGE)
    }
    currentStep.set(globalStep)
    val curStepSamples = stepDurationSamples(globalStep, base16th)
    if (avGenerativeArpPlaying && SenviaMasterBeatClock.avBeatSyncEnabled) {
        val div = SenviaMasterBeatClock.avBeatDivision
        ctx.genHalfStepFired = false
        if (div.stepsPerTriggerInt >= 1) {
            if (globalStep % div.stepsPerTriggerInt == 0) {
                ctx.genSyncTriggerNow = true
            }
        } else if (div == AvBeatDivision.THIRTYSECOND_1_32) {
            ctx.genSyncTriggerNow = true
        } else if (div == AvBeatDivision.TRIPLET_1_8T && globalStep % 4 == 0) {
            ctx.genBeatTripletIdx = 0
            ctx.genSyncTriggerNow = true
        }
    }

    for (v in 0 until 8) {
        if (snap.drumGrid[v][globalStep]) {
            val stepVel = patternVelocity[v][globalStep].coerceIn(0.32f, 1.0f)
            triggerDrumVoice(v, stepVel, false)
        }
    }
    val cutNorm = snap.stepCutoffNorm[globalStep].coerceIn(0.05f, 1.0f)
    ctx.targetStepCutoffHz = stepCutoffHz(cutNorm)
    if (snap.cutoffLaneEnabled) {
        sendMidi(0xB0, 74, (cutNorm * 127f).roundToInt().coerceIn(1, 127))
    }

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
        val pageOff = (globalStep / STEPS_PER_PAGE) * STEPS_PER_PAGE
        val editLayerPageEmpty = (l == editLayer) && (0 until STEPS_PER_PAGE).none {
            snap.synthLayerNotes[l][pageOff + it] in 12..108
        }
        val melNote = if (editLayerPageEmpty && snap.arpMode != ArpMode.OFF && DEFAULT_ARP_GATE_ROW[globalStep % STEPS_PER_PAGE] != 0) {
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
            vs.gateSamples = if (vs.holdStepsRemaining > 0) {
                (curStepSamples + 64.0).toInt().coerceAtLeast(160)
            } else {
                (curStepSamples * gateFrac).toInt().coerceAtLeast(160)
            }
            if (l == editLayer) seqNoteGateSamples = vs.gateSamples
            val noteHz = MIDI_HZ_128[melNote.coerceIn(0, 127)]
            primeVoiceWaveguide(vs, noteHz, fx, snap.pageLayerInstruments[l][globalStep / STEPS_PER_PAGE])
            sendMidi(0x90 + l, melNote, 104)
        } else if (vs.holdStepsRemaining > 0 && vs.activeSeqMidi >= 0 && !(l == editLayer && (keyboardGate || padGate))) {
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
        val nextLocal = stepIdx + 1
        if (nextLocal >= STEPS_PER_PAGE && curMode == MidiLoopMode.ONE_SHOT) {
            seqPlaying = false
            stepIdx = 0
            publishBus()
        } else {
            stepIdx = nextLocal % STEPS_PER_PAGE
        }
    }
    ctx.stepSamples += curStepSamples
    ctx.stepIdx = stepIdx
    ctx.activeBase16th = base16th
    ctx.activeKit = kit
    return snap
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
