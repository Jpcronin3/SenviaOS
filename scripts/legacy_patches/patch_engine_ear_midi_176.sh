#!/usr/bin/env bash
# SenviaOS v1.7.6 - EngineEar MIDI Studio In-Place Patcher (macOS Monterey / Bash 3.2+ compatible)
# Injects MidiStepCodec, EngineEarEqTaper, LaneThreeBandEq, and UI Duration Pill Bar
# Enforces <= 180 .kt file count limit with out-of-tree backups.

set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"
DRY_RUN="${2:-}"

if [[ ! -d "$PROJECT_ROOT" ]]; then
  echo "[ERROR] Project root not found: $PROJECT_ROOT"
  echo "Usage: ./patch_engine_ear_midi_176.sh [/path/to/SenviaOS-v1.7.6] [--dry-run]"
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
echo "================================================================"
echo " SenviaOS v1.7.6 EngineEar MIDI Patcher"
echo " Root           : $PROJECT_ROOT"
echo " Pre-patch .kt  : $BEFORE_KT / 180"
echo "================================================================"

if (( BEFORE_KT > 180 )); then
  echo "[WARN] Repository already exceeds 180 .kt files ($BEFORE_KT). Proceeding with zero-new-file injection."
fi

STUDIO_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiStudio.kt" \
  -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

VIEW_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiWorkstationView.kt" \
  -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

if [[ -z "$STUDIO_KT" ]]; then
  echo "[ERROR] Could not locate EngineEarMidiStudio.kt under $PROJECT_ROOT"
  exit 1
fi

if [[ -z "$VIEW_KT" ]]; then
  echo "[ERROR] Could not locate EngineEarMidiWorkstationView.kt under $PROJECT_ROOT"
  exit 1
fi

echo "[FOUND] Studio Engine : $STUDIO_KT"
echo "[FOUND] Workstation UI: $VIEW_KT"

BACKUP_DIR="$HOME/.senvia_patch_backups/engine_ear_$(date +%Y%m%d_%H%M%S)"
if [[ "$DRY_RUN" != "--dry-run" ]]; then
  mkdir -p "$BACKUP_DIR"
  cp -p "$STUDIO_KT" "$BACKUP_DIR/EngineEarMidiStudio.kt.bak"
  cp -p "$VIEW_KT" "$BACKUP_DIR/EngineEarMidiWorkstationView.kt.bak"
  echo "[BACKUP] Saved original files outside source tree -> $BACKUP_DIR"
else
  echo "[DRY-RUN] Skipping file writes and backups."
fi

python3 - "$STUDIO_KT" "$VIEW_KT" "$DRY_RUN" << 'PYEOF'
import re
import sys
from pathlib import Path

studio_path = Path(sys.argv[1])
view_path = Path(sys.argv[2])
dry_run = (sys.argv[3] == "--dry-run")


def ensure_imports(src: str, required_imports: list[str]) -> str:
    existing = set(re.findall(r"^\s*import\s+([\w\.]+)", src, flags=re.MULTILINE))
    missing = [f"import {imp}" for imp in required_imports if imp not in existing]
    if not missing:
        return src
    pkg_match = re.search(r"^\s*package\s+[\w\.]+\s*$", src, flags=re.MULTILINE)
    block = "\n".join(missing)
    if pkg_match:
        insert_pos = pkg_match.end()
        return src[:insert_pos] + "\n\n" + block + src[insert_pos:]
    return block + "\n" + src


def find_class_closing_brace(src: str, class_name: str) -> int:
    """Finds the matching '}' of `class <class_name>` while ignoring braces in strings and comments."""
    pattern = re.compile(rf"\b(class|object)\s+{re.escape(class_name)}\b")
    m = pattern.search(src)
    if not m:
        return -1

    i = m.end()
    n = len(src)
    brace_start = -1
    in_line_comment = False
    in_block_comment = False
    in_str = False
    str_char = ""

    while i < n:
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
        elif in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                i += 1
        elif in_str:
            if ch == "\\":
                i += 1
            elif ch == str_char:
                in_str = False
        else:
            if ch == "/" and nxt == "/":
                in_line_comment = True
                i += 1
            elif ch == "/" and nxt == "*":
                in_block_comment = True
                i += 1
            elif ch in ('"', "'"):
                in_str = True
                str_char = ch
            elif ch == "{":
                brace_start = i
                break
        i += 1

    if brace_start < 0:
        return -1

    depth = 0
    i = brace_start
    while i < n:
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
        elif in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                i += 1
        elif in_str:
            if ch == "\\":
                i += 1
            elif ch == str_char:
                in_str = False
        else:
            if ch == "/" and nxt == "/":
                in_line_comment = True
                i += 1
            elif ch == "/" and nxt == "*":
                in_block_comment = True
                i += 1
            elif ch in ('"', "'"):
                in_str = True
                str_char = ch
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


