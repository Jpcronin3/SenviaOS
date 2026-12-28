package com.senvia.workspace.audio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Multi-codec container registry, magic-byte signature prober, SAF URI extension-preserving
 * resolver, native C11 MPEG-1/2 + MP2 JNI bridge, and zero-dependency streaming demuxers for
 * RIFF AVI, FLV, and extended WAV / AIFF / AU PCM formats.
 */
object VdjMediaFormatCatalog {

    val AUDIO_EXTS: Set<String> = setOf(
        "mp3", "mp2", "mpga", "ogg", "oga", "opus", "flac", "fla",
        "wav", "wave", "aif", "aiff", "aifc", "au", "snd",
        "m4a", "m4b", "m4r", "aac", "alac", "mka", "amr", "awb", "3ga",
        "ac3", "eac3", "mid", "midi", "smf",
    )

    val VIDEO_EXTS: Set<String> = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "qt", "3gp", "3g2", "3gpp",
        "avi", "divx", "mpg", "mpeg", "mpe", "m1v", "m2v", "m2p", "vob",
        "ts", "m2ts", "mts", "ogv", "flv", "f4v", "wmv", "asf",
    )

    val ALL_EXTS: Set<String> = AUDIO_EXTS + VIDEO_EXTS

    enum class ContainerKind(val shortLabel: String, val isContainerVideo: Boolean) {
        UNKNOWN("UNKNOWN", false),
        MP3_ID3_OR_SYNC("MP3", false),
        OGG_CONTAINER("OGG", false),
        FLAC_NATIVE("FLAC", false),
        RIFF_WAV("WAV", false),
        RIFF_AVI("AVI", true),
        FORM_AIFF("AIFF", false),
        SUN_AU("AU", false),
        MPEG_PS_OR_ES("MPG", true),
        MPEG_TS("TS", true),
        FLV_CONTAINER("FLV", true),
        EBML_MKV_WEBM("MKV/WEBM", true),
        ISOBMFF_MP4_M4A_MOV("MP4/M4A", false),
        MIDI_SMF("MIDI", false),
        ASF_WMV("WMV/ASF", true),
    }

    data class ProbedMediaSignature(
        val kind: ContainerKind,
        val badge: String,
        val likelyHasVideo: Boolean,
        val extension: String,
    )

    fun extensionForMime(mime: String?): String {
        val m = mime?.trim()?.lowercase(Locale.US) ?: return ""
        return when {
            m == "audio/mpeg" || m == "audio/mp3" -> "mp3"
            m == "audio/mp2" -> "mp2"
            m == "audio/ogg" || m == "application/ogg" || m == "audio/vorbis" -> "ogg"
            m == "audio/opus" -> "opus"
            m == "audio/flac" || m == "audio/x-flac" -> "flac"
            m == "audio/wav" || m == "audio/x-wav" || m == "audio/wave" -> "wav"
            m == "audio/aiff" || m == "audio/x-aiff" -> "aiff"
            m == "audio/basic" -> "au"
            m == "audio/mp4" || m == "audio/m4a" || m == "audio/aac" -> "m4a"
            m == "audio/midi" || m == "audio/x-midi" -> "mid"
            m == "audio/ac3" -> "ac3"
            m == "audio/amr" -> "amr"
            m == "video/x-msvideo" || m == "video/avi" || m == "video/msvideo" -> "avi"
            m == "video/mpeg" || m == "video/mpg" -> "mpg"
            m == "video/mp2t" -> "ts"
            m == "video/x-flv" -> "flv"
            m == "video/x-matroska" -> "mkv"
            m == "video/webm" -> "webm"
            m == "video/ogg" -> "ogv"
            m == "video/quicktime" -> "mov"
            m == "video/mp4" -> "mp4"
            m == "video/3gpp" -> "3gp"
            m == "video/x-ms-wmv" || m == "video/x-ms-asf" -> "wmv"
            else -> ""
        }
    }

    fun probeBytes(header: ByteArray, length: Int, extRaw: String): ProbedMediaSignature {
        val ext = extRaw.trim().lowercase(Locale.US)
        fun ascii(off: Int, len: Int): String =
            if (off + len <= length) String(header, off, len, Charsets.ISO_8859_1) else ""
        fun u8(off: Int): Int = if (off < length) header[off].toInt() and 0xFF else 0

        if (length >= 12 && ascii(0, 4) == "RIFF") {
            val form = ascii(8, 4)
            if (form == "AVI " || form == "AVIX") {
                return ProbedMediaSignature(ContainerKind.RIFF_AVI, "AVI", true, ext.ifEmpty { "avi" })
            }
            if (form == "WAVE") {
                return ProbedMediaSignature(ContainerKind.RIFF_WAV, "WAV", false, ext.ifEmpty { "wav" })
            }
        }
        if (length >= 4 && ascii(0, 4) == "fLaC") {
            return ProbedMediaSignature(ContainerKind.FLAC_NATIVE, "FLAC", false, ext.ifEmpty { "flac" })
        }
        if (length >= 4 && ascii(0, 4) == "OggS") {
            val isOpus = length >= 36 && ascii(28, 8) == "OpusHead"
            val isTheora = length >= 35 && ascii(29, 6) == "theora"
            val badge = when {
                isTheora || ext == "ogv" -> "OGV/Theora"
                isOpus || ext == "opus" -> "OGG/Opus"
                else -> "OGG/Vorbis"
            }
            return ProbedMediaSignature(ContainerKind.OGG_CONTAINER, badge, isTheora || ext == "ogv", ext.ifEmpty { "ogg" })
        }
        if (length >= 12 && ascii(0, 4) == "FORM" && (ascii(8, 4) == "AIFF" || ascii(8, 4) == "AIFC")) {
            return ProbedMediaSignature(ContainerKind.FORM_AIFF, ascii(8, 4), false, ext.ifEmpty { "aiff" })
        }
        if (length >= 4 && ascii(0, 4) == ".snd") {
            return ProbedMediaSignature(ContainerKind.SUN_AU, "AU/SND", false, ext.ifEmpty { "au" })
        }
        if (length >= 4 && ascii(0, 4) == "MThd") {
            return ProbedMediaSignature(ContainerKind.MIDI_SMF, "MIDI", false, ext.ifEmpty { "mid" })
        }
        if (length >= 3 && ascii(0, 3) == "FLV") {
            return ProbedMediaSignature(ContainerKind.FLV_CONTAINER, "FLV", true, ext.ifEmpty { "flv" })
        }
        if (length >= 4 && u8(0) == 0x1A && u8(1) == 0x45 && u8(2) == 0xDF && u8(3) == 0xA3) {
            val isAudioMka = (ext == "mka")
            val isWebm = (ext == "webm") || (length >= 40 && String(header, 0, min(length, 256), Charsets.ISO_8859_1).contains("webm"))
            val badge = when {
                isAudioMka -> "MKA"
                isWebm -> "WEBM"
                else -> "MKV"
            }
            return ProbedMediaSignature(ContainerKind.EBML_MKV_WEBM, badge, !isAudioMka, ext.ifEmpty { if (isWebm) "webm" else "mkv" })
        }
        if (length >= 8 && ascii(4, 4) == "ftyp") {
            val brand = ascii(8, 4).lowercase(Locale.US)
            val audioBrand = ext in setOf("m4a", "m4b", "m4r", "aac", "alac", "3ga") || brand.startsWith("m4a") || brand.startsWith("m4b")
            val badge = when {
                audioBrand -> "M4A/AAC"
                ext == "mov" || ext == "qt" || brand.startsWith("qt") -> "MOV"
                ext == "3gp" || ext == "3g2" || brand.startsWith("3gp") -> "3GP"
                else -> "MP4"
            }
            return ProbedMediaSignature(ContainerKind.ISOBMFF_MP4_M4A_MOV, badge, !audioBrand, ext.ifEmpty { "mp4" })
        }
        if (length >= 4 && u8(0) == 0x30 && u8(1) == 0x26 && u8(2) == 0xB2 && u8(3) == 0x75) {
            return ProbedMediaSignature(ContainerKind.ASF_WMV, "WMV/ASF", ext != "wma", ext.ifEmpty { "wmv" })
        }
        if (length >= 3 && ascii(0, 3) == "ID3") {
            return ProbedMediaSignature(ContainerKind.MP3_ID3_OR_SYNC, "MP3", false, ext.ifEmpty { "mp3" })
        }
        if (length >= 4 && u8(0) == 0x00 && u8(1) == 0x00 && u8(2) == 0x01 && (u8(3) == 0xBA || u8(3) == 0xB3 || u8(3) == 0xBB)) {
            return ProbedMediaSignature(ContainerKind.MPEG_PS_OR_ES, "MPG/MPEG", true, ext.ifEmpty { "mpg" })
        }
        if (length >= 190 && u8(0) == 0x47 && u8(188) == 0x47) {
            return ProbedMediaSignature(ContainerKind.MPEG_TS, "MPEG-TS", true, ext.ifEmpty { "ts" })
        }
        if (length >= 2 && u8(0) == 0xFF && (u8(1) and 0xE0) == 0xE0) {
            val layerBits = (u8(1) shr 1) and 0x03
            val badge = when (layerBits) {
                3 -> "MP1"
                2 -> "MP2"
                1 -> "MP3"
                else -> "AAC/ADTS"
            }
            return ProbedMediaSignature(ContainerKind.MP3_ID3_OR_SYNC, badge, false, ext.ifEmpty { if (layerBits == 2) "mp2" else "mp3" })
        }
        return when (ext) {
            "mp3", "mp2", "mpga" -> ProbedMediaSignature(ContainerKind.MP3_ID3_OR_SYNC, ext.uppercase(Locale.US), false, ext)
            "ogg", "oga", "opus" -> ProbedMediaSignature(ContainerKind.OGG_CONTAINER, ext.uppercase(Locale.US), false, ext)
            "flac", "fla" -> ProbedMediaSignature(ContainerKind.FLAC_NATIVE, "FLAC", false, ext)
            "wav", "wave" -> ProbedMediaSignature(ContainerKind.RIFF_WAV, "WAV", false, ext)
            "avi", "divx" -> ProbedMediaSignature(ContainerKind.RIFF_AVI, "AVI", true, ext)
            "mpg", "mpeg", "mpe", "m1v", "m2v", "m2p", "vob" -> ProbedMediaSignature(ContainerKind.MPEG_PS_OR_ES, "MPG", true, ext)
            "ts", "m2ts", "mts" -> ProbedMediaSignature(ContainerKind.MPEG_TS, "MPEG-TS", true, ext)
            "flv", "f4v" -> ProbedMediaSignature(ContainerKind.FLV_CONTAINER, "FLV", true, ext)
            "aif", "aiff", "aifc" -> ProbedMediaSignature(ContainerKind.FORM_AIFF, "AIFF", false, ext)
            "au", "snd" -> ProbedMediaSignature(ContainerKind.SUN_AU, "AU", false, ext)
            "mid", "midi", "smf" -> ProbedMediaSignature(ContainerKind.MIDI_SMF, "MIDI", false, ext)
            "mkv", "webm", "mka" -> ProbedMediaSignature(ContainerKind.EBML_MKV_WEBM, ext.uppercase(Locale.US), ext != "mka", ext)
            "mp4", "m4v", "mov", "qt", "3gp", "3g2", "3gpp", "m4a", "m4b", "aac", "alac" ->
                ProbedMediaSignature(ContainerKind.ISOBMFF_MP4_M4A_MOV, ext.uppercase(Locale.US), ext in VIDEO_EXTS, ext)
            "wmv", "asf" -> ProbedMediaSignature(ContainerKind.ASF_WMV, "WMV/ASF", true, ext)
            else -> ProbedMediaSignature(ContainerKind.UNKNOWN, ext.uppercase(Locale.US).ifEmpty { "MEDIA" }, ext in VIDEO_EXTS, ext)
        }
    }

    fun probeMediaSignature(file: File): ProbedMediaSignature {
        val hdr = ByteArray(256)
        val n = runCatching {
            file.inputStream().use { ins -> ins.read(hdr) }
        }.getOrDefault(0).coerceAtLeast(0)
        return probeBytes(hdr, n, file.extension)
    }

    fun resolveSafUriToPlayableFile(context: Context, uri: Uri): File? {
        // 1) Try direct primary-storage path if it is a DocumentUri pointing to local storage
        runCatching {
            if (android.provider.DocumentsContract.isDocumentUri(context, uri)) {
                val docId = android.provider.DocumentsContract.getDocumentId(uri)
                if (docId.startsWith("primary:")) {
                    val f = File("/storage/emulated/0/" + docId.removePrefix("primary:"))
                    if (f.isFile && f.canRead() && f.length() > 64L) return f
                }
            }
        }
        // 2) Query OpenableColumns.DISPLAY_NAME & ContentResolver.getType so extensions NEVER get lost
        var displayName = ""
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) displayName = cur.getString(0).orEmpty()
            }
        }
        if (displayName.isBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
        }
        val safeBase = displayName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifBlank { "media_${System.currentTimeMillis()}" }
        val existingExt = safeBase.substringAfterLast('.', "").lowercase(Locale.US)
        val mimeExt = extensionForMime(runCatching { context.contentResolver.getType(uri) }.getOrNull())
        val finalName = if (existingExt.isEmpty() || existingExt !in ALL_EXTS) {
            if (mimeExt.isNotEmpty()) "$safeBase.$mimeExt" else safeBase
        } else {
            safeBase
        }
        return runCatching {
            val cacheDir = File(SenviaRuntimeBootstrap.runtimeRoot(context), "audio_cache").apply { mkdirs() }
            val out = File(cacheDir, finalName)
            context.contentResolver.openInputStream(uri)?.use { ins ->
                out.outputStream().use { outs -> ins.copyTo(outs, 16384) }
            }
            if (out.isFile && out.length() > 64L) out else null
        }.getOrNull()
    }
}

