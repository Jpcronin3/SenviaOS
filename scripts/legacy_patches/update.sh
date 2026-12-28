#!/usr/bin/env bash
# SenviaOS v1.7.6 - Injects SentiaUserStateModel (Occupancy, Attention Locus, Inferred Need),
# Accelerometer + Touch Cadence Telemetry, and 64x32 Pixel-Art / Braille User State Tile.
# Enforces 0 net new .kt files (strictly <= 180 .kt ceiling) with out-of-tree backups.

set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"
SHELL_ROOT="${2:-$PROJECT_ROOT}"

if [[ ! -d "$PROJECT_ROOT" ]]; then
  echo "[ERROR] Project root not found: $PROJECT_ROOT"
  echo "Usage: ./inject_sentia_user_state_tile_176.sh [/path/to/SenviaOS-v1.7.6] [/optional/path/to/SenviaShellApp]"
  exit 1
fi

count_kt_files() {
  find "$PROJECT_ROOT" -type f -name "*.kt" \
    -not -path "*/build/*" \
    -not -path "*/.gradle/*" \
    -not -path "*/.git/*" \
    -not -path "*/backups/*" | wc -l | tr -d ' '
}

BEFORE_KT=$(count_kt_files)
STUDIO_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiStudio.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)
VIEW_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiWorkstationView.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)
HOME_KT=$(find "$SHELL_ROOT" -type f -name "SenviaHomeActivity.kt" -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

if [[ -z "$STUDIO_KT" ]]; then
  echo "[ERROR] EngineEarMidiStudio.kt not found under $PROJECT_ROOT"
  exit 1
fi

echo "================================================================"
echo " SenviaOS v1.7.6 Sentia User State Tile Patcher"
echo " Studio Target  : $STUDIO_KT"
echo " Workstation UI : ${VIEW_KT:-SKIPPED}"
echo " Home Activity  : ${HOME_KT:-Not in tree (SharedBus ready)}"
echo " Pre-patch .kt  : $BEFORE_KT / 180"
echo "================================================================"

BACKUP_DIR="$HOME/.senvia_patch_backups/user_state_tile_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$BACKUP_DIR"
cp -p "$STUDIO_KT" "$BACKUP_DIR/EngineEarMidiStudio.kt.bak"
[[ -n "$VIEW_KT" ]] && cp -p "$VIEW_KT" "$BACKUP_DIR/EngineEarMidiWorkstationView.kt.bak"
[[ -n "$HOME_KT" ]] && cp -p "$HOME_KT" "$BACKUP_DIR/SenviaHomeActivity.kt.bak"
echo "[BACKUP] Saved out-of-tree backups -> $BACKUP_DIR"

python3 - "$STUDIO_KT" "${VIEW_KT:-NONE}" "${HOME_KT:-NONE}" << 'PYEOF'
import re
import sys
from pathlib import Path

studio_path = Path(sys.argv[1])
view_arg = sys.argv[2]
home_arg = sys.argv[3]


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


# ===========================================================================
# 1. Patch EngineEarMidiStudio.kt with SentiaUserStateModel & SharedBus Hooks
# ===========================================================================
s_src = studio_path.read_text(encoding="utf-8")
if "object SentiaMindSharedBus" not in s_src:
    raise SystemExit("[ERROR] SentiaMindSharedBus not found in EngineEarMidiStudio.kt. Run mount_sentia_mind_home_tile_176.sh first.")

s_src = strip_block(s_src, "SENVIA_PATCH_176_USER_STATE_MODEL")
s_src = strip_block(s_src, "SENVIA_PATCH_176_SHARED_BUS_USER_EXT")

s_src = ensure_imports(
    s_src,
    [
        "android.content.Context",
        "android.hardware.Sensor",
        "android.hardware.SensorEvent",
        "android.hardware.SensorEventListener",
        "android.hardware.SensorManager",
        "kotlin.math.exp",
    ],
)

USER_STATE_CLASS = """
// === BEGIN SENVIA_PATCH_176_USER_STATE_MODEL ===
/**
 * SentiaUserStateModel: Models the operator's live occupancy, attention locus, and practical system needs
 * using SAT-style exponential attention decay across touch cadence, IMU kinematics, optical flow, and audio.
 * Renders onto an allocation-free 64x32 ARGB pixel-art canvas + 32x8 U+2800 Braille projection.
 */
class SentiaUserStateModel {

    enum class OccupationState(val shortTag: String, val accentArgb: Int) {
        DEEP_FOCUS("FOCUS", 0xFF00E5FF.toInt()),
        HANDS_OCCUPIED("HANDS-ON", 0xFFFFAB00.toInt()),
        IN_CONVERSATION("DIALOGUE", 0xFFE040FB.toInt()),
        IN_TRANSIT("WALKING", 0xFF00E676.toInt()),
        PASSIVE_MEDIA("MEDIA", 0xFF40C4FF.toInt()),
        RESTING_OR_AWAY("REST/IDLE", 0xFF546E7A.toInt()),
        AVAILABLE("OPEN", 0xFF69F0AE.toInt())
    }

    enum class AttentionLocus(val label: String) {
        ON_WORKSPACE("Screen"),
        PHYSICAL_TASK("Bench/Room"),
        SOCIAL_DIALOGUE("Speech"),
        MEDIA_STREAM("Media"),
        WAYFINDING_MOTION("Path"),
        DIFFUSE_IDLE("Ambient"),
        OPEN_RECEPTIVE("Dashboard")
    }

    enum class InferredNeed(val cueText: String, val suggestedModule: String) {
        DEFER_INTERRUPTS("Hold prompts", "GUARD_QUIET"),
        HANDS_FREE_TTS("TTS + Quick Rec", "RECORDER"),
        SILENT_CAPTURE("Mute chimes", "SILENT_LOG"),
        HIGH_CONTRAST_HUD("Large HUD", "CANOPY_HUD"),
        AMBIENT_COMPANION("Passive sync", "MEDIA_PLAYER"),
        LOW_LUX_STANDBY("Dim standby", "STANDBY"),
        READY_FOR_DISPATCH("Ready for queue", "COGNITIVE_CORE")
    }

    val canvasW = 64
    val canvasH = 32
    val argbPixels = IntArray(canvasW * canvasH)

    @Volatile var occupation = OccupationState.AVAILABLE; private set
    @Volatile var attentionLocus = AttentionLocus.OPEN_RECEPTIVE; private set
    @Volatile var inferredNeed = InferredNeed.READY_FOR_DISPATCH; private set
    @Volatile var activeWorkspaceModule: String = "HOME"; private set
    @Volatile var statusCaption: String = "Open @ Dashboard | Ready"
        private set

    // SAT-aligned leaky attention integrators (0.0f .. 1.0f): [0=UI, 1=TASK, 2=TALK, 3=MOVE, 4=MEDIA, 5=REST]
    val attentionWeights = FloatArray(6) { 0f }

    private var lastUpdateMs: Long = System.currentTimeMillis()
    private var lastTouchMs: Long = System.currentTimeMillis()
    private val recentTouchTimestamps = LongArray(24)
    private var touchRingIdx = 0

    // Rolling linear-acceleration magnitude variance buffer (detects walking gait vs in-hand vs desk)
    private val accelMagWindow = FloatArray(24) { 9.81f }
    private var accelIdx = 0
    private var latestAccelVariance = 0f
    private var latestOpticalFlowNorm = 0f
    private var animTick = 0

    fun recordUserTouch(moduleTag: String? = null) {
        val now = System.currentTimeMillis()
        lastTouchMs = now
        recentTouchTimestamps[touchRingIdx] = now
        touchRingIdx = (touchRingIdx + 1) % recentTouchTimestamps.size
        if (!moduleTag.isNullOrBlank()) {
            activeWorkspaceModule = moduleTag.uppercase(Locale.US)
        }
    }

    fun setForegroundModule(moduleTag: String) {
        activeWorkspaceModule = moduleTag.uppercase(Locale.US)
    }

    fun ingestAccelerometerXyz(ax: Float, ay: Float, az: Float) {
        val mag = sqrt(ax * ax + ay * ay + az * az)
        accelMagWindow[accelIdx] = mag
        accelIdx = (accelIdx + 1) % accelMagWindow.size

        var mean = 0f
        for (v in accelMagWindow) mean += v
        mean /= accelMagWindow.size.toFloat()
        var varSum = 0f
        for (v in accelMagWindow) {
            val d = v - mean
            varSum += d * d
        }
        latestAccelVariance = varSum / accelMagWindow.size.toFloat()
    }

    fun ingestOpticalFlowNorm(flowNorm: Float) {
        latestOpticalFlowNorm = flowNorm.coerceIn(0f, 2f)
    }

    /** Policy helpers queryable by Guard firewall prompts, notification router, and system TTS. */
    fun shouldDeferNonCriticalPrompts(): Boolean =
        occupation == OccupationState.DEEP_FOCUS ||
            occupation == OccupationState.IN_CONVERSATION ||
            occupation == OccupationState.IN_TRANSIT

    fun prefersHandsFreeTts(): Boolean =
        occupation == OccupationState.HANDS_OCCUPIED ||
            occupation == OccupationState.IN_TRANSIT

    fun shouldMuteAudibleChimes(): Boolean =
        occupation == OccupationState.IN_CONVERSATION ||
            occupation == OccupationState.RESTING_OR_AWAY ||
            occupation == OccupationState.DEEP_FOCUS

    /**
     * Advances leaky attention decay weights and updates occupancy, attention locus, need,
     * and the 64x32 RGB pixel-art canvas.
     */
    @Synchronized
    fun evaluateAndRender(worldMind: SentiaSituationalMind, isSynthTransportPlaying: Boolean = false) {
        val now = System.currentTimeMillis()
        val dtSec = ((now - lastUpdateMs).coerceIn(40L, 4000L)) / 1000.0f
        lastUpdateMs = now
        animTick++

        val idleSec = ((now - lastTouchMs).coerceAtLeast(0L)) / 1000.0f
        var touchesLast30s = 0
        for (ts in recentTouchTimestamps) {
            if (ts > 0L && (now - ts) <= 30_000L) touchesLast30s++
        }

        // Instantaneous drive pulses for the 6 attention channels
        val inCreationModule = activeWorkspaceModule != "HOME" && activeWorkspaceModule != "IDLE"
        val uiDrive = when {
            touchesLast30s >= 8 || (inCreationModule && idleSec < 12f) || isSynthTransportPlaying -> 1.0f
            idleSec < 5f -> 0.65f
            else -> 0.0f
        }

        val walkingGait = latestAccelVariance >= 1.35f
        val inHandMicroTilt = latestAccelVariance in 0.08f..1.34f
        val moveDrive = if (walkingGait) 1.0f else if (inHandMicroTilt && idleSec > 10f) 0.35f else 0.0f

        val liveSpeech = (worldMind.focusEntity == SentiaSituationalMind.FocusEntity.HUMAN_VOICE ||
            worldMind.crowd == SentiaSituationalMind.CrowdState.CROWDED) &&
            worldMind.spoofVerdict != SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA
        val talkDrive = if (liveSpeech) 0.95f else 0.0f

        // Off-screen physical work: screen untouched > 12s while optical flow sees room motion or active non-media floor
        val offscreenRoomWork = (idleSec >= 12f) && !walkingGait && !liveSpeech &&
            (latestOpticalFlowNorm >= 0.06f ||
                (worldMind.crowd == SentiaSituationalMind.CrowdState.FOCUSED &&
                    worldMind.spoofVerdict == SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE))
        val taskDrive = if (offscreenRoomWork) 0.92f else 0.0f

        val mediaDrive = if (
            idleSec >= 10f &&
            (worldMind.spoofVerdict == SentiaSituationalMind.SpoofVerdict.TV_SCREEN_MEDIA ||
                worldMind.focusEntity == SentiaSituationalMind.FocusEntity.MUSIC)
        ) 0.85f else 0.0f

        val restDrive = if (
            idleSec >= 45f &&
            !walkingGait &&
            latestOpticalFlowNorm < 0.02f &&
            worldMind.crowd == SentiaSituationalMind.CrowdState.QUIET
        ) 0.88f else 0.0f

        val drives = floatArrayOf(uiDrive, taskDrive, talkDrive, moveDrive, mediaDrive, restDrive)
        val tauSec = 7.5f
        val decay = exp((-dtSec / tauSec).toDouble()).toFloat()
        val gain = 1.0f - decay

        var bestCh = -1
        var bestScore = 0.34f // Hysteresis floor; below 0.34 defaults to AVAILABLE / OPEN_RECEPTIVE
        for (k in 0 until 6) {
            attentionWeights[k] = (attentionWeights[k] * decay + drives[k] * gain).coerceIn(0f, 1f)
            if (attentionWeights[k] > bestScore) {
                bestScore = attentionWeights[k]
                bestCh = k
            }
        }

        when (bestCh) {
            0 -> {
                occupation = OccupationState.DEEP_FOCUS
                attentionLocus = AttentionLocus.ON_WORKSPACE
                inferredNeed = InferredNeed.DEFER_INTERRUPTS
            }
            1 -> {
                occupation = OccupationState.HANDS_OCCUPIED
                attentionLocus = AttentionLocus.PHYSICAL_TASK
                inferredNeed = InferredNeed.HANDS_FREE_TTS
            }
            2 -> {
                occupation = OccupationState.IN_CONVERSATION
                attentionLocus = AttentionLocus.SOCIAL_DIALOGUE
                inferredNeed = InferredNeed.SILENT_CAPTURE
            }
            3 -> {
                occupation = OccupationState.IN_TRANSIT
                attentionLocus = AttentionLocus.WAYFINDING_MOTION
                inferredNeed = InferredNeed.HIGH_CONTRAST_HUD
            }
            4 -> {
                occupation = OccupationState.PASSIVE_MEDIA
                attentionLocus = AttentionLocus.MEDIA_STREAM
                inferredNeed = InferredNeed.AMBIENT_COMPANION
            }
            5 -> {
                occupation = OccupationState.RESTING_OR_AWAY
                attentionLocus = AttentionLocus.DIFFUSE_IDLE
                inferredNeed = InferredNeed.LOW_LUX_STANDBY
            }
            else -> {
                occupation = OccupationState.AVAILABLE
                attentionLocus = AttentionLocus.OPEN_RECEPTIVE
                inferredNeed = InferredNeed.READY_FOR_DISPATCH
            }
        }

        val targetDetail = if (attentionLocus == AttentionLocus.ON_WORKSPACE) {
            activeWorkspaceModule.take(8)
        } else {
            attentionLocus.label
        }
        statusCaption = "${occupation.shortTag} -> $targetDetail | ${inferredNeed.cueText}"

        renderUserPixelCanvas64x32()
    }

    private fun renderUserPixelCanvas64x32() {
        val bgCol = 0xFF0C121A.toInt()
        val panelDivider = 0xFF1E2936.toInt()
        argbPixels.fill(bgCol)

        // Subtle zone dividers (Avatar | Attention Vector & SAT Bars | System Need Badge)
        for (y in 2 until canvasH - 2) {
            setPx(22, y, panelDivider)
            setPx(45, y, panelDivider)
        }
        drawBorder(0, 0, canvasW - 1, canvasH - 1, occupation.accentArgb)

        // -------------------------------------------------------------------
        // Zone 1 (x = 2..20): Operator Posture Avatar Sprite
        // -------------------------------------------------------------------
        val skin = 0xFFFFCC80.toInt()
        val suit = occupation.accentArgb
        when (occupation) {
            OccupationState.DEEP_FOCUS -> {
                // Seated operator w/ headphones leaning toward console desk
                fillRect(6, 8, 10, 12, skin)               // Head
                fillRect(5, 7, 11, 8, 0xFF00E5FF.toInt())  // Headband
                fillRect(5, 9, 5, 11, 0xFF00E5FF.toInt())  // Earcup
                fillRect(6, 13, 10, 21, suit)              // Torso
                fillRect(10, 16, 15, 17, suit)             // Arms typing
                fillRect(14, 18, 19, 19, 0xFF78909C.toInt()) // Console desk
                fillRect(16, 12, 18, 17, 0xFF80D8FF.toInt()) // Monitor glow
                fillRect(6, 22, 12, 24, 0xFF455A64.toInt())  // Chair/knees
            }
            OccupationState.HANDS_OCCUPIED -> {
                // Standing figure at workbench w/ animated tool spark
                fillRect(6, 7, 10, 11, skin)
                fillRect(6, 12, 10, 20, suit)
                fillRect(6, 21, 7, 27, 0xFF90A4AE.toInt())
                fillRect(9, 21, 10, 27, 0xFF90A4AE.toInt())
                fillRect(11, 14, 16, 15, skin)               // Extended arm
                fillRect(13, 19, 20, 21, 0xFF5D4037.toInt()) // Workbench
                if (animTick % 2 == 0) {
                    setPx(17, 13, 0xFFFFEA00.toInt())
                    setPx(19, 12, 0xFFFF6D00.toInt())
                    setPx(18, 16, 0xFFFFEA00.toInt())
                }
            }
            OccupationState.IN_TRANSIT -> {
                // Striding walking silhouette w/ alternating leg phase
                val stride = (animTick % 4) < 2
                fillRect(9, 6, 13, 10, skin)
                fillRect(9, 11, 13, 19, suit)
                if (stride) {
                    fillRect(7, 20, 9, 26, suit)
                    fillRect(13, 20, 15, 26, suit)
                    fillRect(14, 13, 16, 16, skin)
                } else {
                    fillRect(10, 20, 12, 27, suit)
                    fillRect(8, 14, 14, 15, skin)
                }
                // Moving ground ticks
                for (gx in 3..19 step 4) {
                    setPx(gx - (animTick % 4), 28, 0xFF546E7A.toInt())
                }
            }
            OccupationState.IN_CONVERSATION -> {
                // Two facing profiles + animated dialogue wave
                fillRect(4, 9, 7, 13, skin)
                fillRect(4, 14, 7, 24, suit)
                fillRect(15, 10, 18, 14, 0xFFCFD8DC.toInt())
                fillRect(15, 15, 18, 24, 0xFF7E57C2.toInt())
                val waveX = 9 + (animTick % 4)
                setPx(waveX, 11, 0xFFE040FB.toInt())
                setPx(waveX, 13, 0xFF80D8FF.toInt())
            }
            OccupationState.RESTING_OR_AWAY -> {
                // Horizontal resting silhouette + quiet Z/moon dot
                fillRect(4, 21, 18, 23, 0xFF37474F.toInt()) // Cot/platform
                fillRect(5, 18, 8, 20, skin)
                fillRect(9, 18, 16, 20, suit)
                if ((animTick / 3) % 2 == 0) {
                    setPx(14, 10, 0xFF90CAF9.toInt())
                    setPx(16, 8, 0xFFB3E5FC.toInt())
                }
            }
            else -> {
                // Upright receptive / media posture
                fillRect(9, 7, 13, 11, skin)
                fillRect(8, 12, 14, 20, suit)
                fillRect(8, 21, 10, 27, 0xFF78909C.toInt())
                fillRect(12, 21, 14, 27, 0xFF78909C.toInt())
            }
        }

        // -------------------------------------------------------------------
        // Zone 2 (x = 24..43): Attention Ray + Target Locus + 4 SAT Decay Bars
        // -------------------------------------------------------------------
        val pulseX = 25 + (animTick % 9)
        for (rx in 25..33 step 2) {
            val col = if (rx == pulseX || rx == pulseX - 1) 0xFFFFFFFF.toInt() else occupation.accentArgb
            setPx(rx, 10, col)
        }
        setPx(33, 9, occupation.accentArgb); setPx(34, 10, occupation.accentArgb); setPx(33, 11, occupation.accentArgb)

        // Target locus mini-icon at x = 36..42, y = 6..14
        when (attentionLocus) {
            AttentionLocus.ON_WORKSPACE -> {
                drawBorder(36, 6, 42, 13, 0xFF00E5FF.toInt())
                fillRect(38, 8, 40, 10, 0xFF80D8FF.toInt())
            }
            AttentionLocus.PHYSICAL_TASK -> {
                // Gear / Wrench token
                fillRect(37, 7, 41, 12, 0xFFFFAB00.toInt())
                setPx(39, 9, bgCol)
            }
            AttentionLocus.SOCIAL_DIALOGUE -> {
                fillRect(36, 7, 42, 11, 0xFFE040FB.toInt())
                setPx(37, 12, 0xFFE040FB.toInt())
            }
            AttentionLocus.WAYFINDING_MOTION -> {
                // Forward chevron arrow
                setPx(37, 7, 0xFF00E676.toInt()); setPx(39, 9, 0xFF00E676.toInt()); setPx(41, 10, 0xFF00E676.toInt())
                setPx(37, 13, 0xFF00E676.toInt()); setPx(39, 11, 0xFF00E676.toInt())
            }
            else -> {
                drawBorder(37, 7, 41, 12, 0xFF90A4AE.toInt())
            }
        }

        // 4 Leaky SAT Attention Decay Bars (UI, TASK, TALK, MOVE) along bottom of Zone 2 (y = 17..28)
        val barColors = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFFFFAB00.toInt(),
            0xFFE040FB.toInt(),
            0xFF00E676.toInt()
        )
        for (b in 0 until 4) {
            val bx = 26 + b * 4
            fillRect(bx, 18, bx + 2, 28, 0xFF18222D.toInt())
            val h = (attentionWeights[b] * 10f).toInt().coerceIn(1, 10)
            fillRect(bx, 29 - h, bx + 2, 28, barColors[b])
        }

        // -------------------------------------------------------------------
        // Zone 3 (x = 47..61): Inferred System Need / Posture Glyph
        // -------------------------------------------------------------------
        when (inferredNeed) {
            InferredNeed.DEFER_INTERRUPTS -> {
                // Shield + Pause bars (Hold Guard / notifications)
                drawBorder(49, 8, 59, 22, 0xFF00E5FF.toInt())
                fillRect(52, 12, 53, 18, 0xFFFFD54F.toInt())
                fillRect(55, 12, 56, 18, 0xFFFFD54F.toInt())
            }
            InferredNeed.HANDS_FREE_TTS -> {
                // Speaker cone + radiating TTS arcs + red rec dot
                fillRect(49, 13, 52, 17, 0xFFFFAB00.toInt())
                fillRect(52, 11, 54, 19, 0xFFFFAB00.toInt())
                if (animTick % 2 == 0) {
                    fillRect(56, 12, 56, 18, 0xFF80D8FF.toInt())
                    fillRect(58, 10, 58, 20, 0xFF80D8FF.toInt())
                }
                fillRect(58, 6, 60, 8, 0xFFFF1744.toInt())
            }
            InferredNeed.SILENT_CAPTURE -> {
                // Muted bell w/ diagonal slash
                fillRect(51, 10, 57, 18, 0xFFB0BEC5.toInt())
                for (d in 0..8) setPx(50 + d, 10 + d, 0xFFFF5252.toInt())
            }
            InferredNeed.HIGH_CONTRAST_HUD -> {
                // High-contrast reticle / beacon
                drawBorder(49, 9, 59, 21, 0xFF00E676.toInt())
                fillRect(53, 14, 55, 16, 0xFFFFFFFF.toInt())
            }
            InferredNeed.LOW_LUX_STANDBY -> {
                // Dim standby crescent
                fillRect(52, 12, 57, 18, 0xFF546E7A.toInt())
                fillRect(54, 12, 58, 16, bgCol)
            }
            else -> {
                // Ready dispatch prompt chevron
                fillRect(50, 14, 58, 16, 0xFF69F0AE.toInt())
                fillRect(53, 11, 55, 19, 0xFF69F0AE.toInt())
            }
        }
    }

    @Synchronized
    fun exportUserCanvasAsBrailleLines(): Array<String> {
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
        return (r + g + b) > 130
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

    private fun drawBorder(x0: Int, y0: Int, x1: Int, y1: Int, argb: Int) {
        for (x in x0..x1) { setPx(x, y0, argb); setPx(x, y1, argb) }
        for (y in y0..y1) { setPx(x0, y, argb); setPx(x1, y, argb) }
    }
}
// === END SENVIA_PATCH_176_USER_STATE_MODEL ===
"""

SHARED_BUS_EXT = """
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

    @JvmStatic
    fun attachMotionTelemetry(context: Context) {
        if (accelListener != null) return
        val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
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
        accelManager = sm
        accelListener = listener
    }

    @JvmStatic
    fun detachMotionTelemetry() {
        val l = accelListener ?: return
        try { accelManager?.unregisterListener(l) } catch (_: Throwable) {}
        accelListener = null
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
            private var uploadedGen = -1
            private val srcRect = Rect(0, 0, userState.canvasW, userState.canvasH)
            private val dstRect = RectF()
            private val cardRect = RectF()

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
                    if (uploadedGen != gen) {
                        synchronized(userState) {
                            tileBitmap.setPixels(userState.argbPixels, 0, userState.canvasW, 0, 0, userState.canvasW, userState.canvasH)
                        }
                        uploadedGen = gen
                    }
                    val scale = min(availW / 64f, availH / 32f)
                    val drawW = 64f * scale
                    val drawH = 32f * scale
                    val dx = b.left + (b.width() - drawW) * 0.5f
                    val dy = viewTop + (availH - drawH) * 0.5f
                    dstRect.set(dx, dy, dx + drawW, dy + drawH)
                    canvas.drawBitmap(tileBitmap, srcRect, dstRect, pixelPaint)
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
        onDispatchSuggestedNeed: ((suggestedModule: String, need: SentiaUserStateModel.InferredNeed) -> Unit)? = null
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
            contentDescription = "Sentia Operator State Tile"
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
            showBrailleOnUserTile = !showBrailleOnUserTile
            userFrameGeneration++
            hostView.invalidate()
        }

        if (onDispatchSuggestedNeed != null) {
            hostView.setOnLongClickListener {
                onDispatchSuggestedNeed.invoke(userState.inferredNeed.suggestedModule, userState.inferredNeed)
                true
            }
        }

        cardContainer.addView(hostView, lp)
        return hostView
    }
    // === END SENVIA_PATCH_176_SHARED_BUS_USER_EXT ===
"""

# Forward pushHomeMieVerdict optical flow into userState.ingestOpticalFlowNorm automatically
if "userState.ingestOpticalFlowNorm" not in s_src and "mind.ingestOpticalFlowQ16(adjustedFlowQ16" in s_src:
    s_src = s_src.replace(
        "mind.ingestOpticalFlowQ16(adjustedFlowQ16, adjustedFlicker, ambientLuxNorm)",
        "mind.ingestOpticalFlowQ16(adjustedFlowQ16, adjustedFlicker, ambientLuxNorm)\n        userState.ingestOpticalFlowNorm(adjustedFlowQ16 / 65536.0f)",
    )

# Keep userState updated whenever notifyEngineFrameUpdated ticks
if "tickUserStateRefresh()" not in s_src and "fun notifyEngineFrameUpdated() {" in s_src:
    s_src = s_src.replace(
        "fun notifyEngineFrameUpdated() {",
        "fun notifyEngineFrameUpdated() {\n        userState.evaluateAndRender(mind, true)\n        userFrameGeneration++",
    )

bus_close = find_closing_brace(s_src, "SentiaMindSharedBus")
if bus_close < 0:
    raise SystemExit("[ERROR] SentiaMindSharedBus closing brace not found.")
s_src = s_src[:bus_close] + SHARED_BUS_EXT + "\n" + s_src[bus_close:]
s_src = s_src.rstrip() + "\n" + USER_STATE_CLASS + "\n"
studio_path.write_text(s_src, encoding="utf-8")
print("[PATCH] Injected SentiaUserStateModel & SentiaMindSharedBus user-state tile hooks into EngineEarMidiStudio.kt")


# ===========================================================================
# 2. Optional Hook into EngineEarMidiWorkstationView.kt (auto-logs MIDI focus touches)
# ===========================================================================
if view_arg != "NONE":
    v_path = Path(view_arg)
    v_src = strip_block(v_path.read_text(encoding="utf-8"), "SENVIA_PATCH_176_WORKSTATION_USER_TOUCH")
    v_src = ensure_imports(v_src, ["com.senvia.workspace.audio.SentiaMindSharedBus"])
    v_close = find_closing_brace(v_src, "EngineEarMidiWorkstationView")
    if v_close >= 0:
        VIEW_USER_HOOK = """
    // === BEGIN SENVIA_PATCH_176_WORKSTATION_USER_TOUCH ===
    /** Call inside onTouchEvent(event) on ACTION_DOWN so Sentia tracks DEEP_FOCUS on MIDI_STUDIO. */
    fun notifySentiaWorkstationInteraction(actionMasked: Int) {
        if (actionMasked == MotionEvent.ACTION_DOWN) {
            SentiaMindSharedBus.notifyUserTouch("MIDI_KIT")
        }
    }
    // === END SENVIA_PATCH_176_WORKSTATION_USER_TOUCH ===
"""
        v_src = v_src[:v_close] + VIEW_USER_HOOK + "\n" + v_src[v_close:]
        v_path.write_text(v_src, encoding="utf-8")
        print("[PATCH] Added notifySentiaWorkstationInteraction(...) to EngineEarMidiWorkstationView.kt")


# ===========================================================================
# 3. Optional Hook into SenviaHomeActivity.kt
# ===========================================================================
if home_arg != "NONE":
    h_path = Path(home_arg)
    h_src = strip_block(h_path.read_text(encoding="utf-8"), "SENVIA_PATCH_176_HOME_USER_STATE_HOOK")
    h_close = find_closing_brace(h_src, "SenviaHomeActivity")
    if h_close >= 0:
        HOME_USER_HOOK = """
    // === BEGIN SENVIA_PATCH_176_HOME_USER_STATE_HOOK ===
    /**
     * Mounts the Operator State Tile below or alongside Sentia's World Mind tile in COGNITIVE_CORE.
     * Long-pressing automatically dispatches the inferred need (e.g. RECORDER when hands are busy).
     */
    fun mountSentiaUserStateOnCognitiveCoreCard(
        cognitiveCoreCard: ViewGroup,
        onPromoteSuggestedTool: ((moduleTag: String) -> Unit)? = null
    ): View {
        return SentiaMindSharedBus.mountUserStateIntoHomeContainer(
            cardContainer = cognitiveCoreCard,
            heightDp = 116,
            refreshMs = 250L
        ) { suggestedModule, _ ->
            onPromoteSuggestedTool?.invoke(suggestedModule)
        }
    }
    // === END SENVIA_PATCH_176_HOME_USER_STATE_HOOK ===
"""
        h_src = h_src[:h_close] + HOME_USER_HOOK + "\n" + h_src[h_close:]
        h_path.write_text(h_src, encoding="utf-8")
        print("[PATCH] Added mountSentiaUserStateOnCognitiveCoreCard(...) to SenviaHomeActivity.kt")
PYEOF

AFTER_KT=$(count_kt_files)
DELTA_KT=$(( AFTER_KT - BEFORE_KT ))

echo "----------------------------------------------------------------"
echo " Post-patch .kt : $AFTER_KT / 180 (Delta: $DELTA_KT)"
echo "----------------------------------------------------------------"

if (( DELTA_KT != 0 )); then
  echo "[ERROR] Unexpected .kt file delta ($DELTA_KT)!"
  exit 1
fi

if (( AFTER_KT > 180 )); then
  echo "[FAIL] Total .kt count ($AFTER_KT) exceeds 180-file ceiling."
  exit 2
fi

echo "[OK] Sentia User State Tile verified ($AFTER_KT / 180 .kt files, 0 new files added)."