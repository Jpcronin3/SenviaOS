package com.senvia.workspace.grove
import kotlin.math.hypot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import com.senvia.workspace.sky.SenviaSkyEphemeris
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chronometry mode governing real-world time & astronomical sun position in Sanctuary Grove.
 */
enum class SolarChronometryMode(val label: String, val shortTag: String) {
    DIURNAL_REAL_METRICS("Time: 24h Ephemeris", "24H"),
    LIVE_WALL_CLOCK_SYNC("Time: Live Clock", "LIVE");

    fun nextMode(): SolarChronometryMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * 1. Real-World Astronomical Solar Position & Chronometer (`GroveRealWorldSolarChronometer`):
 * Anchored to real-world Bellingham, Washington Sanctuary coordinates (`48.7519 deg N`, `-122.4787 deg W`, `UTC-8` PST):
 * - Computes Spencer (1971) Fourier solar declination `delta(N)` and Equation of Time `EoT(N)` [minutes]
 * - Evaluates true solar time, hour angle `omega`, sunrise/sunset local clock hours, true solar elevation `alpha_s`
 *   (with Bennett horizon refraction), and true compass azimuth `gamma_s` (`0=N, 90=E, 180=S, 270=W`)
 * - Computes Kasten-Young (1989) optical air mass `AM` and Meinel direct normal irradiance `W/m^2`
 * - Maps directly to Sanctuary Grove 3D world space (`+X = East`, `+Y = Up`, `+Z = South`, `-Z = North`).
 */
class GroveRealWorldSolarChronometer {
    companion object {
        const val BELLINGHAM_LAT_DEG: Float = 48.7519f
        const val BELLINGHAM_LON_DEG: Float = -122.4787f
        const val STANDARD_MERIDIAN_PST_DEG: Float = -120.0f
        private val COMPASS_BEARINGS_16 = arrayOf(
            "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW",
        )
    }

    /** Default is the live wall clock: sun, Moon and stars follow the real time and the active biome's coordinates. */
    var mode: SolarChronometryMode = SolarChronometryMode.LIVE_WALL_CLOCK_SYNC
    var manualHourOffset: Float = 0.0f

    /** Observer location of the active biome (defaults to Bellingham, WA). */
    var latitudeDeg: Float = BELLINGHAM_LAT_DEG
        internal set
    var longitudeDeg: Float = BELLINGHAM_LON_DEG
        internal set

    /** UTC instant the current solar/lunar/stellar state was evaluated for (real time, or the mapped sim time). */
    var epochMs: Long = System.currentTimeMillis()
        private set

    /** Full astronomical snapshot (Sun, Moon, planets, sidereal frame) for [epochMs] at the active biome. */
    @Volatile var skySnapshot: SenviaSkyEphemeris.Snapshot? = null
        private set

    /** Stateful interior-surfaced 3-sphere / glome (`S^3`) geodesic observer orientation. */
    private val glomeState = com.senvia.workspace.sky.SenviaCelestialGlomeS3.GlomeSkyState()

    @Volatile var gatewayNeighborLatDeg: Double = Double.NaN
    @Volatile var gatewayNeighborLonDeg: Double = Double.NaN
    @Volatile var gatewayBlend01: Double = 0.0

    // Ephemeris-accurate Sun position applied on top of the Spencer-derived quantities (NaN = disabled).
    private var ovElevDeg: Float = Float.NaN
    private var ovAzDeg: Float = 0.0f

    var dayOfYear: Int = 266
        private set
    var localClockHours: Float = 10.6f
        private set
    var trueSolarTimeHours: Float = 10.5f
        private set
    var equationOfTimeMin: Float = 0.0f
        private set
    var solarDeclinationDeg: Float = 0.0f
        private set
    var sunriseClockHours: Float = 6.2f
        private set
    var sunsetClockHours: Float = 18.1f
        private set
    var dayLengthHours: Float = 11.9f
        private set

    var elevationRad: Float = 0.58f
        private set
    var elevationDeg: Float = 33.2f
        private set
    var compassAzimuthRad: Float = 2.85f
        private set
    var compassAzimuthDeg: Float = 163.0f
        private set

    var airMassOptical: Float = 1.82f
        private set
    var directNormalIrradianceWPerM2: Float = 640.0f
        private set
    var clearSkyHorizontalWPerM2: Float = 420.0f
        private set
    var sunAboveHorizon: Boolean = true
        private set

    // World-space unit vector pointing FROM Grove origin TOWARD the Sun (+X=East, +Y=Up, +Z=South, -Z=North)
    var sunWorldDirX: Float = 0.24f
        private set
    var sunWorldDirY: Float = 0.55f
        private set
    var sunWorldDirZ: Float = 0.80f
        private set

    private val arcRect = RectF()
    private val pillRect = RectF()

    fun canonicalDayOfYearForSeason(season: GroveSeason): Int = when (season) {
        GroveSeason.SPRING_BUDBREAK -> 105     // Mid-April PNW budbreak
        GroveSeason.SUMMER_CANOPY -> 173       // June summer solstice canopy
        GroveSeason.AUTUMN_ABSCISSION -> 285   // Mid-October golden maple abscission
        GroveSeason.WINTER_DORMANCY -> 342     // December 8 winter low-sun dormancy
    }

    fun advanceManualHours(deltaHours: Float) {
        manualHourOffset = (manualHourOffset + deltaHours) % 24.0f
        if (manualHourOffset < 0.0f) manualHourOffset += 24.0f
    }

    fun evaluateForDiurnalAndSeason(diurnalPhase: Float, season: GroveSeason) {
        val biome = SenviaNoaaBiomeAndWorldManager.activeBiome
        val heritage = SenviaBiomeStructuresAndWorldHeritage.findHeritageLocale(
            SenviaBiomeStructuresAndWorldHeritage.activeHeritageLocaleId,
        )
        latitudeDeg = heritage?.latDeg ?: biome.latitudeDeg
        longitudeDeg = heritage?.lonDeg ?: biome.longitudeDeg
        val lonHours = longitudeDeg.toDouble() / 15.0
        val dayMs = 86_400_000L
        val effHours: Float
        val doy: Int
        val epoch: Long
        if (mode == SolarChronometryMode.LIVE_WALL_CLOCK_SYNC) {
            // Real time: UTC instant (+ any manual hour offset) -> local mean solar clock at the biome's longitude.
            epoch = System.currentTimeMillis() + (manualHourOffset.toDouble() * 3_600_000.0).toLong()
            val localMs = epoch + (lonHours * 3_600_000.0).toLong()
            effHours = (Math.floorMod(localMs, dayMs) / 3_600_000.0).toFloat()
            val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
            cal.timeInMillis = localMs
            doy = cal.get(java.util.Calendar.DAY_OF_YEAR).coerceIn(1, 366)
        } else {
            // Accelerated sim clock: season gives the canonical day of year, diurnal phase the local mean solar time.
            val raw = diurnalPhase.coerceIn(0.0f, 1.0f) * 24.0f
            var eff = (raw + manualHourOffset) % 24.0f
            if (eff < 0.0f) eff += 24.0f
            effHours = eff
            doy = canonicalDayOfYearForSeason(season)
            val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
            cal.set(cal.get(java.util.Calendar.YEAR), java.util.Calendar.JANUARY, 1, 0, 0, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            epoch = cal.timeInMillis + (doy - 1) * dayMs + ((effHours - lonHours) * 3_600_000.0).toLong()
        }
        epochMs = epoch
        val rawSnap = SenviaSkyEphemeris.snapshot(epoch, latitudeDeg.toDouble(), longitudeDeg.toDouble())
        val snap = glomeState.updateAndApply(rawSnap, gatewayNeighborLatDeg, gatewayNeighborLonDeg, gatewayBlend01)
        skySnapshot = snap
        ovElevDeg = snap.sun.altDeg
        ovAzDeg = snap.sun.azDeg
        evaluateAtClockAndDay(effHours, doy, longitudeDeg)
        ovElevDeg = Float.NaN
    }

    fun evaluateAtClockAndDay(clockHoursIn: Float, doyIn: Int, tzMeridianDeg: Float = STANDARD_MERIDIAN_PST_DEG) {
        dayOfYear = doyIn.coerceIn(1, 366)
        localClockHours = ((clockHoursIn % 24.0f) + 24.0f) % 24.0f

        val twoPi = (2.0 * PI).toFloat()
        val degToRad = (PI / 180.0).toFloat()
        val radToDeg = (180.0 / PI).toFloat()
        val latRad = latitudeDeg * degToRad

        // Fractional year gamma [radians]
        val gamma = (twoPi / 365.0f) * ((dayOfYear - 1).toFloat() + (localClockHours - 12.0f) / 24.0f)
        val c1 = cos(gamma); val s1 = sin(gamma)
        val c2 = cos(2.0f * gamma); val s2 = sin(2.0f * gamma)
        val c3 = cos(3.0f * gamma); val s3 = sin(3.0f * gamma)

        // Spencer (1971) Equation of Time [minutes] & Solar Declination [radians]
        equationOfTimeMin = 229.18f * (
            0.000075f + 0.001868f * c1 - 0.032077f * s1 - 0.014615f * c2 - 0.040849f * s2
            )
        val declRad = (
            0.006918f - 0.399912f * c1 + 0.070257f * s1 -
                0.006758f * c2 + 0.000907f * s2 -
                0.002697f * c3 + 0.001480f * s3
            ).coerceIn(-0.4102f, 0.4102f)
        solarDeclinationDeg = declRad * radToDeg

        // Longitude + EoT solar time offset [minutes]
        val timeOffsetMin = 4.0f * (longitudeDeg - tzMeridianDeg) + equationOfTimeMin
        var tstHours = (localClockHours + timeOffsetMin / 60.0f) % 24.0f
        if (tstHours < 0.0f) tstHours += 24.0f
        trueSolarTimeHours = tstHours

        // Exact astronomical sunrise & sunset hour angle (including -0.833 deg solar limb + horizon refraction)
        val zenHorizonRad = 90.833f * degToRad
        val cosH0 = (
            (cos(zenHorizonRad) - sin(latRad) * sin(declRad)) /
                (cos(latRad) * cos(declRad)).coerceAtLeast(1.0e-4f)
            ).coerceIn(-0.999f, 0.999f)
        val halfDayHours = (acos(cosH0) * radToDeg) / 15.0f
        val solarNoonClock = 12.0f - (timeOffsetMin / 60.0f)
        sunriseClockHours = (solarNoonClock - halfDayHours).coerceIn(0.0f, 23.9f)
        sunsetClockHours = (solarNoonClock + halfDayHours).coerceIn(0.1f, 23.99f)
        dayLengthHours = (sunsetClockHours - sunriseClockHours).coerceAtLeast(1.0f)

        // True solar hour angle omega (negative morning East, 0 solar noon South, positive afternoon West)
        val hourAngleDeg = (trueSolarTimeHours - 12.0f) * 15.0f
        val hourAngleRad = hourAngleDeg * degToRad

        val sinEl = (
            sin(latRad) * sin(declRad) + cos(latRad) * cos(declRad) * cos(hourAngleRad)
            ).coerceIn(-1.0f, 1.0f)
        val geomElDeg = asin(sinEl) * radToDeg

        // Bennett atmospheric refraction near horizon
        val refractDeg = if (geomElDeg > -0.85f && geomElDeg < 85.0f) {
            val hArg = (geomElDeg + 10.3f / (geomElDeg + 5.11f)) * degToRad
            (1.02f / (60.0f * max(0.04f, sin(hArg) / cos(hArg).coerceAtLeast(0.02f)))).coerceIn(0.0f, 0.58f)
        } else 0.0f

        elevationDeg = geomElDeg + refractDeg
        elevationRad = elevationDeg * degToRad
        sunAboveHorizon = elevationDeg > -0.25f

        // Compass azimuth gamma_s in [0, 360): 0 = True North (-Z), 90 = East (+X), 180 = South (+Z), 270 = West (-X)
        val cosElGeom = cos(geomElDeg * degToRad).coerceAtLeast(1.0e-4f)
        val sinAz = (-cos(declRad) * sin(hourAngleRad) / cosElGeom).coerceIn(-1.0f, 1.0f)
        val cosAz = ((sin(declRad) - sin(latRad) * sinEl) / (cos(latRad) * cosElGeom).coerceAtLeast(1.0e-4f)).coerceIn(-1.0f, 1.0f)
        var azRad = atan2(sinAz, cosAz)
        if (azRad < 0.0f) azRad += twoPi
        compassAzimuthRad = azRad
        compassAzimuthDeg = (azRad * radToDeg) % 360.0f

        // Replace the analytic (Spencer) Sun position by the ephemeris-accurate one when available (same instant/site)
        if (!ovElevDeg.isNaN()) {
            elevationDeg = ovElevDeg
            elevationRad = ovElevDeg * degToRad
            sunAboveHorizon = elevationDeg > -0.25f
            compassAzimuthDeg = ovAzDeg
            compassAzimuthRad = ovAzDeg * degToRad
        }

        if (sunAboveHorizon) {
            val effElDeg = elevationDeg.coerceAtLeast(0.35f)
            val effElRad = effElDeg * degToRad
            // Kasten-Young (1989) Optical Air Mass & Meinel Direct Normal Irradiance
            airMassOptical = (
                1.0f / (sin(effElRad) + 0.50572f * (effElDeg + 6.07995f).pow(-1.6364f))
                ).coerceIn(1.0f, 38.0f)
            directNormalIrradianceWPerM2 = (1361.0f * 0.70f.pow(airMassOptical.pow(0.678f))).coerceIn(45.0f, 1060.0f)
            clearSkyHorizontalWPerM2 = (directNormalIrradianceWPerM2 * sin(effElRad) + 58.0f).coerceIn(58.0f, 920.0f)

            val cosEl = cos(effElRad)
            sunWorldDirX = cosEl * sin(compassAzimuthRad)
            sunWorldDirY = sin(effElRad).coerceAtLeast(0.04f)
            sunWorldDirZ = -cosEl * cos(compassAzimuthRad)
        } else {
            airMassOptical = 38.0f
            directNormalIrradianceWPerM2 = 0.0f
            // Civil/nautical twilight vs nocturnal starlight/lunar glow
            clearSkyHorizontalWPerM2 = if (elevationDeg > -12.0f) (48.0f + (elevationDeg + 12.0f) * 2.8f) else 28.0f
            // Nocturnal light: the real Moon when it is above the horizon, otherwise a dim overhead starlight vector
            val snapNow = skySnapshot
            if (snapNow != null && snapNow.moon.altDeg > 1.0f && ovElevDeg.isFinite()) {
                sunWorldDirX = snapNow.moon.worldX
                sunWorldDirY = snapNow.moon.worldY.coerceAtLeast(0.05f)
                sunWorldDirZ = snapNow.moon.worldZ
                val moonLight = (snapNow.moonPhase.illuminated.toFloat() * sin(snapNow.moon.altDeg * degToRad)).coerceIn(0.0f, 1.0f)
                clearSkyHorizontalWPerM2 += 34.0f * moonLight
            } else {
                val moonAz = (compassAzimuthRad + PI.toFloat()) % twoPi
                val moonEl = 0.48f
                sunWorldDirX = cos(moonEl) * sin(moonAz)
                sunWorldDirY = sin(moonEl)
                sunWorldDirZ = -cos(moonEl) * cos(moonAz)
            }
        }

        val nLen = sqrt(sunWorldDirX * sunWorldDirX + sunWorldDirY * sunWorldDirY + sunWorldDirZ * sunWorldDirZ).coerceAtLeast(1.0e-4f)
        sunWorldDirX /= nLen
        sunWorldDirY /= nLen
        sunWorldDirZ /= nLen
    }

    fun cardinalBearing(): String {
        val idx = (((compassAzimuthDeg + 11.25f) / 22.5f).toInt()) and 15
        return COMPASS_BEARINGS_16[idx]
    }

    fun formatClockTime(hours: Float = localClockHours): String {
        val wrapped = ((hours % 24.0f) + 24.0f) % 24.0f
        val hh = wrapped.toInt().coerceIn(0, 23)
        val mm = ((wrapped - hh.toFloat()) * 60.0f).toInt().coerceIn(0, 59)
        return String.format(Locale.US, "%02d:%02d", hh, mm)
    }

    fun dayPhaseLabel(): String = when {
        !sunAboveHorizon && elevationDeg > -6.5f && localClockHours < 12.0f -> "CIVIL DAWN"
        !sunAboveHorizon && elevationDeg > -6.5f -> "CIVIL DUSK"
        !sunAboveHorizon -> "NIGHT"
        localClockHours < sunriseClockHours + 1.6f -> "GOLDEN MORNING"
        abs(trueSolarTimeHours - 12.0f) < 1.1f -> "SOLAR NOON"
        localClockHours > sunsetClockHours - 1.6f -> "GOLDEN HOUR"
        else -> "DAYLIGHT"
    }

    fun formatTelemetryLine(): String = String.format(
        Locale.US,
        "%s [%s DOY %d] %s • Sun Az=%.1f° (%s) El=%+.1f° • AM=%.2f DNI=%.0fW/m² • Rise %s Set %s (EoT %+.1fm)",
        formatClockTime(localClockHours),
        mode.shortTag,
        dayOfYear,
        dayPhaseLabel(),
        compassAzimuthDeg,
        cardinalBearing(),
        elevationDeg,
        airMassOptical,
        directNormalIrradianceWPerM2,
        formatClockTime(sunriseClockHours),
        formatClockTime(sunsetClockHours),
        equationOfTimeMin,
    )

    /**
     * Draws a compact Real-World Astronomical Sun-Arc, Local Clock & Psychrometric Fog HUD card on the viewport.
     */
    fun drawSolarChronometerCompassHud(
        canvas: Canvas,
        fog: GrovePsychrometricFogEngine,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        textPaint: Paint,
    ) {
        val left = 12.0f * d
        val top = 40.0f * d
        val cardW = 248.0f * d
        val cardH = 38.0f * d
        pillRect.set(left, top, left + cardW, top + cardH)

        fillPaint.shader = null
        fillPaint.colorFilter = null
        fillPaint.color = 0xAA08171D.toInt()
        canvas.drawRoundRect(pillRect, 8.0f * d, 8.0f * d, fillPaint)

        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 1.0f * d
        linePaint.color = 0x774DD0E1
        canvas.drawRoundRect(pillRect, 8.0f * d, 8.0f * d, linePaint)

        // Mini East -> South -> West Solar Horizon Arc on left side of card
        val arcCx = left + 24.0f * d
        val arcCy = top + 28.0f * d
        val arcR = 15.0f * d
        arcRect.set(arcCx - arcR, arcCy - arcR, arcCx + arcR, arcCy + arcR)

        linePaint.color = 0x5590CAF9
        linePaint.strokeWidth = 1.1f * d
        canvas.drawLine(arcCx - arcR - 3.0f * d, arcCy, arcCx + arcR + 3.0f * d, arcCy, linePaint)
        canvas.drawArc(arcRect, 180.0f, 180.0f, false, linePaint)

        val dayProg = ((localClockHours - sunriseClockHours) / dayLengthHours.coerceAtLeast(1.0f)).coerceIn(0.0f, 1.0f)
        val dotAng = PI.toFloat() * (1.0f - dayProg)
        val dotX = if (sunAboveHorizon) (arcCx + cos(dotAng) * arcR) else (arcCx + cos(PI.toFloat() * 0.5f) * arcR * 0.45f)
        val dotY = if (sunAboveHorizon) (arcCy - sin(dotAng) * arcR) else (arcCy + 4.5f * d)
        fillPaint.color = if (sunAboveHorizon) 0xFFFFD54F.toInt() else 0xFF90CAF9.toInt()
        canvas.drawCircle(dotX, dotY, 3.2f * d, fillPaint)

        textPaint.color = 0xEEFFF3D1.toInt()
        val row1 = String.format(
            Locale.US,
            "%s %s • Az %.0f° %s El %+.1f° • %.0fW/m²",
            formatClockTime(localClockHours),
            dayPhaseLabel(),
            compassAzimuthDeg,
            cardinalBearing(),
            elevationDeg,
            clearSkyHorizontalWPerM2,
        )
        canvas.drawText(row1, left + 46.0f * d, top + 15.0f * d, textPaint)

        textPaint.color = 0xCC9EE8EF.toInt()
        val row2 = String.format(
            Locale.US,
            "Rise %s Set %s • Fog %.0f%% (RH %.0f%% Tdew %.1f°C Vis %.0fm)",
            formatClockTime(sunriseClockHours),
            formatClockTime(sunsetClockHours),
            fog.fogDensityNorm * 100.0f,
            fog.meanRelativeHumidity * 100.0f,
            fog.meanDewPointC,
            fog.meteorologicalVisibilityM,
        )
        canvas.drawText(row2, left + 46.0f * d, top + 29.5f * d, textPaint)
    }
}

/**
 * 2. 3D Circular-Extrusion Animal Skin Mesh with Curved Splined Depressions (`AnimalSkinExtrusionMesh`):
 * - Shapes every animal's outer skin as a true 3D circular cross-section extruded along a smooth Catmull-Rom spline
 *   through the articulated 3D world skeleton chain (axial spine/neck/head, 4 limbs, tail, avian torso, and serpent spine).
 * - Carves biologically grounded **curved splined depressions** `D(u, phi)` into the circular extrusion radius field:
 *     1) Median dorsal vertebral/spinous groove (`phi ~ +pi/2`) flanked by epaxial muscle ridges,
 *     2) Curved C-spline sub-lumbar / inguinal flank hollow (`u in [0.18..0.46]`) between ribcage arch and pelvic haunch,
 *     3) Curved scapular-triceps / jugular neck sulcus (`u in [0.50..0.78]`),
 *     4) Distal limb inter-muscular calcaneal/Achilles & cannon flexor tendon grooves!
 * - Dynamically couples Hill muscle activation under the skin so contracting muscle bellies swell smoothly while
 *   deepening adjacent inter-muscular spline depressions, wrapped via `Canvas.drawBitmapMesh` with real sun/lantern shading.
 */
/**
 * Articulated Open-Source CC0 1.0 3D Triangulated Fauna Mesh Engine (`GroveCc0ArticulatedFaunaMeshes`).
 *
 * Replaces 2D/billboarded circular pipe extrusions with genuine 3D triangulated open-source CC0 1.0
 * animal meshes deformed in real time via 2-bone Linear Blend Skinning (LBS) over `AnimalStructuralGraph`:
 *   - Cascade Red Fox (`vulpes`): Low-Poly Fox by PixelMannen (CC0 1.0, https://opengameart.org/content/fox-and-shiba),
 *     576 triangles including a 214-triangle 3D volumetric multi-faceted russet + snow-white-tipped bushy tail
 *     articulated smoothly across `caudal_tail_1..3` (`bones 17..19`).
 *   - Black-Tailed Deer (`odocoileus`): Deer by kernelCAD Catalog (CC0 1.0, https://kernelcad.com/catalog/characters/deer/), 672 triangles.
 *   - Meadow Cottontail Rabbit (`sylvilagus`): Rabbit by kernelCAD Catalog (CC0 1.0, https://kernelcad.com/catalog/characters/rabbit/), 400 triangles.
 *   - Western Pond Turtle (`actinemys`): Tortoise by kernelCAD Catalog (CC0 1.0, https://kernelcad.com/catalog/characters/turtle/), 332 triangles.
 *   - Great Blue Heron (`ardea`): Adapted from Duck by kernelCAD Catalog (CC0 1.0, https://kernelcad.com/catalog/characters/duck/), 272 triangles.
 *   - Sanctuary Raven (`corvus`): Adapted from Owl by kernelCAD Catalog (CC0 1.0, https://kernelcad.com/catalog/characters/owl/), 500 triangles.
 *   - Pacific Tree Frog (`pseudacris`): Frog by kernelCAD Catalog (CC0 1.0, https://kernelcad.com/catalog/characters/frog/), 496 triangles.
 */
class CompiledCc0LbsMesh(
    val speciesTag: String,
    val attributionLine: String,
    val sourceUrl: String,
    val vertCount: Int,
    val triCount: Int,
    val paletteArgb: IntArray,
    val boneA: IntArray,
    val boneB: IntArray,
    val weightA01: FloatArray,
    val vertFlags: IntArray,
    val utA: FloatArray,
    val unA: FloatArray,
    val urA: FloatArray,
    val utB: FloatArray,
    val unB: FloatArray,
    val urB: FloatArray,
    val triI0: IntArray,
    val triI1: IntArray,
    val triI2: IntArray,
    val triPalIdx: IntArray,
    val triPartFlag: IntArray,
)

object GroveCc0ArticulatedFaunaMeshes {

    private val FOX_PIXELMANNEN_CC0_B64: String by lazy {
        arrayOf(
            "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",
            "AAAAAwAMAAQAAAAUAAMABQAAAAoABgAIAAAACQAFAAYAAAAVAAkACgAAAAUABAAGAAAAMAAvADEAAAAEAAwACwAAABkAHAAyAAAALQAzAC4A",
            "AAA0ABcAAgAAACoAGgAZAAAAMgAcAB0AAAAPAC4AIAAAADUAJwApAAAAJQAkADYAAAApACgAJQAAADYANQApAAAAJQA2ACkAAAA3AAIAAQAA",
            "AC8AMAA4AAAAOAAtAC8AAAADADkAOgAAADsACAA8AAAAPQA+ADsAAAA6ADsAPwAAAEAAPwBBAAAAQgBDAEQAAABFAEYARwAAABQAPQA5AAAA",
            "FAAVAD0AAAAWAAMAQAAAAEgAAgBJAAAAHAAbAEoAAABKAEsAHAAAAAEAHgBMAAAATAA3AAEAAAA3AE0ASQAAAE4ATwBQAAAAUQBSACQAAABT",
            "AFIAUQAAACcAVABVAAAAVQBSAFMAAABWAFcAWAAAAEkAAgA3AAAALQBZAFoAAAADADoAQAAAABQAOQADAAAAPgAIADsAAAA9ADsAOQAAABUA",
            "PgA9AAAAOQA7ADoAAABbAFwAWQAAADoAPwBAAAAASwBdABwAAAAtAFoAMwAAAF4AAgBIAAAAVgBLAEoAAABdADcATAAAAEQATgBaAAAANQBU",
            "ACcAAABSADYAJAAAAFQAUgBVAAAANgBUADUAAABSAFQANgAAAFkALQA4AAAAOABbAFkAAAAPAA4ALwAAAC8ALgAPAAAAIAAiABAAAAAQAA8A",
            "IAAAAEQAWgBZAAAAWQBCAEQAAAAhACAALgAAAC4AMwAhAAAAUAAzAFoAAABaAE4AUAAAAE4ARABDAAAAQwBPAE4AAABYAF8ASwAAAEsAVgBY",
            "AAAAMwBKABsAAABKADMAVwAAAFcAVgBKAAAAKwAqABkAAAAZAGAAKwAAADMAGwAaAAAAGgAqACwAAAAsADMAGgAAABwAHgAdAAAAHABMAB4A",
            "AAAcAF0ATAAAAAAAMgAdAAAAXABbAEAAAABAAEEAXAAAAFsAOAAWAAAAFgBAAFsAAAAxAA0ADAAAAAwAMAAxAAAAMAAMABYAAAAWADgAMAAA",
            "ADQAAgBhAQAAYgA0AGEBAAAsACsAYwEAAGMAZAAsAQAAZQBmAGcBAABnAGgAZQEAAGkAagBrAQAAaABsAGoBAABqABcANAEAACwAZABtAQAA",
            "bgBvAHABAABxAG4AcgEAAHMAcgB0AQAADQBzABIBAAB0AHUAdgEAAHIAcAB1AQAACwASAAYBAABzAHQAEwEAABIAEQB3AQAABwB4AAgBAAAG",
            "AHcABwEAADEAeQANAQAAEgBzABMBAAB0ABEAEwEAAGsANABiAQAAbABgAHoBAABiAGEAewEAABEAdgB3AQAAfAB9AH4BAAB/AGgAaQEAAIAA",
            "aQCBAQAAagBsAIIBAABgABkAgwEAABcAagCEAQAAGAAXAIUBAACGAIcAiAEAAIkAigCLAQAAgwAyAIoBAACMAI0AjgEAAI8AkACJAQAAegCD",
            "AJEBAACCAHoAkQEAAIsAjwCJAQAAbQCSAJMBAAAiAJQAlQEAAFkAlgCXAQAAlwCYAFkBAAAzACwAlAEAAJQAbQCVAQAAmQCaAJsBAABiAJwA",
            "nQEAAJ4AnwCgAQAAoAChAJ4BAACiAJwAJgEAAHsAowAkAQAAnAB7ACMBAACkAKIAKAEAACcApAAoAQAAgwAZADIBAABlAGgAfwEAAJoAaQBr",
            "AQAAgQBpAJoBAABpAGgAagEAAG4AfgBvAQAAawBqADQBAAByAG4AcAEAAKUAcQByAQAAlAAsAG0BAAALAA0AEgEAAHQAcgB1AQAAdwB2AHgB",
            "AAAGABIAdwEAAAcAdwB4AQAAbQBkAJIBAACmAC8ADgEAAGMApwBkAQAAmQCBAJoBAACCAGwAegEAAJwAYgB7AQAAEQB0AHYBAACoAHwAfgEA",
            "AIAAfwBpAQAAhABqAIIBAABnAKkAaAEAAHoAYACDAQAAhQAXAIQBAAAfABgAhQEAAIoAMgCLAQAAIQAzAJQBAACTAJIAqgEAAKQAmQCiAQAA",
            "ewBhAKMBAAAnAJkApAEAAKIAmQCbAQAAKACiACYBAAAjAHsAJAEAACYAnAAjAQAAXgBhAAIBAACrAGEAXgEAAKwArQBYAQAAWABXAKwBAACu",
            "AK8AZgEAAGYAZQCuAQAAsACxAJYBAACWALIAsAEAALMAngC0AQAArgC0ALUBAAC0AF4ASAEAAFcAtgCsAQAAtwBwAG8BAACyALgAtwEAALkA",
            "ugC4AQAAcQClAHkBAAB5ALsAcQEAAEEARwC5AQAAugB2AHUBAAC4AHUAcAEAAD8AOwBHAQAAuQBGALoBAABHALwARQEAADwACAB4AQAAOwA8",
            "ALwBAABcAEEAvQEAAEcARgC5AQAAugBGAEUBAACeAKsAXgEAALUAvgBfAQAAqwC/AGEBAABFALwAdgEAAMAAfgB9AQAAfwCzAK4BAACAAIEA",
            "swEAALQAwQC1AQAAXwDCAEsBAABIAMMAtAEAAEkAxABIAQAAxQDGAMcBAADCAMgAXQEAAMkAygDLAQAAzADNAM4BAAC+AM8AwgEAAMEAzwC+",
            "AQAA0ADNAMwBAAC2ANEA0gEAAE8A0wDUAQAAMwDUAFcBAADUANMAtgEAAJkA1QCgAQAAoQDWAKsBAACdAJwAogEAAKIAmwCdAQAA1QBTANYB",
            "AAC/ACQAowEAANYAUQC/AQAA1wBVANUBAAAnAFUA1wEAAMIAXQBLAQAAZQB/AK4BAACfAJ4AswEAAIEAnwCzAQAAswC0AK4BAAC3AG8AfgEA",
            "AJ4AXgC0AQAAuABwALcBAAC4ALIA2AEAANQAtgBXAQAAPwBHAEEBAAC6AHUAuAEAALwAeAB2AQAAOwC8AEcBAAA8AHgAvAEAALYA0gCsAQAA",
            "mABCAFkBAACtAKwA2QEAAJkAnwCBAQAAwQC+ALUBAADWAL8AqwEAAEUAdgC6AQAAfgDAANoBAACAALMAfwEAAMMAwQC0AQAArwCuANsBAAC+",
            "AMIAXwEAAMQAwwBIAQAATQDEAEkBAADIAM0A0AEAANQAMwBQAQAA0QDcANIBAADXANUAmQEAAL8AowBhAQAAJwDXAJkBAAChAKAA1QEAANUA",
            "1gChAQAAVQBTANUBAABRACQAvwEAAFMAUQDWAQAAjwCLADIBAAAyAAAAjwEAAMAA2wDdAQAA3QDeAMABAABkAKcA3wEAAN8A4ABkAQAArADS",
            "ALEBAADeAN0A2QEAANkArADeAQAAfADgAN8BAADfAKkAfAEAAC8ApgDhAQAA4QC7AC8BAADSANwAlwEAAEIAmADiAQAA4gBDAEIBAAAOABAA",
            "4wEAAOMApgAOAQAApgDjAKoBAACqAOEApgEAAJgAlwDcAQAA3ADiAJgBAAAiACEAlAEAAE8A1ABQAQAAkgDhAKoBAADhAJIA5AEAAOQAuwDh",
            "AQAA5QBxALsBAAC7AOQA5QEAAOQAZADgAQAA4ADlAOQBAACoAOUA4AEAAOAAfACoAQAA2gCwALIBAACyALcA2gEAAJYAsQDSAQAA0gCXAJYB",
            "AABkAOQAkgEAANoAwADeAQAA3gCwANoBAAC3AH4A2gEAAG4AqAB+AQAAqABuAHEBAABxAOUAqAEAALAA3gCsAQAArACxALABAACNAIwAHwEA",
            "AB8AhQCNAQAAkACPAAABAAAAAB8AkAEAAIcAhgCFAQAAhQCEAIcBAADHAMMAxAEAAMQAxQDHAQAAywDEAE0BAABNAMkAywEAAMMA5gDBAQAA",
            "hACCAOcBAADMADcAXQEAAF0A0ADMAQAAzgBNADcBAAA3AMwAzgEAAF0AyADQAQAAawCdAJsBAACbAJoAawEAAJ8AmQCgAQAAngChAKsBAABr",
            "AGIAnQEAAH0AZgCvAQAAfQBnAGYBAACpAGcAfQEAAH0AfACpAQAAqQDfAGwBAABsAGgAqQEAAKcAYwBgAQAAYABsAKcBAABsAN8ApwEAAGAA",
            "YwArAQAAtQDZAN0BAADbAMAAfQEAAH0ArwDbAQAA2wCuALUBAAC1AN0A2wEAAF8AWACtAQAA2QC1AF8BAABfAK0A2QEAALIAlgC9AQAAvQDY",
            "ALIBAAClAHMADQEAAA0AeQClAQAAeQAxAC8BAAAvALsAeQEAAL0AlgBZAQAAWQBcAL0BAADYAL0AQQEAAEEAuQDYAQAAcwClAHIBAAC5ALgA",
            "2AEAAOcAkQDoAgAAigCJAOkCAADnAOgA6gIAAOsA6gDsAgAAiQCOAOsCAADoAIoA7QIAAIgA5wDqAgAAjgCIAOoCAADuAOkA7wIAAO4A7wDw",
            "AgAA6wDsAPACAADsAOoA8QIAAOoA8gDxAgAA8gDtAO4CAACVAJMA8wIAAJUA9AD1AgAA9gD3APgCAAD5APoA+wIAAPoA/AD7AgAAkwCqAP0C",
            "AAD+APsA/wIAAP8BAAEBAgAA+wD0AP8CAAD0AQIBAAIAAQMA+AEEAgAA+AD7AP4CAAECAQMBAQIAAI0AhQCGAgAAkQCDAIoCAACQAB8AjAIA",
            "AOgAkQCKAgAA5wCCAJECAADtAIoA6QIAAOoA6ADyAgAA6QCJAOsCAADyAOgA7QIAAOsAjgDqAgAA7wDpAOsCAADxAO4A8AIAAOsA8ADvAgAA",
            "8ADsAPECAADuAO0A6QIAAPEA8gDuAgAAlQBtAJMCAADzAJMBAgIAAPwAIgD1AgAA/QCqAPYCAAD3AOMA+QIAAPQAlQDzAgABAgCTAQMCAAEA",
            "AQIBAQIAAPQA8wECAgAA/gD/AQQCAAEEAP8BAQIAAP8A9AEAAgABAQEDAQQCAAEEAPgA/gIAAOYBBQDPAgAAyAEGAM0CAADmAQcBBQIAAQgB",
            "CQEHAgAAzQEIAMoCAAEFAQoAyAIAAMYBBwDmAgAAygEHAMYCAAELAQwBBgIAAQsBDQEMAgABCAENAQkCAAEJAQ4BBwIAAQcBDgEPAgABDwEL",
            "AQoCAADTARAA0QIAAREBEgDTAgABEwEUARUCAAEWARcBGAIAARgBFwEZAgAA0QEaARsCAAEcAR0BFwIAAR0BHgEfAgABFwEdARICAAESAR8B",
            "IAIAARoBIQEUAgABFAEcARcCAAEgAR4BGgIAAMsAxQDEAgAAzwDIAMICAADOAMkATQIAAQUAyADPAgAA5gDPAMECAAEKAQYAyAIAAQcBDwEF",
            "AgABBgEIAM0CAAEPAQoBBQIAAQgBBwDKAgABDAEIAQYCAAEOAQ0BCwIAAQgBDAENAgABDQEOAQkCAAELAQYBCgIAAQ4BCwEPAgAA0wDRALYC",
            "AAEQASAA0QIAARkBEQBPAgABGwETANwCAAEVARYA4gIAARIBEADTAgABIAEaANECAAEfAR4BIAIAARIBIAEQAgABHAEhAR0CAAEhAR4BHQIA",
            "AR0BHwESAgABHgEhARoCAAEhARwBFAIAAPYA+AEDAgABAwD9APYCAAERARkBFwIAARcBEgERAgABFgEVARQCAAEUARcBFgIAAPcA9gCqAgAA",
            "qgDjAPcCAAD5APsA+AIAAPgA9wD5AgAA9QD0APsCAAD7APwA9QIAARgAQwDiAgAA4gEWARgCAAEZAE8AQwIAAEMBGAEZAgAA+gD5AOMCAADj",
            "ABAA+gIAAPwA+gAQAgAAEAAiAPwCAAEVAOIA3AIAANwBEwEVAgABEwEbARoCAAEaARQBEwIAAQMAkwD9AgAAIgCVAPUCAABPAREA0wIAANwA",
            "0QEbAgAAyQDOAM0CAADNAMoAyQIAAIwAjgCJAgAAiQCQAIwCAACGAIgAjgIAAI4AjQCGAgAAxQDLAMoCAADKAMYAxQIAAMcA5gDDAgAAxgDm",
            "AMcCAACHAIQA5wIAAIgAhwDnAgAACgAIABUDAAA+ABUACAMA"
        ).joinToString("")
    }

