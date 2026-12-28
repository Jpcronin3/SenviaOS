package com.senvia.workspace.sky

import android.content.Context
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Immutable star / constellation / Milky Way data for the real-time sky renderers.
 *
 * Source data (baked by `tools/build_sky_assets.py` into `assets/sky/`):
 *  - 5,044 stars to magnitude 6.0 (Hipparcos-derived, via d3-celestial, BSD-3-Clause, (c) 2015 Olaf Frohn),
 *  - 743 constellation line segments (d3-celestial),
 *  - a diffuse Milky Way map from NASA SVS "Deep Star Maps 2020" (Gaia DR2, Hipparcos, Tycho-2; public domain).
 * See ASSETS_ATTRIBUTION.md.
 *
 * All directions are J2000 equatorial unit vectors. Use [SenviaSkyEphemeris.Snapshot.worldFromJ2000] to move them
 * into the Grove world frame.
 */
class SenviaSkyCatalog(
    val starCount: Int,
    /** x,y,z (J2000 equatorial unit vector) interleaved, 3 floats per star; brightest first. */
    val starDir: FloatArray,
    val starMag: FloatArray,
    /** Packed 0xRRGGBB colour per star. */
    val starRgb: IntArray,
    /** x0,y0,z0,x1,y1,z1 interleaved, 6 floats per constellation segment. */
    val lineDir: FloatArray,
    val namedStars: List<NamedStar>,
    /** Milky Way map (ARGB pixels) or null when the asset could not be decoded. */
    val milkyWayArgb: IntArray?,
    val milkyWayW: Int,
    val milkyWayH: Int,
) {
    val lineCount: Int get() = lineDir.size / 6

    class NamedStar(val x: Float, val y: Float, val z: Float, val mag: Float, val name: String)

    /**
     * Samples the Milky Way map for a J2000 equatorial unit direction. Returns packed ARGB (alpha unused).
     * Map convention: u = 0.5 - RA/360 (wrapped), v = (90 - Dec) / 180.
     */
    fun sampleMilkyWay(x: Float, y: Float, z: Float): Int {
        val px = milkyWayArgb ?: return 0
        val ra = Math.atan2(y.toDouble(), x.toDouble()) // -pi..pi
        val dec = Math.asin(z.toDouble().coerceIn(-1.0, 1.0))
        var u = 0.5 - ra / (2.0 * Math.PI)
        u -= Math.floor(u)
        val v = (0.5 - dec / Math.PI).coerceIn(0.0, 1.0)
        val fx = u * milkyWayW - 0.5
        val fy = v * (milkyWayH - 1)
        val x0 = Math.floor(fx).toInt()
        val y0 = fy.toInt().coerceIn(0, milkyWayH - 2)
        val tx = (fx - x0).toFloat()
        val ty = (fy - y0).toFloat()
        val xa = ((x0 % milkyWayW) + milkyWayW) % milkyWayW
        val xb = (xa + 1) % milkyWayW
        val p00 = px[y0 * milkyWayW + xa]; val p10 = px[y0 * milkyWayW + xb]
        val p01 = px[(y0 + 1) * milkyWayW + xa]; val p11 = px[(y0 + 1) * milkyWayW + xb]
        val r = bil(p00 shr 16 and 255, p10 shr 16 and 255, p01 shr 16 and 255, p11 shr 16 and 255, tx, ty)
        val g = bil(p00 shr 8 and 255, p10 shr 8 and 255, p01 shr 8 and 255, p11 shr 8 and 255, tx, ty)
        val b = bil(p00 and 255, p10 and 255, p01 and 255, p11 and 255, tx, ty)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun bil(a: Int, b: Int, c: Int, d: Int, tx: Float, ty: Float): Int {
        val top = a + (b - a) * tx
        val bot = c + (d - c) * tx
        return (top + (bot - top) * ty + 0.5f).toInt().coerceIn(0, 255)
    }

    companion object {
        @Volatile private var cached: SenviaSkyCatalog? = null

        /** The catalogue if it has finished loading, else null (never blocks). */
        fun peek(): SenviaSkyCatalog? = cached

        /** Starts loading the catalogue on a background thread (idempotent). */
        fun preload(context: Context) {
            if (cached != null) return
            val app = context.applicationContext
            Thread({ runCatching { get(app) } }, "senvia-sky-catalog").apply { isDaemon = true; start() }
        }

        /** Loads (once) and caches the catalogue from the app assets. Safe to call from any thread. */
        fun get(context: Context): SenviaSkyCatalog {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val loaded = load(context.applicationContext)
                cached = loaded
                return loaded
            }
        }

        private fun load(ctx: Context): SenviaSkyCatalog {
            val am = ctx.assets
            // --- stars
            val sb = ByteBuffer.wrap(am.open("sky/stars.bin").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
            sb.position(4) // "SKYS"
            val n = sb.int
            val dir = FloatArray(n * 3)
            val mag = FloatArray(n)
            val rgb = IntArray(n)
            val tmp = DoubleArray(3)
            for (i in 0 until n) {
                val ra = sb.float.toDouble()
                val dec = sb.float.toDouble()
                val m = sb.float
                val bv = sb.float
                SenviaSkyEphemeris.unitVector(ra, dec, tmp)
                dir[i * 3] = tmp[0].toFloat(); dir[i * 3 + 1] = tmp[1].toFloat(); dir[i * 3 + 2] = tmp[2].toFloat()
                mag[i] = m
                rgb[i] = starColorFromBv(bv)
            }
            // --- constellation lines
            val lb = ByteBuffer.wrap(am.open("sky/lines.bin").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
            lb.position(4)
            val segs = lb.int
            val lines = FloatArray(segs * 6)
            for (i in 0 until segs) {
                val ra0 = lb.float.toDouble(); val d0 = lb.float.toDouble()
                val ra1 = lb.float.toDouble(); val d1 = lb.float.toDouble()
                SenviaSkyEphemeris.unitVector(ra0, d0, tmp)
                lines[i * 6] = tmp[0].toFloat(); lines[i * 6 + 1] = tmp[1].toFloat(); lines[i * 6 + 2] = tmp[2].toFloat()
                SenviaSkyEphemeris.unitVector(ra1, d1, tmp)
                lines[i * 6 + 3] = tmp[0].toFloat(); lines[i * 6 + 4] = tmp[1].toFloat(); lines[i * 6 + 5] = tmp[2].toFloat()
            }
            // --- named stars
            val named = ArrayList<NamedStar>()
            runCatching {
                am.open("sky/names.tsv").bufferedReader().useLines { seq ->
                    for (line in seq) {
                        val p = line.trim().split('\t')
                        if (p.size < 4) continue
                        SenviaSkyEphemeris.unitVector(p[0].toDouble(), p[1].toDouble(), tmp)
                        named.add(NamedStar(tmp[0].toFloat(), tmp[1].toFloat(), tmp[2].toFloat(), p[2].toFloat(), p[3]))
                    }
                }
            }
            // --- Milky Way
            var mwPixels: IntArray? = null
            var mwW = 0
            var mwH = 0
            runCatching {
                val opts = BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888 }
                val bmp = am.open("sky/milkyway.jpg").use { BitmapFactory.decodeStream(it, null, opts) }
                if (bmp != null) {
                    mwW = bmp.width; mwH = bmp.height
                    val px = IntArray(mwW * mwH)
                    bmp.getPixels(px, 0, mwW, 0, 0, mwW, mwH)
                    bmp.recycle()
                    mwPixels = px
                }
            }
            return SenviaSkyCatalog(n, dir, mag, rgb, lines, named, mwPixels, mwW, mwH)
        }

        /**
         * Star colour from the B-V index: blackbody temperature (Ballesteros 2012) to RGB (Tanner Helland fit),
         * partially desaturated so stars look natural to the dark-adapted eye rather than cartoon-coloured.
         */
        fun starColorFromBv(bvIn: Float): Int {
            val bv = bvIn.toDouble().coerceIn(-0.4, 2.0)
            val t = 4600.0 * (1.0 / (0.92 * bv + 1.7) + 1.0 / (0.92 * bv + 0.62))
            val k = (t / 100.0).coerceIn(10.0, 400.0)
            val r = if (k <= 66.0) 255.0 else (329.698727446 * (k - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
            val g = if (k <= 66.0) (99.4708025861 * Math.log(k) - 161.1195681661).coerceIn(0.0, 255.0)
            else (288.1221695283 * (k - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
            val b = if (k >= 66.0) 255.0 else if (k <= 19.0) 0.0 else (138.5177312231 * Math.log(k - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
            val sat = 0.62
            val lum = (r + g + b) / 3.0
            val rr = (lum + (r - lum) * sat).toInt().coerceIn(0, 255)
            val gg = (lum + (g - lum) * sat).toInt().coerceIn(0, 255)
            val bb = (lum + (b - lum) * sat).toInt().coerceIn(0, 255)
            return (rr shl 16) or (gg shl 8) or bb
        }

        /** Test helper: build a tiny catalogue without Android assets. */
        fun empty(): SenviaSkyCatalog = SenviaSkyCatalog(0, FloatArray(0), FloatArray(0), IntArray(0), FloatArray(0), emptyList(), null, 0, 0)
    }
}
