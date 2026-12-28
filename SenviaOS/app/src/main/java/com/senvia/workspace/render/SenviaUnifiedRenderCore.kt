package com.senvia.workspace.render

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLUtils
import com.senvia.workspace.sky.SenviaSkyCatalog
import com.senvia.workspace.sky.SenviaSkyEphemeris
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-allocation 3D camera view-cone frustum culler shared across Software 3D+ and OpenGL ES renderers.
 * All vectors are world-space (+X East, +Y Up, +Z South).
 */
object SenviaFrustum3D {
    private var eyeX = 0f
    private var eyeY = 0f
    private var eyeZ = 0f
    private var fwdX = 0f
    private var fwdY = 0f
    private var fwdZ = -1f
    private var rightX = 1f
    private var rightY = 0f
    private var rightZ = 0f
    private var upX = 0f
    private var upY = 1f
    private var upZ = 0f
    private var tanHalfFovX = 1.2f
    private var tanHalfFovY = 1.4f
    private var active = false

    fun disable() {
        active = false
    }

    fun configure(
        eX: Float, eY: Float, eZ: Float,
        fX: Float, fY: Float, fZ: Float,
        rX: Float, rY: Float, rZ: Float,
        uX: Float, uY: Float, uZ: Float,
        halfFovTanX: Float,
        halfFovTanY: Float,
    ) {
        eyeX = eX; eyeY = eY; eyeZ = eZ
        fwdX = fX; fwdY = fY; fwdZ = fZ
        rightX = rX; rightY = rY; rightZ = rZ
        upX = uX; upY = uY; upZ = uZ
        tanHalfFovX = halfFovTanX.coerceIn(0.45f, 4.0f)
        tanHalfFovY = halfFovTanY.coerceIn(0.45f, 4.5f)
        active = true
    }

    /**
     * Conservative sphere-vs-view-cone test. Returns true when disabled or when any part of the sphere
     * lies within the padded camera frustum.
     */
    fun isSphereVisible(
        wx: Float,
        wy: Float,
        wz: Float,
        radiusM: Float,
        nearM: Float = -3.5f,
        farM: Float = 135f,
    ): Boolean {
        if (!active) return true
        val dx = wx - eyeX
        val dy = wy - eyeY
        val dz = wz - eyeZ
        val zCam = dx * fwdX + dy * fwdY + dz * fwdZ
        if (zCam < nearM - radiusM || zCam > farM + radiusM) return false
        if (zCam <= 0.5f) return true
        val xCam = dx * rightX + dy * rightY + dz * rightZ
        val yCam = dx * upX + dy * upY + dz * upZ
        if (abs(xCam) > zCam * tanHalfFovX + radiusM * 1.45f) return false
        if (abs(yCam) > zCam * tanHalfFovY + radiusM * 1.45f) return false
        return true
    }
}

/**
 * Continuous altitude & solar-elevation sky/horizon color model shared by Sanctuary Grove,
 * Flight Simulator, and Orbital Space Shuttle atmospheric re-entry (`126 km -> 0 km`).
 */
