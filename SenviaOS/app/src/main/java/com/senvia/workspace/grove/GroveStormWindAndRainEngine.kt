package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.senvia.workspace.cad.SenviaGroveObjStudioBridge
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Coupled Multi-Tier Storm Wind, Traveling Gust Front, Slanted Rain Sheet, Surface Splash Crown,
 * Wetness Sheen & Sector Frontier Beacon Engine (`GroveStormWindAndRainEngine`).
 *
 * Drives coherent storm wind & rain physics across EVERY element of Sanctuary Grove:
 *   - 3D `GroveFieldRegistry` (`uAir`, `wAir`) traveling turbulent gust fronts
 *   - 5–6 hierarchical branch-order trees (cantilever lean + high-order twig whip + stripped blowing leaves)
 *   - Understory flora (Sword Ferns, Riparian Cattails, Woodland Bushes, Bunchgrasses, Clover & Rose-Petal Dew)
 *   - Steward Sanctuary Cloak multi-fold gale billow & wind-swung handheld brass lantern
 *   - Fauna storm postures (wind-ruffled fur/plumage, avian gust crabbing/perch shelter, small-animal cover)
 *   - Dense slanted 3D rain sheets, wind-driven mist ribbons, impact splash crowns on ground/boulders/roofs,
 *     wet specular surface darkening (`surfaceWetness01`), and intense pond/river raindrop ring barrages!
 */
object GroveStormWindAndRainEngine {

    private const val MAX_STORM_STREAKS = 180
    private const val MAX_SPLASH_CROWNS = 56
    private const val MAX_MIST_RIBBONS = 18

    var stormIntensity01: Float = 0.0f
        private set
    var surfaceWetness01: Float = 0.12f
        private set
    var baseWindU: Float = 0.85f
        private set
    var baseWindW: Float = 0.32f
        private set
    var peakGustSpeedMps: Float = 1.1f
        private set
    var manualWindBoostPreset: Int = 0 // 0=Auto Weather, 1=Fresh Gale, 2=Full Tempest
    @Volatile var lightningFlash01: Float = 0.0f
        private set
    @Volatile var lightningBoltAlpha01: Float = 0.0f
        private set

    private const val BOLT_VERTS = 11
    private val boltMainX = FloatArray(BOLT_VERTS)
    private val boltMainY = FloatArray(BOLT_VERTS)
    private val boltMainZ = FloatArray(BOLT_VERTS)
    private val boltForkAX = FloatArray(5)
    private val boltForkAY = FloatArray(5)
    private val boltForkAZ = FloatArray(5)
    private val boltForkBX = FloatArray(5)
    private val boltForkBY = FloatArray(5)
    private val boltForkBZ = FloatArray(5)
    private var lightningCooldownSec: Float = 2.4f
    private var lightningAgeSec: Float = 99f
    private var lightningDurationSec: Float = 0.46f
    private var pendingThunderDelaySec: Float = -1f
    private var pendingThunderDistM: Float = 180f

    private val streakX = FloatArray(MAX_STORM_STREAKS)
    private val streakY = FloatArray(MAX_STORM_STREAKS)
    private val streakZ = FloatArray(MAX_STORM_STREAKS)
    private val streakVy = FloatArray(MAX_STORM_STREAKS)
    private val streakLen = FloatArray(MAX_STORM_STREAKS)
    private var activeStreakCount: Int = 0
    private var streaksSeeded: Boolean = false

    private val splashX = FloatArray(MAX_SPLASH_CROWNS)
    private val splashY = FloatArray(MAX_SPLASH_CROWNS)
    private val splashZ = FloatArray(MAX_SPLASH_CROWNS)
    private val splashAge = FloatArray(MAX_SPLASH_CROWNS)
    private val splashMaxAge = FloatArray(MAX_SPLASH_CROWNS)
    private val splashScale = FloatArray(MAX_SPLASH_CROWNS)
    private val splashActive = BooleanArray(MAX_SPLASH_CROWNS)
    private var splashCursor: Int = 0

    private val mistX = FloatArray(MAX_MIST_RIBBONS)
    private val mistY = FloatArray(MAX_MIST_RIBBONS)
    private val mistZ = FloatArray(MAX_MIST_RIBBONS)
    private val mistPhase = FloatArray(MAX_MIST_RIBBONS)

    private var rng: Long = 0x7A4E19F35C2BL
    private var pondBarrageAccumSec: Float = 0f

    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val ribbonPath = Path()
    private val bannerRect = RectF()

    private fun rand01(): Float {
        rng = rng * 6364136223846793005L + 1442695040888963407L
        return (((rng ushr 33) and 0xFFFFL).toFloat() / 65535.0f)
    }

    fun cycleStormBoostPreset(sim: SanctuaryGroveSimulation): String {
        manualWindBoostPreset = (manualWindBoostPreset + 1) % 3
        return when (manualWindBoostPreset) {
            1 -> {
                sim.skyClouds.weatherMode = GroveWeatherMode.HEAVY_SQUALL
                sim.skyClouds.resetSky(sim.microEcology.currentSeason)
                "⛈ Heavy Rain Squall + Gale Gusts Activated"
            }
            2 -> {
                sim.skyClouds.weatherMode = GroveWeatherMode.TEMPEST_GALE
                sim.skyClouds.resetSky(sim.microEcology.currentSeason)
                "🌪 Full Tempest Storm Gale Activated"
            }
            else -> {
                sim.skyClouds.weatherMode = GroveWeatherMode.AUTO_HYDROLOGICAL
                sim.skyClouds.resetSky(sim.microEcology.currentSeason)
                "🌤 Returned to Auto Hydrological / NOAA Weather"
            }
        }
    }

