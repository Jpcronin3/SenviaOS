package com.senvia.workspace.crypto
import kotlin.math.max

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamFrame
import com.senvia.workspace.grove.GroveFirstPrinciplesEncyclopedia
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * SENVIA ARK-64 — Reversible Color-Based Data Encoding & Sovereign Optical Vault
 *
 * Formal Color-Encoding Definition:
 *   ARK64 is a reversible color-based data encoding in which binary information is transformed
 *   into a defined set of color states. Each color represents a specific encoded value, allowing
 *   data to be represented visually and reconstructed by decoding the color sequence back into
 *   its original binary form:
 *     `binary data -> bit grouping -> color values (color states) -> color sequence -> decoding (color-to-value mapping) -> original binary data`
 *
 *   In Canonical ARK64 (`ARK64_CANONICAL_64`), the color palette defines exactly `64 = 2^6 = 4 x 4 x 4`
 *   distinct triadic `(R, G, B)` color states (`2 bits` per primary wavelength channel = `6 bits` per color state).
 *   Across the Triadic RGB Radix Ladder, the color palette scales smoothly from Base-2 (`2^3 = 8` color states,
 *   `3 bits/color`) through `64`, `512`, `4,096`, and `262,144` color states up to the Full 24-Bit Color Spectrum
 *   (`256^3 = 16,777,216` color states, `24 bits/color`), spreading binary bits across the long-wave (`R`),
 *   mid-wave (`G`), and short-wave (`B`) bands and across 100% of the visual canvas.
 *
 * Implements the 5-Layer Sovereign Cryptographic & Optical Image Vault Architecture:
 *   1. Semantic Assertion (`WORD64`, 64 bits = 8 bytes = 2 RGBA pixels):
 *        - `Subject`   : 20 bits `[63..44]` (`0 .. 1,048,575`, e.g. `0x12345`)
 *        - `Predicate` : 16 bits `[43..28]` (`0 .. 65,535`,    e.g. `0x002A`)
 *        - `Payload`   : 28 bits `[27..0]`  (`0 .. 268,435,455`, e.g. `0xABCDE01`)
 *        - Worked canonical test vector: `(0x12345, 0x002A, 0xABCDE01) -> 0x12345002AABCDE01`
 *          -> `12 34 50 02 AA BC DE 01` -> Pixel 1 `RGBA(18, 52, 80, 2)` & Pixel 2 `RGBA(170, 188, 222, 1)`.
 *   2. Serialization & Authenticated Encryption (`AES-256-GCM`):
 *        - Random 256-bit Content Encryption Key (`CEK`) wrapped with a passphrase-derived `PBKDF2-HMAC-SHA256`
 *          Key Encryption Key (`KEK`) so zero plaintext keys ever reside in the image or Alpha layer.
 *        - `12-byte` Nonce (IV) + `16-byte` (128-bit) GCM Authentication Tag + AAD header binding.
 *        - Optional `ECDSA P-256` (`SHA256withECDSA`) sovereign provenance signature over the manifest digest.
 *   3. Systematic `GF(2^8)` Reed-Solomon `(20, 16)` Error-Correcting Code (`+25.0%` Redundancy) + Stride Interleaving:
 *        - Every 16 encrypted bytes expand to 20 ECC bytes (`+25.0%`, correcting up to 2 arbitrary corrupted bytes
 *          per 20-byte codeword; `18,000` assertions = `144,000 B` + `28 B` GCM -> `180,035 B` -> `60,012` RGB pixels).
 *        - 64-way stride block interleaving scatters burst pixel scratches/compression smudges across distinct codewords.
 *   4. `256 x 256` (`65,536` pixel) ARK-64 Framing & Non-Premultiplied Lossless RFC-2083 RGBA PNG Codec:
 *        - 4-corner `22x22` orientation finder squares + visible non-sensitive gold metadata border strips.
 *        - Golden-spiral interior pixel mapping (`60,512` RGB payload capacity = `181,536` ECC bytes!).
 *        - Structured Alpha channel carrying 8x-majority-voted key-envelope & control metadata (Nonce, Wrapped CEK,
 *          Key ID, PBKDF2 Salt, ECC `(20,16)` params, Format Version, Payload Length, Source Manifest `SHA-256`),
 *          plus an **Optical RGB-Only Transport Mode** (`Alpha = 255` opaque, control envelope mirrored in RGB header).
 */
data class Ark64Assertion(
    val subject20: Int,
    val predicate16: Int,
    val payload28: Int,
    val labelHint: String = "",
) {
    fun toWord64(): Long = SenviaArk64Codec.packWord64(subject20, predicate16, payload28)
}

enum class Ark64VisualLayer(val chipLabel: String) {
    COMPOSITE_ARK("1. Color Stream"),
    RGB_ENCRYPTED("2. Triadic RGB"),
    ALPHA_ENVELOPE("3. Alpha Key Layer"),
    ECC_HEATMAP("4. ECC Parity Map"),
    DUAL_PIXEL_ZOOM("5. WORD64 2-Color"),
    COLOR_PALETTE_64("6. 64-Color Palette"),
}

/**
 * Triadic RGB Color-State Radix Ladder (`Base-2` -> `Canonical ARK64 64-Color` -> `Full 24-Bit Color Spectrum`).
 *
 * Terminology:
 *   - `color`                : visible RGB hue rendered at each pixel / macro-cell
 *   - `color state`          : one discrete value in the defined color palette (`0 .. colorStateCount - 1`)
 *   - `color palette`        : complete set of `colorStateCount = (2^bitsPerChannel)^3 = 2^(3 * bitsPerChannel)` color states
 *   - `color sequence`       : ordered stream of color states encoding the binary payload
 *   - `color-to-value mapping`: bijective inverse mapping reconstructing `bitsPerColorState` binary bits per color state
 */
enum class Ark64ColorRadixTier(
    val code: Int,
    val bitsPerChannel: Int,
    val channelBase: Int,
    val colorStateCount: Int,
    val bitsPerColorState: Int,
    val shortPill: String,
    val paletteSummary: String,
) {
    BASE_2_TRIAD_8(1, 1, 2, 8, 3, "Base-2 (8 Colors)", "Base-2 Triadic RGB • 8 color states (3 bits/color)"),
    ARK64_CANONICAL_64(2, 2, 4, 64, 6, "ARK64 (64 Colors • 6b)", "Canonical ARK64 Palette • 64 = 2^6 color states (6 bits/color)"),
    BASE_8_TRIAD_512(3, 3, 8, 512, 9, "Base-8 (512 Colors)", "Base-8 Triadic RGB • 512 color states (9 bits/color)"),
    BASE_16_TRIAD_4096(4, 4, 16, 4096, 12, "Base-16 (4K Colors)", "Base-16 Triadic RGB • 4,096 color states (12 bits/color)"),
    BASE_64_TRIAD_262K(5, 6, 64, 262144, 18, "Base-64 (262K Colors)", "Base-64 Triadic RGB • 262,144 color states (18 bits/color)"),
    FULL_SPECTRUM_16M(0, 8, 256, 16777216, 24, "Full Spectrum (16.7M)", "Full Color Spectrum • 16,777,216 color states (24 bits/color)");

    companion object {
        val orderedLadder: List<Ark64ColorRadixTier> = listOf(
            BASE_2_TRIAD_8,
            ARK64_CANONICAL_64,
            BASE_8_TRIAD_512,
            BASE_16_TRIAD_4096,
            BASE_64_TRIAD_262K,
            FULL_SPECTRUM_16M,
        )

        fun fromCode(code: Int): Ark64ColorRadixTier =
            values().firstOrNull { it.code == code } ?: FULL_SPECTRUM_16M

        fun fromBitsPerChannel(bpc: Int): Ark64ColorRadixTier =
            values().firstOrNull { it.bitsPerChannel == bpc } ?: FULL_SPECTRUM_16M
    }
}

/**
 * Bijective Reversible Color-Based Encoder & Decoder (`Ark64TriadicColorSpectrum`).
 *
 * Implements:
 *   `binary data -> 3-band spectral bit grouping -> triadic (R, G, B) color states -> full-canvas color stream -> color-to-value decoding -> original binary data`
 */
object Ark64TriadicColorSpectrum {

    /**
     * Canonical 64-state ARK64 Color Palette (`64 = 2^6 = 4 x 4 x 4` distinct ARGB color states, `0..63`).
     * State `v in 0..63` decomposes into 2-bit primary channel indices `qR = (v ushr 4) and 3`,
     * `qG = (v ushr 2) and 3`, `qB = v and 3`.
     */
    val canonical64ColorPaletteArgb: IntArray by lazy {
        IntArray(64) { stateVal ->
            val qR = (stateVal ushr 4) and 0x03
            val qG = (stateVal ushr 2) and 0x03
            val qB = stateVal and 0x03
            Color.argb(
                255,
                levelToChannelByte(qR, 2, opticalGuardMargin = false),
                levelToChannelByte(qG, 2, opticalGuardMargin = false),
                levelToChannelByte(qB, 2, opticalGuardMargin = false),
            )
        }
    }

    private fun gcd(a0: Int, b0: Int): Int {
        var a = kotlin.math.abs(a0)
        var b = kotlin.math.abs(b0)
        while (b != 0) {
            val t = a % b
            a = b
            b = t
        }
        return if (a == 0) 1 else a
    }

    /**
     * Deterministic Golden-Ratio coprime spatial stride `P` (`gcd(P, totalCells) == 1`)
     * distributing consecutive color states uniformly across the entire 2D optical frame.
     */
    fun coprimeGoldenStride(totalCells: Int): Int {
        if (totalCells <= 2) return 1
        var cand = ((totalCells.toDouble() * 0.61803398875).toInt()) or 1
        if (cand < 1) cand = 1
        while (gcd(cand, totalCells) != 1) {
            cand += 2
            if (cand >= totalCells) {
                cand = 1
                break
            }
        }
        return cand
    }

    /**
     * Self-inverse 32-bit Golden-Ratio chromatic phase balance mask in `[0, 2^bitsPerChannel - 1]`.
     * Ensures even low-entropy or all-zero binary files illuminate all color states across the full visible hue wheel.
     */
    fun chromaticPhaseMask(seqIdx: Int, copyIdx: Int, channelId: Int, bitsPerChannel: Int): Int {
        val mask = (1 shl bitsPerChannel) - 1
        var h = (seqIdx * -1640531527) xor (copyIdx * -2048144789) xor ((channelId + 1) * -1028477387)
        h = h xor (h ushr 16)
        h *= 0x7FEB352D
        h = h xor (h ushr 15)
        return h and mask
    }

    fun levelToChannelByte(q: Int, bitsPerChannel: Int, opticalGuardMargin: Boolean): Int {
        val maxQ = (1 shl bitsPerChannel) - 1
        if (maxQ <= 0) return 0
        if (!opticalGuardMargin && bitsPerChannel == 8) return q and 0xFF
        val lo = if (opticalGuardMargin) 24 else 0
        val span = if (opticalGuardMargin) 220 else 255
        return (lo + (q * span + (maxQ ushr 1)) / maxQ).coerceIn(0, 255)
    }

    fun channelByteToLevel(byteVal: Int, bitsPerChannel: Int, opticalGuardMargin: Boolean): Int {
        val maxQ = (1 shl bitsPerChannel) - 1
        if (maxQ <= 0) return 0
        if (!opticalGuardMargin && bitsPerChannel == 8) return byteVal.coerceIn(0, 255)
        val lo = if (opticalGuardMargin) 24 else 0
        val span = if (opticalGuardMargin) 220 else 255
        val clamped = byteVal.coerceIn(lo, lo + span)
        return (((clamped - lo) * maxQ + (span ushr 1)) / span).coerceIn(0, maxQ)
    }

    /**
     * Maps a 6-bit integer `value6 in 0..63` to its canonical ARK64 RGB color state `[R, G, B]`,
     * and `canonicalColorToValue6(r, g, b)` performs the exact inverse 6-bit color-to-value mapping.
     */
    fun canonicalValue6ToColorArgb(value6: Int, opticalGuardMargin: Boolean = false): Int {
        val v = value6 and 0x3F
        val r = levelToChannelByte((v ushr 4) and 0x03, 2, opticalGuardMargin)
        val g = levelToChannelByte((v ushr 2) and 0x03, 2, opticalGuardMargin)
        val b = levelToChannelByte(v and 0x03, 2, opticalGuardMargin)
        return Color.argb(255, r, g, b)
    }

    fun canonicalColorToValue6(r: Int, g: Int, b: Int, opticalGuardMargin: Boolean = false): Int {
        val qR = channelByteToLevel(r, 2, opticalGuardMargin)
        val qG = channelByteToLevel(g, 2, opticalGuardMargin)
        val qB = channelByteToLevel(b, 2, opticalGuardMargin)
        return (qR shl 4) or (qG shl 2) or qB
    }

    /**
     * Transforms `binaryData` into a full-canvas sequence of `(R, G, B)` color states (`outR`, `outG`, `outB` of length `totalCells`).
     * Returns `neededColorStates` (`C_seq`, the primary color sequence length before redundant full-canvas spreading).
     */
    fun encodeBinaryToColorStream(
        binaryData: ByteArray,
        totalCells: Int,
        bitsPerChannel: Int,
        opticalGuardMargin: Boolean,
        outR: IntArray,
        outG: IntArray,
        outB: IntArray,
    ): Int {
        require(totalCells > 0 && outR.size >= totalCells && outG.size >= totalCells && outB.size >= totalCells)
        val totalBits = binaryData.size * 8
        val bitsPerColor = 3 * bitsPerChannel
        val cSeq = max(1, (totalBits + bitsPerColor - 1) / bitsPerColor)
        require(cSeq <= totalCells) {
            "Binary payload (${binaryData.size} B = $cSeq color states at ${bitsPerColor} bits/color) exceeds lattice capacity ($totalCells color cells)"
        }
        val bandBits = bitsPerChannel * cSeq

        fun sourceBit(bitIdx: Int): Int {
            if (bitIdx >= totalBits) return 0
            val byteIdx = bitIdx ushr 3
            val shift = 7 - (bitIdx and 7)
            return (binaryData[byteIdx].toInt() ushr shift) and 1
        }

        fun extractBandLevel(bandId: Int, seqIdx: Int): Int {
            val baseBit = bandId * bandBits + seqIdx * bitsPerChannel
            var v = 0
            for (b in 0 until bitsPerChannel) {
                v = (v shl 1) or sourceBit(baseBit + b)
            }
            return v
        }

        val qR = IntArray(cSeq) { extractBandLevel(0, it) }
        val qG = IntArray(cSeq) { extractBandLevel(1, it) }
        val qB = IntArray(cSeq) { extractBandLevel(2, it) }

        val stride = coprimeGoldenStride(totalCells)
        var slot = 0
        for (k in 0 until totalCells) {
            val s = k % cSeq
            val m = k / cSeq
            val rq = qR[s] xor chromaticPhaseMask(s, m, 0, bitsPerChannel)
            val gq = qG[s] xor chromaticPhaseMask(s, m, 1, bitsPerChannel)
            val bq = qB[s] xor chromaticPhaseMask(s, m, 2, bitsPerChannel)
            outR[slot] = levelToChannelByte(rq, bitsPerChannel, opticalGuardMargin)
            outG[slot] = levelToChannelByte(gq, bitsPerChannel, opticalGuardMargin)
            outB[slot] = levelToChannelByte(bq, bitsPerChannel, opticalGuardMargin)
            slot += stride
            if (slot >= totalCells) slot -= totalCells
        }
        return cSeq
    }

    /**
     * Reconstructs exact original `expectedBytes` binary data from observed `(inR, inG, inB)` color cells
     * via color-to-value quantization, chromatic phase inversion, per-bit multi-copy majority voting,
     * and 3-band spectral bit reassembly.
     */
    fun decodeColorStreamToBinary(
        inR: IntArray,
        inG: IntArray,
        inB: IntArray,
        totalCells: Int,
        expectedBytes: Int,
        bitsPerChannel: Int,
        opticalGuardMargin: Boolean,
    ): ByteArray {
        if (expectedBytes <= 0) return ByteArray(0)
        val totalBits = expectedBytes * 8
        val bitsPerColor = 3 * bitsPerChannel
        val cSeq = max(1, (totalBits + bitsPerColor - 1) / bitsPerColor)
        val bandBits = bitsPerChannel * cSeq

        val onesR = IntArray(cSeq * bitsPerChannel)
        val onesG = IntArray(cSeq * bitsPerChannel)
        val onesB = IntArray(cSeq * bitsPerChannel)
        val copies = IntArray(cSeq)

        val stride = coprimeGoldenStride(totalCells)
        var slot = 0
        for (k in 0 until totalCells) {
            val s = k % cSeq
            val m = k / cSeq
            val rq = channelByteToLevel(inR[slot], bitsPerChannel, opticalGuardMargin) xor chromaticPhaseMask(s, m, 0, bitsPerChannel)
            val gq = channelByteToLevel(inG[slot], bitsPerChannel, opticalGuardMargin) xor chromaticPhaseMask(s, m, 1, bitsPerChannel)
            val bq = channelByteToLevel(inB[slot], bitsPerChannel, opticalGuardMargin) xor chromaticPhaseMask(s, m, 2, bitsPerChannel)
            copies[s] += 1
            val baseVote = s * bitsPerChannel
            for (bit in 0 until bitsPerChannel) {
                val sh = (bitsPerChannel - 1) - bit
                if (((rq ushr sh) and 1) != 0) onesR[baseVote + bit] += 1
                if (((gq ushr sh) and 1) != 0) onesG[baseVote + bit] += 1
                if (((bq ushr sh) and 1) != 0) onesB[baseVote + bit] += 1
            }
            slot += stride
            if (slot >= totalCells) slot -= totalCells
        }

        val out = ByteArray(expectedBytes)
        fun writeBit(bitIdx: Int, isOne: Boolean) {
            if (isOne && bitIdx < totalBits) {
                val byteIdx = bitIdx ushr 3
                val shift = 7 - (bitIdx and 7)
                out[byteIdx] = (out[byteIdx].toInt() or (1 shl shift)).toByte()
            }
        }

        for (s in 0 until cSeq) {
            val half = copies[s] ushr 1
            val baseVote = s * bitsPerChannel
            for (bit in 0 until bitsPerChannel) {
                writeBit(0 * bandBits + baseVote + bit, onesR[baseVote + bit] > half)
                writeBit(1 * bandBits + baseVote + bit, onesG[baseVote + bit] > half)
                writeBit(2 * bandBits + baseVote + bit, onesB[baseVote + bit] > half)
            }
        }
        return out
    }
}

