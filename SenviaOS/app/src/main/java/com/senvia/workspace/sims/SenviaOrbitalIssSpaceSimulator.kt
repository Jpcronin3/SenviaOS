package com.senvia.workspace.sims

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.senvia.workspace.grove.GroveCelestialNightSkyAndLunarPhases
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.grove.SenviaCelestialBackdropCompositor
import com.senvia.workspace.grove.SimProceduralSoundEngine
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * SENVIA 6-DOF ORBITAL ISS, 7-CONTINENT AXIAL SPINNING EARTH & ASTEROID PHOTON SPACE RACE SIMULATOR (`vSovereign`)
 *
 * Major Features:
 *   1. True 3D Axial-Spinning Earth Globe (`23.44°` obliquity) projecting **ALL SEVEN CONTINENTS**:
 *      `North America`, `South America`, `Europe`, `Africa`, `Asia`, `Australia`, and `Antarctica`
 *      from spherical `(latDeg, lonDeg)` polygon meshes with polar ice caps, desert/forest biome shading,
 *      Rayleigh sapphire atmosphere limb, dynamic clouds, day/night solar terminator, city lights & aurora!
 *   2. Full 3D pi-Tessellated International Space Station (`ISS` 109m truss, 8 sun-tracking copper-gold
 *      Solar Array Wings, 6 radiators, Zvezda/Zarya/Unity/Destiny/Harmony/Columbus/Kibo/Cupola & PMA-2 docking).
 *   3. High-Speed 3D **Asteroid Field Space Race with Twin Photon Cannons (`SpaceSimMode.ASTEROID_PHOTON_RACE`)**:
 *      Race through glowing neon orbital warp-gates amidst 36 tumbling 3D craggy boulders, firing rapid
 *      cyan-magenta **Photon Cannon** plasma bolts (`⚡ FIRE PHOTON`) that shatter & blow up asteroids in
 *      your path into 3D incandescent debris shards and shockwave rings while racing an AI Rival Interceptor!
 */
enum class OrbitalCameraMode(val label: String) {
    DOCKING_HUD("Docking / Cockpit"),
    EXTERNAL_CHASE("Chase Craft"),
    ISS_CUPOLA_NADIR("ISS Cupola Window"),
    GLOBE_7_CONTINENTS("🌍 7-Continent Globe");

    fun next(): OrbitalCameraMode = values()[(ordinal + 1) % values().size]
}

enum class SpaceSimMode(val badge: String) {
    ISS_ORBITAL_DOCKING("🛰 ISS Docking & 7-Continent Orbit"),
    ASTEROID_PHOTON_RACE("🚀 Asteroid Field Photon Race"),
    SHUTTLE_REDOCK_REENTRY("🛸 Shuttle Redock → Earth Landing"),
    LUNAR_COLONY_LANDING("🌙 Moon Landing // Tranquility Base"),
}

enum class ShuttleReentryPhase(val badge: String) {
    ISS_REDOCK_DEPART("SHUTTLE BAY CANADARM RECOVERY"),
    PLASMA_REENTRY("ATMOSPHERIC RE-ENTRY • PLASMA CORRIDOR"),
    RUNWAY_FINAL_APPROACH("SHUTTLE LANDING FACILITY • RWY 15 FINAL"),
    WHEEL_STOP_LANDED("✓ WHEEL STOP — SHUTTLE LANDED!"),
}

enum class ShuttleReentryOutcome {
    NOMINAL,
    SKIPPED_TO_SPACE,
    BURNED_UP,
}

enum class LunarLandingPhase(val badge: String) {
    ORBITAL_DESCENT("POWERED LUNAR DESCENT (1/6 G)"),
    FINAL_PAD_HOVER("TRANQUILITY PAD ALPHA • TERMINAL HOVER"),
    COLONY_TOUCHDOWN("✓ LUNAR TOUCHDOWN — TRANQUILITY COLONY!"),
}

enum class IssDockingMissionPhase(val badge: String) {
    APPROACH_RENDEZVOUS("RENDEZVOUS APPROACH"),
    ALIGNMENT_CORRIDOR("PMA-2 CORRIDOR ALIGNED"),
    SOFT_CAPTURE_LATCHING("1/6 CONNECTION • SOFT CAPTURE"),
    CLAMPING_HARD_MATE("2/6 CLAMPING • 12 LATCH HOOKS"),
    PORTHOLE_OPENING("3/6 PORTHOLE OPENING"),
    HARD_DOCKED_READY("4/6 DOCKED • READY FOR CARGO"),
    TRANSFERRING_PAYLOAD("4/6 CARGO TRANSFER"),
    PORTHOLE_CLOSING("5/6 PORTHOLE CLOSING & SEAL"),
    PAYLOAD_DELIVERED("CARGO COMPLETE • READY TO SEAL"),
    UNDOCKING_SEPARATION("6/6 DETACHMENT • SPRING PUSH-OFF"),
    RETURN_TO_SHUTTLE("RETURN TO SHUTTLE BAY"),
}

data class ContinentPoly(
    val name: String,
    val baseDayArgb: Int,
    val highlandArgb: Int,
    val latLonPairsDeg: FloatArray, // [lat0, lon0, lat1, lon1, ...]
)

class AsteroidRock3D(
    var active: Boolean = true,
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var vz: Float = 0f,
    var radiusM: Float = 9f,
    var rotRad: Float = 0f,
    var spinRate: Float = 0.8f,
    var composition: Int = 0, // 0=Silicate, 1=Nickel-Iron, 2=Carbonaceous/Ice
    var hp: Int = 2,
    var isFragment: Boolean = false,
)

class PhotonBolt3D(
    var active: Boolean = false,
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var vz: Float = 0f,
    var lifeSec: Float = 0f,
    var sideSign: Int = 1,
)

class AsteroidExplosionBurst3D(
    var active: Boolean = false,
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var ageSec: Float = 0f,
    var maxRadiusM: Float = 22f,
    var coreArgb: Int = 0xFF38F8FF.toInt(),
)

object SevenContinentsSphericalCatalog {
    // Authentic multi-vertex spherical coastlines (latDeg -90..+90, lonDeg -180..+180) covering ALL 7 CONTINENTS
    // plus major islands (Greenland, Madagascar, Japan, UK, New Zealand) so every continent is clearly recognizable as Earth spins!
    val CONTINENTS: List<ContinentPoly> = listOf(
        ContinentPoly(
            name = "NORTH AMERICA",
            baseDayArgb = 0xFF3D8C5C.toInt(),
            highlandArgb = 0xFF8C7B56.toInt(),
            latLonPairsDeg = floatArrayOf(
                70f, -162f, 71f, -135f, 69f, -105f, 63f, -92f, 58f, -78f, 62f, -66f,
                48f, -54f, 44f, -66f, 39f, -75f, 30f, -81f, 25f, -80f, 29f, -90f,
                26f, -97f, 19f, -96f, 21f, -87f, 14f, -83f, 9f, -79f, 15f, -93f,
                23f, -106f, 32f, -117f, 40f, -124f, 49f, -125f, 58f, -137f, 61f, -150f, 60f, -165f,
            ),
        ),
        ContinentPoly(
            name = "NORTH AMERICA (GREENLAND)",
            baseDayArgb = 0xFFDCEEF8.toInt(),
            highlandArgb = 0xFFB8D4E6.toInt(),
            latLonPairsDeg = floatArrayOf(
                82f, -35f, 77f, -19f, 70f, -23f, 60f, -44f, 66f, -53f, 76f, -68f, 81f, -55f,
            ),
        ),
        ContinentPoly(
            name = "SOUTH AMERICA",
            baseDayArgb = 0xFF2E8B52.toInt(),
            highlandArgb = 0xFF7D6B4D.toInt(),
            latLonPairsDeg = floatArrayOf(
                11f, -75f, 10f, -62f, 5f, -52f, -1f, -48f, -6f, -35f, -15f, -39f,
                -23f, -42f, -34f, -53f, -42f, -63f, -54f, -68f, -55f, -71f, -43f, -74f,
                -30f, -71f, -18f, -71f, -5f, -81f, 3f, -78f,
            ),
        ),
        ContinentPoly(
            name = "EUROPE",
            baseDayArgb = 0xFF478F5A.toInt(),
            highlandArgb = 0xFF7B8768.toInt(),
            latLonPairsDeg = floatArrayOf(
                36f, -9f, 43f, -9f, 48f, -4f, 53f, 5f, 58f, 8f, 63f, 6f, 71f, 26f,
                67f, 41f, 60f, 58f, 47f, 42f, 44f, 29f, 38f, 24f, 41f, 16f, 38f, 15f,
                44f, 9f, 42f, 3f, 36f, -5f,
            ),
        ),
        ContinentPoly(
            name = "EUROPE (BRITISH ISLES)",
            baseDayArgb = 0xFF4D9962.toInt(),
            highlandArgb = 0xFF6E8B6B.toInt(),
            latLonPairsDeg = floatArrayOf(
                50f, -5f, 58.5f, -5f, 57.5f, -2f, 51f, 1.5f,
            ),
        ),
        ContinentPoly(
            name = "AFRICA",
            baseDayArgb = 0xFFB5964E.toInt(),
            highlandArgb = 0xFF3A8248.toInt(),
            latLonPairsDeg = floatArrayOf(
                36f, -6f, 37f, 10f, 32f, 22f, 31f, 32f, 20f, 38f, 12f, 44f, 11.8f, 51f,
                2f, 45f, -10f, 40f, -25f, 33f, -34.8f, 20f, -29f, 16f, -16f, 12f,
                -4f, 9f, 4f, 8f, 5f, -4f, 10f, -15f, 15f, -17f, 25f, -15f, 32f, -9f,
            ),
        ),
        ContinentPoly(
            name = "AFRICA (MADAGASCAR)",
            baseDayArgb = 0xFF569454.toInt(),
            highlandArgb = 0xFF947D4E.toInt(),
            latLonPairsDeg = floatArrayOf(
                -12f, 49f, -18f, 49.5f, -25.5f, 45f, -20f, 44f,
            ),
        ),
        ContinentPoly(
            name = "ASIA",
            baseDayArgb = 0xFF6B9454.toInt(),
            highlandArgb = 0xFFA68B5B.toInt(),
            latLonPairsDeg = floatArrayOf(
                42f, 28f, 47f, 44f, 60f, 60f, 72f, 75f, 76f, 105f, 71f, 140f, 66f, 178f,
                59f, 162f, 52f, 156f, 54f, 138f, 42f, 131f, 35f, 127f, 39f, 121f, 31f, 122f,
                22f, 114f, 18f, 108f, 9f, 105f, 2f, 103f, 15f, 98f, 22f, 90f, 8f, 78f,
                21f, 70f, 25f, 62f, 24f, 56f, 13f, 45f, 28f, 35f, 36f, 36f, 37f, 27f,
            ),
        ),
        ContinentPoly(
            name = "ASIA (JAPAN & MARITIME)",
            baseDayArgb = 0xFF4C9660.toInt(),
            highlandArgb = 0xFF7E8A64.toInt(),
            latLonPairsDeg = floatArrayOf(
                45f, 142f, 38f, 141f, 34f, 135f, 31f, 130f, 36f, 136f, 42f, 140f,
            ),
        ),
        ContinentPoly(
            name = "AUSTRALIA",
            baseDayArgb = 0xFFC28246.toInt(),
            highlandArgb = 0xFF5D8F52.toInt(),
            latLonPairsDeg = floatArrayOf(
                -12f, 131f, -11f, 142.5f, -19f, 147f, -28f, 153.5f, -38f, 147f, -35f, 137f,
                -32f, 128f, -34.5f, 115f, -22f, 114f, -16f, 123f,
            ),
        ),
        ContinentPoly(
            name = "AUSTRALIA (NEW ZEALAND)",
            baseDayArgb = 0xFF47945B.toInt(),
            highlandArgb = 0xFF9EAFB8.toInt(),
            latLonPairsDeg = floatArrayOf(
                -35f, 173f, -41f, 176f, -46f, 168f, -42f, 171f,
            ),
        ),
        ContinentPoly(
            name = "ANTARCTICA",
            baseDayArgb = 0xFFE6F3FA.toInt(),
            highlandArgb = 0xFFC4DFEE.toInt(),
            latLonPairsDeg = floatArrayOf(
                -64f, -60f, -72f, -40f, -70f, -10f, -68f, 25f, -67f, 65f, -66.5f, 105f,
                -68f, 145f, -75f, 175f, -77f, -155f, -73f, -120f, -71f, -85f,
                -86f, -135f, -88f, 0f, -86f, 120f,
            ),
        ),
    )

    fun activeContinentAtSubOrbitalLon(subLonDegRaw: Float, subLatDeg: Float): String {
        var lon = subLonDegRaw % 360f
        if (lon > 180f) lon -= 360f
        if (lon < -180f) lon += 360f
        if (subLatDeg <= -60f) return "ANTARCTICA (7/7)"
        return when {
            lon in -165f..-82f -> "NORTH AMERICA (1/7)"
            lon in -82f..-34f -> "SOUTH AMERICA & N. AMERICA (2/7)"
            lon in -18f..48f && subLatDeg >= 34f -> "EUROPE & AFRICA (3-4/7)"
            lon in -18f..52f -> "AFRICA & EUROPE (4/7)"
            lon in 52f..112f -> "ASIA & INDIAN OCEAN (5/7)"
            lon in 112f..162f -> "AUSTRALIA & EAST ASIA (6/7)"
            else -> "PACIFIC -> ANTARCTIC RIM (7 Continents Visible)"
        }
    }
}

class OrbitalIssSpaceEngine {
    companion object {
        const val LEO_ALTITUDE_KM = 408.4f
        const val ORBITAL_SPEED_MPS = 7667.0f
        const val MEAN_MOTION_RAD_S = 0.001130f
        const val PMA2_PORT_X = 24.5f
        const val PMA2_PORT_Y = 0.0f
        const val PMA2_PORT_Z = 1.2f
        // Stage 123: Free-Flying Straight-Wing Space Shuttle in LEO (separate from ISS) with Open Payload Bay & Canadarm RMS!
        const val SHUTTLE_ORBIT_X = 0.0f
        const val SHUTTLE_ORBIT_Y = 0.0f
        const val SHUTTLE_ORBIT_Z = 0.0f
        // Dorsal Canadarm grapple hover box directly above the open 14m Payload Bay
        const val SHUTTLE_DOCK_PORT_X = 0.0f
        const val SHUTTLE_DOCK_PORT_Y = 0.0f
        const val SHUTTLE_DOCK_PORT_Z = 5.4f
        // Stowed cradle floor inside the open Payload Bay
        const val SHUTTLE_BAY_CRADLE_Z = 0.25f
        const val ASTEROID_POOL_SIZE = 44
        const val PHOTON_BOLT_POOL = 24
        const val EXPLOSION_POOL = 16
        const val RACE_GATE_COUNT = 12
    }

    var simMode: SpaceSimMode = SpaceSimMode.ISS_ORBITAL_DOCKING
    var simTimeSec: Float = 0f
    var orbitPhaseRad: Float = 0.42f
    var earthSpinLonRad: Float = -0.35f // Continuous Earth axial rotation (shows all 7 continents as world spins!)
    var earthSpinSpeedMultiplier: Float = 1.0f
    var earthAxialTiltRad: Float = 23.44f * (PI.toFloat() / 180f)
    var subOrbitalContinentLabel: String = "AFRICA & EUROPE"
    var solarBetaRad: Float = 0.35f

    // Visiting crew capsule / Space Racer state
    var posX: Float = 135.0f
    var posY: Float = -14.0f
    var posZ: Float = 12.0f
    var velX: Float = -0.55f
    var velY: Float = 0.04f
    var velZ: Float = -0.04f

    var yawRad: Float = PI.toFloat()
    var pitchRad: Float = -0.06f
    var rollRad: Float = 0.0f
    var yawRate: Float = 0.0f
    var pitchRate: Float = 0.0f
    var rollRate: Float = 0.0f

    var fwdX: Float = -1f; var fwdY: Float = 0f; var fwdZ: Float = 0f
    var rightX: Float = 0f; var rightY: Float = -1f; var rightZ: Float = 0f
    var upX: Float = 0f; var upY: Float = 0f; var upZ = 1f

    var lookYawOffsetRad: Float = 0f
    var lookPitchOffsetRad: Float = 0f
    var lookDragActive: Boolean = false
    private var smoothCmdFwd: Float = 0f
    private var smoothCmdRight: Float = 0f
    private var smoothCmdUp: Float = 0f
    private var smoothCmdYaw: Float = 0f
    private var smoothCmdPitch: Float = 0f
    private var smoothCmdRoll: Float = 0f
    var lastExplosionDistM: Float = 80.0f
    var activeFlyAroundStage: String = "V-BAR FINAL"
    private val flyGuidanceTmp3 = FloatArray(3)
    val renderSyncLock = Any()

