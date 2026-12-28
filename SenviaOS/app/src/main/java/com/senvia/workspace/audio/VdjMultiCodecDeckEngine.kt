package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.Equalizer
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unified Multi-Codec VDJ Deck Session Engine:
 *  - Tier 1: Hardware/C2 MediaPlayer for MP3, OGG, OPUS, FLAC, M4A, AAC, MP4, MKV, WEBM, MOV, 3GP, TS, OGV, WMV
 *    with strict audio-only hasVideo gating + automatic OnErrorListener fallback to Tier 2 MediaCodec.
 *  - Tier 2: MediaExtractor + MediaCodec + Vdj3BandIsolatorDsp + AudioTrack.
 *  - Tier 3: Zero-dependency streaming demuxers for RIFF AVI (MJPG/RGB/YUY2/MPEG-4/H.264),
 *    FLV (H.264+AAC/MP3), Extended WAV / AIFF / AU, and MIDI SMF.
 *  - Tier 4: Native C11 MPEG-1 / MPEG-2 PS & ES + MP2 Audio Decoder (`libsenviapty.so`).
 */
enum class VdjDeckVisualMode(val shaderCode: Float) {
    IDLE_SYNTH(0f),
    OES_HARDWARE_VIDEO(1f),
    SOFT_RGBA_VIDEO(2f),
    AUDIO_VINYL_PLATTER(3f),
}

class VdjSoftFrame(
    val width: Int,
    val height: Int,
    val rgbaBuffer: ByteBuffer,
    val isCoverArt: Boolean = false,
)

class Vdj3BandIsolatorDsp(private val sampleRate: Int = 44100) {
    private var b0L = 1f; private var b1L = 0f; private var b2L = 0f; private var a1L = 0f; private var a2L = 0f
    private var b0M = 1f; private var b1M = 0f; private var b2M = 0f; private var a1M = 0f; private var a2M = 0f
    private var b0H = 1f; private var b1H = 0f; private var b2H = 0f; private var a1H = 0f; private var a2H = 0f

    private var z1LL = 0f; private var z2LL = 0f; private var z1LR = 0f; private var z2LR = 0f
    private var z1ML = 0f; private var z2ML = 0f; private var z1MR = 0f; private var z2MR = 0f
    private var z1HL = 0f; private var z2HL = 0f; private var z1HR = 0f; private var z2HR = 0f

    private var lastLow = -1f; private var lastMid = -1f; private var lastHigh = -1f

    private var spectrumDecimator: Int = 0
    private var monoProbeBuf: ShortArray = ShortArray(1024)

    @Volatile var latestRms01: Float = 0f
        private set
    val latestBands16: IntArray = IntArray(16)

    private fun updateCoeffsIfNeeded(low01: Float, mid01: Float, high01: Float) {
        if (abs(low01 - lastLow) < 0.01f && abs(mid01 - lastMid) < 0.01f && abs(high01 - lastHigh) < 0.01f) return
        lastLow = low01; lastMid = mid01; lastHigh = high01
        val sr = sampleRate.toDouble().coerceIn(8000.0, 192000.0)

        fun gainDb(lvl01: Float): Double = when {
            lvl01 <= 0.01f -> -30.0
            lvl01 < 0.5f -> (lvl01 - 0.5) * 32.0
            else -> (lvl01 - 0.5) * 18.0
        }

        // Low shelf @ 240 Hz
        run {
            val a = 10.0.pow(gainDb(low01) / 40.0)
            val w0 = 2.0 * PI * 240.0 / sr
            val cs = cos(w0); val alpha = sin(w0) * 0.7071
            val sa = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cs + sa
            b0L = (a * ((a + 1.0) - (a - 1.0) * cs + sa) / a0).toFloat()
            b1L = (2.0 * a * ((a - 1.0) - (a + 1.0) * cs) / a0).toFloat()
            b2L = (a * ((a + 1.0) - (a - 1.0) * cs - sa) / a0).toFloat()
            a1L = (-2.0 * ((a - 1.0) + (a + 1.0) * cs) / a0).toFloat()
            a2L = (((a + 1.0) + (a - 1.0) * cs - sa) / a0).toFloat()
        }
        // Mid peaking @ 950 Hz
        run {
            val a = 10.0.pow(gainDb(mid01) / 40.0)
            val w0 = 2.0 * PI * 950.0 / sr
            val cs = cos(w0); val alpha = sin(w0) / (2.0 * 0.85)
            val a0 = 1.0 + alpha / a
            b0M = ((1.0 + alpha * a) / a0).toFloat()
            b1M = ((-2.0 * cs) / a0).toFloat()
            b2M = ((1.0 - alpha * a) / a0).toFloat()
            a1M = ((-2.0 * cs) / a0).toFloat()
            a2M = ((1.0 - alpha / a) / a0).toFloat()
        }
        // High shelf @ 3200 Hz
        run {
            val a = 10.0.pow(gainDb(high01) / 40.0)
            val w0 = 2.0 * PI * 3200.0 / sr
            val cs = cos(w0); val alpha = sin(w0) * 0.7071
            val sa = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cs + sa
            b0H = (a * ((a + 1.0) + (a - 1.0) * cs + sa) / a0).toFloat()
            b1H = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cs) / a0).toFloat()
            b2H = (a * ((a + 1.0) + (a - 1.0) * cs - sa) / a0).toFloat()
            a1H = (2.0 * ((a - 1.0) - (a + 1.0) * cs) / a0).toFloat()
            a2H = (((a + 1.0) - (a - 1.0) * cs - sa) / a0).toFloat()
        }
    }

    fun processInterleavedPcm16InPlace(
        pcm: ShortArray,
        sampleCount: Int,
        channels: Int,
        strip: VdjChannelStripState,
        gainLinear: Float,
    ) {
        val n = min(sampleCount, pcm.size)
        if (n <= 0) return
        val low01 = strip.effectiveLowLevel01()
        val mid01 = strip.effectiveMidLevel01()
        val high01 = strip.effectiveHighLevel01()
        val killAll = strip.cutoffSwitchActive || (low01 <= 0.01f && mid01 <= 0.01f && high01 <= 0.01f)
        updateCoeffsIfNeeded(low01, mid01, high01)

        var sumSq = 0.0
        var lowAcc = 0.0; var midAcc = 0.0; var highAcc = 0.0
        var prevMono = 0f
        val step = if (channels == 2) 2 else 1
        val effGain = if (killAll) 0f else gainLinear.coerceIn(0f, 1.5f)
        val bypassEq = abs(low01 - 0.5f) < 0.02f && abs(mid01 - 0.5f) < 0.02f && abs(high01 - 0.5f) < 0.02f

        var i = 0
        while (i < n) {
            var xL = pcm[i] / 32768f
            var xR = if (step == 2 && i + 1 < n) pcm[i + 1] / 32768f else xL
            if (!bypassEq) {
                // Low shelf
                val yLL = b0L * xL + z1LL; z1LL = b1L * xL - a1L * yLL + z2LL; z2LL = b2L * xL - a2L * yLL
                val yLR = b0L * xR + z1LR; z1LR = b1L * xR - a1L * yLR + z2LR; z2LR = b2L * xR - a2L * yLR
                // Mid peak
                val yML = b0M * yLL + z1ML; z1ML = b1M * yLL - a1M * yML + z2ML; z2ML = b2M * yLL - a2M * yML
                val yMR = b0M * yLR + z1MR; z1MR = b1M * yLR - a1M * yMR + z2MR; z2MR = b2M * yLR - a2M * yMR
                // High shelf
                val yHL = b0H * yML + z1HL; z1HL = b1H * yML - a1H * yHL + z2HL; z2HL = b2H * yML - a2H * yHL
                val yHR = b0H * yMR + z1HR; z1HR = b1H * yMR - a1H * yHR + z2HR; z2HR = b2H * yMR - a2H * yHR
                xL = yHL; xR = yHR
            }
            val mono = (xL + xR) * 0.5f
            val diff = mono - prevMono
            prevMono = mono
            lowAcc += (mono * mono).toDouble()
            midAcc += abs(mono).toDouble()
            highAcc += (diff * diff).toDouble()

            val oL = (xL * effGain).coerceIn(-0.98f, 0.98f)
            val oR = (xR * effGain).coerceIn(-0.98f, 0.98f)
            sumSq += ((oL * oL + oR * oR) * 0.5f).toDouble()
            pcm[i] = (oL * 32767f).toInt().toShort()
            if (step == 2 && i + 1 < n) pcm[i + 1] = (oR * 32767f).toInt().toShort()
            i += step
        }
        val frames = max(1, n / step).toDouble()
        latestRms01 = (sqrt(sumSq / frames) * 2.1).toFloat().coerceIn(0f, 1f)
        if (((spectrumDecimator++) and 3) == 0 && frames >= 64) {
            val mLen = min(1024, (n / step).coerceAtLeast(1))
            if (monoProbeBuf.size < mLen) monoProbeBuf = ShortArray(mLen)
            var mi = 0
            var pi = 0
            while (mi < mLen && pi < n) {
                monoProbeBuf[mi++] = pcm[pi]
                pi += step
            }
            SenviaLiveAudioEqProcessor.computeExactBands16(monoProbeBuf, mLen, sampleRate, latestBands16)
            for (b in 0 until 16) {
                latestBands16[b] = (latestBands16[b] * effGain).roundToInt().coerceIn(0, 1000)
            }
            if (!EngineEarBridge.isCapturing) {
                SenviaPlaybackSpectrumBus.publishExternalBands16(latestBands16, (latestRms01 * 1000f).roundToInt())
                EngineEarVdjController.ingest16BandSpectrum(latestBands16)
            }
        } else {
            val bEnergy = (sqrt(lowAcc / frames) * 2.4).toFloat().coerceIn(0f, 1f)
            val mEnergy = ((midAcc / frames) * 2.6).toFloat().coerceIn(0f, 1f)
            val hEnergy = (sqrt(highAcc / frames) * 2.8).toFloat().coerceIn(0f, 1f)
            for (b in 0 until 16) {
                val v = when {
                    b < 4 -> bEnergy * (1.0f - b * 0.08f)
                    b < 11 -> mEnergy * (0.95f - abs(b - 7) * 0.07f)
                    else -> hEnergy * (0.90f - (b - 11) * 0.08f)
                }
                latestBands16[b] = (v * effGain * 1000f).roundToInt().coerceIn(0, 1000)
            }
        }
    }

    fun reset() {
        z1LL = 0f; z2LL = 0f; z1LR = 0f; z2LR = 0f
        z1ML = 0f; z2ML = 0f; z1MR = 0f; z2MR = 0f
        z1HL = 0f; z2HL = 0f; z1HR = 0f; z2HR = 0f
        latestRms01 = 0f
    }
}

