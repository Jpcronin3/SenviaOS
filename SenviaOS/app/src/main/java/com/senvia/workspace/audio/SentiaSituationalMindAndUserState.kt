package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.View
import android.view.ViewGroup
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// === BEGIN SENVIA_PATCH_176_SENTIA_MIND_WORLD ===
/**
 * Lightweight single-photo luminance/silhouette -> 3D Wavefront .obj relief generator
 * so Sentia can mint a lightweight 3D visual token directly from a camera crop without cloud APIs.
 */
object SentiaPhotoToObjConverter {
    @JvmStatic
    fun extrudeBitmapToReliefObj(baseDir: File, bmp: Bitmap, slug: String, gridRes: Int = 36): File? {
        val dir = File(baseDir, "Sentia/visual_models")
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, "$slug.obj")
        val opts = SentiaPhotoToObjEngine.PhotoObjOptions(gridRes = gridRes.coerceIn(14, 64))
        return SentiaPhotoToObjEngine.buildReliefObj(outFile, bmp, slug, opts)?.file
    }
}

/**
 * SentiaSituationalMind: Mental World Model + Optical-Flow Spoof Arbitrator + 64x32 RGB Pixel-Art Canvas.
 * Infers & expresses:
 *   - Sky / Time / Weather : SUNNY_DAY, CLEAR_NIGHT, RAINING, WINDY_OVERCAST
 *   - Enclosure            : INSIDE, OUTSIDE
 *   - Crowd / Density      : QUIET, ACTIVE, CROWDED
 *   - Source Authenticity  : REAL_PRESENCE, TV_OR_MEDIA_SPOOF, SPEAKER_SPOOF, AMBIENT_BG
 *   - Active Entity        : CAT_PURR, CAT_MEOW, DOG, FAN_HUM, HUMAN_VOICE, MUSIC_BEAT, NONE
 */
class SentiaSituationalMind {
    enum class SkyWeatherState { SUNNY_DAY, CLEAR_NIGHT, RAINING, OVERCAST }
    enum class EnclosureState { INSIDE, OUTSIDE }
    enum class CrowdState { QUIET, FOCUSED, CROWDED }
    enum class SpoofVerdict { REAL_PRESENCE, TV_SCREEN_MEDIA, SPEAKER_SPOOF, AMBIENT_FIELD }
    enum class FocusEntity { NONE, CAT_PURR, CAT_MEOW, DOG, HUMAN_VOICE, TV_SET, FAN_APPLIANCE, MUSIC }

    val canvasW = 64
    val canvasH = 32
    val argbPixels = IntArray(canvasW * canvasH)

    @Volatile var skyState = SkyWeatherState.CLEAR_NIGHT; private set
    @Volatile var enclosure = EnclosureState.INSIDE; private set
    @Volatile var crowd = CrowdState.QUIET; private set
    @Volatile var spoofVerdict = SpoofVerdict.AMBIENT_FIELD; private set
    @Volatile var focusEntity = FocusEntity.NONE; private set
    @Volatile var thoughtSummary: String = "Quiet indoor night"
        private set

    // Rolling optical-acoustic correlation buffers (Q15.16 -> normalized float)
    private val opticalHist = FloatArray(16)
    private val acousticHist = FloatArray(16)
    private var histCursor = 0
    private var latestFlowNorm = 0f
    private var latestScreenFlicker = 0f
    private var manualOrSensorLux = -1f
    private var rainStreakFrames = 0
    private var crowdVoiceStreak = 0
    private var animTick = 0

    fun ingestOpticalFlowQ16(flowMagQ16: Int, screenFlickerScore: Float = 0f, ambientLuxNorm: Float = -1f) {
        latestFlowNorm = (flowMagQ16.toFloat() / 65536.0f).coerceIn(0f, 2f)
        latestScreenFlicker = screenFlickerScore.coerceIn(0f, 1f)
        if (ambientLuxNorm >= 0f) manualOrSensorLux = ambientLuxNorm.coerceIn(0f, 1f)
    }

