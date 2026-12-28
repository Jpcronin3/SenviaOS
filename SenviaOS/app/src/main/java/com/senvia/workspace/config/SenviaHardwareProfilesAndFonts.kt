package com.senvia.workspace.config

import android.content.Context
import android.graphics.Typeface
import android.opengl.GLSurfaceView
import android.os.Build
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import com.senvia.workspace.R
import com.senvia.workspace.ui.SenviaThemePreset
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject


// Extracted from SenviaPreferences.kt to stay under 100 declarations per file.

enum class ManufacturerHardwareProfile(
    val id: String,
    val shortLabel: String,
    val detailSummary: String,
    val prefer24BitDepth: Boolean,
    val audioBufferBlocks: Int,
    val safeCutoutTopDp: Int,
    val recommendedTriScale: Float,
) {
    AUTO_DETECT(
        id = "auto",
        shortLabel = "Auto-Detect OEM",
        detailSummary = "Automatically matches Build.MANUFACTURER & SoC/GPU driver profile",
        prefer24BitDepth = true,
        audioBufferBlocks = 8,
        safeCutoutTopDp = 56,
        recommendedTriScale = 1.0f,
    ),
    GOOGLE_PIXEL_TENSOR(
        id = "pixel_tensor",
        shortLabel = "Pixel / Tensor",
        detailSummary = "Google Pixel Tensor Mali/Immortalis: 24-bit depth, 58dp punch-hole clearance, 6x low-jitter audio",
        prefer24BitDepth = true,
        audioBufferBlocks = 6,
        safeCutoutTopDp = 58,
        recommendedTriScale = 1.0f,
    ),
    SAMSUNG_GALAXY_ONEUI(
        id = "samsung_oneui",
        shortLabel = "Samsung OneUI",
        detailSummary = "Samsung Galaxy Adreno / Exynos Xclipse: multi-tier EGL fallback, 56dp OneUI cutout, 8x audio buffer",
        prefer24BitDepth = true,
        audioBufferBlocks = 8,
        safeCutoutTopDp = 56,
        recommendedTriScale = 1.0f,
    ),
    XIAOMI_HYPEROS_MIUI(
        id = "xiaomi_hyperos",
        shortLabel = "Xiaomi / POCO",
        detailSummary = "Xiaomi / Redmi / POCO HyperOS & MIUI: 60dp status clearance, governor-safe 10x audio buffer",
        prefer24BitDepth = false,
        audioBufferBlocks = 10,
        safeCutoutTopDp = 60,
        recommendedTriScale = 0.92f,
    ),
    MOTOROLA_LENOVO_MYUX(
        id = "motorola_myux",
        shortLabel = "Motorola / Lenovo",
        detailSummary = "Motorola Edge / Moto G / Razr & Lenovo MyUX: Moto Display compatible, 56dp cutout, 8x audio buffer",
        prefer24BitDepth = true,
        audioBufferBlocks = 8,
        safeCutoutTopDp = 56,
        recommendedTriScale = 1.0f,
    ),
    ONEPLUS_OPPO_REALME(
        id = "oneplus_oppo",
        shortLabel = "OnePlus / OPPO",
        detailSummary = "OnePlus OxygenOS / OPPO ColorOS / Realme: 58dp punch-hole clearance, 24/16-bit EGL, 8x audio buffer",
        prefer24BitDepth = true,
        audioBufferBlocks = 8,
        safeCutoutTopDp = 58,
        recommendedTriScale = 1.0f,
    ),
    SONY_ASUS_NOTHING(
        id = "sony_asus_nothing",
        shortLabel = "Sony / ASUS / Nothing",
        detailSummary = "Sony Xperia / ASUS ROG & Zenfone / Nothing OS 120Hz: 24-bit precision depth, 6x low-latency audio",
        prefer24BitDepth = true,
        audioBufferBlocks = 6,
        safeCutoutTopDp = 56,
        recommendedTriScale = 1.05f,
    ),
    MEDIATEK_MALI_COMPAT(
        id = "mediatek_mali",
        shortLabel = "MediaTek / Mali & PowerVR",
        detailSummary = "MediaTek Dimensity / Helio (Mali & PowerVR GE8320): strict 16-bit non-MSAA EGL config, 10x audio buffer",
        prefer24BitDepth = false,
        audioBufferBlocks = 10,
        safeCutoutTopDp = 58,
        recommendedTriScale = 0.88f,
    ),
    UNIVERSAL_SAFE_COMPAT(
        id = "universal_safe",
        shortLabel = "Universal Safe",
        detailSummary = "Broadest RGBA8888/RGB565 16-bit EGL fallback, 62dp cutout safety margin & 12x glitch-free audio",
        prefer24BitDepth = false,
        audioBufferBlocks = 12,
        safeCutoutTopDp = 62,
        recommendedTriScale = 0.85f,
    );

    companion object {
        fun fromId(id: String?): ManufacturerHardwareProfile =
            values().firstOrNull { it.id == id } ?: AUTO_DETECT
    }
}

/**
 * Stage 132: Multi-tier Hardware MSAA OpenGL ES 2.0 `EGLConfigChooser`:
 * Prefers true hardware multisampled anti-aliasing (`4x MSAA` -> `2x MSAA` -> `1x` fallback)
 * while guaranteeing zero `eglChooseConfig` failures across Qualcomm Adreno, ARM Mali/Immortalis,
 * Samsung Xclipse, Imagination PowerVR, and AOSP SwiftShader.
 */