object SenviaNativeMpegCodecBridge {
    @Volatile var isLoaded: Boolean = false
        private set

    init {
        isLoaded = runCatching {
            System.loadLibrary("senviapty")
            true
        }.getOrDefault(false)
    }

    external fun nativeOpen(path: String): Long
    external fun nativeGetInfo(handle: Long, outInfo: IntArray)
    external fun nativeDecodeNextVideoRgba(handle: Long, rgbaOut: ByteBuffer): Long
    external fun nativeDecodeNextAudioPcm(handle: Long, pcmOut: ShortArray): Int
    external fun nativeReadRawAudioPacket(handle: Long, pktOut: ByteArray, metaOut: LongArray): Int
    external fun nativeSeekMs(handle: Long, targetMs: Long)
    external fun nativeClose(handle: Long)
}

/**
 * Streaming RandomAccessFile RIFF AVI demuxer supporting Motion-JPEG (MJPG), uncompressed
 * RGB/BGR/YUY2/UYVY, compressed MPEG-4 (XVID/DIVX/FMP4/MP4V), H.264, HEVC, VP8/VP9 video,
 * and PCM (8/16/24/32 int, float32/64), A-law, mu-law, IMA/MS-ADPCM, MP3, AAC, AC3 audio.
 */
class AviRiffDemuxer(private val file: File) : AutoCloseable {
    data class StreamPacket(
        val isVideo: Boolean,
        val fileOffset: Long,
        val size: Int,
        val ptsUs: Long,
        val isKeyFrame: Boolean,
    )

