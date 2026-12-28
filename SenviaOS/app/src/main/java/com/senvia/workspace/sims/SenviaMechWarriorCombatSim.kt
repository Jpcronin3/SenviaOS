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
// [SENVIA_MECHWARRIOR_UPGRADE_V2_APPLIED]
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

// =================================================================================================
// SENVIAOS SCI-FI MECHWARRIOR TACTICAL COMBAT SIMULATOR
//   - 4 Chassis Weight Classes (35T Light Recon, 55T Medium Striker, 75T Heavy Siege, 100T Assault Titan)
//   - 6 Upgradeable Systems (Energy Laser/PPC, Ballistic/Gauss, LRM Pods, Cryo Heat Sinks, Reactive Armor, Myomer/Jump Jets)
//   - 5 Mission Types (Patrol Sweep, Reactor Base Defense, Convoy Ambush, Recon Uplink, Titan Boss Assault)
//   - 3 Distinct Locales (Cyber City, Mountain/Desert Valley, Tropical Canopy Jungle)
//   - Dual 3D Backends: Enhanced Software 3D+ (4,096-Tri Z-Sorted) & Hardware OpenGL ES 2.0 (Blinn-Phong + ACES)
// =================================================================================================

class SenviaMechWarriorEngine {
    companion object {
        const val MAX_HOSTILES = 8
        const val MAX_PROPS = 112
        const val MAX_OBJECTIVES = 4
        const val MAX_WAYPOINTS = 5
        const val MAX_SHOTS = 44
        const val MAX_EXPLOSIONS = 14
        const val MAX_SUPPLY_ZONES = 4
        const val WORLD_HALF_EXTENT_M = 720f
        const val MAX_UPGRADE_TIER = 5
        const val SUPPLY_DROP_COOLDOWN_SEC = 300.0f
        const val AUTO_TRACK_MIN_RANGE_M = 48.0f
        const val AUTO_TRACK_MAX_RANGE_M = 380.0f
    }

    var chassis: MechChassisClass = MechChassisClass.LIGHT_SCOUT
        private set
    val unlockedChassisIds: MutableSet<String> = mutableSetOf(MechChassisClass.LIGHT_SCOUT.id)
    var locale: MechCombatLocale = MechCombatLocale.CYBER_CITY
        private set
    var missionType: MechMissionType = MechMissionType.SKIRMISH
        private set
    var cameraMode: MechCameraMode = MechCameraMode.THIRD_PERSON_CHASE
    var cleanViewMode: Boolean = true

    // Upgrade levels (1..5), Salvage Economy (unlocks larger chassis & upgrades), Energy Capacitor & Ammo
    val upgradeLevels: IntArray = IntArray(6) { 1 }
    var salvageCredits: Int = 950
    var salvageTons: Int = 0
    var killsTotal: Int = 0
    var recoveredWeaponsCount: Int = 0
    var recoveredAmmoTotal: Int = 0
    var peerHitsScoredCount: Int = 0
    private var peerFireCooldownSec: Float = 0f
    var missionsCleared: Int = 0
    var campaignChapter: Int = 1
    var energyCap01: Float = 1.0f
    var maxBallisticAmmo: Int = 34
    var ballisticAmmo: Int = 34
    var maxMissileAmmo: Int = 18
    var missileAmmo: Int = 18
    var supplyDropCooldownSec: Float = 0f
    var activeBaseStatusBanner: String = ""
    var userAimActive: Boolean = false
    var autoTrackPausedCloseRange: Boolean = false
    var camFollowYawRad: Float = 0f
    val renderSyncLock = Any()
    val sparkPool = Array(64) { MechSparkParticle() }
    private var nextSparkIdx: Int = 0
    val duneDustPool = Array(42) { DuneWindDustWisp() }
    private var nextDuneDustIdx: Int = 0

    // Player Mech Kinematics & 2-Part Orientation (Legs + Torso Twist)
    var posX: Float = 0f
    var posY: Float = 0f
    var posZ: Float = 180f
    var velY: Float = 0f
    var grounded: Boolean = true
    var legYawRad: Float = 0f        // 0 = facing -Z
    var torsoYawOffsetRad: Float = 0f
    var torsoPitchRad: Float = 0f
    var legStridePhaseRad: Float = 0f
    var throttleInput: Float = 0f    // -0.5..1.0
    var turnInput: Float = 0f        // -1..1
    var torsoAimInputX: Float = 0f   // -1..1
    var torsoAimInputY: Float = 0f   // -1..1
    var smoothedTurnInput: Float = 0f
    var smoothedThrottleInput: Float = 0f
    var legTurnRateRadSec: Float = 0f
    var smoothedMoveSpeedMps: Float = 0f
    var smoothedAvoidSteerRad: Float = 0f
    var playerAvoidMemorySec: Float = 0f
    var smoothedCamEyeY: Float = 0f
    var smoothedTorsoAimX: Float = 0f
    var smoothedTorsoAimY: Float = 0f
    var lookYawDriftRad: Float = 0f  // Viewport drag-look offset
    var lookPitchDriftRad: Float = 0f
    var jumpJetHeld: Boolean = false
    var jumpFuel01: Float = 1.0f

    // Combat Vitals, Directional Limb Integrity & Tactile Shock State
    var hp: Float = 440f
    var maxHp: Float = 440f
    var headArmor01: Float = 1.0f
    var torsoArmor01: Float = 1.0f
    var leftArmArmor01: Float = 1.0f
    var rightArmArmor01: Float = 1.0f
    var legsArmor01: Float = 1.0f
    var camShakePitchRad: Float = 0f
    var camShakeVelPitch: Float = 0f
    var recoilPitchOffsetRad: Float = 0f
    private var prevStrideStepIdx: Int = 0
    private var plumeEmitAccumSec: Float = 0f
    var persistenceContext: Context? = null
    var heat01: Float = 0.08f
    var overheated: Boolean = false
    var overheatLockSec: Float = 0f
    var simTimeSec: Float = 0f

    // Stage 134 / Phase 1 Shared NOAA Weather Coupling (City rain/snow cryo bonus, Desert haboob dust, Jungle storm)
    var syncSharedNoaaWeather: Boolean = true
    var mechWeatherStorm01: Float = 0f
    var mechHaboobDust01: Float = 0f
    var mechSnowCryoBonus01: Float = 0f
    var mechRainActive01: Float = 0f
    var mechLightningFlash01: Float = 0f

    fun activeWeatherBadge(): String = when {
        !syncSharedNoaaWeather -> "WEATHER: OFF"
        mechSnowCryoBonus01 > 0.12f -> "❄ CRYO +${(mechSnowCryoBonus01 * 28f).roundToInt()}%"
        mechHaboobDust01 > 0.22f -> "🌪 HABOOB"
        mechRainActive01 > 0.18f -> "⛈ STORM +${(mechRainActive01 * 12f).roundToInt()}%"
        else -> "☀ CLEAR"
    }

    // Weapon Cooldowns & Target Lock
    var energyCooldownSec: Float = 0f
    var ballisticCooldownSec: Float = 0f
    var missileCooldownSec: Float = 0f
    var alphaCooldownSec: Float = 0f
    var lockedTargetIdx: Int = -1
    var lockedPeerId: String = ""
    var lockedObjectiveIdx: Int = -1

    // Mission Progress, Survival Gauntlet & Mech Bay Flow
    var missionActive: Boolean = true
    var missionVictory: Boolean = false
    var missionFailed: Boolean = false
    var inMechBayState: Boolean = false
    var pendingVictoryBayDialog: Boolean = false
    var pendingMissionFailedDialog: Boolean = false
    var pendingSurvivalScoreEntry: Boolean = false
    var survivalWave: Int = 1
    var survivalIntermissionSec: Float = 0f
    var survivalScore: Int = 0
    var survivalKills: Int = 0
    var lastClearedMissionTitle: String = ""
    var lastClearedRewardCr: Int = 0
    var missionTimerSec: Float = 0f
    var remainingHostiles: Int = 0
    var missionStatusBanner: String = "DEPLOYING..."
    var hudAlertBanner: String = ""
    var hudAlertTimerSec: Float = 0f

    val survivalLeaderboard: MutableList<MechLeaderboardEntry> = mutableListOf(
        MechLeaderboardEntry("SNV", 14800, 6, 24, "Titan"),
        MechLeaderboardEntry("ACE", 10600, 5, 18, "Siege"),
        MechLeaderboardEntry("VGD", 7400, 4, 13, "Vanguard"),
        MechLeaderboardEntry("KNT", 4600, 3, 9, "Vanguard"),
        MechLeaderboardEntry("SCT", 2200, 2, 5, "Scout"),
    )
    private var leaderboardLoaded: Boolean = false