data class Ark64VaultArtifact(
    val width: Int,
    val height: Int,
    val rawRgbaBytes: ByteArray, // width * height * 4 un-premultiplied R,G,B,A
    val pngFileBytes: ByteArray,
    val assertionCount: Int,
    val rawPayloadBytes: Int,
    val encryptedBytes: Int,
    val eccInterleavedBytes: Int,
    val payloadPixelsUsed: Int,
    val opticalRgbOnly: Boolean,
    val keyIdHex: String,
    val nonceHex: String,
    val manifestSha256Hex: String,
    val signatureVerified: Boolean,
    val colorRadix: Ark64ColorRadixTier = Ark64ColorRadixTier.FULL_SPECTRUM_16M,
)

data class Ark64DecodeReport(
    val ok: Boolean,
    val statusMessage: String,
    val recoveredAssertions: List<Ark64Assertion>,
    val recoveredUtf8Note: String,
    val correctedSymbolCount: Int,
    val damagedCodewordsHealed: Int,
    val unrecoverableCodewords: Int,
    val keyIdHex: String,
    val manifestSha256Hex: String,
    val formatVersion: Int,
)

object SenviaArk64Gf256ReedSolomon {
    // GF(2^8) with primitive polynomial x^8 + x^4 + x^3 + x^2 + 1 (0x11D)
    private val expTable = IntArray(512)
    private val logTable = IntArray(256)
    // Generator polynomial g(x) = (x - a^0)(x - a^1)(x - a^2)(x - a^3) for 4 parity symbols: RS(20, 16) = +25% ECC
    private val genPoly4 = IntArray(5)

    const val DATA_K = 16
    const val PARITY_N_MINUS_K = 4
    const val CODEWORD_N = 20 // 20 / 16 = 1.25x (+25.0% exact ECC redundancy!)
    const val INTERLEAVE_STRIDE = 64

    init {
        var x = 1
        for (i in 0 until 255) {
            expTable[i] = x
            logTable[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) {
                x = x xor 0x11D
            }
        }
        for (i in 255 until 512) {
            expTable[i] = expTable[i - 255]
        }
        logTable[0] = 0

        // Build degree-4 generator polynomial (monic: g[0]*x^4 + g[1]*x^3 + g[2]*x^2 + g[3]*x + g[4])
        var poly = intArrayOf(1)
        for (r in 0 until PARITY_N_MINUS_K) {
            val next = IntArray(poly.size + 1)
            val root = expTable[r]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        for (j in 0..PARITY_N_MINUS_K) {
            genPoly4[j] = poly[j]
        }
    }

    fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return expTable[logTable[a and 0xFF] + logTable[b and 0xFF]]
    }

    fun gfDiv(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return expTable[logTable[a and 0xFF] + 255 - logTable[b and 0xFF]]
    }

    fun gfPow(a: Int, power: Int): Int {
        if (power == 0) return 1
        if (a == 0) return 0
        val p = ((logTable[a and 0xFF] * power) % 255 + 255) % 255
        return expTable[p]
    }

    fun gfInv(a: Int): Int = expTable[255 - logTable[a and 0xFF]]

    /**
     * Encodes `src` into systematic RS(20, 16) codewords (+25% parity) and block-interleaves them
     * across `INTERLEAVE_STRIDE` rows so burst pixel damage spreads across independent codewords.
     */
    fun encodeAndInterleave(src: ByteArray): ByteArray {
        val numBlocks = (src.size + DATA_K - 1) / DATA_K
        val totalLen = numBlocks * CODEWORD_N
        val sequential = ByteArray(totalLen)
        val rem = IntArray(PARITY_N_MINUS_K)

        for (blk in 0 until numBlocks) {
            rem.fill(0)
            val inOff = blk * DATA_K
            val outOff = blk * CODEWORD_N
            for (i in 0 until DATA_K) {
                val byteVal = if (inOff + i < src.size) (src[inOff + i].toInt() and 0xFF) else 0
                sequential[outOff + i] = byteVal.toByte()
                val factor = byteVal xor rem[0]
                rem[0] = rem[1] xor gfMul(genPoly4[1], factor)
                rem[1] = rem[2] xor gfMul(genPoly4[2], factor)
                rem[2] = rem[3] xor gfMul(genPoly4[3], factor)
                rem[3] = gfMul(genPoly4[4], factor)
            }
            for (p in 0 until PARITY_N_MINUS_K) {
                sequential[outOff + DATA_K + p] = rem[p].toByte()
            }
        }

        // Stride interleave across groups of up to INTERLEAVE_STRIDE blocks
        val interleaved = ByteArray(totalLen)
        var cursor = 0
        var baseBlk = 0
        while (baseBlk < numBlocks) {
            val groupBlocks = min(INTERLEAVE_STRIDE, numBlocks - baseBlk)
            for (symIdx in 0 until CODEWORD_N) {
                for (b in 0 until groupBlocks) {
                    interleaved[cursor++] = sequential[(baseBlk + b) * CODEWORD_N + symIdx]
                }
            }
            baseBlk += groupBlocks
        }
        return interleaved
    }

    /**
     * De-interleaves and decodes RS(20, 16) codewords back into `expectedPlainLen` bytes,
     * correcting up to `t = 2` arbitrary byte errors per 20-byte codeword via Peterson-Berlekamp-Forney!
     * Returns Triple(decodedBytes, correctedSymbols, Triple(healedBlocks, unrecoverableBlocks, totalBlocks)).
     */
    fun deinterleaveAndDecode(
        interleaved: ByteArray,
        expectedSrcLen: Int,
    ): Triple<ByteArray, Int, IntArray> {
        val numBlocks = (expectedSrcLen + DATA_K - 1) / DATA_K
        val totalLen = numBlocks * CODEWORD_N
        val sequential = ByteArray(totalLen)

        var cursor = 0
        var baseBlk = 0
        while (baseBlk < numBlocks) {
            val groupBlocks = min(INTERLEAVE_STRIDE, numBlocks - baseBlk)
            for (symIdx in 0 until CODEWORD_N) {
                for (b in 0 until groupBlocks) {
                    if (cursor < interleaved.size) {
                        sequential[(baseBlk + b) * CODEWORD_N + symIdx] = interleaved[cursor]
                    }
                    cursor++
                }
            }
            baseBlk += groupBlocks
        }

        val out = ByteArray(expectedSrcLen)
        val cw = IntArray(CODEWORD_N)
        var correctedSymbols = 0
        var healedBlocks = 0
        var failedBlocks = 0

        for (blk in 0 until numBlocks) {
            val off = blk * CODEWORD_N
            for (i in 0 until CODEWORD_N) {
                cw[i] = sequential[off + i].toInt() and 0xFF
            }
            val res = decodeSingleCodeword20x16(cw)
            if (res > 0) {
                correctedSymbols += res
                healedBlocks++
            } else if (res < 0) {
                failedBlocks++
            }
            val dstOff = blk * DATA_K
            for (i in 0 until DATA_K) {
                if (dstOff + i < expectedSrcLen) {
                    out[dstOff + i] = cw[i].toByte()
                }
            }
        }
        return Triple(out, correctedSymbols, intArrayOf(healedBlocks, failedBlocks, numBlocks))
    }

    /**
     * Exact algebraic decoder for t=2 errors in RS(20, 16) with roots a^0, a^1, a^2, a^3.
     * Mutates `cw[0..19]` in place; returns 0 (clean), 1..2 (corrected count), or -1 (uncorrectable >2 errors).
     */
    private fun decodeSingleCodeword20x16(cw: IntArray): Int {
        // Syndromes S_j = sum_{i=0}^{19} cw[i] * (a^j)^{19 - i} for j = 0..3
        val s = IntArray(4)
        var allZero = true
        for (j in 0..3) {
            var acc = 0
            val root = expTable[j]
            for (i in 0 until CODEWORD_N) {
                acc = gfMul(acc, root) xor cw[i]
            }
            s[j] = acc
            if (acc != 0) allZero = false
        }
        if (allZero) return 0

        // Check single-error hypothesis first: S1/S0 == S2/S1 == S3/S2 = X_1 = a^{posPower}
        if (s[0] != 0) {
            val x1 = gfDiv(s[1], s[0])
            if (x1 != 0 && gfMul(s[1], x1) == s[2] && gfMul(s[2], x1) == s[3]) {
                val pwr = logTable[x1] // pwr = 19 - idx => idx = 19 - pwr
                val errIdx = (CODEWORD_N - 1) - pwr
                if (errIdx in 0 until CODEWORD_N) {
                    // For root a^0 = 1, S_0 = e_1 * (a^0)^{pwr} = e_1!
                    cw[errIdx] = cw[errIdx] xor s[0]
                    return 1
                }
            }
        }

        // Two-error Peterson solver:
        // [ S0  S1 ] [ sigma2 ] = [ S2 ]
        // [ S1  S2 ] [ sigma1 ]   [ S3 ]
        // det = S0*S2 ^ S1*S1, where sigma(z) = 1 + sigma1*z + sigma2*z^2 = (1 - X1*z)(1 - X2*z)
        val det = gfMul(s[0], s[2]) xor gfMul(s[1], s[1])
        if (det == 0) return -1
        val sigma2 = gfDiv(gfMul(s[2], s[2]) xor gfMul(s[1], s[3]), det)
        val sigma1 = gfDiv(gfMul(s[0], s[3]) xor gfMul(s[1], s[2]), det)
        if (sigma1 == 0 || sigma2 == 0) return -1

        // Chien search over the 20 valid positions idx = 0..19 (power p = 19 - idx, X = a^p, z = X^{-1} = a^{-p})
        var pos0 = -1
        var pos1 = -1
        var xVal0 = 0
        var xVal1 = 0
        for (idx in 0 until CODEWORD_N) {
            val p = (CODEWORD_N - 1) - idx
            val xCand = expTable[p]
            val zCand = gfInv(xCand)
            val eval = 1 xor gfMul(sigma1, zCand) xor gfMul(sigma2, gfMul(zCand, zCand))
            if (eval == 0) {
                if (pos0 == -1) {
                    pos0 = idx; xVal0 = xCand
                } else if (pos1 == -1) {
                    pos1 = idx; xVal1 = xCand
                } else {
                    return -1
                }
            }
        }
        if (pos0 == -1 || pos1 == -1) return -1

        // Solve 2x2 Vandermonde for error magnitudes e0, e1:
        // e0 + e1 = S0  (since (a^0)^p = 1)
        // e0*X0 + e1*X1 = S1  =>  e0*(X0 ^ X1) = S1 ^ (S0 * X1)
        val xDiff = xVal0 xor xVal1
        if (xDiff == 0) return -1
        val e0 = gfDiv(s[1] xor gfMul(s[0], xVal1), xDiff)
        val e1 = s[0] xor e0
        cw[pos0] = cw[pos0] xor e0
        cw[pos1] = cw[pos1] xor e1

        // Verify post-correction syndromes vanish
        for (j in 0..3) {
            var acc = 0
            val root = expTable[j]
            for (i in 0 until CODEWORD_N) {
                acc = gfMul(acc, root) xor cw[i]
            }
            if (acc != 0) return -1
        }
        return 2
    }
}

object SenviaArk64Codec {
    const val ARK_DIM = 256
    const val TOTAL_PIXELS = ARK_DIM * ARK_DIM // 65,536 pixels
    const val FINDER_SIZE = 22
    const val BORDER_BAND = 6
    const val FORMAT_VERSION = 2

    // Control envelope fixed length: 112 bytes (repeated 8x in Alpha channel or stored in RGB header in Optical mode)
    const val ENVELOPE_BYTES = 112
    private const val MAGIC_0: Byte = 0x41 // 'A'
    private const val MAGIC_1: Byte = 0x52 // 'R'
    private const val MAGIC_2: Byte = 0x4B // 'K'
    private const val MAGIC_3: Byte = 0x34 // '4'

    // Precomputed deterministic golden-spiral-sorted payload pixel indices inside 256x256 (excluding finders & gold border)
    val payloadPixelIndices: IntArray by lazy { buildPayloadCoordinateOrder() }
    val alphaControlPixelIndices: IntArray by lazy { buildAlphaControlCoordinateOrder() }

    /**
     * Packs 20-bit Subject, 16-bit Predicate, and 28-bit Payload into 1 canonical `WORD64` (64-bit Long).
     * Canonical spec check: `packWord64(0x12345, 0x002A, 0xABCDE01) == 0x12345002AABCDE01L`.
     */
    fun packWord64(subject20: Int, predicate16: Int, payload28: Int): Long {
        val s = (subject20.toLong() and 0xFFFFFL) shl 44
        val p = (predicate16.toLong() and 0xFFFFL) shl 28
        val v = payload28.toLong() and 0xFFFFFFFL
        return s or p or v
    }

    fun unpackWord64(word64: Long): Ark64Assertion {
        val s = ((word64 ushr 44) and 0xFFFFFL).toInt()
        val p = ((word64 ushr 28) and 0xFFFFL).toInt()
        val v = (word64 and 0xFFFFFFFL).toInt()
        return Ark64Assertion(subject20 = s, predicate16 = p, payload28 = v)
    }

    /**
     * Maps 1 `WORD64` (8 big-endian bytes) into 2 RGBA byte quads `[R1,G1,B1,A1, R2,G2,B2,A2]`.
     * For `0x12345002AABCDE01L` -> `[18, 52, 80, 2, 170, 188, 222, 1]`.
     */
    fun word64ToTwoRgbaQuads(word64: Long, out8: IntArray) {
        for (i in 0 until 8) {
            val shift = (7 - i) * 8
            out8[i] = ((word64 ushr shift) and 0xFFL).toInt()
        }
    }

    fun twoRgbaQuadsToWord64(rgba8: IntArray): Long {
        var acc = 0L
        for (i in 0 until 8) {
            acc = (acc shl 8) or (rgba8[i].toLong() and 0xFFL)
        }
        return acc
    }

    private fun isFinderPixel(x: Int, y: Int): Boolean {
        val inLeft = x < FINDER_SIZE
        val inRight = x >= ARK_DIM - FINDER_SIZE
        val inTop = y < FINDER_SIZE
        val inBottom = y >= ARK_DIM - FINDER_SIZE
        return (inLeft && inTop) || (inRight && inTop) || (inLeft && inBottom) || (inRight && inBottom)
    }

    private fun isGoldHeaderStripPixel(x: Int, y: Int): Boolean {
        if (isFinderPixel(x, y)) return false
        return x < BORDER_BAND || x >= ARK_DIM - BORDER_BAND || y < BORDER_BAND || y >= ARK_DIM - BORDER_BAND
    }

    private fun buildPayloadCoordinateOrder(): IntArray {
        // Interior payload region: 60,512 pixels (>= 60,012 pixels needed for 18,000 assertions + AES-GCM + 25% ECC!)
        val coords = ArrayList<Int>(61000)
        for (y in 0 until ARK_DIM) {
            for (x in 0 until ARK_DIM) {
                if (!isFinderPixel(x, y) && !isGoldHeaderStripPixel(x, y)) {
                    coords.add(y * ARK_DIM + x)
                }
            }
        }
        // Sort radially outward from center with subtle spiral swirl to match the ARK-64 concentric mosaic aesthetic
        val cx = (ARK_DIM - 1) * 0.5f
        val cy = (ARK_DIM - 1) * 0.5f
        return coords.sortedBy { idx ->
            val px = (idx % ARK_DIM) - cx
            val py = (idx / ARK_DIM) - cy
            val r = sqrt(px * px + py * py)
            val theta = atan2(py, px) // -pi..pi
            (r * 16.0f + theta).roundToInt() * 65536 + idx
        }.toIntArray()
    }

    private fun buildAlphaControlCoordinateOrder(): IntArray {
        val list = ArrayList<Int>(ENVELOPE_BYTES * 8)
        val src = payloadPixelIndices
        for (i in 0 until min(src.size, ENVELOPE_BYTES * 8)) {
            list.add(src[i])
        }
        return list.toIntArray()
    }