    var width: Int = 0
        private set
    var height: Int = 0
        private set
    var videoFourCc: String = ""
        private set
    var videoMime: String? = null
        private set
    var videoExtraData: ByteArray = ByteArray(0)
        private set
    var videoBitCount: Int = 24
        private set
    var videoFps: Double = 25.0
        private set
    var hasVideo: Boolean = false
        private set
    var hasAudio: Boolean = false
        private set
    var audioTag: Int = 0
        private set
    var audioMime: String? = null
        private set
    var audioSampleRate: Int = 44100
        private set
    var audioChannels: Int = 2
        private set
    var audioBitsPerSample: Int = 16
        private set
    var audioBlockAlign: Int = 4
        private set
    var audioExtraData: ByteArray = ByteArray(0)
        private set
    var durationMs: Long = 0L
        private set

    private var videoStreamIdx = -1
    private var audioStreamIdx = -1
    private val packets = ArrayList<StreamPacket>(1024)
    private var videoIdxList = IntArray(0)
    private var audioIdxList = IntArray(0)
    private var vCursor = 0
    private var aCursor = 0
    private var raf: RandomAccessFile? = null

    init {
        parseFile()
    }

    private fun readU16Le(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    private fun readU32Le(buf: ByteArray, off: Int): Long =
        ((buf[off].toLong() and 0xFFL)) or
            ((buf[off + 1].toLong() and 0xFFL) shl 8) or
            ((buf[off + 2].toLong() and 0xFFL) shl 16) or
            ((buf[off + 3].toLong() and 0xFFL) shl 24)

    private fun fourCcStr(buf: ByteArray, off: Int): String =
        if (off + 4 <= buf.size) String(buf, off, 4, Charsets.ISO_8859_1) else ""

    private fun parseFile() {
        val r = RandomAccessFile(file, "r")
        raf = r
        val fLen = r.length()
        if (fLen < 24L) throw IllegalArgumentException("AVI file too small")
        val hdr = ByteArray(12)
        r.readFully(hdr)
        if (fourCcStr(hdr, 0) != "RIFF" || fourCcStr(hdr, 8) != "AVI ") {
            throw IllegalArgumentException("Not a RIFF AVI file")
        }

        var streamCount = 0
        var lastStrType = ""
        var usPerFrame = 40000L
        var totalFramesHint = 0L

        fun walkList(endPos: Long) {
            val ch = ByteArray(8)
            while (r.filePointer + 8L <= endPos && r.filePointer + 8L <= fLen) {
                r.readFully(ch)
                val cid = fourCcStr(ch, 0)
                val csz = readU32Le(ch, 4)
                val dataStart = r.filePointer
                val nextPos = min(fLen, dataStart + csz + (csz and 1L))
                if (cid == "LIST" && dataStart + 4L <= endPos) {
                    val ltBytes = ByteArray(4)
                    r.readFully(ltBytes)
                    val lt = fourCcStr(ltBytes, 0)
                    when (lt) {
                        "hdrl", "strl" -> walkList(min(endPos, dataStart + csz))
                        "movi" -> scanMovi(min(endPos, dataStart + csz), r, usPerFrame)
                    }
                    r.seek(nextPos)
                } else {
                    when (cid) {
                        "avih" -> if (csz >= 32L) {
                            val b = ByteArray(min(csz, 64L).toInt())
                            r.readFully(b)
                            val upf = readU32Le(b, 0)
                            if (upf in 1000L..1_000_000L) {
                                usPerFrame = upf
                                videoFps = 1_000_000.0 / upf.toDouble()
                            }
                            totalFramesHint = readU32Le(b, 16)
                        }
                        "strh" -> if (csz >= 32L) {
                            val b = ByteArray(min(csz, 64L).toInt())
                            r.readFully(b)
                            val stype = fourCcStr(b, 0)
                            lastStrType = stype
                            if (stype == "vids" && videoStreamIdx < 0) {
                                videoStreamIdx = streamCount
                                val scale = readU32Le(b, 20)
                                val rate = readU32Le(b, 24)
                                if (scale > 0L && rate > 0L) {
                                    videoFps = (rate.toDouble() / scale.toDouble()).coerceIn(1.0, 120.0)
                                    usPerFrame = (1_000_000.0 / videoFps).toLong()
                                }
                            } else if (stype == "auds" && audioStreamIdx < 0) {
                                audioStreamIdx = streamCount
                            }
                            streamCount++
                        }
                        "strf" -> {
                            val b = ByteArray(min(csz, 512L).toInt())
                            r.readFully(b)
                            if (lastStrType == "vids" && streamCount - 1 == videoStreamIdx && b.size >= 40) {
                                width = readU32Le(b, 4).toInt()
                                height = readU32Le(b, 8).toInt()
                                videoBitCount = readU16Le(b, 14)
                                val compInt = readU32Le(b, 16)
                                videoFourCc = if (compInt == 0L) "RGB " else fourCcStr(b, 16).uppercase(Locale.US)
                                videoMime = mapVideoFourCcToMime(videoFourCc)
                                if (b.size > 40) videoExtraData = b.copyOfRange(40, b.size)
                                hasVideo = (width > 0 && abs(height) > 0)
                            } else if (lastStrType == "auds" && streamCount - 1 == audioStreamIdx && b.size >= 16) {
                                audioTag = readU16Le(b, 0)
                                audioChannels = readU16Le(b, 2).coerceIn(1, 2)
                                audioSampleRate = readU32Le(b, 4).toInt().coerceIn(8000, 192000)
                                audioBlockAlign = readU16Le(b, 12).coerceAtLeast(1)
                                audioBitsPerSample = readU16Le(b, 14).let { if (it == 0) 16 else it }
                                if (b.size >= 18) {
                                    val extraLen = readU16Le(b, 16).coerceIn(0, b.size - 18)
                                    if (extraLen > 0) audioExtraData = b.copyOfRange(18, 18 + extraLen)
                                }
                                audioMime = mapAudioTagToMime(audioTag)
                                hasAudio = true
                            }
                        }
                    }
                    r.seek(nextPos)
                }
            }
        }

        walkList(fLen)

        val vList = ArrayList<Int>(packets.size / 2)
        val aList = ArrayList<Int>(packets.size / 2)
        for (i in packets.indices) {
            if (packets[i].isVideo) vList.add(i) else aList.add(i)
        }
        videoIdxList = vList.toIntArray()
        audioIdxList = aList.toIntArray()

        if (videoExtraData.isEmpty() && videoMime == "video/mp4v-es" && videoIdxList.isNotEmpty()) {
            runCatching {
                val p0 = packets[videoIdxList[0]]
                val take = min(p0.size, 256)
                if (take >= 8) {
                    val head = ByteArray(take)
                    r.seek(p0.fileOffset)
                    r.readFully(head)
                    for (idx in 4..take - 4) {
                        if (head[idx] == 0.toByte() && head[idx + 1] == 0.toByte() && head[idx + 2] == 1.toByte() && head[idx + 3] == 0xB6.toByte()) {
                            videoExtraData = head.copyOf(idx)
                            break
                        }
                    }
                }
            }
        }

        val durFromFrames = if (videoIdxList.isNotEmpty()) {
            (videoIdxList.size * usPerFrame) / 1000L
        } else if (totalFramesHint > 0L) {
            (totalFramesHint * usPerFrame) / 1000L
        } else {
            0L
        }
        val durFromAudio = packets.lastOrNull { !it.isVideo }?.ptsUs?.div(1000L) ?: 0L
        durationMs = max(durFromFrames, durFromAudio)
    }

    private fun scanMovi(endPos: Long, r: RandomAccessFile, usPerFrame: Long) {
        val ch = ByteArray(8)
        var vFrameNum = 0L
        var aBytesSeen = 0L
        while (r.filePointer + 8L <= endPos) {
            r.readFully(ch)
            val cid = fourCcStr(ch, 0)
            val csz = readU32Le(ch, 4)
            val start = r.filePointer
            val next = min(endPos, start + csz + (csz and 1L))
            if (cid == "LIST" && start + 4L <= endPos) {
                r.skipBytes(4) // "rec "
                scanMovi(min(endPos, start + csz), r, usPerFrame)
                r.seek(next)
                continue
            }
            if (cid.length == 4 && cid[0].isDigit() && cid[1].isDigit()) {
                val sNum = (cid[0] - '0') * 10 + (cid[1] - '0')
                val kind = cid.substring(2).lowercase(Locale.US)
                if (sNum == videoStreamIdx && (kind == "dc" || kind == "db") && csz > 0L) {
                    packets.add(StreamPacket(true, start, csz.toInt(), vFrameNum * usPerFrame, kind == "db" || vFrameNum == 0L))
                    vFrameNum++
                } else if (sNum == audioStreamIdx && kind == "wb" && csz > 0L) {
                    val bytesPerSec = max(1, audioSampleRate * audioChannels * max(1, audioBitsPerSample / 8)).toLong()
                    val ptsUs = (aBytesSeen * 1_000_000L) / bytesPerSec
                    packets.add(StreamPacket(false, start, csz.toInt(), ptsUs, true))
                    aBytesSeen += csz
                }
            }
            r.seek(next)
        }
    }

    private fun mapVideoFourCcToMime(fcc: String): String? = when (fcc) {
        "FMP4", "XVID", "DIVX", "DX50", "MP4V", "MP4S", "M4S2", "3IV2" -> "video/mp4v-es"
        "H264", "AVC1", "X264", "DAVC" -> "video/avc"
        "HEVC", "H265", "HVC1" -> "video/hevc"
        "VP80" -> "video/x-vnd.on2.vp8"
        "VP90" -> "video/x-vnd.on2.vp9"
        "H263" -> "video/3gpp"
        else -> null // MJPG / JPEG / RGB / YUY2 decoded via software RGBA path
    }

    private fun mapAudioTagToMime(tag: Int): String? = when (tag) {
        0x0050, 0x0055 -> "audio/mpeg"
        0x00FF, 0x1600, 0x1602 -> "audio/mp4a-latm"
        0x2000 -> "audio/ac3"
        0x2001 -> "audio/eac3"
        else -> null // PCM / float / A-law / mu-law / ADPCM decoded in Kotlin
    }

    fun isMjpegVideo(): Boolean = videoFourCc in setOf("MJPG", "JPEG", "AVRN", "JPGL")

    fun isRawUncompressedVideo(): Boolean = videoFourCc in setOf("RGB ", "DIB ", "YUY2", "UYVY", "YV12", "I420")

    fun videoPacketCount(): Int = videoIdxList.size

    fun audioPacketCount(): Int = audioIdxList.size

    @Synchronized
    fun readNextVideoPacket(): Pair<StreamPacket, ByteArray>? {
        if (vCursor >= videoIdxList.size) return null
        val pkt = packets[videoIdxList[vCursor++]]
        val r = raf ?: return null
        val data = ByteArray(pkt.size)
        r.seek(pkt.fileOffset)
        r.readFully(data)
        return pkt to data
    }

    @Synchronized
    fun readNextAudioPacket(): Pair<StreamPacket, ByteArray>? {
        if (aCursor >= audioIdxList.size) return null
        val pkt = packets[audioIdxList[aCursor++]]
        val r = raf ?: return null
        val data = ByteArray(pkt.size)
        r.seek(pkt.fileOffset)
        r.readFully(data)
        return pkt to data
    }

    @Synchronized
    fun seekMs(targetMs: Long) {
        val targetUs = targetMs.coerceAtLeast(0L) * 1000L
        vCursor = videoIdxList.indexOfFirst { packets[it].ptsUs >= targetUs }.let { if (it < 0) 0 else it }
        aCursor = audioIdxList.indexOfFirst { packets[it].ptsUs >= targetUs }.let { if (it < 0) 0 else it }
    }

    fun decodeRawVideoToRgba(raw: ByteArray, outRgba: ByteBuffer): Boolean {
        val w = width
        val h = abs(height)
        val topDown = (height < 0)
        if (w <= 0 || h <= 0 || outRgba.capacity() < w * h * 4) return false
        outRgba.clear()
        val arr = if (outRgba.hasArray()) outRgba.array() else ByteArray(w * h * 4)
        when (videoFourCc) {
            "RGB ", "DIB " -> {
                val bpp = (videoBitCount / 8).coerceAtLeast(3)
                val stride = ((w * bpp + 3) and 3.inv())
                for (y in 0 until h) {
                    val srcY = if (topDown) y else (h - 1 - y)
                    val sRow = srcY * stride
                    val dRow = y * w * 4
                    for (x in 0 until w) {
                        val sp = sRow + x * bpp
                        if (sp + 2 < raw.size) {
                            arr[dRow + x * 4 + 0] = raw[sp + 2]
                            arr[dRow + x * 4 + 1] = raw[sp + 1]
                            arr[dRow + x * 4 + 2] = raw[sp + 0]
                            arr[dRow + x * 4 + 3] = 0xFF.toByte()
                        }
                    }
                }
            }
            "YUY2", "UYVY" -> {
                val yuy2 = (videoFourCc == "YUY2")
                for (y in 0 until h) {
                    val sRow = y * w * 2
                    val dRow = y * w * 4
                    var x = 0
                    while (x + 1 < w && sRow + x * 2 + 3 < raw.size) {
                        val p = sRow + x * 2
                        val y0 = (raw[if (yuy2) p else p + 1].toInt() and 0xFF) - 16
                        val u = (raw[if (yuy2) p + 1 else p].toInt() and 0xFF) - 128
                        val y1 = (raw[if (yuy2) p + 2 else p + 3].toInt() and 0xFF) - 16
                        val v = (raw[if (yuy2) p + 3 else p + 2].toInt() and 0xFF) - 128
                        for (k in 0..1) {
                            val yy = max(0, if (k == 0) y0 else y1)
                            val c = 298 * yy
                            val r = ((c + 409 * v + 128) shr 8).coerceIn(0, 255)
                            val g = ((c - 100 * u - 208 * v + 128) shr 8).coerceIn(0, 255)
                            val b = ((c + 516 * u + 128) shr 8).coerceIn(0, 255)
                            val dp = dRow + (x + k) * 4
                            arr[dp] = r.toByte(); arr[dp + 1] = g.toByte(); arr[dp + 2] = b.toByte(); arr[dp + 3] = 0xFF.toByte()
                        }
                        x += 2
                    }
                }
            }
            else -> return false
        }
        if (!outRgba.hasArray()) outRgba.put(arr, 0, w * h * 4)
        outRgba.position(0)
        return true
    }

    fun decodeAudioChunkToPcm16(data: ByteArray): ShortArray =
        UniversalPcmAudioDemuxer.decodeRawSamplesToPcm16(
            raw = data,
            formatTag = audioTag,
            bitsPerSample = audioBitsPerSample,
            channels = audioChannels,
            blockAlign = audioBlockAlign,
            bigEndian = false,
        )

    @Synchronized
    override fun close() {
        runCatching { raf?.close() }
        raf = null
    }
}

/**
 * Streaming FLV container demuxer: extracts H.264/AVC (converting AVCC length-prefixed NALUs
 * to Annex-B 0x00000001 with SPS/PPS csd-0/csd-1) and AAC / MP3 / PCM audio tags.
 */
class FlvContainerDemuxer(private val file: File) : AutoCloseable {
    data class FlvTagPacket(
        val isVideo: Boolean,
        val isConfig: Boolean,
        val isKeyFrame: Boolean,
        val ptsUs: Long,
        val payload: ByteArray,
    )