# ---------------------------------------------------------------------------
# 1. Patch EngineEarMidiStudio.kt
# ---------------------------------------------------------------------------
studio_src = studio_path.read_text(encoding="utf-8")
studio_changed = False

studio_src_new = ensure_imports(
    studio_src,
    [
        "kotlin.math.abs",
        "kotlin.math.cos",
        "kotlin.math.max",
        "kotlin.math.min",
        "kotlin.math.pow",
        "kotlin.math.sin",
        "kotlin.math.sqrt",
    ],
)
if studio_src_new != studio_src:
    studio_src = studio_src_new
    studio_changed = True

STUDIO_TOPLEVEL_PATCH = """

// === BEGIN SENVIA_PATCH_176_MIDI_STEP_EQ_CODEC ===
object MidiStepCodec {
    const val GATE_1_16 = 1
    const val GATE_1_8  = 2
    const val GATE_1_4  = 4
    const val GATE_1_2  = 8

    private const val MASK_7BIT = 0x7F
    private const val MASK_4BIT = 0x0F
    private const val BIT_TIE   = 1 shl 18

    @JvmStatic
    fun pack(pitch: Int, velocity: Int, gateSteps: Int, isTieContinuation: Boolean = false): Int {
        val p = pitch and MASK_7BIT
        val v = velocity and MASK_7BIT
        val g = gateSteps.coerceIn(1, 15) and MASK_4BIT
        val tie = if (isTieContinuation) BIT_TIE else 0
        return p or (v shl 7) or (g shl 14) or tie
    }

    @JvmStatic
    fun unpackPitch(cell: Int): Int = cell and MASK_7BIT

    @JvmStatic
    fun unpackVelocity(cell: Int): Int = (cell ushr 7) and MASK_7BIT

    @JvmStatic
    fun unpackGateSteps(cell: Int): Int = ((cell ushr 14) and MASK_4BIT).coerceAtLeast(1)

    @JvmStatic
    fun isTieContinuation(cell: Int): Boolean = (cell and BIT_TIE) != 0

    @JvmStatic
    fun isTrigger(cell: Int): Boolean = unpackVelocity(cell) > 0 && !isTieContinuation(cell)

    @JvmStatic
    fun writeNoteSpan(
        laneGrid: IntArray,
        startStep: Int,
        pitch: Int,
        velocity: Int,
        gateSteps: Int
    ) {
        if (laneGrid.isEmpty()) return
        val totalSteps = laneGrid.size
        val idx0 = ((startStep % totalSteps) + totalSteps) % totalSteps

        val prevGate = unpackGateSteps(laneGrid[idx0])
        for (offset in 1 until prevGate) {
            val clearIdx = (idx0 + offset) % totalSteps
            if (isTieContinuation(laneGrid[clearIdx])) {
                laneGrid[clearIdx] = 0
            }
        }

        if (velocity <= 0) {
            laneGrid[idx0] = 0
            return
        }

        val clampedGate = gateSteps.coerceIn(1, 8)
        laneGrid[idx0] = pack(pitch, velocity, clampedGate, isTieContinuation = false)

        for (offset in 1 until clampedGate) {
            val tieIdx = (idx0 + offset) % totalSteps
            laneGrid[tieIdx] = pack(pitch, velocity, 1, isTieContinuation = true)
        }
    }
}

object EngineEarEqTaper {
    const val MAX_EQ_DB = 12.0f
    const val DEFAULT_UNITY_SLIDER = 0.5f

    @JvmStatic
    fun sliderToEqDb(u: Float, maxDb: Float = MAX_EQ_DB): Float {
        val clamped = u.coerceIn(0.0f, 1.0f)
        return (clamped - 0.5f) * 2.0f * maxDb
    }

    @JvmStatic
    fun eqDbToSlider(db: Float, maxDb: Float = MAX_EQ_DB): Float {
        return ((db / (2.0f * maxDb)) + 0.5f).coerceIn(0.0f, 1.0f)
    }

    @JvmStatic
    fun sliderToFxSend(u: Float, maxSendLinear: Float = 0.707f): Float {
        val clamped = u.coerceIn(0.0f, 1.0f)
        return if (clamped < 0.01f) 0.0f else clamped * clamped * clamped * maxSendLinear
    }

    @JvmStatic
    fun polyVoiceHeadroom(maxVoices: Int, trim: Float = 0.24f): Float {
        val norm = 1.0f / sqrt(max(1, maxVoices).toFloat())
        return min(trim, norm * 0.55f)
    }
}

class LaneThreeBandEq(private val sampleRate: Float = 44100f) {
    private val coeffs = FloatArray(15)
    private val zState = FloatArray(6)

    init {
        updateFromSliders(0.5f, 0.5f, 0.5f)
    }

    fun updateFromSliders(lowSlider: Float, midSlider: Float, highSlider: Float) {
        computeLowShelf(0, 110f, EngineEarEqTaper.sliderToEqDb(lowSlider))
        computePeaking(5, 1100f, 1.0f, EngineEarEqTaper.sliderToEqDb(midSlider))
        computeHighShelf(10, 6500f, EngineEarEqTaper.sliderToEqDb(highSlider))
    }

    private fun setBypass(offset: Int) {
        coeffs[offset] = 1.0f
        coeffs[offset + 1] = 0.0f
        coeffs[offset + 2] = 0.0f
        coeffs[offset + 3] = 0.0f
        coeffs[offset + 4] = 0.0f
    }

    private fun computePeaking(offset: Int, freq: Float, q: Float, dbGain: Float) {
        if (abs(dbGain) < 0.05f) {
            setBypass(offset)
            return
        }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0f * q)

        val b0 = 1.0f + alpha * a
        val b1 = -2.0f * cosW0
        val b2 = 1.0f - alpha * a
        val invA0 = 1.0f / (1.0f + alpha / a)
        val a1 = -2.0f * cosW0
        val a2 = 1.0f - alpha / a

        coeffs[offset] = b0 * invA0
        coeffs[offset + 1] = b1 * invA0
        coeffs[offset + 2] = b2 * invA0
        coeffs[offset + 3] = a1 * invA0
        coeffs[offset + 4] = a2 * invA0
    }

    private fun computeLowShelf(offset: Int, freq: Float, dbGain: Float) {
        if (abs(dbGain) < 0.05f) {
            setBypass(offset)
            return
        }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))

        val aPlus1 = a + 1.0f
        val aMinus1 = a - 1.0f
        val b0 = a * (aPlus1 - aMinus1 * cosW0 + twoSqrtAAlpha)
        val b1 = 2.0f * a * (aMinus1 - aPlus1 * cosW0)
        val b2 = a * (aPlus1 - aMinus1 * cosW0 - twoSqrtAAlpha)
        val invA0 = 1.0f / (aPlus1 + aMinus1 * cosW0 + twoSqrtAAlpha)
        val a1 = -2.0f * (aMinus1 + aPlus1 * cosW0)
        val a2 = aPlus1 + aMinus1 * cosW0 - twoSqrtAAlpha

        coeffs[offset] = b0 * invA0
        coeffs[offset + 1] = b1 * invA0
        coeffs[offset + 2] = b2 * invA0
        coeffs[offset + 3] = a1 * invA0
        coeffs[offset + 4] = a2 * invA0
    }

    private fun computeHighShelf(offset: Int, freq: Float, dbGain: Float) {
        if (abs(dbGain) < 0.05f) {
            setBypass(offset)
            return
        }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))

        val aPlus1 = a + 1.0f
        val aMinus1 = a - 1.0f
        val b0 = a * (aPlus1 + aMinus1 * cosW0 + twoSqrtAAlpha)
        val b1 = -2.0f * a * (aMinus1 + aPlus1 * cosW0)
        val b2 = a * (aPlus1 + aMinus1 * cosW0 - twoSqrtAAlpha)
        val invA0 = 1.0f / (aPlus1 - aMinus1 * cosW0 + twoSqrtAAlpha)
        val a1 = 2.0f * (aMinus1 - aPlus1 * cosW0)
        val a2 = aPlus1 - aMinus1 * cosW0 - twoSqrtAAlpha

        coeffs[offset] = b0 * invA0
        coeffs[offset + 1] = b1 * invA0
        coeffs[offset + 2] = b2 * invA0
        coeffs[offset + 3] = a1 * invA0
        coeffs[offset + 4] = a2 * invA0
    }

    fun processInPlace(buffer: FloatArray, frameCount: Int = buffer.size) {
        for (band in 0..2) {
            val cOff = band * 5
            val b0 = coeffs[cOff]
            val b1 = coeffs[cOff + 1]
            val b2 = coeffs[cOff + 2]
            val a1 = coeffs[cOff + 3]
            val a2 = coeffs[cOff + 4]
            if (b0 == 1.0f && b1 == 0.0f && a1 == 0.0f) continue

            val sOff = band * 2
            var z1 = zState[sOff]
            var z2 = zState[sOff + 1]
            for (i in 0 until frameCount) {
                val x = buffer[i]
                val y = b0 * x + z1
                z1 = b1 * x - a1 * y + z2
                z2 = b2 * x - a2 * y
                buffer[i] = y
            }
            zState[sOff] = z1
            zState[sOff + 1] = z2
        }
    }
}
// === END SENVIA_PATCH_176_MIDI_STEP_EQ_CODEC ===
"""

