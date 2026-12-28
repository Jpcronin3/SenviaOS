package com.senvia.workspace.crypto

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.ceil
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

/**
 * High-Resolution ARK-64 Optical Data Transport Engine ("ARKH" v1).
 *
 * Expands ARK-64 beyond fixed 256x256 stickers into 4 selectable high-density tiers:
 * - STICKER_256  (256x256)  : compact sticker / rapid camera scan
 * - HD_512       (512x512)  : ~0.77 - 1.02 MB per frame
 * - FHD_1024     (1024x1024): ~3.10 - 4.14 MB per frame
 * - UHD_2048     (2048x2048): ~12.49 - 16.65 MB per frame
 *
 * Supports both 32-bit RGBA lossless packing (4 bytes/cell) and 24-bit RGB optical packing
 * (3 bytes/cell, opaque alpha), 4-corner asymmetric orientation fiducials, 64-byte self-describing
 * CRC32+parity header, xorshift32 spectral whitening, multi-frame sequencing, and automatic
 * resolution + 0°/90°/180°/270° rotation detection on decode.
 *
 * Bit-for-bit compatible with `tools/senvia_ark64_hd_codec.py`.
 */
enum class Ark64ResolutionTier(
    val code: Int,
    val dimPx: Int,
    val fiducialPx: Int,
    val marginPx: Int,
    val defaultCellPx: Int,
    val shortLabel: String,
    val displayName: String,
) {
    STICKER_256(0, 256, 18, 2, 1, "256px", "256×256 Sticker"),
    HD_512(1, 512, 24, 2, 1, "512px HD", "512×512 HD"),
    FHD_1024(2, 1024, 32, 2, 1, "1024px FHD", "1024×1024 Full-HD"),
    UHD_2048(3, 2048, 40, 2, 1, "2048px 4K", "2048×2048 Ultra-HD");

    companion object {
        fun fromCode(code: Int): Ark64ResolutionTier? = values().firstOrNull { it.code == code }
        fun fromDim(dim: Int): Ark64ResolutionTier? = values().firstOrNull { it.dimPx == dim }
    }
}

enum class Ark64ChannelMode(
    val bytesPerCell: Int,
    val shortLabel: String,
    val description: String,
) {
    RGBA_32BIT(4, "32-bit RGBA", "4 B/px lossless PNG (alpha carries control/data)"),
    RGB_24BIT(3, "24-bit RGB", "3 B/px opaque optical (alpha-safe transport)"),
    PALETTE_8BIT(1, "8-bit GIF/Video", "1 B/px RGB332 palette (lossless GIF89a & FFmpeg video stream)");

    companion object {
        fun fromBytesPerCell(bpc: Int): Ark64ChannelMode? = values().firstOrNull { it.bytesPerCell == bpc }
    }
}