    var hasVideo: Boolean = false
        private set
    var hasAudio: Boolean = false
        private set
    var audioMime: String? = null
        private set
    var audioSampleRate: Int = 44100
        private set
    var audioChannels: Int = 2
        private set
    var durationMs: Long = 0L
        private set
    var avcCsd0: ByteArray = ByteArray(0)
        private set
    var avcCsd1: ByteArray = ByteArray(0)
        private set
    var aacCsd0: ByteArray = ByteArray(0)
        private set
    private var naluLenSize: Int = 4
    private var raf: RandomAccessFile? = null
    private val headerOffset: Long

    init {
        val r = RandomAccessFile(file, "r")
        raf = r
        val hdr = ByteArray(9)
        r.readFully(hdr)
        if (hdr[0] != 'F'.code.toByte() || hdr[1] != 'L'.code.toByte() || hdr[2] != 'V'.code.toByte()) {
            throw IllegalArgumentException("Not an FLV stream")
        }
        val flags = hdr[4].toInt() and 0xFF
        hasAudio = (flags and 0x04) != 0
        hasVideo = (flags and 0x01) != 0
        headerOffset = ((hdr[5].toLong() and 0xFFL) shl 24) or ((hdr[6].toLong() and 0xFFL) shl 16) or
            ((hdr[7].toLong() and 0xFFL) shl 8) or (hdr[8].toLong() and 0xFFL)
        r.seek(headerOffset + 4L)
    }