ENGINE_MEMBER_PATCH = """
    // === BEGIN SENVIA_PATCH_176_ENGINE_HOOKS ===
    private val patchMaxLanes = 16
    private val activeLanePitchSpan = IntArray(patchMaxLanes) { -1 }
    private val remainingLaneGateSteps = IntArray(patchMaxLanes) { 0 }
    private val calibratedLaneEqs = Array(patchMaxLanes) { LaneThreeBandEq(44100f) }
    private val calibratedLaneFxSend = FloatArray(patchMaxLanes) { EngineEarEqTaper.sliderToFxSend(0.35f) }

    fun setLaneEqAndFxCalibrated(lane: Int, lowU: Float, midU: Float, highU: Float, fxU: Float) {
        if (lane !in 0 until patchMaxLanes) return
        calibratedLaneEqs[lane].updateFromSliders(lowU, midU, highU)
        calibratedLaneFxSend[lane] = EngineEarEqTaper.sliderToFxSend(fxU)
    }

    fun processCalibratedLaneEq(lane: Int, buffer: FloatArray, frameCount: Int = buffer.size) {
        if (lane in 0 until patchMaxLanes) {
            calibratedLaneEqs[lane].processInPlace(buffer, frameCount)
        }
    }

    fun getCalibratedFxSendGain(lane: Int): Float =
        if (lane in 0 until patchMaxLanes) calibratedLaneFxSend[lane] else 0.0f

    fun stepSpanGateTick(
        lane: Int,
        cell: Int,
        onNoteOn: (laneIdx: Int, pitch: Int, vel: Int) -> Unit,
        onNoteOff: (laneIdx: Int, pitch: Int) -> Unit
    ) {
        if (lane !in 0 until patchMaxLanes) return
        if (remainingLaneGateSteps[lane] > 0) {
            remainingLaneGateSteps[lane]--
            if (remainingLaneGateSteps[lane] == 0 && activeLanePitchSpan[lane] >= 0) {
                val continuesSame = MidiStepCodec.isTieContinuation(cell) &&
                    MidiStepCodec.unpackPitch(cell) == activeLanePitchSpan[lane]
                if (!continuesSame) {
                    onNoteOff(lane, activeLanePitchSpan[lane])
                    activeLanePitchSpan[lane] = -1
                }
            }
        }
        if (MidiStepCodec.isTrigger(cell)) {
            val pitch = MidiStepCodec.unpackPitch(cell)
            val vel = MidiStepCodec.unpackVelocity(cell)
            val gateSteps = MidiStepCodec.unpackGateSteps(cell)
            if (activeLanePitchSpan[lane] >= 0) {
                onNoteOff(lane, activeLanePitchSpan[lane])
            }
            onNoteOn(lane, pitch, vel)
            activeLanePitchSpan[lane] = pitch
            remainingLaneGateSteps[lane] = gateSteps
        }
    }
    // === END SENVIA_PATCH_176_ENGINE_HOOKS ===
"""