class SafeManufacturerEglConfigChooser(
    private val prefer24BitDepth: Boolean = true,
    private val requestedMsaaSamples: Int = 4,
) : GLSurfaceView.EGLConfigChooser {

    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        val eglOpenGlEs2Bit = 4
        val depthPrimary = if (prefer24BitDepth) 24 else 16
        val specsList = ArrayList<IntArray>(8)
        if (requestedMsaaSamples >= 4) {
            specsList.add(
                intArrayOf(
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, depthPrimary,
                    EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_SAMPLE_BUFFERS, 1,
                    EGL10.EGL_SAMPLES, 4,
                    EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                    EGL10.EGL_NONE,
                )
            )
            specsList.add(
                intArrayOf(
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16,
                    EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_SAMPLE_BUFFERS, 1,
                    EGL10.EGL_SAMPLES, 4,
                    EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                    EGL10.EGL_NONE,
                )
            )
        }
        if (requestedMsaaSamples >= 2) {
            specsList.add(
                intArrayOf(
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, depthPrimary,
                    EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_SAMPLE_BUFFERS, 1,
                    EGL10.EGL_SAMPLES, 2,
                    EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                    EGL10.EGL_NONE,
                )
            )
        }
        specsList.add(
            intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, depthPrimary,
                EGL10.EGL_STENCIL_SIZE, 0,
                EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                EGL10.EGL_NONE,
            )
        )
        specsList.add(
            intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_STENCIL_SIZE, 0,
                EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                EGL10.EGL_NONE,
            )
        )
        specsList.add(
            intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                EGL10.EGL_NONE,
            )
        )
        specsList.add(
            intArrayOf(
                EGL10.EGL_RED_SIZE, 5,
                EGL10.EGL_GREEN_SIZE, 6,
                EGL10.EGL_BLUE_SIZE, 5,
                EGL10.EGL_DEPTH_SIZE, 16,
                EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                EGL10.EGL_NONE,
            )
        )
        specsList.add(
            intArrayOf(
                EGL10.EGL_RENDERABLE_TYPE, eglOpenGlEs2Bit,
                EGL10.EGL_NONE,
            )
        )

        val numConfigs = IntArray(1)
        for (spec in specsList) {
            if (egl.eglChooseConfig(display, spec, null, 0, numConfigs) && numConfigs[0] > 0) {
                val count = numConfigs[0].coerceAtMost(16)
                val configs = arrayOfNulls<EGLConfig>(count)
                if (egl.eglChooseConfig(display, spec, configs, count, numConfigs)) {
                    val attrVal = IntArray(1)
                    var best: EGLConfig? = null
                    var bestScore = -1
                    for (cfg in configs) {
                        if (cfg == null) continue
                        val dBits = if (egl.eglGetConfigAttrib(display, cfg, EGL10.EGL_DEPTH_SIZE, attrVal)) attrVal[0] else 0
                        val sBits = if (egl.eglGetConfigAttrib(display, cfg, EGL10.EGL_SAMPLES, attrVal)) attrVal[0] else 0
                        val score = dBits * 16 + sBits
                        if (score > bestScore) {
                            bestScore = score
                            best = cfg
                        }
                    }
                    if (best != null) return best
                }
            }
        }
        throw IllegalStateException("Unable to locate compatible OpenGL ES 2.0 EGLConfig")
    }
}

object SenviaHardwareProfileManager {
    private const val PREFS_NAME = "senvia_global_config"
    private const val KEY_HW_PROFILE = "manufacturer_hw_profile"

    @Volatile
    private var selectedCached: ManufacturerHardwareProfile = ManufacturerHardwareProfile.AUTO_DETECT

    @Volatile
    private var cacheLoaded: Boolean = false

    fun detectDeviceManufacturerProfile(): ManufacturerHardwareProfile {
        val mfg = (Build.MANUFACTURER ?: "").lowercase()
        val brand = (Build.BRAND ?: "").lowercase()
        val hw = (Build.HARDWARE ?: "").lowercase()
        val board = (Build.BOARD ?: "").lowercase()
        val soc = if (Build.VERSION.SDK_INT >= 31) (Build.SOC_MANUFACTURER ?: "").lowercase() else ""
        val combined = "$mfg $brand"

        return when {
            combined.contains("google") || hw.contains("tensor") || board.contains("gs101") || board.contains("gs201") || board.contains("zuma") ->
                ManufacturerHardwareProfile.GOOGLE_PIXEL_TENSOR
            combined.contains("samsung") ->
                ManufacturerHardwareProfile.SAMSUNG_GALAXY_ONEUI
            combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") ->
                ManufacturerHardwareProfile.XIAOMI_HYPEROS_MIUI
            combined.contains("motorola") || combined.contains("lenovo") || combined.contains("moto") ->
                ManufacturerHardwareProfile.MOTOROLA_LENOVO_MYUX
            combined.contains("oneplus") || combined.contains("oppo") || combined.contains("realme") || combined.contains("vivo") ->
                ManufacturerHardwareProfile.ONEPLUS_OPPO_REALME
            combined.contains("sony") || combined.contains("asus") || combined.contains("nothing") ->
                ManufacturerHardwareProfile.SONY_ASUS_NOTHING
            combined.contains("nuu") || hw.contains("mt6") || hw.contains("mt8") || soc.contains("mediatek") || board.contains("mtk") ->
                ManufacturerHardwareProfile.MEDIATEK_MALI_COMPAT
            else ->
                ManufacturerHardwareProfile.UNIVERSAL_SAFE_COMPAT
        }
    }