data class Ark64HdFrameArtifact(
    val tier: Ark64ResolutionTier,
    val channelMode: Ark64ChannelMode,
    val cellPx: Int,
    val frameIndex: Int,
    val totalFrames: Int,
    val fileName: String,
    val chunkPayloadBytes: Int,
    val totalFileBytes: Int,
    val payloadCrc32: Long,
    val redundancyCopies: Int = 1,
    val activeDataCells: Int,
    val maxPayloadCapacityBytes: Int,
    val rgbaBytes: ByteArray,
    val pngBytes: ByteArray,
    val encodeMs: Double,
) {
    fun toBitmap(): Bitmap {
        val w = tier.dimPx
        val h = tier.dimPx
        val pixels = IntArray(w * h)
        var p = 0
        for (i in pixels.indices) {
            val r = rgbaBytes[p++].toInt() and 0xFF
            val g = rgbaBytes[p++].toInt() and 0xFF
            val b = rgbaBytes[p++].toInt() and 0xFF
            val a = rgbaBytes[p++].toInt() and 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}

data class Ark64HdDecodeResult(
    val ok: Boolean,
    val message: String,
    val tier: Ark64ResolutionTier? = null,
    val channelMode: Ark64ChannelMode? = null,
    val cellPx: Int = 1,
    val rotationDeg: Int = 0,
    val fileName: String = "",
    val frameIndex: Int = 0,
    val totalFrames: Int = 1,
    val totalFileBytes: Int = 0,
    val payloadCrc32: Long = 0L,
    val redundancyCopies: Int = 1,
    val recoveryMode: String = "direct",
    val payloadBytes: ByteArray = ByteArray(0),
    val decodeMs: Double = 0.0,
)

data class Ark64HdCapacitySpec(
    val tier: Ark64ResolutionTier,
    val channelMode: Ark64ChannelMode,
    val cellPx: Int,
    val activeCells: Int,
    val maxPayloadBytesPerFrame: Int,
    val bitsPerPixelEffective: Double,
    val estimatedMbpsAt15Fps: Double,
)

object SenviaArk64HighResOpticalEngine {

    private const val MAGIC_0: Byte = 0x41 // 'A'
    private const val MAGIC_1: Byte = 0x52 // 'R'
    private const val MAGIC_2: Byte = 0x4B // 'K'
    private const val MAGIC_3: Byte = 0x48 // 'H'
    private const val FORMAT_VERSION: Int = 1
    private const val HEADER_BYTES: Int = 64
    private const val FLAG_WHITENED: Int = 0x0001
    private const val FLAG_SPATIAL_REDUNDANCY: Int = 0x0002
    private const val WHITEN_SALT: Int = -1505636095 // 0xA641D101 as signed 32-bit int

    // Corner fiducial center signature colors (R, G, B)
    private val CORE_TL = intArrayOf(0, 240, 255)   // Cyan
    private val CORE_TR = intArrayOf(255, 208, 0)   // Gold
    private val CORE_BL = intArrayOf(34, 255, 136)  // Emerald
    private val CORE_BR = intArrayOf(255, 51, 204)  // Magenta

    fun isCellInCornerExclusion(
        cx: Int,
        cy: Int,
        cellPx: Int,
        dimPx: Int,
        guardPx: Int,
    ): Boolean {
        val x0 = cx * cellPx
        val y0 = cy * cellPx
        val x1 = x0 + cellPx - 1
        val y1 = y0 + cellPx - 1
        val inLeft = x0 < guardPx
        val inRight = x1 >= (dimPx - guardPx)
        val inTop = y0 < guardPx
        val inBottom = y1 >= (dimPx - guardPx)
        return (inLeft && inTop) || (inRight && inTop) || (inLeft && inBottom) || (inRight && inBottom)
    }

    fun countActiveCells(tier: Ark64ResolutionTier, cellPx: Int = tier.defaultCellPx): Int {
        val grid = tier.dimPx / cellPx
        val guard = tier.fiducialPx + tier.marginPx
        var count = 0
        for (cy in 0 until grid) {
            for (cx in 0 until grid) {
                if (!isCellInCornerExclusion(cx, cy, cellPx, tier.dimPx, guard)) {
                    count++
                }
            }
        }
        return count
    }

    fun computeCapacity(
        tier: Ark64ResolutionTier,
        channelMode: Ark64ChannelMode = Ark64ChannelMode.RGBA_32BIT,
        cellPx: Int = tier.defaultCellPx,
    ): Ark64HdCapacitySpec {
        val active = countActiveCells(tier, cellPx)
        val rawCap = active * channelMode.bytesPerCell
        val maxPayload = (rawCap - HEADER_BYTES).coerceAtLeast(0)
        val totalPixels = tier.dimPx.toDouble() * tier.dimPx.toDouble()
        val bpp = (maxPayload.toDouble() * 8.0) / totalPixels
        val mbps15 = (maxPayload.toDouble() * 8.0 * 15.0) / 1_000_000.0
        return Ark64HdCapacitySpec(
            tier = tier,
            channelMode = channelMode,
            cellPx = cellPx,
            activeCells = active,
            maxPayloadBytesPerFrame = maxPayload,
            bitsPerPixelEffective = bpp,
            estimatedMbpsAt15Fps = mbps15,
        )
    }

    fun formatCapacitySummary(
        tier: Ark64ResolutionTier,
        channelMode: Ark64ChannelMode = Ark64ChannelMode.RGBA_32BIT,
        cellPx: Int = tier.defaultCellPx,
    ): String {
        val spec = computeCapacity(tier, channelMode, cellPx)
        val capLabel = if (spec.maxPayloadBytesPerFrame >= 1_048_576) {
            String.format(Locale.US, "%.2f MiB/frame", spec.maxPayloadBytesPerFrame / 1_048_576.0)
        } else {
            String.format(Locale.US, "%.1f KiB/frame", spec.maxPayloadBytesPerFrame / 1024.0)
        }
        return "${tier.shortLabel} (${channelMode.shortLabel}) • $capLabel • ${String.format(Locale.US, "%.2f bpp • %.1f Mbps @15fps", spec.bitsPerPixelEffective, spec.estimatedMbpsAt15Fps)}"
    }

    /**
     * Encodes an arbitrary byte payload into one or more high-resolution ARK-64 HD PNG frames.
     */
    fun encodeFileToHdFrames(
        fileName: String,
        rawBytes: ByteArray,
        tier: Ark64ResolutionTier = Ark64ResolutionTier.FHD_1024,
        channelMode: Ark64ChannelMode = Ark64ChannelMode.RGBA_32BIT,
        cellPx: Int = tier.defaultCellPx,
    ): List<Ark64HdFrameArtifact> {
        val cap = computeCapacity(tier, channelMode, cellPx)
        require(cap.maxPayloadBytesPerFrame > 0) { "Invalid ARK-64 HD geometry for $tier" }
        val totalFrames = if (rawBytes.isEmpty()) 1 else ceil(rawBytes.size.toDouble() / cap.maxPayloadBytesPerFrame.toDouble()).toInt()
        val results = ArrayList<Ark64HdFrameArtifact>(totalFrames)

        for (fIdx in 0 until totalFrames) {
            val start = fIdx * cap.maxPayloadBytesPerFrame
            val end = min(rawBytes.size, start + cap.maxPayloadBytesPerFrame)
            val chunk = if (start < end) rawBytes.copyOfRange(start, end) else ByteArray(0)
            results.add(
                encodeSingleFrame(
                    fileName = fileName,
                    chunkPayload = chunk,
                    totalFileBytes = rawBytes.size,
                    frameIndex = fIdx,
                    totalFrames = totalFrames,
                    tier = tier,
                    channelMode = channelMode,
                    cellPx = cellPx,
                    cap = cap,
                ),
            )
        }
        return results
    }

    private fun encodeSingleFrame(
        fileName: String,
        chunkPayload: ByteArray,
        totalFileBytes: Int,
        frameIndex: Int,
        totalFrames: Int,
        tier: Ark64ResolutionTier,
        channelMode: Ark64ChannelMode,
        cellPx: Int,
        cap: Ark64HdCapacitySpec,
    ): Ark64HdFrameArtifact {
        val t0 = System.nanoTime()
        val dim = tier.dimPx
        val bpc = channelMode.bytesPerCell
        val crc = computeCrc32(chunkPayload)
        val streamSize = cap.activeCells * bpc
        val availBody = (streamSize - HEADER_BYTES).coerceAtLeast(0)
        val redundancyCopies = if (chunkPayload.isNotEmpty() && availBody >= chunkPayload.size * 2) {
            (availBody / chunkPayload.size).coerceIn(1, 255)
        } else {
            1
        }
        val flagsVal = if (redundancyCopies > 1) {
            FLAG_WHITENED or FLAG_SPATIAL_REDUNDANCY or ((redundancyCopies and 0xFF) shl 8)
        } else {
            FLAG_WHITENED
        }
        val header = buildHeader(
            tier = tier,
            cellPx = cellPx,
            bytesPerCell = bpc,
            payloadLen = chunkPayload.size,
            totalFileBytes = totalFileBytes,
            frameIndex = frameIndex,
            totalFrames = totalFrames,
            payloadCrc32 = crc,
            fileName = fileName,
            flags = flagsVal,
        )

        val stream = ByteArray(streamSize)
        System.arraycopy(header, 0, stream, 0, HEADER_BYTES)

        // Fill unused pixel space with full spatial redundant replicas + xorshift32 spectral whitening
        var state = (crc.toInt() xor WHITEN_SALT)
        if (state == 0) state = 0x5E471A64
        val replicatedBytes = chunkPayload.size * redundancyCopies
        for (i in 0 until availBody) {
            state = nextXorshift32(state)
            val mask = (state ushr 16) and 0xFF
            val plain = if (i < replicatedBytes && chunkPayload.isNotEmpty()) {
                chunkPayload[i % chunkPayload.size].toInt() and 0xFF
            } else {
                (i * 73 + 19) and 0xFF
            }
            stream[HEADER_BYTES + i] = (plain xor mask).toByte()
        }

        val rgba = ByteArray(dim * dim * 4)
        // Fill background with deep obsidian slate (opaque)
        var bg = 0
        while (bg < rgba.size) {
            rgba[bg] = 8
            rgba[bg + 1] = 12
            rgba[bg + 2] = 18
            rgba[bg + 3] = 255.toByte()
            bg += 4
        }

        // Write active cells in row-major order
        val grid = dim / cellPx
        val guard = tier.fiducialPx + tier.marginPx
        var sPos = 0
        for (cy in 0 until grid) {
            for (cx in 0 until grid) {
                if (isCellInCornerExclusion(cx, cy, cellPx, dim, guard)) continue
                var r: Byte = 0
                var g: Byte = 0
                var b: Byte = 0
                var a: Byte = -1
                if (bpc == 1) {
                    val sym = stream[sPos++].toInt() and 0xFF
                    r = (((sym ushr 5) and 0x07) * 36).toByte()
                    g = (((sym ushr 2) and 0x07) * 36).toByte()
                    b = ((sym and 0x03) * 85).toByte()
                    a = 255.toByte()
                } else {
                    r = stream[sPos++]
                    g = stream[sPos++]
                    b = stream[sPos++]
                    a = if (bpc == 4) stream[sPos++] else 255.toByte()
                }
                val py0 = cy * cellPx
                val px0 = cx * cellPx
                for (dy in 0 until cellPx) {
                    val rowOff = ((py0 + dy) * dim + px0) * 4
                    for (dx in 0 until cellPx) {
                        val o = rowOff + dx * 4
                        rgba[o] = r
                        rgba[o + 1] = g
                        rgba[o + 2] = b
                        rgba[o + 3] = a
                    }
                }
            }
        }

        // Stamp 4-corner asymmetric orientation fiducials
        val f = tier.fiducialPx
        drawCornerFiducial(rgba, dim, 0, 0, f, CORE_TL)
        drawCornerFiducial(rgba, dim, dim - f, 0, f, CORE_TR)
        drawCornerFiducial(rgba, dim, 0, dim - f, f, CORE_BL)
        drawCornerFiducial(rgba, dim, dim - f, dim - f, f, CORE_BR)

        val pngBytes = SenviaArk64Codec.encodeRawRgbaPng(dim, dim, rgba)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return Ark64HdFrameArtifact(
            tier = tier,
            channelMode = channelMode,
            cellPx = cellPx,
            frameIndex = frameIndex,
            totalFrames = totalFrames,
            fileName = fileName,
            chunkPayloadBytes = chunkPayload.size,
            totalFileBytes = totalFileBytes,
            payloadCrc32 = crc,
            redundancyCopies = redundancyCopies,
            activeDataCells = cap.activeCells,
            maxPayloadCapacityBytes = cap.maxPayloadBytesPerFrame,
            rgbaBytes = rgba,
            pngBytes = pngBytes,
            encodeMs = elapsedMs,
        )
    }

    /**
     * Auto-detects resolution tier, channel packing mode, cell size, and 0°/90°/180°/270° rotation
     * from raw PNG bytes and verifies header parity + header CRC32 + payload CRC32.
     */
    fun rgbToRgb332Byte(r: Int, g: Int, b: Int): Int {
        val r3 = ((r + 18) / 36).coerceIn(0, 7)
        val g3 = ((g + 18) / 36).coerceIn(0, 7)
        val b2 = ((b + 42) / 85).coerceIn(0, 3)
        return (r3 shl 5) or (g3 shl 2) or b2
    }

    fun decodeHdRgbaBuffer(w: Int, h: Int, rgba: ByteArray, t0: Long = System.nanoTime()): Ark64HdDecodeResult {
        if (w != h) {
            return Ark64HdDecodeResult(ok = false, message = "ARK-64 HD frame must be square (got ${w}x${h})")
        }
        val tier = Ark64ResolutionTier.fromDim(w)
            ?: return Ark64HdDecodeResult(ok = false, message = "Unsupported ARK-64 HD dimension ${w}x${h}")

        val detectedRot = detectRotationFromFiducials(rgba, tier)
        val rotOrder = intArrayOf(detectedRot, 0, 90, 180, 270).distinct()
        val cellCandidates = intArrayOf(1, 2, 4)
        val modeCandidates = arrayOf(
            Ark64ChannelMode.RGBA_32BIT,
            Ark64ChannelMode.RGB_24BIT,
            Ark64ChannelMode.PALETTE_8BIT,
        )

        for (rot in rotOrder) {
            val oriented = if (rot == 0) rgba else rotateRgbaCounterClockwise(rgba, w, rot)
            for (cellPx in cellCandidates) {
                if (w % cellPx != 0) continue
                for (mode in modeCandidates) {
                    val attempt = tryDecodeOriented(oriented, tier, mode, cellPx, rot, t0)
                    if (attempt != null) return attempt
                }
            }
        }
        return Ark64HdDecodeResult(
            ok = false,
            tier = tier,
            message = "No valid ARK-64 HD header ('ARKH') or CRC match found in ${w}x${h} frame",
            decodeMs = (System.nanoTime() - t0) / 1_000_000.0,
        )
    }

    fun decodeHdPng(pngBytes: ByteArray): Ark64HdDecodeResult {
        val t0 = System.nanoTime()
        val decoded = SenviaArk64Codec.decodeRawRgbaPng(pngBytes)
            ?: return Ark64HdDecodeResult(ok = false, message = "Invalid or unreadable PNG stream")
        val (w, h, rgba) = decoded
        return decodeHdRgbaBuffer(w, h, rgba, t0)
    }

    /**
     * Decodes and automatically reassembles a grouped multi-frame ARK-64 HD image set
     * in exact frameIndex order, verifying every frame's CRC32 and completeness.
     */
    fun decodeAndReassembleHdFrames(frameFiles: List<File>): Ark64HdDecodeResult {
        val t0 = System.nanoTime()
        if (frameFiles.isEmpty()) {
            return Ark64HdDecodeResult(ok = false, message = "No frame files provided for ARK-64 group decode")
        }
        val decodedByIndex = LinkedHashMap<Int, Ark64HdDecodeResult>()
        var expectedTotal = 1
        var fileName = ""
        var totalFileBytes = 0
        var firstTier: Ark64ResolutionTier? = null
        var firstMode: Ark64ChannelMode? = null
        var firstCellPx = 1
        var firstRot = 0

        for (f in frameFiles) {
            val res = decodeHdPngFile(f)
            if (!res.ok) continue
            decodedByIndex[res.frameIndex] = res
            if (firstTier == null) {
                firstTier = res.tier
                firstMode = res.channelMode
                firstCellPx = res.cellPx
                firstRot = res.rotationDeg
                expectedTotal = res.totalFrames.coerceAtLeast(1)
                fileName = res.fileName
                totalFileBytes = res.totalFileBytes
            }
        }
        if (decodedByIndex.isEmpty()) {
            return Ark64HdDecodeResult(
                ok = false,
                message = "No valid ARK-64 HD ('ARKH') frames decoded across ${frameFiles.size} image(s)",
                decodeMs = (System.nanoTime() - t0) / 1_000_000.0,
            )
        }
        val missing = ArrayList<Int>()
        for (idx in 0 until expectedTotal) {
            if (!decodedByIndex.containsKey(idx)) missing.add(idx + 1)
        }
        if (missing.isNotEmpty()) {
            return Ark64HdDecodeResult(
                ok = false,
                tier = firstTier,
                channelMode = firstMode,
                fileName = fileName,
                frameIndex = decodedByIndex.size,
                totalFrames = expectedTotal,
                message = "Incomplete ARK-64 HD group for $fileName: decoded ${decodedByIndex.size}/$expectedTotal frames (missing #${missing.joinToString(",")})",
                decodeMs = (System.nanoTime() - t0) / 1_000_000.0,
            )
        }

        val totalLen = (0 until expectedTotal).sumOf { decodedByIndex[it]?.payloadBytes?.size ?: 0 }
        val combined = ByteArray(totalLen)
        var pos = 0
        for (idx in 0 until expectedTotal) {
            val chunk = decodedByIndex[idx]?.payloadBytes ?: ByteArray(0)
            System.arraycopy(chunk, 0, combined, pos, chunk.size)
            pos += chunk.size
        }
        val combinedCrc = computeCrc32(combined)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        return Ark64HdDecodeResult(
            ok = true,
            message = "Group Reassembled (${expectedTotal}/${expectedTotal} frames • ${firstTier?.shortLabel ?: "HD"} ${firstMode?.shortLabel ?: ""}) • $fileName (%,d B • CRC32 OK in %.1f ms)".format(
                Locale.US,
                combined.size,
                elapsedMs,
            ),
            tier = firstTier,
            channelMode = firstMode,
            cellPx = firstCellPx,
            rotationDeg = firstRot,
            fileName = fileName,
            frameIndex = 0,
            totalFrames = expectedTotal,
            totalFileBytes = if (totalFileBytes > 0) totalFileBytes else combined.size,
            payloadCrc32 = combinedCrc,
            payloadBytes = combined,
            decodeMs = elapsedMs,
        )
    }

    fun decodeHdPngFile(file: File): Ark64HdDecodeResult {
        if (!file.isFile) {
            return Ark64HdDecodeResult(ok = false, message = "File not found: ${file.absolutePath}")
        }
        return decodeHdPng(file.readBytes())
    }

    private fun tryDecodeOriented(
        rgba: ByteArray,
        tier: Ark64ResolutionTier,
        mode: Ark64ChannelMode,
        cellPx: Int,
        rotDeg: Int,
        t0Nano: Long,
    ): Ark64HdDecodeResult? {
        val dim = tier.dimPx
        val bpc = mode.bytesPerCell
        val grid = dim / cellPx
        val guard = tier.fiducialPx + tier.marginPx

        // Extract first 64 header bytes directly from leading active cells
        val header = ByteArray(HEADER_BYTES)
        var hPos = 0
        val centerOff = cellPx / 2
        outer@ for (cy in 0 until grid) {
            for (cx in 0 until grid) {
                if (isCellInCornerExclusion(cx, cy, cellPx, dim, guard)) continue
                val px = cx * cellPx + centerOff
                val py = cy * cellPx + centerOff
                val o = (py * dim + px) * 4
                if (bpc == 1) {
                    if (hPos < HEADER_BYTES) {
                        header[hPos++] = rgbToRgb332Byte(
                            rgba[o].toInt() and 0xFF,
                            rgba[o + 1].toInt() and 0xFF,
                            rgba[o + 2].toInt() and 0xFF,
                        ).toByte()
                    }
                } else {
                    for (c in 0 until bpc) {
                        if (hPos < HEADER_BYTES) {
                            header[hPos++] = rgba[o + c]
                        }
                    }
                }
                if (hPos >= HEADER_BYTES) break@outer
            }
        }
        if (hPos < HEADER_BYTES) return null
        if (header[0] != MAGIC_0 || header[1] != MAGIC_1 || header[2] != MAGIC_2 || header[3] != MAGIC_3) {
            return null
        }
        if ((header[4].toInt() and 0xFF) != FORMAT_VERSION) return null
        if ((header[5].toInt() and 0xFF) != tier.code) return null
        if ((header[6].toInt() and 0xFF) != cellPx) return null
        if ((header[7].toInt() and 0xFF) != bpc) return null

        // Verify 4-byte XOR header parity + 32-bit header CRC32
        if (!verifyHeaderParity(header)) return null
        val storedHdrCrc = readU32Be(header, 56)
        val calcHdrCrc = computeCrc32(header, 0, 56)
        if (storedHdrCrc != calcHdrCrc) return null

        val payloadLen = readU32Be(header, 8).toInt()
        val totalFileBytes = readU32Be(header, 12).toInt()
        val frameIndex = readU16Be(header, 16)
        val totalFrames = readU16Be(header, 18)
        val storedPayloadCrc = readU32Be(header, 20)
        val nameLen = readU16Be(header, 24).coerceIn(0, 28)
        val flags = readU16Be(header, 26)
        val fileName = String(header, 28, nameLen, StandardCharsets.UTF_8)

        val cap = computeCapacity(tier, mode, cellPx)
        if (payloadLen < 0 || payloadLen > cap.maxPayloadBytesPerFrame) return null

        val hasRedundancy = (flags and FLAG_SPATIAL_REDUNDANCY) != 0
        val rawCopies = if (hasRedundancy) ((flags ushr 8) and 0xFF).coerceAtLeast(1) else 1
        val maxCopiesFit = if (payloadLen > 0) (cap.maxPayloadBytesPerFrame / payloadLen).coerceAtLeast(1) else 1
        val copies = min(rawCopies, maxCopiesFit)
        val totalExtractBytes = payloadLen * copies

        val allReplicas = ByteArray(totalExtractBytes)
        var streamIdx = 0
        val endStreamIdx = HEADER_BYTES + totalExtractBytes
        var state = (storedPayloadCrc.toInt() xor WHITEN_SALT)
        if (state == 0) state = 0x5E471A64
        val whitened = (flags and FLAG_WHITENED) != 0

        extract@ for (cy in 0 until grid) {
            for (cx in 0 until grid) {
                if (isCellInCornerExclusion(cx, cy, cellPx, dim, guard)) continue
                val px = cx * cellPx + centerOff
                val py = cy * cellPx + centerOff
                val o = (py * dim + px) * 4
                if (bpc == 1) {
                    if (streamIdx >= endStreamIdx) break@extract
                    if (streamIdx >= HEADER_BYTES) {
                        val rawByte = rgbToRgb332Byte(
                            rgba[o].toInt() and 0xFF,
                            rgba[o + 1].toInt() and 0xFF,
                            rgba[o + 2].toInt() and 0xFF,
                        )
                        val decodedByte = if (whitened) {
                            state = nextXorshift32(state)
                            rawByte xor ((state ushr 16) and 0xFF)
                        } else {
                            rawByte
                        }
                        allReplicas[streamIdx - HEADER_BYTES] = decodedByte.toByte()
                    }
                    streamIdx++
                } else {
                    for (c in 0 until bpc) {
                        if (streamIdx >= endStreamIdx) break@extract
                        if (streamIdx >= HEADER_BYTES) {
                            val rawByte = rgba[o + c].toInt() and 0xFF
                            val decodedByte = if (whitened) {
                                state = nextXorshift32(state)
                                rawByte xor ((state ushr 16) and 0xFF)
                            } else {
                                rawByte
                            }
                            allReplicas[streamIdx - HEADER_BYTES] = decodedByte.toByte()
                        }
                        streamIdx++
                    }
                }
            }
        }

        // 1. Direct primary copy check + replica fallback across redundant copies
        var recoveredPayload: ByteArray? = null
        var recoveryMode = "direct"
        for (cIdx in 0 until copies) {
            val cand = allReplicas.copyOfRange(cIdx * payloadLen, (cIdx + 1) * payloadLen)
            if (computeCrc32(cand) == storedPayloadCrc) {
                recoveredPayload = cand
                recoveryMode = if (cIdx == 0) "direct" else "replica #${cIdx + 1}/$copies"
                break
            }
        }

        // 2. Per-byte spatial majority voting if every individual replica had scattered damage (copies >= 3)
        if (recoveredPayload == null && copies >= 3 && payloadLen > 0) {
            val voted = ByteArray(payloadLen)
            val counts = IntArray(256)
            for (bIdx in 0 until payloadLen) {
                var bestVal = 0
                var bestCnt = -1
                for (cIdx in 0 until copies) {
                    val v = allReplicas[cIdx * payloadLen + bIdx].toInt() and 0xFF
                    val nc = counts[v] + 1
                    counts[v] = nc
                    if (nc > bestCnt) {
                        bestCnt = nc
                        bestVal = v
                    }
                }
                for (cIdx in 0 until copies) {
                    counts[allReplicas[cIdx * payloadLen + bIdx].toInt() and 0xFF] = 0
                }
                voted[bIdx] = bestVal.toByte()
            }
            if (computeCrc32(voted) == storedPayloadCrc) {
                recoveredPayload = voted
                recoveryMode = "majority-vote (${copies}x)"
            }
        }

        if (recoveredPayload == null) {
            val calcPayloadCrc = if (payloadLen <= allReplicas.size) computeCrc32(allReplicas, 0, payloadLen) else 0L
            return Ark64HdDecodeResult(
                ok = false,
                tier = tier,
                channelMode = mode,
                cellPx = cellPx,
                rotationDeg = rotDeg,
                fileName = fileName,
                redundancyCopies = copies,
                message = "Payload CRC32 mismatch across $copies replica(s) (expected 0x%08X, got 0x%08X)".format(Locale.US, storedPayloadCrc, calcPayloadCrc),
                decodeMs = (System.nanoTime() - t0Nano) / 1_000_000.0,
            )
        }

        val elapsedMs = (System.nanoTime() - t0Nano) / 1_000_000.0
        val redTag = if (copies > 1) " • ${copies}x redundancy ($recoveryMode)" else ""
        return Ark64HdDecodeResult(
            ok = true,
            message = "Decoded ${tier.shortLabel} (${mode.shortLabel}, rot=${rotDeg}°$redTag) • $fileName (%,d B • frame ${frameIndex + 1}/$totalFrames • CRC32 OK in %.1f ms)".format(
                Locale.US,
                payloadLen,
                elapsedMs,
            ),
            tier = tier,
            channelMode = mode,
            cellPx = cellPx,
            rotationDeg = rotDeg,
            fileName = fileName,
            frameIndex = frameIndex,
            totalFrames = totalFrames,
            totalFileBytes = totalFileBytes,
            payloadCrc32 = storedPayloadCrc,
            redundancyCopies = copies,
            recoveryMode = recoveryMode,
            payloadBytes = recoveredPayload,
            decodeMs = elapsedMs,
        )
    }

    private fun buildHeader(
        tier: Ark64ResolutionTier,
        cellPx: Int,
        bytesPerCell: Int,
        payloadLen: Int,
        totalFileBytes: Int,
        frameIndex: Int,
        totalFrames: Int,
        payloadCrc32: Long,
        fileName: String,
        flags: Int,
    ): ByteArray {
        val h = ByteArray(HEADER_BYTES)
        h[0] = MAGIC_0
        h[1] = MAGIC_1
        h[2] = MAGIC_2
        h[3] = MAGIC_3
        h[4] = FORMAT_VERSION.toByte()
        h[5] = tier.code.toByte()
        h[6] = cellPx.toByte()
        h[7] = bytesPerCell.toByte()
        writeU32Be(h, 8, payloadLen.toLong())
        writeU32Be(h, 12, totalFileBytes.toLong())
        writeU16Be(h, 16, frameIndex)
        writeU16Be(h, 18, totalFrames)
        writeU32Be(h, 20, payloadCrc32)
        val nameBytes = fileName.toByteArray(StandardCharsets.UTF_8)
        val nLen = min(28, nameBytes.size)
        writeU16Be(h, 24, nLen)
        writeU16Be(h, 26, flags)
        System.arraycopy(nameBytes, 0, h, 28, nLen)
        val hdrCrc = computeCrc32(h, 0, 56)
        writeU32Be(h, 56, hdrCrc)
        // Compute 4-byte XOR parity across 15 words [0..59]
        for (lane in 0 until 4) {
            var acc = 0
            var idx = lane
            while (idx < 60) {
                acc = acc xor (h[idx].toInt() and 0xFF)
                idx += 4
            }
            h[60 + lane] = acc.toByte()
        }
        return h
    }

    private fun verifyHeaderParity(h: ByteArray): Boolean {
        for (lane in 0 until 4) {
            var acc = 0
            var idx = lane
            while (idx < 60) {
                acc = acc xor (h[idx].toInt() and 0xFF)
                idx += 4
            }
            if ((h[60 + lane].toInt() and 0xFF) != acc) return false
        }
        return true
    }

    private fun drawCornerFiducial(
        rgba: ByteArray,
        dim: Int,
        ox: Int,
        oy: Int,
        size: Int,
        coreRgb: IntArray,
    ) {
        val ring1 = (size / 6).coerceAtLeast(2)
        val ring2 = (size / 3).coerceAtLeast(4)
        for (dy in 0 until size) {
            for (dx in 0 until size) {
                val border = min(min(dx, size - 1 - dx), min(dy, size - 1 - dy))
                val r = when {
                    border < ring1 -> 248
                    border < ring2 -> 12
                    else -> coreRgb[0]
                }
                val g = when {
                    border < ring1 -> 250
                    border < ring2 -> 18
                    else -> coreRgb[1]
                }
                val b = when {
                    border < ring1 -> 255
                    border < ring2 -> 28
                    else -> coreRgb[2]
                }
                val o = ((oy + dy) * dim + (ox + dx)) * 4
                rgba[o] = r.toByte()
                rgba[o + 1] = g.toByte()
                rgba[o + 2] = b.toByte()
                rgba[o + 3] = 255.toByte()
            }
        }
    }

    private fun detectRotationFromFiducials(rgba: ByteArray, tier: Ark64ResolutionTier): Int {
        val dim = tier.dimPx
        val half = tier.fiducialPx / 2
        val tl = sampleRgb(rgba, dim, half, half)
        val tr = sampleRgb(rgba, dim, dim - 1 - half, half)
        val br = sampleRgb(rgba, dim, dim - 1 - half, dim - 1 - half)
        val bl = sampleRgb(rgba, dim, half, dim - 1 - half)

        // Cyan TL signature check across the 4 corners
        val d0 = colorDistSq(tl, CORE_TL) + colorDistSq(tr, CORE_TR)
        val d90 = colorDistSq(tr, CORE_TL) + colorDistSq(br, CORE_TR)
        val d180 = colorDistSq(br, CORE_TL) + colorDistSq(bl, CORE_TR)
        val d270 = colorDistSq(bl, CORE_TL) + colorDistSq(tl, CORE_TR)
        return when (min(min(d0, d90), min(d180, d270))) {
            d0 -> 0
            d90 -> 90
            d180 -> 180
            else -> 270
        }
    }

    private fun sampleRgb(rgba: ByteArray, dim: Int, x: Int, y: Int): IntArray {
        val o = (y * dim + x) * 4
        return intArrayOf(
            rgba[o].toInt() and 0xFF,
            rgba[o + 1].toInt() and 0xFF,
            rgba[o + 2].toInt() and 0xFF,
        )
    }

    private fun colorDistSq(a: IntArray, b: IntArray): Int {
        val dr = a[0] - b[0]
        val dg = a[1] - b[1]
        val db = a[2] - b[2]
        return dr * dr + dg * dg + db * db
    }

    private fun rotateRgbaCounterClockwise(src: ByteArray, dim: Int, degCwOfInput: Int): ByteArray {
        val dst = ByteArray(src.size)
        for (y in 0 until dim) {
            for (x in 0 until dim) {
                val sx = when (degCwOfInput) {
                    90 -> dim - 1 - y
                    180 -> dim - 1 - x
                    270 -> y
                    else -> x
                }
                val sy = when (degCwOfInput) {
                    90 -> x
                    180 -> dim - 1 - y
                    270 -> dim - 1 - x
                    else -> y
                }
                val sOff = (sy * dim + sx) * 4
                val dOff = (y * dim + x) * 4
                dst[dOff] = src[sOff]
                dst[dOff + 1] = src[sOff + 1]
                dst[dOff + 2] = src[sOff + 2]
                dst[dOff + 3] = src[sOff + 3]
            }
        }
        return dst
    }

    private fun nextXorshift32(s: Int): Int {
        var x = s
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        return x
    }

    private fun computeCrc32(data: ByteArray, offset: Int = 0, length: Int = data.size): Long {
        val crc = CRC32()
        crc.update(data, offset, length)
        return crc.value and 0xFFFFFFFFL
    }

    private fun writeU32Be(dst: ByteArray, off: Int, v: Long) {
        dst[off] = ((v ushr 24) and 0xFF).toByte()
        dst[off + 1] = ((v ushr 16) and 0xFF).toByte()
        dst[off + 2] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 3] = (v and 0xFF).toByte()
    }

    private fun writeU16Be(dst: ByteArray, off: Int, v: Int) {
        dst[off] = ((v ushr 8) and 0xFF).toByte()
        dst[off + 1] = (v and 0xFF).toByte()
    }

    private fun readU32Be(src: ByteArray, off: Int): Long {
        return (((src[off].toLong() and 0xFF) shl 24) or
            ((src[off + 1].toLong() and 0xFF) shl 16) or
            ((src[off + 2].toLong() and 0xFF) shl 8) or
            (src[off + 3].toLong() and 0xFF))
    }

    private fun readU16Be(src: ByteArray, off: Int): Int {
        return ((src[off].toInt() and 0xFF) shl 8) or (src[off + 1].toInt() and 0xFF)
    }

    // =========================================================================
    // MULTI-FRAME ANIMATED GIF89a & FFMPEG VIDEO STREAM CODEC
    // =========================================================================

    private fun gifLzwEncodeIndices(indices: ByteArray): ByteArray {
        val clearCode = 256
        val eoiCode = 257
        var codeSize = 9
        var nextCode = 258
        val dict = HashMap<Int, Int>(4096)
        var bitBuf = 0
        var bitCnt = 0
        val raw = ByteArrayOutputStream(indices.size + 64)

        fun emit(code: Int, width: Int) {
            bitBuf = bitBuf or (code shl bitCnt)
            bitCnt += width
            while (bitCnt >= 8) {
                raw.write(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCnt -= 8
            }
        }

        emit(clearCode, codeSize)
        if (indices.isNotEmpty()) {
            var prefix = indices[0].toInt() and 0xFF
            for (i in 1 until indices.size) {
                val b = indices[i].toInt() and 0xFF
                val key = (prefix shl 8) or b
                val hit = dict[key]
                if (hit != null) {
                    prefix = hit
                } else {
                    emit(prefix, codeSize)
                    if (nextCode < 4096) {
                        dict[key] = nextCode
                        nextCode++
                        if (nextCode > (1 shl codeSize) && codeSize < 12) {
                            codeSize++
                        }
                    } else {
                        emit(clearCode, codeSize)
                        dict.clear()
                        codeSize = 9
                        nextCode = 258
                    }
                    prefix = b
                }
            }
            emit(prefix, codeSize)
        }
        emit(eoiCode, codeSize)
        if (bitCnt > 0) {
            raw.write(bitBuf and 0xFF)
        }

        val lzwBytes = raw.toByteArray()
        val out = ByteArrayOutputStream(lzwBytes.size + (lzwBytes.size / 255) + 8)
        out.write(8) // LZW minimum code size = 8
        var pos = 0
        while (pos < lzwBytes.size) {
            val chunk = min(255, lzwBytes.size - pos)
            out.write(chunk)
            out.write(lzwBytes, pos, chunk)
            pos += chunk
        }
        out.write(0) // Sub-block terminator
        return out.toByteArray()
    }

    private fun writeU16Le(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    /**
     * Packs an arbitrary large file into a SINGLE looping Animated GIF89a optical stream (`.ark64.gif`)
     * using the lossless 256-color RGB332 Global Color Table (`PALETTE_8BIT`), avoiding dozens of loose PNGs.
     */
    fun encodeFileToAnimatedGif(
        fileName: String,
        rawBytes: ByteArray,
        tier: Ark64ResolutionTier = Ark64ResolutionTier.HD_512,
        cellPx: Int = 1,
        frameDelayCs: Int = 12,
    ): Pair<ByteArray, List<Ark64HdFrameArtifact>> {
        val frames = encodeFileToHdFrames(
            fileName = fileName,
            rawBytes = rawBytes,
            tier = tier,
            channelMode = Ark64ChannelMode.PALETTE_8BIT,
            cellPx = cellPx,
        )
        val dim = tier.dimPx
        val out = ByteArrayOutputStream(frames.size * dim * dim / 2 + 1024)
        out.write("GIF89a".toByteArray(StandardCharsets.US_ASCII))
        writeU16Le(out, dim)
        writeU16Le(out, dim)
        out.write(0xF7) // Global Color Table active, 256 entries (2^(7+1))
        out.write(0)
        out.write(0)
        for (k in 0 until 256) {
            out.write(((k ushr 5) and 0x07) * 36)
            out.write(((k ushr 2) and 0x07) * 36)
            out.write((k and 0x03) * 85)
        }
        // Netscape 2.0 infinite loop application extension
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        out.write("NETSCAPE2.0".toByteArray(StandardCharsets.US_ASCII))
        out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))

        val pixelCount = dim * dim
        val idxBuf = ByteArray(pixelCount)
        val delayClamped = frameDelayCs.coerceIn(2, 1000)
        for (fr in frames) {
            val rgba = fr.rgbaBytes
            var p = 0
            for (i in 0 until pixelCount) {
                val r = rgba[p].toInt() and 0xFF
                val g = rgba[p + 1].toInt() and 0xFF
                val b = rgba[p + 2].toInt() and 0xFF
                p += 4
                idxBuf[i] = rgbToRgb332Byte(r, g, b).toByte()
            }
            // Graphics Control Extension (disposal=1 do-not-dispose, no transparency)
            out.write(
                byteArrayOf(
                    0x21,
                    0xF9.toByte(),
                    0x04,
                    0x04,
                    (delayClamped and 0xFF).toByte(),
                    ((delayClamped ushr 8) and 0xFF).toByte(),
                    0x00,
                    0x00,
                )
            )
            // Image Descriptor
            out.write(0x2C)
            writeU16Le(out, 0)
            writeU16Le(out, 0)
            writeU16Le(out, dim)
            writeU16Le(out, dim)
            out.write(0x00)
            out.write(gifLzwEncodeIndices(idxBuf))
        }
        out.write(0x3B) // GIF Trailer
        return out.toByteArray() to frames
    }

    private fun readU16Le(src: ByteArray, off: Int): Int {
        return (src[off].toInt() and 0xFF) or ((src[off + 1].toInt() and 0xFF) shl 8)
    }

    /**
     * Pure-Kotlin GIF87a/GIF89a multi-frame LZW decoder (supports Global/Local Color Tables AND
     * FFmpeg transparent delta frames) that decodes and reassembles all ARK-64 frames in one pass.
     */
    fun decodeAnimatedGif(gifBytes: ByteArray): Ark64HdDecodeResult {
        val t0 = System.nanoTime()
        if (gifBytes.size < 14) {
            return Ark64HdDecodeResult(ok = false, message = "GIF stream too short")
        }
        val sig = String(gifBytes, 0, 6, StandardCharsets.US_ASCII)
        if (sig != "GIF87a" && sig != "GIF89a") {
            return Ark64HdDecodeResult(ok = false, message = "Not a valid GIF87a/GIF89a stream")
        }
        val sw = readU16Le(gifBytes, 6)
        val sh = readU16Le(gifBytes, 8)
        val packed = gifBytes[10].toInt() and 0xFF
        var pos = 13
        var gct: ByteArray? = null
        if ((packed and 0x80) != 0) {
            val gctEntries = 1 shl ((packed and 0x07) + 1)
            val gctBytes = gctEntries * 3
            if (pos + gctBytes > gifBytes.size) {
                return Ark64HdDecodeResult(ok = false, message = "Truncated GIF Global Color Table")
            }
            gct = gifBytes.copyOfRange(pos, pos + gctBytes)
            pos += gctBytes
        }

        val canvasRgba = ByteArray(sw * sh * 4)
        var hasTrans = false
        var transIdx = -1
        val decodedFrames = ArrayList<Ark64HdDecodeResult>()

        while (pos < gifBytes.size) {
            val sep = gifBytes[pos++].toInt() and 0xFF
            if (sep == 0x3B) break
            if (sep == 0x21) {
                if (pos >= gifBytes.size) break
                val label = gifBytes[pos++].toInt() and 0xFF
                if (label == 0xF9 && pos + 5 < gifBytes.size && (gifBytes[pos].toInt() and 0xFF) == 4) {
                    val gcePacked = gifBytes[pos + 1].toInt() and 0xFF
                    hasTrans = (gcePacked and 0x01) != 0
                    transIdx = gifBytes[pos + 4].toInt() and 0xFF
                }
                while (pos < gifBytes.size) {
                    val blen = gifBytes[pos++].toInt() and 0xFF
                    if (blen == 0) break
                    pos = (pos + blen).coerceAtMost(gifBytes.size)
                }
            } else if (sep == 0x2C) {
                if (pos + 9 > gifBytes.size) break
                val left = readU16Le(gifBytes, pos)
                val top = readU16Le(gifBytes, pos + 2)
                val fw = readU16Le(gifBytes, pos + 4)
                val fh = readU16Le(gifBytes, pos + 6)
                val ipacked = gifBytes[pos + 8].toInt() and 0xFF
                pos += 9
                var pal = gct
                if ((ipacked and 0x80) != 0) {
                    val lctEntries = 1 shl ((ipacked and 0x07) + 1)
                    val lctBytes = lctEntries * 3
                    if (pos + lctBytes > gifBytes.size) break
                    pal = gifBytes.copyOfRange(pos, pos + lctBytes)
                    pos += lctBytes
                }
                if (pos >= gifBytes.size || pal == null) break
                val minCs = (gifBytes[pos++].toInt() and 0xFF).coerceIn(2, 11)
                val subCat = ByteArrayOutputStream(fw * fh / 2 + 64)
                while (pos < gifBytes.size) {
                    val blen = gifBytes[pos++].toInt() and 0xFF
                    if (blen == 0) break
                    val take = min(blen, gifBytes.size - pos)
                    subCat.write(gifBytes, pos, take)
                    pos += take
                }
                val cat = subCat.toByteArray()
                val clearC = 1 shl minCs
                val eoiC = clearC + 1
                var cs = minCs + 1
                var nc = eoiC + 1
                val pref = IntArray(4096) { -1 }
                val suff = IntArray(4096)
                for (i in 0 until clearC) suff[i] = i
                var bb = 0
                var bc = 0
                var bp = 0
                val nb = cat.size
                val need = fw * fh
                val outIdx = ByteArray(need)
                var outLen = 0
                var prevC = -1
                var firstCh = 0
                val stk = IntArray(4096)

                while (outLen < need) {
                    while (bc < cs && bp < nb) {
                        bb = bb or ((cat[bp++].toInt() and 0xFF) shl bc)
                        bc += 8
                    }
                    if (bc < cs) break
                    val code = bb and ((1 shl cs) - 1)
                    bb = bb ushr cs
                    bc -= cs
                    if (code == clearC) {
                        cs = minCs + 1
                        nc = eoiC + 1
                        prevC = -1
                        continue
                    }
                    if (code == eoiC) break
                    var cur = 0
                    var topS = 0
                    if (code < nc) {
                        cur = code
                        topS = 0
                    } else if (code == nc && prevC != -1) {
                        stk[0] = firstCh
                        cur = prevC
                        topS = 1
                    } else {
                        break
                    }
                    while (cur >= clearC && topS < 4095) {
                        stk[topS++] = suff[cur]
                        cur = pref[cur]
                    }
                    firstCh = suff[cur.coerceIn(0, 4095)]
                    stk[topS++] = firstCh
                    for (k in topS - 1 downTo 0) {
                        if (outLen < need) {
                            outIdx[outLen++] = stk[k].toByte()
                        }
                    }
                    if (prevC != -1 && nc < 4096) {
                        pref[nc] = prevC
                        suff[nc] = firstCh
                        nc++
                        if (nc == (1 shl cs) && cs < 12) cs++
                    }
                    prevC = code
                }

                val palSize = pal.size
                for (pi in 0 until outLen) {
                    val idxVal = outIdx[pi].toInt() and 0xFF
                    if (hasTrans && idxVal == transIdx) continue
                    val cOff = idxVal * 3
                    if (cOff + 2 >= palSize) continue
                    val px = left + (pi % fw)
                    val py = top + (pi / fw)
                    if (px in 0 until sw && py in 0 until sh) {
                        val o = (py * sw + px) * 4
                        canvasRgba[o] = pal[cOff]
                        canvasRgba[o + 1] = pal[cOff + 1]
                        canvasRgba[o + 2] = pal[cOff + 2]
                        canvasRgba[o + 3] = 255.toByte()
                    }
                }
                val frameDec = decodeHdRgbaBuffer(sw, sh, canvasRgba.copyOf())
                if (frameDec.ok) {
                    decodedFrames.add(frameDec)
                }
                hasTrans = false
                transIdx = -1
            } else {
                break
            }
        }
        return reassembleDecodedFrameResults(decodedFrames, "Animated GIF89a", t0)
    }

    fun reassembleDecodedFrameResults(
        frames: List<Ark64HdDecodeResult>,
        containerLabel: String,
        t0Nano: Long = System.nanoTime(),
    ): Ark64HdDecodeResult {
        if (frames.isEmpty()) {
            return Ark64HdDecodeResult(
                ok = false,
                message = "No valid ARK-64 HD frames decoded from $containerLabel",
                decodeMs = (System.nanoTime() - t0Nano) / 1_000_000.0,
            )
        }
        val byIndex = LinkedHashMap<Int, Ark64HdDecodeResult>()
        val first = frames.first()
        val expectedTotal = first.totalFrames.coerceAtLeast(1)
        for (r in frames) {
            if (r.ok && !byIndex.containsKey(r.frameIndex)) {
                byIndex[r.frameIndex] = r
            }
        }
        val missing = ArrayList<Int>()
        for (i in 0 until expectedTotal) {
            if (!byIndex.containsKey(i)) missing.add(i + 1)
        }
        if (missing.isNotEmpty()) {
            return Ark64HdDecodeResult(
                ok = false,
                tier = first.tier,
                channelMode = first.channelMode,
                fileName = first.fileName,
                frameIndex = byIndex.size,
                totalFrames = expectedTotal,
                message = "Incomplete $containerLabel stream for ${first.fileName}: ${byIndex.size}/$expectedTotal frames (missing #${missing.joinToString(",")})",
                decodeMs = (System.nanoTime() - t0Nano) / 1_000_000.0,
            )
        }
        val totalLen = (0 until expectedTotal).sumOf { byIndex[it]?.payloadBytes?.size ?: 0 }
        val combined = ByteArray(totalLen)
        var pos = 0
        for (i in 0 until expectedTotal) {
            val ch = byIndex[i]?.payloadBytes ?: ByteArray(0)
            System.arraycopy(ch, 0, combined, pos, ch.size)
            pos += ch.size
        }
        val elapsedMs = (System.nanoTime() - t0Nano) / 1_000_000.0
        return Ark64HdDecodeResult(
            ok = true,
            message = "$containerLabel Reassembled (${expectedTotal}/${expectedTotal} frames • ${first.tier?.shortLabel ?: "HD"}) • ${first.fileName} (%,d B • CRC32 OK in %.1f ms)".format(
                Locale.US,
                combined.size,
                elapsedMs,
            ),
            tier = first.tier,
            channelMode = first.channelMode,
            cellPx = first.cellPx,
            rotationDeg = first.rotationDeg,
            fileName = first.fileName,
            frameIndex = 0,
            totalFrames = expectedTotal,
            totalFileBytes = if (first.totalFileBytes > 0) first.totalFileBytes else combined.size,
            payloadCrc32 = computeCrc32(combined),
            payloadBytes = combined,
            decodeMs = elapsedMs,
        )
    }

    fun findFfmpegBinary(): String? {
        val candidates = listOf(
            "/data/data/com.termux/files/usr/bin/ffmpeg",
            "/usr/local/bin/ffmpeg",
            "/usr/bin/ffmpeg",
            "/system/bin/ffmpeg",
        )
        for (c in candidates) {
            val f = File(c)
            if (f.isFile && f.canExecute()) return f.absolutePath
        }
        return runCatching {
            val proc = ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start()
            val code = proc.waitFor()
            if (code == 0) "ffmpeg" else null
        }.getOrNull()
    }

    /**
     * Encodes a large file into a single FFmpeg lossless video stream (`.ark64.mp4` via `libx264 -crf 0`,
     * `.ark64.mkv` via lossless PNG-in-Matroska, or `.ark64.gif`), automatically falling back to the
     * built-in GIF89a optical stream encoder if `ffmpeg` is not installed on the device.
     */
    fun encodeFileToGifOrFfmpegStream(
        outDir: File,
        fileName: String,
        rawBytes: ByteArray,
        tier: Ark64ResolutionTier = Ark64ResolutionTier.HD_512,
        preferVideoExt: String = "gif",
        fps: Int = 10,
    ): Pair<File, String> {
        outDir.mkdirs()
        val safeBase = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val ffBin = findFfmpegBinary()
        val extClean = preferVideoExt.lowercase(Locale.US).trimStart('.')
        if (extClean == "gif" || ffBin == null) {
            val (gifBytes, frames) = encodeFileToAnimatedGif(
                fileName = fileName,
                rawBytes = rawBytes,
                tier = tier,
                cellPx = 1,
                frameDelayCs = (100 / fps.coerceIn(1, 50)).coerceAtLeast(2),
            )
            val dst = File(outDir, "${safeBase}_${tier.dimPx}px_${frames.size}f.ark64.gif")
            dst.writeBytes(gifBytes)
            val note = if (extClean != "gif" && ffBin == null) " (FFmpeg binary not installed; used lossless GIF89a stream)" else ""
            return dst to "Encoded ${frames.size}-frame Animated ARK-64 GIF (${gifBytes.size} B)$note -> ${dst.name}"
        }

        val frames = encodeFileToHdFrames(
            fileName = fileName,
            rawBytes = rawBytes,
            tier = tier,
            channelMode = if (extClean == "mkv") Ark64ChannelMode.RGB_24BIT else Ark64ChannelMode.PALETTE_8BIT,
            cellPx = 1,
        )
        val dim = tier.dimPx
        val dst = File(outDir, "${safeBase}_${tier.dimPx}px_${frames.size}f.ark64.$extClean")
        val cmd = if (extClean == "mkv") {
            listOf(
                ffBin, "-y", "-v", "error",
                "-f", "rawvideo", "-pix_fmt", "rgba", "-s", "${dim}x${dim}", "-r", fps.toString(), "-i", "-",
                "-c:v", "png", dst.absolutePath,
            )
        } else {
            listOf(
                ffBin, "-y", "-v", "error",
                "-f", "rawvideo", "-pix_fmt", "rgba", "-s", "${dim}x${dim}", "-r", fps.toString(), "-i", "-",
                "-c:v", "libx264", "-crf", "0", "-pix_fmt", "yuv444p", dst.absolutePath,
            )
        }
        val ok = runCatching {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            proc.outputStream.use { os ->
                for (fr in frames) os.write(fr.rgbaBytes)
            }
            proc.waitFor() == 0 && dst.isFile && dst.length() > 0L
        }.getOrDefault(false)

        if (ok) {
            return dst to "Encoded ${frames.size}-frame FFmpeg ARK-64 ${extClean.uppercase(Locale.US)} (${dst.length()} B) -> ${dst.name}"
        }
        val (gifBytes, gFrames) = encodeFileToAnimatedGif(fileName, rawBytes, tier, 1, 10)
        val fallbackGif = File(outDir, "${safeBase}_${tier.dimPx}px_${gFrames.size}f.ark64.gif")
        fallbackGif.writeBytes(gifBytes)
        return fallbackGif to "FFmpeg codec fallback -> Encoded ${gFrames.size}-frame ARK-64 GIF (${gifBytes.size} B) -> ${fallbackGif.name}"
    }

    /**
     * Universal media container decoder for `.ark64.gif`, `.ark64.mp4`, `.ark64.mkv`, `.ark64.webm`, or `.ark64.png`.
     */
    fun decodeArk64MediaContainerFile(file: File): Ark64HdDecodeResult {
        val t0 = System.nanoTime()
        if (!file.isFile) {
            return Ark64HdDecodeResult(ok = false, message = "File not found: ${file.name}")
        }
        val low = file.name.lowercase(Locale.US)
        if (low.endsWith(".png")) {
            return decodeHdPngFile(file)
        }
        if (low.endsWith(".gif")) {
            val nativeGif = decodeAnimatedGif(file.readBytes())
            if (nativeGif.ok) return nativeGif
        }

        // Try FFmpeg rawvideo RGBA frame extraction if available
        val ffBin = findFfmpegBinary()
        if (ffBin != null) {
            for (tier in Ark64ResolutionTier.values()) {
                val dim = tier.dimPx
                val frameBytes = dim * dim * 4
                val rawOut = runCatching {
                    val proc = ProcessBuilder(
                        ffBin, "-v", "error", "-i", file.absolutePath,
                        "-f", "rawvideo", "-pix_fmt", "rgba", "-",
                    ).start()
                    val bytes = proc.inputStream.use { it.readBytes() }
                    val code = proc.waitFor()
                    if (code == 0 && bytes.size >= frameBytes && bytes.size % frameBytes == 0) bytes else null
                }.getOrNull() ?: continue
                val nFrames = rawOut.size / frameBytes
                val decoded = ArrayList<Ark64HdDecodeResult>(nFrames)
                for (fIdx in 0 until nFrames) {
                    val slice = rawOut.copyOfRange(fIdx * frameBytes, (fIdx + 1) * frameBytes)
                    val res = decodeHdRgbaBuffer(dim, dim, slice)
                    if (res.ok) decoded.add(res)
                }
                if (decoded.isNotEmpty()) {
                    return reassembleDecodedFrameResults(decoded, "FFmpeg Stream (${file.extension.uppercase(Locale.US)})", t0)
                }
            }
        }

        // Fallback: Android native MediaMetadataRetriever frame sampling for .mp4 / .mkv / .webm
        return runCatching {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(file.absolutePath)
                val decoded = ArrayList<Ark64HdDecodeResult>()
                val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val stepUs = 50_000L
                val maxUs = (durMs * 1000L).coerceAtLeast(1_000_000L)
                var tUs = 0L
                while (tUs <= maxUs) {
                    val bmp = mmr.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (bmp != null && bmp.width == bmp.height) {
                        val w = bmp.width
                        val px = IntArray(w * w)
                        bmp.getPixels(px, 0, w, 0, 0, w, w)
                        val rgba = ByteArray(w * w * 4)
                        var o = 0
                        for (argb in px) {
                            rgba[o++] = ((argb ushr 16) and 0xFF).toByte()
                            rgba[o++] = ((argb ushr 8) and 0xFF).toByte()
                            rgba[o++] = (argb and 0xFF).toByte()
                            rgba[o++] = ((argb ushr 24) and 0xFF).toByte()
                        }
                        val res = decodeHdRgbaBuffer(w, w, rgba)
                        if (res.ok && decoded.none { it.frameIndex == res.frameIndex }) {
                            decoded.add(res)
                            if (decoded.size >= res.totalFrames) break
                        }
                    }
                    tUs += stepUs
                }
                reassembleDecodedFrameResults(decoded, "Android Video Decoder (${file.name})", t0)
            } finally {
                runCatching { mmr.release() }
            }
        }.getOrElse { err ->
            Ark64HdDecodeResult(ok = false, message = "Media decode failed for ${file.name}: ${err.message}")
        }
    }
}

