package com.senvia.workspace.sims

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Selectable 5th-Gen / Faceted Stealth Tactical Fighter Airframes:
 *   - `F35_LIGHTNING_II`: High-thrust agile multi-role dogfighter with wide-aperture DAS/IR seeker (`27 deg`),
 *     6 AIM-9X heat-seeking missiles, rapid 25mm GAU-22 rotary cannon, and 9G dogfight turn authority.
 *   - `F117_NIGHTHAWK`: Faceted diamond hopalong polyhedral stealth striker with cooled platypus IR-suppressed
 *     slot exhaust (`0.14` radar/IR signature -> cuts enemy AI detection & missile lock range by 74%!),
 *     10 decoy flare/chaff packs, and +35% precision waypoint/target strike bonus.
 */
enum class TacticalJetAirframe(
    val title: String,
    val shortCode: String,
    val maxStaticThrustN: Float,
    val rollAuthorityScale: Float,
    val pitchAuthorityScale: Float,
    val stealthSignature01: Float,
    val seekerConeHalfDeg: Float,
    val baseLockAcquireSec: Float,
    val maxMissiles: Int,
    val maxFlares: Int,
    val precisionStrikeBonus: Float,
) {
    F35_LIGHTNING_II(
        title = "F-35 Lightning II",
        shortCode = "F-35A",
        maxStaticThrustN = 25600.0f,
        rollAuthorityScale = 1.24f,
        pitchAuthorityScale = 1.22f,
        stealthSignature01 = 0.52f,
        seekerConeHalfDeg = 27.0f,
        baseLockAcquireSec = 1.02f,
        maxMissiles = 6,
        maxFlares = 8,
        precisionStrikeBonus = 1.00f,
    ),
    F117_NIGHTHAWK(
        title = "F-117 Nighthawk",
        shortCode = "F-117A",
        maxStaticThrustN = 20800.0f,
        rollAuthorityScale = 0.94f,
        pitchAuthorityScale = 0.98f,
        stealthSignature01 = 0.14f,
        seekerConeHalfDeg = 19.5f,
        baseLockAcquireSec = 1.24f,
        maxMissiles = 4,
        maxFlares = 10,
        precisionStrikeBonus = 1.35f,
    );

    fun nextAirframe(): TacticalJetAirframe {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Selectable Tactical Doctrine / Mission Accomplishment Strategies:
 * Actively modifies radar/IR detection envelopes, cloud lock-breaking, seeker range, and waypoint capture rules!
 */
enum class MissionTacticalStrategy(
    val shortLabel: String,
    val doctrineDetail: String,
) {
    STEALTH_LOW_OBSERVABLE(
        shortLabel = "Stealth Low-Obs",
        doctrineDetail = "Low-observable valley/cloud masking (-40% enemy radar/IR range; silent ghost waypoint capture)",
    ),
    HIGH_ALT_ENERGY_BVR(
        shortLabel = "High-Alt Energy",
        doctrineDetail = "Boom-and-zoom above clouds (+28% IR seeker lock range & +22% Fox-2 missile launch energy)",
    ),
    CLOUD_AMBUSH_COVER(
        shortLabel = "Cloud Ambush",
        doctrineDetail = "Cumulus IR cover (clouds break enemy locks 3x faster & double rear-aspect Fox-2 lock speed)",
    ),
    CLOSE_DOGFIGHT_FURBALL(
        shortLabel = "Furball Dogfight",
        doctrineDetail = "High-alpha knife-fight (+45% 25mm cannon damage, 48° HMD off-boresight lock & fast reload)",
    );

    fun nextStrategy(): MissionTacticalStrategy {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Playable Dogfight & Multi-Strategy Waypoint Mission Operations.
 */
enum class FlightMissionOperation(
    val shortLabel: String,
    val briefingTitle: String,
    val spawnHostileBandits: Boolean,
    val banditCount: Int,
    val waypointCount: Int,
) {
    OP_ACE_DOGFIGHT_ARENA(
        shortLabel = "🎯 Ace Dogfight",
        briefingTitle = "OP ACE FURBALL // SPLASH 4 AGGRESSOR BANDITS",
        spawnHostileBandits = true,
        banditCount = 4,
        waypointCount = 2,
    ),
    OP_NIGHTHAWK_STEALTH_CORRIDOR(
        shortLabel = "🦅 Stealth Strike",
        briefingTitle = "OP NIGHTHAWK // THREAD 4 CORRIDOR WPTs (GHOST STEALTH OR SEAD SWEEP)",
        spawnHostileBandits = true,
        banditCount = 3,
        waypointCount = 4,
    ),
    OP_SKY_SHIELD_INTERCEPT(
        shortLabel = "🛡 Sky Shield CAP",
        briefingTitle = "OP SKY SHIELD // PATROL 4 CLOUD WPTs & INTERCEPT STRIKERS",
        spawnHostileBandits = true,
        banditCount = 3,
        waypointCount = 4,
    ),
    OP_SCENIC_RECON_WAYPOINTS(
        shortLabel = "🧭 Recon Waypoints",
        briefingTitle = "RECON NAV // FLY 4 CLOUD & STARLIGHT WAYPOINTS",
        spawnHostileBandits = false,
        banditCount = 0,
        waypointCount = 4,
    );

    fun nextOperation(): FlightMissionOperation {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

enum class SeekerLockState(val hudTag: String) {
    NO_TARGET("SCAN"),
    ACQUIRING_TONE("IR TONE"),
    LOCKED_FOX2("FOX-2 LOCK");
}

enum class BanditAiState(val tag: String) {
    CAP_PATROL("CAP"),
    LEAD_PURSUIT("PURSUIT"),
    MISSILE_ATTACK("LOCKING"),
    EVASIVE_BREAK("EVADE"),
    SPLASHED_RESPAWN("DOWN");
}

class MissionWaypointGate(val index: Int) {
    var active: Boolean = false
    var captured: Boolean = false
    var name: String = "WPT-1"
    var isStrikeTarget: Boolean = false
    var wx: Float = 0f
    var wy: Float = 950f
    var wz: Float = -1200f
    var gateRadiusM: Float = 165.0f
}

class AiBanditFighter(val slotIndex: Int) {
    var active: Boolean = false
    var callsign: String = "BANDIT-1"
    var airframeKind: Int = 0 // 0 = Twin-Tail Aggressor Flanker, 1 = Stealth Adversary Delta
    var aiState: BanditAiState = BanditAiState.CAP_PATROL
    var posX: Float = 0f
    var posY: Float = 1100f
    var posZ: Float = -1400f
    var velX: Float = 0f
    var velY: Float = 0f
    var velZ: Float = 75f
    var fwdX: Float = 0f; var fwdY: Float = 0f; var fwdZ: Float = 1f
    var rightX: Float = -1f; var rightY: Float = 0f; var rightZ: Float = 0f
    var upX: Float = 0f; var upY: Float = 1f; var upZ: Float = 0f
    var speedMps: Float = 82.0f
    var jetThrust01: Float = 0.78f
    var hullIntegrity01: Float = 1.0f
    var homeX: Float = 0f
    var homeY: Float = 1100f
    var homeZ: Float = -1400f
    var patrolPhaseRad: Float = 0f
    var missileCooldownSec: Float = 7.0f
    var flareCooldownSec: Float = 4.0f
    var lockOnPlayerProgress01: Float = 0f
    var respawnTimerSec: Float = 0f
    var detectedPlayer: Boolean = false
}

class HeatSeekingMissile {
    var active: Boolean = false
    var firedByPlayer: Boolean = true
    var targetBanditIdx: Int = -1
    var targetPeerId: String = ""
    var ageSec: Float = 0f
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var velX: Float = 0f
    var velY: Float = 0f
    var velZ: Float = 0f
    var speedMps: Float = 240.0f
    var decoyedByFlareIdx: Int = -1

    // Ring buffer of 10 world trail points for curved 3D white missile smoke plume
    val trailX = FloatArray(10)
    val trailY = FloatArray(10)
    val trailZ = FloatArray(10)
    var trailCount: Int = 0
    var trailSampleAccumSec: Float = 0f
}

class CannonTracerBolt {
    var active: Boolean = false
    var firedByPlayer: Boolean = true
    var ageSec: Float = 0f
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var velX: Float = 0f
    var velY: Float = 0f
    var velZ: Float = 0f
}

class IrFlareCountermeasure {
    var active: Boolean = false
    var firedByPlayer: Boolean = true
    var ageSec: Float = 0f
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var velX: Float = 0f
    var velY: Float = 0f
    var velZ: Float = 0f
    var irIntensity: Float = 1.0f
}

class CombatExplosionBurst {
    var active: Boolean = false
    var ageSec: Float = 0f
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var maxRadiusM: Float = 48.0f
}

/**
 * Complete 3D Tactical Air-Combat Dogfight, Proportional-Navigation Heat-Seeking Missile,
 * 3-Axis Gyroscopic Compass Gimbal & Multi-Strategy Waypoint Mission Engine.
 */
class FlightDogfightAndMissionSystem {

    companion object {
        const val MAX_BANDITS: Int = 4
        const val MAX_WAYPOINTS: Int = 4
        const val MAX_MISSILES: Int = 10
        const val MAX_TRACERS: Int = 28
        const val MAX_FLARES: Int = 18
        const val MAX_EXPLOSIONS: Int = 8

        // Proportional Navigation guidance gain N' in [3..5] & 32G lateral missile turn limit
        const val PN_NAVIGATION_GAIN: Float = 4.2f
        const val MISSILE_MAX_ACCEL_MPS2: Float = 32.0f * 9.80665f
        const val MISSILE_CRUISE_SPEED_MPS: Float = 315.0f
        const val MISSILE_PROXIMITY_FUZE_M: Float = 26.0f
        const val CANNON_MUZZLE_VEL_MPS: Float = 460.0f
    }

    var playerAirframe: TacticalJetAirframe = TacticalJetAirframe.F35_LIGHTNING_II
    var activeStrategy: MissionTacticalStrategy = MissionTacticalStrategy.HIGH_ALT_ENERGY_BVR
    var activeOperation: FlightMissionOperation = FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA

    val waypoints = Array(MAX_WAYPOINTS) { MissionWaypointGate(it) }
    val bandits = Array(MAX_BANDITS) { AiBanditFighter(it) }
    val missiles = Array(MAX_MISSILES) { HeatSeekingMissile() }
    val tracers = Array(MAX_TRACERS) { CannonTracerBolt() }
    val flares = Array(MAX_FLARES) { IrFlareCountermeasure() }
    val explosions = Array(MAX_EXPLOSIONS) { CombatExplosionBurst() }

    // Player Weapons, Shield/Hull, Seeker Lock & Mission Accomplishment Telemetry
    var missilesRemaining: Int = playerAirframe.maxMissiles
        private set
    var missileReloadAccumSec: Float = 0f
        private set
    var flaresRemaining: Int = playerAirframe.maxFlares
        private set
    var flareReloadAccumSec: Float = 0f
        private set
    var gunTriggerHeld: Boolean = false
    var gunAutoFireLatched: Boolean = false
    private var gunFireCooldownSec: Float = 0f
    var playerHull01: Float = 1.0f
        private set

    var lockedBanditIndex: Int = -1
        private set
    var lockedPeerId: String = ""
        private set
    var peerHitsScoredCount: Int = 0
        private set
    private var peerFireEmitCooldownSec: Float = 0f
    private var midAirCollisionCooldownSec: Float = 0f
    var seekerState: SeekerLockState = SeekerLockState.NO_TARGET
        private set
    var seekerLockProgress01: Float = 0f
        private set
    var lockedTargetDistanceM: Float = 0f
        private set
    var lockedTargetClosureMps: Float = 0f
        private set

    var activeWaypointIndex: Int = 0
        private set
    var waypointsCapturedCount: Int = 0
        private set
    var banditsSplashedCount: Int = 0
        private set
    var playerDetectedDuringMission: Boolean = false
        private set
    var missionAccomplished: Boolean = false
        private set
    var missionAccomplishmentStyle: String = ""
        private set
    var combatBannerText: String = ""
        private set
    var combatBannerTimerSec: Float = 0f
        private set

    // Radar Warning Receiver (RWR) & Stealth Signature Telemetry
    var incomingEnemyMissileActive: Boolean = false
        private set
    var incomingMissileDistM: Float = 9999f
        private set
    var rwrEnemyLockingActive: Boolean = false
        private set
    var effectiveDetectionRadiusM: Float = 1800f
        private set
    var strategyBonusActive01: Float = 0.0f
        private set

    // Preallocated scratch vectors & Paths (zero GC in 60-120 FPS render loop!)
    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val meshScreen = FloatArray(22 * 4)
    private val hudPath = Path()
    private val gimbalPath = Path()
    private val hudRect = RectF()

    init {
        resetWeaponsForAirframe()
    }

    fun selectAirframe(next: TacticalJetAirframe, engine: SenviaFlightSimulatorEngine) {
        playerAirframe = next
        // Pair each stealth fighter with an immediately complementary default strategy if user hasn't customized
        if (next == TacticalJetAirframe.F117_NIGHTHAWK && activeStrategy == MissionTacticalStrategy.HIGH_ALT_ENERGY_BVR) {
            activeStrategy = MissionTacticalStrategy.STEALTH_LOW_OBSERVABLE
        }
        resetWeaponsForAirframe()
        announceBanner("${next.title.uppercase(Locale.US)} READY • ${activeStrategy.shortLabel.uppercase(Locale.US)}", 2.8f)
        engine.scheduler.notifyControlInputDelta(0.5f)
    }

    fun cycleAirframe(engine: SenviaFlightSimulatorEngine) {
        selectAirframe(playerAirframe.nextAirframe(), engine)
    }

    fun cycleStrategy() {
        activeStrategy = activeStrategy.nextStrategy()
        announceBanner("STRATEGY: ${activeStrategy.shortLabel.uppercase(Locale.US)}", 2.6f)
    }

    fun startMissionOperation(op: FlightMissionOperation, engine: SenviaFlightSimulatorEngine) {
        activeOperation = op
        resetWeaponsForAirframe()
        playerHull01 = 1.0f
        banditsSplashedCount = 0
        waypointsCapturedCount = 0
        activeWaypointIndex = 0
        playerDetectedDuringMission = false
        missionAccomplished = false
        missionAccomplishmentStyle = ""
        lockedBanditIndex = -1
        seekerState = SeekerLockState.NO_TARGET
        seekerLockProgress01 = 0f

        for (m in missiles) m.active = false
        for (t in tracers) t.active = false
        for (f in flares) f.active = false
        for (e in explosions) e.active = false

        // Position waypoints relative to current aircraft coordinates & heading
        val fwdHdgX = engine.fwdX
        val fwdHdgZ = if (abs(engine.fwdX) + abs(engine.fwdZ) > 0.1f) engine.fwdZ else -1.0f
        val hLen = sqrt(fwdHdgX * fwdHdgX + fwdHdgZ * fwdHdgZ).coerceAtLeast(0.01f)
        val hx = fwdHdgX / hLen
        val hz = fwdHdgZ / hLen
        val rx = -hz
        val rz = hx

        for (w in waypoints) {
            w.active = false
            w.captured = false
            w.isStrikeTarget = false
        }

        when (op) {
            FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA -> {
                configureWaypoint(0, "WPT-1 FURBALL MERGE", engine.posX + hx * 1150f, 1180f, engine.posZ + hz * 1150f, 210f, false)
                configureWaypoint(1, "WPT-2 HIGH CAP CLOUD TOP", engine.posX + hx * 2450f + rx * 620f, 1620f, engine.posZ + hz * 2450f + rz * 620f, 220f, false)
            }
            FlightMissionOperation.OP_NIGHTHAWK_STEALTH_CORRIDOR -> {
                // Low-altitude valley ingress -> canyon radar gap -> precision bunker designation -> cloud deck exfil!
                val p1x = engine.posX + hx * 1100f - rx * 320f
                val p1z = engine.posZ + hz * 1100f - rz * 320f
                configureWaypoint(0, "WPT-1 VALLEY INGRESS", p1x, engine.terrainElevationAt(p1x, p1z) + 210f, p1z, 175f, false)

                val p2x = engine.posX + hx * 2350f + rx * 420f
                val p2z = engine.posZ + hz * 2350f + rz * 420f
                configureWaypoint(1, "WPT-2 RADAR GORGE", p2x, engine.terrainElevationAt(p2x, p2z) + 230f, p2z, 175f, false)

                val p3x = engine.posX + hx * 3650f - rx * 260f
                val p3z = engine.posZ + hz * 3650f - rz * 260f
                configureWaypoint(2, "WPT-3 STRIKE TARGET", p3x, engine.terrainElevationAt(p3x, p3z) + 260f, p3z, 195f, true)

                val p4x = engine.posX + hx * 4900f + rx * 180f
                val p4z = engine.posZ + hz * 4900f + rz * 180f
                configureWaypoint(3, "WPT-4 CLOUD EXFIL", p4x, 1480f, p4z, 220f, false)
            }
            FlightMissionOperation.OP_SKY_SHIELD_INTERCEPT -> {
                configureWaypoint(0, "CAP-ALPHA", engine.posX + hx * 1050f - rx * 480f, 1280f, engine.posZ + hz * 1050f - rz * 480f, 195f, false)
                configureWaypoint(1, "CAP-BRAVO", engine.posX + hx * 2250f + rx * 520f, 1560f, engine.posZ + hz * 2250f + rz * 520f, 195f, false)
                configureWaypoint(2, "CAP-CHARLIE", engine.posX + hx * 1950f + rx * 1550f, 1140f, engine.posZ + hz * 1950f + rz * 1550f, 195f, false)
                configureWaypoint(3, "CAP-DELTA", engine.posX + hx * 650f + rx * 1150f, 1460f, engine.posZ + hz * 650f + rz * 1150f, 195f, false)
            }
            FlightMissionOperation.OP_SCENIC_RECON_WAYPOINTS -> {
                configureWaypoint(0, "RECON-1 BELOW DECK", engine.posX + hx * 1050f, 680f, engine.posZ + hz * 1050f, 195f, false)
                configureWaypoint(1, "RECON-2 CLOUD CORE", engine.posX + hx * 2200f + rx * 420f, 1120f, engine.posZ + hz * 2200f + rz * 420f, 195f, false)
                configureWaypoint(2, "RECON-3 SUNLIT TOPS", engine.posX + hx * 3400f - rx * 380f, 1680f, engine.posZ + hz * 3400f - rz * 380f, 210f, false)
                configureWaypoint(3, "RECON-4 HIGH CIRRUS", engine.posX + hx * 4650f, 2250f, engine.posZ + hz * 4650f, 230f, false)
            }
        }

        // Spawn AI Opponent Squadron
        for (i in 0 until MAX_BANDITS) {
            val b = bandits[i]
            if (!op.spawnHostileBandits || i >= op.banditCount) {
                b.active = false
                continue
            }
            val distAhead = 1280f + i * 540f
            val latSpread = ((i % 2) * 2 - 1) * (360f + i * 190f)
            val altSpawn = when (op) {
                FlightMissionOperation.OP_NIGHTHAWK_STEALTH_CORRIDOR -> 1120f + (i % 2) * 260f
                else -> (engine.posY + 140f + (i - 1) * 165f).coerceIn(760f, 2100f)
            }
            spawnBanditAt(
                b = b,
                idx = i,
                wx = engine.posX + hx * distAhead + rx * latSpread,
                wy = altSpawn,
                wz = engine.posZ + hz * distAhead + rz * latSpread,
                faceDirX = -hx,
                faceDirZ = -hz,
            )
        }

        announceBanner(op.briefingTitle, 3.6f)
    }

    private fun configureWaypoint(
        idx: Int,
        name: String,
        wx: Float,
        wy: Float,
        wz: Float,
        radM: Float,
        strikeTarget: Boolean,
    ) {
        val g = waypoints[idx]
        g.active = true
        g.captured = false
        g.name = name
        g.wx = wx
        g.wy = wy
        g.wz = wz
        g.gateRadiusM = radM
        g.isStrikeTarget = strikeTarget
    }

    private fun spawnBanditAt(
        b: AiBanditFighter,
        idx: Int,
        wx: Float,
        wy: Float,
        wz: Float,
        faceDirX: Float,
        faceDirZ: Float,
    ) {
        b.active = true
        b.callsign = "BANDIT-${idx + 1}"
        b.airframeKind = idx % 2
        b.aiState = BanditAiState.CAP_PATROL
        b.posX = wx
        b.posY = wy
        b.posZ = wz
        b.homeX = wx
        b.homeY = wy
        b.homeZ = wz
        val fl = sqrt(faceDirX * faceDirX + faceDirZ * faceDirZ).coerceAtLeast(0.01f)
        b.fwdX = faceDirX / fl
        b.fwdY = 0.0f
        b.fwdZ = faceDirZ / fl
        b.rightX = -b.fwdZ; b.rightY = 0f; b.rightZ = b.fwdX
        b.upX = 0f; b.upY = 1f; b.upZ = 0f
        b.speedMps = 80.0f + idx * 4.5f
        b.velX = b.fwdX * b.speedMps
        b.velY = 0f
        b.velZ = b.fwdZ * b.speedMps
        b.jetThrust01 = 0.80f
        b.hullIntegrity01 = 1.0f
        b.patrolPhaseRad = idx * 1.57f
        b.missileCooldownSec = 6.5f + idx * 2.4f
        b.flareCooldownSec = 3.5f
        b.lockOnPlayerProgress01 = 0f
        b.respawnTimerSec = 0f
        b.detectedPlayer = false
    }

    private fun resetWeaponsForAirframe() {
        missilesRemaining = playerAirframe.maxMissiles
        flaresRemaining = playerAirframe.maxFlares
        missileReloadAccumSec = 0f
        flareReloadAccumSec = 0f
    }

    fun announceBanner(msg: String, durationSec: Float = 2.5f) {
        combatBannerText = msg
        combatBannerTimerSec = durationSec
    }

    fun cycleTargetSelection(engine: SenviaFlightSimulatorEngine) {
        val start = if (lockedBanditIndex < 0) 0 else (lockedBanditIndex + 1) % MAX_BANDITS
        for (k in 0 until MAX_BANDITS) {
            val cand = (start + k) % MAX_BANDITS
            val b = bandits[cand]
            if (b.active && b.aiState != BanditAiState.SPLASHED_RESPAWN) {
                lockedBanditIndex = cand
                seekerLockProgress01 = 0.35f
                seekerState = SeekerLockState.ACQUIRING_TONE
                announceBanner("DESIGNATED ${b.callsign}", 1.6f)
                engine.scheduler.notifyControlInputDelta(0.25f)
                return
            }
        }
        // If in peaceful Recon mode and user taps Target/Dogfight, spawn an instant sparring Bandit wave!
        startMissionOperation(FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA, engine)
    }

    fun selectBanditAtScreenTap(sx: Float, sy: Float, wScreen: Float, hScreen: Float, d: Float, engine: SenviaFlightSimulatorEngine): Boolean {
        var bestIdx = -1
        var bestDist2 = (38f * d) * (38f * d)
        for (i in 0 until MAX_BANDITS) {
            val b = bandits[i]
            if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) continue
            engine.projectWorldPoint(b.posX, b.posY, b.posZ, wScreen, hScreen, pA)
            if (pA[3] > 0f) {
                val dx = sx - pA[0]
                val dy = sy - pA[1]
                val d2 = dx * dx + dy * dy
                if (d2 < bestDist2) {
                    bestDist2 = d2
                    bestIdx = i
                }
            }
        }
        if (bestIdx >= 0) {
            lockedBanditIndex = bestIdx
            seekerLockProgress01 = max(seekerLockProgress01, 0.42f)
            seekerState = SeekerLockState.ACQUIRING_TONE
            announceBanner("TRACKING ${bandits[bestIdx].callsign}", 1.5f)
            return true
        }
        return false
    }

    /**
     * Fires a Proportional-Navigation Heat-Seeking AIM-9X / Internal-Bay IR Missile (`FOX-2`)!
     */
    fun firePlayerHeatSeekingMissile(engine: SenviaFlightSimulatorEngine): Boolean {
        if (engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET) return false
        if (missilesRemaining <= 0) {
            announceBanner("WINCHESTER — RELOADING IR MISSILES...", 1.5f)
            return false
        }
        // Ensure bandits exist if player fires in peaceful recon mode
        if (!activeOperation.spawnHostileBandits && bandits.none { it.active }) {
            startMissionOperation(FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA, engine)
        }
        val slot = missiles.firstOrNull { !it.active } ?: missiles[0]
        val wingSide = if (missilesRemaining % 2 == 0) -1.85f else 1.85f
        slot.active = true
        slot.firedByPlayer = true
        slot.ageSec = 0f
        slot.decoyedByFlareIdx = -1
        slot.posX = engine.posX + engine.fwdX * 2.2f + engine.rightX * wingSide - engine.upX * 0.45f
        slot.posY = engine.posY + engine.fwdY * 2.2f + engine.rightY * wingSide - engine.upY * 0.45f
        slot.posZ = engine.posZ + engine.fwdZ * 2.2f + engine.rightZ * wingSide - engine.upZ * 0.45f

        val highAltBoost = if (activeStrategy == MissionTacticalStrategy.HIGH_ALT_ENERGY_BVR && engine.aboveCloudFraction01 > 0.45f) 1.22f else 1.0f
        val launchSpeed = max(engine.airspeedMps + 135.0f, 235.0f) * highAltBoost
        slot.speedMps = launchSpeed
        slot.velX = engine.fwdX * launchSpeed + engine.velX * 0.15f
        slot.velY = engine.fwdY * launchSpeed + engine.velY * 0.15f
        slot.velZ = engine.fwdZ * launchSpeed + engine.velZ * 0.15f

        // Assign target: full FOX-2 lock, acquiring target, or Maddog boresight nearest heat signature!
        slot.targetBanditIdx = if (lockedBanditIndex in 0 until MAX_BANDITS &&
            bandits[lockedBanditIndex].active &&
            bandits[lockedBanditIndex].aiState != BanditAiState.SPLASHED_RESPAWN &&
            seekerLockProgress01 >= 0.35f
        ) {
            lockedBanditIndex
        } else {
            findBestBoresightBandit(engine, maxConeDeg = 36.0f, maxRangeM = 3900.0f)
        }
        slot.targetPeerId = if (slot.targetBanditIdx < 0) lockedPeerId else ""

        slot.trailCount = 1
        slot.trailX[0] = slot.posX
        slot.trailY[0] = slot.posY
        slot.trailZ[0] = slot.posZ
        slot.trailSampleAccumSec = 0f

        missilesRemaining = (missilesRemaining - 1).coerceAtLeast(0)
        val lockMsg = if (slot.targetBanditIdx >= 0 && seekerState == SeekerLockState.LOCKED_FOX2) {
            "FOX-2! HEAT-SEEKER TRACKING ${bandits[slot.targetBanditIdx].callsign}"
        } else if (slot.targetBanditIdx >= 0) {
            "FOX-2 MADDOG -> SEEKING ${bandits[slot.targetBanditIdx].callsign}"
        } else {
            "FOX-2 BORESIGHT LAUNCH!"
        }
        announceBanner(lockMsg, 1.9f)
        engine.scheduler.notifyControlInputDelta(0.45f)
        com.senvia.workspace.grove.SimProceduralSoundEngine.triggerFox2MissileLaunch()
        return true
    }

    /**
     * Releases twin high-temperature magnesium-teflon IR Decoy Flares to seduce incoming heat-seeking missiles!
     */
    fun deployPlayerIrFlares(engine: SenviaFlightSimulatorEngine): Boolean {
        if (flaresRemaining <= 0) {
            announceBanner("FLARES DEPLETED — RECHARGING DISPENSER", 1.3f)
            return false
        }
        flaresRemaining = (flaresRemaining - 1).coerceAtLeast(0)
        com.senvia.workspace.grove.SimProceduralSoundEngine.triggerIrFlarePop()
        for (side in intArrayOf(-1, 1)) {
            val fl = flares.firstOrNull { !it.active } ?: flares[0]
            fl.active = true
            fl.firedByPlayer = true
            fl.ageSec = 0f
            fl.irIntensity = if (playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK) 1.45f else 1.15f
            fl.posX = engine.posX - engine.fwdX * 3.2f + engine.rightX * (1.4f * side)
            fl.posY = engine.posY - engine.fwdY * 3.2f - engine.upY * 0.6f
            fl.posZ = engine.posZ - engine.fwdZ * 3.2f + engine.rightZ * (1.4f * side)
            fl.velX = engine.velX * 0.72f + engine.rightX * (16.0f * side)
            fl.velY = engine.velY * 0.72f - 8.5f
            fl.velZ = engine.velZ * 0.72f + engine.rightZ * (16.0f * side)
        }
        announceBanner("✦ IR DECOY FLARES DEPLOYED!", 1.4f)
        return true
    }

    fun triggerImmediateCannonBurst(engine: SenviaFlightSimulatorEngine) {
        if (engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET) {
            fireSingleCannonBurst(engine)
            gunFireCooldownSec = 0.064f
        }
    }

    private fun fireSingleCannonBurst(engine: SenviaFlightSimulatorEngine) {
        val tr = tracers.firstOrNull { !it.active } ?: tracers[0]
        val side = if ((engine.simTimeSec * 60f).toInt() % 2 == 0) -0.55f else 0.55f
        tr.active = true
        tr.firedByPlayer = true
        tr.ageSec = 0f
        tr.posX = engine.posX + engine.fwdX * 4.5f + engine.rightX * side
        tr.posY = engine.posY + engine.fwdY * 4.5f + engine.rightY * side
        tr.posZ = engine.posZ + engine.fwdZ * 4.5f + engine.rightZ * side

        // Subtle auto-gimbal gun convergence toward locked bandit inside 6 deg boresight!
        var aimX = engine.fwdX
        var aimY = engine.fwdY
        var aimZ = engine.fwdZ
        if (lockedBanditIndex in 0 until MAX_BANDITS) {
            val b = bandits[lockedBanditIndex]
            if (b.active && b.aiState != BanditAiState.SPLASHED_RESPAWN) {
                val dx = b.posX - tr.posX
                val dy = b.posY - tr.posY
                val dz = b.posZ - tr.posZ
                val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1f)
                val tof = (dist / CANNON_MUZZLE_VEL_MPS).coerceIn(0f, 1.8f)
                val lx = (b.posX + b.velX * tof) - tr.posX
                val ly = (b.posY + b.velY * tof) - tr.posY
                val lz = (b.posZ + b.velZ * tof) - tr.posZ
                val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1f)
                val ux = lx / lLen; val uy = ly / lLen; val uz = lz / lLen
                val dot = ux * engine.fwdX + uy * engine.fwdY + uz * engine.fwdZ
                if (dot > 0.985f) { // within ~10 deg auto-lead assist cone
                    aimX = ux; aimY = uy; aimZ = uz
                }
            }
        }
        tr.velX = engine.velX + aimX * CANNON_MUZZLE_VEL_MPS
        tr.velY = engine.velY + aimY * CANNON_MUZZLE_VEL_MPS
        tr.velZ = engine.velZ + aimZ * CANNON_MUZZLE_VEL_MPS
    }

    private var lastListenerX: Float = 0f
    private var lastListenerY: Float = 1400f
    private var lastListenerZ: Float = 0f

    private fun spawnExplosion(wx: Float, wy: Float, wz: Float, radiusM: Float) {
        val ex = explosions.firstOrNull { !it.active } ?: explosions[0]
        ex.active = true
        ex.ageSec = 0f
        ex.posX = wx
        ex.posY = wy
        ex.posZ = wz
        ex.maxRadiusM = radiusM
        val dx = wx - lastListenerX
        val dy = wy - lastListenerY
        val dz = wz - lastListenerZ
        val distM = sqrt(dx * dx + dy * dy + dz * dz)
        com.senvia.workspace.grove.SimProceduralSoundEngine.triggerExplosionBoomAtDistance(distM, maxRangeMeters = 1500.0f)
    }

    /**
     * Evaluates player radar + IR thermal detection range in meters based on:
     *   - Selected Airframe (`F-117 Nighthawk = 0.14` vs `F-35 Lightning II = 0.52`)
     *   - Selected Mission Strategy (`Stealth Low-Obs`, `Cloud Ambush`, `High-Alt Energy`, `Close Furball`)
     *   - Terrain valley masking (`AGL < 280 m`), volumetric cloud cover (`inCloudImmersion01`), and jet throttle IR plume!
     */
    fun computeEffectiveDetectionRadiusM(engine: SenviaFlightSimulatorEngine): Float {
        val terrH = engine.terrainElevationAt(engine.posX, engine.posZ)
        val aglM = (engine.posY - terrH).coerceAtLeast(0f)
        val valleyMask = if (aglM < 310f) (0.52f + 0.48f * (aglM / 310f)) else 1.0f
        val cloudIrMask = (1.0f - 0.58f * engine.inCloudImmersion01).coerceIn(0.35f, 1.0f)
        val avgThr = 0.5f * (engine.leftJetThrust01 + engine.rightJetThrust01)
        val plumeHeat = 0.62f + 0.58f * avgThr

        val strategyFactor = when (activeStrategy) {
            MissionTacticalStrategy.STEALTH_LOW_OBSERVABLE -> {
                val stealthCompliant = (aglM < 340f || engine.inCloudImmersion01 > 0.25f || avgThr < 0.76f)
                strategyBonusActive01 = if (stealthCompliant) 1.0f else 0.45f
                if (stealthCompliant) 0.58f else 0.78f
            }
            MissionTacticalStrategy.CLOUD_AMBUSH_COVER -> {
                strategyBonusActive01 = (engine.inCloudImmersion01 * 1.6f).coerceIn(0.2f, 1.0f)
                if (engine.inCloudImmersion01 > 0.22f) 0.46f else 0.92f
            }
            MissionTacticalStrategy.HIGH_ALT_ENERGY_BVR -> {
                strategyBonusActive01 = engine.aboveCloudFraction01
                1.05f
            }
            MissionTacticalStrategy.CLOSE_DOGFIGHT_FURBALL -> {
                strategyBonusActive01 = 0.85f
                1.08f
            }
        }
        val baseRange = 3600.0f * playerAirframe.stealthSignature01 * valleyMask * cloudIrMask * plumeHeat * strategyFactor
        effectiveDetectionRadiusM = baseRange.coerceIn(290.0f, 3600.0f)
        return effectiveDetectionRadiusM
    }

    private fun findBestBoresightBandit(
        engine: SenviaFlightSimulatorEngine,
        maxConeDeg: Float,
        maxRangeM: Float,
    ): Int {
        val cosMin = cos(maxConeDeg * (PI.toFloat() / 180.0f))
        var bestIdx = -1
        var bestScore = -1.0e9f
        for (i in 0 until MAX_BANDITS) {
            val b = bandits[i]
            if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) continue
            val dx = b.posX - engine.posX
            val dy = b.posY - engine.posY
            val dz = b.posZ - engine.posZ
            val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1f)
            if (dist > maxRangeM) continue
            val dot = (dx * engine.fwdX + dy * engine.fwdY + dz * engine.fwdZ) / dist
            if (dot >= cosMin) {
                val score = dot * 2000.0f - dist * 0.25f
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
        }
        return bestIdx
    }

    /**
     * Steps AI Opponent Squadron, IR Seeker Target Lock, Proportional-Navigation Heat-Seeking Missiles,
     * 25mm Cannon Tracers, Decoy Flares, and Multi-Strategy Waypoint Mission Objectives.
     */
    fun stepCombatAndMissions(dtRaw: Float, engine: SenviaFlightSimulatorEngine) {
        val dt = dtRaw.coerceIn(0.002f, 0.08f)
        lastListenerX = engine.posX
        lastListenerY = engine.posY
        lastListenerZ = engine.posZ
        if (combatBannerTimerSec > 0f) {
            combatBannerTimerSec = (combatBannerTimerSec - dt).coerceAtLeast(0f)
        }

        // Gradual combat stores regeneration & hull self-repair so sustained dogfights stay thrilling!
        val reloadInterval = if (activeStrategy == MissionTacticalStrategy.CLOSE_DOGFIGHT_FURBALL) 6.5f else 9.5f
        if (missilesRemaining < playerAirframe.maxMissiles) {
            missileReloadAccumSec += dt
            if (missileReloadAccumSec >= reloadInterval) {
                missileReloadAccumSec = 0f
                missilesRemaining += 1
            }
        }
        if (flaresRemaining < playerAirframe.maxFlares) {
            flareReloadAccumSec += dt
            if (flareReloadAccumSec >= 7.5f) {
                flareReloadAccumSec = 0f
                flaresRemaining += 1
            }
        }
        if (playerHull01 < 1.0f) {
            playerHull01 = (playerHull01 + 0.018f * dt).coerceAtMost(1.0f)
        }

        // Fire 25mm rotary cannon bursts when trigger held OR when AUTO-GUN latch is engaged
        if (gunFireCooldownSec > 0f) gunFireCooldownSec -= dt
        if ((gunTriggerHeld || gunAutoFireLatched) && engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET && gunFireCooldownSec <= 0f) {
            gunFireCooldownSec = 0.064f
            fireSingleCannonBurst(engine)
        }

        // Spawn visible incoming cannon tracers from firing competitive multiplayer peers
        if (peerFireEmitCooldownSec > 0f) peerFireEmitCooldownSec -= dt
        if (SenviaMultiplayerNetEngine.isMultiplayerActive() &&
            SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE &&
            peerFireEmitCooldownSec <= 0f
        ) {
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("FLIGHT")) {
                if (!peer.firing) continue
                val ptr = tracers.firstOrNull { !it.active } ?: break
                val cp = cos(peer.pitch)
                val pfx = sin(peer.yaw) * cp
                val pfy = sin(peer.pitch)
                val pfz = -cos(peer.yaw) * cp
                ptr.active = true
                ptr.firedByPlayer = false
                ptr.ageSec = 0f
                ptr.posX = peer.x + pfx * 6.5f
                ptr.posY = peer.y + pfy * 6.5f
                ptr.posZ = peer.z + pfz * 6.5f
                val spd = peer.speed.coerceAtLeast(65f) + CANNON_MUZZLE_VEL_MPS
                ptr.velX = pfx * spd
                ptr.velY = pfy * spd
                ptr.velZ = pfz * spd
                peerFireEmitCooldownSec = 0.14f
            }
        }

        val detectRadiusM = computeEffectiveDetectionRadiusM(engine)
        stepWaypointObjectives(engine)
        stepAiBandits(dt, engine, detectRadiusM)
        resolveAirToAirCollisions(dt, engine)
        stepIrSeekerTargetLock(dt, engine)
        stepHeatSeekingMissiles(dt, engine)
        stepCannonTracers(dt, engine)
        stepDecoyFlaresAndExplosions(dt)
    }

    private fun resolveAirToAirCollisions(dt: Float, engine: SenviaFlightSimulatorEngine) {
        if (midAirCollisionCooldownSec > 0f) midAirCollisionCooldownSec = (midAirCollisionCooldownSec - dt).coerceAtLeast(0f)
        val airframeR = 9.5f
        val minSep = airframeR * 2.0f

        // 1. Player vs AI Bandits
        if (engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET) {
            for (b in bandits) {
                if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) continue
                val dx = engine.posX - b.posX
                val dy = engine.posY - b.posY
                val dz = engine.posZ - b.posZ
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < minSep * minSep) {
                    val dist = sqrt(d2.coerceAtLeast(0.01f))
                    val nx = dx / dist; val ny = dy / dist; val nz = dz / dist
                    val pen = (minSep - dist) * 0.52f
                    engine.posX += nx * pen; engine.posY += ny * pen; engine.posZ += nz * pen
                    b.posX -= nx * pen; b.posY -= ny * pen; b.posZ -= nz * pen
                    val relVn = (engine.velX - b.velX) * nx + (engine.velY - b.velY) * ny + (engine.velZ - b.velZ) * nz
                    if (relVn < 0f) {
                        val imp = -1.42f * relVn * 0.5f
                        engine.velX += nx * imp; engine.velY += ny * imp; engine.velZ += nz * imp
                        b.velX -= nx * imp; b.velY -= ny * imp; b.velZ -= nz * imp
                    }
                    if (midAirCollisionCooldownSec <= 0f) {
                        midAirCollisionCooldownSec = 0.65f
                        spawnExplosion(0.5f * (engine.posX + b.posX), 0.5f * (engine.posY + b.posY), 0.5f * (engine.posZ + b.posZ), 26.0f)
                        handleBanditDamaged(b, 0.35f)
                        playerHull01 = (playerHull01 - 0.18f).coerceAtLeast(0.12f)
                        announceBanner("⚠ MID-AIR COLLISION WITH ${b.callsign}!", 2.0f)
                    }
                }
            }
            // 2. Player vs Networked Multiplayer "FLIGHT" Peers
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("FLIGHT")) {
                val dx = engine.posX - peer.x
                val dy = engine.posY - peer.y
                val dz = engine.posZ - peer.z
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < minSep * minSep) {
                    val dist = sqrt(d2.coerceAtLeast(0.01f))
                    val nx = dx / dist; val ny = dy / dist; val nz = dz / dist
                    val pen = minSep - dist
                    engine.posX += nx * pen; engine.posY += ny * pen; engine.posZ += nz * pen
                    val vn = engine.velX * nx + engine.velY * ny + engine.velZ * nz
                    if (vn < 0f) {
                        engine.velX -= 1.42f * vn * nx
                        engine.velY -= 1.42f * vn * ny
                        engine.velZ -= 1.42f * vn * nz
                    }
                    if (midAirCollisionCooldownSec <= 0f) {
                        midAirCollisionCooldownSec = 0.65f
                        spawnExplosion(0.5f * (engine.posX + peer.x), 0.5f * (engine.posY + peer.y), 0.5f * (engine.posZ + peer.z), 24.0f)
                        announceBanner("⚠ MID-AIR PROXIMITY DEFLECTION!", 1.8f)
                    }
                }
            }
        }

        // 3. Bandit-vs-Bandit wingtip separation
        for (i in 0 until MAX_BANDITS) {
            val a = bandits[i]
            if (!a.active || a.aiState == BanditAiState.SPLASHED_RESPAWN) continue
            for (j in (i + 1) until MAX_BANDITS) {
                val b = bandits[j]
                if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) continue
                val dx = a.posX - b.posX; val dy = a.posY - b.posY; val dz = a.posZ - b.posZ
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < minSep * minSep) {
                    val dist = sqrt(d2.coerceAtLeast(0.01f))
                    val pen = (minSep - dist) * 0.5f
                    val nx = dx / dist; val ny = dy / dist; val nz = dz / dist
                    a.posX += nx * pen; a.posY += ny * pen; a.posZ += nz * pen
                    b.posX -= nx * pen; b.posY -= ny * pen; b.posZ -= nz * pen
                }
            }
        }
    }

    private fun stepWaypointObjectives(engine: SenviaFlightSimulatorEngine) {
        if (activeWaypointIndex >= MAX_WAYPOINTS) return
        val wp = waypoints[activeWaypointIndex]
        if (!wp.active || wp.captured) return

        val dx = wp.wx - engine.posX
        val dy = wp.wy - engine.posY
        val dz = wp.wz - engine.posZ
        val dist = sqrt(dx * dx + dy * dy + dz * dz)

        // Precision F-117 / Stealth Strategy grants wider FLIR laser-designation capture envelope on strike targets!
        val effCaptureR = wp.gateRadiusM * playerAirframe.precisionStrikeBonus *
            (if (activeStrategy == MissionTacticalStrategy.STEALTH_LOW_OBSERVABLE) 1.15f else 1.0f)

        if (dist <= effCaptureR) {
            wp.captured = true
            waypointsCapturedCount += 1
            if (wp.isStrikeTarget) {
                spawnExplosion(wp.wx, engine.terrainElevationAt(wp.wx, wp.wz) + 18f, wp.wz, 68f)
            }
            // Find next uncaptured active waypoint
            var nextIdx = activeWaypointIndex + 1
            while (nextIdx < MAX_WAYPOINTS && !waypoints[nextIdx].active) {
                nextIdx += 1
            }
            activeWaypointIndex = nextIdx
            if (nextIdx >= MAX_WAYPOINTS || waypointsCapturedCount >= activeOperation.waypointCount) {
                evaluateMissionCompletion()
            } else {
                announceBanner("✓ ${wp.name} COMPLETE -> PROCEED TO ${waypoints[activeWaypointIndex].name}", 2.6f)
            }
        }
    }

    private fun evaluateMissionCompletion() {
        if (missionAccomplished) return
        val needBandits = activeOperation == FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA && banditsSplashedCount < 4
        if (needBandits) {
            announceBanner("WAYPOINTS CLEAR — SPLASH ${4 - banditsSplashedCount} MORE BANDITS!", 2.4f)
            return
        }
        missionAccomplished = true
        missionAccomplishmentStyle = when {
            activeOperation == FlightMissionOperation.OP_NIGHTHAWK_STEALTH_CORRIDOR && !playerDetectedDuringMission ->
                "GHOST STEALTH ACCOMPLISHED (${playerAirframe.shortCode} UNDETECTED!)"
            banditsSplashedCount >= 3 && activeStrategy == MissionTacticalStrategy.HIGH_ALT_ENERGY_BVR ->
                "AIR SUPERIORITY BVR SWEEP (${banditsSplashedCount} SPLASHES)"
            banditsSplashedCount >= 3 && activeStrategy == MissionTacticalStrategy.CLOUD_AMBUSH_COVER ->
                "PHANTOM CLOUD AMBUSH VICTORY (${banditsSplashedCount} SPLASHES)"
            activeOperation == FlightMissionOperation.OP_SCENIC_RECON_WAYPOINTS ->
                "RECON NAVIGATION TOUR COMPLETE"
            else ->
                "MISSION ACCOMPLISHED (${activeStrategy.shortLabel.uppercase(Locale.US)})"
        }
        announceBanner("★ $missionAccomplishmentStyle ★", 5.0f)
    }

    private fun stepAiBandits(dt: Float, engine: SenviaFlightSimulatorEngine, playerDetectRadiusM: Float) {
        var anyLockingPlayer = false
        for (i in 0 until MAX_BANDITS) {
            val b = bandits[i]
            if (!b.active) continue

            if (b.aiState == BanditAiState.SPLASHED_RESPAWN) {
                b.respawnTimerSec -= dt
                if (b.respawnTimerSec <= 0f && activeOperation.spawnHostileBandits) {
                    // Respawn fresh reinforcement wave ahead of player in Ace Dogfight Arena!
                    if (activeOperation == FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA || !missionAccomplished) {
                        val ang = (i * 1.57f) + engine.simTimeSec * 0.25f
                        val rx = engine.posX + cos(ang) * 2150f
                        val rz = engine.posZ + sin(ang) * 2150f
                        val ry = (engine.posY + (i - 1) * 180f).coerceIn(780f, 1950f)
                        spawnBanditAt(b, i, rx, ry, rz, -cos(ang), -sin(ang))
                    }
                }
                continue
            }

            if (b.missileCooldownSec > 0f) b.missileCooldownSec -= dt
            if (b.flareCooldownSec > 0f) b.flareCooldownSec -= dt

            val toPx = engine.posX - b.posX
            val toPy = engine.posY - b.posY
            val toPz = engine.posZ - b.posZ
            val distToPlayer = sqrt(toPx * toPx + toPy * toPy + toPz * toPz).coerceAtLeast(1f)
            val uxP = toPx / distToPlayer
            val uyP = toPy / distToPlayer
            val uzP = toPz / distToPlayer

            // Check whether a player heat-seeking missile is actively Inbound on this bandit!
            var missileInboundOnBandit = false
            for (m in missiles) {
                if (m.active && m.firedByPlayer && m.targetBanditIdx == i) {
                    val mdx = m.posX - b.posX; val mdy = m.posY - b.posY; val mdz = m.posZ - b.posZ
                    if (mdx * mdx + mdy * mdy + mdz * mdz < 1150f * 1150f) {
                        missileInboundOnBandit = true
                        break
                    }
                }
            }

            // Stealth & Cloud Detection Gate!
            val canDetectPlayer = engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET &&
                (distToPlayer <= playerDetectRadiusM || (b.detectedPlayer && distToPlayer <= playerDetectRadiusM * 1.32f))

            if (canDetectPlayer && !b.detectedPlayer) {
                b.detectedPlayer = true
                if (!playerDetectedDuringMission && activeOperation == FlightMissionOperation.OP_NIGHTHAWK_STEALTH_CORRIDOR) {
                    playerDetectedDuringMission = true
                    announceBanner("⚠ RADAR CONTACT BY ${b.callsign} — STEALTH BROKEN, ENGAGE OR EVADE!", 2.6f)
                }
            } else if (!canDetectPlayer && distToPlayer > playerDetectRadiusM * 1.15f) {
                // Player vanished into clouds, valley floor, or F-117 stealth envelope!
                b.detectedPlayer = false
                b.lockOnPlayerProgress01 = max(0f, b.lockOnPlayerProgress01 - 1.5f * dt)
            }

            // Choose AI Tactical State
            val dotToPlayer = b.fwdX * uxP + b.fwdY * uyP + b.fwdZ * uzP
            b.aiState = when {
                missileInboundOnBandit -> BanditAiState.EVASIVE_BREAK
                b.detectedPlayer && dotToPlayer > 0.84f && distToPlayer in 280f..2550f -> BanditAiState.MISSILE_ATTACK
                b.detectedPlayer -> BanditAiState.LEAD_PURSUIT
                else -> BanditAiState.CAP_PATROL
            }

            // Desired 3D flight direction vector `(desX, desY, desZ)`
            var desX: Float = b.fwdX
            var desY: Float = 0.0f
            var desZ: Float = b.fwdZ

            when (b.aiState) {
                BanditAiState.SPLASHED_RESPAWN -> {
                    desX = b.fwdX; desY = 0f; desZ = b.fwdZ
                }
                BanditAiState.CAP_PATROL -> {
                    b.patrolPhaseRad = (b.patrolPhaseRad + 0.24f * dt) % GrovePiTessellationMath.TWO_PI_F
                    val orbitX = b.homeX + cos(b.patrolPhaseRad) * 620f
                    val orbitZ = b.homeZ + sin(b.patrolPhaseRad) * 620f
                    val orbitY = b.homeY + 65f * sin(b.patrolPhaseRad * 2f)
                    desX = orbitX - b.posX
                    desY = orbitY - b.posY
                    desZ = orbitZ - b.posZ
                    b.jetThrust01 = 0.68f
                    b.lockOnPlayerProgress01 = max(0f, b.lockOnPlayerProgress01 - dt)
                }
                BanditAiState.EVASIVE_BREAK -> {
                    // Hard 6G orthogonal break turn + barrel roll weave + occasional decoy flare!
                    val breakSign = if (i % 2 == 0) 1.0f else -1.0f
                    desX = b.rightX * breakSign + 0.35f * b.fwdX
                    desY = 0.42f * sin(engine.simTimeSec * 3.8f + i)
                    desZ = b.rightZ * breakSign + 0.35f * b.fwdZ
                    b.jetThrust01 = 0.98f
                    if (b.flareCooldownSec <= 0f) {
                        b.flareCooldownSec = 6.2f
                        spawnBanditFlare(b)
                    }
                }
                BanditAiState.LEAD_PURSUIT, BanditAiState.MISSILE_ATTACK -> {
                    // Lead-pursuit intercept behind/onto player!
                    val leadSec = (distToPlayer / 260.0f).coerceIn(0.2f, 2.2f)
                    if (distToPlayer < 250f) {
                        // Overshoot separation pull-up so bandits don'tram continuously
                        desX = -uxP + b.rightX * 0.8f
                        desY = 0.55f
                        desZ = -uzP + b.rightZ * 0.8f
                    } else {
                        desX = (engine.posX + engine.velX * leadSec) - b.posX
                        desY = (engine.posY + engine.velY * leadSec) - b.posY
                        desZ = (engine.posZ + engine.velZ * leadSec) - b.posZ
                    }
                    b.jetThrust01 = if (distToPlayer > 900f) 0.92f else 0.76f

                    if (b.aiState == BanditAiState.MISSILE_ATTACK) {
                        anyLockingPlayer = true
                        val cloudLockBreak = if (activeStrategy == MissionTacticalStrategy.CLOUD_AMBUSH_COVER) {
                            1.0f - 2.4f * engine.inCloudImmersion01
                        } else {
                            1.0f - 0.85f * engine.inCloudImmersion01
                        }
                        val lockRate = (0.48f * playerAirframe.stealthSignature01 * 1.6f * cloudLockBreak)
                        b.lockOnPlayerProgress01 = (b.lockOnPlayerProgress01 + lockRate * dt).coerceIn(0f, 1f)
                        if (b.lockOnPlayerProgress01 >= 1.0f && b.missileCooldownSec <= 0f) {
                            b.lockOnPlayerProgress01 = 0f
                            b.missileCooldownSec = 10.5f
                            fireBanditHeatSeekerAtPlayer(b)
                        }
                    } else {
                        b.lockOnPlayerProgress01 = max(0f, b.lockOnPlayerProgress01 - 0.6f * dt)
                    }
                }
            }

            // Terrain floor avoidance for AI Bandit
            val minSafeY = engine.terrainElevationAt(b.posX + b.fwdX * 160f, b.posZ + b.fwdZ * 160f) + 125f
            if (b.posY < minSafeY) {
                desY = max(desY, (minSafeY - b.posY) * 2.5f + 120f)
            }

            val dLen = sqrt(desX * desX + desY * desY + desZ * desZ).coerceAtLeast(1.0e-3f)
            desX /= dLen; desY /= dLen; desZ /= dLen

            // Smoothly slew Bandit forward vector & bank roll into turn!
            val turnRate = if (b.aiState == BanditAiState.EVASIVE_BREAK) 1.55f else 1.05f
            val alphaSlew = min(1.0f, turnRate * dt)
            b.fwdX += (desX - b.fwdX) * alphaSlew
            b.fwdY = (b.fwdY + (desY - b.fwdY) * alphaSlew).coerceIn(-0.68f, 0.68f)
            b.fwdZ += (desZ - b.fwdZ) * alphaSlew
            val fNorm = sqrt(b.fwdX * b.fwdX + b.fwdY * b.fwdY + b.fwdZ * b.fwdZ).coerceAtLeast(1.0e-4f)
            b.fwdX /= fNorm; b.fwdY /= fNorm; b.fwdZ /= fNorm

            // Banked body basis: tilt Up toward lateral turn acceleration so AI fighters visibly bank into turns!
            val latTurn = desX * (-b.fwdZ) + desZ * b.fwdX
            val bankAngle = (-latTurn * 1.45f).coerceIn(-1.15f, 1.15f)
            // World-level right = normalize(Fwd x WorldUp) = (-fwdZ, 0, fwdX) when right-handed (+X East, +Y Up, -Z North)
            // Wait: Fwd=(0,0,-1), WorldUp=(0,1,0) -> Fwd x WorldUp = (-1*0 - 0*1? Let's check: fy*uz - fz*uy = 0 - (-1)*1 = +1 = +X)!
            var lvlRx = -b.fwdZ
            var lvlRz = b.fwdX
            val rLen = sqrt(lvlRx * lvlRx + lvlRz * lvlRz).coerceAtLeast(1.0e-4f)
            lvlRx /= rLen; lvlRz /= rLen
            val lvlUx = -lvlRz * b.fwdY
            val lvlUy = lvlRz * b.fwdX - lvlRx * b.fwdZ
            val lvlUz = lvlRx * b.fwdY
            val cb = cos(bankAngle); val sb = sin(bankAngle)
            b.rightX = lvlRx * cb + lvlUx * sb
            b.rightY = lvlUy * sb
            b.rightZ = lvlRz * cb + lvlUz * sb
            b.upX = lvlUx * cb - lvlRx * sb
            b.upY = lvlUy * cb
            b.upZ = lvlUz * cb - lvlRz * sb

            val targetSpd = 68.0f + 46.0f * b.jetThrust01
            b.speedMps += (targetSpd - b.speedMps) * min(1f, 1.8f * dt)
            b.velX = b.fwdX * b.speedMps
            b.velY = b.fwdY * b.speedMps
            b.velZ = b.fwdZ * b.speedMps
            b.posX += b.velX * dt
            b.posY = max(minSafeY - 45f, b.posY + b.velY * dt)
            b.posZ += b.velZ * dt
        }
        rwrEnemyLockingActive = anyLockingPlayer
    }

    private fun spawnBanditFlare(b: AiBanditFighter) {
        val fl = flares.firstOrNull { !it.active } ?: return
        fl.active = true
        fl.firedByPlayer = false
        fl.ageSec = 0f
        fl.irIntensity = 0.95f
        fl.posX = b.posX - b.fwdX * 3.0f
        fl.posY = b.posY - 0.5f
        fl.posZ = b.posZ - b.fwdZ * 3.0f
        fl.velX = b.velX * 0.65f + b.rightX * 11f
        fl.velY = b.velY * 0.65f - 7f
        fl.velZ = b.velZ * 0.65f + b.rightZ * 11f
    }

    private fun fireBanditHeatSeekerAtPlayer(b: AiBanditFighter) {
        val slot = missiles.firstOrNull { !it.active } ?: return
        slot.active = true
        slot.firedByPlayer = false
        slot.targetBanditIdx = -1
        slot.decoyedByFlareIdx = -1
        slot.ageSec = 0f
        slot.posX = b.posX + b.fwdX * 4.5f
        slot.posY = b.posY + b.fwdY * 4.5f
        slot.posZ = b.posZ + b.fwdZ * 4.5f
        val launchSpd = b.speedMps + 125.0f
        slot.speedMps = launchSpd
        slot.velX = b.fwdX * launchSpd
        slot.velY = b.fwdY * launchSpd
        slot.velZ = b.fwdZ * launchSpd
        slot.trailCount = 1
        slot.trailX[0] = slot.posX
        slot.trailY[0] = slot.posY
        slot.trailZ[0] = slot.posZ
        slot.trailSampleAccumSec = 0f
        announceBanner("⚠ MISSILE LAUNCH DETECTED FROM ${b.callsign} — POP FLARE OR BREAK!", 2.6f)
    }

    /**
     * Updates 3-stage IR Seeker Target Lock (`NO_TARGET` -> `ACQUIRING_TONE` -> `LOCKED_FOX2`):
     *   - Automatically acquires bandit inside seeker boresight cone, or maintains gimballed HMD lock up to `42-48 deg`.
     *   - Rear tailpipe aspect & `Cloud Ambush` / `High-Alt Energy` strategies boost lock range and speed!
     */
    private fun stepIrSeekerTargetLock(dt: Float, engine: SenviaFlightSimulatorEngine) {
        if (engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET) {
            seekerState = SeekerLockState.NO_TARGET
            seekerLockProgress01 = 0f
            return
        }

        val maxRange = if (activeStrategy == MissionTacticalStrategy.HIGH_ALT_ENERGY_BVR && engine.aboveCloudFraction01 > 0.35f) {
            4450.0f
        } else {
            3480.0f
        }
        val acquireConeDeg = playerAirframe.seekerConeHalfDeg
        val maintainConeDeg = if (activeStrategy == MissionTacticalStrategy.CLOSE_DOGFIGHT_FURBALL) 48.0f else 40.0f

        // Validate current designated bandit or auto-pick best bandit near boresight reticle
        var cur = if (lockedBanditIndex in 0 until MAX_BANDITS) bandits[lockedBanditIndex] else null
        if (cur == null || !cur.active || cur.aiState == BanditAiState.SPLASHED_RESPAWN) {
            lockedBanditIndex = findBestBoresightBandit(engine, acquireConeDeg * 1.25f, maxRange)
            cur = if (lockedBanditIndex >= 0) bandits[lockedBanditIndex] else null
            seekerLockProgress01 = 0f
        } else {
            // If another bandit is dead-center in the reticle while current target isn't locked yet, snap to reticle target
            if (seekerState != SeekerLockState.LOCKED_FOX2) {
                val centerCand = findBestBoresightBandit(engine, acquireConeDeg * 0.75f, maxRange)
                if (centerCand >= 0 && centerCand != lockedBanditIndex) {
                    lockedBanditIndex = centerCand
                    cur = bandits[centerCand]
                    seekerLockProgress01 = 0.15f
                }
            }
        }

        // If no AI bandit is locked and session is Competitive Multiplayer, track nearest boresight FLIGHT peer!
        var lockedPeer: PeerSimState? = null
        if (cur == null &&
            SenviaMultiplayerNetEngine.isMultiplayerActive() &&
            SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE
        ) {
            val peers = SenviaMultiplayerNetEngine.activePeersFor("FLIGHT")
            val cosAcq = cos(acquireConeDeg * (PI.toFloat() / 180.0f))
            var bestScore = -1.0e9f
            for (p in peers) {
                val dx = p.x - engine.posX; val dy = p.y - engine.posY; val dz = p.z - engine.posZ
                val d = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1f)
                if (d > maxRange) continue
                val dot = (dx * engine.fwdX + dy * engine.fwdY + dz * engine.fwdZ) / d
                if (dot >= cosAcq && (dot * 2000f - d * 0.25f) > bestScore) {
                    bestScore = dot * 2000f - d * 0.25f
                    lockedPeer = p
                }
            }
            lockedPeerId = lockedPeer?.peerId.orEmpty()
        } else {
            lockedPeerId = ""
        }

        if (cur == null && lockedPeer == null) {
            seekerState = SeekerLockState.NO_TARGET
            seekerLockProgress01 = 0f
            lockedTargetDistanceM = 0f
            lockedTargetClosureMps = 0f
            return
        }

        val tgtX = cur?.posX ?: lockedPeer!!.x
        val tgtY = cur?.posY ?: lockedPeer!!.y
        val tgtZ = cur?.posZ ?: lockedPeer!!.z
        val tgtVx = cur?.velX ?: 0f
        val tgtVy = cur?.velY ?: 0f
        val tgtVz = cur?.velZ ?: 0f
        val dx = tgtX - engine.posX
        val dy = tgtY - engine.posY
        val dz = tgtZ - engine.posZ
        val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1f)
        lockedTargetDistanceM = dist
        val ux = dx / dist; val uy = dy / dist; val uz = dz / dist
        lockedTargetClosureMps = -((tgtVx - engine.velX) * ux + (tgtVy - engine.velY) * uy + (tgtVz - engine.velZ) * uz)

        val dotBoresight = ux * engine.fwdX + uy * engine.fwdY + uz * engine.fwdZ
        val cosAcquire = cos(acquireConeDeg * (PI.toFloat() / 180.0f))
        val cosMaintain = cos(maintainConeDeg * (PI.toFloat() / 180.0f))

        val inCone = if (seekerState == SeekerLockState.LOCKED_FOX2) (dotBoresight >= cosMaintain) else (dotBoresight >= cosAcquire)
        if (dist <= maxRange && inCone) {
            // Rear-aspect IR tailpipe plume bonus (`dot(banditFwd, lineOfSight) > 0` means looking straight up tailpipe!)
            val tailAspect = if (cur != null) (cur.fwdX * ux + cur.fwdY * uy + cur.fwdZ * uz).coerceIn(-1f, 1f) else 0.5f
            val irPlumeGain = 0.85f + 0.55f * ((tailAspect + 1.0f) * 0.5f) * (cur?.jetThrust01 ?: 0.85f)
            val ambushBoost = if (activeStrategy == MissionTacticalStrategy.CLOUD_AMBUSH_COVER && tailAspect > 0.2f) 1.85f else 1.0f
            val lockRate = (irPlumeGain * ambushBoost) / playerAirframe.baseLockAcquireSec

            seekerLockProgress01 = (seekerLockProgress01 + lockRate * dt).coerceIn(0f, 1f)
            seekerState = if (seekerLockProgress01 >= 0.995f) SeekerLockState.LOCKED_FOX2 else SeekerLockState.ACQUIRING_TONE
        } else {
            seekerLockProgress01 = (seekerLockProgress01 - 1.15f * dt).coerceIn(0f, 1f)
            seekerState = if (seekerLockProgress01 > 0.12f) SeekerLockState.ACQUIRING_TONE else SeekerLockState.NO_TARGET
            if (seekerState == SeekerLockState.NO_TARGET && dotBoresight < cosMaintain) {
                lockedBanditIndex = findBestBoresightBandit(engine, acquireConeDeg * 1.2f, maxRange)
            }
        }
    }

    /**
     * Integrates 3D Proportional-Navigation (`PN`) Heat-Seeking Missiles:
     *   `a_cmd = N' * V_c * (Omega_LOS x u_LOS)`, `Omega_LOS = (r x v_rel) / |r|^2`
     * with solid-rocket boost-sustain profile, IR decoy flare seduction, cloud water-vapor attenuation, and proximity detonation!
     */
    private fun stepHeatSeekingMissiles(dt: Float, engine: SenviaFlightSimulatorEngine) {
        var anyEnemyIncoming = false
        var minEnemyDist = 9999f

        for (m in missiles) {
            if (!m.active) continue
            m.ageSec += dt
            if (m.ageSec > 11.5f) {
                m.active = false
                continue
            }

            // Boost phase (0..2.4s) accelerates to Mach ~1.0 (325 m/s), then aerodynamic drag sustain
            val targetMotorSpd = if (m.ageSec < 2.4f) MISSILE_CRUISE_SPEED_MPS else 265.0f
            m.speedMps += (targetMotorSpd - m.speedMps) * min(1f, (if (m.ageSec < 2.4f) 3.2f else 0.45f) * dt)

            // Resolve 3D target position & velocity (Bandit, Player, or Decoy Flare!)
            var hasTarget = false
            var tx = 0f; var ty = 0f; var tz = 0f
            var tvx = 0f; var tvy = 0f; var tvz = 0f

            // Check if missile was seduced by an active IR decoy flare
            if (m.decoyedByFlareIdx >= 0) {
                val fl = flares[m.decoyedByFlareIdx]
                if (fl.active) {
                    hasTarget = true
                    tx = fl.posX; ty = fl.posY; tz = fl.posZ
                    tvx = fl.velX; tvy = fl.velY; tvz = fl.velZ
                }
            } else {
                // Check for newly deployed high-intensity IR flare inside seeker FOV!
                for (fi in flares.indices) {
                    val fl = flares[fi]
                    if (!fl.active || fl.firedByPlayer == m.firedByPlayer || fl.ageSec > 2.8f) continue
                    val fdx = fl.posX - m.posX; val fdy = fl.posY - m.posY; val fdz = fl.posZ - m.posZ
                    val fDist2 = fdx * fdx + fdy * fdy + fdz * fdz
                    if (fDist2 < 680f * 680f) {
                        // F-117 cooled exhaust + flare has extra high seduction probability; cloud cover boosts it too!
                        val stealthBreakEasy = if (!m.firedByPlayer && playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK) true else (fl.irIntensity > 0.9f)
                        if (stealthBreakEasy) {
                            m.decoyedByFlareIdx = fi
                            if (!m.firedByPlayer) {
                                announceBanner("✦ INCOMING MISSILE DECOYED BY IR FLARE!", 1.8f)
                            }
                            break
                        }
                    }
                }
            }

            if (!hasTarget && m.decoyedByFlareIdx < 0) {
                if (m.firedByPlayer) {
                    if (m.targetBanditIdx !in 0 until MAX_BANDITS ||
                        !bandits[m.targetBanditIdx].active ||
                        bandits[m.targetBanditIdx].aiState == BanditAiState.SPLASHED_RESPAWN
                    ) {
                        // Maddog re-acquisition in flight
                        var bestB = -1
                        var bestD2 = 1600f * 1600f
                        val mvLen = sqrt(m.velX * m.velX + m.velY * m.velY + m.velZ * m.velZ).coerceAtLeast(1f)
                        for (bi in 0 until MAX_BANDITS) {
                            val cand = bandits[bi]
                            if (!cand.active || cand.aiState == BanditAiState.SPLASHED_RESPAWN) continue
                            val rdx = cand.posX - m.posX; val rdy = cand.posY - m.posY; val rdz = cand.posZ - m.posZ
                            val d2 = rdx * rdx + rdy * rdy + rdz * rdz
                            val dot = (rdx * m.velX + rdy * m.velY + rdz * m.velZ) / (sqrt(d2.coerceAtLeast(1f)) * mvLen)
                            if (dot > 0.72f && d2 < bestD2) {
                                bestD2 = d2; bestB = bi
                            }
                        }
                        m.targetBanditIdx = bestB
                    }
                    if (m.targetBanditIdx in 0 until MAX_BANDITS) {
                        val b = bandits[m.targetBanditIdx]
                        if (b.active && b.aiState != BanditAiState.SPLASHED_RESPAWN) {
                            hasTarget = true
                            tx = b.posX; ty = b.posY; tz = b.posZ
                            tvx = b.velX; tvy = b.velY; tvz = b.velZ
                        }
                    } else if (m.targetPeerId.isNotEmpty() && SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) {
                        val p = SenviaMultiplayerNetEngine.activePeersFor("FLIGHT").firstOrNull { it.peerId == m.targetPeerId }
                        if (p != null) {
                            hasTarget = true
                            tx = p.x; ty = p.y; tz = p.z
                        }
                    }
                } else if (engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET) {
                    // Enemy missile tracking player — unless player dives deep into dense cloud with Cloud Ambush or F-117 stealth!
                    val cloudBlind = (activeStrategy == MissionTacticalStrategy.CLOUD_AMBUSH_COVER && engine.inCloudImmersion01 > 0.52f) ||
                        (playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK && engine.inCloudImmersion01 > 0.36f)
                    if (!cloudBlind) {
                        hasTarget = true
                        tx = engine.posX; ty = engine.posY; tz = engine.posZ
                        tvx = engine.velX; tvy = engine.velY; tvz = engine.velZ
                    }
                }
            }

            if (hasTarget) {
                val rx = tx - m.posX
                val ry = ty - m.posY
                val rz = tz - m.posZ
                val rDist = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(0.5f)

                if (!m.firedByPlayer && m.decoyedByFlareIdx < 0) {
                    anyEnemyIncoming = true
                    if (rDist < minEnemyDist) minEnemyDist = rDist
                }

                // Proximity Fuze Warhead Detonation Check!
                if (rDist <= MISSILE_PROXIMITY_FUZE_M) {
                    spawnExplosion(tx, ty, tz, 52.0f)
                    m.active = false
                    if (m.decoyedByFlareIdx >= 0) {
                        flares[m.decoyedByFlareIdx].active = false
                    } else if (m.firedByPlayer && m.targetBanditIdx in 0 until MAX_BANDITS) {
                        handleBanditDamaged(bandits[m.targetBanditIdx], 1.15f)
                    } else if (m.firedByPlayer && m.targetPeerId.isNotEmpty()) {
                        peerHitsScoredCount++
                        announceBanner("💥 FOX-2 HIT PEER-${m.targetPeerId.takeLast(4)}!", 2.2f)
                    } else if (!m.firedByPlayer) {
                        playerHull01 = (playerHull01 - 0.28f).coerceAtLeast(0.12f)
                        announceBanner("⚠ MISSILE PROXIMITY HIT — HULL ${(playerHull01 * 100f).roundToInt()}%!", 2.2f)
                    }
                    continue
                }

                // 3D True Proportional Navigation (`a_cmd = N' * V_c * (Omega_LOS x u_LOS)`)!
                val ux = rx / rDist; val uy = ry / rDist; val uz = rz / rDist
                val vRelX = tvx - m.velX
                val vRelY = tvy - m.velY
                val vRelZ = tvz - m.velZ
                val closingVel = max(45.0f, -(rx * vRelX + ry * vRelY + rz * vRelZ) / rDist)
                val invR2 = 1.0f / (rDist * rDist)

                // LOS angular rate vector Omega = (r x v_rel) / |r|^2
                val omX = (ry * vRelZ - rz * vRelY) * invR2
                val omY = (rz * vRelX - rx * vRelZ) * invR2
                val omZ = (rx * vRelY - ry * vRelX) * invR2

                // Lateral command a_PN = N' * V_c * (Omega x u_LOS)
                val gain = PN_NAVIGATION_GAIN * closingVel
                var ax = gain * (omY * uz - omZ * uy)
                var ay = gain * (omZ * ux - omX * uz)
                var az = gain * (omX * uy - omY * ux)
                val aMag = sqrt(ax * ax + ay * ay + az * az)
                if (aMag > MISSILE_MAX_ACCEL_MPS2) {
                    val s = MISSILE_MAX_ACCEL_MPS2 / aMag
                    ax *= s; ay *= s; az *= s
                }

                m.velX += ax * dt
                m.velY += ay * dt
                m.velZ += az * dt
            }

            // Renormalize missile velocity to current boost/sustain speed
            val vNow = sqrt(m.velX * m.velX + m.velY * m.velY + m.velZ * m.velZ).coerceAtLeast(1f)
            val sSpd = m.speedMps / vNow
            m.velX *= sSpd; m.velY *= sSpd; m.velZ *= sSpd

            m.posX += m.velX * dt
            m.posY += m.velY * dt
            m.posZ += m.velZ * dt

            if (m.posY <= engine.terrainElevationAt(m.posX, m.posZ) + 4.0f) {
                spawnExplosion(m.posX, m.posY, m.posZ, 32f)
                m.active = false
                continue
            }

            // Record 3D curved smoke plume trail points
            m.trailSampleAccumSec += dt
            if (m.trailSampleAccumSec >= 0.055f) {
                m.trailSampleAccumSec = 0f
                val limit = min(m.trailCount, m.trailX.size - 1)
                for (k in limit downTo 1) {
                    m.trailX[k] = m.trailX[k - 1]
                    m.trailY[k] = m.trailY[k - 1]
                    m.trailZ[k] = m.trailZ[k - 1]
                }
                m.trailX[0] = m.posX
                m.trailY[0] = m.posY
                m.trailZ[0] = m.posZ
                m.trailCount = min(m.trailX.size, m.trailCount + 1)
            }
        }

        incomingEnemyMissileActive = anyEnemyIncoming
        incomingMissileDistM = minEnemyDist
    }

    private fun handleBanditDamaged(b: AiBanditFighter, damage01: Float) {
        if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) return
        b.hullIntegrity01 -= damage01
        if (b.hullIntegrity01 <= 0f) {
            b.hullIntegrity01 = 0f
            b.aiState = BanditAiState.SPLASHED_RESPAWN
            b.respawnTimerSec = 5.2f
            banditsSplashedCount += 1
            spawnExplosion(b.posX, b.posY, b.posZ, 58.0f)
            if (lockedBanditIndex == b.slotIndex) {
                lockedBanditIndex = -1
                seekerState = SeekerLockState.NO_TARGET
                seekerLockProgress01 = 0f
            }
            announceBanner("💥 SPLASH ONE! ${b.callsign} DOWN (KILLS: $banditsSplashedCount)", 2.8f)
            if (activeOperation == FlightMissionOperation.OP_ACE_DOGFIGHT_ARENA && banditsSplashedCount >= 4 && !missionAccomplished) {
                evaluateMissionCompletion()
            }
        }
    }

    private fun stepCannonTracers(dt: Float, engine: SenviaFlightSimulatorEngine) {
        val dmgPerHit = if (activeStrategy == MissionTacticalStrategy.CLOSE_DOGFIGHT_FURBALL) 0.32f else 0.22f
        val competitiveNet = SenviaMultiplayerNetEngine.isMultiplayerActive() && SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE
        val flightPeers = if (competitiveNet) SenviaMultiplayerNetEngine.activePeersFor("FLIGHT") else emptyList()
        for (tr in tracers) {
            if (!tr.active) continue
            tr.ageSec += dt
            if (tr.ageSec > 1.75f) {
                tr.active = false
                continue
            }
            tr.posX += tr.velX * dt
            tr.posY += (tr.velY - 4.9f * tr.ageSec) * dt
            tr.posZ += tr.velZ * dt

            if (tr.firedByPlayer) {
                var hit = false
                for (b in bandits) {
                    if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) continue
                    val dx = b.posX - tr.posX
                    val dy = b.posY - tr.posY
                    val dz = b.posZ - tr.posZ
                    if (dx * dx + dy * dy + dz * dz <= 22.0f * 22.0f) {
                        tr.active = false
                        spawnExplosion(tr.posX, tr.posY, tr.posZ, 16.0f)
                        handleBanditDamaged(b, dmgPerHit)
                        hit = true
                        break
                    }
                }
                if (!hit && competitiveNet) {
                    for (p in flightPeers) {
                        val dx = p.x - tr.posX
                        val dy = p.y - tr.posY
                        val dz = p.z - tr.posZ
                        if (dx * dx + dy * dy + dz * dz <= 22.0f * 22.0f) {
                            tr.active = false
                            peerHitsScoredCount++
                            spawnExplosion(tr.posX, tr.posY, tr.posZ, 18.0f)
                            announceBanner("💥 25MM HIT PEER-${p.peerId.takeLast(4)}!", 1.8f)
                            break
                        }
                    }
                }
            } else if (competitiveNet && engine.ejectSystem.phase == PilotFlightPhase.IN_COCKPIT_JET) {
                val dx = engine.posX - tr.posX
                val dy = engine.posY - tr.posY
                val dz = engine.posZ - tr.posZ
                if (dx * dx + dy * dy + dz * dz <= 20.0f * 20.0f) {
                    tr.active = false
                    spawnExplosion(tr.posX, tr.posY, tr.posZ, 16.0f)
                    playerHull01 = (playerHull01 - 0.14f).coerceAtLeast(0.12f)
                    announceBanner("⚠ HIT BY PEER CANNON FIRE!", 1.8f)
                }
            }
        }
    }

    private fun stepDecoyFlaresAndExplosions(dt: Float) {
        for (fl in flares) {
            if (!fl.active) continue
            fl.ageSec += dt
            if (fl.ageSec > 3.2f) {
                fl.active = false
                continue
            }
            fl.velX *= (1.0f - 0.55f * dt)
            fl.velZ *= (1.0f - 0.55f * dt)
            fl.velY -= 9.8f * dt
            fl.posX += fl.velX * dt
            fl.posY += fl.velY * dt
            fl.posZ += fl.velZ * dt
        }
        for (ex in explosions) {
            if (!ex.active) continue
            ex.ageSec += dt
            if (ex.ageSec > 1.55f) {
                ex.active = false
            }
        }
    }

    // ============================================================================================
    // 3D TRIANGULATED AIRFRAME RENDERERS: F-35 LIGHTNING II, F-117 NIGHTHAWK & AI AGGRESSOR BANDIT
    // ============================================================================================

    fun drawSelectedAirframe3D(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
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
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (playerAirframe == TacticalJetAirframe.F117_NIGHTHAWK) {
            drawF117NighthawkFaceted3D(
                canvas, engine, w, h, d,
                posX, posY, posZ,
                fwdX, fwdY, fwdZ,
                upX, upY, upZ,
                rightX, rightY, rightZ,
                leftThrust01, rightThrust01, rudderDeflect,
                fillPaint, linePaint,
            )
        } else {
            drawF35Lightning3D(
                canvas, engine, w, h, d,
                posX, posY, posZ,
                fwdX, fwdY, fwdZ,
                upX, upY, upZ,
                rightX, rightY, rightZ,
                leftThrust01, rightThrust01, rudderDeflect,
                fillPaint, linePaint,
            )
        }
    }

    /**
     * Renders the 3D Triangulated **F-117A Nighthawk** Stealth Fighter (`Canvas.VertexMode.TRIANGLES`):
     * Authentic Hopalong Faceted Polyhedral Pyramid/Diamond fuselage, serrated gold-coated V-windscreen,
     * 67.5-deg sharp arrow-delta wings, butterfly canted V-tails, and wide low-IR platypus trailing slot exhaust!
     */
    private fun drawF117NighthawkFaceted3D(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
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
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val rudOff = rudderDeflect * 0.28f
        // Upward-pivoting spoiler/drag flaps (`+up` local Y) when deployed!
        val symFlapDroop = engine.flapDeflection01 * 0.44f
        val flapDiff = engine.flapShiftInput * 0.22f
        // Faceted polyhedral local vertices [fwd, up, right] in meters
        val verts = arrayOf(
            floatArrayOf(5.7f, -0.10f, 0.0f),     // 0: Sharp needle nose apex
            floatArrayOf(2.15f, 0.46f, 0.0f),     // 1: Forward V-canopy apex
            floatArrayOf(0.55f, 0.96f, 0.0f),     // 2: High faceted pyramid crown apex!
            floatArrayOf(-2.45f, 0.36f, 0.0f),    // 3: Dorsal spine aft ridge
            floatArrayOf(-4.55f, 0.06f, -1.05f),  // 4: Platypus wide flat exhaust slot left
            floatArrayOf(-4.55f, 0.06f, 1.05f),   // 5: Platypus wide flat exhaust slot right
            floatArrayOf(1.95f, -0.06f, -1.18f),  // 6: Left chine intake facet corner
            floatArrayOf(1.95f, -0.06f, 1.18f),   // 7: Right chine intake facet corner
            floatArrayOf(-2.95f, -0.08f, -6.15f), // 8: Left 67.5-deg swept delta wingtip!
            floatArrayOf(-3.65f, -0.06f + symFlapDroop - flapDiff, -4.45f), // 9: Left faceted trailing inner elevon
            floatArrayOf(-2.95f, -0.08f, 6.15f),  // 10: Right 67.5-deg swept delta wingtip!
            floatArrayOf(-3.65f, -0.06f + symFlapDroop + flapDiff, 4.45f),  // 11: Right faceted trailing inner elevon
            floatArrayOf(-5.15f, 1.35f, -1.55f + rudOff), // 12: Left butterfly V-tail apex
            floatArrayOf(-5.15f, 1.35f, 1.55f + rudOff),  // 13: Right butterfly V-tail apex
            floatArrayOf(-4.25f, 0.04f, 0.0f),    // 14: Center tail keel
        )

        for (i in verts.indices) {
            val lf = verts[i][0]; val lu = verts[i][1]; val lr = verts[i][2]
            val wx = posX + fwdX * lf + upX * lu + rightX * lr
            val wy = posY + fwdY * lf + upY * lu + rightY * lr
            val wz = posZ + fwdZ * lf + upZ * lu + rightZ * lr
            engine.projectWorldPoint(wx, wy, wz, w, h, pA)
            if (pA[3] <= 0f) return
            meshScreen[i * 4] = pA[0]
            meshScreen[i * 4 + 1] = pA[1]
            meshScreen[i * 4 + 2] = pA[2]
            meshScreen[i * 4 + 3] = pA[3]
        }

        // Crisp flat-faceted specular contrast so every diamond stealth plane catches sunlight/moonlight distinctly!
        val sunDotUp = (upX * engine.sunDirX + upY * engine.sunDirY + upZ * engine.sunDirZ).coerceIn(-0.4f, 1.0f)
        val sunDotRight = (rightX * engine.sunDirX + rightY * engine.sunDirY + rightZ * engine.sunDirZ).coerceIn(-1.0f, 1.0f)
        val baseLum = (0.68f + 0.45f * sunDotUp.coerceAtLeast(0f) + engine.starVisibility01 * 0.25f).coerceIn(0.55f, 1.25f)

        val ramObsidian = GrovePiTessellationMath.scaleColorRgb(0xFF151B24.toInt(), baseLum, 255)
        val ramFacetPort = GrovePiTessellationMath.scaleColorRgb(0xFF232C3B.toInt(), baseLum * (1.0f - 0.18f * sunDotRight), 255)
        val ramFacetStbd = GrovePiTessellationMath.scaleColorRgb(0xFF2B3648.toInt(), baseLum * (1.0f + 0.18f * sunDotRight), 255)
        val ramWingCharcoal = GrovePiTessellationMath.scaleColorRgb(0xFF1A222E.toInt(), baseLum, 255)
        val goldIrCanopy = GrovePiTessellationMath.scaleColorRgb(0xFFD99B26.toInt(), (baseLum * 0.95f).coerceAtLeast(0.72f), 255)

        fun triFlat(a: Int, b: Int, c: Int, col: Int) {
            GrovePiTessellationMath.pushTriangle(
                meshScreen[a * 4], meshScreen[a * 4 + 1], col,
                meshScreen[b * 4], meshScreen[b * 4 + 1], col,
                meshScreen[c * 4], meshScreen[c * 4 + 1], col,
            )
        }

        GrovePiTessellationMath.beginTriangleBatch()
        // Sharp swept arrow-delta stealth wings
        triFlat(6, 8, 9, ramWingCharcoal)
        triFlat(6, 9, 4, ramFacetPort)
        triFlat(7, 10, 11, ramWingCharcoal)
        triFlat(7, 11, 5, ramFacetStbd)
        // Nose pyramid facets
        triFlat(0, 6, 1, ramFacetPort)
        triFlat(0, 1, 7, ramFacetStbd)
        // Serrated gold-ITO radar-reflective faceted V-canopy panes!
        triFlat(1, 6, 2, goldIrCanopy)
        triFlat(1, 2, 7, goldIrCanopy)
        // Aft pyramid diamond dorsal facets & platypus deck
        triFlat(2, 6, 3, ramFacetPort)
        triFlat(2, 3, 7, ramFacetStbd)
        triFlat(3, 6, 4, ramObsidian)
        triFlat(3, 4, 14, ramFacetPort)
        triFlat(3, 14, 5, ramFacetStbd)
        triFlat(3, 5, 7, ramObsidian)
        // Butterfly canted V-tails
        triFlat(4, 12, 14, ramFacetPort)
        triFlat(5, 13, 14, ramFacetStbd)

        // Highlight stealth facet crease lines in crisp slate-cyan so F-117 polyhedral geometry pops even against night skies!
        GrovePiTessellationMath.flushTriangleBatch(
            canvas,
            fillPaint,
            true,
            if (engine.showPiTessellationWire) 0xDD38F8FF.toInt() else 0x884B6078.toInt(),
            (if (engine.showPiTessellationWire) 1.05f else 0.85f) * d,
            linePaint,
        )

        // Cooled Low-Observable Platypus Slot Exhaust (subtle low-IR indigo-cyan slit instead of hot circular torch!)
        val avgThr = 0.5f * (leftThrust01 + rightThrust01)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = Color.argb((75 + avgThr * 115f).toInt().coerceIn(60, 195), 56, 189, 248)
        linePaint.strokeWidth = (1.6f + avgThr * 1.8f) * d
        canvas.drawLine(meshScreen[4 * 4], meshScreen[4 * 4 + 1], meshScreen[14 * 4], meshScreen[14 * 4 + 1], linePaint)
        canvas.drawLine(meshScreen[14 * 4], meshScreen[14 * 4 + 1], meshScreen[5 * 4], meshScreen[5 * 4 + 1], linePaint)
    }

    /**
     * Renders the 3D Triangulated **F-35A Lightning II** 5th-Gen Multi-Role Stealth Fighter (`Canvas.VertexMode.TRIANGLES`):
     * Chined stealth radome, Diverterless Supersonic Inlet (DSI) shoulders, trapezoidal diamond wings,
     * horizontal tailplanes, twin canted vertical tails, gold-tinted bubble canopy & glowing F135 vectoring nozzle!
     */
    private fun drawF35Lightning3D(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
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
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val rudOff = rudderDeflect * 0.32f
        // Upward-pivoting spoiler/drag flaps (`+up` local Y) when deployed!
        val symFlapDroop = engine.flapDeflection01 * 0.48f
        val flapDiff = engine.flapShiftInput * 0.24f
        val verts = arrayOf(
            floatArrayOf(5.15f, -0.04f, 0.0f),    // 0: Chined stealth radome tip
            floatArrayOf(1.95f, 0.54f, 0.0f),     // 1: Forward golden bubble canopy
            floatArrayOf(-0.45f, 0.62f, 0.0f),    // 2: Aft canopy dorsal hump (B-fan spine)
            floatArrayOf(-4.35f, 0.34f, 0.0f),    // 3: F135 nozzle dorsal shroud
            floatArrayOf(1.75f, 0.04f, -0.92f),   // 4: Left DSI intake shoulder chine
            floatArrayOf(1.75f, 0.04f, 0.92f),    // 5: Right DSI intake shoulder chine
            floatArrayOf(-1.85f, 0.03f + symFlapDroop * 0.55f - flapDiff * 0.45f, -0.86f),  // 6: Left wing root trailing flap
            floatArrayOf(-1.85f, 0.03f + symFlapDroop * 0.55f + flapDiff * 0.45f, 0.86f),   // 7: Right wing root trailing flap
            floatArrayOf(-0.85f, 0.06f, -5.35f),  // 8: Left diamond wingtip leading
            floatArrayOf(-1.95f, 0.06f + symFlapDroop - flapDiff, -5.15f),  // 9: Left diamond wingtip trailing flap
            floatArrayOf(-0.85f, 0.06f, 5.35f),   // 10: Right diamond wingtip leading
            floatArrayOf(-1.95f, 0.06f + symFlapDroop + flapDiff, 5.15f),   // 11: Right diamond wingtip trailing flap
            floatArrayOf(-4.55f, 1.44f, -1.24f + rudOff), // 12: Left canted vertical stabilizer top
            floatArrayOf(-4.55f, 1.44f, 1.24f + rudOff),  // 13: Right canted vertical stabilizer top
            floatArrayOf(-4.75f, 0.08f, -2.55f),  // 14: Left stealth horizontal taileron tip
            floatArrayOf(-4.75f, 0.08f, 2.55f),   // 15: Right stealth horizontal taileron tip
        )

        for (i in verts.indices) {
            val lf = verts[i][0]; val lu = verts[i][1]; val lr = verts[i][2]
            val wx = posX + fwdX * lf + upX * lu + rightX * lr
            val wy = posY + fwdY * lf + upY * lu + rightY * lr
            val wz = posZ + fwdZ * lf + upZ * lu + rightZ * lr
            engine.projectWorldPoint(wx, wy, wz, w, h, pA)
            if (pA[3] <= 0f) return
            meshScreen[i * 4] = pA[0]
            meshScreen[i * 4 + 1] = pA[1]
            meshScreen[i * 4 + 2] = pA[2]
            meshScreen[i * 4 + 3] = pA[3]
        }

        val sunShade = (0.56f + 0.52f * (upX * engine.sunDirX + upY * engine.sunDirY + upZ * engine.sunDirZ).coerceAtLeast(0f) + engine.starVisibility01 * 0.22f).coerceIn(0.42f, 1.18f)
        val ramGunmetalTop = GrovePiTessellationMath.scaleColorRgb(0xFF64748B.toInt(), sunShade, 255)
        val ramChineLight = GrovePiTessellationMath.scaleColorRgb(0xFF94A3B8.toInt(), sunShade, 255)
        val ramBellySide = GrovePiTessellationMath.scaleColorRgb(0xFF475569.toInt(), sunShade, 255)
        val goldCanopy = 0xEEB47B1E.toInt()
        val tailCol = GrovePiTessellationMath.scaleColorRgb(0xFF334155.toInt(), sunShade, 255)

        fun tri(a: Int, b: Int, c: Int, ca: Int, cb: Int, cc: Int) {
            GrovePiTessellationMath.pushTriangle(
                meshScreen[a * 4], meshScreen[a * 4 + 1], ca,
                meshScreen[b * 4], meshScreen[b * 4 + 1], cb,
                meshScreen[c * 4], meshScreen[c * 4 + 1], cc,
            )
        }

        GrovePiTessellationMath.beginTriangleBatch()
        tri(4, 8, 9, ramGunmetalTop, ramChineLight, ramBellySide)
        tri(4, 9, 6, ramGunmetalTop, ramBellySide, ramBellySide)
        tri(5, 10, 11, ramGunmetalTop, ramChineLight, ramBellySide)
        tri(5, 11, 7, ramGunmetalTop, ramBellySide, ramBellySide)
        tri(6, 14, 3, ramBellySide, ramChineLight, ramGunmetalTop)
        tri(7, 15, 3, ramBellySide, ramChineLight, ramGunmetalTop)
        tri(0, 4, 1, ramChineLight, ramBellySide, goldCanopy)
        tri(0, 1, 5, ramChineLight, goldCanopy, ramBellySide)
        tri(1, 4, 6, goldCanopy, ramGunmetalTop, ramBellySide)
        tri(1, 6, 2, goldCanopy, ramBellySide, goldCanopy)
        tri(1, 2, 7, goldCanopy, goldCanopy, ramBellySide)
        tri(1, 7, 5, goldCanopy, ramBellySide, ramGunmetalTop)
        tri(2, 6, 3, ramGunmetalTop, ramBellySide, ramChineLight)
        tri(2, 3, 7, ramGunmetalTop, ramChineLight, ramBellySide)
        tri(6, 12, 3, ramBellySide, tailCol, ramChineLight)
        tri(7, 13, 3, ramBellySide, tailCol, ramChineLight)

        GrovePiTessellationMath.flushTriangleBatch(
            canvas,
            fillPaint,
            true,
            if (engine.showPiTessellationWire) 0xCC38F8FF.toInt() else 0x661E293B,
            (if (engine.showPiTessellationWire) 1.0f else 0.7f) * d,
            linePaint,
        )

        // Pratt & Whitney F135 glowing serrated afterburner + asymmetric L/R thrust vector plumes!
        for (nacelle in 0..1) {
            val sideOff = if (nacelle == 0) -0.34f else 0.34f
            val thr = if (nacelle == 0) leftThrust01 else rightThrust01
            val nxW = posX - fwdX * 4.45f + upX * 0.16f + rightX * sideOff
            val nyW = posY - fwdY * 4.45f + upY * 0.16f + rightY * sideOff
            val nzW = posZ - fwdZ * 4.45f + upZ * 0.16f + rightZ * sideOff
            engine.projectWorldPoint(nxW, nyW, nzW, w, h, pA)
            if (pA[3] > 0f) {
                val glowR = (3.0f + thr * 5.4f) * d
                fillPaint.color = 0x66FB923C
                canvas.drawCircle(pA[0], pA[1], glowR * 1.65f, fillPaint)
                fillPaint.color = if (thr > 0.80f) 0xFFFFE082.toInt() else 0xFF38BDF8.toInt()
                canvas.drawCircle(pA[0], pA[1], glowR * 0.82f, fillPaint)
            }
        }
        // Wingtip AIM-9 Sidewinder Rails & Tactical Navigation Lights
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 2.0f * d
        linePaint.color = 0xFFE2E8F0.toInt()
        for (sideTip in intArrayOf(8, 10)) {
            val sSign = if (sideTip == 8) -5.42f else 5.42f
            val tipLead = meshScreen[sideTip * 4]
            val tipLeadY = meshScreen[sideTip * 4 + 1]
            val tipTrail = meshScreen[(sideTip + 1) * 4]
            val tipTrailY = meshScreen[(sideTip + 1) * 4 + 1]
            canvas.drawLine(tipLead, tipLeadY, tipTrail, tipTrailY, linePaint)
            val dsiX = posX + fwdX * 1.65f + rightX * (sSign * 0.16f)
            val dsiY = posY + fwdY * 1.65f + rightY * (sSign * 0.16f)
            val dsiZ = posZ + fwdZ * 1.65f + rightZ * (sSign * 0.16f)
            engine.projectWorldPoint(dsiX, dsiY, dsiZ, w, h, pA)
            if (pA[3] > 0f) {
                fillPaint.color = 0xFF0A141C.toInt()
                canvas.drawCircle(pA[0], pA[1], 2.2f * d, fillPaint)
            }
        }
        fillPaint.color = 0xFFEF4444.toInt()
        canvas.drawCircle(meshScreen[8 * 4], meshScreen[8 * 4 + 1], 2.2f * d, fillPaint)
        fillPaint.color = 0xFF22C55E.toInt()
        canvas.drawCircle(meshScreen[10 * 4], meshScreen[10 * 4 + 1], 2.2f * d, fillPaint)
    }

    /**
     * Renders an AI Opponent Aggressor Jet in 3D perspective (`Canvas.VertexMode.TRIANGLES`), sorted seamlessly with clouds!
     */
    fun drawAiBanditFighter3D(
        canvas: Canvas,
        banditIndex: Int,
        engine: SenviaFlightSimulatorEngine,
        w: Float,
        h: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (banditIndex !in 0 until MAX_BANDITS) return
        val b = bandits[banditIndex]
        if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) return
        val banditHide = kotlin.math.max(
            engine.viewportCloudFog01 * 0.95f,
            engine.computeCloudSegmentOcclusion01(engine.camEyeX, engine.camEyeY, engine.camEyeZ, b.posX, b.posY, b.posZ),
        )
        if (banditHide >= 0.84f) return

        // Scale slightly up at long range (`1.35x`) so dogfight bandits remain visually readable at 1.5-2.5 km!
        val sc = 1.45f
        val verts = arrayOf(
            floatArrayOf(5.4f * sc, 0.0f, 0.0f),       // 0: Nose
            floatArrayOf(1.5f * sc, 0.58f * sc, 0.0f), // 1: Canopy
            floatArrayOf(-4.5f * sc, 0.28f * sc, 0.0f),// 2: Tail spine
            floatArrayOf(1.2f * sc, 0.0f, -0.9f * sc), // 3: Left root
            floatArrayOf(1.2f * sc, 0.0f, 0.9f * sc),  // 4: Right root
            floatArrayOf(-2.4f * sc, 0.0f, -5.8f * sc),// 5: Left swept wingtip
            floatArrayOf(-3.2f * sc, 0.0f, -0.9f * sc),// 6: Left aft root
            floatArrayOf(-2.4f * sc, 0.0f, 5.8f * sc), // 7: Right swept wingtip
            floatArrayOf(-3.2f * sc, 0.0f, 0.9f * sc), // 8: Right aft root
            floatArrayOf(-4.8f * sc, 1.55f * sc, -1.25f * sc), // 9: Left twin tail fin
            floatArrayOf(-4.8f * sc, 1.55f * sc, 1.25f * sc),  // 10: Right twin tail fin
        )

        for (i in verts.indices) {
            val lf = verts[i][0]; val lu = verts[i][1]; val lr = verts[i][2]
            val wx = b.posX + b.fwdX * lf + b.upX * lu + b.rightX * lr
            val wy = b.posY + b.fwdY * lf + b.upY * lu + b.rightY * lr
            val wz = b.posZ + b.fwdZ * lf + b.upZ * lu + b.rightZ * lr
            engine.projectWorldPoint(wx, wy, wz, w, h, pA)
            if (pA[3] <= 0f) return
            meshScreen[i * 4] = pA[0]
            meshScreen[i * 4 + 1] = pA[1]
            meshScreen[i * 4 + 2] = pA[2]
            meshScreen[i * 4 + 3] = pA[3]
        }

        val cBody = if (b.airframeKind == 0) 0xFF7F1D1D.toInt() else 0xFF312E81.toInt()
        val cWing = if (b.airframeKind == 0) 0xFFB91C1C.toInt() else 0xFF4338CA.toInt()
        val cTrim = 0xFFF87171.toInt()
        val cCanopy = 0xEE0F172A.toInt()

        fun triB(i0: Int, i1: Int, i2: Int, col0: Int, col1: Int, col2: Int) {
            GrovePiTessellationMath.pushTriangle(
                meshScreen[i0 * 4], meshScreen[i0 * 4 + 1], col0,
                meshScreen[i1 * 4], meshScreen[i1 * 4 + 1], col1,
                meshScreen[i2 * 4], meshScreen[i2 * 4 + 1], col2,
            )
        }

        GrovePiTessellationMath.beginTriangleBatch()
        triB(3, 5, 6, cBody, cTrim, cWing)
        triB(4, 7, 8, cBody, cTrim, cWing)
        triB(0, 3, 1, cTrim, cBody, cCanopy)
        triB(0, 1, 4, cTrim, cCanopy, cBody)
        triB(1, 3, 6, cCanopy, cBody, cBody)
        triB(1, 6, 2, cCanopy, cBody, cWing)
        triB(1, 2, 8, cCanopy, cWing, cBody)
        triB(1, 8, 4, cCanopy, cBody, cBody)
        triB(6, 9, 2, cBody, cTrim, cBody)
        triB(8, 10, 2, cBody, cTrim, cBody)
        GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, true, 0x88FCA5A5.toInt(), 0.75f * d, linePaint)

        // Wingtip aerodynamic condensation trails on maneuvering AI bandit fighter!
        if (engine.showAirfoilStreamlines || b.jetThrust01 > 0.68f) {
            linePaint.style = Paint.Style.STROKE
            linePaint.color = 0x99E0F2FE.toInt()
            linePaint.strokeWidth = 1.15f * d
            for (tipIdx in intArrayOf(5, 7)) {
                val sideSgn = if (tipIdx == 5) -1f else 1f
                val txW = b.posX - b.fwdX * (2.4f * sc) + b.rightX * (5.8f * sc * sideSgn)
                val tyW = b.posY - b.fwdY * (2.4f * sc) + b.rightY * (5.8f * sc * sideSgn)
                val tzW = b.posZ - b.fwdZ * (2.4f * sc) + b.rightZ * (5.8f * sc * sideSgn)
                engine.projectWorldPoint(txW - b.fwdX * 14f, tyW - b.fwdY * 14f, tzW - b.fwdZ * 14f, w, h, pA)
                if (pA[3] > 6f) {
                    canvas.drawLine(meshScreen[tipIdx * 4], meshScreen[tipIdx * 4 + 1], pA[0], pA[1], linePaint)
                }
            }
        }

        // Glowing hot IR afterburner signature on tail of AI bandit!
        val exX = b.posX - b.fwdX * (4.6f * sc)
        val exY = b.posY - b.fwdY * (4.6f * sc)
        val exZ = b.posZ - b.fwdZ * (4.6f * sc)
        engine.projectWorldPoint(exX, exY, exZ, w, h, pA)
        if (pA[3] > 0f) {
            val gr = (12.0f * pA[2] * b.jetThrust01).coerceIn(2.2f * d, 9.5f * d)
            fillPaint.color = 0x99F97316.toInt()
            canvas.drawCircle(pA[0], pA[1], gr * 1.5f, fillPaint)
            fillPaint.color = 0xFFFFF176.toInt()
            canvas.drawCircle(pA[0], pA[1], gr * 0.75f, fillPaint)
        }
    }

    /**
     * Renders 3D Waypoint Holographic Sky-Gates, Heat-Seeking Missiles + Smoke Trails,
     * 25mm Cannon Tracers, Decoy Flares, and 3D Fireball Explosions.
     */
    fun draw3DWaypointsMissilesAndEffects(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
        w: Float,
        h: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        smallPaint: Paint,
    ) {
        // 1) 3D Waypoint Holographic Octagonal Sky-Gates & Vertical Light Beacons
        for (i in 0 until MAX_WAYPOINTS) {
            val wp = waypoints[i]
            if (!wp.active || wp.captured) continue
            val isCurrent = (i == activeWaypointIndex)
            engine.projectWorldPoint(wp.wx, wp.wy, wp.wz, w, h, pA)
            if (pA[3] > 8.0f && pA[3] < 7800.0f) {
                val gateCol = when {
                    wp.isStrikeTarget -> 0xFFE11D48.toInt()
                    isCurrent -> 0xFF34D399.toInt()
                    else -> 0x8838BDF8.toInt()
                }
                // Project 8-vertex 3D ring facing the aircraft!
                linePaint.style = Paint.Style.STROKE
                linePaint.color = gateCol
                linePaint.strokeWidth = (if (isCurrent) 2.2f else 1.15f) * d
                hudPath.reset()
                var ringValid = true
                val nSides = 8
                for (s in 0..nSides) {
                    val ang = (s % nSides) * (GrovePiTessellationMath.TWO_PI_F / nSides.toFloat()) + engine.simTimeSec * 0.35f
                    val gx = wp.wx + engine.camRightX * cos(ang) * wp.gateRadiusM * 0.65f
                    val gy = wp.wy + sin(ang) * wp.gateRadiusM * 0.65f
                    val gz = wp.wz + engine.camRightZ * cos(ang) * wp.gateRadiusM * 0.65f
                    engine.projectWorldPoint(gx, gy, gz, w, h, pB)
                    if (pB[3] <= 0f) {
                        ringValid = false
                        break
                    }
                    if (s == 0) hudPath.moveTo(pB[0], pB[1]) else hudPath.lineTo(pB[0], pB[1])
                }
                if (ringValid) {
                    canvas.drawPath(hudPath, linePaint)
                }
                // Ground-to-gate beacon line for strike/current waypoint
                if (isCurrent) {
                    val groundY = engine.terrainElevationAt(wp.wx, wp.wz)
                    engine.projectWorldPoint(wp.wx, groundY, wp.wz, w, h, pC)
                    if (pC[3] > 0f) {
                        linePaint.color = (gateCol and 0x00FFFFFF) or 0x55000000
                        linePaint.strokeWidth = 1.1f * d
                        canvas.drawLine(pA[0], pA[1], pC[0], pC[1], linePaint)
                    }
                    if (!engine.cleanViewMode && pA[0] in -40f..(w + 40f) && pA[1] in -40f..(h + 40f)) {
                        val distKm = sqrt(
                            (wp.wx - engine.posX) * (wp.wx - engine.posX) +
                                (wp.wy - engine.posY) * (wp.wy - engine.posY) +
                                (wp.wz - engine.posZ) * (wp.wz - engine.posZ)
                        ) * 0.001f
                        smallPaint.color = if (wp.isStrikeTarget) 0xFFFDA4AF.toInt() else 0xFF6EE7B7.toInt()
                        canvas.drawText(
                            String.format(Locale.US, "◆ %s (%.1f km)", wp.name, distKm),
                            pA[0] - 38f * d,
                            pA[1] - 10f * d,
                            smallPaint,
                        )
                    }
                }
            }
        }

        // 2) Heat-Seeking Missiles + Soft Volumetric Beer-Lambert Contrail Vapor Wisps
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        fillPaint.shader = null
        for (m in missiles) {
            if (!m.active) continue
            for (k in 0 until m.trailCount) {
                engine.projectWorldPoint(m.trailX[k], m.trailY[k], m.trailZ[k], w, h, pA)
                if (pA[3] > 0f) {
                    val fade = exp(-k * 0.40f).coerceIn(0.04f, 1f)
                    val wispR = ((3.5f + k * 2.2f) * d * (240f / pA[3].coerceAtLeast(18f))).coerceIn(3f * d, 26f * d)
                    val aCore = (fade * 74f).toInt().coerceIn(4, 76)
                    fillPaint.shader = RadialGradient(
                        pA[0], pA[1], wispR,
                        intArrayOf(Color.argb(aCore, 224, 240, 255), Color.argb((aCore * 0.45f).toInt(), 186, 212, 238), 0x00B8D4EE),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(pA[0], pA[1], wispR, fillPaint)
                    fillPaint.shader = null
                }
            }
            engine.projectWorldPoint(m.posX, m.posY, m.posZ, w, h, pA)
            if (pA[3] > 0f) {
                fillPaint.color = if (m.firedByPlayer) 0x8838BDF8.toInt() else 0x99EF4444.toInt()
                canvas.drawCircle(pA[0], pA[1], 6.0f * d, fillPaint)
                fillPaint.color = 0xFFFFF59D.toInt()
                canvas.drawCircle(pA[0], pA[1], 2.6f * d, fillPaint)
            }
        }

        // 3) 25mm Rotary Cannon Glowing Tracer Bolts
        linePaint.color = 0xFFFFD54F.toInt()
        linePaint.strokeWidth = 2.0f * d
        for (tr in tracers) {
            if (!tr.active) continue
            engine.projectWorldPoint(tr.posX, tr.posY, tr.posZ, w, h, pA)
            engine.projectWorldPoint(
                tr.posX - tr.velX * 0.032f,
                tr.posY - tr.velY * 0.032f,
                tr.posZ - tr.velZ * 0.032f,
                w, h, pB,
            )
            if (pA[3] > 0f && pB[3] > 0f) {
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT

        // 4) High-Intensity IR Decoy Flares
        for (fl in flares) {
            if (!fl.active) continue
            engine.projectWorldPoint(fl.posX, fl.posY, fl.posZ, w, h, pA)
            if (pA[3] > 0f) {
                val fade = (1.0f - fl.ageSec / 3.2f).coerceIn(0f, 1f)
                fillPaint.color = Color.argb((fade * 145f).toInt(), 255, 167, 38)
                canvas.drawCircle(pA[0], pA[1], 8.0f * d * fade, fillPaint)
                fillPaint.color = Color.argb((fade * 245f).toInt(), 255, 250, 220)
                canvas.drawCircle(pA[0], pA[1], 3.2f * d, fillPaint)
            }
        }

        // 5) CGI Volumetric Thermal Haze + Shockwave Ring + Ballistic Spark/Ember Streaks
        for (ex in explosions) {
            if (!ex.active) continue
            engine.projectWorldPoint(ex.posX, ex.posY, ex.posZ, w, h, pA)
            if (pA[3] > 0f) {
                val t = (ex.ageSec / 1.55f).coerceIn(0f, 1f)
                val radWorld = ex.maxRadiusM * (0.28f + 0.86f * sqrt(t))
                val radPx = (radWorld * pA[2]).coerceIn(8f * d, 110f * d)
                val fogAlpha = ((1f - t) * (1f - t) * 145f).toInt().coerceIn(4, 150)
                fillPaint.shader = RadialGradient(
                    pA[0], pA[1], radPx * 1.35f,
                    intArrayOf(
                        Color.argb(fogAlpha, 255, 212, 110),
                        Color.argb((fogAlpha * 0.72f).toInt(), 230, 96, 36),
                        Color.argb((fogAlpha * 0.35f).toInt(), 75, 62, 56),
                        0x00242424,
                    ),
                    floatArrayOf(0f, 0.38f, 0.72f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(pA[0], pA[1], radPx * 1.35f, fillPaint)
                fillPaint.shader = null
                if (ex.ageSec < 0.35f) {
                    val shockA = ((1f - ex.ageSec / 0.35f) * 195f).toInt().coerceIn(0, 200)
                    linePaint.style = Paint.Style.STROKE
                    linePaint.color = Color.argb(shockA, 254, 240, 178)
                    linePaint.strokeWidth = 1.6f * d
                    canvas.drawCircle(pA[0], pA[1], radPx * 1.38f, linePaint)
                }
                val emberAlpha = ((1f - t) * 230f).toInt().coerceIn(10, 235)
                linePaint.style = Paint.Style.STROKE
                linePaint.color = Color.argb(emberAlpha, 255, 224, 128)
                linePaint.strokeWidth = 1.4f * d
                for (spIdx in 0 until 12) {
                    val ang = spIdx * 0.5236f + ex.ageSec * 0.4f
                    val spR = radPx * (0.45f + (spIdx % 3) * 0.32f)
                    val sx0 = pA[0] + cos(ang) * spR
                    val sy0 = pA[1] + sin(ang) * spR
                    canvas.drawLine(sx0, sy0, sx0 - cos(ang) * (5f * d), sy0 - sin(ang) * (5f * d), linePaint)
                }
            }
        }
    }

    // ============================================================================================
    // 3-AXIS 3D GYROSCOPIC COMPASS GIMBAL (`compass gymble`) & DOGFIGHT TARGET-LOCK HUD RETICLE
    // ============================================================================================

    /**
     * Renders an authentic 3-Axis 3D Gyroscopic **Compass Gimbal** (`compass gymble`):
     *   - Outer fixed bezel with lubber index, digital magnetic heading (`HDG 000°`),
     *     Waypoint bearing bug (`▲` emerald), and Designated Bandit threat bearing bug (`◆` crimson)!
     *   - 3D perspective-projected **Azimuth Compass Rose Ring** (`N`, `E`, `S`, `W` + 30° ticks + glowing North needle)
     *     tilted dynamically in 3D by aircraft pitch & bank!
     *   - Intersecting orthogonal 3D **Roll Gimbal** & **Pitch Gimbal** great-circle rings + central attitude vector!
     */
    fun draw3DCompassGimbalHud(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
        cx: Float,
        cy: Float,
        radiusPx: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
        smallPaint: Paint,
    ) {
        // Dark translucent gyroscopic instrument housing
        fillPaint.shader = null
        fillPaint.color = 0xCE041118.toInt()
        canvas.drawCircle(cx, cy, radiusPx + 4f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = SenviaUiChrome.BORDER_TEAL
        linePaint.strokeWidth = 1.35f * d
        canvas.drawCircle(cx, cy, radiusPx + 4f * d, linePaint)

        val hdgRad = engine.headingCompassDeg * (PI.toFloat() / 180.0f)
        val pitchRad = (engine.pitchDeg * (PI.toFloat() / 180.0f)).coerceIn(-1.2f, 1.2f)
        val rollRad = (engine.bankRollDeg * (PI.toFloat() / 180.0f))
        val cr = cos(-rollRad); val sr = sin(-rollRad)
        val cp = cos(pitchRad); val sp = sin(pitchRad)

        // Helper projecting a 3D unit sphere point `(gx, gy, gz)` in local gimbal cage (+X right, +Y up, +Z out of glass)
        fun projectGimbal3D(lx: Float, ly: Float, lz: Float, outXYZ: FloatArray) {
            // Apply Pitch about X, then Roll about Z so all 3 gimbal rings articulate in 3D!
            val py1 = ly * cp - lz * sp
            val pz1 = ly * sp + lz * cp
            val rx2 = lx * cr - py1 * sr
            val ry2 = lx * sr + py1 * cr
            val persp = 1.0f / (1.85f - pz1 * 0.45f)
            outXYZ[0] = cx + rx2 * radiusPx * 1.48f * persp
            outXYZ[1] = cy - ry2 * radiusPx * 1.48f * persp
            outXYZ[2] = pz1
        }

        // 1) Ring A: 3D Pitch Meridian Gimbal Ring (longitude circle in YZ plane)
        linePaint.color = 0x6638BDF8
        linePaint.strokeWidth = 1.0f * d
        gimbalPath.reset()
        for (s in 0..24) {
            val a = s * (GrovePiTessellationMath.TWO_PI_F / 24.0f)
            projectGimbal3D(0f, sin(a) * 0.84f, cos(a) * 0.84f, pA)
            if (s == 0) gimbalPath.moveTo(pA[0], pA[1]) else gimbalPath.lineTo(pA[0], pA[1])
        }
        canvas.drawPath(gimbalPath, linePaint)

        // 2) Ring B: 3D Roll Transverse Gimbal Ring (circle in XY plane)
        linePaint.color = 0x8834D399.toInt()
        linePaint.strokeWidth = 1.05f * d
        gimbalPath.reset()
        for (s in 0..24) {
            val a = s * (GrovePiTessellationMath.TWO_PI_F / 24.0f)
            projectGimbal3D(cos(a) * 0.90f, sin(a) * 0.90f, 0f, pA)
            if (s == 0) gimbalPath.moveTo(pA[0], pA[1]) else gimbalPath.lineTo(pA[0], pA[1])
        }
        canvas.drawPath(gimbalPath, linePaint)

        // 3) Ring C: Primary 3D Azimuth Compass Rose Ring (tilted horizontal plane rotated by `-hdgRad`, viewed at 52 deg gyro tilt!)
        val tiltView = 0.72f
        val ct = cos(tiltView); val st = sin(tiltView)
        fun projectCompassAzimuth(worldBearRad: Float, rFrac: Float, outXYZ: FloatArray) {
            val rel = worldBearRad - hdgRad
            val hx = sin(rel) * rFrac
            val hz = cos(rel) * rFrac // +hz = forward ahead (top of tilted compass rose)
            val ly = hz * st
            val lz = hz * ct
            projectGimbal3D(hx, ly, lz, outXYZ)
        }

        linePaint.color = SenviaUiChrome.PRIMARY_CYAN
        linePaint.strokeWidth = 1.45f * d
        gimbalPath.reset()
        for (s in 0..36) {
            val az = s * (GrovePiTessellationMath.TWO_PI_F / 36.0f)
            projectCompassAzimuth(az, 0.94f, pA)
            if (s == 0) gimbalPath.moveTo(pA[0], pA[1]) else gimbalPath.lineTo(pA[0], pA[1])
        }
        canvas.drawPath(gimbalPath, linePaint)

        // 30-degree compass ticks + glowing North-South 3D gimbal needle + N / E / S / W cardinal letters!
        for (deg in 0 until 360 step 30) {
            val az = deg * (PI.toFloat() / 180.0f)
            projectCompassAzimuth(az, 0.94f, pA)
            projectCompassAzimuth(az, if (deg % 90 == 0) 0.74f else 0.84f, pB)
            linePaint.color = if (deg == 0) 0xFFEF4444.toInt() else 0xAA99F6E4.toInt()
            linePaint.strokeWidth = (if (deg % 90 == 0) 1.5f else 0.9f) * d
            canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
        }

        // 3D North Pointer Needle inside the Compass Gimbal
        projectCompassAzimuth(0f, 0.70f, pA)
        projectCompassAzimuth(PI.toFloat(), 0.55f, pB)
        linePaint.color = 0xAA64748B.toInt()
        linePaint.strokeWidth = 1.6f * d
        canvas.drawLine(cx, cy, pB[0], pB[1], linePaint)
        linePaint.color = 0xFFEF4444.toInt()
        linePaint.strokeWidth = 2.2f * d
        canvas.drawLine(cx, cy, pA[0], pA[1], linePaint)
        fillPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawCircle(cx, cy, 2.8f * d, fillPaint)

        val cardinals = arrayOf("N" to 0f, "E" to (PI.toFloat() * 0.5f), "S" to PI.toFloat(), "W" to (PI.toFloat() * 1.5f))
        for ((lbl, az) in cardinals) {
            projectCompassAzimuth(az, 0.62f, pA)
            smallPaint.color = if (lbl == "N") 0xFFFCA5A5.toInt() else SenviaUiChrome.TEXT_ICE
            canvas.drawText(lbl, pA[0] - 3.2f * d, pA[1] + 3.0f * d, smallPaint)
        }

        // Active Waypoint Bearing Bug on Outer Gimbal Bezel (`▲` emerald)
        if (activeWaypointIndex in 0 until MAX_WAYPOINTS && waypoints[activeWaypointIndex].active) {
            val wp = waypoints[activeWaypointIndex]
            val wBear = atan2(wp.wx - engine.posX, -(wp.wz - engine.posZ))
            val relW = wBear - hdgRad
            val bx = cx + sin(relW) * (radiusPx + 2.5f * d)
            val by = cy - cos(relW) * (radiusPx + 2.5f * d)
            fillPaint.color = 0xFF34D399.toInt()
            canvas.drawCircle(bx, by, 3.6f * d, fillPaint)
        }

        // Locked Bandit Bearing Bug on Outer Gimbal Bezel (`◆` crimson)
        if (lockedBanditIndex in 0 until MAX_BANDITS && bandits[lockedBanditIndex].active &&
            bandits[lockedBanditIndex].aiState != BanditAiState.SPLASHED_RESPAWN
        ) {
            val b = bandits[lockedBanditIndex]
            val bBear = atan2(b.posX - engine.posX, -(b.posZ - engine.posZ))
            val relB = bBear - hdgRad
            val bx = cx + sin(relB) * (radiusPx + 2.5f * d)
            val by = cy - cos(relB) * (radiusPx + 2.5f * d)
            fillPaint.color = 0xFFEF4444.toInt()
            canvas.drawCircle(bx, by, 3.8f * d, fillPaint)
        }

        // Fixed Top Aircraft Lubber Caret & Digital Heading Tag
        fillPaint.color = SenviaUiChrome.ACCENT_GOLD
        gimbalPath.reset()
        gimbalPath.moveTo(cx, cy - radiusPx + 2f * d)
        gimbalPath.lineTo(cx - 4f * d, cy - radiusPx - 5f * d)
        gimbalPath.lineTo(cx + 4f * d, cy - radiusPx - 5f * d)
        gimbalPath.close()
        canvas.drawPath(gimbalPath, fillPaint)

        smallPaint.color = SenviaUiChrome.ACCENT_GOLD
        canvas.drawText(
            String.format(Locale.US, "GYRO %03d°", engine.headingCompassDeg.roundToInt() % 360),
            cx - 23f * d,
            cy + radiusPx + 13.5f * d,
            smallPaint,
        )
    }

    /**
     * Renders the Tactical Fighter HUD:
     *   - Seeker Gimbal FOV Reticle Circle + Boresight Gun Crosshair
     *   - 3D Target Designation Boxes (`TD Box`) around all active AI Bandits + Off-Screen Threat Direction Chevrons
     *   - Shrinking Amber `IR TONE` -> Double-Diamond Crimson `FOX-2 LOCKED • SHOOT` Box + Lead-Computing Gun Pipper!
     *   - RWR Incoming Missile Alert, Mission Objective Strip & Strategy Status!
     */
    fun drawDogfightReticleTargetLocksAndMissionHud(
        canvas: Canvas,
        engine: SenviaFlightSimulatorEngine,
        w: Float,
        h: Float,
        d: Float,
        fireMissileBtnRect: RectF,
        gunBtnRect: RectF,
        gunAutoBtnRect: RectF,
        flareBtnRect: RectF,
        leftThumbRect: RectF,
        rightThumbRect: RectF,
        fillPaint: Paint,
        linePaint: Paint,
        hudPaint: Paint,
        smallPaint: Paint,
    ) {
        val isEjected = engine.ejectSystem.phase != PilotFlightPhase.IN_COCKPIT_JET

        if (!isEjected) {
            // Project C^1 interpolated aircraft forward boresight onto screen for jitter-free Gun Cross & Seeker Gimbal Circle!
            engine.projectWorldPoint(
                engine.renderPosX + engine.renderFwdX * 400.0f,
                engine.renderPosY + engine.renderFwdY * 400.0f,
                engine.renderPosZ + engine.renderFwdZ * 400.0f,
                w, h, pA,
            )
            val retX = if (pA[3] > 0f) pA[0].coerceIn(w * 0.2f, w * 0.8f) else w * 0.5f
            val retY = if (pA[3] > 0f) pA[1].coerceIn(h * 0.18f, h * 0.76f) else h * 0.46f

            val seekerRadPx = (min(w, h) * (playerAirframe.seekerConeHalfDeg / 78.0f)).coerceIn(36f * d, 96f * d)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = when (seekerState) {
                SeekerLockState.LOCKED_FOX2 -> 0xCCEF4444.toInt()
                SeekerLockState.ACQUIRING_TONE -> 0xCCF59E0B.toInt()
                SeekerLockState.NO_TARGET -> 0x5538F8FF
            }
            linePaint.strokeWidth = 1.15f * d
            canvas.drawCircle(retX, retY, seekerRadPx, linePaint)

            // Crisp tactical gun crosshair at aircraft boresight
            val ch = 8.5f * d
            linePaint.color = 0xDD4ADE80.toInt()
            linePaint.strokeWidth = 1.35f * d
            canvas.drawLine(retX - ch, retY, retX - 3f * d, retY, linePaint)
            canvas.drawLine(retX + 3f * d, retY, retX + ch, retY, linePaint)
            canvas.drawLine(retX, retY - ch, retX, retY - 3f * d, linePaint)
            canvas.drawLine(retX, retY + 3f * d, retX, retY + ch, linePaint)

            // Target Designation Boxes (`TD Box`), Lead-Computing Gun Pipper & Off-Screen Edge Arrows!
            for (i in 0 until MAX_BANDITS) {
                val b = bandits[i]
                if (!b.active || b.aiState == BanditAiState.SPLASHED_RESPAWN) continue
                val isDesignated = (i == lockedBanditIndex)
                engine.projectWorldPoint(b.posX, b.posY, b.posZ, w, h, pB)
                val distM = sqrt(
                    (b.posX - engine.posX) * (b.posX - engine.posX) +
                        (b.posY - engine.posY) * (b.posY - engine.posY) +
                        (b.posZ - engine.posZ) * (b.posZ - engine.posZ)
                )

                val onScreen = pB[3] > 0f && pB[0] in 16f..(w - 16f) && pB[1] in 16f..(h - 16f)
                if (onScreen) {
                    val tx = pB[0]; val ty = pB[1]
                    val boxHalf = (if (isDesignated) 15f else 10.5f) * d
                    linePaint.color = when {
                        isDesignated && seekerState == SeekerLockState.LOCKED_FOX2 -> 0xFFEF4444.toInt()
                        isDesignated -> 0xFFF59E0B.toInt()
                        else -> 0xAA38BDF8.toInt()
                    }
                    linePaint.strokeWidth = (if (isDesignated) 1.85f else 1.1f) * d
                    canvas.drawRect(tx - boxHalf, ty - boxHalf, tx + boxHalf, ty + boxHalf, linePaint)

                    // Bandit hull bar above TD box
                    fillPaint.color = 0x880F172A.toInt()
                    canvas.drawRect(tx - boxHalf, ty - boxHalf - 5f * d, tx + boxHalf, ty - boxHalf - 2f * d, fillPaint)
                    fillPaint.color = if (b.hullIntegrity01 > 0.45f) 0xFFEF4444.toInt() else 0xFFFACC15.toInt()
                    canvas.drawRect(tx - boxHalf, ty - boxHalf - 5f * d, tx - boxHalf + (2f * boxHalf * b.hullIntegrity01), ty - boxHalf - 2f * d, fillPaint)

                    if (!engine.cleanViewMode) {
                        smallPaint.color = linePaint.color
                        canvas.drawText(
                            String.format(Locale.US, "%s %.1fkm", b.callsign, distM * 0.001f),
                            tx - boxHalf - 4f * d,
                            ty + boxHalf + 10.5f * d,
                            smallPaint,
                        )
                    }

                    if (isDesignated) {
                        val shrinkR = boxHalf * (2.25f - 1.18f * seekerLockProgress01)
                        hudPath.reset()
                        hudPath.moveTo(tx, ty - shrinkR)
                        hudPath.lineTo(tx + shrinkR, ty)
                        hudPath.lineTo(tx, ty + shrinkR)
                        hudPath.lineTo(tx - shrinkR, ty)
                        hudPath.close()
                        linePaint.color = if (seekerState == SeekerLockState.LOCKED_FOX2) 0xFFEF4444.toInt() else 0xFFFACC15.toInt()
                        linePaint.strokeWidth = 2.0f * d
                        canvas.drawPath(hudPath, linePaint)

                        if (!engine.cleanViewMode) {
                            if (seekerState == SeekerLockState.LOCKED_FOX2) {
                                hudPaint.color = 0xFFEF4444.toInt()
                                canvas.drawText("◆ LOCKED • SHOOT FOX-2", tx - 52f * d, ty - shrinkR - 7f * d, hudPaint)
                            } else if (seekerState == SeekerLockState.ACQUIRING_TONE) {
                                smallPaint.color = 0xFFFACC15.toInt()
                                canvas.drawText("IR TONE ${(seekerLockProgress01 * 100f).roundToInt()}%", tx - 28f * d, ty - shrinkR - 6f * d, smallPaint)
                            }
                        }

                        if (distM < 1650f) {
                            val tof = (distM / CANNON_MUZZLE_VEL_MPS).coerceIn(0.05f, 2.2f)
                            engine.projectWorldPoint(
                                b.posX + b.velX * tof,
                                b.posY + b.velY * tof,
                                b.posZ + b.velZ * tof,
                                w, h, pC,
                            )
                            if (pC[3] > 0f) {
                                linePaint.color = 0xDD4ADE80.toInt()
                                linePaint.strokeWidth = 1.2f * d
                                canvas.drawLine(tx, ty, pC[0], pC[1], linePaint)
                                canvas.drawCircle(pC[0], pC[1], 6.5f * d, linePaint)
                                fillPaint.color = 0xFF4ADE80.toInt()
                                canvas.drawCircle(pC[0], pC[1], 1.8f * d, fillPaint)
                            }
                        }
                    }
                } else if (isDesignated) {
                    val rx = (b.posX - engine.camEyeX)
                    val ry = (b.posY - engine.camEyeY)
                    val rz = (b.posZ - engine.camEyeZ)
                    val xCam = rx * engine.camRightX + ry * engine.camRightY + rz * engine.camRightZ
                    val yCam = rx * engine.camUpX + ry * engine.camUpY + rz * engine.camUpZ
                    val ang = atan2(-yCam, xCam)
                    val ca = cos(ang); val sa = sin(ang)
                    val ex = (w * 0.5f + ca * (w * 0.45f)).coerceIn(18f * d, w - 18f * d)
                    val ey = (h * 0.46f + sa * (h * 0.38f)).coerceIn(32f * d, h - 135f * d)
                    val sz = 6.5f * d
                    linePaint.style = Paint.Style.STROKE
                    linePaint.strokeWidth = 1.6f * d
                    linePaint.color = 0xDDF59E0B.toInt()
                    canvas.drawLine(ex, ey, ex - ca * sz - sa * sz * 0.65f, ey - sa * sz + ca * sz * 0.65f, linePaint)
                    canvas.drawLine(ex, ey, ex - ca * sz + sa * sz * 0.65f, ey - sa * sz - ca * sz * 0.65f, linePaint)
                }
            }

            // RWR Missile Launch / Threat Lock Warning Alert (placed cleanly below HUD & map clearance)
            if (incomingEnemyMissileActive || rwrEnemyLockingActive) {
                val blink = ((engine.simTimeSec * 7.5f).toInt() % 2) == 0
                if (blink || incomingEnemyMissileActive) {
                    hudRect.set(w * 0.5f - 122f * d, 110f * d, w * 0.5f + 122f * d, 130f * d)
                    fillPaint.color = if (incomingEnemyMissileActive) 0xDD7F1D1D.toInt() else 0xCC78350F.toInt()
                    canvas.drawRoundRect(hudRect, 7f * d, 7f * d, fillPaint)
                    linePaint.color = if (incomingEnemyMissileActive) 0xFFEF4444.toInt() else 0xFFF59E0B.toInt()
                    linePaint.strokeWidth = 1.4f * d
                    canvas.drawRoundRect(hudRect, 7f * d, 7f * d, linePaint)
                    smallPaint.color = 0xFFFFFFFF.toInt()
                    val rwrMsg = if (incomingEnemyMissileActive) {
                        String.format(Locale.US, "⚠ INCOMING HEAT-SEEKER (%.0fm) — POP FLARE!", incomingMissileDistM)
                    } else {
                        "⚠ RWR: BANDIT ACQUIRING IR LOCK"
                    }
                    canvas.drawText(rwrMsg, hudRect.left + 8f * d, hudRect.centerY() + 3.2f * d, smallPaint)
                }
            }

            // Mission Objective, Airframe, Stealth Envelope & Strategy Strip (stays visible in Clean View, non-overlapping!)
            val wpLabel = if (activeWaypointIndex in 0 until MAX_WAYPOINTS && waypoints[activeWaypointIndex].active) {
                val wp = waypoints[activeWaypointIndex]
                val dKm = sqrt(
                    (wp.wx - engine.posX) * (wp.wx - engine.posX) +
                        (wp.wz - engine.posZ) * (wp.wz - engine.posZ)
                ) * 0.001f
                String.format(Locale.US, "%s %.1fkm (%d/%d)", wp.name, dKm, waypointsCapturedCount, activeOperation.waypointCount)
            } else if (missionAccomplished) {
                "★ MISSION COMPLETE"
            } else {
                "CAP FREE"
            }

            hudRect.set(8f * d, 70f * d, min(w - 134f * d, 326f * d), 104f * d)
            fillPaint.color = 0xBC05131A.toInt()
            canvas.drawRoundRect(hudRect, 8f * d, 8f * d, fillPaint)
            linePaint.color = if (missionAccomplished) SenviaUiChrome.ACCENT_GOLD else 0x8814B8A6.toInt()
            linePaint.strokeWidth = 1.0f * d
            canvas.drawRoundRect(hudRect, 8f * d, 8f * d, linePaint)

            canvas.save()
            canvas.clipRect(hudRect.left + 3f * d, hudRect.top + 2f * d, hudRect.right - 4f * d, hudRect.bottom - 2f * d)
            smallPaint.color = SenviaUiChrome.ACCENT_GOLD
            canvas.drawText(
                String.format(
                    Locale.US,
                    "%s • %s • Det %.1fkm • Kills %d",
                    playerAirframe.shortCode,
                    activeStrategy.shortLabel,
                    effectiveDetectionRadiusM * 0.001f,
                    banditsSplashedCount,
                ),
                hudRect.left + 7f * d,
                hudRect.top + 13.5f * d,
                smallPaint,
            )
            smallPaint.color = 0xFF6EE7B7.toInt()
            canvas.drawText(
                String.format(Locale.US, "OBJ: %s • Hull %d%%", wpLabel, (playerHull01 * 100f).roundToInt()),
                hudRect.left + 7f * d,
                hudRect.top + 27.5f * d,
                smallPaint,
            )
            canvas.restore()

            // Center Tactical Announcement Banner (Fox-2, Splash One, Mission Accomplished!)
            if (combatBannerTimerSec > 0f && combatBannerText.isNotEmpty()) {
                smallPaint.color = SenviaUiChrome.ACCENT_GOLD
                val textW = smallPaint.measureText(combatBannerText)
                val boxW = min(w - 20f * d, textW + 20f * d)
                hudRect.set(w * 0.5f - boxW * 0.5f, 92f * d, w * 0.5f + boxW * 0.5f, 112f * d)
                fillPaint.color = 0xD4061822.toInt()
                canvas.drawRoundRect(hudRect, 7f * d, 7f * d, fillPaint)
                linePaint.color = SenviaUiChrome.ACCENT_GOLD
                canvas.drawRoundRect(hudRect, 7f * d, 7f * d, linePaint)
                canvas.save()
                canvas.clipRect(hudRect)
                val tx = max(hudRect.left + 8f * d, hudRect.centerX() - textW * 0.5f)
                canvas.drawText(combatBannerText, tx, hudRect.centerY() + 3.2f * d, smallPaint)
                canvas.restore()
            }
        }

        // Always-Visible Large Circular Weapon Buttons (cleanly above Left & Right Yoke Horns, 2.3x larger touch targets!)
        gunAutoBtnRect.setEmpty()
        gunAutoFireLatched = false
        if (!isEjected) {
            val trigR = (34f * d).coerceAtMost(min(w, h) * 0.095f)
            val prevTextSize = smallPaint.textSize
            smallPaint.textSize = (prevTextSize * 1.18f).coerceAtLeast(11.5f * d)

            val isLocked = seekerState == SeekerLockState.LOCKED_FOX2
            val fxCx = (rightThumbRect.right - trigR - 6f * d).coerceAtMost(w - trigR - 8f * d)
            val fxCy = (rightThumbRect.top - trigR - 14f * d).coerceAtLeast(118f * d)
            fireMissileBtnRect.set(fxCx - trigR, fxCy - trigR, fxCx + trigR, fxCy + trigR)
            fillPaint.color = if (isLocked) 0xEE7F1D1D.toInt() else 0xD60B222C.toInt()
            canvas.drawCircle(fxCx, fxCy, trigR, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = if (isLocked) 0xFFEF4444.toInt() else SenviaUiChrome.ACCENT_GOLD
            linePaint.strokeWidth = (if (isLocked) 2.6f else 1.85f) * d
            canvas.drawCircle(fxCx, fxCy, trigR, linePaint)
            smallPaint.color = if (isLocked) 0xFFFEE2E2.toInt() else SenviaUiChrome.ACCENT_GOLD
            val fxL1 = "🚀"
            val fxL2 = "FOX2:$missilesRemaining"
            canvas.drawText(fxL1, fxCx - smallPaint.measureText(fxL1) * 0.5f, fxCy - 3.0f * d, smallPaint)
            canvas.drawText(fxL2, fxCx - smallPaint.measureText(fxL2) * 0.5f, fxCy + 12.0f * d, smallPaint)

            val gCx = (leftThumbRect.left + trigR + 6f * d).coerceAtLeast(trigR + 8f * d)
            val gCy = (leftThumbRect.top - trigR - 14f * d).coerceAtLeast(118f * d)
            gunBtnRect.set(gCx - trigR, gCy - trigR, gCx + trigR, gCy + trigR)
            fillPaint.color = if (gunTriggerHeld) 0xEE14532D.toInt() else 0xD60B222C.toInt()
            canvas.drawCircle(gCx, gCy, trigR, fillPaint)
            linePaint.color = if (gunTriggerHeld) 0xFF4ADE80.toInt() else SenviaUiChrome.PRIMARY_CYAN
            linePaint.strokeWidth = 1.9f * d
            canvas.drawCircle(gCx, gCy, trigR, linePaint)
            smallPaint.color = SenviaUiChrome.TEXT_ICE
            val gL1 = "⌖"
            val gL2 = "GUN"
            canvas.drawText(gL1, gCx - smallPaint.measureText(gL1) * 0.5f, gCy - 3.0f * d, smallPaint)
            canvas.drawText(gL2, gCx - smallPaint.measureText(gL2) * 0.5f, gCy + 12.0f * d, smallPaint)

            val flCx = gunBtnRect.right + trigR + 12f * d
            val flCy = gCy
            flareBtnRect.set(flCx - trigR, flCy - trigR, flCx + trigR, flCy + trigR)
            fillPaint.color = if (incomingEnemyMissileActive) 0xEE78350F.toInt() else 0xD60B222C.toInt()
            canvas.drawCircle(flCx, flCy, trigR, fillPaint)
            linePaint.color = if (incomingEnemyMissileActive) 0xFFFACC15.toInt() else SenviaUiChrome.BORDER_TEAL
            linePaint.strokeWidth = (if (incomingEnemyMissileActive) 2.5f else 1.85f) * d
            canvas.drawCircle(flCx, flCy, trigR, linePaint)
            smallPaint.color = 0xFFFDE047.toInt()
            val flL1 = "✦"
            val flL2 = "FLR:$flaresRemaining"
            canvas.drawText(flL1, flCx - smallPaint.measureText(flL1) * 0.5f, flCy - 3.0f * d, smallPaint)
            canvas.drawText(flL2, flCx - smallPaint.measureText(flL2) * 0.5f, flCy + 12.0f * d, smallPaint)
            smallPaint.textSize = prevTextSize
        } else {
            fireMissileBtnRect.setEmpty()
            gunBtnRect.setEmpty()
            flareBtnRect.setEmpty()
        }
    }
}