    @Synchronized
    fun readNextTag(): FlvTagPacket? {
        val r = raf ?: return null
        val th = ByteArray(11)
        while (r.filePointer + 11L <= r.length()) {
            r.readFully(th)
            val tagType = th[0].toInt() and 0xFF
            val dataSize = ((th[1].toInt() and 0xFF) shl 16) or ((th[2].toInt() and 0xFF) shl 8) or (th[3].toInt() and 0xFF)
            val ts = ((th[7].toLong() and 0xFFL) shl 24) or ((th[4].toLong() and 0xFFL) shl 16) or
                ((th[5].toLong() and 0xFFL) shl 8) or (th[6].toLong() and 0xFFL)
            if (ts > durationMs) durationMs = ts
            if (dataSize <= 0 || r.filePointer + dataSize > r.length()) return null
            val body = ByteArray(dataSize)
            r.readFully(body)
            if (r.filePointer + 4L <= r.length()) r.skipBytes(4)

            if (tagType == 9 && dataSize >= 5) {
                val frameType = (body[0].toInt() shr 4) and 0x0F
                val codecId = body[0].toInt() and 0x0F
                if (codecId == 7) { // AVC / H.264
                    val avcType = body[1].toInt() and 0xFF
                    if (avcType == 0 && dataSize >= 11) {
                        parseAvcDecoderConfig(body, 5)
                        return FlvTagPacket(true, true, true, ts * 1000L, ByteArray(0))
                    } else if (avcType == 1) {
                        val annexB = avccToAnnexB(body, 5, naluLenSize)
                        if (annexB.isNotEmpty()) {
                            return FlvTagPacket(true, false, frameType == 1, ts * 1000L, annexB)
                        }
                    }
                }
            } else if (tagType == 8 && dataSize >= 2) {
                val fmt = (body[0].toInt() shr 4) and 0x0F
                val srCode = (body[0].toInt() shr 2) and 0x03
                audioChannels = if ((body[0].toInt() and 0x01) == 1) 2 else 1
                audioSampleRate = when (srCode) { 0 -> 5512; 1 -> 11025; 2 -> 22050; else -> 44100 }
                if (fmt == 10 && dataSize >= 2) {
                    audioMime = "audio/mp4a-latm"
                    val aacType = body[1].toInt() and 0xFF
                    if (aacType == 0) {
                        aacCsd0 = body.copyOfRange(2, body.size)
                        return FlvTagPacket(false, true, true, ts * 1000L, aacCsd0)
                    }
                    return FlvTagPacket(false, false, true, ts * 1000L, body.copyOfRange(2, body.size))
                } else if (fmt == 2 || fmt == 14) {
                    audioMime = "audio/mpeg"
                    return FlvTagPacket(false, false, true, ts * 1000L, body.copyOfRange(1, body.size))
                }
            }
        }
        return null
    }