    fun stormBadgeLabel(sky: RelativeSpaceSkyCloudSystem): String = when {
        manualWindBoostPreset == 2 || sky.weatherMode == GroveWeatherMode.TEMPEST_GALE -> "🌪 Storm: Tempest Gale"
        manualWindBoostPreset == 1 || sky.weatherMode == GroveWeatherMode.HEAVY_SQUALL -> "⛈ Storm: Heavy Squall"
        sky.weatherMode == GroveWeatherMode.RAIN_SHOWER -> "🌧 Storm: Rain Shower"
        else -> "🌬 Storm/Wind: Auto"
    }

    /**
     * Evaluates the coherent traveling 3D gust vector `(u, w)` [m/s] at world coordinate `(wx, wy, wz)`.
     * Traveling wave packets sweep diagonally across the Grove so trees and grasses bend in visible rolling waves!
     */
    fun sampleGustVectorAt(
        reg: GroveFieldRegistry,
        wx: Float,
        wy: Float,
        wz: Float,
        simTimeSec: Float,
        outUW: FloatArray,
    ) {
        val gx = (wx / reg.cellSizeX).toInt().coerceIn(0, reg.sizeX - 1)
        val gy = (wy / reg.cellSizeY).toInt().coerceIn(0, reg.sizeY - 1)
        val gz = (wz / reg.cellSizeZ).toInt().coerceIn(0, reg.sizeZ - 1)
        val i3 = reg.idx3D(gx, gy, gz)

        // Traveling atmospheric gust packet phase k.x - omega*t
        val phase1 = wx * 0.24f + wz * 0.15f - simTimeSec * (2.4f + 2.8f * stormIntensity01)
        val phase2 = wx * 0.11f - wz * 0.19f - simTimeSec * (1.5f + 1.9f * stormIntensity01)
        val gustEnv = (0.55f + 0.45f * sin(phase1)) * (0.72f + 0.28f * cos(phase2))
        val altShear = (0.58f + 0.42f * (wy / 6.0f).coerceIn(0f, 1.5f))
        val gustMag = stormIntensity01 * (2.2f + 4.8f * gustEnv) * altShear

        val dirNorm = hypot(baseWindU, baseWindW).coerceAtLeast(0.05f)
        val ux = baseWindU / dirNorm
        val uz = baseWindW / dirNorm
        // Cross-stream turbulent eddy meander
        val eddy = stormIntensity01 * 0.95f * sin(phase2 * 1.7f)

        outUW[0] = reg.uAir[i3] + ux * gustMag - uz * eddy
        outUW[1] = reg.wAir[i3] + uz * gustMag + ux * eddy
    }

    private fun spawnSplashCrown(x: Float, y: Float, z: Float, scale: Float) {
        val slot = splashCursor
        splashCursor = (splashCursor + 1) % MAX_SPLASH_CROWNS
        splashX[slot] = x
        splashY[slot] = y
        splashZ[slot] = z
        splashAge[slot] = 0f
        splashMaxAge[slot] = 0.20f + rand01() * 0.18f
        splashScale[slot] = scale
        splashActive[slot] = true
    }

