package com.senvia.workspace.grove

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Section 2.1: Structural node taxonomy defining the load-bearing body, soft tissue, and external morphology.
 */
enum class StructuralNodeType {
    SKELETON_ROOT,
    BONE,
    VERTEBRA,
    JOINT,
    CARTILAGE,
    LIGAMENT,
    TENDON,
    MUSCLE,
    FASCIA,
    SOFT_TISSUE,
    SKIN_REGION,
    APPENDAGE_TIP,
}

enum class JointType {
    FIXED,
    HINGE,
    BALL_AND_SOCKET,
    SADDLE,
    PIVOT,
    PLANAR,
    ELASTIC,
    SPINAL_COUPLING,
}

enum class ActuatorType {
    SKELETAL_MUSCLE,
    BRANCHING_MUSCLE_TENDON,
    ELASTIC_APONEUROSIS,
}

/**
 * Section 2.3: All 14 non-omniscient sensory modalities witnessing Sanctuary Grove.
 */
enum class SensorType {
    VISION,
    HEARING,
    SMELL,
    TASTE,
    TOUCH,
    TEMPERATURE,
    PAIN,
    PROPRIOCEPTION,
    VESTIBULAR,
    PRESSURE,
    HYDRATION,
    ENERGY_RESERVE,
    INJURY,
    SOCIAL_SIGNAL,
}

/**
 * Section 3: Multigraph edge types allowing simultaneous structural, mechanical, neural,
 * vascular, thermal, and developmental relationships between the same pair of nodes.
 */
enum class EdgeType {
    PARENT_CHILD,
    JOINT_CONNECTION,
    MUSCLE_ATTACHMENT,
    TENDON_BRANCH,
    LIGAMENT_CONSTRAINT,
    NEURAL_EXCITATION,
    SENSORY_FEEDBACK,
    BLOOD_SUPPLY,
    HEAT_TRANSFER,
    LOAD_TRANSFER,
    COLLISION_EXCLUSION,
    SYMMETRY,
    DEVELOPMENTAL_RELATION,
    BEHAVIORAL_DEPENDENCY,
}

/**
 * Section 4: Overlapping filtered multigraph views over a single stored AnimalStructuralGraph.
 */
enum class AnimalGraphLayerView(val label: String) {
    ANATOMICAL("Anatomical"),
    MECHANICAL("Mechanical"),
    NEURAL("Neural"),
    THERMAL("Thermal"),
    DEVELOPMENTAL("Developmental"),
    BEHAVIORAL("Behavioral"),
}

enum class CoatMorphologyType(val label: String) {
    FUR_PELAGE("Winter Pelage Fur"),
    FEATHER_PLUMAGE("Aerodynamic Plumage"),
    ECTOTHERM_SCALES("Dermal Scales"),
}

/**
 * Section 6: Core behavior families & concrete actions gated by structural capabilities.
 */
enum class AnimalBehaviorFamily(val label: String) {
    MAINTENANCE("Maintenance"),
    LOCOMOTION("Locomotion"),
    PERCEPTION("Perception"),
    SPATIAL("Spatial"),
    SOCIAL("Social"),
    DEFENSIVE_RECOVERY("Defensive & Recovery"),
    ECOLOGICAL("Ecological"),
}

enum class AnimalBehaviorId(
    val label: String,
    val family: AnimalBehaviorFamily,
    val requiresLimbs: Boolean = false,
    val requiresWings: Boolean = false,
    val requiresWaterDepthM: Float = 0f,
    val minEnergyRatio: Float = 0.0f,
    val maxInjuryTolerance: Float = 1.0f,
) {
    REST("Rest & Conserve", AnimalBehaviorFamily.MAINTENANCE),
    SLEEP("Deep Sleep", AnimalBehaviorFamily.MAINTENANCE),
    DRINK("Approach & Drink Water", AnimalBehaviorFamily.MAINTENANCE, minEnergyRatio = 0.04f),
    BATHE_SPLASH("Wade & Bathe in Pond", AnimalBehaviorFamily.MAINTENANCE, minEnergyRatio = 0.06f),
    FEED("Browse & Forage", AnimalBehaviorFamily.ECOLOGICAL, minEnergyRatio = 0.04f),
    THERMOREGULATE_SHADE("Seek Cool Canopy Shade", AnimalBehaviorFamily.MAINTENANCE),
    THERMOREGULATE_BASK("Bask in Warmth", AnimalBehaviorFamily.MAINTENANCE),
    WALK_EXPLORE("Walk & Patrol Range", AnimalBehaviorFamily.LOCOMOTION, minEnergyRatio = 0.10f),
    TROT_TRAVERSE("Trot Across Clearing", AnimalBehaviorFamily.LOCOMOTION, requiresLimbs = true, minEnergyRatio = 0.24f, maxInjuryTolerance = 0.35f),
    RUN_EVADE("Run to Cover", AnimalBehaviorFamily.LOCOMOTION, requiresLimbs = true, minEnergyRatio = 0.32f, maxInjuryTolerance = 0.22f),
    SWIM_CROSS("Swim Pond Basin", AnimalBehaviorFamily.LOCOMOTION, requiresWaterDepthM = 0.16f, minEnergyRatio = 0.18f),
    FLY_SOAR("Soar Thermal Plume", AnimalBehaviorFamily.LOCOMOTION, requiresWings = true, minEnergyRatio = 0.22f, maxInjuryTolerance = 0.18f),
    ORIENT_INSPECT("Orient & Scent-Sample", AnimalBehaviorFamily.PERCEPTION),
    FOLLOW_KIN("Follow & Maintain Group Spacing", AnimalBehaviorFamily.SOCIAL, minEnergyRatio = 0.08f),
    SEEK_COVER_DEESCALATE("De-escalate & Withdraw", AnimalBehaviorFamily.DEFENSIVE_RECOVERY, minEnergyRatio = 0.06f),
    PROTECT_INJURED_LIMB("Offload Limb & Recover", AnimalBehaviorFamily.DEFENSIVE_RECOVERY),
}

class BoneNode(
    val id: Int,
    val name: String,
    val nodeType: StructuralNodeType,
    val parentBoneId: Int,
    val restDirX: Float,
    val restDirY: Float,
    val restDirZ: Float,
    val adultLengthM: Float,
    val baseRadiusM: Float,
    val densityKgPerM3: Float = 1120f,
    val stiffnessNPerM: Float = 48000f,
    val failureThresholdN: Float = 3800f,
    val isGroundContactTip: Boolean = false,
    val limbGroupIndex: Int = -1, // 0=FL, 1=FR, 2=HL, 3=HR, 4=WingL, 5=WingR
) {
    var lengthM: Float = adultLengthM
    var radiusM: Float = baseRadiusM
    var massKg: Float = 1.0f
    val inertiaDiag = FloatArray(3)

    // World-space articulated segment endpoints solved by forward kinematics + ground contact constraints
    var startX: Float = 0f
    var startY: Float = 0f
    var startZ: Float = 0f
    var endX: Float = 0f
    var endY: Float = 0f
    var endZ: Float = 0f

    var currentLoadN: Float = 0f
    var inGroundContact: Boolean = false

    init {
        recomputeAllometricMassAndInertia(scaleFactor = 1.0f)
    }

    fun recomputeAllometricMassAndInertia(scaleFactor: Float) {
        val g = scaleFactor.coerceIn(0.30f, 1.35f)
        lengthM = adultLengthM * g
        radiusM = baseRadiusM * g
        val volumeM3 = PI.toFloat() * radiusM * radiusM * max(0.02f, lengthM)
        massKg = (densityKgPerM3 * volumeM3).coerceAtLeast(0.015f)
        // Cylindrical principal inertia tensor diagonal (I_xx, I_yy, I_zz)
        val iPerp = (1.0f / 12.0f) * massKg * (3.0f * radiusM * radiusM + lengthM * lengthM)
        val iAxial = 0.5f * massKg * radiusM * radiusM
        inertiaDiag[0] = iPerp
        inertiaDiag[1] = iAxial
        inertiaDiag[2] = iPerp
    }
}

class JointNode(
    val id: Int,
    val name: String,
    val proximalBoneId: Int,
    val distalBoneId: Int,
    val type: JointType,
    val lowerLimitX: Float,
    val upperLimitX: Float,
    val lowerLimitY: Float = -0.35f,
    val upperLimitY: Float = 0.35f,
    val lowerLimitZ: Float = -0.35f,
    val upperLimitZ: Float = 0.35f,
    val damping: Float = 22.0f,
    val stiffness: Float = 140.0f,
    val friction: Float = 0.12f,
    val isClosedLoopConstraint: Boolean = false,
) {
    // Generalized coordinates q_i in Q_i (pitch X, yaw Y, roll Z radians)
    var angleX: Float = 0f
    var angleY: Float = 0f
    var angleZ: Float = 0f
    var velX: Float = 0f
    var velY: Float = 0f
    var velZ: Float = 0f
    var appliedTorqueX: Float = 0f
    var appliedTorqueY: Float = 0f
    var appliedTorqueZ: Float = 0f
    var targetAngleX: Float = 0f
    var targetAngleY: Float = 0f

    fun clampToAdmissibleSpace(mobilityScale: Float = 1.0f) {
        val m = mobilityScale.coerceIn(0.20f, 1.0f)
        val midX = 0.5f * (lowerLimitX + upperLimitX)
        val halfX = 0.5f * (upperLimitX - lowerLimitX) * m
        angleX = angleX.coerceIn(midX - halfX, midX + halfX)
        angleY = angleY.coerceIn(lowerLimitY * m, upperLimitY * m)
        angleZ = angleZ.coerceIn(lowerLimitZ * m, upperLimitZ * m)
    }
}

data class MuscleAttachmentPoint(
    val boneId: Int,
    val normalizedAlongBone: Float,
    val momentArmM: Float,
)

/**
 * Section 2.2: Branching muscle-tendon actuator supporting multiple origins, multiple insertions,
 * and multi-articular joint crossing with Hill-type active + passive force generation:
 *   F_m = a * F_max * f_l(l) * f_v(l_dot) + F_passive(l)
 */
class ActuatorNode(
    val id: Int,
    val name: String,
    val type: ActuatorType,
    val origins: List<MuscleAttachmentPoint>,
    val insertions: List<MuscleAttachmentPoint>,
    val crossedJointIds: IntArray,
    val adultMaxForceN: Float,
    val adultOptimalLengthM: Float,
    val actionSign: Float = 1.0f,
) {
    var maxForceN: Float = adultMaxForceN
    var optimalLengthM: Float = adultOptimalLengthM
    var excitation: Float = 0.05f
    var activation: Float = 0.05f
    var currentLengthM: Float = adultOptimalLengthM
    var contractionVelocityMps: Float = 0f
    var fatigue: Float = 0f
    var currentForceN: Float = 0f
    // Series-elastic tendon mechanics (l_mt = l_fiber + l_tendon, Delta l_t = F_m / k_t) & hinged lever moment arm r_eff(q)
    val tendonSlackLengthM: Float = adultOptimalLengthM * 0.34f
    var tendonStiffnessNPerM: Float = (adultMaxForceN / max(0.008f, adultOptimalLengthM * 0.045f)).coerceAtLeast(1200f)
    var tendonStretchM: Float = 0f
    var tendonElasticEnergyJ: Float = 0f
    var effectiveHingeMomentArmM: Float = insertions.firstOrNull()?.momentArmM ?: 0.042f

    fun evaluateHillForce(strengthMultiplier: Float = 1.0f): Float {
        val lNorm = (currentLengthM / max(0.01f, optimalLengthM)).coerceIn(0.45f, 1.65f)
        // Gaussian active force-length curve peaking at l / l_opt = 1.0
        val dL = lNorm - 1.0f
        val fLength = exp(-(dL * dL) / 0.18f)
        // Concentric / eccentric Hill force-velocity curve
        val vMax = 4.5f * optimalLengthM
        val vNorm = (contractionVelocityMps / max(0.02f, vMax)).coerceIn(-1.0f, 1.0f)
        val fVelocity = if (vNorm <= 0f) {
            // Shortening (concentric)
            ((1.0f + vNorm) / (1.0f - vNorm / 0.35f)).coerceIn(0.05f, 1.0f)
        } else {
            // Lengthening (eccentric yield plateau ~ 1.35)
            (1.0f + 0.35f * (vNorm / (0.25f + vNorm))).coerceIn(1.0f, 1.38f)
        }
        // Exponential passive tendon/fascia elasticity beyond resting optimal length
        val fPassive = if (lNorm > 1.02f) {
            maxForceN * 0.18f * (exp(3.2f * (lNorm - 1.02f)) - 1.0f).coerceIn(0f, 1.4f)
        } else {
            0f
        }
        val fatigueGain = (1.0f - 0.55f * fatigue).coerceIn(0.30f, 1.0f)
        val activeForce = activation * maxForceN * strengthMultiplier.coerceIn(0.1f, 1.0f) * fatigueGain * fLength * fVelocity
        currentForceN = (activeForce + fPassive).coerceAtLeast(0f)
        // Series-elastic tendon elongation Delta l_t = F_m / k_t & stored elastic recoil energy E_t = 0.5 * k_t * (Delta l_t)^2
        tendonStretchM = (currentForceN / tendonStiffnessNPerM.coerceAtLeast(250f)).coerceIn(0f, optimalLengthM * 0.14f)
        tendonElasticEnergyJ = 0.5f * tendonStiffnessNPerM * tendonStretchM * tendonStretchM
        return currentForceN
    }
}

/**
 * Passive Osteo-Articular Ligament Constraint Node:
 * Bridges adjacent or multi-articular bones across a hinged joint (e.g., nuchal ligament, suspensory fetlock ligament,
 * cruciate/collateral knee ligaments, supraspinous ligament). Slack inside the neutral comfort zone, then engages
 * with exponential collagen recruitment stiffness + viscoelastic damping to counter-restore hyper-extension/flexion!
 */
