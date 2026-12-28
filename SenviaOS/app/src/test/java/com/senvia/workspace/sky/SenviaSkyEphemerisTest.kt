package com.senvia.workspace.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2

/**
 * Validates [SenviaSkyEphemeris] against reference values computed independently with PyEphem 4.2.1
 * (apparent-of-date, topocentric, no refraction) for Bellingham, WA (48.7519 N, 122.4787 W).
 */
class SenviaSkyEphemerisTest {
    private val lat = 48.7519
    private val lon = -122.4787

    private class Ref(
        val epochMs: Long,
        val sun: DoubleArray, val moon: DoubleArray, val moonIllPct: Double,
        val venus: DoubleArray, val jupiter: DoubleArray, val mars: DoubleArray,
        val sirius: DoubleArray, val polaris: DoubleArray, val lstDeg: Double,
    )

    // az, alt pairs
    private val refs = listOf(
        Ref(1798419120000L, d(240.216, -5.287), d(15.700, -30.792), 78.55, d(282.546, -29.767), d(19.315, -25.784), d(5.596, -30.116), d(82.849, -28.621), d(0.818, 49.057), 347.0392),
        Ref(1750482000000L, d(316.770, -6.103), d(14.507, -25.865), 23.80, d(358.232, -27.341), d(314.523, -4.999), d(260.842, 23.541), d(282.097, -32.550), d(359.941, 48.121), 222.1724),
        Ref(1773480600000L, d(23.875, -41.279), d(94.005, -30.268), 22.75, d(3.240, -38.269), d(282.520, 19.850), d(43.403, -42.711), d(259.110, -12.808), d(359.477, 48.237), 192.0407),
        Ref(1727840700000L, d(288.051, -20.010), d(295.170, -22.180), 0.35, d(257.241, -9.382), d(41.004, -8.451), d(17.507, -16.315), d(39.163, -52.679), d(0.942, 48.626), 305.1303),
        Ref(947182440000L, d(151.229, 13.735), d(150.835, 14.445), 0.02, d(190.245, 20.893), d(54.894, -16.397), d(106.851, -0.868), d(319.356, -52.213), d(0.684, 48.176), 256.6627),
        Ref(948429600000L, d(282.883, -37.658), d(103.196, 36.678), 100.0, d(325.730, -59.781), d(236.182, 37.034), d(259.564, -0.646), d(145.845, 17.928), d(359.449, 49.389), 67.3904),
    )

    private fun d(az: Double, alt: Double) = doubleArrayOf(az, alt)

    private fun azAlt(x: Float, y: Float, z: Float): DoubleArray {
        // world: +X East, +Y Up, +Z South
        val alt = asin(y.toDouble().coerceIn(-1.0, 1.0)) * SenviaSkyEphemeris.RAD
        val az = SenviaSkyEphemeris.normDeg(atan2(x.toDouble(), -z.toDouble()) * SenviaSkyEphemeris.RAD)
        return doubleArrayOf(az, alt)
    }

    private fun angularSepDeg(a: DoubleArray, b: DoubleArray): Double {
        fun v(az: Double, alt: Double): DoubleArray {
            val ar = az * SenviaSkyEphemeris.DEG
            val hr = alt * SenviaSkyEphemeris.DEG
            return doubleArrayOf(Math.cos(hr) * Math.sin(ar), Math.sin(hr), -Math.cos(hr) * Math.cos(ar))
        }
        val p = v(a[0], a[1]); val q = v(b[0], b[1])
        val dot = (p[0] * q[0] + p[1] * q[1] + p[2] * q[2]).coerceIn(-1.0, 1.0)
        return acos(dot) * SenviaSkyEphemeris.RAD
    }

    private fun check(name: String, ref: DoubleArray, actual: DoubleArray, tolDeg: Double) {
        val sep = angularSepDeg(ref, actual)
        assertTrue("$name: ref az/alt=${ref.toList()} got ${actual.toList()} separation=$sep deg > $tolDeg", sep <= tolDeg)
    }

    @Test fun siderealTimeMatchesReference() {
        for (r in refs) {
            val jd = SenviaSkyEphemeris.julianDay(r.epochMs)
            val lst = SenviaSkyEphemeris.lstDeg(jd, lon)
            val diff = abs(((lst - r.lstDeg + 540.0) % 360.0) - 180.0)
            assertTrue("LST ${lst} vs ${r.lstDeg}", diff < 0.01)
        }
    }