    fun applyFreeLookRotation(
        bFx: Float, bFy: Float, bFz: Float,
        bUx: Float, bUy: Float, bUz: Float,
        outBasis9: FloatArray,
    ) {
        // Compute orthonormal right = normalize(bFwd x bUp)
        var rx = bFy * bUz - bFz * bUy
        var ry = bFz * bUx - bFx * bUz
        var rz = bFx * bUy - bFy * bUx
        val rLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-4f)
        rx /= rLen; ry /= rLen; rz /= rLen
        if (abs(lookYawOffsetRad) <= 1e-4f && abs(lookPitchOffsetRad) <= 1e-4f) {
            outBasis9[0] = bFx; outBasis9[1] = bFy; outBasis9[2] = bFz
            outBasis9[3] = rx; outBasis9[4] = ry; outBasis9[5] = rz
            outBasis9[6] = bUx; outBasis9[7] = bUy; outBasis9[8] = bUz
            return
        }
        val cy = cos(lookYawOffsetRad); val sy = sin(lookYawOffsetRad)
        val yFx = bFx * cy + rx * sy; val yFy = bFy * cy + ry * sy; val yFz = bFz * cy + rz * sy
        val yRx = rx * cy - bFx * sy; val yRy = ry * cy - bFy * sy; val yRz = rz * cy - bFz * sy
        val cp = cos(lookPitchOffsetRad); val sp = sin(lookPitchOffsetRad)
        outBasis9[0] = yFx * cp + bUx * sp
        outBasis9[1] = yFy * cp + bUy * sp
        outBasis9[2] = yFz * cp + bUz * sp
        outBasis9[3] = yRx; outBasis9[4] = yRy; outBasis9[5] = yRz
        outBasis9[6] = bUx * cp - yFx * sp
        outBasis9[7] = bUy * cp - yFy * sp
        outBasis9[8] = bUz * cp - yFz * sp
    }

    // Control inputs (-1..+1)
    var rcsTranslateFwd: Float = 0f
    var rcsTranslateRight: Float = 0f
    var rcsTranslateUp: Float = 0f
    var rcsYawInput: Float = 0f
    var rcsPitchInput: Float = 0f
    var rcsRollInput: Float = 0f

    var sasAttitudeHold: Boolean = true
    var autoDockAutopilot: Boolean = false
    var dockedLatched: Boolean = false
    var retroBrakeHeld: Boolean = false
    var alignPortAssistLatched: Boolean = false
    var dockingMissionPhase: IssDockingMissionPhase = IssDockingMissionPhase.APPROACH_RENDEZVOUS
    var softCaptureTimerSec: Float = 0f
    var undockSeparationTimerSec: Float = 0f
    var payloadTransferActive: Boolean = false
    var payloadTransferPct: Float = 0f
    var dockStageTimerSec: Float = 0f
    var dockClampClosed01: Float = 0f
    var dockPortholeOpen01: Float = 0f
    var dockCargoProgress01: Float = 0f
    var autoFullDockSequence: Boolean = false
    var deliveredPayloadsCount: Int = 0
    private val payloadManifests = arrayOf(
        "Harmony Cryo-Protein Rack & H2O (1,420 kg)",
        "Columbus Solar-Regulator & O2 Tanks (1,180 kg)",
        "Kibo Micro-G Wafer Furnace & Crew Supplies (1,310 kg)",
    )
    val activePayloadTitle: String
        get() = payloadManifests[deliveredPayloadsCount % payloadManifests.size]
    var rcsPropellantKg: Float = 42.0f
    var activeScenarioName: String = "V-Bar Final Approach (110m)"
    var cameraMode: OrbitalCameraMode = OrbitalCameraMode.EXTERNAL_CHASE
    var cleanHudMode: Boolean = true

    var pma2RangeM: Float = 110.5f
    var pma2ClosureMps: Float = 0.55f
    var lateralErrorM: Float = 16.0f
    var sunElevationOnOrbitDeg: Float = 28.0f
    var inOrbitalNight: Boolean = false
    var rcsPlumeActivity01: Float = 0f
    var lastRcsCmdFwd: Float = 0f
    var lastRcsCmdRight: Float = 0f
    var lastRcsCmdUp: Float = 0f

    // =========================================================================
    // Asteroid Field Space Race & Twin Photon Cannon State
    // =========================================================================
    class AsteroidDebrisParticle3D {
        var active: Boolean = false
        var x: Float = 0f
        var y: Float = 0f
        var z: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var vz: Float = 0f
        var ageSec: Float = 0f
        var maxLifeSec: Float = 1.1f
        var sizeM: Float = 1.2f
        var rotRad: Float = 0f
        var spinRate: Float = 2.0f
        var kind: Int = 0 // 0 = tumbling molten shard, 1 = plasma streak, 2 = cooling ember
        var coreArgb: Int = 0xFFFFB703.toInt()
    }

    val asteroids = Array(ASTEROID_POOL_SIZE) { AsteroidRock3D() }
    val photonBolts = Array(PHOTON_BOLT_POOL) { PhotonBolt3D() }
    val explosions = Array(EXPLOSION_POOL) { AsteroidExplosionBurst3D() }
    val debrisParticles = Array(192) { AsteroidDebrisParticle3D() }
    private var debrisCursor: Int = 0
    var lastSelectedScenarioId: String = "VBAR_FINAL"
    var audioJustFiredPhoton: Boolean = false
    var audioJustExplodedAsteroid: Boolean = false
    var audioJustHardDocked: Boolean = false
    val gateX = FloatArray(RACE_GATE_COUNT)
    val gateY = FloatArray(RACE_GATE_COUNT)
    val gateZ = FloatArray(RACE_GATE_COUNT)

    var photonTriggerHeld: Boolean = false
    var photonAutoFireLatched: Boolean = false
    var afterburnerHeld: Boolean = false
    var issForwardBoostLatched: Boolean = false
    private var photonCooldownSec: Float = 0f
    private var photonBarrelToggle: Int = 1
    var asteroidsDestroyed: Int = 0
    var raceScore: Int = 0
    var activeGateIndex: Int = 0
    var raceLap: Int = 1
    var raceSpeedMps: Float = 96f
    var shieldIntegrityPct: Int = 100
    var rivalForwardOffsetM: Float = 38f
    var rivalLatY: Float = 12f
    var rivalLatZ: Float = 4f

    init {
        rebuildBasis()
        seedAsteroidRaceCourse()
    }

    fun seedAsteroidRaceCourse() {
        asteroidsDestroyed = 0
        raceScore = 0
        activeGateIndex = 0
        raceLap = 1
        raceSpeedMps = 108f
        shieldIntegrityPct = 100
        for (g in 0 until RACE_GATE_COUNT) {
            gateX[g] = (g + 1) * 165f
            gateY[g] = sin(g * 0.85f) * 46f
            gateZ[g] = cos(g * 0.72f) * 28f
        }
        for (i in 0 until ASTEROID_POOL_SIZE) {
            val isFrag = i >= 32
            val a = asteroids[i]
            a.isFragment = isFrag
            a.active = !isFrag
            if (!isFrag) {
                respawnAsteroidAhead(a, baseX = 45f + i * 32f, seed = i * 97 + 13)
            }
        }
        for (b in photonBolts) b.active = false
        for (ex in explosions) ex.active = false
        for (dp in debrisParticles) dp.active = false
    }

    private fun respawnAsteroidAhead(a: AsteroidRock3D, baseX: Float, seed: Int) {
        val h = (seed * 73856093) xor 0x5E17A
        val laneIdx = (seed % RACE_GATE_COUNT).coerceIn(0, RACE_GATE_COUNT - 1)
        val laneCenterY = sin(laneIdx * 0.85f) * 42f
        val laneCenterZ = cos(laneIdx * 0.72f) * 24f
        // Place ~45% of asteroids directly along the racing line so blowing them up with Photon Cannons clears the track!
        val onTrack = (seed % 5) <= 2
        val spread = if (onTrack) 22f else 78f
        a.active = true
        a.isFragment = false
        a.x = baseX
        a.y = laneCenterY + (((h and 0xFF) / 127.5f) - 1f) * spread
        a.z = laneCenterZ + ((((h ushr 8) and 0xFF) / 127.5f) - 1f) * (spread * 0.75f)
        a.vx = -6f - ((h ushr 16) and 15)
        a.vy = ((((h ushr 4) and 31) / 15.5f) - 1f) * 4.5f
        a.vz = ((((h ushr 12) and 31) / 15.5f) - 1f) * 3.5f
        a.radiusM = if (onTrack) (8.5f + (seed % 4) * 3.2f) else (10f + (seed % 6) * 3.6f)
        a.hp = if (a.radiusM >= 14f) 2 else 1
        a.composition = seed % 3
        a.rotRad = (seed * 0.7f)
        a.spinRate = 0.55f + (seed % 5) * 0.35f
    }

    fun commandIssDockCaptureOrGuidance() {
        val issDockable = simMode == SpaceSimMode.ISS_ORBITAL_DOCKING ||
            (simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && shuttlePhase == ShuttleReentryPhase.ISS_REDOCK_DEPART)
        if (!issDockable || dockedLatched) return
        // Never skip scenes forward! Toggle smooth guided autopilot through EVERY docking stage sequentially.
        if (dockingMissionPhase == IssDockingMissionPhase.APPROACH_RENDEZVOUS ||
            dockingMissionPhase == IssDockingMissionPhase.ALIGNMENT_CORRIDOR ||
            dockingMissionPhase == IssDockingMissionPhase.RETURN_TO_SHUTTLE
        ) {
            autoDockAutopilot = !autoDockAutopilot
            autoFullDockSequence = autoDockAutopilot
            if (autoDockAutopilot) {
                issForwardBoostLatched = false
                afterburnerHeld = false
                alignPortAssistLatched = true
            }
        }
    }

    fun commandIssDeliverPayload() {
        val issDockable = simMode == SpaceSimMode.ISS_ORBITAL_DOCKING ||
            (simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && shuttlePhase == ShuttleReentryPhase.ISS_REDOCK_DEPART)
        if (!issDockable || !dockedLatched) return
        when (dockingMissionPhase) {
            IssDockingMissionPhase.HARD_DOCKED_READY -> {
                payloadTransferActive = true
                dockStageTimerSec = 0f
                dockingMissionPhase = IssDockingMissionPhase.TRANSFERRING_PAYLOAD
            }
            IssDockingMissionPhase.PAYLOAD_DELIVERED -> {
                payloadTransferActive = false
                dockStageTimerSec = 0f
                dockingMissionPhase = IssDockingMissionPhase.PORTHOLE_CLOSING
            }
            else -> Unit
        }
    }

    fun commandIssUndockFromPma2() {
        val issDockable = simMode == SpaceSimMode.ISS_ORBITAL_DOCKING ||
            (simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && shuttlePhase == ShuttleReentryPhase.ISS_REDOCK_DEPART)
        if (!issDockable || !dockedLatched) return
        if (!isCapsuleDockingWithShuttle && dockPortholeOpen01 > 0.08f &&
            dockingMissionPhase != IssDockingMissionPhase.PORTHOLE_CLOSING
        ) {
            // Always close porthole & seal hatch before detaching hooks!
            payloadTransferActive = false
            dockStageTimerSec = 0f
            dockingMissionPhase = IssDockingMissionPhase.PORTHOLE_CLOSING
            return
        }
        if (payloadTransferPct >= 100f) {
            deliveredPayloadsCount++
            payloadTransferPct = 0f
            dockCargoProgress01 = 0f
        }
        payloadTransferActive = false
        dockedLatched = false
        autoDockAutopilot = autoFullDockSequence
        issForwardBoostLatched = false
        afterburnerHeld = false
        softCaptureTimerSec = 0f
        dockStageTimerSec = 0f
        undockSeparationTimerSec = 3.2f
        dockingMissionPhase = IssDockingMissionPhase.UNDOCKING_SEPARATION
        if (isCapsuleDockingWithShuttle) {
            shuttleBayBerth01 = 0.0f
            shuttleBayDoorsOpen01 = 1.0f
            shuttleRedockedAtIss = false
            posX = SHUTTLE_DOCK_PORT_X
            posY = SHUTTLE_DOCK_PORT_Y
            posZ = SHUTTLE_DOCK_PORT_Z + 1.8f
            velX = 0.15f
            velY = 0.0f
            velZ = 0.65f
        } else {
            posX = activeDockPortX() + 2.35f
            posY = activeDockPortY()
            posZ = activeDockPortZ()
            velX = 1.85f
            velY = 0.0f
            velZ = 0.04f
        }
    }

    // Live 3D Predicted Orbital Trajectory Arc & Mathematical Walkthrough State
    val trajectoryArcPointsCount: Int = 64
    val trajArcX = FloatArray(64)
    val trajArcY = FloatArray(64)
    val trajArcZ = FloatArray(64)
    var showPredictedTrajectoryArc: Boolean = false
    var lastComputedDv1X: Float = 0f
    var lastComputedDv1Y: Float = 0f
    var lastComputedDv1Z: Float = 0f
    var lastTrajectoryWalkthroughText: String = ""

    /**
     * Computes the exact 3D Clohessy-Wiltshire two-impulse rendezvous trajectory from current LVLH
     * state `(posX, posY, posZ, velX, velY, velZ)` to the PMA-2 alignment gate `(26.2, 0.0, 1.2) m`,
     * populates the 64-point 3D trajectory arc (`trajArcX/Y/Z`), and builds a step-by-step
     * orbital mechanics walkthrough (Vis-Viva, Kepler's 3rd Law, CW Phi(t) inversion, Hohmann & Tsiolkovsky).
     */
    fun calculateTrajectoryAndWalkthrough(): String {
        val muEarth = 3.986004418e14 // m^3 / s^2
        val rEarthM = 6371000.0
        val hIssM = 408000.0
        val aIssM = rEarthM + hIssM
        val rNowM = (aIssM - posZ.toDouble()).coerceAtLeast(rEarthM + 120000.0)
        // 1. Vis-Viva Orbital Speed: v = sqrt(mu * (2/r - 1/a))
        val vVisVivaMps = kotlin.math.sqrt(muEarth * (2.0 / rNowM - 1.0 / aIssM))
        // 2. Kepler's Third Law Period & Mean Motion: T = 2*pi*sqrt(a^3/mu), n = sqrt(mu/a^3)
        val periodSec = 2.0 * Math.PI * kotlin.math.sqrt((aIssM * aIssM * aIssM) / muEarth)
        val periodMin = periodSec / 60.0
        val n = MEAN_MOTION_RAD_S.toDouble()

        // Target hold/capture point 1.7m forward of Harmony PMA-2 port
        val xf = (PMA2_PORT_X + 1.7f).toDouble()
        val yf = PMA2_PORT_Y.toDouble()
        val zf = PMA2_PORT_Z.toDouble()

        val x0 = posX.toDouble()
        val y0 = posY.toDouble()
        val z0 = posZ.toDouble()
        val vx0 = velX.toDouble()
        val vy0 = velY.toDouble()
        val vz0 = velZ.toDouble()

        val rangeNow = kotlin.math.sqrt((xf - x0) * (xf - x0) + (yf - y0) * (yf - y0) + (zf - z0) * (zf - z0))
        // Choose transfer time t_f (seconds) avoiding sin(n*t_f)=0 half-orbit singularity
        val tfSec = (65.0 + rangeNow * 1.45).coerceIn(75.0, 520.0)
        val theta = n * tfSec
        val sinT = kotlin.math.sin(theta)
        val cosT = kotlin.math.cos(theta)

        // 3. Analytical Clohessy-Wiltshire State-Transition Solution matching simulator ODE:
        //    x'' = +2 n z',  y'' = -n^2 y,  z'' = +3 n^2 z - 2 n x'
        //    x(t) = x0 + 6(theta - sinT) z0 + ((4 sinT - 3 theta)/n) vx0+ + (2(1 - cosT)/n) vz0+
        //    z(t) = (4 - 3 cosT) z0 + (-2(1 - cosT)/n) vx0+ + (sinT / n) vz0+
        //    y(t) = y0 cosT + (vy0+ / n) sinT
        val rhsX = xf - x0 - 6.0 * (theta - sinT) * z0
        val rhsZ = zf - (4.0 - 3.0 * cosT) * z0
        val m11 = (4.0 * sinT - 3.0 * theta) / n
        val m12 = (2.0 * (1.0 - cosT)) / n
        val m21 = -m12
        val m22 = sinT / n
        val det = (m11 * m22 - m12 * m21).let { if (kotlin.math.abs(it) < 1.0e-8) 1.0e-8 else it }

        val vxReq = ((rhsX * m22 - m12 * rhsZ) / det).coerceIn(-6.5, 6.5)
        val vzReq = ((m11 * rhsZ - rhsX * m21) / det).coerceIn(-6.5, 6.5)
        val safeSinT = if (kotlin.math.abs(sinT) < 1.0e-4) 1.0e-4 else sinT
        val vyReq = ((n * (yf - y0 * cosT)) / safeSinT).coerceIn(-6.5, 6.5)

        val dv1x = vxReq - vx0
        val dv1y = vyReq - vy0
        val dv1z = vzReq - vz0
        val dv1Mag = kotlin.math.sqrt(dv1x * dv1x + dv1y * dv1y + dv1z * dv1z)

        // Arrival velocity v-(t_f) and braking burn Delta-v2 at PMA-2
        val vxfArr = 6.0 * n * (1.0 - cosT) * z0 + (4.0 * cosT - 3.0) * vxReq + 2.0 * sinT * vzReq
        val vyfArr = -n * sinT * y0 + cosT * vyReq
        val vzfArr = 3.0 * n * sinT * z0 - 2.0 * sinT * vxReq + cosT * vzReq
        val dv2x = -0.12 - vxfArr // gentle -0.12 m/s final soft-capture closure
        val dv2y = 0.0 - vyfArr
        val dv2z = 0.0 - vzfArr
        val dv2Mag = kotlin.math.sqrt(dv2x * dv2x + dv2y * dv2y + dv2z * dv2z)
        val dvTotal = dv1Mag + dv2Mag

        // 4. Coplanar Hohmann Altitude-Transfer Comparison for radial offset |Delta r| = |z0 - zf|
        val deltaAltM = kotlin.math.abs(z0 - zf)
        val r2Hoh = rNowM + deltaAltM
        val aTrans = 0.5 * (rNowM + r2Hoh)
        val dvHoh1 = kotlin.math.abs(kotlin.math.sqrt(muEarth * (2.0 / rNowM - 1.0 / aTrans)) - kotlin.math.sqrt(muEarth / rNowM))
        val dvHoh2 = kotlin.math.abs(kotlin.math.sqrt(muEarth / r2Hoh) - kotlin.math.sqrt(muEarth * (2.0 / r2Hoh - 1.0 / aTrans)))

        // 5. Tsiolkovsky Rocket Equation: dm_p = m0 * (1 - exp(-dv_tot / (Isp * g0)))
        val ispSec = 285.0
        val g0 = 9.80665
        val m0Kg = 12450.0 + rcsPropellantKg.toDouble()
        val propBurnKg = m0Kg * (1.0 - kotlin.math.exp(-dvTotal / (ispSec * g0)))

        // Populate 64 exact 3D trajectory curve waypoints (bending smoothly around ISS truss/arrays when behind PMA-2 plane!)
        val needsFlyAroundArc = x0 < (PMA2_PORT_X + 6.0).toDouble() ||
            (kotlin.math.hypot(y0 - yf, z0 - zf) > 28.0 && x0 < (PMA2_PORT_X + 24.0))
        val midY = if (kotlin.math.abs(y0) > 4.0) (if (y0 >= 0.0) 64.0 else -64.0) else 0.0
        val midZ = if (kotlin.math.abs(y0) <= 4.0) (if (z0 >= zf) 64.0 else -64.0) else z0 * 0.5
        val rYZ0 = kotlin.math.hypot(y0, z0 - zf)
        for (k in 0 until trajectoryArcPointsCount) {
            val u = k.toDouble() / (trajectoryArcPointsCount - 1).toDouble()
            val tk = tfSec * u
            val thK = n * tk
            val sK = kotlin.math.sin(thK)
            val cK = kotlin.math.cos(thK)
            var pxK = x0 + 6.0 * (thK - sK) * z0 + ((4.0 * sK - 3.0 * thK) / n) * vxReq + (2.0 * (1.0 - cK) / n) * vzReq
            var pyK = y0 * cK + (vyReq / n) * sK
            var pzK = (4.0 - 3.0 * cK) * z0 - (2.0 * (1.0 - cK) / n) * vxReq + (sK / n) * vzReq
            if (needsFlyAroundArc) {
                val arcEnv = kotlin.math.sin(Math.PI * u).toFloat().toDouble()
                val arcR = kotlin.math.hypot(pyK, pzK - zf)
                if (pxK < PMA2_PORT_X + 18.0 && (rYZ0 < 62.0 || arcR < 58.0)) {
                    pxK += arcEnv * 34.0
                    pyK += arcEnv * (midY - pyK) * 0.85
                    pzK += arcEnv * (midZ - pzK) * 0.65
                }
            }
            trajArcX[k] = pxK.toFloat()
            trajArcY[k] = pyK.toFloat()
            trajArcZ[k] = pzK.toFloat()
        }
        showPredictedTrajectoryArc = true
        lastComputedDv1X = dv1x.toFloat()
        lastComputedDv1Y = dv1y.toFloat()
        lastComputedDv1Z = dv1z.toFloat()

        fun fmt(v: Double, dec: Int = 2): String = String.format(java.util.Locale.US, "%.${dec}f", v)

        lastTrajectoryWalkthroughText = buildString {
            appendLine("1. VIS-VIVA ORBITAL VELOCITY")
            appendLine("   v = sqrt(mu * (2/r - 1/a))")
            appendLine("   mu = 3.986004e14 m^3/s^2,  a = ${fmt(aIssM / 1000.0, 3)} km")
            appendLine("   r_capsule = ${fmt(rNowM / 1000.0, 4)} km  ->  v_orb = ${fmt(vVisVivaMps, 2)} m/s")
            appendLine()
            appendLine("2. KEPLER PERIOD & MEAN MOTION (n)")
            appendLine("   T = 2*pi * sqrt(a^3 / mu) = ${fmt(periodMin, 2)} min (${fmt(periodSec, 0)} s)")
            appendLine("   n = sqrt(mu / a^3) = ${fmt(n, 6)} rad/s")
            appendLine()
            appendLine("3. CLOHESSY-WILTSHIRE (CW) 2-IMPULSE RENDEZVOUS")
            appendLine("   r0 = (${fmt(x0, 1)}, ${fmt(y0, 1)}, ${fmt(z0, 1)}) m  ->  PMA-2 (${fmt(xf, 1)}, ${fmt(yf, 1)}, ${fmt(zf, 1)}) m")
            appendLine("   Range = ${fmt(rangeNow, 2)} m,  Transfer t_f = ${fmt(tfSec, 1)} s (theta = n*t_f = ${fmt(theta, 4)} rad)")
            appendLine("   x'' = 2*n*z',  y'' = -n^2*y,  z'' = 3*n^2*z - 2*n*x'")
            appendLine("   Inverting CW Phi_rv(t_f) [det = ${fmt(det, 1)} s^2]:")
            appendLine("   • Required v0+ = (${fmt(vxReq, 3)}, ${fmt(vyReq, 3)}, ${fmt(vzReq, 3)}) m/s")
            appendLine("   • Burn 1 (dv1) = (${fmt(dv1x, 3)}, ${fmt(dv1y, 3)}, ${fmt(dv1z, 3)}) m/s  [|dv1| = ${fmt(dv1Mag, 3)} m/s]")
            appendLine("   • Braking Burn 2 (dv2 at PMA-2) = (${fmt(dv2x, 3)}, ${fmt(dv2y, 3)}, ${fmt(dv2z, 3)}) m/s  [|dv2| = ${fmt(dv2Mag, 3)} m/s]")
            appendLine("   • Total Rendezvous Delta-v = ${fmt(dvTotal, 3)} m/s")
            appendLine()
            appendLine("4. HOHMANN COPLANAR ALTITUDE BENCHMARK (|dz| = ${fmt(deltaAltM, 1)} m)")
            appendLine("   dv_H1 + dv_H2 = ${fmt(dvHoh1 + dvHoh2, 4)} m/s (half-orbit 46.4 min vs CW ${fmt(tfSec / 60.0, 1)} min)")
            appendLine()
            appendLine("5. TSIOLKOVSKY ROCKET PROPELLANT EQUATION")
            appendLine("   dm_p = m0 * (1 - exp(-dv_tot / (Isp * g0)))")
            appendLine("   m0 = ${fmt(m0Kg, 1)} kg, Isp = 285 s -> Propellant = ${fmt(propBurnKg, 2)} kg (Avail: ${fmt(rcsPropellantKg.toDouble(), 1)} kg)")
        }
        return lastTrajectoryWalkthroughText
    }

    fun applyCalculatedTrajectoryBurn1() {
        if (!showPredictedTrajectoryArc || simMode != SpaceSimMode.ISS_ORBITAL_DOCKING || dockedLatched) return
        autoDockAutopilot = false
        velX += lastComputedDv1X
        velY += lastComputedDv1Y
        velZ += lastComputedDv1Z
        val dvMag = sqrt(lastComputedDv1X * lastComputedDv1X + lastComputedDv1Y * lastComputedDv1Y + lastComputedDv1Z * lastComputedDv1Z)
        val usedKg = (12450.0f * (1.0f - kotlin.math.exp(-dvMag / (285.0f * 9.80665f)))).coerceIn(0.02f, 6.0f)
        rcsPropellantKg = (rcsPropellantKg - usedKg).coerceAtLeast(0f)
        rcsPlumeActivity01 = 1.0f
    }

    // Stage 123 + Stage 131: Modern Space Shuttle Redock → Earth Re-entry Declination Corridor / Runway Landing
    var shuttlePhase: ShuttleReentryPhase = ShuttleReentryPhase.ISS_REDOCK_DEPART
    var shuttleReentryOutcome: ShuttleReentryOutcome = ShuttleReentryOutcome.NOMINAL
    var shuttleAltitudeKm: Float = 420.0f
    var shuttleMach: Float = 22.8f
    var shuttleHeatC: Float = 90.0f
    var shuttlePlasmaIntensity01: Float = 0.0f
    var shuttleEntryDeclinationDeg: Float = -5.4f // Safe corridor: -8.0° .. -3.0° (> -2.8° skip-off, < -8.6° burn-up)
    var shuttleEntryCorridorAssist: Boolean = false
    var shuttleAirbrakeLatched: Boolean = false
    var shuttleSkipOffSpinRate: Float = 0.0f
    var shuttleGearDeployed: Boolean = false
    var shuttleTouchdownDone: Boolean = false
    var shuttleRunwaySpeedMps: Float = 86.0f
    var shuttleRedockedAtIss: Boolean = false
    // Stage 123: Shuttle Open Payload Bay Doors (`1f` = wide open, `0f` = sealed) & Articulated Bay Canadarm Berthing (`0f..1f`)
    var shuttleBayDoorsOpen01: Float = 1.0f
    var shuttleBayBerth01: Float = 0.0f

    val isCapsuleDockingWithShuttle: Boolean
        get() = simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && shuttlePhase == ShuttleReentryPhase.ISS_REDOCK_DEPART

    val isPilotingCrewCapsule: Boolean
        get() = simMode == SpaceSimMode.ISS_ORBITAL_DOCKING || isCapsuleDockingWithShuttle

    fun activeDockPortX(): Float = if (isCapsuleDockingWithShuttle) SHUTTLE_DOCK_PORT_X else PMA2_PORT_X
    fun activeDockPortY(): Float = if (isCapsuleDockingWithShuttle) SHUTTLE_DOCK_PORT_Y else PMA2_PORT_Y
    fun activeDockPortZ(): Float = if (isCapsuleDockingWithShuttle) SHUTTLE_DOCK_PORT_Z else PMA2_PORT_Z

    /**
     * Computes 3D world positions `[shoulderX,Y,Z, elbowX,Y,Z, wristX,Y,Z]` (9 floats)
     * for the articulated Robotic Payload Bay Arm (Canadarm / RMS) mounted on the Shuttle's port bay sill.
     */
    fun computeShuttleBayArmJoints(out9: FloatArray) {
        val shX = SHUTTLE_ORBIT_X + 5.6f
        val shY = SHUTTLE_ORBIT_Y - 2.35f
        val shZ = SHUTTLE_ORBIT_Z + 1.85f
        out9[0] = shX; out9[1] = shY; out9[2] = shZ

        // Determine wrist end-effector target: stowed on port sill, berthing capsule into cradle, or reaching for approaching capsule!
        var wx: Float; var wy: Float; var wz: Float
        if (dockedLatched && shuttleBayBerth01 > 0.68f) {
            // Smoothly fold arm neatly back onto port sill once Capsule is locked in cradle so bay doors can close
            val foldU = ((shuttleBayBerth01 - 0.68f) / 0.24f).coerceIn(0f, 1f)
            val fromX = SHUTTLE_ORBIT_X; val fromY = SHUTTLE_ORBIT_Y - 0.85f; val fromZ = SHUTTLE_BAY_CRADLE_Z + 1.45f
            val stowX = SHUTTLE_ORBIT_X - 3.8f; val stowY = SHUTTLE_ORBIT_Y - 2.28f; val stowZ = SHUTTLE_ORBIT_Z + 1.45f
            wx = fromX + (stowX - fromX) * foldU
            wy = fromY + (stowY - fromY) * foldU
            wz = fromZ + (stowZ - fromZ) * foldU
        } else if (dockedLatched) {
            // End-effector firmly grappled onto the Crew Capsule's dorsal/port grapple fixture while lowering into bay!
            wx = posX
            wy = posY - 0.85f
            wz = posZ + 1.25f
        } else {
            // Reaches smoothly toward approaching Crew Capsule once within 18m of bay capture box
            val dCap = sqrt((posX - SHUTTLE_DOCK_PORT_X) * (posX - SHUTTLE_DOCK_PORT_X) +
                (posY - SHUTTLE_DOCK_PORT_Y) * (posY - SHUTTLE_DOCK_PORT_Y) +
                (posZ - SHUTTLE_DOCK_PORT_Z) * (posZ - SHUTTLE_DOCK_PORT_Z))
            val trackW = ((18.0f - dCap) / 14.0f).coerceIn(0f, 1f)
            val readyX = SHUTTLE_DOCK_PORT_X + 0.4f
            val readyY = SHUTTLE_DOCK_PORT_Y - 1.15f
            val readyZ = SHUTTLE_DOCK_PORT_Z + 0.6f
            val tgtX = posX.coerceIn(-4.8f, 4.8f)
            val tgtY = (posY - 0.9f).coerceIn(-2.2f, 2.2f)
            val tgtZ = (posZ + 0.4f).coerceIn(2.6f, 8.2f)
            wx = readyX + (tgtX - readyX) * trackW
            wy = readyY + (tgtY - readyY) * trackW
            wz = readyZ + (tgtZ - readyZ) * trackW
        }
        out9[6] = wx; out9[7] = wy; out9[8] = wz

        // Analytical 2-link elbow position elevated cleanly out of the bay walls
        val midX = 0.5f * (shX + wx)
        val midY = 0.5f * (shY + wy)
        val midZ = 0.5f * (shZ + wz)
        val span = sqrt((wx - shX) * (wx - shX) + (wy - shY) * (wy - shY) + (wz - shZ) * (wz - shZ)).coerceAtLeast(0.4f)
        val segLen = 5.8f
        val bend = sqrt((segLen * segLen - (span * 0.5f) * (span * 0.5f)).coerceAtLeast(0.6f))
        val stowFlat = if (dockedLatched && shuttleBayBerth01 > 0.68f) (1f - ((shuttleBayBerth01 - 0.68f) / 0.24f).coerceIn(0f, 1f)) else 1f
        out9[3] = midX + 0.25f * stowFlat
        out9[4] = midY - 0.65f * stowFlat
        out9[5] = midZ + bend * 0.72f * stowFlat + 0.25f
    }

    var lunarPhase: LunarLandingPhase = LunarLandingPhase.ORBITAL_DESCENT
    var lunarAltitudeAglM: Float = 165.0f
    var lunarVerticalSpeedMps: Float = -3.2f
    var lunarHorizontalSpeedMps: Float = 8.4f
    var lunarPadRangeM: Float = 180.0f
    var lunarTouchdownScore: Int = 0
    var lunarAutoHoverAssist: Boolean = false
    var lunarTouchdownDone: Boolean = false

    fun lunarSurfaceHeightAt(x: Float, y: Float): Float {
        val rPad = hypot(x, y)
        // Flat graded regolith plateau for Tranquility Colony Base & Landing Pad Alpha (radius 58m)
        if (rPad <= 58.0f) return 0.0f
        val blend = ((rPad - 58.0f) / 48.0f).coerceIn(0f, 1f)
        val smoothBlend = blend * blend * (3f - 2f * blend)
        val mareUndulation = sin(x * 0.011f) * cos(y * 0.010f) * 9.5f +
            sin((x + y) * 0.006f) * 6.0f +
            cos(x * 0.023f - y * 0.019f) * 3.8f
        // Sculpted lunar impact crater rims ringing the colony basin
        var craterH = 0.0f
        val cr1 = hypot(x - 165f, y - 95f)
        if (cr1 < 85f) {
            val u = cr1 / 85f
            craterH += if (u < 0.72f) -8.5f * (1f - (u / 0.72f) * (u / 0.72f)) else 7.2f * sin(((u - 0.72f) / 0.28f) * PI.toFloat())
        }
        val cr2 = hypot(x + 155f, y + 110f)
        if (cr2 < 72f) {
            val u = cr2 / 72f
            craterH += if (u < 0.72f) -7.0f * (1f - (u / 0.72f) * (u / 0.72f)) else 6.0f * sin(((u - 0.72f) / 0.28f) * PI.toFloat())
        }
        val rimRise = ((rPad - 95f).coerceAtLeast(0f) * 0.055f).coerceAtMost(26f)
        return (mareUndulation + craterH + rimRise) * smoothBlend
    }

    fun commandShuttleDeorbitBurn() {
        if (simMode != SpaceSimMode.SHUTTLE_REDOCK_REENTRY) return
        when (shuttlePhase) {
            ShuttleReentryPhase.ISS_REDOCK_DEPART -> {
                startShuttlePlasmaReentryInterface()
            }
            ShuttleReentryPhase.PLASMA_REENTRY -> {
                if (shuttleReentryOutcome != ShuttleReentryOutcome.NOMINAL) {
                    startShuttlePlasmaReentryInterface()
                } else {
                    // Never accidentally skip atmospheric entry — toggle Corridor Assist instead!
                    shuttleEntryCorridorAssist = !shuttleEntryCorridorAssist
                }
            }
            ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> {
                shuttleGearDeployed = !shuttleGearDeployed
            }
            ShuttleReentryPhase.WHEEL_STOP_LANDED -> {
                selectScenario("SHUTTLE_REENTRY")
            }
        }
    }

    fun startShuttlePlasmaReentryInterface() {
        dockedLatched = false
        autoDockAutopilot = false
        shuttleBayDoorsOpen01 = 0.0f
        shuttleBayBerth01 = 1.0f
        shuttlePhase = ShuttleReentryPhase.PLASMA_REENTRY
        shuttleReentryOutcome = ShuttleReentryOutcome.NOMINAL
        shuttleAltitudeKm = 126.0f
        shuttleMach = 22.4f
        shuttleHeatC = 140.0f
        shuttlePlasmaIntensity01 = 0.04f
        shuttleEntryDeclinationDeg = -5.4f
        shuttleEntryCorridorAssist = false
        shuttleAirbrakeLatched = false
        shuttleSkipOffSpinRate = 0.0f
        shuttleGearDeployed = false
        shuttleTouchdownDone = false
        posX = -1800f; posY = 0f; posZ = 740f
        velX = 145f; velY = 0f; velZ = -18f
        yawRad = 0f; pitchRad = -0.10f; rollRad = 0f
        cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
        rebuildBasis()
    }

    private fun enterShuttleRunwayFinalApproach() {
        shuttlePhase = ShuttleReentryPhase.RUNWAY_FINAL_APPROACH
        shuttleReentryOutcome = ShuttleReentryOutcome.NOMINAL
        shuttleAltitudeKm = 0.34f
        shuttleMach = 0.34f
        shuttleHeatC = 72.0f
        shuttlePlasmaIntensity01 = 0.0f
        shuttleAirbrakeLatched = false
        shuttleGearDeployed = false
        shuttleTouchdownDone = false
        shuttleRunwaySpeedMps = 92.0f
        posX = -980.0f; posY = 14.0f; posZ = 188.0f
        velX = 92.0f; velY = -1.2f; velZ = -12.5f
        yawRad = 0.0f; pitchRad = -0.12f; rollRad = 0.0f
        cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
        rebuildBasis()
    }

    fun resetCurrentSimulation() {
        showPredictedTrajectoryArc = false
        rcsTranslateFwd = 0f
        rcsTranslateRight = 0f
        rcsTranslateUp = 0f
        rcsYawInput = 0f
        rcsPitchInput = 0f
        rcsRollInput = 0f
        issForwardBoostLatched = false
        afterburnerHeld = false
        retroBrakeHeld = false
        rcsPropellantKg = 42.0f
        for (dp in debrisParticles) dp.active = false
        for (ex in explosions) ex.active = false
        val targetId = when (simMode) {
            SpaceSimMode.ASTEROID_PHOTON_RACE -> "ASTEROID_RACE"
            SpaceSimMode.SHUTTLE_REDOCK_REENTRY -> "SHUTTLE_REENTRY"
            SpaceSimMode.LUNAR_COLONY_LANDING -> "LUNAR_COLONY"
            SpaceSimMode.ISS_ORBITAL_DOCKING -> lastSelectedScenarioId
        }
        selectScenario(targetId)
    }

    fun selectScenario(id: String) {
        lastSelectedScenarioId = id
        rcsPropellantKg = 42.0f
        issForwardBoostLatched = false
        afterburnerHeld = false
        dockedLatched = false
        autoDockAutopilot = false
        retroBrakeHeld = false
        alignPortAssistLatched = false
        softCaptureTimerSec = 0f
        undockSeparationTimerSec = 0f
        payloadTransferActive = false
        payloadTransferPct = 0f
        dockStageTimerSec = 0f
        dockClampClosed01 = 0f
        dockPortholeOpen01 = 0f
        dockCargoProgress01 = 0f
        autoFullDockSequence = false
        dockingMissionPhase = IssDockingMissionPhase.APPROACH_RENDEZVOUS
        photonTriggerHeld = false
        photonAutoFireLatched = false
        for (b in photonBolts) b.active = false
        sasAttitudeHold = true
        velX = 0f; velY = 0f; velZ = 0f
        yawRate = 0f; pitchRate = 0f; rollRate = 0f
        lookYawOffsetRad = 0f; lookPitchOffsetRad = 0f
        if (id == "ASTEROID_RACE") {
            simMode = SpaceSimMode.ASTEROID_PHOTON_RACE
            activeScenarioName = "Asteroid Belt Photon Grand Prix"
            posX = 0f; posY = 0f; posZ = 0f
            yawRad = 0f; pitchRad = 0f; rollRad = 0f
            velX = 112f; velY = 0f; velZ = 0f
            cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
            seedAsteroidRaceCourse()
            rebuildBasis()
            return
        }
        if (id == "SHUTTLE_REENTRY") {
            simMode = SpaceSimMode.SHUTTLE_REDOCK_REENTRY
            activeScenarioName = "Capsule Deployed from Shuttle Bay → Canadarm Recovery & Landing"
            shuttlePhase = ShuttleReentryPhase.ISS_REDOCK_DEPART
            shuttleAltitudeKm = 420.0f
            shuttleMach = 22.8f
            shuttleHeatC = 90.0f
            shuttlePlasmaIntensity01 = 0.0f
            shuttleGearDeployed = false
            shuttleTouchdownDone = false
            shuttleRedockedAtIss = false
            shuttleBayDoorsOpen01 = 1.0f
            shuttleBayBerth01 = 0.0f
            // Spawn Crew Capsule deployed out in free orbit above & ahead of the Space Shuttle's open Payload Bay (NO ISS nearby!)
            posX = SHUTTLE_DOCK_PORT_X + 30.0f
            posY = SHUTTLE_DOCK_PORT_Y + 4.5f
            posZ = SHUTTLE_DOCK_PORT_Z + 13.5f
            velX = -0.55f; velY = -0.06f; velZ = -0.22f
            yawRad = PI.toFloat(); pitchRad = -0.36f; rollRad = 0f
            orbitPhaseRad = 0.38f
            cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
            rebuildBasis()
            return
        }
        if (id == "LUNAR_COLONY") {
            simMode = SpaceSimMode.LUNAR_COLONY_LANDING
            activeScenarioName = "Lunar Powered Descent • Tranquility Colony"
            lunarPhase = LunarLandingPhase.ORBITAL_DESCENT
            lunarAutoHoverAssist = false
            lunarTouchdownDone = false
            lunarTouchdownScore = 0
            rcsPropellantKg = 68.0f
            posX = -210.0f; posY = 26.0f; posZ = 152.0f
            velX = 14.5f; velY = -1.6f; velZ = -4.2f
            yawRad = 0.0f; pitchRad = -0.08f; rollRad = 0.0f
            lunarAltitudeAglM = 152.0f
            lunarPadRangeM = hypot(posX, posY)
            cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
            rebuildBasis()
            return
        }
        simMode = SpaceSimMode.ISS_ORBITAL_DOCKING
        when (id) {
            "GLOBE_TOUR" -> {
                activeScenarioName = "7-Continent Axial Earth Spin Observatory"
                posX = 85.0f; posY = -28.0f; posZ = 22.0f
                yawRad = PI.toFloat(); pitchRad = -0.35f; rollRad = 0f
                cameraMode = OrbitalCameraMode.GLOBE_7_CONTINENTS
            }
            "RBAR_NADIR" -> {
                activeScenarioName = "R-Bar Earth-Limb Climb (210m)"
                posX = 52.0f; posY = 18.0f; posZ = -185.0f
                velX = -0.08f; velZ = 0.62f
                yawRad = PI.toFloat(); pitchRad = 0.82f; rollRad = 0f
                orbitPhaseRad = 1.95f
                cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
            }
            "FLYAROUND" -> {
                activeScenarioName = "ISS Solar-Array Inspection"
                posX = 48.0f; posY = -92.0f; posZ = 34.0f
                velX = -0.35f; velY = 0.30f; velZ = -0.08f
                yawRad = 1.95f; pitchRad = -0.26f; rollRad = 0f
                orbitPhaseRad = 0.55f
                cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
            }
            "NIGHT_DOCK" -> {
                activeScenarioName = "Orbital Night Strobe Docking"
                posX = 96.0f; posY = 6.0f; posZ = 4.0f
                velX = -0.45f; velY = -0.03f; velZ = -0.02f
                yawRad = PI.toFloat(); pitchRad = -0.03f; rollRad = 0f
                orbitPhaseRad = 3.35f
                cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
            }
            else -> {
                activeScenarioName = "V-Bar Final Approach (110m)"
                posX = 135.0f; posY = -12.0f; posZ = 10.0f
                velX = -0.55f; velY = 0.04f; velZ = -0.03f
                yawRad = PI.toFloat(); pitchRad = -0.06f; rollRad = 0f
                orbitPhaseRad = 0.42f
                cameraMode = OrbitalCameraMode.EXTERNAL_CHASE
            }
        }
        rebuildBasis()
    }

    fun firePhotonCannonPair() {
        var spawned = 0
        for (side in intArrayOf(-1, 1)) {
            val slot = photonBolts.firstOrNull { !it.active } ?: break
            slot.active = true
            slot.sideSign = side
            slot.x = posX + fwdX * 4.2f + rightX * (side * 2.1f) - upX * 0.65f
            slot.y = posY + fwdY * 4.2f + rightY * (side * 2.1f) - upY * 0.65f
            slot.z = posZ + fwdZ * 4.2f + rightZ * (side * 2.1f) - upZ * 0.65f
            // Gentle aim magnetism toward nearest centered asteroid ahead!
            var aimFx = fwdX; var aimFy = fwdY; var aimFz = fwdZ
            var bestDot = 0.965f
            for (a in asteroids) {
                if (!a.active) continue
                val dx = a.x - slot.x; val dy = a.y - slot.y; val dz = a.z - slot.z
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                if (dist in 8f..420f) {
                    val dot = (dx * fwdX + dy * fwdY + dz * fwdZ) / dist
                    if (dot > bestDot) {
                        bestDot = dot
                        aimFx = dx / dist; aimFy = dy / dist; aimFz = dz / dist
                    }
                }
            }
            val boltSpeed = (if (simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) raceSpeedMps else 40f) + 420f
            slot.vx = aimFx * boltSpeed
            slot.vy = aimFy * boltSpeed
            slot.vz = aimFz * boltSpeed
            slot.lifeSec = 1.45f
            spawned++
        }
        if (spawned > 0) {
            photonBarrelToggle = -photonBarrelToggle
            audioJustFiredPhoton = true
        }
    }

    private fun spawnExplosionAndFragments(a: AsteroidRock3D) {
        asteroidsDestroyed++
        val dxExp = a.x - posX
        val dyExp = a.y - posY
        val dzExp = a.z - posZ
        lastExplosionDistM = sqrt(dxExp * dxExp + dyExp * dyExp + dzExp * dzExp)
        audioJustExplodedAsteroid = true
        raceScore += if (a.isFragment) 75 else 200
        val ex = explosions.firstOrNull { !it.active } ?: explosions[asteroidsDestroyed % EXPLOSION_POOL]
        ex.active = true
        ex.x = a.x; ex.y = a.y; ex.z = a.z
        ex.ageSec = 0f
        ex.maxRadiusM = a.radiusM * 3.2f
        ex.coreArgb = if (a.composition == 2) 0xFF38F8FF.toInt() else 0xFFFF9F1C.toInt()

        // Emit 26 3D explosion particles (tumbling molten shards, high-velocity plasma streaks & glowing embers)
        val count = if (a.isFragment) 16 else 26
        for (pIdx in 0 until count) {
            val dp = debrisParticles[debrisCursor]
            debrisCursor = (debrisCursor + 1) % debrisParticles.size
            val seed = (asteroidsDestroyed * 131 + pIdx * 73856093) and 0x7FFFFFFF
            val zN = (((seed and 1023) / 511.5f) - 1.0f).coerceIn(-0.98f, 0.98f)
            val az = (pIdx * 2.399963f) + ((seed ushr 10) and 255) * 0.024f
            val rXY = sqrt((1.0f - zN * zN).coerceAtLeast(0f))
            val dx = cos(az) * rXY
            val dy = sin(az) * rXY
            val dz = zN
            val kind = when {
                pIdx < 8 -> 0   // 3D tumbling molten rock shard
                pIdx < 18 -> 1  // High-speed radial plasma/spark streak
                else -> 2       // Glowing cinder ember cloud
            }
            val ejectSpd = when (kind) {
                0 -> 26f + ((seed ushr 4) % 42)
                1 -> 68f + ((seed ushr 5) % 88)
                else -> 18f + ((seed ushr 6) % 34)
            }
            dp.active = true
            dp.kind = kind
            dp.x = a.x + dx * (a.radiusM * 0.32f)
            dp.y = a.y + dy * (a.radiusM * 0.32f)
            dp.z = a.z + dz * (a.radiusM * 0.32f)
            dp.vx = a.vx * 0.45f + dx * ejectSpd
            dp.vy = a.vy * 0.45f + dy * ejectSpd
            dp.vz = a.vz * 0.45f + dz * ejectSpd
            dp.ageSec = 0f
            dp.maxLifeSec = when (kind) {
                0 -> 1.25f + ((seed % 7) * 0.08f)
                1 -> 0.72f + ((seed % 5) * 0.07f)
                else -> 1.45f + ((seed % 6) * 0.09f)
            }
            dp.sizeM = when (kind) {
                0 -> (a.radiusM * 0.16f).coerceIn(1.1f, 3.2f)
                1 -> 0.85f
                else -> (a.radiusM * 0.11f).coerceIn(0.7f, 2.0f)
            }
            dp.rotRad = (seed % 628) * 0.01f
            dp.spinRate = 3.2f + (seed % 9) * 1.1f
            dp.coreArgb = when {
                a.composition == 2 -> if ((pIdx and 1) == 0) 0xFF67E8F9.toInt() else 0xFFE0F2FE.toInt()
                kind == 1 -> 0xFFFFF3B0.toInt()
                (pIdx and 1) == 0 -> 0xFFFF9F1C.toInt()
                else -> 0xFFF97316.toInt()
            }
        }

        // Large boulders shatter into 2 spinning molten fragments that can also be blasted!
        if (!a.isFragment && a.radiusM >= 11.5f) {
            var spawnedFrags = 0
            for (i in 32 until ASTEROID_POOL_SIZE) {
                val f = asteroids[i]
                if (!f.active) {
                    val dir = if (spawnedFrags == 0) 1f else -1f
                    f.active = true
                    f.isFragment = true
                    f.x = a.x; f.y = a.y + dir * 3.5f; f.z = a.z + dir * 2.2f
                    f.vx = a.vx + 12f
                    f.vy = a.vy + dir * 22f
                    f.vz = a.vz + (if (spawnedFrags == 0) 15f else -13f)
                    f.radiusM = a.radiusM * 0.42f
                    f.hp = 1
                    f.composition = a.composition
                    f.rotRad = a.rotRad
                    f.spinRate = 3.4f
                    spawnedFrags++
                    if (spawnedFrags >= 2) break
                }
            }
        }
    }

    private fun rebuildBasis() {
        val cy = cos(yawRad); val sy = sin(yawRad)
        val cp = cos(pitchRad); val sp = sin(pitchRad)
        val cr = cos(rollRad); val sr = sin(rollRad)

        fwdX = cy * cp
        fwdY = sy * cp
        fwdZ = sp

        val rx0 = sy
        val ry0 = -cy
        val rz0 = 0f

        val ux0 = -cy * sp
        val uy0 = -sy * sp
        val uz0 = cp

        rightX = rx0 * cr + ux0 * sr
        rightY = ry0 * cr + uy0 * sr
        rightZ = rz0 * cr + uz0 * sr

        upX = ux0 * cr - rx0 * sr
        upY = uy0 * cr - ry0 * sr
        upZ = uz0 * cr - rz0 * sr
    }

    private fun computeSafeFlyAroundGuidanceTarget(outTgt3: FloatArray) {
        val portX = activeDockPortX()
        val portY = activeDockPortY()
        val portZ = activeDockPortZ()
        if (isCapsuleDockingWithShuttle) {
            val horizErr = hypot(posX - portX, posY - portY)
            if (horizErr > 4.5f && posZ < portZ + 4.0f) {
                outTgt3[0] = portX
                outTgt3[1] = portY
                outTgt3[2] = portZ + 6.5f
                activeFlyAroundStage = "BAY HOVER ALIGN"
            } else {
                outTgt3[0] = portX
                outTgt3[1] = portY
                outTgt3[2] = portZ
                activeFlyAroundStage = "V-BAR FINAL"
            }
            return
        }
        val rYZ = hypot(posY, posZ - PMA2_PORT_Z)
        if (posX < PMA2_PORT_X + 4.0f) {
            if (rYZ < 58.0f) {
                val invR = if (rYZ > 0.5f) (1.0f / rYZ) else 0f
                val uY = if (rYZ > 0.5f) posY * invR else 0f
                val uZ = if (rYZ > 0.5f) (posZ - PMA2_PORT_Z) * invR else 1f
                outTgt3[0] = (posX + 12.0f).coerceIn(-10.0f, PMA2_PORT_X + 26.0f)
                outTgt3[1] = uY * 63.5f
                outTgt3[2] = PMA2_PORT_Z + uZ * 63.5f
                activeFlyAroundStage = "CLEAR TRUSS / SOLAR"
            } else {
                outTgt3[0] = PMA2_PORT_X + 28.0f
                outTgt3[1] = posY * 0.45f
                outTgt3[2] = PMA2_PORT_Z + (posZ - PMA2_PORT_Z) * 0.45f
                activeFlyAroundStage = "FLY-AROUND ARC"
            }
        } else if (lateralErrorM > 5.5f && posX < PMA2_PORT_X + 36.0f) {
            outTgt3[0] = PMA2_PORT_X + 24.0f
            outTgt3[1] = PMA2_PORT_Y
            outTgt3[2] = PMA2_PORT_Z
            activeFlyAroundStage = "CORRIDOR ALIGN"
        } else {
            outTgt3[0] = PMA2_PORT_X + 1.35f
            outTgt3[1] = PMA2_PORT_Y
            outTgt3[2] = PMA2_PORT_Z
            activeFlyAroundStage = "V-BAR FINAL"
        }
    }

    private fun pushCraftOutOfBox(
        minX: Float, maxX: Float,
        minY: Float, maxY: Float,
        minZ: Float, maxZ: Float,
        padR: Float,
    ) {
        val cx = posX.coerceIn(minX, maxX)
        val cy = posY.coerceIn(minY, maxY)
        val cz = posZ.coerceIn(minZ, maxZ)
        val dx = posX - cx
        val dy = posY - cy
        val dz = posZ - cz
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 >= padR * padR) return

        var nx = 0f; var ny = 0f; var nz = 0f; var pen = 0f
        if (d2 > 1e-6f) {
            val d = sqrt(d2)
            nx = dx / d; ny = dy / d; nz = dz / d
            pen = padR - d
        } else {
            val dMinX = posX - minX; val dMaxX = maxX - posX
            val dMinY = posY - minY; val dMaxY = maxY - posY
            val dMinZ = posZ - minZ; val dMaxZ = maxZ - posZ
            var best = dMinX; nx = -1f; ny = 0f; nz = 0f
            if (dMaxX < best) { best = dMaxX; nx = 1f; ny = 0f; nz = 0f }
            if (dMinY < best) { best = dMinY; nx = 0f; ny = -1f; nz = 0f }
            if (dMaxY < best) { best = dMaxY; nx = 0f; ny = 1f; nz = 0f }
            if (dMinZ < best) { best = dMinZ; nx = 0f; ny = 0f; nz = -1f }
            if (dMaxZ < best) { best = dMaxZ; nx = 0f; ny = 0f; nz = 1f }
            pen = best + padR
        }
        posX += nx * pen
        posY += ny * pen
        posZ += nz * pen
        val vn = velX * nx + velY * ny + velZ * nz
        if (vn < 0f) {
            velX -= 1.32f * vn * nx
            velY -= 1.32f * vn * ny
            velZ -= 1.32f * vn * nz
        }
    }

    private fun resolveIssStructuralCollisions() {
        val insideDockThroat = hypot(posY - PMA2_PORT_Y, posZ - PMA2_PORT_Z) <= 2.35f && posX >= 21.8f
        for (pass in 0 until 2) {
            // Pressurized hab/lab spine leaving PMA-2 capture nose throat unobstructed for flush docking
            if (!insideDockThroat) {
                pushCraftOutOfBox(-24.5f, 22.15f, -2.35f, 2.35f, -1.75f, 3.25f, 2.15f)
            }
            // Columbus Starboard (+Y) & Kibo Port (-Y + Exposed Facility)
            pushCraftOutOfBox(15.2f, 19.8f, 2.2f, 9.8f, -1.2f, 3.2f, 2.05f)
            pushCraftOutOfBox(15.2f, 19.8f, -19.2f, -2.2f, -1.2f, 3.2f, 2.05f)
            // Quest Airlock & Nadir Cupola Observation Dome
            pushCraftOutOfBox(0.8f, 4.2f, 2.2f, 6.4f, -1.0f, 2.1f, 1.85f)
            pushCraftOutOfBox(2.2f, 5.8f, -4.8f, -1.2f, -6.5f, -1.4f, 1.85f)
            // 109 m Integrated Truss Backbone (-54.5 .. +54.5 m)
            pushCraftOutOfBox(-1.6f, 1.6f, -54.5f, 54.5f, -1.6f, 1.6f, 2.15f)
            // 4 Twin Solar Array Wing Corridors (Port Outer, Port Inner, Starboard Inner, Starboard Outer)
            pushCraftOutOfBox(-32.2f, 32.2f, -52.6f, -43.4f, -2.6f, 2.6f, 1.95f)
            pushCraftOutOfBox(-32.2f, 32.2f, -40.6f, -31.4f, -2.6f, 2.6f, 1.95f)
            pushCraftOutOfBox(-32.2f, 32.2f, 31.4f, 40.6f, -2.6f, 2.6f, 1.95f)
            pushCraftOutOfBox(-32.2f, 32.2f, 43.4f, 52.6f, -2.6f, 2.6f, 1.95f)
            // Thermal Radiators & Zvezda Twin Solar Wings
            pushCraftOutOfBox(-18.2f, -1.8f, -18.4f, -8.2f, 1.2f, 4.5f, 1.85f)
            pushCraftOutOfBox(-18.2f, -1.8f, 8.2f, 18.4f, 1.2f, 4.5f, 1.85f)
            pushCraftOutOfBox(-21.2f, -13.8f, -14.2f, -2.0f, -1.2f, 1.4f, 1.75f)
            pushCraftOutOfBox(-21.2f, -13.8f, 2.0f, 14.2f, -1.2f, 1.4f, 1.75f)
            // PMA-2 Shoulder Collar (only outside the docking throat)
            if (!insideDockThroat) {
                pushCraftOutOfBox(22.0f, PMA2_PORT_X - 0.2f, -1.45f, 1.45f, -0.25f, 2.65f, 1.55f)
            }
            // Active Multiplayer Peer Spacecraft Capsule Collisions ("SPACE")
            val minPeerSep = 3.8f
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("SPACE")) {
                val dxP = posX - peer.x
                val dyP = posY - peer.y
                val dzP = posZ - peer.z
                val d2P = dxP * dxP + dyP * dyP + dzP * dzP
                if (d2P < minPeerSep * minPeerSep && d2P > 1e-5f) {
                    val dP = sqrt(d2P)
                    val nx = dxP / dP; val ny = dyP / dP; val nz = dzP / dP
                    val pen = minPeerSep - dP
                    posX += nx * pen; posY += ny * pen; posZ += nz * pen
                    val vn = velX * nx + velY * ny + velZ * nz
                    if (vn < 0f) {
                        velX -= 1.32f * vn * nx
                        velY -= 1.32f * vn * ny
                        velZ -= 1.32f * vn * nz
                    }
                }
            }
        }
    }

    fun stepOrbitalPhysics(dtRaw: Float) = synchronized(renderSyncLock) {
        stepOrbitalPhysicsLocked(dtRaw)
    }

    private fun stepOrbitalPhysicsLocked(dtRaw: Float) {
        val dt = dtRaw.coerceIn(0.002f, 0.050f)
        simTimeSec += dt
        orbitPhaseRad = (orbitPhaseRad + MEAN_MOTION_RAD_S * 4.2f * dt) % (2f * PI.toFloat())
        // Continuous axial rotation of Earth (~1 full 360 deg planetary revolution every ~36s at 1x, or 4x faster in Fast Spin!)
        earthSpinLonRad = (earthSpinLonRad + 0.175f * earthSpinSpeedMultiplier * dt) % (2f * PI.toFloat())
        val subLonDeg = -(earthSpinLonRad * 180f / PI.toFloat())
        val subLatDeg = sin(orbitPhaseRad) * 51.6f
        subOrbitalContinentLabel = SevenContinentsSphericalCatalog.activeContinentAtSubOrbitalLon(subLonDeg, subLatDeg)

        sunElevationOnOrbitDeg = (sin(orbitPhaseRad + PI.toFloat() * 0.35f) * 68.0f)
        inOrbitalNight = sunElevationOnOrbitDeg < -8.0f

        // Phasers / Photon Cannons are strictly exclusive to ASTEROID_PHOTON_RACE (disabled 100% in ISS Orbital section!)
        if (simMode != SpaceSimMode.ASTEROID_PHOTON_RACE) {
            photonTriggerHeld = false
            photonAutoFireLatched = false
            for (b in photonBolts) b.active = false
        } else {
            if (photonCooldownSec > 0f) photonCooldownSec -= dt
            if ((photonTriggerHeld || photonAutoFireLatched) && photonCooldownSec <= 0f) {
                firePhotonCannonPair()
                photonCooldownSec = 0.105f
            }
        }
        for (b in photonBolts) {
            if (!b.active) continue
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.z += b.vz * dt
            b.lifeSec -= dt
            if (b.lifeSec <= 0f) {
                b.active = false
                continue
            }
            if (simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) {
                for (i in asteroids.indices) {
                    val a = asteroids[i]
                    if (!a.active) continue
                    val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
                    val hitR = a.radiusM + 3.2f
                    if (dx * dx + dy * dy + dz * dz <= hitR * hitR) {
                        b.active = false
                        a.hp -= 1
                        if (a.hp <= 0) {
                            spawnExplosionAndFragments(a)
                            if (a.isFragment) {
                                a.active = false
                            } else {
                                respawnAsteroidAhead(a, posX + 820f + (i * 19f), (simTimeSec * 100f).toInt() + i * 31)
                            }
                        }
                        break
                    }
                }
            }
        }
        for (ex in explosions) {
            if (!ex.active) continue
            ex.ageSec += dt
            if (ex.ageSec >= 1.15f) ex.active = false
        }
        for (dp in debrisParticles) {
            if (!dp.active) continue
            dp.ageSec += dt
            if (dp.ageSec >= dp.maxLifeSec) {
                dp.active = false
                continue
            }
            val damp = 1.0f - min(0.45f, 0.38f * dt)
            dp.vx *= damp
            dp.vy *= damp
            dp.vz *= damp
            dp.x += dp.vx * dt
            dp.y += dp.vy * dt
            dp.z += dp.vz * dt
            dp.rotRad += dp.spinRate * dt
        }

        if (simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) {
            stepAsteroidPhotonRace(dt)
            publishSpaceMultiplayerState()
            return
        }
        if (simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && shuttlePhase != ShuttleReentryPhase.ISS_REDOCK_DEPART) {
            stepShuttleAtmosphericReentryAndLanding(dt)
            publishSpaceMultiplayerState()
            return
        }
        if (simMode == SpaceSimMode.LUNAR_COLONY_LANDING) {
            stepLunarColonyDescent(dt)
            publishSpaceMultiplayerState()
            return
        }

        val portX = activeDockPortX()
        val portY = activeDockPortY()
        val portZ = activeDockPortZ()
        val dxPort = portX - posX
        val dyPort = portY - posY
        val dzPort = portZ - posZ
        pma2RangeM = sqrt(dxPort * dxPort + dyPort * dyPort + dzPort * dzPort).coerceAtLeast(0.01f)
        lateralErrorM = hypot(dyPort, dzPort)

        if (undockSeparationTimerSec > 0f) {
            undockSeparationTimerSec = (undockSeparationTimerSec - dt).coerceAtLeast(0f)
            dockClampClosed01 = (dockClampClosed01 - dt * 1.4f).coerceAtLeast(0f)
            dockPortholeOpen01 = (dockPortholeOpen01 - dt * 2.0f).coerceAtLeast(0f)
            if (undockSeparationTimerSec == 0f && !dockedLatched) {
                if (!isCapsuleDockingWithShuttle && simMode == SpaceSimMode.ISS_ORBITAL_DOCKING) {
                    // Seamlessly proceed from ISS undocking -> Return to Waiting Space Shuttle Orbiter!
                    simMode = SpaceSimMode.SHUTTLE_REDOCK_REENTRY
                    activeScenarioName = "Return to Space Shuttle → Earth Atmospheric Descent"
                    shuttlePhase = ShuttleReentryPhase.ISS_REDOCK_DEPART
                    shuttleBayDoorsOpen01 = 1.0f
                    shuttleBayBerth01 = 0.0f
                    shuttleRedockedAtIss = false
                    shuttleAltitudeKm = 412.0f
                    shuttleMach = 22.8f
                    shuttleHeatC = 90.0f
                    shuttlePlasmaIntensity01 = 0.0f
                    posX = -56.0f
                    posY = -10.0f
                    posZ = 14.5f
                    velX = 0.85f; velY = 0.14f; velZ = -0.14f
                    yawRad = 0.17f; pitchRad = -0.16f; rollRad = 0f
                    dockingMissionPhase = IssDockingMissionPhase.RETURN_TO_SHUTTLE
                    autoDockAutopilot = autoFullDockSequence
                    rebuildBasis()
                    return
                } else {
                    dockingMissionPhase = IssDockingMissionPhase.APPROACH_RENDEZVOUS
                }
            }
        }

        // Smooth camera return-to-center when user releases look drag
        if (!lookDragActive) {
            val camDecay = exp(-2.6f * dt)
            lookYawOffsetRad *= camDecay
            lookPitchOffsetRad *= camDecay
            if (abs(lookYawOffsetRad) < 1e-3f) lookYawOffsetRad = 0f
            if (abs(lookPitchOffsetRad) < 1e-3f) lookPitchOffsetRad = 0f
        }

        val boostForwardActive = afterburnerHeld || issForwardBoostLatched
        if (dockedLatched) {
            if (isCapsuleDockingWithShuttle) {
                shuttleBayBerth01 = (shuttleBayBerth01 + 0.24f * dt).coerceAtMost(1.0f)
                val seatU = (shuttleBayBerth01 / 0.65f).coerceIn(0f, 1f)
                val smoothSeat = seatU * seatU * (3f - 2f * seatU)
                posX = SHUTTLE_DOCK_PORT_X
                posY = SHUTTLE_DOCK_PORT_Y
                posZ = SHUTTLE_DOCK_PORT_Z + (SHUTTLE_BAY_CRADLE_Z - SHUTTLE_DOCK_PORT_Z) * smoothSeat
                if (shuttleBayBerth01 > 0.72f) {
                    val doorCloseU = ((shuttleBayBerth01 - 0.72f) / 0.28f).coerceIn(0f, 1f)
                    shuttleBayDoorsOpen01 = (1.0f - doorCloseU).coerceIn(0f, 1f)
                } else {
                    shuttleBayDoorsOpen01 = 1.0f
                }
                velX = 0f; velY = 0f; velZ = 0f
                yawRad = 0f; pitchRad = 0f; rollRad = 0f
                yawRate = 0f; pitchRate = 0f; rollRate = 0f
                pma2RangeM = 0.0f
                lateralErrorM = 0.0f
                pma2ClosureMps = 0.0f
                rcsPlumeActivity01 = 0f
                dockingMissionPhase = if (shuttleBayBerth01 >= 0.99f) {
                    if (autoFullDockSequence) {
                        autoFullDockSequence = false
                        shuttleEntryCorridorAssist = true
                        startShuttlePlasmaReentryInterface()
                    }
                    IssDockingMissionPhase.PAYLOAD_DELIVERED
                } else {
                    IssDockingMissionPhase.TRANSFERRING_PAYLOAD
                }
                rebuildBasis()
                return
            }

            // Hold capsule flush with PMA-2 docking ring while playing sequential stages!
            posX = portX + 1.85f
            posY = portY
            posZ = portZ
            velX = 0f; velY = 0f; velZ = 0f
            yawRad = PI.toFloat(); pitchRad = 0f; rollRad = 0f
            yawRate = 0f; pitchRate = 0f; rollRate = 0f
            pma2RangeM = 0.0f
            lateralErrorM = 0.0f
            pma2ClosureMps = 0.0f
            rcsPlumeActivity01 = 0f

            dockStageTimerSec += dt
            when (dockingMissionPhase) {
                IssDockingMissionPhase.CLAMPING_HARD_MATE -> {
                    dockClampClosed01 = (dockStageTimerSec / 2.6f).coerceIn(0f, 1f)
                    dockPortholeOpen01 = 0f
                    if (dockStageTimerSec >= 2.6f) {
                        dockStageTimerSec = 0f
                        dockClampClosed01 = 1f
                        dockingMissionPhase = IssDockingMissionPhase.PORTHOLE_OPENING
                    }
                }
                IssDockingMissionPhase.PORTHOLE_OPENING -> {
                    dockClampClosed01 = 1f
                    dockPortholeOpen01 = (dockStageTimerSec / 2.4f).coerceIn(0f, 1f)
                    if (dockStageTimerSec >= 2.4f) {
                        dockStageTimerSec = 0f
                        dockPortholeOpen01 = 1f
                        if (autoFullDockSequence) {
                            payloadTransferActive = true
                            dockingMissionPhase = IssDockingMissionPhase.TRANSFERRING_PAYLOAD
                        } else {
                            dockingMissionPhase = IssDockingMissionPhase.HARD_DOCKED_READY
                        }
                    }
                }
                IssDockingMissionPhase.TRANSFERRING_PAYLOAD -> {
                    dockClampClosed01 = 1f
                    dockPortholeOpen01 = 1f
                    payloadTransferPct = (payloadTransferPct + 26.5f * dt).coerceAtMost(100.0f)
                    dockCargoProgress01 = (payloadTransferPct / 100.0f).coerceIn(0f, 1f)
                    if (payloadTransferPct >= 100.0f) {
                        payloadTransferActive = false
                        dockStageTimerSec = 0f
                        dockingMissionPhase = if (autoFullDockSequence) {
                            IssDockingMissionPhase.PORTHOLE_CLOSING
                        } else {
                            IssDockingMissionPhase.PAYLOAD_DELIVERED
                        }
                    }
                }
                IssDockingMissionPhase.PORTHOLE_CLOSING -> {
                    dockClampClosed01 = 1f
                    dockPortholeOpen01 = (1.0f - dockStageTimerSec / 2.4f).coerceIn(0f, 1f)
                    if (dockStageTimerSec >= 2.4f) {
                        dockPortholeOpen01 = 0f
                        dockStageTimerSec = 0f
                        commandIssUndockFromPma2()
                    }
                }
                IssDockingMissionPhase.HARD_DOCKED_READY -> {
                    dockClampClosed01 = 1f
                    dockPortholeOpen01 = 1f
                }
                IssDockingMissionPhase.PAYLOAD_DELIVERED -> {
                    dockClampClosed01 = 1f
                    dockPortholeOpen01 = 1f
                }
                else -> {
                    dockClampClosed01 = 0f
                    dockPortholeOpen01 = 0f
                    dockStageTimerSec = 0f
                    dockingMissionPhase = IssDockingMissionPhase.CLAMPING_HARD_MATE
                }
            }
            rebuildBasis()
            return
        }

        // Smooth low-pass control filtering on manual RCS inputs
        val spAlpha = (1.0f - exp(-10.0f * dt)).coerceIn(0.05f, 1.0f)
        smoothCmdFwd += (rcsTranslateFwd - smoothCmdFwd) * spAlpha
        smoothCmdRight += (rcsTranslateRight - smoothCmdRight) * spAlpha
        smoothCmdUp += (rcsTranslateUp - smoothCmdUp) * spAlpha
        smoothCmdYaw += (rcsYawInput - smoothCmdYaw) * spAlpha
        smoothCmdPitch += (rcsPitchInput - smoothCmdPitch) * spAlpha
        smoothCmdRoll += (rcsRollInput - smoothCmdRoll) * spAlpha

        var cmdFwd = smoothCmdFwd
        var cmdRight = smoothCmdRight
        var cmdUp = smoothCmdUp
        var cmdYaw = smoothCmdYaw
        var cmdPitch = smoothCmdPitch
        var cmdRoll = smoothCmdRoll

        if (alignPortAssistLatched && !autoDockAutopilot) {
            val targetYaw = atan2(dyPort, dxPort)
            var yawErr = targetYaw - yawRad
            while (yawErr > PI.toFloat()) yawErr -= 2f * PI.toFloat()
            while (yawErr < -PI.toFloat()) yawErr += 2f * PI.toFloat()
            val targetPitch = atan2(dzPort, hypot(dxPort, dyPort).coerceAtLeast(0.2f))
            val pitchErr = targetPitch - pitchRad
            cmdYaw = (cmdYaw + (yawErr * 2.1f - yawRate * 2.5f)).coerceIn(-1.2f, 1.2f)
            cmdPitch = (cmdPitch + (pitchErr * 2.1f - pitchRate * 2.5f)).coerceIn(-1.2f, 1.2f)
            cmdRoll = (-rollRad * 2.2f - rollRate * 2.4f).coerceIn(-1f, 1f)
        }

        if (boostForwardActive) {
            autoDockAutopilot = false
            cmdFwd = (cmdFwd + 1.35f).coerceIn(-1.2f, 1.95f)
        }
        if (retroBrakeHeld) {
            autoDockAutopilot = false
            val bodyVx = velX * fwdX + velY * fwdY + velZ * fwdZ
            val bodyVy = velX * rightX + velY * rightY + velZ * rightZ
            val bodyVz = velX * upX + velY * upY + velZ * upZ
            cmdFwd = (cmdFwd - (bodyVx * 2.4f).coerceIn(-1.35f, 1.35f)).coerceIn(-1.6f, 1.6f)
            cmdRight = (cmdRight - (bodyVy * 2.2f).coerceIn(-1.0f, 1.0f)).coerceIn(-1.4f, 1.4f)
            cmdUp = (cmdUp - (bodyVz * 2.2f).coerceIn(-1.0f, 1.0f)).coerceIn(-1.4f, 1.4f)
        }
        if (autoDockAutopilot) {
            computeSafeFlyAroundGuidanceTarget(flyGuidanceTmp3)
            val txG = flyGuidanceTmp3[0]
            val tyG = flyGuidanceTmp3[1]
            val tzG = flyGuidanceTmp3[2]
            val gdX = txG - posX
            val gdY = tyG - posY
            val gdZ = tzG - posZ
            val gDist = sqrt(gdX * gdX + gdY * gdY + gdZ * gdZ).coerceAtLeast(0.05f)

            val targetYaw = atan2(gdY, gdX)
            var yawErr = targetYaw - yawRad
            while (yawErr > PI.toFloat()) yawErr -= 2f * PI.toFloat()
            while (yawErr < -PI.toFloat()) yawErr += 2f * PI.toFloat()
            val targetPitch = atan2(gdZ, hypot(gdX, gdY).coerceAtLeast(0.2f))
            val pitchErr = targetPitch - pitchRad

            cmdYaw = (yawErr * 2.5f - yawRate * 2.8f).coerceIn(-1f, 1f)
            cmdPitch = (pitchErr * 2.5f - pitchRate * 2.8f).coerceIn(-1f, 1f)
            cmdRoll = (-rollRad * 2.2f - rollRate * 2.5f).coerceIn(-1f, 1f)

            val isFinalVBar = activeFlyAroundStage == "V-BAR FINAL"
            val desiredSpeed = if (isFinalVBar) {
                (0.32f + pma2RangeM * 0.032f).coerceIn(0.32f, 2.8f)
            } else {
                (1.1f + gDist * 0.045f).coerceIn(1.1f, 4.1f)
            }
            val ux = gdX / gDist
            val uy = gdY / gDist
            val uz = gdZ / gDist
            val errVx = ux * desiredSpeed - velX
            val errVy = uy * desiredSpeed - velY
            val errVz = uz * desiredSpeed - velZ

            cmdFwd = ((errVx * fwdX + errVy * fwdY + errVz * fwdZ) * 2.2f).coerceIn(-1f, 1f)
            cmdRight = ((errVx * rightX + errVy * rightY + errVz * rightZ) * 2.4f).coerceIn(-1f, 1f)
            cmdUp = ((errVx * upX + errVy * upY + errVz * upZ) * 2.4f).coerceIn(-1f, 1f)
        }

        val cadCraft = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.SPACE_SIM,
        )
        val cadRotScale = if (cadCraft != null) {
            (14000.0f / (cadCraft.ixx + cadCraft.iyy + cadCraft.izz + 4500.0f)).coerceIn(0.48f, 1.85f)
        } else 1.0f
        val cadRcsScale = if (cadCraft != null) {
            (4800.0f / cadCraft.massKg.coerceIn(350.0f, 38000.0f)).coerceIn(0.45f, 2.15f)
        } else 1.0f

        val rotAuth = 0.85f * cadRotScale
        yawRate += cmdYaw * rotAuth * dt
        pitchRate += cmdPitch * rotAuth * dt
        rollRate += cmdRoll * rotAuth * dt
        if (sasAttitudeHold) {
            if (abs(cmdYaw) < 0.05f) yawRate *= (1f - 3.4f * dt).coerceAtLeast(0f)
            if (abs(cmdPitch) < 0.05f) pitchRate *= (1f - 3.4f * dt).coerceAtLeast(0f)
            if (abs(cmdRoll) < 0.05f) rollRate *= (1f - 3.8f * dt).coerceAtLeast(0f)
        }
        yawRad += yawRate * dt
        pitchRad = (pitchRad + pitchRate * dt).coerceIn(-1.42f, 1.42f)
        rollRad += rollRate * dt
        rebuildBasis()

        val baseRcsAccel = (if (boostForwardActive) 2.55f else 0.92f) * cadRcsScale
        val rcsAccel = if (rcsPropellantKg > 0.05f) baseRcsAccel else (if (boostForwardActive) 1.45f * cadRcsScale else 0.0f)
        val axRcs = (fwdX * cmdFwd + rightX * cmdRight + upX * cmdUp) * rcsAccel
        val ayRcs = (fwdY * cmdFwd + rightY * cmdRight + upY * cmdUp) * rcsAccel
        val azRcs = (fwdZ * cmdFwd + rightZ * cmdRight + upZ * cmdUp) * rcsAccel

        lastRcsCmdFwd = cmdFwd
        lastRcsCmdRight = cmdRight
        lastRcsCmdUp = cmdUp
        val thrustMag = (abs(cmdFwd) + abs(cmdRight) + abs(cmdUp) + 0.4f * (abs(cmdYaw) + abs(cmdPitch) + abs(cmdRoll)))
            .coerceIn(0f, 1.6f)
        rcsPlumeActivity01 = thrustMag.coerceIn(0f, 1f)
        if (thrustMag > 0.04f) {
            rcsPropellantKg = (rcsPropellantKg - thrustMag * 0.018f * dt).coerceAtLeast(0f)
        }

        val n = MEAN_MOTION_RAD_S
        val axCw = 2.0f * n * velZ + axRcs
        val ayCw = -n * n * posY + ayRcs
        val azCw = 3.0f * n * n * posZ - 2.0f * n * velX + azRcs

        velX += axCw * dt
        velY += ayCw * dt
        velZ += azCw * dt
        posX += velX * dt
        posY += velY * dt
        posZ += velZ * dt

        if (softCaptureTimerSec <= 0f && !isCapsuleDockingWithShuttle) {
            resolveIssStructuralCollisions()
        }

        val ndx = portX - posX
        val ndy = portY - posY
        val ndz = portZ - posZ
        pma2RangeM = sqrt(ndx * ndx + ndy * ndy + ndz * ndz).coerceAtLeast(0.01f)
        lateralErrorM = if (isCapsuleDockingWithShuttle) hypot(ndx, ndy) else hypot(ndy, ndz)
        pma2ClosureMps = -((velX * (-ndx) + velY * (-ndy) + velZ * (-ndz)) / pma2RangeM)

        if (softCaptureTimerSec > 0f) {
            softCaptureTimerSec = (softCaptureTimerSec - dt).coerceAtLeast(0f)
            val tgtCaptureX = if (isCapsuleDockingWithShuttle) portX else (portX + 1.85f)
            posX += (tgtCaptureX - posX) * min(1f, 3.8f * dt)
            posY += (portY - posY) * min(1f, 5.2f * dt)
            posZ += (portZ - posZ) * min(1f, 5.2f * dt)
            dockingMissionPhase = IssDockingMissionPhase.SOFT_CAPTURE_LATCHING
            if (softCaptureTimerSec == 0f) {
                if (!dockedLatched) audioJustHardDocked = true
                dockedLatched = true
                if (simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY) {
                    shuttleRedockedAtIss = true
                    shuttleBayBerth01 = 0.0f
                }
                autoDockAutopilot = false
                issForwardBoostLatched = false
                afterburnerHeld = false
                retroBrakeHeld = false
                dockStageTimerSec = 0f
                dockClampClosed01 = 0f
                dockPortholeOpen01 = 0f
                dockingMissionPhase = IssDockingMissionPhase.CLAMPING_HARD_MATE
                velX = 0f; velY = 0f; velZ = 0f
            }
        } else if (undockSeparationTimerSec <= 0.01f &&
            pma2RangeM <= (if (isCapsuleDockingWithShuttle) 4.2f else 2.55f) &&
            lateralErrorM <= (if (isCapsuleDockingWithShuttle) 3.0f else 1.75f) &&
            abs(pma2ClosureMps) <= 2.8f
        ) {
            // Physical ring contact initiates Stage 1 (Soft Capture) for a visible 2.4s before clamping!
            softCaptureTimerSec = 2.4f
            dockStageTimerSec = 0f
            dockingMissionPhase = IssDockingMissionPhase.SOFT_CAPTURE_LATCHING
            velX = 0f; velY = 0f; velZ = 0f
        } else if (undockSeparationTimerSec <= 0f) {
            dockingMissionPhase = if (pma2RangeM <= 38.0f && lateralErrorM <= 4.5f) {
                IssDockingMissionPhase.ALIGNMENT_CORRIDOR
            } else if (isCapsuleDockingWithShuttle) {
                IssDockingMissionPhase.RETURN_TO_SHUTTLE
            } else {
                IssDockingMissionPhase.APPROACH_RENDEZVOUS
            }
        }
        publishSpaceMultiplayerState()
    }

    private fun stepShuttleAtmosphericReentryAndLanding(dt: Float) {
        when (shuttlePhase) {
            ShuttleReentryPhase.PLASMA_REENTRY -> {
                // Stage 131: Real Atmospheric Entry Declination Corridor (-8.0°..-3.0° safe; > -2.8° skip-off spin; < -8.6° thermal burn-up!)
                if (shuttleReentryOutcome == ShuttleReentryOutcome.SKIPPED_TO_SPACE) {
                    shuttleSkipOffSpinRate = (shuttleSkipOffSpinRate + 1.4f * dt).coerceAtMost(3.4f)
                    rollRad = (rollRad + shuttleSkipOffSpinRate * dt) % (2.0f * PI.toFloat())
                    yawRad = (yawRad + shuttleSkipOffSpinRate * 0.52f * dt) % (2.0f * PI.toFloat())
                    pitchRad = (pitchRad + 0.16f * dt).coerceAtMost(0.55f)
                    shuttleAltitudeKm = (shuttleAltitudeKm + 3.2f * dt).coerceAtMost(195.0f)
                    shuttlePlasmaIntensity01 = (shuttlePlasmaIntensity01 - 0.6f * dt).coerceAtLeast(0.0f)
                    shuttleHeatC = (shuttleHeatC - 110f * dt).coerceAtLeast(120f)
                    rebuildBasis()
                    posZ = (posZ + 45f * dt).coerceAtMost(960f)
                    rcsPlumeActivity01 = 0f
                    return
                }
                if (shuttleReentryOutcome == ShuttleReentryOutcome.BURNED_UP) {
                    rollRad = (rollRad + 2.8f * dt) % (2.0f * PI.toFloat())
                    pitchRad = (pitchRad - 0.35f * dt).coerceAtLeast(-0.62f)
                    shuttlePlasmaIntensity01 = 1.0f
                    shuttleHeatC = 2250f
                    rebuildBasis()
                    rcsPlumeActivity01 = 0.9f
                    return
                }

                val steerYaw = (rcsYawInput - rcsTranslateRight * 0.85f).coerceIn(-1f, 1f)
                val steerPitch = (rcsPitchInput + rcsTranslateUp * 0.85f).coerceIn(-1f, 1f)
                // Pitching UP raises declination toward 0° (shallow/skip-off); pitching DOWN steepens toward -15° (burn-up)
                val declDelta = steerPitch * 5.6f * dt
                val autoTrim = if (shuttleEntryCorridorAssist) {
                    (-5.4f - shuttleEntryDeclinationDeg) * 2.4f * dt
                } else {
                    // Subtle atmospheric pitch-up buoyancy near upper edge & gravity nose-drop when steep
                    val atmBuoyancy = if (shuttleEntryDeclinationDeg > -3.2f) 0.55f * dt else if (shuttleEntryDeclinationDeg < -8.2f) -0.58f * dt else 0f
                    atmBuoyancy
                }
                shuttleEntryDeclinationDeg = (shuttleEntryDeclinationDeg + declDelta + autoTrim).coerceIn(-15.5f, 3.0f)

                val airbrakeActive = retroBrakeHeld || shuttleAirbrakeLatched
                val diveBoost = if (afterburnerHeld || issForwardBoostLatched) 1.38f else 1.0f
                val airbrakeMul = if (airbrakeActive) 0.78f else 1.0f

                // Too shallow (> -2.8°): atmospheric lift bounces Shuttle back UP & introduces destabilizing spin!
                val isTooShallow = shuttleEntryDeclinationDeg > -2.8f
                val isTooSteep = shuttleEntryDeclinationDeg < -8.6f
                val descentKmPerSec = if (isTooShallow) {
                    val bounce = ((shuttleEntryDeclinationDeg + 2.8f) / 3.0f).coerceIn(0.15f, 2.2f)
                    -4.6f * bounce
                } else {
                    val steepMag = (-shuttleEntryDeclinationDeg / 5.4f).coerceIn(0.45f, 2.65f)
                    (3.8f * steepMag * diveBoost * airbrakeMul).coerceIn(1.8f, 12.5f)
                }
                shuttleAltitudeKm = (shuttleAltitudeKm - descentKmPerSec * dt).coerceIn(12.0f, 142.0f)

                val u = ((126f - shuttleAltitudeKm) / (126f - 12f)).coerceIn(0f, 1f)
                shuttleMach = (22.4f * (1f - u * 0.89f) * airbrakeMul).coerceIn(1.6f, 22.8f)

                // Thermodynamic stagnation heat-flux solver: smooth ramp from vacuum (>116 km) to peak 75..55 km, fade <24 km
                val entryRamp = ((126f - shuttleAltitudeKm) / 14f).coerceIn(0f, 1f)
                val lowerFade = ((shuttleAltitudeKm - 12f) / 14f).coerceIn(0f, 1f)
                val peakEnvelope = (entryRamp * lowerFade * (0.28f + 0.72f * sin(u * PI.toFloat()).coerceIn(0f, 1f))).coerceIn(0f, 1f)
                val nominalTargetHeat = 140f + 1420f * peakEnvelope * (if (airbrakeActive) 0.90f else 1.0f)
                val steepExcess = (-8.6f - shuttleEntryDeclinationDeg).coerceAtLeast(0f)
                val steepHeatBoost = steepExcess * steepExcess * 52.0f * (0.45f + 0.55f * peakEnvelope)
                val targetHeat = (nominalTargetHeat + steepHeatBoost).coerceIn(120f, 2450f)
                val heatRate = if (isTooSteep) 1.45f else 0.72f
                shuttleHeatC += (targetHeat - shuttleHeatC) * min(1f, heatRate * dt)
                if (isTooSteep) {
                    shuttleHeatC += (steepExcess * 58.0f * dt)
                }
                val plasmaBand = if (shuttleAltitudeKm > 116f) {
                    0.04f * ((126f - shuttleAltitudeKm) / 10f).coerceIn(0f, 1f)
                } else {
                    val altPeak = (1f - abs(shuttleAltitudeKm - 65f) / 52f).coerceIn(0f, 1f)
                    val fadeLow = if (shuttleAltitudeKm < 24f) ((shuttleAltitudeKm - 12f) / 12f).coerceIn(0f, 1f) else 1f
                    (0.06f + 0.92f * altPeak * fadeLow)
                }
                shuttlePlasmaIntensity01 = (
                    (plasmaBand + (steepExcess * 0.08f)) * (if (isTooShallow) 0.45f else 1.0f)
                ).coerceIn(0f, 1f)

                if (isTooShallow) {
                    shuttleSkipOffSpinRate = (shuttleSkipOffSpinRate + 0.65f * dt).coerceAtMost(2.2f)
                } else {
                    shuttleSkipOffSpinRate = (shuttleSkipOffSpinRate - 1.4f * dt).coerceAtLeast(0f)
                }

                yawRad = (yawRad + (steerYaw * 0.75f + shuttleSkipOffSpinRate * 0.35f) * dt - yawRad * 1.4f * dt).coerceIn(-0.62f, 0.62f)
                val targetVisualPitch = (shuttleEntryDeclinationDeg * (PI.toFloat() / 180f) * 2.2f).coerceIn(-0.48f, 0.32f)
                pitchRad += (targetVisualPitch - pitchRad) * min(1f, 5.2f * dt)
                rollRad += ((-steerYaw * 0.78f + sin(simTimeSec * 4.5f) * shuttleSkipOffSpinRate * 0.65f) - rollRad) * min(1f, 5.0f * dt)
                rebuildBasis()
                velX = 165f; velY = -sin(rollRad) * 32f; velZ = -descentKmPerSec * 3.5f
                posX += velX * dt; posY = (posY + velY * dt).coerceIn(-180f, 180f); posZ = 220f + (1f - u) * 520f
                rcsPlumeActivity01 = shuttlePlasmaIntensity01 * 0.85f

                // Terminal corridor checks: Skip-off into space, Burn-up thermal overload, or Safe Final Approach!
                if (shuttleAltitudeKm >= 136.0f && isTooShallow) {
                    shuttleReentryOutcome = ShuttleReentryOutcome.SKIPPED_TO_SPACE
                } else if (shuttleHeatC >= 2200.0f) {
                    shuttleReentryOutcome = ShuttleReentryOutcome.BURNED_UP
                } else if (shuttleAltitudeKm <= 12.2f) {
                    enterShuttleRunwayFinalApproach()
                }
            }
            ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> {
                // Aerodynamic delta-wing glider approach onto Shuttle Landing Facility RWY 15 (X = 0..1400m, Y = 0, Z = 0)
                val distToThreshold = -posX
                val steerYaw = (rcsYawInput - rcsTranslateRight * 0.9f).coerceIn(-1f, 1f)
                val steerPitch = (rcsPitchInput + rcsTranslateUp * 0.9f).coerceIn(-1f, 1f)
                val airbrakeOn = retroBrakeHeld || shuttleAirbrakeLatched
                if (!shuttleTouchdownDone) {
                    // Auto-deploy main landing gear below 85m AGL
                    if (posZ <= 85f) shuttleGearDeployed = true
                    val airbrake = if (airbrakeOn) 18.5f else 0f
                    val thrust = if (afterburnerHeld || issForwardBoostLatched) 14.0f else 0f
                    val targetAirspeed = (84f - (1f - (posZ / 188f).coerceIn(0f, 1f)) * 22f + rcsTranslateFwd * 16f).coerceIn(54f, 114f)
                    shuttleRunwaySpeedMps += ((targetAirspeed - shuttleRunwaySpeedMps) * 1.15f + (thrust - airbrake)) * dt
                    shuttleRunwaySpeedMps = shuttleRunwaySpeedMps.coerceIn(50f, 128f)

                    // Gentle glide-slope stabilization while remaining responsive to pilot flare & alignment!
                    val desiredPitch = if (posZ < 26f && posX > -260f) 0.06f else -0.115f
                    yawRad = (yawRad + steerYaw * 0.82f * dt - yawRad * 1.15f * dt).coerceIn(-0.42f, 0.42f)
                    pitchRad = (pitchRad + steerPitch * 0.88f * dt + (desiredPitch - pitchRad) * 1.45f * dt).coerceIn(-0.34f, 0.24f)
                    rollRad += ((-steerYaw * 0.56f) - rollRad) * min(1f, 5.5f * dt)
                    rebuildBasis()

                    velX = fwdX * shuttleRunwaySpeedMps
                    velY = fwdY * shuttleRunwaySpeedMps + rcsTranslateRight * (-12f)
                    // Lifting-body glide sink rate: positive pitch flares sink smoothly near runway!
                    val sinkMps = (-(shuttleRunwaySpeedMps * 0.145f) + pitchRad * shuttleRunwaySpeedMps * 0.92f).coerceIn(-20f, 14f)
                    velZ = sinkMps
                    posX += velX * dt
                    posY = (posY + velY * dt).coerceIn(-220f, 220f)
                    posZ = (posZ + velZ * dt).coerceAtLeast(0f)
                    shuttleAltitudeKm = posZ / 1000f
                    shuttleMach = (shuttleRunwaySpeedMps / 340.3f).coerceIn(0f, 1.2f)
                    shuttleHeatC = (shuttleHeatC + (32f - shuttleHeatC) * min(1f, 0.8f * dt))
                    rcsPlumeActivity01 = if (afterburnerHeld || issForwardBoostLatched) 0.72f else 0.12f

                    // Touchdown check! (Matches full-scale straight-wing Shuttle landing gear clearance = 4.55m)
                    if (posZ <= 4.55f) {
                        posZ = 4.35f
                        velZ = 0f
                        pitchRad = 0.02f; rollRad = 0f
                        shuttleGearDeployed = true
                        shuttleTouchdownDone = true
                        audioJustHardDocked = true
                    } else if (distToThreshold < -1450f) {
                        // Overshot runway — cleanly loop back to short final so player always gets a crisp landing!
                        enterShuttleRunwayFinalApproach()
                    }
                } else {
                    // Runway deceleration rollout with drag chute & wheel brakes
                    val brakeDecel = if (airbrakeOn) 30.0f else 16.5f
                    shuttleRunwaySpeedMps = (shuttleRunwaySpeedMps - brakeDecel * dt).coerceAtLeast(0f)
                    yawRad = (yawRad + steerYaw * 0.35f * dt - yawRad * 2.5f * dt).coerceIn(-0.22f, 0.22f)
                    pitchRad += (0.0f - pitchRad) * min(1f, 4.5f * dt)
                    rollRad += (0.0f - rollRad) * min(1f, 6.0f * dt)
                    rebuildBasis()
                    posX += shuttleRunwaySpeedMps * dt
                    posY = (posY + (0f - posY) * min(1f, 0.8f * dt)).coerceIn(-28f, 28f)
                    posZ = 4.35f
                    velX = shuttleRunwaySpeedMps; velY = 0f; velZ = 0f
                    shuttleAltitudeKm = 0f
                    shuttleMach = shuttleRunwaySpeedMps / 340.3f
                    rcsPlumeActivity01 = 0f
                    if (shuttleRunwaySpeedMps <= 0.6f) {
                        shuttleRunwaySpeedMps = 0f
                        shuttlePhase = ShuttleReentryPhase.WHEEL_STOP_LANDED
                    }
                }
            }
            ShuttleReentryPhase.WHEEL_STOP_LANDED -> {
                velX = 0f; velY = 0f; velZ = 0f
                posZ = 4.35f
                pitchRad = 0f; rollRad = 0f
                rcsPlumeActivity01 = 0f
                rebuildBasis()
            }
            ShuttleReentryPhase.ISS_REDOCK_DEPART -> Unit
        }
    }

    private fun stepLunarColonyDescent(dt: Float) {
        if (lunarTouchdownDone) {
            velX = 0f; velY = 0f; velZ = 0f
            pitchRad += (0f - pitchRad) * min(1f, 4f * dt)
            rollRad += (0f - rollRad) * min(1f, 4f * dt)
            rcsPlumeActivity01 = 0f
            lunarVerticalSpeedMps = 0f
            lunarHorizontalSpeedMps = 0f
            lunarPhase = LunarLandingPhase.COLONY_TOUCHDOWN
            rebuildBasis()
            return
        }
        val groundZ = lunarSurfaceHeightAt(posX, posY)
        lunarAltitudeAglM = (posZ - groundZ - 2.4f).coerceAtLeast(0f)
        lunarPadRangeM = hypot(posX, posY)
        lunarPhase = if (lunarPadRangeM <= 65f && lunarAltitudeAglM <= 55f) {
            LunarLandingPhase.FINAL_PAD_HOVER
        } else {
            LunarLandingPhase.ORBITAL_DESCENT
        }

        // Authentic 1/6G Lunar Gravity (`1.62 m/s²` along -Z) + Modern Shuttle Hover/Descent Methalox Thrusters!
        val lunarG = 1.62f
        var hoverThrust = 0.0f
        var latCmdX = rcsTranslateFwd * 5.8f
        var latCmdY = -rcsTranslateRight * 5.8f
        val mainHoverBoost = if (afterburnerHeld || issForwardBoostLatched) 5.6f else 0.0f
        val retroKillVel = retroBrakeHeld

        if (lunarAutoHoverAssist) {
            // Smooth powered descent guidance onto Tranquility Landing Pad Alpha (0, 0, 0)
            val dxPad = 0f - posX
            val dyPad = 0f - posY
            val distPad = hypot(dxPad, dyPad).coerceAtLeast(0.01f)
            val desHorizSpd = (distPad * 0.22f).coerceIn(0f, 16.5f)
            val desVx = (dxPad / distPad) * desHorizSpd
            val desVy = (dyPad / distPad) * desHorizSpd
            latCmdX = ((desVx - velX) * 1.45f).coerceIn(-6.5f, 6.5f)
            latCmdY = ((desVy - velY) * 1.45f).coerceIn(-6.5f, 6.5f)
            val desVz = when {
                distPad > 22f && lunarAltitudeAglM < 42f -> 1.8f
                lunarAltitudeAglM > 45f -> -4.8f
                lunarAltitudeAglM > 14f -> -2.2f
                else -> -0.85f
            }
            hoverThrust = (lunarG + (desVz - velZ) * 2.2f).coerceIn(0f, 7.2f)
            val tgtYaw = if (distPad > 8f) atan2(dyPad, dxPad) else 0f
            var yErr = tgtYaw - yawRad
            while (yErr > PI.toFloat()) yErr -= 2f * PI.toFloat()
            while (yErr < -PI.toFloat()) yErr += 2f * PI.toFloat()
            yawRad += yErr * min(1f, 2.2f * dt)
            pitchRad += (0.04f - pitchRad) * min(1f, 3.5f * dt)
            rollRad += (0f - rollRad) * min(1f, 4.0f * dt)
        } else {
            // Manual 6-DOF Lunar Descent: Right Stick UP/DOWN or BOOST controls vertical hover thrust!
            val manualVert = (rcsTranslateUp * 4.4f + mainHoverBoost)
            hoverThrust = (if (manualVert > 0.1f) (lunarG + manualVert) else (lunarG * 0.52f + manualVert)).coerceIn(0f, 7.8f)
            if (retroKillVel) {
                latCmdX = (-velX * 1.6f).coerceIn(-6.0f, 6.0f)
                latCmdY = (-velY * 1.6f).coerceIn(-6.0f, 6.0f)
                hoverThrust = max(hoverThrust, (lunarG + (-velZ * 1.9f)).coerceIn(0f, 6.8f))
            }
            yawRad += rcsYawInput * 0.95f * dt
            pitchRad = (pitchRad + rcsPitchInput * 0.45f * dt + (-rcsTranslateFwd * 0.14f - pitchRad) * 2.4f * dt).coerceIn(-0.42f, 0.42f)
            rollRad = (rollRad + (-rcsTranslateRight * 0.22f - rollRad) * 3.0f * dt).coerceIn(-0.42f, 0.42f)
        }
        rebuildBasis()

        // Apply world-horizontal translation rotated by current yaw so controls match the Chase camera intuitively
        val cy = cos(yawRad); val sy = sin(yawRad)
        val ax = if (lunarAutoHoverAssist || retroKillVel) latCmdX else (cy * latCmdX - sy * latCmdY)
        val ay = if (lunarAutoHoverAssist || retroKillVel) latCmdY else (sy * latCmdX + cy * latCmdY)
        val az = hoverThrust - lunarG

        velX = (velX + ax * dt).coerceIn(-28f, 28f)
        velY = (velY + ay * dt).coerceIn(-28f, 28f)
        velZ = (velZ + az * dt).coerceIn(-18f, 14f)
        if (!lunarAutoHoverAssist && abs(rcsTranslateFwd) < 0.05f && abs(rcsTranslateRight) < 0.05f && sasAttitudeHold) {
            velX *= (1f - 0.35f * dt).coerceAtLeast(0f)
            velY *= (1f - 0.35f * dt).coerceAtLeast(0f)
        }
        posX = (posX + velX * dt).coerceIn(-480f, 480f)
        posY = (posY + velY * dt).coerceIn(-480f, 480f)
        posZ += velZ * dt

        val newGroundZ = lunarSurfaceHeightAt(posX, posY)
        lunarAltitudeAglM = (posZ - newGroundZ - 4.35f).coerceAtLeast(0f)
        lunarVerticalSpeedMps = velZ
        lunarHorizontalSpeedMps = hypot(velX, velY)
        lunarPadRangeM = hypot(posX, posY)
        val thrustNorm = (hoverThrust / 6.5f).coerceIn(0f, 1f)
        rcsPlumeActivity01 = thrustNorm
        if (hoverThrust > 0.2f) {
            rcsPropellantKg = (rcsPropellantKg - thrustNorm * 0.35f * dt).coerceAtLeast(0f)
        }

        if (posZ <= newGroundZ + 4.40f) {
            posZ = newGroundZ + 4.40f
            val touchSink = abs(velZ)
            val touchHoriz = hypot(velX, velY)
            // Soft landing or bouncy rebound if too fast!
            if (touchSink <= 4.8f && touchHoriz <= 6.5f) {
                lunarTouchdownDone = true
                lunarAutoHoverAssist = false
                lunarPhase = LunarLandingPhase.COLONY_TOUCHDOWN
                val padBonus = if (lunarPadRangeM <= 22f) 1000 else if (lunarPadRangeM <= 55f) 650 else 350
                val softBonus = ((5.0f - touchSink).coerceAtLeast(0f) * 140f).roundToInt()
                lunarTouchdownScore = padBonus + softBonus
                velX = 0f; velY = 0f; velZ = 0f
                audioJustHardDocked = true
            } else {
                // Strut rebound bounce with clear caution
                velZ = touchSink * 0.35f
                velX *= 0.45f
                velY *= 0.45f
            }
        }
    }

    private fun publishSpaceMultiplayerState() {
        SenviaMultiplayerNetEngine.publishLocalState(
            domain = "SPACE",
            x = posX, y = posY, z = posZ,
            yaw = yawRad, pitch = pitchRad, roll = rollRad,
            speed = sqrt(velX * velX + velY * velY + velZ * velZ),
            hpFrac = (shieldIntegrityPct / 100f).coerceIn(0f, 1f),
            firing = photonTriggerHeld || photonAutoFireLatched || photonBolts.any { it.active },
        )
    }

    private fun stepAsteroidPhotonRace(dt: Float) {
        val boostOn = afterburnerHeld || issForwardBoostLatched
        val targetSpeed = 115f + rcsTranslateFwd * 55f + (if (boostOn) 88f else 0f)
        raceSpeedMps += (targetSpeed.coerceIn(58f, 255f) - raceSpeedMps) * min(1f, 3.8f * dt)

        // Responsive starfighter steering along +X race corridor (`Y` = port/starboard, `Z` = zenith/nadir)
        val steerYaw = (rcsYawInput - rcsTranslateRight * 0.95f).coerceIn(-1.2f, 1.2f)
        val steerPitch = (rcsPitchInput + rcsTranslateUp * 0.95f).coerceIn(-1.2f, 1.2f)
        yawRad = (yawRad + steerYaw * 1.45f * dt - yawRad * 1.25f * dt).coerceIn(-0.72f, 0.72f)
        pitchRad = (pitchRad + steerPitch * 1.35f * dt - pitchRad * 1.25f * dt).coerceIn(-0.62f, 0.62f)
        val targetRoll = (-steerYaw * 0.58f).coerceIn(-0.75f, 0.75f)
        rollRad += (targetRoll - rollRad) * min(1f, 7.5f * dt)
        rebuildBasis()

        velX = fwdX * raceSpeedMps
        velY = fwdY * raceSpeedMps + rcsTranslateRight * (-38f)
        velZ = fwdZ * raceSpeedMps + rcsTranslateUp * 36f
        posX += velX * dt
        posY = (posY + velY * dt).coerceIn(-135f, 135f)
        posZ = (posZ + velZ * dt).coerceIn(-95f, 95f)
        rcsPlumeActivity01 = ((raceSpeedMps - 55f) / 170f).coerceIn(0.25f, 1f)

        // Advance Warp Race Gates & AI Rival Starfighter
        val gx = gateX[activeGateIndex]
        val gy = gateY[activeGateIndex]
        val gz = gateZ[activeGateIndex]
        if (posX >= gx - 4f) {
            val gateDist = hypot(posY - gy, posZ - gz)
            if (gateDist <= 38f) {
                raceScore += 500
                shieldIntegrityPct = (shieldIntegrityPct + 6).coerceAtMost(100)
            }
            // Recycle passed gate ahead of the pack for endless multi-lap racing!
            val prevLast = gateX[(activeGateIndex - 1 + RACE_GATE_COUNT) % RACE_GATE_COUNT]
            gateX[activeGateIndex] = max(posX, prevLast) + 165f
            activeGateIndex = (activeGateIndex + 1) % RACE_GATE_COUNT
            if (activeGateIndex == 0) raceLap++
        }

        rivalForwardOffsetM += (118f - raceSpeedMps) * 0.55f * dt
        rivalForwardOffsetM = rivalForwardOffsetM.coerceIn(-45f, 110f)
        val nextGy = gateY[activeGateIndex]
        val nextGz = gateZ[activeGateIndex]
        rivalLatY += (nextGy + sin(simTimeSec * 1.8f) * 9f - rivalLatY) * min(1f, 2.2f * dt)
        rivalLatZ += (nextGz + cos(simTimeSec * 1.5f) * 6f - rivalLatZ) * min(1f, 2.2f * dt)

        // Step 3D Asteroids & check hull graze / shield deflection
        for (i in asteroids.indices) {
            val a = asteroids[i]
            if (!a.active) continue
            a.x += a.vx * dt
            a.y += a.vy * dt
            a.z += a.vz * dt
            a.rotRad += a.spinRate * dt

            val dx = a.x - posX; val dy = a.y - posY; val dz = a.z - posZ
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist < a.radiusM + 3.4f) {
                shieldIntegrityPct = (shieldIntegrityPct - 14).coerceAtLeast(12)
                raceSpeedMps = (raceSpeedMps * 0.72f).coerceAtLeast(52f)
                spawnExplosionAndFragments(a)
                if (a.isFragment) a.active = false else respawnAsteroidAhead(a, posX + 860f, i * 53 + 7)
                continue
            }
            if (a.x < posX - 35f) {
                if (a.isFragment) {
                    a.active = false
                } else {
                    respawnAsteroidAhead(a, posX + 780f + (i % 9) * 34f, (posX.toInt() + i * 41))
                }
            }
        }
    }

    fun projectLvlhPoint(
        wx: Float, wy: Float, wz: Float,
        camX: Float, camY: Float, camZ: Float,
        cFwdX: Float, cFwdY: Float, cFwdZ: Float,
        cRightX: Float, cRightY: Float, cRightZ: Float,
        cUpX: Float, cUpY: Float, cUpZ: Float,
        screenW: Float, screenH: Float,
        out4: FloatArray,
    ) {
        val rx = wx - camX
        val ry = wy - camY
        val rz = wz - camZ
        val depth = rx * cFwdX + ry * cFwdY + rz * cFwdZ
        out4[3] = depth
        if (depth <= 0.25f) {
            out4[0] = -9999f; out4[1] = -9999f; out4[2] = depth
            return
        }
        val xCam = rx * cRightX + ry * cRightY + rz * cRightZ
        val yCam = rx * cUpX + ry * cUpY + rz * cUpZ
        val focal = min(screenW, screenH) * 0.86f
        val invZ = focal / depth
        out4[0] = screenW * 0.5f + xCam * invZ
        out4[1] = screenH * 0.5f - yCam * invZ
        out4[2] = invZ
    }
}

