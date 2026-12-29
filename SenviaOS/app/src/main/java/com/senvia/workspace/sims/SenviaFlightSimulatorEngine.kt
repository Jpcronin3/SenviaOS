package com.senvia.workspace.sims

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.senvia.workspace.grove.GroveCelestialNightSkyAndLunarPhases
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.grove.SenviaCelestialBackdropCompositor
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.grove.SimProceduralSoundEngine
import com.senvia.workspace.grove.SynodicMoonPhasePreset
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class FlightCameraMode(val label: String) {
    CHASE_3D("Chase 3D"),
    COCKPIT_HUD("Cockpit HUD"),
    WING_VIEW("Wing Cam");

    fun nextMode(): FlightCameraMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

enum class FlightAutopilotMode(val label: String) {
    FREE_STICK("Manual Yoke"),
    CRUISE_LEVEL_TRIM("Cruise Trim"),
    CLIMB_ABOVE_CLOUDS("Climb > Clouds");

    fun nextMode(): FlightAutopilotMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

class CelestialStarEntry(
    val dirX: Float,
    val dirY: Float,
    val dirZ: Float,
    val magnitude: Float,
    val spectralRgb: Int,
    val starName: String,
    val twinklePhase: Float,
)

class VolumetricCloudCluster(
    val index: Int,
    var relX: Float,
    var baseY: Float,
    var relZ: Float,
    val radiusH: Float,
    val thicknessV: Float,
    val morphology: VolumetricCloudMorphology,
    var opticalDensity01: Float,
    val seedPhase: Float,
) {
    // Live Two-Way Jet-Wake Aerodynamic Perturbation State (momentum advection, vortex tunnel parting & swirl!)
    var wakeParting01: Float = 0f
    var wakeSwirlRad: Float = 0f
    var wakeVelX: Float = 0f
    var wakeVelY: Float = 0f
    var wakeVelZ: Float = 0f
    var wakeAxisScreenX: Float = 0f
    // 3D Jet-Cleave Trajectory Axis, Airfoil Bank Plane & Physical Cloud Density / Forward Wake Drag State!
    var cutFwdX: Float = 0f
    var cutFwdY: Float = 0f
    var cutFwdZ: Float = -1f
    var cutOffsetRelX: Float = 0f
    var cutOffsetRelZ: Float = 0f
    var cutBankRollRad: Float = 0f
    // Physical condensed liquid-water/ice fog density [kg/m^3] & density differential relative to ambient ISA air [kg/m^3]
    var liquidWaterDensityKgM3: Float = (0.00025f + 0.0024f * opticalDensity01)
    var atmDensityDiffKgM3: Float = 0.0f
    // Aerodynamic Airfoil-Dragged Fog Plume (entrained cloud vapor pulled forward along the aircraft's flight vector!)
    var draggedFogMass01: Float = 0f
    var dragDispX: Float = 0f
    var dragDispY: Float = 0f
    var dragDispZ: Float = 0f
    var dragVelX: Float = 0f
    var dragVelY: Float = 0f
    var dragVelZ: Float = 0f

    val isHighCirrus: Boolean
        get() = morphology == VolumetricCloudMorphology.WISPY_CIRRUS
}

class FlightDepthDrawItem {
    var kind: Int = 0 // 0 = cloud cluster, 1 = active aircraft/parachute, 2 = departed ghost jet, 3 = AI bandit fighter
    var index: Int = 0
    var depthM: Float = 0f
}

/**
 * 6-DOF Fixed-Wing 3D Flight Simulator Engine with Multi-Deck Volumetric Clouds & 24h Day/Night Celestial Starfield.
 *
 * Highlights:
 *   - Fly below shaded cloud bases (`< 820 m`), climb *through* swirling 3D cloud volumes with rushing vapor
 *     streaks, Mie solar/lunar halo & convective turbulence (`820..1,420 m`), and break out *above* a sunlit
 *     or moonlit endless sea of cumulus cloud tops (`> 1,420 m`) beneath high cirrus ribbons (`3,400 m`)!
 *   - Continuous 24-hour Day / Golden Twilight / Deep Night sky with 360 3D inertial stars (22 named navigation
 *     stars & constellation sight-lines + inclined Milky Way star-cloud band + orbiting Moon illuminating the cloud sea!).
 *   - Driven by `PredictiveCalculationScheduler` + `SenviaSimulatorConfig` (configurable FPS & 5-tier LOD).
 */
class SenviaFlightSimulatorEngine {

    companion object {
        const val GRAVITY_SI: Float = 9.80665f
        const val CLOUD_BASE_ALT_M: Float = 820.0f   // ~2,690 ft
        const val CLOUD_TOP_ALT_M: Float = 1420.0f   // ~4,660 ft
        const val CIRRUS_DECK_ALT_M: Float = 3400.0f // ~11,155 ft
        const val CLOUD_WRAP_SPAN_M: Float = 6400.0f
        const val HALF_CLOUD_SPAN_M: Float = 3200.0f
        const val MAX_CLOUDS: Int = 108
        const val MAX_STARS: Int = 360

        private const val AIRCRAFT_MASS_KG: Float = 2650.0f
        private const val WING_AREA_M2: Float = 17.4f
        private const val ASPECT_RATIO: Float = 7.8f
        private const val MAX_STATIC_THRUST_N: Float = 19500.0f
        private const val TANDEM_LEGACY_LEGEND: String = "L-YOKE (▲DIVE ▼LIFT) | R-YOKE (▲▼ROLL ◄►RUD)"
    }

    // 6-DOF World Position [m] & Velocity [m/s] (+X = East, +Y = Altitude Up, +Z = South)
    var posX: Float = 0.0f
    var posY: Float = 690.0f // Start just below the cloud base ready to climb through and above the clouds!
    var posZ: Float = 0.0f

    // C^1 Interpolated render position & orthonormal orientation basis for jitter-free high-FPS display
    var renderPosX: Float = 0.0f
    var renderPosY: Float = 690.0f
    var renderPosZ: Float = 0.0f
    var renderFwdX: Float = 0.0f; private set
    var renderFwdY: Float = 0.045f; private set
    var renderFwdZ: Float = -0.999f; private set
    var renderRightX: Float = 1.0f; private set
    var renderRightY: Float = 0.0f; private set
    var renderRightZ: Float = 0.0f; private set
    var renderUpX: Float = 0.0f; private set
    var renderUpY: Float = 0.999f; private set
    var renderUpZ: Float = 0.045f; private set

    private var prevPosX: Float = 0.0f
    private var prevPosY: Float = 690.0f
    private var prevPosZ: Float = 0.0f
    private var prevFwdX: Float = 0.0f
    private var prevFwdY: Float = 0.045f
    private var prevFwdZ: Float = -0.999f
    private var prevRightX: Float = 1.0f
    private var prevRightY: Float = 0.0f
    private var prevRightZ: Float = 0.0f
    private var prevUpX: Float = 0.0f
    private var prevUpY: Float = 0.999f
    private var prevUpZ: Float = 0.045f
    private var lastFrameDtSec: Float = 0.016f
    private var camSmoothedFwdX: Float = 0.0f
    private var camSmoothedFwdY: Float = 0.045f
    private var camSmoothedFwdZ: Float = -0.999f
    private var camSmoothedUpX: Float = 0.0f
    private var camSmoothedUpY: Float = 0.999f
    private var camSmoothedUpZ: Float = 0.045f
    private var camBasisInitialized: Boolean = false

    var velX: Float = 0.0f
    var velY: Float = 3.5f
    var velZ: Float = -78.0f // Flying North (-Z)

    // Orthonormal SO(3) Aircraft Body Frame: Fwd, Right, Up
    var fwdX: Float = 0.0f; var fwdY: Float = 0.045f; var fwdZ: Float = -0.999f
    var rightX: Float = 1.0f; var rightY: Float = 0.0f; var rightZ: Float = 0.0f
    var upX: Float = 0.0f; var upY: Float = 0.999f; var upZ: Float = 0.045f

    // Angular rates in body frame [rad/s]
    var pitchRateRadSec: Float = 0.0f
    var rollRateRadSec: Float = 0.0f
    var yawRateRadSec: Float = 0.0f

    // Pilot Twin-Thumb Coupled Cockpit Controls, Differential Twin-Jet Engines, Rudder, Fluid & Eject/Parachute!
    var yokeRollInput: Float = 0.0f    // -1 (left bank) .. +1 (right bank) — relative vertical thumb wheel rotation!
    var yokePitchInput: Float = 0.0f   // -1 (both thumbs UP = dive) .. +1 (both thumbs DOWN = lift/climb)!
    var rudderInput: Float = 0.0f      // -1 (both thumbs shift LEFT) .. +1 (both thumbs shift RIGHT)!
    var throttle01: Float = 0.76f      // Master baseline jet throttle 0..1
    var leftJetThrust01: Float = 0.76f
        private set
    var rightJetThrust01: Float = 0.76f
        private set
    var symmetricThumbThrustBias: Float = 0.0f
    var flapShiftInput: Float = 0.0f            // -1..+1 differential flap/flaperon shift (one side UP, one side DOWN)
    var throttleShiftRightInput: Float = 0.0f   // +1 when both pads LEFT -> throttle shifts RIGHT; -1 when both pads RIGHT -> throttle shifts LEFT
    var flapsDeployed: Boolean = false
    var flapDeflection01: Float = 0.0f
    var showAirfoilStreamlines: Boolean = true
    var showFluidStreamlines: Boolean = false
    var autopilotMode: FlightAutopilotMode = FlightAutopilotMode.CLIMB_ABOVE_CLOUDS
    var cameraMode: FlightCameraMode = FlightCameraMode.CHASE_3D
    var cleanViewMode: Boolean = true
    fun flowToggleLabel(): String = if (showAirfoilStreamlines || showFluidStreamlines) "〰 Flow: ON" else "〰 Flow: OFF"
    var showConstellations: Boolean = true
    var showPiTessellationWire: Boolean = false

    val fluidSolver = FlightAtmosphericFluidSolver()
    val ejectSystem = FlightEjectParachuteSystem()
    val dogfightSystem = FlightDogfightAndMissionSystem()

    // Flight Instrument Readouts
    var airspeedMps: Float = 78.0f; private set
    var verticalSpeedMps: Float = 3.5f; private set
    var angleOfAttackRad: Float = 0.04f; private set
    var pitchDeg: Float = 3.0f; private set
    var bankRollDeg: Float = 0.0f; private set
    var headingCompassDeg: Float = 0.0f; private set
    var gLoadFactor: Float = 1.0f; private set
    var airDensityKgM3: Float = 1.14f; private set
    var outsideAirTempC: Float = 10.5f; private set
    var machNumber: Float = 0.23f; private set
    var groundEffectFactor01: Float = 0.0f; private set
    var machVaporCone01: Float = 0.0f; private set
    var flightMapExpanded: Boolean = false
    var stallWarningActive: Boolean = false; private set

    // Cloud Immersion & Diurnal / Celestial State
    var inCloudImmersion01: Float = 0.0f; private set
    var viewportCloudFog01: Float = 0.0f; private set
    var playerJetCloudHide01: Float = 0.0f; private set

    /**
     * Integrates optical vapor density along world segment A -> B through active volumetric cloud clusters.
     * Used to smoothly fog & hide player/bandit/peer jet models inside or behind dense cloud decks.
     */
    fun computeCloudSegmentOcclusion01(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Float {
        var tau = 0.0f
        val samples = 4
        for (s in 1..samples) {
            val u = s.toFloat() / (samples + 1).toFloat()
            val px = ax + (bx - ax) * u
            val py = ay + (by - ay) * u
            val pz = az + (bz - az) * u
            for (ci in 0 until cloudPool.size) {
                val c = cloudPool[ci]
                val cxW = renderPosX + wrapSignedCloudCoord(c.relX - renderPosX)
                val czW = renderPosZ + wrapSignedCloudCoord(c.relZ - renderPosZ)
                val cyW = c.baseY + c.thicknessV * 0.35f
                val dx = (px - cxW) / c.radiusH.coerceAtLeast(18f)
                val dz = (pz - czW) / c.radiusH.coerceAtLeast(18f)
                val dy = (py - cyW) / (c.thicknessV * 0.72f).coerceAtLeast(14f)
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < 1.15f) {
                    tau += (1.15f - d2) * (0.48f + 0.55f * c.opticalDensity01)
                }
            }
        }
        return (1.0f - exp(-tau * 1.18f)).coerceIn(0.0f, 1.0f)
    }
    var aboveCloudFraction01: Float = 0.0f; private set
    var localClockHours: Float = 17.15f // Golden late-afternoon approaching twilight/stars (or user-cycled!)
    var diurnalAutoCycle: Boolean = true
    var timeRateHoursPerSec: Float = 0.055f // Smooth live day -> sunset -> starry night -> dawn cycle!
    var simTimeSec: Float = 0.0f; private set

    var sunDirX: Float = -0.65f; private set
    var sunDirY: Float = 0.22f; private set
    var sunDirZ: Float = 0.72f; private set
    var sunElevationDeg: Float = 12.8f; private set
    var moonDirX: Float = 0.58f; private set
    var moonDirY: Float = 0.52f; private set
    var moonDirZ: Float = -0.62f; private set
    @Volatile var skySnapshot: com.senvia.workspace.sky.SenviaSkyEphemeris.Snapshot? = null
        private set
    private var lastSnapClockHours: Float = -99f
    var starVisibility01: Float = 0.0f; private set
    var skyZenithArgb: Int = 0xFF0E3468.toInt(); private set
    var skyHorizonArgb: Int = 0xFFD98A4E.toInt(); private set

    // Camera Matrix for Current Frame
    var camEyeX: Float = 0f; private set
    var camEyeY: Float = 700f; private set
    var camEyeZ: Float = 20f; private set
    var camFwdX: Float = 0f; private set
    var camFwdY: Float = 0f; private set
    var camFwdZ: Float = -1f; private set
    var camRightX: Float = 1f; private set
    var camRightY: Float = 0f; private set
    var camRightZ: Float = 0f; private set
    var camUpX: Float = 0f; private set
    var camUpY: Float = 1f; private set
    var camUpZ: Float = 0f; private set
    var freeLookYawOffsetRad: Float = 0f
    var freeLookPitchOffsetRad: Float = 0f
    var freeLookDragActive: Boolean = false
    private var smoothYokeRoll: Float = 0f
    private var smoothYokePitch: Float = 0f
    private var smoothRudderInput: Float = 0f
    private var smoothThrottle01: Float = 0.76f

    val stars = ArrayList<CelestialStarEntry>(MAX_STARS)
    val constellationPairs = ArrayList<IntArray>(28)
    val cloudPool = ArrayList<VolumetricCloudCluster>(MAX_CLOUDS)

    enum class FlightWeatherPreset(val label: String) {
        NOAA_SYNC("Weather: NOAA History→Forecast"),
        CLEAR_SKIES("Weather: Clear Skies"),
        RAIN_SHOWER("Weather: Rain Shower"),
        STORM_GALE_LIGHTNING("Weather: Storm Gale + Lightning"),
        LIGHT_SNOW("Weather: Light Snowfall"),
        BLIZZARD_STORM("Weather: Solid Snow Blizzard");

        fun nextPreset(): FlightWeatherPreset {
            val all = values()
            return all[(ordinal + 1) % all.size]
        }
    }

    var weatherPreset: FlightWeatherPreset = FlightWeatherPreset.NOAA_SYNC
    var flightCloudCover01: Float = 0.44f
        private set
    var flightPrecipIntensity01: Float = 0.0f
        private set
    var flightIsSnowing: Boolean = false
        private set
    var flightSnowAccum01: Float = 0.0f
        private set
    var flightStormGale01: Float = 0.0f
        private set
    var flightLightningFlash01: Float = 0.0f
        private set
    var flightBoltAlpha01: Float = 0.0f
        private set
    val flightBoltWorldX = FloatArray(9)
    val flightBoltWorldY = FloatArray(9)
    val flightBoltWorldZ = FloatArray(9)
    var flightWeatherSummary: String = "NOAA Sync"
        private set
    // Stage 131: Wing Icing, De-Ice Heater, Low-Altitude Turbulence & Above-Cloud Clear-Air Separation
    var wingIceAccum01: Float = 0.0f
        private set
    var canopyFrost01: Float = 0.0f
        private set
    var pitotIce01: Float = 0.0f
        private set
    var deIceBootPulse01: Float = 0.0f
        private set
    var wingDeIceEnabled: Boolean = false
    var lowAltTurbulence01: Float = 0.0f
        private set
    var aboveStormCloudDeck01: Float = 0.0f
        private set

    fun restoreWingIceAccum01(value: Float) {
        wingIceAccum01 = value.coerceIn(0.0f, 1.0f)
    }

    fun toggleWingDeIce(): Boolean {
        wingDeIceEnabled = !wingDeIceEnabled
        return wingDeIceEnabled
    }

    private var flightLightningCooldownSec: Float = 3.2f
    private var flightLightningAgeSec: Float = 99f
    private var flightThunderDelaySec: Float = -1f
    private var flightThunderDistM: Float = 260f
    private var weatherRng: Long = 0x5E41F72A9L

    private fun nextWeatherRand01(): Float {
        weatherRng = weatherRng * 6364136223846793005L + 1442695040888963407L
        return (((weatherRng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)
    }

    fun cycleWeatherPreset(): FlightWeatherPreset {
        weatherPreset = weatherPreset.nextPreset()
        if (weatherPreset == FlightWeatherPreset.LIGHT_SNOW) {
            flightSnowAccum01 = max(flightSnowAccum01, 0.22f)
        } else if (weatherPreset == FlightWeatherPreset.BLIZZARD_STORM) {
            flightSnowAccum01 = max(flightSnowAccum01, 0.68f)
        } else if (weatherPreset == FlightWeatherPreset.CLEAR_SKIES) {
            flightSnowAccum01 = (flightSnowAccum01 * 0.25f)
        }
        return weatherPreset
    }

    private fun stepSharedFlightWeather(dt: Float) {
        val dtC = dt.coerceIn(0.005f, 0.1f)
        val snap = SenviaNoaaBiomeAndWorldManager.stepNoaaSynopticTimeline(dtC, null)
        var targetCloud = 0.44f
        var targetPrecip = 0.0f
        var targetSnow = false
        var targetStorm = 0.0f
        var targetSnowCap = 0.0f

        when (weatherPreset) {
            FlightWeatherPreset.NOAA_SYNC -> {
                targetCloud = snap.cloudCover01.coerceIn(0.14f, 0.98f)
                targetPrecip = (snap.precipRateMmHr / 14.0f).coerceIn(0f, 1f)
                targetSnow = snap.isSnow || SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01 > 0.22f
                targetStorm = if (snap.isStormGale) 0.92f else (snap.windSpeedMps / 18f).coerceIn(0f, 0.55f)
                targetSnowCap = max(SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01, if (targetSnow) (0.28f + 0.55f * targetPrecip) else 0f)
                flightWeatherSummary = "${snap.label}: ${snap.description}"
            }
            FlightWeatherPreset.CLEAR_SKIES -> {
                targetCloud = 0.14f; targetPrecip = 0f; targetSnow = false; targetStorm = 0f; targetSnowCap = 0f
                flightWeatherSummary = "Clear Skies • Calm"
            }
            FlightWeatherPreset.RAIN_SHOWER -> {
                targetCloud = 0.78f; targetPrecip = 0.48f; targetSnow = false; targetStorm = 0.28f; targetSnowCap = 0f
                flightWeatherSummary = "Rain Shower • Mild Gusts"
            }
            FlightWeatherPreset.STORM_GALE_LIGHTNING -> {
                targetCloud = 0.98f; targetPrecip = 0.95f; targetSnow = false; targetStorm = 1.00f; targetSnowCap = 0f
                flightWeatherSummary = "Storm Gale + Lightning"
            }
            FlightWeatherPreset.LIGHT_SNOW -> {
                targetCloud = 0.68f; targetPrecip = 0.36f; targetSnow = true; targetStorm = 0.18f; targetSnowCap = 0.45f
                flightWeatherSummary = "Light Snowfall (Accumulating)"
            }
            FlightWeatherPreset.BLIZZARD_STORM -> {
                targetCloud = 0.96f; targetPrecip = 0.96f; targetSnow = true; targetStorm = 0.88f; targetSnowCap = 0.94f
                flightWeatherSummary = "Solid Snow Blizzard"
            }
        }

        // Smooth synoptic roll-in / accumulation / dissipation of clouds & snow cover
        val rate = 0.22f + 0.35f * targetStorm
        flightCloudCover01 += (targetCloud - flightCloudCover01) * min(1f, rate * dtC)
        flightPrecipIntensity01 += (targetPrecip - flightPrecipIntensity01) * min(1f, 0.55f * dtC)
        flightIsSnowing = targetSnow
        flightStormGale01 += (targetStorm - flightStormGale01) * min(1f, 0.48f * dtC)
        val snowRate = if (targetSnowCap > flightSnowAccum01) 0.055f else 0.032f
        flightSnowAccum01 += (targetSnowCap - flightSnowAccum01) * min(1f, snowRate * dtC)
        flightSnowAccum01 = flightSnowAccum01.coerceIn(0f, 0.96f)

        // Modulate volumetric cloud cluster optical thickness with rolling synoptic coverage
        for (c in cloudPool) {
            val baseTarget = (0.28f + 0.68f * flightCloudCover01).coerceIn(0.18f, 0.98f)
            c.opticalDensity01 += (baseTarget - c.opticalDensity01) * min(1f, 0.25f * dtC)
        }

        // Stage 131: Storm clouds & precipitation remain strictly BELOW/INSIDE cloud tops (clear stratosphere above!)
        aboveStormCloudDeck01 = ((posY - CLOUD_TOP_ALT_M) / 115.0f).coerceIn(0.0f, 1.0f)
        val belowTopsFactor = (1.0f - aboveStormCloudDeck01).coerceIn(0.0f, 1.0f)

        // Stage 131: Thermodynamic Wing Icing, Canopy Frost & Pitot Ice inside freezing clouds or precipitation below cloud tops
        val inFreezingCloud = inCloudImmersion01 > 0.14f && outsideAirTempC in -38.0f..1.2f
        val inFreezingPrecip = flightPrecipIntensity01 > 0.12f && belowTopsFactor > 0.25f && (outsideAirTempC <= 1.8f || flightIsSnowing)
        if (wingDeIceEnabled) {
            wingIceAccum01 = (wingIceAccum01 - 0.18f * dtC).coerceIn(0.0f, 1.0f)
            canopyFrost01 = (canopyFrost01 - 0.28f * dtC).coerceIn(0.0f, 1.0f)
            pitotIce01 = (pitotIce01 - 0.34f * dtC).coerceIn(0.0f, 1.0f)
            deIceBootPulse01 = (0.5f + 0.5f * sin(simTimeSec * 5.2f)).coerceIn(0.0f, 1.0f)
        } else {
            deIceBootPulse01 = (deIceBootPulse01 - 2.5f * dtC).coerceAtLeast(0.0f)
            if (inFreezingCloud || inFreezingPrecip) {
                val cloudIceRate = if (inFreezingCloud) (0.045f * inCloudImmersion01) else 0.0f
                val precipIceRate = if (inFreezingPrecip) (0.038f * flightPrecipIntensity01 * belowTopsFactor) else 0.0f
                val accRate = cloudIceRate + precipIceRate
                wingIceAccum01 = (wingIceAccum01 + accRate * dtC).coerceIn(0.0f, 0.92f)
                canopyFrost01 = (canopyFrost01 + accRate * 0.72f * dtC).coerceIn(0.0f, 0.85f)
                pitotIce01 = (pitotIce01 + accRate * 0.85f * dtC).coerceIn(0.0f, 0.90f)
            } else if (outsideAirTempC > 2.2f || aboveStormCloudDeck01 > 0.75f) {
                val meltRate = if (outsideAirTempC > 2.2f) (0.028f + 0.015f * ((outsideAirTempC - 2.2f) / 10f).coerceIn(0f, 1.5f)) else 0.014f
                wingIceAccum01 = (wingIceAccum01 - meltRate * dtC).coerceIn(0.0f, 1.0f)
                canopyFrost01 = (canopyFrost01 - meltRate * 1.15f * dtC).coerceIn(0.0f, 1.0f)
                pitotIce01 = (pitotIce01 - meltRate * 1.25f * dtC).coerceIn(0.0f, 1.0f)
            }
        }

        // Crosswind gust turbulence when flying in Storm Gale / Blizzard strictly below cloud tops
        if (flightStormGale01 > 0.25f && belowTopsFactor > 0.08f) {
            val gustT = simTimeSec * 2.4f
            val turb = flightStormGale01 * belowTopsFactor * 4.6f * dtC
            velX += sin(gustT + posZ * 0.004f) * turb
            velY += cos(gustT * 1.3f + posX * 0.004f) * turb * 0.55f
            velZ += cos(gustT * 0.85f) * turb
        }

        // Delayed rolling thunder playback
        if (flightThunderDelaySec >= 0f) {
            flightThunderDelaySec -= dtC
            if (flightThunderDelaySec <= 0f) {
                flightThunderDelaySec = -1f
                SimProceduralSoundEngine.triggerLightningThunderBoom(flightThunderDistM)
            }
        }

        // Forked 3D Lightning Strikes during Storm Gale
        if (flightLightningAgeSec < 0.44f) {
            flightLightningAgeSec += dtC
            val u = (flightLightningAgeSec / 0.44f).coerceIn(0f, 1f)
            val p1 = if (u < 0.24f) (1f - u * 2.2f) else 0f
            val p2 = if (u in 0.30f..0.64f) sin(((u - 0.30f) / 0.34f) * PI.toFloat()) * 0.82f else 0f
            flightLightningFlash01 = max(p1, p2).coerceIn(0f, 1f)
            flightBoltAlpha01 = if (u < 0.68f) max(p1, p2).coerceIn(0f, 1f) else 0f
        } else {
            flightLightningFlash01 = 0f
            flightBoltAlpha01 = 0f
        }

        if (flightStormGale01 > 0.65f && !flightIsSnowing) {
            flightLightningCooldownSec -= dtC
            if (flightLightningCooldownSec <= 0f) {
                flightLightningCooldownSec = 3.2f + nextWeatherRand01() * 4.8f
                val aheadDist = 520f + nextWeatherRand01() * 980f
                val sideOff = (nextWeatherRand01() - 0.5f) * 900f
                val gx = posX + fwdX * aheadDist + rightX * sideOff
                val gz = posZ + fwdZ * aheadDist + rightZ * sideOff
                val gy = terrainElevationAt(gx, gz)
                val topY = max(CLOUD_BASE_ALT_M + 260f, gy + 720f)
                for (k in 0 until 9) {
                    val f = k / 8.0f
                    val jag = sin(f * PI.toFloat()) * 68f
                    flightBoltWorldX[k] = gx + (nextWeatherRand01() - 0.5f) * jag
                    flightBoltWorldY[k] = topY + (gy - topY) * f
                    flightBoltWorldZ[k] = gz + (nextWeatherRand01() - 0.5f) * jag
                }
                flightLightningAgeSec = 0f
                flightLightningFlash01 = 1f
                flightBoltAlpha01 = 1f
                flightThunderDistM = aheadDist.coerceIn(120f, 1200f)
                flightThunderDelaySec = (flightThunderDistM / 343f).coerceIn(0.25f, 1.8f)
            }
        }
    }

    val scheduler = PredictiveCalculationScheduler()
    val renderSyncLock = Any()
    private val stepDtScratch = FloatArray(1)

    init {
        seedCelestialSphereStarsAndConstellations()
        seedMultiDeckVolumetricClouds()
        resetFlightScenario("F35_ACE_DOGFIGHT")
        updateCelestialAndSkyColors(0.01f)
    }

    fun resetFlightScenario(preset: String) {
        var targetOp: FlightMissionOperation = dogfightSystem.activeOperation
        when (preset) {
            "F35_ACE_DOGFIGHT" -> {
                posX = 0f; posY = 1160f; posZ = 0f
                localClockHours = 15.6f
                autopilotMode = FlightAutopilotMode.FREE_STICK
                throttle01 = 0.84f
                dogfightSystem.playerAirframe = TacticalJetAirframe.F35_LIGHTNING_II
                dogfightSystem.activeStrategy = MissionTacticalStrategy.HIGH_ALT_ENERGY_BVR
                targetOp = FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA
                setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.04f, speedMps = 96.0f)
            }
            "F117_STEALTH_STRIKE" -> {
                posX = 0f; posY = 520f; posZ = 0f
                localClockHours = 21.85f
                autopilotMode = FlightAutopilotMode.FREE_STICK
                throttle01 = 0.72f
                dogfightSystem.playerAirframe = TacticalJetAirframe.F117_NIGHTHAWK
                dogfightSystem.activeStrategy = MissionTacticalStrategy.STEALTH_LOW_OBSERVABLE
                targetOp = FlightMissionOperation.OP_NIGHTHAWK_STEALTH_CORRIDOR
                setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.02f, speedMps = 86.0f)
            }
            "SKY_SHIELD_CAP" -> {
                posX = 0f; posY = 1360f; posZ = 0f
                localClockHours = 17.2f
                autopilotMode = FlightAutopilotMode.FREE_STICK
                throttle01 = 0.80f
                dogfightSystem.playerAirframe = TacticalJetAirframe.F35_LIGHTNING_II
                dogfightSystem.activeStrategy = MissionTacticalStrategy.CLOUD_AMBUSH_COVER
                targetOp = FlightMissionOperation.OP_SKY_SHIELD_INTERCEPT
                setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.03f, speedMps = 92.0f)
            }
            "ABOVE_CLOUDS_DAY" -> {
                posX = 0f; posY = 1780f; posZ = 0f
                localClockHours = 14.4f
                autopilotMode = FlightAutopilotMode.CRUISE_LEVEL_TRIM
                throttle01 = 0.68f
                setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.02f, speedMps = 88.0f)
            }
            "NIGHT_STARS_ABOVE_CLOUDS" -> {
                posX = 0f; posY = 1920f; posZ = 0f
                localClockHours = 23.2f
                autopilotMode = FlightAutopilotMode.CRUISE_LEVEL_TRIM
                throttle01 = 0.66f
                setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.02f, speedMps = 86.0f)
            }
            "GOLDEN_DUSK_SKIM" -> {
                posX = 0f; posY = 1480f; posZ = 0f
                localClockHours = 18.35f
                autopilotMode = FlightAutopilotMode.CRUISE_LEVEL_TRIM
                throttle01 = 0.70f
                setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.015f, speedMps = 84.0f)
            }
            else -> {
                // CLIMB_THROUGH_CLOUDS: Start at 690 m just beneath the 820..1,420 m cloud deck climbing smoothly up through & above!
                posX = 0f; posY = 690f; posZ = 0f
                autopilotMode = FlightAutopilotMode.CLIMB_ABOVE_CLOUDS
                throttle01 = 0.82f
                setLevelHeadingPose(headingNorth = true, climbPitchRad = 0.11f, speedMps = 82.0f)
            }
        }
        leftJetThrust01 = throttle01
        rightJetThrust01 = throttle01
        rudderInput = 0f
        flapShiftInput = 0f
        throttleShiftRightInput = 0f
        symmetricThumbThrustBias = 0f
        ejectSystem.resetToCockpit()
        fluidSolver.reset()
        prevPosX = posX; prevPosY = posY; prevPosZ = posZ
        prevFwdX = fwdX; prevFwdY = fwdY; prevFwdZ = fwdZ
        prevRightX = rightX; prevRightY = rightY; prevRightZ = rightZ
        prevUpX = upX; prevUpY = upY; prevUpZ = upZ
        renderPosX = posX; renderPosY = posY; renderPosZ = posZ
        renderFwdX = fwdX; renderFwdY = fwdY; renderFwdZ = fwdZ
        renderRightX = rightX; renderRightY = rightY; renderRightZ = rightZ
        renderUpX = upX; renderUpY = upY; renderUpZ = upZ
        camSmoothedFwdX = fwdX; camSmoothedFwdY = fwdY; camSmoothedFwdZ = fwdZ
        camSmoothedUpX = upX; camSmoothedUpY = upY; camSmoothedUpZ = upZ
        camBasisInitialized = false
        freeLookYawOffsetRad = 0f
        freeLookPitchOffsetRad = 0f
        scheduler.reset()
        updateCelestialAndSkyColors(0.01f)
        evaluateCloudImmersionAndAdvection(0.01f, SimLodPreset.LOD_HIGH)
        fluidSolver.stepFluidSolver(0.04f, this, SimLodPreset.LOD_HIGH.cloudClusterCount)
        dogfightSystem.startMissionOperation(targetOp, this)
    }

    fun setLevelHeadingPose(headingNorth: Boolean, climbPitchRad: Float, speedMps: Float) {
        val dirZ = if (headingNorth) -1.0f else 1.0f
        fwdX = 0.0f
        fwdY = sin(climbPitchRad)
        fwdZ = dirZ * cos(climbPitchRad)
        rightX = -dirZ
        rightY = 0.0f
        rightZ = 0.0f
        upX = 0.0f
        upY = cos(climbPitchRad)
        upZ = -dirZ * sin(climbPitchRad)
        reorthonormalizeBodyBasis()

        velX = fwdX * speedMps
        velY = fwdY * speedMps
        velZ = fwdZ * speedMps
        pitchRateRadSec = 0f
        rollRateRadSec = 0f
        yawRateRadSec = 0f
        angleOfAttackRad = 0.036f
        stallWarningActive = false
        prevPosX = posX; prevPosY = posY; prevPosZ = posZ
        prevFwdX = fwdX; prevFwdY = fwdY; prevFwdZ = fwdZ
        prevRightX = rightX; prevRightY = rightY; prevRightZ = rightZ
        prevUpX = upX; prevUpY = upY; prevUpZ = upZ
        renderPosX = posX; renderPosY = posY; renderPosZ = posZ
        renderFwdX = fwdX; renderFwdY = fwdY; renderFwdZ = fwdZ
        renderRightX = rightX; renderRightY = rightY; renderRightZ = rightZ
        renderUpX = upX; renderUpY = upY; renderUpZ = upZ
        camBasisInitialized = false
    }

    private fun seedCelestialSphereStarsAndConstellations() {
        stars.clear()
        constellationPairs.clear()

        fun addNamedStar(azDeg: Float, elDeg: Float, mag: Float, rgb: Int, name: String): Int {
            val az = azDeg * (PI.toFloat() / 180.0f)
            val el = elDeg * (PI.toFloat() / 180.0f)
            val ce = cos(el)
            val dx = ce * sin(az)
            val dy = sin(el)
            val dz = -ce * cos(az)
            val idx = stars.size
            stars.add(CelestialStarEntry(dx, dy, dz, mag, rgb, name, (idx * 0.73f) % 6.283f))
            return idx
        }

        // 1) Polaris (North Star at Bellingham ~48.75 deg elevation due North!) & Ursa Major (Big Dipper)
        val iPolaris = addNamedStar(0f, 48.8f, 1.9f, 0xFFFFF4D6.toInt(), "Polaris")
        val iDubhe = addNamedStar(336f, 62f, 1.8f, 0xFFFFDDA6.toInt(), "Dubhe")
        val iMerak = addNamedStar(333f, 56f, 2.3f, 0xFFEAF4FF.toInt(), "Merak")
        val iPhecda = addNamedStar(322f, 54f, 2.4f, 0xFFEAF4FF.toInt(), "")
        val iMegrez = addNamedStar(324f, 60f, 3.1f, 0xFFEAF4FF.toInt(), "")
        val iAlioth = addNamedStar(314f, 63f, 1.7f, 0xFFF2F8FF.toInt(), "")
        val iMizar = addNamedStar(305f, 65f, 2.1f, 0xFFF2F8FF.toInt(), "Mizar")
        val iAlkaid = addNamedStar(294f, 62f, 1.8f, 0xFFCFE6FF.toInt(), "Alkaid")
        constellationPairs.add(intArrayOf(iDubhe, iMerak))
        constellationPairs.add(intArrayOf(iMerak, iPhecda))
        constellationPairs.add(intArrayOf(iPhecda, iMegrez))
        constellationPairs.add(intArrayOf(iMegrez, iDubhe))
        constellationPairs.add(intArrayOf(iMegrez, iAlioth))
        constellationPairs.add(intArrayOf(iAlioth, iMizar))
        constellationPairs.add(intArrayOf(iMizar, iAlkaid))

        // 2) Cassiopeia ("W" across northern Milky Way)
        val c1 = addNamedStar(28f, 58f, 2.2f, 0xFFFFE4B5.toInt(), "Caph")
        val c2 = addNamedStar(35f, 53f, 2.2f, 0xFFFFD699.toInt(), "Schedar")
        val c3 = addNamedStar(42f, 57f, 2.1f, 0xFFCFE8FF.toInt(), "Navi")
        val c4 = addNamedStar(49f, 52f, 2.6f, 0xFFE8F2FF.toInt(), "")
        val c5 = addNamedStar(56f, 56f, 3.2f, 0xFFD6EAFF.toInt(), "")
        constellationPairs.add(intArrayOf(c1, c2))
        constellationPairs.add(intArrayOf(c2, c3))
        constellationPairs.add(intArrayOf(c3, c4))
        constellationPairs.add(intArrayOf(c4, c5))

        // 3) Orion & Sirius (Winter Southern Sky)
        val oBetel = addNamedStar(152f, 44f, 0.5f, 0xFFFFA87D.toInt(), "Betelgeuse")
        val oBell = addNamedStar(168f, 42f, 1.6f, 0xFFC8E4FF.toInt(), "Bellatrix")
        val oBelt1 = addNamedStar(157f, 33f, 1.7f, 0xFFCFE8FF.toInt(), "")
        val oBelt2 = addNamedStar(160f, 34f, 1.7f, 0xFFCFE8FF.toInt(), "Alnilam")
        val oBelt3 = addNamedStar(163f, 35f, 2.2f, 0xFFCFE8FF.toInt(), "")
        val oSaiph = addNamedStar(154f, 24f, 2.1f, 0xFFD4ECFF.toInt(), "")
        val oRigel = addNamedStar(169f, 25f, 0.1f, 0xFFC4E2FF.toInt(), "Rigel")
        val iSirius = addNamedStar(136f, 21f, -1.4f, 0xFFD8EEFF.toInt(), "Sirius")
        constellationPairs.add(intArrayOf(oBetel, oBelt1))
        constellationPairs.add(intArrayOf(oBell, oBelt3))
        constellationPairs.add(intArrayOf(oBelt1, oBelt2))
        constellationPairs.add(intArrayOf(oBelt2, oBelt3))
        constellationPairs.add(intArrayOf(oBelt1, oSaiph))
        constellationPairs.add(intArrayOf(oBelt3, oRigel))
        constellationPairs.add(intArrayOf(oBetel, oBell))
        constellationPairs.add(intArrayOf(oSaiph, oRigel))

        // 4) Summer Triangle (Vega, Deneb, Altair) + Arcturus & Capella
        val sVega = addNamedStar(256f, 52f, 0.0f, 0xFFD6ECFF.toInt(), "Vega")
        val sDeneb = addNamedStar(278f, 66f, 1.2f, 0xFFE2F0FF.toInt(), "Deneb")
        val sAltair = addNamedStar(238f, 34f, 0.8f, 0xFFF4F8FF.toInt(), "Altair")
        constellationPairs.add(intArrayOf(sVega, sDeneb))
        constellationPairs.add(intArrayOf(sDeneb, sAltair))
        constellationPairs.add(intArrayOf(sAltair, sVega))
        addNamedStar(98f, 64f, 0.1f, 0xFFFFE29E.toInt(), "Capella")
        addNamedStar(202f, 48f, -0.05f, 0xFFFFC88A.toInt(), "Arcturus")
        @Suppress("UNUSED_VARIABLE")
        val keepRefs = iPolaris + iSirius

        // 5) Seed remaining stars up to MAX_STARS using Fibonacci-pi golden-angle sphere + Milky Way concentration!
        val spectralPalette = intArrayOf(
            0xFFCDE6FF.toInt(), // O/B blue-white
            0xFFE8F3FF.toInt(), // A white-ice
            0xFFFDFBF2.toInt(), // F pure white
            0xFFFFEAB8.toInt(), // G solar gold
            0xFFFFCCA0.toInt(), // K warm orange
        )
        var rng = 0x5E471A68L
        while (stars.size < MAX_STARS) {
            rng = (rng * 6364136223846793005L + 1442695040888963407L)
            val u1 = (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)
            rng = (rng * 6364136223846793005L + 1442695040888963407L)
            val u2 = (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)

            val inMilkyWayBand = (stars.size % 5 != 0)
            val az = u1 * GrovePiTessellationMath.TWO_PI_F
            val el = if (inMilkyWayBand) {
                // Inclined galactic plane arching 62 deg across the sky!
                val galCenterEl = 0.18f + 0.88f * sin(az - 0.55f)
                (galCenterEl + (u2 - 0.5f) * 0.42f).coerceIn(0.04f, 1.52f)
            } else {
                asin(u2.coerceIn(0.03f, 0.999f))
            }
            val ce = cos(el)
            val dx = ce * sin(az)
            val dy = sin(el)
            val dz = -ce * cos(az)
            val mag = 1.6f + ((stars.size * 37) % 100) * 0.028f
            val col = spectralPalette[stars.size % spectralPalette.size]
            stars.add(CelestialStarEntry(dx, dy, dz, mag, col, "", (u1 * 6.283f)))
        }
    }

    private fun seedMultiDeckVolumetricClouds() {
        cloudPool.clear()
        var rng = 0x71C0FFEE1234L
        for (i in 0 until MAX_CLOUDS) {
            rng = rng * 6364136223846793005L + 1442695040888963407L
            val rx = ((((rng ushr 32) and 0xFFFFL).toFloat() / 65535.0f) - 0.5f) * CLOUD_WRAP_SPAN_M
            rng = rng * 6364136223846793005L + 1442695040888963407L
            val rz = ((((rng ushr 32) and 0xFFFFL).toFloat() / 65535.0f) - 0.5f) * CLOUD_WRAP_SPAN_M
            rng = rng * 6364136223846793005L + 1442695040888963407L
            val uSize = (((rng ushr 32) and 0xFFFFL).toFloat() / 65535.0f)

            // Seed 4 distinct physical cloud morphologies: Wispy Cirrus, Wispy Altostratus Veils, Fair-Weather Cumulus & Towering Cumulus!
            val morph = when {
                i % 8 == 7 -> VolumetricCloudMorphology.WISPY_CIRRUS
                i % 5 == 3 -> VolumetricCloudMorphology.WISPY_VEIL_STRATUS
                i % 6 == 0 -> VolumetricCloudMorphology.CUMULUS_CONGESTUS
                else -> VolumetricCloudMorphology.CUMULUS_HUMILIS
            }
            val optDens = (morph.minOpticalDensity + uSize * (morph.maxOpticalDensity - morph.minOpticalDensity)).coerceIn(0.10f, 0.98f)
            val baseAlt = when (morph) {
                VolumetricCloudMorphology.WISPY_CIRRUS -> CIRRUS_DECK_ALT_M + (uSize - 0.5f) * 280.0f
                VolumetricCloudMorphology.WISPY_VEIL_STRATUS -> CLOUD_TOP_ALT_M + 140.0f + (i % 3) * 110.0f
                VolumetricCloudMorphology.CUMULUS_CONGESTUS -> CLOUD_BASE_ALT_M + 35.0f + (i % 3) * 45.0f
                VolumetricCloudMorphology.CUMULUS_HUMILIS -> CLOUD_BASE_ALT_M + 85.0f + (i % 5) * 84.0f
            }
            val radH = when (morph) {
                VolumetricCloudMorphology.WISPY_CIRRUS -> 420.0f + uSize * 360.0f
                VolumetricCloudMorphology.WISPY_VEIL_STRATUS -> 340.0f + uSize * 280.0f
                VolumetricCloudMorphology.CUMULUS_CONGESTUS -> 255.0f + uSize * 270.0f
                VolumetricCloudMorphology.CUMULUS_HUMILIS -> 210.0f + uSize * 265.0f
            }
            val thickV = when (morph) {
                VolumetricCloudMorphology.WISPY_CIRRUS -> 28.0f + uSize * 24.0f
                VolumetricCloudMorphology.WISPY_VEIL_STRATUS -> 42.0f + uSize * 32.0f
                VolumetricCloudMorphology.CUMULUS_CONGESTUS -> 240.0f + uSize * 185.0f
                VolumetricCloudMorphology.CUMULUS_HUMILIS -> 130.0f + uSize * 150.0f
            }
            cloudPool.add(
                VolumetricCloudCluster(
                    index = i,
                    relX = rx,
                    baseY = baseAlt,
                    relZ = rz,
                    radiusH = radH,
                    thicknessV = thickV,
                    morphology = morph,
                    opticalDensity01 = optDens,
                    seedPhase = i * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F,
                )
            )
        }
    }

    fun terrainElevationAt(wx: Float, wz: Float): Float {
        // Multi-octave pi-harmonic Pacific Northwest coastal mountains, river valley & bay (`0 m` sea level .. `580 m` peaks)
        val bayFactor = ((wx + 1200.0f) / 1800.0f).coerceIn(0.0f, 1.0f)
        val m1 = sin(wx * 0.00085f) * cos(wz * 0.00078f)
        val m2 = 0.52f * sin(wx * 0.0021f + 1.1f) * sin(wz * 0.0019f - 0.6f)
        val m3 = 0.24f * cos((wx + wz) * 0.0046f)
        val rawH = 145.0f + 285.0f * (m1 + m2 + m3)
        return max(0.0f, rawH * bayFactor)
    }

    /**
     * Smooth 5-tap C^1 rounded elevation kernel for near-field sub-grid patches so hill crests
     * and valley saddles curve organically without sharp planar facet creases.
     */
    fun roundedTerrainElevationAt(wx: Float, wz: Float): Float {
        val c = terrainElevationAt(wx, wz)
        if (c <= 1.5f) return c
        val e = 78.0f
        val n = terrainElevationAt(wx, wz + e)
        val s = terrainElevationAt(wx, wz - e)
        val east = terrainElevationAt(wx + e, wz)
        val west = terrainElevationAt(wx - e, wz)
        return max(0.0f, 0.52f * c + 0.12f * (n + s + east + west))
    }

    /**
     * Continuous central-difference surface normal for smooth Gouraud hill lighting across cell seams.
     */
    fun computeSmoothTerrainLightingShade(wx: Float, wz: Float): Float {
        val eps = 72.0f
        val dhx = terrainElevationAt(wx + eps, wz) - terrainElevationAt(wx - eps, wz)
        val dhz = terrainElevationAt(wx, wz + eps) - terrainElevationAt(wx, wz - eps)
        var nx = -dhx
        var ny = 2.0f * eps
        var nz = -dhz
        val invLen = 1.0f / sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-4f)
        nx *= invLen; ny *= invLen; nz *= invLen
        val ndotl = (nx * sunDirX + ny * max(0.14f, sunDirY) + nz * sunDirZ).coerceIn(-0.25f, 1.0f)
        return (0.64f + 0.66f * ndotl).coerceIn(0.62f, 1.30f)
    }

    /**
     * Advances the Flight Simulator for one rendered display frame using `PredictiveCalculationScheduler`
     * across Fast 6-DOF Aerodynamics, Medium Volumetric Cloud Field, and Slow Celestial/Sky strata!
     */
    fun stepFrame(activeLod: SimLodPreset, predictorMode: SimPredictorMode) = synchronized(renderSyncLock) {
        val frameDt = scheduler.beginRenderedFrame().coerceIn(0.002f, 0.050f)
        lastFrameDtSec = frameDt
        simTimeSec += frameDt

        // 1) Stratum 0: Fast 6-DOF Jet Airfoil Aerodynamics & SO(3) Flight Kinematics
        val aeroSteps = scheduler.pollDueSubsteps(PredictiveCalculationScheduler.STRATUM_FAST_DYNAMICS, predictorMode, stepDtScratch)
        if (aeroSteps > 0) {
            val dtSub = stepDtScratch[0].coerceIn(0.003f, 0.025f)
            for (s in 0 until aeroSteps) {
                prevPosX = posX; prevPosY = posY; prevPosZ = posZ
                prevFwdX = fwdX; prevFwdY = fwdY; prevFwdZ = fwdZ
                prevRightX = rightX; prevRightY = rightY; prevRightZ = rightZ
                prevUpX = upX; prevUpY = upY; prevUpZ = upZ
                step6DofAerodynamics(dtSub)
                dogfightSystem.stepCombatAndMissions(dtSub, this)
            }
            scheduler.commitStateAndPredictNextInterval(
                stratum = PredictiveCalculationScheduler.STRATUM_FAST_DYNAMICS,
                mode = predictorMode,
                s0 = pitchDeg / 45.0f,
                s1 = bankRollDeg / 60.0f,
                s2 = airspeedMps / 100.0f,
                s3 = gLoadFactor,
            )
        }
        // True C^1 Bounded Sub-Frame Interpolation (NEVER unbounded extrapolation!) across BOTH position AND SO(3) orientation:
        // Completely eliminates beat-frequency camera/airframe jitters at 30, 60, 90, and 120 FPS!
        val alpha = if (predictorMode == SimPredictorMode.LOCKED_EVERY_FRAME) {
            1.0f
        } else {
            scheduler.interpolationAlpha(PredictiveCalculationScheduler.STRATUM_FAST_DYNAMICS).coerceIn(0.0f, 1.0f)
        }
        val oma = 1.0f - alpha
        renderPosX = prevPosX * oma + posX * alpha
        renderPosY = prevPosY * oma + posY * alpha
        renderPosZ = prevPosZ * oma + posZ * alpha

        var rfx = prevFwdX * oma + fwdX * alpha
        var rfy = prevFwdY * oma + fwdY * alpha
        var rfz = prevFwdZ * oma + fwdZ * alpha
        val rfLen = sqrt(rfx * rfx + rfy * rfy + rfz * rfz).coerceAtLeast(1.0e-5f)
        rfx /= rfLen; rfy /= rfLen; rfz /= rfLen
        renderFwdX = rfx; renderFwdY = rfy; renderFwdZ = rfz

        var rrx = prevRightX * oma + rightX * alpha
        var rry = prevRightY * oma + rightY * alpha
        var rrz = prevRightZ * oma + rightZ * alpha
        val rDotF = rrx * rfx + rry * rfy + rrz * rfz
        rrx -= rDotF * rfx; rry -= rDotF * rfy; rrz -= rDotF * rfz
        val rrLen = sqrt(rrx * rrx + rry * rry + rrz * rrz).coerceAtLeast(1.0e-5f)
        rrx /= rrLen; rry /= rrLen; rrz /= rrLen
        renderRightX = rrx; renderRightY = rry; renderRightZ = rrz

        renderUpX = rry * rfz - rrz * rfy
        renderUpY = rrz * rfx - rrx * rfz
        renderUpZ = rrx * rfy - rry * rfx

        // 2) Stratum 1: Medium Volumetric Cloud Advection, Shared NOAA Weather & 3D Navier-Stokes/Vortex Fluid Grid
        val cloudSteps = scheduler.pollDueSubsteps(PredictiveCalculationScheduler.STRATUM_MEDIUM_FIELD, predictorMode, stepDtScratch)
        if (cloudSteps > 0) {
            stepSharedFlightWeather(stepDtScratch[0])
            evaluateCloudImmersionAndAdvection(stepDtScratch[0], activeLod)
            fluidSolver.stepFluidSolver(stepDtScratch[0], this, activeLod.cloudClusterCount)
            scheduler.commitStateAndPredictNextInterval(
                stratum = PredictiveCalculationScheduler.STRATUM_MEDIUM_FIELD,
                mode = predictorMode,
                s0 = inCloudImmersion01,
                s1 = aboveCloudFraction01,
                s2 = (posY / 1500.0f),
                s3 = (airspeedMps / 120.0f),
            )
        }

        // 3) Stratum 2: Slow 24-Hour Solar/Lunar/Star Precession & Rayleigh/Mie Sky Scattering
        val skySteps = scheduler.pollDueSubsteps(PredictiveCalculationScheduler.STRATUM_SLOW_CELESTIAL, predictorMode, stepDtScratch)
        if (skySteps > 0) {
            updateCelestialAndSkyColors(stepDtScratch[0])
            scheduler.commitStateAndPredictNextInterval(
                stratum = PredictiveCalculationScheduler.STRATUM_SLOW_CELESTIAL,
                mode = predictorMode,
                s0 = sunDirY,
                s1 = starVisibility01,
                s2 = localClockHours / 24.0f,
                s3 = posY / 4000.0f,
            )
        }

        // 4) Broadcast LAN/Internet Multiplayer Peer State (Single Player = no-op)
        SenviaMultiplayerNetEngine.publishLocalState(
            domain = "FLIGHT",
            x = posX, y = posY, z = posZ,
            yaw = headingCompassDeg * (PI.toFloat() / 180f),
            pitch = pitchDeg * (PI.toFloat() / 180f),
            roll = bankRollDeg * (PI.toFloat() / 180f),
            speed = airspeedMps,
            hpFrac = dogfightSystem.playerHull01,
            firing = dogfightSystem.tracers.any { it.active && it.firedByPlayer },
        )
    }

    private val fluidWindScratch = FloatArray(3)

    private fun step6DofAerodynamics(dt: Float) {
        // ISA Troposphere model (0 .. 8,500 m) coupled to synoptic weather air-mass offset
        val altClamped = posY.coerceIn(0.0f, 8500.0f)
        val weatherTempOffsetK = when (weatherPreset) {
            FlightWeatherPreset.BLIZZARD_STORM -> -15.5f
            FlightWeatherPreset.LIGHT_SNOW -> -12.0f
            FlightWeatherPreset.STORM_GALE_LIGHTNING -> -5.5f
            FlightWeatherPreset.NOAA_SYNC -> if (flightIsSnowing) -12.5f else -3.0f * flightStormGale01
            else -> 0.0f
        }
        val tempK = (288.15f + weatherTempOffsetK - 0.0065f * altClamped).coerceAtLeast(216.65f)
        outsideAirTempC = tempK - 273.15f
        airDensityKgM3 = (1.225f * (tempK / 288.15f).pow(4.25588f)).coerceIn(0.35f, 1.25f)
        val speedOfSound = sqrt(1.4f * 287.05f * tempK)

        // When ejected / under steerable Parachute, delegate kinematics to FlightEjectParachuteSystem!
        if (ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET) {
            ejectSystem.stepEjectedPilotAndGhostJet(dt, this, fluidSolver)
            airspeedMps = sqrt(velX * velX + velY * velY + velZ * velZ).coerceAtLeast(0.0f)
            machNumber = airspeedMps / speedOfSound
            verticalSpeedMps = velY
            val sinP = fwdY.coerceIn(-0.999f, 0.999f)
            pitchDeg = asin(sinP) * (180.0f / PI.toFloat())
            bankRollDeg = (ejectSystem.chuteBankRad * (180.0f / PI.toFloat()))
            var hdgP = ejectSystem.chuteHeadingRad * (180.0f / PI.toFloat())
            if (hdgP < 0f) hdgP += 360.0f
            headingCompassDeg = hdgP
            gLoadFactor = if (ejectSystem.phase == PilotFlightPhase.LANDED_ON_GROUND) 1.0f else (1.0f + 0.45f * ejectSystem.canopyInflation01)
            stallWarningActive = false
            return
        }

        // Sample 3D Atmospheric Fluid Wind `(u_air, v_air, w_air)` at aircraft coordinates!
        fluidSolver.sampleFluidWindAt(posX, posY, posZ, fluidWindScratch)
        val relVx = velX - fluidWindScratch[0]
        val relVy = velY - fluidWindScratch[1]
        val relVz = velZ - fluidWindScratch[2]
        val relTasMps = sqrt(relVx * relVx + relVy * relVy + relVz * relVz).coerceAtLeast(18.0f)

        airspeedMps = relTasMps
        machNumber = relTasMps / speedOfSound
        val groundHereY = terrainElevationAt(posX, posZ)
        val aglHereM = (posY - groundHereY).coerceAtLeast(0.5f)
        // Wing-in-ground-effect cushion within ~1.5 wingspans (`< 18 m AGL`) + Prandtl-Glauert transonic vapor cone (`Mach 0.86..1.14`)
        groundEffectFactor01 = ((18.0f - aglHereM) / 18.0f).coerceIn(0.0f, 1.0f)
        val machDelta = abs(machNumber - 0.98f)
        machVaporCone01 = if (machDelta < 0.13f) ((1.0f - machDelta / 0.13f).coerceIn(0f, 1f)) else 0.0f
        verticalSpeedMps = velY

        // Current pitch, bank & compass heading from SO(3) body basis
        val sinPitch = fwdY.coerceIn(-0.999f, 0.999f)
        pitchDeg = asin(sinPitch) * (180.0f / PI.toFloat())
        bankRollDeg = atan2(-rightY, upY) * (180.0f / PI.toFloat())
        var hdg = atan2(fwdX, -fwdZ) * (180.0f / PI.toFloat())
        if (hdg < 0f) hdg += 360.0f
        headingCompassDeg = hdg

        // Low-pass control smoothing & smooth free-look camera auto-center
        val flCtrlAlpha = (1.0f - exp(-10.5f * dt)).coerceIn(0.05f, 1.0f)
        smoothYokeRoll += (yokeRollInput.coerceIn(-1f, 1f) - smoothYokeRoll) * flCtrlAlpha
        smoothYokePitch += (yokePitchInput.coerceIn(-1f, 1f) - smoothYokePitch) * flCtrlAlpha
        smoothRudderInput += (rudderInput.coerceIn(-1f, 1f) - smoothRudderInput) * flCtrlAlpha
        smoothThrottle01 += (throttle01.coerceIn(0f, 1f) - smoothThrottle01) * flCtrlAlpha
        if (!freeLookDragActive) {
            val lookDecay = exp(-2.8f * dt)
            freeLookYawOffsetRad *= lookDecay
            freeLookPitchOffsetRad *= lookDecay
            if (abs(freeLookYawOffsetRad) < 1e-3f) freeLookYawOffsetRad = 0f
            if (abs(freeLookPitchOffsetRad) < 1e-3f) freeLookPitchOffsetRad = 0f
        }

        // Autopilot / Director or Manual Twin-Thumb Cockpit Command
        var cmdRoll = smoothYokeRoll
        var cmdPitch = smoothYokePitch
        var cmdRudder = smoothRudderInput
        if (abs(yokeRollInput) > 0.07f || abs(yokePitchInput) > 0.07f || abs(rudderInput) > 0.07f) {
            if (autopilotMode != FlightAutopilotMode.FREE_STICK) {
                autopilotMode = FlightAutopilotMode.FREE_STICK
            }
        } else if (autopilotMode == FlightAutopilotMode.CRUISE_LEVEL_TRIM) {
            cmdRoll = (-bankRollDeg / 32.0f).coerceIn(-0.65f, 0.65f)
            val targetPitchDeg = ((1.5f - verticalSpeedMps * 0.45f)).coerceIn(-8.0f, 12.0f)
            cmdPitch = ((targetPitchDeg - pitchDeg) / 14.0f).coerceIn(-0.65f, 0.65f)
            cmdRudder = 0f
        } else if (autopilotMode == FlightAutopilotMode.CLIMB_ABOVE_CLOUDS) {
            val targetAltM = 1760.0f
            val altErr = targetAltM - posY
            val desiredClimbMps = (altErr * 0.022f).coerceIn(-4.0f, 9.5f)
            val gentleBank = 14.0f * sin(simTimeSec * 0.16f)
            cmdRoll = ((gentleBank - bankRollDeg) / 28.0f).coerceIn(-0.55f, 0.55f)
            val desiredPitchDeg = (2.2f + desiredClimbMps * 1.15f).coerceIn(-6.0f, 15.5f)
            cmdPitch = ((desiredPitchDeg - pitchDeg) / 12.0f).coerceIn(-0.70f, 0.70f)
            throttle01 = if (altErr > 120f) 0.84f else 0.68f
            cmdRudder = 0f
        }

        // Tandem Differential Throttle Shift & Rudder Spooling:
        //   - Both pads LEFT (`cmdRudder < 0`)  -> turns rudder LEFT & shifts throttle RIGHT (`rightJet > leftJet`)
        //   - Both pads RIGHT (`cmdRudder > 0`) -> turns rudder RIGHT & shifts throttle LEFT (`leftJet > rightJet`)
        val effBaseThr = (throttle01 + symmetricThumbThrustBias).coerceIn(0.12f, 0.96f)
        val shiftRight = (-cmdRudder) * 0.40f
        val targetLeftJet = (effBaseThr - shiftRight - 0.14f * max(0f, shiftRight)).coerceIn(0.08f, 1.0f)
        val targetRightJet = (effBaseThr + shiftRight - 0.14f * max(0f, -shiftRight)).coerceIn(0.08f, 1.0f)
        leftJetThrust01 += (targetLeftJet - leftJetThrust01) * min(1f, 8.5f * dt)
        rightJetThrust01 += (targetRightJet - rightJetThrust01) * min(1f, 8.5f * dt)

        // Stage 131: Smooth Cloud Turbulence (below cloud tops) + Low-Altitude Boundary-Layer / Ridge Turbulence (< 460m AGL)
        val belowTopsTurb = (1.0f - aboveStormCloudDeck01).coerceIn(0f, 1f)
        val aglNormLow = ((460.0f - aglHereM) / 460.0f).coerceIn(0.0f, 1.0f)
        lowAltTurbulence01 = (aglNormLow * aglNormLow * (0.28f + 0.72f * max(flightStormGale01, flightCloudCover01 * 0.55f)) * belowTopsTurb).coerceIn(0.0f, 1.0f)
        val cloudTurbPitch = if (inCloudImmersion01 > 0.14f) inCloudImmersion01 * 0.032f * sin(simTimeSec * 2.3f) else 0f
        val cloudTurbRoll = if (inCloudImmersion01 > 0.14f) inCloudImmersion01 * 0.052f * cos(simTimeSec * 1.85f) else 0f
        val lowAltTurbPitch = lowAltTurbulence01 * (0.048f * sin(simTimeSec * 3.1f + posX * 0.006f) + 0.024f * cos(simTimeSec * 5.3f))
        val lowAltTurbRoll = lowAltTurbulence01 * (0.095f * cos(simTimeSec * 2.7f + posZ * 0.005f) + 0.042f * sin(simTimeSec * 4.8f))
        val smoothTurbPitch = cloudTurbPitch + lowAltTurbPitch
        val smoothTurbRoll = cloudTurbRoll + lowAltTurbRoll

        val fluidDensityRatio = (fluidSolver.effectiveFluidDensityKgM3 / 1.225f).coerceIn(0.35f, 1.15f)
        val ctrlEffectiveness = ((relTasMps / 78.0f) * sqrt(fluidDensityRatio)).coerceIn(0.48f, 1.32f)
        val rotFluidDamp = (6.8f + 3.6f * fluidDensityRatio)

        val airframe = dogfightSystem.playerAirframe
        // Pre-compute current body-frame Angle of Attack (alpha) for Digital Fly-By-Wire (FBW) Alpha-Envelope Protection!
        val vFwdPre = (relVx * fwdX + relVy * fwdY + relVz * fwdZ).coerceAtLeast(18.0f)
        val vUpPre = relVx * upX + relVy * upY + relVz * upZ
        val curAlphaPre = atan2(-vUpPre, vFwdPre).coerceIn(-0.50f, 0.55f)

        // Tandem Differential Flaps (one side UP + one side DOWN shifts flaps) + Upward Drag Flap toggle
        val effFlapsActive = flapsDeployed || abs(flapShiftInput) > 0.16f
        val targetFlapDefl = if (effFlapsActive) 1.0f else 0.0f
        flapDeflection01 += (targetFlapDefl - flapDeflection01) * (1.0f - exp(-4.2f * dt)).coerceIn(0.05f, 1.0f)
        // Stage 131: Digital FBW Alpha-Limiter — never choke pilot pull-up recovery when nose is below horizon!
        val fbwAlphaLimitRad = if (effFlapsActive) 0.48f else 0.45f
        val fbwCmdPitch = when {
            cmdPitch > 0f && pitchDeg > 4.0f && curAlphaPre > fbwAlphaLimitRad * 0.84f -> {
                val margin = ((fbwAlphaLimitRad - curAlphaPre) / (fbwAlphaLimitRad * 0.25f)).coerceIn(0.45f, 1.0f)
                cmdPitch * margin
            }
            cmdPitch < 0f && curAlphaPre < -0.28f -> {
                val margin = ((0.34f + curAlphaPre) / 0.10f).coerceIn(0.20f, 1.0f)
                cmdPitch * margin
            }
            else -> cmdPitch
        }

        // Phase 2 Live CAD Physics Hot-Swap + Wing Ice mass/drag/lift coupling!
        val cadAero = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.FLIGHT_SIM,
        )
        val effWingAreaM2 = cadAero?.planformAreaM2?.coerceIn(8.0f, 92.0f) ?: WING_AREA_M2
        val effMassKg = (cadAero?.massKg?.coerceIn(450.0f, 34000.0f) ?: AIRCRAFT_MASS_KG) + wingIceAccum01 * 320.0f
        val iceDragMul = 1.0f + 0.55f * wingIceAccum01
        val iceLiftMul = (1.0f - 0.34f * wingIceAccum01).coerceIn(0.58f, 1.0f)
        val cadDragScale = (if (cadAero != null) (cadAero.cd0 / 0.042f).coerceIn(0.62f, 1.85f) else 1.0f) * iceDragMul
        val cadLiftScale = (if (cadAero != null) (cadAero.clAlphaPerRad / 4.4f).coerceIn(0.75f, 1.45f) else 1.0f) * iceLiftMul
        val cadRotScale = if (cadAero != null) {
            (16000.0f / (cadAero.ixx + cadAero.iyy + 7500.0f)).coerceIn(0.55f, 1.45f)
        } else 1.0f

        // Solve Multi-Surface Jet Airfoil Fluid Forces & Restoring Moments across Wings, Tailplane Downwash & Fins!
        val dragN = fluidSolver.evaluateMultiSurfaceJetAirfoilForces(
            engine = this,
            airframeId = airframe.shortCode,
            refWingAreaM2 = effWingAreaM2,
            tempK = tempK,
            isaDensityKgM3 = airDensityKgM3,
            inCloudImmersion01 = inCloudImmersion01,
            speedOfSound = speedOfSound,
            flapsDeployed = effFlapsActive,
            cmdPitch = fbwCmdPitch,
            cmdRoll = cmdRoll,
            cmdRudder = cmdRudder,
            cgWindUVW = fluidWindScratch,
        ) * cadDragScale

        val autoLevelWhenPureLift = if (cmdPitch > 0.16f && abs(cmdRoll) < 0.16f) (-bankRollDeg / 26.0f).coerceIn(-0.48f, 0.48f) else 0f
        val targetRollRate = (cmdRoll * 1.56f * airframe.rollAuthorityScale * cadRotScale * ctrlEffectiveness) +
            (cmdRudder * 0.42f * ctrlEffectiveness) +
            autoLevelWhenPureLift + fluidSolver.airfoilRollFluidTorqueAccel * 0.22f + smoothTurbRoll
        // Prevent pitch-restoring moment from forcing the nose downward during active pilot pull-up or dive recovery!
        val restoringGain = if (cmdPitch > 0.10f || pitchDeg < -3.0f) 0.12f else 0.30f
        val targetPitchRate = (fbwCmdPitch * 1.12f * airframe.pitchAuthorityScale * cadRotScale * ctrlEffectiveness) +
            fluidSolver.airfoilPitchRestoringAccel * restoringGain + smoothTurbPitch

        // Coordinated bank turn yaw + direct Tandem Rudder, Differential L/R Throttle & Vertical-Fin Weathercock stability!
        val bankRad = bankRollDeg * (PI.toFloat() / 180.0f)
        val coordYawRate = -(GRAVITY_SI / relTasMps.coerceAtLeast(28f)) * sin(bankRad) * 0.92f
        val rudderAndDiffJetYawRate = -(cmdRudder * 0.78f * ctrlEffectiveness + (leftJetThrust01 - rightJetThrust01) * 0.44f) +
            fluidSolver.airfoilYawWeathercockAccel * 0.25f

        val rateBlend = 1.0f - exp(-rotFluidDamp * dt)
        rollRateRadSec += (targetRollRate - rollRateRadSec) * rateBlend
        pitchRateRadSec += (targetPitchRate - pitchRateRadSec) * rateBlend
        yawRateRadSec += ((coordYawRate + rudderAndDiffJetYawRate) - yawRateRadSec) * rateBlend

        // Integrate SO(3) Body Basis:
        rotateBasisAroundAxis(fwdX, fwdY, fwdZ, rollRateRadSec * dt)
        rotateBasisAroundAxis(rightX, rightY, rightZ, pitchRateRadSec * dt)
        rotateBasisAroundAxis(0f, 1f, 0f, coordYawRate * dt)
        rotateBasisAroundAxis(upX, upY, upZ, rudderAndDiffJetYawRate * dt)
        reorthonormalizeBodyBasis()

        // Updated body-frame Angle of Attack (`alpha`), smoothed cleanly against micro-step noise
        val vFwd = (relVx * fwdX + relVy * fwdY + relVz * fwdZ).coerceAtLeast(18.0f)
        val vUp = relVx * upX + relVy * upY + relVz * upZ
        val rawAlpha = atan2(-vUp, vFwd).coerceIn(-0.48f, 0.52f)
        angleOfAttackRad += (rawAlpha - angleOfAttackRad) * (1.0f - exp(-16.0f * dt))

        // Stage 131: True positive High-AoA stall warning ONLY when nose is above dive recovery (`pitchDeg > -4 deg`),
        // positive alpha exceeds critical threshold, AND speed is genuinely low (never false-triggering nose-down!).
        val warnAlpha = (if (effFlapsActive) 0.46f else 0.43f) - 0.08f * wingIceAccum01
        stallWarningActive = (angleOfAttackRad > warnAlpha && pitchDeg > -4.0f && (relTasMps < 46.0f || wingIceAccum01 > 0.62f))

        // Stage 131: Bank-compensated FBW lift authority so normal cruising & banked turns hold altitude cleanly
        // without plunging into an unrecoverable high-alpha sink, while wing icing genuinely degrades lift!
        val weightN = effMassKg * GRAVITY_SI
        val speedAuthority01 = ((relTasMps - 34.0f) / 38.0f).coerceIn(0.18f, 1.0f)
        val bankLiftFactor = (1.0f / cos(bankRad.coerceIn(-1.05f, 1.05f)).coerceAtLeast(0.48f)).coerceAtMost(1.85f)
        val trimLiftFloorN = if (cmdPitch >= -0.08f && pitchDeg > -18.0f) {
            weightN * bankLiftFactor * speedAuthority01 * iceLiftMul * 0.92f
        } else 0f
        val aeroLiftRawN = fluidSolver.airfoilLiftTotalN * cadLiftScale
        val liftN = max(aeroLiftRawN, trimLiftFloorN) +
            cmdPitch.coerceAtLeast(0.0f) * weightN * 0.92f * iceLiftMul +
            cmdPitch.coerceAtMost(0.0f) * weightN * 0.55f
        val rudderSideForceN = fluidSolver.airfoilSideForceN
        val maxAirframeThrust = dogfightSystem.playerAirframe.maxStaticThrustN
        val leftThrustN = 0.5f * maxAirframeThrust * leftJetThrust01 * (airDensityKgM3 / 1.225f).pow(0.72f)
        val rightThrustN = 0.5f * maxAirframeThrust * rightJetThrust01 * (airDensityKgM3 / 1.225f).pow(0.72f)
        val thrustN = leftThrustN + rightThrustN

        gLoadFactor = (liftN / weightN).coerceIn(-2.5f, 6.5f)

        // Relative fluid velocity unit vector `u_V` and true orthogonal aerodynamic lift unit vector `u_L perp u_V`:
        val invRelV = 1.0f / relTasMps
        val uxV = relVx * invRelV; val uyV = relVy * invRelV; val uzV = relVz * invRelV
        val upDotV = upX * uxV + upY * uyV + upZ * uzV
        var lxDir = upX - upDotV * uxV
        var lyDir = upY - upDotV * uyV
        var lzDir = upZ - upDotV * uzV
        val lNorm = sqrt(lxDir * lxDir + lyDir * lyDir + lzDir * lzDir)
        if (lNorm > 1.0e-4f) {
            lxDir /= lNorm; lyDir /= lNorm; lzDir /= lNorm
        } else {
            lxDir = upX; lyDir = upY; lzDir = upZ
        }

        val worldClimbAssistFy = cmdPitch.coerceAtLeast(0.0f) * weightN * 0.42f * iceLiftMul
        val lowAltBumpFy = lowAltTurbulence01 * weightN * 0.14f * sin(simTimeSec * 4.1f + posX * 0.008f)
        val fx = fwdX * thrustN + lxDir * liftN - uxV * dragN + rightX * rudderSideForceN
        val fy = fwdY * thrustN + lyDir * liftN + worldClimbAssistFy + lowAltBumpFy - uyV * dragN + rightY * rudderSideForceN - weightN
        val fz = fwdZ * thrustN + lzDir * liftN - uzV * dragN + rightZ * rudderSideForceN

        velX += (fx / effMassKg) * dt
        val rimeBuffetFy = if (wingIceAccum01 > 0.32f && !wingDeIceEnabled) {
            sin(simTimeSec * 23f) * (wingIceAccum01 - 0.32f) * 1.4f
        } else 0f
        velY += (fy / effMassKg + rimeBuffetFy) * dt
        velZ += (fz / effMassKg) * dt

        // Gentle aerodynamic flight-path alignment toward nose when cruising fast so velocity never lags 30° behind attitude
        val alignRate = (0.55f * speedAuthority01 * iceLiftMul).coerceIn(0.10f, 0.55f)
        val curSpdPre = sqrt(velX * velX + velY * velY + velZ * velZ).coerceAtLeast(34.0f)
        velX += (fwdX * curSpdPre - velX) * min(0.25f, alignRate * dt)
        velY += (fwdY * curSpdPre - velY) * min(0.25f, alignRate * dt * 0.85f)
        velZ += (fwdZ * curSpdPre - velZ) * min(0.25f, alignRate * dt)

        // Clamp airspeed envelope `[34 .. 196 m/s]` (`66 .. 381 knots`)
        val newSpd = sqrt(velX * velX + velY * velY + velZ * velZ)
        if (newSpd > 196.0f) {
            val s = 196.0f / newSpd
            velX *= s; velY *= s; velZ *= s
        } else if (newSpd < 34.0f) {
            velX = fwdX * 35.0f; velY = fwdY * 35.0f; velZ = fwdZ * 35.0f
        }

        posX += velX * dt
        posY += velY * dt
        posZ += velZ * dt

        // Safe terrain cushion so flying low skims valleys cleanly without crashing the UI
        val minClearAlt = terrainElevationAt(posX, posZ) + 28.0f
        if (posY < minClearAlt) {
            posY = minClearAlt
            if (velY < 0f) velY = 2.0f
            if (fwdY < 0.04f) {
                fwdY = 0.05f
                reorthonormalizeBodyBasis()
            }
        }
        if (posY > 8200.0f) {
            posY = 8200.0f
            if (velY > 0f) velY = 0f
        }
    }

    private fun rotateVectorAroundAxis(
        vx: Float, vy: Float, vz: Float,
        ax: Float, ay: Float, az: Float,
        angleRad: Float,
        out: FloatArray,
    ) {
        val c = cos(angleRad)
        val s = sin(angleRad)
        val dot = vx * ax + vy * ay + vz * az
        val cx = ay * vz - az * vy
        val cy = az * vx - ax * vz
        val cz = ax * vy - ay * vx
        out[0] = vx * c + cx * s + ax * dot * (1.0f - c)
        out[1] = vy * c + cy * s + ay * dot * (1.0f - c)
        out[2] = vz * c + cz * s + az * dot * (1.0f - c)
    }

    private val rotTmp = FloatArray(3)

    private fun rotateBasisAroundAxis(axRaw: Float, ayRaw: Float, azRaw: Float, angleRad: Float) {
        if (abs(angleRad) < 1.0e-6f) return
        val len = sqrt(axRaw * axRaw + ayRaw * ayRaw + azRaw * azRaw).coerceAtLeast(1.0e-5f)
        val ax = axRaw / len; val ay = ayRaw / len; val az = azRaw / len
        rotateVectorAroundAxis(fwdX, fwdY, fwdZ, ax, ay, az, angleRad, rotTmp)
        fwdX = rotTmp[0]; fwdY = rotTmp[1]; fwdZ = rotTmp[2]
        rotateVectorAroundAxis(rightX, rightY, rightZ, ax, ay, az, angleRad, rotTmp)
        rightX = rotTmp[0]; rightY = rotTmp[1]; rightZ = rotTmp[2]
        rotateVectorAroundAxis(upX, upY, upZ, ax, ay, az, angleRad, rotTmp)
        upX = rotTmp[0]; upY = rotTmp[1]; upZ = rotTmp[2]
    }

    private fun reorthonormalizeBodyBasis() {
        val fLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ).coerceAtLeast(1.0e-5f)
        fwdX /= fLen; fwdY /= fLen; fwdZ /= fLen
        // Gram-Schmidt Right orthogonal to Fwd
        val rDotF = rightX * fwdX + rightY * fwdY + rightZ * fwdZ
        rightX -= rDotF * fwdX; rightY -= rDotF * fwdY; rightZ -= rDotF * fwdZ
        val rLen = sqrt(rightX * rightX + rightY * rightY + rightZ * rightZ).coerceAtLeast(1.0e-5f)
        rightX /= rLen; rightY /= rLen; rightZ /= rLen
        // Up = Fwd x Right (Wait: in right-handed +X=East(Right), +Y=Up, -Z=North(Fwd): Fwd=(0,0,-1), Right=(1,0,0) -> Right x Fwd = (0,-1,0)? Let's check!)
        // Check: Right=(1,0,0), Fwd=(0,0,-1): Fwd x Right = (0*0 - (-1)*0, (-1)*1 - 0*0, 0*0 - 0*1) = (0, -1, 0), whereas Right x Fwd = (0, +1, 0)!
        upX = rightY * fwdZ - rightZ * fwdY
        upY = rightZ * fwdX - rightX * fwdZ
        upZ = rightX * fwdY - rightY * fwdX
    }

    fun wrapCloudDelta(delta: Float): Float = wrapSignedCloudCoord(delta)

    private fun wrapSignedCloudCoord(delta: Float): Float {
        var d = delta % CLOUD_WRAP_SPAN_M
        if (d > HALF_CLOUD_SPAN_M) d -= CLOUD_WRAP_SPAN_M
        if (d < -HALF_CLOUD_SPAN_M) d += CLOUD_WRAP_SPAN_M
        return d
    }

    /**
     * Evaluates Beer-Lambert solar shadow transmittance `T_sun in [0.22, 1.0]` at terrain coordinate `(wx, wy, wz)`:
     *   - Projects upward along the 3D sunlight vector `+(sunDirX, sunDirY, sunDirZ)` to each cloud's altitude `c.baseY`.
     *   - Shadow attenuation is proportional to each cloud's physical `opticalDensity01` & `morphology.extinctionCoeff`
     *     (deep dark shadows beneath dense Cumulus/Congestus, delicate translucent shadows beneath Wispy Cirrus/Veil!).
     */
    fun sampleSunlightCloudShadowTransmittance(wx: Float, wy: Float, wz: Float, activeClouds: Int): Float {
        if (sunDirY <= 0.05f) return 1.0f
        val safeSinEl = sunDirY.coerceAtLeast(0.16f)
        val invSin = 1.0f / safeSinEl
        val limit = min(activeClouds, cloudPool.size)
        var opticalDepthTau = 0.0f
        for (i in 0 until limit) {
            val c = cloudPool[i]
            val dy = c.baseY - wy
            if (dy <= 15.0f) continue
            val tRay = dy * invSin
            val hitX = wx + sunDirX * tRay
            val hitZ = wz + sunDirZ * tRay
            val dx = wrapSignedCloudCoord(hitX - c.relX)
            val dz = wrapSignedCloudCoord(hitZ - c.relZ)
            val rx = if (c.morphology.isWispy) c.radiusH * 1.25f else c.radiusH * 0.92f
            val rz = if (c.morphology.isWispy) c.radiusH * 0.52f else c.radiusH * 0.92f
            val normSq = (dx * dx) / (rx * rx) + (dz * dz) / (rz * rz)
            if (normSq < 1.0f) {
                val w = 1.0f - normSq
                opticalDepthTau += c.morphology.extinctionCoeff * c.opticalDensity01 * w * w
                if (opticalDepthTau > 1.6f) break
            }
        }
        return exp(-opticalDepthTau).coerceIn(0.22f, 1.0f)
    }

    private fun evaluateCloudImmersionAndAdvection(dt: Float, lod: SimLodPreset) {
        val activeClouds = lod.cloudClusterCount.coerceIn(16, cloudPool.size)
        val windU = 9.5f  // Westerly upper-air drift [m/s]
        val windW = 3.2f

        var maxClusterDensity = 0.0f
        val playerJetActive = (ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET)
        val thrustAvg = 0.5f * (leftJetThrust01 + rightJetThrust01)

        for (i in 0 until activeClouds) {
            val c = cloudPool[i]
            // Advect cloud by ambient upper-air wind PLUS decaying jet-wake momentum velocity!
            c.relX = wrapSignedCloudCoord(c.relX + (windU + c.wakeVelX) * dt)
            c.relZ = wrapSignedCloudCoord(c.relZ + (windW + c.wakeVelZ) * dt)
            c.baseY = (c.baseY + c.wakeVelY * dt).coerceIn(420f, 3850f)

            // Eddy-viscosity relaxation of jet-wake velocity & cloud parting tunnel (~8.5s relaxation constant)
            val decay = (1.0f - 0.24f * dt).coerceIn(0.75f, 0.998f)
            c.wakeVelX *= decay
            c.wakeVelY *= decay
            c.wakeVelZ *= decay
            // Persistent airfoil-cleaved cloud canyon relaxes slowly (~14 s) while forward-dragged fog tendrils advect & diffuse!
            c.wakeParting01 *= (1.0f - 0.072f * dt).coerceIn(0.86f, 0.999f)
            if (c.wakeParting01 > 0.02f) {
                c.wakeSwirlRad = (c.wakeSwirlRad + (1.8f + 3.6f * c.wakeParting01) * dt) % (2.0f * PI.toFloat())
            }
            if (c.draggedFogMass01 > 0.01f) {
                c.dragDispX = (c.dragDispX + c.dragVelX * dt).coerceIn(-c.radiusH * 1.45f, c.radiusH * 1.45f)
                c.dragDispY = (c.dragDispY + c.dragVelY * dt).coerceIn(-c.thicknessV * 1.25f, c.thicknessV * 1.25f)
                c.dragDispZ = (c.dragDispZ + c.dragVelZ * dt).coerceIn(-c.radiusH * 1.45f, c.radiusH * 1.45f)
                val dragDecay = exp(-3.4f * dt)
                c.dragVelX *= dragDecay
                c.dragVelY *= dragDecay
                c.dragVelZ *= dragDecay
                c.draggedFogMass01 *= exp(-2.8f * dt)
            } else {
                c.draggedFogMass01 = 0f
                c.dragDispX *= 0.75f; c.dragDispY *= 0.75f; c.dragDispZ *= 0.75f
            }

            // Compute physical condensed cloud density `rho_c` & parcel-to-atmosphere density differential `delta_rho` at cloud altitude
            val centerAlt = c.baseY + c.thicknessV * 0.45f
            val clTempK = (288.15f - 0.0065f * centerAlt.coerceIn(0f, 8500f)).coerceAtLeast(218f)
            val clAtmRho = (1.225f * (clTempK / 288.15f).pow(4.25588f)).coerceIn(0.35f, 1.25f)
            c.liquidWaterDensityKgM3 = when (c.morphology) {
                VolumetricCloudMorphology.WISPY_CIRRUS -> 0.00018f + 0.00035f * c.opticalDensity01
                VolumetricCloudMorphology.WISPY_VEIL_STRATUS -> 0.00035f + 0.00065f * c.opticalDensity01
                VolumetricCloudMorphology.CUMULUS_HUMILIS -> 0.00065f + 0.00145f * c.opticalDensity01
                VolumetricCloudMorphology.CUMULUS_CONGESTUS -> 0.00110f + 0.00240f * c.opticalDensity01
            }
            // Humid buoyant core (virtual temperature + latent heat) minus condensed water mass loading
            val virtualBuoyancyDelta = -clAtmRho * ((1.15f * c.opticalDensity01 + 0.0055f * clTempK * c.opticalDensity01) / clTempK)
            c.atmDensityDiffKgM3 = (virtualBuoyancyDelta + c.liquidWaterDensityKgM3).coerceIn(-0.048f, 0.032f)

            // 1) Player Jet Airfoils -> Spanwise Cloud Cutting, Bank-Plane Cleavage & Forward Boundary-Layer Cloud Drag!
            val dx = wrapSignedCloudCoord(c.relX - posX)
            val dz = wrapSignedCloudCoord(c.relZ - posZ)
            val bowLeadM = (airspeedMps * 0.55f).coerceIn(24f, 145f)
            val leadDx = wrapSignedCloudCoord(c.relX - (posX + fwdX * bowLeadM))
            val leadDz = wrapSignedCloudCoord(c.relZ - (posZ + fwdZ * bowLeadM))
            val dy = posY - centerAlt
            val leadDy = (posY + fwdY * bowLeadM * 0.5f) - centerAlt
            val bodyNormSq = (dx * dx + dz * dz) / (c.radiusH * c.radiusH) +
                (dy * dy) / ((c.thicknessV * 0.84f) * (c.thicknessV * 0.84f))
            val leadNormSq = (leadDx * leadDx + leadDz * leadDz) / (c.radiusH * c.radiusH) +
                (leadDy * leadDy) / ((c.thicknessV * 0.86f) * (c.thicknessV * 0.86f))
            val normDistSq = min(bodyNormSq, leadNormSq)

            if (normDistSq < 2.25f) {
                val distNorm = sqrt(normDistSq.coerceAtLeast(0f))
                if (bodyNormSq < 1.35f) {
                    val densityWeight = (0.55f + 220f * c.liquidWaterDensityKgM3).coerceIn(0.45f, 1.25f)
                    val localD = ((1.0f - sqrt(bodyNormSq.coerceAtLeast(0f)) / 1.16f) * c.opticalDensity01 * densityWeight).coerceIn(0f, 1f)
                    if (localD > maxClusterDensity) maxClusterDensity = localD
                }
                if (playerJetActive) {
                    val proximity = (1.0f - distNorm / 1.50f).coerceIn(0f, 1f)
                    val speedFactor = (airspeedMps / 84.0f).coerceIn(0.35f, 2.5f)
                    val airfoilLiftLoad = 0.72f + 0.36f * abs(gLoadFactor) + 0.45f * abs(fluidSolver.airfoilClTotal)
                    val vortexGain = proximity * speedFactor * airfoilLiftLoad
                    // Airfoils cleave cloud mass orthogonal to the wings AND drag/entrain cloud fog forward along `+(velX, velY, velZ)`!
                    val crossDot = dx * rightX + dz * rightZ
                    val latSign = if (crossDot >= 0f) 1f else -1f
                    val outUx = rightX * latSign * 0.68f + (dx / sqrt(dx * dx + dz * dz).coerceAtLeast(8.0f)) * 0.32f
                    val outUz = rightZ * latSign * 0.68f + (dz / sqrt(dx * dx + dz * dz).coerceAtLeast(8.0f)) * 0.32f
                    // Stronger forward drag coupling (`0.34 * vel`) so the cloud visibly stretches and gets dragged along by the jet!
                    c.wakeVelX = (c.wakeVelX + (velX * 0.34f + outUx * 38.0f) * vortexGain * dt).coerceIn(-68f, 68f)
                    c.wakeVelZ = (c.wakeVelZ + (velZ * 0.34f + outUz * 38.0f) * vortexGain * dt).coerceIn(-68f, 68f)
                    c.wakeVelY = (c.wakeVelY + (velY * 0.28f - 7.5f) * vortexGain * dt).coerceIn(-22f, 22f)

                    val newPart = (proximity * 1.45f * speedFactor.coerceAtMost(1.50f)).coerceIn(0f, 1.0f)
                    if (newPart >= c.wakeParting01 * 0.72f) {
                        c.cutFwdX = fwdX; c.cutFwdY = fwdY; c.cutFwdZ = fwdZ
                        c.cutOffsetRelX = (-dx).coerceIn(-c.radiusH * 0.76f, c.radiusH * 0.76f)
                        c.cutOffsetRelZ = (-dz).coerceIn(-c.radiusH * 0.76f, c.radiusH * 0.76f)
                        c.cutBankRollRad = bankRollDeg * (PI.toFloat() / 180.0f)
                    }
                    c.wakeParting01 = max(c.wakeParting01, newPart)
                    c.wakeSwirlRad = (c.wakeSwirlRad + vortexGain * 5.2f * dt) % (2.0f * PI.toFloat())

                    // Entrain & drag sheared fog filaments forward along the aircraft's velocity vector!
                    if (bodyNormSq < 1.45f) {
                        val dragPickup = (proximity * (0.55f + 0.45f * c.opticalDensity01)).coerceIn(0f, 1f)
                        if (dragPickup > c.draggedFogMass01 * 0.65f) {
                            c.draggedFogMass01 = max(c.draggedFogMass01, dragPickup)
                            c.dragVelX = velX * (0.48f + 0.14f * thrustAvg)
                            c.dragVelY = velY * 0.44f - 2.4f * abs(fluidSolver.airfoilClTotal)
                            c.dragVelZ = velZ * (0.48f + 0.14f * thrustAvg)
                        }
                    }
                }
            }

            // 2) AI Squadron Dogfight Jets also carve wakes & push clouds as they dogfight through the cloud deck!
            for (bi in 0 until FlightDogfightAndMissionSystem.MAX_BANDITS) {
                val bandit = dogfightSystem.bandits[bi]
                if (!bandit.active) continue
                val bdx = wrapSignedCloudCoord(c.relX - bandit.posX)
                val bdz = wrapSignedCloudCoord(c.relZ - bandit.posZ)
                val bdy = bandit.posY - centerAlt
                val bNormSq = (bdx * bdx + bdz * bdz) / (c.radiusH * c.radiusH) +
                    (bdy * bdy) / ((c.thicknessV * 0.78f) * (c.thicknessV * 0.78f))
                if (bNormSq < 1.55f) {
                    val bProx = (1.0f - sqrt(bNormSq) / 1.25f).coerceIn(0f, 1f)
                    val bRad = sqrt(bdx * bdx + bdz * bdz).coerceAtLeast(8.0f)
                    c.wakeVelX = (c.wakeVelX + (bdx / bRad) * 30f * bProx * dt).coerceIn(-48f, 48f)
                    c.wakeVelZ = (c.wakeVelZ + (bdz / bRad) * 30f * bProx * dt).coerceIn(-48f, 48f)
                    val bPart = (bProx * 0.94f).coerceIn(0f, 0.94f)
                    if (bPart > c.wakeParting01) {
                        c.cutFwdX = bandit.fwdX; c.cutFwdY = bandit.fwdY; c.cutFwdZ = bandit.fwdZ
                        c.cutOffsetRelX = (-bdx).coerceIn(-c.radiusH * 0.65f, c.radiusH * 0.65f)
                        c.cutOffsetRelZ = (-bdz).coerceIn(-c.radiusH * 0.65f, c.radiusH * 0.65f)
                        c.wakeParting01 = bPart
                    }
                }
            }
        }

        // Cloud immersion driven strictly by active cluster overlap and decays rapidly in clear air
        val targetImmersion = (maxClusterDensity * 0.92f).coerceIn(0.0f, 1.0f)
        inCloudImmersion01 = if (targetImmersion >= inCloudImmersion01) {
            inCloudImmersion01 + (targetImmersion - inCloudImmersion01) * 0.45f
        } else {
            (inCloudImmersion01 * exp(-dt * 4.5f)).coerceAtLeast(targetImmersion)
        }
        val eyeCloudOcc = computeCloudSegmentOcclusion01(camEyeX, camEyeY, camEyeZ, camEyeX + camFwdX * 18f, camEyeY + camFwdY * 18f, camEyeZ + camFwdZ * 18f)
        val tgtVpFog = max(inCloudImmersion01, eyeCloudOcc * 0.96f).coerceIn(0.0f, 1.0f)
        viewportCloudFog01 += (tgtVpFog - viewportCloudFog01) * (1.0f - exp(-5.2f * dt)).coerceIn(0.05f, 1.0f)
        val segJetOcc = computeCloudSegmentOcclusion01(camEyeX, camEyeY, camEyeZ, renderPosX, renderPosY, renderPosZ)
        val tgtHide = max(viewportCloudFog01 * 1.15f, segJetOcc * 1.08f).coerceIn(0.0f, 1.0f)
        playerJetCloudHide01 += (tgtHide - playerJetCloudHide01) * (1.0f - exp(-6.5f * dt)).coerceIn(0.06f, 1.0f)
        aboveCloudFraction01 = ((posY - (CLOUD_TOP_ALT_M - 80.0f)) / 240.0f).coerceIn(0.0f, 1.0f)
    }

    fun advanceTimeOfDayHours(deltaHours: Float) {
        localClockHours = ((localClockHours + deltaHours) % 24.0f + 24.0f) % 24.0f
        updateCelestialAndSkyColors(0.01f)
    }

    /**
     * Immediately levels wings, trims pitch to +2.5 deg climb/level attitude along current compass heading,
     * damps angular rates, enforces safe cruise throttle, and engages Cruise Level Trim autopilot.
     */
    fun stabilizeWingsLevelAndTrim() {
        val hLen = sqrt(fwdX * fwdX + fwdZ * fwdZ)
        val hx = if (hLen > 1.0e-4f) (fwdX / hLen) else 0.0f
        val hz = if (hLen > 1.0e-4f) (fwdZ / hLen) else -1.0f
        val trimPitchRad = 2.5f * (PI.toFloat() / 180.0f)
        val cp = cos(trimPitchRad)
        val sp = sin(trimPitchRad)

        fwdX = hx * cp
        fwdY = sp
        fwdZ = hz * cp
        rightX = -hz
        rightY = 0.0f
        rightZ = hx
        upX = -hx * sp
        upY = cp
        upZ = -hz * sp
        reorthonormalizeBodyBasis()

        pitchRateRadSec = 0.0f
        rollRateRadSec = 0.0f
        yawRateRadSec = 0.0f
        yokeRollInput = 0.0f
        yokePitchInput = 0.0f
        rudderInput = 0.0f
        flapShiftInput = 0.0f
        throttleShiftRightInput = 0.0f
        throttle01 = throttle01.coerceAtLeast(0.62f)
        val cruiseSpd = airspeedMps.coerceAtLeast(78.0f)
        velX = fwdX * cruiseSpd
        velY = fwdY * cruiseSpd
        velZ = fwdZ * cruiseSpd
        verticalSpeedMps = velY
        pitchDeg = 2.5f
        bankRollDeg = 0.0f
        autopilotMode = FlightAutopilotMode.CRUISE_LEVEL_TRIM

        prevFwdX = fwdX; prevFwdY = fwdY; prevFwdZ = fwdZ
        prevRightX = rightX; prevRightY = rightY; prevRightZ = rightZ
        prevUpX = upX; prevUpY = upY; prevUpZ = upZ
        renderFwdX = fwdX; renderFwdY = fwdY; renderFwdZ = fwdZ
        renderRightX = rightX; renderRightY = rightY; renderRightZ = rightZ
        renderUpX = upX; renderUpY = upY; renderUpZ = upZ
        camBasisInitialized = false
    }

    fun formatTacticalFlightTelemetryReport(): String {
        val aoaDeg = angleOfAttackRad * (180.0f / PI.toFloat())
        val fs = fluidSolver
        val df = dogfightSystem
        return String.format(
            Locale.US,
            "%s | TAS %.1f m/s (M%.2f) | ALT %.0f m (VS %+.1f m/s) | HDG %03.0f° Pitch %+.1f° Bank %+.1f° | AoA %+.1f° CL %.2f | NS |u|=%.1f m/s Δρ=%+.3f kg/m³ | AP=%s | Seeker=%s Fox2=%d",
            df.playerAirframe.shortCode,
            airspeedMps,
            machNumber,
            posY,
            verticalSpeedMps,
            headingCompassDeg,
            pitchDeg,
            bankRollDeg,
            aoaDeg,
            fs.airfoilClTotal,
            fs.localFluidSpeedMps,
            fs.localCloudAtmDensityDiffKgM3,
            autopilotMode.label,
            df.seekerState.hudTag,
            df.missilesRemaining,
        )
    }

    private fun updateCelestialAndSkyColors(dt: Float) {
        if (diurnalAutoCycle) {
            localClockHours = (localClockHours + timeRateHoursPerSec * dt) % 24.0f
        }
        // Bellingham ~48.7519 deg N, -122.4787 deg W real-time J2000 ephemeris locked to localClockHours
        if (skySnapshot == null || abs(localClockHours - lastSnapClockHours) > 0.015f) {
            val utcMidnight = (System.currentTimeMillis() / 86_400_000L) * 86_400_000L
            val epoch = utcMidnight + ((localClockHours - (-122.4787f / 15f)) * 3_600_000f).toLong()
            skySnapshot = com.senvia.workspace.sky.SenviaSkyEphemeris.snapshot(epoch, 48.7519, -122.4787)
            lastSnapClockHours = localClockHours
        }
        val snap = skySnapshot
        if (snap != null) {
            sunElevationDeg = snap.sun.altDeg
            sunDirX = snap.sun.worldX
            sunDirY = snap.sun.worldY
            sunDirZ = snap.sun.worldZ
            moonDirX = snap.moon.worldX
            moonDirY = snap.moon.worldY
            moonDirZ = snap.moon.worldZ
        } else {
            val hourAngle = ((localClockHours - 12.15f) / 24.0f) * GrovePiTessellationMath.TWO_PI_F
            val latRad = 48.75f * (PI.toFloat() / 180.0f)
            val declRad = 0.22f
            val sinEl = (sin(latRad) * sin(declRad) + cos(latRad) * cos(declRad) * cos(hourAngle)).coerceIn(-1f, 1f)
            val elRad = asin(sinEl)
            sunElevationDeg = elRad * (180.0f / PI.toFloat())
            val azRad = atan2(-cos(declRad) * sin(hourAngle), (sin(declRad) - sin(latRad) * sinEl).coerceAtLeast(-1f))
            val ce = cos(elRad)
            sunDirX = ce * sin(azRad)
            sunDirY = sinEl
            sunDirZ = -ce * cos(azRad)

            val moonHourAngle = hourAngle + 2.72f
            val sinMoonEl = (sin(latRad) * sin(-declRad * 0.7f) + cos(latRad) * cos(declRad) * cos(moonHourAngle)).coerceIn(-1f, 1f)
            val moonElRad = asin(sinMoonEl)
            val moonAz = moonHourAngle + 0.4f
            moonDirX = cos(moonElRad) * sin(moonAz)
            moonDirY = sinMoonEl
            moonDirZ = -cos(moonElRad) * cos(moonAz)
        }

        // Stage 123: Brighter Stars — star visibility ramps up crisply through golden dusk/twilight
        // (`sunElevationDeg < +7.5 deg -> -9 deg`) with concave luminance curve & high-altitude clarity boost!
        val rawStarVis = ((7.5f - sunElevationDeg) / 16.5f).coerceIn(0.0f, 1.0f)
        val aboveBoost = 0.92f + 0.14f * aboveCloudFraction01
        starVisibility01 = (Math.pow(rawStarVis.toDouble(), 0.72).toFloat() * aboveBoost).coerceIn(0.0f, 1.0f)

        // Continuous Day -> Golden Twilight -> Deep Starry Night Sky Palette (darkens slightly with high altitude!)
        val altDarken = (1.0f - (posY / 14000.0f)).coerceIn(0.76f, 1.0f)
        if (sunElevationDeg >= 10.0f) {
            val t = ((sunElevationDeg - 10.0f) / 38.0f).coerceIn(0f, 1f)
            skyZenithArgb = blendRgb(0xFF144580.toInt(), 0xFF0B3572.toInt(), t, altDarken)
            skyHorizonArgb = blendRgb(0xFF8CC4E8.toInt(), 0xFF74B9E6.toInt(), t, 1.0f)
        } else if (sunElevationDeg >= -2.5f) {
            // Golden Hour / Sunset-Sunrise Fire Band
            val t = ((sunElevationDeg + 2.5f) / 12.5f).coerceIn(0f, 1f)
            skyZenithArgb = blendRgb(0xFF121C42.toInt(), 0xFF144580.toInt(), t, altDarken)
            skyHorizonArgb = blendRgb(0xFFE06D3B.toInt(), 0xFF8CC4E8.toInt(), t, 1.0f)
        } else if (sunElevationDeg >= -13.0f) {
            // Civil -> Nautical Twilight Indigo & Rose-Amber Horizon
            val t = ((sunElevationDeg + 13.0f) / 10.5f).coerceIn(0f, 1f)
            skyZenithArgb = blendRgb(0xFF040916.toInt(), 0xFF121C42.toInt(), t, altDarken)
            skyHorizonArgb = blendRgb(0xFF10203A.toInt(), 0xFFE06D3B.toInt(), t, 1.0f)
        } else {
            // Deep Starlight Night
            skyZenithArgb = blendRgb(0xFF02050E.toInt(), 0xFF040916.toInt(), 0.3f, altDarken)
            skyHorizonArgb = 0xFF0B182E.toInt()
        }
    }

    private fun blendRgb(c0: Int, c1: Int, tRaw: Float, brightness: Float): Int {
        val t = tRaw.coerceIn(0f, 1f)
        val r = (((Color.red(c0) + (Color.red(c1) - Color.red(c0)) * t) * brightness).toInt()).coerceIn(0, 255)
        val g = (((Color.green(c0) + (Color.green(c1) - Color.green(c0)) * t) * brightness).toInt()).coerceIn(0, 255)
        val b = (((Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * t) * brightness).toInt()).coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    fun updateCameraBasis() {
        if (!camBasisInitialized) {
            camSmoothedFwdX = renderFwdX; camSmoothedFwdY = renderFwdY; camSmoothedFwdZ = renderFwdZ
            camSmoothedUpX = renderUpX; camSmoothedUpY = renderUpY; camSmoothedUpZ = renderUpZ
            camBasisInitialized = true
        } else {
            // Exact frame-rate-independent exponential angular chase smoothing (`1 - exp(-12 * dt)`)
            // anchored directly to `renderPos`: zero translational lag jitter between aircraft and camera!
            val chaseBlend = (1.0f - exp(-12.0f * lastFrameDtSec)).coerceIn(0.05f, 1.0f)
            camSmoothedFwdX += (renderFwdX - camSmoothedFwdX) * chaseBlend
            camSmoothedFwdY += (renderFwdY - camSmoothedFwdY) * chaseBlend
            camSmoothedFwdZ += (renderFwdZ - camSmoothedFwdZ) * chaseBlend
            val sfLen = sqrt(camSmoothedFwdX * camSmoothedFwdX + camSmoothedFwdY * camSmoothedFwdY + camSmoothedFwdZ * camSmoothedFwdZ).coerceAtLeast(1.0e-5f)
            camSmoothedFwdX /= sfLen; camSmoothedFwdY /= sfLen; camSmoothedFwdZ /= sfLen

            camSmoothedUpX += (renderUpX - camSmoothedUpX) * chaseBlend
            camSmoothedUpY += (renderUpY - camSmoothedUpY) * chaseBlend
            camSmoothedUpZ += (renderUpZ - camSmoothedUpZ) * chaseBlend
            val suLen = sqrt(camSmoothedUpX * camSmoothedUpX + camSmoothedUpY * camSmoothedUpY + camSmoothedUpZ * camSmoothedUpZ).coerceAtLeast(1.0e-5f)
            camSmoothedUpX /= suLen; camSmoothedUpY /= suLen; camSmoothedUpZ /= suLen
        }

        when (cameraMode) {
            FlightCameraMode.CHASE_3D -> {
                camEyeX = renderPosX - camSmoothedFwdX * 15.5f + camSmoothedUpX * 4.2f
                camEyeY = renderPosY - camSmoothedFwdY * 15.5f + camSmoothedUpY * 4.2f
                camEyeZ = renderPosZ - camSmoothedFwdZ * 15.5f + camSmoothedUpZ * 4.2f

                val lookX = renderPosX + renderFwdX * 24.0f
                val lookY = renderPosY + renderFwdY * 24.0f
                val lookZ = renderPosZ + renderFwdZ * 24.0f
                val dx = lookX - camEyeX; val dy = lookY - camEyeY; val dz = lookZ - camEyeZ
                val fLen = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.0e-4f)
                camFwdX = dx / fLen; camFwdY = dy / fLen; camFwdZ = dz / fLen

                val mixUpX = camSmoothedUpX * 0.38f
                val mixUpY = camSmoothedUpY * 0.38f + 0.62f
                val mixUpZ = camSmoothedUpZ * 0.38f
                var rx = camFwdY * mixUpZ - camFwdZ * mixUpY
                var ry = camFwdZ * mixUpX - camFwdX * mixUpZ
                var rz = camFwdX * mixUpY - camFwdY * mixUpX
                val rLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1.0e-4f)
                rx /= rLen; ry /= rLen; rz /= rLen
                camRightX = rx; camRightY = ry; camRightZ = rz

                camUpX = camRightY * camFwdZ - camRightZ * camFwdY
                camUpY = camRightZ * camFwdX - camRightX * camFwdZ
                camUpZ = camRightX * camFwdY - camRightY * camFwdX
            }
            FlightCameraMode.COCKPIT_HUD -> {
                camEyeX = renderPosX + renderFwdX * 1.4f + renderUpX * 0.85f
                camEyeY = renderPosY + renderFwdY * 1.4f + renderUpY * 0.85f
                camEyeZ = renderPosZ + renderFwdZ * 1.4f + renderUpZ * 0.85f
                camFwdX = renderFwdX; camFwdY = renderFwdY; camFwdZ = renderFwdZ
                camRightX = renderRightX; camRightY = renderRightY; camRightZ = renderRightZ
                camUpX = renderUpX; camUpY = renderUpY; camUpZ = renderUpZ
            }
            FlightCameraMode.WING_VIEW -> {
                camEyeX = renderPosX + renderRightX * 5.8f - renderFwdX * 2.2f + renderUpX * 1.1f
                camEyeY = renderPosY + renderRightY * 5.8f - renderFwdY * 2.2f + renderUpY * 1.1f
                camEyeZ = renderPosZ + renderRightZ * 5.8f - renderFwdZ * 2.2f + renderUpZ * 1.1f
                val lookX = renderPosX + renderFwdX * 12.0f
                val lookY = renderPosY + renderFwdY * 12.0f
                val lookZ = renderPosZ + renderFwdZ * 12.0f
                val dx = lookX - camEyeX; val dy = lookY - camEyeY; val dz = lookZ - camEyeZ
                val fLen = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.0e-4f)
                camFwdX = dx / fLen; camFwdY = dy / fLen; camFwdZ = dz / fLen
                val rx = camFwdY * renderUpZ - camFwdZ * renderUpY
                val ry = camFwdZ * renderUpX - camFwdX * renderUpZ
                val rz = camFwdX * renderUpY - camFwdY * renderUpX
                val rLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1.0e-4f)
                camRightX = rx / rLen; camRightY = ry / rLen; camRightZ = rz / rLen
                camUpX = camRightY * camFwdZ - camRightZ * camFwdY
                camUpY = camRightZ * camFwdX - camRightX * camFwdZ
                camUpZ = camRightX * camFwdY - camRightY * camFwdX
            }
        }
        if (abs(freeLookYawOffsetRad) > 1e-4f || abs(freeLookPitchOffsetRad) > 1e-4f) {
            val cy = cos(freeLookYawOffsetRad); val sy = sin(freeLookYawOffsetRad)
            val yFx = camFwdX * cy + camRightX * sy
            val yFy = camFwdY * cy + camRightY * sy
            val yFz = camFwdZ * cy + camRightZ * sy
            val yRx = camRightX * cy - camFwdX * sy
            val yRy = camRightY * cy - camFwdY * sy
            val yRz = camRightZ * cy - camFwdZ * sy
            val cp = cos(freeLookPitchOffsetRad); val sp = sin(freeLookPitchOffsetRad)
            camFwdX = yFx * cp + camUpX * sp
            camFwdY = yFy * cp + camUpY * sp
            camFwdZ = yFz * cp + camUpZ * sp
            camRightX = yRx; camRightY = yRy; camRightZ = yRz
            camUpX = camUpX * cp - yFx * sp
            camUpY = camUpY * cp - yFy * sp
            camUpZ = camUpZ * cp - yFz * sp
        }
    }

    fun projectWorldPoint(wx: Float, wy: Float, wz: Float, wScreen: Float, hScreen: Float, out: FloatArray) {
        val rx = wx - camEyeX
        val ry = wy - camEyeY
        val rz = wz - camEyeZ
        val depth = rx * camFwdX + ry * camFwdY + rz * camFwdZ
        if (depth <= 1.5f) {
            out[3] = -1.0f
            return
        }
        val xCam = rx * camRightX + ry * camRightY + rz * camRightZ
        val yCam = rx * camUpX + ry * camUpY + rz * camUpZ
        // Reject extreme off-frustum grazing projections so Android Canvas hardware tessellator never wraps lines across the sky!
        if (abs(xCam) > depth * 3.8f || abs(yCam) > depth * 3.8f) {
            out[3] = -1.0f
            return
        }
        val focal = min(wScreen, hScreen) * 0.88f
        out[0] = wScreen * 0.5f + (xCam / depth) * focal
        out[1] = hScreen * 0.5f - (yCam / depth) * focal
        out[2] = focal / depth
        out[3] = depth
    }

    fun projectSkyDirection(dx: Float, dy: Float, dz: Float, wScreen: Float, hScreen: Float, out: FloatArray) {
        val depth = dx * camFwdX + dy * camFwdY + dz * camFwdZ
        if (depth <= 0.05f) {
            out[3] = -1.0f
            return
        }
        val xCam = dx * camRightX + dy * camRightY + dz * camRightZ
        val yCam = dx * camUpX + dy * camUpY + dz * camUpZ
        val focal = min(wScreen, hScreen) * 0.88f
        out[0] = wScreen * 0.5f + (xCam / depth) * focal
        out[1] = hScreen * 0.5f - (yCam / depth) * focal
        out[2] = 1.0f
        out[3] = depth
    }

    fun cloudStratumStatusLabel(): String = when {
        ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET -> "🪂 ${ejectSystem.phase.label}"
        posY < CLOUD_BASE_ALT_M - 40f -> "BELOW CLOUD DECK"
        posY <= CLOUD_TOP_ALT_M + 40f -> if (inCloudImmersion01 > 0.28f) "INSIDE VOLUMETRIC CLOUDS" else "PASSING CLOUD LAYER"
        posY < CIRRUS_DECK_ALT_M - 180f -> "ABOVE CLOUD SEA"
        else -> "HIGH STRATOSPHERE / CIRRUS"
    }
}

