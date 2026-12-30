package com.senvia.workspace.grove

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

enum class FaunaVoiceId(
    val assetName: String,
    val baseGain: Float,
    val defaultFreqHz: Float,
) {
    BARRED_OWL("barred_owl.ogg", 0.92f, 515f),
    BARN_OWL("barn_owl.ogg", 0.72f, 2100f),
    PACIFIC_CHORUS_FROG("pacific_chorus_frog.ogg", 0.65f, 1980f),
    COMMON_RAVEN("common_raven.ogg", 0.72f, 540f),
    VARIED_THRUSH("varied_thrush.ogg", 0.62f, 1820f),
    CANYON_WREN("canyon_wren.ogg", 0.62f, 2320f),
    SONGBIRD_TANAGER("songbird_tanager.ogg", 0.58f, 1940f),
    RED_TAILED_HAWK("red_tailed_hawk.ogg", 0.66f, 2240f),
    GREAT_BLUE_HERON("great_blue_heron.ogg", 0.64f, 440f),
    DOUGLAS_SQUIRREL("douglas_squirrel.ogg", 0.56f, 1460f),
    ELK_CERVID("elk_cervid.ogg", 0.70f, 920f),
    WOLF_COYOTE("wolf_coyote.ogg", 0.66f, 680f),
    PANTHER_PUMA("panther_puma.ogg", 0.64f, 118f),
    JUNGLE_MONKEY("jungle_monkey.ogg", 0.58f, 560f),
    JUNGLE_PARROT("jungle_parrot.ogg", 0.58f, 1120f),
    HUMMINGBIRD("hummingbird.ogg", 0.50f, 62f),
}

/**
 * Authentic Public-Domain / CC0 / CC-BY wildlife field-recording bank (`assets/grove_audio/` Ogg Vorbis files).
 * Decodes Ogg Vorbis recordings once via `MediaExtractor` + `MediaCodec` to cached 22,050 Hz mono PCM16,
 * applies natural per-call pitch micro-variation and distance air-absorption filtering, and falls back
 * seamlessly to multi-formant bioacoustic syrinx/vocal-tract synthesis when running headless on JVM tests
 * or if an asset is missing.
 */
object GroveAuthenticFaunaAudioBank {
    const val SAMPLE_RATE_HZ = 22050
    private const val ASSET_DIR = "grove_audio"

    @Volatile private var boundAppContext: Context? = null
    private val decodedCache = ConcurrentHashMap<FaunaVoiceId, ShortArray>()
    private val callSeq = AtomicInteger(1)
    @Volatile private var decodedAssetHits = 0
    @Volatile private var synthesisFallbacks = 0

    fun bindContext(context: Context?) {
        if (context != null) {
            boundAppContext = context.applicationContext ?: context
        }
    }

    fun assetRelativePath(voice: FaunaVoiceId): String = "$ASSET_DIR/${voice.assetName}"

    fun statsSummary(): String =
        "cached=${decodedCache.size}/${FaunaVoiceId.values().size} realHits=$decodedAssetHits synthFallback=$synthesisFallbacks"

    fun resolvePcm22k(
        context: Context?,
        voice: FaunaVoiceId,
        pitchRatio: Float = 1.0f,
        distanceM: Float = 4.0f,
    ): ShortArray {
        val ctx = context ?: boundAppContext ?: GroveSimulationHub.simulation.hostContextRef
        val basePcm = loadOrSynthesizeBase(ctx, voice)
        val seq = callSeq.getAndIncrement()
        // Subtle deterministic organic variation (±4%) so repeated animal calls never sound robotic
        val microDetune = 0.96f + (((seq * 37) % 81) / 1000f)
        val effPitch = (pitchRatio * microDetune).coerceIn(0.72f, 1.38f)
        return resampleAndAttenuate(basePcm, effPitch, distanceM.coerceAtLeast(0.5f), voice.baseGain)
    }

    private fun loadOrSynthesizeBase(ctx: Context?, voice: FaunaVoiceId): ShortArray {
        decodedCache[voice]?.let {
            decodedAssetHits++
            return it
        }
        if (ctx != null) {
            val decoded = runCatching { decodeOggAssetToMono22k(ctx, voice) }.getOrNull()
            if (decoded != null && decoded.size >= 1024) {
                decodedCache[voice] = decoded
                decodedAssetHits++
                return decoded
            }
        }
        synthesisFallbacks++
        return synthesizeBioacousticFallback(voice)
    }

