package com.senvia.workspace.sky

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Real-time astronomy for the SenviaOS sky renderers (Sanctuary Grove, Flight, Orbital, ...).
 *
 * Pure Kotlin (no Android dependencies) so every function is unit-testable on the JVM.
 *
 * Accuracy (from the underlying algorithms, P. Schlyter "How to compute planetary positions", public-domain
 * method; precession IAU 1976; GMST from the IAU 1982 expression):
 *  - Sun and inner planets: a fraction of an arc-minute; outer planets ~1 arc-minute; Moon 1-2 arc-minutes
 *    (plus topocentric parallax correction, up to ~1 degree for the Moon);
 *  - Stars use the J2000 catalogue positions precessed to the date (proper motion ignored; < 1 arc-min for
 *    naked-eye stars over a human lifetime).
 *
 * Coordinate frames used by the sky renderers:
 *  - EQUATORIAL: x toward RA 0h/Dec 0, z toward the celestial north pole (J2000 for catalogue stars, "of date"
 *    for Sun/Moon/planets).
 *  - GROVE WORLD: +X = East, +Y = Up, +Z = South (so -Z = North), matching the Sanctuary world space.
 */
object SenviaSkyEphemeris {
    const val DEG: Double = PI / 180.0
    const val RAD: Double = 180.0 / PI
    private const val TWO_PI: Double = 2.0 * PI

    // ---------------------------------------------------------------------------------------------------
    // Time
    // ---------------------------------------------------------------------------------------------------

    /** Julian Date (UT) for a Unix epoch time in milliseconds. */
    fun julianDay(epochMs: Long): Double = epochMs / 86_400_000.0 + 2_440_587.5

    /** Days since 1999-12-31 00:00 UT (Schlyter's day number `d`). */
    fun dayNumber(jd: Double): Double = jd - 2_451_543.5

    fun normDeg(a: Double): Double {
        var x = a % 360.0
        if (x < 0.0) x += 360.0
        return x
    }

    /** Greenwich mean sidereal time in degrees. */
    fun gmstDeg(jd: Double): Double {
        val t = (jd - 2_451_545.0) / 36_525.0
        return normDeg(
            280.46061837 + 360.98564736629 * (jd - 2_451_545.0) +
                0.000387933 * t * t - t * t * t / 38_710_000.0,
        )
    }

    /** Local mean sidereal time in degrees for an east-positive longitude. */
    fun lstDeg(jd: Double, lonEastDeg: Double): Double = normDeg(gmstDeg(jd) + lonEastDeg)

    // ---------------------------------------------------------------------------------------------------
    // Small 3-vector / 3x3 matrix helpers (row-major DoubleArray(9))
    // ---------------------------------------------------------------------------------------------------

    fun mul(m: DoubleArray, x: Double, y: Double, z: Double, out: DoubleArray) {
        out[0] = m[0] * x + m[1] * y + m[2] * z
        out[1] = m[3] * x + m[4] * y + m[5] * z
        out[2] = m[6] * x + m[7] * y + m[8] * z
    }

