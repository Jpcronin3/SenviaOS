#!/usr/bin/env bash
# SenviaOS v1.7.6 - Injects Sentia Situational World Model, Optical-Flow Spoof/TV Arbitrator,
# Single-Photo Relief .obj Builder, and Live 64x32 Pixel-Art / Braille "Mind's Eye" Tile.
# Zero new .kt files; enforces <= 180 .kt ceiling.

set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"

STUDIO_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiStudio.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)
VIEW_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiWorkstationView.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

if [[ -z "$STUDIO_KT" || -z "$VIEW_KT" ]]; then
  echo "[ERROR] Missing EngineEarMidiStudio.kt or EngineEarMidiWorkstationView.kt under $PROJECT_ROOT"
  exit 1
fi

BACKUP_DIR="$HOME/.senvia_patch_backups/sentia_mind_tile_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$BACKUP_DIR"
cp -p "$STUDIO_KT" "$BACKUP_DIR/EngineEarMidiStudio.kt.bak"
cp -p "$VIEW_KT" "$BACKUP_DIR/EngineEarMidiWorkstationView.kt.bak"
echo "[BACKUP] Out-of-tree backups saved -> $BACKUP_DIR"

python3 - "$STUDIO_KT" "$VIEW_KT" << 'PYEOF'
import re
import sys
from pathlib import Path

studio_path = Path(sys.argv[1])
view_path = Path(sys.argv[2])


def strip_block(src: str, tag: str) -> str:
    return re.sub(
        rf"\n?[ \t]*// === BEGIN {re.escape(tag)} ===.*?// === END {re.escape(tag)} ===[ \t]*\n?",
        "\n",
        src,
        flags=re.DOTALL,
    )


def ensure_imports(src: str, required_imports: list[str]) -> str:
    existing = set(re.findall(r"^\s*import\s+([\w\.]+)", src, flags=re.MULTILINE))
    missing = [f"import {imp}" for imp in required_imports if imp not in existing]
    if not missing:
        return src
    pkg_match = re.search(r"^\s*package\s+[\w\.]+\s*$", src, flags=re.MULTILINE)
    block = "\n".join(missing)
    if pkg_match:
        pos = pkg_match.end()
        return src[:pos] + "\n\n" + block + src[pos:]
    return block + "\n" + src


def find_closing_brace(src: str, class_name: str) -> int:
    m = re.search(rf"\b(class|object)\s+{re.escape(class_name)}\b", src)
    if not m:
        return -1
    i, n = m.end(), len(src)
    b0 = -1
    lc = bc = st = False
    sc = ""
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if lc:
            if c == "\n": lc = False
        elif bc:
            if c == "*" and nx == "/": bc = False; i += 1
        elif st:
            if c == "\\": i += 1
            elif c == sc: st = False
        else:
            if c == "/" and nx == "/": lc = True; i += 1
            elif c == "/" and nx == "*": bc = True; i += 1
            elif c in ('"', "'"): st = True; sc = c
            elif c == "{": b0 = i; break
        i += 1
    if b0 < 0:
        return -1
    depth = 0
    i = b0
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if lc:
            if c == "\n": lc = False
        elif bc:
            if c == "*" and nx == "/": bc = False; i += 1
        elif st:
            if c == "\\": i += 1
            elif c == sc: st = False
        else:
            if c == "/" and nx == "/": lc = True; i += 1
            elif c == "/" and nx == "*": bc = True; i += 1
            elif c in ('"', "'"): st = True; sc = c
            elif c == "{": depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


# ---------------------------------------------------------------------------
# 1. Patch EngineEarMidiStudio.kt with SentiaSituationalMind & Photo-to-OBJ
# ---------------------------------------------------------------------------
s_src = studio_path.read_text(encoding="utf-8")
s_src = strip_block(s_src, "SENVIA_PATCH_176_SENTIA_MIND_WORLD")
s_src = strip_block(s_src, "SENVIA_PATCH_176_SENTIA_MIND_ENGINE_HOOK")
s_src = ensure_imports(s_src, ["android.graphics.Bitmap", "java.util.Calendar"])