    private val DEER_KERNELCAD_CC0_B64: String by lazy {
        arrayOf(
            "Q0MwTQGAAqAFAPLl0SMgHqdoPd/OpzIqJwIBmAAGqP0vANkPjf0lANkAAZsA/w39RQDZ92L9WwDZAAGbAP8N/UX/J/di/Vv/JwIBmAAGqP0v",
            "/ycPjf0l/ycAAZ0A/w39bAEA92j9gwEAAgGZAAar/VYBAA+T/UwBAAABogD/Df27AQD3dP3RAQACAZ4ABrD9pQEAD5/9mwEAAAGmAP8N/eIA",
            "2fd6/fkA2QIBogAGs/3MANkPpf3CANkCAaIABrP9zP8nD6X9wv8nAAGmAP8N/eL/J/d6/fn/JwIBngAGsP2l/wAPn/2b/wAAAaIA/w39u/8A",
            "93T90f8AAgGZAAar/Vb/AA+T/Uz/AAABnQD/Df1s/wD3aP2D/wAEBP8ABx8AFgA7Bx8AFgA7BAT/AAbxAFr/xQbxAFr/xQQE/wAHHwAW/8UH",
            "HwAW/8UEBP8ABvEAWgA7BvEAWgA7BAT/AAeMAGAAOweMAGAAOwQE/wAHuwAcADsHuwAcADsEBP8AB7sAHP/FB7sAHP/FBAT/AAeMAGD/xQeM",
            "AGD/xQQE/wAHdP/TADEHdP/TADEEBP8ABQf/uQA7BQf/uQA7BAT/AAUH/7n/xQUH/7n/xQQE/wAHdP/T/88HdP/T/88EBP8AB1r/+gBZB1r/",
            "+gBZBAT/AATm/+kAbATm/+kAbAQE/wAHJQBIAFkHJQBIAFkEBP8ABKQASgBsBKQASgBsBAT/AAcLAG8AMQcLAG8AMQQE/wAEgwB7ADsEgwB7",
            "ADsEBP8ABwsAb//PBwsAb//PBAT/AASDAHv/xQSDAHv/xQQE/wAEpABK/5QEpABK/5QEBP8AByUASP+nByUASP+nBAT/AATm/+n/lATm/+n/",
            "lAQE/wAHWv/6/6cHWv/6/6cEBP8A/sUAqv+a/sUAqv+aBAT/AP6kANv/U/6kANv/UwQE/wD+xQCq/1P+xQCq/1MEBP8A/qQA2/+a/qQA2/+a",
            "BAT/AP+NAOX/mv+NAOX/mgQE/wD/rgC0/5r/rgC0/5oEBP8A/64AtP9T/64AtP9TBAT/AP+NAOX/U/+NAOX/UwQE/wD59QFC/kX59QFC/kUE",
            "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",
            "FQEKALH8FQEKALEEBP8A+20A/gCx+20A/gCxBAT/APttAP7/T/ttAP7/TwQE/wD8dgER/0/8dgER/08EBP8A/FEBQ/9P/FEBQ/9PBAT/APwV",
            "AQr/T/wVAQr/TwQE/wD7VAEj/0/7VAEj/08EBP8A/HABDv9I/HABDv9IBAT/APyvAS7/jvyvAS7/jgQE/wD7RwIi/v37RwIi/v0EBP8A+2QC",
            "N/8h+2QCN/8hBAT/APoYAv/+jPoYAv/+jAQE/wD7DwJx/v/7DwJx/v8EBP8A+i8DAf6g+i8DAf6gBAT/APonAwf+nfonAwf+nQQE/wD6RgMH",
            "/rb6RgMH/rYEBP8A+xcCdf8H+xcCdf8HBAT/APpLAxn+xPpLAxn+xAQE/wD6PgMS/rb6PgMS/rYEBP8A+zECH/8v+zECH/8vBAT/APqGAjr/",
            "LPqGAjr/LAQE/wD6AwMO/s36AwMO/s0EBP8A+ggDFv7J+ggDFv7JBAT/APmgAxD+0vmgAxD+0gQE/wD5XAMO/tb5XAMO/tYEBP8A+aADEf7R",
            "+aADEf7RBAT/APtHAQH/XvtHAQH/XgQE/wD7YQEP/3z7YQEP/3wEBP8A+SoC9P6e+SoC9P6eBAT/APtpAQP/XPtpAQP/XAQE/wD5jgMP/s/5",
            "jgMP/s8EBP8A+ecC/v6U+ecC/v6UBAT/APmbAvv+h/mbAvv+hwQE/wD6agME/qr6agME/qoEBP8A+hgD1P5k+hgD1P5kBAT/APmzA+f+Tfmz",
            "A+f+TQQE/wD6IgPW/mX6IgPW/mUEBP8A+lQEqf42+lQEqf42BAT/APm6BC3+O/m6BC3+OwQE/wD5xgSj/h75xgSj/h4EBP8A+cIEK/49+cIE",
            "K/49BAT/APnaAxL+3PnaAxL+3AQE/wD6HgP2/n/6HgP2/n8EBP8A+hUD+f6B+hUD+f6BBAT/APobA/v+f/obA/v+fwQE/wD58QSz/lj58QSz",
            "/lgEBP8A/VIDc/8X/VIDc/8XBAT/AP1HA3P/Nv1HA3P/NgQE/wD9wQNl/xn9wQNl/xkEBP8A/bYDZP84/bYDZP84BAT/APkLAwn+ufkLAwn+",
            "uQQE/wD5ZwPo/oH5ZwPo/oEEBP8A+ZoD8/6H+ZoD8/6HBAT/APlSA//+dvlSA//+dgQE/wD5YwSt/kD5YwSt/kAEBP8A+W8Dzf5r+W8Dzf5r",
            "BAT/APlrA87+bPlrA87+bAQE/wD5SQQG/m35SQQG/m0EBP8A+WsDzP5r+WsDzP5rBAT/APojA9T+Y/ojA9T+YwQE/wD43ASW/X/43ASW/X8E",
            "BP8A+HEEkf2D+HEEkf2DBAT/APjZBKv9kPjZBKv9kAQE/wD4bgSn/ZX4bgSn/ZUEBP8A+h4D+f6B+h4D+f6BBAT/APlmA/H+iflmA/H+iQQE",
            "/wAAoP/FAFkAoP/FAFkEBP8A/Ab/pwBU/Ab/pwBUBAT/APwG/6f/rPwG/6f/rAQE/wAAoP/F/6cAoP/F/6cEBP8AAGUAHACxAGUAHACxBAT/",
            "APvO//kAp/vO//kApwQE/wD/4QDeALH/4QDeALEEBP8A+0MAxQCn+0MAxQCnBAT/AP+lATYAWf+lATYAWQQE/wD7CwEYAFT7CwEYAFQEBP8A",
            "/6UBNv+n/6UBNv+nBAT/APsLARj/rPsLARj/rAQE/wD7QwDF/1n7QwDF/1kEBP8A/+EA3v9P/+EA3v9PBAT/APvO//n/WfvO//n/WQQE/wAA",
            "ZQAc/08AZQAc/08EBP8ABzT/vf/PBzT/vf/PBAT/AAc0/70AMQc0/70AMQQE/wAHE//tAGIHE//tAGIEBP8ABsQAYgBiBsQAYgBiBAT/AAaj",
            "AJIAMQajAJIAMQQE/wAGowCS/88GowCS/88EBP8ABsQAYv+eBsQAYv+eBAT/AAcT/+3/ngcT/+3/ngMD/wAHewFT/3YHewFT/3YDA/8A/rL+",
            "9f87/rL+9f87AwP/AP14AG3/O/14AG3/OwMD/wAIVgBL/3YIVgBL/3YDA/8A/rL+9QDF/rL+9QDFAwP/AAhWAEsAighWAEsAigMD/wAHewFT",
            "AIoHewFTAIoDA/8A/XgAbQDF/XgAbQDFERH/AA43ABgARQ43ABgARRER/wAHAf9gAFkHAf9gAFkREf8ACWz+zgBZCWz+zgBZERH/ABAY/6cA",
            "RRAY/6cARRER/wAONwAY/7sONwAY/7sREf8ABwH/YP+nBwH/YP+nERH/ABAY/6f/uxAY/6f/uxER/wAJbP7O/6cJbP7O/6cHB/8ACJP+owCC",
            "CJP+owCCBwf/AAaX/pT/+AaX/pT/+AcH/wAIk/6j//gIk/6j//gHB/8ABpf+lACCBpf+lACCBwf/AAhJ/1QAgghJ/1QAggcH/wAGTf9EAIIG",
            "Tf9EAIIHB/8ACEn/VP/4CEn/VP/4Bwf/AAZN/0T/+AZN/0T/+AYG/wAK1f5JAAcK1f5JAAcGBv8ABA3/cAACBA3/cAACBgb/AAQN/3AAeAQN",
            "/3AAeAYG/wAK1f5JAHIK1f5JAHIGBv8ACln96QAHCln96QAHBgb/AAOC/wUAAgOC/wUAAgYG/wAKWf3pAHIKWf3pAHIGBv8AA4L/BQB4A4L/",
            "BQB4BQX/AAzrAEwAfgzrAEwAfgUF/wACvAAb/9ACvAAb/9AFBf8AArwAGwCpArwAGwCpBQX/AAzrAEz//AzrAEz//AUF/wAC+P9E/9AC+P9E",
            "/9AFBf8ADQ//y//8DQ//y//8BQX/AAL4/0QAqQL4/0QAqQUF/wAND//LAH4ND//LAH4KCv8ACJP+owAICJP+owAICgr/AAaX/pT/fgaX/pT/",
            "fgoK/wAIk/6j/34Ik/6j/34KCv8ABpf+lAAIBpf+lAAICgr/AAhJ/1QACAhJ/1QACAoK/wAGTf9EAAgGTf9EAAgKCv8ACEn/VP9+CEn/VP9+",
            "Cgr/AAZN/0T/fgZN/0T/fgkJ/wAK1f5J/44K1f5J/44JCf8ABA3/cP+IBA3/cP+ICQn/AAQN/3D//gQN/3D//gkJ/wAK1f5J//kK1f5J//kJ",
            "Cf8ACln96f+OCln96f+OCQn/AAOC/wX/iAOC/wX/iAkJ/wAKWf3p//kKWf3p//kJCf8AA4L/Bf/+A4L/Bf/+CAj/AAzrAEwABAzrAEwABAgI",
            "/wACvAAb/1cCvAAb/1cICP8AArwAGwAwArwAGwAwCAj/AAzrAEz/ggzrAEz/gggI/wAC+P9E/1cC+P9E/1cICP8ADQ//y/+CDQ//y/+CCAj/",
            "AAL4/0QAMAL4/0QAMAgI/wAND//LAAQND//LAAQNDf8AB+H/7gC/B+H/7gC/DQ3/AAZWAC4ANQZWAC4ANQ0N/wAH4f/uADUH4f/uADUNDf8A",
            "BlYALgC/BlYALgC/DQ3/AAjrAIsAvwjrAIsAvw0N/wAHYADLAL8HYADLAL8NDf8ACOsAiwA1COsAiwA1DQ3/AAdgAMsANQdgAMsANQwM/wAJ",
            "JAJBAEUJJAJBAEUMDP8AA2wArAA/A2wArAA/DAz/AANsAKwAtQNsAKwAtQwM/wAJJAJBAK8JJAJBAK8MDP8ACcsB7ABFCcsB7ABFDAz/AAQk",
            "AE0APwQkAE0APwwM/wAJywHsAK8JywHsAK8MDP8ABCQATQC1BCQATQC1Cwv/AAxo/8wAuwxo/8wAuwsL/wACzf/yAA4Czf/yAA4LC/8AAs3/",
            "8gDmAs3/8gDmCwv/AAxo/8wAOQxo/8wAOQsL/wAC0P8ZAA4C0P8ZAA4LC/8ADGr/SgA5DGr/SgA5Cwv/AALQ/xkA5gLQ/xkA5gsL/wAMav9K",
            "ALsMav9KALsQEP8AB+H/7v/LB+H/7v/LEBD/AAZWAC7/QQZWAC7/QRAQ/wAH4f/u/0EH4f/u/0EQEP8ABlYALv/LBlYALv/LEBD/AAjrAIv/",
            "ywjrAIv/yxAQ/wAHYADL/8sHYADL/8sQEP8ACOsAi/9BCOsAi/9BEBD/AAdgAMv/QQdgAMv/QQ8P/wAJJAJB/1EJJAJB/1EPD/8AA2wArP9L",
            "A2wArP9LDw//AANsAKz/wQNsAKz/wQ8P/wAJJAJB/7sJJAJB/7sPD/8ACcsB7P9RCcsB7P9RDw//AAQkAE3/SwQkAE3/Sw8P/wAJywHs/7sJ",
            "ywHs/7sPD/8ABCQATf/BBCQATf/BDg7/AAxo/8z/xwxo/8z/xw4O/wACzf/y/xoCzf/y/xoODv8AAs3/8v/yAs3/8v/yDg7/AAxo/8z/RQxo",
            "/8z/RQ4O/wAC0P8Z/xoC0P8Z/xoODv8ADGr/Sv9FDGr/Sv9FDg7/AALQ/xn/8gLQ/xn/8g4O/wAMav9K/8cMav9K/8cAAaQA/R79YgCn9aL9",
            "fgCnAAGzAPlC/ewAgPIu/hEAgAABswD5Qv3s/4DyLv4R/4AAAaQA/R79Yv9Z9aL9fv9ZAAGrAP0e/goBT/W8/iUBTwABuAD5Qv5sAQDyQv6R",
            "AQAAAcoA/R7/zwFP9gH/6QFPAAHIAPlC/7sBAPJ1/98BAAAB3gD9HgB2AKf2GwCRAKcAAdAA+UIAOwCA8okAXwCAAAHeAP0eAHb/WfYbAJH/",
            "WQAB0AD5QgA7/4DyiQBf/4AAAcgA+UL/u/8A8nX/3/8AAAHKAP0e/8/+sfYB/+n+sQABuAD5Qv5s/wDyQv6R/wAAAasA/R7+Cv6x9bz+Jf6x",
            "AgGRAAUn/VkAsQ3O/VEAsQIBkQAFJ/1Z/08Nzv1R/08CAZYABTL+CgFiDen+AgFiAgGzAAVR/+IBYg4y/9oBYgIBzwAFXQCUALEOTQCLALEC",
            "Ac8ABV0AlP9PDk0Ai/9PAgGzAAVR/+L+ng4y/9r+ngIBlgAFMv4K/p4N6f4C/p4CAbcACbv9yACUEy79uQCUAgG3AAm7/cj/bBMu/bn/bAIB",
            "vwAJxf5bAScTRP5MAScCAdwACeD/+QEnE4T/6QEnAgHoAAnpAIwAlBOaAH0AlAIB6AAJ6QCM/2wTmgB9/2wCAdwACeD/+f7ZE4T/6f7ZAgG/",
            "AAnF/lv+2RNE/kz+2QAAAAEAAgAAAAAAAgADAAAAAAAEAAEAAAAFAAQAAAAAAAYABQAHAAAABgAEAAUAAAAHAAgABgAAAAkACAAHAAAACgAL",
            "AAgAAAAKAAgACQAAAAsADAANAAAACwAKAAwAAAAOAA8ADQAAAA4ADQAMAAAADwADAAIAAAAPAA4AAwAAAA8AAgANAAAADQACAAsAAAABAAQA",
            "BgAAAAIAAQAIAAAACwACAAgAAAABAAYACAAAAAwAAwAOAAAACgADAAwAAAAJAAAAAwAAAAkABQAAAAAACQAHAAUAAAAJAAMACgAAABAAEQAS",
            "AQAAEAATABEBAAAQABQAEwEAABUAFAAQAQAAFgAUABUBAAAWABcAFAEAABYAEQAXAQAAEgARABYBAAASABUAEAEAABIAFgAVAQAAEwAUABEB",
            "AAAUABcAEQEAABgAGQAaAAAAGAAaABsAAAAZABwAHQAAABkAGAAcAAAAHgAfAB0AAAAeAB0AHAAAACAAIQAfAAAAIAAfAB4AAAAiACMAIQAA",
            "ACIAIQAgAAAAJAAiACUAAAAkACMAIgAAACYAJQAnAAAAJgAkACUAAAAnABoAJgAAABsAGgAnAAAAJgAhACMAAAAjACQAJgAAABoAHwAhAAAA",
            "JgAaACEAAAAfABkAHQAAABoAGQAfAAAAJwAlABsAAAAbACUAIgAAABsAIgAYAAAAGAAiACAAAAAYACAAHAAAABwAIAAeAAAAKAApACoBAAAo",
            "ACsAKQEAACwAKwAoAQAALQAsACgBAAAuACwALQEAAC4ALwAsAQAAKQAvAC4BAAAqACkALgEAAC4ALQAoAQAAKgAuACgBAAArACwALwEAACsA",
            "LwApAQAAMAAxADICAAAwADIAMwIAADQANQAxAgAANAAxADACAAA2ADcANQIAADYANQA0AgAAMwAyADcCAAAzADcANgIAADEANwAyAgAAMQA1",
            "ADcCAAAzADYAMAIAADYANAAwAgAAOAA5ADoBAAA4ADsAOQEAADwAOwA4AQAAPQA8ADgBAAA+ADwAPQEAAD4APwA8AQAAOQA/AD4BAAA6ADkA",
            "PgEAAD4APQA4AQAAOgA+ADgBAAA7ADwAPwEAADsAPwA5AQAAQABBAEICAABAAEIAQwIAAEQARQBBAgAARABBAEACAABGAEcARQIAAEYARQBE",
            "AgAAQwBCAEcCAABDAEcARgIAAEEARwBCAgAARQBHAEECAABDAEYAQAIAAEAARgBEAgAASABJAEoDAQBKAEkASwMBAEwATQBOAwEATwBQAFED",
            "AQBLAEwATgMBAEgAUQBMAwEASABPAFEDAQBIAEwASwMBAFIASgBLAwEAUwBIAEoDAQBTAEoAUgMBAFIASwBOAwEATwBIAFMDAQBIAEsASQMB",
            "AFQAVQBWAwEATgBXAFQDAQBYAE4AVAMBAFgAVABWAwEAWQBOAFgDAQBSAFkAWgMBAFIAWgBbAwEAWwBaAFYDAQBaAFgAVgMBAE4AWQBSAwEA",
            "TQBXAE4DAQBSAFsAUwMBAFsAXABTAwEAXQBeAF8DAQBgAF0AYQMBAGIAYABhAwEAYwBdAGADAQBkAGUAYgMBAFcAZQBkAwEAVABXAGQDAQBN",
            "AGUAVwMBAGYATQBMAwEAZgBlAE0DAQBeAF0AYwMBAGQAYgBhAwEAZwBoAE8DAQBpAGoAZwMBAGsAZwBPAwEAawBpAGcDAQBrAE8AbAMBAG0A",
            "aQBrAwEAUwBuAGwDAQBTAG8AbgMBAFwAbwBTAwEAUwBsAE8DAQBmAEwAUQMBAGgAUABPAwEAcABxAF4DAQByAHMAdAMBAGMAcgBwAwEAYwBw",
            "AF4DAQB1AHMAcgMBAHUAcgBjAwEAUABlAGYDAQBQAHYAZQMBAFEAUABmAwEAaAB2AFADAQB3AGgAZwMBAHcAdQB2AwEAdwB2AGgDAQBzAHUA",
            "dwMBAHgAVgBpAwEAeQBWAHgDAQBtAHgAaQMBAFsAbwBcAwEAWwB6AG8DAQBWAHoAWwMBAFYAeQB6AwEAagBWAFUDAQBpAFYAagMBAFQAZABV",
            "AwEAagBVAHsDAQBVAGQAewMBAGcAagB3AwEAdwBqAHsDAQBYAHwAWQMBAFoAWQB8AwEAWgB8AFgDAQBxAH0AfgMBAHEAcAB9AwEAXwBxAH4D",
            "AQB/AF0AXwMBAIAAfwBfAwEAgQCCAIMDAQCEAIEAgAMBAIQAggCBAwEAhABfAH4DAQCEAIAAXwMBAGEAXQCFAwEAXQB/AIUDAQCGAGEAhwMB",
            "AGEAhQCHAwEAhgCIAIkDAQB7AIYAiQMBAGQAYQCGAwEAZACGAHsDAQCKAGUAdgMBAIsAZQCKAwEAYgBlAIsDAQCMAGIAiwMBAIwAYABiAwEA",
            "jQB1AGMDAQCNAGMAjAMBAIwAYwBgAwEAcQBfAF4DAQCOAG8AegMBAI8AbwCOAwEAbgBvAI8DAQBuAJAAbAMBAJEAbgCPAwEAkABuAJEDAQBr",
            "AGwAkAMBAG0AawCQAwEAbQCSAHgDAQCTAG0AkQMBAJEAbQCQAwEAkgBtAJMDAQCNAHYAdQMBAIoAdgCNAwEAlACJAJUDAQCUAJYAcwMBAHcA",
            "lABzAwEAewCUAHcDAQCJAJQAewMBAHMAlgB0AwEAlgCUAJcDAQB0AH0AcgMBAH4AdACWAwEAfgB9AHQDAQB+AJYAlwMBAHIAfQBwAwEAeACS",
            "AHkDAQB6AHkAkgMBAJMAegCSAwEAjgB6AJMDAQCYAH4AlwMBAJgAhAB+AwEAmQCCAIQDAQCZAJoAggMBAJsAmQCEAwEAmACcAJsDAQCYAJsA",
            "hAMBAIMAggCaAwEAmgCZAJ0DAQCDAJ4AgQMBAJ8AmgCdAwEAoACDAJoDAQCgAJ4AgwMBAKAAmgCfAwEAoQCiAJ8DAQCjAKIAoQMBAKQAowCh",
            "AwEApQCmAKIDAQClAKIAowMBAKcApQCoAwEApwCmAKUDAQChAJ8AnQMBAIEAngCAAwEAfwCAAJ4DAQCpAIUAfwMBAKAAqQB/AwEAqgCFAKkD",
            "AQCrAKYApwMBAKwAqwCnAwEArQCmAKsDAQCuAK0ArwMBAK4AqgCmAwEArgCmAK0DAQCgAH8AngMBAIUAqgCuAwEAsACxAIcDAQCuAIcAhQMB",
            "ALIAhwCuAwEAsgCwAIcDAQCzAJwAmAMBAIgAhwCxAwEAiACGAIcDAQCXAJQAlQMBAJcAswCYAwEAlwCVALMDAQCVAIgAswMBAIgAsQCzAwEA",
            "iQCIAJUDAQCLAIoAjQMBAIsAjQCMAwEAjwCOAJMDAQCPAJMAkQMBAJwAswCwAwEAnQCbAJwDAQChAJ0AnAMBAKEAnACyAwEAsgCcALADAQCb",
            "AJ0AmQMBAK4ArwC0AwEAtQCkAKEDAQC0ALUAsgMBAK4AtACyAwEAtQChALIDAQCkALUAtgMBALcAowCkAwEAuAC2ALkDAQC4ALcApAMBALgA",
            "pAC2AwEAugC3ALgDAQC7ALwAvQMBALsAvgC8AwEAuwC6AL4DAQC3ALoAuwMBALcApQCjAwEAqAClALcDAQC/AKsArAMBAMAArACoAwEAwACo",
            "ALcDAQDBAL8ArAMBAMEArADAAwEAuwDCAMADAQDDAMEAwgMBAMMAwgC7AwEAuwDAALcDAQC/AMEAwwMBAKwApwCoAwEAxACiAKYDAQDEAKYA",
            "xQMBAMUApgCqAwEAxgCiAMQDAQDGAJ8AogMBAMYAoACfAwEAxwCgAMYDAQCpAKAAxwMBAMcAqgCpAwEAxQCqAMcDAQCrAL8ArQMBAK8ArQC/",
            "AwEAyAC0AK8DAQDJAK8AvwMBAMkAyACvAwEAyQC/AMoDAQDDAMsAygMBAMwAywDDAwEAwwDKAL8DAQDIAMsAzAMBAMgAyQDLAwEAsACzALED",
            "AQC1ALQAyAMBALYAtQDIAwEAzQC2AMgDAQDNAMgAzgMBALkAtgDNAwEAzAC8AM8DAQC9ALwAzAMBAMwAzwDIAwEAzwDOAMgDAQC5AM0A0AMB",
            "ALkA0QC4AwEA0gC5ANMDAQDTALkA0AMBANEAuQDSAwEA0QC6ALgDAQC+ALoA0QMBANQAvgDSAwEA0gC+ANEDAQDVAM8AvAMBANUAvADUAwEA",
            "1AC8AL4DAQDMAMMAvQMBAMMAuwC9AwEAwADWAMEDAQDCAMEA1gMBAMIA1gDAAwEAxADFAMcDAQDEAMcAxgMBAMsA1wDKAwEAyQDKANcDAQDL",
            "AMkA1wMBANAAzgDPAwEA0wDPANUDAQDTANAAzwMBANAAzQDOAwEA1QDUANIDAQDVANIA0wMBANgA2QDaAgAA2ADaANsCAADcAN0A2QIAANwA",
            "2QDYAgAA3gDfAN0CAADeAN0A3AIAAN8A4ADhAgAA3wDeAOACAADiAOMA4QIAAOIA4QDgAgAA5ADiAOUCAADkAOMA4gIAAOYA5QDnAgAA5gDk",
            "AOUCAADaAOcA2wIAANoA5gDnAgAA6ADYANsCAADpANgA6AIAAOoA3ADYAgAA6gDYAOkCAADcAOsA3gIAANwA6gDrAgAA7ADgAN4CAADsAN4A",
            "6wIAAO0A4gDgAgAA7QDgAOwCAADlAO0A7gIAAOUA4gDtAgAA7gDnAOUCAADvAOcA7gIAANsA7wDoAgAA2wDnAO8CAADZAOYA2gIAAN0A5gDZ",
            "AgAA3wDkAOYCAADfAOMA5AIAAN8A4QDjAgAA3wDmAN0CAADoAOsA6gIAAOkA6ADqAgAA7wDuAOsCAADuAO0A6wIAAO0A7ADrAgAA6ADvAOsC",
            "AADwAPEA8gIAAPMA8QDwAgAA8wD0APECAAD1APQA8wIAAPYA9wD0AgAA9gD0APUCAAD2APIA9wIAAPAA8gD2AgAA8QD3APICAADxAPQA9wIA",
            "APAA9gD1AgAA8AD1APMCAAD4APkA+gAAAPgA+gD7AAAA/AD9APkAAAD8APkA+AAAAP4A/wD9AAAA/gD9APwAAAD7APoA/wAAAPsA/wD+AAAA",
            "+QD/APoAAAD9AP8A+QAAAPsA/gD4AAAA+AD+APwAAAEAAQEBAgQAAQABAwEBBAABBAEDAQAEAAEEAQUBAwQAAQYBBQEEBAABBgEHAQUEAAEC",
            "AQcBBgQAAQIBAQEHBAABAgEEAQAEAAECAQYBBAQAAQMBBQEBBAABBQEHAQEEAAEIAQkBCgIAAQgBCgELAgABDAENAQkCAAEMAQkBCAIAAQ4B",
            "DwENAgABDgENAQwCAAELAQoBDwIAAQsBDwEOAgABCQEPAQoCAAENAQ8BCQIAAQsBDgEIAgABDgEMAQgCAAEQAREBEgIAARMBEQEQAgABEwEU",
            "ARECAAEVARQBEwIAARUBFgEUAgABFwEWARUCAAEXARIBFgIAARABEgEXAgABEQEWARICAAEUARYBEQIAARABFwEVAgABEAEVARMCAAEYARkB",
            "GgQAARgBGwEZBAABHAEbARgEAAEcAR0BGwQAAR4BHQEcBAABHgEfAR0EAAEaAR8BHgQAARoBGQEfBAABGgEcARgEAAEaAR4BHAQAARsBHQEZ",
            "BAABHQEfARkEAAEgASEBIgIAASABIgEjAgABJAElASECAAEkASEBIAIAASYBJwElAgABJgElASQCAAEjASIBJwIAASMBJwEmAgABIQEnASIC",
            "AAElAScBIQIAASMBJgEkAgABIwEkASACAAEoASkBKgIAASsBKQEoAgABKwEsASkCAAEtASwBKwIAAS0BLgEsAgABLwEuAS0CAAEvASoBLgIA",
            "ASgBKgEvAgABKQEuASoCAAEsAS4BKQIAASgBLwEtAgABKAEtASsCAAEwATEBMgQAATABMwExBAABNAEzATAEAAE0ATUBMwQAATYBNQE0BAAB",
            "NgE3ATUEAAEyATcBNgQAATIBMQE3BAABMgE0ATAEAAEyATYBNAQAATMBNQExBAABNQE3ATEEAAE4ATkBOgIAATgBOgE7AgABPAE9ATkCAAE8",
            "ATkBOAIAAT4BPwE9AgABPgE9ATwCAAE7AToBPwIAATsBPwE+AgABOQE/AToCAAE9AT8BOQIAATsBPgE4AgABPgE8ATgCAAFAAUEBQgIAAUMB",
            "QQFAAgABQwFEAUECAAFFAUQBQwIAAUUBRgFEAgABRwFGAUUCAAFHAUIBRgIAAUABQgFHAgABQQFGAUICAAFEAUYBQQIAAUABRwFFAgABQAFF",
            "AUMCAAFIAUkBSgQAAUgBSwFJBAABTAFLAUgEAAFMAU0BSwQAAU4BTQFMBAABTgFPAU0EAAFKAU8BTgQAAUoBSQFPBAABSgFMAUgEAAFKAU4B",
            "TAQAAUsBTQFJBAABTQFPAUkEAAFQAVEBUgIAAVABUgFTAgABVAFVAVECAAFUAVEBUAIAAVYBVwFVAgABVgFVAVQCAAFTAVIBVwIAAVMBVwFW",
            "AgABUQFXAVICAAFVAVcBUQIAAVMBVgFUAgABUwFUAVACAAFYAVkBWgIAAVsBWQFYAgABWwFcAVkCAAFdAVwBWwIAAV0BXgFcAgABXwFeAV0C",
            "AAFfAVoBXgIAAVgBWgFfAgABWQFeAVoCAAFcAV4BWQIAAVgBXwFdAgABWAFdAVsCAAFgAWEBYgIAAWABYgFjAgABZAFlAWECAAFkAWEBYAIA",
            "AWYBZwFlAgABZgFlAWQCAAFoAWkBZwIAAWgBZwFmAgABagFrAWkCAAFqAWkBaAIAAWwBagFtAgABbAFrAWoCAAFuAW0BbwIAAW4BbAFtAgAB",
            "YgFvAWMCAAFiAW4BbwIAAXABYAFjAgABcAFjAXECAAFkAXABcgIAAWQBYAFwAgABZgFyAXMCAAFmAWQBcgIAAWgBcwF0AgABaAFmAXMCAAF1",
            "AWoBaAIAAXUBaAF0AgABdgFtAWoCAAF2AWoBdQIAAXcBbwFtAgABdwFtAXYCAAFxAWMBbwIAAXEBbwF3AgABeAFwAXECAAF4AXEBeQIAAXgB",
            "cgFwAgABegFyAXgCAAFzAXoBewIAAXMBcgF6AgABdAF7AXwCAAF0AXMBewIAAX0BdQF0AgABfQF0AXwCAAF+AXYBdQIAAX4BdQF9AgABfwF3",
            "AXYCAAF/AXYBfgIAAXkBcQF3AgABeQF3AX8CAAFhAW4BYgIAAWUBbAFuAgABZQFuAWECAAFpAWsBbAIAAWcBbAFlAgABZwFpAWwCAAF5AX8B",
            "egIAAX8BfgF6AgABeAF5AXoCAAF+AX0BfAIAAX4BfAF7AgABegF+AXsCAA=="
        ).joinToString("")
    }

    private val BUNNY_KERNELCAD_CC0_B64: String by lazy {
        arrayOf(
            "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",
            "AB0AAAAfABYAFAAAAB8AFAAeAAAAHwAYABYAAAAgABgAHwAAACEAGgAYAAAAIQAYACAAAAAcABMAGgAAABwAGgAhAAAAEgARABkAAAARABUA",
            "GQAAABUAFwAZAAAAGwASABkAAAAgAB0AHAAAACAAHgAdAAAAIAAfAB4AAAAgABwAIQAAACIAIwAkAQAAIgAlACMBAAAiACYAJQEAACcAJgAi",
            "AQAAKAAmACcBAAAoACkAJgEAACgAIwApAQAAJAAjACgBAAAkACcAIgEAACQAKAAnAQAAJQAmACMBAAAmACkAIwEAACoAKwAsAgAAKgAtACsC",
            "AAAuAC0AKgIAAC4ALwAtAgAAMAAvAC4CAAAwADEALwIAACwAMQAwAgAALAArADECAAAsAC4AKgIAACwAMAAuAgAALQAvACsCAAAvADEAKwIA",
            "ADIAMwA0AwAAMwA1ADQDAAA0ADUANgMAADQANgA3AwAANwA2ADgDAAA2ADkAOAMAADgAOQA6AwAAOQA7ADoDAAA6ADsAMgMAADsAMwAyAwAA",
            "MgA0ADcDAAA6ADIANwMAADoANwA4AwAANgA1ADMDAAA2ADMAOwMAADkANgA7AwAAPAA9AD4CAAA8AD8APQIAAEAAPwA8AgAAQABBAD8CAABC",
            "AEEAQAIAAEIAQwBBAgAAPgBDAEICAAA+AD0AQwIAAD4AQAA8AgAAPgBCAEACAAA/AEEAPQIAAEEAQwA9AgAARABFAEYDAABFAEcARgMAAEYA",
            "RwBIAwAARgBIAEkDAABJAEgASgMAAEgASwBKAwAASgBLAEwDAABLAE0ATAMAAEwATQBEAwAATQBFAEQDAABEAEYASQMAAEwARABJAwAATABJ",
            "AEoDAABIAEcARQMAAEgARQBNAwAASwBIAE0DAABOAE8AUAMAAE4AUQBPAwAAUgBTAFQDAABSAFUAUwMAAFAATwBSAwAAUABSAFQDAABWAE4A",
            "UAMAAFYAUABXAwAAWABZAFoDAABOAFgAUQMAAFsAWQBYAwAAWwBYAE4DAABPAFwAUgMAAFEAXQBcAwAAUQBcAE8DAABYAF0AUQMAAF4AUwBf",
            "AwAAVABTAF4DAABQAGAAVwMAAFAAVABgAwAAXABhAFUDAABiAFUAYQMAAGMAVQBiAwAAUgBcAFUDAABjAFMAVQMAAGMAXwBTAwAAZABfAGMD",
            "AABlAGQAYwMAAGYAZABlAwAAWQBlAFoDAABnAGUAWQMAAGcAZgBlAwAAaABbAE4DAABoAE4AVgMAAGAAaQBXAwAAaQBWAFcDAABpAGoAVgMA",
            "AFYAagBrAwAAaABWAGwDAABWAGsAbAMAAFoAXQBYAwAAbQBdAFoDAABuAFoAZQMAAG4AbQBaAwAAWQBvAGcDAABZAFsAbwMAAF0AbQBhAwAA",
            "XABdAGEDAABUAGkAYAMAAFQAXgBpAwAAXwBwAF4DAABfAGQAcAMAAGIAYQBtAwAAYgBtAG4DAABiAG4AYwMAAG4AZQBjAwAAcQBmAGcDAABx",
            "AGcAbwMAAHAAZABmAwAAcABmAHEDAABsAG8AWwMAAGwAWwBoAwAAbwBrAHEDAABvAGwAawMAAGsAcABxAwAAagBwAGsDAABqAF4AcAMAAGkA",
            "XgBqAwAAcgBzAHQDAAByAHUAcwMAAHYAcwB3AwAAdABzAHYDAAB2AHgAeQMAAHYAeQB0AwAAdgB6AHsDAAB4AHYAewMAAHsAegByAwAAcgB0",
            "AHwDAAB0AHkAfAMAAHsAcgB8AwAAegB1AHIDAAB6AH0AdQMAAHUAdwBzAwAAfQB3AHUDAAB6AHcAfQMAAHYAdwB6AwAAfgB8AH8DAAB+AHsA",
            "fAMAAH8AeQCAAwAAfwB8AHkDAACBAHsAfgMAAIEAeAB7AwAAgAB4AIEDAACAAHkAeAMAAH8AgQB+AwAAfwCAAIEDAACCAIMAhAMAAIIAhQCD",
            "AwAAhgCFAIIDAACGAIcAhQMAAIgAhwCGAwAAiACJAIcDAACEAIkAiAMAAIQAgwCJAwAAhACGAIIDAACEAIgAhgMAAIUAhwCDAwAAhwCJAIMD",
            "AACKAIsAjAMAAIoAjQCLAwAAigCOAI8DAACKAIwAjgMAAJAAkQCPAwAAkACPAI4DAACSAJAAkwMAAJIAkQCQAwAAkgCUAJUDAACSAJMAlAMA",
            "AI0AlQCUAwAAiwCNAJQDAACLAJYAjAMAAIsAlwCWAwAAjgCWAJgDAACOAIwAlgMAAJAAjgCYAwAAmQCQAJgDAACaAJMAkAMAAJoAkACZAwAA",
            "lACaAJsDAACUAJMAmgMAAIsAlACbAwAAlwCLAJsDAACNAI8AkQMAAI0AigCPAwAAlQCNAJEDAACVAJEAkgMAAJcAmACWAwAAlwCZAJgDAACb",
            "AJkAlwMAAJsAmgCZAwAAnACdAJ4DAACcAJ8AnQMAAKAAnQChAwAAngCdAKADAACgAKIAowMAAKAAowCeAwAAoACkAKUDAACiAKAApQMAAKUA",
            "pACcAwAAnACeAKYDAACeAKMApgMAAKUAnACmAwAApACfAJwDAACkAKcAnwMAAJ8AoQCdAwAApwChAJ8DAACkAKEApwMAAKAAoQCkAwAAqACm",
            "AKkDAACoAKUApgMAAKkAowCqAwAAqQCmAKMDAACrAKUAqAMAAKsAogClAwAAqgCiAKsDAACqAKMAogMAAKkAqwCoAwAAqQCqAKsDAACsAK0A",
            "rgMAAKwArwCtAwAAsACvAKwDAACwALEArwMAALIAsQCwAwAAsgCzALEDAACuALMAsgMAAK4ArQCzAwAArgCwAKwDAACuALIAsAMAAK8AsQCt",
            "AwAAsQCzAK0DAAC0ALUAtgMAALQAtwC1AwAAtAC4ALkDAAC0ALYAuAMAALoAuwC5AwAAugC5ALgDAAC8ALoAvQMAALwAuwC6AwAAvgC/ALwD",
            "AAC+ALwAvQMAALcAvwC+AwAAtQC3AL4DAADAALYAtQMAAMAAtQDBAwAAuADAAMIDAAC4ALYAwAMAAMMAugC4AwAAwwC4AMIDAADEAL0AugMA",
            "AMQAugDDAwAAvgDEAMUDAAC+AL0AxAMAALUAvgDFAwAAwQC1AMUDAAC3ALkAuwMAALcAtAC5AwAAvwC3ALsDAAC/ALsAvAMAAMEAwgDAAwAA",
            "wQDDAMIDAADFAMMAwQMAAMUAxADDAwAAxgDHAMgDAADGAMgAyQMAAMoAxgDLAwAAygDHAMYDAADMAMsAzQMAAMwAygDLAwAAzgDNAM8DAADO",
            "AMwAzQMAANAA0QDOAwAA0ADOAM8DAADSANMA0QMAANIA0QDQAwAA1ADVANMDAADUANMA0gMAAMkAyADVAwAAyQDVANQDAADWAMYAyQMAANcA",
            "xgDWAwAAywDXANgDAADLAMYA1wMAAM0A2ADZAwAAzQDLANgDAADZAM8AzQMAANoAzwDZAwAA2wDQAM8DAADbAM8A2gMAANwA0gDQAwAA3ADQ",
            "ANsDAADdANQA0gMAAN0A0gDcAwAA1ADWAMkDAADUAN0A1gMAAN4A1wDWAwAA3wDXAN4DAADYAN8A4AMAANgA1wDfAwAA2QDgAOEDAADZANgA",
            "4AMAANoA4QDiAwAA2gDZAOEDAADjANsA2gMAAOMA2gDiAwAA5ADcANsDAADkANsA4wMAAOUA3QDcAwAA5QDcAOQDAADeANYA3QMAAN4A3QDl",
            "AwAA1QDOANMDAADHAM4AyAMAAM4A0QDTAwAA1QDIAM4DAADHAMoAzgMAAMwAzgDKAwAA3gDlAN8DAADfAOUA4AMAAOQA4wDiAwAA5QDkAOED",
            "AADgAOUA4QMAAOQA4gDhAwA="
        ).joinToString("")
    }

