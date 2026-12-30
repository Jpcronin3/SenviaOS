package com.senvia.workspace.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Live General MIDI Wavetable sequencer driver for Engine Ear MIDI Studio & Track Editor.
 *
 * Encodes the active 1..32 bank arrangement into a temporary alternating SMF cache file and plays
 * it through Android's native multi-sampled GM Wavetable `MediaPlayer` (matching Media Player `.mid`
 * instrument quality) with < 5 ms bank seeking, live-edit hot reload, 32-bank playhead auto-follow,
 * and spectrum analyzer feedback. Gracefully yields to internal Fast-LUT / `.sf2` DSP if disabled
 * or unavailable (including headless JVM unit tests).
 */
object SenviaGmWavetableSequencer {
    private const val PREFS_NAME = "senvia_gm_wavetable_prefs"
    private const val KEY_GM_ENABLED = "gm_wavetable_enabled"
    private const val UI_SYNC_MS = 32L
    private const val HOT_RELOAD_DEBOUNCE_MS = 140L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val playerLock = Any()

    @Volatile var gmWavetableEnabled: Boolean = true
        private set
    @Volatile private var prefsRestored: Boolean = false
    @Volatile private var gmDrivingSequencer: Boolean = false
    @Volatile private var activePlayer: MediaPlayer? = null
    @Volatile private var activeVisualizer: Visualizer? = null
    @Volatile private var cacheSlot: Int = 0
    @Volatile private var encodedBpm: Int = 100
    @Volatile private var encodedBankCount: Int = 1
    @Volatile private var encodedSinglePageMode: Boolean = false
    @Volatile private var encodedSinglePageIdx: Int = 0
    @Volatile private var stepMs: Double = 150.0
    @Volatile private var lastDispatchedStep: Int = -1
    @Volatile private var internalBankSyncInProgress: Boolean = false
    private val synthSpectrum16 = IntArray(16)

    private val hotReloadRunnable = Runnable {
        if (EngineEarMidiEngine.seqPlaying && gmWavetableEnabled && !internalBankSyncInProgress) {
            syncSequencerPlayback(seekToActiveBank = false)
        }
    }

    private val uiSyncRunnable = object : Runnable {
        override fun run() {
            val mp: MediaPlayer?
            val driving: Boolean
            synchronized(playerLock) {
                mp = activePlayer
                driving = gmDrivingSequencer && gmWavetableEnabled && EngineEarMidiEngine.seqPlaying
            }
            if (!driving || mp == null) return
            runCatching {
                if (!mp.isPlaying) {
                    val dur = mp.duration
                    if (dur > 0 && mp.currentPosition >= dur - 80 && !mp.isLooping) {
                        stopGmPlayerOnly()
                        EngineEarMidiEngine.seqPlaying = false
                        EngineEarMidiEngine.publishBus()
                        return
                    }
                }
                val posMs = mp.currentPosition.coerceAtLeast(0).toDouble()
                val rawGlobalStep = (posMs / stepMs.coerceAtLeast(25.0)).toInt()
                val eng = EngineEarMidiEngine
                val totalEncodedSteps = (encodedBankCount * EngineEarMidiEngine.TOTAL_STEPS).coerceAtLeast(1)
                val wrappedGlobal = rawGlobalStep % totalEncodedSteps
                val localStep = if (encodedSinglePageMode) {
                    (encodedSinglePageIdx * EngineEarMidiEngine.STEPS_PER_PAGE) + (wrappedGlobal % EngineEarMidiEngine.STEPS_PER_PAGE)
                } else {
                    val targetBank = (wrappedGlobal / EngineEarMidiEngine.TOTAL_STEPS).coerceIn(0, encodedBankCount - 1)
                    if (targetBank != eng.activeSongBank) {
                        internalBankSyncInProgress = true
                        try {
                            synchronized(eng) {
                                eng.activeSongBank = targetBank
                                eng.loadWorkingBuffersFromBank(targetBank)
                            }
                            eng.publishBus()
                        } finally {
                            internalBankSyncInProgress = false
                        }
                    }
                    wrappedGlobal % EngineEarMidiEngine.TOTAL_STEPS
                }
                if (localStep != lastDispatchedStep) {
                    lastDispatchedStep = localStep
                    eng.currentStep.set(localStep)
                    eng.dispatchStepToUiListeners(localStep)
                }
                if (!SenviaPlaybackSpectrumBus.hasRecentLiveSpectrum(180L)) {
                    pushEstimatedSpectrumFrame(eng, localStep)
                }
            }
            mainHandler.postDelayed(this, UI_SYNC_MS)
        }
    }