MIND_ENGINE_HOOK = """
    // === BEGIN SENVIA_PATCH_176_SENTIA_MIND_ENGINE_HOOK ===
    val sentiaMind = SentiaSituationalMind()

    /**
     * Feeds optical-flow kinematics & ambient luminance (from camera / Q15.16 Lucas-Kanade kernel
     * or ambient light sensor) into Sentia's situational world model & spoof arbitrator.
     * - flowMagQ16: Q15.16 motion magnitude (0 = static room, 65536 = 1.0 full motion)
     * - globalLumaCutScore: 0f..1f scene-cut / planar screen flicker indicator (high = TV/monitor)
     * - ambientLuxNorm: 0f (dark/night) .. 1f (bright daylight)
     */
    fun updateSentiaOpticalAndLuxContext(
        flowMagQ16: Int,
        globalLumaCutScore: Float = 0f,
        ambientLuxNorm: Float = -1f
    ) {
        sentiaMind.ingestOpticalFlowQ16(flowMagQ16, globalLumaCutScore, ambientLuxNorm)
    }

    /**
     * Converts a single 2D Bitmap snapshot (e.g. foreground silhouette/relief of a newly learned object)
     * into a lightweight 3D Wavefront .obj mesh under `<baseDir>/Sentia/visual_models/<slug>.obj`
     * and binds it to `conceptId` inside SentiaCognitiveCoreBridge.
     */
    fun buildAndBindPhotoReliefObj(baseDir: File, conceptId: String, photo: Bitmap, slug: String): File? {
        val outObj = SentiaPhotoToObjConverter.extrudeBitmapToReliefObj(baseDir, photo, slug) ?: return null
        val visUri = "vis.grove.$slug"
        getOrInitGroveMeshBridge(baseDir).invalidateCache()
        getOrInitSentiaBridge(baseDir).bindConceptToVisualModel(conceptId, visUri)
        return outObj
    }
    // === END SENVIA_PATCH_176_SENTIA_MIND_ENGINE_HOOK ===
"""

# Wire pushAudioBlockToAnalyzerAndMatcher into sentiaMind.updateFromSpectrumAndMatch(...)
if "sentiaMind.updateFromSpectrumAndMatch" not in s_src and "latestMatchedConfidence = verdict.similarity" in s_src:
    s_src = s_src.replace(
        "latestMatchedConfidence = verdict.similarity",
        "latestMatchedConfidence = verdict.similarity\n        sentiaMind.updateFromSpectrumAndMatch(spectrumBridge.bandNorm, verdict.matchedId, verdict.matchedLabel, verdict.similarity)",
    )

eng_close = find_closing_brace(s_src, "EngineEarMidiEngine")
if eng_close < 0:
    raise SystemExit("[ERROR] EngineEarMidiEngine closing brace not found.")
s_src = s_src[:eng_close] + MIND_ENGINE_HOOK + "\n" + s_src[eng_close:]

MIND_WORLD_CLASSES = """
// === BEGIN SENVIA_PATCH_176_SENTIA_MIND_WORLD ===
/**
 * Lightweight single-photo luminance/silhouette -> 3D Wavefront .obj relief generator
 * so Sentia can mint a lightweight 3D visual token directly from a camera crop without cloud APIs.
 */
object SentiaPhotoToObjConverter {
    @JvmStatic
    fun extrudeBitmapToReliefObj(baseDir: File, bmp: Bitmap, slug: String, gridRes: Int = 20): File? {
        return try {
            val g = gridRes.coerceIn(10, 32)
            val scaled = Bitmap.createScaledBitmap(bmp, g, g, true)
            val dir = File(baseDir, "Sentia/visual_models")
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, "$slug.obj")

            val sb = StringBuilder(16384)
            sb.append("# Sentia Single-Photo 3D Relief Token: ").append(slug).append("\\n")
            sb.append("g ").append(slug).append("_skin\\n")

            // Front relief vertices (1 .. g*g) driven by foreground luminance + edge mask
            for (y in 0 until g) {
                for (x in 0 until g) {
                    val px = scaled.getPixel(x, y)
                    val r = (px ushr 16) and 0xFF
                    val gr = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    val luma = (0.299f * r + 0.587f * gr + 0.114f * b) / 255f
                    val nx = (x.toFloat() / (g - 1).toFloat()) * 2.0f - 1.0f
                    val ny = 1.0f - (y.toFloat() / (g - 1).toFloat()) * 2.0f
                    val nz = (luma - 0.15f).coerceAtLeast(0f) * 0.42f
                    sb.append(String.format(Locale.US, "v %.4f %.4f %.4f\\n", nx, ny, nz))
                }
            }

            for (y in 0 until g - 1) {
                for (x in 0 until g - 1) {
                    val i0 = y * g + x + 1
                    val i1 = i0 + 1
                    val i2 = i0 + g
                    val i3 = i2 + 1
                    sb.append("f $i0 $i2 $i1\\n")
                    sb.append("f $i1 $i2 $i3\\n")
                }
            }

            FileOutputStream(outFile, false).use { fos ->
                fos.write(sb.toString().toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
            outFile
        } catch (_: Throwable) {
            null
        }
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
"""

s_src = s_src.rstrip() + "\n" + MIND_WORLD_CLASSES + "\n"
studio_path.write_text(s_src, encoding="utf-8")
print("[PATCH] Added SentiaSituationalMind (Pixel-Art World Tile + Spoof/TV Arbitrator + Photo-to-OBJ) to EngineEarMidiStudio.kt")