    fun loadSurvivalLeaderboard(context: Context) {
        if (leaderboardLoaded) return
        leaderboardLoaded = true
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences("senvia_mech_leaderboard", Context.MODE_PRIVATE)
            val raw = prefs.getString("entries_v1", null) ?: return
            val arr = org.json.JSONArray(raw)
            if (arr.length() > 0) {
                survivalLeaderboard.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    survivalLeaderboard.add(
                        MechLeaderboardEntry(
                            initials = o.optString("init", "ACE").uppercase(Locale.US).take(3).ifEmpty { "ACE" },
                            score = o.optInt("score", 0),
                            wave = o.optInt("wave", 1),
                            kills = o.optInt("kills", 0),
                            chassisShort = o.optString("ch", "Mech"),
                        ),
                    )
                }
                survivalLeaderboard.sortByDescending { it.score }
            }
        }
    }

    fun recordSurvivalScore(context: Context, initialsRaw: String): Int {
        loadSurvivalLeaderboard(context)
        val clean = initialsRaw.uppercase(Locale.US).filter { it in 'A'..'Z' || it in '0'..'9' }.take(3).ifEmpty { "PLT" }
        val entry = MechLeaderboardEntry(
            initials = clean,
            score = survivalScore,
            wave = survivalWave,
            kills = survivalKills,
            chassisShort = chassis.shortLabel.take(10),
        )
        survivalLeaderboard.add(entry)
        survivalLeaderboard.sortByDescending { it.score }
        while (survivalLeaderboard.size > 10) survivalLeaderboard.removeAt(survivalLeaderboard.lastIndex)
        val rank = survivalLeaderboard.indexOfFirst { it === entry } + 1
        runCatching {
            val arr = org.json.JSONArray()
            for (e in survivalLeaderboard) {
                arr.put(
                    org.json.JSONObject()
                        .put("init", e.initials)
                        .put("score", e.score)
                        .put("wave", e.wave)
                        .put("kills", e.kills)
                        .put("ch", e.chassisShort),
                )
            }
            context.applicationContext.getSharedPreferences("senvia_mech_leaderboard", Context.MODE_PRIVATE)
                .edit().putString("entries_v1", arr.toString()).apply()
        }
        return rank
    }

    fun consumePendingFailedDialog(): Boolean {
        if (!pendingMissionFailedDialog) return false
        pendingMissionFailedDialog = false
        return true
    }

    fun consumePendingSurvivalScoreDialog(): Boolean {
        if (!pendingSurvivalScoreEntry) return false
        pendingSurvivalScoreEntry = false
        return true
    }

    // Convoy Route: Origin Point A ("DEPOT ALPHA") -> Destination Point B ("GATE OMEGA")
    val convoyOriginX: Float = -168f
    val convoyOriginZ: Float = -355f
    val convoyDestX: Float = 168f
    val convoyDestZ: Float = 345f
    private val convoyRoutePts = arrayOf(
        -168f to -355f,
        -92f to -180f,
        0f to -20f,
        88f to 165f,
        168f to 345f,
    )
    val convoyWaypointIdx: IntArray = IntArray(MAX_OBJECTIVES) { 1 }
    var convoyTransitProgress01: Float = 0f
    private val goAroundScratch = FloatArray(3)
    private val autoAvoidTurnPref = HashMap<Int, Float>(16)

    // 3D Camera Basis & Projection State
    var camEyeX: Float = 0f; var camEyeY: Float = 10f; var camEyeZ: Float = 190f
    var camFwdX: Float = 0f; var camFwdY: Float = 0f; var camFwdZ: Float = -1f
    var camRightX: Float = 1f; var camRightY: Float = 0f; var camRightZ: Float = 0f
    var camUpX: Float = 0f; var camUpY: Float = 1f; var camUpZ: Float = 0f
    var focalPx: Float = 620f

    val hostiles = Array(MAX_HOSTILES) { HostileMechUnit() }
    val props = Array(MAX_PROPS) { LocalePropStructure() }
    val objectives = Array(MAX_OBJECTIVES) { MissionEntityObjective() }
    val waypoints = Array(MAX_WAYPOINTS) { MechWaypointNode() }
    var activeWaypointIdx: Int = 0
    val shots = Array(MAX_SHOTS) { MechProjectileOrBeam() }
    val explosions = Array(MAX_EXPLOSIONS) { MechExplosionEffect() }
    val supplyZones = Array(MAX_SUPPLY_ZONES) { MechSupplyZone() }
    val viewMatrix = FloatArray(16)
    val projMatrix = FloatArray(16)
    val vpMatrix = FloatArray(16)
    private val aimConvScratch = FloatArray(3)
    private val aimDirScratch = FloatArray(3)
    private val shotDirScratch = FloatArray(3)
    private val hitPointScratch = FloatArray(3)
    private val envHitScratch = FloatArray(3)

    init {
        deployMission(resetTimer = true)
    }

    fun saveCampaignProfile(ctx: Context? = persistenceContext) {
        val c = ctx ?: return
        val prefs = c.getSharedPreferences("senvia_mechwarrior_campaign_v2", Context.MODE_PRIVATE)
        prefs.edit()
            .putInt("salvageCredits", salvageCredits)
            .putInt("salvageTons", salvageTons)
            .putInt("killsTotal", killsTotal)
            .putInt("missionsCleared", missionsCleared)
            .putInt("campaignChapter", campaignChapter)
            .putInt("recoveredWeaponsCount", recoveredWeaponsCount)
            .putInt("recoveredAmmoTotal", recoveredAmmoTotal)
            .putString("chassisId", chassis.id)
            .putString("unlockedChassisCsv", unlockedChassisIds.joinToString(","))
            .putString("localeId", locale.id)
            .putString("missionId", missionType.id)
            .putInt("upg0", upgradeLevels[0])
            .putInt("upg1", upgradeLevels[1])
            .putInt("upg2", upgradeLevels[2])
            .putInt("upg3", upgradeLevels[3])
            .putInt("upg4", upgradeLevels[4])
            .putInt("upg5", upgradeLevels[5])
            .apply()
    }

    fun loadCampaignProfile(ctx: Context) {
        persistenceContext = ctx.applicationContext
        val prefs = ctx.getSharedPreferences("senvia_mechwarrior_campaign_v2", Context.MODE_PRIVATE)
        if (!prefs.contains("salvageCredits")) return
        salvageCredits = prefs.getInt("salvageCredits", salvageCredits)
        salvageTons = prefs.getInt("salvageTons", salvageTons)
        killsTotal = prefs.getInt("killsTotal", killsTotal)
        missionsCleared = prefs.getInt("missionsCleared", missionsCleared)
        campaignChapter = prefs.getInt("campaignChapter", campaignChapter)
        recoveredWeaponsCount = prefs.getInt("recoveredWeaponsCount", recoveredWeaponsCount)
        recoveredAmmoTotal = prefs.getInt("recoveredAmmoTotal", recoveredAmmoTotal)
        for (i in 0..5) {
            upgradeLevels[i] = prefs.getInt("upg$i", upgradeLevels[i]).coerceIn(1, MAX_UPGRADE_TIER)
        }
        unlockedChassisIds.clear()
        unlockedChassisIds.add(MechChassisClass.LIGHT_SCOUT.id)
        val csv = prefs.getString("unlockedChassisCsv", null)
        if (!csv.isNullOrBlank()) {
            for (tok in csv.split(",")) {
                val clean = tok.trim()
                if (clean.isNotEmpty()) unlockedChassisIds.add(clean)
            }
        }
        val savedChassis = prefs.getString("chassisId", null)
        MechChassisClass.values().firstOrNull { it.id == savedChassis }?.let {
            unlockedChassisIds.add(it.id)
            chassis = it
        }
        val savedLocale = prefs.getString("localeId", null)
        MechCombatLocale.values().firstOrNull { it.id == savedLocale }?.let { locale = it }
        val savedMission = prefs.getString("missionId", null)
        MechMissionType.values().firstOrNull { it.id == savedMission }?.let { missionType = it }
        deployMission(resetTimer = true)
    }

    fun resetCampaignProfile(ctx: Context? = persistenceContext) {
        ctx?.getSharedPreferences("senvia_mechwarrior_campaign_v2", Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
        for (i in 0..5) upgradeLevels[i] = 1
        salvageCredits = 950
        salvageTons = 0
        killsTotal = 0
        missionsCleared = 0
        campaignChapter = 1
        recoveredWeaponsCount = 0
        recoveredAmmoTotal = 0
        unlockedChassisIds.clear()
        unlockedChassisIds.add(MechChassisClass.LIGHT_SCOUT.id)
        chassis = MechChassisClass.LIGHT_SCOUT
        locale = MechCombatLocale.CYBER_CITY
        missionType = MechMissionType.SKIRMISH
        deployMission(resetTimer = true)
    }

    fun effectiveMaxSpeedMps(): Float {
        val mobLvl = upgradeLevels[MechUpgradeModule.MYOMER_JUMP_JETS.index]
        val legScale = if (legsArmor01 <= 0.05f) 0.45f else 1.0f
        val cadMech = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.MECH_WARRIOR,
        )
        val cadMassScale = if (cadMech != null) {
            (chassis.tonnage * 1000.0f / cadMech.massKg.coerceIn(4500f, 120000f)).coerceIn(0.65f, 1.38f)
        } else 1.0f
        return chassis.maxSpeedMps * (1.0f + 0.08f * (mobLvl - 1)) * legScale * cadMassScale
    }

    fun effectiveMaxHp(): Float {
        val armorLvl = upgradeLevels[MechUpgradeModule.REACTIVE_ARMOR.index]
        val cadMech = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.MECH_WARRIOR,
        )
        val cadYieldScale = if (cadMech != null) {
            (cadMech.material.yieldStrengthMpa / 450.0f).coerceIn(0.72f, 1.65f)
        } else 1.0f
        return chassis.baseArmorHp * (1.0f + 0.16f * (armorLvl - 1)) * cadYieldScale
    }

    fun effectiveCoolingPerSec(): Float {
        val hsLvl = upgradeLevels[MechUpgradeModule.CRYO_HEAT_SINKS.index]
        val cadMech = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
            com.senvia.workspace.cad.CadSimHotSwapTarget.MECH_WARRIOR,
        )
        val cadThermalScale = if (cadMech != null) {
            (0.75f + cadMech.material.thermalConductivityWmK / 180.0f).coerceIn(0.75f, 1.68f)
        } else 1.0f
        val envThermalScale = if (syncSharedNoaaWeather) {
            (1.0f + 0.28f * mechSnowCryoBonus01 + 0.12f * mechRainActive01 - 0.08f * mechHaboobDust01).coerceIn(0.85f, 1.35f)
        } else 1.0f
        return (0.14f + 0.045f * (hsLvl - 1)) * cadThermalScale * envThermalScale
    }

    fun effectiveMaxBallisticAmmo(): Int =
        chassis.baseBallisticAmmo + (upgradeLevels[MechUpgradeModule.BALLISTIC_GAUSS.index] - 1) * 10

    fun effectiveMaxMissileAmmo(): Int =
        chassis.baseMissileAmmo + (upgradeLevels[MechUpgradeModule.MISSILE_PODS.index] - 1) * 6

    fun buyBallisticAmmo(): Pair<Boolean, String> {
        val cost = 140
        maxBallisticAmmo = effectiveMaxBallisticAmmo()
        if (ballisticAmmo >= maxBallisticAmmo) return false to "AC/Gauss Ammo Full ($ballisticAmmo/$maxBallisticAmmo)"
        if (salvageCredits < cost) return false to "Need $cost CR (Have $salvageCredits CR)"
        salvageCredits -= cost
        ballisticAmmo = (ballisticAmmo + 20).coerceAtMost(maxBallisticAmmo)
        saveCampaignProfile()
        return true to "Purchased +20 AC/Gauss ($ballisticAmmo/$maxBallisticAmmo)"
    }

    fun buyMissileAmmo(): Pair<Boolean, String> {
        val cost = 180
        maxMissileAmmo = effectiveMaxMissileAmmo()
        if (missileAmmo >= maxMissileAmmo) return false to "LRM Pods Full ($missileAmmo/$maxMissileAmmo)"
        if (salvageCredits < cost) return false to "Need $cost CR (Have $salvageCredits CR)"
        salvageCredits -= cost
        missileAmmo = (missileAmmo + 12).coerceAtMost(maxMissileAmmo)
        saveCampaignProfile()
        return true to "Purchased +12 LRM Missiles ($missileAmmo/$maxMissileAmmo)"
    }

    fun repairAndRearmInBay(): Pair<Boolean, String> {
        val cost = 220
        maxBallisticAmmo = effectiveMaxBallisticAmmo()
        maxMissileAmmo = effectiveMaxMissileAmmo()
        val limbsFull = headArmor01 >= 0.99f && torsoArmor01 >= 0.99f &&
            leftArmArmor01 >= 0.99f && rightArmArmor01 >= 0.99f && legsArmor01 >= 0.99f
        if (hp >= maxHp * 0.99f && limbsFull && ballisticAmmo >= maxBallisticAmmo && missileAmmo >= maxMissileAmmo) {
            return false to "Chassis & Ordnance Already Full"
        }
        if (salvageCredits < cost) return false to "Need $cost CR (Have $salvageCredits CR)"
        salvageCredits -= cost
        hp = maxHp
        headArmor01 = 1f; torsoArmor01 = 1f; leftArmArmor01 = 1f; rightArmArmor01 = 1f; legsArmor01 = 1f
        ballisticAmmo = maxBallisticAmmo
        missileAmmo = maxMissileAmmo
        saveCampaignProfile()
        return true to "Bay Repair & Full Rearm Complete!"
    }

    fun callOrbitalSupplyDrop(freeDrop: Boolean = false): Pair<Boolean, String> {
        if (!freeDrop && supplyDropCooldownSec > 0.01f) {
            val remSec = supplyDropCooldownSec.roundToInt().coerceAtLeast(1)
            val mm = remSec / 60
            val ss = remSec % 60
            val msg = String.format(Locale.US, "SUPPLY DROP RECHARGING %02d:%02d", mm, ss)
            hudAlertBanner = "⏳ $msg"
            hudAlertTimerSec = 2.0f
            return false to msg
        }
        val slot = supplyZones.firstOrNull { !it.active || (it.isAirdrop && it.supplyReserve01 <= 0.05f) } ?: supplyZones[2]
        if (!freeDrop) {
            supplyDropCooldownSec = SUPPLY_DROP_COOLDOWN_SEC
        }
        val fwdX = sin(legYawRad)
        val fwdZ = -cos(legYawRad)
        val dropDist = if (freeDrop) 78f else 48f
        val dx = (posX + fwdX * dropDist).coerceIn(-WORLD_HALF_EXTENT_M + 40f, WORLD_HALF_EXTENT_M - 40f)
        val dz = (posZ + fwdZ * dropDist).coerceIn(-WORLD_HALF_EXTENT_M + 40f, WORLD_HALF_EXTENT_M - 40f)
        slot.active = true
        slot.isFriendly = true
        slot.isAirdrop = true
        slot.isSalvageCrate = false
        slot.crateSalvageCredits = 0
        slot.crateAcAmmo = 0
        slot.crateLrmAmmo = 0
        slot.crateWeaponModuleIdx = -1
        slot.crateWeaponLabel = ""
        slot.brokenOpen = false
        slot.openAnim01 = 0f
        slot.openFadeSec = 0f
        slot.posX = dx
        slot.posZ = dz
        slot.posY = terrainHeightAt(dx, dz)
        slot.dropAltitudeM = 95f
        slot.radiusM = 20f
        slot.supplyReserve01 = 1.0f
        slot.label = "ORBITAL AIRDROP"
        hudAlertBanner = "🪂 ORBITAL SUPPLY POD INBOUND (${dropDist.roundToInt()}m AHEAD)"
        hudAlertTimerSec = 3.2f
        SimProceduralSoundEngine.triggerHardDockLatchClunk()
        return true to "Orbital Airdrop Incoming!"
    }

    fun upgradeCostFor(mod: MechUpgradeModule): Int {
        val lvl = upgradeLevels[mod.index]
        return if (mod.usesSalvageTonnage) {
            mod.baseCostTons + (lvl - 1) * 6
        } else {
            mod.baseCostCr + (lvl - 1) * 180
        }
    }

    fun upgradeCostUnit(mod: MechUpgradeModule): String =
        if (mod.usesSalvageTonnage) "T" else "CR"

    fun canAffordUpgrade(mod: MechUpgradeModule): Boolean {
        val cost = upgradeCostFor(mod)
        return if (mod.usesSalvageTonnage) salvageTons >= cost else salvageCredits >= cost
    }

    fun upgradeModule(mod: MechUpgradeModule): Pair<Boolean, String> {
        val cur = upgradeLevels[mod.index]
        if (cur >= MAX_UPGRADE_TIER) {
            return false to "${mod.shortLabel} already MAX Tier $MAX_UPGRADE_TIER"
        }
        val cost = upgradeCostFor(mod)
        if (mod.usesSalvageTonnage) {
            if (salvageTons < cost) {
                return false to "Need ${cost}T Salvage (Have ${salvageTons}T)"
            }
            salvageTons -= cost
        } else {
            if (salvageCredits < cost) {
                return false to "Need $cost CR (Have $salvageCredits CR)"
            }
            salvageCredits -= cost
        }
        upgradeLevels[mod.index] = cur + 1
        if (mod == MechUpgradeModule.REACTIVE_ARMOR) {
            val newMax = effectiveMaxHp()
            val delta = newMax - maxHp
            maxHp = newMax
            hp = (hp + delta + newMax * 0.25f).coerceAtMost(maxHp)
            headArmor01 = (headArmor01 + 0.35f).coerceAtMost(1f)
            torsoArmor01 = (torsoArmor01 + 0.35f).coerceAtMost(1f)
            leftArmArmor01 = (leftArmArmor01 + 0.35f).coerceAtMost(1f)
            rightArmArmor01 = (rightArmArmor01 + 0.35f).coerceAtMost(1f)
            legsArmor01 = (legsArmor01 + 0.35f).coerceAtMost(1f)
        }
        val newLvl = upgradeLevels[mod.index]
        val tierLabel = mod.tierNames[(newLvl - 1).coerceIn(0, mod.tierNames.lastIndex)]
        hudAlertBanner = "UPGRADED: $tierLabel (T$newLvl)"
        hudAlertTimerSec = 3.2f
        saveCampaignProfile()
        SimProceduralSoundEngine.triggerHardDockLatchClunk()
        return true to "Upgraded ${mod.shortLabel} to T$newLvl ($tierLabel)"
    }

    fun isChassisUnlocked(c: MechChassisClass): Boolean =
        c.unlockSalvageTons <= 0 || unlockedChassisIds.contains(c.id)

    fun nextUnlockedChassis(): MechChassisClass {
        val unlocked = MechChassisClass.values().filter { isChassisUnlocked(it) }
        if (unlocked.size <= 1) return chassis
        val idx = unlocked.indexOf(chassis).coerceAtLeast(0)
        return unlocked[(idx + 1) % unlocked.size]
    }

    fun unlockChassisWithSalvage(c: MechChassisClass): Pair<Boolean, String> {
        if (isChassisUnlocked(c)) {
            selectChassis(c, preserveHpFrac = false)
            return true to "${c.shortLabel} already unlocked — deployed!"
        }
        if (salvageTons < c.unlockSalvageTons) {
            val need = c.unlockSalvageTons - salvageTons
            return false to "Need ${c.unlockSalvageTons}T Salvage (${need}T more) to reconstruct ${c.title}"
        }
        salvageTons -= c.unlockSalvageTons
        unlockedChassisIds.add(c.id)
        selectChassis(c, preserveHpFrac = false)
        hudAlertBanner = "SALVAGE CHASSIS UNLOCKED: ${c.title}"
        hudAlertTimerSec = 3.8f
        SimProceduralSoundEngine.triggerHardDockLatchClunk()
        saveCampaignProfile()
        return true to "Unlocked & deployed ${c.title} for ${c.unlockSalvageTons}T salvage!"
    }

    fun selectChassis(nextChassis: MechChassisClass, preserveHpFrac: Boolean = false, forceUnlock: Boolean = false) {
        if (forceUnlock) unlockedChassisIds.add(nextChassis.id)
        if (!isChassisUnlocked(nextChassis)) {
            hudAlertBanner = "LOCKED: ${nextChassis.shortLabel} needs ${nextChassis.unlockSalvageTons}T Salvage in Mech Bay"
            hudAlertTimerSec = 3.0f
            return
        }
        val prevFrac = if (maxHp > 1f) (hp / maxHp).coerceIn(0.25f, 1f) else 1f
        chassis = nextChassis
        maxHp = effectiveMaxHp()
        hp = if (preserveHpFrac) maxHp * prevFrac else maxHp
        if (!preserveHpFrac) {
            headArmor01 = 1f; torsoArmor01 = 1f; leftArmArmor01 = 1f; rightArmArmor01 = 1f; legsArmor01 = 1f
        }
        maxBallisticAmmo = effectiveMaxBallisticAmmo()
        maxMissileAmmo = effectiveMaxMissileAmmo()
        ballisticAmmo = ballisticAmmo.coerceAtMost(maxBallisticAmmo)
        missileAmmo = missileAmmo.coerceAtMost(maxMissileAmmo)
        hudAlertBanner = "CHASSIS DEPLOYED: ${chassis.title}"
        hudAlertTimerSec = 2.6f
        saveCampaignProfile()
    }

    fun selectLocale(nextLocale: MechCombatLocale) {
        locale = nextLocale
        deployMission(resetTimer = true)
        saveCampaignProfile()
    }

    fun selectMission(nextMission: MechMissionType) {
        missionType = nextMission
        deployMission(resetTimer = true)
        saveCampaignProfile()
    }

    fun terrainHeightAt(x: Float, z: Float): Float {
        return when (locale) {
            MechCombatLocale.CYBER_CITY -> {
                // Flat avenues & plazas with gentle perimeter embankments & highway ramp terraces
                val roadMask = (abs(sin(x * 0.042f)) < 0.22f || abs(sin(z * 0.042f)) < 0.22f)
                val plaza = if (roadMask) 0.0f else (0.35f + 0.25f * sin(x * 0.02f) * cos(z * 0.02f))
                val rEdge = (max(abs(x), abs(z)) - 310f).coerceAtLeast(0f) * 0.16f
                plaza + rEdge
            }
            MechCombatLocale.MOUNTAIN_DESERT_VALLEY -> {
                // Carved canyon valley floor + sandstone flanks + asymmetric aeolian windward/leeward sand dunes
                val canyonFloor = sin(x * 0.011f) * 2.6f + cos(z * 0.014f) * 2.2f
                val flankDist = abs(x + sin(z * 0.008f) * 42f)
                val canyonWall = ((flankDist - 95f) / 145f).coerceIn(0f, 1.5f)
                val mountainRise = canyonWall * canyonWall * 40f * (0.65f + 0.35f * sin(x * 0.025f + z * 0.019f))
                val uWind1 = x * 0.022f + z * 0.013f
                val asymDune1 = (sin(uWind1) + 0.34f * sin(2.0f * uWind1 - 0.45f)) * 7.4f
                val uWind2 = z * 0.029f - x * 0.011f + 0.85f
                val asymDune2 = (sin(uWind2) + 0.28f * sin(2.0f * uWind2 - 0.40f)) * 4.1f
                val crestHorn = cos((x * 0.017f - z * 0.021f) + sin(x * 0.009f) * 0.8f) * 2.4f
                val microRipple = sin(uWind1 * 8.5f + cos(z * 0.05f) * 1.2f) * 0.28f
                (canyonFloor + mountainRise + asymDune1 + asymDune2 + crestHorn + microRipple).coerceIn(-7f, 72f)
            }
            MechCombatLocale.TROPICAL_JUNGLE -> {
                // Winding tropical river valley floor + terraced emerald jungle foothills
                val riverCenter = sin(z * 0.010f) * 65f
                val dRiver = abs(x - riverCenter)
                val riverBed = if (dRiver < 22f) -2.2f * (1f - dRiver / 22f) else 0f
                val hills = ((dRiver - 26f) / 170f).coerceIn(0f, 1.2f)
                val ridge = hills * hills * 24f + sin(x * 0.022f) * cos(z * 0.018f) * 3.8f
                (riverBed + ridge).coerceIn(-2.5f, 34f)
            }
        }
    }

    fun terrainSlopeShadeAt(x: Float, z: Float): Float {
        val eps = 8.5f
        val hL = terrainHeightAt(x - eps, z)
        val hR = terrainHeightAt(x + eps, z)
        val hD = terrainHeightAt(x, z - eps)
        val hU = terrainHeightAt(x, z + eps)
        val nx = hL - hR
        val ny = 2.0f * eps
        val nz = hD - hU
        val invLen = 1.0f / sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
        // Normalized sun direction ~(0.55, 0.72, 0.42) -> unit (0.551, 0.721, 0.421)
        val ndotl = (nx * 0.551f + ny * 0.721f + nz * 0.421f) * invLen
        val yMid = 0.25f * (hL + hR + hD + hU)
        return (0.48f + max(0f, ndotl) * 0.66f + (yMid / 95f) * 0.14f).coerceIn(0.46f, 1.26f)
    }

    private fun seededHash01(seed: Int): Float {
        var h = seed * 374761393 + 0x5EED174
        h = (h xor (h ushr 13)) * 1274126177
        return ((h ushr 16) and 0xFFFF) / 65535f
    }

    fun terrainSurfaceColorAt(wx: Float, wz: Float): Int {
        return when (locale) {
            MechCombatLocale.MOUNTAIN_DESERT_VALLEY -> {
                val uWind1 = wx * 0.022f + wz * 0.013f
                val elevNorm = ((terrainHeightAt(wx, wz) + 5f) / 38f).coerceIn(0f, 1f)
                val rippleHi = (0.5f + 0.5f * sin(uWind1 * 8.5f + cos(wz * 0.05f) * 1.2f)) * 0.14f
                val t = (0.25f + 0.62f * elevNorm + rippleHi).coerceIn(0f, 1f)
                val r = (150f + (216f - 150f) * t).roundToInt().coerceIn(0, 255)
                val g = (84f + (158f - 84f) * t).roundToInt().coerceIn(0, 255)
                val b = (48f + (91f - 48f) * t).roundToInt().coerceIn(0, 255)
                Color.rgb(r, g, b)
            }
            MechCombatLocale.TROPICAL_JUNGLE -> {
                val riverCenter = sin(wz * 0.010f) * 65f
                val dRiver = abs(wx - riverCenter)
                val moist = (1f - dRiver / 32f).coerceIn(0f, 1f)
                val patch = 0.5f + 0.5f * sin(wx * 0.031f + cos(wz * 0.027f) * 0.9f)
                val t = (0.35f + 0.50f * patch - 0.35f * moist).coerceIn(0f, 1f)
                val r = (27f + (48f - 27f) * t + moist * 22f).roundToInt().coerceIn(0, 255)
                val g = (62f + (96f - 62f) * t - moist * 8f).roundToInt().coerceIn(0, 255)
                val b = (40f + (58f - 40f) * t + moist * 24f).roundToInt().coerceIn(0, 255)
                Color.rgb(r, g, b)
            }
            MechCombatLocale.CYBER_CITY -> {
                val roadMask = abs(sin(wx * 0.042f)) < 0.22f || abs(sin(wz * 0.042f)) < 0.22f
                if (roadMask) {
                    locale.groundPrimaryArgb
                } else {
                    val tx = kotlin.math.floor(wx / 20f).toInt()
                    val tz = kotlin.math.floor(wz / 20f).toInt()
                    if (((tx + tz) and 1) == 0) locale.groundSecondaryArgb else 0xFF1F2B3D.toInt()
                }
            }
        }
    }

    private fun solidPropCylinderRadius(p: LocalePropStructure): Float = when (p.kind) {
        0 -> max(p.widthX, p.depthZ) * 0.54f
        1 -> 3.6f
        3 -> max(2.2f, p.widthX * 0.24f)
        4 -> 1.6f
        5 -> max(2.4f, p.widthX * 0.36f)
        else -> 0f
    }

    private fun pointInsideSolidProp(px: Float, py: Float, pz: Float): Boolean {
        for (p in props) {
            if (!p.active || p.kind == 2) continue
            when (p.kind) {
                1 -> {
                    // Elevated highway overpass deck & twin abutment piers
                    val onDeck = abs(px - p.posX) <= p.widthX * 0.5f &&
                        abs(pz - p.posZ) <= p.depthZ * 0.5f &&
                        py >= p.posY - p.heightY * 0.55f &&
                        py <= p.posY + p.heightY * 0.55f
                    if (onDeck) return true
                    val pierOff = p.widthX * 0.44f
                    val dxL = px - (p.posX - pierOff); val dxR = px - (p.posX + pierOff); val dzP = pz - p.posZ
                    if ((dxL * dxL + dzP * dzP <= 12.25f || dxR * dxR + dzP * dzP <= 12.25f) &&
                        py >= p.posY - 14f && py <= p.posY + p.heightY * 0.5f
                    ) return true
                }
                0 -> {
                    // Solid arcology skyscraper AABB
                    if (abs(px - p.posX) <= p.widthX * 0.5f &&
                        abs(pz - p.posZ) <= p.depthZ * 0.5f &&
                        py >= p.posY && py <= p.posY + p.heightY
                    ) return true
                }
                else -> {
                    // Tree trunk / Oasis palm / Sandstone spire cylinder
                    val trunkR = solidPropCylinderRadius(p)
                    val dx = px - p.posX; val dz = pz - p.posZ
                    if (trunkR > 0f && dx * dx + dz * dz <= trunkR * trunkR && py >= p.posY && py <= p.posY + p.heightY * 0.94f) {
                        return true
                    }
                }
            }
        }
        return false
    }

    fun raycastEnvironmentLimit(
        sx: Float, sy: Float, sz: Float,
        rx: Float, ry: Float, rz: Float,
        maxDist: Float,
    ): Float {
        var best = maxDist
        // 1) Analytic cylinder / slab intersection against solid props
        for (p in props) {
            if (!p.active || p.kind == 2) continue
            val boundR = if (p.kind == 1) max(p.widthX, p.depthZ) * 0.55f else max(p.widthX, p.depthZ) * 0.72f
            val vx = p.posX - sx; val vz = p.posZ - sz
            val proj = vx * rx + vz * rz
            if (proj < 1.5f || proj - boundR > best) continue
            val tStart = max(1.5f, proj - boundR)
            val tEnd = min(best, proj + boundR)
            if (tEnd <= tStart) continue
            val steps = 6
            val stepLen = (tEnd - tStart) / steps
            for (k in 0..steps) {
                val t = tStart + stepLen * k
                if (pointInsideSolidProp(sx + rx * t, sy + ry * t, sz + rz * t)) {
                    best = t
                    break
                }
            }
        }
        // 2) Terrain heightfield raymarch + binary refinement
        val samples = 28
        val dtM = best / samples
        var prevT = 1.5f
        for (i in 1..samples) {
            val t = dtM * i
            if (t <= 1.5f) continue
            val wx = sx + rx * t
            val wy = sy + ry * t
            val wz = sz + rz * t
            if (wy <= terrainHeightAt(wx, wz) + 0.08f) {
                var lo = prevT
                var hi = t
                for (b in 0 until 4) {
                    val mid = 0.5f * (lo + hi)
                    if (sy + ry * mid <= terrainHeightAt(sx + rx * mid, sz + rz * mid) + 0.08f) hi = mid else lo = mid
                }
                best = min(best, hi)
                break
            }
            prevT = t
        }
        return best
    }

    private fun segmentHitsEnvironment(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        outHit: FloatArray,
    ): Boolean {
        for (k in 1..3) {
            val t = k / 3.0f
            val px = ax + (bx - ax) * t
            val py = ay + (by - ay) * t
            val pz = az + (bz - az) * t
            val gy = terrainHeightAt(px, pz)
            if (py <= gy + 0.12f) {
                outHit[0] = px; outHit[1] = gy + 0.15f; outHit[2] = pz
                return true
            }
            if (pointInsideSolidProp(px, py, pz)) {
                outHit[0] = px; outHit[1] = py; outHit[2] = pz
                return true
            }
        }
        return false
    }

    fun deployMission(resetTimer: Boolean = true) {
        posX = 0f
        posZ = 320f
        posY = terrainHeightAt(posX, posZ)
        velY = 0f
        grounded = true
        legYawRad = 0f
        camFollowYawRad = 0f
        torsoYawOffsetRad = 0f
        torsoPitchRad = 0f
        lookYawDriftRad = 0f
        lookPitchDriftRad = 0f
        throttleInput = 0f
        turnInput = 0f
        smoothedTurnInput = 0f
        smoothedThrottleInput = 0f
        legTurnRateRadSec = 0f
        smoothedMoveSpeedMps = 0f
        smoothedAvoidSteerRad = 0f
        playerAvoidMemorySec = 0f
        smoothedCamEyeY = posY + chassis.heightM * 1.14f
        smoothedTorsoAimX = 0f
        smoothedTorsoAimY = 0f
        maxHp = effectiveMaxHp()
        hp = maxHp
        headArmor01 = 1f
        torsoArmor01 = 1f
        leftArmArmor01 = 1f
        rightArmArmor01 = 1f
        legsArmor01 = 1f
        camShakePitchRad = 0f
        camShakeVelPitch = 0f
        recoilPitchOffsetRad = 0f
        plumeEmitAccumSec = 0f
        energyCap01 = 1.0f
        maxBallisticAmmo = effectiveMaxBallisticAmmo()
        maxMissileAmmo = effectiveMaxMissileAmmo()
        ballisticAmmo = maxBallisticAmmo
        missileAmmo = maxMissileAmmo
        supplyDropCooldownSec = 0f
        activeBaseStatusBanner = ""
        heat01 = 0.06f
        overheated = false
        overheatLockSec = 0f
        jumpFuel01 = 1f
        energyCooldownSec = 0f
        ballisticCooldownSec = 0f
        missileCooldownSec = 0f
        alphaCooldownSec = 0f
        lockedTargetIdx = -1
        lockedObjectiveIdx = -1
        activeWaypointIdx = 0
        missionActive = true
        missionVictory = false
        missionFailed = false
        inMechBayState = false
        pendingVictoryBayDialog = false
        pendingMissionFailedDialog = false
        pendingSurvivalScoreEntry = false
        survivalWave = 1
        survivalIntermissionSec = 0f
        survivalScore = 0
        survivalKills = 0
        convoyTransitProgress01 = 0f
        for (k in convoyWaypointIdx.indices) convoyWaypointIdx[k] = 1
        if (resetTimer) missionTimerSec = 0f

        for (s in shots) s.active = false
        for (e in explosions) e.active = false
        for (sp in sparkPool) sp.active = false
        for (dw in duneDustPool) dw.active = false
        for (o in objectives) o.active = false
        for (h in hostiles) {
            h.active = false
            h.botAmmoReserve = 90
            h.botReloadTimerSec = 0f
        }
        for (w in waypoints) w.active = false
        for (z in supplyZones) {
            z.active = false
            z.brokenOpen = false
            z.openAnim01 = 0f
            z.openFadeSec = 0f
        }

        seedLocaleProps()
        seedMissionEntities()
        seedTeamBasesAndAirdrops()
        seedWaypoints()
        cycleTargetLock()
        hudAlertBanner = "${missionType.shortLabel} // ${locale.shortLabel}"
        hudAlertTimerSec = 3.2f
    }

    private fun seedTeamBasesAndAirdrops() {
        // Allied Repair/Resupply Base or Mission Orbital Airdrop + Enemy Depot
        if (missionType.usesOrbitalAirdrop) {
            callOrbitalSupplyDrop(freeDrop = true)
        } else {
            supplyZones[0].apply {
                active = true; isFriendly = true; isAirdrop = false
                posX = -32f; posZ = 270f; posY = terrainHeightAt(posX, posZ)
                dropAltitudeM = 0f; radiusM = 28f; supplyReserve01 = 1f; label = "ALLIED FOB ALPHA"
            }
        }
        supplyZones[1].apply {
            active = true; isFriendly = false; isAirdrop = false
            posX = 34f; posZ = -380f; posY = terrainHeightAt(posX, posZ)
            dropAltitudeM = 0f; radiusM = 26f; supplyReserve01 = 1f; label = "IRON PACT DEPOT"
        }
    }

    private fun seedLocaleProps() {
        for (p in props) p.active = false
        var idx = 0
        var rng = 0x5EED174 + locale.ordinal * 4099
        fun nextRand(): Float {
            rng = (rng * 1103515245 + 12345) and 0x7FFFFFFF
            return ((rng ushr 12) and 0xFFFF) / 65535f
        }

        when (locale) {
            MechCombatLocale.CYBER_CITY -> {
                val blockSpacing = 62f
                for (gx in -5..5) {
                    for (gz in -5..5) {
                        if (abs(gx) <= 1 && gz >= 2) continue // Player south avenue clear
                        if (abs(gx) == 0 && abs(gz) <= 1) continue // Center combat plaza
                        if (((gx * 7 + gz * 13) and 1) == 0 && idx < MAX_PROPS - 4) {
                            val pr = props[idx++]
                            pr.active = true
                            pr.kind = 0
                            pr.posX = gx * blockSpacing + 22f * (if (gx >= 0) 1f else -1f)
                            pr.posZ = gz * blockSpacing
                            pr.posY = terrainHeightAt(pr.posX, pr.posZ)
                            pr.widthX = 16f + nextRand() * 14f
                            pr.depthZ = 16f + nextRand() * 14f
                            // Mix climbable mid-rise terraces (12..24m) near plaza/skybridges with tall skyscrapers (26..58m)
                            val nearCore = abs(gx) <= 2 && abs(gz) <= 2
                            pr.heightY = if (nearCore) (12f + nextRand() * 13f) else (22f + nextRand() * 38f)
                            pr.yawRad = 0f
                            pr.primaryArgb = if ((idx % 3) == 0) 0xFF1E293B.toInt() else 0xFF283548.toInt()
                            pr.accentArgb = when (idx % 4) {
                                0 -> 0xFF00F0FF.toInt()
                                1 -> 0xFFF43F5E.toInt()
                                2 -> 0xFFFACC15.toInt()
                                else -> 0xFF34D399.toInt()
                            }
                        }
                    }
                }
                // 3 Main Horizontal Skybridges (12.5m deck) + 2 Upper Connecting Skybridges (22.0m deck) for aerial rooftop/bridge landings!
                val bridgeSpecs = arrayOf(
                    Triple(0f, -180f, 12.5f),
                    Triple(0f, -30f, 12.5f),
                    Triple(0f, 120f, 12.5f),
                    Triple(-62f, -92f, 22.0f),
                    Triple(62f, 48f, 22.0f),
                )
                for (b in bridgeSpecs.indices) {
                    if (idx < MAX_PROPS) {
                        val pr = props[idx++]
                        pr.active = true
                        pr.kind = 1
                        pr.posX = bridgeSpecs[b].first
                        pr.posZ = bridgeSpecs[b].second
                        pr.posY = bridgeSpecs[b].third
                        pr.widthX = if (b < 3) 104f else 68f
                        pr.depthZ = 12f
                        pr.heightY = 2.6f
                        pr.primaryArgb = 0xFF334155.toInt()
                        pr.accentArgb = 0xFF38BDF8.toInt()
                    }
                }
            }

            MechCombatLocale.MOUNTAIN_DESERT_VALLEY -> {
                // Sinusoidal dunes are modeled directly in continuous `terrainHeightAt(x, z)` so mechs walk over every dune crest!
                // Solid sandstone monolith spires (kind = 5) on outer valley ridges + Desert Oasis Palm Trees (kind = 4)
                for (i in 0 until 24) {
                    if (idx >= MAX_PROPS) break
                    val side = if ((i and 1) == 0) -1f else 1f
                    val px = side * (72f + nextRand() * 290f)
                    val pz = (nextRand() - 0.5f) * 860f
                    if (hypot(px - posX, pz - posZ) < 42f) continue
                    val pr = props[idx++]
                    pr.active = true
                    pr.kind = 5 // Solid carved sandstone spire / canyon outcrop
                    pr.posX = px
                    pr.posZ = pz
                    pr.posY = terrainHeightAt(px, pz) - 0.8f
                    pr.widthX = 8.5f + nextRand() * 7.5f
                    pr.depthZ = pr.widthX * (0.85f + nextRand() * 0.3f)
                    pr.heightY = 14f + nextRand() * 16f
                    pr.yawRad = nextRand() * PI.toFloat()
                    pr.primaryArgb = if ((i and 1) == 0) 0xFFB86B35.toInt() else 0xFFA2592B.toInt()
                    pr.accentArgb = 0xFFD9935B.toInt()
                }
                for (i in 0 until 54) {
                    if (idx >= MAX_PROPS) break
                    val px = (nextRand() - 0.5f) * 860f
                    val pz = (nextRand() - 0.5f) * 860f
                    if (hypot(px - posX, pz - posZ) < 34f) continue
                    val pr = props[idx++]
                    pr.active = true
                    pr.kind = 4 // Desert Oasis Palm Tree (ringed curved trunk + radiating fronds)
                    pr.posX = px
                    pr.posZ = pz
                    pr.posY = terrainHeightAt(px, pz)
                    pr.widthX = 7.5f + nextRand() * 4.5f
                    pr.depthZ = pr.widthX
                    pr.heightY = 14f + nextRand() * 11f
                    pr.yawRad = nextRand() * 2f * PI.toFloat()
                    pr.primaryArgb = 0xFF7C5230.toInt()
                    pr.accentArgb = if ((i and 1) == 0) 0xFF2D8A4E.toInt() else 0xFF3DA35D.toInt()
                }
            }

            MechCombatLocale.TROPICAL_JUNGLE -> {
                // Organic multi-tier Canopy Jungle Trees only (kind = 3)
                for (i in 0 until 96) {
                    if (idx >= MAX_PROPS) break
                    val px = (nextRand() - 0.5f) * 920f
                    val pz = (nextRand() - 0.5f) * 920f
                    if (hypot(px - posX, pz - posZ) < 36f) continue
                    val riverDist = abs(px - sin(pz * 0.010f) * 65f)
                    if (riverDist < 20f) continue
                    val pr = props[idx++]
                    pr.active = true
                    pr.kind = 3
                    pr.posX = px
                    pr.posZ = pz
                    pr.posY = terrainHeightAt(px, pz)
                    pr.widthX = 11f + nextRand() * 12f
                    pr.depthZ = pr.widthX
                    pr.heightY = 18f + nextRand() * 22f
                    pr.yawRad = nextRand() * 2f * PI.toFloat()
                    pr.primaryArgb = if ((i % 3) == 0) 0xFF5D4037.toInt() else 0xFF4E342E.toInt()
                    pr.accentArgb = when (i % 3) {
                        0 -> 0xFF22C55E.toInt()
                        1 -> 0xFF16A34A.toInt()
                        else -> 0xFF4ADE80.toInt()
                    }
                }
            }
        }
    }

    private fun seedWaypoints() {
        val wpCoords = when (missionType) {
            MechMissionType.CONVOY_AMBUSH -> arrayOf(
                Triple("NAV-ALPHA", -35f, 120f),
                Triple("AMBUSH-RIDGE", 28f, -70f),
                Triple("CONVOY-LANE", -20f, -210f),
                Triple("INTERCEPT-OMEGA", 0f, -330f),
            )
            MechMissionType.FORT_INFILTRATION -> arrayOf(
                Triple("BREACH-ALPHA", -45f, 130f),
                Triple("OUTER-GATE", 32f, -65f),
                Triple("PERIMETER-WEST", -18f, -225f),
                Triple("CITADEL-CORE", 0f, -365f),
            )
            MechMissionType.RECON_UPLINK -> arrayOf(
                Triple("BEACON-1", -125f, 65f),
                Triple("BEACON-2", 120f, -125f),
                Triple("BEACON-3", 0f, -340f),
                Triple("EXTRACT-ZONE", 0f, -415f),
            )
            else -> arrayOf(
                Triple("NAV-ALPHA", -24f, 135f),
                Triple("NAV-BRAVO", 26f, -55f),
                Triple("CONTACT-CHARLIE", -14f, -215f),
                Triple("OBJ-OMEGA", 0f, -350f),
            )
        }
        for (i in wpCoords.indices) {
            if (i >= waypoints.size) break
            val wp = waypoints[i]
            wp.active = true
            wp.label = wpCoords[i].first
            wp.posX = wpCoords[i].second
            wp.posZ = wpCoords[i].third
            wp.posY = terrainHeightAt(wp.posX, wp.posZ)
            wp.radiusM = 34f
            wp.reached = false
        }
        activeWaypointIdx = 0
    }

    private fun seedMissionEntities() {
        fun spawnHostile(
            slot: Int,
            cls: MechChassisClass,
            name: String,
            hx: Float,
            hz: Float,
            boss: Boolean = false,
        ) {
            if (slot !in hostiles.indices) return
            val h = hostiles[slot]
            h.active = true
            h.chassis = cls
            h.callsign = name
            h.isBoss = boss
            h.posX = hx
            h.posZ = hz
            h.posY = terrainHeightAt(hx, hz)
            h.yawRad = atan2(posX - hx, -(posZ - hz))
            h.torsoYawOffset = 0f
            h.stridePhase = slot * 1.3f
            h.maxHp = cls.baseArmorHp * (if (boss) 1.45f else 0.72f)
            h.hp = h.maxHp
            h.fireCooldownSec = 1.6f + slot * 0.55f
            h.hitFlashTimer = 0f
            h.salvageReward = cls.tonnage * (if (boss) 14 else 6)
            h.aiHasSight = false
            h.aiLostSightSec = 0f
            h.aiLastKnownX = hx
            h.aiLastKnownZ = hz
            h.aiTrackDisruptSec = 0f
            h.aiFlinchYawRad = 0f
            h.headHp01 = 1f
            h.leftArmHp01 = 1f
            h.rightArmHp01 = 1f
            h.legsHp01 = 1f
            h.jumpVelY = 0f
            h.grounded = true
            h.strafeDir = if ((slot and 1) == 0) 1f else -1f
            h.nextJumpTimerSec = 4.2f + slot * 1.6f
        }

        // Wide initial separation (460m .. 760m from player spawn at posZ = +320m)
        when (missionType) {
            MechMissionType.SKIRMISH -> {
                spawnHostile(0, MechChassisClass.LIGHT_SCOUT, "FLANKER-01", -115f, -145f)
                spawnHostile(1, MechChassisClass.MEDIUM_STRIKER, "VANGUARD-02", 125f, -175f)
                spawnHostile(2, MechChassisClass.MEDIUM_STRIKER, "LANCER-03", -42f, -265f)
                spawnHostile(3, MechChassisClass.HEAVY_SIEGE, "BASTION-04", 78f, -330f)
                spawnHostile(4, MechChassisClass.HEAVY_SIEGE, "WARLORD-05", 0f, -395f)
            }
            MechMissionType.PATROL_SWEEP -> {
                spawnHostile(0, MechChassisClass.LIGHT_SCOUT, "SCOUT-01", -112f, -140f)
                spawnHostile(1, MechChassisClass.MEDIUM_STRIKER, "STRIKER-02", 108f, -170f)
                spawnHostile(2, MechChassisClass.MEDIUM_STRIKER, "LANCE-03", -48f, -255f)
                spawnHostile(3, MechChassisClass.HEAVY_SIEGE, "SIEGE-04", 76f, -325f)
                spawnHostile(4, MechChassisClass.HEAVY_SIEGE, "ALPHA-05", 0f, -410f)
            }
            MechMissionType.BASE_DEFENSE -> {
                val base = objectives[0]
                base.active = true; base.kind = 0; base.label = "FUSION CORE"
                base.posX = 0f; base.posZ = 185f; base.posY = terrainHeightAt(0f, 185f)
                base.maxHp = 1200f; base.hp = 1200f; base.completed = false

                spawnHostile(0, MechChassisClass.LIGHT_SCOUT, "RAIDER-1", -118f, -145f)
                spawnHostile(1, MechChassisClass.MEDIUM_STRIKER, "SIEGE-2", 106f, -185f)
                spawnHostile(2, MechChassisClass.HEAVY_SIEGE, "BREAKER-3", -38f, -295f)
                spawnHostile(3, MechChassisClass.ASSAULT_TITAN, "JUGGERNAUT", 44f, -370f, boss = false)
            }
            MechMissionType.CONVOY_AMBUSH -> {
                val p0 = convoyRoutePts[0]
                val p1 = convoyRoutePts[1]
                val initYaw = atan2(p1.first - p0.first, -(p1.second - p0.second))
                for (c in 0 until 3) {
                    val obj = objectives[c]
                    obj.active = true; obj.kind = 1; obj.label = "CRAWLER-${c + 1}"
                    obj.posX = p0.first + c * 18f
                    obj.posZ = p0.second + c * 24f
                    obj.posY = terrainHeightAt(obj.posX, obj.posZ)
                    obj.yawRad = initYaw
                    obj.speedMps = 9.5f
                    obj.maxHp = 280f; obj.hp = 280f; obj.completed = false
                    convoyWaypointIdx[c] = 1
                }
                spawnHostile(0, MechChassisClass.LIGHT_SCOUT, "ESCORT-A", -105f, -210f)
                spawnHostile(1, MechChassisClass.MEDIUM_STRIKER, "ESCORT-B", 48f, -120f)
                spawnHostile(2, MechChassisClass.HEAVY_SIEGE, "ESCORT-CMD", -25f, -280f)
            }
            MechMissionType.FORT_INFILTRATION -> {
                val fort = objectives[0]
                fort.active = true; fort.kind = 3; fort.label = "CITADEL CORE"
                fort.posX = 0f; fort.posZ = -365f; fort.posY = terrainHeightAt(0f, -365f)
                fort.maxHp = 800f; fort.hp = 800f; fort.progress01 = 0f; fort.completed = false

                spawnHostile(0, MechChassisClass.LIGHT_SCOUT, "SENTRY-01", -95f, -155f)
                spawnHostile(1, MechChassisClass.MEDIUM_STRIKER, "GATE-GUARD", 88f, -210f)
                spawnHostile(2, MechChassisClass.HEAVY_SIEGE, "WARDEN-03", -56f, -310f)
                spawnHostile(3, MechChassisClass.HEAVY_SIEGE, "GARRISON-04", 62f, -395f)
            }
            MechMissionType.RECON_UPLINK -> {
                val coords = arrayOf(-125f to 65f, 120f to -125f, 0f to -340f)
                for (b in 0 until 3) {
                    val obj = objectives[b]
                    obj.active = true; obj.kind = 2; obj.label = "BEACON-${b + 1}"
                    obj.posX = coords[b].first; obj.posZ = coords[b].second
                    obj.posY = terrainHeightAt(obj.posX, obj.posZ)
                    obj.progress01 = 0f; obj.completed = false
                }
                spawnHostile(0, MechChassisClass.LIGHT_SCOUT, "INTERCEPT-1", -115f, -150f)
                spawnHostile(1, MechChassisClass.LIGHT_SCOUT, "INTERCEPT-2", 118f, -200f)
                spawnHostile(2, MechChassisClass.MEDIUM_STRIKER, "GUARD-3", -28f, -315f)
                spawnHostile(3, MechChassisClass.HEAVY_SIEGE, "WARDEN-4", 54f, -390f)
            }
            MechMissionType.TITAN_ASSAULT -> {
                spawnHostile(0, MechChassisClass.MEDIUM_STRIKER, "GUARD-LEFT", -98f, -165f)
                spawnHostile(1, MechChassisClass.MEDIUM_STRIKER, "GUARD-RIGHT", 98f, -165f)
                spawnHostile(2, MechChassisClass.HEAVY_SIEGE, "ELITE-ESCORT", -38f, -285f)
                spawnHostile(3, MechChassisClass.ASSAULT_TITAN, "OVERLORD 100T", 10f, -415f, boss = true)
            }
            MechMissionType.SURVIVAL_GAUNTLET -> {
                spawnSurvivalWave(1)
            }
        }
        recountActiveHostiles()
    }

    private fun spawnSurvivalWave(wave: Int) {
        for (h in hostiles) h.active = false
        val count = (2 + wave).coerceIn(3, MAX_HOSTILES)
        val ringR = (175f + min(wave * 18f, 110f))
        for (i in 0 until count) {
            val ang = (i.toFloat() / count.toFloat()) * 2f * PI.toFloat() + wave * 0.57f
            val hx = (posX + sin(ang) * ringR).coerceIn(-WORLD_HALF_EXTENT_M + 40f, WORLD_HALF_EXTENT_M - 40f)
            val hz = (posZ - cos(ang) * ringR).coerceIn(-WORLD_HALF_EXTENT_M + 40f, WORLD_HALF_EXTENT_M - 40f)
            val cls = when {
                wave >= 4 && i == count - 1 -> MechChassisClass.ASSAULT_TITAN
                wave >= 3 && i >= count - 2 -> MechChassisClass.HEAVY_SIEGE
                wave >= 2 && (i and 1) == 1 -> MechChassisClass.MEDIUM_STRIKER
                i >= 2 -> MechChassisClass.MEDIUM_STRIKER
                else -> MechChassisClass.LIGHT_SCOUT
            }
            val isBossUnit = (wave >= 4 && i == count - 1)
            val h = hostiles[i]
            h.active = true
            h.chassis = cls
            h.callsign = "W$wave-${cls.shortLabel.uppercase(Locale.US).take(5)}-${i + 1}"
            h.isBoss = isBossUnit
            h.posX = hx
            h.posZ = hz
            h.posY = terrainHeightAt(hx, hz)
            h.yawRad = atan2(posX - hx, -(posZ - hz))
            h.torsoYawOffset = 0f
            h.stridePhase = i * 1.1f
            h.maxHp = cls.baseArmorHp * (0.68f + wave * 0.08f) * (if (isBossUnit) 1.25f else 1.0f)
            h.hp = h.maxHp
            h.fireCooldownSec = 1.6f + i * 0.45f
            h.hitFlashTimer = 0f
            h.salvageReward = cls.tonnage * (6 + wave)
            h.aiHasSight = true
            h.aiLostSightSec = 0f
            h.aiLastKnownX = posX
            h.aiLastKnownZ = posZ
            h.aiTrackDisruptSec = 0f
            h.aiFlinchYawRad = 0f
            h.headHp01 = 1f; h.leftArmHp01 = 1f; h.rightArmHp01 = 1f; h.legsHp01 = 1f
            h.jumpVelY = 0f; h.grounded = true
            h.strafeDir = if ((i and 1) == 0) 1f else -1f
            h.nextJumpTimerSec = 3.8f + i * 1.2f
        }
        recountActiveHostiles()
        hudAlertBanner = "🏆 WAVE $wave INCOMING — $count HOSTILE(S)!"
        hudAlertTimerSec = 3.2f
        SimProceduralSoundEngine.triggerHardDockLatchClunk()
    }

    private fun recountActiveHostiles() {
        var n = 0
        for (h in hostiles) {
            if (h.active && h.hp > 0f) n++
        }
        remainingHostiles = n
    }

    fun cycleTargetLock() {
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        val cur = lockedTargetIdx
        for (i in hostiles.indices) {
            val h = hostiles[i]
            if (!h.active || h.hp <= 0f) continue
            val d = hypot(h.posX - posX, h.posZ - posZ)
            if (i != cur && d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        if (bestIdx < 0 && cur in hostiles.indices && hostiles[cur].active && hostiles[cur].hp > 0f) {
            bestIdx = cur
        }
        if (bestIdx >= 0) {
            lockedTargetIdx = bestIdx
            lockedPeerId = ""
            return
        }
        lockedTargetIdx = -1
        if (SenviaMultiplayerNetEngine.isMultiplayerActive() && SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) {
            val peers = SenviaMultiplayerNetEngine.activePeersFor("MECH")
            val nextPeer = peers.firstOrNull { it.peerId != lockedPeerId } ?: peers.firstOrNull()
            lockedPeerId = nextPeer?.peerId.orEmpty()
        } else {
            lockedPeerId = ""
        }
    }

    fun toggleAcquireOrDisengageTarget() {
        if ((lockedTargetIdx in hostiles.indices && hostiles[lockedTargetIdx].active && hostiles[lockedTargetIdx].hp > 0f) ||
            lockedPeerId.isNotEmpty()
        ) {
            lockedTargetIdx = -1
            lockedPeerId = ""
            hudAlertBanner = "TARGET DISENGAGED"
            hudAlertTimerSec = 1.6f
            return
        }
        var bestIdx = -1
        var bestScore = -Float.MAX_VALUE
        totalAimDir(aimDirScratch)
        val dxA = aimDirScratch[0]; val dzA = aimDirScratch[2]
        for (i in hostiles.indices) {
            val h = hostiles[i]
            if (!h.active || h.hp <= 0f) continue
            val hx = h.posX - posX; val hz = h.posZ - posZ
            val dist = hypot(hx, hz).coerceAtLeast(1f)
            val align = ((hx / dist) * dxA + (hz / dist) * dzA)
            val score = align * 260f - dist * 0.4f
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        if (bestIdx >= 0) {
            lockedTargetIdx = bestIdx
            lockedPeerId = ""
            hudAlertBanner = "🎯 ACQUIRED ${hostiles[bestIdx].callsign}"
            hudAlertTimerSec = 1.8f
            return
        }
        if (SenviaMultiplayerNetEngine.isMultiplayerActive() && SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) {
            var bestPeerId = ""
            var bestPeerScore = -Float.MAX_VALUE
            for (p in SenviaMultiplayerNetEngine.activePeersFor("MECH")) {
                val pxP = p.x - posX; val pzP = p.z - posZ
                val dP = hypot(pxP, pzP).coerceAtLeast(1f)
                val alignP = ((pxP / dP) * dxA + (pzP / dP) * dzA)
                val scP = alignP * 260f - dP * 0.4f
                if (scP > bestPeerScore) {
                    bestPeerScore = scP
                    bestPeerId = p.peerId
                }
            }
            if (bestPeerId.isNotEmpty()) {
                lockedTargetIdx = -1
                lockedPeerId = bestPeerId
                hudAlertBanner = "🎯 ACQUIRED PEER-${bestPeerId.takeLast(4)}"
                hudAlertTimerSec = 1.8f
                return
            }
        }
        lockedTargetIdx = -1
        lockedPeerId = ""
        hudAlertBanner = "NO HOSTILE TARGET IN SECTOR"
        hudAlertTimerSec = 1.4f
    }

    fun triggerCoolantFlush() {
        heat01 = (heat01 - 0.45f).coerceAtLeast(0.05f)
        overheated = false
        overheatLockSec = 0f
        hudAlertBanner = "CRYO COOLANT FLUSHED"
        hudAlertTimerSec = 1.8f
        SimProceduralSoundEngine.triggerInkEscapeWhoosh()
    }

    fun fireEnergyGroup() {
        if (hp <= 0f) return
        if (overheated) {
            hudAlertBanner = "⚠ REACTOR OVERHEATED — TAP ❄ COOL (${(overheatLockSec).coerceAtLeast(0.1f).roundToInt()}s)"
            hudAlertTimerSec = 1.2f
            SimProceduralSoundEngine.triggerIrFlarePop()
            return
        }
        if (energyCooldownSec > 0f) return
        if (!energyCap01.isFinite() || energyCap01 < 0f) energyCap01 = 0.25f

        val lvl = upgradeLevels[MechUpgradeModule.PRIMARY_ENERGY.index]
        val rightIntact = rightArmArmor01 > 0.05f
        val leftAuxReady = lvl >= 3 && leftArmArmor01 > 0.05f
        val torsoAuxFallback = !rightIntact && !leftAuxReady

        val costCap = if (lvl >= 3) 0.14f else 0.10f
        val powerFrac = if (energyCap01 >= costCap) {
            energyCap01 = (energyCap01 - costCap).coerceAtLeast(0f)
            1.0f
        } else if (energyCap01 >= 0.025f) {
            // Emergency low-capacitor pulse so energy weapon NEVER silently stalls when pressed!
            val f = (energyCap01 / costCap).coerceIn(0.45f, 0.90f)
            energyCap01 = 0f
            hudAlertBanner = "⚡ LOW-CAP PULSE (${(f * 100f).roundToInt()}%) — RECHARGING"
            hudAlertTimerSec = 0.9f
            f
        } else {
            hudAlertBanner = "⚡ CAPACITOR RECHARGING (${(energyCap01 * 100f).roundToInt()}%)"
            hudAlertTimerSec = 0.9f
            SimProceduralSoundEngine.triggerIrFlarePop()
            return
        }

        val heatGain = ((0.11f - 0.01f * upgradeLevels[MechUpgradeModule.CRYO_HEAT_SINKS.index]).coerceAtLeast(0.055f)) * powerFrac
        addHeat(heatGain)
        energyCooldownSec = (0.64f - 0.06f * (lvl - 1)).coerceAtLeast(0.32f)
        if (rightIntact) {
            spawnWeaponShot(kind = 0, dmg = (34f + (lvl - 1) * 14f) * powerFrac, speed = 260f, isLeft = false)
        }
        if (leftAuxReady) {
            spawnWeaponShot(kind = 0, dmg = (26f + (lvl - 1) * 10f) * powerFrac, speed = 260f, isLeft = true)
        }
        if (torsoAuxFallback) {
            spawnWeaponShot(kind = 0, dmg = (22f + (lvl - 1) * 8f) * powerFrac, speed = 260f, isLeft = false)
            hudAlertBanner = "⚡ TORSO BACKUP LASER (ARM DAMAGED — REPAIR AT FOB)"
            hudAlertTimerSec = 1.3f
        }
        recoilPitchOffsetRad = (recoilPitchOffsetRad + if (lvl >= 4) 0.010f else 0.005f).coerceAtMost(0.055f)
        SimProceduralSoundEngine.triggerPhotonLaserBolt()
    }

    fun fireBallisticGroup() {
        if (hp <= 0f || overheated || ballisticCooldownSec > 0f) return
        val lvl = upgradeLevels[MechUpgradeModule.BALLISTIC_GAUSS.index]
        val leftIntact = leftArmArmor01 > 0.05f
        val rightAuxGauss = lvl >= 5 && rightArmArmor01 > 0.05f
        if (!leftIntact && !rightAuxGauss) {
            hudAlertBanner = "⚠ LEFT AC/GAUSS ARM SEVERED — REPAIR AT FOB / DROP"
            hudAlertTimerSec = 1.5f
            return
        }
        val roundsNeeded = if (leftIntact && rightAuxGauss) 2 else 1
        if (ballisticAmmo <= 0) {
            hudAlertBanner = "EMPTY AC/GAUSS — CALL DROP OR BUY IN BAY"
            hudAlertTimerSec = 1.8f
            return
        }
        ballisticAmmo = (ballisticAmmo - roundsNeeded).coerceAtLeast(0)
        addHeat(0.06f)
        ballisticCooldownSec = (0.54f - 0.05f * (lvl - 1)).coerceAtLeast(0.28f)
        if (leftIntact) {
            spawnWeaponShot(kind = 1, dmg = 28f + (lvl - 1) * 16f, speed = 240f + lvl * 28f, isLeft = true)
        }
        if (rightAuxGauss && ballisticAmmo >= 0) {
            spawnWeaponShot(kind = 1, dmg = 36f, speed = 360f, isLeft = false)
        }
        recoilPitchOffsetRad = (recoilPitchOffsetRad + 0.013f + 0.002f * lvl).coerceAtMost(0.055f)
        camShakeVelPitch -= 0.06f
        SimProceduralSoundEngine.triggerIrFlarePop()
    }

    fun fireMissileSalvo() {
        if (hp <= 0f || overheated || missileCooldownSec > 0f) return
        if (missileAmmo <= 0) {
            hudAlertBanner = "EMPTY LRM PODS — CALL DROP OR BUY IN BAY"
            hudAlertTimerSec = 1.8f
            return
        }
        val lvl = upgradeLevels[MechUpgradeModule.MISSILE_PODS.index]
        val desiredCount = 2 + lvl * 2
        val count = min(desiredCount, missileAmmo)
        missileAmmo = (missileAmmo - count).coerceAtLeast(0)
        addHeat(0.14f)
        missileCooldownSec = 1.85f
        for (m in 0 until count) {
            val sideOffset = (m - (count - 1) * 0.5f) * 0.55f
            spawnWeaponShot(kind = 2, dmg = 11f + lvl * 2.5f, speed = 118f, isLeft = (m and 1) == 0, spreadRad = sideOffset * 0.06f)
        }
        recoilPitchOffsetRad = (recoilPitchOffsetRad + 0.012f).coerceAtMost(0.055f)
        SimProceduralSoundEngine.triggerFox2MissileLaunch()
    }

    fun fireAlphaStrike() {
        if (hp <= 0f || overheated || alphaCooldownSec > 0f) return
        energyCooldownSec = 0f
        ballisticCooldownSec = 0f
        missileCooldownSec = 0f
        fireEnergyGroup()
        if (ballisticAmmo > 0) fireBallisticGroup()
        if (missileAmmo > 0) fireMissileSalvo()
        recoilPitchOffsetRad = (recoilPitchOffsetRad + 0.024f).coerceAtMost(0.06f)
        camShakeVelPitch -= 0.14f
        alphaCooldownSec = 2.1f
    }

    private fun addHeat(delta: Float) {
        heat01 = (heat01 + delta).coerceIn(0f, 1.25f)
        if (heat01 >= 1.0f && !overheated) {
            overheated = true
            overheatLockSec = 2.2f
            hudAlertBanner = "⚠ REACTOR OVERHEAT // COOLING"
            hudAlertTimerSec = 2.4f
        }
    }

    private fun totalAimDir(out: FloatArray) {
        val yaw = legYawRad + torsoYawOffsetRad + lookYawDriftRad
        val pitch = (torsoPitchRad + lookPitchDriftRad).coerceIn(-0.48f, 0.52f)
        val cp = cos(pitch)
        out[0] = sin(yaw) * cp
        out[1] = sin(pitch)
        out[2] = -cos(yaw) * cp
    }

    fun computeAimConvergencePoint(outXyz: FloatArray) {
        totalAimDir(aimDirScratch)
        val dx = aimDirScratch[0]; val dy = aimDirScratch[1]; val dz = aimDirScratch[2]
        val muzX = posX + dx * 1.4f
        val muzY = posY + chassis.heightM * 0.72f + dy * 1.2f
        val muzZ = posZ + dz * 1.4f

        var bestDist = 220f
        for (hi in hostiles.indices) {
            val th = hostiles[hi]
            if (!th.active || th.hp <= 0f) continue
            val cx = th.posX - muzX
            val cy = (th.posY + th.chassis.heightM * 0.56f) - muzY
            val cz = th.posZ - muzZ
            val tAlong = cx * dx + cy * dy + cz * dz
            if (tAlong in 6f..360f) {
                val hitR = th.chassis.collisionRadiusM * 1.15f
                val perpSq = (cx * cx + cy * cy + cz * cz) - tAlong * tAlong
                if (perpSq <= hitR * hitR && tAlong < bestDist) {
                    bestDist = tAlong
                }
            }
        }
        if (SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) {
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("MECH")) {
                val cx = peer.x - muzX
                val cy = (peer.y + 5.8f) - muzY
                val cz = peer.z - muzZ
                val tAlong = cx * dx + cy * dy + cz * dz
                if (tAlong in 6f..360f) {
                    val perpSq = (cx * cx + cy * cy + cz * cz) - tAlong * tAlong
                    if (perpSq <= 20.25f && tAlong < bestDist) {
                        bestDist = tAlong
                    }
                }
            }
        }
        for (o in objectives) {
            if (!o.active || o.completed) continue
            val cx = o.posX - muzX
            val cy = (o.posY + 4.5f) - muzY
            val cz = o.posZ - muzZ
            val tAlong = cx * dx + cy * dy + cz * dz
            if (tAlong in 6f..360f) {
                val perpSq = (cx * cx + cy * cy + cz * cz) - tAlong * tAlong
                if (perpSq <= 49.0f && tAlong < bestDist) {
                    bestDist = tAlong
                }
            }
        }
        val marchCap = min(bestDist, 280f)
        var tM = 18f
        while (tM <= marchCap) {
            val sx = muzX + dx * tM
            val sy = muzY + dy * tM
            val sz = muzZ + dz * tM
            if (sy <= terrainHeightAt(sx, sz) + 0.5f) {
                bestDist = tM
                break
            }
            tM += 14f
        }
        outXyz[0] = muzX + dx * bestDist
        outXyz[1] = muzY + dy * bestDist
        outXyz[2] = muzZ + dz * bestDist
    }

    fun projectAimReticle(w: Float, h: Float, outXY: FloatArray): Boolean {
        computeAimConvergencePoint(aimConvScratch)
        val ok = projectWorldPoint(aimConvScratch[0], aimConvScratch[1], aimConvScratch[2], w, h, outXY)
        if (!ok) {
            outXY[0] = w * 0.5f
            outXY[1] = h * 0.48f
        } else {
            outXY[0] = outXY[0].coerceIn(18f, w - 18f)
            outXY[1] = outXY[1].coerceIn(18f, h - 18f)
        }
        return ok
    }

    private fun segmentToVerticalCapsuleHit(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, yBot: Float, yTop: Float, cz: Float,
        outHitXyz: FloatArray,
    ): Float {
        // Zero-allocation unrolled 4-point capsule distance solver
        val dx = bx - ax; val dy = by - ay; val dz = bz - az
        val xzDen = dx * dx + dz * dz
        val sXz = if (xzDen > 1e-6f) (((cx - ax) * dx + (cz - az) * dz) / xzDen).coerceIn(0f, 1f) else 0.5f
        var minD2 = Float.MAX_VALUE
        var bestS = 0.5f
        var k = 0
        while (k < 4) {
            val s = when (k) {
                0 -> 0f
                1 -> 0.5f
                2 -> 1f
                else -> sXz
            }
            val px = ax + dx * s
            val py = ay + dy * s
            val pz = az + dz * s
            val clampedY = py.coerceIn(yBot, yTop)
            val ex = px - cx; val ey = py - clampedY; val ez = pz - cz
            val d2 = ex * ex + ey * ey + ez * ez
            if (d2 < minD2) {
                minD2 = d2
                bestS = s
            }
            k++
        }
        outHitXyz[0] = ax + dx * bestS
        outHitXyz[1] = ay + dy * bestS
        outHitXyz[2] = az + dz * bestS
        return minD2
    }

    private fun segmentToVerticalCapsuleDistSq(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, yBot: Float, yTop: Float, cz: Float,
    ): Float = segmentToVerticalCapsuleHit(ax, ay, az, bx, by, bz, cx, yBot, yTop, cz, hitPointScratch)

    private fun spawnWeaponShot(kind: Int, dmg: Float, speed: Float, isLeft: Boolean, spreadRad: Float = 0f) {
        val slot = shots.firstOrNull { !it.active } ?: return
        val dir = shotDirScratch
        totalAimDir(dir)
        val aimYaw = legYawRad + torsoYawOffsetRad + lookYawDriftRad
        val rx = cos(aimYaw); val rz = sin(aimYaw)
        val lateral = (if (isLeft) -2.1f else 2.1f) * chassis.modelScale
        val shoulderH = chassis.heightM * (if (kind == 2) 0.88f else 0.72f)
        val sx = posX + rx * lateral + dir[0] * 2.2f
        val sy = posY + shoulderH + dir[1] * 1.4f
        val sz = posZ + rz * lateral + dir[2] * 2.2f

        // Converge left & right arm/shoulder muzzles onto exact reticle convergence point
        computeAimConvergencePoint(aimConvScratch)
        val tx = aimConvScratch[0] - sx
        val ty = aimConvScratch[1] - sy
        val tz = aimConvScratch[2] - sz
        val tLen = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1f)
        var dx = tx / tLen
        val dy = ty / tLen
        var dz = tz / tLen
        if (abs(spreadRad) > 1e-4f) {
            val cs = cos(spreadRad); val sn = sin(spreadRad)
            val nx = dx * cs - dz * sn
            val nz = dx * sn + dz * cs
            dx = nx; dz = nz
        }

        val lvlE = upgradeLevels[MechUpgradeModule.PRIMARY_ENERGY.index]
        slot.active = true
        slot.isFriendly = true
        slot.kind = kind
        slot.sx = sx; slot.sy = sy; slot.sz = sz
        slot.px = sx; slot.py = sy; slot.pz = sz
        slot.vx = dx * speed; slot.vy = dy * speed; slot.vz = dz * speed
        slot.lifeSec = 0f
        slot.maxLifeSec = if (kind == 0) 0.28f else 3.8f
        slot.damage = dmg
        slot.targetMechIdx = lockedTargetIdx
        slot.colorArgb = when (kind) {
            0 -> if (lvlE >= 4) 0xFF38BDF8.toInt() else 0xFF22C55E.toInt()
            1 -> 0xFFFACC15.toInt()
            else -> 0xFFF97316.toInt()
        }
    }

    private fun spawnSparkBurst(x: Float, y: Float, z: Float, count: Int, baseColor: Int = 0xFFFFD54F.toInt()) {
        for (k in 0 until count) {
            val sp = sparkPool[nextSparkIdx]
            nextSparkIdx = (nextSparkIdx + 1) % sparkPool.size
            val az = (nextSparkIdx * 2.39996f) + k * 0.85f
            val el = ((k % 5) - 1.5f) * 0.35f
            val spd = 12f + (k % 5) * 6.5f
            sp.active = true
            sp.ageSec = 0f
            sp.x = x; sp.y = y; sp.z = z
            sp.vx = cos(az) * spd
            sp.vy = 6f + abs(el) * 14f + (k % 3) * 4f
            sp.vz = sin(az) * spd
            sp.colorArgb = if ((k and 1) == 0) baseColor else 0xFFFF9E3D.toInt()
        }
    }

    private fun spawnExplosion(x: Float, y: Float, z: Float, rad: Float, col: Int = 0xFFFF9E3D.toInt()) {
        val e = explosions.firstOrNull { !it.active } ?: explosions[0]
        e.active = true
        e.px = x; e.py = y; e.pz = z
        e.radiusM = rad
        e.ageSec = 0f
        e.durSec = 1.05f
        e.colArgb = col
        spawnSparkBurst(x, y, z, count = 16, baseColor = 0xFFFFE082.toInt())
        val dxL = x - posX
        val dyL = (y - (posY + chassis.heightM * 0.65f))
        val dzL = z - posZ
        val distM = sqrt(dxL * dxL + dyL * dyL + dzL * dzL)
        SimProceduralSoundEngine.triggerExplosionBoomAtDistance(distM, maxRangeMeters = 450.0f)
    }

    fun stepSimulation(dtRaw: Float) = synchronized(renderSyncLock) {
        stepSimulationLocked(dtRaw)
    }

    private fun stepSimulationLocked(dtRaw: Float) {
        val dt = dtRaw.coerceIn(0.002f, 0.055f)
        simTimeSec += dt
        if (missionActive) missionTimerSec += dt
        if (hudAlertTimerSec > 0f) hudAlertTimerSec = (hudAlertTimerSec - dt).coerceAtLeast(0f)
        if (supplyDropCooldownSec > 0f) supplyDropCooldownSec = (supplyDropCooldownSec - dt).coerceAtLeast(0f)

        energyCooldownSec = (energyCooldownSec - dt).coerceAtLeast(0f)
        ballisticCooldownSec = (ballisticCooldownSec - dt).coerceAtLeast(0f)
        missileCooldownSec = (missileCooldownSec - dt).coerceAtLeast(0f)
        alphaCooldownSec = (alphaCooldownSec - dt).coerceAtLeast(0f)

        // Stage 134: Shared NOAA Weather Bus Coupling (Desert haboob, City snow cryo bonus, Rain/lightning storm)
        if (syncSharedNoaaWeather) {
            val noaa = com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
            val storm01 = com.senvia.workspace.grove.GroveStormWindAndRainEngine.stormIntensity01.coerceIn(0f, 1f)
            mechWeatherStorm01 = max(storm01, ((noaa.synopticCloudFrontCoverage01 - 0.45f) * 1.6f).coerceIn(0f, 1f))
            if (locale == MechCombatLocale.MOUNTAIN_DESERT_VALLEY) {
                mechHaboobDust01 = (((noaa.noaaWindSpeedMps - 5f) / 14f).coerceIn(0f, 1f) + storm01 * 0.65f).coerceIn(0f, 1f)
                mechSnowCryoBonus01 = 0f
                mechRainActive01 = 0f
                mechLightningFlash01 = 0f
            } else {
                mechHaboobDust01 = 0f
                val coldCity = (locale == MechCombatLocale.CYBER_CITY) && (noaa.noaaTempC <= 2.0f || noaa.dynamicSnowAccumulation01 > 0.08f)
                mechSnowCryoBonus01 = if (coldCity) {
                    max(noaa.dynamicSnowAccumulation01, ((2.0f - noaa.noaaTempC) / 12f).coerceIn(0.15f, 1f)).coerceIn(0f, 1f)
                } else 0f
                mechRainActive01 = if (mechSnowCryoBonus01 <= 0.05f) {
                    (storm01 * 0.85f + max(0f, noaa.synopticCloudFrontCoverage01 - 0.58f) * 1.4f).coerceIn(0f, 1f)
                } else 0f
                mechLightningFlash01 = com.senvia.workspace.grove.GroveStormWindAndRainEngine.lightningFlash01.coerceIn(0f, 1f) * mechRainActive01
            }
        } else {
            mechWeatherStorm01 = 0f; mechHaboobDust01 = 0f; mechSnowCryoBonus01 = 0f; mechRainActive01 = 0f; mechLightningFlash01 = 0f
        }

        // Energy capacitor recharge + Reactor cooling (robust non-stalling regen even when overheated)
        val hsLvl = upgradeLevels[MechUpgradeModule.CRYO_HEAT_SINKS.index]
        val energyRegen = max(0.24f, chassis.energyRegenPerSec * 1.85f * (1.0f + 0.16f * (hsLvl - 1)) * (if (overheated) 0.55f else 1.0f))
        if (!energyCap01.isFinite() || energyCap01 < 0f) energyCap01 = 0f
        energyCap01 = (energyCap01 + energyRegen * dt).coerceIn(0f, 1.0f)
        heat01 = (heat01 - effectiveCoolingPerSec() * dt).coerceIn(0.04f, 1.25f)
        if (overheated) {
            overheatLockSec -= dt
            if (overheatLockSec <= 0f || heat01 < 0.45f) {
                overheated = false
            }
        }

        // Smooth Proportional Mech Chassis Turning, Forward/Reverse Walk, Terrain Grade Adaptation & Obstacle Auto-Go-Around
        val actMult = if (overheated) 0.28f else 1.0f
        val mobLvl = upgradeLevels[MechUpgradeModule.MYOMER_JUMP_JETS.index]
        val turnRate = chassis.turnRateRad * (1.0f + 0.08f * (mobLvl - 1)) * actMult
        val shapedTurn = shapeMechPadAxis(turnInput)
        val shapedThrottle = shapeMechPadAxis(throttleInput)
        val inputBlend = 1.0f - exp(-15.5f * dt)
        smoothedTurnInput += (shapedTurn - smoothedTurnInput) * inputBlend
        smoothedThrottleInput += (shapedThrottle - smoothedThrottleInput) * inputBlend

        val curGroundH = walkableSupportHeightAt(posX, posZ, posY)
        val curFwdX = sin(legYawRad); val curFwdZ = -cos(legYawRad)
        val aheadGroundH = walkableSupportHeightAt(posX + curFwdX * 3.5f, posZ + curFwdZ * 3.5f, posY)
        val slopeGrade = ((aheadGroundH - curGroundH) / 3.5f).coerceIn(-0.65f, 0.65f)
        val gradeFactor = (1.0f - abs(slopeGrade) * 0.22f).coerceIn(0.72f, 1.12f)

        var slideVx = 0f
        var slideVz = 0f
        if (smoothedThrottleInput > 0.06f) {
            val goResult = computeAutoGoAroundYawAndSlide(0, posX, posZ, chassis.collisionRadiusM, legYawRad, 13.5f, posY)
            val rawAvoidDelta = GrovePiTessellationMath.wrapAngleSignedPi(goResult[0] - legYawRad)
            val avoidBlend = 1.0f - exp(-7.5f * dt)
            smoothedAvoidSteerRad += (rawAvoidDelta - smoothedAvoidSteerRad) * avoidBlend
            slideVx = goResult[1]
            slideVz = goResult[2]
        } else {
            smoothedAvoidSteerRad *= exp(-8.0f * dt)
            if (playerAvoidMemorySec > 0f) {
                playerAvoidMemorySec = (playerAvoidMemorySec - dt).coerceAtLeast(0f)
                if (playerAvoidMemorySec <= 0f) autoAvoidTurnPref.remove(0)
            }
        }

        val cmdTurnVel = smoothedTurnInput * turnRate * 1.46f
        val avoidTurnVel = smoothedAvoidSteerRad * (turnRate * 1.35f) * smoothedThrottleInput.coerceIn(0f, 1f)
        val targetLegTurnVel = (cmdTurnVel + avoidTurnVel).coerceIn(-turnRate * 1.85f, turnRate * 1.85f)
        legTurnRateRadSec += (targetLegTurnVel - legTurnRateRadSec) * (1.0f - exp(-11.5f * dt))
        if (abs(shapedTurn) < 0.01f && abs(smoothedAvoidSteerRad) < 0.01f && abs(legTurnRateRadSec) < 0.015f) {
            legTurnRateRadSec = 0f
        }
        legYawRad = GrovePiTessellationMath.wrapAngleSignedPi(legYawRad + legTurnRateRadSec * dt)

        val turnSpeedTrim = (1.0f - 0.18f * abs(smoothedTurnInput)).coerceIn(0.75f, 1.0f)
        val targetSpd = when {
            smoothedThrottleInput > 0.02f -> effectiveMaxSpeedMps() * smoothedThrottleInput * turnSpeedTrim * gradeFactor * actMult
            smoothedThrottleInput < -0.02f -> effectiveMaxSpeedMps() * 0.62f * smoothedThrottleInput * gradeFactor * actMult
            else -> 0f
        }
        smoothedMoveSpeedMps += (targetSpd - smoothedMoveSpeedMps) * (1.0f - exp(-9.5f * dt))
        if (abs(shapedThrottle) < 0.01f && abs(smoothedMoveSpeedMps) < 0.03f) {
            smoothedMoveSpeedMps = 0f
        }
        val spd = smoothedMoveSpeedMps
        if (abs(spd) > 0.45f && grounded) {
            val phaseDelta = spd * 0.42f * dt
            legStridePhaseRad = ((legStridePhaseRad + phaseDelta) % (2f * PI.toFloat()) + 2f * PI.toFloat()) % (2f * PI.toFloat())
            val stepIdx = (legStridePhaseRad / PI.toFloat()).toInt()
            if (stepIdx != prevStrideStepIdx) {
                prevStrideStepIdx = stepIdx
                val tonWeight = chassis.tonnage / 100f
                val spdFrac = (abs(spd) / effectiveMaxSpeedMps().coerceAtLeast(1f)).coerceIn(0.2f, 1f)
                camShakeVelPitch -= (0.045f + 0.095f * tonWeight) * spdFrac
            }
        }
        val fLx = sin(legYawRad); val fLz = -cos(legYawRad)
        posX = (posX + (fLx * spd + slideVx * smoothedThrottleInput.coerceIn(0f, 1f)) * dt).coerceIn(-WORLD_HALF_EXTENT_M, WORLD_HALF_EXTENT_M)
        posZ = (posZ + (fLz * spd + slideVz * smoothedThrottleInput.coerceIn(0f, 1f)) * dt).coerceIn(-WORLD_HALF_EXTENT_M, WORLD_HALF_EXTENT_M)

        autoTrackPausedCloseRange = false
        val aimBlend = 1.0f - exp(-15.0f * dt)
        smoothedTorsoAimX += (shapeMechPadAxis(torsoAimInputX, 0.04f) - smoothedTorsoAimX) * aimBlend
        smoothedTorsoAimY += (shapeMechPadAxis(torsoAimInputY, 0.04f) - smoothedTorsoAimY) * aimBlend
        val manualTorsoControlled = userAimActive || abs(torsoAimInputX) > 0.04f || abs(torsoAimInputY) > 0.04f ||
            abs(smoothedTorsoAimX) > 0.015f || abs(smoothedTorsoAimY) > 0.015f
        if (manualTorsoControlled) {
            if (abs(torsoAimInputX) > 0.06f || abs(torsoAimInputY) > 0.06f) {
                lockedTargetIdx = -1
                lockedPeerId = ""
            }
            torsoYawOffsetRad = (torsoYawOffsetRad + smoothedTorsoAimX * 1.65f * dt)
                .coerceIn(-chassis.torsoTwistLimRad, chassis.torsoTwistLimRad)
            torsoPitchRad = (torsoPitchRad + smoothedTorsoAimY * 1.25f * dt).coerceIn(-0.42f, 0.46f)
        } else if (lockedTargetIdx in hostiles.indices) {
            val th = hostiles[lockedTargetIdx]
            if (th.active && th.hp > 0f) {
                val dxT = th.posX - posX
                val dzT = th.posZ - posZ
                val dyT = (th.posY + th.chassis.heightM * 0.62f) - (posY + chassis.heightM * 0.72f)
                val distHorizT = hypot(dxT, dzT).coerceAtLeast(1f)
                if (distHorizT < AUTO_TRACK_MIN_RANGE_M) {
                    // Range limit: disengage auto-track at point-blank range so circling bots never spin the viewframe
                    autoTrackPausedCloseRange = true
                } else if (distHorizT <= AUTO_TRACK_MAX_RANGE_M) {
                    val worldAimYaw = atan2(dxT, -dzT)
                    val rawRelYaw = GrovePiTessellationMath.wrapAngleSignedPi(worldAimYaw - legYawRad - lookYawDriftRad)
                    if (abs(rawRelYaw) <= chassis.torsoTwistLimRad * 1.12f) {
                        val rangeGain = ((distHorizT - AUTO_TRACK_MIN_RANGE_M) / 36.0f).coerceIn(0f, 1f)
                        val desiredTorsoRel = rawRelYaw.coerceIn(-chassis.torsoTwistLimRad, chassis.torsoTwistLimRad)
                        val diffY = GrovePiTessellationMath.wrapAngleSignedPi(desiredTorsoRel - torsoYawOffsetRad)
                        val maxSlewY = 1.95f * rangeGain * dt
                        torsoYawOffsetRad = (torsoYawOffsetRad + diffY.coerceIn(-maxSlewY, maxSlewY))
                            .coerceIn(-chassis.torsoTwistLimRad, chassis.torsoTwistLimRad)
                        val desiredPitch = atan2(dyT, distHorizT).coerceIn(-0.40f, 0.44f)
                        val maxSlewP = 1.45f * rangeGain * dt
                        torsoPitchRad += (desiredPitch - torsoPitchRad).coerceIn(-maxSlewP, maxSlewP)
                    }
                }
            } else {
                lockedTargetIdx = -1
            }
        } else if (lockedPeerId.isNotEmpty() && SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE) {
            val peer = SenviaMultiplayerNetEngine.activePeersFor("MECH").firstOrNull { it.peerId == lockedPeerId }
            if (peer != null) {
                val dxP = peer.x - posX
                val dzP = peer.z - posZ
                val dyP = (peer.y + 5.8f) - (posY + chassis.heightM * 0.72f)
                val distHorizP = hypot(dxP, dzP).coerceAtLeast(1f)
                if (distHorizP < AUTO_TRACK_MIN_RANGE_M) {
                    autoTrackPausedCloseRange = true
                } else if (distHorizP <= AUTO_TRACK_MAX_RANGE_M) {
                    val worldAimYawP = atan2(dxP, -dzP)
                    val rawRelYawP = GrovePiTessellationMath.wrapAngleSignedPi(worldAimYawP - legYawRad - lookYawDriftRad)
                    if (abs(rawRelYawP) <= chassis.torsoTwistLimRad * 1.12f) {
                        val rangeGainP = ((distHorizP - AUTO_TRACK_MIN_RANGE_M) / 36.0f).coerceIn(0f, 1f)
                        val desiredTorsoRelP = rawRelYawP.coerceIn(-chassis.torsoTwistLimRad, chassis.torsoTwistLimRad)
                        val diffYP = GrovePiTessellationMath.wrapAngleSignedPi(desiredTorsoRelP - torsoYawOffsetRad)
                        val maxSlewYP = 1.95f * rangeGainP * dt
                        torsoYawOffsetRad = (torsoYawOffsetRad + diffYP.coerceIn(-maxSlewYP, maxSlewYP))
                            .coerceIn(-chassis.torsoTwistLimRad, chassis.torsoTwistLimRad)
                        val desiredPitchP = atan2(dyP, distHorizP).coerceIn(-0.40f, 0.44f)
                        val maxSlewPP = 1.45f * rangeGainP * dt
                        torsoPitchRad += (desiredPitchP - torsoPitchRad).coerceIn(-maxSlewPP, maxSlewPP)
                    }
                }
            } else {
                lockedPeerId = ""
            }
        } else {
            // Torso not being manually controlled and no active lock -> smoothly navigate back to center
            val centerStep = 1.90f * dt
            torsoYawOffsetRad = if (abs(torsoYawOffsetRad) <= centerStep) {
                0f
            } else {
                torsoYawOffsetRad - sign(torsoYawOffsetRad) * centerStep
            }
            torsoPitchRad *= exp(-4.8f * dt)
            if (abs(torsoPitchRad) < 0.002f) torsoPitchRad = 0f
            if (!userAimActive) {
                lookYawDriftRad *= exp(-2.8f * dt)
                if (abs(lookYawDriftRad) < 0.002f) lookYawDriftRad = 0f
                lookPitchDriftRad *= exp(-2.8f * dt)
                if (abs(lookPitchDriftRad) < 0.002f) lookPitchDriftRad = 0f
            }
        }

        // Aligned Third-Person Follow Camera Yaw & Damped Chase Vertical Altitude across Dunes
        val targetCamYaw = legYawRad + torsoYawOffsetRad + lookYawDriftRad
        val camYawErr = GrovePiTessellationMath.wrapAngleSignedPi(targetCamYaw - camFollowYawRad)
        val camYawBlend = 1.0f - exp(-7.2f * dt)
        val camYawStep = (camYawErr * camYawBlend).coerceIn(-3.1f * dt, 3.1f * dt)
        camFollowYawRad = GrovePiTessellationMath.wrapAngleSignedPi(camFollowYawRad + camYawStep)

        // Jump Jets, Crippled-Leg Lockout, Rooftop/Skybridge Support Surfaces, Ground-Impact Shock & Plumes
        val wasGrounded = grounded
        val prevVelY = velY
        val groundH = walkableSupportHeightAt(posX, posZ, posY)
        val legsJumpOk = legsArmor01 > 0.05f
        if (jumpJetHeld && !legsJumpOk && hudAlertTimerSec <= 0.1f) {
            hudAlertBanner = "⚠ LEG JETS OFFLINE — REPAIR ACTUATORS"
            hudAlertTimerSec = 1.2f
        }
        if (jumpJetHeld && legsJumpOk && jumpFuel01 > 0.02f && !overheated) {
            val gSi = com.senvia.workspace.physics.SenviaPhysicsEnvironment.EARTH_TERRESTRIAL.gravityMps2
            val cadMechJ = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.MECH_WARRIOR,
            )
            val massRatioJ = if (cadMechJ != null) (chassis.tonnage * 1000f / cadMechJ.massKg.coerceIn(4500f, 120000f)).coerceIn(0.65f, 1.45f) else 1.0f
            val jt = chassis.jumpJetThrust * 1.32f * (1.0f + 0.14f * (mobLvl - 1)) * massRatioJ
            velY = (velY + (jt - gSi) * dt).coerceAtMost(24f)
            jumpFuel01 = (jumpFuel01 - 0.24f * dt).coerceAtLeast(0f)
            grounded = false
            addHeat(0.045f * dt)
        } else {
            val gSi = com.senvia.workspace.physics.SenviaPhysicsEnvironment.EARTH_TERRESTRIAL.gravityMps2
            velY -= gSi * 1.15f * dt
            val regen = 0.26f + 0.06f * (mobLvl - 1)
            jumpFuel01 = (jumpFuel01 + regen * dt).coerceAtMost(1f)
        }
        posY += velY * dt
        val postSupportH = walkableSupportHeightAt(posX, posZ, posY)
        if (wasGrounded && !jumpJetHeld && posY >= postSupportH && abs(posY - postSupportH) < 1.8f) {
            posY += (postSupportH - posY) * (1.0f - exp(-18.0f * dt))
            velY = 0f
            grounded = true
        } else if (posY <= postSupportH) {
            posY = postSupportH
            if (!wasGrounded && prevVelY < -3.8f) {
                val impact01 = (abs(prevVelY) / 22f).coerceIn(0.15f, 1f)
                val tonScale = 0.55f + 0.65f * (chassis.tonnage / 100f)
                camShakeVelPitch -= 0.26f * impact01 * tonScale
                spawnSparkBurst(posX, posY + 0.4f, posZ, count = 6, baseColor = 0xFFCBD5E1.toInt())
                SimProceduralSoundEngine.triggerHardDockLatchClunk()
            }
            velY = 0f
            grounded = true
        } else {
            grounded = false
        }
        val targetCamEyeY = posY + chassis.heightM * 1.14f
        if (smoothedCamEyeY == 0f) {
            smoothedCamEyeY = targetCamEyeY
        } else {
            smoothedCamEyeY += (targetCamEyeY - smoothedCamEyeY) * (1.0f - exp(-10.5f * dt))
        }

        // Integrate damped camera shock & muzzle recoil recovery + emit jump-jet / LRM plumes
        camShakeVelPitch += (-46f * camShakePitchRad - 9.5f * camShakeVelPitch) * dt
        camShakePitchRad = (camShakePitchRad + camShakeVelPitch * dt).coerceIn(-0.09f, 0.09f)
        recoilPitchOffsetRad *= exp(-7.5f * dt)

        plumeEmitAccumSec += dt
        if (plumeEmitAccumSec >= 0.042f) {
            plumeEmitAccumSec = 0f
            if (!grounded && jumpJetHeld && legsJumpOk) {
                val rX = cos(legYawRad); val rZ = sin(legYawRad)
                for (side in intArrayOf(-1, 1)) {
                    val sp = sparkPool[nextSparkIdx]
                    nextSparkIdx = (nextSparkIdx + 1) % sparkPool.size
                    sp.active = true; sp.ageSec = 0.22f
                    sp.x = posX + rX * (0.95f * chassis.modelScale * side) - sin(legYawRad) * 0.8f
                    sp.y = posY + chassis.heightM * 0.46f
                    sp.z = posZ + rZ * (0.95f * chassis.modelScale * side) + cos(legYawRad) * 0.8f
                    sp.vx = (side * 2.2f) * rX
                    sp.vy = -16f
                    sp.vz = (side * 2.2f) * rZ
                    sp.colorArgb = if (side > 0) 0xFF38BDF8.toInt() else 0xFFFFB74D.toInt()
                }
            }
            for (s in shots) {
                if (!s.active || s.kind != 2) continue
                val sp = sparkPool[nextSparkIdx]
                nextSparkIdx = (nextSparkIdx + 1) % sparkPool.size
                sp.active = true; sp.ageSec = 0.30f
                sp.x = s.px; sp.y = s.py; sp.z = s.pz
                sp.vx = -s.vx * 0.12f
                sp.vy = -s.vy * 0.12f + 1.8f
                sp.vz = -s.vz * 0.12f
                sp.colorArgb = 0xFFFFB74D.toInt()
            }
            if (locale == MechCombatLocale.MOUNTAIN_DESERT_VALLEY) {
                val tSeed = (simTimeSec * 60f).toInt()
                val wispCount = if (seededHash01(tSeed + nextDuneDustIdx + 7) > 0.45f) 2 else 1
                for (wi in 0 until wispCount) {
                    val dw = duneDustPool[nextDuneDustIdx]
                    nextDuneDustIdx = (nextDuneDustIdx + 1) % duneDustPool.size
                    val baseSeed = tSeed + nextDuneDustIdx
                    val ang = seededHash01(baseSeed * 19 + 3) * (2f * PI.toFloat())
                    val distM = 16f + seededHash01(baseSeed * 31 + 11) * 140f
                    val wx = posX + cos(ang) * distM
                    val wz = posZ + sin(ang) * distM
                    dw.active = true
                    dw.ageSec = 0f
                    dw.maxLifeSec = 1.15f + seededHash01(baseSeed * 43 + 5) * 0.60f
                    dw.lenM = 4.5f + seededHash01(baseSeed * 23 + 9) * 4.0f
                    dw.x = wx
                    dw.z = wz
                    dw.y = terrainHeightAt(wx, wz) + 0.45f + seededHash01(baseSeed * 37 + 13) * 1.95f
                    dw.vx = 13.5f + seededHash01(baseSeed * 29 + 1) * 5.0f
                    dw.vy = 0.40f + seededHash01(baseSeed * 17 + 7) * 0.90f
                    dw.vz = 7.5f + seededHash01(baseSeed * 41 + 2) * 3.5f
                }
            }
        }

        // Step Team Resupply/Repair Bases & Breaking-Open Orbital Supply Drops
        activeBaseStatusBanner = ""
        for (z in supplyZones) {
            if (!z.active) continue
            if (z.isAirdrop && z.dropAltitudeM > 0f) {
                z.dropAltitudeM = (z.dropAltitudeM - 28.0f * dt).coerceAtLeast(0f)
            }
            if (z.brokenOpen) {
                z.openAnim01 = (z.openAnim01 + 2.6f * dt).coerceAtMost(1f)
                z.openFadeSec += dt
                if (z.openFadeSec > 2.8f) {
                    z.supplyReserve01 = (z.supplyReserve01 - 0.45f * dt).coerceAtLeast(0f)
                    if (z.supplyReserve01 <= 0.01f) z.active = false
                }
            }
            if (z.isFriendly && z.dropAltitudeM <= 0.25f && z.supplyReserve01 > 0.01f) {
                if (hypot(posX - z.posX, posZ - z.posZ) <= z.radiusM) {
                    if (z.isAirdrop && !z.brokenOpen) {
                        z.brokenOpen = true
                        z.openAnim01 = 0.08f
                        z.openFadeSec = 0f
                        maxBallisticAmmo = effectiveMaxBallisticAmmo()
                        maxMissileAmmo = effectiveMaxMissileAmmo()
                        hp = maxHp
                        headArmor01 = 1f
                        torsoArmor01 = 1f
                        leftArmArmor01 = 1f
                        rightArmArmor01 = 1f
                        legsArmor01 = 1f
                        energyCap01 = 1.0f
                        if (z.isSalvageCrate) {
                            salvageCredits += z.crateSalvageCredits
                            salvageTons += z.crateSalvageTons
                            ballisticAmmo = (ballisticAmmo + z.crateAcAmmo).coerceAtMost(maxBallisticAmmo + z.crateAcAmmo)
                            missileAmmo = (missileAmmo + z.crateLrmAmmo).coerceAtMost(maxMissileAmmo + z.crateLrmAmmo)
                            if (z.crateWeaponModuleIdx in upgradeLevels.indices && upgradeLevels[z.crateWeaponModuleIdx] < 5) {
                                upgradeLevels[z.crateWeaponModuleIdx]++
                                maxBallisticAmmo = effectiveMaxBallisticAmmo()
                                maxMissileAmmo = effectiveMaxMissileAmmo()
                            }
                            saveCampaignProfile()
                            hudAlertBanner = "🧲 SALVAGE POD COLLECTED (+${z.crateSalvageTons}T SALVAGE • +${z.crateSalvageCredits} CR • +${z.crateAcAmmo} AC • +${z.crateLrmAmmo} LRM)"
                        } else {
                            ballisticAmmo = maxBallisticAmmo
                            missileAmmo = maxMissileAmmo
                            hudAlertBanner = "📦 ${z.label} OPENED — ARMOR & WEAPONS RESTORED!"
                        }
                        energyCooldownSec = 0f
                        ballisticCooldownSec = 0f
                        missileCooldownSec = 0f
                        alphaCooldownSec = 0f
                        heat01 = 0.04f
                        overheated = false
                        spawnSparkBurst(z.posX, z.posY + 1.8f, z.posZ, count = 16, baseColor = if (z.isSalvageCrate) 0xFFFACC15.toInt() else 0xFF34D399.toInt())
                        SimProceduralSoundEngine.triggerHardDockLatchClunk()
                        hudAlertTimerSec = 2.8f
                        activeBaseStatusBanner = "RESUPPLIED @ ${z.label}"
                    } else if (!z.isAirdrop) {
                        hp = (hp + 34f * dt).coerceAtMost(maxHp)
                        headArmor01 = (headArmor01 + 0.12f * dt).coerceAtMost(1f)
                        torsoArmor01 = (torsoArmor01 + 0.12f * dt).coerceAtMost(1f)
                        leftArmArmor01 = (leftArmArmor01 + 0.12f * dt).coerceAtMost(1f)
                        rightArmArmor01 = (rightArmArmor01 + 0.12f * dt).coerceAtMost(1f)
                        legsArmor01 = (legsArmor01 + 0.12f * dt).coerceAtMost(1f)
                        heat01 = (heat01 - 0.24f * dt).coerceAtLeast(0.04f)
                        if (((simTimeSec * 4f).toInt() != ((simTimeSec - dt) * 4f).toInt())) {
                            if (ballisticAmmo < maxBallisticAmmo) ballisticAmmo++
                            if (missileAmmo < maxMissileAmmo) missileAmmo++
                        }
                        activeBaseStatusBanner = "RESUPPLYING @ ${z.label}"
                    }
                }
            } else if (!z.isFriendly) {
                for (h in hostiles) {
                    if (h.active && h.hp > 0f && h.aiLostSightSec > 2.5f && hypot(h.posX - z.posX, h.posZ - z.posZ) <= z.radiusM) {
                        h.hp = (h.hp + 7.5f * dt).coerceAtMost(h.maxHp)
                    }
                }
            }
        }

        // Step Refined Opponent AI (FOV ±58°, Line-of-Sight Occlusion & Projectile Impact Stagger)
        for (i in hostiles.indices) {
            val h = hostiles[i]
            if (!h.active || h.hp <= 0f) continue
            if (h.hitFlashTimer > 0f) h.hitFlashTimer = (h.hitFlashTimer - dt).coerceAtLeast(0f)
            if (h.aiTrackDisruptSec > 0f) {
                h.aiTrackDisruptSec = (h.aiTrackDisruptSec - dt).coerceAtLeast(0f)
                h.aiFlinchYawRad *= (1.0f - 4.0f * dt).coerceIn(0f, 1f)
            } else {
                h.aiFlinchYawRad = 0f
            }

            var tx = posX; var tz = posZ
            if (missionType == MechMissionType.BASE_DEFENSE && objectives[0].active) {
                val base = objectives[0]
                if (hypot(base.posX - h.posX, base.posZ - h.posZ) < hypot(posX - h.posX, posZ - h.posZ) * 0.85f) {
                    tx = base.posX; tz = base.posZ
                }
            }
            val ty = terrainHeightAt(tx, tz) + 5.2f
            val hEyeY = h.posY + h.chassis.heightM * 0.72f
            val dx = tx - h.posX; val dz = tz - h.posZ
            val dist = hypot(dx, dz).coerceAtLeast(1f)
            val desiredYaw = atan2(dx, -dz)
            val viewFacing = h.yawRad + h.torsoYawOffset
            val fovErr = abs(GrovePiTessellationMath.wrapAngleSignedPi(desiredYaw - viewFacing))
            val inFov = (fovErr <= 1.18f) || (dist < 42f)
            val radarRange = dist <= 340f
            val hasLos = hasLineOfSight(h.posX, hEyeY, h.posZ, tx, ty, tz)

            // Active 360-deg battlemech radar + seismic tracking re-acquires flanked targets unless temporarily disrupted by projectile impact
            if (((inFov && hasLos) || radarRange) && h.aiTrackDisruptSec <= 0.05f) {
                h.aiHasSight = hasLos
                h.aiLostSightSec = if (hasLos) 0f else (h.aiLostSightSec + dt * 0.35f)
                h.aiLastKnownX = tx
                h.aiLastKnownZ = tz
            } else {
                h.aiHasSight = false
                h.aiLostSightSec += dt
            }

            if (h.botReloadTimerSec > 0f) {
                h.botReloadTimerSec = (h.botReloadTimerSec - dt).coerceAtLeast(0f)
                if (h.botReloadTimerSec <= 0f) {
                    h.botAmmoReserve = 90
                }
            }

            val navDx = if (h.aiHasSight || radarRange) dx else (h.aiLastKnownX - h.posX)
            val navDz = if (h.aiHasSight || radarRange) dz else (h.aiLastKnownZ - h.posZ)
            val navDist = hypot(navDx, navDz).coerceAtLeast(1f)
            val approachYaw = if (navDist > 4f) atan2(navDx, -navDz) else desiredYaw
            val avoidRange = when (h.chassis) {
                MechChassisClass.LIGHT_SCOUT -> 76f
                MechChassisClass.MEDIUM_STRIKER -> 90f
                MechChassisClass.HEAVY_SIEGE -> 108f
                MechChassisClass.ASSAULT_TITAN -> 122f
            }
            val idealRange = when (h.chassis) {
                MechChassisClass.LIGHT_SCOUT -> 118f
                MechChassisClass.MEDIUM_STRIKER -> 144f
                MechChassisClass.HEAVY_SIEGE -> 168f
                MechChassisClass.ASSAULT_TITAN -> 190f
            }

            // Hostile Avoidance & Tactical Stand-Off Behavior (actively disengage away when close; never rush/orbit point-blank)
            if (((simTimeSec + i * 2.1f).toInt() % 9) == 0 && ((simTimeSec - dt + i * 2.1f).toInt() % 9) != 0) {
                h.strafeDir = -h.strafeDir
            }
            val evadingClose = navDist < avoidRange
            var tacticalYaw = when {
                evadingClose -> {
                    // Actively retreat away from the player with a mild oblique evasive angle
                    val awayYaw = atan2(-navDx, navDz)
                    GrovePiTessellationMath.wrapAngleSignedPi(awayYaw + 0.38f * h.strafeDir)
                }
                navDist <= idealRange -> {
                    // Wide tangential standoff arc (~90 deg perpendicular/slightly outward; zero radial closure)
                    GrovePiTessellationMath.wrapAngleSignedPi(approachYaw + 1.62f * h.strafeDir)
                }
                else -> {
                    val weave = if (h.chassis == MechChassisClass.LIGHT_SCOUT || h.chassis == MechChassisClass.MEDIUM_STRIKER) {
                        sin(simTimeSec * 0.72f + i * 1.9f) * 0.20f
                    } else 0f
                    GrovePiTessellationMath.wrapAngleSignedPi(approachYaw + weave)
                }
            }
            tacticalYaw = steerAroundObstacles(h.posX, h.posY, h.posZ, tacticalYaw, h.chassis.collisionRadiusM)

            val yawDiff = GrovePiTessellationMath.wrapAngleSignedPi(tacticalYaw - h.yawRad)
            val legCrippleMult = if (h.legsHp01 <= 0.05f) 0.45f else 1.0f
            h.yawRad = GrovePiTessellationMath.wrapAngleSignedPi(
                h.yawRad + yawDiff.coerceIn(-h.chassis.turnRateRad * 1.15f * legCrippleMult * dt, h.chassis.turnRateRad * 1.15f * legCrippleMult * dt),
            )

            val baseMoveSpd = when {
                h.aiTrackDisruptSec > 0.25f -> h.chassis.maxSpeedMps * 0.14f
                evadingClose -> h.chassis.maxSpeedMps * 0.68f
                navDist <= idealRange -> when (h.chassis) {
                    MechChassisClass.LIGHT_SCOUT -> h.chassis.maxSpeedMps * 0.38f
                    MechChassisClass.MEDIUM_STRIKER -> h.chassis.maxSpeedMps * 0.28f
                    else -> h.chassis.maxSpeedMps * 0.16f
                }
                navDist > idealRange -> h.chassis.maxSpeedMps * 0.50f
                !h.aiHasSight && h.aiLostSightSec < 6f -> h.chassis.maxSpeedMps * 0.36f
                else -> h.chassis.maxSpeedMps * 0.14f
            }
            val moveSpd = baseMoveSpd * legCrippleMult
            h.speedMps = moveSpd
            h.posX = (h.posX + sin(h.yawRad) * moveSpd * dt).coerceIn(-WORLD_HALF_EXTENT_M, WORLD_HALF_EXTENT_M)
            h.posZ = (h.posZ - cos(h.yawRad) * moveSpd * dt).coerceIn(-WORLD_HALF_EXTENT_M, WORLD_HALF_EXTENT_M)

            // Hostile jump-jet pop-tarting for Light & Medium frames with intact legs
            val hGround = terrainHeightAt(h.posX, h.posZ)
            h.nextJumpTimerSec -= dt
            if (h.grounded && h.legsHp01 > 0.25f && h.nextJumpTimerSec <= 0f &&
                (h.chassis == MechChassisClass.LIGHT_SCOUT || h.chassis == MechChassisClass.MEDIUM_STRIKER) &&
                dist in 45f..260f
            ) {
                h.jumpVelY = if (h.chassis == MechChassisClass.LIGHT_SCOUT) 15.5f else 13.0f
                h.grounded = false
                h.nextJumpTimerSec = 7.5f + (i % 3) * 2.2f
                spawnSparkBurst(h.posX, h.posY + 2.5f, h.posZ, count = 6, baseColor = 0xFF38BDF8.toInt())
            }
            if (!h.grounded) {
                h.jumpVelY -= 14.5f * dt
                h.posY += h.jumpVelY * dt
                if (h.posY <= hGround) {
                    h.posY = hGround
                    h.jumpVelY = 0f
                    h.grounded = true
                }
            } else {
                h.posY = hGround
            }

            h.stridePhase = (h.stridePhase + abs(moveSpd) * 0.45f * dt) % (2f * PI.toFloat())
            val aimToTgtDiff = GrovePiTessellationMath.wrapAngleSignedPi(desiredYaw - h.yawRad)
            val sweepScan = if (!h.aiHasSight && !radarRange) sin(simTimeSec * 1.45f + i * 1.3f) * 0.42f else 0f
            h.torsoYawOffset = (aimToTgtDiff + sweepScan + h.aiFlinchYawRad).coerceIn(-h.chassis.torsoTwistLimRad, h.chassis.torsoTwistLimRad)

            h.fireCooldownSec -= dt
            val rightArmOk = h.rightArmHp01 > 0.05f
            val leftArmOk = h.leftArmHp01 > 0.05f
            val podOk = h.headHp01 > 0.05f && h.botAmmoReserve > 0
            if (h.fireCooldownSec <= 0f && dist < 400f && hp > 0f && (h.aiHasSight || !h.grounded) &&
                h.aiTrackDisruptSec <= 0.05f && fovErr < 0.85f && (rightArmOk || leftArmOk || podOk)
            ) {
                h.fireCooldownSec = (1.65f + (i % 3) * 0.45f)
                val wCycle = (h.botWeaponCycle++) % 3
                val wKind = when {
                    wCycle == 1 && leftArmOk && h.botAmmoReserve > 0 -> 1
                    wCycle == 2 && podOk -> 2
                    rightArmOk -> 0
                    leftArmOk && h.botAmmoReserve > 0 -> 1
                    else -> 2
                }
                if (wKind != 0) {
                    h.botAmmoReserve = (h.botAmmoReserve - 1).coerceAtLeast(0)
                    if (h.botAmmoReserve == 0) h.botReloadTimerSec = 3.0f
                }
                val shotSlot = shots.firstOrNull { !it.active }
                if (shotSlot != null) {
                    val sy = hEyeY
                    val targetY = if (tx == posX && tz == posZ) (posY + chassis.heightM * 0.65f) else (terrainHeightAt(tx, tz) + 6f)
                    val sLen = sqrt(dx * dx + (targetY - sy) * (targetY - sy) + dz * dz).coerceAtLeast(1f)
                    val pSpd = when (wKind) {
                        0 -> 260f
                        2 -> 125f
                        else -> 175f
                    }
                    shotSlot.active = true
                    shotSlot.isFriendly = false
                    shotSlot.kind = wKind
                    shotSlot.sx = h.posX; shotSlot.sy = sy; shotSlot.sz = h.posZ
                    shotSlot.px = h.posX; shotSlot.py = sy; shotSlot.pz = h.posZ
                    shotSlot.vx = (dx / sLen) * pSpd
                    shotSlot.vy = ((targetY - sy) / sLen) * pSpd
                    shotSlot.vz = (dz / sLen) * pSpd
                    shotSlot.lifeSec = 0f; shotSlot.maxLifeSec = if (wKind == 0) 0.25f else 2.8f
                    shotSlot.damage = if (h.isBoss) 20f else (9f + h.chassis.tonnage * 0.08f)
                    shotSlot.colorArgb = when (wKind) {
                        0 -> 0xFF34D399.toInt()
                        2 -> 0xFFF97316.toInt()
                        else -> 0xFFFF4D6D.toInt()
                    }
                }
            }
        }

        // Spawn visible incoming projectiles from firing competitive MECH peers
        if (peerFireCooldownSec > 0f) peerFireCooldownSec = (peerFireCooldownSec - dt).coerceAtLeast(0f)
        val competitiveMechNet = SenviaMultiplayerNetEngine.isMultiplayerActive() &&
            SenviaMultiplayerNetEngine.matchMode == NetMatchMode.COMPETITIVE
        val mechPeers = if (competitiveMechNet) SenviaMultiplayerNetEngine.activePeersFor("MECH") else emptyList()
        if (competitiveMechNet && peerFireCooldownSec <= 0f) {
            for (peer in mechPeers) {
                if (!peer.firing) continue
                val shotSlot = shots.firstOrNull { !it.active } ?: break
                val aimY = peer.yaw + peer.roll
                val ax = sin(aimY)
                val ay = sin(peer.pitch)
                val az = -cos(aimY)
                shotSlot.active = true
                shotSlot.isFriendly = false
                shotSlot.kind = 1
                shotSlot.sx = peer.x + ax * 2.5f; shotSlot.sy = peer.y + 6.5f; shotSlot.sz = peer.z + az * 2.5f
                shotSlot.px = shotSlot.sx; shotSlot.py = shotSlot.sy; shotSlot.pz = shotSlot.sz
                shotSlot.vx = ax * 220f; shotSlot.vy = ay * 220f; shotSlot.vz = az * 220f
                shotSlot.lifeSec = 0f; shotSlot.maxLifeSec = 2.4f
                shotSlot.damage = 14f
                shotSlot.colorArgb = 0xFFFF4D6D.toInt()
                peerFireCooldownSec = 0.42f
            }
        }

        // Resolve Mech-vs-Mech, Mech-vs-Obstacles (AABB + Cylinder + Rooftop/Skybridge Pass-Over), and Mech-vs-Bases Collision Dynamics
        resolveMechCollisions()
        val finalGroundH = walkableSupportHeightAt(posX, posZ, posY)
        if (posY < finalGroundH) {
            posY = finalGroundH
            if (velY < 0f) velY = 0f
            grounded = true
        } else if (grounded && abs(posY - finalGroundH) < 1.8f) {
            posY = finalGroundH
        } else if (grounded && posY > finalGroundH + 1.8f) {
            grounded = false
        }

        // Step Shots, Beams & Homing Missiles
        for (s in shots) {
            if (!s.active) continue
            s.lifeSec += dt
            if (s.lifeSec >= s.maxLifeSec) {
                s.active = false
                continue
            }
            if (s.kind == 0) {
                // Instant energy beam check at spawn frame with terrain & building occlusion
                if (s.lifeSec <= dt * 1.5f) {
                    val rayLen = 420f
                    val spd = hypot(s.vx, hypot(s.vy, s.vz)).coerceAtLeast(1f)
                    val rx = s.vx / spd; val ry = s.vy / spd; val rz = s.vz / spd
                    val envDist = raycastEnvironmentLimit(s.sx, s.sy, s.sz, rx, ry, rz, rayLen)
                    var hitDist = envDist
                    var hitEnv = envDist < rayLen - 0.5f
                    if (s.isFriendly) {
                        var hitHi = -1
                        var hitPeerId = ""
                        for (hi in hostiles.indices) {
                            val h = hostiles[hi]
                            if (!h.active || h.hp <= 0f) continue
                            val hx = h.posX - s.sx
                            val hy = (h.posY + h.chassis.heightM * 0.55f) - s.sy
                            val hz = h.posZ - s.sz
                            val proj = hx * rx + hy * ry + hz * rz
                            if (proj in 1f..hitDist) {
                                val pxHit = s.sx + rx * proj; val pyHit = s.sy + ry * proj; val pzHit = s.sz + rz * proj
                                val yCap = pyHit.coerceIn(h.posY, h.posY + h.chassis.heightM * 1.05f)
                                val err = sqrt((pxHit - h.posX) * (pxHit - h.posX) + (pyHit - yCap) * (pyHit - yCap) + (pzHit - h.posZ) * (pzHit - h.posZ))
                                val hitR = max(h.chassis.collisionRadiusM * 1.32f, 4.8f * h.chassis.modelScale)
                                if (err <= hitR) {
                                    hitDist = proj
                                    hitHi = hi
                                    hitEnv = false
                                }
                            }
                        }
                        if (competitiveMechNet) {
                            for (peer in mechPeers) {
                                val hx = peer.x - s.sx
                                val hy = (peer.y + 5.2f) - s.sy
                                val hz = peer.z - s.sz
                                val proj = hx * rx + hy * ry + hz * rz
                                if (proj in 1f..hitDist) {
                                    val pxHit = s.sx + rx * proj; val pyHit = s.sy + ry * proj; val pzHit = s.sz + rz * proj
                                    val yCap = pyHit.coerceIn(peer.y, peer.y + 10.5f)
                                    val err = sqrt((pxHit - peer.x) * (pxHit - peer.x) + (pyHit - yCap) * (pyHit - yCap) + (pzHit - peer.z) * (pzHit - peer.z))
                                    if (err <= 4.5f) {
                                        hitDist = proj
                                        hitHi = -1
                                        hitPeerId = peer.peerId
                                        hitEnv = false
                                    }
                                }
                            }
                        }
                        if (missionType == MechMissionType.CONVOY_AMBUSH || missionType == MechMissionType.FORT_INFILTRATION) {
                            for (oi in objectives.indices) {
                                val o = objectives[oi]
                                if (!o.active || (o.kind != 1 && o.kind != 3) || o.hp <= 0f || o.completed) continue
                                val hx = o.posX - s.sx; val hy = (o.posY + (if (o.kind == 3) 6.5f else 3.5f)) - s.sy; val hz = o.posZ - s.sz
                                val proj = hx * rx + hy * ry + hz * rz
                                if (proj in 1f..hitDist) {
                                    val err = hypot((s.sx + rx * proj) - o.posX, (s.sz + rz * proj) - o.posZ)
                                    val objHitR = if (o.kind == 3) 10.5f else 8.2f
                                    if (err < objHitR) {
                                        applyDamageToObjective(oi, s.damage)
                                        hitDist = proj
                                        hitEnv = false
                                    }
                                }
                            }
                        }
                        s.px = s.sx + rx * hitDist; s.py = s.sy + ry * hitDist; s.pz = s.sz + rz * hitDist
                        if (hitHi >= 0) {
                            applyDamageToHostile(hitHi, s.damage, isProjectile = false, hitX = s.px, hitY = s.py, hitZ = s.pz)
                        } else if (hitPeerId.isNotEmpty()) {
                            peerHitsScoredCount++
                            spawnSparkBurst(s.px, s.py, s.pz, 12)
                            hudAlertBanner = "💥 HIT PEER MECH ${hitPeerId.takeLast(4)}!"
                            hudAlertTimerSec = 1.8f
                        } else if (hitEnv) {
                            spawnSparkBurst(s.px, s.py, s.pz, 5, s.colorArgb)
                        }
                    } else {
                        // Hostile energy beam vs Player capsule or Base Core
                        var hitPlayer = false
                        val pxV = posX - s.sx
                        val pyV = (posY + chassis.heightM * 0.55f) - s.sy
                        val pzV = posZ - s.sz
                        val projP = pxV * rx + pyV * ry + pzV * rz
                        val playerHitR = max(chassis.collisionRadiusM * 1.15f, 4.2f * chassis.modelScale)
                        if (projP in 1f..hitDist) {
                            val pxHit = s.sx + rx * projP; val pyHit = s.sy + ry * projP; val pzHit = s.sz + rz * projP
                            val yCap = pyHit.coerceIn(posY, posY + chassis.heightM)
                            val err = sqrt((pxHit - posX) * (pxHit - posX) + (pyHit - yCap) * (pyHit - yCap) + (pzHit - posZ) * (pzHit - posZ))
                            if (err <= playerHitR) {
                                hitDist = projP
                                hitPlayer = true
                                hitEnv = false
                            }
                        }
                        if (!hitPlayer && missionType == MechMissionType.BASE_DEFENSE && objectives[0].active) {
                            val base = objectives[0]
                            val bxV = base.posX - s.sx; val bzV = base.posZ - s.sz
                            val projB = bxV * rx + ((base.posY + 6f) - s.sy) * ry + bzV * rz
                            if (projB in 1f..hitDist && hypot((s.sx + rx * projB) - base.posX, (s.sz + rz * projB) - base.posZ) < 12f) {
                                hitDist = projB
                                hitEnv = false
                                base.hp = (base.hp - s.damage).coerceAtLeast(0f)
                                if (base.hp <= 0f) {
                                    missionFailed = true; missionActive = false
                                    hudAlertBanner = "MISSION FAILED // REACTOR DESTROYED"
                                    hudAlertTimerSec = 5.0f
                                }
                            }
                        }
                        s.px = s.sx + rx * hitDist; s.py = s.sy + ry * hitDist; s.pz = s.sz + rz * hitDist
                        if (hitPlayer) {
                            applyDamageToPlayer(s.damage, hitX = s.px, hitY = s.py, hitZ = s.pz)
                        } else if (hitEnv) {
                            spawnSparkBurst(s.px, s.py, s.pz, 4, s.colorArgb)
                        }
                    }
                }
                continue
            }

            // Homing guidance for LRM missiles (`kind == 2`)
            if (s.kind == 2 && s.targetMechIdx in hostiles.indices) {
                val th = hostiles[s.targetMechIdx]
                if (th.active && th.hp > 0f) {
                    val tx = th.posX - s.px
                    val ty = (th.posY + th.chassis.heightM * 0.55f) - s.py
                    val tz = th.posZ - s.pz
                    val tLen = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1f)
                    val curSpd = sqrt(s.vx * s.vx + s.vy * s.vy + s.vz * s.vz).coerceAtLeast(80f)
                    s.vx += ((tx / tLen) * curSpd - s.vx) * 4.5f * dt
                    s.vy += ((ty / tLen) * curSpd - s.vy) * 4.5f * dt
                    s.vz += ((tz / tLen) * curSpd - s.vz) * 4.5f * dt
                }
            }

            val prevX = s.px
            val prevY = s.py
            val prevZ = s.pz
            s.px += s.vx * dt
            s.py += s.vy * dt
            s.pz += s.vz * dt

            if (segmentHitsEnvironment(prevX, prevY, prevZ, s.px, s.py, s.pz, envHitScratch)) {
                if (s.kind == 2) {
                    spawnExplosion(envHitScratch[0], envHitScratch[1], envHitScratch[2], 2.4f, s.colorArgb)
                } else {
                    spawnSparkBurst(envHitScratch[0], envHitScratch[1], envHitScratch[2], 6, s.colorArgb)
                }
                s.active = false
                continue
            }

            if (s.isFriendly) {
                var consumed = false
                for (hi in hostiles.indices) {
                    val h = hostiles[hi]
                    if (!h.active || h.hp <= 0f) continue
                    val hitR = max(h.chassis.collisionRadiusM * 1.32f, 4.8f * h.chassis.modelScale)
                    val d2 = segmentToVerticalCapsuleHit(
                        prevX, prevY, prevZ,
                        s.px, s.py, s.pz,
                        h.posX, h.posY, h.posY + h.chassis.heightM * 1.05f, h.posZ,
                        hitPointScratch,
                    )
                    if (d2 <= hitR * hitR) {
                        applyDamageToHostile(
                            hi, s.damage, isProjectile = true,
                            hitX = hitPointScratch[0], hitY = hitPointScratch[1], hitZ = hitPointScratch[2],
                        )
                        consumed = true
                        break
                    }
                }
                if (!consumed && competitiveMechNet) {
                    for (peer in mechPeers) {
                        val d2Peer = segmentToVerticalCapsuleDistSq(
                            prevX, prevY, prevZ,
                            s.px, s.py, s.pz,
                            peer.x, peer.y, peer.y + 10.5f, peer.z,
                        )
                        if (d2Peer <= 4.5f * 4.5f) {
                            peerHitsScoredCount++
                            spawnSparkBurst(s.px, s.py, s.pz, 12)
                            hudAlertBanner = "💥 HIT PEER MECH ${peer.peerId.takeLast(4)}!"
                            hudAlertTimerSec = 1.8f
                            consumed = true
                            break
                        }
                    }
                }
                if (!consumed && (missionType == MechMissionType.CONVOY_AMBUSH || missionType == MechMissionType.FORT_INFILTRATION)) {
                    for (oi in objectives.indices) {
                        val o = objectives[oi]
                        if (!o.active || (o.kind != 1 && o.kind != 3) || o.hp <= 0f || o.completed) continue
                        val topY = if (o.kind == 3) o.posY + 12.0f else o.posY + 7.5f
                        val hitObjR = if (o.kind == 3) 10.5f else 8.5f
                        val d2Obj = segmentToVerticalCapsuleDistSq(
                            prevX, prevY, prevZ,
                            s.px, s.py, s.pz,
                            o.posX, o.posY, topY, o.posZ,
                        )
                        if (d2Obj <= hitObjR * hitObjR) {
                            applyDamageToObjective(oi, s.damage)
                            consumed = true
                            break
                        }
                    }
                }
                if (consumed) s.active = false
            } else {
                // Enemy shot hitting player or base core (swept segment vs vertical player capsule)
                val playerHitR = max(chassis.collisionRadiusM * 1.15f, 4.2f * chassis.modelScale)
                val d2P = segmentToVerticalCapsuleHit(
                    prevX, prevY, prevZ,
                    s.px, s.py, s.pz,
                    posX, posY, posY + chassis.heightM, posZ,
                    hitPointScratch,
                )
                if (d2P <= playerHitR * playerHitR) {
                    applyDamageToPlayer(s.damage, hitX = hitPointScratch[0], hitY = hitPointScratch[1], hitZ = hitPointScratch[2])
                    s.active = false
                } else if (missionType == MechMissionType.BASE_DEFENSE && objectives[0].active) {
                    val base = objectives[0]
                    if (hypot(s.px - base.posX, s.pz - base.posZ) < 12f) {
                        base.hp = (base.hp - s.damage).coerceAtLeast(0f)
                        if (base.hp <= 0f) {
                            missionFailed = true; missionActive = false
                            hudAlertBanner = "MISSION FAILED // REACTOR DESTROYED"
                            hudAlertTimerSec = 5.0f
                        }
                        s.active = false
                    }
                }
            }
        }

        // Step Explosions & Kinetic Spark Particles
        for (e in explosions) {
            if (!e.active) continue
            e.ageSec += dt
            if (e.ageSec >= e.durSec) e.active = false
        }
        for (sp in sparkPool) {
            if (!sp.active) continue
            sp.ageSec += dt
            if (sp.ageSec >= 0.72f) {
                sp.active = false
                continue
            }
            sp.vy -= 14.0f * dt
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
            sp.z += sp.vz * dt
            val gy = terrainHeightAt(sp.x, sp.z) + 0.1f
            if (sp.y < gy) {
                sp.y = gy
                sp.vy = abs(sp.vy) * 0.4f
                sp.vx *= 0.75f; sp.vz *= 0.75f
            }
        }
        for (dw in duneDustPool) {
            if (!dw.active) continue
            dw.ageSec += dt
            if (dw.ageSec >= dw.maxLifeSec) {
                dw.active = false
                continue
            }
            dw.x += dw.vx * dt
            dw.y += dw.vy * dt
            dw.z += dw.vz * dt
            val dgy = terrainHeightAt(dw.x, dw.z) + 0.35f
            if (dw.y < dgy) dw.y = dgy
        }

        // Step Mission Logic & Broadcast LAN/Internet Multiplayer Peer State
        stepMissionObjectives(dt)
        SenviaMultiplayerNetEngine.publishLocalState(
            domain = "MECH",
            x = posX, y = posY, z = posZ,
            yaw = legYawRad, pitch = torsoPitchRad, roll = torsoYawOffsetRad,
            speed = throttleInput * effectiveMaxSpeedMps(),
            hpFrac = (hp / maxHp.coerceAtLeast(1f)).coerceIn(0f, 1f),
            firing = energyCooldownSec > 0.35f || ballisticCooldownSec > 0.25f,
        )

        // Update 3D Procedural Audio
        if (SimProceduralSoundEngine.simAudioEnabled) {
            SimProceduralSoundEngine.updateDrivingTelemetry(
                rpm = (900 + abs(throttleInput) * 5200).roundToInt(),
                gear = (1 + (abs(throttleInput) * 3).roundToInt()).coerceIn(1, 4),
                lateralSlip01 = abs(turnInput) * 0.6f,
                curbOrOffTrack01 = if (jumpJetHeld) 0.8f else 0f,
            )
        }
    }

    private fun shapeMechPadAxis(raw: Float, deadzone: Float = 0.065f): Float {
        val v = raw.coerceIn(-1f, 1f)
        val a = abs(v)
        if (a <= deadzone) return 0f
        val u = ((a - deadzone) / (1f - deadzone)).coerceIn(0f, 1f)
        val curved = u * (0.65f + 0.35f * u)
        return if (v >= 0f) curved else -curved
    }

    fun walkableSupportHeightAt(x: Float, z: Float, curFeetY: Float): Float {
        var supportY = terrainHeightAt(x, z)
        for (p in props) {
            if (!p.active || p.kind == 2) continue
            when (p.kind) {
                0 -> {
                    val halfW = p.widthX * 0.5f + 0.6f
                    val halfD = p.depthZ * 0.5f + 0.6f
                    if (abs(x - p.posX) <= halfW && abs(z - p.posZ) <= halfD) {
                        val roofY = p.posY + p.heightY
                        if (curFeetY >= roofY - 2.8f) {
                            supportY = max(supportY, roofY)
                        }
                    }
                }
                1 -> {
                    // Horizontal elevated city skybridge / overpass deck landing
                    val halfW = p.widthX * 0.5f + 0.6f
                    val halfD = p.depthZ * 0.5f + 0.8f
                    if (abs(x - p.posX) <= halfW && abs(z - p.posZ) <= halfD) {
                        val deckTopY = p.posY + p.heightY * 0.28f
                        if (curFeetY >= deckTopY - 2.8f) {
                            supportY = max(supportY, deckTopY)
                        }
                    }
                }
            }
        }
        return supportY
    }

    private fun computeAutoGoAroundYawAndSlide(
        agentKey: Int,
        cx: Float,
        cz: Float,
        bodyRad: Float,
        desiredYaw: Float,
        lookAheadM: Float,
        feetY: Float = -999f,
    ): FloatArray {
        val fwdX = sin(desiredYaw)
        val fwdZ = -cos(desiredYaw)
        var bestDist = lookAheadM + 100f
        var hitX = 0f
        var hitZ = 0f
        var hitRad = 0f
        var found = false

        fun considerCircle(ox: Float, oz: Float, orad: Float) {
            val combR = bodyRad + orad + 1.4f
            val vx = ox - cx
            val vz = oz - cz
            val proj = vx * fwdX + vz * fwdZ
            if (proj < -1.5f || proj > lookAheadM + combR) return
            val perp = abs(vx * (-fwdZ) + vz * fwdX)
            if (perp <= combR && proj < bestDist) {
                bestDist = proj
                hitX = ox
                hitZ = oz
                hitRad = combR
                found = true
            }
        }

        for (p in props) {
            if (!p.active || p.kind == 2) continue
            when (p.kind) {
                0 -> {
                    if (feetY >= p.posY + p.heightY - 2.2f) continue
                    // Closest point on solid city AABB with compact corner fillet so mechs glide past walls smoothly
                    val halfW = p.widthX * 0.5f
                    val halfD = p.depthZ * 0.5f
                    val cX = cx.coerceIn(p.posX - halfW, p.posX + halfW)
                    val cZ = cz.coerceIn(p.posZ - halfD, p.posZ + halfD)
                    considerCircle(cX, cZ, 1.6f)
                }
                1 -> {
                    if (feetY >= p.posY + p.heightY * 0.28f - 2.2f) continue
                    val pierOff = p.widthX * 0.44f
                    considerCircle(p.posX - pierOff, p.posZ, 3.8f)
                    considerCircle(p.posX + pierOff, p.posZ, 3.8f)
                }
                else -> {
                    val r = solidPropCylinderRadius(p)
                    if (r > 0f) considerCircle(p.posX, p.posZ, r)
                }
            }
        }
        for (o in objectives) {
            if (!o.active || o.completed) continue
            val oRad = if (o.kind == 1) 5.4f else if (o.kind == 3 || o.kind == 0) 7.8f else 0f
            if (oRad > 0f) {
                val dxO = o.posX - cx; val dzO = o.posZ - cz
                if (dxO * dxO + dzO * dzO > 9f) considerCircle(o.posX, o.posZ, oRad)
            }
        }

        if (!found) {
            if (agentKey != 0) {
                autoAvoidTurnPref.remove(agentKey)
            } else if (playerAvoidMemorySec <= 0f) {
                playerAvoidMemorySec = 0.65f
            }
            goAroundScratch[0] = desiredYaw
            goAroundScratch[1] = 0f
            goAroundScratch[2] = 0f
            return goAroundScratch
        }

        if (agentKey == 0) {
            playerAvoidMemorySec = 0.65f
        }
        val toObsX = hitX - cx
        val toObsZ = hitZ - cz
        val cross = fwdX * toObsZ - fwdZ * toObsX
        val prefSign = autoAvoidTurnPref[agentKey] ?: run {
            val s = if (cross >= 0f) -1f else 1f
            autoAvoidTurnPref[agentKey] = s
            s
        }
        val rawU = (1.0f - ((bestDist - hitRad * 0.35f) / lookAheadM.coerceAtLeast(1f))).coerceIn(0f, 1f)
        val urgency = rawU * rawU * (3.0f - 2.0f * rawU)
        val detourYaw = GrovePiTessellationMath.wrapAngleSignedPi(desiredYaw + prefSign * (1.18f * urgency))
        goAroundScratch[0] = detourYaw
        val dObs = hypot(toObsX, toObsZ).coerceAtLeast(0.5f)
        if (dObs < hitRad * 1.15f) {
            val rX = -toObsZ / dObs
            val rZ = toObsX / dObs
            val slideSpeed = effectiveMaxSpeedMps() * 0.48f * urgency
            goAroundScratch[1] = rX * (-prefSign) * slideSpeed
            goAroundScratch[2] = rZ * (-prefSign) * slideSpeed
        } else {
            goAroundScratch[1] = 0f
            goAroundScratch[2] = 0f
        }
        return goAroundScratch
    }

    private fun steerAroundObstacles(x: Float, y: Float, z: Float, desiredYaw: Float, mechRad: Float): Float {
        return computeAutoGoAroundYawAndSlide(
            agentKey = ((x * 7f).toInt() shl 8) xor (z * 7f).toInt(),
            cx = x,
            cz = z,
            bodyRad = mechRad,
            desiredYaw = desiredYaw,
            lookAheadM = 16.5f,
        )[0]
    }

    private fun hasLineOfSight(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Boolean {
        val segX = bx - ax
        val segZ = bz - az
        val segLen = hypot(segX, segZ).coerceAtLeast(1f)
        // 1) Terrain crest occlusion along ray
        for (step in 1..5) {
            val t = step / 6.0f
            val sx = ax + segX * t
            val sy = ay + (by - ay) * t
            val sz = az + segZ * t
            if (terrainHeightAt(sx, sz) > sy + 1.8f) return false
        }
        // 2) Tall obstacle props occlusion (buildings, canyon spires, thick jungle canopies)
        val dirX = segX / segLen
        val dirZ = segZ / segLen
        for (p in props) {
            if (!p.active || p.kind == 2) continue
            val rad = if (p.kind == 0) max(p.widthX, p.depthZ) * 0.52f else solidPropCylinderRadius(p) * 1.15f
            if (rad <= 0f) continue
            val vx = p.posX - ax
            val vz = p.posZ - az
            val proj = vx * dirX + vz * dirZ
            if (proj <= 2f || proj >= segLen - 2f) continue
            val px = ax + dirX * proj
            val pz = az + dirZ * proj
            if (hypot(px - p.posX, pz - p.posZ) < rad) {
                val rayY = ay + (by - ay) * (proj / segLen)
                if (rayY < p.posY + p.heightY * 0.88f) return false
            }
        }
        return true
    }

    private fun resolveBodyVsProp(
        bxIn: Float,
        bzIn: Float,
        bodyRad: Float,
        p: LocalePropStructure,
        outXZ: FloatArray,
        feetY: Float = -999f,
    ): Boolean {
        var bx = bxIn
        var bz = bzIn
        var hit = false
        when (p.kind) {
            0 -> {
                if (feetY >= p.posY + p.heightY - 2.4f) {
                    outXZ[0] = bx; outXZ[1] = bz; return false
                }
                // Exact 2D closest-point-on-AABB collision against skyscraper walls
                val halfW = p.widthX * 0.5f
                val halfD = p.depthZ * 0.5f
                val closestX = bx.coerceIn(p.posX - halfW, p.posX + halfW)
                val closestZ = bz.coerceIn(p.posZ - halfD, p.posZ + halfD)
                val dx = bx - closestX
                val dz = bz - closestZ
                val d2 = dx * dx + dz * dz
                if (d2 in 1e-6f..(bodyRad * bodyRad)) {
                    val dist = sqrt(d2)
                    val push = bodyRad - dist
                    bx += (dx / dist) * push
                    bz += (dz / dist) * push
                    hit = true
                } else if (d2 <= 1e-6f) {
                    val penL = abs(bx - (p.posX - halfW))
                    val penR = abs((p.posX + halfW) - bx)
                    val penN = abs(bz - (p.posZ - halfD))
                    val penS = abs((p.posZ + halfD) - bz)
                    when (min(min(penL, penR), min(penN, penS))) {
                        penL -> bx = p.posX - halfW - bodyRad
                        penR -> bx = p.posX + halfW + bodyRad
                        penN -> bz = p.posZ - halfD - bodyRad
                        else -> bz = p.posZ + halfD + bodyRad
                    }
                    hit = true
                }
            }
            1 -> {
                if (feetY >= p.posY + p.heightY * 0.28f - 2.4f) {
                    outXZ[0] = bx; outXZ[1] = bz; return false
                }
                val pierOff = p.widthX * 0.44f
                for (pxCenter in floatArrayOf(p.posX - pierOff, p.posX + pierOff)) {
                    val dx = bx - pxCenter; val dz = bz - p.posZ
                    val sep = bodyRad + 3.6f
                    val d2 = dx * dx + dz * dz
                    if (d2 in 0.0001f..(sep * sep)) {
                        val dist = sqrt(d2)
                        bx += (dx / dist) * (sep - dist)
                        bz += (dz / dist) * (sep - dist)
                        hit = true
                    }
                }
            }
            else -> {
                val propRad = solidPropCylinderRadius(p)
                if (propRad > 0f) {
                    val sep = bodyRad + propRad
                    val dx = bx - p.posX; val dz = bz - p.posZ
                    val d2 = dx * dx + dz * dz
                    if (d2 in 0.0001f..(sep * sep)) {
                        val dist = sqrt(d2)
                        bx += (dx / dist) * (sep - dist)
                        bz += (dz / dist) * (sep - dist)
                        hit = true
                    }
                }
            }
        }
        outXZ[0] = bx
        outXZ[1] = bz
        return hit
    }

    private fun resolveMechCollisions() {
        val pRad = chassis.collisionRadiusM
        val depenScratch = goAroundScratch
        for (pass in 0 until 2) {
            // Player vs Static Props & Solid Obstacles (City AABBs, Jungle Trunks, Desert Spires/Palms; pass-over on rooftops/skybridges)
            for (p in props) {
                if (!p.active || p.kind == 2) continue
                if (resolveBodyVsProp(posX, posZ, pRad, p, depenScratch, posY)) {
                    posX = depenScratch[0]
                    posZ = depenScratch[1]
                }
            }

            // Player & Hostiles vs Animate Convoy Crawlers / Citadel Objectives
            for (o in objectives) {
                if (!o.active || o.completed) continue
                val oRad = if (o.kind == 1) 5.2f else if (o.kind == 3 || o.kind == 0) 7.4f else 3.2f
                val minP = pRad + oRad
                val dxO = posX - o.posX; val dzO = posZ - o.posZ
                val d2O = dxO * dxO + dzO * dzO
                if (d2O in 0.0001f..(minP * minP)) {
                    val dist = sqrt(d2O)
                    posX += (dxO / dist) * (minP - dist)
                    posZ += (dzO / dist) * (minP - dist)
                }
            }

            // Player vs Multiplayer Mech Peers ("MECH")
            for (peer in SenviaMultiplayerNetEngine.activePeersFor("MECH")) {
                val minPeer = pRad + 3.2f
                val dxP = posX - peer.x; val dzP = posZ - peer.z
                val d2P = dxP * dxP + dzP * dzP
                if (d2P in 0.0001f..(minPeer * minPeer)) {
                    val dist = sqrt(d2P)
                    posX += (dxP / dist) * (minPeer - dist)
                    posZ += (dzP / dist) * (minPeer - dist)
                }
            }

            // Player vs Hostiles + Hostiles vs Props / Objectives + Hostile vs Hostile
            for (hi in hostiles.indices) {
                val h = hostiles[hi]
                if (!h.active || h.hp <= 0f) continue
                val hRad = h.chassis.collisionRadiusM
                for (p in props) {
                    if (!p.active || p.kind == 2) continue
                    if (resolveBodyVsProp(h.posX, h.posZ, hRad, p, depenScratch)) {
                        h.posX = depenScratch[0]
                        h.posZ = depenScratch[1]
                    }
                }
                for (o in objectives) {
                    if (!o.active || o.completed) continue
                    val oRad = if (o.kind == 1) 5.0f else if (o.kind == 3 || o.kind == 0) 7.2f else 3.0f
                    val sepO = hRad + oRad
                    val dxO = h.posX - o.posX; val dzO = h.posZ - o.posZ
                    val d2O = dxO * dxO + dzO * dzO
                    if (d2O in 0.0001f..(sepO * sepO)) {
                        val dist = sqrt(d2O)
                        h.posX += (dxO / dist) * (sepO - dist)
                        h.posZ += (dzO / dist) * (sepO - dist)
                    }
                }
                // Player vs Hostile solid separation
                val dx = posX - h.posX
                val dz = posZ - h.posZ
                val minSep = pRad + hRad
                val d2 = dx * dx + dz * dz
                if (d2 in 0.0001f..(minSep * minSep)) {
                    val dist = sqrt(d2)
                    val nx = dx / dist; val nz = dz / dist
                    val ov = (minSep - dist) * 0.5f
                    posX += nx * ov; posZ += nz * ov
                    h.posX -= nx * ov; h.posZ -= nz * ov
                }
                // Hostile vs Hostile
                for (hj in hi + 1 until hostiles.size) {
                    val o = hostiles[hj]
                    if (!o.active || o.hp <= 0f) continue
                    val minO = hRad + o.chassis.collisionRadiusM
                    val ex = h.posX - o.posX; val ez = h.posZ - o.posZ
                    val e2 = ex * ex + ez * ez
                    if (e2 in 0.0001f..(minO * minO)) {
                        val dist = sqrt(e2)
                        val nx = ex / dist; val nz = ez / dist
                        val ov = (minO - dist) * 0.5f
                        h.posX += nx * ov; h.posZ += nz * ov
                        o.posX -= nx * ov; o.posZ -= nz * ov
                    }
                }
            }
        }
    }

    private fun applyDamageToHostile(
        hi: Int,
        dmg: Float,
        isProjectile: Boolean,
        hitX: Float = hostiles[hi].posX,
        hitY: Float = hostiles[hi].posY + hostiles[hi].chassis.heightM * 0.58f,
        hitZ: Float = hostiles[hi].posZ,
    ) {
        val h = hostiles[hi]
        val hFrac = ((hitY - h.posY) / h.chassis.heightM.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val tYaw = h.yawRad + h.torsoYawOffset
        val lat = (hitX - h.posX) * cos(tYaw) + (hitZ - h.posZ) * sin(tYaw)
        val armThresh = 1.05f * h.chassis.modelScale
        var finalDmg = dmg
        val limbScale = (dmg / (h.maxHp * 0.32f).coerceAtLeast(24f)).coerceIn(0.06f, 0.65f)
        when {
            hFrac < 0.42f -> {
                val wasOk = h.legsHp01 > 0.05f
                h.legsHp01 = (h.legsHp01 - limbScale).coerceAtLeast(0f)
                if (wasOk && h.legsHp01 <= 0.05f) {
                    spawnSparkBurst(hitX, hitY, hitZ, 12, 0xFFFACC15.toInt())
                    hudAlertBanner = "🎯 ${h.callsign} LEG ACTUATOR CRIPPLED!"
                    hudAlertTimerSec = 2.0f
                }
            }
            hFrac > 0.82f -> {
                finalDmg = dmg * 1.55f
                h.headHp01 = (h.headHp01 - limbScale * 1.25f).coerceAtLeast(0f)
                h.aiTrackDisruptSec = max(h.aiTrackDisruptSec, 1.35f)
                spawnSparkBurst(hitX, hitY, hitZ, 10, 0xFF38BDF8.toInt())
            }
            lat < -armThresh -> {
                val wasOk = h.leftArmHp01 > 0.05f
                h.leftArmHp01 = (h.leftArmHp01 - limbScale * 1.15f).coerceAtLeast(0f)
                if (wasOk && h.leftArmHp01 <= 0.05f) {
                    spawnExplosion(hitX, hitY, hitZ, 2.8f * h.chassis.modelScale)
                    hudAlertBanner = "💥 SEVERED ${h.callsign} LEFT AC ARM!"
                    hudAlertTimerSec = 2.2f
                }
            }
            lat > armThresh -> {
                val wasOk = h.rightArmHp01 > 0.05f
                h.rightArmHp01 = (h.rightArmHp01 - limbScale * 1.15f).coerceAtLeast(0f)
                if (wasOk && h.rightArmHp01 <= 0.05f) {
                    spawnExplosion(hitX, hitY, hitZ, 2.8f * h.chassis.modelScale)
                    hudAlertBanner = "💥 SEVERED ${h.callsign} RIGHT PPC ARM!"
                    hudAlertTimerSec = 2.2f
                }
            }
        }
        h.hp = (h.hp - finalDmg).coerceAtLeast(0f)
        h.hitFlashTimer = 0.14f
        if (isProjectile) {
            h.aiTrackDisruptSec = max(h.aiTrackDisruptSec, 0.80f)
            h.aiFlinchYawRad = if ((hi and 1) == 0) 0.36f else -0.36f
        }
        if (h.hp <= 0f) {
            h.active = false
            killsTotal++
            val tons = (h.chassis.tonnage / 5).coerceAtLeast(5)
            salvageTons += tons
            salvageCredits += h.salvageReward

            // Recover ammunition & weapon modules from defeated opponent
            maxBallisticAmmo = effectiveMaxBallisticAmmo()
            maxMissileAmmo = effectiveMaxMissileAmmo()
            val acDrop = 6 + h.chassis.ordinal * 4 + (if (h.isBoss) 6 else 0)
            val lrmDrop = 3 + h.chassis.ordinal * 2 + (if (h.isBoss) 4 else 0)
            val prevAc = ballisticAmmo
            val prevLrm = missileAmmo
            ballisticAmmo = (ballisticAmmo + acDrop).coerceAtMost(maxBallisticAmmo)
            missileAmmo = (missileAmmo + lrmDrop).coerceAtMost(maxMissileAmmo)
            val recAc = ballisticAmmo - prevAc
            val recLrm = missileAmmo - prevLrm
            recoveredAmmoTotal += recAc + recLrm
            energyCap01 = (energyCap01 + 0.25f).coerceAtMost(1.0f)

            val wpnPool = arrayOf(
                MechUpgradeModule.PRIMARY_ENERGY,
                MechUpgradeModule.BALLISTIC_GAUSS,
                MechUpgradeModule.MISSILE_PODS,
            )
            val salvagedMod = wpnPool[(h.chassis.ordinal + killsTotal) % wpnPool.size]
            val targetTier = (h.chassis.ordinal + 2).coerceIn(2, 5)
            val curLvl = upgradeLevels[salvagedMod.index]
            val wpnMsg = if (curLvl < targetTier) {
                upgradeLevels[salvagedMod.index] = (curLvl + 1).coerceAtMost(5)
                recoveredWeaponsCount++
                maxBallisticAmmo = effectiveMaxBallisticAmmo()
                maxMissileAmmo = effectiveMaxMissileAmmo()
                "RECOVERED ${salvagedMod.tierNames[upgradeLevels[salvagedMod.index] - 1]}"
            } else {
                salvageCredits += 140
                recoveredWeaponsCount++
                "SALVAGED ${salvagedMod.shortLabel} CORE (+140 CR)"
            }

            // Drop a physical glowing Battlefield Salvage Pod at the wreck site granting bonus Salvaged Tonnage (+T), credits & ammo!
            val podBonusTons = (4 + h.chassis.ordinal * 3 + (if (h.isBoss) 4 else 0))
            supplyZones.firstOrNull { !it.active || (it.isAirdrop && it.supplyReserve01 <= 0.05f) }?.apply {
                this.active = true
                this.posX = h.posX
                this.posZ = h.posZ
                this.posY = h.posY
                this.radiusM = 16.0f
                this.isFriendly = true
                this.isAirdrop = true
                this.isSalvageCrate = true
                this.crateSalvageCredits = (h.salvageReward / 2).coerceAtLeast(45)
                this.crateSalvageTons = podBonusTons
                this.crateAcAmmo = acDrop
                this.crateLrmAmmo = lrmDrop
                this.crateWeaponModuleIdx = salvagedMod.index
                this.crateWeaponLabel = salvagedMod.shortLabel
                this.brokenOpen = false
                this.openAnim01 = 0f
                this.openFadeSec = 0f
                this.dropAltitudeM = 0f
                this.supplyReserve01 = 1.0f
                this.label = "SALVAGE POD +${podBonusTons}T"
            }

            spawnExplosion(h.posX, h.posY + h.chassis.heightM * 0.55f, h.posZ, 7.5f * h.chassis.modelScale)
            if (missionType == MechMissionType.SURVIVAL_GAUNTLET) {
                survivalKills++
                val pts = ((h.chassis.tonnage * 12) + survivalWave * 150) * (if (h.isBoss) 2 else 1)
                survivalScore += pts
                hudAlertBanner = "🏆 +$pts PTS (${h.callsign}) • SCORE $survivalScore"
                hudAlertTimerSec = 2.8f
            } else {
                hudAlertBanner = "DESTROYED ${h.callsign} (+${h.salvageReward} CR • +$recAc AC +$recLrm LRM • $wpnMsg)"
                hudAlertTimerSec = 3.1f
            }
            recountActiveHostiles()
            cycleTargetLock()
        }
    }

    private fun applyDamageToObjective(oi: Int, dmg: Float) {
        val o = objectives[oi]
        o.hp = (o.hp - dmg).coerceAtLeast(0f)
        if (o.hp <= 0f && !o.completed) {
            o.completed = true
            salvageCredits += 240
            spawnExplosion(o.posX, o.posY + 4f, o.posZ, 9.5f)
            hudAlertBanner = "DESTROYED ${o.label} (+240 CR)"
            hudAlertTimerSec = 2.6f
            if (missionType == MechMissionType.FORT_INFILTRATION && o.kind == 3) {
                completeMissionVictory()
            }
        }
    }

    private fun applyDamageToPlayer(
        dmg: Float,
        hitX: Float = posX,
        hitY: Float = posY + chassis.heightM * 0.58f,
        hitZ: Float = posZ,
    ) {
        if (hp <= 0f) return
        val armorLvl = upgradeLevels[MechUpgradeModule.REACTIVE_ARMOR.index]
        val mit = (1.0f - (armorLvl - 1) * 0.08f).coerceIn(0.58f, 1.0f)
        val eff = dmg * mit
        val hFrac = ((hitY - posY) / chassis.heightM.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val tYaw = legYawRad + torsoYawOffsetRad
        val lat = (hitX - posX) * cos(tYaw) + (hitZ - posZ) * sin(tYaw)
        val armThresh = 1.05f * chassis.modelScale
        val zoneLoss = (eff / (maxHp * 0.42f).coerceAtLeast(40f)).coerceIn(0.02f, 0.45f)
        when {
            hFrac < 0.40f -> legsArmor01 = (legsArmor01 - zoneLoss).coerceIn(0f, 1f)
            hFrac > 0.84f -> headArmor01 = (headArmor01 - zoneLoss * 0.85f).coerceIn(0f, 1f)
            lat < -armThresh -> leftArmArmor01 = (leftArmArmor01 - zoneLoss).coerceIn(0f, 1f)
            lat > armThresh -> rightArmArmor01 = (rightArmArmor01 - zoneLoss).coerceIn(0f, 1f)
            else -> torsoArmor01 = (torsoArmor01 - zoneLoss * 0.75f).coerceIn(0f, 1f)
        }
        hp = (hp - eff).coerceAtLeast(0f)
        camShakeVelPitch -= (eff / maxHp.coerceAtLeast(100f)).coerceIn(0.04f, 0.22f)
        if (hp <= 0f) {
            missionFailed = true
            missionActive = false
            if (missionType == MechMissionType.SURVIVAL_GAUNTLET) {
                pendingSurvivalScoreEntry = true
                hudAlertBanner = "🏆 SURVIVAL OVER — WAVE $survivalWave • SCORE $survivalScore"
            } else {
                pendingMissionFailedDialog = true
                hudAlertBanner = "CHASSIS CRITICAL // MISSION FAILED"
            }
            hudAlertTimerSec = 5.0f
            SimProceduralSoundEngine.triggerExplosionBoomAtDistance(0f, 450.0f)
        }
    }

    private fun nearestActiveHostileDistM(): Int {
        var best = 9999f
        for (h in hostiles) {
            if (!h.active || h.hp <= 0f) continue
            val d = hypot(h.posX - posX, h.posZ - posZ)
            if (d < best) best = d
        }
        return if (best > 9000f) 0 else best.roundToInt()
    }

    private fun stepMissionObjectives(dt: Float) {
        if (!missionActive) return
        // Step Tactical Waypoint Progression
        if (activeWaypointIdx in waypoints.indices) {
            val wp = waypoints[activeWaypointIdx]
            if (wp.active && !wp.reached && hypot(wp.posX - posX, wp.posZ - posZ) <= wp.radiusM) {
                wp.reached = true
                salvageCredits += 90
                SimProceduralSoundEngine.triggerHardDockLatchClunk()
                hudAlertBanner = "WAYPOINT ${wp.label} CLEARED (+90 CR)"
                hudAlertTimerSec = 2.4f
                while (activeWaypointIdx < waypoints.size && (!waypoints[activeWaypointIdx].active || waypoints[activeWaypointIdx].reached)) {
                    activeWaypointIdx++
                }
            }
        }
        recountActiveHostiles()
        when (missionType) {
            MechMissionType.SKIRMISH,
            MechMissionType.PATROL_SWEEP,
            MechMissionType.BASE_DEFENSE,
            MechMissionType.TITAN_ASSAULT -> {
                val baseOk = (missionType != MechMissionType.BASE_DEFENSE) || objectives[0].hp > 0f
                val nearM = nearestActiveHostileDistM()
                val baseTag = if (missionType == MechMissionType.BASE_DEFENSE) " • CORE ${(objectives[0].hp / objectives[0].maxHp.coerceAtLeast(1f) * 100f).roundToInt()}%" else ""
                missionStatusBanner = if (remainingHostiles > 0) {
                    "ELIMINATE ALL: $remainingHostiles LEFT (${nearM}m)$baseTag"
                } else "✓ SECTOR CLEAR — MISSION COMPLETE!"
                if (remainingHostiles == 0 && baseOk) completeMissionVictory()
            }

            MechMissionType.SURVIVAL_GAUNTLET -> {
                if (remainingHostiles > 0) {
                    val nearM = nearestActiveHostileDistM()
                    missionStatusBanner = "🏆 WAVE $survivalWave • $remainingHostiles LEFT (${nearM}m) • SCORE $survivalScore"
                } else {
                    if (survivalIntermissionSec <= 0f) {
                        val waveBonus = 500 * survivalWave
                        survivalScore += waveBonus
                        salvageCredits += 280
                        hp = (hp + maxHp * 0.28f).coerceAtMost(maxHp)
                        headArmor01 = (headArmor01 + 0.30f).coerceAtMost(1f)
                        torsoArmor01 = (torsoArmor01 + 0.30f).coerceAtMost(1f)
                        leftArmArmor01 = (leftArmArmor01 + 0.30f).coerceAtMost(1f)
                        rightArmArmor01 = (rightArmArmor01 + 0.30f).coerceAtMost(1f)
                        legsArmor01 = (legsArmor01 + 0.30f).coerceAtMost(1f)
                        ballisticAmmo = (ballisticAmmo + (maxBallisticAmmo * 0.25f).roundToInt()).coerceAtMost(maxBallisticAmmo)
                        missileAmmo = (missileAmmo + (maxMissileAmmo * 0.25f).roundToInt()).coerceAtMost(maxMissileAmmo)
                        survivalIntermissionSec = 10.0f
                        hudAlertBanner = "✓ WAVE $survivalWave CLEARED (+$waveBonus PTS, +28% ARMOR) — NEXT IN 10s"
                        hudAlertTimerSec = 3.6f
                        SimProceduralSoundEngine.triggerHardDockLatchClunk()
                    } else {
                        survivalIntermissionSec -= dt
                        val secLeft = kotlin.math.ceil(survivalIntermissionSec.coerceAtLeast(0f)).toInt()
                        missionStatusBanner = "🏆 WAVE $survivalWave CLEAR • NEXT SWARM IN ${secLeft}s • SCORE $survivalScore"
                        if (survivalIntermissionSec <= 0f) {
                            survivalWave++
                            spawnSurvivalWave(survivalWave)
                        }
                    }
                }
            }

            MechMissionType.CONVOY_AMBUSH -> {
                var aliveConvoy = 0
                var maxProg = 0f
                var nearestCrawlerM = 9999f
                val totalLegSpan = hypot(convoyDestX - convoyOriginX, convoyDestZ - convoyOriginZ).coerceAtLeast(1f)
                val depenScratch = goAroundScratch
                for (i in 0 until 3) {
                    val o = objectives[i]
                    if (!o.active || o.kind != 1 || o.completed) continue
                    aliveConvoy++
                    val dc = hypot(o.posX - posX, o.posZ - posZ)
                    if (dc < nearestCrawlerM) nearestCrawlerM = dc
                    val wpIdx = convoyWaypointIdx[i].coerceIn(0, convoyRoutePts.lastIndex)
                    val tgt = convoyRoutePts[wpIdx]
                    val dxT = tgt.first - o.posX
                    val dzT = tgt.second - o.posZ
                    val distT = hypot(dxT, dzT)
                    if (distT < 22f) {
                        if (wpIdx < convoyRoutePts.lastIndex) {
                            convoyWaypointIdx[i] = wpIdx + 1
                        } else {
                            // Convoy reached Extraction Gate Omega (Point B)
                            missionFailed = true
                            missionActive = false
                            pendingMissionFailedDialog = true
                            hudAlertBanner = "CONVOY ESCAPED THROUGH GATE OMEGA — MISSION FAILED"
                            hudAlertTimerSec = 5.0f
                            missionStatusBanner = "CONVOY ESCAPED TO GATE OMEGA!"
                            return
                        }
                    } else {
                        val desiredYaw = atan2(dxT, -dzT)
                        val avoidYaw = computeAutoGoAroundYawAndSlide(100 + i, o.posX, o.posZ, 4.8f, desiredYaw, 14.0f)[0]
                        val yawErr = GrovePiTessellationMath.wrapAngleSignedPi(avoidYaw - o.yawRad)
                        o.yawRad = GrovePiTessellationMath.wrapAngleSignedPi(o.yawRad + yawErr.coerceIn(-1.45f * dt, 1.45f * dt))
                        o.posX = (o.posX + sin(o.yawRad) * o.speedMps * dt).coerceIn(-WORLD_HALF_EXTENT_M, WORLD_HALF_EXTENT_M)
                        o.posZ = (o.posZ - cos(o.yawRad) * o.speedMps * dt).coerceIn(-WORLD_HALF_EXTENT_M, WORLD_HALF_EXTENT_M)
                        for (p in props) {
                            if (!p.active || p.kind == 2) continue
                            if (resolveBodyVsProp(o.posX, o.posZ, 4.8f, p, depenScratch)) {
                                o.posX = depenScratch[0]
                                o.posZ = depenScratch[1]
                            }
                        }
                    }
                    o.posY = terrainHeightAt(o.posX, o.posZ)
                    val remDest = hypot(convoyDestX - o.posX, convoyDestZ - o.posZ)
                    val prog = (1f - remDest / totalLegSpan).coerceIn(0f, 1f)
                    if (prog > maxProg) maxProg = prog
                }
                convoyTransitProgress01 = maxProg
                val cDist = if (nearestCrawlerM > 9000f) 0 else nearestCrawlerM.roundToInt()
                missionStatusBanner = "DESTROY CONVOY: $aliveConvoy/3 LEFT (${cDist}m) • ${(maxProg * 100f).roundToInt()}% TRANSIT"
                if (aliveConvoy == 0) completeMissionVictory()
            }

            MechMissionType.FORT_INFILTRATION -> {
                val fort = objectives[0]
                if (fort.active && fort.kind == 3 && !fort.completed) {
                    val dFort = hypot(fort.posX - posX, fort.posZ - posZ)
                    if (dFort < 34f) {
                        fort.progress01 = (fort.progress01 + dt * 0.36f).coerceIn(0f, 1f)
                        if (fort.progress01 >= 1f) {
                            fort.completed = true
                            salvageCredits += 320
                            SimProceduralSoundEngine.triggerHardDockLatchClunk()
                            completeMissionVictory()
                            return
                        }
                    }
                    val hpPct = (fort.hp / fort.maxHp.coerceAtLeast(1f) * 100f).roundToInt()
                    missionStatusBanner = "CITADEL CORE: ${dFort.roundToInt()}m • BREACH ${(fort.progress01 * 100f).roundToInt()}% OR DESTROY ($hpPct%)"
                } else {
                    completeMissionVictory()
                }
            }

            MechMissionType.RECON_UPLINK -> {
                var doneCount = 0
                var nextLabel = ""
                var nextDistM = 9999f
                for (i in 0 until 3) {
                    val o = objectives[i]
                    if (!o.active || o.kind != 2) continue
                    if (o.completed) {
                        doneCount++
                    } else {
                        val db = hypot(o.posX - posX, o.posZ - posZ)
                        if (db < nextDistM) {
                            nextDistM = db
                            nextLabel = o.label
                        }
                        if (db < 30f) {
                            o.progress01 = (o.progress01 + dt * 0.45f).coerceIn(0f, 1f)
                            if (o.progress01 >= 1f) {
                                o.completed = true
                                salvageCredits += 180
                                SimProceduralSoundEngine.triggerHardDockLatchClunk()
                                hudAlertBanner = "✓ ${o.label} UPLOADED (${doneCount + 1}/3 • +180 CR)"
                                hudAlertTimerSec = 2.6f
                                doneCount++
                            }
                        }
                    }
                }
                val nd = if (nextDistM > 9000f) 0 else nextDistM.roundToInt()
                missionStatusBanner = if (doneCount < 3) {
                    "RECON: $doneCount/3 • NEXT $nextLabel (${nd}m)"
                } else "✓ ALL 3 BEACONS UPLOADED — MISSION COMPLETE!"
                if (doneCount >= 3) completeMissionVictory()
            }
        }
    }

    fun consumePendingVictoryBayDialog(): Boolean {
        if (!pendingVictoryBayDialog) return false
        pendingVictoryBayDialog = false
        return true
    }

    private fun completeMissionVictory() {
        missionVictory = true
        missionActive = false
        inMechBayState = true
        pendingVictoryBayDialog = true
        lastClearedMissionTitle = missionType.title
        lastClearedRewardCr = missionType.rewardCredits
        missionsCleared++
        campaignChapter = (missionsCleared % 6) + 1
        salvageCredits += missionType.rewardCredits
        salvageTons += 8
        saveCampaignProfile()
        hudAlertBanner = "MISSION ACCOMPLISHED — RETURNING TO MECH BAY (+${missionType.rewardCredits} CR)"
        hudAlertTimerSec = 4.5f
        SimProceduralSoundEngine.triggerHardDockLatchClunk()
    }

    fun updateCameraBasisAndMatrices(w: Float, h: Float) {
        val effYaw = legYawRad + torsoYawOffsetRad + lookYawDriftRad
        val effPitch = (torsoPitchRad + lookPitchDriftRad).coerceIn(-0.48f, 0.52f)
        val eyeBobY = ((camShakePitchRad + recoilPitchOffsetRad) * 4.5f).coerceIn(-0.55f, 0.55f)
        val aspect = (w / h.coerceAtLeast(1f)).coerceIn(0.45f, 2.8f)
        // Exact match to Matrix.perspectiveM(..., 60f, ...): tan(30 deg) = 0.57735027f
        focalPx = (h * 0.5f) / 0.57735027f

        var lookTgtX: Float
        var lookTgtY: Float
        var lookTgtZ: Float
        val cp = cos(effPitch)
        val aimFx = sin(effYaw) * cp
        val aimFy = sin(effPitch)
        val aimFz = -cos(effYaw) * cp

        when (cameraMode) {
            MechCameraMode.COCKPIT_CANOPY -> {
                val headH = posY + chassis.heightM * 0.84f + eyeBobY
                camEyeX = posX + aimFx * 1.1f
                camEyeY = headH
                camEyeZ = posZ + aimFz * 1.1f
                lookTgtX = camEyeX + aimFx * 140f
                lookTgtY = camEyeY + aimFy * 140f
                lookTgtZ = camEyeZ + aimFz * 140f
            }
            MechCameraMode.THIRD_PERSON_CHASE -> {
                val chaseYaw = camFollowYawRad
                val cFwdX = sin(chaseYaw)
                val cFwdZ = -cos(chaseYaw)
                val chaseD = 18.0f + chassis.modelScale * 7.5f
                val chaseH = chassis.heightM * 1.14f
                val baseEyeY = if (smoothedCamEyeY != 0f) smoothedCamEyeY else (posY + chaseH)
                camEyeX = posX - cFwdX * chaseD
                camEyeZ = posZ - cFwdZ * chaseD
                camEyeY = max(terrainHeightAt(camEyeX, camEyeZ) + 2.8f, baseEyeY) + eyeBobY
                val muzzleY = posY + chassis.heightM * 0.72f
                lookTgtX = posX + aimFx * 140f
                lookTgtY = muzzleY + aimFy * 140f
                lookTgtZ = posZ + aimFz * 140f
            }
            MechCameraMode.TACTICAL_ORBIT -> {
                val orbAng = simTimeSec * 0.42f + effYaw
                val orbD = 26.0f * chassis.modelScale
                camEyeX = posX + sin(orbAng) * orbD
                camEyeY = posY + chassis.heightM * 1.55f
                camEyeZ = posZ + cos(orbAng) * orbD
                lookTgtX = posX
                lookTgtY = posY + chassis.heightM * 0.55f
                lookTgtZ = posZ
            }
        }

        val lx = lookTgtX - camEyeX
        val ly = lookTgtY - camEyeY
        val lz = lookTgtZ - camEyeZ
        val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
        camFwdX = lx / lLen; camFwdY = ly / lLen; camFwdZ = lz / lLen
        val rx = -camFwdZ; val rz = camFwdX
        val rLen = hypot(rx, rz).coerceAtLeast(1e-4f)
        camRightX = rx / rLen; camRightY = 0f; camRightZ = rz / rLen
        camUpX = camRightY * camFwdZ - camRightZ * camFwdY
        camUpY = camRightZ * camFwdX - camRightX * camFwdZ
        camUpZ = camRightX * camFwdY - camRightY * camFwdX

        Matrix.setLookAtM(
            viewMatrix, 0,
            camEyeX, camEyeY, camEyeZ,
            lookTgtX, lookTgtY, lookTgtZ,
            camUpX, camUpY, camUpZ,
        )
        Matrix.perspectiveM(projMatrix, 0, 60f, aspect, 0.8f, 1250f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)
    }

    fun projectWorldPoint(wx: Float, wy: Float, wz: Float, w: Float, h: Float, out: FloatArray): Boolean {
        val dx = wx - camEyeX; val dy = wy - camEyeY; val dz = wz - camEyeZ
        val depth = dx * camFwdX + dy * camFwdY + dz * camFwdZ
        val clipX = vpMatrix[0] * wx + vpMatrix[4] * wy + vpMatrix[8] * wz + vpMatrix[12]
        val clipY = vpMatrix[1] * wx + vpMatrix[5] * wy + vpMatrix[9] * wz + vpMatrix[13]
        val clipW = vpMatrix[3] * wx + vpMatrix[7] * wy + vpMatrix[11] * wz + vpMatrix[15]
        if (depth <= 0.65f || clipW <= 0.65f) {
            out[3] = depth
            return false
        }
        val invW = 1.0f / clipW
        out[0] = (clipX * invW * 0.5f + 0.5f) * w
        out[1] = (0.5f - clipY * invW * 0.5f) * h
        out[2] = focalPx * invW
        out[3] = depth
        return true
    }
}

// =================================================================================================
// SHARED 3D MECH ARTICULATED GEOMETRY BUILDER (Supports Software 3D+ and OpenGL ES 2.0)
// =================================================================================================