    /** Updates Sentia's mental model from 16-band spectrum, matched concept, optical flow, and clock/lux. */
    @Synchronized
    fun updateFromSpectrumAndMatch(
        bandNorm16: FloatArray,
        matchedId: String?,
        matchedLabel: String,
        confidence: Float
    ) {
        if (bandNorm16.size < 16) return
        animTick++

        var totalE = 0f
        var lowMainsAndRoom = 0f   // 45..190 Hz (indoor mains/room modes)
        var voiceMidE = 0f         // 300..2800 Hz (speech/crowd/animals)
        var rainPatterHighE = 0f   // 2.8..12.8 kHz (broadband rain droplets)
        var ultraHighShelf = 0f    // 16.5..20 kHz (often brickwalled on compressed TV/streams)

        for (b in 0 until 16) {
            val v = bandNorm16[b]
            totalE += v
            if (b in 1..3) lowMainsAndRoom += v
            if (b in 5..9) voiceMidE += v
            if (b in 10..13) rainPatterHighE += v
            if (b >= 14) ultraHighShelf += v
        }
        val meanE = totalE / 16f

        // Record joint optical + acoustic history for spoof correlation
        opticalHist[histCursor] = latestFlowNorm
        acousticHist[histCursor] = meanE
        histCursor = (histCursor + 1) and 15

        // 1. Diurnal Day/Night + Rain inference
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isNightClock = (hour < 6 || hour >= 19)
        val isDark = if (manualOrSensorLux >= 0f) (manualOrSensorLux < 0.25f) else isNightClock

        // Rain: sustained diffuse mid-high pink broadband energy without dominant low vocal chest peaks
        val flatBroadbandRain = (rainPatterHighE > 1.35f) &&
            (rainPatterHighE > lowMainsAndRoom * 1.15f) &&
            (matchedId == null)
        rainStreakFrames = if (flatBroadbandRain) (rainStreakFrames + 1).coerceAtMost(60) else (rainStreakFrames - 1).coerceAtLeast(0)

        skyState = when {
            rainStreakFrames >= 8 -> SkyWeatherState.RAINING
            isDark -> SkyWeatherState.CLEAR_NIGHT
            manualOrSensorLux in 0.25f..0.48f -> SkyWeatherState.OVERCAST
            else -> SkyWeatherState.SUNNY_DAY
        }

        // 2. Inside vs Outside inference (indoor room-mode warmth / 60Hz hum vs open diffuse air)
        val indoorRatio = if (totalE > 0.4f) (lowMainsAndRoom / totalE) else 0.28f
        enclosure = if (indoorRatio >= 0.21f || latestScreenFlicker > 0.35f) {
            EnclosureState.INSIDE
        } else {
            EnclosureState.OUTSIDE
        }

        // 3. Quiet vs Focused vs Crowded
        val highVoiceDensity = (voiceMidE > 2.4f && meanE > 0.36f)
        crowdVoiceStreak = if (highVoiceDensity) (crowdVoiceStreak + 1).coerceAtMost(40) else (crowdVoiceStreak - 1).coerceAtLeast(0)
        crowd = when {
            totalE < 1.15f -> CrowdState.QUIET
            crowdVoiceStreak >= 10 -> CrowdState.CROWDED
            else -> CrowdState.FOCUSED
        }

        // 4. Optical-Flow Spoof & TV/Speaker Arbitration
        val avCorr = computeOpticalAcousticCorrelation()
        val codecBrickwall = (voiceMidE > 1.4f && ultraHighShelf < 0.04f && lowMainsAndRoom < 0.22f)
        spoofVerdict = when {
            latestScreenFlicker >= 0.45f || (codecBrickwall && latestFlowNorm < 0.04f && meanE > 0.22f) ->
                SpoofVerdict.TV_SCREEN_MEDIA
            confidence >= 0.82f && latestFlowNorm < 0.02f && avCorr < 0.10f && matchedId != "cat_purr" ->
                SpoofVerdict.SPEAKER_SPOOF
            latestFlowNorm >= 0.05f && avCorr >= 0.18f ->
                SpoofVerdict.REAL_PRESENCE
            else ->
                SpoofVerdict.AMBIENT_FIELD
        }

        // 5. Active Entity Selection
        focusEntity = when {
            spoofVerdict == SpoofVerdict.TV_SCREEN_MEDIA -> FocusEntity.TV_SET
            matchedId == "cat_purr" && confidence >= 0.80f -> FocusEntity.CAT_PURR
            matchedId == "cat_meow" && confidence >= 0.80f -> FocusEntity.CAT_MEOW
            matchedId == "dog_bark" && confidence >= 0.80f -> FocusEntity.DOG
            matchedId?.contains("fan") == true -> FocusEntity.FAN_APPLIANCE
            matchedId?.contains("speech") == true -> FocusEntity.HUMAN_VOICE
            bandNorm16[0] > 0.58f && bandNorm16[1] > 0.55f -> FocusEntity.MUSIC
            else -> FocusEntity.NONE
        }

        // Compose concise natural-language mental model caption
        val whereStr = if (enclosure == EnclosureState.INSIDE) "Inside" else "Outside"
        val skyStr = when (skyState) {
            SkyWeatherState.RAINING -> "rain"
            SkyWeatherState.CLEAR_NIGHT -> "night"
            SkyWeatherState.SUNNY_DAY -> "sun"
            SkyWeatherState.OVERCAST -> "overcast"
        }
        val crowdStr = when (crowd) {
            CrowdState.QUIET -> "quiet"
            CrowdState.CROWDED -> "crowded"
            CrowdState.FOCUSED -> "active"
        }
        val entityStr = when (focusEntity) {
            FocusEntity.TV_SET -> " | TV/media playing"
            FocusEntity.CAT_PURR -> " | cat purring"
            FocusEntity.CAT_MEOW -> if (spoofVerdict == SpoofVerdict.SPEAKER_SPOOF) " | cat (speaker?)" else " | cat nearby"
            FocusEntity.DOG -> " | dog"
            FocusEntity.FAN_APPLIANCE -> " | fan hum"
            FocusEntity.HUMAN_VOICE -> " | voice"
            FocusEntity.MUSIC -> " | music pulse"
            FocusEntity.NONE -> ""
        }
        thoughtSummary = "$whereStr, $skyStr, $crowdStr$entityStr"

        renderMindPixelCanvas64x32()
    }

    private fun computeOpticalAcousticCorrelation(): Float {
        var mO = 0f; var mA = 0f
        for (i in 0 until 16) { mO += opticalHist[i]; mA += acousticHist[i] }
        mO /= 16f; mA /= 16f
        var num = 0f; var dO = 0f; var dA = 0f
        for (i in 0 until 16) {
            val xo = opticalHist[i] - mO
            val xa = acousticHist[i] - mA
            num += xo * xa; dO += xo * xo; dA += xa * xa
        }
        val denom = sqrt(dO * dA)
        return if (denom > 1e-5f) (num / denom).coerceIn(-1f, 1f) else 0f
    }