object VdjTrackEnvelopeScanner {
    data class TrackEnvelopeMeta(
        val coverArt: VdjSoftFrame?,
        val titleHint: String,
        val detectedBpm: Float?,
        val energyBins256: FloatArray,
        val firstDownbeatMs: Long = 0L,
        val bpmConfidence01: Float = 0f,
        val bpmSourceTag: String = "",
    )

    fun scanFast(file: File, onDone: (TrackEnvelopeMeta) -> Unit) {
        Thread({
            var artFrame: VdjSoftFrame? = null
            var title = ""
            var bpm: Float? = null
            var firstDownbeatMs = 0L
            var bpmConf = 0f
            var bpmSrc = ""
            runCatching {
                val mmr = MediaMetadataRetriever()
                mmr.setDataSource(file.absolutePath)
                title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty()
                val rawArt = mmr.embeddedPicture
                if (rawArt != null && rawArt.size > 64) {
                    val rawBmp = BitmapFactory.decodeByteArray(rawArt, 0, rawArt.size)
                    if (rawBmp != null) {
                        val scaled = Bitmap.createScaledBitmap(rawBmp, 256, 256, true)
                        if (scaled !== rawBmp) rawBmp.recycle()
                        val argb = if (scaled.config == Bitmap.Config.ARGB_8888) scaled else scaled.copy(Bitmap.Config.ARGB_8888, false)
                        if (argb !== scaled) scaled.recycle()
                        val buf = ByteBuffer.allocateDirect(256 * 256 * 4)
                        argb.copyPixelsToBuffer(buf)
                        buf.position(0)
                        argb.recycle()
                        artFrame = VdjSoftFrame(256, 256, buf, isCoverArt = true)
                    }
                }
                mmr.release()
            }
            val hintBpm = VdjAudioBpmDetector.parseBpmHintFromText(title)
                ?: VdjAudioBpmDetector.parseBpmHintFromText(file.nameWithoutExtension)

            val bins = FloatArray(256) { 0.22f }
            val extLower = file.extension.lowercase(Locale.US)
            var analyzedViaPcm = false
            // Fast direct PCM onset-flux BPM + waveform scan for WAV / AIFF / AU files
            if (extLower in setOf("wav", "wave", "aif", "aiff", "aifc", "au", "snd")) {
                runCatching {
                    UniversalPcmAudioDemuxer(file).use { d ->
                        val sr = d.sampleRate.coerceIn(8000, 96000)
                        val ch = d.channels.coerceIn(1, 2)
                        val durMs = d.durationMs.coerceAtLeast(1000L)
                        val targetWinSec = 18.0
                        val startMs = if (durMs > 28_000L) (durMs * 0.15).toLong() else 0L
                        val downFactor = max(1, sr / 11025)
                        val effSr = sr / downFactor
                        val maxMono = (effSr * targetWinSec).toInt().coerceIn(effSr * 4, 240_000)
                        val mono = ShortArray(maxMono)
                        var monoPos = 0
                        d.seekMs(startMs)
                        var frameIdx = 0
                        while (monoPos < maxMono) {
                            val chunk = d.readNextPcm16(8192) ?: break
                            if (chunk.isEmpty()) break
                            var i = 0
                            while (i < chunk.size && monoPos < maxMono) {
                                if (frameIdx % downFactor == 0) {
                                    mono[monoPos++] = chunk[i]
                                }
                                frameIdx++
                                i += ch
                            }
                            val progressMs = startMs + ((frameIdx.toDouble() / sr.toDouble()) * 1000.0).toLong()
                            val bIdx = ((progressMs.toDouble() / durMs.toDouble()) * 255.0).toInt().coerceIn(0, 255)
                            var acc = 0.0
                            val cCnt = min(256, chunk.size)
                            for (k in 0 until cCnt) {
                                val sv = chunk[k] / 32768.0
                                acc += sv * sv
                            }
                            bins[bIdx] = (sqrt(acc / max(1, cCnt)) * 2.4).toFloat().coerceIn(0.05f, 1.0f)
                        }
                        if (monoPos >= effSr * 4) {
                            analyzedViaPcm = true
                            val res = VdjAudioBpmDetector.detectFromMonoPcm16(mono, monoPos, effSr, startMs)
                            if (res != null) {
                                bpm = res.bpm
                                firstDownbeatMs = res.firstDownbeatMs
                                bpmConf = res.confidence01
                                bpmSrc = res.sourceTag
                            }
                        }
                    }
                }
            }

            // Contiguous mid-track MediaExtractor + MediaCodec decode for MP3/OGG/FLAC/M4A/MP4/MKV/etc.
            if (!analyzedViaPcm) {
                var ex: MediaExtractor? = null
                var dec: MediaCodec? = null
                runCatching {
                    ex = MediaExtractor().apply { setDataSource(file.absolutePath) }
                    val ext = ex!!
                    var aIdx = -1
                    var fmt: MediaFormat? = null
                    for (i in 0 until ext.trackCount) {
                        val f = ext.getTrackFormat(i)
                        if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                            aIdx = i; fmt = f; break
                        }
                    }
                    if (aIdx >= 0 && fmt != null) {
                        ext.selectTrack(aIdx)
                        val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                        val sr = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8000, 96000) else 44100
                        val ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2) else 2
                        val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L) else 1_000_000L
                        val startUs = if (durUs > 28_000_000L) (durUs * 0.15).toLong() else 0L
                        if (startUs > 0L) ext.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        val downFactor = max(1, sr / 11025)
                        val effSr = sr / downFactor
                        val maxMono = (effSr * 16.0).toInt().coerceIn(effSr * 4, 200_000)
                        val mono = ShortArray(maxMono)
                        var monoPos = 0
                        var frameIdx = 0

                        dec = MediaCodec.createDecoderByType(mime).apply {
                            configure(fmt, null, null, 0)
                            start()
                        }
                        val info = MediaCodec.BufferInfo()
                        var inEos = false
                        var iter = 0
                        val maxIters = 1200
                        while (iter < maxIters && monoPos < maxMono) {
                            iter++
                            if (!inEos) {
                                val inIdx = dec!!.dequeueInputBuffer(2_000)
                                if (inIdx >= 0) {
                                    val ib = dec!!.getInputBuffer(inIdx)
                                    val sz = if (ib != null) ext.readSampleData(ib, 0) else -1
                                    if (sz < 0) {
                                        dec!!.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        inEos = true
                                    } else {
                                        dec!!.queueInputBuffer(inIdx, 0, sz, ext.sampleTime.coerceAtLeast(0L), 0)
                                        ext.advance()
                                    }
                                }
                            }
                            val outIdx = dec!!.dequeueOutputBuffer(info, 2_000)
                            if (outIdx >= 0) {
                                val ob = dec!!.getOutputBuffer(outIdx)
                                if (ob != null && info.size >= 4) {
                                    ob.position(info.offset)
                                    ob.limit(info.offset + info.size)
                                    val sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val avail = sb.remaining()
                                    var acc = 0.0
                                    val cnt = min(256, avail)
                                    for (k in 0 until cnt) {
                                        val s = sb.get(k) / 32768.0
                                        acc += s * s
                                    }
                                    val rms = (sqrt(acc / max(1, cnt)) * 2.4).toFloat().coerceIn(0.05f, 1.0f)
                                    val bin = ((info.presentationTimeUs.toDouble() / durUs.toDouble()) * 255.0).toInt().coerceIn(0, 255)
                                    bins[bin] = rms

                                    var k = 0
                                    while (k < avail && monoPos < maxMono) {
                                        if (frameIdx % downFactor == 0) {
                                            mono[monoPos++] = sb.get(k)
                                        }
                                        frameIdx++
                                        k += ch
                                    }
                                }
                                dec!!.releaseOutputBuffer(outIdx, false)
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                            }
                        }
                        if (monoPos >= effSr * 4) {
                            val res = VdjAudioBpmDetector.detectFromMonoPcm16(mono, monoPos, effSr, startUs / 1000L)
                            if (res != null) {
                                bpm = res.bpm
                                firstDownbeatMs = res.firstDownbeatMs
                                bpmConf = res.confidence01
                                bpmSrc = res.sourceTag
                            }
                        }
                    }
                }
                runCatching { dec?.stop(); dec?.release() }
                runCatching { ex?.release() }
            }

            // Smooth unvisited envelope bins linearly for responsive scrubbing visuals
            var lastV = bins[0]
            for (i in 1 until 256) {
                if (bins[i] == 0.22f) bins[i] = lastV * 0.96f else lastV = bins[i]
            }
            if (bpm == null && hintBpm != null) {
                bpm = hintBpm
                bpmConf = 0.72f
                bpmSrc = "TAG"
            }
            onDone(TrackEnvelopeMeta(artFrame, title, bpm, bins, firstDownbeatMs, bpmConf, bpmSrc))
        }, "vdj-env-scan").apply { isDaemon = true; start() }
    }
}

