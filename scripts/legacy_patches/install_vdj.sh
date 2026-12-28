#!/usr/bin/env bash
# ==============================================================================
# SenviaOS / SenviaShellApp 1.7.6 — Zero-File-Growth VDJ Studio Installer
# Target layout:
#   - SenviaShellApp/app/src/main/java/com/senvia/workspace/audio/EngineEarMidiStudio.kt
#   - SenviaShellApp/app/src/main/java/com/senvia/workspace/audio/midi/ui/EngineEarMidiWorkstationView.kt
#
# Strategy:
#   Co-locates EngineEarVdjController, VdjGles3VideoMixerRenderer, and
#   EngineEarVdjStudioView directly inside EngineEarMidiStudio.kt (net +0 .kt files,
#   or -1 if a standalone MidiPatternSnapshot/SenviaMidiCodec .kt file is merged).
# ==============================================================================
set -euo pipefail

PROJECT_ROOT="${1:-/Users/Admin/SenviaOS-v1.7.6}"
PROJECT_ROOT="${PROJECT_ROOT%/}"
SHELL_APP_ROOT="$PROJECT_ROOT"
if [[ -d "${PROJECT_ROOT}/SenviaShellApp" ]]; then
  SHELL_APP_ROOT="${PROJECT_ROOT}/SenviaShellApp"
fi

MAX_KT_LIMIT=180
STAMP="$(date +%Y%m%d_%H%M%S)"
BACKUP_DIR="${PROJECT_ROOT}/.vdj_patch_backup_${STAMP}"

count_kt_files() {
  local dir="$1"
  find -L "$dir" \
    -type d \( -name "build" -o -name ".gradle" -o -name ".git" -o -name ".idea" -o -name ".vdj_patch_backup_*" \) -prune \
    -o -type f -name "*.kt" -print | wc -l | tr -d ' '
}

find_kt_by_symbol() {
  local symbol="$1"
  grep -rl --include="*.kt" \
    --exclude-dir={build,.gradle,.git,.idea} \
    -E "^[[:space:]]*(object|class)[[:space:]]+${symbol}\\b" "$SHELL_APP_ROOT" 2>/dev/null | head -n 1 || true
}

BASELINE_APP_KT="$(count_kt_files "$SHELL_APP_ROOT")"
BASELINE_REPO_KT="$(count_kt_files "$PROJECT_ROOT")"

ENGINE_KT="$(find_kt_by_symbol "EngineEarMidiEngine")"
WORKSTATION_KT="$(find_kt_by_symbol "EngineEarMidiWorkstationView")"
SNAPSHOT_KT="$(find_kt_by_symbol "MidiPatternSnapshot")"

echo "=================================================================="
echo " SenviaOS 1.7.6 VDJ Studio Patch Installer"
echo " ShellApp root:   $SHELL_APP_ROOT"
echo " Engine file:     $ENGINE_KT"
echo " Workstation UI:  $WORKSTATION_KT"
echo " Snapshot file:   ${SNAPSHOT_KT:-<co-located>}"
echo " Baseline .kt:    ${BASELINE_APP_KT} (ShellApp) | ${BASELINE_REPO_KT} (Repo) / ${MAX_KT_LIMIT}"
echo " Backup archive:  $BACKUP_DIR"
echo "=================================================================="

if [[ -z "$ENGINE_KT" || ! -f "$ENGINE_KT" ]]; then
  echo "[FATAL] Could not locate 'object EngineEarMidiEngine' under $SHELL_APP_ROOT" >&2
  exit 1
fi
if [[ -z "$WORKSTATION_KT" || ! -f "$WORKSTATION_KT" ]]; then
  echo "[FATAL] Could not locate 'class EngineEarMidiWorkstationView' under $SHELL_APP_ROOT" >&2
  exit 1
fi

mkdir -p "$BACKUP_DIR"
cp -p "$ENGINE_KT" "${BACKUP_DIR}/$(basename "$ENGINE_KT").bak"
cp -p "$WORKSTATION_KT" "${BACKUP_DIR}/$(basename "$WORKSTATION_KT").bak"
if [[ -n "$SNAPSHOT_KT" && -f "$SNAPSHOT_KT" && "$SNAPSHOT_KT" != "$ENGINE_KT" ]]; then
  cp -p "$SNAPSHOT_KT" "${BACKUP_DIR}/$(basename "$SNAPSHOT_KT").bak"
fi

# Remove any stray standalone EngineEarVdjStudio.kt from earlier attempts so file count stays strict
AUDIO_DIR="$(dirname "$ENGINE_KT")"
if [[ -f "${AUDIO_DIR}/EngineEarVdjStudio.kt" ]]; then
  cp -p "${AUDIO_DIR}/EngineEarVdjStudio.kt" "${BACKUP_DIR}/EngineEarVdjStudio.kt.bak"
  rm -f "${AUDIO_DIR}/EngineEarVdjStudio.kt"
fi

# ------------------------------------------------------------------------------
# Step 1: Optional merge if MidiPatternSnapshot lives in its own separate .kt file
# ------------------------------------------------------------------------------
if [[ -n "$SNAPSHOT_KT" && -f "$SNAPSHOT_KT" && "$SNAPSHOT_KT" != "$ENGINE_KT" ]]; then
  echo "[1/3] Consolidating $(basename "$SNAPSHOT_KT") into $(basename "$ENGINE_KT")..."
  python3 - "$ENGINE_KT" "$SNAPSHOT_KT" <<'PYEOF'
import sys, pathlib

engine_path = pathlib.Path(sys.argv[1])
snap_path = pathlib.Path(sys.argv[2])

eng_lines = engine_path.read_text(encoding="utf-8").splitlines()
snap_lines = snap_path.read_text(encoding="utf-8").splitlines()

pkg_line = ""
imports_seen = set()

def split_header(lines):
    global pkg_line
    body = []
    in_hdr = True
    for line in lines:
        s = line.strip()
        if in_hdr:
            if s.startswith("package "):
                if not pkg_line:
                    pkg_line = s
                continue
            if s.startswith("import "):
                imports_seen.add(s)
                continue
            if s == "":
                continue
            in_hdr = False
        body.append(line)
    return body

eng_body = split_header(eng_lines)
snap_body = split_header(snap_lines)

out = [pkg_line, ""] + sorted(imports_seen) + [""] + eng_body + [
    "",
    "// =============================================================================",
    "// Co-located MidiPatternSnapshot & SenviaMidiCodec",
    "// =============================================================================",
    "",
] + snap_body + [""]

engine_path.write_text("\n".join(out), encoding="utf-8")
snap_path.unlink()
print("      Consolidated", snap_path.name, "into", engine_path.name)
PYEOF
else
  echo "[1/3] MidiPatternSnapshot already co-located or no extra file removal needed."
fi

# ------------------------------------------------------------------------------
# Step 2: Co-locate VDJ GLES3 + YouTube Studio directly inside EngineEarMidiStudio.kt
#         (+0 new .kt files!)
# ------------------------------------------------------------------------------
echo "[2/3] Injecting GLES 3.0 + YouTube VDJ Studio into $(basename "$ENGINE_KT")..."
TMP_VDJ_BODY="${BACKUP_DIR}/vdj_module_payload.txt"
cat > "$TMP_VDJ_BODY" <<'KTEOF'
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
---VDJ_BODY_SPLIT---
// =============================================================================
// SenviaOS 1.7.6 Drop-In GLES 3.0 Dual-SurfaceTexture + YouTube VDJ Studio
// =============================================================================