    /** Composites Sentia's mental model onto a 64x32 ARGB pixel-art sprite buffer. */
    private fun renderMindPixelCanvas64x32() {
        // 1. Sky backdrop
        val skyTop = when (skyState) {
            SkyWeatherState.CLEAR_NIGHT -> 0xFF0B1026.toInt()
            SkyWeatherState.RAINING     -> 0xFF16222F.toInt()
            SkyWeatherState.OVERCAST    -> 0xFF37474F.toInt()
            SkyWeatherState.SUNNY_DAY   -> 0xFF1976D2.toInt()
        }
        val groundCol = if (enclosure == EnclosureState.INSIDE) 0xFF261E1B.toInt() else 0xFF1B3320.toInt()

        for (y in 0 until canvasH) {
            val rowCol = if (y < 22) skyTop else groundCol
            val base = y * canvasW
            for (x in 0 until canvasW) argbPixels[base + x] = rowCol
        }

        // 2. Sun / Crescent Moon / Raindrops
        when (skyState) {
            SkyWeatherState.SUNNY_DAY -> {
                fillCircle(53, 7, 4, 0xFFFFD54F.toInt())
                setPx(53, 1, 0xFFFFF176.toInt()); setPx(53, 13, 0xFFFFF176.toInt())
                setPx(47, 7, 0xFFFFF176.toInt()); setPx(59, 7, 0xFFFFF176.toInt())
            }
            SkyWeatherState.CLEAR_NIGHT -> {
                fillCircle(53, 7, 3, 0xFFFFF59D.toInt())
                fillCircle(55, 6, 3, skyTop) // Crescent cutout
                setPx(12, 5, 0xFFE0F7FA.toInt())
                setPx(24, 8, 0xFFB2EBF2.toInt())
                if (animTick % 6 < 3) setPx(37, 4, 0xFFFFFFFF.toInt())
            }
            SkyWeatherState.RAINING -> {
                val dropCol = 0xFF4DD0E1.toInt()
                for (d in 0 until 18) {
                    val rx = (d * 11 + animTick * 2) % 60 + 2
                    val ry = (d * 7 + animTick * 3) % 20 + 1
                    setPx(rx, ry, dropCol)
                    setPx((rx - 1).coerceAtLeast(0), (ry + 1).coerceAtMost(21), dropCol)
                }
            }
            SkyWeatherState.OVERCAST -> {
                fillRect(42, 5, 58, 9, 0xFF90A4AE.toInt())
                fillRect(45, 3, 55, 6, 0xFFB0BEC5.toInt())
            }
        }

        // 3. Inside Window Frame vs Outside Horizon Trees
        if (enclosure == EnclosureState.INSIDE) {
            drawRectBorder(0, 0, canvasW - 1, canvasH - 1, 0xFF4E342E.toInt())
            // Window pane in upper-right framing the sky/weather
            drawRectBorder(41, 2, 61, 15, 0xFF6D4C41.toInt())
            setPx(51, 3, 0xFF6D4C41.toInt()); setPx(51, 14, 0xFF6D4C41.toInt())
        } else {
            // Outdoor pine silhouettes on horizon
            for (tx in intArrayOf(6, 14, 56)) {
                fillRect(tx, 19, tx + 1, 22, 0xFF3E2723.toInt())
                fillRect(tx - 2, 17, tx + 3, 19, 0xFF2E7D32.toInt())
                fillRect(tx - 1, 15, tx + 2, 17, 0xFF388E3C.toInt())
            }
        }

        // 4. Crowd silhouettes vs Quiet calm indicator
        when (crowd) {
            CrowdState.CROWDED -> {
                val bob = animTick % 2
                for ((idx, px) in intArrayOf(6, 12, 18, 24).withIndex()) {
                    val py = 18 + ((idx + bob) % 2)
                    fillRect(px, py, px + 2, 23, 0xFF90CAF9.toInt())     // Torso
                    fillRect(px, py - 3, px + 2, py - 1, 0xFFFFCC80.toInt()) // Head
                }
            }
            CrowdState.FOCUSED -> {
                fillRect(8, 19, 10, 24, 0xFF80CBC4.toInt())
                fillRect(8, 16, 10, 18, 0xFFFFCC80.toInt())
            }
            CrowdState.QUIET -> {
                // Gentle breathing lantern / zen ember
                val ember = if ((animTick / 4) % 2 == 0) 0xFF26A69A.toInt() else 0xFF80CBC4.toInt()
                fillRect(6, 25, 8, 27, ember)
            }
        }

        // 5. Active Focus Entity Sprite (Cat, Purr waves, TV set, Fan, Music)
        when (focusEntity) {
            FocusEntity.CAT_PURR, FocusEntity.CAT_MEOW -> {
                val catCol = if (spoofVerdict == SpoofVerdict.SPEAKER_SPOOF) 0xFFFFAB40.toInt() else 0xFFFFCC80.toInt()
                // Body + Head + Pointed Ears + Tail pixel sprite around x=28..38, y=20..28
                fillRect(28, 23, 35, 27, catCol) // Body
                fillRect(34, 20, 38, 24, catCol) // Head
                setPx(34, 19, catCol); setPx(38, 19, catCol) // Pointed ears
                setPx(37, 21, 0xFF00E676.toInt()) // Eye
                // Tail (curled if purring, upright if meowing)
                if (focusEntity == FocusEntity.CAT_PURR) {
                    fillRect(26, 25, 28, 27, catCol)
                    // Pulsing concentric purr vibration arcs
                    if (animTick % 4 < 2) {
                        setPx(31, 20, 0xFFE040FB.toInt()); setPx(32, 19, 0xFFE040FB.toInt())
                        setPx(29, 21, 0xFF80D8FF.toInt())
                    }
                } else {
                    fillRect(26, 19, 27, 24, catCol)
                    setPx(40, 20, 0xFF00E5FF.toInt()); setPx(41, 19, 0xFF00E5FF.toInt())
                }
            }
            FocusEntity.TV_SET -> {
                // Retro CRT / Flatscreen TV sprite with animated scanlines & speaker waves
                fillRect(25, 17, 39, 27, 0xFF37474F.toInt())
                val scr = if (animTick % 2 == 0) 0xFF00B0FF.toInt() else 0xFF40C4FF.toInt()
                fillRect(27, 19, 37, 25, scr)
                setPx(29, 15, 0xFFB0BEC5.toInt()); setPx(35, 15, 0xFFB0BEC5.toInt()) // Rabbit-ear / bezel indicator
                if (animTick % 3 == 0) {
                    setPx(41, 20, 0xFFFF5252.toInt()); setPx(42, 22, 0xFFFF5252.toInt())
                }
            }
            FocusEntity.FAN_APPLIANCE -> {
                fillCircle(32, 23, 4, 0xFF455A64.toInt())
                val phase = animTick % 2
                if (phase == 0) {
                    fillRect(29, 23, 35, 23, 0xFF80DEEA.toInt())
                    fillRect(32, 20, 32, 26, 0xFF80DEEA.toInt())
                } else {
                    setPx(30, 21, 0xFF80DEEA.toInt()); setPx(34, 25, 0xFF80DEEA.toInt())
                    setPx(34, 21, 0xFF80DEEA.toInt()); setPx(30, 25, 0xFF80DEEA.toInt())
                }
            }
            FocusEntity.MUSIC -> {
                // Bouncing eighth-note pixel glyph
                val ny = 18 - (animTick % 3)
                fillRect(30, ny + 4, 32, ny + 6, 0xFF00E676.toInt())
                fillRect(32, ny, 32, ny + 5, 0xFF00E676.toInt())
                fillRect(32, ny, 36, ny + 1, 0xFF00E676.toInt())
            }
            else -> {}
        }
    }

    /** Optional 2x4 Braille export (32 cols x 8 rows) of the exact 64x32 Mind's Eye pixel scene. */
    @Synchronized
    fun exportMindCanvasAsBrailleLines(): Array<String> {
        val cols = canvasW / 2
        val rows = canvasH / 4
        return Array(rows) { r ->
            val chars = CharArray(cols)
            val y0 = r * 4
            for (c in 0 until cols) {
                val x0 = c * 2
                var mask = 0
                if (isLit(x0, y0))         mask = mask or 0x01
                if (isLit(x0, y0 + 1))     mask = mask or 0x02
                if (isLit(x0, y0 + 2))     mask = mask or 0x04
                if (isLit(x0 + 1, y0))     mask = mask or 0x08
                if (isLit(x0 + 1, y0 + 1)) mask = mask or 0x10
                if (isLit(x0 + 1, y0 + 2)) mask = mask or 0x20
                if (isLit(x0, y0 + 3))     mask = mask or 0x40
                if (isLit(x0 + 1, y0 + 3)) mask = mask or 0x80
                chars[c] = (0x2800 + mask).toChar()
            }
            String(chars)
        }
    }

    private fun isLit(x: Int, y: Int): Boolean {
        val px = argbPixels[y * canvasW + x]
        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF
        return (r + g + b) > 155
    }

    private fun setPx(x: Int, y: Int, argb: Int) {
        if (x in 0 until canvasW && y in 0 until canvasH) {
            argbPixels[y * canvasW + x] = argb
        }
    }

    private fun fillRect(x0: Int, y0: Int, x1: Int, y1: Int, argb: Int) {
        for (y in y0.coerceAtLeast(0)..y1.coerceAtMost(canvasH - 1)) {
            val base = y * canvasW
            for (x in x0.coerceAtLeast(0)..x1.coerceAtMost(canvasW - 1)) {
                argbPixels[base + x] = argb
            }
        }
    }

    private fun drawRectBorder(x0: Int, y0: Int, x1: Int, y1: Int, argb: Int) {
        for (x in x0..x1) { setPx(x, y0, argb); setPx(x, y1, argb) }
        for (y in y0..y1) { setPx(x0, y, argb); setPx(x1, y, argb) }
    }