class VdjMultiCodecDeckSession(val isDeckA: Boolean) {

    @Volatile var loadedFile: File? = null
    @Volatile var loadedTitle: String = if (isDeckA) "DECK A • Ready" else "DECK B • Ready"
    @Volatile var codecBadge: String = "READY"
    @Volatile var visualMode: VdjDeckVisualMode = VdjDeckVisualMode.IDLE_SYNTH
    @Volatile var isPlaying: Boolean = false
    @Volatile var isLoaded: Boolean = false
    @Volatile var hasVideo: Boolean = false
    @Volatile var videoWidth: Int = 16
    @Volatile var videoHeight: Int = 9
    @Volatile var durationMs: Long = 0L
    @Volatile var framesDecoded: Long = 0L
    @Volatile var currentEnergy01: Float = 0f
    @Volatile var envelopeBins256: FloatArray? = null
    @Volatile var detectedTrackBpm: Float? = null
    @Volatile var detectedDownbeatMs: Long = 0L
    @Volatile var detectedBpmSource: String = ""
    @Volatile var playbackRate: Float = 1.0f
    @Volatile var gainLinear: Float = 0.85f
    @Volatile var latestBands16: IntArray = IntArray(16)

    @Volatile private var currentPositionMs: Long = 0L
    @Volatile private var activeSurface: Surface? = null
    @Volatile private var activeVideoCodec: MediaCodec? = null
    private val surfaceSwapLock = Any()
    private var placeholderTex: android.graphics.SurfaceTexture? = null
    private var placeholderSurf: Surface? = null
    @Volatile private var player: MediaPlayer? = null
    @Volatile private var equalizer: Equalizer? = null
    @Volatile private var audioTrackRef: AudioTrack? = null
    @Volatile private var pendingSoftFrame: VdjSoftFrame? = null
    @Volatile private var activeCoverArtFrame: VdjSoftFrame? = null
    private val sessionGen = AtomicLong(0L)
    private val seekReqMs = AtomicLong(-1L)
    private val pausedFlag = AtomicBoolean(false)
    @Volatile private var workerThread: Thread? = null
    private val isolatorDsp = Vdj3BandIsolatorDsp(44100)
    @Volatile private var activeTierName: String = "NONE"

    private fun targetVideoSurface(): Surface = synchronized(surfaceSwapLock) {
        val cur = activeSurface
        if (cur != null && cur.isValid) return@synchronized cur
        val existing = placeholderSurf
        if (existing != null && existing.isValid) return@synchronized existing
        val tex = android.graphics.SurfaceTexture(false)
        val surf = Surface(tex)
        placeholderTex = tex
        placeholderSurf = surf
        surf
    }

    fun currentStrip(): VdjChannelStripState =
        if (isDeckA) EngineEarVdjController.channelA else EngineEarVdjController.channelB

    fun pollPendingSoftFrame(): VdjSoftFrame? {
        val f = pendingSoftFrame
        pendingSoftFrame = null
        return f
    }

    fun positionMs(): Long {
        val mp = player
        if (mp != null) {
            return runCatching { mp.currentPosition.toLong().coerceAtLeast(0L) }.getOrDefault(currentPositionMs)
        }
        return currentPositionMs.coerceAtLeast(0L)
    }

    fun attachSurface(surface: Surface?) = synchronized(surfaceSwapLock) {
        activeSurface = surface
        // CRITICAL: Never attach a video surface to an audio-only MediaPlayer (avoids producer lockout)!
        val mp = player
        if (mp != null && hasVideo && visualMode == VdjDeckVisualMode.OES_HARDWARE_VIDEO) {
            runCatching { mp.setSurface(if (surface != null && surface.isValid) surface else null) }
        }
        activeVideoCodec?.let { vc ->
            val tgt = targetVideoSurface()
            runCatching { vc.setOutputSurface(tgt) }
        }
    }

    fun loadFile(context: Context, file: File, onReady: (String) -> Unit) {
        release()
        val gen = sessionGen.incrementAndGet()
        loadedFile = file
        pausedFlag.set(false)
        framesDecoded = 0L
        currentPositionMs = 0L
        envelopeBins256 = null
        detectedTrackBpm = null
        detectedDownbeatMs = 0L
        detectedBpmSource = ""
        activeCoverArtFrame = null
        isolatorDsp.reset()

        val sig = VdjMediaFormatCatalog.probeMediaSignature(file)
        codecBadge = sig.badge
        val shortName = file.name.take(16)
        loadedTitle = "${if (isDeckA) "A" else "B"} [${sig.badge}]: $shortName"

        VdjTrackEnvelopeScanner.scanFast(file) { meta ->
            if (sessionGen.get() == gen) {
                envelopeBins256 = meta.energyBins256
                if (meta.coverArt != null && !hasVideo) {
                    activeCoverArtFrame = meta.coverArt
                    pendingSoftFrame = meta.coverArt
                }
                val dBpm = meta.detectedBpm
                if (dBpm != null && dBpm in 55f..210f) {
                    detectedTrackBpm = dBpm
                    detectedDownbeatMs = meta.firstDownbeatMs
                    detectedBpmSource = meta.bpmSourceTag.ifBlank { "AUTO" }
                    val strip = currentStrip()
                    strip.baseBpm = dBpm
                    strip.phaseOffsetMs = meta.firstDownbeatMs
                    if (isDeckA) {
                        EngineEarVdjController.beatChop.loopStartMsA = meta.firstDownbeatMs
                    } else {
                        EngineEarVdjController.beatChop.loopStartMsB = meta.firstDownbeatMs
                    }
                    if (SenviaMasterBeatClock.vdjToMidiTempoLink && (isDeckA || !EngineEarVdjController.deckSessionA.isLoaded)) {
                        SenviaMasterBeatClock.syncMidiAndAvToBpm(strip.effectiveBpm)
                    }
                    EngineEarVdjController.publishBusState()
                    EngineEarVdjController.onUiStateChangedListener?.invoke()
                }
            }
        }

        when {
            sig.kind == VdjMediaFormatCatalog.ContainerKind.RIFF_AVI -> {
                startAviWorker(gen, file, onReady)
            }
            sig.kind == VdjMediaFormatCatalog.ContainerKind.MPEG_PS_OR_ES -> {
                if (SenviaNativeMpegCodecBridge.isLoaded && !hasDeviceDecoder("video/mpeg2") && !hasDeviceDecoder("video/mpeg")) {
                    startNativeMpegWorker(gen, file, onReady)
                } else if (SenviaNativeMpegCodecBridge.isLoaded) {
                    startNativeMpegWorker(gen, file, onReady)
                } else {
                    startTier1MediaPlayer(gen, file, sig, onReady)
                }
            }
            sig.kind == VdjMediaFormatCatalog.ContainerKind.FLV_CONTAINER -> {
                startFlvWorker(gen, file, onReady)
            }
            sig.kind == VdjMediaFormatCatalog.ContainerKind.FORM_AIFF ||
                sig.kind == VdjMediaFormatCatalog.ContainerKind.SUN_AU -> {
                startUniversalPcmWorker(gen, file, sig.badge, onReady)
            }
            sig.kind == VdjMediaFormatCatalog.ContainerKind.RIFF_WAV -> {
                val useExt = runCatching {
                    UniversalPcmAudioDemuxer(file).use { d -> d.formatTag != 1 || d.bitsPerSample != 16 }
                }.getOrDefault(false)
                if (useExt) startUniversalPcmWorker(gen, file, "WAV-EXT", onReady)
                else startTier1MediaPlayer(gen, file, sig, onReady)
            }
            else -> {
                startTier1MediaPlayer(gen, file, sig, onReady)
            }
        }
    }