object EngineEarVdjController {

    enum class BlendShaderMode(val id: Int, val label: String) {
        ALPHA_XFADE(0, "Alpha X-Fade"),
        LUMA_KEY_HI(1, "Luma Key (Bright)"),
        LUMA_KEY_LO(2, "Luma Key (Shadow)"),
        SPLIT_WIPE(3, "Split Wipe"),
        ADDITIVE_GLOW(4, "Additive Club");

        fun next(): BlendShaderMode = values()[(ordinal + 1) % values().size]
    }

    enum class StageSourceMode(val label: String) {
        GLES_LOCAL_DECKS("🎬 GLES3 Local Video"),
        YOUTUBE_DUAL_WEB("📺 YouTube / YT Music");

        fun next(): StageSourceMode = values()[(ordinal + 1) % values().size]
    }

    @Volatile var stageSourceMode: StageSourceMode = StageSourceMode.GLES_LOCAL_DECKS
    @Volatile var blendMode: BlendShaderMode = BlendShaderMode.LUMA_KEY_HI
    @Volatile var crossfader01: Float = 0.50f
    @Volatile var lumaKeyBase: Float = 0.42f
    @Volatile var lumaSoftness: Float = 0.16f
    @Volatile var rgbSplitAmount: Float = 0.55f
    @Volatile var strobeSensitivity: Float = 0.48f
    @Volatile var beatReactiveEnabled: Boolean = true
    @Volatile var deckARate: Float = 1.0f
    @Volatile var deckBRate: Float = 1.0f

    @Volatile var specSubBass: Float = 0f
    @Volatile var specMidPunch: Float = 0f
    @Volatile var specHighAir: Float = 0f
    @Volatile var specBeatStrobe: Float = 0f
    private var prevBassFluxRef: Float = 0f

    private val tapTimestampsMs = LongArray(6)
    private var tapCount = 0

    fun ingest16BandSpectrum(bands16: IntArray) {
        if (bands16.size < 16) return
        val bassNow = ((bands16[0] * 1.15f + bands16[1] * 1.05f + bands16[2] * 0.80f) / 3000f).coerceIn(0f, 1f)
        val midNow = ((bands16[4] + bands16[5] + bands16[6] + bands16[7] + bands16[8] + bands16[9]) / 6000f).coerceIn(0f, 1f)
        val highNow = ((bands16[11] + bands16[12] + bands16[13] + bands16[14] + bands16[15]) / 5000f).coerceIn(0f, 1f)

        val positiveFlux = (bassNow - prevBassFluxRef).coerceAtLeast(0f)
        prevBassFluxRef = prevBassFluxRef * 0.84f + bassNow * 0.16f

        specSubBass = if (bassNow > specSubBass) (specSubBass * 0.35f + bassNow * 0.65f) else (specSubBass * 0.88f)
        specMidPunch = if (midNow > specMidPunch) (specMidPunch * 0.45f + midNow * 0.55f) else (specMidPunch * 0.90f)
        specHighAir = if (highNow > specHighAir) (specHighAir * 0.40f + highNow * 0.60f) else (specHighAir * 0.88f)

        val strobeTrig = if (positiveFlux > 0.16f) (positiveFlux * 2.6f).coerceIn(0f, 1f) else 0f
        specBeatStrobe = max(strobeTrig, specBeatStrobe * 0.78f).coerceIn(0f, 1f)
    }

    fun equalPowerGains(xfade: Float = crossfader01): Pair<Float, Float> {
        val t = xfade.coerceIn(0f, 1f)
        val rad = t * (PI.toFloat() * 0.5f)
        return Pair(cos(rad.toDouble()).toFloat(), sin(rad.toDouble()).toFloat())
    }

    fun extractYouTubeVideoId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (Regex("^[A-Za-z0-9_-]{11}$").matches(trimmed)) return trimmed
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("embed/([A-Za-z0-9_-]{11})"),
            Regex("shorts/([A-Za-z0-9_-]{11})"),
        )
        for (rx in patterns) {
            val m = rx.find(trimmed)
            if (m != null) return m.groupValues[1]
        }
        return null
    }

    fun registerTapTempo(): Int {
        val now = SystemClock.uptimeMillis()
        if (tapCount > 0 && (now - tapTimestampsMs[(tapCount - 1) % tapTimestampsMs.size]) > 2400L) {
            tapCount = 0
        }
        tapTimestampsMs[tapCount % tapTimestampsMs.size] = now
        tapCount++
        if (tapCount < 2) return EngineEarMidiEngine.bpm

        val samples = minOf(tapCount, tapTimestampsMs.size)
        val newestIdx = (tapCount - 1) % tapTimestampsMs.size
        val oldestIdx = (tapCount - samples) % tapTimestampsMs.size
        val spanMs = (tapTimestampsMs[newestIdx] - tapTimestampsMs[oldestIdx]).coerceAtLeast(1L)
        val avgIntervalMs = spanMs.toDouble() / (samples - 1).toDouble()
        val computedBpm = (60_000.0 / avgIntervalMs).roundToInt().coerceIn(60, 200)
        return EngineEarMidiEngine.updateBpm(computedBpm)
    }

    fun scanLocalVideoFiles(context: Context): List<File> {
        val roots = ArrayList<File>()
        roots.add(File(Environment.getExternalStorageDirectory(), "Senvia/Media/Video"))
        roots.add(File(Environment.getExternalStorageDirectory(), "Movies"))
        roots.add(File(Environment.getExternalStorageDirectory(), "DCIM/Camera"))
        roots.add(File(Environment.getExternalStorageDirectory(), "Download"))
        context.getExternalFilesDir("Video")?.let { roots.add(it) }

        val exts = setOf("mp4", "webm", "mkv", "mov", "3gp")
        val found = ArrayList<File>()
        for (dir in roots.distinctBy { it.absolutePath }) {
            if (!dir.isDirectory) continue
            runCatching {
                dir.listFiles()?.forEach { f ->
                    val ext = f.extension.lowercase(Locale.US)
                    if (f.isFile && f.length() > 1024L && ext in exts) {
                        found.add(f)
                    }
                }
            }
        }
        return found.distinctBy { it.absolutePath }.sortedBy { it.name.lowercase(Locale.US) }
    }
}