    private val TURTLE_KERNELCAD_CC0_B64: String by lazy {
        arrayOf(
            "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",
            "AAAPAAMACQAAAAcAAAAFAAAABwADAAAAAAAHAAkAAwAAAAYABAACAAAAAQAGAAIAAAABAAgABgAAAAsADgAMAAAADgAIAAEAAAAOAAsACAAA",
            "ABAAEQASAQAAEAASABMBAAAUABAAFQEAABQAEQAQAQAAFgAXABQBAAAWABQAFQEAABgAGQAXAQAAGAAXABYBAAAaABgAGwEAABoAGQAYAQAA",
            "EwASABoBAAATABoAGwEAABIAFAAXAQAAEgARABQBAAAaABcAGQEAABoAEgAXAQAAEwAVABABAAATABYAFQEAABYAEwAbAQAAGAAWABsBAAAc",
            "AB0AHgIAABwAHwAdAgAAIAAcAB4CAAAhACAAHgIAACIAIwAgAgAAIgAgACECAAAkACUAIwIAACQAIwAiAgAAJgAkACcCAAAmACUAJAIAACgA",
            "JgAnAgAAKQAoACcCAAAqACsAKAIAACoAKAApAgAAHQAfACsCAAAdACsAKgIAAB0ALAAeAgAAHQAtACwCAAAuACEAHgIAAC4AHgAsAgAAIgAh",
            "AC4CAAAvACIALgIAADAAJAAiAgAAMAAiAC8CAAAxACcAJAIAADEAJAAwAgAAMgApACcCAAAyACcAMQIAACoAMgAzAgAAKgApADICAAAtAB0A",
            "KgIAAC0AKgAzAgAANAAsAC0CAAA0AC0ANQIAADYALgAsAgAANgAsADQCAAAvADYANwIAAC8ALgA2AgAAOAAwAC8CAAA4AC8ANwIAADAAOQAx",
            "AgAAMAA4ADkCAAA6ADIAMQIAADoAMQA5AgAAMwA6ADsCAAAzADIAOgIAAC0AMwA7AgAANQAtADsCAAArACUAJgIAACYAKAArAgAAHwAjACUC",
            "AAArAB8AJQIAACMAHAAgAgAAHwAcACMCAAA7ADoAOQIAADUAOwA4AgAANQA3ADQCAAA7ADkAOAIAADYANAA3AgAANQA4ADcCAAA8AD0APgMA",
            "ADwAPwA9AwAAQAA/ADwDAABAAEEAPwMAAEIAQQBAAwAAQgBDAEEDAAA+AEMAQgMAAD4APQBDAwAAPgBAADwDAAA+AEIAQAMAAD8AQQA9AwAA",
            "QQBDAD0DAABEAEUARgQAAEQARwBFBAAASABHAEQEAABIAEkARwQAAEoASQBIBAAASgBLAEkEAABGAEsASgQAAEYARQBLBAAARABKAEgEAABG",
            "AEoARAQAAEkASwBHBAAARwBLAEUEAABMAE0ATgQAAEwATwBNBAAAUABPAEwEAABQAFEATwQAAFIAUQBQBAAAUgBTAFEEAABOAFMAUgQAAE4A",
            "TQBTBAAATABSAFAEAABOAFIATAQAAFEAUwBPBAAATwBTAE0EAABUAFUAVgMAAFcAWABVAwAAVwBVAFQDAABZAFgAVwMAAFYAVQBaAwAAVgBa",
            "AFsDAABWAFsAVAMAAFQAWwBcAwAAXQBUAF4DAABXAFQAXQMAAFwAXwBeAwAAXABeAFQDAABgAFwAYQMAAGAAXwBcAwAAYgBjAGADAABiAGQA",
            "YwMAAGEAYgBgAwAAWQBkAGIDAABdAFkAVwMAAF0AZABZAwAAYgBYAFkDAABiAGUAWAMAAGUAWgBVAwAAWABlAFUDAABhAFoAZQMAAGIAYQBl",
            "AwAAXABaAGEDAABbAFoAXAMAAGMAXwBgAwAAYwBmAF8DAABfAGYAXgMAAGYAZwBeAwAAXQBnAGQDAABdAF4AZwMAAGQAZgBjAwAAZABnAGYD",
            "AABoAGkAagMAAGgAagBrAwAAbABtAGkDAABsAGkAaAMAAG4AbwBtAwAAbgBtAGwDAABuAGoAbwMAAGsAagBuAwAAbQBvAGoDAABpAG0AagMA",
            "AGsAbgBoAwAAbgBsAGgDAABwAHEAcgMAAHMAdABxAwAAcwBxAHADAAByAHEAdQMAAHIAdQB2AwAAcgB2AHADAAB2AHcAcAMAAHgAeQB3AwAA",
            "eABzAHoDAAB3AHkAewMAAHoAcwBwAwAAcAB3AHwDAAB3AHsAfAMAAHoAcAB8AwAAeQB4AHoDAAB4AHQAcwMAAHgAfQB0AwAAfQB1AHEDAAB0",
            "AH0AcQMAAHUAfQB4AwAAdwB1AHgDAAB2AHUAdwMAAH4AfAB/AwAAfgB6AHwDAAB/AHsAgAMAAH8AfAB7AwAAgQB6AH4DAACBAHkAegMAAIAA",
            "eQCBAwAAgAB7AHkDAAB/AIEAfgMAAH8AgACBAwAAggCDAIQDAACFAIYAgwMAAIUAgwCCAwAAhACDAIcDAACEAIcAiAMAAIQAiACCAwAAiACJ",
            "AIIDAACKAIIAiwMAAIIAigCMAwAAggCMAIUDAACLAIIAiQMAAI0AhQCOAwAAiQCNAI4DAACLAIkAjgMAAI4AhQCMAwAAjQCGAIUDAACNAI8A",
            "hgMAAI8AhwCDAwAAhgCPAIMDAACHAI8AjQMAAIkAhwCNAwAAiACHAIkDAACQAI4AkQMAAJAAiwCOAwAAkQCMAJIDAACRAI4AjAMAAJMAiwCQ",
            "AwAAkwCKAIsDAACSAIoAkwMAAJIAjACKAwAAkQCTAJADAACRAJIAkwMAAJQAlQCWAwAAlwCYAJUDAACXAJUAlAMAAJYAlQCZAwAAlgCZAJoD",
            "AACWAJoAlAMAAJoAmwCUAwAAnACdAJsDAACcAJcAngMAAJsAnQCfAwAAngCXAJQDAACUAJsAoAMAAJsAnwCgAwAAngCUAKADAACdAJwAngMA",
            "AJwAmACXAwAAnAChAJgDAAChAJkAlQMAAJgAoQCVAwAAmQChAJwDAACbAJkAnAMAAJoAmQCbAwAAogCgAKMDAACiAJ4AoAMAAKMAnwCkAwAA",
            "owCgAJ8DAAClAJ4AogMAAKUAnQCeAwAApACdAKUDAACkAJ8AnQMAAKMApQCiAwAAowCkAKUDAACmAKcAqAMAAKkAqgCnAwAAqQCnAKYDAACo",
            "AKcAqwMAAKgAqwCsAwAAqACsAKYDAACsAK0ApgMAAK4ApgCvAwAApgCuALADAACmALAAqQMAAK8ApgCtAwAAsQCpALIDAACtALEAsgMAAK8A",
            "rQCyAwAAsgCpALADAACxAKoAqQMAALEAswCqAwAAswCrAKcDAACqALMApwMAAKsAswCxAwAArQCrALEDAACsAKsArQMAALQAsgC1AwAAtACv",
            "ALIDAAC1ALAAtgMAALUAsgCwAwAAtwCvALQDAAC3AK4ArwMAALYArgC3AwAAtgCwAK4DAAC1ALcAtAMAALUAtgC3AwAAuAC5ALoAAAC4ALsA",
            "uQAAALwAuwC4AAAAvAC9ALsAAAC+AL0AvAAAAL4AvwC9AAAAugC/AL4AAAC6ALkAvwAAALoAvAC4AAAAugC+ALwAAAC7AL0AuQAAAL0AvwC5",
            "AAA="
        ).joinToString("")
    }

    private val HERON_KERNELCAD_CC0_B64: String by lazy {
        arrayOf(
            "Q0MwTQCgARAJAExicio0QOKuMMyYKhgcIOzw9FJsgFRcSmJ8jgEB/wAL7P8+/w0L7P8+/w0BAf8AC+z/PgDzC+z/PgDzAQH/AA8n/WL/DQ8n",
            "/WL/DQEB/wAPJ/1iAPMPJ/1iAPMBAf8AC4z8Jv8NC4z8Jv8NAQH/AAuM/CYA8wuM/CYA8wEB/wANW/z+/w0NW/z+/w0BAf8ADVv8/gDzDVv8",
            "/gDzAQH/AAsf/lsA8wsf/lsA8wEB/wALH/5b/w0LH/5b/w0CAv8AA7r9T/7HA7r9T/7HAgL/AAO6/U8BOQO6/U8BOQIC/wADGf6D/scDGf6D",
            "/scCAv8AAxn+gwE5Axn+gwE5AgL/AAQf/tYBOQQf/tYBOQIC/wAEH/7W/scEH/7W/scCAv8ABNX9fP7HBNX9fP7HAgL/AATV/XwBOQTV/XwB",
            "OQMD/wAGGP6y/0MGGP6y/0MDA/8ABhj+sgC9Bhj+sgC9AwP/AAoM/ZL/QwoM/ZL/QwMD/wAKDP2SAL0KDP2SAL0DA/8AChf9JP9DChf9JP9D",
            "AwP/AAoX/SQAvQoX/SQAvQMD/wAFdP35/0MFdP35/0MDA/8ABXT9+QC9BXT9+QC9AwP/AAVp/eX/XgVp/eX/XgMD/wAFaf3lAKIFaf3lAKID",
            "A/8ACUf9H/9eCUf9H/9eAwP/AAlH/R8AoglH/R8AogMD/wAFLP1v/14FLP1v/14DA/8ABSz9bwCiBSz9bwCiAwP/AAIP/9b+8gIP/9b+8gMD",
            "/wACdQCb/rECdQCb/rEDA/8AAg//1v6xAg//1v6xAwP/AAJ1AJv+8gJ1AJv+8gMD/wAC0v+0/vIC0v+0/vIDA/8AAzgAeP7yAzgAeP7yAwP/",
            "AALS/7T+sQLS/7T+sQMD/wADOAB4/rEDOAB4/rEDA/8AAg//1gFPAg//1gFPAwP/AAJ1AJsBDgJ1AJsBDgMD/wACD//WAQ4CD//WAQ4DA/8A",
            "AnUAmwFPAnUAmwFPAwP/AALS/7QBTwLS/7QBTwMD/wADOAB4AU8DOAB4AU8DA/8AAtL/tAEOAtL/tAEOAwP/AAM4AHgBDgM4AHgBDgMD/wD7",
            "0fsE/tf70fsE/tcDA/8A+9H7BAEp+9H7BAEpAwP/APnr+1v+1/nr+1v+1wMD/wD56/tbASn56/tbASkDA/8A/sf96AEp/sf96AEpAwP/AP7H",
            "/ej+1/7H/ej+1wMD/wD+b/+m/tf+b/+m/tcDA/8A/m//pgEp/m//pgEpAwP/AADEAb/+1wDEAb/+1wMD/wAAxAG/ASkAxAG/ASkDA/8AA6AB",
            "qAEpA6ABqAEpAwP/AAOgAaj+1wOgAaj+1wMD/wAEJv93/tcEJv93/tcDA/8ABCb/dwEpBCb/dwEpAwP/AAGe/Pv+1wGe/Pv+1wMD/wABnvz7",
            "ASkBnvz7ASkEBakDA8EBdAKJ/B4BNwI9BAWvAwO0AScCY/waAO8CDQUEqAMClwE3AdgLfAF0AVcFBLEDApMA7wGpC3ABJwExBQS8AwNXAfEA",
            "tgwcAgoADAUExgMDUwGpAIYMDwG8/+YEBYMDBzYCVAA1/1oCTQBpBAWEAwcpAgcAD/9VAgUAOQQFyQMBvQJ6AMH60gJ7AGoEBdEDAbACLACb",
            "+s4CMwA6CQj4AAfsAVkAgwpTCBwAgwgJ2wABPwMdAG7/sQfFAG4JCPUACCYBswCDCiEIegCDCAnhAAGZAqAAbv9uBzoAbgkI8wAIJgGzAOUK",
            "IQh6AOUICdkAAT8DHQD7/7EHxQD7CQjlAAkZAyoAtAlMCgQAtAkI6gAI2QLH/6YJhAmd/6YJCOQACNkCxwHDCYQJnQHDCQj6AAe6AQsAfgqA",
            "B8kAfgkI9gAH7AFZAOUKUwgcAOUJCPgAB7oBCwDqCoAHyQDqCAneAAGZAqAA+/9uBzoA+wkI/QAIXwCTAH4LLggyAH4JCO0ACX8CT/+mCjIK",
            "Bf+mCQj7AAhfAJMA6gsuCDIA6gkI6AAJvwKyALQJ+gptALQJCOgACX8CTwHDCjIKBQHDBgevAwO0AScCY/waAO8CDQYHqQMDwQF0Aon8HgE3",
            "Aj0HBrEDApMA7wGpC3ABJwExBwaoAwKXATcB2At8AXQBVwcGxgMDUwGpAIYMDwG8/+YHBrwDA1cB8QC2DBwCCgAMBgeEAwcpAgcAD/9VAgUA",
            "OQYHgwMHNgJUADX/WgJNAGkGB9EDAbACLACb+s4CMwA6BgfJAwG9AnoAwfrSAnsAagsK9gAH7AFZ/xsKUwgc/xsKC9kAAT8DHf8F/7EHxf8F",
            "CwrzAAgmAbP/GwohCHr/GwoL3gABmQKg/wX/bgc6/wULCvUACCYBs/99CiEIev99CgvbAAE/Ax3/kv+xB8X/kgsK5QAJGQMq/0wJTAoE/0wL",
            "CuQACNkCx/49CYQJnf49CwrqAAjZAscAWgmECZ0AWgsK+AAHugEL/xYKgAfJ/xYLCvgAB+wBWf99ClMIHP99Cwr6AAe6AQv/ggqAB8n/ggoL",
            "4QABmQKg/5L/bgc6/5ILCvsACF8Ak/8WCy4IMv8WCwroAAl/Ak/+PQoyCgX+PQsK/QAIXwCT/4ILLggy/4ILCugACb8Csv9MCfoKbf9MCwrt",
            "AAl/Ak8AWgoyCgUAWgAA/wAIw/4CAhwIw/4CAhwAAP8ABb/6pwIcBb/6pwIcAAD/AAjD/gL95AjD/gL95AAA/wAFv/qn/eQFv/qn/eQAAP8A",
            "CdT/z/3kCdT/z/3kAAD/AAnU/88CHAnU/88CHAAA/wD98fxs/eT98fxs/eQAAP8A/fH8bAIc/fH8bAIcAAD/AAXL/GD95AXL/GD95AAA/wAI",
            "Sv51/eQISv51/eQAAP8ACHQAdv3kCHQAdv3kAAD/AAhpASf95AhpASf95AAA/wD/MP3f/eT/MP3f/eQAAP8A/acAhv3k/acAhv3kAAD/AABE",
            "AUz95ABEAUz95AAA/wD/ywG+/eT/ywG+/eQAAP8A/MAAuv3k/MAAuv3kAAD/APy/Ax395Py/Ax395AAA/wAFy/xgAhwFy/xgAhwAAP8ACEr+",
            "dQIcCEr+dQIcAAD/AAh0AHYCHAh0AHYCHAAA/wAIaQEnAhwIaQEnAhwAAP8A/zD93wIc/zD93wIcAAD/AP2nAIYCHP2nAIYCHAAA/wD/ywG+",
            "Ahz/ywG+AhwAAP8AAEQBTAIcAEQBTAIcAAD/APzAALoCHPzAALoCHAAA/wD8vwMdAhz8vwMdAhwAAP8ABcv8YP2uBcv8YP2uAAD/AP8w/d/9",
            "rv8w/d/9rgAA/wD9pwCG/a79pwCG/a4AAP8AAEQBTP2uAEQBTP2uAAD/AAh0AHb9rgh0AHb9rgAA/wAISv51/a4ISv51/a4AAP8ABcv8YAJS",
            "Bcv8YAJSAAD/AP8w/d8CUv8w/d8CUgAA/wD9pwCGAlL9pwCGAlIAAP8AAEQBTAJSAEQBTAJSAAD/AAh0AHYCUgh0AHYCUgAA/wAISv51AlII",
            "Sv51AlIAAAABAAIAAAABAAMAAgAAAAIAAwAEAAAAAwAFAAQAAAAEAAUABgAAAAUABwAGAAAABwAIAAYAAAAGAAgACQAAAAkACAAAAAAACAAB",
            "AAAAAAAJAAAABgAAAAYAAAACAAAABgACAAQAAAAHAAEACAAAAAMAAQAHAAAABQADAAcAAAAKAAsADAEAAAsADQAMAQAADQAOAAwBAAAMAA4A",
            "DwEAAA8ADgAQAQAADgARABABAAARAAsAEAEAABAACwAKAQAACgAMAA8BAAAQAAoADwEAAA4ADQALAQAADgALABEBAAASABMAFAIAABMAFQAU",
            "AgAAFAAVABYCAAAVABcAFgIAABYAFwAYAgAAFwAZABgCAAAYABkAEgIAABkAEwASAgAAFAAWABgCAAAUABgAEgIAABkAFwAVAgAAEwAZABUC",
            "AAAaABsAHAMAABsAHQAcAwAAHAAdAB4DAAAdAB8AHgMAAB4AHwAaAwAAHwAbABoDAAAcAB4AGgMAABsAHwAdAwAAIAAhACIEAAAgACMAIQQA",
            "ACQAIwAgBAAAJAAlACMEAAAmACUAJAQAACYAJwAlBAAAIgAnACYEAAAiACEAJwQAACIAJAAgBAAAIgAmACQEAAAjACUAIQQAACUAJwAhBAAA",
            "KAApACoEAAAoACsAKQQAACwAKwAoBAAALAAtACsEAAAuAC0ALAQAAC4ALwAtBAAAKgAvAC4EAAAqACkALwQAACoALAAoBAAAKgAuACwEAAAr",
            "AC0AKQQAAC0ALwApBAAAMAAxADIFAAAxADMAMgUAADMANAAyBQAAMgA0ADUFAAA1ADQANgUAADQANwA2BQAANgA3ADgFAAA3ADkAOAUAADkA",
            "OgA4BQAAOAA6ADsFAAA7ADoAPAUAADoAPQA8BQAAPAA9AD4FAAA9AD8APgUAAD4APwAwBQAAPwAxADAFAAAwADIANQUAADwAPgA1BQAAPgAw",
            "ADUFAAA8ADUAOwUAADUANgA4BQAAOwA1ADgFAAA0ADMAMQUAADQAPwA9BQAANAAxAD8FAAA6ADQAPQUAADkANwA0BQAAOQA0ADoFAABAAEEA",
            "QgYAAEEAQwBCBgAAQgBDAEQGAABDAEUARAYAAEQARQBGBgAARQBHAEYGAABGAEcASAYAAEcASQBIBgAASABJAEAGAABJAEEAQAYAAEgAQABG",
            "BgAARgBAAEIGAABGAEIARAYAAEcAQQBJBgAAQwBBAEcGAABFAEMARwYAAEoASwBMBwAASgBNAEsHAABOAEsATwcAAEwASwBOBwAATABQAFEH",
            "AABOAFIAUAcAAE4AUABMBwAASgBMAFEHAABTAEoAUQcAAFQAUgBOBwAAVQBUAEoHAABVAEoAUwcAAFUAUgBUBwAASgBWAE0HAABUAFYASgcA",
            "AE0ATwBLBwAATQBWAE8HAABUAE8AVgcAAE4ATwBUBwAAVwBTAFgHAABTAFEAWAcAAFkAVQBXBwAAVQBTAFcHAABYAFEAWgcAAFEAUABaBwAA",
            "WwBSAFkHAABSAFUAWQcAAFoAUABbBwAAUABSAFsHAABYAFoAVwcAAFoAWwBZBwAAVwBaAFkHAABcAF0AXgYAAF0AXwBeBgAAXgBfAGAGAABf",
            "AGEAYAYAAGAAYQBiBgAAYQBjAGIGAABiAGMAZAYAAGMAZQBkBgAAZABlAFwGAABlAF0AXAYAAGQAXABiBgAAYgBcAF4GAABiAF4AYAYAAGMA",
            "XQBlBgAAXwBdAGMGAABhAF8AYwYAAGYAZwBoBwAAZgBpAGcHAABqAGcAawcAAGgAZwBqBwAAaABsAG0HAABqAG4AbAcAAGoAbABoBwAAZgBo",
            "AG0HAABvAGYAbQcAAHAAbgBqBwAAcQBwAGYHAABxAGYAbwcAAHEAbgBwBwAAZgByAGkHAABwAHIAZgcAAGkAawBnBwAAaQByAGsHAABwAGsA",
            "cgcAAGoAawBwBwAAcwBvAHQHAABvAG0AdAcAAHUAcQBzBwAAcQBvAHMHAAB0AG0AdgcAAG0AbAB2BwAAdwBuAHUHAABuAHEAdQcAAHYAbAB3",
            "BwAAbABuAHcHAAB0AHYAcwcAAHYAdwB1BwAAcwB2AHUHAAB4AHkAeggAAHoAeQB7CAAAfAB9AHoIAAB9AHgAeggAAHsAeQB+CAAAeQB/AH4I",
            "AAB6AHsAgAgAAHoAgACBCAAAegCBAHwIAAB8AIEAgggAAHwAggCDCAAAewB+AIQIAACAAHsAhAgAAIQAfgCFCAAAhgCFAIcIAACDAIYAhwgA",
            "AIUAfgCICAAAhwCFAIkIAACFAIgAiQgAAIYAgwCCCAAAigB5AHgIAACLAIoAeAgAAH0AiwB4CAAAjACLAH0IAACNAIwAfQgAAH8AigCOCAAA",
            "fwB5AIoIAACPAH8AjggAAJAAjwCRCAAAkACRAI0IAACSAH8AjwgAAJMAjwCQCAAAkwCSAI8IAACMAI0AkQgAAIMAjQB8CAAAjQB9AHwIAAB+",
            "AH8AiAgAAH8AkgCICAAAhwCQAIMIAACQAI0AgwgAAJIAkwCICAAAiACTAIkIAACJAJMAhwgAAJMAkACHCAAAlACAAJUIAACAAIQAlQgAAJUA",
            "hACWCAAAhACFAJYIAACWAIUAlwgAAIUAhgCXCAAAlwCGAIIIAACXAIIAmAgAAJgAggCZCAAAggCBAJkIAACZAIEAlAgAAIEAgACUCAAAigCa",
            "AI4IAACaAJsAjggAAI4AmwCPCAAAmwCcAI8IAACPAJwAkQgAAJwAnQCRCAAAkQCdAJ4IAACRAJ4AjAgAAIwAngCLCAAAngCfAIsIAACLAJ8A",
            "mggAAIsAmgCKCAAAmQCUAJgIAACUAJUAlwgAAJgAlACXCAAAlwCVAJYIAACeAJoAnwgAAJ0AmwCaCAAAnQCaAJ4IAACcAJsAnQgA"
        ).joinToString("")
    }