object SenviaAtmospherePalette {
    /**
     * Writes 9 floats into [out9]:
     *   [0..2] zenith RGB (0..1)
     *   [3..5] horizon RGB (0..1)
     *   [6..8] clear/ambient sky RGB (0..1)
     */
    fun evaluateSkyColors(
        altitudeKm: Float,
        sunAltDeg: Float,
        overcast01: Float,
        out9: FloatArray,
    ) {
        val altNorm = (altitudeKm / 126f).coerceIn(0f, 1f)
        // Smooth transition from full vacuum (1.0) to dense lower atmosphere (0.0)
        val atmoDensity = (1f - altNorm).pow(1.45f).coerceIn(0f, 1f)
        val dayFrac = ((sunAltDeg + 8f) / 26f).coerceIn(0f, 1f)
        val twilight = (1f - abs(sunAltDeg + 1f) / 10f).coerceIn(0f, 1f)
        val ov = overcast01.coerceIn(0f, 1f)

        // Deep space / mesosphere base
        val vacR = 0.010f
        val vacG = 0.020f
        val vacB = 0.055f

        // Tropospheric sky (day vs twilight vs night)
        var dayZR = 0.09f; var dayZG = 0.24f; var dayZB = 0.56f
        var dayHR = 0.34f; var dayHG = 0.58f; var dayHB = 0.84f
        if (twilight > 0.01f) {
            dayHR = lerp(dayHR, 0.78f, twilight * 0.65f)
            dayHG = lerp(dayHG, 0.42f, twilight * 0.65f)
            dayHB = lerp(dayHB, 0.28f, twilight * 0.65f)
        }
        val ntZR = 0.012f; val ntZG = 0.022f; val ntZB = 0.060f
        val ntHR = 0.032f; val ntHG = 0.054f; val ntHB = 0.110f

        var zr = lerp(ntZR, dayZR, dayFrac)
        var zg = lerp(ntZG, dayZG, dayFrac)
        var zb = lerp(ntZB, dayZB, dayFrac)
        var hr = lerp(ntHR, dayHR, dayFrac)
        var hg = lerp(ntHG, dayHG, dayFrac)
        var hb = lerp(ntHB, dayHB, dayFrac)

        if (ov > 0.01f) {
            val ovL = lerp(0.08f, 0.58f, dayFrac)
            zr = lerp(zr, ovL * 0.88f, ov * 0.72f)
            zg = lerp(zg, ovL * 0.92f, ov * 0.72f)
            zb = lerp(zb, ovL, ov * 0.72f)
            hr = lerp(hr, ovL * 0.95f, ov * 0.65f)
            hg = lerp(hg, ovL * 0.97f, ov * 0.65f)
            hb = lerp(hb, ovL * 1.02f, ov * 0.65f)
        }

        val effAtmo = atmoDensity.coerceIn(0f, 1f)
        out9[0] = lerp(vacR, zr, effAtmo)
        out9[1] = lerp(vacG, zg, effAtmo)
        out9[2] = lerp(vacB, zb, effAtmo)
        out9[3] = lerp(vacR * 1.6f + 0.04f * effAtmo, hr, effAtmo)
        out9[4] = lerp(vacG * 2.1f + 0.10f * effAtmo, hg, effAtmo)
        out9[5] = lerp(vacB * 2.4f + 0.18f * effAtmo, hb, effAtmo)
        out9[6] = lerp(out9[0], out9[3], 0.45f)
        out9[7] = lerp(out9[1], out9[4], 0.45f)
        out9[8] = lerp(out9[2], out9[5], 0.45f)
    }