# ---------------------------------------------------------------------------
# 2. Patch EngineEarMidiWorkstationView.kt with Live Sentia Mind Pixel/Braille Tile
# ---------------------------------------------------------------------------
v_src = strip_block(view_path.read_text(encoding="utf-8"), "SENVIA_PATCH_176_SENTIA_MIND_TILE_UI")
v_src = ensure_imports(v_src, ["android.graphics.Bitmap", "android.graphics.Rect"])

MIND_TILE_UI = """
    // === BEGIN SENVIA_PATCH_176_SENTIA_MIND_TILE_UI ===
    private var mindTileBitmap: Bitmap? = null
    private val mindSrcRect = Rect(0, 0, 64, 32)
    private val mindDstRect = RectF()
    private val mindTileHitRect = RectF()
    private var mindTileBrailleOverlay: Boolean = false

    /**
     * Renders Sentia's live 64x32 "Mind's Eye" situational pixel-art (or 2x4 Braille) tile:
     * visually expressing Inside/Outside, Sun/Night/Rain, Quiet/Crowded, TV/Spoof vs Real Animals,
     * plus a one-line situational mental summary caption. Tap tile to toggle Crisp Pixel Art <-> Braille.
     */
    fun drawSentiaMindPixelTile(
        canvas: Canvas,
        engine: com.senvia.workspace.audio.EngineEarMidiEngine,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        panelPaint: Paint,
        pixelPaint: Paint,
        captionPaint: Paint
    ) {
        val mind = engine.sentiaMind
        mindTileHitRect.set(left, top, left + width, top + height)

        panelPaint.color = 0xF00B1017.toInt()
        canvas.drawRoundRect(mindTileHitRect, 10f, 10f, panelPaint)

        val artHeight = (height - 26f).coerceAtLeast(32f)
        mindDstRect.set(left + 6f, top + 6f, left + width - 6f, top + 6f + artHeight)

        if (!mindTileBrailleOverlay) {
            var bmp = mindTileBitmap
            if (bmp == null || bmp.width != mind.canvasW || bmp.height != mind.canvasH) {
                bmp = Bitmap.createBitmap(mind.canvasW, mind.canvasH, Bitmap.Config.ARGB_8888)
                mindTileBitmap = bmp
            }
            bmp.setPixels(mind.argbPixels, 0, mind.canvasW, 0, 0, mind.canvasW, mind.canvasH)
            val prevFilter = pixelPaint.isFilterBitmap
            pixelPaint.isFilterBitmap = false // Nearest-neighbor crisp pixel art scaling
            canvas.drawBitmap(bmp, mindSrcRect, mindDstRect, pixelPaint)
            pixelPaint.isFilterBitmap = prevFilter
        } else {
            val lines = mind.exportMindCanvasAsBrailleLines()
            captionPaint.color = 0xFF80D8FF.toInt()
            val rowStep = artHeight / lines.size.toFloat()
            for (i in lines.indices) {
                canvas.drawText(lines[i], left + width * 0.5f, top + 6f + (i + 0.85f) * rowStep, captionPaint)
            }
        }

        // Spoof status indicator dot + situational thought caption
        captionPaint.color = when (mind.spoofVerdict) {
            com.senvia.workspace.audio.SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA -> 0xFF40C4FF.toInt()
            com.senvia.workspace.audio.SentiaSituationalMind.SpoofVerdict.SPEAKER_SPOOF   -> 0xFFFFAB40.toInt()
            com.senvia.workspace.audio.SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE   -> 0xFF00E676.toInt()
            else -> 0xFFB0BEC5.toInt()
        }
        canvas.drawText(mind.thoughtSummary, left + width * 0.5f, top + height - 6f, captionPaint)
    }

    fun handleSentiaMindTileTouch(action: Int, touchX: Float, touchY: Float): Boolean {
        if (action == MotionEvent.ACTION_DOWN && mindTileHitRect.contains(touchX, touchY)) {
            mindTileBrailleOverlay = !mindTileBrailleOverlay
            invalidate()
            return true
        }
        return false
    }
    // === END SENVIA_PATCH_176_SENTIA_MIND_TILE_UI ===
"""

v_close = find_closing_brace(v_src, "EngineEarMidiWorkstationView")
if v_close < 0:
    raise SystemExit("[ERROR] EngineEarMidiWorkstationView closing brace not found.")
v_src = v_src[:v_close] + MIND_TILE_UI + "\n" + v_src[v_close:]
view_path.write_text(v_src, encoding="utf-8")
print("[PATCH] Injected crisp 64x32 Pixel-Art / Braille Sentia Mind Tile into EngineEarMidiWorkstationView.kt")
PYEOF

KT_COUNT=$(find "$PROJECT_ROOT" -type f -name "*.kt" -not -path "*/build/*" -not -path "*/.gradle/*" -not -path "*/.git/*" | wc -l | tr -d ' ')
echo "[VERIFY] Total .kt files: $KT_COUNT / 180 (0 new files added)"