    @Test fun sunMoonPlanetsMatchReference() {
        for (r in refs) {
            val s = SenviaSkyEphemeris.snapshot(r.epochMs, lat, lon, refract = false)
            val tag = "epoch=${r.epochMs}"
            check("sun $tag", r.sun, azAlt(s.sun.worldX, s.sun.worldY, s.sun.worldZ), 0.15)
            check("moon $tag", r.moon, azAlt(s.moon.worldX, s.moon.worldY, s.moon.worldZ), 0.45)
            val byPlanet = s.planets.toMap()
            val v = byPlanet.getValue(SenviaSkyEphemeris.Planet.VENUS)
            val j = byPlanet.getValue(SenviaSkyEphemeris.Planet.JUPITER)
            val m = byPlanet.getValue(SenviaSkyEphemeris.Planet.MARS)
            check("venus $tag", r.venus, azAlt(v.worldX, v.worldY, v.worldZ), 0.30)
            check("jupiter $tag", r.jupiter, azAlt(j.worldX, j.worldY, j.worldZ), 0.30)
            check("mars $tag", r.mars, azAlt(m.worldX, m.worldY, m.worldZ), 0.30)
        }
    }

    @Test fun moonIlluminationMatchesReference() {
        for (r in refs) {
            val ph = SenviaSkyEphemeris.moonPhase(SenviaSkyEphemeris.julianDay(r.epochMs))
            assertEquals("moon illumination at ${r.epochMs}", r.moonIllPct, ph.illuminated * 100.0, 1.2)
        }
    }

    @Test fun starsUseJ2000PrecessionAndLocalSky() {
        val sirius = DoubleArray(3); SenviaSkyEphemeris.unitVector(101.28715533, -16.71611586, sirius)
        val polaris = DoubleArray(3); SenviaSkyEphemeris.unitVector(37.95456067, 89.26410897, polaris)
        for (r in refs) {
            val s = SenviaSkyEphemeris.snapshot(r.epochMs, lat, lon, refract = false)
            val o = DoubleArray(3)
            SenviaSkyEphemeris.mul(s.worldFromJ2000, sirius[0], sirius[1], sirius[2], o)
            check("sirius ${r.epochMs}", r.sirius, azAlt(o[0].toFloat(), o[1].toFloat(), o[2].toFloat()), 0.08)
            SenviaSkyEphemeris.mul(s.worldFromJ2000, polaris[0], polaris[1], polaris[2], o)
            check("polaris ${r.epochMs}", r.polaris, azAlt(o[0].toFloat(), o[1].toFloat(), o[2].toFloat()), 0.08)
        }
    }

    @Test fun polarisAltitudeEqualsLatitudeNearPole() {
        val s = SenviaSkyEphemeris.snapshot(1798419120000L, lat, lon, refract = false)
        // celestial pole altitude equals latitude
        val a = azAlt(s.poleWorldX, s.poleWorldY, s.poleWorldZ)
        assertEquals(lat, a[1], 0.01)
        assertEquals(0.0, abs(((a[0] + 180.0) % 360.0) - 180.0), 0.01)
    }

    @Test fun twilightCurvesAreMonotonic() {
        var prevNight = -1.0
        var alt = 30.0
        while (alt >= -30.0) {
            val n = SenviaSkyEphemeris.nightFactor(alt)
            assertTrue(n >= prevNight - 1e-9)
            prevNight = n
            alt -= 1.0
        }
        assertEquals(0.0, SenviaSkyEphemeris.nightFactor(10.0), 1e-9)
        assertEquals(1.0, SenviaSkyEphemeris.nightFactor(-30.0), 1e-9)
        assertTrue(SenviaSkyEphemeris.milkyWayVisibility(-25.0, -40.0, 0.0, 0.0) > 0.99)
        assertTrue(SenviaSkyEphemeris.milkyWayVisibility(-25.0, 50.0, 1.0, 0.0) < 0.3)
        assertTrue(SenviaSkyEphemeris.limitingMagnitude(-25.0, -40.0, 0.0, 0.0) > 6.0)
    }
}