    /** Starfield alpha multiplier during orbital re-entry descent (1.0 in orbit -> 0.0 in sunlit lower atmosphere). */
    fun reentryStarAlpha(altitudeKm: Float): Float {
        val u = ((126f - altitudeKm) / (126f - 12f)).coerceIn(0f, 1f)
        return (1f - u * 1.25f).coerceIn(0f, 0.85f)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}

/**
 * Hardware-accelerated OpenGL ES 2.0 real-time celestial dome renderer backed by the exact same
 * J2000 Hipparcos catalog (5,044 stars), NASA SVS #4851 Milky Way map, and [SenviaSkyEphemeris]
 * snapshots used by the Software 3D+ renderer.
 */
class SenviaRealTimeGlSkyRenderer {
    companion object {
        private const val MW_LAT_SEGS = 28
        private const val MW_LON_SEGS = 48

        private const val MW_VERT = """
            uniform mat4 uVP;
            uniform mat3 uWorldFromJ2000;
            uniform vec3 uEyePos;
            uniform float uRadius;
            attribute vec3 aDirJ2000;
            attribute vec2 aUv;
            varying vec2 vUv;
            varying float vWorldY;
            varying vec3 vDirJ2000;
            void main() {
                vec3 wDir = normalize(uWorldFromJ2000 * aDirJ2000);
                vUv = aUv;
                vWorldY = wDir.y;
                vDirJ2000 = aDirJ2000;
                gl_Position = uVP * vec4(uEyePos + wDir * uRadius, 1.0);
            }
        """

        private const val MW_FRAG = """
            precision mediump float;
            uniform sampler2D uMwTex;
            uniform float uGain;
            uniform float uFullSphere;
            varying vec2 vUv;
            varying float vWorldY;
            varying vec3 vDirJ2000;
            void main() {
                if (uFullSphere < 0.5 && vWorldY < -0.01) discard;
                vec3 col = texture2D(uMwTex, vUv).rgb;
                vec3 eDir = normalize(vDirJ2000);
                float lmcDot = dot(eDir, vec3(0.05477, 0.34159, -0.93825));
                if (lmcDot > 0.96) {
                    float wLmc = exp(-2.0 * (1.0 - lmcDot) / 0.0072) * 0.28;
                    col += vec3(0.80, 0.88, 1.12) * wLmc;
                }
                float smcDot = dot(eDir, vec3(0.28794, 0.06732, -0.95528));
                if (smcDot > 0.98) {
                    float wSmc = exp(-2.0 * (1.0 - smcDot) / 0.0023) * 0.22;
                    col += vec3(0.78, 0.86, 1.10) * wSmc;
                }
                float ext = (uFullSphere >= 0.5) ? 1.0 : smoothstep(-0.01, 0.25, vWorldY);
                float lum = clamp(col.r * 0.30 + col.g * 0.55 + col.b * 0.15, 0.0, 1.0);
                float alpha = clamp(pow(lum, 0.92) * uGain * ext, 0.0, 0.82);
                if (alpha < 0.004) discard;
                vec3 toned = clamp(pow(max(col, vec3(0.0)), vec3(0.80)) * 1.45, 0.0, 1.0);
                gl_FragColor = vec4(toned, alpha);
            }
        """

        private const val STAR_VERT = """
            uniform mat4 uVP;
            uniform mat3 uWorldFromJ2000;
            uniform vec3 uEyePos;
            uniform float uRadius;
            uniform float uLimitMag;
            uniform float uDensity;
            uniform float uFullSphere;
            attribute vec3 aDirJ2000;
            attribute float aMag;
            attribute vec3 aColor;
            varying vec3 vColor;
            varying float vAlpha;
            void main() {
                if (aMag > uLimitMag + 0.45) {
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    gl_PointSize = 0.0;
                    vColor = aColor;
                    vAlpha = 0.0;
                    return;
                }
                vec3 wDir = normalize(uWorldFromJ2000 * aDirJ2000);
                if (uFullSphere < 0.5 && wDir.y < -0.025) {
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                    gl_PointSize = 0.0;
                    vColor = aColor;
                    vAlpha = 0.0;
                    return;
                }
                float mEff = aMag;
                float hFade = 1.0;
                if (uFullSphere < 0.5) {
                    float sinAlt = max(0.02, wDir.y);
                    float airmass = min(12.0, 1.0 / (sinAlt + 0.0286 * (1.0 - sinAlt)));
                    mEff = aMag + 0.25 * (airmass - 1.0);
                    hFade = clamp((wDir.y + 0.02) / 0.10, 0.0, 1.0);
                }
                float brightness = clamp((uLimitMag + 0.45 - mEff) / 4.2, 0.0, 1.35);
                gl_Position = uVP * vec4(uEyePos + wDir * uRadius, 1.0);
                gl_PointSize = clamp((1.15 + max(0.0, 3.6 - mEff) * 0.92) * max(1.0, uDensity * 0.62), 1.2, 12.0);
                vColor = aColor;
                vAlpha = clamp(brightness * hFade, 0.0, 1.0);
            }
        """

        private const val STAR_FRAG = """
            precision mediump float;
            uniform float uVis;
            varying vec3 vColor;
            varying float vAlpha;
            void main() {
                vec2 p = gl_PointCoord - vec2(0.5);
                float r2 = dot(p, p);
                if (r2 > 0.25) discard;
                float core = exp(-r2 * 18.0);
                float a = core * vAlpha * uVis;
                if (a < 0.02) discard;
                gl_FragColor = vec4(vColor, a);
            }
        """

        private const val DISC_VERT = """
            uniform mat4 uVP;
            uniform vec3 uEyePos;
            uniform float uRadius;
            attribute vec3 aWorldDir;
            attribute float aSizePx;
            attribute vec4 aColor;
            varying vec4 vColor;
            void main() {
                gl_Position = uVP * vec4(uEyePos + normalize(aWorldDir) * uRadius, 1.0);
                gl_PointSize = aSizePx;
                vColor = aColor;
            }
        """

        private const val DISC_FRAG = """
            precision mediump float;
            varying vec4 vColor;
            void main() {
                vec2 p = gl_PointCoord - vec2(0.5);
                float d = length(p);
                if (d > 0.5) discard;
                float soft = smoothstep(0.5, 0.08, d);
                gl_FragColor = vec4(vColor.rgb, vColor.a * soft);
            }
        """
    }