// =============================================================================
// MUSEUM STEWARD CUMULATIVE PNG PLAQUE COLLECTION & UPGRADE EXTRACTION VAULT
// =============================================================================

data class Ark64CollectionProgress(
    val ok: Boolean,
    val collectionSlug: String,
    val packageFileName: String,
    val collectedCount: Int,
    val totalFrames: Int,
    val missingFrameNumbers: List<Int>,
    val newlyAddedPlaqueNumber: Int,
    val alreadyHadPlaque: Boolean,
    val complete: Boolean,
    val extractedUpgradeFile: File?,
    val statusMessage: String,
)

data class Ark64CollectionSummary(
    val collectionSlug: String,
    val exhibitTitle: String,
    val packageFileName: String,
    val collectedCount: Int,
    val totalFrames: Int,
    val totalFileBytes: Int,
    val missingFrameNumbers: List<Int>,
    val complete: Boolean,
    val extractedUpgradePath: String,
    val vaultDir: File,
)

object Ark64StewardCollectionVault {

    private fun collectionsRoot(workspaceRoot: File): File =
        File(workspaceRoot, "Ark64/StewardCollections").apply { mkdirs() }

    private fun upgradesRoot(workspaceRoot: File): File =
        File(workspaceRoot, "Ark64/Upgrades").apply { mkdirs() }