if "object MidiStepCodec" not in studio_src:
    studio_src = studio_src.rstrip() + "\n" + STUDIO_TOPLEVEL_PATCH
    studio_changed = True
    print("[PATCH] Added MidiStepCodec, EngineEarEqTaper, and LaneThreeBandEq to EngineEarMidiStudio.kt")
else:
    print("[SKIP] MidiStepCodec already present in EngineEarMidiStudio.kt")

if "SENVIA_PATCH_176_ENGINE_HOOKS" not in studio_src:
    engine_close = find_class_closing_brace(studio_src, "EngineEarMidiEngine")
    if engine_close >= 0:
        studio_src = studio_src[:engine_close] + ENGINE_MEMBER_PATCH + "\n" + studio_src[engine_close:]
        studio_changed = True
        print("[PATCH] Injected calibrated EQ & span-gate hooks into class EngineEarMidiEngine")
    else:
        print("[WARN] class EngineEarMidiEngine brace not found; top-level codecs still available.")


# ---------------------------------------------------------------------------
# 2. Patch EngineEarMidiWorkstationView.kt
# ---------------------------------------------------------------------------
view_src = view_path.read_text(encoding="utf-8")
view_changed = False

view_src_new = ensure_imports(
    view_src,
    [
        "com.senvia.workspace.audio.MidiStepCodec",
        "com.senvia.workspace.audio.EngineEarEqTaper",
        "android.graphics.Canvas",
        "android.graphics.Paint",
        "android.graphics.RectF",
        "android.view.MotionEvent",
        "java.util.Locale",
        "kotlin.math.abs",
        "kotlin.math.log10",
        "kotlin.math.min",
    ],
)
if view_src_new != view_src:
    view_src = view_src_new
    view_changed = True