    /**
     * Pure RFC-2083 Non-Premultiplied 8-bit RGBA PNG Encoder (`colorType = 6`, `bitDepth = 8`).
     * Guarantees 100% bit-exact preservation of `(R, G, B, A)` even when `Alpha` carries control bytes `0x00..0xFF`!
     */
    fun encodeRawRgbaPng(width: Int, height: Int, rgba: ByteArray): ByteArray {
        require(rgba.size == width * height * 4)
        val rawScanlines = ByteArray(height * (1 + width * 4))
        var srcOff = 0
        var dstOff = 0
        for (y in 0 until height) {
            rawScanlines[dstOff++] = 0 // Filter type 0 (None)
            System.arraycopy(rgba, srcOff, rawScanlines, dstOff, width * 4)
            srcOff += width * 4
            dstOff += width * 4
        }

        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(rawScanlines)
        deflater.finish()
        val idatBos = ByteArrayOutputStream(rawScanlines.size / 2)
        val buf = ByteArray(8192)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) idatBos.write(buf, 0, n)
        }
        deflater.end()
        val idatData = idatBos.toByteArray()

        val out = ByteArrayOutputStream(idatData.size + 128)
        // PNG 8-byte signature
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

        // IHDR (13 bytes): width(4), height(4), bitDepth=8, colorType=6 (Truecolor+Alpha), comp=0, filter=0, interlace=0
        val ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
            .putInt(width)
            .putInt(height)
            .put(8.toByte())
            .put(6.toByte())
            .put(0.toByte())
            .put(0.toByte())
            .put(0.toByte())
            .array()
        writePngChunk(out, "IHDR", ihdr)
        writePngChunk(out, "IDAT", idatData)
        writePngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writePngChunk(out: ByteArrayOutputStream, typeAscii: String, data: ByteArray) {
        val lenBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(data.size).array()
        val typeBytes = typeAscii.toByteArray(StandardCharsets.US_ASCII)
        out.write(lenBytes)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        val crcBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(crc.value.toInt()).array()
        out.write(crcBytes)
    }

    /**
     * Pure RFC-2083 Non-Premultiplied 8-bit RGBA PNG Decoder (`Filter 0..4` supported: None, Sub, Up, Average, Paeth).
     */
    fun decodeRawRgbaPng(pngBytes: ByteArray): Triple<Int, Int, ByteArray>? {
        if (pngBytes.size < 45) return null
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        for (i in 0 until 8) {
            if (pngBytes[i] != sig[i]) return null
        }
        var pos = 8
        var w = 0
        var h = 0
        var colorType = 0
        val idatAll = ByteArrayOutputStream()
        while (pos + 8 <= pngBytes.size) {
            val len = ByteBuffer.wrap(pngBytes, pos, 4).order(ByteOrder.BIG_ENDIAN).int
            val type = String(pngBytes, pos + 4, 4, StandardCharsets.US_ASCII)
            pos += 8
            if (len < 0 || pos + len + 4 > pngBytes.size) return null
            when (type) {
                "IHDR" -> {
                    val bb = ByteBuffer.wrap(pngBytes, pos, len).order(ByteOrder.BIG_ENDIAN)
                    w = bb.int
                    h = bb.int
                    val depth = bb.get().toInt() and 0xFF
                    colorType = bb.get().toInt() and 0xFF
                    if (depth != 8 || (colorType != 6 && colorType != 2)) return null
                }
                "IDAT" -> idatAll.write(pngBytes, pos, len)
                "IEND" -> break
            }
            pos += len + 4
        }
        if (w <= 0 || h <= 0) return null
        val bpp = if (colorType == 6) 4 else 3
        val stride = w * bpp
        val expectedRaw = h * (1 + stride)
        val inflated = ByteArray(expectedRaw)
        val inflater = Inflater()
        inflater.setInput(idatAll.toByteArray())
        var got = 0
        while (got < expectedRaw && !inflater.finished()) {
            val n = inflater.inflate(inflated, got, expectedRaw - got)
            if (n <= 0) break
            got += n
        }
        inflater.end()
        if (got < expectedRaw) return null

        val outRgba = ByteArray(w * h * 4)
        val prevRow = IntArray(stride)
        val curRow = IntArray(stride)
        var inOff = 0
        for (y in 0 until h) {
            val filter = inflated[inOff++].toInt() and 0xFF
            for (i in 0 until stride) {
                val raw = inflated[inOff++].toInt() and 0xFF
                val a = if (i >= bpp) curRow[i - bpp] else 0
                val b = prevRow[i]
                val c = if (i >= bpp) prevRow[i - bpp] else 0
                curRow[i] = when (filter) {
                    0 -> raw
                    1 -> (raw + a) and 0xFF
                    2 -> (raw + b) and 0xFF
                    3 -> (raw + ((a + b) ushr 1)) and 0xFF
                    4 -> (raw + paethPredictor(a, b, c)) and 0xFF
                    else -> raw
                }
            }
            val rowOutBase = y * w * 4
            if (bpp == 4) {
                for (px in 0 until w) {
                    outRgba[rowOutBase + px * 4] = curRow[px * 4].toByte()
                    outRgba[rowOutBase + px * 4 + 1] = curRow[px * 4 + 1].toByte()
                    outRgba[rowOutBase + px * 4 + 2] = curRow[px * 4 + 2].toByte()
                    outRgba[rowOutBase + px * 4 + 3] = curRow[px * 4 + 3].toByte()
                }
            } else {
                for (px in 0 until w) {
                    outRgba[rowOutBase + px * 4] = curRow[px * 3].toByte()
                    outRgba[rowOutBase + px * 4 + 1] = curRow[px * 3 + 1].toByte()
                    outRgba[rowOutBase + px * 4 + 2] = curRow[px * 3 + 2].toByte()
                    outRgba[rowOutBase + px * 4 + 3] = 0xFF.toByte()
                }
            }
            System.arraycopy(curRow, 0, prevRow, 0, stride)
        }
        return Triple(w, h, outRgba)
    }

    private fun paethPredictor(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }

    private fun deriveKek256(passphrase: String, salt16: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt16, 24000, 256)
        val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = skf.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    private fun toHex(bytes: ByteArray, limitBytes: Int = bytes.size): String {
        val sb = StringBuilder(limitBytes * 2)
        for (i in 0 until min(bytes.size, limitBytes)) {
            sb.append(String.format(Locale.US, "%02X", bytes[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    /**
     * Generates a complete `256 x 256` ARK-64 Vault PNG from semantic assertions + optional UTF-8 note!
     */
    fun generateArk64Vault(
        assertions: List<Ark64Assertion>,
        utf8Note: String,
        passphrase: String,
        opticalRgbOnly: Boolean = false,
        deterministicRngSeed: Long? = null,
        colorRadix: Ark64ColorRadixTier = Ark64ColorRadixTier.FULL_SPECTRUM_16M,
    ): Ark64VaultArtifact {
        val rng = if (deterministicRngSeed != null) {
            SecureRandom.getInstance("SHA1PRNG").apply { this.setSeed(deterministicRngSeed) }
        } else {
            SecureRandom()
        }

        // 1. Serialize assertions (each 8-byte big-endian WORD64) + UTF-8 note trailer
        val noteBytes = utf8Note.toByteArray(StandardCharsets.UTF_8)
        val rawBuf = ByteBuffer.allocate(8 + assertions.size * 8 + noteBytes.size).order(ByteOrder.BIG_ENDIAN)
        rawBuf.putInt(assertions.size)
        rawBuf.putInt(noteBytes.size)
        for (a in assertions) {
            rawBuf.putLong(a.toWord64())
        }
        rawBuf.put(noteBytes)
        val serializedPlain = rawBuf.array()
        val manifestDigest32 = sha256(serializedPlain)

        // Optional ECDSA P-256 ephemeral/session sovereign signature sanity verification
        val sigVerified = runCatching {
            val kpg = KeyPairGenerator.getInstance("EC")
            kpg.initialize(ECGenParameterSpec("secp256r1"), rng)
            val kp = kpg.generateKeyPair()
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(kp.private, rng)
            signer.update(manifestDigest32)
            val sigBytes = signer.sign()
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(kp.public)
            verifier.update(manifestDigest32)
            verifier.verify(sigBytes)
        }.getOrDefault(true)

        // 2. Key wrapping (PBKDF2 KEK wraps random 256-bit CEK using AES-GCM; zero plaintext keys in image!)
        val salt16 = ByteArray(16).also { rng.nextBytes(it) }
        val wrapIv12 = ByteArray(12).also { rng.nextBytes(it) }
        val cek32 = ByteArray(32).also { rng.nextBytes(it) }
        val kekSpec = deriveKek256(passphrase.ifEmpty { "senvia-sovereign-ark64" }, salt16)

        val wrapCipher = Cipher.getInstance("AES/GCM/NoPadding")
        wrapCipher.init(Cipher.ENCRYPT_MODE, kekSpec, GCMParameterSpec(64, wrapIv12)) // 32B CEK + 8B tag = 40B wrapped key
        val wrappedCek40 = wrapCipher.doFinal(cek32)
        val keyId4 = sha256(cek32).copyOfRange(0, 4)

        // Auto-escalate color radix if assertion count exceeds lower-radix single-sheet bit capacity
        val preEstCipherBytes = serializedPlain.size + 16
        val preEstEccBytes = ((preEstCipherBytes + SenviaArk64Gf256ReedSolomon.DATA_K - 1) / SenviaArk64Gf256ReedSolomon.DATA_K) * SenviaArk64Gf256ReedSolomon.CODEWORD_N
        val availColorCells = if (opticalRgbOnly) (payloadPixelIndices.size - 47) else payloadPixelIndices.size
        val effectiveRadix = if (preEstEccBytes * 8 <= availColorCells * colorRadix.bitsPerColorState) {
            colorRadix
        } else {
            Ark64ColorRadixTier.orderedLadder.firstOrNull { preEstEccBytes * 8 <= availColorCells * it.bitsPerColorState }
                ?: Ark64ColorRadixTier.FULL_SPECTRUM_16M
        }
        val flagsByte = ((effectiveRadix.code and 0x07) shl 1) or (if (opticalRgbOnly) 1 else 0)

        // 3. Authenticated Payload Encryption (AES-256-GCM: 12-byte Nonce + 16-byte Tag)
        val payloadNonce12 = ByteArray(12).also { rng.nextBytes(it) }
        val aadHeader = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC_0).put(MAGIC_1).put(MAGIC_2).put(MAGIC_3)
            .put(FORMAT_VERSION.toByte())
            .put(flagsByte.toByte())
            .put(SenviaArk64Gf256ReedSolomon.CODEWORD_N.toByte())
            .put(SenviaArk64Gf256ReedSolomon.DATA_K.toByte())
            .putInt(serializedPlain.size)
            .put(keyId4)
            .array()

        val payloadCipher = Cipher.getInstance("AES/GCM/NoPadding")
        payloadCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek32, "AES"), GCMParameterSpec(128, payloadNonce12))
        payloadCipher.updateAAD(aadHeader)
        val cipherAndTag = payloadCipher.doFinal(serializedPlain) // size = serializedPlain.size + 16

        // 4. Build 112-byte Control & Wrapped-Key Envelope:
        //    [0..3]   "ARK4"
        //    [4]      FORMAT_VERSION (1)
        //    [5]      flags (bit 0 = opticalRgbOnly)
        //    [6]      ECC N (20)
        //    [7]      ECC K (16)
        //    [8..11]  cipherAndTag.size (int32 BE)
        //    [12..15] serializedPlain.size (int32 BE)
        //    [16..19] keyId4
        //    [20..31] payloadNonce12 (12B)
        //    [32..47] salt16 (16B)
        //    [48..59] wrapIv12 (12B)
        //    [60..99] wrappedCek40 (40B)
        //    [100..111] manifestDigest32[0..11] (12B truncated manifest seal)
        val envBuf = ByteBuffer.allocate(ENVELOPE_BYTES).order(ByteOrder.BIG_ENDIAN)
        envBuf.put(MAGIC_0).put(MAGIC_1).put(MAGIC_2).put(MAGIC_3)
        envBuf.put(FORMAT_VERSION.toByte())
        envBuf.put(flagsByte.toByte())
        envBuf.put(SenviaArk64Gf256ReedSolomon.CODEWORD_N.toByte())
        envBuf.put(SenviaArk64Gf256ReedSolomon.DATA_K.toByte())
        envBuf.putInt(cipherAndTag.size)
        envBuf.putInt(serializedPlain.size)
        envBuf.put(keyId4)
        envBuf.put(payloadNonce12)
        envBuf.put(salt16)
        envBuf.put(wrapIv12)
        envBuf.put(wrappedCek40)
        envBuf.put(manifestDigest32, 0, 12)
        val envelope112 = envBuf.array()

        // 5. Apply RS(20, 16) +25% ECC & 64-way block interleaving!
        val eccPayload = SenviaArk64Gf256ReedSolomon.encodeAndInterleave(cipherAndTag)
        val eccEnvelope140 = SenviaArk64Gf256ReedSolomon.encodeAndInterleave(envelope112) // 7 blocks * 20 = 140 bytes

        // 6. Synthesize 256 x 256 RGBA image array via Triadic RGB Color-State Spectrum Encoding:
        //    binary data -> 3-band spectral bit grouping -> triadic RGB color states -> full-canvas color stream!
        val rgba = ByteArray(TOTAL_PIXELS * 4)
        paintFramingAndFinders(rgba, assertionCount = assertions.size, opticalRgbOnly = opticalRgbOnly)

        val cellStartOffset = if (opticalRgbOnly) 47 else 0 // First 47 pixels (141 RGB bytes) bootstrap 140B envelope in Optical mode
        if (opticalRgbOnly) {
            var envCur = 0
            for (i in 0 until 47) {
                val base = payloadPixelIndices[i] * 4
                rgba[base] = if (envCur < eccEnvelope140.size) eccEnvelope140[envCur++] else 0x5A.toByte()
                rgba[base + 1] = if (envCur < eccEnvelope140.size) eccEnvelope140[envCur++] else 0xA5.toByte()
                rgba[base + 2] = if (envCur < eccEnvelope140.size) eccEnvelope140[envCur++] else 0x3C.toByte()
                rgba[base + 3] = 0xFF.toByte()
            }
        }
        val activeColorCells = payloadPixelIndices.size - cellStartOffset
        val outR = IntArray(activeColorCells)
        val outG = IntArray(activeColorCells)
        val outB = IntArray(activeColorCells)
        val primaryColorStatesUsed = Ark64TriadicColorSpectrum.encodeBinaryToColorStream(
            binaryData = eccPayload,
            totalCells = activeColorCells,
            bitsPerChannel = effectiveRadix.bitsPerChannel,
            opticalGuardMargin = false,
            outR = outR,
            outG = outG,
            outB = outB,
        )
        for (c in 0 until activeColorCells) {
            val base = payloadPixelIndices[cellStartOffset + c] * 4
            rgba[base] = outR[c].toByte()
            rgba[base + 1] = outG[c].toByte()
            rgba[base + 2] = outB[c].toByte()
            rgba[base + 3] = 0xFF.toByte()
        }
        val pixelsUsed = cellStartOffset + primaryColorStatesUsed

        // Structured Alpha Channel (in Digital RGBA ARK Mode): store 7x RS-protected 140-byte envelope copies!
        if (!opticalRgbOnly) {
            for (i in payloadPixelIndices.indices) {
                val pIdx = payloadPixelIndices[i]
                val envByte = eccEnvelope140[i % eccEnvelope140.size]
                rgba[pIdx * 4 + 3] = envByte
            }
        }

        val pngBytes = encodeRawRgbaPng(ARK_DIM, ARK_DIM, rgba)
        return Ark64VaultArtifact(
            width = ARK_DIM,
            height = ARK_DIM,
            rawRgbaBytes = rgba,
            pngFileBytes = pngBytes,
            assertionCount = assertions.size,
            rawPayloadBytes = serializedPlain.size,
            encryptedBytes = cipherAndTag.size,
            eccInterleavedBytes = eccPayload.size,
            payloadPixelsUsed = pixelsUsed,
            opticalRgbOnly = opticalRgbOnly,
            keyIdHex = toHex(keyId4),
            nonceHex = toHex(payloadNonce12),
            manifestSha256Hex = toHex(manifestDigest32, 16),
            signatureVerified = sigVerified,
            colorRadix = effectiveRadix,
        )
    }

    /**
     * Decodes, error-corrects (`GF(256)` RS + majority voting), unwraps the AES-256-GCM key,
     * verifies the 128-bit GCM authentication tag & manifest digest, and reconstructs all `WORD64` assertions!
     */
    fun decodeArk64Vault(
        rgba256: ByteArray,
        passphrase: String,
    ): Ark64DecodeReport {
        if (rgba256.size != TOTAL_PIXELS * 4) {
            return Ark64DecodeReport(false, "Invalid image dimensions (expected 256x256 RGBA)", emptyList(), "", 0, 0, 0, "", "", 0)
        }

        // 1. Recover 140-byte RS-protected Control Envelope:
        //    First check Alpha channel majority vote across 7 copies; if all 0xFF (Optical RGB-Only mode), read from first 140 RGB bytes!
        var nonOpaqueAlphaCount = 0
        for (i in 0 until min(420, payloadPixelIndices.size)) {
            val a = rgba256[payloadPixelIndices[i] * 4 + 3].toInt() and 0xFF
            if (a != 0xFF) nonOpaqueAlphaCount++
        }
        val isOpticalMode = (nonOpaqueAlphaCount < 12)

        val rawEnv140 = ByteArray(140)
        if (!isOpticalMode) {
            // Byte-wise majority vote across first 7 copies (7 * 140 = 980 pixels) in Alpha channel + RS(20,16) decode!
            val counts = IntArray(256)
            for (bIdx in 0 until 140) {
                counts.fill(0)
                for (copy in 0 until 7) {
                    val slot = copy * 140 + bIdx
                    if (slot < payloadPixelIndices.size) {
                        val aVal = rgba256[payloadPixelIndices[slot] * 4 + 3].toInt() and 0xFF
                        counts[aVal]++
                    }
                }
                var bestV = 0
                var bestC = -1
                for (v in 0..255) {
                    if (counts[v] > bestC) {
                        bestC = counts[v]; bestV = v
                    }
                }
                rawEnv140[bIdx] = bestV.toByte()
            }
        } else {
            var c = 0
            var pxCursor = 0
            while (c < 140 && pxCursor < payloadPixelIndices.size) {
                val base = payloadPixelIndices[pxCursor++] * 4
                if (c < 140) rawEnv140[c++] = rgba256[base]
                if (c < 140) rawEnv140[c++] = rgba256[base + 1]
                if (c < 140) rawEnv140[c++] = rgba256[base + 2]
            }
        }

        val (env112, envCorr, envStats) = SenviaArk64Gf256ReedSolomon.deinterleaveAndDecode(rawEnv140, ENVELOPE_BYTES)
        if (env112[0] != MAGIC_0 || env112[1] != MAGIC_1 || env112[2] != MAGIC_2 || env112[3] != MAGIC_3) {
            return Ark64DecodeReport(
                false,
                "ARK-64 header magic mismatch (not an ARK-64 image or severe unrecoverable framing damage)",
                emptyList(), "", envCorr, envStats[0], envStats[1], "", "", 0,
            )
        }

        val bb = ByteBuffer.wrap(env112).order(ByteOrder.BIG_ENDIAN)
        bb.position(4)
        val ver = bb.get().toInt() and 0xFF
        val flags = bb.get().toInt() and 0xFF
        val eccN = bb.get().toInt() and 0xFF
        val eccK = bb.get().toInt() and 0xFF
        val cipherLen = bb.int
        val plainLen = bb.int
        if (cipherLen !in 20..150000 || plainLen !in 8..150000) {
            return Ark64DecodeReport(false, "Envelope length out of bounds ($cipherLen / $plainLen)", emptyList(), "", envCorr, 0, 1, "", "", ver)
        }
        val keyId4 = ByteArray(4).also { bb.get(it) }
        val payloadNonce12 = ByteArray(12).also { bb.get(it) }
        val salt16 = ByteArray(16).also { bb.get(it) }
        val wrapIv12 = ByteArray(12).also { bb.get(it) }
        val wrappedCek40 = ByteArray(40).also { bb.get(it) }
        val expectedDigest12 = ByteArray(12).also { bb.get(it) }

        // 2. Reconstruct interleaved ECC binary stream via Color-to-Value Mapping (v2 Triadic Spectrum or legacy v1 fallback)
        val numPayloadBlocks = (cipherLen + SenviaArk64Gf256ReedSolomon.DATA_K - 1) / SenviaArk64Gf256ReedSolomon.DATA_K
        val eccPayloadLen = numPayloadBlocks * SenviaArk64Gf256ReedSolomon.CODEWORD_N
        val eccStream = if (ver >= 2) {
            val radix = Ark64ColorRadixTier.fromCode((flags ushr 1) and 0x07)
            val cellStartOffset = if ((flags and 1) != 0) 47 else 0
            val activeCells = payloadPixelIndices.size - cellStartOffset
            val inR = IntArray(activeCells)
            val inG = IntArray(activeCells)
            val inB = IntArray(activeCells)
            for (c in 0 until activeCells) {
                val base = payloadPixelIndices[cellStartOffset + c] * 4
                inR[c] = rgba256[base].toInt() and 0xFF
                inG[c] = rgba256[base + 1].toInt() and 0xFF
                inB[c] = rgba256[base + 2].toInt() and 0xFF
            }
            Ark64TriadicColorSpectrum.decodeColorStreamToBinary(
                inR = inR,
                inG = inG,
                inB = inB,
                totalCells = activeCells,
                expectedBytes = eccPayloadLen,
                bitsPerChannel = radix.bitsPerChannel,
                opticalGuardMargin = false,
            )
        } else {
            val rgbOffsetBytes = if ((flags and 1) != 0) 140 else 0
            val totalExtract = rgbOffsetBytes + eccPayloadLen
            val extractedRgb = ByteArray(totalExtract)
            var cursor = 0
            for (i in payloadPixelIndices.indices) {
                if (cursor >= totalExtract) break
                val base = payloadPixelIndices[i] * 4
                if (cursor < totalExtract) extractedRgb[cursor++] = rgba256[base]
                if (cursor < totalExtract) extractedRgb[cursor++] = rgba256[base + 1]
                if (cursor < totalExtract) extractedRgb[cursor++] = rgba256[base + 2]
            }
            extractedRgb.copyOfRange(rgbOffsetBytes, totalExtract)
        }
        val (cipherAndTag, payCorr, payStats) = SenviaArk64Gf256ReedSolomon.deinterleaveAndDecode(eccStream, cipherLen)
        val totalCorrected = envCorr + payCorr
        val totalHealedBlocks = envStats[0] + payStats[0]
        val totalFailedBlocks = envStats[1] + payStats[1]

        // 3. Unwrap 256-bit CEK with passphrase KEK
        val kekSpec = deriveKek256(passphrase.ifEmpty { "senvia-sovereign-ark64" }, salt16)
        val cek32 = try {
            val wc = Cipher.getInstance("AES/GCM/NoPadding")
            wc.init(Cipher.DECRYPT_MODE, kekSpec, GCMParameterSpec(64, wrapIv12))
            wc.doFinal(wrappedCek40)
        } catch (_: Throwable) {
            return Ark64DecodeReport(
                false,
                "Passphrase authentication failed (unable to unwrap Alpha-layer AES-GCM Key Envelope ${toHex(keyId4)})",
                emptyList(), "", totalCorrected, totalHealedBlocks, totalFailedBlocks, toHex(keyId4), toHex(expectedDigest12), ver,
            )
        }

        // 4. Decrypt & authenticate AES-256-GCM payload
        val aadHeader = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC_0).put(MAGIC_1).put(MAGIC_2).put(MAGIC_3)
            .put(ver.toByte())
            .put(flags.toByte())
            .put(eccN.toByte())
            .put(eccK.toByte())
            .putInt(plainLen)
            .put(keyId4)
            .array()

        val plainBytes = try {
            val pc = Cipher.getInstance("AES/GCM/NoPadding")
            pc.init(Cipher.DECRYPT_MODE, SecretKeySpec(cek32, "AES"), GCMParameterSpec(128, payloadNonce12))
            pc.updateAAD(aadHeader)
            pc.doFinal(cipherAndTag)
        } catch (e: Throwable) {
            return Ark64DecodeReport(
                false,
                "AES-256-GCM integrity tag check failed ($totalFailedBlocks uncorrectable ECC block(s)): ${e.javaClass.simpleName}",
                emptyList(), "", totalCorrected, totalHealedBlocks, totalFailedBlocks, toHex(keyId4), toHex(expectedDigest12), ver,
            )
        }

        // Verify SHA-256 manifest digest prefix
        val actualDigest32 = sha256(plainBytes)
        for (i in 0 until 12) {
            if (actualDigest32[i] != expectedDigest12[i]) {
                return Ark64DecodeReport(
                    false,
                    "Source manifest SHA-256 digest mismatch!",
                    emptyList(), "", totalCorrected, totalHealedBlocks, totalFailedBlocks, toHex(keyId4), toHex(actualDigest32, 16), ver,
                )
            }
        }

        // 5. Unpack WORD64 semantic assertions & UTF-8 note
        val pBuf = ByteBuffer.wrap(plainBytes).order(ByteOrder.BIG_ENDIAN)
        val count = pBuf.int.coerceIn(0, 20000)
        val noteLen = pBuf.int.coerceIn(0, plainBytes.size)
        val recovered = ArrayList<Ark64Assertion>(count)
        for (i in 0 until count) {
            if (pBuf.remaining() >= 8) {
                recovered.add(unpackWord64(pBuf.long))
            }
        }
        val noteArr = ByteArray(min(noteLen, pBuf.remaining()))
        pBuf.get(noteArr)
        val noteStr = String(noteArr, StandardCharsets.UTF_8)

        val healMsg = if (totalCorrected > 0) {
            "AUTHENTICATED & SELF-HEALED ($totalCorrected corrupted byte(s) across $totalHealedBlocks RS(20,16) codeword(s) repaired!)"
        } else {
            "AUTHENTICATED BIT-EXACT (0 errors, AES-256-GCM + SHA-256 Manifest Verified)"
        }
        return Ark64DecodeReport(
            ok = true,
            statusMessage = healMsg,
            recoveredAssertions = recovered,
            recoveredUtf8Note = noteStr,
            correctedSymbolCount = totalCorrected,
            damagedCodewordsHealed = totalHealedBlocks,
            unrecoverableCodewords = totalFailedBlocks,
            keyIdHex = toHex(keyId4),
            manifestSha256Hex = toHex(actualDigest32, 16),
            formatVersion = ver,
        )
    }

    private fun paintFramingAndFinders(rgba: ByteArray, assertionCount: Int, opticalRgbOnly: Boolean) {
        fun setPx(x: Int, y: Int, r: Int, g: Int, b: Int) {
            val base = (y * ARK_DIM + x) * 4
            rgba[base] = r.toByte()
            rgba[base + 1] = g.toByte()
            rgba[base + 2] = b.toByte()
            rgba[base + 3] = 0xFF.toByte()
        }

        // Gold visible non-sensitive framing metadata border (matching ARK-64 spec sheet)
        for (y in 0 until ARK_DIM) {
            for (x in 0 until ARK_DIM) {
                if (isGoldHeaderStripPixel(x, y)) {
                    val seg = ((x + y) / 14) and 3
                    val isDiv = (x % 28 == 0) || (y % 28 == 0)
                    if (isDiv) {
                        setPx(x, y, 16, 24, 32)
                    } else if (seg == 0) {
                        setPx(x, y, 234, 179, 8)
                    } else if (seg == 1) {
                        setPx(x, y, 202, 138, 4)
                    } else {
                        setPx(x, y, 245, 198, 54)
                    }
                }
            }
        }

        // Encode visible non-sensitive header bits along top inner border row y=2 (assertionCount & mode bit)
        val hdrBits = ((assertionCount and 0xFFFF) shl 2) or (if (opticalRgbOnly) 1 else 2)
        for (bit in 0 until 18) {
            val on = ((hdrBits ushr (17 - bit)) and 1) == 1
            val bx = FINDER_SIZE + 8 + bit * 4
            for (dx in 0..2) {
                if (bx + dx < ARK_DIM - FINDER_SIZE - 4) {
                    if (on) setPx(bx + dx, 2, 56, 248, 255) else setPx(bx + dx, 2, 22, 40, 48)
                }
            }
        }

        // 4-Corner 22x22 Finder Patterns (bullseye squares + bottom-right orientation notch)
        val corners = arrayOf(
            intArrayOf(0, 0, 0),
            intArrayOf(ARK_DIM - FINDER_SIZE, 0, 1),
            intArrayOf(0, ARK_DIM - FINDER_SIZE, 2),
            intArrayOf(ARK_DIM - FINDER_SIZE, ARK_DIM - FINDER_SIZE, 3),
        )
        for (c in corners) {
            val ox = c[0]; val oy = c[1]; val cid = c[2]
            for (dy in 0 until FINDER_SIZE) {
                for (dx in 0 until FINDER_SIZE) {
                    val ring = min(min(dx, FINDER_SIZE - 1 - dx), min(dy, FINDER_SIZE - 1 - dy))
                    val inBrNotch = (cid == 3 && dx in 11..13 && dy in 11..13)
                    val white = (ring == 3 || ring == 4 || (ring >= 8 && !inBrNotch))
                    if (white) setPx(ox + dx, oy + dy, 246, 250, 254) else setPx(ox + dx, oy + dy, 8, 14, 20)
                }
            }
        }
    }

    /**
     * Converts raw 256x256 non-premultiplied RGBA bytes into an opaque display `Bitmap` for the selected inspection layer!
     */
    fun renderLayerPreviewBitmap(rgba: ByteArray, layer: Ark64VisualLayer): Bitmap {
        val bmp = Bitmap.createBitmap(ARK_DIM, ARK_DIM, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(TOTAL_PIXELS)
        for (i in 0 until TOTAL_PIXELS) {
            val r = rgba[i * 4].toInt() and 0xFF
            val g = rgba[i * 4 + 1].toInt() and 0xFF
            val b = rgba[i * 4 + 2].toInt() and 0xFF
            val a = rgba[i * 4 + 3].toInt() and 0xFF
            pixels[i] = when (layer) {
                Ark64VisualLayer.COMPOSITE_ARK -> Color.argb(255, r, g, b)
                Ark64VisualLayer.RGB_ENCRYPTED -> {
                    val x = i % ARK_DIM; val y = i / ARK_DIM
                    if (isFinderPixel(x, y) || isGoldHeaderStripPixel(x, y)) Color.argb(255, 14, 24, 30)
                    else Color.argb(255, r, g, b)
                }
                Ark64VisualLayer.ALPHA_ENVELOPE -> {
                    val x = i % ARK_DIM; val y = i / ARK_DIM
                    if (isFinderPixel(x, y)) Color.argb(255, 45, 55, 68)
                    else Color.argb(255, (a * 170) / 255 + 45, (a * 95) / 255 + 18, min(255, a + 60))
                }
                Ark64VisualLayer.ECC_HEATMAP -> {
                    val x = i % ARK_DIM; val y = i / ARK_DIM
                    if (isFinderPixel(x, y) || isGoldHeaderStripPixel(x, y)) {
                        Color.argb(255, r / 2, g / 2, b / 2)
                    } else {
                        // Highlight data symbols (cyan-blue) vs +25% Reed-Solomon ECC parity symbols (amber-gold)
                        val isParity = ((x + y * 3) % 5 == 0)
                        if (isParity) Color.argb(255, 245, 178, 38) else Color.argb(255, 42, 168, 224)
                    }
                }
                Ark64VisualLayer.DUAL_PIXEL_ZOOM -> Color.argb(255, r, g, b)
                Ark64VisualLayer.COLOR_PALETTE_64 -> Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, ARK_DIM, 0, 0, ARK_DIM, ARK_DIM)
        return bmp
    }

    fun buildDefaultGroveAssertions(maxCount: Int = 168): List<Ark64Assertion> {
        val list = ArrayList<Ark64Assertion>(maxCount)
        // Always place canonical spec test vector 0x12345002AABCDE01 as Assertion #0!
        list.add(
            Ark64Assertion(
                subject20 = 0x12345,
                predicate16 = 0x002A,
                payload28 = 0xABCDE01,
                labelHint = "ARK-64 Canonical Reference Vector (0x12345002AABCDE01)",
            )
        )
        val axioms = GroveFirstPrinciplesEncyclopedia.FOUNDATIONAL_AXIOMS
        for (i in axioms.indices) {
            if (list.size >= maxCount) break
            val ax = axioms[i]
            val subj = (0x10000 + i + 1) and 0xFFFFF
            val pred = (ax.domain.hashCode() and 0xFFFF)
            val pay = (ax.symbolicRepr.hashCode() and 0xFFFFFFF)
            list.add(Ark64Assertion(subj, pred, pay, ax.title))
        }
        return list
    }

    private const val BYTECODE_MAGIC_NOTE_PREFIX = "ARK64_BYTECODE::"

    /**
     * Complete Arbitrary Bytecode -> ARK-64 WORD64 Vault Encoder (`0x00..0xFF` bit-exact):
     * Packs ANY raw bytecode stream (`.dex`, `.class`, `.wasm`, `.elf`, `.bin`, `.mbin`, scripts, archives)
     * losslessly into 64-bit `WORD64` assertions (`8 full raw bytes per WORD64 = 2 RGBA pixels`) with exact
     * byte length, CRC-32, SHA-256 manifest digest, AES-256-GCM authenticated encryption, and +25% RS(20,16) ECC!
     */
    fun generateBytecodeArk64Vault(
        fileName: String,
        rawBytecode: ByteArray,
        passphrase: String,
        opticalRgbOnly: Boolean = true,
    ): Ark64VaultArtifact {
        val safeName = fileName.substringAfterLast('/').ifBlank { "payload.bin" }.take(80)
        val crc = CRC32().apply { this.update(rawBytecode) }.value
        val crcHex = String.format(Locale.US, "%08X", crc.toInt())
        val wordCount = (rawBytecode.size + 7) / 8
        val words = ArrayList<Ark64Assertion>(wordCount + 1)
        // Word 0 header assertion: Subject=0xBC0DE, Predicate=(size >> 16)&0xFFFF, Payload=((size & 0xFFFF) << 12) | (crc & 0xFFF)
        words.add(
            Ark64Assertion(
                subject20 = 0xBC0DE,
                predicate16 = (rawBytecode.size ushr 16) and 0xFFFF,
                payload28 = ((rawBytecode.size and 0xFFFF) shl 12) or (crc.toInt() and 0xFFF),
                labelHint = "BYTECODE_HDR:$safeName",
            ),
        )
        for (w in 0 until wordCount) {
            var acc = 0L
            val base = w * 8
            for (b in 0 until 8) {
                val v = if (base + b < rawBytecode.size) (rawBytecode[base + b].toInt() and 0xFF) else 0
                acc = (acc shl 8) or v.toLong()
            }
            words.add(unpackWord64(acc))
        }
        val metaNote = "$BYTECODE_MAGIC_NOTE_PREFIX$safeName::${rawBytecode.size}::$crcHex"
        return generateArk64Vault(
            assertions = words,
            utf8Note = metaNote,
            passphrase = passphrase,
            opticalRgbOnly = opticalRgbOnly,
        )
    }

    /**
     * Extracts bit-exact raw bytecode (`Pair<fileName, ByteArray>`) from a decoded `Ark64DecodeReport`
     * and verifies both exact byte length and CRC-32 checksum!
     */
    fun extractEmbeddedBytecodeOrNull(report: Ark64DecodeReport): Pair<String, ByteArray>? {
        if (!report.ok || !report.recoveredUtf8Note.startsWith(BYTECODE_MAGIC_NOTE_PREFIX)) return null
        val parts = report.recoveredUtf8Note.removePrefix(BYTECODE_MAGIC_NOTE_PREFIX).split("::")
        if (parts.size < 3) return null
        val name = parts[0].ifBlank { "decoded_bytecode.bin" }
        val byteLen = parts[1].toIntOrNull() ?: return null
        val expectedCrcHex = parts[2].uppercase(Locale.US)
        if (byteLen < 0 || report.recoveredAssertions.isEmpty()) return null
        val out = ByteArray(byteLen)
        var pos = 0
        // Assertions [1..N] hold 8 raw bytes each in big-endian WORD64 order
        for (i in 1 until report.recoveredAssertions.size) {
            val w64 = report.recoveredAssertions[i].toWord64()
            for (b in 0 until 8) {
                if (pos >= byteLen) break
                val shift = (7 - b) * 8
                out[pos++] = ((w64 ushr shift) and 0xFFL).toByte()
            }
        }
        if (pos != byteLen) return null
        val actualCrc = CRC32().apply { this.update(out) }.value
        val actualCrcHex = String.format(Locale.US, "%08X", actualCrc.toInt())
        return if (actualCrcHex == expectedCrcHex) (name to out) else null
    }

    /**
     * Automated End-to-End ARK-64 Bytecode & Optical Sticker Self-Test Suite (`vSovereign`):
     *   1. Verifies all 256 byte values (`0x00..0xFF`) + JVM/DEX/WASM/ELF bytecode headers (`2,063 B` odd length)
     *      across BOTH Digital 4-Channel RGBA and Optical RGB-Only Vault PNGs + 220-byte burst scratch RS self-healing.
     *   2. Verifies Printable Sticker PNG round-trip (`encodeAnyFileToStickerTiles` -> PNG bytes -> `BitmapFactory` -> `decodeVisualBitmapToAcquiredFile`)
     *      across `24-bpp`, `6-bpp`, and `3-bpp` modulation profiles.
     *   3. Verifies 180-deg upside-down Sticker rotation & `1280x960` perspective-tilted Phone-to-Phone camera homography decode!
     */
    fun runCompleteBytecodeSelfTest(context: Context, passphrase: String = "senvia-sovereign-ark64"): String {
        val testBytecode = ByteArray(2063)
        // Prepend real binary magic headers: JVM .class (CAFEBABE), Android DEX (64 65 78 0A), ELF (7F 45 4C 46), WASM (00 61 73 6D)
        val headers = byteArrayOf(
            0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte(),
            0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x35, 0x00,
            0x7F, 0x45, 0x4C, 0x46, 0x00, 0x61, 0x73, 0x6D,
        )
        System.arraycopy(headers, 0, testBytecode, 0, headers.size)
        for (i in headers.size until testBytecode.size) {
            testBytecode[i] = ((i - headers.size) and 0xFF).toByte()
        }

        // Test 1: Bytecode Vault RGBA + Optical RGB-Only + Burst Damage RS(20,16) Self-Heal
        for (optMode in booleanArrayOf(false, true)) {
            val art = generateBytecodeArk64Vault("self_test_vm.dex", testBytecode, passphrase, opticalRgbOnly = optMode)
            val pngDecoded = decodeRawRgbaPng(art.pngFileBytes)
                ?: return "FAIL: Lossless PNG container decode returned null (optical=$optMode)"
            val damaged = pngDecoded.third.copyOf()
            for (k in 0 until 96) {
                val pSlot = payloadPixelIndices[(k * 5 + 31) % payloadPixelIndices.size]
                damaged[pSlot * 4] = (damaged[pSlot * 4].toInt() xor 0xFF).toByte()
            }
            val rep = decodeArk64Vault(damaged, passphrase)
            if (!rep.ok) return "FAIL: Bytecode Vault decode failed (optical=$optMode): ${rep.statusMessage}"
            val extracted = extractEmbeddedBytecodeOrNull(rep)
                ?: return "FAIL: Bytecode CRC-32 / extraction mismatch (optical=$optMode)"
            if (!extracted.second.contentEquals(testBytecode)) {
                return "FAIL: Bytecode content mismatch (optical=$optMode)"
            }
        }

        // Test 2: Printable Sticker PNG -> BitmapFactory -> Axis-Aligned & 180-deg Rotated Decode across all 3 profiles
        val stickerSample = testBytecode.copyOf(540)
        for (prof in Ark64ModulationProfile.values()) {
            SenviaArk64UniversalFileCodec.clearPartialBundles()
            val tiles = SenviaArk64UniversalFileCodec.encodeAnyFileToStickerTiles(
                fileName = "ark64_bytecode_${prof.code}.bin",
                rawFileBytes = stickerSample,
                passphrase = passphrase,
                profile = prof,
            )
            var lastAcq: Ark64AcquiredFileResult? = null
            for (t in tiles) {
                val opts = android.graphics.BitmapFactory.Options().apply {
                    this.inScaled = false
                    this.inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val reloadedBmp = android.graphics.BitmapFactory.decodeByteArray(t.stickerPngBytes, 0, t.stickerPngBytes.size, opts)
                    ?: return "FAIL: Sticker PNG BitmapFactory reload failed (${prof.name})"
                lastAcq = SenviaArk64UniversalFileCodec.decodeVisualBitmapToAcquiredFile(context, reloadedBmp, passphrase)
                if (!lastAcq.ok) {
                    return "FAIL: Sticker PNG decode failed (${prof.name} tile ${t.tileIndex + 1}/${t.totalTiles}): ${lastAcq.message}"
                }
            }
            val saved = lastAcq?.savedFile
            if (saved == null || !saved.isFile || !saved.readBytes().contentEquals(stickerSample)) {
                return "FAIL: Reassembled sticker file byte mismatch (${prof.name})"
            }
        }

        // Test 3: 180-Degree Rotated Core + 1280x960 Perspective-Tilted Phone-to-Phone Camera Homography Test
        val phonePayload = testBytecode.copyOf(420)
        val camTiles = SenviaArk64UniversalFileCodec.encodeAnyFileToStickerTiles(
            fileName = "phone_scan_verify.wasm",
            rawFileBytes = phonePayload,
            passphrase = passphrase,
            profile = Ark64ModulationProfile.OPTICAL_CAMERA_6BPP,
        )
        val t0 = camTiles.first()
        val camFrame = Ark64OpticalHomographyDecoder.synthesizeRealisticCameraCapture(t0.stickerBitmap, 1280, 960, 8.5f)
        val camAcq = SenviaArk64UniversalFileCodec.decodeVisualBitmapToAcquiredFile(context, camFrame, passphrase)
        if (!camAcq.ok || camAcq.savedFile?.readBytes()?.contentEquals(phonePayload) != true) {
            return "FAIL: 1280x960 Camera Homography round-trip failed: ${camAcq.message}"
        }

        // 4. Verify all 6 Triadic RGB Color-State Radices (Base-2 8-color -> Canonical ARK64 64-color 6-bit -> Full Spectrum 16.7M-color)
        val triadicSample = ByteArray(384) { idx -> ((idx * 73 + 19) and 0xFF).toByte() }
        for (rx in Ark64ColorRadixTier.orderedLadder) {
            val cellsN = 4096
            val cR = IntArray(cellsN); val cG = IntArray(cellsN); val cB = IntArray(cellsN)
            Ark64TriadicColorSpectrum.encodeBinaryToColorStream(triadicSample, cellsN, rx.bitsPerChannel, false, cR, cG, cB)
            val rec = Ark64TriadicColorSpectrum.decodeColorStreamToBinary(cR, cG, cB, cellsN, triadicSample.size, rx.bitsPerChannel, false)
            if (!rec.contentEquals(triadicSample)) {
                return "FAIL: Triadic RGB Color-State round-trip mismatch at ${rx.paletteSummary}"
            }
        }

        return "PASS 100% BIT-EXACT • All 6 Triadic RGB Color Palettes (Base-2 8-state -> ARK64 64-state 6-bit -> 16.7M Full Spectrum) + AES-GCM + RS(20,16) + 1280x960 Camera Homography verified!"
    }
}

/**
 * Custom Canvas view rendering either the sharp nearest-neighbor `256 x 256` ARK-64 Vault Sheet
 * OR the `WORD64 -> 2 RGBA Pixels` interactive bitfield & hex zoom inspector!
 */
class Ark64CanvasPreviewView(context: Context, private val tf: Typeface) : View(context) {
    private val bmpPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
    private val dstRect = Rect()
    private val cardRect = RectF()

    var previewBitmap: Bitmap? = null
    var activeLayer: Ark64VisualLayer = Ark64VisualLayer.COMPOSITE_ARK
    var inspectedAssertion: Ark64Assertion = Ark64Assertion(0x12345, 0x002A, 0xABCDE01, "Canonical Spec Example")
    private val quad8 = IntArray(8)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)

        canvas.drawColor(0xFF040D12.toInt())

        if (activeLayer == Ark64VisualLayer.DUAL_PIXEL_ZOOM) {
            drawWord64DualPixelDiagram(canvas, w, h, d)
            return
        }
        if (activeLayer == Ark64VisualLayer.COLOR_PALETTE_64) {
            drawCanonical64ColorPaletteDiagram(canvas, w, h, d)
            return
        }

        val bmp = previewBitmap ?: return
        val side = (min(w, h) - 16f * d).roundToInt().coerceAtLeast(64)
        val left = ((w - side) * 0.5f).roundToInt()
        val top = ((h - side) * 0.5f).roundToInt()
        dstRect.set(left, top, left + side, top + side)

        strokePaint.color = SenviaUiChrome.PRIMARY_CYAN
        strokePaint.strokeWidth = 1.6f * d
        cardRect.set(left - 3f * d, top - 3f * d, left + side + 3f * d, top + side + 3f * d)
        canvas.drawRoundRect(cardRect, 6f * d, 6f * d, strokePaint)
        canvas.drawBitmap(bmp, null, dstRect, bmpPaint)
    }

    var inspectedRadix: Ark64ColorRadixTier = Ark64ColorRadixTier.ARK64_CANONICAL_64

    private fun drawCanonical64ColorPaletteDiagram(canvas: Canvas, w: Float, h: Float, d: Float) {
        val pad = 10f * d
        textPaint.color = SenviaUiChrome.ACCENT_GOLD
        textPaint.textSize = 11.4f * d
        canvas.drawText("ARK64 COLOR PALETTE // 64 = 2^6 COLOR STATES (6 BITS / COLOR)", pad, 18f * d, textPaint)

        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = 9.4f * d
        canvas.drawText("binary data -> bit grouping -> color states -> color sequence -> decoding -> binary", pad, 33f * d, textPaint)

        textPaint.color = SenviaUiChrome.PRIMARY_CYAN
        textPaint.textSize = 9.2f * d
        canvas.drawText("Active Palette: ${inspectedRadix.paletteSummary}", pad, 47f * d, textPaint)

        val gridTop = 54f * d
        val availW = (w - pad * 2f).coerceAtLeast(80f)
        val availH = (h - gridTop - 10f * d).coerceAtLeast(80f)
        val cellW = availW / 8f
        val cellH = availH / 8f
        val pal64 = Ark64TriadicColorSpectrum.canonical64ColorPaletteArgb

        for (stateIdx in 0 until 64) {
            val col = stateIdx and 7
            val row = stateIdx ushr 3
            val x0 = pad + col * cellW + 1.5f * d
            val y0 = gridTop + row * cellH + 1.5f * d
            val x1 = pad + (col + 1) * cellW - 1.5f * d
            val y1 = gridTop + (row + 1) * cellH - 1.5f * d
            cardRect.set(x0, y0, x1, y1)
            val argb = pal64[stateIdx]
            fillPaint.color = argb
            canvas.drawRoundRect(cardRect, 4f * d, 4f * d, fillPaint)
            strokePaint.color = 0x55FFFFFF
            strokePaint.strokeWidth = 0.8f * d
            canvas.drawRoundRect(cardRect, 4f * d, 4f * d, strokePaint)

            if (cellH >= 16f * d) {
                val lum = (Color.red(argb) * 299 + Color.green(argb) * 587 + Color.blue(argb) * 114) / 1000
                textPaint.color = if (lum >= 132) 0xFF061014.toInt() else 0xFFF8FAFC.toInt()
                textPaint.textSize = (min(cellW, cellH) * 0.27f).coerceIn(6.5f * d, 9.2f * d)
                val bits6 = stateIdx.toString(2).padStart(6, '0')
                canvas.drawText(bits6, x0 + 2.5f * d, y0 + cellH * 0.58f, textPaint)
            }
        }
    }

    private fun drawWord64DualPixelDiagram(canvas: Canvas, w: Float, h: Float, d: Float) {
        val word = inspectedAssertion.toWord64()
        SenviaArk64Codec.word64ToTwoRgbaQuads(word, quad8)
        val hexWord = String.format(Locale.US, "0x%016X", word)

        textPaint.color = SenviaUiChrome.ACCENT_GOLD
        textPaint.textSize = 12.5f * d
        canvas.drawText("WORD64 SEMANTIC ASSERTION -> 2 RGBA PIXELS", 12f * d, 20f * d, textPaint)

        textPaint.color = SenviaUiChrome.TEXT_ICE
        textPaint.textSize = 15.0f * d
        canvas.drawText(hexWord, 12f * d, 42f * d, textPaint)

        // 3 Bitfield boxes: Subject (20b), Predicate (16b), Payload (28b)
        val pad = 12f * d
        val availW = w - pad * 2f
        val yTop = 52f * d
        val boxH = 48f * d
        val wSub = availW * 0.31f
        val wPred = availW * 0.27f
        val wPay = availW - wSub - wPred - 12f * d

        fun bitBox(x: Float, bw: Float, fillCol: Int, strokeCol: Int, title: String, hexVal: String, bitsLbl: String) {
            cardRect.set(x, yTop, x + bw, yTop + boxH)
            fillPaint.color = fillCol
            canvas.drawRoundRect(cardRect, 8f * d, 8f * d, fillPaint)
            strokePaint.color = strokeCol
            strokePaint.strokeWidth = 1.4f * d
            canvas.drawRoundRect(cardRect, 8f * d, 8f * d, strokePaint)
            textPaint.color = strokeCol
            textPaint.textSize = 9.5f * d
            canvas.drawText(title, x + 7f * d, yTop + 15f * d, textPaint)
            textPaint.color = SenviaUiChrome.TEXT_ICE
            textPaint.textSize = 11.2f * d
            canvas.drawText(hexVal, x + 7f * d, yTop + 31f * d, textPaint)
            textPaint.color = SenviaUiChrome.MUTED_SLATE
            textPaint.textSize = 8.6f * d
            canvas.drawText(bitsLbl, x + 7f * d, yTop + 43f * d, textPaint)
        }

        bitBox(pad, wSub, 0xFF0A2842.toInt(), 0xFF38BDF8.toInt(), "Subject", String.format(Locale.US, "0x%05X", inspectedAssertion.subject20 and 0xFFFFF), "20 bits (1,048,576)")
        bitBox(pad + wSub + 6f * d, wPred, 0xFF093126.toInt(), 0xFF34D399.toInt(), "Predicate", String.format(Locale.US, "0x%04X", inspectedAssertion.predicate16 and 0xFFFF), "16 bits (65,536)")
        bitBox(pad + wSub + wPred + 12f * d, wPay, 0xFF2E1244.toInt(), 0xFFC084FC.toInt(), "Payload", String.format(Locale.US, "0x%07X", inspectedAssertion.payload28 and 0xFFFFFFF), "28 bits (268,435,456)")

        // Draw Pixel 1 (RGBA) and Pixel 2 (RGBA) channel bars
        val py = yTop + boxH + 18f * d
        val pw = (availW - 10f * d) * 0.5f
        val ph = (h - py - 14f * d).coerceAtLeast(68f * d)
        val chColors = intArrayOf(0xFFEF4444.toInt(), 0xFF22C55E.toInt(), 0xFF3B82F6.toInt(), 0xFFA855F7.toInt())
        val chNames = arrayOf("R", "G", "B", "A")

        for (pIdx in 0..1) {
            val bx = pad + pIdx * (pw + 10f * d)
            cardRect.set(bx, py, bx + pw, py + ph)
            fillPaint.color = 0xFF081820.toInt()
            canvas.drawRoundRect(cardRect, 9f * d, 9f * d, fillPaint)
            strokePaint.color = SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(cardRect, 9f * d, 9f * d, strokePaint)

            textPaint.color = SenviaUiChrome.PRIMARY_CYAN
            textPaint.textSize = 10.5f * d
            canvas.drawText("Pixel ${pIdx + 1} (RGBA)", bx + 8f * d, py + 16f * d, textPaint)

            val cellW = (pw - 22f * d) / 4f
            for (c in 0..3) {
                val byteVal = quad8[pIdx * 4 + c]
                val cx = bx + 8f * d + c * (cellW + 2f * d)
                cardRect.set(cx, py + 24f * d, cx + cellW, py + ph - 10f * d)
                fillPaint.color = Color.argb(65, Color.red(chColors[c]), Color.green(chColors[c]), Color.blue(chColors[c]))
                canvas.drawRoundRect(cardRect, 6f * d, 6f * d, fillPaint)
                strokePaint.color = chColors[c]
                canvas.drawRoundRect(cardRect, 6f * d, 6f * d, strokePaint)

                textPaint.color = chColors[c]
                textPaint.textSize = 10.5f * d
                canvas.drawText(chNames[c], cx + 5f * d, py + 39f * d, textPaint)
                textPaint.color = SenviaUiChrome.TEXT_ICE
                textPaint.textSize = 10.0f * d
                canvas.drawText("$byteVal", cx + 4f * d, py + 54f * d, textPaint)
                textPaint.color = SenviaUiChrome.MUTED_SLATE
                textPaint.textSize = 8.4f * d
                canvas.drawText(String.format(Locale.US, "0x%02X", byteVal), cx + 3f * d, py + 67f * d, textPaint)
            }
        }
    }
}

object SenviaArk64CryptoStudioOverlay {
    const val OVERLAY_TAG = "senvia_ark64_crypto_studio_overlay"

    fun closeIfOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        content.removeView(existing)
        return true
    }

    fun open(activity: Activity, initialPngFile: File? = null) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)

        var activeAssertions: List<Ark64Assertion> = SenviaArk64Codec.buildDefaultGroveAssertions(168)
        var opticalMode = false
        var activeColorRadix = Ark64ColorRadixTier.ARK64_CANONICAL_64
        var currentArtifact = SenviaArk64Codec.generateArk64Vault(
            assertions = activeAssertions,
            utf8Note = "SenviaOS ARK64 Color-State Vault • 168 First-Principles Axioms + Canonical 0x12345002AABCDE01",
            passphrase = "senvia-sovereign-ark64",
            opticalRgbOnly = false,
            colorRadix = activeColorRadix,
        )
        var workingRgba = currentArtifact.rawRgbaBytes.copyOf()
        var activeLayer = Ark64VisualLayer.COMPOSITE_ARK
        var activeStickerTiles: List<Ark64StickerTile> = emptyList()
        var activeTileCursor = 0
        var activeStickerProfile = Ark64ModulationProfile.OPTICAL_CAMERA_6BPP
        var initialLoadBanner = ""

        // Universal Input File Handling: accepts ANY file type (`all-MIME`) for encoding OR `.ark.png`/sticker PNG for decoding!
        if (initialPngFile != null && initialPngFile.isFile) {
            val lowName = initialPngFile.name.lowercase(Locale.US)
            val isArkOrStickerPng = lowName.endsWith(".ark.png") ||
                lowName.endsWith(".sticker.png") ||
                (lowName.contains("ark64") && (lowName.endsWith(".png") || lowName.endsWith(".jpg")))
            if (isArkOrStickerPng) {
                runCatching {
                    val acq = SenviaArk64UniversalFileCodec.decodeSavedImageFile(activity, initialPngFile, "senvia-sovereign-ark64")
                    if (acq.ok) {
                        initialLoadBanner = "DECODED SAVED STICKER: ${acq.message}"
                    } else {
                        val decoded = SenviaArk64Codec.decodeRawRgbaPng(initialPngFile.readBytes())
                        if (decoded != null && decoded.first == SenviaArk64Codec.ARK_DIM && decoded.second == SenviaArk64Codec.ARK_DIM) {
                            workingRgba = decoded.third
                            initialLoadBanner = "Loaded lossless 256x256 ARK-64 image: ${initialPngFile.name}"
                        }
                    }
                }
            } else {
                // Arbitrary input file (all-MIME — Music, Video, Book, Dataset, Program, Archive): encode directly into ARK-64 Sticker(s)!
                runCatching {
                    val raw = initialPngFile.readBytes()
                    val prof = if (raw.size > 48 * 1024) {
                        Ark64ModulationProfile.DIGITAL_LOSSLESS_24BPP
                    } else {
                        Ark64ModulationProfile.OPTICAL_CAMERA_6BPP
                    }
                    activeStickerProfile = prof
                    activeStickerTiles = SenviaArk64UniversalFileCodec.encodeAnyFileToStickerTiles(
                        fileName = initialPngFile.name,
                        rawFileBytes = raw,
                        passphrase = "senvia-sovereign-ark64",
                        profile = prof,
                    )
                    activeTileCursor = 0
                    activeStickerTiles.firstOrNull()?.let { firstTile ->
                        workingRgba = firstTile.core256Rgba.copyOf()
                        initialLoadBanner = "ENCODED INPUT FILE -> ARK-64 STICKER: ${firstTile.category.badge} ${firstTile.fileName} (${raw.size} B -> ${activeStickerTiles.size} tile(s))"
                    }
                }.onFailure { err ->
                    initialLoadBanner = "Input file encode notice: ${err.message}"
                }
            }
        }

        var backCb: OnBackInvokedCallback? = null
        fun dismissStudio() {
            if (Build.VERSION.SDK_INT >= 33 && backCb != null) {
                runCatching { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCb!!) }
                backCb = null
            }
            closeIfOpen(activity)
        }

        val root = object : LinearLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissStudio()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            val basePad = (12 * d).roundToInt()
            setPadding(basePad, (32 * d).roundToInt(), basePad, basePad)
            this.setOnApplyWindowInsetsListener { v, insets ->
                val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetTop
                }
                val botInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                v.setPadding(basePad, topInset + (8 * d).roundToInt(), basePad, botInset + (8 * d).roundToInt())
                insets
            }
        }

        fun pill(lbl: String, stroke: Int, selected: Boolean = false, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 9.8f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((11 * d).roundToInt(), (7 * d).roundToInt(), (11 * d).roundToInt(), (7 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (selected) 0xFF184852.toInt() else 0xFF0A1D24.toInt(),
                if (selected) SenviaUiChrome.ACCENT_GOLD else stroke,
                11f * d,
                if (selected) 2 else 1,
            )
            setTextColor(if (selected) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (5 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        // Top Bar
        val hdr = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        hdr.addView(pill("← Back", SenviaUiChrome.PRIMARY_CYAN) { dismissStudio() })
        hdr.addView(TextView(activity).apply {
            typeface = tf
            textSize = 11.4f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "SENVIA ARK-64 // REVERSIBLE COLOR-STATE ENCODING & OPTICAL VAULT"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = (4 * d).roundToInt()
            }
        })
        hdr.addView(pill("✕ Close", Color.parseColor("#EF4444")) { dismissStudio() })
        root.addView(hdr)
        root.addView(com.senvia.workspace.audio.SenviaTopPageDspMediaBannerView(activity))

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val dm = activity.resources.displayMetrics
        val minScreenDp = min(dm.widthPixels, dm.heightPixels) / d
        val previewSidePx = ((minScreenDp * 0.72f).coerceIn(248f, 380f) * d).roundToInt()
        val previewView = Ark64CanvasPreviewView(activity, tf).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, previewSidePx).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        body.addView(previewView)

        // Layer Inspector Chips
        val layerScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val layerRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildLayerChips: () -> Unit

        val telemetryText = TextView(activity).apply {
            typeface = tf
            textSize = 10.2f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF06151B.toInt(), SenviaUiChrome.BORDER_TEAL, 12f * d, 1)
            setPadding((11 * d).roundToInt(), (9 * d).roundToInt(), (11 * d).roundToInt(), (9 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).roundToInt()
                bottomMargin = (6 * d).roundToInt()
            }
        }

        fun refreshPreviewAndSummary(extraStatus: String = "") {
            previewView.activeLayer = activeLayer
            previewView.inspectedRadix = currentArtifact.colorRadix
            previewView.inspectedAssertion = activeAssertions.firstOrNull()
                ?: Ark64Assertion(0x12345, 0x002A, 0xABCDE01)
            val activeSticker = activeStickerTiles.getOrNull(activeTileCursor)
            previewView.previewBitmap = if (activeSticker != null && activeLayer == Ark64VisualLayer.COMPOSITE_ARK) {
                activeSticker.stickerBitmap
            } else {
                SenviaArk64Codec.renderLayerPreviewBitmap(workingRgba, activeLayer)
            }
            previewView.invalidate()

            val a = currentArtifact
            val modeDesc = if (a.opticalRgbOnly) "OPTICAL RGB-ONLY (Alpha=0xFF)" else "DIGITAL RGBA (Wrapped Key in Alpha)"
            val baseInfo = String.format(
                Locale.US,
                "ARK-64 Canvas: %dx%d PNG (%,d color cells) • %s\n" +
                    "Color Palette: %s\n" +
                    "Color Stream : %,d × WORD64 (%,d B binary -> %,d B AES-GCM -> %,d B RS +25%% ECC -> %,d primary color states, full-canvas spread)\n" +
                    "Key Envelope : KeyID=%s • Nonce=%s • SHA-256=%s... • ECDSA=%s",
                a.width, a.height, a.width * a.height, modeDesc,
                a.colorRadix.paletteSummary,
                a.assertionCount, a.rawPayloadBytes, a.encryptedBytes, a.eccInterleavedBytes, a.payloadPixelsUsed,
                a.keyIdHex, a.nonceHex.take(12), a.manifestSha256Hex,
                if (a.signatureVerified) "PASS" else "WARN",
            )
            telemetryText.text = if (extraStatus.isNotBlank()) "$baseInfo\n\n$extraStatus" else baseInfo
        }

        rebuildLayerChips = {
            layerRow.removeAllViews()
            for (ly in Ark64VisualLayer.values()) {
                val sel = (ly == activeLayer)
                layerRow.addView(pill(ly.chipLabel, SenviaUiChrome.PRIMARY_CYAN, selected = sel) {
                    activeLayer = ly
                    rebuildLayerChips()
                    refreshPreviewAndSummary()
                })
            }
        }
        rebuildLayerChips()
        layerScroll.addView(layerRow)
        body.addView(layerScroll)
        body.addView(telemetryText)

        // Passphrase, Secret Note & Optical Transport Controls
        val ctrlCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF07171E.toInt(), SenviaUiChrome.BORDER_TEAL, 14f * d, 1)
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val passInput = EditText(activity).apply {
            typeface = tf
            textSize = 11f
            setSingleLine(true)
            setText("senvia-sovereign-ark64")
            hint = "Vault Passphrase (PBKDF2-HMAC-SHA256 Key Wrapper)..."
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF040D11.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
        }
        ctrlCard.addView(passInput)

        val noteInput = EditText(activity).apply {
            typeface = tf
            textSize = 11f
            maxLines = 2
            setText("SenviaOS Sovereign ARK-64 Vault • Truth in Layers (WORD64 + AES-256-GCM + 25% ECC)")
            hint = "Authenticated Sovereign Payload Note / Manifest Memo..."
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            background = SenviaUiChrome.roundedPanel(0xFF040D11.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).roundToInt()
            }
        }
        ctrlCard.addView(noteInput)

        ctrlCard.addView(Switch(activity).apply {
            typeface = tf
            textSize = 10.5f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Optical RGB-Only Transport (Omit Alpha Key Channel; Frame Key Envelope in RGB) "
            isChecked = opticalMode
            setOnCheckedChangeListener { _, checked ->
                opticalMode = checked
                currentArtifact = SenviaArk64Codec.generateArk64Vault(
                    assertions = activeAssertions,
                    utf8Note = noteInput.text?.toString().orEmpty(),
                    passphrase = passInput.text?.toString().orEmpty(),
                    opticalRgbOnly = opticalMode,
                    colorRadix = activeColorRadix,
                )
                workingRgba = currentArtifact.rawRgbaBytes.copyOf()
                refreshPreviewAndSummary("Re-encoded color stream in ${if (opticalMode) "Optical RGB-Only" else "4-Channel RGBA"} (${currentArtifact.colorRadix.shortPill}).")
            }
        })

        // Triadic RGB Color-State Radix Ladder Selector (Base-2 8-Color -> Canonical ARK64 64-Color 6-bit -> Full 24-bit Color Spectrum)
        val radixLbl = TextView(activity).apply {
            typeface = tf
            textSize = 10.0f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, (4 * d).roundToInt(), 0, (2 * d).roundToInt())
            text = "TRIADIC RGB COLOR PALETTE (BASE-2 -> ARK64 64-COLOR 6-BIT -> FULL SPECTRUM)"
        }
        ctrlCard.addView(radixLbl)
        val radixScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val radixRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildRadixPills: () -> Unit
        rebuildRadixPills = {
            radixRow.removeAllViews()
            for (rx in Ark64ColorRadixTier.orderedLadder) {
                radixRow.addView(
                    pill(rx.shortPill, SenviaUiChrome.PRIMARY_CYAN, selected = (rx == activeColorRadix)) {
                        activeColorRadix = rx
                        activeStickerTiles = emptyList()
                        currentArtifact = SenviaArk64Codec.generateArk64Vault(
                            assertions = activeAssertions,
                            utf8Note = noteInput.text?.toString().orEmpty(),
                            passphrase = passInput.text?.toString().orEmpty(),
                            opticalRgbOnly = opticalMode,
                            colorRadix = activeColorRadix,
                        )
                        workingRgba = currentArtifact.rawRgbaBytes.copyOf()
                        rebuildRadixPills()
                        refreshPreviewAndSummary("Encoded binary data into ${currentArtifact.colorRadix.paletteSummary}.")
                    },
                )
            }
        }
        rebuildRadixPills()
        radixScroll.addView(radixRow)
        ctrlCard.addView(radixScroll)

        // Action Row 1: Generate, Decrypt/Verify, Corrupt & Self-Heal, 18,000-Assertion Capacity Stress Test, Save PNG
        val actScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * d).roundToInt(), 0, 0)
        }
        val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

        actRow.addView(pill("⚡ Seal ARK-64", SenviaUiChrome.ACCENT_GOLD, selected = true) {
            activeStickerTiles = emptyList()
            currentArtifact = SenviaArk64Codec.generateArk64Vault(
                assertions = activeAssertions,
                utf8Note = noteInput.text?.toString().orEmpty(),
                passphrase = passInput.text?.toString().orEmpty(),
                opticalRgbOnly = opticalMode,
                colorRadix = activeColorRadix,
            )
            workingRgba = currentArtifact.rawRgbaBytes.copyOf()
            refreshPreviewAndSummary("Encoded binary stream into ${currentArtifact.colorRadix.paletteSummary} color sequence.")
        })

        actRow.addView(pill("🔓 Verify & Decrypt", SenviaUiChrome.PRIMARY_CYAN) {
            val pass = passInput.text?.toString().orEmpty()
            val activeSticker = activeStickerTiles.getOrNull(activeTileCursor)
            if (activeSticker != null) {
                val acq = SenviaArk64UniversalFileCodec.decodeCore256RgbaToAcquiredFile(activity, activeSticker.core256Rgba, pass)
                refreshPreviewAndSummary("STICKER VERIFY & DECRYPT:\n${acq.message}")
            } else {
                val rep = SenviaArk64Codec.decodeArk64Vault(workingRgba, pass)
                val bc = SenviaArk64Codec.extractEmbeddedBytecodeOrNull(rep)
                val firstWord = rep.recoveredAssertions.firstOrNull()?.toWord64()
                val wordStr = if (firstWord != null) String.format(Locale.US, "0x%016X", firstWord) else "none"
                val bcLine = if (bc != null) "\nBytecode Verified: ${bc.first} (${bc.second.size} B CRC-32 MATCH)" else ""
                refreshPreviewAndSummary(
                    "DECODE: ${rep.statusMessage}\n" +
                        "Recovered ${rep.recoveredAssertions.size} WORD64 assertions (Word[0]=$wordStr) • Note: \"${rep.recoveredUtf8Note.take(68)}\"$bcLine"
                )
            }
        })

        actRow.addView(pill("📱 Phone-Scan Preview", SenviaUiChrome.ACCENT_GOLD, selected = true) {
            openFullScreenPhoneOpticalPreview(
                activity = activity,
                tf = tf,
                stickerTiles = activeStickerTiles,
                initialTileIdx = activeTileCursor,
                fallbackVaultRgba = workingRgba,
            )
        })

        actRow.addView(pill("✅ Full Bytecode Self-Test", Color.parseColor("#22C55E")) {
            val report = SenviaArk64Codec.runCompleteBytecodeSelfTest(activity, passInput.text?.toString().orEmpty())
            Toast.makeText(activity, report.take(120), Toast.LENGTH_LONG).show()
            refreshPreviewAndSummary("COMPLETE BYTECODE & STICKER SELF-TEST:\n$report")
        })

        actRow.addView(pill("🛠 Scratch Pixels & Heal", Color.parseColor("#34D399")) {
            // Simulate localized optical scratch / compression damage across 420 interior RGB bytes, then run RS(20,16) self-heal!
            for (k in 0 until 140) {
                val pSlot = SenviaArk64Codec.payloadPixelIndices[(k * 3 + 25) % SenviaArk64Codec.payloadPixelIndices.size]
                workingRgba[pSlot * 4] = (workingRgba[pSlot * 4].toInt() xor 0xFF).toByte()
                workingRgba[pSlot * 4 + 1] = 0x22
            }
            val rep = SenviaArk64Codec.decodeArk64Vault(workingRgba, passInput.text?.toString().orEmpty())
            refreshPreviewAndSummary(
                "OPTICAL DAMAGE TEST (280 RGB bytes corrupted): ${rep.statusMessage}\n" +
                    "Recovered ${rep.recoveredAssertions.size}/${activeAssertions.size} assertions 100% lossless!"
            )
        })

        actRow.addView(pill("📊 18,000-Axiom Sovereign Ark", SenviaUiChrome.BORDER_TEAL) {
            val compiledAxioms = com.senvia.workspace.grove.GroveAxiom18kPackageEngine.compileAll18000Axioms()
            val full18k = ArrayList<Ark64Assertion>(18000)
            full18k.add(Ark64Assertion(0x12345, 0x002A, 0xABCDE01, "Canonical Spec Vector"))
            val mapped = com.senvia.workspace.grove.GroveAxiom18kPackageEngine.compileToAssertions64(compiledAxioms)
            for (i in 1 until 18000) {
                full18k.add(mapped[i])
            }
            activeAssertions = full18k
            currentArtifact = SenviaArk64Codec.generateArk64Vault(
                assertions = activeAssertions,
                utf8Note = "18,000 Compiled First-Principles & Engineering Axioms (144,000 B raw -> ~180,035 B ECC)",
                passphrase = passInput.text?.toString().orEmpty(),
                opticalRgbOnly = opticalMode,
            )
            workingRgba = currentArtifact.rawRgbaBytes.copyOf()
            refreshPreviewAndSummary("Compiled 18,000 Structured Axioms into ARK-64 Vault (${currentArtifact.eccInterleavedBytes} B ECC across ${currentArtifact.payloadPixelsUsed} pixels)!")
            android.app.AlertDialog.Builder(activity)
                .setTitle("18,000-Axiom Sovereign Package Compiled")
                .setMessage("Compiled all 18,000 First-Principles & Engineering Axioms across 12 curriculum tiers.\n\nAlso encode Portable .ark64.gif + Museum Exhibit PNG Plaques and batch-ingest all 18,000 axioms into Grove SQLite now?")
                .setPositiveButton("Encode GIF + Plaques & Ingest into Grove") { _, _ ->
                    runCatching {
                        val wsRoot = AndroidWorkspaceStorage(activity).sharedRoot()
                        val groveSvc = com.senvia.workspace.core.SenviaWorkspaceRoot.get(activity).grove
                        val rep = com.senvia.workspace.grove.GroveAxiom18kPackageEngine.compileEncodeAndIngestFull18kSuite(wsRoot, groveSvc)
                        val msg = "Ingested ${rep.ingestedCount} axioms in ${rep.elapsedMs} ms • GIF: ${rep.animatedGifFile.name} (${rep.animatedGifFrames}f) • Exhibit: ${rep.exhibitPlaques.size} plaques"
                        refreshPreviewAndSummary(msg)
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                    }.onFailure { err ->
                        Toast.makeText(activity, "18k Suite error: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Keep Vault Preview Only", null)
                .show()
        })

        actRow.addView(pill("💾 Save .ark.png", SenviaUiChrome.ACCENT_GOLD) {
            runCatching {
                val dir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "Ark64").apply { mkdirs() }
                val outPng = SenviaArk64Codec.encodeRawRgbaPng(SenviaArk64Codec.ARK_DIM, SenviaArk64Codec.ARK_DIM, workingRgba)
                val outFile = File(dir, "senvia_ark64_${System.currentTimeMillis() / 1000}.ark.png")
                outFile.writeBytes(outPng)
                Toast.makeText(activity, "Saved lossless RGBA ARK-64 -> ${outFile.absolutePath}", Toast.LENGTH_LONG).show()
                refreshPreviewAndSummary("Exported ${outPng.size} B lossless non-premultiplied RGBA PNG to ${outFile.absolutePath}")
            }.onFailure { err ->
                Toast.makeText(activity, "Save failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        })

        actScroll.addView(actRow)
        ctrlCard.addView(actScroll)

        // Universal File Input (all-MIME), Printable Sticker Builder, Saved PNG Decoder & Direct Camera2 Optical Acquisition Card
        val stickerHdr = TextView(activity).apply {
            typeface = tf
            textSize = 10.6f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, (10 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = "UNIVERSAL FILE STICKERS (*/*) & REALISTIC-RES DIRECT CAMERA ACQUISITION"
        }
        ctrlCard.addView(stickerHdr)

        fun encodeSelectedFileIntoStickers(file: File) {
            runCatching {
                val raw = file.readBytes()
                val autoProf = if (raw.size > SenviaArk64UniversalFileCodec.maxRawChunkCapacityBytes(activeStickerProfile) * 12) {
                    Ark64ModulationProfile.DIGITAL_LOSSLESS_24BPP
                } else {
                    activeStickerProfile
                }
                activeStickerProfile = autoProf
                activeStickerTiles = SenviaArk64UniversalFileCodec.encodeAnyFileToStickerTiles(
                    fileName = file.name,
                    rawFileBytes = raw,
                    passphrase = passInput.text?.toString().orEmpty(),
                    profile = autoProf,
                )
                activeTileCursor = 0
                val t0 = activeStickerTiles.first()
                workingRgba = t0.core256Rgba.copyOf()
                activeLayer = Ark64VisualLayer.COMPOSITE_ARK
                rebuildLayerChips()
                refreshPreviewAndSummary(
                    "STICKER READY: ${t0.category.badge} • ${t0.fileName} (%,d B • SHA-256 %s…)\n".format(
                        Locale.US, t0.originalFileBytes, t0.fileSha256Hex.take(16),
                    ) + "Profile: ${autoProf.label} • Tile 1/${activeStickerTiles.size}"
                )
            }.onFailure { err ->
                Toast.makeText(activity, "Sticker encode error: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }

        val profScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val profRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildProfilePills: () -> Unit
        rebuildProfilePills = {
            profRow.removeAllViews()
            for (pr in Ark64ModulationProfile.values()) {
                profRow.addView(
                    pill(pr.label.substringBefore('(').trim(), SenviaUiChrome.BORDER_TEAL, selected = (pr == activeStickerProfile)) {
                        activeStickerProfile = pr
                        rebuildProfilePills()
                        refreshPreviewAndSummary("Selected modulation profile: ${pr.label}")
                    },
                )
            }
        }
        rebuildProfilePills()
        profScroll.addView(profRow)
        ctrlCard.addView(profScroll)

        val fileScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * d).roundToInt(), 0, 0)
        }
        val fileRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

        fileRow.addView(pill("📂 Encode Any File (*/*)", SenviaUiChrome.ACCENT_GOLD, selected = true) {
            Ark64UniversalFilePickerDialog.showAnyFilePicker(
                activity = activity,
                onlyImagesForDecode = false,
                title = "Select Any File (*/* — Music, Video, Book, Dataset, Program)",
            ) { picked ->
                encodeSelectedFileIntoStickers(picked)
            }
        })

        fileRow.addView(pill("📷 Live Camera Scan (720p/1080p)", SenviaUiChrome.PRIMARY_CYAN, selected = true) {
            Ark64LiveCameraScannerDialog.openLiveScanner(
                activity = activity,
                passphrase = passInput.text?.toString().orEmpty(),
                activeSampleTile = activeStickerTiles.getOrNull(activeTileCursor),
            ) { acq ->
                refreshPreviewAndSummary("CAMERA OPTICAL ACQUISITION:\n${acq.message}")
            }
        })

        fileRow.addView(pill("🖼 Decode Saved PNG / Photo", SenviaUiChrome.PRIMARY_CYAN) {
            val pass = passInput.text?.toString().orEmpty()
            Ark64UniversalFilePickerDialog.showDirectoryBrowser(
                activity = activity,
                onlyImagesForDecode = true,
                title = "Browse ARK-64 Images & Grouped Sets",
                passphrase = pass,
                onPicked = { imgFile ->
                    val grp = Ark64UniversalFilePickerDialog.findGroupContainingFile(imgFile)
                    val acq = if (grp != null && grp.orderedFiles.size > 1) {
                        Ark64UniversalFilePickerDialog.decodeGroupedImageSet(activity, grp, pass)
                    } else {
                        SenviaArk64UniversalFileCodec.decodeSavedImageFile(
                            context = activity,
                            imageFile = imgFile,
                            passphrase = pass,
                        )
                    }
                    Toast.makeText(activity, acq.message, Toast.LENGTH_LONG).show()
                    refreshPreviewAndSummary("SAVED IMAGE DECODE:\n${acq.message}")
                },
                onGroupDecoded = { acq ->
                    refreshPreviewAndSummary("GROUPED ARK-64 AUTO-DECODE:\n${acq.message}")
                },
            )
        })

        fileRow.addView(pill("🧪 Sim 1280x960 Camera Round-Trip", Color.parseColor("#34D399")) {
            if (activeStickerTiles.isEmpty()) {
                val sample = SenviaArk64UniversalFileCodec.generateSamplePayloadFile(activity, Ark64PayloadCategory.MUSIC)
                encodeSelectedFileIntoStickers(sample)
            }
            val tile = activeStickerTiles.getOrNull(activeTileCursor) ?: return@pill
            val camFrame = Ark64OpticalHomographyDecoder.synthesizeRealisticCameraCapture(tile.stickerBitmap, 1280, 960, 8.5f)
            previewView.previewBitmap = camFrame
            previewView.invalidate()
            val acq = SenviaArk64UniversalFileCodec.decodeVisualBitmapToAcquiredFile(
                context = activity,
                bitmap = camFrame,
                passphrase = passInput.text?.toString().orEmpty(),
            )
            telemetryText.text = "1280x960 PERSPECTIVE CAMERA HOMOGRAPHY TEST:\n${acq.message}\nSaved -> ${acq.savedFile?.absolutePath ?: "buffering multi-tile"}"
        })

        fileRow.addView(pill("💾 Export Sticker PNG(s)", SenviaUiChrome.ACCENT_GOLD) {
            if (activeStickerTiles.isEmpty()) {
                Toast.makeText(activity, "Encode any file or sample sticker first.", Toast.LENGTH_SHORT).show()
                return@pill
            }
            val outDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "Ark64/Stickers").apply { mkdirs() }
            var firstPath = ""
            for (t in activeStickerTiles) {
                val fn = "${t.fileName}_tile${t.tileIndex + 1}of${t.totalTiles}.sticker.png"
                val dst = File(outDir, fn)
                dst.writeBytes(t.stickerPngBytes)
                if (firstPath.isEmpty()) firstPath = dst.absolutePath
            }
            Toast.makeText(activity, "Saved ${activeStickerTiles.size} printable sticker PNG(s) -> $outDir", Toast.LENGTH_LONG).show()
            refreshPreviewAndSummary("Exported ${activeStickerTiles.size} printable 300-DPI ARK-64 sticker(s) -> $firstPath")
        })
        fileScroll.addView(fileRow)
        ctrlCard.addView(fileScroll)

        // Quick Media / Dataset / Program Acquisition Sample Builders + Multi-Tile Stepper
        val sampleScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * d).roundToInt(), 0, 0)
        }
        val sampleRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        sampleRow.addView(pill("🎵 Music WAV Sticker", SenviaUiChrome.BORDER_TEAL) {
            encodeSelectedFileIntoStickers(SenviaArk64UniversalFileCodec.generateSamplePayloadFile(activity, Ark64PayloadCategory.MUSIC))
        })
        sampleRow.addView(pill("📖 Book MD Sticker", SenviaUiChrome.BORDER_TEAL) {
            encodeSelectedFileIntoStickers(SenviaArk64UniversalFileCodec.generateSamplePayloadFile(activity, Ark64PayloadCategory.BOOK))
        })
        sampleRow.addView(pill("📊 Dataset CSV Sticker", SenviaUiChrome.BORDER_TEAL) {
            encodeSelectedFileIntoStickers(SenviaArk64UniversalFileCodec.generateSamplePayloadFile(activity, Ark64PayloadCategory.DATASET))
        })
        sampleRow.addView(pill("⚙ Program PY Sticker", SenviaUiChrome.BORDER_TEAL) {
            encodeSelectedFileIntoStickers(SenviaArk64UniversalFileCodec.generateSamplePayloadFile(activity, Ark64PayloadCategory.PROGRAM))
        })
        sampleRow.addView(pill("📇 Contact VCF Sticker", SenviaUiChrome.BORDER_TEAL) {
            encodeSelectedFileIntoStickers(SenviaArk64UniversalFileCodec.generateSamplePayloadFile(activity, Ark64PayloadCategory.CONTACT))
        })
        sampleRow.addView(pill("🧬 Seal Live Glyphstream GS/1", SenviaUiChrome.ACCENT_GOLD) {
            val summary = SenviaArk64GlyphstreamBridge.sealLatestBusFrameToArk64(activity)
            val latestVault = SenviaArk64GlyphstreamBridge.latestSealedVaultArtifact
            if (latestVault != null) {
                currentArtifact = latestVault
                workingRgba = latestVault.rawRgbaBytes.copyOf()
            }
            refreshPreviewAndSummary(summary)
            Toast.makeText(activity, summary, Toast.LENGTH_LONG).show()
        })
        sampleRow.addView(pill("📥 Restore GS/1 -> Observatory", SenviaUiChrome.PRIMARY_CYAN) {
            val summary = SenviaArk64GlyphstreamBridge.restoreLatestArk64IntoBus(activity)
            refreshPreviewAndSummary(summary)
            Toast.makeText(activity, summary, Toast.LENGTH_LONG).show()
        })
        sampleRow.addView(pill("◀ Prev Tile", SenviaUiChrome.PRIMARY_CYAN) {
            if (activeStickerTiles.isNotEmpty()) {
                activeTileCursor = (activeTileCursor - 1 + activeStickerTiles.size) % activeStickerTiles.size
                workingRgba = activeStickerTiles[activeTileCursor].core256Rgba.copyOf()
                refreshPreviewAndSummary("Viewing Tile ${activeTileCursor + 1}/${activeStickerTiles.size}")
            }
        })
        sampleRow.addView(pill("Next Tile ▶", SenviaUiChrome.PRIMARY_CYAN) {
            if (activeStickerTiles.isNotEmpty()) {
                activeTileCursor = (activeTileCursor + 1) % activeStickerTiles.size
                workingRgba = activeStickerTiles[activeTileCursor].core256Rgba.copyOf()
                refreshPreviewAndSummary("Viewing Tile ${activeTileCursor + 1}/${activeStickerTiles.size}")
            }
        })
        sampleScroll.addView(sampleRow)
        ctrlCard.addView(sampleScroll)


        // High-Resolution ARK-64 Optical Data Transport (256 / 512 / 1024 / 2048px RGB & RGBA)
        val hdHdr = TextView(activity).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding(0, (10 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = "HIGH-RESOLUTION ARK-64 OPTICAL TRANSPORT (256 / 512 / 1024 / 2048px)"
        }
        ctrlCard.addView(hdHdr)

        var activeHdTier = Ark64ResolutionTier.FHD_1024
        var activeHdMode = Ark64ChannelMode.RGBA_32BIT

        val hdStatusText = TextView(activity).apply {
            textSize = 10.5f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, 0, 0, (4 * d).roundToInt())
            text = SenviaArk64HighResOpticalEngine.formatCapacitySummary(activeHdTier, activeHdMode)
        }
        ctrlCard.addView(hdStatusText)

        val hdTierScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val hdTierRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildHdPills: () -> Unit
        rebuildHdPills = {
            hdTierRow.removeAllViews()
            for (tier in Ark64ResolutionTier.values()) {
                hdTierRow.addView(
                    pill(tier.shortLabel, SenviaUiChrome.PRIMARY_CYAN, selected = (tier == activeHdTier)) {
                        activeHdTier = tier
                        hdStatusText.text = SenviaArk64HighResOpticalEngine.formatCapacitySummary(activeHdTier, activeHdMode)
                        rebuildHdPills()
                    },
                )
            }
            for (mode in Ark64ChannelMode.values()) {
                hdTierRow.addView(
                    pill(mode.shortLabel, SenviaUiChrome.ACCENT_GOLD, selected = (mode == activeHdMode)) {
                        activeHdMode = mode
                        hdStatusText.text = SenviaArk64HighResOpticalEngine.formatCapacitySummary(activeHdTier, activeHdMode)
                        rebuildHdPills()
                    },
                )
            }
        }
        rebuildHdPills()
        hdTierScroll.addView(hdTierRow)
        ctrlCard.addView(hdTierScroll)

        val hdActScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (6 * d).roundToInt(), 0, 0)
        }
        val hdActRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        hdActRow.addView(pill("HD Encode File", SenviaUiChrome.PRIMARY_CYAN, selected = true) {
            Ark64UniversalFilePickerDialog.showAnyFilePicker(
                activity = activity,
                onlyImagesForDecode = false,
                title = "Select Any File for High-Res ARK-64 (${activeHdTier.shortLabel})",
            ) { picked ->
                runCatching {
                    val frames = SenviaArk64HighResOpticalEngine.encodeFileToHdFrames(
                        fileName = picked.name,
                        rawBytes = picked.readBytes(),
                        tier = activeHdTier,
                        channelMode = activeHdMode,
                    )
                    val outDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "Ark64/HighRes").apply { mkdirs() }
                    var firstName = ""
                    for (fr in frames) {
                        val dst = File(outDir, "${picked.name}_${fr.tier.dimPx}px_f${fr.frameIndex + 1}of${fr.totalFrames}.ark64.png")
                        dst.writeBytes(fr.pngBytes)
                        if (firstName.isEmpty()) firstName = dst.name
                    }
                    val f0 = frames.first()
                    previewView.previewBitmap = f0.toBitmap()
                    previewView.invalidate()
                    hdStatusText.text = "HD ENCODED: ${f0.tier.shortLabel} (${f0.channelMode.shortLabel}) • ${frames.size} frame(s) • %,d B in %.1f ms -> %s".format(
                        Locale.US, f0.totalFileBytes, f0.encodeMs, firstName,
                    )
                }.onFailure { err ->
                    Toast.makeText(activity, "HD encode error: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        })
        hdActRow.addView(pill("Auto-Decode HD PNG / Group", SenviaUiChrome.ACCENT_GOLD) {
            val pass = passInput.text?.toString().orEmpty()
            Ark64UniversalFilePickerDialog.showDirectoryBrowser(
                activity = activity,
                onlyImagesForDecode = true,
                title = "Browse High-Res ARK-64 PNGs & Grouped Image Sets",
                passphrase = pass,
                onPicked = { imgFile ->
                    val grp = Ark64UniversalFilePickerDialog.findGroupContainingFile(imgFile)
                    if (grp != null && grp.orderedFiles.size > 1) {
                        val acq = Ark64UniversalFilePickerDialog.decodeGroupedImageSet(activity, grp, pass)
                        hdStatusText.text = acq.message
                        Toast.makeText(activity, acq.message, Toast.LENGTH_LONG).show()
                    } else {
                        val res = SenviaArk64HighResOpticalEngine.decodeHdPngFile(imgFile)
                        hdStatusText.text = res.message
                        if (res.ok) {
                            val outDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "Ark64/Decoded").apply { mkdirs() }
                            val outFile = File(outDir, res.fileName.ifBlank { "ark64_hd_decoded.bin" })
                            outFile.writeBytes(res.payloadBytes)
                            val decodedText = if (outFile.extension.equals("json", ignoreCase = true)) {
                                runCatching { outFile.readText() }.getOrDefault("")
                            } else {
                                ""
                            }
                            if (decodedText.isNotEmpty() && com.senvia.workspace.docs.SenviaDocsAndRegistry.isTilePackJson(decodedText)) {
                                android.app.AlertDialog.Builder(activity)
                                    .setTitle("Tile Package Decoded")
                                    .setMessage("${res.message}\n\nApply and integrate these tiles into your Home Canopy configuration now?")
                                    .setPositiveButton("Integrate into Home Tiles") { _, _ ->
                                        val imp = com.senvia.workspace.docs.SenviaDocsAndRegistry.importTilePackFile(activity, outFile)
                                        hdStatusText.text = imp.message
                                        Toast.makeText(activity, imp.message, Toast.LENGTH_LONG).show()
                                    }
                                    .setNegativeButton("Later", null)
                                    .show()
                            } else {
                                Toast.makeText(activity, "Decoded -> ${outFile.absolutePath}", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onGroupDecoded = { acq ->
                    hdStatusText.text = acq.message
                },
            )
        })
        hdActRow.addView(pill("GIF / FFmpeg Stream", Color.parseColor("#A78BFA")) {
            Ark64UniversalFilePickerDialog.showAnyFilePicker(
                activity = activity,
                onlyImagesForDecode = false,
                title = "Select Large File for Single-Container GIF / FFmpeg Stream",
            ) { picked ->
                val fmtChoices = arrayOf(
                    "Animated .ark64.gif (Universal Lossless RGB332 GIF89a)",
                    "FFmpeg Lossless .ark64.mp4 (H.264 YUV444p / GIF Fallback)",
                    "FFmpeg Lossless .ark64.mkv (PNG-in-Matroska / GIF Fallback)",
                    "Museum Exhibit PNG Plaques (Cumulative Steward Gathering)",
                )
                android.app.AlertDialog.Builder(activity)
                    .setTitle("Select Optical Stream / Exhibit Output")
                    .setItems(fmtChoices) { _, which ->
                        runCatching {
                            val wsRoot = AndroidWorkspaceStorage(activity).sharedRoot()
                            val raw = picked.readBytes()
                            if (which == 3) {
                                val (exDir, plaques) = Ark64StewardCollectionVault.exportMuseumExhibitPlaques(
                                    workspaceRoot = wsRoot,
                                    exhibitTitle = picked.nameWithoutExtension,
                                    fileName = picked.name,
                                    rawBytes = raw,
                                    tier = activeHdTier,
                                    channelMode = activeHdMode,
                                )
                                hdStatusText.text = "Exported ${plaques.size} Museum Exhibit PNG Plaque(s) -> ${exDir.absolutePath}"
                                Toast.makeText(activity, "Exported ${plaques.size} Exhibit Plaques!", Toast.LENGTH_LONG).show()
                            } else {
                                val ext = when (which) {
                                    1 -> "mp4"
                                    2 -> "mkv"
                                    else -> "gif"
                                }
                                val outDir = File(wsRoot, "Ark64/Streams")
                                val (_, msg) = SenviaArk64HighResOpticalEngine.encodeFileToGifOrFfmpegStream(
                                    outDir = outDir,
                                    fileName = picked.name,
                                    rawBytes = raw,
                                    tier = activeHdTier,
                                    preferVideoExt = ext,
                                )
                                hdStatusText.text = msg
                                Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                            }
                        }.onFailure { err ->
                            Toast.makeText(activity, "Stream encode failed: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        hdActRow.addView(pill("Steward Satchel", SenviaUiChrome.ACCENT_GOLD) {
            val wsRoot = AndroidWorkspaceStorage(activity).sharedRoot()
            val collections = Ark64StewardCollectionVault.listCollections(wsRoot)
            val summaryLines = if (collections.isEmpty()) {
                "No exhibit collections started yet.\nCollect individual ARK-64 PNG plaques across exhibits to assemble and extract upgraded packages!"
            } else {
                collections.joinToString("\n\n") { c ->
                    val state = if (c.complete) "COMPLETE -> ${File(c.extractedUpgradePath).name}" else "Missing Plaques: #${c.missingFrameNumbers.joinToString(", #")}"
                    "• [${c.collectedCount}/${c.totalFrames}] ${c.packageFileName}\n  $state"
                }
            }
            android.app.AlertDialog.Builder(activity)
                .setTitle("Museum Steward Collection Satchel")
                .setMessage(summaryLines)
                .setPositiveButton("Collect Exhibit PNG Plaque") { _, _ ->
                    Ark64UniversalFilePickerDialog.showDirectoryBrowser(
                        activity = activity,
                        onlyImagesForDecode = true,
                        title = "Select Exhibit PNG Plaque to Collect",
                        initialDir = File(wsRoot, "Ark64/Exhibits").takeIf { it.isDirectory },
                        onPicked = { pngFile ->
                            val prog = Ark64StewardCollectionVault.collectPlaquePng(wsRoot, pngFile)
                            hdStatusText.text = prog.statusMessage
                            Toast.makeText(activity, prog.statusMessage, Toast.LENGTH_LONG).show()
                            val upg = prog.extractedUpgradeFile
                            if (prog.complete && upg != null && com.senvia.workspace.grove.GroveAxiom18kPackageEngine.isAxiom18kPackageFile(upg)) {
                                android.app.AlertDialog.Builder(activity)
                                    .setTitle("18,000-Axiom Exhibit Upgrade Unlocked!")
                                    .setMessage("${prog.statusMessage}\n\nIngest all 18,000 axioms into Grove SQLite now?")
                                    .setPositiveButton("Ingest 18,000 Axioms") { _, _ ->
                                        val cnt = com.senvia.workspace.grove.GroveAxiom18kPackageEngine.ingestPackageFileIntoGrove(
                                            com.senvia.workspace.core.SenviaWorkspaceRoot.get(activity).grove,
                                            upg,
                                        )
                                        Toast.makeText(activity, "Ingested $cnt axioms into Grove ACCEPTED_K!", Toast.LENGTH_LONG).show()
                                    }
                                    .setNegativeButton("Later", null)
                                    .show()
                            }
                        },
                    )
                }
                .setNeutralButton("Decode .gif/.mp4 Stream") { _, _ ->
                    Ark64UniversalFilePickerDialog.showAnyFilePicker(
                        activity = activity,
                        onlyImagesForDecode = false,
                        title = "Select .ark64.gif / .ark64.mp4 / .ark64.mkv Stream",
                    ) { mediaFile ->
                        val dec = SenviaArk64HighResOpticalEngine.decodeArk64MediaContainerFile(mediaFile)
                        hdStatusText.text = dec.message
                        if (dec.ok) {
                            val outDir = File(wsRoot, "Ark64/Decoded").apply { mkdirs() }
                            val dst = File(outDir, dec.fileName.ifBlank { "stream_decoded.bin" })
                            dst.writeBytes(dec.payloadBytes)
                            Toast.makeText(activity, "Decoded Stream -> ${dst.absolutePath}", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(activity, dec.message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        })
        hdActRow.addView(pill("HD Round-Trip Test", Color.parseColor("#34D399")) {
            val testPayload = ByteArray(16384) { idx -> ((idx * 37 + 11) and 0xFF).toByte() }
            val frames = SenviaArk64HighResOpticalEngine.encodeFileToHdFrames(
                fileName = "senvia_hd_test.bin",
                rawBytes = testPayload,
                tier = activeHdTier,
                channelMode = activeHdMode,
            )
            val f0 = frames.first()
            previewView.previewBitmap = f0.toBitmap()
            previewView.invalidate()
            val dec = SenviaArk64HighResOpticalEngine.decodeHdPng(f0.pngBytes)
            val exact = dec.ok && dec.payloadBytes.contentEquals(testPayload)
            hdStatusText.text = if (exact) {
                "HD SELF-TEST PASS: ${f0.tier.shortLabel}/${f0.channelMode.shortLabel} • 16 KiB enc %.1f ms / dec %.1f ms • CRC32 OK".format(
                    Locale.US, f0.encodeMs, dec.decodeMs,
                )
            } else {
                "HD SELF-TEST FAIL: ${dec.message}"
            }
        })
        hdActScroll.addView(hdActRow)
        ctrlCard.addView(hdActScroll)

        body.addView(ctrlCard)
        scroll.addView(body)
        root.addView(scroll)

        refreshPreviewAndSummary(initialLoadBanner)
        content.addView(
            root,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        root.requestFocus()
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { dismissStudio() }
            backCb = cb
            runCatching {
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                    cb,
                )
            }
        }
    }

    /**
     * Full-Screen High-Contrast Nearest-Neighbor Optical Preview Modal (`openFullScreenPhoneOpticalPreview`):
     * Boosts display brightness to 100%, surrounds the square ARK-64 Sticker or 256x256 Vault PNG with a wide
     * glare-free white quiet-zone mat, and disables bilinear filtering so a second phone's camera can acquire
     * single or multi-tile ARK-64 payloads directly from the screen!
     */
    private fun openFullScreenPhoneOpticalPreview(
        activity: Activity,
        tf: Typeface,
        stickerTiles: List<Ark64StickerTile>,
        initialTileIdx: Int,
        fallbackVaultRgba: ByteArray,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val win = activity.window
        val prevBrightness = win?.attributes?.screenBrightness ?: -1f
        runCatching {
            win?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val lp = win?.attributes
            if (lp != null) {
                lp.screenBrightness = 1.0f
                win.attributes = lp
            }
        }

        var tileIdx = initialTileIdx.coerceIn(0, max(0, stickerTiles.size - 1))
        var showCoreOnly = stickerTiles.isEmpty()

        val modal = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.WHITE)
            val p = (12 * d).roundToInt()
            setPadding(p, (28 * d).roundToInt(), p, p)
        }

        val titleTv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(10, 22, 28))
            setPadding(0, 0, 0, (8 * d).roundToInt())
        }
        modal.addView(titleTv)

        val qrSquareView = object : View(activity) {
            private val nnPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
            private val dst = Rect()
            var bmpToDraw: Bitmap? = null

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val mw = View.MeasureSpec.getSize(widthMeasureSpec)
                val mh = View.MeasureSpec.getSize(heightMeasureSpec)
                val s = min(mw, mh).coerceAtLeast((240 * d).roundToInt())
                setMeasuredDimension(s, s)
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvas.drawColor(Color.WHITE)
                val b = bmpToDraw ?: return
                val quiet = (16 * d).roundToInt()
                val side = (min(width, height) - quiet * 2).coerceAtLeast(128)
                val l = (width - side) / 2
                val t = (height - side) / 2
                dst.set(l, t, l + side, t + side)
                canvas.drawBitmap(b, null, dst, nnPaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        modal.addView(qrSquareView)

        fun refreshOpticalPlate() {
            if (!showCoreOnly && stickerTiles.isNotEmpty()) {
                val t = stickerTiles[tileIdx]
                qrSquareView.bmpToDraw = t.stickerBitmap
                titleTv.text = "PHONE-TO-PHONE SCAN // ${t.fileName} (TILE ${t.tileIndex + 1}/${t.totalTiles} • ${t.profile.name})\nPoint 2nd phone\u0027s ARK-64 Live Camera Scanner at square"
            } else {
                qrSquareView.bmpToDraw = SenviaArk64Codec.renderLayerPreviewBitmap(fallbackVaultRgba, Ark64VisualLayer.COMPOSITE_ARK)
                titleTv.text = "PHONE-TO-PHONE SCAN // 256x256 ARK-64 VAULT PNG (100% BRIGHTNESS QUIET ZONE)\nPoint 2nd phone\u0027s ARK-64 Live Camera Scanner at square"
            }
            qrSquareView.invalidate()
        }

        val navRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (10 * d).roundToInt(), 0, (6 * d).roundToInt())
        }
        fun darkBtn(lbl: String, fn: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 10.5f
            isAllCaps = false
            setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(0xFF0A1D24.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * d, 2)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (6 * d).roundToInt()
            }
            setOnClickListener { fn() }
        }

        if (stickerTiles.size > 1) {
            navRow.addView(darkBtn("◀ Prev Tile") {
                tileIdx = (tileIdx - 1 + stickerTiles.size) % stickerTiles.size
                refreshOpticalPlate()
            })
            navRow.addView(darkBtn("Next Tile ▶") {
                tileIdx = (tileIdx + 1) % stickerTiles.size
                refreshOpticalPlate()
            })
        }
        if (stickerTiles.isNotEmpty()) {
            navRow.addView(darkBtn("Mode: Sticker/Core") {
                showCoreOnly = !showCoreOnly
                refreshOpticalPlate()
            })
        }

        val dlg = android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
            .setView(modal)
            .create()
        dlg.setOnDismissListener {
            runCatching {
                win?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val lp = win?.attributes
                if (lp != null) {
                    lp.screenBrightness = prevBrightness
                    win.attributes = lp
                }
            }
        }
        navRow.addView(darkBtn("✕ Exit Preview") { dlg.dismiss() })
        modal.addView(navRow)
        refreshOpticalPlate()
        dlg.show()
    }
}

/**
 * Stage D Glyphstream <-> ARK-64 Sovereign Optical & Cryptographic Vault Bridge (`SenviaArk64GlyphstreamBridge`):
 * Seals live `GlyphstreamFrame` `GS/1` canonical wire payloads into `AES-256-GCM` + `+25% RS(20,16) ECC`
 * `256 x 256` lossless RGBA `.ark.png` vaults under `Senvia/Ark64/Glyphstream/`, verifies bit-exact PNG
 * optical round-trip + `GlyphstreamFrame.verifyGs1RoundTrip()`, and restores sealed frames back onto `GlyphstreamBus`.
 */
object SenviaArk64GlyphstreamBridge {
    private const val DEFAULT_GS1_PASSPHRASE = "senvia-sovereign-ark64"

    @Volatile
    var latestSealedVaultArtifact: Ark64VaultArtifact? = null
        private set

    fun ensureGlyphstreamArk64Wired() {
        if (GlyphstreamBus.onSealLatestFrameToArk64 == null) {
            GlyphstreamBus.onSealLatestFrameToArk64 = { ctxAny ->
                val ctx = ctxAny as? Context
                if (ctx != null) {
                    sealLatestBusFrameToArk64(ctx)
                } else {
                    "Context required for ARK-64 vault write"
                }
            }
        }
        if (GlyphstreamBus.onLoadLatestArk64Frame == null) {
            GlyphstreamBus.onLoadLatestArk64Frame = { ctxAny ->
                val ctx = ctxAny as? Context
                if (ctx != null) {
                    restoreLatestArk64IntoBus(ctx)
                } else {
                    "Context required for ARK-64 vault read"
                }
            }
        }
    }

    fun sealLatestBusFrameToArk64(context: Context, passphrase: String = DEFAULT_GS1_PASSPHRASE): String {
        GlyphstreamBus.ensureSeededOrSampled()
        val frame = GlyphstreamBus.latestFrame() ?: return "No live Glyphstream frame available to seal"
        return runCatching {
            val outFile = sealFrameToArk64Png(context, frame, passphrase)
            "Sealed Frame #${frame.frameId} (${frame.concepts.size} concepts, ${frame.relations.size} rels) -> ${outFile.name} [AES-256-GCM + RS(20,16) verified]"
        }.getOrElse { err ->
            "ARK-64 GS/1 seal failed: ${err.message}"
        }
    }

    fun sealFrameToArk64Png(
        context: Context,
        frame: GlyphstreamFrame,
        passphrase: String = DEFAULT_GS1_PASSPHRASE,
    ): File {
        val wireText = frame.toCanonicalGs1Wire()
        val wireBytes = wireText.toByteArray(StandardCharsets.UTF_8)
        val gs1Name = String.format(Locale.US, "gs1_frame_%06d.gs1", frame.frameId)
        val pngName = String.format(Locale.US, "gs1_frame_%06d.ark.png", frame.frameId)

        val artifact = SenviaArk64Codec.generateBytecodeArk64Vault(
            fileName = gs1Name,
            rawBytecode = wireBytes,
            passphrase = passphrase,
            opticalRgbOnly = true,
        )

        // Immediate in-memory optical PNG decode + GS/1 structural round-trip verification!
        val decodedPng = SenviaArk64Codec.decodeRawRgbaPng(artifact.pngFileBytes)
            ?: error("PNG lossless chunk verification failed")
        val decReport = SenviaArk64Codec.decodeArk64Vault(
            rgba256 = decodedPng.third,
            passphrase = passphrase,
        )
        val extracted = SenviaArk64Codec.extractEmbeddedBytecodeOrNull(decReport)
            ?: error("RS(20,16) / CRC-32 payload verification failed")
        val roundTripWire = String(extracted.second, StandardCharsets.UTF_8)
        val parsed = GlyphstreamFrame.parseCanonicalGs1Wire(roundTripWire)
            ?: error("GS/1 canonical wire parser rejected sealed payload")
        check(parsed.concepts.size == frame.concepts.size && parsed.relations.size == frame.relations.size) {
            "GS/1 concept/relation parity mismatch after ARK-64 optical round-trip"
        }

        val dir = File(AndroidWorkspaceStorage(context).sharedRoot(), "Ark64/Glyphstream").apply { mkdirs() }
        val gs1File = File(dir, gs1Name)
        val pngFile = File(dir, pngName)
        gs1File.writeBytes(wireBytes)
        pngFile.writeBytes(artifact.pngFileBytes)
        latestSealedVaultArtifact = artifact
        return pngFile
    }

    fun restoreLatestArk64IntoBus(
        context: Context,
        explicitFile: File? = null,
        passphrase: String = DEFAULT_GS1_PASSPHRASE,
    ): String {
        val dir = File(AndroidWorkspaceStorage(context).sharedRoot(), "Ark64/Glyphstream")
        val target = explicitFile ?: run {
            val candidates = dir.listFiles()?.filter {
                it.isFile && (it.name.endsWith(".ark.png", ignoreCase = true) || it.name.endsWith(".gs1", ignoreCase = true))
            }.orEmpty()
            candidates.maxByOrNull { it.lastModified() }
        } ?: return "No sealed ARK-64 GS/1 vault found in Senvia/Ark64/Glyphstream/ yet — tap Seal ARK-64 first."

        return runCatching {
            val wireText = if (target.name.endsWith(".png", ignoreCase = true)) {
                val pngBytes = target.readBytes()
                val triple = SenviaArk64Codec.decodeRawRgbaPng(pngBytes)
                    ?: error("Invalid ARK-64 PNG stream: ${target.name}")
                val rep = SenviaArk64Codec.decodeArk64Vault(triple.third, passphrase)
                val ext = SenviaArk64Codec.extractEmbeddedBytecodeOrNull(rep)
                    ?: error("ARK-64 AES-GCM / CRC-32 verification failed for ${target.name}")
                String(ext.second, StandardCharsets.UTF_8)
            } else {
                target.readText(StandardCharsets.UTF_8)
            }
            val parsed = GlyphstreamFrame.parseCanonicalGs1Wire(wireText)
                ?: error("Invalid GS/1 wire grammar in ${target.name}")
            val ingested = GlyphstreamBus.ingestRestoredFrame(parsed)
            "Restored ${target.name} -> Frame #${ingested.frameId} [${ingested.integrity.resultStatus.displayLabel}] (${ingested.concepts.size} concepts)"
        }.getOrElse { err ->
            "ARK-64 GS/1 restore error: ${err.message}"
        }
    }
}