class VdjGles3VideoMixerRenderer(
    private val onSurfacesReady: (Surface, Surface) -> Unit,
) : GLSurfaceView.Renderer {

    private var programId = 0
    private var texDeckA = 0
    private var texDeckB = 0
    private var surfaceTexA: SurfaceTexture? = null
    private var surfaceTexB: SurfaceTexture? = null
    private var surfaceA: Surface? = null
    private var surfaceB: Surface? = null

    private val frameReadyA = AtomicBoolean(false)
    private val frameReadyB = AtomicBoolean(false)
    @Volatile var deckAHasVideo: Boolean = false
    @Volatile var deckBHasVideo: Boolean = false

    private val texMatrixA = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val texMatrixB = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val startUptimeMs = SystemClock.uptimeMillis()

    private var uTexALoc = -1
    private var uTexBLoc = -1
    private var uTexMatALoc = -1
    private var uTexMatBLoc = -1
    private var uHasVideoLoc = -1
    private var uMixParamsLoc = -1
    private var uFxAmountsLoc = -1
    private var uSpecEnvLoc = -1

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 0f,
                    1f, -1f, 1f, 0f,
                    -1f, 1f, 0f, 1f,
                    1f, 1f, 1f, 1f,
                )
            )
            position(0)
        }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.03f, 0.07f, 0.09f, 1.0f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)

        programId = buildProgram(VERT_SHADER_300_ES, FRAG_SHADER_300_ES)
        uTexALoc = GLES30.glGetUniformLocation(programId, "uDeckA")
        uTexBLoc = GLES30.glGetUniformLocation(programId, "uDeckB")
        uTexMatALoc = GLES30.glGetUniformLocation(programId, "uTexMatA")
        uTexMatBLoc = GLES30.glGetUniformLocation(programId, "uTexMatB")
        uHasVideoLoc = GLES30.glGetUniformLocation(programId, "uHasVideo")
        uMixParamsLoc = GLES30.glGetUniformLocation(programId, "uMixParams")
        uFxAmountsLoc = GLES30.glGetUniformLocation(programId, "uFxAmounts")
        uSpecEnvLoc = GLES30.glGetUniformLocation(programId, "uSpecEnv")

        val textures = IntArray(2)
        GLES30.glGenTextures(2, textures, 0)
        texDeckA = initExternalOesTexture(textures[0])
        texDeckB = initExternalOesTexture(textures[1])

        releaseSurfaces()
        val stA = SurfaceTexture(texDeckA).apply {
            setOnFrameAvailableListener { frameReadyA.set(true) }
        }
        val stB = SurfaceTexture(texDeckB).apply {
            setOnFrameAvailableListener { frameReadyB.set(true) }
        }
        val sA = Surface(stA)
        val sB = Surface(stB)
        surfaceTexA = stA
        surfaceTexB = stB
        surfaceA = sA
        surfaceB = sB
        onSurfacesReady(sA, sB)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
    }

    override fun onDrawFrame(gl: GL10?) {
        if (frameReadyA.compareAndSet(true, false)) {
            runCatching {
                surfaceTexA?.updateTexImage()
                surfaceTexA?.getTransformMatrix(texMatrixA)
            }
        }
        if (frameReadyB.compareAndSet(true, false)) {
            runCatching {
                surfaceTexB?.updateTexImage()
                surfaceTexB?.getTransformMatrix(texMatrixB)
            }
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (programId == 0) return

        GLES30.glUseProgram(programId)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texDeckA)
        GLES30.glUniform1i(uTexALoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texDeckB)
        GLES30.glUniform1i(uTexBLoc, 1)

        GLES30.glUniformMatrix4fv(uTexMatALoc, 1, false, texMatrixA, 0)
        GLES30.glUniformMatrix4fv(uTexMatBLoc, 1, false, texMatrixB, 0)
        GLES30.glUniform2f(uHasVideoLoc, if (deckAHasVideo) 1.0f else 0.0f, if (deckBHasVideo) 1.0f else 0.0f)

        val react = EngineEarVdjController.beatReactiveEnabled
        val timeSec = ((SystemClock.uptimeMillis() - startUptimeMs) % 3_600_000L) / 1000.0f

        GLES30.glUniform4f(
            uMixParamsLoc,
            EngineEarVdjController.crossfader01.coerceIn(0f, 1f),
            EngineEarVdjController.lumaKeyBase.coerceIn(0.02f, 0.98f),
            EngineEarVdjController.lumaSoftness.coerceIn(0.02f, 0.45f),
            EngineEarVdjController.blendMode.id.toFloat(),
        )
        GLES30.glUniform4f(
            uFxAmountsLoc,
            EngineEarVdjController.rgbSplitAmount.coerceIn(0f, 1f),
            EngineEarVdjController.strobeSensitivity.coerceIn(0f, 1f),
            timeSec,
            if (react) 1.0f else 0.0f,
        )
        GLES30.glUniform4f(
            uSpecEnvLoc,
            if (react) EngineEarVdjController.specSubBass else 0f,
            if (react) EngineEarVdjController.specMidPunch else 0f,
            if (react) EngineEarVdjController.specHighAir else 0f,
            if (react) EngineEarVdjController.specBeatStrobe else 0f,
        )

        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    fun releaseSurfaces() {
        runCatching { surfaceA?.release() }
        runCatching { surfaceB?.release() }
        runCatching { surfaceTexA?.release() }
        runCatching { surfaceTexB?.release() }
        surfaceA = null
        surfaceB = null
        surfaceTexA = null
        surfaceTexB = null
    }

    private fun initExternalOesTexture(texId: Int): Int {
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return texId
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES30.glCreateShader(type)
        if (sh == 0) return 0
        GLES30.glShaderSource(sh, src)
        GLES30.glCompileShader(sh)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            GLES30.glDeleteShader(sh)
            return 0
        }
        return sh
    }

    private fun buildProgram(vSrc: String, fSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fSrc)
        if (vs == 0 || fs == 0) return 0
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            GLES30.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    companion object {
        private const val VERT_SHADER_300_ES = """#version 300 es
            layout(location = 0) in vec2 aPos;
            layout(location = 1) in vec2 aUv;
            uniform mat4 uTexMatA;
            uniform mat4 uTexMatB;
            out vec2 vUvRaw;
            out vec2 vUvA;
            out vec2 vUvB;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vUvRaw = aUv;
                vUvA = (uTexMatA * vec4(aUv, 0.0, 1.0)).xy;
                vUvB = (uTexMatB * vec4(aUv, 0.0, 1.0)).xy;
            }
        """

        private const val FRAG_SHADER_300_ES = """#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;

            in vec2 vUvRaw;
            in vec2 vUvA;
            in vec2 vUvB;

            uniform samplerExternalOES uDeckA;
            uniform samplerExternalOES uDeckB;
            uniform vec2 uHasVideo;
            uniform vec4 uMixParams;
            uniform vec4 uFxAmounts;
            uniform vec4 uSpecEnv;

            out vec4 fragColor;

            vec3 synthFallbackPattern(vec2 uv, float deckIdx, float t, vec4 spec) {
                vec2 p = uv * 2.0 - 1.0;
                float r = length(p);
                float ring = 0.5 + 0.5 * sin(18.0 * r - t * (3.2 + deckIdx * 1.4) - spec.x * 5.0);
                float grid = smoothstep(0.92, 0.99, abs(sin(uv.x * 24.0 * 3.14159))) +
                             smoothstep(0.92, 0.99, abs(sin(uv.y * 14.0 * 3.14159)));
                vec3 palA = vec3(0.08, 0.36, 0.48) * ring + vec3(0.22, 0.74, 0.97) * grid * (0.25 + spec.y);
                vec3 palB = vec3(0.42, 0.12, 0.34) * ring + vec3(0.98, 0.78, 0.18) * grid * (0.25 + spec.z);
                return mix(palA, palB, deckIdx);
            }

            vec3 sampleDeckWithRgbSplit(samplerExternalOES tex, vec2 uv, float loaded, float deckIdx, vec2 splitOff, float t, vec4 spec) {
                if (loaded < 0.5) {
                    vec3 cR = synthFallbackPattern(clamp(uv + splitOff, 0.0, 1.0), deckIdx, t, spec);
                    vec3 cG = synthFallbackPattern(uv, deckIdx, t, spec);
                    vec3 cB = synthFallbackPattern(clamp(uv - splitOff, 0.0, 1.0), deckIdx, t, spec);
                    return vec3(cR.r, cG.g, cB.b);
                }
                float r = texture(tex, clamp(uv + splitOff, 0.001, 0.999)).r;
                float g = texture(tex, clamp(uv, 0.001, 0.999)).g;
                float b = texture(tex, clamp(uv - splitOff, 0.001, 0.999)).b;
                return vec3(r, g, b);
            }

            void main() {
                float xfade = uMixParams.x;
                float lumaBase = uMixParams.y;
                float lumaSoft = uMixParams.z;
                int mode = int(uMixParams.w + 0.5);

                float rgbAmt = uFxAmounts.x;
                float strobeSens = uFxAmounts.y;
                float t = uFxAmounts.z;

                float bass = uSpecEnv.x;
                float mid = uSpecEnv.y;
                float high = uSpecEnv.z;
                float beatPulse = uSpecEnv.w;

                float splitMag = rgbAmt * (0.003 + bass * 0.028 + high * 0.010);
                float angle = t * 1.7 + high * 3.14159;
                vec2 splitVec = vec2(cos(angle), sin(angle)) * splitMag;

                vec3 colA = sampleDeckWithRgbSplit(uDeckA, vUvA, uHasVideo.x, 0.0, splitVec, t, uSpecEnv);
                vec3 colB = sampleDeckWithRgbSplit(uDeckB, vUvB, uHasVideo.y, 1.0, -splitVec, t, uSpecEnv);

                const vec3 LUMA_W = vec3(0.2126, 0.7152, 0.0722);
                float lumB = dot(colB, LUMA_W);
                float dynThresh = clamp(lumaBase - mid * 0.24, 0.02, 0.96);

                vec3 mixed;
                if (mode == 1) {
                    float keyMask = smoothstep(dynThresh - lumaSoft, dynThresh + lumaSoft, lumB);
                    float effMask = clamp(keyMask * smoothstep(0.0, 0.65, xfade * 1.35), 0.0, 1.0);
                    mixed = mix(colA, colB, max(effMask, smoothstep(0.82, 1.0, xfade)));
                } else if (mode == 2) {
                    float invMask = 1.0 - smoothstep(dynThresh - lumaSoft, dynThresh + lumaSoft, lumB);
                    float effMask = clamp(invMask * smoothstep(0.0, 0.65, xfade * 1.35), 0.0, 1.0);
                    mixed = mix(colA, colB, max(effMask, smoothstep(0.82, 1.0, xfade)));
                } else if (mode == 3) {
                    float seam = clamp(xfade + (bass - 0.3) * 0.06, 0.0, 1.0);
                    float edge = smoothstep(seam - 0.012, seam + 0.012, vUvRaw.x);
                    float lineGlow = exp(-abs(vUvRaw.x - seam) * 140.0) * (0.4 + bass * 0.9);
                    mixed = mix(colB, colA, edge) + vec3(0.22, 0.85, 0.98) * lineGlow;
                } else if (mode == 4) {
                    float gA = cos(xfade * 1.5707963);
                    float gB = sin(xfade * 1.5707963);
                    mixed = clamp(colA * gA + colB * gB * (1.0 + mid * 0.25), 0.0, 1.0);
                } else {
                    mixed = mix(colA, colB, xfade);
                }

                float strobeGate = step(0.5, fract(t * 14.0));
                float flash = clamp(beatPulse * strobeSens * (0.55 + 0.45 * strobeGate), 0.0, 0.88);
                vec3 strobeTint = mix(vec3(1.0, 0.98, 0.92), vec3(0.55, 0.92, 1.0), high);
                mixed = mix(mixed, strobeTint, flash);

                fragColor = vec4(mixed, 1.0);
            }
        """
    }
}