    private fun hasDeviceDecoder(mime: String): Boolean = runCatching {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        list.codecInfos.any { ci -> !ci.isEncoder && ci.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
    }.getOrDefault(false)

    private fun startTier1MediaPlayer(
        gen: Long,
        file: File,
        sig: VdjMediaFormatCatalog.ProbedMediaSignature,
        onReady: (String) -> Unit,
    ) {
        activeTierName = "TIER1_MP"
        var probedVideo = sig.likelyHasVideo
        var pw = 0; var ph = 0; var rot = 0
        runCatching {
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(file.absolutePath)
            val hv = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            probedVideo = hv.equals("yes", ignoreCase = true)
            pw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            ph = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (dur > 0L) durationMs = dur
            mmr.release()
        }
        hasVideo = probedVideo && (pw > 0 || sig.kind.isContainerVideo)
        visualMode = if (hasVideo) VdjDeckVisualMode.OES_HARDWARE_VIDEO else VdjDeckVisualMode.AUDIO_VINYL_PLATTER
        if (pw > 0 && ph > 0) {
            videoWidth = if (rot == 90 || rot == 270) ph else pw
            videoHeight = if (rot == 90 || rot == 270) pw else ph
        }

        val mp = MediaPlayer()
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            mp.isLooping = true
            mp.setDataSource(file.absolutePath)
            if (hasVideo) {
                mp.setOnVideoSizeChangedListener { _, vw, vh ->
                    if (vw > 0 && vh > 0) { videoWidth = vw; videoHeight = vh }
                }
                val s = activeSurface
                if (s != null && s.isValid) mp.setSurface(s)
            }
            mp.setOnErrorListener { _, _, _ ->
                if (sessionGen.get() == gen) {
                    runCatching { equalizer?.release() }; equalizer = null
                    runCatching { mp.release() }
                    if (player === mp) player = null
                    // Automatic Tier-2 MediaExtractor + MediaCodec + AudioTrack fallback!
                    startTier2MediaCodecFallback(gen, file, sig.badge, onReady)
                }
                true
            }
            mp.setOnPreparedListener { ready ->
                if (sessionGen.get() != gen) {
                    runCatching { ready.release() }; return@setOnPreparedListener
                }
                durationMs = runCatching { ready.duration.toLong().coerceAtLeast(0L) }.getOrDefault(durationMs)
                attachEqualizer(ready)
                isLoaded = true
                isPlaying = true
                ready.setVolume(gainLinear, gainLinear)
                if (abs(playbackRate - 1.0f) > 0.02f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching {
                        val pp = ready.playbackParams ?: PlaybackParams()
                        pp.speed = playbackRate.coerceIn(0.60f, 1.65f)
                        ready.playbackParams = pp
                    }
                }
                ready.start()
                if (hasVideo) framesDecoded = 1L
                onReady("Deck ${if (isDeckA) "A" else "B"} Live [${sig.badge}]: ${file.name}")
            }
            player = mp
            mp.prepareAsync()
        }.onFailure {
            runCatching { mp.release() }
            if (player === mp) player = null
            startTier2MediaCodecFallback(gen, file, sig.badge, onReady)
        }
    }