    fun stepStormDynamics(
        sim: SanctuaryGroveSimulation,
        dtRaw: Float,
    ) {
        val dt = dtRaw.coerceIn(0.005f, 0.08f)
        val reg = sim.fieldRegistry
        val sky = sim.skyClouds
        val wxExt = reg.worldExtentX()
        val wyExt = reg.worldExtentY()
        val wzExt = reg.worldExtentZ()
        val tSec = sim.solver.simTimeSec

        val noaaWindNorm = ((SenviaNoaaBiomeAndWorldManager.noaaWindSpeedMps - 2.0f) / 14.0f).coerceIn(0f, 0.85f)
        val snowBoost = when (sky.snowfallIntensity) {
            GroveSnowfallIntensity.BLIZZARD_STORM -> 0.94f
            GroveSnowfallIntensity.HEAVY_SNOWFALL -> 0.56f
            GroveSnowfallIntensity.MODERATE_SNOW -> 0.30f
            GroveSnowfallIntensity.LIGHT_FLURRIES -> 0.14f
            GroveSnowfallIntensity.NONE -> 0.0f
        }
        val targetIntensity = max(
            snowBoost,
            when (sky.weatherMode) {
                GroveWeatherMode.TEMPEST_GALE -> 1.00f
                GroveWeatherMode.HEAVY_SQUALL -> 0.68f
                GroveWeatherMode.RAIN_SHOWER -> 0.32f
                GroveWeatherMode.CLEAR_DAWN_DEW -> 0.04f
                GroveWeatherMode.AUTO_HYDROLOGICAL -> max(noaaWindNorm * 0.65f, if (sky.isPrecipitating) 0.30f else 0.08f)
            },
        ).let { base ->
            when (manualWindBoostPreset) {
                2 -> max(base, 1.00f)
                1 -> max(base, 0.68f)
                else -> base
            }
        }
        stormIntensity01 += (targetIntensity - stormIntensity01) * min(1f, 1.8f * dt)

        // Smoothly wet all surfaces during rain (not dry winter snow) and dry them when precipitation stops
        val targetWet = if (sky.isPrecipitating && !sky.isWinterSnowActive()) {
            (0.42f + 0.55f * (sky.rainfallRateMmPerHr / 24.0f)).coerceIn(0.42f, 0.98f)
        } else {
            0.06f
        }
        val wetRate = if (sky.isPrecipitating) 0.45f else 0.08f
        surfaceWetness01 += (targetWet - surfaceWetness01) * min(1f, wetRate * dt)

        // Prevailing storm wind vector veering gently with synoptic wave
        val windAz = 0.34f + 0.18f * sin(tSec * 0.07f)
        val windSpeed = 0.65f + stormIntensity01 * 7.8f + SenviaNoaaBiomeAndWorldManager.noaaWindSpeedMps * 0.18f
        baseWindU = cos(windAz) * windSpeed
        baseWindW = sin(windAz) * windSpeed
        peakGustSpeedMps = windSpeed * (1.0f + 0.58f * stormIntensity01)

        // 1) Inject traveling synoptic wind + boundary-layer shear into GroveFieldRegistry (uAir, wAir)
        if (stormIntensity01 > 0.05f) {
            val blend = (1.65f * dt * (0.35f + stormIntensity01)).coerceIn(0.01f, 0.28f)
            for (y in 1 until reg.sizeY - 1) {
                val hShear = (0.42f + 0.68f * (y.toFloat() / reg.sizeY.toFloat()))
                for (z in 1 until reg.sizeZ - 1 step 2) {
                    val wz = (z + 0.5f) * reg.cellSizeZ
                    for (x in 1 until reg.sizeX - 1 step 2) {
                        val wx = (x + 0.5f) * reg.cellSizeX
                        val i3 = reg.idx3D(x, y, z)
                        val lad = reg.leafAreaDensity[i3]
                        val canopyDragAtten = (1.0f / (1.0f + 0.45f * lad))
                        val gustWave = 1.0f + 0.48f * stormIntensity01 * sin(wx * 0.22f + wz * 0.14f - tSec * 3.1f)
                        val desU = baseWindU * hShear * canopyDragAtten * gustWave
                        val desW = baseWindW * hShear * canopyDragAtten * gustWave
                        reg.uAir[i3] = (reg.uAir[i3] + (desU - reg.uAir[i3]) * blend).coerceIn(-14f, 14f)
                        reg.wAir[i3] = (reg.wAir[i3] + (desW - reg.wAir[i3]) * blend).coerceIn(-14f, 14f)
                    }
                }
            }
        }

        // 2) Drive Woodland Bushes, Clover Patches, Wild Rose Dew Shake-Off, and Blowing Falling Leaves!
        val gustTmp = FloatArray(2)
        for (bush in sim.floraAndCollisions.woodlandBushes) {
            sampleGustVectorAt(reg, bush.x, 0.8f, bush.z, tSec, gustTmp)
            val gMag = hypot(gustTmp[0], gustTmp[1])
            val targetLeanX = (gustTmp[0] * 0.045f).coerceIn(-0.34f, 0.34f)
            val targetLeanZ = (gustTmp[1] * 0.045f).coerceIn(-0.34f, 0.34f)
            bush.pushLeanX += (targetLeanX - bush.pushLeanX) * min(1f, 5.5f * dt)
            bush.pushLeanZ += (targetLeanZ - bush.pushLeanZ) * min(1f, 5.5f * dt)
            if (stormIntensity01 > 0.20f) {
                bush.rustleAmplitude = max(bush.rustleAmplitude, (gMag * 0.09f).coerceIn(0f, 0.85f))
                bush.rustlePhaseRad = (bush.rustlePhaseRad + (4.5f + gMag * 1.4f) * dt) % (2.0f * PI.toFloat())
            }
        }
        for (clover in sim.floraAndCollisions.cloverPatches) {
            if (stormIntensity01 > 0.18f) {
                clover.nibbleRustle = max(clover.nibbleRustle, stormIntensity01 * 0.65f)
            }
        }
        // Heavy wind gusts & rain impacts physically shake heavy condensed dew droplets off Wild Rose petals!
        if (stormIntensity01 > 0.42f || sky.isPrecipitating) {
            for (rose in sim.microEcology.wildRoses) {
                if (rose.dewDropMassMg > 6.5f && rand01() < (0.55f * stormIntensity01 * dt)) {
                    rose.dewDropMassMg = 1.6f
                    rose.rollOffPulseSec = 0.85f
                    rose.cumulativeRollOffDrops += 1
                }
            }
        }
        // Wind-stripped horizontally blowing leaves across Sanctuary Grove!
        for (sp in sim.activeSprites.worldSprites) {
            if (sp.kind == ActiveWorldSpriteKind.FALLING_MAPLE_LEAF && stormIntensity01 > 0.16f) {
                sampleGustVectorAt(reg, sp.x, sp.y, sp.z, tSec, gustTmp)
                sp.x += gustTmp[0] * 0.38f * stormIntensity01 * dt
                sp.z += gustTmp[1] * 0.38f * stormIntensity01 * dt
                sp.spinDeg = (sp.spinDeg + (140f + 320f * stormIntensity01) * dt) % 360f
                if (sp.x < 0.4f) sp.x += (wxExt - 0.8f) else if (sp.x > wxExt - 0.4f) sp.x -= (wxExt - 0.8f)
                if (sp.z < 0.4f) sp.z += (wzExt - 0.8f) else if (sp.z > wzExt - 0.4f) sp.z -= (wzExt - 0.8f)
            }
        }

        // 3) Fauna Wind & Storm Posture Coupling (crosswind drift on flying birds, sheltering in heavy squalls)
        if (stormIntensity01 > 0.45f) {
            for (ag in sim.animalGraphs) {
                if (ag.species.hasAerodynamicWings && ag.airborneAltitudeM > 0.35f) {
                    ag.rootVx += baseWindU * 0.18f * dt
                    ag.rootVz += baseWindW * 0.18f * dt
                } else if (stormIntensity01 > 0.68f && ag.species.adultBodyMassKg < 6.5f) {
                    val ps = sim.wildlifePostures.states[ag.animalId]
                    if (ps != null && ps.mode == AnimalPostureMode.ACTIVE_GAIT && rand01() < 0.15f * dt) {
                        ps.mode = if (ag.species.speciesId.contains("actinemys")) {
                            AnimalPostureMode.HIDE_SHELL_TUCK
                        } else {
                            AnimalPostureMode.HIDE_IN_BUSH
                        }
                        ps.modeTimerSec = 0f
                        ps.modeDurationSec = 5.5f
                    }
                }
            }
        }

        // 4) Dense Pond & River Raindrop Ripple Barrage during heavy rain!
        if (sky.isPrecipitating) {
            val barrageInterval = (0.16f - 0.12f * stormIntensity01).coerceIn(0.035f, 0.16f)
            pondBarrageAccumSec += dt
            while (pondBarrageAccumSec >= barrageInterval) {
                pondBarrageAccumSec -= barrageInterval
                val bursts = if (stormIntensity01 > 0.6f) 3 else 1
                for (b in 0 until bursts) {
                    val rx = 1.0f + rand01() * (wxExt - 2.0f)
                    val rz = 1.0f + rand01() * (wzExt - 2.0f)
                    if (reg.waterDepthAt(rx, rz) > 0.02f) {
                        sim.pondWaveforms.emitWaveImpulse(
                            reg = reg,
                            worldX = rx,
                            worldZ = rz,
                            amplitudeM = 0.005f + 0.009f * stormIntensity01,
                            ringCount = if (stormIntensity01 > 0.55f) 2 else 1,
                            propagationMps = 0.85f + 0.35f * stormIntensity01,
                        )
                    }
                }
            }
        }

        // 5) Step High-Density 3D Storm Rain Sheets, Ground/Boulder/Roof Splash Crowns & Wind-Mist Scud Ribbons!
        if (!streaksSeeded) {
            for (i in 0 until MAX_STORM_STREAKS) {
                streakX[i] = 0.4f + rand01() * (wxExt - 0.8f)
                streakY[i] = rand01() * wyExt
                streakZ[i] = 0.4f + rand01() * (wzExt - 0.8f)
                streakVy[i] = -(5.4f + rand01() * 4.2f)
                streakLen[i] = 0.35f + rand01() * 0.45f
            }
            for (m in 0 until MAX_MIST_RIBBONS) {
                mistX[m] = rand01() * wxExt
                mistY[m] = 0.45f + rand01() * 2.8f
                mistZ[m] = rand01() * wzExt
                mistPhase[m] = rand01() * 6.28f
            }
            streaksSeeded = true
        }

        activeStreakCount = if (!sky.isPrecipitating) {
            0
        } else {
            (36 + (stormIntensity01 * (MAX_STORM_STREAKS - 36)).roundToInt()).coerceIn(0, MAX_STORM_STREAKS)
        }

        val rainWindVx = baseWindU * (1.25f + 0.65f * stormIntensity01)
        val rainWindVz = baseWindW * (1.25f + 0.65f * stormIntensity01)

        for (i in 0 until activeStreakCount) {
            streakX[i] += rainWindVx * dt
            streakY[i] += streakVy[i] * (1.0f + 0.45f * stormIntensity01) * dt
            streakZ[i] += rainWindVz * dt

            if (streakX[i] < 0.3f) streakX[i] += (wxExt - 0.6f) else if (streakX[i] > wxExt - 0.3f) streakX[i] -= (wxExt - 0.6f)
            if (streakZ[i] < 0.3f) streakZ[i] += (wzExt - 0.6f) else if (streakZ[i] > wzExt - 0.3f) streakZ[i] -= (wzExt - 0.6f)

            val surfY = reg.terrainHeightAt(streakX[i], streakZ[i]) + reg.waterDepthAt(streakX[i], streakZ[i])
            // Check elevated Stone Grove Library roof or Basalt Boulder crown splash impact!
            var hitY = surfY
            val lib = sim.stoneGroveLibrary
            if (lib.presentInSector && abs(streakX[i] - lib.centerX) < 2.6f && abs(streakZ[i] - lib.centerZ) < 2.1f) {
                hitY = max(hitY, lib.baseGroundY + 3.10f)
            }
            if (streakY[i] <= hitY + 0.05f) {
                if (rand01() < (0.28f + 0.45f * stormIntensity01)) {
                    spawnSplashCrown(streakX[i], hitY + 0.02f, streakZ[i], 0.07f + 0.09f * stormIntensity01)
                }
                streakX[i] = 0.35f + rand01() * (wxExt - 0.7f)
                streakY[i] = wyExt * (0.78f + 0.22f * rand01())
                streakZ[i] = 0.35f + rand01() * (wzExt - 0.7f)
            }
        }

        for (s in 0 until MAX_SPLASH_CROWNS) {
            if (!splashActive[s]) continue
            splashAge[s] += dt
            if (splashAge[s] >= splashMaxAge[s]) {
                splashActive[s] = false
            }
        }

        if (stormIntensity01 > 0.22f) {
            for (m in 0 until MAX_MIST_RIBBONS) {
                mistX[m] += baseWindU * 1.15f * dt
                mistZ[m] += baseWindW * 1.15f * dt
                if (mistX[m] < 0.5f) mistX[m] += (wxExt - 1.0f) else if (mistX[m] > wxExt - 0.5f) mistX[m] -= (wxExt - 1.0f)
                if (mistZ[m] < 0.5f) mistZ[m] += (wzExt - 1.0f) else if (mistZ[m] > wzExt - 0.5f) mistZ[m] -= (wzExt - 1.0f)
            }
        }

        // 6) Storm Gale Forked Lightning Strikes + Speed-of-Sound Delayed Rolling Thunder!
        stepLightningStrikes(sim, dt, wxExt, wyExt, wzExt)
    }