    fun selectedProfile(ctx: Context? = null): ManufacturerHardwareProfile {
        if (!cacheLoaded && ctx != null) {
            val raw = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_HW_PROFILE, ManufacturerHardwareProfile.AUTO_DETECT.id)
            selectedCached = ManufacturerHardwareProfile.fromId(raw)
            cacheLoaded = true
        }
        return selectedCached
    }

    fun setSelectedProfile(ctx: Context, profile: ManufacturerHardwareProfile) {
        selectedCached = profile
        cacheLoaded = true
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HW_PROFILE, profile.id)
            .apply()
    }

    fun effectiveProfile(ctx: Context? = null): ManufacturerHardwareProfile {
        val sel = selectedProfile(ctx)
        return if (sel == ManufacturerHardwareProfile.AUTO_DETECT) detectDeviceManufacturerProfile() else sel
    }

    @Volatile
    var preferredMsaaSamples: Int = 4

    fun createSafeEglConfigChooser(ctx: Context? = null): SafeManufacturerEglConfigChooser {
        val eff = effectiveProfile(ctx)
        val msaa = if (ctx != null) {
            val prefs = ctx.applicationContext.getSharedPreferences("senvia_sims_config", Context.MODE_PRIVATE)
            if (!prefs.contains("sim_msaa_mode")) {
                if (eff.prefer24BitDepth) 4 else 0
            } else {
                when (prefs.getString("sim_msaa_mode", null)) {
                    "OFF" -> 0
                    "MSAA_2X" -> 2
                    else -> 4
                }
            }
        } else {
            preferredMsaaSamples
        }
        preferredMsaaSamples = msaa
        return SafeManufacturerEglConfigChooser(
            prefer24BitDepth = eff.prefer24BitDepth,
            requestedMsaaSamples = msaa,
        )
    }

    fun recommendedAudioBufferBlocks(ctx: Context? = null): Int =
        effectiveProfile(ctx).audioBufferBlocks

    fun recommendedSafeTopDp(ctx: Context? = null): Int =
        effectiveProfile(ctx).safeCutoutTopDp

    fun hardwareDiagnosticSummary(ctx: Context? = null): String {
        val sel = selectedProfile(ctx)
        val eff = effectiveProfile(ctx)
        val autoTag = if (sel == ManufacturerHardwareProfile.AUTO_DETECT) "Auto -> ${eff.shortLabel}" else eff.shortLabel
        val socStr = if (Build.VERSION.SDK_INT >= 31 && !Build.SOC_MODEL.isNullOrBlank()) Build.SOC_MODEL else Build.HARDWARE
        return "${Build.MANUFACTURER} ${Build.MODEL} ($socStr) • Active: $autoTag • EGL Depth: ${if (eff.prefer24BitDepth) "24/16-bit" else "16-bit Safe"} • Audio HAL: ${eff.audioBufferBlocks}x blocks • Cutout: ${eff.safeCutoutTopDp}dp"
    }
}

/**
 * Pure-Kotlin deterministic TrueType (`senvia_retro_digital_v1.ttf`) synthesizer for the
 * early-computer Retro Digital font (`FontPreset.RETRO_DIGITAL`):
 *   - Digits `0..9` and readout symbols use classic 7-segment LED/VFD bar geometry.
 *   - ASCII letters, punctuation & common Senvia UI glyphs use crisp 5x7 CRT pixel-matrix blocks.
 * Zero extra repository asset files required (preserves strict `MANIFEST.txt` parity).
 */
internal object SenviaRetroDigitalFontGenerator {
    private const val FONT_FILE_NAME = "senvia_retro_digital_v1.ttf"
    private const val UNITS_PER_EM = 1000
    private const val ADV_WIDTH = 620
    private const val ASCENDER = 820
    private const val DESCENDER = -180
    private const val LINE_GAP = 80

    @Volatile private var cachedTypeface: Typeface? = null

    fun loadOrBuild(ctx: Context): Typeface {
        cachedTypeface?.let { return it }
        synchronized(this) {
            cachedTypeface?.let { return it }
            val dir = File(ctx.applicationContext.filesDir, "fonts")
            dir.mkdirs()
            val outFile = File(dir, FONT_FILE_NAME)
            val built = runCatching {
                if (!outFile.isFile || outFile.length() < 512L) {
                    val bytes = buildRetroDigitalTtfBytes()
                    val tmp = File(dir, "$FONT_FILE_NAME.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(outFile)) {
                        outFile.writeBytes(bytes)
                        tmp.delete()
                    }
                }
                Typeface.createFromFile(outFile)
            }.getOrNull() ?: Typeface.MONOSPACE
            cachedTypeface = built
            return built
        }
    }

    // 7-segment bar rectangles [x0, y0, x1, y1] in 1000-UPM Y-up font space
    private val SEG_RECTS: Array<IntArray> = arrayOf(
        intArrayOf(125, 680, 495, 760), // bit 0: A (top)
        intArrayOf(435, 412, 515, 668), // bit 1: B (upper-right)
        intArrayOf(435, 124, 515, 380), // bit 2: C (lower-right)
        intArrayOf(125, 32, 495, 112),  // bit 3: D (bottom)
        intArrayOf(105, 124, 185, 380), // bit 4: E (lower-left)
        intArrayOf(105, 412, 185, 668), // bit 5: F (upper-left)
        intArrayOf(130, 356, 490, 436), // bit 6: G (middle)
    )

    private fun segMaskRects(mask: Int): List<IntArray> {
        val out = ArrayList<IntArray>(7)
        for (bit in 0 until 7) {
            if ((mask and (1 shl bit)) != 0) out.add(SEG_RECTS[bit])
        }
        return out
    }