    private val RAVEN_KERNELCAD_CC0_B64: String by lazy {
        arrayOf(
            "Q0MwTQEWAfQKADA6ShwiLCw0RBASFjpCThYYHCYuPCAoNh4gJCQsOAAA/wAEG/nsAaoEG/nsAaoAAP8AA5r4fwBtA5r4fwBtAAD/AASC+H8B",
            "BgSC+H8BBgAA/wACo/nsALACo/nsALAAAP8AAqP57P9QAqP57P9QAAD/AAOa+H//kwOa+H//kwAA/wAEG/ns/lYEG/ns/lYAAP8ABIL4f/76",
            "BIL4f/76AAD/AAXJ+H/++gXJ+H/++gAA/wAGL/ns/lYGL/ns/lYAAP8ABrD4f/+TBrD4f/+TAAD/AAen+ez/UAen+ez/UAAA/wAGsPh/AG0G",
            "sPh/AG0AAP8AB6f57ACwB6f57ACwAAD/AAYv+ewBqgYv+ewBqgAA/wAFyfh/AQYFyfh/AQYAAP8ABBH8XQG6BBH8XQG6AAD/AAKL/F0AtwKL",
            "/F0AtwAA/wACi/xd/0kCi/xd/0kAAP8ABBH8Xf5GBBH8Xf5GAAD/AAY5/F3+RgY5/F3+RgAA/wAHwPxd/0kHwPxd/0kAAP8AB8D8XQC3B8D8",
            "XQC3AAD/AAY5/F0BugY5/F0BugAA/wADOP5mAIgDOP5mAIgAAP8ABFn+ZgFIBFn+ZgFIAAD/AAM4/mb/eAM4/mb/eAAA/wAEWf5m/rgEWf5m",
            "/rgAAP8ABfL+Zv64BfL+Zv64AAD/AAcT/mb/eAcT/mb/eAAA/wAHE/5mAIgHE/5mAIgAAP8ABfL+ZgFIBfL+ZgFIAQH/AAdLBsb/DAdLBsb/",
            "DAEB/wAHSwbGAPQHSwbGAPQBAf8ACd8H4v8MCd8H4v8MAQH/AAnfB+IA9AnfB+IA9AEB/wAKIQd2/wwKIQd2/wwBAf8ACiEHdgD0CiEHdgD0",
            "AQH/AAeHBfP/DAeHBfP/DAEB/wAHhwXzAPQHhwXzAPQCAv8A/0UBTQH+/0UBTQH+AgL/AABkAvIB/gBkAvIB/gIC/wD/RQFN/gL/RQFN/gIC",
            "Av8AAGQC8v4CAGQC8v4CAgL/AADDAjT+AgDDAjT+AgIC/wAAwwI0Af4AwwI0Af4CAv8A//YAef4C//YAef4CAgL/AP/2AHkB/v/2AHkB/gIC",
            "/wD+yv98/gL+yv98/gICAv8A/sr/fAH+/sr/fAH+AgL/AADbAVH/XADbAVH/XAIC/wABLAE8/1wBLAE8/1wCAv8AAP4Bnv80AP4Bnv80AgL/",
            "AAFQAYj/NAFQAYj/NAIC/wAA/gGe/uQA/gGe/uQCAv8AAVABiP7kAVABiP7kAgL/AADbAVH+vQDbAVH+vQIC/wABLAE8/r0BLAE8/r0CAv8A",
            "ALcBBP7kALcBBP7kAgL/AAEJAO/+5AEJAO/+5AIC/wABCQDv/zQBCQDv/zQCAv8AALcBBP80ALcBBP80AgL/AACNAb7/uACNAb7/uAIC/wAB",
            "EAGc/7gBEAGc/7gCAv8AAMACLv9UAMACLv9UAgL/AAFDAgz/VAFDAgz/VAIC/wABQwIM/sUBQwIM/sUCAv8AAMACLv7FAMACLv7FAgL/AAEQ",
            "AZz+YAEQAZz+YAIC/wAAjQG+/mAAjQG+/mACAv8AAMYA/v5gAMYA/v5gAgL/AABEASD+YABEASD+YAIC/wAAEACw/sUAEACw/sUCAv8AAJMA",
            "jv7FAJMAjv7FAgL/AAAQALD/VAAQALD/VAIC/wAAkwCO/1QAkwCO/1QCAv8AAEQBIP+4AEQBIP+4AgL/AADGAP7/uADGAP7/uAIC/wAA2wFR",
            "AUMA2wFRAUMCAv8AASwBPAFDASwBPAFDAgL/AAD+AZ4BHAD+AZ4BHAIC/wABUAGIARwBUAGIARwCAv8AAP4BngDMAP4BngDMAgL/AAFQAYgA",
            "zAFQAYgAzAIC/wAA2wFRAKQA2wFRAKQCAv8AASwBPACkASwBPACkAgL/AAC3AQQAzAC3AQQAzAIC/wABCQDvAMwBCQDvAMwCAv8AALcBBAEc",
            "ALcBBAEcAgL/AAEJAO8BHAEJAO8BHAIC/wAAjQG+AaAAjQG+AaACAv8AARABnAGgARABnAGgAgL/AADAAi4BOwDAAi4BOwIC/wABQwIMATsB",
            "QwIMATsCAv8AAUMCDACsAUMCDACsAgL/AADAAi4ArADAAi4ArAIC/wABEAGcAEgBEAGcAEgCAv8AAI0BvgBIAI0BvgBIAgL/AADGAP4ASADG",
            "AP4ASAIC/wAARAEgAEgARAEgAEgCAv8AABAAsACsABAAsACsAgL/AACTAI4ArACTAI4ArAIC/wAAkwCOATsAkwCOATsCAv8AABAAsAE7ABAA",
            "sAE7AgL/AABEASABoABEASABoAIC/wAAxgD+AaAAxgD+AaACAv8AACQA2/+1ACQA2/+1AgL/AAAkANsASwAkANsASwIC/wAAtwAr/7UAtwAr",
            "/7UCAv8AALcAKwBLALcAKwBLAgL/AP+F/4P/tf+F/4P/tQIC/wD/hf+DAEv/hf+DAEsCAv8A/44AXf+1/44AXf+1AgL/AP+OAF0AS/+OAF0A",
            "SwIC/wD2hgJMARj2hgJMARgCAv8A9y8A1ADL9y8A1ADLAgL/APkNAFcB6/kNAFcB6wIC/wD5FwGgAqP5FwGgAqMCAv8A9oYCTP7o9oYCTP7o",
            "AgL/APcvANT/NfcvANT/NQIC/wD5DQBX/hX5DQBX/hUCAv8A+RcBoP1d+RcBoP1dAgL/APux/6b+Ffux/6b+FQIC/wD8uACt/V38uACt/V0C",
            "Av8A/0kAAP7o/0kAAP7oAgL/AP2P/yn/Nf2P/yn/NQIC/wD/SQAAARj/SQAAARgCAv8A/Y//KQDL/Y//KQDLAgL/APux/6YB6/ux/6YB6wIC",
            "/wD8uACtAqP8uACtAqMCAv8A+jYD6wKP+jYD6wKPAgL/APe5BJIBD/e5BJIBDwIC/wD3uQSS/vH3uQSS/vECAv8A+jYD6/1x+jYD6/1xAgL/",
            "AP27Av/9cf27Av/9cQIC/wAAOAJY/vEAOAJY/vECAv8AADgCWAEPADgCWAEPAgL/AP27Av8Cj/27Av8CjwIC/wD7SwTuAcL7SwTuAcICAv8A",
            "+ZUFYAC7+ZUFYAC7AgL/APmVBWD/RfmVBWD/RQIC/wD7SwTu/j77SwTu/j4CAv8A/bcES/4+/bcES/4+AgL/AP9tA9n/Rf9tA9n/RQIC/wD/",
            "bQPZALv/bQPZALsCAv8A/bcESwHC/bcESwHCAwSbAwPdATEEG/w2AMYDtAMEnwMDzgDKA+n8MQBmA3UDBIEDBo7/6wZA/e//MQX1AwSCAwZ/",
            "/4QGDv3q/tEFtQQDgAMAkv6hBp4KEf92BpIEA4ADAI3+QQZeCgL/DwZgBAODAwE3/8IE3wqCAF8EoAQDgwMBMv9iBJ8Kc//4BG4EA4ADADcB",
            "ygHiCJQCAwGaBAOAAwAyAWoBowiFAZwBZwMErgMDqAIaAkb8WAHnAf8DBLgDA5kBswIU/FMBhwG/Bwf/AAgbAqsAWwgbAqsAWwcH/wAHhgKx",
            "AJ0HhgKxAJ0HB/8AB4YCsQBbB4YCsQBbBwf/AAgbAqsAswgbAqsAswcH/wAHhgKxALMHhgKxALMHB/8AB5ADtgBbB5ADtgBbBwf/AAedBPsA",
            "WwedBPsAWwcH/wAIMwT1AFsIMwT1AFsHB/8AB50E+wCzB50E+wCzBwf/AAgzBPUAswgzBPUAswcH/wAHkAO2AEUHkAO2AEUHB/8AB4ECLwCd",
            "B4ECLwCdBwf/AAeGArEARQeGArEARQcH/wAHhgKx/+wHhgKx/+wHB/8AB5ADtv/WB5ADtv/WBwf/AAeQA7b/7AeQA7b/7AcH/wAHhgKx/9YH",
            "hgKx/9YHB/8AB4ECL/+TB4ECL/+TBwf/AAeGArH/kweGArH/kwcH/wAHkAO2AJ0HkAO2AJ0HB/8ACBsCq/99CBsCq/99Bwf/AAeGArH/fQeG",
            "ArH/fQcH/wAIGwKr/9YIGwKr/9YHB/8ACDME9f/WCDME9f/WBwf/AAedBPv/1gedBPv/1gcH/wAGyQO+AJ0GyQO+AJ0HB/8ABskDvv+TBskD",
            "vv+TBwf/AAeQA7b/kweQA7b/kwcH/wAHoAU8/+wHoAU8/+wHB/8ACDUFNv/sCDUFNv/sBwf/AAgbAqv/7AgbAqv/7AcH/wAIGwKrAEUIGwKr",
            "AEUHB/8ACDUFNgBFCDUFNgBFBwf/AAegBTwARQegBTwARQcH/wAGugI4AJ0GugI4AJ0HB/8ABroCOP+TBroCOP+TBwf/AAedBPv/fQedBPv/",
            "fQcH/wAIMwT1/30IMwT1/30FBp8DA80AxgPn/DEAYgNyBQabAwPcAS0EGfw2AMIDsgUGggMGfv+ABgz96v7OBbMFBoEDBo3/5wY+/e7/LQXz",
            "BgWAAwCN/j0GXAoB/wsGXgYFgAMAkf6dBpsKEP9yBpAGBYMDATL/XgSdCnL/9ARsBgWDAwE3/74E3AqBAFsEngYFgAMAMgFnAaAIhAGYAWYG",
            "BYADADcBxwHgCJMB/wGYBQa4AwOYAa8CEvxTAYQBvQUGrgMDpwIWAkT8WAHjAfwICP8ACBsCqwAqCBsCqwAqCAj/AAeGArEAbQeGArEAbQgI",
            "/wAHhgKxACoHhgKxACoICP8ACBsCqwCDCBsCqwCDCAj/AAeGArEAgweGArEAgwgI/wAHkAO2ACoHkAO2ACoICP8AB50E+wAqB50E+wAqCAj/",
            "AAgzBPUAKggzBPUAKggI/wAHnQT7AIMHnQT7AIMICP8ACDME9QCDCDME9QCDCAj/AAeQA7YAFAeQA7YAFAgI/wAHgQIvAG0HgQIvAG0ICP8A",
            "B4YCsQAUB4YCsQAUCAj/AAeGArH/uweGArH/uwgI/wAHkAO2/6UHkAO2/6UICP8AB5ADtv+7B5ADtv+7CAj/AAeGArH/pQeGArH/pQgI/wAH",
            "gQIv/2MHgQIv/2MICP8AB4YCsf9jB4YCsf9jCAj/AAeQA7YAbQeQA7YAbQgI/wAIGwKr/00IGwKr/00ICP8AB4YCsf9NB4YCsf9NCAj/AAgb",
            "Aqv/pQgbAqv/pQgI/wAIMwT1/6UIMwT1/6UICP8AB50E+/+lB50E+/+lCAj/AAbJA74AbQbJA74AbQgI/wAGyQO+/2MGyQO+/2MICP8AB5AD",
            "tv9jB5ADtv9jCAj/AAegBTz/uwegBTz/uwgI/wAINQU2/7sINQU2/7sICP8ACBsCq/+7CBsCq/+7CAj/AAgbAqsAFAgbAqsAFAgI/wAINQU2",
            "ABQINQU2ABQICP8AB6AFPAAUB6AFPAAUCAj/AAa6AjgAbQa6AjgAbQgI/wAGugI4/2MGugI4/2MICP8AB50E+/9NB50E+/9NCAj/AAgzBPX/",
            "TQgzBPX/TQAA/wAA0/m3AP4A0/m3AP4AAP8AAhj4FgCZAhj4FgCZAAD/AAM2+BYBcAM2+BYBcAAA/wACr/m3AmYCr/m3AmYAAP8AANP5t/8C",
            "ANP5t/8CAAD/AAIY+Bb/ZwIY+Bb/ZwAA/wADNvgW/pADNvgW/pAAAP8AAq/5t/2aAq/5t/2aAAD/AAVR+bf9mgVR+bf9mgAA/wAEyvgW/pAE",
            "yvgW/pAAAP8ABy35t/8CBy35t/8CAAD/AAXo+Bb/ZwXo+Bb/ZwAA/wAF6PgWAJkF6PgWAJkAAP8ABy35twD+By35twD+AAD/AATK+BYBcATK",
            "+BYBcAAA/wAFUfm3AmYFUfm3AmYAAP8AAJ38kQEPAJ38kQEPAAD/AAKZ/JECjwKZ/JECjwAA/wAAnfyR/vEAnfyR/vEAAP8AApn8kf1xApn8",
            "kf1xAAD/AAVn/JH9cQVn/JH9cQAA/wAHY/yR/vEHY/yR/vEAAP8AB2P8kQEPB2P8kQEPAAD/AAVn/JECjwVn/JECjwAA/wAC5/8DAgAC5/8D",
            "AgAAAP8AAVv/AwDUAVv/AwDUAAD/AAFb/wP/LAFb/wP/LAAA/wAC5/8D/gAC5/8D/gAAAP8ABRn/A/4ABRn/A/4AAAD/AAal/wP/LAal/wP/",
            "LAAA/wAGpf8DANQGpf8DANQAAP8ABRn/AwIABRn/AwIAAAAAAQACAAAAAwABAAAAAAAEAAUAAQAAAAQAAQADAAAABgAHAAUAAAAGAAUABAAA",
            "AAYACAAHAAAACQAIAAYAAAAJAAoACAAAAAsACgAJAAAACwAMAAoAAAANAAwACwAAAA4ADwAMAAAADgAMAA0AAAAAAAIADwAAAAAADwAOAAAA",
            "AwAQABEAAAADAAAAEAAAABEABAADAAAAEgAEABEAAAATAAYABAAAABMABAASAAAAFAAJAAYAAAAUAAYAEwAAAAsAFAAVAAAACwAJABQAAAAV",
            "AA0ACwAAABYADQAVAAAADQAXAA4AAAANABYAFwAAABAAAAAOAAAAEAAOABcAAAAYABEAEAAAABgAEAAZAAAAGgASABEAAAAaABEAGAAAABoA",
            "EwASAAAAGwATABoAAAAcABQAEwAAABwAEwAbAAAAHQAVABQAAAAdABQAHAAAAB4AFgAVAAAAHgAVAB0AAAAXAB4AHwAAABcAFgAeAAAAGQAQ",
            "ABcAAAAZABcAHwAAAAoADAAPAAAACAAPAAIAAAAIAAoADwAAAAcAAQAFAAAABwACAAEAAAAHAAgAAgAAAB8AHAAZAAAAHwAeAB0AAAAfAB0A",
            "HAAAABoAGAAbAAAAGAAZABsAAAAZABwAGwAAACAAIQAiAQAAIQAjACIBAAAiACMAJAEAACMAJQAkAQAAJAAlACYBAAAlACcAJgEAACYAJwAg",
            "AQAAJwAhACABAAAgACIAJAEAACYAIAAkAQAAJQAjACEBAAAlACEAJwEAACgAKQAqAgAAKgApACsCAAArACkALAIAACkALQAsAgAALAAtAC4C",
            "AAAtAC8ALgIAAC4ALwAwAgAALwAxADACAAAwADEAKgIAADEAKAAqAgAALgAwACoCAAAuACoALAIAACwAKgArAgAAKAAxAC8CAAAtACgALwIA",
            "ACkAKAAtAgAAMgAzADQDAAAzADUANAMAADQANQA2AwAANQA3ADYDAAA2ADcAOAMAADcAOQA4AwAAOAA5ADoDAAA5ADsAOgMAADoAOwA8AwAA",
            "OgA8AD0DAAA9ADwAMgMAADwAMwAyAwAANgA4ADQDAAA4ADoANAMAADoAPQA0AwAAPQAyADQDAAA1ADkANwMAADUAOwA5AwAANQA8ADsDAAA1",
            "ADMAPAMAAD4APwBABAAAPwBBAEAEAABAAEEAQgQAAEAAQgBDBAAAQwBCAEQEAABDAEQARQQAAEUARABGBAAARQBGAEcEAABHAEYASAQAAEYA",
            "SQBIBAAASABJAEoEAABJAEsASgQAAEoASwBMBAAASwBNAEwEAABMAE0APwQAAEwAPwA+BAAARwBIAEoEAABHAEoATAQAAEMATABABAAAQwBF",
            "AEwEAABFAEcATAQAAEAATAA+BAAASwBJAEYEAABNAEsARgQAAEIARgBEBAAAQQBGAEIEAABGAD8ATQQAAEYAQQA/BAAATgBPAFADAABPAFEA",
            "UAMAAFAAUQBSAwAAUQBTAFIDAABSAFMAVAMAAFMAVQBUAwAAVABVAFYDAABVAFcAVgMAAFYAVwBYAwAAVwBZAFgDAABYAFkATgMAAFkATwBO",
            "AwAAVgBQAFQDAABSAFQAUAMAAFgATgBQAwAAVgBYAFADAABXAFEAWQMAAFEAVQBTAwAAUQBPAFkDAABXAFUAUQMAAFoAWwBcBAAAWwBdAFwE",
            "AABcAF0AXgQAAFwAXgBfBAAAXwBeAGAEAABfAGAAYQQAAGEAYABiBAAAYQBiAGMEAABjAGIAZAQAAGIAZQBkBAAAZABlAGYEAABkAGYAZwQA",
            "AGcAZgBoBAAAZgBpAGgEAABoAGkAWwQAAGgAWwBaBAAAYwBkAGcEAABjAGcAaAQAAGEAYwBfBAAAYwBaAFwEAABfAGMAXAQAAGMAaABaBAAA",
            "ZgBlAGIEAABpAGYAYgQAAF4AYgBgBAAAXQBiAF4EAABiAFsAaQQAAGIAXQBbBAAAagBrAGwFAABrAG0AbAUAAGwAbQBuBQAAbQBvAG4FAABu",
            "AG8AcAUAAG8AcQBwBQAAcQBrAHAFAABwAGsAagUAAGwAbgBwBQAAbABwAGoFAABxAG8AbQUAAGsAcQBtBQAAcgBzAHQGAAByAHQAdQYAAHYA",
            "dwBzBgAAdgBzAHIGAAB4AHYAeQYAAHgAdwB2BgAAegB4AHkGAAB7AHoAeQYAAHwAfQB6BgAAfAB6AHsGAAB+AH8AfQYAAH4AfQB8BgAAgAB/",
            "AH4GAACBAIAAfgYAAHQAgACBBgAAdQB0AIEGAAByAIIAgwYAAHIAdQCCBgAAdgByAIMGAACEAHYAgwYAAIUAeQB2BgAAhQB2AIQGAACFAHsA",
            "eQYAAIYAewCFBgAAfACGAIcGAAB8AHsAhgYAAH4AfACHBgAAiAB+AIcGAACJAIEAfgYAAIkAfgCIBgAAggB1AIEGAACCAIEAiQYAAIMAggCK",
            "BgAAiwCDAIoGAACMAIQAgwYAAIwAgwCLBgAAhACNAIUGAACEAIwAjQYAAIYAhQCNBgAAjgCGAI0GAACHAI4AjwYAAIcAhgCOBgAAkACIAIcG",
            "AACQAIcAjwYAAJEAiQCIBgAAkQCIAJAGAACKAIIAiQYAAIoAiQCRBgAAcwCAAHQGAAB/AHMAdwYAAHcAfQB/BgAAfwCAAHMGAAB4AHoAfQYA",
            "AHgAfQB3BgAAkQCLAIoGAACQAIwAiwYAAJAAiwCRBgAAjwCNAIwGAACPAI4AjQYAAI8AjACQBgAAkgCTAJQHAACTAJUAlAcAAJQAlQCWBwAA",
            "lQCXAJYHAACWAJcAmAcAAJcAmQCYBwAAmACZAJoHAACZAJsAmgcAAJoAmwCcBwAAmwCdAJwHAACcAJ0AkgcAAJ0AkwCSBwAAkgCUAJgHAACU",
            "AJYAmAcAAJwAkgCaBwAAkgCYAJoHAACZAJUAkwcAAJkAlwCVBwAAmwCTAJ0HAACbAJkAkwcAAJ4AnwCgCAAAoQCiAJ8IAAChAJ8AnggAAKMA",
            "pAClCAAAngCgAKMIAACeAKMApQgAAKYAogChCAAApwCmAKEIAACeAKcAoQgAAJ4ApQCnCAAAoACoAKMIAACpAKAAnwgAAKoAoACpCAAAqgCo",
            "AKAIAACrAKwArQgAAK4ArACrCAAArwCwAK4IAACvAKsAqggAAK8AqgCpCAAArwCuAKsIAACmAKQAsQgAALEApACjCAAAogCxAJ8IAACmALEA",
            "oggAAKUApgCnCAAApQCkAKYIAACyALAAswgAALQArgCwCAAAtACwALIIAACsAK4AtAgAALUAtgCsCAAAtQCsALQIAACjALcAsQgAAKgAtwCj",
            "CAAArQC4ALcIAACtALcAqAgAAKwAuACtCAAAuQC4AKwIAACtALoAuwgAALwAqwCtCAAAvACtALsIAAC9AKsAvAgAAL0AqgCrCAAAqACqAL0I",
            "AAC+AL8AqAgAAL4AqAC9CAAAnwDAAKkIAACfALcAwAgAALEAtwCfCAAAqQDBAK8IAACpAMAAwQgAALAAuAC5CAAAsADBALgIAACvAMEAsAgA",
            "ALMAwgDDCAAAsgCzAMMIAACyALUAtAgAALIAwwC1CAAArAC2ALkIAAC2AMIAuQgAALAAuQCzCAAAswC5AMIIAADDALYAtQgAAMMAwgC2CAAA",
            "qAC/AK0IAAC/ALoArQgAAMAAtwDBCAAAtwC4AMEIAAC7AL8AvggAALsAugC/CAAAvAC+AL0IAAC8ALsAvggAAMQAxQDGBwAAxQDHAMYHAADG",
            "AMcAyAcAAMcAyQDIBwAAyADJAMoHAADJAMsAygcAAMoAywDMBwAAywDNAMwHAADMAM0AzgcAAM0AzwDOBwAAzgDPAMQHAADPAMUAxAcAAMQA",
            "xgDKBwAAxgDIAMoHAADOAMQAzAcAAMQAygDMBwAAywDHAMUHAADLAMkAxwcAAM0AxQDPBwAAzQDLAMUHAADQANEA0ggAANMA1ADRCAAA0wDR",
            "ANAIAADVANYA1wgAANAA0gDVCAAA0ADVANcIAADYANQA0wgAANkA2ADTCAAA0ADZANMIAADQANcA2QgAANIA2gDVCAAA2wDSANEIAADcANIA",
            "2wgAANwA2gDSCAAA3QDeAN8IAADgAN4A3QgAAOEA4gDgCAAA4QDdANwIAADhANwA2wgAAOEA4ADdCAAA2ADWAOMIAADjANYA1QgAANQA4wDR",
            "CAAA2ADjANQIAADXANgA2QgAANcA1gDYCAAA5ADiAOUIAADmAOAA4ggAAOYA4gDkCAAA3gDgAOYIAADnAOgA3ggAAOcA3gDmCAAA1QDpAOMI",
            "AADaAOkA1QgAAN8A6gDpCAAA3wDpANoIAADeAOoA3wgAAOsA6gDeCAAA3wDsAO0IAADuAN0A3wgAAO4A3wDtCAAA7wDdAO4IAADvANwA3QgA",
            "ANoA3ADvCAAA8ADxANoIAADwANoA7wgAANEA8gDbCAAA0QDpAPIIAADjAOkA0QgAANsA8wDhCAAA2wDyAPMIAADiAOoA6wgAAOIA8wDqCAAA",
            "4QDzAOIIAADlAPQA9QgAAOQA5QD1CAAA5ADnAOYIAADkAPUA5wgAAN4A6ADrCAAA6AD0AOsIAADiAOsA5QgAAOUA6wD0CAAA9QDoAOcIAAD1",
            "APQA6AgAANoA8QDfCAAA8QDsAN8IAADyAOkA8wgAAOkA6gDzCAAA7QDxAPAIAADtAOwA8QgAAO4A8ADvCAAA7gDtAPAIAAD2APcA+AkAAPYA",
            "+AD5CQAA+gD7APcJAAD6APcA9gkAAPoA/AD7CQAA/QD8APoJAAD+AP8A/AkAAP4A/AD9CQABAAEBAP8JAAEAAP8A/gkAAQABAgEBCQABAwEC",
            "AQAJAAEEAQMBBQkAAQQBAgEDCQABBQD4AQQJAAD5APgBBQkAAQYA9gD5CQABBgD5AQcJAAEGAPoA9gkAAQgA+gEGCQABCAD9APoJAAEJAP0B",
            "CAkAAQoA/gD9CQABCgD9AQkJAAD+AQsBAAkAAP4BCgELCQABDAEDAQAJAAEMAQABCwkAAQUBDAENCQABBQEDAQwJAAEHAPkBBQkAAQcBBQEN",
            "CQABDgEGAQcJAAEPAQYBDgkAARABCAEGCQABEAEGAQ8JAAERAQkBCAkAAREBCAEQCQABEgEKAQkJAAESAQkBEQkAAQsBEgETCQABCwEKARIJ",
            "AAEUAQwBCwkAARQBCwETCQABDAEVAQ0JAAEMARQBFQkAAQ4BBwENCQABDgENARUJAAD4APcBBAkAAPcBAgEECQAA9wD7AQIJAAD7APwBAQkA",
            "APwA/wEBCQABAgD7AQEJAAEVAQ8BDgkAAQ8BFAEQCQABDwEVARQJAAETAREBEAkAARMBEgERCQABEwEQARQJAA=="
        ).joinToString("")
    }

    private val FROG_KERNELCAD_CC0_B64: String by lazy {
        arrayOf(
            "Q0MwTQEcAfAFAOfhnz15LhsbG/TnWlqnPQAA/wAGQP1FAs0GQP1FAs0AAP8AAF7+BAHsAF7+BAHsAAD/AABe/gT+FABe/gT+FAAA/wAGQP1F",
            "/TMGQP1F/TMAAP8AAGn+VQI9AGn+VQI9AAD/AAZO/aoDMwZO/aoDMwAA/wAAgP72Aj0AgP72Aj0AAP8ABmr+dAMzBmr+dAMzAAD/AAZ4/tgC",
            "zQZ4/tgCzQAA/wAAi/9GAewAi/9GAewAAP8AAIv/Rv4UAIv/Rv4UAAD/AAZ4/tj9MwZ4/tj9MwAA/wAGav50/M0Gav50/M0AAP8AAID+9v3D",
            "AID+9v3DAAD/AAZO/ar8zQZO/ar8zQAA/wAAaf5V/cMAaf5V/cMAAP8AAk8CHP8zAk8CHP8zAAD/AAJPAhz9mgJPAhz9mgAA/wACPgGj/ZoC",
            "PgGj/ZoAAP8AAj4Bo/8zAj4Bo/8zAAD/AAOEAdL/MwOEAdL/MwAA/wADcwFa/zMDcwFa/zMAAP8AA4QB0v2aA4QB0v2aAAD/AANzAVr9mgNz",
            "AVr9mgAA/wADsQFLAo8DsQFLAo8AAP8AA9gCZQD2A9gCZQD2AAD/AAOxAUsA9gOxAUsA9gAA/wAD2AJlAo8D2AJlAo8AAP8ABOYBAgKPBOYB",
            "AgKPAAD/AAUNAhwCjwUNAhwCjwAA/wAE5gECAPYE5gECAPYAAP8ABQ0CHAD2BQ0CHAD2AAD/AADcAnQAzQDcAnQAzQAA/wAA3AJ0/zMA3AJ0",
            "/zMAAP8AAMwB+/8zAMwB+/8zAAD/AADMAfsAzQDMAfsAzQAA/wACEQIqAM0CEQIqAM0AAP8AAgEBsgDNAgEBsgDNAAD/AAIRAir/MwIRAir/",
            "MwAA/wACAQGy/zMCAQGy/zMAAP8ABy4ChP5GBy4ChP5GAAD/AAcuAoT9PwcuAoT9PwAA/wAHEQGy/T8HEQGy/T8AAP8ABxEBsv5GBxEBsv5G",
            "AAD/AAeRAmz+RgeRAmz+RgAA/wAHcwGb/kYHcwGb/kYAAP8AB3MBm/0/B3MBm/0/AAD/AAeRAmz9PweRAmz9PwAA/wAFHwJB/cMFHwJB/cMA",
            "AP8ABSkBG/3DBSkBG/3DAAD/AAWlAP7+3gWlAP7+3gAA/wAFtAIe/xcFtAIe/xcAAP8ABbQCHvxuBbQCHvxuAAD/AAWlAP78pwWlAP78pwAA",
            "/wAG3AHY/G4G3AHY/G4AAP8ABpwAw/ynBpwAw/ynAAD/AAdxAbT9wwdxAbT9wwAA/wAHGACm/cMHGACm/cMAAP8ABtwB2P8XBtwB2P8XAAD/",
            "AAacAMP+3gacAMP+3gAA/wAFtgNB/cMFtgNB/cMAAP8ABhMDK/6XBhMDK/6XAAD/AAYTAyv87gYTAyv87gAA/wAGzAL//O4GzAL//O4AAP8A",
            "BykC6f3DBykC6f3DAAD/AAbMAv/+lwbMAv/+lwAA/wAHEQGyAsEHEQGyAsEAAP8ABy4ChAG6By4ChAG6AAD/AAcRAbIBugcRAbIBugAA/wAH",
            "LgKEAsEHLgKEAsEAAP8AB5ECbALBB5ECbALBAAD/AAdzAZsCwQdzAZsCwQAA/wAHkQJsAboHkQJsAboAAP8AB3MBmwG6B3MBmwG6AAD/AAUf",
            "AkECPQUfAkECPQAA/wAFKQEbAj0FKQEbAj0AAP8ABaUA/gNZBaUA/gNZAAD/AAW0Ah4DkgW0Ah4DkgAA/wAFtAIeAOkFtAIeAOkAAP8ABaUA",
            "/gEiBaUA/gEiAAD/AAbcAdgA6QbcAdgA6QAA/wAGnADDASIGnADDASIAAP8AB3EBtAI9B3EBtAI9AAD/AAcYAKYCPQcYAKYCPQAA/wAG3AHY",
            "A5IG3AHYA5IAAP8ABpwAwwNZBpwAwwNZAAD/AAW2A0ECPQW2A0ECPQAA/wAGEwMrAxIGEwMrAxIAAP8ABhMDKwFpBhMDKwFpAAD/AAbMAv8B",
            "aQbMAv8BaQAA/wAHKQLpAj0HKQLpAj0AAP8ABswC/wMSBswC/wMSAAD/AAcM/aMCwQcM/aMCwQAA/wAE0v3GAzME0v3GAzMAAP8ABNL9xvzN",
            "BNL9xvzNAAD/AAcM/aP9PwcM/aP9PwAA/wAHFv3rAwoHFv3rAwoAAP8ABN7+FgOFBN7+FgOFAAD/AAT0/rcDhQT0/rcDhQAA/wAHKv58AwoH",
            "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",
            "FQATAQAAEgAXABUBAAAQABQAEQEAABQAFgARAQAAGAAZABoBAAAYABsAGQEAABwAGwAYAQAAHAAdABsBAAAeAB0AHAEAAB4AHwAdAQAAGgAf",
            "AB4BAAAaABkAHwEAABoAHAAYAQAAGgAeABwBAAAbAB0AGQEAAB0AHwAZAQAAIAAhACIBAAAjACAAIgEAACQAIAAjAQAAJQAkACMBAAAmACQA",
            "JQEAACcAJgAlAQAAIQAmACcBAAAiACEAJwEAACIAJQAjAQAAIgAnACUBAAAgACQAIQEAACQAJgAhAQAAKAApACoCAAArACgAKgIAACsALAAo",
            "AgAALQAsACsCAAAuACwALQIAAC4ALwAsAgAALgApAC8CAAAqACkALgIAACoALQArAgAAKgAuAC0CAAAoACwAKQIAACwALwApAgAAMAAxADID",
            "AAAwADIAMwMAADQANQAxAwAANAAxADADAAA2ADcANQMAADYANQA0AwAAOAA5ADcDAAA4ADcANgMAADoAOwA5AwAAOgA5ADgDAAAzADIAOwMA",
            "ADMAOwA6AwAAPAAwADMDAAA8ADMAPQMAAD4ANAAwAwAAPgAwADwDAAA/ADYANAMAAD8ANAA+AwAAQAA4ADYDAABAADYAPwMAAEAAOgA4AwAA",
            "QQA6AEADAAA9ADMAOgMAAD0AOgBBAwAAMgAxADkDAAAxADUAOQMAADUANwA5AwAAOwAyADkDAAA/ADwAPQMAAD8APgA8AwAAQAA9AEEDAABA",
            "AD8APQMAAEIAQwBEAgAAQgBFAEMCAABCAEYARQIAAEcARgBCAgAASABGAEcCAABJAEgARwIAAEkAQwBIAgAARABDAEkCAABEAEcAQgIAAEQA",
            "SQBHAgAARQBGAEMCAABGAEgAQwIAAEoASwBMAwAASgBMAE0DAABOAE8ASwMAAE4ASwBKAwAAUABRAE8DAABQAE8ATgMAAFIAUwBRAwAAUgBR",
            "AFADAABUAFUAUwMAAFQAUwBSAwAATQBMAFUDAABNAFUAVAMAAFYASgBNAwAAVgBNAFcDAABYAE4ASgMAAFgASgBWAwAAWQBQAE4DAABZAE4A",
            "WAMAAFoAUgBQAwAAWgBQAFkDAABbAFQAUgMAAFsAUgBaAwAAVwBNAFQDAABXAFQAWwMAAEwASwBRAwAASwBPAFEDAABVAEwAUQMAAFUAUQBT",
            "AwAAWQBWAFcDAABZAFgAVgMAAFkAVwBbAwAAWgBZAFsDAABcAF0AXgAAAFwAXgBfAAAAYABhAF0AAABgAF0AXAAAAGIAYABjAAAAYgBhAGAA",
            "AABjAGQAYgAAAGUAZABjAAAAZgBkAGUAAABnAGYAZQAAAGgAaQBmAAAAaABmAGcAAABqAGsAaQAAAGoAaQBoAAAAXgBqAF8AAABeAGsAagAA",
            "AGwAXABfAAAAbABfAG0AAABcAG4AYAAAAFwAbABuAAAAYwBuAG8AAABjAGAAbgAAAGUAbwBwAAAAZQBjAG8AAABxAGcAZQAAAHEAZQBwAAAA",
            "cgBoAGcAAAByAGcAcQAAAHMAagBoAAAAcwBoAHIAAABfAHMAbQAAAF8AagBzAAAAaQBrAGYAAABrAF4AZgAAAF4AXQBkAAAAXQBhAGQAAABh",
            "AGIAZAAAAGYAXgBkAAAAcgBtAHMAAABxAG0AcgAAAG8AbgBsAAAAcABsAG0AAABwAG0AcQAAAHAAbwBsAAAAdAB1AHYEAAB0AHcAdQQAAHQA",
            "eAB3BAAAeQB0AHoEAAB5AHgAdAQAAHUAdwB7BAAAdQB7AHwEAAB1AHwAdgQAAHYAfAB9BAAAfgB/AIAEAACBAIAAggQAAH0AfgCABAAAdgCA",
            "AIEEAAB2AH0AgAQAAHQAdgCBBAAAgwCEAH4EAACDAH4AfQQAAIUAgwCGBAAAhQCEAIMEAACHAIUAhgQAAIcAhgCIBAAAegB0AIEEAACIAHoA",
            "iQQAAHoAgQCJBAAAhwCIAIkEAAB5AHoAiAQAAIYAeAB5BAAAhgCKAHgEAACIAIYAeQQAAIMAigCGBAAAeAB7AHcEAACKAHsAeAQAAIMAewCK",
            "BAAAfACDAH0EAAB8AHsAgwQAAIkAgQCLBAAAgQCCAIsEAACMAIQAhwQAAIQAhQCHBAAAjQB+AIwEAAB+AIQAjAQAAI4AfwB+BAAAjgB+AI0E",
            "AACPAIAAfwQAAI8AfwCOBAAAiwCCAI8EAACCAIAAjwQAAIsAjwCJBAAAjwCOAI0EAACNAIwAhwQAAIkAjwCHBAAAjwCNAIcEAACQAJEAkgQA",
            "AJAAkwCRBAAAkACSAJQEAACSAJEAlQQAAJIAlQCWBAAAlACSAJcEAACSAJYAlwQAAJgAmQCaBAAAkACbAJwEAACQAJoAmwQAAJQAmACaBAAA",
            "lACaAJAEAACdAJAAnAQAAJcAmACUBAAAngCfAJgEAACeAJcAoAQAAJ4AmACXBAAAnQCTAJAEAACdAKEAkwQAAKIAnQCjBAAAogChAJ0EAACT",
            "AJUAkQQAAKEAlQCTBAAAoAChAKIEAACgAJUAoQQAAKQAoACiBAAAlgCgAJcEAACWAJUAoAQAAKUAnACmBAAAnACbAKYEAACnAJ4ApAQAAJ4A",
            "oACkBAAApwCkAKMEAACjAJ0ApQQAAJ0AnAClBAAApwCjAKUEAACoAJ8ApwQAAJ8AngCnBAAAqQCYAKgEAACYAJ8AqAQAAKoAmQCYBAAAqgCY",
            "AKkEAACrAJoAmQQAAKsAmQCqBAAApgCbAKsEAACbAJoAqwQAAKQAogCjBAAApgCrAKUEAACrAKoAqQQAAKkAqACnBAAApQCrAKcEAACrAKkA",
            "pwQAAKwArQCuBAAArgCvAKwEAACsALAArQQAALAArACxBAAAsACxALIEAACwALIAswQAALAAswCtBAAAtAC1ALYEAACtALYAtwQAALgArQC3",
            "BAAAswC0ALYEAACzALYArQQAAK4ArQC4BAAAuQC6ALQEAAC5ALQAswQAALsAuQCuBAAAuwC6ALkEAAC7AK4AuAQAALkArwCuBAAAuQC8AK8E",
            "AACvALEArAQAALwAsQCvBAAAsQC8ALkEAACzALEAuQQAALMAsgCxBAAAvQC3AL4EAAC3ALYAvgQAAL8AuAC9BAAAuAC3AL0EAAC+ALYAwAQA",
            "ALYAtQDABAAAwQC7AL8EAAC7ALgAvwQAAMAAtQDCBAAAtQC0AMIEAADDALoAwQQAALoAuwDBBAAAwgC0AMMEAAC0ALoAwwQAAL4AwADCBAAA",
            "vQC+AL8EAAC+AMIAvwQAAMIAwwDBBAAAvwDCAMEEAADEAMUAxgQAAMQAxgDHBAAAyADJAMUEAADIAMUAxAQAAMgAygDJBAAAywDKAMgEAADL",
            "AMYAygQAAMcAxgDLBAAAyQDKAMYEAADFAMkAxgQAAMcAywDIBAAAxwDIAMQEAADMAM0AzgQAAMwAzgDPBAAA0ADRAM0EAADQAM0AzAQAANAA",
            "0gDRBAAA0wDSANAEAADTAM4A0gQAAM8AzgDTBAAAzQDSAM4EAADNANEA0gQAAM8A0wDMBAAA0wDQAMwEAADUANUA1gQAANYA1wDUBAAA1ADY",
            "ANUEAADYANQA2QQAANgA2QDaBAAA2ADaANsEAADYANsA1QQAANwA3QDeBAAA1QDcAN4EAADWAN4A3wQAANYA1QDeBAAA4ADWAN8EAADbAOEA",
            "3AQAANsA3ADVBAAA4gDWAOAEAADjANsA4gQAAOMA4gDgBAAA4wDhANsEAADiANcA1gQAAOIA5ADXBAAA5ADZANQEAADXAOQA1AQAANkA5ADi",
            "BAAA2wDZAOIEAADbANoA2QQAAOUA3wDmBAAA3wDeAOYEAADnAOAA5QQAAOAA3wDlBAAA5gDeAOgEAADeAN0A6AQAAOkA4wDnBAAA4wDgAOcE",
            "AADoAN0A6gQAAN0A3ADqBAAA6wDhAOkEAADhAOMA6QQAAOoA3ADrBAAA3ADhAOsEAADmAOgA6gQAAOUA5gDnBAAA5gDqAOcEAADqAOsA6QQA",
            "AOcA6gDpBAAA7ADtAO4EAADvAO0A7AQAAPAA8QDtBAAA8ADtAO8EAADyAPMA8QQAAPIA8QDwBAAA8gDuAPMEAADsAO4A8gQAAO0A8wDuBAAA",
            "8QDzAO0EAADsAPIA7wQAAO8A8gDwBAAA9AD1APYEAAD0APYA9wQAAPgA+QD1BAAA+AD1APQEAAD6APsA+QQAAPoA+QD4BAAA9wD2APsEAAD3",
            "APsA+gQAAPkA+wD2BAAA9QD5APYEAAD3APoA+AQAAPQA9wD4BAAA/AD9AP4EAAD8AP4A/wQAAQAA/AEBBAABAAD9APwEAAECAQEBAwQAAQIB",
            "AAEBBAABBAEFAQIEAAEEAQIBAwQAAQYBBwEFBAABBgEFAQQEAAEIAQkBBwQAAQgBBwEGBAABCgELAQkEAAEKAQkBCAQAAP8A/gELBAAA/wEL",
            "AQoEAAEMAPwA/wQAAQwA/wENBAABAQEMAQ4EAAEBAPwBDAQAAQ4BAwEBBAABDwEDAQ4EAAEEAQ8BEAQAAQQBAwEPBAABEQEGAQQEAAERAQQB",
            "EAQAARIBCAEGBAABEgEGAREEAAEIARMBCgQAAQgBEgETBAABDQD/AQoEAAENAQoBEwQAAQwBDQEUBAABFQEMARQEAAEOARUBFgQAAQ4BDAEV",
            "BAABFgEPAQ4EAAEXAQ8BFgQAARABFwEYBAABEAEPARcEAAEZAREBEAQAARkBEAEYBAABGgESAREEAAEaAREBGQQAARsBEwESBAABGwESARoE",
            "AAEUAQ0BEwQAARQBEwEbBAABCwD+AQkEAAEJAP4BBwQAAP0BAAECBAAA/gD9AQUEAAD9AQIBBQQAAQcA/gEFBAABGgEUARsEAAEZARUBFAQA",
            "ARkBFAEaBAABGAEWARUEAAEYARcBFgQAARgBFQEZBAA="
        ).joinToString("")
    }

    private const val MAX_VERTS = 4096
    private const val MAX_BONES = 32
    private val worldVx = FloatArray(MAX_VERTS)
    private val worldVy = FloatArray(MAX_VERTS)
    private val worldVz = FloatArray(MAX_VERTS)
    private val vertNx = FloatArray(MAX_VERTS)
    private val vertNy = FloatArray(MAX_VERTS)
    private val vertNz = FloatArray(MAX_VERTS)
    private val smoothTriCoords = FloatArray(18)
    private val smoothTriColors = IntArray(3)
    private val scrVx = FloatArray(MAX_VERTS)
    private val scrVy = FloatArray(MAX_VERTS)
    private val scrVd = FloatArray(MAX_VERTS)
    private val scrVis = BooleanArray(MAX_VERTS)
    private val pTmp = FloatArray(4)

    private val bSx = FloatArray(MAX_BONES)
    private val bSy = FloatArray(MAX_BONES)
    private val bSz = FloatArray(MAX_BONES)
    private val bTx = FloatArray(MAX_BONES)
    private val bTy = FloatArray(MAX_BONES)
    private val bTz = FloatArray(MAX_BONES)
    private val bNx = FloatArray(MAX_BONES)
    private val bNy = FloatArray(MAX_BONES)
    private val bNz = FloatArray(MAX_BONES)
    private val bRx = FloatArray(MAX_BONES)
    private val bRy = FloatArray(MAX_BONES)
    private val bRz = FloatArray(MAX_BONES)
    private val bLen = FloatArray(MAX_BONES)
    private val bSwell = FloatArray(MAX_BONES) { 1.0f }

    private fun prepareBoneSwells(ag: AnimalStructuralGraph, nb: Int) {
        for (i in 0 until MAX_BONES) bSwell[i] = 1.0f
        val breathPhase = sin(ag.idleClockSec * 2.4f + (ag.animalId.hashCode() and 0xFF) * 0.2f)
        for (bIdx in 0 until nb) {
            val bn = ag.bones[bIdx]
            var swell = 1.0f
            if (bIdx == 2 || bn.name.contains("thorax") || bn.name.contains("thoracic")) {
                swell += 0.048f * breathPhase
            }
            var maxAct = 0f
            for (act in ag.actuators) {
                if (act.origins.any { it.boneId == bn.id } || act.insertions.any { it.boneId == bn.id }) {
                    if (act.activation > maxAct) maxAct = act.activation
                }
            }
            swell += 0.075f * maxAct.coerceIn(0f, 1f)
            bSwell[bIdx] = swell.coerceIn(0.92f, 1.15f)
        }
    }

    private fun decodeBase64Pure(src: String): ByteArray {
        val cleanLen = src.count { it != '\n' && it != '\r' && it != ' ' && it != '=' }
        val outLen = (cleanLen * 3) / 4
        val out = ByteArray(outLen)
        var acc = 0
        var bits = 0
        var o = 0
        for (i in src.indices) {
            val c = src[i]
            val v = when (c) {
                in 'A'..'Z' -> c.code - 'A'.code
                in 'a'..'z' -> c.code - 'a'.code + 26
                in '0'..'9' -> c.code - '0'.code + 52
                '+' -> 62
                '/' -> 63
                else -> -1
            }
            if (v < 0) continue
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                if (o < outLen) {
                    out[o++] = ((acc ushr bits) and 0xFF).toByte()
                }
            }
        }
        return if (o == outLen) out else out.copyOf(o)
    }

    private fun parseCc0Mesh(
        tag: String,
        attribution: String,
        url: String,
        b64: String,
    ): CompiledCc0LbsMesh {
        val raw = decodeBase64Pure(b64)
        fun u8(off: Int): Int = raw[off].toInt() and 0xFF
        fun u16(off: Int): Int = (u8(off) shl 8) or u8(off + 1)
        fun s16(off: Int): Int = u16(off).toShort().toInt()

        val vc = u16(4)
        val tc = u16(6)
        val pc = u8(8)
        var off = 10
        val pal = IntArray(pc)
        for (i in 0 until pc) {
            val r = u8(off); val g = u8(off + 1); val b = u8(off + 2)
            pal[i] = Color.argb(255, r, g, b)
            off += 3
        }
        val bAArr = IntArray(vc)
        val bBArr = IntArray(vc)
        val wAArr = FloatArray(vc)
        val flArr = IntArray(vc)
        val utAArr = FloatArray(vc)
        val unAArr = FloatArray(vc)
        val urAArr = FloatArray(vc)
        val utBArr = FloatArray(vc)
        val unBArr = FloatArray(vc)
        val urBArr = FloatArray(vc)
        val invQ = 1.0f / 2048.0f
        for (i in 0 until vc) {
            bAArr[i] = u8(off)
            bBArr[i] = u8(off + 1)
            wAArr[i] = u8(off + 2) / 255.0f
            flArr[i] = u8(off + 3)
            utAArr[i] = s16(off + 4) * invQ
            unAArr[i] = s16(off + 6) * invQ
            urAArr[i] = s16(off + 8) * invQ
            utBArr[i] = s16(off + 10) * invQ
            unBArr[i] = s16(off + 12) * invQ
            urBArr[i] = s16(off + 14) * invQ
            off += 16
        }
        val i0Arr = IntArray(tc)
        val i1Arr = IntArray(tc)
        val i2Arr = IntArray(tc)
        val cArr = IntArray(tc)
        val pfArr = IntArray(tc)
        for (t in 0 until tc) {
            i0Arr[t] = u16(off)
            i1Arr[t] = u16(off + 2)
            i2Arr[t] = u16(off + 4)
            cArr[t] = u8(off + 6)
            pfArr[t] = u8(off + 7)
            off += 8
        }
        val rawMesh = CompiledCc0LbsMesh(
            speciesTag = tag,
            attributionLine = attribution,
            sourceUrl = url,
            vertCount = vc,
            triCount = tc,
            paletteArgb = pal,
            boneA = bAArr,
            boneB = bBArr,
            weightA01 = wAArr,
            vertFlags = flArr,
            utA = utAArr,
            unA = unAArr,
            urA = urAArr,
            utB = utBArr,
            unB = unBArr,
            urB = urBArr,
            triI0 = i0Arr,
            triI1 = i1Arr,
            triI2 = i2Arr,
            triPalIdx = cArr,
            triPartFlag = pfArr,
        )
        return enhanceKernelCadMeshAnatomicalFidelity(rawMesh)
    }