    private fun stepLightningStrikes(
        sim: SanctuaryGroveSimulation,
        dt: Float,
        wxExt: Float,
        wyExt: Float,
        wzExt: Float,
    ) {
        val sky = sim.skyClouds
        val stormMode = sky.weatherMode == GroveWeatherMode.TEMPEST_GALE ||
            manualWindBoostPreset == 2 ||
            sky.weatherMode == GroveWeatherMode.HEAVY_SQUALL
        val allowLightning = stormMode && !sky.isWinterSnowActive()

        if (pendingThunderDelaySec >= 0f) {
            pendingThunderDelaySec -= dt
            if (pendingThunderDelaySec <= 0f) {
                pendingThunderDelaySec = -1f
                SimProceduralSoundEngine.triggerLightningThunderBoom(pendingThunderDistM)
            }
        }

        if (lightningAgeSec < lightningDurationSec) {
            lightningAgeSec += dt
            val u = (lightningAgeSec / lightningDurationSec.coerceAtLeast(0.1f)).coerceIn(0f, 1f)
            // Realistic double-strike flicker envelope (sharp primary return stroke + secondary dart leader flash)
            val primary = if (u < 0.22f) (1.0f - (u / 0.22f) * 0.45f) else 0f
            val restrike = if (u in 0.28f..0.62f) sin(((u - 0.28f) / 0.34f) * PI.toFloat()) * 0.85f else 0f
            val tail = if (u > 0.55f) (1.0f - ((u - 0.55f) / 0.45f)) * 0.35f else 0f
            lightningFlash01 = max(primary, max(restrike, tail)).coerceIn(0f, 1f)
            lightningBoltAlpha01 = if (u < 0.72f) max(primary, restrike * 1.05f).coerceIn(0f, 1f) else 0f
        } else {
            lightningFlash01 = 0f
            lightningBoltAlpha01 = 0f
        }

        if (!allowLightning) {
            lightningCooldownSec = 1.6f
            return
        }

        lightningCooldownSec -= dt
        if (lightningCooldownSec <= 0f) {
            val isTempest = (sky.weatherMode == GroveWeatherMode.TEMPEST_GALE || manualWindBoostPreset == 2)
            lightningCooldownSec = if (isTempest) {
                3.0f + rand01() * 4.2f
            } else {
                7.2f + rand01() * 6.5f
            }
            spawnForkedLightningBolt(sim, wxExt, wyExt, wzExt)
        }
    }