class PassiveLigamentNode(
    val id: Int,
    val name: String,
    val crossedJointId: Int,
    val originBoneId: Int,
    val originAlongBone: Float,
    val insertionBoneId: Int,
    val insertionAlongBone: Float,
    val neutralAngleRad: Float,
    val slackHalfBandRad: Float,
    val stiffnessNmPerRad: Float,
    val viscoelasticDampingNmSec: Float = 1.25f,
    val momentArmM: Float = 0.042f,
) {
    var currentStrainRad: Float = 0f
    var currentCounterTorqueNm: Float = 0f
    var storedElasticEnergyJ: Float = 0f

    fun evaluateCounterTorque(jointAngleRad: Float, jointVelRadPerSec: Float): Float {
        val dev = jointAngleRad - neutralAngleRad
        val absDev = kotlin.math.abs(dev)
        if (absDev <= slackHalfBandRad) {
            currentStrainRad = 0f
            currentCounterTorqueNm = -viscoelasticDampingNmSec * 0.12f * jointVelRadPerSec
            storedElasticEnergyJ = 0f
            return currentCounterTorqueNm
        }
        val excess = (absDev - slackHalfBandRad).coerceAtMost(1.15f)
        val sign = if (dev >= 0f) 1.0f else -1.0f
        // Nonlinear collagen crimp-uncrimp exponential counter-torque opposing joint excursion
        val elasticMag = stiffnessNmPerRad * excess * (1.0f + 1.85f * excess)
        val dampTorque = viscoelasticDampingNmSec * jointVelRadPerSec
        currentStrainRad = sign * excess
        currentCounterTorqueNm = (-sign * elasticMag - dampTorque).coerceIn(-95f, 95f)
        storedElasticEnergyJ = 0.5f * stiffnessNmPerRad * excess * excess
        return currentCounterTorqueNm
    }
}

class SensorNode(
    val id: Int,
    val type: SensorType,
    val attachedBoneId: Int,
    val rangeM: Float,
    val fieldOfViewRad: Float,
    val sensitivity: Float = 1.0f,
    val noiseStd: Float = 0.04f,
) {
    var adaptation: Float = 0f
    var currentSignal: Float = 0f
    var lastObservedX: Float = 0f
    var lastObservedZ: Float = 0f
    var observationConfidence: Float = 0f
}

/**
 * Section 2.4: Grounded physiological state obeying:
 *   dE/dt = E_food - E_basal - E_movement - E_thermal - E_repair
 */
class PhysiologyState(
    val isEndotherm: Boolean,
    val targetCoreTempC: Float,
    var maxEnergyJoules: Double = 180000.0,
) {
    var energyJoules: Double = maxEnergyJoules * 0.82
    var hydration: Float = 0.62f
    var coatCleanliness: Float = 0.64f
    var bodyTemperatureD: Double = targetCoreTempC.toDouble()
    val bodyTemperatureC: Float
        get() = bodyTemperatureD.toFloat()

    var oxygenDemand: Float = 0.15f
    var fatigue: Float = 0.06f
    var pain: Float = 0.0f
    var injuryLoad: Float = 0.0f
    var stressLoad: Float = 0.08f
    var sleepPressure: Float = 0.12f
    var digestiveLoad: Float = 0.10f
    var immuneLoad: Float = 0.02f

    // Last-step thermodynamic audit rates (Watts)
    var lastBasalPowerW: Float = 0f
    var lastMovementPowerW: Float = 0f
    var lastThermalRegPowerW: Float = 0f
    var lastEnvHeatLossW: Float = 0f

    fun energyRatio(): Float = (energyJoules / max(100.0, maxEnergyJoules)).toFloat().coerceIn(0f, 1f)
}

class StructuralImpairment(
    val affectedNodeId: Int,
    val label: String,
    var strengthMultiplier: Float = 0.45f,
    var mobilityMultiplier: Float = 0.55f,
    var painMultiplier: Float = 0.52f,
    var controlMultiplier: Float = 0.65f,
)

class AnimalEdge(
    val id: Int,
    val sourceNodeId: Int,
    val targetNodeId: Int,
    val type: EdgeType,
    val weight: Float = 1.0f,
    val delaySec: Float = 0.008f,
    val capacity: Float = 1.0f,
    val stiffness: Float = 1.0f,
    var enabled: Boolean = true,
)

data class Affordance(
    val targetTag: String,
    val action: AnimalBehaviorId,
    val worldX: Float,
    val worldZ: Float,
    val estimatedBenefit: Float,
    val estimatedEffort: Float,
    val estimatedRisk: Float,
    val confidence: Float,
)

data class BehaviorCandidate(
    val behavior: AnimalBehaviorId,
    val targetTag: String,
    val targetX: Float,
    val targetZ: Float,
    val utility: Float,
    val cost: Float,
    val risk: Float,
    val hysteresis: Float,
    val preference: Float,
    val totalScore: Float,
)

/**
 * Non-omniscient episodic spatial & outcome memory (Invariant 4 & Invariant 8).
 */
class AnimalEpisodicMemory {
    var knownWaterX: Float = -1f
    var knownWaterZ: Float = -1f
    var waterConfidence: Float = 0f

    var knownBathingX: Float = -1f
    var knownBathingZ: Float = -1f
    var bathingConfidence: Float = 0f

    var knownShadeX: Float = -1f
    var knownShadeZ: Float = -1f
    var shadeConfidence: Float = 0f

    var knownForageX: Float = -1f
    var knownForageZ: Float = -1f
    var forageConfidence: Float = 0f

    var knownWarmthX: Float = -1f
    var knownWarmthZ: Float = -1f
    var warmthConfidence: Float = 0f

    var lastStewardSeenX: Float = -1f
    var lastStewardSeenZ: Float = -1f
    var stewardAlertConfidence: Float = 0f

    var consecutiveTaskFailures: Int = 0
    var lastCompletedBehavior: AnimalBehaviorId = AnimalBehaviorId.REST

    fun decayConfidence(dt: Float) {
        val decay = (1.0f - 0.015f * dt).coerceIn(0.90f, 1.0f)
        waterConfidence *= decay
        bathingConfidence *= decay
        shadeConfidence *= decay
        forageConfidence *= decay
        warmthConfidence *= decay
        stewardAlertConfidence *= (1.0f - 0.09f * dt).coerceIn(0.80f, 1.0f)
    }
}

/**
 * 5-State Avian Flight Activity State Machine (Berg & Biewener 2010 takeoff/landing aerodynamics):
 * - PERCHED: Elevated perch on boulder cairn or tree bough (`F_GRF = m*g`, folded wings, alert head scan)
 * - STANDING: Grounded/wading bipedal stance (`F_GRF = m*g`, folded wings, alternating tarsus step IK / pond stalk)
 * - TAKEOFF: Tarsus jump countermovement (~25% impulse) + steep `-52 deg` downward-tilted wing stroke plane accelerating climb
 * - IN_FLIGHT: Aerodynamic cruise & cambered thermal glide (`F_GRF = 0`, undulating wingbeat lift vs `-m*g`)
 * - LANDING: Upright `+36 deg` body flare, wide braking tail rectrices, `+16 deg` upward reverse stroke plane & extended legs
 */
enum class AvianFlightActivityState(val code: String) {
    PERCHED("PERCHED"),
    STANDING("STANDING"),
    TAKEOFF("TAKEOFF"),
    IN_FLIGHT("IN_FLIGHT"),
    LANDING("LANDING"),
}

/**
 * Spatial-Context Gait Mode for the Cascade Red Fox (Vulpes vulpes cascadensis):
 * - CAREFUL_DIRECT_REGISTER_WALK (~1.08 m/s): Near timber/boulder clutter, pond shore, steep slopes, or cautious stalking
 * - EFFICIENT_DIAGONAL_TROT (~2.85 m/s, 10.3 km/h): Energy-optimal 2-beat diagonal travel across woodland trails
 * - OPEN_ROTARY_GALLOP_RUN (~6.40 m/s clearing burst, 13.3 m/s species sprint max): Open sunlit meadow or close evasion
 */
enum class FoxSpatialGaitMode(val code: String) {
    CAREFUL_DIRECT_REGISTER_WALK("CAREFUL_WALK"),
    EFFICIENT_DIAGONAL_TROT("DIAGONAL_TROT"),
    OPEN_ROTARY_GALLOP_RUN("ROTARY_RUN"),
}

/**
 * Persistent species & individual parameters Theta (with authentic field walk, trot/cruise, and sprint/flight speeds in SI m/s).
 */
data class AnimalSpeciesParameters(
    val speciesId: String,
    val commonName: String,
    val coatType: CoatMorphologyType,
    val adultShoulderHeightM: Float,
    val adultBodyMassKg: Float = 25.0f,
    val baseWalkSpeedMps: Float,
    val trotOrCruiseSpeedMps: Float = 2.8f,
    val maxSprintOrFlightSpeedMps: Float = 6.5f,
    val coatInsulationConductanceWPerM2K: Float,
    val adultSurfaceAreaM2: Float,
    val hasLoadBearingLimbs: Boolean,
    val hasAerodynamicWings: Boolean,
    val canSwim: Boolean,
    val primaryCoatArgb: Int,
    val accentCoatArgb: Int,
)

/**
 * Complete typed, attributed, temporal Animal Structural Multigraph:
 *   A(t) = (V, E, Theta, X(t), C, B)
 */
