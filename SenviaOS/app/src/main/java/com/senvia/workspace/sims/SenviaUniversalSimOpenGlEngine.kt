package com.senvia.workspace.sims

import android.content.Context
import com.senvia.workspace.config.SenviaHardwareProfileManager
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared Zero-GC Hardware OpenGL ES 2.0 Batch Engine (`SimGlBatchRenderer`):
 *
 * Provides direct-NIO buffered GLSL ES 2.0 rendering across all SenviaOS 3D Simulators & CAD Studios:
 *   - `GL_TRIANGLES` Opaque (`GL_DEPTH_TEST` + depth write ON) & Translucent (`GL_DEPTH_TEST` + depth write OFF)
 *   - Hemispheric + Directional Sun/Moon Blinn-Phong lighting + Dual Dynamic Point Lights (`uPointPosA/B`, `uPointColA/B`)
 *   - Optional Animated Underwater GLSL Solar Caustics (`uCausticGain`, `uSimTime`) & Distance Fog (`uFogColor`)
 *   - `GL_LINES` 3D Vector / Wireframe / Streamline / Laser / Toolpath batching
 *   - `GL_POINTS` Perspective-Scaled Catchlight Point-Sprites (stars, tracers, flares, bubbles, droplets)
 */
class SimGlBatchRenderer(
    maxOpaqueVerts: Int = 72000,
    maxTransVerts: Int = 26000,
    maxLineVerts: Int = 14000,
    maxPointVerts: Int = 3600,
) {
    companion object {
        private const val LIT_FLOATS = 10   // pos(3), normal(3), rgba(4)
        private const val LINE_FLOATS = 7   // pos(3), rgba(4)
        private const val POINT_FLOATS = 8  // pos(3), rgba(4), sizePx(1)

        private const val LIT_VS = """
            uniform mat4 uVPMatrix;

            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec4 aColor;

            varying vec3 vWorldPos;
            varying vec3 vNormal;
            varying vec4 vBaseColor;

            void main() {
                gl_Position = uVPMatrix * vec4(aPos, 1.0);
                vWorldPos = aPos;
                vNormal = aNormal;
                vBaseColor = aColor;
            }
        """

        private const val LIT_FS = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif

            uniform vec3 uSunDir;
            uniform vec3 uEyePos;
            uniform float uAmbientBase;
            uniform float uSpecGain;
            uniform vec3 uPointPosA;
            uniform vec3 uPointColA;
            uniform float uPointRangeA;
            uniform vec3 uPointPosB;
            uniform vec3 uPointColB;
            uniform float uPointRangeB;
            uniform vec3 uFogColor;
            uniform float uFogStart;
            uniform float uFogSpan;
            uniform float uMaxFog;
            uniform float uCausticGain;
            uniform float uSimTime;

            varying vec3 vWorldPos;
            varying vec3 vNormal;
            varying vec4 vBaseColor;

            vec3 acesFilm(vec3 x) {
                return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
            }

            void main() {
                vec3 N = vNormal / max(length(vNormal), 0.0001);
                vec3 L = uSunDir / max(length(uSunDir), 0.0001);
                vec3 toEye = uEyePos - vWorldPos;
                float dist = length(toEye);
                vec3 V = toEye / max(dist, 0.0001);
                vec3 H = (L + V) / max(length(L + V), 0.0001);

                float ndotl = max(dot(N, L), 0.0);
                float wrapDiff = max((dot(N, L) + 0.28) / 1.28, 0.0);
                vec3 skyBounce = mix(vec3(0.32, 0.28, 0.24), vec3(0.76, 0.88, 1.04), 0.5 + 0.5 * clamp(N.y, -1.0, 1.0));
                vec3 diffLight = skyBounce * uAmbientBase + vec3(1.0, 0.98, 0.94) * ((1.0 - uAmbientBase * 0.55) * mix(ndotl, wrapDiff, 0.28));

                vec3 dynLight = vec3(0.0);
                if (uPointRangeA > 0.1) {
                    vec3 dA = uPointPosA - vWorldPos;
                    float lenA = length(dA);
                    if (lenA < uPointRangeA) {
                        float fallA = 1.0 - lenA / uPointRangeA;
                        float attA = fallA * fallA * 1.45;
                        float nla = max(dot(N, dA / max(lenA, 0.0001)), 0.0);
                        dynLight += uPointColA * (attA * nla);
                    }
                }
                if (uPointRangeB > 0.1) {
                    vec3 dB = uPointPosB - vWorldPos;
                    float lenB = length(dB);
                    if (lenB < uPointRangeB) {
                        float fallB = 1.0 - lenB / uPointRangeB;
                        float attB = fallB * fallB * 1.45;
                        float nlb = max(dot(N, dB / max(lenB, 0.0001)), 0.0);
                        dynLight += uPointColB * (attB * nlb);
                    }
                }
                if (uCausticGain > 0.01) {
                    float c1 = sin(vWorldPos.x * 0.55 + uSimTime * 1.9) * cos(vWorldPos.z * 0.48 - uSimTime * 1.5);
                    float c2 = sin((vWorldPos.x + vWorldPos.z) * 0.37 - uSimTime * 2.3);
                    float caus = max(0.0, c1 + 0.5 * c2) * uCausticGain * max(0.15, N.y);
                    dynLight += vec3(0.24, 0.74, 0.90) * caus;
                }

                float opMask = smoothstep(0.55, 0.96, vBaseColor.a);
                // Stage 132: Distance-adaptive Specular Anti-Aliasing & Dual-Lobe Clearcoat/Sheen + Hemisphere GI
                float distAa = clamp(dist / max(uFogSpan * 0.45, 22.0), 0.0, 1.0);
                float ndoth = max(dot(N, H), 0.0);
                float specTight = pow(ndoth, mix(44.0, 14.0, distAa)) * (1.0 - 0.45 * distAa);
                float specBroad = pow(ndoth, 11.0) * 0.34;
                float spec = (specTight * 0.85 + specBroad) * uSpecGain * opMask;
                float ndotv = max(dot(N, V), 0.0);
                float fresnel = pow(1.0 - ndotv, 4.0) * (0.14 + 0.32 * (1.0 - vBaseColor.a)) * opMask * (1.0 - 0.35 * distAa);
                vec3 rimCol = mix(uFogColor, vec3(1.0, 0.98, 0.94), 0.38) * fresnel;
                // Subtle warm/cool back-fill GI so shadowed aircraft bellies, chassis & hulls show crisp 3D form
                float backFill = max(dot(N, -L), 0.0) * 0.14 * uAmbientBase;

                vec3 linearRgb = vBaseColor.rgb * (diffLight + dynLight + vec3(backFill)) + vec3(spec) + rimCol;
                // Beer-Lambert exponential height-modulated optical depth + Schlick forward-scattering Mie phase (k=0.60)
                float relH = clamp((vWorldPos.y - uEyePos.y) * 0.0032, -0.45, 0.90);
                float heightDensity = exp(-relH);
                float optDepth = (max(dist - uFogStart, 0.0) / max(uFogSpan * 0.52, 1.0)) * heightDensity;
                float fogF = clamp(1.0 - exp(-optDepth), 0.0, uMaxFog);
                float cosTheta = clamp(dot(-V, L), -1.0, 1.0);
                float schlickK = 0.60;
                float denom = max(1.0 - schlickK * cosTheta, 0.18);
                float phaseMie = clamp(((1.0 - schlickK * schlickK) / (4.0 * 3.14159 * denom * denom)) * 0.52, 0.0, 0.42);
                vec3 multiScatterFog = uFogColor * (0.94 + 0.10 * clamp(N.y * 0.5 + 0.5, 0.0, 1.0));
                vec3 fogTarget = mix(multiScatterFog, vec3(1.0, 0.92, 0.76), phaseMie);
                vec3 finalRgb = acesFilm(mix(linearRgb, fogTarget, fogF));
                gl_FragColor = vec4(finalRgb, vBaseColor.a);
            }
        """

        private const val LINE_VS = """
            uniform mat4 uVPMatrix;
            attribute vec3 aPos;
            attribute vec4 aColor;
            varying vec4 vColor;

            void main() {
                gl_Position = uVPMatrix * vec4(aPos, 1.0);
                vColor = aColor;
            }
        """

        private const val LINE_FS = """
            precision mediump float;
            varying vec4 vColor;

            void main() {
                gl_FragColor = vColor;
            }
        """

        private const val POINT_VS = """
            uniform mat4 uVPMatrix;
            attribute vec3 aPos;
            attribute vec4 aColor;
            attribute float aSize;
            varying vec4 vColor;

            void main() {
                gl_Position = uVPMatrix * vec4(aPos, 1.0);
                float wDist = max(gl_Position.w, 1.5);
                gl_PointSize = clamp(aSize * (18.0 / wDist), 1.6, 22.0);
                vColor = aColor;
            }
        """

        private const val POINT_FS = """
            precision mediump float;
            varying vec4 vColor;

            void main() {
                vec2 uv = gl_PointCoord * 2.0 - 1.0;
                float r2 = dot(uv, uv);
                if (r2 > 1.0) discard;
                float core = exp(-r2 * 3.2);
                vec3 rgb = clamp(vColor.rgb * (0.58 + 0.65 * core) + vec3(core * 0.25), 0.0, 1.0);
                float alpha = vColor.a * smoothstep(1.0, 0.45, r2);
                gl_FragColor = vec4(rgb, alpha);
            }
        """
    }

    private var capOpaque: Int = maxOpaqueVerts
    private var capTrans: Int = maxTransVerts
    private var capLines: Int = maxLineVerts
    private var capPoints: Int = maxPointVerts

    private var opaqueArr = FloatArray(capOpaque * LIT_FLOATS)
    private var transArr = FloatArray(capTrans * LIT_FLOATS)
    private var lineArr = FloatArray(capLines * LINE_FLOATS)
    private var pointArr = FloatArray(capPoints * POINT_FLOATS)

    private var opaqueBuf: FloatBuffer = ByteBuffer.allocateDirect(opaqueArr.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var transBuf: FloatBuffer = ByteBuffer.allocateDirect(transArr.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var lineBuf: FloatBuffer = ByteBuffer.allocateDirect(lineArr.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var pointBuf: FloatBuffer = ByteBuffer.allocateDirect(pointArr.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()

    var opaqueCount: Int = 0
        private set
    var transCount: Int = 0
        private set
    var lineCount: Int = 0
        private set
    var pointCount: Int = 0
        private set

    private var litProg: Int = 0
    private var lineProg: Int = 0
    private var pointProg: Int = 0

    // Per-frame lighting & atmospheric uniforms
    var sunDirX: Float = 0.35f
    var sunDirY: Float = 0.82f
    var sunDirZ: Float = 0.45f
    var eyeX: Float = 0f
    var eyeY: Float = 5f
    var eyeZ: Float = 15f
    var ambientBase: Float = 0.38f
    var specGain: Float = 0.24f

    var fogR: Float = 0.45f
    var fogG: Float = 0.65f
    var fogB: Float = 0.85f
    var fogStart: Float = 90f
    var fogSpan: Float = 450f
    var maxFog: Float = 0.55f

    var causticGain: Float = 0f
    var simTimeSec: Float = 0f

    var pointPosAX: Float = 0f; var pointPosAY: Float = 0f; var pointPosAZ: Float = 0f
    var pointColAR: Float = 0f; var pointColAG: Float = 0f; var pointColAB: Float = 0f
    var pointRangeA: Float = 0f

    var pointPosBX: Float = 0f; var pointPosBY: Float = 0f; var pointPosBZ: Float = 0f
    var pointColBR: Float = 0f; var pointColBG: Float = 0f; var pointColBB: Float = 0f
    var pointRangeB: Float = 0f

    fun initGlPrograms() {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        litProg = linkProgram(LIT_VS, LIT_FS)
        lineProg = linkProgram(LINE_VS, LINE_FS)
        pointProg = linkProgram(POINT_VS, POINT_FS)
    }

    fun isReady(): Boolean = litProg != 0 && lineProg != 0 && pointProg != 0

    var vOffX: Float = 0f
    var vOffY: Float = 0f
    var vOffZ: Float = 0f

    fun beginFrame() {
        opaqueCount = 0
        transCount = 0
        lineCount = 0
        pointCount = 0
        pointRangeA = 0f
        pointRangeB = 0f
        causticGain = 0f
        vOffX = 0f; vOffY = 0f; vOffZ = 0f
    }

    fun setPointLightA(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, range: Float) {
        pointPosAX = x; pointPosAY = y; pointPosAZ = z
        pointColAR = r; pointColAG = g; pointColAB = b
        pointRangeA = range
    }

    fun setPointLightB(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, range: Float) {
        pointPosBX = x; pointPosBY = y; pointPosBZ = z
        pointColBR = r; pointColBG = g; pointColBB = b
        pointRangeB = range
    }

    fun pushLitVert(
        opaque: Boolean,
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        argb: Int,
    ) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        val idx = if (opaque) opaqueCount else transCount
        val cap = if (opaque) capOpaque else capTrans
        if (idx >= cap) {
            val hardMax = if (opaque) 680_000 else 220_000
            if (cap >= hardMax) return
            val newCap = kotlin.math.min(hardMax, kotlin.math.max(cap * 2, idx + 4096))
            if (opaque) {
                opaqueArr = opaqueArr.copyOf(newCap * LIT_FLOATS)
                opaqueBuf = ByteBuffer.allocateDirect(opaqueArr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                capOpaque = newCap
            } else {
                transArr = transArr.copyOf(newCap * LIT_FLOATS)
                transBuf = ByteBuffer.allocateDirect(transArr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                capTrans = newCap
            }
        }
        val arr = if (opaque) opaqueArr else transArr
        val o = idx * LIT_FLOATS
        arr[o] = x + vOffX; arr[o + 1] = y + vOffY; arr[o + 2] = z + vOffZ
        arr[o + 3] = nx; arr[o + 4] = ny; arr[o + 5] = nz
        arr[o + 6] = ((argb ushr 16) and 0xFF) / 255.0f
        arr[o + 7] = ((argb ushr 8) and 0xFF) / 255.0f
        arr[o + 8] = (argb and 0xFF) / 255.0f
        arr[o + 9] = if (opaque) 1.0f else ((argb ushr 24) and 0xFF) / 255.0f
        if (opaque) opaqueCount = idx + 1 else transCount = idx + 1
    }

    fun pushTri(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
        nx /= len; ny /= len; nz /= len
        pushLitVert(opaque, ax, ay, az, nx, ny, nz, ca)
        pushLitVert(opaque, bx, by, bz, nx, ny, nz, cb)
        pushLitVert(opaque, cx, cy, cz, nx, ny, nz, cc)
    }

    fun pushTriExplicitNormal(
        opaque: Boolean,
        nx: Float, ny: Float, nz: Float,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
    ) {
        pushLitVert(opaque, ax, ay, az, nx, ny, nz, ca)
        pushLitVert(opaque, bx, by, bz, nx, ny, nz, cb)
        pushLitVert(opaque, cx, cy, cz, nx, ny, nz, cc)
    }

    /**
     * Phase 2 OpenGL ES 2.0 Hot-Swap CAD Asset Renderer: pushes any compiled Wavefront `.obj` mesh
     * into the hardware lit triangle batch in an arbitrary world pose `(pos, right, up, fwd)`.
     */
    fun pushCompiledCadAsset(
        asset: com.senvia.workspace.cad.CompiledCadPhysicsAsset,
        worldX: Float, worldY: Float, worldZ: Float,
        rightX: Float, rightY: Float, rightZ: Float,
        upX: Float, upY: Float, upZ: Float,
        fwdX: Float, fwdY: Float, fwdZ: Float,
        renderScaleOverride: Float,
    ) {
        val mesh = asset.mesh
        val verts = mesh.verticesXYZ
        val tris = mesh.triIndices
        val fNorms = mesh.faceNormalsXYZ
        val tCount = kotlin.math.min(mesh.triangleCount, 3200)
        val vCount = mesh.vertexCount
        val sc = renderScaleOverride.coerceAtLeast(0.05f)
        val col = asset.material.previewArgb
        for (t in 0 until tCount) {
            val ia = tris[t * 3]; val ib = tris[t * 3 + 1]; val ic = tris[t * 3 + 2]
            if (ia < 0 || ib < 0 || ic < 0 || ia >= vCount || ib >= vCount || ic >= vCount) continue
            val axL = verts[ia * 3] * sc; val ayL = verts[ia * 3 + 1] * sc; val azL = verts[ia * 3 + 2] * sc
            val bxL = verts[ib * 3] * sc; val byL = verts[ib * 3 + 1] * sc; val bzL = verts[ib * 3 + 2] * sc
            val cxL = verts[ic * 3] * sc; val cyL = verts[ic * 3 + 1] * sc; val czL = verts[ic * 3 + 2] * sc
            val lnx = fNorms[t * 3]; val lny = fNorms[t * 3 + 1]; val lnz = fNorms[t * 3 + 2]
            val wnx = rightX * lnx + upX * lny + fwdX * lnz
            val wny = rightY * lnx + upY * lny + fwdY * lnz
            val wnz = rightZ * lnx + upZ * lny + fwdZ * lnz
            pushTriExplicitNormal(
                opaque = true,
                nx = wnx, ny = wny, nz = wnz,
                ax = worldX + rightX * axL + upX * ayL + fwdX * azL,
                ay = worldY + rightY * axL + upY * ayL + fwdY * azL,
                az = worldZ + rightZ * axL + upZ * ayL + fwdZ * azL,
                ca = col,
                bx = worldX + rightX * bxL + upX * byL + fwdX * bzL,
                by = worldY + rightY * bxL + upY * byL + fwdY * bzL,
                bz = worldZ + rightZ * bxL + upZ * byL + fwdZ * bzL,
                cb = col,
                cx = worldX + rightX * cxL + upX * cyL + fwdX * czL,
                cy = worldY + rightY * cxL + upY * cyL + fwdY * czL,
                cz = worldZ + rightZ * cxL + upZ * cyL + fwdZ * czL,
                cc = col,
            )
        }
    }

    fun pushQuad(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int,
    ) {
        pushTri(opaque, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc)
        pushTri(opaque, ax, ay, az, ca, cx, cy, cz, cc, dx, dy, dz, cd)
    }

    fun pushQuadExplicitNormal(
        opaque: Boolean,
        nx: Float, ny: Float, nz: Float,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int,
    ) {
        pushTriExplicitNormal(opaque, nx, ny, nz, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc)
        pushTriExplicitNormal(opaque, nx, ny, nz, ax, ay, az, ca, cx, cy, cz, cc, dx, dy, dz, cd)
    }

    /**
     * Emits a 3D surface quad whose normal is guaranteed to face upward (`ny >= 0`) regardless
     * of horizontal `(X, Z)` winding order — preventing inverted downward normals on banked roads,
     * FIA apex curbs, embankment shoulders, and terrain meshes.
     */
    fun pushQuadUpward(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int,
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
        nx /= len; ny /= len; nz /= len
        if (ny < 0f) {
            nx = -nx; ny = -ny; nz = -nz
        }
        pushQuadExplicitNormal(
            opaque, nx, ny, nz,
            ax, ay, az, ca,
            bx, by, bz, cb,
            cx, cy, cz, cc,
            dx, dy, dz, cd,
        )
    }

    fun pushTriUpward(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        upAxis: Int = 1,
    ) {
        val ux = bx - ax; val uy = by - ay; val uz = bz - az
        val vx = cx - ax; val vy = cy - ay; val vz = cz - az
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-5f)
        nx /= len; ny /= len; nz /= len
        if ((upAxis == 2 && nz < 0f) || (upAxis != 2 && ny < 0f)) {
            nx = -nx; ny = -ny; nz = -nz
        }
        pushTriExplicitNormal(opaque, nx, ny, nz, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc)
    }

    fun pushTessellatedCell4TriUpward(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int,
        mx: Float, my: Float, mz: Float, cm: Int,
        upAxis: Int = 1,
    ) {
        pushTriUpward(opaque, ax, ay, az, ca, bx, by, bz, cb, mx, my, mz, cm, upAxis)
        pushTriUpward(opaque, bx, by, bz, cb, cx, cy, cz, cc, mx, my, mz, cm, upAxis)
        pushTriUpward(opaque, cx, cy, cz, cc, dx, dy, dz, cd, mx, my, mz, cm, upAxis)
        pushTriUpward(opaque, dx, dy, dz, cd, ax, ay, az, ca, mx, my, mz, cm, upAxis)
    }

    fun pushAlternatingQuadUpward(
        opaque: Boolean,
        ax: Float, ay: Float, az: Float, ca: Int,
        bx: Float, by: Float, bz: Float, cb: Int,
        cx: Float, cy: Float, cz: Float, cc: Int,
        dx: Float, dy: Float, dz: Float, cd: Int,
        parity: Int,
        upAxis: Int = 1,
    ) {
        if ((parity and 1) == 0) {
            pushTriUpward(opaque, ax, ay, az, ca, bx, by, bz, cb, cx, cy, cz, cc, upAxis)
            pushTriUpward(opaque, ax, ay, az, ca, cx, cy, cz, cc, dx, dy, dz, cd, upAxis)
        } else {
            pushTriUpward(opaque, ax, ay, az, ca, bx, by, bz, cb, dx, dy, dz, cd, upAxis)
            pushTriUpward(opaque, bx, by, bz, cb, cx, cy, cz, cc, dx, dy, dz, cd, upAxis)
        }
    }

    fun pushLine(
        x0: Float, y0: Float, z0: Float, c0: Int,
        x1: Float, y1: Float, z1: Float, c1: Int,
    ) {
        if (!x0.isFinite() || !y0.isFinite() || !z0.isFinite() || !x1.isFinite() || !y1.isFinite() || !z1.isFinite()) return
        if (lineCount + 2 > capLines) {
            val hardMax = 96_000
            if (capLines >= hardMax) return
            val newCap = kotlin.math.min(hardMax, kotlin.math.max(capLines * 2, lineCount + 1024))
            lineArr = lineArr.copyOf(newCap * LINE_FLOATS)
            lineBuf = ByteBuffer.allocateDirect(lineArr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            capLines = newCap
        }
        writeLineVert(lineCount, x0, y0, z0, c0)
        writeLineVert(lineCount + 1, x1, y1, z1, c1)
        lineCount += 2
    }

    private fun writeLineVert(idx: Int, x: Float, y: Float, z: Float, argb: Int) {
        val o = idx * LINE_FLOATS
        lineArr[o] = x + vOffX; lineArr[o + 1] = y + vOffY; lineArr[o + 2] = z + vOffZ
        lineArr[o + 3] = ((argb ushr 16) and 0xFF) / 255.0f
        lineArr[o + 4] = ((argb ushr 8) and 0xFF) / 255.0f
        lineArr[o + 5] = (argb and 0xFF) / 255.0f
        lineArr[o + 6] = ((argb ushr 24) and 0xFF) / 255.0f
    }

    fun pushPoint(x: Float, y: Float, z: Float, argb: Int, sizePx: Float) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        if (pointCount >= capPoints) {
            val hardMax = 48_000
            if (capPoints >= hardMax) return
            val newCap = kotlin.math.min(hardMax, kotlin.math.max(capPoints * 2, pointCount + 1024))
            pointArr = pointArr.copyOf(newCap * POINT_FLOATS)
            pointBuf = ByteBuffer.allocateDirect(pointArr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            capPoints = newCap
        }
        val o = pointCount * POINT_FLOATS
        pointArr[o] = x + vOffX; pointArr[o + 1] = y + vOffY; pointArr[o + 2] = z + vOffZ
        pointArr[o + 3] = ((argb ushr 16) and 0xFF) / 255.0f
        pointArr[o + 4] = ((argb ushr 8) and 0xFF) / 255.0f
        pointArr[o + 5] = (argb and 0xFF) / 255.0f
        pointArr[o + 6] = ((argb ushr 24) and 0xFF) / 255.0f
        pointArr[o + 7] = sizePx
        pointCount += 1
    }

    fun pushOrientedBox(
        opaque: Boolean,
        cx: Float, cy: Float, cz: Float,
        fx: Float, fy: Float, fz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        halfF: Float, halfR: Float, halfU: Float,
        colTop: Int, colSide: Int, colBot: Int,
    ) {
        // 8 corners in world space with exact analytical outward normals (+U, -U, +F, -F, +R, -R)
        fun vx(sf: Float, sr: Float, su: Float) = cx + fx * sf * halfF + rx * sr * halfR + ux * su * halfU
        fun vy(sf: Float, sr: Float, su: Float) = cy + fy * sf * halfF + ry * sr * halfR + uy * su * halfU
        fun vz(sf: Float, sr: Float, su: Float) = cz + fz * sf * halfF + rz * sr * halfR + uz * su * halfU

        // Top (+U)
        pushQuadExplicitNormal(
            opaque, ux, uy, uz,
            vx(-1f, -1f, 1f), vy(-1f, -1f, 1f), vz(-1f, -1f, 1f), colTop,
            vx(1f, -1f, 1f), vy(1f, -1f, 1f), vz(1f, -1f, 1f), colTop,
            vx(1f, 1f, 1f), vy(1f, 1f, 1f), vz(1f, 1f, 1f), colTop,
            vx(-1f, 1f, 1f), vy(-1f, 1f, 1f), vz(-1f, 1f, 1f), colTop,
        )
        // Bottom (-U)
        pushQuadExplicitNormal(
            opaque, -ux, -uy, -uz,
            vx(-1f, 1f, -1f), vy(-1f, 1f, -1f), vz(-1f, 1f, -1f), colBot,
            vx(1f, 1f, -1f), vy(1f, 1f, -1f), vz(1f, 1f, -1f), colBot,
            vx(1f, -1f, -1f), vy(1f, -1f, -1f), vz(1f, -1f, -1f), colBot,
            vx(-1f, -1f, -1f), vy(-1f, -1f, -1f), vz(-1f, -1f, -1f), colBot,
        )
        // Front (+F)
        pushQuadExplicitNormal(
            opaque, fx, fy, fz,
            vx(1f, -1f, -1f), vy(1f, -1f, -1f), vz(1f, -1f, -1f), colSide,
            vx(1f, 1f, -1f), vy(1f, 1f, -1f), vz(1f, 1f, -1f), colSide,
            vx(1f, 1f, 1f), vy(1f, 1f, 1f), vz(1f, 1f, 1f), colTop,
            vx(1f, -1f, 1f), vy(1f, -1f, 1f), vz(1f, -1f, 1f), colTop,
        )
        // Rear (-F)
        pushQuadExplicitNormal(
            opaque, -fx, -fy, -fz,
            vx(-1f, 1f, -1f), vy(-1f, 1f, -1f), vz(-1f, 1f, -1f), colSide,
            vx(-1f, -1f, -1f), vy(-1f, -1f, -1f), vz(-1f, -1f, -1f), colSide,
            vx(-1f, -1f, 1f), vy(-1f, -1f, 1f), vz(-1f, -1f, 1f), colTop,
            vx(-1f, 1f, 1f), vy(-1f, 1f, 1f), vz(-1f, 1f, 1f), colTop,
        )
        // Right (+R)
        pushQuadExplicitNormal(
            opaque, rx, ry, rz,
            vx(1f, 1f, -1f), vy(1f, 1f, -1f), vz(1f, 1f, -1f), colSide,
            vx(-1f, 1f, -1f), vy(-1f, 1f, -1f), vz(-1f, 1f, -1f), colSide,
            vx(-1f, 1f, 1f), vy(-1f, 1f, 1f), vz(-1f, 1f, 1f), colTop,
            vx(1f, 1f, 1f), vy(1f, 1f, 1f), vz(1f, 1f, 1f), colTop,
        )
        // Left (-R)
        pushQuadExplicitNormal(
            opaque, -rx, -ry, -rz,
            vx(-1f, -1f, -1f), vy(-1f, -1f, -1f), vz(-1f, -1f, -1f), colSide,
            vx(1f, -1f, -1f), vy(1f, -1f, -1f), vz(1f, -1f, -1f), colSide,
            vx(1f, -1f, 1f), vy(1f, -1f, 1f), vz(1f, -1f, 1f), colTop,
            vx(-1f, -1f, 1f), vy(-1f, -1f, 1f), vz(-1f, -1f, 1f), colTop,
        )
    }

    fun pushTaperedPrism(
        opaque: Boolean,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        r0: Float, r1: Float,
        sides: Int,
        col0: Int, col1: Int,
        capEnds: Boolean = false,
    ) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1.0e-4f) return
        val ux = dx / len; val uy = dy / len; val uz = dz / len

        var ax = 0f; var ay = 1f; var az = 0f
        if (abs(uy) > 0.90f) {
            ax = 1f; ay = 0f; az = 0f
        }
        var px = uy * az - uz * ay
        var py = uz * ax - ux * az
        var pz = ux * ay - uy * ax
        val pLen = sqrt(px * px + py * py + pz * pz).coerceAtLeast(1.0e-4f)
        px /= pLen; py /= pLen; pz /= pLen

        val qx = uy * pz - uz * py
        val qy = uz * px - ux * pz
        val qz = ux * py - uy * px

        val nSides = sides.coerceIn(4, 20)
        var prevC = 1f
        var prevS = 0f
        for (s in 1..nSides) {
            val ang = (s.toFloat() / nSides.toFloat()) * 2.0f * PI.toFloat()
            val curC = cos(ang)
            val curS = sin(ang)

            val n0x = px * prevC + qx * prevS
            val n0y = py * prevC + qy * prevS
            val n0z = pz * prevC + qz * prevS

            val n1x = px * curC + qx * curS
            val n1y = py * curC + qy * curS
            val n1z = pz * curC + qz * curS

            pushQuad(
                opaque,
                x0 + n0x * r0, y0 + n0y * r0, z0 + n0z * r0, col0,
                x0 + n1x * r0, y0 + n1y * r0, z0 + n1z * r0, col0,
                x1 + n1x * r1, y1 + n1y * r1, z1 + n1z * r1, col1,
                x1 + n0x * r1, y1 + n0y * r1, z1 + n0z * r1, col1,
            )
            if (capEnds && r0 > 0.01f) {
                pushTri(
                    opaque,
                    x0, y0, z0, col0,
                    x0 + n1x * r0, y0 + n1y * r0, z0 + n1z * r0, col0,
                    x0 + n0x * r0, y0 + n0y * r0, z0 + n0z * r0, col0,
                )
            }
            if (capEnds && r1 > 0.01f) {
                pushTri(
                    opaque,
                    x1, y1, z1, col1,
                    x1 + n0x * r1, y1 + n0y * r1, z1 + n0z * r1, col1,
                    x1 + n1x * r1, y1 + n1y * r1, z1 + n1z * r1, col1,
                )
            }
            prevC = curC
            prevS = curS
        }
    }

    /**
     * Smooth 3-Band 32-Triangle 3D Ellipsoid / Spheroid (used for volumetric cloud puffs, ink billows,
     * tree crowns, domes, boulders, and explosion fireballs).
     */
    fun pushOctaSphere(
        opaque: Boolean,
        cx: Float, cy: Float, cz: Float,
        rx: Float, ry: Float, rz: Float,
        colTop: Int, colMid: Int, colBot: Int,
        lonSegs: Int = 12,
    ) {
        val segs = lonSegs.coerceIn(6, 20)
        val cLat = 0.70710677f
        var prevC = 1f
        var prevS = 0f
        for (i in 1..segs) {
            val ang = (i.toFloat() / segs.toFloat()) * 2.0f * PI.toFloat()
            val curC = cos(ang)
            val curS = sin(ang)

            // Upper polar cap -> +45 deg ring
            pushTri(
                opaque,
                cx, cy + ry, cz, colTop,
                cx + prevC * cLat * rx, cy + cLat * ry, cz + prevS * cLat * rz, colTop,
                cx + curC * cLat * rx, cy + cLat * ry, cz + curS * cLat * rz, colTop,
            )
            // +45 deg ring -> equator
            pushQuad(
                opaque,
                cx + prevC * cLat * rx, cy + cLat * ry, cz + prevS * cLat * rz, colTop,
                cx + prevC * rx, cy, cz + prevS * rz, colMid,
                cx + curC * rx, cy, cz + curS * rz, colMid,
                cx + curC * cLat * rx, cy + cLat * ry, cz + curS * cLat * rz, colTop,
            )
            // Equator -> -45 deg ring
            pushQuad(
                opaque,
                cx + prevC * rx, cy, cz + prevS * rz, colMid,
                cx + prevC * cLat * rx, cy - cLat * ry, cz + prevS * cLat * rz, colBot,
                cx + curC * cLat * rx, cy - cLat * ry, cz + curS * cLat * rz, colBot,
                cx + curC * rx, cy, cz + curS * rz, colMid,
            )
            // Lower polar cap
            pushTri(
                opaque,
                cx, cy - ry, cz, colBot,
                cx + curC * cLat * rx, cy - cLat * ry, cz + curS * cLat * rz, colBot,
                cx + prevC * cLat * rx, cy - cLat * ry, cz + prevS * cLat * rz, colBot,
            )
            prevC = curC
            prevS = curS
        }
    }

    fun pushOrientedEllipsoid3D(
        opaque: Boolean,
        cx: Float, cy: Float, cz: Float,
        fx: Float, fy: Float, fz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        halfF: Float, halfR: Float, halfU: Float,
        colTop: Int, colMid: Int, colBot: Int,
        lonSegs: Int = 16,
    ) {
        val segs = lonSegs.coerceIn(8, 24)
        val cLat = 0.70710677f
        fun pxW(lf: Float, lu: Float, lr: Float) = cx + fx * lf + ux * lu + rx * lr
        fun pyW(lf: Float, lu: Float, lr: Float) = cy + fy * lf + uy * lu + ry * lr
        fun pzW(lf: Float, lu: Float, lr: Float) = cz + fz * lf + uz * lu + rz * lr
        var prevC = 1f
        var prevS = 0f
        for (i in 1..segs) {
            val ang = (i.toFloat() / segs.toFloat()) * 2.0f * PI.toFloat()
            val curC = cos(ang); val curS = sin(ang)
            val lf0 = prevC * cLat * halfF; val lr0 = prevS * cLat * halfR; val luTop = cLat * halfU
            val lf1 = curC * cLat * halfF; val lr1 = curS * cLat * halfR
            val ef0 = prevC * halfF; val er0 = prevS * halfR
            val ef1 = curC * halfF; val er1 = curS * halfR

            pushTri(opaque, pxW(0f, halfU, 0f), pyW(0f, halfU, 0f), pzW(0f, halfU, 0f), colTop, pxW(lf0, luTop, lr0), pyW(lf0, luTop, lr0), pzW(lf0, luTop, lr0), colTop, pxW(lf1, luTop, lr1), pyW(lf1, luTop, lr1), pzW(lf1, luTop, lr1), colTop)
            pushQuad(opaque, pxW(lf0, luTop, lr0), pyW(lf0, luTop, lr0), pzW(lf0, luTop, lr0), colTop, pxW(ef0, 0f, er0), pyW(ef0, 0f, er0), pzW(ef0, 0f, er0), colMid, pxW(ef1, 0f, er1), pyW(ef1, 0f, er1), pzW(ef1, 0f, er1), colMid, pxW(lf1, luTop, lr1), pyW(lf1, luTop, lr1), pzW(lf1, luTop, lr1), colTop)
            pushQuad(opaque, pxW(ef0, 0f, er0), pyW(ef0, 0f, er0), pzW(ef0, 0f, er0), colMid, pxW(lf0, -luTop, lr0), pyW(lf0, -luTop, lr0), pzW(lf0, -luTop, lr0), colBot, pxW(lf1, -luTop, lr1), pyW(lf1, -luTop, lr1), pzW(lf1, -luTop, lr1), colBot, pxW(ef1, 0f, er1), pyW(ef1, 0f, er1), pzW(ef1, 0f, er1), colMid)
            pushTri(opaque, pxW(0f, -halfU, 0f), pyW(0f, -halfU, 0f), pzW(0f, -halfU, 0f), colBot, pxW(lf1, -luTop, lr1), pyW(lf1, -luTop, lr1), pzW(lf1, -luTop, lr1), colBot, pxW(lf0, -luTop, lr0), pyW(lf0, -luTop, lr0), pzW(lf0, -luTop, lr0), colBot)
            prevC = curC; prevS = curS
        }
    }

    fun pushRoundedCapsule3D(
        opaque: Boolean,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        r0: Float, r1: Float,
        sides: Int = 14,
        col0: Int,
        col1: Int,
    ) {
        pushTaperedPrism(opaque, x0, y0, z0, x1, y1, z1, r0, r1, sides, col0, col1, capEnds = false)
        pushOctaSphere(opaque, x0, y0, z0, r0, r0, r0, col0, col0, col0, lonSegs = sides)
        pushOctaSphere(opaque, x1, y1, z1, r1, r1, r1, col1, col1, col1, lonSegs = sides)
    }

    fun pushRing3D(
        opaque: Boolean,
        cx: Float, cy: Float, cz: Float,
        nx: Float, ny: Float, nz: Float,
        radius: Float,
        tubeHalfWidth: Float,
        segs: Int,
        col: Int,
    ) {
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-4f)
        val ux = nx / len; val uy = ny / len; val uz = nz / len
        var ax = 0f; var ay = 1f; var az = 0f
        if (abs(uy) > 0.90f) {
            ax = 1f; ay = 0f; az = 0f
        }
        var px = uy * az - uz * ay
        var py = uz * ax - ux * az
        var pz = ux * ay - uy * ax
        val pLen = sqrt(px * px + py * py + pz * pz).coerceAtLeast(1.0e-4f)
        px /= pLen; py /= pLen; pz /= pLen
        val qx = uy * pz - uz * py
        val qy = uz * px - ux * pz
        val qz = ux * py - uy * px

        val nSeg = segs.coerceIn(8, 36)
        val rIn = (radius - tubeHalfWidth).coerceAtLeast(0.05f)
        val rOut = radius + tubeHalfWidth
        var prevC = 1f
        var prevS = 0f
        for (i in 1..nSeg) {
            val ang = (i.toFloat() / nSeg.toFloat()) * 2.0f * PI.toFloat()
            val curC = cos(ang)
            val curS = sin(ang)

            val d0x = px * prevC + qx * prevS
            val d0y = py * prevC + qy * prevS
            val d0z = pz * prevC + qz * prevS

            val d1x = px * curC + qx * curS
            val d1y = py * curC + qy * curS
            val d1z = pz * curC + qz * curS

            pushQuad(
                opaque,
                cx + d0x * rIn, cy + d0y * rIn, cz + d0z * rIn, col,
                cx + d0x * rOut, cy + d0y * rOut, cz + d0z * rOut, col,
                cx + d1x * rOut, cy + d1y * rOut, cz + d1z * rOut, col,
                cx + d1x * rIn, cy + d1y * rIn, cz + d1z * rIn, col,
            )
            prevC = curC
            prevS = curS
        }
    }

    fun flushAll(vpMatrix: FloatArray, lineWidthPx: Float = 2.0f) {
        if (!isReady()) return
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        // 1. Opaque 3D Lit Pass (Depth Write ON, Blending OFF so solid geometry is never washed out)
        if (opaqueCount > 0) {
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)
            drawLitArray(opaqueArr, opaqueBuf, opaqueCount, vpMatrix)
        }

        // 2. 3D Lines Pass
        if (lineCount > 0) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glUseProgram(lineProg)
            GLES20.glLineWidth(lineWidthPx.coerceIn(1.0f, 6.0f))
            lineBuf.position(0)
            lineBuf.put(lineArr, 0, lineCount * LINE_FLOATS)
            val uVp = GLES20.glGetUniformLocation(lineProg, "uVPMatrix")
            val aPos = GLES20.glGetAttribLocation(lineProg, "aPos")
            val aCol = GLES20.glGetAttribLocation(lineProg, "aColor")
            GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0)
            val stride = LINE_FLOATS * 4
            lineBuf.position(0)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, lineBuf)
            lineBuf.position(3)
            GLES20.glEnableVertexAttribArray(aCol)
            GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, stride, lineBuf)
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, lineCount)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aCol)
        }

        // 3. Translucent 3D Lit Pass (Depth Test ON, Depth Write OFF)
        if (transCount > 0) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            drawLitArray(transArr, transBuf, transCount, vpMatrix)
            GLES20.glDepthMask(true)
        }

        // 4. Point-Sprites Pass (Depth Test ON, Depth Write OFF)
        if (pointCount > 0) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            GLES20.glUseProgram(pointProg)
            pointBuf.position(0)
            pointBuf.put(pointArr, 0, pointCount * POINT_FLOATS)
            val uVp = GLES20.glGetUniformLocation(pointProg, "uVPMatrix")
            val aPos = GLES20.glGetAttribLocation(pointProg, "aPos")
            val aCol = GLES20.glGetAttribLocation(pointProg, "aColor")
            val aSize = GLES20.glGetAttribLocation(pointProg, "aSize")
            GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0)
            val stride = POINT_FLOATS * 4
            pointBuf.position(0)
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, pointBuf)
            pointBuf.position(3)
            GLES20.glEnableVertexAttribArray(aCol)
            GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, stride, pointBuf)
            pointBuf.position(7)
            GLES20.glEnableVertexAttribArray(aSize)
            GLES20.glVertexAttribPointer(aSize, 1, GLES20.GL_FLOAT, false, stride, pointBuf)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pointCount)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aCol)
            GLES20.glDisableVertexAttribArray(aSize)
            GLES20.glDepthMask(true)
        }
    }

    private fun drawLitArray(arr: FloatArray, buf: FloatBuffer, vertCount: Int, vpMatrix: FloatArray) {
        GLES20.glUseProgram(litProg)
        buf.position(0)
        buf.put(arr, 0, vertCount * LIT_FLOATS)

        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(litProg, "uVPMatrix"), 1, false, vpMatrix, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(litProg, "uSunDir"), sunDirX, sunDirY, sunDirZ)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(litProg, "uEyePos"), eyeX, eyeY, eyeZ)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uAmbientBase"), ambientBase)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uSpecGain"), specGain)

        GLES20.glUniform3f(GLES20.glGetUniformLocation(litProg, "uPointPosA"), pointPosAX, pointPosAY, pointPosAZ)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(litProg, "uPointColA"), pointColAR, pointColAG, pointColAB)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uPointRangeA"), pointRangeA)

        GLES20.glUniform3f(GLES20.glGetUniformLocation(litProg, "uPointPosB"), pointPosBX, pointPosBY, pointPosBZ)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(litProg, "uPointColB"), pointColBR, pointColBG, pointColBB)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uPointRangeB"), pointRangeB)

        GLES20.glUniform3f(GLES20.glGetUniformLocation(litProg, "uFogColor"), fogR, fogG, fogB)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uFogStart"), fogStart)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uFogSpan"), fogSpan)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uMaxFog"), maxFog)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uCausticGain"), causticGain)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(litProg, "uSimTime"), simTimeSec)

        val aPos = GLES20.glGetAttribLocation(litProg, "aPos")
        val aNormal = GLES20.glGetAttribLocation(litProg, "aNormal")
        val aColor = GLES20.glGetAttribLocation(litProg, "aColor")
        val stride = LIT_FLOATS * 4

        buf.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, buf)

        buf.position(3)
        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, buf)

        buf.position(6)
        GLES20.glEnableVertexAttribArray(aColor)
        GLES20.glVertexAttribPointer(aColor, 4, GLES20.GL_FLOAT, false, stride, buf)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aColor)
    }

    private fun linkProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        if (vs == 0 || fs == 0) return 0
        val p = GLES20.glCreateProgram()
        if (p == 0) return 0
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            GLES20.glDeleteProgram(p)
            return 0
        }
        return p
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES20.glCreateShader(type)
        if (sh == 0) return 0
        GLES20.glShaderSource(sh, src)
        GLES20.glCompileShader(sh)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            GLES20.glDeleteShader(sh)
            return 0
        }
        return sh
    }
}

// =================================================================================================
// 1. FLIGHT & AIR-COMBAT DOGFIGHT SIMULATOR — HARDWARE OPENGL ES 2.0 3D RENDERER
// =================================================================================================

class FlightSimOpenGlSurfaceView(
    context: Context,
    engine: SenviaFlightSimulatorEngine,
) : GLSurfaceView(context) {

    val glRenderer: FlightSimOpenGlRenderer = FlightSimOpenGlRenderer(engine, context.applicationContext)

    init {
        this.isClickable = false
        this.isFocusable = false
        this.isFocusableInTouchMode = false
        this.setEGLContextClientVersion(2)
        this.setEGLConfigChooser(SenviaHardwareProfileManager.createSafeEglConfigChooser(context))
        this.preserveEGLContextOnPause = true
        this.setRenderer(glRenderer)
        this.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}

class FlightSimOpenGlRenderer(
    private val engine: SenviaFlightSimulatorEngine,
    private val hostContext: Context? = null,
) : GLSurfaceView.Renderer {

    private val batch = SimGlBatchRenderer(
        maxOpaqueVerts = 110000,
        maxTransVerts = 36000,
        maxLineVerts = 16000,
        maxPointVerts = 4800,
    )
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val windScratch = FloatArray(3)
    private val cloudSortIdx = IntArray(40)
    private val cloudSortDist = FloatArray(40)
    private var vpW: Int = 1
    private var vpH: Int = 1

    private val gridN = 35
    private val elevGrid = FloatArray(35 * 35)
    private val glSkyDome = com.senvia.workspace.grove.SenviaGlCelestialSkyDomeRenderer()
    private val glRealTimeSky = com.senvia.workspace.render.SenviaRealTimeGlSkyRenderer()
    private val glCloudDome = com.senvia.workspace.grove.SenviaGlSoftwareStyleCloudDomeRenderer()

    init {
        hostContext?.let { com.senvia.workspace.sky.SenviaSkyCatalog.preload(it) }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        batch.initGlPrograms()
        glSkyDome.initGl()
        glRealTimeSky.initGl()
        glCloudDome.initGl()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        vpW = width.coerceAtLeast(1)
        vpH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, vpW, vpH)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!batch.isReady()) return
        var usedRealSky = false
        synchronized(engine.renderSyncLock) {
            engine.updateCameraBasis()
            val zen = engine.skyZenithArgb
            val hor = engine.skyHorizonArgb
            val skyR = (Color.red(zen) * 0.42f + Color.red(hor) * 0.58f) / 255f
            val skyG = (Color.green(zen) * 0.42f + Color.green(hor) * 0.58f) / 255f
            val skyB = (Color.blue(zen) * 0.42f + Color.blue(hor) * 0.58f) / 255f

            GLES20.glClearColor(skyR, skyG, skyB, 1.0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

            val aspect = vpW.toFloat() / vpH.toFloat().coerceAtLeast(1f)
            // Exact match to SW/HUD focal = min(w, h) * 0.88f -> 2 * atan(0.5 / 0.88) = 59.2 deg in widescreen!
            val fovY = if (vpW >= vpH) 59.2f else (59.2f / aspect).coerceIn(59.2f, 84.0f)
            Matrix.perspectiveM(projMatrix, 0, fovY, aspect, 2.2f, 8800.0f)
            Matrix.setLookAtM(
                viewMatrix, 0,
                engine.camEyeX, engine.camEyeY, engine.camEyeZ,
                engine.camEyeX + engine.camFwdX * 50f,
                engine.camEyeY + engine.camFwdY * 50f,
                engine.camEyeZ + engine.camFwdZ * 50f,
                engine.camUpX, engine.camUpY, engine.camUpZ,
            )
            Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

            val dens = hostContext?.resources?.displayMetrics?.density ?: 2.5f
            usedRealSky = engine.skySnapshot?.let { snap ->
                glRealTimeSky.draw(
                    vpMatrix = vpMatrix,
                    eyeX = engine.camEyeX,
                    eyeY = engine.camEyeY,
                    eyeZ = engine.camEyeZ,
                    radiusM = 7800.0f,
                    snap = snap,
                    catalog = com.senvia.workspace.sky.SenviaSkyCatalog.peek(),
                    overcast01 = (engine.flightPrecipIntensity01 * 0.75f * (1f - 0.92f * engine.aboveCloudFraction01)).coerceIn(0f, 0.95f),
                    clarity01 = (1f - 0.85f * engine.viewportCloudFog01).coerceIn(0.05f, 1f),
                    density = dens,
                )
            } ?: false
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)

            batch.beginFrame()
            batch.eyeX = engine.camEyeX
            batch.eyeY = engine.camEyeY
            batch.eyeZ = engine.camEyeZ
            val daySun = engine.sunElevationDeg > -3.0f
            batch.sunDirX = if (daySun) engine.sunDirX else engine.moonDirX
            batch.sunDirY = (if (daySun) engine.sunDirY else engine.moonDirY).coerceAtLeast(0.14f)
            batch.sunDirZ = if (daySun) engine.sunDirZ else engine.moonDirZ
            val belowCloudFog = (1.0f - engine.aboveStormCloudDeck01).coerceIn(0.0f, 1.0f)
            val effPrecipFog = engine.flightPrecipIntensity01 * belowCloudFog
            val cFog = engine.viewportCloudFog01.coerceIn(0.0f, 1.0f)
            val cloudVaporR = if (daySun) 0.91f else 0.19f
            val cloudVaporG = if (daySun) 0.94f else 0.25f
            val cloudVaporB = if (daySun) 0.98f else 0.37f
            batch.ambientBase = ((if (daySun) 0.40f else 0.22f) + engine.flightLightningFlash01 * 0.45f * belowCloudFog + cFog * 0.26f).coerceAtMost(0.96f)
            batch.specGain = 0.26f * (1.0f - 0.72f * cFog)
            val baseFogR = (Color.red(hor) / 255f + engine.flightLightningFlash01 * 0.35f * belowCloudFog).coerceAtMost(1f)
            val baseFogG = (Color.green(hor) / 255f + engine.flightLightningFlash01 * 0.40f * belowCloudFog).coerceAtMost(1f)
            val baseFogB = (Color.blue(hor) / 255f + engine.flightLightningFlash01 * 0.48f * belowCloudFog).coerceAtMost(1f)
            batch.fogR = baseFogR + (cloudVaporR - baseFogR) * cFog
            batch.fogG = baseFogG + (cloudVaporG - baseFogG) * cFog
            batch.fogB = baseFogB + (cloudVaporB - baseFogB) * cFog
            batch.fogStart = ((950f - 480f * effPrecipFog).coerceAtLeast(380f)) * (1.0f - cFog * 0.996f)
            batch.fogSpan = ((3600f - 1400f * effPrecipFog).coerceAtLeast(1500f)) * (1.0f - cFog * 0.993f) + 22f * cFog
            batch.maxFog = ((0.72f + 0.16f * effPrecipFog - 0.18f * engine.aboveStormCloudDeck01).coerceIn(0.45f, 0.90f)).coerceAtLeast(0.96f * cFog)
            batch.simTimeSec = engine.simTimeSec

            // Constrained Afterburner point light tightly behind nozzle
            val avgThr = 0.5f * (engine.leftJetThrust01 + engine.rightJetThrust01)
            if (avgThr > 0.65f && engine.playerJetCloudHide01 < 0.84f) {
                batch.setPointLightA(
                    engine.renderPosX - engine.renderFwdX * 5.8f,
                    engine.renderPosY - engine.renderFwdY * 5.8f,
                    engine.renderPosZ - engine.renderFwdZ * 5.8f,
                    0.85f, 0.46f, 0.14f,
                    9.5f * avgThr,
                )
            }

            if (!usedRealSky) {
                buildCelestialSphereStarsSunMoon()
            }
            // Hide player jet model cleanly inside dense clouds!
            if (engine.playerJetCloudHide01 < 0.84f) {
                buildPlayerAircraftParachuteAndMachCone()
            }
            buildDogfightWaypointsBanditsAndOrdnance()
            buildPnwTerrainRiversAndForests(daySun)
            buildPartingVolumetricClouds(daySun)
            buildFlightWeatherPrecipAndLightningGl()
            if (engine.showAirfoilStreamlines || engine.showFluidStreamlines) {
                buildAerodynamicAndFluidStreamlines()
            }
        }

        if (!usedRealSky && engine.starVisibility01 > 0.03f) {
            glSkyDome.draw(
                vpMatrix = vpMatrix,
                centerX = engine.camEyeX,
                centerY = engine.camEyeY,
                centerZ = engine.camEyeZ,
                radiusM = 7600.0f,
                alpha01 = (engine.starVisibility01 * 0.94f).coerceIn(0f, 0.95f),
                upperHemisphereOnly = false,
            )
        }
        batch.flushAll(vpMatrix, lineWidthPx = 2.2f)
        // Shared volumetric fog-based cloud dome rendered cleanly in front of the 8050m sky dome and behind all aircraft/terrain!
        // Fade out once well above the cloud deck so J2000 stars and the Milky Way stay crisp overhead.
        if (engine.viewportCloudFog01 < 0.88f && engine.aboveCloudFraction01 < 0.82f) {
            val sharedGrove = com.senvia.workspace.grove.GroveSimulationHub.simulation
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            glCloudDome.updateAndDraw(
                vpMatrix,
                engine.camEyeX,
                engine.camEyeY,
                engine.camEyeZ,
                7100.0f,
                sharedGrove.skyClouds,
                sharedGrove.solarTracker,
                engine.simTimeSec,
            )
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)
        }
    }

    private fun buildFlightWeatherPrecipAndLightningGl() {
        // 1) Storm Gale 3D Forked Lightning Bolt
        if (engine.flightBoltAlpha01 > 0.05f) {
            val coreCol = Color.argb((engine.flightBoltAlpha01 * 255f).toInt().coerceIn(50, 255), 245, 252, 255)
            val haloCol = Color.argb((engine.flightBoltAlpha01 * 150f).toInt().coerceIn(28, 170), 130, 208, 255)
            for (k in 0 until 8) {
                batch.pushTaperedPrism(
                    false,
                    engine.flightBoltWorldX[k], engine.flightBoltWorldY[k], engine.flightBoltWorldZ[k],
                    engine.flightBoltWorldX[k + 1], engine.flightBoltWorldY[k + 1], engine.flightBoltWorldZ[k + 1],
                    14.0f, 10.0f, 5, haloCol, haloCol,
                )
                batch.pushTaperedPrism(
                    false,
                    engine.flightBoltWorldX[k], engine.flightBoltWorldY[k], engine.flightBoltWorldZ[k],
                    engine.flightBoltWorldX[k + 1], engine.flightBoltWorldY[k + 1], engine.flightBoltWorldZ[k + 1],
                    5.2f, 3.8f, 5, coreCol, coreCol,
                )
            }
        }
        // 2) Rain / Snow Volumetric Particles strictly below cloud tops (clear sky above clouds!)
        val pInt = engine.flightPrecipIntensity01 * (1.0f - engine.aboveStormCloudDeck01).coerceIn(0f, 1f)
        if (pInt <= 0.05f || engine.posY > SenviaFlightSimulatorEngine.CLOUD_TOP_ALT_M + 75f) return
        val t = engine.simTimeSec
        val count = (40 + pInt * 120f).toInt().coerceIn(32, 160)
        val cx = engine.camEyeX; val cy = engine.camEyeY; val cz = engine.camEyeZ
        val isSnow = engine.flightIsSnowing
        for (i in 0 until count) {
            val h = (i * 2654435761L) and 0x7FFFFFFFL
            val ox = ((((h and 0x3FF) / 1023f) - 0.5f) * 180f)
            val oz = (((((h ushr 10) and 0x3FF) / 1023f) - 0.5f) * 180f)
            val fall = ((t * (if (isSnow) 0.45f else 1.85f) + i * 0.13f) % 1.0f)
            val oy = (0.5f - fall) * 110f
            val px = cx + ox + (if (isSnow) sin(t * 2.1f + i) * 6f else 0f)
            val py = cy + oy
            val pz = cz + oz
            if (isSnow) {
                batch.pushPoint(px, py, pz, Color.argb(232, 245, 250, 255), (4.2f + 2.2f * pInt))
            } else {
                val rCol = Color.argb((125 + (pInt * 90f).toInt()).coerceIn(90, 215), 184, 232, 255)
                batch.pushLine(px, py, pz, rCol, px - 2.2f, py - 9.5f, pz - 1.5f, rCol)
            }
        }
    }

    private fun buildCelestialSphereStarsSunMoon() {
        val cx = engine.camEyeX
        val cy = engine.camEyeY
        val cz = engine.camEyeZ
        val domeR = 7600f

        // Stage 130: World-locked 3D Spherical Sky-Dome Gradient Shell (zenith -> mid-sky -> horizon Mie band -> nadir)
        // Centered on camera at r=8050m so banking/pitching tilts the 3D horizon seamlessly with ZERO skydrift!
        run {
            val skyR = 8050f
            val zenCol = engine.skyZenithArgb
            val horCol = engine.skyHorizonArgb
            val midCol = Color.rgb(
                ((Color.red(zenCol) + Color.red(horCol)) * 0.5f).toInt(),
                ((Color.green(zenCol) + Color.green(horCol)) * 0.5f).toInt(),
                ((Color.blue(zenCol) + Color.blue(horCol)) * 0.5f).toInt(),
            )
            val nadirCol = Color.rgb(
                (Color.red(horCol) * 0.34f).toInt(),
                (Color.green(horCol) * 0.38f).toInt(),
                (Color.blue(horCol) * 0.44f).toInt(),
            )
            val rings = floatArrayOf(-0.35f, 0.0f, 0.24f, 0.62f, 0.99f)
            val ringCols = intArrayOf(nadirCol, horCol, midCol, zenCol, zenCol)
            val segs = 16
            for (r in 0 until rings.size - 1) {
                val y0 = rings[r]; val y1 = rings[r + 1]
                val rad0 = sqrt((1f - y0 * y0).coerceAtLeast(0.001f)) * skyR
                val rad1 = sqrt((1f - y1 * y1).coerceAtLeast(0.001f)) * skyR
                val wy0 = cy + y0 * skyR; val wy1 = cy + y1 * skyR
                val c0 = ringCols[r]; val c1 = ringCols[r + 1]
                for (s in 0 until segs) {
                    val a0 = (s.toFloat() / segs) * 2.0f * PI.toFloat()
                    val a1 = ((s + 1).toFloat() / segs) * 2.0f * PI.toFloat()
                    val ca0 = cos(a0); val sa0 = sin(a0)
                    val ca1 = cos(a1); val sa1 = sin(a1)
                    // Inward-facing translucent/unlit shell so camera looks at interior horizon band
                    batch.pushQuad(
                        false,
                        cx + ca0 * rad0, wy0, cz + sa0 * rad0, c0,
                        cx + ca0 * rad1, wy1, cz + sa0 * rad1, c1,
                        cx + ca1 * rad1, wy1, cz + sa1 * rad1, c1,
                        cx + ca1 * rad0, wy0, cz + sa1 * rad0, c0,
                    )
                }
            }
        }

        // Stage 123: Brighter Flight Sim OpenGL Stars with density-scaled points, halos & diffraction cross-spikes!
        if (engine.starVisibility01 > 0.04f) {
            val ptScale = (vpH.toFloat() / 420.0f).coerceIn(1.1f, 3.2f)
            val alphaBase = (engine.starVisibility01 * 255f).toInt().coerceIn(48, 255)
            for (i in engine.stars.indices) {
                val st = engine.stars[i]
                val sx = cx + st.dirX * domeR
                val sy = cy + st.dirY * domeR
                val sz = cz + st.dirZ * domeR
                if (sy < cy + 90f) continue
                val tw = 0.88f + 0.12f * sin(engine.simTimeSec * 2.8f + st.twinklePhase)
                val aStar = (alphaBase * tw).toInt().coerceIn(56, 255)
                val col = (aStar shl 24) or (st.spectralRgb and 0x00FFFFFF)
                val szPx = ((4.6f - st.magnitude * 0.48f).coerceIn(2.4f, 5.8f) * ptScale).coerceIn(3.0f, 16.0f)
                if (st.magnitude < 2.2f) {
                    val haloCol = (((aStar * 0.36f).toInt().coerceIn(22, 110)) shl 24) or (st.spectralRgb and 0x00FFFFFF)
                    batch.pushPoint(sx, sy, sz, haloCol, (szPx * 2.1f).coerceAtMost(24.0f))
                }
                batch.pushPoint(sx, sy, sz, col, szPx)
                batch.pushPoint(sx, sy, sz, Color.argb(aStar, 255, 255, 255), (szPx * 0.56f).coerceAtLeast(2.0f))
                if (st.magnitude < 1.2f) {
                    val spCol = (((aStar * 0.65f).toInt().coerceIn(40, 185)) shl 24) or (st.spectralRgb and 0x00FFFFFF)
                    val sp = 95f
                    batch.pushLine(sx - sp, sy, sz, spCol, sx + sp, sy, sz, spCol)
                    batch.pushLine(sx, sy - sp, sz, spCol, sx, sy + sp, sz, spCol)
                }
            }
            if (engine.showConstellations && engine.starVisibility01 > 0.16f) {
                val cCol = Color.argb((engine.starVisibility01 * 115f).toInt().coerceIn(18, 128), 125, 216, 255)
                for (pair in engine.constellationPairs) {
                    if (pair.size >= 2) {
                        val s0 = engine.stars[pair[0]]
                        val s1 = engine.stars[pair[1]]
                        batch.pushLine(
                            cx + s0.dirX * domeR, cy + s0.dirY * domeR, cz + s0.dirZ * domeR, cCol,
                            cx + s1.dirX * domeR, cy + s1.dirY * domeR, cz + s1.dirZ * domeR, cCol,
                        )
                    }
                }
            }
        }

        // 3D Sun sphere & warm halo
        if (engine.sunDirY > -0.12f) {
            val sx = cx + engine.sunDirX * 7200f
            val sy = cy + engine.sunDirY * 7200f
            val sz = cz + engine.sunDirZ * 7200f
            val sunCol = if (engine.sunElevationDeg < 10f) 0xFFFF9E44.toInt() else 0xFFFFF4CC.toInt()
            batch.pushOctaSphere(false, sx, sy, sz, 210f, 210f, 210f, sunCol, sunCol, sunCol, 10)
        }
        // 3D Moon sphere
        if (engine.moonDirY > -0.08f) {
            val mx = cx + engine.moonDirX * 7000f
            val my = cy + engine.moonDirY * 7000f
            val mz = cz + engine.moonDirZ * 7000f
            batch.pushOctaSphere(false, mx, my, mz, 145f, 145f, 145f, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt(), 0xFF64748B.toInt(), 10)
        }
    }

    private fun buildPnwTerrainRiversAndForests(daySun: Boolean) {
        val cellM = 145.0f
        val centerX = floor((engine.camEyeX + engine.camFwdX * 820f) / cellM) * cellM
        val centerZ = floor((engine.camEyeZ + engine.camFwdZ * 820f) / cellM) * cellM
        val half = gridN / 2

        for (rz in 0 until gridN) {
            val wz = centerZ + (rz - half) * cellM
            for (cx in 0 until gridN) {
                val wx = centerX + (cx - half) * cellM
                elevGrid[rz * gridN + cx] = engine.roundedTerrainElevationAt(wx, wz)
            }
        }

        for (rz in 0 until gridN - 1) {
            val wz0 = centerZ + (rz - half) * cellM
            val wz1 = wz0 + cellM
            for (cx in 0 until gridN - 1) {
                val wx0 = centerX + (cx - half) * cellM
                val wx1 = wx0 + cellM
                val i00 = rz * gridN + cx
                val y00 = elevGrid[i00]
                val y10 = elevGrid[i00 + 1]
                val y01 = elevGrid[i00 + gridN]
                val y11 = elevGrid[i00 + gridN + 1]

                val c00 = terrainBiomeColor(y00, daySun)
                val c10 = terrainBiomeColor(y10, daySun)
                val c11 = terrainBiomeColor(y11, daySun)
                val c01 = terrainBiomeColor(y01, daySun)
                val dxCam = wx0 - engine.camEyeX
                val dzCam = wz0 - engine.camEyeZ
                val distSq = dxCam * dxCam + dzCam * dzCam
                if (distSq < 1100f * 1100f) {
                    val mx = 0.5f * (wx0 + wx1)
                    val mz = 0.5f * (wz0 + wz1)
                    val ym = engine.roundedTerrainElevationAt(mx, mz)
                    val cm = terrainBiomeColor(ym, daySun)
                    batch.pushTessellatedCell4TriUpward(
                        true,
                        wx0, y00, wz0, c00,
                        wx0, y01, wz1, c01,
                        wx1, y11, wz1, c11,
                        wx1, y10, wz0, c10,
                        mx, ym, mz, cm,
                    )
                } else {
                    batch.pushAlternatingQuadUpward(
                        true,
                        wx0, y00, wz0, c00,
                        wx0, y01, wz1, c01,
                        wx1, y11, wz1, c11,
                        wx1, y10, wz0, c10,
                        rz + cx,
                    )
                }

                if (engine.showPiTessellationWire && ((rz + cx) and 1) == 0) {
                    val wCol = 0x4438F8FF
                    batch.pushLine(wx0, y00 + 0.6f, wz0, wCol, wx1, y10 + 0.6f, wz0, wCol)
                    batch.pushLine(wx0, y00 + 0.6f, wz0, wCol, wx0, y01 + 0.6f, wz1, wCol)
                    batch.pushLine(wx0, y00 + 0.6f, wz0, wCol, wx1, y11 + 0.6f, wz1, wCol)
                }

                // Instanced 3D Evergreen Conifers on lower forested slopes within 1.25 km
                if (y00 in 24f..410f && distSq < 1350f * 1350f) {
                    val hash = ((wx0.toInt() * 73856093) xor (wz0.toInt() * 19349663)) and 0x7FFFFFFF
                    if ((hash % 3) == 0) {
                        val tx = wx0 + ((hash and 63) - 32) * 1.6f
                        val tz = wz0 + (((hash ushr 6) and 63) - 32) * 1.6f
                        val ty = engine.roundedTerrainElevationAt(tx, tz)
                        val hTree = 16f + (hash % 11) * 1.4f
                        val phi = 0.618034f
                        // Quadrivium golden-ratio 3-tier 3D evergreen conifer (1.0, phi=0.618, phi^2=0.382)
                        batch.pushTaperedPrism(true, tx, ty, tz, tx, ty + hTree * 0.32f, tz, 1.2f, 0.7f, 6, 0xFF4A3525.toInt(), 0xFF3B2A1E.toInt())
                        batch.pushTaperedPrism(true, tx, ty + hTree * 0.22f, tz, tx, ty + hTree * 0.68f, tz, 5.6f, 1.8f, 7, 0xFF163F29.toInt(), 0xFF225C3B.toInt())
                        batch.pushTaperedPrism(true, tx, ty + hTree * 0.50f, tz, tx, ty + hTree * 0.86f, tz, 5.6f * phi, 0.9f, 7, 0xFF1E5436.toInt(), 0xFF2E744B.toInt())
                        batch.pushTaperedPrism(true, tx, ty + hTree * 0.72f, tz, tx, ty + hTree, tz, 5.6f * phi * phi, 0.25f, 6, 0xFF2A6E45.toInt(), 0xFF3B8C5B.toInt())
                    }
                }
            }
        }
    }

    private fun terrainBiomeColor(elevM: Float, daySun: Boolean): Int {
        val nightDim = if (daySun) 1.0f else 0.46f
        val rawBase = when {
            elevM <= 3.5f -> 0xFF0E4A6E.toInt()   // Salish Bay / Nooksack River water
            elevM < 45f -> 0xFF265C3A.toInt()     // Lowland valley meadow
            elevM < 260f -> 0xFF1D4D34.toInt()    // Douglas-fir & cedar forest belt
            elevM < 540f -> 0xFF4B584E.toInt()    // Sub-alpine granite & heather
            elevM < 760f -> 0xFF6B7682.toInt()    // Twin Sisters / Baker basalt crags
            else -> 0xFFEAF2F8.toInt()            // Glacial snowpack crest
        }
        val snowCov = engine.flightSnowAccum01.coerceIn(0f, 0.96f)
        val base = if (elevM > 3.5f && snowCov > 0.02f) {
            val blend = (snowCov * (0.76f + ((elevM - 20f) / 340f).coerceIn(0f, 0.35f))).coerceIn(0f, 0.95f)
            val sr = (Color.red(rawBase) + ((234 - Color.red(rawBase)) * blend).toInt()).coerceIn(0, 255)
            val sg = (Color.green(rawBase) + ((243 - Color.green(rawBase)) * blend).toInt()).coerceIn(0, 255)
            val sb = (Color.blue(rawBase) + ((252 - Color.blue(rawBase)) * blend).toInt()).coerceIn(0, 255)
            Color.rgb(sr, sg, sb)
        } else {
            rawBase
        }
        if (nightDim >= 0.99f) return base
        val r = (Color.red(base) * nightDim).toInt().coerceIn(6, 255)
        val g = (Color.green(base) * nightDim).toInt().coerceIn(10, 255)
        val b = (Color.blue(base) * nightDim).toInt().coerceIn(18, 255)
        return Color.rgb(r, g, b)
    }

    private fun buildPlayerAircraftParachuteAndMachCone() {
        val ej = engine.ejectSystem
        if (ej.phase != PilotFlightPhase.IN_COCKPIT_JET) {
            // Render pilot + steerable ram-air parachute canopy in 3D
            val px = engine.renderPosX
            val py = engine.renderPosY
            val pz = engine.renderPosZ
            batch.pushOrientedBox(
                true, px, py, pz,
                0f, 0f, -1f, 1f, 0f, 0f, 0f, 1f, 0f,
                0.35f, 0.35f, 0.85f,
                0xFFF59E0B.toInt(), 0xFF334155.toInt(), 0xFF1E293B.toInt(),
            )
            if (ej.canopyInflation01 > 0.06f) {
                val inf = ej.canopyInflation01
                val span = 4.6f * inf
                val chord = 1.85f * inf
                val chH = cos(ej.chuteHeadingRad)
                val shH = sin(ej.chuteHeadingRad)
                val rx = chH; val rz = shH
                val fx = shH; val fz = -chH
                val cy = py + 4.8f * inf
                for (cell in -3..2) {
                    val u0 = cell / 3.0f
                    val u1 = (cell + 1) / 3.0f
                    val arch0 = cos(u0 * 0.9f) * 0.85f
                    val arch1 = cos(u1 * 0.9f) * 0.85f
                    val col = if ((cell and 1) == 0) 0xFFF97316.toInt() else 0xFFF8FAFC.toInt()
                    batch.pushQuad(
                        true,
                        px + rx * u0 * span - fx * chord, cy + arch0, pz + rz * u0 * span - fz * chord, col,
                        px + rx * u1 * span - fx * chord, cy + arch1, pz + rz * u1 * span - fz * chord, col,
                        px + rx * u1 * span + fx * chord, cy + arch1 + 0.2f, pz + rz * u1 * span + fz * chord, col,
                        px + rx * u0 * span + fx * chord, cy + arch0 + 0.2f, pz + rz * u0 * span + fz * chord, col,
                    )
                }
                batch.pushLine(px - rx * span * 0.75f, cy, pz - rz * span * 0.75f, 0xCCCBD5E1.toInt(), px, py + 0.5f, pz, 0xCCCBD5E1.toInt())
                batch.pushLine(px + rx * span * 0.75f, cy, pz + rz * span * 0.75f, 0xCCCBD5E1.toInt(), px, py + 0.5f, pz, 0xCCCBD5E1.toInt())
            }
            if (ej.ghostJetActive) {
                buildSculptedFighterJet3D(
                    ej.ghostX, ej.ghostY, ej.ghostZ,
                    ej.ghostFwdX, ej.ghostFwdY, ej.ghostFwdZ,
                    ej.ghostRightX, ej.ghostRightY, ej.ghostRightZ,
                    ej.ghostUpX, ej.ghostUpY, ej.ghostUpZ,
                    isNighthawk = engine.dogfightSystem.playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK,
                    isHostile = false,
                    leftThrust = 0.65f,
                    rightThrust = 0.65f,
                )
            }
            return
        }

        if (engine.cameraMode != FlightCameraMode.COCKPIT_HUD) {
            val cadAero = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.FLIGHT_SIM,
            )
            if (cadAero != null) {
                batch.pushCompiledCadAsset(
                    asset = cadAero,
                    worldX = engine.renderPosX, worldY = engine.renderPosY, worldZ = engine.renderPosZ,
                    rightX = engine.renderRightX, rightY = engine.renderRightY, rightZ = engine.renderRightZ,
                    upX = engine.renderUpX, upY = engine.renderUpY, upZ = engine.renderUpZ,
                    fwdX = engine.renderFwdX, fwdY = engine.renderFwdY, fwdZ = engine.renderFwdZ,
                    renderScaleOverride = cadAero.scaleMeters.coerceIn(3.5f, 16.0f) * 0.58f,
                )
            } else {
                val isNighthawk = engine.dogfightSystem.playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK
                buildSculptedFighterJet3D(
                    engine.renderPosX, engine.renderPosY, engine.renderPosZ,
                    engine.renderFwdX, engine.renderFwdY, engine.renderFwdZ,
                    engine.renderRightX, engine.renderRightY, engine.renderRightZ,
                    engine.renderUpX, engine.renderUpY, engine.renderUpZ,
                    isNighthawk = isNighthawk,
                    isHostile = false,
                    leftThrust = engine.leftJetThrust01,
                    rightThrust = engine.rightJetThrust01,
                    elevDeflect = engine.yokePitchInput,
                    ailDeflect = (engine.yokeRollInput + engine.flapShiftInput * 0.65f).coerceIn(-1f, 1f),
                    rudDeflect = engine.rudderInput,
                    flapDroop = (engine.flapDeflection01 * 0.44f) + kotlin.math.abs(engine.flapShiftInput) * 0.14f,
                )
            }

            // Transonic Prandtl-Glauert Mach Vapor Condensation Cone (Mach 0.86..1.14)
            val vapor01 = engine.machVaporCone01
            if (vapor01 > 0.04f) {
                val coneAlpha = (vapor01 * 155f).toInt().coerceIn(20, 175)
                val coneCol = Color.argb(coneAlpha, 232, 246, 255)
                val apexX = engine.renderPosX + engine.renderFwdX * 1.4f
                val apexY = engine.renderPosY + engine.renderFwdY * 1.4f
                val apexZ = engine.renderPosZ + engine.renderFwdZ * 1.4f
                val skirtX = engine.renderPosX - engine.renderFwdX * 4.8f
                val skirtY = engine.renderPosY - engine.renderFwdY * 4.8f
                val skirtZ = engine.renderPosZ - engine.renderFwdZ * 4.8f
                batch.pushTaperedPrism(
                    opaque = false,
                    x0 = apexX, y0 = apexY, z0 = apexZ,
                    x1 = skirtX, y1 = skirtY, z1 = skirtZ,
                    r0 = 0.85f, r1 = 5.4f + 1.8f * vapor01,
                    sides = 14,
                    col0 = coneCol,
                    col1 = Color.argb((coneAlpha * 0.25f).toInt(), 210, 238, 255),
                )
            }

            // Low-altitude aerodynamic ground-effect dust/mist cushion ribbons when skimming terrain (< 22 m AGL)
            if (engine.groundEffectFactor01 > 0.08f) {
                val geAlpha = (engine.groundEffectFactor01 * 130f).toInt().coerceIn(18, 145)
                val geCol = Color.argb(geAlpha, 186, 240, 255)
                val gy = engine.roundedTerrainElevationAt(engine.renderPosX, engine.renderPosZ) + 0.9f
                batch.pushRing3D(
                    opaque = false,
                    cx = engine.renderPosX, cy = gy, cz = engine.renderPosZ,
                    nx = 0f, ny = 1f, nz = 0f,
                    radius = 6.5f + 4.5f * engine.groundEffectFactor01,
                    tubeHalfWidth = 0.75f,
                    segs = 16,
                    col = geCol,
                )
            }
        }
    }

    private fun buildSculptedFighterJet3D(
        px: Float, py: Float, pz: Float,
        fx: Float, fy: Float, fz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        isNighthawk: Boolean,
        isHostile: Boolean,
        leftThrust: Float,
        rightThrust: Float,
        elevDeflect: Float = 0f,
        ailDeflect: Float = 0f,
        rudDeflect: Float = 0f,
        flapDroop: Float = 0f,
    ) {
        val hullTop = when {
            isHostile -> 0xFF7F1D1D.toInt()
            isNighthawk -> 0xFF232C3B.toInt()
            else -> 0xFF64748B.toInt()
        }
        val hullMid = when {
            isHostile -> 0xFF5C1515.toInt()
            isNighthawk -> 0xFF1A222E.toInt()
            else -> 0xFF475569.toInt()
        }
        val hullBelly = when {
            isHostile -> 0xFF330C0C.toInt()
            isNighthawk -> 0xFF0E141E.toInt()
            else -> 0xFF334155.toInt()
        }

        fun jx(lf: Float, lu: Float, lr: Float) = px + fx * lf + ux * lu + rx * lr
        fun jy(lf: Float, lu: Float, lr: Float) = py + fy * lf + uy * lu + ry * lr
        fun jz(lf: Float, lu: Float, lr: Float) = pz + fz * lf + uz * lu + rz * lr

        fun jTri(v0: FloatArray, v1: FloatArray, v2: FloatArray, c0: Int, c1: Int, c2: Int) {
            batch.pushTri(
                true,
                jx(v0[0], v0[1], v0[2]), jy(v0[0], v0[1], v0[2]), jz(v0[0], v0[1], v0[2]), c0,
                jx(v1[0], v1[1], v1[2]), jy(v1[0], v1[1], v1[2]), jz(v1[0], v1[1], v1[2]), c1,
                jx(v2[0], v2[1], v2[2]), jy(v2[0], v2[1], v2[2]), jz(v2[0], v2[1], v2[2]), c2,
            )
        }

        val rudOff = rudDeflect * 0.28f
        val ailOff = ailDeflect * 0.24f
        val tailPitchOff = elevDeflect * 0.22f

        if (isNighthawk) {
            // Faceted Hopalong Polyhedral F-117A Nighthawk (thickened delta airfoils, W-grid intakes, 5-pane ITO glass, elevons & platypus slot)
            val v = arrayOf(
                floatArrayOf(5.80f, -0.10f, 0.0f),              // 0: Sharp needle nose apex
                floatArrayOf(2.25f, 0.48f, 0.0f),               // 1: Forward V-canopy apex
                floatArrayOf(0.55f, 0.98f, 0.0f),               // 2: High faceted pyramid crown
                floatArrayOf(-2.45f, 0.36f, 0.0f),              // 3: Dorsal spine aft ridge
                floatArrayOf(-4.55f, 0.06f, -1.08f),            // 4: Platypus exhaust L
                floatArrayOf(-4.55f, 0.06f, 1.08f),             // 5: Platypus exhaust R
                floatArrayOf(1.98f, -0.05f, -1.22f),            // 6: Left chine intake corner
                floatArrayOf(1.98f, -0.05f, 1.22f),             // 7: Right chine intake corner
                floatArrayOf(-2.95f, -0.08f, -6.20f),           // 8: Left 67.5-deg swept arrow wingtip
                floatArrayOf(-3.68f, -0.06f, -4.45f),           // 9: Left serrated trailing notch
                floatArrayOf(-2.95f, -0.08f, 6.20f),            // 10: Right 67.5-deg swept arrow wingtip
                floatArrayOf(-3.68f, -0.06f, 4.45f),            // 11: Right serrated trailing notch
                floatArrayOf(-5.18f, 1.38f, -1.58f + rudOff),   // 12: Left butterfly V-tail apex
                floatArrayOf(-5.18f, 1.38f, 1.58f + rudOff),    // 13: Right butterfly V-tail apex
                floatArrayOf(-4.30f, 0.04f, 0.0f),              // 14: Center tail keel
                floatArrayOf(0.45f, -0.36f, 0.0f),              // 15: Lower stealth belly facet apex
            )
            val goldIr = if (isHostile) 0xFFDC2626.toInt() else 0xFFD99B26.toInt()
            val wGridCol = 0xFF0A0F18.toInt()

            // Quad Pitot nose sensor probe & faceted nose pyramid
            batch.pushTaperedPrism(true, jx(5.75f, -0.10f, 0f), jy(5.75f, -0.10f, 0f), jz(5.75f, -0.10f, 0f), jx(6.35f, -0.10f, 0f), jy(6.35f, -0.10f, 0f), jz(6.35f, -0.10f, 0f), 0.04f, 0.015f, 6, 0xFF94A3B8.toInt(), 0xFFE2E8F0.toInt(), capEnds = true)
            jTri(v[6], v[9], v[8], hullMid, hullMid, hullTop)
            jTri(v[6], v[8], v[9], hullBelly, hullBelly, hullBelly)
            jTri(v[6], v[4], v[9], hullTop, hullMid, hullMid)
            jTri(v[6], v[9], v[4], hullBelly, hullBelly, hullBelly)
            jTri(v[7], v[10], v[11], hullMid, hullTop, hullMid)
            jTri(v[7], v[11], v[10], hullBelly, hullBelly, hullBelly)
            jTri(v[7], v[11], v[5], hullTop, hullMid, hullMid)
            jTri(v[7], v[5], v[11], hullBelly, hullBelly, hullBelly)

            jTri(v[0], v[1], v[6], hullTop, hullTop, hullMid)
            jTri(v[0], v[7], v[1], hullTop, hullMid, hullTop)
            jTri(v[1], v[2], v[6], goldIr, goldIr, hullMid)
            jTri(v[1], v[7], v[2], goldIr, hullMid, goldIr)
            jTri(v[2], v[3], v[6], hullTop, hullMid, hullMid)
            jTri(v[2], v[7], v[3], hullTop, hullMid, hullMid)
            jTri(v[3], v[4], v[6], hullMid, hullBelly, hullMid)
            jTri(v[3], v[14], v[4], hullMid, hullBelly, hullBelly)
            jTri(v[3], v[5], v[14], hullMid, hullBelly, hullBelly)
            jTri(v[3], v[7], v[5], hullMid, hullMid, hullBelly)

            // Belly diamond hull & flush weapons-bay seam
            jTri(v[0], v[6], v[15], hullBelly, hullBelly, hullBelly)
            jTri(v[0], v[15], v[7], hullBelly, hullBelly, hullBelly)
            jTri(v[15], v[6], v[4], hullBelly, hullBelly, hullBelly)
            jTri(v[15], v[4], v[14], hullBelly, hullBelly, hullBelly)
            jTri(v[15], v[14], v[5], hullBelly, hullBelly, hullBelly)
            jTri(v[15], v[5], v[7], hullBelly, hullBelly, hullBelly)

            // Butterfly canted V-tails + actuated trailing-edge elevon facets + W-grid RAM intakes
            jTri(v[4], v[14], v[12], hullMid, hullMid, 0xFF4B6078.toInt())
            jTri(v[4], v[12], v[14], hullBelly, 0xFF4B6078.toInt(), hullBelly)
            jTri(v[5], v[13], v[14], hullMid, 0xFF4B6078.toInt(), hullMid)
            jTri(v[5], v[14], v[13], hullBelly, hullBelly, 0xFF4B6078.toInt())
            for (side in intArrayOf(-1, 1)) {
                val sf = side.toFloat()
                // W-grid radar-absorbing engine intake plenum
                batch.pushOrientedBox(
                    true,
                    jx(0.95f, 0.24f, sf * 0.92f), jy(0.95f, 0.24f, sf * 0.92f), jz(0.95f, 0.24f, sf * 0.92f),
                    fx, fy, fz, rx, ry, rz, ux, uy, uz,
                    0.48f, 0.30f, 0.14f,
                    wGridCol, 0xFF1E293B.toInt(), hullBelly,
                )
                // Articulated elevon trailing surface
                batch.pushOrientedBox(
                    true,
                    jx(-3.88f, -0.05f - flapDroop + elevDeflect * 0.12f + sf * ailOff * 0.45f, sf * 2.85f),
                    jy(-3.88f, -0.05f - flapDroop + elevDeflect * 0.12f + sf * ailOff * 0.45f, sf * 2.85f),
                    jz(-3.88f, -0.05f - flapDroop + elevDeflect * 0.12f + sf * ailOff * 0.45f, sf * 2.85f),
                    fx, fy, fz, rx, ry, rz, ux, uy, uz,
                    0.34f, 1.32f, 0.045f,
                    hullMid, hullTop, hullBelly,
                )
            }
            val crease = 0xFF64748B.toInt()
            for ((a, b) in arrayOf(0 to 6, 0 to 7, 0 to 2, 6 to 8, 7 to 10, 4 to 12, 5 to 13, 1 to 6, 1 to 7)) {
                batch.pushLine(
                    jx(v[a][0], v[a][1], v[a][2]), jy(v[a][0], v[a][1], v[a][2]), jz(v[a][0], v[a][1], v[a][2]), crease,
                    jx(v[b][0], v[b][1], v[b][2]), jy(v[b][0], v[b][1], v[b][2]), jz(v[b][0], v[b][1], v[b][2]), crease,
                )
            }
            if (!isHostile && (engine.wingIceAccum01 > 0.05f || engine.wingDeIceEnabled)) {
                val bootCol = if (engine.wingDeIceEnabled) {
                    if (engine.deIceBootPulse01 > 0.5f) 0xFFF59E0B.toInt() else 0xFF38BDF8.toInt()
                } else {
                    0xFFE0F2FE.toInt()
                }
                val rEdge = 0.08f + 0.14f * engine.wingIceAccum01
                for ((a, b) in arrayOf(6 to 8, 7 to 10)) {
                    batch.pushTaperedPrism(
                        true,
                        jx(v[a][0], v[a][1], v[a][2]), jy(v[a][0], v[a][1], v[a][2]), jz(v[a][0], v[a][1], v[a][2]),
                        jx(v[b][0], v[b][1], v[b][2]), jy(v[b][0], v[b][1], v[b][2]), jz(v[b][0], v[b][1], v[b][2]),
                        rEdge, rEdge * 0.72f, 6, bootCol, bootCol, capEnds = true,
                    )
                }
            }
            val exhaustCol = 0xCC38BDF8.toInt()
            batch.pushOrientedBox(true, jx(-4.48f, 0.06f, 0f), jy(-4.48f, 0.06f, 0f), jz(-4.48f, 0.06f, 0f), fx, fy, fz, rx, ry, rz, ux, uy, uz, 0.18f, 1.02f, 0.065f, 0xFF0A141E.toInt(), 0xFF334155.toInt(), hullBelly)
            batch.pushLine(jx(v[4][0], v[4][1], v[4][2]), jy(v[4][0], v[4][1], v[4][2]), jz(v[4][0], v[4][1], v[4][2]), exhaustCol, jx(v[14][0], v[14][1], v[14][2]), jy(v[14][0], v[14][1], v[14][2]), jz(v[14][0], v[14][1], v[14][2]), exhaustCol)
            batch.pushLine(jx(v[14][0], v[14][1], v[14][2]), jy(v[14][0], v[14][1], v[14][2]), jz(v[14][0], v[14][1], v[14][2]), exhaustCol, jx(v[5][0], v[5][1], v[5][2]), jy(v[5][0], v[5][1], v[5][2]), jz(v[5][0], v[5][1], v[5][2]), exhaustCol)
            return
        }

        // High-Detail Chined F-35A Lightning II / Twin-Engine Aggressor Tactical Fighter
        val canopyGold = if (isHostile) 0xFFF59E0B.toInt() else 0xFFEAB308.toInt()
        val canopyEdge = if (isHostile) 0xFF7F1D1D.toInt() else 0xFF1E293B.toInt()
        val wingTipTrim = if (isHostile) 0xFFEF4444.toInt() else 0xFF38BDF8.toInt()
        val intakeDark = 0xFF090F17.toInt()
        val f = arrayOf(
            floatArrayOf(5.55f, -0.05f, 0.0f),              // 0: Sharp chined radome apex
            floatArrayOf(2.85f, 0.36f, 0.0f),               // 1: Canopy bow / windshield base
            floatArrayOf(1.10f, 0.88f, 0.0f),               // 2: Bubble canopy crown apex
            floatArrayOf(-0.65f, 0.62f, 0.0f),              // 3: Aft canopy turtleback
            floatArrayOf(-4.45f, 0.30f, 0.0f),              // 4: Engine shroud aft lip
            floatArrayOf(2.10f, 0.02f, -0.96f),             // 5: L DSI intake lip outer
            floatArrayOf(2.10f, 0.02f, 0.96f),              // 6: R DSI intake lip outer
            floatArrayOf(-1.85f, 0.04f, -0.94f),            // 7: L wing root trailing
            floatArrayOf(-1.85f, 0.04f, 0.94f),             // 8: R wing root trailing
            floatArrayOf(-0.95f, 0.06f, -5.55f),            // 9: L diamond wingtip leading
            floatArrayOf(-2.05f, 0.06f, -5.25f),            // 10: L diamond wingtip trailing
            floatArrayOf(-0.95f, 0.06f, 5.55f),             // 11: R diamond wingtip leading
            floatArrayOf(-2.05f, 0.06f, 5.25f),             // 12: R diamond wingtip trailing
            floatArrayOf(-4.65f, 1.56f, -1.32f + rudOff),   // 13: L canted vertical fin top
            floatArrayOf(-4.65f, 1.56f, 1.32f + rudOff),    // 14: R canted vertical fin top
            floatArrayOf(-4.85f, 0.06f + tailPitchOff, -2.75f), // 15: L taileron outer tip
            floatArrayOf(-4.85f, 0.06f + tailPitchOff, 2.75f),  // 16: R taileron outer tip
            floatArrayOf(2.65f, -0.22f, 0.0f),              // 17: Forward ventral EOTS keel
            floatArrayOf(-0.35f, -0.38f, 0.0f),             // 18: Mid ventral weapons-bay keel
            floatArrayOf(-4.05f, -0.24f, 0.0f),             // 19: Aft ventral nozzle keel
            floatArrayOf(2.55f, 0.24f, -0.52f),             // 20: L LEX chine forward shoulder
            floatArrayOf(2.55f, 0.24f, 0.52f),              // 21: R LEX chine forward shoulder
        )

        // Nose cone & Pitot + Sapphire EOTS Electro-Optical pod under chin
        batch.pushTaperedPrism(true, jx(4.45f, -0.02f, 0f), jy(4.45f, -0.02f, 0f), jz(4.45f, -0.02f, 0f), jx(5.85f, -0.06f, 0f), jy(5.85f, -0.06f, 0f), jz(5.85f, -0.06f, 0f), 0.36f, 0.035f, 12, hullMid, hullTop, capEnds = true)
        batch.pushOctaSphere(true, jx(3.15f, -0.26f, 0f), jy(3.15f, -0.26f, 0f), jz(3.15f, -0.26f, 0f), 0.18f, 0.12f, 0.14f, 0xFF0EA5E9.toInt(), 0xFF0284C7.toInt(), 0xFF0F172A.toInt(), 8)

        // Forward fuselage & chined LEX strakes
        jTri(f[0], f[1], f[20], hullTop, canopyEdge, hullMid)
        jTri(f[0], f[21], f[1], hullTop, hullMid, canopyEdge)
        jTri(f[20], f[1], f[5], hullMid, canopyEdge, hullMid)
        jTri(f[21], f[6], f[1], hullMid, hullMid, canopyEdge)

        // Multi-pane Golden ITO Bubble Canopy (clean lofted shell + internal dark cockpit coaming; zero Z-fighting overlap!)
        jTri(f[1], f[2], f[5], canopyGold, canopyGold, canopyEdge)
        jTri(f[1], f[6], f[2], canopyGold, canopyEdge, canopyGold)
        jTri(f[2], f[3], f[5], canopyGold, hullTop, canopyEdge)
        jTri(f[2], f[6], f[3], canopyGold, canopyEdge, hullTop)
        batch.pushOrientedEllipsoid3D(
            true,
            jx(1.25f, 0.56f, 0f), jy(1.25f, 0.56f, 0f), jz(1.25f, 0.56f, 0f),
            fx, fy, fz, rx, ry, rz, ux, uy, uz,
            halfF = 1.48f, halfR = 0.42f, halfU = 0.34f,
            colTop = canopyGold, colMid = 0xFFD99B26.toInt(), colBot = canopyEdge,
            lonSegs = 16,
        )
        // Dorsal spine fuselage & closed multi-chine belly hull
        jTri(f[3], f[4], f[7], hullTop, hullMid, hullMid)
        jTri(f[3], f[7], f[5], hullTop, hullMid, hullMid)
        jTri(f[3], f[8], f[4], hullTop, hullMid, hullMid)
        jTri(f[3], f[6], f[8], hullTop, hullMid, hullMid)
        jTri(f[0], f[5], f[17], hullBelly, hullBelly, hullBelly)
        jTri(f[0], f[17], f[6], hullBelly, hullBelly, hullBelly)
        jTri(f[17], f[5], f[18], hullBelly, hullBelly, hullBelly)
        jTri(f[17], f[18], f[6], hullBelly, hullBelly, hullBelly)
        jTri(f[18], f[5], f[7], hullBelly, hullBelly, hullMid)
        jTri(f[18], f[6], f[8], hullBelly, hullBelly, hullMid)
        jTri(f[18], f[7], f[19], hullBelly, hullMid, hullBelly)
        jTri(f[18], f[19], f[8], hullBelly, hullBelly, hullMid)
        jTri(f[7], f[4], f[19], hullMid, hullBelly, hullBelly)
        jTri(f[8], f[19], f[4], hullMid, hullBelly, hullBelly)

        // Cambered Main Wings (thickened upper/lower skins), DSI Side Intakes, Flaperons, Wingtip AIM-9X Missiles & Pylons
        jTri(f[5], f[10], f[9], hullTop, hullMid, wingTipTrim)
        jTri(f[5], f[9], f[10], hullBelly, hullBelly, hullBelly)
        jTri(f[5], f[7], f[10], hullTop, hullMid, hullMid)
        jTri(f[5], f[10], f[7], hullBelly, hullBelly, hullBelly)
        jTri(f[6], f[11], f[12], hullTop, wingTipTrim, hullMid)
        jTri(f[6], f[12], f[11], hullBelly, hullBelly, hullBelly)
        jTri(f[6], f[12], f[8], hullTop, hullMid, hullMid)
        jTri(f[6], f[8], f[12], hullBelly, hullBelly, hullBelly)

        // Canted twin vertical fins + all-moving stealth tailerons
        jTri(f[7], f[15], f[4], hullMid, hullMid, hullMid)
        jTri(f[7], f[4], f[15], hullBelly, hullBelly, hullBelly)
        jTri(f[8], f[4], f[16], hullMid, hullMid, hullMid)
        jTri(f[8], f[16], f[4], hullBelly, hullBelly, hullBelly)
        jTri(f[7], f[4], f[13], hullMid, hullMid, wingTipTrim)
        jTri(f[7], f[13], f[4], hullBelly, wingTipTrim, hullBelly)
        jTri(f[8], f[14], f[4], hullMid, wingTipTrim, hullMid)
        jTri(f[8], f[4], f[14], hullBelly, hullBelly, wingTipTrim)

        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            // Diverterless Supersonic Inlet (DSI) cowl & recessed dark compressor intake tunnel
            batch.pushOrientedBox(
                true,
                jx(1.72f, -0.02f, s * 0.94f), jy(1.72f, -0.02f, s * 0.94f), jz(1.72f, -0.02f, s * 0.94f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.76f, 0.24f, 0.24f,
                hullTop, hullMid, intakeDark,
            )
            batch.pushOrientedBox(
                true,
                jx(2.42f, -0.02f, s * 0.94f), jy(2.42f, -0.02f, s * 0.94f), jz(2.42f, -0.02f, s * 0.94f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.08f, 0.19f, 0.18f,
                intakeDark, intakeDark, intakeDark,
            )
            // Articulated trailing-edge flaperon & upward-pivoting high-drag spoiler panel!
            batch.pushOrientedBox(
                true,
                jx(-2.15f, 0.04f + flapDroop * 0.55f + s * ailOff * 0.55f, s * 3.15f),
                jy(-2.15f, 0.04f + flapDroop * 0.55f + s * ailOff * 0.55f, s * 3.15f),
                jz(-2.15f, 0.04f + flapDroop * 0.55f + s * ailOff * 0.55f, s * 3.15f),
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                0.42f, 1.48f, 0.045f,
                hullMid, hullTop, wingTipTrim,
            )
            if (flapDroop > 0.04f) {
                // Hinged wing spoiler panel pivoted upward (~38 deg) to visibly create aerodynamic drag!
                val liftH = flapDroop * 0.72f
                batch.pushQuad(
                    true,
                    jx(-1.62f, 0.10f, s * 1.45f), jy(-1.62f, 0.10f, s * 1.45f), jz(-1.62f, 0.10f, s * 1.45f), hullTop,
                    jx(-1.62f, 0.10f, s * 3.65f), jy(-1.62f, 0.10f, s * 3.65f), jz(-1.62f, 0.10f, s * 3.65f), hullTop,
                    jx(-2.36f, 0.10f + liftH, s * 3.55f), jy(-2.36f, 0.10f + liftH, s * 3.55f), jz(-2.36f, 0.10f + liftH, s * 3.55f), 0xFFEF4444.toInt(),
                    jx(-2.36f, 0.10f + liftH, s * 1.45f), jy(-2.36f, 0.10f + liftH, s * 1.45f), jz(-2.36f, 0.10f + liftH, s * 1.45f), 0xFFEF4444.toInt(),
                )
            }
            // Wingtip AIM-9X launch rail + missile cylinder + nav strobe
            batch.pushTaperedPrism(
                true,
                jx(-0.45f, 0.06f, s * 5.62f), jy(-0.45f, 0.06f, s * 5.62f), jz(-0.45f, 0.06f, s * 5.62f),
                jx(-2.35f, 0.06f, s * 5.62f), jy(-2.35f, 0.06f, s * 5.62f), jz(-2.35f, 0.06f, s * 5.62f),
                0.075f, 0.075f, 8, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt(), capEnds = true,
            )
            val navCol = if (side < 0) 0xFFEE4444.toInt() else 0xFF22C55E.toInt()
            batch.pushPoint(jx(-0.95f, 0.06f, s * 5.55f), jy(-0.95f, 0.06f, s * 5.55f), jz(-0.95f, 0.06f, s * 5.55f), navCol, 5.4f)
            if (!isHostile && (engine.wingIceAccum01 > 0.05f || engine.wingDeIceEnabled)) {
                val bootCol = if (engine.wingDeIceEnabled) {
                    if (engine.deIceBootPulse01 > 0.5f) 0xFFF59E0B.toInt() else 0xFF38BDF8.toInt()
                } else {
                    0xFFE0F2FE.toInt()
                }
                val rEdge = 0.08f + 0.14f * engine.wingIceAccum01
                val i0 = if (side < 0) f[5] else f[6]
                val i1 = if (side < 0) f[9] else f[11]
                batch.pushTaperedPrism(
                    true,
                    jx(i0[0], i0[1], i0[2]), jy(i0[0], i0[1], i0[2]), jz(i0[0], i0[1], i0[2]),
                    jx(i1[0], i1[1], i1[2]), jy(i1[0], i1[1], i1[2]), jz(i1[0], i1[1], i1[2]),
                    rEdge, rEdge * 0.72f, 6, bootCol, bootCol, capEnds = true,
                )
            }
        }

        // Twin afterburner exhausts on Aggressor bandits vs single large F135 nozzle on F-35A
        if (isHostile) {
            for (s in floatArrayOf(-0.62f, 0.62f)) {
                val nx = jx(-4.35f, 0.04f, s); val ny = jy(-4.35f, 0.04f, s); val nz = jz(-4.35f, 0.04f, s)
                batch.pushTaperedPrism(true, nx + fx * 0.45f, ny + fy * 0.45f, nz + fz * 0.45f, nx - fx * 0.50f, ny - fy * 0.50f, nz - fz * 0.50f, 0.36f, 0.30f, 12, 0xFF334155.toInt(), 0xFF0F172A.toInt(), capEnds = true)
                val thr = 0.5f * (leftThrust + rightThrust)
                if (thr > 0.22f) {
                    val len = 0.55f + 1.15f * thr
                    batch.pushTaperedPrism(false, nx - fx * 0.46f, ny - fy * 0.46f, nz - fz * 0.46f, nx - fx * (0.46f + len), ny - fy * (0.46f + len), nz - fz * (0.46f + len), 0.26f, 0.04f, 10, 0xEEFB923C.toInt(), 0x22EF4444)
                }
            }
        } else {
            val thr = 0.5f * (leftThrust + rightThrust)
            val nozX = jx(-4.35f, 0.04f, 0f); val nozY = jy(-4.35f, 0.04f, 0f); val nozZ = jz(-4.35f, 0.04f, 0f)
            // Sawtooth outer fairing + variable titanium petal shroud
            batch.pushTaperedPrism(true, nozX + fx * 0.40f, nozY + fy * 0.40f, nozZ + fz * 0.40f, nozX - fx * 0.20f, nozY - fy * 0.20f, nozZ - fz * 0.20f, 0.54f, 0.48f, 16, 0xFF475569.toInt(), 0xFF334155.toInt(), capEnds = true)
            batch.pushTaperedPrism(true, nozX - fx * 0.20f, nozY - fy * 0.20f, nozZ - fz * 0.20f, nozX - fx * 0.58f, nozY - fy * 0.58f, nozZ - fz * 0.58f, 0.46f, 0.36f, 16, 0xFF1E293B.toInt(), 0xFF0F172A.toInt(), capEnds = true)
            if (thr > 0.22f) {
                val len = 0.58f + 1.35f * thr
                val coreCol = if (thr > 0.78f) 0xEE7DD3FC.toInt() else 0xDDFFA726.toInt()
                batch.pushTaperedPrism(false, nozX - fx * 0.50f, nozY - fy * 0.50f, nozZ - fz * 0.50f, nozX - fx * (0.50f + len), nozY - fy * (0.50f + len), nozZ - fz * (0.50f + len), 0.34f, 0.04f, 12, coreCol, 0x22FF5722)
                // Bright inner Mach diamond core
                batch.pushTaperedPrism(false, nozX - fx * 0.55f, nozY - fy * 0.55f, nozZ - fz * 0.55f, nozX - fx * (0.55f + len * 0.46f), nozY - fy * (0.55f + len * 0.46f), nozZ - fz * (0.55f + len * 0.46f), 0.19f, 0.02f, 10, 0xEEFFFFFF.toInt(), coreCol)
            }
        }
    }

    private fun buildDogfightWaypointsBanditsAndOrdnance() {
        val df = engine.dogfightSystem

        // 3D Mission Waypoint Sky-Gate Rings
        for (wpt in df.waypoints) {
            if (!wpt.active || wpt.captured) continue
            val col = if (wpt.isStrikeTarget) 0xCCF43F5E.toInt() else 0xCC38F8FF.toInt()
            batch.pushRing3D(
                opaque = false,
                cx = wpt.wx, cy = wpt.wy, cz = wpt.wz,
                nx = engine.camEyeX - wpt.wx, ny = 0.08f, nz = engine.camEyeZ - wpt.wz,
                radius = wpt.gateRadiusM * 0.42f,
                tubeHalfWidth = 3.6f,
                segs = 24,
                col = col,
            )
        }

        // 3D AI Bandit Fighters & LAN/Internet Multiplayer Peer Aircraft
        for (b in df.bandits) {
            if (!b.active) continue
            val bHide = max(
                engine.viewportCloudFog01 * 0.95f,
                engine.computeCloudSegmentOcclusion01(engine.camEyeX, engine.camEyeY, engine.camEyeZ, b.posX, b.posY, b.posZ),
            )
            if (bHide >= 0.84f) continue
            buildSculptedFighterJet3D(
                b.posX, b.posY, b.posZ,
                b.fwdX, b.fwdY, b.fwdZ,
                b.rightX, b.rightY, b.rightZ,
                b.upX, b.upY, b.upZ,
                isNighthawk = (b.airframeKind == 1),
                isHostile = true,
                leftThrust = b.jetThrust01,
                rightThrust = b.jetThrust01,
            )
        }
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("FLIGHT")) {
            val pHide = max(
                engine.viewportCloudFog01 * 0.95f,
                engine.computeCloudSegmentOcclusion01(engine.camEyeX, engine.camEyeY, engine.camEyeZ, peer.x, peer.y, peer.z),
            )
            if (pHide >= 0.84f) continue
            val cy = cos(peer.yaw); val sy = sin(peer.yaw)
            val cp = cos(peer.pitch); val sp = sin(peer.pitch)
            val cr = cos(peer.roll); val sr = sin(peer.roll)
            val fx = sy * cp; val fy = sp; val fz = -cy * cp
            val rx = cy * cr; val ry = sr; val rz = sy * cr
            val ux = ry * fz - rz * fy; val uy = rz * fx - rx * fz; val uz = rx * fy - ry * fx
            val isPvp = (SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) || (peer.mode == NetMatchMode.COMPETITIVE)
            buildSculptedFighterJet3D(
                peer.x, peer.y, peer.z,
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                isNighthawk = false,
                isHostile = isPvp,
                leftThrust = 0.78f,
                rightThrust = 0.78f,
            )
        }

        // 3D Heat-Seeking Missiles + Soft Volumetric Beer-Lambert Contrail Mist Wisps + Ember Sparks
        for (m in df.missiles) {
            if (!m.active) continue
            val vLen = sqrt(m.velX * m.velX + m.velY * m.velY + m.velZ * m.velZ).coerceAtLeast(1f)
            val ux = m.velX / vLen; val uy = m.velY / vLen; val uz = m.velZ / vLen
            batch.pushTaperedPrism(
                true,
                m.posX + ux * 2.2f, m.posY + uy * 2.2f, m.posZ + uz * 2.2f,
                m.posX - ux * 1.6f, m.posY - uy * 1.6f, m.posZ - uz * 1.6f,
                0.06f, 0.24f, 6, 0xFFF8FAFC.toInt(), 0xFFEF4444.toInt(),
            )
            batch.pushPoint(m.posX - ux * 1.8f, m.posY - uy * 1.8f, m.posZ - uz * 1.8f, 0xEEFFF59D.toInt(), 11.0f)
            val nTrail = min(m.trailCount, m.trailX.size)
            for (k in 0 until nTrail) {
                val tx = m.trailX[k]; val ty = m.trailY[k]; val tz = m.trailZ[k]
                val fade = exp(-k * 0.42f).coerceIn(0.05f, 1f)
                val coreA = (fade * 74f).toInt().coerceIn(5, 76)
                val veilA = (fade * 30f).toInt().coerceIn(3, 34)
                val wRad = 1.0f + k * 0.65f
                val mistCore = Color.argb(coreA, 228, 238, 248)
                val mistVeil = Color.argb(veilA, 200, 218, 236)
                batch.pushOrientedEllipsoid3D(false, tx, ty, tz, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, wRad, wRad * 0.68f, wRad, mistCore, mistCore, mistVeil, 7)
                if (k <= 2) {
                    batch.pushPoint(tx, ty, tz, Color.argb((fade * 210f).toInt(), 255, 190, 96), 7.0f)
                }
            }
        }

        // 25mm Cannon Tracer Bolts
        for (tr in df.tracers) {
            if (!tr.active) continue
            val tx1 = tr.posX + tr.velX * 0.035f
            val ty1 = tr.posY + tr.velY * 0.035f
            val tz1 = tr.posZ + tr.velZ * 0.035f
            batch.pushLine(tr.posX, tr.posY, tr.posZ, 0xFFFFF59D.toInt(), tx1, ty1, tz1, 0xFFFF6D00.toInt())
        }

        // IR Countermeasure Flares
        for (fl in df.flares) {
            if (!fl.active) continue
            batch.pushPoint(fl.posX, fl.posY, fl.posZ, 0xFFFFF176.toInt(), 11.5f)
        }

        // CGI Volumetric Thermal Haze + Shockwave Ring + Incandescent Ember/Debris Spark Particles
        for (ex in df.explosions) {
            if (!ex.active) continue
            val age01 = (ex.ageSec / 1.55f).coerceIn(0f, 1f)
            val rad = ex.maxRadiusM * (0.28f + 0.86f * sqrt(age01))
            val fogAlpha = ((1f - age01) * (1f - age01) * 115f).toInt().coerceIn(4, 120)
            val outerFog = ((1f - age01) * 48f).toInt().coerceIn(2, 52)
            // Soft outer atmospheric thermal fog envelope (replaces cartoon opaque fireball spheres)
            batch.pushOrientedEllipsoid3D(
                false, ex.posX, ex.posY, ex.posZ,
                1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                rad * 0.92f, rad * 0.72f, rad * 0.92f,
                Color.argb(fogAlpha, 245, 158, 72), Color.argb(fogAlpha, 165, 86, 48), Color.argb(outerFog, 64, 52, 48), 10,
            )
            batch.pushOrientedEllipsoid3D(
                false, ex.posX, ex.posY + rad * 0.14f, ex.posZ,
                1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                rad * 1.48f, rad * 1.15f, rad * 1.48f,
                Color.argb(outerFog, 120, 108, 98), Color.argb(outerFog, 78, 72, 68), 0x04303030, 8,
            )
            if (ex.ageSec < 0.35f) {
                val flashA = ((1f - ex.ageSec / 0.35f) * 215f).toInt().coerceIn(10, 220)
                batch.pushOctaSphere(false, ex.posX, ex.posY, ex.posZ, rad * 0.38f, rad * 0.38f, rad * 0.38f, Color.argb(flashA, 255, 250, 210), Color.argb(flashA, 255, 200, 90), Color.argb((flashA * 0.5f).toInt(), 255, 120, 30), 8)
                batch.pushRing3D(false, ex.posX, ex.posY, ex.posZ, 0f, 1f, 0f, rad * 1.35f, rad * 0.08f, 20, Color.argb((flashA * 0.72f).toInt(), 254, 240, 195))
            }
            // 18 radial ballistic incandescent sparks & aircraft debris streaks
            val emberAlpha = ((1f - age01) * 235f).toInt().coerceIn(10, 240)
            val eColHead = Color.argb(emberAlpha, 255, 232, 145)
            val eColTail = Color.argb((emberAlpha * 0.45f).toInt(), 255, 100, 24)
            for (spIdx in 0 until 18) {
                val phi = spIdx * 2.3999631f
                val el = (((spIdx * 7) % 11) / 5.0f) - 1.0f
                val rH = sqrt((1f - el * el).coerceAtLeast(0.05f))
                val dx = cos(phi) * rH
                val dz = sin(phi) * rH
                val speed = 28f + (spIdx % 5) * 14f
                val dragT = (1f - exp(-ex.ageSec * 1.4f)) / 1.4f
                val sx0 = ex.posX + dx * speed * dragT
                val sy0 = ex.posY + el * speed * dragT - 4.9f * ex.ageSec * ex.ageSec
                val sz0 = ex.posZ + dz * speed * dragT
                val tailScale = speed * 0.09f * (1f - age01 * 0.65f)
                batch.pushLine(sx0, sy0, sz0, eColHead, sx0 - dx * tailScale, sy0 - el * tailScale + 0.6f, sz0 - dz * tailScale, eColTail)
                batch.pushPoint(sx0, sy0, sz0, eColHead, 5.2f)
            }
        }
    }

    private fun buildPartingVolumetricClouds(daySun: Boolean) {
        val px = engine.renderPosX
        val pz = engine.renderPosZ
        val sunEl = engine.sunElevationDeg
        // Mirror Software 3D+ atmosphere-graded flat fog sheet palettes (Daylight / Sunset / Night Moonlit)
        val cloudPalette = when {
            sunEl >= 8.0f -> intArrayOf(0xC8FFFFFF.toInt(), 0xB4DCEAF8.toInt(), 0x8A7A8CA8.toInt())
            sunEl >= -3.5f -> {
                val t = ((sunEl + 3.5f) / 11.5f).coerceIn(0f, 1f)
                val rT = (246 + (9 * t)).toInt().coerceIn(0, 255)
                val gT = (165 + (78 * t)).toInt().coerceIn(0, 255)
                val bT = (112 + (112 * t)).toInt().coerceIn(0, 255)
                intArrayOf(
                    Color.argb(198, rT, gT, bT),
                    Color.argb(170, (128 + 90 * t).toInt(), (110 + 96 * t).toInt(), (132 + 72 * t).toInt()),
                    Color.argb(136, 57, 62, 94),
                )
            }
            else -> intArrayOf(0xA858729A.toInt(), 0x902C3D5E.toInt(), 0x7A162238.toInt())
        }
        val topArgb = cloudPalette[0]
        val midArgb = cloudPalette[1]
        val botArgb = cloudPalette[2]

        var visClouds = 0
        for (i in engine.cloudPool.indices) {
            if (visClouds >= cloudSortIdx.size) break
            val cl = engine.cloudPool[i]
            // Stage 130: World-locked toroidal wrap relative to aircraft (fixes OpenGL clouds drifting with the jet!)
            val dxRel = engine.wrapCloudDelta(cl.relX - px)
            val dzRel = engine.wrapCloudDelta(cl.relZ - pz)
            val distSq = dxRel * dxRel + dzRel * dzRel
            if (distSq > 3300f * 3300f) continue
            val wx = px + dxRel
            val wz = pz + dzRel
            val dCam = (wx - engine.camEyeX) * (wx - engine.camEyeX) + (wz - engine.camEyeZ) * (wz - engine.camEyeZ)
            cloudSortIdx[visClouds] = i
            cloudSortDist[visClouds] = dCam
            visClouds++
        }
        // Back-to-front cloud sort for clean translucent alpha layering without GL sorting flicker
        for (a in 1 until visClouds) {
            val kIdx = cloudSortIdx[a]; val kD = cloudSortDist[a]
            var b = a - 1
            while (b >= 0 && cloudSortDist[b] < kD) {
                cloudSortIdx[b + 1] = cloudSortIdx[b]; cloudSortDist[b + 1] = cloudSortDist[b]; b--
            }
            cloudSortIdx[b + 1] = kIdx; cloudSortDist[b + 1] = kD
        }

        for (ci in 0 until visClouds) {
            val cl = engine.cloudPool[cloudSortIdx[ci]]
            val dxRel = engine.wrapCloudDelta(cl.relX - px)
            val dzRel = engine.wrapCloudDelta(cl.relZ - pz)
            val wx = px + dxRel
            val wz = pz + dzRel
            val distSq = dxRel * dxRel + dzRel * dzRel
            val cy = cl.baseY + cl.thicknessV * 0.35f
            val stormExpand = 1.0f + 0.34f * engine.flightCloudCover01 + 0.32f * engine.flightStormGale01
            val rx = cl.radiusH * 0.92f * stormExpand
            val flatH = (cl.thicknessV * 0.24f * (1.0f + 0.20f * engine.flightStormGale01)).coerceIn(10f, 52f)
            val part = cl.wakeParting01
            val viewedFromAbove = engine.camEyeY > (cy + flatH * 0.45f)
            val stormDarkBot = if (!viewedFromAbove && engine.flightStormGale01 > 0.25f) 0xA8334155.toInt() else botArgb

            if (cl.morphology.isWispy) {
                if (part > 0.06f) {
                    val latX = -cl.cutFwdZ; val latZ = cl.cutFwdX
                    val gap = (34f + rx * 0.72f) * part
                    batch.pushOctaSphere(false, wx - latX * gap, cy, wz - latZ * gap, rx * 1.15f, flatH * 0.55f, rx * 0.65f, topArgb, midArgb, stormDarkBot, 12)
                    batch.pushOctaSphere(false, wx + latX * gap, cy, wz + latZ * gap, rx * 1.15f, flatH * 0.55f, rx * 0.65f, topArgb, midArgb, stormDarkBot, 12)
                } else {
                    batch.pushOctaSphere(false, wx, cy, wz, rx * 1.65f, flatH * 0.48f, rx * 0.72f, topArgb, midArgb, stormDarkBot, 12)
                }
                continue
            }

            if (part > 0.04f) {
                val latX = -cl.cutFwdZ
                val latZ = cl.cutFwdX
                val gap = (34f + rx * 0.78f) * part
                val lift = 10f * part
                batch.pushOctaSphere(false, wx - latX * gap, cy + lift, wz - latZ * gap, rx * 1.25f, flatH * 0.72f, rx * 0.95f, topArgb, midArgb, stormDarkBot, 12)
                batch.pushOctaSphere(false, wx + latX * gap, cy + lift, wz + latZ * gap, rx * 1.25f, flatH * 0.72f, rx * 0.95f, topArgb, midArgb, stormDarkBot, 12)
                if (cl.draggedFogMass01 > 0.04f) {
                    val dragA = (cl.draggedFogMass01 * 135f).toInt().coerceIn(14, 150)
                    val dragTop = (dragA shl 24) or (topArgb and 0x00FFFFFF)
                    val dragMid = ((dragA * 3 / 4) shl 24) or (midArgb and 0x00FFFFFF)
                    for (s in 1..3) {
                        val f = s / 3.0f
                        batch.pushOctaSphere(
                            false,
                            wx + cl.cutOffsetRelX + cl.dragDispX * f,
                            cy + cl.dragDispY * f,
                            wz + cl.cutOffsetRelZ + cl.dragDispZ * f,
                            rx * (0.52f - 0.10f * s),
                            flatH * (0.58f - 0.10f * s),
                            rx * (0.52f - 0.10f * s),
                            dragTop, dragMid, dragMid, 10,
                        )
                    }
                }
            } else if (viewedFromAbove) {
                // Stage 131: Distinct Above-Cloud Morphology — broad sunlit rolling stratocumulus sea + billowing cauliflower anvil turrets!
                batch.pushOctaSphere(false, wx, cy - flatH * 0.12f, wz, rx * 1.56f, flatH * 0.56f, rx * 1.38f, topArgb, midArgb, stormDarkBot, 12)
                val offX = cos(cl.seedPhase) * rx * 0.36f
                val offZ = sin(cl.seedPhase) * rx * 0.36f
                batch.pushOctaSphere(false, wx + offX, cy + flatH * 0.58f, wz + offZ, rx * 0.88f, flatH * 0.92f, rx * 0.82f, topArgb, topArgb, midArgb, 12)
                if (!cl.isHighCirrus && distSq < 2200f * 2200f) {
                    batch.pushOctaSphere(false, wx - offX * 0.72f, cy + flatH * 0.42f, wz - offZ * 0.72f, rx * 0.74f, flatH * 0.78f, rx * 0.70f, topArgb, topArgb, midArgb, 12)
                }
            } else {
                // Viewed from Below: darker broader flat condensation bases + rain-laden anvil deck
                batch.pushOctaSphere(false, wx, cy - flatH * 0.28f, wz, rx * 1.46f, flatH * 0.54f, rx * 1.26f, midArgb, stormDarkBot, stormDarkBot, 12)
                batch.pushOctaSphere(false, wx, cy + flatH * 0.18f, wz, rx * 1.12f, flatH * 0.68f, rx * 0.96f, topArgb, midArgb, stormDarkBot, 12)
                if (!cl.isHighCirrus && distSq < 1950f * 1950f) {
                    val offX = cos(cl.seedPhase) * rx * 0.42f
                    val offZ = sin(cl.seedPhase) * rx * 0.42f
                    batch.pushOctaSphere(false, wx + offX, cy + flatH * 0.56f, wz + offZ, rx * 0.78f, flatH * 0.64f, rx * 0.72f, topArgb, topArgb, midArgb, 12)
                }
            }
        }
    }

    private fun buildAerodynamicAndFluidStreamlines() {
        val px = engine.renderPosX
        val py = engine.renderPosY
        val pz = engine.renderPosZ
        val span = if (engine.dogfightSystem.playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK) 6.5f else 5.7f

        // Wingtip Helical Bound-Vortex Ribbons
        for (side in intArrayOf(-1, 1)) {
            val s = side.toFloat()
            var prevX = px - engine.renderFwdX * 2.4f + engine.renderRightX * s * span
            var prevY = py - engine.renderFwdY * 2.4f + engine.renderRightY * s * span
            var prevZ = pz - engine.renderFwdZ * 2.4f + engine.renderRightZ * s * span
            for (k in 1..12) {
                val distBack = k * 3.8f
                val helixAng = s * (k * 0.65f - engine.simTimeSec * 9.0f)
                val rad = 0.22f + k * 0.11f * engine.gLoadFactor.coerceIn(0.6f, 3.2f)
                val hx = engine.renderRightX * cos(helixAng) * rad + engine.renderUpX * sin(helixAng) * rad
                val hy = engine.renderRightY * cos(helixAng) * rad + engine.renderUpY * sin(helixAng) * rad
                val hz = engine.renderRightZ * cos(helixAng) * rad + engine.renderUpZ * sin(helixAng) * rad
                val curX = px - engine.renderFwdX * (2.4f + distBack) + engine.renderRightX * s * span + hx
                val curY = py - engine.renderFwdY * (2.4f + distBack) + engine.renderRightY * s * span + hy
                val curZ = pz - engine.renderFwdZ * (2.4f + distBack) + engine.renderRightZ * s * span + hz
                val alpha = (195 - k * 14).coerceIn(24, 200)
                val col = Color.argb(alpha, 125, 249, 255)
                batch.pushLine(prevX, prevY, prevZ, col, curX, curY, curZ, col)
                prevX = curX; prevY = curY; prevZ = curZ
            }
        }

        // Local 3D Navier-Stokes Atmospheric Wind Streamlines around aircraft
        for (gx in -2..2) {
            for (gz in -2..2) {
                val sx = px + gx * 48f
                val sy = py + ((gx + gz) % 2) * 22f
                val sz = pz + gz * 48f
                engine.fluidSolver.sampleFluidWindAt(sx, sy, sz, windScratch)
                val ex = sx + windScratch[0] * 1.4f
                val ey = sy + windScratch[1] * 1.8f
                val ez = sz + windScratch[2] * 1.4f
                batch.pushLine(sx, sy, sz, 0x8838BDF8.toInt(), ex, ey, ez, 0xCC34D399.toInt())
            }
        }
    }
}

// =================================================================================================
// 2. ORBITAL ISS DOCKING & ASTEROID PHOTON SHOOTER — HARDWARE OPENGL ES 2.0 3D RENDERER
// =================================================================================================

class OrbitalIssOpenGlSurfaceView(
    context: Context,
    engine: OrbitalIssSpaceEngine,
) : GLSurfaceView(context) {

    val glRenderer: OrbitalIssOpenGlRenderer = OrbitalIssOpenGlRenderer(engine, context.applicationContext)

    init {
        this.isClickable = false
        this.isFocusable = false
        this.isFocusableInTouchMode = false
        this.setEGLContextClientVersion(2)
        this.setEGLConfigChooser(SenviaHardwareProfileManager.createSafeEglConfigChooser(context))
        this.preserveEGLContextOnPause = true
        this.setRenderer(glRenderer)
        this.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}

class OrbitalIssOpenGlRenderer(
    private val engine: OrbitalIssSpaceEngine,
    private val hostContext: Context? = null,
) : GLSurfaceView.Renderer {

    private val batch = SimGlBatchRenderer(
        maxOpaqueVerts = 68000,
        maxTransVerts = 30000,
        maxLineVerts = 16000,
        maxPointVerts = 3600,
    )
    private val sawBasisScratch = FloatArray(9)
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val basisTmp9 = FloatArray(9)
    private var vpW: Int = 1
    private var vpH: Int = 1

    private var camX = 0f; private var camY = 0f; private var camZ = 0f
    private var cFx = 1f; private var cFy = 0f; private var cFz = 0f
    private var cUx = 0f; private var cUy = 0f; private var cUz = 1f

    // Precomputed 28 x 56 high-density spherical continent landmask (`0` = Ocean, `1..N` = Continent index + 1)
    private val globeLatBands = 28
    private val globeLonSegs = 56
    private val globeContinentGrid = IntArray(28 * 56)

    init {
        bakeSphericalContinentGrid()
    }

    private fun bakeSphericalContinentGrid() {
        val conts = SevenContinentsSphericalCatalog.CONTINENTS
        for (la in 0 until globeLatBands) {
            val latDeg = -85.0f + (la + 0.5f) * (170.0f / globeLatBands.toFloat())
            for (lo in 0 until globeLonSegs) {
                val lonDeg = -180.0f + (lo + 0.5f) * (360.0f / globeLonSegs.toFloat())
                var hit = 0
                for (ci in conts.indices) {
                    if (pointInLatLonPoly(latDeg, lonDeg, conts[ci].latLonPairsDeg)) {
                        hit = ci + 1
                        break
                    }
                }
                globeContinentGrid[la * globeLonSegs + lo] = hit
            }
        }
    }

    private fun pointInLatLonPoly(lat: Float, lon: Float, pairs: FloatArray): Boolean {
        val n = pairs.size / 2
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val latI = pairs[i * 2]; val lonI = pairs[i * 2 + 1]
            val latJ = pairs[j * 2]; val lonJ = pairs[j * 2 + 1]
            val intersect = ((latI > lat) != (latJ > lat)) &&
                (lon < (lonJ - lonI) * (lat - latI) / ((latJ - latI).let { if (abs(it) < 1e-4f) 1e-4f else it }) + lonI)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    private val glSkyDome = com.senvia.workspace.grove.SenviaGlCelestialSkyDomeRenderer()
    private val glRealTimeSky = com.senvia.workspace.render.SenviaRealTimeGlSkyRenderer()

    init {
        hostContext?.let { com.senvia.workspace.sky.SenviaSkyCatalog.preload(it) }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        batch.initGlPrograms()
        glSkyDome.initGl()
        glRealTimeSky.initGl()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        vpW = width.coerceAtLeast(1)
        vpH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, vpW, vpH)
    }

    override fun onDrawFrame(gl: GL10?) {
        val isShuttleFinal = engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY &&
            (engine.shuttlePhase == ShuttleReentryPhase.RUNWAY_FINAL_APPROACH || engine.shuttlePhase == ShuttleReentryPhase.WHEEL_STOP_LANDED)
        val isShuttlePlasma = engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY &&
            engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY
        val isLunar = engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING
        val reentryU = ((126f - engine.shuttleAltitudeKm) / (126f - 12f)).coerceIn(0f, 1f)
        when {
            isShuttleFinal -> GLES20.glClearColor(0.24f, 0.56f, 0.86f, 1.0f)
            isShuttlePlasma -> {
                val rC = (0.012f + 0.058f * reentryU + 0.15f * reentryU * reentryU).coerceIn(0f, 0.24f)
                val gC = (0.024f + 0.136f * reentryU + 0.36f * reentryU * reentryU).coerceIn(0f, 0.54f)
                val bC = (0.065f + 0.315f * reentryU + 0.46f * reentryU * reentryU).coerceIn(0f, 0.86f)
                GLES20.glClearColor(rC, gC, bC, 1.0f)
            }
            isLunar -> GLES20.glClearColor(0.004f, 0.006f, 0.014f, 1.0f)
            else -> GLES20.glClearColor(0.008f, 0.018f, 0.042f, 1.0f)
        }
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (!batch.isReady()) return
        var usedRealSky = false
        synchronized(engine.renderSyncLock) {
            setupCamera()
            val aspect = vpW.toFloat() / vpH.toFloat().coerceAtLeast(1f)
            // Exact match to Orbital SW/HUD focal = min(w, h) * 0.88f in widescreen!
            val fovY = if (vpW >= vpH) 59.2f else (59.2f / aspect).coerceIn(59.2f, 84.0f)
            Matrix.perspectiveM(projMatrix, 0, fovY, aspect, 0.45f, if (isShuttlePlasma) 16000.0f else 6500.0f)
            Matrix.setLookAtM(
                viewMatrix, 0,
                camX, camY, camZ,
                camX + cFx * 40f, camY + cFy * 40f, camZ + cFz * 40f,
                cUx, cUy, cUz,
            )
            Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

            val sunLon = engine.orbitPhaseRad
            val sx = if (isShuttleFinal || isLunar) 0.55f else cos(sunLon)
            val sy = if (isShuttleFinal || isLunar) 0.38f else sin(sunLon) * 0.45f
            val sz = if (isShuttleFinal || isLunar) 0.74f else 0.55f

            val skyAlpha = if (isShuttlePlasma) {
                (1f - reentryU * 1.25f).coerceIn(0f, 0.85f)
            } else {
                0.96f
            }
            if (!isShuttleFinal && skyAlpha > 0.02f) {
                val spaceSnap = com.senvia.workspace.sky.SenviaSkyEphemeris.orbitalSpaceSnapshot(
                    System.currentTimeMillis(),
                    sx,
                    sy,
                    sz,
                )
                val dens = hostContext?.resources?.displayMetrics?.density ?: 2.5f
                usedRealSky = glRealTimeSky.draw(
                    vpMatrix = vpMatrix,
                    eyeX = camX,
                    eyeY = camY,
                    eyeZ = camZ,
                    radiusM = 5400.0f,
                    snap = spaceSnap,
                    catalog = com.senvia.workspace.sky.SenviaSkyCatalog.peek(),
                    overcast01 = 0f,
                    clarity01 = skyAlpha,
                    density = dens,
                    fullSphereVacuum = true,
                )
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glDepthMask(true)
            }

            batch.beginFrame()
            batch.eyeX = camX; batch.eyeY = camY; batch.eyeZ = camZ
            batch.sunDirX = sx; batch.sunDirY = sy; batch.sunDirZ = sz
            batch.ambientBase = when {
                isShuttleFinal -> 0.44f
                isLunar -> 0.28f
                engine.inOrbitalNight -> 0.16f
                else -> 0.30f
            }
            batch.specGain = 0.42f
            batch.fogR = if (isShuttleFinal) 0.58f else 0.01f
            batch.fogG = if (isShuttleFinal) 0.76f else 0.02f
            batch.fogB = if (isShuttleFinal) 0.92f else 0.05f
            batch.fogStart = if (isShuttleFinal) 620f else 3500f
            batch.fogSpan = if (isShuttleFinal) 1800f else 5000f
            batch.maxFog = if (isShuttleFinal) 0.42f else 0.0f
            batch.simTimeSec = engine.simTimeSec

            when {
                isLunar -> {
                    if (!usedRealSky) buildInertialStarfieldAndSun(sx, sy, sz)
                    buildLunarColonySurfaceScene3D()
                    if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
                        buildVisitingCrewCapsuleAndRcsPlumes3D()
                    }
                }
                isShuttleFinal || isShuttlePlasma -> {
                    if (isShuttlePlasma) {
                        if (!usedRealSky) buildInertialStarfieldAndSun(sx, sy, sz, starAlpha = (1f - reentryU * 1.25f).coerceIn(0f, 0.85f))
                        buildSphericalSevenContinentEarthGlobe(sx, sy, sz)
                    } else {
                        buildShuttleEarthRunwayScene3D()
                    }
                    if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
                        buildVisitingCrewCapsuleAndRcsPlumes3D()
                    }
                }
                engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE -> {
                    if (!usedRealSky) buildInertialStarfieldAndSun(sx, sy, sz)
                    buildSphericalSevenContinentEarthGlobe(sx, sy, sz)
                    buildAsteroidPhotonRaceScene3D()
                    buildSpaceMultiplayerPeersGl()
                }
                else -> {
                    if (!usedRealSky) buildInertialStarfieldAndSun(sx, sy, sz)
                    buildSphericalSevenContinentEarthGlobe(sx, sy, sz)
                    if (engine.cameraMode != OrbitalCameraMode.GLOBE_7_CONTINENTS) {
                        if (engine.isCapsuleDockingWithShuttle) {
                            buildInternationalSpaceStation3D(-165f, -36f, 22f)
                            buildParkedOrbitalSpaceShuttle3D()
                        } else {
                            buildInternationalSpaceStation3D()
                        }
                        buildSpaceMultiplayerPeersGl()
                    }
                    if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
                        if (!engine.isCapsuleDockingWithShuttle || engine.shuttleBayDoorsOpen01 > 0.06f) {
                            buildVisitingCrewCapsuleAndRcsPlumes3D()
                        }
                    }
                    if (engine.showPredictedTrajectoryArc) {
                        buildPredictedTrajectoryArc3D()
                    }
                    buildOrbitalPhotonBoltsAndExplosions3D()
                }
            }
        }

        if (!isShuttleFinal && !usedRealSky) {
            val skyAlpha = if (isShuttlePlasma) {
                (1f - reentryU * 1.25f).coerceIn(0f, 0.85f)
            } else {
                0.94f
            }
            if (skyAlpha > 0.02f) {
                glSkyDome.draw(
                    vpMatrix = vpMatrix,
                    centerX = camX,
                    centerY = camY,
                    centerZ = camZ,
                    radiusM = 5600.0f,
                    alpha01 = skyAlpha,
                    yawOffsetRad = engine.orbitPhaseRad * 0.15f,
                    upperHemisphereOnly = false,
                )
            }
        }
        batch.flushAll(vpMatrix, lineWidthPx = 2.4f)
    }

    private fun setupCamera() {
        if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
            if (engine.isCapsuleDockingWithShuttle && engine.dockedLatched) {
                val eyeX = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_X + 19.5f
                val eyeY = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Y + 21.5f
                val eyeZ = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Z + 17.5f
                var bFx = (OrbitalIssSpaceEngine.SHUTTLE_ORBIT_X - eyeX)
                var bFy = (OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Y - eyeY)
                var bFz = (OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Z + 1.5f - eyeZ)
                val fl = sqrt(bFx * bFx + bFy * bFy + bFz * bFz).coerceAtLeast(1e-4f)
                bFx /= fl; bFy /= fl; bFz /= fl
                engine.applyFreeLookRotation(bFx, bFy, bFz, 0f, 0f, 1f, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
                camX = eyeX; camY = eyeY; camZ = eyeZ
                return
            }
            engine.applyFreeLookRotation(engine.fwdX, engine.fwdY, engine.fwdZ, engine.upX, engine.upY, engine.upZ, basisTmp9)
            cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
            cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
            val isRace = engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE
            val isBigShuttle = !engine.isPilotingCrewCapsule && !isRace
            val chaseDist = when {
                isBigShuttle -> 38.5f
                isRace -> 16.5f
                else -> 18.5f
            }
            val chaseElev = when {
                isBigShuttle -> 9.2f
                isRace -> 3.4f
                else -> 3.8f
            }
            camX = engine.posX - cFx * chaseDist + cUx * chaseElev
            camY = engine.posY - cFy * chaseDist + cUy * chaseElev
            camZ = engine.posZ - cFz * chaseDist + cUz * chaseElev
            return
        }
        var bFx: Float; var bFy: Float; var bFz: Float
        var bUx: Float; var bUy: Float; var bUz: Float
        if (engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE || engine.cameraMode == OrbitalCameraMode.DOCKING_HUD) {
            camX = engine.posX; camY = engine.posY; camZ = engine.posZ
            bFx = engine.fwdX; bFy = engine.fwdY; bFz = engine.fwdZ
            bUx = engine.upX; bUy = engine.upY; bUz = engine.upZ
        } else if (engine.cameraMode == OrbitalCameraMode.GLOBE_7_CONTINENTS) {
            camX = 180.0f; camY = 0.0f; camZ = 620.0f
            bFx = 0.0f; bFy = 0.0f; bFz = -1.0f
            bUx = 1.0f; bUy = 0.0f; bUz = 0.0f
        } else {
            camX = 4.0f; camY = -3.0f; camZ = -6.2f
            var cfx = 0.62f; var cfy = 0.08f; var cfz = -0.78f
            val fl = sqrt(cfx * cfx + cfy * cfy + cfz * cfz)
            cfx /= fl; cfy /= fl; cfz /= fl
            bFx = cfx; bFy = cfy; bFz = cfz
            bUx = 0.78f; bUy = 0.0f; bUz = 0.62f
        }
        engine.applyFreeLookRotation(bFx, bFy, bFz, bUx, bUy, bUz, basisTmp9)
        cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
        cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
    }

    private fun buildInertialStarfieldAndSun(sx: Float, sy: Float, sz: Float, starAlpha: Float = 1.0f) {
        val rDome = 4800f
        if (starAlpha > 0.04f) {
            val ptA = (starAlpha * 255f).toInt().coerceIn(0, 255)
            val spA = (starAlpha * 204f).toInt().coerceIn(0, 255)
            val spColW = (spA shl 24) or 0xFFFFFF
            val spColB = (spA shl 24) or 0xBAE6FD
            for (i in 0 until 360) {
                val h1 = (i * 73856093) xor 0x5A17
                val zN = ((h1 and 1023) / 511.5f) - 1.0f
                val az = ((i * 2.3999631f) % (2.0f * PI.toFloat()))
                val rXY = sqrt((1.0f - zN * zN).coerceAtLeast(0f))
                val dx = cos(az) * rXY
                val dy = sin(az) * rXY
                val dz = zN
                val pxS = camX + dx * rDome
                val pyS = camY + dy * rDome
                val pzS = camZ + dz * rDome
                val baseRgb = when (i % 6) {
                    0 -> 0xBAE6FD
                    1 -> 0xFEF08A
                    2 -> 0xFECACA
                    else -> 0xFFFFFF
                }
                val col = (ptA shl 24) or baseRgb
                val ptSize = when {
                    i % 15 == 0 -> 6.4f
                    i % 5 == 0 -> 4.8f
                    else -> 3.4f
                }
                batch.pushPoint(pxS, pyS, pzS, col, ptSize)
                if (i % 15 == 0) {
                    // Crisp 3D diffraction cross-spikes for luminous O/B/A beacon stars
                    var tx = -dy; var ty = dx
                    val tLen = hypot(tx, ty).coerceAtLeast(1e-3f)
                    tx /= tLen; ty /= tLen
                    val sp = 42f
                    batch.pushLine(pxS - tx * sp, pyS - ty * sp, pzS, spColW, pxS + tx * sp, pyS + ty * sp, pzS, spColW)
                    batch.pushLine(pxS, pyS, pzS - sp, spColB, pxS, pyS, pzS + sp, spColB)
                }
            }
        }
        if (!engine.inOrbitalNight) {
            batch.pushOctaSphere(
                false,
                camX + sx * 4200f, camY + sy * 4200f, camZ + sz * 4200f,
                148f, 148f, 148f,
                0xFFFFFFFF.toInt(), 0xFFFEF08A.toInt(), 0xFFF59E0B.toInt(), 10,
            )
        }
    }

    private fun buildSphericalSevenContinentEarthGlobe(sunX: Float, sunY: Float, sunZ: Float) {
        val isRace = engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE
        val isShuttlePlasma = engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY &&
            engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY
        val uReentry = ((126f - engine.shuttleAltitudeKm) / (126f - 12f)).coerceIn(0f, 1f)
        val globeR = when {
            isShuttlePlasma -> 2350f + 4100f * uReentry
            isRace -> 760.0f
            else -> 1120.0f
        }
        val ecx: Float
        val ecy: Float
        val ecz: Float
        if (isShuttlePlasma) {
            val altGap = 560f * (1f - uReentry) * (1f - uReentry) + 82f
            val leadAhead = 1050f * (1f - 0.55f * uReentry)
            ecx = engine.posX + cos(engine.yawRad) * leadAhead
            ecy = engine.posY + sin(engine.yawRad) * leadAhead
            ecz = engine.posZ - globeR - altGap
        } else if (isRace) {
            ecx = camX + 2350.0f
            ecy = -1680.0f
            ecz = -1620.0f
        } else {
            ecx = 180.0f
            ecy = 0.0f
            ecz = -1780.0f
        }

        val spin = if (isShuttlePlasma) {
            engine.earthSpinLonRad * 0.15f + 1.05f + uReentry * 0.42f
        } else {
            engine.earthSpinLonRad + engine.orbitPhaseRad * 0.35f
        }
        val tilt = engine.earthAxialTiltRad
        val ct = cos(tilt); val st = sin(tilt)
        val conts = SevenContinentsSphericalCatalog.CONTINENTS

        fun spherePt(latRad: Float, lonRad: Float, r: Float, out: FloatArray) {
            val cl = cos(latRad)
            val x0 = cl * cos(lonRad + spin)
            val y0 = cl * sin(lonRad + spin)
            val z0 = sin(latRad)
            val yT = y0 * ct - z0 * st
            val zT = y0 * st + z0 * ct
            out[0] = ecx + x0 * r
            out[1] = ecy + yT * r
            out[2] = ecz + zT * r
            out[3] = x0; out[4] = yT; out[5] = zT
        }

        fun smoothQuad(
            opaque: Boolean,
            a: FloatArray, b: FloatArray, c: FloatArray, dPt: FloatArray,
            col: Int,
        ) {
            batch.pushLitVert(opaque, a[0], a[1], a[2], a[3], a[4], a[5], col)
            batch.pushLitVert(opaque, b[0], b[1], b[2], b[3], b[4], b[5], col)
            batch.pushLitVert(opaque, c[0], c[1], c[2], c[3], c[4], c[5], col)
            batch.pushLitVert(opaque, a[0], a[1], a[2], a[3], a[4], a[5], col)
            batch.pushLitVert(opaque, c[0], c[1], c[2], c[3], c[4], c[5], col)
            batch.pushLitVert(opaque, dPt[0], dPt[1], dPt[2], dPt[3], dPt[4], dPt[5], col)
        }

        val p00 = FloatArray(6); val p10 = FloatArray(6)
        val p11 = FloatArray(6); val p01 = FloatArray(6)

        // 1) Smooth-Normal 28x56 Spherical Earth Surface + Continent Relief + Polar Ice Caps
        for (la in 0 until globeLatBands) {
            val lat0 = (-0.5f * PI.toFloat()) + (la.toFloat() / globeLatBands) * PI.toFloat()
            val lat1 = (-0.5f * PI.toFloat()) + ((la + 1).toFloat() / globeLatBands) * PI.toFloat()
            val latDegMid = ((lat0 + lat1) * 0.5f) * (180f / PI.toFloat())

            for (lo in 0 until globeLonSegs) {
                val lon0 = -PI.toFloat() + (lo.toFloat() / globeLonSegs) * 2.0f * PI.toFloat()
                val lon1 = -PI.toFloat() + ((lo + 1).toFloat() / globeLonSegs) * 2.0f * PI.toFloat()

                spherePt(lat0, lon0, globeR, p00)
                spherePt(lat0, lon1, globeR, p10)
                spherePt(lat1, lon1, globeR, p11)
                spherePt(lat1, lon0, globeR, p01)

                val cIdx = globeContinentGrid[la * globeLonSegs + lo]
                val baseCol = when {
                    abs(latDegMid) > 74f -> 0xFFEEF7FD.toInt()
                    cIdx > 0 -> conts[cIdx - 1].baseDayArgb
                    abs(latDegMid) < 24f -> 0xFF0B588C.toInt()
                    abs(latDegMid) < 52f -> 0xFF094272.toInt()
                    else -> 0xFF0A365C.toInt()
                }
                smoothQuad(true, p00, p10, p11, p01, baseCol)

                val ndotl = p00[3] * sunX + p00[4] * sunY + p00[5] * sunZ
                // 2) Dynamic Translucent Planetary Weather Cloud Patches (smooth spherical normals)
                val cloudWave = sin((lo * 0.42f + engine.simTimeSec * 0.08f)) * cos(la * 0.55f + 0.4f)
                if (cloudWave > 0.36f && abs(latDegMid) < 68f) {
                    val cloudR = globeR * 1.008f
                    spherePt(lat0, lon0, cloudR, p00)
                    spherePt(lat0, lon1, cloudR, p10)
                    spherePt(lat1, lon1, cloudR, p11)
                    spherePt(lat1, lon0, cloudR, p01)
                    val cAlpha = ((cloudWave - 0.36f) * 190f).toInt().coerceIn(28, 128)
                    smoothQuad(false, p00, p10, p11, p01, Color.argb(cAlpha, 240, 248, 255))
                }

                // 3) Nightside golden city lights & night-hemisphere-only polar airglow
                if (cIdx > 0 && abs(latDegMid) < 60f && ndotl < -0.05f && ((la + lo * 3) % 3 == 0)) {
                    batch.pushPoint(
                        ecx + p00[3] * (globeR + 5f),
                        ecy + p00[4] * (globeR + 5f),
                        ecz + p00[5] * (globeR + 5f),
                        0xEEFFB74D.toInt(),
                        4.2f,
                    )
                }
                if (abs(latDegMid) in 68f..78f && ndotl < -0.18f && (lo % 2 == 0)) {
                    val aurA = (((-ndotl - 0.18f) / 0.45f).coerceIn(0f, 1f) * 115f).toInt().coerceIn(20, 118)
                    batch.pushLine(
                        ecx + p00[3] * (globeR + 8f), ecy + p00[4] * (globeR + 8f), ecz + p00[5] * (globeR + 8f), Color.argb(aurA, 52, 211, 153),
                        ecx + p10[3] * (globeR + 18f), ecy + p10[4] * (globeR + 18f), ecz + p10[5] * (globeR + 18f), Color.argb(aurA / 2, 34, 211, 238),
                    )
                }
            }
        }

        // 4) Dual-Band Rayleigh Scattering Blue Atmospheric Limb Halo
        batch.pushRing3D(
            opaque = false,
            cx = ecx, cy = ecy, cz = ecz,
            nx = camX - ecx, ny = camY - ecy, nz = camZ - ecz,
            radius = globeR * 1.015f,
            tubeHalfWidth = 20.0f,
            segs = 48,
            col = 0x7738BDF8,
        )
        batch.pushRing3D(
            opaque = false,
            cx = ecx, cy = ecy, cz = ecz,
            nx = camX - ecx, ny = camY - ecy, nz = camZ - ecz,
            radius = globeR * 1.028f,
            tubeHalfWidth = 28.0f,
            segs = 48,
            col = 0x337DD3FC,
        )
    }

    private fun buildInternationalSpaceStation3D(offX: Float = 0f, offY: Float = 0f, offZ: Float = 0f) {
        val prevX = batch.vOffX; val prevY = batch.vOffY; val prevZ = batch.vOffZ
        batch.vOffX = offX; batch.vOffY = offY; batch.vOffZ = offZ
        try {
        // 1. 109 m Integrated Truss Backbone along Y (-54 m .. +54 m) + Twin Gold Alpha-SARJ Rotary Joints
        batch.pushTaperedPrism(true, 0f, -54f, 0f, 0f, 54f, 0f, 1.45f, 1.45f, 6, 0xFFCBD5E1.toInt(), 0xFF94A3B8.toInt(), capEnds = true)
        for (sarjY in floatArrayOf(-26.0f, 26.0f)) {
            batch.pushTaperedPrism(true, 0f, sarjY - 1.4f, 0f, 0f, sarjY + 1.4f, 0f, 2.55f, 2.55f, 12, 0xFFEAB308.toInt(), 0xFFCA8A04.toInt(), capEnds = true)
        }
        // Starboard/Port Navigation Strobe Lights on extreme truss tips
        batch.pushPoint(0f, -54.5f, 0f, 0xFFEF4444.toInt(), 5.8f)
        batch.pushPoint(0f, 54.5f, 0f, 0xFF22C55E.toInt(), 5.8f)

        // 2. 8 Sun-Tracking Copper-Kapton Solar Array Wings (2-DOF Alpha-SARJ + Beta-BGA tracking live Sun vector)
        com.senvia.workspace.render.computeSunTrackingSolarWingBasis(batch.sunDirX, batch.sunDirY, batch.sunDirZ, sawBasisScratch)
        val mx = sawBasisScratch[0]; val my = sawBasisScratch[1]; val mz = sawBasisScratch[2]
        val cx = sawBasisScratch[3]; val cy = sawBasisScratch[4]; val cz = sawBasisScratch[5]
        val sawY = floatArrayOf(-48f, -36f, 36f, 48f)
        for (yBase in sawY) {
            for (dir in intArrayOf(-1, 1)) {
                val r0 = 1.6f * dir
                val r1 = 32.0f * dir
                val tipX = mx * r1; val tipY = yBase + my * r1; val tipZ = mz * r1
                val baseX = mx * r0; val baseY = yBase + my * r0; val baseZ = mz * r0
                val colGold = 0xFFD99B26.toInt()
                val colDeep = 0xFF9A6812.toInt()
                // Central deployment mast spar rotating with Alpha-SARJ around Y truss
                batch.pushTaperedPrism(true, 0f, yBase, 0f, tipX, tipY, tipZ, 0.34f, 0.24f, 4, 0xFFE2E8F0.toInt(), 0xFF94A3B8.toInt(), capEnds = true)
                // Twin blankets flanking mast along Beta-BGA chord C so face normal points directly at Sun
                val innerGap = 0.55f
                val outerW = 4.9f
                for (side in floatArrayOf(-1f, 1f)) {
                    val sIn = side * innerGap
                    val sOut = side * outerW
                    batch.pushQuad(
                        true,
                        baseX + cx * sIn, baseY + cy * sIn, baseZ + cz * sIn, colDeep,
                        baseX + cx * sOut, baseY + cy * sOut, baseZ + cz * sOut, colGold,
                        tipX + cx * sOut, tipY + cy * sOut, tipZ + cz * sOut, colGold,
                        tipX + cx * sIn, tipY + cy * sIn, tipZ + cz * sIn, colDeep,
                    )
                    batch.pushQuad(
                        true,
                        baseX + cx * sOut, baseY + cy * sOut, baseZ + cz * sOut, colDeep,
                        baseX + cx * sIn, baseY + cy * sIn, baseZ + cz * sIn, colGold,
                        tipX + cx * sIn, tipY + cy * sIn, tipZ + cz * sIn, colDeep,
                        tipX + cx * sOut, tipY + cy * sOut, tipZ + cz * sOut, colGold,
                    )
                }
            }
        }

        // 3. White Thermal Control Radiator Panels + Radiator Boom
        for (ry in floatArrayOf(-16f, -10.5f, 10.5f, 16f)) {
            batch.pushQuad(
                true,
                -18f, ry - 2.2f, 1.5f, 0xFFF1F5F9.toInt(),
                -2f, ry - 2.2f, 1.5f, 0xFFE2E8F0.toInt(),
                -2f, ry + 2.2f, 4.2f, 0xFFF1F5F9.toInt(),
                -18f, ry + 2.2f, 4.2f, 0xFFE2E8F0.toInt(),
            )
        }

        // 4. Pressurized Habitation & Laboratory Modules (Rounded Capsules + Dome End-Caps)
        batch.pushRoundedCapsule3D(true, -24f, 0f, -0.5f, -4f, 0f, -0.5f, 2.15f, 2.15f, 16, 0xFFD6D3C9.toInt(), 0xFFB8B4A8.toInt())
        // Zvezda twin sun-tracking solar wings (gimballed around Y mast axis toward live Sun vector)
        val zvLen = kotlin.math.hypot(batch.sunDirX, batch.sunDirZ).coerceAtLeast(1e-3f)
        val zvCx = batch.sunDirZ / zvLen
        val zvCz = -batch.sunDirX / zvLen
        val zvHalfW = 3.5f
        for (zDir in intArrayOf(-1, 1)) {
            val yInner = zDir * 2.2f
            val yOuter = zDir * 14.5f
            val midX = -17.5f
            val midZ = -0.5f
            batch.pushTaperedPrism(true, midX, yInner, midZ, midX, yOuter, midZ, 0.22f, 0.16f, 4, 0xFFCBD5E1.toInt(), 0xFF94A3B8.toInt(), capEnds = true)
            batch.pushQuad(
                true,
                midX - zvCx * zvHalfW, yInner, midZ - zvCz * zvHalfW, 0xFF1E3A8A.toInt(),
                midX + zvCx * zvHalfW, yInner, midZ + zvCz * zvHalfW, 0xFF2563EB.toInt(),
                midX + zvCx * zvHalfW, yOuter, midZ + zvCz * zvHalfW, 0xFF1D4ED8.toInt(),
                midX - zvCx * zvHalfW, yOuter, midZ - zvCz * zvHalfW, 0xFF1E3A8A.toInt(),
            )
            batch.pushQuad(
                true,
                midX + zvCx * zvHalfW, yInner, midZ + zvCz * zvHalfW, 0xFF1E3A8A.toInt(),
                midX - zvCx * zvHalfW, yInner, midZ - zvCz * zvHalfW, 0xFF1E40AF.toInt(),
                midX - zvCx * zvHalfW, yOuter, midZ - zvCz * zvHalfW, 0xFF1D4ED8.toInt(),
                midX + zvCx * zvHalfW, yOuter, midZ + zvCz * zvHalfW, 0xFF1E3A8A.toInt(),
            )
        }
        batch.pushRoundedCapsule3D(true, -4f, 0f, 0.2f, 14f, 0f, 0.8f, 2.25f, 2.25f, 16, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt())
        batch.pushRoundedCapsule3D(true, 14f, 0f, 0.8f, 22.4f, 0f, 1.2f, 2.25f, 2.20f, 16, 0xFFF1F5F9.toInt(), 0xFFCBD5E1.toInt())
        // Berthing module collars
        for (rx in floatArrayOf(-12.5f, -4.0f, 5.5f, 14.0f, 22.0f)) {
            batch.pushRing3D(true, rx, 0f, 0.7f, 1f, 0f, 0f, 2.38f, 0.22f, 16, 0xFF64748B.toInt())
        }
        // Columbus (Starboard +Y), Kibo JEM (Port -Y) + Kibo Exposed Facility Terrace + Quest Airlock
        batch.pushRoundedCapsule3D(true, 17.5f, 2.2f, 1.0f, 17.5f, 9.6f, 1.0f, 2.1f, 2.1f, 14, 0xFFE2E8F0.toInt(), 0xFF94A3B8.toInt())
        batch.pushRoundedCapsule3D(true, 17.5f, -2.2f, 1.0f, 17.5f, -13.4f, 1.0f, 2.25f, 2.25f, 14, 0xFFF8FAFC.toInt(), 0xFFCBD5E1.toInt())
        batch.pushOrientedBox(true, 17.5f, -16.8f, 1.0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 2.1f, 3.2f, 0.65f, 0xFFCBD5E1.toInt(), 0xFF64748B.toInt(), 0xFF334155.toInt())
        batch.pushRoundedCapsule3D(true, 2.5f, 2.2f, 0.5f, 2.5f, 6.2f, 0.5f, 1.65f, 1.35f, 14, 0xFFCBD5E1.toInt(), 0xFF94A3B8.toInt())
        // Articulated Canadarm2 Mobile Servicing System (MSS) along Truss & Harmony
        batch.pushRoundedCapsule3D(true, 1.0f, -1.8f, 1.9f, 9.2f, 1.4f, 4.4f, 0.26f, 0.24f, 8, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt())
        batch.pushOctaSphere(true, 9.2f, 1.4f, 4.4f, 0.42f, 0.42f, 0.42f, 0xFFEAB308.toInt(), 0xFF94A3B8.toInt(), 0xFF475569.toInt(), 8)
        batch.pushRoundedCapsule3D(true, 9.2f, 1.4f, 4.4f, 16.5f, -2.2f, 3.6f, 0.24f, 0.22f, 8, 0xFFF8FAFC.toInt(), 0xFFCBD5E1.toInt())
        // Nadir Cupola Observation Dome (-Z) + Window Frame Ring
        batch.pushTaperedPrism(true, 4.0f, -3.0f, -1.8f, 4.0f, -3.0f, -5.6f, 1.8f, 1.35f, 12, 0xFF94A3B8.toInt(), 0xFF38BDF8.toInt(), capEnds = true)
        batch.pushOctaSphere(true, 4.0f, -3.0f, -5.6f, 1.28f, 1.28f, 0.85f, 0xFF38BDF8.toInt(), 0xFF0EA5E9.toInt(), 0xFF1E293B.toInt(), lonSegs = 12)
        batch.pushRing3D(true, 4.0f, -3.0f, -5.6f, 0f, 0f, 1f, 1.25f, 0.14f, 14, 0xFF1E293B.toInt())

        // 5. PMA-2 Forward Hollow Docking Adapter Collar, 12 Clamping Latch Hooks & Animated Porthole Hatch (zero blocking orb!)
        val pmaX = OrbitalIssSpaceEngine.PMA2_PORT_X
        val pmaY = OrbitalIssSpaceEngine.PMA2_PORT_Y
        val pmaZ = OrbitalIssSpaceEngine.PMA2_PORT_Z
        batch.pushTaperedPrism(true, 22.0f, pmaY, pmaZ, pmaX, pmaY, pmaZ, 1.72f, 1.24f, 16, 0xFF64748B.toInt(), 0xFF475569.toInt(), capEnds = false)
        batch.pushRing3D(true, pmaX, pmaY, pmaZ, 1f, 0f, 0f, 1.18f, 0.16f, 18, 0xFF334155.toInt())
        batch.pushRing3D(true, pmaX - 0.10f, pmaY, pmaZ, 1f, 0f, 0f, 0.90f, 0.12f, 16, 0xFF0F172A.toInt())
        // 12 peripheral structural clamping hooks closing inward with `dockClampClosed01`
        val clampClosed = engine.dockClampClosed01.coerceIn(0f, 1f)
        for (hk in 0 until 12) {
            val ang = hk * (2.0f * PI.toFloat() / 12.0f)
            val radHk = 1.28f - 0.24f * clampClosed
            val hy = pmaY + cos(ang) * radHk
            val hz = pmaZ + sin(ang) * radHk
            val hookCol = if (clampClosed > 0.65f) 0xFF34D399.toInt() else 0xFF94A3B8.toInt()
            batch.pushOrientedBox(true, pmaX + 0.14f - 0.10f * clampClosed, hy, hz, 1f, 0f, 0f, 0f, cos(ang), sin(ang), 0f, -sin(ang), cos(ang), 0.16f, 0.08f, 0.08f, hookCol, 0xFF475569.toInt(), 0xFF1E293B.toInt())
        }
        // Animated circular porthole hatch swinging open into Harmony vestibule (`dockPortholeOpen01: 0=sealed, 1=open`)
        val hatchOpen = engine.dockPortholeOpen01.coerceIn(0f, 1f)
        val swingAng = hatchOpen * 1.48f
        val hxPivot = pmaX - 0.18f
        val hzPivot = pmaZ + 0.78f
        val hFx = cos(swingAng); val hFz = -sin(swingAng)
        val hCenterX = hxPivot - sin(swingAng) * 0.78f
        val hCenterZ = hzPivot - cos(swingAng) * 0.78f
        batch.pushTaperedPrism(true, hCenterX - hFx * 0.05f, pmaY, hCenterZ - hFz * 0.05f, hCenterX + hFx * 0.05f, pmaY, hCenterZ + hFz * 0.05f, 0.78f, 0.78f, 14, 0xFFE2E8F0.toInt(), 0xFF64748B.toInt(), capEnds = true)
        if (hatchOpen > 0.20f) {
            batch.setPointLightA(pmaX - 0.35f, pmaY, pmaZ, 0.92f, 0.96f, 1.0f, 12f)
        }
        // Animated cargo canisters floating through the open porthole during Stage 4 (`CARGO TRANSFER`)
        if (engine.payloadTransferActive || engine.dockCargoProgress01 in 0.02f..0.98f) {
            for (ci in 0 until 3) {
                val uC = ((engine.dockCargoProgress01 * 2.2f + ci * 0.33f) % 1.0f)
                val cxCargo = (pmaX + 1.55f) - uC * 2.85f
                val cyCargo = pmaY + sin(uC * 6.283f + ci) * 0.18f
                val czCargo = pmaZ + cos(uC * 4.2f + ci) * 0.14f
                batch.pushOrientedBox(true, cxCargo, cyCargo, czCargo, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0.24f, 0.18f, 0.18f, 0xFFFDE047.toInt(), 0xFF38BDF8.toInt(), 0xFF1E293B.toInt())
            }
        }

        if (!engine.dockedLatched) {
            val aligned = engine.lateralErrorM <= 2.2f
            val gateCol = if (aligned) 0xAA34D399.toInt() else 0x8838F8FF.toInt()
            for (g in 1..4) {
                val gx = pmaX + g * 12.0f
                val rad = 1.6f + g * 1.45f
                batch.pushRing3D(false, gx, pmaY, pmaZ, 1f, 0f, 0f, rad, 0.14f, 20, gateCol)
            }
            val beamCol = if (aligned) 0xCC34D399.toInt() else 0xAA38BDF8.toInt()
            batch.pushLine(pmaX + 0.5f, pmaY, pmaZ, beamCol, pmaX + 75f, pmaY, pmaZ, 0x2238BDF8)
        } else if (engine.payloadTransferActive) {
            val pulseR = 1.4f + 0.45f * sin(engine.simTimeSec * 7.0f)
            batch.pushRing3D(false, pmaX + 0.1f, pmaY, pmaZ, 1f, 0f, 0f, pulseR, 0.14f, 18, 0xCC38F8FF.toInt())
        }

        if (engine.showPredictedTrajectoryArc) {
            val nPts = engine.trajectoryArcPointsCount
            for (k in 0 until nPts - 1) {
                val u0 = k.toFloat() / (nPts - 1).toFloat()
                val u1 = (k + 1).toFloat() / (nPts - 1).toFloat()
                val c0 = Color.argb(235, (56 + 194 * u0).toInt().coerceIn(0, 255), (248 - 44 * u0).toInt().coerceIn(0, 255), (255 - 234 * u0).toInt().coerceIn(0, 255))
                val c1 = Color.argb(235, (56 + 194 * u1).toInt().coerceIn(0, 255), (248 - 44 * u1).toInt().coerceIn(0, 255), (255 - 234 * u1).toInt().coerceIn(0, 255))
                batch.pushLine(
                    engine.trajArcX[k], engine.trajArcY[k], engine.trajArcZ[k], c0,
                    engine.trajArcX[k + 1], engine.trajArcY[k + 1], engine.trajArcZ[k + 1], c1,
                )
                if ((k % 8) == 0) {
                    batch.pushPoint(engine.trajArcX[k], engine.trajArcY[k], engine.trajArcZ[k], c0, 6.5f)
                }
            }
        }
        } finally {
            batch.vOffX = prevX; batch.vOffY = prevY; batch.vOffZ = prevZ
        }
    }

    private val armJointsGl9 = FloatArray(9)

    private fun buildModernSpaceShuttleAt(
        px: Float, py: Float, pz: Float,
        fx: Float, fy: Float, fz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        showGear: Boolean,
        bayDoorsOpen01: Float,
    ) {
        fun locBox(ox: Float, oy: Float, oz: Float, hx: Float, hy: Float, hz: Float, topC: Int, sideC: Int, botC: Int) {
            batch.pushOrientedBox(
                true,
                px + fx * ox + rx * oy + ux * oz,
                py + fy * ox + ry * oy + uy * oz,
                pz + fz * ox + rz * oy + uz * oz,
                fx, fy, fz, rx, ry, rz, ux, uy, uz,
                hx, hy, hz, topC, sideC, botC,
            )
        }
        // Full-Scale Authentic Space Shuttle Orbiter (~30m long, ~23.6m straight-trailing-edge wingspan, 14m Open Payload Bay!)
        // 1) Black Carbon-Carbon TPS Belly + Forward Crew Cabin + Nose Cone + Thermal Nose Cap + Cockpit Windows
        locBox(0.5f, 0f, -2.05f, 13.8f, 2.72f, 0.32f, 0xFF1E293B.toInt(), 0xFF0F172A.toInt(), 0xFF020617.toInt())
        locBox(9.8f, 0f, 0.15f, 3.4f, 2.65f, 2.05f, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), 0xFF1E293B.toInt())
        val noseBaseX = px + fx * 12.6f - ux * 0.25f; val noseBaseY = py + fy * 12.6f - uy * 0.25f; val noseBaseZ = pz + fz * 12.6f - uz * 0.25f
        val noseTipX = px + fx * 16.6f - ux * 0.85f; val noseTipY = py + fy * 16.6f - uy * 0.85f; val noseTipZ = pz + fz * 16.6f - uz * 0.85f
        batch.pushTaperedPrism(true, noseBaseX, noseBaseY, noseBaseZ, noseTipX, noseTipY, noseTipZ, 2.55f, 0.72f, 14, 0xFFF8FAFC.toInt(), 0xFF0F172A.toInt(), capEnds = true)
        locBox(12.1f, 0f, 1.68f, 1.05f, 1.65f, 0.52f, 0xFF0EA5E9.toInt(), 0xFF0F172A.toInt(), 0xFF020617.toInt())

        // 2) Open Dorsal Payload Bay (`X = -7.5..+6.5m`, width `4.9m`): Floor, Side Sills, Golden Capsule Cradle & Hinged Radiator Doors!
        locBox(-0.5f, 0f, -1.55f, 7.0f, 2.45f, 0.22f, 0xFF334155.toInt(), 0xFF1E293B.toInt(), 0xFF0F172A.toInt())
        locBox(-0.5f, -2.55f, 0.05f, 7.0f, 0.24f, 1.72f, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), 0xFF475569.toInt())
        locBox(-0.5f, 2.55f, 0.05f, 7.0f, 0.24f, 1.72f, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), 0xFF475569.toInt())
        locBox(0.0f, 0f, -1.25f, 2.4f, 1.75f, 0.18f, 0xFFF4C95D.toInt(), 0xFFD97706.toInt(), 0xFF78350F.toInt())

        val doorOpen = bayDoorsOpen01.coerceIn(0f, 1f)
        val doorAng = doorOpen * 1.95f
        for (side in floatArrayOf(-1f, 1f)) {
            val dOffY = side * (1.28f + sin(doorAng) * 2.15f)
            val dOffZ = 2.05f + sin(doorAng) * 0.55f - (1f - cos(doorAng)) * 0.65f
            val dHy = 1.25f * (1f - doorOpen * 0.58f) + 0.18f
            val dHz = 0.18f + doorOpen * 1.08f
            val dTop = if (doorOpen > 0.3f) 0xFFCBD5E1.toInt() else 0xFFF8FAFC.toInt()
            locBox(-0.5f, dOffY, dOffZ, 6.95f, dHy, dHz, dTop, 0xFFE2E8F0.toInt(), 0xFF64748B.toInt())
        }

        // 3) Classic Space Shuttle Straight-Trailing-Edge Double-Delta Wings (zero canted wingtips!)
        for (side in floatArrayOf(-1f, 1f)) {
            locBox(-3.5f, side * 4.5f, -1.45f, 6.8f, 2.05f, 0.36f, 0xFFF1F5F9.toInt(), 0xFFE2E8F0.toInt(), 0xFF1E293B.toInt())
            locBox(-6.6f, side * 8.9f, -1.48f, 3.8f, 2.85f, 0.28f, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt(), 0xFF1E293B.toInt())
            // Black Carbon RCC Leading Edge & Straight Rear Elevons
            locBox(-2.4f, side * 8.6f, -1.52f, 0.62f, 3.05f, 0.26f, 0xFF1E293B.toInt(), 0xFF0F172A.toInt(), 0xFF020617.toInt())
            locBox(-10.75f, side * 7.2f, -1.52f, 0.48f, 4.45f, 0.20f, 0xFF1E293B.toInt(), 0xFF0F172A.toInt(), 0xFF020617.toInt())
        }

        // 4) Aft Bulkhead, Tall Swept Vertical Tail Fin, Twin OMS Pods & 3 Large SSME Bells
        locBox(-9.5f, 0f, 0.05f, 2.2f, 2.65f, 2.05f, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), 0xFF1E293B.toInt())
        locBox(-10.8f, 0f, 5.45f, 2.4f, 0.28f, 3.75f, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), 0xFF475569.toInt())
        locBox(-13.1f, 0f, 5.45f, 0.42f, 0.30f, 3.65f, 0xFF334155.toInt(), 0xFF1E293B.toInt(), 0xFF0F172A.toInt())
        for (side in floatArrayOf(-1f, 1f)) {
            locBox(-9.8f, side * 2.15f, 1.95f, 1.85f, 0.78f, 0.85f, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt(), 0xFF334155.toInt())
        }
        val bells = arrayOf(floatArrayOf(0f, 0.88f), floatArrayOf(-1.35f, -0.72f), floatArrayOf(1.35f, -0.72f))
        for (bl in bells) {
            val e0x = px - fx * 11.4f + rx * bl[0] + ux * bl[1]
            val e0y = py - fy * 11.4f + ry * bl[0] + uy * bl[1]
            val e0z = pz - fz * 11.4f + rz * bl[0] + uz * bl[1]
            batch.pushTaperedPrism(true, e0x, e0y, e0z, e0x - fx * 2.1f, e0y - fy * 2.1f, e0z - fz * 2.1f, 0.55f, 0.92f, 10, 0xFF475569.toInt(), 0xFF1E293B.toInt(), capEnds = true)
        }
        if (showGear) {
            val gearPts = arrayOf(floatArrayOf(11.2f, 0f), floatArrayOf(-5.2f, -3.6f), floatArrayOf(-5.2f, 3.6f))
            for (gp in gearPts) {
                locBox(gp[0], gp[1], -3.25f, 0.34f, 0.34f, 1.18f, 0xFF94A3B8.toInt(), 0xFF64748B.toInt(), 0xFF1E293B.toInt())
            }
        }
    }

    private fun buildParkedOrbitalSpaceShuttle3D() {
        val sx = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_X
        val sy = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Y
        val sz = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Z
        val pX = OrbitalIssSpaceEngine.SHUTTLE_DOCK_PORT_X
        val pY = OrbitalIssSpaceEngine.SHUTTLE_DOCK_PORT_Y
        val pZ = OrbitalIssSpaceEngine.SHUTTLE_DOCK_PORT_Z
        buildModernSpaceShuttleAt(sx, sy, sz, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, showGear = false, bayDoorsOpen01 = engine.shuttleBayDoorsOpen01)

        // Articulated Robotic Payload Bay Arm (Canadarm / RMS) mounted on port bay sill!
        if (engine.shuttleBayDoorsOpen01 > 0.08f) {
            engine.computeShuttleBayArmJoints(armJointsGl9)
            val shX = armJointsGl9[0]; val shY = armJointsGl9[1]; val shZ = armJointsGl9[2]
            val elX = armJointsGl9[3]; val elY = armJointsGl9[4]; val elZ = armJointsGl9[5]
            val wrX = armJointsGl9[6]; val wrY = armJointsGl9[7]; val wrZ = armJointsGl9[8]
            batch.pushTaperedPrism(true, shX, shY, shZ, elX, elY, elZ, 0.24f, 0.20f, 8, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), capEnds = true)
            batch.pushTaperedPrism(true, elX, elY, elZ, wrX, wrY, wrZ, 0.20f, 0.16f, 8, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt(), capEnds = true)
            batch.pushRing3D(true, elX, elY, elZ, 0f, 0f, 1f, 0.34f, 0.10f, 10, 0xFFFACC15.toInt())
            batch.pushRing3D(true, wrX, wrY, wrZ, 0f, 0f, 1f, 0.42f, 0.14f, 12, if (engine.dockedLatched) 0xFF34D399.toInt() else 0xFFFACC15.toInt())
        }

        // Dorsal Canadarm Capture Corridor Rings hovering above the Open Payload Bay!
        if (!engine.dockedLatched) {
            val aligned = engine.lateralErrorM <= 2.6f
            val gateCol = if (aligned) 0xAA34D399.toInt() else 0x8838F8FF.toInt()
            for (g in 0..3) {
                batch.pushRing3D(false, pX, pY, pZ + g * 4.2f, 0f, 0f, 1f, 2.2f + g * 1.15f, 0.14f, 22, gateCol)
            }
            batch.pushLine(pX, pY, OrbitalIssSpaceEngine.SHUTTLE_BAY_CRADLE_Z, if (aligned) 0xCC34D399.toInt() else 0xAA38BDF8.toInt(), pX, pY, pZ + 18f, 0x2238BDF8)
        }
    }

    private fun buildVisitingCrewCapsuleAndRcsPlumes3D() {
        val px = engine.posX; val py = engine.posY; val pz = engine.posZ
        val fx = engine.fwdX; val fy = engine.fwdY; val fz = engine.fwdZ
        val rx = engine.rightX; val ry = engine.rightY; val rz = engine.rightZ
        val ux = engine.upX; val uy = engine.upY; val uz = engine.upZ

        val cadCraft = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.SPACE_SIM,
        )
        if (cadCraft != null) {
            batch.pushCompiledCadAsset(
                asset = cadCraft,
                worldX = px, worldY = py, worldZ = pz,
                rightX = rx, rightY = ry, rightZ = rz,
                upX = ux, upY = uy, upZ = uz,
                fwdX = fx, fwdY = fy, fwdZ = fz,
                renderScaleOverride = cadCraft.scaleMeters.coerceIn(2.2f, 11.0f) * 0.48f,
            )
            return
        }

        if (engine.isPilotingCrewCapsule) {
            // Iconic Dragon/Orion conical Crew Capsule for ISS Docking & Shuttle Payload Bay Canadarm Recovery!
            val noseX = px + fx * 2.3f; val noseY = py + fy * 2.3f; val noseZ = pz + fz * 2.3f
            val baseX = px - fx * 0.9f; val baseY = py - fy * 0.9f; val baseZ = pz - fz * 0.9f
            val trunkX = px - fx * 3.4f; val trunkY = py - fy * 3.4f; val trunkZ = pz - fz * 3.4f

            batch.pushTaperedPrism(true, noseX, noseY, noseZ, baseX, baseY, baseZ, 0.86f, 1.92f, 14, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), capEnds = true)
            batch.pushRing3D(true, baseX + fx * 0.08f, baseY + fy * 0.08f, baseZ + fz * 0.08f, fx, fy, fz, 1.96f, 0.14f, 14, 0xFF1E293B.toInt())
            batch.pushTaperedPrism(true, baseX, baseY, baseZ, trunkX, trunkY, trunkZ, 1.92f, 1.94f, 14, 0xFF334155.toInt(), 0xFF0F172A.toInt(), capEnds = true)
            batch.pushRing3D(true, noseX + fx * 0.04f, noseY + fy * 0.04f, noseZ + fz * 0.04f, fx, fy, fz, 0.88f, 0.12f, 14, 0xFF475569.toInt())
            for (q in 0 until 4) {
                val a = q * (PI.toFloat() * 0.5f) + (PI.toFloat() * 0.25f)
                val dx = rx * cos(a) + ux * sin(a)
                val dy = ry * cos(a) + uy * sin(a)
                val dz = rz * cos(a) + uz * sin(a)
                batch.pushPoint(px + fx * 0.7f + dx * 1.44f, py + fy * 0.7f + dy * 1.44f, pz + fz * 0.7f + dz * 1.44f, 0xEE7DD3FC.toInt(), 5.0f)
                batch.pushOrientedBox(
                    true,
                    baseX + fx * 0.55f + dx * 1.72f, baseY + fy * 0.55f + dy * 1.72f, baseZ + fz * 0.55f + dz * 1.72f,
                    fx, fy, fz, rx, ry, rz, ux, uy, uz,
                    0.65f, 0.22f, 0.22f,
                    0xFFE2E8F0.toInt(), 0xFF94A3B8.toInt(), 0xFF475569.toInt(),
                )
                val fTx = baseX - fx * 1.25f + dx * 2.18f
                val fTy = baseY - fy * 1.25f + dy * 2.18f
                val fTz = baseZ - fz * 1.25f + dz * 2.18f
                batch.pushOrientedBox(
                    true, fTx, fTy, fTz,
                    fx, fy, fz, dx, dy, dz, (-rz * sin(a) + rx * cos(a)), ry, rz,
                    1.10f, 0.34f, 0.05f,
                    0xFF1D4ED8.toInt(), 0xFFCBD5E1.toInt(), 0xFF0F172A.toInt(),
                )
            }
        } else {
            // Sealed Straight-Wing Space Shuttle during Earth Atmospheric Re-Entry, Runway 15 Landing & Lunar Colony Descent
            buildModernSpaceShuttleAt(
                px, py, pz, fx, fy, fz, rx, ry, rz, ux, uy, uz,
                showGear = engine.shuttleGearDeployed || engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING,
                bayDoorsOpen01 = 0.0f,
            )
            if (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY &&
                engine.shuttlePlasmaIntensity01 > 0.03f
            ) {
                val pInt = engine.shuttlePlasmaIntensity01
                val pA = (165 * pInt).toInt().coerceIn(22, 200)
                batch.pushTaperedPrism(
                    false,
                    px + fx * 17.5f - ux * 1.2f, py + fy * 17.5f - uy * 1.2f, pz + fz * 17.5f - uz * 1.2f,
                    px - fx * 9.0f - ux * 1.8f, py - fy * 9.0f - uy * 1.8f, pz - fz * 9.0f - uz * 1.8f,
                    2.4f, 13.5f, 14,
                    Color.argb(pA, 255, 232, 165),
                    Color.argb((pA * 0.55f).toInt(), 255, 92, 34),
                )
                // Thermal belly glow + twin swept wingtip plasma wake ribbons + warm dynamic light
                batch.pushTaperedPrism(
                    false,
                    px + fx * 11.5f - ux * 2.15f, py + fy * 11.5f - uy * 2.15f, pz + fz * 11.5f - uz * 2.15f,
                    px - fx * 14.0f - ux * 2.35f, py - fy * 14.0f - uy * 2.35f, pz - fz * 14.0f - uz * 2.35f,
                    2.8f, 5.2f, 10,
                    Color.argb((140 * pInt).toInt().coerceIn(18, 175), 255, 198, 110),
                    Color.argb((42 * pInt).toInt().coerceIn(6, 70), 255, 86, 36),
                )
                for (side in floatArrayOf(-1f, 1f)) {
                    val wx0 = px - fx * 2.2f + rx * (side * 10.2f) - ux * 1.0f
                    val wy0 = py - fy * 2.2f + ry * (side * 10.2f) - uy * 1.0f
                    val wz0 = pz - fz * 2.2f + rz * (side * 10.2f) - uz * 1.0f
                    batch.pushTaperedPrism(
                        false,
                        wx0, wy0, wz0,
                        wx0 - fx * 26f + rx * (side * 1.8f), wy0 - fy * 26f + ry * (side * 1.8f), wz0 - fz * 26f + rz * (side * 1.8f),
                        0.72f, 0.14f, 6,
                        Color.argb((155 * pInt).toInt().coerceIn(18, 185), 255, 152, 72),
                        Color.argb(0, 217, 70, 239),
                    )
                }
                batch.setPointLightA(px + fx * 6f - ux * 2.5f, py + fy * 6f - uy * 2.5f, pz + fz * 6f - uz * 2.5f, 1.0f, 0.56f, 0.24f, 52f * pInt)
            }
            if (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase == ShuttleReentryPhase.RUNWAY_FINAL_APPROACH &&
                engine.shuttleTouchdownDone && engine.shuttleRunwaySpeedMps > 8f
            ) {
                val cx0 = px - fx * 14f + ux * 1.1f; val cy0 = py - fy * 14f + uy * 1.1f; val cz0 = pz - fz * 14f + uz * 1.1f
                val cx1 = px - fx * 30f + ux * 2.6f; val cy1 = py - fy * 30f + uy * 2.6f; val cz1 = pz - fz * 30f + uz * 2.6f
                batch.pushLine(cx0, cy0, cz0, 0xFFE2E8F0.toInt(), cx1, cy1, cz1, 0xFFE2E8F0.toInt())
                batch.pushTaperedPrism(false, cx1, cy1, cz1, cx1 + fx * 4.5f, cy1 + fy * 4.5f, cz1 + fz * 4.5f, 5.2f, 1.1f, 12, 0xEEFB923C.toInt(), 0xEEF8FAFC.toInt())
            }
        }

        // Live 6-DOF Directional RCS / Lunar Descent Hover Plume Jets
        if (engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING && engine.rcsPlumeActivity01 > 0.05f) {
            val plen = 2.4f + 4.8f * engine.rcsPlumeActivity01
            val ox = px - ux * 0.9f; val oy = py - uy * 0.9f; val oz = pz - uz * 0.9f
            batch.pushTaperedPrism(false, ox, oy, oz, ox - ux * plen, oy - uy * plen, oz - uz * plen, 0.65f, 0.10f, 8, 0xEEFFF7ED.toInt(), 0x55FB923C)
        }
        val cF = engine.lastRcsCmdFwd
        val cR = engine.lastRcsCmdRight
        val cU = engine.lastRcsCmdUp
        if (abs(cF) > 0.06f) {
            val dir = if (cF > 0f) -1f else 1f
            val ox = px + fx * (dir * 3.4f)
            val oy = py + fy * (dir * 3.4f)
            val oz = pz + fz * (dir * 3.4f)
            val plen = 1.8f + 3.2f * abs(cF)
            batch.pushTaperedPrism(false, ox, oy, oz, ox + fx * dir * plen, oy + fy * dir * plen, oz + fz * dir * plen, 0.42f, 0.05f, 6, 0xDD7DD3FC.toInt(), 0x1138BDF8)
        }
        if (abs(cR) > 0.06f) {
            val dir = if (cR > 0f) -1f else 1f
            val ox = px + rx * (dir * 2.2f)
            val oy = py + ry * (dir * 2.2f)
            val oz = pz + rz * (dir * 2.2f)
            val plen = 1.3f + 2.2f * abs(cR)
            batch.pushTaperedPrism(false, ox, oy, oz, ox + rx * dir * plen, oy + ry * dir * plen, oz + rz * dir * plen, 0.28f, 0.04f, 6, 0xDD7DD3FC.toInt(), 0x1138BDF8)
        }
        if (abs(cU) > 0.06f) {
            val dir = if (cU > 0f) -1f else 1f
            val ox = px + ux * (dir * 1.9f)
            val oy = py + uy * (dir * 1.9f)
            val oz = pz + uz * (dir * 1.9f)
            val plen = 1.3f + 2.2f * abs(cU)
            batch.pushTaperedPrism(false, ox, oy, oz, ox + ux * dir * plen, oy + uy * dir * plen, oz + uz * dir * plen, 0.28f, 0.04f, 6, 0xDD7DD3FC.toInt(), 0x1138BDF8)
        }
    }

    private fun pushFlatQuadUniform(
        opaque: Boolean,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        col: Int,
    ) {
        batch.pushQuad(opaque, x0, y0, z0, col, x1, y1, z1, col, x2, y2, z2, col, x3, y3, z3, col)
    }

    private fun pushAlignedBox(
        opaque: Boolean,
        cx: Float, cy: Float, cz: Float,
        hx: Float, hy: Float, hz: Float,
        topCol: Int, sideCol: Int, botCol: Int,
    ) {
        batch.pushOrientedBox(
            opaque, cx, cy, cz,
            1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f,
            hx, hy, hz, topCol, sideCol, botCol,
        )
    }

    private fun buildShuttleEarthRunwayScene3D() {
        // Coastal green spaceport apron (Z = -0.35m)
        pushFlatQuadUniform(true, -1600f, -950f, -0.35f, 2400f, -950f, -0.35f, 2400f, 950f, -0.35f, -1600f, 950f, -0.35f, 0xFF1A4636.toInt())
        // 1400m Kennedy Shuttle Landing Facility Runway 15 Slab + Threshold Piano Keys + Centerline Dashes
        for (seg in 0 until 14) {
            val x0 = seg * 100f
            val x1 = x0 + 100f
            val rCol = if ((seg and 1) == 0) 0xFF2B3440.toInt() else 0xFF232B35.toInt()
            pushFlatQuadUniform(true, x0, -28f, 0f, x1, -28f, 0f, x1, 28f, 0f, x0, 28f, 0f, rCol)
            pushFlatQuadUniform(true, x0 + 18f, -1.2f, 0.12f, x0 + 68f, -1.2f, 0.12f, x0 + 68f, 1.2f, 0.12f, x0 + 18f, 1.2f, 0.12f, 0xFFF8FAFC.toInt())
            pushFlatQuadUniform(true, x0, -25.8f, 0.12f, x1, -25.8f, 0.12f, x1, -24.4f, 0.12f, x0, -24.4f, 0.12f, 0xFFE2E8F0.toInt())
            pushFlatQuadUniform(true, x0, 24.4f, 0.12f, x1, 24.4f, 0.12f, x1, 25.8f, 0.12f, x0, 25.8f, 0.12f, 0xFFE2E8F0.toInt())
        }
        // Atlantic Ocean shoreline flanking east edge + touchdown aiming-point blocks
        pushFlatQuadUniform(true, -1600f, 220f, -0.18f, 2400f, 220f, -0.18f, 2400f, 950f, -0.18f, -1600f, 950f, -0.18f, 0xFF0284C7.toInt())
        pushFlatQuadUniform(true, 290f, -19f, 0.18f, 345f, -19f, 0.18f, 345f, -9f, 0.18f, 290f, -9f, 0.18f, 0xFFFFFFFF.toInt())
        pushFlatQuadUniform(true, 290f, 9f, 0.18f, 345f, 9f, 0.18f, 345f, 19f, 0.18f, 290f, 19f, 0.18f, 0xFFFFFFFF.toInt())
        for (k in -4..4) {
            if (k == 0) continue
            val ky = k * 5.2f
            pushFlatQuadUniform(true, 10f, ky - 1.4f, 0.16f, 44f, ky - 1.4f, 0.16f, 44f, ky + 1.4f, 0.16f, 10f, ky + 1.4f, 0.16f, 0xFFFFFFFF.toInt())
        }
        // Orbiter Processing Hangars & Air Traffic Control Tower
        pushAlignedBox(true, 420f, 82f, 16f, 52f, 26f, 16f, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt(), 0xFF64748B.toInt())
        pushAlignedBox(true, 580f, 82f, 14f, 44f, 22f, 14f, 0xFFF1F5F9.toInt(), 0xFFCBD5E1.toInt(), 0xFF64748B.toInt())
        pushAlignedBox(true, 310f, -72f, 24f, 12f, 12f, 24f, 0xFFCBD5E1.toInt(), 0xFF94A3B8.toInt(), 0xFF475569.toInt())
        pushAlignedBox(true, 310f, -72f, 51f, 16f, 16f, 5.5f, 0xFF38BDF8.toInt(), 0xFF0284C7.toInt(), 0xFF0C4A6E.toInt())
        // PAPI Glide-Slope Lights & Approach Lead-In Strobes
        for (i in 0 until 4) {
            val tooLow = (engine.posZ / (-engine.posX).coerceAtLeast(40f)) < (0.14f + i * 0.025f)
            batch.pushPoint(160f, -38f - i * 8.5f, 2.2f, if (tooLow) 0xFFEF4444.toInt() else 0xFFFFFFFF.toInt(), 9.0f)
        }
        for (s in 1..6) {
            val flash = (((engine.simTimeSec * 8f).toInt() + s) % 6) == 0
            batch.pushPoint(-s * 75f, 0f, 0.8f, if (flash) 0xFFFFFFFF.toInt() else 0xCC38BDF8.toInt(), if (flash) 11.0f else 6.0f)
        }
    }

    private fun buildLunarColonySurfaceScene3D() {
        // 1) Brilliant Blue-White Earth Hanging in Pitch-Black Lunar Sky!
        batch.pushPoint(engine.posX + 2400f, engine.posY - 950f, engine.posZ + 1350f, 0xFF7DD3FC.toInt(), 42.0f)
        batch.pushPoint(engine.posX + 2400f, engine.posY - 950f, engine.posZ + 1350f, 0xFFE0F2FE.toInt(), 26.0f)

        // 2) Sculpted Cratered Grey Lunar Regolith Terrain Mesh (`lunarSurfaceHeightAt`)
        val gridHalf = 420f
        val step = 35f
        var gx = -gridHalf
        while (gx < gridHalf) {
            var gy = -gridHalf
            while (gy < gridHalf) {
                val z00 = engine.lunarSurfaceHeightAt(gx, gy)
                val z10 = engine.lunarSurfaceHeightAt(gx + step, gy)
                val z11 = engine.lunarSurfaceHeightAt(gx + step, gy + step)
                val z01 = engine.lunarSurfaceHeightAt(gx, gy + step)
                val mx = gx + step * 0.5f
                val my = gy + step * 0.5f
                val zm = engine.lunarSurfaceHeightAt(mx, my)
                val inPad = hypot(mx, my) < 58f
                val col = if (inPad) 0xFF6B7280.toInt() else 0xFF9CA3AF.toInt()
                val colM = if (inPad) 0xFF737B89.toInt() else 0xFFA6AEB9.toInt()
                batch.pushTessellatedCell4TriUpward(
                    true,
                    gx, gy, z00, col,
                    gx + step, gy, z10, col,
                    gx + step, gy + step, z11, col,
                    gx, gy + step, z01, col,
                    mx, my, zm, colM,
                    upAxis = 2,
                )
                gy += step
            }
            gx += step
        }

        // 3) Tranquility Colony Base — Illuminated Landing Pad Alpha at (0, 0, 0)
        pushFlatQuadUniform(true, -22f, -22f, 0.16f, 22f, -22f, 0.16f, 22f, 22f, 0.16f, -22f, 22f, 0.16f, 0xFF334155.toInt())
        pushFlatQuadUniform(true, -11f, -9f, 0.24f, -7.5f, -9f, 0.24f, -7.5f, 9f, 0.24f, -11f, 9f, 0.24f, 0xFFFACC15.toInt())
        pushFlatQuadUniform(true, 7.5f, -9f, 0.24f, 11f, -9f, 0.24f, 11f, 9f, 0.24f, 7.5f, 9f, 0.24f, 0xFFFACC15.toInt())
        pushFlatQuadUniform(true, -8f, -1.8f, 0.24f, 8f, -1.8f, 0.24f, 8f, 1.8f, 0.24f, -8f, 1.8f, 0.24f, 0xFFFACC15.toInt())
        batch.pushRing3D(false, 0f, 0f, 0.35f, 0f, 0f, 1f, 20.5f, 0.55f, 32, 0xCC34D399.toInt())

        // 4) Pressurized Geodesic Habitat Domes, Airlock Tunnels, Solar Farm & High-Gain Dish
        val domes = arrayOf(
            floatArrayOf(46f, -32f, 12.5f, 10.5f),
            floatArrayOf(58f, 6f, 10.0f, 8.5f),
            floatArrayOf(28f, -56f, 9.0f, 7.8f),
        )
        for (dm in domes) {
            val dx = dm[0]; val dy = dm[1]; val rad = dm[2]; val ht = dm[3]
            batch.pushTaperedPrism(true, dx, dy, 0f, dx, dy, ht * 0.65f, rad, rad * 0.88f, 14, 0xFFE2E8F0.toInt(), 0xFFCBD5E1.toInt(), capEnds = true)
            batch.pushTaperedPrism(true, dx, dy, ht * 0.65f, dx, dy, ht, rad * 0.88f, rad * 0.25f, 14, 0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt(), capEnds = true)
            batch.pushRing3D(false, dx, dy, ht * 0.42f, 0f, 0f, 1f, rad * 0.98f, 0.85f, 18, 0xDD38BDF8.toInt())
        }
        batch.pushTaperedPrism(true, 52f, -26f, 2.8f, 56f, 0f, 2.8f, 2.1f, 2.1f, 10, 0xFFF8FAFC.toInt(), 0xFFCBD5E1.toInt(), capEnds = true)
        batch.pushTaperedPrism(true, 33f, -49f, 2.6f, 43f, -38f, 2.6f, 1.9f, 1.9f, 10, 0xFFF8FAFC.toInt(), 0xFFCBD5E1.toInt(), capEnds = true)
        // Gimballed sun-tracking Lunar Colony photovoltaic farm (clamped safely above regolith z=0)
        val lsx = batch.sunDirX
        val lsy = batch.sunDirY
        val lsz = batch.sunDirZ.coerceAtLeast(0.28f)
        val lsNorm = kotlin.math.sqrt(lsx * lsx + lsy * lsy + lsz * lsz).coerceAtLeast(1e-3f)
        val snX = lsx / lsNorm; val snY = lsy / lsNorm; val snZ = lsz / lsNorm
        val lhLen = kotlin.math.hypot(snX, snY).coerceAtLeast(1e-3f)
        val axX = -snY / lhLen; val axY = snX / lhLen
        val chX = snZ * axY; val chY = -snZ * axX; val chZ = snX * axY - snY * axX
        val pvW = 4.6f; val pvL = 10.2f
        val pzBase = 5.4f
        for (si in 0 until 3) {
            val px = -38f - si * 14f; val py = 38f
            batch.pushTaperedPrism(true, px, py, 0f, px, py, pzBase, 0.62f, 0.42f, 8, 0xFF94A3B8.toInt(), 0xFFCBD5E1.toInt(), capEnds = true)
            val ux = axX * pvW; val uy = axY * pvW
            val vx = chX * pvL; val vy = chY * pvL; val vz = chZ * pvL
            batch.pushQuad(
                true,
                px - ux - vx, py - uy - vy, (pzBase - vz).coerceAtLeast(0.9f), 0xFF1E3A8A.toInt(),
                px + ux - vx, py + uy - vy, (pzBase - vz).coerceAtLeast(0.9f), 0xFF2563EB.toInt(),
                px + ux + vx, py + uy + vy, (pzBase + vz).coerceAtLeast(0.9f), 0xFF1D4ED8.toInt(),
                px - ux + vx, py - uy + vy, (pzBase + vz).coerceAtLeast(0.9f), 0xFF1E40AF.toInt(),
            )
            batch.pushQuad(
                true,
                px + ux - vx, py + uy - vy, (pzBase - vz).coerceAtLeast(0.9f), 0xFF0F172A.toInt(),
                px - ux - vx, py - uy - vy, (pzBase - vz).coerceAtLeast(0.9f), 0xFF1E293B.toInt(),
                px - ux + vx, py - uy + vy, (pzBase + vz).coerceAtLeast(0.9f), 0xFF0F172A.toInt(),
                px + ux + vx, py + uy + vy, (pzBase + vz).coerceAtLeast(0.9f), 0xFF1E293B.toInt(),
            )
        }
        batch.pushTaperedPrism(true, 44f, 38f, 0f, 44f, 38f, 20f, 0.9f, 0.65f, 8, 0xFFF4C95D.toInt(), 0xFFD97706.toInt(), capEnds = true)
        batch.pushRing3D(true, 44f, 38f, 21f, 1f, 0.2f, 0.4f, 4.8f, 0.9f, 16, 0xFFF8FAFC.toInt())

        // Pulsing Landing Pad Alpha Corner Beacons
        val pulse = 0.55f + 0.45f * sin(engine.simTimeSec * 5.2f)
        for (bx in floatArrayOf(-21f, 21f)) {
            for (by in floatArrayOf(-21f, 21f)) {
                batch.pushPoint(bx, by, 1.6f, 0xFF34D399.toInt(), 8.5f + 4.5f * pulse)
            }
        }
    }

    private fun buildAsteroidPhotonRaceScene3D() {
        // 1. 12 Neon Warp-Gate Rings along orbital slalom corridor
        for (g in 0 until OrbitalIssSpaceEngine.RACE_GATE_COUNT) {
            val isNext = (g == engine.activeGateIndex)
            val col = if (isNext) 0xEE38F8FF.toInt() else 0x88F59E0B.toInt()
            batch.pushRing3D(
                opaque = false,
                cx = engine.gateX[g], cy = engine.gateY[g], cz = engine.gateZ[g],
                nx = 1f, ny = 0f, nz = 0f,
                radius = if (isNext) 26f else 22f,
                tubeHalfWidth = if (isNext) 1.6f else 0.9f,
                segs = 22,
                col = col,
            )
        }

        // 2. 44 Tumbling 3D Faceted Asteroids
        for (a in engine.asteroids) {
            if (!a.active) continue
            val topC = when (a.composition) {
                1 -> 0xFF94A3B8.toInt()
                2 -> 0xFF67E8F9.toInt()
                else -> 0xFFA8896C.toInt()
            }
            val midC = when (a.composition) {
                1 -> 0xFF64748B.toInt()
                2 -> 0xFF475569.toInt()
                else -> 0xFF785E47.toInt()
            }
            val botC = when (a.composition) {
                1 -> 0xFF334155.toInt()
                2 -> 0xFF1E293B.toInt()
                else -> 0xFF3E2F23.toInt()
            }
            val squash = 0.78f + 0.18f * cos(a.rotRad)
            batch.pushOctaSphere(true, a.x, a.y, a.z, a.radiusM, a.radiusM * squash, a.radiusM * 0.88f, topC, midC, botC, 7)
        }

        // 3. AI Rival Starfighter
        val rvx = engine.posX + engine.rivalForwardOffsetM
        val rvy = engine.rivalLatY
        val rvz = engine.rivalLatZ
        batch.pushTaperedPrism(true, rvx + 4.5f, rvy, rvz, rvx - 3.2f, rvy, rvz, 0.2f, 1.4f, 6, 0xFFF43F5E.toInt(), 0xFF881337.toInt())
        batch.pushOrientedBox(true, rvx - 1.0f, rvy, rvz, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1.4f, 4.8f, 0.18f, 0xFFFB7185.toInt(), 0xFF9F1239.toInt(), 0xFF4C0519.toInt())

        // 4. Player Starfighter in External Chase Mode
        if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
            val px = engine.posX; val py = engine.posY; val pz = engine.posZ
            batch.pushTaperedPrism(
                true,
                px + engine.fwdX * 5.2f, py + engine.fwdY * 5.2f, pz + engine.fwdZ * 5.2f,
                px - engine.fwdX * 3.4f, py - engine.fwdY * 3.4f, pz - engine.fwdZ * 3.4f,
                0.18f, 1.45f, 6, 0xFFE2E8F0.toInt(), 0xFF334155.toInt(),
            )
            batch.pushOrientedBox(
                true, px - engine.fwdX * 0.8f, py - engine.fwdY * 0.8f, pz - engine.fwdZ * 0.8f,
                engine.fwdX, engine.fwdY, engine.fwdZ,
                engine.rightX, engine.rightY, engine.rightZ,
                engine.upX, engine.upY, engine.upZ,
                1.6f, 5.2f, 0.18f, 0xFF38BDF8.toInt(), 0xFF1E3A8A.toInt(), 0xFF0F172A.toInt(),
            )
            val burn = if (engine.afterburnerHeld) 5.2f else 2.4f
            batch.pushTaperedPrism(
                false,
                px - engine.fwdX * 3.4f, py - engine.fwdY * 3.4f, pz - engine.fwdZ * 3.4f,
                px - engine.fwdX * (3.4f + burn), py - engine.fwdY * (3.4f + burn), pz - engine.fwdZ * (3.4f + burn),
                0.65f, 0.08f, 7, 0xEE38F8FF.toInt(), 0x1122D3EE,
            )
        }

        // 5. Twin 3D Photon Cannon Plasma Bolts, Asteroid Explosion Fireballs & Predicted Trajectory Arc
        buildOrbitalPhotonBoltsAndExplosions3D()
    }

    private fun buildPredictedTrajectoryArc3D() {
        val nPts = engine.trajectoryArcPointsCount
        if (nPts < 2) return
        for (k in 0 until nPts - 1) {
            val u = k.toFloat() / (nPts - 1).toFloat()
            val c0 = if (u < 0.35f) 0xFF38F8FF.toInt() else 0xDD22D3EE.toInt()
            val c1 = if (u < 0.85f) 0xDD38BDF8.toInt() else 0xEE34D399.toInt()
            batch.pushLine(
                engine.trajArcX[k], engine.trajArcY[k], engine.trajArcZ[k], c0,
                engine.trajArcX[k + 1], engine.trajArcY[k + 1], engine.trajArcZ[k + 1], c1,
            )
            if ((k % 6) == 0) {
                batch.pushPoint(engine.trajArcX[k], engine.trajArcY[k], engine.trajArcZ[k], 0xEE67E8F9.toInt(), 6.5f)
            }
        }
        val last = nPts - 1
        batch.pushOctaSphere(
            false,
            engine.trajArcX[last], engine.trajArcY[last], engine.trajArcZ[last],
            0.9f, 0.9f, 0.9f,
            0xDD34D399.toInt(), 0xAA10B981.toInt(), 0x88059669.toInt(),
            lonSegs = 8,
        )
    }

    private fun buildOrbitalPhotonBoltsAndExplosions3D() {
        for (b in engine.photonBolts) {
            if (!b.active) continue
            val vLen = sqrt(b.vx * b.vx + b.vy * b.vy + b.vz * b.vz).coerceAtLeast(1f)
            val ux = b.vx / vLen; val uy = b.vy / vLen; val uz = b.vz / vLen
            batch.pushTaperedPrism(
                false,
                b.x + ux * 3.6f, b.y + uy * 3.6f, b.z + uz * 3.6f,
                b.x - ux * 3.6f, b.y - uy * 3.6f, b.z - uz * 3.6f,
                0.22f, 0.42f, 6, 0xFFFFFFFF.toInt(), 0xEE22D3EE.toInt(),
            )
            batch.setPointLightA(b.x, b.y, b.z, 0.2f, 0.95f, 1.0f, 28f)
        }
        for (ex in engine.explosions) {
            if (!ex.active) continue
            val frac = (ex.ageSec / 1.15f).coerceIn(0f, 1f)
            val rad = 2.4f + ex.maxRadiusM * frac
            val a = ((1f - frac) * 218f).toInt().coerceIn(18, 225)
            val coreR = (rad * (1f - frac * 0.52f)).coerceAtLeast(1.4f)
            val shellR = (rad * 0.92f).coerceAtLeast(2.0f)
            val hazeR = (rad * 1.28f).coerceAtLeast(2.8f)
            // Multi-layer Beer-Lambert thermal plasma fireball + translucent smoke crown + expanding shockwave ring
            batch.pushOctaSphere(
                false, ex.x, ex.y, ex.z, coreR, coreR, coreR,
                Color.argb(a, 255, 255, 255),
                Color.argb((a * 0.9f).toInt(), 254, 240, 138),
                Color.argb((a * 0.72f).toInt(), 251, 146, 60),
                10,
            )
            batch.pushOctaSphere(
                false, ex.x, ex.y, ex.z, shellR, shellR * 0.94f, shellR,
                Color.argb((a * 0.68f).toInt(), Color.red(ex.coreArgb), Color.green(ex.coreArgb), Color.blue(ex.coreArgb)),
                Color.argb((a * 0.52f).toInt(), 234, 88, 12),
                Color.argb((a * 0.34f).toInt(), 153, 27, 27),
                10,
            )
            batch.pushOctaSphere(
                false, ex.x, ex.y, ex.z, hazeR, hazeR * 0.88f, hazeR,
                Color.argb((a * 0.34f).toInt(), 249, 115, 22),
                Color.argb((a * 0.24f).toInt(), 120, 53, 15),
                Color.argb((a * 0.16f).toInt(), 30, 41, 59),
                8,
            )
            batch.pushRing3D(
                false, ex.x, ex.y, ex.z,
                cFx, cFy, cFz,
                rad * 1.18f, (0.72f * (1f - frac * 0.45f)).coerceAtLeast(0.18f),
                22, Color.argb(a, 56, 248, 255),
            )
        }
        // 3D Asteroid Explosion Particles: tumbling molten rock shards, radial plasma streaks & cooling embers!
        for (dp in engine.debrisParticles) {
            if (!dp.active) continue
            val u = (dp.ageSec / dp.maxLifeSec.coerceAtLeast(0.2f)).coerceIn(0f, 1f)
            val a = ((1f - u * u) * 240f).toInt().coerceIn(16, 245)
            val cr = Color.red(dp.coreArgb)
            val cg = Color.green(dp.coreArgb)
            val cb = Color.blue(dp.coreArgb)
            when (dp.kind) {
                0 -> {
                    val sz = (dp.sizeM * (1f - u * 0.25f)).coerceAtLeast(0.45f)
                    val sq = 0.58f + 0.35f * cos(dp.rotRad)
                    val topCol = Color.argb(a, cr, cg, cb)
                    val midCol = Color.argb(a, (cr * 0.65f).toInt(), (cg * 0.55f).toInt(), (cb * 0.55f).toInt())
                    batch.pushOctaSphere(true, dp.x, dp.y, dp.z, sz, sz * sq, sz * 0.76f, topCol, midCol, 0xFF334155.toInt(), 5)
                }
                1 -> {
                    val tx = dp.x - dp.vx * 0.048f
                    val ty = dp.y - dp.vy * 0.048f
                    val tz = dp.z - dp.vz * 0.048f
                    batch.pushLine(
                        dp.x, dp.y, dp.z, Color.argb(a, 255, 255, 255),
                        tx, ty, tz, Color.argb((a * 0.45f).toInt(), cr, cg, cb),
                    )
                    batch.pushPoint(dp.x, dp.y, dp.z, Color.argb(a, cr, cg, cb), 5.2f * (1f - u * 0.45f))
                }
                else -> {
                    val embCol = Color.argb((a * 0.85f).toInt(), 255, (190 * (1f - u * 0.65f)).toInt(), (75 * (1f - u)).toInt())
                    batch.pushPoint(dp.x, dp.y, dp.z, embCol, (6.5f * (1f - u * 0.35f)).coerceAtLeast(2.2f))
                }
            }
        }
    }

    private fun buildSpaceMultiplayerPeersGl() {
        val peers = SenviaMultiplayerNetEngine.activePeersFor("SPACE")
        if (peers.isEmpty()) return
        for (peer in peers) {
            val cy = cos(peer.yaw); val sy = sin(peer.yaw); val cp = cos(peer.pitch); val sp = sin(peer.pitch)
            val fx = sy * cp; val fy = sp; val fz = cy * cp
            batch.pushTaperedPrism(true, peer.x + fx * 3.8f, peer.y + fy * 3.8f, peer.z + fz * 3.8f, peer.x - fx * 2.8f, peer.y - fy * 2.8f, peer.z - fz * 2.8f, 0.25f, 1.55f, 8, 0xFF38BDF8.toInt(), 0xFF0F766E.toInt(), capEnds = true)
            batch.pushOctaSphere(true, peer.x + fx * 1.4f, peer.y + fy * 1.4f, peer.z + fz * 1.4f, 1.05f, 0.85f, 1.05f, 0xFFF4C95D.toInt(), 0xFFCBD5E1.toInt(), 0xFF475569.toInt(), 8)
            if (peer.firing) {
                batch.pushLine(peer.x + fx * 3.8f, peer.y + fy * 3.8f, peer.z + fz * 3.8f, 0xFF38F8FF.toInt(), peer.x + fx * 42f, peer.y + fy * 42f, peer.z + fz * 42f, 0x4422D3EE)
            }
        }
    }
}

// =================================================================================================
// 3. UNDERWATER REEF & SHIPWRECK SUBMERSIBLE — HARDWARE OPENGL ES 2.0 3D RENDERER
// =================================================================================================

