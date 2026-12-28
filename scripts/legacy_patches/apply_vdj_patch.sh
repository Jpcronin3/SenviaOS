#!/usr/bin/env bash
# SenviaOS v1.7.6 - Cumulative MIDI + VDJ + SafeArchive + Systemwide EQ + Reference Sound Matcher Patcher
# - Zero net new .kt files (strictly enforces <= 180 .kt ceiling)
# - Generates reference .wav calibration archetypes to stop "Cat" false positives
# - Out-of-tree backups in ~/.senvia_patch_backups/

set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"
DRY_RUN="${2:-}"

if [[ ! -d "$PROJECT_ROOT" ]]; then
  echo "[ERROR] Project root not found: $PROJECT_ROOT"
  echo "Usage: ./apply_cumulative_vdj_archive_spectrum_176.sh [/path/to/SenviaOS-v1.7.6] [--dry-run]"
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
echo " SenviaOS v1.7.6 Cumulative MIDI + VDJ + Archive + Spectrum Patch"
echo " Root           : $PROJECT_ROOT"
echo " Pre-patch .kt  : $BEFORE_KT / 180"
echo "================================================================"

STUDIO_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiStudio.kt" \
  -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

VIEW_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarMidiWorkstationView.kt" \
  -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

VDJ_KT=$(find "$PROJECT_ROOT" -type f -name "EngineEarVdjStudio.kt" \
  -not -path "*/build/*" -not -path "*/.gradle/*" | head -n 1 || true)

if [[ -z "$STUDIO_KT" || -z "$VIEW_KT" ]]; then
  echo "[ERROR] Missing required target file(s):"
  echo "  EngineEarMidiStudio.kt          -> ${STUDIO_KT:-NOT FOUND}"
  echo "  EngineEarMidiWorkstationView.kt -> ${VIEW_KT:-NOT FOUND}"
  exit 1
fi

echo "[FOUND] Studio Engine  : $STUDIO_KT"
echo "[FOUND] Workstation UI : $VIEW_KT"
if [[ -n "$VDJ_KT" ]]; then
  echo "[FOUND] VDJ Module     : $VDJ_KT (patching in-place, 0 new .kt files)"
else
  echo "[INFO]  No separate EngineEarVdjStudio.kt -> embedding EngineEarVdjCore inside EngineEarMidiStudio.kt (0 new .kt files)"
fi

BACKUP_DIR="$HOME/.senvia_patch_backups/cumulative_vdj_$(date +%Y%m%d_%H%M%S)"
if [[ "$DRY_RUN" != "--dry-run" ]]; then
  mkdir -p "$BACKUP_DIR"
  cp -p "$STUDIO_KT" "$BACKUP_DIR/EngineEarMidiStudio.kt.bak"
  cp -p "$VIEW_KT" "$BACKUP_DIR/EngineEarMidiWorkstationView.kt.bak"
  if [[ -n "$VDJ_KT" ]]; then
    cp -p "$VDJ_KT" "$BACKUP_DIR/EngineEarVdjStudio.kt.bak"
  fi
  echo "[BACKUP] Out-of-tree backups saved -> $BACKUP_DIR"
fi

# ---------------------------------------------------------------------------
# 1. Inject Cumulative Kotlin Subsystems (0 new .kt files)
# ---------------------------------------------------------------------------
python3 - "$STUDIO_KT" "$VIEW_KT" "${VDJ_KT:-NONE}" "$DRY_RUN" << 'PYEOF'
import re
import sys
from pathlib import Path

studio_path = Path(sys.argv[1])
view_path = Path(sys.argv[2])
vdj_arg = sys.argv[3]
dry_run = (sys.argv[4] == "--dry-run")
has_separate_vdj = (vdj_arg != "NONE")


def strip_prior_patch_blocks(src: str) -> str:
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
# A. EngineEarMidiStudio.kt Cumulative Patch
# ===========================================================================
studio_src = strip_prior_patch_blocks(studio_path.read_text(encoding="utf-8"))
studio_src = ensure_imports(
    studio_src,
    [
        "java.io.File",
        "java.io.FileInputStream",
        "java.io.FileOutputStream",
        "java.nio.ByteBuffer",
        "java.nio.ByteOrder",
        "java.text.SimpleDateFormat",
        "java.util.Date",
        "java.util.Locale",
        "java.util.concurrent.atomic.AtomicInteger",
        "android.media.audiofx.Visualizer",
        "android.opengl.GLES30",
        "kotlin.math.abs",
        "kotlin.math.cos",
        "kotlin.math.log10",
        "kotlin.math.max",
        "kotlin.math.min",
        "kotlin.math.pow",
        "kotlin.math.sin",
        "kotlin.math.sqrt",
    ],
)

VDJ_CORE_KOTLIN = """
/**
 * OpenGL ES 3.0 Beat-Reactive Dual-Deck VDJ Shader Mixer driven by 16-band spectrum.
 * Supports external SurfaceTexture video frames (YouTube/MediaCodec/Local) + Luma Key,
 * Kick Strobe, and High-Hat RGB Chromatic Split without adding extra .kt files.
 */
object EngineEarVdjCore {
    const val VERTEX_SHADER_ES3 = \"\"\"#version 300 es
        layout(location = 0) in vec4 aPosition;
        layout(location = 1) in vec2 aTexCoord;
        out vec2 vUv;
        void main() {
            gl_Position = aPosition;
            vUv = aTexCoord;
        }
    \"\"\"

    const val FRAGMENT_SHADER_BEAT_VDJ_ES3 = \"\"\"#version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision mediump float;
        in vec2 vUv;
        out vec4 fragColor;

        uniform samplerExternalOES uDeckATex;
        uniform samplerExternalOES uDeckBTex;
        uniform float uCrossfader;   // 0.0 = Deck A, 1.0 = Deck B
        uniform float uLumaThreshold;// Base luma key floor (0.0..1.0)
        uniform float uSubKick;      // Spectrum bands[0..1] (25..75 Hz)
        uniform float uSnareMid;     // Spectrum bands[5..8] (300..1800 Hz)
        uniform float uHatAir;       // Spectrum bands[12..15] (6.2..20 kHz)
        uniform float uStrobeGate;   // 1.0 when subKick crosses transient threshold

        void main() {
            // Beat-reactive RGB chromatic aberration driven by high-hat & snare transients
            float splitOffset = (0.002 + 0.018 * uHatAir + 0.008 * uSnareMid);
            vec2 shift = vec2(splitOffset, 0.0);

            vec4 colA = vec4(
                texture(uDeckATex, clamp(vUv + shift, 0.0, 1.0)).r,
                texture(uDeckATex, vUv).g,
                texture(uDeckATex, clamp(vUv - shift, 0.0, 1.0)).b,
                1.0
            );
            vec4 colB = vec4(
                texture(uDeckBTex, clamp(vUv - shift, 0.0, 1.0)).r,
                texture(uDeckBTex, vUv).g,
                texture(uDeckBTex, clamp(vUv + shift, 0.0, 1.0)).b,
                1.0
            );

            // Beat-modulated Luma Key overlay from Deck B onto Deck A
            float lumaB = dot(colB.rgb, vec3(0.299, 0.587, 0.114));
            float dynKey = clamp(uLumaThreshold - 0.25 * uSubKick, 0.05, 0.92);
            float keyMask = smoothstep(dynKey, dynKey + 0.14, lumaB);

            vec3 mixed = mix(colA.rgb, colB.rgb, clamp(uCrossfader + keyMask * 0.45, 0.0, 1.0));

            // Controlled kick-transient strobe pulse (capped at +35% luminance for visual comfort)
            float strobeFlash = uStrobeGate * smoothstep(0.74, 0.98, uSubKick) * 0.35;
            fragColor = vec4(clamp(mixed + vec3(strobeFlash), 0.0, 1.0), 1.0);
        }
    \"\"\"

    data class BeatShaderUniforms(
        val subKick: Float,
        val snareMid: Float,
        val hatAir: Float,
        val strobeGate: Float
    )

    @JvmStatic
    fun computeUniformsFrom16Bands(bandNorm: FloatArray, strobeEnabled: Boolean = true): BeatShaderUniforms {
        if (bandNorm.size < 16) return BeatShaderUniforms(0f, 0f, 0f, 0f)
        val sub = ((bandNorm[0] + bandNorm[1]) * 0.5f).coerceIn(0f, 1f)
        val mid = ((bandNorm[5] + bandNorm[6] + bandNorm[7] + bandNorm[8]) * 0.25f).coerceIn(0f, 1f)
        val air = ((bandNorm[12] + bandNorm[13] + bandNorm[14] + bandNorm[15]) * 0.25f).coerceIn(0f, 1f)
        val gate = if (strobeEnabled && sub > 0.76f) 1.0f else 0.0f
        return BeatShaderUniforms(sub, mid, air, gate)
    }

    @JvmStatic
    fun compileProgramEs3(vertSrc: String = VERTEX_SHADER_ES3, fragSrc: String = FRAGMENT_SHADER_BEAT_VDJ_ES3): Int {
        val vs = loadShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        if (vs == 0) return 0
        val fs = loadShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        if (fs == 0) { GLES30.glDeleteShader(vs); return 0 }

        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linkStatus, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            GLES30.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun loadShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) return 0
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}
"""