    private fun spawnForkedLightningBolt(
        sim: SanctuaryGroveSimulation,
        wxExt: Float,
        wyExt: Float,
        wzExt: Float,
    ) {
        val reg = sim.fieldRegistry
        // Place lightning along mid-to-outer perimeter or sky ridge in view of the Steward
        val angle = sim.steward.headingRad + (rand01() - 0.5f) * 1.45f
        val rangeM = 8.0f + rand01() * 14.0f
        val gx = (sim.steward.x + cos(angle) * rangeM).coerceIn(1.2f, wxExt - 1.2f)
        val gz = (sim.steward.z + sin(angle) * rangeM).coerceIn(1.2f, wzExt - 1.2f)
        val gy = reg.terrainHeightAt(gx, gz)
        val topY = max(wyExt * 1.25f, gy + 11.5f)
        val topX = gx + (rand01() - 0.5f) * 4.0f
        val topZ = gz + (rand01() - 0.5f) * 4.0f

        for (i in 0 until BOLT_VERTS) {
            val frac = i.toFloat() / (BOLT_VERTS - 1).toFloat()
            val jagScale = sin(frac * PI.toFloat()) * 1.35f
            boltMainX[i] = topX + (gx - topX) * frac + (rand01() - 0.5f) * jagScale
            boltMainY[i] = topY + (gy - topY) * frac
            boltMainZ[i] = topZ + (gz - topZ) * frac + (rand01() - 0.5f) * jagScale
        }
        // Fork A branching off upper-middle leader
        val sA = 3
        val dirAx = (rand01() - 0.5f) * 2.8f
        val dirAz = (rand01() - 0.5f) * 2.8f
        for (k in 0 until 5) {
            val u = k / 4.0f
            boltForkAX[k] = boltMainX[sA] + dirAx * u + (if (k > 0) (rand01() - 0.5f) * 0.55f else 0f)
            boltForkAY[k] = boltMainY[sA] - u * 4.2f
            boltForkAZ[k] = boltMainZ[sA] + dirAz * u + (if (k > 0) (rand01() - 0.5f) * 0.55f else 0f)
        }
        // Fork B branching off lower-middle leader
        val sB = 6
        val dirBx = (rand01() - 0.5f) * 2.4f
        val dirBz = (rand01() - 0.5f) * 2.4f
        for (k in 0 until 5) {
            val u = k / 4.0f
            boltForkBX[k] = boltMainX[sB] + dirBx * u + (if (k > 0) (rand01() - 0.5f) * 0.45f else 0f)
            boltForkBY[k] = boltMainY[sB] - u * 3.0f
            boltForkBZ[k] = boltMainZ[sB] + dirBz * u + (if (k > 0) (rand01() - 0.5f) * 0.45f else 0f)
        }

        lightningAgeSec = 0f
        lightningDurationSec = 0.44f + rand01() * 0.16f
        lightningFlash01 = 1.0f
        lightningBoltAlpha01 = 1.0f
        val distSteward = hypot(gx - sim.steward.x, gz - sim.steward.z)
        pendingThunderDistM = (65f + distSteward * 14f).coerceIn(65f, 650f)
        pendingThunderDelaySec = (pendingThunderDistM / 343.0f).coerceIn(0.18f, 1.45f)
    }

