package com.senvia.workspace.grove

import kotlin.math.roundToInt

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.senvia.workspace.ui.SenviaUiChrome
import android.graphics.Path
import android.graphics.RectF
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Continuous botanical phenology state evaluated from the real calendar day-of-year (1..366)
 * or a manual seasonal preview. Drives dormant winter buds, spring bud swelling & unfurling leaves,
 * full summer canopy, progressive chlorophyll->carotenoid->anthocyanin autumn hues, leaf shedding,
 * and deep winter hibernation.
 */
data class GrovePhenologyState(
    val dayOfYear: Int,
    val season: GroveSeason,
    val budSwelling01: Float,
    val leafExpansion01: Float,
    val autumnHueProgress01: Float,
    val leafDropRateMult: Float,
    val winterHibernation01: Float,
    val calendarDateLabel: String,
)

/**
 * Astronomical Northern-Hemisphere Calendar Phenology Engine:
 *  - Winter Dormancy:    Dec 21 (day 355) .. Mar 19 (day 78)  [hibernation, bare hardwoods, dormant buds]
 *  - Spring Budbreak:    Mar 20 (day 79)  .. Jun 20 (day 171) [swelling buds -> young lime leaves -> full canopy]
 *  - Summer Canopy:      Jun 21 (day 172) .. Sep 21 (day 264) [peak chlorophyll & dense shade]
 *  - Autumn Abscission:  Sep 22 (day 265) .. Dec 20 (day 354) [green -> gold -> amber -> crimson -> russet -> shed]
 */
object GroveCalendarPhenology {
    private val MONTH_NAMES = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val MONTH_DAYS = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

    fun currentRealDayOfYear(): Int {
        return try {
            Calendar.getInstance().get(Calendar.DAY_OF_YEAR).coerceIn(1, 366)
        } catch (_: Throwable) {
            358
        }
    }

    fun currentRealSeason(): GroveSeason = seasonForDayOfYear(currentRealDayOfYear())

    fun seasonForDayOfYear(dayOfYear: Int): GroveSeason {
        val d = ((dayOfYear - 1) % 365 + 365) % 365 + 1
        return when {
            d >= 355 || d < 79 -> GroveSeason.WINTER_DORMANCY
            d in 79..171 -> GroveSeason.SPRING_BUDBREAK
            d in 172..264 -> GroveSeason.SUMMER_CANOPY
            else -> GroveSeason.AUTUMN_ABSCISSION
        }
    }

    fun canonicalDayForSeason(season: GroveSeason): Int = when (season) {
        GroveSeason.SPRING_BUDBREAK -> 102   // Apr 12: active budbreak & tender unfurling leaves
        GroveSeason.SUMMER_CANOPY -> 196     // Jul 15: lush peak summer canopy
        GroveSeason.AUTUMN_ABSCISSION -> 295 // Oct 22: peak golden-crimson autumn & heavy leaf fall
        GroveSeason.WINTER_DORMANCY -> 358   // Dec 24: deep winter dormancy & dormant buds
    }