    private var mwProg = 0
    private var starProg = 0
    private var discProg = 0
    private var mwTexId = 0
    private var mwIndexCount = 0
    private var mwVertBuf: FloatBuffer? = null
    private var mwIdxBuf: ShortBuffer? = null
    private var uploadedCatalog: SenviaSkyCatalog? = null
    private var starVertBuf: FloatBuffer? = null
    private var starCount = 0
    private val discScratch = FloatArray(16 * 8)
    private val discBuf: FloatBuffer = ByteBuffer.allocateDirect(discScratch.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val mat3 = FloatArray(9)
    private var ready = false

    fun initGl() {
        ready = false
        mwProg = linkProgram(MW_VERT, MW_FRAG)
        starProg = linkProgram(STAR_VERT, STAR_FRAG)
        discProg = linkProgram(DISC_VERT, DISC_FRAG)
        buildMilkyWaySphere()
        uploadedCatalog = null
        mwTexId = 0
        ready = (mwProg != 0 && starProg != 0 && discProg != 0 && mwVertBuf != null && mwIdxBuf != null)
    }

    private fun buildMilkyWaySphere() {
        val verts = FloatArray((MW_LAT_SEGS + 1) * (MW_LON_SEGS + 1) * 5)
        var vp = 0
        for (j in 0..MW_LAT_SEGS) {
            val v = j.toFloat() / MW_LAT_SEGS
            val dec = (0.5 - v) * PI
            val cd = cos(dec).toFloat()
            val sd = sin(dec).toFloat()
            for (i in 0..MW_LON_SEGS) {
                val u = i.toFloat() / MW_LON_SEGS
                val ra = (0.5 - u) * 2.0 * PI
                verts[vp++] = cd * cos(ra).toFloat()
                verts[vp++] = cd * sin(ra).toFloat()
                verts[vp++] = sd
                verts[vp++] = u
                verts[vp++] = v
            }
        }
        val idxCount = MW_LAT_SEGS * MW_LON_SEGS * 6
        val idxs = ShortArray(idxCount)
        var ip = 0
        val stride = MW_LON_SEGS + 1
        for (j in 0 until MW_LAT_SEGS) {
            for (i in 0 until MW_LON_SEGS) {
                val a = (j * stride + i).toShort()
                val b = (a + 1).toShort()
                val c = ((j + 1) * stride + i).toShort()
                val d = (c + 1).toShort()
                idxs[ip++] = a; idxs[ip++] = c; idxs[ip++] = b
                idxs[ip++] = b; idxs[ip++] = c; idxs[ip++] = d
            }
        }
        mwIndexCount = idxCount
        mwVertBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(verts); position(0)
        }
        mwIdxBuf = ByteBuffer.allocateDirect(idxs.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply {
            put(idxs); position(0)
        }
    }

    private fun ensureCatalogUploaded(catalog: SenviaSkyCatalog) {
        if (uploadedCatalog === catalog) return
        uploadedCatalog = catalog
        starCount = catalog.starCount
        if (starCount > 0) {
            val data = FloatArray(starCount * 7)
            var p = 0
            for (i in 0 until starCount) {
                data[p++] = catalog.starDir[i * 3]
                data[p++] = catalog.starDir[i * 3 + 1]
                data[p++] = catalog.starDir[i * 3 + 2]
                data[p++] = catalog.starMag[i]
                val c = catalog.starRgb[i]
                data[p++] = ((c ushr 16) and 0xFF) / 255f
                data[p++] = ((c ushr 8) and 0xFF) / 255f
                data[p++] = (c and 0xFF) / 255f
            }
            starVertBuf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(data); position(0)
            }
        } else {
            starVertBuf = null
        }

        val px = catalog.milkyWayArgb
        if (px != null && catalog.milkyWayW > 0 && catalog.milkyWayH > 0) {
            if (mwTexId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(mwTexId), 0)
                mwTexId = 0
            }
            val bmp = Bitmap.createBitmap(px, catalog.milkyWayW, catalog.milkyWayH, Bitmap.Config.ARGB_8888)
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            mwTexId = ids[0]
            if (mwTexId != 0) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mwTexId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            }
            bmp.recycle()
        }
    }

    /**
     * Renders the real-time Milky Way, Hipparcos stars, planets, Moon, and Sun at [radiusM].
     * Returns true if rendered using the real-time catalog.
     */
    fun draw(
        vpMatrix: FloatArray,
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        radiusM: Float,
        snap: SenviaSkyEphemeris.Snapshot,
        catalog: SenviaSkyCatalog?,
        overcast01: Float,
        clarity01: Float,
        density: Float,
        fullSphereVacuum: Boolean = false,
    ): Boolean {
        if (!ready || catalog == null || catalog.starCount == 0) return false
        ensureCatalogUploaded(catalog)

        // GLSL mat3 is column-major; Snapshot.worldFromJ2000 is row-major.
        val src = snap.worldFromJ2000
        mat3[0] = src[0].toFloat(); mat3[1] = src[3].toFloat(); mat3[2] = src[6].toFloat()
        mat3[3] = src[1].toFloat(); mat3[4] = src[4].toFloat(); mat3[5] = src[7].toFloat()
        mat3[6] = src[2].toFloat(); mat3[7] = src[5].toFloat(); mat3[8] = src[8].toFloat()

        val sunAlt = snap.sun.altDeg.toDouble()
        val moonAlt = snap.moon.altDeg.toDouble()
        val moonIll = snap.moonPhase.illuminated
        val ov = overcast01.toDouble().coerceIn(0.0, 1.0)
        val cl = clarity01.coerceIn(0f, 1f)
        val fullF = if (fullSphereVacuum) 1f else 0f
        val starVis = if (fullSphereVacuum) cl else (SenviaSkyEphemeris.starVisibility(sunAlt).toFloat() * cl * (1f - 0.92f * overcast01)).coerceIn(0f, 1f)
        val mwVis = if (fullSphereVacuum) (0.88f * cl).coerceIn(0f, 1f) else (SenviaSkyEphemeris.milkyWayVisibility(sunAlt, moonAlt, moonIll, ov).toFloat() * cl).coerceIn(0f, 1f)
        val limitMag = if (fullSphereVacuum) (6.2f - 1.5f * (1f - cl)) else (SenviaSkyEphemeris.limitingMagnitude(sunAlt, moonAlt, moonIll, ov).toFloat() - 1.2f * (1f - cl))

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)

        // 1. Milky Way sphere
        val vbMw = mwVertBuf
        val ibMw = mwIdxBuf
        if (mwVis > 0.015f && mwTexId != 0 && vbMw != null && ibMw != null) {
            GLES20.glUseProgram(mwProg)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(mwProg, "uVP"), 1, false, vpMatrix, 0)
            GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(mwProg, "uWorldFromJ2000"), 1, false, mat3, 0)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(mwProg, "uEyePos"), eyeX, eyeY, eyeZ)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(mwProg, "uRadius"), radiusM)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(mwProg, "uGain"), 2.35f * mwVis)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(mwProg, "uFullSphere"), fullF)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mwTexId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(mwProg, "uMwTex"), 0)

            val aDir = GLES20.glGetAttribLocation(mwProg, "aDirJ2000")
            val aUv = GLES20.glGetAttribLocation(mwProg, "aUv")
            GLES20.glEnableVertexAttribArray(aDir)
            GLES20.glEnableVertexAttribArray(aUv)
            vbMw.position(0)
            GLES20.glVertexAttribPointer(aDir, 3, GLES20.GL_FLOAT, false, 20, vbMw)
            vbMw.position(3)
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 20, vbMw)
            ibMw.position(0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, mwIndexCount, GLES20.GL_UNSIGNED_SHORT, ibMw)
            GLES20.glDisableVertexAttribArray(aDir)
            GLES20.glDisableVertexAttribArray(aUv)
        }

        // 2. Hipparcos stars
        val vbStar = starVertBuf
        if (starVis > 0.01f && starCount > 0 && vbStar != null) {
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
            GLES20.glUseProgram(starProg)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(starProg, "uVP"), 1, false, vpMatrix, 0)
            GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(starProg, "uWorldFromJ2000"), 1, false, mat3, 0)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(starProg, "uEyePos"), eyeX, eyeY, eyeZ)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(starProg, "uRadius"), radiusM - 1f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(starProg, "uLimitMag"), limitMag)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(starProg, "uDensity"), density)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(starProg, "uFullSphere"), fullF)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(starProg, "uVis"), starVis)

            val aDir = GLES20.glGetAttribLocation(starProg, "aDirJ2000")
            val aMag = GLES20.glGetAttribLocation(starProg, "aMag")
            val aCol = GLES20.glGetAttribLocation(starProg, "aColor")
            GLES20.glEnableVertexAttribArray(aDir)
            GLES20.glEnableVertexAttribArray(aMag)
            GLES20.glEnableVertexAttribArray(aCol)
            vbStar.position(0)
            GLES20.glVertexAttribPointer(aDir, 3, GLES20.GL_FLOAT, false, 28, vbStar)
            vbStar.position(3)
            GLES20.glVertexAttribPointer(aMag, 1, GLES20.GL_FLOAT, false, 28, vbStar)
            vbStar.position(4)
            GLES20.glVertexAttribPointer(aCol, 3, GLES20.GL_FLOAT, false, 28, vbStar)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, starCount)
            GLES20.glDisableVertexAttribArray(aDir)
            GLES20.glDisableVertexAttribArray(aMag)
            GLES20.glDisableVertexAttribArray(aCol)
        }

        // 3. Planets, Moon, and Sun discs/coronas
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        var dc = 0
        if (starVis > 0.01f) {
            for ((pl, b) in snap.planets) {
                if (b.magnitude > 5.2f || (!fullSphereVacuum && b.worldY < 0.01f) || dc >= 12) continue
                val hFade = if (fullSphereVacuum) 1f else (b.worldY / 0.12f).coerceIn(0f, 1f)
                val sz = (4.0f + (2.2f - b.magnitude).coerceIn(-1.5f, 6.5f) * 1.4f) * max(1f, density * 0.65f)
                dc = putDisc(dc, b.worldX, b.worldY, b.worldZ, sz, Color.red(pl.rgb) / 255f, Color.green(pl.rgb) / 255f, Color.blue(pl.rgb) / 255f, (starVis * hFade).coerceIn(0f, 1f))
            }
        }
        val mo = snap.moon
        if ((fullSphereVacuum || mo.altDeg >= -1.5f) && dc < 14) {
            val mFade = if (fullSphereVacuum) cl else ((mo.worldY + 0.02f) / 0.10f).coerceIn(0f, 1f) * (1f - 0.78f * overcast01)
            val mSz = (22f + 16f * moonIll.toFloat()) * max(1f, density * 0.55f)
            dc = putDisc(dc, mo.worldX, mo.worldY, mo.worldZ, mSz * 1.85f, 0.78f, 0.84f, 0.98f, 0.28f * mFade * (0.25f + 0.75f * moonIll.toFloat()))
            dc = putDisc(dc, mo.worldX, mo.worldY, mo.worldZ, mSz * 0.78f, 0.93f, 0.92f, 0.88f, 0.95f * mFade)
        }
        val su = snap.sun
        if ((fullSphereVacuum || su.altDeg >= -1.2f) && dc < 14) {
            val warm = if (fullSphereVacuum) 0f else (1f - (su.altDeg / 14f).coerceIn(0f, 1f))
            val sFade = if (fullSphereVacuum) cl else ((su.altDeg + 1.2f) / 2.0f).coerceIn(0f, 1f) * (1f - 0.75f * overcast01).coerceIn(0.10f, 1f)
            val sSz = 38f * max(1f, density * 0.55f)
            dc = putDisc(dc, su.worldX, su.worldY, su.worldZ, sSz * 2.1f, 1f, 0.95f - 0.36f * warm, 0.78f - 0.50f * warm, 0.42f * sFade)
            dc = putDisc(dc, su.worldX, su.worldY, su.worldZ, sSz * 0.85f, 1f, 0.99f - 0.24f * warm, 0.92f - 0.45f * warm, 0.98f * sFade)
        }
        if (dc > 0) {
            GLES20.glUseProgram(discProg)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(discProg, "uVP"), 1, false, vpMatrix, 0)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(discProg, "uEyePos"), eyeX, eyeY, eyeZ)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(discProg, "uRadius"), radiusM - 2f)
            discBuf.position(0)
            discBuf.put(discScratch, 0, dc * 8)
            val aDir = GLES20.glGetAttribLocation(discProg, "aWorldDir")
            val aSz = GLES20.glGetAttribLocation(discProg, "aSizePx")
            val aCol = GLES20.glGetAttribLocation(discProg, "aColor")
            GLES20.glEnableVertexAttribArray(aDir)
            GLES20.glEnableVertexAttribArray(aSz)
            GLES20.glEnableVertexAttribArray(aCol)
            discBuf.position(0)
            GLES20.glVertexAttribPointer(aDir, 3, GLES20.GL_FLOAT, false, 32, discBuf)
            discBuf.position(3)
            GLES20.glVertexAttribPointer(aSz, 1, GLES20.GL_FLOAT, false, 32, discBuf)
            discBuf.position(4)
            GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, 32, discBuf)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, dc)
            GLES20.glDisableVertexAttribArray(aDir)
            GLES20.glDisableVertexAttribArray(aSz)
            GLES20.glDisableVertexAttribArray(aCol)
        }

        GLES20.glDepthMask(true)
        return true
    }

    private fun putDisc(idx: Int, x: Float, y: Float, z: Float, sizePx: Float, r: Float, g: Float, b: Float, a: Float): Int {
        val o = idx * 8
        discScratch[o] = x; discScratch[o + 1] = y; discScratch[o + 2] = z
        discScratch[o + 3] = sizePx
        discScratch[o + 4] = r; discScratch[o + 5] = g; discScratch[o + 6] = b; discScratch[o + 7] = a
        return idx + 1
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

    private fun linkProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        if (vs == 0 || fs == 0) return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, ok, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (ok[0] == 0) {
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }
}