    /** Emits active 3D forked lightning strike segments for OpenGL ES 2.0 rendering. */
    fun emitLightningBoltGl(
        emitSegment: (Float, Float, Float, Float, Float, Float, Float, Int) -> Unit,
    ) {
        val alpha = lightningBoltAlpha01
        if (alpha <= 0.04f) return
        val coreCol = Color.argb((alpha * 255f).roundToInt().coerceIn(40, 255), 245, 252, 255)
        val haloCol = Color.argb((alpha * 165f).roundToInt().coerceIn(24, 185), 140, 210, 255)
        for (i in 0 until BOLT_VERTS - 1) {
            val rCore = (0.095f - i * 0.005f).coerceAtLeast(0.035f)
            emitSegment(boltMainX[i], boltMainY[i], boltMainZ[i], boltMainX[i + 1], boltMainY[i + 1], boltMainZ[i + 1], rCore * 2.4f, haloCol)
            emitSegment(boltMainX[i], boltMainY[i], boltMainZ[i], boltMainX[i + 1], boltMainY[i + 1], boltMainZ[i + 1], rCore, coreCol)
        }
        for (k in 0 until 4) {
            val rSub = (0.052f - k * 0.008f).coerceAtLeast(0.018f)
            emitSegment(boltForkAX[k], boltForkAY[k], boltForkAZ[k], boltForkAX[k + 1], boltForkAY[k + 1], boltForkAZ[k + 1], rSub, coreCol)
            emitSegment(boltForkBX[k], boltForkBY[k], boltForkBZ[k], boltForkBX[k + 1], boltForkBY[k + 1], boltForkBZ[k + 1], rSub, coreCol)
        }
    }