STUDIO_CUMULATIVE_TOPLEVEL = f"""
// === BEGIN SENVIA_PATCH_176_CUMULATIVE_TOPLEVEL ===
enum class StudioGenrePreset(val code: Int, val label: String) {{
    DEEP_HOUSE(0, "DEEP HOUSE"),
    BLUES_12BAR(1, "12-BAR BLUES");

    companion object {{
        @JvmStatic
        fun fromCode(code: Int): StudioGenrePreset =
            if (code == 1) BLUES_12BAR else DEEP_HOUSE
    }}
}}

/**
 * Atomic non-overwriting file manager for EngineEar recordings, MIDI exports, and stem bounces.
 * Guarantees existing takes are never truncated when pressing Record repeatedly.
 */
object EngineEarSafeArchive {{
    private val sessionSeq = AtomicInteger(1)

    @JvmStatic
    fun resolveDir(baseDir: File, category: String = "recordings"): File {{
        val dir = File(baseDir, "EngineEar/$category")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }}

    @JvmStatic
    fun nextUniqueTargetFile(
        baseDir: File,
        category: String = "recordings",
        prefix: String = "rec",
        extension: String = "wav"
    ): File {{
        val dir = resolveDir(baseDir, category)
        val ext = extension.trimStart('.')
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val seq = sessionSeq.getAndIncrement()
        var candidate = File(dir, String.format(Locale.US, "%s_%s_%04d.%s", prefix, stamp, seq, ext))
        var bump = 1
        while (candidate.exists() || File(dir, "${{candidate.name}}.part").exists()) {{
            candidate = File(dir, String.format(Locale.US, "%s_%s_%04d_%d.%s", prefix, stamp, seq, bump++, ext))
        }}
        return candidate
    }}

    @JvmStatic
    fun openStagingPartFile(finalTarget: File): File {{
        finalTarget.parentFile?.let {{ if (!it.exists()) it.mkdirs() }}
        return File(finalTarget.parentFile, "${{finalTarget.name}}.part")
    }}

    @JvmStatic
    fun commitStagingRecording(
        baseDir: File,
        stagingPart: File,
        finalTarget: File,
        durationMs: Long,
        sampleRate: Int = 44100
    ): File {{
        var safeDest = finalTarget
        if (safeDest.exists()) {{
            safeDest = nextUniqueTargetFile(baseDir, safeDest.parentFile?.name ?: "recordings", "rec_rescued", safeDest.extension)
        }}
        val committed = if (stagingPart.renameTo(safeDest)) safeDest else stagingPart
        try {{
            val manifest = File(resolveDir(baseDir, "meta"), "engine_ear_manifest.jsonl")
            FileOutputStream(manifest, true).use {{ fos ->
                val entry = "{{\\"ts\\":${{System.currentTimeMillis()}},\\"file\\":\\"${{committed.name}}\\"," +
                    "\\"bytes\\":${{committed.length()}},\\"duration_ms\\":$durationMs,\\"sr\\":$sampleRate}}\\n"
                fos.write(entry.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }}
        }} catch (_: Throwable) {{}}
        return committed
    }}

    /** Writes mono or stereo 16-bit PCM safely without ever overwriting an older recording. */
    @JvmStatic
    fun savePcm16WavAtomically(
        baseDir: File,
        pcm16Interleaved: ShortArray,
        channels: Int = 2,
        sampleRate: Int = 44100,
        prefix: String = "rec"
    ): File {{
        val target = nextUniqueTargetFile(baseDir, "recordings", prefix, "wav")
        val part = openStagingPartFile(target)
        val dataBytes = pcm16Interleaved.size * 2
        val byteRate = sampleRate * channels * 2
        val blockAlign = (channels * 2).toShort()

        FileOutputStream(part, false).use {{ fos ->
            val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
            hdr.putInt(36 + dataBytes)
            hdr.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            hdr.putInt(16)
            hdr.putShort(1) // PCM
            hdr.putShort(channels.toShort())
            hdr.putInt(sampleRate)
            hdr.putInt(byteRate)
            hdr.putShort(blockAlign)
            hdr.putShort(16)
            hdr.put("data".toByteArray(Charsets.US_ASCII))
            hdr.putInt(dataBytes)
            fos.write(hdr.array())

            val pcmBuf = ByteBuffer.allocate(min(8192, dataBytes)).order(ByteOrder.LITTLE_ENDIAN)
            var idx = 0
            while (idx < pcm16Interleaved.size) {{
                pcmBuf.clear()
                val chunkShorts = min(pcmBuf.capacity() / 2, pcm16Interleaved.size - idx)
                for (s in 0 until chunkShorts) {{
                    pcmBuf.putShort(pcm16Interleaved[idx + s])
                }}
                fos.write(pcmBuf.array(), 0, chunkShorts * 2)
                idx += chunkShorts
            }}
            fos.fd.sync()
        }}
        val durMs = ((pcm16Interleaved.size / max(1, channels)) * 1000L) / max(1, sampleRate)
        return commitStagingRecording(baseDir, part, target, durMs, sampleRate)
    }}
}}

/**
 * 16-Band Log-Spaced Systemwide + Internal EQ Analyzer (25 Hz .. 20 kHz).
 * Supports Android Session 0 (systemwide mix) and direct PCM / AudioPlaybackCapture blocks.
 */
class SystemWideSpectrumBridge(private val sampleRate: Int = 44100) {{
    val bandDb = FloatArray(16) {{ -90f }}
    val bandNorm = FloatArray(16) {{ 0f }}

    @Volatile
    var isSystemSessionZeroActive: Boolean = false
        private set

    private var globalVisualizer: Visualizer? = null
    private val bandEdgesHz = floatArrayOf(
        25f, 45f, 75f, 120f, 190f, 300f, 470f, 730f,
        1150f, 1800f, 2800f, 4200f, 6200f, 9000f, 12800f, 16500f, 20000f
    )

    fun setSystemWideEnabled(enable: Boolean): Boolean {{
        if (!enable) {{
            stopSystemWideCapture()
            return false
        }}
        if (isSystemSessionZeroActive) return true
        return try {{
            val range = Visualizer.getCaptureSizeRange()
            val capSize = min(1024, range[1]).coerceAtLeast(range[0])
            val viz = Visualizer(0) // Global output mix session 0
            viz.captureSize = capSize
            viz.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {{
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {{}}
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {{
                        if (fft != null && fft.size >= 32) {{
                            val srHz = if (samplingRate > 100000) samplingRate / 1000 else sampleRate
                            ingestVisualizerFftBytes(fft, srHz)
                        }}
                    }}
                }},
                Visualizer.getMaxCaptureRate() / 2,
                false,
                true
            )
            viz.enabled = true
            globalVisualizer = viz
            isSystemSessionZeroActive = true
            true
        }} catch (_: Throwable) {{
            isSystemSessionZeroActive = false
            false
        }}
    }}

    fun stopSystemWideCapture() {{
        try {{
            globalVisualizer?.enabled = false
            globalVisualizer?.release()
        }} catch (_: Throwable) {{}}
        globalVisualizer = null
        isSystemSessionZeroActive = false
    }}

    fun ingestVisualizerFftBytes(fft: ByteArray, srHz: Int = sampleRate) {{
        val nBins = fft.size / 2
        if (nBins <= 2) return
        val binHz = (srHz * 0.5f) / nBins.toFloat()

        for (b in 0 until 16) {{
            val lo = max(1, (bandEdgesHz[b] / binHz).toInt())
            val hi = min(nBins - 1, max(lo, (bandEdgesHz[b + 1] / binHz).toInt()))
            var sumSq = 0f
            var cnt = 0
            for (k in lo..hi) {{
                val re = fft[2 * k].toFloat() / 128f
                val im = fft[2 * k + 1].toFloat() / 128f
                sumSq += (re * re + im * im)
                cnt++
            }}
            val rms = if (cnt > 0) sqrt(sumSq / cnt) else 0f
            pushBandMagnitude(b, rms)
        }}
    }}

    /** Allocation-free 16-band Goertzel analyzer for internal synth, mic, or AudioPlaybackCapture PCM. */
    fun ingestPcmBlock(pcmMono: FloatArray, frameCount: Int = pcmMono.size) {{
        val n = min(frameCount, pcmMono.size)
        if (n <= 16) return
        val invN = 2.0f / n.toFloat()

        for (b in 0 until 16) {{
            val centerHz = sqrt(bandEdgesHz[b] * bandEdgesHz[b + 1])
            val w = (2.0 * Math.PI * centerHz / sampleRate.toDouble()).toFloat()
            val coeff = 2.0f * cos(w)
            var s1 = 0f
            var s2 = 0f
            for (i in 0 until n) {{
                val s0 = pcmMono[i] + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }}
            val power = max(0f, s1 * s1 + s2 * s2 - coeff * s1 * s2)
            pushBandMagnitude(b, sqrt(power) * invN)
        }}
    }}

    private fun pushBandMagnitude(band: Int, mag: Float) {{
        val rawDb = if (mag <= 1e-5f) -90f else (20.0 * log10(mag.toDouble())).toFloat()
        val prev = bandDb[band]
        val alpha = if (rawDb > prev) 0.45f else 0.14f
        bandDb[band] = (prev + alpha * (rawDb - prev)).coerceIn(-90f, 6f)
        bandNorm[band] = ((bandDb[band] + 72f) / 72f).coerceIn(0f, 1f)
    }}
}}

/**
 * Reference-sample sound matcher with anti-false-positive Cat Meow veto gates.
 * Supports enrolling real 16-bit PCM WAV reference files from `EngineEar/reference_samples/`.
 */
class ReferenceSoundMatcher(private val sampleRate: Int = 44100) {{

    data class SoundArchetype(
        val id: String,
        val label: String,
        val template16: FloatArray,
        val minCosineSim: Float,
        val maxLowChestRatio: Float,   // Vetoes Cat when human chest/bass energy (<190Hz) is present
        val minTonalProminence: Float, // Peak-to-mean ratio to reject broadband hiss/rustle
        val minConsecutiveFrames: Int,
        val isNegativeVetoClass: Boolean = false
    )

    data class MatchVerdict(
        val matchedId: String?,
        val matchedLabel: String,
        val similarity: Float
    )

    private val archetypes = ArrayList<SoundArchetype>(8)
    private val frameStreaks = HashMap<String, Int>()
    private val scratchVec = FloatArray(16)

    init {{
        resetToCalibratedDefaults()
    }}

    private fun l2Normalize(src: FloatArray): FloatArray {{
        var s = 0f
        for (v in src) s += v * v
        val inv = if (s > 1e-8f) 1.0f / sqrt(s) else 1.0f
        return FloatArray(16) {{ i -> if (i < src.size) src[i] * inv else 0f }}
    }}

    fun resetToCalibratedDefaults() {{
        archetypes.clear()
        frameStreaks.clear()

        // 1. Calibrated Cat Meow: Strong F0 (500..950Hz, bands 7..8) + 2F0/3F0 harmonics (bands 9..10),
        //    near-zero <190Hz chest energy, 4-frame persistence (~180ms+)
        archetypes.add(
            SoundArchetype(
                id = "cat_meow",
                label = "Cat Meow",
                template16 = l2Normalize(floatArrayOf(
                    0.00f, 0.00f, 0.01f, 0.02f, 0.04f, 0.12f, 0.38f, 0.88f,
                    0.96f, 0.66f, 0.42f, 0.18f, 0.06f, 0.02f, 0.01f, 0.00f
                )),
                minCosineSim = 0.88f,
                maxLowChestRatio = 0.14f,
                minTonalProminence = 2.35f,
                minConsecutiveFrames = 4
            )
        )

        // 2. Negative Veto Archetype: Human Speech Vowel ('ah'/'eh' F0=110..220Hz + F1/F2 formants)
        //    Prevents human voice or singing from ever triggering Cat Meow
        archetypes.add(
            SoundArchetype(
                id = "human_speech_veto",
                label = "Speech / Vocal",
                template16 = l2Normalize(floatArrayOf(
                    0.04f, 0.18f, 0.52f, 0.78f, 0.65f, 0.58f, 0.72f, 0.64f,
                    0.48f, 0.34f, 0.22f, 0.12f, 0.05f, 0.02f, 0.01f, 0.00f
                )),
                minCosineSim = 0.80f,
                maxLowChestRatio = 1.00f,
                minTonalProminence = 1.45f,
                minConsecutiveFrames = 2,
                isNegativeVetoClass = true
            )
        )

        // 3. Dog Bark (Low-mid punch 180..900 Hz, rapid burst)
        archetypes.add(
            SoundArchetype(
                id = "dog_bark",
                label = "Dog Bark",
                template16 = l2Normalize(floatArrayOf(
                    0.02f, 0.10f, 0.32f, 0.68f, 0.92f, 0.86f, 0.64f, 0.38f,
                    0.20f, 0.10f, 0.04f, 0.02f, 0.01f, 0.00f, 0.00f, 0.00f
                )),
                minCosineSim = 0.86f,
                maxLowChestRatio = 0.55f,
                minTonalProminence = 1.90f,
                minConsecutiveFrames = 2
            )
        )

        // 4. Kick / Sub Bass Pulse
        archetypes.add(
            SoundArchetype(
                id = "sub_kick",
                label = "Sub / Kick",
                template16 = l2Normalize(floatArrayOf(
                    0.82f, 0.96f, 0.74f, 0.35f, 0.12f, 0.04f, 0.02f, 0.01f,
                    0.00f, 0.00f, 0.00f, 0.00f, 0.00f, 0.00f, 0.00f, 0.00f
                )),
                minCosineSim = 0.86f,
                maxLowChestRatio = 1.00f,
                minTonalProminence = 2.40f,
                minConsecutiveFrames = 1
            )
        )
    }}

    /**
     * Enrolls a real 16-bit PCM WAV sample file from disk by averaging its active 16-band spectrum,
     * allowing custom field recordings to replace or refine default reference templates.
     */
    fun enrollReferenceWavSample(
        id: String,
        label: String,
        wavFile: File,
        minCosineSim: Float = 0.88f,
        maxLowChestRatio: Float = if (id == "cat_meow") 0.14f else 0.85f,
        minTonalProminence: Float = 2.20f,
        minConsecutiveFrames: Int = 3
    ): Boolean {{
        if (!wavFile.exists() || wavFile.length() <= 128L) return false
        return try {{
            val bytes = FileInputStream(wavFile).use {{ it.readBytes() }}
            if (bytes.size <= 44) return false
            val pcmCount = (bytes.size - 44) / 2
            val bb = ByteBuffer.wrap(bytes, 44, pcmCount * 2).order(ByteOrder.LITTLE_ENDIAN)
            val analyzer = SystemWideSpectrumBridge(sampleRate)
            val accum = FloatArray(16)
            val block = FloatArray(1024)
            var activeBlocks = 0
            var idx = 0
            while (idx + 1024 <= pcmCount) {{
                var rms = 0f
                for (i in 0 until 1024) {{
                    val s = bb.getShort((idx + i) * 2) / 32768f
                    block[i] = s
                    rms += s * s
                }}
                rms = sqrt(rms / 1024f)
                if (rms > 0.015f) {{
                    analyzer.ingestPcmBlock(block, 1024)
                    for (b in 0 until 16) accum[b] += analyzer.bandNorm[b]
                    activeBlocks++
                }}
                idx += 512
            }}
            if (activeBlocks == 0) return false
            val normTemplate = l2Normalize(accum)
            archetypes.removeAll {{ it.id == id }}
            archetypes.add(
                SoundArchetype(
                    id = id,
                    label = label,
                    template16 = normTemplate,
                    minCosineSim = minCosineSim,
                    maxLowChestRatio = maxLowChestRatio,
                    minTonalProminence = minTonalProminence,
                    minConsecutiveFrames = minConsecutiveFrames
                )
            )
            true
        }} catch (_: Throwable) {{
            false
        }}
    }}

    /** Evaluates current 16-band spectrum frame with anti-false-positive harmonic & chest-energy vetoes. */
    fun evaluateSpectrum16(bandNorm: FloatArray): MatchVerdict {{
        if (bandNorm.size < 16) return MatchVerdict(null, "Idle", 0f)

        var totalEnergy = 0f
        var lowChestEnergy = 0f
        var peakBand = 0f
        var sumSq = 0f

        for (b in 0 until 16) {{
            val v = max(0f, bandNorm[b])
            scratchVec[b] = v
            totalEnergy += v
            if (b <= 3) lowChestEnergy += v
            if (v > peakBand) peakBand = v
            sumSq += v * v
        }}

        // Silence floor gate
        if (totalEnergy < 0.85f || peakBand < 0.18f || sumSq <= 1e-6f) {{
            frameStreaks.clear()
            return MatchVerdict(null, "Quiet", 0f)
        }}

        val invNorm = 1.0f / sqrt(sumSq)
        for (b in 0 until 16) scratchVec[b] *= invNorm

        val meanBand = totalEnergy / 16f
        val tonalProminence = if (meanBand > 1e-5f) peakBand / meanBand else 0f
        val lowChestRatio = lowChestEnergy / totalEnergy

        // Check negative speech/vocal veto first so conversational vowels never accumulate Cat streaks
        for (arch in archetypes) {{
            if (arch.isNegativeVetoClass) {{
                var dot = 0f
                for (b in 0 until 16) dot += scratchVec[b] * arch.template16[b]
                if (dot >= arch.minCosineSim && lowChestRatio > 0.16f) {{
                    frameStreaks["cat_meow"] = 0
                }}
            }}
        }}

        var bestConfirmed: SoundArchetype? = null
        var bestSim = 0f

        for (arch in archetypes) {{
            if (arch.isNegativeVetoClass) continue
            var dot = 0f
            for (b in 0 until 16) dot += scratchVec[b] * arch.template16[b]

            val passesGates = (dot >= arch.minCosineSim) &&
                (lowChestRatio <= arch.maxLowChestRatio) &&
                (tonalProminence >= arch.minTonalProminence)

            val streak = if (passesGates) (frameStreaks[arch.id] ?: 0) + 1 else 0
            frameStreaks[arch.id] = streak

            if (passesGates && streak >= arch.minConsecutiveFrames && dot > bestSim) {{
                bestSim = dot
                bestConfirmed = arch
            }}
        }}

        return if (bestConfirmed != null) {{
            MatchVerdict(bestConfirmed.id, bestConfirmed.label, bestSim)
        }} else {{
            MatchVerdict(null, "---", 0f)
        }}
    }}
}}

object MidiStepCodec {{
    const val GATE_1_16 = 1
    const val GATE_1_8  = 2
    const val GATE_1_4  = 4
    const val GATE_1_2  = 8

    private const val MASK_7BIT = 0x7F
    private const val MASK_4BIT = 0x0F
    private const val BIT_TIE   = 1 shl 18

    @JvmStatic
    fun pack(pitch: Int, velocity: Int, gateSteps: Int, isTieContinuation: Boolean = false): Int {{
        val p = pitch and MASK_7BIT
        val v = velocity and MASK_7BIT
        val g = gateSteps.coerceIn(1, 15) and MASK_4BIT
        val tie = if (isTieContinuation) BIT_TIE else 0
        return p or (v shl 7) or (g shl 14) or tie
    }}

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
    fun writeNoteSpan(laneGrid: IntArray, startStep: Int, pitch: Int, velocity: Int, gateSteps: Int) {{
        if (laneGrid.isEmpty()) return
        val totalSteps = laneGrid.size
        val idx0 = ((startStep % totalSteps) + totalSteps) % totalSteps

        val prevGate = unpackGateSteps(laneGrid[idx0])
        for (offset in 1 until prevGate) {{
            val clearIdx = (idx0 + offset) % totalSteps
            if (isTieContinuation(laneGrid[clearIdx])) laneGrid[clearIdx] = 0
        }}

        if (velocity <= 0) {{
            laneGrid[idx0] = 0
            return
        }}

        val clampedGate = gateSteps.coerceIn(1, 8)
        laneGrid[idx0] = pack(pitch, velocity, clampedGate, isTieContinuation = false)
        for (offset in 1 until clampedGate) {{
            val tieIdx = (idx0 + offset) % totalSteps
            laneGrid[tieIdx] = pack(pitch, velocity, 1, isTieContinuation = true)
        }}
    }}
}}

object EngineEarEqTaper {{
    const val MAX_EQ_DB = 12.0f

    @JvmStatic
    fun sliderToEqDb(u: Float, maxDb: Float = MAX_EQ_DB): Float =
        (u.coerceIn(0.0f, 1.0f) - 0.5f) * 2.0f * maxDb

    @JvmStatic
    fun eqDbToSlider(db: Float, maxDb: Float = MAX_EQ_DB): Float =
        ((db / (2.0f * maxDb)) + 0.5f).coerceIn(0.0f, 1.0f)

    @JvmStatic
    fun sliderToFxSend(u: Float, maxSendLinear: Float = 0.707f): Float {{
        val c = u.coerceIn(0.0f, 1.0f)
        return if (c < 0.01f) 0.0f else c * c * c * maxSendLinear
    }}
}}

class LaneThreeBandEq(private val sampleRate: Float = 44100f) {{
    private val coeffs = FloatArray(15)
    private val zState = FloatArray(6)

    init {{ updateFromSliders(0.5f, 0.5f, 0.5f) }}

    fun updateFromSliders(lowSlider: Float, midSlider: Float, highSlider: Float) {{
        computeLowShelf(0, 110f, EngineEarEqTaper.sliderToEqDb(lowSlider))
        computePeaking(5, 1100f, 1.0f, EngineEarEqTaper.sliderToEqDb(midSlider))
        computeHighShelf(10, 6500f, EngineEarEqTaper.sliderToEqDb(highSlider))
    }}

    private fun setBypass(offset: Int) {{
        coeffs[offset] = 1.0f; coeffs[offset + 1] = 0.0f; coeffs[offset + 2] = 0.0f
        coeffs[offset + 3] = 0.0f; coeffs[offset + 4] = 0.0f
    }}

    private fun computePeaking(offset: Int, freq: Float, q: Float, dbGain: Float) {{
        if (abs(dbGain) < 0.05f) {{ setBypass(offset); return }}
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0f * q)
        val invA0 = 1.0f / (1.0f + alpha / a)
        coeffs[offset] = (1.0f + alpha * a) * invA0
        coeffs[offset + 1] = (-2.0f * cosW0) * invA0
        coeffs[offset + 2] = (1.0f - alpha * a) * invA0
        coeffs[offset + 3] = (-2.0f * cosW0) * invA0
        coeffs[offset + 4] = (1.0f - alpha / a) * invA0
    }}

    private fun computeLowShelf(offset: Int, freq: Float, dbGain: Float) {{
        if (abs(dbGain) < 0.05f) {{ setBypass(offset); return }}
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))
        val ap1 = a + 1.0f; val am1 = a - 1.0f
        val invA0 = 1.0f / (ap1 + am1 * cosW0 + twoSqrtAAlpha)
        coeffs[offset] = (a * (ap1 - am1 * cosW0 + twoSqrtAAlpha)) * invA0
        coeffs[offset + 1] = (2.0f * a * (am1 - ap1 * cosW0)) * invA0
        coeffs[offset + 2] = (a * (ap1 - am1 * cosW0 - twoSqrtAAlpha)) * invA0
        coeffs[offset + 3] = (-2.0f * (am1 + ap1 * cosW0)) * invA0
        coeffs[offset + 4] = (ap1 + am1 * cosW0 - twoSqrtAAlpha) * invA0
    }}

    private fun computeHighShelf(offset: Int, freq: Float, dbGain: Float) {{
        if (abs(dbGain) < 0.05f) {{ setBypass(offset); return }}
        val a = 10.0.pow(dbGain / 40.0).toFloat()
        val w0 = (2.0 * Math.PI * freq / sampleRate).toFloat()
        val cosW0 = cos(w0)
        val twoSqrtAAlpha = 2.0f * sqrt(a) * (sin(w0) * 0.5f * sqrt(2.0f))
        val ap1 = a + 1.0f; val am1 = a - 1.0f
        val invA0 = 1.0f / (ap1 - am1 * cosW0 + twoSqrtAAlpha)
        coeffs[offset] = (a * (ap1 + am1 * cosW0 + twoSqrtAAlpha)) * invA0
        coeffs[offset + 1] = (-2.0f * a * (am1 + ap1 * cosW0)) * invA0
        coeffs[offset + 2] = (a * (ap1 + am1 * cosW0 - twoSqrtAAlpha)) * invA0
        coeffs[offset + 3] = (2.0f * (am1 - ap1 * cosW0)) * invA0
        coeffs[offset + 4] = (ap1 - am1 * cosW0 - twoSqrtAAlpha) * invA0
    }}

    fun processInPlace(buffer: FloatArray, frameCount: Int = buffer.size) {{
        for (band in 0..2) {{
            val cOff = band * 5
            val b0 = coeffs[cOff]; val b1 = coeffs[cOff + 1]; val b2 = coeffs[cOff + 2]
            val a1 = coeffs[cOff + 3]; val a2 = coeffs[cOff + 4]
            if (b0 == 1.0f && b1 == 0.0f && a1 == 0.0f) continue
            val sOff = band * 2
            var z1 = zState[sOff]; var z2 = zState[sOff + 1]
            for (i in 0 until frameCount) {{
                val x = buffer[i]
                val y = b0 * x + z1
                z1 = b1 * x - a1 * y + z2
                z2 = b2 * x - a2 * y
                buffer[i] = y
            }}
            zState[sOff] = z1; zState[sOff + 1] = z2
        }}
    }}
}}

object BluesProgressionGenerator {{
    private val QUICK_CHANGE_12BAR = intArrayOf(0, 5, 0, 0, 5, 5, 0, 0, 7, 5, 0, 7)
    private const val STEPS_PER_BAR = 16

    @JvmStatic
    fun packArticulation(bendCents: Int, vibratoCents: Int): Int =
        (bendCents.coerceIn(-1200, 1200) and 0xFFFF) or ((vibratoCents.coerceIn(0, 400) and 0xFFFF) shl 16)

    @JvmStatic
    fun unpackBendCents(articulation: Int): Int = (articulation shl 16) shr 16

    @JvmStatic
    fun unpackVibratoCents(articulation: Int): Int = (articulation ushr 16) and 0xFFFF

    @JvmStatic
    fun voiceLeadShell(pc0: Int, pc1: Int, pc2: Int, hasPrev: Boolean, prev: IntArray, out: IntArray) {{
        val pcs = intArrayOf(pc0, pc1, pc2)
        if (!hasPrev) {{
            out[0] = 60 + pc0; out[1] = 60 + pc1
            out[2] = if (60 + pc2 < 64) 72 + pc2 else 60 + pc2
            sort3(out); return
        }}
        var used = 0
        for (v in 0..2) {{
            var bestPitch = prev[v]; var bestIdx = 0; var bestDist = 999
            for (pIdx in 0..2) {{
                if ((used and (1 shl pIdx)) != 0) continue
                for (oct in 3..5) {{
                    val cand = oct * 12 + pcs[pIdx]
                    if (cand in 53..76 && abs(cand - prev[v]) < bestDist) {{
                        bestDist = abs(cand - prev[v]); bestPitch = cand; bestIdx = pIdx
                    }}
                }}
            }}
            out[v] = bestPitch; used = used or (1 shl bestIdx)
        }}
        sort3(out)
    }}

    private fun sort3(a: IntArray) {{
        if (a[0] > a[1]) {{ val t = a[0]; a[0] = a[1]; a[1] = t }}
        if (a[1] > a[2]) {{ val t = a[1]; a[1] = a[2]; a[2] = t }}
        if (a[0] > a[1]) {{ val t = a[0]; a[0] = a[1]; a[1] = t }}
    }}

    @JvmStatic
    fun populateBluesArrangement(
        rootMidi: Int, totalBars: Int,
        bassGrid: IntArray, compGrid0: IntArray, compGrid1: IntArray, compGrid2: IntArray,
        leadGrid: IntArray, leadArtGrid: IntArray? = null
    ) {{
        val maxSteps = minOf(totalBars * STEPS_PER_BAR, bassGrid.size, compGrid0.size, compGrid1.size, compGrid2.size, leadGrid.size)
        val bars = maxSteps / STEPS_PER_BAR
        if (bars <= 0) return
        bassGrid.fill(0, 0, maxSteps); compGrid0.fill(0, 0, maxSteps)
        compGrid1.fill(0, 0, maxSteps); compGrid2.fill(0, 0, maxSteps); leadGrid.fill(0, 0, maxSteps)
        if (leadArtGrid != null && leadArtGrid.size >= maxSteps) leadArtGrid.fill(0, 0, maxSteps)

        val prev = IntArray(3); val curr = IntArray(3); var hasPrev = false
        val box = rootMidi + 24
        for (bar in 0 until bars) {{
            val cb = bar % 12; val s0 = bar * STEPS_PER_BAR; val cRoot = rootMidi + QUICK_CHANGE_12BAR[cb]
            val bRoot = (cRoot - 12).coerceIn(28, 60)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 0,  bRoot,      98, MidiStepCodec.GATE_1_2)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 8,  bRoot + 7,  90, MidiStepCodec.GATE_1_4)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 12, bRoot + 10, 92, MidiStepCodec.GATE_1_4)

            voiceLeadShell((cRoot + 4) % 12, (cRoot + 10) % 12, (cRoot + 14) % 12, hasPrev, prev, curr)
            prev[0] = curr[0]; prev[1] = curr[1]; prev[2] = curr[2]; hasPrev = true
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 0, curr, 82, MidiStepCodec.GATE_1_4)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 6, curr, 75, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 8, curr, 78, MidiStepCodec.GATE_1_2)

            when {{
                cb == 8 || cb == 11 -> {{
                    writeLead(leadGrid, leadArtGrid, s0 + 0, box + 7, 108, MidiStepCodec.GATE_1_4, 200, 28)
                    writeLead(leadGrid, leadArtGrid, s0 + 4, box + 4, 100, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 6, box + 2, 98,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 8, box,     106, MidiStepCodec.GATE_1_2, 0, 36)
                }}
                cb == 1 || cb == 4 -> {{
                    writeLead(leadGrid, leadArtGrid, s0 + 2,  box - 3, 94,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 4,  box,     100, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 6,  box + 3, 106, MidiStepCodec.GATE_1_4, 45, 24)
                    writeLead(leadGrid, leadArtGrid, s0 + 10, box + 2, 96,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 12, box,     102, MidiStepCodec.GATE_1_4, 0, 30)
                }}
                cb % 2 == 0 -> {{
                    writeLead(leadGrid, leadArtGrid, s0 + 2,  box - 3, 94,  MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 4,  box,     100, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 6,  box + 2, 105, MidiStepCodec.GATE_1_4, 100, 18)
                    writeLead(leadGrid, leadArtGrid, s0 + 10, box + 3, 108, MidiStepCodec.GATE_1_8, 50, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 12, box,     104, MidiStepCodec.GATE_1_4, 0, 34)
                }}
                else -> {{
                    writeLead(leadGrid, leadArtGrid, s0 + 12, box - 3, 88, MidiStepCodec.GATE_1_8, 0, 0)
                    writeLead(leadGrid, leadArtGrid, s0 + 14, box,     96, MidiStepCodec.GATE_1_8, 0, 20)
                }}
            }}
        }}
    }}

    @JvmStatic
    fun populateDeepHouseArrangement(
        rootMidi: Int, totalBars: Int,
        bassGrid: IntArray, compGrid0: IntArray, compGrid1: IntArray, compGrid2: IntArray,
        leadGrid: IntArray, leadArtGrid: IntArray? = null
    ) {{
        val maxSteps = minOf(totalBars * STEPS_PER_BAR, bassGrid.size, compGrid0.size, compGrid1.size, compGrid2.size, leadGrid.size)
        val bars = maxSteps / STEPS_PER_BAR
        if (bars <= 0) return
        bassGrid.fill(0, 0, maxSteps); compGrid0.fill(0, 0, maxSteps)
        compGrid1.fill(0, 0, maxSteps); compGrid2.fill(0, 0, maxSteps); leadGrid.fill(0, 0, maxSteps)
        if (leadArtGrid != null && leadArtGrid.size >= maxSteps) leadArtGrid.fill(0, 0, maxSteps)

        val degs = intArrayOf(0, 8, 5, 10)
        val thirds = intArrayOf(3, 4, 3, 4)
        val sevenths = intArrayOf(10, 11, 10, 10)
        val prev = IntArray(3); val curr = IntArray(3); var hasPrev = false
        val leadOct = rootMidi + 24

        for (bar in 0 until bars) {{
            val idx = bar % 4; val s0 = bar * STEPS_PER_BAR; val cRoot = rootMidi + degs[idx]
            val bNote = (cRoot - 12).coerceIn(28, 58)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 2,  bNote,     96, MidiStepCodec.GATE_1_8)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 6,  bNote,     92, MidiStepCodec.GATE_1_4)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 10, bNote + 7, 86, MidiStepCodec.GATE_1_8)
            MidiStepCodec.writeNoteSpan(bassGrid, s0 + 14, bNote,     90, MidiStepCodec.GATE_1_8)

            voiceLeadShell((cRoot + thirds[idx]) % 12, (cRoot + sevenths[idx]) % 12, (cRoot + 14) % 12, hasPrev, prev, curr)
            prev[0] = curr[0]; prev[1] = curr[1]; prev[2] = curr[2]; hasPrev = true
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 0, curr, 84, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 3, curr, 78, MidiStepCodec.GATE_1_8)
            stampChord(compGrid0, compGrid1, compGrid2, s0 + 8, curr, 80, MidiStepCodec.GATE_1_2)

            if (bar % 2 == 0) {{
                MidiStepCodec.writeNoteSpan(leadGrid, s0 + 4,  leadOct + 3, 88, MidiStepCodec.GATE_1_4)
                MidiStepCodec.writeNoteSpan(leadGrid, s0 + 10, leadOct + 7, 84, MidiStepCodec.GATE_1_8)
                MidiStepCodec.writeNoteSpan(leadGrid, s0 + 12, leadOct + 5, 86, MidiStepCodec.GATE_1_4)
            }}
        }}
    }}

    private fun stampChord(g0: IntArray, g1: IntArray, g2: IntArray, s: Int, v: IntArray, vel: Int, gate: Int) {{
        MidiStepCodec.writeNoteSpan(g0, s, v[0], vel, gate)
        MidiStepCodec.writeNoteSpan(g1, s, v[1], vel - 3, gate)
        MidiStepCodec.writeNoteSpan(g2, s, v[2], vel - 6, gate)
    }}

    private fun writeLead(grid: IntArray, art: IntArray?, s: Int, p: Int, vel: Int, gate: Int, bend: Int, vib: Int) {{
        MidiStepCodec.writeNoteSpan(grid, s, p.coerceIn(0, 127), vel, gate)
        if (art != null && s in art.indices) {{
            val pk = packArticulation(bend, vib)
            for (o in 0 until gate) art[(s + o) % art.size] = pk
        }}
    }}
}}

{"" if has_separate_vdj else VDJ_CORE_KOTLIN}
// === END SENVIA_PATCH_176_CUMULATIVE_TOPLEVEL ===
"""