    private fun parseAvcDecoderConfig(body: ByteArray, off: Int) {
        if (off + 7 > body.size) return
        naluLenSize = ((body[off + 4].toInt() and 0x03) + 1).coerceIn(1, 4)
        var p = off + 5
        val spsCount = body[p++].toInt() and 0x1F
        val spsOut = java.io.ByteArrayOutputStream()
        for (i in 0 until spsCount) {
            if (p + 2 > body.size) break
            val sl = ((body[p].toInt() and 0xFF) shl 8) or (body[p + 1].toInt() and 0xFF); p += 2
            if (p + sl > body.size) break
            spsOut.write(byteArrayOf(0, 0, 0, 1))
            spsOut.write(body, p, sl); p += sl
        }
        avcCsd0 = spsOut.toByteArray()
        if (p < body.size) {
            val ppsCount = body[p++].toInt() and 0xFF
            val ppsOut = java.io.ByteArrayOutputStream()
            for (i in 0 until ppsCount) {
                if (p + 2 > body.size) break
                val pl = ((body[p].toInt() and 0xFF) shl 8) or (body[p + 1].toInt() and 0xFF); p += 2
                if (p + pl > body.size) break
                ppsOut.write(byteArrayOf(0, 0, 0, 1))
                ppsOut.write(body, p, pl); p += pl
            }
            avcCsd1 = ppsOut.toByteArray()
        }
    }

    private fun avccToAnnexB(body: ByteArray, start: Int, lenSize: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(body.size - start + 16)
        var p = start
        while (p + lenSize <= body.size) {
            var nl = 0
            for (k in 0 until lenSize) nl = (nl shl 8) or (body[p + k].toInt() and 0xFF)
            p += lenSize
            if (nl <= 0 || p + nl > body.size) break
            out.write(byteArrayOf(0, 0, 0, 1))
            out.write(body, p, nl)
            p += nl
        }
        return out.toByteArray()
    }

    @Synchronized
    fun rewind() {
        raf?.seek(headerOffset + 4L)
    }

    @Synchronized
    override fun close() {
        runCatching { raf?.close() }
        raf = null
    }
}

/**
 * Streaming universal PCM audio demuxer for WAV (8/16/24/32 int, float32/64, A-law, mu-law,
 * IMA-ADPCM, MS-ADPCM, EXTENSIBLE), AIFF/AIFC (big-endian PCM/float32), and Sun AU/.snd.
 */
class UniversalPcmAudioDemuxer(private val file: File) : AutoCloseable {
    var sampleRate: Int = 44100
        private set
    var channels: Int = 2
        private set
    var bitsPerSample: Int = 16
        private set
    var formatTag: Int = 1 // 1=PCM, 3=float, 6=alaw, 7=ulaw, 0x11=IMA-ADPCM
        private set
    var blockAlign: Int = 4
        private set
    var bigEndian: Boolean = false
        private set
    var dataOffset: Long = 0L
        private set
    var dataSize: Long = 0L
        private set
    var durationMs: Long = 0L
        private set
    var codecLabel: String = "PCM"
        private set

    private var raf: RandomAccessFile? = null
    private var curBytePos: Long = 0L