    /**
     * Stage 136 Anatomical Fidelity Upgrade for `kernelCAD` & CC0 fauna meshes:
     * Performs deterministic 1-pass midpoint triangle subdivision (4× triangle density),
     * Taubin (λ = +0.34, μ = -0.355) volume-preserving organic smoothing across local bone
     * coordinates, and smooth joint-boundary weight blending so limbs stay fused without gaps.
     */
    private fun enhanceKernelCadMeshAnatomicalFidelity(src: CompiledCc0LbsMesh): CompiledCc0LbsMesh {
        if (src.triCount <= 0 || src.vertCount <= 0) return src
        // Skip subdivision only if vertex budget would exceed MAX_VERTS
        val estMaxVerts = src.vertCount + (src.triCount * 3) / 2 + 16
        if (estMaxVerts > MAX_VERTS) return src

        val vCount = src.vertCount
        val tCount = src.triCount
        val boneAL = ArrayList<Int>(estMaxVerts)
        val boneBL = ArrayList<Int>(estMaxVerts)
        val wAL = ArrayList<Float>(estMaxVerts)
        val flL = ArrayList<Int>(estMaxVerts)
        val utAL = ArrayList<Float>(estMaxVerts); val unAL = ArrayList<Float>(estMaxVerts); val urAL = ArrayList<Float>(estMaxVerts)
        val utBL = ArrayList<Float>(estMaxVerts); val unBL = ArrayList<Float>(estMaxVerts); val urBL = ArrayList<Float>(estMaxVerts)

        for (i in 0 until vCount) {
            boneAL.add(src.boneA[i]); boneBL.add(src.boneB[i])
            wAL.add(src.weightA01[i]); flL.add(src.vertFlags[i])
            utAL.add(src.utA[i]); unAL.add(src.unA[i]); urAL.add(src.urA[i])
            utBL.add(src.utB[i]); unBL.add(src.unB[i]); urBL.add(src.urB[i])
        }

        val edgeMid = HashMap<Long, Int>(tCount * 2)
        fun midVert(u: Int, w: Int): Int {
            val a = min(u, w); val b = max(u, w)
            val key = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
            edgeMid[key]?.let { return it }
            val idx = boneAL.size
            if (idx >= MAX_VERTS) return a
            // Keep dominant bone binding at midpoints and blend weights smoothly across joint seams
            val sameBone = (src.boneA[a] == src.boneA[b])
            if (sameBone) {
                boneAL.add(src.boneA[a]); boneBL.add(src.boneB[a])
                wAL.add(0.5f * (src.weightA01[a] + src.weightA01[b]))
                utAL.add(0.5f * (src.utA[a] + src.utA[b])); unAL.add(0.5f * (src.unA[a] + src.unA[b])); urAL.add(0.5f * (src.urA[a] + src.urA[b]))
                utBL.add(0.5f * (src.utB[a] + src.utB[b])); unBL.add(0.5f * (src.unB[a] + src.unB[b])); urBL.add(0.5f * (src.urB[a] + src.urB[b]))
            } else {
                boneAL.add(src.boneA[a]); boneBL.add(src.boneA[b])
                wAL.add(0.5f)
                utAL.add(src.utA[a]); unAL.add(src.unA[a]); urAL.add(src.urA[a])
                utBL.add(src.utA[b]); unBL.add(src.unA[b]); urBL.add(src.urA[b])
            }
            flL.add(src.vertFlags[a] or src.vertFlags[b])
            edgeMid[key] = idx
            return idx
        }

        val i0L = ArrayList<Int>(tCount * 4)
        val i1L = ArrayList<Int>(tCount * 4)
        val i2L = ArrayList<Int>(tCount * 4)
        val palL = ArrayList<Int>(tCount * 4)
        val pfL = ArrayList<Int>(tCount * 4)
        for (t in 0 until tCount) {
            val a = src.triI0[t]; val b = src.triI1[t]; val c = src.triI2[t]
            val p = src.triPalIdx[t]; val f = src.triPartFlag[t]
            val ab = midVert(a, b); val bc = midVert(b, c); val ca = midVert(c, a)
            if (ab != a && bc != b && ca != c) {
                i0L.add(a); i1L.add(ab); i2L.add(ca); palL.add(p); pfL.add(f)
                i0L.add(ab); i1L.add(b); i2L.add(bc); palL.add(p); pfL.add(f)
                i0L.add(ca); i1L.add(bc); i2L.add(c); palL.add(p); pfL.add(f)
                i0L.add(ab); i1L.add(bc); i2L.add(ca); palL.add(p); pfL.add(f)
            } else {
                i0L.add(a); i1L.add(b); i2L.add(c); palL.add(p); pfL.add(f)
            }
        }

        val nv = boneAL.size
        val nt = i0L.size
        val utAOut = FloatArray(nv) { utAL[it] }
        val unAOut = FloatArray(nv) { unAL[it] }
        val urAOut = FloatArray(nv) { urAL[it] }
        val boneAOut = IntArray(nv) { boneAL[it] }
        val boneBOut = IntArray(nv) { boneBL[it] }
        val wAOut = FloatArray(nv) { wAL[it] }

        // Volume-preserving Taubin smoothing within same-bone regions (eliminates blocky low-poly facets!)
        val adjSumN = FloatArray(nv)
        val adjSumR = FloatArray(nv)
        val adjCnt = IntArray(nv)
        val factors = floatArrayOf(0.32f, -0.335f)
        for (lam in factors) {
            for (v in 0 until nv) { adjSumN[v] = 0f; adjSumR[v] = 0f; adjCnt[v] = 0 }
            for (t in 0 until nt) {
                val a = i0L[t]; val b = i1L[t]; val c = i2L[t]
                if (boneAOut[a] == boneAOut[b]) {
                    adjSumN[a] += unAOut[b]; adjSumR[a] += urAOut[b]; adjCnt[a]++
                    adjSumN[b] += unAOut[a]; adjSumR[b] += urAOut[a]; adjCnt[b]++
                }
                if (boneAOut[b] == boneAOut[c]) {
                    adjSumN[b] += unAOut[c]; adjSumR[b] += urAOut[c]; adjCnt[b]++
                    adjSumN[c] += unAOut[b]; adjSumR[c] += urAOut[b]; adjCnt[c]++
                }
                if (boneAOut[c] == boneAOut[a]) {
                    adjSumN[c] += unAOut[a]; adjSumR[c] += urAOut[a]; adjCnt[c]++
                    adjSumN[a] += unAOut[c]; adjSumR[a] += urAOut[c]; adjCnt[a]++
                }
            }
            for (v in 0 until nv) {
                val k = adjCnt[v]
                if (k >= 2) {
                    val inv = 1.0f / k.toFloat()
                    unAOut[v] += lam * (adjSumN[v] * inv - unAOut[v])
                    urAOut[v] += lam * (adjSumR[v] * inv - urAOut[v])
                }
            }
        }

        // Keep pre-baked bind-pose boneB frames intact — never overwrite boneB with a parent bone without
        // transforming (utB, unB, urB) into the parent's local frame (prevents spiky leg-joint inversion artifacts on Deer!).

        return CompiledCc0LbsMesh(
            speciesTag = src.speciesTag,
            attributionLine = src.attributionLine,
            sourceUrl = src.sourceUrl,
            vertCount = nv,
            triCount = nt,
            paletteArgb = src.paletteArgb,
            boneA = boneAOut,
            boneB = boneBOut,
            weightA01 = wAOut,
            vertFlags = IntArray(nv) { flL[it] },
            utA = utAOut,
            unA = unAOut,
            urA = urAOut,
            utB = FloatArray(nv) { utBL[it] },
            unB = FloatArray(nv) { unBL[it] },
            urB = FloatArray(nv) { urBL[it] },
            triI0 = IntArray(nt) { i0L[it] },
            triI1 = IntArray(nt) { i1L[it] },
            triI2 = IntArray(nt) { i2L[it] },
            triPalIdx = IntArray(nt) { palL[it] },
            triPartFlag = IntArray(nt) { pfL[it] },
        )
    }

    val foxMesh: CompiledCc0LbsMesh by lazy {
        parseCc0Mesh(
            "vulpes",
            "Low-Poly Fox by PixelMannen (CC0 1.0 Universal)",
            "https://opengameart.org/content/fox-and-shiba",
            FOX_PIXELMANNEN_CC0_B64,
        )
    }
    val deerMesh: CompiledCc0LbsMesh by lazy {
        parseCc0Mesh(
            "odocoileus",
            "Deer by kernelCAD Catalog (CC0 1.0 Universal)",
            "https://kernelcad.com/catalog/characters/deer/",
            DEER_KERNELCAD_CC0_B64,
        )
    }
    val bunnyMesh: CompiledCc0LbsMesh by lazy {
        parseCc0Mesh(
            "sylvilagus",
            "Rabbit by kernelCAD Catalog (CC0 1.0 Universal)",
            "https://kernelcad.com/catalog/characters/rabbit/",
            BUNNY_KERNELCAD_CC0_B64,
        )
    }
    val turtleMesh: CompiledCc0LbsMesh by lazy {
        parseCc0Mesh(
            "actinemys",
            "Tortoise by kernelCAD Catalog (CC0 1.0 Universal)",
            "https://kernelcad.com/catalog/characters/turtle/",
            TURTLE_KERNELCAD_CC0_B64,
        )
    }
    val heronMesh: CompiledCc0LbsMesh by lazy {
        parseCc0Mesh(
            "ardea",
            "Waterfowl/Heron adapted from Duck by kernelCAD Catalog (CC0 1.0 Universal)",
            "https://kernelcad.com/catalog/characters/duck/",
            HERON_KERNELCAD_CC0_B64,
        )
    }
    val ravenMesh: CompiledCc0LbsMesh by lazy {
        parseCc0Mesh(
            "corvus",
            "Corvid/Avian adapted from Owl by kernelCAD Catalog (CC0 1.0 Universal)",
            "https://kernelcad.com/catalog/characters/owl/",
            RAVEN_KERNELCAD_CC0_B64,
        )
    }
    val frogMesh: CompiledCc0LbsMesh by lazy {
        parseCc0Mesh(
            "pseudacris",
            "Frog by kernelCAD Catalog (CC0 1.0 Universal)",
            "https://kernelcad.com/catalog/characters/frog/",
            FROG_KERNELCAD_CC0_B64,
        )
    }

    fun meshForSpeciesId(speciesId: String): CompiledCc0LbsMesh? {
        val low = speciesId.lowercase(java.util.Locale.US)
        return when {
            low.contains("vulpes") || low.contains("tamiasciurus") || low.contains("lycalopex") ||
                low.contains("lontra") || low.contains("nasua") -> foxMesh
            low.contains("odocoileus") || low.contains("cervus") || low.contains("lama") -> deerMesh
            low.contains("sylvilagus") || low.contains("lepus") -> bunnyMesh
            low.contains("actinemys") || low.contains("gopherus") -> turtleMesh
            // Route Great Blue Heron & Snowy Great Egret (`ardea`) to articulated 12-bone slender wading bird!
            low.contains("ardea") -> null
            low.contains("corvus") -> ravenMesh
            low.contains("pseudacris") || low.contains("rana") -> frogMesh
            else -> null
        }
    }

    private fun prepareBoneFrame(
        idx: Int,
        sx: Float, sy: Float, sz: Float,
        ex: Float, ey: Float, ez: Float,
        animFwdX: Float, animFwdZ: Float,
        animRightX: Float, animRightZ: Float,
        isWingBone: Boolean,
    ) {
        val dx = ex - sx
        val dy = ey - sy
        val dz = ez - sz
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.0e-4f)
        val tx = dx / len
        val ty = dy / len
        val tz = dz / len
        bSx[idx] = sx; bSy[idx] = sy; bSz[idx] = sz
        bTx[idx] = tx; bTy[idx] = ty; bTz[idx] = tz
        bLen[idx] = len