    private fun startTier2MediaCodecFallback(gen: Long, file: File, badge: String, onReady: (String) -> Unit) {
        activeTierName = "TIER2_MC"
        val th = Thread({
            var ex: MediaExtractor? = null
            var aCodec: MediaCodec? = null
            var vCodec: MediaCodec? = null
            var track: AudioTrack? = null
            runCatching {
                ex = MediaExtractor().apply { setDataSource(file.absolutePath) }
                val ext = ex!!
                var aIdx = -1; var vIdx = -1
                var aFmt: MediaFormat? = null; var vFmt: MediaFormat? = null
                for (i in 0 until ext.trackCount) {
                    val f = ext.getTrackFormat(i)
                    val m = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (aIdx < 0 && m.startsWith("audio/")) { aIdx = i; aFmt = f }
                    if (vIdx < 0 && m.startsWith("video/")) { vIdx = i; vFmt = f }
                }
                var boundSurf: Surface? = null
                if (vIdx >= 0 && vFmt != null) {
                    hasVideo = true
                    videoWidth = if (vFmt.containsKey(MediaFormat.KEY_WIDTH)) vFmt.getInteger(MediaFormat.KEY_WIDTH) else 320
                    videoHeight = if (vFmt.containsKey(MediaFormat.KEY_HEIGHT)) vFmt.getInteger(MediaFormat.KEY_HEIGHT) else 240
                    visualMode = VdjDeckVisualMode.OES_HARDWARE_VIDEO
                    ext.selectTrack(vIdx)
                    val s = targetVideoSurface()
                    runCatching {
                        vCodec = MediaCodec.createDecoderByType(vFmt.getString(MediaFormat.KEY_MIME).orEmpty()).apply {
                            configure(vFmt, s, null, 0); start()
                        }
                        boundSurf = s
                        activeVideoCodec = vCodec
                    }
                } else {
                    hasVideo = false
                    visualMode = VdjDeckVisualMode.AUDIO_VINYL_PLATTER
                }
                if (aIdx >= 0 && aFmt != null) {
                    ext.selectTrack(aIdx)
                    val sr = if (aFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) aFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
                    val ch = if (aFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) aFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2) else 2
                    durationMs = if (aFmt.containsKey(MediaFormat.KEY_DURATION)) aFmt.getLong(MediaFormat.KEY_DURATION) / 1000L else 0L
                    aCodec = MediaCodec.createDecoderByType(aFmt.getString(MediaFormat.KEY_MIME).orEmpty()).apply {
                        configure(aFmt, null, null, 0); start()
                    }
                    val tr = createPcmAudioTrack(sr, ch)
                    track = tr
                    audioTrackRef = tr
                    val dsp = Vdj3BandIsolatorDsp(sr)
                    isLoaded = true; isPlaying = true
                    onReady("Deck ${if (isDeckA) "A" else "B"} Live [$badge / MC]: ${file.name}")

                    val info = MediaCodec.BufferInfo()
                    val startMs = SystemClock.uptimeMillis()
                    while (sessionGen.get() == gen) {
                        if (pausedFlag.get()) {
                            runCatching { tr.pause() }
                            Thread.sleep(40L); continue
                        }
                        if (tr.playState != AudioTrack.PLAYSTATE_PLAYING) runCatching { tr.play() }
                        if (vIdx >= 0 && vFmt != null) {
                            try {
                                val tgt = targetVideoSurface()
                                if (vCodec == null) {
                                    vCodec = MediaCodec.createDecoderByType(vFmt.getString(MediaFormat.KEY_MIME).orEmpty()).apply {
                                        configure(vFmt, tgt, null, 0); start()
                                    }
                                    boundSurf = tgt
                                    activeVideoCodec = vCodec
                                } else if (tgt !== boundSurf) {
                                    synchronized(surfaceSwapLock) {
                                        vCodec?.setOutputSurface(tgt)
                                        boundSurf = tgt
                                    }
                                }
                            } catch (_: Throwable) {
                                if (activeVideoCodec === vCodec) activeVideoCodec = null
                                runCatching { vCodec?.release() }
                                vCodec = null; boundSurf = null
                            }
                        }
                        val sk = seekReqMs.getAndSet(-1L)
                        if (sk >= 0L) {
                            ext.seekTo(sk * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            runCatching { aCodec?.flush(); vCodec?.flush(); tr.pause(); tr.flush(); tr.play() }
                        }
                        val trackIdx = ext.sampleTrackIndex
                        if (trackIdx < 0) {
                            ext.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            runCatching { aCodec?.flush(); vCodec?.flush() }
                            continue
                        }
                        if (trackIdx == vIdx) {
                            val vc = vCodec
                            if (vc != null) {
                                try {
                                    val inIdx = vc.dequeueInputBuffer(5_000)
                                    if (inIdx >= 0) {
                                        val ib = vc.getInputBuffer(inIdx)
                                        val sz = if (ib != null) ext.readSampleData(ib, 0) else -1
                                        if (sz >= 0) {
                                            vc.queueInputBuffer(inIdx, 0, sz, ext.sampleTime.coerceAtLeast(0L), 0)
                                            ext.advance()
                                        }
                                    }
                                } catch (_: Throwable) {
                                    if (activeVideoCodec === vCodec) activeVideoCodec = null
                                    runCatching { vCodec?.release() }
                                    vCodec = null; boundSurf = null
                                    ext.advance()
                                }
                            } else {
                                ext.advance()
                            }
                        } else {
                            val ac = aCodec
                            if (ac != null) {
                                val inIdx = ac.dequeueInputBuffer(5_000)
                                if (inIdx >= 0) {
                                    val ib = ac.getInputBuffer(inIdx)
                                    val sz = if (ib != null) ext.readSampleData(ib, 0) else -1
                                    if (sz >= 0) {
                                        ac.queueInputBuffer(inIdx, 0, sz, ext.sampleTime.coerceAtLeast(0L), 0)
                                        ext.advance()
                                    }
                                }
                            } else {
                                ext.advance()
                            }
                        }
                        aCodec?.let { ac ->
                            val oIdx = ac.dequeueOutputBuffer(info, 2_000)
                            if (oIdx >= 0) {
                                val ob = ac.getOutputBuffer(oIdx)
                                if (ob != null && info.size > 0) {
                                    ob.position(info.offset); ob.limit(info.offset + info.size)
                                    val shorts = ShortArray(info.size / 2)
                                    ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                                    dsp.processInterleavedPcm16InPlace(shorts, shorts.size, ch, currentStrip(), gainLinear)
                                    currentEnergy01 = dsp.latestRms01
                                    latestBands16 = dsp.latestBands16
                                    currentPositionMs = info.presentationTimeUs / 1000L
                                    tr.write(shorts, 0, shorts.size)
                                }
                                ac.releaseOutputBuffer(oIdx, false)
                            }
                        }
                        vCodec?.let { vc ->
                            try {
                                val vo = vc.dequeueOutputBuffer(info, 1_000)
                                if (vo >= 0) {
                                    vc.releaseOutputBuffer(vo, true)
                                    framesDecoded++
                                }
                            } catch (_: Throwable) {
                                if (activeVideoCodec === vCodec) activeVideoCodec = null
                                runCatching { vCodec?.release() }
                                vCodec = null; boundSurf = null
                            }
                        }
                        if (durationMs <= 0L) currentPositionMs = SystemClock.uptimeMillis() - startMs
                    }
                }
            }
            if (activeVideoCodec === vCodec) activeVideoCodec = null
            runCatching { vCodec?.stop(); vCodec?.release() }
            runCatching { aCodec?.stop(); aCodec?.release() }
            runCatching { ex?.release() }
            runCatching { track?.stop(); track?.release() }
            if (audioTrackRef === track) audioTrackRef = null
        }, "vdj-mc-${if (isDeckA) "a" else "b"}").apply { isDaemon = true; start() }
        workerThread = th
    }

    private fun startUniversalPcmWorker(gen: Long, file: File, badge: String, onReady: (String) -> Unit) {
        activeTierName = "TIER3_PCM"
        val th = Thread({
            var demux: UniversalPcmAudioDemuxer? = null
            var track: AudioTrack? = null
            runCatching {
                demux = UniversalPcmAudioDemuxer(file)
                val d = demux!!
                hasVideo = false
                visualMode = VdjDeckVisualMode.AUDIO_VINYL_PLATTER
                durationMs = d.durationMs
                codecBadge = d.codecLabel
                loadedTitle = "${if (isDeckA) "A" else "B"} [${d.codecLabel}]: ${file.name.take(14)}"
                val tr = createPcmAudioTrack(d.sampleRate, d.channels)
                track = tr
                audioTrackRef = tr
                val dsp = Vdj3BandIsolatorDsp(d.sampleRate)
                isLoaded = true; isPlaying = true
                onReady("Deck ${if (isDeckA) "A" else "B"} Live [${d.codecLabel}]: ${file.name}")

                val framesPerSec = (d.sampleRate * d.channels).toDouble().coerceAtLeast(1.0)
                var playedSamples = 0L
                while (sessionGen.get() == gen) {
                    if (pausedFlag.get()) {
                        runCatching { tr.pause() }
                        Thread.sleep(35L); continue
                    }
                    if (tr.playState != AudioTrack.PLAYSTATE_PLAYING) runCatching { tr.play() }
                    val sk = seekReqMs.getAndSet(-1L)
                    if (sk >= 0L) {
                        d.seekMs(sk)
                        playedSamples = ((sk / 1000.0) * framesPerSec).toLong()
                        runCatching { tr.pause(); tr.flush(); tr.play() }
                    }
                    val pcm = d.readNextPcm16(8192)
                    if (pcm == null || pcm.isEmpty()) {
                        d.seekMs(0L)
                        playedSamples = 0L
                        continue
                    }
                    dsp.processInterleavedPcm16InPlace(pcm, pcm.size, d.channels, currentStrip(), gainLinear)
                    currentEnergy01 = dsp.latestRms01
                    latestBands16 = dsp.latestBands16
                    playedSamples += pcm.size
                    currentPositionMs = ((playedSamples / framesPerSec) * 1000.0).toLong()
                    applyTrackSpeedIfNeeded(tr)
                    tr.write(pcm, 0, pcm.size)
                }
            }.onFailure { err ->
                onReady("Deck ${if (isDeckA) "A" else "B"} $badge err: ${err.message}")
            }
            runCatching { demux?.close() }
            runCatching { track?.stop(); track?.release() }
            if (audioTrackRef === track) audioTrackRef = null
        }, "vdj-pcm-${if (isDeckA) "a" else "b"}").apply { isDaemon = true; start() }
        workerThread = th
    }