    fun mulMat(a: DoubleArray, b: DoubleArray): DoubleArray {
        val r = DoubleArray(9)
        for (i in 0 until 3) for (j in 0 until 3) {
            r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j]
        }
        return r
    }

    fun transpose(m: DoubleArray): DoubleArray = doubleArrayOf(
        m[0], m[3], m[6],
        m[1], m[4], m[7],
        m[2], m[5], m[8],
    )

    fun unitVector(raDeg: Double, decDeg: Double, out: DoubleArray) {
        val ra = raDeg * DEG
        val dec = decDeg * DEG
        val cd = cos(dec)
        out[0] = cd * cos(ra)
        out[1] = cd * sin(ra)
        out[2] = sin(dec)
    }

    // ---------------------------------------------------------------------------------------------------
    // Frames
    // ---------------------------------------------------------------------------------------------------

    /** IAU 1976 precession matrix: J2000 equatorial -> equatorial of date (row-major). */
    fun precessionJ2000ToDate(jd: Double): DoubleArray {
        val t = (jd - 2_451_545.0) / 36_525.0
        val asec = DEG / 3600.0
        val zeta = (2306.2181 * t + 0.30188 * t * t + 0.017998 * t * t * t) * asec
        val z = (2306.2181 * t + 1.09468 * t * t + 0.018203 * t * t * t) * asec
        val theta = (2004.3109 * t - 0.42665 * t * t - 0.041833 * t * t * t) * asec
        val cz = cos(zeta); val sz = sin(zeta)
        val cZ = cos(z); val sZ = sin(z)
        val ct = cos(theta); val st = sin(theta)
        return doubleArrayOf(
            cz * ct * cZ - sz * sZ, -sz * ct * cZ - cz * sZ, -st * cZ,
            cz * ct * sZ + sz * cZ, -sz * ct * sZ + cz * cZ, -st * sZ,
            cz * st, -sz * st, ct,
        )
    }

    /**
     * Matrix mapping an equatorial-of-date unit vector to the Grove world frame
     * (+X East, +Y Up, +Z South) for an observer at [latDeg]/[lonEastDeg] and local sidereal time [lstDeg].
     */
    fun worldFromEquatorialOfDate(lstDeg: Double, latDeg: Double): DoubleArray {
        val th = lstDeg * DEG
        val ph = latDeg * DEG
        val sT = sin(th); val cT = cos(th)
        val sP = sin(ph); val cP = cos(ph)
        // East, North, Up in equatorial coordinates
        val ex = -sT; val ey = cT; val ez = 0.0
        val nx = -sP * cT; val ny = -sP * sT; val nz = cP
        val ux = cP * cT; val uy = cP * sT; val uz = sP
        // world = (East, Up, -North)
        return doubleArrayOf(
            ex, ey, ez,
            ux, uy, uz,
            -nx, -ny, -nz,
        )
    }

    // ---------------------------------------------------------------------------------------------------
    // Sun / Moon / planets
    // ---------------------------------------------------------------------------------------------------

    data class Equatorial(val raDeg: Double, val decDeg: Double, val distance: Double)

    class SunState(
        val eclLonDeg: Double,
        val distanceAu: Double,
        val raDeg: Double,
        val decDeg: Double,
        /** Geocentric ecliptic rectangular coordinates (AU), used by the planet routine. */
        val xs: Double,
        val ys: Double,
    )

    private fun obliquityDeg(d: Double): Double = 23.4393 - 3.563E-7 * d

    private fun solveKepler(mDeg: Double, e: Double): Double {
        val m = mDeg * DEG
        var ea = m + e * sin(m) * (1.0 + e * cos(m))
        if (e > 0.05) {
            var i = 0
            while (i < 20) {
                val d = (ea - e * sin(ea) - m) / (1.0 - e * cos(ea))
                ea -= d
                if (abs(d) < 1.0e-9) break
                i++
            }
        }
        return ea // radians
    }

    fun sun(jd: Double): SunState {
        val d = dayNumber(jd)
        val w = 282.9404 + 4.70935E-5 * d
        val e = 0.016709 - 1.151E-9 * d
        val m = normDeg(356.0470 + 0.9856002585 * d)
        val ea = solveKepler(m, e)
        val xv = cos(ea) - e
        val yv = sqrt(1.0 - e * e) * sin(ea)
        val v = atan2(yv, xv) * RAD
        val r = sqrt(xv * xv + yv * yv)
        val lon = normDeg(v + w)
        val xs = r * cos(lon * DEG)
        val ys = r * sin(lon * DEG)
        val ecl = obliquityDeg(d) * DEG
        val xe = xs
        val ye = ys * cos(ecl)
        val ze = ys * sin(ecl)
        val ra = normDeg(atan2(ye, xe) * RAD)
        val dec = atan2(ze, sqrt(xe * xe + ye * ye)) * RAD
        return SunState(lon, r, ra, dec, xs, ys)
    }

    class MoonState(
        val raDeg: Double,
        val decDeg: Double,
        val distanceEarthRadii: Double,
        val eclLonDeg: Double,
        val eclLatDeg: Double,
    )

    fun moon(jd: Double): MoonState {
        val d = dayNumber(jd)
        val n = normDeg(125.1228 - 0.0529538083 * d)
        val i = 5.1454
        val w = normDeg(318.0634 + 0.1643573223 * d)
        val a = 60.2666
        val e = 0.054900
        val mm = normDeg(115.3654 + 13.0649929509 * d)
        val ea = solveKepler(mm, e)
        val xv = a * (cos(ea) - e)
        val yv = a * sqrt(1.0 - e * e) * sin(ea)
        val v = atan2(yv, xv) * RAD
        var r = sqrt(xv * xv + yv * yv)
        val vw = (v + w) * DEG
        val nr = n * DEG
        val ir = i * DEG
        val xh = r * (cos(nr) * cos(vw) - sin(nr) * sin(vw) * cos(ir))
        val yh = r * (sin(nr) * cos(vw) + cos(nr) * sin(vw) * cos(ir))
        val zh = r * sin(vw) * sin(ir)
        var lon = atan2(yh, xh) * RAD
        var lat = atan2(zh, sqrt(xh * xh + yh * yh)) * RAD

        // Perturbations (Schlyter section 9)
        val ms = normDeg(356.0470 + 0.9856002585 * d)
        val ws = 282.9404 + 4.70935E-5 * d
        val ls = ms + ws
        val lm = mm + w + n
        val dd = (lm - ls) * DEG
        val f = (lm - n) * DEG
        val mmR = mm * DEG
        val msR = ms * DEG
        lon += -1.274 * sin(mmR - 2 * dd) +
            0.658 * sin(2 * dd) -
            0.186 * sin(msR) -
            0.059 * sin(2 * mmR - 2 * dd) -
            0.057 * sin(mmR - 2 * dd + msR) +
            0.053 * sin(mmR + 2 * dd) +
            0.046 * sin(2 * dd - msR) +
            0.041 * sin(mmR - msR) -
            0.035 * sin(dd) -
            0.031 * sin(mmR + msR) -
            0.015 * sin(2 * f - 2 * dd) +
            0.011 * sin(mmR - 4 * dd)
        lat += -0.173 * sin(f - 2 * dd) -
            0.055 * sin(mmR - f - 2 * dd) -
            0.046 * sin(mmR + f - 2 * dd) +
            0.033 * sin(f + 2 * dd) +
            0.017 * sin(2 * mmR + f)
        r += -0.58 * cos(mmR - 2 * dd) - 0.46 * cos(2 * dd)

        val lonR = lon * DEG
        val latR = lat * DEG
        val xg = r * cos(lonR) * cos(latR)
        val yg = r * sin(lonR) * cos(latR)
        val zg = r * sin(latR)
        val ecl = obliquityDeg(d) * DEG
        val xe = xg
        val ye = yg * cos(ecl) - zg * sin(ecl)
        val ze = yg * sin(ecl) + zg * cos(ecl)
        val ra = normDeg(atan2(ye, xe) * RAD)
        val dec = atan2(ze, sqrt(xe * xe + ye * ye)) * RAD
        return MoonState(ra, dec, sqrt(xe * xe + ye * ye + ze * ze), normDeg(lon), lat)
    }

    enum class Planet(val label: String, val rgb: Int) {
        MERCURY("Mercury", 0xFFE6E0D4.toInt()),
        VENUS("Venus", 0xFFFFF6DC.toInt()),
        MARS("Mars", 0xFFFF9A6B.toInt()),
        JUPITER("Jupiter", 0xFFFFF0D2.toInt()),
        SATURN("Saturn", 0xFFFFE6A8.toInt()),
        URANUS("Uranus", 0xFFBFE9EE.toInt()),
        NEPTUNE("Neptune", 0xFF9DB8FF.toInt()),
    }

    class PlanetState(
        val planet: Planet,
        val raDeg: Double,
        val decDeg: Double,
        val distanceAu: Double,
        val magnitude: Double,
    )

    private class Elements(val n: Double, val i: Double, val w: Double, val a: Double, val e: Double, val m: Double)

    private fun elements(p: Planet, d: Double): Elements = when (p) {
        Planet.MERCURY -> Elements(48.3313 + 3.24587E-5 * d, 7.0047 + 5.00E-8 * d, 29.1241 + 1.01444E-5 * d, 0.387098, 0.205635 + 5.59E-10 * d, 168.6562 + 4.0923344368 * d)
        Planet.VENUS -> Elements(76.6799 + 2.46590E-5 * d, 3.3946 + 2.75E-8 * d, 54.8910 + 1.38374E-5 * d, 0.723330, 0.006773 - 1.302E-9 * d, 48.0052 + 1.6021302244 * d)
        Planet.MARS -> Elements(49.5574 + 2.11081E-5 * d, 1.8497 - 1.78E-8 * d, 286.5016 + 2.92961E-5 * d, 1.523688, 0.093405 + 2.516E-9 * d, 18.6021 + 0.5240207766 * d)
        Planet.JUPITER -> Elements(100.4542 + 2.76854E-5 * d, 1.3030 - 1.557E-7 * d, 273.8777 + 1.64505E-5 * d, 5.20256, 0.048498 + 4.469E-9 * d, 19.8950 + 0.0830853001 * d)
        Planet.SATURN -> Elements(113.6634 + 2.38980E-5 * d, 2.4886 - 1.081E-7 * d, 339.3939 + 2.97661E-5 * d, 9.55475, 0.055546 - 9.499E-9 * d, 316.9670 + 0.0334442282 * d)
        Planet.URANUS -> Elements(74.0005 + 1.3978E-5 * d, 0.7733 + 1.9E-8 * d, 96.6612 + 3.0565E-5 * d, 19.18171 - 1.55E-8 * d, 0.047318 + 7.45E-9 * d, 142.5905 + 0.011725806 * d)
        Planet.NEPTUNE -> Elements(131.7806 + 3.0173E-5 * d, 1.7700 - 2.55E-7 * d, 272.8461 - 6.027E-6 * d, 30.05826 + 3.313E-8 * d, 0.008606 + 2.15E-9 * d, 260.2471 + 0.005995147 * d)
    }

    fun planet(p: Planet, jd: Double): PlanetState {
        val d = dayNumber(jd)
        val el = elements(p, d)
        val n = normDeg(el.n)
        val m = normDeg(el.m)
        val ea = solveKepler(m, el.e)
        val xv = el.a * (cos(ea) - el.e)
        val yv = el.a * sqrt(1.0 - el.e * el.e) * sin(ea)
        val v = atan2(yv, xv) * RAD
        val r = sqrt(xv * xv + yv * yv)
        val vw = (v + el.w) * DEG
        val nr = n * DEG
        val ir = el.i * DEG
        val xh = r * (cos(nr) * cos(vw) - sin(nr) * sin(vw) * cos(ir))
        val yh = r * (sin(nr) * cos(vw) + cos(nr) * sin(vw) * cos(ir))
        val zh = r * sin(vw) * sin(ir)
        var lonH = atan2(yh, xh) * RAD
        var latH = atan2(zh, sqrt(xh * xh + yh * yh)) * RAD

        // Perturbations of Jupiter, Saturn, Uranus (Schlyter section 10)
        val mj = normDeg(elements(Planet.JUPITER, d).m) * DEG
        val ms = normDeg(elements(Planet.SATURN, d).m) * DEG
        val mu = normDeg(elements(Planet.URANUS, d).m) * DEG
        when (p) {
            Planet.JUPITER -> lonH += -0.332 * sin(2 * mj - 5 * ms - 67.6 * DEG) -
                0.056 * sin(2 * mj - 2 * ms + 21 * DEG) +
                0.042 * sin(3 * mj - 5 * ms + 21 * DEG) -
                0.036 * sin(mj - 2 * ms) +
                0.022 * cos(mj - ms) +
                0.023 * sin(2 * mj - 3 * ms + 52 * DEG) -
                0.016 * sin(mj - 5 * ms - 69 * DEG)
            Planet.SATURN -> {
                lonH += 0.812 * sin(2 * mj - 5 * ms - 67.6 * DEG) -
                    0.229 * cos(2 * mj - 4 * ms - 2 * DEG) +
                    0.119 * sin(mj - 2 * ms - 3 * DEG) +
                    0.046 * sin(2 * mj - 6 * ms - 69 * DEG) +
                    0.014 * sin(mj - 3 * ms + 32 * DEG)
                latH += -0.020 * cos(2 * mj - 4 * ms - 2 * DEG) + 0.018 * sin(2 * mj - 6 * ms - 49 * DEG)
            }
            Planet.URANUS -> lonH += 0.040 * sin(ms - 2 * mu + 6 * DEG) +
                0.035 * sin(ms - 3 * mu + 33 * DEG) -
                0.015 * sin(mj - mu + 20 * DEG)
            else -> Unit
        }
        val lonR = lonH * DEG
        val latR = latH * DEG
        val xhc = r * cos(lonR) * cos(latR)
        val yhc = r * sin(lonR) * cos(latR)
        val zhc = r * sin(latR)

        val s = sun(jd)
        val xg = xhc + s.xs
        val yg = yhc + s.ys
        val zg = zhc
        val ecl = obliquityDeg(d) * DEG
        val xe = xg
        val ye = yg * cos(ecl) - zg * sin(ecl)
        val ze = yg * sin(ecl) + zg * cos(ecl)
        val ra = normDeg(atan2(ye, xe) * RAD)
        val dec = atan2(ze, sqrt(xe * xe + ye * ye)) * RAD
        val dist = sqrt(xe * xe + ye * ye + ze * ze)

        // Apparent magnitude (Schlyter section 15)
        val rr = r
        val rg = dist
        val sr = s.distanceAu
        val cosFv = ((rr * rr + rg * rg - sr * sr) / (2.0 * rr * rg)).coerceIn(-1.0, 1.0)
        val fv = acos(cosFv) * RAD
        val lg = 5.0 * log10(rr * rg)
        val mag = when (p) {
            Planet.MERCURY -> -0.36 + lg + 0.027 * fv + 2.2E-13 * fv.pow(6)
            Planet.VENUS -> -4.34 + lg + 0.013 * fv + 4.2E-7 * fv.pow(3)
            Planet.MARS -> -1.51 + lg + 0.016 * fv
            Planet.JUPITER -> -9.25 + lg + 0.014 * fv
            Planet.SATURN -> {
                val sinB = sin(dec * DEG) * cos(26.73 * DEG) - cos(dec * DEG) * sin(26.73 * DEG) * sin((ra - 40.60) * DEG)
                -9.0 + lg + 0.044 * fv + (-2.6 * abs(sinB) + 1.2 * sinB * sinB)
            }
            Planet.URANUS -> -7.15 + lg + 0.001 * fv
            Planet.NEPTUNE -> -6.90 + lg + 0.001 * fv
        }
        return PlanetState(p, ra, dec, dist, mag)
    }

    // ---------------------------------------------------------------------------------------------------
    // Horizontal coordinates and refraction
    // ---------------------------------------------------------------------------------------------------

    class Horizontal(val azDeg: Double, val altDeg: Double)

    /** Geometric azimuth (0=N, 90=E) and altitude of an of-date equatorial position. */
    fun toHorizontal(raDeg: Double, decDeg: Double, lstDeg: Double, latDeg: Double): Horizontal {
        val ha = (lstDeg - raDeg) * DEG
        val dec = decDeg * DEG
        val lat = latDeg * DEG
        val sinAlt = sin(dec) * sin(lat) + cos(dec) * cos(lat) * cos(ha)
        val alt = asin(sinAlt.coerceIn(-1.0, 1.0))
        val y = -cos(dec) * sin(ha)
        val x = sin(dec) * cos(lat) - cos(dec) * sin(lat) * cos(ha)
        return Horizontal(normDeg(atan2(y, x) * RAD), alt * RAD)
    }

    /** Bennett refraction (degrees) for a geometric altitude. */
    fun refractionDeg(geomAltDeg: Double): Double {
        if (geomAltDeg < -1.9 || geomAltDeg > 89.9) return 0.0
        val h = geomAltDeg
        val rArcmin = 1.0 / tan((h + 7.31 / (h + 4.4)) * DEG)
        return max(0.0, rArcmin / 60.0)
    }

    /** Topocentric altitude correction for the Moon (degrees to subtract from the geocentric altitude). */
    fun moonParallaxDeg(distanceEarthRadii: Double, altDeg: Double): Double =
        asin((1.0 / distanceEarthRadii).coerceIn(-1.0, 1.0)) * RAD * cos(altDeg * DEG)

    // ---------------------------------------------------------------------------------------------------
    // Moon phase
    // ---------------------------------------------------------------------------------------------------

    class MoonPhase(
        /** Illuminated fraction of the disc, 0..1. */
        val illuminated: Double,
        /** Elongation of the Moon from the Sun, degrees (0 = new, 180 = full). */
        val elongationDeg: Double,
        /** Phase 0..1 over the synodic month (0 new, 0.25 first quarter, 0.5 full, 0.75 last quarter). */
        val phase01: Double,
        val waxing: Boolean,
    )

    fun moonPhase(jd: Double): MoonPhase {
        val s = sun(jd)
        val m = moon(jd)
        val moonEclLon = m.eclLonDeg
        val sunEclLon = s.eclLonDeg
        val elongLon = normDeg(moonEclLon - sunEclLon) // 0..360, increasing = waxing
        // True geocentric elongation from the equatorial coordinates
        val cosPsi = sin(s.decDeg * DEG) * sin(m.decDeg * DEG) +
            cos(s.decDeg * DEG) * cos(m.decDeg * DEG) * cos((s.raDeg - m.raDeg) * DEG)
        val psi = acos(cosPsi.coerceIn(-1.0, 1.0)) * RAD
        // Phase angle (Sun-Moon-Earth) with the Moon's distance taken into account.
        val rMoonAu = m.distanceEarthRadii * 6378.14 / 149_597_870.7
        val rSunAu = s.distanceAu
        val dSunMoon = sqrt(
            rMoonAu * rMoonAu + rSunAu * rSunAu - 2.0 * rMoonAu * rSunAu * cosPsi,
        )
        val cosI = ((rMoonAu * rMoonAu + dSunMoon * dSunMoon - rSunAu * rSunAu) / (2.0 * rMoonAu * dSunMoon)).coerceIn(-1.0, 1.0)
        // i = angle at Moon between Earth and Sun; k = (1 + cos i) / 2
        val k = (1.0 + cosI) / 2.0
        return MoonPhase(k, psi, elongLon / 360.0, elongLon < 180.0)
    }

    // ---------------------------------------------------------------------------------------------------
    // Whole-sky snapshot
    // ---------------------------------------------------------------------------------------------------

    /** Position of a solar-system body in the Grove world frame. */
    class BodyDirection(
        val worldX: Float,
        val worldY: Float,
        val worldZ: Float,
        val altDeg: Float,
        val azDeg: Float,
        val magnitude: Float,
    )

    class Snapshot(
        val jd: Double,
        val latDeg: Double,
        val lonEastDeg: Double,
        val lstDeg: Double,
        /** equatorial-of-date -> world */
        val worldFromDate: DoubleArray,
        /** J2000 equatorial -> world (includes precession). Catalogue stars and the Milky Way use this. */
        val worldFromJ2000: DoubleArray,
        val sun: BodyDirection,
        val moon: BodyDirection,
        val moonPhase: MoonPhase,
        /** Moon distance, Earth radii. */
        val moonDistanceEarthRadii: Double,
        val planets: List<Pair<Planet, BodyDirection>>,
        /** Celestial north pole direction in the world frame (useful for orienting the Moon's face). */
        val poleWorldX: Float,
        val poleWorldY: Float,
        val poleWorldZ: Float,
    )

    private fun body(
        raDeg: Double, decDeg: Double, lst: Double, lat: Double, mWorld: DoubleArray,
        mag: Double, refract: Boolean, parallaxDeg: (Double) -> Double = { 0.0 },
    ): BodyDirection {
        val h = toHorizontal(raDeg, decDeg, lst, lat)
        var alt = h.altDeg
        alt -= parallaxDeg(alt)
        if (refract) alt += refractionDeg(alt)
        val az = h.azDeg * DEG
        val altR = alt * DEG
        val ce = cos(altR)
        // world: +X East, +Y Up, +Z South  => East = sin(az)*cos(alt), North = cos(az)*cos(alt)
        val wx = (sin(az) * ce).toFloat()
        val wy = sin(altR).toFloat()
        val wz = (-cos(az) * ce).toFloat()
        return BodyDirection(wx, wy, wz, alt.toFloat(), h.azDeg.toFloat(), mag.toFloat())
    }

    fun snapshot(epochMs: Long, latDeg: Double, lonEastDeg: Double, refract: Boolean = true): Snapshot {
        val jd = julianDay(epochMs)
        val lst = lstDeg(jd, lonEastDeg)
        val mDate = worldFromEquatorialOfDate(lst, latDeg)
        val prec = precessionJ2000ToDate(jd)
        val mJ2000 = mulMat(mDate, prec)

        val s = sun(jd)
        val sunDir = body(s.raDeg, s.decDeg, lst, latDeg, mDate, -26.74, refract = refract)
        val mo = moon(jd)
        val moonDir = body(
            mo.raDeg, mo.decDeg, lst, latDeg, mDate, -12.0, refract = refract,
            parallaxDeg = { alt -> moonParallaxDeg(mo.distanceEarthRadii, alt) },
        )
        val phase = moonPhase(jd)
        val planets = Planet.values().map { p ->
            val ps = planet(p, jd)
            p to body(ps.raDeg, ps.decDeg, lst, latDeg, mDate, ps.magnitude, refract = refract)
        }
        val pole = DoubleArray(3)
        mul(mDate, 0.0, 0.0, 1.0, pole)
        return Snapshot(
            jd, latDeg, lonEastDeg, lst, mDate, mJ2000, sunDir, moonDir, phase, mo.distanceEarthRadii, planets,
            pole[0].toFloat(), pole[1].toFloat(), pole[2].toFloat(),
        )
    }

    /**
     * Proper SO(3) inertial celestial frame for orbital Space (`+Z` radial/up) that locks the Sun
     * to `(sunWorldX, sunWorldY, sunWorldZ)` and aligns the North Ecliptic Pole toward orbital `+Z`,
     * preserving the true `~60.2 deg` inclination between the Ecliptic (planets) and Galactic plane (Milky Way).
     */
    fun orbitalSpaceSnapshot(epochMs: Long, sunWorldX: Float, sunWorldY: Float, sunWorldZ: Float): Snapshot {
        val jd = julianDay(epochMs)
        val prec = precessionJ2000ToDate(jd)
        val s = sun(jd)
        val mo = moon(jd)
        val phase = moonPhase(jd)

        val sEq = DoubleArray(3)
        unitVector(s.raDeg, s.decDeg, sEq)
        val obl = obliquityDeg(dayNumber(jd)) * DEG
        val nEclX = 0.0; val nEclY = -sin(obl); val nEclZ = cos(obl)
        val dEq = nEclX * sEq[0] + nEclY * sEq[1] + nEclZ * sEq[2]
        var e3EqX = nEclX - dEq * sEq[0]
        var e3EqY = nEclY - dEq * sEq[1]
        var e3EqZ = nEclZ - dEq * sEq[2]
        val e3EqL = sqrt(e3EqX * e3EqX + e3EqY * e3EqY + e3EqZ * e3EqZ).coerceAtLeast(1e-9)
        e3EqX /= e3EqL; e3EqY /= e3EqL; e3EqZ /= e3EqL
        val e2EqX = e3EqY * sEq[2] - e3EqZ * sEq[1]
        val e2EqY = e3EqZ * sEq[0] - e3EqX * sEq[2]
        val e2EqZ = e3EqX * sEq[1] - e3EqY * sEq[0]

        var uSunX = sunWorldX.toDouble()
        var uSunY = sunWorldY.toDouble()
        var uSunZ = sunWorldZ.toDouble()
        val uSunL = sqrt(uSunX * uSunX + uSunY * uSunY + uSunZ * uSunZ)
        if (uSunL < 1e-6) { uSunX = 1.0; uSunY = 0.0; uSunZ = 0.0 } else { uSunX /= uSunL; uSunY /= uSunL; uSunZ /= uSunL }
        val wRefX = 0.0
        val wRefY = if (abs(uSunZ) < 0.96) 0.0 else 1.0
        val wRefZ = if (abs(uSunZ) < 0.96) 1.0 else 0.0
        val dW = wRefX * uSunX + wRefY * uSunY + wRefZ * uSunZ
        var e3WX = wRefX - dW * uSunX
        var e3WY = wRefY - dW * uSunY
        var e3WZ = wRefZ - dW * uSunZ
        val e3WL = sqrt(e3WX * e3WX + e3WY * e3WY + e3WZ * e3WZ).coerceAtLeast(1e-9)
        e3WX /= e3WL; e3WY /= e3WL; e3WZ /= e3WL
        val e2WX = e3WY * uSunZ - e3WZ * uSunY
        val e2WY = e3WZ * uSunX - e3WX * uSunZ
        val e2WZ = e3WX * uSunY - e3WY * uSunX

        val sEqArr = sEq
        val e2EqArr = doubleArrayOf(e2EqX, e2EqY, e2EqZ)
        val e3EqArr = doubleArrayOf(e3EqX, e3EqY, e3EqZ)
        val uSunArr = doubleArrayOf(uSunX, uSunY, uSunZ)
        val e2WArr = doubleArrayOf(e2WX, e2WY, e2WZ)
        val e3WArr = doubleArrayOf(e3WX, e3WY, e3WZ)
        val mDate = DoubleArray(9)
        for (r in 0 until 3) for (c in 0 until 3) {
            mDate[r * 3 + c] = uSunArr[r] * sEqArr[c] + e2WArr[r] * e2EqArr[c] + e3WArr[r] * e3EqArr[c]
        }
        val mJ2000 = mulMat(mDate, prec)

        val eqTmp = DoubleArray(3)
        val wTmp = DoubleArray(3)
        fun bodyOrb(raDeg: Double, decDeg: Double, mag: Double): BodyDirection {
            unitVector(raDeg, decDeg, eqTmp)
            mul(mDate, eqTmp[0], eqTmp[1], eqTmp[2], wTmp)
            val wx = wTmp[0].toFloat()
            val wy = wTmp[1].toFloat()
            val wz = wTmp[2].toFloat()
            val altDeg = (asin(wTmp[1].coerceIn(-1.0, 1.0)) * RAD).toFloat()
            val azDeg = normDeg(atan2(wTmp[0], -wTmp[2]) * RAD).toFloat()
            return BodyDirection(wx, wy, wz, altDeg, azDeg, mag.toFloat())
        }

        val sunDir = bodyOrb(s.raDeg, s.decDeg, -26.74)
        val moonDir = bodyOrb(mo.raDeg, mo.decDeg, -12.0)
        val planets = Planet.values().map { p ->
            val ps = planet(p, jd)
            p to bodyOrb(ps.raDeg, ps.decDeg, ps.magnitude)
        }
        val pole = DoubleArray(3)
        mul(mDate, 0.0, 0.0, 1.0, pole)
        return Snapshot(
            jd, 0.0, 0.0, gmstDeg(jd), mDate, mJ2000, sunDir, moonDir, phase, mo.distanceEarthRadii, planets,
            pole[0].toFloat(), pole[1].toFloat(), pole[2].toFloat(),
        )
    }

    // ---------------------------------------------------------------------------------------------------
    // Sky light model (pure functions of altitudes)
    // ---------------------------------------------------------------------------------------------------

    /**
     * 0 = full daylight, 1 = fully dark night. Smooth through civil (-6), nautical (-12) and astronomical (-18)
     * twilight: stars appear around -3 deg, the Milky Way needs about -12 deg.
     */
    fun nightFactor(sunAltDeg: Double): Double = smooth(((-sunAltDeg) - 0.5) / 17.5)

    /** Visibility of the brightest stars/planets (0..1): they start to appear as the Sun passes -1 deg. */
    fun starVisibility(sunAltDeg: Double): Double = smooth(((-sunAltDeg) - 1.0) / 8.0)

    /** Visibility of the Milky Way band, reduced by a bright Moon above the horizon and by overcast. */
    fun milkyWayVisibility(sunAltDeg: Double, moonAltDeg: Double, moonIlluminated: Double, overcast01: Double): Double {
        val dark = smooth(((-sunAltDeg) - 10.0) / 8.0)
        val moonGlare = if (moonAltDeg > -2.0) {
            val a = smooth((moonAltDeg + 2.0) / 25.0)
            a * moonIlluminated
        } else 0.0
        return dark * (1.0 - 0.80 * moonGlare) * (1.0 - overcast01.coerceIn(0.0, 1.0))
    }

    /** Faintest star magnitude to draw given darkness, Moon glare, overcast and (optional) mist. */
    fun limitingMagnitude(sunAltDeg: Double, moonAltDeg: Double, moonIlluminated: Double, overcast01: Double): Double {
        val base = 1.0 + 5.2 * smooth(((-sunAltDeg) - 1.0) / 14.0)
        val moonLoss = if (moonAltDeg > 0.0) 1.6 * moonIlluminated * smooth(moonAltDeg / 20.0) else 0.0
        return max(0.0, base - moonLoss - 3.0 * overcast01.coerceIn(0.0, 1.0))
    }

    private fun smooth(x: Double): Double {
        val t = min(1.0, max(0.0, x))
        return t * t * (3.0 - 2.0 * t)
    }

    /** `floor` that also works for negatives (kept public for tests that build dates). */
    fun floorDiv(x: Double): Double = floor(x)
}