STUDIO_ENGINE_HOOKS = """
    // === BEGIN SENVIA_PATCH_176_CUMULATIVE_ENGINE_HOOKS ===
    private val patchMaxLanes = 16
    private val activeLanePitchSpan = IntArray(patchMaxLanes) { -1 }
    private val remainingLaneGateSteps = IntArray(patchMaxLanes) { 0 }
    private val calibratedLaneEqs = Array(patchMaxLanes) { LaneThreeBandEq(44100f) }
    private val calibratedLaneFxSend = FloatArray(patchMaxLanes) { EngineEarEqTaper.sliderToFxSend(0.35f) }
    private val leadArticulationSteps = IntArray(128 * 16)

    val spectrumBridge = SystemWideSpectrumBridge(44100)
    val soundMatcher = ReferenceSoundMatcher(44100)

    @Volatile
    var latestMatchedSoundLabel: String = "---"
        private set

    @Volatile
    var latestMatchedConfidence: Float = 0f
        private set

    var activeStudioGenre: StudioGenrePreset = StudioGenrePreset.DEEP_HOUSE
        private set
    var activeKeySemitone: Int = 0
        private set

    fun setSystemWideAnalyzerEnabled(enabled: Boolean): Boolean =
        spectrumBridge.setSystemWideEnabled(enabled)

    /** Call on internal master bus or mic block when system Session 0 capture is off/unavailable. */
    fun pushAudioBlockToAnalyzerAndMatcher(pcmMono: FloatArray, frameCount: Int = pcmMono.size) {
        if (!spectrumBridge.isSystemSessionZeroActive) {
            spectrumBridge.ingestPcmBlock(pcmMono, frameCount)
        }
        val verdict = soundMatcher.evaluateSpectrum16(spectrumBridge.bandNorm)
        latestMatchedSoundLabel = verdict.matchedLabel
        latestMatchedConfidence = verdict.similarity
    }

    /** Loads any reference .wav archetypes found in `<baseDir>/EngineEar/reference_samples/`. */
    fun loadReferenceSamplesFromDisk(baseDir: File): Int {
        val refDir = EngineEarSafeArchive.resolveDir(baseDir, "reference_samples")
        val mapping = arrayOf(
            "cat_meow" to ("Cat Meow" to "cat_meow_ref.wav"),
            "human_speech_veto" to ("Speech / Vocal" to "human_vowel_veto_ref.wav"),
            "dog_bark" to ("Dog Bark" to "dog_bark_ref.wav"),
            "sub_kick" to ("Sub / Kick" to "kick_sub_ref.wav")
        )
        var loaded = 0
        for ((id, meta) in mapping) {
            val f = File(refDir, meta.second)
            if (f.exists() && soundMatcher.enrollReferenceWavSample(id, meta.first, f)) {
                loaded++
            }
        }
        return loaded
    }

    /** Non-overwriting atomic WAV save for the Record button. */
    fun saveRecordingSafely(baseDir: File, pcm16: ShortArray, channels: Int = 2, sr: Int = 44100): File =
        EngineEarSafeArchive.savePcm16WavAtomically(baseDir, pcm16, channels, sr, "engineear_rec")

    fun setLaneEqAndFxCalibrated(lane: Int, lowU: Float, midU: Float, highU: Float, fxU: Float) {
        if (lane !in 0 until patchMaxLanes) return
        calibratedLaneEqs[lane].updateFromSliders(lowU, midU, highU)
        calibratedLaneFxSend[lane] = EngineEarEqTaper.sliderToFxSend(fxU)
    }

    fun processCalibratedLaneEq(lane: Int, buffer: FloatArray, frameCount: Int = buffer.size) {
        if (lane in 0 until patchMaxLanes) calibratedLaneEqs[lane].processInPlace(buffer, frameCount)
    }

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
            if (activeLanePitchSpan[lane] >= 0) onNoteOff(lane, activeLanePitchSpan[lane])
            onNoteOn(lane, pitch, vel)
            activeLanePitchSpan[lane] = pitch
            remainingLaneGateSteps[lane] = gateSteps
        }
    }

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
        if (genre == StudioGenrePreset.BLUES_12BAR) {
            BluesProgressionGenerator.populateBluesArrangement(
                rootMidi, bars, bassGrid, compGrid0, compGrid1, compGrid2, leadGrid, leadArticulationSteps
            )
        } else {
            BluesProgressionGenerator.populateDeepHouseArrangement(
                rootMidi, bars, bassGrid, compGrid0, compGrid1, compGrid2, leadGrid, leadArticulationSteps
            )
        }
    }
    // === END SENVIA_PATCH_176_CUMULATIVE_ENGINE_HOOKS ===
"""