    // 5x7 CRT pixel-matrix patterns (top row -> bottom row; '#' = lit phosphor dot)
    private fun bitmap5x7Rects(rows: Array<String>, yShift: Int = 0): List<IntArray> {
        val out = ArrayList<IntArray>(24)
        val colW = 86
        val rowH = 98
        val gap = 10
        val ox = 95
        val oy = 38 + yShift
        for (r in rows.indices) {
            val rowStr = rows[r]
            val y0 = oy + (6 - r) * rowH + gap / 2
            val y1 = oy + (7 - r) * rowH - gap / 2
            for (c in 0 until minOf(5, rowStr.length)) {
                if (rowStr[c] == '#') {
                    val x0 = ox + c * colW + gap / 2
                    val x1 = ox + (c + 1) * colW - gap / 2
                    out.add(intArrayOf(x0, y0, x1, y1))
                }
            }
        }
        return out
    }

    private fun buildGlyphMap(): LinkedHashMap<Int, List<IntArray>> {
        val m = LinkedHashMap<Int, List<IntArray>>(128)
        // Space
        m[0x20] = emptyList()
        // Authentic 7-segment digital readout numerals & math/clock punctuation
        m['0'.code] = segMaskRects(0b0111111)
        m['1'.code] = segMaskRects(0b0000110)
        m['2'.code] = segMaskRects(0b1011011)
        m['3'.code] = segMaskRects(0b1001111)
        m['4'.code] = segMaskRects(0b1100110)
        m['5'.code] = segMaskRects(0b1101101)
        m['6'.code] = segMaskRects(0b1111101)
        m['7'.code] = segMaskRects(0b0000111)
        m['8'.code] = segMaskRects(0b1111111)
        m['9'.code] = segMaskRects(0b1101111)
        m['-'.code] = segMaskRects(0b1000000)
        m[':'.code] = listOf(intArrayOf(265, 480, 355, 570), intArrayOf(265, 190, 355, 280))
        m['.'.code] = listOf(intArrayOf(265, 32, 355, 122))
        m['='.code] = listOf(intArrayOf(140, 455, 480, 525), intArrayOf(140, 265, 480, 335))
        m['+'.code] = listOf(intArrayOf(140, 356, 480, 436), intArrayOf(270, 226, 350, 566))

        fun put5(ch: Char, vararg rows: String) {
            m[ch.code] = bitmap5x7Rects(arrayOf(*rows))
        }
        fun put5D(ch: Char, vararg rows: String) {
            m[ch.code] = bitmap5x7Rects(arrayOf(*rows), yShift = -140)
        }
        fun put5Code(cp: Int, vararg rows: String) {
            m[cp] = bitmap5x7Rects(arrayOf(*rows))
        }

        // Punctuation
        put5('!', "..#..", "..#..", "..#..", "..#..", "..#..", ".....", "..#..")
        put5('"', ".#.#.", ".#.#.", ".....", ".....", ".....", ".....", ".....")
        put5('#', ".#.#.", ".#.#.", "#####", ".#.#.", "#####", ".#.#.", ".#.#.")
        put5('$', "..#..", ".####", "#.#..", ".###.", "..#.#", "####.", "..#..")
        put5('%', "##..#", "##.#.", "..#..", ".#...", "#..##", "#..##", ".....")
        put5('&', ".##..", "#..#.", "#.#..", ".#...", "#.#.#", "#..#.", ".##.#")
        put5('\'', "..#..", "..#..", ".#...", ".....", ".....", ".....", ".....")
        put5('(', "...#.", "..#..", ".#...", ".#...", ".#...", "..#..", "...#.")
        put5(')', ".#...", "..#..", "...#.", "...#.", "...#.", "..#..", ".#...")
        put5('*', ".....", "#.#.#", ".###.", "#####", ".###.", "#.#.#", ".....")
        put5(',', ".....", ".....", ".....", ".....", "..##.", "..#..", ".#...")
        put5('/', "....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#....")
        put5(';', ".....", "..#..", ".....", ".....", "..#..", "..#..", ".#...")
        put5('<', "...#.", "..#..", ".#...", "#....", ".#...", "..#..", "...#.")
        put5('>', ".#...", "..#..", "...#.", "....#", "...#.", "..#..", ".#...")
        put5('?', ".###.", "#...#", "....#", "..##.", "..#..", ".....", "..#..")
        put5('@', ".###.", "#...#", "#.###", "#.#.#", "#.###", "#....", ".###.")
        put5('[', ".###.", ".#...", ".#...", ".#...", ".#...", ".#...", ".###.")
        put5('\\', "#....", ".#...", ".#...", "..#..", "...#.", "...#.", "....#")
        put5(']', ".###.", "...#.", "...#.", "...#.", "...#.", "...#.", ".###.")
        put5('^', "..#..", ".#.#.", "#...#", ".....", ".....", ".....", ".....")
        put5('_', ".....", ".....", ".....", ".....", ".....", ".....", "#####")
        put5('`', ".#...", "..#..", "...#.", ".....", ".....", ".....", ".....")
        put5('{', "..##.", ".#...", ".#...", "#....", ".#...", ".#...", "..##.")
        put5('|', "..#..", "..#..", "..#..", "..#..", "..#..", "..#..", "..#..")
        put5('}', ".##..", "...#.", "...#.", "....#", "...#.", "...#.", ".##..")
        put5('~', ".....", ".....", ".#.#.", "#.#.#", ".....", ".....", ".....")

        // Uppercase A..Z (classic early-computer 5x7 dot-matrix phosphor ROM)
        put5('A', ".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#")
        put5('B', "####.", "#...#", "#...#", "####.", "#...#", "#...#", "####.")
        put5('C', ".###.", "#...#", "#....", "#....", "#....", "#...#", ".###.")
        put5('D', "####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####.")
        put5('E', "#####", "#....", "#....", "####.", "#....", "#....", "#####")
        put5('F', "#####", "#....", "#....", "####.", "#....", "#....", "#....")
        put5('G', ".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###.")
        put5('H', "#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#")
        put5('I', ".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###.")
        put5('J', "..###", "...#.", "...#.", "...#.", "#..#.", "#..#.", ".##..")
        put5('K', "#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#")
        put5('L', "#....", "#....", "#....", "#....", "#....", "#....", "#####")
        put5('M', "#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#")
        put5('N', "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#")
        put5('O', ".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###.")
        put5('P', "####.", "#...#", "#...#", "####.", "#....", "#....", "#....")
        put5('Q', ".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#")
        put5('R', "####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#")
        put5('S', ".####", "#....", "#....", ".###.", "....#", "....#", "####.")
        put5('T', "#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#..")
        put5('U', "#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###.")
        put5('V', "#...#", "#...#", "#...#", "#...#", "#...#", ".#.#.", "..#..")
        put5('W', "#...#", "#...#", "#...#", "#.#.#", "#.#.#", "##.##", "#...#")
        put5('X', "#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#")
        put5('Y', "#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#..")
        put5('Z', "#####", "....#", "...#.", "..#..", ".#...", "#....", "#####")

        // Lowercase a..z (crisp compact terminal matrix with descenders for g/j/p/q/y)
        put5('a', ".....", ".....", ".###.", "....#", ".####", "#...#", ".####")
        put5('b', "#....", "#....", "####.", "#...#", "#...#", "#...#", "####.")
        put5('c', ".....", ".....", ".###.", "#...#", "#....", "#...#", ".###.")
        put5('d', "....#", "....#", ".####", "#...#", "#...#", "#...#", ".####")
        put5('e', ".....", ".....", ".###.", "#...#", "#####", "#....", ".###.")
        put5('f', "..##.", ".#..#", ".#...", "####.", ".#...", ".#...", ".#...")
        put5D('g', ".####", "#...#", "#...#", ".####", "....#", "#...#", ".###.")
        put5('h', "#....", "#....", "####.", "#...#", "#...#", "#...#", "#...#")
        put5('i', "..#..", ".....", ".##..", "..#..", "..#..", "..#..", ".###.")
        put5D('j', "...#.", ".....", "..##.", "...#.", "...#.", "#..#.", ".##..")
        put5('k', "#....", "#....", "#..#.", "#.#..", "##...", "#.#..", "#..#.")
        put5('l', ".##..", "..#..", "..#..", "..#..", "..#..", "..#..", ".###.")
        put5('m', ".....", ".....", "##.#.", "#.#.#", "#.#.#", "#...#", "#...#")
        put5('n', ".....", ".....", "####.", "#...#", "#...#", "#...#", "#...#")
        put5('o', ".....", ".....", ".###.", "#...#", "#...#", "#...#", ".###.")
        put5D('p', "####.", "#...#", "#...#", "####.", "#....", "#....", "#....")
        put5D('q', ".####", "#...#", "#...#", ".####", "....#", "....#", "....#")
        put5('r', ".....", ".....", "#.##.", "##..#", "#....", "#....", "#....")
        put5('s', ".....", ".....", ".####", "#....", ".###.", "....#", "####.")
        put5('t', ".#...", ".#...", "####.", ".#...", ".#...", ".#..#", "..##.")
        put5('u', ".....", ".....", "#...#", "#...#", "#...#", "#..##", ".##.#")
        put5('v', ".....", ".....", "#...#", "#...#", "#...#", ".#.#.", "..#..")
        put5('w', ".....", ".....", "#...#", "#...#", "#.#.#", "##.##", "#...#")
        put5('x', ".....", ".....", "#...#", ".#.#.", "..#..", ".#.#.", "#...#")
        put5D('y', "#...#", "#...#", "#...#", ".####", "....#", "#...#", ".###.")
        put5('z', ".....", ".....", "#####", "...#.", "..#..", ".#...", "#####")

        // Common Senvia UI symbols so status chips, arrows, bullets & buttons match the CRT matrix
        put5Code(0x2022, ".....", ".....", ".###.", ".###.", ".###.", ".....", ".....") // •
        put5Code(0x2190, ".....", "..#..", ".#...", "#####", ".#...", "..#..", ".....") // ←
        put5Code(0x2192, ".....", "..#..", "...#.", "#####", "...#.", "..#..", ".....") // →
        put5Code(0x25B2, ".....", "..#..", ".###.", ".###.", "#####", ".....", ".....") // ▲
        put5Code(0x25B8, ".....", ".#...", ".##..", ".###.", ".##..", ".#...", ".....") // ▸
        put5Code(0x25BC, ".....", ".....", "#####", ".###.", ".###.", "..#..", ".....") // ▼
        put5Code(0x25BE, ".....", ".....", "#####", ".###.", "..#..", ".....", ".....") // ▾
        put5Code(0x25CB, ".....", ".###.", "#...#", "#...#", "#...#", ".###.", ".....") // ○
        put5Code(0x25CF, ".....", ".###.", "#####", "#####", "#####", ".###.", ".....") // ●
        put5Code(0x229E, "#####", "#.#.#", "#.#.#", "#####", "#.#.#", "#.#.#", "#####") // ⊞
        put5Code(0x2715, ".....", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", ".....") // ✕
        put5Code(0x00B0, ".###.", "#...#", ".###.", ".....", ".....", ".....", ".....") // °

        return m
    }

    private fun pad4(src: ByteArray): ByteArray {
        val rem = src.size % 4
        if (rem == 0) return src
        return src.copyOf(src.size + (4 - rem))
    }

    private fun checksum32(bytes: ByteArray): Int {
        val padded = pad4(bytes)
        var sum = 0L
        var i = 0
        while (i < padded.size) {
            val w = ((padded[i].toInt() and 0xFF).toLong() shl 24) or
                ((padded[i + 1].toInt() and 0xFF).toLong() shl 16) or
                ((padded[i + 2].toInt() and 0xFF).toLong() shl 8) or
                (padded[i + 3].toInt() and 0xFF).toLong()
            sum = (sum + w) and 0xFFFFFFFFL
            i += 4
        }
        return sum.toInt()
    }

    private fun buildSimpleGlyphBytes(rects: List<IntArray>): ByteArray {
        if (rects.isEmpty()) return ByteArray(0)
        var xMin = Short.MAX_VALUE.toInt()
        var yMin = Short.MAX_VALUE.toInt()
        var xMax = Short.MIN_VALUE.toInt()
        var yMax = Short.MIN_VALUE.toInt()
        for (rc in rects) {
            if (rc[0] < xMin) xMin = rc[0]
            if (rc[1] < yMin) yMin = rc[1]
            if (rc[2] > xMax) xMax = rc[2]
            if (rc[3] > yMax) yMax = rc[3]
        }
        val baos = ByteArrayOutputStream(rects.size * 24 + 24)
        val dos = DataOutputStream(baos)
        dos.writeShort(rects.size)
        dos.writeShort(xMin)
        dos.writeShort(yMin)
        dos.writeShort(xMax)
        dos.writeShort(yMax)
        for (i in rects.indices) {
            dos.writeShort(i * 4 + 3)
        }
        dos.writeShort(0) // instructionLength
        val totalPts = rects.size * 4
        for (p in 0 until totalPts) {
            dos.writeByte(0x01) // on-curve, 16-bit signed deltas
        }
        var prevX = 0
        for (rc in rects) {
            val xs = intArrayOf(rc[0], rc[0], rc[2], rc[2])
            for (x in xs) {
                dos.writeShort(x - prevX)
                prevX = x
            }
        }
        var prevY = 0
        for (rc in rects) {
            val ys = intArrayOf(rc[1], rc[3], rc[3], rc[1])
            for (y in ys) {
                dos.writeShort(y - prevY)
                prevY = y
            }
        }
        dos.flush()
        return pad4(baos.toByteArray())
    }

    private fun buildCmapTable(sortedCodepoints: List<Int>): ByteArray {
        // Group consecutive codepoints into Format 4 segments (`gid = index + 1`)
        val startCodes = ArrayList<Int>()
        val endCodes = ArrayList<Int>()
        val idDeltas = ArrayList<Int>()
        var i = 0
        while (i < sortedCodepoints.size) {
            val sCp = sortedCodepoints[i]
            val sGid = i + 1
            var eCp = sCp
            var j = i + 1
            while (j < sortedCodepoints.size && sortedCodepoints[j] == eCp + 1) {
                eCp = sortedCodepoints[j]
                j++
            }
            startCodes.add(sCp)
            endCodes.add(eCp)
            idDeltas.add((sGid - sCp) and 0xFFFF)
            i = j
        }
        startCodes.add(0xFFFF)
        endCodes.add(0xFFFF)
        idDeltas.add(1)

        val segCount = startCodes.size
        var maxPow2 = 1
        var entrySel = 0
        while (maxPow2 * 2 <= segCount) {
            maxPow2 *= 2
            entrySel++
        }
        val searchRange = maxPow2 * 2
        val rangeShift = segCount * 2 - searchRange

        val subBaos = ByteArrayOutputStream(segCount * 8 + 32)
        val sub = DataOutputStream(subBaos)
        sub.writeShort(4) // format
        sub.writeShort(16 + segCount * 8) // length
        sub.writeShort(0) // language
        sub.writeShort(segCount * 2)
        sub.writeShort(searchRange)
        sub.writeShort(entrySel)
        sub.writeShort(rangeShift)
        for (ec in endCodes) sub.writeShort(ec)
        sub.writeShort(0) // reservedPad
        for (sc in startCodes) sub.writeShort(sc)
        for (dl in idDeltas) sub.writeShort(dl)
        for (k in 0 until segCount) sub.writeShort(0) // idRangeOffset
        sub.flush()
        val subBytes = subBaos.toByteArray()

        val baos = ByteArrayOutputStream(subBytes.size + 24)
        val dos = DataOutputStream(baos)
        dos.writeShort(0) // version
        dos.writeShort(2) // numTables: Unicode BMP (0,3) + Windows Unicode BMP (3,1)
        dos.writeShort(0); dos.writeShort(3); dos.writeInt(20)
        dos.writeShort(3); dos.writeShort(1); dos.writeInt(20)
        dos.write(subBytes)
        dos.flush()
        return baos.toByteArray()
    }

    private fun buildNameTable(): ByteArray {
        val entries = listOf(
            1 to "Senvia Retro Digital",
            2 to "Regular",
            3 to "Senvia-Retro-Digital-1.0",
            4 to "Senvia Retro Digital",
            5 to "Version 1.0",
            6 to "SenviaRetroDigital",
        )
        val strBaos = ByteArrayOutputStream(256)
        val recBaos = ByteArrayOutputStream(entries.size * 12)
        val recs = DataOutputStream(recBaos)
        for ((nameId, text) in entries) {
            val utf16 = text.toByteArray(Charsets.UTF_16BE)
            val off = strBaos.size()
            strBaos.write(utf16)
            recs.writeShort(3) // platformID: Windows
            recs.writeShort(1) // encodingID: Unicode BMP
            recs.writeShort(0x0409) // languageID: en-US
            recs.writeShort(nameId)
            recs.writeShort(utf16.size)
            recs.writeShort(off)
        }
        recs.flush()
        val recBytes = recBaos.toByteArray()
        val strBytes = strBaos.toByteArray()

        val baos = ByteArrayOutputStream(6 + recBytes.size + strBytes.size)
        val dos = DataOutputStream(baos)
        dos.writeShort(0) // format
        dos.writeShort(entries.size)
        dos.writeShort(6 + recBytes.size)
        dos.write(recBytes)
        dos.write(strBytes)
        dos.flush()
        return baos.toByteArray()
    }

    private fun buildRetroDigitalTtfBytes(): ByteArray {
        val glyphMap = buildGlyphMap()
        val sortedCps = glyphMap.keys.sorted()
        val numGlyphs = 1 + sortedCps.size

        val glyfBaos = ByteArrayOutputStream(16384)
        val locaList = IntArray(numGlyphs + 1)
        val lsbList = IntArray(numGlyphs)
        var maxPoints = 0
        var maxContours = 0
        var gXMin = Short.MAX_VALUE.toInt()
        var gYMin = Short.MAX_VALUE.toInt()
        var gXMax = Short.MIN_VALUE.toInt()
        var gYMax = Short.MIN_VALUE.toInt()
        var minLsb = Short.MAX_VALUE.toInt()
        var minRsb = Short.MAX_VALUE.toInt()
        var maxExtent = Short.MIN_VALUE.toInt()

        // Glyph 0 (.notdef): crisp hollow CRT rectangle
        val notdefRects = listOf(
            intArrayOf(100, 680, 520, 760),
            intArrayOf(100, 32, 520, 112),
            intArrayOf(100, 112, 180, 680),
            intArrayOf(440, 112, 520, 680),
        )
        for (gid in 0 until numGlyphs) {
            locaList[gid] = glyfBaos.size()
            val rects = if (gid == 0) notdefRects else (glyphMap[sortedCps[gid - 1]] ?: emptyList())
            val gb = buildSimpleGlyphBytes(rects)
            glyfBaos.write(gb)
            if (rects.isNotEmpty()) {
                var x0 = Short.MAX_VALUE.toInt(); var y0 = Short.MAX_VALUE.toInt()
                var x1 = Short.MIN_VALUE.toInt(); var y1 = Short.MIN_VALUE.toInt()
                for (rc in rects) {
                    if (rc[0] < x0) x0 = rc[0]
                    if (rc[1] < y0) y0 = rc[1]
                    if (rc[2] > x1) x1 = rc[2]
                    if (rc[3] > y1) y1 = rc[3]
                }
                lsbList[gid] = x0
                if (x0 < gXMin) gXMin = x0
                if (y0 < gYMin) gYMin = y0
                if (x1 > gXMax) gXMax = x1
                if (y1 > gYMax) gYMax = y1
                if (x0 < minLsb) minLsb = x0
                val rsb = ADV_WIDTH - x1
                if (rsb < minRsb) minRsb = rsb
                if (x1 > maxExtent) maxExtent = x1
                if (rects.size * 4 > maxPoints) maxPoints = rects.size * 4
                if (rects.size > maxContours) maxContours = rects.size
            }
        }
        locaList[numGlyphs] = glyfBaos.size()
        val glyfBytes = glyfBaos.toByteArray()

        val locaBaos = ByteArrayOutputStream((numGlyphs + 1) * 4)
        val locaDos = DataOutputStream(locaBaos)
        for (off in locaList) locaDos.writeInt(off)
        locaDos.flush()
        val locaBytes = locaBaos.toByteArray()

        val hmtxBaos = ByteArrayOutputStream(numGlyphs * 4)
        val hmtxDos = DataOutputStream(hmtxBaos)
        for (gid in 0 until numGlyphs) {
            hmtxDos.writeShort(ADV_WIDTH)
            hmtxDos.writeShort(lsbList[gid])
        }
        hmtxDos.flush()
        val hmtxBytes = hmtxBaos.toByteArray()

        val headBaos = ByteArrayOutputStream(54)
        val headDos = DataOutputStream(headBaos)
        headDos.writeShort(1); headDos.writeShort(0) // version 1.0
        headDos.writeInt(0x00010000) // fontRevision
        headDos.writeInt(0) // checkSumAdjustment placeholder
        headDos.writeInt(0x5F0F3CF5) // magicNumber
        headDos.writeShort(0x000B) // flags
        headDos.writeShort(UNITS_PER_EM)
        headDos.writeLong(0L); headDos.writeLong(0L) // created/modified
        headDos.writeShort(gXMin); headDos.writeShort(gYMin)
        headDos.writeShort(gXMax); headDos.writeShort(gYMax)
        headDos.writeShort(0) // macStyle
        headDos.writeShort(8) // lowestRecPPEM
        headDos.writeShort(2) // fontDirectionHint
        headDos.writeShort(1) // indexToLocFormat: 32-bit long offsets
        headDos.writeShort(0) // glyphDataFormat
        headDos.flush()
        val headBytes = headBaos.toByteArray()

        val hheaBaos = ByteArrayOutputStream(36)
        val hheaDos = DataOutputStream(hheaBaos)
        hheaDos.writeShort(1); hheaDos.writeShort(0)
        hheaDos.writeShort(ASCENDER); hheaDos.writeShort(DESCENDER); hheaDos.writeShort(LINE_GAP)
        hheaDos.writeShort(ADV_WIDTH)
        hheaDos.writeShort(minLsb); hheaDos.writeShort(minRsb); hheaDos.writeShort(maxExtent)
        hheaDos.writeShort(1); hheaDos.writeShort(0); hheaDos.writeShort(0)
        hheaDos.writeShort(0); hheaDos.writeShort(0); hheaDos.writeShort(0); hheaDos.writeShort(0)
        hheaDos.writeShort(0) // metricDataFormat
        hheaDos.writeShort(numGlyphs)
        hheaDos.flush()
        val hheaBytes = hheaBaos.toByteArray()

        val maxpBaos = ByteArrayOutputStream(32)
        val maxpDos = DataOutputStream(maxpBaos)
        maxpDos.writeInt(0x00010000)
        maxpDos.writeShort(numGlyphs)
        maxpDos.writeShort(maxPoints)
        maxpDos.writeShort(maxContours)
        maxpDos.writeShort(0); maxpDos.writeShort(0) // composite pts/contours
        maxpDos.writeShort(1) // maxZones
        maxpDos.writeShort(0); maxpDos.writeShort(0); maxpDos.writeShort(0); maxpDos.writeShort(0)
        maxpDos.writeShort(0); maxpDos.writeShort(0); maxpDos.writeShort(0); maxpDos.writeShort(0)
        maxpDos.flush()
        val maxpBytes = maxpBaos.toByteArray()

        val os2Baos = ByteArrayOutputStream(86)
        val os2Dos = DataOutputStream(os2Baos)
        os2Dos.writeShort(1) // version
        os2Dos.writeShort(ADV_WIDTH) // xAvgCharWidth
        os2Dos.writeShort(400) // usWeightClass (Regular)
        os2Dos.writeShort(5) // usWidthClass (Medium)
        os2Dos.writeShort(0) // fsType (installable)
        os2Dos.writeShort(450); os2Dos.writeShort(500); os2Dos.writeShort(0); os2Dos.writeShort(120)
        os2Dos.writeShort(450); os2Dos.writeShort(500); os2Dos.writeShort(0); os2Dos.writeShort(420)
        os2Dos.writeShort(50); os2Dos.writeShort(350) // strikeout
        os2Dos.writeShort(0) // sFamilyClass
        os2Dos.write(byteArrayOf(2, 0, 5, 9, 0, 0, 0, 0, 0, 0)) // PANOSE monospace
        os2Dos.writeInt(0x00000001) // ulUnicodeRange1: Basic Latin
        os2Dos.writeInt(0); os2Dos.writeInt(0); os2Dos.writeInt(0)
        os2Dos.write("SENV".toByteArray(Charsets.US_ASCII)) // achVendID
        os2Dos.writeShort(0x0040) // fsSelection: REGULAR
        os2Dos.writeShort(sortedCps.first())
        os2Dos.writeShort(sortedCps.last())
        os2Dos.writeShort(ASCENDER); os2Dos.writeShort(DESCENDER); os2Dos.writeShort(LINE_GAP)
        os2Dos.writeShort(ASCENDER + 40); os2Dos.writeShort(-DESCENDER + 20)
        os2Dos.writeInt(1); os2Dos.writeInt(0) // ulCodePageRange1/2
        os2Dos.flush()
        val os2Bytes = os2Baos.toByteArray()

        val postBaos = ByteArrayOutputStream(32)
        val postDos = DataOutputStream(postBaos)
        postDos.writeInt(0x00030000) // format 3.0 (no glyph names)
        postDos.writeInt(0) // italicAngle
        postDos.writeShort(-100) // underlinePosition
        postDos.writeShort(50) // underlineThickness
        postDos.writeInt(1) // isFixedPitch
        postDos.writeInt(0); postDos.writeInt(0); postDos.writeInt(0); postDos.writeInt(0)
        postDos.flush()
        val postBytes = postBaos.toByteArray()

        val cmapBytes = buildCmapTable(sortedCps)
        val nameBytes = buildNameTable()

        val tables = listOf(
            "OS/2" to os2Bytes,
            "cmap" to cmapBytes,
            "glyf" to glyfBytes,
            "head" to headBytes,
            "hhea" to hheaBytes,
            "hmtx" to hmtxBytes,
            "loca" to locaBytes,
            "maxp" to maxpBytes,
            "name" to nameBytes,
            "post" to postBytes,
        ).sortedBy { it.first }

        val numTables = tables.size
        val headerSize = 12 + numTables * 16
        val bodyBaos = ByteArrayOutputStream(glyfBytes.size + 4096)
        val dirBaos = ByteArrayOutputStream(numTables * 16)
        val dirDos = DataOutputStream(dirBaos)
        var headOffset = 0

        for ((tag, rawBytes) in tables) {
            val padded = pad4(rawBytes)
            val off = headerSize + bodyBaos.size()
            if (tag == "head") headOffset = off
            dirDos.write(tag.toByteArray(Charsets.US_ASCII))
            dirDos.writeInt(checksum32(padded))
            dirDos.writeInt(off)
            dirDos.writeInt(rawBytes.size)
            bodyBaos.write(padded)
        }
        dirDos.flush()

        val finalBaos = ByteArrayOutputStream(headerSize + bodyBaos.size())
        val finalDos = DataOutputStream(finalBaos)
        finalDos.writeInt(0x00010000) // sfntVersion
        finalDos.writeShort(numTables)
        finalDos.writeShort(128) // searchRange (8 * 16)
        finalDos.writeShort(3) // entrySelector (log2(8))
        finalDos.writeShort(numTables * 16 - 128) // rangeShift
        finalDos.write(dirBaos.toByteArray())
        finalDos.write(bodyBaos.toByteArray())
        finalDos.flush()

        val full = finalBaos.toByteArray()
        val totalSum = checksum32(full)
        val adj = (0xB1B0AFBAL - (totalSum.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        full[headOffset + 8] = ((adj ushr 24) and 0xFF).toByte()
        full[headOffset + 9] = ((adj ushr 16) and 0xFF).toByte()
        full[headOffset + 10] = ((adj ushr 8) and 0xFF).toByte()
        full[headOffset + 11] = (adj and 0xFF).toByte()
        return full
    }
}