        if (isWingBone) {
            val fd = animFwdX * tx + animFwdZ * tz
            var rx = animFwdX - tx * fd
            var ry = -ty * fd
            var rz = animFwdZ - tz * fd
            var rl = sqrt(rx * rx + ry * ry + rz * rz)
            if (rl < 1.0e-3f) {
                rx = 0f; ry = 1f; rz = 0f; rl = 1f
            }
            rx /= rl; ry /= rl; rz /= rl
            var nx = ry * tz - rz * ty
            var ny = rz * tx - rx * tz
            var nz = rx * ty - ry * tx
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-4f)
            nx /= nl; ny /= nl; nz /= nl
            if (ny < 0f) {
                nx = -nx; ny = -ny; nz = -nz
            }
            bRx[idx] = rx; bRy[idx] = ry; bRz[idx] = rz
            bNx[idx] = nx; bNy[idx] = ny; bNz[idx] = nz
        } else {
            val rd = animRightX * tx + animRightZ * tz
            var rx = animRightX - tx * rd
            var ry = -ty * rd
            var rz = animRightZ - tz * rd
            var rl = sqrt(rx * rx + ry * ry + rz * rz)
            if (rl < 1.0e-3f) {
                rx = animFwdX; ry = 0f; rz = animFwdZ
                rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1.0e-4f)
            }
            rx /= rl; ry /= rl; rz /= rl
            var nx = ry * tz - rz * ty
            var ny = rz * tx - rx * tz
            var nz = rx * ty - ry * tx
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-4f)
            nx /= nl; ny /= nl; nz /= nl
            bRx[idx] = rx; bRy[idx] = ry; bRz[idx] = rz
            bNx[idx] = nx; bNy[idx] = ny; bNz[idx] = nz
        }
    }

    /**
     * Renders the articulated CC0 1.0 3D triangulated mesh for `ag` via 2-bone Linear Blend Skinning
     * and depth-sorted Blinn-Phong 3D triangle rasterization (`GrovePiTessellationMath`).
     */
    private fun skinArticulatedMeshToWorld(
        ag: AnimalStructuralGraph,
        mesh: CompiledCc0LbsMesh,
    ): Int {
        val nb = min(ag.bones.size, MAX_BONES)
        val fwdX = cos(ag.headingRad)
        val fwdZ = sin(ag.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val matScale = (0.38f + 0.62f * ag.maturityAge.pow(0.75f)).coerceIn(0.45f, 1.08f)
        val baseGirthRef = when (mesh.speciesTag) {
            "actinemys" -> 0.14f * matScale
            "ardea" -> 0.36f * matScale
            "corvus" -> 0.22f * matScale
            else -> ag.effectiveShoulderHeightM()
        }
        val cadProf = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.profileForGraph(ag)
        val girthScale = baseGirthRef * (cadProf?.overallScale ?: 1.0f) * (cadProf?.torsoGirthScale ?: 1.0f)
        val tintOverride = cadProf?.coatTintArgb ?: 0

        for (bIdx in 0 until nb) {
            val b = ag.bones[bIdx]
            prepareBoneFrame(
                idx = bIdx,
                sx = b.startX, sy = b.startY, sz = b.startZ,
                ex = b.endX, ey = b.endY, ez = b.endZ,
                animFwdX = fwdX, animFwdZ = fwdZ,
                animRightX = rightX, animRightZ = rightZ,
                isWingBone = (b.limbGroupIndex in 4..5),
            )
        }
        if (nb < 20 && nb > 0) {
            val p0 = ag.bones[0]
            val tailEx = p0.startX - fwdX * 0.14f * matScale
            val tailEy = p0.startY - 0.06f * matScale
            val tailEz = p0.startZ - fwdZ * 0.14f * matScale
            for (extra in nb until 20) {
                prepareBoneFrame(
                    idx = extra,
                    sx = p0.startX, sy = p0.startY, sz = p0.startZ,
                    ex = tailEx, ey = tailEy, ez = tailEz,
                    animFwdX = fwdX, animFwdZ = fwdZ,
                    animRightX = rightX, animRightZ = rightZ,
                    isWingBone = false,
                )
            }
        }

        prepareBoneSwells(ag, nb)
        val vc = mesh.vertCount
        val isDeerMesh = (mesh.speciesTag == "odocoileus")
        val spLow = ag.species.speciesId.lowercase(java.util.Locale.US)
        val isSquirrelSp = spLow.contains("tamiasciurus")
        val isOtterSp = spLow.contains("lontra")
        val isGuanacoSp = spLow.contains("lama")
        val isCoatiSp = spLow.contains("nasua")

        fun morphUt(bone: Int, rawUt: Float): Float = when {
            isDeerMesh && bone in 5..16 -> rawUt.coerceIn(-0.08f, 1.08f)
            isOtterSp && bone in 0..2 -> rawUt * 1.18f
            isGuanacoSp && bone in 3..4 -> rawUt * 1.28f
            isCoatiSp && bone == 4 -> rawUt * 1.24f
            isSquirrelSp && bone in 17..19 -> rawUt * 1.16f
            else -> rawUt
        }

        fun morphUn(bone: Int, rawUn: Float): Float = when {
            isDeerMesh && bone in 5..16 -> rawUn.coerceIn(-0.22f, 0.22f)
            isSquirrelSp && bone in 17..19 -> rawUn * 1.68f + 0.025f
            isOtterSp && bone in 0..2 -> rawUn * 0.82f
            isOtterSp && bone in 17..19 -> rawUn * 0.56f
            isCoatiSp && bone in 17..19 -> rawUn * 0.68f
            else -> rawUn
        }

        fun morphUr(bone: Int, rawUr: Float): Float = when {
            isDeerMesh && bone in intArrayOf(5, 8, 11, 14) -> rawUr.coerceIn(-0.22f, 0.22f) * 0.56f
            isDeerMesh && bone in 5..16 -> rawUr.coerceIn(-0.22f, 0.22f) * 0.78f
            isSquirrelSp && bone in 17..19 -> rawUr * 1.55f
            isOtterSp && bone in 17..19 -> rawUr * 0.62f
            isGuanacoSp && bone in 3..4 -> rawUr * 0.84f
            isCoatiSp && bone in 17..19 -> rawUr * 0.68f
            else -> rawUr
        }

        for (v in 0 until vc) {
            val b0 = mesh.boneA[v].coerceIn(0, MAX_BONES - 1)
            val b1 = mesh.boneB[v].coerceIn(0, MAX_BONES - 1)
            val w0 = mesh.weightA01[v]
            val l0 = bLen[b0]
            val g0 = girthScale * bSwell[b0]
            val ut0 = morphUt(b0, mesh.utA[v])
            val un0 = morphUn(b0, mesh.unA[v])
            val ur0 = morphUr(b0, mesh.urA[v])
            val x0 = bSx[b0] + bTx[b0] * (ut0 * l0) + bNx[b0] * (un0 * g0) + bRx[b0] * (ur0 * g0)
            val y0 = bSy[b0] + bTy[b0] * (ut0 * l0) + bNy[b0] * (un0 * g0) + bRy[b0] * (ur0 * g0)
            val z0 = bSz[b0] + bTz[b0] * (ut0 * l0) + bNz[b0] * (un0 * g0) + bRz[b0] * (ur0 * g0)
            if (w0 >= 0.998f || b0 == b1) {
                worldVx[v] = x0; worldVy[v] = y0; worldVz[v] = z0
            } else {
                val w1 = 1.0f - w0
                val l1 = bLen[b1]
                val g1 = girthScale * bSwell[b1]
                val ut1 = morphUt(b1, mesh.utB[v])
                val un1 = morphUn(b1, mesh.unB[v])
                val ur1 = morphUr(b1, mesh.urB[v])
                val x1 = bSx[b1] + bTx[b1] * (ut1 * l1) + bNx[b1] * (un1 * g1) + bRx[b1] * (ur1 * g1)
                val y1 = bSy[b1] + bTy[b1] * (ut1 * l1) + bNy[b1] * (un1 * g1) + bRy[b1] * (ur1 * g1)
                val z1 = bSz[b1] + bTz[b1] * (ut1 * l1) + bNz[b1] * (un1 * g1) + bRz[b1] * (ur1 * g1)
                worldVx[v] = w0 * x0 + w1 * x1
                worldVy[v] = w0 * y0 + w1 * y1
                worldVz[v] = w0 * z0 + w1 * z1
            }
        }
        return tintOverride
    }

    private fun shouldShowAntlers(mesh: CompiledCc0LbsMesh, ag: AnimalStructuralGraph): Boolean =
        mesh.speciesTag == "odocoileus" && (
            ag.displayName.contains("Buck", ignoreCase = true) ||
                ag.displayName.contains("Stag", ignoreCase = true) ||
                (ag.maturityAge >= 0.98f && !ag.displayName.contains("Doe", ignoreCase = true) && !ag.displayName.contains("Fawn", ignoreCase = true))
            )

    private fun computeSmoothVertexNormals(
        mesh: CompiledCc0LbsMesh,
        showAntlers: Boolean,
        refCx: Float,
        refCy: Float,
        refCz: Float,
    ) {
        val vc = mesh.vertCount
        for (v in 0 until vc) {
            vertNx[v] = 0f; vertNy[v] = 0f; vertNz[v] = 0f
        }
        val tc = mesh.triCount
        for (t in 0 until tc) {
            if (mesh.triPartFlag[t] == 1 && !showAntlers) continue
            val i0 = mesh.triI0[t]; val i1 = mesh.triI1[t]; val i2 = mesh.triI2[t]
            val x0 = worldVx[i0]; val y0 = worldVy[i0]; val z0 = worldVz[i0]
            val e1x = worldVx[i1] - x0; val e1y = worldVy[i1] - y0; val e1z = worldVz[i1] - z0
            val e2x = worldVx[i2] - x0; val e2y = worldVy[i2] - y0; val e2z = worldVz[i2] - z0
            var nx = e1y * e2z - e1z * e2y
            var ny = e1z * e2x - e1x * e2z
            var nz = e1x * e2y - e1y * e2x
            val mx = (x0 + worldVx[i1] + worldVx[i2]) * 0.33333334f - refCx
            val my = (y0 + worldVy[i1] + worldVy[i2]) * 0.33333334f - refCy
            val mz = (z0 + worldVz[i1] + worldVz[i2]) * 0.33333334f - refCz
            if (nx * mx + ny * my + nz * mz < 0f) {
                nx = -nx; ny = -ny; nz = -nz
            }
            vertNx[i0] += nx; vertNy[i0] += ny; vertNz[i0] += nz
            vertNx[i1] += nx; vertNy[i1] += ny; vertNz[i1] += nz
            vertNx[i2] += nx; vertNy[i2] += ny; vertNz[i2] += nz
        }
        for (v in 0 until vc) {
            val len = sqrt(vertNx[v] * vertNx[v] + vertNy[v] * vertNy[v] + vertNz[v] * vertNz[v])
            if (len > 1.0e-6f) {
                val inv = 1.0f / len
                vertNx[v] *= inv; vertNy[v] *= inv; vertNz[v] *= inv
            } else {
                vertNx[v] = 0f; vertNy[v] = 1f; vertNz[v] = 0f
            }
        }
    }

    private fun applyNaturalCountershadingArgb(baseArgb: Int, ny: Float, isPrimaryCoat: Boolean): Int {
        if (!isPrimaryCoat) return baseArgb
        val a = (baseArgb ushr 24) and 0xFF
        val r = (baseArgb ushr 16) and 0xFF
        val g = (baseArgb ushr 8) and 0xFF
        val b = baseArgb and 0xFF
        return when {
            ny > 0.15f -> {
                val boost = 1.0f + ((ny - 0.15f) / 0.85f).coerceIn(0f, 1f) * 0.09f
                Color.argb(
                    a,
                    (r * boost).toInt().coerceIn(0, 255),
                    (g * boost * 0.99f).toInt().coerceIn(0, 255),
                    (b * boost * 0.96f).toInt().coerceIn(0, 255),
                )
            }
            ny < -0.20f -> {
                val blend = ((-ny - 0.20f) / 0.80f).coerceIn(0f, 1f) * 0.12f
                Color.argb(
                    a,
                    (r + ((236 - r) * blend).toInt()).coerceIn(0, 255),
                    (g + ((226 - g) * blend).toInt()).coerceIn(0, 255),
                    (b + ((210 - b) * blend).toInt()).coerceIn(0, 255),
                )
            }
            else -> baseArgb
        }
    }

    private fun shadeSoftVertexArgb(
        baseCol: Int,
        vertIdx: Int,
        vxCam: Float, vyCam: Float, vzCam: Float,
        sunDirX: Float, sunDirY: Float, sunDirZ: Float,
        envAlpha: Int,
        sunAbove: Boolean,
        isPrimaryCoat: Boolean,
        specularGain: Float,
    ): Int {
        var nx = vertNx[vertIdx]
        var ny = vertNy[vertIdx]
        var nz = vertNz[vertIdx]
        if (nx * vxCam + ny * vyCam + nz * vzCam < 0f) {
            nx = -nx; ny = -ny; nz = -nz
        }
        val csCol = applyNaturalCountershadingArgb(baseCol, ny, isPrimaryCoat)
        val shaded = GrovePiTessellationMath.computeBlinnPhongArgb(
            baseArgb = csCol,
            nx = nx, ny = ny, nz = nz,
            lx = sunDirX, ly = sunDirY, lz = sunDirZ,
            vx = vxCam, vy = vyCam, vz = vzCam,
            specularGain = specularGain,
            outAlpha = envAlpha,
        )
        return StewardLanternLighting.illuminateArgb(
            shaded,
            worldVx[vertIdx], worldVy[vertIdx], worldVz[vertIdx],
            sunAbove,
        )
    }

    /**
     * Emits exact 2-bone LBS articulated CC0 1.0 3D triangles in world space `(wx, wy, wz)` for OpenGL ES 2.0
     * parity so OpenGL and Software 3D+ share the exact same 3D fauna models (Fox w/ 3D bushy tail, Deer,
     * Rabbit, Turtle, Heron, Raven, Chorus Frog)!
     */
    @Synchronized
    fun emitArticulatedCc0AnimalWorldTriangles(
        ag: AnimalStructuralGraph,
        triSink: (
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float,
            argb: Int,
        ) -> Unit,
    ): Boolean {
        val spId = ag.species.speciesId
        val mesh = meshForSpeciesId(spId) ?: return false
        val nb = min(ag.bones.size, MAX_BONES)
        if (nb <= 0 || mesh.vertCount > MAX_VERTS) return false

        val tintOverride = skinArticulatedMeshToWorld(ag, mesh)
        val showAntlers = shouldShowAntlers(mesh, ag)
        val isFawn = mesh.speciesTag == "odocoileus" && ag.maturityAge < 0.78f

        val tc = mesh.triCount
        for (t in 0 until tc) {
            if (mesh.triPartFlag[t] == 1 && !showAntlers) continue
            val i0 = mesh.triI0[t]
            val i1 = mesh.triI1[t]
            val i2 = mesh.triI2[t]
            var baseCol = mesh.paletteArgb[mesh.triPalIdx[t]]
            if (tintOverride != 0 && mesh.triPalIdx[t] == 0) {
                baseCol = tintOverride
            } else if (isFawn && mesh.triPalIdx[t] == 0 && (t % 11 == 0)) {
                baseCol = 0xFFF4EDE0.toInt()
            }
            triSink(
                worldVx[i0], worldVy[i0], worldVz[i0],
                worldVx[i1], worldVy[i1], worldVz[i1],
                worldVx[i2], worldVy[i2], worldVz[i2],
                (baseCol and 0x00FFFFFF) or (0xFF shl 24),
            )
        }
        return true
    }

    private fun emitPackedSmoothTri(
        i0: Int,
        i1: Int,
        i2: Int,
        c0: Int,
        c1: Int,
        c2: Int,
        triSink: (FloatArray, IntArray) -> Unit,
    ) {
        smoothTriCoords[0] = worldVx[i0]; smoothTriCoords[1] = worldVy[i0]; smoothTriCoords[2] = worldVz[i0]
        smoothTriCoords[3] = vertNx[i0]; smoothTriCoords[4] = vertNy[i0]; smoothTriCoords[5] = vertNz[i0]
        smoothTriCoords[6] = worldVx[i1]; smoothTriCoords[7] = worldVy[i1]; smoothTriCoords[8] = worldVz[i1]
        smoothTriCoords[9] = vertNx[i1]; smoothTriCoords[10] = vertNy[i1]; smoothTriCoords[11] = vertNz[i1]
        smoothTriCoords[12] = worldVx[i2]; smoothTriCoords[13] = worldVy[i2]; smoothTriCoords[14] = worldVz[i2]
        smoothTriCoords[15] = vertNx[i2]; smoothTriCoords[16] = vertNy[i2]; smoothTriCoords[17] = vertNz[i2]
        smoothTriColors[0] = c0
        smoothTriColors[1] = c1
        smoothTriColors[2] = c2
        triSink(smoothTriCoords, smoothTriColors)
    }

    /**
     * Emits articulated CC0 1.0 3D triangles with area-weighted smooth vertex normals and
     * natural dorsal/ventral countershading per vertex for seamless OpenGL ES 2.0 muscle & fur contours.
     */
    @Synchronized
    fun emitArticulatedCc0AnimalSmoothWorldTriangles(
        ag: AnimalStructuralGraph,
        triSink: (FloatArray, IntArray) -> Unit,
    ): Boolean {
        val spId = ag.species.speciesId
        val mesh = meshForSpeciesId(spId) ?: return false
        val nb = min(ag.bones.size, MAX_BONES)
        if (nb <= 0 || mesh.vertCount > MAX_VERTS) return false

        val tintOverride = skinArticulatedMeshToWorld(ag, mesh)
        val showAntlers = shouldShowAntlers(mesh, ag)
        val isFawn = mesh.speciesTag == "odocoileus" && ag.maturityAge < 0.78f
        val bodyCx = 0.5f * (bSx[0] + bSx[min(1, nb - 1)])
        val bodyCy = 0.5f * (bSy[0] + bSy[min(1, nb - 1)])
        val bodyCz = 0.5f * (bSz[0] + bSz[min(1, nb - 1)])
        computeSmoothVertexNormals(mesh, showAntlers, bodyCx, bodyCy, bodyCz)

        val tc = mesh.triCount
        for (t in 0 until tc) {
            if (mesh.triPartFlag[t] == 1 && !showAntlers) continue
            val i0 = mesh.triI0[t]
            val i1 = mesh.triI1[t]
            val i2 = mesh.triI2[t]
            val palIdx = mesh.triPalIdx[t]
            val isPrimaryCoat = (palIdx == 0)
            var baseCol = mesh.paletteArgb[palIdx]
            val adaptedId = SenviaSavannaIndiaAndCompositeRelief.isAdaptedSpeciesId(spId)
            if (tintOverride != 0 && isPrimaryCoat) {
                baseCol = tintOverride
            } else if (adaptedId && isPrimaryCoat) {
                baseCol = ag.species.primaryCoatArgb
                if (("axis_chital" in spId || "stigmochelys" in spId) && (t % 9 == 0) && vertNy[i0] > 0.22f) {
                    baseCol = ag.species.accentCoatArgb
                } else if ("lupulella" in spId && vertNy[i0] > 0.38f) {
                    baseCol = ag.species.accentCoatArgb // ebony-silver dorsal saddle
                }
            } else if (adaptedId && palIdx == 1) {
                baseCol = ag.species.accentCoatArgb
            } else if (isFawn && isPrimaryCoat && (t % 11 == 0) && vertNy[i0] > 0.24f) {
                baseCol = 0xFFF4EDE0.toInt()
            }
            val opaqueBase = (baseCol and 0x00FFFFFF) or (0xFF shl 24)
            val c0 = applyNaturalCountershadingArgb(opaqueBase, vertNy[i0], isPrimaryCoat)
            val c1 = applyNaturalCountershadingArgb(opaqueBase, vertNy[i1], isPrimaryCoat)
            val c2 = applyNaturalCountershadingArgb(opaqueBase, vertNy[i2], isPrimaryCoat)
            emitPackedSmoothTri(i0, i1, i2, c0, c1, c2, triSink)
        }
        return true
    }

    @Synchronized
    fun drawArticulatedCc0AnimalMesh(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        camViewDirX: Float,
        camViewDirY: Float,
        camViewDirZ: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        envAlpha: Int,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ): Boolean {
        val spId = ag.species.speciesId
        val mesh = meshForSpeciesId(spId) ?: return false
        val nb = min(ag.bones.size, MAX_BONES)
        if (nb <= 0 || mesh.vertCount > MAX_VERTS) return false

        val tintOverride = skinArticulatedMeshToWorld(ag, mesh)
        val showAntlers = shouldShowAntlers(mesh, ag)
        val bodyCx = 0.5f * (bSx[0] + bSx[min(1, nb - 1)])
        val bodyCy = 0.5f * (bSy[0] + bSy[min(1, nb - 1)])
        val bodyCz = 0.5f * (bSz[0] + bSz[min(1, nb - 1)])
        computeSmoothVertexNormals(mesh, showAntlers, bodyCx, bodyCy, bodyCz)

        val vc = mesh.vertCount
        for (v in 0 until vc) {
            projector(worldVx[v], worldVy[v], worldVz[v], pTmp)
            scrVx[v] = pTmp[0]
            scrVy[v] = pTmp[1]
            scrVd[v] = pTmp[3]
            scrVis[v] = pTmp[3] > 0.05f
        }

        val isFawn = mesh.speciesTag == "odocoileus" && ag.maturityAge < 0.78f
        val vxCam = -camViewDirX
        val vyCam = -camViewDirY
        val vzCam = -camViewDirZ
        val sunAbove = sunDirY > -0.04f

        GrovePiTessellationMath.beginTriangleBatch()
        val tc = mesh.triCount
        for (t in 0 until tc) {
            if (mesh.triPartFlag[t] == 1 && !showAntlers) continue
            val i0 = mesh.triI0[t]
            val i1 = mesh.triI1[t]
            val i2 = mesh.triI2[t]
            if (!scrVis[i0] || !scrVis[i1] || !scrVis[i2]) continue

            val palIdx = mesh.triPalIdx[t]
            val isPrimaryCoat = (palIdx == 0)
            var baseCol = mesh.paletteArgb[palIdx]
            val adaptedId = SenviaSavannaIndiaAndCompositeRelief.isAdaptedSpeciesId(spId)
            if (tintOverride != 0 && isPrimaryCoat) {
                baseCol = tintOverride
            } else if (adaptedId && isPrimaryCoat) {
                baseCol = ag.species.primaryCoatArgb
                if (("axis_chital" in spId || "stigmochelys" in spId) && (t % 9 == 0) && vertNy[i0] > 0.22f) {
                    baseCol = ag.species.accentCoatArgb
                } else if ("lupulella" in spId && vertNy[i0] > 0.38f) {
                    baseCol = ag.species.accentCoatArgb
                }
            } else if (adaptedId && palIdx == 1) {
                baseCol = ag.species.accentCoatArgb
            } else if (isFawn && isPrimaryCoat && (t % 11 == 0) && vertNy[i0] > 0.24f) {
                // Sunlit dappled fawn spots directly on dorsal 3D facets
                baseCol = 0xFFEFE4D2.toInt()
            }

            val c0 = shadeSoftVertexArgb(baseCol, i0, vxCam, vyCam, vzCam, sunDirX, sunDirY, sunDirZ, envAlpha, sunAbove, isPrimaryCoat, 0.14f)
            val c1 = shadeSoftVertexArgb(baseCol, i1, vxCam, vyCam, vzCam, sunDirX, sunDirY, sunDirZ, envAlpha, sunAbove, isPrimaryCoat, 0.14f)
            val c2 = shadeSoftVertexArgb(baseCol, i2, vxCam, vyCam, vzCam, sunDirX, sunDirY, sunDirZ, envAlpha, sunAbove, isPrimaryCoat, 0.14f)

            val cy = (worldVy[i0] + worldVy[i1] + worldVy[i2]) * 0.33333334f
            val d0 = scrVd[i0]; val d1 = scrVd[i1]; val d2 = scrVd[i2]
            val avgDepth = if (d0 == 1.0f && d1 == 1.0f) (12.0f - cy) else ((d0 + d1 + d2) * 0.33333334f)

            GrovePiTessellationMath.pushTriangleWithDepth(
                x0 = scrVx[i0], y0 = scrVy[i0], c0 = c0,
                x1 = scrVx[i1], y1 = scrVy[i1], c1 = c1,
                x2 = scrVx[i2], y2 = scrVy[i2], c2 = c2,
                avgDepthM = avgDepth,
                cullBackface = false,
            )
        }
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(
            canvas = canvas,
            fillPaint = fillPaint,
            drawWireEdges = false,
            wireColor = 0,
            wireWidthPx = 0f,
            linePaint = linePaint,
        )
        return true
    }

    private fun skinRigidFrogToWorld(
        fx: Float,
        fy: Float,
        fz: Float,
        headingRad: Float,
        hopExtension01: Float,
    ): Int {
        val mesh = frogMesh
        val vc = mesh.vertCount
        if (vc > MAX_VERTS) return 0
        val fwdX = cos(headingRad)
        val fwdZ = sin(headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val pitchUp = 0.18f + 0.32f * hopExtension01
        val sx = fx - fwdX * 0.035f
        val sy = fy + 0.024f + hopExtension01 * 0.015f
        val sz = fz - fwdZ * 0.035f
        val ex = fx + fwdX * 0.042f
        val ey = sy + 0.077f * sin(pitchUp)
        val ez = fz + fwdZ * 0.042f
        prepareBoneFrame(0, sx, sy, sz, ex, ey, ez, fwdX, fwdZ, rightX, rightZ, false)
        val girth = 0.064f
        val l0 = bLen[0]
        for (v in 0 until vc) {
            val ut = mesh.utA[v] * l0
            val un = mesh.unA[v] * girth
            val ur = mesh.urA[v] * girth
            worldVx[v] = bSx[0] + bTx[0] * ut + bNx[0] * un + bRx[0] * ur
            worldVy[v] = bSy[0] + bTy[0] * ut + bNy[0] * un + bRy[0] * ur
            worldVz[v] = bSz[0] + bTz[0] * ut + bNz[0] * un + bRz[0] * ur
        }
        return vc
    }

    /**
     * Emits the CC0 1.0 3D Frog mesh with smooth vertex normals for OpenGL ES 2.0 parity.
     */
    @Synchronized
    fun emitRigidCc0FrogWorldTriangles(
        fx: Float,
        fy: Float,
        fz: Float,
        headingRad: Float,
        hopExtension01: Float,
        bronzeMorph: Boolean,
        triSink: (FloatArray, IntArray) -> Unit,
    ) {
        val vc = skinRigidFrogToWorld(fx, fy, fz, headingRad, hopExtension01)
        if (vc <= 0) return
        val mesh = frogMesh
        computeSmoothVertexNormals(mesh, true, fx, fy + 0.03f, fz)
        for (t in 0 until mesh.triCount) {
            val i0 = mesh.triI0[t]; val i1 = mesh.triI1[t]; val i2 = mesh.triI2[t]
            val palIdx = mesh.triPalIdx[t]
            var baseCol = mesh.paletteArgb[palIdx]
            if (bronzeMorph && palIdx == 4) {
                baseCol = 0xFF9C844E.toInt()
            }
            val opaqueBase = (baseCol and 0x00FFFFFF) or (0xFF shl 24)
            emitPackedSmoothTri(i0, i1, i2, opaqueBase, opaqueBase, opaqueBase, triSink)
        }
    }

    /**
     * Renders the CC0 1.0 3D Frog mesh (`kernelCAD`, 496 triangles) for near/mid-field Sanctuary pond frogs.
     */
    @Synchronized
    fun drawRigidCc0Frog3D(
        canvas: Canvas,
        fx: Float,
        fy: Float,
        fz: Float,
        headingRad: Float,
        hopExtension01: Float,
        bronzeMorph: Boolean,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val vc = skinRigidFrogToWorld(fx, fy, fz, headingRad, hopExtension01)
        if (vc <= 0) return
        val mesh = frogMesh
        computeSmoothVertexNormals(mesh, true, fx, fy + 0.03f, fz)
        for (v in 0 until vc) {
            projector(worldVx[v], worldVy[v], worldVz[v], pTmp)
            scrVx[v] = pTmp[0]; scrVy[v] = pTmp[1]; scrVd[v] = pTmp[3]
            scrVis[v] = pTmp[3] > 0.05f
        }
        val sunAbove = sunDirY > -0.04f
        GrovePiTessellationMath.beginTriangleBatch()
        for (t in 0 until mesh.triCount) {
            val i0 = mesh.triI0[t]; val i1 = mesh.triI1[t]; val i2 = mesh.triI2[t]
            if (!scrVis[i0] || !scrVis[i1] || !scrVis[i2]) continue
            var baseCol = mesh.paletteArgb[mesh.triPalIdx[t]]
            if (bronzeMorph && mesh.triPalIdx[t] == 4) {
                baseCol = 0xFF9C844E.toInt()
            }
            val c0 = shadeSoftVertexArgb(baseCol, i0, 0f, 0.5f, 0.86f, sunDirX, sunDirY, sunDirZ, 255, sunAbove, false, 0.16f)
            val c1 = shadeSoftVertexArgb(baseCol, i1, 0f, 0.5f, 0.86f, sunDirX, sunDirY, sunDirZ, 255, sunAbove, false, 0.16f)
            val c2 = shadeSoftVertexArgb(baseCol, i2, 0f, 0.5f, 0.86f, sunDirX, sunDirY, sunDirZ, 255, sunAbove, false, 0.16f)
            val avgD = if (scrVd[i0] == 1.0f) (12.0f - worldVy[i0]) else ((scrVd[i0] + scrVd[i1] + scrVd[i2]) * 0.33333334f)
            GrovePiTessellationMath.pushTriangleWithDepth(
                scrVx[i0], scrVy[i0], c0, scrVx[i1], scrVy[i1], c1, scrVx[i2], scrVy[i2], c2, avgD, false,
            )
        }
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
    }

    /**
     * Extracts canonical rest-pose CAD Wavefront `.obj` vertices (`+X` right, `+Y` up, `+Z` forward)
     * and outward-wound triangle indices directly from the compiled CC0 1.0 mesh for CAD Studio editing!
     */
    fun extractRestPoseCadVertsAndTris(speciesKey: String): Pair<FloatArray, IntArray>? {
        val mesh = meshForSpeciesId(speciesKey) ?: return null
        // Build canonical rest-pose bone frames in (+X fwd, +Y up, +Z right) then swap (X,Z) -> (+X right, +Y up, +Z fwd)
        val agRest = when (mesh.speciesTag) {
            "vulpes" -> SanctuaryAnimalFactory.buildCascadeRedFox("cad_fox", "Cascade Fox", 0f, 0f)
            "odocoileus" -> SanctuaryAnimalFactory.buildColumbianBlackTailedDeer("cad_deer", "Buck Deer", 1.0f, 0f, 0f)
            "sylvilagus" -> SanctuaryAnimalFactory.buildMeadowCottontailBunny("cad_bunny", "Meadow Rabbit", 0f, 0f)
            "actinemys" -> GroveTurtleFactory.buildWesternPondTurtle("cad_turtle", "Pond Turtle", 0f, 0f)
            "ardea" -> SanctuaryAnimalFactory.buildGreatBlueHeron("cad_heron", "Blue Heron", 0f, 0f)
            "corvus" -> SanctuaryAnimalFactory.buildSanctuaryRaven("cad_raven", "Cairn Raven", 0f, 0f)
            else -> null
        }
        if (agRest != null) {
            val standH = agRest.effectiveShoulderHeightM()
            agRest.rootX = 0f; agRest.rootY = standH; agRest.rootZ = 0f; agRest.headingRad = 0f
            for (b in agRest.bones) {
                if (b.parentBoneId < 0) {
                    b.startX = -0.5f * b.lengthM; b.startY = standH; b.startZ = 0f
                    b.endX = 0.5f * b.lengthM; b.endY = standH + b.restDirY * b.lengthM; b.endZ = 0f
                } else {
                    val p = agRest.bones[b.parentBoneId]
                    val fromStart = (b.parentBoneId == 0 && b.name.contains("caudal"))
                    b.startX = if (fromStart) p.startX else p.endX
                    b.startY = if (fromStart) p.startY else p.endY
                    b.startZ = if (fromStart) p.startZ else p.endZ
                    val norm = sqrt(b.restDirX * b.restDirX + b.restDirY * b.restDirY + b.restDirZ * b.restDirZ).coerceAtLeast(1e-4f)
                    b.endX = b.startX + (b.restDirX / norm) * b.lengthM
                    b.endY = b.startY + (b.restDirY / norm) * b.lengthM
                    b.endZ = b.startZ + (b.restDirZ / norm) * b.lengthM
                }
            }
            val nb = min(agRest.bones.size, MAX_BONES)
            for (i in 0 until nb) {
                val b = agRest.bones[i]
                prepareBoneFrame(i, b.startX, b.startY, b.startZ, b.endX, b.endY, b.endZ, 1f, 0f, 0f, 1f, b.limbGroupIndex in 4..5)
            }
            val gRef = when (mesh.speciesTag) {
                "actinemys" -> 0.14f
                "ardea" -> 0.36f
                "corvus" -> 0.22f
                else -> standH
            }
            val outV = FloatArray(mesh.vertCount * 3)
            for (v in 0 until mesh.vertCount) {
                val b0 = mesh.boneA[v].coerceIn(0, nb - 1)
                val b1 = mesh.boneB[v].coerceIn(0, nb - 1)
                val w0 = mesh.weightA01[v]
                val x0 = bSx[b0] + bTx[b0] * (mesh.utA[v] * bLen[b0]) + bNx[b0] * (mesh.unA[v] * gRef) + bRx[b0] * (mesh.urA[v] * gRef)
                val y0 = bSy[b0] + bTy[b0] * (mesh.utA[v] * bLen[b0]) + bNy[b0] * (mesh.unA[v] * gRef) + bRy[b0] * (mesh.urA[v] * gRef)
                val z0 = bSz[b0] + bTz[b0] * (mesh.utA[v] * bLen[b0]) + bNz[b0] * (mesh.unA[v] * gRef) + bRz[b0] * (mesh.urA[v] * gRef)
                val x1 = bSx[b1] + bTx[b1] * (mesh.utB[v] * bLen[b1]) + bNx[b1] * (mesh.unB[v] * gRef) + bRx[b1] * (mesh.urB[v] * gRef)
                val y1 = bSy[b1] + bTy[b1] * (mesh.utB[v] * bLen[b1]) + bNy[b1] * (mesh.unB[v] * gRef) + bRy[b1] * (mesh.urB[v] * gRef)
                val z1 = bSz[b1] + bTz[b1] * (mesh.utB[v] * bLen[b1]) + bNz[b1] * (mesh.unB[v] * gRef) + bRz[b1] * (mesh.urB[v] * gRef)
                val gx = w0 * x0 + (1f - w0) * x1
                val gy = w0 * y0 + (1f - w0) * y1
                val gz = w0 * z0 + (1f - w0) * z1
                outV[v * 3] = gz
                outV[v * 3 + 1] = gy
                outV[v * 3 + 2] = gx
            }
            val outT = IntArray(mesh.triCount * 3)
            for (t in 0 until mesh.triCount) {
                outT[t * 3] = mesh.triI0[t]
                outT[t * 3 + 1] = mesh.triI2[t]
                outT[t * 3 + 2] = mesh.triI1[t]
            }
            return outV to outT
        }
        // Frog single-bone rest fallback
        prepareBoneFrame(0, -0.035f, 0.026f, 0f, 0.042f, 0.040f, 0f, 1f, 0f, 0f, 1f, false)
        val outV = FloatArray(mesh.vertCount * 3)
        for (v in 0 until mesh.vertCount) {
            val gx = bSx[0] + bTx[0] * (mesh.utA[v] * bLen[0]) + bNx[0] * (mesh.unA[v] * 0.06f) + bRx[0] * (mesh.urA[v] * 0.06f)
            val gy = bSy[0] + bTy[0] * (mesh.utA[v] * bLen[0]) + bNy[0] * (mesh.unA[v] * 0.06f) + bRy[0] * (mesh.urA[v] * 0.06f)
            val gz = bSz[0] + bTz[0] * (mesh.utA[v] * bLen[0]) + bNz[0] * (mesh.unA[v] * 0.06f) + bRz[0] * (mesh.urA[v] * 0.06f)
            outV[v * 3] = gz; outV[v * 3 + 1] = gy; outV[v * 3 + 2] = gx
        }
        val outT = IntArray(mesh.triCount * 3)
        for (t in 0 until mesh.triCount) {
            outT[t * 3] = mesh.triI0[t]; outT[t * 3 + 1] = mesh.triI2[t]; outT[t * 3 + 2] = mesh.triI1[t]
        }
        return outV to outT
    }
}

object AnimalSkinExtrusionMesh {
    const val AXIAL_RINGS: Int = 22
    const val LIMB_RINGS: Int = 8
    const val CIRC_COLS: Int = 10

    private const val MAX_STATIONS = 36
    private const val MAX_VERTS = (AXIAL_RINGS + 1) * (CIRC_COLS + 1)

    private val ctrlX = FloatArray(MAX_STATIONS)
    private val ctrlY = FloatArray(MAX_STATIONS)
    private val ctrlZ = FloatArray(MAX_STATIONS)
    private val ctrlR = FloatArray(MAX_STATIONS)
    private val ctrlAct = FloatArray(MAX_STATIONS)

    private val meshVerts = FloatArray(MAX_VERTS * 2)
    private val meshColors = IntArray(MAX_VERTS)
    private val creasePath = Path()
    private val wingPath = Path()
    private val projScratch = FloatArray(4)

    /**
     * Evaluates smooth C^2 quartic bell spline `(1 - s^2)^2` for `|s| < 1`, returning `0` outside `(-1, 1)`.
     */
    fun bellSpline(delta: Float, halfWidth: Float): Float =
        GrovePiTessellationMath.raisedCosinePiBell(delta, halfWidth)

    /**
     * Computes total anatomical curved-spline depression fraction `D(u, phi) in [0.0 .. 0.34]`
     * carved into the circular extrusion radius `R(u, phi) = R_base(u) * (1 - D(u, phi))`!
     * `u in [0..1]` runs caudal -> cranial (or proximal -> distal on limbs);
     * `phi in [-pi/2 .. +pi/2]` runs ventral (-pi/2) -> lateral flank (0) -> dorsal (+pi/2).
     */
    fun evaluateCurvedSplineDepression(
        u: Float,
        phi: Float,
        isQuadrupedAxial: Boolean,
        isLimbSleeve: Boolean,
        isAvianAxial: Boolean,
        muscleActivation: Float,
    ): Float {
        val actGain = 1.0f + 0.35f * muscleActivation.coerceIn(0.0f, 1.0f)
        if (isLimbSleeve) {
            // Distal Achilles / calcaneal & cannon flexor tendon sulcus curving along lateral-caudal limb!
            val phiTendonSpline = -0.18f + 0.36f * (u - 0.55f)
            val tendonGroove = 0.21f * actGain * bellSpline(u - 0.62f, 0.30f) * bellSpline(phi - phiTendonSpline, 0.46f)
            val jointNeck = 0.11f * bellSpline(u - 0.48f, 0.14f) * bellSpline(phi + 0.35f, 0.65f)
            return (tendonGroove + jointNeck).coerceIn(0.0f, 0.32f)
        }
        if (isAvianAxial) {
            // Avian pectoral keel sternum ridge flanked by supracoracoideus lateral sulcus + cervical neck hollow
            val keelFlankSpline = -0.42f + 0.25f * (u - 0.45f)
            val pectoralSulcus = 0.14f * actGain * bellSpline(u - 0.46f, 0.22f) * bellSpline(phi - keelFlankSpline, 0.42f)
            val neckTuck = 0.16f * bellSpline(u - 0.74f, 0.16f) * bellSpline(phi + 0.20f, 0.58f)
            return (pectoralSulcus + neckTuck).coerceIn(0.0f, 0.28f)
        }
        if (!isQuadrupedAxial) {
            // Ectotherm serpent lateral costocutaneous inter-scale rib groove
            val lateralRibSulcus = 0.10f * bellSpline(phi + 0.22f, 0.38f) * (0.6f + 0.4f * sin(u * 18.0f))
            return lateralRibSulcus.coerceIn(0.0f, 0.18f)
        }

        // Quadruped Axial Circular Extrusion Curved Splined Depressions:
        // 1) Median dorsal spinous/vertebral furrow between bilateral longissimus dorsi ridges
        val dorsalFurrow = 0.12f * actGain * bellSpline(u - 0.36f, 0.28f) * bellSpline(phi - 1.28f, 0.34f)
        // 2) Curved sub-lumbar / inguinal flank tuck spline curving upward from abdomen toward iliac crest!
        val flankPhiCenter = -0.52f + 0.95f * (u - 0.20f)
        val inguinalFlankHollow = 0.22f * actGain * bellSpline(u - 0.31f, 0.17f) * bellSpline(phi - flankPhiCenter, 0.48f)
        // 3) Curved scapular-triceps & cervical jugular sulcus sweeping forward from shoulder to throat!
        val scapPhiCenter = 0.26f - 0.78f * (u - 0.52f)
        val scapularJugularSulcus = 0.16f * actGain * bellSpline(u - 0.63f, 0.18f) * bellSpline(phi - scapPhiCenter, 0.44f)

        return (dorsalFurrow + inguinalFlankHollow + scapularJugularSulcus).coerceIn(0.0f, 0.34f)
    }

    private fun catmullRom1D(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (
            (2.0f * p1) +
                (-p0 + p2) * t +
                (2.0f * p0 - 5.0f * p1 + 4.0f * p2 - p3) * t2 +
                (-p0 + 3.0f * p1 - 3.0f * p2 + p3) * t3
            )
    }

    private fun sampleStationSpline(nCtrl: Int, uNorm: Float, outPosRadAct: FloatArray) {
        val scaled = (uNorm.coerceIn(0.0f, 1.0f)) * (nCtrl - 1).toFloat()
        val seg = scaled.toInt().coerceIn(0, nCtrl - 2)
        val t = (scaled - seg.toFloat()).coerceIn(0.0f, 1.0f)
        val i0 = (seg - 1).coerceAtLeast(0)
        val i1 = seg
        val i2 = (seg + 1).coerceAtMost(nCtrl - 1)
        val i3 = (seg + 2).coerceAtMost(nCtrl - 1)

        outPosRadAct[0] = catmullRom1D(ctrlX[i0], ctrlX[i1], ctrlX[i2], ctrlX[i3], t)
        outPosRadAct[1] = catmullRom1D(ctrlY[i0], ctrlY[i1], ctrlY[i2], ctrlY[i3], t)
        outPosRadAct[2] = catmullRom1D(ctrlZ[i0], ctrlZ[i1], ctrlZ[i2], ctrlZ[i3], t)
        outPosRadAct[3] = catmullRom1D(ctrlR[i0], ctrlR[i1], ctrlR[i2], ctrlR[i3], t).coerceAtLeast(0.004f)
        outPosRadAct[4] = (ctrlAct[i1] + (ctrlAct[i2] - ctrlAct[i1]) * t).coerceIn(0.0f, 1.0f)
    }

    private val splCur = FloatArray(5)
    private val splNext = FloatArray(5)

    private fun extrudeAndRender3DSkinChain(
        canvas: Canvas,
        nCtrl: Int,
        numRings: Int,
        bmp: Bitmap?,
        fallbackRgb: Int,
        accentUnderbellyRgb: Int,
        isQuadrupedAxial: Boolean,
        isLimbSleeve: Boolean,
        isAvianAxial: Boolean,
        camViewDirX: Float,
        camViewDirY: Float,
        camViewDirZ: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        spatialHash: Int,
        envAlpha: Int,
        rimSheenGain: Float,
        d: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (nCtrl < 2) return
        val rGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 3) * 0.06f
        val gGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 11) * 0.06f
        val bGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 19) * 0.05f
        val halfPi = (PI * 0.5).toFloat()

        val ur = ( accentUnderbellyRgb shr 16 ) and 0xFF
        val ug = ( accentUnderbellyRgb shr 8 ) and 0xFF
        val ub = accentUnderbellyRgb and 0xFF
        val pr = ( fallbackRgb shr 16 ) and 0xFF
        val pg = ( fallbackRgb shr 8 ) and 0xFF
        val pb = fallbackRgb and 0xFF

        var vIdx = 0
        var anyProjected = false
        var avgRadPx = 0.0f

        creasePath.reset()
        var hasFlankCrease = false

        for (row in 0..numRings) {
            val u = row.toFloat() / numRings.toFloat()
            val uEps = (u + 0.025f).coerceAtMost(1.0f)
            val uPrev = (u - 0.025f).coerceAtLeast(0.0f)
            sampleStationSpline(nCtrl, u, splCur)
            sampleStationSpline(nCtrl, if (u < 0.975f) uEps else u, splNext)
            val cx = splCur[0]; val cy = splCur[1]; val cz = splCur[2]
            val baseRadM = splCur[3]
            val act = splCur[4]

            var txRaw = splNext[0] - cx
            var tyRaw = splNext[1] - cy
            var tzRaw = splNext[2] - cz
            if (u >= 0.975f) {
                sampleStationSpline(nCtrl, uPrev, splNext)
                txRaw = cx - splNext[0]
                tyRaw = cy - splNext[1]
                tzRaw = cz - splNext[2]
            }
            val tLen = sqrt(txRaw * txRaw + tyRaw * tyRaw + tzRaw * tzRaw).coerceAtLeast(1.0e-4f)
            val tx = txRaw / tLen
            val ty = tyRaw / tLen
            val tz = tzRaw / tLen

            // Camera-orthogonal circular cross-section basis (S_side = normalize(V_cam x T), N_front = normalize(T x S_side))
            // Guarantees smooth 3D circular extrusion silhouette from ANY camera azimuth, elevation, or Top-Down Ortho!
            var sxAxis = camViewDirY * tz - camViewDirZ * ty
            var syAxis = camViewDirZ * tx - camViewDirX * tz
            var szAxis = camViewDirX * ty - camViewDirY * tx
            var sLen = sqrt(sxAxis * sxAxis + syAxis * syAxis + szAxis * szAxis)
            if (sLen < 1.0e-3f) {
                sxAxis = -tz; syAxis = 0.0f; szAxis = tx
                sLen = sqrt(sxAxis * sxAxis + szAxis * szAxis).coerceAtLeast(1.0e-3f)
            }
            sxAxis /= sLen; syAxis /= sLen; szAxis /= sLen
            // Keep S_side oriented dorsal-upward when viewed horizontally so phi=+pi/2 maps consistently to dorsal spine!
            if (syAxis < -0.02f) {
                sxAxis = -sxAxis; syAxis = -syAxis; szAxis = -szAxis
            }

            // Front normal facing toward camera (-camViewDir)
            var fxAxis = ty * szAxis - tz * syAxis
            var fyAxis = tz * sxAxis - tx * szAxis
            var fzAxis = tx * syAxis - ty * sxAxis
            val fDotCam = fxAxis * (-camViewDirX) + fyAxis * (-camViewDirY) + fzAxis * (-camViewDirZ)
            if (fDotCam < 0.0f) {
                fxAxis = -fxAxis; fyAxis = -fyAxis; fzAxis = -fzAxis
            }

            // Dynamic Hill-muscle radial swelling (+14% at peak activation)
            val swollenRadM = baseRadM * (1.0f + 0.14f * act)

            for (col in 0..CIRC_COLS) {
                val s = (col.toFloat() / CIRC_COLS.toFloat()) * 2.0f - 1.0f // -1 (ventral/side) .. +1 (dorsal/side)
                val phi = s * halfPi
                val dep = evaluateCurvedSplineDepression(u, phi, isQuadrupedAxial, isLimbSleeve, isAvianAxial, act)
                val ribFourier = if (isQuadrupedAxial) (-0.045f * cos(2.0f * phi)) else 0.0f
                val rHereM = swollenRadM * (1.0f + ribFourier) * (1.0f - dep)

                val sinP = sin(phi)
                val cosP = cos(phi).coerceAtLeast(0.0f)

                // Normal on the 3D circular extrusion tube surface
                val nx = sxAxis * sinP + fxAxis * cosP
                val ny = syAxis * sinP + fyAxis * cosP
                val nz = szAxis * sinP + fzAxis * cosP

                val vx = cx + nx * rHereM
                val vy = cy + ny * rHereM
                val vz = cz + nz * rHereM

                projectFn(vx, vy, vz, projScratch)
                if (projScratch[3] <= 0.0f || projScratch[0].isNaN() || projScratch[1].isNaN() ||
                    abs(projScratch[0]) > 4200f || abs(projScratch[1]) > 4200f
                ) {
                    // Abort mesh strip cleanly if any ring vertex crosses behind the camera near plane (prevents stray diagonal streaks!)
                    return
                }
                anyProjected = true
                val sxPx = projScratch[0]
                val syPx = projScratch[1]
                meshVerts[vIdx * 2] = sxPx
                meshVerts[vIdx * 2 + 1] = syPx
                if (col == CIRC_COLS) {
                    avgRadPx += rHereM * 32.0f * d * projScratch[2]
                }

                // Track the curved sub-lumbar flank -> scapular spline groove on screen for subtle sculptural crease shading!
                if (isQuadrupedAxial && col == 2 && u in 0.20f..0.76f && projScratch[3] > 0.0f) {
                    if (!hasFlankCrease) {
                        creasePath.moveTo(sxPx, syPx)
                        hasFlankCrease = true
                    } else {
                        creasePath.lineTo(sxPx, syPx)
                    }
                }

                // True 3D Lambertian n.L against astronomical Sun + depression ambient-occlusion + Kajiya-Kay/Marschner rim sheen!
                val nDotSun = (nx * sunDirX + ny * sunDirY + nz * sunDirZ).coerceIn(-0.45f, 1.0f)
                val skyHemi = 0.5f + 0.5f * ny.coerceIn(-1.0f, 1.0f)
                val depAo = 1.0f - 0.85f * dep // Curved splined depressions naturally self-shadow!
                val lambert = (0.36f + 0.22f * skyHemi + 0.54f * nDotSun.coerceAtLeast(0.0f)) * depAo
                val grazing = 1.0f - cosP
                val rimSheen = grazing * grazing * rimSheenGain * (0.45f + 0.55f * nDotSun.coerceAtLeast(0.0f))
                val shade = (lambert + rimSheen).coerceIn(0.24f, 1.28f)

                // Natural biological countershading (warmer/lighter pale ventral underbelly when ny < -0.15)
                val ventralBlend = if (!isLimbSleeve && ny < -0.10f) ((-ny - 0.10f) * 0.55f).coerceIn(0.0f, 0.42f) else 0.0f

                if (bmp != null) {
                    val cr = ((255.0f * (1.0f - ventralBlend) + ur * 1.08f * ventralBlend) * shade * rGain).toInt().coerceIn(0, 255)
                    val cg = ((255.0f * (1.0f - ventralBlend) + ug * 1.08f * ventralBlend) * shade * gGain).toInt().coerceIn(0, 255)
                    val cb = ((255.0f * (1.0f - ventralBlend) + ub * 1.08f * ventralBlend) * shade * bGain).toInt().coerceIn(0, 255)
                    meshColors[vIdx] = Color.argb(envAlpha.coerceIn(0, 255), cr, cg, cb)
                } else {
                    val br = pr * (1.0f - ventralBlend) + ur * ventralBlend
                    val bg = pg * (1.0f - ventralBlend) + ug * ventralBlend
                    val bb = pb * (1.0f - ventralBlend) + ub * ventralBlend
                    meshColors[vIdx] = Color.argb(
                        envAlpha.coerceIn(0, 255),
                        (br * shade).toInt().coerceIn(0, 255),
                        (bg * shade).toInt().coerceIn(0, 255),
                        (bb * shade).toInt().coerceIn(0, 255),
                    )
                }
                vIdx += 1
            }
        }

        if (!anyProjected) return
        avgRadPx /= (numRings + 1).toFloat()

        if (bmp != null) {
            fillPaint.shader = null
            fillPaint.colorFilter = null
            fillPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawBitmapMesh(bmp, CIRC_COLS, numRings, meshVerts, 0, meshColors, 0, fillPaint)
            // Sculptural Gouraud `VertexMode.TRIANGLES` micro-facet specular & subsurface skin tessellation pass!
            if (avgRadPx >= 3.2f * d) {
                GrovePiTessellationMath.drawTriangulatedSkinMeshPass(
                    canvas, numRings, CIRC_COLS, meshVerts, meshColors,
                    overlayAlphaScale = 0.22f,
                    drawFacetSeams = (avgRadPx >= 7.5f * d),
                    d = d, fillPaint = fillPaint, linePaint = linePaint,
                )
            }
        } else {
            GrovePiTessellationMath.drawTriangulatedSkinMeshPass(
                canvas, numRings, CIRC_COLS, meshVerts, meshColors,
                overlayAlphaScale = 1.0f,
                drawFacetSeams = (avgRadPx >= 5.0f * d),
                d = d, fillPaint = fillPaint, linePaint = linePaint,
            )
        }

        // Subtle sculptural curved spline-depression contour accent along sub-lumbar flank & scapular sulcus
        if (hasFlankCrease && avgRadPx >= 4.5f * d && envAlpha >= 120) {
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            linePaint.color = Color.argb((envAlpha * 0.24f).toInt().coerceIn(14, 62), 14, 10, 8)
            linePaint.strokeWidth = max(0.8f, avgRadPx * 0.085f)
            canvas.drawPath(creasePath, linePaint)
            linePaint.strokeCap = Paint.Cap.BUTT
        }
    }

    private fun renderSingleQuadrupedLimb(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        limbIdx: Int,
        torsoRadM: Float,
        bmp: Bitmap?,
        primaryRgb: Int,
        accentRgb: Int,
        camViewDirX: Float,
        camViewDirY: Float,
        camViewDirZ: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        baseHash: Int,
        envAlpha: Int,
        d: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        var nL = 0
        for (b in ag.bones) {
            if (b.limbGroupIndex == limbIdx) {
                if (nL == 0) {
                    ctrlX[0] = b.startX; ctrlY[0] = b.startY; ctrlZ[0] = b.startZ
                    ctrlR[0] = (b.radiusM * 1.48f).coerceAtMost(torsoRadM * 0.58f)
                    ctrlAct[0] = maxActivationOnBone(ag, b.id)
                    nL = 1
                }
                if (nL < MAX_STATIONS) {
                    ctrlX[nL] = b.endX; ctrlY[nL] = b.endY; ctrlZ[nL] = b.endZ
                    val taper = if (b.isGroundContactTip) 0.85f else 1.18f
                    ctrlR[nL] = (b.radiusM * taper).coerceAtLeast(0.008f)
                    ctrlAct[nL] = maxActivationOnBone(ag, b.id)
                    nL += 1
                }
            }
        }
        if (nL >= 2) {
            extrudeAndRender3DSkinChain(
                canvas, nL, LIMB_RINGS, bmp, primaryRgb, accentRgb,
                isQuadrupedAxial = false, isLimbSleeve = true, isAvianAxial = false,
                camViewDirX = camViewDirX, camViewDirY = camViewDirY, camViewDirZ = camViewDirZ,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                spatialHash = baseHash xor (limbIdx * 131 + 17), envAlpha = envAlpha, rimSheenGain = 0.20f, d = d,
                projectFn = projectFn, fillPaint = fillPaint, linePaint = linePaint,
            )
        }
    }

    private fun maxActivationOnBone(ag: AnimalStructuralGraph, boneId: Int): Float {
        var actMax = 0.12f
        for (act in ag.actuators) {
            if (act.origins.any { it.boneId == boneId } || act.insertions.any { it.boneId == boneId }) {
                if (act.activation > actMax) actMax = act.activation
            }
        }
        return actMax
    }

    /**
     * Renders the complete 3D circular-extrusion skin mesh (limbs, tail, and splined-depression axial body/neck/head)
     * directly over the articulated 3D world skeleton of `ag`.
     */
    fun drawAnimalCircularSkinMesh(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        coatChain: MipTextureChain?,
        texMip: Int,
        mipEnabled: Boolean,
        camViewDirX: Float,
        camViewDirY: Float,
        camViewDirZ: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        envAlpha: Int,
        d: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        sx0: FloatArray,
        sy0: FloatArray,
        sx1: FloatArray,
        sy1: FloatArray,
        scArr: FloatArray,
        visArr: BooleanArray,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (ag.bones.isEmpty()) return
        val spId = ag.species.speciesId
        val bmp = coatChain?.bitmapAtMip(texMip, mipEnabled)
        val primaryRgb = ag.species.primaryCoatArgb and 0x00FFFFFF
        val accentRgb = ag.species.accentCoatArgb and 0x00FFFFFF
        val matG = (0.36f + 0.64f * ag.maturityAge.pow(0.75f)).coerceIn(0.45f, 1.0f)
        val baseHash = GroveTextureVariance.hash2D(ag.animalId.hashCode(), (ag.maturityAge * 100.0f).toInt(), 0x77B9)

        // Articulated Open-Source CC0 1.0 3D Triangulated Fauna Mesh Pipeline (Fox w/ 214-tri 3D bushy tail, Deer, Rabbit, Turtle, Heron, Raven):
        // Replaces camera-billboarded circular pipe extrusions with 2-bone LBS CC0 3D triangulated meshes!
        if (!spId.contains("eunectes") && !spId.contains("thamnophis")) {
            val renderedCc0 = GroveCc0ArticulatedFaunaMeshes.drawArticulatedCc0AnimalMesh(
                canvas = canvas,
                ag = ag,
                camViewDirX = camViewDirX,
                camViewDirY = camViewDirY,
                camViewDirZ = camViewDirZ,
                sunDirX = sunDirX,
                sunDirY = sunDirY,
                sunDirZ = sunDirZ,
                envAlpha = envAlpha,
                projector = { wx, wy, wz, outArr -> projectFn(wx, wy, wz, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
            if (renderedCc0) return
        }

        // CASE A0: Western Pond / Meadow Turtle (`actinemys_marmorata`) — sculpted 3D domed hexagonal-scute carapace + retractable head/limbs!
        if (spId.contains("actinemys")) {
            val tuck = if (ag.activeTaskStage.contains("TUCK")) 0.92f else 0.0f
            GroveTurtleRenderer.drawArticulated3DTurtle(
                canvas = canvas,
                ag = ag,
                tuckFraction = tuck,
                sunDirX = sunDirX,
                sunDirY = sunDirY,
                sunDirZ = sunDirZ,
                envAlpha = envAlpha,
                d = d,
                projector = { wx, wy, wz, outArr -> projectFn(wx, wy, wz, outArr) },
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
            return
        }

        // CASE A: Ectotherm Serpents (16-vertebra 4.16 m Green Anaconda `eunectes_murinus` & 7-vertebra Riparian Garter `thamnophis`)!
        if (spId.contains("eunectes") || spId.contains("thamnophis")) {
            val isAnaconda = spId.contains("eunectes")
            val nb = min(ag.bones.size, MAX_STATIONS - 1)
            ctrlX[0] = ag.bones[0].endX; ctrlY[0] = ag.bones[0].endY; ctrlZ[0] = ag.bones[0].endZ
            ctrlR[0] = ag.bones[0].radiusM * 1.12f; ctrlAct[0] = maxActivationOnBone(ag, 0)
            ctrlX[1] = ag.bones[0].startX; ctrlY[1] = ag.bones[0].startY; ctrlZ[1] = ag.bones[0].startZ
            ctrlR[1] = ag.bones[0].radiusM * 1.24f; ctrlAct[1] = ctrlAct[0]
            var nSt = 2
            for (i in 1 until nb) {
                if (nSt >= MAX_STATIONS) break
                val b = ag.bones[i]
                ctrlX[nSt] = b.endX; ctrlY[nSt] = b.endY; ctrlZ[nSt] = b.endZ
                ctrlR[nSt] = (b.radiusM * 1.18f).coerceAtLeast(0.005f)
                ctrlAct[nSt] = maxActivationOnBone(ag, i)
                nSt += 1
            }
            extrudeAndRender3DSkinChain(
                canvas, nSt, AXIAL_RINGS, bmp, primaryRgb, accentRgb,
                isQuadrupedAxial = false, isLimbSleeve = false, isAvianAxial = false,
                camViewDirX = camViewDirX, camViewDirY = camViewDirY, camViewDirZ = camViewDirZ,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                spatialHash = baseHash, envAlpha = envAlpha,
                rimSheenGain = if (isAnaconda) 0.42f else 0.30f, d = d,
                projectFn = projectFn, fillPaint = fillPaint, linePaint = linePaint,
            )
            return
        }

        // CASE B: Avian Species (Sanctuary Raven & Great Blue Heron) — 3D circular keel/neck/head skin + tarsus sleeves + cambered wings!
        if (spId.contains("corvus") || spId.contains("ardea")) {
            val isHeron = spId.contains("ardea")
            // 1) Avian Tarsus Leg Sleeves
            for (L in 0..1) {
                var nLimb = 0
                for (b in ag.bones) {
                    if (b.limbGroupIndex == L) {
                        if (nLimb == 0) {
                            ctrlX[0] = b.startX; ctrlY[0] = b.startY; ctrlZ[0] = b.startZ
                            ctrlR[0] = b.radiusM * 1.25f; ctrlAct[0] = maxActivationOnBone(ag, b.id)
                            nLimb = 1
                        }
                        if (nLimb < MAX_STATIONS) {
                            ctrlX[nLimb] = b.endX; ctrlY[nLimb] = b.endY; ctrlZ[nLimb] = b.endZ
                            ctrlR[nLimb] = (b.radiusM * 0.92f).coerceAtLeast(0.006f)
                            ctrlAct[nLimb] = maxActivationOnBone(ag, b.id)
                            nLimb += 1
                        }
                    }
                }
                if (nLimb >= 2) {
                    extrudeAndRender3DSkinChain(
                        canvas, nLimb, 3, null, 0x37474F, 0x263238,
                        isQuadrupedAxial = false, isLimbSleeve = true, isAvianAxial = false,
                        camViewDirX = camViewDirX, camViewDirY = camViewDirY, camViewDirZ = camViewDirZ,
                        sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                        spatialHash = baseHash xor (L * 97), envAlpha = envAlpha, rimSheenGain = 0.14f, d = d,
                        projectFn = projectFn, fillPaint = fillPaint, linePaint = linePaint,
                    )
                }
            }

            // 2) Continuous 3D Circular-Extrusion Avian Torso-Keel-Neck-Crown Skin Sheath
            val bodyR = (if (isHeron) 0.082f else 0.068f) * matG
            val bKeel = ag.bones[0]
            val bTail = ag.bones[1]
            val bNeck0 = ag.bones[2]
            ctrlX[0] = bTail.endX; ctrlY[0] = bTail.endY; ctrlZ[0] = bTail.endZ
            ctrlR[0] = bodyR * (if (isHeron) 0.28f else 0.38f); ctrlAct[0] = 0.18f

            ctrlX[1] = bKeel.startX; ctrlY[1] = bKeel.startY; ctrlZ[1] = bKeel.startZ
            ctrlR[1] = bodyR * (if (isHeron) 0.72f else 0.86f); ctrlAct[1] = maxActivationOnBone(ag, 0)

            ctrlX[2] = 0.5f * (bKeel.startX + bKeel.endX)
            ctrlY[2] = 0.5f * (bKeel.startY + bKeel.endY) - bodyR * (if (isHeron) 0.04f else 0.12f)
            ctrlZ[2] = 0.5f * (bKeel.startZ + bKeel.endZ)
            ctrlR[2] = bodyR * (if (isHeron) 0.90f else 1.08f); ctrlAct[2] = ctrlAct[1]

            ctrlX[3] = bKeel.endX; ctrlY[3] = bKeel.endY; ctrlZ[3] = bKeel.endZ
            ctrlR[3] = bodyR * (if (isHeron) 0.38f else 0.68f); ctrlAct[3] = maxActivationOnBone(ag, 2)

            var nAv = 4
            if (isHeron && ag.bones.size > 3) {
                val bHead = ag.bones[3]
                // Slender upright S-curved Great Blue Heron neck + compact head + spear bill!
                val neckMidX = 0.55f * bNeck0.startX + 0.45f * bNeck0.endX
                val neckMidY = 0.55f * bNeck0.startY + 0.45f * bNeck0.endY + 0.06f * matG
                val neckMidZ = 0.55f * bNeck0.startZ + 0.45f * bNeck0.endZ
                ctrlX[4] = neckMidX; ctrlY[4] = neckMidY; ctrlZ[4] = neckMidZ
                ctrlR[4] = bodyR * 0.23f; ctrlAct[4] = ctrlAct[3]
                ctrlX[5] = bNeck0.endX; ctrlY[5] = bNeck0.endY; ctrlZ[5] = bNeck0.endZ
                ctrlR[5] = bodyR * 0.26f; ctrlAct[5] = ctrlAct[3]
                ctrlX[6] = bHead.endX; ctrlY[6] = bHead.endY; ctrlZ[6] = bHead.endZ
                ctrlR[6] = bodyR * 0.22f; ctrlAct[6] = 0.15f
                nAv = 7
                // Render tall yellow-ochre wading dagger spear bill & black crown plumes in SW
                if (visArr[3]) {
                    val hDx = sx1[3] - sx0[3]
                    val hDy = sy1[3] - sy0[3]
                    val hLen = sqrt(hDx * hDx + hDy * hDy).coerceAtLeast(1f)
                    val bx = sx1[3] + (hDx / hLen) * (14f * d * scArr[3])
                    val by = sy1[3] + (hDy / hLen) * (14f * d * scArr[3])
                    linePaint.color = 0xFFDAA834.toInt()
                    linePaint.strokeWidth = (2.8f * d * scArr[3]).coerceIn(1.5f * d, 5.5f * d)
                    canvas.drawLine(sx1[3], sy1[3], bx, by, linePaint)
                    val px = sx0[3] - (hDx / hLen) * (9f * d * scArr[3])
                    val py = sy0[3] - (hDy / hLen) * (9f * d * scArr[3]) + 2.5f * d
                    linePaint.color = 0xFF141B24.toInt()
                    linePaint.strokeWidth = (1.6f * d * scArr[3]).coerceIn(1.0f * d, 3.0f * d)
                    canvas.drawLine(sx0[3], sy0[3] - 2f * d, px, py, linePaint)
                }
            } else {
                ctrlX[4] = bNeck0.endX; ctrlY[4] = bNeck0.endY; ctrlZ[4] = bNeck0.endZ
                ctrlR[4] = bodyR * 0.44f; ctrlAct[4] = ctrlAct[3]
                nAv = 5
            }

            extrudeAndRender3DSkinChain(
                canvas, nAv, 8, bmp, primaryRgb, accentRgb,
                isQuadrupedAxial = false, isLimbSleeve = false, isAvianAxial = true,
                camViewDirX = camViewDirX, camViewDirY = camViewDirY, camViewDirZ = camViewDirZ,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                spatialHash = baseHash, envAlpha = envAlpha, rimSheenGain = 0.32f, d = d,
                projectFn = projectFn, fillPaint = fillPaint, linePaint = linePaint,
            )

            // 3) Articulated Wing Airfoils (open during TAKEOFF / IN_FLIGHT / LANDING or BATHING_WING_SPLASH!)
            val isBathingFlutter = (ag.activeBehavior == AnimalBehaviorId.BATHE_SPLASH && ag.waterSplashIntensity > 0.35f)
            val wingsFolded = !isBathingFlutter && (
                ag.avianFlightState == AvianFlightActivityState.PERCHED ||
                    ag.avianFlightState == AvianFlightActivityState.STANDING
                )
            val wingPairs = if (wingsFolded) emptyArray() else if (isHeron) arrayOf(intArrayOf(4, 5), intArrayOf(6, 7)) else arrayOf(intArrayOf(3, 4), intArrayOf(5, 6))
            for (wp in wingPairs) {
                val hId = wp[0]; val pId = wp[1]
                if (hId >= ag.bones.size || pId >= ag.bones.size || !visArr[hId] || !visArr[pId]) continue
                val shX = sx0[hId]; val shY = sy0[hId]
                val wrX = sx1[hId]; val wrY = sy1[hId]
                val tipX = sx1[pId]; val tipY = sy1[pId]
                val txS = sx1[1]; val tyS = sy1[1]
                val kxS = 0.5f * (sx0[0] + sx1[0])
                val chordPx = (if (isHeron) 0.24f else 0.19f) * 32.0f * d * scArr[hId]

                wingPath.reset()
                wingPath.moveTo(shX, shY)
                wingPath.lineTo(wrX, wrY)
                wingPath.lineTo(tipX, tipY)
                wingPath.quadTo(wrX + (txS - kxS) * 0.45f, wrY + chordPx * 0.78f, 0.55f * shX + 0.45f * txS, 0.55f * shY + 0.45f * tyS)
                wingPath.close()

                fillPaint.shader = null
                fillPaint.color = primaryRgb or ((envAlpha * 0.94f).toInt() shl 24)
                canvas.drawPath(wingPath, fillPaint)
                linePaint.color = accentRgb or ((envAlpha * 0.75f).toInt() shl 24)
                linePaint.strokeWidth = 1.1f * d
                canvas.drawLine(shX, shY, wrX, wrY, linePaint)
                canvas.drawLine(wrX, wrY, tipX, tipY, linePaint)
            }
            return
        }

        // CASE C: Quadruped Mammals (Columbian Black-Tailed Deer, Cascade Red Fox, Meadow Cottontail Bunny, Mesoamerican Puma)
        if (ag.bones.size < 5) return
        val isBunny = spId.contains("sylvilagus")
        val isFox = spId.contains("vulpes")
        val isPuma = spId.contains("puma")
        val torsoRadM = when {
            isBunny -> 0.074f * matG
            isFox -> 0.092f * matG
            isPuma -> 0.146f * matG
            else -> 0.188f * matG
        }

        // 1) Four 3D Circular-Extrusion Limb Skin Sleeves (with Achilles/cannon tendon spline grooves!)
        // Sort far limbs before near limbs relative to camera view direction so nearer limbs occlude farther limbs cleanly!
        val limbOrder = intArrayOf(0, 1, 2, 3)
        val limbDepth = FloatArray(4)
        for (L in 0..3) {
            val uBone = ag.bones.firstOrNull { it.limbGroupIndex == L }
            limbDepth[L] = if (uBone != null) {
                uBone.startX * camViewDirX + uBone.startY * camViewDirY + uBone.startZ * camViewDirZ
            } else 0.0f
        }
        // Far limbs (larger dot along camViewDir) drawn before near limbs; axial body drawn between far & near limbs!
        for (i in 0..2) {
            for (j in i + 1..3) {
                if (limbDepth[limbOrder[j]] > limbDepth[limbOrder[i]]) {
                    val tmp = limbOrder[i]
                    limbOrder[i] = limbOrder[j]
                    limbOrder[j] = tmp
                }
            }
        }

        // Draw the 2 farther limbs behind the axial torso
        for (passIdx in 0..1) {
            val limbIdx = limbOrder[passIdx]
            renderSingleQuadrupedLimb(
                canvas, ag, limbIdx, torsoRadM, bmp, primaryRgb, accentRgb,
                camViewDirX, camViewDirY, camViewDirZ, sunDirX, sunDirY, sunDirZ,
                baseHash, envAlpha, d, projectFn, fillPaint, linePaint,
            )
        }

        // 3B) Puma (Cougar) Extruded Cylindrical Caudal Tail & Rounded Feline Pinnae Ears
        if (isPuma && ag.bones.size >= 20) {
            val bT1 = ag.bones[17]; val bT2 = ag.bones[18]; val bT3 = ag.bones[19]
            ctrlX[0] = bT1.startX; ctrlY[0] = bT1.startY; ctrlZ[0] = bT1.startZ
            ctrlR[0] = torsoRadM * 0.22f; ctrlAct[0] = 0.10f
            ctrlX[1] = bT1.endX; ctrlY[1] = bT1.endY; ctrlZ[1] = bT1.endZ
            ctrlR[1] = torsoRadM * 0.20f; ctrlAct[1] = 0.10f
            ctrlX[2] = bT2.endX; ctrlY[2] = bT2.endY; ctrlZ[2] = bT2.endZ
            ctrlR[2] = torsoRadM * 0.18f; ctrlAct[2] = 0.08f
            ctrlX[3] = bT3.endX; ctrlY[3] = bT3.endY; ctrlZ[3] = bT3.endZ
            ctrlR[3] = torsoRadM * 0.15f; ctrlAct[3] = 0.08f
            extrudeAndRender3DSkinChain(
                canvas, 4, LIMB_RINGS, bmp, primaryRgb, accentRgb,
                isQuadrupedAxial = false, isLimbSleeve = true, isAvianAxial = false,
                camViewDirX = camViewDirX, camViewDirY = camViewDirY, camViewDirZ = camViewDirZ,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                spatialHash = baseHash xor 0x3D1, envAlpha = envAlpha, rimSheenGain = 0.18f, d = d,
                projectFn = projectFn, fillPaint = fillPaint, linePaint = linePaint,
            )
            // Jet-black Puma tail tip bulb + subtle dark tail-end stroke
            projectFn(bT3.startX, bT3.startY, bT3.startZ, projScratch)
            val tVis = projScratch[3] > 0.5f
            val tx0 = projScratch[0]; val ty0 = projScratch[1]; val tsc = projScratch[2]
            projectFn(bT3.endX, bT3.endY, bT3.endZ, projScratch)
            if (tVis && projScratch[3] > 0.5f) {
                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = 0xFF1A1512.toInt()
                linePaint.strokeWidth = max(2.0f, torsoRadM * 0.34f * 32f * d * tsc)
                canvas.drawLine(tx0 * 0.45f + projScratch[0] * 0.55f, ty0 * 0.45f + projScratch[1] * 0.55f, projScratch[0], projScratch[1], linePaint)
                linePaint.strokeCap = Paint.Cap.BUTT
            }
        }

        // 2) Axial 3D Circular-Extrusion Torso -> Neck -> Cranium -> Muzzle Skin Mesh (with Curved Splined Depressions!)
        val bPelvis = ag.bones[0]
        val bLumbar = ag.bones[1]
        val bThorax = ag.bones[2]
        val bNeck = ag.bones[3]
        val bHead = ag.bones[4]

        // Station 0: Caudal Ischial Rump
        ctrlX[0] = bPelvis.startX; ctrlY[0] = bPelvis.startY; ctrlZ[0] = bPelvis.startZ
        ctrlR[0] = torsoRadM * (if (isBunny) 0.92f else 0.76f)
        ctrlAct[0] = maxActivationOnBone(ag, 0)

        // Station 1: Pelvic Haunch / Hip Crest
        ctrlX[1] = bPelvis.endX; ctrlY[1] = bPelvis.endY; ctrlZ[1] = bPelvis.endZ
        ctrlR[1] = torsoRadM * (if (isBunny) 1.08f else 0.94f)
        ctrlAct[1] = max(ctrlAct[0], maxActivationOnBone(ag, 1))

        // Station 2: Lumbar Loin / Flank Tuck Transition
        ctrlX[2] = bLumbar.endX; ctrlY[2] = bLumbar.endY; ctrlZ[2] = bLumbar.endZ
        ctrlR[2] = torsoRadM * (if (isBunny) 1.02f else if (isPuma) 0.80f else if (isFox) 0.84f else 0.88f)
        ctrlAct[2] = maxActivationOnBone(ag, 1)

        // Station 3: Deep Thoracic Brisket & Withers
        ctrlX[3] = bThorax.endX
        ctrlY[3] = bThorax.endY - torsoRadM * 0.08f
        ctrlZ[3] = bThorax.endZ
        ctrlR[3] = torsoRadM * (if (isBunny) 0.88f else if (isPuma) 1.08f else 1.06f)
        ctrlAct[3] = maxActivationOnBone(ag, 2)

        // Station 4: Mid-Cervical Neck
        ctrlX[4] = 0.45f * bNeck.startX + 0.55f * bNeck.endX
        ctrlY[4] = 0.45f * bNeck.startY + 0.55f * bNeck.endY
        ctrlZ[4] = 0.45f * bNeck.startZ + 0.55f * bNeck.endZ
        ctrlR[4] = torsoRadM * (if (isBunny) 0.56f else if (isPuma) 0.62f else 0.48f)
        ctrlAct[4] = maxActivationOnBone(ag, 3)

        // Station 5: Cranial Skull Vault
        ctrlX[5] = bHead.startX; ctrlY[5] = bHead.startY; ctrlZ[5] = bHead.startZ
        ctrlR[5] = torsoRadM * (if (isBunny) 0.54f else if (isPuma) 0.52f else if (isFox) 0.46f else 0.42f)
        ctrlAct[5] = 0.15f

        // Station 6: Tapered Muzzle / Rhinarium Tip
        ctrlX[6] = bHead.endX; ctrlY[6] = bHead.endY; ctrlZ[6] = bHead.endZ
        ctrlR[6] = torsoRadM * (if (isBunny) 0.28f else if (isPuma) 0.30f else if (isFox) 0.20f else 0.22f)
        ctrlAct[6] = 0.12f

        extrudeAndRender3DSkinChain(
            canvas, 7, AXIAL_RINGS, bmp, primaryRgb, accentRgb,
            isQuadrupedAxial = true, isLimbSleeve = false, isAvianAxial = false,
            camViewDirX = camViewDirX, camViewDirY = camViewDirY, camViewDirZ = camViewDirZ,
            sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
            spatialHash = baseHash, envAlpha = envAlpha, rimSheenGain = 0.25f, d = d,
            projectFn = projectFn, fillPaint = fillPaint, linePaint = linePaint,
        )

        // 3) Draw the 2 nearer limbs in front of the axial torso
        for (passIdx in 2..3) {
            val limbIdx = limbOrder[passIdx]
            renderSingleQuadrupedLimb(
                canvas, ag, limbIdx, torsoRadM, bmp, primaryRgb, accentRgb,
                camViewDirX, camViewDirY, camViewDirZ, sunDirX, sunDirY, sunDirZ,
                baseHash, envAlpha, d, projectFn, fillPaint, linePaint,
            )
        }

        // 3B) Puma (Cougar) Extruded Cylindrical Caudal Tail & Rounded Feline Pinnae Ears
        if (isPuma && ag.bones.size >= 20) {
            val bT1 = ag.bones[17]; val bT2 = ag.bones[18]; val bT3 = ag.bones[19]
            ctrlX[0] = bT1.startX; ctrlY[0] = bT1.startY; ctrlZ[0] = bT1.startZ
            ctrlR[0] = torsoRadM * 0.22f; ctrlAct[0] = 0.10f
            ctrlX[1] = bT1.endX; ctrlY[1] = bT1.endY; ctrlZ[1] = bT1.endZ
            ctrlR[1] = torsoRadM * 0.20f; ctrlAct[1] = 0.10f
            ctrlX[2] = bT2.endX; ctrlY[2] = bT2.endY; ctrlZ[2] = bT2.endZ
            ctrlR[2] = torsoRadM * 0.18f; ctrlAct[2] = 0.08f
            ctrlX[3] = bT3.endX; ctrlY[3] = bT3.endY; ctrlZ[3] = bT3.endZ
            ctrlR[3] = torsoRadM * 0.15f; ctrlAct[3] = 0.08f
            extrudeAndRender3DSkinChain(
                canvas, 4, LIMB_RINGS, bmp, primaryRgb, accentRgb,
                isQuadrupedAxial = false, isLimbSleeve = true, isAvianAxial = false,
                camViewDirX = camViewDirX, camViewDirY = camViewDirY, camViewDirZ = camViewDirZ,
                sunDirX = sunDirX, sunDirY = sunDirY, sunDirZ = sunDirZ,
                spatialHash = baseHash xor 0x3D1, envAlpha = envAlpha, rimSheenGain = 0.18f, d = d,
                projectFn = projectFn, fillPaint = fillPaint, linePaint = linePaint,
            )
            // Jet-black Puma tail tip bulb + subtle dark tail-end stroke
            projectFn(bT3.startX, bT3.startY, bT3.startZ, projScratch)
            val tVis = projScratch[3] > 0.5f
            val tx0 = projScratch[0]; val ty0 = projScratch[1]; val tsc = projScratch[2]
            projectFn(bT3.endX, bT3.endY, bT3.endZ, projScratch)
            if (tVis && projScratch[3] > 0.5f) {
                linePaint.strokeCap = Paint.Cap.ROUND
                linePaint.color = 0xFF1A1512.toInt()
                linePaint.strokeWidth = max(2.0f, torsoRadM * 0.34f * 32f * d * tsc)
                canvas.drawLine(tx0 * 0.45f + projScratch[0] * 0.55f, ty0 * 0.45f + projScratch[1] * 0.55f, projScratch[0], projScratch[1], linePaint)
                linePaint.strokeCap = Paint.Cap.BUTT
            }
        }

        // 4) Cottontail Bunny Signature Fluffy Cotton-Puff Tail & Tall Lagomorph Pinnae Ears
        if (isBunny && envAlpha >= 120 && visArr[0] && visArr[3] && visArr[4]) {
            val sc = scArr[2]
            val rumpX = sx0[0]; val rumpY = sy0[0]
            val noseX = sx1[4]
            val neckTopX = sx1[3]; val neckTopY = sy1[3]
            val dirSign = if (noseX >= rumpX) 1.0f else -1.0f
            fillPaint.shader = null
            fillPaint.color = 0xFFFDFBF7.toInt()
            val puffR = max(1.6f, 0.038f * 32.0f * d * sc)
            canvas.drawCircle(rumpX - dirSign * puffR * 0.90f, rumpY - puffR * 0.30f, puffR, fillPaint)

            val earLen = max(3.2f, 0.094f * 32.0f * d * sc)
            linePaint.strokeCap = Paint.Cap.ROUND
            for (eIdx in intArrayOf(-1, 1)) {
                val earTilt = (-0.25f + eIdx * 0.16f) * dirSign
                val ex = neckTopX + earTilt * earLen
                val ey = neckTopY - earLen
                linePaint.color = primaryRgb or (245 shl 24)
                linePaint.strokeWidth = max(1.4f, 0.028f * 32.0f * d * sc)
                canvas.drawLine(neckTopX, neckTopY - 1.2f * d * sc, ex, ey, linePaint)
                linePaint.color = 0xFFE8C4B8.toInt()
                linePaint.strokeWidth = max(0.8f, 0.012f * 32.0f * d * sc)
                canvas.drawLine(neckTopX, neckTopY - 1.5f * d * sc, (neckTopX + ex) * 0.5f, (neckTopY + ey) * 0.5f, linePaint)
                fillPaint.color = 0xFF2B211B.toInt()
                canvas.drawCircle(ex, ey, max(0.9f, 0.011f * 32.0f * d * sc), fillPaint)
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        }
    }
}

/**
 * 3. Statically Corner-Locked Ground Tile Lattice & Overlapped Edge Diffusion (`GroveCornerLockedTerrainLattice`):
 * - Maintains a shared, statically-linked `(maxGrid) x (maxGrid)` vertex corner table so adjacent ground tiles `(x, z)`
 *   and `(x + 1, z)` / `(x, z + 1)` reference the **exact same immutable corner bounds** `(c00, c10, c11, c01)` in world
 *   and screen space (zero corner drift, zero T-junctions, zero cracks).
 * - Renders soft **corner-pinned overlapped edge-diffusion crescents** across interior shared edges where neighboring dry
 *   tiles differ in surface biome material or slope shading, diffusing tile transitions while keeping corners strictly locked!
 */
class GroveCornerLockedTerrainLattice {
    companion object {
        const val MAX_CORNER_DIM: Int = 50
        private const val TOTAL_CORNERS: Int = MAX_CORNER_DIM * MAX_CORNER_DIM
    }

    val cornerWorldX = FloatArray(TOTAL_CORNERS)
    val cornerWorldY = FloatArray(TOTAL_CORNERS)
    val cornerWorldZ = FloatArray(TOTAL_CORNERS)
    val cornerScreenX = FloatArray(TOTAL_CORNERS)
    val cornerScreenY = FloatArray(TOTAL_CORNERS)
    val cornerScale = FloatArray(TOTAL_CORNERS)
    val cornerVis = BooleanArray(TOTAL_CORNERS)
    val tileMaterialId = IntArray(TOTAL_CORNERS)

    private val projTmp = FloatArray(4)
    private val diffPath = Path()
    var activeSizeX: Int = 0
        private set
    var activeSizeZ: Int = 0
        private set

    fun cornerIdx(cx: Int, cz: Int): Int = cz * MAX_CORNER_DIM + cx

    /**
     * Synchronizes all shared cell-corner world coordinates `(wx, terrainElevationM, wz)` and projects each shared corner
     * exactly once per frame so all 4 tiles meeting at corner `(cx, cz)` share identical screen & world bounds!
     */
    fun updateAndProjectSharedCorners(
        reg: GroveFieldRegistry,
        cameraZoom: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
    ) {
        val sx = reg.sizeX.coerceAtMost(MAX_CORNER_DIM)
        val sz = reg.sizeZ.coerceAtMost(MAX_CORNER_DIM)
        activeSizeX = sx
        activeSizeZ = sz

        for (cz in 0 until sz) {
            val wz = (cz + 0.5f) * reg.cellSizeZ
            for (cx in 0 until sx) {
                val wx = (cx + 0.5f) * reg.cellSizeX
                val i2 = reg.idx2D(cx, cz)
                val wy = reg.terrainElevationM[i2]
                val cIdx = cornerIdx(cx, cz)

                cornerWorldX[cIdx] = wx
                cornerWorldY[cIdx] = wy
                cornerWorldZ[cIdx] = wz

                projectFn(wx, wy, wz, projTmp)
                cornerScreenX[cIdx] = projTmp[0]
                cornerScreenY[cIdx] = projTmp[1]
                cornerScale[cIdx] = projTmp[2]
                cornerVis[cIdx] = projTmp[3] > 0.0f

                if (cx < sx - 1 && cz < sz - 1) {
                    val i10 = reg.idx2D(cx + 1, cz)
                    val i01 = reg.idx2D(cx, cz + 1)
                    val dhdx = (reg.terrainElevationM[i10] - wy) / max(0.08f, reg.cellSizeX)
                    val dhdz = (reg.terrainElevationM[i01] - wy) / max(0.08f, reg.cellSizeZ)
                    val ny = 1.0f / sqrt(dhdx * dhdx + 1.0f + dhdz * dhdz)
                    val cHash = GroveTextureVariance.hash2D(cx, cz, 0x6A09)
                    tileMaterialId[cIdx] = GroveTextureVariance.selectVariedTerrainTexture(
                        reg, cx, cz, ny, cameraZoom, cHash, includeWater = false
                    ).ordinal
                }
            }
        }
    }

    private fun biomeDiffuseArgb(matOrdinal: Int, alpha: Int): Int {
        val tex = GroveMaterialTexture.values()[matOrdinal.coerceIn(0, GroveMaterialTexture.values().size - 1)]
        return when (tex) {
            GroveMaterialTexture.BASALT_RIDGE_STONE -> Color.argb(alpha, 102, 108, 114)
            GroveMaterialTexture.MEADOW_SUN_GRASS -> Color.argb(alpha, 106, 146, 66)
            GroveMaterialTexture.SOIL_HUMUS_CRUMB -> Color.argb(alpha, 88, 66, 46)
            GroveMaterialTexture.MOSS_CUSHION_BRYOPHYTE -> Color.argb(alpha, 58, 116, 64)
            else -> Color.argb(alpha, 64, 104, 58)
        }
    }

    /**
     * Draws a subtle overlapped edge-diffusion skirt across shared interior tile edges `(c10 - c11)` [East] and
     * `(c01 - c11)` [South] whenever adjacent dry tiles have distinct surface materials.
     * Both endpoints of the overlap skirt remain **statically pinned** to the shared corner bounds `(cA, cB)`!
     */
    fun drawTileOverlapEdgeDiffusion(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        x: Int,
        z: Int,
        xNext: Int,
        zNext: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val c00 = cornerIdx(x, z)
        val c10 = cornerIdx(xNext, z)
        val c11 = cornerIdx(xNext, zNext)
        val c01 = cornerIdx(x, zNext)
        val matHere = tileMaterialId[c00]

        fillPaint.shader = null
        fillPaint.colorFilter = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        // 1) Shared East Edge (c10 <-> c11) with neighbor tile (x + 1, z)
        if (xNext < activeSizeX - 1 && cornerVis[c10] && cornerVis[c11]) {
            val eastCell = cornerIdx(xNext, z)
            val matEast = tileMaterialId[eastCell]
            val dryEast = reg.waterDepthM[reg.idx2D(xNext, z)] <= 0.015f && reg.waterDepthM[reg.idx2D(xNext, zNext)] <= 0.015f
            if (dryEast && matEast != matHere) {
                val ax = cornerScreenX[c10]; val ay = cornerScreenY[c10]
                val bx = cornerScreenX[c11]; val by = cornerScreenY[c11]
                val tileSpanX = (ax - cornerScreenX[c00]) * 0.22f
                val tileSpanY = (ay - cornerScreenY[c00]) * 0.22f
                val midX = 0.5f * (ax + bx)
                val midY = 0.5f * (ay + by)

                // Overlapped crescent strictly locked at corners (ax, ay) and (bx, by)!
                diffPath.reset()
                diffPath.moveTo(ax, ay)
                diffPath.quadTo(midX + tileSpanX, midY + tileSpanY, bx, by)
                diffPath.quadTo(midX - tileSpanX * 0.75f, midY - tileSpanY * 0.75f, ax, ay)
                diffPath.close()

                val isRockGrassBoundary = (
                    (matHere == GroveMaterialTexture.BASALT_RIDGE_STONE.ordinal && matEast != matHere) ||
                    (matEast == GroveMaterialTexture.BASALT_RIDGE_STONE.ordinal && matHere != matEast)
                )
                val grassFirst = matHere != GroveMaterialTexture.BASALT_RIDGE_STONE.ordinal
                val blendAlpha = if (isRockGrassBoundary) 128 else 64
                val bowSign = if (((x * 31 + z * 17) and 1) == 0) 1.35f else -1.15f
                diffPath.reset()
                diffPath.moveTo(ax, ay)
                diffPath.cubicTo(
                    ax * 0.68f + bx * 0.32f + tileSpanX * bowSign,
                    ay * 0.68f + by * 0.32f + tileSpanY * bowSign,
                    ax * 0.32f + bx * 0.68f - tileSpanX * (bowSign * 0.7f),
                    ay * 0.32f + by * 0.68f - tileSpanY * (bowSign * 0.7f),
                    bx,
                    by,
                )
                diffPath.quadTo(midX - tileSpanX * 1.15f, midY - tileSpanY * 1.15f, ax, ay)
                diffPath.close()
                fillPaint.color = biomeDiffuseArgb(if (grassFirst) matHere else matEast, blendAlpha)
                canvas.drawPath(diffPath, fillPaint)
                if (isRockGrassBoundary) {
                    // Rounded corner fillet arcs smoothing out 90-degree rock-to-grass tile corners
                    val filletR = max(2.2f * d, hypotApprox(tileSpanX, tileSpanY) * 0.92f)
                    linePaint.color = biomeDiffuseArgb(if (grassFirst) matHere else matEast, 112)
                    linePaint.strokeWidth = filletR
                    canvas.drawLine(ax * 0.85f + bx * 0.15f, ay * 0.85f + by * 0.15f, ax * 0.15f + bx * 0.85f, ay * 0.15f + by * 0.85f, linePaint)
                }
            }
        }

        // 2) Shared South Edge (c01 <-> c11) with neighbor tile (x, z + 1)
        if (zNext < activeSizeZ - 1 && cornerVis[c01] && cornerVis[c11]) {
            val southCell = cornerIdx(x, zNext)
            val matSouth = tileMaterialId[southCell]
            val drySouth = reg.waterDepthM[reg.idx2D(x, zNext)] <= 0.015f && reg.waterDepthM[reg.idx2D(xNext, zNext)] <= 0.015f
            if (drySouth && matSouth != matHere) {
                val ax = cornerScreenX[c01]; val ay = cornerScreenY[c01]
                val bx = cornerScreenX[c11]; val by = cornerScreenY[c11]
                val tileSpanX = (ax - cornerScreenX[c00]) * 0.22f
                val tileSpanY = (ay - cornerScreenY[c00]) * 0.22f
                val midX = 0.5f * (ax + bx)
                val midY = 0.5f * (ay + by)

                diffPath.reset()
                diffPath.moveTo(ax, ay)
                diffPath.quadTo(midX + tileSpanX, midY + tileSpanY, bx, by)
                diffPath.quadTo(midX - tileSpanX * 0.75f, midY - tileSpanY * 0.75f, ax, ay)
                diffPath.close()

                val isRockGrassSouth = (
                    (matHere == GroveMaterialTexture.BASALT_RIDGE_STONE.ordinal && matSouth != matHere) ||
                    (matSouth == GroveMaterialTexture.BASALT_RIDGE_STONE.ordinal && matHere != matSouth)
                )
                val grassSouthFirst = matHere != GroveMaterialTexture.BASALT_RIDGE_STONE.ordinal
                val blendAlphaS = if (isRockGrassSouth) 128 else 64
                val bowSignS = if (((x * 19 + z * 29) and 1) == 0) 1.35f else -1.15f
                diffPath.reset()
                diffPath.moveTo(ax, ay)
                diffPath.cubicTo(
                    ax * 0.68f + bx * 0.32f + tileSpanX * bowSignS,
                    ay * 0.68f + by * 0.32f + tileSpanY * bowSignS,
                    ax * 0.32f + bx * 0.68f - tileSpanX * (bowSignS * 0.7f),
                    ay * 0.32f + by * 0.68f - tileSpanY * (bowSignS * 0.7f),
                    bx,
                    by,
                )
                diffPath.quadTo(midX - tileSpanX * 1.15f, midY - tileSpanY * 1.15f, ax, ay)
                diffPath.close()
                fillPaint.color = biomeDiffuseArgb(if (grassSouthFirst) matHere else matSouth, blendAlphaS)
                canvas.drawPath(diffPath, fillPaint)
                if (isRockGrassSouth) {
                    val filletRS = max(2.2f * d, hypotApprox(tileSpanX, tileSpanY) * 0.92f)
                    linePaint.color = biomeDiffuseArgb(if (grassSouthFirst) matHere else matSouth, 112)
                    linePaint.strokeWidth = filletRS
                    canvas.drawLine(ax * 0.85f + bx * 0.15f, ay * 0.85f + by * 0.15f, ax * 0.15f + bx * 0.85f, ay * 0.15f + by * 0.85f, linePaint)
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    private fun hypotApprox(dx: Float, dy: Float): Float = sqrt(dx * dx + dy * dy)
}

/**
 * 4. Semi-Transparent Dynamic Pond Water Waveform & Ripple/Wake Solver (`GrovePondWaveformEngine`):
 * - Solves a 2D shallow-water damped wavefield `eta(x, z, t)` across wet Pond Hollow cells AND propagates
 *   28 dispersive circular/wake wave packets triggered in real time by:
 *     * Wading / swimming fauna & Steward footsteps,
 *     * `DRINK` muzzle/bill water-lapping pulses at the pond shoreline,
 *     * `BATHE_SPLASH` avian wing-flutter & mammal cooling-bath splashes!
 * - Renders semi-transparent water waveform crests, refractive troughs, and shimmering splash rings in 3D perspective.
 */
class GrovePondWaveformEngine {
    companion object {
        const val MAX_GRID_CELLS: Int = 50 * 50
        const val MAX_WAVE_PACKETS: Int = 28
    }

    val waveDispM = FloatArray(MAX_GRID_CELLS)
    val waveVelMps = FloatArray(MAX_GRID_CELLS)

    private val pktX = FloatArray(MAX_WAVE_PACKETS)
    private val pktZ = FloatArray(MAX_WAVE_PACKETS)
    private val pktAgeSec = FloatArray(MAX_WAVE_PACKETS)
    private val pktMaxAgeSec = FloatArray(MAX_WAVE_PACKETS)
    private val pktAmpM = FloatArray(MAX_WAVE_PACKETS)
    private val pktSpeedMps = FloatArray(MAX_WAVE_PACKETS)
    private val pktRingCount = IntArray(MAX_WAVE_PACKETS)
    private val pktActive = BooleanArray(MAX_WAVE_PACKETS)
    private var nextPacketSlot: Int = 0
    private var accumEmitTimer: Float = 0.0f

    var activeWaveEnergyJ: Float = 0.0f
        private set
    var activePacketCount: Int = 0
        private set

    private val wavePath = Path()
    private val pTmp = FloatArray(4)

    fun emitWaveImpulse(
        reg: GroveFieldRegistry,
        worldX: Float,
        worldZ: Float,
        amplitudeM: Float,
        ringCount: Int = 2,
        propagationMps: Float = 1.15f,
    ) {
        val hw = reg.waterDepthAt(worldX, worldZ)
        val nearMarginHw = max(
            hw,
            max(
                reg.waterDepthAt((worldX - 0.55f).coerceAtLeast(0.4f), worldZ),
                reg.waterDepthAt((worldX + 0.55f).coerceAtMost(reg.worldExtentX() - 0.4f), worldZ),
            ),
        )
        if (nearMarginHw <= 0.008f) return

        val gx = (worldX / reg.cellSizeX).toInt().coerceIn(1, reg.sizeX - 2)
        val gz = (worldZ / reg.cellSizeZ).toInt().coerceIn(1, reg.sizeZ - 2)
        val i2 = reg.idx2D(gx, gz)
        if (i2 in waveVelMps.indices) {
            waveVelMps[i2] = (waveVelMps[i2] + amplitudeM * 4.5f).coerceIn(-0.22f, 0.22f)
        }

        val slot = nextPacketSlot
        nextPacketSlot = (nextPacketSlot + 1) % MAX_WAVE_PACKETS
        pktX[slot] = worldX
        pktZ[slot] = worldZ
        pktAgeSec[slot] = 0.0f
        pktMaxAgeSec[slot] = (1.65f + amplitudeM * 24.0f).coerceIn(1.4f, 3.4f)
        pktAmpM[slot] = amplitudeM.coerceIn(0.003f, 0.045f)
        // Shallow-water gravity-capillary phase speed c ~ sqrt(g * h)
        pktSpeedMps[slot] = max(0.55f, min(2.15f, propagationMps * sqrt((nearMarginHw * 3.2f).coerceIn(0.25f, 1.8f))))
        pktRingCount[slot] = ringCount.coerceIn(1, 4)
        pktActive[slot] = true
    }

    fun step(
        reg: GroveFieldRegistry,
        steward: StewardTraversalState,
        animals: List<AnimalStructuralGraph>,
        sky: RelativeSpaceSkyCloudSystem,
        dt: Float,
    ) {
        val sx = reg.sizeX
        val sz = reg.sizeZ
        val n2 = sx * sz
        if (n2 <= 0 || n2 > MAX_GRID_CELLS) return

        accumEmitTimer += dt
        val emitTick = accumEmitTimer >= 0.22f
        if (emitTick) accumEmitTimer = 0.0f

        // 1) Inject movement, drinking & bathing wave impulses from Steward, Animals & Rain!
        if (emitTick) {
            val stewSp = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
            if (steward.wadingDepthM > 0.015f && stewSp > 0.06f) {
                emitWaveImpulse(reg, steward.x, steward.z, (0.010f + 0.008f * stewSp).coerceAtMost(0.030f), ringCount = 3, propagationMps = 1.25f)
            }
            for (ag in animals) {
                val animSp = sqrt(ag.rootVx * ag.rootVx + ag.rootVz * ag.rootVz)
                when {
                    ag.activeBehavior == AnimalBehaviorId.BATHE_SPLASH && ag.waterSplashIntensity > 0.25f -> {
                        emitWaveImpulse(reg, ag.rootX, ag.rootZ, 0.024f * ag.waterSplashIntensity, ringCount = 4, propagationMps = 1.35f)
                    }
                    ag.activeBehavior == AnimalBehaviorId.DRINK && ag.waterSplashIntensity > 0.15f -> {
                        // Delicate drinking lap ripple right at the lowered muzzle/bill tip!
                        val headBone = ag.bones.firstOrNull { it.name.contains("head") || it.name.contains("skull") || it.name.contains("beak") || it.name.contains("bill") }
                            ?: ag.bones.last()
                        emitWaveImpulse(reg, headBone.endX, headBone.endZ, 0.009f, ringCount = 2, propagationMps = 0.82f)
                    }
                    ag.wadingWaterDepthM > 0.015f && animSp > 0.05f -> {
                        val massGain = (ag.totalBodyMassKg().pow(0.28f) * 0.45f).coerceIn(0.35f, 1.45f)
                        emitWaveImpulse(reg, ag.rootX, ag.rootZ, (0.007f + 0.006f * animSp) * massGain, ringCount = 2, propagationMps = 1.10f)
                    }
                }
            }
            if (sky.isPrecipitating) {
                val rx = reg.worldExtentX() * (0.18f + 0.18f * ((accumEmitTimer * 97.0f + animals.size) % 1.0f))
                val rz = reg.worldExtentZ() * 0.27f
                if (reg.waterDepthAt(rx, rz) > 0.03f) {
                    emitWaveImpulse(reg, rx, rz, 0.005f, ringCount = 1, propagationMps = 0.75f)
                }
            }
        }

        // 2) Advance 2D damped shallow-water PDE across wet Pond Hollow cells
        val c2 = 2.6f / max(0.25f, reg.cellSizeX * reg.cellSizeZ)
        val damping = (1.0f - 1.45f * dt).coerceIn(0.82f, 0.995f)
        var eSum = 0.0f
        for (z in 1 until sz - 1) {
            for (x in 1 until sx - 1) {
                val i2 = reg.idx2D(x, z)
                val hw = reg.waterDepthM[i2]
                if (hw <= 0.008f) {
                    waveDispM[i2] = 0.0f
                    waveVelMps[i2] = 0.0f
                    continue
                }
                val lap = (
                    waveDispM[reg.idx2D(x - 1, z)] +
                        waveDispM[reg.idx2D(x + 1, z)] +
                        waveDispM[reg.idx2D(x, z - 1)] +
                        waveDispM[reg.idx2D(x, z + 1)] -
                        4.0f * waveDispM[i2]
                    )
                // Wind-driven capillary & storm squall chop excitation across open pond/river fetch
                val stormGain = 1.0f + 2.8f * GroveStormWindAndRainEngine.stormIntensity01
                val localWindMag = hypot(reg.uAir[reg.idx3D(x, 1, z)], reg.wAir[reg.idx3D(x, 1, z)])
                val windForce = 0.0022f * stormGain * localWindMag * sin((x * 1.05f + z * 0.82f) + pktAgeSec[0] * 5.2f)
                val depthSpeed = (hw / 0.35f).coerceIn(0.25f, 1.35f)
                waveVelMps[i2] = (waveVelMps[i2] + (c2 * depthSpeed * lap + windForce) * dt) * damping
                waveVelMps[i2] = waveVelMps[i2].coerceIn(-0.18f, 0.18f)
            }
        }
        for (i in 0 until n2) {
            if (reg.waterDepthM[i] > 0.008f) {
                waveDispM[i] = (waveDispM[i] + waveVelMps[i] * dt).coerceIn(-0.045f, 0.045f)
                eSum += 0.5f * 1000.0f * GroveFieldRegistry.GRAVITY_MPS2 * waveDispM[i] * waveDispM[i]
            }
        }
        activeWaveEnergyJ = eSum

        // 3) Advance travelling concentric/wake wave packets
        var liveCount = 0
        for (k in 0 until MAX_WAVE_PACKETS) {
            if (!pktActive[k]) continue
            pktAgeSec[k] += dt
            if (pktAgeSec[k] >= pktMaxAgeSec[k]) {
                pktActive[k] = false
            } else {
                liveCount += 1
            }
        }
        activePacketCount = liveCount
    }

    fun waveHeightAtCell(reg: GroveFieldRegistry, i2: Int, wx: Float, wz: Float, simTimeSec: Float): Float {
        val hw = reg.waterDepthM[i2]
        if (hw <= 0.008f) return 0.0f
        val ambientCapillary = 0.0045f * sin(wx * 2.1f + simTimeSec * 2.6f) * cos(wz * 1.9f - simTimeSec * 2.1f)
        val pdeDisp = if (i2 in waveDispM.indices) waveDispM[i2] else 0.0f
        return (pdeDisp + ambientCapillary).coerceIn(-0.042f, 0.042f)
    }

    /**
     * Renders semi-transparent 3D projected travelling waveform crests, dark refractive troughs,
     * and bathing splash droplets strictly over wet Pond Hollow water!
     */
    fun drawSemiTransparentPondWaveforms(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        simTimeSec: Float,
        d: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        fillPaint.shader = null
        fillPaint.colorFilter = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        val arcSegs = 20
        val twoPi = (2.0 * PI).toFloat()

        for (k in 0 until MAX_WAVE_PACKETS) {
            if (!pktActive[k]) continue
            val age = pktAgeSec[k]
            val maxAge = pktMaxAgeSec[k].coerceAtLeast(0.2f)
            val lifeFrac = (age / maxAge).coerceIn(0.0f, 1.0f)
            val fade = (1.0f - lifeFrac) * (1.0f - 0.55f * lifeFrac)
            val ox = pktX[k]
            val oz = pktZ[k]
            val baseR = 0.14f + age * pktSpeedMps[k]
            val rings = pktRingCount[k]

            for (rIdx in 0 until rings) {
                val ringRadiusM = baseR - rIdx * 0.24f
                if (ringRadiusM < 0.08f) continue
                val ringAtten = fade * (1.0f - 0.24f * rIdx)
                val crestAlpha = ((68.0f + pktAmpM[k] * 2600.0f) * ringAtten).toInt().coerceIn(0, 148)
                if (crestAlpha < 10) continue

                // Sample 3D circle on the pond surface, breaking path segments cleanly wherever a point crosses dry shore!
                wavePath.reset()
                var penDown = false
                var avgScale = 0.4f
                var visPts = 0
                for (s in 0..arcSegs) {
                    val ang = (s.toFloat() / arcSegs.toFloat()) * twoPi
                    val px = ox + cos(ang) * ringRadiusM
                    val pz = oz + sin(ang) * ringRadiusM
                    if (px < 0.3f || px > reg.worldExtentX() - 0.3f || pz < 0.3f || pz > reg.worldExtentZ() - 0.3f) {
                        penDown = false
                        continue
                    }
                    val localHw = reg.waterDepthAt(px, pz)
                    if (localHw <= 0.010f) {
                        penDown = false
                        continue
                    }
                    val crestLift = pktAmpM[k] * ringAtten * cos(rIdx * 1.4f + simTimeSec * 6.0f)
                    val py = reg.terrainHeightAt(px, pz) + localHw + crestLift + 0.008f
                    projectFn(px, py, pz, pTmp)
                    if (pTmp[3] <= 0.0f) {
                        penDown = false
                        continue
                    }
                    if (!penDown) {
                        wavePath.moveTo(pTmp[0], pTmp[1])
                        penDown = true
                    } else {
                        wavePath.lineTo(pTmp[0], pTmp[1])
                    }
                    avgScale = pTmp[2]
                    visPts += 1
                }

                if (visPts >= 3) {
                    // Neutral translucent ripple refraction trough + soft sky-silver reflection crest
                    linePaint.color = Color.argb((crestAlpha * 0.40f).toInt().coerceIn(6, 56), 44, 56, 60)
                    linePaint.strokeWidth = max(1.2f * d, 0.042f * 32.0f * d * avgScale.coerceIn(0.12f, 6.0f))
                    canvas.drawPath(wavePath, linePaint)

                    linePaint.color = Color.argb((crestAlpha * 0.78f).toInt().coerceIn(8, 118), 226, 232, 236)
                    linePaint.strokeWidth = max(0.80f * d, 0.020f * 32.0f * d * avgScale.coerceIn(0.12f, 6.0f))
                    canvas.drawPath(wavePath, linePaint)
                }
            }

            // Airborne translucent bathing splash droplets during vigorous animal bathing (`rings >= 4` & `age < 0.55s`)!
            if (rings >= 4 && age < 0.55f) {
                val baseTerr = reg.terrainHeightAt(ox, oz) + reg.waterDepthAt(ox, oz)
                val dropAlpha = ((1.0f - age / 0.55f) * 140.0f).toInt().coerceIn(14, 140)
                fillPaint.color = Color.argb(dropAlpha, 232, 236, 238)
                for (sp in 0 until 5) {
                    val sang = sp * 1.256f + k * 0.7f
                    val sr = 0.12f + age * 0.65f
                    val arcY = baseTerr + (0.34f * age - 0.5f * GroveFieldRegistry.GRAVITY_MPS2 * age * age * 0.18f).coerceAtLeast(0.02f)
                    projectFn(ox + cos(sang) * sr, arcY, oz + sin(sang) * sr, pTmp)
                    if (pTmp[3] > 0.0f) {
                        val dr = max(1.1f * d, 0.014f * 32.0f * d * pTmp[2].coerceIn(0.12f, 5.0f))
                        canvas.drawCircle(pTmp[0], pTmp[1], dr, fillPaint)
                    }
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}

/**
 * 5. Multi-Light Terrain-Projected Shadow Engine (`GroveShadowProjectionEngine`):
 * Casts articulated 3D shadows onto the undulating terrain heightfield `h(x, z)` from:
 *   1) Primary Directional Astronomical Sun (or Lunar night vector) via 2-step terrain heightfield ray intersection,
 *      with shadow length `cot(alpha_s)` stretching naturally at dawn/golden-hour and softening under cloud cover/fog!
 *   2) Secondary Local Point Lights (65W Sanctuary Candle Lantern + Steward's Right-Hand Brass Lantern) via radial
 *      inverse-square projection when within local illuminance range!
 *   3) Grounded Contact Ambient-Occlusion Umbra directly beneath hooves, paws, boots, trunks, and boulders!
 */
class GroveShadowProjectionEngine {
    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val shadowPath = Path()
    private val ovalRect = RectF()

    var lastRenderedShadowCasters: Int = 0
        private set

    /**
     * Projects 3D world point `(wx, wy, wz)` along `-lightDir` onto `reg.terrainHeightAt(sx, sz)` using 2-step slope refinement.
     */
    fun projectPointOntoTerrainShadow(
        reg: GroveFieldRegistry,
        wx: Float,
        wy: Float,
        wz: Float,
        lightDirX: Float,
        lightDirY: Float,
        lightDirZ: Float,
        outWorldXYZ: FloatArray,
    ) {
        val h0 = reg.terrainHeightAt(wx, wz)
        val agl = (wy - h0).coerceAtLeast(0.0f)
        // Clamp effective vertical divisor so very low horizon sun stretches shadows up to ~3.4x height without shooting off-world
        val effLy = lightDirY.coerceAtLeast(0.28f)
        val t1 = (agl / effLy).coerceAtMost(18.0f)
        val x1 = (wx - lightDirX * t1).coerceIn(0.35f, reg.worldExtentX() - 0.35f)
        val z1 = (wz - lightDirZ * t1).coerceIn(0.35f, reg.worldExtentZ() - 0.35f)
        val h1 = reg.terrainHeightAt(x1, z1)
        val t2 = ((wy - h1).coerceAtLeast(0.0f) / effLy).coerceAtMost(18.0f)
        val x2 = (wx - lightDirX * t2).coerceIn(0.35f, reg.worldExtentX() - 0.35f)
        val z2 = (wz - lightDirZ * t2).coerceIn(0.35f, reg.worldExtentZ() - 0.35f)
        val surfY = reg.terrainHeightAt(x2, z2) + reg.waterDepthAt(x2, z2) + 0.014f

        outWorldXYZ[0] = x2
        outWorldXYZ[1] = surfY
        outWorldXYZ[2] = z2
    }

    private val sh0 = FloatArray(3)
    private val sh1 = FloatArray(3)

    fun renderAllLightSourceShadows(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        fog: GrovePsychrometricFogEngine,
        trees: List<TreeEntity>,
        animals: List<AnimalStructuralGraph>,
        boulders: List<BasaltOutcropBoulder>,
        steward: StewardTraversalState,
        candleX: Float,
        candleY: Float,
        candleZ: Float,
        candleLit: Boolean,
        showTrees: Boolean,
        d: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val cloudDirect = (1.0f - 0.78f * sky.cloudCoverageFraction).coerceIn(0.18f, 1.0f)
        val fogAtten = (1.0f - 0.65f * fog.fogDensityNorm).coerceIn(0.28f, 1.0f)
        val sunStrength = if (solar.sunAboveHorizon) {
            (sin(solar.solarElevationRad.coerceAtLeast(0.06f)).pow(0.32f) * cloudDirect * fogAtten).coerceIn(0.14f, 1.0f)
        } else {
            (0.24f * cloudDirect * fogAtten) // Subtle nocturnal lunar shadow
        }

        val lx = solar.sunDirX
        val ly = solar.sunDirY.coerceAtLeast(0.26f)
        val lz = solar.sunDirZ

        val umbraAlpha = (sunStrength * 112.0f).toInt().coerceIn(16, 118)
        val penumbraAlpha = (sunStrength * 58.0f).toInt().coerceIn(10, 64)
        val contactAlpha = (54.0f + sunStrength * 84.0f).toInt().coerceIn(48, 138)

        fillPaint.shader = null
        fillPaint.colorFilter = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        var casters = 0

        val cloudSoftSpread = 1.0f + 0.65f * sky.cloudCoverageFraction

        // 1) Basalt Boulder Soft Penumbra, Core Umbra & Grounded Base Contact Ambient Occlusion
        for (rock in boulders) {
            val baseH = reg.terrainHeightAt(rock.x, rock.z)
            if (!com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(rock.x, baseH, rock.z, rock.radiusX.coerceAtLeast(1.5f) + 2.5f, nearM = -5.0f, farM = 38.0f)) continue
            projectPointOntoTerrainShadow(reg, rock.x, baseH + rock.radiusY * 0.98f, rock.z, lx, ly, lz, sh1)
            projectFn(rock.x, baseH + 0.015f, rock.z, pA)
            projectFn(sh1[0], sh1[1], sh1[2], pB)
            if (pA[3] > 0.0f && pB[3] > 0.0f) {
                val rPx = (rock.radiusX * 32.0f * d * pA[2].coerceIn(0.08f, 14.0f)).coerceIn(2.0f * d, 140.0f * d)
                // Outer atmospheric penumbra halo
                linePaint.color = Color.argb((penumbraAlpha * 0.72f).toInt().coerceIn(8, 56), 10, 24, 38)
                linePaint.strokeWidth = rPx * 1.95f * cloudSoftSpread
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                // Inner core umbra
                linePaint.color = Color.argb(umbraAlpha, 7, 17, 28)
                linePaint.strokeWidth = rPx * 1.32f
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                // Grounded contact AO ring directly under boulder footprint
                fillPaint.color = Color.argb(contactAlpha, 4, 10, 18)
                ovalRect.set(pA[0] - rPx * 0.92f, pA[1] - rPx * 0.46f, pA[0] + rPx * 0.92f, pA[1] + rPx * 0.46f)
                canvas.drawOval(ovalRect, fillPaint)
                casters += 1
            }
        }

        // 1b) Custom Interactive 3D .OBJ Props Terrain Shadows & Contact AO
        for (prop in com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactiveProps) {
            val baseH = reg.terrainHeightAt(prop.worldX, prop.worldZ)
            projectPointOntoTerrainShadow(reg, prop.worldX, baseH + prop.scaleMeters * 1.12f, prop.worldZ, lx, ly, lz, sh1)
            projectFn(prop.worldX, baseH + 0.014f, prop.worldZ, pA)
            projectFn(sh1[0], sh1[1], sh1[2], pB)
            if (pA[3] > 0f && pB[3] > 0f) {
                val prPx = (prop.scaleMeters * 0.36f * 32f * d * pA[2].coerceIn(0.08f, 12.0f)).coerceIn(2.0f * d, 68f * d)
                linePaint.color = Color.argb((penumbraAlpha * 0.78f).toInt().coerceIn(8, 60), 10, 24, 38)
                linePaint.strokeWidth = prPx * 1.75f * cloudSoftSpread
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                linePaint.color = Color.argb(umbraAlpha, 6, 15, 25)
                linePaint.strokeWidth = prPx * 1.05f
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                fillPaint.color = Color.argb(contactAlpha, 4, 10, 18)
                ovalRect.set(pA[0] - prPx * 0.85f, pA[1] - prPx * 0.42f, pA[0] + prPx * 0.85f, pA[1] + prPx * 0.42f)
                canvas.drawOval(ovalRect, fillPaint)
                casters += 1
            }
        }

        // 2) Refined 5-Order Tree Branch Skeleton Shadows (Altitude-Softened Penumbra + Core Umbra + Mottled Dappled Sunfleck Mosaic + Root-Collar AO!)
        if (showTrees) {
            for (te in trees) {
                val segs = te.currentPhysicalState.canopySegments
                if (segs.isEmpty()) continue
                val trunkBaseY = reg.terrainHeightAt(te.baseX, te.baseZ)
                if (!com.senvia.workspace.render.SenviaFrustum3D.isSphereVisible(te.baseX, trunkBaseY + 2.0f, te.baseZ, 5.5f, nearM = -5.0f, farM = 38.0f)) continue
                casters += 1
                // Grounded root-collar contact AO directly around trunk flare
                projectFn(te.baseX, trunkBaseY + 0.015f, te.baseZ, pA)
                if (pA[3] > 0f) {
                    val colR = (te.genome.baseTrunkRadiusM * te.maturityScale * 1.65f * 32f * d * pA[2].coerceIn(0.08f, 12.0f)).coerceIn(2.2f * d, 42f * d)
                    fillPaint.color = Color.argb(contactAlpha, 4, 10, 18)
                    ovalRect.set(pA[0] - colR * 1.25f, pA[1] - colR * 0.58f, pA[0] + colR * 1.25f, pA[1] + colR * 0.58f)
                    canvas.drawOval(ovalRect, fillPaint)
                }

                for (sIdx in segs.indices) {
                    val seg = segs[sIdx]
                    if (seg.isSubsurfaceRoot || seg.depth > 4) continue
                    // Stride distant depth-4 fine twigs slightly so 60 FPS stays silky smooth
                    if (seg.depth == 4 && (sIdx and 1) == 1) continue
                    projectPointOntoTerrainShadow(reg, seg.x0, seg.y0, seg.z0, lx, ly, lz, sh0)
                    projectPointOntoTerrainShadow(reg, seg.x1, seg.y1, seg.z1, lx, ly, lz, sh1)
                    projectFn(sh0[0], sh0[1], sh0[2], pA)
                    projectFn(sh1[0], sh1[1], sh1[2], pB)
                    if (pA[3] > 0.0f && pB[3] > 0.0f) {
                        val sc = (0.5f * (pA[2] + pB[2])).coerceIn(0.06f, 14.0f)
                        val aglNorm = ((0.5f * (seg.y0 + seg.y1) - trunkBaseY) / 4.5f).coerceIn(0.05f, 1.4f)
                        val coreW = max(0.75f * d, seg.r0 * 1.48f * 32.0f * d * sc)
                        val penW = coreW * (1.35f + 0.75f * aglNorm) * cloudSoftSpread
                        val depthAtten = (1.0f - 0.14f * seg.depth).coerceIn(0.38f, 1.0f)

                        // Soft sky-tinted penumbra sleeve (expands with branch altitude AGL!)
                        if (penW >= 1.6f * d) {
                            linePaint.color = Color.argb((penumbraAlpha * 0.66f * depthAtten).toInt().coerceIn(6, 54), 11, 26, 40)
                            linePaint.strokeWidth = penW
                            canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                        }
                        // Crisp inner branch skeleton umbra (sharpest near trunk base, softening aloft)
                        val coreAlpha = (umbraAlpha * (1.0f - 0.30f * aglNorm) * depthAtten).toInt().coerceIn(12, 118)
                        linePaint.color = Color.argb(coreAlpha, 6, 15, 24)
                        linePaint.strokeWidth = coreW
                        canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)

                        // Mottled dappled leaf-cluster shadow with natural sunfleck gaps matching thinned outer shoots across all species!
                        if (seg.leafClusterRadius > 0.04f && te.genome.speciesId != "carnegiea_saguaro") {
                            val crownR = (seg.leafClusterRadius * 0.78f) *
                                30.0f * d * pB[2].coerceIn(0.06f, 12.0f)
                            if (crownR >= 2.2f * d) {
                                val dapAlpha = (penumbraAlpha * 0.62f).toInt().coerceIn(8, 48)
                                fillPaint.color = Color.argb(dapAlpha, 8, 20, 32)
                                for (lobe in 0..2) {
                                    val ang = sIdx * 1.7f + lobe * 2.094f
                                    val ox = cos(ang) * crownR * 0.44f
                                    val oy = sin(ang) * crownR * 0.24f
                                    val lr = crownR * (0.64f - 0.08f * lobe)
                                    ovalRect.set(pB[0] + ox - lr, pB[1] + oy - lr * 0.56f, pB[0] + ox + lr, pB[1] + oy + lr * 0.56f)
                                    canvas.drawOval(ovalRect, fillPaint)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Secondary local point light: Sanctuary 65W Candle Lantern (or Steward's right-hand brass lantern)
        val stewLanternX = steward.x + cos(steward.headingRad) * 0.25f
        val stewLanternY = steward.y + 1.05f
        val stewLanternZ = steward.z + sin(steward.headingRad) * 0.25f

        // 3) Articulated Fauna Shadows (Grounded Quadrupeds, Serpents, Hopping Bunnies & High-Flying Ravens/Herons!)
        for (ag in animals) {
            if (ag.bones.isEmpty()) continue
            casters += 1

            // Blend directional sun shadow with nearby point-light lantern shadow when animal approaches candle/lantern!
            var effLx = lx; var effLy = ly; var effLz = lz
            var localPtAlphaBoost = 0
            if (candleLit) {
                val dxC = candleX - ag.rootX
                val dyC = (candleY + 0.35f) - ag.rootY
                val dzC = candleZ - ag.rootZ
                val dC2 = dxC * dxC + dyC * dyC + dzC * dzC
                if (dC2 < 36.0f && (!solar.sunAboveHorizon || dC2 < 12.0f)) {
                    val dC = sqrt(dC2).coerceAtLeast(0.35f)
                    val ptWeight = ((1.0f - dC / 6.0f) * (if (solar.sunAboveHorizon) 0.48f else 0.92f)).coerceIn(0.0f, 0.92f)
                    effLx = lx * (1.0f - ptWeight) + (dxC / dC) * ptWeight
                    effLy = (ly * (1.0f - ptWeight) + (dyC / dC).coerceAtLeast(0.28f) * ptWeight).coerceAtLeast(0.24f)
                    effLz = lz * (1.0f - ptWeight) + (dzC / dC) * ptWeight
                    localPtAlphaBoost = (ptWeight * 58.0f).toInt()
                }
            }
            val dxSL = stewLanternX - ag.rootX
            val dzSL = stewLanternZ - ag.rootZ
            val dSL2 = dxSL * dxSL + dzSL * dzSL
            if (dSL2 < 20.0f && !solar.sunAboveHorizon) {
                val dSL = sqrt(dSL2).coerceAtLeast(0.35f)
                val wSL = ((1.0f - dSL / 4.5f) * 0.65f).coerceIn(0.0f, 0.65f)
                effLx = effLx * (1.0f - wSL) + (dxSL / dSL) * wSL
                effLy = (effLy * (1.0f - wSL) + ((stewLanternY - ag.rootY).coerceAtLeast(0.3f) / dSL) * wSL).coerceAtLeast(0.24f)
                effLz = effLz * (1.0f - wSL) + (dzSL / dSL) * wSL
                localPtAlphaBoost = max(localPtAlphaBoost, (wSL * 52.0f).toInt())
            }

            // High-altitude shadow softness attenuation for flying Ravens & Herons
            val altAtten = (1.0f / (1.0f + 0.08f * ag.airborneAltitudeM)).coerceIn(0.38f, 1.0f)
            val animShadowAlpha = ((umbraAlpha + localPtAlphaBoost) * altAtten).toInt().coerceIn(18, 142)

            for (b in ag.bones) {
                projectPointOntoTerrainShadow(reg, b.startX, b.startY, b.startZ, effLx, effLy, effLz, sh0)
                projectPointOntoTerrainShadow(reg, b.endX, b.endY, b.endZ, effLx, effLy, effLz, sh1)
                projectFn(sh0[0], sh0[1], sh0[2], pA)
                projectFn(sh1[0], sh1[1], sh1[2], pB)
                if (pA[3] > 0.0f && pB[3] > 0.0f) {
                    val sc = 0.5f * (pA[2] + pB[2]).coerceIn(0.06f, 16.0f)
                    val isWing = b.limbGroupIndex in 4..5
                    val radMult = if (isWing) 3.6f else if (b.parentBoneId <= 2 && b.limbGroupIndex < 0) 2.35f else 1.45f
                    linePaint.color = Color.argb(animShadowAlpha, 6, 14, 22)
                    linePaint.strokeWidth = max(1.1f * d, b.radiusM * radMult * 32.0f * d * sc)
                    canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                }

                // Crisp dark contact ambient-occlusion umbra directly under every planted hoof/paw/talon!
                if (b.inGroundContact) {
                    projectFn(b.endX, b.endY + 0.010f, b.endZ, pA)
                    if (pA[3] > 0.0f) {
                        val cr = max(1.4f * d, (b.radiusM * 1.85f) * 32.0f * d * pA[2].coerceIn(0.08f, 16.0f))
                        fillPaint.color = Color.argb(contactAlpha, 4, 10, 16)
                        ovalRect.set(pA[0] - cr * 1.25f, pA[1] - cr * 0.65f, pA[0] + cr * 1.25f, pA[1] + cr * 0.65f)
                        canvas.drawOval(ovalRect, fillPaint)
                    }
                }
            }
        }

        // 4) Steward Projected Silhouette Shadow + Boot Contact Umbra
        projectPointOntoTerrainShadow(reg, steward.x, steward.y + 0.05f, steward.z, lx, ly, lz, sh0)
        projectPointOntoTerrainShadow(reg, steward.x, steward.y + steward.statureHeightM, steward.z, lx, ly, lz, sh1)
        projectFn(sh0[0], sh0[1], sh0[2], pA)
        projectFn(sh1[0], sh1[1], sh1[2], pB)
        if (pA[3] > 0.0f && pB[3] > 0.0f) {
            val sc = pA[2].coerceIn(0.08f, 12.0f)
            linePaint.color = Color.argb(umbraAlpha, 6, 14, 22)
            linePaint.strokeWidth = max(2.2f * d, 0.34f * 32.0f * d * sc)
            canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)

            val bootR = max(2.4f * d, 0.24f * 32.0f * d * sc)
            fillPaint.color = Color.argb(contactAlpha, 4, 10, 16)
            ovalRect.set(pA[0] - bootR * 1.2f, pA[1] - bootR * 0.6f, pA[0] + bootR * 1.2f, pA[1] + bootR * 0.6f)
            canvas.drawOval(ovalRect, fillPaint)
            casters += 1
        }

        linePaint.strokeCap = Paint.Cap.BUTT
        lastRenderedShadowCasters = casters
    }
}

/**
 * 6. Psychrometric Humidity, Temperature & Time-of-Day Fogging Engine (`GrovePsychrometricFogEngine`):
 * - Evaluates Magnus-Tetens dew point `T_dew(T_air, RH)` and dew-point depression `DeltaT_dew = T_air - T_dew`
 *   directly from the coupled 3D `GroveFieldRegistry` thermodynamic fields!
 * - Couples `DeltaT_dew` & relative humidity `RH` with real-world astronomical time-of-day radiative boundary-layer
 *   cooling (dawn radiation mist peak, midday solar burn-off, evening valley condensation, and rainfall humidity).
 * - Computes Beer-Lambert optical extinction `beta_fog [m^-1]`, meteorological visibility `V_vis = 3.912 / beta_fog [m]`,
 *   time-of-day atmospheric scattering color `(fogR, fogG, fogB)`, per-entity 3D depth aerial-perspective fog blending,
 *   and wind-advected low-lying Pond-Hollow & valley mist layers!
 */
class GrovePsychrometricFogEngine {
    var meanAirTempC: Float = 15.5f
        private set
    var meanRelativeHumidity: Float = 0.72f
        private set
    var meanDewPointC: Float = 10.6f
        private set
    var dewPointDepressionC: Float = 4.9f
        private set
    var timeOfDayRadiativeFactor: Float = 0.55f
        private set

    var fogDensityNorm: Float = 0.22f
        private set
    var extinctionPerMeter: Float = 0.016f
        private set
    var meteorologicalVisibilityM: Float = 240.0f
        private set

    var fogColorR: Int = 186
        private set
    var fogColorG: Int = 208
        private set
    var fogColorB: Int = 218
        private set

    private var mistAdvectX: Float = 0.0f
    private var mistAdvectZ: Float = 0.0f
    private val mistRect = RectF()
    private val pMist = FloatArray(4)

    fun computeMagnusDewPointC(tempC: Float, relHum: Float): Float {
        val rhClamped = relHum.coerceIn(0.05f, 1.0f)
        val gamma = ln(rhClamped) + (17.625f * tempC) / (243.04f + tempC)
        return (243.04f * gamma) / (17.625f - gamma).coerceAtLeast(0.25f)
    }

    fun step(
        reg: GroveFieldRegistry,
        chronometer: GroveRealWorldSolarChronometer,
        sky: RelativeSpaceSkyCloudSystem,
        dt: Float,
    ) {
        val sx = reg.sizeX
        val sz = reg.sizeZ
        if (sx < 4 || sz < 4) return

        var sumT = 0.0f
        var sumRh = 0.0f
        var sumU = 0.0f
        var sumW = 0.0f
        var samples = 0

        for (z in 1 until sz - 1 step 2) {
            for (x in 1 until sx - 1 step 2) {
                val i3 = reg.idx3D(x, 1, z)
                sumT += reg.tempAirC[i3]
                sumRh += reg.relHumidity[i3].coerceIn(0.05f, 1.0f)
                sumU += reg.uAir[i3]
                sumW += reg.wAir[i3]
                samples += 1
            }
        }
        val invN = 1.0f / samples.coerceAtLeast(1).toFloat()
        meanAirTempC = sumT * invN
        meanRelativeHumidity = (sumRh * invN).coerceIn(0.05f, 1.0f)
        meanDewPointC = computeMagnusDewPointC(meanAirTempC, meanRelativeHumidity)
        dewPointDepressionC = (meanAirTempC - meanDewPointC).coerceAtLeast(0.0f)

        mistAdvectX = (mistAdvectX + (sumU * invN) * dt) % 36.0f
        mistAdvectZ = (mistAdvectZ + (sumW * invN) * dt) % 36.0f

        // Real-World Time-of-Day Radiative Cooling / Solar Burn-Off Envelope:
        // Peak condensation around pre-dawn & sunrise +1.5h; solar boundary-layer mixing burns off mist midday; evening cooling rebuilds mist!
        val hr = chronometer.localClockHours
        val rise = chronometer.sunriseClockHours
        val set = chronometer.sunsetClockHours
        val dawnDist = abs(hr - (rise + 0.45f)).let { min(it, 24.0f - it) }
        val duskDist = abs(hr - (set + 0.65f)).let { min(it, 24.0f - it) }

        val dawnPeak = exp(-(dawnDist * dawnDist) / 4.2f)
        val duskPeak = 0.72f * exp(-(duskDist * duskDist) / 5.5f)
        val nightBase = if (!chronometer.sunAboveHorizon) 0.64f else 0.18f
        val middayBurnOff = if (chronometer.sunAboveHorizon) {
            (sin(chronometer.elevationRad.coerceAtLeast(0.0f)) * (1.0f - 0.70f * sky.cloudCoverageFraction) * 0.52f)
        } else 0.0f

        timeOfDayRadiativeFactor = (max(nightBase, max(dawnPeak, duskPeak)) + 0.25f - middayBurnOff).coerceIn(0.14f, 1.25f)

        // Psychrometric condensation kernel: fog thickens rapidly as T_air approaches T_dew (dewPointDepressionC -> 0) and RH -> 100%!
        val satProximity = exp(-dewPointDepressionC / 3.8f)
        val rhExcess = ((meanRelativeHumidity - 0.48f) / 0.52f).coerceIn(0.0f, 1.0f)
        val rainMistBoost = if (sky.isPrecipitating) 0.28f else if (sky.weatherMode == GroveWeatherMode.CLEAR_DAWN_DEW) 0.24f else 0.0f
        val coolAirBoost = ((16.5f - meanAirTempC) / 14.0f).coerceIn(-0.08f, 0.22f)

        val targetDensity = (
            (0.58f * satProximity + 0.42f * rhExcess) * timeOfDayRadiativeFactor + rainMistBoost + coolAirBoost
            ).coerceIn(0.05f, 0.96f)
        fogDensityNorm += (targetDensity - fogDensityNorm) * (2.4f * dt).coerceIn(0.04f, 1.0f)

        // Koschmieder meteorological visibility law: V_vis = 3.912 / beta_ext
        extinctionPerMeter = (0.0038f + 0.068f * fogDensityNorm * fogDensityNorm).coerceIn(0.0038f, 0.075f)
        meteorologicalVisibilityM = (3.912f / extinctionPerMeter).coerceIn(52.0f, 1020.0f)

        // Time-of-Day In-Scatter Fog Chromaticity (Dawn Rose-Gold -> Morning Silver-Sage -> Daylight Azure -> Golden-Hour Amber -> Nocturnal Slate)
        val elDeg = chronometer.elevationDeg
        when {
            !chronometer.sunAboveHorizon && elDeg <= -6.0f -> {
                fogColorR = 34; fogColorG = 54; fogColorB = 76
            }
            elDeg < 8.5f && hr < 12.0f -> {
                // Dawn pearlescent amber-rose mist
                fogColorR = 216; fogColorG = 194; fogColorB = 186
            }
            elDeg < 9.5f && hr >= 12.0f -> {
                // Sunset golden-violet haze
                fogColorR = 224; fogColorG = 182; fogColorB = 156
            }
            else -> {
                // Cool PNW silver-cyan forest mist
                fogColorR = 184; fogColorG = 212; fogColorB = 220
            }
        }
    }

    @Volatile var cinematicMistEnabled: Boolean = false

    /**
     * Beer-Lambert aerial perspective fog opacity `1 - exp(-beta * max(0, depthM - startM))` in `[0..228]` alpha.
     */
    fun aerialFogAlphaForDepth(camDepthM: Float): Int {
        val mistOn = cinematicMistEnabled
        val startM = if (mistOn) 1.4f else 2.6f
        val effDens = if (mistOn) max(fogDensityNorm, 0.74f) else fogDensityNorm
        if (camDepthM <= startM || effDens < 0.06f) return 0
        val effBeta = if (mistOn) max(extinctionPerMeter, 0.056f) * 1.95f else extinctionPerMeter
        val opticalDepth = effBeta * (camDepthM - startM)
        val maxScatter = if (mistOn) 0.90f else 0.78f
        val scatterFrac = (1.0f - exp(-opticalDepth)).coerceIn(0.0f, maxScatter)
        return (scatterFrac * (if (mistOn) 246.0f else 235.0f)).toInt().coerceIn(0, if (mistOn) 226 else 186)
    }

    fun blendColorWithAerialFog(baseArgb: Int, camDepthM: Float): Int {
        val fAlpha = aerialFogAlphaForDepth(camDepthM)
        if (fAlpha <= 4) return baseArgb
        val w = (fAlpha / 255.0f).coerceIn(0.0f, 0.76f)
        val om = 1.0f - w
        val a = (baseArgb ushr 24) and 0xFF
        val r = (((baseArgb ushr 16) and 0xFF) * om + fogColorR * w).toInt().coerceIn(0, 255)
        val g = (((baseArgb ushr 8) and 0xFF) * om + fogColorG * w).toInt().coerceIn(0, 255)
        val b = ((baseArgb and 0xFF) * om + fogColorB * w).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    /**
     * Renders distant horizon atmospheric fog diffusion + wind-advected low-lying Pond-Hollow & valley ground-mist layers!
     */
    fun renderAtmosphericFogVeilAndValleyMist(
        canvas: Canvas,
        w: Float,
        h: Float,
        reg: GroveFieldRegistry,
        cameraMode: GroveCameraMode,
        horizonY: Float,
        d: Float,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        fillPaint: Paint,
    ) {
        val mistOn = cinematicMistEnabled
        val effFogDens = if (mistOn) max(fogDensityNorm, 0.78f) else fogDensityNorm
        if (effFogDens < 0.06f) return
        fillPaint.shader = null
        fillPaint.colorFilter = null

        // 1) Seamless Horizon Atmospheric Haze Band anchored on unclamped optical horizonY (zero pitch-look clipping!)
        if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
            val hY = if (!horizonY.isNaN()) horizonY else (h * 0.40f)
            val clearNightAtten = if (!mistOn && effFogDens < 0.25f) 0.25f else 1.0f
            val bandHalfH = (42.0f + 108.0f * effFogDens) * d * (if (mistOn) 1.65f else 1.0f)
            val peakAlpha = (effFogDens * clearNightAtten * (if (mistOn) 176.0f else 116.0f)).toInt().coerceIn(0, if (mistOn) 182 else 124)

            // Continuous full-viewport ambient mist veil guarantees no background strip is ever missed while looking up/down
            if (mistOn || effFogDens >= 0.18f) {
                val baseVeilAlpha = ((if (mistOn) 38f else 14f) * effFogDens).toInt().coerceIn(4, 48)
                fillPaint.color = Color.argb(baseVeilAlpha, fogColorR, fogColorG, fogColorB)
                mistRect.set(0.0f, 0.0f, w, h)
                canvas.drawRect(mistRect, fillPaint)
            }

            if (peakAlpha >= 4) {
                val rawYTop = hY - bandHalfH * 0.90f
                val rawYBot = hY + bandHalfH * 1.15f
                val drawTop = rawYTop.coerceIn(0.0f, h)
                val drawBot = rawYBot.coerceIn(0.0f, h)
                if (drawBot > drawTop + 1.0f) {
                    val midFogCol = Color.argb(peakAlpha, fogColorR, fogColorG, fogColorB)
                    fillPaint.shader = android.graphics.LinearGradient(
                        0.0f, rawYTop, 0.0f, rawYBot,
                        intArrayOf(0x00000000, midFogCol, 0x00000000),
                        floatArrayOf(0.0f, 0.46f, 1.0f),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                    fillPaint.color = 0xFFFFFFFF.toInt()
                    mistRect.set(0.0f, drawTop, w, drawBot)
                    canvas.drawRect(mistRect, fillPaint)
                    fillPaint.shader = null
                }
            }
            if (mistOn) {
                val rawWashTop = hY - bandHalfH * 0.45f
                val rawWashBot = kotlin.math.max(h, hY + h * 0.80f)
                val drawWashTop = rawWashTop.coerceIn(0.0f, h)
                if (h > drawWashTop + 1.0f) {
                    fillPaint.shader = android.graphics.LinearGradient(
                        0.0f, rawWashTop, 0.0f, rawWashBot,
                        intArrayOf(0x00000000, Color.argb(56, fogColorR, fogColorG, fogColorB)),
                        floatArrayOf(0.0f, 0.55f),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                    fillPaint.color = 0xFFFFFFFF.toInt()
                    mistRect.set(0.0f, drawWashTop, w, h)
                    canvas.drawRect(mistRect, fillPaint)
                    fillPaint.shader = null
                }
            }
        } else if (mistOn) {
            fillPaint.color = Color.argb(54, fogColorR, fogColorG, fogColorB)
            mistRect.set(0.0f, 0.0f, w, h)
            canvas.drawRect(mistRect, fillPaint)
        }

        // 2) Advected Low-Lying Pond-Hollow & Cool-Depression Ground-Mist Plumes (including edge cells!)
        val sx = reg.sizeX
        val sz = reg.sizeZ
        for (z in 0 until sz step 2) {
            for (x in 0 until sx step 2) {
                val i2 = reg.idx2D(x, z)
                val hw = reg.waterDepthM[i2]
                val i3 = reg.idx3D(x, 1, z)
                val localT = reg.tempAirC[i3]
                val localRh = reg.relHumidity[i3].coerceIn(0.05f, 1.0f)
                val localDepr = (localT - computeMagnusDewPointC(localT, localRh)).coerceAtLeast(0.0f)

                val hollowWetBoost = if (hw > 0.015f) 0.32f else 0.0f
                val localMist = (effFogDens * (0.65f + 0.55f * exp(-localDepr / 3.2f)) + hollowWetBoost + (if (mistOn) 0.22f else 0f)).coerceIn(0.0f, 1.0f)
                if (localMist < 0.22f) continue

                val driftX = sin((x * 0.75f + mistAdvectX * 0.45f)) * 0.65f
                val driftZ = cos((z * 0.75f + mistAdvectZ * 0.45f)) * 0.65f
                val wx = ((x + 0.5f) * reg.cellSizeX + driftX).coerceIn(0.4f, reg.worldExtentX() - 0.4f)
                val wz = ((z + 0.5f) * reg.cellSizeZ + driftZ).coerceIn(0.4f, reg.worldExtentZ() - 0.4f)
                val wy = reg.terrainElevationM[i2] + hw + 0.32f + 0.14f * sin(x + z + mistAdvectX)

                projectFn(wx, wy, wz, pMist)
                if (pMist[3] <= 0.0f) continue
                val sc = pMist[2].coerceIn(0.08f, 5.5f)
                val rxPx = (1.55f * reg.cellSizeX * 32.0f * d * sc).coerceIn(10.0f * d, 165.0f * d)
                val ryPx = rxPx * (if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) 0.78f else 0.34f)
                val mAlpha = (localMist * (if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) 46.0f else 62.0f)).toInt().coerceIn(8, 72)

                fillPaint.color = Color.argb(mAlpha, fogColorR, fogColorG, fogColorB)
                mistRect.set(pMist[0] - rxPx, pMist[1] - ryPx, pMist[0] + rxPx, pMist[1] + ryPx)
                canvas.drawOval(mistRect, fillPaint)
            }
        }
    }
}