# Also neutralize hardcoded overwrite FileOutputStream(..., false) patterns on fixed "record.wav" names if any exist
studio_src = re.sub(
    r'File\(\s*([A-Za-z0-9_\.]+)\s*,\s*"(engine_?ear_?record\.wav|recording\.wav|latest_take\.wav)"\s*\)',
    r'EngineEarSafeArchive.nextUniqueTargetFile(\1, "recordings", "engineear_rec", "wav")',
    studio_src,
)

engine_close = find_class_closing_brace(studio_src, "EngineEarMidiEngine")
if engine_close >= 0:
    studio_src = studio_src[:engine_close] + STUDIO_ENGINE_HOOKS + "\n" + studio_src[engine_close:]
    print("[PATCH] Injected SafeArchive, SystemWideSpectrumBridge, ReferenceSoundMatcher, and Genre/EQ hooks into EngineEarMidiEngine")

studio_src = studio_src.rstrip() + "\n" + STUDIO_CUMULATIVE_TOPLEVEL


# ===========================================================================
# B. Optional In-Place Upgrade of Existing EngineEarVdjStudio.kt (0 new files)
# ===========================================================================
if has_separate_vdj:
    vdj_path = Path(vdj_arg)
    vdj_src = strip_prior_patch_blocks(vdj_path.read_text(encoding="utf-8"))
    vdj_src = ensure_imports(vdj_src, ["android.opengl.GLES30", "kotlin.math.max", "kotlin.math.min"])
    vdj_src = vdj_src.rstrip() + "\n// === BEGIN SENVIA_PATCH_176_VDJ_CORE ===\n" + VDJ_CORE_KOTLIN + "\n// === END SENVIA_PATCH_176_VDJ_CORE ===\n"
    if not dry_run:
        vdj_path.write_text(vdj_src, encoding="utf-8")
    print("[PATCH] Updated existing EngineEarVdjStudio.kt with beat-reactive ES3 shaders & 16-band spectrum uniform bridge")