class AnimalStructuralGraph(
    val animalId: String,
    val displayName: String,
    val species: AnimalSpeciesParameters,
    val physiology: PhysiologyState,
    initialMaturity: Float = 1.0f,
    startX: Float = 6.0f,
    startZ: Float = 6.0f,
) {
    val bones = ArrayList<BoneNode>()
    val joints = ArrayList<JointNode>()
    val actuators = ArrayList<ActuatorNode>()
    val ligaments = ArrayList<PassiveLigamentNode>()
    val sensors = ArrayList<SensorNode>()
    val edges = ArrayList<AnimalEdge>()
    val impairments = ArrayList<StructuralImpairment>()
    val memory = AnimalEpisodicMemory()

    // Developmental maturity a in [0.35, 1.0] driving L_i(a) = L_max * g_i(a) and m_i(a) = rho_i * V_i(a)
    var maturityAge: Float = initialMaturity.coerceIn(0.38f, 1.0f)
        private set

    // Dynamic Newtonian physical root state X(t), F_net = sum(F), and a = F_net / m [SI: m, m/s, m/s^2, N]
    var rootX: Float = startX
    var rootY: Float = 0.6f
    var rootZ: Float = startZ
    var rootVx: Float = 0f
    var rootVy: Float = 0f
    var rootVz: Float = 0f
    var accelX: Float = 0f
    var accelY: Float = 0f
    var accelZ: Float = 0f
    var netForceX: Float = 0f
    var netForceY: Float = 0f
    var netForceZ: Float = 0f
    var gravityForceY: Float = 0f
    var totalGroundReactionForceN: Float = 0f
    var aerodynamicLiftForceN: Float = 0f
    var propulsiveForceX: Float = 0f
    var propulsiveForceZ: Float = 0f
    var inBallisticFreeFall: Boolean = false
    var hopStanceTimerSec: Float = 0f
    var bodyPitchRad: Float = 0f
    var wingStrokePlaneTiltRad: Float = 0f
    var tailFlareFraction: Float = 0.15f
    var headingRad: Float = 0f
    var headPitchRad: Float = 0f
    var headYawOffsetRad: Float = 0f
    var gaitPhaseRad: Float = 0f
    var airborneAltitudeM: Float = 0f
    var wadingWaterDepthM: Float = 0f
    var waterSplashIntensity: Float = 0f

    // Per-limb Vertical & Longitudinal Ground Reaction Forces [Newtons] (0=FL, 1=FR, 2=HL, 3=HR)
    val limbVerticalGrfN = FloatArray(4)
    val limbLongitudinalGrfN = FloatArray(4)

    // 5-State Avian Flight FSM & Perch target coordinates + Fox Spatial-Context Gait state
    var avianFlightState: AvianFlightActivityState = AvianFlightActivityState.STANDING
    var avianStateElapsedSec: Float = 0f
    /** Free-running animation clock (all species): drives breathing, idle head motion and tail wag every step. */
    var idleClockSec: Float = 0f
    /** Low-pass filtered avian pose targets so state changes blend instead of snapping. */
    var smBodyPitchRad: Float = 0f
    var smWingTiltRad: Float = 0f
    var smTailFlare: Float = 0f
    var avianPoseSmoothInit: Boolean = false
    var perchTargetX: Float = startX
    var perchTargetY: Float = 0f
    var perchTargetZ: Float = startZ
    var perchIsElevated: Boolean = false
    var foxSpatialGaitMode: FoxSpatialGaitMode = FoxSpatialGaitMode.EFFICIENT_DIAGONAL_TROT
    var foxGaitDwellSec: Float = 0f
    var nearestObstacleClearanceM: Float = 8.0f

    // World-anchored stance & cycloidal swing foot states (limbs 0..3) preventing hovering & foot-skating!
    val plantedFootX = FloatArray(4)
    val plantedFootZ = FloatArray(4)
    val liftOffFootX = FloatArray(4)
    val liftOffFootZ = FloatArray(4)
    val prevFootWorldX = FloatArray(4)
    val prevFootWorldZ = FloatArray(4)
    val prevFootValid = BooleanArray(4)
    val footIsPlanted = BooleanArray(4)
    val footInitialized = BooleanArray(4)

    // Active layered behavior & task execution state B
    var activeBehavior: AnimalBehaviorId = AnimalBehaviorId.ORIENT_INSPECT
    var activeTaskStage: String = "SCANNING"
    var activeTargetX: Float = startX
    var activeTargetZ: Float = startZ
    var taskElapsedSec: Float = 0f
    var taskProgressDistBaseline: Float = 0f
    val latestCandidates = ArrayList<BehaviorCandidate>()
    var socialAnchorAnimalId: String? = null

    // Integrity audit flags (Section 11: 9 Integrity Invariants)
    var allInvariantsSatisfied: Boolean = true
    var lastInvariantViolation: String = ""

    fun addBone(bone: BoneNode): BoneNode {
        bones.add(bone)
        if (bone.parentBoneId >= 0) {
            addEdge(bone.parentBoneId, bone.id, EdgeType.PARENT_CHILD)
            addEdge(bone.id, bone.parentBoneId, EdgeType.LOAD_TRANSFER)
            addEdge(bone.parentBoneId, bone.id, EdgeType.BLOOD_SUPPLY)
            addEdge(bone.parentBoneId, bone.id, EdgeType.HEAT_TRANSFER)
            addEdge(bone.parentBoneId, bone.id, EdgeType.DEVELOPMENTAL_RELATION)
        }
        return bone
    }

    fun addJoint(joint: JointNode): JointNode {
        joints.add(joint)
        addEdge(joint.proximalBoneId, joint.distalBoneId, EdgeType.JOINT_CONNECTION, stiffness = joint.stiffness)
        addEdge(joint.proximalBoneId, joint.distalBoneId, EdgeType.COLLISION_EXCLUSION)
        if (joint.isClosedLoopConstraint) {
            addEdge(joint.proximalBoneId, joint.distalBoneId, EdgeType.LIGAMENT_CONSTRAINT, stiffness = joint.stiffness * 1.5f)
        }
        return joint
    }

    fun addActuator(act: ActuatorNode): ActuatorNode {
        actuators.add(act)
        val actVirtualId = 1000 + act.id
        for (orig in act.origins) {
            addEdge(actVirtualId, orig.boneId, EdgeType.MUSCLE_ATTACHMENT)
            addEdge(actVirtualId, orig.boneId, EdgeType.LOAD_TRANSFER)
        }
        for (insIdx in act.insertions.indices) {
            val ins = act.insertions[insIdx]
            addEdge(actVirtualId, ins.boneId, if (insIdx == 0) EdgeType.MUSCLE_ATTACHMENT else EdgeType.TENDON_BRANCH)
            addEdge(actVirtualId, ins.boneId, EdgeType.LOAD_TRANSFER)
            addEdge(actVirtualId, ins.boneId, EdgeType.NEURAL_EXCITATION)
            addEdge(ins.boneId, actVirtualId, EdgeType.SENSORY_FEEDBACK)
        }
        return act
    }

    fun addLigament(lig: PassiveLigamentNode): PassiveLigamentNode {
        ligaments.add(lig)
        addEdge(lig.originBoneId, lig.insertionBoneId, EdgeType.LIGAMENT_CONSTRAINT, stiffness = (lig.stiffnessNmPerRad / 18f).coerceIn(0.4f, 4.0f))
        addEdge(lig.originBoneId, lig.insertionBoneId, EdgeType.LOAD_TRANSFER)
        return lig
    }

    fun addSensor(sensor: SensorNode): SensorNode {
        sensors.add(sensor)
        val sVirtualId = 2000 + sensor.id
        addEdge(sensor.attachedBoneId, sVirtualId, EdgeType.SENSORY_FEEDBACK)
        addEdge(sVirtualId, 0, EdgeType.BEHAVIORAL_DEPENDENCY)
        return sensor
    }

    fun addEdge(
        sourceId: Int,
        targetId: Int,
        type: EdgeType,
        weight: Float = 1.0f,
        stiffness: Float = 1.0f,
    ): AnimalEdge {
        val e = AnimalEdge(
            id = edges.size,
            sourceNodeId = sourceId,
            targetNodeId = targetId,
            type = type,
            weight = weight,
            stiffness = stiffness,
            enabled = true,
        )
        edges.add(e)
        return e
    }

    /**
     * Section 4: Queries one stored multigraph through overlapping functional layer edge filters.
     */
    fun view(allowedTypes: Set<EdgeType>): List<AnimalEdge> =
        edges.filter { it.enabled && it.type in allowedTypes }

    fun viewLayer(layer: AnimalGraphLayerView): List<AnimalEdge> = when (layer) {
        AnimalGraphLayerView.ANATOMICAL -> view(
            setOf(EdgeType.PARENT_CHILD, EdgeType.JOINT_CONNECTION, EdgeType.MUSCLE_ATTACHMENT, EdgeType.TENDON_BRANCH, EdgeType.SYMMETRY)
        )
        AnimalGraphLayerView.MECHANICAL -> view(
            setOf(EdgeType.JOINT_CONNECTION, EdgeType.MUSCLE_ATTACHMENT, EdgeType.TENDON_BRANCH, EdgeType.LIGAMENT_CONSTRAINT, EdgeType.LOAD_TRANSFER, EdgeType.COLLISION_EXCLUSION)
        )
        AnimalGraphLayerView.NEURAL -> view(
            setOf(EdgeType.NEURAL_EXCITATION, EdgeType.SENSORY_FEEDBACK, EdgeType.BEHAVIORAL_DEPENDENCY)
        )
        AnimalGraphLayerView.THERMAL -> view(
            setOf(EdgeType.BLOOD_SUPPLY, EdgeType.HEAT_TRANSFER)
        )
        AnimalGraphLayerView.DEVELOPMENTAL -> view(
            setOf(EdgeType.DEVELOPMENTAL_RELATION, EdgeType.SYMMETRY)
        )
        AnimalGraphLayerView.BEHAVIORAL -> view(
            setOf(EdgeType.BEHAVIORAL_DEPENDENCY, EdgeType.SENSORY_FEEDBACK, EdgeType.NEURAL_EXCITATION)
        )
    }

    /**
     * Section 9: Developmental allometric growth L_i(a) = L_max * g_i(a), m_i(a) = rho_i * V_i(a),
     * preserving anatomical multigraph topology while scaling bone lengths, mass, muscle F_max (~L^2), and energy capacity (~L^3).
     */
    fun applyDevelopmentalMaturity(newMaturity: Float) {
        maturityAge = newMaturity.coerceIn(0.38f, 1.0f)
        val gScale = (0.36f + 0.64f * maturityAge.pow(0.75f)).coerceIn(0.45f, 1.0f)
        var rawMassSum = 0f
        for (b in bones) {
            b.recomputeAllometricMassAndInertia(gScale)
            rawMassSum += b.massKg
        }
        val targetBodyMassKg = (species.adultBodyMassKg * gScale * gScale * gScale).coerceAtLeast(0.08f)
        if (rawMassSum > 1.0e-6f) {
            val massCalibration = targetBodyMassKg / rawMassSum
            for (b in bones) {
                b.massKg *= massCalibration
                b.inertiaDiag[0] *= massCalibration
                b.inertiaDiag[1] *= massCalibration
                b.inertiaDiag[2] *= massCalibration
            }
        }
        for (act in actuators) {
            act.optimalLengthM = act.adultOptimalLengthM * gScale
            act.currentLengthM = act.optimalLengthM
            act.maxForceN = act.adultMaxForceN * (gScale * gScale)
            act.tendonStiffnessNPerM = (act.maxForceN / max(0.006f, act.optimalLengthM * 0.045f)).coerceAtLeast(900f)
        }
        val prevRatio = physiology.energyRatio()
        val adultMaxE = if (species.hasAerodynamicWings) 58000.0 else if (species.hasLoadBearingLimbs) 220000.0 else 18000.0
        physiology.maxEnergyJoules = adultMaxE * (gScale * gScale * gScale).toDouble()
        physiology.energyJoules = physiology.maxEnergyJoules * prevRatio.toDouble()
    }

    fun totalBodyMassKg(): Float {
        var sum = 0f
        for (b in bones) sum += b.massKg
        return sum.coerceAtLeast(0.08f)
    }

    fun effectiveSurfaceAreaM2(): Float {
        val g = (0.36f + 0.64f * maturityAge.pow(0.75f)).coerceIn(0.45f, 1.0f)
        return (species.adultSurfaceAreaM2 * g * g).coerceAtLeast(0.02f)
    }

    fun effectiveShoulderHeightM(): Float {
        val g = (0.36f + 0.64f * maturityAge.pow(0.75f)).coerceIn(0.45f, 1.0f)
        return species.adultShoulderHeightM * g
    }

    fun applyLimbImpairment(limbBoneId: Int, label: String) {
        impairments.removeAll { it.affectedNodeId == limbBoneId }
        impairments.add(
            StructuralImpairment(
                affectedNodeId = limbBoneId,
                label = label,
                strengthMultiplier = 0.42f,
                mobilityMultiplier = 0.52f,
                painMultiplier = 0.55f,
                controlMultiplier = 0.62f,
            )
        )
        recomputeImpairmentSummary()
    }

    fun clearImpairments() {
        impairments.clear()
        recomputeImpairmentSummary()
    }

    fun recomputeImpairmentSummary() {
        if (impairments.isEmpty()) {
            physiology.injuryLoad = 0f
            physiology.pain = 0f
            return
        }
        var maxPain = 0f
        var injSum = 0f
        for (imp in impairments) {
            if (imp.painMultiplier > maxPain) maxPain = imp.painMultiplier
            injSum += (1.0f - imp.strengthMultiplier)
        }
        physiology.pain = maxPain.coerceIn(0f, 1f)
        physiology.injuryLoad = (injSum / impairments.size.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Section 7: Structural capability gate checking anatomy, physiology, and local Grove environment.
     */
    fun canPerform(behavior: AnimalBehaviorId, localWaterDepthM: Float): Boolean {
        if (behavior.requiresWings && !species.hasAerodynamicWings) return false
        if (behavior.requiresLimbs && !species.hasLoadBearingLimbs) return false
        if (behavior.requiresWaterDepthM > 0f && (!species.canSwim || localWaterDepthM < behavior.requiresWaterDepthM)) return false
        if (physiology.energyRatio() < behavior.minEnergyRatio) return false
        if (physiology.injuryLoad > behavior.maxInjuryTolerance) return false
        return true
    }

    fun formatCompactStatus(): String =
        String.format(
            Locale.US,
            "%s (%s, mat=%.2f, %.1fkg) [%s -> %s] T_body=%.1f°C E=%.0f%% Hyd=%.0f%% Inj=%.0f%%",
            displayName,
            species.commonName,
            maturityAge,
            totalBodyMassKg(),
            activeBehavior.label,
            activeTaskStage,
            physiology.bodyTemperatureC,
            physiology.energyRatio() * 100f,
            physiology.hydration * 100f,
            physiology.injuryLoad * 100f,
        )
}

/**
 * Factory builders constructing authentic, anatomically distinct AnimalStructuralGraphs
 * for Sanctuary Grove's native Pacific Northwest fauna.
 */
object SanctuaryAnimalFactory {

    fun buildColumbianBlackTailedDeer(
        animalId: String,
        displayName: String,
        maturity: Float,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "odocoileus_hemionus_columbianus",
            commonName = "Black-Tailed Deer",
            coatType = CoatMorphologyType.FUR_PELAGE,
            adultShoulderHeightM = 0.92f,
            adultBodyMassKg = 58.0f,
            baseWalkSpeedMps = 1.52f,
            trotOrCruiseSpeedMps = 3.15f,
            maxSprintOrFlightSpeedMps = 6.80f,
            coatInsulationConductanceWPerM2K = 2.6f,
            adultSurfaceAreaM2 = 1.48f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = false,
            canSwim = true,
            primaryCoatArgb = 0xFFB87A4B.toInt(),
            accentCoatArgb = 0xFFF2E2CE.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 38.5f, maxEnergyJoules = 220000.0)
        phys.hydration = if (maturity >= 0.9f) 0.44f else 0.66f // Adult Doe starts moderately thirsty so Pond approach emerges naturally
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, maturity, startX, startZ)
        g.socialAnchorAnimalId = socialAnchorId

        // Axial skeleton calibrated to Ellenberger/Baum/Dittrich cervine osteology (~1:1 shoulder-height-to-trunk wheelbase):
        // 0=PelvisRoot, 1=LumbarVertebra (rib-free), 2=ThoracicRibcage (true 3D costal arch), 3=CervicalNeck, 4=SkullJaw
        g.addBone(BoneNode(0, "pelvis_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.22f, 0.11f))
        g.addBone(BoneNode(1, "lumbar_spine", StructuralNodeType.VERTEBRA, 0, 1f, 0.04f, 0f, 0.24f, 0.10f))
        g.addBone(BoneNode(2, "thoracic_ribcage", StructuralNodeType.VERTEBRA, 1, 1f, 0.02f, 0f, 0.28f, 0.135f))
        g.addBone(BoneNode(3, "cervical_neck", StructuralNodeType.VERTEBRA, 2, 0.62f, 0.78f, 0f, 0.34f, 0.066f))
        g.addBone(BoneNode(4, "skull_mandible", StructuralNodeType.BONE, 3, 0.94f, -0.16f, 0f, 0.23f, 0.055f))

        g.addJoint(JointNode(0, "lumbar_joint", 0, 1, JointType.SPINAL_COUPLING, -0.25f, 0.25f))
        g.addJoint(JointNode(1, "thoracic_joint", 1, 2, JointType.SPINAL_COUPLING, -0.22f, 0.22f))
        g.addJoint(JointNode(2, "cervical_base_joint", 2, 3, JointType.BALL_AND_SOCKET, -1.25f, 0.55f, -0.85f, 0.85f))
        g.addJoint(JointNode(3, "atlanto_head_joint", 3, 4, JointType.SADDLE, -0.75f, 0.65f, -0.65f, 0.65f))
        // Closed kinematic thoracic-sternum rib loop constraint
        g.addJoint(JointNode(4, "sternal_rib_loop", 1, 2, JointType.ELASTIC, -0.08f, 0.08f, isClosedLoopConstraint = true))

        // 4 Articulated 3-Segment Unguligrade Limbs (FL=0, FR=1, HL=2, HR=3): stylopod -> zeugopod -> cannon+hoof tip
        val limbPrefixes = arrayOf("front_left", "front_right", "hind_left", "hind_right")
        val parentIds = intArrayOf(2, 2, 0, 0)
        for (L in 0 until 4) {
            val upperId = 5 + L * 3
            val midId = 6 + L * 3
            val hoofId = 7 + L * 3
            val latSign = if (L % 2 == 0) -0.16f else 0.16f

            val isHindLimb = (L >= 2)
            val uLenDeer = if (isHindLimb) 0.35f else 0.33f
            val mLenDeer = if (isHindLimb) 0.35f else 0.33f
            val fLenDeer = if (isHindLimb) 0.30f else 0.28f
            g.addBone(BoneNode(upperId, "${limbPrefixes[L]}_upper", StructuralNodeType.BONE, parentIds[L], 0.05f, -0.98f, latSign, uLenDeer, 0.058f, limbGroupIndex = L))
            g.addBone(BoneNode(midId, "${limbPrefixes[L]}_mid", StructuralNodeType.BONE, upperId, -0.06f, -0.98f, 0f, mLenDeer, 0.042f, limbGroupIndex = L))
            g.addBone(BoneNode(hoofId, "${limbPrefixes[L]}_cannon_hoof", StructuralNodeType.APPENDAGE_TIP, midId, 0.04f, -0.99f, 0f, fLenDeer, 0.028f, isGroundContactTip = true, limbGroupIndex = L))

            val jHip = g.joints.size
            g.addJoint(JointNode(jHip, "${limbPrefixes[L]}_prox_joint", parentIds[L], upperId, JointType.BALL_AND_SOCKET, -0.85f, 0.85f))
            val jKnee = g.joints.size
            g.addJoint(JointNode(jKnee, "${limbPrefixes[L]}_mid_hinge", upperId, midId, JointType.HINGE, -1.35f, 0.15f))
            val jFetlock = g.joints.size
            g.addJoint(JointNode(jFetlock, "${limbPrefixes[L]}_fetlock_hinge", midId, hoofId, JointType.HINGE, -0.65f, 0.75f))

            // Symmetry edge pairing left and right limbs
            if (L % 2 == 1) {
                g.addEdge(upperId - 3, upperId, EdgeType.SYMMETRY)
            }

            // Multi-articular branching muscle-tendon unit (e.g. gastrocnemius + superficial/deep digital flexor spanning knee & fetlock!)
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbPrefixes[L]}_extensor_chain",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(
                        MuscleAttachmentPoint(parentIds[L], 0.8f, 0.055f),
                        MuscleAttachmentPoint(upperId, 0.35f, 0.045f),
                    ),
                    insertions = listOf(
                        MuscleAttachmentPoint(midId, 0.75f, 0.040f),
                        MuscleAttachmentPoint(hoofId, 0.90f, 0.032f),
                    ),
                    crossedJointIds = intArrayOf(jHip, jKnee, jFetlock),
                    adultMaxForceN = 640f,
                    adultOptimalLengthM = 0.42f,
                    actionSign = 1.0f,
                )
            )
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbPrefixes[L]}_flexor_swing",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(parentIds[L], 0.5f, 0.048f)),
                    insertions = listOf(
                        MuscleAttachmentPoint(midId, 0.40f, 0.038f),
                        MuscleAttachmentPoint(hoofId, 0.45f, 0.026f),
                    ),
                    crossedJointIds = intArrayOf(jHip, jKnee, jFetlock),
                    adultMaxForceN = 420f,
                    adultOptimalLengthM = 0.34f,
                    actionSign = -1.0f,
                )
            )
            // Passive cruciate/collateral hinge ligament + ungulate elastic suspensory fetlock ligament (stores stance recoil!)
            g.addLigament(
                PassiveLigamentNode(
                    id = g.ligaments.size,
                    name = "${limbPrefixes[L]}_cruciate_collateral_ligament",
                    crossedJointId = jKnee,
                    originBoneId = upperId,
                    originAlongBone = 0.82f,
                    insertionBoneId = midId,
                    insertionAlongBone = 0.22f,
                    neutralAngleRad = -0.45f,
                    slackHalfBandRad = 0.30f,
                    stiffnessNmPerRad = 32.0f,
                )
            )
            g.addLigament(
                PassiveLigamentNode(
                    id = g.ligaments.size,
                    name = "${limbPrefixes[L]}_suspensory_fetlock_ligament",
                    crossedJointId = jFetlock,
                    originBoneId = midId,
                    originAlongBone = 0.72f,
                    insertionBoneId = hoofId,
                    insertionAlongBone = 0.68f,
                    neutralAngleRad = 0.05f,
                    slackHalfBandRad = 0.20f,
                    stiffnessNmPerRad = 38.0f,
                )
            )
        }

        // Dorsal Elastic Nuchal Ligament (passively counter-balances lowered deer head/neck during grazing & pond drinking!)
        // + Supraspinous Lumbar-Thoracic Ligament stabilizing dorsal spine arch
        g.addLigament(
            PassiveLigamentNode(
                id = g.ligaments.size,
                name = "cervical_nuchal_ligament",
                crossedJointId = 2,
                originBoneId = 2,
                originAlongBone = 0.78f,
                insertionBoneId = 4,
                insertionAlongBone = 0.25f,
                neutralAngleRad = -0.12f,
                slackHalfBandRad = 0.22f,
                stiffnessNmPerRad = 36.0f,
            )
        )
        g.addLigament(
            PassiveLigamentNode(
                id = g.ligaments.size,
                name = "supraspinous_dorsal_ligament",
                crossedJointId = 0,
                originBoneId = 0,
                originAlongBone = 0.65f,
                insertionBoneId = 2,
                insertionAlongBone = 0.35f,
                neutralAngleRad = 0.0f,
                slackHalfBandRad = 0.12f,
                stiffnessNmPerRad = 42.0f,
            )
        )
        // Antagonist ventral cervical sternocephalicus flexor opposing dorsal splenius extensor
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "cervical_sternocephalicus_flexor",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(2, 0.25f, 0.044f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.60f, 0.036f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 215f,
                adultOptimalLengthM = 0.33f,
                actionSign = -1.0f,
            )
        )

        // Cervical elevator/depressor muscles for browsing & drinking posture
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "cervical_splenius_branch",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.5f, 0.05f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.7f, 0.04f), MuscleAttachmentPoint(4, 0.3f, 0.03f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 310f,
                adultOptimalLengthM = 0.36f,
                actionSign = 1.0f,
            )
        )
        // Epaxial dorsal back extensor (`longissimus dorsi` + `iliocostalis`) & hypaxial abdominal flexor (`rectus abdominis` + `psoas`)
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "longissimus_dorsi_epaxial_extensor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.35f, 0.068f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.65f, 0.062f), MuscleAttachmentPoint(2, 0.70f, 0.064f)),
                crossedJointIds = intArrayOf(0, 1, 4),
                adultMaxForceN = 760f,
                adultOptimalLengthM = 0.54f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "rectus_abdominis_psoas_hypaxial_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.60f, 0.058f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.50f, 0.054f), MuscleAttachmentPoint(2, 0.45f, 0.056f)),
                crossedJointIds = intArrayOf(0, 1, 4),
                adultMaxForceN = 540f,
                adultOptimalLengthM = 0.50f,
                actionSign = -1.0f,
            )
        )
        // Cranial masticatory jaw adductor (`masseter + temporalis`) & antagonist jaw opener (`digastricus`)
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "masseter_temporalis_cranial_adductor",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(3, 0.85f, 0.032f)),
                insertions = listOf(MuscleAttachmentPoint(4, 0.62f, 0.028f)),
                crossedJointIds = intArrayOf(3),
                adultMaxForceN = 185f,
                adultOptimalLengthM = 0.14f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "digastricus_hyoid_cranial_depressor",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(3, 0.78f, 0.028f)),
                insertions = listOf(MuscleAttachmentPoint(4, 0.48f, 0.024f)),
                crossedJointIds = intArrayOf(3),
                adultMaxForceN = 115f,
                adultOptimalLengthM = 0.13f,
                actionSign = -1.0f,
            )
        )

        // Articulated 3D caudal flag tail at pelvic rump (bone 17)
        g.addBone(BoneNode(17, "caudal_flag_tail", StructuralNodeType.APPENDAGE_TIP, 0, -0.82f, -0.45f, 0f, 0.15f, 0.024f))
        g.addJoint(JointNode(g.joints.size, "caudal_flag_joint", 0, 17, JointType.BALL_AND_SOCKET, -0.55f, 0.75f))

        populateStandardSensorySuite(g, headBoneId = 4, rootBoneId = 0, visionRange = 22.0f, smellRange = 24.0f)
        g.applyDevelopmentalMaturity(maturity)
        return g
    }

    fun buildSanctuaryRaven(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "corvus_corax",
            commonName = "Sanctuary Raven",
            coatType = CoatMorphologyType.FEATHER_PLUMAGE,
            adultShoulderHeightM = 0.24f,
            adultBodyMassKg = 1.25f,
            baseWalkSpeedMps = 0.65f,
            trotOrCruiseSpeedMps = 5.20f,
            maxSprintOrFlightSpeedMps = 9.40f,
            coatInsulationConductanceWPerM2K = 1.85f,
            adultSurfaceAreaM2 = 0.24f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = true,
            canSwim = false,
            primaryCoatArgb = 0xFF263238.toInt(),
            accentCoatArgb = 0xFF5C6BC0.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 40.6f, maxEnergyJoules = 42000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.96f, startX, startZ)
        g.airborneAltitudeM = 6.80f
        g.avianFlightState = AvianFlightActivityState.IN_FLIGHT

        // 0=KeelSternumRoot, 1=SynsacrumPelvis, 2=CervicalBeak, 3..4=LeftWing (0.64m half-span), 5..6=RightWing, 7..8=PerchingLegs
        g.addBone(BoneNode(0, "keel_sternum_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.22f, 0.056f, densityKgPerM3 = 760f))
        g.addBone(BoneNode(1, "synsacrum_tail", StructuralNodeType.VERTEBRA, 0, -1f, -0.05f, 0f, 0.20f, 0.040f, densityKgPerM3 = 760f))
        g.addBone(BoneNode(2, "neck_beak", StructuralNodeType.BONE, 0, 0.92f, 0.32f, 0f, 0.17f, 0.032f, densityKgPerM3 = 760f))
        g.addBone(BoneNode(3, "left_wing_humerus", StructuralNodeType.BONE, 0, 0f, 0.12f, -1f, 0.29f, 0.024f, densityKgPerM3 = 680f, limbGroupIndex = 4))
        g.addBone(BoneNode(4, "left_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 3, -0.15f, 0.05f, -1f, 0.35f, 0.018f, densityKgPerM3 = 520f, limbGroupIndex = 4))
        g.addBone(BoneNode(5, "right_wing_humerus", StructuralNodeType.BONE, 0, 0f, 0.12f, 1f, 0.29f, 0.024f, densityKgPerM3 = 680f, limbGroupIndex = 5))
        g.addBone(BoneNode(6, "right_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 5, -0.15f, 0.05f, 1f, 0.35f, 0.018f, densityKgPerM3 = 520f, limbGroupIndex = 5))
        g.addBone(BoneNode(7, "left_tarsus_talon", StructuralNodeType.APPENDAGE_TIP, 1, 0f, -1f, -0.08f, 0.25f, 0.015f, isGroundContactTip = true, limbGroupIndex = 0))
        g.addBone(BoneNode(8, "right_tarsus_talon", StructuralNodeType.APPENDAGE_TIP, 1, 0f, -1f, 0.08f, 0.25f, 0.015f, isGroundContactTip = true, limbGroupIndex = 1))

        g.addJoint(JointNode(0, "furcula_coracoid_ring", 0, 1, JointType.ELASTIC, -0.10f, 0.10f, isClosedLoopConstraint = true))
        g.addJoint(JointNode(1, "cervical_pivot", 0, 2, JointType.PIVOT, -0.65f, 0.65f))
        g.addJoint(JointNode(2, "left_shoulder_wing", 0, 3, JointType.BALL_AND_SOCKET, -0.95f, 0.95f))
        g.addJoint(JointNode(3, "left_wrist_wing", 3, 4, JointType.HINGE, -0.85f, 0.45f))
        g.addJoint(JointNode(4, "right_shoulder_wing", 0, 5, JointType.BALL_AND_SOCKET, -0.95f, 0.95f))
        g.addJoint(JointNode(5, "right_wrist_wing", 5, 6, JointType.HINGE, -0.85f, 0.45f))
        g.addJoint(JointNode(6, "left_hip_perch", 1, 7, JointType.HINGE, -0.75f, 0.75f))
        g.addJoint(JointNode(7, "right_hip_perch", 1, 8, JointType.HINGE, -0.75f, 0.75f))
        g.addEdge(3, 5, EdgeType.SYMMETRY)
        g.addEdge(7, 8, EdgeType.SYMMETRY)

        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "pectoralis_wing_depressor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.5f, 0.035f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.45f, 0.028f), MuscleAttachmentPoint(4, 0.30f, 0.020f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 145f,
                adultOptimalLengthM = 0.22f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "right_pectoralis_depressor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.5f, 0.035f)),
                insertions = listOf(MuscleAttachmentPoint(5, 0.45f, 0.028f), MuscleAttachmentPoint(6, 0.30f, 0.020f)),
                crossedJointIds = intArrayOf(4, 5),
                adultMaxForceN = 145f,
                adultOptimalLengthM = 0.22f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "supracoracoideus_wing_elevator",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.45f, 0.028f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.30f, 0.022f), MuscleAttachmentPoint(4, 0.45f, 0.016f), MuscleAttachmentPoint(5, 0.30f, 0.022f), MuscleAttachmentPoint(6, 0.45f, 0.016f)),
                crossedJointIds = intArrayOf(2, 3, 4, 5),
                adultMaxForceN = 112f,
                adultOptimalLengthM = 0.20f,
                actionSign = -1.0f,
            )
        )
        // Avian cervical head elevator (`biventer cervicis`) & beak depressor (`longus colli`)
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "biventer_cervicis_head_elevator",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.72f, 0.022f)),
                insertions = listOf(MuscleAttachmentPoint(2, 0.65f, 0.018f)),
                crossedJointIds = intArrayOf(1),
                adultMaxForceN = 36f,
                adultOptimalLengthM = 0.12f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "longus_colli_beak_depressor",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.62f, 0.020f)),
                insertions = listOf(MuscleAttachmentPoint(2, 0.55f, 0.016f)),
                crossedJointIds = intArrayOf(1),
                adultMaxForceN = 32f,
                adultOptimalLengthM = 0.11f,
                actionSign = -1.0f,
            )
        )
        // Pygostyle tail rectrices levator & depressor + furcula-sternum stabilizer
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "levator_caudae_rectrices_fan",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.25f, 0.024f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.75f, 0.020f)),
                crossedJointIds = intArrayOf(0),
                adultMaxForceN = 42f,
                adultOptimalLengthM = 0.15f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "depressor_caudae_rectrices_brake",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.20f, 0.022f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.70f, 0.018f)),
                crossedJointIds = intArrayOf(0),
                adultMaxForceN = 38f,
                adultOptimalLengthM = 0.15f,
                actionSign = -1.0f,
            )
        )
        // Automatic digital tendon-locking perching leg flexors (`flexor perforans + gastrocnemius`) & extensors (`tibialis cranialis`)
        for (legIdx in 0..1) {
            val legBone = 7 + legIdx
            val legJoint = 6 + legIdx
            val sideName = if (legIdx == 0) "left" else "right"
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${sideName}_gastrocnemius_talon_perch_flexor",
                    type = ActuatorType.SKELETAL_MUSCLE,
                    origins = listOf(MuscleAttachmentPoint(1, 0.55f, 0.018f)),
                    insertions = listOf(MuscleAttachmentPoint(legBone, 0.78f, 0.013f)),
                    crossedJointIds = intArrayOf(legJoint),
                    adultMaxForceN = 48f,
                    adultOptimalLengthM = 0.17f,
                    actionSign = 1.0f,
                )
            )
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${sideName}_tibialis_cranialis_talon_extensor",
                    type = ActuatorType.SKELETAL_MUSCLE,
                    origins = listOf(MuscleAttachmentPoint(1, 0.48f, 0.016f)),
                    insertions = listOf(MuscleAttachmentPoint(legBone, 0.62f, 0.012f)),
                    crossedJointIds = intArrayOf(legJoint),
                    adultMaxForceN = 34f,
                    adultOptimalLengthM = 0.16f,
                    actionSign = -1.0f,
                )
            )
        }
        populateStandardSensorySuite(g, headBoneId = 2, rootBoneId = 0, visionRange = 28.0f, smellRange = 6.0f)
        g.applyDevelopmentalMaturity(0.96f)
        return g
    }

    fun buildRiparianSerpent(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "thamnophis_sirtalis",
            commonName = "Riparian Garter Serpent",
            coatType = CoatMorphologyType.ECTOTHERM_SCALES,
            adultShoulderHeightM = 0.018f,
            adultBodyMassKg = 0.22f,
            baseWalkSpeedMps = 0.74f,
            trotOrCruiseSpeedMps = 0.74f,
            maxSprintOrFlightSpeedMps = 1.15f,
            coatInsulationConductanceWPerM2K = 7.4f,
            adultSurfaceAreaM2 = 0.16f,
            hasLoadBearingLimbs = false,
            hasAerodynamicWings = false,
            canSwim = true,
            primaryCoatArgb = 0xFF3E6B48.toInt(),
            accentCoatArgb = 0xFFE6C25A.toInt(),
        )
        // Ectotherm starts slightly cool (17.2 C vs optimal 23.0 C) so basking behavior emerges physically!
        val phys = PhysiologyState(isEndotherm = false, targetCoreTempC = 23.0f, maxEnergyJoules = 18000.0)
        phys.bodyTemperatureD = 17.2
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.92f, startX, startZ)

        // 7-segment articulated vertebral spinal chain (0.82 m true garter serpent length, flush on terrain!)
        g.addBone(BoneNode(0, "cranial_head_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.10f, 0.018f, isGroundContactTip = true))
        for (seg in 1..6) {
            val taper = 1.0f - 0.10f * seg
            g.addBone(BoneNode(seg, "vertebra_seg_$seg", StructuralNodeType.VERTEBRA, seg - 1, -1f, 0f, 0f, 0.12f, 0.018f * taper, isGroundContactTip = true))
            g.addJoint(JointNode(seg - 1, "spinal_joint_$seg", seg - 1, seg, JointType.SPINAL_COUPLING, -0.25f, 0.25f, -0.78f, 0.78f))
        }
        // Bilateral Left (+1) & Right (-1) epaxial/costocutaneous lateral-undulation muscle chains spanning all 6 spinal joints!
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "anterior_epaxial_undulator_dextral",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.5f, 0.02f)),
                insertions = listOf(MuscleAttachmentPoint(2, 0.5f, 0.02f), MuscleAttachmentPoint(3, 0.5f, 0.018f)),
                crossedJointIds = intArrayOf(0, 1, 2),
                adultMaxForceN = 68f,
                adultOptimalLengthM = 0.36f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "anterior_epaxial_undulator_sinistral",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.5f, 0.02f)),
                insertions = listOf(MuscleAttachmentPoint(2, 0.5f, 0.02f), MuscleAttachmentPoint(3, 0.5f, 0.018f)),
                crossedJointIds = intArrayOf(0, 1, 2),
                adultMaxForceN = 68f,
                adultOptimalLengthM = 0.36f,
                actionSign = -1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "posterior_epaxial_undulator_dextral",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.5f, 0.02f)),
                insertions = listOf(MuscleAttachmentPoint(5, 0.5f, 0.018f), MuscleAttachmentPoint(6, 0.5f, 0.015f)),
                crossedJointIds = intArrayOf(3, 4, 5),
                adultMaxForceN = 58f,
                adultOptimalLengthM = 0.36f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "posterior_epaxial_undulator_sinistral",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.5f, 0.02f)),
                insertions = listOf(MuscleAttachmentPoint(5, 0.5f, 0.018f), MuscleAttachmentPoint(6, 0.5f, 0.015f)),
                crossedJointIds = intArrayOf(3, 4, 5),
                adultMaxForceN = 58f,
                adultOptimalLengthM = 0.36f,
                actionSign = -1.0f,
            )
        )

        populateStandardSensorySuite(g, headBoneId = 0, rootBoneId = 0, visionRange = 12.0f, smellRange = 18.0f)
        g.applyDevelopmentalMaturity(0.92f)
        return g
    }


    /**
     * Digitigrade Cascade Red Fox (Vulpes vulpes cascadensis) with deep scapular/thigh musculature,
     * 4 three-segment digitigrade limbs, and a 3-bone articulated plumed bushy tail.
     */
    fun buildCascadeRedFox(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "vulpes_vulpes_cascadensis",
            commonName = "Cascade Red Fox",
            coatType = CoatMorphologyType.FUR_PELAGE,
            adultShoulderHeightM = 0.40f,
            adultBodyMassKg = 5.20f,
            baseWalkSpeedMps = 1.08f,
            trotOrCruiseSpeedMps = 2.85f,
            maxSprintOrFlightSpeedMps = 6.40f,
            coatInsulationConductanceWPerM2K = 2.2f,
            adultSurfaceAreaM2 = 0.52f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = false,
            canSwim = true,
            primaryCoatArgb = 0xFFD2642A.toInt(),
            accentCoatArgb = 0xFFF7EFE2.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 38.7f, maxEnergyJoules = 95000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.95f, startX, startZ)

        // Axial skeleton calibrated to Ellenberger/Baum/Dittrich canid/vulpine osteology (square 1:1 trunk-to-withers):
        // 0=PelvisRoot, 1=LumbarArch (rib-free), 2=ThoracicChest (ribcage), 3=CervicalNeck, 4=FoxSkullMuzzle
        g.addBone(BoneNode(0, "pelvis_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.12f, 0.056f))
        g.addBone(BoneNode(1, "lumbar_spine", StructuralNodeType.VERTEBRA, 0, 1f, 0.04f, 0f, 0.15f, 0.050f))
        g.addBone(BoneNode(2, "thoracic_ribcage", StructuralNodeType.VERTEBRA, 1, 1f, -0.02f, 0f, 0.17f, 0.066f))
        g.addBone(BoneNode(3, "cervical_neck", StructuralNodeType.VERTEBRA, 2, 0.76f, 0.65f, 0f, 0.13f, 0.044f))
        g.addBone(BoneNode(4, "fox_skull_muzzle", StructuralNodeType.BONE, 3, 0.95f, -0.14f, 0f, 0.14f, 0.036f))

        g.addJoint(JointNode(0, "lumbar_joint", 0, 1, JointType.SPINAL_COUPLING, -0.32f, 0.32f))
        g.addJoint(JointNode(1, "thoracic_joint", 1, 2, JointType.SPINAL_COUPLING, -0.28f, 0.28f))
        g.addJoint(JointNode(2, "cervical_joint", 2, 3, JointType.BALL_AND_SOCKET, -0.95f, 0.60f))
        g.addJoint(JointNode(3, "atlanto_muzzle_joint", 3, 4, JointType.SADDLE, -0.65f, 0.55f))
        g.addJoint(JointNode(4, "thoracic_sling_loop", 1, 2, JointType.ELASTIC, -0.08f, 0.08f, isClosedLoopConstraint = true))

        // 4 Digitigrade 3-segment limbs (ids 5..16)
        val limbNames = arrayOf("front_left", "front_right", "hind_left", "hind_right")
        val pIds = intArrayOf(2, 2, 0, 0)
        for (L in 0 until 4) {
            val uId = 5 + L * 3
            val mId = 6 + L * 3
            val pawId = 7 + L * 3
            val lat = if (L % 2 == 0) -0.12f else 0.12f
            val isHindFox = (L >= 2)
            g.addBone(BoneNode(uId, "${limbNames[L]}_upper", StructuralNodeType.BONE, pIds[L], 0.06f, -0.98f, lat, if (isHindFox) 0.16f else 0.15f, 0.034f, limbGroupIndex = L))
            g.addBone(BoneNode(mId, "${limbNames[L]}_mid", StructuralNodeType.BONE, uId, -0.08f, -0.98f, 0f, if (isHindFox) 0.16f else 0.15f, 0.024f, limbGroupIndex = L))
            g.addBone(BoneNode(pawId, "${limbNames[L]}_paw", StructuralNodeType.APPENDAGE_TIP, mId, 0.10f, -0.98f, 0f, if (isHindFox) 0.12f else 0.11f, 0.018f, isGroundContactTip = true, limbGroupIndex = L))

            val j0 = g.joints.size
            g.addJoint(JointNode(j0, "${limbNames[L]}_hip_shoulder", pIds[L], uId, JointType.BALL_AND_SOCKET, -0.92f, 0.92f))
            val j1 = g.joints.size
            g.addJoint(JointNode(j1, "${limbNames[L]}_mid_hinge", uId, mId, JointType.HINGE, -1.40f, 0.18f))
            val j2 = g.joints.size
            g.addJoint(JointNode(j2, "${limbNames[L]}_wrist_ankle", mId, pawId, JointType.HINGE, -0.70f, 0.75f))
            if (L % 2 == 1) g.addEdge(uId - 3, uId, EdgeType.SYMMETRY)

            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_gluteobiceps_gastroc",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.7f, 0.036f)),
                    insertions = listOf(MuscleAttachmentPoint(mId, 0.7f, 0.028f), MuscleAttachmentPoint(pawId, 0.85f, 0.020f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 280f,
                    adultOptimalLengthM = 0.22f,
                    actionSign = 1.0f,
                )
            )
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_iliopsoas_tibialis_flexor",
                    type = ActuatorType.SKELETAL_MUSCLE,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.45f, 0.030f)),
                    insertions = listOf(MuscleAttachmentPoint(mId, 0.38f, 0.024f), MuscleAttachmentPoint(pawId, 0.45f, 0.016f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 185f,
                    adultOptimalLengthM = 0.19f,
                    actionSign = -1.0f,
                )
            )
            g.addLigament(
                PassiveLigamentNode(
                    id = g.ligaments.size,
                    name = "${limbNames[L]}_achilles_collateral_ligament",
                    crossedJointId = j1,
                    originBoneId = uId,
                    originAlongBone = 0.78f,
                    insertionBoneId = pawId,
                    insertionAlongBone = 0.35f,
                    neutralAngleRad = -0.42f,
                    slackHalfBandRad = 0.28f,
                    stiffnessNmPerRad = 18.5f,
                )
            )
        }

        // 3-Bone Articulated Sleek Tapered Vulpine Tail (ids 17, 18, 19 — slimmed realistic proportion!)
        g.addBone(BoneNode(17, "caudal_tail_1", StructuralNodeType.VERTEBRA, 0, -0.92f, -0.18f, 0f, 0.15f, 0.020f))
        g.addBone(BoneNode(18, "caudal_tail_2", StructuralNodeType.VERTEBRA, 17, -0.90f, -0.24f, 0f, 0.15f, 0.023f))
        g.addBone(BoneNode(19, "caudal_tail_3", StructuralNodeType.APPENDAGE_TIP, 18, -0.88f, -0.12f, 0f, 0.14f, 0.015f))
        val jt1 = g.joints.size
        g.addJoint(JointNode(jt1, "caudal_joint_1", 0, 17, JointType.BALL_AND_SOCKET, -0.55f, 0.55f))
        val jt2 = g.joints.size
        g.addJoint(JointNode(jt2, "caudal_joint_2", 17, 18, JointType.SPINAL_COUPLING, -0.55f, 0.55f))
        val jt3 = g.joints.size
        g.addJoint(JointNode(jt3, "caudal_joint_3", 18, 19, JointType.SPINAL_COUPLING, -0.55f, 0.55f))

        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "sacrocaudalis_tail_brush_levator",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.2f, 0.028f)),
                insertions = listOf(MuscleAttachmentPoint(18, 0.5f, 0.022f), MuscleAttachmentPoint(19, 0.5f, 0.018f)),
                crossedJointIds = intArrayOf(jt1, jt2, jt3),
                adultMaxForceN = 95f,
                adultOptimalLengthM = 0.24f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "coccygeus_sacrocaudalis_ventralis_depressor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.25f, 0.026f)),
                insertions = listOf(MuscleAttachmentPoint(17, 0.6f, 0.022f), MuscleAttachmentPoint(19, 0.45f, 0.016f)),
                crossedJointIds = intArrayOf(jt1, jt2, jt3),
                adultMaxForceN = 84f,
                adultOptimalLengthM = 0.23f,
                actionSign = -1.0f,
            )
        )
        // Fox sagittal rotary-gallop spinal extensor (`longissimus dorsi`) & ventral abdominal coil flexor (`rectus abdominis + psoas`)
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "fox_longissimus_dorsi_spinal_extensor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.40f, 0.038f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.65f, 0.035f), MuscleAttachmentPoint(2, 0.68f, 0.038f)),
                crossedJointIds = intArrayOf(0, 1, 4),
                adultMaxForceN = 265f,
                adultOptimalLengthM = 0.28f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "fox_rectus_abdominis_psoas_spinal_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.55f, 0.034f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.50f, 0.032f), MuscleAttachmentPoint(2, 0.45f, 0.034f)),
                crossedJointIds = intArrayOf(0, 1, 4),
                adultMaxForceN = 225f,
                adultOptimalLengthM = 0.26f,
                actionSign = -1.0f,
            )
        )
        // Fox cervical & cranial pounce/bite musculature (`splenius`, `sternocephalicus`, `temporalis/masseter`)
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "fox_splenius_cervicis_head_extensor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.65f, 0.030f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.68f, 0.025f), MuscleAttachmentPoint(4, 0.35f, 0.020f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 148f,
                adultOptimalLengthM = 0.19f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "fox_sternocephalicus_digastricus_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.35f, 0.028f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.58f, 0.022f), MuscleAttachmentPoint(4, 0.42f, 0.018f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 118f,
                adultOptimalLengthM = 0.18f,
                actionSign = -1.0f,
            )
        )

        populateStandardSensorySuite(g, headBoneId = 4, rootBoneId = 0, visionRange = 22.0f, smellRange = 25.0f)
        g.applyDevelopmentalMaturity(0.95f)
        return g
    }

    /**
     * Pacific Northwest Great Blue Heron (Ardea herodias) with S-curved cervical vertebrae, spear bill,
     * long pond-wading tibiotarsus/tarsometatarsus legs, and broad slotted-remige bowed wings.
     */
    fun buildGreatBlueHeron(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "ardea_herodias",
            commonName = "Great Blue Heron",
            coatType = CoatMorphologyType.FEATHER_PLUMAGE,
            adultShoulderHeightM = 0.66f,
            adultBodyMassKg = 2.40f,
            baseWalkSpeedMps = 0.58f,
            trotOrCruiseSpeedMps = 4.60f,
            maxSprintOrFlightSpeedMps = 8.60f,
            coatInsulationConductanceWPerM2K = 2.05f,
            adultSurfaceAreaM2 = 0.54f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = true, // Full 5-state avian cycle: STANDING pond stalk <-> TAKEOFF -> IN_FLIGHT -> LANDING -> PERCHED!
            canSwim = true,
            primaryCoatArgb = 0xFF546E7A.toInt(),
            accentCoatArgb = 0xFF90A4AE.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 40.2f, maxEnergyJoules = 72000.0)
        phys.hydration = 0.52f
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.98f, startX, startZ)
        g.avianFlightState = AvianFlightActivityState.STANDING

        // 0=KeelSternum, 1=PelvisTail, 2=CervicalLowerS, 3=CervicalUpperHeadBill, 4..5=LeftWing, 6..7=RightWing, 8..9=LeftLeg, 10..11=RightLeg
        g.addBone(BoneNode(0, "keel_sternum_root", StructuralNodeType.SKELETON_ROOT, -1, 0.92f, 0.28f, 0f, 0.28f, 0.068f, densityKgPerM3 = 780f))
        g.addBone(BoneNode(1, "pelvis_tail", StructuralNodeType.VERTEBRA, 0, -0.94f, -0.25f, 0f, 0.22f, 0.052f, densityKgPerM3 = 780f))
        g.addBone(BoneNode(2, "cervical_s_lower", StructuralNodeType.VERTEBRA, 0, 0.35f, 0.93f, 0f, 0.26f, 0.028f, densityKgPerM3 = 760f))
        g.addBone(BoneNode(3, "cervical_head_bill", StructuralNodeType.BONE, 2, 0.92f, 0.28f, 0f, 0.22f, 0.026f, densityKgPerM3 = 760f))

        // Broad 1.8m-wingspan cambered heron wings (0.42m humerus + 0.48m primaries per wing; folds neatly against flanks when STANDING/PERCHED!)
        g.addBone(BoneNode(4, "left_wing_humerus", StructuralNodeType.BONE, 0, -0.18f, 0.08f, -0.96f, 0.42f, 0.030f, limbGroupIndex = 4))
        g.addBone(BoneNode(5, "left_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 4, -0.22f, 0.04f, -0.96f, 0.48f, 0.022f, limbGroupIndex = 4))
        g.addBone(BoneNode(6, "right_wing_humerus", StructuralNodeType.BONE, 0, -0.18f, 0.08f, 0.96f, 0.42f, 0.030f, limbGroupIndex = 5))
        g.addBone(BoneNode(7, "right_wing_primaries", StructuralNodeType.APPENDAGE_TIP, 6, -0.22f, 0.04f, 0.96f, 0.48f, 0.022f, limbGroupIndex = 5))

        // Long stilt-like wading legs (0.38m tibiotarsus + 0.38m tarsometatarsus+toes = 0.76m > 0.66m hip!)
        g.addBone(BoneNode(8, "left_tibiotarsus", StructuralNodeType.BONE, 1, 0.06f, -0.99f, -0.10f, 0.38f, 0.022f, limbGroupIndex = 0))
        g.addBone(BoneNode(9, "left_tarsus_toes", StructuralNodeType.APPENDAGE_TIP, 8, -0.04f, -0.99f, 0f, 0.38f, 0.015f, isGroundContactTip = true, limbGroupIndex = 0))
        g.addBone(BoneNode(10, "right_tibiotarsus", StructuralNodeType.BONE, 1, 0.06f, -0.99f, 0.10f, 0.38f, 0.022f, limbGroupIndex = 1))
        g.addBone(BoneNode(11, "right_tarsus_toes", StructuralNodeType.APPENDAGE_TIP, 10, -0.04f, -0.99f, 0f, 0.38f, 0.015f, isGroundContactTip = true, limbGroupIndex = 1))

        g.addJoint(JointNode(0, "furcula_coracoid_ring", 0, 1, JointType.ELASTIC, -0.08f, 0.08f, isClosedLoopConstraint = true))
        g.addJoint(JointNode(1, "cervical_base_joint", 0, 2, JointType.BALL_AND_SOCKET, -0.95f, 0.75f))
        g.addJoint(JointNode(2, "cervical_head_strike_joint", 2, 3, JointType.HINGE, -1.10f, 0.65f))
        g.addJoint(JointNode(3, "left_wing_shoulder", 0, 4, JointType.BALL_AND_SOCKET, -0.65f, 0.65f))
        g.addJoint(JointNode(4, "left_wing_wrist", 4, 5, JointType.HINGE, -0.65f, 0.45f))
        g.addJoint(JointNode(5, "right_wing_shoulder", 0, 6, JointType.BALL_AND_SOCKET, -0.65f, 0.65f))
        g.addJoint(JointNode(6, "right_wing_wrist", 6, 7, JointType.HINGE, -0.65f, 0.45f))
        g.addJoint(JointNode(7, "left_hip_wade", 1, 8, JointType.HINGE, -0.80f, 0.80f))
        g.addJoint(JointNode(8, "left_intertarsal_mid_hinge", 8, 9, JointType.HINGE, -1.20f, 0.20f))
        g.addJoint(JointNode(9, "right_hip_wade", 1, 10, JointType.HINGE, -0.80f, 0.80f))
        g.addJoint(JointNode(10, "right_intertarsal_mid_hinge", 10, 11, JointType.HINGE, -1.20f, 0.20f))
        g.addEdge(4, 6, EdgeType.SYMMETRY)
        g.addEdge(8, 10, EdgeType.SYMMETRY)

        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "pectoralis_scapular_wing",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.5f, 0.035f)),
                insertions = listOf(MuscleAttachmentPoint(4, 0.5f, 0.025f), MuscleAttachmentPoint(5, 0.42f, 0.018f), MuscleAttachmentPoint(6, 0.5f, 0.025f), MuscleAttachmentPoint(7, 0.42f, 0.018f)),
                crossedJointIds = intArrayOf(3, 4, 5, 6),
                adultMaxForceN = 185f,
                adultOptimalLengthM = 0.28f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "supracoracoideus_extensor_carpi_wing_elevator",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.45f, 0.030f)),
                insertions = listOf(MuscleAttachmentPoint(4, 0.38f, 0.022f), MuscleAttachmentPoint(5, 0.36f, 0.016f), MuscleAttachmentPoint(6, 0.38f, 0.022f), MuscleAttachmentPoint(7, 0.36f, 0.016f)),
                crossedJointIds = intArrayOf(3, 4, 5, 6),
                adultMaxForceN = 142f,
                adultOptimalLengthM = 0.26f,
                actionSign = -1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "left_gastrocnemius_wader",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(1, 0.6f, 0.032f)),
                insertions = listOf(MuscleAttachmentPoint(8, 0.7f, 0.024f), MuscleAttachmentPoint(9, 0.5f, 0.018f)),
                crossedJointIds = intArrayOf(7, 8),
                adultMaxForceN = 210f,
                adultOptimalLengthM = 0.32f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "left_iliotibialis_tibialis_wader_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(1, 0.45f, 0.028f)),
                insertions = listOf(MuscleAttachmentPoint(8, 0.52f, 0.020f), MuscleAttachmentPoint(9, 0.42f, 0.015f)),
                crossedJointIds = intArrayOf(7, 8),
                adultMaxForceN = 152f,
                adultOptimalLengthM = 0.30f,
                actionSign = -1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "right_gastrocnemius_wader",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(1, 0.6f, 0.032f)),
                insertions = listOf(MuscleAttachmentPoint(10, 0.7f, 0.024f), MuscleAttachmentPoint(11, 0.5f, 0.018f)),
                crossedJointIds = intArrayOf(9, 10),
                adultMaxForceN = 210f,
                adultOptimalLengthM = 0.32f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "right_iliotibialis_tibialis_wader_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(1, 0.45f, 0.028f)),
                insertions = listOf(MuscleAttachmentPoint(10, 0.52f, 0.020f), MuscleAttachmentPoint(11, 0.42f, 0.015f)),
                crossedJointIds = intArrayOf(9, 10),
                adultMaxForceN = 152f,
                adultOptimalLengthM = 0.30f,
                actionSign = -1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "longus_colli_neck_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.8f, 0.026f)),
                insertions = listOf(MuscleAttachmentPoint(2, 0.6f, 0.020f), MuscleAttachmentPoint(3, 0.4f, 0.018f)),
                crossedJointIds = intArrayOf(1, 2),
                adultMaxForceN = 135f,
                adultOptimalLengthM = 0.28f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "biventer_complexus_spear_strike_extensor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.74f, 0.024f)),
                insertions = listOf(MuscleAttachmentPoint(2, 0.72f, 0.018f), MuscleAttachmentPoint(3, 0.52f, 0.016f)),
                crossedJointIds = intArrayOf(1, 2),
                adultMaxForceN = 155f,
                adultOptimalLengthM = 0.29f,
                actionSign = -1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "heron_levator_caudae_synsacrum",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.25f, 0.026f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.75f, 0.022f)),
                crossedJointIds = intArrayOf(0),
                adultMaxForceN = 64f,
                adultOptimalLengthM = 0.18f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "heron_depressor_caudae_synsacrum",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.22f, 0.024f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.68f, 0.020f)),
                crossedJointIds = intArrayOf(0),
                adultMaxForceN = 58f,
                adultOptimalLengthM = 0.18f,
                actionSign = -1.0f,
            )
        )

        populateStandardSensorySuite(g, headBoneId = 3, rootBoneId = 0, visionRange = 24.0f, smellRange = 9.0f)
        g.applyDevelopmentalMaturity(0.98f)
        return g
    }

    /**
     * Pacific Northwest Meadow Cottontail Bunny (Sylvilagus floridanus / lagomorph) with arched elastic lumbar spine,
     * short nimble forelimbs, long powerful 3-segment saltatorial hind legs, Achilles/calcaneal recoil ligaments,
     * tall upright pinnae ears, and fluffy cotton-puff tail!
     */
    fun buildMeadowCottontailBunny(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "sylvilagus_floridanus",
            commonName = "Meadow Cottontail Bunny",
            coatType = CoatMorphologyType.FUR_PELAGE,
            adultShoulderHeightM = 0.18f,
            adultBodyMassKg = 1.35f,
            baseWalkSpeedMps = 1.95f,
            trotOrCruiseSpeedMps = 3.35f,
            maxSprintOrFlightSpeedMps = 6.20f,
            coatInsulationConductanceWPerM2K = 2.15f,
            adultSurfaceAreaM2 = 0.19f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = false,
            canSwim = true,
            primaryCoatArgb = 0xFF9E846C.toInt(),
            accentCoatArgb = 0xFFF7F2EA.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 39.1f, maxEnergyJoules = 38000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.94f, startX, startZ)

        // Axial skeleton calibrated to compact lagomorph osteology: 0=PelvisRoot, 1=ElasticLumbarArch, 2=ThoracicChest, 3=CervicalNeck, 4=BunnySkullNose
        g.addBone(BoneNode(0, "pelvis_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.075f, 0.042f))
        g.addBone(BoneNode(1, "lumbar_spine", StructuralNodeType.VERTEBRA, 0, 0.96f, 0.18f, 0f, 0.095f, 0.044f))
        g.addBone(BoneNode(2, "thoracic_ribcage", StructuralNodeType.VERTEBRA, 1, 0.96f, -0.14f, 0f, 0.090f, 0.046f))
        g.addBone(BoneNode(3, "cervical_neck", StructuralNodeType.VERTEBRA, 2, 0.72f, 0.68f, 0f, 0.065f, 0.032f))
        g.addBone(BoneNode(4, "bunny_skull_muzzle", StructuralNodeType.BONE, 3, 0.94f, -0.18f, 0f, 0.080f, 0.028f))

        g.addJoint(JointNode(0, "lumbar_hop_joint", 0, 1, JointType.SPINAL_COUPLING, -0.55f, 0.55f))
        g.addJoint(JointNode(1, "thoracic_joint", 1, 2, JointType.SPINAL_COUPLING, -0.35f, 0.35f))
        g.addJoint(JointNode(2, "cervical_joint", 2, 3, JointType.BALL_AND_SOCKET, -0.85f, 0.65f))
        g.addJoint(JointNode(3, "atlanto_nose_joint", 3, 4, JointType.SADDLE, -0.55f, 0.55f))
        g.addJoint(JointNode(4, "rib_sternal_ring", 1, 2, JointType.ELASTIC, -0.08f, 0.08f, isClosedLoopConstraint = true))

        // Compact forelimbs (L=0,1) vs Long powerful saltatorial jumping hindlimbs (L=2,3)!
        val limbNames = arrayOf("front_left", "front_right", "hind_left", "hind_right")
        val pIds = intArrayOf(2, 2, 0, 0)
        for (L in 0 until 4) {
            val isHind = (L >= 2)
            val uId = 5 + L * 3
            val mId = 6 + L * 3
            val pawId = 7 + L * 3
            val lat = if (L % 2 == 0) -0.08f else 0.08f
            val uLen = if (isHind) 0.12f else 0.08f
            val mLen = if (isHind) 0.14f else 0.08f
            val footLen = if (isHind) 0.12f else 0.06f

            g.addBone(BoneNode(uId, "${limbNames[L]}_upper", StructuralNodeType.BONE, pIds[L], if (isHind) 0.25f else 0.08f, -0.96f, lat, uLen, if (isHind) 0.032f else 0.020f, limbGroupIndex = L))
            g.addBone(BoneNode(mId, "${limbNames[L]}_mid", StructuralNodeType.BONE, uId, if (isHind) -0.32f else -0.06f, -0.94f, 0f, mLen, if (isHind) 0.022f else 0.015f, limbGroupIndex = L))
            g.addBone(BoneNode(pawId, "${limbNames[L]}_foot", StructuralNodeType.APPENDAGE_TIP, mId, if (isHind) 0.42f else 0.12f, -0.90f, 0f, footLen, 0.014f, isGroundContactTip = true, limbGroupIndex = L))

            val j0 = g.joints.size
            g.addJoint(JointNode(j0, "${limbNames[L]}_hip_shoulder", pIds[L], uId, JointType.BALL_AND_SOCKET, -1.10f, 1.05f))
            val j1 = g.joints.size
            g.addJoint(JointNode(j1, "${limbNames[L]}_mid_hinge", uId, mId, JointType.HINGE, -1.45f, 0.25f))
            val j2 = g.joints.size
            g.addJoint(JointNode(j2, "${limbNames[L]}_ankle_hinge", mId, pawId, JointType.HINGE, -0.85f, 0.95f))
            if (L % 2 == 1) g.addEdge(uId - 3, uId, EdgeType.SYMMETRY)

            if (isHind) {
                // Bilateral synchronous bounce hip extensors: gluteus medius + biceps femoris + semimembranosus!
                g.addActuator(
                    ActuatorNode(
                        id = g.actuators.size,
                        name = "${limbNames[L]}_gluteus_biceps_femoris_hip_extensor",
                        type = ActuatorType.SKELETAL_MUSCLE,
                        origins = listOf(MuscleAttachmentPoint(pIds[L], 0.80f, 0.036f)),
                        insertions = listOf(MuscleAttachmentPoint(uId, 0.78f, 0.028f)),
                        crossedJointIds = intArrayOf(j0, j1),
                        adultMaxForceN = 225f,
                        adultOptimalLengthM = 0.15f,
                        actionSign = 1.0f,
                    )
                )
                // Explosive stifle + calcaneal ankle plantarflexor: quadriceps (vastus) + gastrocnemius + plantaris via Achilles tendon!
                g.addActuator(
                    ActuatorNode(
                        id = g.actuators.size,
                        name = "${limbNames[L]}_quadriceps_gastrocnemius_achilles",
                        type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                        origins = listOf(MuscleAttachmentPoint(uId, 0.42f, 0.032f)),
                        insertions = listOf(MuscleAttachmentPoint(mId, 0.74f, 0.024f), MuscleAttachmentPoint(pawId, 0.88f, 0.020f)),
                        crossedJointIds = intArrayOf(j1, j2),
                        adultMaxForceN = 285f,
                        adultOptimalLengthM = 0.19f,
                        actionSign = 1.0f,
                    )
                )
                // Aerial hip + hock recovery flexor: iliopsoas + tibialis cranialis!
                g.addActuator(
                    ActuatorNode(
                        id = g.actuators.size,
                        name = "${limbNames[L]}_iliopsoas_tibialis_cranialis_flexor",
                        type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                        origins = listOf(MuscleAttachmentPoint(pIds[L], 0.50f, 0.026f), MuscleAttachmentPoint(uId, 0.45f, 0.022f)),
                        insertions = listOf(MuscleAttachmentPoint(mId, 0.42f, 0.018f), MuscleAttachmentPoint(pawId, 0.35f, 0.016f)),
                        crossedJointIds = intArrayOf(j0, j1, j2),
                        adultMaxForceN = 138f,
                        adultOptimalLengthM = 0.16f,
                        actionSign = -1.0f,
                    )
                )
            } else {
                // Forelimb landing shock-absorber & vault redirection strut: triceps brachii + pectoralis + supraspinatus!
                g.addActuator(
                    ActuatorNode(
                        id = g.actuators.size,
                        name = "${limbNames[L]}_triceps_pectoralis_vault_strut",
                        type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                        origins = listOf(MuscleAttachmentPoint(pIds[L], 0.70f, 0.022f)),
                        insertions = listOf(MuscleAttachmentPoint(mId, 0.68f, 0.018f), MuscleAttachmentPoint(pawId, 0.82f, 0.014f)),
                        crossedJointIds = intArrayOf(j0, j1, j2),
                        adultMaxForceN = 105f,
                        adultOptimalLengthM = 0.11f,
                        actionSign = 1.0f,
                    )
                )
                g.addActuator(
                    ActuatorNode(
                        id = g.actuators.size,
                        name = "${limbNames[L]}_brachialis_carpal_flexor",
                        type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                        origins = listOf(MuscleAttachmentPoint(pIds[L], 0.40f, 0.018f)),
                        insertions = listOf(MuscleAttachmentPoint(mId, 0.38f, 0.014f), MuscleAttachmentPoint(pawId, 0.45f, 0.012f)),
                        crossedJointIds = intArrayOf(j0, j1, j2),
                        adultMaxForceN = 74f,
                        adultOptimalLengthM = 0.10f,
                        actionSign = -1.0f,
                    )
                )
            }
            if (isHind) {
                g.addLigament(
                    PassiveLigamentNode(
                        id = g.ligaments.size,
                        name = "${limbNames[L]}_calcaneal_achilles_ligament",
                        crossedJointId = j2,
                        originBoneId = uId,
                        originAlongBone = 0.80f,
                        insertionBoneId = pawId,
                        insertionAlongBone = 0.55f,
                        neutralAngleRad = 0.05f,
                        slackHalfBandRad = 0.18f,
                        stiffnessNmPerRad = 22.0f,
                    )
                )
            }
        }

        // Lagomorph massive elastic lumbar hop extensor (`sacrospinalis / longissimus lumborum`) & psoas/abdominal coil flexor!
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "bunny_longissimus_lumborum_bound_extensor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.35f, 0.032f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.65f, 0.030f), MuscleAttachmentPoint(2, 0.68f, 0.028f)),
                crossedJointIds = intArrayOf(0, 1, 4),
                adultMaxForceN = 215f,
                adultOptimalLengthM = 0.17f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "bunny_psoas_major_rectus_abdominis_coil_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(0, 0.55f, 0.028f)),
                insertions = listOf(MuscleAttachmentPoint(1, 0.50f, 0.026f), MuscleAttachmentPoint(2, 0.45f, 0.025f)),
                crossedJointIds = intArrayOf(0, 1, 4),
                adultMaxForceN = 175f,
                adultOptimalLengthM = 0.16f,
                actionSign = -1.0f,
            )
        )
        // Cervical & lagomorph clover-chewing masseter/digastricus muscles across neck & nose (`2, 3`)
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "bunny_splenius_masseter_clover_adductor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.68f, 0.022f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.65f, 0.018f), MuscleAttachmentPoint(4, 0.55f, 0.016f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 78f,
                adultOptimalLengthM = 0.11f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "bunny_sternocephalicus_digastricus_flexor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.36f, 0.020f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.52f, 0.016f), MuscleAttachmentPoint(4, 0.42f, 0.014f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 64f,
                adultOptimalLengthM = 0.10f,
                actionSign = -1.0f,
            )
        )

        populateStandardSensorySuite(g, headBoneId = 4, rootBoneId = 0, visionRange = 18.5f, smellRange = 16.5f)
        g.applyDevelopmentalMaturity(0.94f)
        return g
    }

    fun populateStandardSensorySuite(
        g: AnimalStructuralGraph,
        headBoneId: Int,
        rootBoneId: Int,
        visionRange: Float,
        smellRange: Float,
    ) {
        g.addSensor(SensorNode(0, SensorType.VISION, headBoneId, visionRange, fieldOfViewRad = 2.35f, noiseStd = 0.04f))
        g.addSensor(SensorNode(1, SensorType.HEARING, headBoneId, visionRange * 1.15f, fieldOfViewRad = 6.28f, noiseStd = 0.05f))
        g.addSensor(SensorNode(2, SensorType.SMELL, headBoneId, smellRange, fieldOfViewRad = 6.28f, noiseStd = 0.06f))
        g.addSensor(SensorNode(3, SensorType.TASTE, headBoneId, 0.8f, fieldOfViewRad = 1.2f, noiseStd = 0.02f))
        g.addSensor(SensorNode(4, SensorType.TOUCH, rootBoneId, 1.0f, fieldOfViewRad = 6.28f, noiseStd = 0.02f))
        g.addSensor(SensorNode(5, SensorType.TEMPERATURE, rootBoneId, 1.5f, fieldOfViewRad = 6.28f, noiseStd = 0.03f))
        g.addSensor(SensorNode(6, SensorType.PAIN, rootBoneId, 0.5f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.addSensor(SensorNode(7, SensorType.PROPRIOCEPTION, rootBoneId, 0.5f, fieldOfViewRad = 6.28f, noiseStd = 0.02f))
        g.addSensor(SensorNode(8, SensorType.VESTIBULAR, headBoneId, 0.5f, fieldOfViewRad = 6.28f, noiseStd = 0.02f))
        g.addSensor(SensorNode(9, SensorType.PRESSURE, rootBoneId, 0.8f, fieldOfViewRad = 6.28f, noiseStd = 0.02f))
        g.addSensor(SensorNode(10, SensorType.HYDRATION, rootBoneId, 0.2f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.addSensor(SensorNode(11, SensorType.ENERGY_RESERVE, rootBoneId, 0.2f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.addSensor(SensorNode(12, SensorType.INJURY, rootBoneId, 0.2f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.addSensor(SensorNode(13, SensorType.SOCIAL_SIGNAL, headBoneId, 11.0f, fieldOfViewRad = 6.28f, noiseStd = 0.04f))
    }

    /**
     * Builds the agile Pacific Northwest **Douglas Squirrel (`tamiasciurus_douglasii`)**:
     * Rich russet-olive dorsal fur, warm cinnamon belly, tufted ears, dexterous forepaws,
     * and curved bushy plumed tail (uses CC0 high-poly bushy-tail quadruped LBS mesh!).
     */
    fun buildDouglasSquirrel(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "tamiasciurus_douglasii",
            commonName = "Douglas Squirrel",
            coatType = CoatMorphologyType.FUR_PELAGE,
            adultShoulderHeightM = 0.14f,
            adultBodyMassKg = 0.28f,
            baseWalkSpeedMps = 1.65f,
            trotOrCruiseSpeedMps = 3.10f,
            maxSprintOrFlightSpeedMps = 5.40f,
            coatInsulationConductanceWPerM2K = 2.6f,
            adultSurfaceAreaM2 = 0.085f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = false,
            canSwim = false,
            primaryCoatArgb = 0xFF7B4A2A.toInt(),
            accentCoatArgb = 0xFFE8B87D.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = true, targetCoreTempC = 38.6f, maxEnergyJoules = 22000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.96f, startX, startZ)
        g.socialAnchorAnimalId = socialAnchorId

        g.addBone(BoneNode(0, "pelvis_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.068f, 0.032f))
        g.addBone(BoneNode(1, "lumbar_spine", StructuralNodeType.VERTEBRA, 0, 0.95f, 0.14f, 0f, 0.082f, 0.034f))
        g.addBone(BoneNode(2, "thoracic_ribcage", StructuralNodeType.VERTEBRA, 1, 0.96f, -0.10f, 0f, 0.078f, 0.035f))
        g.addBone(BoneNode(3, "cervical_neck", StructuralNodeType.VERTEBRA, 2, 0.72f, 0.66f, 0f, 0.052f, 0.024f))
        g.addBone(BoneNode(4, "squirrel_skull_muzzle", StructuralNodeType.BONE, 3, 0.92f, -0.12f, 0f, 0.062f, 0.022f))

        g.addJoint(JointNode(0, "lumbar_joint", 0, 1, JointType.SPINAL_COUPLING, -0.55f, 0.55f))
        g.addJoint(JointNode(1, "thoracic_joint", 1, 2, JointType.SPINAL_COUPLING, -0.35f, 0.35f))
        g.addJoint(JointNode(2, "cervical_joint", 2, 3, JointType.BALL_AND_SOCKET, -0.85f, 0.65f))
        g.addJoint(JointNode(3, "atlanto_nose_joint", 3, 4, JointType.SADDLE, -0.50f, 0.50f))
        g.addJoint(JointNode(4, "rib_sternal_ring", 1, 2, JointType.ELASTIC, -0.08f, 0.08f, isClosedLoopConstraint = true))

        val limbNames = arrayOf("front_left", "front_right", "hind_left", "hind_right")
        val pIds = intArrayOf(2, 2, 0, 0)
        for (L in 0 until 4) {
            val isHind = (L >= 2)
            val uId = 5 + L * 3
            val mId = 6 + L * 3
            val pawId = 7 + L * 3
            val lat = if (L % 2 == 0) -0.06f else 0.06f
            val uLen = if (isHind) 0.085f else 0.062f
            val mLen = if (isHind) 0.095f else 0.060f
            val footLen = if (isHind) 0.075f else 0.048f

            g.addBone(BoneNode(uId, "${limbNames[L]}_upper", StructuralNodeType.BONE, pIds[L], if (isHind) 0.22f else 0.10f, -0.96f, lat, uLen, if (isHind) 0.022f else 0.015f, limbGroupIndex = L))
            g.addBone(BoneNode(mId, "${limbNames[L]}_mid", StructuralNodeType.BONE, uId, if (isHind) -0.28f else -0.06f, -0.95f, 0f, mLen, if (isHind) 0.016f else 0.012f, limbGroupIndex = L))
            g.addBone(BoneNode(pawId, "${limbNames[L]}_foot", StructuralNodeType.APPENDAGE_TIP, mId, if (isHind) 0.36f else 0.14f, -0.92f, 0f, footLen, 0.010f, isGroundContactTip = true, limbGroupIndex = L))

            val j0 = g.joints.size
            g.addJoint(JointNode(j0, "${limbNames[L]}_hip_shoulder", pIds[L], uId, JointType.BALL_AND_SOCKET, -1.05f, 1.00f))
            val j1 = g.joints.size
            g.addJoint(JointNode(j1, "${limbNames[L]}_mid_hinge", uId, mId, JointType.HINGE, -1.35f, 0.25f))
            val j2 = g.joints.size
            g.addJoint(JointNode(j2, "${limbNames[L]}_ankle_hinge", mId, pawId, JointType.HINGE, -0.60f, 0.90f))
            if (L % 2 == 1) g.addEdge(uId - 3, uId, EdgeType.SYMMETRY)

            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_extensor",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.65f, 0.018f)),
                    insertions = listOf(MuscleAttachmentPoint(mId, 0.65f, 0.014f), MuscleAttachmentPoint(pawId, 0.80f, 0.010f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 42f,
                    adultOptimalLengthM = 0.09f,
                    actionSign = 1.0f,
                )
            )
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_flexor",
                    type = ActuatorType.SKELETAL_MUSCLE,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.45f, 0.015f)),
                    insertions = listOf(MuscleAttachmentPoint(mId, 0.40f, 0.012f), MuscleAttachmentPoint(pawId, 0.45f, 0.009f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 28f,
                    adultOptimalLengthM = 0.08f,
                    actionSign = -1.0f,
                )
            )
        }
        // Signature upright curved bushy squirrel plume tail (bones 17, 18, 19 matching foxMesh LBS topology!)
        g.addBone(BoneNode(17, "caudal_tail_1", StructuralNodeType.VERTEBRA, 0, -0.58f, 0.80f, 0f, 0.088f, 0.022f))
        g.addBone(BoneNode(18, "caudal_tail_2", StructuralNodeType.VERTEBRA, 17, -0.22f, 0.96f, 0f, 0.096f, 0.028f))
        g.addBone(BoneNode(19, "caudal_tail_3", StructuralNodeType.APPENDAGE_TIP, 18, 0.36f, 0.90f, 0f, 0.086f, 0.024f))
        val jt1 = g.joints.size
        g.addJoint(JointNode(jt1, "caudal_joint_1", 0, 17, JointType.BALL_AND_SOCKET, -0.65f, 0.65f))
        val jt2 = g.joints.size
        g.addJoint(JointNode(jt2, "caudal_joint_2", 17, 18, JointType.SPINAL_COUPLING, -0.55f, 0.55f))
        val jt3 = g.joints.size
        g.addJoint(JointNode(jt3, "caudal_joint_3", 18, 19, JointType.SPINAL_COUPLING, -0.55f, 0.55f))

        populateStandardSensorySuite(g, headBoneId = 4, rootBoneId = 0, visionRange = 17.5f, smellRange = 14.0f)
        g.applyDevelopmentalMaturity(0.96f)
        return g
    }

    /**
     * Builds the pale sandy **Desert Kit Fox (`vulpes_macrotis`)** exclusive to Sonoran Desert & Red Rock Canyon Mesa.
     */
    fun buildDesertKitFox(animalId: String, displayName: String, startX: Float, startZ: Float): AnimalStructuralGraph {
        val base = buildCascadeRedFox(animalId, displayName, startX, startZ)
        val kit = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "vulpes_macrotis",
                commonName = "Desert Kit Fox",
                adultShoulderHeightM = 0.31f,
                adultBodyMassKg = 2.4f,
                primaryCoatArgb = 0xFFC7A882.toInt(),
                accentCoatArgb = 0xFFF3E6D0.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.95f,
            startX = startX,
            startZ = startZ,
        )
        for (b in base.bones) kit.addBone(b)
        for (j in base.joints) kit.addJoint(j)
        for (a in base.actuators) kit.addActuator(a)
        for (l in base.ligaments) kit.addLigament(l)
        for (s in base.sensors) kit.addSensor(s)
        kit.applyDevelopmentalMaturity(0.95f)
        return kit
    }

    /**
     * Builds the snowy-white **Bayou Great Egret (`ardea_alba`)** exclusive to Cypress Swamp Bayou & Coastal Estuary.
     */
    fun buildBayouGreatEgret(animalId: String, displayName: String, startX: Float, startZ: Float): AnimalStructuralGraph {
        val base = buildGreatBlueHeron(animalId, displayName, startX, startZ)
        val eg = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "ardea_alba",
                commonName = "Bayou Great Egret",
                primaryCoatArgb = 0xFFF1F5F9.toInt(),
                accentCoatArgb = 0xFFF59E0B.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.98f,
            startX = startX,
            startZ = startZ,
        )
        for (b in base.bones) eg.addBone(b)
        for (j in base.joints) eg.addJoint(j)
        for (a in base.actuators) eg.addActuator(a)
        for (l in base.ligaments) eg.addLigament(l)
        for (s in base.sensors) eg.addSensor(s)
        eg.applyDevelopmentalMaturity(0.98f)
        return eg
    }

    /**
     * Builds the spotted **Kyoto Sika Deer (`cervus_nippon`)** exclusive to Kyoto Bamboo Grove.
     */
    fun buildKyotoSikaDeer(animalId: String, displayName: String, startX: Float, startZ: Float): AnimalStructuralGraph {
        val base = buildColumbianBlackTailedDeer(animalId, displayName, 0.92f, startX, startZ)
        val sika = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "cervus_nippon",
                commonName = "Kyoto Sika Deer",
                adultShoulderHeightM = 0.82f,
                primaryCoatArgb = 0xFFA66B3C.toInt(),
                accentCoatArgb = 0xFFF7EEDB.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.92f,
            startX = startX,
            startZ = startZ,
        )
        for (b in base.bones) sika.addBone(b)
        for (j in base.joints) sika.addJoint(j)
        for (a in base.actuators) sika.addActuator(a)
        for (l in base.ligaments) sika.addLigament(l)
        for (s in base.sensors) sika.addSensor(s)
        sika.applyDevelopmentalMaturity(0.92f)
        return sika
    }

    /**
     * Builds the rugged **Andean Culpeo Fox (`lycalopex_culpaeus`)** exclusive to Patagonia Glacial Fjord & Alpine Mountain River.
     */
    fun buildAndeanCulpeoFox(animalId: String, displayName: String, startX: Float, startZ: Float): AnimalStructuralGraph {
        val base = buildCascadeRedFox(animalId, displayName, startX, startZ)
        val cf = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "lycalopex_culpaeus",
                commonName = "Andean Culpeo Fox",
                adultShoulderHeightM = 0.44f,
                adultBodyMassKg = 7.2f,
                primaryCoatArgb = 0xFF7D6E64.toInt(),
                accentCoatArgb = 0xFFC98752.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.98f,
            startX = startX,
            startZ = startZ,
        )
        for (b in base.bones) cf.addBone(b)
        for (j in base.joints) cf.addJoint(j)
        for (a in base.actuators) cf.addActuator(a)
        for (l in base.ligaments) cf.addLigament(l)
        for (s in base.sensors) cf.addSensor(s)
        cf.applyDevelopmentalMaturity(0.98f)
        return cf
    }

    /**
     * Builds the playful sleek **Coastal River Otter (`lontra_canadensis`)** for Coastal Estuary,
     * Cypress Swamp Bayou, and PNW riparian margins (uses high-poly articulated LBS quadruped mesh).
     */
    fun buildCoastalRiverOtter(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph {
        val base = buildCascadeRedFox(animalId, displayName, startX, startZ)
        val ot = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "lontra_canadensis",
                commonName = "Coastal River Otter",
                adultShoulderHeightM = 0.27f,
                adultBodyMassKg = 8.4f,
                baseWalkSpeedMps = 0.92f,
                trotOrCruiseSpeedMps = 2.15f,
                maxSprintOrFlightSpeedMps = 4.20f,
                canSwim = true,
                primaryCoatArgb = 0xFF4A3122.toInt(),
                accentCoatArgb = 0xFFB89E82.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.96f,
            startX = startX,
            startZ = startZ,
        )
        ot.socialAnchorAnimalId = socialAnchorId
        for (b in base.bones) ot.addBone(b)
        for (j in base.joints) ot.addJoint(j)
        for (a in base.actuators) ot.addActuator(a)
        for (l in base.ligaments) ot.addLigament(l)
        for (s in base.sensors) ot.addSensor(s)
        ot.applyDevelopmentalMaturity(0.96f)
        return ot
    }

    /**
     * Builds the calm **Alpine Snowshoe Hare (`lepus_americanus`)** for Alpine Mountain River & Patagonia Fjord.
     */
    fun buildAlpineSnowshoeHare(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph {
        val base = buildMeadowCottontailBunny(animalId, displayName, startX, startZ)
        val hare = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "lepus_americanus",
                commonName = "Snowshoe Hare",
                adultShoulderHeightM = 0.21f,
                adultBodyMassKg = 1.65f,
                primaryCoatArgb = 0xFFE8ECEF.toInt(),
                accentCoatArgb = 0xFFB5A99A.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.96f,
            startX = startX,
            startZ = startZ,
        )
        hare.socialAnchorAnimalId = socialAnchorId
        for (b in base.bones) hare.addBone(b)
        for (j in base.joints) hare.addJoint(j)
        for (a in base.actuators) hare.addActuator(a)
        for (l in base.ligaments) hare.addLigament(l)
        for (s in base.sensors) hare.addSensor(s)
        hare.applyDevelopmentalMaturity(0.96f)
        return hare
    }

    /**
     * Builds the calm sun-basking **Sonoran Desert Tortoise (`gopherus_agassizii`)** exclusive to Sonoran Desert & Red Rock Canyon.
     */
    fun buildSonoranDesertTortoise(animalId: String, displayName: String, startX: Float, startZ: Float): AnimalStructuralGraph {
        val base = GroveTurtleFactory.buildWesternPondTurtle(animalId, displayName, startX, startZ)
        val tort = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "gopherus_agassizii",
                commonName = "Sonoran Desert Tortoise",
                adultShoulderHeightM = 0.14f,
                adultBodyMassKg = 4.2f,
                canSwim = false,
                primaryCoatArgb = 0xFF9C7B4F.toInt(),
                accentCoatArgb = 0xFFD9B87E.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.98f,
            startX = startX,
            startZ = startZ,
        )
        for (b in base.bones) tort.addBone(b)
        for (j in base.joints) tort.addJoint(j)
        for (a in base.actuators) tort.addActuator(a)
        for (l in base.ligaments) tort.addLigament(l)
        for (s in base.sensors) tort.addSensor(s)
        tort.applyDevelopmentalMaturity(0.98f)
        return tort
    }

    /**
     * Builds the serene **Patagonian Guanaco (`lama_guanicoe`)** exclusive to Patagonia Glacial Fjord.
     */
    fun buildPatagonianGuanaco(
        animalId: String,
        displayName: String,
        maturity: Float,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph {
        val base = buildColumbianBlackTailedDeer(animalId, displayName, maturity, startX, startZ, socialAnchorId)
        val gu = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "lama_guanicoe",
                commonName = "Patagonian Guanaco",
                adultShoulderHeightM = 1.08f,
                adultBodyMassKg = 88.0f,
                primaryCoatArgb = 0xFFC27B48.toInt(),
                accentCoatArgb = 0xFFF3ECE0.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = maturity,
            startX = startX,
            startZ = startZ,
        )
        gu.socialAnchorAnimalId = socialAnchorId
        for (b in base.bones) gu.addBone(b)
        for (j in base.joints) gu.addJoint(j)
        for (a in base.actuators) gu.addActuator(a)
        for (l in base.ligaments) gu.addLigament(l)
        for (s in base.sensors) gu.addSensor(s)
        gu.applyDevelopmentalMaturity(maturity)
        return gu
    }

    /**
     * Builds the social **White-Nosed Tropical Coati (`nasua_narica`)** exclusive to Mesoamerican Tropical Jungle.
     */
    fun buildTropicalCoati(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
        socialAnchorId: String? = null,
    ): AnimalStructuralGraph {
        val base = buildCascadeRedFox(animalId, displayName, startX, startZ)
        val coati = AnimalStructuralGraph(
            animalId = animalId,
            displayName = displayName,
            species = base.species.copy(
                speciesId = "nasua_narica",
                commonName = "White-Nosed Coati",
                adultShoulderHeightM = 0.29f,
                adultBodyMassKg = 4.6f,
                primaryCoatArgb = 0xFF6B4429.toInt(),
                accentCoatArgb = 0xFFEBE2D2.toInt(),
            ),
            physiology = base.physiology,
            initialMaturity = 0.94f,
            startX = startX,
            startZ = startZ,
        )
        coati.socialAnchorAnimalId = socialAnchorId
        for (b in base.bones) coati.addBone(b)
        for (j in base.joints) coati.addJoint(j)
        for (a in base.actuators) coati.addActuator(a)
        for (l in base.ligaments) coati.addLigament(l)
        for (s in base.sensors) coati.addSensor(s)
        coati.applyDevelopmentalMaturity(0.94f)
        return coati
    }
}