    private fun startAviWorker(gen: Long, file: File, onReady: (String) -> Unit) {
        activeTierName = "TIER3_AVI"
        val th = Thread({
            var avi: AviRiffDemuxer? = null
            var aCodec: MediaCodec? = null
            var vCodec: MediaCodec? = null
            var track: AudioTrack? = null
            runCatching {
                avi = AviRiffDemuxer(file)
                val d = avi!!
                hasVideo = d.hasVideo
                videoWidth = d.width.coerceAtLeast(16)
                videoHeight = abs(d.height).coerceAtLeast(16)
                durationMs = d.durationMs
                val useSoftVideo = d.isMjpegVideo() || d.isRawUncompressedVideo() || d.videoMime == null
                visualMode = when {
                    !d.hasVideo -> VdjDeckVisualMode.AUDIO_VINYL_PLATTER
                    useSoftVideo -> VdjDeckVisualMode.SOFT_RGBA_VIDEO
                    else -> VdjDeckVisualMode.OES_HARDWARE_VIDEO
                }
                codecBadge = "AVI/${d.videoFourCc.trim()}"
                loadedTitle = "${if (isDeckA) "A" else "B"} [$codecBadge]: ${file.name.take(12)}"

                val dsp = Vdj3BandIsolatorDsp(d.audioSampleRate)
                if (d.hasAudio) {
                    track = createPcmAudioTrack(d.audioSampleRate, d.audioChannels)
                    audioTrackRef = track
                    if (d.audioMime != null) {
                        val af = MediaFormat.createAudioFormat(d.audioMime!!, d.audioSampleRate, d.audioChannels)
                        if (d.audioExtraData.isNotEmpty() && d.audioMime == "audio/mp4a-latm") {
                            af.setByteBuffer("csd-0", ByteBuffer.wrap(d.audioExtraData))
                        }
                        runCatching {
                            aCodec = MediaCodec.createDecoderByType(d.audioMime!!).apply { configure(af, null, null, 0); start() }
                        }
                    }
                }
                var boundSurf: Surface? = null
                fun createAviVideoCodec(tgt: Surface): MediaCodec? {
                    val vf = MediaFormat.createVideoFormat(d.videoMime!!, videoWidth, videoHeight).apply {
                        if (d.videoExtraData.isNotEmpty()) {
                            setByteBuffer("csd-0", ByteBuffer.wrap(d.videoExtraData))
                        }
                    }
                    return runCatching {
                        MediaCodec.createDecoderByType(d.videoMime!!).apply { configure(vf, tgt, null, 0); start() }
                    }.getOrNull()
                }
                if (d.hasVideo && !useSoftVideo && d.videoMime != null) {
                    val tgt = targetVideoSurface()
                    vCodec = createAviVideoCodec(tgt)
                    if (vCodec != null) {
                        boundSurf = tgt
                        activeVideoCodec = vCodec
                    }
                }

                isLoaded = true; isPlaying = true
                onReady("Deck ${if (isDeckA) "A" else "B"} Live [$codecBadge]: ${file.name}")

                val rgbaPool = ByteBuffer.allocateDirect(videoWidth * videoHeight * 4)
                val info = MediaCodec.BufferInfo()
                var baseWallMs = SystemClock.uptimeMillis()
                var lastV = d.readNextVideoPacket()
                var lastA = d.readNextAudioPacket()
                val framePeriodUs = (1_000_000.0 / d.videoFps.coerceIn(1.0, 120.0)).toLong()
                var nextVideoUs = 0L

                val tr = track
                while (sessionGen.get() == gen) {
                    if (pausedFlag.get()) {
                        runCatching { tr?.pause() }
                        baseWallMs = SystemClock.uptimeMillis() - currentPositionMs
                        Thread.sleep(30L); continue
                    }
                    if (tr != null && tr.playState != AudioTrack.PLAYSTATE_PLAYING) runCatching { tr.play() }
                    if (d.hasVideo && !useSoftVideo && d.videoMime != null) {
                        try {
                            val tgt = targetVideoSurface()
                            if (vCodec == null) {
                                vCodec = createAviVideoCodec(tgt)
                                if (vCodec != null) {
                                    boundSurf = tgt
                                    activeVideoCodec = vCodec
                                }
                            } else if (tgt !== boundSurf) {
                                synchronized(surfaceSwapLock) {
                                    vCodec?.setOutputSurface(tgt)
                                    boundSurf = tgt
                                }
                            }
                        } catch (_: Throwable) {
                            if (activeVideoCodec === vCodec) activeVideoCodec = null
                            runCatching { vCodec?.release() }
                            vCodec = null; boundSurf = null
                        }
                    }
                    val sk = seekReqMs.getAndSet(-1L)
                    if (sk >= 0L) {
                        d.seekMs(sk)
                        lastV = d.readNextVideoPacket(); lastA = d.readNextAudioPacket()
                        nextVideoUs = sk * 1000L
                        baseWallMs = SystemClock.uptimeMillis() - sk
                        currentPositionMs = sk
                        runCatching { aCodec?.flush(); vCodec?.flush(); tr?.pause(); tr?.flush(); tr?.play() }
                    }
                    if (lastV == null && lastA == null) {
                        d.seekMs(0L)
                        lastV = d.readNextVideoPacket(); lastA = d.readNextAudioPacket()
                        nextVideoUs = 0L
                        baseWallMs = SystemClock.uptimeMillis()
                        currentPositionMs = 0L
                        continue
                    }

                    val nowPosUs = ((SystemClock.uptimeMillis() - baseWallMs).toDouble() * playbackRate).toLong() * 1000L
                    currentPositionMs = nowPosUs / 1000L

                    // Pump video packet when due
                    if (lastV != null && (lastV.first.ptsUs <= nowPosUs + framePeriodUs || vCodec != null)) {
                        val (vp, vBytes) = lastV
                        if (useSoftVideo) {
                            if (d.isMjpegVideo()) {
                                val bmp = BitmapFactory.decodeByteArray(vBytes, 0, vBytes.size)
                                if (bmp != null) {
                                    val argb = if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
                                    if (argb !== bmp) bmp.recycle()
                                    val sz = argb.width * argb.height * 4
                                    val outBuf = ByteBuffer.allocateDirect(sz)
                                    argb.copyPixelsToBuffer(outBuf)
                                    outBuf.position(0)
                                    videoWidth = argb.width; videoHeight = argb.height
                                    pendingSoftFrame = VdjSoftFrame(argb.width, argb.height, outBuf)
                                    argb.recycle()
                                    framesDecoded++
                                }
                            } else if (d.decodeRawVideoToRgba(vBytes, rgbaPool)) {
                                val copyBuf = ByteBuffer.allocateDirect(videoWidth * videoHeight * 4)
                                rgbaPool.position(0); copyBuf.put(rgbaPool); copyBuf.position(0)
                                pendingSoftFrame = VdjSoftFrame(videoWidth, videoHeight, copyBuf)
                                framesDecoded++
                            }
                            lastV = d.readNextVideoPacket()
                            nextVideoUs = lastV?.first?.ptsUs ?: (nowPosUs + framePeriodUs)
                        } else if (vCodec != null) {
                            try {
                                val vc = vCodec!!
                                val inIdx = vc.dequeueInputBuffer(2_000)
                                if (inIdx >= 0) {
                                    val ib = vc.getInputBuffer(inIdx)
                                    if (ib != null && vBytes.size <= ib.capacity()) {
                                        ib.clear(); ib.put(vBytes)
                                        vc.queueInputBuffer(inIdx, 0, vBytes.size, vp.ptsUs, 0)
                                        lastV = d.readNextVideoPacket()
                                    }
                                }
                                val vo = vc.dequeueOutputBuffer(info, 2_000)
                                if (vo >= 0) {
                                    vc.releaseOutputBuffer(vo, true)
                                    framesDecoded++
                                }
                            } catch (_: Throwable) {
                                if (activeVideoCodec === vCodec) activeVideoCodec = null
                                runCatching { vCodec?.release() }
                                vCodec = null; boundSurf = null
                            }
                        } else {
                            lastV = d.readNextVideoPacket()
                        }
                    }

                    // Pump audio packet
                    if (lastA != null && tr != null) {
                        val (ap, aBytes) = lastA
                        if (d.audioMime == null) {
                            val pcm = d.decodeAudioChunkToPcm16(aBytes)
                            if (pcm.isNotEmpty()) {
                                dsp.processInterleavedPcm16InPlace(pcm, pcm.size, d.audioChannels, currentStrip(), gainLinear)
                                currentEnergy01 = dsp.latestRms01
                                latestBands16 = dsp.latestBands16
                                applyTrackSpeedIfNeeded(tr)
                                tr.write(pcm, 0, pcm.size)
                            }
                            lastA = d.readNextAudioPacket()
                        } else if (aCodec != null) {
                            val inIdx = aCodec!!.dequeueInputBuffer(2_000)
                            if (inIdx >= 0) {
                                val ib = aCodec!!.getInputBuffer(inIdx)
                                if (ib != null && aBytes.size <= ib.capacity()) {
                                    ib.clear(); ib.put(aBytes)
                                    aCodec!!.queueInputBuffer(inIdx, 0, aBytes.size, ap.ptsUs, 0)
                                    lastA = d.readNextAudioPacket()
                                }
                            }
                            val ao = aCodec!!.dequeueOutputBuffer(info, 2_000)
                            if (ao >= 0) {
                                val ob = aCodec!!.getOutputBuffer(ao)
                                if (ob != null && info.size > 0) {
                                    ob.position(info.offset); ob.limit(info.offset + info.size)
                                    val shorts = ShortArray(info.size / 2)
                                    ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                                    dsp.processInterleavedPcm16InPlace(shorts, shorts.size, d.audioChannels, currentStrip(), gainLinear)
                                    currentEnergy01 = dsp.latestRms01
                                    latestBands16 = dsp.latestBands16
                                    applyTrackSpeedIfNeeded(tr)
                                    tr.write(shorts, 0, shorts.size)
                                }
                                aCodec!!.releaseOutputBuffer(ao, false)
                            }
                        } else {
                            lastA = d.readNextAudioPacket()
                        }
                    }

                    val waitMs = ((nextVideoUs - nowPosUs) / 1000L).coerceIn(2L, 14L)
                    if (lastA == null) Thread.sleep(waitMs)
                }
            }.onFailure { err ->
                onReady("Deck ${if (isDeckA) "A" else "B"} AVI err: ${err.message}")
            }
            if (activeVideoCodec === vCodec) activeVideoCodec = null
            runCatching { vCodec?.stop(); vCodec?.release() }
            runCatching { aCodec?.stop(); aCodec?.release() }
            runCatching { track?.stop(); track?.release() }
            runCatching { avi?.close() }
            if (audioTrackRef === track) audioTrackRef = null
        }, "vdj-avi-${if (isDeckA) "a" else "b"}").apply { isDaemon = true; start() }
        workerThread = th
    }