    fun formatDayOfYear(dayOfYear: Int): String {
        var rem = ((dayOfYear - 1) % 365 + 365) % 365 + 1
        for (m in MONTH_DAYS.indices) {
            if (rem <= MONTH_DAYS[m]) {
                return "${MONTH_NAMES[m]} $rem"
            }
            rem -= MONTH_DAYS[m]
        }
        return "Dec 31"
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun evaluate(dayOfYear: Int): GrovePhenologyState {
        val d = ((dayOfYear - 1) % 365 + 365) % 365 + 1
        val df = d.toFloat()
        val season = seasonForDayOfYear(d)

        // 1) Bud swelling: small dormant buds present all winter (0.24), swelling briskly Feb 20 (day 51) -> Apr 15 (day 105),
        //    then opening into leaves and receding to 0 by May 25 (day 145).
        val budSwelling = when {
            d < 50 || d >= 340 -> 0.24f
            d in 50..104 -> 0.24f + 0.76f * smoothstep(50f, 104f, df)
            d in 105..145 -> 1.0f - smoothstep(105f, 145f, df)
            d in 310..339 -> 0.24f * smoothstep(310f, 339f, df)
            else -> 0f
        }

        // 2) Deciduous leaf expansion & canopy retention (0.0 in deep winter -> 1.0 in summer -> 0.0 after shedding)
        val springFlush = smoothstep(76f, 138f, df)
        val autumnShed = 1.0f - smoothstep(282f, 344f, df)
        val leafExpansion = (springFlush * autumnShed).coerceIn(0f, 1f)

        // 3) Autumn chlorophyll breakdown -> gold -> amber -> crimson -> russet (days 256..336)
        val autumnHue = if (d in 256..354) smoothstep(256f, 326f, df) else 0f

        // 4) Leaf abscission drop rate multiplier (peaks in mid-to-late October)
        val dropMult = when {
            d in 268..338 -> {
                val peak = exp(-((df - 300f) / 22f).let { it * it }.toDouble()).toFloat()
                (0.45f + 2.35f * peak)
            }
            d in 79..171 -> 0.12f
            d in 172..267 -> 0.08f
            else -> 0.03f
        }

        // 5) Winter hibernation depth (1.0 in Dec-Feb, 0.0 in May-Oct)
        val winterHib = (1.0f - leafExpansion).coerceIn(0f, 1f) *
            (if (d >= 325 || d <= 90) 1.0f else smoothstep(295f, 335f, df))

        return GrovePhenologyState(
            dayOfYear = d,
            season = season,
            budSwelling01 = budSwelling.coerceIn(0f, 1f),
            leafExpansion01 = leafExpansion.coerceIn(0f, 1f),
            autumnHueProgress01 = autumnHue.coerceIn(0f, 1f),
            leafDropRateMult = dropMult,
            winterHibernation01 = winterHib.coerceIn(0f, 1f),
            calendarDateLabel = formatDayOfYear(d),
        )
    }

    private fun lerpArgb(c0: Int, c1: Int, tIn: Float): Int {
        val t = tIn.coerceIn(0f, 1f)
        val a = (Color.alpha(c0) + (Color.alpha(c1) - Color.alpha(c0)) * t).roundToInt().coerceIn(0, 255)
        val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * t).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    /**
     * Computes realistic continuous foliage ARGB across all 365 days of the year:
     *  - Early Spring: bright chartreuse-lime unfurling shoots
     *  - Summer: deep species chlorophyll green
     *  - Autumn: sunlit-tip-first continuous transition green -> gold -> species autumn amber/crimson -> russet
     *  - Evergreens: subtle winter cold-deepening & spring bright new-candle flush
     */
    fun foliageColorFor(
        summerArgb: Int,
        autumnArgb: Int,
        isDeciduous: Boolean,
        phenology: GrovePhenologyState,
        speciesSeed: Int = 0,
        solarExposure01: Float = 0.5f,
    ): Int {
        if (!isDeciduous) {
            // Evergreen conifers: vibrant tender spring candle tips; deeper spruce-blue-green in winter
            if (phenology.season == GroveSeason.SPRING_BUDBREAK && phenology.budSwelling01 > 0.15f) {
                val springCandle = 0xFF66BB52.toInt()
                return lerpArgb(summerArgb, springCandle, phenology.budSwelling01 * 0.28f * (0.4f + 0.6f * solarExposure01))
            }
            if (phenology.season == GroveSeason.WINTER_DORMANCY) {
                return lerpArgb(summerArgb, 0xFF214232.toInt(), 0.22f * phenology.winterHibernation01)
            }
            return summerArgb
        }
        // Deciduous species:
        val seedJitter = (((speciesSeed * 37) and 0xFF) / 255f - 0.5f) * 0.18f
        if (phenology.autumnHueProgress01 > 0.01f) {
            // Sunlit upper tips turn autumn colors earlier than shaded interior shoots
            val prog = (phenology.autumnHueProgress01 + seedJitter + (solarExposure01 - 0.5f) * 0.20f).coerceIn(0f, 1f)
            val goldMid = 0xFFE3B938.toInt()
            val russetLate = 0xFF8C4624.toInt()
            return when {
                prog < 0.38f -> lerpArgb(summerArgb, goldMid, prog / 0.38f)
                prog < 0.78f -> lerpArgb(goldMid, autumnArgb, (prog - 0.38f) / 0.40f)
                else -> lerpArgb(autumnArgb, russetLate, (prog - 0.78f) / 0.22f)
            }
        }
        if (phenology.season == GroveSeason.SPRING_BUDBREAK && phenology.leafExpansion01 < 0.78f) {
            val youngShoot = 0xFF8CD448.toInt()
            val freshMix = (1.0f - (phenology.leafExpansion01 / 0.78f)).coerceIn(0f, 1f)
            return lerpArgb(summerArgb, youngShoot, freshMix * 0.55f)
        }
        return summerArgb
    }

    /** Bud scale color: dark chestnut-amber dormant winter buds -> warm swelling chartreuse-rose spring buds. */
    fun budColorFor(phenology: GrovePhenologyState, isDeciduous: Boolean): Int {
        if (!isDeciduous) return lerpArgb(0xFF7B5B3A.toInt(), 0xFF88D158.toInt(), phenology.budSwelling01)
        val dormantBud = 0xFF5D3A29.toInt()
        val swellingBud = 0xFF9CD452.toInt()
        return lerpArgb(dormantBud, swellingBud, ((phenology.budSwelling01 - 0.24f) / 0.76f).coerceIn(0f, 1f))
    }
}

/**
 * Four-season phenological cycle at Bellingham latitude (48.75 deg N), governing solar culmination altitude,
 * deciduous leaf flush vs. abscission, winter dormancy bare-crown architecture, and branch moisture/rime load.
 */
enum class GroveSeason(
    val label: String,
    val shortCode: String,
    val peakSolarElevationDeg: Float,
    val deciduousLeafRetention: Float,
    val branchSeasonLoadFactor: Float,
    val leafAbscissionRatePerSec: Float,
    val roseBloomFactor: Float,
) {
    SPRING_BUDBREAK("Spring Budbreak", "SPR", 46.5f, 0.72f, 0.14f, 0.15f, 0.88f),
    SUMMER_CANOPY("Summer Canopy", "SUM", 64.7f, 1.00f, 0.08f, 0.06f, 1.00f),
    AUTUMN_ABSCISSION("Autumn Abscission", "AUT", 39.2f, 0.64f, 0.20f, 1.85f, 0.46f),
    WINTER_DORMANCY("Winter Dormancy", "WIN", 17.8f, 0.03f, 0.52f, 0.04f, 0.08f);

    fun nextSeason(): GroveSeason {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Structural branching architecture distinguishing monopodial whorled conifers (Pine)
 * from conical spires (Douglas-Fir), swooping J-boughs (Redcedar), and sympodial decurrent broadleaves.
 */
enum class TreeArchitectureType(val label: String) {
    MONOPODIAL_WHORLED("Monopodial Nodal Whorls"),
    CONICAL_EXCURRENT("Excurrent Conical Spire"),
    FLUTED_CONICAL_SWOOP("Fluted Swooping Boughs"),
    DECURRENT_SYMPODIAL("Decurrent Sympodial Dome"),
    MULTI_STEM_ARCHING("Multi-Stem Arching Clump"),
    UPRIGHT_OVAL_SYMPODIAL("Upright Sympodial Crown"),
}

/**
 * Species-defined leaf & needle morphology governing stomatal conductance, interception mass,
 * leaf count per unit area, and rendered botanical silhouette.
 */
enum class SpeciesLeafMorphology(
    val label: String,
    val leavesPerSquareMeterArea: Int,
    val specificLeafMassKgPerM2: Float,
    val rainInterceptionCapacityKgPerM2: Float,
    val trueBladeLengthM: Float,
    val petioleLengthM: Float,
) {
    PALMATE_FIVE_LOBE("5-Lobed Palmate (Bigleaf Maple)", 28, 0.085f, 0.24f, 0.20f, 0.08f),
    CIRCULAR_NINE_LOBE("9-Lobed Circular Palmate (Vine Maple)", 64, 0.068f, 0.20f, 0.095f, 0.04f),
    SERRATED_ELLIPTIC("Serrated Elliptical (Red Alder)", 92, 0.074f, 0.19f, 0.11f, 0.025f),
    FLATTENED_SCALE_SPRAYS("Flattened Scale Sprays (Redcedar)", 220, 0.195f, 0.36f, 0.14f, 0.015f),
    SPIRAL_SINGLE_NEEDLES("Spiral Single Needles (Douglas-Fir)", 340, 0.210f, 0.38f, 0.032f, 0.004f),
    BUNDLED_NEEDLE_FASCICLES("Bundled 3-Needle Fascicles (Pine)", 185, 0.235f, 0.42f, 0.16f, 0.014f),
}

enum class GroveWeatherMode(val label: String) {
    AUTO_HYDROLOGICAL("Sky: Auto Cloud/Dew"),
    RAIN_SHOWER("Sky: Rain Shower"),
    HEAVY_SQUALL("Sky: Heavy Rain Squall"),
    TEMPEST_GALE("Sky: Tempest Storm Gale"),
    CLEAR_DAWN_DEW("Sky: Clear Morning Dew");

    fun nextMode(): GroveWeatherMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

enum class GroveSnowfallIntensity(
    val label: String,
    val rateCmPerHr: Float,
    val flakeDensityScale: Float,
    val targetDepthM: Float,
) {
    NONE("Snow: None / Auto", 0.0f, 0.0f, 0.0f),
    LIGHT_FLURRIES("Snow: Light Flurries", 1.4f, 0.38f, 0.07f),
    MODERATE_SNOW("Snow: Steady Snowfall", 4.8f, 0.78f, 0.24f),
    HEAVY_SNOWFALL("Snow: Heavy Snowfall", 10.5f, 1.25f, 0.52f),
    BLIZZARD_STORM("Snow: Solid Blizzard Storm", 20.0f, 1.95f, 0.88f);

    fun nextIntensity(): GroveSnowfallIntensity {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * 1. SolarTraversalTracker:
 * Computes the sun's physical East -> South Meridian -> West sky traversal at 48.75 deg N
 * for the active GroveSeason, and accumulates directional solar exposure per crown sector
 * so tree branches & leaf phyllotaxis lean asymmetrically toward cumulative seasonal light!
 */
class SolarTraversalTracker {
    val chronometer = GroveRealWorldSolarChronometer()

    var solarAzimuthRad: Float = 1.35f
        private set
    var solarElevationRad: Float = 0.62f
        private set
    var solarAzimuthDeg: Float = 165.0f
        private set
    var solarElevationDeg: Float = 35.5f
        private set

    // Unit vector pointing FROM Grove origin TOWARD the Sun in world space (+X=East, +Y=Up, +Z=South, -Z=North)
    var sunDirX: Float = 0.22f
        private set
    var sunDirY: Float = 0.58f
        private set
    var sunDirZ: Float = 0.78f
        private set

    var sunAboveHorizon: Boolean = true
        private set
    var clearSkyBeamWPerM2: Float = 540f
        private set

    fun updateFromDiurnalAndSeason(diurnalPhase: Float, season: GroveSeason) {
        chronometer.evaluateForDiurnalAndSeason(diurnalPhase, season)
        sunAboveHorizon = chronometer.sunAboveHorizon
        solarElevationDeg = chronometer.elevationDeg
        solarElevationRad = chronometer.elevationRad
        solarAzimuthDeg = chronometer.compassAzimuthDeg
        // Map compass azimuth (90=East -> 0, 180=South -> +PI/2, 270=West -> +PI) for crown-sector compatibility
        solarAzimuthRad = ((solarAzimuthDeg - 90.0f) * PI.toFloat()) / 180.0f
        sunDirX = chronometer.sunWorldDirX
        sunDirY = chronometer.sunWorldDirY
        sunDirZ = chronometer.sunWorldDirZ
        clearSkyBeamWPerM2 = chronometer.clearSkyHorizontalWPerM2
    }
}

/**
 * Physical fallen deadwood branch resting on the forest floor after self-pruning or storm/snow overload.
 * Slowly decays (decayProgress 0 -> 1), softening bark, enriching soilNutrientsN, and nucleating mushrooms!
 */
data class FallenDeadwoodBranch(
    val id: Int,
    val sourceTreeIndex: Int,
    val speciesId: String,
    val x0: Float,
    val y0: Float,
    val z0: Float,
    val x1: Float,
    val y1: Float,
    val z1: Float,
    val initialRadiusM: Float,
    var woodMassKg: Float,
    var decayProgress: Float = 0.06f,
    var moistureContent: Float = 0.48f,
    var colonizedByFungi: Boolean = false,
)

/**
 * Wild Nootka Rose (Rosa nutkaensis) bush with physical petal energy balance and conserved dew drop microphysics:
 * Dew condenses on the rose petal ONLY when radiative night/dawn sky cooling drops T_petal < T_dew(T_air, RH),
 * drawing water vapor directly from GroveFieldRegistry.specificHumidity while releasing conserved latent heat +L_v * dm!
 */
data class WildRoseBush(
    val id: Int,
    val x: Float,
    val z: Float,
    val caneHeightM: Float,
    val blossomCount: Int,
    var petalTempC: Float = 14.8f,
    var localAirTempC: Float = 16.5f,
    var localDewPointC: Float = 15.2f,
    var dewDropMassMg: Float = 4.2f,
    var dewDropRadiusMm: Float = 1.26f,
    var rollOffPulseSec: Float = 0f,
    var cumulativeRollOffDrops: Int = 0,
)

/**
 * Caespitose clumping bunchgrass tussock (Roemer's Fescue, Festuca idahoensis) in sunlit clearing & ridge microhabitats.
 */
data class BunchgrassTussock(
    val id: Int,
    val x: Float,
    val z: Float,
    val culmCount: Int,
    var bladeHeightM: Float,
    var greenness: Float = 0.78f,
    var swayX: Float = 0f,
    var swayZ: Float = 0f,
)

/**
 * Mycelial mushroom colony (Pacific Golden Chanterelle / Mycena) nucleating around decaying deadwood & damp leaf litter,
 * spreading radially outward as hyphal rings decompose lignocellulose into plant-available topsoil humus!
 */
data class MycelialMushroomColony(
    val id: Int,
    val speciesLabel: String,
    val centerX: Float,
    val centerZ: Float,
    var colonyRadiusM: Float,
    var fruitingCapCount: Int,
    var maturity: Float = 0.45f,
    val capArgb: Int,
)

/**
 * Spatial 3D raindrop advected by horizontal CFD wind + size-dependent terminal fall velocity.
 */
data class SpatialRaindrop(
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float,
    var vy: Float,
    var vz: Float,
    var dropDiameterMm: Float,
    var splashTimerSec: Float = 0f,
    var splashX: Float = 0f,
    var splashY: Float = 0f,
    var splashZ: Float = 0f,
)

/**
 * 2. RelativeSpaceSkyCloudSystem:
 * Models the far sky cloud layer in inferred relative space: because clouds sit kilometers above the 12 m Grove domain,
 * we represent them compactly by presence, sky coverage fraction, drift phase, and column liquid/ice water content
 * (cloudWaterContentKgM2) fed by upward Grove evapotranspiration — modulating solar light, blanketing night sky
 * radiative cooling, and precipitating 3D wind-slanted raindrops when cloud water exceeds coalescence threshold!
 */
class RelativeSpaceSkyCloudSystem {
    var weatherMode: GroveWeatherMode = GroveWeatherMode.AUTO_HYDROLOGICAL
    var snowfallIntensity: GroveSnowfallIntensity = GroveSnowfallIntensity.NONE
    var snowAccumulationMeters: Float = 0.0f
        private set
    var worldCloudDriftX: Float = 0.0f
        private set
    var worldCloudDriftZ: Float = 0.0f
        private set
    var synopticFrontAzimuthRad: Float = 0.65f
        private set
    var cloudPresence: Boolean = true
        private set
    var cloudCoverageFraction: Float = 0.34f
        private set
    var cloudWaterContentKgM2: Float = 0.28f
        private set
    var cloudIceFraction: Float = 0.0f
        private set
    var cloudOpticalTransmission: Float = 0.84f
        private set
    var cloudDriftPhase: Float = 0.0f
        private set
    var isPrecipitating: Boolean = false
        private set
    var rainfallRateMmPerHr: Float = 0.0f
        private set
    var cumulativeRainfallMm: Float = 0.0f
        private set

    fun snowDepth01(): Float = (snowAccumulationMeters / 0.65f).coerceIn(0.0f, 1.0f)

    fun seedSnowAccumulationForPreset(intensity: GroveSnowfallIntensity) {
        if (!SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()) {
            snowfallIntensity = GroveSnowfallIntensity.NONE
            snowAccumulationMeters = 0.0f
            SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01 = 0.0f
            return
        }
        snowfallIntensity = intensity
        snowAccumulationMeters = when (intensity) {
            GroveSnowfallIntensity.NONE -> (snowAccumulationMeters * 0.35f).coerceIn(0f, 0.25f)
            GroveSnowfallIntensity.LIGHT_FLURRIES -> max(snowAccumulationMeters, 0.035f)
            GroveSnowfallIntensity.MODERATE_SNOW -> max(snowAccumulationMeters, 0.14f)
            GroveSnowfallIntensity.HEAVY_SNOWFALL -> max(snowAccumulationMeters, 0.32f)
            GroveSnowfallIntensity.BLIZZARD_STORM -> max(snowAccumulationMeters, 0.56f)
        }
        SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01 = snowDepth01()
    }
    // Flight-Sim-Coupled Navier-Stokes Cloud Condensed Liquid-Water Density (kg/m^3) & Atmospheric Density Differential (delta_rho = rho_parcel - rho_atm)
    var localCloudDensityKgM3: Float = 0.00085f
        private set
    var localCloudAtmDensityDiffKgM3: Float = -0.0042f
        private set
    var baroclinicBuoyancyUpdraftMps: Float = 0.18f
        private set

    // 12 multi-altitude Navier-Stokes fog-cloud parcels:
    //   [0]=relAzimuth, [1]=relElevation, [2]=coverageWeight, [3]=opticalDensity01, [4]=cloudTypeIdx,
    //   [5]=worldX, [6]=worldZ, [7]=liquidWaterDensityKgM3, [8]=atmDensityDiffKgM3, [9]=windShearDragAz, [10]=draggedFogMass01
    val cloudCells = Array(12) { idx ->
        val cType = when (idx % 4) {
            0 -> 0f // High Wispy Cirrus Mist Veil
            1 -> 2f // Convective Cumulus Fog Bank
            2 -> 1f // Mid-Level Stratified Mist Sheet
            else -> 3f // Deep Baroclinic Congestus Fog Bank
        }
        val baseDens = when (cType.toInt()) {
            0 -> 0.20f
            1 -> 0.34f
            2 -> 0.64f
            else -> 0.84f
        }
        val initLwc = (0.00035f + baseDens * 0.0018f)
        floatArrayOf(
            idx * 0.5236f + 0.22f,
            if (cType <= 1f) (0.48f + 0.14f * (idx % 3)) else (0.16f + 0.11f * (idx % 4)),
            0.62f + 0.12f * (idx % 4),
            baseDens,
            cType,
            (idx - 6) * 28.0f,
            ((idx * 47) % 130) - 65.0f,
            initLwc,
            -0.0035f,
            0.0f,
            0.18f,
        )
    }
    val raindrops = ArrayList<SpatialRaindrop>(88)
    private val windBuf = FloatArray(3)
    private var rngState: Long = 0x51C0FFEE2026L

    private fun nextRand01(): Float {
        rngState = rngState * 6364136223846793005L + 1442695040888963407L
        return (((rngState ushr 40).toInt() and 0xFFFF).toFloat() / 65535.0f)
    }

    fun isWinterSnowActive(): Boolean =
        SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow() &&
            (snowfallIntensity != GroveSnowfallIntensity.NONE ||
                SenviaNoaaBiomeAndWorldManager.activeSeason == GroveSeason.WINTER_DORMANCY ||
                cloudIceFraction > 0.35f)

    fun effectivePrecipitationOvercast01(): Float {
        val storm = GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0f, 1f)
        val snowNow = isWinterSnowActive()
        val snowPrecipNow = snowNow && (isPrecipitating || snowfallIntensity != GroveSnowfallIntensity.NONE)
        val precipBoost = when {
            weatherMode == GroveWeatherMode.TEMPEST_GALE -> 0.96f
            weatherMode == GroveWeatherMode.HEAVY_SQUALL -> 0.82f
            weatherMode == GroveWeatherMode.RAIN_SHOWER -> 0.62f
            snowfallIntensity == GroveSnowfallIntensity.BLIZZARD_STORM -> 0.95f
            snowfallIntensity == GroveSnowfallIntensity.HEAVY_SNOWFALL -> 0.84f
            snowfallIntensity == GroveSnowfallIntensity.MODERATE_SNOW -> 0.72f
            snowfallIntensity == GroveSnowfallIntensity.LIGHT_FLURRIES -> 0.48f
            isPrecipitating && snowNow -> 0.78f
            isPrecipitating -> (0.64f + 0.18f * ((cloudWaterContentKgM2 - 0.30f).coerceIn(0f, 1f))).coerceIn(0.64f, 0.88f)
            snowPrecipNow -> (0.45f + 0.30f * cloudCoverageFraction).coerceIn(0.45f, 0.78f)
            else -> ((cloudCoverageFraction - 0.55f) / 0.45f).coerceIn(0f, 0.55f)
        }
        return max(precipBoost, max(storm * 0.88f, if (isPrecipitating) 0.58f else 0f)).coerceIn(0f, 1f)
    }

    /**
     * Unified Sanctuary Grove global ambient light exposure factor across Software 3D+ & OpenGL ES 2.0:
     *   - Clear sunny / Auto / Morning Dew daytime: `~0.92..1.00` (never darkens progressively on weather cycling!)
     *   - Daytime Light Rain Shower / Light-Moderate Snow: `~0.80..0.90` (crisp natural daylight)
     *   - Daytime Heavy Rain Squall / Blizzard: `~0.62..0.72` (moody overcast)
     *   - Daytime Tempest Storm Gale: `~0.42..0.52` (dramatic storm darkness + bright lightning strike flashes!)
     *   - After Dark / Night: `~0.16..0.22` (plus bright storm lightning illumination!)
     */
    fun evaluateAmbientExposureScale(solar: SolarTraversalTracker): Float {
        val sunUp = if (solar.sunAboveHorizon) sin(solar.solarElevationRad).coerceIn(0.0f, 1.0f) else 0.0f
        val nightDepth01 = ((-solar.solarElevationDeg) / 9.0f).coerceIn(0.0f, 1.0f)
        val dayAmbient = (0.58f + 0.42f * sunUp) * (1.0f - 0.70f * nightDepth01)
        val storm01 = GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0.0f, 1.0f)
        val lightningBoost = GroveStormWindAndRainEngine.lightningFlash01.coerceIn(0.0f, 1.0f) * 0.58f
        val weatherDim01 = when {
            weatherMode == GroveWeatherMode.TEMPEST_GALE -> (0.46f + 0.14f * storm01).coerceIn(0.42f, 0.58f)
            weatherMode == GroveWeatherMode.HEAVY_SQUALL -> (0.24f + 0.10f * storm01).coerceIn(0.22f, 0.34f)
            snowfallIntensity == GroveSnowfallIntensity.BLIZZARD_STORM -> 0.34f
            snowfallIntensity == GroveSnowfallIntensity.HEAVY_SNOWFALL -> 0.18f
            weatherMode == GroveWeatherMode.RAIN_SHOWER -> 0.12f
            snowfallIntensity == GroveSnowfallIntensity.MODERATE_SNOW ||
                snowfallIntensity == GroveSnowfallIntensity.LIGHT_FLURRIES -> 0.08f
            else -> 0.0f
        }
        return (dayAmbient * (1.0f - weatherDim01) + lightningBoost).coerceIn(0.14f, 1.0f)
    }

    /**
     * Direct solar beam contribution (attenuated by nightfall and thick rain/storm cloud cover).
     */
    fun evaluateDirectSolarBeamScale(solar: SolarTraversalTracker): Float {
        if (!solar.sunAboveHorizon) return 0.0f
        val sunUp = sin(solar.solarElevationRad).coerceIn(0.0f, 1.0f)
        val overcast01 = effectivePrecipitationOvercast01()
        return (sunUp * (1.0f - 0.88f * overcast01) * cloudOpticalTransmission.coerceIn(0.25f, 1.0f)).coerceIn(0.0f, 1.0f)
    }

    fun applyExternalCloudCoverage(value: Float) {
        cloudCoverageFraction = value.coerceIn(0.0f, 1.0f)
        cloudPresence = cloudCoverageFraction > 0.08f
        cloudOpticalTransmission =
            exp(-0.82f * cloudWaterContentKgM2 * cloudCoverageFraction)
                .coerceIn(0.24f, 0.98f)
    }

    fun resetSky(season: GroveSeason) {
        cloudDriftPhase = 0.25f
        when (weatherMode) {
            GroveWeatherMode.RAIN_SHOWER -> {
                cloudWaterContentKgM2 = 0.64f
                cloudCoverageFraction = 0.82f
            }
            GroveWeatherMode.HEAVY_SQUALL -> {
                cloudWaterContentKgM2 = 0.86f
                cloudCoverageFraction = 0.93f
            }
            GroveWeatherMode.TEMPEST_GALE -> {
                cloudWaterContentKgM2 = 1.12f
                cloudCoverageFraction = 0.98f
            }
            GroveWeatherMode.CLEAR_DAWN_DEW -> {
                cloudWaterContentKgM2 = 0.11f
                cloudCoverageFraction = 0.14f
            }
            GroveWeatherMode.AUTO_HYDROLOGICAL -> {
                cloudWaterContentKgM2 = if (season == GroveSeason.AUTUMN_ABSCISSION || season == GroveSeason.WINTER_DORMANCY) 0.36f else 0.28f
                cloudCoverageFraction = (cloudWaterContentKgM2 * 1.18f).coerceIn(0.24f, 0.88f)
            }
        }
        cloudPresence = cloudCoverageFraction >= 0.08f
        cloudIceFraction = if (season == GroveSeason.WINTER_DORMANCY &&
            SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()
        ) 0.42f else 0.04f
        cloudOpticalTransmission = exp(-0.78f * cloudWaterContentKgM2 * cloudCoverageFraction).coerceIn(0.24f, 0.98f)
        raindrops.clear()
    }

    fun step(
        registry: GroveFieldRegistry,
        solver: AirThermoSolver,
        trees: List<TreeEntity>,
        season: GroveSeason,
        dt: Float,
    ) {
        val wx = registry.worldExtentX()
        val wy = registry.worldExtentY()
        val wz = registry.worldExtentZ()

        // 1) Inferred relative-space cloud moisture budget fed by Grove upward humidity flux
        val meanTopQ = sampleUpperCanopySpecificHumidity(registry)
        val evapUpdraftFeed = max(0f, meanTopQ - 0.0062f) * 2.8f * dt
        when (weatherMode) {
            GroveWeatherMode.RAIN_SHOWER -> {
                cloudWaterContentKgM2 = (cloudWaterContentKgM2 + 0.08f * dt).coerceIn(0.54f, 0.86f)
            }
            GroveWeatherMode.HEAVY_SQUALL -> {
                cloudWaterContentKgM2 = (cloudWaterContentKgM2 + 0.14f * dt).coerceIn(0.80f, 1.04f)
            }
            GroveWeatherMode.TEMPEST_GALE -> {
                cloudWaterContentKgM2 = (cloudWaterContentKgM2 + 0.22f * dt).coerceIn(1.02f, 1.32f)
            }
            GroveWeatherMode.CLEAR_DAWN_DEW -> {
                cloudWaterContentKgM2 = (cloudWaterContentKgM2 * (1f - 0.25f * dt)).coerceIn(0.09f, 0.16f)
            }
            GroveWeatherMode.AUTO_HYDROLOGICAL -> {
                val seasonalMoistInflow = if (season == GroveSeason.AUTUMN_ABSCISSION || season == GroveSeason.WINTER_DORMANCY) 0.0055f * dt else 0.0022f * dt
                cloudWaterContentKgM2 = (cloudWaterContentKgM2 + evapUpdraftFeed + seasonalMoistInflow).coerceIn(0.22f, 0.92f)
            }
        }

        // Autoconversion / coalescence threshold: clouds precipitate when column LWC >= 0.44 kg/m^2 (hysteresis down to 0.30)
        val canSnow = SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()
        if (!canSnow && snowfallIntensity != GroveSnowfallIntensity.NONE) {
            snowfallIntensity = GroveSnowfallIntensity.NONE
            snowAccumulationMeters = 0.0f
        }
        val seasonalSpringRain = (season == GroveSeason.SPRING_BUDBREAK && cloudWaterContentKgM2 >= 0.36f)
        isPrecipitating = when {
            canSnow && snowfallIntensity != GroveSnowfallIntensity.NONE -> true
            weatherMode == GroveWeatherMode.RAIN_SHOWER ||
                weatherMode == GroveWeatherMode.HEAVY_SQUALL ||
                weatherMode == GroveWeatherMode.TEMPEST_GALE -> true
            weatherMode == GroveWeatherMode.CLEAR_DAWN_DEW -> false
            else -> if (isPrecipitating) {
                cloudWaterContentKgM2 >= 0.30f
            } else {
                cloudWaterContentKgM2 >= 0.44f || seasonalSpringRain
            }
        }

        // Dynamic snowfall accumulation & warm-weather / spring thaw integration (0m in desert & tropical jungle)
        if (!canSnow) {
            snowAccumulationMeters = 0.0f
        } else {
            val activeSnowRateCmHr = when {
                snowfallIntensity != GroveSnowfallIntensity.NONE -> snowfallIntensity.rateCmPerHr
                season == GroveSeason.WINTER_DORMANCY && isPrecipitating -> when (weatherMode) {
                    GroveWeatherMode.TEMPEST_GALE -> 16.0f
                    GroveWeatherMode.HEAVY_SQUALL -> 8.5f
                    GroveWeatherMode.RAIN_SHOWER -> 3.6f
                    else -> 2.4f
                }
                else -> 0.0f
            }
            if (activeSnowRateCmHr > 0.05f) {
                val targetCap = if (snowfallIntensity != GroveSnowfallIntensity.NONE) snowfallIntensity.targetDepthM else 0.55f
                val accumRateMps = (activeSnowRateCmHr * 0.0024f)
                if (snowAccumulationMeters < targetCap) {
                    snowAccumulationMeters = (snowAccumulationMeters + accumRateMps * dt).coerceAtMost(targetCap)
                } else {
                    snowAccumulationMeters += (targetCap - snowAccumulationMeters) * min(1f, 0.12f * dt)
                }
            } else if (season == GroveSeason.WINTER_DORMANCY) {
                // Slow cold-winter sublimation / settling toward light base cover
                snowAccumulationMeters = (snowAccumulationMeters - 0.002f * dt).coerceAtLeast(0.08f)
            } else {
                // Spring thaw / warm-season melt into runoff
                val meltRate = if (season == GroveSeason.SPRING_BUDBREAK) 0.018f else 0.045f
                snowAccumulationMeters = (snowAccumulationMeters - meltRate * dt).coerceAtLeast(0.0f)
            }
        }
        SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01 = snowDepth01()

        val rawCoverage = (0.14f + 1.02f * cloudWaterContentKgM2).coerceIn(0.12f, 0.95f)
        val precipFloor = when {
            weatherMode == GroveWeatherMode.TEMPEST_GALE -> 0.98f
            snowfallIntensity == GroveSnowfallIntensity.BLIZZARD_STORM -> 0.96f
            weatherMode == GroveWeatherMode.HEAVY_SQUALL || snowfallIntensity == GroveSnowfallIntensity.HEAVY_SNOWFALL -> 0.90f
            weatherMode == GroveWeatherMode.RAIN_SHOWER || snowfallIntensity == GroveSnowfallIntensity.MODERATE_SNOW -> 0.78f
            snowfallIntensity == GroveSnowfallIntensity.LIGHT_FLURRIES -> 0.52f
            isPrecipitating -> 0.76f
            canSnow && season == GroveSeason.WINTER_DORMANCY -> 0.62f
            weatherMode == GroveWeatherMode.CLEAR_DAWN_DEW -> 0.12f
            else -> 0.24f
        }
        val targetCoverage = max(rawCoverage, precipFloor).coerceIn(0.12f, 0.98f)
        // Smooth synoptic accumulation & dissipation ("reverse meteorology played forward"):
        // clouds roll in faster during gales/storms and dissipate gradually when clearing!
        val stormRoll = GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0f, 1f)
        val cloudRate = if (targetCoverage > cloudCoverageFraction) {
            0.16f + 0.42f * stormRoll
        } else {
            0.11f + 0.14f * stormRoll
        }
        cloudCoverageFraction += (targetCoverage - cloudCoverageFraction) * min(1.0f, cloudRate * dt)
        cloudCoverageFraction = cloudCoverageFraction.coerceIn(0.12f, 0.98f)
        cloudPresence = cloudCoverageFraction >= 0.08f
        cloudIceFraction = if (canSnow && (snowfallIntensity != GroveSnowfallIntensity.NONE || season == GroveSeason.WINTER_DORMANCY || solver.avgTemperature < 2.5f)) 0.62f else 0.04f
        val rawTrans = exp(-0.82f * cloudWaterContentKgM2 * cloudCoverageFraction).coerceIn(0.18f, 0.98f)
        cloudOpticalTransmission = if (isPrecipitating) min(rawTrans, 0.36f) else rawTrans

        // Coupled 3D Navier-Stokes Cloud Density Differential & Wind-Shear Entrainment (same physical equations as Flight Sim!):
        //   rho_atm = P / (R_d * T_v,atm),  delta_rho = rho_parcel - rho_atm,  a_buoy = -g * (delta_rho / rho_atm)
        val topIdx = registry.idx3D(registry.sizeX / 2, registry.sizeY - 2, registry.sizeZ / 2)
        val midIdx = registry.idx3D(registry.sizeX / 2, (registry.sizeY / 2).coerceAtLeast(1), registry.sizeZ / 2)
        val upperWindU = registry.uAir[topIdx]
        val upperWindW = registry.wAir[topIdx]
        val windShearMag = hypotCompat(upperWindU - registry.uAir[midIdx], upperWindW - registry.wAir[midIdx])
        val pAtmPa = registry.pressure[topIdx].takeIf { it > 40_000f } ?: 101_325f
        val tAtmK = (registry.tempAirC[topIdx] + 273.15f).coerceIn(242f, 320f)
        val qvAtm = meanTopQ.coerceIn(0.001f, 0.032f)
        val tvAtmK = tAtmK * (1.0f + 0.608f * qvAtm)
        val rhoAtmKgM3 = (pAtmPa / (287.058f * tvAtmK)).coerceIn(0.65f, 3.10f)

        // World-anchored cloud deck translation driven strictly by physical wind (completely independent of camera motion!)
        val windSpeedScale = 0.22f + 1.65f * stormRoll
        worldCloudDriftX = (worldCloudDriftX + (GroveStormWindAndRainEngine.baseWindU * 0.26f * windSpeedScale) * dt) % 120.0f
        worldCloudDriftZ = (worldCloudDriftZ + (GroveStormWindAndRainEngine.baseWindW * 0.26f * windSpeedScale) * dt) % 120.0f
        synopticFrontAzimuthRad = atan2(GroveStormWindAndRainEngine.baseWindW, GroveStormWindAndRainEngine.baseWindU)

        cloudDriftPhase = (cloudDriftPhase + (0.008f + abs(upperWindU) * 0.012f * windSpeedScale) * dt) % (2.0f * PI.toFloat())
        var meanRhoC = 0f
        var meanDeltaRho = 0f
        for (cIdx in cloudCells.indices) {
            val cell = cloudCells[cIdx]
            val cType = cell[4].toInt()
            val speedScale = if (cType <= 1) 1.15f else 0.78f
            val typeBaseDens = when (cType) {
                0 -> 0.16f + 0.14f * cloudCoverageFraction
                1 -> 0.28f + 0.22f * cloudCoverageFraction
                2 -> 0.50f + 0.30f * cloudCoverageFraction
                else -> 0.68f + 0.24f * cloudCoverageFraction
            }
            val optDens = (typeBaseDens * (0.88f + 0.12f * sin(cloudDriftPhase + cIdx * 0.7f))).coerceIn(0.08f, 0.96f)
            cell[3] = optDens

            // Condensed cloud liquid-water density rho_c (kg/m^3) & latent-heat virtual-temperature parcel density differential delta_rho
            val rhoC = ((0.00022f + 0.0024f * cloudWaterContentKgM2) * (0.45f + 0.75f * optDens)).coerceIn(0.00012f, 0.0034f)
            val latentWarmingK = (1.65f * evapUpdraftFeed / max(0.01f, dt)).coerceIn(0.0f, 1.4f) + 0.42f * optDens
            val tvParcelK = (tAtmK + latentWarmingK) * (1.0f + 0.608f * (qvAtm * 1.18f) - (rhoC / rhoAtmKgM3))
            val rhoParcelKgM3 = (pAtmPa / (287.058f * tvParcelK)) + rhoC
            val deltaRho = (rhoParcelKgM3 - rhoAtmKgM3).coerceIn(-0.045f, 0.025f)
            val baroclinicAccel = -9.80665f * (deltaRho / rhoAtmKgM3)

            cell[7] = rhoC
            cell[8] = deltaRho
            // Vertical baroclinic buoyancy gently lifts buoyant convective fog domes and settles cool rain-heavy bases
            val targetElev = if (cType <= 1) (0.46f + 0.14f * (cIdx % 3)) else (0.14f + 0.10f * (cIdx % 4))
            cell[1] = (cell[1] + (baroclinicAccel * 0.018f + (targetElev - cell[1]) * 0.35f) * dt).coerceIn(0.08f, 0.68f)

            // Calm world-anchored sky drift accelerating cleanly when storm/gale fronts roll in
            val windSign = if (upperWindU >= -0.05f) 1.0f else -1.0f
            val azVel = windSign * (0.0024f + stormRoll * 0.014f + abs(upperWindU) * 0.003f) * speedScale
            cell[0] = ((cell[0] + azVel * dt) % (2.0f * PI.toFloat()) + 2.0f * PI.toFloat()) % (2.0f * PI.toFloat())
            val targetShearDrag = windSign * (0.08f + 0.24f * (windShearMag + abs(upperWindU) * 0.35f)).coerceIn(0.06f, 0.58f)
            cell[9] += (targetShearDrag - cell[9]) * min(1.0f, 1.8f * dt)
            cell[10] = (0.16f + 0.55f * (windShearMag * 0.35f + optDens * 0.45f)).coerceIn(0.12f, 0.88f)

            var cxW = cell[5] + (GroveStormWindAndRainEngine.baseWindU * 0.45f + 0.35f) * speedScale * dt
            var czW = cell[6] + (GroveStormWindAndRainEngine.baseWindW * 0.45f + 0.12f) * speedScale * dt
            if (cxW > 140.0f) cxW -= 280.0f else if (cxW < -140.0f) cxW += 280.0f
            if (czW > 110.0f) czW -= 220.0f else if (czW < -110.0f) czW += 220.0f
            cell[5] = cxW
            cell[6] = czW
            meanRhoC += rhoC
            meanDeltaRho += deltaRho
        }
        val invN = 1.0f / cloudCells.size.toFloat()
        localCloudDensityKgM3 = meanRhoC * invN
        localCloudAtmDensityDiffKgM3 = meanDeltaRho * invN
        baroclinicBuoyancyUpdraftMps = (-9.80665f * (localCloudAtmDensityDiffKgM3 / rhoAtmKgM3) * 1.25f).coerceIn(-0.85f, 2.40f)

        // 2) Spatial 3D Raindrop nucleation, wind-slanted fall, crown interception & soil/pond water recharge
        if (isPrecipitating) {
            val excess = (cloudWaterContentKgM2 - 0.26f).coerceAtLeast(0.06f)
            val stormMult = when (weatherMode) {
                GroveWeatherMode.TEMPEST_GALE -> 2.35f
                GroveWeatherMode.HEAVY_SQUALL -> 1.65f
                else -> 1.0f
            }
            rainfallRateMmPerHr = (excess * 16.5f * stormMult).coerceIn(0.8f, 44.0f)
            cumulativeRainfallMm += (rainfallRateMmPerHr / 3600.0f) * dt
            if (weatherMode == GroveWeatherMode.AUTO_HYDROLOGICAL) {
                cloudWaterContentKgM2 = (cloudWaterContentKgM2 - 0.016f * excess * dt).coerceAtLeast(0.18f)
            }
            val targetDrops = (28 + (excess * 108f * stormMult).toInt()).coerceIn(24, 136)
            while (raindrops.size < targetDrops) {
                val diam = 1.1f + nextRand01() * 1.9f
                // Gunn-Kinzer terminal velocity approximation scaled to 12 m viewport
                val vTerm = -(3.8f + 1.35f * diam)
                raindrops.add(
                    SpatialRaindrop(
                        x = 0.45f + nextRand01() * (wx - 0.9f),
                        y = wy * (0.68f + 0.30f * nextRand01()),
                        z = 0.45f + nextRand01() * (wz - 0.9f),
                        vx = upperWindU * 1.15f,
                        vy = vTerm,
                        vz = 0.15f,
                        dropDiameterMm = diam,
                    )
                )
            }
        } else {
            rainfallRateMmPerHr = 0f
        }

        var idx = raindrops.size - 1
        while (idx >= 0) {
            val rd = raindrops[idx]
            if (rd.splashTimerSec > 0f) {
                rd.splashTimerSec -= dt
                if (rd.splashTimerSec <= 0f) {
                    if (isPrecipitating) {
                        respawnRaindropAtCloudBase(rd, wx, wy, wz)
                    } else {
                        raindrops.removeAt(idx)
                    }
                }
                idx -= 1
                continue
            }

            solver.sampleVelocityWorld(rd.x, rd.y.coerceIn(0.3f, wy - 0.3f), rd.z, windBuf)
            rd.vx = 0.75f * rd.vx + 0.25f * (windBuf[0] * 1.45f)
            rd.vz = 0.75f * rd.vz + 0.25f * (windBuf[2] * 1.45f)
            rd.x += rd.vx * dt
            rd.y += rd.vy * dt
            rd.z += rd.vz * dt

            // Wrap horizontally inside domain so wind-slanted rain fills the whole Grove evenly
            if (rd.x < 0.35f) rd.x += (wx - 0.70f) else if (rd.x > wx - 0.35f) rd.x -= (wx - 0.70f)
            if (rd.z < 0.35f) rd.z += (wz - 0.70f) else if (rd.z > wz - 0.35f) rd.z -= (wz - 0.70f)

            val gx = (rd.x / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gy = (rd.y / registry.cellSizeY).toInt().coerceIn(0, registry.sizeY - 1)
            val gz = (rd.z / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)

            // Check porous tree canopy interception (adds wet mass to nearest tree crown, increasing branch sag!)
            val ladHere = registry.leafAreaDensity[registry.idx3D(gx, gy, gz)]
            if (ladHere > 0.45f && nextRand01() < (0.16f * ladHere * dt * 18f).coerceAtMost(0.32f)) {
                depositInterceptionOnNearestTree(trees, rd.x, rd.z, addWetKg = 0.035f)
                rd.splashX = rd.x
                rd.splashY = rd.y
                rd.splashZ = rd.z
                rd.splashTimerSec = 0.14f
                idx -= 1
                continue
            }

            // Check 3D Building Roof Rain Interception, Roof-Slope Runoff & Eave Drip Routing!
            // 1) Stone Grove Library pitched slate roof (center ~ 24% X, 76% Z; halfW = 3.36m, halfD = 2.64m)
            val libCx = wx * 0.22f
            val libCz = wz * 0.76f
            val libGroundY = registry.terrainHeightAt(libCx, libCz)
            val libEaveY = libGroundY + 3.27f
            val libRidgeY = libGroundY + 4.57f
            val dxLib = rd.x - libCx
            val dzLib = rd.z - libCz
            if (abs(dxLib) <= 3.36f && abs(dzLib) <= 2.64f) {
                val roofYHere = libRidgeY - (libRidgeY - libEaveY) * (abs(dxLib) / 3.36f)
                if (rd.y <= roofYHere + 0.04f && rd.y >= libEaveY - 0.25f) {
                    // Raindrop impacts pitched roof -> splashes on slate & runs down slope toward left/right eave drip line!
                    rd.splashX = rd.x
                    rd.splashY = roofYHere + 0.02f
                    rd.splashZ = rd.z
                    rd.splashTimerSec = 0.22f
                    val eaveSign = if (dxLib >= 0f) 1f else -1f
                    val dripX = (libCx + eaveSign * 3.44f).coerceIn(0.4f, wx - 0.4f)
                    val eaveGx = (dripX / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
                    val eaveGz = (rd.z / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)
                    val sEave = registry.idxSoil(eaveGx, 0, eaveGz)
                    registry.soilMoistureW[sEave] = (registry.soilMoistureW[sEave] + 0.0042f).coerceAtMost(0.99f)
                    // Turn drop into an eave-runoff drip falling from the eave edge to ground!
                    rd.x = dripX
                    rd.y = libEaveY - 0.06f
                    rd.vx = eaveSign * 0.22f
                    rd.vy = -2.4f
                    idx -= 1
                    continue
                }
            }
            // 2) Sanctuary Pavilion Vaulted Shingled Dome (center ~ 50% X, 50% Z; annulus r in [0.92m, 3.20m])
            val pavCx = wx * 0.50f
            val pavCz = wz * 0.50f
            val pavR = kotlin.math.hypot(rd.x - pavCx, rd.z - pavCz)
            if (pavR in 0.92f..3.22f) {
                val pavGroundY = registry.terrainHeightAt(pavCx, pavCz)
                val domeT = ((3.22f - pavR) / 2.30f).coerceIn(0f, 1f)
                val domeY = pavGroundY + 2.68f + 0.94f * domeT
                if (rd.y <= domeY + 0.04f && rd.y >= pavGroundY + 2.50f) {
                    rd.splashX = rd.x
                    rd.splashY = domeY + 0.02f
                    rd.splashZ = rd.z
                    rd.splashTimerSec = 0.20f
                    val outAng = atan2(rd.z - pavCz, rd.x - pavCx)
                    val dripX = (pavCx + cos(outAng) * 3.28f).coerceIn(0.4f, wx - 0.4f)
                    val dripZ = (pavCz + sin(outAng) * 3.28f).coerceIn(0.4f, wz - 0.4f)
                    val eGx = (dripX / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
                    val eGz = (dripZ / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)
                    registry.soilMoistureW[registry.idxSoil(eGx, 0, eGz)] =
                        (registry.soilMoistureW[registry.idxSoil(eGx, 0, eGz)] + 0.0038f).coerceAtMost(0.99f)
                    rd.x = dripX
                    rd.z = dripZ
                    rd.y = pavGroundY + 2.62f
                    rd.vy = -2.3f
                    idx -= 1
                    continue
                }
            }

            val terrainY = registry.terrainHeightAt(rd.x, rd.z)
            val waterD = registry.waterDepthAt(rd.x, rd.z)
            val surfY = terrainY + waterD
            if (rd.y <= surfY + 0.03f) {
                rd.splashX = rd.x
                rd.splashY = surfY + 0.02f
                rd.splashZ = rd.z
                rd.splashTimerSec = if (waterD > 0.02f) 0.26f else 0.16f

                // Recharge topsoil moisture W on upland clearing/slopes; confine standing `waterDepthM` strictly to the Pond Basin!
                val i2 = registry.idx2D(gx, gz)
                if (registry.isInsidePondBasin(gx, gz) && waterD > 0.005f) {
                    val maxBasinDepth = (0.73f - registry.terrainElevationM[i2]).coerceIn(0.0f, 0.58f)
                    registry.waterDepthM[i2] = (registry.waterDepthM[i2] + 0.000045f).coerceAtMost(maxBasinDepth)
                } else {
                    registry.waterDepthM[i2] = 0f
                    val s0 = registry.idxSoil(gx, 0, gz)
                    registry.soilMoistureW[s0] = (registry.soilMoistureW[s0] + 0.0014f).coerceAtMost(0.96f)
                }
            }
            idx -= 1
        }
    }

    private fun respawnRaindropAtCloudBase(rd: SpatialRaindrop, wx: Float, wy: Float, wz: Float) {
        val diam = 1.1f + nextRand01() * 1.9f
        rd.x = 0.45f + nextRand01() * (wx - 0.9f)
        rd.y = wy * (0.84f + 0.14f * nextRand01())
        rd.z = 0.45f + nextRand01() * (wz - 0.9f)
        rd.vy = -(3.8f + 1.35f * diam)
        rd.dropDiameterMm = diam
        rd.splashTimerSec = 0f
    }

    private fun depositInterceptionOnNearestTree(trees: List<TreeEntity>, rx: Float, rz: Float, addWetKg: Float) {
        var best: TreeEntity? = null
        var bestD2 = 4.5f
        for (t in trees) {
            val dx = t.baseX - rx
            val dz = t.baseZ - rz
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) {
                bestD2 = d2
                best = t
            }
        }
        if (best != null) {
            best.interceptedCanopyWaterKg = (best.interceptedCanopyWaterKg + addWetKg).coerceAtMost(14.0f * best.maturityScale)
        }
    }

    /**
     * Evaluates Beer-Lambert solar transmittance `T_cloud in [0.28, 1.0]` at ground coordinate `(wx, wy, wz)`
     * by tracing along the incoming 3D sunlight vector `+(sunDirX, sunDirY, sunDirZ)` up to each cloud deck:
     *   - Shadow position shifts relative to sunlight direction (`X_ray = wx + (sunDirX / sunDirY) * H_cloud`).
     *   - Shadow darkness is strictly governed by each cloud's optical density `rho_c = cell[3]`
     *     (faint translucent shadow under wispy clouds, rich dark shadow under dense cumulus clouds!).
     */
    fun sampleCloudShadowTransmittanceAtWorld(
        wx: Float,
        wy: Float,
        wz: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
    ): Float {
        if (!cloudPresence || sunDirY <= 0.05f) return 1.0f
        val safeSinEl = sunDirY.coerceAtLeast(0.18f)
        var opticalDepthTau = 0.0f
        for (idx in cloudCells.indices) {
            val cell = cloudCells[idx]
            val cType = cell[4].toInt()
            val density = cell[3]
            val cloudAltM = if (cType <= 1) 74.0f else 44.0f
            val dy = (cloudAltM - wy).coerceAtLeast(6.0f)
            val rayHitX = wx + (sunDirX / safeSinEl) * dy
            val rayHitZ = wz + (sunDirZ / safeSinEl) * dy
            var dx = (rayHitX - cell[5]) % 280.0f
            if (dx > 140.0f) dx -= 280.0f else if (dx < -140.0f) dx += 280.0f
            var dz = (rayHitZ - cell[6]) % 220.0f
            if (dz > 110.0f) dz -= 220.0f else if (dz < -110.0f) dz += 220.0f
            val rx = if (cType <= 1) 42.0f * cell[2] else 28.0f * cell[2]
            val rz = if (cType <= 1) 16.0f * cell[2] else 22.0f * cell[2]
            val normSq = (dx * dx) / (rx * rx) + (dz * dz) / (rz * rz)
            if (normSq < 1.0f) {
                val kernel = (1.0f - normSq)
                val extCoeff = if (cType <= 1) 0.34f else 1.28f
                opticalDepthTau += extCoeff * density * kernel * kernel
            }
        }
        return exp(-opticalDepthTau).coerceIn(0.30f, 1.0f)
    }

    private fun hypotCompat(a: Float, b: Float): Float = sqrt(a * a + b * b)

    private fun sampleUpperCanopySpecificHumidity(registry: GroveFieldRegistry): Float {
        val yTop = (registry.sizeY - 3).coerceAtLeast(1)
        var sum = 0f
        var cnt = 0
        for (z in 2 until registry.sizeZ - 2 step 2) {
            for (x in 2 until registry.sizeX - 2 step 2) {
                sum += registry.specificHumidity[registry.idx3D(x, yTop, z)]
                cnt += 1
            }
        }
        return if (cnt > 0) sum / cnt.toFloat() else 0.0070f
    }
}

/**
 * 3. GroveMicroEcologySystem:
 * Couples forest-floor phenology & micro-ecology directly to GroveFieldRegistry:
 * - Attached vs. fallen leaf counter across species + fallen deadwood branch shedding & lignocellulose humus decay
 * - Wild Nootka Rose bushes with conserved vapor-to-petal dew drop condensation & capillary roll-off
 * - Caespitose bunched fescue grasses swaying in near-ground wind shear
 * - Mycelial mushroom colonies nucleating and spreading outward around decaying wood & moist shaded leaf litter
 */
class GroveMicroEcologySystem {
    var calendarSynced: Boolean = true
    var calendarDayOfYear: Int = GroveCalendarPhenology.currentRealDayOfYear()
    var phenology: GrovePhenologyState = GroveCalendarPhenology.evaluate(calendarDayOfYear)
        private set
    var currentSeason: GroveSeason = phenology.season
    var liveAttachedLeavesCount: Int = 0
        private set
    var totalFallenLeavesCount: Long = 1420L
        private set
    var forestFloorLeafLitterKg: Float = 18.4f
        private set
    var lastStepDewLatentHeatConservedJ: Double = 0.0
        private set

    fun syncToRealCalendar(): GrovePhenologyState {
        calendarSynced = true
        calendarDayOfYear = GroveCalendarPhenology.currentRealDayOfYear()
        phenology = GroveCalendarPhenology.evaluate(calendarDayOfYear)
        currentSeason = phenology.season
        return phenology
    }

    fun setManualSeason(season: GroveSeason): GrovePhenologyState {
        calendarSynced = false
        calendarDayOfYear = GroveCalendarPhenology.canonicalDayForSeason(season)
        phenology = GroveCalendarPhenology.evaluate(calendarDayOfYear)
        currentSeason = season
        return phenology
    }

    fun setDayOfYear(dayOfYear: Int, synced: Boolean = false): GrovePhenologyState {
        calendarSynced = synced
        calendarDayOfYear = ((dayOfYear - 1) % 365 + 365) % 365 + 1
        phenology = GroveCalendarPhenology.evaluate(calendarDayOfYear)
        currentSeason = phenology.season
        return phenology
    }

    val fallenBranches = ArrayList<FallenDeadwoodBranch>(24)
    val wildRoses = ArrayList<WildRoseBush>(10)
    val bunchgrasses = ArrayList<BunchgrassTussock>(40)
    val mushroomColonies = ArrayList<MycelialMushroomColony>(24)
    private var nextBranchId: Int = 1

    fun seedForestFloorEcology(registry: GroveFieldRegistry, trees: List<TreeEntity>) {
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()

        fallenBranches.clear()
        wildRoses.clear()
        bunchgrasses.clear()
        mushroomColonies.clear()
        totalFallenLeavesCount = 1420L
        forestFloorLeafLitterKg = 18.4f
        nextBranchId = 1

        // 1) Seed 6 initial fallen deadwood branches beneath old-growth monarchs & ridge pines at varied decay stages
        val seedTreeIndices = intArrayOf(0, 2, 4, 7, 10, 14)
        for (k in seedTreeIndices.indices) {
            val host = trees.getOrNull(seedTreeIndices[k] % max(1, trees.size)) ?: continue
            val ang = k * 1.18f + 0.4f
            val rDrop = 0.45f + 0.25f * (k % 3)
            val bx0 = (host.baseX + cos(ang) * rDrop).coerceIn(0.65f, wx - 0.65f)
            val bz0 = (host.baseZ + sin(ang) * rDrop).coerceIn(0.65f, wz - 0.65f)
            val len = 0.62f + 0.18f * (k % 3)
            val bx1 = (bx0 + cos(ang + 0.7f) * len).coerceIn(0.65f, wx - 0.65f)
            val bz1 = (bz0 + sin(ang + 0.7f) * len).coerceIn(0.65f, wz - 0.65f)
            fallenBranches.add(
                FallenDeadwoodBranch(
                    id = nextBranchId++,
                    sourceTreeIndex = host.entityIndex,
                    speciesId = host.genome.speciesId,
                    x0 = bx0,
                    y0 = registry.terrainHeightAt(bx0, bz0) + 0.03f,
                    z0 = bz0,
                    x1 = bx1,
                    y1 = registry.terrainHeightAt(bx1, bz1) + 0.03f,
                    z1 = bz1,
                    initialRadiusM = 0.048f,
                    woodMassKg = 3.2f,
                    decayProgress = 0.18f + 0.14f * k,
                    moistureContent = 0.56f,
                    colonizedByFungi = (k >= 2),
                )
            )
        }

        // 2) Seed 8 Wild Nootka Rose (Rosa nutkaensis) bushes along pond-hollow & clearing margins (cool moist air -> morning dew!)
        val roseCoords = arrayOf(
            floatArrayOf(0.36f, 0.35f), floatArrayOf(0.41f, 0.30f),
            floatArrayOf(0.32f, 0.48f), floatArrayOf(0.47f, 0.56f),
            floatArrayOf(0.30f, 0.69f), floatArrayOf(0.54f, 0.74f),
            floatArrayOf(0.66f, 0.62f), floatArrayOf(0.62f, 0.44f),
        )
        for (i in roseCoords.indices) {
            val rx = (wx * roseCoords[i][0]).coerceIn(0.7f, wx - 0.7f)
            val rz = (wz * roseCoords[i][1]).coerceIn(0.7f, wz - 0.7f)
            wildRoses.add(
                WildRoseBush(
                    id = i + 1,
                    x = rx,
                    z = rz,
                    caneHeightM = 0.46f + 0.08f * (i % 3),
                    blossomCount = 3 + (i % 3),
                    petalTempC = 14.2f,
                    localAirTempC = 16.4f,
                    localDewPointC = 15.1f,
                    dewDropMassMg = 6.5f + 2.4f * (i % 4),
                    dewDropRadiusMm = computeSphericalCapDewRadiusMm(6.5f + 2.4f * (i % 4)),
                )
            )
        }

        // 3) Seed 34 Caespitose Bunched Grasses (Roemer's Fescue tussocks) in sunlit meadow clearing & ridge slopes
        for (gIdx in 0 until 34) {
            val angle = gIdx * 2.3999632f
            val band = (gIdx.toFloat() / 34.0f)
            val centerClearX = if (gIdx % 3 == 0) wx * 0.73f else wx * 0.57f
            val centerClearZ = if (gIdx % 3 == 0) wz * 0.33f else wz * 0.66f
            val rad = 0.55f + 2.85f * sqrt(band)
            val gx = (centerClearX + cos(angle) * rad).coerceIn(0.65f, wx - 0.65f)
            val gz = (centerClearZ + sin(angle) * rad).coerceIn(0.65f, wz - 0.65f)
            if (registry.waterDepthAt(gx, gz) > 0.01f) continue
            bunchgrasses.add(
                BunchgrassTussock(
                    id = gIdx + 1,
                    x = gx,
                    z = gz,
                    culmCount = 7 + (gIdx % 5),
                    bladeHeightM = 0.24f + 0.11f * (gIdx % 3),
                    greenness = 0.82f,
                )
            )
        }

        // 4) Seed initial Mycelial Mushroom Colonies around moist decaying deadwood branches
        for (bIdx in fallenBranches.indices) {
            val fb = fallenBranches[bIdx]
            if (fb.decayProgress >= 0.30f) {
                val isChanterelle = (bIdx % 2 == 0)
                mushroomColonies.add(
                    MycelialMushroomColony(
                        id = mushroomColonies.size + 1,
                        speciesLabel = if (isChanterelle) "Pacific Golden Chanterelle" else "Woodland Mycena Ring",
                        centerX = 0.5f * (fb.x0 + fb.x1),
                        centerZ = 0.5f * (fb.z0 + fb.z1),
                        colonyRadiusM = 0.22f + 0.16f * fb.decayProgress,
                        fruitingCapCount = 4 + (bIdx % 5),
                        maturity = 0.58f,
                        capArgb = if (isChanterelle) 0xFFF4B428.toInt() else 0xFFD7CCC8.toInt(),
                    )
                )
            }
        }
        recomputeLiveLeafCensus(trees)
    }

    /**
     * Computes atmospheric dew-point temperature T_dew [deg C] from air temperature T_a [deg C] and relative humidity RH in [0..1]
     * via the Magnus-Tetens saturation vapor pressure relation.
     */
    fun computeDewPointCelsius(airTempC: Float, relHumidity01: Float): Float {
        val rh = relHumidity01.coerceIn(0.04f, 1.0f)
        val a = 17.625f
        val b = 243.04f
        val gamma = ln(rh) + (a * airTempC) / (b + airTempC)
        return (b * gamma) / (a - gamma).coerceAtLeast(0.2f)
    }

    private fun computeSphericalCapDewRadiusMm(massMg: Float): Float {
        if (massMg <= 0.02f) return 0f
        // Hemisphere-like droplet on hydrophobic rose petal cuticle (contact angle ~ 102 deg): V = massMg [mm^3]
        val volMm3 = massMg.coerceAtLeast(0f)
        return ((3.0f * volMm3) / (2.15f * PI.toFloat())).pow(0.3333333f).coerceIn(0.18f, 2.85f)
    }

    fun shedBranchFromTree(tree: TreeEntity, registry: GroveFieldRegistry) {
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()
        // Select lowest-vigor or heaviest aged lower limb to self-prune onto the forest floor
        var weakestIdx = 0
        var weakestScore = Float.MAX_VALUE
        for (i in tree.canopyEndpoints.indices) {
            val score = tree.canopyEndpoints[i].vigor - 0.35f * tree.branchSagAngleRad[i]
            if (score < weakestScore) {
                weakestScore = score
                weakestIdx = i
            }
        }
        val ep = tree.canopyEndpoints.getOrNull(weakestIdx) ?: return
        val dropR = (0.35f + 0.45f * tree.maturityScale).coerceAtMost(1.4f)
        val x0 = (tree.baseX + ep.dirX * dropR).coerceIn(0.6f, wx - 0.6f)
        val z0 = (tree.baseZ + ep.dirZ * dropR).coerceIn(0.6f, wz - 0.6f)
        val len = (0.52f + 0.38f * tree.maturityScale).coerceIn(0.45f, 1.25f)
        val x1 = (x0 + ep.dirX * len + 0.18f).coerceIn(0.6f, wx - 0.6f)
        val z1 = (z0 + ep.dirZ * len - 0.14f).coerceIn(0.6f, wz - 0.6f)

        if (fallenBranches.size >= 22) {
            // Most decayed branch finishes humifying completely into forest loam
            val oldest = fallenBranches.maxByOrNull { it.decayProgress } ?: fallenBranches[0]
            depositHumusAt(registry, 0.5f * (oldest.x0 + oldest.x1), 0.5f * (oldest.z0 + oldest.z1), 0.045f)
            fallenBranches.remove(oldest)
        }
        fallenBranches.add(
            FallenDeadwoodBranch(
                id = nextBranchId++,
                sourceTreeIndex = tree.entityIndex,
                speciesId = tree.genome.speciesId,
                x0 = x0,
                y0 = registry.terrainHeightAt(x0, z0) + 0.03f,
                z0 = z0,
                x1 = x1,
                y1 = registry.terrainHeightAt(x1, z1) + 0.03f,
                z1 = z1,
                initialRadiusM = (tree.genome.baseTrunkRadiusM * tree.maturityScale * 0.36f).coerceIn(0.025f, 0.085f),
                woodMassKg = (1.8f + 2.6f * tree.maturityScale),
                decayProgress = 0.03f,
                moistureContent = 0.52f,
            )
        )
        // Re-sprout epicormic replacement shoot at fresh angle
        ep.vigor = 0.74f
        tree.branchSagAngleRad[weakestIdx] *= 0.35f
    }

    private fun depositHumusAt(registry: GroveFieldRegistry, wx: Float, wz: Float, deltaN: Float) {
        val gx = (wx / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
        val gz = (wz / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
        val s0 = registry.idxSoil(gx, 0, gz)
        registry.soilNutrientsN[s0] = (registry.soilNutrientsN[s0] + deltaN).coerceAtMost(0.99f)
    }

    fun recomputeLiveLeafCensus(trees: List<TreeEntity>) {
        if (calendarSynced) {
            val realDoy = GroveCalendarPhenology.currentRealDayOfYear()
            if (realDoy != calendarDayOfYear) {
                calendarDayOfYear = realDoy
                phenology = GroveCalendarPhenology.evaluate(realDoy)
                currentSeason = phenology.season
            }
        }
        var totalAttached = 0
        val effDecidRetention = if (calendarSynced) {
            phenology.leafExpansion01.coerceIn(0f, 1f)
        } else {
            (0.55f * phenology.leafExpansion01 + 0.45f * currentSeason.deciduousLeafRetention).coerceIn(0f, 1f)
        }
        for (t in trees) {
            val crownLeafAreaM2 = 4.20f * t.maturityScale * t.maturityScale
            val retention = if (t.genome.isDeciduous) effDecidRetention else 0.96f
            val sectorSunBoost = (t.meanCumulativeInsolationNorm() * 0.24f)
            val spLeaves = (crownLeafAreaM2 * t.genome.leafMorphology.leavesPerSquareMeterArea * retention * (0.90f + sectorSunBoost)).toInt()
            t.attachedLeafCount = spLeaves.coerceAtLeast(if (t.genome.isDeciduous && retention < 0.05f) 0 else 18)
            totalAttached += t.attachedLeafCount
        }
        liveAttachedLeavesCount = totalAttached
    }

    fun step(
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        dt: Float,
    ) {
        if (calendarSynced) {
            val realDoy = GroveCalendarPhenology.currentRealDayOfYear()
            if (realDoy != calendarDayOfYear) {
                calendarDayOfYear = realDoy
                phenology = GroveCalendarPhenology.evaluate(realDoy)
                currentSeason = phenology.season
            }
        }
        val cellVol = (registry.cellSizeX * registry.cellSizeY * registry.cellSizeZ).toDouble().coerceAtLeast(1e-4)
        val airMassPerCell = GroveFieldRegistry.RHO_AIR * cellVol
        val airHeatCapPerCell = airMassPerCell * GroveFieldRegistry.CP_AIR

        // 1) Seasonal leaf abscission & cumulative solar exposure + gravitational branch weight/sag
        val abscissedThisStep = (currentSeason.leafAbscissionRatePerSec * phenology.leafDropRateMult * trees.count { it.genome.isDeciduous } * dt * 1.4f).toLong()
        if (abscissedThisStep > 0L && currentSeason != GroveSeason.SUMMER_CANOPY) {
            totalFallenLeavesCount += abscissedThisStep
            forestFloorLeafLitterKg = (forestFloorLeafLitterKg + abscissedThisStep * 0.00065f).coerceAtMost(95.0f)
        }
        // Slow microbial humification of fallen leaf litter into topsoil nutrients
        val litterDecayKg = forestFloorLeafLitterKg * 0.00045f * dt
        forestFloorLeafLitterKg = (forestFloorLeafLitterKg - litterDecayKg).coerceAtLeast(2.0f)

        val effBeam = solar.clearSkyBeamWPerM2 * sky.cloudOpticalTransmission
        for (t in trees) {
            // Evaporate intercepted rain water from crown when sunlit/breezy
            if (t.interceptedCanopyWaterKg > 0f && !sky.isPrecipitating) {
                t.interceptedCanopyWaterKg = (t.interceptedCanopyWaterKg - (0.04f + 0.00015f * effBeam) * dt).coerceAtLeast(0f)
            }
            t.treeAgeYears = (t.treeAgeYears + 0.0008f * dt).coerceAtMost(240f)
            t.accumulateSolarAndBranchSag(
                solar = solar,
                season = currentSeason,
                incidentBeamWPerM2 = effBeam,
                dt = dt,
            )
            // Occasional natural self-pruning when an aged heavy lower branch exceeds mechanical sag limit
            if (t.maxBranchLoadRatio > 1.06f) {
                shedBranchFromTree(t, registry)
                t.maxBranchLoadRatio = 0.72f
            }
        }
        recomputeLiveLeafCensus(trees)

        // 2) Wild Nootka Rose Petal Thermodynamics & Conserved Dew Condensation / Capillary Roll-Off!
        //    Every microgram of condensed dew is removed from specificHumidityD[i3] while its exact latent heat +L_v * dm
        //    warms tempAirD[i3], preserving 0.0 J artificial error in EnvironmentalEnergyLedger!
        var dewLatentSumJ = 0.0
        for (rose in wildRoses) {
            if (rose.rollOffPulseSec > 0f) {
                rose.rollOffPulseSec = (rose.rollOffPulseSec - dt).coerceAtLeast(0f)
            }
            val gx = (rose.x / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
            val gz = (rose.z / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)
            val i2 = registry.idx2D(gx, gz)
            val surfElev = registry.terrainElevationM[i2]
            val gy = ((surfElev + rose.caneHeightM) / registry.cellSizeY).toInt().coerceIn(1, registry.sizeY - 2)
            val i3 = registry.idx3D(gx, gy, gz)

            val tAir = registry.tempAirD[i3].toFloat()
            val rhLocal = registry.relHumidity[i3].coerceIn(0.08f, 1.0f)
            val shade = registry.canopyShadow2D[i2].coerceIn(0f, 1f)
            val tDew = computeDewPointCelsius(tAir, rhLocal)
            rose.localAirTempC = tAir
            rose.localDewPointC = tDew

            // Radiative sky cooling vs solar petal warming:
            // Clear dawn/dusk sky (low cloud coverage, low sun) radiatively cools thin rose petals 2.0..3.4 C below air temp!
            val clearSkyWindow = (1.0f - 0.80f * sky.cloudCoverageFraction).coerceIn(0.15f, 1.0f)
            val lowSunFactor = if (!solar.sunAboveHorizon) 1.0f else (1.0f - (effBeam / 480f)).coerceIn(0.0f, 0.92f)
            val radCoolingDeltaC = -3.35f * clearSkyWindow * lowSunFactor * (1.0f - 0.42f * shade)
            val solarPetalWarmC = if (solar.sunAboveHorizon) (effBeam * (1.0f - 0.72f * shade) * 0.0042f) else 0f
            val targetPetalC = tAir + radCoolingDeltaC + solarPetalWarmC
            rose.petalTempC += (targetPetalC - rose.petalTempC) * (2.6f * dt).coerceIn(0.04f, 1.0f)

            val qAirNow = registry.specificHumidityD[i3]
            val qSatPetal = registry.saturationSpecificHumidity(rose.petalTempC).toDouble()

            if (rose.petalTempC < tDew && qAirNow > qSatPetal + 1.0e-6) {
                // Physical vapor condensation onto rose petal cuticle!
                val vaporExcess = (qAirNow - qSatPetal).coerceAtMost(qAirNow * 0.15)
                val petalCondenseAreaM2 = 0.018 * rose.blossomCount.toDouble()
                val dmCondenseKg = (GroveFieldRegistry.RHO_AIR * 0.014 * petalCondenseAreaM2 * vaporExcess * dt.toDouble())
                    .coerceIn(0.0, airMassPerCell * 0.02)
                if (dmCondenseKg > 0.0) {
                    val latentReleasedJ = dmCondenseKg * GroveFieldRegistry.LV_WATER
                    registry.specificHumidityD[i3] = (qAirNow - dmCondenseKg / airMassPerCell).coerceAtLeast(1.0e-5)
                    registry.tempAirD[i3] += latentReleasedJ / airHeatCapPerCell
                    dewLatentSumJ += latentReleasedJ
                    // 1 kg = 1.0e6 mg; scale macro-bush condensation across representative focal petal droplet
                    rose.dewDropMassMg += (dmCondenseKg * 1.0e6 * 26.0).toFloat()
                }
            } else if (rose.petalTempC > tDew + 0.30f && rose.dewDropMassMg > 0.05f) {
                // Morning sun warms rose petal above dew point -> droplet gently evaporates back into humid air!
                val evapMg = min(rose.dewDropMassMg, (rose.petalTempC - tDew) * 0.42f * dt)
                val dmEvapKg = (evapMg.toDouble() / (1.0e6 * 26.0)).coerceAtMost(airMassPerCell * 0.01)
                val latentAbsorbedJ = dmEvapKg * GroveFieldRegistry.LV_WATER
                registry.specificHumidityD[i3] += dmEvapKg / airMassPerCell
                registry.tempAirD[i3] -= latentAbsorbedJ / airHeatCapPerCell
                dewLatentSumJ -= latentAbsorbedJ
                rose.dewDropMassMg = (rose.dewDropMassMg - evapMg).coerceAtLeast(0f)
            }

            // Surface-tension capillary limit on curved rose petal (~26 mg at 15 C, decreasing slightly as T rises)
            val gammaRatio = ((75.6f - 0.145f * rose.petalTempC) / 73.5f).coerceIn(0.82f, 1.08f)
            val maxCapillaryMg = 25.5f * gammaRatio
            if (rose.dewDropMassMg >= maxCapillaryMg) {
                // Gravity overcomes petal contact-angle hysteresis -> heavy dew drop rolls off into topsoil moisture!
                val s0 = registry.idxSoil(gx, 0, gz)
                registry.soilMoistureW[s0] = (registry.soilMoistureW[s0] + 0.0032f).coerceAtMost(0.97f)
                rose.dewDropMassMg = 1.4f // residual micro-film left on petal
                rose.rollOffPulseSec = 0.85f
                rose.cumulativeRollOffDrops += 1
            }
            rose.dewDropRadiusMm = computeSphericalCapDewRadiusMm(rose.dewDropMassMg)
        }
        lastStepDewLatentHeatConservedJ = dewLatentSumJ

        // 3) Caespitose Bunchgrass Tussocks: sway with near-ground wind shear + cure seasonally
        val targetGreen = when (currentSeason) {
            GroveSeason.SPRING_BUDBREAK -> 0.94f
            GroveSeason.SUMMER_CANOPY -> 0.78f
            GroveSeason.AUTUMN_ABSCISSION -> 0.42f
            GroveSeason.WINTER_DORMANCY -> 0.28f
        }
        for (bg in bunchgrasses) {
            val gx = (bg.x / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gz = (bg.z / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
            val moist = registry.soilMoistureW[registry.idxSoil(gx, 0, gz)]
            val i3 = registry.idx3D(gx, 1, gz)
            val targetSx = (registry.uAir[i3] * (0.24f + 0.18f * GroveStormWindAndRainEngine.stormIntensity01)).coerceIn(-0.42f, 0.42f)
            val targetSz = (registry.wAir[i3] * (0.24f + 0.18f * GroveStormWindAndRainEngine.stormIntensity01)).coerceIn(-0.42f, 0.42f)
            bg.swayX += (targetSx - bg.swayX) * min(1f, 6.5f * dt)
            bg.swayZ += (targetSz - bg.swayZ) * min(1f, 6.5f * dt)
            bg.greenness += ((targetGreen * (0.65f + 0.35f * moist)) - bg.greenness) * min(1f, 0.8f * dt)
            bg.bladeHeightM = (bg.bladeHeightM + 0.0012f * moist * dt).coerceIn(0.18f, 0.44f)
        }

        // 4) Fallen Deadwood Branch Decay & Spreading Mycelial Mushroom Colonies
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()
        for (fb in fallenBranches) {
            val mx = 0.5f * (fb.x0 + fb.x1)
            val mz = 0.5f * (fb.z0 + fb.z1)
            val gx = (mx / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gz = (mz / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
            val soilW = registry.soilMoistureW[registry.idxSoil(gx, 0, gz)]
            val shade = registry.canopyShadow2D[registry.idx2D(gx, gz)]
            fb.moistureContent = 0.85f * fb.moistureContent + 0.15f * soilW
            val fungalMult = if (fb.colonizedByFungi) 1.85f else 1.0f
            val decayRate = 0.0032f * (0.35f + soilW) * fungalMult * dt
            fb.decayProgress = (fb.decayProgress + decayRate).coerceAtMost(1.0f)
            fb.woodMassKg = (fb.woodMassKg * (1.0f - 0.25f * decayRate)).coerceAtLeast(0.25f)
            depositHumusAt(registry, mx, mz, deltaN = decayRate * 0.16f)

            // Moist shaded deadwood above 24% decay nucleates a new spreading mushroom colony!
            if (!fb.colonizedByFungi && fb.decayProgress >= 0.24f && soilW >= 0.34f && shade >= 0.18f && mushroomColonies.size < 22) {
                fb.colonizedByFungi = true
                val chanterelle = (fb.id % 2 == 1)
                mushroomColonies.add(
                    MycelialMushroomColony(
                        id = mushroomColonies.size + 1,
                        speciesLabel = if (chanterelle) "Pacific Golden Chanterelle" else "Woodland Mycena Ring",
                        centerX = mx.coerceIn(0.6f, wx - 0.6f),
                        centerZ = mz.coerceIn(0.6f, wz - 0.6f),
                        colonyRadiusM = 0.16f,
                        fruitingCapCount = 3 + (fb.id % 4),
                        maturity = 0.35f,
                        capArgb = if (chanterelle) 0xFFF4B428.toInt() else 0xFFD7CCC8.toInt(),
                    )
                )
            }
        }

        // Radial mycelial expansion & seasonal fruiting of mushroom colonies
        for (mc in mushroomColonies) {
            val gx = (mc.centerX / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gz = (mc.centerZ / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
            val soilW = registry.soilMoistureW[registry.idxSoil(gx, 0, gz)]
            val soilN = registry.soilNutrientsN[registry.idxSoil(gx, 0, gz)]
            val seasonBoost = if (currentSeason == GroveSeason.AUTUMN_ABSCISSION) 1.65f else if (currentSeason == GroveSeason.SPRING_BUDBREAK) 1.15f else 0.55f
            if (soilW > 0.30f && soilN > 0.32f) {
                mc.colonyRadiusM = (mc.colonyRadiusM + 0.0045f * soilW * seasonBoost * dt).coerceIn(0.14f, 0.92f)
                mc.maturity = (mc.maturity + 0.012f * seasonBoost * dt).coerceIn(0.25f, 1.0f)
                mc.fruitingCapCount = (3 + (mc.colonyRadiusM * 11.0f).toInt()).coerceIn(3, 12)
            }
        }
    }

    fun formatCompactEcologyStatus(solar: SolarTraversalTracker, sky: RelativeSpaceSkyCloudSystem): String {
        val sampleRose = wildRoses.maxByOrNull { it.dewDropMassMg }
        val dewInfo = if (sampleRose != null) {
            String.format(
                Locale.US,
                "RoseDew %.1fmg (R=%.2fmm, T_pet=%.1f°C vs T_dew=%.1f°C, drips=%d)",
                sampleRose.dewDropMassMg,
                sampleRose.dewDropRadiusMm,
                sampleRose.petalTempC,
                sampleRose.localDewPointC,
                wildRoses.sumOf { it.cumulativeRollOffDrops },
            )
        } else "RoseDew 0mg"
        return String.format(
            Locale.US,
            "%s • Sun Az=%.0f° El=%.1f° • SkyCloud %.0f%% (LWC=%.2fkg/m²%s) • Leaves %d live / %d fallen • Deadwood %d • Fungi %d • %s",
            currentSeason.label,
            solar.solarAzimuthDeg,
            solar.solarElevationDeg,
            sky.cloudCoverageFraction * 100f,
            sky.cloudWaterContentKgM2,
            if (sky.isPrecipitating) String.format(Locale.US, " RAIN %.1fmm/h", sky.rainfallRateMmPerHr) else "",
            liveAttachedLeavesCount,
            totalFallenLeavesCount,
            fallenBranches.size,
            mushroomColonies.size,
            dewInfo,
        )
    }
}

/**
 * 4. Articulated Bipedal Steward Character & Micro-Ecology Viewport Renderer:
 * Renders the 13-segment articulated Steward traversing Sanctuary Grove (boots, shins, thighs, pelvis,
 * weathered PNW Sanctuary Cloak & hood, arms, carved Pacific Yew walking staff, brass candle lantern,
 * and cool-air breath condensation), plus the traversing Sun, inferred relative-space cloud deck,
 * wind-slanted 3D raindrops, fallen decaying branches, spreading mushroom rings, bunched grasses,
 * and Wild Nootka Rose bushes with glistening spherical-cap dew droplets!
 */
object GroveEcologyViewportRenderer {
    private val cloakPath = Path()
    private val grassPath = Path()
    private val cloudRect = RectF()
    private val spriteRect = RectF()
    private val realSkyRenderer = com.senvia.workspace.sky.SenviaSkyCanvasRenderer()
    private val realSkyParams = com.senvia.workspace.sky.SkyDrawParams()

    fun drawSkySunAndRelativeClouds(
        canvas: Canvas,
        w: Float,
        h: Float,
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        cameraMode: GroveCameraMode,
        stewardHeadingRad: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        orbitViewAzRad: Float = 1.57f,
        simTimeSec: Float = 0.0f,
        horizonScreenY: Float = -1.0f,
        cleanViewMode: Boolean = false,
        horizFocalPx: Float = -1.0f,
        skyCam: com.senvia.workspace.sky.SkyCameraBasis? = null,
    ) {
        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            // In Top-Down Ortho, render drifting continuous Gaussian-FBM soft fog veil (zero hard oval dots!)
            if (sky.cloudPresence) {
                val alphaVeil = (sky.cloudCoverageFraction * 44f).toInt().coerceIn(10, 54)
                for (c in sky.cloudCells) {
                    val cx = w * (0.16f + 0.68f * (0.5f + 0.5f * cos(c[0])))
                    val cy = h * (0.18f + 0.64f * (0.5f + 0.5f * sin(c[0] * 0.8f)))
                    val rw = 74f * d * c[2]
                    val rh = 46f * d * c[2]
                    DetailedCloudArtist.drawSoftAtmosphericFogVeil(canvas, cx, cy, rw, rh, 0xB8D4E6, alphaVeil)
                }
            }
            return
        }

        // Always anchor sky dome, Milky Way, sun & horizon ridges to true camera look azimuth (prevents Milky Way sliding when walking!)
        val viewAz = orbitViewAzRad
        val sunWorldAz = atan2(solar.sunDirZ, solar.sunDirX)
        var relSunAz = sunWorldAz - viewAz
        while (relSunAz > PI.toFloat()) relSunAz -= 2.0f * PI.toFloat()
        while (relSunAz < -PI.toFloat()) relSunAz += 2.0f * PI.toFloat()

        // Render 260-star 3D Night Sky Starfield, Milky Way, Constellations & 8-Phase Synodic Moon!
        val effHorizonY = if (!horizonScreenY.isNaN() && horizonScreenY > -h) {
            horizonScreenY.coerceIn(0f, h + 32f * d)
        } else {
            h * 0.38f
        }
        val effHorizFocalPx = if (horizFocalPx > 64f) horizFocalPx else (w * 0.56f)
        val overcast01 = sky.effectivePrecipitationOvercast01()
        val realSnap = solar.chronometer.skySnapshot
        val realCatalog = com.senvia.workspace.sky.SenviaSkyCatalog.peek()
        val usedRealSky = if (skyCam != null && realSnap != null && realCatalog != null) {
            val sp = realSkyParams
            com.senvia.workspace.sky.SenviaSkyDebug.poll()
            sp.overcast01 = if (com.senvia.workspace.sky.SenviaSkyDebug.forceClear) 0f else overcast01
            sp.cleanView = cleanViewMode
            sp.showConstellations = !cleanViewMode
            sp.showLabels = false
            sp.simTimeSec = simTimeSec
            sp.density = d
            val preset = GroveCelestialNightSkyAndLunarPhases.activePreset
            sp.moonPhaseOverride01 = if (preset == SynodicMoonPhasePreset.AUTO_EPHEMERIS) -1f
            else ((1.0f - cos(2.0f * PI.toFloat() * preset.fixedPhase01)) * 0.5f)
            realSkyRenderer.draw(canvas, w, h, skyCam, realSnap, realCatalog, sp)
            true
        } else false
        if (!usedRealSky) {
        GroveCelestialNightSkyAndLunarPhases.drawPerspectiveNightSkyStarsAndMoonPhases(
                canvas = canvas,
                w = w,
                h = h,
                horizonY = effHorizonY,
                viewAzRad = viewAz,
                solar = solar,
                sky = sky,
                simTimeSec = simTimeSec,
                d = d,
                fillPaint = fillPaint,
                linePaint = linePaint,
                cleanViewMode = cleanViewMode,
                horizFocalPx = effHorizFocalPx,
            )
        }

        // Project far-infinity Sun onto upper sky dome (heavily veiled behind rain/snow overcast!)
        val isSnowOvercast = (sky.isPrecipitating || sky.isWinterSnowActive()) && sky.isWinterSnowActive()
        val cosSunAz = cos(relSunAz)
        val sunSx = w * 0.5f + (sin(relSunAz) / cosSunAz.coerceAtLeast(0.20f)) * effHorizFocalPx
        if (!usedRealSky && solar.sunAboveHorizon && cosSunAz > 0.14f && overcast01 < 0.92f) {
            val sunSy = (h * 0.34f - (solar.solarElevationRad / 1.18f) * (h * 0.25f)).coerceIn(22f * d, h * 0.38f)
            val trans = sky.cloudOpticalTransmission * (1.0f - 0.80f * overcast01).coerceIn(0.08f, 1.0f)
            fillPaint.shader = null
            fillPaint.color = Color.argb((72 * trans).toInt().coerceIn(8, 90), 255, 224, 130)
            canvas.drawCircle(sunSx, sunSy, 24f * d, fillPaint)
            fillPaint.color = Color.argb((195 * trans + 24).toInt().coerceIn(20, 245), 255, 244, 188)
            canvas.drawCircle(sunSx, sunSy, 9.0f * d, fillPaint)
        }

        // Coupled Navier-Stokes Volumetric Fog & Mist Cloud Deck (plus full Stratus/Nimbostratus Overcast for Rain & Snow)
        if (sky.cloudPresence || overcast01 > 0.18f) {
            val lwcNorm = (sky.cloudWaterContentKgM2 / 0.82f).coerceIn(0f, 1f)
            val sunElevDeg = Math.toDegrees(solar.solarElevationRad.toDouble()).toFloat()
            val daylight01 = ((sunElevDeg + 6.5f) / 22.0f).coerceIn(0.0f, 1.0f)
            val twilight01 = (1.0f - (abs(sunElevDeg - 1.5f) / 10.5f)).coerceIn(0.0f, 1.0f)
            val rawBaseGray = (224 - (86 * lwcNorm).toInt() + (26 * sky.cloudIceFraction).toInt()).coerceIn(86, 238)
            val baseGray = (54 + ((rawBaseGray - 54) * (0.24f + 0.76f * daylight01)).toInt()).coerceIn(48, 238)

            // Full sky-spanning overcast nimbostratus (rain) or silver-lead stratus (snow) cloud canopy
            if (overcast01 > 0.22f) {
                val ovDayScale = (0.26f + 0.74f * daylight01)
                val ovR = ((if (isSnowOvercast) 168f else 98f) * ovDayScale).toInt().coerceIn(26, 206)
                val ovG = ((if (isSnowOvercast) 178f else 110f) * ovDayScale).toInt().coerceIn(32, 214)
                val ovB = ((if (isSnowOvercast) 192f else 128f) * ovDayScale).toInt().coerceIn(44, 224)
                val ovRgb = (ovR shl 16) or (ovG shl 8) or ovB
                val deckBotY = (effHorizonY + 26f * d).coerceIn(24f * d, h)
                val topOvAlpha = (overcast01 * 196f).toInt().coerceIn(36, 214)
                val midOvAlpha = (topOvAlpha * 0.82f).toInt().coerceIn(24, 192)
                fillPaint.shader = android.graphics.LinearGradient(
                    0f, 0f, 0f, deckBotY,
                    intArrayOf(
                        Color.argb(topOvAlpha, ovR, ovG, ovB),
                        Color.argb(midOvAlpha, ovR, ovG, ovB),
                        Color.argb(0, ovR, ovG, ovB),
                    ),
                    floatArrayOf(0f, 0.72f, 1f),
                    android.graphics.Shader.TileMode.CLAMP,
                )
                fillPaint.color = 0xFFFFFFFF.toInt()
                canvas.drawRect(0f, 0f, w, deckBotY, fillPaint)
                fillPaint.shader = null
                // World-azimuth-anchored anvil ribs spanning from zenith (0f) to horizon so upper ribs never leave a gap!
                val ribRgb = (((ovR * 0.80f).toInt() shl 16) or ((ovG * 0.82f).toInt() shl 8) or (ovB * 0.86f).toInt())
                for (band in 0..5) {
                    val worldBandAz = sky.synopticFrontAzimuthRad + band * (PI.toFloat() / 3.0f) + sky.cloudDriftPhase * 0.35f
                    var relBandAz = worldBandAz - viewAz
                    while (relBandAz > PI.toFloat()) relBandAz -= 2.0f * PI.toFloat()
                    while (relBandAz < -PI.toFloat()) relBandAz += 2.0f * PI.toFloat()
                    val cosBandAz = cos(relBandAz)
                    if (cosBandAz <= 0.14f) continue
                    val bX = w * 0.5f + (sin(relBandAz) / cosBandAz.coerceAtLeast(0.20f)) * effHorizFocalPx
                    val bY = (effHorizonY * ((band % 3) * 0.34f)).coerceIn(0f, (effHorizonY * 0.78f).coerceAtLeast(1f))
                    DetailedCloudArtist.drawSoftAtmosphericFogVeil(
                        canvas = canvas,
                        cx = bX,
                        cy = bY,
                        halfW = w * (0.36f + 0.07f * (band % 3)),
                        halfH = (32f + 14f * (band % 3)) * d,
                        rgb = ribRgb,
                        alpha = (overcast01 * 118f).toInt().coerceIn(22, 138),
                    )
                }
            }

            // Low-lying horizon baroclinic mist ribbon bridging distant ocean/ridge horizon into the cloud deck
            val horizonMistAlpha = ((20f + 78f * max(sky.cloudCoverageFraction, overcast01)) * (0.55f + 0.45f * daylight01)).toInt().coerceIn(12, 98)
            val horizonMistRgb = DetailedCloudArtist.computeTwilightFogTintRgb(baseGray, daylight01, twilight01, isRim = false)
            DetailedCloudArtist.drawSoftAtmosphericFogVeil(
                canvas = canvas,
                cx = w * 0.5f,
                cy = (effHorizonY - 8f * d).coerceAtLeast(36f * d),
                halfW = w * 0.78f,
                halfH = (28f + 28f * max(sky.cloudCoverageFraction, overcast01)) * d,
                rgb = horizonMistRgb,
                alpha = horizonMistAlpha,
            )

            // 4-Layer Compass-Locked Sanctuary Horizon Detail Ridges aligned flush with effHorizonY (zero waveform mismatch!)
            run {
                val ridgePath = android.graphics.Path()
                val segs = 40
                val dayMul = (0.24f + 0.76f * daylight01)
                val layerSpecs = arrayOf(
                    // (amplitudeDp, freq1, freq2, phaseOff, r, g, b, alpha)
                    floatArrayOf(46f, 2.0f, 5.0f, 0.35f, 92f, 118f, 146f, 178f),   // Layer 1: Distant snow-dusted alpine peaks
                    floatArrayOf(30f, 3.0f, 7.0f, 1.45f, 60f, 88f, 108f, 212f),    // Layer 2: Mid-far forested foothills
                    floatArrayOf(19f, 5.0f, 13.0f, 2.30f, 34f, 64f, 68f, 236f),    // Layer 3: Mid-near serrated conifer timberline
                    floatArrayOf(10f, 9.0f, 21.0f, 0.90f, 22f, 46f, 44f, 246f),    // Layer 4: Near undergrowth horizon skirt
                )
                fillPaint.shader = null
                for (li in layerSpecs.indices) {
                    val ls = layerSpecs[li]
                    val amp = ls[0] * d * (effHorizonY / (h * 0.44f)).coerceIn(0.65f, 1.35f)
                    ridgePath.reset()
                    ridgePath.moveTo(0f, effHorizonY + 6f * d)
                    for (s in 0..segs) {
                        val sx = (s / segs.toFloat()) * w
                        val relAzPx = atan2(sx - w * 0.5f, effHorizFocalPx)
                        val az = viewAz + relAzPx
                        val hWave = (
                            0.52f * sin(az * ls[1] + ls[3]) +
                                0.31f * cos(az * ls[2] - ls[3] * 1.4f) +
                                0.17f * sin(az * (ls[2] * 1.9f) + li * 1.1f)
                            )
                        val coniferJagged = if (li >= 2) abs(sin(az * (28f + li * 14f))) * 0.24f else 0f
                        val sy = effHorizonY - ((hWave * 0.5f + 0.52f + coniferJagged) * amp).coerceAtLeast(1.5f * d)
                        ridgePath.lineTo(sx, sy)
                    }
                    ridgePath.lineTo(w, effHorizonY + 6f * d)
                    ridgePath.close()
                    val rr = (ls[4] * dayMul).toInt().coerceIn(8, 210)
                    val gg = (ls[5] * dayMul).toInt().coerceIn(12, 220)
                    val bb = (ls[6] * dayMul).toInt().coerceIn(18, 232)
                    fillPaint.color = Color.argb(ls[7].toInt(), rr, gg, bb)
                    canvas.drawPath(ridgePath, fillPaint)
                }
            }

            fillPaint.shader = null
            for (idx in sky.cloudCells.indices) {
                val cell = sky.cloudCells[idx]
                var relAz = cell[0] - viewAz
                while (relAz > PI.toFloat()) relAz -= 2.0f * PI.toFloat()
                while (relAz < -PI.toFloat()) relAz += 2.0f * PI.toFloat()
                val cosRelAz = cos(relAz)
                if (cosRelAz <= 0.14f) continue

                val cType = cell[4].toInt()
                val elev01 = cell[1].coerceIn(0.14f, 0.76f)
                // Map cloud deck to high sky dome above perimeter tree crowns (~30-48m elevation band)
                val cellElevRad = 0.24f + elev01 * 0.78f
                val elevNormSky = (cellElevRad / 1.05f).coerceIn(0.18f, 0.94f)
                val perspScale = (0.68f + 0.56f * (1.0f - elevNormSky)).coerceIn(0.66f, 1.24f)
                val optDens = max(max(cell[3], 0.34f * sky.cloudCoverageFraction), overcast01 * 0.78f).coerceIn(0.24f, 0.96f)
                val rhoC = if (cell.size > 7) cell[7] else 0.0009f
                val shearDrag = if (cell.size > 9) cell[9] else 0.14f
                val dragMass01 = if (cell.size > 10) cell[10] else 0.25f

                val cx = w * 0.5f + (sin(relAz) / cosRelAz.coerceAtLeast(0.20f)) * effHorizFocalPx
                val skySpanY = (effHorizonY - 10f * d).coerceAtLeast(64f * d)
                val cy = (14f * d + (1.0f - elevNormSky) * skySpanY * 0.68f).coerceIn(14f * d, (effHorizonY - 18f * d).coerceAtLeast(24f * d))
                val cw = (78f + 86f * max(sky.cloudCoverageFraction, overcast01)) * d * cell[2] * perspScale * (1.0f + 0.48f * overcast01)
                val ch = (24f + 34f * optDens) * d * (0.86f + 0.26f * perspScale) * (1.0f + 0.28f * overcast01)

                DetailedCloudArtist.drawDetailedRelativeSkyCloudCell(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    cw = cw,
                    ch = ch,
                    cType = cType,
                    optDens = optDens,
                    baseGray = baseGray,
                    sunScreenX = sunSx,
                    sunAboveHorizon = solar.sunAboveHorizon,
                    isPrecipitating = sky.isPrecipitating,
                    cellSeed = idx,
                    d = d,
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
            linePaint.strokeCap = Paint.Cap.BUTT
        }
    }

    fun drawForestFloorMicroEcology(
        canvas: Canvas,
        micro: GroveMicroEcologySystem,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        projB: FloatArray,
        cameraMode: GroveCameraMode,
        mipEnabled: Boolean,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
        showLabels: Boolean = false,
        includeLogsMushroomsRoses: Boolean = true,
    ) {
        val barkMaple = GroveTexturePack.chain(GroveMaterialTexture.BARK_MAPLE_LICHEN)
        val barkPine = GroveTexturePack.chain(GroveMaterialTexture.BARK_PINE_PUZZLE)
        val roseChain = GroveTexturePack.chain(GroveMaterialTexture.UNDERSTORY_ROSE_PETAL_DEW)
        val dewSprite = GroveTexturePack.sprite(GroveSpriteSheetId.RAINDROPS_AND_DEW)

        // 1) Fallen Decaying Deadwood Branches on Terrain
        if (includeLogsMushroomsRoses) for (fb in micro.fallenBranches) {
            projectFn(fb.x0, fb.y0, fb.z0, projA)
            projectFn(fb.x1, fb.y1, fb.z1, projB)
            if (projA[3] <= 0f || projB[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.08f, 12.0f)
            val rPx = max(0.85f, fb.initialRadiusM * (1.0f - 0.38f * fb.decayProgress) * 32f * d * sc)
            val chain = if (fb.speciesId.contains("pinus")) barkPine else barkMaple
            AnatomicalFaunaRenderer.drawTexturedBarkSegment(
                canvas = canvas,
                sx0 = projA[0], sy0 = projA[1],
                sx1 = projB[0], sy1 = projB[1],
                r0Px = rPx, r1Px = rPx * 0.76f,
                isTrunkBase = false,
                barkChain = chain,
                mipLevel = 1,
                mipFiltering = mipEnabled,
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
            // Mossy humus decay patina along decaying log top
            if (fb.decayProgress > 0.22f) {
                linePaint.color = Color.argb((110 + (120 * fb.decayProgress).toInt()).coerceIn(90, 225), 74, 138, 68)
                linePaint.strokeWidth = max(1.0f, rPx * 0.55f)
                canvas.drawLine(projA[0], projA[1] - rPx * 0.35f, projB[0], projB[1] - rPx * 0.35f, linePaint)
            }
        }

        // 2) Spreading Mycelial Mushroom Colonies (with Footfall Squish, Spore Puff & Progressive Humus Decomposition!)
        fillPaint.shader = null
        if (includeLogsMushroomsRoses) for ((colonySlot, mc) in micro.mushroomColonies.withIndex()) {
            for (cIdx in 0 until mc.fruitingCapCount) {
                val decayState = MushroomFootfallAndBirdPerchSystem.capState(colonySlot, cIdx)
                if (decayState >= 1.0f) continue // Fully decomposed into forest soil humus; awaiting mycelial regrowth
                val ang = cIdx * 2.3999632f + mc.id * 0.7f
                val rr = mc.colonyRadiusM * sqrt((cIdx + 0.4f) / mc.fruitingCapCount.toFloat())
                val mx = mc.centerX + cos(ang) * rr
                val mz = mc.centerZ + sin(ang) * rr
                projectFn(mx, -999f, mz, projA)
                if (projA[3] <= 0f) continue
                val sc = projA[2].coerceIn(0.08f, 12.0f)
                val baseCapR = ((0.042f + 0.046f * mc.maturity) * 32f * d * sc).coerceAtLeast(1.1f * d)
                val isSquished = decayState > 0f
                val decompFrac = decayState.coerceIn(0f, 1f)
                val capRx = if (isSquished) baseCapR * (1.28f - 0.35f * decompFrac) else baseCapR
                val capRy = if (isSquished) baseCapR * (0.24f * (1f - 0.55f * decompFrac)) else baseCapR * 0.58f
                val stemH = if (isSquished) baseCapR * 0.18f * (1f - decompFrac) else baseCapR * 1.15f

                if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO && stemH > 0.6f) {
                    linePaint.color = if (isSquished) 0xCC8D7B68.toInt() else 0xFFEFEBE9.toInt()
                    linePaint.strokeWidth = max(1.0f, 1.15f * d * sc)
                    canvas.drawLine(projA[0], projA[1], projA[0] + (if (isSquished) capRx * 0.18f else 0f), projA[1] - stemH, linePaint)
                }

                val litCap = StewardLanternLighting.illuminateArgb(mc.capArgb, mx, 0.25f, mz, false)
                val rC = (Color.red(litCap) * (1f - 0.68f * decompFrac) + 54f * decompFrac).toInt().coerceIn(20, 255)
                val gC = (Color.green(litCap) * (1f - 0.72f * decompFrac) + 42f * decompFrac).toInt().coerceIn(18, 255)
                val bC = (Color.blue(litCap) * (1f - 0.72f * decompFrac) + 28f * decompFrac).toInt().coerceIn(14, 255)
                val aC = (255f * (1f - 0.45f * decompFrac)).toInt().coerceIn(90, 255)
                fillPaint.color = Color.argb(aC, rC, gC, bC)

                val cyCap = if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) projA[1] else (projA[1] - stemH)
                canvas.drawOval(projA[0] - capRx, cyCap - capRy, projA[0] + capRx, cyCap + capRy, fillPaint)

                // Golden-brown spore puff cloud right when stepped on!
                val puffAge = MushroomFootfallAndBirdPerchSystem.capSporeAge(colonySlot, cIdx)
                if (puffAge < 1.35f) {
                    val pNorm = (puffAge / 1.35f).coerceIn(0f, 1f)
                    val puffAlpha = ((1f - pNorm) * 145f).toInt().coerceIn(0, 150)
                    fillPaint.color = Color.argb(puffAlpha, 198, 164, 92)
                    val puffR = baseCapR * (0.9f + 2.2f * pNorm)
                    canvas.drawCircle(projA[0], cyCap - puffR * 0.45f, puffR, fillPaint)
                }

                if (!isSquished && baseCapR >= 7.5f * d && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
                    linePaint.color = 0xAA6D4C41.toInt()
                    linePaint.strokeWidth = 0.85f * d
                    for (gIdx in -3..3) {
                        val gx = projA[0] + gIdx * (baseCapR * 0.26f)
                        canvas.drawLine(projA[0], cyCap + baseCapR * 0.42f, gx, cyCap + baseCapR * 0.14f, linePaint)
                    }
                }
            }
        }

        // 3) Caespitose Bunched Grasses (radiating arching culm blades swaying in wind shear)
        linePaint.strokeCap = Paint.Cap.ROUND
        for (bg in micro.bunchgrasses) {
            projectFn(bg.x, -999f, bg.z, projA)
            if (projA[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.08f, 12.0f)
            if (sc < 0.11f && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) continue
            val gVal = bg.greenness.coerceIn(0f, 1f)
            val colBlade = Color.argb(
                218,
                (176 * (1f - gVal) + 76 * gVal).toInt().coerceIn(40, 220),
                (152 * (1f - gVal) + 168 * gVal).toInt().coerceIn(70, 220),
                (68 * (1f - gVal) + 58 * gVal).toInt().coerceIn(30, 120),
            )
            linePaint.color = colBlade
            linePaint.strokeWidth = max(0.85f, 1.05f * d * sc)
            if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
                fillPaint.color = colBlade
                canvas.drawCircle(projA[0], projA[1], 2.2f * d, fillPaint)
                continue
            }
            val hPx = bg.bladeHeightM * 32f * d * sc
            val windPx = bg.swayX * 32f * d * sc
            val blades = min(bg.culmCount, if (sc > 1.0f) 9 else 5)
            for (b in 0 until blades) {
                val fan = ((b.toFloat() / max(1, blades - 1).toFloat()) - 0.5f) * 2.0f
                val tipX = projA[0] + fan * hPx * 0.72f + windPx
                val tipY = projA[1] - hPx * (0.78f + 0.22f * (1f - abs(fan)))
                grassPath.reset()
                grassPath.moveTo(projA[0] + fan * 1.4f * d * sc, projA[1])
                grassPath.quadTo(projA[0] + fan * hPx * 0.30f + windPx * 0.4f, projA[1] - hPx * 0.65f, tipX, tipY)
                canvas.drawPath(grassPath, linePaint)
                // Zoom-revealed grass seed-head spikelet panicle on central culms!
                if (hPx >= 17f * d && (b % 2 == 0)) {
                    fillPaint.color = 0xDDD4B46A.toInt()
                    canvas.drawOval(tipX - 1.4f * d, tipY - 3.0f * d, tipX + 1.4f * d, tipY + 0.8f * d, fillPaint)
                }
            }
        }

        // 4) Wild Nootka Rose Bushes & Glistening Refractive Petal Dew Droplets!
        if (includeLogsMushroomsRoses) for (rose in micro.wildRoses) {
            projectFn(rose.x, -998f, rose.z, projA) // -998f = terrain + rose.caneHeightM
            if (projA[3] <= 0f) continue
            val sc = projA[2].coerceIn(0.08f, 12.0f)

            if (cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
                projectFn(rose.x, -999f, rose.z, projB)
                if (projB[3] > 0f) {
                    // Arching thorny green rose canes
                    linePaint.color = 0xFF3E7D48.toInt()
                    linePaint.strokeWidth = 1.6f * d * sc
                    for (c in -1..1) {
                        canvas.drawLine(projB[0], projB[1], projA[0] + c * 4.5f * d * sc, projA[1], linePaint)
                    }
                }
            }

            val bloomRad = (0.19f * 32f * d * sc * (0.55f + 0.45f * micro.currentSeason.roseBloomFactor)).coerceIn(2.6f * d, 84f * d)
            AnatomicalFaunaRenderer.drawBotanicalFoliageBough(
                canvas = canvas,
                cx = projA[0],
                cy = projA[1],
                radiusPx = bloomRad,
                seedAngleDeg = (rose.id * 37).toFloat(),
                foliageChain = roseChain,
                mipLevel = if (sc > 1.1f) 0 else 1,
                mipFiltering = mipEnabled,
                lodLevel = 1,
                paint = fillPaint,
            )

            // Dispersed condensed micro-droplets: soft outlined circles/ovals across rose petals
            if (rose.dewDropMassMg > 0.12f) {
                val beadCount = (rose.dewDropMassMg / 1.35f).toInt().coerceIn(1, 7)
                val beadRadPx = ((0.70f + rose.dewDropRadiusMm * 0.92f) * d * sc).coerceIn(0.95f * d, 4.4f * d)
                val axes = FloatArray(2)
                GroveDewAndTopographicRainEngine.dewAspectAxes(rose.dewDropRadiusMm, beadRadPx, axes)
                val rxB = axes[0]
                val ryB = axes[1]
                val fallOffOffsetY = if (rose.rollOffPulseSec > 0f) (1f - rose.rollOffPulseSec) * 4.5f * d * sc else 0f
                fillPaint.shader = null
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = max(0.70f * d, beadRadPx * 0.22f)
                for (bIdx in 0 until beadCount) {
                    val az = rose.id * 1.9f + bIdx * 2.39996f
                    val dist = bloomRad * (0.28f + 0.46f * ((bIdx % 4) / 3.0f))
                    val dxPetal = projA[0] + cos(az) * dist
                    val dyPetal = projA[1] + sin(az) * dist * 0.68f + fallOffOffsetY
                    fillPaint.color = Color.argb(28, 196, 230, 242)
                    canvas.drawOval(dxPetal - rxB, dyPetal - ryB, dxPetal + rxB, dyPetal + ryB, fillPaint)
                    linePaint.color = Color.argb(112, 192, 228, 242)
                    canvas.drawOval(dxPetal - rxB, dyPetal - ryB, dxPetal + rxB, dyPetal + ryB, linePaint)
                    fillPaint.color = Color.argb(80, 228, 246, 255)
                    canvas.drawCircle(dxPetal - rxB * 0.34f, dyPetal - ryB * 0.34f, max(0.45f * d, beadRadPx * 0.16f), fillPaint)
                }
                if (showLabels && sc >= 1.15f && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
                    badgePaint.color = 0xEEB2EBF2.toInt()
                    canvas.drawText(
                        String.format(Locale.US, "Dew %.1fmg", rose.dewDropMassMg),
                        projA[0] + bloomRad * 0.6f + 4f * d,
                        projA[1] - 4f * d,
                        badgePaint,
                    )
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
        fillPaint.shader = null
    }

    fun drawSingleFallenBranch(
        canvas: Canvas,
        fb: FallenDeadwoodBranch,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        projB: FloatArray,
        mipEnabled: Boolean,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        projectFn(fb.x0, fb.y0, fb.z0, projA)
        projectFn(fb.x1, fb.y1, fb.z1, projB)
        if (projA[3] <= 0.15f || projB[3] <= 0.15f) return
        val sc = projA[2].coerceIn(0.03f, 18.0f)
        val rPx = max(0.85f, fb.initialRadiusM * (1.0f - 0.38f * fb.decayProgress) * 32f * d * sc)
        val chain = GroveTexturePack.chain(if (fb.speciesId.contains("pinus")) GroveMaterialTexture.BARK_PINE_PUZZLE else GroveMaterialTexture.BARK_MAPLE_LICHEN)
        AnatomicalFaunaRenderer.drawTexturedBarkSegment(
            canvas = canvas, sx0 = projA[0], sy0 = projA[1], sx1 = projB[0], sy1 = projB[1],
            r0Px = rPx, r1Px = rPx * 0.76f, isTrunkBase = false, barkChain = chain,
            mipLevel = 1, mipFiltering = mipEnabled, fillPaint = fillPaint, linePaint = linePaint,
        )
        if (fb.decayProgress > 0.22f) {
            linePaint.color = Color.argb((110 + (120 * fb.decayProgress).toInt()).coerceIn(90, 225), 74, 138, 68)
            linePaint.strokeWidth = max(1.0f, rPx * 0.55f)
            canvas.drawLine(projA[0], projA[1] - rPx * 0.35f, projB[0], projB[1] - rPx * 0.35f, linePaint)
        }
    }

    fun drawSingleMushroomColony(
        canvas: Canvas,
        colonySlot: Int,
        mc: MycelialMushroomColony,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        fillPaint.shader = null
        for (cIdx in 0 until mc.fruitingCapCount) {
            val decayState = MushroomFootfallAndBirdPerchSystem.capState(colonySlot, cIdx)
            if (decayState >= 1.0f) continue
            val ang = cIdx * 2.3999632f + mc.id * 0.7f
            val rr = mc.colonyRadiusM * sqrt((cIdx + 0.4f) / mc.fruitingCapCount.toFloat())
            val mx = mc.centerX + cos(ang) * rr
            val mz = mc.centerZ + sin(ang) * rr
            projectFn(mx, -999f, mz, projA)
            if (projA[3] <= 0.15f) continue
            val mLod = GroveObjectProcessPipeline.classifyDistanceLod(projA[3], 1.0f)
            val mLodBlend = GroveObjectProcessPipeline.evaluateContinuousLod(projA[3], 1.0f)
            val mFade = mLodBlend.farDetail01.coerceIn(0f, 1f)
            if (mLod == GroveDistanceLodTier.HORIZON_SILHOUETTE && mFade <= 0.02f) return
            if (mFade <= 0.02f) continue
            val sc = projA[2].coerceIn(0.03f, 18.0f)
            val baseCapR = ((0.042f + 0.046f * mc.maturity) * 32f * d * sc * (0.72f + 0.28f * mFade)).coerceAtLeast(1.0f * d)
            val isSquished = decayState > 0f
            val decompFrac = decayState.coerceIn(0f, 1f)
            val capRx = if (isSquished) baseCapR * (1.28f - 0.35f * decompFrac) else baseCapR
            val capRy = if (isSquished) baseCapR * (0.24f * (1f - 0.55f * decompFrac)) else baseCapR * 0.58f
            val stemH = if (isSquished) baseCapR * 0.18f * (1f - decompFrac) else baseCapR * 1.15f
            if (stemH > 0.6f) {
                val stA = ((if (isSquished) 0xCC else 0xFF) * mFade).toInt().coerceIn(0, 255)
                val stRgb = if (isSquished) 0x008D7B68 else 0x00EFEBE9
                linePaint.color = (stA shl 24) or stRgb
                linePaint.strokeWidth = max(0.9f, 1.15f * d * sc)
                canvas.drawLine(projA[0], projA[1], projA[0], projA[1] - stemH, linePaint)
            }
            val litCap = StewardLanternLighting.illuminateArgb(mc.capArgb, mx, 0.25f, mz, false)
            fillPaint.color = Color.argb((255f * (1f - 0.45f * decompFrac) * mFade).toInt().coerceIn(0, 255), Color.red(litCap), Color.green(litCap), Color.blue(litCap))
            canvas.drawOval(projA[0] - capRx, projA[1] - stemH - capRy, projA[0] + capRx, projA[1] - stemH + capRy, fillPaint)
        }
    }

    fun drawSingleWildRose(
        canvas: Canvas,
        rose: WildRoseBush,
        season: GroveSeason,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        projB: FloatArray,
        mipEnabled: Boolean,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        projectFn(rose.x, -998f, rose.z, projA)
        if (projA[3] <= 0.15f) return
        val rLod = GroveObjectProcessPipeline.classifyDistanceLod(projA[3], 1.0f)
        val sc = projA[2].coerceIn(0.03f, 18.0f)
        projectFn(rose.x, -999f, rose.z, projB)
        if (projB[3] > 0.15f) {
            linePaint.color = 0xFF3E7D48.toInt()
            linePaint.strokeWidth = max(1.0f, 1.6f * d * sc)
            for (c in -1..1) {
                canvas.drawLine(projB[0], projB[1], projA[0] + c * 4.5f * d * sc, projA[1], linePaint)
            }
        }
        val bloomRad = (0.19f * 32f * d * sc * (0.55f + 0.45f * season.roseBloomFactor)).coerceIn(2.0f * d, 96f * d)
        val roseChain = GroveTexturePack.chain(GroveMaterialTexture.UNDERSTORY_ROSE_PETAL_DEW)
        AnatomicalFaunaRenderer.drawBotanicalFoliageBough(
            canvas = canvas, cx = projA[0], cy = projA[1], radiusPx = bloomRad,
            seedAngleDeg = (rose.id * 37).toFloat(), foliageChain = roseChain,
            mipLevel = if (sc > 1.1f) 0 else 1, mipFiltering = mipEnabled, lodLevel = 1, paint = fillPaint,
        )
        val rLodBlend = GroveObjectProcessPipeline.evaluateContinuousLod(projA[3], 1.0f)
        val dewFade = rLodBlend.midDetail01.coerceIn(0f, 1f)
        // Dew micro-beads smoothly faded via continuous smoothstep LOD: soft outlined circles/ovals
        if (rose.dewDropMassMg > 0.12f && dewFade > 0.02f) {
            val beadCount = (rose.dewDropMassMg / 1.35f).toInt().coerceIn(1, 7)
            val beadRadPx = ((0.70f + rose.dewDropRadiusMm * 0.92f) * d * sc * (0.65f + 0.35f * dewFade)).coerceIn(0.75f * d, 4.4f * d)
            val axes = FloatArray(2)
            GroveDewAndTopographicRainEngine.dewAspectAxes(rose.dewDropRadiusMm, beadRadPx, axes)
            val rxB = axes[0]
            val ryB = axes[1]
            val fallOffOffsetY = if (rose.rollOffPulseSec > 0f) (1f - rose.rollOffPulseSec) * 4.5f * d * sc else 0f
            val bodyA = (28f * dewFade).toInt().coerceIn(0, 32)
            val rimA = (112f * dewFade).toInt().coerceIn(0, 120)
            val specA = (80f * dewFade).toInt().coerceIn(0, 88)
            fillPaint.shader = null
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = max(0.70f * d, beadRadPx * 0.22f)
            for (bIdx in 0 until beadCount) {
                val az = rose.id * 1.9f + bIdx * 2.39996f
                val dist = bloomRad * (0.28f + 0.46f * ((bIdx % 4) / 3.0f))
                val dxPetal = projA[0] + cos(az) * dist
                val dyPetal = projA[1] + sin(az) * dist * 0.68f + fallOffOffsetY
                fillPaint.color = Color.argb(bodyA, 196, 230, 242)
                canvas.drawOval(dxPetal - rxB, dyPetal - ryB, dxPetal + rxB, dyPetal + ryB, fillPaint)
                linePaint.color = Color.argb(rimA, 192, 228, 242)
                canvas.drawOval(dxPetal - rxB, dyPetal - ryB, dxPetal + rxB, dyPetal + ryB, linePaint)
                fillPaint.color = Color.argb(specA, 228, 246, 255)
                canvas.drawCircle(dxPetal - rxB * 0.34f, dyPetal - ryB * 0.34f, max(0.45f * d, beadRadPx * 0.16f), fillPaint)
            }
        }
    }

    fun drawSpatialRaindrops3D(
        canvas: Canvas,
        sky: RelativeSpaceSkyCloudSystem,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        projB: FloatArray,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (sky.raindrops.isEmpty()) return
        val rainSpr = GroveTexturePack.sprite(GroveSpriteSheetId.RAINDROPS_AND_DEW)
        fillPaint.shader = null
        linePaint.strokeCap = Paint.Cap.ROUND

        val isWinterSnow = SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow() &&
            (SenviaNoaaBiomeAndWorldManager.activeSeason == GroveSeason.WINTER_DORMANCY || sky.cloudIceFraction >= 0.35f)
        for (i in sky.raindrops.indices) {
            val rd = sky.raindrops[i]
            if (rd.splashTimerSec > 0f) {
                if (isWinterSnow) continue
                projectFn(rd.splashX, rd.splashY, rd.splashZ, projA)
                if (projA[3] > 0f) {
                    val sc = projA[2].coerceIn(0.03f, 18.0f)
                    val spHalf = (5.5f * d * sc).coerceIn(2.4f * d, 12f * d)
                    if (rainSpr != null) {
                        fillPaint.color = 0xDDFFFFFF.toInt()
                        rainSpr.drawFrame(canvas, 3, projA[0], projA[1], spHalf, spHalf, spriteRect, fillPaint)
                    } else {
                        linePaint.color = 0xAA80DEEA.toInt()
                        linePaint.strokeWidth = 1.1f * d
                        canvas.drawCircle(projA[0], projA[1], spHalf, linePaint)
                    }
                }
                continue
            }

            if (isWinterSnow) {
                val flakeScale = if (sky.snowfallIntensity != GroveSnowfallIntensity.NONE) {
                    sky.snowfallIntensity.flakeDensityScale
                } else {
                    0.75f
                }
                val windDrift = if (sky.snowfallIntensity == GroveSnowfallIntensity.BLIZZARD_STORM) 0.55f else 0.20f
                val wobbleX = sin(rd.y * 2.1f + i * 0.7f) * windDrift
                projectFn(rd.x + wobbleX, rd.y, rd.z, projA)
                if (projA[3] <= 0f) continue
                val sc = projA[2].coerceIn(0.35f, 2.0f)
                val flakeR = ((1.25f + 0.55f * rd.dropDiameterMm) * (0.85f + 0.25f * flakeScale)) * d * sc.coerceAtMost(1.65f)
                fillPaint.color = 0xECF4F9FF.toInt()
                canvas.drawCircle(projA[0], projA[1], flakeR, fillPaint)
                if (flakeScale > 1.0f && (i and 1) == 0) {
                    // Secondary drifting flurry flake during heavy snowfall / solid blizzard storm
                    projectFn(rd.x - wobbleX * 1.4f + 0.65f, (rd.y + 1.4f) % 10.0f, rd.z + 0.45f, projB)
                    if (projB[3] > 0f) {
                        canvas.drawCircle(projB[0], projB[1], flakeR * 0.78f, fillPaint)
                    }
                }
            } else {
                // Project 3D raindrop head & wind-slanted tail streak
                projectFn(rd.x, rd.y, rd.z, projA)
                projectFn(rd.x - rd.vx * 0.045f, rd.y - rd.vy * 0.045f, rd.z - rd.vz * 0.045f, projB)
                if (projA[3] <= 0f || projB[3] <= 0f) continue
                val sc = projA[2].coerceIn(0.35f, 2.0f)
                linePaint.color = 0xAA9EE5FA.toInt()
                linePaint.strokeWidth = (0.85f + 0.35f * rd.dropDiameterMm) * d * sc.coerceAtMost(1.4f)
                canvas.drawLine(projB[0], projB[1], projA[0], projA[1], linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    /**
     * Renders the articulated 13-segment bipedal Steward Character traversing Sanctuary Grove:
     * Legs with knee hinge & terrain stride footfall, torso, shoulders, hooded head, swinging arms,
     * carved Pacific Yew walking staff, warm brass traveling lantern, wind-responsive Sanctuary Cloak,
     * and cool-air breath condensation plume.
     */
    fun drawArticulatedStewardCharacter(
        canvas: Canvas,
        steward: StewardTraversalState,
        registry: GroveFieldRegistry,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        projA: FloatArray,
        projB: FloatArray,
        projC: FloatArray,
        cameraMode: GroveCameraMode,
        simTimeSec: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val fwdX = cos(steward.headingRad)
        val fwdZ = sin(steward.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX
        val speed = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
        val strideAmp = (speed / 2.2f).coerceIn(0f, 1.0f)
        val ph = steward.walkCyclePhase
        val bobY = if (strideAmp > 0.04f) abs(sin(ph)) * 0.045f * strideAmp else 0.012f * sin(simTimeSec * 1.8f)

        StewardLanternLighting.updateFromSteward(steward, simTimeSec)

        if (cameraMode == GroveCameraMode.TOP_DOWN_ORTHO) {
            projectFn(steward.x, steward.y + 0.15f, steward.z, projA)
            if (projA[3] <= 0f) return
            val sc = projA[2].coerceIn(0.45f, 6.0f)
            val cx = projA[0]
            val cy = projA[1]
            val cloakR = (8.8f * d * sc.coerceIn(0.85f, 2.8f)).coerceIn(7.5f * d, 28f * d)

            // 1) Warm radial lantern illumination pool around Steward in Top-Down Ortho
            if (StewardLanternLighting.lanternEnabled) {
                fillPaint.shader = RadialGradient(
                    cx, cy, cloakR * 3.2f,
                    intArrayOf(0x66FFD166, 0x24FFA726, 0x00000000),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(cx, cy, cloakR * 3.2f, fillPaint)
                fillPaint.shader = null
            }

            // 2) Flowing Moss-Teal Sanctuary Cloak Skirt & Gold Embroidered Shoulder Mantle
            fillPaint.color = 0xF01F585B.toInt()
            canvas.drawCircle(cx, cy, cloakR, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = SenviaUiChrome.PRIMARY_CYAN
            linePaint.strokeWidth = 1.6f * d
            canvas.drawCircle(cx, cy, cloakR, linePaint)

            projectFn(steward.x - rightX * 0.34f, steward.y + 0.9f, steward.z - rightZ * 0.34f, projB)
            projectFn(steward.x + rightX * 0.34f, steward.y + 0.9f, steward.z + rightZ * 0.34f, projC)
            linePaint.strokeCap = Paint.Cap.ROUND
            linePaint.color = 0xFF2E7478.toInt()
            linePaint.strokeWidth = cloakR * 0.65f
            canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)

            // 3) Left-Hand Carved Yew Walking Staff & Right-Hand Glowing Hex Brass Lantern
            projectFn(steward.x - rightX * 0.36f + fwdX * 0.58f, steward.y + 0.8f, steward.z - rightZ * 0.36f + fwdZ * 0.58f, projC)
            linePaint.color = 0xFFC5935A.toInt()
            linePaint.strokeWidth = max(1.8f * d, cloakR * 0.22f)
            canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)

            projectFn(steward.x + rightX * 0.38f + fwdX * 0.36f, steward.y + 1.0f, steward.z + rightZ * 0.38f + fwdZ * 0.36f, projC)
            fillPaint.color = if (StewardLanternLighting.lanternEnabled) 0xFFFFD54F.toInt() else 0xFF8D6E63.toInt()
            canvas.drawCircle(projC[0], projC[1], cloakR * 0.34f, fillPaint)

            // 4) Hooded Crown + Gold Trim Ring + Forward Heading Gaze Vector
            fillPaint.color = 0xFF163D40.toInt()
            canvas.drawCircle(cx, cy, cloakR * 0.54f, fillPaint)
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            linePaint.strokeWidth = 1.8f * d
            canvas.drawCircle(cx, cy, cloakR * 0.54f, linePaint)

            projectFn(steward.x + fwdX * 0.95f, steward.y + 0.15f, steward.z + fwdZ * 0.95f, projB)
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            linePaint.strokeWidth = 2.2f * d
            canvas.drawLine(cx, cy, projB[0], projB[1], linePaint)
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        // Pond wading ripples around Steward boots when crossing Reflecting Pond
        if (steward.wadingDepthM > 0.02f) {
            val ripSpr = GroveTexturePack.sprite(GroveSpriteSheetId.WATER_RIPPLES)
            val surfY = steward.y + steward.wadingDepthM + 0.02f
            projectFn(steward.x, surfY, steward.z, projA)
            if (projA[3] > 0f && ripSpr != null) {
                val rHalf = (14f * d * projA[2].coerceIn(0.5f, 2.0f)).coerceIn(5f * d, 30f * d)
                fillPaint.shader = null
                fillPaint.color = 0xFFFFFFFF.toInt()
                ripSpr.drawFrame(canvas, ((simTimeSec * 5.0f).toInt()) and 3, projA[0], projA[1], rHalf, rHalf * 0.62f, spriteRect, fillPaint)
            }
        }

        if (steward.isSittingForTea) {
            val pelvisY = steward.y + 0.34f
            val chestY = steward.y + 0.80f
            val headY = steward.y + 1.02f
            val sipLift = max(0f, sin(steward.teaSessionSec * 0.9f)) * 0.14f
            linePaint.strokeCap = Paint.Cap.ROUND
            fillPaint.shader = null
            // Folded seiza / cross-legged posture resting on tatami cushion
            for (side in intArrayOf(-1, 1)) {
                val kneeX = steward.x + fwdX * 0.24f + rightX * (side * 0.19f)
                val kneeZ = steward.z + fwdZ * 0.24f + rightZ * (side * 0.19f)
                val ankleX = steward.x - fwdX * 0.08f + rightX * (side * 0.09f)
                val ankleZ = steward.z - fwdZ * 0.08f + rightZ * (side * 0.09f)
                projectFn(steward.x + rightX * (side * 0.11f), pelvisY, steward.z + rightZ * (side * 0.11f), projA)
                projectFn(kneeX, steward.y + 0.13f, kneeZ, projB)
                projectFn(ankleX, steward.y + 0.07f, ankleZ, projC)
                if (projA[3] > 0f && projB[3] > 0f && projC[3] > 0f) {
                    val scL = projA[2].coerceIn(0.06f, 18.0f)
                    linePaint.color = 0xFF2B3A40.toInt()
                    linePaint.strokeWidth = max(1.4f, 0.13f * 32f * d * scL)
                    canvas.drawLine(projA[0], projA[1], projB[0], projB[1], linePaint)
                    linePaint.color = 0xFF4E3624.toInt()
                    linePaint.strokeWidth = max(1.2f, 0.11f * 32f * d * scL)
                    canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)
                }
            }
            // Resting oak walking staff horizontally beside Steward on engawa/tatami
            projectFn(steward.x - rightX * 0.42f - fwdX * 0.55f, steward.y + 0.06f, steward.z - rightZ * 0.42f - fwdZ * 0.55f, projA)
            projectFn(steward.x - rightX * 0.42f + fwdX * 0.55f, steward.y + 0.06f, steward.z - rightZ * 0.42f + fwdZ * 0.55f, projB)
            if (projA[3] > 0f && projB[3] > 0f) {
                linePaint.color = 0xFFA67B51.toInt()
                linePaint.strokeWidth = max(1.1f, 0.045f * 32f * d * projA[2].coerceIn(0.06f, 18.0f))
                canvas.drawLine(projA[0], projA[1], projB[0], projB[1], linePaint)
            }
            // Moss-teal tunic torso + bronze mantle + hood
            projectFn(steward.x, pelvisY, steward.z, projA)
            projectFn(steward.x, chestY, steward.z, projB)
            projectFn(steward.x, headY, steward.z, projC)
            if (projA[3] > 0f && projB[3] > 0f && projC[3] > 0f) {
                val scT = projB[2].coerceIn(0.06f, 18.0f)
                linePaint.color = 0xFF1F585B.toInt()
                linePaint.strokeWidth = max(3.2f, 0.36f * 32f * d * scT)
                canvas.drawLine(projA[0], projA[1], projB[0], projB[1], linePaint)
                fillPaint.color = 0xFF163D40.toInt()
                canvas.drawCircle(projC[0], projC[1], max(2.2f, 0.135f * 32f * d * scT), fillPaint)
                linePaint.color = SenviaUiChrome.ACCENT_GOLD
                linePaint.strokeWidth = 1.2f * d
                canvas.drawCircle(projC[0], projC[1], max(2.2f, 0.135f * 32f * d * scT), linePaint)
            }
            // Both forearms cradling steaming jade-green chawan matcha bowl
            val cupX = steward.x + fwdX * 0.28f
            val cupY = steward.y + 0.68f + sipLift
            val cupZ = steward.z + fwdZ * 0.28f
            for (side in intArrayOf(-1, 1)) {
                projectFn(steward.x + rightX * (side * 0.19f), chestY - 0.04f, steward.z + rightZ * (side * 0.19f), projA)
                projectFn(cupX + rightX * (side * 0.055f), cupY, cupZ + rightZ * (side * 0.055f), projB)
                if (projA[3] > 0f && projB[3] > 0f) {
                    linePaint.color = 0xFF285E61.toInt()
                    linePaint.strokeWidth = max(1.2f, 0.085f * 32f * d * projA[2].coerceIn(0.06f, 18.0f))
                    canvas.drawLine(projA[0], projA[1], projB[0], projB[1], linePaint)
                }
            }
            projectFn(cupX, cupY, cupZ, projA)
            if (projA[3] > 0f) {
                val teaObj = SenviaWorldObjectRegistry.getObject(SenviaWorldObjectRegistry.ID_SANCTUARY_TEA)
                val teaScale = (teaObj?.scaleMul ?: 1.0f).coerceIn(0.60f, 1.85f)
                val bowlCol = teaObj?.texture?.albedoArgb ?: 0xFF2D7A5C.toInt()
                val scC = projA[2].coerceIn(0.06f, 18.0f)
                val cr = max(2.0f, 0.068f * teaScale * 32f * d * scC)
                fillPaint.color = bowlCol
                canvas.drawOval(projA[0] - cr, projA[1] - cr * 0.62f, projA[0] + cr, projA[1] + cr * 0.62f, fillPaint)
                fillPaint.color = 0xFF8BC34A.toInt()
                canvas.drawOval(projA[0] - cr * 0.72f, projA[1] - cr * 0.42f, projA[0] + cr * 0.72f, projA[1] + cr * 0.15f, fillPaint)
                // Warm rising steam wisp driven live by SenviaWorldObjectRegistry Tea thermodynamics!
                val steam01 = SenviaWorldObjectRegistry.teaSteamFactor01()
                if (steam01 > 0.08f) {
                    val stOff = sin(simTimeSec * 2.8f) * cr * 0.45f
                    val stAlpha = (steam01 * 185f).roundToInt().coerceIn(22, 185)
                    linePaint.color = (stAlpha shl 24) or 0x00F1F5F9
                    linePaint.strokeWidth = max(0.8f, 1.1f * d)
                    canvas.drawLine(
                        projA[0],
                        projA[1] - cr * 0.6f,
                        projA[0] + stOff,
                        projA[1] - cr * (1.2f + 1.4f * steam01),
                        linePaint,
                    )
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
            return
        }

        val pelvisX = steward.x
        val pelvisY = steward.y + 0.91f + bobY
        val pelvisZ = steward.z

        val chestX = steward.x + fwdX * (0.04f * strideAmp)
        val chestY = steward.y + 1.40f + bobY
        val chestZ = steward.z + fwdZ * (0.04f * strideAmp)

        val headX = chestX + fwdX * 0.03f
        val headY = steward.y + 1.62f + bobY
        val headZ = chestZ + fwdZ * 0.03f

        linePaint.strokeCap = Paint.Cap.ROUND
        fillPaint.shader = null

        // 1) Articulated Left & Right Legs (Hip -> Hinged Knee -> Terrain-Contact Boot!)
        for (side in intArrayOf(-1, 1)) {
            val legPhase = if (side == -1) ph else (ph + PI.toFloat())
            val swing = sin(legPhase) * 0.36f * strideAmp
            val lift = max(0f, cos(legPhase)) * 0.14f * strideAmp

            val hipX = pelvisX + rightX * (side * 0.11f)
            val hipY = pelvisY
            val hipZ = pelvisZ + rightZ * (side * 0.11f)

            val kneeX = hipX + fwdX * (swing * 0.52f + 0.05f)
            val kneeY = steward.y + 0.46f + lift * 0.65f + bobY * 0.5f
            val kneeZ = hipZ + fwdZ * (swing * 0.52f + 0.05f)

            val footX = hipX + fwdX * swing
            val footZ = hipZ + fwdZ * swing
            val footGroundY = registry.terrainHeightAt(footX, footZ)
            val footY = max(footGroundY, steward.y) + lift

            projectFn(hipX, hipY, hipZ, projA)
            projectFn(kneeX, kneeY, kneeZ, projB)
            projectFn(footX, footY, footZ, projC)
            if (projA[3] > 0f && projB[3] > 0f && projC[3] > 0f) {
                val sc = projA[2].coerceIn(0.12f, 12.0f)
                linePaint.color = 0xFF2B3A40.toInt()
                linePaint.strokeWidth = max(1.4f, 0.12f * 32f * d * sc)
                canvas.drawLine(projA[0], projA[1], projB[0], projB[1], linePaint)
                linePaint.strokeWidth = max(1.2f, 0.10f * 32f * d * sc)
                canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)

                projectFn(footX + fwdX * 0.16f, footY + 0.025f, footZ + fwdZ * 0.16f, projA)
                if (projA[3] > 0f) {
                    linePaint.color = 0xFF4E3624.toInt()
                    linePaint.strokeWidth = max(1.3f, 0.105f * 32f * d * sc)
                    canvas.drawLine(projC[0], projC[1], projA[0], projA[1], linePaint)
                }
            }
        }

        // 2) Body-Clinging Weathered Moss-Teal Sanctuary Cloak (anchored behind shoulders, wind forward-clamped so zero body clipping!)
        val gx = (steward.x / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
        val gz = (steward.z / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
        val windU = registry.uAir[registry.idx3D(gx, 2, gz)]
        val windW = registry.wAir[registry.idx3D(gx, 2, gz)]
        val stormGust = GroveStormWindAndRainEngine.stormIntensity01
        val windFwdRaw = windU * fwdX + windW * fwdZ
        val windLatRaw = windU * rightX + windW * rightZ
        val windBackPush = (-windFwdRaw).coerceIn(0f, 1.2f) * (0.06f + 0.05f * stormGust)
        val windLatPush = windLatRaw.coerceIn(-1.2f, 1.2f) * (0.045f + 0.035f * stormGust)
        val billowBack = 0.22f + 0.11f * strideAmp + windBackPush
        val cloakFlutter = (0.018f + 0.055f * stormGust) * sin(simTimeSec * (5.2f + 6.5f * stormGust))

        val shLx = chestX - fwdX * 0.105f - rightX * 0.195f
        val shLz = chestZ - fwdZ * 0.105f - rightZ * 0.195f
        val shRx = chestX - fwdX * 0.105f + rightX * 0.195f
        val shRz = chestZ - fwdZ * 0.105f + rightZ * 0.195f
        val hemLx = pelvisX - fwdX * billowBack - rightX * (0.235f + cloakFlutter * 0.4f - windLatPush)
        val hemLz = pelvisZ - fwdZ * billowBack - rightZ * (0.235f + cloakFlutter * 0.4f - windLatPush)
        val hemRx = pelvisX - fwdX * billowBack + rightX * (0.235f + cloakFlutter + windLatPush)
        val hemRz = pelvisZ - fwdZ * billowBack + rightZ * (0.235f + cloakFlutter + windLatPush)
        val hemY = steward.y + 0.44f + bobY * 0.35f + stormGust * 0.05f

        // Evaluate torso center camera depth so arms, staff & lantern behind the cloak draw BEFORE the cloak (zero x-ray bleed-through!)
        projectFn(chestX, chestY - 0.18f, chestZ, projB)
        val torsoCenterDepth = projB[3]

        fun drawStewardArmAndHeldGear(side: Int, drawBehindCloakPass: Boolean) {
            val armSwing = sin(ph + (if (side == -1) PI.toFloat() else 0f)) * 0.24f * strideAmp
            val shX = chestX + rightX * (side * 0.19f)
            val shZ = chestZ + rightZ * (side * 0.19f)
            // Offset lateral clearance so staff & lantern hang naturally outside the cloak hem
            val latOut = side * 0.10f
            val elbowX = shX + rightX * latOut + fwdX * (armSwing * 0.5f + 0.08f)
            val elbowY = chestY - 0.24f
            val elbowZ = shZ + rightZ * latOut + fwdZ * (armSwing * 0.5f + 0.08f)

            val handLat = if (side == 1) 0.09f else 0.04f
            val handFwd = if (side == 1) (0.24f + armSwing * 0.45f) else (0.16f + armSwing * 0.6f)
            val handX = elbowX + rightX * (side * handLat) + fwdX * handFwd
            val handY = chestY - 0.40f + (if (side == 1) 0.10f else 0.0f)
            val handZ = elbowZ + rightZ * (side * handLat) + fwdZ * handFwd

            projectFn(shX, chestY - 0.03f, shZ, projA)
            projectFn(elbowX, elbowY, elbowZ, projB)
            projectFn(handX, handY, handZ, projC)
            if (projA[3] <= 0f || projB[3] <= 0f || projC[3] <= 0f) return

            val gearDepth = max(projB[3], projC[3])
            // Any arm/staff/lantern whose depth is >= torsoCenterDepth - 0.06m lies in front of the Steward's chest
            // when viewed from behind the Steward's back -> MUST render in the behind-cloak pass so the solid cloak occludes it!
            val isBehindTorso = gearDepth >= (torsoCenterDepth - 0.06f)
            if (isBehindTorso != drawBehindCloakPass) return
            // Also skip if occluded by a closer external solid wall/pillar/trunk!
            if (GroveSceneDepthBuffer.isOccluded(projC[0], projC[1], projC[3], 0.32f)) return

            val sc = projA[2].coerceIn(0.12f, 12.0f)
            // Keep Steward sleeve natural (no over-bright lantern wash!)
            linePaint.color = 0xFF285E61.toInt()
            linePaint.strokeWidth = max(1.1f, 0.092f * 32f * d * sc)
            canvas.drawLine(projA[0], projA[1], projB[0], projB[1], linePaint)
            canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)

            if (side == -1) {
                val staffTipX = handX + fwdX * 0.12f - rightX * 0.04f
                val staffTipZ = handZ + fwdZ * 0.12f - rightZ * 0.04f
                val staffBaseY = registry.terrainHeightAt(staffTipX, staffTipZ)
                projectFn(staffTipX, staffBaseY, staffTipZ, projA)
                projectFn(handX - fwdX * 0.05f - rightX * 0.03f, handY + 0.42f, handZ - fwdZ * 0.05f - rightZ * 0.03f, projB)
                if (projA[3] > 0f && projB[3] > 0f) {
                    linePaint.color = 0xFFA67B51.toInt()
                    linePaint.strokeWidth = max(0.95f, 0.048f * 32f * d * sc)
                    canvas.drawLine(projA[0], projA[1], projB[0], projB[1], linePaint)
                    GrovePiTessellationMath.drawHexBrassLanternAndStaffFinial(
                        canvas, projB[0], projB[1], -999f, -999f, sc, d, fillPaint, linePaint,
                    )
                }
            } else if (SanctuaryStewardshipQuestEngine.hasBrassLantern || StewardLanternLighting.lanternEnabled) {
                // Wind-tilted swinging handheld brass lantern (only once found in Sanctuary!)
                val swingWorldX = handX + windU * (0.022f + 0.020f * stormGust) + 0.015f * stormGust * sin(simTimeSec * 8.2f)
                val swingWorldZ = handZ + windW * (0.022f + 0.020f * stormGust) + 0.015f * stormGust * cos(simTimeSec * 7.6f)
                projectFn(swingWorldX, handY - 0.11f + 0.03f * stormGust, swingWorldZ, projA)
                val lx = if (projA[3] > 0f) projA[0] else projC[0]
                val ly = if (projA[3] > 0f) projA[1] else (projC[1] + 0.12f * 32f * d * sc)
                // Controlled compact lantern aura ONLY when in front of the Steward (never shining through or blowing out Steward!)
                if (StewardLanternLighting.lanternEnabled && !drawBehindCloakPass) {
                    val glowR = (0.48f * 32f * d * sc).coerceIn(7f * d, 50f * d)
                    fillPaint.shader = RadialGradient(
                        lx, ly, glowR,
                        intArrayOf(0x46FFE082, 0x18FFA726, 0x00000000),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(lx, ly, glowR, fillPaint)
                    fillPaint.shader = null
                }
                GrovePiTessellationMath.drawHexBrassLanternAndStaffFinial(
                    canvas, -999f, -999f, lx, ly, sc, d, fillPaint, linePaint,
                )
            }
        }

        // Pass 3A: Draw any arm/staff/lantern that lies FARTHER than the Steward's torso BEFORE the cloak!
        drawStewardArmAndHeldGear(-1, drawBehindCloakPass = true)
        drawStewardArmAndHeldGear(1, drawBehindCloakPass = true)

        // Pass 3B: Draw the Steward's solid Cloak, Mantle & Satchel (occluding anything behind the Steward's back!)
        projectFn(shLx, chestY, shLz, projA)
        val sc = projA[2].coerceIn(0.12f, 12.0f)
        if (sc > 0f) {
            GrovePiTessellationMath.drawTriangulatedStewardCloakAndGear(
                canvas = canvas,
                shLx = shLx,
                shRx = shRx,
                chestY = chestY,
                shLz = shLz,
                shRz = shRz,
                hemLx = hemLx,
                hemRx = hemRx,
                hemY = hemY,
                hemLz = hemLz,
                hemRz = hemRz,
                simTimeSec = simTimeSec,
                strideAmp = strideAmp,
                d = d,
                projector = projectFn,
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
            // Subtle warm rim glaze strictly on the right outer edge of the cloak (zero blowout!)
            if (StewardLanternLighting.lanternEnabled) {
                projectFn(shRx, chestY - 0.14f, shRz, projB)
                projectFn(hemRx, hemY + 0.08f, hemRz, projC)
                if (projB[3] > 0f && projC[3] > 0f) {
                    linePaint.color = 0x38FFD180
                    linePaint.strokeWidth = max(1.0f, 0.030f * 32f * d * sc)
                    canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)
                }
            }
            // Write Steward torso into 2D Z-buffer so background sprites don't draw over the Steward!
            projectFn(chestX, chestY - 0.25f, chestZ, projB)
            if (projB[3] > 0.2f) {
                GroveSceneDepthBuffer.writeSolidScreenCircle(projB[0], projB[1], 0.24f * 32f * d * sc, projB[3])
            }
        }

        // Pass 3B-Cargo: Rope-strapped back-carried Wood Logs & Cut Basalt Stones + Cross-Chest Harness Straps (SW mirror of GL!)
        val swCarriedWood = SanctuaryStewardshipQuestEngine.carriedWoodLogs.coerceIn(0, 12)
        val swCarriedStone = SanctuaryStewardshipQuestEngine.carriedCutStones.coerceIn(0, 12)
        if (swCarriedWood > 0 || swCarriedStone > 0) {
            val packBack = 0.24f + 0.025f * strideAmp
            val packX = chestX - fwdX * packBack
            val packY = steward.y + 1.16f + bobY * 0.85f
            val packZ = chestZ - fwdZ * packBack
            projectFn(packX, packY, packZ, projA)
            if (projA[3] > 0f) {
                val scP = projA[2].coerceIn(0.12f, 12.0f)
                val viewingBack = projA[3] <= (torsoCenterDepth + 0.04f)
                if (viewingBack) {
                    // Draw carried wood logs & cut basalt stones strapped across the Steward's back
                    if (swCarriedWood > 0) {
                        val visLogs = swCarriedWood.coerceAtMost(4)
                        for (li in 0 until visLogs) {
                            val ly = packY + 0.05f + (li / 2) * 0.085f + (if (swCarriedStone > 0) 0.05f else 0f)
                            val lxC = packX - fwdX * (0.04f + (li % 2) * 0.06f)
                            val lzC = packZ - fwdZ * (0.04f + (li % 2) * 0.06f)
                            projectFn(lxC - rightX * 0.28f, ly - 0.015f, lzC - rightZ * 0.28f, projB)
                            projectFn(lxC + rightX * 0.28f, ly + 0.015f, lzC + rightZ * 0.28f, projC)
                            if (projB[3] > 0f && projC[3] > 0f) {
                                linePaint.color = 0xFF7C4D2B.toInt()
                                linePaint.strokeWidth = max(2.0f, 0.085f * 32f * d * scP)
                                canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)
                                fillPaint.color = 0xFFE6C896.toInt()
                                val capR = max(1.3f, 0.038f * 32f * d * scP)
                                canvas.drawCircle(projB[0], projB[1], capR, fillPaint)
                                canvas.drawCircle(projC[0], projC[1], capR, fillPaint)
                            }
                        }
                    }
                    if (swCarriedStone > 0) {
                        val visStones = swCarriedStone.coerceAtMost(4)
                        val stoneBaseY = packY - (if (swCarriedWood > 0) 0.11f else 0.01f)
                        for (si in 0 until visStones) {
                            val sxOff = (if ((si % 2) == 0) -0.07f else 0.07f) * (if (visStones == 1) 0f else 1f)
                            val syOff = (si / 2) * 0.08f - 0.02f
                            projectFn(packX - fwdX * 0.07f + rightX * sxOff, stoneBaseY + syOff, packZ - fwdZ * 0.07f + rightZ * sxOff, projB)
                            if (projB[3] > 0f) {
                                fillPaint.color = if ((si and 1) == 0) 0xFF64748B.toInt() else 0xFF475569.toInt()
                                canvas.drawCircle(projB[0], projB[1], max(2.2f, 0.062f * 32f * d * scP), fillPaint)
                            }
                        }
                    }
                    // Braided hemp rope lashings wrapping over shoulders & criss-crossing the cargo bundle
                    linePaint.color = 0xFFC8A97E.toInt()
                    linePaint.strokeWidth = max(1.1f, 0.028f * 32f * d * scP)
                    projectFn(shLx, chestY, shLz, projB)
                    projectFn(packX + rightX * 0.15f, packY - 0.12f, packZ + rightZ * 0.15f, projC)
                    if (projB[3] > 0f && projC[3] > 0f) canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)
                    projectFn(shRx, chestY, shRz, projB)
                    projectFn(packX - rightX * 0.15f, packY - 0.12f, packZ - rightZ * 0.15f, projC)
                    if (projB[3] > 0f && projC[3] > 0f) canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)
                } else {
                    // Viewed from the front: draw the diagonal cross-chest leather/rope X-harness straps!
                    linePaint.color = 0xFF6B4423.toInt()
                    linePaint.strokeWidth = max(1.2f, 0.032f * 32f * d * scP)
                    projectFn(chestX + fwdX * 0.15f - rightX * 0.14f, chestY - 0.02f, chestZ + fwdZ * 0.15f - rightZ * 0.14f, projB)
                    projectFn(pelvisX + fwdX * 0.14f + rightX * 0.14f, pelvisY + 0.12f, pelvisZ + fwdZ * 0.14f + rightZ * 0.14f, projC)
                    if (projB[3] > 0f && projC[3] > 0f) canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)
                    projectFn(chestX + fwdX * 0.15f + rightX * 0.14f, chestY - 0.02f, chestZ + fwdZ * 0.15f + rightZ * 0.14f, projB)
                    projectFn(pelvisX + fwdX * 0.14f - rightX * 0.14f, pelvisY + 0.12f, pelvisZ + fwdZ * 0.14f - rightZ * 0.14f, projC)
                    if (projB[3] > 0f && projC[3] > 0f) canvas.drawLine(projB[0], projB[1], projC[0], projC[1], linePaint)
                }
            }
        }

        // Pass 3C: Draw any arm/staff/lantern that lies CLOSER to the camera than the Steward's torso AFTER the cloak!
        drawStewardArmAndHeldGear(-1, drawBehindCloakPass = false)
        drawStewardArmAndHeldGear(1, drawBehindCloakPass = false)

        projectFn(headX, headY, headZ, projA)
        if (projA[3] > 0f) {
            val sc = projA[2].coerceIn(0.12f, 12.0f)
            val headRadPx = max(2.2f, 0.115f * 32f * d * sc)
            fillPaint.color = 0xFF1A4345.toInt()
            canvas.drawCircle(projA[0], projA[1], headRadPx, fillPaint)
            linePaint.color = 0xFFE6C88A.toInt()
            linePaint.strokeWidth = max(0.9f, 0.032f * 32f * d * sc)
            canvas.drawCircle(projA[0], projA[1], headRadPx, linePaint)

            // Cool-air exhaled breath vapor plume when local air < 17.8 C
            val localAirC = registry.tempAirC[registry.idx3D(gx, 3, gz)]
            val breathPhase = (simTimeSec * 0.55f) % 1.0f
            if (localAirC < 17.8f && breathPhase < 0.58f) {
                val bDist = 0.12f + breathPhase * 0.34f
                projectFn(headX + fwdX * bDist, headY + 0.02f + breathPhase * 0.10f, headZ + fwdZ * bDist, projB)
                if (projB[3] > 0f) {
                    val bAlpha = ((1.0f - breathPhase / 0.58f) * 105f).toInt().coerceIn(15, 110)
                    fillPaint.color = Color.argb(bAlpha, 224, 244, 250)
                    canvas.drawCircle(projB[0], projB[1], (2.2f + breathPhase * 4.5f) * d * sc, fillPaint)
                }
            }
        }
        // When Steward wades in the Reflecting Pond, stand on solid benthic ground (`steward.y = terrainHeightAt`)
        // and render the translucent 3D water surface plane over submerged boots/calves `[syWater .. syGround]`!
        if (steward.wadingDepthM > 0.018f) {
            GroveCornerLockedGroundAndParticulates.drawWadingWaterSubmersionOverlay(
                canvas = canvas,
                worldX = steward.x,
                groundY = steward.y,
                worldZ = steward.z,
                waterDepthM = steward.wadingDepthM,
                bodyRadiusM = 0.25f,
                simTimeSec = simTimeSec,
                d = d,
                projector = projectFn,
                fillPaint = fillPaint,
                linePaint = linePaint,
            )
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}