/**
 * Computes an orthonormal 2-DOF ISS-style solar-tracking wing basis from the live 3D Sun direction:
 *   - Truss spine axis `T = (0, 1, 0)` (Integrated Truss runs along world Y in both GL & SW space scenes).
 *   - Alpha-SARJ mast axis `M = normalize(T x S)` in the X-Z plane (`my = 0`).
 *   - Beta-BGA blanket chord `C = normalize(S x M)`, so `M x C = S` (panel normal faces the Sun).
 * Writes `M` into `out9[0..2]`, `C` into `out9[3..5]`, and normalized `S` into `out9[6..8]`.
 */
fun computeSunTrackingSolarWingBasis(sunX: Float, sunY: Float, sunZ: Float, out9: FloatArray) {
    if (out9.size < 9) return
    val sLen = kotlin.math.sqrt(sunX * sunX + sunY * sunY + sunZ * sunZ)
    val sx: Float
    val sy: Float
    val sz: Float
    if (sLen > 1e-4f) {
        sx = sunX / sLen; sy = sunY / sLen; sz = sunZ / sLen
    } else {
        sx = 0.58f; sy = 0.42f; sz = 0.697f
    }
    // Alpha-SARJ rotates mast around Y truss axis so M = normalize(T x S) = normalize((sz, 0, -sx))
    val mLen = kotlin.math.hypot(sz, sx)
    val mx: Float
    val my = 0f
    val mz: Float
    if (mLen > 1e-3f) {
        mx = sz / mLen
        mz = -sx / mLen
    } else {
        // Sun nearly parallel to truss Y axis -> keep mast along +X so wings stay perpendicular to truss
        mx = 1f
        mz = 0f
    }
    // Beta-BGA chord C = normalize(S x M); since S . M == 0, M x C == S
    var cx = sy * mz - sz * my
    var cy = sz * mx - sx * mz
    var cz = sx * my - sy * mx
    val cLen = kotlin.math.sqrt(cx * cx + cy * cy + cz * cz)
    if (cLen > 1e-4f) {
        cx /= cLen; cy /= cLen; cz /= cLen
    } else {
        cx = 0f; cy = 0f; cz = 1f
    }
    out9[0] = mx; out9[1] = my; out9[2] = mz
    out9[3] = cx; out9[4] = cy; out9[5] = cz
    out9[6] = sx; out9[7] = sy; out9[8] = sz
}