# ===========================================================================
# C. EngineEarMidiWorkstationView.kt Cumulative UI Upgrade
#    - Genre ([DEEP HOUSE] [12-BAR BLUES]) + 12-Key Bar
#    - [SYS EQ] toggle, [VDJ DECKS] toggle, 16-band live spectrum & anti-false-positive sound badge
#    - [1/16] [1/8] [1/4] [1/2] Duration Bar + Continuous Span Grid + 0.5f = 0.0 dB EQ tapers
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

VIEW_CUMULATIVE_PATCH = """
    // === BEGIN SENVIA_PATCH_176_CUMULATIVE_WORKSTATION_UI ===
    private val patchMaxUiLanes = 16

    // Duration pills ([1/16] [1/8] [1/4] [1/2])
    private val gateOptions = intArrayOf(
        MidiStepCodec.GATE_1_16, MidiStepCodec.GATE_1_8, MidiStepCodec.GATE_1_4, MidiStepCodec.GATE_1_2
    )
    private val gateLabels = arrayOf("1/16", "1/8", "1/4", "1/2")
    private var selectedGateSteps: Int = MidiStepCodec.GATE_1_16
    private val durationPillRects = Array(4) { RectF() }

    // Genre & 12-Key bar + [SYS EQ] & [VDJ DECKS] pills
    private val genrePresets = arrayOf(StudioGenrePreset.DEEP_HOUSE, StudioGenrePreset.BLUES_12BAR)
    private val keyLabels = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    private var selectedGenrePreset: StudioGenrePreset = StudioGenrePreset.DEEP_HOUSE
    private var selectedKeySemitone: Int = 0
    private val genrePillRects = Array(2) { RectF() }
    private val keyPillRects = Array(12) { RectF() }
    private val sysEqToggleRect = RectF()
    private val vdjDeckToggleRect = RectF()

    var isSystemWideEqUiEnabled: Boolean = false
        private set
    var isVdjDecksVisible: Boolean = false
        private set

    private var dragAnchorStep: Int = -1
    private var dragActiveLane: Int = -1
    private val calibratedEqLowSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqMidSlider  = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedEqHighSlider = FloatArray(patchMaxUiLanes) { 0.5f }
    private val calibratedFxSendSlider = FloatArray(patchMaxUiLanes) { 0.35f }

    private fun applyCenterDetent(rawNorm: Float, radius: Float = 0.025f): Float {
        val c = rawNorm.coerceIn(0.0f, 1.0f)
        return if (abs(c - 0.5f) <= radius) 0.5f else c
    }

    fun formatEqDbLabel(sliderVal: Float): String {
        val db = EngineEarEqTaper.sliderToEqDb(sliderVal)
        return when {
            abs(db) < 0.05f -> "0.0 dB"
            db > 0f -> String.format(Locale.US, "+%.1f dB", db)
            else -> String.format(Locale.US, "%.1f dB", db)
        }
    }

    /**
     * Draws Genre ([DEEP HOUSE] [12-BAR BLUES]), 12 Chromatic Keys, [SYS EQ], and [VDJ DECKS] pills.
     */
    fun drawGenreKeyAndModeBar(
        canvas: Canvas,
        left: Float,
        top: Float,
        genreWidth: Float,
        keyWidth: Float,
        pillHeight: Float,
        gap: Float,
        fillPaint: Paint,
        textPaint: Paint
    ) {
        var cx = left
        for (i in genrePresets.indices) {
            val r = genrePillRects[i]
            r.set(cx, top, cx + genreWidth, top + pillHeight)
            val sel = (selectedGenrePreset == genrePresets[i])
            fillPaint.color = if (sel) 0xFFFFAB00.toInt() else 0xFF1E2630.toInt()
            canvas.drawRoundRect(r, 8f, 8f, fillPaint)
            textPaint.color = if (sel) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
            canvas.drawText(genrePresets[i].label, r.centerX(), r.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
            cx += genreWidth + gap
        }

        cx += gap
        for (k in keyLabels.indices) {
            val r = keyPillRects[k]
            r.set(cx, top, cx + keyWidth, top + pillHeight)
            val sel = (selectedKeySemitone == k)
            fillPaint.color = if (sel) 0xFF7C4DFF.toInt() else 0xFF182028.toInt()
            canvas.drawRoundRect(r, 6f, 6f, fillPaint)
            textPaint.color = if (sel) 0xFFFFFFFF.toInt() else 0xFFB0BCC8.toInt()
            canvas.drawText(keyLabels[k], r.centerX(), r.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
            cx += keyWidth + (gap * 0.7f)
        }

        cx += gap
        sysEqToggleRect.set(cx, top, cx + 96f, top + pillHeight)
        fillPaint.color = if (isSystemWideEqUiEnabled) 0xFF00C853.toInt() else 0xFF1E2630.toInt()
        canvas.drawRoundRect(sysEqToggleRect, 8f, 8f, fillPaint)
        textPaint.color = if (isSystemWideEqUiEnabled) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
        canvas.drawText("SYS EQ", sysEqToggleRect.centerX(), sysEqToggleRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)

        cx += 96f + gap
        vdjDeckToggleRect.set(cx, top, cx + 114f, top + pillHeight)
        fillPaint.color = if (isVdjDecksVisible) 0xFFFF1744.toInt() else 0xFF1E2630.toInt()
        canvas.drawRoundRect(vdjDeckToggleRect, 8f, 8f, fillPaint)
        textPaint.color = if (isVdjDecksVisible) 0xFFFFFFFF.toInt() else 0xFFD0D8E2.toInt()
        canvas.drawText("VDJ DECKS", vdjDeckToggleRect.centerX(), vdjDeckToggleRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
    }

    /**
     * Draws 16-band systemwide/internal EQ analyzer bars + verified sound match readout badge.
     */
    fun drawSystemSpectrumAndMatchHud(
        canvas: Canvas,
        bandNorm16: FloatArray,
        matchedLabel: String,
        matchedConfidence: Float,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        barPaint: Paint,
        bgPaint: Paint,
        textPaint: Paint
    ) {
        bgPaint.color = 0xFF10161D.toInt()
        canvas.drawRoundRect(left, top, left + width, top + height, 8f, 8f, bgPaint)

        val spectrumW = width * 0.68f
        val slotW = spectrumW / 16f
        for (b in 0 until min(16, bandNorm16.size)) {
            val lvl = bandNorm16[b].coerceIn(0.03f, 1.0f)
            val bh = (height - 12f) * lvl
            val x0 = left + 6f + b * slotW
            val x1 = x0 + slotW - 3f
            barPaint.color = when {
                b <= 2 -> 0xFFFF5252.toInt()   // Sub / Kick
                b <= 9 -> 0xFF00E5FF.toInt()   // Fundamental / Formant / Mids
                else -> 0xFF69F0AE.toInt()     // Air / Transients
            }
            canvas.drawRoundRect(x0, top + height - 6f - bh, x1, top + height - 6f, 3f, 3f, barPaint)
        }

        val badgeText = if (matchedConfidence >= 0.80f && matchedLabel != "---") {
            String.format(Locale.US, "MATCH: %s (%d%%)", matchedLabel, (matchedConfidence * 100f).toInt())
        } else {
            if (isSystemWideEqUiEnabled) "SYS MIX: LIVE" else "INT BUS: LIVE"
        }
        textPaint.color = if (matchedConfidence >= 0.80f) 0xFFFFD740.toInt() else 0xFF90A4AE.toInt()
        canvas.drawText(badgeText, left + spectrumW + (width - spectrumW) * 0.5f, top + height * 0.58f, textPaint)
    }

    fun drawDurationSelectorBar(
        canvas: Canvas, left: Float, top: Float, pillWidth: Float, pillHeight: Float, gap: Float,
        fillPaint: Paint, textPaint: Paint
    ) {
        for (i in gateOptions.indices) {
            val x0 = left + i * (pillWidth + gap)
            val r = durationPillRects[i]
            r.set(x0, top, x0 + pillWidth, top + pillHeight)
            val sel = (selectedGateSteps == gateOptions[i])
            fillPaint.color = if (sel) 0xFF00E5FF.toInt() else 0xFF1E2630.toInt()
            canvas.drawRoundRect(r, 8f, 8f, fillPaint)
            textPaint.color = if (sel) 0xFF0A0E14.toInt() else 0xFFD0D8E2.toInt()
            canvas.drawText(gateLabels[i], r.centerX(), r.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f, textPaint)
        }
    }

    fun drawLaneStepSpans(
        canvas: Canvas, laneGrid: IntArray, barOffsetStep: Int,
        gridLeft: Float, rowTop: Float, cellWidth: Float, rowHeight: Float, pad: Float,
        activePaint: Paint, emptyPaint: Paint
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
                val vis = min(MidiStepCodec.unpackGateSteps(cell), 16 - s)
                canvas.drawRoundRect(
                    gridLeft + s * cellWidth + pad, rowTop + pad,
                    gridLeft + (s + vis) * cellWidth - pad, rowTop + rowHeight - pad,
                    8f, 8f, activePaint
                )
            } else if (s == 0 && MidiStepCodec.isTieContinuation(cell)) {
                var tail = 1
                while (tail < 16 && barOffsetStep + tail < laneGrid.size &&
                    MidiStepCodec.isTieContinuation(laneGrid[barOffsetStep + tail])
                ) tail++
                canvas.drawRoundRect(
                    gridLeft + pad, rowTop + pad,
                    gridLeft + tail * cellWidth - pad, rowTop + rowHeight - pad,
                    8f, 8f, activePaint
                )
            }
        }
    }

    fun handleTopBarModeTouches(
        action: Int,
        touchX: Float,
        touchY: Float,
        onApplyGenreKey: (StudioGenrePreset, Int) -> Unit,
        onToggleSysEq: (Boolean) -> Boolean,
        onToggleVdjDecks: (Boolean) -> Unit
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
        if (sysEqToggleRect.contains(touchX, touchY)) {
            val requested = !isSystemWideEqUiEnabled
            isSystemWideEqUiEnabled = onToggleSysEq(requested)
            invalidate()
            return true
        }
        if (vdjDeckToggleRect.contains(touchX, touchY)) {
            isVdjDecksVisible = !isVdjDecksVisible
            onToggleVdjDecks(isVdjDecksVisible)
            invalidate()
            return true
        }
        return false
    }

    fun handleDurationPillAndSpanTouch(
        action: Int, touchX: Float, touchY: Float,
        laneIndex: Int, stepInBar: Int, barOffsetStep: Int,
        laneGrid: IntArray?, activePitch: Int, defaultVelocity: Int = 104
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
                if (MidiStepCodec.isTrigger(laneGrid[absStep])) {
                    MidiStepCodec.writeNoteSpan(laneGrid, absStep, 0, 0, 1)
                    dragAnchorStep = -1; dragActiveLane = -1
                } else {
                    MidiStepCodec.writeNoteSpan(laneGrid, absStep, activePitch, defaultVelocity, selectedGateSteps)
                    dragAnchorStep = absStep; dragActiveLane = laneIndex
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragActiveLane == laneIndex && dragAnchorStep >= 0 && absStep >= dragAnchorStep) {
                    val rawSpan = (absStep - dragAnchorStep) + 1
                    val snapped = when {
                        rawSpan >= 7 -> MidiStepCodec.GATE_1_2
                        rawSpan >= 4 -> MidiStepCodec.GATE_1_4
                        rawSpan >= 2 -> MidiStepCodec.GATE_1_8
                        else -> selectedGateSteps
                    }
                    MidiStepCodec.writeNoteSpan(laneGrid, dragAnchorStep, activePitch, defaultVelocity, snapped)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragAnchorStep = -1; dragActiveLane = -1; return true
            }
        }
        return false
    }

    fun updateCalibratedLaneMixer(
        lane: Int, bandIndex: Int, rawNormValue: Float,
        onSyncEngine: (Int, Float, Float, Float, Float) -> Unit,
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

view_src = view_src[:view_close] + VIEW_CUMULATIVE_PATCH + "\n" + view_src[view_close:]

if not dry_run:
    studio_path.write_text(studio_src, encoding="utf-8")
    view_path.write_text(view_src, encoding="utf-8")
    print("[WRITE] Updated EngineEarMidiStudio.kt and EngineEarMidiWorkstationView.kt cleanly.")
PYEOF

# ---------------------------------------------------------------------------
# 2. Synthesize Reference Sound Calibration .wav Samples (Zero .kt impact)
#    Places 5 acoustic reference WAV templates into assets/EngineEar/reference_samples/
# ---------------------------------------------------------------------------
if [[ "$DRY_RUN" != "--dry-run" ]]; then
  ASSETS_DIR=$(find "$PROJECT_ROOT" -type d -path "*/src/main/assets" -not -path "*/build/*" | head -n 1 || true)
  if [[ -z "$ASSETS_DIR" ]]; then
    ASSETS_DIR="$PROJECT_ROOT/EngineEar_Reference_Samples"
  else
    ASSETS_DIR="$ASSETS_DIR/EngineEar/reference_samples"
  fi
  mkdir -p "$ASSETS_DIR"

  python3 - "$ASSETS_DIR" << 'WAVEOF'
import math
import os
import struct
import sys
import wave

out_dir = sys.argv[1]
SR = 44100


def write_wav(filename: str, samples: list[float]) -> None:
    path = os.path.join(out_dir, filename)
    peak = max(1e-4, max(abs(x) for x in samples))
    scale = 0.82 / peak
    with wave.open(path, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SR)
        raw = bytearray()
        for s in samples:
            v = max(-32767, min(32767, int(round(s * scale * 32767.0))))
            raw += struct.pack("<h", v)
        wf.writeframes(bytes(raw))


# 1. cat_meow_ref.wav: Arch-shaped F0 (540Hz -> 880Hz -> 510Hz over 0.65s), clean 2F0/3F0 harmonics, zero <200Hz chest bass
n_cat = int(0.65 * SR)
cat_pcm = []
phase = 0.0
for i in range(n_cat):
    u = i / n_cat
    f0 = 520.0 + 360.0 * math.sin(math.pi * (u ** 0.85))
    phase += 2.0 * math.pi * f0 / SR
    env = math.sin(math.pi * u) ** 0.6
    sig = env * (1.0 * math.sin(phase) + 0.52 * math.sin(2.0 * phase) + 0.24 * math.sin(3.0 * phase))
    cat_pcm.append(sig)
write_wav("cat_meow_ref.wav", cat_pcm)

# 2. human_vowel_veto_ref.wav: Human chest fundamental (135Hz) + 'ah' vowel formants (~730Hz, ~1090Hz)
#    Used as a negative reference class so human speech/vowels veto false-positive Cat triggers
n_vow = int(0.60 * SR)
vow_pcm = []
for i in range(n_vow):
    t = i / SR
    env = min(1.0, i / 1500.0) * min(1.0, (n_vow - i) / 2000.0)
    f0 = 135.0 + 4.0 * math.sin(2.0 * math.pi * 5.0 * t)
    sig = (
        0.75 * math.sin(2.0 * math.pi * f0 * t)
        + 0.45 * math.sin(2.0 * math.pi * (f0 * 5.0) * t)
        + 0.35 * math.sin(2.0 * math.pi * (f0 * 8.0) * t)
    )
    vow_pcm.append(env * sig)
write_wav("human_vowel_veto_ref.wav", vow_pcm)

# 3. dog_bark_ref.wav: Rapid double-burst 240..520Hz pitch drop + mid-band body
n_dog = int(0.45 * SR)
dog_pcm = []
ph = 0.0
for i in range(n_dog):
    u = i / n_dog
    f0 = 460.0 * math.exp(-2.4 * u) + 140.0
    ph += 2.0 * math.pi * f0 / SR
    env = math.exp(-5.5 * u) * min(1.0, i / 350.0)
    dog_pcm.append(env * (math.sin(ph) + 0.65 * math.sin(2.0 * ph) + 0.3 * math.sin(3.0 * ph)))
write_wav("dog_bark_ref.wav", dog_pcm)

# 4. kick_sub_ref.wav: 130Hz -> 46Hz exponential sub-bass sweep
n_kick = int(0.35 * SR)
kick_pcm = []
ph = 0.0
for i in range(n_kick):
    u = i / n_kick
    f0 = 46.0 + 95.0 * math.exp(-14.0 * u)
    ph += 2.0 * math.pi * f0 / SR
    env = math.exp(-6.5 * u)
    kick_pcm.append(env * math.sin(ph))
write_wav("kick_sub_ref.wav", kick_pcm)

print(f"[SAMPLES] Generated 4 acoustic reference WAV templates -> {out_dir}")
WAVEOF
fi

AFTER_KT=$(count_kt_files)
DELTA_KT=$(( AFTER_KT - BEFORE_KT ))

echo "----------------------------------------------------------------"
echo " Post-patch .kt : $AFTER_KT / 180 (Delta: $DELTA_KT)"
echo "----------------------------------------------------------------"

if (( DELTA_KT != 0 )); then
  echo "[ERROR] Patch changed .kt file count by $DELTA_KT!"
  exit 1
fi

if (( AFTER_KT > 180 )); then
  echo "[FAIL] Total .kt count ($AFTER_KT) exceeds 180-file ceiling."
  exit 2
fi

echo "[OK] Cumulative MIDI + VDJ + SafeArchive + Spectrum patch verified ($AFTER_KT / 180 .kt files)."