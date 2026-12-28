#!/usr/bin/env bash
# SenviaOS v1.7.6 - Cumulative EngineEar MIDI Studio & Workstation UI Patcher (macOS Bash 3.2+ / Python 3)
# Includes:
#   1. MidiStepCodec (1/16, 1/8, 1/4, 1/2 gate spans + tie flags)
#   2. EngineEarEqTaper & LaneThreeBandEq (0.5f = 0.0 dB unity EQ + cubic FX send taper)
#   3. BluesProgressionGenerator (12-Bar Blues voice leader + B.B. Box bends/vibrato) & DeepHouseProgressionGenerator
#   4. Workstation UI: Genre ([DEEP HOUSE] / [12-BAR BLUES]) + 12-Key Bar + Duration Pill Bar + Span Grid
#   5. Idempotent replacement of any prior SENVIA_PATCH_176_* blocks & <= 180 .kt file count audit

set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"
DRY_RUN="${2:-}"

if [[ ! -d "$PROJECT_ROOT" ]]; then
  echo "[ERROR] Project root not found: $PROJECT_ROOT"
  echo "Usage: ./apply_cumulative_engine_ear_176.sh [/path/to/SenviaOS-v1.7.6] [--dry-run]"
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
echo " SenviaOS v1.7.6 Cumulative EngineEar MIDI & UI Patcher"
echo " Root           : $PROJECT_ROOT"
echo " Pre-patch .kt  : $BEFORE_KT / 180"
echo "================================================================"

STUDIO_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiStudio.kt" \
  -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

VIEW_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiWorkstationView.kt" \
  -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

if [[ -z "$STUDIO_KT" || -z "$VIEW_KT" ]]; then
  echo "[ERROR] Missing target file(s):"
  echo "  EngineEarMidiStudio.kt          -> ${STUDIO_KT:-NOT FOUND}"
  echo "  EngineEarMidiWorkstationView.kt -> ${VIEW_KT:-NOT FOUND}"
  exit 1
fi

echo "[FOUND] Studio Engine : $STUDIO_KT"
echo "[FOUND] Workstation UI: $VIEW_KT"

BACKUP_DIR="$HOME/.senvia_patch_backups/cumulative_midi_$(date +%Y%m%d_%H%M%S)"
if [[ "$DRY_RUN" != "--dry-run" ]]; then
  mkdir -p "$BACKUP_DIR"
  cp -p "$STUDIO_KT" "$BACKUP_DIR/EngineEarMidiStudio.kt.bak"
  cp -p "$VIEW_KT" "$BACKUP_DIR/EngineEarMidiWorkstationView.kt.bak"
  echo "[BACKUP] Originals backed up outside source tree -> $BACKUP_DIR"
else
  echo "[DRY-RUN] Previewing cumulative patch without modifying disk."
fi

python3 - "$STUDIO_KT" "$VIEW_KT" "$DRY_RUN" << 'PYEOF'
import re
import sys
from pathlib import Path

studio_path = Path(sys.argv[1])
view_path = Path(sys.argv[2])
dry_run = (sys.argv[3] == "--dry-run")


def strip_prior_patch_blocks(src: str) -> str:
    """Removes any earlier partial or cumulative SENVIA_PATCH_176_* blocks for clean idempotency."""
    pattern = re.compile(
        r"\n?[ \t]*// === BEGIN SENVIA_PATCH_176_[A-Z0-9_]+ ===.*?// === END SENVIA_PATCH_176_[A-Z0-9_]+ ===[ \t]*\n?",
        flags=re.DOTALL,
    )
    return pattern.sub("\n", src)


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