    private fun fillCircle(cx: Int, cy: Int, rad: Int, argb: Int) {
        val r2 = rad * rad
        for (dy in -rad..rad) {
            for (dx in -rad..rad) {
                if (dx * dx + dy * dy <= r2) setPx(cx + dx, cy + dy, argb)
            }
        }
    }
}
// === END SENVIA_PATCH_176_SENTIA_MIND_WORLD ===

// === BEGIN SENVIA_PATCH_176_HOME_MIND_BUS ===
object SentiaMindSharedBus {
    private const val VIEW_TAG = "SENTIA_MIND_CANOPY_TILE"

    val mind = SentiaSituationalMind()

    @Volatile var showBrailleOnHomeTile: Boolean = false
    @Volatile var coreSuspended: Boolean = false
    @Volatile var frameGeneration: Int = 1
        private set
    @Volatile private var lastEnginePushMs: Long = 0L

    @JvmStatic
    fun setCoreSuspended(context: Context?, suspended: Boolean) {
        coreSuspended = suspended
        if (suspended) {
            detachMotionTelemetry()
            pausePassiveHomeCapture()
        } else if (context != null) {
            attachMotionTelemetry(context)
        }
    }

    private var passiveSpectrum: SystemWideSpectrumBridge? = null
    private var passiveMatcher: ReferenceSoundMatcher? = null
    private var sharedDrawableInstance: Drawable? = null

    @JvmStatic
    fun notifyEngineFrameUpdated() {
        userState.evaluateAndRender(mind, true)
        userFrameGeneration++
        lastEnginePushMs = System.currentTimeMillis()
        frameGeneration++
    }

    @JvmStatic
    fun pushHomeMieVerdict(
        flowMagQ16: Int,
        mieVerdict: String = "",
        screenFlickerScore: Float = 0f,
        ambientLuxNorm: Float = -1f
    ) {
        val upper = mieVerdict.uppercase(Locale.US)
        val adjustedFlowQ16 = when {
            upper.contains("SPEAKER_SPOOF") || upper.contains("STATIC") -> min(flowMagQ16, 512)
            upper.contains("CONFIRMED_MOTION") -> max(flowMagQ16, 8192)
            else -> flowMagQ16
        }
        val adjustedFlicker = if (upper.contains("TV") || upper.contains("SCREEN")) {
            max(screenFlickerScore, 0.72f)
        } else {
            screenFlickerScore
        }
        mind.ingestOpticalFlowQ16(adjustedFlowQ16, adjustedFlicker, ambientLuxNorm)
        userState.ingestOpticalFlowNorm(adjustedFlowQ16 / 65536.0f)
        frameGeneration++
    }

    private val liveBandsNorm16 = FloatArray(16)
    @Volatile private var latestLuxNorm: Float = -1f

    @JvmStatic
    fun ingestLiveBands16AndOptical(
        bands16Permille: IntArray,
        opticalFlowQ16: Int = 0,
        verdictLabel: String = "",
        isSynthPlaying: Boolean = false,
    ) {
        if (bands16Permille.size < 16) return
        var sumSq = 0f
        for (i in 0 until 16) {
            val v = (bands16Permille[i].coerceIn(0, 1000) / 1000f)
            liveBandsNorm16[i] = v
            sumSq += v * v
        }
        val norm = sqrt(sumSq)
        if (norm > 0.04f) {
            val inv = 1f / norm
            for (i in 0 until 16) liveBandsNorm16[i] = (liveBandsNorm16[i] * inv).coerceIn(0f, 1f)
        }
        if (opticalFlowQ16 > 0 || verdictLabel.isNotBlank() || latestLuxNorm >= 0f) {
            pushHomeMieVerdict(
                flowMagQ16 = opticalFlowQ16,
                mieVerdict = verdictLabel,
                ambientLuxNorm = latestLuxNorm,
            )
        }
        var matcher = passiveMatcher
        if (matcher == null) {
            matcher = ReferenceSoundMatcher(44100)
            passiveMatcher = matcher
        }
        val verdict = matcher.evaluateSpectrum16(liveBandsNorm16)
        mind.updateFromSpectrumAndMatch(liveBandsNorm16, verdict.matchedId, verdict.matchedLabel, verdict.similarity)
        userState.evaluateAndRender(mind, isSynthPlaying)
        lastEnginePushMs = System.currentTimeMillis()
        frameGeneration++
        userFrameGeneration++
    }

    @JvmStatic
    fun tickPassiveHomeRefresh(enableSystemVisualizer: Boolean = false) {
        val now = System.currentTimeMillis()
        if (now - lastEnginePushMs < 450L) return

        // Prefer active playback FFT spectrum when audio/MIDI is playing so the Mind tile reacts even without Visualizer(0)
        val pbBands = SenviaPlaybackSpectrumBus.latestBandsCopy()
        val pbEnergy = pbBands.sum()
        if (pbEnergy > 90) {
            ingestLiveBands16AndOptical(
                bands16Permille = pbBands,
                opticalFlowQ16 = EngineEarOpticalConfirm.latestResult.flowMagQ16,
                verdictLabel = EngineEarOpticalConfirm.latestResult.verdictLabel,
                isSynthPlaying = EngineEarMidiEngine.seqPlaying || EngineEarMidiEngine.avGenerativeArpPlaying,
            )
            return
        }

        var bridge = passiveSpectrum
        if (bridge == null) {
            bridge = SystemWideSpectrumBridge(44100)
            passiveSpectrum = bridge
        }
        if (enableSystemVisualizer && !bridge.isSystemSessionZeroActive) {
            bridge.setSystemWideEnabled(true)
        }
        var matcher = passiveMatcher
        if (matcher == null) {
            matcher = ReferenceSoundMatcher(44100)
            passiveMatcher = matcher
        }
        val verdict = matcher.evaluateSpectrum16(bridge.bandNorm)
        mind.updateFromSpectrumAndMatch(bridge.bandNorm, verdict.matchedId, verdict.matchedLabel, verdict.similarity)
        frameGeneration++
    }

    @JvmStatic
    fun pausePassiveHomeCapture() {
        passiveSpectrum?.stopSystemWideCapture()
    }