    fun restorePrefsIfNeeded(context: Context) {
        if (prefsRestored) return
        prefsRestored = true
        gmWavetableEnabled = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_GM_ENABLED, true)
    }

    fun isActivelyDrivingAudio(): Boolean =
        gmWavetableEnabled && gmDrivingSequencer && activePlayer != null

    fun setGmWavetableEnabled(enabled: Boolean, context: Context? = null): Boolean {
        gmWavetableEnabled = enabled
        prefsRestored = true
        val ctx = context?.applicationContext ?: EngineEarMidiEngine.cachedAppContext
        ctx?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()
            ?.putBoolean(KEY_GM_ENABLED, enabled)?.apply()
        if (enabled) {
            if (EngineEarMidiEngine.seqPlaying) {
                syncSequencerPlayback(seekToActiveBank = true)
            }
        } else {
            stopGmPlayerOnly()
            if (EngineEarMidiEngine.seqPlaying) {
                EngineEarMidiEngine.ensureRenderThreadRunning()
                wakeMidiDspThreadNow()
            }
        }
        EngineEarMidiEngine.publishBus()
        return gmWavetableEnabled
    }

    fun toggleGmWavetableMode(context: Context? = null): Boolean =
        setGmWavetableEnabled(!gmWavetableEnabled, context)

    fun notifyPatternOrTransportEdited() {
        if (internalBankSyncInProgress || !gmWavetableEnabled || !EngineEarMidiEngine.seqPlaying) return
        if (EngineEarMidiEngine.cachedAppContext == null) return
        mainHandler.removeCallbacks(hotReloadRunnable)
        mainHandler.postDelayed(hotReloadRunnable, HOT_RELOAD_DEBOUNCE_MS)
    }

    fun onBankSelectedByUser(bankIdx: Int) {
        if (internalBankSyncInProgress || !isActivelyDrivingAudio() || encodedSinglePageMode) return
        val mp = synchronized(playerLock) { activePlayer } ?: return
        val safeBank = bankIdx.coerceIn(0, (encodedBankCount - 1).coerceAtLeast(0))
        val targetMs = (safeBank * EngineEarMidiEngine.TOTAL_STEPS * stepMs).roundToInt()
        runCatching {
            val dur = mp.duration
            mp.seekTo(if (dur > 0) targetMs.coerceIn(0, (dur - 50).coerceAtLeast(0)) else targetMs)
            lastDispatchedStep = -1
        }
    }

    fun stopGmPlayerOnly() {
        mainHandler.removeCallbacks(hotReloadRunnable)
        mainHandler.removeCallbacks(uiSyncRunnable)
        val oldMp: MediaPlayer?
        val oldVis: Visualizer?
        synchronized(playerLock) {
            gmDrivingSequencer = false
            oldMp = activePlayer
            oldVis = activeVisualizer
            activePlayer = null
            activeVisualizer = null
            lastDispatchedStep = -1
        }
        runCatching { oldVis?.enabled = false }
        runCatching { oldVis?.release() }
        runCatching { oldMp?.stop() }
        runCatching { oldMp?.release() }
    }

    fun syncSequencerPlayback(seekToActiveBank: Boolean = true): Boolean {
        val eng = EngineEarMidiEngine
        if (!eng.seqPlaying || !gmWavetableEnabled) {
            stopGmPlayerOnly()
            return false
        }
        val ctx = eng.cachedAppContext ?: return false
        restorePrefsIfNeeded(ctx)
        if (!gmWavetableEnabled) {
            stopGmPlayerOnly()
            return false
        }

        val prevBank: Int
        val prevLocalStep: Int
        val singlePage: Boolean
        val pageIdx: Int
        val bpmNow: Int
        val isLoopingSong: Boolean
        val snapshots: List<MidiPatternSnapshot>
        synchronized(eng) {
            if (eng.banksInitialized) {
                eng.saveWorkingBuffersToBank(eng.activeSongBank)
            }
            prevBank = eng.activeSongBank.coerceIn(0, EngineEarMidiEngine.MAX_SONG_BANKS - 1)
            prevLocalStep = eng.currentStep.get().coerceIn(0, EngineEarMidiEngine.TOTAL_STEPS - 1)
            singlePage = (eng.loopMode == EngineEarMidiEngine.MidiLoopMode.LOOP_PAGE) || !eng.chainAll4Pages
            pageIdx = eng.activePage.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1)
            bpmNow = eng.bpm.coerceIn(55, 210)
            isLoopingSong = (eng.loopMode != EngineEarMidiEngine.MidiLoopMode.ONE_SHOT)
            snapshots = if (singlePage) {
                listOf(buildSinglePageTiledSnapshot(eng.capturePatternSnapshot(), pageIdx))
            } else {
                val cnt = if (eng.banksInitialized) eng.activeBankCountForSong().coerceIn(1, EngineEarMidiEngine.MAX_SONG_BANKS) else 1
                (0 until cnt).map { b -> if (eng.banksInitialized) eng.captureBankSnapshot(b) else eng.capturePatternSnapshot() }
            }
        }

        val targetStepMs = 60_000.0 / (bpmNow * 4.0)
        val ok = runCatching {
            val encoded = SenviaMidiCodec.encodeMultiBank(snapshots)
            val nextSlot = (cacheSlot + 1) and 1
            val outFile = File(ctx.cacheDir, "senvia_gm_live_$nextSlot.mid")
            FileOutputStream(outFile).use { fos ->
                fos.write(encoded)
                fos.fd.sync()
            }

            val nextMp = MediaPlayer()
            nextMp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            nextMp.setDataSource(outFile.absolutePath)
            nextMp.prepare()
            nextMp.isLooping = isLoopingSong
            nextMp.setOnCompletionListener { finished ->
                if (!finished.isLooping && activePlayer === finished) {
                    stopGmPlayerOnly()
                    EngineEarMidiEngine.seqPlaying = false
                    EngineEarMidiEngine.publishBus()
                }
            }

            val durMs = nextMp.duration.coerceAtLeast(250)
            val startStep = when {
                singlePage && seekToActiveBank -> 0
                singlePage -> prevLocalStep % EngineEarMidiEngine.STEPS_PER_PAGE
                seekToActiveBank -> prevBank.coerceIn(0, (snapshots.size - 1).coerceAtLeast(0)) * EngineEarMidiEngine.TOTAL_STEPS
                else -> prevBank.coerceIn(0, (snapshots.size - 1).coerceAtLeast(0)) * EngineEarMidiEngine.TOTAL_STEPS + prevLocalStep
            }
            val startMs = (startStep * targetStepMs).roundToInt().coerceIn(0, (durMs - 50).coerceAtLeast(0))
            if (startMs > 0) nextMp.seekTo(startMs)
            nextMp.start()

            val nextVis = runCatching {
                val sid = nextMp.audioSessionId
                if (sid != 0) {
                    Visualizer(sid).apply {
                        val cap = Visualizer.getCaptureSizeRange().getOrNull(1)?.coerceIn(128, 1024) ?: 256
                        captureSize = cap
                        val rate = Visualizer.getMaxCaptureRate().coerceIn(8000, 20000)
                        setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                            override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, sr: Int) = Unit
                            override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, sr: Int) {
                                if (fft != null && !EngineEarBridge.isCapturing) {
                                    val b = SenviaPlaybackSpectrumBus.ingestVisualizerFft(fft, fft.size, sr)
                                    EngineEarBridge.pushVisualizerSpectrumToLatest(b, SenviaPlaybackSpectrumBus.latestRmsPermille)
                                }
                            }
                        }, rate, false, true)
                        enabled = true
                    }
                } else null
            }.getOrNull()

            val oldMp: MediaPlayer?
            val oldVis: Visualizer?
            synchronized(playerLock) {
                oldMp = activePlayer
                oldVis = activeVisualizer
                activePlayer = nextMp
                activeVisualizer = nextVis
                cacheSlot = nextSlot
                encodedBpm = bpmNow
                encodedBankCount = snapshots.size.coerceAtLeast(1)
                encodedSinglePageMode = singlePage
                encodedSinglePageIdx = pageIdx
                stepMs = targetStepMs
                gmDrivingSequencer = true
                lastDispatchedStep = -1
            }
            runCatching { oldVis?.enabled = false }
            runCatching { oldVis?.release() }
            runCatching { oldMp?.stop() }
            runCatching { oldMp?.release() }
            mainHandler.removeCallbacks(uiSyncRunnable)
            mainHandler.post(uiSyncRunnable)
            true
        }.getOrDefault(false)

        if (!ok) {
            stopGmPlayerOnly()
            eng.ensureRenderThreadRunning()
            wakeMidiDspThreadNow()
        }
        eng.publishBus()
        return ok
    }

    private fun buildSinglePageTiledSnapshot(src: MidiPatternSnapshot, pageIdx: Int): MidiPatternSnapshot {
        val pOff = pageIdx.coerceIn(0, EngineEarMidiEngine.NUM_PAGES - 1) * EngineEarMidiEngine.STEPS_PER_PAGE
        val drums = Array(8) { v ->
            BooleanArray(EngineEarMidiEngine.TOTAL_STEPS) { st -> src.drumGrid[v][pOff + (st % 16)] }
        }
        val dVel = Array(8) { v ->
            FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { st -> src.drumVelocities[v][pOff + (st % 16)] }
        }
        val notes = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { l ->
            IntArray(EngineEarMidiEngine.TOTAL_STEPS) { st -> src.synthLayerNotes[l][pOff + (st % 16)] }
        }
        val gates = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { l ->
            IntArray(EngineEarMidiEngine.TOTAL_STEPS) { st -> src.synthLayerStepGates[l][pOff + (st % 16)] }
        }
        val pageInsts = Array(EngineEarMidiEngine.SYNTH_VOICE_COUNT) { l ->
            Array(EngineEarMidiEngine.NUM_PAGES) { src.pageLayerInstruments[l][pageIdx] }
        }
        val cutoffs = FloatArray(EngineEarMidiEngine.TOTAL_STEPS) { st -> src.stepCutoffNorm[pOff + (st % 16)] }
        return MidiPatternSnapshot(
            activeInstrument = src.activeInstrument,
            activeDrumKit = src.activeDrumKit,
            pageInstrumentsIn = pageInsts[0],
            bpm = src.bpm,
            arpMode = src.arpMode,
            cutoffLaneEnabled = src.cutoffLaneEnabled,
            drumGridIn = drums,
            synthNotesIn = notes[0],
            stepCutoffNormIn = cutoffs,
            synthLayerNotesIn = notes,
            pageLayerInstrumentsIn = pageInsts,
            synthLayerVoicingIn = src.synthLayerVoicing,
            synthLayerMutedIn = src.synthLayerMuted,
            synthLayerVolumeIn = src.synthLayerVolume,
            sidechainAmountIn = src.sidechainAmount,
            synthLayerStepGatesIn = gates,
            drumVelocitiesIn = dVel,
            swingPercentIn = src.swingPercent,
        )
    }

    private fun pushEstimatedSpectrumFrame(eng: EngineEarMidiEngine, localStep: Int) {
        val st = localStep.coerceIn(0, EngineEarMidiEngine.TOTAL_STEPS - 1)
        var energySum = 0
        for (i in 0 until 16) {
            synthSpectrum16[i] = (synthSpectrum16[i] * 7) / 10
        }
        if (eng.pattern[0][st]) { synthSpectrum16[0] = 860; synthSpectrum16[1] = 740 }
        if (eng.pattern[1][st] || eng.pattern[4][st]) { synthSpectrum16[5] = 720; synthSpectrum16[8] = 680; synthSpectrum16[11] = 620 }
        if (eng.pattern[2][st] || eng.pattern[3][st]) { synthSpectrum16[13] = 640; synthSpectrum16[14] = 560; synthSpectrum16[15] = 480 }
        for (l in 0 until EngineEarMidiEngine.SYNTH_VOICE_COUNT) {
            if (eng.synthLayerMuted[l]) continue
            val n = eng.synthLayerNotes[l][st]
            if (n in 12..108) {
                val bin = ((n - 28) / 4).coerceIn(1, 14)
                val amp = if (l == 2) 840 else 690
                synthSpectrum16[bin] = maxOf(synthSpectrum16[bin], amp)
                if (bin > 0) synthSpectrum16[bin - 1] = maxOf(synthSpectrum16[bin - 1], amp / 2)
                if (bin < 15) synthSpectrum16[bin + 1] = maxOf(synthSpectrum16[bin + 1], amp / 2)
            }
        }
        for (v in synthSpectrum16) energySum += abs(v)
        val rms = (energySum / 16).coerceIn(0, 999)
        EngineEarBridge.pushVisualizerSpectrumToLatest(synthSpectrum16, rms)
    }
}