def find_class_closing_brace(src: str, class_name: str) -> int:
    m = re.search(rf"\b(class|object)\s+{re.escape(class_name)}\b", src)
    if not m:
        return -1
    i, n = m.end(), len(src)
    brace_start = -1
    in_lc = in_bc = in_str = False
    sc = ""
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if in_lc:
            if c == "\n": in_lc = False
        elif in_bc:
            if c == "*" and nx == "/": in_bc = False; i += 1
        elif in_str:
            if c == "\\": i += 1
            elif c == sc: in_str = False
        else:
            if c == "/" and nx == "/": in_lc = True; i += 1
            elif c == "/" and nx == "*": in_bc = True; i += 1
            elif c in ('"', "'"): in_str = True; sc = c
            elif c == "{": brace_start = i; break
        i += 1
    if brace_start < 0:
        return -1

    depth = 0
    i = brace_start
    while i < n:
        c, nx = src[i], src[i + 1] if i + 1 < n else ""
        if in_lc:
            if c == "\n": in_lc = False
        elif in_bc:
            if c == "*" and nx == "/": in_bc = False; i += 1
        elif in_str:
            if c == "\\": i += 1
            elif c == sc: in_str = False
        else:
            if c == "/" and nx == "/": in_lc = True; i += 1
            elif c == "/" and nx == "*": in_bc = True; i += 1
            elif c in ('"', "'"): in_str = True; sc = c
            elif c == "{": depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


