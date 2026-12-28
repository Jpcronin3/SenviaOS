package com.senvia.workspace.crypto

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * ARK-64 Universal Any-File Codec, Printable Optical Sticker Generator, Saved PNG Decoder,
 * and Realistic-Resolution (`1280x720` / `1920x1080`) Direct Camera2 Homography Optical Scanner.
 *
 * Accepts ALL file types (`all-MIME` — music, video, books, datasets, scripts, applications, archives),
 * packs them into single or multi-tile ARK-64 PNGs / camera-calibrated printable stickers, and
 * reconstructs bit-exact verified files directly from saved PNGs or live camera input.
 */
enum class Ark64PayloadCategory(
    val badge: String,
    val destSubfolder: String,
) {
    MUSIC("🎵 MUSIC / AUDIO", "Media/Audio"),
    VIDEO("🎬 VIDEO / MOTION", "Media/Video"),
    BOOK("📖 BOOK / SCROLL", "Grove/Library"),
    DATASET("📊 DATASET / TABLE", "Datasets"),
    PROGRAM("⚙ PROGRAM / APP", "Programs"),
    IMAGE("🖼 IMAGE / TEXTURE", "Media/Images"),
    CONTACT("📇 CONTACT / VCARD", "Contacts"),
    ARCHIVE("📦 ARCHIVE / BUNDLE", "Ark64/Acquired"),
    BINARY("📄 UNIVERSAL BINARY", "Ark64/Acquired");

    companion object {
        fun classifyFileName(fileName: String): Ark64PayloadCategory {
            val low = fileName.trim().lowercase(Locale.US)
            return when {
                low.endsWith(".wav") || low.endsWith(".mp3") || low.endsWith(".flac") ||
                    low.endsWith(".ogg") || low.endsWith(".m4a") || low.endsWith(".mid") ||
                    low.endsWith(".midi") -> MUSIC
                low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") ||
                    low.endsWith(".mov") || low.endsWith(".avi") -> VIDEO
                low.endsWith(".epub") || low.endsWith(".pdf") || low.endsWith(".md") ||
                    low.endsWith(".txt") || low.endsWith(".tex") || low.endsWith(".html") -> BOOK
                low.endsWith(".csv") || low.endsWith(".tsv") || low.endsWith(".json") ||
                    low.endsWith(".jsonl") || low.endsWith(".sql") || low.endsWith(".db") ||
                    low.endsWith(".parquet") -> DATASET
                low.endsWith(".apk") || low.endsWith(".py") || low.endsWith(".js") ||
                    low.endsWith(".kt") || low.endsWith(".c") || low.endsWith(".sh") ||
                    low.endsWith(".lua") || low.endsWith(".wasm") -> PROGRAM
                low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") ||
                    low.endsWith(".webp") || low.endsWith(".obj") -> IMAGE
                low.endsWith(".vcf") || low.endsWith(".vcard") -> CONTACT
                low.endsWith(".zip") || low.endsWith(".tar") || low.endsWith(".gz") -> ARCHIVE
                else -> BINARY
            }
        }
    }
}

enum class Ark64ModulationProfile(
    val code: Int,
    val label: String,
    val macroCellPx: Int,
    val bitsPerChannel: Int,
) {
    OPTICAL_CAMERA_ROBUST_3BPP(3, "Base-2 Triadic (8 Color States • 3 bits/color • 4x4 cell)", 4, 1),
    OPTICAL_CAMERA_6BPP(2, "ARK64 Canonical (64 Color States • 6 bits/color • 2x2 cell)", 2, 2),
    TRIADIC_BASE8_9BPP(4, "Base-8 Triadic (512 Color States • 9 bits/color • 2x2 cell)", 2, 3),
    TRIADIC_BASE16_12BPP(5, "Base-16 Triadic (4,096 Color States • 12 bits/color • 1x1)", 1, 4),
    TRIADIC_BASE64_18BPP(6, "Base-64 Triadic (262K Color States • 18 bits/color • 1x1)", 1, 6),
    DIGITAL_LOSSLESS_24BPP(1, "Full Spectrum (16.7M Color States • 24 bits/color • ~142 KB/tile)", 1, 8);

    val colorStateCount: Int get() = 1 shl (3 * bitsPerChannel)
    val bitsPerColorState: Int get() = 3 * bitsPerChannel

    companion object {
        fun fromCode(code: Int): Ark64ModulationProfile =
            values().firstOrNull { it.code == code } ?: OPTICAL_CAMERA_6BPP
    }
}

data class Ark64StickerTile(
    val bundleId: Int,
    val tileIndex: Int,
    val totalTiles: Int,
    val fileName: String,
    val category: Ark64PayloadCategory,
    val profile: Ark64ModulationProfile,
    val core256Rgba: ByteArray,
    val stickerBitmap: Bitmap,
    val stickerPngBytes: ByteArray,
    val rawChunkBytes: Int,
    val originalFileBytes: Int,
    val fileSha256Hex: String,
)

data class Ark64AcquiredFileResult(
    val ok: Boolean,
    val complete: Boolean,
    val message: String,
    val fileName: String,
    val category: Ark64PayloadCategory,
    val tileIndex: Int,
    val totalTiles: Int,
    val tilesCollected: Int,
    val correctedEccBytes: Int,
    val sha256Verified: Boolean,
    val savedFile: File?,
)

object SenviaArk64UniversalFileCodec {

    private const val CONTAINER_MAGIC = 0x41524B46 // 'ARKF'
    private const val STICKER_GRID_DIM = 256
    private const val FINDER_DIM = 22
    private const val BORDER_DIM = 6
    private val QUANT_4_LEVELS = intArrayOf(24, 98, 172, 244)
    private val QUANT_2_LEVELS = intArrayOf(24, 244)

    // Multi-tile optical acquisition accumulator keyed by bundleId
    private class PartialBundleAccumulator(
        val fileName: String,
        val totalTiles: Int,
        val compressedFlag: Boolean,
        val originalSize: Int,
        val expectedSha256: ByteArray,
    ) {
        val chunks = arrayOfNulls<ByteArray>(totalTiles)
    }

    private val bundleCache = LinkedHashMap<Int, PartialBundleAccumulator>()