    private fun startNativeMpegWorker(gen: Long, file: File, onReady: (String) -> Unit) {
        activeTierName = "TIER4_C11_MPG"
        val th = Thread({
            var handle = 0L
            var track: AudioTrack? = null
            runCatching {
                handle = SenviaNativeMpegCodecBridge.nativeOpen(file.absolutePath)
                if (handle == 0L) throw IllegalStateException("nativeOpen failed")
                val info = IntArray(7)
                SenviaNativeMpegCodecBridge.nativeGetInfo(handle, info)
                val w = info[0].coerceAtLeast(16)
                val h = info[1].coerceAtLeast(16)
                val fps = (info[2].takeIf { it > 0 } ?: 25000) / 1000.0
                durationMs = info[3].toLong().coerceAtLeast(0L)
                val aSr = info[4].takeIf { it in 8000..96000 } ?: 44100
                val aCh = info[5].takeIf { it in 1..2 } ?: 2
                val aLayer = info[6]

                hasVideo = (info[0] > 0 && info[1] > 0)
                videoWidth = w; videoHeight = h
                visualMode = VdjDeckVisualMode.SOFT_RGBA_VIDEO
                codecBadge = "MPG/C11"
                loadedTitle = "${if (isDeckA) "A" else "B"} [MPG]: ${file.name.take(14)}"

                val dsp = Vdj3BandIsolatorDsp(aSr)
                if (aLayer == 2) {
                    track = createPcmAudioTrack(aSr, aCh)
                    audioTrackRef = track
                }

                isLoaded = true; isPlaying = true
                onReady("Deck ${if (isDeckA) "A" else "B"} Live [MPG ${w}×${h}]: ${file.name}")

                val rgbaBuf = ByteBuffer.allocateDirect(w * h * 4)
                val pcmBuf = ShortArray(4096)
                val frameStepMs = (1000.0 / fps).toLong().coerceAtLeast(16L)
                var baseWallMs = SystemClock.uptimeMillis()
                var nextFrameDueMs = 0L

                val tr = track
                while (sessionGen.get() == gen) {
                    if (pausedFlag.get()) {
                        runCatching { tr?.pause() }
                        baseWallMs = SystemClock.uptimeMillis() - currentPositionMs
                        Thread.sleep(30L); continue
                    }
                    if (tr != null && tr.playState != AudioTrack.PLAYSTATE_PLAYING) runCatching { tr.play() }
                    val sk = seekReqMs.getAndSet(-1L)
                    if (sk >= 0L) {
                        SenviaNativeMpegCodecBridge.nativeSeekMs(handle, sk)
                        baseWallMs = SystemClock.uptimeMillis() - sk
                        nextFrameDueMs = sk
                        currentPositionMs = sk
                        runCatching { tr?.pause(); tr?.flush(); tr?.play() }
                    }

                    val elapsedMs = ((SystemClock.uptimeMillis() - baseWallMs).toDouble() * playbackRate).toLong()
                    currentPositionMs = elapsedMs

                    if (elapsedMs >= nextFrameDueMs) {
                        val ptsUs = SenviaNativeMpegCodecBridge.nativeDecodeNextVideoRgba(handle, rgbaBuf)
                        if (ptsUs < 0L) {
                            SenviaNativeMpegCodecBridge.nativeSeekMs(handle, 0L)
                            baseWallMs = SystemClock.uptimeMillis()
                            nextFrameDueMs = 0L
                            currentPositionMs = 0L
                            continue
                        }
                        val copyBuf = ByteBuffer.allocateDirect(w * h * 4)
                        rgbaBuf.position(0); rgbaBuf.limit(w * h * 4)
                        copyBuf.put(rgbaBuf); copyBuf.position(0)
                        rgbaBuf.clear()
                        pendingSoftFrame = VdjSoftFrame(w, h, copyBuf)
                        framesDecoded++
                        nextFrameDueMs += frameStepMs
                    }

                    if (tr != null) {
                        val samples = SenviaNativeMpegCodecBridge.nativeDecodeNextAudioPcm(handle, pcmBuf)
                        if (samples > 0) {
                            dsp.processInterleavedPcm16InPlace(pcmBuf, samples, aCh, currentStrip(), gainLinear)
                            currentEnergy01 = dsp.latestRms01
                            latestBands16 = dsp.latestBands16
                            applyTrackSpeedIfNeeded(tr)
                            tr.write(pcmBuf, 0, samples)
                        } else {
                            Thread.sleep(6L)
                        }
                    } else {
                        Thread.sleep(8L)
                    }
                }
            }.onFailure { err ->
                onReady("Deck ${if (isDeckA) "A" else "B"} MPG err: ${err.message}")
            }
            if (handle != 0L) runCatching { SenviaNativeMpegCodecBridge.nativeClose(handle) }
            runCatching { track?.stop(); track?.release() }
            if (audioTrackRef === track) audioTrackRef = null
        }, "vdj-mpg-${if (isDeckA) "a" else "b"}").apply { isDaemon = true; start() }
        workerThread = th
    }