# Normalize any legacy 1.0f / 0.8f EQ slider defaults in the view to 0.5f (0.0 dB unity)
eq_default_pattern = re.compile(r"(\b(?:eqLow|eqMid|eqHigh|laneEq\w*)\b[^=\n]*=\s*FloatArray\([^)]+\)\s*\{\s*)(?:1\.0f|1f|0\.8f|0\.75f)(\s*\})")
view_norm, sub_count = eq_default_pattern.subn(r"\g<1>0.5f\g<2>", view_src)
if sub_count > 0:
    view_src = view_norm
    view_changed = True
    print(f"[PATCH] Normalized {sub_count} legacy EQ slider array initializer(s) to 0.5f (0.0 dB flat)")

VIEW_MEMBER_PATCH = """
    // === BEGIN SENVIA_PATCH_176_WORKSTATION_UI ===
    private val patchMaxUiLanes = 16
    private val gateOptions = intArrayOf(
        MidiStepCodec.GATE_1_16,
        MidiStepCodec.GATE_1_8,
        MidiStepCodec.GATE_1_4,
        MidiStepCodec.GATE_1_2
    )
    private val gateLabels = arrayOf("1/16", "1/8", "1/4", "1/2")
    private var selectedGateSteps: Int = MidiStepCodec.GATE_1_16
    private var dragAnchorStep: Int = -1
    private var dragActiveLane: Int = -1

    private val calibratedEqLowSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqMidSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqHighSlider = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedFxSendSlider = FloatArray(patchMaxUiLanes) { 0.35f }
    private val durationPillRects = Array(4) { RectF() }

    private fun applyCenterDetent(rawNorm: Float, detentRadius: Float = 0.025f): Float {
        val clamped = rawNorm.coerceIn(0.0f, 1.0f)
        return if (abs(clamped - 0.5f) <= detentRadius) 0.5f else clamped
    }

    fun formatEqDbLabel(sliderVal: Float): String {
        val db = EngineEarEqTaper.sliderToEqDb(sliderVal)
        return when {
            abs(db) < 0.05f -> "0.0 dB"
            db > 0f -> String.format(Locale.US, "+%.1f dB", db)
            else -> String.format(Locale.US, "%.1f dB", db)
        }
    }

    fun formatFxSendDbLabel(sliderVal: Float): String {
        val lin = EngineEarEqTaper.sliderToFxSend(sliderVal)
        if (lin <= 0.0001f) return "-inf dB"
        val db = (20.0 * log10(lin.toDouble())).toFloat()
        return String.format(Locale.US, "%.1f dB", db)
    }

    fun drawDurationSelectorBar(
        canvas: Canvas,
        left: Float,
        top: Float,
        pillWidth: Float,
        pillHeight: Float,
        gap: Float,
        fillPaint: Paint,
        textPaint: Paint
    ) {
        for (i in gateOptions.indices) {
            val x0 = left + i * (pillWidth + gap)
            val rect = durationPillRects[i]
            rect.set(x0, top, x0 + pillWidth, top + pillHeight)

            val isSelected = selectedGateSteps == gateOptions[i]
            fillPaint.color = if (isSelected) 0xFF00E5FF.toInt() else 0xFF1E2630.toInt()
            canvas.drawRoundRect(rect, 8f, 8f, fillPaint)

            textPaint.color = if (isSelected) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
            val textY = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(gateLabels[i], rect.centerX(), textY, textPaint)
        }
    }

    fun drawLaneStepSpans(
        canvas: Canvas,
        laneGrid: IntArray,
        barOffsetStep: Int,
        gridLeft: Float,
        rowTop: Float,
        cellWidth: Float,
        rowHeight: Float,
        pad: Float,
        activePaint: Paint,
        emptyPaint: Paint
    ) {
        for (s in 0 until 16) {
            val x0 = gridLeft + s * cellWidth + pad
            val x1 = gridLeft + (s + 1) * cellWidth - pad
            canvas.drawRoundRect(x0, rowTop + pad, x1, rowTop + rowHeight - pad, 6f, 6f, emptyPaint)
        }

        for (s in 0 until 16) {
            val stepIdx = barOffsetStep + s
            if (stepIdx >= laneGrid.size) break
            val cell = laneGrid[stepIdx]

            if (MidiStepCodec.isTrigger(cell)) {
                val gate = MidiStepCodec.unpackGateSteps(cell)
                val visibleSteps = min(gate, 16 - s)
                val x0 = gridLeft + s * cellWidth + pad
                val x1 = gridLeft + (s + visibleSteps) * cellWidth - pad
                canvas.drawRoundRect(x0, rowTop + pad, x1, rowTop + rowHeight - pad, 8f, 8f, activePaint)
            } else if (s == 0 && MidiStepCodec.isTieContinuation(cell)) {
                var tailLen = 1
                while (tailLen < 16 &&
                    barOffsetStep + tailLen < laneGrid.size &&
                    MidiStepCodec.isTieContinuation(laneGrid[barOffsetStep + tailLen])
                ) {
                    tailLen++
                }
                val x0 = gridLeft + pad
                val x1 = gridLeft + tailLen * cellWidth - pad
                canvas.drawRoundRect(x0, rowTop + pad, x1, rowTop + rowHeight - pad, 8f, 8f, activePaint)
            }
        }
    }

    fun handleDurationPillAndSpanTouch(
        action: Int,
        touchX: Float,
        touchY: Float,
        laneIndex: Int,
        stepInBar: Int,
        barOffsetStep: Int,
        laneGrid: IntArray?,
        activePitch: Int,
        defaultVelocity: Int = 104
    ): Boolean {
        if (action == MotionEvent.ACTION_DOWN) {
            for (i in durationPillRects.indices) {
                if (durationPillRects[i].contains(touchX, touchY)) {
                    selectedGateSteps = gateOptions[i]
                    invalidate()
                    return true
                }
            }
        }

        if (laneGrid == null || laneIndex !in 0 until patchMaxUiLanes || stepInBar !in 0..15) return false
        val absStep = barOffsetStep + stepInBar
        if (absStep !in laneGrid.indices) return false

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val existing = laneGrid[absStep]
                if (MidiStepCodec.isTrigger(existing)) {
                    MidiStepCodec.writeNoteSpan(laneGrid, absStep, 0, 0, 1)
                    dragAnchorStep = -1
                    dragActiveLane = -1
                } else {
                    MidiStepCodec.writeNoteSpan(
                        laneGrid = laneGrid,
                        startStep = absStep,
                        pitch = activePitch,
                        velocity = defaultVelocity,
                        gateSteps = selectedGateSteps
                    )
                    dragAnchorStep = absStep
                    dragActiveLane = laneIndex
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragActiveLane == laneIndex && dragAnchorStep >= 0 && absStep >= dragAnchorStep) {
                    val rawSpan = (absStep - dragAnchorStep) + 1
                    val snappedGate = when {
                        rawSpan >= 7 -> MidiStepCodec.GATE_1_2
                        rawSpan >= 4 -> MidiStepCodec.GATE_1_4
                        rawSpan >= 2 -> MidiStepCodec.GATE_1_8
                        else -> selectedGateSteps
                    }
                    MidiStepCodec.writeNoteSpan(
                        laneGrid = laneGrid,
                        startStep = dragAnchorStep,
                        pitch = activePitch,
                        velocity = defaultVelocity,
                        gateSteps = snappedGate
                    )
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragAnchorStep = -1
                dragActiveLane = -1
                return true
            }
        }
        return false
    }

    fun updateCalibratedLaneMixer(
        lane: Int,
        bandIndex: Int,
        rawNormValue: Float,
        onSyncEngine: (laneIdx: Int, lowU: Float, midU: Float, highU: Float, fxU: Float) -> Unit,
        resetToDefault: Boolean = false
    ) {
        if (lane !in 0 until patchMaxUiLanes) return
        when (bandIndex) {
            0 -> calibratedEqLowSlider[lane]  = if (resetToDefault) 0.5f else applyCenterDetent(rawNormValue)
            1 -> calibratedEqMidSlider[lane]  = if (resetToDefault) 0.5f else applyCenterDetent(rawNormValue)
            2 -> calibratedEqHighSlider[lane] = if (resetToDefault) 0.5f else applyCenterDetent(rawNormValue)
            3 -> calibratedFxSendSlider[lane] = if (resetToDefault) 0.35f else rawNormValue.coerceIn(0f, 1f)
        }
        onSyncEngine(
            lane,
            calibratedEqLowSlider[lane],
            calibratedEqMidSlider[lane],
            calibratedEqHighSlider[lane],
            calibratedFxSendSlider[lane]
        )
        invalidate()
    }
    // === END SENVIA_PATCH_176_WORKSTATION_UI ===
"""