# ===========================================================================
# 1. EngineEarMidiStudio.kt Cumulative Upgrade
# ===========================================================================
studio_src = strip_prior_patch_blocks(studio_path.read_text(encoding="utf-8"))
studio_src = ensure_imports(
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

STUDIO_CUMULATIVE_TOPLEVEL = """
// === BEGIN SENVIA_PATCH_176_CUMULATIVE_TOPLEVEL ===
enum class StudioGenrePreset(val code: Int, val label: String) {
    DEEP_HOUSE(0, "DEEP HOUSE"),
    BLUES_12BAR(1, "12-BAR BLUES");

    companion object {
        @JvmStatic
        fun fromCode(code: Int): StudioGenrePreset =
            if (code == 1) BLUES_12BAR else DEEP_HOUSE
    }
}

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
        if (abs(dbGain) < 0.05f) { setBypass(offset); return }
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
        if (abs(dbGain) < 0.05f) { setBypass(offset); return }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))

        val ap1 = a + 1.0f
        val am1 = a - 1.0f
        val b0 = a * (ap1 - am1 * cosW0 + twoSqrtAAlpha)
        val b1 = 2.0f * a * (am1 - ap1 * cosW0)
        val b2 = a * (ap1 - am1 * cosW0 - twoSqrtAAlpha)
        val invA0 = 1.0f / (ap1 + am1 * cosW0 + twoSqrtAAlpha)
        val a1 = -2.0f * (am1 + ap1 * cosW0)
        val a2 = ap1 + am1 * cosW0 - twoSqrtAAlpha

        coeffs[offset] = b0 * invA0
        coeffs[offset + 1] = b1 * invA0
        coeffs[offset + 2] = b2 * invA0
        coeffs[offset + 3] = a1 * invA0
        coeffs[offset + 4] = a2 * invA0
    }

    private fun computeHighShelf(offset: Int, freq: Float, dbGain: Float) {
        if (abs(dbGain) < 0.05f) { setBypass(offset); return }
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))

        val ap1 = a + 1.0f
        val am1 = a - 1.0f
        val b0 = a * (ap1 + am1 * cosW0 + twoSqrtAAlpha)
        val b1 = -2.0f * a * (am1 + ap1 * cosW0)
        val b2 = a * (ap1 + am1 * cosW0 - twoSqrtAAlpha)
        val invA0 = 1.0f / (ap1 - am1 * cosW0 + twoSqrtAAlpha)
        val a1 = 2.0f * (am1 - ap1 * cosW0)
        val a2 = ap1 - am1 * cosW0 - twoSqrtAAlpha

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

object BluesProgressionGenerator {
    private val QUICK_CHANGE_12BAR = intArrayOf(0, 5, 0, 0, 5, 5, 0, 0, 7, 5, 0, 7)
    private const val STEPS_PER_BAR = 16

    @JvmStatic
    fun packArticulation(bendCents: Int, vibratoCents: Int): Int {
        val b = bendCents.coerceIn(-1200, 1200) and 0xFFFF
        val v = vibratoCents.coerceIn(0, 400) and 0xFFFF
        return b or (v shl 16)
    }

    @JvmStatic
    fun unpackBendCents(articulation: Int): Int = (articulation shl 16) shr 16

    @JvmStatic
    fun unpackVibratoCents(articulation: Int): Int = (articulation ushr 16) and 0xFFFF

    @JvmStatic
    fun voiceLeadShell(
        pc0: Int,
        pc1: Int,
        pc2: Int,
        hasPrev: Boolean,
        prevVoicing: IntArray,
        voicingOut: IntArray
    ) {
        val targetPcs = intArrayOf(pc0, pc1, pc2)
        if (!hasPrev) {
            voicingOut[0] = 60 + pc0
            voicingOut[1] = 60 + pc1
            voicingOut[2] = if (60 + pc2 < 64) 72 + pc2 else 60 + pc2
            sort3InPlace(voicingOut)
            return
        }

        var usedMask = 0
        for (vIdx in 0..2) {
            val prevNote = prevVoicing[vIdx]
            var bestPitch = prevNote
            var bestPcIdx = 0
            var bestDist = 999

            for (pcIdx in 0..2) {
                if ((usedMask and (1 shl pcIdx)) != 0) continue
                val pc = targetPcs[pcIdx]
                for (oct in 3..5) {
                    val cand = oct * 12 + pc
                    if (cand in 53..76) {
                        val dist = abs(cand - prevNote)
                        if (dist < bestDist) {
                            bestDist = dist
                            bestPitch = cand
                            bestPcIdx = pcIdx
                        }
                    }
                }
            }
            voicingOut[vIdx] = bestPitch
            usedMask = usedMask or (1 shl bestPcIdx)
        }
        sort3InPlace(voicingOut)
    }

    private fun sort3InPlace(a: IntArray) {
        if (a[0] > a[1]) { val t = a[0]; a[0] = a[1]; a[1] = t }
        if (a[1] > a[2]) { val t = a[1]; a[1] = a[2]; a[2] = t }
        if (a[0] > a[1]) { val t = a[0]; a[0] = a[1]; a[1] = t }
    }

    @JvmStatic
    fun populateBluesArrangement(
        rootMidi: Int = 48,
        totalBars: Int = 128,
        bassGrid: IntArray,
        compGrid0: IntArray,
        compGrid1: IntArray,
        compGrid2: IntArray,
        leadGrid: IntArray,
        leadArticulationGrid: IntArray? = null
    ) {
        val maxSteps = minOf(
            totalBars * STEPS_PER_BAR,
            bassGrid.size, compGrid0.size, compGrid1.size, compGrid2.size, leadGrid.size
        )
        val effectiveBars = maxSteps / STEPS_PER_BAR
        if (effectiveBars <= 0) return

        bassGrid.fill(0, 0, maxSteps)
        compGrid0.fill(0, 0, maxSteps)
        compGrid1.fill(0, 0, maxSteps)
        compGrid2.fill(0, 0, maxSteps)
        leadGrid.fill(0, 0, maxSteps)
        if (leadArticulationGrid != null && leadArticulationGrid.size >= maxSteps) {
            leadArticulationGrid.fill(0, 0, maxSteps)
        }

        val prevVoicing = IntArray(3)
        val currVoicing = IntArray(3)
        var hasPrev = false
        val boxAnchor = rootMidi + 24

        for (bar in 0 until effectiveBars) {
            val chorusBar = bar % 12
            val deg = QUICK_CHANGE_12BAR[chorusBar]
            val barStep0 = bar * STEPS_PER_BAR
            val chordRoot = rootMidi + deg

            val bassRoot = (chordRoot - 12).coerceIn(28, 60)
            MidiStepCodec.writeNoteSpan(bassGrid, barStep0 + 0,  bassRoot,      98, MidiStepCodec.GATE_1_2)
            MidiStepCodec.writeNoteSpan(bassGrid, barStep0 + 8,  bassRoot + 7,  90, MidiStepCodec.GATE_1_4)
            MidiStepCodec.writeNoteSpan(bassGrid, barStep0 + 12, bassRoot + 10, 92, MidiStepCodec.GATE_1_4)

            voiceLeadShell(
                (chordRoot + 4) % 12, (chordRoot + 10) % 12, (chordRoot + 14) % 12,
                hasPrev, prevVoicing, currVoicing
            )
            prevVoicing[0] = currVoicing[0]; prevVoicing[1] = currVoicing[1]; prevVoicing[2] = currVoicing[2]
            hasPrev = true

            stampChord(compGrid0, compGrid1, compGrid2, barStep0 + 0, currVoicing, 82, MidiStepCodec.GATE_1_4)
            stampChord(compGrid0, compGrid1, compGrid2, barStep0 + 6, currVoicing, 75, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, barStep0 + 8, currVoicing, 78, MidiStepCodec.GATE_1_2)

            when {
                chorusBar == 8 || chorusBar == 11 -> {
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 0,  boxAnchor + 7, 108, MidiStepCodec.GATE_1_4, 200, 28)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 4,  boxAnchor + 4, 100, MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 6,  boxAnchor + 2, 98,  MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 8,  boxAnchor,     106, MidiStepCodec.GATE_1_2, 0,   36)
                }
                chorusBar == 1 || chorusBar == 4 -> {
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 2,  boxAnchor - 3, 94,  MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 4,  boxAnchor,     100, MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 6,  boxAnchor + 3, 106, MidiStepCodec.GATE_1_4, 45,  24)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 10, boxAnchor + 2, 96,  MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 12, boxAnchor,     102, MidiStepCodec.GATE_1_4, 0,   30)
                }
                chorusBar % 2 == 0 -> {
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 2,  boxAnchor - 3, 94,  MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 4,  boxAnchor,     100, MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 6,  boxAnchor + 2, 105, MidiStepCodec.GATE_1_4, 100, 18)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 10, boxAnchor + 3, 108, MidiStepCodec.GATE_1_8, 50,  0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 12, boxAnchor,     104, MidiStepCodec.GATE_1_4, 0,   34)
                }
                else -> {
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 12, boxAnchor - 3, 88,  MidiStepCodec.GATE_1_8, 0,   0)
                    writeLeadNote(leadGrid, leadArticulationGrid, barStep0 + 14, boxAnchor,     96,  MidiStepCodec.GATE_1_8, 0,   20)
                }
            }
        }
    }

    /**
     * Key-aware 4-bar minor9 / VI-maj7 / iv9 / VII7 Deep House generator with 1/8, 1/4, and 1/2 spans
     * so switching between [DEEP HOUSE] and [12-BAR BLUES] in the UI updates all melodic lanes cleanly.
     */
    @JvmStatic
    fun populateDeepHouseArrangement(
        rootMidi: Int = 48,
        totalBars: Int = 128,
        bassGrid: IntArray,
        compGrid0: IntArray,
        compGrid1: IntArray,
        compGrid2: IntArray,
        leadGrid: IntArray,
        leadArticulationGrid: IntArray? = null
    ) {
        val maxSteps = minOf(
            totalBars * STEPS_PER_BAR,
            bassGrid.size, compGrid0.size, compGrid1.size, compGrid2.size, leadGrid.size
        )
        val effectiveBars = maxSteps / STEPS_PER_BAR
        if (effectiveBars <= 0) return

        bassGrid.fill(0, 0, maxSteps)
        compGrid0.fill(0, 0, maxSteps)
        compGrid1.fill(0, 0, maxSteps)
        compGrid2.fill(0, 0, maxSteps)
        leadGrid.fill(0, 0, maxSteps)
        if (leadArticulationGrid != null && leadArticulationGrid.size >= maxSteps) {
            leadArticulationGrid.fill(0, 0, maxSteps)
        }

        // i9 -> VI(maj7) -> iv9 -> VII6/9 minor deep house loop
        val houseDegrees = intArrayOf(0, 8, 5, 10)
        val thirdOffsets = intArrayOf(3, 4, 3, 4)
        val seventhOffsets = intArrayOf(10, 11, 10, 10)

        val prevVoicing = IntArray(3)
        val currVoicing = IntArray(3)
        var hasPrev = false
        val leadOct = rootMidi + 24

        for (bar in 0 until effectiveBars) {
            val idx = bar % 4
            val barStep0 = bar * STEPS_PER_BAR
            val cRoot = rootMidi + houseDegrees[idx]
            val bassNote = (cRoot - 12).coerceIn(28, 58)

            // Classic offbeat + dotted Deep House sub-bass groove (1/8 & 1/4 spans)
            MidiStepCodec.writeNoteSpan(bassGrid, barStep0 + 2,  bassNote,     96, MidiStepCodec.GATE_1_8)
            MidiStepCodec.writeNoteSpan(bassGrid, barStep0 + 6,  bassNote,     92, MidiStepCodec.GATE_1_4)
            MidiStepCodec.writeNoteSpan(bassGrid, barStep0 + 10, bassNote + 7, 86, MidiStepCodec.GATE_1_8)
            MidiStepCodec.writeNoteSpan(bassGrid, barStep0 + 14, bassNote,     90, MidiStepCodec.GATE_1_8)

            voiceLeadShell(
                (cRoot + thirdOffsets[idx]) % 12,
                (cRoot + seventhOffsets[idx]) % 12,
                (cRoot + 14) % 12,
                hasPrev, prevVoicing, currVoicing
            )
            prevVoicing[0] = currVoicing[0]; prevVoicing[1] = currVoicing[1]; prevVoicing[2] = currVoicing[2]
            hasPrev = true

            // Syncopated warm Rhodes/chord stabs (1/8 stab -> 1/2 warm pad swell)
            stampChord(compGrid0, compGrid1, compGrid2, barStep0 + 0, currVoicing, 84, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, barStep0 + 3, currVoicing, 78, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, barStep0 + 8, currVoicing, 80, MidiStepCodec.GATE_1_2)

            // Hypnotic minor-pentatonic motif on odd bars
            if (bar % 2 == 0) {
                MidiStepCodec.writeNoteSpan(leadGrid, barStep0 + 4,  leadOct + 3, 88, MidiStepCodec.GATE_1_4)
                MidiStepCodec.writeNoteSpan(leadGrid, barStep0 + 10, leadOct + 7, 84, MidiStepCodec.GATE_1_8)
                MidiStepCodec.writeNoteSpan(leadGrid, barStep0 + 12, leadOct + 5, 86, MidiStepCodec.GATE_1_4)
            }
        }
    }

    private fun stampChord(
        g0: IntArray, g1: IntArray, g2: IntArray,
        step: Int, voicing: IntArray, vel: Int, gateSteps: Int
    ) {
        MidiStepCodec.writeNoteSpan(g0, step, voicing[0], vel, gateSteps)
        MidiStepCodec.writeNoteSpan(g1, step, voicing[1], vel - 3, gateSteps)
        MidiStepCodec.writeNoteSpan(g2, step, voicing[2], vel - 6, gateSteps)
    }

    private fun writeLeadNote(
        leadGrid: IntArray, artGrid: IntArray?,
        step: Int, pitch: Int, vel: Int, gateSteps: Int,
        bendCents: Int, vibratoCents: Int
    ) {
        MidiStepCodec.writeNoteSpan(leadGrid, step, pitch.coerceIn(0, 127), vel, gateSteps)
        if (artGrid != null && step in artGrid.indices) {
            val packed = packArticulation(bendCents, vibratoCents)
            for (off in 0 until gateSteps) {
                val idx = (step + off) % artGrid.size
                artGrid[idx] = packed
            }
        }
    }
}
// === END SENVIA_PATCH_176_CUMULATIVE_TOPLEVEL ===
"""

STUDIO_CUMULATIVE_ENGINE_HOOKS = """
    // === BEGIN SENVIA_PATCH_176_CUMULATIVE_ENGINE_HOOKS ===
    private val patchMaxLanes = 16
    private val activeLanePitchSpan = IntArray(patchMaxLanes) { -1 }
    private val remainingLaneGateSteps = IntArray(patchMaxLanes) { 0 }
    private val calibratedLaneEqs = Array(patchMaxLanes) { LaneThreeBandEq(44100f) }
    private val calibratedLaneFxSend = FloatArray(patchMaxLanes) { EngineEarEqTaper.sliderToFxSend(0.35f) }
    private val leadArticulationSteps = IntArray(128 * 16)

    var activeStudioGenre: StudioGenrePreset = StudioGenrePreset.DEEP_HOUSE
        private set
    var activeKeySemitone: Int = 0 // 0 = C .. 11 = B
        private set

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

    fun getLeadBendCentsAtStep(step: Int): Int =
        if (step in leadArticulationSteps.indices) {
            BluesProgressionGenerator.unpackBendCents(leadArticulationSteps[step])
        } else 0

    fun getLeadVibratoCentsAtStep(step: Int): Int =
        if (step in leadArticulationSteps.indices) {
            BluesProgressionGenerator.unpackVibratoCents(leadArticulationSteps[step])
        } else 0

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

    /**
     * Stamps either DEEP_HOUSE or BLUES_12BAR in the chosen chromatic key (0=C..11=B, base C3=48)
     * directly into the 5 melodic lane IntArrays.
     */
    fun applyGenreAndKeyPreset(
        genre: StudioGenrePreset,
        keySemitone: Int,
        bassGrid: IntArray,
        compGrid0: IntArray,
        compGrid1: IntArray,
        compGrid2: IntArray,
        leadGrid: IntArray,
        bars: Int = 128
    ) {
        activeStudioGenre = genre
        activeKeySemitone = ((keySemitone % 12) + 12) % 12
        val rootMidi = 48 + activeKeySemitone

        when (genre) {
            StudioGenrePreset.BLUES_12BAR -> {
                BluesProgressionGenerator.populateBluesArrangement(
                    rootMidi = rootMidi,
                    totalBars = bars,
                    bassGrid = bassGrid,
                    compGrid0 = compGrid0,
                    compGrid1 = compGrid1,
                    compGrid2 = compGrid2,
                    leadGrid = leadGrid,
                    leadArticulationGrid = leadArticulationSteps
                )
            }
            StudioGenrePreset.DEEP_HOUSE -> {
                BluesProgressionGenerator.populateDeepHouseArrangement(
                    rootMidi = rootMidi,
                    totalBars = bars,
                    bassGrid = bassGrid,
                    compGrid0 = compGrid0,
                    compGrid1 = compGrid1,
                    compGrid2 = compGrid2,
                    leadGrid = leadGrid,
                    leadArticulationGrid = leadArticulationSteps
                )
            }
        }
    }
    // === END SENVIA_PATCH_176_CUMULATIVE_ENGINE_HOOKS ===
"""

engine_close = find_class_closing_brace(studio_src, "EngineEarMidiEngine")
if engine_close >= 0:
    studio_src = studio_src[:engine_close] + STUDIO_CUMULATIVE_ENGINE_HOOKS + "\n" + studio_src[engine_close:]
    print("[PATCH] Injected cumulative DSP, EQ, and Genre/Key hooks into EngineEarMidiEngine")
else:
    print("[WARN] class EngineEarMidiEngine brace not found; top-level objects will still be injected.")

studio_src = studio_src.rstrip() + "\n" + STUDIO_CUMULATIVE_TOPLEVEL


# ===========================================================================
# 2. EngineEarMidiWorkstationView.kt Cumulative Upgrade (Genre/Key + Duration + EQ)
# ===========================================================================
view_src = strip_prior_patch_blocks(view_path.read_text(encoding="utf-8"))
view_src = ensure_imports(
    view_src,
    [
        "com.senvia.workspace.audio.MidiStepCodec",
        "com.senvia.workspace.audio.EngineEarEqTaper",
        "com.senvia.workspace.audio.StudioGenrePreset",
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

# Normalize legacy 1.0f / 0.8f EQ slider array defaults to 0.5f (0.0 dB unity)
eq_default_pattern = re.compile(
    r"(\b(?:eqLow|eqMid|eqHigh|laneEq\w*)\b[^=\n]*=\s*FloatArray\([^)]+\)\s*\{\s*)(?:1\.0f|1f|0\.8f|0\.75f)(\s*\})"
)
view_src, norm_cnt = eq_default_pattern.subn(r"\g<1>0.5f\g<2>", view_src)
if norm_cnt > 0:
    print(f"[PATCH] Normalized {norm_cnt} legacy EQ fader default(s) to 0.5f (0.0 dB unity)")

VIEW_CUMULATIVE_UI = """
    // === BEGIN SENVIA_PATCH_176_CUMULATIVE_WORKSTATION_UI ===
    private val patchMaxUiLanes = 16

    // 1. Note Duration Pill Selector State ([1/16] [1/8] [1/4] [1/2])
    private val gateOptions = intArrayOf(
        MidiStepCodec.GATE_1_16,
        MidiStepCodec.GATE_1_8,
        MidiStepCodec.GATE_1_4,
        MidiStepCodec.GATE_1_2
    )
    private val gateLabels = arrayOf("1/16", "1/8", "1/4", "1/2")
    private var selectedGateSteps: Int = MidiStepCodec.GATE_1_16
    private val durationPillRects = Array(4) { RectF() }

    // 2. Genre & 12-Chromatic-Key Preset Bar State
    private val genrePresets = arrayOf(StudioGenrePreset.DEEP_HOUSE, StudioGenrePreset.BLUES_12BAR)
    private val keyLabels = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    private var selectedGenrePreset: StudioGenrePreset = StudioGenrePreset.DEEP_HOUSE
    private var selectedKeySemitone: Int = 0 // 0 = C
    private val genrePillRects = Array(2) { RectF() }
    private val keyPillRects = Array(12) { RectF() }

    // 3. Drag-to-Extend & Calibrated Mixer State (0.5f = 0.0 dB flat, 0.35f = -30 dB FX send)
    private var dragAnchorStep: Int = -1
    private var dragActiveLane: Int = -1
    private val calibratedEqLowSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqMidSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqHighSlider = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedFxSendSlider = FloatArray(patchMaxUiLanes) { 0.35f }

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

    /**
     * Draws the Genre ([DEEP HOUSE] [12-BAR BLUES]) + 12-Key ([C]..[B]) preset bar.
     */
    fun drawGenreAndKeyPresetBar(
        canvas: Canvas,
        left: Float,
        top: Float,
        genrePillWidth: Float,
        keyPillWidth: Float,
        pillHeight: Float,
        gap: Float,
        fillPaint: Paint,
        textPaint: Paint
    ) {
        var cursorX = left
        for (i in genrePresets.indices) {
            val rect = genrePillRects[i]
            rect.set(cursorX, top, cursorX + genrePillWidth, top + pillHeight)
            val isSelected = (selectedGenrePreset == genrePresets[i])
            fillPaint.color = if (isSelected) 0xFFFFAB00.toInt() else 0xFF1E2630.toInt()
            canvas.drawRoundRect(rect, 8f, 8f, fillPaint)

            textPaint.color = if (isSelected) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
            val textY = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(genrePresets[i].label, rect.centerX(), textY, textPaint)
            cursorX += genrePillWidth + gap
        }

        cursorX += gap * 1.5f
        for (k in keyLabels.indices) {
            val rect = keyPillRects[k]
            rect.set(cursorX, top, cursorX + keyPillWidth, top + pillHeight)
            val isSelected = (selectedKeySemitone == k)
            fillPaint.color = if (isSelected) 0xFF7C4DFF.toInt() else 0xFF182028.toInt()
            canvas.drawRoundRect(rect, 6f, 6f, fillPaint)

            textPaint.color = if (isSelected) 0xFFFFFFFF.toInt() else 0xFFB0BCC8.toInt()
            val textY = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(keyLabels[k], rect.centerX(), textY, textPaint)
            cursorX += keyPillWidth + (gap * 0.75f)
        }
    }

    /**
     * Draws the [1/16] [1/8] [1/4] [1/2] note duration selector bar.
     */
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

            val isSelected = (selectedGateSteps == gateOptions[i])
            fillPaint.color = if (isSelected) 0xFF00E5FF.toInt() else 0xFF1E2630.toInt()
            canvas.drawRoundRect(rect, 8f, 8f, fillPaint)

            textPaint.color = if (isSelected) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
            val textY = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(gateLabels[i], rect.centerX(), textY, textPaint)
        }
    }

    /**
     * Renders 16-step row cells with unified horizontal span bars across 1/8, 1/4, and 1/2 ties.
     */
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

    /**
     * Handles taps on the Genre & Key preset bar, triggering `onApplyGenreKey` immediately.
     */
    fun handleGenreAndKeyTouch(
        action: Int,
        touchX: Float,
        touchY: Float,
        onApplyGenreKey: (genre: StudioGenrePreset, keySemitone: Int) -> Unit
    ): Boolean {
        if (action != MotionEvent.ACTION_DOWN) return false

        for (i in genrePillRects.indices) {
            if (genrePillRects[i].contains(touchX, touchY)) {
                selectedGenrePreset = genrePresets[i]
                onApplyGenreKey(selectedGenrePreset, selectedKeySemitone)
                invalidate()
                return true
            }
        }

        for (k in keyPillRects.indices) {
            if (keyPillRects[k].contains(touchX, touchY)) {
                selectedKeySemitone = k
                onApplyGenreKey(selectedGenrePreset, selectedKeySemitone)
                invalidate()
                return true
            }
        }
        return false
    }

    /**
     * Handles Duration Pill taps + grid tap-to-toggle + horizontal drag-to-extend (1/16..1/2).
     */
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
    // === END SENVIA_PATCH_176_CUMULATIVE_WORKSTATION_UI ===
"""

view_close = find_class_closing_brace(view_src, "EngineEarMidiWorkstationView")
if view_close < 0:
    raise SystemExit("[ERROR] Could not locate closing brace of class EngineEarMidiWorkstationView")

view_src = view_src[:view_close] + VIEW_CUMULATIVE_UI + "\n" + view_src[view_close:]
print("[PATCH] Injected Genre/Key Preset Bar, Duration Pill Bar, Span Grid, and Calibrated EQ into EngineEarMidiWorkstationView.kt")

if not dry_run:
    studio_path.write_text(studio_src, encoding="utf-8")
    view_path.write_text(view_src, encoding="utf-8")
    print("[WRITE] Cumulative patches written to disk.")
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

echo "[OK] Cumulative patch verified: $AFTER_KT / 180 .kt files (0 new files added)."