    private fun decodeOggAssetToMono22k(ctx: Context, voice: FaunaVoiceId): ShortArray? {
        val cacheDir = File(ctx.cacheDir, ASSET_DIR)
        if (!cacheDir.isDirectory) cacheDir.mkdirs()
        val stagedFile = File(cacheDir, voice.assetName)
        if (!stagedFile.isFile || stagedFile.length() < 512L) {
            ctx.assets.open(assetRelativePath(voice)).use { input ->
                stagedFile.outputStream().use { out -> input.copyTo(out) }
            }
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(stagedFile.absolutePath)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack < 0 || format == null) return null
            extractor.selectTrack(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val inRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else SAMPLE_RATE_HZ
            var inChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            val monoSamples = ArrayList<Short>(SAMPLE_RATE_HZ * 3)
            var inputDone = false
            var outputDone = false
            var outRate = inRate
            val maxSamples = inRate * 5 // hard safety cap: 5 seconds max

            while (!outputDone && monoSamples.size < maxSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val readBytes = extractor.readSampleData(inBuf, 0)
                            if (readBytes < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, readBytes, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 8_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) outRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) inChannels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size >= 2) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = sb.remaining()
                            val frames = totalShorts / inChannels
                            var fIdx = 0
                            while (fIdx < frames && monoSamples.size < maxSamples) {
                                var sum = 0
                                for (c in 0 until inChannels) {
                                    sum += sb.get(fIdx * inChannels + c).toInt()
                                }
                                monoSamples.add((sum / inChannels).coerceIn(-32767, 32767).toShort())
                                fIdx++
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }
            if (monoSamples.size < 512) return null
            val raw = ShortArray(monoSamples.size) { monoSamples[it] }
            val rateRatio = outRate.toFloat() / SAMPLE_RATE_HZ.toFloat()
            return if (kotlin.math.abs(rateRatio - 1.0f) < 0.02f) raw else linearResample(raw, rateRatio)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun linearResample(src: ShortArray, stepRatio: Float): ShortArray {
        val outLen = (src.size / stepRatio.coerceAtLeast(0.25f)).toInt().coerceAtLeast(64)
        val out = ShortArray(outLen)
        val last = src.size - 1
        for (i in 0 until outLen) {
            val pos = i * stepRatio
            val idx = pos.toInt().coerceIn(0, last)
            val next = min(last, idx + 1)
            val frac = pos - idx
            val sample = src[idx] * (1.0f - frac) + src[next] * frac
            out[i] = sample.toInt().coerceIn(-32760, 32760).toShort()
        }
        return out
    }

    private fun resampleAndAttenuate(src: ShortArray, pitchRatio: Float, distanceM: Float, baseGain: Float): ShortArray {
        val resampled = if (kotlin.math.abs(pitchRatio - 1.0f) > 0.015f) linearResample(src, pitchRatio) else src
        val distAtten = (1.0f / (1.0f + distanceM * 0.085f)).coerceIn(0.14f, 1.0f) * baseGain
        // Atmospheric air absorption: gentle 1-pole low-pass deepens with distance
        val lpAlpha = (0.94f - (distanceM / 34.0f) * 0.62f).coerceIn(0.26f, 0.94f)
        val out = ShortArray(resampled.size)
        var lp = 0f
        val fadeIn = min(resampled.size / 10, (SAMPLE_RATE_HZ * 0.018f).toInt()).coerceAtLeast(1)
        val fadeOut = min(resampled.size / 6, (SAMPLE_RATE_HZ * 0.045f).toInt()).coerceAtLeast(1)
        for (i in resampled.indices) {
            val x = resampled[i].toFloat()
            lp += lpAlpha * (x - lp)
            val envIn = if (i < fadeIn) (i.toFloat() / fadeIn) else 1f
            val rem = resampled.size - 1 - i
            val envOut = if (rem < fadeOut) (rem.toFloat() / fadeOut) else 1f
            val v = lp * distAtten * envIn * envOut
            out[i] = v.toInt().coerceIn(-30000, 30000).toShort()
        }
        return out
    }

    /**
     * Multi-formant syrinx / vocal-tract fallback synthesizer used only on headless JVM unit tests
     * or if a field recording cannot be opened.
     */
    fun synthesizeBioacousticFallback(voice: FaunaVoiceId): ShortArray {
        val durSec = when (voice) {
            FaunaVoiceId.BARRED_OWL -> 2.15f
            FaunaVoiceId.ELK_CERVID, FaunaVoiceId.WOLF_COYOTE -> 1.85f
            FaunaVoiceId.PANTHER_PUMA -> 1.25f
            FaunaVoiceId.PACIFIC_CHORUS_FROG -> 0.62f
            else -> 0.92f
        }
        val n = (SAMPLE_RATE_HZ * durSec).toInt()
        val pcm = ShortArray(n)
        var phase = 0.0
        var rng = 0x5E7A13B5 xor voice.ordinal
        var lp = 0.0
        for (i in 0 until n) {
            val t = i.toFloat() / SAMPLE_RATE_HZ
            val u = (t / durSec).coerceIn(0f, 1f)
            rng = rng * 1103515245 + 12345
            val breath = (((rng ushr 16) and 0x7FFF) / 16384.0) - 1.0
            lp += 0.14 * (breath - lp)
            var env = sin(u * PI).toFloat()
            var hz = voice.defaultFreqHz.toDouble()
            var harm = 0.18
            var noiseMix = 0.08
            when (voice) {
                FaunaVoiceId.BARRED_OWL -> {
                    val onsets = floatArrayOf(0.05f, 0.25f, 0.43f, 0.62f, 0.98f, 1.19f, 1.37f, 1.56f)
                    val durs = floatArrayOf(0.15f, 0.14f, 0.14f, 0.23f, 0.15f, 0.14f, 0.14f, 0.42f)
                    val freqs = doubleArrayOf(525.0, 565.0, 540.0, 475.0, 520.0, 555.0, 530.0, 460.0)
                    env = 0f
                    for (k in onsets.indices) {
                        val dt = t - onsets[k]
                        if (dt in 0f..durs[k]) {
                            val ku = dt / durs[k]
                            env = sin(ku * PI).toFloat() * (if (k == 7) (1f - 0.3f * ku) else 1f)
                            hz = freqs[k] * (if (k == 3 || k == 7) (1.0 - 0.24 * ku) else (1.0 - 0.04 * ku))
                        }
                    }
                    harm = 0.14
                    noiseMix = 0.12
                }
                FaunaVoiceId.PACIFIC_CHORUS_FROG -> {
                    val s1 = if (t < 0.22f) sin((t / 0.22f) * PI).toFloat() else 0f
                    val s2 = if (t > 0.28f && t < 0.50f) sin(((t - 0.28f) / 0.22f) * PI).toFloat() else 0f
                    env = (s1 + s2) * (0.55f + 0.45f * sin(2.0 * PI * 82.0 * t).toFloat())
                    hz = 1780.0 + 620.0 * ((t % 0.26f) / 0.26f)
                    harm = 0.28
                }
                FaunaVoiceId.ELK_CERVID -> {
                    hz = 460.0 + 1350.0 * sin(u * PI * 0.85)
                    env = sin(u * PI).toFloat() * (0.85f + 0.15f * sin(t * 26f))
                    harm = 0.24
                    noiseMix = 0.14
                }
                FaunaVoiceId.WOLF_COYOTE -> {
                    hz = 420.0 + 290.0 * sin(u * PI)
                    env = sin(u * PI).toFloat()
                    harm = 0.30
                    noiseMix = 0.10
                }
                FaunaVoiceId.HUMMINGBIRD -> {
                    hz = 58.0 + 14.0 * sin(u * PI)
                    env = sin(u * PI).toFloat() * (0.65f + 0.35f * sin(2.0 * PI * 24.0 * t).toFloat())
                    harm = 0.42
                    noiseMix = 0.15
                }
                else -> {
                    hz = voice.defaultFreqHz * (1.0 - 0.18 * u + 0.08 * sin(u * 3.0 * PI))
                    env = sin(u * PI).toFloat() * exp(-u * 0.8f)
                }
            }
            phase += (2.0 * PI * hz) / SAMPLE_RATE_HZ
            val sig = (sin(phase) + harm * sin(phase * 2.0) + 0.08 * cos(phase * 3.0)) * (1.0 - noiseMix) + lp * noiseMix
            val sample = (sig * env * 0.44 * Short.MAX_VALUE).toInt().coerceIn(-29000, 29000)
            pcm[i] = sample.toShort()
        }
        return pcm
    }
}