if "SENVIA_PATCH_176_WORKSTATION_UI" not in view_src:
    view_close = find_class_closing_brace(view_src, "EngineEarMidiWorkstationView")
    if view_close < 0:
        raise SystemExit("[ERROR] Could not locate closing brace of class EngineEarMidiWorkstationView")
    view_src = view_src[:view_close] + VIEW_MEMBER_PATCH + "\n" + view_src[view_close:]
    view_changed = True
    print("[PATCH] Injected duration pill bar, span renderer, and center-detent EQ helpers into EngineEarMidiWorkstationView.kt")
else:
    print("[SKIP] Workstation UI helpers already present in EngineEarMidiWorkstationView.kt")

if not dry_run:
    if studio_changed:
        studio_path.write_text(studio_src, encoding="utf-8")
    if view_changed:
        view_path.write_text(view_src, encoding="utf-8")
PYEOF

AFTER_KT=$(count_kt_files)
DELTA_KT=$(( AFTER_KT - BEFORE_KT ))

echo "----------------------------------------------------------------"
echo " Post-patch .kt : $AFTER_KT / 180 (Delta: $DELTA_KT)"
echo "----------------------------------------------------------------"

if (( DELTA_KT != 0 )); then
  echo "[ERROR] Patch unexpectedly changed .kt file count by $DELTA_KT!"
  exit 1
fi

if (( AFTER_KT > 180 )); then
  echo "[FAIL] Total .kt file count ($AFTER_KT) exceeds the 180-file limit."
  echo "       Top directories by .kt count:"
  find "$PROJECT_ROOT" -type f -name "*.kt" \
    -not -path "*/build/*" -not -path "*/.gradle/*" -not -path "*/.git/*" \
    | sed 's|/[^/]*$||' | sort | uniq -c | sort -nr | head -n 8
  exit 2
fi

echo "[OK] Verified: $AFTER_KT / 180 .kt files (0 new files added)."
echo "[NEXT] Reload from disk in Android Studio, then run:"
echo "       cd \"$PROJECT_ROOT\" && ./verify_local.sh"