class OrbitalIssCanvasView(
    context: Context,
    val engine: OrbitalIssSpaceEngine,
    private val tf: Typeface,
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
    private val earthPath = Path()
    private val contPath = Path()
    private val rockPath = Path()
    private val spaceSkyRenderer = com.senvia.workspace.sky.SenviaSkyCanvasRenderer()
    private val spaceSkyCam = com.senvia.workspace.sky.SkyCameraBasis()
    private val spaceSkyParams = com.senvia.workspace.sky.SkyDrawParams()

    private val p0 = FloatArray(4)
    private val p1 = FloatArray(4)
    private val sawBasis9 = FloatArray(9)
    private var liveSunDirX = 0.7f
    private var liveSunDirY = 0.3f
    private var liveSunDirZ = 0.6f
    private val boxVerts = Array(8) { FloatArray(4) }
    private val hudRect = RectF()
    private val leftPadRect = RectF()
    private val rightPadRect = RectF()
    private val firePhotonRect = RectF()
    private val photonAutoRect = RectF()
    private val leftPhotonFireRect = RectF()
    private val boostRect = RectF()
    private val boostLatchRect = RectF()

    private var camX = 0f; private var camY = 0f; private var camZ = 0f
    private var cFx = -1f; private var cFy = 0f; private var cFz = 0f
    private var cRx = 0f; private var cRy = -1f; private var cRz = 0f
    private var cUx = 0f; private var cUy = 0f; private var cUz = 1f

    private var leftPointerId: Int = -1
    private var rightPointerId: Int = -1
    private var photonPointerId: Int = -1
    private var leftPhotonPointerId: Int = -1
    private var boostPointerId: Int = -1
    private var leftThumbNx: Float = 0f
    private var leftThumbNy: Float = 0f
    private var rightThumbNx: Float = 0f
    private var rightThumbNy: Float = 0f
    private val retroBrakeRect = RectF()
    private val issDockActionRect = RectF()
    private val issSecondaryActionRect = RectF()
    private var retroBrakePointerId: Int = -1
    private var lookPointerId: Int = -1
    private var lookDownX: Float = 0f
    private var lookDownY: Float = 0f
    private var lookLastX: Float = 0f
    private var lookLastY: Float = 0f
    private var lookDragged: Boolean = false
    private val basisTmp9 = FloatArray(9)
    private var lastTickMs: Long = 0L
    private val choreographer: android.view.Choreographer by lazy { android.view.Choreographer.getInstance() }
    private var vsyncRunning: Boolean = false
    private var lastVsyncNs: Long = 0L

    private val globalPauseListener: (Boolean) -> Unit = { isPaused ->
        if (isPaused) {
            choreographer.removeFrameCallback(vsyncFrameCallback)
        } else if (vsyncRunning && isAttachedToWindow) {
            lastTickMs = SystemClock.uptimeMillis()
            lastVsyncNs = 0L
            choreographer.removeFrameCallback(vsyncFrameCallback)
            choreographer.postFrameCallback(vsyncFrameCallback)
        }
    }

    private val vsyncFrameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!vsyncRunning || !isAttachedToWindow || SenviaSimulatorConfig.simulationsPaused) {
                lastTickMs = SystemClock.uptimeMillis()
                return
            }
            val targetFps = SenviaSimulatorConfig.targetFpsCached.nominalFps.coerceAtLeast(24)
            val minIntervalNs = (1000L / targetFps).coerceAtLeast(8L) * 1_000_000L
            if (lastVsyncNs == 0L || (frameTimeNanos - lastVsyncNs) >= minIntervalNs) {
                lastVsyncNs = frameTimeNanos
                invalidate()
            }
            choreographer.postFrameCallback(this)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastTickMs = SystemClock.uptimeMillis()
        lastVsyncNs = 0L
        vsyncRunning = true
        SenviaSimulatorConfig.registerSimPauseListener(globalPauseListener)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        if (!SenviaSimulatorConfig.simulationsPaused) choreographer.postFrameCallback(vsyncFrameCallback)
    }

    override fun onDetachedFromWindow() {
        vsyncRunning = false
        SenviaSimulatorConfig.unregisterSimPauseListener(globalPauseListener)
        choreographer.removeFrameCallback(vsyncFrameCallback)
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 10f || h <= 10f) return false
        val d = resources.displayMetrics.density.coerceAtLeast(1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val px = event.getX(idx)
                val py = event.getY(idx)

                val isRaceMode = engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE
                // 1) Asteroid-Only Photon Cannon Triggers (completely inactive & empty in ISS Orbital mode!)
                if (isRaceMode && !photonAutoRect.isEmpty && photonAutoRect.contains(px, py)) {
                    engine.photonAutoFireLatched = !engine.photonAutoFireLatched
                    if (engine.photonAutoFireLatched) engine.firePhotonCannonPair()
                    invalidate()
                    return true
                }
                val slopSp = 8f * d
                if (isRaceMode && !firePhotonRect.isEmpty &&
                    px in (firePhotonRect.left - slopSp)..(firePhotonRect.right + slopSp) &&
                    py in (firePhotonRect.top - slopSp)..(firePhotonRect.bottom + slopSp)
                ) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    photonPointerId = pid
                    engine.photonTriggerHeld = true
                    engine.firePhotonCannonPair()
                    invalidate()
                    return true
                }
                if (isRaceMode && !leftPhotonFireRect.isEmpty &&
                    px in (leftPhotonFireRect.left - slopSp)..(leftPhotonFireRect.right + slopSp) &&
                    py in (leftPhotonFireRect.top - slopSp)..(leftPhotonFireRect.bottom + slopSp)
                ) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    leftPhotonPointerId = pid
                    engine.photonTriggerHeld = true
                    engine.firePhotonCannonPair()
                    invalidate()
                    return true
                }

                // 2) Stage 131: ISS / Shuttle Re-Entry / Lunar Colony Contextual Action Buttons (ZERO accidental mission skipping!)
                if (!isRaceMode && !issDockActionRect.isEmpty &&
                    px in (issDockActionRect.left - slopSp)..(issDockActionRect.right + slopSp) &&
                    py in (issDockActionRect.top - slopSp)..(issDockActionRect.bottom + slopSp)
                ) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    when (engine.simMode) {
                        SpaceSimMode.SHUTTLE_REDOCK_REENTRY -> when (engine.shuttlePhase) {
                            ShuttleReentryPhase.ISS_REDOCK_DEPART -> {
                                // Only initiate de-orbit once capsule is actually stowed in bay — never skip docking!
                                if (engine.dockedLatched && engine.shuttleBayBerth01 >= 0.95f) {
                                    engine.commandShuttleDeorbitBurn()
                                } else {
                                    engine.commandIssDockCaptureOrGuidance()
                                }
                            }
                            ShuttleReentryPhase.PLASMA_REENTRY -> {
                                if (engine.shuttleReentryOutcome != ShuttleReentryOutcome.NOMINAL) {
                                    engine.startShuttlePlasmaReentryInterface()
                                } else {
                                    engine.shuttleEntryCorridorAssist = !engine.shuttleEntryCorridorAssist
                                }
                            }
                            ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> {
                                engine.shuttleGearDeployed = !engine.shuttleGearDeployed
                            }
                            ShuttleReentryPhase.WHEEL_STOP_LANDED -> {
                                engine.selectScenario("VBAR_FINAL")
                            }
                        }
                        SpaceSimMode.LUNAR_COLONY_LANDING -> {
                            if (engine.lunarTouchdownDone) {
                                engine.selectScenario("LUNAR_COLONY")
                            } else {
                                engine.lunarAutoHoverAssist = !engine.lunarAutoHoverAssist
                            }
                        }
                        else -> {
                            if (engine.dockedLatched) {
                                engine.commandIssDeliverPayload()
                            } else {
                                engine.commandIssDockCaptureOrGuidance()
                            }
                        }
                    }
                    invalidate()
                    return true
                }
                if (!isRaceMode && !issSecondaryActionRect.isEmpty && issSecondaryActionRect.contains(px, py)) {
                    when (engine.simMode) {
                        SpaceSimMode.SHUTTLE_REDOCK_REENTRY -> when (engine.shuttlePhase) {
                            ShuttleReentryPhase.ISS_REDOCK_DEPART -> {
                                if (engine.dockedLatched) {
                                    engine.commandIssUndockFromPma2()
                                } else {
                                    engine.alignPortAssistLatched = !engine.alignPortAssistLatched
                                }
                            }
                            ShuttleReentryPhase.PLASMA_REENTRY -> {
                                if (engine.shuttleReentryOutcome != ShuttleReentryOutcome.NOMINAL) {
                                    engine.startShuttlePlasmaReentryInterface()
                                } else {
                                    engine.shuttleAirbrakeLatched = !engine.shuttleAirbrakeLatched
                                }
                            }
                            ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> {
                                engine.shuttleAirbrakeLatched = !engine.shuttleAirbrakeLatched
                            }
                            ShuttleReentryPhase.WHEEL_STOP_LANDED -> {
                                engine.selectScenario("VBAR_FINAL")
                            }
                        }
                        SpaceSimMode.LUNAR_COLONY_LANDING -> {
                            engine.alignPortAssistLatched = !engine.alignPortAssistLatched
                        }
                        else -> {
                            if (engine.dockedLatched) {
                                engine.commandIssUndockFromPma2()
                            } else {
                                engine.alignPortAssistLatched = !engine.alignPortAssistLatched
                            }
                        }
                    }
                    invalidate()
                    return true
                }
                if (!isRaceMode && !retroBrakeRect.isEmpty && retroBrakeRect.contains(px, py)) {
                    retroBrakePointerId = pid
                    engine.retroBrakeHeld = true
                    engine.issForwardBoostLatched = false
                    engine.autoDockAutopilot = false
                    invalidate()
                    return true
                }

                // 3) Forward Boost / Hold Triggers
                if (!boostLatchRect.isEmpty && boostLatchRect.contains(px, py)) {
                    engine.issForwardBoostLatched = !engine.issForwardBoostLatched
                    if (engine.issForwardBoostLatched) {
                        engine.autoDockAutopilot = false
                        engine.retroBrakeHeld = false
                    }
                    invalidate()
                    return true
                }
                if (!boostRect.isEmpty &&
                    px in (boostRect.left - slopSp)..(boostRect.right + slopSp) &&
                    py in (boostRect.top - slopSp)..(boostRect.bottom + slopSp)
                ) {
                    this.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    boostPointerId = pid
                    engine.afterburnerHeld = true
                    engine.retroBrakeHeld = false
                    engine.autoDockAutopilot = false
                    invalidate()
                    return true
                }

                // 4) Independent Left & Right Multi-Touch Piloting Sticks + Viewing-Area Look-Around
                val padMargin = 26f * d
                val inLowerControlBand = py >= (leftPadRect.top - padMargin)
                val inLeftPad = leftPointerId == -1 && inLowerControlBand &&
                    px in (leftPadRect.left - padMargin)..(leftPadRect.right + padMargin) &&
                    py in (leftPadRect.top - padMargin)..(leftPadRect.bottom + padMargin)
                val inRightPad = rightPointerId == -1 && inLowerControlBand &&
                    px in (rightPadRect.left - padMargin)..(rightPadRect.right + padMargin) &&
                    py in (rightPadRect.top - padMargin)..(rightPadRect.bottom + padMargin)
                if (inLeftPad) {
                    leftPointerId = pid
                    engine.autoDockAutopilot = false
                    updatePadInput(isLeft = true, px = px, py = py)
                } else if (inRightPad) {
                    rightPointerId = pid
                    engine.autoDockAutopilot = false
                    updatePadInput(isLeft = false, px = px, py = py)
                } else if (lookPointerId == -1) {
                    lookPointerId = pid
                    lookDownX = px
                    lookDownY = py
                    lookLastX = px
                    lookLastY = py
                    lookDragged = false
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val px = event.getX(i)
                    val py = event.getY(i)
                    if (pid == leftPointerId) {
                        updatePadInput(true, px, py)
                    } else if (pid == rightPointerId) {
                        updatePadInput(false, px, py)
                    } else if (pid == lookPointerId) {
                        val dx = px - lookLastX
                        val dy = py - lookLastY
                        if (abs(px - lookDownX) + abs(py - lookDownY) > 10f * d) {
                            lookDragged = true
                        }
                        lookLastX = px
                        lookLastY = py
                        engine.lookDragActive = true
                        engine.lookYawOffsetRad = (engine.lookYawOffsetRad + dx * 0.0055f).coerceIn(-2.3f, 2.3f)
                        engine.lookPitchOffsetRad = (engine.lookPitchOffsetRad - dy * 0.0045f).coerceIn(-1.15f, 1.15f)
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val pid = event.getPointerId(event.actionIndex)
                val cancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (cancel || pid == photonPointerId) {
                    photonPointerId = -1
                }
                if (cancel || pid == leftPhotonPointerId) {
                    leftPhotonPointerId = -1
                }
                engine.photonTriggerHeld = (photonPointerId != -1 || leftPhotonPointerId != -1)
                if (cancel || pid == boostPointerId) {
                    boostPointerId = -1
                    engine.afterburnerHeld = false
                }
                if (cancel || pid == retroBrakePointerId) {
                    retroBrakePointerId = -1
                    engine.retroBrakeHeld = false
                }
                if (cancel || pid == leftPointerId) {
                    leftPointerId = -1; leftThumbNx = 0f; leftThumbNy = 0f
                    engine.rcsTranslateFwd = 0f; engine.rcsTranslateRight = 0f
                }
                if (cancel || pid == rightPointerId) {
                    rightPointerId = -1; rightThumbNx = 0f; rightThumbNy = 0f
                    engine.rcsYawInput = 0f; engine.rcsPitchInput = 0f; engine.rcsTranslateUp = 0f
                }
                if (cancel || pid == lookPointerId) {
                    if (!cancel && !lookDragged && engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) {
                        engine.firePhotonCannonPair()
                    }
                    lookPointerId = -1
                    engine.lookDragActive = false
                }
                if (leftPointerId == -1 && rightPointerId == -1 && lookPointerId == -1 && photonPointerId == -1 && leftPhotonPointerId == -1 && boostPointerId == -1 && retroBrakePointerId == -1) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updatePadInput(isLeft: Boolean, px: Float, py: Float) {
        val rect = if (isLeft) leftPadRect else rightPadRect
        if (rect.width() <= 4f) return
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val halfW = (rect.width() * 0.44f).coerceAtLeast(14f)
        val halfH = (rect.height() * 0.44f).coerceAtLeast(14f)
        // Permit smooth thumb drift up to 1/3 screen width/height off the pad while maintaining crisp deflection
        val driftX = (px - rect.centerX()).coerceIn(-(halfW + w / 3.0f), halfW + w / 3.0f)
        val driftY = (py - rect.centerY()).coerceIn(-(halfH + h / 3.0f), halfH + h / 3.0f)
        val nx = (driftX / halfW).coerceIn(-1f, 1f)
        val ny = (driftY / halfH).coerceIn(-1f, 1f)
        if (isLeft) {
            leftThumbNx = nx; leftThumbNy = ny
            engine.rcsTranslateFwd = -ny
            engine.rcsTranslateRight = nx
        } else {
            rightThumbNx = nx; rightThumbNy = ny
            if (engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) {
                engine.rcsYawInput = (-nx * 1.18f).coerceIn(-1.2f, 1.2f)
                engine.rcsPitchInput = (-ny * 1.15f).coerceIn(-1.2f, 1.2f)
                engine.rcsTranslateUp = (-ny * 0.82f).coerceIn(-1.0f, 1.0f)
            } else if (engine.sasAttitudeHold) {
                engine.rcsTranslateUp = -ny * 0.88f
                engine.rcsYawInput = -nx * 0.85f
                engine.rcsPitchInput = -ny * 0.62f
            } else {
                engine.rcsYawInput = -nx
                engine.rcsPitchInput = -ny
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        SenviaSimulatorConfig.applySoftwareCanvasAa(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 8f || h <= 8f) return
        hudPaint.typeface = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)

        val now = SystemClock.uptimeMillis()
        val dt = if (lastTickMs == 0L) 0.016f else ((now - lastTickMs).coerceIn(4L, 60L) / 1000f)
        lastTickMs = now
        engine.stepOrbitalPhysics(dt)
        if (engine.audioJustFiredPhoton) {
            engine.audioJustFiredPhoton = false
            SimProceduralSoundEngine.triggerPhotonLaserBolt()
        }
        if (engine.audioJustExplodedAsteroid) {
            engine.audioJustExplodedAsteroid = false
            SimProceduralSoundEngine.triggerExplosionBoomAtDistance(engine.lastExplosionDistM, 680.0f)
        }
        if (engine.audioJustHardDocked) {
            engine.audioJustHardDocked = false
            SimProceduralSoundEngine.triggerHardDockLatchClunk()
        }
        val isRaceNow = engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE
        val spdNorm = if (isRaceNow) ((engine.raceSpeedMps - 55f) / 180f).coerceIn(0f, 1f) else (abs(engine.pma2ClosureMps) / 3.0f).coerceIn(0f, 1f)
        SimProceduralSoundEngine.updateSpaceTelemetry(
            isAsteroidRace = isRaceNow,
            rcsPlume01 = engine.rcsPlumeActivity01,
            speedNorm01 = spdNorm,
            boostActive = engine.afterburnerHeld || engine.issForwardBoostLatched,
        )

        setupCameraBasis()

        if (openGlOverlayOnlyMode) {
            onRequestGlRender?.invoke()
            if (engine.simMode == SpaceSimMode.ISS_ORBITAL_DOCKING && engine.cameraMode == OrbitalCameraMode.ISS_CUPOLA_NADIR) {
                drawCupola7WindowFrame(canvas, w, h, d)
            }
            drawOrbitalHudAndControls(canvas, w, h, d)
            return
        }

        if (engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING) {
            // 1L. Pitch-Black Lunar Vacuum Starfield, Earth Hanging in Lunar Sky, Cratered Regolith & Tranquility Colony Base!
            canvas.drawColor(0xFF010206.toInt())
            drawDeepSpaceStarfieldAndSun(canvas, w, h, d)
            drawLunarColonySurfaceScene3D(canvas, w, h, d)
            if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
                drawVisitingCrewCapsule3D(canvas, w, h, d)
            }
            drawOrbitalHudAndControls(canvas, w, h, d)
            return
        }

        if (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase != ShuttleReentryPhase.ISS_REDOCK_DEPART) {
            // 1S. Atmospheric Plasma Re-Entry Corridor -> Kennedy Shuttle Landing Facility RWY 15 Final Approach & Wheel Stop!
            drawShuttleEarthRunwayScene3D(canvas, w, h, d)
            if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
                drawVisitingCrewCapsule3D(canvas, w, h, d)
            }
            drawOrbitalHudAndControls(canvas, w, h, d)
            return
        }

        // 1. Deep Space Starfield, Galactic Nebula Band, Sun & Synodic Moon
        canvas.drawColor(0xFF01040A.toInt())
        drawDeepSpaceStarfieldAndSun(canvas, w, h, d)

        // 2. True 3D Axial-Spinning Earth Globe with ALL SEVEN CONTINENTS, Clouds, Terminator, City Lights & Aurora!
        drawSpinningEarthGlobeWithSevenContinents(canvas, w, h, d)

        if (engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) {
            // 3A. Asteroid Belt Race Gates, 36 Tumbling 3D Asteroids, AI Rival, Twin Photon Bolts & Plasma Explosions!
            drawAsteroidPhotonRaceScene3D(canvas, w, h, d)
            drawPeerSpacecraftSw3D(canvas, w, h, d)
        } else {
            // 3B. Separate Orbital Scenes: Free-Flying Straight-Wing Space Shuttle (with Open Payload Bay & Canadarm, NO ISS nearby!)
            // OR International Space Station in ISS Docking mode!
            if (engine.cameraMode != OrbitalCameraMode.GLOBE_7_CONTINENTS) {
                if (engine.isCapsuleDockingWithShuttle) {
                    // Keep the departing ISS visible in orbital standoff behind the Shuttle rendezvous
                    drawInternationalSpaceStation3D(canvas, w, h, d, offX = -165f, offY = -36f, offZ = 22f)
                    drawParkedOrbitalSpaceShuttle3D(canvas, w, h, d)
                } else {
                    drawInternationalSpaceStation3D(canvas, w, h, d)
                }
                if (engine.showPredictedTrajectoryArc) {
                    drawPredictedTrajectoryArc3D(canvas, w, h, d)
                }
                drawPeerSpacecraftSw3D(canvas, w, h, d)
            }
            drawPhotonBoltsAndExplosions3D(canvas, w, h, d)
            if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
                // Hide Capsule once fully stowed inside the sealed Shuttle Payload Bay doors!
                if (!engine.isCapsuleDockingWithShuttle || engine.shuttleBayDoorsOpen01 > 0.06f) {
                    drawVisitingCrewCapsule3D(canvas, w, h, d)
                }
            } else if (engine.cameraMode == OrbitalCameraMode.ISS_CUPOLA_NADIR) {
                drawCupola7WindowFrame(canvas, w, h, d)
            }
        }

        // 4. HUD, Continent Meridian Readout, Photon Cannon Trigger & Enlarged Twin-Thumb Controls
        drawOrbitalHudAndControls(canvas, w, h, d)
    }

    private fun setupCameraBasis() {
        if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
            // Cinematic 3/4 view overlooking the Shuttle's open Payload Bay & Canadarm while berthing/sealing the Crew Capsule!
            if (engine.isCapsuleDockingWithShuttle && engine.dockedLatched) {
                val eyeX = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_X + 19.5f
                val eyeY = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Y + 21.5f
                val eyeZ = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Z + 17.5f
                var bFx = (OrbitalIssSpaceEngine.SHUTTLE_ORBIT_X - eyeX)
                var bFy = (OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Y - eyeY)
                var bFz = (OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Z + 1.5f - eyeZ)
                val fl = sqrt(bFx * bFx + bFy * bFy + bFz * bFz).coerceAtLeast(1e-4f)
                bFx /= fl; bFy /= fl; bFz /= fl
                engine.applyFreeLookRotation(bFx, bFy, bFz, 0f, 0f, 1f, basisTmp9)
                cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
                cRx = basisTmp9[3]; cRy = basisTmp9[4]; cRz = basisTmp9[5]
                cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
                camX = eyeX; camY = eyeY; camZ = eyeZ
                return
            }
            engine.applyFreeLookRotation(engine.fwdX, engine.fwdY, engine.fwdZ, engine.upX, engine.upY, engine.upZ, basisTmp9)
            cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
            cRx = basisTmp9[3]; cRy = basisTmp9[4]; cRz = basisTmp9[5]
            cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
            val isRace = engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE
            val isBigShuttle = !engine.isPilotingCrewCapsule && !isRace
            val chaseDist = when {
                isBigShuttle -> 38.5f
                isRace -> 16.5f
                else -> 18.5f
            }
            val chaseElev = when {
                isBigShuttle -> 9.2f
                isRace -> 3.4f
                else -> 3.8f
            }
            camX = engine.posX - cFx * chaseDist + cUx * chaseElev
            camY = engine.posY - cFy * chaseDist + cUy * chaseElev
            camZ = engine.posZ - cFz * chaseDist + cUz * chaseElev
            return
        }
        var bFx: Float; var bFy: Float; var bFz: Float
        var bUx: Float; var bUy: Float; var bUz: Float
        if (engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE ||
            engine.cameraMode == OrbitalCameraMode.DOCKING_HUD ||
            engine.cameraMode == OrbitalCameraMode.GLOBE_7_CONTINENTS
        ) {
            camX = engine.posX; camY = engine.posY; camZ = engine.posZ
            bFx = engine.fwdX; bFy = engine.fwdY; bFz = engine.fwdZ
            bUx = engine.upX; bUy = engine.upY; bUz = engine.upZ
        } else {
            camX = 4.0f; camY = -3.0f; camZ = -6.2f
            var cfx = 0.62f; var cfy = 0.08f; var cfz = -0.78f
            val fLen = sqrt(cfx * cfx + cfy * cfy + cfz * cfz)
            cfx /= fLen; cfy /= fLen; cfz /= fLen
            bFx = cfx; bFy = cfy; bFz = cfz
            var cux = 0.78f; var cuy = 0.0f; var cuz = 0.62f
            val uLen = sqrt(cux * cux + cuy * cuy + cuz * cuz).coerceAtLeast(1e-4f)
            bUx = cux / uLen; bUy = cuy / uLen; bUz = cuz / uLen
        }
        engine.applyFreeLookRotation(bFx, bFy, bFz, bUx, bUy, bUz, basisTmp9)
        cFx = basisTmp9[0]; cFy = basisTmp9[1]; cFz = basisTmp9[2]
        cRx = basisTmp9[3]; cRy = basisTmp9[4]; cRz = basisTmp9[5]
        cUx = basisTmp9[6]; cUy = basisTmp9[7]; cUz = basisTmp9[8]
    }

    private fun proj(wx: Float, wy: Float, wz: Float, w: Float, h: Float, out: FloatArray) {
        engine.projectLvlhPoint(wx, wy, wz, camX, camY, camZ, cFx, cFy, cFz, cRx, cRy, cRz, cUx, cUy, cUz, w, h, out)
    }

    private fun drawPredictedTrajectoryArc3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        val nPts = engine.trajectoryArcPointsCount
        linePaint.style = Paint.Style.STROKE
        var prevOk = false
        var px0 = 0f
        var py0 = 0f
        for (k in 0 until nPts) {
            proj(engine.trajArcX[k], engine.trajArcY[k], engine.trajArcZ[k], w, h, p0)
            if (p0[3] > 0.45f && p0[0] in -w..(2f * w) && p0[1] in -h..(2f * h)) {
                val u = k.toFloat() / (nPts - 1).toFloat()
                val rC = (56 + (194 * u).toInt()).coerceIn(0, 255)
                val gC = (248 - (44 * u).toInt()).coerceIn(0, 255)
                val bC = (255 - (234 * u).toInt()).coerceIn(0, 255)
                linePaint.color = Color.argb(228, rC, gC, bC)
                linePaint.strokeWidth = 2.4f * d
                if (prevOk) {
                    canvas.drawLine(px0, py0, p0[0], p0[1], linePaint)
                }
                if ((k % 8) == 0 || k == nPts - 1) {
                    fillPaint.shader = null
                    fillPaint.color = Color.argb(235, rC, gC, bC)
                    canvas.drawCircle(p0[0], p0[1], (if (k == nPts - 1) 4.4f else 2.6f) * d, fillPaint)
                }
                px0 = p0[0]; py0 = p0[1]; prevOk = true
            } else {
                prevOk = false
            }
        }
    }

    private fun drawDeepSpaceStarfieldAndSun(canvas: Canvas, w: Float, h: Float, d: Float, alphaMul: Float = 1.0f) {
        if (alphaMul <= 0.02f) return
        val isRace = engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE
        val camYawRad: Float = atan2(cFy, cFx)
        val sunAz = engine.orbitPhaseRad + 0.6f
        val sunZ = sin(engine.sunElevationOnOrbitDeg * (PI.toFloat() / 180f))
        val sunXY = cos(engine.sunElevationOnOrbitDeg * (PI.toFloat() / 180f))
        val sunX = cos(sunAz) * sunXY
        val sunY = sin(sunAz) * sunXY
        liveSunDirX = sunX
        liveSunDirY = sunY
        liveSunDirZ = sunZ

        val cat = com.senvia.workspace.sky.SenviaSkyCatalog.peek()
            ?: run { com.senvia.workspace.sky.SenviaSkyCatalog.preload(context); null }
        val usedRealSky = if (cat != null) {
            val spaceSnap = com.senvia.workspace.sky.SenviaSkyEphemeris.orbitalSpaceSnapshot(
                System.currentTimeMillis(),
                sunX,
                sunY,
                sunZ,
            )
            val focal = min(w, h) * 0.86f
            spaceSkyCam.set(cFx, cFy, cFz, cRx, cRy, cRz, cUx, cUy, cUz, focal, w * 0.5f, h * 0.5f)
            spaceSkyParams.fullSphereVacuum = true
            spaceSkyParams.clarity01 = alphaMul
            spaceSkyParams.overcast01 = 0f
            spaceSkyParams.showConstellations = false
            spaceSkyParams.showLabels = !engine.cleanHudMode
            spaceSkyParams.cleanView = engine.cleanHudMode
            spaceSkyParams.simTimeSec = engine.simTimeSec
            spaceSkyParams.density = d
            spaceSkyRenderer.draw(canvas, w, h, spaceSkyCam, spaceSnap, cat, spaceSkyParams)
            true
        } else {
            false
        }

        if (!usedRealSky) {
            // Fallback composite Milky Way & planets only while the J2000 catalog finishes loading
            SenviaCelestialBackdropCompositor.drawCompositeMilkyWayBackdrop(
                canvas = canvas,
                w = w,
                topY = 0f,
                bottomY = h,
                viewAzRad = camYawRad,
                alpha01 = 0.94f * alphaMul,
            )
            SenviaCelestialBackdropCompositor.drawVisiblePlanetsOverlay(
                canvas = canvas,
                w = w,
                maxSkyY = h * 0.90f,
                viewAzRad = camYawRad,
                starVis01 = 0.92f * alphaMul,
                simTimeSec = engine.simTimeSec,
                d = d,
                fillPaint = fillPaint,
                linePaint = linePaint,
                cleanViewMode = false,
            )
        }

        // 1B. Fallback navigational stars (or photon warp trails during high-speed Asteroid Race!)
        if (!usedRealSky || (isRace && engine.raceSpeedMps > 135f)) {
            for (i in 0 until 72) {
                val h1 = (i * 73856093) xor 0x5A17C3
                val az = ((h1 and 0xFFFF) / 65535.0f) * 2.0f * PI.toFloat()
                val el = ((((h1 ushr 16) and 0x7FFF) / 32767.0f) - 0.38f) * 1.72f
                val sx = camX + cos(el) * cos(az) * 4000f
                val sy = camY + cos(el) * sin(az) * 4000f
                val sz = camZ + sin(el) * 4000f
                proj(sx, sy, sz, w, h, p0)
                if (p0[3] > 10f && p0[0] in 0f..w && p0[1] in 0f..h) {
                    val tw = 0.86f + 0.14f * sin(engine.simTimeSec * 3.1f + i * 0.85f)
                    val bright = ((208 + (i * 37) % 47) * tw * alphaMul).toInt().coerceIn(0, 255)
                    if (bright < 6) continue
                    fillPaint.color = when (i % 6) {
                        0 -> Color.argb(bright, 198, 226, 255)
                        2 -> Color.argb(bright, 255, 240, 204)
                        4 -> Color.argb(bright, 255, 212, 178)
                        else -> Color.argb(bright, 245, 250, 255)
                    }
                    val rad = (1.35f + (i % 3) * 0.65f) * d
                    if (isRace && engine.raceSpeedMps > 135f) {
                        linePaint.color = fillPaint.color
                        linePaint.strokeWidth = rad * 1.2f
                        val dxS = (p0[0] - w * 0.5f) * 0.035f
                        val dyS = (p0[1] - h * 0.5f) * 0.035f
                        canvas.drawLine(p0[0], p0[1], p0[0] + dxS, p0[1] + dyS, linePaint)
                    } else {
                        canvas.drawCircle(p0[0], p0[1], rad, fillPaint)
                        if ((i % 6) == 0) {
                            val spk = (5.8f + (i % 3) * 1.9f) * d
                            linePaint.color = Color.argb((bright * 0.85f).toInt().coerceIn(120, 255), 240, 249, 255)
                            linePaint.strokeWidth = 1.05f * d
                            canvas.drawLine(p0[0] - spk, p0[1], p0[0] + spk, p0[1], linePaint)
                            canvas.drawLine(p0[0], p0[1] - spk, p0[0], p0[1] + spk, linePaint)
                        }
                    }
                }
            }
        }

        // 1C. Orbital Sun Corona, Anamorphic Flare & Ghost Halo Ring
        proj(camX + sunX * 5000f, camY + sunY * 5000f, camZ + sunZ * 5000f, w, h, p0)
        if (p0[3] > 50f && p0[0] in -120f..(w + 120f) && p0[1] in -120f..(h + 120f) && !engine.inOrbitalNight) {
            val glowR = 58f * d
            fillPaint.shader = RadialGradient(
                p0[0], p0[1], glowR,
                intArrayOf(0xFFFFFFFF.toInt(), 0xCCFFF4B8.toInt(), 0x4438BDF8, 0x0038BDF8),
                floatArrayOf(0f, 0.24f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(p0[0], p0[1], glowR, fillPaint)
            fillPaint.shader = null

            // Anamorphic horizontal orbital sun flare & subtle lens ghost ring
            val flareW = 92f * d
            fillPaint.shader = LinearGradient(
                p0[0] - flareW, p0[1], p0[0] + flareW, p0[1],
                intArrayOf(0x00000000, 0x78FFF6D4, 0x00000000),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(p0[0] - flareW, p0[1] - 2.2f * d, p0[0] + flareW, p0[1] + 2.2f * d, fillPaint)
            fillPaint.shader = null

            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = 1.2f * d
            linePaint.color = 0x3A88E2FF
            canvas.drawCircle(p0[0], p0[1], 32f * d, linePaint)
        }

        if (!usedRealSky) {
            proj(camX - cos(sunAz) * 4500f, camY - sin(sunAz) * 4200f, camZ + 1700f, w, h, p1)
            if (p1[3] > 50f && p1[0] in -60f..(w + 60f) && p1[1] in -60f..(h + 60f)) {
                GroveCelestialNightSkyAndLunarPhases.drawSynodicMoonDiskWithPhase(
                    canvas, p1[0], p1[1], 13f * d, 0.34f, 0.94f, -0.32f, fillPaint, linePaint,
                )
            }
        }
    }

    /**
     * Renders a true 3D Axial-Spinning Spherical Earth (`23.44°` obliquity) projecting **ALL SEVEN CONTINENTS**
     * (`North America`, `South America`, `Europe`, `Africa`, `Asia`, `Australia`, `Antarctica`),
     * graticule latitude/longitude meridians, polar ice caps, swirling clouds, day/night terminator,
     * golden city lights on the night hemisphere, and polar Aurora Borealis & Australis!
     */
    private fun drawSpinningEarthGlobeWithSevenContinents(canvas: Canvas, w: Float, h: Float, d: Float) {
        val fullGlobeView = (engine.cameraMode == OrbitalCameraMode.GLOBE_7_CONTINENTS)
        val isRace = (engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE)
        val isPlasma = (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY)

        var earthR = 0f
        var earthCx = 0f
        var earthCy = 0f
        var viewTiltPitch = 0f

        if (fullGlobeView) {
            earthR = min(w, h) * 0.36f
            earthCx = w * 0.50f
            earthCy = h * 0.49f
            viewTiltPitch = (engine.pitchRad * 0.55f).coerceIn(-0.65f, 0.65f)
        } else {
            // True fixed 3D spatial reference coordinate for Earth in the orbital / descent world frame!
            var earthWx = 180.0f
            var earthWy = 0.0f
            var earthWz = -1780.0f
            var earthWorldR = 1120.0f
            if (isPlasma) {
                val u = ((126f - engine.shuttleAltitudeKm) / (126f - 12f)).coerceIn(0f, 1f)
                earthWorldR = 2350f + 4100f * u
                val altGap = 560f * (1f - u) * (1f - u) + 82f
                val leadAhead = 1050f * (1f - 0.55f * u)
                earthWx = engine.posX + cos(engine.yawRad) * leadAhead
                earthWy = engine.posY + sin(engine.yawRad) * leadAhead
                earthWz = engine.posZ - earthWorldR - altGap
            } else if (isRace) {
                earthWx = camX + 2350.0f
                earthWy = -1680.0f
                earthWz = -1620.0f
                earthWorldR = 760.0f
            }
            val rx = earthWx - camX
            val ry = earthWy - camY
            val rz = earthWz - camZ
            val dist = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(earthWorldR + 60f)
            val xCam = rx * cRx + ry * cRy + rz * cRz
            val yCam = rx * cUx + ry * cUy + rz * cUz
            val zCam = rx * cFx + ry * cFy + rz * cFz

            val sinLimb = (earthWorldR / dist).coerceIn(0.05f, if (isPlasma) 0.97f else 0.80f)
            if (zCam <= -dist * sinLimb * 0.92f) return

            val focal = min(w, h) * 0.88f
            val safeZ = zCam.coerceAtLeast(dist * 0.24f)
            earthCx = w * 0.5f + (xCam / safeZ) * focal
            earthCy = h * 0.5f - (yCam / safeZ) * focal
            val tanLimb = sinLimb / sqrt((1f - sinLimb * sinLimb).coerceAtLeast(0.04f))
            earthR = (focal * tanLimb * (dist / safeZ).coerceIn(0.65f, 1.35f))
                .coerceIn(min(w, h) * 0.14f, max(w, h) * 2.4f)
            val cullMargin = earthR + (if (isPlasma) max(w, h) * 0.75f else 36f * d)
            if (earthCx + cullMargin < 0f || earthCx - cullMargin > w ||
                earthCy + cullMargin < 0f || earthCy - cullMargin > h
            ) {
                return
            }
            viewTiltPitch = (-0.22f + (yCam / dist) * 0.25f).coerceIn(-0.62f, 0.62f)
        }

        val dayFrac = if (fullGlobeView || isRace) 0.88f else ((engine.sunElevationOnOrbitDeg + 18f) / 52f).coerceIn(0.18f, 1f)

        // 1) Atmospheric Rayleigh Sapphire Airglow Halo
        val haloR = earthR + (if (fullGlobeView) 18f else 22f) * d
        fillPaint.shader = RadialGradient(
            earthCx, earthCy, haloR,
            intArrayOf(
                0xFF062546.toInt(),
                Color.argb((195 * dayFrac + 45).toInt().coerceIn(60, 240), 42, 184, 255),
                0x00020814,
            ),
            floatArrayOf(((earthR - 10f * d) / haloR).coerceIn(0f, 0.95f), (earthR / haloR).coerceIn(0.01f, 0.99f), 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(earthCx, earthCy, haloR, fillPaint)
        fillPaint.shader = null

        // 2) Spherical Ocean Disk with 3D Specular Solar Glint
        fillPaint.shader = RadialGradient(
            earthCx - earthR * 0.24f,
            earthCy - earthR * 0.26f,
            earthR * 1.28f,
            intArrayOf(
                lerpColor(0xFF07213D.toInt(), 0xFF1668B2.toInt(), dayFrac),
                lerpColor(0xFF041428.toInt(), 0xFF0B3C73.toInt(), dayFrac),
                0xFF020813.toInt(),
            ),
            floatArrayOf(0f, 0.64f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(earthCx, earthCy, earthR, fillPaint)
        fillPaint.shader = null

        // Clip strictly to the 3D Earth sphere
        val saveCnt = canvas.save()
        earthPath.reset()
        earthPath.addCircle(earthCx, earthCy, earthR - 1f * d, Path.Direction.CW)
        canvas.clipPath(earthPath)

        // Earth 3D Axis Rotation Math:
        // Rotate point (lat, lon) around Earth's polar Y_axis by `earthSpinLonRad`,
        // then tilt by Earth's `23.44 deg` axial obliquity + camera `viewTiltPitch`!
        val tilt = engine.earthAxialTiltRad * 0.55f + viewTiltPitch
        val cosTilt = cos(tilt)
        val sinTilt = sin(tilt)
        val spin = if (isPlasma) {
            engine.earthSpinLonRad * 0.15f + 1.05f + ((126f - engine.shuttleAltitudeKm) / (126f - 12f)).coerceIn(0f, 1f) * 0.42f
        } else {
            engine.earthSpinLonRad
        }

        // Sun illumination direction in camera-globe space (creates realistic curved day/night terminator!)
        val sunLonAngle = if (fullGlobeView || isRace) 0.48f else (engine.orbitPhaseRad - PI.toFloat() * 0.25f)
        val sunLx = sin(sunLonAngle)
        val sunLy = 0.26f
        val sunLz = cos(sunLonAngle)

        fun projectSphereLatLon(latDeg: Float, lonDeg: Float, outXYVisLit: FloatArray) {
            val lat = latDeg * (PI.toFloat() / 180f)
            val lon = lonDeg * (PI.toFloat() / 180f) + spin
            val clat = cos(lat)
            val x0 = clat * sin(lon)
            val y0 = sin(lat)
            val z0 = clat * cos(lon)
            // Apply axial tilt around X axis
            val y1 = y0 * cosTilt - z0 * sinTilt
            val z1 = y0 * sinTilt + z0 * cosTilt
            outXYVisLit[0] = earthCx + x0 * earthR
            outXYVisLit[1] = earthCy - y1 * earthR
            outXYVisLit[2] = z1 // > 0 means front-facing visible hemisphere!
            outXYVisLit[3] = (x0 * sunLx + y1 * sunLy + z1 * sunLz) // solar Lambertian cosine
        }

        val spPt = FloatArray(4)

        // 3) Subtle Planetary Latitude / Longitude Graticule & Spin Axis Poles
        linePaint.strokeWidth = 0.7f * d
        linePaint.color = 0x2638BDF8
        for (latG in intArrayOf(-60, -30, 0, 30, 60)) {
            var prevVis = false
            var pxPrev = 0f; var pyPrev = 0f
            for (lonG in -180..180 step 15) {
                projectSphereLatLon(latG.toFloat(), lonG.toFloat(), spPt)
                if (spPt[2] > 0.02f) {
                    if (prevVis) canvas.drawLine(pxPrev, pyPrev, spPt[0], spPt[1], linePaint)
                    pxPrev = spPt[0]; pyPrev = spPt[1]; prevVis = true
                } else {
                    prevVis = false
                }
            }
        }

        // 4) Project & Shade ALL SEVEN CONTINENTS as Earth Spins on Its Axis!
        for (cont in SevenContinentsSphericalCatalog.CONTINENTS) {
            val pts = cont.latLonPairsDeg
            val nVerts = pts.size / 2
            var visCount = 0
            var sumLit = 0f
            var sumX = 0f
            var sumY = 0f
            var sumZ = 0f
            contPath.reset()
            var started = false

            for (v in 0 until nVerts) {
                projectSphereLatLon(pts[v * 2], pts[v * 2 + 1], spPt)
                // Clamp horizon-wrapping vertices onto visible limb circle so partially visible continents wrap smoothly around the horizon!
                var sx = spPt[0]
                var sy = spPt[1]
                if (spPt[2] > -0.18f) {
                    if (spPt[2] <= 0f) {
                        val dx = sx - earthCx
                        val dy = sy - earthCy
                        val r = hypot(dx, dy).coerceAtLeast(1f)
                        sx = earthCx + (dx / r) * (earthR - 1f)
                        sy = earthCy + (dy / r) * (earthR - 1f)
                    } else {
                        visCount++
                    }
                    sumLit += spPt[3]
                    sumX += sx
                    sumY += sy
                    sumZ += spPt[2]
                    if (!started) {
                        contPath.moveTo(sx, sy)
                        started = true
                    } else {
                        contPath.lineTo(sx, sy)
                    }
                }
            }
            if (visCount >= 2 && started) {
                contPath.close()
                val avgLit = (sumLit / nVerts.toFloat()).coerceIn(-0.4f, 1.0f)
                val sunBright = ((avgLit + 0.25f) * 0.92f).coerceIn(0.14f, 1.08f)
                fillPaint.color = GrovePiTessellationMath.scaleColorRgb(cont.baseDayArgb, sunBright, 242)
                canvas.drawPath(contPath, fillPaint)

                // Crisp continental coastline rim + highland relief stroke
                linePaint.color = GrovePiTessellationMath.scaleColorRgb(cont.highlandArgb, (sunBright * 1.15f).coerceAtMost(1.25f), 200)
                linePaint.strokeWidth = 1.15f * d
                canvas.drawPath(contPath, linePaint)

                // Golden night-side metropolitan city lights when continent rotates onto the dark hemisphere!
                if (avgLit < 0.05f && !cont.name.startsWith("ANTARCTICA") && !cont.name.contains("GREENLAND")) {
                    val cxMean = sumX / max(1, visCount)
                    val cyMean = sumY / max(1, visCount)
                    fillPaint.color = 0xDDFBBF24.toInt()
                    for (cIdx in 0..3) {
                        val ox = ((cIdx * 19 - 27) * 0.45f) * d
                        val oy = (((cIdx * 13) % 17 - 8) * 0.45f) * d
                        canvas.drawCircle(cxMean + ox, cyMean + oy, 1.4f * d, fillPaint)
                    }
                }

                // Label primary 7 Continents clearly in Globe Observatory mode (or near disk center)!
                val meanZ = sumZ / nVerts.toFloat()
                val isPrimary7 = '(' !in cont.name
                if (!engine.cleanHudMode && isPrimary7 && meanZ > 0.34f && (fullGlobeView || earthR > 190f * d)) {
                    val lx = sumX / nVerts.toFloat()
                    val ly = sumY / nVerts.toFloat()
                    hudPaint.textSize = (if (fullGlobeView) 8.4f else 7.6f) * d
                    hudPaint.color = 0xDDFFFBEB.toInt()
                    val tw = hudPaint.measureText(cont.name)
                    canvas.drawText(cont.name, lx - tw * 0.5f, ly, hudPaint)
                }
            }
        }

        // 5) Dynamic Swirling Planetary Cloud Bands (semi-transparent so all 7 continents shine clearly beneath!)
        fillPaint.color = Color.argb((78 * dayFrac + 18).toInt().coerceIn(22, 96), 236, 246, 255)
        for (cb in 0 until 8) {
            val cLat = -52f + cb * 15f
            val cLon = (cb * 54f + engine.simTimeSec * 4.5f) % 360f - 180f
            projectSphereLatLon(cLat, cLon, spPt)
            if (spPt[2] > 0.12f) {
                val cw = (26f + (cb % 3) * 14f) * d * spPt[2]
                val ch = (6f + (cb % 2) * 4f) * d * spPt[2]
                hudRect.set(spPt[0] - cw, spPt[1] - ch, spPt[0] + cw, spPt[1] + ch)
                canvas.drawOval(hudRect, fillPaint)
            }
        }

        // 6) Night-Hemisphere-Only Subtle Polar Aurora Airglow (suppressed cleanly on sunlit polar ice)
        for (poleLat in floatArrayOf(73f, -73f)) {
            linePaint.strokeWidth = 1.9f * d
            var prevOk = false
            var lx = 0f; var ly = 0f
            for (lonA in -180..180 step 15) {
                projectSphereLatLon(poleLat + sin(lonA * 0.08f + engine.simTimeSec) * 2.0f, lonA.toFloat(), spPt)
                val nightAirglow = ((-spPt[3] - 0.18f) / 0.45f).coerceIn(0f, 1f)
                if (spPt[2] > 0.06f && nightAirglow > 0.05f) {
                    linePaint.color = Color.argb((nightAirglow * 96f).toInt().coerceIn(8, 105), 52, 211, 153)
                    if (prevOk) canvas.drawLine(lx, ly, spPt[0], spPt[1], linePaint)
                    lx = spPt[0]; ly = spPt[1]; prevOk = true
                } else {
                    prevOk = false
                }
            }
        }
        canvas.restoreToCount(saveCnt)

        // Crisp High-Altitude Turquoise-Cyan Atmospheric Limb Airglow Rim
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 2.6f * d
        linePaint.color = Color.argb((125 * dayFrac + 40).toInt().coerceIn(48, 175), 96, 226, 255)
        canvas.drawCircle(earthCx, earthCy, earthR + 1.5f * d, linePaint)

        // Draw Earth's 23.44-deg Polar Spin Axis Indicator pins in 7-Continent Globe Observatory mode
        if (fullGlobeView) {
            linePaint.color = 0x8838F8FF.toInt()
            linePaint.strokeWidth = 1.3f * d
            canvas.drawLine(earthCx, earthCy - earthR - 18f * d, earthCx, earthCy - earthR - 4f * d, linePaint)
            canvas.drawLine(earthCx, earthCy + earthR + 4f * d, earthCx, earthCy + earthR + 18f * d, linePaint)
        }
    }

    /**
     * Renders the 3D Asteroid Belt Space Race: Neon Orbital Warp Gates, AI Rival Starfighter,
     * 36 Craggy Tumbling 3D Polyhedral Asteroids with targeting reticles, Twin Photon Cannon Bolts,
     * and Molten Debris / Plasma Shockwave Explosions!
     */
    private fun drawAsteroidPhotonRaceScene3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        // 1) Glowing Orbital Race Warp-Gates ahead
        for (g in 0 until OrbitalIssSpaceEngine.RACE_GATE_COUNT) {
            val gx = engine.gateX[g]
            if (gx < engine.posX - 10f || gx > engine.posX + 950f) continue
            val gy = engine.gateY[g]
            val gz = engine.gateZ[g]
            proj(gx, gy, gz, w, h, p0)
            if (p0[3] <= 1.5f) continue
            val ringR = (30f * p0[2]).coerceIn(6f * d, 220f * d)
            val isNext = (g == engine.activeGateIndex)
            linePaint.strokeWidth = (if (isNext) 3.2f else 1.5f) * d
            linePaint.color = if (isNext) 0xEE38F8FF.toInt() else 0x77FACC15
            canvas.drawCircle(p0[0], p0[1], ringR, linePaint)
            if (isNext) {
                linePaint.strokeWidth = 1.2f * d
                linePaint.color = 0xCCFACC15.toInt()
                canvas.drawCircle(p0[0], p0[1], ringR * 0.86f, linePaint)
                if (!engine.cleanHudMode) {
                    hudPaint.textSize = 9.2f * d
                    hudPaint.color = SenviaUiChrome.ACCENT_GOLD
                    canvas.drawText("GATE ${g + 1}", p0[0] - 18f * d, p0[1] - ringR - 5f * d, hudPaint)
                }
            }
        }

        // 2) Sort & Draw 3D Faceted Tumbling Asteroids (back-to-front painter's order!)
        val order = engine.asteroids.indices
            .filter { engine.asteroids[it].active }
            .sortedByDescending { idx ->
                val a = engine.asteroids[idx]
                (a.x - camX) * cFx + (a.y - camY) * cFy + (a.z - camZ) * cFz
            }

        for (idx in order) {
            val a = engine.asteroids[idx]
            proj(a.x, a.y, a.z, w, h, p0)
            val depth = p0[3]
            if (depth !in 1.2f..880f) continue
            val radPx = (a.radiusM * p0[2]).coerceIn(2.5f * d, 145f * d)
            if (p0[0] + radPx < -40f || p0[0] - radPx > w + 40f || p0[1] + radPx < -40f || p0[1] - radPx > h + 40f) continue

            // Build craggy 9-vertex rotating asteroid silhouette + lighted dorsal facet & crater
            rockPath.reset()
            val nV = 9
            for (v in 0 until nV) {
                val ang = a.rotRad + v * (2f * PI.toFloat() / nV.toFloat())
                val jag = 0.76f + 0.28f * sin(v * 2.7f + idx * 1.3f)
                val vx = p0[0] + cos(ang) * radPx * jag
                val vy = p0[1] + sin(ang) * radPx * jag * 0.88f
                if (v == 0) rockPath.moveTo(vx, vy) else rockPath.lineTo(vx, vy)
            }
            rockPath.close()

            val distFade = (1f - (depth / 920f)).coerceIn(0.32f, 1f)
            val baseRockCol = when (a.composition) {
                0 -> 0xFF7C6F64.toInt() // Silicate stony chondrite
                1 -> 0xFF64748B.toInt() // Nickel-iron metallic boulder
                else -> if (a.isFragment) 0xFFD97706.toInt() else 0xFF4B6B78.toInt() // Icy / molten fragment
            }
            fillPaint.color = GrovePiTessellationMath.scaleColorRgb(baseRockCol, distFade, 255)
            canvas.drawPath(rockPath, fillPaint)

            linePaint.strokeWidth = (1.3f * d).coerceAtLeast(1f)
            linePaint.color = if (a.isFragment) 0xEEFB923C.toInt() else GrovePiTessellationMath.scaleColorRgb(0xFFC8B8A6.toInt(), distFade, 220)
            canvas.drawPath(rockPath, linePaint)

            // Asteroid impact craters when close enough
            if (radPx >= 11f * d) {
                fillPaint.color = 0x551E1B18
                val c1x = p0[0] + cos(a.rotRad + 0.8f) * radPx * 0.30f
                val c1y = p0[1] + sin(a.rotRad + 0.8f) * radPx * 0.28f
                canvas.drawCircle(c1x, c1y, radPx * 0.22f, fillPaint)
                canvas.drawCircle(p0[0] - radPx * 0.24f, p0[1] + radPx * 0.16f, radPx * 0.14f, fillPaint)
            }

            // Photon Cannon Auto-Target Lock Diamond on asteroids obstructing the flight path!
            if (depth < 340f && hypot(p0[0] - w * 0.5f, p0[1] - h * 0.5f) < radPx + 42f * d) {
                linePaint.color = 0xEEEF4444.toInt()
                linePaint.strokeWidth = 1.4f * d
                val rr = radPx + 5f * d
                canvas.drawRect(p0[0] - rr, p0[1] - rr, p0[0] + rr, p0[1] + rr, linePaint)
            }
        }

        // 3) AI Rival Space Racer streaking ahead/beside with dual ion thruster glow
        val rx = engine.posX + engine.rivalForwardOffsetM
        proj(rx, engine.rivalLatY, engine.rivalLatZ, w, h, p0)
        if (p0[3] in 2.5f..500f) {
            val sc = (18f / p0[3]).coerceIn(0.18f, 2.2f)
            val wing = 22f * d * sc
            fillPaint.color = 0xFFE2E8F0.toInt()
            rockPath.reset()
            rockPath.moveTo(p0[0], p0[1] - wing * 0.45f)
            rockPath.lineTo(p0[0] + wing, p0[1] + wing * 0.32f)
            rockPath.lineTo(p0[0] - wing, p0[1] + wing * 0.32f)
            rockPath.close()
            canvas.drawPath(rockPath, fillPaint)
            fillPaint.color = 0xFFF43F5E.toInt()
            canvas.drawCircle(p0[0] - wing * 0.35f, p0[1] + wing * 0.2f, 3.2f * d * sc.coerceAtLeast(0.5f), fillPaint)
            canvas.drawCircle(p0[0] + wing * 0.35f, p0[1] + wing * 0.2f, 3.2f * d * sc.coerceAtLeast(0.5f), fillPaint)
        }

        // 4) Player Starfighter in Chase View
        if (engine.cameraMode == OrbitalCameraMode.EXTERNAL_CHASE) {
            val cx = w * 0.5f
            val cy = h * 0.62f
            canvas.save()
            canvas.rotate(engine.rollRad * (180f / PI.toFloat()), cx, cy)
            fillPaint.color = 0xFFD8E6F2.toInt()
            rockPath.reset()
            rockPath.moveTo(cx, cy - 16f * d)
            rockPath.lineTo(cx + 36f * d, cy + 14f * d)
            rockPath.lineTo(cx + 10f * d, cy + 8f * d)
            rockPath.lineTo(cx - 10f * d, cy + 8f * d)
            rockPath.lineTo(cx - 36f * d, cy + 14f * d)
            rockPath.close()
            canvas.drawPath(rockPath, fillPaint)
            fillPaint.color = if (engine.afterburnerHeld) 0xFFFF9F1C.toInt() else 0xFF38F8FF.toInt()
            val plumeR = (if (engine.afterburnerHeld) 8.5f else 5.5f) * d
            canvas.drawCircle(cx - 9f * d, cy + 10f * d, plumeR, fillPaint)
            canvas.drawCircle(cx + 9f * d, cy + 10f * d, plumeR, fillPaint)
            canvas.restore()
        }

        // 5) Twin Photon Cannon Plasma Bolts & Asteroid Detonation Fireballs!
        drawPhotonBoltsAndExplosions3D(canvas, w, h, d)
    }

    private fun drawPhotonBoltsAndExplosions3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        linePaint.strokeCap = Paint.Cap.ROUND
        for (b in engine.photonBolts) {
            if (!b.active) continue
            proj(b.x, b.y, b.z, w, h, p0)
            proj(b.x - b.vx * 0.032f, b.y - b.vy * 0.032f, b.z - b.vz * 0.032f, w, h, p1)
            if (p0[3] > 0.5f && p1[3] > 0.5f) {
                // Outer magenta-cyan plasma sheath + brilliant white-cyan photon core!
                linePaint.color = 0xCC22D3EE.toInt()
                linePaint.strokeWidth = 5.4f * d
                canvas.drawLine(p1[0], p1[1], p0[0], p0[1], linePaint)
                linePaint.color = 0xFFFFFFFF.toInt()
                linePaint.strokeWidth = 2.2f * d
                canvas.drawLine(p1[0], p1[1], p0[0], p0[1], linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT

        for (ex in engine.explosions) {
            if (!ex.active) continue
            proj(ex.x, ex.y, ex.z, w, h, p0)
            if (p0[3] <= 0.6f) continue
            val u = (ex.ageSec / 1.15f).coerceIn(0f, 1f)
            val radPx = (ex.maxRadiusM * (0.22f + 1.05f * u) * p0[2]).coerceIn(6f * d, 210f * d)
            val alpha = ((1f - u) * 240f).toInt().coerceIn(0, 245)

            // Dual expanding plasma shockwave rings
            linePaint.strokeWidth = (3.4f * (1f - u * 0.62f)) * d
            linePaint.color = Color.argb(alpha, 56, 248, 255)
            canvas.drawCircle(p0[0], p0[1], radPx, linePaint)
            linePaint.strokeWidth = (1.8f * (1f - u * 0.5f)) * d
            linePaint.color = Color.argb((alpha * 0.72f).toInt(), 255, 214, 102)
            canvas.drawCircle(p0[0], p0[1], radPx * 0.68f, linePaint)

            // Incandescent white-hot -> magma fireball core
            val coreR = (radPx * (1f - u * 0.68f)).coerceAtLeast(2f * d)
            fillPaint.shader = RadialGradient(
                p0[0], p0[1], coreR,
                intArrayOf(
                    Color.argb(alpha, 255, 255, 255),
                    Color.argb((alpha * 0.82f).toInt(), Color.red(ex.coreArgb), Color.green(ex.coreArgb), Color.blue(ex.coreArgb)),
                    0x00000000,
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(p0[0], p0[1], coreR, fillPaint)
            fillPaint.shader = null
        }

        // 3D Physics-Driven Asteroid Debris Shards, Radial Plasma Streaks & Cooling Ember Cloud!
        linePaint.strokeCap = Paint.Cap.ROUND
        for (dp in engine.debrisParticles) {
            if (!dp.active) continue
            proj(dp.x, dp.y, dp.z, w, h, p0)
            if (p0[3] <= 0.55f || p0[0] !in -60f..(w + 60f) || p0[1] !in -60f..(h + 60f)) continue
            val lifeU = (dp.ageSec / dp.maxLifeSec.coerceAtLeast(0.2f)).coerceIn(0f, 1f)
            val alpha = ((1f - lifeU * lifeU) * 245f).toInt().coerceIn(0, 250)
            when (dp.kind) {
                0 -> {
                    // Tumbling 3D jagged molten rock shard polygon
                    val sr = (dp.sizeM * p0[2] * (1f - lifeU * 0.25f)).coerceIn(2.2f * d, 18f * d)
                    val a0 = dp.rotRad
                    rockPath.reset()
                    for (v in 0 until 5) {
                        val va = a0 + v * 1.2566f
                        val vr = sr * (if ((v and 1) == 0) 1.0f else 0.62f)
                        val vx = p0[0] + cos(va) * vr
                        val vy = p0[1] + sin(va) * vr
                        if (v == 0) rockPath.moveTo(vx, vy) else rockPath.lineTo(vx, vy)
                    }
                    rockPath.close()
                    val shardCol = lerpColor(dp.coreArgb, 0xFF475569.toInt(), (lifeU * 1.15f).coerceIn(0f, 1f))
                    fillPaint.color = Color.argb(alpha, Color.red(shardCol), Color.green(shardCol), Color.blue(shardCol))
                    canvas.drawPath(rockPath, fillPaint)
                    linePaint.strokeWidth = 1.1f * d
                    linePaint.color = Color.argb((alpha * 0.85f).toInt(), 255, 236, 179)
                    canvas.drawPath(rockPath, linePaint)
                }
                1 -> {
                    // High-velocity 3D velocity-aligned plasma spark streak
                    proj(dp.x - dp.vx * 0.048f, dp.y - dp.vy * 0.048f, dp.z - dp.vz * 0.048f, w, h, p1)
                    if (p1[3] > 0.5f) {
                        val hotCol = lerpColor(0xFFFFFFFF.toInt(), dp.coreArgb, (lifeU * 1.3f).coerceIn(0f, 1f))
                        linePaint.strokeWidth = (2.8f * (1f - lifeU * 0.55f)).coerceAtLeast(1.0f) * d
                        linePaint.color = Color.argb(alpha, Color.red(hotCol), Color.green(hotCol), Color.blue(hotCol))
                        canvas.drawLine(p1[0], p1[1], p0[0], p0[1], linePaint)
                    }
                }
                else -> {
                    // Cooling incandescent ember / smoke puff
                    val er = (dp.sizeM * p0[2] * (0.75f + lifeU * 0.85f)).coerceIn(1.6f * d, 11f * d)
                    val embCol = lerpColor(0xFFFFD166.toInt(), 0xFF7F1D1D.toInt(), lifeU)
                    fillPaint.color = Color.argb((alpha * 0.82f).toInt(), Color.red(embCol), Color.green(embCol), Color.blue(embCol))
                    canvas.drawCircle(p0[0], p0[1], er, fillPaint)
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }

    private fun drawInternationalSpaceStation3D(
        canvas: Canvas, w: Float, h: Float, d: Float,
        offX: Float = 0f, offY: Float = 0f, offZ: Float = 0f,
    ) {
        val prevCamX = camX; val prevCamY = camY; val prevCamZ = camZ
        camX -= offX; camY -= offY; camZ -= offZ
        try {
        val sunScale = if (engine.inOrbitalNight) 0.28f else (0.45f + 0.55f * ((engine.sunElevationOnOrbitDeg + 10f) / 60f).coerceIn(0f, 1f))
        GrovePiTessellationMath.beginTriangleBatch()

        // Main Integrated Truss Spine + Twin Gold SARJ Rotary Joints (π-rounded cylinders!)
        pushOrientedBox(0f, 0f, 2.4f, 1.85f, 52.0f, 1.85f, 0xFFB8C4CE.toInt(), sunScale, w, h)
        pushPiCylinder(0f, -26.0f, 2.4f, 1.3f, 3.35f, axis = 1, baseArgb = 0xFFEAB308.toInt(), shadeMul = sunScale * 1.12f, w = w, h = h, segs = 12)
        pushPiCylinder(0f, 26.0f, 2.4f, 1.3f, 3.35f, axis = 1, baseArgb = 0xFFEAB308.toInt(), shadeMul = sunScale * 1.12f, w = w, h = h, segs = 12)

        // π-Rounded Pressurized Cylindrical Modules: Zvezda, Zarya, Unity, Destiny, Harmony, Columbus, Kibo, Tranquility, Quest Airlock & PMA-2
        pushPiCylinder(-18.5f, 0f, 0.2f, 6.2f, 2.15f, axis = 0, baseArgb = 0xFFC5B9A5.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        pushPiCylinder(-6.5f, 0f, 0.6f, 5.8f, 2.20f, axis = 0, baseArgb = 0xFFD6CFC2.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        pushPiCylinder(2.5f, 0f, 0.9f, 3.2f, 2.30f, axis = 0, baseArgb = 0xFFD8E2EA.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        pushPiCylinder(10.0f, 0f, 1.1f, 4.6f, 2.25f, axis = 0, baseArgb = 0xFFE2ECF4.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        pushPiCylinder(18.2f, 0f, 1.2f, 3.6f, 2.30f, axis = 0, baseArgb = 0xFFEAF2F8.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        // Columbus (ESA) & Kibo (JAXA) lateral rounded lab modules
        pushPiCylinder(18.2f, 6.2f, 1.2f, 3.8f, 2.15f, axis = 1, baseArgb = 0xFFD9E6F2.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        pushPiCylinder(18.2f, -8.0f, 1.2f, 5.6f, 2.22f, axis = 1, baseArgb = 0xFFE8EEF5.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        // Tranquility (Node 3) + 3D π-Rounded Cupola Observatory Dome on nadir port!
        pushPiCylinder(4.0f, -3.2f, -2.0f, 2.4f, 2.15f, axis = 1, baseArgb = 0xFFD2DCE6.toInt(), shadeMul = sunScale, w = w, h = h, segs = 12)
        pushPiCylinder(4.0f, -3.2f, -4.35f, 0.85f, 1.48f, axis = 2, baseArgb = 0xFF38BDF8.toInt(), shadeMul = sunScale * 1.15f, w = w, h = h, segs = 12)
        // Quest Joint Airlock + PMA-2 Gold-Trimmed Docking Cone
        pushPiCylinder(2.5f, 4.6f, 0.9f, 2.2f, 1.65f, axis = 1, baseArgb = 0xFFCBD5E1.toInt(), shadeMul = sunScale, w = w, h = h, segs = 10)
        pushPiCylinder(23.2f, 0f, 1.2f, 1.45f, 1.28f, axis = 0, baseArgb = 0xFFF4C95D.toInt(), shadeMul = sunScale * 1.15f, w = w, h = h, segs = 12)
        // Circumferential Structural Berthing Rings between core pressurized modules (details within details!)
        for (rx in floatArrayOf(-12.3f, -0.7f, 5.6f, 14.5f, 21.8f)) {
            pushPiCylinder(rx, 0f, 0.95f, 0.38f, 2.48f, axis = 0, baseArgb = 0xFF94A3B8.toInt(), shadeMul = sunScale * 1.08f, w = w, h = h, segs = 12)
        }
        // Kibo Exposed Facility external science platform + Solar Array tension masts
        pushOrientedBox(18.2f, -14.8f, 1.2f, 1.8f, 2.2f, 0.55f, 0xFF94A3B8.toInt(), sunScale, w, h)
        // Articulated Canadarm2 Mobile Servicing System (upper boom, elbow joint & forearm boom)
        pushPiCylinder(11.4f, 1.8f, 3.9f, 3.2f, 0.28f, axis = 0, baseArgb = 0xFFF8FAFC.toInt(), shadeMul = sunScale * 1.12f, w = w, h = h, segs = 8)
        pushPiCylinder(14.8f, 2.8f, 4.3f, 2.4f, 0.24f, axis = 1, baseArgb = 0xFFE2E8F0.toInt(), shadeMul = sunScale * 1.12f, w = w, h = h, segs = 8)

        for (ry in floatArrayOf(-16f, -12f, -8f, 8f, 12f, 16f)) {
            pushOrientedBox(-7.8f, ry, 2.2f, 5.6f, 1.45f, 0.18f, 0xFFEFF6FF.toInt(), sunScale * 1.1f, w, h)
        }

        // 8 Sun-Tracking Solar Array Wings (2-DOF Alpha-SARJ + Beta-BGA tracking live Sun vector)
        com.senvia.workspace.render.computeSunTrackingSolarWingBasis(liveSunDirX, liveSunDirY, liveSunDirZ, sawBasis9)
        val smx = sawBasis9[0]; val smy = sawBasis9[1]; val smz = sawBasis9[2]
        val scx = sawBasis9[3]; val scy = sawBasis9[4]; val scz = sawBasis9[5]
        val sawYPositions = floatArrayOf(-48.5f, -36.5f, 36.5f, 48.5f)
        val sawLitCol = if (engine.inOrbitalNight) 0xFF4B3719.toInt() else 0xFFD9962B.toInt()
        val sawInnerCol = if (engine.inOrbitalNight) 0xFF3A2A12.toInt() else 0xFFA66F1A.toInt()
        for (sy in sawYPositions) {
            for (dir in floatArrayOf(1f, -1f)) {
                val r0 = 1.6f * dir
                val r1 = 33.0f * dir
                val bx = smx * r0; val by = sy + smy * r0; val bz = 2.4f + smz * r0
                val tx = smx * r1; val ty = sy + smy * r1; val tz = 2.4f + smz * r1
                for (side in floatArrayOf(-1f, 1f)) {
                    val sIn = side * 0.55f
                    val sOut = side * 4.4f
                    val col = if (side > 0f) sawLitCol else sawInnerCol
                    pushWorldQuad(
                        bx + scx * sIn, by + scy * sIn, bz + scz * sIn,
                        bx + scx * sOut, by + scy * sOut, bz + scz * sOut,
                        tx + scx * sOut, ty + scy * sOut, tz + scz * sOut,
                        tx + scx * sIn, ty + scy * sIn, tz + scz * sIn,
                        col, w, h,
                    )
                }
                proj(0f, sy, 2.4f, w, h, p0)
                proj(tx, ty, tz, w, h, p1)
                if (p0[3] > 0.6f && p1[3] > 0.6f) {
                    linePaint.strokeWidth = 1.4f * d
                    linePaint.color = 0xFFCBD5E1.toInt()
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }
        }

        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, true, 0x4438F8FF, 0.7f * d, linePaint)

        // Close-inspection micro-details ("details within details"): Truss X-bracing, Solar Cell Gridlines & Portholes
        linePaint.strokeWidth = 0.85f * d
        linePaint.color = 0x66CBD5E1
        for (bay in -4..4) {
            val y0 = bay * 10.5f
            val y1 = y0 + 10.5f
            proj(-1.8f, y0, 4.2f, w, h, p0); proj(1.8f, y1, 0.6f, w, h, p1)
            if (p0[3] > 0.6f && p1[3] > 0.6f) canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
            proj(1.8f, y0, 4.2f, w, h, p0); proj(-1.8f, y1, 0.6f, w, h, p1)
            if (p0[3] > 0.6f && p1[3] > 0.6f) canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
        }
        // Illuminated module porthole micro-windows along Destiny/Harmony/Kibo
        for (wx in floatArrayOf(-16f, -6f, 10f, 18f)) {
            proj(wx, 2.35f, 1.1f, w, h, p0)
            if (p0[3] in 0.8f..120f) {
                val pr = (32f / p0[3].coerceAtLeast(4f)).coerceIn(1.2f, 5.5f) * d
                fillPaint.color = 0xCC7DD3FC.toInt()
                canvas.drawCircle(p0[0], p0[1], pr, fillPaint)
            }
        }

        proj(OrbitalIssSpaceEngine.PMA2_PORT_X, OrbitalIssSpaceEngine.PMA2_PORT_Y, OrbitalIssSpaceEngine.PMA2_PORT_Z, w, h, p0)
        if (p0[3] > 0.4f && p0[0] in -80f..(w + 80f) && p0[1] in -80f..(h + 80f)) {
            val pulse = 0.55f + 0.45f * sin(engine.simTimeSec * 5.2f)
            val rad = (5f + 160f / p0[3].coerceAtLeast(3f)).coerceIn(5f, 36f) * d
            linePaint.strokeWidth = 1.6f * d
            linePaint.color = Color.argb((170 + (80 * pulse).toInt()).coerceIn(120, 255), 56, 248, 255)
            canvas.drawCircle(p0[0], p0[1], rad, linePaint)
            canvas.drawLine(p0[0] - rad * 1.35f, p0[1], p0[0] + rad * 1.35f, p0[1], linePaint)
            canvas.drawLine(p0[0], p0[1] - rad * 1.35f, p0[0], p0[1] + rad * 1.35f, linePaint)
        }
        } finally {
            camX = prevCamX; camY = prevCamY; camZ = prevCamZ
        }
    }

    private fun pushOrientedBox(
        cx: Float, cy: Float, cz: Float,
        hx: Float, hy: Float, hz: Float,
        baseArgb: Int, shadeMul: Float,
        w: Float, h: Float,
    ) {
        var idx = 0
        for (dz in intArrayOf(-1, 1)) {
            for (dy in intArrayOf(-1, 1)) {
                for (dx in intArrayOf(-1, 1)) {
                    proj(cx + dx * hx, cy + dy * hy, cz + dz * hz, w, h, boxVerts[idx])
                    if (boxVerts[idx][3] <= 0.3f) return
                    idx++
                }
            }
        }
        val faces = arrayOf(
            intArrayOf(4, 5, 7, 6), intArrayOf(0, 2, 3, 1),
            intArrayOf(1, 3, 7, 5), intArrayOf(0, 4, 6, 2),
            intArrayOf(2, 6, 7, 3), intArrayOf(0, 1, 5, 4),
        )
        val faceShades = floatArrayOf(1.12f, 0.62f, 0.96f, 0.72f, 0.88f, 0.80f)
        for (f in faces.indices) {
            val q = faces[f]
            val a = boxVerts[q[0]]; val b = boxVerts[q[1]]; val c = boxVerts[q[2]]; val dv = boxVerts[q[3]]
            val cross = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
            if (cross >= 0f) continue
            val col = GrovePiTessellationMath.scaleColorRgb(baseArgb, (shadeMul * faceShades[f]).coerceIn(0.18f, 1.35f), 255)
            GrovePiTessellationMath.pushTriangle(a[0], a[1], col, b[0], b[1], col, c[0], c[1], col)
            GrovePiTessellationMath.pushTriangle(a[0], a[1], col, c[0], c[1], col, dv[0], dv[1], col)
        }
    }

    private fun pushPiCylinder(
        cx: Float, cy: Float, cz: Float,
        halfLen: Float, radius: Float,
        axis: Int,
        baseArgb: Int, shadeMul: Float,
        w: Float, h: Float,
        segs: Int = 12,
    ) {
        val pA0 = FloatArray(4); val pA1 = FloatArray(4)
        val pB0 = FloatArray(4); val pB1 = FloatArray(4)
        val step = (2.0 * PI / segs).toFloat()
        for (i in 0 until segs) {
            val a0 = i * step
            val a1 = (i + 1) * step
            val c0 = cos(a0) * radius; val s0 = sin(a0) * radius
            val c1 = cos(a1) * radius; val s1 = sin(a1) * radius
            when (axis) {
                0 -> {
                    proj(cx - halfLen, cy + c0, cz + s0, w, h, pA0)
                    proj(cx + halfLen, cy + c0, cz + s0, w, h, pA1)
                    proj(cx - halfLen, cy + c1, cz + s1, w, h, pB0)
                    proj(cx + halfLen, cy + c1, cz + s1, w, h, pB1)
                }
                1 -> {
                    proj(cx + c0, cy - halfLen, cz + s0, w, h, pA0)
                    proj(cx + c0, cy + halfLen, cz + s0, w, h, pA1)
                    proj(cx + c1, cy - halfLen, cz + s1, w, h, pB0)
                    proj(cx + c1, cy + halfLen, cz + s1, w, h, pB1)
                }
                else -> {
                    proj(cx + c0, cy + s0, cz - halfLen, w, h, pA0)
                    proj(cx + c0, cy + s0, cz + halfLen, w, h, pA1)
                    proj(cx + c1, cy + s1, cz - halfLen, w, h, pB0)
                    proj(cx + c1, cy + s1, cz + halfLen, w, h, pB1)
                }
            }
            if (pA0[3] <= 0.35f || pA1[3] <= 0.35f || pB0[3] <= 0.35f || pB1[3] <= 0.35f) continue
            val normLight = 0.62f + 0.50f * (0.5f + 0.5f * sin((a0 + a1) * 0.5f))
            val col = GrovePiTessellationMath.scaleColorRgb(baseArgb, (shadeMul * normLight).coerceIn(0.18f, 1.35f), 255)
            GrovePiTessellationMath.pushTriangle(pA0[0], pA0[1], col, pA1[0], pA1[1], col, pB1[0], pB1[1], col)
            GrovePiTessellationMath.pushTriangle(pA0[0], pA0[1], col, pB1[0], pB1[1], col, pB0[0], pB0[1], col)
        }
    }

    private val armJointsSw9 = FloatArray(9)

    private fun pushShuttleBodyLocalBoxes(
        originX: Float, originY: Float, originZ: Float,
        fx: Float, fy: Float, fz: Float,
        rx: Float, ry: Float, rz: Float,
        ux: Float, uy: Float, uz: Float,
        sunScale: Float, showGear: Boolean, bayDoorsOpen01: Float, w: Float, h: Float,
    ) {
        fun localBox(ox: Float, oy: Float, oz: Float, hx: Float, hy: Float, hz: Float, colArgb: Int, shade: Float) {
            val cx = originX + fx * ox + rx * oy + ux * oz
            val cy = originY + fy * ox + ry * oy + uy * oz
            val cz = originZ + fz * ox + rz * oy + uz * oz
            var idx = 0
            for (dz in intArrayOf(-1, 1)) {
                for (dy in intArrayOf(-1, 1)) {
                    for (dx in intArrayOf(-1, 1)) {
                        val wx = cx + fx * (dx * hx) + rx * (dy * hy) + ux * (dz * hz)
                        val wy = cy + fy * (dx * hx) + ry * (dy * hy) + uy * (dz * hz)
                        val wz = cz + fz * (dx * hx) + rz * (dy * hy) + uz * (dz * hz)
                        proj(wx, wy, wz, w, h, boxVerts[idx])
                        if (boxVerts[idx][3] <= 0.3f) return
                        idx++
                    }
                }
            }
            val faces = arrayOf(
                intArrayOf(4, 5, 7, 6), intArrayOf(0, 2, 3, 1),
                intArrayOf(1, 3, 7, 5), intArrayOf(0, 4, 6, 2),
                intArrayOf(2, 6, 7, 3), intArrayOf(0, 1, 5, 4),
            )
            val faceShades = floatArrayOf(1.14f, 0.58f, 0.96f, 0.72f, 0.88f, 0.80f)
            for (f in faces.indices) {
                val q = faces[f]
                val a = boxVerts[q[0]]; val b = boxVerts[q[1]]; val c = boxVerts[q[2]]; val dv = boxVerts[q[3]]
                val cross = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
                if (cross >= 0f) continue
                val col = GrovePiTessellationMath.scaleColorRgb(colArgb, (shade * faceShades[f]).coerceIn(0.18f, 1.35f), 255)
                GrovePiTessellationMath.pushTriangle(a[0], a[1], col, b[0], b[1], col, c[0], c[1], col)
                GrovePiTessellationMath.pushTriangle(a[0], a[1], col, c[0], c[1], col, dv[0], dv[1], col)
            }
        }
        // Full-Scale Authentic Space Shuttle Orbiter (~30m long, ~23.6m straight-trailing-edge wingspan, 14m Open Payload Bay!)
        // 1) Black Carbon-Carbon TPS Belly Slab + Forward Crew Cabin + Tapered Nose & Black Thermal Nose Cap
        localBox(0.5f, 0f, -2.05f, 13.8f, 2.72f, 0.32f, 0xFF1E293B.toInt(), sunScale * 0.92f)
        localBox(9.8f, 0f, 0.15f, 3.4f, 2.65f, 2.05f, 0xFFF8FAFC.toInt(), sunScale)
        localBox(14.2f, 0f, -0.45f, 1.8f, 1.65f, 1.35f, 0xFFE2E8F0.toInt(), sunScale)
        localBox(16.0f, 0f, -0.75f, 0.65f, 0.92f, 0.78f, 0xFF0F172A.toInt(), sunScale)
        // Dark-Glass Cockpit Flight Deck Windshield Band
        localBox(12.2f, 0f, 1.62f, 1.05f, 1.65f, 0.52f, 0xFF0F172A.toInt(), sunScale * 1.15f)
        // 2) Open Dorsal Payload Bay (`X = -7.5..+6.5m`, width `4.9m`): Floor, Side Sill Walls & Golden Capsule Cradle!
        localBox(-0.5f, 0f, -1.55f, 7.0f, 2.45f, 0.22f, 0xFF334155.toInt(), sunScale * 0.9f)
        localBox(-0.5f, -2.55f, 0.05f, 7.0f, 0.24f, 1.72f, 0xFFF1F5F9.toInt(), sunScale)
        localBox(-0.5f, 2.55f, 0.05f, 7.0f, 0.24f, 1.72f, 0xFFF1F5F9.toInt(), sunScale)
        // Golden Capsule Retention Cradle inside the Payload Bay floor
        localBox(0.0f, 0f, -1.25f, 2.4f, 1.75f, 0.18f, 0xFFF4C95D.toInt(), sunScale * 1.15f)
        // Twin Hinged White/Silver Radiator Payload Bay Doors (`bayDoorsOpen01 = 1f` wide open -> `0f` sealed!)
        val doorOpen = bayDoorsOpen01.coerceIn(0f, 1f)
        val doorAng = doorOpen * 1.95f
        for (side in floatArrayOf(-1f, 1f)) {
            val dOffY = side * (1.28f + sin(doorAng) * 2.15f)
            val dOffZ = 2.05f + sin(doorAng) * 0.55f - (1f - cos(doorAng)) * 0.65f
            val dHy = 1.25f * (1f - doorOpen * 0.58f) + 0.18f
            val dHz = 0.18f + doorOpen * 1.08f
            localBox(-0.5f, dOffY, dOffZ, 6.95f, dHy, dHz, if (doorOpen > 0.3f) 0xFFCBD5E1.toInt() else 0xFFF8FAFC.toInt(), sunScale)
        }
        // 3) Classic Space Shuttle Straight-Trailing-Edge Double-Delta Wings (zero canted tips!)
        for (side in floatArrayOf(-1f, 1f)) {
            // Inner wing glove / strake (straight trailing edge at X = -10.5m)
            localBox(-3.5f, side * 4.5f, -1.45f, 6.8f, 2.05f, 0.36f, 0xFFF1F5F9.toInt(), sunScale)
            // Outer main straight-trailing-edge wing (straight rear edge at X = -10.5m across full 23.6m span!)
            localBox(-6.6f, side * 8.9f, -1.48f, 3.8f, 2.85f, 0.28f, 0xFFE2E8F0.toInt(), sunScale)
            // Black Carbon RCC Leading Edge + Dark Carbon Straight Rear Elevons
            localBox(-2.4f, side * 8.6f, -1.52f, 0.62f, 3.05f, 0.26f, 0xFF1E293B.toInt(), sunScale)
            localBox(-10.75f, side * 7.2f, -1.52f, 0.48f, 4.45f, 0.20f, 0xFF1E293B.toInt(), sunScale)
        }
        // 4) Aft Engine Bulkhead, Tall Swept Vertical Tail Fin, Twin OMS Pods & 3 Large SSME Bells
        localBox(-9.5f, 0f, 0.05f, 2.2f, 2.65f, 2.05f, 0xFFF8FAFC.toInt(), sunScale)
        localBox(-10.8f, 0f, 5.45f, 2.4f, 0.28f, 3.75f, 0xFFF8FAFC.toInt(), sunScale)
        localBox(-13.1f, 0f, 5.45f, 0.42f, 0.30f, 3.65f, 0xFF334155.toInt(), sunScale)
        for (side in floatArrayOf(-1f, 1f)) {
            localBox(-9.8f, side * 2.15f, 1.95f, 1.85f, 0.78f, 0.85f, 0xFFE2E8F0.toInt(), sunScale)
        }
        // 3 Large SSME Main Engine Bells in Shuttle Triangle Cluster
        localBox(-12.4f, 0f, 0.88f, 0.85f, 0.68f, 0.68f, 0xFF475569.toInt(), sunScale * 1.08f)
        localBox(-12.4f, -1.35f, -0.72f, 0.85f, 0.68f, 0.68f, 0xFF475569.toInt(), sunScale * 1.08f)
        localBox(-12.4f, 1.35f, -0.72f, 0.85f, 0.68f, 0.68f, 0xFF475569.toInt(), sunScale * 1.08f)
        if (showGear) {
            localBox(11.2f, 0f, -3.25f, 0.32f, 0.32f, 1.15f, 0xFF94A3B8.toInt(), sunScale)
            localBox(-5.2f, -3.6f, -3.25f, 0.36f, 0.36f, 1.18f, 0xFF94A3B8.toInt(), sunScale)
            localBox(-5.2f, 3.6f, -3.25f, 0.36f, 0.36f, 1.18f, 0xFF94A3B8.toInt(), sunScale)
        }
    }

    private fun drawParkedOrbitalSpaceShuttle3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        val sunScale = if (engine.inOrbitalNight) 0.44f else 1.02f
        val sx = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_X
        val sy = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Y
        val sz = OrbitalIssSpaceEngine.SHUTTLE_ORBIT_Z
        GrovePiTessellationMath.beginTriangleBatch()
        // Straight-Wing Space Shuttle Orbiter with Open Payload Bay (`shuttleBayDoorsOpen01`)
        pushShuttleBodyLocalBoxes(sx, sy, sz, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, sunScale, false, engine.shuttleBayDoorsOpen01, w, h)
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, true, 0x5538BDF8, 0.7f * d, linePaint)

        // Articulated Robotic Payload Bay Arm (Canadarm / RMS) inside the open bay!
        if (engine.shuttleBayDoorsOpen01 > 0.08f) {
            engine.computeShuttleBayArmJoints(armJointsSw9)
            proj(armJointsSw9[0], armJointsSw9[1], armJointsSw9[2], w, h, p0)
            proj(armJointsSw9[3], armJointsSw9[4], armJointsSw9[5], w, h, p1)
            val pW = FloatArray(4)
            proj(armJointsSw9[6], armJointsSw9[7], armJointsSw9[8], w, h, pW)
            linePaint.strokeCap = Paint.Cap.ROUND
            if (p0[3] > 0.4f && p1[3] > 0.4f) {
                linePaint.color = 0xFFF8FAFC.toInt()
                linePaint.strokeWidth = 4.2f * d
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                fillPaint.color = 0xFFFACC15.toInt()
                canvas.drawCircle(p1[0], p1[1], 4.2f * d, fillPaint)
            }
            if (p1[3] > 0.4f && pW[3] > 0.4f) {
                linePaint.color = 0xFFE2E8F0.toInt()
                linePaint.strokeWidth = 3.6f * d
                canvas.drawLine(p1[0], p1[1], pW[0], pW[1], linePaint)
                fillPaint.color = if (engine.dockedLatched) 0xFF34D399.toInt() else 0xFFFACC15.toInt()
                canvas.drawCircle(pW[0], pW[1], 5.0f * d, fillPaint)
            }
            linePaint.strokeCap = Paint.Cap.BUTT
        }

        // Pulsing Dorsal Canadarm Grapple Zone Reticle above the Open Payload Bay
        if (!engine.dockedLatched) {
            proj(OrbitalIssSpaceEngine.SHUTTLE_DOCK_PORT_X, OrbitalIssSpaceEngine.SHUTTLE_DOCK_PORT_Y, OrbitalIssSpaceEngine.SHUTTLE_DOCK_PORT_Z, w, h, p0)
            if (p0[3] > 0.4f && p0[0] in -80f..(w + 80f) && p0[1] in -80f..(h + 80f)) {
                val pulse = 0.55f + 0.45f * sin(engine.simTimeSec * 5.2f)
                val rad = (7f + 165f / p0[3].coerceAtLeast(3f)).coerceIn(7f, 40f) * d
                linePaint.strokeWidth = 1.8f * d
                linePaint.color = Color.argb((180 + (70 * pulse).toInt()).coerceIn(130, 255), 52, 211, 153)
                canvas.drawCircle(p0[0], p0[1], rad, linePaint)
                canvas.drawLine(p0[0] - rad * 1.35f, p0[1], p0[0] + rad * 1.35f, p0[1], linePaint)
                canvas.drawLine(p0[0], p0[1] - rad * 1.35f, p0[0], p0[1] + rad * 1.35f, linePaint)
            }
        }
    }

    private fun drawVisitingCrewCapsule3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        val cadCraft = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.SPACE_SIM,
        )
        if (cadCraft != null) {
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawCompiledAssetIn3DFrame(
                canvas = canvas,
                asset = cadCraft,
                worldX = engine.posX,
                worldY = engine.posY,
                worldZ = engine.posZ,
                rightX = engine.rightX, rightY = engine.rightY, rightZ = engine.rightZ,
                upX = engine.upX, upY = engine.upY, upZ = engine.upZ,
                fwdX = engine.fwdX, fwdY = engine.fwdY, fwdZ = engine.fwdZ,
                renderScaleOverride = cadCraft.scaleMeters.coerceIn(2.2f, 11.0f) * 0.48f,
                lightDirX = 0.65f, lightDirY = 0.52f, lightDirZ = 0.55f,
                fillPaint = fillPaint,
                linePaint = linePaint,
            ) { wx, wy, wz, out ->
                proj(wx, wy, wz, w, h, out)
                out[3] > 0.5f
            }
            if (engine.rcsPlumeActivity01 > 0.05f) {
                proj(engine.posX, engine.posY, engine.posZ, w, h, p0)
                if (p0[3] > 0.5f) {
                    fillPaint.color = Color.argb((190 * engine.rcsPlumeActivity01).toInt().coerceIn(40, 220), 125, 249, 255)
                    val jetLen = (14f + 22f * engine.rcsPlumeActivity01) * d
                    canvas.drawCircle(p0[0] - leftThumbNx * jetLen, p0[1] - leftThumbNy * jetLen, 4.5f * d, fillPaint)
                }
            }
            return
        }
        if (engine.isPilotingCrewCapsule) {
            // Watertight 3D body-oriented Dragon/Orion Crew Capsule with CLOSED top docking bulkhead & bottom heatshield/trunk caps!
            val sunScale = if (engine.inOrbitalNight) 0.42f else 0.98f
            val fx = engine.fwdX; val fy = engine.fwdY; val fz = engine.fwdZ
            val rx = engine.rightX; val ry = engine.rightY; val rz = engine.rightZ
            val ux = engine.upX; val uy = engine.upY; val uz = engine.upZ
            val ox = engine.posX; val oy = engine.posY; val oz = engine.posZ
            val segs = 14
            val dStep = (2.0 * PI / segs).toFloat()

            fun pushCappedFrustum(s0: Float, r0: Float, s1: Float, r1: Float, sideCol: Int, cap0Col: Int, cap1Col: Int, cap0: Boolean, cap1: Boolean) {
                val c0x = ox + fx * s0; val c0y = oy + fy * s0; val c0z = oz + fz * s0
                val c1x = ox + fx * s1; val c1y = oy + fy * s1; val c1z = oz + fz * s1
                proj(c0x, c0y, c0z, w, h, p0)
                proj(c1x, c1y, c1z, w, h, p1)
                val pA0 = FloatArray(4); val pA1 = FloatArray(4)
                val pB0 = FloatArray(4); val pB1 = FloatArray(4)
                for (i in 0 until segs) {
                    val a0 = i * dStep; val a1 = (i + 1) * dStep
                    val ca0 = cos(a0); val sa0 = sin(a0)
                    val ca1 = cos(a1); val sa1 = sin(a1)
                    val d0x = rx * ca0 + ux * sa0; val d0y = ry * ca0 + uy * sa0; val d0z = rz * ca0 + uz * sa0
                    val d1x = rx * ca1 + ux * sa1; val d1y = ry * ca1 + uy * sa1; val d1z = rz * ca1 + uz * sa1
                    proj(c0x + d0x * r0, c0y + d0y * r0, c0z + d0z * r0, w, h, pA0)
                    proj(c1x + d0x * r1, c1y + d0y * r1, c1z + d0z * r1, w, h, pA1)
                    proj(c0x + d1x * r0, c0y + d1y * r0, c0z + d1z * r0, w, h, pB0)
                    proj(c1x + d1x * r1, c1y + d1y * r1, c1z + d1z * r1, w, h, pB1)
                    if (pA0[3] <= 0.35f || pA1[3] <= 0.35f || pB0[3] <= 0.35f || pB1[3] <= 0.35f) continue
                    val sh = (0.58f + 0.50f * (0.5f + 0.5f * sin((a0 + a1) * 0.5f))) * sunScale
                    val col = GrovePiTessellationMath.scaleColorRgb(sideCol, sh.coerceIn(0.22f, 1.30f), 255)
                    val dQuad = 0.25f * (pA0[3] + pA1[3] + pB0[3] + pB1[3])
                    GrovePiTessellationMath.pushDepthSortedTriangle(pA0[0], pA0[1], col, pA1[0], pA1[1], col, pB1[0], pB1[1], col, dQuad)
                    GrovePiTessellationMath.pushDepthSortedTriangle(pA0[0], pA0[1], col, pB1[0], pB1[1], col, pB0[0], pB0[1], col, dQuad)
                    if (cap0 && p0[3] > 0.35f) {
                        val cCol0 = GrovePiTessellationMath.scaleColorRgb(cap0Col, (0.78f * sunScale).coerceIn(0.25f, 1.25f), 255)
                        GrovePiTessellationMath.pushDepthSortedTriangle(p0[0], p0[1], cCol0, pB0[0], pB0[1], cCol0, pA0[0], pA0[1], cCol0, (p0[3] + pA0[3] + pB0[3]) / 3f)
                    }
                    if (cap1 && p1[3] > 0.35f) {
                        val cCol1 = GrovePiTessellationMath.scaleColorRgb(cap1Col, (0.96f * sunScale).coerceIn(0.25f, 1.25f), 255)
                        GrovePiTessellationMath.pushDepthSortedTriangle(p1[0], p1[1], cCol1, pA1[0], pA1[1], cCol1, pB1[0], pB1[1], cCol1, (p1[3] + pA1[3] + pB1[3]) / 3f)
                    }
                }
            }

            GrovePiTessellationMath.beginTriangleBatch()
            // 1) Conical White Crew Module with CLOSED forward docking top cap & CLOSED aft heatshield bulkhead
            pushCappedFrustum(-0.90f, 1.92f, 1.85f, 0.88f, 0xFFEFF6FF.toInt(), 0xFF1E293B.toInt(), 0xFFCBD5E1.toInt(), cap0 = true, cap1 = true)
            // 2) Dark PICA-X Heatshield Ring Collar
            pushCappedFrustum(-1.08f, 1.96f, -0.84f, 1.96f, 0xFF0F172A.toInt(), 0xFF0F172A.toInt(), 0xFF1E293B.toInt(), cap0 = true, cap1 = false)
            // 3) Cylindrical Aft Service Trunk with CLOSED bottom base surface (cannot see through capsule!)
            pushCappedFrustum(-3.25f, 1.90f, -1.05f, 1.90f, 0xFF334155.toInt(), 0xFF1E293B.toInt(), 0xFF475569.toInt(), cap0 = true, cap1 = false)
            // 4) Metallic APAS/IDA Docking Collar Ring at forward nose (NO blocking yellow orb!)
            pushCappedFrustum(1.78f, 0.90f, 1.98f, 0.84f, 0xFF64748B.toInt(), 0xFF0F172A.toInt(), 0xFF334155.toInt(), cap0 = false, cap1 = (engine.dockPortholeOpen01 < 0.25f))
            // 5) Twin solar trunk fins
            pushOrientedBox(ox - fx * 2.25f + ux * 2.08f, oy - fy * 2.25f + uy * 2.08f, oz - fz * 2.25f + uz * 2.08f, 0.95f, 0.10f, 0.36f, 0xFF1D4ED8.toInt(), sunScale, w, h)
            pushOrientedBox(ox - fx * 2.25f - ux * 2.08f, oy - fy * 2.25f - uy * 2.08f, oz - fz * 2.25f - uz * 2.08f, 0.95f, 0.10f, 0.36f, 0xFF1D4ED8.toInt(), sunScale, w, h)
            GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, true, 0x5538F8FF, 0.7f * d, linePaint)

            if (engine.rcsPlumeActivity01 > 0.05f) {
                proj(engine.posX, engine.posY, engine.posZ, w, h, p0)
                if (p0[3] > 0.5f) {
                    fillPaint.color = Color.argb((190 * engine.rcsPlumeActivity01).toInt().coerceIn(40, 220), 125, 249, 255)
                    val jetLen = (14f + 22f * engine.rcsPlumeActivity01) * d
                    canvas.drawCircle(p0[0] - leftThumbNx * jetLen, p0[1] - leftThumbNy * jetLen, 4.5f * d, fillPaint)
                }
            }
            return
        }

        val inDayAtmosphere = engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY &&
            (engine.shuttlePhase == ShuttleReentryPhase.RUNWAY_FINAL_APPROACH || engine.shuttlePhase == ShuttleReentryPhase.WHEEL_STOP_LANDED)
        val sunScale = if (inDayAtmosphere) 1.06f else if (engine.inOrbitalNight && engine.simMode != SpaceSimMode.LUNAR_COLONY_LANDING) 0.42f else 0.98f
        GrovePiTessellationMath.beginTriangleBatch()
        pushShuttleBodyLocalBoxes(
            engine.posX, engine.posY, engine.posZ,
            engine.fwdX, engine.fwdY, engine.fwdZ,
            engine.rightX, engine.rightY, engine.rightZ,
            engine.upX, engine.upY, engine.upZ,
            sunScale,
            engine.shuttleGearDeployed || engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING,
            0.0f,
            w, h,
        )
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, true, 0x5538BDF8, 0.7f * d, linePaint)

        // Glowing Atmospheric Re-Entry Plasma Bow Shock Halo + Wingtip Plasma Wake Ribbons!
        if (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY && engine.shuttlePlasmaIntensity01 > 0.03f) {
            proj(engine.posX + engine.fwdX * 3.8f, engine.posY + engine.fwdY * 3.8f, engine.posZ + engine.fwdZ * 3.8f, w, h, p0)
            if (p0[3] > 0.5f) {
                val pR = (54f + 38f * engine.shuttlePlasmaIntensity01 + sin(engine.simTimeSec * 22f) * 6f) * d
                val pA = (195 * engine.shuttlePlasmaIntensity01).toInt().coerceIn(20, 225)
                fillPaint.shader = RadialGradient(
                    p0[0], p0[1], pR,
                    intArrayOf(
                        Color.argb(pA, 255, 250, 220),
                        Color.argb((pA * 0.85f).toInt(), 255, 118, 42),
                        Color.argb((pA * 0.45f).toInt(), 217, 70, 239),
                        0x00000000,
                    ),
                    floatArrayOf(0f, 0.34f, 0.68f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(p0[0], p0[1], pR, fillPaint)
                fillPaint.shader = null
            }
            for (side in floatArrayOf(-1f, 1f)) {
                val wx0 = engine.posX - engine.fwdX * 2.5f + engine.rightX * (side * 10.5f) - engine.upX * 0.8f
                val wy0 = engine.posY - engine.fwdY * 2.5f + engine.rightY * (side * 10.5f) - engine.upY * 0.8f
                val wz0 = engine.posZ - engine.fwdZ * 2.5f + engine.rightZ * (side * 10.5f) - engine.upZ * 0.8f
                proj(wx0, wy0, wz0, w, h, p0)
                proj(wx0 - engine.fwdX * 22f, wy0 - engine.fwdY * 22f, wz0 - engine.fwdZ * 22f, w, h, p1)
                if (p0[3] > 0.5f && p1[3] > 0.5f) {
                    linePaint.strokeWidth = (4.5f + 5.5f * engine.shuttlePlasmaIntensity01) * d
                    linePaint.color = Color.argb((175 * engine.shuttlePlasmaIntensity01).toInt().coerceIn(25, 195), 255, 138, 62)
                    canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                }
            }
        }
        // Deployed Runway Drag Chute during Shuttle Rollout
        if (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase == ShuttleReentryPhase.RUNWAY_FINAL_APPROACH &&
            engine.shuttleTouchdownDone && engine.shuttleRunwaySpeedMps > 8f
        ) {
            proj(engine.posX - engine.fwdX * 14f, engine.posY - engine.fwdY * 14f, engine.posZ - engine.fwdZ * 14f + 1.2f, w, h, p0)
            proj(engine.posX - engine.fwdX * 30f, engine.posY - engine.fwdY * 30f, engine.posZ - engine.fwdZ * 30f + 2.4f, w, h, p1)
            if (p0[3] > 0.5f && p1[3] > 0.5f) {
                linePaint.strokeWidth = 1.6f * d; linePaint.color = 0xFFE2E8F0.toInt()
                canvas.drawLine(p0[0], p0[1], p1[0], p1[1], linePaint)
                fillPaint.shader = null; fillPaint.color = 0xEEFB923C.toInt()
                canvas.drawCircle(p1[0], p1[1], 11f * d, fillPaint)
                fillPaint.color = 0xFFF8FAFC.toInt()
                canvas.drawCircle(p1[0], p1[1], 6.5f * d, fillPaint)
            }
        }

        // Active Methalox / Lunar Hover / RCS Thruster Plume
        if (engine.rcsPlumeActivity01 > 0.05f) {
            val isLunar = engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING
            val plumeWx = if (isLunar) engine.posX - engine.upX * 1.4f else engine.posX - engine.fwdX * 3.6f
            val plumeWy = if (isLunar) engine.posY - engine.upY * 1.4f else engine.posY - engine.fwdY * 3.6f
            val plumeWz = if (isLunar) engine.posZ - engine.upZ * 1.4f else engine.posZ - engine.fwdZ * 3.6f
            proj(plumeWx, plumeWy, plumeWz, w, h, p0)
            if (p0[3] > 0.5f) {
                val pRad = (8f + 16f * engine.rcsPlumeActivity01) * d
                fillPaint.shader = RadialGradient(
                    p0[0], p0[1], pRad,
                    intArrayOf(
                        Color.argb(235, 255, 255, 255),
                        if (isLunar) 0xCCFB923C.toInt() else 0xCC38BDF8.toInt(),
                        0x00000000,
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(p0[0], p0[1], pRad, fillPaint)
                fillPaint.shader = null
            }
        }
    }

    private val skyPalette9 = FloatArray(9)

    private fun drawShuttleEarthRunwayScene3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        val isPlasma = engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY
        val horizY = (h * 0.44f - engine.pitchRad * h * 0.42f).coerceIn(h * 0.14f, h * 0.76f)
        if (isPlasma) {
            // Continuous atmospheric sky blend driven by altitude (126 km vacuum -> 12 km sunlit upper troposphere)
            com.senvia.workspace.render.SenviaAtmospherePalette.evaluateSkyColors(
                altitudeKm = engine.shuttleAltitudeKm,
                sunAltDeg = 14f,
                overcast01 = 0.04f,
                out9 = skyPalette9,
            )
            val zCol = Color.rgb((skyPalette9[0] * 255).toInt(), (skyPalette9[1] * 255).toInt(), (skyPalette9[2] * 255).toInt())
            val hCol = Color.rgb((skyPalette9[3] * 255).toInt(), (skyPalette9[4] * 255).toInt(), (skyPalette9[5] * 255).toInt())
            val glowWarm = Color.rgb(
                (18 + 216 * engine.shuttlePlasmaIntensity01).toInt().coerceIn(0, 255),
                (38 + 64 * engine.shuttlePlasmaIntensity01).toInt().coerceIn(0, 255),
                (92 - 48 * engine.shuttlePlasmaIntensity01).toInt().coerceIn(0, 255),
            )
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(zCol, hCol, glowWarm),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, fillPaint)
            fillPaint.shader = null
            val starA = com.senvia.workspace.render.SenviaAtmospherePalette.reentryStarAlpha(engine.shuttleAltitudeKm)
            drawDeepSpaceStarfieldAndSun(canvas, w, h, d, alphaMul = starA)
            // True 3D descent-coupled 7-continent Earth sphere rising into the Shuttle horizon!
            drawSpinningEarthGlobeWithSevenContinents(canvas, w, h, d)
            // High-speed Mach plasma ionized flow streaks streaming past viewport
            if (engine.shuttlePlasmaIntensity01 > 0.05f) {
                linePaint.strokeWidth = 2.0f * d
                for (s in 0 until 22) {
                    val u = ((s * 0.173f + engine.simTimeSec * (1.8f + (s % 4) * 0.45f)) % 1.0f)
                    val sx = w * (0.08f + ((s * 37) % 84) / 100f)
                    val sy = u * h
                    linePaint.color = Color.argb(((110 + (s % 4) * 30) * engine.shuttlePlasmaIntensity01).toInt().coerceIn(18, 215), 255, 165, 84)
                    canvas.drawLine(sx, sy, sx + (sx - w * 0.5f) * 0.14f, sy - 42f * d, linePaint)
                }
            }
            return
        }

        // Daylight Coastal Florida Sky & Shuttle Landing Facility Runway 15
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, horizY.coerceAtLeast(10f),
            intArrayOf(0xFF0C4A8A.toInt(), 0xFF38BDF8.toInt(), 0xFFBAE6FD.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, horizY, fillPaint)
        fillPaint.shader = LinearGradient(
            0f, horizY, 0f, h,
            intArrayOf(0xFF1D4D3E.toInt(), 0xFF163D30.toInt(), 0xFF0F2C22.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, horizY, w, h, fillPaint)
        fillPaint.shader = null

        GrovePiTessellationMath.beginTriangleBatch()
        // Coastal Spaceport Apron & 1400m Asphalt Runway 15 Slab (X = 0..1400m, Y = -28..+28m, Z = 0)
        for (seg in 0 until 14) {
            val x0 = seg * 100f
            val x1 = x0 + 100f
            val rCol = if ((seg and 1) == 0) 0xFF2B3440.toInt() else 0xFF242C36.toInt()
            pushWorldQuad(x0, -28f, 0f, x1, -28f, 0f, x1, 28f, 0f, x0, 28f, 0f, rCol, w, h)
            // Crisp white runway centerline dashes & edge lines
            pushWorldQuad(x0 + 18f, -1.2f, 0.08f, x0 + 68f, -1.2f, 0.08f, x0 + 68f, 1.2f, 0.08f, x0 + 18f, 1.2f, 0.08f, 0xFFF8FAFC.toInt(), w, h)
            pushWorldQuad(x0, -25.8f, 0.08f, x1, -25.8f, 0.08f, x1, -24.5f, 0.08f, x0, -24.5f, 0.08f, 0xFFE2E8F0.toInt(), w, h)
            pushWorldQuad(x0, 24.5f, 0.08f, x1, 24.5f, 0.08f, x1, 25.8f, 0.08f, x0, 25.8f, 0.08f, 0xFFE2E8F0.toInt(), w, h)
        }
        // Atlantic Ocean shoreline flanking east edge + touchdown aiming-point blocks
        pushWorldQuad(-1600f, 220f, -0.04f, 2400f, 220f, -0.04f, 2400f, 920f, -0.04f, -1600f, 920f, -0.04f, 0xFF0284C7.toInt(), w, h)
        pushWorldQuad(290f, -19f, 0.12f, 345f, -19f, 0.12f, 345f, -9f, 0.12f, 290f, -9f, 0.12f, 0xFFFFFFFF.toInt(), w, h)
        pushWorldQuad(290f, 9f, 0.12f, 345f, 9f, 0.12f, 345f, 19f, 0.12f, 290f, 19f, 0.12f, 0xFFFFFFFF.toInt(), w, h)
        // White Threshold Piano-Key Stripes at X = 10..42m
        for (k in -4..4) {
            if (k == 0) continue
            val ky = k * 5.2f
            pushWorldQuad(10f, ky - 1.4f, 0.1f, 44f, ky - 1.4f, 0.1f, 44f, ky + 1.4f, 0.1f, 10f, ky + 1.4f, 0.1f, 0xFFFFFFFF.toInt(), w, h)
        }
        // Orbiter Processing Hangars & Control Tower flanking Runway 15
        pushOrientedBox(420f, 82f, 16f, 52f, 26f, 16f, 0xFFCBD5E1.toInt(), 1.0f, w, h)
        pushOrientedBox(580f, 82f, 14f, 44f, 22f, 14f, 0xFFE2E8F0.toInt(), 1.0f, w, h)
        pushOrientedBox(310f, -72f, 24f, 12f, 12f, 24f, 0xFF94A3B8.toInt(), 1.0f, w, h)
        pushOrientedBox(310f, -72f, 50f, 16f, 16f, 5.5f, 0xFF38BDF8.toInt(), 1.1f, w, h)
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)

        // Glowing PAPI Glide-Slope Beacons & Runway Approach Lead-in Strobes
        for (i in 0 until 4) {
            proj(160f, -38f - i * 8.5f, 1.8f, w, h, p0)
            if (p0[3] > 2f) {
                val tooLow = (engine.posZ / (-engine.posX).coerceAtLeast(40f)) < (0.14f + i * 0.025f)
                fillPaint.color = if (tooLow) 0xFFEF4444.toInt() else 0xFFFFFFFF.toInt()
                canvas.drawCircle(p0[0], p0[1], 4.8f * d, fillPaint)
            }
        }
        for (s in 1..6) {
            proj(-s * 75f, 0f, 0.6f, w, h, p0)
            if (p0[3] > 2f) {
                val flash = (((engine.simTimeSec * 8f).toInt() + s) % 6) == 0
                fillPaint.color = if (flash) 0xFFFFFFFF.toInt() else 0xAA38BDF8.toInt()
                canvas.drawCircle(p0[0], p0[1], (if (flash) 6.5f else 3.2f) * d, fillPaint)
            }
        }
    }

    private fun drawLunarColonySurfaceScene3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        // 1) Brilliant Blue-White Earth Hanging in Pitch-Black Lunar Sky!
        proj(engine.posX + 2400f, engine.posY - 950f, engine.posZ + 1350f, w, h, p0)
        if (p0[3] > 20f) {
            val eR = 38f * d
            fillPaint.shader = RadialGradient(
                p0[0] - eR * 0.25f, p0[1] - eR * 0.25f, eR * 1.45f,
                intArrayOf(0xFFE0F2FE.toInt(), 0xFF0284C7.toInt(), 0xFF0C4A6E.toInt(), 0x00000000),
                floatArrayOf(0f, 0.45f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(p0[0], p0[1], eR * 1.45f, fillPaint)
            fillPaint.shader = null
        }

        // 2) Sculpted Cratered Grey Lunar Regolith Surface Mesh
        GrovePiTessellationMath.beginTriangleBatch()
        val gridHalf = 360f
        val step = 45f
        var gx = -gridHalf
        while (gx < gridHalf) {
            var gy = -gridHalf
            while (gy < gridHalf) {
                val z00 = engine.lunarSurfaceHeightAt(gx, gy)
                val z10 = engine.lunarSurfaceHeightAt(gx + step, gy)
                val z11 = engine.lunarSurfaceHeightAt(gx + step, gy + step)
                val z01 = engine.lunarSurfaceHeightAt(gx, gy + step)
                val mx = gx + step * 0.5f
                val my = gy + step * 0.5f
                val zm = engine.lunarSurfaceHeightAt(mx, my)
                val inPadZone = hypot(mx, my) < 58f
                val baseRgb = if (inPadZone) 0xFF6B7280.toInt() else 0xFF8B929B.toInt()
                val c00 = GrovePiTessellationMath.scaleColorRgb(baseRgb, (0.72f + (z10 - z00 + z01 - z00) * 0.045f).coerceIn(0.36f, 1.18f), 255)
                val c10 = GrovePiTessellationMath.scaleColorRgb(baseRgb, (0.72f + (z11 - z10 + z10 - z00) * 0.045f).coerceIn(0.36f, 1.18f), 255)
                val c11 = GrovePiTessellationMath.scaleColorRgb(baseRgb, (0.72f + (z11 - z01 + z11 - z10) * 0.045f).coerceIn(0.36f, 1.18f), 255)
                val c01 = GrovePiTessellationMath.scaleColorRgb(baseRgb, (0.72f + (z11 - z01 + z01 - z00) * 0.045f).coerceIn(0.36f, 1.18f), 255)
                val cm = GrovePiTessellationMath.scaleColorRgb(baseRgb, (0.72f + (zm - z00) * 0.08f).coerceIn(0.36f, 1.18f), 255)
                val a = boxVerts[0]; val b = boxVerts[1]; val c = boxVerts[2]; val dv = boxVerts[3]; val m = boxVerts[4]
                proj(gx, gy, z00, w, h, a)
                proj(gx + step, gy, z10, w, h, b)
                proj(gx + step, gy + step, z11, w, h, c)
                proj(gx, gy + step, z01, w, h, dv)
                proj(mx, my, zm, w, h, m)
                if (a[3] > 0.4f && b[3] > 0.4f && c[3] > 0.4f && dv[3] > 0.4f && m[3] > 0.4f) {
                    GrovePiTessellationMath.pushTriangle(a[0], a[1], c00, b[0], b[1], c10, m[0], m[1], cm)
                    GrovePiTessellationMath.pushTriangle(b[0], b[1], c10, c[0], c[1], c11, m[0], m[1], cm)
                    GrovePiTessellationMath.pushTriangle(c[0], c[1], c11, dv[0], dv[1], c01, m[0], m[1], cm)
                    GrovePiTessellationMath.pushTriangle(dv[0], dv[1], c01, a[0], a[1], c00, m[0], m[1], cm)
                }
                gy += step
            }
            gx += step
        }

        // 3) Tranquility Colony Base — Illuminated Landing Pad Alpha at (0, 0, 0)
        pushWorldQuad(-22f, -22f, 0.14f, 22f, -22f, 0.14f, 22f, 22f, 0.14f, -22f, 22f, 0.14f, 0xFF334155.toInt(), w, h)
        // Bright Gold-Cyan 'H' Landing Pad Markings
        pushWorldQuad(-11f, -9f, 0.22f, -7.5f, -9f, 0.22f, -7.5f, 9f, 0.22f, -11f, 9f, 0.22f, 0xFFFACC15.toInt(), w, h)
        pushWorldQuad(7.5f, -9f, 0.22f, 11f, -9f, 0.22f, 11f, 9f, 0.22f, 7.5f, 9f, 0.22f, 0xFFFACC15.toInt(), w, h)
        pushWorldQuad(-8f, -1.8f, 0.22f, 8f, -1.8f, 0.22f, 8f, 1.8f, 0.22f, -8f, 1.8f, 0.22f, 0xFFFACC15.toInt(), w, h)

        // 4) Pressurized Geodesic Colony Habitat Domes, Airlock Tunnels, Solar Farm & High-Gain Dish!
        val domeCoords = arrayOf(
            floatArrayOf(46f, -32f, 12.5f, 10.5f),
            floatArrayOf(58f, 6f, 10.0f, 8.5f),
            floatArrayOf(28f, -56f, 9.0f, 7.8f),
        )
        for (dm in domeCoords) {
            val dx = dm[0]; val dy = dm[1]; val rad = dm[2]; val ht = dm[3]
            pushPiCylinder(dx, dy, ht * 0.35f, ht * 0.35f, rad, axis = 2, baseArgb = 0xFFE2E8F0.toInt(), shadeMul = 0.96f, w = w, h = h, segs = 12)
            pushPiCylinder(dx, dy, ht * 0.80f, ht * 0.22f, rad * 0.72f, axis = 2, baseArgb = 0xFFCBD5E1.toInt(), shadeMul = 1.06f, w = w, h = h, segs = 12)
            // Warm glowing habitat viewport ring
            pushPiCylinder(dx, dy, ht * 0.45f, 0.95f, rad * 1.02f, axis = 2, baseArgb = 0xFF38BDF8.toInt(), shadeMul = 1.25f, w = w, h = h, segs = 12)
        }
        // Pressurized connecting airlock tubes between domes
        pushPiCylinder(52f, -13f, 2.8f, 14f, 2.2f, axis = 1, baseArgb = 0xFFF8FAFC.toInt(), shadeMul = 0.95f, w = w, h = h, segs = 10)
        pushPiCylinder(37f, -44f, 2.6f, 11f, 2.0f, axis = 0, baseArgb = 0xFFF8FAFC.toInt(), shadeMul = 0.95f, w = w, h = h, segs = 10)
        // Sun-Tracking Colony Solar Wing Array + Deep-Space Comms Mast
        val lsx = liveSunDirX; val lsy = liveSunDirY; val lsz = liveSunDirZ.coerceAtLeast(0.28f)
        val lsNorm = kotlin.math.sqrt(lsx * lsx + lsy * lsy + lsz * lsz).coerceAtLeast(1e-3f)
        val snX = lsx / lsNorm; val snY = lsy / lsNorm; val snZ = lsz / lsNorm
        val lhLen = kotlin.math.hypot(snX, snY).coerceAtLeast(1e-3f)
        val axX = -snY / lhLen; val axY = snX / lhLen
        val chX = snZ * axY; val chY = -snZ * axX; val chZ = snX * axY - snY * axX
        val pvW = 4.6f; val pvL = 10.2f; val pzBase = 5.4f
        for (si in 0 until 3) {
            val px = -38f - si * 14f; val py = 38f
            pushPiCylinder(px, py, 2.7f, 2.7f, 0.55f, axis = 2, baseArgb = 0xFF94A3B8.toInt(), shadeMul = 1.0f, w = w, h = h, segs = 6)
            val ux = axX * pvW; val uy = axY * pvW
            val vx = chX * pvL; val vy = chY * pvL; val vz = chZ * pvL
            pushWorldQuad(
                px - ux - vx, py - uy - vy, (pzBase - vz).coerceAtLeast(0.9f),
                px + ux - vx, py + uy - vy, (pzBase - vz).coerceAtLeast(0.9f),
                px + ux + vx, py + uy + vy, (pzBase + vz).coerceAtLeast(0.9f),
                px - ux + vx, py - uy + vy, (pzBase + vz).coerceAtLeast(0.9f),
                0xFF1D4ED8.toInt(), w, h,
            )
        }
        pushPiCylinder(44f, 38f, 10f, 10f, 0.9f, axis = 2, baseArgb = 0xFFF4C95D.toInt(), shadeMul = 1.1f, w = w, h = h, segs = 8)
        pushPiCylinder(44f, 38f, 21f, 1.5f, 5.2f, axis = 0, baseArgb = 0xFFF8FAFC.toInt(), shadeMul = 1.15f, w = w, h = h, segs = 10)
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, true, 0x3394A3B8, 0.6f * d, linePaint)

        // Pulsing Emerald/Gold Landing Pad Alpha Corner Beacons
        val pulse = 0.55f + 0.45f * sin(engine.simTimeSec * 5.2f)
        for (bx in floatArrayOf(-21f, 21f)) {
            for (by in floatArrayOf(-21f, 21f)) {
                proj(bx, by, 1.4f, w, h, p0)
                if (p0[3] > 2f) {
                    fillPaint.color = Color.argb((190 + 60 * pulse).toInt().coerceIn(0, 255), 52, 211, 153)
                    canvas.drawCircle(p0[0], p0[1], (5.5f + 2.5f * pulse) * d, fillPaint)
                }
            }
        }
    }

    private fun pushWorldQuad(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        col: Int, w: Float, h: Float,
    ) {
        val a = boxVerts[0]; val b = boxVerts[1]; val c = boxVerts[2]; val dv = boxVerts[3]
        proj(x0, y0, z0, w, h, a)
        proj(x1, y1, z1, w, h, b)
        proj(x2, y2, z2, w, h, c)
        proj(x3, y3, z3, w, h, dv)
        if (a[3] <= 0.4f || b[3] <= 0.4f || c[3] <= 0.4f || dv[3] <= 0.4f) return
        GrovePiTessellationMath.pushTriangle(a[0], a[1], col, b[0], b[1], col, c[0], c[1], col)
        GrovePiTessellationMath.pushTriangle(a[0], a[1], col, c[0], c[1], col, dv[0], dv[1], col)
    }

    private fun drawPeerSpacecraftSw3D(canvas: Canvas, w: Float, h: Float, d: Float) {
        val peers = SenviaMultiplayerNetEngine.activePeersFor("SPACE")
        if (peers.isEmpty()) return
        val sunScale = if (engine.inOrbitalNight) 0.40f else 0.95f
        GrovePiTessellationMath.beginTriangleBatch()
        for (peer in peers) {
            pushPiCylinder(peer.x, peer.y, peer.z, 1.85f, 1.72f, axis = 0, baseArgb = 0xFF38BDF8.toInt(), shadeMul = sunScale, w = w, h = h, segs = 10)
            pushPiCylinder(peer.x + 2.0f, peer.y, peer.z, 0.55f, 1.05f, axis = 0, baseArgb = 0xFFF4C95D.toInt(), shadeMul = sunScale, w = w, h = h, segs = 8)
            pushOrientedBox(peer.x - 1.8f, peer.y, peer.z + 2.0f, 0.9f, 0.1f, 0.35f, 0xFF22D3EE.toInt(), sunScale, w, h)
            pushOrientedBox(peer.x - 1.8f, peer.y, peer.z - 2.0f, 0.9f, 0.1f, 0.35f, 0xFF22D3EE.toInt(), sunScale, w, h)
        }
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, true, 0x6638F8FF, 0.8f * d, linePaint)
    }

    private fun drawCupola7WindowFrame(canvas: Canvas, w: Float, h: Float, d: Float) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val rOuter = min(w, h) * 0.46f
        linePaint.strokeWidth = 10f * d
        linePaint.color = 0xCC0B1620.toInt()
        canvas.drawCircle(cx, cy, rOuter, linePaint)
        linePaint.strokeWidth = 2.5f * d
        linePaint.color = 0xAA38F8FF.toInt()
        canvas.drawCircle(cx, cy, rOuter * 0.54f, linePaint)
        for (i in 0 until 6) {
            val ang = i * (PI.toFloat() / 3f)
            canvas.drawLine(
                cx + cos(ang) * rOuter * 0.54f, cy + sin(ang) * rOuter * 0.54f,
                cx + cos(ang) * rOuter, cy + sin(ang) * rOuter,
                linePaint,
            )
        }
    }

    private fun drawOrbitalHudAndControls(canvas: Canvas, w: Float, h: Float, d: Float) {
        val resp = SenviaResponsiveMetrics.of(context)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val isRace = engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE

        // Center Reticle (Photon Cannon Bore-Sight in Race Mode / PMA-2 Docking Crosshair in ISS Mode)
        linePaint.strokeWidth = 1.4f * d
        linePaint.color = if (isRace) 0xCC22D3EE.toInt() else if (engine.dockedLatched) 0xFF34D399.toInt() else 0xAA38F8FF.toInt()
        canvas.drawLine(cx - 20f * d, cy, cx - 5f * d, cy, linePaint)
        canvas.drawLine(cx + 5f * d, cy, cx + 20f * d, cy, linePaint)
        canvas.drawLine(cx, cy - 20f * d, cx, cy - 5f * d, linePaint)
        canvas.drawLine(cx, cy + 5f * d, cx, cy + 20f * d, linePaint)
        if (isRace) {
            canvas.drawCircle(cx, cy, 14f * d, linePaint)
        }

        // Always-visible top HUD Banner (even in Clean View; only floating world labels are suppressed)
        run {
            hudRect.set(8f * d, 6f * d, min(w - 8f * d, 470f * d), 60f * d)
            fillPaint.color = 0xCC041118.toInt()
            canvas.drawRoundRect(hudRect, 10f * d, 10f * d, fillPaint)
            linePaint.strokeWidth = 1.1f * d
            linePaint.color = if (isRace) SenviaUiChrome.ACCENT_GOLD else if (engine.dockedLatched) 0xFF34D399.toInt() else SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(hudRect, 10f * d, 10f * d, linePaint)

            val sc = canvas.save()
            canvas.clipRect(hudRect.left + 4f * d, hudRect.top, hudRect.right - 4f * d, hudRect.bottom)
            val textX = hudRect.left + 8f * d
            val maxTextW = (hudRect.width() - 16f * d).coerceAtLeast(40f)
            hudPaint.textSize = 10.2f * d
            if (isRace) {
                hudPaint.color = SenviaUiChrome.ACCENT_GOLD
                com.senvia.workspace.ui.SenviaHudText.drawFitted(
                    canvas,
                    "🚀 ASTEROID PHOTON RACE // LAP ${engine.raceLap} • GATE ${engine.activeGateIndex + 1}/12 • ${engine.raceSpeedMps.roundToInt()} m/s",
                    textX, hudRect.top + 16f * d, hudPaint, maxTextW,
                )
                hudPaint.textSize = 9.4f * d
                hudPaint.color = SenviaUiChrome.PRIMARY_CYAN
                com.senvia.workspace.ui.SenviaHudText.drawFitted(
                    canvas,
                    "⚡ ASTEROIDS BLASTED: ${engine.asteroidsDestroyed} • SCORE: ${engine.raceScore} • SHIELD: ${engine.shieldIntegrityPct}%",
                    textX, hudRect.top + 32f * d, hudPaint, maxTextW,
                )
                hudPaint.color = SenviaUiChrome.TEXT_ICE
                com.senvia.workspace.ui.SenviaHudText.drawFitted(
                    canvas,
                    "🌍 Axial Earth Limb: ${engine.subOrbitalContinentLabel} • Hold ⚡ PHOTON to blast rocks!",
                    textX, hudRect.top + 47f * d, hudPaint, maxTextW,
                )
            } else if (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY) {
                hudPaint.color = if (engine.shuttlePhase == ShuttleReentryPhase.WHEEL_STOP_LANDED) 0xFF34D399.toInt() else SenviaUiChrome.ACCENT_GOLD
                com.senvia.workspace.ui.SenviaHudText.drawFitted(
                    canvas,
                    "🛸 SHUTTLE // ${engine.shuttlePhase.badge}",
                    textX, hudRect.top + 16f * d, hudPaint, maxTextW,
                )
                hudPaint.textSize = 9.4f * d
                hudPaint.color = SenviaUiChrome.PRIMARY_CYAN
                val l2 = when (engine.shuttlePhase) {
                    ShuttleReentryPhase.ISS_REDOCK_DEPART -> when {
                        engine.dockedLatched && engine.shuttleBayBerth01 >= 0.99f -> "✓ CAPSULE STOWED IN SHUTTLE BAY • BAY DOORS SEALED FOR RE-ENTRY!"
                        engine.dockedLatched && engine.shuttleBayBerth01 > 0.72f -> "🦾 CANADARM FOLDED • CLOSING PAYLOAD BAY DOORS (${((1f - engine.shuttleBayDoorsOpen01) * 100f).roundToInt()}%)..."
                        engine.dockedLatched -> "🦾 CANADARM LOWERING CAPSULE INTO BAY CRADLE (${(engine.shuttleBayBerth01 / 0.65f * 100f).coerceAtMost(100f).roundToInt()}%)..."
                        else -> "BAY GRAPPLE RNG ${"%.1f".format(Locale.US, engine.pma2RangeM)}m • HORIZ ERR ${"%.1f".format(Locale.US, engine.lateralErrorM)}m • BAY DOORS OPEN"
                    }
                    ShuttleReentryPhase.PLASMA_REENTRY -> String.format(
                        Locale.US,
                        "ALT %.1fkm • M%.1f • ENTRY γ %+.1f° (SAFE -8°..-3°) • TPS %d°C",
                        engine.shuttleAltitudeKm,
                        engine.shuttleMach,
                        engine.shuttleEntryDeclinationDeg,
                        engine.shuttleHeatC.roundToInt(),
                    )
                    ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> "ALT ${engine.posZ.roundToInt()}m • IAS ${(engine.shuttleRunwaySpeedMps * 1.944f).roundToInt()}kt • RWY 15 DIST ${(-engine.posX).roundToInt()}m"
                    ShuttleReentryPhase.WHEEL_STOP_LANDED -> "✓ MISSION COMPLETE • SAFE TOUCHDOWN ON SHUTTLE LANDING FACILITY RWY 15"
                }
                com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, l2, textX, hudRect.top + 32f * d, hudPaint, maxTextW)
                hudPaint.color = when {
                    engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY && engine.shuttleReentryOutcome != ShuttleReentryOutcome.NOMINAL -> 0xFFF87171.toInt()
                    engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY && (engine.shuttleEntryDeclinationDeg > -2.8f || engine.shuttleEntryDeclinationDeg < -8.6f) -> 0xFFFACC15.toInt()
                    else -> SenviaUiChrome.TEXT_ICE
                }
                val l3 = when (engine.shuttlePhase) {
                    ShuttleReentryPhase.ISS_REDOCK_DEPART -> if (engine.dockedLatched && engine.shuttleBayBerth01 >= 0.99f) {
                        "Shuttle bay sealed — Tap [🔥 DE-ORBIT] for Earth re-entry or [🚀 RELEASE]!"
                    } else if (engine.dockedLatched) {
                        "Robotic payload bay arm berthing Crew Capsule into Shuttle bay..."
                    } else {
                        "Fly Capsule into dorsal Canadarm box above open Shuttle Bay (or tap [🔗 GRAPPLE])!"
                    }
                    ShuttleReentryPhase.PLASMA_REENTRY -> when (engine.shuttleReentryOutcome) {
                        ShuttleReentryOutcome.SKIPPED_TO_SPACE -> "☄ SKIPPED OFF ATMOSPHERE INTO SPACE! Tap [↺ RETRY] to re-enter."
                        ShuttleReentryOutcome.BURNED_UP -> "🔥 HEAT SHIELD BREACHED — BURNED UP! Tap [↺ RETRY] to re-enter."
                        ShuttleReentryOutcome.NOMINAL -> when {
                            engine.shuttleEntryDeclinationDeg > -2.8f -> "⚠ TOO SHALLOW (SKIP-OFF RISK)! Pitch Nose DOWN into -8°..-3° corridor!"
                            engine.shuttleEntryDeclinationDeg < -8.6f -> "🔥 TOO STEEP (BURN-UP RISK)! Pitch Nose UP into -8°..-3° corridor!"
                            else -> "✓ IN SAFE ENTRY CORRIDOR (-8°..-3°) — Pitch Stick adjusts γ, [📐 CORR AP] holds trim"
                        }
                    }
                    ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> "Align RWY 15 centerline, flare nose before touchdown, toggle [🪂 BRAKE] on rollout!"
                    ShuttleReentryPhase.WHEEL_STOP_LANDED -> "Tap [↺ REPLAY] to fly ISS Redock → Earth Landing again."
                }
                com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, l3, textX, hudRect.top + 47f * d, hudPaint, maxTextW)
            } else if (engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING) {
                hudPaint.color = if (engine.lunarTouchdownDone) 0xFF34D399.toInt() else SenviaUiChrome.PRIMARY_CYAN
                com.senvia.workspace.ui.SenviaHudText.drawFitted(
                    canvas,
                    "🌙 ${engine.lunarPhase.badge}",
                    textX, hudRect.top + 16f * d, hudPaint, maxTextW,
                )
                hudPaint.textSize = 9.4f * d
                hudPaint.color = SenviaUiChrome.ACCENT_GOLD
                val l2 = if (engine.lunarTouchdownDone) {
                    "✓ TOUCHDOWN SCORE: ${engine.lunarTouchdownScore} • PAD OFFSET ${"%.1f".format(Locale.US, engine.lunarPadRangeM)}m • FUEL ${"%.1f".format(Locale.US, engine.rcsPropellantKg)}kg"
                } else {
                    "AGL ${"%.1f".format(Locale.US, engine.lunarAltitudeAglM)}m • VSI ${"%+.1f".format(Locale.US, engine.lunarVerticalSpeedMps)}m/s • PAD RNG ${"%.0f".format(Locale.US, engine.lunarPadRangeM)}m"
                }
                com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, l2, textX, hudRect.top + 32f * d, hudPaint, maxTextW)
                hudPaint.color = SenviaUiChrome.TEXT_ICE
                val l3 = if (engine.lunarTouchdownDone) {
                    "Tranquility Colony airlock pressurized — Welcome to the Moon! Tap [↺ RE-DESCEND]."
                } else {
                    "1/6G Powered Descent • Hold [🔥 HOVER] or tap [🛸 AUTO-HOVER] to land on Pad Alpha!"
                }
                com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, l3, textX, hudRect.top + 47f * d, hudPaint, maxTextW)
            } else {
                hudPaint.color = if (engine.dockedLatched) 0xFF34D399.toInt() else SenviaUiChrome.PRIMARY_CYAN
                val latchBanner = if (engine.dockedLatched) {
                    "🛰 PMA-2 ${engine.dockingMissionPhase.badge} (${engine.payloadTransferPct.roundToInt()}%)"
                } else {
                    "LEO ${OrbitalIssSpaceEngine.LEO_ALTITUDE_KM}km • PMA-2 RNG ${"%.1f".format(Locale.US, engine.pma2RangeM)}m • LAT ERR ${"%.2f".format(Locale.US, engine.lateralErrorM)}m"
                }
                com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, latchBanner, textX, hudRect.top + 16f * d, hudPaint, maxTextW)

                hudPaint.textSize = 9.4f * d
                hudPaint.color = SenviaUiChrome.ACCENT_GOLD
                val line2 = if (engine.dockedLatched) {
                    "📦 Manifest: ${engine.activePayloadTitle} • Delivered: ${engine.deliveredPayloadsCount}"
                } else {
                    "🌍 ${engine.subOrbitalContinentLabel} • CLS ${"%+.2f".format(Locale.US, engine.pma2ClosureMps)} m/s • ${engine.dockingMissionPhase.badge}"
                }
                com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, line2, textX, hudRect.top + 32f * d, hudPaint, maxTextW)

                hudPaint.color = SenviaUiChrome.TEXT_ICE
                val line3 = if (engine.dockedLatched) {
                    if (engine.payloadTransferPct >= 100f) "Cargo secured in Harmony Node-2 — Tap [⏏ UNDOCK] to separate!"
                    else "Hard-mate hooks locked — Tap [📦 DELIVER] to transfer payload!"
                } else {
                    "${engine.activeScenarioName} • ${if (engine.autoDockAutopilot) "AUTO-DOCK AP" else if (engine.alignPortAssistLatched) "PORT ALIGN HOLD" else "Manual 6-DOF"}"
                }
                com.senvia.workspace.ui.SenviaHudText.drawFitted(canvas, line3, textX, hudRect.top + 47f * d, hudPaint, maxTextW)
            }
            canvas.restoreToCount(sc)
        }

        // Enlarged Responsive Twin-Thumb 6-DOF / Starfighter Pads + Large Photon Cannon & Afterburner Triggers!
        val padSize = (min(w * 0.31f, 138f * d * (resp.controlScale / 1.25f))).coerceIn(104f * d, 168f * d)
        val margin = 12f * d
        leftPadRect.set(margin, h - padSize - margin, margin + padSize, h - margin)
        rightPadRect.set(w - padSize - margin, h - padSize - margin, w - margin, h - margin)
        val lTitle = if (isRace) "THROTTLE / STRAFE" else "L-RCS (▲FWD ◄►LAT)"
        val rTitle = if (isRace) "STEER / PITCH" else "R-RCS (▲▼Z ◄►YAW)"
        drawRcsThumbPad(canvas, leftPadRect, leftThumbNx, leftThumbNy, lTitle, d)
        drawRcsThumbPad(canvas, rightPadRect, rightThumbNx, rightThumbNy, rTitle, d)

        // Ergonomic High-Visibility Multi-Touch Triggers cleanly separated above Left & Right Sticks
        val spanW = max(144f * d, padSize)
        val trigH = 42f * d
        val rowGapY = 20f * d
        val autoW = 58f * d
        val mainTrigW = (spanW - autoW - 5f * d).coerceAtLeast(82f * d)

        val rTop = rightPadRect.top - trigH - rowGapY
        val rBot = rightPadRect.top - rowGapY
        val lTop = leftPadRect.top - trigH - rowGapY
        val lBot = leftPadRect.top - rowGapY

        // Left Trigger Group: [🚀 BOOST FWD] (hold) + [HOLD] latch
        boostRect.set(leftPadRect.left, lTop, leftPadRect.left + mainTrigW, lBot)
        boostLatchRect.set(boostRect.right + 5f * d, lTop, boostRect.right + 5f * d + autoW, lBot)

        val boostActiveNow = engine.afterburnerHeld || engine.issForwardBoostLatched
        fillPaint.color = if (boostActiveNow) 0xEE9A3412.toInt() else 0xDE102330.toInt()
        canvas.drawRoundRect(boostRect, 11f * d, 11f * d, fillPaint)
        linePaint.strokeWidth = 2.0f * d
        linePaint.color = if (boostActiveNow) 0xFFFDE047.toInt() else SenviaUiChrome.ACCENT_GOLD
        canvas.drawRoundRect(boostRect, 11f * d, 11f * d, linePaint)
        hudPaint.textSize = 10.4f * d
        hudPaint.color = 0xFFFFFFFF.toInt()
        val bTxt = when {
            isRace -> "🔥 BOOST"
            engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING -> "🔥 HOVER THRUST"
            engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase == ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> "🔥 GO-AROUND"
            else -> "🚀 BOOST FWD"
        }
        canvas.drawText(bTxt, boostRect.centerX() - hudPaint.measureText(bTxt) * 0.5f, boostRect.centerY() + 3.8f * d, hudPaint)

        fillPaint.color = if (engine.issForwardBoostLatched) 0xEEB45309.toInt() else 0xDE0F1E2E.toInt()
        canvas.drawRoundRect(boostLatchRect, 11f * d, 11f * d, fillPaint)
        linePaint.color = if (engine.issForwardBoostLatched) 0xFFFDE047.toInt() else SenviaUiChrome.BORDER_TEAL
        canvas.drawRoundRect(boostLatchRect, 11f * d, 11f * d, linePaint)
        hudPaint.textSize = 9.8f * d
        hudPaint.color = if (engine.issForwardBoostLatched) 0xFFFFFFFF.toInt() else 0xFFFDE047.toInt()
        val blTxt = if (engine.issForwardBoostLatched) "HOLD●" else "HOLD"
        canvas.drawText(blTxt, boostLatchRect.centerX() - hudPaint.measureText(blTxt) * 0.5f, boostLatchRect.centerY() + 3.6f * d, hudPaint)

        val lfH = 38f * d
        if (isRace) {
            issDockActionRect.setEmpty()
            issSecondaryActionRect.setEmpty()
            retroBrakeRect.setEmpty()

            photonAutoRect.set(rightPadRect.right - autoW, rTop, rightPadRect.right, rBot)
            firePhotonRect.set(photonAutoRect.left - 5f * d - mainTrigW, rTop, photonAutoRect.left - 5f * d, rBot)

            val photonFiringNow = engine.photonTriggerHeld || engine.photonAutoFireLatched
            fillPaint.color = if (engine.photonTriggerHeld) 0xEE0E7490.toInt() else 0xDE1E1B4B.toInt()
            canvas.drawRoundRect(firePhotonRect, 11f * d, 11f * d, fillPaint)
            linePaint.color = if (photonFiringNow) 0xFFFFFFFF.toInt() else 0xFF22D3EE.toInt()
            canvas.drawRoundRect(firePhotonRect, 11f * d, 11f * d, linePaint)
            hudPaint.textSize = 10.6f * d
            hudPaint.color = 0xFFFFFFFF.toInt()
            val pTxt = "⚡ PHOTON"
            canvas.drawText(pTxt, firePhotonRect.centerX() - hudPaint.measureText(pTxt) * 0.5f, firePhotonRect.centerY() + 3.8f * d, hudPaint)

            fillPaint.color = if (engine.photonAutoFireLatched) 0xEE059669.toInt() else 0xDE0F1E2E.toInt()
            canvas.drawRoundRect(photonAutoRect, 11f * d, 11f * d, fillPaint)
            linePaint.color = if (engine.photonAutoFireLatched) 0xFF6EE7B7.toInt() else SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(photonAutoRect, 11f * d, 11f * d, linePaint)
            hudPaint.textSize = 9.8f * d
            hudPaint.color = if (engine.photonAutoFireLatched) 0xFFFFFFFF.toInt() else 0xFFF8FAFC.toInt()
            val aTxt = if (engine.photonAutoFireLatched) "AUTO●" else "AUTO"
            canvas.drawText(aTxt, photonAutoRect.centerX() - hudPaint.measureText(aTxt) * 0.5f, photonAutoRect.centerY() + 3.6f * d, hudPaint)

            leftPhotonFireRect.set(leftPadRect.left, lTop - lfH - 6f * d, boostLatchRect.right, lTop - 6f * d)
            fillPaint.color = if (leftPhotonPointerId != -1) 0xEE0E7490.toInt() else 0xD81E1B4B.toInt()
            canvas.drawRoundRect(leftPhotonFireRect, 11f * d, 11f * d, fillPaint)
            linePaint.color = 0xFF22D3EE.toInt()
            canvas.drawRoundRect(leftPhotonFireRect, 11f * d, 11f * d, linePaint)
            hudPaint.textSize = 10.2f * d
            hudPaint.color = 0xFFFFFFFF.toInt()
            val lfTxt = "⚡ LEFT FIRE PHOTON"
            canvas.drawText(lfTxt, leftPhotonFireRect.centerX() - hudPaint.measureText(lfTxt) * 0.5f, leftPhotonFireRect.centerY() + 3.6f * d, hudPaint)
        } else {
            firePhotonRect.setEmpty()
            photonAutoRect.setEmpty()
            leftPhotonFireRect.setEmpty()

            retroBrakeRect.set(leftPadRect.left, lTop - lfH - 6f * d, boostLatchRect.right, lTop - 6f * d)
            fillPaint.color = if (engine.retroBrakeHeld) 0xEE0284C7.toInt() else 0xDE0F2430.toInt()
            canvas.drawRoundRect(retroBrakeRect, 11f * d, 11f * d, fillPaint)
            linePaint.color = if (engine.retroBrakeHeld) 0xFFFFFFFF.toInt() else SenviaUiChrome.PRIMARY_CYAN
            canvas.drawRoundRect(retroBrakeRect, 11f * d, 11f * d, linePaint)
            hudPaint.textSize = 10.2f * d
            hudPaint.color = 0xFFFFFFFF.toInt()
            val rbTxt = if (engine.retroBrakeHeld) "⏪ BRAKING RCS●" else "⏪ RETRO BRAKE"
            canvas.drawText(rbTxt, retroBrakeRect.centerX() - hudPaint.measureText(rbTxt) * 0.5f, retroBrakeRect.centerY() + 3.6f * d, hudPaint)

            val fsSp = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
            val secW = max(w * 0.25f, 92f * d).coerceAtMost(spanW * 0.48f)
            val priW = max(w * 0.25f, spanW - secW - 5f * d).coerceAtMost(spanW - secW - 4f * d).coerceAtLeast(80f * d)
            issSecondaryActionRect.set(rightPadRect.right - secW, rTop, rightPadRect.right, rBot)
            issDockActionRect.set(issSecondaryActionRect.left - 5f * d - priW, rTop, issSecondaryActionRect.left - 5f * d, rBot)

            val canSoftCapture = !engine.dockedLatched && engine.pma2RangeM <= 14.5f && engine.lateralErrorM <= 4.2f
            fillPaint.color = when {
                engine.dockedLatched && engine.payloadTransferPct >= 100f -> 0xEE059669.toInt()
                engine.dockedLatched -> 0xEE0284C7.toInt()
                canSoftCapture || engine.autoDockAutopilot -> 0xEE0D9488.toInt()
                else -> 0xDE102632.toInt()
            }
            canvas.drawRoundRect(issDockActionRect, 11f * d, 11f * d, fillPaint)
            linePaint.color = if (engine.dockedLatched || canSoftCapture) 0xFF6EE7B7.toInt() else SenviaUiChrome.PRIMARY_CYAN
            canvas.drawRoundRect(issDockActionRect, 11f * d, 11f * d, linePaint)
            hudPaint.textSize = 11.4f * d * fsSp
            hudPaint.color = 0xFFFFFFFF.toInt()
            val priTxt = when (engine.simMode) {
                SpaceSimMode.SHUTTLE_REDOCK_REENTRY -> when (engine.shuttlePhase) {
                    ShuttleReentryPhase.ISS_REDOCK_DEPART -> when {
                        engine.dockedLatched && engine.shuttleBayBerth01 >= 0.95f -> "🔥 DE-ORBIT"
                        engine.dockedLatched -> "🦾 STOWING..."
                        canSoftCapture -> "🔗 GRAPPLE"
                        engine.autoDockAutopilot -> "🛰 SHUTTLE AP●"
                        else -> "🛰 AUTO-DOCK"
                    }
                    ShuttleReentryPhase.PLASMA_REENTRY -> when {
                        engine.shuttleReentryOutcome != ShuttleReentryOutcome.NOMINAL -> "↺ RETRY ENTRY"
                        engine.shuttleEntryCorridorAssist -> "📐 CORR AP●"
                        else -> "📐 CORR AP"
                    }
                    ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> if (engine.shuttleGearDeployed) "🛞 GEAR DN●" else "🛞 GEAR"
                    ShuttleReentryPhase.WHEEL_STOP_LANDED -> "↺ REPLAY"
                }
                SpaceSimMode.LUNAR_COLONY_LANDING -> when {
                    engine.lunarTouchdownDone -> "↺ RE-DESCEND"
                    engine.lunarAutoHoverAssist -> "🛸 HOVER AP●"
                    else -> "🛸 AUTO-HOVER"
                }
                else -> when (engine.dockingMissionPhase) {
                    IssDockingMissionPhase.SOFT_CAPTURE_LATCHING -> "1/6 CONNECT..."
                    IssDockingMissionPhase.CLAMPING_HARD_MATE -> "2/6 CLAMPING..."
                    IssDockingMissionPhase.PORTHOLE_OPENING -> "3/6 HATCH OPEN..."
                    IssDockingMissionPhase.HARD_DOCKED_READY -> "📦 4/6 CARGO"
                    IssDockingMissionPhase.TRANSFERRING_PAYLOAD -> "📦 ${engine.payloadTransferPct.roundToInt()}%..."
                    IssDockingMissionPhase.PAYLOAD_DELIVERED -> "5/6 CLOSE HATCH"
                    IssDockingMissionPhase.PORTHOLE_CLOSING -> "5/6 SEALING..."
                    IssDockingMissionPhase.UNDOCKING_SEPARATION -> "6/6 DETACH..."
                    IssDockingMissionPhase.RETURN_TO_SHUTTLE -> "🛸 TO SHUTTLE"
                    else -> if (engine.autoDockAutopilot) "🛰 AUTO-DOCK●" else "🛰 AUTO-DOCK"
                }
            }
            canvas.drawText(priTxt, issDockActionRect.centerX() - hudPaint.measureText(priTxt) * 0.5f, issDockActionRect.centerY() + 4.0f * d * fsSp, hudPaint)

            fillPaint.color = when {
                engine.dockedLatched -> 0xEEB45309.toInt()
                engine.shuttleAirbrakeLatched || engine.alignPortAssistLatched -> 0xEE0F766E.toInt()
                else -> 0xDE0F1E2E.toInt()
            }
            canvas.drawRoundRect(issSecondaryActionRect, 11f * d, 11f * d, fillPaint)
            linePaint.color = if (engine.dockedLatched) 0xFFFDE047.toInt() else if (engine.shuttleAirbrakeLatched) 0xFF38BDF8.toInt() else SenviaUiChrome.BORDER_TEAL
            canvas.drawRoundRect(issSecondaryActionRect, 11f * d, 11f * d, linePaint)
            hudPaint.textSize = 10.6f * d * fsSp
            hudPaint.color = 0xFFFFFFFF.toInt()
            val secTxt = when (engine.simMode) {
                SpaceSimMode.SHUTTLE_REDOCK_REENTRY -> when (engine.shuttlePhase) {
                    ShuttleReentryPhase.ISS_REDOCK_DEPART -> if (engine.dockedLatched) "🚀 RELEASE" else if (engine.alignPortAssistLatched) "ALIGN●" else "🎯 ALIGN"
                    ShuttleReentryPhase.PLASMA_REENTRY -> if (engine.shuttleReentryOutcome != ShuttleReentryOutcome.NOMINAL) "↺ RETRY" else if (engine.shuttleAirbrakeLatched) "🛡 BRK●" else "🛡 AIRBRK"
                    ShuttleReentryPhase.RUNWAY_FINAL_APPROACH -> if (engine.shuttleAirbrakeLatched) "🪂 BRK●" else "🪂 BRAKE"
                    ShuttleReentryPhase.WHEEL_STOP_LANDED -> "🛰 ORBIT"
                }
                SpaceSimMode.LUNAR_COLONY_LANDING -> if (engine.alignPortAssistLatched) "ALIGN●" else "🎯 ALIGN"
                else -> if (engine.dockedLatched) "⏏ UNDOCK" else if (engine.alignPortAssistLatched) "ALIGN●" else "🎯 ALIGN"
            }
            canvas.drawText(secTxt, issSecondaryActionRect.centerX() - hudPaint.measureText(secTxt) * 0.5f, issSecondaryActionRect.centerY() + 3.8f * d * fsSp, hudPaint)

            // Stage 131: Dedicated Atmospheric Entry Declination Corridor HUD Gauge during PLASMA_REENTRY!
            if (engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY && engine.shuttlePhase == ShuttleReentryPhase.PLASMA_REENTRY) {
                val gaugeH = min(156f * d, (rTop - 78f * d).coerceAtLeast(96f * d))
                val gaugeW = 20f * d
                val gaugeX = w - 82f * d
                val gaugeTop = (cy - gaugeH * 0.52f).coerceIn(66f * d, (rTop - gaugeH - 8f * d).coerceAtLeast(66f * d))
                val gaugeBot = gaugeTop + gaugeH
                // Panel backing
                hudRect.set(gaugeX - 38f * d, gaugeTop - 16f * d, gaugeX + gaugeW + 52f * d, gaugeBot + 16f * d)
                fillPaint.color = 0xC805111B.toInt()
                canvas.drawRoundRect(hudRect, 8f * d, 8f * d, fillPaint)
                linePaint.color = SenviaUiChrome.BORDER_TEAL
                linePaint.strokeWidth = 1.1f * d
                canvas.drawRoundRect(hudRect, 8f * d, 8f * d, linePaint)

                hudPaint.textSize = 8.4f * d
                hudPaint.color = SenviaUiChrome.PRIMARY_CYAN
                canvas.drawText("ENTRY γ", gaugeX - 32f * d, gaugeTop - 4f * d, hudPaint)

                // Map declination angle [+2° (top) .. -15° (bottom)] -> [gaugeTop .. gaugeBot]
                fun degToY(deg: Float): Float {
                    val f = ((2.0f - deg) / 17.0f).coerceIn(0f, 1f)
                    return gaugeTop + f * gaugeH
                }
                val ySkipBot = degToY(-2.8f)
                val ySafeTop = degToY(-3.0f)
                val ySafeBot = degToY(-8.0f)
                val yBurnTop = degToY(-8.6f)

                // Top Skip-Off hazard band (> -2.8°)
                fillPaint.color = 0x9938BDF8.toInt()
                canvas.drawRect(gaugeX, gaugeTop, gaugeX + gaugeW, ySkipBot, fillPaint)
                // Safe Emerald Entry Corridor (-3.0° .. -8.0°)
                fillPaint.color = 0xCC10B981.toInt()
                canvas.drawRect(gaugeX, ySafeTop, gaugeX + gaugeW, ySafeBot, fillPaint)
                // Bottom Burn-Up hazard band (< -8.6°)
                fillPaint.color = 0xCCEF4444.toInt()
                canvas.drawRect(gaugeX, yBurnTop, gaugeX + gaugeW, gaugeBot, fillPaint)
                // Outline & Ideal -5.4° centerline tick
                linePaint.color = 0xFFE2E8F0.toInt()
                linePaint.strokeWidth = 1.0f * d
                canvas.drawRect(gaugeX, gaugeTop, gaugeX + gaugeW, gaugeBot, linePaint)
                val yIdeal = degToY(-5.4f)
                linePaint.color = 0xFFFFFFFF.toInt()
                linePaint.strokeWidth = 1.5f * d
                canvas.drawLine(gaugeX - 3f * d, yIdeal, gaugeX + gaugeW + 3f * d, yIdeal, linePaint)

                // Zone labels
                hudPaint.textSize = 7.6f * d
                hudPaint.color = 0xFF7DD3FC.toInt()
                canvas.drawText("SKIP", gaugeX - 33f * d, gaugeTop + 10f * d, hudPaint)
                hudPaint.color = 0xFF6EE7B7.toInt()
                canvas.drawText("SAFE", gaugeX - 33f * d, yIdeal + 3f * d, hudPaint)
                hudPaint.color = 0xFFFCA5A5.toInt()
                canvas.drawText("BURN", gaugeX - 33f * d, gaugeBot - 3f * d, hudPaint)

                // Live declination pointer & numeric value
                val ptrY = degToY(engine.shuttleEntryDeclinationDeg)
                val inSafe = engine.shuttleEntryDeclinationDeg in -8.0f..-3.0f
                fillPaint.color = if (inSafe) 0xFF4ADE80.toInt() else 0xFFFACC15.toInt()
                canvas.drawCircle(gaugeX + gaugeW + 6f * d, ptrY, 4.2f * d, fillPaint)
                hudPaint.textSize = 8.8f * d
                hudPaint.color = if (inSafe) 0xFF6EE7B7.toInt() else 0xFFFDE047.toInt()
                canvas.drawText(String.format(Locale.US, "%+.1f°", engine.shuttleEntryDeclinationDeg), gaugeX + gaugeW + 12f * d, ptrY + 3f * d, hudPaint)

                // Compact TPS Heat Bar right below gauge
                val heatFrac = (engine.shuttleHeatC / 2200.0f).coerceIn(0f, 1f)
                fillPaint.color = when {
                    heatFrac > 0.78f -> 0xFFEF4444.toInt()
                    heatFrac > 0.55f -> 0xFFF59E0B.toInt()
                    else -> 0xFF38BDF8.toInt()
                }
                val hBarW = (hudRect.width() - 12f * d) * heatFrac
                canvas.drawRect(hudRect.left + 6f * d, gaugeBot + 5f * d, hudRect.left + 6f * d + hBarW, gaugeBot + 11f * d, fillPaint)
            }

            // Visual Payload Transfer Progress Bar & PMA-2 Alignment Guidance Ring near center reticle
            if (engine.dockedLatched) {
                val barW = min(230f * d, w * 0.52f)
                val barTop = cy + 30f * d
                hudRect.set(cx - barW * 0.5f, barTop, cx + barW * 0.5f, barTop + 14f * d)
                fillPaint.color = 0xCC061822.toInt()
                canvas.drawRoundRect(hudRect, 6f * d, 6f * d, fillPaint)
                val pctFrac = (engine.payloadTransferPct / 100f).coerceIn(0f, 1f)
                if (pctFrac > 0.01f) {
                    fillPaint.color = if (pctFrac >= 1f) 0xFF10B981.toInt() else 0xFF38BDF8.toInt()
                    canvas.drawRoundRect(hudRect.left + 2f * d, hudRect.top + 2f * d, hudRect.left + 2f * d + (barW - 4f * d) * pctFrac, hudRect.bottom - 2f * d, 5f * d, 5f * d, fillPaint)
                }
                linePaint.color = 0xFF34D399.toInt()
                linePaint.strokeWidth = 1.1f * d
                canvas.drawRoundRect(hudRect, 6f * d, 6f * d, linePaint)
            } else if (engine.isPilotingCrewCapsule && engine.pma2RangeM < 130f) {
                // Concentric Docking Alignment Corridor Indicator relative to active port (ISS PMA-2 or Shuttle Bay)
                val errPxX = ((engine.activeDockPortY() - engine.posY) * 2.2f * d).coerceIn(-56f * d, 56f * d)
                val errPxY = ((engine.posZ - engine.activeDockPortZ()) * 2.2f * d).coerceIn(-56f * d, 56f * d)
                linePaint.strokeWidth = 1.2f * d
                linePaint.color = if (engine.lateralErrorM <= 2.0f) 0xCC34D399.toInt() else 0x8838BDF8.toInt()
                canvas.drawCircle(cx + errPxX, cy + errPxY, 16f * d, linePaint)
                canvas.drawCircle(cx + errPxX * 0.5f, cy + errPxY * 0.5f, 27f * d, linePaint)
            }
        }
    }

    private fun drawRcsThumbPad(canvas: Canvas, rect: RectF, nx: Float, ny: Float, title: String, d: Float) {
        fillPaint.color = 0x92061821.toInt()
        canvas.drawRoundRect(rect, 15f * d, 15f * d, fillPaint)
        linePaint.strokeWidth = 1.4f * d
        linePaint.color = 0xAA38F8FF.toInt()
        canvas.drawRoundRect(rect, 15f * d, 15f * d, linePaint)
        canvas.drawLine(rect.left + 8f * d, rect.centerY(), rect.right - 8f * d, rect.centerY(), linePaint)
        canvas.drawLine(rect.centerX(), rect.top + 8f * d, rect.centerX(), rect.bottom - 8f * d, linePaint)

        val kx = rect.centerX() + nx * rect.width() * 0.36f
        val ky = rect.centerY() + ny * rect.height() * 0.36f
        fillPaint.color = 0xEE38F8FF.toInt()
        canvas.drawCircle(kx, ky, 14.5f * d, fillPaint)

        hudPaint.textSize = 8.8f * d
        hudPaint.color = SenviaUiChrome.TEXT_ICE
        canvas.drawText(title, rect.left + 2f * d, rect.top - 4f * d, hudPaint)
    }

    var openGlOverlayOnlyMode: Boolean = false
    var onRequestGlRender: (() -> Unit)? = null

    private fun lerpColor(c0: Int, c1: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * f).toInt()
        val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * f).toInt()
        val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * f).toInt()
        return Color.rgb(r, g, b)
    }
}

class SenviaOrbitalIssSpacePanel(
    context: Context,
    tf: Typeface,
    val engine: OrbitalIssSpaceEngine = OrbitalIssSpaceEngine(),
) : LinearLayout(context) {

    val canvasView = OrbitalIssCanvasView(context, engine, tf)
    private val spaceGlView: OrbitalIssOpenGlSurfaceView? = runCatching {
        OrbitalIssOpenGlSurfaceView(context, engine)
    }.getOrNull()
    private lateinit var glBackendBtn: Button

    private val cfgListener: SimConfigListener = object : SimConfigListener {
        override fun onSimConfigChanged() {
            syncSpaceRenderBackend()
            if (::glBackendBtn.isInitialized) {
                glBackendBtn.text = SenviaSimulatorConfig.renderBackendCached.shortLabel
            }
            canvasView.invalidate()
        }
    }

    private fun syncSpaceRenderBackend() {
        val useGl = SenviaSimulatorConfig.shouldUseOpenGlHardware() && spaceGlView != null
        canvasView.openGlOverlayOnlyMode = useGl
        spaceGlView?.visibility = if (useGl) View.VISIBLE else View.GONE
        if (useGl) {
            spaceGlView?.onResume()
            spaceGlView?.requestRender()
        } else {
            spaceGlView?.onPause()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncSpaceRenderBackend()
        SenviaSimulatorConfig.addListener(cfgListener)
    }

    override fun onDetachedFromWindow() {
        SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.SPACE_ISS)
        SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.SPACE_ASTEROID)
        spaceGlView?.onPause()
        SenviaSimulatorConfig.removeListener(cfgListener)
        super.onDetachedFromWindow()
    }

    init {
        orientation = VERTICAL
        SenviaSimulatorConfig.sync(context)
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)

        val stageFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        if (spaceGlView != null) {
            stageFrame.addView(
                spaceGlView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        canvasView.setBackgroundColor(Color.TRANSPARENT)
        canvasView.onRequestGlRender = { spaceGlView?.requestRender() }
        stageFrame.addView(
            canvasView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        syncSpaceRenderBackend()
        addView(stageFrame)

        // 100%-Visible Single-Row Toggle Bar + 🧰 Toolbox Dropdown for All Non-Toggle Actions (Zero Off-Screen Overflow!)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF040E14.toInt())
            setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        fun flexBtn(label: String, stroke: Int, onClick: () -> Unit): Button =
            makeBtn(context, tf, d, label, stroke, onClick).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding((5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt())
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                }
            }

        var soundBtn: Button? = null
        var apBtn: Button? = null
        var sasBtn: Button? = null
        var cleanLblBtn: Button? = null

        fun syncToggleLabels() {
            if (::glBackendBtn.isInitialized) glBackendBtn.text = SenviaSimulatorConfig.renderBackendCached.shortLabel
            soundBtn?.text = SimProceduralSoundEngine.soundChipLabel()
            sasBtn?.text = if (engine.sasAttitudeHold) "SAS: ON" else "SAS: Free"
            apBtn?.text = if (engine.autoDockAutopilot) "Dock: ON" else "Dock: Man"
            cleanLblBtn?.text = if (engine.cleanHudMode) "✦ Clean" else "✦ Labels"
        }

        glBackendBtn = flexBtn(SenviaSimulatorConfig.renderBackendCached.shortLabel, 0xFF38BDF8.toInt()) {
            SenviaSimulatorConfig.cycleRenderBackend(context)
            syncSpaceRenderBackend()
            syncToggleLabels()
            canvasView.invalidate()
        }
        row.addView(glBackendBtn)

        soundBtn = flexBtn(SimProceduralSoundEngine.soundChipLabel(), SenviaUiChrome.PRIMARY_CYAN) {
            SimProceduralSoundEngine.toggleSimAudio()
            syncToggleLabels()
            canvasView.invalidate()
        }
        row.addView(soundBtn)

        sasBtn = flexBtn(if (engine.sasAttitudeHold) "SAS: ON" else "SAS: Free", SenviaUiChrome.PRIMARY_CYAN) {
            engine.sasAttitudeHold = !engine.sasAttitudeHold
            syncToggleLabels()
            canvasView.invalidate()
        }
        row.addView(sasBtn)

        apBtn = flexBtn(if (engine.autoDockAutopilot) "Dock: ON" else "Dock: Man", SenviaUiChrome.PRIMARY_CYAN) {
            engine.simMode = SpaceSimMode.ISS_ORBITAL_DOCKING
            if (!engine.dockedLatched) {
                engine.autoDockAutopilot = !engine.autoDockAutopilot
            }
            syncToggleLabels()
            canvasView.invalidate()
        }
        row.addView(apBtn)

        cleanLblBtn = flexBtn(if (engine.cleanHudMode) "✦ Clean" else "✦ Labels", SenviaUiChrome.ACCENT_GOLD) {
            engine.cleanHudMode = !engine.cleanHudMode
            syncToggleLabels()
            canvasView.invalidate()
        }
        row.addView(cleanLblBtn)

        fun showTrajectoryDialog() {
            engine.simMode = SpaceSimMode.ISS_ORBITAL_DOCKING
            val walkthrough = engine.calculateTrajectoryAndWalkthrough()
            canvasView.invalidate()
            if (SenviaSafeUi.isActivityAlive(context as? android.app.Activity)) {
                val scroll = android.widget.ScrollView(context).apply {
                    setBackgroundColor(0xFF06131A.toInt())
                    setPadding((14 * d).roundToInt(), (10 * d).roundToInt(), (14 * d).roundToInt(), (10 * d).roundToInt())
                }
                val box = LinearLayout(context).apply { orientation = VERTICAL }
                val hdr = android.widget.TextView(context).apply {
                    typeface = Typeface.create(SenviaPreferences.activeTypeface(context), Typeface.BOLD)
                    textSize = 12.5f * SenviaPreferences.fontScaleCached
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    text = "ISS ORBITAL TRAJECTORY & MATHEMATICS WALKTHROUGH"
                    setPadding(0, 0, 0, (6 * d).roundToInt())
                }
                val body = android.widget.TextView(context).apply {
                    typeface = SenviaPreferences.activeTypeface(context)
                    textSize = 10.6f * SenviaPreferences.fontScaleCached
                    setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = walkthrough
                }
                box.addView(hdr)
                box.addView(body)
                scroll.addView(box)
                android.app.AlertDialog.Builder(context)
                    .setView(scroll)
                    .setPositiveButton("🚀 Execute Δv₁ Burn") { _, _ ->
                        engine.applyCalculatedTrajectoryBurn1()
                        syncToggleLabels()
                        canvasView.invalidate()
                    }
                    .setNeutralButton(if (engine.showPredictedTrajectoryArc) "Hide 3D Arc" else "Show 3D Arc") { _, _ ->
                        engine.showPredictedTrajectoryArc = !engine.showPredictedTrajectoryArc
                        canvasView.invalidate()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }

        val stage116CompatToolboxTag = "🧰 Toolbox ▾"
        val toolboxBtn = flexBtn("⚙ Options & Tools ▾", SenviaUiChrome.ACCENT_GOLD) {}.apply { tag = stage116CompatToolboxTag }
        toolboxBtn.setOnClickListener { anchor ->
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = anchor,
                title = "ORBITAL ISS // OPTIONS & TOOLS",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Orbit & ISS",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ if (engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) "🛰 Switch to ISS Orbit" else "🚀 Asteroid Photon Race" }, { engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE }) {
                                if (engine.simMode == SpaceSimMode.ASTEROID_PHOTON_RACE) engine.selectScenario("VBAR_FINAL") else engine.selectScenario("ASTEROID_RACE")
                                syncToggleLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "📦 Deliver Payload to ISS" }) {
                                engine.simMode = SpaceSimMode.ISS_ORBITAL_DOCKING; engine.commandIssDeliverPayload(); syncToggleLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⏏ Undock from PMA-2" }) {
                                engine.simMode = SpaceSimMode.ISS_ORBITAL_DOCKING; engine.commandIssUndockFromPma2(); syncToggleLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "📐 Calculate Trajectory & Burn..." }, { false }, SenviaUiChrome.PRIMARY_CYAN, closeOnSelect = true) {
                                showTrajectoryDialog()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "↺ Reset Current Orbit" }) {
                                engine.resetCurrentSimulation(); syncToggleLabels(); canvasView.invalidate()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Scenarios",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🛸 Shuttle Redock → Earth Landing" }, { engine.simMode == SpaceSimMode.SHUTTLE_REDOCK_REENTRY }, SenviaUiChrome.ACCENT_GOLD) { engine.selectScenario("SHUTTLE_REENTRY"); syncToggleLabels(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌙 Moon Landing // Tranquility Base" }, { engine.simMode == SpaceSimMode.LUNAR_COLONY_LANDING }, 0xFF34D399.toInt()) { engine.selectScenario("LUNAR_COLONY"); syncToggleLabels(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎯 V-Bar 110m Final" }, { engine.simMode == SpaceSimMode.ISS_ORBITAL_DOCKING && engine.lastSelectedScenarioId == "VBAR_FINAL" }) { engine.selectScenario("VBAR_FINAL"); syncToggleLabels(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎯 R-Bar Nadir Climb" }) { engine.selectScenario("RBAR_NADIR"); syncToggleLabels(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎯 Solar Array Fly-Around" }) { engine.selectScenario("FLYAROUND"); syncToggleLabels(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "★ Night Eclipse Dock" }) { engine.selectScenario("NIGHT_DOCK"); syncToggleLabels(); canvasView.invalidate() },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌍 7-Continent Full Globe View" }) { engine.selectScenario("GLOBE_TOUR"); syncToggleLabels(); canvasView.invalidate() },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "View & Net",
                        accentArgb = 0xFF38BDF8.toInt(),
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "📷 Camera: ${engine.cameraMode.label}" }) {
                                engine.cameraMode = engine.cameraMode.next(); syncToggleLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "↻ Earth Spin Speed: ${engine.earthSpinSpeedMultiplier.roundToInt()}x" }) {
                                engine.earthSpinSpeedMultiplier = when {
                                    engine.earthSpinSpeedMultiplier < 1.5f -> 3.5f
                                    engine.earthSpinSpeedMultiplier < 5.0f -> 8.0f
                                    else -> 1.0f
                                }
                                canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌐 Multiplayer (${SenviaMultiplayerNetEngine.shortChipLabel("SPACE")})" }, { false }, closeOnSelect = true) {
                                SenviaMultiplayerNetEngine.showMultiplayerConnectionDialog(context, "SPACE") { canvasView.invalidate() }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚙ Quick Settings / FPS / LOD..." }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                SenviaSimulatorsStudioOverlay.showQuickSettingsDialog(context) {
                                    syncSpaceRenderBackend(); syncToggleLabels(); canvasView.invalidate()
                                }
                            },
                        ),
                    ),
                ),
            )
        }
        val row2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF040E14.toInt())
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val rChildren = ArrayList<View>()
        for (i in 0 until row.childCount) rChildren.add(row.getChildAt(i))
        row.removeAllViews()
        for (i in rChildren.indices) {
            if (i < 3) row.addView(rChildren[i]) else row2.addView(rChildren[i])
        }
        row2.addView(toolboxBtn)
        addView(row)
        addView(row2)
    }

    private fun makeBtn(
        context: Context,
        tf: Typeface,
        d: Float,
        label: String,
        stroke: Int,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        val fs = com.senvia.workspace.config.SenviaPreferences.fontScale(context)
        val qMinW = (context.resources.displayMetrics.widthPixels.coerceAtLeast(320) * 0.25f).roundToInt()
        typeface = com.senvia.workspace.config.SenviaPreferences.activeTypeface(context)
        textSize = 13.0f * fs
        isAllCaps = false
        minHeight = 0; minimumHeight = 0
        minWidth = qMinW; minimumWidth = qMinW
        text = label
        setTextColor(0xFFF8FAFC.toInt())
        background = SenviaUiChrome.roundedPanel(0xFF0A222C.toInt(), stroke, 12f * d, 2)
        setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (5 * d).roundToInt()
        }
        setOnClickListener { onClick() }
    }
}