/**
 * Hardware-accelerated 3D Flight Simulator Canvas View (`SenviaFlightSimulatorView`):
 * Renders the 24h Day/Twilight/Night sky dome, inclined Milky Way band, 360 3D stars & constellations,
 * Sun & Moon, 3D triangulated mountain/coastal terrain + night valley lights, depth-sorted multi-deck
 * 3D volumetric clouds (below, *inside* with rushing vapor streaks, and *above* the sunlit/moonlit cloud sea!),
 * 3D triangulated aircraft with control surfaces & nav strobes, Flight Yoke + Throttle Quadrant, and Avionics HUD.
 */
class SenviaFlightSimulatorView(
    context: Context,
    val engine: SenviaFlightSimulatorEngine,
    private val tf: Typeface,
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = 10.4f * resources.displayMetrics.scaledDensity
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = tf
        textSize = 8.8f * resources.displayMetrics.scaledDensity
    }

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val p2 = FloatArray(4)
    private val p3 = FloatArray(4)
    private val starSx = FloatArray(SenviaFlightSimulatorEngine.MAX_STARS)
    private val starSy = FloatArray(SenviaFlightSimulatorEngine.MAX_STARS)
    private val starVis = BooleanArray(SenviaFlightSimulatorEngine.MAX_STARS)
    private val planeScreen = FloatArray(16 * 4)

    private val leftThumbRect = RectF()
    private val rightThumbRect = RectF()
    private val throttleRect = RectF()
    private val ejectBtnRect = RectF()
    private val cleanBtnRect = RectF()
    private val streamlineBtnRect = RectF()
    private val deIceBtnRect = RectF()
    private val fireMissileBtnRect = RectF()
    private val gunBtnRect = RectF()
    private val gunAutoBtnRect = RectF()
    private val flareBtnRect = RectF()
    private val hudBoxRect = RectF()
    private val flightMapRect = RectF()
    private val hudPath = Path()
    private val wispPath = Path()
    private val flightSkyRenderer = com.senvia.workspace.sky.SenviaSkyCanvasRenderer()
    private val flightSkyCam = com.senvia.workspace.sky.SkyCameraBasis()
    private val flightSkyParams = com.senvia.workspace.sky.SkyDrawParams()
    private val fogDstRect = RectF()
    private val fogPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var cachedTintRgb: Int = -1
    private var cachedTintFilter: LightingColorFilter? = null

    private fun drawSoftFogSheet(
        canvas: Canvas,
        bmp: Bitmap,
        cx: Float,
        cy: Float,
        halfW: Float,
        halfH: Float,
        rgb: Int,
        alpha: Int,
        rotDeg: Float = 0f,
    ) {
        val a = alpha.coerceIn(0, 255)
        if (a <= 3 || halfW <= 1.2f || halfH <= 1.2f) return
        val cleanRgb = rgb and 0x00FFFFFF
        if (cleanRgb != cachedTintRgb || cachedTintFilter == null) {
            cachedTintRgb = cleanRgb
            cachedTintFilter = LightingColorFilter(cleanRgb, 0)
        }
        fogPaint.colorFilter = cachedTintFilter
        fogPaint.alpha = a
        fogDstRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        if (abs(rotDeg) > 0.8f) {
            canvas.save()
            canvas.rotate(rotDeg, cx, cy)
            canvas.drawBitmap(bmp, null, fogDstRect, fogPaint)
            canvas.restore()
        } else {
            canvas.drawBitmap(bmp, null, fogDstRect, fogPaint)
        }
    }

    companion object {
        // Pre-baked 96x96 continuous Gaussian-FBM soft fog & mist kernels (`alpha -> 0` smoothly at r=1 -> ZERO hard bubble dots!)
        private val softFogSheetBitmap: Bitmap by lazy {
            val sz = 96
            val pixels = IntArray(sz * sz)
            val half = (sz - 1) * 0.5f
            for (y in 0 until sz) {
                val ny = (y - half) / half
                for (x in 0 until sz) {
                    val nx = (x - half) / half
                    val r2 = nx * nx + ny * ny
                    if (r2 >= 1.0f) {
                        pixels[y * sz + x] = 0
                    } else {
                        // Multi-octave cosine FBM vapor wisps modulating a smooth Gaussian falloff!
                        val fbm = 0.84f +
                            0.10f * sin(nx * 5.2f + ny * 3.4f) * cos(ny * 4.7f - nx * 2.6f) +
                            0.06f * cos(nx * 9.8f - ny * 7.1f)
                        val edgeTaper = (1.0f - r2) * (1.0f - r2)
                        val gauss = exp(-r2 * 2.35f) * edgeTaper * fbm
                        val a = (gauss * 255.0f).roundToInt().coerceIn(0, 255)
                        pixels[y * sz + x] = (a shl 24) or 0x00FFFFFF
                    }
                }
            }
            Bitmap.createBitmap(pixels, sz, sz, Bitmap.Config.ARGB_8888)
        }

        private val wispyMistFilamentBitmap: Bitmap by lazy {
            val sz = 96
            val pixels = IntArray(sz * sz)
            val half = (sz - 1) * 0.5f
            for (y in 0 until sz) {
                val ny = (y - half) / half
                for (x in 0 until sz) {
                    val nx = (x - half) / half
                    // Sheared horizontal mist ribbon with feathery turbulent tendrils
                    val shearY = ny + 0.16f * sin(nx * 3.6f)
                    val r2 = nx * nx * 0.92f + shearY * shearY * 1.85f
                    if (r2 >= 1.0f) {
                        pixels[y * sz + x] = 0
                    } else {
                        val streak = 0.76f + 0.24f * cos(shearY * 8.5f + sin(nx * 4.4f) * 1.8f)
                        val taper = (1.0f - r2) * (1.0f - r2)
                        val a = (exp(-r2 * 2.1f) * taper * streak * 235.0f).roundToInt().coerceIn(0, 255)
                        pixels[y * sz + x] = (a shl 24) or 0x00FFFFFF
                    }
                }
            }
            Bitmap.createBitmap(pixels, sz, sz, Bitmap.Config.ARGB_8888)
        }
    }

    private val depthPool = Array(SenviaFlightSimulatorEngine.MAX_CLOUDS + 10) { FlightDepthDrawItem() }

    private var leftThumbPointerId: Int = -1
    private var rightThumbPointerId: Int = -1
    private var throttlePointerId: Int = -1
    private var gunPointerId: Int = -1
    private var leftThumbNormX: Float = 0f
    private var leftThumbNormY: Float = 0f
    private var rightThumbNormX: Float = 0f
    private var rightThumbNormY: Float = 0f
    var openGlOverlayOnlyMode: Boolean = false
    var onControlsChanged: (() -> Unit)? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        SenviaSimulatorConfig.applySoftwareCanvasAa(canvas)
        val frameStartNs = System.nanoTime()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 12f || h <= 12f) return

        val fs = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val liveTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        hudPaint.typeface = liveTf
        smallPaint.typeface = liveTf
        hudPaint.textSize = 10.4f * resources.displayMetrics.scaledDensity * fs
        smallPaint.textSize = 8.8f * resources.displayMetrics.scaledDensity * fs
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val activeLod = SenviaSimulatorConfig.resolveActiveLodTier(engine.scheduler.emaFrameCpuMs)
        engine.updateCameraBasis()

        if (openGlOverlayOnlyMode) {
            // Hardware OpenGL ES 2.0 GLSurfaceView renders the 3D depth-buffered Flight & Dogfight world underneath!
            if (engine.inCloudImmersion01 > 0.05f) {
                drawInCloudVaporImmersion(canvas, w, h, d)
            }
            drawAvionicsHudAndFlightControls(canvas, w, h, d, activeLod)
            engine.scheduler.endRenderedFrame(frameStartNs)
            return
        }

        // 1) 24-Hour Day / Golden Sunset / Deep Night Atmospheric Sky Dome
        drawSkyDomeGradient(canvas, w, h)

        // 2) 3D Celestial Sphere: Milky Way Galactic Band, 360 Spectral Stars, Constellations, Moon & Sun!
        drawCelestialStarsMoonAndSun(canvas, w, h, d, activeLod)

        // 3) 3D Triangulated Pacific Northwest Mountain, River & Coastal Terrain + Night Harbor/Valley Lights!
        drawTriangulatedTerrainAndNightLights(canvas, w, h, d, activeLod)

        // 4) Multi-Deck 3D Volumetric Cloud Sea (Wispy & Cumulus), Aircraft, Ghost Jet & Steerable Parachute!
        drawVolumetricCloudsAndAircraft(canvas, w, h, d, activeLod)

        // 4B) Shared NOAA Weather: Rain Streaks, Variable Snowfall & Storm Gale 3D Forked Lightning!
        drawFlightWeatherPrecipitationAndLightning(canvas, w, h, d)

        // 4A) 3D Waypoint Sky-Gates, Heat-Seeking Missiles + Smoke Trails, Cannon Tracers, IR Flares & Explosions
        engine.dogfightSystem.draw3DWaypointsMissilesAndEffects(canvas, engine, w, h, d, fillPaint, linePaint, smallPaint)

        // 4B) 3D Atmospheric Fluid Wind Streamlines, Thermal Updrafts & Wingtip Vortex Ribbons
        engine.fluidSolver.drawFluidStreamlinesAndWingtipVortices(canvas, engine, w, h, d, linePaint)

        // 4C) Software 3D+ Transonic Prandtl-Glauert Mach Vapor Cone (`Mach 0.86..1.14`)
        if (engine.machVaporCone01 > 0.04f && engine.cameraMode != FlightCameraMode.COCKPIT_HUD) {
            val pCone = FloatArray(4)
            engine.projectWorldPoint(engine.renderPosX - engine.renderFwdX * 2.2f, engine.renderPosY - engine.renderFwdY * 2.2f, engine.renderPosZ - engine.renderFwdZ * 2.2f, w, h, pCone)
            if (pCone[3] > 1.0f) {
                val rPx = (5.2f * pCone[2]).coerceIn(10f * d, 92f * d)
                fillPaint.color = Color.argb((engine.machVaporCone01 * 135f).toInt().coerceIn(18, 150), 228, 245, 255)
                canvas.drawOval(pCone[0] - rPx, pCone[1] - rPx * 0.68f, pCone[0] + rPx, pCone[1] + rPx * 0.68f, fillPaint)
            }
        }

        // 4D) High-Mach Peripheral Airspeed Streaks & Afterburner Mach-Diamond Exhaust Glow
        drawHighSpeedMachStreaksAndAfterburnerGlow(canvas, w, h, d)

        // 5) In-Cloud Optical Vapor Immersion, Rushing Condensation Streaks & Mie Forward-Scatter Veil!
        drawInCloudVaporImmersion(canvas, w, h, d)

        // 6) Avionics Pitch-Ladder HUD, Cloud-Deck Altitude Tape, Yoke & Throttle Quadrant
        drawAvionicsHudAndFlightControls(canvas, w, h, d, activeLod)

        engine.scheduler.endRenderedFrame(frameStartNs)
    }

    private fun drawSkyDomeGradient(canvas: Canvas, w: Float, h: Float) {
        val altDark = ((engine.posY - 1500f) / 3000f).coerceIn(0f, 0.48f)
        val zenDark = lerpArgb(engine.skyZenithArgb, 0xFF030816.toInt(), altDark)
        val midSky = lerpArgb(zenDark, engine.skyHorizonArgb, 0.44f)
        val twilightFactor = if (engine.sunElevationDeg in -6.0f..22.0f) {
            (1.0f - abs(engine.sunElevationDeg - 6.0f) / 16.0f).coerceIn(0f, 1f)
        } else 0f
        val mieBand = lerpArgb(engine.skyHorizonArgb, 0xFFF7B96B.toInt(), twilightFactor * 0.38f)
        val groundNadir = lerpArgb(engine.skyHorizonArgb, 0xFF0E1B26.toInt(), 0.72f)

        // Stage 130: 6-DOF roll- & pitch-locked sky dome aligned 1:1 with the 3D terrain horizon (zero skydrift!)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val focal = min(w, h) * 0.88f
        val diagSpan = sqrt(w * w + h * h) * 1.25f
        val camPitchRad = asin(engine.camFwdY.coerceIn(-0.985f, 0.985f))
        val horizonY = cy + (camPitchRad * focal).coerceIn(-diagSpan * 0.85f, diagSpan * 0.85f)
        val skyTopY = horizonY - focal * 1.45f
        val nadirY = horizonY + focal * 0.85f
        val camRollDeg = atan2(engine.camRightY, engine.camUpY) * (180.0f / PI.toFloat())

        canvas.save()
        canvas.rotate(camRollDeg, cx, cy)
        fillPaint.shader = LinearGradient(
            0f, skyTopY, 0f, nadirY,
            intArrayOf(zenDark, midSky, mieBand, engine.skyHorizonArgb, groundNadir),
            floatArrayOf(0f, 0.34f, 0.58f, 0.64f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(cx - diagSpan, cy - diagSpan, cx + diagSpan, cy + diagSpan, fillPaint)
        fillPaint.shader = null
        canvas.restore()
    }

    private fun drawCelestialStarsMoonAndSun(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        lod: SimLodPreset,
    ) {
        val cat = com.senvia.workspace.sky.SenviaSkyCatalog.peek()
            ?: run { com.senvia.workspace.sky.SenviaSkyCatalog.preload(context); null }
        val snap = engine.skySnapshot
        if (cat != null && snap != null) {
            flightSkyCam.set(
                engine.camFwdX, engine.camFwdY, engine.camFwdZ,
                engine.camRightX, engine.camRightY, engine.camRightZ,
                engine.camUpX, engine.camUpY, engine.camUpZ,
                min(w, h) * 0.88f, w * 0.5f, h * 0.5f,
            )
            flightSkyParams.fullSphereVacuum = false
            flightSkyParams.overcast01 = (engine.flightPrecipIntensity01 * 0.75f * (1f - 0.92f * engine.aboveCloudFraction01)).coerceIn(0f, 0.95f)
            flightSkyParams.clarity01 = (1f - 0.80f * engine.inCloudImmersion01).coerceIn(0.12f, 1f)
            flightSkyParams.showConstellations = engine.showConstellations
            flightSkyParams.showLabels = engine.showConstellations && !engine.cleanViewMode
            flightSkyParams.cleanView = engine.cleanViewMode
            flightSkyParams.simTimeSec = engine.simTimeSec
            flightSkyParams.density = d
            flightSkyRenderer.draw(canvas, w, h, flightSkyCam, snap, cat, flightSkyParams)
            return
        }

        val starVis01 = engine.starVisibility01
        val starLimit = min(lod.starCatalogCount, engine.stars.size)

        // 2A) Stage 130: 6-DOF World-Locked Composite Milky Way + 3D Projected Planets + Inertial Navigational Stars!
        if (starVis01 > 0.03f) {
            val cloudAtten = (1.0f - 0.78f * engine.inCloudImmersion01).coerceIn(0.18f, 1.0f)
            val effVis = starVis01 * cloudAtten
            val focal = min(w, h) * 0.88f
            SenviaCelestialBackdropCompositor.drawCompositeMilkyWayBackdrop6Dof(
                canvas = canvas,
                w = w,
                h = h,
                camFwdX = engine.camFwdX,
                camFwdY = engine.camFwdY,
                camFwdZ = engine.camFwdZ,
                camRightY = engine.camRightY,
                camUpY = engine.camUpY,
                focalPx = focal,
                alpha01 = effVis,
            )
            SenviaCelestialBackdropCompositor.drawVisiblePlanetsProjected3D(
                canvas = canvas,
                w = w,
                h = h,
                starVis01 = effVis,
                d = d,
                fillPaint = fillPaint,
                linePaint = linePaint,
                cleanViewMode = engine.cleanViewMode,
                scratchOut = p0,
            ) { dx, dy, dz, out -> engine.projectSkyDirection(dx, dy, dz, w, h, out) }
            val twinkleAmp = if (engine.aboveCloudFraction01 > 0.6f) 0.12f else 0.22f // Crisper brighter stars above the clouds!

            for (i in 0 until starLimit) {
                val st = engine.stars[i]
                // World-locked inertial celestial sphere (exact parity with OpenGL Flight & Milky Way — zero skydrift!)
                engine.projectSkyDirection(st.dirX, st.dirY, st.dirZ, w, h, p0)
                if (p0[3] <= 0.05f || p0[0] < -20f || p0[0] > w + 20f || p0[1] < -20f || p0[1] > h + 20f) {
                    starVis[i] = false
                    continue
                }
                starVis[i] = true
                starSx[i] = p0[0]
                starSy[i] = p0[1]

                // Stage 123: Boosted stellar luminance, diffraction halos, white-hot cores & 4-point cross-spikes
                val magBright = (1.58f - st.magnitude * 0.20f).coerceIn(0.58f, 1.65f)
                val twinkle = 1.0f - twinkleAmp * 0.42f * (1.0f + sin(engine.simTimeSec * 3.8f + st.twinklePhase))
                val alpha = (effVis * magBright * twinkle * 255.0f).toInt().coerceIn(0, 255)
                if (alpha < 12) continue

                val radPx = ((2.75f - st.magnitude * 0.36f).coerceIn(1.25f, 3.85f)) * d
                if (st.magnitude < 2.2f && alpha > 75) {
                    // Luminous outer diffraction halo on bright & navigation stars
                    fillPaint.color = (st.spectralRgb and 0x00FFFFFF) or (((alpha * 0.38f).toInt().coerceIn(16, 110)) shl 24)
                    canvas.drawCircle(p0[0], p0[1], radPx * 2.85f, fillPaint)
                }
                if (st.magnitude < 1.25f && alpha > 110) {
                    // Crisp 4-point optical diffraction cross-spikes on 1st-magnitude stars (Sirius, Vega, Rigel, Capella, Arcturus)
                    val spike = radPx * 3.6f
                    linePaint.style = Paint.Style.STROKE
                    linePaint.strokeWidth = 1.15f * d
                    linePaint.color = (st.spectralRgb and 0x00FFFFFF) or (((alpha * 0.65f).toInt().coerceIn(32, 180)) shl 24)
                    canvas.drawLine(p0[0] - spike, p0[1], p0[0] + spike, p0[1], linePaint)
                    canvas.drawLine(p0[0], p0[1] - spike, p0[0], p0[1] + spike, linePaint)
                }
                fillPaint.color = (st.spectralRgb and 0x00FFFFFF) or (alpha shl 24)
                canvas.drawCircle(p0[0], p0[1], radPx, fillPaint)
                // White-hot pinpoint core for jewel-like brilliance against night sky
                fillPaint.color = Color.argb(alpha, 255, 255, 255)
                canvas.drawCircle(p0[0], p0[1], (radPx * 0.56f).coerceAtLeast(0.85f * d), fillPaint)

                if (!engine.cleanViewMode && engine.showConstellations && st.starName.isNotEmpty() && effVis > 0.30f) {
                    smallPaint.color = Color.argb((effVis * 205f).toInt().coerceIn(0, 225), 186, 230, 255)
                    canvas.drawText(st.starName, p0[0] + 6f * d, p0[1] - 4f * d, smallPaint)
                }
            }

            // Constellation navigation lines (Ursa Major, Cassiopeia, Orion, Summer Triangle)
            if (engine.showConstellations && effVis > 0.14f) {
                linePaint.style = Paint.Style.STROKE
                linePaint.color = Color.argb((effVis * 96f).toInt().coerceIn(14, 112), 125, 206, 252)
                linePaint.strokeWidth = 1.0f * d
                for (pair in engine.constellationPairs) {
                    val a = pair[0]; val b = pair[1]
                    if (a < starLimit && b < starLimit && starVis[a] && starVis[b]) {
                        val dx = starSx[a] - starSx[b]
                        val dy = starSy[a] - starSy[b]
                        if (dx * dx + dy * dy < (w * w * 0.36f)) {
                            canvas.drawLine(starSx[a], starSy[a], starSx[b], starSy[b], linePaint)
                        }
                    }
                }
            }
        }

        // 2B) 8-Phase Synodic Moon Disk with Exact Spherical Terminator, Da Vinci Earthshine & Lunar Maria!
        val flightMoonPhase01 = GroveCelestialNightSkyAndLunarPhases.currentLunarPhase01(clockHours = engine.localClockHours)
        val moonIllum = GroveCelestialNightSkyAndLunarPhases.illuminatedFraction(flightMoonPhase01)
        val moonVis = max(starVis01, if (moonIllum > 0.25f && engine.moonDirY > 0.08f) 0.34f * moonIllum else 0f).coerceIn(0f, 1f)
        if (engine.moonDirY > -0.05f && moonVis > 0.06f) {
            engine.projectSkyDirection(engine.moonDirX, engine.moonDirY, engine.moonDirZ, w, h, p0)
            if (p0[3] > 0.08f && p0[0] in -40f..(w + 40f) && p0[1] in -40f..(h + 40f)) {
                GroveCelestialNightSkyAndLunarPhases.drawSynodicMoonDiskWithPhase(
                    canvas = canvas,
                    cx = p0[0],
                    cy = p0[1],
                    rPx = 12.5f * d,
                    phase01In = flightMoonPhase01,
                    visibility01 = moonVis,
                    northernHemisphereTiltRad = 0.24f,
                    fillPaint = fillPaint,
                    linePaint = linePaint,
                )
            }
        }

        // 2C) Astronomical Sun Disk, Multi-Ring Radial Corona & Anamorphic Lens Flare
        if (engine.sunDirY > -0.06f) {
            engine.projectSkyDirection(engine.sunDirX, engine.sunDirY, engine.sunDirZ, w, h, p0)
            if (p0[3] > 0.05f) {
                val lowSun = (1.0f - (engine.sunElevationDeg / 28.0f)).coerceIn(0f, 1f)
                val clearVis = (1.0f - engine.inCloudImmersion01 * 0.72f).coerceIn(0.15f, 1f)
                val outerR = (52f + lowSun * 26f) * d
                val cCore = if (lowSun > 0.55f) 0xFFFFF4D2.toInt() else 0xFFFFFFFF.toInt()
                val cMid = if (lowSun > 0.5f) {
                    Color.argb((175 * clearVis).toInt(), 255, 178, 84)
                } else {
                    Color.argb((150 * clearVis).toInt(), 255, 236, 168)
                }
                fillPaint.shader = RadialGradient(
                    p0[0], p0[1], outerR,
                    intArrayOf(cCore, cMid, 0x00000000),
                    floatArrayOf(0f, 0.30f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(p0[0], p0[1], outerR, fillPaint)
                fillPaint.shader = null

                // Subtle chromatic corona ring + horizontal anamorphic optical streak
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = 1.4f * d
                linePaint.color = Color.argb((42 * clearVis).toInt().coerceIn(8, 60), 175, 224, 255)
                canvas.drawCircle(p0[0], p0[1], (25f + lowSun * 10f) * d, linePaint)

                val streakHalfW = (76f + lowSun * 38f) * d
                fillPaint.shader = LinearGradient(
                    p0[0] - streakHalfW, p0[1], p0[0] + streakHalfW, p0[1],
                    intArrayOf(0x00000000, Color.argb((78 * clearVis).toInt().coerceIn(10, 92), 255, 238, 198), 0x00000000),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRect(p0[0] - streakHalfW, p0[1] - 2.4f * d, p0[0] + streakHalfW, p0[1] + 2.4f * d, fillPaint)
                fillPaint.shader = null

                fillPaint.color = if (lowSun > 0.6f) 0xFFFFD18C.toInt() else 0xFFFFFCE2.toInt()
                canvas.drawCircle(p0[0], p0[1], 10.5f * d, fillPaint)
            }
        }
    }

    private fun drawTriangulatedTerrainAndNightLights(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        lod: SimLodPreset,
    ) {
        // When high above a solid cloud deck, lower terrain is softly veiled by the undercast cloud layer
        val undercastVeil = (engine.aboveCloudFraction01 * 0.42f + engine.inCloudImmersion01 * 0.72f).coerceIn(0f, 0.86f)
        val gridR = lod.terrainGridRadius
        val cellM = 340.0f
        val snapX = floor(engine.renderPosX / cellM) * cellM
        val snapZ = floor(engine.renderPosZ / cellM) * cellM

        val dayLight = ((engine.sunElevationDeg + 6.0f) / 36.0f).coerceIn(0.07f, 1.0f)
        val moonAmbient = engine.starVisibility01 * 0.09f
        val effLight = (dayLight + moonAmbient).coerceIn(0.09f, 1.05f)
        val isNightLightsOn = engine.sunElevationDeg < 3.5f

        val snowCover = engine.flightSnowAccum01.coerceIn(0f, 0.96f)
        fun biomeColorForElevation(elevM: Float): Int {
            val baseCol = when {
                elevM <= 3.8f -> 0xFF154E78.toInt()
                elevM < 34.0f -> lerpArgb(0xFF285838.toInt(), 0xFF2E633D.toInt(), ((elevM - 3.8f) / 30.2f).coerceIn(0f, 1f))
                elevM < 195.0f -> lerpArgb(0xFF2E633D.toInt(), 0xFF3E6E49.toInt(), ((elevM - 34f) / 161f).coerceIn(0f, 1f))
                elevM < 370.0f -> lerpArgb(0xFF3E6E49.toInt(), 0xFF677870.toInt(), ((elevM - 195f) / 175f).coerceIn(0f, 1f))
                else -> lerpArgb(0xFF758590.toInt(), 0xFFC7D5E0.toInt(), ((elevM - 370f) / 190f).coerceIn(0f, 1f))
            }
            if (elevM <= 3.8f || snowCover <= 0.02f) return baseCol
            val elevBoost = ((elevM - 20f) / 340f).coerceIn(0f, 0.35f)
            val blend = (snowCover * (0.76f + elevBoost)).coerceIn(0f, 0.95f)
            return lerpArgb(baseCol, 0xFFE8F2FC.toInt(), blend)
        }

        GrovePiTessellationMath.beginTriangleBatch()
        val nearSubdivRadius = if (lod.ordinal >= 2) 3 else 2
        for (gz in -gridR until gridR) {
            val z0 = snapZ + gz * cellM
            for (gx in -gridR until gridR) {
                val x0 = snapX + gx * cellM
                // Adaptive 2x2 rounded sub-patches (170 m) near aircraft for smooth hills; 1x1 outer cells for high FPS
                val subSteps = if (abs(gx) <= nearSubdivRadius && abs(gz) <= nearSubdivRadius) 2 else 1
                val stepM = cellM / subSteps.toFloat()

                val cellMidX = x0 + 0.5f * cellM
                val cellMidZ = z0 + 0.5f * cellM
                val cellMidY = engine.terrainElevationAt(cellMidX, cellMidZ)
                val cloudSunShadow = engine.sampleSunlightCloudShadowTransmittance(cellMidX, cellMidY, cellMidZ, lod.cloudClusterCount)
                val shadowFactor = if (engine.sunDirY > 0.05f) (0.28f + 0.72f * cloudSunShadow) else 1.0f

                for (sz in 0 until subSteps) {
                    val sz0 = z0 + sz * stepM
                    val sz1 = sz0 + stepM
                    for (sx in 0 until subSteps) {
                        val sx0 = x0 + sx * stepM
                        val sx1 = sx0 + stepM

                        val y00 = if (subSteps > 1) engine.roundedTerrainElevationAt(sx0, sz0) else engine.terrainElevationAt(sx0, sz0)
                        val y10 = if (subSteps > 1) engine.roundedTerrainElevationAt(sx1, sz0) else engine.terrainElevationAt(sx1, sz0)
                        val y11 = if (subSteps > 1) engine.roundedTerrainElevationAt(sx1, sz1) else engine.terrainElevationAt(sx1, sz1)
                        val y01 = if (subSteps > 1) engine.roundedTerrainElevationAt(sx0, sz1) else engine.terrainElevationAt(sx0, sz1)

                        engine.projectWorldPoint(sx0, y00, sz0, w, h, p0)
                        engine.projectWorldPoint(sx1, y10, sz0, w, h, p1)
                        engine.projectWorldPoint(sx1, y11, sz1, w, h, p2)
                        engine.projectWorldPoint(sx0, y01, sz1, w, h, p3)
                        if (p0[3] <= 0f || p1[3] <= 0f || p2[3] <= 0f || p3[3] <= 0f) continue
                        if (max(max(p0[0], p1[0]), max(p2[0], p3[0])) < -140f ||
                            min(min(p0[0], p1[0]), min(p2[0], p3[0])) > w + 140f ||
                            max(max(p0[1], p1[1]), max(p2[1], p3[1])) < -140f ||
                            min(min(p0[1], p1[1]), min(p2[1], p3[1])) > h + 140f
                        ) continue

                        val subIx = (sx0 / stepM).roundToInt()
                        val subIz = (sz0 / stepM).roundToInt()
                        val terrHash = (subIx * 73856093) xor (subIz * 19349663)
                        val texVar = 0.94f + 0.12f * (((terrHash ushr 4) and 15) / 15.0f)

                        // Smooth Gouraud per-corner normal shading eliminates flat block edges
                        val s00 = engine.computeSmoothTerrainLightingShade(sx0, sz0)
                        val s10 = engine.computeSmoothTerrainLightingShade(sx1, sz0)
                        val s11 = engine.computeSmoothTerrainLightingShade(sx1, sz1)
                        val s01 = engine.computeSmoothTerrainLightingShade(sx0, sz1)

                        val avgDepth = 0.25f * (p0[3] + p1[3] + p2[3] + p3[3])
                        val distFog = (1.0f - exp(-avgDepth * 0.00024f) * (1.0f - undercastVeil)).coerceIn(0f, 0.92f)

                        val c00 = lerpArgb(GrovePiTessellationMath.scaleColorRgb(biomeColorForElevation(y00), effLight * s00 * shadowFactor * texVar, 255), engine.skyHorizonArgb, distFog)
                        val c10 = lerpArgb(GrovePiTessellationMath.scaleColorRgb(biomeColorForElevation(y10), effLight * s10 * shadowFactor * texVar, 255), engine.skyHorizonArgb, distFog)
                        val c11 = lerpArgb(GrovePiTessellationMath.scaleColorRgb(biomeColorForElevation(y11), effLight * s11 * shadowFactor * texVar, 255), engine.skyHorizonArgb, distFog)
                        val c01 = lerpArgb(GrovePiTessellationMath.scaleColorRgb(biomeColorForElevation(y01), effLight * s01 * shadowFactor * texVar, 255), engine.skyHorizonArgb, distFog)

                        // Alternate diagonal split by parity so saddle curvature stays symmetric
                        if (((subIx + subIz) and 1) == 0) {
                            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], c00, p1[0], p1[1], c10, p2[0], p2[1], c11)
                            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], c00, p2[0], p2[1], c11, p3[0], p3[1], c01)
                        } else {
                            GrovePiTessellationMath.pushTriangle(p0[0], p0[1], c00, p1[0], p1[1], c10, p3[0], p3[1], c01)
                            GrovePiTessellationMath.pushTriangle(p1[0], p1[1], c10, p2[0], p2[1], c11, p3[0], p3[1], c01)
                        }
                    }
                }
            }
        }
        GrovePiTessellationMath.flushTriangleBatch(
            canvas,
            fillPaint,
            engine.showPiTessellationWire,
            0x3638F8FF,
            0.65f * d,
            linePaint,
        )

        // Hardware-Light Single-Batch Instanced Conifer Forests (2 triangles per evergreen tree, gated by AGL & LOD!)
        val treesPerCell = when (lod) {
            SimLodPreset.LOD_LOW -> 1
            SimLodPreset.LOD_MEDIUM -> 2
            SimLodPreset.LOD_HIGH -> 3
            SimLodPreset.LOD_ULTRA -> 4
            SimLodPreset.LOD_AUTO -> 3
        }
        if (treesPerCell > 0 && undercastVeil < 0.64f && engine.renderPosY < 980.0f) {
            GrovePiTessellationMath.beginTriangleBatch()
            val treeCellRadius = min(gridR, 4)
            var rx = engine.renderRightX
            var rz = engine.renderRightZ
            val rHoriz = sqrt(rx * rx + rz * rz)
            if (rHoriz > 0.05f) {
                rx /= rHoriz; rz /= rHoriz
            } else {
                rx = 1.0f; rz = 0.0f
            }
            for (gz in -treeCellRadius until treeCellRadius) {
                val z0 = snapZ + gz * cellM
                val cellIz = (z0 / cellM).roundToInt()
                for (gx in -treeCellRadius until treeCellRadius) {
                    val x0 = snapX + gx * cellM
                    val cellIx = (x0 / cellM).roundToInt()
                    val baseSeed = (cellIx * 92837111) xor (cellIz * 689287499)
                    // Natural logarithmic grove clumping (dense in sheltered valleys, sparse on dry ridges)
                    if ((baseSeed and 7) == 0) continue
                    for (tIdx in 0 until treesPerCell) {
                        val th = baseSeed xor (tIdx * 0x27D4EB2D)
                        val u = 0.08f + 0.84f * ((th and 0xFF) / 255.0f)
                        val v = 0.08f + 0.84f * (((th ushr 8) and 0xFF) / 255.0f)
                        val tx = x0 + u * cellM
                        val tz = z0 + v * cellM
                        val ty = engine.roundedTerrainElevationAt(tx, tz)
                        // Strict timberline: above tidal shore (8 m) and below alpine rocky ridge (325 m)
                        if (ty < 8.0f || ty > 325.0f) continue

                        val treeH = 15.0f + 11.0f * (((th ushr 16) and 0x3F) / 63.0f)
                        val halfW = treeH * 0.34f
                        engine.projectWorldPoint(tx, ty, tz, w, h, p0)
                        if (p0[3] !in 28.0f..1420.0f || p0[0] < -40f || p0[0] > w + 40f || p0[1] < -40f || p0[1] > h + 40f) continue

                        engine.projectWorldPoint(tx, ty + treeH, tz, w, h, p1)
                        engine.projectWorldPoint(tx - rx * halfW, ty + treeH * 0.16f, tz - rz * halfW, w, h, p2)
                        engine.projectWorldPoint(tx + rx * halfW, ty + treeH * 0.16f, tz + rz * halfW, w, h, p3)
                        if (p1[3] <= 0f || p2[3] <= 0f || p3[3] <= 0f) continue

                        val treeFog = (1.0f - exp(-p0[3] * 0.00032f) * (1.0f - undercastVeil)).coerceIn(0f, 0.90f)
                        val shadeVar = 0.84f + 0.28f * (((th ushr 22) and 15) / 15.0f)
                        val darkSpruce = lerpArgb(
                            GrovePiTessellationMath.scaleColorRgb(0xFF183D28.toInt(), effLight * shadeVar, 255),
                            engine.skyHorizonArgb,
                            treeFog,
                        )
                        val litCrown = lerpArgb(
                            GrovePiTessellationMath.scaleColorRgb(0xFF285C3A.toInt(), effLight * (shadeVar + 0.16f), 255),
                            engine.skyHorizonArgb,
                            treeFog,
                        )
                        val phi = 0.618034f
                        // Quadrivium phi-proportioned 3-tier conifer silhouette (base 1.0, mid phi=0.618, apex phi^2=0.382)
                        GrovePiTessellationMath.pushTriangle(p1[0], p1[1], litCrown, p2[0], p2[1], darkSpruce, p3[0], p3[1], darkSpruce)
                        val midTipY = p1[1] + (p0[1] - p1[1]) * phi
                        val lMidX = p1[0] + (p2[0] - p1[0]) * phi
                        val rMidX = p1[0] + (p3[0] - p1[0]) * phi
                        GrovePiTessellationMath.pushTriangle(p1[0], p1[1], litCrown, lMidX, midTipY, litCrown, rMidX, midTipY, darkSpruce)
                        val topPhi2 = phi * phi
                        val topTipY = p1[1] + (p0[1] - p1[1]) * topPhi2
                        val lTopX = p1[0] + (p2[0] - p1[0]) * topPhi2
                        val rTopX = p1[0] + (p3[0] - p1[0]) * topPhi2
                        GrovePiTessellationMath.pushTriangle(p1[0], p1[1], litCrown, lTopX, topTipY, litCrown, rTopX, topTipY, litCrown)
                    }
                }
            }
            GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
        }

        // Subtle Horizontal Bay Water Sun/Moon Wavelet Glints (replaces all floating terrain/ground dots with clean water-only reflections!)
        if (undercastVeil < 0.68f) {
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            linePaint.strokeWidth = 1.05f * d
            val nearR = min(gridR, 4)
            for (gz in -nearR until nearR) {
                val z0 = snapZ + gz * cellM
                val cellIz = (z0 / cellM).roundToInt()
                for (gx in -nearR until nearR) {
                    val x0 = snapX + gx * cellM
                    val cellIx = (x0 / cellM).roundToInt()
                    val wx = x0 + 0.5f * cellM
                    val wz = z0 + 0.5f * cellM
                    val wy = engine.terrainElevationAt(wx, wz)
                    if (wy <= 1.2f) {
                        engine.projectWorldPoint(wx, 0.35f, wz, w, h, p0)
                        if (p0[3] in 45f..1850f && p0[0] in 16f..(w - 16f) && p0[1] in 16f..(h - 16f)) {
                            val fade = ((1.0f - p0[3] / 1850.0f) * (1.0f - undercastVeil)).coerceIn(0.08f, 0.65f)
                            val shimmer = 0.5f + 0.5f * sin(engine.simTimeSec * 2.6f + cellIx * 1.7f + cellIz)
                            val glintHalfW = (6.5f - p0[3] / 420f).coerceIn(2.0f, 6.5f) * d
                            linePaint.color = Color.argb((fade * shimmer * 115f).toInt().coerceIn(10, 120), 186, 238, 255)
                            canvas.drawLine(p0[0] - glintHalfW, p0[1], p0[0] + glintHalfW, p0[1], linePaint)
                        }
                    }
                }
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        }

        // Deep-Night Only Soft Valley Settlement Glows (strictly below -4.0 deg solar depression, zero daytime/twilight mountain dots!)
        if (engine.sunElevationDeg < -4.0f && undercastVeil < 0.72f) {
            val nightGlow = (((-4.0f - engine.sunElevationDeg) / 8.0f) * (1.0f - undercastVeil)).coerceIn(0f, 1f)
            if (nightGlow > 0.12f) {
                val lightAlpha = (nightGlow * 135f).toInt().coerceIn(12, 140)
                for (gz in -gridR until gridR step 3) {
                    val cellIz = ((snapZ + gz * cellM) / cellM).roundToInt()
                    for (gx in -gridR until gridR step 3) {
                        val cellIx = ((snapX + gx * cellM) / cellM).roundToInt()
                        val hTown = (cellIx * 73856093) xor (cellIz * 19349663)
                        if ((hTown and 3) != 0) continue
                        val wx = snapX + gx * cellM + ((hTown and 0xFF) / 255f) * cellM
                        val wz = snapZ + gz * cellM + (((hTown ushr 8) and 0xFF) / 255f) * cellM
                        val wy = engine.terrainElevationAt(wx, wz)
                        if (wy in 10.0f..78.0f) {
                            engine.projectWorldPoint(wx, wy + 1.5f, wz, w, h, p0)
                            if (p0[3] in 120f..3800f && p0[0] in 0f..w && p0[1] in 0f..h) {
                                drawSoftFogSheet(canvas, softFogSheetBitmap, p0[0], p0[1], 4.5f * d, 2.6f * d, 0xFFE0A3, lightAlpha)
                            }
                        }
                    }
                }
            }
        }
        // LAN / Internet Multiplayer Wingman / Enemy Pilot Aircraft in Software 3D+ (fog-hidden inside clouds!)
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("FLIGHT")) {
            val peerHide = max(
                engine.viewportCloudFog01 * 0.96f,
                engine.computeCloudSegmentOcclusion01(engine.camEyeX, engine.camEyeY, engine.camEyeZ, peer.x, peer.y, peer.z),
            )
            if (peerHide >= 0.84f) continue
            val cy = cos(peer.yaw); val sy = sin(peer.yaw)
            val cp = cos(peer.pitch); val sp = sin(peer.pitch)
            val cr = cos(peer.roll); val sr = sin(peer.roll)
            val fx = sy * cp; val fy = sp; val fz = -cy * cp
            val rx = cy * cr; val ry = sr; val rz = sy * cr
            val ux = ry * fz - rz * fy; val uy = rz * fx - rx * fz; val uz = rx * fy - ry * fx
            drawTriangulated3DAircraftPose(
                canvas, w, h, d,
                peer.x, peer.y, peer.z,
                fx, fy, fz, ux, uy, uz, rx, ry, rz,
                0.75f, 0.75f, 0f,
            )
        }
    }

    private fun drawVolumetricCloudsAndAircraft(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        lod: SimLodPreset,
    ) {
        val activeClouds = lod.cloudClusterCount.coerceIn(16, engine.cloudPool.size)
        var slotCount = 0

        for (i in 0 until activeClouds) {
            val c = engine.cloudPool[i]
            val wx = engine.renderPosX + wrapCloudLocal(c.relX - engine.renderPosX)
            val wz = engine.renderPosZ + wrapCloudLocal(c.relZ - engine.renderPosZ)
            val wy = c.baseY + c.thicknessV * 0.42f
            val rx = wx - engine.camEyeX
            val ry = wy - engine.camEyeY
            val rz = wz - engine.camEyeZ
            val depth = rx * engine.camFwdX + ry * engine.camFwdY + rz * engine.camFwdZ
            if (depth > 18.0f && depth < 3650.0f && slotCount < depthPool.size - 1) {
                val sl = depthPool[slotCount]
                sl.kind = 0
                sl.index = i
                sl.depthM = depth
                slotCount += 1
            }
        }

        if (slotCount < depthPool.size - 1) {
            val rx = engine.renderPosX - engine.camEyeX
            val ry = engine.renderPosY - engine.camEyeY
            val rz = engine.renderPosZ - engine.camEyeZ
            val depthActive = rx * engine.camFwdX + ry * engine.camFwdY + rz * engine.camFwdZ
            val sl = depthPool[slotCount]
            sl.kind = 1
            sl.index = 0
            sl.depthM = depthActive
            slotCount += 1
        }
        if (engine.ejectSystem.ghostJetActive && slotCount < depthPool.size) {
            val rx = engine.ejectSystem.ghostX - engine.camEyeX
            val ry = engine.ejectSystem.ghostY - engine.camEyeY
            val rz = engine.ejectSystem.ghostZ - engine.camEyeZ
            val depthGhost = rx * engine.camFwdX + ry * engine.camFwdY + rz * engine.camFwdZ
            if (depthGhost > 4.0f && depthGhost < 4200.0f) {
                val slG = depthPool[slotCount]
                slG.kind = 2
                slG.index = 0
                slG.depthM = depthGhost
                slotCount += 1
            }
        }
        // Depth-sort AI Opponent Bandits into the 3D volumetric cloud sea!
        for (bi in 0 until FlightDogfightAndMissionSystem.MAX_BANDITS) {
            val b = engine.dogfightSystem.bandits[bi]
            if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) continue
            val rx = b.posX - engine.camEyeX
            val ry = b.posY - engine.camEyeY
            val rz = b.posZ - engine.camEyeZ
            val depthB = rx * engine.camFwdX + ry * engine.camFwdY + rz * engine.camFwdZ
            if (depthB > 8.0f && depthB < 5200.0f && slotCount < depthPool.size) {
                val slB = depthPool[slotCount]
                slB.kind = 3
                slB.index = bi
                slB.depthM = depthB
                slotCount += 1
            }
        }

        // Back-to-front Painter's sort so clouds behind the plane stay behind, while clouds you fly THROUGH wrap over your wings!
        for (i in 1 until slotCount) {
            val key = depthPool[i]
            val kd = key.depthM
            var j = i - 1
            while (j >= 0 && depthPool[j].depthM < kd) {
                depthPool[j + 1] = depthPool[j]
                j -= 1
            }
            depthPool[j + 1] = key
        }

        // Cloud illumination palette according to Day / Golden Sunset / Moonlit Night!
        val sunEl = engine.sunElevationDeg
        var topCloudRgb: Int = 0xFFF8FBFF.toInt()
        var baseCloudRgb: Int = 0xFF7D93AC.toInt()
        var rimCloudRgb: Int = 0xFFFFFFFF.toInt()
        when {
            sunEl >= 8.0f -> {
                topCloudRgb = 0xFFF8FBFF.toInt()
                baseCloudRgb = 0xFF7D93AC.toInt()
                rimCloudRgb = 0xFFFFFFFF.toInt()
            }
            sunEl >= -3.5f -> {
                // Golden-Rose Sunset Cloud Sea!
                val t = ((sunEl + 3.5f) / 11.5f).coerceIn(0f, 1f)
                topCloudRgb = lerpArgb(0xFFF6A570.toInt(), 0xFFFFF3E0.toInt(), t)
                baseCloudRgb = lerpArgb(0xFF393E5E.toInt(), 0xFF7585A0.toInt(), t)
                rimCloudRgb = 0xFFFFD89B.toInt()
            }
            else -> {
                // Moonlit Silver-Indigo Nocturnal Cloud Sea beneath the stars!
                val moonBoost = (0.55f + 0.45f * engine.moonDirY.coerceIn(0f, 1f))
                topCloudRgb = GrovePiTessellationMath.scaleColorRgb(0xFF566E96.toInt(), moonBoost, 255)
                baseCloudRgb = 0xFF162238.toInt()
                rimCloudRgb = 0xFF8FB2DE.toInt()
            }
        }

        val lobes = lod.lobesPerCloud.coerceIn(2, 5)
        for (k in 0 until slotCount) {
            val sl = depthPool[k]
            if (sl.kind == 3) {
                engine.dogfightSystem.drawAiBanditFighter3D(canvas, sl.index, engine, w, h, d, fillPaint, linePaint)
                continue
            }
            if (sl.kind == 2) {
                // Departed unmanned Ghost Jet soaring away across the cloud sea!
                val es = engine.ejectSystem
                drawTriangulated3DAircraftPose(
                    canvas, w, h, d,
                    es.ghostX, es.ghostY, es.ghostZ,
                    es.ghostFwdX, es.ghostFwdY, es.ghostFwdZ,
                    es.ghostUpX, es.ghostUpY, es.ghostUpZ,
                    es.ghostRightX, es.ghostRightY, es.ghostRightZ,
                    0.55f, 0.55f, 0f,
                )
                continue
            }
            if (sl.kind == 1) {
                if (engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET) {
                    engine.ejectSystem.drawParachuteAndPilot3D(canvas, engine, w, h, d, fillPaint, linePaint)
                    continue
                }
                if (engine.cameraMode != FlightCameraMode.COCKPIT_HUD) {
                    val heightAboveTops = engine.renderPosY - SenviaFlightSimulatorEngine.CLOUD_TOP_ALT_M
                    if (heightAboveTops in -20f..240f && engine.sunDirY > 0.10f) {
                        val shScale = (1.0f - (heightAboveTops.coerceAtLeast(0f) / 240.0f)).coerceIn(0f, 1f)
                        val tRay = heightAboveTops.coerceAtLeast(8f) / engine.sunDirY.coerceAtLeast(0.18f)
                        val sxW = engine.renderPosX - engine.sunDirX * tRay
                        val szW = engine.renderPosZ - engine.sunDirZ * tRay
                        engine.projectWorldPoint(sxW, SenviaFlightSimulatorEngine.CLOUD_TOP_ALT_M - 15f, szW, w, h, p0)
                        if (p0[3] > 0f) {
                            val sr = (8.5f * p0[2] * shScale).coerceIn(4f * d, 42f * d)
                            fillPaint.color = Color.argb((shScale * 58f).toInt(), 18, 28, 44)
                            canvas.drawOval(p0[0] - sr * 1.4f, p0[1] - sr * 0.55f, p0[0] + sr * 1.4f, p0[1] + sr * 0.55f, fillPaint)
                        }
                    }
                    val jetHide = engine.playerJetCloudHide01
                    if (jetHide < 0.84f) {
                        engine.fluidSolver.drawAirfoilStreamlinesAndCondensation3D(
                            canvas, engine, w, h, d, fillPaint, linePaint, upperPass = false,
                        )
                        drawTriangulated3DAircraft(canvas, w, h, d)
                        engine.fluidSolver.drawAirfoilStreamlinesAndCondensation3D(
                            canvas, engine, w, h, d, fillPaint, linePaint, upperPass = true,
                        )
                        engine.fluidSolver.drawAirfoilDraggedCloudFogPlumes3D(
                            canvas, engine, w, h, d, fillPaint,
                        )
                        if (jetHide > 0.08f) {
                            val vCol = if (engine.sunElevationDeg > -2f) {
                                Color.argb(((jetHide / 0.84f) * 188f).roundToInt().coerceIn(8, 196), 226, 236, 248)
                            } else {
                                Color.argb(((jetHide / 0.84f) * 182f).roundToInt().coerceIn(8, 190), 54, 72, 102)
                            }
                            fillPaint.shader = null
                            fillPaint.color = vCol
                            canvas.drawRect(0f, 0f, w, h, fillPaint)
                        }
                    }
                }
                continue
            }

            val c = engine.cloudPool[sl.index]
            val wx = engine.renderPosX + wrapCloudLocal(c.relX - engine.renderPosX)
            val wz = engine.renderPosZ + wrapCloudLocal(c.relZ - engine.renderPosZ)
            val wy = c.baseY + c.thicknessV * 0.35f
            engine.projectWorldPoint(wx, wy, wz, w, h, p0)
            if (p0[3] <= 0f) continue
            // Stage 131: Storm cloud cover expansion (broad overcast carpet below storms) & distinct above-cloud cauliflower domes!
            val stormExpand = 1.0f + 0.36f * engine.flightCloudCover01 + 0.34f * engine.flightStormGale01
            val radPx = (c.radiusH * stormExpand * p0[2]).coerceIn(3f * d, w * 0.78f)
            val thickPx = (c.thicknessV * (1.0f + 0.22f * engine.flightStormGale01) * p0[2]).coerceIn(2f * d, h * 0.46f)
            if (p0[0] + radPx * 1.45f < 0f || p0[0] - radPx * 1.45f > w ||
                p0[1] + thickPx * 1.45f < 0f || p0[1] - thickPx * 1.45f > h
            ) continue

            val nearFade = ((sl.depthM - 18.0f) / 95.0f).coerceIn(0.12f, 1.0f)
            val farFade = (1.0f - (sl.depthM / 3650.0f)).coerceIn(0.08f, 1.0f)
            // Alpha & self-shadow darkness scale directly with physical cloud optical density `c.opticalDensity01`!
            val baseAlpha = (52.0f + 178.0f * c.opticalDensity01) * nearFade * farFade
            val alphaInt = baseAlpha.toInt().coerceIn(10, 232)

            val viewFromAbove = ((engine.camEyeY - wy) / 240.0f).coerceIn(-1.0f, 1.0f)
            val aboveWeight = (0.5f + 0.5f * viewFromAbove).coerceIn(0.06f, 0.96f)
            val stormUnderDark = (1.0f - 0.38f * engine.flightStormGale01 * (1.0f - aboveWeight)).coerceIn(0.45f, 1.0f)
            val effBaseCloudRgb = GrovePiTessellationMath.scaleColorRgb(baseCloudRgb, stormUnderDark, 255)

            if (c.morphology.isWispy) {
                // Wispy Cirrus & Altostratus Fog Veil: continuous feathery Gaussian mist ribbons (zero hard oval/bubble edges!)
                val wPart = c.wakeParting01
                val wispAlpha = (alphaInt * 0.76f * (1f - 0.25f * wPart)).roundToInt().coerceIn(12, 185)
                if (wPart > 0.08f) {
                    val gap = radPx * 0.44f * wPart
                    drawSoftFogSheet(canvas, wispyMistFilamentBitmap, p0[0] - radPx * 0.78f - gap * 0.5f, p0[1], radPx * 0.88f, thickPx * 0.46f, topCloudRgb, wispAlpha, -4f)
                    drawSoftFogSheet(canvas, wispyMistFilamentBitmap, p0[0] + radPx * 0.78f + gap * 0.5f, p0[1], radPx * 0.88f, thickPx * 0.46f, topCloudRgb, wispAlpha, 4f)
                } else {
                    drawSoftFogSheet(canvas, wispyMistFilamentBitmap, p0[0], p0[1], radPx * 1.52f, thickPx * 0.48f, topCloudRgb, wispAlpha)
                    drawSoftFogSheet(canvas, softFogSheetBitmap, p0[0] + radPx * 0.24f, p0[1] - thickPx * 0.08f, radPx * 1.15f, thickPx * 0.34f, rimCloudRgb, (wispAlpha * 0.72f).roundToInt())
                }
                continue
            }

            // Continuous Volumetric Fog Cumulus & Congestus Banks with Navier-Stokes Density Shading,
            // Wing-Tilted Airfoil Cleaving, and Forward-Dragged Wake Mist Filaments (ZERO hard circle "bubble dots"!):
            val part = c.wakeParting01
            val swirl = c.wakeSwirlRad
            val cutCxW = wx + c.cutOffsetRelX
            val cutCzW = wz + c.cutOffsetRelZ
            engine.projectWorldPoint(cutCxW, wy, cutCzW, w, h, p1)
            val cutScreenX = if (p1[3] > 0f) (p1[0] - p0[0]).coerceIn(-radPx * 0.58f, radPx * 0.58f) else 0f
            val canyonCenterSx = p0[0] + cutScreenX
            val tunnelHalfGapPx = radPx * (0.58f * part)
            val bankTiltDeg = Math.toDegrees(c.cutBankRollRad.toDouble()).toFloat().coerceIn(-48f, 48f) * part

            // Density-weighted Beer-Lambert self-shadowing: darker rain-laden bases from below vs luminous sunlit tops from above!
            val densityNorm = ((c.liquidWaterDensityKgM3 - 0.0004f) / 0.0028f).coerceIn(0f, 1f)
            val selfShadowDarken = (1.0f - (0.30f + 0.24f * densityNorm) * (1.0f - aboveWeight)).coerceIn(0.36f, 1.0f)
            val darkBaseRgb = GrovePiTessellationMath.scaleColorRgb(effBaseCloudRgb, selfShadowDarken, 255)
            val bellyCol = lerpArgb(darkBaseRgb, topCloudRgb, aboveWeight * 0.55f)
            val midFogCol = lerpArgb(darkBaseRgb, topCloudRgb, (0.32f + 0.54f * aboveWeight))
            val crownFogCol = lerpArgb(darkBaseRgb, rimCloudRgb, (0.58f + 0.42f * aboveWeight))
            val fogAlpha = (alphaInt * (0.82f + 0.18f * densityNorm)).roundToInt().coerceIn(14, 240)

            // 1. Broad, soft-feathered horizontal condensation base (flat rain-base + virga shaft below; wide stratocumulus sea from above!)
            if (part > 0.06f) {
                val wallHalfW = radPx * (0.68f + 0.16f * part)
                val leftCx = canyonCenterSx - tunnelHalfGapPx - wallHalfW * 0.62f
                val rightCx = canyonCenterSx + tunnelHalfGapPx + wallHalfW * 0.62f
                val bankShiftY = sin(c.cutBankRollRad) * tunnelHalfGapPx * 0.42f
                drawSoftFogSheet(canvas, softFogSheetBitmap, leftCx, p0[1] + thickPx * 0.16f - bankShiftY, wallHalfW, thickPx * 0.52f, bellyCol, fogAlpha, bankTiltDeg * 0.5f)
                drawSoftFogSheet(canvas, softFogSheetBitmap, rightCx, p0[1] + thickPx * 0.16f + bankShiftY, wallHalfW, thickPx * 0.52f, bellyCol, fogAlpha, bankTiltDeg * 0.5f)
            } else {
                val deckSpread = if (aboveWeight > 0.62f) 1.56f else 1.32f
                drawSoftFogSheet(canvas, softFogSheetBitmap, p0[0], p0[1] + thickPx * 0.16f, radPx * deckSpread, thickPx * 0.52f, bellyCol, fogAlpha)
                drawSoftFogSheet(canvas, wispyMistFilamentBitmap, p0[0], p0[1] + thickPx * 0.26f, radPx * (deckSpread + 0.14f), thickPx * 0.34f, darkBaseRgb, (fogAlpha * 0.72f).roundToInt())
                // Soft downward rain-shaft / virga curtain visible ONLY from below storm clouds
                if (aboveWeight < 0.35f && engine.flightPrecipIntensity01 > 0.22f && sl.depthM > 140f) {
                    val virgaA = ((0.35f - aboveWeight) * engine.flightPrecipIntensity01 * fogAlpha * 0.75f).roundToInt().coerceIn(8, 72)
                    drawSoftFogSheet(canvas, softFogSheetBitmap, p0[0], p0[1] + thickPx * 0.78f, radPx * 0.82f, thickPx * 0.82f, darkBaseRgb, virgaA)
                }
                // Bright billowing cauliflower anvil domes sculpted on TOP when viewing cloud sea from above!
                if (aboveWeight > 0.58f && sl.depthM > 90f) {
                    val domeA = (((aboveWeight - 0.58f) / 0.42f) * fogAlpha * 0.92f).roundToInt().coerceIn(14, 215)
                    val domeH = thickPx * (0.64f + 0.28f * aboveWeight)
                    drawSoftFogSheet(canvas, softFogSheetBitmap, p0[0] - radPx * 0.28f, p0[1] - thickPx * 0.38f, radPx * 0.68f, domeH, crownFogCol, domeA)
                    drawSoftFogSheet(canvas, softFogSheetBitmap, p0[0] + radPx * 0.22f, p0[1] - thickPx * 0.44f, radPx * 0.62f, domeH * 1.08f, rimCloudRgb, (domeA * 0.88f).roundToInt())
                }
            }

            // 2. Layered Gaussian-FBM Atmospheric Fog Veils & Convective Vapor Domes (stretched wide ovals, never circular dots!)
            val sunScreenShiftX = (engine.sunDirX * engine.camRightX + engine.sunDirZ * engine.camRightZ) * radPx * 0.14f
            val effLayers = if (c.morphology == VolumetricCloudMorphology.CUMULUS_CONGESTUS) max(lobes + 2, 6) else max(lobes + 1, 5)
            for (L in 0 until effLayers) {
                val frac = if (effLayers == 1) 0f else (L.toFloat() / (effLayers - 1).toFloat()) * 2.0f - 1.0f
                val rawX = p0[0] + frac * radPx * 0.68f
                val sideSign = if (rawX >= canyonCenterSx) 1f else -1f
                val shearDriftX = if (part > 0.03f) cos(swirl * sideSign + L * 1.1f) * radPx * 0.14f * part else 0f
                val shearDriftY = if (part > 0.03f) sin(swirl * sideSign + L * 1.1f) * thickPx * 0.16f * part else 0f

                val towerScale = if (c.morphology == VolumetricCloudMorphology.CUMULUS_CONGESTUS && abs(frac) < 0.52f) 1.32f else 1.0f
                val sheetHalfW = radPx * (0.72f - 0.18f * abs(frac)) * towerScale
                val sheetHalfH = (thickPx * (0.48f - 0.10f * abs(frac)) * towerScale).coerceAtLeast(sheetHalfW * 0.42f)

                val uncleavedX = rawX + shearDriftX
                val minWallX = canyonCenterSx + sideSign * (tunnelHalfGapPx + sheetHalfW * (0.34f + 0.55f * part))
                val lx = if (part > 0.05f) {
                    if (sideSign > 0f) max(uncleavedX, minWallX) else min(uncleavedX, minWallX)
                } else uncleavedX
                val bankOffY = if (part > 0.05f) sideSign * sin(c.cutBankRollRad) * tunnelHalfGapPx * 0.38f else 0f
                val ly = p0[1] - thickPx * (0.24f * towerScale - 0.14f * abs(frac) + 0.06f * sin(c.seedPhase + L * 1.4f)) + shearDriftY + bankOffY

                // Mie-scattered sunlit silver-lining mist aura + soft body fog bank + wispy upper vapor veil
                if (fogAlpha > 28) {
                    drawSoftFogSheet(
                        canvas, softFogSheetBitmap,
                        lx + sunScreenShiftX, ly - sheetHalfH * 0.16f,
                        sheetHalfW * 1.12f, sheetHalfH * 0.92f,
                        rimCloudRgb, (fogAlpha * 0.56f).roundToInt(), bankTiltDeg * 0.4f,
                    )
                }
                drawSoftFogSheet(
                    canvas, softFogSheetBitmap,
                    lx, ly + sheetHalfH * 0.06f,
                    sheetHalfW, sheetHalfH * 0.86f,
                    midFogCol, (fogAlpha * 0.88f).roundToInt(), bankTiltDeg * 0.35f,
                )
                drawSoftFogSheet(
                    canvas, wispyMistFilamentBitmap,
                    lx + sunScreenShiftX * 0.45f, ly - sheetHalfH * 0.08f,
                    sheetHalfW * 1.06f, sheetHalfH * 0.62f,
                    crownFogCol, (fogAlpha * 0.78f).roundToInt(),
                    (sin(c.seedPhase + L) * 9f) + bankTiltDeg * 0.5f,
                )
            }

            // 3. Aerodynamic Airfoil-Dragged Fog Plumes & Sheared Wake Vapor Ribbons pulled out of the cloud along the jet's path!
            if ((c.draggedFogMass01 > 0.03f || part > 0.07f) && radPx >= 10f * d) {
                val dragMass = max(c.draggedFogMass01, part * 0.65f)
                val tipX = cutCxW + c.dragDispX + c.cutFwdX * (c.radiusH * 0.55f * part)
                val tipY = wy + c.dragDispY + c.cutFwdY * (c.thicknessV * 0.35f * part)
                val tipZ = cutCzW + c.dragDispZ + c.cutFwdZ * (c.radiusH * 0.55f * part)
                engine.projectWorldPoint(cutCxW, wy, cutCzW, w, h, p1)
                engine.projectWorldPoint(tipX, tipY, tipZ, w, h, p2)
                if (p1[3] > 6f && p2[3] > 6f) {
                    val dxS = p2[0] - p1[0]
                    val dyS = p2[1] - p1[1]
                    val trailAngDeg = Math.toDegrees(atan2(dyS.toDouble(), dxS.toDouble())).toFloat()
                    val segLenPx = hypotScreen(dxS, dyS)
                    val plumeAlpha = (fogAlpha * dragMass * 0.78f).roundToInt().coerceIn(10, 172)
                    val vAlpha = plumeAlpha
                    linePaint.style = Paint.Style.STROKE
                    linePaint.strokeCap = Paint.Cap.ROUND
                    linePaint.strokeWidth = max(1.0f, 1.4f * d * dragMass)
                    linePaint.color = Color.argb((vAlpha * 0.72f).roundToInt().coerceIn(12, 140), 224, 246, 255)
                    canvas.drawLine(p1[0], p1[1], p2[0], p2[1], linePaint)
                    linePaint.strokeCap = Paint.Cap.BUTT
                    // Draw 4 overlapping stretched Gaussian mist ribbons pulled forward out of the cleaved cloud canyon!
                    for (s in 1..4) {
                        val t = s / 4.0f
                        val sx = p1[0] + dxS * t
                        val sy = p1[1] + dyS * t
                        val halfLen = max(radPx * (0.44f - 0.06f * s), segLenPx * 0.34f)
                        val halfThick = (thickPx * (0.28f - 0.04f * s)).coerceAtLeast(5f * d)
                        val wispCol = lerpArgb(midFogCol, rimCloudRgb, t * 0.75f)
                        drawSoftFogSheet(
                            canvas, wispyMistFilamentBitmap,
                            sx, sy,
                            halfLen, halfThick,
                            wispCol, ((plumeAlpha * (1.08f - 0.20f * t)).roundToInt()),
                            trailAngDeg,
                        )
                    }
                }
            }
        }
        // LAN / Internet Multiplayer Wingman / Enemy Pilot Aircraft in Software 3D+ (fog-hidden inside clouds!)
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("FLIGHT")) {
            val peerHide = max(
                engine.viewportCloudFog01 * 0.96f,
                engine.computeCloudSegmentOcclusion01(engine.camEyeX, engine.camEyeY, engine.camEyeZ, peer.x, peer.y, peer.z),
            )
            if (peerHide >= 0.84f) continue
            val cy = cos(peer.yaw); val sy = sin(peer.yaw)
            val cp = cos(peer.pitch); val sp = sin(peer.pitch)
            val cr = cos(peer.roll); val sr = sin(peer.roll)
            val fx = sy * cp; val fy = sp; val fz = -cy * cp
            val rx = cy * cr; val ry = sr; val rz = sy * cr
            val ux = ry * fz - rz * fy; val uy = rz * fx - rx * fz; val uz = rx * fy - ry * fx
            drawTriangulated3DAircraftPose(
                canvas, w, h, d,
                peer.x, peer.y, peer.z,
                fx, fy, fz, ux, uy, uz, rx, ry, rz,
                0.75f, 0.75f, 0f,
            )
        }
    }

    private fun wrapCloudLocal(delta: Float): Float {
        var d = delta % SenviaFlightSimulatorEngine.CLOUD_WRAP_SPAN_M
        if (d > SenviaFlightSimulatorEngine.HALF_CLOUD_SPAN_M) d -= SenviaFlightSimulatorEngine.CLOUD_WRAP_SPAN_M
        if (d < -SenviaFlightSimulatorEngine.HALF_CLOUD_SPAN_M) d += SenviaFlightSimulatorEngine.CLOUD_WRAP_SPAN_M
        return d
    }

    /**
     * Renders the 3D Triangulated Fixed-Wing Aircraft (`Canvas.VertexMode.TRIANGLES`) with swept main wings,
     * twin canted vertical stabilizers, bubble cockpit glass, glowing turbofan exhaust, and red/green/white nav strobes!
     */
    private fun drawTriangulated3DAircraft(canvas: Canvas, w: Float, h: Float, d: Float) {
        val cadAero = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.FLIGHT_SIM,
        )
        if (cadAero != null) {
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawCompiledAssetIn3DFrame(
                canvas = canvas,
                asset = cadAero,
                worldX = engine.renderPosX,
                worldY = engine.renderPosY,
                worldZ = engine.renderPosZ,
                rightX = engine.renderRightX, rightY = engine.renderRightY, rightZ = engine.renderRightZ,
                upX = engine.renderUpX, upY = engine.renderUpY, upZ = engine.renderUpZ,
                fwdX = engine.renderFwdX, fwdY = engine.renderFwdY, fwdZ = engine.renderFwdZ,
                renderScaleOverride = cadAero.scaleMeters.coerceIn(3.5f, 16.0f) * 0.58f,
                lightDirX = 0.35f, lightDirY = 0.85f, lightDirZ = 0.38f,
                fillPaint = fillPaint,
                linePaint = linePaint,
            ) { wx, wy, wz, out ->
                engine.projectWorldPoint(wx, wy, wz, w, h, out)
                out[3] > 0.5f
            }
            return
        }
        drawTriangulated3DAircraftPose(
            canvas, w, h, d,
            engine.renderPosX, engine.renderPosY, engine.renderPosZ,
            engine.renderFwdX, engine.renderFwdY, engine.renderFwdZ,
            engine.renderUpX, engine.renderUpY, engine.renderUpZ,
            engine.renderRightX, engine.renderRightY, engine.renderRightZ,
            engine.leftJetThrust01, engine.rightJetThrust01, engine.rudderInput,
        )
    }

    private fun drawTriangulated3DAircraftPose(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        posX: Float, posY: Float, posZ: Float,
        fwdX: Float, fwdY: Float, fwdZ: Float,
        upX: Float, upY: Float, upZ: Float,
        rightX: Float, rightY: Float, rightZ: Float,
        leftThrust01: Float,
        rightThrust01: Float,
        rudderDeflect: Float,
    ) {
        if (planeScreen.isNotEmpty()) {
            engine.dogfightSystem.drawSelectedAirframe3D(
                canvas, engine, w, h, d,
                posX, posY, posZ,
                fwdX, fwdY, fwdZ,
                upX, upY, upZ,
                rightX, rightY, rightZ,
                leftThrust01, rightThrust01, rudderDeflect,
                fillPaint, linePaint,
            )
            return
        }
        val rudOff = rudderDeflect * 0.32f
        // Flaps pivot UPWARD to act as high-drag airbrake spoilers!
        val symFlapDroop = engine.flapDeflection01 * 0.42f
        val flapDiff = engine.flapShiftInput * 0.24f
        // Aircraft local coordinates [fwd, up, right] in meters
        val verts = arrayOf(
            floatArrayOf(4.8f, -0.05f, 0.0f),    // 0: Nose cone apex
            floatArrayOf(1.6f, 0.48f, 0.0f),     // 1: Forward canopy spine
            floatArrayOf(-0.6f, 0.56f, 0.0f),    // 2: Aft canopy spine
            floatArrayOf(-4.2f, 0.32f, 0.0f),    // 3: Dorsal tail cone
            floatArrayOf(1.4f, 0.05f, -0.62f),   // 4: Left chine / wing root leading
            floatArrayOf(1.4f, 0.05f, 0.62f),    // 5: Right chine / wing root leading
            floatArrayOf(-1.6f, 0.02f + symFlapDroop * 0.5f - flapDiff * 0.5f, -0.58f),  // 6: Left wing root trailing flap
            floatArrayOf(-1.6f, 0.02f + symFlapDroop * 0.5f + flapDiff * 0.5f, 0.58f),   // 7: Right wing root trailing flap
            floatArrayOf(-1.05f, 0.08f, -5.45f), // 8: Left wingtip leading
            floatArrayOf(-1.85f, 0.08f + symFlapDroop - flapDiff, -5.25f), // 9: Left wingtip trailing flap
            floatArrayOf(-1.05f, 0.08f, 5.45f),  // 10: Right wingtip leading
            floatArrayOf(-1.85f, 0.08f + symFlapDroop + flapDiff, 5.25f),  // 11: Right wingtip trailing flap
            floatArrayOf(-4.35f, 1.38f, -1.05f + rudOff), // 12: Left canted vertical tail / rudder top
            floatArrayOf(-4.35f, 1.38f, 1.05f + rudOff),  // 13: Right canted vertical tail / rudder top
            floatArrayOf(-4.45f, 0.12f, -2.15f), // 14: Left horizontal elevator tip
            floatArrayOf(-4.45f, 0.12f, 2.15f),  // 15: Right horizontal elevator tip
        )

        for (i in verts.indices) {
            val lf = verts[i][0]; val lu = verts[i][1]; val lr = verts[i][2]
            val wx = posX + fwdX * lf + upX * lu + rightX * lr
            val wy = posY + fwdY * lf + upY * lu + rightY * lr
            val wz = posZ + fwdZ * lf + upZ * lu + rightZ * lr
            engine.projectWorldPoint(wx, wy, wz, w, h, p0)
            if (p0[3] <= 0f) return
            planeScreen[i * 4] = p0[0]
            planeScreen[i * 4 + 1] = p0[1]
            planeScreen[i * 4 + 2] = p0[2]
            planeScreen[i * 4 + 3] = p0[3]
        }

        val sunShade = (0.52f + 0.54f * (upX * engine.sunDirX + upY * engine.sunDirY + upZ * engine.sunDirZ).coerceAtLeast(0f) + engine.starVisibility01 * 0.18f).coerceIn(0.36f, 1.16f)
        val fuseTop = GrovePiTessellationMath.scaleColorRgb(0xFFE2EEF8.toInt(), sunShade, 255)
        val fuseSide = GrovePiTessellationMath.scaleColorRgb(0xFF8AA8C0.toInt(), sunShade, 255)
        val wingCol = GrovePiTessellationMath.scaleColorRgb(0xFFC4D9EC.toInt(), sunShade, 255)
        val wingAccent = GrovePiTessellationMath.scaleColorRgb(0xFF0EA5E9.toInt(), sunShade, 255)
        val canopyGlass = 0xEE12384C.toInt()
        val tailFinCol = GrovePiTessellationMath.scaleColorRgb(0xFF1E3A5F.toInt(), sunShade, 255)

        fun tri(a: Int, b: Int, c: Int, ca: Int, cb: Int, cc: Int) {
            GrovePiTessellationMath.pushTriangle(
                planeScreen[a * 4], planeScreen[a * 4 + 1], ca,
                planeScreen[b * 4], planeScreen[b * 4 + 1], cb,
                planeScreen[c * 4], planeScreen[c * 4 + 1], cc,
            )
        }

        GrovePiTessellationMath.beginTriangleBatch()
        // Swept main wings (left & right)
        tri(4, 8, 9, wingCol, wingAccent, wingAccent)
        tri(4, 9, 6, wingCol, wingAccent, fuseSide)
        tri(5, 10, 11, wingCol, wingAccent, wingAccent)
        tri(5, 11, 7, wingCol, wingAccent, fuseSide)
        // Horizontal stabilizers
        tri(6, 14, 3, fuseSide, wingCol, fuseTop)
        tri(7, 15, 3, fuseSide, wingCol, fuseTop)
        // Fuselage nose & dorsal spine + bubble glass canopy
        tri(0, 4, 1, fuseTop, fuseSide, canopyGlass)
        tri(0, 1, 5, fuseTop, canopyGlass, fuseSide)
        tri(1, 4, 6, canopyGlass, fuseSide, fuseSide)
        tri(1, 6, 2, canopyGlass, fuseSide, canopyGlass)
        tri(1, 2, 7, canopyGlass, canopyGlass, fuseSide)
        tri(1, 7, 5, canopyGlass, fuseSide, fuseSide)
        tri(2, 6, 3, fuseTop, fuseSide, fuseTop)
        tri(2, 3, 7, fuseTop, fuseTop, fuseSide)
        // Twin canted vertical tail fins
        tri(6, 12, 3, fuseSide, tailFinCol, wingAccent)
        tri(7, 13, 3, fuseSide, tailFinCol, wingAccent)

        GrovePiTessellationMath.flushTriangleBatch(
            canvas,
            fillPaint,
            true,
            if (engine.showPiTessellationWire) 0xCC38F8FF.toInt() else 0x55102430,
            (if (engine.showPiTessellationWire) 1.0f else 0.65f) * d,
            linePaint,
        )

        // Dual Left & Right DSI Side Intakes + Dark Splitter Channels + Turbofan Nozzles
        for (nacelle in 0..1) {
            val sideSign = if (nacelle == 0) -0.52f else 0.52f
            val inX = posX + fwdX * 1.4f + upX * 0.04f + rightX * (sideSign * 1.25f)
            val inY = posY + fwdY * 1.4f + upY * 0.04f + rightY * (sideSign * 1.25f)
            val inZ = posZ + fwdZ * 1.4f + upZ * 0.04f + rightZ * (sideSign * 1.25f)
            engine.projectWorldPoint(inX, inY, inZ, w, h, p0)
            if (p0[3] > 0f) {
                val intakeR = (2.8f * d).coerceAtLeast(1.8f * d)
                fillPaint.color = 0xFF0A141C.toInt()
                canvas.drawCircle(p0[0], p0[1], intakeR, fillPaint)
            }
            val thr = if (nacelle == 0) leftThrust01 else rightThrust01
            val nxW = posX - fwdX * 4.25f + upX * 0.18f + rightX * sideSign
            val nyW = posY - fwdY * 4.25f + upY * 0.18f + rightY * sideSign
            val nzW = posZ - fwdZ * 4.25f + upZ * 0.18f + rightZ * sideSign
            engine.projectWorldPoint(nxW, nyW, nzW, w, h, p0)
            if (p0[3] > 0f) {
                val glowR = (2.6f + thr * 4.8f) * d
                fillPaint.color = 0x6638BDF8
                canvas.drawCircle(p0[0], p0[1], glowR * 1.65f, fillPaint)
                fillPaint.color = if (thr > 0.84f) 0xFFFFB74D.toInt() else 0xFF7DD3FC.toInt()
                canvas.drawCircle(p0[0], p0[1], glowR * 0.78f, fillPaint)
            }
        }
        // Canopy Sill Highlight Arch
        linePaint.strokeWidth = 1.6f * d
        linePaint.color = 0xBB38BDF8.toInt()
        canvas.drawLine(planeScreen[1 * 4], planeScreen[1 * 4 + 1], planeScreen[2 * 4], planeScreen[2 * 4 + 1], linePaint)

        // Leading-Edge Wing Rime Ice Glaze & Electro-Thermal De-Ice Boot Glow
        if (engine.wingDeIceEnabled || engine.wingIceAccum01 > 0.06f) {
            linePaint.strokeWidth = (if (engine.wingDeIceEnabled) 2.8f else 2.2f + engine.wingIceAccum01 * 2.2f) * d
            linePaint.color = if (engine.wingDeIceEnabled) {
                lerpArgb(0xFF38BDF8.toInt(), 0xFFF59E0B.toInt(), engine.deIceBootPulse01)
            } else {
                Color.argb((120 + engine.wingIceAccum01 * 130f).roundToInt().coerceIn(80, 250), 224, 242, 254)
            }
            canvas.drawLine(planeScreen[4 * 4], planeScreen[4 * 4 + 1], planeScreen[8 * 4], planeScreen[8 * 4 + 1], linePaint)
            canvas.drawLine(planeScreen[5 * 4], planeScreen[5 * 4 + 1], planeScreen[10 * 4], planeScreen[10 * 4 + 1], linePaint)
        }

        // Port wingtip Red (`#EF4444`), Starboard wingtip Green (`#22C55E`), and 1.2 Hz anti-collision White Strobe!
        fillPaint.color = 0xFFEF4444.toInt()
        canvas.drawCircle(planeScreen[8 * 4], planeScreen[8 * 4 + 1], 2.4f * d, fillPaint)
        fillPaint.color = 0xFF22C55E.toInt()
        canvas.drawCircle(planeScreen[10 * 4], planeScreen[10 * 4 + 1], 2.4f * d, fillPaint)
        if (((engine.simTimeSec * 1.4f) % 1.0f) < 0.14f) {
            fillPaint.color = 0xEEFFFFFF.toInt()
            canvas.drawCircle(planeScreen[12 * 4], planeScreen[12 * 4 + 1], 3.4f * d, fillPaint)
            canvas.drawCircle(planeScreen[13 * 4], planeScreen[13 * 4 + 1], 3.4f * d, fillPaint)
        }
    }

    /**
     * Renders the visceral sensation of flying *THROUGH* volumetric clouds:
     *   - Soft Mie-scattered cloud mist veil proportional to `inCloudImmersion01`
     *   - Radial high-speed vapor wisps & condensation streaks rushing past the canopy/wings!
     */
    private fun drawHighSpeedMachStreaksAndAfterburnerGlow(canvas: Canvas, w: Float, h: Float, d: Float) {
        if (engine.throttle01 > 0.82f &&
            engine.cameraMode != FlightCameraMode.COCKPIT_HUD &&
            engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET
        ) {
            val abNorm = ((engine.throttle01 - 0.82f) / 0.18f).coerceIn(0f, 1f)
            val flicker = 0.86f + 0.14f * sin(engine.simTimeSec * 42f)
            for (dIdx in 0..2) {
                val aftDist = 2.6f + dIdx * 1.15f
                engine.projectWorldPoint(
                    engine.renderPosX - engine.renderFwdX * aftDist,
                    engine.renderPosY - engine.renderFwdY * aftDist,
                    engine.renderPosZ - engine.renderFwdZ * aftDist,
                    w, h, p0,
                )
                if (p0[3] > 0.8f && p0[0] in -40f..(w + 40f) && p0[1] in -40f..(h + 40f)) {
                    val glowR = ((1.25f - dIdx * 0.28f) * p0[2] * (0.75f + 0.45f * abNorm)).coerceIn(4f * d, 36f * d)
                    val a = ((175f - dIdx * 42f) * abNorm * flicker).toInt().coerceIn(14, 195)
                    fillPaint.shader = RadialGradient(
                        p0[0], p0[1], glowR,
                        intArrayOf(
                            Color.argb(a, 255, 242, 196),
                            Color.argb((a * 0.65f).toInt(), 255, 138, 42),
                            0x00FF5E14,
                        ),
                        floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(p0[0], p0[1], glowR, fillPaint)
                    fillPaint.shader = null
                }
            }
        }
    }

    /**
     * Renders clean centered forward-scatter Mie cloud haze strictly within active cloud clusters
     * without left/right viewscreen side curtains or edge artifacts.
     */
    private fun drawInCloudVaporImmersion(canvas: Canvas, w: Float, h: Float, d: Float) {
        val imm = max(engine.inCloudImmersion01, engine.viewportCloudFog01)
        if (imm <= 0.08f) return

        val isDay = engine.sunElevationDeg > -2.0f
        val mistR = if (isDay) 228 else 48
        val mistG = if (isDay) 238 else 64
        val mistB = if (isDay) 250 else 96

        // 1) Volumetric atmospheric cloud-fog immersion veil covering viewport corners via soft RadialGradient
        val fullFogA = ((imm - 0.08f) / 0.92f * (if (isDay) 224f else 204f)).roundToInt().coerceIn(0, 228)
        if (fullFogA > 4) {
            val edgeFogA = (fullFogA * 0.88f).roundToInt().coerceIn(0, 212)
            val fogRad = (hypotScreen(w, h) * 0.62f).coerceAtLeast(32f * d)
            fillPaint.shader = RadialGradient(
                w * 0.5f, h * 0.5f, fogRad,
                intArrayOf(
                    Color.argb(fullFogA, mistR, mistG, mistB),
                    Color.argb((fullFogA * 0.94f).roundToInt(), mistR, mistG, mistB),
                    Color.argb(edgeFogA, mistR, mistG, mistB),
                ),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(w * 0.5f, h * 0.5f, fogRad, fillPaint)
            fillPaint.shader = null
        }

        // 2) Bright forward-scattered Mie vapor halo ahead of the nose
        engine.projectWorldPoint(
            engine.renderPosX + engine.renderFwdX * 140f,
            engine.renderPosY + engine.renderFwdY * 140f,
            engine.renderPosZ + engine.renderFwdZ * 140f,
            w, h, p0,
        )
        val cx = if (p0[3] > 1f) p0[0].coerceIn(w * 0.25f, w * 0.75f) else w * 0.5f
        val cy = if (p0[3] > 1f) p0[1].coerceIn(h * 0.22f, h * 0.74f) else h * 0.46f
        val hazeAlpha = ((imm - 0.08f) * (if (isDay) 84f else 64f)).toInt().coerceIn(0, 96)
        if (hazeAlpha <= 2) return

        val r = (hypotScreen(w, h) * 0.48f).coerceAtLeast(16f * d)
        fillPaint.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(
                Color.argb(hazeAlpha, mistR, mistG, mistB),
                Color.argb((hazeAlpha * 0.42f).toInt(), mistR, mistG, mistB),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, fillPaint)
        fillPaint.shader = null
    }

    private fun hypotScreen(w: Float, h: Float): Float = sqrt(w * w + h * h)

    /**
     * Stage 126: Renders shared NOAA/Flight weather precipitation (rain streaks or variable-density
     * snowfall) and Storm Gale 3D forked lightning bolts in Software 3D+ mode.
     */
    private fun drawFlightWeatherPrecipitationAndLightning(canvas: Canvas, w: Float, h: Float, d: Float) {
        // 1) Storm Gale 3D Forked Lightning Bolt & Canopy Flash
        if (engine.flightLightningFlash01 > 0.03f) {
            fillPaint.shader = null
            fillPaint.color = Color.argb((engine.flightLightningFlash01 * 88f).roundToInt().coerceIn(8, 96), 218, 238, 255)
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            if (engine.flightBoltAlpha01 > 0.05f) {
                val bA = (engine.flightBoltAlpha01 * 255f).roundToInt().coerceIn(40, 255)
                val hA = (engine.flightBoltAlpha01 * 130f).roundToInt().coerceIn(20, 140)
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeCap = Paint.Cap.ROUND
                for (k in 0 until 8) {
                    engine.projectWorldPoint(engine.flightBoltWorldX[k], engine.flightBoltWorldY[k], engine.flightBoltWorldZ[k], w, h, p0)
                    engine.projectWorldPoint(engine.flightBoltWorldX[k + 1], engine.flightBoltWorldY[k + 1], engine.flightBoltWorldZ[k + 1], w, h, p1)
                    if (p0[3] <= 10f || p1[3] <= 10f) continue
                    linePaint.color = Color.argb(hA, 128, 206, 255)
                    linePaint.strokeWidth = 6.5f * d
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                    linePaint.color = Color.argb(bA, 246, 252, 255)
                    linePaint.strokeWidth = 2.4f * d
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }
        }

        // 2) Rain Streaks or Variable-Density Swirling Snowflakes strictly BELOW cloud tops (ZERO precip above clouds!)
        val belowTops = (1.0f - engine.aboveStormCloudDeck01).coerceIn(0.0f, 1.0f)
        val pInt = engine.flightPrecipIntensity01 * belowTops
        if (pInt <= 0.05f || engine.posY > SenviaFlightSimulatorEngine.CLOUD_TOP_ALT_M + 75f) return
        val t = engine.simTimeSec
        val count = (28 + pInt * 115f).roundToInt().coerceIn(24, 145)
        if (engine.flightIsSnowing) {
            fillPaint.shader = null
            for (i in 0 until count) {
                val px = (((i * 97 + (t * (120f + pInt * 240f)).toInt()) % 1000) / 1000f) * w
                val py = (((i * 53 + (t * (220f + pInt * 280f)).toInt()) % 1000) / 1000f) * h
                val swayX = sin(t * 3.2f + i * 0.8f) * (8f + 16f * pInt) * d
                val rad = (1.6f + (i % 3) * 0.9f + pInt * 1.1f) * d
                fillPaint.color = Color.argb((145 + (i % 95)).coerceIn(130, 245), 242, 248, 255)
                canvas.drawCircle((px + swayX + w) % w, py, rad, fillPaint)
            }
        } else {
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            val rainDropLen = (14f + 22f * pInt) * d
            val slantX = (-6f - 14f * engine.flightStormGale01) * d
            for (i in 0 until count) {
                val px = (((i * 89 + (t * 210f).toInt()) % 1000) / 1000f) * w
                val py = (((i * 61 + (t * (540f + 380f * pInt)).toInt()) % 1000) / 1000f) * h
                linePaint.color = Color.argb((95 + (pInt * 110f).toInt()).coerceIn(80, 210), 184, 232, 255)
                linePaint.strokeWidth = (1.0f + 0.7f * pInt) * d
                canvas.drawLine(px, py, px + slantX, py + rainDropLen, linePaint)
            }
        }
    }

    private fun lerpArgb(c0: Int, c1: Int, tRaw: Float): Int {
        val t = tRaw.coerceIn(0.0f, 1.0f)
        val a0 = (c0 ushr 24) and 0xFF
        val r0 = (c0 ushr 16) and 0xFF
        val g0 = (c0 ushr 8) and 0xFF
        val b0 = c0 and 0xFF
        val a1 = (c1 ushr 24) and 0xFF
        val r1 = (c1 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF
        val b1 = c1 and 0xFF
        return Color.argb(
            (a0 + (a1 - a0) * t).roundToInt(),
            (r0 + (r1 - r0) * t).roundToInt(),
            (g0 + (g1 - g0) * t).roundToInt(),
            (b0 + (b1 - b0) * t).roundToInt(),
        )
    }

    private fun drawAvionicsHudAndFlightControls(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        lod: SimLodPreset,
    ) {
        val sqSize = 40f * d
        cleanBtnRect.set(w - sqSize - 8f * d, 8f * d, w - 8f * d, 8f * d + sqSize)
        fillPaint.shader = null
        fillPaint.color = if (engine.cleanViewMode) 0xEE1C545E.toInt() else 0xD80A1F28.toInt()
        canvas.drawRoundRect(cleanBtnRect, 4f * d, 4f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (engine.cleanViewMode) 0xFFFDE047.toInt() else SenviaUiChrome.PRIMARY_CYAN
        linePaint.strokeWidth = 1.6f * d
        canvas.drawRoundRect(cleanBtnRect, 4f * d, 4f * d, linePaint)
        val prevSmallSz = smallPaint.textSize
        smallPaint.textSize = 9.2f * d
        smallPaint.color = if (engine.cleanViewMode) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt()
        val clnL1 = "✦"
        val clnL2 = if (engine.cleanViewMode) "LBL OFF" else "LBL ON"
        canvas.drawText(clnL1, cleanBtnRect.centerX() - smallPaint.measureText(clnL1) * 0.5f, cleanBtnRect.centerY() - 2.5f * d, smallPaint)
        canvas.drawText(clnL2, cleanBtnRect.centerX() - smallPaint.measureText(clnL2) * 0.5f, cleanBtnRect.centerY() + 9.5f * d, smallPaint)

        // Direct 1-Tap On-HUD Square Streamlines Button immediately left of Clean View
        val anyFlowOn = engine.showAirfoilStreamlines || engine.showFluidStreamlines
        streamlineBtnRect.set(cleanBtnRect.left - sqSize - 6f * d, 8f * d, cleanBtnRect.left - 6f * d, 8f * d + sqSize)
        fillPaint.color = if (anyFlowOn) 0xEE154956.toInt() else 0xD80A1F28.toInt()
        canvas.drawRoundRect(streamlineBtnRect, 4f * d, 4f * d, fillPaint)
        linePaint.color = if (anyFlowOn) 0xFF38F8FF.toInt() else SenviaUiChrome.BORDER_TEAL
        linePaint.strokeWidth = 1.6f * d
        canvas.drawRoundRect(streamlineBtnRect, 4f * d, 4f * d, linePaint)
        smallPaint.color = if (anyFlowOn) 0xFF7DF9FF.toInt() else 0xFFF1F5F9.toInt()
        val flwL1 = "〰"
        val flwL2 = if (anyFlowOn) "FLOW ON" else "FLOW OFF"
        canvas.drawText(flwL1, streamlineBtnRect.centerX() - smallPaint.measureText(flwL1) * 0.5f, streamlineBtnRect.centerY() - 2.5f * d, smallPaint)
        canvas.drawText(flwL2, streamlineBtnRect.centerX() - smallPaint.measureText(flwL2) * 0.5f, streamlineBtnRect.centerY() + 9.5f * d, smallPaint)

        // Direct 1-Tap Cockpit Wing De-Icer Button stacked cleanly below EJECT (zero overlap with GYRO label!)
        val deTop = cleanBtnRect.bottom + 62f * d
        deIceBtnRect.set(cleanBtnRect.left, deTop, cleanBtnRect.right, deTop + sqSize)
        val icePctHud = (engine.wingIceAccum01 * 100f).roundToInt()
        val iceAlert = engine.wingIceAccum01 > 0.08f && !engine.wingDeIceEnabled
        fillPaint.color = when {
            engine.wingDeIceEnabled -> 0xEE59320C.toInt()
            iceAlert -> 0xEE11405C.toInt()
            else -> 0xD80A1F28.toInt()
        }
        canvas.drawRoundRect(deIceBtnRect, 4f * d, 4f * d, fillPaint)
        linePaint.color = when {
            engine.wingDeIceEnabled -> lerpArgb(0xFF38BDF8.toInt(), 0xFFF59E0B.toInt(), engine.deIceBootPulse01)
            iceAlert -> 0xFFFACC15.toInt()
            else -> SenviaUiChrome.BORDER_TEAL
        }
        linePaint.strokeWidth = (if (engine.wingDeIceEnabled || iceAlert) 2.0f else 1.4f) * d
        canvas.drawRoundRect(deIceBtnRect, 4f * d, 4f * d, linePaint)
        smallPaint.color = when {
            engine.wingDeIceEnabled -> 0xFFFDE047.toInt()
            iceAlert -> 0xFFBAE6FD.toInt()
            else -> 0xFFE2F8FB.toInt()
        }
        val deL1 = if (engine.wingDeIceEnabled) "🔥" else "❄"
        val deL2 = if (iceAlert) "ICE $icePctHud%" else "DE-ICE"
        canvas.drawText(deL1, deIceBtnRect.centerX() - smallPaint.measureText(deL1) * 0.5f, deIceBtnRect.centerY() - 2.5f * d, smallPaint)
        canvas.drawText(deL2, deIceBtnRect.centerX() - smallPaint.measureText(deL2) * 0.5f, deIceBtnRect.centerY() + 9.5f * d, smallPaint)
        smallPaint.textSize = prevSmallSz

        // Subtle peripheral canopy frost glaze & active warm defroster rim tint
        if (engine.canopyFrost01 > 0.04f) {
            val frostA = (engine.canopyFrost01 * 135f).roundToInt().coerceIn(8, 145)
            val rimCol = if (engine.wingDeIceEnabled) Color.argb((frostA * 0.65f).roundToInt(), 251, 191, 36) else Color.argb(frostA, 224, 242, 254)
            fillPaint.shader = RadialGradient(
                w * 0.5f, h * 0.5f, max(w, h) * 0.62f,
                intArrayOf(0x00E0F2FE, 0x00E0F2FE, rimCol),
                floatArrayOf(0f, 0.64f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            fillPaint.shader = null
        }

        // Always-visible HUD Horizon, Telemetry Card, Compass Gimbal & Tactical Map (only floating world labels toggle in Clean View)
        run {
            // 1) Central Avionics Artificial Horizon & Pitch Ladder (rotates with bank in Cockpit mode!)
            val cx = w * 0.5f
            val cy = h * 0.46f
            val hudCol = 0xCC38F8FF.toInt()
            linePaint.color = hudCol
            linePaint.strokeWidth = 1.35f * d

            canvas.save()
            val rollHudDeg = if (engine.cameraMode == FlightCameraMode.COCKPIT_HUD) -engine.bankRollDeg else -engine.bankRollDeg * 0.35f
            canvas.rotate(rollHudDeg, cx, cy)
            val pxPerDeg = 3.2f * d
            val pitchOffY = engine.pitchDeg * pxPerDeg
            // Artificial horizon bars
            canvas.drawLine(cx - 58f * d, cy + pitchOffY, cx - 18f * d, cy + pitchOffY, linePaint)
            canvas.drawLine(cx + 18f * d, cy + pitchOffY, cx + 58f * d, cy + pitchOffY, linePaint)
            // +10 / -10 deg pitch rungs
            for (degRung in intArrayOf(-10, 10)) {
                val ry = cy + pitchOffY - degRung * pxPerDeg
                if (abs(ry - cy) < 68f * d) {
                    canvas.drawLine(cx - 28f * d, ry, cx - 12f * d, ry, linePaint)
                    canvas.drawLine(cx + 12f * d, ry, cx + 28f * d, ry, linePaint)
                }
            }
            canvas.restore()

            // Fixed aircraft boresight "W" reticle
            linePaint.color = SenviaUiChrome.ACCENT_GOLD
            linePaint.strokeWidth = 1.6f * d
            hudPath.reset()
            hudPath.moveTo(cx - 14f * d, cy)
            hudPath.lineTo(cx - 5f * d, cy)
            hudPath.lineTo(cx, cy + 4f * d)
            hudPath.lineTo(cx + 5f * d, cy)
            hudPath.lineTo(cx + 14f * d, cy)
            canvas.drawPath(hudPath, linePaint)

            // 2) Top-Left Flight Telemetry & Cloud-Stratum / Predictive-FPS Badge
            val knots = (engine.airspeedMps * 1.94384f).roundToInt()
            val altFt = (engine.renderPosY * 3.28084f).roundToInt()
            val vsiFpm = (engine.verticalSpeedMps * 196.85f).roundToInt()
            val clkHr = engine.localClockHours.toInt() % 24
            val clkMin = ((engine.localClockHours - engine.localClockHours.toInt()) * 60f).toInt().coerceIn(0, 59)

            val isWideHud = w >= 540f * d
            hudBoxRect.set(8f * d, 8f * d, min(w - 178f * d, 358f * d), 66f * d)
            fillPaint.color = 0xC605131A.toInt()
            canvas.drawRoundRect(hudBoxRect, 10f * d, 10f * d, fillPaint)
            linePaint.color = SenviaUiChrome.BORDER_TEAL
            linePaint.strokeWidth = 1.1f * d
            canvas.drawRoundRect(hudBoxRect, 10f * d, 10f * d, linePaint)

            val aoaDeg = engine.angleOfAttackRad * (180.0f / PI.toFloat())
            canvas.save()
            canvas.clipRect(hudBoxRect.left + 3f * d, hudBoxRect.top + 2f * d, hudBoxRect.right - 4f * d, hudBoxRect.bottom - 2f * d)
            hudPaint.color = SenviaUiChrome.ACCENT_GOLD
            val row1 = if (isWideHud && hudBoxRect.width() >= 300f * d) {
                String.format(
                    Locale.US,
                    "%d KT • ALT %d FT (%+.0f m/s) • HDG %03d° • %.1fG • AoA %+.1f°",
                    knots,
                    altFt,
                    engine.verticalSpeedMps,
                    engine.headingCompassDeg.roundToInt() % 360,
                    engine.gLoadFactor,
                    aoaDeg,
                )
            } else {
                String.format(
                    Locale.US,
                    "%d KT • %d FT • HDG %03d° • %.1fG • α%+.1f°",
                    knots,
                    altFt,
                    engine.headingCompassDeg.roundToInt() % 360,
                    engine.gLoadFactor,
                    aoaDeg,
                )
            }
            com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, row1, hudBoxRect.left + 8f * d, hudBoxRect.top + 16.5f * d, hudPaint, hudBoxRect.width() - 16f * d)

            smallPaint.color = SenviaUiChrome.PRIMARY_CYAN
            val iceTag = when {
                engine.wingDeIceEnabled -> " • 🔥DE-ICE"
                engine.wingIceAccum01 > 0.08f -> " • ❄${(engine.wingIceAccum01 * 100f).roundToInt()}%"
                else -> ""
            }
            val row2 = String.format(
                Locale.US,
                "%s • %02d:%02d • %+.0f°C%s",
                engine.cloudStratumStatusLabel(),
                clkHr,
                clkMin,
                engine.outsideAirTempC,
                iceTag,
            )
            com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, row2, hudBoxRect.left + 8f * d, hudBoxRect.top + 33f * d, smallPaint, hudBoxRect.width() - 16f * d)

            smallPaint.color = 0xFFB8E6EE.toInt()
            val row3 = String.format(
                Locale.US,
                "%s • %s • VSI %+d",
                lod.shortLabel,
                engine.scheduler.formatCompactBadge(),
                vsiFpm,
            )
            com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, row3, hudBoxRect.left + 8f * d, hudBoxRect.top + 49f * d, smallPaint, hudBoxRect.width() - 16f * d)
            canvas.restore()

            if (engine.stallWarningActive) {
                hudPaint.color = 0xFFEF4444.toInt()
                canvas.drawText("⚠ STALL / HIGH AOA", cx - 48f * d, cy - 36f * d, hudPaint)
            } else if (engine.wingIceAccum01 > 0.12f) {
                hudPaint.color = if (engine.wingDeIceEnabled) 0xFF38BDF8.toInt() else 0xFFBAE6FD.toInt()
                val iceMsg = if (engine.wingDeIceEnabled) {
                    "🔥 DE-ICING WINGS (${(engine.wingIceAccum01 * 100f).roundToInt()}%)"
                } else {
                    "❄ WING ICE ${(engine.wingIceAccum01 * 100f).roundToInt()}% • ENABLE DE-ICE"
                }
                canvas.drawText(iceMsg, cx - hudPaint.measureText(iceMsg) * 0.5f, cy - 36f * d, hudPaint)
            } else if (engine.lowAltTurbulence01 > 0.35f) {
                hudPaint.color = 0xFFFACC15.toInt()
                val tMsg = "〰 LOW-ALT TURBULENCE"
                canvas.drawText(tMsg, cx - hudPaint.measureText(tMsg) * 0.5f, cy - 36f * d, hudPaint)
            }

        }

        // 3-Axis 3D Gyroscopic Compass Gimbal — placed clear of right buttons and top-left HUD
        run {
            val wideNow = w > h * 1.15f
            val gimbalRad = if (wideNow) 21f * d else 18f * d
            val gimbalCx = (w - 126f * d).coerceAtLeast(hudBoxRect.right + 30f * d)
            val gimbalCy = 32f * d
            engine.dogfightSystem.draw3DCompassGimbalHud(
                canvas = canvas,
                engine = engine,
                cx = gimbalCx,
                cy = gimbalCy,
                radiusPx = gimbalRad,
                d = d,
                fillPaint = fillPaint,
                linePaint = linePaint,
                smallPaint = smallPaint,
            )
        }

        // Top-Left Tactical Terrain & Dogfight Map cleanly below Mission Strip (never overlapping!)
        run {
            val mapSize = if (engine.flightMapExpanded) min(w * 0.36f, 134f * d) else 74f * d
            val mapTop = 109f * d
            if (mapTop + mapSize < h - 186f * d) {
                flightMapRect.set(8f * d, mapTop, 8f * d + mapSize, mapTop + mapSize)
                fillPaint.color = 0xC204131A.toInt()
                canvas.drawRoundRect(flightMapRect, 4f * d, 4f * d, fillPaint)
                linePaint.color = SenviaUiChrome.PRIMARY_CYAN
                linePaint.strokeWidth = 1.2f * d
                canvas.drawRoundRect(flightMapRect, 4f * d, 4f * d, linePaint)

                val mapRangeM = if (engine.flightMapExpanded) 4200f else 2600f
                val mScale = (mapSize * 0.44f) / mapRangeM
                val mCx = flightMapRect.centerX()
                val mCy = flightMapRect.centerY()
                linePaint.color = 0x4438BDF8
                linePaint.strokeWidth = 0.8f * d
                canvas.drawCircle(mCx, mCy, mapSize * 0.24f, linePaint)
                canvas.drawCircle(mCx, mCy, mapSize * 0.44f, linePaint)

                for (bi in 0 until FlightDogfightAndMissionSystem.MAX_BANDITS) {
                    val b = engine.dogfightSystem.bandits[bi]
                    if (!b.active) continue
                    val dxM = ((b.posX - engine.renderPosX) * mScale).coerceIn(-mapSize * 0.44f, mapSize * 0.44f)
                    val dzM = ((b.posZ - engine.renderPosZ) * mScale).coerceIn(-mapSize * 0.44f, mapSize * 0.44f)
                    fillPaint.color = 0xFFEF4444.toInt()
                    canvas.drawCircle(mCx + dxM, mCy + dzM, 2.8f * d, fillPaint)
                }
                val hRad = engine.headingCompassDeg * (PI.toFloat() / 180.0f)
                linePaint.color = 0xFFFACC15.toInt()
                linePaint.strokeWidth = 1.8f * d
                canvas.drawLine(mCx, mCy, mCx + sin(hRad) * 14f * d, mCy - cos(hRad) * 14f * d, linePaint)
                fillPaint.color = 0xFF22D3EE.toInt()
                canvas.drawCircle(mCx, mCy, 3.0f * d, fillPaint)
                smallPaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawText(if (engine.flightMapExpanded) "MAP-" else "MAP+", flightMapRect.left + 6f * d, flightMapRect.top + 12f * d, smallPaint)
            } else {
                flightMapRect.setEmpty()
            }
        }

        // 2B) Circular Cockpit Eject / Parachute Button directly below top-right Square Clean View button
        val isEjected = engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET
        val ejRad = 23f * d
        val ejCx = w - ejRad - 8f * d
        val ejCy = cleanBtnRect.bottom + 8f * d + ejRad
        ejectBtnRect.set(ejCx - ejRad, ejCy - ejRad, ejCx + ejRad, ejCy + ejRad)
        fillPaint.color = if (isEjected) 0xEE1E3A5F.toInt() else 0xEE5C1420.toInt()
        canvas.drawCircle(ejCx, ejCy, ejRad, fillPaint)
        linePaint.color = if (isEjected) SenviaUiChrome.PRIMARY_CYAN else 0xFFFACC15.toInt()
        linePaint.strokeWidth = 1.6f * d
        canvas.drawCircle(ejCx, ejCy, ejRad, linePaint)
        val ejPrevSz = smallPaint.textSize
        smallPaint.textSize = 8.8f * d
        smallPaint.color = if (isEjected) 0xFFF8FAFC.toInt() else 0xFFFDE047.toInt()
        val ejL1 = if (engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET || engine.ejectSystem.phase == PilotFlightPhase.EJECT_FREEFALL) "🪂" else "✈"
        val ejL2 = when (engine.ejectSystem.phase) {
            PilotFlightPhase.IN_COCKPIT_JET -> "EJECT"
            PilotFlightPhase.EJECT_FREEFALL -> "CHUTE"
            else -> "JET"
        }
        canvas.drawText(ejL1, ejCx - smallPaint.measureText(ejL1) * 0.5f, ejCy - 1.5f * d, smallPaint)
        canvas.drawText(ejL2, ejCx - smallPaint.measureText(ejL2) * 0.5f, ejCy + 10.0f * d, smallPaint)
        smallPaint.textSize = ejPrevSz

        if (!engine.cleanViewMode && engine.ejectSystem.phase == PilotFlightPhase.LANDED_ON_GROUND) {
            val softLanding = engine.ejectSystem.lastTouchdownVerticalMps < 3.8f
            hudPaint.color = if (softLanding) 0xFF4ADE80.toInt() else SenviaUiChrome.ACCENT_GOLD
            canvas.drawText(
                String.format(
                    Locale.US,
                    "🪂 %s (%.1f m/s) — Tap RE-BOARD JET to fly!",
                    if (softLanding) "FEATHER FLARE TOUCHDOWN" else "PARACHUTE LANDED",
                    engine.ejectSystem.lastTouchdownVerticalMps,
                ),
                w * 0.5f - 115f * d,
                h * 0.30f,
                hudPaint,
            )
        }

        // 3) Twin-Thumb Coupled Cockpit Control Horns (Left Thumb Pad + Right Thumb Pad + Live Rotating Yoke Wheel Bridge!)
        //    - Both thumbs UP -> DIVE | Both thumbs DOWN -> LIFT
        //    - Relative vertical (one up, one down) -> ROLL like a cockpit wheel!
        //    - Both shift Left/Right -> RUDDER + Differential L/R Jet Engines!
        val resp = SenviaResponsiveMetrics.of(context)
        val padScale = (resp.controlScale / 1.22f).coerceIn(1.06f, 1.32f)
        val padBot = h - 10f * d
        val hornW = min(168f * d * padScale, w * 0.34f).coerceAtLeast(134f * d)
        val hornH = min(158f * d * padScale, h * 0.40f).coerceAtLeast(118f * d)
        leftThumbRect.set(12f * d, padBot - hornH, 12f * d + hornW, padBot)
        rightThumbRect.set(w - 12f * d - hornW, padBot - hornH, w - 12f * d, padBot)

        // Dual L/R differential master throttle quadrant docked immediately left of the right control D-pad,
        // freeing the center viewport over the aircraft while avoiding overlap with either thumb pad.
        if (!isEjected) {
            val gapRightPad = 14f * d
            val aisleLeft = leftThumbRect.right + 12f * d
            val thrRight = rightThumbRect.left - gapRightPad
            val aisleW = (thrRight - aisleLeft).coerceAtLeast(48f * d)
            val thrW = min(68f * d, aisleW)
            val thrLeft = thrRight - thrW
            val thrTopY = max(h * 0.50f, rightThumbRect.top).coerceAtMost(padBot - 92f * d)
            throttleRect.set(thrLeft, thrTopY, thrRight, padBot)
            if (throttleRect.height() >= 48f * d) {
                val fsThr = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
                fillPaint.color = 0xB8071820.toInt()
                canvas.drawRoundRect(throttleRect, 9f * d, 9f * d, fillPaint)
                linePaint.color = SenviaUiChrome.BORDER_TEAL
                linePaint.strokeWidth = 1.25f * d
                canvas.drawRoundRect(throttleRect, 9f * d, 9f * d, linePaint)
                val midX = throttleRect.centerX()
                val fillTopL = throttleRect.bottom - throttleRect.height() * engine.leftJetThrust01.coerceIn(0f, 1f)
                val fillTopR = throttleRect.bottom - throttleRect.height() * engine.rightJetThrust01.coerceIn(0f, 1f)
                fillPaint.color = if (engine.leftJetThrust01 > 0.85f) 0xBBFB923C.toInt() else 0xBB22C55E.toInt()
                canvas.drawRoundRect(throttleRect.left + 3f * d, fillTopL, midX - 1.5f * d, throttleRect.bottom - 3f * d, 4f * d, 4f * d, fillPaint)
                fillPaint.color = if (engine.rightJetThrust01 > 0.85f) 0xBBFB923C.toInt() else 0xBB38BDF8.toInt()
                canvas.drawRoundRect(midX + 1.5f * d, fillTopR, throttleRect.right - 3f * d, throttleRect.bottom - 3f * d, 4f * d, 4f * d, fillPaint)
                val masterY = throttleRect.bottom - throttleRect.height() * engine.throttle01.coerceIn(0f, 1f)
                linePaint.color = SenviaUiChrome.ACCENT_GOLD
                linePaint.strokeWidth = 1.8f * d
                canvas.drawLine(throttleRect.left + 2f * d, masterY, throttleRect.right - 2f * d, masterY, linePaint)
                smallPaint.color = SenviaUiChrome.TEXT_ICE
                smallPaint.textSize = 9.2f * d * fsThr
                val thrLbl = "L|R THR"
                canvas.drawText(thrLbl, throttleRect.centerX() - smallPaint.measureText(thrLbl) * 0.5f, throttleRect.centerY() + 3.5f * d * fsThr, smallPaint)
            } else {
                throttleRect.setEmpty()
            }
        } else {
            throttleRect.setEmpty()
        }

        // Draw Left & Right Tandem Cockpit Pads
        for (side in 0..1) {
            val rect = if (side == 0) leftThumbRect else rightThumbRect
            val active = if (side == 0) (leftThumbPointerId != -1) else (rightThumbPointerId != -1)
            val nx = if (side == 0) leftThumbNormX else rightThumbNormX
            val ny = if (side == 0) leftThumbNormY else rightThumbNormY

            fillPaint.color = 0xA2071820.toInt()
            canvas.drawRoundRect(rect, 15f * d, 15f * d, fillPaint)
            linePaint.color = if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.PRIMARY_CYAN
            linePaint.strokeWidth = (if (active) 1.6f else 1.2f) * d
            canvas.drawRoundRect(rect, 15f * d, 15f * d, linePaint)

            linePaint.color = 0x3D38F8FF
            linePaint.strokeWidth = 1.0f * d
            canvas.drawLine(rect.left + 8f * d, rect.centerY(), rect.right - 8f * d, rect.centerY(), linePaint)
            canvas.drawLine(rect.centerX(), rect.top + 8f * d, rect.centerX(), rect.bottom - 8f * d, linePaint)

            val kx = rect.centerX() + nx * (rect.width() * 0.36f)
            val ky = rect.centerY() + ny * (rect.height() * 0.36f)
            fillPaint.color = if (active) SenviaUiChrome.ACCENT_GOLD else 0xCC38BDF8.toInt()
            canvas.drawCircle(kx, ky, 21.5f * d, fillPaint)

            smallPaint.color = SenviaUiChrome.TEXT_ICE
            val lbl = if (side == 0) "L-PAD (◄►RUD/THR • ▲▼FLAP)" else "R-PAD (◄►RUD/THR • ▲▼FLAP)"
            canvas.drawText(lbl, rect.left + 1f * d, rect.top - 4f * d, smallPaint)
        }

        // Center Dynamic Tandem Control Bridge: Flap-Bank Wheel + L-THR / R-THR Shift Indicator!
        val midCenterX = w * 0.5f + engine.rudderInput * 18f * d
        val midCenterY = padBot - hornH * 0.48f + engine.yokePitchInput * 12f * d
        if (rightThumbRect.left - leftThumbRect.right > 58f * d) {
            val yokeHalfW = min(38f * d, (rightThumbRect.left - leftThumbRect.right) * 0.32f)
            canvas.save()
            canvas.rotate(engine.yokeRollInput * 36.0f, midCenterX, midCenterY)
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeCap = Paint.Cap.ROUND
            linePaint.color = SenviaUiChrome.PRIMARY_CYAN
            linePaint.strokeWidth = 3.0f * d
            canvas.drawLine(midCenterX - yokeHalfW, midCenterY, midCenterX + yokeHalfW, midCenterY, linePaint)
            canvas.drawLine(midCenterX - yokeHalfW, midCenterY - 12f * d, midCenterX - yokeHalfW, midCenterY + 6f * d, linePaint)
            canvas.drawLine(midCenterX + yokeHalfW, midCenterY - 12f * d, midCenterX + yokeHalfW, midCenterY + 6f * d, linePaint)
            fillPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawCircle(midCenterX, midCenterY, 4.2f * d, fillPaint)
            canvas.restore()
            linePaint.strokeCap = Paint.Cap.BUTT

            if (!engine.cleanViewMode) {
                smallPaint.color = 0xFFB8E6EE.toInt()
                val jetOrChuteStr = if (isEjected) {
                    String.format(Locale.US, "CANOPY %.0f%% • RUD %+.0f%%", engine.ejectSystem.canopyInflation01 * 100f, engine.rudderInput * 100f)
                } else {
                    String.format(
                        Locale.US,
                        "THR L%d%% R%d%% • RUD %+.0f%% • FLP %+.0f%%",
                        (engine.leftJetThrust01 * 100f).roundToInt(),
                        (engine.rightJetThrust01 * 100f).roundToInt(),
                        engine.rudderInput * 100f,
                        engine.flapShiftInput * 100f,
                    )
                }
                canvas.drawText(jetOrChuteStr, w * 0.5f - 82f * d, padBot - 2f * d, smallPaint)
            }
        }

        // 4) Dogfight Seeker Reticle, Target Lock Diamond, Lead Gun Pipper, Mission Strip & FOX-2 / GUN / FLARE Triggers!
        engine.dogfightSystem.drawDogfightReticleTargetLocksAndMissionHud(
            canvas = canvas,
            engine = engine,
            w = w,
            h = h,
            d = d,
            fireMissileBtnRect = fireMissileBtnRect,
            gunBtnRect = gunBtnRect,
            gunAutoBtnRect = gunAutoBtnRect,
            flareBtnRect = flareBtnRect,
            leftThumbRect = leftThumbRect,
            rightThumbRect = rightThumbRect,
            fillPaint = fillPaint,
            linePaint = linePaint,
            hudPaint = hudPaint,
            smallPaint = smallPaint,
        )
    }

    private var lookPointerId: Int = -1
    private var lookDownX: Float = 0f
    private var lookDownY: Float = 0f
    private var lookLastX: Float = 0f
    private var lookLastY: Float = 0f
    private var lookDragged: Boolean = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        this.parent?.requestDisallowInterceptTouchEvent(true)
        val act = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)
        val x = event.getX(idx)
        val y = event.getY(idx)
        val w = width.toFloat().coerceAtLeast(1f)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)

        when (act) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (cleanBtnRect.contains(x, y)) {
                    engine.cleanViewMode = !engine.cleanViewMode
                    onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                if (!streamlineBtnRect.isEmpty && streamlineBtnRect.contains(x, y)) {
                    val nextOn = !(engine.showAirfoilStreamlines || engine.showFluidStreamlines)
                    engine.showAirfoilStreamlines = nextOn
                    if (!nextOn) engine.showFluidStreamlines = false
                    SenviaSimulatorConfig.setFlightStreamlines(context, nextOn)
                    onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                if (!deIceBtnRect.isEmpty && deIceBtnRect.contains(x, y)) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    engine.toggleWingDeIce()
                    onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                if (!flightMapRect.isEmpty && flightMapRect.contains(x, y)) {
                    engine.flightMapExpanded = !engine.flightMapExpanded
                    invalidate()
                    return true
                }
                if (ejectBtnRect.contains(x, y)) {
                    engine.ejectSystem.triggerEjectOrReboard(engine)
                    onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                val slop = 8f * d
                if (!fireMissileBtnRect.isEmpty &&
                    x in (fireMissileBtnRect.left - slop)..(fireMissileBtnRect.right + slop) &&
                    y in (fireMissileBtnRect.top - slop)..(fireMissileBtnRect.bottom + slop)
                ) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    engine.dogfightSystem.firePlayerHeatSeekingMissile(engine)
                    onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                if (!gunBtnRect.isEmpty &&
                    x in (gunBtnRect.left - slop)..(gunBtnRect.right + slop) &&
                    y in (gunBtnRect.top - slop)..(gunBtnRect.bottom + slop)
                ) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    gunPointerId = pid
                    engine.dogfightSystem.gunTriggerHeld = true
                    invalidate()
                    return true
                }
                if (!flareBtnRect.isEmpty &&
                    x in (flareBtnRect.left - slop)..(flareBtnRect.right + slop) &&
                    y in (flareBtnRect.top - slop)..(flareBtnRect.bottom + slop)
                ) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    engine.dogfightSystem.deployPlayerIrFlares(engine)
                    onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                if (leftThumbRect.isEmpty || rightThumbRect.isEmpty) {
                    val resp = SenviaResponsiveMetrics.of(context)
                    val padScale = (resp.controlScale / 1.22f).coerceIn(1.06f, 1.32f)
                    val padBot = h - 10f * d
                    val hornW = min(168f * d * padScale, w * 0.34f).coerceAtLeast(134f * d)
                    val hornH = min(158f * d * padScale, h * 0.40f).coerceAtLeast(118f * d)
                    leftThumbRect.set(12f * d, padBot - hornH, 12f * d + hornW, padBot)
                    rightThumbRect.set(w - 12f * d - hornW, padBot - hornH, w - 12f * d, padBot)
                    if (engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET) {
                        val gapRightPad = 14f * d
                        val aisleLeft = leftThumbRect.right + 12f * d
                        val thrRight = rightThumbRect.left - gapRightPad
                        val aisleW = (thrRight - aisleLeft).coerceAtLeast(48f * d)
                        val thrW = min(68f * d, aisleW)
                        val thrLeft = thrRight - thrW
                        val thrTopY = max(h * 0.50f, rightThumbRect.top).coerceAtMost(padBot - 92f * d)
                        throttleRect.set(thrLeft, thrTopY, thrRight, padBot)
                    }
                }
                if (!throttleRect.isEmpty && x in (throttleRect.left - 14f * d)..(throttleRect.right + 6f * d) &&
                    y in (throttleRect.top - 14f * d)..(throttleRect.bottom + 14f * d)
                ) {
                    throttlePointerId = pid
                    updateThrottleFromY(y)
                    onControlsChanged?.invoke()
                    return true
                }
                val padHitMargin = 22f * d
                val rightPadMinX = if (!throttleRect.isEmpty) {
                    max(rightThumbRect.left - padHitMargin, throttleRect.right + 7f * d)
                } else {
                    rightThumbRect.left - padHitMargin
                }
                val inLeftPad = leftThumbPointerId == -1 &&
                    x in (leftThumbRect.left - padHitMargin)..(leftThumbRect.right + padHitMargin) &&
                    y in (leftThumbRect.top - padHitMargin)..(leftThumbRect.bottom + padHitMargin)
                val inRightPad = rightThumbPointerId == -1 &&
                    x in rightPadMinX..(rightThumbRect.right + padHitMargin) &&
                    y in (rightThumbRect.top - padHitMargin)..(rightThumbRect.bottom + padHitMargin)
                val wasAutoPilot = engine.autopilotMode != FlightAutopilotMode.FREE_STICK
                if (inLeftPad) {
                    leftThumbPointerId = pid
                    updateSingleThumbNorm(isLeft = true, px = x, py = y)
                    recomputeCoupledTwinThumbControls()
                    if (wasAutoPilot) onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                if (inRightPad) {
                    rightThumbPointerId = pid
                    updateSingleThumbNorm(isLeft = false, px = x, py = y)
                    recomputeCoupledTwinThumbControls()
                    if (wasAutoPilot) onControlsChanged?.invoke()
                    invalidate()
                    return true
                }
                if (lookPointerId == -1) {
                    lookPointerId = pid
                    lookDownX = x
                    lookDownY = y
                    lookLastX = x
                    lookLastY = y
                    lookDragged = false
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                var thumbsChanged = false
                for (p in 0 until event.pointerCount) {
                    val id = event.getPointerId(p)
                    val px = event.getX(p)
                    val py = event.getY(p)
                    if (id == leftThumbPointerId) {
                        updateSingleThumbNorm(isLeft = true, px = px, py = py)
                        thumbsChanged = true
                    } else if (id == rightThumbPointerId) {
                        updateSingleThumbNorm(isLeft = false, px = px, py = py)
                        thumbsChanged = true
                    } else if (id == throttlePointerId) {
                        updateThrottleFromY(py)
                    } else if (id == lookPointerId) {
                        val dx = px - lookLastX
                        val dy = py - lookLastY
                        if (abs(px - lookDownX) + abs(py - lookDownY) > 10f * d) {
                            lookDragged = true
                        }
                        lookLastX = px
                        lookLastY = py
                        engine.freeLookDragActive = true
                        engine.freeLookYawOffsetRad = (engine.freeLookYawOffsetRad + dx * 0.0055f).coerceIn(-2.2f, 2.2f)
                        engine.freeLookPitchOffsetRad = (engine.freeLookPitchOffsetRad - dy * 0.0045f).coerceIn(-1.15f, 1.15f)
                    }
                }
                if (thumbsChanged) {
                    recomputeCoupledTwinThumbControls()
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (act == MotionEvent.ACTION_CANCEL || pid == leftThumbPointerId) {
                    leftThumbPointerId = -1
                    leftThumbNormX = 0f
                    leftThumbNormY = 0f
                }
                if (act == MotionEvent.ACTION_CANCEL || pid == rightThumbPointerId) {
                    rightThumbPointerId = -1
                    rightThumbNormX = 0f
                    rightThumbNormY = 0f
                }
                if (act == MotionEvent.ACTION_CANCEL || pid == throttlePointerId) {
                    throttlePointerId = -1
                }
                if (act == MotionEvent.ACTION_CANCEL || pid == gunPointerId) {
                    gunPointerId = -1
                    engine.dogfightSystem.gunTriggerHeld = false
                }
                if (act == MotionEvent.ACTION_CANCEL || pid == lookPointerId) {
                    if (act != MotionEvent.ACTION_CANCEL && !lookDragged) {
                        engine.dogfightSystem.selectBanditAtScreenTap(lookDownX, lookDownY, w, h, d, engine)
                    }
                    lookPointerId = -1
                    engine.freeLookDragActive = false
                }
                recomputeCoupledTwinThumbControls()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateSingleThumbNorm(isLeft: Boolean, px: Float, py: Float) {
        val rect = if (isLeft) leftThumbRect else rightThumbRect
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val halfW = (rect.width() * 0.42f).coerceAtLeast(16f)
        val halfH = (rect.height() * 0.42f).coerceAtLeast(16f)
        // Permit smooth thumb drift up to 1/3 screen width/height off the pad while maintaining responsive edge gain
        val driftX = (px - rect.centerX()).coerceIn(-(halfW + w / 3.0f), halfW + w / 3.0f)
        val driftY = (py - rect.centerY()).coerceIn(-(halfH + h / 3.0f), halfH + h / 3.0f)
        val nx = (driftX / halfW).coerceIn(-1f, 1f)
        val ny = (driftY / halfH).coerceIn(-1f, 1f)
        if (isLeft) {
            leftThumbNormX = nx
            leftThumbNormY = ny
        } else {
            rightThumbNormX = nx
            rightThumbNormY = ny
        }
    }

    /**
     * Evaluates the Unified Tandem Dual-Pad Flight Control Law (shared smoothly for 1 or 2 thumbs with zero mode-snap):
     *   1) Both pads shift LEFT together (`0.5 * (leftX + rightX) < 0`) -> turns rudder LEFT & shifts throttle RIGHT!
     *   2) Both pads shift RIGHT together (`0.5 * (leftX + rightX) > 0`) -> turns rudder RIGHT & shifts throttle LEFT!
     *   3) One side UP & one side DOWN (`(rightY - leftY) / 1.28`) -> shifts differential wing flaps / roll!
     *   4) Both pads UP/DOWN together -> dives / lifts pitch cleanly!
     */
    private fun recomputeCoupledTwinThumbControls() {
        val hasL = leftThumbPointerId != -1
        val hasR = rightThumbPointerId != -1
        val prevPitch = engine.yokePitchInput
        val prevRoll = engine.yokeRollInput
        val prevRud = engine.rudderInput

        if (hasL || hasR) {
            val commonY = (0.5f * (leftThumbNormY + rightThumbNormY)).coerceIn(-1f, 1f)
            val pitchSign = if (SenviaSimulatorConfig.invertFlightPitchCached) -1.0f else 1.0f
            engine.yokePitchInput = (commonY * pitchSign).coerceIn(-1f, 1f)

            // One side UP & one side DOWN -> differential wing flaps + bank roll without single-pad horizontal snap!
            engine.yokeRollInput = ((rightThumbNormY - leftThumbNormY) / 1.28f).coerceIn(-1f, 1f)
            engine.flapShiftInput = engine.yokeRollInput

            // Both pads shift LEFT/RIGHT together -> turns rudder & shifts throttle OPPOSITE (left -> throttle right, right -> throttle left)
            engine.rudderInput = (0.5f * (leftThumbNormX + rightThumbNormX)).coerceIn(-1f, 1f)
            engine.throttleShiftRightInput = (-engine.rudderInput).coerceIn(-1f, 1f)
            engine.symmetricThumbThrustBias = if (hasL && hasR) {
                ((rightThumbNormX - leftThumbNormX) * 0.08f).coerceIn(-0.14f, 0.16f)
            } else 0f
            engine.autopilotMode = FlightAutopilotMode.FREE_STICK
        } else {
            engine.yokePitchInput = 0f
            engine.yokeRollInput = 0f
            engine.rudderInput = 0f
            engine.flapShiftInput = 0f
            engine.throttleShiftRightInput = 0f
            engine.symmetricThumbThrustBias = 0f
        }

        val jerk = abs(engine.yokePitchInput - prevPitch) + abs(engine.yokeRollInput - prevRoll) + abs(engine.rudderInput - prevRud)
        engine.scheduler.notifyControlInputDelta(jerk)
    }

    private fun updateThrottleFromY(py: Float) {
        val span = throttleRect.height().coerceAtLeast(16f)
        val nextThr = ((throttleRect.bottom - py) / span).coerceIn(0.10f, 1.0f)
        engine.scheduler.notifyControlInputDelta(abs(nextThr - engine.throttle01))
        engine.throttle01 = nextThr
    }
}

/**
 * Mountable 3D Flight Simulator Panel with instant presets for climbing through & above the clouds,
 * Day / Golden Sunset / Starry Night cycling, Camera views, Autopilot trim, and live FPS/LOD/Predictor pills.
 */
class SenviaFlightSimulatorPanel(
    context: Context,
    private val tf: Typeface,
    private val fillHeight: Boolean = true,
    val engine: SenviaFlightSimulatorEngine = SenviaFlightSimulatorEngine(),
) : LinearLayout(context) {
    val flightView = SenviaFlightSimulatorView(context, engine, tf)
    private val flightGlView: FlightSimOpenGlSurfaceView? = runCatching {
        FlightSimOpenGlSurfaceView(context, engine)
    }.getOrNull()
    private val flightStageFrame = FrameLayout(context)
    private val controlsHost = LinearLayout(context).apply { orientation = VERTICAL }
    private val readoutTv = TextView(context)
    private val uiHandler = Handler(Looper.getMainLooper())
    private var attached = false
    private var paused = false
    private var uiTickCount = 0L

    private fun syncFlightRenderBackend() {
        val useGl = SenviaSimulatorConfig.shouldUseOpenGlHardware(engine.scheduler.emaFrameCpuMs) && flightGlView != null
        flightView.openGlOverlayOnlyMode = useGl
        flightGlView?.visibility = if (useGl) View.VISIBLE else View.GONE
        if (useGl) {
            flightGlView?.onResume()
            flightGlView?.requestRender()
        } else {
            flightGlView?.onPause()
        }
    }

    private val selfPanelView: View = this
    private val cfgListener: SimConfigListener = object : SimConfigListener {
        override fun onSimConfigChanged() {
            engine.showAirfoilStreamlines = SenviaSimulatorConfig.flightStreamlinesCached
            if (!engine.showAirfoilStreamlines) engine.showFluidStreamlines = false
            syncFlightRenderBackend()
            if (selfPanelView.isAttachedToWindow) {
                rebuildControlStrip()
                flightView.invalidate()
            }
        }
    }

    private val choreographer: android.view.Choreographer by lazy { android.view.Choreographer.getInstance() }
    private var vsyncRunning = false
    private var lastSimStepNs = 0L

    private val globalPauseListener: (Boolean) -> Unit = { isPaused ->
        if (isPaused) {
            choreographer.removeFrameCallback(vsyncFrameCallback)
        } else if (attached && vsyncRunning && !paused) {
            lastSimStepNs = 0L
            choreographer.removeFrameCallback(vsyncFrameCallback)
            choreographer.postFrameCallback(vsyncFrameCallback)
        }
    }

    private val vsyncFrameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!attached || !vsyncRunning || paused || SenviaSimulatorConfig.simulationsPaused) return
            val minStepNs = SenviaSimulatorConfig.computeEffectiveFrameDelayMs(engine.scheduler.emaFrameCpuMs) * 1_000_000L
            val shouldStep = lastSimStepNs == 0L || (frameTimeNanos - lastSimStepNs) >= minStepNs
            if (shouldStep) {
                lastSimStepNs = frameTimeNanos
                val activeLod = SenviaSimulatorConfig.resolveActiveLodTier(engine.scheduler.emaFrameCpuMs)
                val predMode = SenviaSimulatorConfig.predictorModeCached
                if (!paused) {
                    engine.stepFrame(activeLod, predMode)
                    SimProceduralSoundEngine.updateFlightTelemetry(
                        throttle01 = engine.throttle01,
                        airspeedMps = engine.airspeedMps,
                        cloudOrAoA01 = max(engine.inCloudImmersion01, (abs(engine.angleOfAttackRad) * 2.2f).coerceIn(0f, 1f)),
                    )
                    if (flightView.openGlOverlayOnlyMode) {
                        flightGlView?.requestRender()
                    }
                    flightView.invalidate()
                    uiTickCount += 1L
                    if (uiTickCount % 8L == 0L) {
                        updateReadoutLine(activeLod, predMode)
                    }
                }
            }
            choreographer.postFrameCallback(this)
        }
    }

    init {
        orientation = VERTICAL
        SenviaSimulatorConfig.sync(context)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        layoutParams = if (fillHeight) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        flightView.onControlsChanged = {
            rebuildControlStrip()
        }
        flightStageFrame.layoutParams = if (fillHeight) {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = (4 * d).roundToInt() }
        } else {
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (370 * d).roundToInt()).apply { bottomMargin = (6 * d).roundToInt() }
        }
        if (flightGlView != null) {
            flightStageFrame.addView(
                flightGlView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        flightView.setBackgroundColor(Color.TRANSPARENT)
        flightStageFrame.addView(
            flightView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        syncFlightRenderBackend()
        addView(flightStageFrame)
        addView(controlsHost)

        readoutTv.apply {
            typeface = tf
            textSize = 9.4f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding((6 * d).roundToInt(), (2 * d).roundToInt(), (6 * d).roundToInt(), (2 * d).roundToInt())
        }
        addView(readoutTv)

        rebuildControlStrip()
        updateReadoutLine(
            SenviaSimulatorConfig.resolveActiveLodTier(engine.scheduler.emaFrameCpuMs),
            SenviaSimulatorConfig.predictorModeCached,
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        lastSimStepNs = 0L
        vsyncRunning = true
        syncFlightRenderBackend()
        SenviaSimulatorConfig.addListener(cfgListener)
        SenviaSimulatorConfig.registerSimPauseListener(globalPauseListener)
        uiHandler.removeCallbacksAndMessages(null)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        if (!paused && !SenviaSimulatorConfig.simulationsPaused) choreographer.postFrameCallback(vsyncFrameCallback)
    }

    override fun onDetachedFromWindow() {
        attached = false
        vsyncRunning = false
        SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.FLIGHT)
        flightGlView?.onPause()
        SenviaSimulatorConfig.removeListener(cfgListener)
        SenviaSimulatorConfig.unregisterSimPauseListener(globalPauseListener)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        uiHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private fun chip(lbl: String, active: Boolean, strokeCol: Int, onClick: () -> Unit): Button {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val liveTf = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        val fs = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val qMinW = (resources.displayMetrics.widthPixels.coerceAtLeast(320) * 0.25f).roundToInt()
        return Button(context).apply {
            text = lbl
            typeface = liveTf
            textSize = 13.0f * fs
            isAllCaps = false
            minHeight = 0; minimumHeight = 0
            minWidth = qMinW; minimumWidth = qMinW
            setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF1A525C.toInt() else 0xFF0A1E26.toInt(),
                if (active) strokeCol else SenviaUiChrome.BORDER_TEAL,
                6f * d,
                2,
            )
            setTextColor(if (active) 0xFFFDE047.toInt() else 0xFFF8FAFC.toInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins((3 * d).roundToInt(), 0, (3 * d).roundToInt(), 0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun rebuildControlStrip() {
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        controlsHost.removeAllViews()
        readoutTv.visibility = if (engine.cleanViewMode) View.GONE else View.VISIBLE

        // 100%-Visible Single-Row Toggle Bar + 🧰 Toolbox Dropdown for All Non-Toggle Actions (Zero Off-Screen Overflow!)
        val r1 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2 * d).roundToInt(), (2 * d).roundToInt(), (2 * d).roundToInt(), (3 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        fun flexChip(lbl: String, active: Boolean, strokeCol: Int, onClick: () -> Unit): Button =
            chip(lbl, active, strokeCol, onClick).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding((5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt())
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                }
            }

        val df = engine.dogfightSystem
        r1.addView(flexChip(SenviaSimulatorConfig.renderBackendCached.shortLabel, flightView.openGlOverlayOnlyMode, 0xFF38BDF8.toInt()) {
            SenviaSimulatorConfig.cycleRenderBackend(context)
            syncFlightRenderBackend()
            rebuildControlStrip()
            flightView.invalidate()
        })
        r1.addView(flexChip(SimProceduralSoundEngine.soundChipLabel(), SimProceduralSoundEngine.simAudioEnabled, SenviaUiChrome.PRIMARY_CYAN) {
            SimProceduralSoundEngine.toggleSimAudio()
            rebuildControlStrip()
            flightView.invalidate()
        })
        val flowActive = engine.showAirfoilStreamlines || engine.showFluidStreamlines
        val flowChipLabel = if (flowActive) "〰 Streamlines: ON" else "〰 Streamlines: OFF"
        val flowBtn = flexChip(if (flowActive) "〰 Flow" else "〰 Off", flowActive, 0xFF38F8FF.toInt()) {
            val nextOn = !flowActive
            engine.showAirfoilStreamlines = nextOn
            if (!nextOn) engine.showFluidStreamlines = false
            SenviaSimulatorConfig.setFlightStreamlines(context, nextOn)
            rebuildControlStrip()
            flightView.invalidate()
        }
        flowBtn.contentDescription = flowChipLabel
        r1.addView(flowBtn)

        r1.addView(flexChip("Flaps", engine.flapsDeployed, SenviaUiChrome.PRIMARY_CYAN) {
            engine.flapsDeployed = !engine.flapsDeployed
            rebuildControlStrip()
        })
        val deIceLabel = when {
            engine.wingDeIceEnabled -> "🔥 De-Ice"
            engine.wingIceAccum01 > 0.08f -> "❄ Ice ${(engine.wingIceAccum01 * 100f).roundToInt()}%"
            else -> "❄ De-Ice"
        }
        r1.addView(flexChip(deIceLabel, engine.wingDeIceEnabled, 0xFF38BDF8.toInt()) {
            engine.toggleWingDeIce()
            rebuildControlStrip()
            flightView.invalidate()
        })
        r1.addView(flexChip(if (engine.cleanViewMode) "✦ Clean" else "✦ Labels", engine.cleanViewMode, SenviaUiChrome.ACCENT_GOLD) {
            engine.cleanViewMode = !engine.cleanViewMode
            rebuildControlStrip()
            flightView.invalidate()
        })
        r1.addView(flexChip(if (paused) "▶ Play" else "❚❚ Hold", paused, SenviaUiChrome.BORDER_TEAL) {
            paused = !paused
            choreographer.removeFrameCallback(vsyncFrameCallback)
            if (!paused && !SenviaSimulatorConfig.simulationsPaused && attached && vsyncRunning) {
                lastSimStepNs = 0L
                choreographer.postFrameCallback(vsyncFrameCallback)
            }
            rebuildControlStrip()
        })

        val stage116CompatToolboxTag = "🧰 Toolbox ▾"
        val toolboxBtn = flexChip("⚙ Options ▾", true, SenviaUiChrome.ACCENT_GOLD) {
        }.apply { tag = stage116CompatToolboxTag }
        toolboxBtn.setOnClickListener { anchor ->
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = anchor,
                title = "FLIGHT SIM // OPTIONS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Combat & Jet",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "✈ Airframe: ${df.playerAirframe.title}" }, { true }) {
                                df.cycleAirframe(engine); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎯 Mission: ${df.activeOperation.shortLabel}" }) {
                                df.startMissionOperation(df.activeOperation.nextOperation(), engine); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "♟ Strategy: ${df.activeStrategy.shortLabel}" }) {
                                df.cycleStrategy(); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "◎ Cycle Target Lock" }) {
                                df.cycleTargetSelection(engine); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🚀 Fire Fox-2 (${df.missilesRemaining})" }, { df.missilesRemaining > 0 }, 0xFFF97316.toInt()) {
                                df.firePlayerHeatSeekingMissile(engine); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "✦ Deploy Flares (${df.flaresRemaining})" }, { df.flaresRemaining > 0 }, 0xFFFACC15.toInt()) {
                                df.deployPlayerIrFlares(engine); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ if (engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET) "✈ Re-Board Jet" else "🪂 Eject / Parachute" }, { engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET }, 0xFFEF4444.toInt()) {
                                engine.ejectSystem.triggerEjectOrReboard(engine); flightView.invalidate()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Flight & Sky",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "📷 Camera: ${engine.cameraMode.label}" }) {
                                engine.cameraMode = engine.cameraMode.nextMode(); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🧭 Autopilot: ${engine.autopilotMode.label}" }, { engine.autopilotMode != FlightAutopilotMode.FREE_STICK }) {
                                engine.autopilotMode = engine.autopilotMode.nextMode(); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚖ Level Trim" }) {
                                engine.stabilizeWingsLevelAndTrim(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌤 Scenario: Climb Thru Clouds" }) {
                                engine.resetFlightScenario("CLIMB_THROUGH_CLOUDS"); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "☀ Scenario: Above Clouds Day" }) {
                                engine.resetFlightScenario("ABOVE_CLOUDS_DAY"); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "★ Scenario: Night Stars" }) {
                                engine.resetFlightScenario("NIGHT_STARS_ABOVE_CLOUDS"); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌅 Scenario: Golden Dusk" }) {
                                engine.resetFlightScenario("GOLDEN_DUSK_SKIM"); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌦 ${engine.weatherPreset.label}" }, { engine.weatherPreset != SenviaFlightSimulatorEngine.FlightWeatherPreset.CLEAR_SKIES }, 0xFF38BDF8.toInt()) {
                                engine.cycleWeatherPreset(); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({
                                "🔥 Wing De-Ice: ${if (engine.wingDeIceEnabled) "ON" else "OFF"} (Ice ${(engine.wingIceAccum01 * 100f).roundToInt()}%)"
                            }, { engine.wingDeIceEnabled }, 0xFF7DD3FC.toInt()) {
                                engine.toggleWingDeIce(); rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({
                                if (SenviaNoaaBiomeAndWorldManager.noaaTimelinePlaybackActive) {
                                    "⏪▶ NOAA Forecast: PLAYING (${SenviaNoaaBiomeAndWorldManager.currentSynopticSnapshot().label})"
                                } else {
                                    "⏪▶ NOAA History→Forecast: OFF"
                                }
                            }, { SenviaNoaaBiomeAndWorldManager.noaaTimelinePlaybackActive }, SenviaUiChrome.ACCENT_GOLD) {
                                SenviaNoaaBiomeAndWorldManager.toggleNoaaTimelinePlayback()
                                engine.weatherPreset = SenviaFlightSimulatorEngine.FlightWeatherPreset.NOAA_SYNC
                                rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🕒 Sky +2h • Moon: ${GroveCelestialNightSkyAndLunarPhases.activePreset.shortChip}" }) {
                                engine.advanceTimeOfDayHours(2.0f)
                                GroveCelestialNightSkyAndLunarPhases.cycleMoonPhasePreset()
                                flightView.invalidate()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Aero & Net",
                        accentArgb = 0xFF38F8FF.toInt(),
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌊 Fluid Solver: ${if (engine.showFluidStreamlines) "ON" else "OFF"}" }, { engine.showFluidStreamlines }) {
                                engine.showFluidStreamlines = !engine.showFluidStreamlines; rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "△ π-Mesh Wire: ${if (engine.showPiTessellationWire) "ON" else "OFF"}" }, { engine.showPiTessellationWire }) {
                                engine.showPiTessellationWire = !engine.showPiTessellationWire; rebuildControlStrip(); flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "✦ Constellations: ${if (engine.showConstellations) "ON" else "OFF"}" }, { engine.showConstellations }) {
                                engine.showConstellations = !engine.showConstellations; flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🕒 24h Cycle: ${if (engine.diurnalAutoCycle) "ON" else "Hold"}" }, { engine.diurnalAutoCycle }) {
                                engine.diurnalAutoCycle = !engine.diurnalAutoCycle; flightView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌐 Multiplayer (${SenviaMultiplayerNetEngine.shortChipLabel("FLIGHT")})" }, { false }, closeOnSelect = true) {
                                SenviaMultiplayerNetEngine.showMultiplayerConnectionDialog(context, "FLIGHT") {
                                    rebuildControlStrip(); flightView.invalidate()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚙ Quick Settings / FPS / LOD..." }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                SenviaSimulatorsStudioOverlay.showQuickSettingsDialog(context) {
                                    engine.showAirfoilStreamlines = SenviaSimulatorConfig.flightStreamlinesCached
                                    if (!engine.showAirfoilStreamlines) engine.showFluidStreamlines = false
                                    syncFlightRenderBackend(); rebuildControlStrip(); flightView.invalidate()
                                }
                            },
                        ),
                    ),
                ),
            )
        }
        val r2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2 * d).roundToInt(), 0, (2 * d).roundToInt(), (3 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val r1Children = ArrayList<View>()
        for (i in 0 until r1.childCount) r1Children.add(r1.getChildAt(i))
        r1.removeAllViews()
        for (i in r1Children.indices) {
            if (i < 4) r1.addView(r1Children[i]) else r2.addView(r1Children[i])
        }
        r2.addView(toolboxBtn)
        controlsHost.addView(r1)
        controlsHost.addView(r2)
    }

    private fun updateReadoutLine(activeLod: SimLodPreset, predMode: SimPredictorMode) {
        val fs = engine.fluidSolver
        val df = engine.dogfightSystem
        val aoaDeg = engine.angleOfAttackRad * (180.0f / PI.toFloat())
        readoutTv.text = String.format(
            Locale.US,
            "%s [%s] • OAT %+.0f°C %s • NS |u|=%.1fm/s T=%+.1f°C P=%.1fkPa ρc=%.2fg/m³ Δρ=%+.3f • CL=%.2f (AoA %+.1f°) • Lock=%s • Fox-2=%d • WPT %d/%d",
            df.playerAirframe.shortCode,
            df.activeStrategy.shortLabel,
            engine.outsideAirTempC,
            if (engine.wingDeIceEnabled) "DE-ICE" else "ICE ${(engine.wingIceAccum01 * 100f).roundToInt()}%",
            fs.localFluidSpeedMps,
            fs.localFluidTempC,
            fs.localFluidPressureKpa,
            fs.localCloudDensityKgM3 * 1000.0f,
            fs.localCloudAtmDensityDiffKgM3,
            fs.airfoilClTotal,
            aoaDeg,
            df.seekerState.hudTag,
            df.missilesRemaining,
            df.waypointsCapturedCount,
            df.activeOperation.waypointCount,
        )
        @Suppress("UNUSED_VARIABLE")
        val keepLod = activeLod.ordinal
    }
}
