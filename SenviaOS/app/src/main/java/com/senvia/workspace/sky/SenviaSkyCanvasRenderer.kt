package com.senvia.workspace.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pinhole camera basis in the Grove world frame (+X East, +Y Up, +Z South) used to project sky directions.
 * `project`: sx = cx + (v.right / v.fwd) * focal ; sy = cy - (v.up / v.fwd) * focal  (same model as ThirdPersonCameraRig).
 */
class SkyCameraBasis {
    var fwdX = 0f; var fwdY = 0f; var fwdZ = -1f
    var rightX = 1f; var rightY = 0f; var rightZ = 0f
    var upX = 0f; var upY = 1f; var upZ = 0f
    var focalPx = 600f
    var cx = 0f
    var cy = 0f

    fun set(
        fx: Float, fy: Float, fz: Float, rx: Float, ry: Float, rz: Float, ux: Float, uy: Float, uz: Float,
        focal: Float, centerX: Float, centerY: Float,
    ) {
        fwdX = fx; fwdY = fy; fwdZ = fz
        rightX = rx; rightY = ry; rightZ = rz
        upX = ux; upY = uy; upZ = uz
        focalPx = focal; cx = centerX; cy = centerY
    }

    /** Free-orbit style camera from yaw/pitch (same axes as GroveSimulationView's FREE_ORBIT projection). */
    fun setFromOrbit(yawRad: Float, pitchRad: Float, focal: Float, centerX: Float, centerY: Float) {
        val sy = sin(yawRad); val cyw = cos(yawRad)
        val sp = sin(pitchRad); val cp = cos(pitchRad)
        set(
            sy * cp, sp, cyw * cp,
            -cyw, 0f, sy,
            -sy * sp, cp, -cyw * sp,
            focal, centerX, centerY,
        )
    }

    /** Projects a world direction; returns false when it is behind the camera. out = [sx, sy, depthDot]. */
    fun project(x: Float, y: Float, z: Float, out: FloatArray): Boolean {
        val depth = x * fwdX + y * fwdY + z * fwdZ
        if (depth <= 0.02f) return false
        val r = x * rightX + y * rightY + z * rightZ
        val u = x * upX + y * upY + z * upZ
        out[0] = cx + (r / depth) * focalPx
        out[1] = cy - (u / depth) * focalPx
        out[2] = depth
        return true
    }
}

class SkyDrawParams {
    /** 0 = clear, 1 = fully overcast (hides stars/Milky Way, dims sun and moon). */
    var overcast01: Float = 0f
    /** Extra multiplicative visibility for stars (e.g. thick ground mist). */
    var clarity01: Float = 1f
    var cleanView: Boolean = false
    var showConstellations: Boolean = false
    var showLabels: Boolean = false
    var simTimeSec: Float = 0f
    var density: Float = 2.5f
    /** Angular size exaggeration of the Sun and Moon (true size is only ~0.5 deg, a few pixels on a phone). */
    var sunMoonScale: Float = 3.2f
    /** When >= 0, overrides the real lunar illumination (0 new .. 1 full) and waxing flag (preset moon phase buttons). */
    var moonPhaseOverride01: Float = -1f
    /** True in orbital space: disable horizon culling, atmospheric extinction, airmass, and solar horizon reddening. */
    var fullSphereVacuum: Boolean = false
}

/**
 * Real-time software (Canvas) renderer for the night/day celestial sphere:
 * Milky Way, 5,044 catalogue stars, constellation figures, planets, Moon (true phase and orientation) and Sun,
 * all placed from [SenviaSkyEphemeris] for the observer's location and time, and projected through the same pinhole
 * camera as the Grove terrain so that it stays locked to the world when the camera turns, pitches or zooms.
 */
