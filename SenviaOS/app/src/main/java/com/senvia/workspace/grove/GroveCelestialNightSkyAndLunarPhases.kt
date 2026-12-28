package com.senvia.workspace.grove

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Eight canonical synodic lunar phases across the 29.530588853-day lunar cycle (`phase01 in [0.0, 1.0)`):
 *   `0.00` = New Moon, `0.125` = Waxing Crescent, `0.25` = First Quarter, `0.375` = Waxing Gibbous,
 *   `0.50` = Full Moon, `0.625` = Waning Gibbous, `0.75` = Last Quarter, `0.875` = Waning Crescent.
 */
enum class SynodicMoonPhasePreset(
    val label: String,
    val shortChip: String,
    val fixedPhase01: Float, // -1f = Live Astronomical Ephemeris
) {
    AUTO_EPHEMERIS("Moon: Auto Ephemeris", "🌙 Auto", -1.0f),
    NEW_MOON("New Moon (0%)", "🌑 New", 0.01f),
    WAXING_CRESCENT("Waxing Crescent (25%)", "🌒 Wax Cres", 0.14f),
    FIRST_QUARTER("First Quarter (50%)", "🌓 1st Qtr", 0.25f),
    WAXING_GIBBOUS("Waxing Gibbous (78%)", "🌔 Wax Gib", 0.38f),
    FULL_MOON("Full Moon (100%)", "🌕 Full", 0.50f),
    WANING_GIBBOUS("Waning Gibbous (78%)", "🌖 Wan Gib", 0.62f),
    LAST_QUARTER("Last Quarter (50%)", "🌗 Last Qtr", 0.75f),
    WANING_CRESCENT("Waning Crescent (22%)", "🌘 Wan Cres", 0.86f);

    fun nextPreset(): SynodicMoonPhasePreset {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

class GroveStarCatalogEntry(
    val azRad: Float,
    val elRad: Float,
    val magnitude: Float,
    val colorRgb: Int,
    val name: String,
    val twinklePhase: Float,
)

/**
 * Shared Astronomical Night-Sky Starfield, Milky Way & 8-Phase Synodic Lunar Terminator Engine:
 * Powers nocturnal stars, constellations, and geometrically exact synodic Moon phases (`0..1`)
 * across Sanctuary Grove, Track Car Driving Simulator, and 3D Flight Simulator!
 */
object GroveCelestialNightSkyAndLunarPhases {
    const val SYNODIC_MONTH_DAYS: Double = 29.530588853
    // Known astronomical New Moon epoch: 2000-01-06 18:14 UTC (JD 2451550.26)
    private const val KNOWN_NEW_MOON_UNIX_DAYS: Double = 10962.7597

    var activePreset: SynodicMoonPhasePreset = SynodicMoonPhasePreset.AUTO_EPHEMERIS

    private val stars = ArrayList<GroveStarCatalogEntry>(260)
    private val constellationPairs = ArrayList<IntArray>(28)
    private val starSx = FloatArray(260)
    private val starSy = FloatArray(260)
    private val starVis = BooleanArray(260)

    private val litLimbPath = Path()
    private val moonOval = RectF()
    private val termOval = RectF()
    private var catalogSeeded = false

    fun cycleMoonPhasePreset(): SynodicMoonPhasePreset {
        activePreset = activePreset.nextPreset()
        return activePreset
    }

    /**
     * Computes true synodic lunar phase `phase01 in [0.0, 1.0)` (`0.0 = New`, `0.25 = First Quarter`,
     * `0.50 = Full`, `0.75 = Last Quarter`) from active preset or real astronomical Julian/Unix day.
     */
    fun currentLunarPhase01(dayOfYear: Int = -1, clockHours: Float = 12.0f): Float {
        if (activePreset != SynodicMoonPhasePreset.AUTO_EPHEMERIS) {
            return activePreset.fixedPhase01.coerceIn(0.0f, 0.999f)
        }
        val cal = Calendar.getInstance()
        val unixDays = if (dayOfYear > 0) {
            val year = cal.get(Calendar.YEAR).coerceAtLeast(2025)
            val approxDaysSince1970 = (year - 1970) * 365.2425 + (dayOfYear - 1).toDouble() + (clockHours.toDouble() / 24.0)
            approxDaysSince1970
        } else {
            System.currentTimeMillis().toDouble() / 86_400_000.0
        }
        val cycles = (unixDays - KNOWN_NEW_MOON_UNIX_DAYS) / SYNODIC_MONTH_DAYS
        val frac = (cycles - floor(cycles)).toFloat()
        return ((frac % 1.0f) + 1.0f) % 1.0f
    }

    /**
     * Illuminated lunar fraction `k in [0.0 .. 1.0]`: `k = 0.5 * (1 - cos(2 * pi * phase01))`.
     */
    fun illuminatedFraction(phase01: Float): Float {
        val ang = 2.0f * PI.toFloat() * phase01
        return (0.5f * (1.0f - cos(ang))).coerceIn(0.0f, 1.0f)
    }

    fun phaseNameFor(phase01: Float): String {
        val p = ((phase01 % 1.0f) + 1.0f) % 1.0f
        return when {
            p < 0.045f || p >= 0.955f -> "New Moon"
            p < 0.205f -> "Waxing Crescent"
            p < 0.295f -> "First Quarter"
            p < 0.455f -> "Waxing Gibbous"
            p < 0.545f -> "Full Moon"
            p < 0.705f -> "Waning Gibbous"
            p < 0.795f -> "Last Quarter"
            else -> "Waning Crescent"
        }
    }

    fun phaseGlyphFor(phase01: Float): String {
        val p = ((phase01 % 1.0f) + 1.0f) % 1.0f
        return when {
            p < 0.045f || p >= 0.955f -> "🌑"
            p < 0.205f -> "🌒"
            p < 0.295f -> "🌓"
            p < 0.455f -> "🌔"
            p < 0.545f -> "🌕"
            p < 0.705f -> "🌖"
            p < 0.795f -> "🌗"
            else -> "🌘"
        }
    }

    fun formatCompactLunarSummary(dayOfYear: Int = -1, clockHours: Float = 12.0f): String {
        val p = currentLunarPhase01(dayOfYear, clockHours)
        val illumPct = (illuminatedFraction(p) * 100f).roundToInt()
        return String.format(Locale.US, "%s %s (%d%%)", phaseGlyphFor(p), phaseNameFor(p), illumPct)
    }

    /**
     * Renders an astronomically accurate spherical-terminator Synodic Moon disk at `(cx, cy)` with radius `rPx`:
     *   - Soft phase-scaled nocturnal moonlight corona halo,
     *   - Subtle Da Vinci earthshine across the unlit lunar night hemisphere + subtle dark-limb rim,
     *   - Exact sunlit lunar hemisphere + cosine-foreshortened elliptical terminator (`rx = R * |cos(2*pi*phase)|`),
     *   - Realistic lunar Maria (`Mare Imbrium`, `Mare Serenitatis`, `Mare Tranquillitatis`, `Oceanus Procellarum`, `Tycho`)
     *     clipped cleanly inside the illuminated phase crescent/quarter/gibbous/full region!
     */
    fun drawSynodicMoonDiskWithPhase(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rPx: Float,
        phase01In: Float,
        visibility01: Float,
        northernHemisphereTiltRad: Float = 0.24f,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val vis = visibility01.coerceIn(0.0f, 1.0f)
        if (vis <= 0.02f || rPx <= 1.2f) return
        val phase = ((phase01In % 1.0f) + 1.0f) % 1.0f
        val illum = illuminatedFraction(phase)
        val phaseAngle = 2.0f * PI.toFloat() * phase
        val isWaxing = (phase <= 0.5f) // Sunlit limb on Right in Northern Hemisphere (`48.75° N` Bellingham!)
        val cosTerm = cos(phaseAngle)  // +1 at New (dark), 0 at Quarter, -1 at Full (100% lit)

        fillPaint.shader = null
        fillPaint.colorFilter = null

        // 1) Phase-proportional nocturnal lunar atmospheric corona halo
        val haloStrength = (0.14f + 0.86f * illum) * vis
        val outerHaloA = (haloStrength * 56f).toInt().coerceIn(0, 64)
        if (outerHaloA > 3) {
            fillPaint.color = Color.argb(outerHaloA, 186, 214, 255)
            canvas.drawCircle(cx, cy, rPx * (1.85f + 1.15f * illum), fillPaint)
            fillPaint.color = Color.argb((outerHaloA * 1.45f).toInt().coerceIn(0, 92), 216, 232, 255)
            canvas.drawCircle(cx, cy, rPx * (1.28f + 0.35f * illum), fillPaint)
        }

        // 2) Unlit lunar hemisphere with subtle Da Vinci Earthshine (`ashy glow` strongest during crescents!)
        val earthshineA = ((58f + 36f * (1.0f - illum)) * vis).toInt().coerceIn(18, 118)
        fillPaint.color = Color.argb(earthshineA, 34, 48, 72)
        canvas.drawCircle(cx, cy, rPx, fillPaint)

        // Subtle lunar limb outline so even New Moon / thin crescent shows a faint astronomical earthshine disc
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = max(0.8f, rPx * 0.06f)
        linePaint.color = Color.argb((46f * vis).toInt().coerceIn(10, 64), 124, 152, 196)
        canvas.drawCircle(cx, cy, rPx, linePaint)

        // 3) Construct exact 3D spherical phase terminator Path (rotated by mild celestial parallactic tilt)
        if (illum > 0.012f) {
            canvas.save()
            canvas.rotate(Math.toDegrees(northernHemisphereTiltRad.toDouble()).toFloat(), cx, cy)

            moonOval.set(cx - rPx, cy - rPx, cx + rPx, cy + rPx)
            val rxTerm = (abs(cosTerm) * rPx).coerceIn(0.02f, rPx)
            termOval.set(cx - rxTerm, cy - rPx, cx + rxTerm, cy + rPx)

            litLimbPath.reset()
            if (illum >= 0.992f) {
                litLimbPath.addCircle(cx, cy, rPx, Path.Direction.CW)
            } else if (isWaxing) {
                // Outer sunlit right semicircle: top (-90 deg) -> right (0 deg) -> bottom (+90 deg)
                litLimbPath.arcTo(moonOval, -90f, 180f, true)
                if (cosTerm >= 0f) {
                    // Waxing Crescent (`phase < 0.25`): terminator bows RIGHT, carving out dark left side
                    litLimbPath.arcTo(termOval, 90f, -180f, false)
                } else {
                    // Waxing Gibbous (`0.25 < phase < 0.50`): terminator bows LEFT, adding sunlit gibbous bulge
                    litLimbPath.arcTo(termOval, 90f, 180f, false)
                }
                litLimbPath.close()
            } else {
                // Waning: outer sunlit left semicircle: top (-90 deg) -> left (-180 deg) -> bottom (-270 deg)
                litLimbPath.arcTo(moonOval, -90f, -180f, true)
                if (cosTerm < 0f) {
                    // Waning Gibbous (`0.50 < phase < 0.75`): terminator bows RIGHT
                    litLimbPath.arcTo(termOval, 90f, -180f, false)
                } else {
                    // Waning Crescent (`phase > 0.75`): terminator bows LEFT
                    litLimbPath.arcTo(termOval, 90f, 180f, false)
                }
                litLimbPath.close()
            }

            val litAlpha = (242f * vis).toInt().coerceIn(28, 248)
            fillPaint.color = Color.argb(litAlpha, 244, 247, 255)
            canvas.drawPath(litLimbPath, fillPaint)

            // Clip subtle seleno-topographic basaltic Lunar Maria & Tycho ray crater inside the illuminated region!
            canvas.save()
            canvas.clipPath(litLimbPath)
            val mariaA = (66f * vis).toInt().coerceIn(12, 78)
            fillPaint.color = Color.argb(mariaA, 152, 168, 196)
            // Mare Imbrium & Oceanus Procellarum (upper-left quadrant)
            canvas.drawCircle(cx - rPx * 0.28f, cy - rPx * 0.22f, rPx * 0.30f, fillPaint)
            canvas.drawCircle(cx - rPx * 0.44f, cy + rPx * 0.08f, rPx * 0.24f, fillPaint)
            // Mare Serenitatis & Mare Tranquillitatis (upper-right / equatorial)
            canvas.drawCircle(cx + rPx * 0.16f, cy - rPx * 0.18f, rPx * 0.21f, fillPaint)
            canvas.drawCircle(cx + rPx * 0.30f, cy + rPx * 0.06f, rPx * 0.23f, fillPaint)
            // Mare Crisium (far northeast limb)
            canvas.drawCircle(cx + rPx * 0.56f, cy - rPx * 0.16f, rPx * 0.13f, fillPaint)
            // Bright southern highlands & Tycho crater highlight
            fillPaint.color = Color.argb((84f * vis).toInt().coerceIn(10, 96), 255, 255, 255)
            canvas.drawCircle(cx - rPx * 0.10f, cy + rPx * 0.52f, max(1.0f, rPx * 0.10f), fillPaint)
            canvas.restore()

            canvas.restore()
        }
    }

    private fun ensureStarCatalogSeeded() {
        if (catalogSeeded && stars.isNotEmpty()) return
        catalogSeeded = true
        stars.clear()
        constellationPairs.clear()

        fun addNamed(azDeg: Float, elDeg: Float, mag: Float, rgb: Int, name: String = ""): Int {
            val idx = stars.size
            val deg2Rad = (PI / 180.0).toFloat()
            // Convert compass azimuth (0=N=-Z, 90=E=+X, 180=S=+Z, 270=W=-X) to Grove atan2(dz, dx) world azimuth!
            val compassRad = azDeg * deg2Rad
            val dx = sin(compassRad)
            val dz = -cos(compassRad)
            val worldAz = atan2(dz, dx)
            stars.add(
                GroveStarCatalogEntry(
                    azRad = worldAz,
                    elRad = (elDeg * deg2Rad).coerceIn(0.05f, 1.48f),
                    magnitude = mag,
                    colorRgb = rgb,
                    name = name,
                    twinklePhase = (idx * 0.83f) % 6.283f,
                )
            )
            return idx
        }

        // 1) Polaris (North Star at Bellingham 48.75° N elevation!) & Ursa Major (Big Dipper)
        addNamed(0.0f, 48.75f, 1.95f, 0xFFF8FAFC.toInt(), "Polaris")
        val dubhe = addNamed(332f, 41f, 1.80f, 0xFFFFE4B5.toInt(), "Dubhe")
        val merak = addNamed(327f, 35f, 2.35f, 0xFFF0F9FF.toInt())
        val phecda = addNamed(316f, 33f, 2.42f, 0xFFF0F9FF.toInt())
        val megrez = addNamed(319f, 39f, 3.25f, 0xFFF8FAFC.toInt())
        val alioth = addNamed(309f, 43f, 1.76f, 0xFFE0F2FE.toInt())
        val mizar = addNamed(301f, 46f, 2.22f, 0xFFE0F2FE.toInt())
        val alkaid = addNamed(291f, 48f, 1.85f, 0xFFBAE6FD.toInt(), "Alkaid")
        constellationPairs.add(intArrayOf(dubhe, merak))
        constellationPairs.add(intArrayOf(merak, phecda))
        constellationPairs.add(intArrayOf(phecda, megrez))
        constellationPairs.add(intArrayOf(megrez, dubhe))
        constellationPairs.add(intArrayOf(megrez, alioth))
        constellationPairs.add(intArrayOf(alioth, mizar))
        constellationPairs.add(intArrayOf(mizar, alkaid))

        // 2) Cassiopeia W-Asterism high in northern Bellingham sky
        val caph = addNamed(26f, 56f, 2.28f, 0xFFFFFBEB.toInt())
        val schedar = addNamed(34f, 52f, 2.24f, 0xFFFED7AA.toInt(), "Schedar")
        val navi = addNamed(41f, 58f, 2.15f, 0xFFBAE6FD.toInt())
        val ruchbah = addNamed(49f, 54f, 2.66f, 0xFFF8FAFC.toInt())
        val segin = addNamed(57f, 60f, 3.35f, 0xFFE0F2FE.toInt())
        constellationPairs.add(intArrayOf(caph, schedar))
        constellationPairs.add(intArrayOf(schedar, navi))
        constellationPairs.add(intArrayOf(navi, ruchbah))
        constellationPairs.add(intArrayOf(ruchbah, segin))

        // 3) Orion the Hunter & Sirius over the Southern Sanctuary Horizon
        val betelgeuse = addNamed(156f, 36f, 0.45f, 0xFFFDBA74.toInt(), "Betelgeuse")
        val bellatrix = addNamed(172f, 34f, 1.64f, 0xFFBAE6FD.toInt())
        val alnitak = addNamed(162f, 26f, 1.74f, 0xFFBAE6FD.toInt())
        val alnilam = addNamed(165f, 27f, 1.69f, 0xFFE0F2FE.toInt())
        val mintaka = addNamed(168f, 28f, 2.23f, 0xFFBAE6FD.toInt())
        val saiph = addNamed(159f, 18f, 2.06f, 0xFFBAE6FD.toInt())
        val rigel = addNamed(175f, 19f, 0.15f, 0xFF93C5FD.toInt(), "Rigel")
        constellationPairs.add(intArrayOf(betelgeuse, bellatrix))
        constellationPairs.add(intArrayOf(betelgeuse, alnitak))
        constellationPairs.add(intArrayOf(bellatrix, mintaka))
        constellationPairs.add(intArrayOf(alnitak, alnilam))
        constellationPairs.add(intArrayOf(alnilam, mintaka))
        constellationPairs.add(intArrayOf(alnitak, saiph))
        constellationPairs.add(intArrayOf(mintaka, rigel))
        constellationPairs.add(intArrayOf(saiph, rigel))

        addNamed(142f, 16f, -1.46f, 0xFFBAE6FD.toInt(), "Sirius")
        addNamed(248f, 44f, 0.03f, 0xFFDBEAFE.toInt(), "Vega")
        addNamed(108f, 52f, 0.08f, 0xFFFEF08A.toInt(), "Capella")
        addNamed(218f, 31f, -0.05f, 0xFFFED7AA.toInt(), "Arcturus")
        addNamed(198f, 46f, 0.85f, 0xFFFECACA.toInt(), "Aldebaran")

        // 4) Cygnus Northern Cross
        val deneb = addNamed(268f, 58f, 1.25f, 0xFFE0F2FE.toInt(), "Deneb")
        val sadr = addNamed(264f, 49f, 2.23f, 0xFFFEF3C7.toInt())
        val albireo = addNamed(259f, 38f, 3.05f, 0xFFFDE68A.toInt())
        val gienah = addNamed(254f, 47f, 2.48f, 0xFFFED7AA.toInt())
        val fawaris = addNamed(274f, 51f, 2.86f, 0xFFE0F2FE.toInt())
        constellationPairs.add(intArrayOf(deneb, sadr))
        constellationPairs.add(intArrayOf(sadr, albireo))
        constellationPairs.add(intArrayOf(gienah, sadr))
        constellationPairs.add(intArrayOf(sadr, fawaris))

        // 5) Populate 260 spectral background & Milky Way stars via Fibonacci golden-angle dome distribution
        val spectralColors = intArrayOf(
            0xFFBAE6FD.toInt(), // O/B blue-white
            0xFFF1F5F9.toInt(), // A/F pure white
            0xFFFEF9C3.toInt(), // G solar ivory
            0xFFFED7AA.toInt(), // K warm orange
            0xFFE0F2FE.toInt(),
        )
        var seedIdx = 0
        while (stars.size < 260) {
            seedIdx += 1
            val az = ((seedIdx * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F) % (2.0f * PI.toFloat())) - PI.toFloat()
            val u = ((seedIdx * 73 + 19) % 197) / 197.0f
            // Concentrate 45% along an inclined Milky Way great-circle arc across the PNW canopy!
            val milkyBandEl = 0.42f + 0.34f * sin(az - 0.75f)
            val el = if (seedIdx % 9 < 4) {
                (milkyBandEl + (((seedIdx * 29) % 41) / 41.0f - 0.5f) * 0.24f).coerceIn(0.04f, 1.25f)
            } else {
                asin(u.coerceIn(0.04f, 0.96f))
            }
            val mag = 1.65f + ((seedIdx * 43) % 100) * 0.028f
            val col = spectralColors[seedIdx % spectralColors.size]
            stars.add(GroveStarCatalogEntry(az, el, mag, col, "", (u * 6.283f)))
        }
    }

    /**
     * Renders the nocturnal Starfield, Milky Way luminous band, Constellation lines, and 8-Phase Synodic Moon
     * into the perspective sky dome of Sanctuary Grove or Track Car Driving Simulator!
     */
    fun drawPerspectiveNightSkyStarsAndMoonPhases(
        canvas: Canvas,
        w: Float,
        h: Float,
        horizonY: Float,
        viewAzRad: Float,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        simTimeSec: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        cleanViewMode: Boolean = false,
        horizFocalPx: Float = -1.0f,
    ) {
        ensureStarCatalogSeeded()

        val effHorizFocalPx = if (horizFocalPx > 64f) horizFocalPx else (w * 0.56f)
        val sunElDeg = solar.solarElevationDeg
        // Stars emerge smoothly during civil/nautical twilight (`+1.2 deg` down to `-9.5 deg`)
        val rawStarVis = ((1.2f - sunElDeg) / 10.7f).coerceIn(0.0f, 1.0f)
        val cloudClear = (1.0f - 0.74f * sky.cloudCoverageFraction).coerceIn(0.18f, 1.0f)
        val starVis01 = (rawStarVis * rawStarVis * cloudClear).coerceIn(0.0f, 1.0f)

        val maxSkyY = (horizonY - 4.0f * d).coerceIn(28f * d, h * 0.62f)

        // 1) Composite Milky Way Graphic Backdrop + Visible Planets + Navigational Hero Stars & Constellations!
        if (starVis01 > 0.03f) {
            fillPaint.shader = null
            fillPaint.colorFilter = null

            SenviaCelestialBackdropCompositor.drawCompositeMilkyWayBackdrop(
                canvas = canvas,
                w = w,
                topY = 0f,
                bottomY = maxSkyY,
                viewAzRad = viewAzRad,
                alpha01 = starVis01,
                horizFocalPx = effHorizFocalPx,
            )

            SenviaCelestialBackdropCompositor.drawVisiblePlanetsOverlay(
                canvas = canvas,
                w = w,
                maxSkyY = maxSkyY,
                viewAzRad = viewAzRad,
                starVis01 = starVis01,
                simTimeSec = simTimeSec,
                d = d,
                fillPaint = fillPaint,
                linePaint = linePaint,
                cleanViewMode = cleanViewMode,
                horizFocalPx = effHorizFocalPx,
            )

            // Static world-compass starfield aligned strictly with N/E/S/W headings (zero sky rotation drift)
            val slowSiderealDrift = 0.0f
            for (i in stars.indices) {
                val st = stars[i]
                var relAz = (st.azRad + slowSiderealDrift) - viewAzRad
                while (relAz > PI.toFloat()) relAz -= 2.0f * PI.toFloat()
                while (relAz < -PI.toFloat()) relAz += 2.0f * PI.toFloat()
                val cosRel = cos(relAz)
                if (cosRel <= 0.14f) {
                    starVis[i] = false
                    continue
                }
                val sx = w * 0.5f + (sin(relAz) / cosRel.coerceAtLeast(0.20f)) * effHorizFocalPx
                val sy = maxSkyY - (st.elRad / 1.26f) * (maxSkyY * 0.92f)
                if (sx < 4f || sx > w - 4f || sy < 6f || sy > maxSkyY) {
                    starVis[i] = false
                    continue
                }
                starVis[i] = true
                starSx[i] = sx
                starSy[i] = sy

                val twinkle = 0.74f + 0.26f * sin(simTimeSec * (2.2f + (i % 5) * 0.45f) + st.twinklePhase)
                val lum = ((4.6f - st.magnitude) / 5.2f).coerceIn(0.18f, 1.0f)
                val sAlpha = (255.0f * starVis01 * lum * twinkle).toInt().coerceIn(14, 255)
                val rStar = ((0.75f + 1.85f * lum) * d).coerceIn(0.75f * d, 3.0f * d)

                if (st.magnitude < 0.95f && starVis01 > 0.30f) {
                    // Diffraction halo + 4-ray cross spike on 1st-magnitude stars (Sirius, Vega, Rigel, Betelgeuse, Arcturus!)
                    fillPaint.color = (st.colorRgb and 0x00FFFFFF) or (((sAlpha / 4).coerceAtLeast(10)) shl 24)
                    canvas.drawCircle(sx, sy, rStar * 2.5f, fillPaint)
                }
                fillPaint.color = (st.colorRgb and 0x00FFFFFF) or (sAlpha shl 24)
                canvas.drawCircle(sx, sy, rStar, fillPaint)
            }

            // Subtle astronomical constellation lines connecting Ursa Major, Cassiopeia, Orion & Cygnus
            if (!cleanViewMode && starVis01 > 0.28f) {
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = 0.85f * d
                linePaint.color = Color.argb((starVis01 * 56f).toInt().coerceIn(10, 62), 125, 211, 252)
                for (pair in constellationPairs) {
                    val a = pair[0]
                    val b = pair[1]
                    if (a in stars.indices && b in stars.indices && starVis[a] && starVis[b]) {
                        val dx = starSx[a] - starSx[b]
                        val dy = starSy[a] - starSy[b]
                        if (dx * dx + dy * dy < (w * 0.34f) * (w * 0.34f)) {
                            canvas.drawLine(starSx[a], starSy[a], starSx[b], starSy[b], linePaint)
                        }
                    }
                }
            }
        }

        // 2) Synodic Moon with Geometrically Exact Spherical Phase Terminator!
        // Moon elongation angle relative to the Sun in azimuth is `2 * pi * phase01` (Full Moon rises opposite Sun;
        // First/Last Quarter are visible even in late afternoon / early morning sky as well as night!).
        val phase01 = currentLunarPhase01(solar.chronometer.dayOfYear, solar.chronometer.localClockHours)
        val illum = illuminatedFraction(phase01)
        val sunWorldAz = if (solar.sunAboveHorizon) {
            atan2(solar.sunDirZ, solar.sunDirX)
        } else {
            // Note: when !sunAboveHorizon, solar.sunDir already points toward nocturnal lunar illumination!
            atan2(-solar.sunDirZ, -solar.sunDirX)
        }
        val moonElongationRad = 2.0f * PI.toFloat() * phase01
        val moonWorldAz = if (!solar.sunAboveHorizon) {
            // At night, place Moon along the nocturnal illumination azimuth offset subtly by synodic phase
            atan2(solar.sunDirZ, solar.sunDirX) + (phase01 - 0.5f) * 0.75f
        } else {
            sunWorldAz - moonElongationRad
        }
        var relMoonAz = moonWorldAz - viewAzRad
        while (relMoonAz > PI.toFloat()) relMoonAz -= 2.0f * PI.toFloat()
        while (relMoonAz < -PI.toFloat()) relMoonAz += 2.0f * PI.toFloat()

        // Moon visibility: vivid throughout night & twilight; softly visible in blue daytime sky for Quarter/Gibbous phases!
        val nightMoonVis = ((4.0f - sunElDeg) / 10.5f).coerceIn(0.0f, 1.0f)
        val dayQuarterVis = if (illum > 0.22f) (0.36f * illum) else 0.0f
        val moonVis01 = (max(nightMoonVis, dayQuarterVis) * (1.0f - 0.58f * sky.cloudCoverageFraction)).coerceIn(0.0f, 1.0f)
        val moonElRad = if (!solar.sunAboveHorizon) {
            (0.42f + 0.22f * sin(phase01 * PI.toFloat())).coerceIn(0.22f, 0.78f)
        } else {
            (0.34f + 0.18f * cos(relMoonAz)).coerceIn(0.18f, 0.68f)
        }

        val cosMoon = cos(relMoonAz)
        if (moonVis01 > 0.05f && cosMoon > 0.14f) {
            val moonSx = w * 0.5f + (sin(relMoonAz) / cosMoon.coerceAtLeast(0.20f)) * effHorizFocalPx
            val moonSy = (maxSkyY - (moonElRad / 1.18f) * (maxSkyY * 0.80f)).coerceIn(24f * d, maxSkyY - 14f * d)
            drawSynodicMoonDiskWithPhase(
                canvas = canvas,
                cx = moonSx,
                cy = moonSy,
                rPx = 12.5f * d,
                phase01In = phase01,
                visibility01 = moonVis01,
                northernHemisphereTiltRad = 0.22f,
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
        }
    }
}

/**
 * High-Resolution Pre-Rendered Composite Milky Way, Deep-Sky Nebula & Background Starfield Backdrop
 * (`SenviaCelestialBackdropCompositor`).
 *
 * Synthesizes a single cached 1024x512 panoramic equirectangular graphic composite once, replacing
 * expensive per-frame brute-force galaxy/star-dust loops across Sanctuary Grove, Flight Simulator,
 * and Space Simulator, leaving crisp foreground rendering for navigational stars, planets & Moon!
 */
object SenviaCelestialBackdropCompositor {
    private const val BACKDROP_W = 1024
    private const val BACKDROP_H = 512

    @Volatile private var cachedBackdrop: Bitmap? = null
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val planetLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 22f
        color = 0xCCFFE8B6.toInt()
    }
    private val srcRectA = Rect()
    private val dstRectA = RectF()
    private val srcRectB = Rect()
    private val dstRectB = RectF()

    data class VisiblePlanetSpec(
        val name: String,
        val azRad: Float,
        val elRad: Float,
        val colorArgb: Int,
        val radiusDp: Float,
        val hasRings: Boolean,
    )

    private val nakedEyePlanets = listOf(
        VisiblePlanetSpec("Venus", 2.32f, 0.32f, 0xFFFFF8DC.toInt(), 3.6f, false),
        VisiblePlanetSpec("Jupiter", 0.94f, 0.64f, 0xFFFFE5B8.toInt(), 3.2f, false),
        VisiblePlanetSpec("Mars", -0.62f, 0.48f, 0xFFFFA578.toInt(), 2.5f, false),
        VisiblePlanetSpec("Saturn", -1.96f, 0.54f, 0xFFF3DDA2.toInt(), 2.6f, true),
    )

    @Synchronized
    fun getOrCreateMilkyWayBackdropBitmap(): Bitmap {
        cachedBackdrop?.let { if (!it.isRecycled) return it }
        val bmp = Bitmap.createBitmap(BACKDROP_W, BACKDROP_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // 1) Scaled-back Earth dark-sky Milky Way: gossamer unresolved starlight haze + dark Great Rift lane
        // Aligned to world compass azimuth u in [0, 1) -> az = u * 2*PI (0=E, 0.25=S, 0.50=W, 0.75=N)
        // Plane arches from low SSW Sagittarius bulge (az ~ 1.85) through overhead ENE Cygnus (az ~ 0.35) to NNE Perseus (az ~ 5.15)
        fun galacticPlaneY(az: Float): Float {
            return BACKDROP_H * (0.46f + 0.22f * sin(az - 0.35f))
        }
        val steps = 84
        for (i in 0 until steps) {
            val u = i.toFloat() / steps.toFloat()
            val az = u * 2.0f * PI.toFloat()
            val x = u * BACKDROP_W
            val galacticY = galacticPlaneY(az)
            val bulge = (0.38f + 0.62f * (0.5f + 0.5f * cos(az - 1.92f))).coerceIn(0.28f, 1.0f)

            // Faint silver-blue unresolved starlight haze (Earth naked-eye scale, zero Hubble false-color)
            val haloR = 54f + 26f * bulge
            p.shader = RadialGradient(
                x, galacticY, haloR,
                intArrayOf(
                    Color.argb((20f * bulge).roundToInt().coerceIn(5, 22), 198, 210, 226),
                    Color.argb((9f * bulge).roundToInt().coerceIn(2, 11), 170, 184, 208),
                    0x00000000,
                ),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawCircle(x, galacticY, haloR, p)

            // Subtle neutral warm-silver unresolved galactic star-cloud band
            val coreR = 24f + 16f * bulge
            val coreOffY = sin(az * 3.0f) * 6f
            p.shader = RadialGradient(
                x, galacticY + coreOffY, coreR,
                intArrayOf(
                    Color.argb((24f * bulge).roundToInt().coerceIn(6, 26), 218, 216, 210),
                    Color.argb((10f * bulge).roundToInt().coerceIn(3, 12), 194, 200, 214),
                    0x00000000,
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawCircle(x, galacticY + coreOffY, coreR, p)

            // Gentle dark Great Rift interstellar dust lane splitting the faint starlight band
            val riftY = galacticY + sin(az * 2.2f + 0.5f) * 5.5f
            val riftR = 11f + 7f * bulge
            p.shader = RadialGradient(
                x, riftY, riftR,
                intArrayOf(Color.argb((52f * bulge).roundToInt().coerceIn(18, 56), 5, 9, 18), 0x00050912),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawCircle(x, riftY, riftR, p)
        }

        // 2) Subtle naked-eye Andromeda (M31) faint smudge (scaled back from Hubble portrait)
        p.shader = RadialGradient(
            BACKDROP_W * 0.80f, BACKDROP_H * 0.28f, 9f,
            intArrayOf(Color.argb(34, 224, 220, 212), Color.argb(12, 188, 198, 218), 0x00000000),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.save()
        c.rotate(-26f, BACKDROP_W * 0.80f, BACKDROP_H * 0.28f)
        c.drawOval(BACKDROP_W * 0.80f - 7f, BACKDROP_H * 0.28f - 3f, BACKDROP_W * 0.80f + 7f, BACKDROP_H * 0.28f + 3f, p)
        c.restore()
        p.shader = null

        // 3) Bake ~3,800 fine Earth-view Milky Way stars & field stars + 6 authentic open star clusters ONCE
        var rng = 0x3C6EF372FE94F82BL
        val spectralCols = intArrayOf(
            0xFFD8E6FF.toInt(), // B blue-white
            0xFFF0F5FF.toInt(), // A white
            0xFFFFFAF0.toInt(), // F soft white
            0xFFFFEED2.toInt(), // G warm cream
            0xFFFFD8B0.toInt(), // K soft amber
        )
        for (s in 0 until 3800) {
            rng = rng * 6364136223846793005L + 1442695040888963407L
            val r1 = (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)
            rng = rng * 6364136223846793005L + 1442695040888963407L
            val r2 = (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)
            rng = rng * 6364136223846793005L + 1442695040888963407L
            val r3 = (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)

            val sx = r1 * BACKDROP_W
            val az = r1 * 2.0f * PI.toFloat()
            val sy = if (s < 2600) {
                // Fine unresolved/barely-resolved stellar dust concentrated along the Galactic band
                val mwY = galacticPlaneY(az)
                val gauss = ((r2 + r3) - 1.0f) * (BACKDROP_H * 0.115f)
                (mwY + gauss).coerceIn(3f, BACKDROP_H - 4f)
            } else {
                // Quiet full-sky background stars
                (r2 * (BACKDROP_H - 8f) + 4f)
            }
            val magBright = r3 * r3
            val alpha = (28 + (magBright * 117f).roundToInt()).coerceIn(28, 145)
            val rgb = spectralCols[s % spectralCols.size] and 0x00FFFFFF
            p.color = (alpha shl 24) or rgb
            val rad = if (magBright > 0.84f) 0.95f else if (magBright > 0.42f) 0.66f else 0.42f
            c.drawCircle(sx, sy, rad, p)
        }

        // 4) Bake 6 recognizable naked-eye Earth open star clusters & dense star knots
        fun drawStarCluster(uCenter: Float, vCenter: Float, count: Int, spreadPx: Float, baseRgb: Int, maxA: Int) {
            val cxCl = uCenter * BACKDROP_W
            val cyCl = vCenter * BACKDROP_H
            // Delicate unresolved cluster glow
            p.shader = RadialGradient(
                cxCl, cyCl, spreadPx * 1.45f,
                intArrayOf((baseRgb and 0x00FFFFFF) or (14 shl 24), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            c.drawCircle(cxCl, cyCl, spreadPx * 1.45f, p)
            p.shader = null
            for (k in 0 until count) {
                rng = rng * 6364136223846793005L + 1442695040888963407L
                val a1 = (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f) * 2.0f * PI.toFloat()
                rng = rng * 6364136223846793005L + 1442695040888963407L
                val rr = (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)
                val dist = rr * rr * spreadPx
                val px = (cxCl + cos(a1) * dist).coerceIn(2f, BACKDROP_W - 3f)
                val py = (cyCl + sin(a1) * dist * 0.78f).coerceIn(2f, BACKDROP_H - 3f)
                val starA = (maxA * (0.45f + 0.55f * (1f - rr))).roundToInt().coerceIn(48, 220)
                p.color = (starA shl 24) or (baseRgb and 0x00FFFFFF)
                c.drawCircle(px, py, if (k < 4) 0.92f else 0.55f, p)
            }
        }
        drawStarCluster(0.60f, 0.34f, 14, 7.5f, 0xDCEAFF, 210)  // Pleiades (M45) blue-white micro-cluster
        drawStarCluster(0.82f, 0.42f, 24, 9.0f, 0xEBF2FF, 165)  // Perseus Double Cluster (NGC 869/884)
        drawStarCluster(0.84f, 0.43f, 18, 7.0f, 0xF5F0E6, 155)
        drawStarCluster(0.06f, 0.25f, 44, 18.0f, 0xE6ECF6, 142) // Cygnus Star Cloud (overhead ENE)
        drawStarCluster(0.29f, 0.66f, 48, 20.0f, 0xEFE6D8, 138) // Sagittarius Small Star Cloud (M24, low SSW)
        drawStarCluster(0.45f, 0.36f, 18, 10.0f, 0xF4F2EA, 148) // Beehive / Praesepe (M44)
        drawStarCluster(0.56f, 0.41f, 16, 11.0f, 0xFFF0D8, 160) // Hyades V-cluster

        cachedBackdrop = bmp
        return bmp
    }

    /**
     * Blits the compass-centered panoramic slice of the Earth-view Milky Way & star-cluster backdrop
     * in 1–2 GPU-accelerated `drawBitmap` calls aligned to `atan2(dz, dx)` (`0=E, PI/2=S, PI=W, 3PI/2=N`).
     */
    fun drawCompositeMilkyWayBackdrop(
        canvas: Canvas,
        w: Float,
        topY: Float,
        bottomY: Float,
        viewAzRad: Float,
        alpha01: Float,
        horizFocalPx: Float = -1.0f,
    ) {
        val alphaInt = (alpha01.coerceIn(0f, 1f) * 168f).roundToInt().coerceIn(0, 180)
        if (alphaInt < 5 || bottomY <= topY + 8f) return
        val bmp = getOrCreateMilkyWayBackdropBitmap()
        bmpPaint.alpha = alphaInt

        val twoPi = 2.0f * PI.toFloat()
        val normYaw = ((viewAzRad % twoPi) + twoPi) % twoPi
        val safeFocal = if (horizFocalPx > 64f) horizFocalPx else (w * 0.65f)
        val fovFrac = ((2.0f * atan2(w * 0.5f, safeFocal)) / twoPi).coerceIn(0.08f, 0.55f)
        val slicePx = (BACKDROP_W * fovFrac).roundToInt().coerceIn(64, BACKDROP_W - 2)
        val centerPx = ((normYaw / twoPi) * BACKDROP_W).roundToInt() % BACKDROP_W
        val startX = ((centerPx - slicePx / 2) % BACKDROP_W + BACKDROP_W) % BACKDROP_W
        // Rigidly lock vertical Milky Way band to true celestial horizon arc (no vertical stretching/sliding on pitch!)
        val skyArcH = (safeFocal * 1.48f).coerceAtLeast(bottomY - topY)
        val lockedTopY = bottomY - skyArcH

        canvas.save()
        canvas.clipRect(0f, topY, w, bottomY)
        if (startX + slicePx <= BACKDROP_W) {
            srcRectA.set(startX, 0, startX + slicePx, BACKDROP_H)
            dstRectA.set(0f, lockedTopY, w, bottomY)
            canvas.drawBitmap(bmp, srcRectA, dstRectA, bmpPaint)
        } else {
            val firstW = BACKDROP_W - startX
            val secondW = slicePx - firstW
            val splitScreenX = w * (firstW.toFloat() / slicePx.toFloat())
            srcRectA.set(startX, 0, BACKDROP_W, BACKDROP_H)
            dstRectA.set(0f, lockedTopY, splitScreenX, bottomY)
            canvas.drawBitmap(bmp, srcRectA, dstRectA, bmpPaint)

            srcRectB.set(0, 0, secondW, BACKDROP_H)
            dstRectB.set(splitScreenX, lockedTopY, w, bottomY)
            canvas.drawBitmap(bmp, srcRectB, dstRectB, bmpPaint)
        }
        canvas.restore()
    }

    /**
     * Stage 130 / Stage 140: Full 6-DOF compass-locked Milky Way backdrop for Flight Simulator.
     * Matches camera azimuth (`atan2(camFwdZ, camFwdX)`), pitch (`asin(camFwdY)`),
     * bank/roll (`atan2(camRightY, camUpY)`), and perspective focal length (`focalPx`) 1:1
     * with `SenviaGlCelestialSkyDomeRenderer` and `GroveStarCatalogEntry`.
     */
    fun drawCompositeMilkyWayBackdrop6Dof(
        canvas: Canvas,
        w: Float,
        h: Float,
        camFwdX: Float,
        camFwdY: Float,
        camFwdZ: Float,
        camRightY: Float,
        camUpY: Float,
        focalPx: Float,
        alpha01: Float,
    ) {
        val alphaInt = (alpha01.coerceIn(0f, 1f) * 168f).roundToInt().coerceIn(0, 180)
        if (alphaInt < 5 || w < 16f || h < 16f) return
        val bmp = getOrCreateMilkyWayBackdropBitmap()
        bmpPaint.alpha = alphaInt

        val twoPi = 2.0f * PI.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f
        val safeFocal = focalPx.coerceAtLeast(120f)
        val spanW = sqrt(w * w + h * h) * 1.18f
        val skyArcH = safeFocal * 1.52f

        val viewAzRad = atan2(camFwdZ, camFwdX)
        val normYaw = ((viewAzRad % twoPi) + twoPi) % twoPi
        val fovXRad = (2.0f * atan2(spanW * 0.5f, safeFocal)).coerceIn(0.65f, 2.85f)
        val fovFrac = (fovXRad / twoPi).coerceIn(0.10f, 0.52f)
        val slicePx = (BACKDROP_W * fovFrac).roundToInt().coerceIn(64, BACKDROP_W - 2)
        val centerPx = ((normYaw / twoPi) * BACKDROP_W).roundToInt() % BACKDROP_W
        val startX = ((centerPx - slicePx / 2) % BACKDROP_W + BACKDROP_W) % BACKDROP_W

        val camPitchRad = asin(camFwdY.coerceIn(-0.985f, 0.985f))
        val horizonLocalY = cy + (camPitchRad * safeFocal).coerceIn(-safeFocal * 1.65f, safeFocal * 1.65f)
        val topLocalY = horizonLocalY - skyArcH
        val botLocalY = horizonLocalY + 4f
        if (botLocalY < -spanW * 0.5f || topLocalY > h + spanW * 0.5f) return

        val camRollDeg = atan2(camRightY, camUpY) * (180.0f / PI.toFloat())
        val leftX = cx - spanW * 0.5f
        val rightX = cx + spanW * 0.5f

        canvas.save()
        canvas.rotate(camRollDeg, cx, cy)
        if (startX + slicePx <= BACKDROP_W) {
            srcRectA.set(startX, 0, startX + slicePx, BACKDROP_H)
            dstRectA.set(leftX, topLocalY, rightX, botLocalY)
            canvas.drawBitmap(bmp, srcRectA, dstRectA, bmpPaint)
        } else {
            val firstW = BACKDROP_W - startX
            val secondW = slicePx - firstW
            val splitX = leftX + spanW * (firstW.toFloat() / slicePx.toFloat())
            srcRectA.set(startX, 0, BACKDROP_W, BACKDROP_H)
            dstRectA.set(leftX, topLocalY, splitX, botLocalY)
            canvas.drawBitmap(bmp, srcRectA, dstRectA, bmpPaint)

            srcRectB.set(0, 0, secondW, BACKDROP_H)
            dstRectB.set(splitX, topLocalY, rightX, botLocalY)
            canvas.drawBitmap(bmp, srcRectB, dstRectB, bmpPaint)
        }
        canvas.restore()
    }

    /**
     * Stage 130: Projects visible Solar System planets (Venus, Jupiter, Mars, ringed Saturn)
     * directly through the 6-DOF 3D sky projector (`projectDir`) so planets stay strictly
     * inertial and world-locked across yaw, pitch, and 360-deg rolls with ZERO drift.
     */
    fun drawVisiblePlanetsProjected3D(
        canvas: Canvas,
        w: Float,
        h: Float,
        starVis01: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        cleanViewMode: Boolean,
        scratchOut: FloatArray,
        projectDir: (Float, Float, Float, FloatArray) -> Unit,
    ) {
        if (starVis01 <= 0.06f) return
        planetLabelPaint.textSize = 8.4f * d
        val alpha = (starVis01 * 255f).roundToInt().coerceIn(28, 255)
        for (pl in nakedEyePlanets) {
            val cosEl = cos(pl.elRad)
            val dx = cosEl * sin(pl.azRad)
            val dy = sin(pl.elRad)
            val dz = -cosEl * cos(pl.azRad)
            projectDir(dx, dy, dz, scratchOut)
            if (scratchOut[3] <= 0.05f) continue
            val px = scratchOut[0]
            val py = scratchOut[1]
            if (px < -32f || px > w + 32f || py < -32f || py > h + 32f) continue

            val rPx = pl.radiusDp * d
            fillPaint.shader = null
            fillPaint.color = (pl.colorArgb and 0x00FFFFFF) or (((alpha * 0.34f).roundToInt().coerceIn(12, 95)) shl 24)
            canvas.drawCircle(px, py, rPx * 2.5f, fillPaint)

            if (pl.hasRings) {
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = 1.15f * d
                linePaint.color = Color.argb((alpha * 0.82f).roundToInt(), 244, 224, 174)
                canvas.save()
                canvas.rotate(-22f, px, py)
                canvas.drawOval(px - rPx * 2.15f, py - rPx * 0.62f, px + rPx * 2.15f, py + rPx * 0.62f, linePaint)
                canvas.restore()
            }

            fillPaint.color = (pl.colorArgb and 0x00FFFFFF) or (alpha shl 24)
            canvas.drawCircle(px, py, rPx, fillPaint)
            fillPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawCircle(px, py, rPx * 0.48f, fillPaint)

            if (!cleanViewMode && starVis01 > 0.25f) {
                planetLabelPaint.color = Color.argb((alpha * 0.82f).roundToInt(), 255, 236, 188)
                canvas.drawText(pl.name, px + rPx + 4f * d, py + 3f * d, planetLabelPaint)
            }
        }
    }

    /**
     * Renders crisp foreground visible Solar System planets (Venus, Jupiter, Mars, ringed Saturn)
     * atop the composite Milky Way backdrop.
     */
    fun drawVisiblePlanetsOverlay(
        canvas: Canvas,
        w: Float,
        maxSkyY: Float,
        viewAzRad: Float,
        starVis01: Float,
        simTimeSec: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        cleanViewMode: Boolean,
        horizFocalPx: Float = -1.0f,
    ) {
        if (starVis01 <= 0.06f) return
        val effHorizFocalPx = if (horizFocalPx > 64f) horizFocalPx else (w * 0.56f)
        // Static compass-locked planetary positions (zero sky rotation drift)
        val drift = 0.0f
        planetLabelPaint.textSize = 8.4f * d
        for (pl in nakedEyePlanets) {
            var relAz = (pl.azRad + drift) - viewAzRad
            while (relAz > PI.toFloat()) relAz -= 2.0f * PI.toFloat()
            while (relAz < -PI.toFloat()) relAz += 2.0f * PI.toFloat()
            val cosPl = cos(relAz)
            if (cosPl <= 0.14f) continue
            val px = w * 0.5f + (sin(relAz) / cosPl.coerceAtLeast(0.20f)) * effHorizFocalPx
            val py = (maxSkyY - (pl.elRad / 1.24f) * (maxSkyY * 0.88f)).coerceIn(10f * d, maxSkyY - 8f * d)
            val alpha = (starVis01 * 255f).roundToInt().coerceIn(28, 255)
            val rPx = pl.radiusDp * d

            // Soft planetary atmospheric halo
            fillPaint.shader = null
            fillPaint.color = (pl.colorArgb and 0x00FFFFFF) or (((alpha * 0.34f).roundToInt().coerceIn(12, 95)) shl 24)
            canvas.drawCircle(px, py, rPx * 2.5f, fillPaint)

            if (pl.hasRings) {
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = 1.15f * d
                linePaint.color = Color.argb((alpha * 0.82f).roundToInt(), 244, 224, 174)
                canvas.save()
                canvas.rotate(-22f, px, py)
                canvas.drawOval(px - rPx * 2.15f, py - rPx * 0.62f, px + rPx * 2.15f, py + rPx * 0.62f, linePaint)
                canvas.restore()
            }

            fillPaint.color = (pl.colorArgb and 0x00FFFFFF) or (alpha shl 24)
            canvas.drawCircle(px, py, rPx, fillPaint)
            fillPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawCircle(px, py, rPx * 0.48f, fillPaint)

            if (!cleanViewMode && starVis01 > 0.25f) {
                planetLabelPaint.color = Color.argb((alpha * 0.82f).roundToInt(), 255, 236, 188)
                canvas.drawText(pl.name, px + rPx + 4f * d, py + 3f * d, planetLabelPaint)
            }
        }
    }
}

/**
 * Phase 4 Shared Hardware OpenGL ES 2.0 Textured Celestial Sky Dome Renderer.
 *
 * IMPORTANT: Instantiate one instance per `GLSurfaceView.Renderer` so each `EGLContext`
 * owns its own GLSL program & `GL_TEXTURE_2D` handle. Only the CPU `Bitmap` (power-of-two
 * `1024x512` from `SenviaCelestialBackdropCompositor`) is shared, and is NEVER recycled.
 */
class SenviaGlCelestialSkyDomeRenderer(
    private val latRings: Int = 14,
    private val lonSegs: Int = 28,
) {
    companion object {
        private const val SKY_VS = """
            uniform mat4 uVPMatrix;
            uniform vec3 uCenter;
            uniform float uRadius;
            attribute vec3 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                gl_Position = uVPMatrix * vec4(uCenter + aPos * uRadius, 1.0);
                vUv = aUv;
            }
        """
        private const val SKY_FS = """
            precision mediump float;
            uniform sampler2D uSkyTex;
            uniform float uAlpha;
            uniform float uYawOffset;
            varying vec2 vUv;
            void main() {
                vec2 uv = vec2(fract(vUv.x + uYawOffset), clamp(vUv.y, 0.002, 0.998));
                vec4 tex = texture2D(uSkyTex, uv);
                gl_FragColor = vec4(tex.rgb, tex.a * uAlpha);
            }
        """
        private const val FLOATS_PER_VERT = 5
    }

    private var programId: Int = 0
    private var textureId: Int = 0
    private var fullVertCount: Int = 0
    private var upperStartVert: Int = 0
    private var upperVertCount: Int = 0
    private var vertexBuffer: FloatBuffer? = null

    init {
        val totalVerts = latRings * lonSegs * 6
        val data = FloatArray(totalVerts * FLOATS_PER_VERT)
        var cursor = 0
        var uStart = -1
        fun emit(x: Float, y: Float, z: Float, u: Float, v: Float) {
            data[cursor++] = x; data[cursor++] = y; data[cursor++] = z
            data[cursor++] = u; data[cursor++] = v
        }
        val halfPi = (PI * 0.5).toFloat()
        val twoPi = (PI * 2.0).toFloat()
        for (r in 0 until latRings) {
            val v0 = r.toFloat() / latRings.toFloat()
            val v1 = (r + 1).toFloat() / latRings.toFloat()
            val el0 = -halfPi + v0 * PI.toFloat()
            val el1 = -halfPi + v1 * PI.toFloat()
            if (uStart < 0 && el1 > 0.0f) {
                uStart = cursor / FLOATS_PER_VERT
            }
            val cosE0 = cos(el0); val sinE0 = sin(el0)
            val cosE1 = cos(el1); val sinE1 = sin(el1)
            for (s in 0 until lonSegs) {
                val u0 = s.toFloat() / lonSegs.toFloat()
                val u1 = (s + 1).toFloat() / lonSegs.toFloat()
                val az0 = u0 * twoPi
                val az1 = u1 * twoPi
                val x00 = cosE0 * cos(az0); val z00 = cosE0 * sin(az0)
                val x10 = cosE0 * cos(az1); val z10 = cosE0 * sin(az1)
                val x11 = cosE1 * cos(az1); val z11 = cosE1 * sin(az1)
                val x01 = cosE1 * cos(az0); val z01 = cosE1 * sin(az0)
                val tv0 = 1.0f - v0
                val tv1 = 1.0f - v1
                emit(x00, sinE0, z00, u0, tv0)
                emit(x10, sinE0, z10, u1, tv0)
                emit(x11, sinE1, z11, u1, tv1)
                emit(x00, sinE0, z00, u0, tv0)
                emit(x11, sinE1, z11, u1, tv1)
                emit(x01, sinE1, z01, u0, tv1)
            }
        }
        fullVertCount = cursor / FLOATS_PER_VERT
        upperStartVert = if (uStart in 0 until fullVertCount) uStart else 0
        upperVertCount = fullVertCount - upperStartVert
        val fb = ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        fb.put(data)
        fb.position(0)
        vertexBuffer = fb
    }

    fun initGl() {
        programId = compileProgram(SKY_VS, SKY_FS)
        textureId = uploadBackdropTexture()
    }

    fun draw(
        vpMatrix: FloatArray,
        centerX: Float,
        centerY: Float,
        centerZ: Float,
        radiusM: Float,
        alpha01: Float,
        yawOffsetRad: Float = 0f,
        upperHemisphereOnly: Boolean = false,
    ) {
        val alpha = alpha01.coerceIn(0f, 1f)
        val vb = vertexBuffer ?: return
        if (programId == 0 || textureId == 0 || alpha <= 0.02f) return
        val start = if (upperHemisphereOnly) upperStartVert else 0
        val count = if (upperHemisphereOnly) upperVertCount else fullVertCount
        if (count <= 0) return

        GLES20.glUseProgram(programId)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)

        val uVp = GLES20.glGetUniformLocation(programId, "uVPMatrix")
        val uCenter = GLES20.glGetUniformLocation(programId, "uCenter")
        val uRadius = GLES20.glGetUniformLocation(programId, "uRadius")
        val uAlpha = GLES20.glGetUniformLocation(programId, "uAlpha")
        val uYaw = GLES20.glGetUniformLocation(programId, "uYawOffset")
        val uTex = GLES20.glGetUniformLocation(programId, "uSkyTex")

        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0)
        GLES20.glUniform3f(uCenter, centerX, centerY, centerZ)
        GLES20.glUniform1f(uRadius, radiusM)
        GLES20.glUniform1f(uAlpha, alpha)
        val yawU = ((yawOffsetRad / (2.0f * PI.toFloat())) % 1.0f + 1.0f) % 1.0f
        GLES20.glUniform1f(uYaw, yawU)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(uTex, 0)

        val aPos = GLES20.glGetAttribLocation(programId, "aPos")
        val aUv = GLES20.glGetAttribLocation(programId, "aUv")
        val stride = FLOATS_PER_VERT * 4

        vb.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, vb)
        vb.position(3)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, stride, vb)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, start, count)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDepthMask(true)
    }

    private fun uploadBackdropTexture(): Int {
        val bmp = runCatching { SenviaCelestialBackdropCompositor.getOrCreateMilkyWayBackdropBitmap() }.getOrNull()
            ?: return 0
        if (bmp.isRecycled) return 0
        val handles = IntArray(1)
        GLES20.glGenTextures(1, handles, 0)
        val id = handles[0]
        if (id == 0) return 0
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        // NOTE: Never recycle `bmp`; it is owned & cached across all EGL contexts by SenviaCelestialBackdropCompositor.
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        return id
    }

    private fun compileProgram(vsSrc: String, fsSrc: String): Int {
        fun compileShader(type: Int, src: String): Int {
            val sh = GLES20.glCreateShader(type)
            if (sh == 0) return 0
            GLES20.glShaderSource(sh, src)
            GLES20.glCompileShader(sh)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
            return if (ok[0] == 0) {
                GLES20.glDeleteShader(sh)
                0
            } else sh
        }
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
}

/**
 * Shared OpenGL ES 2.0 Software-Matched Cloud Dome Renderer.
 * Renders the EXACT same `DetailedCloudArtist.drawDetailedRelativeSkyCloudCell(...)` Gaussian-FBM
 * volumetric cumulus, cirrus, altostratus & virga cloud cells used in Software rendering onto an
 * equirectangular `512x256` upper-hemisphere GL sky-dome texture (updated smoothly at ~2.5 Hz).
 */
class SenviaGlSoftwareStyleCloudDomeRenderer(
    private val latRings: Int = 10,
    private val lonSegs: Int = 28,
) {
    companion object {
        private const val CLOUD_TEX_W = 512
        private const val CLOUD_TEX_H = 256
        private const val FLOATS_PER_VERT = 5
        private const val CLOUD_VS = """
            uniform mat4 uVPMatrix;
            uniform vec3 uCenter;
            uniform float uRadius;
            attribute vec3 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                gl_Position = uVPMatrix * vec4(uCenter + aPos * uRadius, 1.0);
                vUv = aUv;
            }
        """
        private const val CLOUD_FS = """
            precision mediump float;
            uniform sampler2D uCloudTex;
            uniform float uAlpha;
            varying vec2 vUv;
            void main() {
                vec4 tex = texture2D(uCloudTex, vec2(fract(vUv.x), clamp(vUv.y, 0.004, 0.996)));
                gl_FragColor = vec4(tex.rgb, tex.a * uAlpha);
            }
        """
    }

    private var programId: Int = 0
    private var textureId: Int = 0
    private var vertCount: Int = 0
    private var vertexBuffer: FloatBuffer? = null
    private var cloudBitmap: Bitmap? = null
    private var cloudCanvas: Canvas? = null
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var lastUpdateSimSec: Float = -999f
    private var lastWeatherHash: Int = 0

    init {
        val totalVerts = latRings * lonSegs * 6
        val data = FloatArray(totalVerts * FLOATS_PER_VERT)
        var cursor = 0
        fun emit(x: Float, y: Float, z: Float, u: Float, v: Float) {
            data[cursor++] = x; data[cursor++] = y; data[cursor++] = z
            data[cursor++] = u; data[cursor++] = v
        }
        val halfPi = (PI * 0.5).toFloat()
        val twoPi = (PI * 2.0).toFloat()
        // Upper hemisphere dome from el=0.04 rad (just above horizon) to zenith (pi/2)
        val elMin = 0.04f
        val elSpan = halfPi - elMin
        for (r in 0 until latRings) {
            val f0 = r.toFloat() / latRings.toFloat()
            val f1 = (r + 1).toFloat() / latRings.toFloat()
            val el0 = elMin + f0 * elSpan
            val el1 = elMin + f1 * elSpan
            val cosE0 = cos(el0); val sinE0 = sin(el0)
            val cosE1 = cos(el1); val sinE1 = sin(el1)
            // v=1 at horizon, v=0 at zenith (matching Bitmap top=zenith, bottom=horizon)
            val tv0 = 1.0f - f0
            val tv1 = 1.0f - f1
            for (s in 0 until lonSegs) {
                val u0 = s.toFloat() / lonSegs.toFloat()
                val u1 = (s + 1).toFloat() / lonSegs.toFloat()
                val az0 = u0 * twoPi
                val az1 = u1 * twoPi
                val x00 = cosE0 * cos(az0); val z00 = cosE0 * sin(az0)
                val x10 = cosE0 * cos(az1); val z10 = cosE0 * sin(az1)
                val x11 = cosE1 * cos(az1); val z11 = cosE1 * sin(az1)
                val x01 = cosE1 * cos(az0); val z01 = cosE1 * sin(az0)
                emit(x00, sinE0, z00, u0, tv0)
                emit(x10, sinE0, z10, u1, tv0)
                emit(x11, sinE1, z11, u1, tv1)
                emit(x00, sinE0, z00, u0, tv0)
                emit(x11, sinE1, z11, u1, tv1)
                emit(x01, sinE1, z01, u0, tv1)
            }
        }
        vertCount = cursor / FLOATS_PER_VERT
        val fb = ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        fb.put(data)
        fb.position(0)
        vertexBuffer = fb
    }

    fun initGl() {
        programId = compileProgram(CLOUD_VS, CLOUD_FS)
        val bmp = cloudBitmap ?: Bitmap.createBitmap(CLOUD_TEX_W, CLOUD_TEX_H, Bitmap.Config.ARGB_8888).also {
            cloudBitmap = it
            cloudCanvas = Canvas(it)
        }
        val handles = IntArray(1)
        GLES20.glGenTextures(1, handles, 0)
        val id = handles[0]
        if (id != 0) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            textureId = id
        }
        lastUpdateSimSec = -999f
    }

    fun updateAndDraw(
        vpMatrix: FloatArray,
        centerX: Float,
        centerY: Float,
        centerZ: Float,
        radiusM: Float,
        sky: RelativeSpaceSkyCloudSystem,
        solar: SolarTraversalTracker,
        simTimeSec: Float,
    ) {
        val vb = vertexBuffer ?: return
        if (programId == 0 || textureId == 0) return
        val overcast01 = sky.effectivePrecipitationOvercast01()
        if (!sky.cloudPresence && sky.cloudCoverageFraction < 0.06f && overcast01 < 0.06f) return

        val weatherHash = (sky.weatherMode.ordinal * 31 + sky.snowfallIntensity.ordinal) * 31 +
            (sky.cloudCoverageFraction * 20f).roundToInt() * 17 +
            (solar.solarElevationDeg * 2f).roundToInt()
        if (abs(simTimeSec - lastUpdateSimSec) >= 0.40f || weatherHash != lastWeatherHash) {
            lastUpdateSimSec = simTimeSec
            lastWeatherHash = weatherHash
            redrawSoftwareCloudsToTexture(sky, solar, simTimeSec, overcast01)
        }

        GLES20.glUseProgram(programId)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)

        val uVp = GLES20.glGetUniformLocation(programId, "uVPMatrix")
        val uCenter = GLES20.glGetUniformLocation(programId, "uCenter")
        val uRadius = GLES20.glGetUniformLocation(programId, "uRadius")
        val uAlpha = GLES20.glGetUniformLocation(programId, "uAlpha")
        val uTex = GLES20.glGetUniformLocation(programId, "uCloudTex")

        GLES20.glUniformMatrix4fv(uVp, 1, false, vpMatrix, 0)
        GLES20.glUniform3f(uCenter, centerX, centerY, centerZ)
        GLES20.glUniform1f(uRadius, radiusM)
        GLES20.glUniform1f(uAlpha, 0.96f)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(uTex, 0)

        val aPos = GLES20.glGetAttribLocation(programId, "aPos")
        val aUv = GLES20.glGetAttribLocation(programId, "aUv")
        val stride = FLOATS_PER_VERT * 4

        vb.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, vb)
        vb.position(3)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, stride, vb)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDepthMask(true)
    }

    private fun redrawSoftwareCloudsToTexture(
        sky: RelativeSpaceSkyCloudSystem,
        solar: SolarTraversalTracker,
        simTimeSec: Float,
        overcast01: Float,
    ) {
        val bmp = cloudBitmap ?: return
        val canvas = cloudCanvas ?: return
        bmp.eraseColor(Color.TRANSPARENT)

        val w = CLOUD_TEX_W.toFloat()
        val h = CLOUD_TEX_H.toFloat()
        val twoPi = (2.0 * PI).toFloat()
        val daylight01 = if (solar.sunAboveHorizon) {
            (0.24f + 0.76f * sin(solar.solarElevationRad).coerceIn(0f, 1f)).coerceIn(0.20f, 1.0f)
        } else {
            (0.22f * (1.0f - ((-solar.solarElevationDeg) / 14.0f).coerceIn(0f, 1f))).coerceIn(0.06f, 0.22f)
        }
        val twilight01 = (1.0f - (abs(solar.solarElevationDeg - 2.0f) / 11.0f).coerceIn(0f, 1f))
        val isSnow = sky.isWinterSnowActive()
        val baseGray = when {
            isSnow && overcast01 > 0.35f -> (214f - 28f * overcast01).roundToInt().coerceIn(155, 224)
            overcast01 > 0.35f -> (178f - 66f * overcast01).roundToInt().coerceIn(88, 198)
            else -> (234f - 32f * sky.cloudCoverageFraction).roundToInt().coerceIn(186, 242)
        }

        // Optional continuous soft overcast stratus veil across upper sky when raining or snowing
        if (overcast01 > 0.32f) {
            val veilAlpha = (overcast01 * 145f).roundToInt().coerceIn(24, 152)
            val grayTone = (baseGray * (0.45f + 0.55f * daylight01)).roundToInt().coerceIn(28, 226)
            fillPaint.shader = null
            fillPaint.color = Color.argb(veilAlpha, grayTone, (grayTone * 1.02f).toInt().coerceAtMost(235), (grayTone * 1.06f).toInt().coerceAtMost(242))
            canvas.drawRect(0f, 0f, w, h * 0.88f, fillPaint)
        }

        val sunAz = atan2(solar.sunDirZ, solar.sunDirX)
        val sunU = ((sunAz / twoPi) % 1.0f + 1.0f) % 1.0f
        val sunScreenX = sunU * w

        for (idx in sky.cloudCells.indices) {
            val cell = sky.cloudCells[idx]
            val azWrapped = ((cell[0] % twoPi) + twoPi) % twoPi
            val u = azWrapped / twoPi
            val cType = cell[4].toInt()
            val elev01 = cell[1].coerceIn(0.14f, 0.78f)
            val optDens = max(max(cell[3], 0.34f * sky.cloudCoverageFraction), overcast01 * 0.78f).coerceIn(0.26f, 0.96f)
            val rhoC = if (cell.size > 7) cell[7] else 0.0009f
            val shearDrag = if (cell.size > 9) cell[9] else 0.14f
            val dragMass01 = if (cell.size > 10) cell[10] else 0.25f

            val cy = ((1.0f - (0.20f + elev01 * 0.68f)) * h).coerceIn(22f, h - 26f)
            val cw = (34f + 38f * max(sky.cloudCoverageFraction, overcast01)) * cell[2].coerceIn(0.65f, 1.35f) * (1.0f + 0.32f * overcast01)
            val ch = (16f + 20f * optDens) * (1.0f + 0.22f * overcast01)
            val cxBase = u * w

            // Draw wrapped copies near u=0/1 edges so the 360-degree equirectangular seam is completely invisible
            for (wrapShift in floatArrayOf(0f, -w, w)) {
                val cx = cxBase + wrapShift
                if (cx + cw * 2.2f < 0f || cx - cw * 2.2f > w) continue
                DetailedCloudArtist.drawDetailedRelativeSkyCloudCell(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    cw = cw,
                    ch = ch,
                    cType = cType,
                    optDens = optDens,
                    baseGray = baseGray,
                    sunScreenX = sunScreenX,
                    sunAboveHorizon = solar.sunAboveHorizon,
                    isPrecipitating = sky.isPrecipitating,
                    cellSeed = idx,
                    d = 0.65f,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                    liquidWaterDensityKgM3 = rhoC,
                    daylight01 = daylight01,
                    twilight01 = twilight01,
                    windShearDrag = shearDrag,
                    draggedFogMass01 = dragMass01,
                    simTimeSec = simTimeSec,
                )
            }
        }

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bmp)
    }

    private fun compileProgram(vsSrc: String, fsSrc: String): Int {
        fun compileShader(type: Int, src: String): Int {
            val sh = GLES20.glCreateShader(type)
            if (sh == 0) return 0
            GLES20.glShaderSource(sh, src)
            GLES20.glCompileShader(sh)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
            return if (ok[0] == 0) {
                GLES20.glDeleteShader(sh)
                0
            } else sh
        }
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
}