class EngineEarVdjStudioView(
    context: Context,
    private val onActivated: () -> Unit = {},
) : LinearLayout(context) {

    private var playerA: MediaPlayer? = null
    private var playerB: MediaPlayer? = null
    private var boundSurfaceA: Surface? = null
    private var boundSurfaceB: Surface? = null
    private var deckAPlaying = false
    private var deckBPlaying = false
    private val hotCuesMsA = IntArray(4) { -1 }
    private val hotCuesMsB = IntArray(4) { -1 }

    private val renderer: VdjGles3VideoMixerRenderer
    private val glStageView: GLSurfaceView
    private var ytWebView: WebView? = null
    private var ytPageLoaded = false

    private val sourceModeBtn: Button
    private val blendModeBtn: Button
    private val reactiveToggleBtn: Button
    private val tapBpmBtn: Button
    private val statusTv: TextView
    private val deckALabelTv: TextView
    private val deckBLabelTv: TextView
    private val deckAPlayBtn: Button
    private val deckBPlayBtn: Button

    private val spectrumTap: (IntArray, EngineEarMidiEngine.AudioBusDiagnosticsSnapshot) -> Unit = { bands16, _ ->
        EngineEarVdjController.ingest16BandSpectrum(bands16)
    }

    init {
        orientation = VERTICAL
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        sourceModeBtn = vdjBtn(EngineEarVdjController.stageSourceMode.label, tf, primary = true) {
            EngineEarVdjController.stageSourceMode = EngineEarVdjController.stageSourceMode.next()
            syncStageSourceVisibility()
        }.apply {
            layoutParams = LayoutParams(0, (38 * d).roundToInt(), 1.15f).apply { rightMargin = (4 * d).roundToInt() }
        }
        blendModeBtn = vdjBtn("FX: ${EngineEarVdjController.blendMode.label}", tf) {
            EngineEarVdjController.blendMode = EngineEarVdjController.blendMode.next()
            updateHeaderLabels()
            pushYouTubeMixState()
        }.apply {
            layoutParams = LayoutParams(0, (38 * d).roundToInt(), 1.15f).apply { rightMargin = (4 * d).roundToInt() }
        }
        reactiveToggleBtn = vdjBtn("⚡ 16-Band: ON", tf) {
            EngineEarVdjController.beatReactiveEnabled = !EngineEarVdjController.beatReactiveEnabled
            updateHeaderLabels()
        }.apply {
            layoutParams = LayoutParams(0, (38 * d).roundToInt(), 0.85f).apply { rightMargin = (4 * d).roundToInt() }
        }
        tapBpmBtn = vdjBtn("TAP ${EngineEarMidiEngine.bpm}", tf) {
            val bpm = EngineEarVdjController.registerTapTempo()
            updateHeaderLabels()
            Toast.makeText(context, "Synced Engine Ear MIDI to $bpm BPM", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LayoutParams(0, (38 * d).roundToInt(), 0.75f)
        }
        topRow.addView(sourceModeBtn)
        topRow.addView(blendModeBtn)
        topRow.addView(reactiveToggleBtn)
        topRow.addView(tapBpmBtn)
        addView(topRow)

        val stageFrame = FrameLayout(context).apply {
            background = SenviaUiChrome.roundedPanel(0xFF050E12.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f * d, 2)
            val pad = (3 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (216 * d).roundToInt()).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }

        renderer = VdjGles3VideoMixerRenderer { sA, sB ->
            post {
                boundSurfaceA = sA
                boundSurfaceB = sB
                runCatching { playerA?.setSurface(sA) }
                runCatching { playerB?.setSurface(sB) }
            }
        }
        glStageView = GLSurfaceView(context).apply {
            setEGLContextClientVersion(3)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        stageFrame.addView(glStageView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val web = buildDualYouTubeWebView()
        ytWebView = web
        stageFrame.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(stageFrame)

        val xfRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * d).roundToInt(), (2 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
        }
        xfRow.addView(TextView(context).apply { typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.PRIMARY_CYAN); text = "DECK A" })
        xfRow.addView(SeekBar(context).apply {
            max = 100
            progress = (EngineEarVdjController.crossfader01 * 100f).roundToInt()
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    EngineEarVdjController.crossfader01 = (p / 100f).coerceIn(0f, 1f)
                    applyDeckAudioGains()
                    pushYouTubeMixState()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })
        xfRow.addView(TextView(context).apply { typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.ACCENT_GOLD); text = "DECK B" })
        addView(xfRow)

        val shaderBox = LinearLayout(context).apply {
            orientation = VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF08171D.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
            setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        shaderBox.addView(macroSliderRow("LUMA KEY", (EngineEarVdjController.lumaKeyBase * 100f).roundToInt(), tf) { p ->
            EngineEarVdjController.lumaKeyBase = (p / 100f).coerceIn(0.02f, 0.98f)
        })
        shaderBox.addView(macroSliderRow("RGB SPLIT", (EngineEarVdjController.rgbSplitAmount * 100f).roundToInt(), tf) { p ->
            EngineEarVdjController.rgbSplitAmount = (p / 100f).coerceIn(0f, 1f)
        })
        shaderBox.addView(macroSliderRow("STROBE", (EngineEarVdjController.strobeSensitivity * 100f).roundToInt(), tf) { p ->
            EngineEarVdjController.strobeSensitivity = (p / 100f).coerceIn(0f, 1f)
        })
        addView(shaderBox)

        val decksRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        deckALabelTv = TextView(context).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "A: Synth Grid (Load MP4 / YT)"
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        deckBLabelTv = TextView(context).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "B: Synth Grid (Load MP4 / YT)"
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        deckAPlayBtn = vdjBtn("▶ PLAY A", tf, primary = true) { toggleDeckPlayback(isDeckA = true) }
        deckBPlayBtn = vdjBtn("▶ PLAY B", tf, primary = true) { toggleDeckPlayback(isDeckA = false) }

        decksRow.addView(
            buildDeckControlColumn(true, deckALabelTv, deckAPlayBtn, SenviaUiChrome.PRIMARY_CYAN, tf),
            LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() },
        )
        decksRow.addView(
            buildDeckControlColumn(false, deckBLabelTv, deckBPlayBtn, SenviaUiChrome.ACCENT_GOLD, tf),
            LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(decksRow)

        statusTv = TextView(context).apply {
            typeface = tf; textSize = 9.4f; setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (2 * d).roundToInt())
            text = "GLES3 OES Mixer Ready • Tap BPM locks Engine Ear 909/303 under video decks"
        }
        addView(statusTv)

        syncStageSourceVisibility()
        updateHeaderLabels()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        EngineEarMidiEngine.setDiagnosticsMonitorActive(true, context)
        EngineEarMidiEngine.registerSynthSpectrumListener(spectrumTap)
        glStageView.onResume()
    }

    override fun onDetachedFromWindow() {
        EngineEarMidiEngine.unregisterSynthSpectrumListener(spectrumTap)
        glStageView.onPause()
        super.onDetachedFromWindow()
    }

    private fun buildDeckControlColumn(
        isDeckA: Boolean,
        titleTv: TextView,
        playBtn: Button,
        accent: Int,
        tf: android.graphics.Typeface,
    ): LinearLayout {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            background = SenviaUiChrome.roundedPanel(0xFF0A1D23.toInt(), accent, 10f * d, 1)
            setPadding((6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt(), (6 * d).roundToInt())
        }
        col.addView(titleTv)

        val transportRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt())
        }
        transportRow.addView(playBtn, LayoutParams(0, (34 * d).roundToInt(), 1f).apply { rightMargin = (3 * d).roundToInt() })
        transportRow.addView(vdjBtn("Load...", tf) { showDeckSourceDialog(isDeckA) }, LayoutParams(0, (34 * d).roundToInt(), 0.9f))
        col.addView(transportRow)

        val cueRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        val cuesLocal = if (isDeckA) hotCuesMsA else hotCuesMsB
        for (cIdx in 0 until 4) {
            val cueBtn = Button(context).apply {
                text = "C${cIdx + 1}"
                typeface = tf; textSize = 8.8f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(0, (5 * d).roundToInt(), 0, (5 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(0xFF0E272E.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                layoutParams = LayoutParams(0, (30 * d).roundToInt(), 1f).apply {
                    if (cIdx < 3) rightMargin = (2 * d).roundToInt()
                }
                setOnClickListener { triggerOrStoreHotCue(isDeckA, cIdx, this) }
                setOnLongClickListener {
                    cuesLocal[cIdx] = -1
                    text = "C${cIdx + 1}"
                    background = SenviaUiChrome.roundedPanel(0xFF0E272E.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                    true
                }
            }
            cueRow.addView(cueBtn)
        }
        col.addView(cueRow)

        col.addView(macroSliderRow("RATE", 50, tf) { p ->
            val rate = (0.75f + (p / 100f) * 0.50f).coerceIn(0.75f, 1.25f)
            if (isDeckA) EngineEarVdjController.deckARate = rate else EngineEarVdjController.deckBRate = rate
            applyDeckPlaybackRate(isDeckA, rate)
        })
        return col
    }

    private fun triggerOrStoreHotCue(isDeckA: Boolean, slot: Int, btn: Button) {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        if (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB) {
            val deckKey = if (isDeckA) "A" else "B"
            ytWebView?.evaluateJavascript("vdjHotCue('$deckKey', $slot);", null)
            btn.text = "●C${slot + 1}"
            btn.background = SenviaUiChrome.roundedPanel(0xFF19454E.toInt(), SenviaUiChrome.ACCENT_GOLD, 8f * d, 2)
            return
        }
        val mp = if (isDeckA) playerA else playerB
        val cues = if (isDeckA) hotCuesMsA else hotCuesMsB
        if (mp == null) return
        if (cues[slot] < 0) {
            cues[slot] = runCatching { mp.currentPosition }.getOrDefault(0)
            btn.text = "●C${slot + 1}"
            btn.background = SenviaUiChrome.roundedPanel(0xFF19454E.toInt(), SenviaUiChrome.ACCENT_GOLD, 8f * d, 2)
        } else {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    mp.seekTo(cues[slot].toLong(), MediaPlayer.SEEK_CLOSEST)
                } else {
                    mp.seekTo(cues[slot])
                }
            }
        }
    }

    private fun showDeckSourceDialog(isDeckA: Boolean) {
        val deckTag = if (isDeckA) "Deck A" else "Deck B"
        val options = arrayOf(
            "🎬 Load Local Video (.mp4 / .webm / .mkv)",
            "📺 Load YouTube / YouTube Music URL or ID",
        )
        AlertDialog.Builder(context)
            .setTitle("$deckTag Media Source")
            .setItems(options) { _, which ->
                if (which == 0) showLocalVideoPicker(isDeckA) else showYouTubeUrlPrompt(isDeckA)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showLocalVideoPicker(isDeckA: Boolean) {
        val files = EngineEarVdjController.scanLocalVideoFiles(context)
        if (files.isEmpty()) {
            Toast.makeText(context, "No video files found in Senvia/Media/Video, Movies, or Download", Toast.LENGTH_LONG).show()
            return
        }
        val labels = files.map { "${it.name} (${it.length() / 1024} KB)" }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle(if (isDeckA) "Load Local Video -> Deck A" else "Load Local Video -> Deck B")
            .setItems(labels) { _, idx ->
                EngineEarVdjController.stageSourceMode = EngineEarVdjController.StageSourceMode.GLES_LOCAL_DECKS
                syncStageSourceVisibility()
                loadLocalFileIntoDeck(isDeckA, files[idx])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadLocalFileIntoDeck(isDeckA: Boolean, file: File) {
        runCatching {
            val prev = if (isDeckA) playerA else playerB
            runCatching { prev?.stop(); prev?.release() }

            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                setDataSource(file.absolutePath)
                isLooping = true
                val surf = if (isDeckA) boundSurfaceA else boundSurfaceB
                if (surf != null) setSurface(surf)
                prepare()
                start()
            }
            if (isDeckA) {
                playerA = mp; deckAPlaying = true; renderer.deckAHasVideo = true
                deckALabelTv.text = "A: ${file.name}"; deckAPlayBtn.text = "■ PAUSE A"
            } else {
                playerB = mp; deckBPlaying = true; renderer.deckBHasVideo = true
                deckBLabelTv.text = "B: ${file.name}"; deckBPlayBtn.text = "■ PAUSE B"
            }
            applyDeckAudioGains()
            onActivated()
            statusTv.text = "Streaming ${file.name} -> GLES3 OES Texture (${EngineEarVdjController.blendMode.label})"
        }.onFailure { err ->
            Toast.makeText(context, "Video load error: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showYouTubeUrlPrompt(isDeckA: Boolean) {
        val tf = SenviaPreferences.activeTypeface(context)
        val input = EditText(context).apply {
            typeface = tf; textSize = 11.5f
            hint = "Paste youtube.com, music.youtube.com, or 11-char ID"
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }
        AlertDialog.Builder(context)
            .setTitle(if (isDeckA) "Deck A — YouTube / YT Music" else "Deck B — YouTube / YT Music")
            .setView(input)
            .setPositiveButton("Cue Track") { _, _ ->
                val vid = EngineEarVdjController.extractYouTubeVideoId(input.text?.toString().orEmpty())
                if (vid == null) {
                    Toast.makeText(context, "Could not parse 11-char YouTube Video ID", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                EngineEarVdjController.stageSourceMode = EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB
                syncStageSourceVisibility()
                ensureYouTubeStageLoaded()
                val deckKey = if (isDeckA) "A" else "B"
                ytWebView?.postDelayed({
                    ytWebView?.evaluateJavascript("vdjLoadVideo('$deckKey', '$vid');", null)
                    pushYouTubeMixState()
                }, 250L)
                if (isDeckA) {
                    deckALabelTv.text = "A: YT [$vid]"; deckAPlaying = true; deckAPlayBtn.text = "■ PAUSE A"
                } else {
                    deckBLabelTv.text = "B: YT [$vid]"; deckBPlaying = true; deckBPlayBtn.text = "■ PAUSE B"
                }
                onActivated()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toggleDeckPlayback(isDeckA: Boolean) {
        if (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB) {
            ensureYouTubeStageLoaded()
            val nowPlaying = if (isDeckA) !deckAPlaying else !deckBPlaying
            if (isDeckA) {
                deckAPlaying = nowPlaying; deckAPlayBtn.text = if (nowPlaying) "■ PAUSE A" else "▶ PLAY A"
            } else {
                deckBPlaying = nowPlaying; deckBPlayBtn.text = if (nowPlaying) "■ PAUSE B" else "▶ PLAY B"
            }
            val deckKey = if (isDeckA) "A" else "B"
            ytWebView?.evaluateJavascript("vdjSetPlaying('$deckKey', $nowPlaying);", null)
            if (nowPlaying) onActivated()
            return
        }
        val mp = if (isDeckA) playerA else playerB
        if (mp == null) {
            showDeckSourceDialog(isDeckA)
            return
        }
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                if (isDeckA) { deckAPlaying = false; deckAPlayBtn.text = "▶ PLAY A" }
                else { deckBPlaying = false; deckBPlayBtn.text = "▶ PLAY B" }
            } else {
                mp.start()
                applyDeckAudioGains()
                if (isDeckA) { deckAPlaying = true; deckAPlayBtn.text = "■ PAUSE A" }
                else { deckBPlaying = true; deckBPlayBtn.text = "■ PAUSE B" }
                onActivated()
            }
        }
    }

    private fun applyDeckAudioGains() {
        val (gA, gB) = EngineEarVdjController.equalPowerGains()
        runCatching { playerA?.setVolume(gA, gA) }
        runCatching { playerB?.setVolume(gB, gB) }
    }

    private fun applyDeckPlaybackRate(isDeckA: Boolean, rate: Float) {
        if (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB) {
            val stepped = when {
                rate < 0.88f -> 0.75f
                rate > 1.12f -> 1.25f
                else -> 1.0f
            }
            val deckKey = if (isDeckA) "A" else "B"
            ytWebView?.evaluateJavascript("vdjSetRate('$deckKey', $stepped);", null)
            return
        }
        val mp = if (isDeckA) playerA else playerB ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                if (mp.isPlaying) mp.playbackParams = PlaybackParams().setSpeed(rate).setPitch(rate)
            }
        }
    }

    private fun syncStageSourceVisibility() {
        val isYt = (EngineEarVdjController.stageSourceMode == EngineEarVdjController.StageSourceMode.YOUTUBE_DUAL_WEB)
        glStageView.visibility = if (isYt) View.GONE else View.VISIBLE
        ytWebView?.visibility = if (isYt) View.VISIBLE else View.GONE
        if (isYt) ensureYouTubeStageLoaded()
        sourceModeBtn.text = EngineEarVdjController.stageSourceMode.label
    }

    private fun updateHeaderLabels() {
        blendModeBtn.text = "FX: ${EngineEarVdjController.blendMode.label}"
        reactiveToggleBtn.text = if (EngineEarVdjController.beatReactiveEnabled) "⚡ 16-Band: ON" else "⚡ 16-Band: OFF"
        tapBpmBtn.text = "TAP ${EngineEarMidiEngine.bpm}"
    }

    private fun pushYouTubeMixState() {
        if (!ytPageLoaded) return
        val (gA, gB) = EngineEarVdjController.equalPowerGains()
        val volA = (gA * 100f).roundToInt().coerceIn(0, 100)
        val volB = (gB * 100f).roundToInt().coerceIn(0, 100)
        val xfade = String.format(Locale.US, "%.3f", EngineEarVdjController.crossfader01)
        ytWebView?.evaluateJavascript("vdjSetMix($volA, $volB, $xfade);", null)
    }

    @Suppress("SetJavaScriptEnabled")
    private fun buildDualYouTubeWebView(): WebView {
        return WebView(context).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webChromeClient = WebChromeClient()
            addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun onYtDeckStatus(deck: String, msg: String) {
                        post { statusTv.text = "YT Deck $deck: $msg" }
                    }
                },
                "SenviaVdjBridge",
            )
            visibility = View.GONE
        }
    }

    private fun ensureYouTubeStageLoaded() {
        if (ytPageLoaded) return
        ytPageLoaded = true
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
            <style>
              html, body { margin:0; padding:0; width:100%; height:100%; background:#050E12; overflow:hidden; }
              #stage { display:flex; flex-direction:row; width:100%; height:100%; align-items:center; justify-content:space-between; }
              .deckWrap { width:49.5%; height:100%; min-width:200px; min-height:200px; position:relative; transition:opacity 80ms linear; }
              iframe { width:100%; height:100%; border:0; }
            </style>
            </head>
            <body>
            <div id="stage">
              <div id="wrapA" class="deckWrap"><div id="ytA"></div></div>
              <div id="wrapB" class="deckWrap"><div id="ytB"></div></div>
            </div>
            <script>
              var pA = null, pB = null, cuesA = [-1,-1,-1,-1], cuesB = [-1,-1,-1,-1];
              var tag = document.createElement('script');
              tag.src = "https://www.youtube.com/iframe_api";
              document.head.appendChild(tag);

              function onYouTubeIframeAPIReady() {
                pA = new YT.Player('ytA', {
                  height: '100%', width: '100%',
                  playerVars: { playsinline: 1, controls: 1, rel: 0, modestbranding: 1, origin: 'https://senvia.local' },
                  events: {
                    onReady: function() { notify('A', 'Ready'); },
                    onError: function(e) { notify('A', 'Embed restricted (code ' + e.data + ') — pick alternate mix'); }
                  }
                });
                pB = new YT.Player('ytB', {
                  height: '100%', width: '100%',
                  playerVars: { playsinline: 1, controls: 1, rel: 0, modestbranding: 1, origin: 'https://senvia.local' },
                  events: {
                    onReady: function() { notify('B', 'Ready'); },
                    onError: function(e) { notify('B', 'Embed restricted (code ' + e.data + ') — pick alternate mix'); }
                  }
                });
              }
              function notify(d, m) { if (window.SenviaVdjBridge) window.SenviaVdjBridge.onYtDeckStatus(d, m); }
              function vdjLoadVideo(d, id) {
                var p = (d === 'A') ? pA : pB;
                if (p && p.loadVideoById) { p.loadVideoById(id); notify(d, 'Playing ' + id); }
              }
              function vdjSetPlaying(d, on) {
                var p = (d === 'A') ? pA : pB;
                if (!p) return;
                if (on && p.playVideo) p.playVideo();
                else if (!on && p.pauseVideo) p.pauseVideo();
              }
              function vdjSetMix(volA, volB, xf) {
                if (pA && pA.setVolume) pA.setVolume(volA);
                if (pB && pB.setVolume) pB.setVolume(volB);
                document.getElementById('wrapA').style.opacity = (0.35 + (1.0 - xf) * 0.65).toFixed(2);
                document.getElementById('wrapB').style.opacity = (0.35 + xf * 0.65).toFixed(2);
              }
              function vdjSetRate(d, r) {
                var p = (d === 'A') ? pA : pB;
                if (p && p.setPlaybackRate) p.setPlaybackRate(r);
              }
              function vdjHotCue(d, idx) {
                var p = (d === 'A') ? pA : pB;
                var arr = (d === 'A') ? cuesA : cuesB;
                if (!p || !p.getCurrentTime) return;
                if (arr[idx] < 0) arr[idx] = p.getCurrentTime();
                else p.seekTo(arr[idx], true);
              }
            </script>
            </body>
            </html>
        """.trimIndent()
        ytWebView?.loadDataWithBaseURL("https://senvia.local", html, "text/html", "UTF-8", null)
    }

    private fun macroSliderRow(lbl: String, initVal: Int, tf: android.graphics.Typeface, onChange: (Int) -> Unit): LinearLayout {
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                typeface = tf; textSize = 9.2f; setTextColor(SenviaUiChrome.MUTED_SLATE); text = lbl.padEnd(9)
            })
            addView(SeekBar(context).apply {
                max = 100; progress = initVal.coerceIn(0, 100)
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) onChange(p)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            })
        }
    }

    private fun vdjBtn(lbl: String, tf: android.graphics.Typeface, primary: Boolean = false, onClick: () -> Unit): Button {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        return Button(context).apply {
            text = lbl; typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (primary) 0xFF143C44.toInt() else 0xFF0E252B.toInt(),
                if (primary) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                10f * d,
                if (primary) 2 else 1,
            )
            setTextColor(if (primary) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.ACCENT_GOLD)
            setOnClickListener { onClick() }
        }
    }
}
KTEOF

python3 - "$ENGINE_KT" "$TMP_VDJ_BODY" <<'PYEOF'
import sys, pathlib

engine_path = pathlib.Path(sys.argv[1])
payload_path = pathlib.Path(sys.argv[2])

engine_text = engine_path.read_text(encoding="utf-8")
if "object EngineEarVdjController" in engine_text and "class EngineEarVdjStudioView" in engine_text:
    print("      VDJ classes already co-located in", engine_path.name)
    sys.exit(0)

raw_imports, vdj_body = payload_path.read_text(encoding="utf-8").split("---VDJ_BODY_SPLIT---", 1)
needed_imports = {line.strip() for line in raw_imports.splitlines() if line.strip().startswith("import ")}

pkg_line = ""
imports_seen = set(needed_imports)
body_lines = []
in_hdr = True

for line in engine_text.splitlines():
    s = line.strip()
    if in_hdr:
        if s.startswith("package "):
            pkg_line = s
            continue
        if s.startswith("import "):
            imports_seen.add(s)
            continue
        if s == "":
            continue
        in_hdr = False
    body_lines.append(line)

merged = [pkg_line, ""] + sorted(imports_seen) + [""] + body_lines + ["", vdj_body.strip(), ""]
engine_path.write_text("\n".join(merged), encoding="utf-8")
print("      Co-located VDJ classes cleanly into", engine_path.name)
PYEOF
rm -f "$TMP_VDJ_BODY"

# ------------------------------------------------------------------------------
# Step 3: Hook StudioFocusMode.VDJ_DECKS into EngineEarMidiWorkstationView.kt
# ------------------------------------------------------------------------------
echo "[3/3] Wiring VDJ_DECKS focus tab into $(basename "$WORKSTATION_KT")..."
python3 - "$WORKSTATION_KT" <<'PYEOF'
import sys, pathlib

ws_path = pathlib.Path(sys.argv[1])
src = ws_path.read_text(encoding="utf-8")

if "VDJ_DECKS(" in src and "vdjStudioView" in src:
    print("      VDJ_DECKS already wired in", ws_path.name)
    sys.exit(0)

# Ensure cross-directory package visibility if EngineEarMidiWorkstationView uses a subpackage
pkg_line = next((l.strip() for l in src.splitlines() if l.strip().startswith("package ")), "")
if pkg_line and pkg_line != "package com.senvia.workspace.audio":
    if "import com.senvia.workspace.audio.EngineEarVdjStudioView" not in src:
        src = src.replace(pkg_line, pkg_line + "\n\nimport com.senvia.workspace.audio.EngineEarVdjStudioView", 1)

enum_anchor = 'FULL_STUDIO("🎛 Full Studio"),'
if enum_anchor not in src:
    raise SystemExit("[FATAL] Could not find FULL_STUDIO enum anchor in " + str(ws_path))
src = src.replace(enum_anchor, enum_anchor + '\n        VDJ_DECKS("🎬 VDJ Decks"),', 1)

field_anchor = "private lateinit var lowerDrumAndSeqRow: LinearLayout"
if field_anchor not in src:
    raise SystemExit("[FATAL] Could not find lowerDrumAndSeqRow field anchor in " + str(ws_path))
src = src.replace(field_anchor, field_anchor + "\n    private lateinit var vdjStudioView: EngineEarVdjStudioView", 1)

mount_anchor = "addView(topTransportRow)"
if mount_anchor not in src:
    raise SystemExit("[FATAL] Could not find addView(topTransportRow) anchor in " + str(ws_path))
vdj_mount_block = """addView(topTransportRow)

        vdjStudioView = EngineEarVdjStudioView(context, onActivated).apply {
            visibility = View.GONE
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        addView(vdjStudioView)"""
src = src.replace(mount_anchor, vdj_mount_block, 1)

vis_anchor = "if (::drumSectionContainer.isInitialized && ::synthSectionContainer.isInitialized) {"
if vis_anchor not in src:
    raise SystemExit("[FATAL] Could not find applyStudioFocusVisibility container check in " + str(ws_path))

vdj_vis_patch = """if (::vdjStudioView.isInitialized) {
            vdjStudioView.visibility = if (studioFocusMode == StudioFocusMode.VDJ_DECKS) View.VISIBLE else View.GONE
        }
        if (::lowerDrumAndSeqRow.isInitialized) {
            lowerDrumAndSeqRow.visibility = if (studioFocusMode == StudioFocusMode.VDJ_DECKS) View.GONE else View.VISIBLE
        }
        if (::arpCutoffDrawerToggleBtn.isInitialized) {
            val isVdj = (studioFocusMode == StudioFocusMode.VDJ_DECKS)
            arpCutoffDrawerToggleBtn.visibility = if (isVdj) View.GONE else View.VISIBLE
            if (isVdj && ::arpCutoffDrawerContainer.isInitialized) arpCutoffDrawerContainer.visibility = View.GONE
        }
        """ + vis_anchor + """
            val isVdjMode = (studioFocusMode == StudioFocusMode.VDJ_DECKS)"""

src = src.replace(vis_anchor, vdj_vis_patch, 1)
src = src.replace(
    "val hideSynth = (studioFocusMode == StudioFocusMode.DRUM_FOCUS)",
    "val hideSynth = (studioFocusMode == StudioFocusMode.DRUM_FOCUS || isVdjMode)",
    1,
)
src = src.replace(
    "val hideDrums = (studioFocusMode == StudioFocusMode.SYNTH_KEYS_FOCUS)",
    "val hideDrums = (studioFocusMode == StudioFocusMode.SYNTH_KEYS_FOCUS || isVdjMode)",
    1,
)
src = src.replace(
    "drumSectionContainer.visibility = if (studioFocusMode == StudioFocusMode.SYNTH_KEYS_FOCUS) View.GONE else View.VISIBLE",
    "drumSectionContainer.visibility = if (studioFocusMode == StudioFocusMode.SYNTH_KEYS_FOCUS || isVdjMode) View.GONE else View.VISIBLE",
)
src = src.replace(
    "synthSectionContainer.visibility = if (studioFocusMode == StudioFocusMode.DRUM_FOCUS) View.GONE else View.VISIBLE",
    "synthSectionContainer.visibility = if (studioFocusMode == StudioFocusMode.DRUM_FOCUS || isVdjMode) View.GONE else View.VISIBLE",
)
src = src.replace(
    "synthKeyboardFxContainer.visibility = if (studioFocusMode == StudioFocusMode.DRUM_FOCUS) View.GONE else View.VISIBLE",
    "synthKeyboardFxContainer.visibility = if (studioFocusMode == StudioFocusMode.DRUM_FOCUS || isVdjMode) View.GONE else View.VISIBLE",
)

ws_path.write_text(src, encoding="utf-8")
print("      Wired StudioFocusMode.VDJ_DECKS cleanly into", ws_path.name)
PYEOF

# ------------------------------------------------------------------------------
# Gate 1 (.kt File Count <= 180 in SenviaShellApp) & Gate 2 (verify_local.sh)
# ------------------------------------------------------------------------------
FINAL_APP_KT="$(count_kt_files "$SHELL_APP_ROOT")"
FINAL_REPO_KT="$(count_kt_files "$PROJECT_ROOT")"
DELTA=$((FINAL_APP_KT - BASELINE_APP_KT))

echo "=================================================================="
echo " Gate 1 File Budget Audit (SenviaShellApp)"
echo "   Baseline .kt: ${BASELINE_APP_KT}"
echo "   Final .kt:    ${FINAL_APP_KT} (Delta: ${DELTA})"
echo "   Total Repo:   ${FINAL_REPO_KT}"
echo "   Ceiling:      ${MAX_KT_LIMIT}"
echo "=================================================================="

if (( FINAL_APP_KT > MAX_KT_LIMIT )); then
  echo "[FAIL] Gate 1 exceeded in SenviaShellApp: ${FINAL_APP_KT} > ${MAX_KT_LIMIT}" >&2
  exit 2
fi
echo "[PASS] Gate 1 satisfied (${FINAL_APP_KT} <= ${MAX_KT_LIMIT} .kt files)."

VERIFY_SCRIPT="$(find "$PROJECT_ROOT" -maxdepth 4 -name "verify_local.sh" -print | head -n 1)"
if [[ -n "$VERIFY_SCRIPT" && -x "$VERIFY_SCRIPT" ]]; then
  echo "[Gate 2] Running ${VERIFY_SCRIPT}..."
  (cd "$(dirname "$VERIFY_SCRIPT")" && ./verify_local.sh)
else
  echo "[INFO] Run '(cd \"$SHELL_APP_ROOT\" && ./gradlew --no-daemon assembleDebug)' to verify compile."
fi