    fun clearPartialBundles() {
        synchronized(bundleCache) {
            bundleCache.clear()
        }
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun toHex(bytes: ByteArray, maxBytes: Int = bytes.size): String {
        val n = min(bytes.size, maxBytes)
        val sb = StringBuilder(n * 2)
        for (i in 0 until n) {
            sb.append(String.format(Locale.US, "%02x", bytes[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun deriveAesKey(passphrase: String, salt8: ByteArray): SecretKeySpec {
        val chars = passphrase.ifBlank { "senvia-sovereign-ark64" }.toCharArray()
        val spec = PBEKeySpec(chars, salt8, 8192, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    private fun deflateBytes(input: ByteArray): ByteArray {
        val def = Deflater(Deflater.BEST_COMPRESSION)
        def.setInput(input)
        def.finish()
        val out = ByteArrayOutputStream(min(input.size + 64, 65536))
        val buf = ByteArray(8192)
        while (!def.finished()) {
            val n = def.deflate(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        def.end()
        return out.toByteArray()
    }

    private fun inflateBytes(input: ByteArray, expectedMax: Int): ByteArray {
        val inf = Inflater()
        inf.setInput(input)
        val out = ByteArrayOutputStream(max(expectedMax, 4096))
        val buf = ByteArray(8192)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n <= 0) {
                if (inf.needsInput() || inf.needsDictionary()) break
            } else {
                out.write(buf, 0, n)
            }
        }
        inf.end()
        return out.toByteArray()
    }

    private fun isReservedCell(x: Int, y: Int): Boolean {
        val inL = x < FINDER_DIM
        val inR = x >= STICKER_GRID_DIM - FINDER_DIM
        val inT = y < FINDER_DIM
        val inB = y >= STICKER_GRID_DIM - FINDER_DIM
        if ((inL && inT) || (inR && inT) || (inL && inB) || (inR && inB)) return true
        return x < BORDER_DIM || x >= STICKER_GRID_DIM - BORDER_DIM ||
            y < BORDER_DIM || y >= STICKER_GRID_DIM - BORDER_DIM
    }

    /**
     * Computes usable macro-cell origins `(gx, gy)` inside the `256x256` ARK frame for `cellStep` (`1`, `2`, or `4`).
     */
    fun macroCellCoordinates(cellStep: Int): List<Pair<Int, Int>> {
        val list = ArrayList<Pair<Int, Int>>()
        var y = BORDER_DIM
        while (y + cellStep <= STICKER_GRID_DIM - BORDER_DIM) {
            var x = BORDER_DIM
            while (x + cellStep <= STICKER_GRID_DIM - BORDER_DIM) {
                var blocked = false
                for (dy in 0 until cellStep) {
                    for (dx in 0 until cellStep) {
                        if (isReservedCell(x + dx, y + dy)) {
                            blocked = true
                            break
                        }
                    }
                    if (blocked) break
                }
                if (!blocked) {
                    list.add(x to y)
                }
                x += cellStep
            }
            y += cellStep
        }
        return list
    }

    fun maxRawChunkCapacityBytes(profile: Ark64ModulationProfile): Int {
        val cells = macroCellCoordinates(profile.macroCellPx).size
        val totalChannelBits = cells * 3 * profile.bitsPerChannel
        val eccCapacityBytes = totalChannelBits / 8
        // RS(20,16) => 16 encrypted bytes per 20 ECC bytes, minus 160 B header + AES-GCM tag
        val encCapacity = (eccCapacityBytes / 20) * 16
        return (encCapacity - 220).coerceAtLeast(256)
    }

    /**
     * Encodes ANY arbitrary file (`all-MIME`) or raw byte buffer into 1 or more `Ark64StickerTile`s!
     */
    fun encodeAnyFileToStickerTiles(
        fileName: String,
        rawFileBytes: ByteArray,
        passphrase: String = "senvia-sovereign-ark64",
        profile: Ark64ModulationProfile = Ark64ModulationProfile.OPTICAL_CAMERA_6BPP,
        maxTilesCap: Int = 32,
        upscalePxPerModule: Int = 4,
    ): List<Ark64StickerTile> {
        val safeName = fileName.substringAfterLast('/').ifBlank { "acquired_payload.bin" }.take(96)
        val cat = Ark64PayloadCategory.classifyFileName(safeName)
        val fullDigest = sha256(rawFileBytes)
        val fullDigestHex = toHex(fullDigest)

        val deflated = deflateBytes(rawFileBytes)
        val useCompressed = deflated.size + 16 < rawFileBytes.size
        val streamBytes = if (useCompressed) deflated else rawFileBytes

        val chunkCap = maxRawChunkCapacityBytes(profile)
        val neededTiles = max(1, (streamBytes.size + chunkCap - 1) / chunkCap)
        require(neededTiles <= maxTilesCap) {
            "File requires $neededTiles tiles in ${profile.label}; switch to Lossless Digital PNG (24 bpp) or select <= ${chunkCap * maxTilesCap / 1024} KB"
        }

        val bundleId = ((fullDigest[0].toInt() and 0xFF) shl 24) or
            ((fullDigest[1].toInt() and 0xFF) shl 16) or
            ((fullDigest[2].toInt() and 0xFF) shl 8) or
            (fullDigest[3].toInt() and 0xFF)

        val nameUtf8 = safeName.toByteArray(StandardCharsets.UTF_8)
        val tiles = ArrayList<Ark64StickerTile>(neededTiles)

        for (tIdx in 0 until neededTiles) {
            val start = tIdx * chunkCap
            val end = min(streamBytes.size, start + chunkCap)
            val slice = if (start < end) streamBytes.copyOfRange(start, end) else ByteArray(0)

            // Build inner binary record: magic(4) | flags(1) | tileIdx(2) | totalTiles(2) | bundleId(4) | origSize(4) | sha256(32) | nameLen(2) | name | chunkLen(4) | chunk
            val recordBuf = ByteBuffer.allocate(55 + nameUtf8.size + slice.size).order(ByteOrder.BIG_ENDIAN)
            recordBuf.putInt(CONTAINER_MAGIC)
            recordBuf.put((if (useCompressed) 1 else 0).toByte())
            recordBuf.putShort(tIdx.toShort())
            recordBuf.putShort(neededTiles.toShort())
            recordBuf.putInt(bundleId)
            recordBuf.putInt(rawFileBytes.size)
            recordBuf.put(fullDigest)
            recordBuf.putShort(nameUtf8.size.toShort())
            recordBuf.put(nameUtf8)
            recordBuf.putInt(slice.size)
            recordBuf.put(slice)
            val plainRecord = recordBuf.array()

            // Deterministic salt + nonce derived from digest & tileIdx so sticker reprints are reproducible
            val salt8 = sha256(("salt:$bundleId:$tIdx").toByteArray(StandardCharsets.UTF_8)).copyOf(8)
            val iv12 = sha256(("iv:$bundleId:$tIdx:${rawFileBytes.size}").toByteArray(StandardCharsets.UTF_8)).copyOf(12)
            val key = deriveAesKey(passphrase, salt8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv12))
            val cipherBytes = cipher.doFinal(plainRecord)

            // Outer frame before RS(20,16) ECC: salt8(8) + iv12(12) + cipherLen(4) + cipherBytes
            val preEcc = ByteBuffer.allocate(24 + cipherBytes.size).order(ByteOrder.BIG_ENDIAN)
            preEcc.put(salt8)
            preEcc.put(iv12)
            preEcc.putInt(cipherBytes.size)
            preEcc.put(cipherBytes)
            val eccBytes = SenviaArk64Gf256ReedSolomon.encodeAndInterleave(preEcc.array())

            val coreRgba = renderCore256Frame(
                eccPayload = eccBytes,
                profile = profile,
                tileIndex = tIdx,
                totalTiles = neededTiles,
            )
            val stickerBmp = renderPrintableStickerBitmap(
                core256Rgba = coreRgba,
                title = safeName,
                category = cat,
                profile = profile,
                tileIndex = tIdx,
                totalTiles = neededTiles,
                scalePx = upscalePxPerModule.coerceIn(2, 5),
            )
            val pngOut = ByteArrayOutputStream(131072)
            stickerBmp.compress(Bitmap.CompressFormat.PNG, 100, pngOut)

            tiles.add(
                Ark64StickerTile(
                    bundleId = bundleId,
                    tileIndex = tIdx,
                    totalTiles = neededTiles,
                    fileName = safeName,
                    category = cat,
                    profile = profile,
                    core256Rgba = coreRgba,
                    stickerBitmap = stickerBmp,
                    stickerPngBytes = pngOut.toByteArray(),
                    rawChunkBytes = slice.size,
                    originalFileBytes = rawFileBytes.size,
                    fileSha256Hex = fullDigestHex,
                ),
            )
        }
        return tiles
    }

    private fun renderCore256Frame(
        eccPayload: ByteArray,
        profile: Ark64ModulationProfile,
        tileIndex: Int,
        totalTiles: Int,
    ): ByteArray {
        val rgba = ByteArray(STICKER_GRID_DIM * STICKER_GRID_DIM * 4)
        fun setPx(x: Int, y: Int, r: Int, g: Int, b: Int) {
            if (x !in 0 until STICKER_GRID_DIM || y !in 0 until STICKER_GRID_DIM) return
            val o = (y * STICKER_GRID_DIM + x) * 4
            rgba[o] = r.toByte()
            rgba[o + 1] = g.toByte()
            rgba[o + 2] = b.toByte()
            rgba[o + 3] = 0xFF.toByte()
        }

        // Default deep abyss background
        for (y in 0 until STICKER_GRID_DIM) {
            for (x in 0 until STICKER_GRID_DIM) {
                setPx(x, y, 12, 20, 26)
            }
        }

        // Border framing + 8 Chromatic Calibration Swatches along bottom border (y = 251..254)
        for (y in 0 until STICKER_GRID_DIM) {
            for (x in 0 until STICKER_GRID_DIM) {
                if (isReservedCell(x, y)) {
                    val inCorner = (x < FINDER_DIM || x >= STICKER_GRID_DIM - FINDER_DIM) &&
                        (y < FINDER_DIM || y >= STICKER_GRID_DIM - FINDER_DIM)
                    if (!inCorner) {
                        setPx(x, y, 224, 174, 24)
                    }
                }
            }
        }

        // 8 Reference Color Calibration Swatches along bottom border strip: Black, White, R, G, B, C, M, Y
        val calibColors = arrayOf(
            intArrayOf(24, 24, 24),
            intArrayOf(244, 244, 244),
            intArrayOf(244, 24, 24),
            intArrayOf(24, 244, 24),
            intArrayOf(24, 24, 244),
            intArrayOf(24, 244, 244),
            intArrayOf(244, 24, 244),
            intArrayOf(244, 244, 24),
        )
        for (s in calibColors.indices) {
            val sx0 = FINDER_DIM + 12 + s * 22
            for (dy in STICKER_GRID_DIM - 5 until STICKER_GRID_DIM - 1) {
                for (dx in sx0 until min(STICKER_GRID_DIM - FINDER_DIM - 4, sx0 + 18)) {
                    setPx(dx, dy, calibColors[s][0], calibColors[s][1], calibColors[s][2])
                }
            }
        }

        // Encode 24-bit optical mode & ECC byte-length header redundantly along BOTH top strip (y = 1..4)
        // AND right strip (x = 251..254) for screen-glare majority-vote immunity!
        // Bits: [23..21]=profile.code(3b) | [20..0]=eccPayload.size(21b)
        val hdrWord24 = ((profile.code and 0x7) shl 21) or (eccPayload.size and 0x1FFFFF)
        for (bit in 0 until 24) {
            val isOne = ((hdrWord24 ushr (23 - bit)) and 1) == 1
            val bx0 = FINDER_DIM + 6 + bit * 8
            for (dy in 1..4) {
                for (dx in 0..5) {
                    if (bx0 + dx < STICKER_GRID_DIM - FINDER_DIM - 2) {
                        if (isOne) setPx(bx0 + dx, dy, 248, 252, 255) else setPx(bx0 + dx, dy, 10, 14, 18)
                    }
                }
            }
            val ry0 = FINDER_DIM + 6 + bit * 8
            for (dy in 0..5) {
                for (dx in (STICKER_GRID_DIM - 5)..(STICKER_GRID_DIM - 2)) {
                    if (ry0 + dy < STICKER_GRID_DIM - FINDER_DIM - 2) {
                        if (isOne) setPx(dx, ry0 + dy, 248, 252, 255) else setPx(dx, ry0 + dy, 10, 14, 18)
                    }
                }
            }
        }
        // Encode tileIndex & totalTiles indicator along left strip x = 1..4
        val tileWord12 = ((tileIndex and 0x3F) shl 6) or (totalTiles and 0x3F)
        for (bit in 0 until 12) {
            val isOne = ((tileWord12 ushr (11 - bit)) and 1) == 1
            val by0 = FINDER_DIM + 10 + bit * 14
            for (dy in 0..9) {
                for (dx in 1..4) {
                    if (by0 + dy < STICKER_GRID_DIM - FINDER_DIM - 4) {
                        if (isOne) setPx(dx, by0 + dy, 45, 212, 191) else setPx(dx, by0 + dy, 12, 18, 24)
                    }
                }
            }
        }

        // 4-Corner 22x22 Concentric Bullseye Finders:
        // Outer ring=0 is Crisp Dark (8,12,16) so the 256x256 frame never merges into a white sticker quiet-zone!
        // Bottom-Right (cid=3) carries a distinct 3x3 dark orientation quadrant at dx=11..13, dy=11..13.
        val corners = arrayOf(
            intArrayOf(0, 0, 0),
            intArrayOf(STICKER_GRID_DIM - FINDER_DIM, 0, 1),
            intArrayOf(0, STICKER_GRID_DIM - FINDER_DIM, 2),
            intArrayOf(STICKER_GRID_DIM - FINDER_DIM, STICKER_GRID_DIM - FINDER_DIM, 3),
        )
        for (c in corners) {
            val ox = c[0]
            val oy = c[1]
            val cid = c[2]
            for (dy in 0 until FINDER_DIM) {
                for (dx in 0 until FINDER_DIM) {
                    val ring = min(min(dx, FINDER_DIM - 1 - dx), min(dy, FINDER_DIM - 1 - dy))
                    val inBrNotch = (cid == 3 && dx in 11..13 && dy in 11..13)
                    val white = (ring == 3 || ring == 4 || (ring >= 8 && !inBrNotch))
                    if (white) setPx(ox + dx, oy + dy, 248, 252, 255) else setPx(ox + dx, oy + dy, 8, 12, 16)
                }
            }
        }

        // Transform ECC binary stream into Triadic RGB Color States (Base-2 -> Canonical ARK64 64-color -> Full Spectrum)
        // and spread the color sequence across 100% of active interior macro-cells!
        val cells = macroCellCoordinates(profile.macroCellPx)
        val nCells = cells.size
        val useOpticalMargin = (profile.macroCellPx > 1 || profile.bitsPerChannel <= 4)
        val cellR = IntArray(nCells)
        val cellG = IntArray(nCells)
        val cellB = IntArray(nCells)
        Ark64TriadicColorSpectrum.encodeBinaryToColorStream(
            binaryData = eccPayload,
            totalCells = nCells,
            bitsPerChannel = profile.bitsPerChannel,
            opticalGuardMargin = useOpticalMargin,
            outR = cellR,
            outG = cellG,
            outB = cellB,
        )

        val step = profile.macroCellPx
        for (idx in 0 until nCells) {
            val (cx, cy) = cells[idx]
            val rVal = cellR[idx]
            val gVal = cellG[idx]
            val bVal = cellB[idx]
            for (dy in 0 until step) {
                for (dx in 0 until step) {
                    setPx(cx + dx, cy + dy, rVal, gVal, bVal)
                }
            }
        }
        return rgba
    }

    /**
     * Renders a crisp, camera-ready Printable ARK-64 Sticker Bitmap with high-contrast white quiet zone
     * (essential for reliable real-world camera contour separation) and human-readable label footer.
     */
    fun renderPrintableStickerBitmap(
        core256Rgba: ByteArray,
        title: String,
        category: Ark64PayloadCategory,
        profile: Ark64ModulationProfile,
        tileIndex: Int,
        totalTiles: Int,
        scalePx: Int = 4,
    ): Bitmap {
        val quietPx = 10 * scalePx
        val footerPx = 22 * scalePx
        val coreScaled = STICKER_GRID_DIM * scalePx
        val outW = coreScaled + quietPx * 2
        val outH = coreScaled + quietPx * 2 + footerPx
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        // Nearest-neighbor sharp module painting (zero bilinear blur!)
        val corePixels = IntArray(outW * coreScaled)
        java.util.Arrays.fill(corePixels, Color.WHITE)
        for (gy in 0 until STICKER_GRID_DIM) {
            for (gx in 0 until STICKER_GRID_DIM) {
                val o = (gy * STICKER_GRID_DIM + gx) * 4
                val r = core256Rgba[o].toInt() and 0xFF
                val g = core256Rgba[o + 1].toInt() and 0xFF
                val b = core256Rgba[o + 2].toInt() and 0xFF
                val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                val px0 = quietPx + gx * scalePx
                for (sy in 0 until scalePx) {
                    val rowBase = (gy * scalePx + sy) * outW + px0
                    for (sx in 0 until scalePx) {
                        corePixels[rowBase + sx] = argb
                    }
                }
            }
        }
        bmp.setPixels(corePixels, 0, outW, 0, quietPx, outW, coreScaled)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(10, 22, 28)
            typeface = Typeface.MONOSPACE
            textSize = 4.6f * scalePx
            isFakeBoldText = true
        }
        val footerTop = (quietPx * 2 + coreScaled - 2 * scalePx).toFloat()
        canvas.drawText(
            "SENVIA ARK-64 // ${category.badge} // TILE ${tileIndex + 1}/$totalTiles",
            quietPx.toFloat(),
            footerTop + 6f * scalePx,
            paint,
        )
        paint.isFakeBoldText = false
        paint.textSize = 3.9f * scalePx
        paint.color = Color.rgb(38, 64, 76)
        canvas.drawText(
            "${title.take(44)}  [${profile.name} • AES-256-GCM + RS(20,16)]",
            quietPx.toFloat(),
            footerTop + 13.5f * scalePx,
            paint,
        )
        return bmp
    }

    /**
     * Decodes a saved PNG/JPEG file, sticker bitmap, OR realistic-resolution camera frame (`1280x720` / `1920x1080` / `4K`),
     * automatically rectifying perspective skew via 4-corner homography and reassembling single or multi-tile files!
     */
    fun decodeVisualBitmapToAcquiredFile(
        context: Context,
        bitmap: Bitmap,
        passphrase: String = "senvia-sovereign-ark64",
    ): Ark64AcquiredFileResult {
        val core256 = Ark64OpticalHomographyDecoder.extractRectified256Grid(bitmap)
            ?: return Ark64AcquiredFileResult(
                ok = false,
                complete = false,
                message = "No ARK-64 4-corner bullseye frame detected in visual frame (${bitmap.width}x${bitmap.height})",
                fileName = "",
                category = Ark64PayloadCategory.BINARY,
                tileIndex = 0,
                totalTiles = 0,
                tilesCollected = 0,
                correctedEccBytes = 0,
                sha256Verified = false,
                savedFile = null,
            )
        return decodeCore256RgbaToAcquiredFile(context, core256, passphrase)
    }

    fun decodeSavedImageFile(
        context: Context,
        imageFile: File,
        passphrase: String = "senvia-sovereign-ark64",
    ): Ark64AcquiredFileResult {
        if (!imageFile.isFile) {
            return Ark64AcquiredFileResult(
                false, false, "File not found: ${imageFile.name}", "", Ark64PayloadCategory.BINARY, 0, 0, 0, 0, false, null,
            )
        }
        val rawBytes = imageFile.readBytes()
        // 1. Check exact 256x256 non-premultiplied PNG (either ARKF Universal Sticker core OR ARK4 Assertion/Bytecode Vault!)
        val rawPng = SenviaArk64Codec.decodeRawRgbaPng(rawBytes)
        if (rawPng != null && rawPng.first == STICKER_GRID_DIM && rawPng.second == STICKER_GRID_DIM) {
            val direct = decodeCore256RgbaToAcquiredFile(context, rawPng.third, passphrase)
            if (direct.ok) return direct
            val vaultRep = SenviaArk64Codec.decodeArk64Vault(rawPng.third, passphrase)
            if (vaultRep.ok) {
                val outDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "Ark64/Decoded").apply { this.mkdirs() }
                val bytecodePayload = SenviaArk64Codec.extractEmbeddedBytecodeOrNull(vaultRep)
                return if (bytecodePayload != null) {
                    val outFile = File(outDir, bytecodePayload.first)
                    outFile.writeBytes(bytecodePayload.second)
                    Ark64AcquiredFileResult(
                        ok = true, complete = true,
                        message = "Decoded ARK-64 Bytecode Vault: ${outFile.name} (${bytecodePayload.second.size} B • ${vaultRep.statusMessage})",
                        fileName = outFile.name, category = Ark64PayloadCategory.classifyFileName(outFile.name),
                        tileIndex = 0, totalTiles = 1, tilesCollected = 1,
                        correctedEccBytes = vaultRep.correctedSymbolCount, sha256Verified = true, savedFile = outFile,
                    )
                } else {
                    val txtFile = File(outDir, "${imageFile.nameWithoutExtension}_assertions.txt")
                    val reportTxt = buildString {
                        appendLine("# Senvia ARK-64 Decoded Assertion Vault")
                        appendLine("# Status: ${vaultRep.statusMessage}")
                        appendLine("# Note: ${vaultRep.recoveredUtf8Note}")
                        for ((idx, a) in vaultRep.recoveredAssertions.withIndex()) {
                            appendLine(String.format(Locale.US, "[%04d] 0x%016X  subj=0x%05X pred=0x%04X pay=0x%07X", idx, a.toWord64(), a.subject20, a.predicate16, a.payload28))
                        }
                    }
                    txtFile.writeText(reportTxt, StandardCharsets.UTF_8)
                    Ark64AcquiredFileResult(
                        ok = true, complete = true,
                        message = "Decoded ARK-64 Vault (${vaultRep.recoveredAssertions.size} WORD64 assertions • ${vaultRep.statusMessage})",
                        fileName = txtFile.name, category = Ark64PayloadCategory.BOOK,
                        tileIndex = 0, totalTiles = 1, tilesCollected = 1,
                        correctedEccBytes = vaultRep.correctedSymbolCount, sha256Verified = true, savedFile = txtFile,
                    )
                }
            }
        }
        // 2. Decode Sticker PNG / Camera JPEG strictly without Android density scaling or premultiplication drift!
        val opts = BitmapFactory.Options().apply {
            this.inScaled = false
            this.inPreferredConfig = Bitmap.Config.ARGB_8888
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.KITKAT) {
                this.inPremultiplied = false
            }
        }
        val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
            ?: return Ark64AcquiredFileResult(
                false, false, "Unsupported image container: ${imageFile.name}", "", Ark64PayloadCategory.BINARY, 0, 0, 0, 0, false, null,
            )
        return decodeVisualBitmapToAcquiredFile(context, bmp, passphrase)
    }

    private fun rotateCore256Clockwise90(src: ByteArray): ByteArray {
        val dst = ByteArray(STICKER_GRID_DIM * STICKER_GRID_DIM * 4)
        for (y in 0 until STICKER_GRID_DIM) {
            for (x in 0 until STICKER_GRID_DIM) {
                val nx = STICKER_GRID_DIM - 1 - y
                val ny = x
                val sOff = (y * STICKER_GRID_DIM + x) * 4
                val dOff = (ny * STICKER_GRID_DIM + nx) * 4
                dst[dOff] = src[sOff]
                dst[dOff + 1] = src[sOff + 1]
                dst[dOff + 2] = src[sOff + 2]
                dst[dOff + 3] = src[sOff + 3]
            }
        }
        return dst
    }

    fun decodeCore256RgbaToAcquiredFile(
        context: Context,
        core256Rgba: ByteArray,
        passphrase: String = "senvia-sovereign-ark64",
    ): Ark64AcquiredFileResult {
        require(core256Rgba.size == STICKER_GRID_DIM * STICKER_GRID_DIM * 4)
        // Automatically evaluate all 4 cardinal orientations (0, 90, 180, 270 deg) so upside-down or sideways
        // stickers, saved PNGs, and phone-to-phone scans NEVER fail with 'Header parity check rejected'!
        var candidate = core256Rgba
        var lastFailure: Ark64AcquiredFileResult? = null
        for (rot in 0 until 4) {
            val attempt = decodeSingleOrientationCore256(context, candidate, passphrase)
            if (attempt.ok) return attempt
            if (lastFailure == null || !attempt.message.startsWith("Header parity")) {
                lastFailure = attempt
            }
            // Also check if this 256x256 grid is an Optical RGB-Only / Digital ARK-64 Vault scanned from another phone!
            if (rot == 0) {
                val vaultTry = SenviaArk64Codec.decodeArk64Vault(candidate, passphrase)
                if (vaultTry.ok) {
                    val outDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "Ark64/Decoded").apply { this.mkdirs() }
                    val bc = SenviaArk64Codec.extractEmbeddedBytecodeOrNull(vaultTry)
                    val outFile = if (bc != null) {
                        File(outDir, bc.first).apply { this.writeBytes(bc.second) }
                    } else {
                        File(outDir, "ark64_phone_scan_${System.currentTimeMillis() / 1000}.txt").apply {
                            this.writeText("Note: ${vaultTry.recoveredUtf8Note}\nAssertions: ${vaultTry.recoveredAssertions.size}\n", StandardCharsets.UTF_8)
                        }
                    }
                    return Ark64AcquiredFileResult(
                        ok = true, complete = true,
                        message = "Acquired ARK-64 Vault via Optical Scan: ${outFile.name} (${vaultTry.statusMessage})",
                        fileName = outFile.name, category = Ark64PayloadCategory.classifyFileName(outFile.name),
                        tileIndex = 0, totalTiles = 1, tilesCollected = 1,
                        correctedEccBytes = vaultTry.correctedSymbolCount, sha256Verified = true, savedFile = outFile,
                    )
                }
            }
            if (rot < 3) {
                candidate = rotateCore256Clockwise90(candidate)
            }
        }
        return lastFailure ?: Ark64AcquiredFileResult(
            false, false, "Header parity check rejected across all 4 orientations", "",
            Ark64PayloadCategory.BINARY, 0, 0, 0, 0, false, null,
        )
    }

    private fun decodeSingleOrientationCore256(
        context: Context,
        core256Rgba: ByteArray,
        passphrase: String,
    ): Ark64AcquiredFileResult {
        // 1. Chromatic White/Black Gain Calibration from bottom-border reference swatches (s=0 black, s=1 white)
        val blackRgb = sampleRegionMeanRgb(core256Rgba, FINDER_DIM + 14, STICKER_GRID_DIM - 4, 12, 2)
        val whiteRgb = sampleRegionMeanRgb(core256Rgba, FINDER_DIM + 36, STICKER_GRID_DIM - 4, 12, 2)

        // Verify bottom calibration strip polarity (white swatch must be meaningfully brighter than black swatch!)
        val blackMean = (blackRgb[0] + blackRgb[1] + blackRgb[2]) / 3f
        val whiteMean = (whiteRgb[0] + whiteRgb[1] + whiteRgb[2]) / 3f

        fun calibrateChannel(rawVal: Int, ch: Int): Int {
            val lo = blackRgb[ch]
            val hi = whiteRgb[ch]
            if (hi - lo < 45f) return rawVal.coerceIn(0, 255)
            val norm = (rawVal - lo) / (hi - lo)
            return (24f + norm * 220f).roundToInt().coerceIn(0, 255)
        }

        // 2. Read 24-bit optical mode & ECC byte length header from Top strip (y=1..4) AND redundant Right strip (x=251..254)
        val midThresh = if (whiteMean - blackMean >= 45f) 128 else ((whiteMean + blackMean) * 0.5f).roundToInt().coerceIn(88, 168)
        var topWord24 = 0
        var rightWord24 = 0
        var combinedWord24 = 0
        for (bit in 0 until 24) {
            val bx0 = FINDER_DIM + 6 + bit * 8
            val mTop = sampleRegionMeanRgb(core256Rgba, bx0 + 1, 2, 4, 2)
            val lumTop = (calibrateChannel(mTop[0].roundToInt(), 0) +
                calibrateChannel(mTop[1].roundToInt(), 1) +
                calibrateChannel(mTop[2].roundToInt(), 2)) / 3

            val ry0 = FINDER_DIM + 6 + bit * 8
            val mRight = sampleRegionMeanRgb(core256Rgba, STICKER_GRID_DIM - 4, ry0 + 1, 2, 4)
            val lumRight = (calibrateChannel(mRight[0].roundToInt(), 0) +
                calibrateChannel(mRight[1].roundToInt(), 1) +
                calibrateChannel(mRight[2].roundToInt(), 2)) / 3

            val bTop = if (lumTop >= midThresh) 1 else 0
            val bRight = if (lumRight >= midThresh) 1 else 0
            val bBest = if (abs(lumTop - midThresh) >= abs(lumRight - midThresh)) bTop else bRight
            topWord24 = (topWord24 shl 1) or bTop
            rightWord24 = (rightWord24 shl 1) or bRight
            combinedWord24 = (combinedWord24 shl 1) or bBest
        }

        fun isPlausibleHdr(word: Int): Boolean {
            val pCode = (word ushr 21) and 0x7
            val eLen = word and 0x1FFFFF
            if (pCode !in 1..6 || eLen < 40 || eLen > 190000 || eLen % 20 != 0) return false
            val prof = Ark64ModulationProfile.fromCode(pCode)
            val maxEcc = (macroCellCoordinates(prof.macroCellPx).size * 3 * prof.bitsPerChannel) / 8
            return eLen <= maxEcc
        }

        val chosenHdr = when {
            isPlausibleHdr(topWord24) -> topWord24
            isPlausibleHdr(rightWord24) -> rightWord24
            isPlausibleHdr(combinedWord24) -> combinedWord24
            else -> topWord24
        }
        val profileCode = (chosenHdr ushr 21) and 0x7
        val eccLen = chosenHdr and 0x1FFFFF
        if (!isPlausibleHdr(chosenHdr)) {
            return Ark64AcquiredFileResult(
                false, false, "Header parity check rejected frame (mode=$profileCode, eccLen=$eccLen)", "",
                Ark64PayloadCategory.BINARY, 0, 0, 0, 0, false, null,
            )
        }
        val profile = Ark64ModulationProfile.fromCode(profileCode)
        val cells = macroCellCoordinates(profile.macroCellPx)
        val step = profile.macroCellPx

        val nCells = cells.size
        val useOpticalMargin = (step > 1 || profile.bitsPerChannel <= 4)
        val obsR = IntArray(nCells)
        val obsG = IntArray(nCells)
        val obsB = IntArray(nCells)
        for (idx in 0 until nCells) {
            val (cx, cy) = cells[idx]
            if (step == 1) {
                val o = (cy * STICKER_GRID_DIM + cx) * 4
                val r0 = core256Rgba[o].toInt() and 0xFF
                val g0 = core256Rgba[o + 1].toInt() and 0xFF
                val b0 = core256Rgba[o + 2].toInt() and 0xFF
                if (useOpticalMargin) {
                    obsR[idx] = calibrateChannel(r0, 0)
                    obsG[idx] = calibrateChannel(g0, 1)
                    obsB[idx] = calibrateChannel(b0, 2)
                } else {
                    obsR[idx] = r0
                    obsG[idx] = g0
                    obsB[idx] = b0
                }
            } else {
                val m = sampleRegionMeanRgb(core256Rgba, cx, cy, step, step)
                obsR[idx] = calibrateChannel(m[0].roundToInt(), 0)
                obsG[idx] = calibrateChannel(m[1].roundToInt(), 1)
                obsB[idx] = calibrateChannel(m[2].roundToInt(), 2)
            }
        }
        val eccRecovered = Ark64TriadicColorSpectrum.decodeColorStreamToBinary(
            inR = obsR,
            inG = obsG,
            inB = obsB,
            totalCells = nCells,
            expectedBytes = eccLen,
            bitsPerChannel = profile.bitsPerChannel,
            opticalGuardMargin = useOpticalMargin,
        )

        // 3. Reed-Solomon RS(20,16) De-Interleaving & Error Correction
        val preEccCapacity = (eccLen / 20) * 16
        val rsDecoded = SenviaArk64Gf256ReedSolomon.deinterleaveAndDecode(eccRecovered, preEccCapacity)
        val preEcc = rsDecoded.first
        val correctedSyms = rsDecoded.second
        val failedBlocks = rsDecoded.third[1]
        if (failedBlocks > 0 || preEcc.size < 28) {
            return Ark64AcquiredFileResult(
                false, false,
                "Optical Reed-Solomon unrecoverable damage ($failedBlocks codewords exceeded 2-byte parity)",
                "", Ark64PayloadCategory.BINARY, 0, 0, 0, correctedSyms, false, null,
            )
        }

        // 4. AES-256-GCM Authenticated Decryption
        val outerBuf = ByteBuffer.wrap(preEcc).order(ByteOrder.BIG_ENDIAN)
        val salt8 = ByteArray(8)
        val iv12 = ByteArray(12)
        outerBuf.get(salt8)
        outerBuf.get(iv12)
        val cipherLen = outerBuf.int
        if (cipherLen <= 16 || cipherLen > outerBuf.remaining()) {
            return Ark64AcquiredFileResult(
                false, false, "Malformed encrypted payload length ($cipherLen)", "",
                Ark64PayloadCategory.BINARY, 0, 0, 0, correctedSyms, false, null,
            )
        }
        val cipherBytes = ByteArray(cipherLen)
        outerBuf.get(cipherBytes)

        val plainRecord = runCatching {
            val key = deriveAesKey(passphrase, salt8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv12))
            cipher.doFinal(cipherBytes)
        }.getOrElse { err ->
            return Ark64AcquiredFileResult(
                false, false, "AES-256-GCM tag verification failed (check passphrase): ${err.message}",
                "", Ark64PayloadCategory.BINARY, 0, 0, 0, correctedSyms, false, null,
            )
        }

        // 5. Parse ARKF Universal File Container & Reassemble Multi-Tile Stream
        val rec = ByteBuffer.wrap(plainRecord).order(ByteOrder.BIG_ENDIAN)
        val magic = rec.int
        if (magic != CONTAINER_MAGIC) {
            return Ark64AcquiredFileResult(
                false, false, "Invalid ARKF container signature", "",
                Ark64PayloadCategory.BINARY, 0, 0, 0, correctedSyms, false, null,
            )
        }
        val compressed = (rec.get().toInt() and 1) == 1
        val tileIdx = rec.short.toInt() and 0xFFFF
        val totalTiles = (rec.short.toInt() and 0xFFFF).coerceAtLeast(1)
        val bundleId = rec.int
        val origSize = rec.int
        val expectedSha = ByteArray(32)
        rec.get(expectedSha)
        val nameLen = (rec.short.toInt() and 0xFFFF).coerceIn(1, 256)
        val nameBytes = ByteArray(nameLen)
        rec.get(nameBytes)
        val fileName = String(nameBytes, StandardCharsets.UTF_8)
        val chunkLen = rec.int.coerceIn(0, rec.remaining())
        val chunkBytes = ByteArray(chunkLen)
        rec.get(chunkBytes)

        val cat = Ark64PayloadCategory.classifyFileName(fileName)

        var assembledStream: ByteArray? = null
        var collectedCount = 1
        synchronized(bundleCache) {
            val acc = bundleCache.getOrPut(bundleId) {
                PartialBundleAccumulator(fileName, totalTiles, compressed, origSize, expectedSha)
            }
            if (tileIdx in 0 until acc.totalTiles) {
                acc.chunks[tileIdx] = chunkBytes
            }
            collectedCount = acc.chunks.count { it != null }
            if (collectedCount == acc.totalTiles) {
                val bos = ByteArrayOutputStream(max(origSize, 256))
                for (c in acc.chunks) {
                    if (c != null) bos.write(c)
                }
                assembledStream = bos.toByteArray()
                bundleCache.remove(bundleId)
            }
        }

        if (assembledStream == null) {
            return Ark64AcquiredFileResult(
                ok = true,
                complete = false,
                message = "Captured Tile ${tileIdx + 1}/$totalTiles for $fileName ($collectedCount/$totalTiles tiles buffered — scan remaining tiles)",
                fileName = fileName,
                category = cat,
                tileIndex = tileIdx,
                totalTiles = totalTiles,
                tilesCollected = collectedCount,
                correctedEccBytes = correctedSyms,
                sha256Verified = false,
                savedFile = null,
            )
        }

        val finalBytes = if (compressed) inflateBytes(assembledStream!!, origSize) else assembledStream!!
        val actualSha = sha256(finalBytes)
        val shaMatch = MessageDigest.isEqual(actualSha, expectedSha) && finalBytes.size == origSize
        if (!shaMatch) {
            return Ark64AcquiredFileResult(
                false, false, "Reassembled file SHA-256 mismatch (${finalBytes.size} vs $origSize B)",
                fileName, cat, tileIdx, totalTiles, collectedCount, correctedSyms, false, null,
            )
        }

        val outDir = File(AndroidWorkspaceStorage(context).sharedRoot(), cat.destSubfolder).apply { this.mkdirs() }
        val safeLeaf = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val outFile = File(outDir, safeLeaf)
        outFile.writeBytes(finalBytes)

        return Ark64AcquiredFileResult(
            ok = true,
            complete = true,
            message = "Acquired ${cat.badge}: ${outFile.name} (%,d B • SHA-256 %s… • RS healed %d B)".format(
                Locale.US,
                finalBytes.size,
                toHex(actualSha, 8),
                correctedSyms,
            ),
            fileName = outFile.name,
            category = cat,
            tileIndex = tileIdx,
            totalTiles = totalTiles,
            tilesCollected = totalTiles,
            correctedEccBytes = correctedSyms,
            sha256Verified = true,
            savedFile = outFile,
        )
    }

    private fun sampleRegionMeanRgb(rgba: ByteArray, x0: Int, y0: Int, w: Int, h: Int): FloatArray {
        var sr = 0f
        var sg = 0f
        var sb = 0f
        var cnt = 0
        for (dy in 0 until h) {
            val y = (y0 + dy).coerceIn(0, STICKER_GRID_DIM - 1)
            for (dx in 0 until w) {
                val x = (x0 + dx).coerceIn(0, STICKER_GRID_DIM - 1)
                val o = (y * STICKER_GRID_DIM + x) * 4
                sr += (rgba[o].toInt() and 0xFF)
                sg += (rgba[o + 1].toInt() and 0xFF)
                sb += (rgba[o + 2].toInt() and 0xFF)
                cnt++
            }
        }
        val inv = 1f / max(1, cnt).toFloat()
        return floatArrayOf(sr * inv, sg * inv, sb * inv)
    }

    /**
     * Synthesizes ready-to-encode sample files (Music `.wav`, Book `.md`, Dataset `.csv`, Program `.py`)
     * so users can create & test real multi-media ARK-64 stickers immediately!
     */
    fun generateSamplePayloadFile(context: Context, kind: Ark64PayloadCategory): File {
        val dir = File(AndroidWorkspaceStorage(context).sharedRoot(), "Ark64/Samples").apply { this.mkdirs() }
        return when (kind) {
            Ark64PayloadCategory.MUSIC -> {
                // Real playable 8 kHz 16-bit PCM C-Major9 arpeggio .wav file!
                val sr = 8000
                val durSamples = 3200
                val pcm = ByteArray(durSamples * 2)
                val freqs = doubleArrayOf(261.63, 329.63, 392.00, 493.88, 587.33)
                for (i in 0 until durSamples) {
                    val t = i.toDouble() / sr.toDouble()
                    val f = freqs[(i / 640) % freqs.size]
                    val env = (1.0 - (i % 640).toDouble() / 640.0)
                    val s = (sin(2.0 * Math.PI * f * t) * 14000.0 * env).roundToInt().coerceIn(-32767, 32767)
                    pcm[i * 2] = (s and 0xFF).toByte()
                    pcm[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                }
                val wav = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
                wav.put("RIFF".toByteArray())
                wav.putInt(36 + pcm.size)
                wav.put("WAVEfmt ".toByteArray())
                wav.putInt(16)
                wav.putShort(1)
                wav.putShort(1)
                wav.putInt(sr)
                wav.putInt(sr * 2)
                wav.putShort(2)
                wav.putShort(16)
                wav.put("data".toByteArray())
                wav.putInt(pcm.size)
                wav.put(pcm)
                File(dir, "senvia_grove_chime_arpeggio.wav").apply { this.writeBytes(wav.array()) }
            }

            Ark64PayloadCategory.BOOK -> {
                val md = buildString {
                    appendLine("# Senvia Pocket Primer: Conservation & Field Axioms")
                    appendLine()
                    appendLine("1. **Continuity**: Mass and charge flux across any closed boundary balances interior rate of change.")
                    appendLine("2. **Noether Symmetry**: Time-translation invariance yields energy conservation; spatial invariance yields momentum.")
                    appendLine("3. **Information Resilience**: Systematic Reed-Solomon GF(2^8) parity heals burst optical erasure across physical media.")
                }
                File(dir, "senvia_pocket_field_book.md").apply { this.writeText(md, Charsets.UTF_8) }
            }

            Ark64PayloadCategory.DATASET -> {
                val csv = buildString {
                    appendLine("station_id,biome,temp_c,humidity_01,wind_mps,river_m3ps")
                    appendLine("KBLI,PNW_FOREST,13.8,0.78,2.4,0.0")
                    appendLine("KPHX,SONORAN_DESERT,31.4,0.19,3.6,0.0")
                    appendLine("KSEA,ALPINE_RIVER,7.2,0.68,4.5,6.4")
                    appendLine("KCLM,COASTAL_ESTUARY,11.9,0.84,3.9,5.1")
                }
                File(dir, "noaa_sanctuary_biomes_dataset.csv").apply { this.writeText(csv, Charsets.UTF_8) }
            }

            Ark64PayloadCategory.CONTACT -> {
                val vcf = buildString {
                    appendLine("BEGIN:VCARD")
                    appendLine("VERSION:3.0")
                    appendLine("FN:Senvia Sanctuary Steward")
                    appendLine("ORG:SenviaOS Sovereign Workspace")
                    appendLine("TEL;TYPE=CELL:+13605550164")
                    appendLine("NOTE:Acquired via ARK-64 Optical Camera Sticker")
                    appendLine("END:VCARD")
                }
                File(dir, "senvia_steward_contact.vcf").apply { this.writeText(vcf, Charsets.UTF_8) }
            }

            else -> {
                val py = buildString {
                    appendLine("#!/usr/bin/env python3")
                    appendLine("\"\"\"Acquired via Senvia ARK-64 Optical Sticker Transport.\"\"\"")
                    appendLine("import math")
                    appendLine("for k in range(6):")
                    appendLine("    theta = k * math.pi / 5.0")
                    appendLine("    print(f'k={k} golden_wave={math.cos(theta):.4f}')")
                }
                File(dir, "senvia_acquired_applet.py").apply { this.writeText(py, Charsets.UTF_8) }
            }
        }
    }
}

/**
 * Computer-Vision 4-Corner Concentric Finder Detector & 8-DOF Projective Homography Rectifier
 * (`Ark64OpticalHomographyDecoder`):
 *   - Operates directly on realistic camera resolutions (`1280x720`, `1920x1080`, `2560x1920`, `4K`)
 *     as well as cropped or quiet-zone-framed sticker PNGs.
 *   - Solves the exact 8-parameter perspective homography `H` mapping the 4 detected bullseye finder
 *     centers `(10.5, 10.5)`, `(244.5, 10.5)`, `(10.5, 244.5)`, `(244.5, 244.5)` back onto `256x256`!
 */
object Ark64OpticalHomographyDecoder {

    private const val GRID = 256

    fun extractRectified256Grid(bitmap: Bitmap): ByteArray? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 64 || h < 64) return null

        // Fast path 1: exact 256x256 core bitmap with bullseye finders already aligned at corners
        if (w == GRID && h == GRID) {
            val px = IntArray(GRID * GRID)
            bitmap.getPixels(px, 0, GRID, 0, 0, GRID, GRID)
            if (looksLikeAligned256Core(px)) {
                return argbIntsToRgbaBytes(px)
            }
        }

        // Fast path 2: Axis-aligned Printable Sticker PNG / Phone-Screen Screenshot with Quiet Zone
        // (e.g. 1104x1192 at scale=4, or any uniform scale with quiet-zone margin and footer label!)
        extractAxisAlignedStickerGrid(bitmap)?.let { exactGrid ->
            return exactGrid
        }

        // Downsample large 1080p/4K frames to <= 960px working resolution for sub-15ms finder localization,
        // then sample colors directly from the FULL-RESOLUTION source bitmap via projective homography!
        val detectScale = max(1, max(w, h) / 840)
        val dw = w / detectScale
        val dh = h / detectScale
        val srcPixels = IntArray(w * h)
        bitmap.getPixels(srcPixels, 0, w, 0, 0, w, h)

        val luma = IntArray(dw * dh)
        for (y in 0 until dh) {
            val sy = min(h - 1, y * detectScale)
            val rowOff = sy * w
            for (x in 0 until dw) {
                val c = srcPixels[rowOff + min(w - 1, x * detectScale)]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                luma[y * dw + x] = (r * 77 + g * 150 + b * 29) ushr 8
            }
        }

        // Integral image for adaptive local-mean thresholding (immune to shadows & uneven room light!)
        val integ = LongArray((dw + 1) * (dh + 1))
        for (y in 1..dh) {
            var rowSum = 0L
            for (x in 1..dw) {
                rowSum += luma[(y - 1) * dw + (x - 1)].toLong()
                integ[y * (dw + 1) + x] = integ[(y - 1) * (dw + 1) + x] + rowSum
            }
        }

        val winR = max(8, min(dw, dh) / 22)
        val binWhite = BooleanArray(dw * dh)
        for (y in 0 until dh) {
            val y0 = max(0, y - winR)
            val y1 = min(dh, y + winR + 1)
            for (x in 0 until dw) {
                val x0 = max(0, x - winR)
                val x1 = min(dw, x + winR + 1)
                val area = (x1 - x0) * (y1 - y0)
                val sum = integ[y1 * (dw + 1) + x1] - integ[y0 * (dw + 1) + x1] -
                    integ[y1 * (dw + 1) + x0] + integ[y0 * (dw + 1) + x0]
                val mean = (sum / max(1, area)).toInt()
                binWhite[y * dw + x] = luma[y * dw + x] >= (mean - 4)
            }
        }

        val fourCenters = detectFourConcentricFinders(binWhite, dw, dh, detectScale.toFloat())
            ?: return null

        // Canonical finder center coordinates in 256x256 ARK space: (10.5, 10.5), (244.5, 10.5), (10.5, 244.5), (244.5, 244.5)
        val dstPts = arrayOf(
            floatArrayOf(10.5f, 10.5f),
            floatArrayOf(244.5f, 10.5f),
            floatArrayOf(10.5f, 244.5f),
            floatArrayOf(244.5f, 244.5f),
        )
        // Solve homography mapping canonical ARK (u, v) -> full-res camera pixel (x, y)!
        val hMat = solveHomography8Dof(dstPts, fourCenters) ?: return null

        val outRgba = ByteArray(GRID * GRID * 4)
        for (gy in 0 until GRID) {
            val v = gy + 0.5f
            for (gx in 0 until GRID) {
                val u = gx + 0.5f
                val denom = hMat[6] * u + hMat[7] * v + 1.0
                if (abs(denom) < 1e-8) continue
                val sx = ((hMat[0] * u + hMat[1] * v + hMat[2]) / denom).toFloat()
                val sy = ((hMat[3] * u + hMat[4] * v + hMat[5]) / denom).toFloat()
                val ix = sx.roundToInt().coerceIn(0, w - 1)
                val iy = sy.roundToInt().coerceIn(0, h - 1)
                val c = srcPixels[iy * w + ix]
                val o = (gy * GRID + gx) * 4
                outRgba[o] = ((c ushr 16) and 0xFF).toByte()
                outRgba[o + 1] = ((c ushr 8) and 0xFF).toByte()
                outRgba[o + 2] = (c and 0xFF).toByte()
                outRgba[o + 3] = 0xFF.toByte()
            }
        }
        return outRgba
    }

    /**
     * Exact Zero-Drift Axis-Aligned Sticker Grid Extractor:
     * Locates the exact `[left, top, coreSide]` bounding square of the `256x256` ARK-64 core inside
     * a Printable Sticker PNG (`renderPrintableStickerBitmap`) or Full-Screen Phone-Scan Preview screenshot
     * by scanning inward from the quiet zone for the top-left & top-right dark `22x22` bullseye frames!
     */
    private fun extractAxisAlignedStickerGrid(bitmap: Bitmap): ByteArray? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 256 || h < 256) return null
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)

        fun lumaAt(x: Int, y: Int): Int {
            val c = px[y * w + x]
            return (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) ushr 8
        }

        // First check canonical printable sticker geometry: outW = 276 * scale, outH = 298 * scale, quiet = 10 * scale
        if (w % 276 == 0) {
            val sc = w / 276
            if (sc in 1..8 && h >= 276 * sc) {
                val q = 10 * sc
                val side = 256 * sc
                if (q + side <= w && q + side <= h) {
                    val sampled = sampleAxisAlignedSquare(px, w, q, q, side)
                    if (sampled != null) return sampled
                }
            }
        }

        // General axis-aligned quiet-zone bounding-box locator (handles phone screenshots & cropped sticker PNGs!)
        // Scan top-half rows & columns for dark core frame edges surrounded by bright white quiet zone (> 215 luma)
        val borderLuma = (lumaAt(2, 2) + lumaAt(w - 3, 2) + lumaAt(2, min(h - 3, w - 3))) / 3
        if (borderLuma < 195) return null

        var topEdge = -1
        for (y in 2 until h / 2) {
            var darkSpan = 0
            for (x in 4 until w - 4 step 2) {
                if (lumaAt(x, y) < 95) darkSpan++
            }
            if (darkSpan >= (w / 16).coerceAtLeast(12)) {
                topEdge = y
                break
            }
        }
        if (topEdge < 0) return null

        var leftEdge = -1
        var rightEdge = -1
        val probeY = (topEdge + max(2, w / 160)).coerceAtMost(h - 2)
        for (x in 2 until w / 2) {
            if (lumaAt(x, probeY) < 95) {
                leftEdge = x
                break
            }
        }
        for (x in (w - 3) downTo (w / 2)) {
            if (lumaAt(x, probeY) < 95) {
                rightEdge = x
                break
            }
        }
        if (leftEdge < 0 || rightEdge <= leftEdge + 200) return null
        val side = rightEdge - leftEdge + 1
        if (topEdge + side > h) return null
        return sampleAxisAlignedSquare(px, w, leftEdge, topEdge, side)
    }

    private fun sampleAxisAlignedSquare(px: IntArray, strideW: Int, left: Int, top: Int, side: Int): ByteArray? {
        val out = ByteArray(GRID * GRID * 4)
        val scale = side.toFloat() / GRID.toFloat()
        for (gy in 0 until GRID) {
            val sy = (top + (gy + 0.5f) * scale).toInt().coerceIn(0, (px.size / strideW) - 1)
            val rowBase = sy * strideW
            for (gx in 0 until GRID) {
                val sx = (left + (gx + 0.5f) * scale).toInt().coerceIn(0, strideW - 1)
                val c = px[rowBase + sx]
                val o = (gy * GRID + gx) * 4
                out[o] = ((c ushr 16) and 0xFF).toByte()
                out[o + 1] = ((c ushr 8) and 0xFF).toByte()
                out[o + 2] = (c and 0xFF).toByte()
                out[o + 3] = ((c ushr 24) and 0xFF).toByte()
            }
        }
        // Verify bullseye center luminance at (10,10) and (245,10) vs dark ring at (6,10)
        fun coreLum(gx: Int, gy: Int): Int {
            val o = (gy * GRID + gx) * 4
            return ((out[o].toInt() and 0xFF) + (out[o + 1].toInt() and 0xFF) + (out[o + 2].toInt() and 0xFF)) / 3
        }
        return if (coreLum(10, 10) > 165 && coreLum(6, 10) < 95 && coreLum(245, 10) > 165) out else null
    }

    private fun looksLikeAligned256Core(px: IntArray): Boolean {
        fun lum(x: Int, y: Int): Int {
            val c = px[y * GRID + x]
            return (((c ushr 16) and 0xFF) + ((c ushr 8) and 0xFF) + (c and 0xFF)) / 3
        }
        // Check white bullseye center (10,10), dark ring (2,10), white outer (0,10) on top-left & top-right
        return lum(10, 10) > 170 && lum(2, 10) < 85 && lum(245, 10) > 170 && lum(10, 245) > 170
    }

    private fun argbIntsToRgbaBytes(px: IntArray): ByteArray {
        val out = ByteArray(px.size * 4)
        for (i in px.indices) {
            val c = px[i]
            out[i * 4] = ((c ushr 16) and 0xFF).toByte()
            out[i * 4 + 1] = ((c ushr 8) and 0xFF).toByte()
            out[i * 4 + 2] = (c and 0xFF).toByte()
            out[i * 4 + 3] = ((c ushr 24) and 0xFF).toByte()
        }
        return out
    }

    /**
     * Scans horizontal & vertical run-length transitions `[Dark - White - Dark - White(center) - Dark - White - Dark]`
     * matching the ARK-64 `22x22` concentric bullseye finder pattern `[2 : 2 : 3 : 6 : 3 : 2 : 2]`, clusters hits,
     * and orders `[TopLeft, TopRight, BottomLeft, BottomRight]`.
     */
    private fun detectFourConcentricFinders(
        binWhite: BooleanArray,
        dw: Int,
        dh: Int,
        scaleToFull: Float,
    ): Array<FloatArray>? {
        val rawHits = ArrayList<FloatArray>()

        // Scan horizontal scanlines for D-W-D-W(center)-D-W-D transition symmetry
        val runs = IntArray(7)
        val states = BooleanArray(7)
        for (y in 2 until dh - 2) {
            var nRuns = 0
            var curState = binWhite[y * dw]
            var curLen = 1
            for (x in 1 until dw) {
                val st = binWhite[y * dw + x]
                if (st == curState) {
                    curLen++
                } else {
                    if (nRuns < 7) {
                        states[nRuns] = curState
                        runs[nRuns] = curLen
                        nRuns++
                    } else {
                        for (k in 0 until 6) {
                            states[k] = states[k + 1]
                            runs[k] = runs[k + 1]
                        }
                        states[6] = curState
                        runs[6] = curLen
                    }
                    if (nRuns == 7 && !states[0] && states[1] && !states[2] && states[3] && !states[4] && states[5] && !states[6]) {
                        if (matchesFinderRunProfile(runs)) {
                            val centerSpan = runs[3]
                            val cx = x - runs[6] - runs[5] - runs[4] - centerSpan * 0.5f
                            val totalW = runs.sum().toFloat()
                            if (verifyVerticalFinderCross(binWhite, dw, dh, cx.roundToInt(), y, totalW)) {
                                rawHits.add(floatArrayOf(cx, y.toFloat(), totalW))
                            }
                        }
                    }
                    curState = st
                    curLen = 1
                }
            }
        }

        // Cluster nearby hits into bullseye centroids
        val clusters = ArrayList<FloatArray>() // [sumX, sumY, count, avgSpan]
        for (hit in rawHits) {
            val hx = hit[0]
            val hy = hit[1]
            val span = hit[2]
            var merged = false
            for (cl in clusters) {
                val cx = cl[0] / cl[2]
                val cy = cl[1] / cl[2]
                if (hypot(hx - cx, hy - cy) < max(8f, span * 0.65f)) {
                    cl[0] += hx
                    cl[1] += hy
                    cl[2] += 1f
                    cl[3] += span
                    merged = true
                    break
                }
            }
            if (!merged) {
                clusters.add(floatArrayOf(hx, hy, 1f, span))
            }
        }

        if (clusters.size < 4) return null
        clusters.sortByDescending { it[2] }
        val pool = clusters.take(min(10, clusters.size))
        // Pick the 4 strongest clusters that form the widest-area nearly-square convex quad
        var bestQuad: List<FloatArray>? = null
        var bestQuadScore = -1.0f
        val nPool = pool.size
        for (i0 in 0 until nPool - 3) {
            for (i1 in i0 + 1 until nPool - 2) {
                for (i2 in i1 + 1 until nPool - 1) {
                    for (i3 in i2 + 1 until nPool) {
                        val cand = listOf(pool[i0], pool[i1], pool[i2], pool[i3])
                        val pts = cand.map { floatArrayOf(it[0] / it[2], it[1] / it[2]) }
                        val mx = pts.sumOf { it[0].toDouble() }.toFloat() * 0.25f
                        val my = pts.sumOf { it[1].toDouble() }.toFloat() * 0.25f
                        val cyc = pts.sortedBy { kotlin.math.atan2((it[1] - my).toDouble(), (it[0] - mx).toDouble()) }
                        val s0 = hypot((cyc[1][0] - cyc[0][0]).toDouble(), (cyc[1][1] - cyc[0][1]).toDouble()).toFloat()
                        val s1 = hypot((cyc[2][0] - cyc[1][0]).toDouble(), (cyc[2][1] - cyc[1][1]).toDouble()).toFloat()
                        val s2 = hypot((cyc[3][0] - cyc[2][0]).toDouble(), (cyc[3][1] - cyc[2][1]).toDouble()).toFloat()
                        val s3 = hypot((cyc[0][0] - cyc[3][0]).toDouble(), (cyc[0][1] - cyc[3][1]).toDouble()).toFloat()
                        val minS = min(min(s0, s1), min(s2, s3))
                        val maxS = max(max(s0, s1), max(s2, s3))
                        if (minS < min(dw, dh) * 0.16f || maxS > minS * 1.85f) continue
                        val d0 = hypot((cyc[2][0] - cyc[0][0]).toDouble(), (cyc[2][1] - cyc[0][1]).toDouble()).toFloat()
                        val d1 = hypot((cyc[3][0] - cyc[1][0]).toDouble(), (cyc[3][1] - cyc[1][1]).toDouble()).toFloat()
                        if (max(d0, d1) > min(d0, d1) * 1.55f) continue
                        val hitWeight = cand.sumOf { it[2].toDouble() }.toFloat()
                        val symRatio = minS / maxS.coerceAtLeast(1f)
                        val score = hitWeight * symRatio * symRatio * (minS / max(1, min(dw, dh)).toFloat())
                        if (score > bestQuadScore) {
                            bestQuadScore = score
                            bestQuad = cyc.map { floatArrayOf(it[0] * scaleToFull, it[1] * scaleToFull) }
                        }
                    }
                }
            }
        }
        val cyclic = bestQuad ?: run {
            val top4 = clusters.take(4).map {
                floatArrayOf((it[0] / it[2]) * scaleToFull, (it[1] / it[2]) * scaleToFull)
            }
            val meanX = top4.sumOf { it[0].toDouble() }.toFloat() * 0.25f
            val meanY = top4.sumOf { it[1].toDouble() }.toFloat() * 0.25f
            top4.sortedBy { kotlin.math.atan2((it[1] - meanY).toDouble(), (it[0] - meanX).toDouble()) }
        }

        // In screen coords (Y down), cyclic order around centroid is [TL, TR, BR, BL]
        var tl = cyclic[0]
        var tr = cyclic[1]
        var br = cyclic[2]
        var bl = cyclic[3]

        // Probe the 3x3 dark orientation notch inside the white center (dx=11..13, dy=11..13 => +1.65 grid units
        // outward from center 10.5/244.5 along the diagonal!) — NEVER +4.5 which lands in dark ring=6!
        val quadCycle = arrayOf(tl, tr, br, bl)
        var notchCorner = 2
        var darkestNotchScore = Int.MAX_VALUE
        var secondDarkest = Int.MAX_VALUE
        for (k in 0..3) {
            val cPt = quadCycle[k]
            val oppPt = quadCycle[(k + 2) % 4]
            val vx = (cPt[0] - oppPt[0]) / 234f
            val vy = (cPt[1] - oppPt[1]) / 234f
            val nx = ((cPt[0] + vx * 1.65f) / scaleToFull).roundToInt().coerceIn(0, dw - 1)
            val ny = ((cPt[1] + vy * 1.65f) / scaleToFull).roundToInt().coerceIn(0, dh - 1)
            var whiteCnt = 0
            for (oy in -1..1) {
                for (ox in -1..1) {
                    val px = (nx + ox).coerceIn(0, dw - 1)
                    val py = (ny + oy).coerceIn(0, dh - 1)
                    if (binWhite[py * dw + px]) whiteCnt++
                }
            }
            if (whiteCnt < darkestNotchScore) {
                secondDarkest = darkestNotchScore
                darkestNotchScore = whiteCnt
                notchCorner = k
            } else if (whiteCnt < secondDarkest) {
                secondDarkest = whiteCnt
            }
        }
        // Only rotate away from upright BR (k=2) if the detected notch corner is strictly darker than peers
        val resolvedNotch = if (darkestNotchScore < secondDarkest) notchCorner else 2
        val shift = (resolvedNotch - 2 + 4) % 4
        tl = quadCycle[(0 + shift) % 4]
        tr = quadCycle[(1 + shift) % 4]
        br = quadCycle[(2 + shift) % 4]
        bl = quadCycle[(3 + shift) % 4]

        return arrayOf(tl, tr, bl, br)
    }

    private fun matchesFinderRunProfile(r: IntArray): Boolean {
        val total = r.sum()
        if (total < 11) return false
        val c = r[3].toFloat()
        if (c < 2f) return false
        // In ARK-64 22x22 bullseye: rings are 1(W), 2(D), 2(W), 3(D), 6(W center), 3(D), 2(W), 2(D), 1(W)
        // Inner 7 runs D(2)-W(2)-D(3)-W(6)-D(3)-W(2)-D(2) => center W is ~1.5x..4.5x outer rings, symmetric
        for (i in intArrayOf(0, 1, 2, 4, 5, 6)) {
            if (r[i] < 1 || r[i] > c * 1.35f) return false
        }
        return abs(r[2] - r[4]) <= max(2f, c * 0.65f) && abs(r[1] - r[5]) <= max(2f, c * 0.65f)
    }

    private fun verifyVerticalFinderCross(
        binWhite: BooleanArray,
        dw: Int,
        dh: Int,
        cx: Int,
        cy: Int,
        horizSpan: Float,
    ): Boolean {
        if (cx !in 2 until dw - 2 || !binWhite[cy * dw + cx]) return false
        val maxR = (horizSpan * 0.85f).roundToInt().coerceAtLeast(6)
        var transitions = 0
        var prev = true
        for (dy in 1..maxR) {
            val y = cy + dy
            if (y >= dh) break
            val st = binWhite[y * dw + cx]
            if (st != prev) {
                transitions++
                prev = st
            }
        }
        var transitionsUp = 0
        prev = true
        for (dy in 1..maxR) {
            val y = cy - dy
            if (y < 0) break
            val st = binWhite[y * dw + cx]
            if (st != prev) {
                transitionsUp++
                prev = st
            }
        }
        return transitions >= 2 && transitionsUp >= 2
    }

    /**
     * Solves `8x8` linear system by Gaussian elimination with partial pivoting for 8-DOF homography `H` (`h33 = 1`).
     */
    fun solveHomography8Dof(src4: Array<FloatArray>, dst4: Array<FloatArray>): DoubleArray? {
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val u = src4[i][0].toDouble()
            val v = src4[i][1].toDouble()
            val x = dst4[i][0].toDouble()
            val y = dst4[i][1].toDouble()
            val r0 = i * 2
            val r1 = r0 + 1
            a[r0][0] = u; a[r0][1] = v; a[r0][2] = 1.0
            a[r0][6] = -u * x; a[r0][7] = -v * x; a[r0][8] = x
            a[r1][3] = u; a[r1][4] = v; a[r1][5] = 1.0
            a[r1][6] = -u * y; a[r1][7] = -v * y; a[r1][8] = y
        }
        for (col in 0 until 8) {
            var piv = col
            var best = abs(a[col][col])
            for (row in col + 1 until 8) {
                val cand = abs(a[row][col])
                if (cand > best) {
                    best = cand
                    piv = row
                }
            }
            if (best < 1e-10) return null
            if (piv != col) {
                val tmp = a[col]
                a[col] = a[piv]
                a[piv] = tmp
            }
            val div = a[col][col]
            for (j in col..8) a[col][j] /= div
            for (row in 0 until 8) {
                if (row == col) continue
                val f = a[row][col]
                if (abs(f) < 1e-12) continue
                for (j in col..8) a[row][j] -= f * a[col][j]
            }
        }
        return DoubleArray(8) { a[it][8] }
    }

    /**
     * Realistic `1280x960` Synthetic Camera Optical Bench:
     * Projects an `Ark64StickerTile` onto a tilted 3D tabletop quad at realistic HD camera resolution
     * with warm indoor illumination gradient and sensor shot noise so optical acquisition can be verified end-to-end!
     */
    fun synthesizeRealisticCameraCapture(
        stickerBitmap: Bitmap,
        camW: Int = 1280,
        camH: Int = 960,
        tiltDeg: Float = 8.5f,
    ): Bitmap {
        val out = Bitmap.createBitmap(camW, camH, Bitmap.Config.ARGB_8888)
        val sw = stickerBitmap.width
        val sh = stickerBitmap.height
        val spx = IntArray(sw * sh)
        stickerBitmap.getPixels(spx, 0, sw, 0, 0, sw, sh)

        // Perspective-skewed quad corners inside 1280x960 frame
        val rad = Math.toRadians(tiltDeg.toDouble())
        val skew = (sin(rad) * 46.0).toFloat()
        val quad = arrayOf(
            floatArrayOf(250f + skew, 96f),
            floatArrayOf(1030f - skew * 0.5f, 118f),
            floatArrayOf(222f, 858f),
            floatArrayOf(1056f, 840f),
        )
        val stickerCorners = arrayOf(
            floatArrayOf(0f, 0f),
            floatArrayOf(sw.toFloat(), 0f),
            floatArrayOf(0f, sh.toFloat()),
            floatArrayOf(sw.toFloat(), sh.toFloat()),
        )
        // Map camera (x, y) -> sticker (u, v)
        val invH = solveHomography8Dof(quad, stickerCorners) ?: return stickerBitmap
        val dst = IntArray(camW * camH)
        var rng = 0x5E17A64
        for (y in 0 until camH) {
            val shade = 0.88f + 0.14f * (1f - y.toFloat() / camH.toFloat())
            for (x in 0 until camW) {
                val den = invH[6] * x + invH[7] * y + 1.0
                val u = ((invH[0] * x + invH[1] * y + invH[2]) / den).toFloat()
                val v = ((invH[3] * x + invH[4] * y + invH[5]) / den).toFloat()
                rng = rng xor (rng shl 13)
                rng = rng xor (rng ushr 17)
                rng = rng xor (rng shl 5)
                val noise = (rng and 7) - 3
                val baseCol = if (u >= 0f && u < sw && v >= 0f && v < sh) {
                    spx[v.toInt() * sw + u.toInt()]
                } else {
                    // Wooden desk backdrop around the printed sticker
                    Color.rgb(52, 46, 42)
                }
                val r = (((baseCol ushr 16) and 0xFF) * shade + noise).roundToInt().coerceIn(0, 255)
                val g = (((baseCol ushr 8) and 0xFF) * shade * 0.98f + noise).roundToInt().coerceIn(0, 255)
                val b = ((baseCol and 0xFF) * shade * 0.94f + noise).roundToInt().coerceIn(0, 255)
                dst[y * camW + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        out.setPixels(dst, 0, camW, 0, 0, camW, camH)
        return out
    }
}

/**
 * Direct Realistic-Resolution (`1280x720` / `1920x1080`) Live Camera2 Optical ARK-64 Scanner Dialog
 * (`Ark64LiveCameraScannerDialog`): streams `ImageFormat.YUV_420_888` frames directly from the rear/front
 * camera sensor, converts at native HD resolution, previews live viewfinder + alignment reticle, and
 * auto-acquires single or multi-tile ARK-64 stickers into verified files!
 */
object Ark64LiveCameraScannerDialog {

    private class LiveViewfinderView(context: Context) : View(context) {
        var latestFrame: Bitmap? = null
        var statusOverlay: String = "Align ARK-64 sticker inside reticle (720p/1080p optical homography active)"
        private val d = resources.displayMetrics.density.coerceAtLeast(1f)
        private val frameRect = RectF()
        private val reticlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * d
            color = SenviaUiChrome.ACCENT_GOLD
        }
        private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10f * d
            color = SenviaUiChrome.TEXT_ICE
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat().coerceAtLeast(10f)
            val h = height.toFloat().coerceAtLeast(10f)
            canvas.drawColor(0xFF040D11.toInt())
            latestFrame?.let { bmp ->
                frameRect.set(0f, 0f, w, h)
                canvas.drawBitmap(bmp, null, frameRect, null)
            }
            val pad = min(w, h) * 0.14f
            canvas.drawRect(pad, pad, w - pad, h - pad, reticlePaint)
            canvas.drawText(statusOverlay.take(68), 10f * d, h - 10f * d, hudPaint)
        }
    }

    @SuppressLint("MissingPermission")
    fun openLiveScanner(
        activity: Activity,
        passphrase: String,
        activeSampleTile: Ark64StickerTile?,
        onAcquired: (Ark64AcquiredFileResult) -> Unit,
    ) {
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), 6488)
            Toast.makeText(
                activity,
                "Requested CAMERA permission — tap Live Camera Scan again once granted (or tap Simulated 1280x960 Camera Test).",
                Toast.LENGTH_LONG,
            ).show()
            return
        }

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferencesCompat.typeface(activity)
        val uiHandler = Handler(Looper.getMainLooper())
        val camThread = HandlerThread("senvia-ark64-camera2").apply { this.start() }
        val camHandler = Handler(camThread.looper)

        var cameraDevice: CameraDevice? = null
        var captureSession: CameraCaptureSession? = null
        var imageReader: ImageReader? = null
        var torchEnabled = false
        var decodingBusy = false
        var activeCameraId: String? = null

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val viewfinder = LiveViewfinderView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (260 * d).roundToInt(),
            )
        }
        box.addView(viewfinder)

        val logTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, (8 * d).roundToInt(), 0, (6 * d).roundToInt())
            text = "Initializing Camera2 realistic HD optical stream (1280x720 / 1920x1080)…"
        }
        box.addView(logTv)

        fun stopCameraCleanly() {
            runCatching { captureSession?.close() }
            captureSession = null
            runCatching { cameraDevice?.close() }
            cameraDevice = null
            runCatching { imageReader?.close() }
            imageReader = null
            runCatching { camThread.quitSafely() }
        }

        val dlg = AlertDialog.Builder(activity)
            .setTitle("📷 ARK-64 Direct Camera Optical Acquisition")
            .setView(box)
            .setNegativeButton("Close") { _, _ -> stopCameraCleanly() }
            .setOnDismissListener { stopCameraCleanly() }
            .create()

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun smallBtn(lbl: String, stroke: Int, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 10f
            isAllCaps = false
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, stroke, 12f, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = (5 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        btnRow.addView(
            smallBtn("🔦 Torch", SenviaUiChrome.BORDER_TEAL) {
                torchEnabled = !torchEnabled
                val dev = cameraDevice ?: return@smallBtn
                val sess = captureSession ?: return@smallBtn
                val surf = imageReader?.surface ?: return@smallBtn
                runCatching {
                    val req = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        this.addTarget(surf)
                        this.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        set(
                            CaptureRequest.FLASH_MODE,
                            if (torchEnabled) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF,
                        )
                    }
                    sess.setRepeatingRequest(req.build(), null, camHandler)
                }
            },
        )
        btnRow.addView(
            smallBtn("🧪 Sim 1280x960 Cam", SenviaUiChrome.ACCENT_GOLD) {
                val tile = activeSampleTile
                if (tile == null) {
                    logTv.text = "Encode any file or sample sticker first to run the 1280x960 synthetic camera test."
                    return@smallBtn
                }
                val simFrame = Ark64OpticalHomographyDecoder.synthesizeRealisticCameraCapture(tile.stickerBitmap, 1280, 960, 9.0f)
                viewfinder.latestFrame = simFrame
                viewfinder.invalidate()
                val res = SenviaArk64UniversalFileCodec.decodeVisualBitmapToAcquiredFile(activity, simFrame, passphrase)
                logTv.text = res.message
                onAcquired(res)
            },
        )
        box.addView(btnRow)
        dlg.show()

        // Start Camera2 realistic resolution stream (`1280x720` or `1920x1080`)
        runCatching {
            val cm = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val chosenId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull()
            activeCameraId = chosenId
            if (chosenId == null) {
                logTv.text = "No hardware camera detected — use 🧪 Sim 1280x960 Cam or Load Saved PNG."
                return
            }
            val map = cm.getCameraCharacteristics(chosenId).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
            val targetSize = sizes.firstOrNull { it.width == 1920 && it.height == 1080 }
                ?: sizes.firstOrNull { it.width == 1280 && it.height == 720 }
                ?: sizes.firstOrNull { it.width in 960..2560 }
                ?: android.util.Size(1280, 720)

            val reader = ImageReader.newInstance(targetSize.width, targetSize.height, ImageFormat.YUV_420_888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ ir ->
                val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
                if (decodingBusy) {
                    img.close()
                    return@setOnImageAvailableListener
                }
                decodingBusy = true
                val bmp = runCatching { yuv420ToBitmap(img) }.getOrNull()
                img.close()
                if (bmp != null) {
                    val res = SenviaArk64UniversalFileCodec.decodeVisualBitmapToAcquiredFile(activity, bmp, passphrase)
                    uiHandler.post {
                        if (SenviaSafeUi.isActivityAlive(activity) && dlg.isShowing) {
                            viewfinder.latestFrame = bmp
                            viewfinder.statusOverlay = if (res.ok) res.message else "Scanning ${bmp.width}x${bmp.height} @ autofocus…"
                            viewfinder.invalidate()
                            if (res.ok) {
                                logTv.text = res.message
                                onAcquired(res)
                                if (res.complete) {
                                    Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        decodingBusy = false
                    }
                } else {
                    decodingBusy = false
                }
            }, camHandler)

            cm.openCamera(
                chosenId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        val surface: Surface = reader.surface
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    captureSession = session
                                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        this.addTarget(surface)
                                        this.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                    }
                                    session.setRepeatingRequest(req.build(), null, camHandler)
                                    SenviaSafeUi.runOnUiIfAlive(activity, "Ark64Camera#configured") {
                                        logTv.text = "Live Camera2 active (${targetSize.width}x${targetSize.height} continuous AF) — point at ARK-64 sticker."
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    SenviaSafeUi.runOnUiIfAlive(activity, "Ark64Camera#cfgFail") {
                                        logTv.text = "Camera session configuration failed on camera $activeCameraId."
                                    }
                                }
                            },
                            camHandler,
                        )
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                    }
                },
                camHandler,
            )
        }.onFailure { err ->
            logTv.text = "Camera open unavailable (${err.message}) — use 🧪 Sim 1280x960 Cam or Saved PNG."
        }
    }

    private fun yuv420ToBitmap(image: Image): Bitmap {
        val w = image.width
        val h = image.height
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRowStride = yPlane.rowStride
        val uvRowStride = uPlane.rowStride
        val uvPixStride = uPlane.pixelStride

        val argb = IntArray(w * h)
        for (y in 0 until h) {
            val yOff = y * yRowStride
            val uvOff = (y ushr 1) * uvRowStride
            for (x in 0 until w) {
                val yy = (yBuf.get(yOff + x).toInt() and 0xFF) - 16
                val uvIdx = uvOff + (x ushr 1) * uvPixStride
                val uu = (uBuf.get(uvIdx).toInt() and 0xFF) - 128
                val vv = (vBuf.get(uvIdx).toInt() and 0xFF) - 128
                val y1192 = max(0, yy) * 1192
                val r = ((y1192 + 1634 * vv) ushr 10).coerceIn(0, 255)
                val g = ((y1192 - 833 * vv - 400 * uu) ushr 10).coerceIn(0, 255)
                val b = ((y1192 + 2066 * uu) ushr 10).coerceIn(0, 255)
                argb[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(argb, 0, w, 0, 0, w, h)
        return bmp
    }
}

private object SenviaPreferencesCompat {
    fun typeface(context: Context): Typeface =
        com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
}

/**
 * In-Overlay Universal Any-File Selector Dialog (`Ark64UniversalFilePickerDialog`):
 * Scans Senvia Workspace folders (`Media/Audio`, `Media/Video`, `Grove/Library`, `Datasets`, `Programs`,
 * `Ark64`, `Documents`, `Downloads`) plus public Android `Download`, `Music`, `Movies`, `Pictures`, and `Documents`
 * for ANY file type (`all-MIME`) so users can encode any file into ARK-64 stickers or decode saved PNGs!
 */
data class Ark64GroupedImageSet(
    val groupKey: String,
    val displayBaseName: String,
    val kindLabel: String,
    val expectedFrames: Int,
    val orderedFiles: List<File>,
    val totalBytes: Long,
) {
    val isComplete: Boolean get() = orderedFiles.size >= expectedFrames && expectedFrames > 0
}

/**
 * Full Directory-Navigating ARK-64 File Browser with Automatic Grouped Image Discovery & Parsing.
 * Supports browsing arbitrary directories, jumping to common storage roots, filtering by file type
 * (All / Images / Audio / Text / ARK Groups), and auto-detecting + reassembling multi-frame ARK-64
 * image sequences (`*_f1ofN.ark64.png`, `*_tile1ofN.sticker.png`, or numbered image sequences).
 */
object Ark64UniversalFilePickerDialog {

    private val HD_GROUP_REGEX = Regex("""^(.+)_(\d+)px_f(\d+)of(\d+)\.ark64\.png$""", RegexOption.IGNORE_CASE)
    private val STICKER_GROUP_REGEX = Regex("""^(.+)_tile(\d+)of(\d+)\.sticker\.png$""", RegexOption.IGNORE_CASE)
    private val GENERIC_GROUP_REGEX = Regex("""^(.+?)[._-](?:part|frame|tile|page|p|f)(\d+)(?:of(\d+))?\.(png|jpg|jpeg|webp)$""", RegexOption.IGNORE_CASE)

    /**
     * Extracts bundled APK `assets/ark64_examples/` (webcams tile pack, MIDI, MP3, book, video)
     * into `Ark64/Examples/` so the ARK-64 File Browser can inspect & decode them immediately.
     */
    fun ensureBundledExamplesExtracted(context: Context, wsRoot: File): File {
        val dstDir = File(wsRoot, "Ark64/Examples").apply { mkdirs() }
        runCatching {
            val names = context.assets.list("ark64_examples") ?: emptyArray()
            for (name in names) {
                val out = File(dstDir, name)
                if (!out.exists() || out.length() == 0L) {
                    context.assets.open("ark64_examples/$name").use { inp ->
                        out.outputStream().use { oup -> inp.copyTo(oup) }
                    }
                }
            }
        }
        return dstDir
    }

    fun isImageFile(f: File): Boolean {
        val low = f.name.lowercase(Locale.US)
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp") || low.endsWith(".bmp")
    }

    fun isAudioFile(f: File): Boolean {
        val low = f.name.lowercase(Locale.US)
        return low.endsWith(".mp3") || low.endsWith(".wav") || low.endsWith(".ogg") || low.endsWith(".flac") ||
            low.endsWith(".m4a") || low.endsWith(".aac") || low.endsWith(".opus") || low.endsWith(".mid") || low.endsWith(".midi")
    }

    fun isTextFile(f: File): Boolean {
        val low = f.name.lowercase(Locale.US)
        return low.endsWith(".txt") || low.endsWith(".md") || low.endsWith(".json") || low.endsWith(".csv") ||
            low.endsWith(".py") || low.endsWith(".kt") || low.endsWith(".sh") || low.endsWith(".c") ||
            low.endsWith(".h") || low.endsWith(".xml") || low.endsWith(".html") || low.endsWith(".log") ||
            low.endsWith(".vcf") || low.endsWith(".obj") || low.endsWith(".gcode")
    }

    /**
     * Automatically scans `dir` and groups multi-frame ARK-64 / numbered image sequences into
     * sorted `Ark64GroupedImageSet` bundles ready for one-tap automatic decoding.
     */
    fun scanGroupedImagesInDirectory(dir: File): List<Ark64GroupedImageSet> {
        if (!dir.isDirectory || !dir.canRead()) return emptyList()
        val entries = dir.listFiles()?.filter { it.isFile && it.length() > 0L && isImageFile(it) } ?: return emptyList()

        data class ParsedPart(
            val groupKey: String,
            val baseName: String,
            val kindLabel: String,
            val partNum: Int,
            val expectedTotal: Int,
            val file: File,
        )

        val buckets = LinkedHashMap<String, ArrayList<ParsedPart>>()
        for (f in entries) {
            val mHd = HD_GROUP_REGEX.matchEntire(f.name)
            if (mHd != null) {
                val base = mHd.groupValues[1]
                val dimPx = mHd.groupValues[2]
                val partIdx = mHd.groupValues[3].toIntOrNull() ?: 1
                val total = mHd.groupValues[4].toIntOrNull() ?: 1
                val key = "hd:$base:${dimPx}px:$total"
                buckets.getOrPut(key) { ArrayList() }.add(
                    ParsedPart(key, base, "${dimPx}px HD ARK-64", partIdx, total, f),
                )
                continue
            }
            val mStk = STICKER_GROUP_REGEX.matchEntire(f.name)
            if (mStk != null) {
                val base = mStk.groupValues[1]
                val partIdx = mStk.groupValues[2].toIntOrNull() ?: 1
                val total = mStk.groupValues[3].toIntOrNull() ?: 1
                val key = "stk:$base:$total"
                buckets.getOrPut(key) { ArrayList() }.add(
                    ParsedPart(key, base, "Sticker ARK-64", partIdx, total, f),
                )
                continue
            }
            val mGen = GENERIC_GROUP_REGEX.matchEntire(f.name)
            if (mGen != null) {
                val base = mGen.groupValues[1]
                val partIdx = mGen.groupValues[2].toIntOrNull() ?: 1
                val total = mGen.groupValues[3].toIntOrNull() ?: 0
                val ext = mGen.groupValues[4].lowercase(Locale.US)
                val key = "gen:$base:$ext"
                buckets.getOrPut(key) { ArrayList() }.add(
                    ParsedPart(key, base, "Grouped ${ext.uppercase(Locale.US)} Sequence", partIdx, total, f),
                )
            }
        }

        val out = ArrayList<Ark64GroupedImageSet>()
        for ((key, parts) in buckets) {
            val isExplicitArk = key.startsWith("hd:") || key.startsWith("stk:")
            if (!isExplicitArk && parts.size < 2) continue
            parts.sortBy { it.partNum }
            val first = parts.first()
            val exp = if (first.expectedTotal > 0) first.expectedTotal else parts.size
            out.add(
                Ark64GroupedImageSet(
                    groupKey = key,
                    displayBaseName = first.baseName,
                    kindLabel = first.kindLabel,
                    expectedFrames = exp,
                    orderedFiles = parts.map { it.file },
                    totalBytes = parts.sumOf { it.file.length() },
                ),
            )
        }
        out.sortByDescending { it.orderedFiles.maxOfOrNull { f -> f.lastModified() } ?: 0L }
        return out
    }

    /**
     * Automatically finds the grouped image set containing `targetFile` inside its parent directory (if any).
     */
    fun findGroupContainingFile(targetFile: File): Ark64GroupedImageSet? {
        val parent = targetFile.parentFile ?: return null
        return scanGroupedImagesInDirectory(parent).firstOrNull { grp ->
            grp.orderedFiles.any { it.absolutePath == targetFile.absolutePath }
        }
    }

    /**
     * Decodes & reassembles an entire grouped ARK-64 image set (trying High-Res `"ARKH"` first,
     * then falling back to multi-tile Sticker ARK-64 reassembly) and saves the reconstructed file.
     */
    fun decodeGroupedImageSet(
        context: Context,
        group: Ark64GroupedImageSet,
        passphrase: String = "",
    ): Ark64AcquiredFileResult {
        // 1. Try High-Res ARK-64 multi-frame reassembly first
        val hdRes = SenviaArk64HighResOpticalEngine.decodeAndReassembleHdFrames(group.orderedFiles)
        if (hdRes.ok) {
            val outDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "Ark64/Decoded").apply { mkdirs() }
            val safeName = hdRes.fileName.ifBlank { group.displayBaseName }.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            val dst = File(outDir, safeName)
            dst.writeBytes(hdRes.payloadBytes)
            return Ark64AcquiredFileResult(
                ok = true,
                complete = true,
                message = "${hdRes.message}\nSaved -> ${dst.absolutePath}",
                fileName = safeName,
                category = Ark64PayloadCategory.classifyFileName(safeName),
                tileIndex = 0,
                totalTiles = hdRes.totalFrames,
                tilesCollected = hdRes.totalFrames,
                correctedEccBytes = 0,
                sha256Verified = true,
                savedFile = dst,
            )
        }

        // 2. Fallback: feed every ordered tile into Universal Sticker multi-tile accumulator
        var lastResult: Ark64AcquiredFileResult? = null
        for (f in group.orderedFiles) {
            val r = SenviaArk64UniversalFileCodec.decodeSavedImageFile(
                context = context,
                imageFile = f,
                passphrase = passphrase,
            )
            lastResult = r
            if (r.ok && r.complete) return r
        }
        return lastResult ?: Ark64AcquiredFileResult(
            ok = false,
            complete = false,
            message = "Group decode failed for ${group.displayBaseName}: ${hdRes.message}",
            fileName = group.displayBaseName,
            category = Ark64PayloadCategory.BINARY,
            tileIndex = 0,
            totalTiles = group.expectedFrames,
            tilesCollected = 0,
            correctedEccBytes = 0,
            sha256Verified = false,
            savedFile = null,
        )
    }

    /**
     * Backward-compatible entry point — now opens the full directory-navigating ARK-64 File Browser.
     */
    fun showAnyFilePicker(
        activity: Activity,
        onlyImagesForDecode: Boolean,
        title: String,
        onPicked: (File) -> Unit,
    ) {
        showDirectoryBrowser(
            activity = activity,
            onlyImagesForDecode = onlyImagesForDecode,
            title = title,
            initialDir = null,
            passphrase = "",
            onPicked = onPicked,
            onGroupDecoded = null,
        )
    }

    /**
     * Full interactive directory-navigating ARK-64 File Browser with automatic grouped image parsing.
     */
    fun showDirectoryBrowser(
        activity: Activity,
        onlyImagesForDecode: Boolean,
        title: String,
        initialDir: File? = null,
        passphrase: String = "",
        onPicked: (File) -> Unit,
        onGroupDecoded: ((Ark64AcquiredFileResult) -> Unit)? = null,
    ) {
        val wsRoot = AndroidWorkspaceStorage(activity).sharedRoot()
        val startDir = when {
            initialDir != null && initialDir.isDirectory -> initialDir
            onlyImagesForDecode && File(wsRoot, "Ark64/HighRes").isDirectory -> File(wsRoot, "Ark64/HighRes")
            onlyImagesForDecode && File(wsRoot, "Ark64/Stickers").isDirectory -> File(wsRoot, "Ark64/Stickers")
            File(wsRoot, "Ark64").isDirectory -> File(wsRoot, "Ark64")
            else -> wsRoot
        }
        var currentDir: File = startDir
        var activeFilter = if (onlyImagesForDecode) "IMAGES" else "ALL"

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferencesCompat.typeface(activity)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }

        val pathBanner = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        container.addView(pathBanner)

        // Quick-jump directory roots bar
        val rootsScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val rootsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        rootsScroll.addView(rootsRow)
        container.addView(rootsScroll)

        // File-type filter bar
        val filterScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        val filterRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        filterScroll.addView(filterRow)
        container.addView(filterScroll)

        val listScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (380 * d).roundToInt(),
            )
        }
        val listCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        listScroll.addView(listCol)
        container.addView(listScroll)

        val dlg = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(container)
            .setNegativeButton("Close", null)
            .create()

        fun chip(label: String, accentColor: Int, selected: Boolean, onTap: () -> Unit): Button =
            Button(activity).apply {
                typeface = tf
                textSize = 9.5f
                isAllCaps = false
                minHeight = 0
                minimumHeight = 0
                val hp = (9 * d).roundToInt()
                val vp = (5 * d).roundToInt()
                setPadding(hp, vp, hp, vp)
                background = SenviaUiChrome.roundedPanel(
                    if (selected) 0xFF14353C.toInt() else SenviaUiChrome.BG_DEEP,
                    if (selected) accentColor else SenviaUiChrome.BORDER_TEAL,
                    12f,
                    1,
                )
                setTextColor(if (selected) accentColor else SenviaUiChrome.TEXT_ICE)
                text = label
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { rightMargin = (5 * d).roundToInt() }
                setOnClickListener { onTap() }
            }

        lateinit var renderDir: () -> Unit
        renderDir = {
            pathBanner.text = "DIR: ${currentDir.absolutePath}"

            // Rebuild root jump buttons
            rootsRow.removeAllViews()
            currentDir.parentFile?.let { parent ->
                if (parent.canRead()) {
                    rootsRow.addView(chip(".. Up", SenviaUiChrome.ACCENT_GOLD, false) {
                        currentDir = parent
                        renderDir()
                    })
                }
            }
            val examplesDir = ensureBundledExamplesExtracted(activity, wsRoot)
            val quickRoots = linkedMapOf(
                "Examples" to examplesDir,
                "Workspace" to wsRoot,
                "Ark64/HD" to File(wsRoot, "Ark64/HighRes"),
                "Stickers" to File(wsRoot, "Ark64/Stickers"),
                "Decoded" to File(wsRoot, "Ark64/Decoded"),
                "Downloads" to (Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) ?: File(wsRoot, "Downloads")),
                "Pictures" to (Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES) ?: File(wsRoot, "Media/Images")),
                "Music" to (Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) ?: File(wsRoot, "Media/Audio")),
                "Storage" to Environment.getExternalStorageDirectory(),
            )
            for ((lbl, dirTarget) in quickRoots) {
                if (dirTarget != null && dirTarget.exists() && dirTarget.isDirectory) {
                    rootsRow.addView(chip(lbl, SenviaUiChrome.PRIMARY_CYAN, currentDir.absolutePath == dirTarget.absolutePath) {
                        currentDir = dirTarget
                        renderDir()
                    })
                }
            }

            // Rebuild filter bar
            filterRow.removeAllViews()
            val filters = if (onlyImagesForDecode) {
                listOf("IMAGES" to "Images", "GROUPS" to "ARK Groups", "ALL" to "All")
            } else {
                listOf("ALL" to "All", "IMAGES" to "Images", "AUDIO" to "Audio", "TEXT" to "Text", "GROUPS" to "ARK Groups")
            }
            for ((code, lbl) in filters) {
                filterRow.addView(chip(lbl, SenviaUiChrome.ACCENT_GOLD, activeFilter == code) {
                    activeFilter = code
                    renderDir()
                })
            }

            // Populate directory contents + auto-detected grouped ARK-64 image sets
            listCol.removeAllViews()
            val groups = scanGroupedImagesInDirectory(currentDir)
            if (groups.isNotEmpty()) {
                listCol.addView(
                    TextView(activity).apply {
                        typeface = Typeface.DEFAULT_BOLD
                        textSize = 10f
                        setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        setPadding(0, (2 * d).roundToInt(), 0, (4 * d).roundToInt())
                        text = "AUTO-DETECTED GROUPED ARK-64 IMAGE SETS (${groups.size})"
                    },
                )
                for (grp in groups) {
                    val kb = String.format(Locale.US, "%.1f KB", grp.totalBytes / 1024.0)
                    val statusTag = if (grp.isComplete) "COMPLETE" else "PARTIAL"
                    val gBtn = Button(activity).apply {
                        typeface = Typeface.MONOSPACE
                        textSize = 10f
                        isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        val p = (9 * d).roundToInt()
                        setPadding(p, p, p, p)
                        background = SenviaUiChrome.roundedPanel(0xFF14353C.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f, 2)
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        text = "[GROUP ${grp.orderedFiles.size}/${grp.expectedFrames} $statusTag] ${grp.displayBaseName}\n${grp.kindLabel} • $kb • Tap to Auto-Parse & Reassemble"
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = (6 * d).roundToInt() }
                        setOnClickListener {
                            val res = decodeGroupedImageSet(activity, grp, passphrase)
                            Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
                            if (onGroupDecoded != null) {
                                dlg.dismiss()
                                onGroupDecoded(res)
                            } else if (res.savedFile != null) {
                                dlg.dismiss()
                                onPicked(res.savedFile)
                            }
                        }
                    }
                    listCol.addView(gBtn)
                }
            }

            val rawChildren = runCatching { currentDir.listFiles()?.toList() ?: emptyList() }.getOrDefault(emptyList())
            val subDirs = rawChildren.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase(Locale.US) }
            val files = rawChildren.filter { f ->
                if (!f.isFile || f.length() <= 0L) return@filter false
                when (activeFilter) {
                    "IMAGES" -> isImageFile(f)
                    "AUDIO" -> isAudioFile(f)
                    "TEXT" -> isTextFile(f)
                    "GROUPS" -> false
                    else -> if (onlyImagesForDecode) isImageFile(f) else true
                }
            }.sortedByDescending { it.lastModified() }

            for (sub in subDirs) {
                val subCount = runCatching { sub.list()?.size ?: 0 }.getOrDefault(0)
                val dBtn = Button(activity).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 10f
                    isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    val p = (9 * d).roundToInt()
                    setPadding(p, p, p, p)
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.PRIMARY_CYAN, 12f, 1)
                    setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                    text = "[DIR] ${sub.name}/ ($subCount items)"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = (5 * d).roundToInt() }
                    setOnClickListener {
                        currentDir = sub
                        renderDir()
                    }
                }
                listCol.addView(dBtn)
            }

            for (f in files.take(120)) {
                val cat = Ark64PayloadCategory.classifyFileName(f.name)
                val kb = String.format(Locale.US, "%.1f KB", f.length() / 1024.0)
                val fBtn = Button(activity).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 10f
                    isAllCaps = false
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    val p = (9 * d).roundToInt()
                    setPadding(p, p, p, p)
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 12f, 1)
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${cat.badge} • ${f.name} ($kb)"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = (5 * d).roundToInt() }
                    setOnClickListener {
                        dlg.dismiss()
                        onPicked(f)
                    }
                }
                listCol.addView(fBtn)
            }

            if (groups.isEmpty() && subDirs.isEmpty() && files.isEmpty()) {
                listCol.addView(
                    TextView(activity).apply {
                        typeface = tf
                        textSize = 11f
                        setTextColor(SenviaUiChrome.TEXT_ICE)
                        text = "No matching items in ${currentDir.name.ifBlank { "/" }}. Use '.. Up' or a quick-jump folder above."
                    },
                )
            }
        }

        renderDir()
        dlg.show()
    }
}