    init {
        val r = RandomAccessFile(file, "r")
        raf = r
        val hdr = ByteArray(min(12L, r.length()).toInt())
        r.readFully(hdr)
        val tag4 = String(hdr, 0, 4, Charsets.ISO_8859_1)
        when (tag4) {
            "RIFF" -> parseWav(r)
            "FORM" -> parseAiff(r)
            ".snd" -> parseAu(r)
            else -> throw IllegalArgumentException("Unsupported PCM container: $tag4")
        }
        val bytesPerFrame = max(1, blockAlign).toDouble()
        val bps = when (formatTag) {
            0x0011 -> max(1.0, sampleRate.toDouble() * blockAlign / max(1.0, (blockAlign - 4 * channels) * 2.0 / channels + 1.0))
            else -> max(1.0, sampleRate.toDouble() * channels * max(1, bitsPerSample / 8))
        }
        durationMs = ((dataSize / max(1.0, bps)) * 1000.0).toLong().coerceAtLeast(0L)
        if (bytesPerFrame <= 0.0) blockAlign = 4
        r.seek(dataOffset)
        curBytePos = 0L
    }

    private fun u16le(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun u32le(b: ByteArray, o: Int) = (b[o].toLong() and 0xFFL) or ((b[o + 1].toLong() and 0xFFL) shl 8) or
        ((b[o + 2].toLong() and 0xFFL) shl 16) or ((b[o + 3].toLong() and 0xFFL) shl 24)
    private fun u16be(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    private fun u32be(b: ByteArray, o: Int) = ((b[o].toLong() and 0xFFL) shl 24) or ((b[o + 1].toLong() and 0xFFL) shl 16) or
        ((b[o + 2].toLong() and 0xFFL) shl 8) or (b[o + 3].toLong() and 0xFFL)

    private fun parseWav(r: RandomAccessFile) {
        bigEndian = false
        r.seek(12L)
        val ch = ByteArray(8)
        while (r.filePointer + 8L <= r.length()) {
            r.readFully(ch)
            val id = String(ch, 0, 4, Charsets.ISO_8859_1)
            val sz = u32le(ch, 4)
            val start = r.filePointer
            if (id == "fmt " && sz >= 16L) {
                val b = ByteArray(min(sz, 64L).toInt())
                r.readFully(b)
                formatTag = u16le(b, 0)
                channels = u16le(b, 2).coerceIn(1, 2)
                sampleRate = u32le(b, 4).toInt().coerceIn(8000, 192000)
                blockAlign = u16le(b, 12).coerceAtLeast(1)
                bitsPerSample = u16le(b, 14).let { if (it == 0) 16 else it }
                if (formatTag == 0xFFFE && b.size >= 40) {
                    formatTag = u16le(b, 24) // WAVE_FORMAT_EXTENSIBLE SubFormat tag
                }
                codecLabel = when (formatTag) {
                    3 -> "WAV Float${bitsPerSample}"
                    6 -> "WAV A-Law"
                    7 -> "WAV u-Law"
                    0x11 -> "WAV IMA-ADPCM"
                    else -> "WAV PCM${bitsPerSample}"
                }
            } else if (id == "data") {
                dataOffset = start
                dataSize = min(sz, r.length() - start)
                return
            }
            r.seek(min(r.length(), start + sz + (sz and 1L)))
        }
    }

    private fun parseAiff(r: RandomAccessFile) {
        bigEndian = true
        r.seek(12L)
        val ch = ByteArray(8)
        while (r.filePointer + 8L <= r.length()) {
            r.readFully(ch)
            val id = String(ch, 0, 4, Charsets.ISO_8859_1)
            val sz = u32be(ch, 4)
            val start = r.filePointer
            if (id == "COMM" && sz >= 18L) {
                val b = ByteArray(min(sz, 32L).toInt())
                r.readFully(b)
                channels = u16be(b, 0).coerceIn(1, 2)
                bitsPerSample = u16be(b, 6).coerceIn(8, 32)
                sampleRate = parseIeee80SampleRate(b, 8).coerceIn(8000, 192000)
                formatTag = if (b.size >= 22 && String(b, 18, 4, Charsets.ISO_8859_1).equals("fl32", ignoreCase = true)) 3 else 1
                blockAlign = channels * max(1, bitsPerSample / 8)
                codecLabel = if (formatTag == 3) "AIFF Float32" else "AIFF PCM${bitsPerSample}"
            } else if (id == "SSND" && sz >= 8L) {
                val offBytes = ByteArray(8)
                r.readFully(offBytes)
                val ssndOff = u32be(offBytes, 0)
                dataOffset = start + 8L + ssndOff
                dataSize = min(sz - 8L - ssndOff, r.length() - dataOffset).coerceAtLeast(0L)
                return
            }
            r.seek(min(r.length(), start + sz + (sz and 1L)))
        }
    }

    private fun parseAu(r: RandomAccessFile) {
        bigEndian = true
        r.seek(0L)
        val b = ByteArray(24)
        r.readFully(b)
        dataOffset = u32be(b, 4)
        val rawSz = u32be(b, 8)
        dataSize = if (rawSz == 0xFFFFFFFFL) (r.length() - dataOffset) else min(rawSz, r.length() - dataOffset)
        val enc = u32be(b, 12).toInt()
        sampleRate = u32be(b, 16).toInt().coerceIn(8000, 192000)
        channels = u32be(b, 20).toInt().coerceIn(1, 2)
        when (enc) {
            1 -> { formatTag = 7; bitsPerSample = 8; codecLabel = "AU u-Law" }
            2 -> { formatTag = 1; bitsPerSample = 8; codecLabel = "AU PCM8" }
            3 -> { formatTag = 1; bitsPerSample = 16; codecLabel = "AU PCM16" }
            4 -> { formatTag = 1; bitsPerSample = 24; codecLabel = "AU PCM24" }
            5 -> { formatTag = 1; bitsPerSample = 32; codecLabel = "AU PCM32" }
            6 -> { formatTag = 3; bitsPerSample = 32; codecLabel = "AU Float32" }
            27 -> { formatTag = 6; bitsPerSample = 8; codecLabel = "AU A-Law" }
            else -> { formatTag = 1; bitsPerSample = 16; codecLabel = "AU PCM" }
        }
        blockAlign = channels * max(1, bitsPerSample / 8)
    }

    private fun parseIeee80SampleRate(b: ByteArray, off: Int): Int {
        val exp = (((b[off].toInt() and 0x7F) shl 8) or (b[off + 1].toInt() and 0xFF)) - 16383
        var mant = 0L
        for (i in 0 until 8) mant = (mant shl 8) or (b[off + 2 + i].toLong() and 0xFFL)
        if (mant == 0L) return 44100
        // Bit 63 is the explicit integer bit in IEEE-80 extended float, so convert unsigned!
        val unsignedMant = (mant ushr 32).toDouble() * 4294967296.0 + (mant and 0xFFFFFFFFL).toDouble()
        return (unsignedMant * 2.0.pow((exp - 63).toDouble())).toInt()
    }

    @Synchronized
    fun readNextPcm16(maxBytes: Int = 8192): ShortArray? {
        val r = raf ?: return null
        val rem = dataSize - curBytePos
        if (rem <= 0L) return null
        val aligned = if (blockAlign > 1) (min(rem, maxBytes.toLong()) / blockAlign) * blockAlign else min(rem, maxBytes.toLong())
        val take = (if (aligned > 0L) aligned else min(rem, maxBytes.toLong())).toInt()
        val buf = ByteArray(take)
        val got = r.read(buf)
        if (got <= 0) return null
        curBytePos += got
        val exact = if (got == buf.size) buf else buf.copyOf(got)
        return decodeRawSamplesToPcm16(exact, formatTag, bitsPerSample, channels, blockAlign, bigEndian)
    }

    @Synchronized
    fun seekMs(targetMs: Long) {
        val r = raf ?: return
        if (durationMs <= 0L || dataSize <= 0L) {
            curBytePos = 0L
            r.seek(dataOffset)
            return
        }
        val frac = (targetMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 0.99)
        var off = (frac * dataSize.toDouble()).toLong()
        if (blockAlign > 1) off = (off / blockAlign) * blockAlign
        curBytePos = off.coerceIn(0L, dataSize)
        r.seek(dataOffset + curBytePos)
    }

    @Synchronized
    override fun close() {
        runCatching { raf?.close() }
        raf = null
    }

    companion object {
        private val IMA_INDEX_TABLE = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)
        private val IMA_STEP_TABLE = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
            34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
            724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
            3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
        )

        private fun ulawDecode(uVal: Int): Short {
            val u = uVal.inv() and 0xFF
            val t = (((u and 0x0F) shl 3) + 0x84) shl ((u and 0x70) shr 4)
            val s = if ((u and 0x80) != 0) (0x84 - t) else (t - 0x84)
            return s.coerceIn(-32768, 32767).toShort()
        }

        private fun alawDecode(aVal: Int): Short {
            val a = aVal xor 0x55
            var t = (a and 0x0F) shl 4
            val seg = (a and 0x70) shr 4
            t = when (seg) { 0 -> t + 8; 1 -> t + 0x108; else -> (t + 0x108) shl (seg - 1) }
            val s = if ((a and 0x80) != 0) t else -t
            return s.coerceIn(-32768, 32767).toShort()
        }

        fun decodeRawSamplesToPcm16(
            raw: ByteArray,
            formatTag: Int,
            bitsPerSample: Int,
            channels: Int,
            blockAlign: Int,
            bigEndian: Boolean,
        ): ShortArray {
            if (raw.isEmpty()) return ShortArray(0)
            val ch = channels.coerceIn(1, 2)
            return when (formatTag) {
                6 -> ShortArray(raw.size) { alawDecode(raw[it].toInt() and 0xFF) }
                7 -> ShortArray(raw.size) { ulawDecode(raw[it].toInt() and 0xFF) }
                0x11 -> decodeImaAdpcm(raw, ch, blockAlign)
                3 -> {
                    val bb = ByteBuffer.wrap(raw).order(if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
                    if (bitsPerSample == 64) {
                        val n = raw.size / 8
                        ShortArray(n) { (bb.getDouble(it * 8).coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort() }
                    } else {
                        val n = raw.size / 4
                        ShortArray(n) { (bb.getFloat(it * 4).coerceIn(-1.0f, 1.0f) * 32767.0f).toInt().toShort() }
                    }
                }
                else -> when (bitsPerSample) {
                    8 -> ShortArray(raw.size) { i ->
                        if (bigEndian) ((raw[i].toInt()) shl 8).coerceIn(-32768, 32767).toShort()
                        else (((raw[i].toInt() and 0xFF) - 128) shl 8).toShort()
                    }
                    24 -> {
                        val n = raw.size / 3
                        ShortArray(n) { i ->
                            val o = i * 3
                            if (bigEndian) ((raw[o].toInt() shl 8) or (raw[o + 1].toInt() and 0xFF)).toShort()
                            else ((raw[o + 2].toInt() shl 8) or (raw[o + 1].toInt() and 0xFF)).toShort()
                        }
                    }
                    32 -> {
                        val bb = ByteBuffer.wrap(raw).order(if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
                        val n = raw.size / 4
                        ShortArray(n) { (bb.getInt(it * 4) shr 16).toShort() }
                    }
                    else -> {
                        val bb = ByteBuffer.wrap(raw).order(if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
                        val n = raw.size / 2
                        ShortArray(n) { bb.getShort(it * 2) }
                    }
                }
            }
        }

        private fun decodeImaAdpcm(raw: ByteArray, ch: Int, blockAlign: Int): ShortArray {
            val blk = blockAlign.coerceAtLeast(ch * 4)
            val out = ArrayList<Short>(raw.size * 2)
            var off = 0
            while (off + ch * 4 <= raw.size) {
                val pred = IntArray(ch)
                val idx = IntArray(ch)
                for (c in 0 until ch) {
                    val p = off + c * 4
                    pred[c] = (raw[p].toInt() and 0xFF) or (raw[p + 1].toInt() shl 8)
                    idx[c] = (raw[p + 2].toInt() and 0xFF).coerceIn(0, 88)
                    out.add(pred[c].coerceIn(-32768, 32767).toShort())
                }
                val end = min(raw.size, off + blk)
                var p = off + ch * 4
                while (p < end) {
                    val wordBytes = min(ch * 4, end - p)
                    for (bi in 0 until wordBytes) {
                        val c = (bi / 4) % ch
                        val bv = raw[p + bi].toInt() and 0xFF
                        for (nibShift in intArrayOf(0, 4)) {
                            val nib = (bv shr nibShift) and 0x0F
                            val step = IMA_STEP_TABLE[idx[c]]
                            var diff = step shr 3
                            if ((nib and 4) != 0) diff += step
                            if ((nib and 2) != 0) diff += step shr 1
                            if ((nib and 1) != 0) diff += step shr 2
                            pred[c] = (if ((nib and 8) != 0) pred[c] - diff else pred[c] + diff).coerceIn(-32768, 32767)
                            idx[c] = (idx[c] + IMA_INDEX_TABLE[nib]).coerceIn(0, 88)
                            out.add(pred[c].toShort())
                        }
                    }
                    p += wordBytes
                }
                off += blk
            }
            return out.toShortArray()
        }
    }
}