    private fun slugify(fileName: String, totalFrames: Int, totalFileBytes: Int): String {
        val clean = fileName.ifBlank { "exhibit_package.bin" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "${clean}_${totalFrames}f_${totalFileBytes}b"
    }

    /**
     * Exports a multi-plaque cumulative PNG exhibit package (e.g. for Museum Stations or Scavenger Hunts)
     * so a Steward visiting exhibits in any order can gather each plaque and unlock the upgraded package.
     */
    fun exportMuseumExhibitPlaques(
        workspaceRoot: File,
        exhibitTitle: String,
        fileName: String,
        rawBytes: ByteArray,
        tier: Ark64ResolutionTier = Ark64ResolutionTier.STICKER_256,
        channelMode: Ark64ChannelMode = Ark64ChannelMode.RGBA_32BIT,
    ): Pair<File, List<File>> {
        val frames = SenviaArk64HighResOpticalEngine.encodeFileToHdFrames(
            fileName = fileName,
            rawBytes = rawBytes,
            tier = tier,
            channelMode = channelMode,
        )
        val safeTitle = exhibitTitle.ifBlank { fileName }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val outDir = File(workspaceRoot, "Ark64/Exhibits/$safeTitle").apply { mkdirs() }
        val written = ArrayList<File>(frames.size)
        for (fr in frames) {
            val plaqueNum = String.format(Locale.US, "%02d_of_%02d", fr.frameIndex + 1, fr.totalFrames)
            val f = File(outDir, "exhibit_plaque_${plaqueNum}_${fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.ark64.png")
            f.writeBytes(fr.pngBytes)
            written.add(f)
        }
        val manifest = JSONObject().apply {
            put("schema", "senvia.museum_exhibit.v1")
            put("exhibitTitle", exhibitTitle)
            put("packageFileName", fileName)
            put("totalPlaques", frames.size)
            put("totalFileBytes", rawBytes.size)
            put("tier", tier.name)
            put("channelMode", channelMode.name)
            put("plaques", JSONArray(written.map { it.name }))
        }
        File(outDir, "MUSEUM_EXHIBIT_MANIFEST.json").writeText(manifest.toString(2) + "\n", StandardCharsets.UTF_8)
        return outDir to written
    }

    /**
     * Collects a single ARK-64 PNG plaque into the Steward's persistent cumulative satchel.
     * Plaques can be collected in ANY order across separate folders or sessions; once all N/N plaques
     * are gathered, the complete upgraded package is automatically reassembled and extracted!
     */
    @Synchronized
    fun collectPlaquePng(
        workspaceRoot: File,
        pngFile: File,
        exhibitTitleHint: String = "",
    ): Ark64CollectionProgress {
        val dec = SenviaArk64HighResOpticalEngine.decodeHdPngFile(pngFile)
        if (!dec.ok) {
            return Ark64CollectionProgress(
                ok = false,
                collectionSlug = "",
                packageFileName = pngFile.name,
                collectedCount = 0,
                totalFrames = 0,
                missingFrameNumbers = emptyList(),
                newlyAddedPlaqueNumber = 0,
                alreadyHadPlaque = false,
                complete = false,
                extractedUpgradeFile = null,
                statusMessage = "Plaque rejected: ${dec.message}",
            )
        }
        return collectDecodedFrame(workspaceRoot, dec, exhibitTitleHint)
    }

    @Synchronized
    fun collectDecodedFrame(
        workspaceRoot: File,
        dec: Ark64HdDecodeResult,
        exhibitTitleHint: String = "",
    ): Ark64CollectionProgress {
        val pkgName = dec.fileName.ifBlank { "steward_upgrade_package.bin" }
        val total = dec.totalFrames.coerceAtLeast(1)
        val idx = dec.frameIndex.coerceIn(0, total - 1)
        val slug = slugify(pkgName, total, dec.totalFileBytes)
        val vaultDir = File(collectionsRoot(workspaceRoot), slug).apply { mkdirs() }
        val partFile = File(vaultDir, String.format(Locale.US, "frame_%04d.part", idx))
        val alreadyHad = partFile.isFile && partFile.length().toInt() == dec.payloadBytes.size
        partFile.writeBytes(dec.payloadBytes)

        val collectedIndices = ArrayList<Int>()
        val missingNumbers = ArrayList<Int>()
        for (i in 0 until total) {
            val pf = File(vaultDir, String.format(Locale.US, "frame_%04d.part", i))
            if (pf.isFile) collectedIndices.add(i) else missingNumbers.add(i + 1)
        }
        val isComplete = missingNumbers.isEmpty()
        var extractedFile: File? = null
        if (isComplete) {
            val outBytes = ByteArrayOutputStream(dec.totalFileBytes.coerceAtLeast(dec.payloadBytes.size))
            for (i in 0 until total) {
                val pf = File(vaultDir, String.format(Locale.US, "frame_%04d.part", i))
                outBytes.write(pf.readBytes())
            }
            val fullPayload = outBytes.toByteArray()
            val safeOutName = pkgName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val upg = File(upgradesRoot(workspaceRoot), safeOutName)
            upg.writeBytes(fullPayload)
            // Mirror into Ark64/Decoded for immediate visibility in File Browser
            val decMirror = File(workspaceRoot, "Ark64/Decoded").apply { mkdirs() }
            File(decMirror, safeOutName).writeBytes(fullPayload)
            extractedFile = upg
        }

        val manifestFile = File(vaultDir, "collection_manifest.json")
        val prevTitle = if (manifestFile.isFile) {
            runCatching { JSONObject(manifestFile.readText(StandardCharsets.UTF_8)).optString("exhibitTitle", "") }.getOrDefault("")
        } else ""
        val titleFinal = exhibitTitleHint.ifBlank { prevTitle.ifBlank { pkgName } }
        val meta = JSONObject().apply {
            put("collectionSlug", slug)
            put("exhibitTitle", titleFinal)
            put("packageFileName", pkgName)
            put("collectedCount", collectedIndices.size)
            put("totalFrames", total)
            put("totalFileBytes", dec.totalFileBytes)
            put("missingPlaques", JSONArray(missingNumbers))
            put("complete", isComplete)
            put("extractedUpgradePath", extractedFile?.absolutePath ?: "")
            put("updatedAtMs", System.currentTimeMillis())
        }
        manifestFile.writeText(meta.toString(2) + "\n", StandardCharsets.UTF_8)

        val status = if (isComplete) {
            "COLLECTION COMPLETE (${total}/${total} Plaques)! Extracted upgraded package -> ${extractedFile?.name} (${extractedFile?.length() ?: 0L} B)"
        } else {
            val tag = if (alreadyHad) "Plaque #${idx + 1} already in satchel" else "Collected Plaque #${idx + 1} of $total"
            "$tag for $pkgName (${collectedIndices.size}/$total gathered • Missing: #${missingNumbers.take(8).joinToString(", #")})"
        }
        return Ark64CollectionProgress(
            ok = true,
            collectionSlug = slug,
            packageFileName = pkgName,
            collectedCount = collectedIndices.size,
            totalFrames = total,
            missingFrameNumbers = missingNumbers,
            newlyAddedPlaqueNumber = idx + 1,
            alreadyHadPlaque = alreadyHad,
            complete = isComplete,
            extractedUpgradeFile = extractedFile,
            statusMessage = status,
        )
    }

    fun listCollections(workspaceRoot: File): List<Ark64CollectionSummary> {
        val root = collectionsRoot(workspaceRoot)
        val out = ArrayList<Ark64CollectionSummary>()
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: emptyList()
        for (d in dirs) {
            val mf = File(d, "collection_manifest.json")
            if (!mf.isFile) continue
            runCatching {
                val o = JSONObject(mf.readText(StandardCharsets.UTF_8))
                val missArr = o.optJSONArray("missingPlaques") ?: JSONArray()
                val miss = (0 until missArr.length()).map { missArr.optInt(it) }
                out.add(
                    Ark64CollectionSummary(
                        collectionSlug = o.optString("collectionSlug", d.name),
                        exhibitTitle = o.optString("exhibitTitle", d.name),
                        packageFileName = o.optString("packageFileName", d.name),
                        collectedCount = o.optInt("collectedCount", 0),
                        totalFrames = o.optInt("totalFrames", 1),
                        totalFileBytes = o.optInt("totalFileBytes", 0),
                        missingFrameNumbers = miss,
                        complete = o.optBoolean("complete", false),
                        extractedUpgradePath = o.optString("extractedUpgradePath", ""),
                        vaultDir = d,
                    )
                )
            }
        }
        out.sortByDescending { it.vaultDir.lastModified() }
        return out
    }
}