    @JvmStatic
    fun createCanopyTileDrawable(density: Float = 2.0f): Drawable {
        return object : Drawable() {
            private val dp = density.coerceAtLeast(1f)
            private val tileBitmap = Bitmap.createBitmap(mind.canvasW, mind.canvasH, Bitmap.Config.ARGB_8888)
            private val mappedPixels = IntArray(mind.canvasW * mind.canvasH)
            private var uploadedGen = -1
            private var lastPaletteOrd = -1
            private val srcRect = Rect(0, 0, mind.canvasW, mind.canvasH)
            private val dstRect = RectF()
            private val cardRect = RectF()
            private val scanPaint = Paint()

            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = 0xFF0B1017.toInt()
            }
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.75f * dp
            }
            private val pixelPaint = Paint().apply {
                isFilterBitmap = false
                isAntiAlias = false
                isDither = false
            }
            private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.MONOSPACE
                textSize = 10.5f * dp
                textAlign = Paint.Align.LEFT
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.width() <= 8 || b.height() <= 8) return

                cardRect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
                canvas.drawRoundRect(cardRect, 8f * dp, 8f * dp, bgPaint)

                val accentCol = when (mind.spoofVerdict) {
                    SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE   -> 0xFF00E676.toInt()
                    SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA -> 0xFF40C4FF.toInt()
                    SentiaSituationalMind.SpoofVerdict.SPEAKER_SPOOF   -> 0xFFFFAB40.toInt()
                    else                                               -> 0xFF37474F.toInt()
                }
                borderPaint.color = accentCol
                cardRect.inset(dp, dp)
                canvas.drawRoundRect(cardRect, 7f * dp, 7f * dp, borderPaint)

                val pad = 6f * dp
                val headerH = 15f * dp
                val footerH = 16f * dp

                hudTextPaint.textSize = 9.5f * dp
                hudTextPaint.color = 0xFF90A4AE.toInt()
                canvas.drawText("SENTIA MIND", b.left + pad, b.top + pad + 9f * dp, hudTextPaint)

                val mieTag = when (mind.spoofVerdict) {
                    SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE   -> "MIE:LIVE"
                    SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA -> "MIE:TV/MEDIA"
                    SentiaSituationalMind.SpoofVerdict.SPEAKER_SPOOF   -> "MIE:SPOOF?"
                    else                                               -> "MIE:FIELD"
                }
                hudTextPaint.color = accentCol
                hudTextPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(mieTag, b.right - pad, b.top + pad + 9f * dp, hudTextPaint)
                hudTextPaint.textAlign = Paint.Align.LEFT

                val availW = (b.width() - pad * 2f).coerceAtLeast(32f)
                val availH = (b.height() - headerH - footerH - pad).coerceAtLeast(24f)
                val viewTop = b.top + headerH + 2f * dp

                if (!showBrailleOnHomeTile) {
                    val curGen = frameGeneration
                    if (uploadedGen != curGen || lastPaletteOrd != SentiaPixelRenderer.activePalette.ordinal) {
                        synchronized(mind) {
                            SentiaPixelRenderer.applyPaletteToBuffer(mind.argbPixels, mappedPixels)
                            tileBitmap.setPixels(mappedPixels, 0, mind.canvasW, 0, 0, mind.canvasW, mind.canvasH)
                        }
                        uploadedGen = curGen
                        lastPaletteOrd = SentiaPixelRenderer.activePalette.ordinal
                    }
                    val scale = min(availW / 64f, availH / 32f)
                    val drawW = 64f * scale
                    val drawH = 32f * scale
                    val dx = b.left + (b.width() - drawW) * 0.5f
                    val dy = viewTop + (availH - drawH) * 0.5f
                    dstRect.set(dx, dy, dx + drawW, dy + drawH)
                    canvas.drawBitmap(tileBitmap, srcRect, dstRect, pixelPaint)
                    SentiaPixelRenderer.drawScanlines(canvas, dstRect, 32, scanPaint)
                } else {
                    val lines = mind.exportMindCanvasAsBrailleLines()
                    hudTextPaint.color = 0xFF80D8FF.toInt()
                    hudTextPaint.textAlign = Paint.Align.CENTER
                    val rowH = availH / lines.size.toFloat()
                    hudTextPaint.textSize = (rowH * 0.88f).coerceIn(7f * dp, 12f * dp)
                    for (i in lines.indices) {
                        canvas.drawText(lines[i], b.exactCenterX(), viewTop + (i + 0.84f) * rowH, hudTextPaint)
                    }
                    hudTextPaint.textAlign = Paint.Align.LEFT
                }

                hudTextPaint.textSize = 10f * dp
                hudTextPaint.color = 0xFFE0E6ED.toInt()
                canvas.drawText(mind.thoughtSummary, b.left + pad, b.bottom - 5f * dp, hudTextPaint)
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) { pixelPaint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.OPAQUE
        }
    }

    @JvmStatic
    fun mountIntoHomeContainer(
        cardContainer: ViewGroup,
        heightDp: Int = 116,
        refreshMs: Long = 200L,
        enableSystemAudio: Boolean = false,
        onLongPressLaunchStudio: (() -> Unit)? = null
    ): View {
        val existing = cardContainer.findViewWithTag<View>(VIEW_TAG)
        if (existing != null) return existing

        val ctx = cardContainer.context
        val density = ctx.resources.displayMetrics.density
        val hostView = View(ctx).apply {
            tag = VIEW_TAG
            background = createCanopyTileDrawable(density)
            isClickable = true
            isLongClickable = (onLongPressLaunchStudio != null)
            this.contentDescription = "Sentia Situational Mind Tile"
        }

        val lp = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (heightDp * density).toInt()
        ).apply {
            val m = (4f * density).toInt()
            setMargins(m, m, m, m)
        }

        val ticker = object : Runnable {
            override fun run() {
                if (hostView.isAttachedToWindow && hostView.windowVisibility == View.VISIBLE && hostView.isShown) {
                    if (coreSuspended) {
                        hostView.postDelayed(this, 2500L)
                        return
                    }
                    tickPassiveHomeRefresh(enableSystemAudio)
                    hostView.invalidate()
                    hostView.postDelayed(this, refreshMs.coerceAtLeast(100L))
                }
            }
        }

        hostView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeCallbacks(ticker)
                v.post(ticker)
            }
            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(ticker)
                pausePassiveHomeCapture()
            }
        })

        hostView.setOnClickListener {
            notifyUserTouch("HOME")
            val act = ctx as? android.app.Activity
            if (onLongPressLaunchStudio != null) {
                onLongPressLaunchStudio.invoke()
            } else if (act != null) {
                showDeepInspectorDialog(act)
            } else {
                showBrailleOnHomeTile = !showBrailleOnHomeTile
                frameGeneration++
                hostView.invalidate()
            }
        }

        hostView.setOnLongClickListener {
            showBrailleOnHomeTile = !showBrailleOnHomeTile
            frameGeneration++
            hostView.invalidate()
            true
        }

        cardContainer.addView(hostView, lp)
        return hostView
    }

    @JvmStatic
    fun drawIntoCanvasSlot(canvas: Canvas, left: Int, top: Int, right: Int, bottom: Int, density: Float = 2.0f) {
        var d = sharedDrawableInstance
        if (d == null) {
            d = createCanopyTileDrawable(density)
            sharedDrawableInstance = d
        }
        d.setBounds(left, top, right, bottom)
        d.draw(canvas)
    }