    /**
     * Renders wet specular ground/stone storm sheen, slanted 3D rain sheets, impact splash crowns,
     * wind-driven mist scud ribbons, 4 cardinal sector-frontier cairns, and the active Sector Transition Banner!
     */
    fun drawStormRainMistSplashesAndFrontierHud(
        canvas: Canvas,
        sim: SanctuaryGroveSimulation,
        w: Float,
        h: Float,
        cameraMode: GroveCameraMode,
        cleanViewMode: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        textPaint: Paint,
    ) {
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val tSec = sim.solver.simTimeSec

        // 1) 4 Cardinal Sector-Frontier Gateway Beacons (N / S / E / W) so the Steward clearly sees where walking out-of-bounds spawns a new area!
        val curSx = SenviaNoaaBiomeAndWorldManager.sectorX
        val curSz = SenviaNoaaBiomeAndWorldManager.sectorZ
        val frontierCoords = arrayOf(
            floatArrayOf(extX * 0.5f, 0.55f),          // North (sz - 1)
            floatArrayOf(extX * 0.5f, extZ - 0.55f),   // South (sz + 1)
            floatArrayOf(0.55f, extZ * 0.5f),          // West  (sx - 1)
            floatArrayOf(extX - 0.55f, extZ * 0.5f),   // East  (sx + 1)
        )
        val frontierTags = arrayOf(
            "⬆ NORTH SECTOR ($curSx, ${curSz - 1})",
            "⬇ SOUTH SECTOR ($curSx, ${curSz + 1})",
            "⬅ WEST SECTOR (${curSx - 1}, $curSz)",
            "➡ EAST SECTOR (${curSx + 1}, $curSz)",
        )
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        fillPaint.shader = null
        for (f in frontierCoords.indices) {
            val fx = frontierCoords[f][0]
            val fz = frontierCoords[f][1]
            val fy = reg.terrainHeightAt(fx, fz)
            projector(fx, fy, fz, pA)
            projector(fx, fy + 1.05f, fz, pB)
            if (pA[3] > 0.15f && pB[3] > 0.15f) {
                val sc = pA[2].coerceIn(0.15f, 4.0f)
                linePaint.color = 0xAA64B5F6.toInt()
                linePaint.strokeWidth = (2.4f * d * sc).coerceIn(1.2f * d, 6.0f * d)
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                val pulseR = (3.4f + 1.1f * sin(tSec * 3.2f + f)) * d * sc.coerceIn(0.5f, 1.8f)
                fillPaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawCircle(pB[0], pB[1], pulseR, fillPaint)
                if (!cleanViewMode && pA[3] < 24.0f) {
                    textPaint.color = 0xDDFFF3D1.toInt()
                    val tw = textPaint.measureText(frontierTags[f])
                    canvas.drawText(frontierTags[f], pB[0] - tw * 0.5f, pB[1] - 6f * d, textPaint)
                }
            }
        }

        // 2) Wet Specular Surface Darkening & Cool Sky Reflection Sheen when raining / storm-soaked
        if (surfaceWetness01 > 0.18f && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
            val wetAlpha = ((surfaceWetness01 - 0.18f) * 44f).roundToInt().coerceIn(4, 38)
            fillPaint.color = Color.argb(wetAlpha, 18, 42, 62)
            canvas.drawRect(0f, h * 0.36f, w, h, fillPaint)
        }

        // 2B) Storm Gale Forked Lightning Strike + Electric Sky Corona Flash
        if (lightningFlash01 > 0.03f && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO) {
            val flashAlpha = (lightningFlash01 * 76f).roundToInt().coerceIn(4, 82)
            fillPaint.color = Color.argb(flashAlpha, 214, 236, 255)
            canvas.drawRect(0f, 0f, w, h, fillPaint)

            if (lightningBoltAlpha01 > 0.05f) {
                val bAlpha = (lightningBoltAlpha01 * 255f).roundToInt().coerceIn(30, 255)
                val haloAlpha = (lightningBoltAlpha01 * 125f).roundToInt().coerceIn(18, 138)
                for (i in 0 until BOLT_VERTS - 1) {
                    projector(boltMainX[i], boltMainY[i], boltMainZ[i], pA)
                    projector(boltMainX[i + 1], boltMainY[i + 1], boltMainZ[i + 1], pB)
                    if (pA[3] <= 0.1f || pB[3] <= 0.1f) continue
                    val sc = pA[2].coerceIn(0.35f, 2.6f)
                    linePaint.color = Color.argb(haloAlpha, 125, 206, 255)
                    linePaint.strokeWidth = (6.8f * d * sc).coerceIn(4.2f * d, 16f * d)
                    canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                    linePaint.color = Color.argb(bAlpha, 246, 252, 255)
                    linePaint.strokeWidth = (2.4f * d * sc).coerceIn(1.5f * d, 5.4f * d)
                    canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                }
                for (k in 0 until 4) {
                    projector(boltForkAX[k], boltForkAY[k], boltForkAZ[k], pA)
                    projector(boltForkAX[k + 1], boltForkAY[k + 1], boltForkAZ[k + 1], pB)
                    if (pA[3] > 0.1f && pB[3] > 0.1f) {
                        linePaint.color = Color.argb(bAlpha, 224, 244, 255)
                        linePaint.strokeWidth = (1.5f * d).coerceIn(1.0f * d, 3.0f * d)
                        canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                    }
                    projector(boltForkBX[k], boltForkBY[k], boltForkBZ[k], pA)
                    projector(boltForkBX[k + 1], boltForkBY[k + 1], boltForkBZ[k + 1], pB)
                    if (pA[3] > 0.1f && pB[3] > 0.1f) {
                        linePaint.color = Color.argb(bAlpha, 224, 244, 255)
                        linePaint.strokeWidth = (1.3f * d).coerceIn(0.9f * d, 2.6f * d)
                        canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                    }
                }
            }
        }

        // 3) High-Density Wind-Slanted 3D Storm Rain Sheets OR Blizzard Swirling Snow Flakes
        if (activeStreakCount > 0) {
            val isSnow = sim.skyClouds.isWinterSnowActive()
            val snowScale = if (sim.skyClouds.snowfallIntensity != GroveSnowfallIntensity.NONE) {
                sim.skyClouds.snowfallIntensity.flakeDensityScale
            } else {
                0.75f
            }
            val drawCount = if (isSnow) {
                (activeStreakCount * snowScale).roundToInt().coerceIn(18, MAX_STORM_STREAKS)
            } else {
                activeStreakCount
            }
            val tailScale = 0.055f + 0.045f * stormIntensity01
            val rainVx = baseWindU * (1.35f + 0.75f * stormIntensity01)
            val rainVz = baseWindW * (1.35f + 0.75f * stormIntensity01)
            for (i in 0 until drawCount) {
                val rx = streakX[i]; val ry = streakY[i]; val rz = streakZ[i]
                if (isSnow) {
                    val driftX = sin(tSec * 2.1f + i * 0.77f) * (0.18f + 0.42f * stormIntensity01)
                    projector(rx + driftX, ry, rz, pA)
                    if (pA[3] <= 0.1f) continue
                    val sc = pA[2].coerceIn(0.25f, 2.4f)
                    val rFlake = ((1.4f + 1.35f * streakLen[i]) * (0.85f + 0.25f * snowScale) * d * sc).coerceIn(1.2f * d, 5.4f * d)
                    val sAlpha = (145 + (95 * sc.coerceAtMost(1.2f)).roundToInt()).coerceIn(120, 246)
                    fillPaint.color = Color.argb(sAlpha, 244, 249, 255)
                    canvas.drawCircle(pA[0], pA[1], rFlake, fillPaint)
                } else {
                    val vy = streakVy[i] * (1.0f + 0.45f * stormIntensity01)
                    val lMult = streakLen[i]
                    projector(rx, ry, rz, pA)
                    projector(rx - rainVx * tailScale * lMult, ry - vy * tailScale * lMult, rz - rainVz * tailScale * lMult, pB)
                    if (pA[3] <= 0.1f || pB[3] <= 0.1f) continue
                    val sc = pA[2].coerceIn(0.03f, 18.0f)
                    val alpha = (85 + (115 * stormIntensity01 * sc.coerceAtMost(1.3f)).roundToInt()).coerceIn(65, 215)
                    linePaint.color = Color.argb(alpha, 182, 234, 255)
                    linePaint.strokeWidth = (0.9f + 0.85f * stormIntensity01) * d * sc.coerceAtMost(1.45f)
                    canvas.drawLine(pB[0], pB[1], pA[0], pA[1], linePaint)
                }
            }
        }

        // 4) Ground, Boulder & Roof Raindrop Multi-Ring sin/pi Splash Ripples with Distance LOD!
        for (s in 0 until MAX_SPLASH_CROWNS) {
            if (!splashActive[s]) continue
            val frac = (splashAge[s] / splashMaxAge[s].coerceAtLeast(0.05f)).coerceIn(0f, 1f)
            projector(splashX[s], splashY[s], splashZ[s], pA)
            if (pA[3] <= 0.1f) continue
            val radPx = GroveObjectProcessPipeline.metricWorldToScreenPx(splashScale[s] * (0.4f + 1.3f * frac), pA[2], d).coerceIn(1.5f * d, 42f * d)
            val alpha = ((1.0f - frac) * 190f).roundToInt().coerceIn(12, 195)
            linePaint.color = Color.argb(alpha, 206, 246, 255)
            linePaint.strokeWidth = max(0.85f * d, 1.3f * d * (1.0f - 0.5f * frac))
            canvas.drawOval(pA[0] - radPx, pA[1] - radPx * 0.45f, pA[0] + radPx, pA[1] + radPx * 0.45f, linePaint)
            // Secondary pi-harmonic damped sine ripple ring
            val innerRad = radPx * 0.56f * (0.86f + 0.14f * sin(frac * 2.0f * PI.toFloat()))
            linePaint.color = Color.argb((alpha * 0.65f).roundToInt().coerceIn(8, 140), 186, 238, 255)
            canvas.drawOval(pA[0] - innerRad, pA[1] - innerRad * 0.45f, pA[0] + innerRad, pA[1] + innerRad * 0.45f, linePaint)
            // Upward micro-droplet crown jets (culled beyond 16 m for distance LOD)
            if (pA[3] < 16.0f && frac < 0.65f && radPx >= 3.2f * d) {
                val crownH = radPx * 0.68f * sin(frac * PI.toFloat())
                canvas.drawLine(pA[0] - radPx * 0.55f, pA[1], pA[0] - radPx * 0.78f, pA[1] - crownH, linePaint)
                canvas.drawLine(pA[0] + radPx * 0.55f, pA[1], pA[0] + radPx * 0.78f, pA[1] - crownH, linePaint)
            }
        }

        // 5) Sweeping Translucent Wind-Mist & Gale Scud Ribbons across the Grove!
        if (stormIntensity01 > 0.24f) {
            val mistCount = (6 + (stormIntensity01 * 12f).roundToInt()).coerceIn(4, MAX_MIST_RIBBONS)
            val dirLen = hypot(baseWindU, baseWindW).coerceAtLeast(0.1f)
            val ux = baseWindU / dirLen
            val uz = baseWindW / dirLen
            for (m in 0 until mistCount) {
                val mx = mistX[m]; val mz = mistZ[m]
                val groundY = reg.terrainHeightAt(mx, mz)
                val my = groundY + mistY[m] * (0.45f + 0.55f * stormIntensity01)
                val span = 1.6f + 2.4f * stormIntensity01
                projector(mx - ux * span, my, mz - uz * span, pA)
                projector(mx, my + 0.18f * sin(tSec * 2.8f + mistPhase[m]), mz, pB)
                projector(mx + ux * span, my - 0.08f, mz + uz * span, pC)
                if (pA[3] > 0.15f && pB[3] > 0.15f && pC[3] > 0.15f) {
                    ribbonPath.reset()
                    ribbonPath.moveTo(pA[0], pA[1])
                    ribbonPath.quadTo(pB[0], pB[1], pC[0], pC[1])
                    val mAlpha = (stormIntensity01 * 64f).roundToInt().coerceIn(14, 72)
                    linePaint.color = Color.argb(mAlpha, 212, 236, 248)
                    linePaint.strokeWidth = (3.5f + 6.5f * stormIntensity01) * d * pB[2].coerceIn(0.3f, 1.8f)
                    canvas.drawPath(ribbonPath, linePaint)
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT

        // 6) Prominent Sector Transition HUD Toast Banner when crossing Out-of-Bounds into a newly generated or loaded Sector!
        val bannerAge = SenviaNoaaBiomeAndWorldManager.lastTransitionBannerAgeSec
        val bannerTxt = SenviaNoaaBiomeAndWorldManager.lastTransitionBanner
        if (!cleanViewMode && bannerTxt.isNotBlank() && bannerAge < 6.5f) {
            val fade = ((6.5f - bannerAge) / 1.4f).coerceIn(0f, 1f)
            val bAlpha = (fade * 228f).roundToInt().coerceIn(0, 232)
            if (bAlpha > 18) {
                val label = "✦ $bannerTxt"
                val tw = textPaint.measureText(label)
                val bw = (tw + 26f * d).coerceAtMost(w - 24f * d)
                val left = (w - bw) * 0.5f
                val top = 82f * d
                bannerRect.set(left, top, left + bw, top + 25f * d)
                fillPaint.color = Color.argb(bAlpha, 8, 28, 36)
                canvas.drawRoundRect(bannerRect, 9f * d, 9f * d, fillPaint)
                linePaint.color = Color.argb(bAlpha, 250, 204, 21)
                linePaint.strokeWidth = 1.4f * d
                canvas.drawRoundRect(bannerRect, 9f * d, 9f * d, linePaint)
                textPaint.color = Color.argb(min(255, bAlpha + 20), 255, 243, 209)
                canvas.drawText(label, bannerRect.centerX() - tw * 0.5f, bannerRect.centerY() + 3.6f * d, textPaint)
            }
        }
    }
}
