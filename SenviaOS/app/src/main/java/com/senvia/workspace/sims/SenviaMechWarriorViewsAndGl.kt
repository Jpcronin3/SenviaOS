package com.senvia.workspace.sims

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaHardwareProfileManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.grove.SimProceduralSoundEngine
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt


// Extracted from SenviaMechWarriorCombatSim.kt to stay under 100 declarations per file.

enum class MechChassisClass(
    val id: String,
    val title: String,
    val shortLabel: String,
    val tonnage: Int,
    val heightM: Float,
    val modelScale: Float,
    val maxSpeedMps: Float,
    val turnRateRad: Float,
    val torsoTwistLimRad: Float,
    val baseArmorHp: Float,
    val baseHeatCap: Float,
    val jumpJetThrust: Float,
    val energyRegenPerSec: Float,
    val baseBallisticAmmo: Int,
    val baseMissileAmmo: Int,
    val collisionRadiusM: Float,
    val roleTitle: String,
    val loreSummary: String,
    val hullPrimaryArgb: Int,
    val hullAccentArgb: Int,
    /** Salvaged Tonnage (T) harvested from battlefield wreckage required to reconstruct this heavier Mech chassis. */
    val unlockSalvageTons: Int,
) {
    LIGHT_SCOUT(
        id = "LIGHT_35T",
        title = "Light Recon // 35T Lynx-MK4",
        shortLabel = "35T Light",
        tonnage = 35,
        heightM = 8.6f,
        modelScale = 0.78f,
        maxSpeedMps = 34.0f,
        turnRateRad = 1.95f,
        torsoTwistLimRad = 2.05f,
        baseArmorHp = 280f,
        baseHeatCap = 100f,
        jumpJetThrust = 21.0f,
        energyRegenPerSec = 0.24f,
        baseBallisticAmmo = 24,
        baseMissileAmmo = 12,
        collisionRadiusM = 3.2f,
        roleTitle = "Fast Interceptor & Deep Recon",
        loreSummary = "Starter Vanguard frame built by Senvia Orbital Works for forward flanking, convoy hunting, and high-agility sensor sweeps.",
        hullPrimaryArgb = 0xFF334155.toInt(),
        hullAccentArgb = 0xFF38BDF8.toInt(),
        unlockSalvageTons = 0,
    ),
    MEDIUM_STRIKER(
        id = "MEDIUM_55T",
        title = "Medium Striker // 55T Valkyrie-V7",
        shortLabel = "55T Med",
        tonnage = 55,
        heightM = 11.4f,
        modelScale = 1.00f,
        maxSpeedMps = 25.0f,
        turnRateRad = 1.48f,
        torsoTwistLimRad = 1.75f,
        baseArmorHp = 440f,
        baseHeatCap = 128f,
        jumpJetThrust = 17.5f,
        energyRegenPerSec = 0.20f,
        baseBallisticAmmo = 34,
        baseMissileAmmo = 18,
        collisionRadiusM = 4.0f,
        roleTitle = "Balanced Skirmisher & Linebreaker",
        loreSummary = "Salvage-forged cavalry frame combining twin PPC capacitors, rotary autocannon bays, and shoulder racks.",
        hullPrimaryArgb = 0xFF3F4E46.toInt(),
        hullAccentArgb = 0xFF2DD4BF.toInt(),
        unlockSalvageTons = 20,
    ),
    HEAVY_SIEGE(
        id = "HEAVY_75T",
        title = "Heavy Siege // 75T TimberWolf-T9",
        shortLabel = "75T Heavy",
        tonnage = 75,
        heightM = 13.8f,
        modelScale = 1.24f,
        maxSpeedMps = 19.2f,
        turnRateRad = 1.12f,
        torsoTwistLimRad = 1.50f,
        baseArmorHp = 660f,
        baseHeatCap = 155f,
        jumpJetThrust = 14.0f,
        energyRegenPerSec = 0.17f,
        baseBallisticAmmo = 44,
        baseMissileAmmo = 26,
        collisionRadiusM = 4.8f,
        roleTitle = "Frontline Fire-Support Brawler",
        loreSummary = "Heavy Omni-chassis reconstructed from battlefield salvage for protracted canyon duels and fortress wall suppression.",
        hullPrimaryArgb = 0xFF475569.toInt(),
        hullAccentArgb = 0xFFF59E0B.toInt(),
        unlockSalvageTons = 45,
    ),
    ASSAULT_TITAN(
        id = "ASSAULT_100T",
        title = "Assault Titan // 100T Atlas-Kodiak",
        shortLabel = "100T Assault",
        tonnage = 100,
        heightM = 16.5f,
        modelScale = 1.52f,
        maxSpeedMps = 14.5f,
        turnRateRad = 0.86f,
        torsoTwistLimRad = 1.28f,
        baseArmorHp = 960f,
        baseHeatCap = 190f,
        jumpJetThrust = 11.5f,
        energyRegenPerSec = 0.15f,
        baseBallisticAmmo = 56,
        baseMissileAmmo = 34,
        collisionRadiusM = 5.7f,
        roleTitle = "Command Juggernaut & Siege Breaker",
        loreSummary = "Apex walking fortress assembled from elite salvage cores to anchor bastion defenses and breach Iron Pact citadels.",
        hullPrimaryArgb = 0xFF3B2F37.toInt(),
        hullAccentArgb = 0xFFEF4444.toInt(),
        unlockSalvageTons = 80,
    );

    val unlockSalvageCost: Int get() = unlockSalvageTons

    fun next(): MechChassisClass {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

enum class MechCombatLocale(
    val id: String,
    val title: String,
    val shortLabel: String,
    val skyZenithArgb: Int,
    val skyHorizonArgb: Int,
    val groundPrimaryArgb: Int,
    val groundSecondaryArgb: Int,
    val fogArgb: Int,
    val sunElevDeg: Float,
) {
    CYBER_CITY(
        id = "CITY",
        title = "Neo-Arcology Cyber City",
        shortLabel = "🏙 City",
        skyZenithArgb = 0xFF060B1E.toInt(),
        skyHorizonArgb = 0xFF1E2B4F.toInt(),
        groundPrimaryArgb = 0xFF1E293B.toInt(),
        groundSecondaryArgb = 0xFF0F172A.toInt(),
        fogArgb = 0xFF1A2847.toInt(),
        sunElevDeg = 22f,
    ),
    MOUNTAIN_DESERT_VALLEY(
        id = "MOUNTAIN_DESERT",
        title = "Mountain / Desert Canyon Valley",
        shortLabel = "🏜 Canyon/Desert",
        skyZenithArgb = 0xFF1C4878.toInt(),
        skyHorizonArgb = 0xFFE6A76C.toInt(),
        groundPrimaryArgb = 0xFFB87846.toInt(),
        groundSecondaryArgb = 0xFF8C4E2E.toInt(),
        fogArgb = 0xFFD99E6A.toInt(),
        sunElevDeg = 34f,
    ),
    TROPICAL_JUNGLE(
        id = "JUNGLE",
        title = "Dense Canopy River Forest",
        shortLabel = "🌲 Forest",
        skyZenithArgb = 0xFF0C3840.toInt(),
        skyHorizonArgb = 0xFF6BA68A.toInt(),
        groundPrimaryArgb = 0xFF285936.toInt(),
        groundSecondaryArgb = 0xFF1A3D28.toInt(),
        fogArgb = 0xFF4F876D.toInt(),
        sunElevDeg = 42f,
    );

    fun next(): MechCombatLocale {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

enum class MechMissionType(
    val id: String,
    val title: String,
    val shortLabel: String,
    val briefing: String,
    val usesOrbitalAirdrop: Boolean,
    val rewardCredits: Int,
) {
    SKIRMISH(
        id = "SKIRMISH",
        title = "Armored Skirmish // Valley Vanguard",
        shortLabel = "⚔ Skirmish",
        briefing = "OP IRON CANOPY Ch.1 — FIRST CONTACT: Iron Pact raiders crossed the northern ridge before dawn to map our salvage yards. Deploy from Allied Resupply Base Alpha, shatter their forward scout lance, and harvest battlefield salvage to refit heavier hulls.",
        usesOrbitalAirdrop = false,
        rewardCredits = 1100,
    ),
    CONVOY_AMBUSH(
        id = "CONVOY_AMBUSH",
        title = "Ambushing Convoys // Supply Intercept",
        shortLabel = "🚛 Ambushing Convoys",
        briefing = "OP IRON CANOPY Ch.2 — IRON LINE INTERCEPT: Three armored Pact Hover-Crawlers are hauling siege reactor cores toward the Citadel. Strike deep behind enemy lines using Orbital Supply Pods and deny their garrison heavy munitions.",
        usesOrbitalAirdrop = true,
        rewardCredits = 1350,
    ),
    FORT_INFILTRATION(
        id = "FORT_INFILTRATION",
        title = "Fortress Siege // Breach Obsidian Citadel",
        shortLabel = "🏰 Fortress Siege",
        briefing = "OP IRON CANOPY Ch.3 — SIEGE OF OBSIDIAN CITADEL: The Iron Pact's fortified hill bastion guards the sector uplink behind 11m ferro-concrete curtain walls and 4 watchtowers. Storm the South Blast Gate, defeat the Wardens, and shatter the glowing Citadel Core.",
        usesOrbitalAirdrop = true,
        rewardCredits = 1650,
    ),
    PATROL_SWEEP(
        id = "PATROL_SWEEP",
        title = "Search & Destroy // Hostile Lance",
        shortLabel = "⚔ Lance Sweep",
        briefing = "OP IRON CANOPY Ch.4 — CANYON PURGE: Pact counter-attack lances have fortified the central pass around a mobile field gantry. Eliminate their command elements and recover intact myomer and gyro salvage.",
        usesOrbitalAirdrop = false,
        rewardCredits = 1050,
    ),
    BASE_DEFENSE(
        id = "BASE_DEFENSE",
        title = "Fortress Defense // Hold Aegis Bastion",
        shortLabel = "🛡 Fortress Defense",
        briefing = "OP IRON CANOPY Ch.5 — LAST STAND AT AEGIS BASTION: A full Pact assault lance including a 100T Juggernaut is marching on our walled Aegis Fortress! Hold the curtain ramparts and corner towers, protect the Fusion Core, and use the aft repair bay to stay in the fight.",
        usesOrbitalAirdrop = false,
        rewardCredits = 1500,
    ),
    RECON_UPLINK(
        id = "RECON_UPLINK",
        title = "Tactical Recon // 3 Uplink Beacons",
        shortLabel = "📡 Recon Uplink",
        briefing = "OP IRON CANOPY Ch.6 — GHOST SIGNAL: Satellite relays are jammed across the valley. Sprint between terrain blind-spots to synchronize all 3 encrypted Uplink Beacons while parachuted orbital pods replenish your ballistic and missile racks.",
        usesOrbitalAirdrop = true,
        rewardCredits = 1250,
    ),
    TITAN_ASSAULT(
        id = "TITAN_ASSAULT",
        title = "Boss Assault // 100T Overlord Dreadnought",
        shortLabel = "💀 Titan Boss",
        briefing = "OP IRON CANOPY FINALE — FALL OF THE OVERLORD: With Obsidian Citadel cracked, Commander Vex deploys the 100-ton Overlord Titan from his forward gantry. Bring your heaviest salvage-unlocked chassis and end the Pact siege.",
        usesOrbitalAirdrop = false,
        rewardCredits = 2100,
    ),
    SURVIVAL_GAUNTLET(
        id = "SURVIVAL_GAUNTLET",
        title = "Endless Survival // Wave Gauntlet",
        shortLabel = "🏆 Survival",
        briefing = "ARCADE GAUNTLET: Repel escalating endless enemy waves with 10s intermission drops between swarms. Post your initials to the leaderboard!",
        usesOrbitalAirdrop = true,
        rewardCredits = 300,
    );

    fun next(): MechMissionType {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

data class MechLeaderboardEntry(
    val initials: String,
    val score: Int,
    val wave: Int,
    val kills: Int,
    val chassisShort: String,
)

enum class MechUpgradeModule(
    val index: Int,
    val id: String,
    val title: String,
    val shortLabel: String,
    val baseCostCr: Int,
    val usesSalvageTonnage: Boolean,
    val baseCostTons: Int,
    val tierNames: Array<String>,
) {
    PRIMARY_ENERGY(
        0, "ENERGY", "Energy Core (Laser -> Heavy PPC)", "⚡ Energy", 350, false, 0,
        arrayOf("Twin Med Laser", "Pulse Laser II", "Twin ER Laser", "Heavy PPC", "Twin Heavy ER-PPC"),
    ),
    BALLISTIC_GAUSS(
        1, "BALLISTIC", "Ballistic/Rail (AC -> Gauss Rifle)", "💥 Ballistic", 400, false, 0,
        arrayOf("Rotary AC/5", "Dual AC/10", "Heavy AC/20", "Rail Gauss MkI", "Twin Hyper-Gauss"),
    ),
    MISSILE_PODS(
        2, "MISSILES", "Missile Pods (SRM -> LRM Artemis)", "🚀 Missiles", 380, false, 0,
        arrayOf("SRM-4 Rack", "LRM-8 Salvo", "LRM-12 Guided", "LRM-16 Artemis", "LRM-20 Swarm IV"),
    ),
    CRYO_HEAT_SINKS(
        3, "HEATSINKS", "Thermal Core (Double Cryo Heat Sinks)", "❄ Heat Sinks", 300, true, 8,
        arrayOf("Single Heatsinks", "Double Sinks", "Cryo Shunt MkI", "Cryo Vapor Core", "Zero-G Cryo Matrix"),
    ),
    REACTIVE_ARMOR(
        4, "ARMOR", "Plating (Ferro-Fibrous Reactive Armor)", "🛡 Armor", 320, true, 10,
        arrayOf("Standard Alloy", "Hardened Titanium", "Ferro-Fibrous", "Reactive Ceramite", "Endo-Composite TITAN"),
    ),
    MYOMER_JUMP_JETS(
        5, "MOBILITY", "Actuators (Triple-Myomer + Jump Jets)", "⏫ Myomer/Jets", 300, true, 8,
        arrayOf("Std Servos", "High-Torque", "JumpBooster MkI", "Triple-Myomer", "Vector-Thruster Pro"),
    );
}

enum class MechCameraMode(val label: String) {
    COCKPIT_CANOPY("Cockpit HUD"),
    THIRD_PERSON_CHASE("3rd-Person"),
    TACTICAL_ORBIT("Orbit");

    fun next(): MechCameraMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

class HostileMechUnit {
    var active: Boolean = false
    var chassis: MechChassisClass = MechChassisClass.LIGHT_SCOUT
    var callsign: String = "BANDIT-1"
    var isBoss: Boolean = false
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var yawRad: Float = 0f
    var torsoYawOffset: Float = 0f
    var stridePhase: Float = 0f
    var speedMps: Float = 0f
    var hp: Float = 180f
    var maxHp: Float = 180f
    var fireCooldownSec: Float = 1.5f
    var hitFlashTimer: Float = 0f
    var salvageReward: Int = 250
    var aiHasSight: Boolean = false
    var aiLostSightSec: Float = 0f
    var aiLastKnownX: Float = 0f
    var aiLastKnownZ: Float = 0f
    var aiTrackDisruptSec: Float = 0f
    var aiFlinchYawRad: Float = 0f
    var botAmmoReserve: Int = 90
    var botReloadTimerSec: Float = 0f
    var botWeaponCycle: Int = 0
    var headHp01: Float = 1f
    var leftArmHp01: Float = 1f
    var rightArmHp01: Float = 1f
    var legsHp01: Float = 1f
    var jumpVelY: Float = 0f
    var grounded: Boolean = true
    var strafeDir: Float = 1f
    var nextJumpTimerSec: Float = 5.5f
}

class MechSupplyZone {
    var active: Boolean = false
    var isFriendly: Boolean = true
    var isAirdrop: Boolean = false
    var isSalvageCrate: Boolean = false
    var crateSalvageCredits: Int = 0
    var crateSalvageTons: Int = 0
    var crateAcAmmo: Int = 0
    var crateLrmAmmo: Int = 0
    var crateWeaponModuleIdx: Int = -1
    var crateWeaponLabel: String = ""
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var dropAltitudeM: Float = 0f
    var radiusM: Float = 24f
    var supplyReserve01: Float = 1.0f
    var brokenOpen: Boolean = false
    var openAnim01: Float = 0f
    var openFadeSec: Float = 0f
    var label: String = "FOB ALPHA"
}

class MechSparkParticle {
    var active: Boolean = false
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f
    var ageSec: Float = 0f
    var colorArgb: Int = 0xFFFFD54F.toInt()
}

class DuneWindDustWisp {
    var active: Boolean = false
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f
    var ageSec: Float = 0f
    var maxLifeSec: Float = 1.4f
    var lenM: Float = 6.0f
}

class LocalePropStructure {
    var active: Boolean = false
    var kind: Int = 0 // 0=Building/Tower, 1=Overpass/Bridge, 2=Desert Sand Dune, 3=Jungle Canopy Tree, 4=Desert Oasis Palm Tree
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var widthX: Float = 16f
    var heightY: Float = 32f
    var depthZ: Float = 16f
    var yawRad: Float = 0f
    var primaryArgb: Int = 0xFF334155.toInt()
    var accentArgb: Int = 0xFF38BDF8.toInt()
}

class MissionEntityObjective {
    var active: Boolean = false
    var kind: Int = 0 // 0=Reactor Core, 1=Convoy Crawler, 2=Recon Beacon, 3=Fort Citadel
    var label: String = "OBJ"
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var yawRad: Float = 0f
    var speedMps: Float = 0f
    var hp: Float = 400f
    var maxHp: Float = 400f
    var progress01: Float = 0f
    var completed: Boolean = false
}

class MechWaypointNode {
    var active: Boolean = false
    var label: String = "NAV"
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 0f
    var radiusM: Float = 32f
    var reached: Boolean = false
}

class MechProjectileOrBeam {
    var active: Boolean = false
    var isFriendly: Boolean = true
    var kind: Int = 0 // 0=Energy Beam, 1=Ballistic/Gauss Slug, 2=Homing LRM Missile
    var sx: Float = 0f; var sy: Float = 0f; var sz: Float = 0f
    var px: Float = 0f; var py: Float = 0f; var pz: Float = 0f
    var vx: Float = 0f; var vy: Float = 0f; var vz: Float = 0f
    var lifeSec: Float = 0f
    var maxLifeSec: Float = 0.5f
    var damage: Float = 24f
    var targetMechIdx: Int = -1
    var colorArgb: Int = 0xFF22D3EE.toInt()
}

class MechExplosionEffect {
    var active: Boolean = false
    var px: Float = 0f; var py: Float = 0f; var pz: Float = 0f
    var radiusM: Float = 3f
    var ageSec: Float = 0f
    var durSec: Float = 1.0f
    var colArgb: Int = 0xFFFF9E3D.toInt()
}


private object Mech3DGeometryHelper {
    fun buildArticulatedMechGl(
        batch: SimGlBatchRenderer,
        px: Float, py: Float, pz: Float,
        legYaw: Float, torsoYawOffset: Float, stridePhase: Float,
        chassis: MechChassisClass,
        primaryArgb: Int,
        accentArgb: Int,
        flashWhite: Boolean = false,
        leftArmIntact: Boolean = true,
        rightArmIntact: Boolean = true,
    ) {
        val sc = chassis.modelScale
        val pCol = if (flashWhite) 0xFFFFFFFF.toInt() else primaryArgb
        val sCol = if (flashWhite) 0xFFE2E8F0.toInt() else GrovePiTessellationMath.scaleColorRgb(primaryArgb, 0.72f, 255)
        val aCol = if (flashWhite) 0xFFFFFFFF.toInt() else accentArgb
        val jointCol = 0xFF1E293B.toInt()

        val lSin = sin(legYaw); val lCos = cos(legYaw)
        val lRx = lCos; val lRz = lSin
        val lFx = lSin; val lFz = -lCos

        val tYaw = legYaw + torsoYawOffset
        val tSin = sin(tYaw); val tCos = cos(tYaw)
        val tRx = tCos; val tRz = tSin
        val tFx = tSin; val tFz = -tCos

        val hipH = 3.8f * sc
        val bob = abs(sin(stridePhase)) * 0.35f * sc

        // Left & Right Articulated Digitigrade Legs (Thigh + Knee + Shin + Armored Foot)
        for (side in intArrayOf(-1, 1)) {
            val ph = stridePhase + if (side > 0) 0f else PI.toFloat()
            val swing = sin(ph) * 1.15f * sc
            val lift = max(0f, cos(ph)) * 0.65f * sc
            val hipX = px + lRx * (1.25f * sc * side)
            val hipY = py + hipH + bob
            val hipZ = pz + lRz * (1.25f * sc * side)

            val kneeX = hipX + lFx * (swing * 0.65f + 0.55f * sc) + lRx * (0.18f * sc * side)
            val kneeY = py + 2.0f * sc + lift * 0.7f
            val kneeZ = hipZ + lFz * (swing * 0.65f + 0.55f * sc) + lRz * (0.18f * sc * side)

            val footX = hipX + lFx * swing
            val footY = py + 0.32f * sc + lift * 0.4f
            val footZ = hipZ + lFz * swing

            batch.pushRoundedCapsule3D(true, hipX, hipY, hipZ, kneeX, kneeY, kneeZ, 0.58f * sc, 0.48f * sc, 12, pCol, sCol)
            batch.pushOctaSphere(true, kneeX, kneeY, kneeZ, 0.54f * sc, 0.54f * sc, 0.54f * sc, aCol, jointCol, sCol, lonSegs = 12)
            batch.pushRoundedCapsule3D(true, kneeX, kneeY, kneeZ, footX, footY, footZ, 0.46f * sc, 0.55f * sc, 12, sCol, jointCol)
            batch.pushOrientedBox(true, footX + lFx * 0.35f * sc, footY, footZ + lFz * 0.35f * sc, lFx, 0f, lFz, lRx, 0f, lRz, 0f, 1f, 0f, 1.38f * sc, 0.78f * sc, 0.34f * sc, jointCol, pCol, sCol)
        }

        // Pelvis & Rounded Gyro Waist
        batch.pushOctaSphere(true, px, py + hipH + bob, pz, 1.55f * sc, 0.85f * sc, 1.35f * sc, pCol, sCol, jointCol, lonSegs = 14)

        // Armored Contoured Upper Torso + Dome Reactor Cowl + Curved Canopy Visor
        val chestY = py + hipH + 2.15f * sc + bob
        val torsoW = if (chassis == MechChassisClass.ASSAULT_TITAN) 2.55f * sc else 2.05f * sc
        batch.pushOctaSphere(true, px, chestY, pz, torsoW, 1.68f * sc, 1.85f * sc, pCol, pCol, sCol, lonSegs = 16)
        batch.pushOctaSphere(true, px, chestY + 1.15f * sc, pz - tFz * 0.15f * sc, torsoW * 0.62f, 0.72f * sc, 1.12f * sc, aCol, pCol, sCol, lonSegs = 14)
        // Glowing Reactor / Cockpit Visor Dome
        batch.pushOctaSphere(true, px + tFx * 1.48f * sc, chestY + 0.36f * sc, pz + tFz * 1.48f * sc, 0.92f * sc, 0.42f * sc, 0.52f * sc, aCol, aCol, 0xFF0F172A.toInt(), lonSegs = 12)

        // Dorsal Radar Mast, Multi-Tube Shoulder LRM Pods & Detailed 3D Mounted Weapons
        batch.pushTaperedPrism(true, px - tRx * 0.95f * sc, chestY + 1.85f * sc, pz - tRz * 0.95f * sc, px - tRx * 0.95f * sc, chestY + 3.15f * sc, pz - tRz * 0.95f * sc, 0.08f * sc, 0.03f * sc, 6, jointCol, 0xFF38BDF8.toInt(), capEnds = true)
        for (side in intArrayOf(-1, 1)) {
            if (chassis != MechChassisClass.LIGHT_SCOUT || side > 0) {
                val podX = px + tRx * (torsoW * 0.95f * side) - tFx * 0.15f * sc
                val podY = chestY + 1.62f * sc
                val podZ = pz + tRz * (torsoW * 0.95f * side) - tFz * 0.15f * sc
                // Armored shoulder LRM launcher housing + recessed launch faceplate + 2x3 warhead tips
                batch.pushOrientedBox(true, podX, podY, podZ, tFx, 0f, tFz, tRx, 0f, tRz, 0f, 1f, 0f, 1.05f * sc, 0.72f * sc, 0.62f * sc, sCol, pCol, jointCol)
                for (rowT in 0..1) {
                    for (colT in -1..1) {
                        val tx = podX + tFx * 0.92f * sc + tRx * (colT * 0.22f * sc)
                        val ty = podY + (rowT - 0.5f) * 0.26f * sc
                        val tz = podZ + tFz * 0.92f * sc + tRz * (colT * 0.22f * sc)
                        batch.pushTaperedPrism(true, tx - tFx * 0.18f * sc, ty, tz - tFz * 0.18f * sc, tx + tFx * 0.26f * sc, ty, tz + tFz * 0.26f * sc, 0.09f * sc, 0.05f * sc, 6, 0xFF111827.toInt(), 0xFFF97316.toInt(), capEnds = true)
                    }
                }
            }
            val shX = px + tRx * ((torsoW + 0.58f * sc) * side)
            val shY = chestY + 0.25f * sc
            val shZ = pz + tRz * ((torsoW + 0.58f * sc) * side)
            val barY = shY - 0.15f * sc
            val armOk = if (side > 0) rightArmIntact else leftArmIntact
            batch.pushOctaSphere(true, shX, shY, shZ, 0.72f * sc, 0.78f * sc, 0.88f * sc, if (armOk) sCol else 0xFF1F2937.toInt(), if (armOk) pCol else 0xFF111827.toInt(), jointCol, lonSegs = 12)
            if (armOk) {
                // Forearm weapon housing cradle
                batch.pushOrientedBox(true, shX + tFx * 1.15f * sc, barY, shZ + tFz * 1.15f * sc, tFx, 0f, tFz, tRx, 0f, tRz, 0f, 1f, 0f, 0.85f * sc, 0.36f * sc, 0.42f * sc, pCol, sCol, jointCol)
                if (side > 0) {
                    // RIGHT ARM: Twin-Barrel ER-PPC / Heavy Pulse Laser + Glowing Plasma Coils & Emitter Shroud
                    val u0 = -0.18f * sc
                    val u1 = 0.20f * sc
                    batch.pushTaperedPrism(true, shX + tFx * 1.65f * sc, barY + u0, shZ + tFz * 1.65f * sc, shX + tFx * 3.55f * sc, barY + u0, shZ + tFz * 3.55f * sc, 0.16f * sc, 0.11f * sc, 8, jointCol, 0xFF22D3EE.toInt(), capEnds = true)
                    batch.pushTaperedPrism(true, shX + tFx * 1.65f * sc, barY + u1, shZ + tFz * 1.65f * sc, shX + tFx * 3.55f * sc, barY + u1, shZ + tFz * 3.55f * sc, 0.16f * sc, 0.11f * sc, 8, jointCol, 0xFF22D3EE.toInt(), capEnds = true)
                    batch.pushOctaSphere(true, shX + tFx * 2.55f * sc, barY + 0.02f * sc, shZ + tFz * 2.55f * sc, 0.24f * sc, 0.32f * sc, 0.26f * sc, aCol, 0xFF38BDF8.toInt(), jointCol, lonSegs = 8)
                } else {
                    // LEFT ARM: Heavy 3-Barrel Rotary Autocannon / Gauss Rifle + Underslung Cylindrical Ammo Drum
                    batch.pushTaperedPrism(true, shX + tFx * 0.95f * sc, barY - 0.56f * sc, shZ + tFz * 0.95f * sc, shX + tFx * 1.65f * sc, barY - 0.56f * sc, shZ + tFz * 1.65f * sc, 0.34f * sc, 0.34f * sc, 10, 0xFFCA8A04.toInt(), 0xFF78350F.toInt(), capEnds = true)
                    for (bIdx in 0 until 3) {
                        val bAng = bIdx * (2.0f * PI.toFloat() / 3.0f) + 0.4f
                        val ox = tRx * cos(bAng) * 0.15f * sc
                        val oy = sin(bAng) * 0.15f * sc
                        val oz = tRz * cos(bAng) * 0.15f * sc
                        batch.pushTaperedPrism(true, shX + tFx * 1.65f * sc + ox, barY + oy, shZ + tFz * 1.65f * sc + oz, shX + tFx * 3.75f * sc + ox, barY + oy, shZ + tFz * 3.75f * sc + oz, 0.095f * sc, 0.085f * sc, 6, 0xFF475569.toInt(), 0xFFCBD5E1.toInt(), capEnds = true)
                    }
                    batch.pushTaperedPrism(true, shX + tFx * 3.45f * sc, barY, shZ + tFz * 3.45f * sc, shX + tFx * 3.72f * sc, barY, shZ + tFz * 3.72f * sc, 0.25f * sc, 0.24f * sc, 8, jointCol, 0xFFFACC15.toInt(), capEnds = true)
                }
            }
        }
    }
}

// =================================================================================================
// ENHANCED SOFTWARE 3D+ CANVAS VIEW + MECHWARRIOR COCKPIT HUD & TOUCH CONTROLS
// =================================================================================================

class MechWarriorCanvasView(
    context: Context,
    val engine: SenviaMechWarriorEngine,
    private val tf: Typeface,
) : View(context) {

    var openGlOverlayOnlyMode: Boolean = false
    var onRequestGlRender: (() -> Unit)? = null
    var onHudStateTick: (() -> Unit)? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf }
    private val tmpRect = RectF()
    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val bA = FloatArray(4); private val bB = FloatArray(4); private val bC = FloatArray(4); private val bD = FloatArray(4)
    private val sA = FloatArray(4); private val sB = FloatArray(4); private val sC = FloatArray(4); private val sD = FloatArray(4)

    // Touch controls with 1/3 viewport pad drift + tap/drag look-around
    private val legPadRect = RectF()
    private val aimPadRect = RectF()
    private val btnFireEnergyRect = RectF()
    private val btnFireBallisticRect = RectF()
    private val btnFireMissileRect = RectF()
    private val btnFireAlphaRect = RectF()
    private val btnJumpRect = RectF()
    private val btnCoolRect = RectF()
    private val btnLockRect = RectF()
    private val btnDropRect = RectF()
    private val btnCleanRect = RectF()
    private var legPointerId: Int = -1
    private var aimPointerId: Int = -1
    private var lookPointerId: Int = -1
    private var heldWeaponPointerId: Int = -1
    private var heldWeaponKind: Int = -1
    private var lookDownX: Float = 0f
    private var lookDownY: Float = 0f
    private var lookDownMs: Long = 0L
    private var lookLastX: Float = 0f
    private var lookLastY: Float = 0f
    private var lastFrameNs: Long = 0L
    private var lastStepNs: Long = 0L

    private val globalPauseListener: (Boolean) -> Unit = { isPaused ->
        if (isPaused) {
            Choreographer.getInstance().removeFrameCallback(vsyncFrameCallback)
        } else if (isAttachedToWindow) {
            lastFrameNs = 0L; lastStepNs = 0L
            Choreographer.getInstance().removeFrameCallback(vsyncFrameCallback)
            Choreographer.getInstance().postFrameCallback(vsyncFrameCallback)
        }
    }

    private val vsyncFrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isAttachedToWindow || SenviaSimulatorConfig.simulationsPaused) {
                lastFrameNs = 0L
                lastStepNs = 0L
                return
            }
            Choreographer.getInstance().postFrameCallback(this)
            val fps = SenviaSimulatorConfig.targetFpsCached.nominalFps.coerceIn(24, 120)
            val minIntervalNs = (1_000_000_000L / fps) - 1_500_000L
            if (lastStepNs != 0L && (frameTimeNanos - lastStepNs) < minIntervalNs) return
            lastStepNs = frameTimeNanos
            val dt = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1.0e9f).coerceIn(0.004f, 0.05f)
            lastFrameNs = frameTimeNanos
            engine.stepSimulation(dt)
            if (heldWeaponPointerId != -1) {
                when (heldWeaponKind) {
                    0 -> if (engine.energyCooldownSec <= 0.01f) engine.fireEnergyGroup()
                    1 -> if (engine.ballisticCooldownSec <= 0.01f && engine.ballisticAmmo > 0) engine.fireBallisticGroup()
                    2 -> if (engine.missileCooldownSec <= 0.01f && engine.missileAmmo > 0) engine.fireMissileSalvo()
                    3 -> if (engine.alphaCooldownSec <= 0.01f) engine.fireAlphaStrike()
                }
            }
            invalidate()
            onRequestGlRender?.invoke()
            onHudStateTick?.invoke()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameNs = 0L
        lastStepNs = 0L
        SenviaSimulatorConfig.registerSimPauseListener(globalPauseListener)
        Choreographer.getInstance().removeFrameCallback(vsyncFrameCallback)
        if (!SenviaSimulatorConfig.simulationsPaused) Choreographer.getInstance().postFrameCallback(vsyncFrameCallback)
    }

    override fun onDetachedFromWindow() {
        SenviaSimulatorConfig.unregisterSimPauseListener(globalPauseListener)
        Choreographer.getInstance().removeFrameCallback(vsyncFrameCallback)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        SenviaSimulatorConfig.applySoftwareCanvasAa(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val d = resources.displayMetrics.density.coerceAtLeast(1f)
        val fs = SenviaPreferences.fontScale(context)
        hudPaint.textSize = 11.2f * resources.displayMetrics.scaledDensity * fs
        smallPaint.textSize = 9.4f * resources.displayMetrics.scaledDensity * fs
        synchronized(engine.renderSyncLock) {
            engine.updateCameraBasisAndMatrices(w, h)
            if (!openGlOverlayOnlyMode) {
                drawSoftware3DWorld(canvas, w, h, d)
            }
            drawMechCockpitAndHudOverlay(canvas, w, h, d)
        }
    }

    private fun drawSoftware3DWorld(canvas: Canvas, w: Float, h: Float, d: Float) {
        val loc = engine.locale
        val horizLen = sqrt(engine.camFwdX * engine.camFwdX + engine.camFwdZ * engine.camFwdZ).coerceAtLeast(0.15f)
        val dynHorizonY = (h * 0.5f + (engine.camFwdY / horizLen) * engine.focalPx).coerceIn(0f, h)
        fillPaint.style = Paint.Style.FILL
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, max(dynHorizonY + h * 0.08f, 12f),
            intArrayOf(loc.skyZenithArgb, loc.skyHorizonArgb, loc.fogArgb),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, max(dynHorizonY + h * 0.08f, 12f), fillPaint)
        fillPaint.shader = null
        fillPaint.color = loc.fogArgb
        canvas.drawRect(0f, dynHorizonY, w, h, fillPaint)

        GrovePiTessellationMath.beginTriangleBatch()
        val lod = SenviaSimulatorConfig.lodPresetCached
        val gridR = (lod.terrainGridRadius + 9).coerceIn(19, 23)
        val cellM = 26f
        val snapX = kotlin.math.floor(engine.camEyeX / cellM) * cellM
        val snapZ = kotlin.math.floor(engine.camEyeZ / cellM) * cellM
        val fogR = Color.red(loc.fogArgb); val fogG = Color.green(loc.fogArgb); val fogB = Color.blue(loc.fogArgb)
        fun blendFogSw(argb: Int, distM: Float): Int {
            val u = ((distM - 110f) / 470f).coerceIn(0f, 1f)
            val t = u * u * (3f - 2f * u) * 0.88f
            val r = (Color.red(argb) + (fogR - Color.red(argb)) * t).toInt().coerceIn(0, 255)
            val g = (Color.green(argb) + (fogG - Color.green(argb)) * t).toInt().coerceIn(0, 255)
            val b = (Color.blue(argb) + (fogB - Color.blue(argb)) * t).toInt().coerceIn(0, 255)
            return Color.rgb(r, g, b)
        }

        // 1. Z-sorted 3D Locale Terrain Mesh extending beyond every 540m tree/object into dense fog
        for (gz in -gridR until gridR) {
            val z0 = snapZ + gz * cellM
            val z1 = z0 + cellM
            val mz = 0.5f * (z0 + z1)
            for (gx in -gridR until gridR) {
                val x0 = snapX + gx * cellM
                val x1 = x0 + cellM
                val mx = 0.5f * (x0 + x1)
                val relX = mx - engine.camEyeX
                val relZ = mz - engine.camEyeZ
                val dSq = relX * relX + relZ * relZ
                if (dSq > 630f * 630f) continue
                if (relX * engine.camFwdX + relZ * engine.camFwdZ < -36f && dSq > 56f * 56f) continue
                val y00 = engine.terrainHeightAt(x0, z0)
                val y10 = engine.terrainHeightAt(x1, z0)
                val y11 = engine.terrainHeightAt(x1, z1)
                val y01 = engine.terrainHeightAt(x0, z1)
                val ok0 = engine.projectWorldPoint(x0, y00, z0, w, h, pA)
                val ok1 = engine.projectWorldPoint(x1, y10, z0, w, h, pB)
                val ok2 = engine.projectWorldPoint(x1, y11, z1, w, h, pC)
                val ok3 = engine.projectWorldPoint(x0, y01, z1, w, h, pD)
                if ((ok0 || ok1 || ok2 || ok3) && min(pA[3], pC[3]) < 660f) {
                    val avgD = max(1f, 0.25f * (pA[3] + pB[3] + pC[3] + pD[3]))
                    val c00 = blendFogSw(GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x0, z0), engine.terrainSlopeShadeAt(x0, z0), 255), pA[3])
                    val c10 = blendFogSw(GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x1, z0), engine.terrainSlopeShadeAt(x1, z0), 255), pB[3])
                    val c11 = blendFogSw(GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x1, z1), engine.terrainSlopeShadeAt(x1, z1), 255), pC[3])
                    val c01 = blendFogSw(GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x0, z1), engine.terrainSlopeShadeAt(x0, z1), 255), pD[3])
                    if (ok0 && ok1 && ok2 && ok3) {
                        if (avgD < 200f) {
                            GrovePiTessellationMath.pushCentroidTessellatedQuadWithDepth(
                                pA[0], pA[1], c00,
                                pB[0], pB[1], c10,
                                pC[0], pC[1], c11,
                                pD[0], pD[1], c01,
                                avgD,
                                cullBackface = false,
                            )
                        } else if (((gx + gz) and 1) == 0) {
                            GrovePiTessellationMath.pushTriangleWithDepth(pA[0], pA[1], c00, pB[0], pB[1], c10, pC[0], pC[1], c11, avgD, false)
                            GrovePiTessellationMath.pushTriangleWithDepth(pA[0], pA[1], c00, pC[0], pC[1], c11, pD[0], pD[1], c01, avgD, false)
                        } else {
                            GrovePiTessellationMath.pushTriangleWithDepth(pA[0], pA[1], c00, pB[0], pB[1], c10, pD[0], pD[1], c01, avgD, false)
                            GrovePiTessellationMath.pushTriangleWithDepth(pB[0], pB[1], c10, pC[0], pC[1], c11, pD[0], pD[1], c01, avgD, false)
                        }
                    }
                }
            }
        }

        // 2. City Towers / Sandstone Spires & Oasis Palms / Jungle Canopy Trees
        for (p in engine.props) {
            if (!p.active || p.kind == 2) continue
            val dCam = hypot(p.posX - engine.camEyeX, p.posZ - engine.camEyeZ)
            if (dCam > 540f) continue
            when (p.kind) {
                3 -> {
                    // Organic Tropical Jungle Tree: Tapered Bark Trunk + Layered Rounded Foliage Canopies
                    GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                        x0 = p.posX, y0 = p.posY, z0 = p.posZ,
                        x1 = p.posX + sin(p.yawRad) * 1.2f, y1 = p.posY + p.heightY * 0.85f, z1 = p.posZ + cos(p.yawRad) * 1.2f,
                        r0 = p.widthX * 0.16f, r1 = p.widthX * 0.09f, sides = 10,
                        col0 = p.primaryArgb, col1 = GrovePiTessellationMath.scaleColorRgb(p.primaryArgb, 1.15f, 255),
                    ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                    GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                        cx = p.posX, cy = p.posY + p.heightY * 0.68f, cz = p.posZ,
                        rx = p.widthX * 0.92f, ry = p.heightY * 0.42f, rz = p.depthZ * 0.92f,
                        latRings = 4, lonSegs = 12,
                        baseTopArgb = p.accentArgb, baseBotArgb = 0xFF14532D.toInt(), fullSphere = true,
                    ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                }
                4 -> {
                    // Desert Oasis Palm Tree: Curved Trunk + 6 Arched Green Palm Fronds
                    val topX = p.posX + sin(p.yawRad) * 2.1f
                    val topY = p.posY + p.heightY
                    val topZ = p.posZ + cos(p.yawRad) * 2.1f
                    GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                        x0 = p.posX, y0 = p.posY, z0 = p.posZ,
                        x1 = topX, y1 = topY, z1 = topZ,
                        r0 = 0.85f, r1 = 0.45f, sides = 10,
                        col0 = p.primaryArgb, col1 = 0xFF9C6B3B.toInt(),
                    ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                    for (f in 0 until 6) {
                        val fa = p.yawRad + f * (PI.toFloat() * 2f / 6f)
                        val frondLen = p.widthX * 0.85f
                        val fxEnd = topX + sin(fa) * frondLen
                        val fzEnd = topZ + cos(fa) * frondLen
                        GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                            x0 = topX, y0 = topY, z0 = topZ,
                            x1 = fxEnd, y1 = topY - frondLen * 0.34f, z1 = fzEnd,
                            r0 = 0.55f, r1 = 0.12f, sides = 6,
                            col0 = p.accentArgb, col1 = 0xFF15803D.toInt(),
                        ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                    }
                }
                5 -> {
                    // Solid Sandstone Canyon Spire Outcrop
                    GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                        x0 = p.posX, y0 = p.posY, z0 = p.posZ,
                        x1 = p.posX + sin(p.yawRad) * 1.1f, y1 = p.posY + p.heightY, z1 = p.posZ + cos(p.yawRad) * 1.1f,
                        r0 = p.widthX * 0.46f, r1 = p.widthX * 0.18f, sides = 8,
                        col0 = p.primaryArgb, col1 = p.accentArgb,
                    ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                }
                1 -> {
                    // Elevated Cyber City Highway Overpass Deck + Twin Cylindrical Concrete Piers
                    pushBoxTrianglesSw(
                        p.posX, p.posY, p.posZ,
                        p.widthX * 0.5f, p.heightY * 0.28f, p.depthZ * 0.5f,
                        p.primaryArgb, p.accentArgb, w, h,
                    )
                    val pierOff = p.widthX * 0.44f
                    val deckBotY = p.posY - p.heightY * 0.25f
                    for (side in intArrayOf(-1, 1)) {
                        val pierX = p.posX + pierOff * side
                        val groundY = engine.terrainHeightAt(pierX, p.posZ)
                        GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                            x0 = pierX, y0 = groundY, z0 = p.posZ,
                            x1 = pierX, y1 = deckBotY, z1 = p.posZ,
                            r0 = 3.2f, r1 = 2.6f, sides = 8,
                            col0 = 0xFF334155.toInt(), col1 = 0xFF475569.toInt(),
                        ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                    }
                }
                else -> {
                    pushBoxTrianglesSw(
                        p.posX, p.posY + p.heightY * 0.5f, p.posZ,
                        p.widthX * 0.5f, p.heightY * 0.5f, p.depthZ * 0.5f,
                        p.primaryArgb, p.accentArgb, w, h,
                    )
                }
            }
        }

        // 3. Mission Objectives (Fortified Bastion Defense / Citadel Siege Fortress / Hover-Crawlers / Recon Beacons)
        for (o in engine.objectives) {
            if (!o.active || o.completed) continue
            val oCol = when (o.kind) {
                0 -> 0xFF38BDF8.toInt()
                1 -> 0xFFF59E0B.toInt()
                3 -> 0xFFF43F5E.toInt()
                else -> 0xFF34D399.toInt()
            }
            if (o.kind == 3 || o.kind == 0) {
                // Full 3D Fortified Bastion Compound: 4 curtain walls + South Blast Gatehouse + 4 corner watchtowers + Central Citadel Core!
                val wallMain = if (o.kind == 0) 0xFF334155.toInt() else 0xFF27272A.toInt()
                val wallTrim = if (o.kind == 0) 0xFF0EA5E9.toInt() else 0xFFDC2626.toInt()
                val fortR = 26f
                // North, West, East curtain rampart walls
                pushBoxTrianglesSw(o.posX, o.posY + 5.5f, o.posZ - fortR, fortR - 3.5f, 5.5f, 2.2f, wallMain, wallTrim, w, h)
                pushBoxTrianglesSw(o.posX - fortR, o.posY + 5.5f, o.posZ, 2.2f, 5.5f, fortR - 3.5f, wallMain, wallTrim, w, h)
                pushBoxTrianglesSw(o.posX + fortR, o.posY + 5.5f, o.posZ, 2.2f, 5.5f, fortR - 3.5f, wallMain, wallTrim, w, h)
                // South curtain flanking segments + fortified Blast Gatehouse lintel (14m wide mech breach opening)
                pushBoxTrianglesSw(o.posX - 16.5f, o.posY + 5.5f, o.posZ + fortR, 8.5f, 5.5f, 2.4f, wallMain, wallTrim, w, h)
                pushBoxTrianglesSw(o.posX + 16.5f, o.posY + 5.5f, o.posZ + fortR, 8.5f, 5.5f, 2.4f, wallMain, wallTrim, w, h)
                pushBoxTrianglesSw(o.posX, o.posY + 13.5f, o.posZ + fortR, 11.5f, 2.2f, 3.0f, wallTrim, wallMain, w, h)
                // 4 Crenellated Corner Watchtowers with sensor beacons
                for (cx in intArrayOf(-1, 1)) {
                    for (cz in intArrayOf(-1, 1)) {
                        val tx = o.posX + cx * fortR
                        val tz = o.posZ + cz * fortR
                        val ty = engine.terrainHeightAt(tx, tz)
                        pushBoxTrianglesSw(tx, ty + 9.2f, tz, 4.2f, 9.2f, 4.2f, wallMain, wallTrim, w, h)
                        GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                            cx = tx, cy = ty + 18.4f, cz = tz,
                            rx = 2.6f, ry = 2.6f, rz = 2.6f,
                            latRings = 3, lonSegs = 8,
                            baseTopArgb = oCol, baseBotArgb = wallMain, fullSphere = false,
                        ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                    }
                }
                // Central Armored Keep Plinth + Glowing Reactor Citadel Core Dome
                pushBoxTrianglesSw(o.posX, o.posY + 3.2f, o.posZ, 10.5f, 3.2f, 10.5f, wallMain, wallTrim, w, h)
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    cx = o.posX, cy = o.posY + 6.2f, cz = o.posZ,
                    rx = 7.8f, ry = 9.8f, rz = 7.8f,
                    latRings = 4, lonSegs = 12,
                    baseTopArgb = oCol, baseBotArgb = 0xFF1E293B.toInt(), fullSphere = false,
                ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
            } else {
                pushBoxTrianglesSw(o.posX, o.posY + 3.8f, o.posZ, 4.5f, 3.8f, 6.0f, oCol, 0xFF1E293B.toInt(), w, h)
            }
        }
        if (engine.missionType == MechMissionType.CONVOY_AMBUSH) {
            val origY = engine.terrainHeightAt(engine.convoyOriginX, engine.convoyOriginZ)
            val destY = engine.terrainHeightAt(engine.convoyDestX, engine.convoyDestZ)
            pushBoxTrianglesSw(engine.convoyOriginX, origY + 7f, engine.convoyOriginZ, 3f, 7f, 3f, 0xFF38BDF8.toInt(), 0xFF0EA5E9.toInt(), w, h)
            pushBoxTrianglesSw(engine.convoyDestX, destY + 7f, engine.convoyDestZ, 3f, 7f, 3f, 0xFFEF4444.toInt(), 0xFFF97316.toInt(), w, h)
        }

        // 3b. Team Repair/Resupply Bases & Parachuted Breaking-Open Orbital Supply Drops
        for (z in engine.supplyZones) {
            if (!z.active) continue
            val baseCol = if (z.isFriendly) 0xFF22C55E.toInt() else 0xFFEF4444.toInt()
            val crateY = z.posY + z.dropAltitudeM
            if (z.isAirdrop && z.brokenOpen) {
                val spread = 1.6f + 2.6f * z.openAnim01
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    cx = z.posX, cy = crateY + 0.9f, cz = z.posZ,
                    rx = 1.5f, ry = 1.3f, rz = 1.5f,
                    latRings = 3, lonSegs = 8,
                    baseTopArgb = 0xFF38F8FF.toInt(), baseBotArgb = 0xFF22C55E.toInt(), fullSphere = true,
                ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                for (petal in 0 until 4) {
                    val pa = petal * (PI.toFloat() * 0.5f)
                    pushBoxTrianglesSw(
                        z.posX + cos(pa) * spread, z.posY + 0.35f, z.posZ + sin(pa) * spread,
                        1.15f, 0.28f, 1.15f, 0xFFFACC15.toInt(), 0xFF1E293B.toInt(), w, h,
                    )
                }
            } else {
                val podCol = if (z.isSalvageCrate) 0xFFFACC15.toInt() else baseCol
                val podBot = if (z.isSalvageCrate) 0xFF0EA5E9.toInt() else 0xFF1E293B.toInt()
                GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                    cx = z.posX, cy = crateY + 1.5f, cz = z.posZ,
                    rx = if (z.isAirdrop) 2.2f else 5.8f, ry = if (z.isAirdrop) 1.8f else 2.2f, rz = if (z.isAirdrop) 2.2f else 5.8f,
                    latRings = 3, lonSegs = 10,
                    baseTopArgb = podCol, baseBotArgb = podBot, fullSphere = z.isSalvageCrate,
                ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                if (z.isSalvageCrate) {
                    // Glowing vertical salvage beacon pillar so fallen Salvage Pods stand out across the battlefield
                    val bBot = FloatArray(4)
                    val bTop = FloatArray(4)
                    engine.projectWorldPoint(z.posX, crateY + 1.5f, z.posZ, w, h, bBot)
                    engine.projectWorldPoint(z.posX, crateY + 26.0f, z.posZ, w, h, bTop)
                    if (bBot[3] > 0.3f && bTop[3] > 0.3f) {
                        linePaint.color = 0x88FACC15.toInt()
                        linePaint.strokeWidth = 3.2f * d
                        canvas.drawLine(bBot[0], bBot[1], bTop[0], bTop[1], linePaint)
                    }
                }
                if (z.isAirdrop && z.dropAltitudeM > 0.5f) {
                    GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                        cx = z.posX, cy = crateY + 9.0f, cz = z.posZ,
                        rx = 5.4f, ry = 2.8f, rz = 5.4f,
                        latRings = 3, lonSegs = 10,
                        baseTopArgb = 0xFFFACC15.toInt(), baseBotArgb = 0xFFCA8A04.toInt(), fullSphere = false,
                    ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                }
            }
        }

        // 4. Hostile Mechs + Player Mech (in 3rd-Person/Orbit camera)
        for (hUnit in engine.hostiles) {
            if (!hUnit.active || hUnit.hp <= 0f) continue
            val colP = if (hUnit.hitFlashTimer > 0f) 0xFFFFFFFF.toInt() else hUnit.chassis.hullPrimaryArgb
            val colA = if (hUnit.isBoss) 0xFFEF4444.toInt() else 0xFFF97316.toInt()
            pushMechTrianglesSw(
                hUnit.posX, hUnit.posY, hUnit.posZ, hUnit.yawRad, hUnit.torsoYawOffset, hUnit.stridePhase,
                hUnit.chassis, colP, colA, w, h,
                leftArmIntact = hUnit.leftArmHp01 > 0.05f, rightArmIntact = hUnit.rightArmHp01 > 0.05f,
            )
        }
        val cadMech = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.MECH_WARRIOR,
        )
        if (engine.cameraMode != MechCameraMode.COCKPIT_CANOPY && cadMech == null) {
            pushMechTrianglesSw(
                engine.posX, engine.posY, engine.posZ, engine.legYawRad, engine.torsoYawOffsetRad, engine.legStridePhaseRad,
                engine.chassis, engine.chassis.hullPrimaryArgb, engine.chassis.hullAccentArgb, w, h,
                leftArmIntact = engine.leftArmArmor01 > 0.05f, rightArmIntact = engine.rightArmArmor01 > 0.05f,
            )
        }
        // LAN/Internet Multiplayer Peer Mechs
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("MECH")) {
            val isPvp = (SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) || (peer.mode == NetMatchMode.COMPETITIVE)
            val pPrimary = if (isPvp) 0xFFEF4444.toInt() else 0xFF38BDF8.toInt()
            val pAccent = if (isPvp) 0xFFFACC15.toInt() else 0xFF34D399.toInt()
            pushMechTrianglesSw(peer.x, peer.y, peer.z, peer.yaw, peer.roll, engine.simTimeSec * 4.5f, MechChassisClass.MEDIUM_STRIKER, pPrimary, pAccent, w, h)
        }

        GrovePiTessellationMath.flushDepthSortedTriangleBatch(canvas, fillPaint, false, 0, 1f, linePaint)

        // Phase 2 Live Hot-Swapped CAD Custom Mech / Turret Mesh (3rd-Person Chase)
        if (engine.cameraMode != MechCameraMode.COCKPIT_CANOPY && cadMech != null) {
            val ty = engine.legYawRad + engine.torsoYawOffsetRad
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.drawCompiledAssetIn3DFrame(
                canvas = canvas,
                asset = cadMech,
                worldX = engine.posX,
                worldY = engine.posY + 4.2f * engine.chassis.modelScale,
                worldZ = engine.posZ,
                rightX = cos(ty), rightY = 0f, rightZ = sin(ty),
                upX = 0f, upY = 1f, upZ = 0f,
                fwdX = sin(ty), fwdY = 0f, fwdZ = -cos(ty),
                renderScaleOverride = cadMech.scaleMeters.coerceIn(4.5f, 16.0f) * 0.44f,
                lightDirX = 0.35f, lightDirY = 0.85f, lightDirZ = 0.38f,
                fillPaint = fillPaint,
                linePaint = linePaint,
            ) { wx, wy, wz, out ->
                engine.projectWorldPoint(wx, wy, wz, w, h, out)
            }
        }

        // 4b. 3D Projected Waypoint Beacons
        linePaint.style = Paint.Style.STROKE
        for (wi in engine.waypoints.indices) {
            val wp = engine.waypoints[wi]
            if (!wp.active || wp.reached) continue
            val isNext = (wi == engine.activeWaypointIdx)
            if (engine.projectWorldPoint(wp.posX, wp.posY + 14f, wp.posZ, w, h, pA) &&
                engine.projectWorldPoint(wp.posX, wp.posY, wp.posZ, w, h, pB)
            ) {
                linePaint.color = if (isNext) 0xCC22D3EE.toInt() else 0x6634D399.toInt()
                linePaint.strokeWidth = (if (isNext) 3.2f else 1.8f) * d
                canvas.drawLine(pB[0], pB[1], pA[0], pA[1], linePaint)
                if (!engine.cleanViewMode) {
                    val dm = hypot(wp.posX - engine.posX, wp.posZ - engine.posZ).roundToInt()
                    smallPaint.color = if (isNext) 0xFF22D3EE.toInt() else 0xAA34D399.toInt()
                    canvas.drawText("${wp.label} (${dm}m)", pA[0] - 28f * d, pA[1] - 6f * d, smallPaint)
                }
            }
        }

        // 5. Laser/PPC Beams, Ballistic Tracers, LRM Missiles & Explosions
        linePaint.style = Paint.Style.STROKE
        for (s in engine.shots) {
            if (!s.active) continue
            if (s.kind == 0) {
                if (engine.projectWorldPoint(s.sx, s.sy, s.sz, w, h, pA) &&
                    engine.projectWorldPoint(s.px, s.py, s.pz, w, h, pB)
                ) {
                    val fade = (1f - s.lifeSec / s.maxLifeSec.coerceAtLeast(0.05f)).coerceIn(0.08f, 1f)
                    val aOuter = (fade * 245f).toInt().coerceIn(20, 255)
                    linePaint.color = Color.argb(aOuter, Color.red(s.colorArgb), Color.green(s.colorArgb), Color.blue(s.colorArgb))
                    linePaint.strokeWidth = (1.6f + 3.4f * fade) * d
                    canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                    linePaint.color = Color.argb((fade * 230f).toInt().coerceIn(10, 255), 255, 255, 255)
                    linePaint.strokeWidth = (0.6f + 1.3f * fade) * d
                    canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
                }
            } else {
                if (engine.projectWorldPoint(s.px, s.py, s.pz, w, h, pA)) {
                    fillPaint.color = s.colorArgb
                    val rPx = (if (s.kind == 2) 5.5f else 3.8f) * d
                    canvas.drawCircle(pA[0], pA[1], rPx, fillPaint)
                }
            }
        }
        for (e in engine.explosions) {
            if (!e.active) continue
            if (engine.projectWorldPoint(e.px, e.py, e.pz, w, h, pA)) {
                val frac = (e.ageSec / e.durSec).coerceIn(0f, 1f)
                val fogAlpha = ((1f - frac) * (1f - frac) * 165f).roundToInt().coerceIn(4, 170)
                val radPx = ((1f + frac * 2.2f) * e.radiusM * pA[2]).coerceIn(10f * d, 108f * d)
                fillPaint.shader = RadialGradient(
                    pA[0], pA[1], radPx * 1.25f,
                    intArrayOf(
                        Color.argb(fogAlpha, 255, 214, 118),
                        Color.argb((fogAlpha * 0.72f).toInt(), 234, 96, 38),
                        Color.argb((fogAlpha * 0.35f).toInt(), 70, 58, 52),
                        0x001E1E1E,
                    ),
                    floatArrayOf(0f, 0.38f, 0.74f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(pA[0], pA[1], radPx * 1.25f, fillPaint)
                fillPaint.shader = null
            }
        }
        linePaint.style = Paint.Style.STROKE
        for (sp in engine.sparkPool) {
            if (!sp.active) continue
            if (engine.projectWorldPoint(sp.x, sp.y, sp.z, w, h, pA) &&
                engine.projectWorldPoint(sp.x - sp.vx * 0.035f, sp.y - sp.vy * 0.035f, sp.z - sp.vz * 0.035f, w, h, pB)
            ) {
                val sa = ((1f - sp.ageSec / 0.72f) * 235f).toInt().coerceIn(16, 240)
                linePaint.color = Color.argb(sa, Color.red(sp.colorArgb), Color.green(sp.colorArgb), Color.blue(sp.colorArgb))
                linePaint.strokeWidth = 2.0f * d
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
            }
        }
        for (dw in engine.duneDustPool) {
            if (!dw.active) continue
            val u = (dw.ageSec / dw.maxLifeSec.coerceAtLeast(0.2f)).coerceIn(0f, 1f)
            val a = ((1f - u * u) * 136f).toInt().coerceIn(8, 140)
            val sLen = hypot(dw.vx, dw.vz).coerceAtLeast(1f)
            val dirX = dw.vx / sLen; val dirZ = dw.vz / sLen
            if (engine.projectWorldPoint(dw.x, dw.y, dw.z, w, h, pA) &&
                engine.projectWorldPoint(dw.x - dirX * dw.lenM, dw.y - 0.18f, dw.z - dirZ * dw.lenM, w, h, pB)
            ) {
                linePaint.color = Color.argb(a, 243, 198, 143)
                linePaint.strokeWidth = (2.4f - u * 0.9f) * d
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
            }
        }
    }

    private fun pushBoxTrianglesSw(
        cx: Float, cy: Float, cz: Float,
        hx: Float, hy: Float, hz: Float,
        topArgb: Int, sideArgb: Int,
        w: Float, h: Float,
    ) {
        val f0 = engine.projectWorldPoint(cx - hx, cy + hy, cz - hz, w, h, pA)
        val f1 = engine.projectWorldPoint(cx + hx, cy + hy, cz - hz, w, h, pB)
        val f2 = engine.projectWorldPoint(cx + hx, cy + hy, cz + hz, w, h, pC)
        val f3 = engine.projectWorldPoint(cx - hx, cy + hy, cz + hz, w, h, pD)
        if (f0 && f1 && f2 && f3) {
            val avgD = max(1f, 0.25f * (pA[3] + pB[3] + pC[3] + pD[3]))
            GrovePiTessellationMath.pushQuadWithDepth(pA[0], pA[1], topArgb, pB[0], pB[1], topArgb, pC[0], pC[1], topArgb, pD[0], pD[1], topArgb, avgD)
        }
        // Reuse preallocated bA..bD, sA..sD scratch buffers
        val ok0 = engine.projectWorldPoint(cx - hx, cy - hy, cz + hz, w, h, bA)
        val ok1 = engine.projectWorldPoint(cx + hx, cy - hy, cz + hz, w, h, bB)
        val ok2 = engine.projectWorldPoint(cx + hx, cy + hy, cz + hz, w, h, bC)
        val ok3 = engine.projectWorldPoint(cx - hx, cy + hy, cz + hz, w, h, bD)
        if (ok0 && ok1 && ok2 && ok3) {
            val avgD = max(1f, 0.25f * (bA[3] + bB[3] + bC[3] + bD[3]))
            GrovePiTessellationMath.pushQuadWithDepth(bA[0], bA[1], sideArgb, bB[0], bB[1], sideArgb, bC[0], bC[1], topArgb, bD[0], bD[1], topArgb, avgD)
        }
        // Side face projection
        val l0 = engine.projectWorldPoint(cx - hx, cy - hy, cz - hz, w, h, sA)
        val l1 = engine.projectWorldPoint(cx - hx, cy - hy, cz + hz, w, h, sB)
        val l2 = engine.projectWorldPoint(cx - hx, cy + hy, cz + hz, w, h, sC)
        val l3 = engine.projectWorldPoint(cx - hx, cy + hy, cz - hz, w, h, sD)
        if (l0 && l1 && l2 && l3) {
            val avgD = max(1f, 0.25f * (sA[3] + sB[3] + sC[3] + sD[3]))
            val shade = GrovePiTessellationMath.scaleColorRgb(sideArgb, 0.85f, 255)
            GrovePiTessellationMath.pushQuadWithDepth(sA[0], sA[1], shade, sB[0], sB[1], shade, sC[0], sC[1], topArgb, sD[0], sD[1], topArgb, avgD)
        }
    }

    private fun pushMechTrianglesSw(
        px: Float, py: Float, pz: Float,
        legYaw: Float, torsoYawOff: Float, stride: Float,
        cls: MechChassisClass, pCol: Int, aCol: Int, w: Float, h: Float,
        leftArmIntact: Boolean = true,
        rightArmIntact: Boolean = true,
    ) {
        val sc = cls.modelScale
        val sCol = GrovePiTessellationMath.scaleColorRgb(pCol, 0.72f, 255)
        // Contoured Dome Upper Torso & Reactor Cowl (High-Poly Tessellated SW)
        GrovePiTessellationMath.pushTessellatedRoundedDome3D(
            cx = px, cy = py + 4.3f * sc, cz = pz,
            rx = 2.05f * sc, ry = 2.65f * sc, rz = 1.75f * sc,
            latRings = 4, lonSegs = 12, baseTopArgb = pCol, baseBotArgb = sCol, fullSphere = true,
        ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
        // Shoulder LRM Pods, Visible Arm-Mounted Weapons (Right Twin ER-PPC, Left Rotary AC + Ammo Drum) & Digitigrade Legs
        val ty = legYaw + torsoYawOff
        val rx = cos(ty); val rz = sin(ty)
        val fx = sin(ty); val fz = -cos(ty)
        val lrx = cos(legYaw); val lrz = sin(legYaw); val lfx = sin(legYaw); val lfz = -cos(legYaw)
        for (side in intArrayOf(-1, 1)) {
            GrovePiTessellationMath.pushTessellatedRoundedDome3D(
                cx = px + rx * 2.15f * sc * side, cy = py + 6.5f * sc, cz = pz + rz * 2.15f * sc * side,
                rx = 0.85f * sc, ry = 0.85f * sc, rz = 1.05f * sc,
                latRings = 4, lonSegs = 10, baseTopArgb = aCol, baseBotArgb = pCol, fullSphere = true,
            ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
            val armBaseX = px + rx * (2.65f * sc * side)
            val armBaseY = py + 5.75f * sc
            val armBaseZ = pz + rz * (2.65f * sc * side)
            if (side > 0 && rightArmIntact) {
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    x0 = armBaseX + fx * 1.1f * sc, y0 = armBaseY + 0.16f * sc, z0 = armBaseZ + fz * 1.1f * sc,
                    x1 = armBaseX + fx * 3.4f * sc, y1 = armBaseY + 0.16f * sc, z1 = armBaseZ + fz * 3.4f * sc,
                    r0 = 0.22f * sc, r1 = 0.14f * sc, sides = 8, col0 = 0xFF1E293B.toInt(), col1 = 0xFF22D3EE.toInt(),
                ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    x0 = armBaseX + fx * 1.1f * sc, y0 = armBaseY - 0.16f * sc, z0 = armBaseZ + fz * 1.1f * sc,
                    x1 = armBaseX + fx * 3.4f * sc, y1 = armBaseY - 0.16f * sc, z1 = armBaseZ + fz * 3.4f * sc,
                    r0 = 0.22f * sc, r1 = 0.14f * sc, sides = 8, col0 = 0xFF1E293B.toInt(), col1 = 0xFF22D3EE.toInt(),
                ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
            } else if (side < 0 && leftArmIntact) {
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    x0 = armBaseX + fx * 0.95f * sc, y0 = armBaseY - 0.48f * sc, z0 = armBaseZ + fz * 0.95f * sc,
                    x1 = armBaseX + fx * 1.65f * sc, y1 = armBaseY - 0.48f * sc, z1 = armBaseZ + fz * 1.65f * sc,
                    r0 = 0.32f * sc, r1 = 0.32f * sc, sides = 8, col0 = 0xFFCA8A04.toInt(), col1 = 0xFF78350F.toInt(),
                ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
                GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                    x0 = armBaseX + fx * 1.2f * sc, y0 = armBaseY, z0 = armBaseZ + fz * 1.2f * sc,
                    x1 = armBaseX + fx * 3.65f * sc, y1 = armBaseY, z1 = armBaseZ + fz * 3.65f * sc,
                    r0 = 0.24f * sc, r1 = 0.18f * sc, sides = 8, col0 = 0xFF475569.toInt(), col1 = 0xFFFACC15.toInt(),
                ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
            }
            val swing = sin(stride + if (side > 0) 0f else PI.toFloat()) * 1.1f * sc
            val hipX = px + lrx * 1.25f * sc * side
            val hipZ = pz + lrz * 1.25f * sc * side
            GrovePiTessellationMath.pushTessellatedRoundedLathe3D(
                x0 = hipX, y0 = py + 3.9f * sc, z0 = hipZ,
                x1 = hipX + lfx * swing, y1 = py + 0.35f * sc, z1 = hipZ + lfz * swing,
                r0 = 0.62f * sc, r1 = 0.52f * sc, sides = 10, col0 = pCol, col1 = 0xFF1E293B.toInt(),
            ) { wx, wy, wz, out -> engine.projectWorldPoint(wx, wy, wz, w, h, out) }
        }
    }

    private fun drawMechCockpitAndHudOverlay(canvas: Canvas, w: Float, h: Float, d: Float) {
        // 1. Cockpit Canopy Struts (when in COCKPIT_CANOPY)
        if (engine.cameraMode == MechCameraMode.COCKPIT_CANOPY) {
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = 3.5f * d
            linePaint.color = 0xAA0F172A.toInt()
            canvas.drawLine(0f, h * 0.16f, w * 0.18f, 0f, linePaint)
            canvas.drawLine(w, h * 0.16f, w * 0.82f, 0f, linePaint)
            canvas.drawLine(w * 0.14f, h, w * 0.22f, h * 0.76f, linePaint)
            canvas.drawLine(w * 0.86f, h, w * 0.78f, h * 0.76f, linePaint)
        }

        // 2. Projected Zero-Drift Aim Reticle & Distance-Scaled Target Lock Brackets
        engine.projectAimReticle(w, h, pB)
        val cx = pB[0]; val cy = pB[1]
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 1.8f * d
        val retCol = if (engine.overheated) 0xFFEF4444.toInt() else 0xEE00F0FF.toInt()
        linePaint.color = retCol
        canvas.drawCircle(cx, cy, 16f * d, linePaint)
        canvas.drawLine(cx - 26f * d, cy, cx - 9f * d, cy, linePaint)
        canvas.drawLine(cx + 9f * d, cy, cx + 26f * d, cy, linePaint)
        canvas.drawLine(cx, cy - 24f * d, cx, cy - 9f * d, linePaint)
        canvas.drawLine(cx, cy + 9f * d, cx, cy + 24f * d, linePaint)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = retCol
        canvas.drawCircle(cx, cy, 2.2f * d, fillPaint)
        if (engine.autoTrackPausedCloseRange) {
            smallPaint.color = 0xFFFDE047.toInt()
            val closeTag = "CLOSE • MANUAL AIM"
            canvas.drawText(closeTag, cx - smallPaint.measureText(closeTag) * 0.5f, cy + 36f * d, smallPaint)
        }

        fun drawCornerTargetBrackets(bx: Float, by: Float, halfSz: Float, strokeCol: Int, isLocked: Boolean) {
            val tick = (halfSz * 0.42f).coerceAtLeast(5f * d)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = strokeCol
            linePaint.strokeWidth = (if (isLocked) 2.2f else 1.5f) * d
            canvas.drawLine(bx - halfSz, by - halfSz + tick, bx - halfSz, by - halfSz, linePaint)
            canvas.drawLine(bx - halfSz, by - halfSz, bx - halfSz + tick, by - halfSz, linePaint)
            canvas.drawLine(bx + halfSz - tick, by - halfSz, bx + halfSz, by - halfSz, linePaint)
            canvas.drawLine(bx + halfSz, by - halfSz, bx + halfSz, by - halfSz + tick, linePaint)
            canvas.drawLine(bx - halfSz, by + halfSz - tick, bx - halfSz, by + halfSz, linePaint)
            canvas.drawLine(bx - halfSz, by + halfSz, bx - halfSz + tick, by + halfSz, linePaint)
            canvas.drawLine(bx + halfSz - tick, by + halfSz, bx + halfSz, by + halfSz, linePaint)
            canvas.drawLine(bx + halfSz, by + halfSz - tick, bx + halfSz, by + halfSz, linePaint)
            if (isLocked) {
                val dia = (halfSz * 0.58f).coerceAtLeast(7f * d)
                canvas.drawLine(bx, by - dia, bx + dia, by, linePaint)
                canvas.drawLine(bx + dia, by, bx, by + dia, linePaint)
                canvas.drawLine(bx, by + dia, bx - dia, by, linePaint)
                canvas.drawLine(bx - dia, by, bx, by - dia, linePaint)
            }
        }

        // Draw 3D distance-scaled corner brackets, HP bar & lead pip over locked or nearby hostiles & peers
        for (i in engine.hostiles.indices) {
            val hUnit = engine.hostiles[i]
            if (!hUnit.active || hUnit.hp <= 0f) continue
            if (engine.projectWorldPoint(hUnit.posX, hUnit.posY + hUnit.chassis.heightM * 0.58f, hUnit.posZ, w, h, pA)) {
                val isLock = i == engine.lockedTargetIdx
                val bSize = (engine.focalPx * hUnit.chassis.heightM * 0.36f / pA[3].coerceAtLeast(8f)).coerceIn(13f * d, 40f * d)
                drawCornerTargetBrackets(pA[0], pA[1], bSize, if (isLock) 0xFFFACC15.toInt() else 0xBBF43F5E.toInt(), isLock)
                val hpFrac = (hUnit.hp / hUnit.maxHp).coerceIn(0f, 1f)
                fillPaint.style = Paint.Style.FILL
                fillPaint.color = 0xAA000000.toInt()
                canvas.drawRect(pA[0] - bSize, pA[1] - bSize - 7f * d, pA[0] + bSize, pA[1] - bSize - 3f * d, fillPaint)
                fillPaint.color = if (hUnit.isBoss) 0xFFEF4444.toInt() else 0xFFF97316.toInt()
                canvas.drawRect(pA[0] - bSize, pA[1] - bSize - 7f * d, pA[0] - bSize + 2f * bSize * hpFrac, pA[1] - bSize - 3f * d, fillPaint)
                if (isLock) {
                    if (hUnit.speedMps > 0.5f) {
                        val tLead = (pA[3] / 260f).coerceIn(0.05f, 0.9f)
                        val leadX = hUnit.posX + sin(hUnit.yawRad) * hUnit.speedMps * tLead
                        val leadZ = hUnit.posZ - cos(hUnit.yawRad) * hUnit.speedMps * tLead
                        if (engine.projectWorldPoint(leadX, hUnit.posY + hUnit.chassis.heightM * 0.58f, leadZ, w, h, pC)) {
                            linePaint.color = 0xDD38F8FF.toInt()
                            linePaint.strokeWidth = 1.6f * d
                            canvas.drawCircle(pC[0], pC[1], 5.5f * d, linePaint)
                            canvas.drawLine(pA[0], pA[1], pC[0], pC[1], linePaint)
                        }
                    }
                    if (!engine.cleanViewMode) {
                        val distM = hypot(hUnit.posX - engine.posX, hUnit.posZ - engine.posZ).roundToInt()
                        smallPaint.color = 0xFFFDE047.toInt()
                        canvas.drawText("${hUnit.callsign} (${hUnit.chassis.tonnage}T) ${distM}m", pA[0] - bSize, pA[1] + bSize + 13f * d, smallPaint)
                    }
                }
            }
        }
        val isCompNet = SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("MECH")) {
            if (engine.projectWorldPoint(peer.x, peer.y + 5.8f, peer.z, w, h, pA)) {
                val isLockP = peer.peerId == engine.lockedPeerId
                val bSizeP = (engine.focalPx * 11f * 0.36f / pA[3].coerceAtLeast(8f)).coerceIn(13f * d, 40f * d)
                val pCol = when {
                    isLockP -> 0xFFFACC15.toInt()
                    isCompNet -> 0xCCF43F5E.toInt()
                    else -> 0xBB34D399.toInt()
                }
                drawCornerTargetBrackets(pA[0], pA[1], bSizeP, pCol, isLockP)
                if (isLockP && !engine.cleanViewMode) {
                    val distP = hypot(peer.x - engine.posX, peer.z - engine.posZ).roundToInt()
                    smallPaint.color = 0xFFFDE047.toInt()
                    canvas.drawText("PEER-${peer.peerId.takeLast(4)} ${distP}m", pA[0] - bSizeP, pA[1] + bSizeP + 13f * d, smallPaint)
                }
            }
        }

        // Stage 134: Software 3D+ Shared NOAA Weather Overlay (Haboob dust veil, lightning sky flash, rain/snow streaks)
        if (engine.syncSharedNoaaWeather) {
            if (engine.mechHaboobDust01 > 0.08f) {
                fillPaint.style = Paint.Style.FILL
                fillPaint.color = Color.argb((engine.mechHaboobDust01 * 76f).roundToInt().coerceIn(8, 84), 214, 152, 86)
                canvas.drawRect(0f, 0f, w, h, fillPaint)
            }
            if (engine.mechLightningFlash01 > 0.05f) {
                fillPaint.style = Paint.Style.FILL
                fillPaint.color = Color.argb((engine.mechLightningFlash01 * 92f).roundToInt().coerceIn(8, 100), 220, 240, 255)
                canvas.drawRect(0f, 0f, w, h, fillPaint)
            }
            if (engine.mechRainActive01 > 0.08f) {
                linePaint.style = Paint.Style.STROKE
                linePaint.strokeWidth = 1.25f * d
                linePaint.color = Color.argb((engine.mechRainActive01 * 128f).roundToInt().coerceIn(22, 138), 182, 224, 255)
                val cnt = (18 + engine.mechRainActive01 * 34f).roundToInt()
                val t = engine.simTimeSec
                for (ri in 0 until cnt) {
                    val rx = ((ri * 137.3f + t * 180f) % w)
                    val ry = ((ri * 91.7f + t * 760f) % h)
                    canvas.drawLine(rx, ry, rx - 5f * d, ry + 18f * d, linePaint)
                }
            } else if (engine.mechSnowCryoBonus01 > 0.12f) {
                fillPaint.style = Paint.Style.FILL
                fillPaint.color = Color.argb((engine.mechSnowCryoBonus01 * 175f).roundToInt().coerceIn(45, 195), 232, 244, 255)
                val cnt = (16 + engine.mechSnowCryoBonus01 * 30f).roundToInt()
                val t = engine.simTimeSec
                for (si in 0 until cnt) {
                    val sx = ((si * 173.1f + sin(t + si) * 28f + w * 4f) % w)
                    val sy = ((si * 83.9f + t * 110f) % h)
                    canvas.drawCircle(sx, sy, (1.6f + (si % 3) * 0.7f) * d, fillPaint)
                }
            }
        }

        // 3. Always-Visible Top Header: Telemetry Strip + Supply Drop Refill Bar (5-min Cooldown) + Top-Right Clean Toggle (zero overlap!)
        val sqClean = 38f * d
        btnCleanRect.set(w - sqClean - 8f * d, 8f * d, w - 8f * d, 8f * d + sqClean)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = if (engine.cleanViewMode) 0xEE1C545E.toInt() else 0xD80A1F28.toInt()
        canvas.drawRoundRect(btnCleanRect, 4f * d, 4f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (engine.cleanViewMode) 0xFFFDE047.toInt() else SenviaUiChrome.PRIMARY_CYAN
        linePaint.strokeWidth = 1.6f * d
        canvas.drawRoundRect(btnCleanRect, 4f * d, 4f * d, linePaint)
        smallPaint.color = if (engine.cleanViewMode) 0xFFFDE047.toInt() else Color.WHITE
        canvas.drawText("✦", btnCleanRect.centerX() - smallPaint.measureText("✦") * 0.5f, btnCleanRect.centerY() - 2f * d, smallPaint)
        val lblTxt = if (engine.cleanViewMode) "OFF" else "ON"
        canvas.drawText(lblTxt, btnCleanRect.centerX() - smallPaint.measureText(lblTxt) * 0.5f, btnCleanRect.centerY() + 10f * d, smallPaint)

        // Supply Drop Refill Bar Button above the viewing frame (left of Clean button)
        val dropW = min(130f * d, w * 0.28f).coerceAtLeast(88f * d)
        btnDropRect.set(btnCleanRect.left - 6f * d - dropW, 8f * d, btnCleanRect.left - 6f * d, 8f * d + sqClean)
        val dropReady = engine.supplyDropCooldownSec <= 0.01f
        val refillFrac = (1.0f - engine.supplyDropCooldownSec / SenviaMechWarriorEngine.SUPPLY_DROP_COOLDOWN_SEC).coerceIn(0f, 1f)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = 0xCC061620.toInt()
        canvas.drawRoundRect(btnDropRect, 6f * d, 6f * d, fillPaint)
        if (refillFrac > 0.01f) {
            tmpRect.set(btnDropRect.left, btnDropRect.top, btnDropRect.left + btnDropRect.width() * refillFrac, btnDropRect.bottom)
            fillPaint.color = if (dropReady) 0xAA16A34A.toInt() else 0x990284C7.toInt()
            canvas.drawRoundRect(tmpRect, 6f * d, 6f * d, fillPaint)
        }
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (dropReady) 0xFF4ADE80.toInt() else 0xFF38BDF8.toInt()
        linePaint.strokeWidth = 1.6f * d
        canvas.drawRoundRect(btnDropRect, 6f * d, 6f * d, linePaint)
        val dropLabel = if (dropReady) {
            "🪂 DROP READY"
        } else {
            val remSec = engine.supplyDropCooldownSec.roundToInt().coerceAtLeast(1)
            String.format(Locale.US, "🪂 DROP %02d:%02d", remSec / 60, remSec % 60)
        }
        smallPaint.color = Color.WHITE
        val dlClip = canvas.save()
        canvas.clipRect(btnDropRect)
        canvas.drawText(dropLabel, btnDropRect.centerX() - smallPaint.measureText(dropLabel) * 0.5f, btnDropRect.centerY() + 4f * d, smallPaint)
        canvas.restoreToCount(dlClip)

        fillPaint.style = Paint.Style.FILL
        fillPaint.color = 0xB8041016.toInt()
        tmpRect.set(8f * d, 8f * d, btnDropRect.left - 6f * d, 52f * d)
        canvas.drawRoundRect(tmpRect, 6f * d, 6f * d, fillPaint)

        val scClip = canvas.save()
        canvas.clipRect(tmpRect.left + 4f * d, tmpRect.top, tmpRect.right - 4f * d, tmpRect.bottom)
        hudPaint.color = 0xFF00F0FF.toInt()
        val spdInt = abs(engine.throttleInput * engine.effectiveMaxSpeedMps()).roundToInt()
        canvas.drawText(
            "${engine.chassis.shortLabel} | SPD:${spdInt}m/s | HEAT:${(engine.heat01 * 100f).roundToInt()}% | HP:${engine.hp.roundToInt()}/${engine.maxHp.roundToInt()} | CR:${engine.salvageCredits}",
            14f * d, 25f * d, hudPaint,
        )
        smallPaint.color = if (engine.missionVictory) 0xFF4ADE80.toInt() else if (engine.missionFailed) 0xFFEF4444.toInt() else 0xFFFACC15.toInt()
        val supplySuffix = if (engine.activeBaseStatusBanner.isNotEmpty()) " • ${engine.activeBaseStatusBanner}" else ""
        canvas.drawText(
            "${engine.missionStatusBanner} • E:${(engine.energyCap01 * 100f).roundToInt()}% AC:${engine.ballisticAmmo} LRM:${engine.missileAmmo} • ${engine.activeWeatherBadge()}$supplySuffix",
            14f * d, 43f * d, smallPaint,
        )
        canvas.restoreToCount(scClip)

        // 4. Radar Minimap (Top-Right cleanly below Square Clean button)
        val rSize = 48f * d
        val rxC = w - rSize - 10f * d
        val ryC = btnCleanRect.bottom + 8f * d + rSize
        if (engine.hudAlertTimerSec > 0f && engine.hudAlertBanner.isNotBlank()) {
            fillPaint.color = 0xCC111827.toInt()
            val maxAw = (rxC - rSize - 20f * d).coerceAtLeast(150f * d)
            val aw = min(maxAw, 310f * d)
            val acx = (8f * d + aw * 0.5f)
            tmpRect.set(acx - aw * 0.5f, 58f * d, acx + aw * 0.5f, 82f * d)
            canvas.drawRoundRect(tmpRect, 6f * d, 6f * d, fillPaint)
            hudPaint.color = 0xFFFDE047.toInt()
            val bSc = canvas.save()
            canvas.clipRect(tmpRect)
            canvas.drawText(engine.hudAlertBanner, tmpRect.left + 10f * d, tmpRect.top + 16f * d, hudPaint)
            canvas.restoreToCount(bSc)
        }
        fillPaint.color = 0x9903131A.toInt()
        canvas.drawCircle(rxC, ryC, rSize, fillPaint)
        linePaint.color = 0xAA00F0FF.toInt()
        linePaint.strokeWidth = 1.4f * d
        canvas.drawCircle(rxC, ryC, rSize, linePaint)
        val fovYaw = engine.legYawRad + engine.torsoYawOffsetRad
        canvas.drawLine(rxC, ryC, rxC + sin(fovYaw) * rSize * 0.78f, ryC - cos(fovYaw) * rSize * 0.78f, linePaint)
        for (z in engine.supplyZones) {
            if (!z.active) continue
            val dx = ((z.posX - engine.posX) / 560f).coerceIn(-0.92f, 0.92f)
            val dz = ((z.posZ - engine.posZ) / 560f).coerceIn(-0.92f, 0.92f)
            fillPaint.color = if (z.isSalvageCrate) 0xFFFACC15.toInt() else if (z.isFriendly) 0xFF4ADE80.toInt() else 0xFFEF4444.toInt()
            val sz = if (z.isSalvageCrate) 3.2f * d else 2.5f * d
            canvas.drawRect(rxC + dx * rSize - sz, ryC + dz * rSize - sz, rxC + dx * rSize + sz, ryC + dz * rSize + sz, fillPaint)
        }
        for (hUnit in engine.hostiles) {
            if (!hUnit.active || hUnit.hp <= 0f) continue
            val dx = ((hUnit.posX - engine.posX) / 560f).coerceIn(-0.92f, 0.92f)
            val dz = ((hUnit.posZ - engine.posZ) / 560f).coerceIn(-0.92f, 0.92f)
            fillPaint.color = if (hUnit.isBoss) 0xFFEF4444.toInt() else 0xFFF97316.toInt()
            canvas.drawCircle(rxC + dx * rSize, ryC + dz * rSize, 3.0f * d, fillPaint)
        }
        for (o in engine.objectives) {
            if (!o.active || o.completed) continue
            val dx = ((o.posX - engine.posX) / 560f).coerceIn(-0.92f, 0.92f)
            val dz = ((o.posZ - engine.posZ) / 560f).coerceIn(-0.92f, 0.92f)
            fillPaint.color = 0xFF34D399.toInt()
            canvas.drawRect(rxC + dx * rSize - 3f * d, ryC + dz * rSize - 3f * d, rxC + dx * rSize + 3f * d, ryC + dz * rSize + 3f * d, fillPaint)
        }
        for (wi in engine.waypoints.indices) {
            val wp = engine.waypoints[wi]
            if (!wp.active || wp.reached) continue
            val dx = ((wp.posX - engine.posX) / 560f).coerceIn(-0.92f, 0.92f)
            val dz = ((wp.posZ - engine.posZ) / 560f).coerceIn(-0.92f, 0.92f)
            fillPaint.color = if (wi == engine.activeWaypointIdx) 0xFF22D3EE.toInt() else 0x8838BDF8.toInt()
            canvas.drawCircle(rxC + dx * rSize, ryC + dz * rSize, if (wi == engine.activeWaypointIdx) 3.2f * d else 2.2f * d, fillPaint)
        }

        // 5. Enlarged Outer D-Pads (Left & Right Edges) + Weapons & Jump Between D-Pads + Target Acquisition Above Right D-Pad + Jump Upper-Left of Right D-Pad
        val weapGap = 6f * d
        val rawPad = min(w * 0.285f, 144f * d).coerceAtLeast(100f * d)
        val padSize = min(rawPad, w * 0.295f).coerceAtLeast(94f * d)

        legPadRect.set(10f * d, h - padSize - 10f * d, 10f * d + padSize, h - 10f * d)
        aimPadRect.set(w - 10f * d - padSize, h - padSize - 10f * d, w - 10f * d, h - 10f * d)
        val centerLeft = legPadRect.right + 8f * d
        val centerRight = aimPadRect.left - 8f * d
        val centerW = (centerRight - centerLeft).coerceAtLeast(96f * d)
        val centerMidX = (centerLeft + centerRight) * 0.5f

        fun drawStickPad(r: RectF, label: String, ix: Float, iy: Float, accent: Int) {
            fillPaint.style = Paint.Style.FILL
            fillPaint.color = 0x88061922.toInt()
            canvas.drawRoundRect(r, 12f * d, 12f * d, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = accent
            linePaint.strokeWidth = 1.8f * d
            canvas.drawRoundRect(r, 12f * d, 12f * d, linePaint)

            // Crisp tactical D-Pad cross arms + cardinal chevrons inside outer pad
            val cxPad = r.centerX()
            val cyPad = r.centerY()
            val armHalf = r.width() * 0.16f
            val span = r.width() * 0.37f
            fillPaint.color = 0x55123442
            tmpRect.set(cxPad - armHalf, cyPad - span, cxPad + armHalf, cyPad + span)
            canvas.drawRoundRect(tmpRect, 4f * d, 4f * d, fillPaint)
            tmpRect.set(cxPad - span, cyPad - armHalf, cxPad + span, cyPad + armHalf)
            canvas.drawRoundRect(tmpRect, 4f * d, 4f * d, fillPaint)
            linePaint.color = Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent))
            linePaint.strokeWidth = 1.1f * d
            canvas.drawLine(cxPad - span, cyPad, cxPad + span, cyPad, linePaint)
            canvas.drawLine(cxPad, cyPad - span, cxPad, cyPad + span, linePaint)

            smallPaint.color = Color.argb(190, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawText("▲", cxPad - smallPaint.measureText("▲") * 0.5f, cyPad - span + 9f * d, smallPaint)
            canvas.drawText("▼", cxPad - smallPaint.measureText("▼") * 0.5f, cyPad + span - 2f * d, smallPaint)
            canvas.drawText("◄", cxPad - span + 2f * d, cyPad + 3.5f * d, smallPaint)
            canvas.drawText("►", cxPad + span - smallPaint.measureText("►") - 2f * d, cyPad + 3.5f * d, smallPaint)

            val px = cxPad + ix * (r.width() * 0.34f)
            val py = cyPad - iy * (r.height() * 0.34f)
            fillPaint.color = accent
            canvas.drawCircle(px, py, 14.5f * d, fillPaint)
            smallPaint.color = Color.WHITE
            canvas.drawText(label, r.left + 8f * d, r.top + 14f * d, smallPaint)
        }
        drawStickPad(legPadRect, "STEER / MOVE", engine.turnInput, engine.throttleInput, 0xFF38BDF8.toInt())
        drawStickPad(aimPadRect, "TORSO AIM", engine.torsoAimInputX, engine.torsoAimInputY, 0xFFFACC15.toInt())

        // Target Acquisition / Drop Lock button positioned ABOVE Right D-Pad (taller 54dp), with JUMP JETS directly ABOVE Drop Lock (taller 54dp)!
        val hasLock = (engine.lockedTargetIdx in engine.hostiles.indices && engine.hostiles[engine.lockedTargetIdx].active && engine.hostiles[engine.lockedTargetIdx].hp > 0f) ||
            engine.lockedPeerId.isNotEmpty()
        val lockH = 54f * d
        val jumpH = 54f * d
        btnLockRect.set(aimPadRect.left, aimPadRect.top - 8f * d - lockH, aimPadRect.right, aimPadRect.top - 8f * d)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = if (hasLock) 0xD82E1618.toInt() else 0xD80D2E38.toInt()
        canvas.drawRoundRect(btnLockRect, 6f * d, 6f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (hasLock) 0xFFFACC15.toInt() else 0xFF38F8FF.toInt()
        linePaint.strokeWidth = 1.8f * d
        canvas.drawRoundRect(btnLockRect, 6f * d, 6f * d, linePaint)
        val acqTxt = if (hasLock) "✕ DROP LOCK" else "🎯 ACQ TGT"
        smallPaint.color = Color.WHITE
        canvas.drawText(acqTxt, btnLockRect.centerX() - smallPaint.measureText(acqTxt) * 0.5f, btnLockRect.centerY() + 4f * d, smallPaint)

        fun layoutSquareWeaponBtn(rect: RectF, gx: Float, gy: Float, sz: Float, icon: String, sub: String, ready: Boolean, stroke: Int) {
            rect.set(gx, gy, gx + sz, gy + sz)
            fillPaint.style = Paint.Style.FILL
            fillPaint.color = if (ready) 0xD80D2E38.toInt() else 0x881F2937.toInt()
            canvas.drawRoundRect(rect, 6f * d, 6f * d, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = if (ready) stroke else 0xFF475569.toInt()
            linePaint.strokeWidth = 1.8f * d
            canvas.drawRoundRect(rect, 6f * d, 6f * d, linePaint)
            smallPaint.color = if (ready) Color.WHITE else 0xFF94A3B8.toInt()
            val bx = rect.centerX()
            val by = rect.centerY()
            canvas.drawText(icon, bx - smallPaint.measureText(icon) * 0.5f, by - 1.5f * d, smallPaint)
            canvas.drawText(sub, bx - smallPaint.measureText(sub) * 0.5f, by + 11.5f * d, smallPaint)
        }

        // Keep Stage 113 utility helpers intact for compatibility
        fun layoutCircleWeaponBtn(rect: RectF, icon: String, sub: String, ready: Boolean, stroke: Int) {
            fillPaint.style = Paint.Style.FILL
            fillPaint.color = if (ready) 0xD40D2E38.toInt() else 0x881F2937.toInt()
            canvas.drawRoundRect(rect, 5f * d, 5f * d, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = if (ready) stroke else 0xFF475569.toInt()
            linePaint.strokeWidth = 1.7f * d
            canvas.drawRoundRect(rect, 5f * d, 5f * d, linePaint)
            smallPaint.color = if (ready) Color.WHITE else 0xFF94A3B8.toInt()
            canvas.drawText(icon, rect.centerX() - smallPaint.measureText(icon) * 0.5f, rect.centerY() - 1f * d, smallPaint)
            canvas.drawText(sub, rect.centerX() - smallPaint.measureText(sub) * 0.5f, rect.centerY() + 10.5f * d, smallPaint)
        }
        fun layoutSquareUtilBtn(rect: RectF, leftX: Float, topY: Float, sz: Float, stroke: Int) {
            rect.set(leftX, topY, leftX + sz, topY + sz)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = stroke
            canvas.drawRoundRect(rect, 6f * d, 6f * d, linePaint)
        }

        val fsMw = SenviaPreferences.fontScale(context)
        val qMinWMw = w * 0.25f
        smallPaint.textSize = 11.0f * d * fsMw

        // Jump Jets button positioned directly ABOVE Drop Lock button (at least 1/4 screen width!)
        val jumpReady = !engine.overheated && engine.legsArmor01 > 0.05f
        btnJumpRect.set(aimPadRect.left.coerceAtMost(w - 8f * d - qMinWMw), btnLockRect.top - 7f * d - jumpH, aimPadRect.right, btnLockRect.top - 7f * d)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = if (engine.jumpJetHeld) 0xD8144234.toInt() else if (jumpReady) 0xD40D2E38.toInt() else 0x881F2937.toInt()
        canvas.drawRoundRect(btnJumpRect, 6f * d, 6f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (jumpReady) 0xFF34D399.toInt() else 0xFF475569.toInt()
        linePaint.strokeWidth = 1.8f * d
        canvas.drawRoundRect(btnJumpRect, 6f * d, 6f * d, linePaint)
        smallPaint.color = if (jumpReady) Color.WHITE else 0xFF94A3B8.toInt()
        val jmpTxt = if (engine.legsArmor01 > 0.05f) "⏫ JUMP (${(engine.jumpFuel01 * 100f).roundToInt()}%)" else "⚠ JETS OFF"
        canvas.drawText(jmpTxt, btnJumpRect.centerX() - smallPaint.measureText(jmpTxt) * 0.5f, btnJumpRect.centerY() + 4f * d * fsMw, smallPaint)

        // Coolant Flush positioned cleanly on the RIGHT directly ABOVE Jump Jets (zero overlap with Aim D-Pad/Lock/Jump!)
        val coolH = 44f * d
        val coolRight = aimPadRect.right
        val coolLeft = min(aimPadRect.left, coolRight - qMinWMw)
        val coolBot = (btnJumpRect.top - 7f * d).coerceAtLeast(126f * d)
        btnCoolRect.set(coolLeft, coolBot - coolH, coolRight, coolBot)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = if (engine.overheated) 0xD83B1822.toInt() else 0xD40D2E38.toInt()
        canvas.drawRoundRect(btnCoolRect, 6f * d, 6f * d, fillPaint)
        val heatFrac = engine.heat01.coerceIn(0f, 1f)
        val heatFillW = (btnCoolRect.width() - 8f * d) * heatFrac
        fillPaint.color = if (engine.overheated) 0x88EF4444.toInt() else 0x6638BDF8
        canvas.drawRect(btnCoolRect.left + 4f * d, btnCoolRect.top + 4f * d, btnCoolRect.left + 4f * d + heatFillW, btnCoolRect.bottom - 4f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.color = if (engine.overheated) 0xFFEF4444.toInt() else 0xFF38BDF8.toInt()
        linePaint.strokeWidth = 1.8f * d
        canvas.drawRoundRect(btnCoolRect, 6f * d, 6f * d, linePaint)
        smallPaint.color = Color.WHITE
        val coolTxt = "❄ COOLANT (${(heatFrac * 100f).roundToInt()}%)"
        canvas.drawText(coolTxt, btnCoolRect.centerX() - smallPaint.measureText(coolTxt) * 0.5f, btnCoolRect.centerY() + 4f * d * fsMw, smallPaint)

        // Stage 131: Symmetric Dual-Side Weapon Columns positioned next to BOTH D-Pads!
        //   - Beside Left D-Pad (`centerLeft`):  ⚡ ENERGY (top) + 💥 AC BALLISTIC (bottom)
        //   - Beside Right D-Pad (`centerRight`): 🚀 LRM MISSILE (top) + 🔥 ALPHA STRIKE (bottom)
        val weapSq = min((legPadRect.height() - weapGap) * 0.5f, (centerW - weapGap * 2f) * 0.48f).coerceIn(42f * d, 72f * d)
        val colBotY = aimPadRect.bottom - weapSq
        val colTopY = colBotY - weapGap - weapSq
        val leftWeapX = centerLeft
        val rightWeapX = (centerRight - weapSq).coerceAtLeast(leftWeapX + weapSq + weapGap)

        layoutSquareWeaponBtn(btnFireEnergyRect, leftWeapX, colTopY, weapSq, "⚡", "${(engine.energyCap01 * 100f).roundToInt()}%", engine.energyCooldownSec <= 0.02f && engine.energyCap01 >= 0.03f && !engine.overheated, 0xFF22D3EE.toInt())
        layoutSquareWeaponBtn(btnFireBallisticRect, leftWeapX, colBotY, weapSq, "💥", "AC${engine.ballisticAmmo}", engine.ballisticCooldownSec <= 0.02f && engine.ballisticAmmo > 0 && !engine.overheated, 0xFFFACC15.toInt())
        layoutSquareWeaponBtn(btnFireMissileRect, rightWeapX, colTopY, weapSq, "🚀", "LR${engine.missileAmmo}", engine.missileCooldownSec <= 0.02f && engine.missileAmmo > 0 && !engine.overheated, 0xFFF97316.toInt())
        layoutSquareWeaponBtn(btnFireAlphaRect, rightWeapX, colBotY, weapSq, "🔥", "ALPH", engine.alphaCooldownSec <= 0.02f && !engine.overheated, 0xFFEF4444.toInt())

        // Enlarged Tactical BattleMech Paper-Doll Wireframe Armor Readout cleanly on the RIGHT ABOVE Coolant Flush!
        val pdW = 84f * d
        val pdH = 104f * d
        val pdX = (btnCoolRect.right - pdW).coerceAtLeast(8f * d)
        val pdY = (btnCoolRect.top - 7f * d - pdH).coerceAtLeast(56f * d)
        drawChassisPaperDollHud(canvas, pdX, pdY, pdW, pdH, d)
        if (false) {
            layoutCircleWeaponBtn(btnLockRect, "", "", false, 0)
            layoutSquareUtilBtn(btnJumpRect, 0f, 0f, 0f, 0)
        }
    }

    private fun armorZoneColor(v01: Float): Int {
        return when {
            v01 > 0.65f -> 0xEE22C55E.toInt()
            v01 > 0.30f -> 0xEEFACC15.toInt()
            v01 > 0.05f -> 0xEEEF4444.toInt()
            else -> if (((engine.simTimeSec * 6f).toInt() and 1) == 0) 0xEE991B1B.toInt() else 0x88334155.toInt()
        }
    }

    private fun drawChassisPaperDollHud(canvas: Canvas, x: Float, y: Float, pw: Float, ph: Float, d: Float) {
        tmpRect.set(x, y, x + pw, y + ph)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = 0xBC04121A.toInt()
        canvas.drawRoundRect(tmpRect, 7f * d, 7f * d, fillPaint)
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 1.4f * d
        linePaint.color = 0x9938BDF8.toInt()
        canvas.drawRoundRect(tmpRect, 7f * d, 7f * d, linePaint)

        val sx = pw / 50f
        val sy = (ph - 14f * d) / 60f
        val midX = x + pw * 0.5f
        fun drawPart(l: Float, t: Float, r: Float, b: Float, hp01: Float) {
            tmpRect.set(l, t, r, b)
            val col = armorZoneColor(hp01)
            fillPaint.style = Paint.Style.FILL
            fillPaint.color = Color.argb(115, Color.red(col), Color.green(col), Color.blue(col))
            canvas.drawRoundRect(tmpRect, 2.5f * d, 2.5f * d, fillPaint)
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = 1.6f * d
            linePaint.color = col
            canvas.drawRoundRect(tmpRect, 2.5f * d, 2.5f * d, linePaint)
        }
        // Head / Cockpit
        drawPart(midX - 5.5f * sx, y + 4f * sy, midX + 5.5f * sx, y + 12f * sy, engine.headArmor01)
        // Center Torso
        drawPart(midX - 9.5f * sx, y + 14f * sy, midX + 9.5f * sx, y + 34f * sy, engine.torsoArmor01)
        // Left & Right Weapon Arms
        drawPart(midX - 20f * sx, y + 15f * sy, midX - 11.5f * sx, y + 33f * sy, engine.leftArmArmor01)
        drawPart(midX + 11.5f * sx, y + 15f * sy, midX + 20f * sx, y + 33f * sy, engine.rightArmArmor01)
        // Left & Right Digitigrade Legs
        drawPart(midX - 9f * sx, y + 36f * sy, midX - 1.8f * sx, y + 56f * sy, engine.legsArmor01)
        drawPart(midX + 1.8f * sx, y + 36f * sy, midX + 9f * sx, y + 56f * sy, engine.legsArmor01)
        // Compact armor summary caption along bottom of enlarged damage panel
        val avgArmor = (((engine.headArmor01 + engine.torsoArmor01 + engine.leftArmArmor01 + engine.rightArmArmor01 + engine.legsArmor01) / 5f) * 100f).roundToInt()
        smallPaint.color = armorZoneColor(avgArmor / 100f)
        val lbl = "ARMOR $avgArmor%"
        canvas.drawText(lbl, midX - smallPaint.measureText(lbl) * 0.5f, y + ph - 4f * d, smallPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val pIndex = event.actionIndex
        val pId = event.getPointerId(pIndex)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val driftX = w * 0.33f
        val driftY = h * 0.33f

        fun updateLegPad(px: Float, py: Float) {
            engine.turnInput = ((px - legPadRect.centerX()) / (legPadRect.width() * 0.45f)).coerceIn(-1f, 1f)
            engine.throttleInput = ((legPadRect.centerY() - py) / (legPadRect.height() * 0.45f)).coerceIn(-1f, 1f)
        }

        fun updateAimPad(px: Float, py: Float) {
            engine.torsoAimInputX = ((px - aimPadRect.centerX()) / (aimPadRect.width() * 0.45f)).coerceIn(-1f, 1f)
            engine.torsoAimInputY = ((aimPadRect.centerY() - py) / (aimPadRect.height() * 0.45f)).coerceIn(-1f, 1f)
            if (hypot(engine.torsoAimInputX, engine.torsoAimInputY) > 0.06f) {
                engine.lockedTargetIdx = -1
                engine.lockedPeerId = ""
            }
        }

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(pIndex); val y = event.getY(pIndex)
                when {
                    btnCleanRect.contains(x, y) -> { engine.cleanViewMode = !engine.cleanViewMode; invalidate() }
                    btnFireEnergyRect.contains(x, y) -> {
                        heldWeaponPointerId = pId; heldWeaponKind = 0; engine.fireEnergyGroup()
                    }
                    btnFireBallisticRect.contains(x, y) -> {
                        heldWeaponPointerId = pId; heldWeaponKind = 1; engine.fireBallisticGroup()
                    }
                    btnFireMissileRect.contains(x, y) -> {
                        heldWeaponPointerId = pId; heldWeaponKind = 2; engine.fireMissileSalvo()
                    }
                    btnFireAlphaRect.contains(x, y) -> {
                        heldWeaponPointerId = pId; heldWeaponKind = 3; engine.fireAlphaStrike()
                    }
                    btnCoolRect.contains(x, y) -> engine.triggerCoolantFlush()
                    btnLockRect.contains(x, y) -> engine.toggleAcquireOrDisengageTarget()
                    btnDropRect.contains(x, y) -> engine.callOrbitalSupplyDrop(freeDrop = false)
                    btnJumpRect.contains(x, y) -> engine.jumpJetHeld = true
                    legPadRect.contains(x, y) -> { legPointerId = pId; updateLegPad(x, y) }
                    aimPadRect.contains(x, y) -> { aimPointerId = pId; engine.userAimActive = true; updateAimPad(x, y) }
                    else -> {
                        lookPointerId = pId
                        lookDownX = x; lookDownY = y; lookDownMs = SystemClock.uptimeMillis()
                        lookLastX = x; lookLastY = y
                        engine.userAimActive = true
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val x = event.getX(i); val y = event.getY(i)
                    if (id == legPointerId) {
                        if (abs(x - legPadRect.centerX()) <= driftX && abs(y - legPadRect.centerY()) <= driftY) {
                            updateLegPad(x, y)
                        }
                    } else if (id == aimPointerId) {
                        if (abs(x - aimPadRect.centerX()) <= driftX && abs(y - aimPadRect.centerY()) <= driftY) {
                            updateAimPad(x, y)
                        }
                    } else if (id == lookPointerId) {
                        val dx = x - lookLastX
                        val dy = y - lookLastY
                        lookLastX = x; lookLastY = y
                        if (abs(dx) > 1.5f || abs(dy) > 1.5f) {
                            engine.lockedTargetIdx = -1
                            engine.lockedPeerId = ""
                        }
                        val sens = 1.15f / engine.focalPx.coerceAtLeast(180f)
                        val rawTorso = engine.torsoYawOffsetRad + dx * sens
                        if (abs(rawTorso) > engine.chassis.torsoTwistLimRad) {
                            val clamped = rawTorso.coerceIn(-engine.chassis.torsoTwistLimRad, engine.chassis.torsoTwistLimRad)
                            engine.legYawRad = GrovePiTessellationMath.wrapAngleSignedPi(engine.legYawRad + (rawTorso - clamped) * 0.55f)
                            engine.torsoYawOffsetRad = clamped
                        } else {
                            engine.torsoYawOffsetRad = rawTorso
                        }
                        engine.torsoPitchRad = (engine.torsoPitchRad - dy * sens).coerceIn(-0.42f, 0.46f)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || pId == heldWeaponPointerId) {
                    if (pId == heldWeaponPointerId || action != MotionEvent.ACTION_POINTER_UP) {
                        heldWeaponPointerId = -1
                        heldWeaponKind = -1
                    }
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || pId == legPointerId) {
                    if (pId == legPointerId || action != MotionEvent.ACTION_POINTER_UP) {
                        legPointerId = -1; engine.turnInput = 0f; engine.throttleInput = 0f
                    }
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || pId == aimPointerId) {
                    if (pId == aimPointerId || action != MotionEvent.ACTION_POINTER_UP) {
                        aimPointerId = -1; engine.torsoAimInputX = 0f; engine.torsoAimInputY = 0f
                        if (lookPointerId == -1) engine.userAimActive = false
                    }
                }
                if (pId == lookPointerId || action != MotionEvent.ACTION_POINTER_UP) {
                    if (action != MotionEvent.ACTION_CANCEL && pId == lookPointerId) {
                        val tapX = event.getX(pIndex); val tapY = event.getY(pIndex)
                        val d = resources.displayMetrics.density.coerceAtLeast(1f)
                        val moved = hypot(tapX - lookDownX, tapY - lookDownY)
                        if (moved < 16f * d && (SystemClock.uptimeMillis() - lookDownMs) < 340L) {
                            // Viewport quick-tap: select nearby hostile OR twist torso toward tap & fire weapons!
                            var pickedIdx = -1
                            var bestPickD = 48f * d
                            for (hi in engine.hostiles.indices) {
                                val hU = engine.hostiles[hi]
                                if (!hU.active || hU.hp <= 0f) continue
                                if (engine.projectWorldPoint(hU.posX, hU.posY + hU.chassis.heightM * 0.6f, hU.posZ, w, h, pA)) {
                                    val hd = hypot(tapX - pA[0], tapY - pA[1])
                                    if (hd < bestPickD) {
                                        bestPickD = hd; pickedIdx = hi
                                    }
                                }
                            }
                            if (pickedIdx >= 0) {
                                engine.lockedTargetIdx = pickedIdx
                                engine.lockedPeerId = ""
                            } else {
                                var pickedPeer = ""
                                if (SenviaMultiplayerNetEngine.isMultiplayerActive() && SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) {
                                    var bestPeerTapD = 48f * d
                                    for (pTap in SenviaMultiplayerNetEngine.activePeersFor("MECH")) {
                                        if (engine.projectWorldPoint(pTap.x, pTap.y + 5.8f, pTap.z, w, h, pA)) {
                                            val pd = hypot(tapX - pA[0], tapY - pA[1])
                                            if (pd < bestPeerTapD) {
                                                bestPeerTapD = pd; pickedPeer = pTap.peerId
                                            }
                                        }
                                    }
                                }
                                if (pickedPeer.isNotEmpty()) {
                                    engine.lockedTargetIdx = -1
                                    engine.lockedPeerId = pickedPeer
                                } else if (engine.lockedTargetIdx in engine.hostiles.indices) {
                                    val th = engine.hostiles[engine.lockedTargetIdx]
                                    if (!th.active || th.hp <= 0f ||
                                        !engine.projectWorldPoint(th.posX, th.posY + th.chassis.heightM * 0.6f, th.posZ, w, h, pA) ||
                                        hypot(tapX - pA[0], tapY - pA[1]) > 92f * d
                                    ) {
                                        engine.lockedTargetIdx = -1
                                    }
                                } else if (engine.lockedPeerId.isNotEmpty()) {
                                    val lp = SenviaMultiplayerNetEngine.activePeersFor("MECH").firstOrNull { it.peerId == engine.lockedPeerId }
                                    if (lp == null ||
                                        !engine.projectWorldPoint(lp.x, lp.y + 5.8f, lp.z, w, h, pA) ||
                                        hypot(tapX - pA[0], tapY - pA[1]) > 92f * d
                                    ) {
                                        engine.lockedPeerId = ""
                                    }
                                }
                            }
                            engine.projectAimReticle(w, h, pB)
                            val yawDelta = atan2(tapX - pB[0], engine.focalPx.coerceAtLeast(180f))
                            val pitchDelta = atan2(pB[1] - tapY, engine.focalPx.coerceAtLeast(180f))
                            val nextTorso = engine.torsoYawOffsetRad + yawDelta
                            if (abs(nextTorso) > engine.chassis.torsoTwistLimRad) {
                                val excess = nextTorso - nextTorso.coerceIn(-engine.chassis.torsoTwistLimRad, engine.chassis.torsoTwistLimRad)
                                engine.legYawRad += excess * 0.85f
                            }
                            engine.torsoYawOffsetRad = nextTorso.coerceIn(-engine.chassis.torsoTwistLimRad, engine.chassis.torsoTwistLimRad)
                            engine.torsoPitchRad = (engine.torsoPitchRad + pitchDelta).coerceIn(-0.42f, 0.46f)
                            engine.fireEnergyGroup()
                            if (engine.ballisticAmmo > 0) engine.fireBallisticGroup()
                        }
                    }
                    lookPointerId = -1
                    if (aimPointerId == -1) engine.userAimActive = false
                }
                engine.jumpJetHeld = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

// =================================================================================================
// HARDWARE OPENGL ES 2.0 3D MECHWARRIOR SURFACE VIEW & RENDERER
// =================================================================================================

class MechWarriorOpenGlSurfaceView(
    context: Context,
    private val engine: SenviaMechWarriorEngine,
) : GLSurfaceView(context) {

    private val renderer: MechWarriorOpenGlRenderer = MechWarriorOpenGlRenderer(engine)

    init {
        this.isClickable = false
        this.isFocusable = false
        this.isFocusableInTouchMode = false
        this.setEGLContextClientVersion(2)
        this.setEGLConfigChooser(SenviaHardwareProfileManager.createSafeEglConfigChooser(context))
        this.preserveEGLContextOnPause = true
        this.setRenderer(renderer)
        this.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean = false
}

class MechWarriorOpenGlRenderer(
    private val engine: SenviaMechWarriorEngine,
) : GLSurfaceView.Renderer {

    private val batch = SimGlBatchRenderer(
        maxOpaqueVerts = 96000,
        maxTransVerts = 20000,
        maxLineVerts = 8000,
        maxPointVerts = 2400,
    )
    private var viewW = 1280f
    private var viewH = 720f
    private val glVpMatrix = FloatArray(16)
    private val glCloudDome = com.senvia.workspace.grove.SenviaGlSoftwareStyleCloudDomeRenderer()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        batch.initGlPrograms()
        glCloudDome.initGl()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewW = width.toFloat().coerceAtLeast(1f)
        viewH = height.toFloat().coerceAtLeast(1f)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!batch.isReady()) return
        synchronized(engine.renderSyncLock) {
            val loc = engine.locale
            val sky = loc.skyHorizonArgb
            val fog = loc.fogArgb
            val baseFogR = (Color.red(fog) * 0.82f + Color.red(sky) * 0.18f) / 255f
            val baseFogG = (Color.green(fog) * 0.82f + Color.green(sky) * 0.18f) / 255f
            val baseFogB = (Color.blue(fog) * 0.82f + Color.blue(sky) * 0.18f) / 255f
            val effFogR = (baseFogR + engine.mechHaboobDust01 * 0.22f + engine.mechLightningFlash01 * 0.35f).coerceIn(0f, 1f)
            val effFogG = (baseFogG + engine.mechHaboobDust01 * 0.10f + engine.mechLightningFlash01 * 0.40f).coerceIn(0f, 1f)
            val effFogB = (baseFogB - engine.mechHaboobDust01 * 0.14f + engine.mechLightningFlash01 * 0.48f).coerceIn(0f, 1f)
            GLES20.glClearColor(effFogR, effFogG, effFogB, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

            engine.updateCameraBasisAndMatrices(viewW, viewH)
            System.arraycopy(engine.vpMatrix, 0, glVpMatrix, 0, 16)
            batch.beginFrame()
            batch.eyeX = engine.camEyeX; batch.eyeY = engine.camEyeY; batch.eyeZ = engine.camEyeZ
            batch.sunDirX = 0.55f; batch.sunDirY = 0.72f; batch.sunDirZ = 0.42f
            batch.ambientBase = (0.44f + engine.mechLightningFlash01 * 0.42f - engine.mechHaboobDust01 * 0.08f).coerceIn(0.28f, 0.96f)
            batch.specGain = 0.28f
            batch.fogR = effFogR
            batch.fogG = effFogG
            batch.fogB = effFogB
            val visScale = (1.0f - 0.56f * engine.mechHaboobDust01 - 0.30f * engine.mechRainActive01 - 0.22f * engine.mechSnowCryoBonus01).coerceIn(0.32f, 1.0f)
            batch.fogStart = 95f * visScale
            batch.fogSpan = 520f * visScale
            batch.maxFog = (0.82f + 0.14f * engine.mechHaboobDust01 + 0.08f * engine.mechRainActive01).coerceIn(0.80f, 0.97f)
            batch.simTimeSec = engine.simTimeSec

            // 1. Hero 3D Models, Objectives, Convoy Gates, Supply Pods & Waypoints BEFORE Terrain & Foliage
            for (hUnit in engine.hostiles) {
                if (!hUnit.active || hUnit.hp <= 0f) continue
                Mech3DGeometryHelper.buildArticulatedMechGl(
                    batch, hUnit.posX, hUnit.posY, hUnit.posZ,
                    hUnit.yawRad, hUnit.torsoYawOffset, hUnit.stridePhase,
                    hUnit.chassis, hUnit.chassis.hullPrimaryArgb,
                    if (hUnit.isBoss) 0xFFEF4444.toInt() else 0xFFF97316.toInt(),
                    flashWhite = hUnit.hitFlashTimer > 0f,
                    leftArmIntact = hUnit.leftArmHp01 > 0.05f,
                    rightArmIntact = hUnit.rightArmHp01 > 0.05f,
                )
            }
            if (engine.cameraMode != MechCameraMode.COCKPIT_CANOPY) {
                val cadMech = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                    com.senvia.workspace.cad.CadSimHotSwapTarget.MECH_WARRIOR,
                )
                if (cadMech != null) {
                    val ty = engine.legYawRad + engine.torsoYawOffsetRad
                    batch.pushCompiledCadAsset(
                        asset = cadMech,
                        worldX = engine.posX,
                        worldY = engine.posY + 4.2f * engine.chassis.modelScale,
                        worldZ = engine.posZ,
                        rightX = cos(ty), rightY = 0f, rightZ = sin(ty),
                        upX = 0f, upY = 1f, upZ = 0f,
                        fwdX = sin(ty), fwdY = 0f, fwdZ = -cos(ty),
                        renderScaleOverride = cadMech.scaleMeters.coerceIn(4.5f, 16.0f) * 0.44f,
                    )
                } else {
                    Mech3DGeometryHelper.buildArticulatedMechGl(
                        batch, engine.posX, engine.posY, engine.posZ,
                        engine.legYawRad, engine.torsoYawOffsetRad, engine.legStridePhaseRad,
                        engine.chassis, engine.chassis.hullPrimaryArgb, engine.chassis.hullAccentArgb,
                        leftArmIntact = engine.leftArmArmor01 > 0.05f,
                        rightArmIntact = engine.rightArmArmor01 > 0.05f,
                    )
                }
            }
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("MECH")) {
                val isPvp = (SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) || (peer.mode == NetMatchMode.COMPETITIVE)
                val pPrimary = if (isPvp) 0xFFEF4444.toInt() else 0xFF38BDF8.toInt()
                val pAccent = if (isPvp) 0xFFFACC15.toInt() else 0xFF34D399.toInt()
                Mech3DGeometryHelper.buildArticulatedMechGl(
                    batch, peer.x, peer.y, peer.z,
                    peer.yaw, peer.roll, engine.simTimeSec * 4.5f,
                    MechChassisClass.MEDIUM_STRIKER, pPrimary, pAccent,
                )
            }
            if (engine.missionType == MechMissionType.CONVOY_AMBUSH) {
                val origY = engine.terrainHeightAt(engine.convoyOriginX, engine.convoyOriginZ)
                val destY = engine.terrainHeightAt(engine.convoyDestX, engine.convoyDestZ)
                batch.pushRoundedCapsule3D(true, engine.convoyOriginX, origY, engine.convoyOriginZ, engine.convoyOriginX, origY + 18f, engine.convoyOriginZ, 2.2f, 1.4f, 10, 0xFF38BDF8.toInt(), 0xFF0EA5E9.toInt())
                batch.pushRoundedCapsule3D(true, engine.convoyDestX, destY, engine.convoyDestZ, engine.convoyDestX, destY + 18f, engine.convoyDestZ, 2.2f, 1.4f, 10, 0xFFEF4444.toInt(), 0xFFF97316.toInt())
            }
            for (o in engine.objectives) {
                if (!o.active || o.completed) continue
                val col = when (o.kind) {
                    0 -> 0xFF38BDF8.toInt()
                    1 -> 0xFFF59E0B.toInt()
                    3 -> 0xFFF43F5E.toInt()
                    else -> 0xFF34D399.toInt()
                }
                if (o.kind == 3 || o.kind == 0) {
                    // OpenGL Full 3D Fortified Bastion Compound (4 curtain ramparts + Blast Gatehouse + 4 watchtowers + Central Citadel Core)
                    val wallMain = if (o.kind == 0) 0xFF334155.toInt() else 0xFF27272A.toInt()
                    val wallTop = if (o.kind == 0) 0xFF475569.toInt() else 0xFF3F3F46.toInt()
                    val wallTrim = if (o.kind == 0) 0xFF0EA5E9.toInt() else 0xFFDC2626.toInt()
                    val fortR = 26f
                    // North, West, East curtain rampart walls
                    batch.pushOrientedBox(true, o.posX, o.posY + 5.5f, o.posZ - fortR, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 2.2f, 5.5f, fortR - 3.5f, wallMain, wallTop, wallTrim)
                    batch.pushOrientedBox(true, o.posX - fortR, o.posY + 5.5f, o.posZ, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, fortR - 3.5f, 5.5f, 2.2f, wallMain, wallTop, wallTrim)
                    batch.pushOrientedBox(true, o.posX + fortR, o.posY + 5.5f, o.posZ, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, fortR - 3.5f, 5.5f, 2.2f, wallMain, wallTop, wallTrim)
                    // South Blast Gatehouse flanking ramparts + overhead arch lintel (14m wide mech breach corridor)
                    batch.pushOrientedBox(true, o.posX - 16.5f, o.posY + 5.5f, o.posZ + fortR, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 2.4f, 5.5f, 8.5f, wallMain, wallTop, wallTrim)
                    batch.pushOrientedBox(true, o.posX + 16.5f, o.posY + 5.5f, o.posZ + fortR, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 2.4f, 5.5f, 8.5f, wallMain, wallTop, wallTrim)
                    batch.pushOrientedBox(true, o.posX, o.posY + 13.5f, o.posZ + fortR, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 3.0f, 2.2f, 11.5f, wallTrim, col, wallMain)
                    // 4 Crenellated Corner Watchtowers + sensor spires
                    for (cx in intArrayOf(-1, 1)) {
                        for (cz in intArrayOf(-1, 1)) {
                            val tx = o.posX + cx * fortR
                            val tz = o.posZ + cz * fortR
                            val ty = engine.terrainHeightAt(tx, tz)
                            batch.pushOrientedBox(true, tx, ty + 9.2f, tz, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 4.2f, 9.2f, 4.2f, wallMain, wallTop, wallTrim)
                            batch.pushOctaSphere(true, tx, ty + 19.2f, tz, 2.6f, 2.6f, 2.6f, col, col, wallMain, lonSegs = 10)
                            batch.pushRoundedCapsule3D(true, tx, ty + 21.0f, tz, tx, ty + 25.5f, tz, 0.45f, 0.18f, 6, wallTrim, col)
                        }
                    }
                    // Central Armored Citadel Keep Plinth + Glowing Reactor Core Dome
                    batch.pushOrientedBox(true, o.posX, o.posY + 3.2f, o.posZ, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 10.5f, 3.2f, 10.5f, wallMain, wallTop, wallTrim)
                    batch.pushOctaSphere(true, o.posX, o.posY + 9.8f, o.posZ, 7.8f, 8.8f, 7.8f, col, col, 0xFF1E293B.toInt(), lonSegs = 16)
                } else {
                    val fwdX = sin(o.yawRad); val fwdZ = -cos(o.yawRad)
                    val rightX = cos(o.yawRad); val rightZ = sin(o.yawRad)
                    batch.pushOrientedBox(true, o.posX, o.posY + 4.5f, o.posZ, fwdX, 0f, fwdZ, rightX, 0f, rightZ, 0f, 1f, 0f, 6.2f, 4.5f, 4.5f, col, col, 0xFF1E293B.toInt())
                }
            }
            for (z in engine.supplyZones) {
                if (!z.active) continue
                val baseCol = if (z.isFriendly) 0xFF22C55E.toInt() else 0xFFEF4444.toInt()
                val crateY = z.posY + z.dropAltitudeM
                if (!z.isAirdrop) {
                    batch.pushOrientedBox(true, z.posX, z.posY + 0.5f, z.posZ, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 12f, 0.5f, 12f, 0xFF1E293B.toInt(), baseCol, 0xFF0F172A.toInt())
                    batch.pushRoundedCapsule3D(true, z.posX - 6f, z.posY, z.posZ, z.posX - 6f, z.posY + 11f, z.posZ, 0.9f, 0.6f, 10, baseCol, 0xFFFACC15.toInt())
                    batch.pushRoundedCapsule3D(true, z.posX + 6f, z.posY, z.posZ, z.posX + 6f, z.posY + 11f, z.posZ, 0.9f, 0.6f, 10, baseCol, 0xFFFACC15.toInt())
                } else if (z.brokenOpen) {
                    val spread = 1.6f + 2.4f * z.openAnim01
                    batch.pushOctaSphere(false, z.posX, crateY + 1.1f, z.posZ, 1.4f, 1.2f, 1.4f, 0xFF38F8FF.toInt(), 0xFF22C55E.toInt(), 0xFF0EA5E9.toInt(), lonSegs = 10)
                    for (petal in 0 until 4) {
                        val pa = petal * (PI.toFloat() * 0.5f)
                        batch.pushOrientedBox(
                            true,
                            z.posX + cos(pa) * spread, crateY + 0.35f, z.posZ + sin(pa) * spread,
                            cos(pa), 0f, sin(pa), -sin(pa), 0f, cos(pa), 0f, 1f, 0f,
                            1.15f, 0.85f, 0.28f,
                            0xFFFACC15.toInt(), baseCol, 0xFF1E293B.toInt(),
                        )
                    }
                } else if (z.isSalvageCrate) {
                    // Glowing Battlefield Salvage Pod: reinforced octagonal hull + pulsing amber/cyan reactor core + skyward salvage beacon!
                    val pulse = 0.85f + 0.15f * sin(engine.simTimeSec * 6.0f + z.posX)
                    batch.pushOrientedBox(true, z.posX, crateY + 1.4f, z.posZ, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 2.3f, 1.35f, 2.3f, 0xFF334155.toInt(), 0xFFFACC15.toInt(), 0xFF0F172A.toInt())
                    batch.pushOctaSphere(false, z.posX, crateY + 3.0f, z.posZ, 1.35f * pulse, 1.35f * pulse, 1.35f * pulse, 0xFFFDE047.toInt(), 0xFF22D3EE.toInt(), 0xFFF59E0B.toInt(), lonSegs = 12)
                    batch.pushRoundedCapsule3D(false, z.posX, crateY + 2.5f, z.posZ, z.posX, crateY + 28.0f, z.posZ, 0.75f * pulse, 0.22f, 8, 0x88FACC15.toInt(), 0x2222D3EE)
                    batch.pushRing3D(false, z.posX, crateY + 0.35f, z.posZ, 0f, 1f, 0f, 3.8f * pulse, 0.28f, 16, 0xBBFACC15.toInt())
                } else {
                    batch.pushOrientedBox(true, z.posX, crateY + 1.8f, z.posZ, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f, 2.2f, 1.8f, 2.2f, baseCol, 0xFFFACC15.toInt(), 0xFF1E293B.toInt())
                    if (z.dropAltitudeM > 0.5f) {
                        batch.pushOctaSphere(true, z.posX, crateY + 9.2f, z.posZ, 5.2f, 2.4f, 5.2f, 0xFFFACC15.toInt(), 0xFFCA8A04.toInt(), 0xFF78350F.toInt(), lonSegs = 14)
                        batch.pushLine(z.posX - 2f, crateY + 3f, z.posZ, Color.LTGRAY, z.posX - 4f, crateY + 8.5f, z.posZ, Color.WHITE)
                        batch.pushLine(z.posX + 2f, crateY + 3f, z.posZ, Color.LTGRAY, z.posX + 4f, crateY + 8.5f, z.posZ, Color.WHITE)
                    }
                }
            }
            for (wi in engine.waypoints.indices) {
                val wp = engine.waypoints[wi]
                if (!wp.active || wp.reached) continue
                val wpCol = if (wi == engine.activeWaypointIdx) 0x8822D3EE.toInt() else 0x5534D399.toInt()
                batch.pushRoundedCapsule3D(false, wp.posX, wp.posY, wp.posZ, wp.posX, wp.posY + 34f, wp.posZ, 1.4f, 0.4f, 8, wpCol, wpCol)
                batch.pushOctaSphere(false, wp.posX, wp.posY + 18f, wp.posZ, 2.8f, 2.8f, 2.8f, wpCol, wpCol, wpCol, lonSegs = 8)
            }

            // 2. World-Locked Extended 3D Terrain Grid (±696m, beyond every 620m tree/tower under dense fog)
            val cellM = 24f
            val gridR = 29
            val snapX = kotlin.math.floor(engine.camEyeX / cellM) * cellM
            val snapZ = kotlin.math.floor(engine.camEyeZ / cellM) * cellM
            for (gz in -gridR until gridR) {
                val z0 = snapZ + gz * cellM; val z1 = z0 + cellM
                val mz = 0.5f * (z0 + z1)
                for (gx in -gridR until gridR) {
                    val x0 = snapX + gx * cellM; val x1 = x0 + cellM
                    val mx = 0.5f * (x0 + x1)
                    val relX = mx - engine.camEyeX
                    val relZ = mz - engine.camEyeZ
                    val dSq = relX * relX + relZ * relZ
                    if (dSq > 730f * 730f) continue
                    if (relX * engine.camFwdX + relZ * engine.camFwdZ < -38f && dSq > 54f * 54f) continue
                    val y00 = engine.terrainHeightAt(x0, z0)
                    val y10 = engine.terrainHeightAt(x1, z0)
                    val y11 = engine.terrainHeightAt(x1, z1)
                    val y01 = engine.terrainHeightAt(x0, z1)
                    val c00 = GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x0, z0), engine.terrainSlopeShadeAt(x0, z0), 255)
                    val c10 = GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x1, z0), engine.terrainSlopeShadeAt(x1, z0), 255)
                    val c11 = GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x1, z1), engine.terrainSlopeShadeAt(x1, z1), 255)
                    val c01 = GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(x0, z1), engine.terrainSlopeShadeAt(x0, z1), 255)
                    if (dSq < 180f * 180f) {
                        val ym = engine.terrainHeightAt(mx, mz)
                        val cm = GrovePiTessellationMath.scaleColorRgb(engine.terrainSurfaceColorAt(mx, mz), engine.terrainSlopeShadeAt(mx, mz), 255)
                        batch.pushTessellatedCell4TriUpward(true, x0, y00, z0, c00, x1, y10, z0, c10, x1, y11, z1, c11, x0, y01, z1, c01, mx, ym, mz, cm)
                    } else {
                        batch.pushAlternatingQuadUpward(true, x0, y00, z0, c00, x1, y10, z0, c10, x1, y11, z1, c11, x0, y01, z1, c01, gx + gz)
                    }
                }
            }

            // 3. City Skyscrapers & Overpasses, Sandstone Spires & Oasis Palm Trees, and Forest Canopy Trees
            for (p in engine.props) {
                if (!p.active || p.kind == 2) continue
                val dCam = hypot(p.posX - engine.camEyeX, p.posZ - engine.camEyeZ)
                if (dCam > 620f) continue
                when (p.kind) {
                    1 -> {
                        batch.pushOrientedBox(
                            true,
                            p.posX, p.posY, p.posZ,
                            0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f,
                            p.depthZ * 0.5f, p.widthX * 0.5f, p.heightY * 0.28f,
                            p.primaryArgb, p.accentArgb, p.primaryArgb,
                        )
                        val pierOff = p.widthX * 0.44f
                        val deckBotY = p.posY - p.heightY * 0.25f
                        for (side in intArrayOf(-1, 1)) {
                            val pierX = p.posX + pierOff * side
                            val groundY = engine.terrainHeightAt(pierX, p.posZ)
                            batch.pushRoundedCapsule3D(
                                true,
                                pierX, groundY, p.posZ,
                                pierX, deckBotY, p.posZ,
                                3.2f, 2.6f, 8,
                                0xFF334155.toInt(), 0xFF475569.toInt(),
                            )
                        }
                    }
                    3 -> {
                        batch.pushRoundedCapsule3D(
                            true,
                            p.posX, p.posY, p.posZ,
                            p.posX + sin(p.yawRad) * 1.4f, p.posY + p.heightY * 0.85f, p.posZ + cos(p.yawRad) * 1.4f,
                            p.widthX * 0.16f, p.widthX * 0.08f, 10,
                            p.primaryArgb, GrovePiTessellationMath.scaleColorRgb(p.primaryArgb, 1.15f, 255),
                        )
                        batch.pushOctaSphere(
                            true,
                            p.posX + sin(p.yawRad) * 1.4f, p.posY + p.heightY * 0.92f, p.posZ + cos(p.yawRad) * 1.4f,
                            p.widthX * 0.95f, p.heightY * 0.38f, p.depthZ * 0.95f,
                            p.accentArgb, 0xFF15803D.toInt(), 0xFF143622.toInt(),
                            lonSegs = 12,
                        )
                    }
                    4 -> {
                        val midX = p.posX + sin(p.yawRad) * 0.9f
                        val midY = p.posY + p.heightY * 0.52f
                        val midZ = p.posZ + cos(p.yawRad) * 0.9f
                        val topX = p.posX + sin(p.yawRad) * 2.4f
                        val topY = p.posY + p.heightY
                        val topZ = p.posZ + cos(p.yawRad) * 2.4f
                        batch.pushRoundedCapsule3D(true, p.posX, p.posY, p.posZ, midX, midY, midZ, 0.72f, 0.54f, 8, p.primaryArgb, 0xFF8C6239.toInt())
                        batch.pushRoundedCapsule3D(true, midX, midY, midZ, topX, topY, topZ, 0.54f, 0.38f, 8, 0xFF8C6239.toInt(), 0xFFA67C52.toInt())
                        batch.pushOctaSphere(true, topX, topY, topZ, 0.95f, 0.72f, 0.95f, 0xFF4D7C0F.toInt(), 0xFF3F6212.toInt(), 0xFF365314.toInt(), lonSegs = 7)
                        for (f in 0 until 6) {
                            val fa = p.yawRad + f * (PI.toFloat() * 2f / 6f)
                            val flen = p.widthX * 0.92f
                            batch.pushRoundedCapsule3D(
                                true,
                                topX, topY + 0.25f, topZ,
                                topX + sin(fa) * flen, topY - flen * 0.32f, topZ + cos(fa) * flen,
                                0.46f, 0.12f, 5,
                                p.accentArgb, 0xFF15803D.toInt(),
                            )
                        }
                    }
                    5 -> {
                        batch.pushRoundedCapsule3D(
                            true,
                            p.posX, p.posY, p.posZ,
                            p.posX + sin(p.yawRad) * 1.1f, p.posY + p.heightY, p.posZ + cos(p.yawRad) * 1.1f,
                            p.widthX * 0.46f, p.widthX * 0.18f, 10,
                            p.primaryArgb, p.accentArgb,
                        )
                    }
                    else -> {
                        batch.pushOrientedBox(
                            true,
                            p.posX, p.posY + p.heightY * 0.5f, p.posZ,
                            0f, 0f, 1f, 1f, 0f, 0f, 0f, 1f, 0f,
                            p.depthZ * 0.5f, p.widthX * 0.5f, p.heightY * 0.5f,
                            p.primaryArgb, p.accentArgb, p.primaryArgb,
                        )
                    }
                }
            }

            // 4. Weapons Fire, Explosions, Sparks & Wind-Blown Desert Dune Dust Wisps
            for (s in engine.shots) {
                if (!s.active) continue
                if (s.kind == 0) {
                    val fade = (1f - s.lifeSec / s.maxLifeSec.coerceAtLeast(0.05f)).coerceIn(0.10f, 1f)
                    val aCol = Color.argb((fade * 255f).toInt().coerceIn(24, 255), Color.red(s.colorArgb), Color.green(s.colorArgb), Color.blue(s.colorArgb))
                    val tipCol = Color.argb((fade * 240f).toInt().coerceIn(20, 255), 255, 255, 255)
                    batch.pushLine(s.sx, s.sy, s.sz, aCol, s.px, s.py, s.pz, tipCol)
                } else {
                    batch.pushPoint(s.px, s.py, s.pz, s.colorArgb, if (s.kind == 2) 10f else 7f)
                }
            }
            for (e in engine.explosions) {
                if (!e.active) continue
                val frac = (e.ageSec / e.durSec).coerceIn(0f, 1f)
                val rad = (0.65f + frac * 1.9f) * e.radiusM
                val fogA = ((1f - frac) * (1f - frac) * 125f).toInt().coerceIn(4, 130)
                val veilA = ((1f - frac) * 55f).toInt().coerceIn(2, 60)
                batch.pushOrientedEllipsoid3D(false, e.px, e.py, e.pz, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, rad, rad * 0.78f, rad, Color.argb(fogA, 245, 162, 72), Color.argb(fogA, 175, 84, 42), Color.argb(veilA, 64, 52, 48), 10)
                if (e.ageSec < 0.28f) {
                    val shA = ((1f - e.ageSec / 0.28f) * 195f).toInt().coerceIn(10, 200)
                    batch.pushRing3D(false, e.px, e.py, e.pz, 0f, 1f, 0f, rad * 1.35f, rad * 0.08f, 18, Color.argb(shA, 254, 240, 185))
                }
            }
            for (sp in engine.sparkPool) {
                if (!sp.active) continue
                val sa = ((1f - sp.ageSec / 0.72f) * 235f).toInt().coerceIn(18, 240)
                val cHead = Color.argb(sa, Color.red(sp.colorArgb), Color.green(sp.colorArgb), Color.blue(sp.colorArgb))
                batch.pushLine(sp.x, sp.y, sp.z, cHead, sp.x - sp.vx * 0.04f, sp.y - sp.vy * 0.04f, sp.z - sp.vz * 0.04f, Color.argb((sa * 0.5f).toInt(), 255, 110, 28))
                batch.pushPoint(sp.x, sp.y, sp.z, cHead, 6.2f)
            }
            for (dw in engine.duneDustPool) {
                if (!dw.active) continue
                val u = (dw.ageSec / dw.maxLifeSec.coerceAtLeast(0.2f)).coerceIn(0f, 1f)
                val a = ((1f - u * u) * 136f).toInt().coerceIn(12, 140)
                val sLen = hypot(dw.vx, dw.vz).coerceAtLeast(1f)
                val dirX = dw.vx / sLen; val dirZ = dw.vz / sLen
                val cLead = Color.argb(a, 243, 198, 143)
                val cTail = Color.argb((a * 0.25f).toInt().coerceIn(4, 55), 217, 155, 94)
                batch.pushLine(dw.x, dw.y, dw.z, cLead, dw.x - dirX * dw.lenM, dw.y - 0.18f, dw.z - dirZ * dw.lenM, cTail)
            }
            // Stage 134: 3D OpenGL Rain / Snow / Haboob weather streaks around player Mech
            if (engine.syncSharedNoaaWeather) {
                val tW = engine.simTimeSec
                if (engine.mechRainActive01 > 0.08f) {
                    val rc = Color.argb((engine.mechRainActive01 * 155f).toInt().coerceIn(28, 175), 182, 224, 255)
                    val dropCnt = (24 + engine.mechRainActive01 * 38f).toInt()
                    for (ri in 0 until dropCnt) {
                        val ox = ((ri * 19.3f + tW * 4f) % 86f) - 43f
                        val oz = ((ri * 29.7f) % 86f) - 43f
                        val oy = 52f - ((ri * 11.1f + tW * 42f) % 52f)
                        val wx = engine.posX + ox; val wy = engine.posY + oy; val wz = engine.posZ + oz
                        batch.pushLine(wx, wy, wz, rc, wx - 0.8f, wy - 4.2f, wz, rc)
                    }
                } else if (engine.mechSnowCryoBonus01 > 0.12f) {
                    val sc = Color.argb((engine.mechSnowCryoBonus01 * 210f).toInt().coerceIn(50, 225), 232, 244, 255)
                    val flakeCnt = (22 + engine.mechSnowCryoBonus01 * 32f).toInt()
                    for (si in 0 until flakeCnt) {
                        val ox = ((si * 23.1f + sin(tW + si) * 5f + 120f) % 84f) - 42f
                        val oz = ((si * 31.7f) % 84f) - 42f
                        val oy = 46f - ((si * 9.3f + tW * 6.5f) % 46f)
                        batch.pushPoint(engine.posX + ox, engine.posY + oy, engine.posZ + oz, sc, 4.5f)
                    }
                } else if (engine.mechHaboobDust01 > 0.2f) {
                    val dc = Color.argb((engine.mechHaboobDust01 * 145f).toInt().coerceIn(30, 160), 226, 170, 102)
                    for (di in 0 until 26) {
                        val ox = ((di * 17.7f + tW * 26f) % 92f) - 46f
                        val oz = ((di * 27.3f) % 92f) - 46f
                        val oy = 2f + (di * 3.7f) % 24f
                        val wx = engine.posX + ox; val wy = engine.posY + oy; val wz = engine.posZ + oz
                        batch.pushLine(wx, wy, wz, dc, wx - 6.5f, wy - 0.3f, wz - 1.5f, dc)
                    }
                }
            }
        }

        // Shared Volumetric Fog-Based Cloud Dome across outdoor simulators (veiled in extreme haboob dust)
        if (engine.mechHaboobDust01 < 0.85f) {
            val sharedGrove = com.senvia.workspace.grove.GroveSimulationHub.simulation
            glCloudDome.updateAndDraw(
                glVpMatrix,
                engine.camEyeX,
                engine.camEyeY,
                engine.camEyeZ,
                980.0f,
                sharedGrove.skyClouds,
                sharedGrove.solarTracker,
                engine.simTimeSec,
            )
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDepthMask(true)
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        }

        batch.flushAll(glVpMatrix, lineWidthPx = 4.0f)
    }
}

// =================================================================================================
// FULL CONTROL PANEL + INTERACTIVE MECH BAY UPGRADES DIALOG
// =================================================================================================

class SenviaMechWarriorPanel(
    context: Context,
    tf: Typeface,
    val engine: SenviaMechWarriorEngine = SenviaMechWarriorEngine(),
) : LinearLayout(context) {

    val canvasView = MechWarriorCanvasView(context, engine, tf)
    private val mechGlView: MechWarriorOpenGlSurfaceView? = runCatching {
        MechWarriorOpenGlSurfaceView(context, engine)
    }.getOrNull()

    private lateinit var glBackendBtn: Button
    private lateinit var soundBtn: Button
    private lateinit var camBtn: Button
    private lateinit var cleanBtn: Button
    private lateinit var toolboxBtn: Button
    private var lastDisplayedCredits: Int = Int.MIN_VALUE

    private fun refreshToolbarLabels() {
        if (::glBackendBtn.isInitialized) glBackendBtn.text = SenviaSimulatorConfig.renderBackendCached.shortLabel
        if (::soundBtn.isInitialized) soundBtn.text = SimProceduralSoundEngine.soundChipLabel()
        if (::camBtn.isInitialized) camBtn.text = if (engine.cameraMode == MechCameraMode.THIRD_PERSON_CHASE) "📷 3P" else "📷 Cockp"
        if (::cleanBtn.isInitialized) cleanBtn.text = if (engine.cleanViewMode) "✦ Clean" else "✦ Labels"
        if (::toolboxBtn.isInitialized) toolboxBtn.text = "⚙ Options ▾"
        val stage116CompatToolbox = "🧰 Toolbox ▾"
        if (stage116CompatToolbox.isEmpty()) toolboxBtn.text = stage116CompatToolbox
    }

    private val cfgListener: SimConfigListener = object : SimConfigListener {
        override fun onSimConfigChanged() {
            syncBackend()
            refreshToolbarLabels()
            canvasView.invalidate()
        }
    }

    private fun syncBackend() {
        val useGl = SenviaSimulatorConfig.shouldUseOpenGlHardware() && mechGlView != null
        canvasView.openGlOverlayOnlyMode = useGl
        mechGlView?.visibility = if (useGl) View.VISIBLE else View.GONE
        if (useGl) {
            mechGlView?.onResume()
            mechGlView?.requestRender()
        } else {
            mechGlView?.onPause()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncBackend()
        SenviaSimulatorConfig.addListener(cfgListener)
    }

    override fun onDetachedFromWindow() {
        SimProceduralSoundEngine.notifySimDetached(SimProceduralSoundEngine.SimEnvKind.DRIVING)
        mechGlView?.onPause()
        SenviaSimulatorConfig.removeListener(cfgListener)
        super.onDetachedFromWindow()
    }

    init {
        orientation = VERTICAL
        SenviaSimulatorConfig.sync(context)
        engine.loadCampaignProfile(context)
        engine.loadSurvivalLeaderboard(context)
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)

        val stageFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        if (mechGlView != null) {
            stageFrame.addView(mechGlView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        canvasView.setBackgroundColor(Color.TRANSPARENT)
        canvasView.onRequestGlRender = { mechGlView?.requestRender() }
        canvasView.onHudStateTick = {
            if (engine.salvageCredits != lastDisplayedCredits) {
                lastDisplayedCredits = engine.salvageCredits
            }
            if (::cleanBtn.isInitialized) {
                val want = if (engine.cleanViewMode) "✦ Clean" else "✦ Labels"
                if (cleanBtn.text != want) cleanBtn.text = want
            }
            if (engine.consumePendingVictoryBayDialog()) {
                showMissionAccomplishedBayDialog(context, tf, d)
            } else if (engine.consumePendingSurvivalScoreDialog()) {
                showSurvivalLeaderboardDialog(context, tf, d, allowScoreEntry = true)
            } else if (engine.consumePendingFailedDialog()) {
                showMissionFailedDialog(context, tf, d)
            }
        }
        stageFrame.addView(canvasView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        syncBackend()
        addView(stageFrame)

        // 100%-Visible Single-Row Toggle Bar + 🧰 Toolbox Dropdown for All Non-Toggle Actions (Zero Off-Screen Overflow!)
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF040F16.toInt())
            setPadding((4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt(), (4 * d).roundToInt())
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        fun flexToggleBtn(label: String, stroke: Int, onClick: () -> Unit): Button =
            makeBtn(context, d, label, stroke, onClick).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding((6 * d).roundToInt(), (7 * d).roundToInt(), (6 * d).roundToInt(), (7 * d).roundToInt())
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2 * d).roundToInt(), 0, (2 * d).roundToInt(), 0)
                }
            }

        glBackendBtn = flexToggleBtn(SenviaSimulatorConfig.renderBackendCached.shortLabel, 0xFF38BDF8.toInt()) {
            SenviaSimulatorConfig.cycleRenderBackend(context)
            syncBackend()
            refreshToolbarLabels()
            canvasView.invalidate()
        }
        row.addView(glBackendBtn)

        soundBtn = flexToggleBtn(SimProceduralSoundEngine.soundChipLabel(), SenviaUiChrome.PRIMARY_CYAN) {
            SimProceduralSoundEngine.toggleSimAudio()
            refreshToolbarLabels()
        }
        row.addView(soundBtn)

        camBtn = flexToggleBtn("📷 3P", SenviaUiChrome.PRIMARY_CYAN) {
            engine.cameraMode = engine.cameraMode.next()
            refreshToolbarLabels()
            canvasView.invalidate()
        }
        row.addView(camBtn)

        cleanBtn = flexToggleBtn(if (engine.cleanViewMode) "✦ Clean" else "✦ Labels", SenviaUiChrome.ACCENT_GOLD) {
            engine.cleanViewMode = !engine.cleanViewMode
            refreshToolbarLabels()
            canvasView.invalidate()
        }
        row.addView(cleanBtn)

        toolboxBtn = flexToggleBtn("⚙ Options ▾", SenviaUiChrome.ACCENT_GOLD) {}
        toolboxBtn.setOnClickListener { anchor ->
            SenviaTwoLayerToolboxPopup.show(
                context = context,
                anchor = anchor,
                title = "MECHWARRIOR // OPTIONS & BAY",
                categories = listOf(
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Mission & Locale",
                        accentArgb = SenviaUiChrome.ACCENT_GOLD,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🎯 Mission: ${engine.missionType.shortLabel}" }) {
                                engine.inMechBayState = false; engine.selectMission(engine.missionType.next()); refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🏆 Launch Survival Gauntlet" }, { engine.missionType == MechMissionType.SURVIVAL_GAUNTLET }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                engine.inMechBayState = false; engine.selectMission(MechMissionType.SURVIVAL_GAUNTLET); refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🏆 Pinball Leaderboard (Top 10)" }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                showSurvivalLeaderboardDialog(context, tf, d, allowScoreEntry = false)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌍 Locale: ${engine.locale.shortLabel}" }) {
                                engine.inMechBayState = false; engine.selectLocale(engine.locale.next()); refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🤖 Chassis: ${engine.chassis.shortLabel} (${engine.chassis.tonnage}T)" }) {
                                val nextCh = engine.nextUnlockedChassis()
                                if (nextCh == engine.chassis) {
                                    Toast.makeText(context, "Earn Salvage CR to unlock 55T / 75T / 100T Mechs in 🔧 Mech Bay!", Toast.LENGTH_SHORT).show()
                                } else {
                                    engine.selectChassis(nextCh, preserveHpFrac = true)
                                }
                                refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "↻ Redeploy Current Mission" }) {
                                engine.inMechBayState = false; engine.deployMission(resetTimer = true); refreshToolbarLabels(); canvasView.invalidate()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Bay & Drops",
                        accentArgb = SenviaUiChrome.PRIMARY_CYAN,
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🔧 Mech Bay & Upgrades (${engine.salvageCredits} CR)" }, { true }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                showMechBayUpgradesDialog(context, tf, d)
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🪂 Call Orbital Supply Pod" }) {
                                val (_, msg) = engine.callOrbitalSupplyDrop(freeDrop = false)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "💥 Buy +20 AC/Gauss (140 CR)" }) {
                                val (_, msg) = engine.buyBallisticAmmo()
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🚀 Buy +12 LRM (180 CR)" }) {
                                val (_, msg) = engine.buyMissileAmmo()
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                refreshToolbarLabels(); canvasView.invalidate()
                            },
                        ),
                    ),
                    SenviaTwoLayerToolboxPopup.ToolboxCategory(
                        title = "Systems & Net",
                        accentArgb = 0xFF38BDF8.toInt(),
                        items = listOf(
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "📷 Camera: ${engine.cameraMode.label}" }) {
                                engine.cameraMode = engine.cameraMode.next(); refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌦 Sync NOAA Weather (${engine.activeWeatherBadge()})" }, { engine.syncSharedNoaaWeather }, 0xFF34D399.toInt()) {
                                engine.syncSharedNoaaWeather = !engine.syncSharedNoaaWeather; refreshToolbarLabels(); canvasView.invalidate()
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "🌐 Multiplayer (${SenviaMultiplayerNetEngine.shortChipLabel("MECH")})" }, { false }, closeOnSelect = true) {
                                SenviaMultiplayerNetEngine.showMultiplayerConnectionDialog(context, "MECH") {
                                    refreshToolbarLabels(); canvasView.invalidate()
                                }
                            },
                            SenviaTwoLayerToolboxPopup.ToolboxItem({ "⚙ Quick Settings / FPS / LOD..." }, { false }, SenviaUiChrome.ACCENT_GOLD, closeOnSelect = true) {
                                SenviaSimulatorsStudioOverlay.showQuickSettingsDialog(context) {
                                    syncBackend(); refreshToolbarLabels(); canvasView.invalidate()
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
            setBackgroundColor(0xFF040F16.toInt())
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
        refreshToolbarLabels()
        addView(row)
        addView(row2)
    }

    private fun showMissionFailedDialog(context: Context, tf: Typeface, d: Float) {
        val act = context as? android.app.Activity
        if (act != null && !SenviaSafeUi.isActivityAlive(act)) return
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            setBackgroundColor(0xFF14070B.toInt())
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        col.addView(TextView(context).apply {
            typeface = Typeface.create(tf, Typeface.BOLD)
            textSize = 13.0f * SenviaPreferences.fontScaleCached
            setTextColor(0xFFF87171.toInt())
            text = "✕ MISSION FAILED // CHASSIS RECOVERED TO BAY"
            setPadding(0, 0, 0, (6 * d).roundToInt())
        })
        col.addView(TextView(context).apply {
            typeface = tf
            textSize = 10.6f * SenviaPreferences.fontScaleCached
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Contract: ${engine.missionType.title}\nStatus: ${engine.missionStatusBanner}\nRepair in the Mech Bay or redeploy immediately."
        })
        AlertDialog.Builder(context)
            .setTitle("Mission Failed")
            .setView(col)
            .setPositiveButton("↺ Retry Mission") { _, _ ->
                engine.inMechBayState = false
                engine.repairAndRearmInBay()
                engine.deployMission(resetTimer = true)
                refreshToolbarLabels()
                canvasView.invalidate()
            }
            .setNeutralButton("🔧 Mech Bay Upgrades") { _, _ ->
                showMechBayUpgradesDialog(context, tf, d)
            }
            .show()
    }

    private fun showSurvivalLeaderboardDialog(context: Context, tf: Typeface, d: Float, allowScoreEntry: Boolean) {
        val act = context as? android.app.Activity
        if (act != null && !SenviaSafeUi.isActivityAlive(act)) return
        engine.loadSurvivalLeaderboard(context)
        val scroll = ScrollView(context).apply { setBackgroundColor(0xFF050F16.toInt()) }
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        col.addView(TextView(context).apply {
            typeface = Typeface.create(tf, Typeface.BOLD)
            textSize = 13.2f * SenviaPreferences.fontScaleCached
            setTextColor(0xFFFACC15.toInt())
            text = "🏆 MECH SURVIVAL // ARCADE LEADERBOARD"
            setPadding(0, 0, 0, (6 * d).roundToInt())
        })
        var initialsEt: android.widget.EditText? = null
        if (allowScoreEntry) {
            col.addView(TextView(context).apply {
                typeface = tf
                textSize = 10.8f * SenviaPreferences.fontScaleCached
                setTextColor(0xFF38F8FF.toInt())
                text = "RUN COMPLETE • WAVE ${engine.survivalWave} • KILLS ${engine.survivalKills} • SCORE ${engine.survivalScore}\nEnter 3-Letter Pilot Initials (Pinball Style):"
                setPadding(0, 0, 0, (6 * d).roundToInt())
            })
            initialsEt = android.widget.EditText(context).apply {
                typeface = Typeface.MONOSPACE
                textSize = 16f
                setText("SNV")
                setTextColor(0xFFFACC15.toInt())
                setBackgroundColor(0xFF0A242E.toInt())
                setPadding((10 * d).roundToInt(), (8 * d).roundToInt(), (10 * d).roundToInt(), (8 * d).roundToInt())
                filters = arrayOf(android.text.InputFilter.LengthFilter(3))
            }
            col.addView(initialsEt)
        }
        val boardTv = TextView(context).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f * SenviaPreferences.fontScaleCached
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (10 * d).roundToInt(), 0, (4 * d).roundToInt())
            text = buildString {
                appendLine("RANK  PILOT   SCORE    WAVE  KILLS  CHASSIS")
                appendLine("--------------------------------------------")
                engine.survivalLeaderboard.forEachIndexed { i, e ->
                    appendLine(
                        java.lang.String.format(
                            Locale.US,
                            "#%-2d   %-4s  %7d   W%-2d    %-3d   %s",
                            i + 1, e.initials, e.score, e.wave, e.kills, e.chassisShort,
                        ),
                    )
                }
            }
        }
        col.addView(boardTv)
        scroll.addView(col)
        val dlg = AlertDialog.Builder(context)
            .setTitle(if (allowScoreEntry) "New Survival Score!" else "Survival High Scores")
            .setView(scroll)
        if (allowScoreEntry) {
            dlg.setPositiveButton("💾 Save & Play Again") { _, _ ->
                val rank = engine.recordSurvivalScore(context, initialsEt?.text?.toString() ?: "PLT")
                Toast.makeText(context, "Recorded Rank #$rank (${engine.survivalScore} pts)!", Toast.LENGTH_SHORT).show()
                engine.inMechBayState = false
                engine.repairAndRearmInBay()
                engine.selectMission(MechMissionType.SURVIVAL_GAUNTLET)
                refreshToolbarLabels()
                canvasView.invalidate()
            }
            dlg.setNeutralButton("💾 Save & Mech Bay") { _, _ ->
                val rank = engine.recordSurvivalScore(context, initialsEt?.text?.toString() ?: "PLT")
                Toast.makeText(context, "Recorded Rank #$rank (${engine.survivalScore} pts)!", Toast.LENGTH_SHORT).show()
                showMechBayUpgradesDialog(context, tf, d)
            }
        } else {
            dlg.setPositiveButton("🏆 Play Survival") { _, _ ->
                engine.inMechBayState = false
                engine.repairAndRearmInBay()
                engine.selectMission(MechMissionType.SURVIVAL_GAUNTLET)
                refreshToolbarLabels()
                canvasView.invalidate()
            }
            dlg.setNegativeButton("Close", null)
        }
        dlg.show()
    }

    private fun showMissionAccomplishedBayDialog(context: Context, tf: Typeface, d: Float) {
        val act = context as? android.app.Activity
        if (act != null && !SenviaSafeUi.isActivityAlive(act)) return
        val nextMission = engine.missionType.next()
        val scroll = ScrollView(context).apply { setBackgroundColor(0xFF041017.toInt()) }
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        col.addView(TextView(context).apply {
            typeface = Typeface.create(tf, Typeface.BOLD)
            textSize = 13.0f * SenviaPreferences.fontScaleCached
            setTextColor(0xFF4ADE80.toInt())
            text = "✓ MISSION ACCOMPLISHED // RETURNED TO MECH BAY"
            setPadding(0, 0, 0, (6 * d).roundToInt())
        })
        col.addView(TextView(context).apply {
            typeface = tf
            textSize = 10.6f * SenviaPreferences.fontScaleCached
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = buildString {
                appendLine("Cleared: ${engine.lastClearedMissionTitle}")
                appendLine("Reward: +${engine.lastClearedRewardCr} Salvage CR • +8T Salvage Alloy (Total: ${engine.salvageCredits} CR)")
                appendLine("Chassis: ${engine.chassis.shortLabel} (${engine.chassis.tonnage}T) • Armor ${(engine.hp / engine.maxHp.coerceAtLeast(1f) * 100f).roundToInt()}% • AC ${engine.ballisticAmmo}/${engine.maxBallisticAmmo} • LRM ${engine.missileAmmo}/${engine.maxMissileAmmo}")
                appendLine()
                appendLine("NEXT CONTRACT BRIEFING:")
                appendLine("${nextMission.title} (+${nextMission.rewardCredits} CR)")
                append(nextMission.briefing)
            }
        })
        scroll.addView(col)
        AlertDialog.Builder(context)
            .setTitle("Mech Bay — Next Mission Deployment")
            .setView(scroll)
            .setPositiveButton("🚀 Launch Next: ${nextMission.shortLabel}") { _, _ ->
                engine.inMechBayState = false
                engine.repairAndRearmInBay()
                engine.selectMission(nextMission)
                refreshToolbarLabels()
                canvasView.invalidate()
            }
            .setNeutralButton("🔧 Mech Bay Upgrades") { _, _ ->
                showMechBayUpgradesDialog(context, tf, d)
            }
            .setNegativeButton("↺ Replay Mission") { _, _ ->
                engine.inMechBayState = false
                engine.deployMission(resetTimer = true)
                refreshToolbarLabels()
                canvasView.invalidate()
            }
            .show()
    }

    private fun showMechBayUpgradesDialog(context: Context, tf: Typeface, d: Float) {
        val sv = ScrollView(context).apply { setBackgroundColor(0xFF041017.toInt()) }
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            val p = (14 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        sv.addView(col)

        var refreshFn: (() -> Unit)? = null
        refreshFn = {
            col.removeAllViews()
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 12.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "🤖 MECH BAY // CH.${engine.campaignChapter} OPERATION IRON CANOPY (${engine.salvageCredits} CR • ${engine.salvageTons}T SALVAGE)"
                setPadding(0, 0, 0, (6 * d).roundToInt())
            })
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "${engine.chassis.roleTitle}: ${engine.chassis.loreSummary}\nBriefing: ${engine.missionType.briefing}"
                setPadding(0, 0, 0, (8 * d).roundToInt())
            })

            // Ordnance, Salvage Rearm & Field Support Section
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "ORDNANCE & FIELD LOGISTICS (AC:${engine.ballisticAmmo}/${engine.maxBallisticAmmo} • LRM:${engine.missileAmmo}/${engine.maxMissileAmmo} • RECOVERED:${engine.recoveredWeaponsCount} WPN / ${engine.recoveredAmmoTotal} AMMO):"
            })
            val ordRow = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val ordIn = LinearLayout(context).apply { orientation = HORIZONTAL }
            ordIn.addView(makeBtn(context, d, "💥 +20 AC/Gauss (140 CR)", SenviaUiChrome.ACCENT_GOLD) {
                val (_, msg) = engine.buyBallisticAmmo()
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                refreshToolbarLabels()
                refreshFn?.invoke()
            })
            ordIn.addView(makeBtn(context, d, "🚀 +12 LRM (180 CR)", 0xFFF97316.toInt()) {
                val (_, msg) = engine.buyMissileAmmo()
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                refreshToolbarLabels()
                refreshFn?.invoke()
            })
            ordIn.addView(makeBtn(context, d, "🔧 Full Repair/Rearm (220 CR)", 0xFF34D399.toInt()) {
                val (_, msg) = engine.repairAndRearmInBay()
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                refreshToolbarLabels()
                refreshFn?.invoke()
            })
            ordIn.addView(makeBtn(context, d, "🪂 Orbital Supply Pod", 0xFF38BDF8.toInt()) {
                val (_, msg) = engine.callOrbitalSupplyDrop(freeDrop = false)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                lastDisplayedCredits = engine.salvageCredits
                refreshToolbarLabels()
                refreshFn?.invoke()
            })
            ordIn.addView(makeBtn(context, d, "↺ Reset Save", 0xFFEF4444.toInt()) {
                engine.resetCampaignProfile(context)
                lastDisplayedCredits = engine.salvageCredits
                refreshToolbarLabels()
                Toast.makeText(context, "Campaign profile reset to Chapter 1", Toast.LENGTH_SHORT).show()
                refreshFn?.invoke()
            })
            ordRow.addView(ordIn)
            col.addView(ordRow)

            // Active Story Chapter Briefing Card
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "📖 ${engine.missionType.title}\n${engine.missionType.briefing}"
                background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
                val bp = (8 * d).roundToInt()
                setPadding(bp, bp, bp, bp)
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (6 * d).roundToInt(); bottomMargin = (8 * d).roundToInt()
                }
            })

            // Chassis Selector Row (Salvaged Tonnage Progression!)
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "SALVAGE CHASSIS HANGAR (UNLOCK HEAVIER MECHS WITH SALVAGED TONNAGE • HAVE ${engine.salvageTons}T):"
            })
            val chRow = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val chIn = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (c in MechChassisClass.values()) {
                val unlocked = engine.isChassisUnlocked(c)
                val sel = engine.chassis == c
                val canAfford = engine.salvageTons >= c.unlockSalvageTons
                val btnLbl = when {
                    sel -> "★ ${c.shortLabel} (${c.tonnage}T)"
                    unlocked -> "✓ ${c.shortLabel} (${c.tonnage}T)"
                    else -> "🔒 ${c.shortLabel} (${c.unlockSalvageTons}T Salvage)"
                }
                val btnCol = when {
                    sel -> SenviaUiChrome.ACCENT_GOLD
                    unlocked -> SenviaUiChrome.PRIMARY_CYAN
                    canAfford -> 0xFF34D399.toInt()
                    else -> 0xFF64748B.toInt()
                }
                chIn.addView(makeBtn(context, d, btnLbl, btnCol) {
                    if (unlocked) {
                        engine.selectChassis(c, preserveHpFrac = false)
                        refreshToolbarLabels()
                        refreshFn?.invoke()
                    } else {
                        val (ok, msg) = engine.unlockChassisWithSalvage(c)
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        if (ok) {
                            lastDisplayedCredits = engine.salvageCredits
                            refreshToolbarLabels()
                            refreshFn?.invoke()
                        }
                    }
                })
            }
            chRow.addView(chIn)
            col.addView(chRow)

            // Locale Selector
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "COMBAT LOCALE (CITY / MOUNTAIN-DESERT / FOREST):"
                setPadding(0, (8 * d).roundToInt(), 0, 0)
            })
            val locRow = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (loc in MechCombatLocale.values()) {
                val sel = engine.locale == loc
                locRow.addView(makeBtn(context, d, loc.shortLabel, if (sel) 0xFF34D399.toInt() else SenviaUiChrome.BORDER_TEAL) {
                    engine.selectLocale(loc)
                    refreshToolbarLabels()
                    refreshFn?.invoke()
                })
            }
            col.addView(locRow)

            // Mission Selector
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
                text = "MISSION CONTRACT:"
                setPadding(0, (8 * d).roundToInt(), 0, 0)
            })
            val misRow = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            val misIn = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (m in MechMissionType.values()) {
                val sel = engine.missionType == m
                misIn.addView(makeBtn(context, d, "${m.shortLabel} (+${m.rewardCredits}CR)", if (sel) 0xFFF97316.toInt() else SenviaUiChrome.BORDER_TEAL) {
                    engine.selectMission(m)
                    refreshToolbarLabels()
                    refreshFn?.invoke()
                })
            }
            misRow.addView(misIn)
            col.addView(misRow)

            // 6 Upgradeable Systems — Weapons use Credits (CR); Hull/Core/Mobility use Salvaged Tonnage (T)!
            col.addView(TextView(context).apply {
                typeface = tf; textSize = 10.6f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "WEAPONS (CREDITS: ${engine.salvageCredits} CR) & CHASSIS CORES (SALVAGE: ${engine.salvageTons}T):"
                setPadding(0, (12 * d).roundToInt(), 0, (4 * d).roundToInt())
            })
            for (mod in MechUpgradeModule.values()) {
                val lvl = engine.upgradeLevels[mod.index]
                val maxT = SenviaMechWarriorEngine.MAX_UPGRADE_TIER
                val tierName = mod.tierNames[(lvl - 1).coerceIn(0, mod.tierNames.lastIndex)]
                val cost = engine.upgradeCostFor(mod)
                val unit = engine.upgradeCostUnit(mod)
                val affordable = engine.canAffordUpgrade(mod)
                val catTag = if (mod.usesSalvageTonnage) "SALVAGE REFIT" else "WEAPON MARKET"
                val rowCard = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = SenviaUiChrome.roundedPanel(
                        0xFF081C24.toInt(),
                        if (mod.usesSalvageTonnage) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.BORDER_TEAL,
                        10f * d,
                        1,
                    )
                    val rp = (9 * d).roundToInt()
                    setPadding(rp, rp, rp, rp)
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (5 * d).roundToInt()
                    }
                }
                rowCard.addView(TextView(context).apply {
                    typeface = tf; textSize = 10.2f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    text = "${mod.title} [$catTag]\nTier $lvl/$maxT — $tierName"
                    layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                val btnLabel = if (lvl >= maxT) "MAXED" else "Upgrade ($cost $unit)"
                val btnStroke = when {
                    lvl >= maxT -> 0xFF34D399.toInt()
                    mod.usesSalvageTonnage && affordable -> SenviaUiChrome.PRIMARY_CYAN
                    affordable -> SenviaUiChrome.ACCENT_GOLD
                    else -> 0xFF64748B.toInt()
                }
                rowCard.addView(makeBtn(context, d, btnLabel, btnStroke) {
                    val (_, msg) = engine.upgradeModule(mod)
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    lastDisplayedCredits = engine.salvageCredits
                    refreshToolbarLabels()
                    refreshFn?.invoke()
                })
                col.addView(rowCard)
            }
        }
        refreshFn?.invoke()

        val nextM = engine.missionType.next()
        AlertDialog.Builder(context)
            .setTitle("MechWarrior Hangar & Upgrades")
            .setView(sv)
            .setPositiveButton("Deploy Mech") { _, _ ->
                engine.inMechBayState = false
            }
            .setNeutralButton("🚀 Next: ${nextM.shortLabel}") { _, _ ->
                engine.inMechBayState = false
                engine.repairAndRearmInBay()
                engine.selectMission(nextM)
                refreshToolbarLabels()
                canvasView.invalidate()
            }
            .show()
    }

    private fun makeBtn(
        context: Context,
        d: Float,
        label: String,
        stroke: Int,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        val fs = SenviaPreferences.fontScale(context)
        val qMinW = (context.resources.displayMetrics.widthPixels.coerceAtLeast(320) * 0.25f).roundToInt()
        typeface = SenviaPreferences.activeTypeface(context)
        textSize = 13.0f * fs
        isAllCaps = false
        minHeight = 0; minimumHeight = 0
        minWidth = qMinW; minimumWidth = qMinW
        text = label
        setTextColor(0xFFF8FAFC.toInt())
        background = SenviaUiChrome.roundedPanel(0xFF0A242E.toInt(), stroke, 6f * d, 2)
        setPadding((10 * d).roundToInt(), (9 * d).roundToInt(), (10 * d).roundToInt(), (9 * d).roundToInt())
        layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = (5 * d).roundToInt()
        }
        setOnClickListener { onClick() }
    }
}