class SenviaSkyCanvasRenderer {
    private val tmp = FloatArray(3)
    private val m = FloatArray(9)
    private val mt = FloatArray(9)

    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint().apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; isAntiAlias = true }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 190, 210, 255) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val moonPath = Path()

    private var mwBmp: Bitmap? = null
    private var mwPx = IntArray(0)
    private var mwW = 0
    private var mwH = 0
    private var mwAny = false
    private var mwDst = android.graphics.RectF()
    private var mwCacheValid = false
    private var mwLastFx = 0f; private var mwLastFy = 0f; private var mwLastFz = 0f
    private var mwLastUx = 0f; private var mwLastUy = 0f; private var mwLastUz = 0f
    private var mwLastFocal = 0f; private var mwLastW = 0f; private var mwLastH = 0f
    private var mwLastVisBucket = -1
    private var mwLastM0 = 0f; private var mwLastM1 = 0f; private var mwLastM3 = 0f; private var mwLastM4 = 0f; private var mwLastM6 = 0f; private var mwLastM7 = 0f

    var diag: Boolean = false
    private var lastDiagNs = 0L

    private val dotBins = Array(6) { FloatArray(0) }
    private val dotCounts = IntArray(6)

    fun draw(
        canvas: Canvas,
        w: Float,
        h: Float,
        cam: SkyCameraBasis,
        snap: SenviaSkyEphemeris.Snapshot,
        catalog: SenviaSkyCatalog,
        p: SkyDrawParams,
    ) {
        val sunAlt = snap.sun.altDeg.toDouble()
        val moonAlt = snap.moon.altDeg.toDouble()
        val moonIll = if (p.moonPhaseOverride01 >= 0f) p.moonPhaseOverride01.toDouble() else snap.moonPhase.illuminated
        val overcast = p.overcast01.toDouble()
        val clarity = p.clarity01.coerceIn(0f, 1f)

        val full = p.fullSphereVacuum
        val night = if (full) 1f else SenviaSkyEphemeris.nightFactor(sunAlt).toFloat()
        val starVis = if (full) clarity else (SenviaSkyEphemeris.starVisibility(sunAlt).toFloat() * clarity * (1f - 0.92f * p.overcast01)).coerceIn(0f, 1f)
        val mwVis = if (full) (0.88f * clarity).coerceIn(0f, 1f) else (SenviaSkyEphemeris.milkyWayVisibility(sunAlt, moonAlt, moonIll, overcast).toFloat() * clarity).coerceIn(0f, 1f)
        val limitMag = if (full) (6.2f - 1.5f * (1f - clarity)) else (SenviaSkyEphemeris.limitingMagnitude(sunAlt, moonAlt, moonIll, overcast).toFloat() - 1.2f * (1f - clarity))

        // world <- J2000 matrix as floats, and its transpose
        for (i in 0 until 9) { m[i] = snap.worldFromJ2000[i].toFloat() }
        mt[0] = m[0]; mt[1] = m[3]; mt[2] = m[6]
        mt[3] = m[1]; mt[4] = m[4]; mt[5] = m[7]
        mt[6] = m[2]; mt[7] = m[5]; mt[8] = m[8]

        if (diag) {
            val now = System.nanoTime()
            if (now - lastDiagNs > 3_000_000_000L) {
                lastDiagNs = now
                android.util.Log.i(
                    "SenviaSky",
                    "sunAlt=%.1f moonAlt=%.1f moonIll=%.2f nightF=%.2f starVis=%.2f mwVis=%.2f limitMag=%.1f overcast=%.2f cam fwd=(%.2f,%.2f,%.2f) focal=%.0f cy=%.0f wh=%.0fx%.0f cat=%d mw=%s epoch=%d"
                        .format(sunAlt, moonAlt, moonIll, night, starVis, mwVis, limitMag, p.overcast01, cam.fwdX, cam.fwdY, cam.fwdZ, cam.focalPx, cam.cy, w, h, catalog.starCount, catalog.milkyWayArgb != null, snap.jd.toLong()),
                )
            }
        }
        if (mwVis > 0.015f && catalog.milkyWayArgb != null) drawMilkyWay(canvas, w, h, cam, catalog, mwVis, full)
        if (starVis > 0.01f) {
            if (p.showConstellations && !p.cleanView) drawConstellations(canvas, cam, catalog, starVis, p)
            drawStars(canvas, w, h, cam, catalog, starVis, limitMag, p)
            drawPlanets(canvas, w, h, cam, snap, starVis, p)
            if (p.showLabels && !p.cleanView) drawStarLabels(canvas, w, h, cam, catalog, starVis, p)
        }
        drawMoon(canvas, w, h, cam, snap, moonIll, p)
        drawSun(canvas, w, h, cam, snap, p)
        @Suppress("UNUSED_VARIABLE") val unused = night
    }

    // ------------------------------------------------------------------------------------------------
    // Milky Way (low-resolution per-pixel inverse projection of the all-sky map, upscaled with filtering)
    // ------------------------------------------------------------------------------------------------

    private fun drawMilkyWay(canvas: Canvas, w: Float, h: Float, cam: SkyCameraBasis, catalog: SenviaSkyCatalog, vis: Float, fullSphere: Boolean) {
        val lw = 150
        val lh = max(40, (lw * h / w).toInt().coerceAtMost(420))
        val visBucket = (vis * 40f).toInt() + (if (fullSphere) 1000 else 0)
        val cacheHit = mwCacheValid && mwBmp != null && mwW == lw && mwH == lh &&
            mwLastW == w && mwLastH == h && mwLastVisBucket == visBucket &&
            abs(cam.fwdX - mwLastFx) < 0.0025f && abs(cam.fwdY - mwLastFy) < 0.0025f && abs(cam.fwdZ - mwLastFz) < 0.0025f &&
            abs(cam.upX - mwLastUx) < 0.0025f && abs(cam.upY - mwLastUy) < 0.0025f && abs(cam.upZ - mwLastUz) < 0.0025f &&
            abs(cam.focalPx - mwLastFocal) < 1.5f &&
            abs(m[0] - mwLastM0) < 0.0025f && abs(m[1] - mwLastM1) < 0.0025f &&
            abs(m[3] - mwLastM3) < 0.0025f && abs(m[4] - mwLastM4) < 0.0025f &&
            abs(m[6] - mwLastM6) < 0.0025f && abs(m[7] - mwLastM7) < 0.0025f
        if (cacheHit) {
            if (mwAny) {
                val bmp = mwBmp ?: return
                mwDst.set(0f, 0f, w, h)
                canvas.drawBitmap(bmp, null, mwDst, bmpPaint)
            }
            return
        }
        if (mwBmp == null || mwW != lw || mwH != lh) {
            mwBmp?.recycle()
            mwBmp = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            mwPx = IntArray(lw * lh)
            mwW = lw; mwH = lh
        }
        val px = mwPx
        val gain = 2.35f * vis
        val invF = 1f / cam.focalPx
        var any = false
        for (j in 0 until lh) {
            val sy = (j + 0.5f) * h / lh
            val ny = (cam.cy - sy) * invF
            val rowBase = j * lw
            for (i in 0 until lw) {
                val sx = (i + 0.5f) * w / lw
                val nx = (sx - cam.cx) * invF
                var dx = cam.fwdX + nx * cam.rightX + ny * cam.upX
                var dy = cam.fwdY + nx * cam.rightY + ny * cam.upY
                var dz = cam.fwdZ + nx * cam.rightZ + ny * cam.upZ
                val inv = 1f / sqrt(dx * dx + dy * dy + dz * dz)
                dx *= inv; dy *= inv; dz *= inv
                if (!fullSphere && dy < -0.02f) { px[rowBase + i] = 0; continue }
                // J2000 equatorial direction = M^T * world
                val ex = mt[0] * dx + mt[1] * dy + mt[2] * dz
                val ey = mt[3] * dx + mt[4] * dy + mt[5] * dz
                val ez = mt[6] * dx + mt[7] * dy + mt[8] * dz
                val c = catalog.sampleMilkyWay(ex, ey, ez)
                var rf = ((c shr 16) and 255) / 255f
                var gf = ((c shr 8) and 255) / 255f
                var bf = (c and 255) / 255f

                // Subtle Large & Small Magellanic Clouds (J2000 unit vectors) for Southern Hemisphere skies
                val lmcDot = ex * 0.05477f + ey * 0.34159f + ez * -0.93825f
                if (lmcDot > 0.96f) {
                    val d2 = 2f * (1f - lmcDot)
                    val wLmc = exp(-d2 / 0.0072f) * 0.28f
                    rf += wLmc * 0.80f; gf += wLmc * 0.88f; bf += wLmc * 1.12f
                }
                val smcDot = ex * 0.28794f + ey * 0.06732f + ez * -0.95528f
                if (smcDot > 0.98f) {
                    val d2 = 2f * (1f - smcDot)
                    val wSmc = exp(-d2 / 0.0023f) * 0.22f
                    rf += wSmc * 0.78f; gf += wSmc * 0.86f; bf += wSmc * 1.10f
                }

                // Smooth Hermite horizon extinction (disabled in 4π orbital vacuum)
                val ext = if (fullSphere) {
                    1f
                } else {
                    val hT = ((dy + 0.01f) / 0.26f).coerceIn(0f, 1f)
                    hT * hT * (3f - 2f * hT)
                }
                val lum = (rf * 0.30f + gf * 0.55f + bf * 0.15f).coerceIn(0f, 1f)
                val a = (lum.pow(0.92f) * gain * ext * 255f).coerceIn(0f, 210f)
                if (a < 0.8f) { px[rowBase + i] = 0; continue }
                // Preserve natural galactic chromaticity (no posterizing 1/mx normalization!)
                val tr = (rf.coerceIn(0f, 1f).pow(0.80f) * 1.45f * 255f).toInt().coerceIn(0, 255)
                val tg = (gf.coerceIn(0f, 1f).pow(0.80f) * 1.45f * 255f).toInt().coerceIn(0, 255)
                val tb = (bf.coerceIn(0f, 1f).pow(0.80f) * 1.45f * 255f).toInt().coerceIn(0, 255)
                px[rowBase + i] = (a.toInt() shl 24) or (tr shl 16) or (tg shl 8) or tb
                any = true
            }
        }
        mwCacheValid = true
        mwAny = any
        mwLastFx = cam.fwdX; mwLastFy = cam.fwdY; mwLastFz = cam.fwdZ
        mwLastUx = cam.upX; mwLastUy = cam.upY; mwLastUz = cam.upZ
        mwLastFocal = cam.focalPx; mwLastW = w; mwLastH = h
        mwLastVisBucket = visBucket
        mwLastM0 = m[0]; mwLastM1 = m[1]; mwLastM3 = m[3]; mwLastM4 = m[4]; mwLastM6 = m[6]; mwLastM7 = m[7]
        if (!any) return
        val bmp = mwBmp ?: return
        bmp.setPixels(px, 0, lw, 0, 0, lw, lh)
        mwDst.set(0f, 0f, w, h)
        canvas.drawBitmap(bmp, null, mwDst, bmpPaint)
    }

    // ------------------------------------------------------------------------------------------------
    // Stars
    // ------------------------------------------------------------------------------------------------

    private fun drawStars(canvas: Canvas, w: Float, h: Float, cam: SkyCameraBasis, catalog: SenviaSkyCatalog, vis: Float, limitMag: Float, p: SkyDrawParams) {
        val d = p.density
        val n = catalog.starCount
        val dir = catalog.starDir
        val mag = catalog.starMag
        val rgb = catalog.starRgb
        val t = p.simTimeSec
        for (b in dotBins.indices) {
            if (dotBins[b].size < 2 * 1400) dotBins[b] = FloatArray(2 * 1400)
            dotCounts[b] = 0
        }
        val margin = 12f * d
        for (i in 0 until n) {
            val mg = mag[i]
            if (mg > limitMag + 0.4f) continue // stars are sorted brightest first, but keep scanning (cheap)
            val sx0 = dir[i * 3]; val sy0 = dir[i * 3 + 1]; val sz0 = dir[i * 3 + 2]
            val wy = m[3] * sx0 + m[4] * sy0 + m[5] * sz0
            if (!p.fullSphereVacuum && wy < -0.03f) continue
            val wx = m[0] * sx0 + m[1] * sy0 + m[2] * sz0
            val wz = m[6] * sx0 + m[7] * sy0 + m[8] * sz0
            val depth = wx * cam.fwdX + wy * cam.fwdY + wz * cam.fwdZ
            if (depth <= 0.02f) continue
            val sx = cam.cx + ((wx * cam.rightX + wy * cam.rightY + wz * cam.rightZ) / depth) * cam.focalPx
            if (sx < -margin || sx > w + margin) continue
            val sy = cam.cy - ((wx * cam.upX + wy * cam.upY + wz * cam.upZ) / depth) * cam.focalPx
            if (sy < -margin || sy > h + margin) continue

            // Atmospheric extinction (0.25 mag per airmass) and horizon fade (bypassed in orbital vacuum)
            val meff: Float
            val horizonFade: Float
            val scint: Float
            if (p.fullSphereVacuum) {
                meff = mg
                horizonFade = 1f
                scint = 0.02f
            } else {
                val sinAlt = wy.coerceAtLeast(0.02f)
                val airmass = (1f / (sinAlt + 0.0286f * (1f - sinAlt))).coerceAtMost(12f)
                meff = mg + 0.25f * (airmass - 1f)
                horizonFade = ((wy + 0.02f) / 0.14f).coerceIn(0f, 1f)
                scint = 0.07f + 0.20f / (sinAlt + 0.25f)
            }
            if (meff > limitMag) continue
            val tw = 1f + scint * sin(t * (5.5f + (i % 7) * 0.9f) + i * 1.7f) * 0.5f
            val bright = ((limitMag - meff) / 4.6f).coerceIn(0f, 1.3f)
            val a = ((0.30f + 0.70f * bright.coerceAtMost(1f)) * vis * horizonFade * tw).coerceIn(0f, 1f)
            if (a < 0.04f) continue

            if (mg < 3.1f) {
                // bright star: coloured core + soft halo
                val rad = d * (0.95f + (3.1f - mg) * 0.55f) * (0.92f + 0.12f * tw)
                val col = rgb[i]
                val cr = (col shr 16) and 255; val cg = (col shr 8) and 255; val cb = col and 255
                starPaint.shader = null
                starPaint.color = Color.argb((a * 46f).toInt(), cr, cg, cb)
                canvas.drawCircle(sx, sy, rad * 3.2f, starPaint)
                starPaint.color = Color.argb((a * 90f).toInt(), cr, cg, cb)
                canvas.drawCircle(sx, sy, rad * 1.7f, starPaint)
                starPaint.color = Color.argb((a * 255f).toInt().coerceIn(0, 255), min(255, cr + 40), min(255, cg + 40), min(255, cb + 40))
                canvas.drawCircle(sx, sy, rad, starPaint)
            } else {
                // faint star: binned dot (size by brightness bin)
                val bin = (bright * 5.0f).toInt().coerceIn(0, 5)
                val arr = dotBins[bin]
                val c = dotCounts[bin]
                if (c * 2 + 1 < arr.size) {
                    arr[c * 2] = sx; arr[c * 2 + 1] = sy
                    dotCounts[bin] = c + 1
                }
            }
        }
        for (bin in 0..5) {
            val c = dotCounts[bin]
            if (c == 0) continue
            val br = (bin + 1) / 6f
            dotPaint.strokeWidth = d * (0.85f + 0.14f * bin)
            val v = (150 + 105 * br).toInt().coerceIn(0, 255)
            dotPaint.color = Color.argb(((70f + 160f * br) * vis).toInt().coerceIn(0, 255), v, v, min(255, v + 10))
            canvas.drawPoints(dotBins[bin], 0, c * 2, dotPaint)
        }
    }

    private fun drawConstellations(canvas: Canvas, cam: SkyCameraBasis, catalog: SenviaSkyCatalog, vis: Float, p: SkyDrawParams) {
        val n = catalog.lineCount
        val ld = catalog.lineDir
        linePaint.strokeWidth = max(1f, p.density * 0.55f)
        linePaint.color = Color.argb((52f * vis).toInt().coerceIn(0, 255), 130, 170, 255)
        val o0 = FloatArray(3)
        val o1 = FloatArray(3)
        val pts = FloatArray(4)
        for (i in 0 until n) {
            val b = i * 6
            val ax = m[0] * ld[b] + m[1] * ld[b + 1] + m[2] * ld[b + 2]
            val ay = m[3] * ld[b] + m[4] * ld[b + 1] + m[5] * ld[b + 2]
            val az = m[6] * ld[b] + m[7] * ld[b + 1] + m[8] * ld[b + 2]
            val bx = m[0] * ld[b + 3] + m[1] * ld[b + 4] + m[2] * ld[b + 5]
            val by = m[3] * ld[b + 3] + m[4] * ld[b + 4] + m[5] * ld[b + 5]
            val bz = m[6] * ld[b + 3] + m[7] * ld[b + 4] + m[8] * ld[b + 5]
            if (!p.fullSphereVacuum && ay < 0f && by < 0f) continue
            if (!cam.project(ax, ay, az, o0) || !cam.project(bx, by, bz, o1)) continue
            pts[0] = o0[0]; pts[1] = o0[1]; pts[2] = o1[0]; pts[3] = o1[1]
            canvas.drawLines(pts, linePaint)
        }
    }

    private fun drawStarLabels(canvas: Canvas, w: Float, h: Float, cam: SkyCameraBasis, catalog: SenviaSkyCatalog, vis: Float, p: SkyDrawParams) {
        textPaint.textSize = 9.5f * p.density
        textPaint.alpha = (130f * vis).toInt().coerceIn(0, 255)
        for (s in catalog.namedStars) {
            if (s.mag > 1.9f) continue
            val wx = m[0] * s.x + m[1] * s.y + m[2] * s.z
            val wy = m[3] * s.x + m[4] * s.y + m[5] * s.z
            val wz = m[6] * s.x + m[7] * s.y + m[8] * s.z
            if (!p.fullSphereVacuum && wy < 0.04f) continue
            if (!cam.project(wx, wy, wz, tmp)) continue
            if (tmp[0] < 0 || tmp[0] > w || tmp[1] < 0 || tmp[1] > h) continue
            canvas.drawText(s.name, tmp[0] + 6f * p.density, tmp[1] - 4f * p.density, textPaint)
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Planets
    // ------------------------------------------------------------------------------------------------

    private fun drawPlanets(canvas: Canvas, w: Float, h: Float, cam: SkyCameraBasis, snap: SenviaSkyEphemeris.Snapshot, vis: Float, p: SkyDrawParams) {
        val d = p.density
        for ((pl, b) in snap.planets) {
            if (b.magnitude > 5.2f) continue
            if (!p.fullSphereVacuum && b.worldY < 0.01f) continue
            if (!cam.project(b.worldX, b.worldY, b.worldZ, tmp)) continue
            if (tmp[0] < -20f || tmp[0] > w + 20f || tmp[1] < -20f || tmp[1] > h + 20f) continue
            val horizonFade = if (p.fullSphereVacuum) 1f else ((b.worldY + 0.0f) / 0.12f).coerceIn(0f, 1f)
            val a = (vis * horizonFade).coerceIn(0f, 1f)
            val rad = d * (1.1f + (2.2f - b.magnitude).coerceIn(-1.5f, 6.5f) * 0.42f)
            val col = pl.rgb
            val cr = Color.red(col); val cg = Color.green(col); val cb = Color.blue(col)
            starPaint.shader = null
            starPaint.color = Color.argb((a * 48f).toInt(), cr, cg, cb)
            canvas.drawCircle(tmp[0], tmp[1], rad * 3.4f, starPaint)
            starPaint.color = Color.argb((a * 110f).toInt(), cr, cg, cb)
            canvas.drawCircle(tmp[0], tmp[1], rad * 1.8f, starPaint)
            starPaint.color = Color.argb((a * 255f).toInt().coerceIn(0, 255), min(255, cr + 20), min(255, cg + 20), min(255, cb + 20))
            canvas.drawCircle(tmp[0], tmp[1], rad, starPaint)
            if (p.showLabels && !p.cleanView) {
                textPaint.textSize = 9.5f * d
                textPaint.alpha = (150f * a).toInt().coerceIn(0, 255)
                canvas.drawText(pl.label, tmp[0] + rad * 2f + 3f * d, tmp[1] + 3f * d, textPaint)
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Moon
    // ------------------------------------------------------------------------------------------------

    private fun drawMoon(canvas: Canvas, w: Float, h: Float, cam: SkyCameraBasis, snap: SenviaSkyEphemeris.Snapshot, illumIn: Double, p: SkyDrawParams) {
        val mo = snap.moon
        if (!p.fullSphereVacuum && mo.altDeg < -1.5f) return
        if (!cam.project(mo.worldX, mo.worldY, mo.worldZ, tmp)) return
        val mx = tmp[0]; val my = tmp[1]
        val d = p.density
        // true angular radius 0.2725 deg * (60.27 / distance in Earth radii); exaggerated for legibility on phones
        val angRadRad = Math.toRadians(0.2725 * 60.27 / snap.moonDistanceEarthRadii).toFloat() * p.sunMoonScale
        val r = max(6f * d, cam.focalPx * tan(angRadRad))
        if (mx < -r * 4 || mx > w + r * 4 || my < -r * 4 || my > h + r * 4) return
        val illum = illumIn.toFloat().coerceIn(0f, 1f)
        val horizonFade = if (p.fullSphereVacuum) 1f else ((mo.worldY + 0.02f) / 0.10f).coerceIn(0f, 1f)
        val clearA = (1f - 0.80f * p.overcast01) * horizonFade
        if (clearA < 0.02f) return
        val sunAlt = snap.sun.altDeg
        val daySuppress = if (p.fullSphereVacuum) 1f else (1f - ((sunAlt + 2f) / 22f).coerceIn(0f, 1f) * 0.62f) // fainter in full daylight

        // Direction of the bright limb on screen: tangent from the Moon toward the Sun
        val sx = snap.sun.worldX; val sy = snap.sun.worldY; val sz = snap.sun.worldZ
        val dot = sx * mo.worldX + sy * mo.worldY + sz * mo.worldZ
        val tx = sx - dot * mo.worldX; val ty = sy - dot * mo.worldY; val tz = sz - dot * mo.worldZ
        val tr = tx * cam.rightX + ty * cam.rightY + tz * cam.rightZ
        val tu = tx * cam.upX + ty * cam.upY + tz * cam.upZ
        var limbAngle = atan2(-tu, tr) // screen coords: +x right, +y down
        if (tr * tr + tu * tu < 1e-8f) limbAngle = 0f
        // Orientation of the lunar disc features: celestial north tangent at the Moon
        val pdot = snap.poleWorldX * mo.worldX + snap.poleWorldY * mo.worldY + snap.poleWorldZ * mo.worldZ
        val nx = snap.poleWorldX - pdot * mo.worldX; val ny = snap.poleWorldY - pdot * mo.worldY; val nz = snap.poleWorldZ - pdot * mo.worldZ
        val nr = nx * cam.rightX + ny * cam.rightY + nz * cam.rightZ
        val nu = nx * cam.upX + ny * cam.upY + nz * cam.upZ
        val northAngle = atan2(-nu, nr) // direction (screen) of celestial north from the Moon

        // atmospheric glow (stronger with brighter phase)
        val glowR = r * (4.2f + 5.0f * illum)
        glowPaint.shader = RadialGradient(
            mx, my, glowR,
            Color.argb((70f * illum * clearA * daySuppress).toInt().coerceIn(0, 255), 200, 215, 255),
            Color.argb(0, 200, 215, 255), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(mx, my, glowR, glowPaint)
        glowPaint.shader = null

        canvas.save()
        canvas.translate(mx, my)
        // 1) dark side (earthshine) disc
        starPaint.shader = null
        starPaint.color = Color.argb((46f * clearA).toInt(), 110, 124, 150)
        canvas.drawCircle(0f, 0f, r, starPaint)
        // 2) lit part: build the phase shape in a frame where the Sun lies on +x
        canvas.save()
        canvas.rotate(Math.toDegrees(limbAngle.toDouble()).toFloat())
        val c = (2f * illum - 1f) // cos of phase angle: +1 full .. -1 new
        moonPath.reset()
        val steps = 40
        // limb on the sunward (+x) side
        for (k in 0..steps) {
            val a = (-Math.PI / 2.0 + Math.PI * k / steps).toFloat() // -90 .. +90 deg
            val px = r * cos(a); val py = r * sin(a)
            if (k == 0) moonPath.moveTo(px, py) else moonPath.lineTo(px, py)
        }
        // terminator back from +90 to -90 : x = -c * sqrt(r^2 - y^2)
        for (k in 0..steps) {
            val a = (Math.PI / 2.0 - Math.PI * k / steps).toFloat()
            val py = r * sin(a)
            val px = -c * r * cos(a)
            moonPath.lineTo(px, py)
        }
        moonPath.close()
        val litA = (255f * clearA * (0.55f + 0.45f * daySuppress)).toInt().coerceIn(0, 255)
        starPaint.color = Color.argb(litA, 238, 236, 226)
        canvas.drawPath(moonPath, starPaint)
        canvas.restore()

        // 3) subtle maria on top of the lit area (drawn in disc-fixed orientation, clipped by the lit path)
        canvas.save()
        canvas.rotate(Math.toDegrees(limbAngle.toDouble()).toFloat())
        canvas.clipPath(moonPath)
        canvas.rotate(Math.toDegrees((northAngle - limbAngle).toDouble()).toFloat() + 90f)
        val mariaA = (70f * clearA).toInt().coerceIn(0, 255)
        starPaint.color = Color.argb(mariaA, 120, 128, 140)
        // Approximate near-side maria (positions as fractions of the radius, lunar-north up, east right as seen from Earth)
        canvas.drawOval(-0.42f * r, -0.55f * r, -0.10f * r, -0.10f * r, starPaint) // Mare Imbrium / Serenitatis zone
        canvas.drawOval(-0.05f * r, -0.40f * r, 0.30f * r, -0.05f * r, starPaint)  // Serenitatis / Tranquillitatis
        canvas.drawOval(0.10f * r, -0.08f * r, 0.52f * r, 0.28f * r, starPaint)    // Tranquillitatis / Fecunditatis
        canvas.drawOval(-0.62f * r, -0.10f * r, -0.20f * r, 0.32f * r, starPaint)  // Oceanus Procellarum
        canvas.drawOval(-0.30f * r, 0.30f * r, 0.05f * r, 0.58f * r, starPaint)    // Nubium / Humorum
        canvas.restore()

        // 4) crisp limb
        linePaint.color = Color.argb((60f * clearA).toInt(), 230, 235, 245)
        linePaint.strokeWidth = max(1f, 0.6f * d)
        canvas.drawCircle(0f, 0f, r, linePaint)
        canvas.restore()
    }

    // ------------------------------------------------------------------------------------------------
    // Sun
    // ------------------------------------------------------------------------------------------------

    private fun drawSun(canvas: Canvas, w: Float, h: Float, cam: SkyCameraBasis, snap: SenviaSkyEphemeris.Snapshot, p: SkyDrawParams) {
        val s = snap.sun
        if (!p.fullSphereVacuum && s.altDeg < -1.2f) return
        if (!cam.project(s.worldX, s.worldY, s.worldZ, tmp)) return
        val sx = tmp[0]; val sy = tmp[1]
        val d = p.density
        val r = max(5.5f * d, cam.focalPx * tan(Math.toRadians(0.2666).toFloat() * p.sunMoonScale))
        if (sx < -r * 12f || sx > w + r * 12f || sy < -r * 12f || sy > h + r * 12f) return
        val alt = s.altDeg
        val warm = if (p.fullSphereVacuum) 0f else (1f - (alt / 14f).coerceIn(0f, 1f)) // 1 at horizon .. 0 above 14 deg
        val red = 255
        val green = (244f - 92f * warm).toInt()
        val blue = (200f - 130f * warm).toInt()
        val trans = ((1f - 0.78f * p.overcast01)).coerceIn(0.08f, 1f)
        val horizonFade = if (p.fullSphereVacuum) 1f else ((alt + 1.2f) / 2.0f).coerceIn(0f, 1f)
        val a = trans * horizonFade
        // wide corona
        val glowR = r * (7.5f + 5f * warm)
        glowPaint.shader = RadialGradient(
            sx, sy, glowR,
            Color.argb((120f * a).toInt().coerceIn(0, 255), red, green, blue),
            Color.argb(0, red, green, blue), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(sx, sy, glowR, glowPaint)
        glowPaint.shader = null
        starPaint.shader = null
        starPaint.color = Color.argb((90f * a).toInt().coerceIn(0, 255), red, green, blue)
        canvas.drawCircle(sx, sy, r * 2.0f, starPaint)
        starPaint.color = Color.argb((255f * a).toInt().coerceIn(0, 255), 255, (252f - 60f * warm).toInt(), (236f - 120f * warm).toInt())
        canvas.drawCircle(sx, sy, r, starPaint)
    }

    @Suppress("unused")
    private fun angleDiff(a: Float, b: Float): Float = abs(a - b)
}