    private fun startFlvWorker(gen: Long, file: File, onReady: (String) -> Unit) {
        activeTierName = "TIER3_FLV"
        val th = Thread({
            var flv: FlvContainerDemuxer? = null
            var vCodec: MediaCodec? = null
            var aCodec: MediaCodec? = null
            var track: AudioTrack? = null
            runCatching {
                flv = FlvContainerDemuxer(file)
                val d = flv!!
                hasVideo = d.hasVideo
                visualMode = if (d.hasVideo) VdjDeckVisualMode.OES_HARDWARE_VIDEO else VdjDeckVisualMode.AUDIO_VINYL_PLATTER
                codecBadge = "FLV"
                isLoaded = true; isPlaying = true
                onReady("Deck ${if (isDeckA) "A" else "B"} Live [FLV]: ${file.name}")

                val dsp = Vdj3BandIsolatorDsp(44100)
                val info = MediaCodec.BufferInfo()
                var boundSurf: Surface? = null
                while (sessionGen.get() == gen) {
                    if (pausedFlag.get()) { runCatching { track?.pause() }; Thread.sleep(35L); continue }
                    if (d.avcCsd0.isNotEmpty()) {
                        try {
                            val tgt = targetVideoSurface()
                            if (vCodec == null) {
                                val vf = MediaFormat.createVideoFormat("video/avc", 640, 360).apply {
                                    setByteBuffer("csd-0", ByteBuffer.wrap(d.avcCsd0))
                                    if (d.avcCsd1.isNotEmpty()) setByteBuffer("csd-1", ByteBuffer.wrap(d.avcCsd1))
                                }
                                vCodec = MediaCodec.createDecoderByType("video/avc").apply { configure(vf, tgt, null, 0); start() }
                                boundSurf = tgt
                                activeVideoCodec = vCodec
                            } else if (tgt !== boundSurf) {
                                synchronized(surfaceSwapLock) {
                                    vCodec?.setOutputSurface(tgt)
                                    boundSurf = tgt
                                }
                            }
                        } catch (_: Throwable) {
                            if (activeVideoCodec === vCodec) activeVideoCodec = null
                            runCatching { vCodec?.release() }
                            vCodec = null; boundSurf = null
                        }
                    }
                    if (seekReqMs.getAndSet(-1L) >= 0L) {
                        d.rewind()
                        runCatching { vCodec?.flush(); aCodec?.flush(); track?.pause(); track?.flush(); track?.play() }
                    }
                    val tag = d.readNextTag()
                    if (tag == null) { d.rewind(); continue }
                    durationMs = max(durationMs, d.durationMs)
                    currentPositionMs = tag.ptsUs / 1000L
                    if (tag.isVideo) {
                        if (!tag.isConfig && vCodec != null) {
                            try {
                                val vc = vCodec!!
                                val ii = vc.dequeueInputBuffer(2_000)
                                if (ii >= 0) {
                                    val ib = vc.getInputBuffer(ii)
                                    if (ib != null && tag.payload.size <= ib.capacity()) {
                                        ib.clear(); ib.put(tag.payload)
                                        vc.queueInputBuffer(ii, 0, tag.payload.size, tag.ptsUs, 0)
                                    }
                                }
                                val oo = vc.dequeueOutputBuffer(info, 2_000)
                                if (oo >= 0) { vc.releaseOutputBuffer(oo, true); framesDecoded++ }
                            } catch (_: Throwable) {
                                if (activeVideoCodec === vCodec) activeVideoCodec = null
                                runCatching { vCodec?.release() }
                                vCodec = null; boundSurf = null
                            }
                        }
                    } else {
                        if (tag.isConfig && d.audioMime == "audio/mp4a-latm" && aCodec == null) {
                            val af = MediaFormat.createAudioFormat("audio/mp4a-latm", d.audioSampleRate, d.audioChannels).apply {
                                setByteBuffer("csd-0", ByteBuffer.wrap(d.aacCsd0))
                            }
                            runCatching {
                                aCodec = MediaCodec.createDecoderByType("audio/mp4a-latm").apply { configure(af, null, null, 0); start() }
                                track = createPcmAudioTrack(d.audioSampleRate, d.audioChannels)
                                audioTrackRef = track
                            }
                        } else if (!tag.isConfig && aCodec != null && track != null) {
                            val ii = aCodec!!.dequeueInputBuffer(2_000)
                            if (ii >= 0) {
                                val ib = aCodec!!.getInputBuffer(ii)
                                if (ib != null && tag.payload.size <= ib.capacity()) {
                                    ib.clear(); ib.put(tag.payload)
                                    aCodec!!.queueInputBuffer(ii, 0, tag.payload.size, tag.ptsUs, 0)
                                }
                            }
                            val oo = aCodec!!.dequeueOutputBuffer(info, 2_000)
                            if (oo >= 0) {
                                val ob = aCodec!!.getOutputBuffer(oo)
                                if (ob != null && info.size > 0) {
                                    ob.position(info.offset); ob.limit(info.offset + info.size)
                                    val shorts = ShortArray(info.size / 2)
                                    ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                                    dsp.processInterleavedPcm16InPlace(shorts, shorts.size, d.audioChannels, currentStrip(), gainLinear)
                                    currentEnergy01 = dsp.latestRms01
                                    latestBands16 = dsp.latestBands16
                                    track!!.write(shorts, 0, shorts.size)
                                }
                                aCodec!!.releaseOutputBuffer(oo, false)
                            }
                        }
                    }
                }
            }.onFailure { err ->
                onReady("Deck ${if (isDeckA) "A" else "B"} FLV err: ${err.message}")
            }
            if (activeVideoCodec === vCodec) activeVideoCodec = null
            runCatching { vCodec?.stop(); vCodec?.release() }
            runCatching { aCodec?.stop(); aCodec?.release() }
            runCatching { track?.stop(); track?.release() }
            runCatching { flv?.close() }
            if (audioTrackRef === track) audioTrackRef = null
        }, "vdj-flv-${if (isDeckA) "a" else "b"}").apply { isDaemon = true; start() }
        workerThread = th
    }

    private fun createPcmAudioTrack(sampleRate: Int, channels: Int): AudioTrack {
        val sr = sampleRate.coerceIn(8000, 192000)
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(sr, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(mask).build(),
            )
            .setBufferSizeInBytes(max(minBuf * 3, 16384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().apply { play() }
    }

    private fun applyTrackSpeedIfNeeded(track: AudioTrack) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val cur = track.playbackParams
                if (abs(cur.speed - playbackRate) > 0.03f) {
                    val np = PlaybackParams().setSpeed(playbackRate.coerceIn(0.60f, 1.65f))
                    track.playbackParams = np
                }
            }
        }
    }

    private fun attachEqualizer(mp: MediaPlayer) {
        runCatching {
            val sid = mp.audioSessionId
            if (sid <= 0) return
            equalizer?.release(); equalizer = null
            equalizer = Equalizer(0, sid).apply { enabled = true }
            applyChannelEq()
        }
    }

    fun applyChannelEq() {
        val eq = equalizer ?: return
        val ch = currentStrip()
        runCatching {
            val bands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            for (b in 0 until bands) {
                val hz = eq.getCenterFreq(b.toShort()) / 1000
                val (norm, killed) = when {
                    hz < 280 -> ch.effectiveLowLevel01() to ch.killLow
                    hz < 2400 -> ch.effectiveMidLevel01() to ch.killMid
                    else -> ch.effectiveHighLevel01() to ch.killHigh
                }
                eq.setBandLevel(
                    b.toShort(),
                    SenviaLiveAudioEqProcessor.mapNormalizedSliderToMillibels(norm, minMb, maxMb, killed),
                )
            }
        }
    }

    fun applyGain(linear01: Float) {
        gainLinear = linear01.coerceIn(0f, 1.25f)
        runCatching { player?.setVolume(gainLinear, gainLinear) }
    }

    fun applyPlaybackRate(rate: Float) {
        playbackRate = rate.coerceIn(0.60f, 1.65f)
        player?.let { mp ->
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val pp = mp.playbackParams ?: PlaybackParams()
                    pp.speed = playbackRate
                    mp.playbackParams = pp
                }
            }
        }
        audioTrackRef?.let { applyTrackSpeedIfNeeded(it) }
    }

    fun seekExactMs(targetMs: Long) {
        val safe = if (durationMs > 200L) targetMs.coerceAtLeast(0L) % durationMs else targetMs.coerceAtLeast(0L)
        val mp = player
        if (mp != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) mp.seekTo(safe, MediaPlayer.SEEK_CLOSEST)
                else mp.seekTo(safe.toInt())
            }
        } else {
            seekReqMs.set(safe)
        }
        currentPositionMs = safe
    }

    fun togglePlayPause(): Boolean {
        val mp = player
        if (mp != null) {
            return runCatching {
                if (mp.isPlaying) {
                    mp.pause(); isPlaying = false; false
                } else {
                    mp.start(); isPlaying = true; true
                }
            }.getOrDefault(isPlaying)
        }
        if (isLoaded) {
            val nextPause = !pausedFlag.get()
            pausedFlag.set(nextPause)
            isPlaying = !nextPause
        }
        return isPlaying
    }

    fun resume() {
        player?.let { runCatching { if (!it.isPlaying) { it.start(); isPlaying = true } } }
        if (player == null && isLoaded) { pausedFlag.set(false); isPlaying = true }
    }

    fun pause() {
        player?.let { runCatching { if (it.isPlaying) { it.pause(); isPlaying = false } } }
        if (player == null && isLoaded) { pausedFlag.set(true); isPlaying = false }
    }

    fun sampleRealEnvelopeEnergy(): Float {
        if (!isPlaying) return 0.02f
        if (player == null) return currentEnergy01.coerceIn(0f, 1f)
        val bins = envelopeBins256 ?: return 0f
        if (durationMs <= 0L) return 0f
        val idx = ((positionMs().toDouble() / durationMs.toDouble()) * 255.0).toInt().coerceIn(0, 255)
        return bins[idx].coerceIn(0f, 1f)
    }

    fun hasCoverArt(): Boolean = (activeCoverArtFrame != null)

    fun release() {
        sessionGen.incrementAndGet()
        isPlaying = false; isLoaded = false; hasVideo = false
        visualMode = VdjDeckVisualMode.IDLE_SYNTH
        loadedTitle = if (isDeckA) "DECK A • Ready" else "DECK B • Ready"
        codecBadge = "READY"
        currentEnergy01 = 0f
        framesDecoded = 0L
        pendingSoftFrame = null
        activeCoverArtFrame = null
        envelopeBins256 = null
        runCatching { equalizer?.release() }; equalizer = null
        val mp = player; player = null
        if (mp != null) runCatching { mp.stop() }; runCatching { mp?.release() }
        workerThread?.interrupt()
        workerThread = null
        val at = audioTrackRef; audioTrackRef = null
        if (at != null) runCatching { at.stop() }; runCatching { at?.release() }
    }
}