// === BEGIN SENVIA_PATCH_176_SHARED_BUS_USER_EXT ===
    private const val USER_VIEW_TAG = "SENTIA_USER_STATE_CANOPY_TILE"
    val userState = SentiaUserStateModel()

    @Volatile var showBrailleOnUserTile: Boolean = false
    @Volatile var userFrameGeneration: Int = 1
        private set

    private var accelManager: SensorManager? = null
    private var accelListener: SensorEventListener? = null

    @JvmStatic
    fun notifyUserTouch(moduleTag: String? = null) {
        userState.recordUserTouch(moduleTag)
        userState.evaluateAndRender(mind)
        userFrameGeneration++
    }

    private var lightListener: SensorEventListener? = null

    @JvmStatic
    fun attachMotionTelemetry(context: Context) {
        val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        accelManager = sm
        if (accelListener == null) {
            val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accel != null) {
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent?) {
                        val v = event?.values ?: return
                        if (v.size >= 3) {
                            userState.ingestAccelerometerXyz(v[0], v[1], v[2])
                        }
                    }
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                }
                sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_NORMAL)
                accelListener = listener
            }
        }
        if (lightListener == null) {
            val light = sm.getDefaultSensor(Sensor.TYPE_LIGHT)
            if (light != null) {
                val lListener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent?) {
                        val lux = event?.values?.firstOrNull() ?: return
                        val normLux = (kotlin.math.ln(1.0 + lux.coerceAtLeast(0f).toDouble()) / kotlin.math.ln(1001.0)).toFloat().coerceIn(0f, 1f)
                        latestLuxNorm = normLux
                        mind.ingestOpticalFlowQ16(EngineEarOpticalConfirm.latestResult.flowMagQ16, 0f, normLux)
                    }
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                }
                sm.registerListener(lListener, light, SensorManager.SENSOR_DELAY_NORMAL)
                lightListener = lListener
            }
        }
    }

    @JvmStatic
    fun detachMotionTelemetry() {
        accelListener?.let { l -> runCatching { accelManager?.unregisterListener(l) } }
        lightListener?.let { l -> runCatching { accelManager?.unregisterListener(l) } }
        accelListener = null
        lightListener = null
        accelManager = null
    }

    @JvmStatic
    fun tickUserStateRefresh(isSynthPlaying: Boolean = false) {
        userState.evaluateAndRender(mind, isSynthPlaying)
        userFrameGeneration++
    }

    @JvmStatic
    fun createUserStateCanopyDrawable(density: Float = 2.0f): Drawable {
        return object : Drawable() {
            private val dp = density.coerceAtLeast(1f)
            private val tileBitmap = Bitmap.createBitmap(userState.canvasW, userState.canvasH, Bitmap.Config.ARGB_8888)
            private val mappedPixels = IntArray(userState.canvasW * userState.canvasH)
            private var uploadedGen = -1
            private var lastPaletteOrd = -1
            private val srcRect = Rect(0, 0, userState.canvasW, userState.canvasH)
            private val dstRect = RectF()
            private val cardRect = RectF()
            private val scanPaint = Paint()

            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = 0xFF0B1017.toInt()
            }
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.75f * dp
            }
            private val pixelPaint = Paint().apply {
                isFilterBitmap = false
                isAntiAlias = false
                isDither = false
            }
            private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.MONOSPACE
                textSize = 10f * dp
                textAlign = Paint.Align.LEFT
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.width() <= 8 || b.height() <= 8) return

                cardRect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
                canvas.drawRoundRect(cardRect, 8f * dp, 8f * dp, bgPaint)

                val accent = userState.occupation.accentArgb
                borderPaint.color = accent
                cardRect.inset(dp, dp)
                canvas.drawRoundRect(cardRect, 7f * dp, 7f * dp, borderPaint)

                val pad = 6f * dp
                val headerH = 15f * dp
                val footerH = 16f * dp

                hudTextPaint.textSize = 9.5f * dp
                hudTextPaint.color = 0xFF90A4AE.toInt()
                canvas.drawText("OPERATOR STATE", b.left + pad, b.top + pad + 9f * dp, hudTextPaint)

                hudTextPaint.color = accent
                hudTextPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText("NEED:${userState.inferredNeed.suggestedModule}", b.right - pad, b.top + pad + 9f * dp, hudTextPaint)
                hudTextPaint.textAlign = Paint.Align.LEFT

                val availW = (b.width() - pad * 2f).coerceAtLeast(32f)
                val availH = (b.height() - headerH - footerH - pad).coerceAtLeast(24f)
                val viewTop = b.top + headerH + 2f * dp

                if (!showBrailleOnUserTile) {
                    val gen = userFrameGeneration
                    if (uploadedGen != gen || lastPaletteOrd != SentiaPixelRenderer.activePalette.ordinal) {
                        synchronized(userState) {
                            SentiaPixelRenderer.applyPaletteToBuffer(userState.argbPixels, mappedPixels)
                            tileBitmap.setPixels(mappedPixels, 0, userState.canvasW, 0, 0, userState.canvasW, userState.canvasH)
                        }
                        uploadedGen = gen
                        lastPaletteOrd = SentiaPixelRenderer.activePalette.ordinal
                    }
                    val scale = min(availW / 64f, availH / 32f)
                    val drawW = 64f * scale
                    val drawH = 32f * scale
                    val dx = b.left + (b.width() - drawW) * 0.5f
                    val dy = viewTop + (availH - drawH) * 0.5f
                    dstRect.set(dx, dy, dx + drawW, dy + drawH)
                    canvas.drawBitmap(tileBitmap, srcRect, dstRect, pixelPaint)
                    SentiaPixelRenderer.drawScanlines(canvas, dstRect, 32, scanPaint)
                } else {
                    val lines = userState.exportUserCanvasAsBrailleLines()
                    hudTextPaint.color = accent
                    hudTextPaint.textAlign = Paint.Align.CENTER
                    val rowH = availH / lines.size.toFloat()
                    hudTextPaint.textSize = (rowH * 0.88f).coerceIn(7f * dp, 12f * dp)
                    for (i in lines.indices) {
                        canvas.drawText(lines[i], b.exactCenterX(), viewTop + (i + 0.84f) * rowH, hudTextPaint)
                    }
                    hudTextPaint.textAlign = Paint.Align.LEFT
                }

                hudTextPaint.textSize = 10f * dp
                hudTextPaint.color = 0xFFE0E6ED.toInt()
                canvas.drawText(userState.statusCaption, b.left + pad, b.bottom - 5f * dp, hudTextPaint)
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) { pixelPaint.colorFilter = colorFilter }
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.OPAQUE
        }
    }

    /**
     * Mounts the 0xFF-opaque Operator State Tile inside SenviaHomeActivity's COGNITIVE_CORE card.
     * Short tap toggles Pixel Art <-> Braille; long press triggers the inferred need's suggested module!
     */
    @JvmStatic
    fun mountUserStateIntoHomeContainer(
        cardContainer: ViewGroup,
        heightDp: Int = 116,
        refreshMs: Long = 250L,
        onDispatchSuggestedNeed: ((String, SentiaUserStateModel.InferredNeed) -> Unit)? = null
    ): View {
        val existing = cardContainer.findViewWithTag<View>(USER_VIEW_TAG)
        if (existing != null) return existing

        val ctx = cardContainer.context
        val density = ctx.resources.displayMetrics.density
        val hostView = View(ctx).apply {
            tag = USER_VIEW_TAG
            background = createUserStateCanopyDrawable(density)
            isClickable = true
            isLongClickable = (onDispatchSuggestedNeed != null)
            this.contentDescription = "Sentia Operator State Tile"
        }

        val lp = ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (heightDp * density).toInt()
        ).apply {
            val m = (4f * density).toInt()
            setMargins(m, m, m, m)
        }

        val ticker = object : Runnable {
            override fun run() {
                if (hostView.isAttachedToWindow && hostView.windowVisibility == View.VISIBLE && hostView.isShown) {
                    tickUserStateRefresh()
                    hostView.invalidate()
                    hostView.postDelayed(this, refreshMs.coerceAtLeast(120L))
                }
            }
        }

        hostView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                attachMotionTelemetry(ctx)
                v.removeCallbacks(ticker)
                v.post(ticker)
            }
            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(ticker)
                detachMotionTelemetry()
            }
        })

        hostView.setOnClickListener {
            notifyUserTouch("HOME")
            val act = ctx as? android.app.Activity
            if (act != null) {
                showDeepInspectorDialog(act)
            } else {
                showBrailleOnUserTile = !showBrailleOnUserTile
                userFrameGeneration++
                hostView.invalidate()
            }
        }

        hostView.setOnLongClickListener {
            if (onDispatchSuggestedNeed != null) {
                onDispatchSuggestedNeed.invoke(userState.inferredNeed.suggestedModule, userState.inferredNeed)
            } else {
                showBrailleOnUserTile = !showBrailleOnUserTile
                userFrameGeneration++
                hostView.invalidate()
            }
            true
        }

        cardContainer.addView(hostView, lp)
        return hostView
    }

    /**
     * Full-scale Deep Situational Mind & User State Inspector Dialog opened directly from Home Screen tiles
     * or Sentia Core, with large readable canvases, 10-state activity breakdown, live state test/override,
     * easy Home tile visibility toggles, and 1-tap launch into Sentia Core Mind & 3D Lab.
     */
    @JvmStatic
    fun showDeepInspectorDialog(activity: android.app.Activity) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(activity)
        val scroll = android.widget.ScrollView(activity).apply {
            setBackgroundColor(0xFF06141B.toInt())
        }
        val col = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        scroll.addView(col)

        col.addView(android.widget.TextView(activity).apply {
            typeface = tf; textSize = 12.2f
            setTextColor(com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD)
            text = "🧠 SENTIA SITUATIONAL MIND & USER STATE — DEEP INSPECTOR"
            setPadding(0, 0, 0, (6 * d).toInt())
        })

        val summaryTv = android.widget.TextView(activity).apply {
            typeface = tf; textSize = 10.2f
            setTextColor(com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
            background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(
                0xFF0B1F27.toInt(),
                com.senvia.workspace.ui.SenviaUiChrome.BORDER_TEAL,
                10f * d,
                1,
            )
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        col.addView(summaryTv)

        val triadSlot = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        val triadView = SentiaPanoramicSystemHeart.mountConsolidatedHomeTileIntoContainer(
            cardContainer = triadSlot,
            heightDp = 232,
            refreshMs = 120L,
            onInspect = {
                SentiaPanoramicSystemHeart.useBrailleHeartMode = !SentiaPanoramicSystemHeart.useBrailleHeartMode
            },
        )
        col.addView(triadSlot)

        val explorerView = SentiaTriadStateSpaceEngine.createTriadStateSpaceExplorerView(activity)
        col.addView(explorerView)

        col.addView(android.widget.TextView(activity).apply {
            typeface = tf; textSize = 9.6f
            setTextColor(com.senvia.workspace.ui.SenviaUiChrome.ACCENT_GOLD)
            text = "Triad State-Space Self-Test Scenarios (ENV + USER + SYS):"
            setPadding(0, (2 * d).toInt(), 0, (4 * d).toInt())
        })
        val scenScroll = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (6 * d).toInt() }
        }
        val scenRow = android.widget.LinearLayout(activity).apply { orientation = android.widget.LinearLayout.HORIZONTAL }

        val mindBigSlot = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (6 * d).toInt() }
        }
        val userBigSlot = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        val mindView = View(activity).apply {
            background = createCanopyTileDrawable(d)
            layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (132 * d).toInt())
        }
        val userView = View(activity).apply {
            background = createUserStateCanopyDrawable(d)
            layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (132 * d).toInt())
        }
        mindBigSlot.addView(mindView)
        userBigSlot.addView(userView)

        fun refreshDeepText() {
            val snap = SentiaTriadStateSpaceEngine.captureSnapshot(activity, 0.35f)
            val m = mind
            val u = userState
            val ov = u.manualStateOverride?.shortTag ?: "AUTO"
            summaryTv.text =
                "SCENARIO: ${snap.activeScenarioId.uppercase(java.util.Locale.US)} | COHERENCE: ${(snap.triadCoherence01 * 100f).toInt()}% | H(user)=${String.format(java.util.Locale.US, "%.2f", snap.user.attentionEntropyBits)} bits\n" +
                    "ENV [6D]: ${snap.env.skyWeather}/${snap.env.enclosure}/${snap.env.crowd} | Spoof: ${snap.env.spoofVerdict} | Biome: ${snap.env.biomeId}\n" +
                    "USER [10D]: ${u.occupation.shortTag} (${u.attentionLocus.label}) → ${u.inferredNeed.cueText} | Mod: ${u.activeWorkspaceModule} ($ov)\n" +
                    "SYS [6D]: ${snap.sys.healthState} ${snap.sys.heartBpm}BPM | Batt=${(snap.sys.battery01 * 100f).toInt()}% | RAM=${snap.sys.availRamMb}/${snap.sys.totalRamMb}MB | SFS=${snap.sys.ramSfsAllocatedKb}KB | Eco=${snap.sys.ecoTier}\n" +
                    "Policies: Defer=${u.shouldDeferNonCriticalPrompts()} HandsFree=${u.prefersHandsFreeTts()} Quiet=${u.shouldMuteAudibleChimes()} | Mind: ${m.thoughtSummary}"
            triadView.invalidate()
            explorerView.invalidate()
            mindView.invalidate()
            userView.invalidate()
        }

        fun pill(lbl: String, stroke: Int, fill: Int = 0xFF0E252B.toInt(), fn: () -> Unit): android.widget.Button =
            android.widget.Button(activity).apply {
                text = lbl; typeface = tf; textSize = 9.4f; isAllCaps = false
                minHeight = 0; minimumHeight = 0
                setPadding((8 * d).toInt(), (7 * d).toInt(), (8 * d).toInt(), (7 * d).toInt())
                setTextColor(com.senvia.workspace.ui.SenviaUiChrome.TEXT_ICE)
                background = com.senvia.workspace.ui.SenviaUiChrome.roundedPanel(fill, stroke, 8f * d, 1)
                setOnClickListener { fn() }
            }

        for (sc in SentiaTriadStateSpaceEngine.TriadTestScenario.values()) {
            scenRow.addView(pill(sc.shortLabel, sc.accentArgb, if (SentiaTriadStateSpaceEngine.activeScenario == sc) 0xFF173A47.toInt() else 0xFF0D222B.toInt()) {
                SentiaTriadStateSpaceEngine.applyScenario(sc.id)
                refreshDeepText()
            }.apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (5 * d).toInt()
                }
            })
        }
        scenScroll.addView(scenRow)
        col.addView(scenScroll)
        col.addView(SentiaTriadStateSpaceEngine.buildLegendPanelView(activity))
        col.addView(mindBigSlot)
        col.addView(userBigSlot)

        col.addView(android.widget.TextView(activity).apply {
            typeface = tf; textSize = 9.6f
            setTextColor(com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN)
            text = "User State Mode (Auto-Detect or Inspect/Override Activity):"
            setPadding(0, (2 * d).toInt(), 0, (4 * d).toInt())
        })
        val stScroll = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * d).toInt() }
        }
        val stRow = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
        }
        stRow.addView(pill("⚡ Auto", 0xFF34D399.toInt(), 0xFF0C2822.toInt()) {
            userState.setManualStateOverride(null)
            userState.evaluateAndRender(mind, false)
            refreshDeepText()
        }.apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (5 * d).toInt()
            }
        })
        val stateChoices = listOf(
            "🏠 At Home" to SentiaUserStateModel.OccupationState.AVAILABLE,
            "🎵 Music" to SentiaUserStateModel.OccupationState.LISTENING_MUSIC,
            "🎬 Video" to SentiaUserStateModel.OccupationState.WATCHING_VIDEO,
            "🚗 Driving" to SentiaUserStateModel.OccupationState.DRIVING,
            "🌙 Sleeping" to SentiaUserStateModel.OccupationState.SLEEPING,
            "📖 Reading" to SentiaUserStateModel.OccupationState.READING_STUDYING,
            "🏃 Active" to SentiaUserStateModel.OccupationState.EXERCISING,
            "🍳 Crafting" to SentiaUserStateModel.OccupationState.COOKING_CRAFTING,
            "🍵 Tea Break" to SentiaUserStateModel.OccupationState.RECHARGING_BREAK,
            "💻 Focus" to SentiaUserStateModel.OccupationState.DEEP_FOCUS,
            "🔧 Hands-On" to SentiaUserStateModel.OccupationState.HANDS_OCCUPIED,
            "🗣 Dialogue" to SentiaUserStateModel.OccupationState.IN_CONVERSATION,
            "🚶 Walking" to SentiaUserStateModel.OccupationState.IN_TRANSIT,
        )
        for ((lbl, st) in stateChoices) {
            stRow.addView(pill(lbl, st.accentArgb) {
                userState.setManualStateOverride(st)
                userState.evaluateAndRender(mind, false)
                refreshDeepText()
            }.apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = (5 * d).toInt()
                }
            })
        }
        stScroll.addView(stRow)
        col.addView(stScroll)

        // Quick Display & Home Tile Toggles
        val toggleRow = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (6 * d).toInt() }
        }
        lateinit var modeBtn: android.widget.Button
        modeBtn = pill(if (showBrailleOnHomeTile) "View: Braille" else "View: Pixels", com.senvia.workspace.ui.SenviaUiChrome.PRIMARY_CYAN) {
            showBrailleOnHomeTile = !showBrailleOnHomeTile
            showBrailleOnUserTile = showBrailleOnHomeTile
            modeBtn.text = if (showBrailleOnHomeTile) "View: Braille" else "View: Pixels"
            frameGeneration++; userFrameGeneration++
            refreshDeepText()
        }.apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).toInt() }
        }
        lateinit var homeMindToggle: android.widget.Button
        lateinit var homeUserToggle: android.widget.Button
        fun syncToggles() {
            val mVis = com.senvia.workspace.shell.SenviaHomeObjectTileHandler.isObjectVisible(
                activity,
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND,
            )
            val uVis = com.senvia.workspace.shell.SenviaHomeObjectTileHandler.isObjectVisible(
                activity,
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE,
            )
            homeMindToggle.text = if (mVis) "Home Mind: ON" else "Home Mind: OFF"
            homeUserToggle.text = if (uVis) "Home State: ON" else "Home State: OFF"
        }
        homeMindToggle = pill("Home Mind", 0xFF22C55E.toInt()) {
            val cur = com.senvia.workspace.shell.SenviaHomeObjectTileHandler.isObjectVisible(
                activity,
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND,
            )
            com.senvia.workspace.shell.SenviaHomeObjectTileHandler.setObjectVisible(
                activity,
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND,
                !cur,
            )
            syncToggles()
            EngineEarActiveBus.notifyChanged()
        }.apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).toInt() }
        }
        homeUserToggle = pill("Home State", 0xFF22C55E.toInt()) {
            val cur = com.senvia.workspace.shell.SenviaHomeObjectTileHandler.isObjectVisible(
                activity,
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE,
            )
            com.senvia.workspace.shell.SenviaHomeObjectTileHandler.setObjectVisible(
                activity,
                com.senvia.workspace.shell.SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE,
                !cur,
            )
            syncToggles()
            EngineEarActiveBus.notifyChanged()
        }.apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        syncToggles()
        toggleRow.addView(modeBtn)
        toggleRow.addView(homeMindToggle)
        toggleRow.addView(homeUserToggle)
        col.addView(toggleRow)

        refreshDeepText()

        android.app.AlertDialog.Builder(activity)
            .setView(scroll)
            .setNeutralButton("Open Sentia 🧠 Mind Lab →") { _, _ ->
                runCatching {
                    val intent = android.content.Intent(activity, com.senvia.workspace.webui.SenviaWebUiActivity::class.java)
                        .putExtra(
                            com.senvia.workspace.webui.SenviaWebUiActivity.EXTRA_INITIAL_CORE_MODE,
                            com.senvia.workspace.webui.SenviaWebUiActivity.MODE_MIND_LAB,
                        )
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    activity.startActivity(intent)
                }
            }
            .setPositiveButton("Close", null)
            .show()
    }
    // === END SENVIA_PATCH_176_SHARED_BUS_USER_EXT ===
}


// === BEGIN SENVIA_PATCH_176_USER_STATE_MODEL ===
/**
 * SentiaUserStateModel: Models the operator's live occupancy, attention locus, and practical system needs
 * using SAT-style exponential attention decay across touch cadence, IMU kinematics, optical flow, and audio.
 * Renders onto an allocation-free 64x32 ARGB pixel-art canvas + 32x8 U+2800 Braille projection.
 */
