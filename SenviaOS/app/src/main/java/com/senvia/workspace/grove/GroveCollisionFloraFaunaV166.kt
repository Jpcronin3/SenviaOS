package com.senvia.workspace.grove

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Stage-61 clean SAM projector interface for world-to-screen 3D projection without nested lambda parentheses.
 */
typealias GroveProjector = (Float, Float, Float, FloatArray) -> Unit

enum class WoodlandBushSpecies(
    val commonName: String,
    val deepFoliageArgb: Int,
    val midFoliageArgb: Int,
    val sunlitFoliageArgb: Int,
    val berryOrBloomArgb: Int,
) {
    SALAL_SHRUB(
        commonName = "Salal Understory Shrub",
        deepFoliageArgb = 0xFF1F4E2B.toInt(),
        midFoliageArgb = 0xFF347442.toInt(),
        sunlitFoliageArgb = 0xFF5FA45A.toInt(),
        berryOrBloomArgb = 0xFF4A356B.toInt(),
    ),
    RED_HUCKLEBERRY(
        commonName = "Red Huckleberry Bush",
        deepFoliageArgb = 0xFF285832.toInt(),
        midFoliageArgb = 0xFF478849.toInt(),
        sunlitFoliageArgb = 0xFF7AC167.toInt(),
        berryOrBloomArgb = 0xFFE05347.toInt(),
    ),
    NOOTKA_THIMBLEBERRY(
        commonName = "Nootka Thimbleberry Bush",
        deepFoliageArgb = 0xFF2B5B31.toInt(),
        midFoliageArgb = 0xFF4D8E4A.toInt(),
        sunlitFoliageArgb = 0xFF83C66E.toInt(),
        berryOrBloomArgb = 0xFFF4C6D7.toInt(),
    ),
    SWORD_FERN_ROSETTE(
        commonName = "Western Sword Fern Rosette",
        deepFoliageArgb = 0xFF1A4D2A.toInt(),
        midFoliageArgb = 0xFF2E7D3E.toInt(),
        sunlitFoliageArgb = 0xFF66BB6A.toInt(),
        berryOrBloomArgb = 0xFF81C784.toInt(),
    ),
    OREGON_GRAPE(
        commonName = "Dull Oregon-Grape Shrub",
        deepFoliageArgb = 0xFF23472B.toInt(),
        midFoliageArgb = 0xFF3E6F3A.toInt(),
        sunlitFoliageArgb = 0xFF6FA34D.toInt(),
        berryOrBloomArgb = 0xFFF2C94C.toInt(),
    ),
    PACIFIC_AZALEA_SEDGE(
        commonName = "Wild Woodland Azalea & Sedge",
        deepFoliageArgb = 0xFF26533D.toInt(),
        midFoliageArgb = 0xFF458262.toInt(),
        sunlitFoliageArgb = 0xFF7CB688.toInt(),
        berryOrBloomArgb = 0xFFFFE4C4.toInt(),
    ),
}

class WoodlandBushEntity(
    val bushIndex: Int,
    val species: WoodlandBushSpecies,
    val x: Float,
    val z: Float,
    val crownRadiusM: Float,
    val heightM: Float,
    val seedPhase: Float,
) {
    var rustleAmplitude: Float = 0f
    var rustlePhaseRad: Float = seedPhase
    var occupiedBySmallAnimal: Boolean = false
    var pushLeanX: Float = 0f
    var pushLeanZ: Float = 0f
}

class CloverFlowerPatch(
    val patchIndex: Int,
    val x: Float,
    val z: Float,
    val radiusM: Float,
    val pinkBlossomVariety: Boolean,
    val flowerCount: Int,
    val seedAngleRad: Float,
) {
    var edibleBiomass: Float = 1.0f
    var nibbleRustle: Float = 0.0f
}

enum class ContactEffectKind {
    BUSH_LEAF_RUSTLE,
    CLOVER_PETAL_MOTE,
    IMPACT_DUST_PUFF,
    WATER_SPLASH_DROP,
}

class CollisionContactParticle {
    var active: Boolean = false
    var kind: ContactEffectKind = ContactEffectKind.BUSH_LEAF_RUSTLE
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f
    var ageSec: Float = 0f
    var maxAgeSec: Float = 0.8f
    var radiusM: Float = 0.03f
    var argb: Int = 0xFF66BB6A.toInt()
}

enum class FaunaShelterKind(val displayName: String) {
    RABBIT_BURROW("Meadow Rabbit Burrow"),
    DEER_BED("Sheltered Conifer Deer Bed"),
    FOX_DEN("Boulder-Root Fox Den"),
    HOLLOW_LOG_ROOST("Mossy Hollow Nurse-Log"),
}

class FaunaShelterSite(
    val kind: FaunaShelterKind,
    val id: String,
    val label: String,
    var x: Float,
    var z: Float,
    val radiusM: Float,
    val entranceHeadingRad: Float,
)

enum class AnimalPostureMode(val badge: String) {
    ACTIVE_GAIT("ACTIVE"),
    STAND_STILL_ALERT("STILL"),
    SIT_UPRIGHT("SITTING"),
    BED_DOWN_REST("RESTING"),
    FORAGE_CLOVER("GRAZING_CLOVER"),
    HIDE_IN_BUSH("HIDING_BUSH"),
    HIDE_SHELL_TUCK("SHELL_TUCKED"),
    ORIENT_STEWARD("WATCHING_STEWARD"),
}

class AnimalPostureState {
    var mode: AnimalPostureMode = AnimalPostureMode.ACTIVE_GAIT
    var modeTimerSec: Float = 0f
    var modeDurationSec: Float = 4.0f
    var postureBlend: Float = 0f
    var smoothGazeYawRad: Float = 0f
    var shellTuckFraction: Float = 0f
    var targetBushIndex: Int = -1
    var targetCloverIndex: Int = -1
    var chewPhaseRad: Float = 0f
    var stewardDistM: Float = 12f
    var awareOfSteward: Boolean = false
    var hopBurstTimerSec: Float = 0f
    var hopPauseTimerSec: Float = 1.8f
    var interspeciesAlert01: Float = 0f
    var hasGazeTarget: Boolean = false
    var gazeTargetX: Float = 0f
    var gazeTargetZ: Float = 0f
    var weatherShelterActive: Boolean = false
    // Stage 123: Explicit Same-Species & Interspecies Social/Ecological Partner Tracking ("Who are they talking to?")
    var interactionPartnerId: String = ""
    var interactionPartnerName: String = ""
    var interactionPartnerX: Float = 0f
    var interactionPartnerY: Float = 0f
    var interactionPartnerZ: Float = 0f
    var isSameSpeciesInteraction: Boolean = false
    var interactionVerb: String = ""
    var interactionActiveSec: Float = 0f
}

/**
 * Articulated Western Pond / Meadow Turtle (`actinemys_marmorata`) builder & 3D domed hexagonal-scute carapace renderer.
 */
object GroveTurtleFactory {

    fun buildWesternPondTurtle(
        animalId: String,
        displayName: String,
        startX: Float,
        startZ: Float,
    ): AnimalStructuralGraph {
        val spec = AnimalSpeciesParameters(
            speciesId = "actinemys_marmorata",
            commonName = "Western Pond Turtle",
            coatType = CoatMorphologyType.ECTOTHERM_SCALES,
            adultShoulderHeightM = 0.085f,
            adultBodyMassKg = 1.15f,
            baseWalkSpeedMps = 0.14f,
            trotOrCruiseSpeedMps = 0.24f,
            maxSprintOrFlightSpeedMps = 0.36f,
            coatInsulationConductanceWPerM2K = 3.80f,
            adultSurfaceAreaM2 = 0.14f,
            hasLoadBearingLimbs = true,
            hasAerodynamicWings = false,
            canSwim = true,
            primaryCoatArgb = 0xFF4F5D3B.toInt(),
            accentCoatArgb = 0xFFC59B48.toInt(),
        )
        val phys = PhysiologyState(isEndotherm = false, targetCoreTempC = 24.5f, maxEnergyJoules = 34000.0)
        val g = AnimalStructuralGraph(animalId, displayName, spec, phys, 0.96f, startX, startZ)

        // Axial carapace-fused spine + retractable cervical neck & head: 0..4
        g.addBone(BoneNode(0, "plastron_pelvis_root", StructuralNodeType.SKELETON_ROOT, -1, 1f, 0f, 0f, 0.075f, 0.052f))
        g.addBone(BoneNode(1, "carapace_dorsal_arch", StructuralNodeType.VERTEBRA, 0, 1f, 0.05f, 0f, 0.085f, 0.064f))
        g.addBone(BoneNode(2, "anterior_nuchal_bridge", StructuralNodeType.VERTEBRA, 1, 1f, -0.04f, 0f, 0.065f, 0.054f))
        g.addBone(BoneNode(3, "retractable_cervical_neck", StructuralNodeType.VERTEBRA, 2, 0.92f, 0.38f, 0f, 0.058f, 0.020f))
        g.addBone(BoneNode(4, "turtle_beak_cranium", StructuralNodeType.BONE, 3, 0.98f, -0.08f, 0f, 0.048f, 0.021f))

        g.addJoint(JointNode(0, "carapace_lumbar_fusion", 0, 1, JointType.FIXED, -0.04f, 0.04f))
        g.addJoint(JointNode(1, "carapace_thoracic_fusion", 1, 2, JointType.FIXED, -0.04f, 0.04f))
        g.addJoint(JointNode(2, "cervical_retract_hinge", 2, 3, JointType.BALL_AND_SOCKET, -1.15f, 0.75f))
        g.addJoint(JointNode(3, "atlanto_head_hinge", 3, 4, JointType.SADDLE, -0.65f, 0.55f))

        // Four clawed webbed limbs (L = 0..3 -> bones 5..16) + short caudal tail (bone 17)
        val limbNames = arrayOf("front_left", "front_right", "hind_left", "hind_right")
        val pIds = intArrayOf(2, 2, 0, 0)
        for (L in 0 until 4) {
            val uId = 5 + L * 3
            val mId = 6 + L * 3
            val tipId = 7 + L * 3
            val lat = if (L % 2 == 0) -0.55f else 0.55f
            g.addBone(BoneNode(uId, "${limbNames[L]}_humerus_femur", StructuralNodeType.BONE, pIds[L], 0.25f, -0.45f, lat, 0.052f, 0.017f, limbGroupIndex = L))
            g.addBone(BoneNode(mId, "${limbNames[L]}_radius_tibia", StructuralNodeType.BONE, uId, 0.35f, -0.82f, lat * 0.4f, 0.046f, 0.014f, limbGroupIndex = L))
            g.addBone(BoneNode(tipId, "${limbNames[L]}_webbed_claw_foot", StructuralNodeType.APPENDAGE_TIP, mId, 0.62f, -0.78f, 0f, 0.038f, 0.013f, isGroundContactTip = true, limbGroupIndex = L))

            val j0 = g.joints.size
            g.addJoint(JointNode(j0, "${limbNames[L]}_girdle_socket", pIds[L], uId, JointType.BALL_AND_SOCKET, -0.95f, 0.95f))
            val j1 = g.joints.size
            g.addJoint(JointNode(j1, "${limbNames[L]}_elbow_knee", uId, mId, JointType.HINGE, -1.10f, 0.45f))
            val j2 = g.joints.size
            g.addJoint(JointNode(j2, "${limbNames[L]}_ankle_paddle", mId, tipId, JointType.HINGE, -0.75f, 0.75f))

            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_coracoid_iliac_protractor",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.55f, 0.020f)),
                    insertions = listOf(MuscleAttachmentPoint(uId, 0.68f, 0.015f), MuscleAttachmentPoint(tipId, 0.55f, 0.011f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 46f,
                    adultOptimalLengthM = 0.07f,
                    actionSign = 1.0f,
                )
            )
            g.addActuator(
                ActuatorNode(
                    id = g.actuators.size,
                    name = "${limbNames[L]}_pectoralis_puboischiofemoralis_retractor",
                    type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                    origins = listOf(MuscleAttachmentPoint(pIds[L], 0.42f, 0.018f)),
                    insertions = listOf(MuscleAttachmentPoint(mId, 0.55f, 0.013f), MuscleAttachmentPoint(tipId, 0.48f, 0.010f)),
                    crossedJointIds = intArrayOf(j0, j1, j2),
                    adultMaxForceN = 48f,
                    adultOptimalLengthM = 0.07f,
                    actionSign = -1.0f,
                )
            )
        }
        g.addBone(BoneNode(17, "caudal_turtle_tail", StructuralNodeType.VERTEBRA, 0, -0.94f, -0.26f, 0f, 0.052f, 0.012f))
        val jTurtleTail = g.joints.size
        g.addJoint(JointNode(jTurtleTail, "caudal_tail_hinge", 0, 17, JointType.HINGE, -0.55f, 0.55f))

        // Cervical protractor (`longus colli`) & protective shell-tuck retractor (`retrahens capitis collique`)
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "longus_colli_cervical_protractor",
                type = ActuatorType.BRANCHING_MUSCLE_TENDON,
                origins = listOf(MuscleAttachmentPoint(2, 0.65f, 0.022f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.72f, 0.014f), MuscleAttachmentPoint(4, 0.42f, 0.012f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 44f,
                adultOptimalLengthM = 0.08f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "retrahens_capitis_collique",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(1, 0.50f, 0.025f)),
                insertions = listOf(MuscleAttachmentPoint(3, 0.65f, 0.014f), MuscleAttachmentPoint(4, 0.30f, 0.012f)),
                crossedJointIds = intArrayOf(2, 3),
                adultMaxForceN = 52f,
                adultOptimalLengthM = 0.08f,
                actionSign = -1.0f,
            )
        )
        // Caudal tail extensor & flexor across `jTurtleTail`
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "caudofemoralis_turtle_tail_levator",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.25f, 0.016f)),
                insertions = listOf(MuscleAttachmentPoint(17, 0.65f, 0.010f)),
                crossedJointIds = intArrayOf(jTurtleTail),
                adultMaxForceN = 18f,
                adultOptimalLengthM = 0.05f,
                actionSign = 1.0f,
            )
        )
        g.addActuator(
            ActuatorNode(
                id = g.actuators.size,
                name = "caudofemoralis_turtle_tail_depressor",
                type = ActuatorType.SKELETAL_MUSCLE,
                origins = listOf(MuscleAttachmentPoint(0, 0.22f, 0.015f)),
                insertions = listOf(MuscleAttachmentPoint(17, 0.58f, 0.010f)),
                crossedJointIds = intArrayOf(jTurtleTail),
                adultMaxForceN = 18f,
                adultOptimalLengthM = 0.05f,
                actionSign = -1.0f,
            )
        )

        g.addSensor(SensorNode(0, SensorType.VISION, 4, 13.5f, fieldOfViewRad = 2.15f, noiseStd = 0.04f))
        g.addSensor(SensorNode(1, SensorType.HEARING, 4, 9.5f, fieldOfViewRad = 6.28f, noiseStd = 0.06f))
        g.addSensor(SensorNode(2, SensorType.SMELL, 4, 11.0f, fieldOfViewRad = 6.28f, noiseStd = 0.05f))
        g.addSensor(SensorNode(3, SensorType.TOUCH, 1, 0.8f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.addSensor(SensorNode(4, SensorType.TEMPERATURE, 1, 1.5f, fieldOfViewRad = 6.28f, noiseStd = 0.02f))
        g.addSensor(SensorNode(5, SensorType.HYDRATION, 0, 0.2f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))
        g.addSensor(SensorNode(6, SensorType.ENERGY_RESERVE, 0, 0.2f, fieldOfViewRad = 6.28f, noiseStd = 0.01f))

        g.applyDevelopmentalMaturity(0.96f)
        return g
    }
}

object GroveTurtleRenderer {
    private val shellPath = Path()
    private val scutePath = Path()
    private val pCenter = FloatArray(4)
    private val pFront = FloatArray(4)
    private val pRear = FloatArray(4)
    private val pTop = FloatArray(4)
    private val pHead = FloatArray(4)
    private val pNeck = FloatArray(4)
    private val pLimbA = FloatArray(4)
    private val pLimbB = FloatArray(4)
    private val shellRect = RectF()

    fun drawArticulated3DTurtle(
        canvas: Canvas,
        ag: AnimalStructuralGraph,
        tuckFraction: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        envAlpha: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (ag.bones.size < 5) return
        val bRear = ag.bones[0]
        val bMid = ag.bones[1]
        val bFront = ag.bones[2]
        val bNeck = ag.bones[3]
        val bHead = ag.bones[4]

        val cx = 0.5f * (bMid.startX + bMid.endX)
        val cy = 0.5f * (bMid.startY + bMid.endY)
        val cz = 0.5f * (bMid.startZ + bMid.endZ)

        projector(cx, cy, cz, pCenter)
        projector(bFront.endX, bFront.endY, bFront.endZ, pFront)
        projector(bRear.startX, bRear.startY, bRear.startZ, pRear)
        projector(cx, cy + 0.088f, cz, pTop)
        if (pCenter[3] <= 0f || pTop[3] <= 0f) return

        val sc = pCenter[2].coerceIn(0.12f, 6.0f)
        val tuck = tuckFraction.coerceIn(0f, 1f)
        val alpha = envAlpha.coerceIn(60, 255)
        val sunLit = (0.55f + 0.45f * sunDirY.coerceIn(0f, 1f)).coerceIn(0.48f, 1.08f)

        fillPaint.shader = null
        fillPaint.colorFilter = null
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND

        // 1) Far-side webbed limbs & short tail (retract inward as tuck -> 1)
        val visLimbScale = (1.0f - 0.88f * tuck).coerceIn(0.10f, 1.0f)
        if (visLimbScale > 0.14f) {
            for (L in 0 until 4) {
                val uId = 5 + L * 3
                val tipId = 7 + L * 3
                if (tipId >= ag.bones.size) continue
                val bu = ag.bones[uId]
                val bt = ag.bones[tipId]
                val lx = cx + (bt.endX - cx) * visLimbScale
                val ly = bt.endY
                val lz = cz + (bt.endZ - cz) * visLimbScale
                projector(bu.startX, bu.startY, bu.startZ, pLimbA)
                projector(lx, ly, lz, pLimbB)
                if (pLimbA[3] > 0f && pLimbB[3] > 0f) {
                    linePaint.color = Color.argb(alpha, 66, 78, 52)
                    linePaint.strokeWidth = max(1.8f, 0.028f * 32f * d * sc)
                    canvas.drawLine(pLimbA[0], pLimbA[1], pLimbB[0], pLimbB[1], linePaint)
                    val pawR = max(1.3f, 0.019f * 32f * d * sc)
                    fillPaint.color = Color.argb(alpha, 82, 94, 60)
                    canvas.drawOval(pLimbB[0] - pawR * 1.2f, pLimbB[1] - pawR * 0.65f, pLimbB[0] + pawR * 1.2f, pLimbB[1] + pawR * 0.65f, fillPaint)
                }
            }
            if (ag.bones.size > 17) {
                val bTail = ag.bones[17]
                val tx = cx + (bTail.endX - cx) * visLimbScale
                val tz = cz + (bTail.endZ - cz) * visLimbScale
                projector(bTail.startX, bTail.startY, bTail.startZ, pLimbA)
                projector(tx, bTail.endY, tz, pLimbB)
                if (pLimbA[3] > 0f && pLimbB[3] > 0f) {
                    linePaint.color = Color.argb(alpha, 64, 75, 49)
                    linePaint.strokeWidth = max(1.3f, 0.016f * 32f * d * sc)
                    canvas.drawLine(pLimbA[0], pLimbA[1], pLimbB[0], pLimbB[1], linePaint)
                }
            }
        }

        // 2) Warm Ochre Plastron Rim & Domed Olive-Mahogany Carapace Shell
        val halfLenPx = max(4.8f, max(abs(pFront[0] - pRear[0]) * 0.60f, 0.118f * 32f * d * sc))
        val domeH = max(3.2f, max(abs(pCenter[1] - pTop[1]) * 1.05f, 0.076f * 32f * d * sc))
        val baseCx = pCenter[0]
        val baseCy = pCenter[1] + domeH * 0.16f

        // Plastron lower rim
        shellRect.set(baseCx - halfLenPx * 1.03f, baseCy - domeH * 0.24f, baseCx + halfLenPx * 1.03f, baseCy + domeH * 0.30f)
        fillPaint.color = Color.argb(alpha, (186 * sunLit).toInt().coerceIn(0, 255), (150 * sunLit).toInt().coerceIn(0, 255), (84 * sunLit).toInt().coerceIn(0, 255))
        canvas.drawOval(shellRect, fillPaint)

        // 18-Triangle pi/3 & pi/6 Hexagonal-Geodesic Domed Carapace Tessellation (`Canvas.VertexMode.TRIANGLES`)!
        GrovePiTessellationMath.drawTriangulatedTurtleCarapace18(
            canvas = canvas,
            baseCx = baseCx,
            baseCy = baseCy,
            halfLenPx = halfLenPx,
            domeH = domeH,
            sunDirX = sunDirX,
            sunDirY = sunDirY,
            sunDirZ = sunDirZ,
            alpha = alpha,
            d = d,
            fillPaint = fillPaint,
            linePaint = linePaint,
        )
        if (halfLenPx >= 5.5f) {
            linePaint.color = Color.argb((alpha * 0.40f).toInt(), 228, 236, 194)
            linePaint.strokeWidth = max(0.85f, domeH * 0.075f)
            shellRect.set(baseCx - halfLenPx * 0.52f, baseCy - domeH * 1.06f, baseCx + halfLenPx * 0.42f, baseCy - domeH * 0.36f)
            canvas.drawArc(shellRect, 200f, 125f, false, linePaint)
        }

        // 3) Retractable Speckled Neck & Turtle Head (retracts smoothly under anterior nuchal rim when hiding!)
        if (tuck < 0.90f) {
            val ext = (1.0f - tuck).coerceIn(0f, 1f)
            val hx = bFront.endX + (bHead.endX - bFront.endX) * ext
            val hy = bFront.endY + (bHead.endY - bFront.endY) * ext
            val hz = bFront.endZ + (bHead.endZ - bFront.endZ) * ext
            projector(bFront.endX, bFront.endY, bFront.endZ, pNeck)
            projector(hx, hy, hz, pHead)
            if (pNeck[3] > 0f && pHead[3] > 0f) {
                linePaint.color = Color.argb(alpha, 78, 92, 58)
                linePaint.strokeWidth = max(1.8f, 0.030f * 32f * d * sc)
                canvas.drawLine(pNeck[0], pNeck[1], pHead[0], pHead[1], linePaint)
                // Golden-olive cheek stripe
                linePaint.color = Color.argb(alpha, 212, 178, 92)
                linePaint.strokeWidth = max(0.8f, 0.011f * 32f * d * sc)
                canvas.drawLine(0.45f * pNeck[0] + 0.55f * pHead[0], 0.45f * pNeck[1] + 0.55f * pHead[1], pHead[0], pHead[1], linePaint)

                val headR = max(1.7f, 0.022f * 32f * d * sc)
                fillPaint.color = Color.argb(alpha, 82, 98, 60)
                canvas.drawOval(pHead[0] - headR * 1.15f, pHead[1] - headR * 0.88f, pHead[0] + headR * 1.15f, pHead[1] + headR * 0.88f, fillPaint)
                val dirSign = if (pHead[0] >= baseCx) 1f else -1f
                fillPaint.color = 0xFF141210.toInt()
                canvas.drawCircle(pHead[0] + dirSign * headR * 0.35f, pHead[1] - headR * 0.22f, max(0.75f, headR * 0.32f), fillPaint)
                fillPaint.color = 0xEEFFFFFF.toInt()
                canvas.drawCircle(pHead[0] + dirSign * headR * 0.42f, pHead[1] - headR * 0.30f, max(0.45f, headR * 0.14f), fillPaint)
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
    }
}

/**
 * Predictive Obstacle-Avoidance Steering, Solid Capsule Collisions, Understory Woodland Bushes,
 * Clover Flower Patches, and Contact Particle/Wave Effects.
 */
class GroveCollisionAndEffectsEngine {
    companion object {
        const val MAX_CONTACT_PARTICLES: Int = 72
        const val STEWARD_CAPSULE_RADIUS_M: Float = 0.28f
    }

    val woodlandBushes = ArrayList<WoodlandBushEntity>()
    val cloverPatches = ArrayList<CloverFlowerPatch>()
    val faunaShelters = ArrayList<FaunaShelterSite>(6)
    val particles = Array(MAX_CONTACT_PARTICLES) { CollisionContactParticle() }
    private var nextParticleSlot: Int = 0
    private var effectCooldownSec: Float = 0f

    var totalSolidCollisionsResolved: Long = 0L
        private set
    var activeParticleCount: Int = 0
        private set

    private val pBase = FloatArray(4)
    private val pTop = FloatArray(4)
    private val bushLeafPath = Path()
    private val pavilionArch = GroveSanctuaryArchitecture()
    private val wallOutScratch = FloatArray(4)
    private val perimXZScratch = FloatArray(2)
    private var tapWallBlockedSec: Float = 0f

    fun seedBushesAndCloverPatches(
        reg: GroveFieldRegistry,
        trees: List<TreeEntity>,
        boulders: List<BasaltOutcropBoulder>,
        artifacts: List<SanctuaryArtifactObject>,
    ) {
        val wx = reg.worldExtentX()
        val wz = reg.worldExtentZ()

        // 1) Seed 34 Dense Natural Woodland Understory Clusters across 6 Botanical Species (Salal, Huckleberry, Thimbleberry, Sword Fern, Oregon Grape, Wild Azalea)
        woodlandBushes.clear()
        val bushNormCoords = arrayOf(
            floatArrayOf(0.46f, 0.56f, 0.82f, 0.74f),
            floatArrayOf(0.58f, 0.53f, 0.90f, 0.84f),
            floatArrayOf(0.51f, 0.67f, 0.78f, 0.68f),
            floatArrayOf(0.64f, 0.63f, 0.94f, 0.88f),
            floatArrayOf(0.39f, 0.58f, 0.86f, 0.76f),
            floatArrayOf(0.43f, 0.44f, 0.78f, 0.70f),
            floatArrayOf(0.35f, 0.49f, 0.88f, 0.80f),
            floatArrayOf(0.69f, 0.47f, 0.92f, 0.82f),
            floatArrayOf(0.75f, 0.64f, 0.98f, 0.92f),
            floatArrayOf(0.62f, 0.76f, 0.84f, 0.76f),
            floatArrayOf(0.45f, 0.83f, 0.80f, 0.70f),
            floatArrayOf(0.22f, 0.56f, 0.92f, 0.84f),
            floatArrayOf(0.29f, 0.65f, 0.74f, 0.64f),
            floatArrayOf(0.57f, 0.36f, 0.84f, 0.76f),
            floatArrayOf(0.48f, 0.24f, 0.88f, 0.79f),
            floatArrayOf(0.72f, 0.32f, 0.82f, 0.72f),
            // Lush denser understory thickets, fern clusters & boulder-skirt brush
            floatArrayOf(0.14f, 0.28f, 1.05f, 0.92f),
            floatArrayOf(0.17f, 0.43f, 0.95f, 0.82f),
            floatArrayOf(0.15f, 0.68f, 1.12f, 1.04f),
            floatArrayOf(0.24f, 0.82f, 0.96f, 0.86f),
            floatArrayOf(0.34f, 0.78f, 0.72f, 0.56f),
            floatArrayOf(0.38f, 0.31f, 0.86f, 0.68f),
            floatArrayOf(0.66f, 0.26f, 0.94f, 0.78f),
            floatArrayOf(0.79f, 0.29f, 1.08f, 0.96f),
            floatArrayOf(0.84f, 0.42f, 1.15f, 1.08f),
            floatArrayOf(0.86f, 0.57f, 1.04f, 0.94f),
            floatArrayOf(0.82f, 0.73f, 1.18f, 1.12f),
            floatArrayOf(0.73f, 0.81f, 0.96f, 0.88f),
            floatArrayOf(0.58f, 0.85f, 0.88f, 0.76f),
            floatArrayOf(0.31f, 0.39f, 0.68f, 0.52f),
            floatArrayOf(0.61f, 0.43f, 0.64f, 0.48f),
            floatArrayOf(0.76f, 0.52f, 0.76f, 0.62f),
            floatArrayOf(0.26f, 0.23f, 0.92f, 0.74f),
            floatArrayOf(0.87f, 0.19f, 1.06f, 0.90f),
        )
        val speciesValues = WoodlandBushSpecies.values()
        for (i in bushNormCoords.indices) {
            var bx = (wx * bushNormCoords[i][0]).coerceIn(1.4f, wx - 1.4f)
            var bz = (wz * bushNormCoords[i][1]).coerceIn(1.4f, wz - 1.4f)
            // Keep bushes on dry soil/meadow (nudge away if overlapping deep water or a tree trunk core)
            if (reg.waterDepthAt(bx, bz) > 0.02f) {
                bx = (bx + 2.4f).coerceIn(1.5f, wx - 1.5f)
                bz = (bz + 2.2f).coerceIn(1.5f, wz - 1.5f)
            }
            for (te in trees) {
                val dx = bx - te.baseX
                val dz = bz - te.baseZ
                val d = sqrt(dx * dx + dz * dz)
                val minSep = te.genome.baseTrunkRadiusM * te.maturityScale + 0.75f
                if (d < minSep && d > 1e-4f) {
                    bx = (te.baseX + (dx / d) * (minSep + 0.25f)).coerceIn(1.4f, wx - 1.4f)
                    bz = (te.baseZ + (dz / d) * (minSep + 0.25f)).coerceIn(1.4f, wz - 1.4f)
                }
            }
            woodlandBushes.add(
                WoodlandBushEntity(
                    bushIndex = i,
                    species = speciesValues[i % speciesValues.size],
                    x = bx,
                    z = bz,
                    crownRadiusM = bushNormCoords[i][2],
                    heightM = bushNormCoords[i][3],
                    seedPhase = i * 1.17f,
                )
            )
        }

        // 2) Seed 28 Meadow & Pond-Margin White/Pink Clover Flower Patches (`Trifolium repens` & `Trifolium pratense`)
        cloverPatches.clear()
        val golden = 2.3999631f
        for (i in 0 until 22) {
            val rNorm = 0.14f + 0.12f * kotlin.math.ln(1.0f + i.toFloat() / 2.4f)
            val ang = i * golden + 0.42f
            // Focus lush clover across the Open Sunlit Clearing, meadow transition, and sunny pond bank
            var cx = (wx * (0.54f + rNorm * cos(ang))).coerceIn(1.6f, wx - 1.6f)
            var cz = (wz * (0.60f + rNorm * sin(ang))).coerceIn(1.6f, wz - 1.6f)
            if (reg.waterDepthAt(cx, cz) > 0.012f) {
                cx = (wx * 0.52f + (i % 5 - 2) * 1.85f).coerceIn(1.8f, wx - 1.8f)
                cz = (wz * 0.58f + (i / 6 - 2) * 1.75f).coerceIn(1.8f, wz - 1.8f)
            }
            // Keep clover patches clear of boulder centers & artifacts
            for (b in boulders) {
                val dx = cx - b.x
                val dz = cz - b.z
                val dist = sqrt(dx * dx + dz * dz)
                if (dist < b.radiusX + 0.45f && dist > 1e-4f) {
                    cx = (b.x + (dx / dist) * (b.radiusX + 0.55f)).coerceIn(1.6f, wx - 1.6f)
                    cz = (b.z + (dz / dist) * (b.radiusX + 0.55f)).coerceIn(1.6f, wz - 1.6f)
                }
            }
            for (art in artifacts) {
                if (art.collisionRadiusM <= 0.05f) continue
                val dx = cx - art.x
                val dz = cz - art.z
                val dist = sqrt(dx * dx + dz * dz)
                if (dist < art.collisionRadiusM + 0.45f && dist > 1e-4f) {
                    cx = (art.x + (dx / dist) * (art.collisionRadiusM + 0.55f)).coerceIn(1.6f, wx - 1.6f)
                }
            }
            cloverPatches.add(
                CloverFlowerPatch(
                    patchIndex = i,
                    x = cx,
                    z = cz,
                    radiusM = 0.42f + 0.22f * ((i * 7) % 5) / 4.0f,
                    pinkBlossomVariety = (i % 3 == 1),
                    flowerCount = 5 + (i % 5),
                    seedAngleRad = i * 0.87f,
                )
            )
        }

        // 3) Seed Dry, Sheltered Fauna Sleeping & Weather-Shelter Habitats (Burrow, Deer Bed, Fox Den, Hollow Log)
        faunaShelters.clear()
        val shelterSpecs = listOf(
            FaunaShelterSite(FaunaShelterKind.RABBIT_BURROW, "shelter_rabbit_burrow", "Meadow Rabbit Burrow", wx * 0.56f, wz * 0.64f, 0.68f, -2.35f),
            FaunaShelterSite(FaunaShelterKind.DEER_BED, "shelter_deer_bed", "Sheltered Conifer Deer Bed", wx * 0.68f, wz * 0.42f, 1.25f, 2.55f),
            FaunaShelterSite(FaunaShelterKind.FOX_DEN, "shelter_fox_den", "Boulder-Root Fox Den", wx * 0.28f, wz * 0.48f, 0.78f, 0.55f),
            FaunaShelterSite(FaunaShelterKind.HOLLOW_LOG_ROOST, "shelter_hollow_log", "Mossy Hollow Nurse-Log", wx * 0.39f, wz * 0.36f, 0.65f, 1.15f),
        )
        for (sh in shelterSpecs) {
            var sx = sh.x.coerceIn(2.0f, wx - 2.0f)
            var sz = sh.z.coerceIn(2.0f, wz - 2.0f)
            if (reg.waterDepthAt(sx, sz) > 0.015f) {
                sx = (sx + 2.6f).coerceIn(2.0f, wx - 2.0f)
                sz = (sz + 2.2f).coerceIn(2.0f, wz - 2.0f)
            }
            for (te in trees) {
                val dx = sx - te.baseX
                val dz = sz - te.baseZ
                val d = sqrt(dx * dx + dz * dz)
                val minSep = te.genome.baseTrunkRadiusM * te.maturityScale + sh.radiusM + 0.35f
                if (d < minSep && d > 1e-4f) {
                    sx = (te.baseX + (dx / d) * minSep).coerceIn(2.0f, wx - 2.0f)
                    sz = (te.baseZ + (dz / d) * minSep).coerceIn(2.0f, wz - 2.0f)
                }
            }
            sh.x = sx
            sh.z = sz
            faunaShelters.add(sh)
        }

        for (p in particles) {
            p.active = false
        }
        activeParticleCount = 0
    }

    fun shelterForKind(kind: FaunaShelterKind): FaunaShelterSite? =
        faunaShelters.firstOrNull { it.kind == kind }

    fun drawSingleFaunaShelterSw(
        canvas: Canvas,
        shelter: FaunaShelterSite,
        reg: GroveFieldRegistry,
        solar: SolarTraversalTracker,
        cameraMode: GroveCameraMode,
        cleanViewMode: Boolean,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
        badgePaint: Paint,
    ) {
        val gy = reg.terrainHeightAt(shelter.x, shelter.z)
        val fx = cos(shelter.entranceHeadingRad)
        val fz = sin(shelter.entranceHeadingRad)
        val rx = -fz
        val rz = fx
        val p0 = FloatArray(4); val p1 = FloatArray(4); val p2 = FloatArray(4); val p3 = FloatArray(4)
        val pMid = FloatArray(4)
        projector(shelter.x, gy + 0.14f, shelter.z, p0)
        if (p0[3] <= 0.18f) return
        val sunGain = if (solar.sunAboveHorizon) 1.0f else 0.42f

        GrovePiTessellationMath.beginTriangleBatch()
        when (shelter.kind) {
            FaunaShelterKind.RABBIT_BURROW -> {
                // Excavated earth apron + tessellated grassy turf dome + dark arched burrow entrance
                val cEarth = GrovePiTessellationMath.scaleColorRgb(0xFF7D6248.toInt(), sunGain, 255)
                val cMoss = GrovePiTessellationMath.scaleColorRgb(0xFF3F6A3B.toInt(), sunGain, 255)
                val cSoil = GrovePiTessellationMath.scaleColorRgb(0xFF594433.toInt(), sunGain, 255)
                val apX = shelter.x + fx * 0.42f; val apZ = shelter.z + fz * 0.42f
                projector(apX, gy + 0.02f, apZ, pMid)
                for (k in 0 until 8) {
                    val a0 = k * (PI.toFloat() * 0.25f)
                    val a1 = (k + 1) * (PI.toFloat() * 0.25f)
                    projector(shelter.x - fx * 0.14f + cos(a0) * shelter.radiusM * 0.85f, gy + 0.03f, shelter.z - fz * 0.14f + sin(a0) * shelter.radiusM * 0.78f, p1)
                    projector(shelter.x - fx * 0.14f + cos(a1) * shelter.radiusM * 0.85f, gy + 0.03f, shelter.z - fz * 0.14f + sin(a1) * shelter.radiusM * 0.78f, p2)
                    projector(shelter.x - fx * 0.14f, gy + 0.46f, shelter.z - fz * 0.14f, p3)
                    if (p1[3] > 0.15f && p2[3] > 0.15f && p3[3] > 0.15f) {
                        GrovePiTessellationMath.pushTriangle(p1[0], p1[1], cSoil, p2[0], p2[1], cSoil, p3[0], p3[1], cMoss)
                    }
                }
                GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
                if (pMid[3] > 0.15f) {
                    val sc = pMid[2].coerceIn(0.06f, 12f)
                    fillPaint.color = cEarth
                    canvas.drawOval(pMid[0] - 12f * d * sc, pMid[1] - 5f * d * sc, pMid[0] + 12f * d * sc, pMid[1] + 5f * d * sc, fillPaint)
                    fillPaint.color = 0xFF14110F.toInt()
                    canvas.drawOval(p0[0] - 6.5f * d * sc, p0[1] - 5.5f * d * sc, p0[0] + 6.5f * d * sc, p0[1] + 4.5f * d * sc, fillPaint)
                }
            }
            FaunaShelterKind.DEER_BED -> {
                // Raised moss/fern bolster ring + pressed golden pine-needle sleeping oval (8 pi-triangles)
                val cRim = GrovePiTessellationMath.scaleColorRgb(0xFF3A6032.toInt(), sunGain, 255)
                val cBed = GrovePiTessellationMath.scaleColorRgb(0xFF8C6B43.toInt(), sunGain, 255)
                projector(shelter.x, gy + 0.04f, shelter.z, pMid)
                if (pMid[3] > 0.15f) {
                    for (k in 0 until 8) {
                        val a0 = k * (PI.toFloat() * 0.25f)
                        val a1 = (k + 1) * (PI.toFloat() * 0.25f)
                        projector(shelter.x + cos(a0) * shelter.radiusM, gy + 0.10f, shelter.z + sin(a0) * shelter.radiusM * 0.82f, p1)
                        projector(shelter.x + cos(a1) * shelter.radiusM, gy + 0.10f, shelter.z + sin(a1) * shelter.radiusM * 0.82f, p2)
                        if (p1[3] > 0.15f && p2[3] > 0.15f) {
                            GrovePiTessellationMath.pushTriangle(pMid[0], pMid[1], cBed, p1[0], p1[1], cRim, p2[0], p2[1], cRim)
                        }
                    }
                }
                GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
            }
            FaunaShelterKind.FOX_DEN -> {
                // Slanted basalt slab roof + dark earth den chamber
                val cRock = GrovePiTessellationMath.scaleColorRgb(0xFF526072.toInt(), sunGain, 255)
                val cTop = GrovePiTessellationMath.scaleColorRgb(0xFF64748B.toInt(), sunGain, 255)
                projector(shelter.x - fx * 0.52f - rx * 0.72f, gy + 0.16f, shelter.z - fz * 0.52f - rz * 0.72f, p1)
                projector(shelter.x - fx * 0.52f + rx * 0.72f, gy + 0.16f, shelter.z - fz * 0.52f + rz * 0.72f, p2)
                projector(shelter.x + fx * 0.42f + rx * 0.62f, gy + 0.62f, shelter.z + fz * 0.42f + rz * 0.62f, p3)
                projector(shelter.x + fx * 0.42f - rx * 0.62f, gy + 0.62f, shelter.z + fz * 0.42f - rz * 0.62f, pMid)
                if (p1[3] > 0.15f && p2[3] > 0.15f && p3[3] > 0.15f && pMid[3] > 0.15f) {
                    GrovePiTessellationMath.pushCentroidTessellatedQuad(p1[0], p1[1], cRock, p2[0], p2[1], cRock, p3[0], p3[1], cTop, pMid[0], pMid[1], cTop)
                }
                GrovePiTessellationMath.flushTriangleBatch(canvas, fillPaint, false, 0, 0f, linePaint)
                val sc = p0[2].coerceIn(0.06f, 12f)
                fillPaint.color = 0xFF171311.toInt()
                canvas.drawOval(p0[0] - 8.5f * d * sc, p0[1] - 6.0f * d * sc, p0[0] + 8.5f * d * sc, p0[1] + 5.0f * d * sc, fillPaint)
            }
            FaunaShelterKind.HOLLOW_LOG_ROOST -> {
                val cBark = GrovePiTessellationMath.scaleColorRgb(0xFF5D4037.toInt(), sunGain, 255)
                val cMoss = GrovePiTessellationMath.scaleColorRgb(0xFF4D7C0F.toInt(), sunGain, 255)
                projector(shelter.x - fx * 0.72f, gy + 0.22f, shelter.z - fz * 0.72f, p1)
                projector(shelter.x + fx * 0.72f, gy + 0.20f, shelter.z + fz * 0.72f, p2)
                if (p1[3] > 0.15f && p2[3] > 0.15f) {
                    val sc = p0[2].coerceIn(0.06f, 12f)
                    linePaint.strokeCap = Paint.Cap.ROUND
                    linePaint.color = cBark
                    linePaint.strokeWidth = max(3f * d, 14f * d * sc)
                    canvas.drawLine(p1[0], p1[1], p2[0], p2[1], linePaint)
                    linePaint.color = cMoss
                    linePaint.strokeWidth = max(1.5f * d, 6f * d * sc)
                    canvas.drawLine(p1[0], p1[1] - 4f * d * sc, p2[0], p2[1] - 4f * d * sc, linePaint)
                    fillPaint.color = 0xFF14100E.toInt()
                    canvas.drawCircle(p2[0], p2[1], max(2f * d, 4.8f * d * sc), fillPaint)
                    linePaint.strokeCap = Paint.Cap.BUTT
                }
            }
        }
        if (!cleanViewMode && cameraMode != GroveCameraMode.TOP_DOWN_ORTHO && p0[3] < 12f) {
            badgePaint.color = 0xDDE6C88A.toInt()
            canvas.drawText(shelter.label, p0[0] - 28f * d, p0[1] - 14f * d, badgePaint)
        }
    }

    fun spawnContactBurst(
        kind: ContactEffectKind,
        wx: Float,
        wy: Float,
        wz: Float,
        count: Int,
        baseArgb: Int,
    ) {
        val n = count.coerceIn(1, 7)
        for (k in 0 until n) {
            val p = particles[nextParticleSlot]
            nextParticleSlot = (nextParticleSlot + 1) % MAX_CONTACT_PARTICLES
            val ang = (nextParticleSlot * 2.39996f) + k * 1.15f
            val hSpd = when (kind) {
                ContactEffectKind.BUSH_LEAF_RUSTLE -> 0.45f + 0.25f * (k % 3)
                ContactEffectKind.CLOVER_PETAL_MOTE -> 0.32f + 0.18f * (k % 3)
                ContactEffectKind.IMPACT_DUST_PUFF -> 0.55f + 0.22f * (k % 3)
                ContactEffectKind.WATER_SPLASH_DROP -> 0.68f + 0.30f * (k % 3)
            }
            p.active = true
            p.kind = kind
            p.x = wx + cos(ang) * 0.08f
            p.y = wy + 0.05f + 0.04f * (k % 3)
            p.z = wz + sin(ang) * 0.08f
            p.vx = cos(ang) * hSpd
            p.vz = sin(ang) * hSpd
            p.vy = when (kind) {
                ContactEffectKind.WATER_SPLASH_DROP -> 1.15f + 0.28f * (k % 3)
                ContactEffectKind.BUSH_LEAF_RUSTLE -> 0.72f + 0.22f * (k % 2)
                ContactEffectKind.CLOVER_PETAL_MOTE -> 0.56f + 0.18f * (k % 2)
                ContactEffectKind.IMPACT_DUST_PUFF -> 0.38f + 0.14f * (k % 2)
            }
            p.ageSec = 0f
            p.maxAgeSec = when (kind) {
                ContactEffectKind.WATER_SPLASH_DROP -> 0.58f
                ContactEffectKind.IMPACT_DUST_PUFF -> 0.66f
                else -> 0.92f
            }
            p.radiusM = when (kind) {
                ContactEffectKind.IMPACT_DUST_PUFF -> 0.055f
                ContactEffectKind.BUSH_LEAF_RUSTLE -> 0.036f
                ContactEffectKind.CLOVER_PETAL_MOTE -> 0.024f
                ContactEffectKind.WATER_SPLASH_DROP -> 0.026f
            }
            p.argb = baseArgb
        }
    }

    /**
     * Predictive obstacle-avoidance target & heading steering so walking/trotting/hopping animals
     * smoothly arc around tree trunks, basalt boulders, artifacts, deep water (when non-swimming), and each other!
     */
    fun applyPredictiveObstacleAvoidance(
        animals: List<AnimalStructuralGraph>,
        reg: GroveFieldRegistry,
        trees: List<TreeEntity>,
        boulders: List<BasaltOutcropBoulder>,
        artifacts: List<SanctuaryArtifactObject>,
        steward: StewardTraversalState,
    ) {
        val wxMax = reg.worldExtentX() - 1.1f
        val wzMax = reg.worldExtentZ() - 1.1f

        for (i in animals.indices) {
            val ag = animals[i]
            if (ag.species.hasAerodynamicWings && ag.avianFlightState != AvianFlightActivityState.STANDING) continue
            val tx = ag.activeTargetX - ag.rootX
            val tz = ag.activeTargetZ - ag.rootZ
            val distT = sqrt(tx * tx + tz * tz)
            if (distT < 0.28f) continue

            val dirX = tx / distT
            val dirZ = tz / distT
            val lookAheadM = (0.75f + ag.effectiveShoulderHeightM() * 1.55f).coerceIn(0.85f, 2.35f)
            val bodyR = animalBodyCollisionRadiusM(ag)

            var steerX = 0f
            var steerZ = 0f

            // 1) Tree trunks within forward look-ahead corridor
            for (te in trees) {
                val ox = te.baseX - ag.rootX
                val oz = te.baseZ - ag.rootZ
                val d2 = ox * ox + oz * oz
                val trunkR = (te.genome.baseTrunkRadiusM * te.maturityScale).coerceIn(0.10f, 0.58f)
                val safeR = trunkR + bodyR + 0.42f
                val maxCheck = lookAheadM + safeR
                if (d2 > maxCheck * maxCheck || d2 < 1e-5f) continue
                val along = ox * dirX + oz * dirZ
                if (along < -0.15f || along > lookAheadM) continue
                val perp = -ox * dirZ + oz * dirX
                if (abs(perp) < safeR) {
                    val side = if (perp >= 0f) -1f else 1f
                    val weight = ((safeR - abs(perp)) / safeR).coerceIn(0.1f, 1.0f) * 1.65f
                    steerX += (-dirZ * side) * weight
                    steerZ += (dirX * side) * weight
                }
            }

            // 2) Basalt boulders
            for (b in boulders) {
                val ox = b.x - ag.rootX
                val oz = b.z - ag.rootZ
                val bRad = max(b.radiusX, b.radiusZ)
                val safeR = bRad + bodyR + 0.36f
                val d2 = ox * ox + oz * oz
                val maxCheck = lookAheadM + safeR
                if (d2 > maxCheck * maxCheck || d2 < 1e-5f) continue
                val along = ox * dirX + oz * dirZ
                if (along < -0.10f || along > lookAheadM) continue
                val perp = -ox * dirZ + oz * dirX
                if (abs(perp) < safeR) {
                    val side = if (perp >= 0f) -1f else 1f
                    val weight = ((safeR - abs(perp)) / safeR).coerceIn(0.1f, 1.0f) * 1.55f
                    steerX += (-dirZ * side) * weight
                    steerZ += (dirX * side) * weight
                }
            }

            // 3) Solid Sanctuary Artifacts (lantern pedestal, cairn, harvest gourd)
            for (art in artifacts) {
                if (art.collisionRadiusM <= 0.05f) continue
                val ox = art.x - ag.rootX
                val oz = art.z - ag.rootZ
                val safeR = art.collisionRadiusM + bodyR + 0.38f
                val d2 = ox * ox + oz * oz
                if (d2 > (lookAheadM + safeR) * (lookAheadM + safeR) || d2 < 1e-5f) continue
                val along = ox * dirX + oz * dirZ
                if (along < -0.10f || along > lookAheadM) continue
                val perp = -ox * dirZ + oz * dirX
                if (abs(perp) < safeR) {
                    val side = if (perp >= 0f) -1f else 1f
                    val weight = ((safeR - abs(perp)) / safeR).coerceIn(0.1f, 1.0f) * 1.50f
                    steerX += (-dirZ * side) * weight
                    steerZ += (dirX * side) * weight
                }
            }

            // 4) Neighboring animals (social personal-space avoidance)
            for (j in animals.indices) {
                if (j == i) continue
                val other = animals[j]
                if (other.species.hasAerodynamicWings && other.avianFlightState != AvianFlightActivityState.STANDING) continue
                val ox = other.rootX - ag.rootX
                val oz = other.rootZ - ag.rootZ
                val safeR = bodyR + animalBodyCollisionRadiusM(other) + 0.38f
                val d2 = ox * ox + oz * oz
                if (d2 > (safeR + 1.2f) * (safeR + 1.2f) || d2 < 1e-5f) continue
                val d = sqrt(d2)
                if (d < safeR + 0.55f) {
                    val push = ((safeR + 0.55f - d) / (safeR + 0.55f)).coerceIn(0.05f, 1.0f) * 1.25f
                    steerX -= (ox / d) * push
                    steerZ -= (oz / d) * push
                }
            }

            // 5) Steward avoidance (never walk blindly through the Steward!)
            val sx = steward.x - ag.rootX
            val sz = steward.z - ag.rootZ
            val sDist = sqrt(sx * sx + sz * sz)
            val sSafe = bodyR + STEWARD_CAPSULE_RADIUS_M + 0.75f
            if (sDist in 1e-4f..sSafe) {
                val push = ((sSafe - sDist) / sSafe).coerceIn(0.1f, 1.0f) * 1.85f
                steerX -= (sx / sDist) * push
                steerZ -= (sz / sDist) * push
            }

            // 6) Deep-water avoidance unless drinking, bathing, or aquatic species (turtle/heron/serpent)
            val isAquaticFriendly = ag.species.speciesId.contains("actinemys") ||
                ag.species.speciesId.contains("ardea") ||
                ag.species.speciesId.contains("thamnophis") ||
                ag.activeBehavior == AnimalBehaviorId.DRINK ||
                ag.activeBehavior == AnimalBehaviorId.BATHE_SPLASH ||
                ag.activeBehavior == AnimalBehaviorId.SWIM_CROSS
            if (!isAquaticFriendly) {
                val probeX = (ag.rootX + dirX * 1.15f).coerceIn(0.8f, wxMax)
                val probeZ = (ag.rootZ + dirZ * 1.15f).coerceIn(0.8f, wzMax)
                if (reg.waterDepthAt(probeX, probeZ) > 0.08f) {
                    steerX -= dirX * 1.4f - dirZ * 0.9f
                    steerZ -= dirZ * 1.4f + dirX * 0.9f
                }
            }

            val steerMag = sqrt(steerX * steerX + steerZ * steerZ)
            if (steerMag > 0.05f) {
                val blendX = dirX + steerX * 0.72f
                val blendZ = dirZ + steerZ * 0.72f
                val bLen = sqrt(blendX * blendX + blendZ * blendZ).coerceAtLeast(1e-4f)
                val stepDist = min(distT, max(1.6f, lookAheadM * 1.4f))
                ag.activeTargetX = (ag.rootX + (blendX / bLen) * stepDist).coerceIn(1.1f, wxMax)
                ag.activeTargetZ = (ag.rootZ + (blendZ / bLen) * stepDist).coerceIn(1.1f, wzMax)
            }
        }
    }

    fun animalBodyCollisionRadiusM(ag: AnimalStructuralGraph): Float {
        val sp = ag.species.speciesId
        val mat = (0.55f + 0.45f * ag.maturityAge).coerceIn(0.55f, 1.0f)
        return when {
            sp.contains("odocoileus") -> 0.48f * mat
            sp.contains("eunectes") -> 0.42f * mat
            sp.contains("puma") -> 0.38f * mat
            sp.contains("vulpes") -> 0.30f * mat
            sp.contains("ardea") -> 0.26f * mat
            sp.contains("sylvilagus") -> 0.22f * mat
            sp.contains("actinemys") -> 0.20f * mat
            sp.contains("corvus") -> 0.20f * mat
            sp.contains("thamnophis") -> 0.18f * mat
            else -> 0.20f * mat
        }
    }

    /**
     * Resolves solid non-penetration collisions (Steward <-> boulders/bushes/animals, animal <-> trunks/boulders/artifacts,
     * animal <-> animal) and triggers authentic brush rustles, leaf/petal motes, impact dust puffs, and water splashes!
     */
    fun stepCollisionsFloraAndEffects(
        reg: GroveFieldRegistry,
        steward: StewardTraversalState,
        trees: List<TreeEntity>,
        boulders: List<BasaltOutcropBoulder>,
        artifacts: List<SanctuaryArtifactObject>,
        animals: List<AnimalStructuralGraph>,
        postureMap: Map<String, AnimalPostureState>,
        pondWaves: GrovePondWaveformEngine,
        dt: Float,
    ) {
        val wxMax = reg.worldExtentX() - 0.85f
        val wzMax = reg.worldExtentZ() - 0.85f
        effectCooldownSec = (effectCooldownSec - dt).coerceAtLeast(0f)
        pavilionArch.configureInClearing(reg)

        // 1) Steward <-> Basalt Boulders, Trees & Architectural Sanctuary Pavilion Pillars/Altar/Stelae solid cylinder collisions
        for (b in boulders) {
            val dx = steward.x - b.x
            val dz = steward.z - b.z
            val d2 = dx * dx + dz * dz
            val minR = STEWARD_CAPSULE_RADIUS_M + max(b.radiusX, b.radiusZ) * 0.92f
            if (d2 < minR * minR && d2 > 1e-6f) {
                val dist = sqrt(d2)
                val nx = dx / dist
                val nz = dz / dist
                val overlap = minR - dist
                steward.x = (steward.x + nx * overlap).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                steward.z = (steward.z + nz * overlap).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                val vn = steward.vx * nx + steward.vz * nz
                if (vn < 0f) {
                    steward.vx -= vn * nx
                    steward.vz -= vn * nz
                    if (-vn > 0.45f && effectCooldownSec <= 0f) {
                        val gy = reg.terrainHeightAt(steward.x, steward.z)
                        spawnContactBurst(ContactEffectKind.IMPACT_DUST_PUFF, b.x + nx * b.radiusX, gy + 0.08f, b.z + nz * b.radiusZ, 4, 0xAA9E9484.toInt())
                        effectCooldownSec = 0.16f
                    }
                }
                totalSolidCollisionsResolved += 1L
            }
        }

        // Smooth 2-pass tangential-slide collision for Steward <-> Trees, Pavilion Pillars, Hearth & Stelae
        for (cPass in 0 until 2) {
            for (te in trees) {
                val tRad = (te.genome.baseTrunkRadiusM * te.maturityScale * 0.90f).coerceIn(0.08f, 0.42f)
                val minTR = STEWARD_CAPSULE_RADIUS_M + tRad
                val tdx = steward.x - te.baseX
                val tdz = steward.z - te.baseZ
                val td2 = tdx * tdx + tdz * tdz
                if (td2 < minTR * minTR && td2 > 1e-6f) {
                    val td = sqrt(td2)
                    val tnx = tdx / td; val tnz = tdz / td
                    steward.x = (steward.x + tnx * (minTR - td + 0.003f)).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                    steward.z = (steward.z + tnz * (minTR - td + 0.003f)).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                    val vn = steward.vx * tnx + steward.vz * tnz
                    if (vn < 0f) {
                        steward.vx -= vn * tnx
                        steward.vz -= vn * tnz
                    }
                    totalSolidCollisionsResolved += 1L
                }
            }

            // Steward <-> 8 Pavilion Pillars, Central Hearth Altar & 4 Axiom Stelae
            for (p in 0 until GroveSanctuaryArchitecture.PILLAR_COUNT) {
                val minPR = STEWARD_CAPSULE_RADIUS_M + 0.25f
                val pdx = steward.x - pavilionArch.pillarWorldX[p]
                val pdz = steward.z - pavilionArch.pillarWorldZ[p]
                val pd2 = pdx * pdx + pdz * pdz
                if (pd2 < minPR * minPR && pd2 > 1e-6f) {
                    val pd = sqrt(pd2)
                    val pnx = pdx / pd; val pnz = pdz / pd
                    steward.x = (steward.x + pnx * (minPR - pd + 0.003f)).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                    steward.z = (steward.z + pnz * (minPR - pd + 0.003f)).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                    val vn = steward.vx * pnx + steward.vz * pnz
                    if (vn < 0f) { steward.vx -= vn * pnx; steward.vz -= vn * pnz }
                    totalSolidCollisionsResolved += 1L
                }
            }
            run {
                val minAR = STEWARD_CAPSULE_RADIUS_M + 0.52f
                val adx = steward.x - pavilionArch.centerX
                val adz = steward.z - pavilionArch.centerZ
                val ad2 = adx * adx + adz * adz
                if (ad2 < minAR * minAR && ad2 > 1e-6f) {
                    val ad = sqrt(ad2)
                    val anx = adx / ad; val anz = adz / ad
                    steward.x = (steward.x + anx * (minAR - ad + 0.003f)).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                    steward.z = (steward.z + anz * (minAR - ad + 0.003f)).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                    val vn = steward.vx * anx + steward.vz * anz
                    if (vn < 0f) { steward.vx -= vn * anx; steward.vz -= vn * anz }
                    totalSolidCollisionsResolved += 1L
                }
            }
            for (s in 0 until 4) {
                val minSR = STEWARD_CAPSULE_RADIUS_M + 0.21f
                val sdxP = steward.x - pavilionArch.steleWorldX[s]
                val sdzP = steward.z - pavilionArch.steleWorldZ[s]
                val sd2P = sdxP * sdxP + sdzP * sdzP
                if (sd2P < minSR * minSR && sd2P > 1e-6f) {
                    val sdP = sqrt(sd2P)
                    val snx = sdxP / sdP; val snz = sdzP / sdP
                    steward.x = (steward.x + snx * (minSR - sdP + 0.003f)).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                    steward.z = (steward.z + snz * (minSR - sdP + 0.003f)).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                    val vn = steward.vx * snx + steward.vz * snz
                    if (vn < 0f) { steward.vx -= vn * snx; steward.vz -= vn * snz }
                    totalSolidCollisionsResolved += 1L
                }
            }
        }

        // 2) Steward <-> Woodland Bushes soft-core brushing + rustle sway + flying leaf motes!
        val stSpeed = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
        for (bush in woodlandBushes) {
            bush.occupiedBySmallAnimal = false
            val dx = steward.x - bush.x
            val dz = steward.z - bush.z
            val dist = sqrt(dx * dx + dz * dz)
            // Soft outer foliage brush + firmer woody stem center core (0.34 * crownRadiusM)
            if (dist < bush.crownRadiusM + STEWARD_CAPSULE_RADIUS_M) {
                if (stSpeed > 0.18f) {
                    bush.rustleAmplitude = max(bush.rustleAmplitude, (stSpeed * 0.48f).coerceIn(0.22f, 1.0f))
                    if (dist > 1e-4f) {
                        bush.pushLeanX = (dx / dist) * 0.10f
                        bush.pushLeanZ = (dz / dist) * 0.10f
                    }
                    if (effectCooldownSec <= 0f) {
                        val gy = reg.terrainHeightAt(bush.x, bush.z) + bush.heightM * 0.58f
                        spawnContactBurst(ContactEffectKind.BUSH_LEAF_RUSTLE, steward.x, gy, steward.z, 4, bush.species.sunlitFoliageArgb)
                        effectCooldownSec = 0.22f
                    }
                }
                val stemCoreR = bush.crownRadiusM * 0.34f + STEWARD_CAPSULE_RADIUS_M * 0.75f
                if (dist < stemCoreR && dist > 1e-5f) {
                    val nx = dx / dist
                    val nz = dz / dist
                    steward.x = (steward.x + nx * (stemCoreR - dist)).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                    steward.z = (steward.z + nz * (stemCoreR - dist)).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                    totalSolidCollisionsResolved += 1L
                }
            }
        }
        steward.y = reg.terrainHeightAt(steward.x, steward.z)

        val activeBiomeColl = SenviaNoaaBiomeAndWorldManager.activeBiome
        // 3) Animal <-> Tree Trunks, Basalt Boulders, Artifacts & Bushes solid collisions + effects
        for (i in animals.indices) {
            val ag = animals[i]
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeColl)) continue
            if (ag.airborneAltitudeM > 1.65f) continue
            val rA = animalBodyCollisionRadiusM(ag)
            val pState = postureMap[ag.animalId]
            val isHidingInBush = (pState?.mode == AnimalPostureMode.HIDE_IN_BUSH)

            for (te in trees) {
                val trunkR = (te.genome.baseTrunkRadiusM * te.maturityScale).coerceIn(0.10f, 0.58f)
                val minR = rA + trunkR
                val dx = ag.rootX - te.baseX
                val dz = ag.rootZ - te.baseZ
                val d2 = dx * dx + dz * dz
                if (d2 < minR * minR && d2 > 1e-6f) {
                    val dist = sqrt(d2)
                    val nx = dx / dist
                    val nz = dz / dist
                    val push = minR - dist
                    translateAnimalAndSkeletonXZ(ag, nx * push, nz * push, wxMax, wzMax)
                    val vn = ag.rootVx * nx + ag.rootVz * nz
                    if (vn < 0f) {
                        ag.rootVx -= vn * nx
                        ag.rootVz -= vn * nz
                        if (-vn > 0.55f && effectCooldownSec <= 0f) {
                            val gy = reg.terrainHeightAt(ag.rootX, ag.rootZ)
                            spawnContactBurst(ContactEffectKind.IMPACT_DUST_PUFF, te.baseX + nx * trunkR, gy + 0.08f, te.baseZ + nz * trunkR, 3, 0xAA8D775F.toInt())
                            effectCooldownSec = 0.18f
                        }
                    }
                    totalSolidCollisionsResolved += 1L
                }
            }

            for (b in boulders) {
                val bRad = max(b.radiusX, b.radiusZ) * 0.92f
                val minR = rA + bRad
                val dx = ag.rootX - b.x
                val dz = ag.rootZ - b.z
                val d2 = dx * dx + dz * dz
                if (d2 < minR * minR && d2 > 1e-6f) {
                    val dist = sqrt(d2)
                    val nx = dx / dist
                    val nz = dz / dist
                    translateAnimalAndSkeletonXZ(ag, nx * (minR - dist), nz * (minR - dist), wxMax, wzMax)
                    val vn = ag.rootVx * nx + ag.rootVz * nz
                    if (vn < 0f) {
                        ag.rootVx -= vn * nx
                        ag.rootVz -= vn * nz
                    }
                    totalSolidCollisionsResolved += 1L
                }
            }

            for (art in artifacts) {
                if (art.collisionRadiusM <= 0.05f) continue
                val minR = rA + art.collisionRadiusM
                val dx = ag.rootX - art.x
                val dz = ag.rootZ - art.z
                val d2 = dx * dx + dz * dz
                if (d2 < minR * minR && d2 > 1e-6f) {
                    val dist = sqrt(d2)
                    val nx = dx / dist
                    val nz = dz / dist
                    translateAnimalAndSkeletonXZ(ag, nx * (minR - dist), nz * (minR - dist), wxMax, wzMax)
                    val vn = ag.rootVx * nx + ag.rootVz * nz
                    if (vn < 0f) {
                        ag.rootVx -= vn * nx
                        ag.rootVz -= vn * nz
                    }
                    totalSolidCollisionsResolved += 1L
                }
            }

            // Grounded Fauna <-> Sanctuary Pavilion Pillars, Hearth Altar & Axiom Stelae
            for (pIdx in 0 until GroveSanctuaryArchitecture.PILLAR_COUNT) {
                val pMinR = rA + 0.29f
                val pDx = ag.rootX - pavilionArch.pillarWorldX[pIdx]
                val pDz = ag.rootZ - pavilionArch.pillarWorldZ[pIdx]
                val pD2 = pDx * pDx + pDz * pDz
                if (pD2 < pMinR * pMinR && pD2 > 1e-6f) {
                    val pDist = sqrt(pD2)
                    val pNx = pDx / pDist; val pNz = pDz / pDist
                    translateAnimalAndSkeletonXZ(ag, pNx * (pMinR - pDist), pNz * (pMinR - pDist), wxMax, wzMax)
                    totalSolidCollisionsResolved += 1L
                }
            }
            run {
                val altMinR = rA + 0.58f
                val altDx = ag.rootX - pavilionArch.centerX
                val altDz = ag.rootZ - pavilionArch.centerZ
                val altD2 = altDx * altDx + altDz * altDz
                if (altD2 < altMinR * altMinR && altD2 > 1e-6f) {
                    val altDist = sqrt(altD2)
                    translateAnimalAndSkeletonXZ(ag, (altDx / altDist) * (altMinR - altDist), (altDz / altDist) * (altMinR - altDist), wxMax, wzMax)
                    totalSolidCollisionsResolved += 1L
                }
            }
            for (stIdx in 0 until 4) {
                val stMinR = rA + 0.24f
                val stDx = ag.rootX - pavilionArch.steleWorldX[stIdx]
                val stDz = ag.rootZ - pavilionArch.steleWorldZ[stIdx]
                val stD2 = stDx * stDx + stDz * stDz
                if (stD2 < stMinR * stMinR && stD2 > 1e-6f) {
                    val stDist = sqrt(stD2)
                    translateAnimalAndSkeletonXZ(ag, (stDx / stDist) * (stMinR - stDist), (stDz / stDist) * (stMinR - stDist), wxMax, wzMax)
                    totalSolidCollisionsResolved += 1L
                }
            }

            // Bush rustling (small hiding animals crouch INSIDE the bush canopy; larger deer/fox push around stem core!)
            val aSpd = sqrt(ag.rootVx * ag.rootVx + ag.rootVz * ag.rootVz)
            for (bush in woodlandBushes) {
                val dx = ag.rootX - bush.x
                val dz = ag.rootZ - bush.z
                val dist = sqrt(dx * dx + dz * dz)
                if (dist < bush.crownRadiusM + rA) {
                    if (isHidingInBush && dist < bush.crownRadiusM * 0.85f) {
                        bush.occupiedBySmallAnimal = true
                    }
                    if (aSpd > 0.22f) {
                        bush.rustleAmplitude = max(bush.rustleAmplitude, (aSpd * 0.42f).coerceIn(0.18f, 0.92f))
                        if (effectCooldownSec <= 0f) {
                            val gy = reg.terrainHeightAt(bush.x, bush.z) + bush.heightM * 0.50f
                            spawnContactBurst(ContactEffectKind.BUSH_LEAF_RUSTLE, ag.rootX, gy, ag.rootZ, 3, bush.species.midFoliageArgb)
                            effectCooldownSec = 0.24f
                        }
                    }
                    if (!isHidingInBush && rA >= 0.19f) {
                        val coreR = bush.crownRadiusM * 0.36f + rA * 0.75f
                        if (dist < coreR && dist > 1e-5f) {
                            val nx = dx / dist
                            val nz = dz / dist
                            translateAnimalAndSkeletonXZ(ag, nx * (coreR - dist), nz * (coreR - dist), wxMax, wzMax)
                            totalSolidCollisionsResolved += 1L
                        }
                    }
                }
            }

            // Shoreline water entry splash effect when moving through pond water
            val hwHere = reg.waterDepthAt(ag.rootX, ag.rootZ)
            if (hwHere > 0.025f && aSpd > 0.35f && effectCooldownSec <= 0f) {
                val surfY = reg.terrainHeightAt(ag.rootX, ag.rootZ) + hwHere
                spawnContactBurst(ContactEffectKind.WATER_SPLASH_DROP, ag.rootX, surfY, ag.rootZ, 4, 0xCC98F0FF.toInt())
                pondWaves.emitWaveImpulse(reg, ag.rootX, ag.rootZ, amplitudeM = (0.008f + aSpd * 0.005f).coerceAtMost(0.028f), ringCount = 2)
                effectCooldownSec = 0.22f
            }
        }

        // 4) Two-Pass Solid Non-Penetration: Animal <-> Animal, Multi-Bone Anaconda/Serpent Coils & Animal <-> Steward
        for (pass in 0 until 2) {
            for (i in animals.indices) {
                val a = animals[i]
                if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(a, activeBiomeColl)) continue
                if (a.airborneAltitudeM > 1.65f) continue
                val rA = animalBodyCollisionRadiusM(a)

                // Animal <-> Steward
                val sdx = a.rootX - steward.x
                val sdz = a.rootZ - steward.z
                val sMin = rA + STEWARD_CAPSULE_RADIUS_M
                val sd2 = sdx * sdx + sdz * sdz
                if (sd2 < sMin * sMin && sd2 > 1e-6f) {
                    val dist = sqrt(sd2)
                    val nx = sdx / dist
                    val nz = sdz / dist
                    val overlap = sMin - dist
                    val mAnim = a.totalBodyMassKg()
                    val mStew = steward.massKg
                    val wAnim = mStew / (mAnim + mStew)
                    val wStew = 1.0f - wAnim
                    translateAnimalAndSkeletonXZ(a, nx * overlap * wAnim, nz * overlap * wAnim, wxMax, wzMax)
                    steward.x = (steward.x - nx * overlap * wStew).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                    steward.z = (steward.z - nz * overlap * wStew).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                    steward.y = reg.terrainHeightAt(steward.x, steward.z)
                    val relVn = (a.rootVx - steward.vx) * nx + (a.rootVz - steward.vz) * nz
                    if (relVn < 0f) {
                        a.rootVx -= relVn * nx * wAnim * 1.15f
                        a.rootVz -= relVn * nz * wAnim * 1.15f
                        steward.vx += relVn * nx * wStew * 0.65f
                        steward.vz += relVn * nz * wStew * 0.65f
                    }
                    totalSolidCollisionsResolved += 1L
                }

                // Multi-Bone Anaconda & Serpent Spine Coils <-> Steward & Grounded Fauna
                val isSerpentine = a.species.speciesId.contains("eunectes") || a.species.speciesId.contains("thamnophis")
                if (isSerpentine && a.bones.isNotEmpty()) {
                    val coilR = if (a.species.speciesId.contains("eunectes")) 0.28f else 0.14f
                    var bIdx = 0
                    while (bIdx < a.bones.size) {
                        val bone = a.bones[bIdx]
                        val mx = 0.5f * (bone.startX + bone.endX)
                        val mz = 0.5f * (bone.startZ + bone.endZ)
                        val cSdx = steward.x - mx
                        val cSdz = steward.z - mz
                        val cSMin = coilR + STEWARD_CAPSULE_RADIUS_M
                        val cSd2 = cSdx * cSdx + cSdz * cSdz
                        if (cSd2 < cSMin * cSMin && cSd2 > 1e-6f) {
                            val dC = sqrt(cSd2)
                            val nxC = cSdx / dC; val nzC = cSdz / dC
                            steward.x = (steward.x + nxC * (cSMin - dC)).coerceIn(0.10f, reg.worldExtentX() - 0.10f)
                            steward.z = (steward.z + nzC * (cSMin - dC)).coerceIn(0.10f, reg.worldExtentZ() - 0.10f)
                            steward.y = reg.terrainHeightAt(steward.x, steward.z)
                            totalSolidCollisionsResolved += 1L
                        }
                        for (jC in animals.indices) {
                            if (jC == i) continue
                            val bC = animals[jC]
                            if (bC.airborneAltitudeM > 1.65f) continue
                            val bCMin = coilR + animalBodyCollisionRadiusM(bC)
                            val bdx = bC.rootX - mx
                            val bdz = bC.rootZ - mz
                            val bd2 = bdx * bdx + bdz * bdz
                            if (bd2 < bCMin * bCMin && bd2 > 1e-6f) {
                                val dBC = sqrt(bd2)
                                val nxB = bdx / dBC; val nzB = bdz / dBC
                                translateAnimalAndSkeletonXZ(bC, nxB * (bCMin - dBC), nzB * (bCMin - dBC), wxMax, wzMax)
                                totalSolidCollisionsResolved += 1L
                            }
                        }
                        bIdx += 2
                    }
                }

                // Animal <-> Animal pairwise mass-weighted capsule separation
                for (j in i + 1 until animals.size) {
                    val b = animals[j]
                    if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(b, activeBiomeColl)) continue
                    if (b.airborneAltitudeM > 1.65f) continue
                    val rB = animalBodyCollisionRadiusM(b)
                    val minR = rA + rB
                    val dx = b.rootX - a.rootX
                    val dz = b.rootZ - a.rootZ
                    val d2 = dx * dx + dz * dz
                    if (d2 < minR * minR && d2 > 1e-6f) {
                        val dist = sqrt(d2)
                        val nx = dx / dist
                        val nz = dz / dist
                        val overlap = minR - dist
                        val mA = a.totalBodyMassKg()
                        val mB = b.totalBodyMassKg()
                        val wA = mB / (mA + mB)
                        val wB = 1.0f - wA
                        translateAnimalAndSkeletonXZ(a, -nx * overlap * wA, -nz * overlap * wA, wxMax, wzMax)
                        translateAnimalAndSkeletonXZ(b, nx * overlap * wB, nz * overlap * wB, wxMax, wzMax)
                        val relVn = (b.rootVx - a.rootVx) * nx + (b.rootVz - a.rootVz) * nz
                        if (relVn < 0f) {
                            a.rootVx += relVn * nx * wA * 1.10f
                            a.rootVz += relVn * nz * wA * 1.10f
                            b.rootVx -= relVn * nx * wB * 1.10f
                            b.rootVz -= relVn * nz * wB * 1.10f
                            if (-relVn > 0.45f && effectCooldownSec <= 0f) {
                                val midX = 0.5f * (a.rootX + b.rootX)
                                val midZ = 0.5f * (a.rootZ + b.rootZ)
                                val gy = reg.terrainHeightAt(midX, midZ)
                                spawnContactBurst(ContactEffectKind.IMPACT_DUST_PUFF, midX, gy + 0.08f, midZ, 3, 0xAA9E917F.toInt())
                                effectCooldownSec = 0.18f
                            }
                        }
                        totalSolidCollisionsResolved += 1L
                    }
                }
            }
        }

        // 5) Decay bush rustle, regrow clover patches & integrate 3D contact particles
        for (bush in woodlandBushes) {
            if (bush.occupiedBySmallAnimal) {
                bush.rustleAmplitude = max(bush.rustleAmplitude, 0.14f)
            }
            bush.rustlePhaseRad += dt * (7.5f + bush.rustleAmplitude * 11.0f)
            bush.rustleAmplitude = (bush.rustleAmplitude * (1.0f - 2.6f * dt)).coerceAtLeast(0f)
            bush.pushLeanX *= (1.0f - 3.2f * dt).coerceIn(0f, 1f)
            bush.pushLeanZ *= (1.0f - 3.2f * dt).coerceIn(0f, 1f)
        }

        for (cp in cloverPatches) {
            cp.edibleBiomass = (cp.edibleBiomass + 0.018f * dt).coerceIn(0.18f, 1.0f)
            cp.nibbleRustle = (cp.nibbleRustle * (1.0f - 3.0f * dt)).coerceAtLeast(0f)
            // Brisk Steward walk through clover kicks up an occasional blossom petal mote!
            val cdx = steward.x - cp.x
            val cdz = steward.z - cp.z
            if (stSpeed > 0.85f && (cdx * cdx + cdz * cdz) < cp.radiusM * cp.radiusM && effectCooldownSec <= 0f) {
                val gy = reg.terrainHeightAt(cp.x, cp.z) + 0.06f
                val petalCol = if (cp.pinkBlossomVariety) 0xFFF4A9C7.toInt() else 0xFFF9F7EE.toInt()
                spawnContactBurst(ContactEffectKind.CLOVER_PETAL_MOTE, steward.x, gy, steward.z, 2, petalCol)
                effectCooldownSec = 0.26f
            }
        }

        var liveCount = 0
        for (p in particles) {
            if (!p.active) continue
            p.ageSec += dt
            if (p.ageSec >= p.maxAgeSec) {
                p.active = false
                continue
            }
            val grav = when (p.kind) {
                ContactEffectKind.WATER_SPLASH_DROP -> 6.8f
                ContactEffectKind.IMPACT_DUST_PUFF -> -0.35f
                else -> 2.1f
            }
            p.vy -= grav * dt
            p.vx *= (1.0f - 1.8f * dt).coerceIn(0f, 1f)
            p.vz *= (1.0f - 1.8f * dt).coerceIn(0f, 1f)
            p.x = (p.x + p.vx * dt).coerceIn(0.4f, reg.worldExtentX() - 0.4f)
            p.z = (p.z + p.vz * dt).coerceIn(0.4f, reg.worldExtentZ() - 0.4f)
            p.y += p.vy * dt
            val floorY = reg.terrainHeightAt(p.x, p.z) + reg.waterDepthAt(p.x, p.z) + 0.015f
            if (p.y < floorY) {
                p.y = floorY
                p.vy = 0f
            }
            liveCount += 1
        }
        activeParticleCount = liveCount
    }

    /**
     * Exact 2D anti-tunneling segment sweep + rounded-AABB SDF pushout with tangential velocity sliding.
     * Writes `[outX, outZ, outVx, outVz]` into `outPosVel4` and returns `true` when contact occurred.
     */
    internal fun resolveSolidAabb2D(
        prevX: Float,
        prevZ: Float,
        x: Float,
        z: Float,
        vx: Float,
        vz: Float,
        radius: Float,
        minX: Float,
        maxX: Float,
        minZ: Float,
        maxZ: Float,
        outPosVel4: FloatArray,
    ): Boolean {
        val eMinX = minX - radius
        val eMaxX = maxX + radius
        val eMinZ = minZ - radius
        val eMaxZ = maxZ + radius
        var curX = x
        var curZ = z
        var curVx = vx
        var curVz = vz
        var hit = false

        // 1) Anti-tunneling slab sweep from previous position if it started outside the expanded box
        val prevOutside = prevX < eMinX || prevX > eMaxX || prevZ < eMinZ || prevZ > eMaxZ
        if (prevOutside) {
            val segDx = curX - prevX
            val segDz = curZ - prevZ
            var tMin = 0f
            var tMax = 1f
            var hitNx = 0f
            var hitNz = 0f
            var slabOk = true

            if (abs(segDx) < 1e-6f) {
                if (prevX < eMinX || prevX > eMaxX) slabOk = false
            } else {
                val invDx = 1f / segDx
                var t1 = (eMinX - prevX) * invDx
                var t2 = (eMaxX - prevX) * invDx
                var n1 = -1f
                if (t1 > t2) {
                    val tmp = t1; t1 = t2; t2 = tmp
                    n1 = 1f
                }
                if (t1 > tMin) {
                    tMin = t1
                    hitNx = n1
                    hitNz = 0f
                }
                tMax = min(tMax, t2)
                if (tMin > tMax) slabOk = false
            }
            if (slabOk) {
                if (abs(segDz) < 1e-6f) {
                    if (prevZ < eMinZ || prevZ > eMaxZ) slabOk = false
                } else {
                    val invDz = 1f / segDz
                    var t1 = (eMinZ - prevZ) * invDz
                    var t2 = (eMaxZ - prevZ) * invDz
                    var n1 = -1f
                    if (t1 > t2) {
                        val tmp = t1; t1 = t2; t2 = tmp
                        n1 = 1f
                    }
                    if (t1 > tMin) {
                        tMin = t1
                        hitNx = 0f
                        hitNz = n1
                    }
                    tMax = min(tMax, t2)
                    if (tMin > tMax) slabOk = false
                }
            }
            if (slabOk && tMin in 0f..1f && (hitNx != 0f || hitNz != 0f)) {
                val eps = 0.004f
                val entryX = prevX + segDx * tMin + hitNx * eps
                val entryZ = prevZ + segDz * tMin + hitNz * eps
                // Slide remaining tangential displacement along the wall face (NEVER snap backward when already moving free!)
                val remDx = curX - entryX
                val remDz = curZ - entryZ
                val remDn = remDx * hitNx + remDz * hitNz
                if (remDn < 0f) {
                    curX -= hitNx * remDn
                    curZ -= hitNz * remDn
                    val vn = curVx * hitNx + curVz * hitNz
                    if (vn < 0f) {
                        curVx -= vn * hitNx
                        curVz -= vn * hitNz
                    }
                    hit = true
                }
            }
        }

        // 2) Exact rounded-AABB SDF pushout
        val qx = curX.coerceIn(minX, maxX)
        val qz = curZ.coerceIn(minZ, maxZ)
        val insideCore = (curX >= minX && curX <= maxX && curZ >= minZ && curZ <= maxZ)
        if (!insideCore) {
            val dx = curX - qx
            val dz = curZ - qz
            val d2 = dx * dx + dz * dz
            if (d2 < radius * radius) {
                var nx = 0f
                var nz = 1f
                var push = radius
                if (d2 > 1e-8f) {
                    val dist = sqrt(d2)
                    nx = dx / dist
                    nz = dz / dist
                    push = radius - dist
                } else {
                    // Fallback to nearest outer face
                    val dL = abs(curX - minX); val dR = abs(maxX - curX)
                    val dB = abs(curZ - minZ); val dF = abs(maxZ - curZ)
                    val m = min(min(dL, dR), min(dB, dF))
                    when (m) {
                        dL -> { nx = -1f; nz = 0f; push = radius }
                        dR -> { nx = 1f; nz = 0f; push = radius }
                        dB -> { nx = 0f; nz = -1f; push = radius }
                        else -> { nx = 0f; nz = 1f; push = radius }
                    }
                }
                curX += nx * push
                curZ += nz * push
                val vn = curVx * nx + curVz * nz
                if (vn < 0f) {
                    curVx -= vn * nx
                    curVz -= vn * nz
                }
                hit = true
            }
        } else {
            val pLeft = curX - eMinX
            val pRight = eMaxX - curX
            val pBack = curZ - eMinZ
            val pFront = eMaxZ - curZ
            val m = min(min(pLeft, pRight), min(pBack, pFront))
            var nx = 0f
            var nz = 1f
            when (m) {
                pLeft -> { curX = eMinX; nx = -1f; nz = 0f }
                pRight -> { curX = eMaxX; nx = 1f; nz = 0f }
                pBack -> { curZ = eMinZ; nx = 0f; nz = -1f }
                else -> { curZ = eMaxZ; nx = 0f; nz = 1f }
            }
            val vn = curVx * nx + curVz * nz
            if (vn < 0f) {
                curVx -= vn * nx
                curVz -= vn * nz
            }
            hit = true
        }

        outPosVel4[0] = curX
        outPosVel4[1] = curZ
        outPosVel4[2] = curVx
        outPosVel4[3] = curVz
        return hit
    }

    /**
     * Exact 2D solid cylinder pushout with tangential velocity sliding.
     * Writes `[outX, outZ, outVx, outVz]` into `outPosVel4` and returns `true` when contact occurred.
     */
    internal fun resolveSolidCylinder2D(
        x: Float,
        z: Float,
        vx: Float,
        vz: Float,
        radius: Float,
        cx: Float,
        cz: Float,
        cRad: Float,
        outPosVel4: FloatArray,
    ): Boolean {
        val dx = x - cx
        val dz = z - cz
        val minR = radius + cRad
        val d2 = dx * dx + dz * dz
        if (d2 >= minR * minR) {
            outPosVel4[0] = x
            outPosVel4[1] = z
            outPosVel4[2] = vx
            outPosVel4[3] = vz
            return false
        }
        var nx = 0f
        var nz = 1f
        var dist = 0f
        if (d2 > 1e-8f) {
            dist = sqrt(d2)
            nx = dx / dist
            nz = dz / dist
        }
        val push = minR - dist
        val curX = x + nx * push
        val curZ = z + nz * push
        var curVx = vx
        var curVz = vz
        val vn = curVx * nx + curVz * nz
        if (vn < 0f) {
            curVx -= vn * nx
            curVz -= vn * nz
        }
        outPosVel4[0] = curX
        outPosVel4[1] = curZ
        outPosVel4[2] = curVx
        outPosVel4[3] = curVz
        return true
    }

    /**
     * Unified walkable floor elevation across terrain, Sanctuary Pavilion plinth,
     * Stone Grove Library stepped granite plinth, and Kyoto Bamboo Teahouse engawa deck.
     */
    fun computeWalkableStructureFloorY(sim: SanctuaryGroveSimulation, wx: Float, wz: Float): Float {
        val reg = sim.fieldRegistry
        var floorY = sim.sanctuaryArchitecture.walkableFloorElevationAt(reg, wx, wz)

        val lib = sim.stoneGroveLibrary
        if (lib.presentInSector) {
            val lx = lib.centerX
            val lz = lib.centerZ
            val hw = 3.10f
            val hd = 2.40f
            val dxOut = (abs(wx - lx) - hw).coerceAtLeast(0f)
            val dzOut = (abs(wz - lz) - hd).coerceAtLeast(0f)
            val distOut = sqrt(dxOut * dxOut + dzOut * dzOut)
            if (distOut <= 0.42f) {
                val targetY = lib.baseGroundY + 0.26f
                val ramp = (1.0f - distOut / 0.42f).coerceIn(0f, 1f)
                val baseY = reg.terrainHeightAt(wx, wz)
                floorY = max(floorY, baseY * (1f - ramp) + targetY * ramp)
            }
        }

        val tea = sim.kyotoTeahouse
        if (tea.presentInSector) {
            val cx = tea.centerX
            val cz = tea.centerZ
            val hw = tea.halfW + 0.32f
            val hd = tea.halfD + 0.42f
            val dxOut = (abs(wx - cx) - hw).coerceAtLeast(0f)
            val dzOut = (abs(wz - cz) - hd).coerceAtLeast(0f)
            val distOut = sqrt(dxOut * dxOut + dzOut * dzOut)
            if (distOut <= 0.36f) {
                val targetY = tea.baseGroundY + tea.engawaFloorRiseM
                val ramp = (1.0f - distOut / 0.36f).coerceIn(0f, 1f)
                val baseY = reg.terrainHeightAt(wx, wz)
                floorY = max(floorY, baseY * (1f - ramp) + targetY * ramp)
            }
        }
        floorY = max(floorY, SenviaEnterableBuildingInteriors.computeFloorElevation(sim, wx, wz))
        return floorY
    }

    /**
     * Authoritative solid wall, column, furniture, perimeter forest, prop & shelter collisions
     * for the Steward and grounded terrestrial fauna (leaving portals, veranda entrances, and
     * the 4 N/S/E/W biome trail corridors cleanly open for traversal).
     */
    fun resolveArchitecturalAndPerimeterWalls(
        sim: SanctuaryGroveSimulation,
        prevStewardX: Float,
        prevStewardZ: Float,
        dt: Float,
    ) {
        val reg = sim.fieldRegistry
        val steward = sim.steward
        val extX = reg.worldExtentX()
        val extZ = reg.worldExtentZ()
        val midX = extX * 0.5f
        val midZ = extZ * 0.5f
        val stR = STEWARD_CAPSULE_RADIUS_M
        val activeBiome = SenviaNoaaBiomeAndWorldManager.activeBiome
        var stewardHitAnyWall = false

        var sweepRefX = prevStewardX
        var sweepRefZ = prevStewardZ
        fun applyStewardAabb(minX: Float, maxX: Float, minZ: Float, maxZ: Float) {
            if (resolveSolidAabb2D(sweepRefX, sweepRefZ, steward.x, steward.z, steward.vx, steward.vz, stR, minX, maxX, minZ, maxZ, wallOutScratch)) {
                steward.x = wallOutScratch[0].coerceIn(0.10f, extX - 0.10f)
                steward.z = wallOutScratch[1].coerceIn(0.10f, extZ - 0.10f)
                steward.vx = wallOutScratch[2]
                steward.vz = wallOutScratch[3]
                stewardHitAnyWall = true
                totalSolidCollisionsResolved += 1L
            }
        }

        fun applyStewardCyl(cx: Float, cz: Float, cRad: Float) {
            if (resolveSolidCylinder2D(steward.x, steward.z, steward.vx, steward.vz, stR, cx, cz, cRad, wallOutScratch)) {
                steward.x = wallOutScratch[0].coerceIn(0.10f, extX - 0.10f)
                steward.z = wallOutScratch[1].coerceIn(0.10f, extZ - 0.10f)
                steward.vx = wallOutScratch[2]
                steward.vz = wallOutScratch[3]
                stewardHitAnyWall = true
                totalSolidCollisionsResolved += 1L
            }
        }

        // 1) Stone Grove Library solid masonry walls, wide 2.44m open front portal, exterior columns & spacious interior
        val lib = sim.stoneGroveLibrary
        if (lib.presentInSector) {
            val lx = lib.centerX
            val lz = lib.centerZ
            val hw = 3.10f
            val hd = 2.40f
            val doorHalfW = 1.22f // Wide 2.44m open doorway — zero doorframe pinching!
            for (pass in 0 until 3) {
                if (pass > 0) {
                    sweepRefX = steward.x
                    sweepRefZ = steward.z
                }
                // Rear masonry wall
                applyStewardAabb(lx - hw - 0.04f, lx + hw + 0.04f, lz - hd - 0.06f, lz - hd + 0.34f)
                // Left & right masonry walls
                applyStewardAabb(lx - hw - 0.06f, lx - hw + 0.30f, lz - hd - 0.04f, lz + hd + 0.04f)
                applyStewardAabb(lx + hw - 0.30f, lx + hw + 0.06f, lz - hd - 0.04f, lz + hd + 0.04f)
                // Front-left & front-right flanking masonry piers (leaves wide doorway [lx - 1.22, lx + 1.22] open!)
                applyStewardAabb(lx - hw - 0.04f, lx - doorHalfW, lz + hd - 0.30f, lz + hd + 0.06f)
                applyStewardAabb(lx + doorHalfW, lx + hw + 0.04f, lz + hd - 0.30f, lz + hd + 0.06f)
                // Outer portico columns & braziers (kept clear of doorway corridor)
                applyStewardCyl(lx - 2.62f, lz + hd + 0.08f, 0.15f)
                applyStewardCyl(lx - 1.54f, lz + hd + 0.10f, 0.14f)
                applyStewardCyl(lx + 1.54f, lz + hd + 0.10f, 0.14f)
                applyStewardCyl(lx + 2.62f, lz + hd + 0.08f, 0.15f)
                // Compact interior central lectern & east reading table (ample walk aisles all around!)
                applyStewardCyl(lx, lz + 0.10f, 0.18f)
                applyStewardAabb(lx + 1.24f, lx + 1.78f, lz - 0.35f, lz + 0.05f)
            }
            // Anti-trap safety: if Steward ever wedges inside a Library wall core, gently release toward interior floor!
            val inWallLeft = steward.x in (lx - hw - 0.12f)..(lx - hw + 0.36f) && steward.z in (lz - hd)..(lz + hd)
            val inWallRight = steward.x in (lx + hw - 0.36f)..(lx + hw + 0.12f) && steward.z in (lz - hd)..(lz + hd)
            val inWallBack = steward.z in (lz - hd - 0.12f)..(lz - hd + 0.40f) && steward.x in (lx - hw)..(lx + hw)
            if (inWallLeft) steward.x = lx - hw + 0.50f
            if (inWallRight) steward.x = lx + hw - 0.50f
            if (inWallBack) steward.z = lz - hd + 0.52f
        }

        // 2) Arashiyama Kyoto Bamboo Teahouse shoji walls, posts & spacious interior (wide open front engawa!)
        val tea = sim.kyotoTeahouse
        if (tea.presentInSector && !steward.isSittingForTea) {
            val cx = tea.centerX
            val cz = tea.centerZ
            val hw = tea.halfW
            val hd = tea.halfD
            for (pass in 0 until 3) {
                if (pass > 0) {
                    sweepRefX = steward.x
                    sweepRefZ = steward.z
                }
                // Rear tokonoma/shoji wall
                applyStewardAabb(cx - hw - 0.04f, cx + hw + 0.04f, cz - hd - 0.05f, cz - hd + 0.24f)
                // Left & right shoji walls (+Z front engawa entrance remains wide open!)
                applyStewardAabb(cx - hw - 0.04f, cx - hw + 0.24f, cz - hd - 0.04f, cz + hd - 0.22f)
                applyStewardAabb(cx + hw - 0.24f, cx + hw + 0.04f, cz - hd - 0.04f, cz + hd - 0.22f)
                // Front corner cedar posts
                applyStewardCyl(cx - (hw - 0.18f), cz + hd - 0.18f, 0.09f)
                applyStewardCyl(cx + (hw - 0.18f), cz + hd - 0.18f, 0.09f)
                // Compact interior chabudai table, sunken ro hearth & exterior tsukubai stone water basin
                applyStewardAabb(cx - 0.42f, cx + 0.42f, cz - 0.20f, cz + 0.30f)
                applyStewardCyl(cx + 0.56f, cz - 0.14f, 0.16f)
                applyStewardCyl(cx - 1.75f, cz + hd + 0.65f, 0.24f)
            }
        }
        if (SenviaEnterableBuildingInteriors.resolveStewardCollisions(this, sim, prevStewardX, prevStewardZ, stR)) {
            stewardHitAnyWall = true
            totalSolidCollisionsResolved += 1L
        }

        // 3) Mesoamerican Stepped Temple Pyramid (`TROPICAL_JUNGLE_PYRAMID`) — split solid flanks so +Z 12-step staircase is walkable!
        val isJunglePyramid = (activeBiome == GroveBiomeEnvironment.TROPICAL_JUNGLE_PYRAMID)
        val pyrCx = extX * 0.68f
        val pyrCz = extZ * 0.34f
        if (isJunglePyramid) {
            sweepRefX = steward.x; sweepRefZ = steward.z
            // Left, right & rear solid temple tiers leaving the +Z stair corridor [pyrCx - 1.05..+1.05, pyrCz + 1.05..+5.0] open!
            applyStewardAabb(pyrCx - 4.22f, pyrCx - 1.08f, pyrCz - 4.22f, pyrCz + 4.22f)
            applyStewardAabb(pyrCx + 1.08f, pyrCx + 4.22f, pyrCz - 4.22f, pyrCz + 4.22f)
            applyStewardAabb(pyrCx - 1.08f, pyrCx + 1.08f, pyrCz - 4.22f, pyrCz - 1.25f)
        }
        if (GroveWalkableStairsAndPerchedOwl.resolveStairAndBalconyParapets(sim, stR)) {
            stewardHitAnyWall = true
            totalSolidCollisionsResolved += 1L
        }

        // 4) Open-World Corner Timber Framing (wide open N/S/E/W landscape passes for seamless biome traversal!)
        val wallDepth = 0.95f
        val gateHalfW = (min(extX, extZ) * 0.23f).coerceIn(5.0f, 13.5f)
        sweepRefX = steward.x; sweepRefZ = steward.z
        applyStewardAabb(0f, (midX - gateHalfW).coerceAtLeast(1.0f), 0f, wallDepth)
        applyStewardAabb((midX + gateHalfW).coerceAtMost(extX - 1.0f), extX, 0f, wallDepth)
        applyStewardAabb(0f, (midX - gateHalfW).coerceAtLeast(1.0f), extZ - wallDepth, extZ)
        applyStewardAabb((midX + gateHalfW).coerceAtMost(extX - 1.0f), extX, extZ - wallDepth, extZ)
        applyStewardAabb(0f, wallDepth, 0f, (midZ - gateHalfW).coerceAtLeast(1.0f))
        applyStewardAabb(0f, wallDepth, (midZ + gateHalfW).coerceAtMost(extZ - 1.0f), extZ)
        applyStewardAabb(extX - wallDepth, extX, 0f, (midZ - gateHalfW).coerceAtLeast(1.0f))
        applyStewardAabb(extX - wallDepth, extX, (midZ + gateHalfW).coerceAtMost(extZ - 1.0f), extZ)

        // 4B) Sanctuary Salish Shore Coastline & Walkable Timber Pier Dock — active strictly in Salish Seashore biome!
        if (SenviaNoaaBiomeAndWorldManager.activeBiome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW) {
            val shoreZ = extZ - 2.95f
            val dockCx = extX * 0.50f
            val nearBerth = steward.z >= extZ - 1.65f
            val minDockX = dockCx - 1.25f
            val maxDockX = if (nearBerth) (dockCx + 1.95f) else (dockCx + 1.25f)
            val dockEndZ = extZ - 0.08f
            if (steward.z > shoreZ) {
                val onDockCorridor = (steward.x in minDockX..maxDockX) && steward.z <= dockEndZ
                if (!onDockCorridor) {
                    steward.z = shoreZ
                    if (steward.vz > 0f) steward.vz = 0f
                } else {
                    // Elevate Steward cleanly onto the cedar timber pier deck surface above lapping coastal waves
                    val deckY = reg.terrainHeightAt(dockCx, shoreZ) + 0.28f
                    if (steward.y < deckY) steward.y = deckY
                    if (steward.z >= extZ - 1.02f || (nearBerth && steward.x >= dockCx + 0.95f)) {
                        sim.requestBoardSalishBoatFromDock()
                        if (sim.pendingBoardSalishBoatFromDock) {
                            steward.z = min(steward.z, extZ - 1.08f)
                            if (steward.vz > 0f) steward.vz = 0f
                        }
                    }
                }
            }
        }

        // Inner-ring perimeter tree trunks protruding inside the forest margin
        for (pIdx in 0 until 116) {
            if (((pIdx / 4) and 1) != 1) continue
            if (!SenviaNoaaBiomeAndWorldManager.perimeterTreeWorldCoords(pIdx, extX, extZ, perimXZScratch)) continue
            val px = perimXZScratch[0]
            val pz = perimXZScratch[1]
            if (reg.waterDepthAt(px, pz) > 0.35f) continue
            applyStewardCyl(px, pz, 0.22f)
        }

        // 5) Placed 3D CAD `.OBJ` Props & Solid Fauna Rock/Log Shelters
        val props = com.senvia.workspace.cad.SenviaGroveObjStudioBridge.interactiveProps
        for (i in props.indices) {
            val prop = props[i]
            val cp = prop.compiledPhysics
            if (cp != null) {
                val hX = (0.5f * (cp.aabbMaxX - cp.aabbMinX)).coerceIn(0.20f, 3.2f)
                val hZ = (0.5f * (cp.aabbMaxZ - cp.aabbMinZ)).coerceIn(0.20f, 3.2f)
                applyStewardAabb(prop.worldX - hX, prop.worldX + hX, prop.worldZ - hZ, prop.worldZ + hZ)
            } else {
                val pRad = (prop.scaleMeters * 0.36f).coerceIn(0.24f, 2.2f)
                applyStewardCyl(prop.worldX, prop.worldZ, pRad)
            }
        }
        for (i in faunaShelters.indices) {
            val sh = faunaShelters[i]
            if (sh.kind == FaunaShelterKind.FOX_DEN || sh.kind == FaunaShelterKind.HOLLOW_LOG_ROOST) {
                applyStewardCyl(sh.x, sh.z, 0.46f)
            }
        }

        // 6) Stop tap-to-walk target cleanly only when genuinely wedged against a solid wall (allow smooth tangential slides)
        if (stewardHitAnyWall && steward.hasTapTarget) {
            val hSpd = hypot(steward.vx, steward.vz)
            val distT = hypot(steward.targetX - steward.x, steward.targetZ - steward.z)
            if (hSpd < 0.11f || distT < 1.1f) {
                tapWallBlockedSec += dt
                if (tapWallBlockedSec >= 0.68f) {
                    steward.hasTapTarget = false
                    steward.vx = 0f
                    steward.vz = 0f
                    tapWallBlockedSec = 0f
                }
            }
        } else {
            tapWallBlockedSec = (tapWallBlockedSec - dt * 2.0f).coerceAtLeast(0f)
        }

        // 7) Grounded terrestrial fauna vs Library walls, Teahouse walls, Pyramid & 8 Perimeter Forest Walls
        val wxMaxF = extX - 0.85f
        val wzMaxF = extZ - 0.85f
        for (ag in sim.animalGraphs) {
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiome)) continue
            if (ag.species.hasAerodynamicWings && ag.avianFlightState != AvianFlightActivityState.STANDING) continue
            val rA = animalBodyCollisionRadiusM(ag)

            fun applyAnimAabb(minX: Float, maxX: Float, minZ: Float, maxZ: Float) {
                val oldX = ag.rootX
                val oldZ = ag.rootZ
                if (resolveSolidAabb2D(oldX, oldZ, oldX, oldZ, ag.rootVx, ag.rootVz, rA, minX, maxX, minZ, maxZ, wallOutScratch)) {
                    translateAnimalAndSkeletonXZ(ag, wallOutScratch[0] - oldX, wallOutScratch[1] - oldZ, wxMaxF, wzMaxF)
                    ag.rootVx = wallOutScratch[2]
                    ag.rootVz = wallOutScratch[3]
                    totalSolidCollisionsResolved += 1L
                }
            }

            if (lib.presentInSector) {
                val lx = lib.centerX; val lz = lib.centerZ
                val hw = 3.10f; val hd = 2.40f
                applyAnimAabb(lx - hw - 0.06f, lx + hw + 0.06f, lz - hd - 0.08f, lz - hd + 0.44f)
                applyAnimAabb(lx - hw - 0.08f, lx - hw + 0.36f, lz - hd - 0.06f, lz + hd + 0.06f)
                applyAnimAabb(lx + hw - 0.36f, lx + hw + 0.08f, lz - hd - 0.06f, lz + hd + 0.06f)
                applyAnimAabb(lx - hw - 0.06f, lx - 1.05f, lz + hd - 0.36f, lz + hd + 0.08f)
                applyAnimAabb(lx + 1.05f, lx + hw + 0.06f, lz + hd - 0.36f, lz + hd + 0.08f)
            }
            if (tea.presentInSector) {
                val cx = tea.centerX; val cz = tea.centerZ
                val hw = tea.halfW; val hd = tea.halfD
                applyAnimAabb(cx - hw - 0.05f, cx + hw + 0.05f, cz - hd - 0.06f, cz - hd + 0.34f)
                applyAnimAabb(cx - hw - 0.06f, cx - hw + 0.28f, cz - hd - 0.05f, cz + hd - 0.16f)
                applyAnimAabb(cx + hw - 0.28f, cx + hw + 0.06f, cz - hd - 0.05f, cz + hd - 0.16f)
            }
            val oldAX = ag.rootX; val oldAZ = ag.rootZ
            if (SenviaEnterableBuildingInteriors.resolveAnimalCollisions(this, reg, activeBiome, oldAX, oldAZ, ag.rootVx, ag.rootVz, rA, wallOutScratch)) {
                translateAnimalAndSkeletonXZ(ag, wallOutScratch[0] - oldAX, wallOutScratch[1] - oldAZ, wxMaxF, wzMaxF)
                ag.rootVx = wallOutScratch[2]
                ag.rootVz = wallOutScratch[3]
                totalSolidCollisionsResolved += 1L
            }
            if (isJunglePyramid) {
                applyAnimAabb(pyrCx - 4.22f, pyrCx + 4.22f, pyrCz - 4.22f, pyrCz + 4.22f)
                applyAnimAabb(pyrCx - 0.92f, pyrCx + 0.92f, pyrCz + 4.22f, pyrCz + 4.56f)
            }
            applyAnimAabb(0f, midX - gateHalfW, 0f, wallDepth)
            applyAnimAabb(midX + gateHalfW, extX, 0f, wallDepth)
            applyAnimAabb(0f, midX - gateHalfW, extZ - wallDepth, extZ)
            applyAnimAabb(midX + gateHalfW, extX, extZ - wallDepth, extZ)
            applyAnimAabb(0f, wallDepth, 0f, midZ - gateHalfW)
            applyAnimAabb(0f, wallDepth, midZ + gateHalfW, extZ)
            applyAnimAabb(extX - wallDepth, extX, 0f, midZ - gateHalfW)
            applyAnimAabb(extX - wallDepth, extX, midZ + gateHalfW, extZ)
        }

        // 8) Keep Steward vertically grounded on Pavilion, Library, Teahouse, Buildings, Modeled Stairs & Elevated Decks
        if (!steward.isSittingForTea) {
            val baseStructY = computeWalkableStructureFloorY(sim, steward.x, steward.z)
            steward.y = GroveWalkableStairsAndPerchedOwl.resolveUnifiedWalkableElevationAt(
                sim = sim,
                wx = steward.x,
                wz = steward.z,
                currentY = steward.y,
                baseStructY = baseStructY,
            )
        }
    }

    fun translateAnimalAndSkeletonXZ(
        ag: AnimalStructuralGraph,
        dx: Float,
        dz: Float,
        wxMax: Float,
        wzMax: Float,
    ) {
        val oldX = ag.rootX
        val oldZ = ag.rootZ
        ag.rootX = (ag.rootX + dx).coerceIn(0.95f, wxMax)
        ag.rootZ = (ag.rootZ + dz).coerceIn(0.95f, wzMax)
        val effDx = ag.rootX - oldX
        val effDz = ag.rootZ - oldZ
        for (b in ag.bones) {
            b.startX += effDx
            b.startZ += effDz
            b.endX += effDx
            b.endZ += effDz
        }
        if (ag.species.speciesId.contains("eunectes") || ag.species.speciesId.contains("thamnophis")) {
            SerpentArcLengthTrailSolver.translateSerpentTrail(ag, effDx, effDz)
        }
    }

    /**
     * Renders all 28 trifoliate green Clover mats with white & rose-pink Trifolium blossom heads on the meadow floor.
     */
    fun drawCloverFlowerPatches(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        season: GroveSeason,
        simTimeSec: Float,
        cameraZoom: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (season == GroveSeason.WINTER_DORMANCY) return
        fillPaint.shader = null
        fillPaint.colorFilter = null
        linePaint.style = Paint.Style.STROKE

        for (cp in cloverPatches) {
            val gy = reg.terrainHeightAt(cp.x, cp.z) + 0.025f
            projector(cp.x, gy, cp.z, pBase)
            if (pBase[3] <= 0f) continue
            val sc = pBase[2].coerceIn(0.08f, 12.0f)
            val patchRadPx = (cp.radiusM * 32f * d * sc).coerceIn(2.0f * d, 92f * d)
            if (patchRadPx < 2.2f * d) continue

            val bioScale = (0.45f + 0.55f * cp.edibleBiomass).coerceIn(0.45f, 1.0f)
            val effRadPx = patchRadPx * bioScale

            // Soft low emerald clover mat base cushion
            fillPaint.color = 0x8C3E7B3B.toInt()
            canvas.drawOval(
                pBase[0] - effRadPx,
                pBase[1] - effRadPx * 0.52f,
                pBase[0] + effRadPx,
                pBase[1] + effRadPx * 0.52f,
                fillPaint,
            )

            // Trifoliate 3-leaflet shamrock clusters when close enough to resolve
            val cloverLod = GroveObjectProcessPipeline.classifyDistanceLod(pBase[3], cameraZoom)
            val leafClusters = when (cloverLod) {
                GroveDistanceLodTier.NEAR_HERO -> if (effRadPx >= 14f * d) 8 else 4
                GroveDistanceLodTier.MID_DETAIL -> 4
                else -> 0
            }
            val leafR = (effRadPx * 0.16f).coerceIn(1.3f * d, 6.2f * d)
            for (k in 0 until leafClusters) {
                val ang = cp.seedAngleRad + k * 2.39996f
                val rr = effRadPx * (0.25f + 0.58f * ((k + 1).toFloat() / leafClusters.toFloat()))
                val lx = pBase[0] + cos(ang) * rr
                val ly = pBase[1] + sin(ang) * rr * 0.52f
                fillPaint.color = if (k % 2 == 0) 0xDD4E9A47.toInt() else 0xDD3F833B.toInt()
                if (cloverLod == GroveDistanceLodTier.NEAR_HERO && effRadPx >= 10f * d) {
                    for (t in 0..2) {
                        val ta = ang + t * 2.094f
                        canvas.drawCircle(lx + cos(ta) * leafR * 0.58f, ly + sin(ta) * leafR * 0.45f, leafR * 0.56f, fillPaint)
                    }
                } else {
                    canvas.drawCircle(lx, ly, leafR * 0.85f, fillPaint)
                }
            }

            // White (Trifolium repens) & Rose-Pink (Trifolium pratense) pom-pom clover blossoms!
            val activeBlossoms = max(1, (cp.flowerCount * cp.edibleBiomass).toInt())
            val swayPx = sin(simTimeSec * 2.2f + cp.patchIndex) * 1.1f * d * sc + cp.nibbleRustle * 2.4f * d
            val headR = (0.022f * 32f * d * sc).coerceIn(1.3f * d, 5.4f * d)
            for (f in 0 until activeBlossoms) {
                val fang = cp.seedAngleRad + 0.65f + f * 2.39996f
                val fr = effRadPx * (0.18f + 0.62f * ((f * 3 + 1) % (activeBlossoms + 1)).toFloat() / (activeBlossoms + 1).toFloat())
                val fx = pBase[0] + cos(fang) * fr + swayPx
                val fy = pBase[1] + sin(fang) * fr * 0.50f - headR * 0.85f

                // Slender green flower stem
                if (effRadPx >= 8f * d) {
                    linePaint.color = 0xCC4B8B42.toInt()
                    linePaint.strokeWidth = max(0.7f, 0.75f * d)
                    canvas.drawLine(fx - swayPx * 0.6f, fy + headR * 1.25f, fx, fy, linePaint)
                }
                // Lower floret base + bright upper blossom crown
                fillPaint.color = if (cp.pinkBlossomVariety) 0xFFE580A8.toInt() else 0xFFE3DFCF.toInt()
                canvas.drawOval(fx - headR, fy - headR * 0.75f, fx + headR, fy + headR * 0.95f, fillPaint)
                fillPaint.color = if (cp.pinkBlossomVariety) 0xFFFAD0E2.toInt() else 0xFFFFFDF7.toInt()
                canvas.drawCircle(fx, fy - headR * 0.22f, headR * 0.74f, fillPaint)
                if (cameraZoom * sc >= 1.8f && headR >= 2.6f * d) {
                    fillPaint.color = if (cp.pinkBlossomVariety) 0xFFFFF0F6.toInt() else 0xFFF6E7A8.toInt()
                    canvas.drawCircle(fx, fy - headR * 0.30f, headR * 0.30f, fillPaint)
                }
            }
        }
    }

    /**
     * Renders a single 3D depth-sorted Woodland Bush mound (woody basal stems, layered shaded/mid/sunlit foliage lobes,
     * blossoms/berries, and dynamic wind + animal-hiding rustle sway).
     */
    /**
     * World-Anchored 3D Phyllotactic Grown Shrub (`drawSingleWoodlandBush`):
     * Replaces camera-rotating 2D screen ovals with deterministic world-space 3D basal stems +
     * golden-angle (`137.508 deg`) 3D faceted foliage domes grown in fixed `(wx, wy, wz)` coordinates!
     * Orbiting or walking around the bush reveals genuine 3D parallax with zero billboard rotation.
     */
    fun drawSingleWoodlandBush(
        canvas: Canvas,
        reg: GroveFieldRegistry,
        bush: WoodlandBushEntity,
        solar: SolarTraversalTracker,
        season: GroveSeason,
        fogAlpha: Int,
        simTimeSec: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val gy = reg.terrainHeightAt(bush.x, bush.z)
        val swayWorldX = bush.pushLeanX + sin(simTimeSec * 1.7f + bush.seedPhase) * 0.020f +
            sin(bush.rustlePhaseRad) * 0.055f * bush.rustleAmplitude
        val swayWorldZ = bush.pushLeanZ + cos(bush.rustlePhaseRad * 0.85f) * 0.048f * bush.rustleAmplitude

        projector(bush.x, gy, bush.z, pBase)
        if (pBase[3] <= 0.15f) return
        val sc = pBase[2].coerceIn(0.08f, 14.0f)
        val approxRadPx = bush.crownRadiusM * 32f * d * sc
        // Physical dimension viewing gate: cull sub-pixel objects below physical angular resolution
        if (bush.crownRadiusM < 0.05f || approxRadPx < 1.8f * d) return

        val winterThin = (season == GroveSeason.WINTER_DORMANCY)
        val sp = bush.species
        val alpha = (248 - (fogAlpha * 0.42f).toInt()).coerceIn(135, 252)
        val sunX = solar.sunDirX
        val sunY = solar.sunDirY.coerceAtLeast(0.18f)
        val sunZ = solar.sunDirZ

        val baseCol = GroveSoftRadiometricPipeline.softenReflectedMaterialArgb(
            if (season == GroveSeason.AUTUMN_ABSCISSION && sp != WoodlandBushSpecies.SALAL_SHRUB) {
                0xFF9C4D2B.toInt()
            } else {
                sp.midFoliageArgb
            },
            lightIntensity01 = 0.90f,
            desat01 = 0.24f,
        )
        val tipCol = GroveSoftRadiometricPipeline.softenReflectedMaterialArgb(
            if (season == GroveSeason.AUTUMN_ABSCISSION && sp != WoodlandBushSpecies.SALAL_SHRUB) {
                0xFFC46D34.toInt()
            } else {
                sp.sunlitFoliageArgb
            },
            lightIntensity01 = 0.94f,
            desat01 = 0.22f,
        )

        fillPaint.shader = null
        fillPaint.colorFilter = null

        // 1) World-anchored 3D root-collar ground humus/moss blend ring
        GrovePiTessellationMath.beginTriangleBatch()
        val collarSides = 6
        val collarR = bush.crownRadiusM * 0.72f
        val collarSoilCol = Color.argb(148, 34, 48, 30)
        for (s in 0 until collarSides) {
            val a0 = bush.seedPhase + s * (2.0f * Math.PI.toFloat() / collarSides.toFloat())
            val a1 = bush.seedPhase + (s + 1) * (2.0f * Math.PI.toFloat() / collarSides.toFloat())
            val x0 = bush.x + cos(a0) * collarR; val z0 = bush.z + sin(a0) * collarR
            val x1 = bush.x + cos(a1) * collarR; val z1 = bush.z + sin(a1) * collarR
            projector(x0, reg.terrainHeightAt(x0, z0) + 0.008f, z0, pTop)
            val x0s = pTop[0]; val y0s = pTop[1]; val d0s = pTop[3]
            projector(x1, reg.terrainHeightAt(x1, z1) + 0.008f, z1, pTop)
            if (d0s > 0.1f && pTop[3] > 0.1f) {
                GrovePiTessellationMath.pushDepthSortedTriangle(
                    pBase[0], pBase[1], collarSoilCol,
                    x0s, y0s, 0x181B2818,
                    pTop[0], pTop[1], 0x181B2818,
                    (pBase[3] + d0s + pTop[3]) / 3f + 0.12f,
                )
            }
        }

        // 2) Multi-Stem Arching Woody Canes + Forked Sub-Twigs + Natural Flat Leafy Sprigs (continuous smoothstep LOD!)
        val bushLod = GroveObjectProcessPipeline.classifyDistanceLod(pBase[3], 1.0f)
        val bushLodBlend = GroveObjectProcessPipeline.evaluateContinuousLod(pBase[3], 1.0f)
        val stemCount = 11
        val activeStemCount = when {
            bushLodBlend.nearHero01 > 0.02f || bushLod == GroveDistanceLodTier.NEAR_HERO -> stemCount
            bushLodBlend.midDetail01 > 0.02f || bushLod == GroveDistanceLodTier.MID_DETAIL -> 6
            else -> 3
        }
        val goldenAng = 2.3999631f
        val rScale = if (winterThin) 0.68f else 1.0f
        val pC = FloatArray(4)
        val pFork = FloatArray(4)
        val pV0 = FloatArray(4)
        val pV1 = FloatArray(4)

        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        for (k in 0 until activeStemCount) {
            val stemFade = when {
                k < 3 -> 1.0f
                k < 6 -> bushLodBlend.midDetail01.coerceIn(0.0f, 1.0f)
                else -> bushLodBlend.nearHero01.coerceIn(0.0f, 1.0f)
            }
            val stemAlpha = (alpha * stemFade).toInt().coerceIn(0, 252)
            if (stemAlpha < 12) continue
            val frac = (k + 0.5f) / (activeStemCount + 0.3f)
            val phi = bush.seedPhase + k * goldenAng
            val radialM = bush.crownRadiusM * (0.28f + 0.78f * sqrt(frac))
            val elevM = bush.heightM * (0.28f + 0.58f * (1.0f - 0.52f * frac))
            val cxW = bush.x + cos(phi) * radialM + swayWorldX * (0.4f + 0.6f * (1f - frac))
            val cyW = gy + elevM
            val czW = bush.z + sin(phi) * radialM + swayWorldZ * (0.4f + 0.6f * (1f - frac))

            // Draw arching woody stem + lateral forked twiglet in world space
            val midX = bush.x + cos(phi - 0.14f) * (radialM * 0.52f)
            val midY = gy + elevM * 0.54f
            val midZ = bush.z + sin(phi - 0.14f) * (radialM * 0.52f)
            projector(midX, midY, midZ, pFork)
            projector(cxW, cyW, czW, pC)
            if (pFork[3] > 0.12f && pC[3] > 0.12f) {
                val twigAlpha = (0xE2 * stemFade).toInt().coerceIn(0, 230)
                linePaint.color = (twigAlpha shl 24) or 0x00503A29
                linePaint.strokeWidth = max(1.0f, 0.026f * 32f * d * pC[2].coerceAtMost(2.4f) * (0.55f + 0.45f * stemFade))
                canvas.drawLine(pBase[0], pBase[1], pFork[0], pFork[1], linePaint)
                canvas.drawLine(pFork[0], pFork[1], pC[0], pC[1], linePaint)
            }

            // 3 natural radiating lanceolate leaf blades per twig node instead of a tall conical egg cap!
            val leafLen = bush.crownRadiusM * (0.19f + 0.06f * (k % 3)) * rScale * (0.65f + 0.35f * stemFade)
            val leafHalfW = leafLen * 0.44f
            for (lf in 0..2) {
                val la = phi + lf * 2.094f + (lf - 1) * 0.28f
                val lDirX = cos(la)
                val lDirZ = sin(la)
                val perpX = -lDirZ
                val perpZ = lDirX
                val tipX = cxW + lDirX * leafLen
                val tipY = cyW + leafLen * (0.14f + 0.12f * (lf % 2))
                val tipZ = czW + lDirZ * leafLen
                val mX = cxW + lDirX * (leafLen * 0.42f)
                val mY = cyW + leafLen * 0.10f
                val mZ = czW + lDirZ * (leafLen * 0.42f)

                projector(cxW, cyW, czW, pC)
                projector(mX + perpX * leafHalfW, mY, mZ + perpZ * leafHalfW, pV0)
                projector(tipX, tipY, tipZ, pV1)
                if (pC[3] > 0.12f && pV0[3] > 0.12f && pV1[3] > 0.12f) {
                    val ndotl = (lDirX * sunX * 0.6f + 0.72f * sunY + lDirZ * sunZ * 0.6f).coerceIn(-0.2f, 1.0f)
                    val shade = (0.58f + 0.48f * ndotl.coerceAtLeast(0f)).coerceIn(0.46f, 1.15f)
                    val leafBaseCol = if (((k + lf) % 3) == 0) tipCol else baseCol
                    val tipColLit = GrovePiTessellationMath.scaleColorRgb(tipCol, (shade * 1.08f).coerceAtMost(1.22f), stemAlpha)
                    val midColLit = GrovePiTessellationMath.scaleColorRgb(leafBaseCol, shade, stemAlpha)
                    GrovePiTessellationMath.pushDepthSortedTriangle(
                        pC[0], pC[1], midColLit,
                        pV0[0], pV0[1], midColLit,
                        pV1[0], pV1[1], tipColLit,
                        (pC[3] + pV0[3] + pV1[3]) / 3.0f,
                    )
                    projector(mX - perpX * leafHalfW, mY, mZ - perpZ * leafHalfW, pV0)
                    if (pV0[3] > 0.12f) {
                        GrovePiTessellationMath.pushDepthSortedTriangle(
                            pC[0], pC[1], midColLit,
                            pV1[0], pV1[1], tipColLit,
                            pV0[0], pV0[1], midColLit,
                            (pC[3] + pV0[3] + pV1[3]) / 3.0f,
                        )
                    }
                }
            }
        }
        linePaint.strokeCap = Paint.Cap.BUTT
        GrovePiTessellationMath.flushDepthSortedTriangleBatch(
            canvas = canvas,
            fillPaint = fillPaint,
            drawWireEdges = false,
            wireColor = 0,
            wireWidthPx = 0f,
            linePaint = linePaint,
        )
    }

    /**
     * Renders active 3D collision & foraging contact effects (fluttering bush leaves, clover petals, dust puffs, water droplets).
     */
    fun drawCollisionContactEffects(
        canvas: Canvas,
        fogR: Int,
        fogG: Int,
        fogB: Int,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (activeParticleCount <= 0) return
        fillPaint.shader = null
        fillPaint.colorFilter = null

        for (p in particles) {
            if (!p.active) continue
            projector(p.x, p.y, p.z, pBase)
            if (pBase[3] <= 0.15f) continue
            if (GroveSceneDepthBuffer.isOccluded(pBase[0], pBase[1], pBase[3], 0.08f)) continue
            val sc = pBase[2].coerceIn(0.10f, 10.0f)
            val lifeFrac = (1.0f - p.ageSec / p.maxAgeSec.coerceAtLeast(0.1f)).coerceIn(0f, 1f)
            val alpha = (lifeFrac * 225f).toInt().coerceIn(12, 230)
            val rgb = p.argb and 0x00FFFFFF

            when (p.kind) {
                ContactEffectKind.BUSH_LEAF_RUSTLE, ContactEffectKind.CLOVER_PETAL_MOTE -> {
                    val rPx = (p.radiusM * 32f * d * sc).coerceIn(1.5f * d, 7.5f * d)
                    val spin = p.ageSec * 9.0f + p.x * 3.0f
                    val dx = cos(spin) * rPx
                    val dy = sin(spin) * rPx * 0.65f
                    fillPaint.color = rgb or (alpha shl 24)
                    canvas.drawOval(pBase[0] - abs(dx) - 1f, pBase[1] - abs(dy) - 1f, pBase[0] + abs(dx) + 1f, pBase[1] + abs(dy) + 1f, fillPaint)
                }
                ContactEffectKind.IMPACT_DUST_PUFF -> {
                    val grow = 1.0f + (1.0f - lifeFrac) * 1.85f
                    val rPx = (p.radiusM * grow * 32f * d * sc).coerceIn(2.2f * d, 14.0f * d)
                    val puffAlpha = (lifeFrac * 115f).toInt().coerceIn(8, 120)
                    fillPaint.color = Color.argb(puffAlpha, (158 + fogR) / 2, (148 + fogG) / 2, (132 + fogB) / 2)
                    canvas.drawCircle(pBase[0], pBase[1], rPx, fillPaint)
                }
                ContactEffectKind.WATER_SPLASH_DROP -> {
                    val rPx = (p.radiusM * 32f * d * sc).coerceIn(1.4f * d, 5.2f * d)
                    fillPaint.color = Color.argb(alpha, 175, 244, 255)
                    canvas.drawCircle(pBase[0], pBase[1], rPx, fillPaint)
                    linePaint.color = Color.argb((alpha * 0.65f).toInt(), 225, 252, 255)
                    linePaint.strokeWidth = max(0.8f, 0.9f * d)
                    canvas.drawLine(pBase[0], pBase[1], pBase[0] - p.vx * 1.4f * d, pBase[1] + p.vy * 1.1f * d, linePaint)
                }
            }
        }
    }
}

/**
 * Steward Awareness, Small-Animal Hiding, Natural Bunny Stillness/Clover-Grazing,
 * and Universal Resting & Sitting Kinematics Controller (`Deer` bedded sit, `Fox` upright haunch sit,
 * `Bunny` still/clover-nibble/bush-hide, `Turtle` shell-tuck/clover-forage/pond-bask, `Birds` perch-rest, `Serpent` coil-bask).
 */
class GroveWildlifeBehaviorAndPostureController {
    val states = HashMap<String, AnimalPostureState>()

    fun stateFor(animalId: String): AnimalPostureState =
        states.getOrPut(animalId) {
            val hash = abs(animalId.hashCode() % 100) / 100.0f
            AnimalPostureState().apply {
                modeTimerSec = hash * 3.5f
                modeDurationSec = 5.5f + hash * 6.0f
                hopPauseTimerSec = 1.4f + hash * 2.2f
            }
        }

    /**
     * Pre-kinematics behavioral director: senses Steward proximity & approach speed, assigns hiding cover
     * for small animals, schedules natural clover-foraging & still bouts for Bunnies, and schedules peaceful
     * sitting / resting bouts across Deer, Fox, Turtle, Birds, and Serpent.
     */
    fun preStepStewardAwarenessAndSchedule(
        animals: List<AnimalStructuralGraph>,
        steward: StewardTraversalState,
        flora: GroveCollisionAndEffectsEngine,
        reg: GroveFieldRegistry,
        simTimeSec: Float,
        dt: Float,
        isNight: Boolean = false,
        isRaining: Boolean = false,
        isSnowing: Boolean = false,
        ambientTempC: Float = 16.0f,
        hostSim: SanctuaryGroveSimulation? = null,
    ) {
        SanctuaryPondFrogSystem.publishPredators(animals)
        val stSpeed = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
        val wxMax = reg.worldExtentX() - 1.2f
        val wzMax = reg.worldExtentZ() - 1.2f
        val inclementWeather = isRaining || isSnowing || GroveStormWindAndRainEngine.stormIntensity01 > 0.32f
        val heavyWeather = inclementWeather || GroveStormWindAndRainEngine.stormIntensity01 > 0.48f

        val activeBiomeBehav = SenviaNoaaBiomeAndWorldManager.activeBiome
        // Locate live biome-active predators, adults, otters & alarming squirrels for coupled interspecies ethology!
        val liveFox = animals.firstOrNull {
            (it.species.speciesId.contains("vulpes") || it.species.speciesId.contains("lycalopex")) &&
                GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val livePuma = animals.firstOrNull {
            it.species.speciesId.contains("puma") && GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val liveBunny = animals.firstOrNull {
            (it.species.speciesId.contains("sylvilagus") || it.species.speciesId.contains("lepus")) &&
                GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val liveAdultDoe = animals.firstOrNull {
            (it.species.speciesId.contains("odocoileus") || it.species.speciesId.contains("cervus") || it.species.speciesId.contains("lama")) &&
                it.maturityAge >= 0.85f &&
                GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val liveFawn = animals.firstOrNull {
            (it.species.speciesId.contains("odocoileus") || it.species.speciesId.contains("cervus") || it.species.speciesId.contains("lama")) &&
                it.maturityAge < 0.80f &&
                GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val activeSimLos = hostSim ?: if (GroveSimulationHub.simulationInitialized) GroveSimulationHub.simulation else null
        val losBoulders = activeSimLos?.volumetricCycle?.basaltBoulders ?: emptyList()
        val losLib = activeSimLos?.stoneGroveLibrary
        val losTea = activeSimLos?.kyotoTeahouse
        val liveAnaconda = animals.firstOrNull {
            it.species.speciesId.contains("eunectes") && GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val liveHeron = animals.firstOrNull {
            it.species.speciesId.contains("ardea") && GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val liveOtter = animals.firstOrNull {
            it.species.speciesId.contains("lontra") && GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val alarmingSquirrel = animals.firstOrNull {
            it.species.speciesId.contains("tamiasciurus") &&
                (it.activeTaskStage == "SQUIRREL_CLIMB_TREE" || it.activeTaskStage == "SQUIRREL_FOX_CHATTER") &&
                GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeBiomeBehav)
        }
        val foxBunnyChaseWindow = !isNight && !inclementWeather && (((simTimeSec / 18.0f).toInt() % 8) == 1)

        for (idx in animals.indices) {
            val ag = animals[idx]
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomeBehav)) {
                ag.activeBehavior = AnimalBehaviorId.REST
                ag.activeTaskStage = "BIOME_INACTIVE"
                ag.activeTargetX = ag.rootX
                ag.activeTargetZ = ag.rootZ
                continue
            }
            val st = stateFor(ag.animalId)
            val sp = ag.species.speciesId
            val dxS = steward.x - ag.rootX
            val dzS = steward.z - ag.rootZ
            val distS = sqrt(dxS * dxS + dzS * dzS)
            st.stewardDistM = distS
            st.modeTimerSec += dt
            st.chewPhaseRad += dt * 7.8f

            val isBunny = sp.contains("sylvilagus") || sp.contains("lepus")
            val isTurtle = sp.contains("actinemys") || sp.contains("gopherus")
            val isSerpent = sp.contains("thamnophis")
            val isAnaconda = sp.contains("eunectes")
            val isFox = sp.contains("vulpes") || sp.contains("lycalopex")
            val isPuma = sp.contains("puma")
            val isDeer = sp.contains("odocoileus") || sp.contains("cervus") || sp.contains("lama")
            val isSquirrel = sp.contains("tamiasciurus")
            val isOtter = sp.contains("lontra")
            val isCoati = sp.contains("nasua")
            val isBird = ag.species.hasAerodynamicWings

            var nearestSame: AnimalStructuralGraph? = null
            var nearestSameDist = 99f
            var nearestOther: AnimalStructuralGraph? = null
            var nearestOtherDist = 99f
            for (j in animals.indices) {
                if (j == idx) continue
                val other = animals[j]
                if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(other, activeBiomeBehav)) continue
                if (other.airborneAltitudeM > 3.5f && !isBird) continue
                val od = hypot(other.rootX - ag.rootX, other.rootZ - ag.rootZ)
                if (other.species.speciesId == sp) {
                    if (od < nearestSameDist) {
                        nearestSameDist = od
                        nearestSame = other
                    }
                } else {
                    if (od < nearestOtherDist) {
                        nearestOtherDist = od
                        nearestOther = other
                    }
                }
            }
            st.weatherShelterActive = heavyWeather
            val minNeighborDist = min(nearestSameDist, nearestOtherDist)
            st.interspeciesAlert01 = ((6.0f - min(distS, nearestOtherDist)).coerceAtLeast(0f) / 6.0f).coerceIn(0f, 1f)
            st.interactionActiveSec = (st.interactionActiveSec - dt).coerceAtLeast(0f)

            // Resolve explicit Same-Species & Interspecies Communication Partner + Reciprocal Gaze/Response!
            val activePartner: AnimalStructuralGraph? = when {
                nearestOther != null && nearestOtherDist <= 6.2f && (nearestSame == null || nearestOtherDist < nearestSameDist * 0.85f) -> nearestOther
                nearestSame != null && nearestSameDist <= 9.2f -> nearestSame
                nearestOther != null && nearestOtherDist <= 8.2f -> nearestOther
                else -> null
            }
            if (activePartner != null) {
                val sameSp = activePartner.species.speciesId == sp
                val otherSp = activePartner.species.speciesId
                val partnerIsPred = otherSp.contains("vulpes") || otherSp.contains("puma") || otherSp.contains("eunectes")
                val selfIsPred = isFox || isPuma || isAnaconda
                val verb = when {
                    sameSp && isDeer -> "soft contact bleat with"
                    sameSp && isBunny -> "nose-greeting"
                    sameSp && isFox -> "play-bowing to"
                    sameSp && isBird -> "duet-calling with"
                    sameSp && isTurtle -> "basking beside"
                    sameSp -> "communicating with"
                    selfIsPred && !partnerIsPred -> "stalking"
                    !selfIsPred && partnerIsPred -> "alarm-watching"
                    selfIsPred && partnerIsPred -> "territorial standoff with"
                    isBird -> "canopy-alerting"
                    else -> "sharing clearing with"
                }
                st.interactionPartnerId = activePartner.animalId
                st.interactionPartnerName = activePartner.displayName
                st.interactionPartnerX = activePartner.rootX
                st.interactionPartnerY = activePartner.rootY + activePartner.airborneAltitudeM
                st.interactionPartnerZ = activePartner.rootZ
                st.isSameSpeciesInteraction = sameSp
                st.interactionVerb = verb
                st.interactionActiveSec = 2.6f
                st.hasGazeTarget = true
                st.gazeTargetX = activePartner.rootX
                st.gazeTargetZ = activePartner.rootZ

                // Trigger reciprocal partner gaze & reaction so BOTH animals actively converse/respond!
                val partnerSt = stateFor(activePartner.animalId)
                if (partnerSt.interactionActiveSec <= 0.4f) {
                    partnerSt.interactionPartnerId = ag.animalId
                    partnerSt.interactionPartnerName = ag.displayName
                    partnerSt.interactionPartnerX = ag.rootX
                    partnerSt.interactionPartnerY = ag.rootY + ag.airborneAltitudeM
                    partnerSt.interactionPartnerZ = ag.rootZ
                    partnerSt.isSameSpeciesInteraction = sameSp
                    partnerSt.interactionVerb = when {
                        sameSp -> "answering"
                        selfIsPred && !partnerIsPred -> "yielding trail to"
                        !selfIsPred && partnerIsPred -> "watching"
                        else -> "acknowledging"
                    }
                    partnerSt.interactionActiveSec = 2.2f
                    partnerSt.hasGazeTarget = true
                    partnerSt.gazeTargetX = ag.rootX
                    partnerSt.gazeTargetZ = ag.rootZ
                }
                if (minNeighborDist < 5.2f && ((simTimeSec * 0.5f).toInt() % animals.size.coerceAtLeast(1)) == idx) {
                    val tag = if (sameSp) "Same-species" else "Interspecies"
                    GroveBiomesFlocksAndJungle.lastInteractionNotice =
                        "$tag: ${ag.displayName} → ${activePartner.displayName} ($verb)"
                }
            } else if (distS <= 6.2f) {
                st.hasGazeTarget = true
                st.gazeTargetX = steward.x
                st.gazeTargetZ = steward.z
                st.interactionPartnerId = "steward"
                st.interactionPartnerName = "Steward"
                st.interactionPartnerX = steward.x
                st.interactionPartnerY = steward.y + 1.2f
                st.interactionPartnerZ = steward.z
                st.isSameSpeciesInteraction = false
                st.interactionVerb = if (isFox || isDeer) "curiously watching" else "yielding space to"
                st.interactionActiveSec = 1.6f
            } else {
                st.hasGazeTarget = false
                if (st.interactionActiveSec <= 0f) {
                    st.interactionPartnerName = ""
                    st.interactionVerb = ""
                }
            }

            // Realistic calm encounters: animals only startle if Steward approaches closely at brisk speed!
            val hideTriggerDist = (2.1f + stSpeed * 1.15f).coerceIn(2.1f, 4.5f)
            val calmReleaseDist = hideTriggerDist + 1.35f

            // Joyful same-species playful social interactions (Squirrels, Foxes, Deer/Guanacos, Rabbits/Hares, Otters, Coatis, Puma Cub!)
            val isPlayfulSocial = isSquirrel || isFox || isDeer || isBunny || isOtter || isCoati || (isPuma && ag.maturityAge < 0.80f)
            if (!isNight && !inclementWeather && activePartner != null && activePartner.species.speciesId == sp && isPlayfulSocial && nearestSameDist in 0.9f..7.2f) {
                val playCycle = ((simTimeSec * 0.065f + idx * 1.3f).toInt()) % 5
                if (playCycle == 0 && (distS > 2.3f || stSpeed < 0.78f)) {
                    val orbitAng = simTimeSec * (if (isSquirrel || isOtter) 1.55f else if (isBunny) 1.30f else 0.92f) + idx * 2.1f
                    val playR = if (isSquirrel || isBunny) 1.05f else if (isOtter || isCoati) 1.45f else 1.85f
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    st.interactionVerb = when {
                        isSquirrel -> "play-chasing"
                        isOtter -> "water-tumbling with"
                        isBunny -> "binky-hopping with"
                        isCoati -> "forage-romping with"
                        isPuma -> "play-stalking"
                        isFox -> "play-bounding with"
                        else -> "nuzzling & trotting with"
                    }
                    ag.activeBehavior = if (isOtter && reg.waterDepthAt(ag.rootX, ag.rootZ) > 0.04f) AnimalBehaviorId.SWIM_CROSS else AnimalBehaviorId.WALK_EXPLORE
                    ag.activeTaskStage = when {
                        isSquirrel -> "SQUIRREL_PLAY_CHASE"
                        isOtter -> "OTTER_WATER_PLAY"
                        isBunny -> "RABBIT_PLAY_BINKY"
                        isCoati -> "COATI_PLAY_ROMP"
                        isPuma -> "PUMA_CUB_PLAY"
                        isFox -> "FOX_PLAY_BOUND"
                        else -> "SOCIAL_PLAY"
                    }
                    ag.activeTargetX = (activePartner.rootX + cos(orbitAng) * playR).coerceIn(1.5f, wxMax)
                    ag.activeTargetZ = (activePartner.rootZ + sin(orbitAng) * playR).coerceIn(1.5f, wzMax)
                    if (distS in 2.4f..6.4f && stSpeed < 0.72f) {
                        SanctuaryStewardshipQuestEngine.recordCalmWildlifeObservation(sp, ag.displayName, activeBiomeBehav.title, true)
                    }
                    continue
                }
            }

            // Quiet Sierra-style naturalist observation recording when Steward watches calm wildlife without startling them
            if (distS in 2.4f..6.2f && stSpeed < 0.72f && st.mode != AnimalPostureMode.HIDE_IN_BUSH && st.mode != AnimalPostureMode.HIDE_SHELL_TUCK) {
                SanctuaryStewardshipQuestEngine.recordCalmWildlifeObservation(sp, ag.displayName, activeBiomeBehav.title, false)
            }
            if ((sp.contains("strix_varia") || sp.contains("tyto_alba")) && (isNight || ag.avianFlightState == AvianFlightActivityState.PERCHED)) {
                GroveSoundSynthesizer.triggerBarredOwlHoot(
                    distM = distS,
                    treeX = ag.rootX,
                    treeY = ag.rootY,
                    treeZ = ag.rootZ,
                    isBarnOwl = sp.contains("tyto_alba"),
                )
            }
            GroveFaunaLineOfSightAndEthology.stepInterspeciesLosCue(
                ag = ag,
                st = st,
                steward = steward,
                stSpeed = stSpeed,
                prey = liveBunny,
                predator = liveFox ?: livePuma,
                fawn = liveFawn,
                reg = reg,
                flora = flora,
                dt = dt,
            )

            // 0A) DOUGLAS SQUIRREL & WHITE-NOSED COATI: Predator proximity pause/chatter, real 3D tree-trunk climbing, & calm foraging!
            if (isSquirrel || isCoati) {
                if (isNight || inclementWeather) {
                    st.mode = AnimalPostureMode.BED_DOWN_REST
                    ag.activeBehavior = AnimalBehaviorId.REST
                    ag.activeTaskStage = if (isSquirrel) "SQUIRREL_DREY_SLEEP" else "COATI_CANOPY_REST"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                    continue
                }
                // Detect nearest active predator (any Fox, Kit Fox, Culpeo Fox, Puma, Anaconda, or Heron)
                var nearestPred: AnimalStructuralGraph? = null
                var nearestPredDist = 99f
                for (pCand in animals) {
                    if (pCand === ag) continue
                    val pSp = pCand.species.speciesId
                    if (!(pSp.contains("vulpes") || pSp.contains("lycalopex") || pSp.contains("puma") || pSp.contains("eunectes"))) continue
                    if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(pCand, activeBiomeBehav)) continue
                    val pd = hypot(pCand.rootX - ag.rootX, pCand.rootZ - ag.rootZ)
                    if (pd < nearestPredDist) {
                        nearestPredDist = pd
                        nearestPred = pCand
                    }
                }
                // Tree-escape & alarm chatter when Fox/Predator approaches!
                if (isSquirrel && nearestPred != null && (nearestPredDist < 4.5f || (ag.airborneAltitudeM > 0.35f && nearestPredDist < 6.8f))) {
                    val trees = activeSimLos?.treeEntities ?: emptyList()
                    var bestTreeX = ag.rootX
                    var bestTreeZ = ag.rootZ
                    var bestTreeD = 999f
                    for (tr in trees) {
                        val td = hypot(tr.baseX - ag.rootX, tr.baseZ - ag.rootZ)
                        if (td < bestTreeD) {
                            bestTreeD = td
                            bestTreeX = tr.baseX
                            bestTreeZ = tr.baseZ
                        }
                    }
                    val climbH = reg.terrainHeightAt(bestTreeX, bestTreeZ) + 2.55f + (idx % 3) * 0.58f
                    ag.perchTargetY = climbH
                    st.mode = AnimalPostureMode.STAND_STILL_ALERT
                    st.hasGazeTarget = true
                    st.gazeTargetX = nearestPred.rootX
                    st.gazeTargetZ = nearestPred.rootZ
                    st.interactionPartnerId = nearestPred.animalId
                    st.interactionPartnerName = nearestPred.displayName
                    st.interactionVerb = "chattering from tree at"
                    st.interactionActiveSec = 3.0f
                    ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                    ag.activeTaskStage = "SQUIRREL_CLIMB_TREE"
                    ag.activeTargetX = (bestTreeX + 0.24f).coerceIn(1.2f, wxMax)
                    ag.activeTargetZ = (bestTreeZ + 0.16f).coerceIn(1.2f, wzMax)
                    if (distS < 12.5f) {
                        GroveSoundSynthesizer.triggerSquirrelChatter(distS)
                    }
                    if (distS < 8.5f) {
                        SanctuaryStewardshipQuestEngine.recordInterspeciesObservation(
                            "${ag.displayName} climbed a conifer trunk to alarm-chatter at ${nearestPred.displayName} (${activeBiomeBehav.title})."
                        )
                    }
                    continue
                }
                if (isSquirrel && nearestPred != null && nearestPredDist < 6.8f && ag.airborneAltitudeM <= 0.35f) {
                    if (distS < 11.5f) GroveSoundSynthesizer.triggerSquirrelChatter(distS)
                    st.mode = AnimalPostureMode.STAND_STILL_ALERT
                    st.hasGazeTarget = true
                    st.gazeTargetX = nearestPred.rootX
                    st.gazeTargetZ = nearestPred.rootZ
                    st.interactionPartnerId = nearestPred.animalId
                    st.interactionPartnerName = nearestPred.displayName
                    st.interactionVerb = "alarm-chattering at"
                    st.interactionActiveSec = 2.6f
                    ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                    ag.activeTaskStage = "SQUIRREL_FOX_CHATTER"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                    continue
                }
                // Coati predator awareness: freeze/evade when Mesoamerican Puma or Anaconda passes nearby!
                if (isCoati && nearestPred != null && nearestPredDist < 6.4f && nearestPredDist > 1e-4f) {
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    st.hasGazeTarget = true
                    st.gazeTargetX = nearestPred.rootX
                    st.gazeTargetZ = nearestPred.rootZ
                    st.interactionPartnerId = nearestPred.animalId
                    st.interactionPartnerName = nearestPred.displayName
                    st.interactionVerb = "evading"
                    st.interactionActiveSec = 2.8f
                    ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                    ag.activeTaskStage = "COATI_EVADE_PREDATOR"
                    val rx = (ag.rootX - nearestPred.rootX) / nearestPredDist
                    val rz = (ag.rootZ - nearestPred.rootZ) / nearestPredDist
                    ag.activeTargetX = (ag.rootX + rx * 4.6f).coerceIn(1.5f, wxMax)
                    ag.activeTargetZ = (ag.rootZ + rz * 4.6f).coerceIn(1.5f, wzMax)
                    if (distS < 9.0f) {
                        SanctuaryStewardshipQuestEngine.recordInterspeciesObservation(
                            "${ag.displayName} raised its banded tail and yielded the clearing to ${nearestPred.displayName} (${activeBiomeBehav.title})."
                        )
                    }
                    continue
                }
                if (distS < hideTriggerDist * 0.85f && stSpeed > 0.75f && distS > 1e-4f) {
                    st.awareOfSteward = true
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    st.modeTimerSec = 0f
                    st.modeDurationSec = 4.0f
                    ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                    ag.activeTaskStage = if (isSquirrel) "SQUIRREL_SCAMPER_TREE" else "COATI_TROT_COVER"
                    ag.activeTargetX = (ag.rootX - (dxS / distS) * 4.2f).coerceIn(1.6f, wxMax)
                    ag.activeTargetZ = (ag.rootZ - (dzS / distS) * 4.2f).coerceIn(1.6f, wzMax)
                    continue
                }
                st.awareOfSteward = (distS < 5.5f)
                if (st.modeTimerSec >= st.modeDurationSec) {
                    st.modeTimerSec = 0f
                    val sqSlot = ((simTimeSec * 0.065f + idx * 2).toInt()) % 5
                    when (sqSlot) {
                        0, 2 -> {
                            st.mode = AnimalPostureMode.SIT_UPRIGHT
                            st.modeDurationSec = 18.0f
                        }
                        1 -> {
                            st.mode = AnimalPostureMode.FORAGE_CLOVER
                            st.modeDurationSec = 16.0f
                            st.targetCloverIndex = findNearestCloverPatchIndex(flora, ag.rootX, ag.rootZ)
                        }
                        3 -> {
                            st.mode = AnimalPostureMode.STAND_STILL_ALERT
                            st.modeDurationSec = 13.0f
                        }
                        else -> {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            st.modeDurationSec = 7.5f
                            val ang = simTimeSec * 0.14f + idx * 1.9f
                            ag.activeTargetX = (reg.worldExtentX() * (0.48f + 0.18f * cos(ang))).coerceIn(1.8f, wxMax)
                            ag.activeTargetZ = (reg.worldExtentZ() * (0.46f + 0.18f * sin(ang))).coerceIn(1.8f, wzMax)
                        }
                    }
                }
                when (st.mode) {
                    AnimalPostureMode.SIT_UPRIGHT -> {
                        ag.activeBehavior = AnimalBehaviorId.FEED
                        ag.activeTaskStage = if (isSquirrel) "SQUIRREL_NIBBLE_CONE" else "COATI_UPRIGHT_GROOM"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    AnimalPostureMode.STAND_STILL_ALERT -> {
                        ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                        ag.activeTaskStage = if (isSquirrel) "SQUIRREL_TAIL_WATCH" else "COATI_NOSE_SCAN"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    AnimalPostureMode.FORAGE_CLOVER -> {
                        val cp = flora.cloverPatches.getOrNull(st.targetCloverIndex)
                        if (cp != null && hypot(cp.x - ag.rootX, cp.z - ag.rootZ) > 0.7f) {
                            ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                            ag.activeTaskStage = if (isSquirrel) "SQUIRREL_FORAGE_ROOTS" else "COATI_FORAGE_FLOOR"
                            ag.activeTargetX = cp.x
                            ag.activeTargetZ = cp.z
                        } else {
                            ag.activeBehavior = AnimalBehaviorId.FEED
                            ag.activeTaskStage = if (isSquirrel) "SQUIRREL_NIBBLE_CONE" else "COATI_SNIFF_LEAF_LITTER"
                            ag.activeTargetX = ag.rootX
                            ag.activeTargetZ = ag.rootZ
                        }
                    }
                    else -> {
                        ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                        ag.activeTaskStage = if (isSquirrel) "SQUIRREL_WOODLAND_BOUND" else "COATI_TRAIL_AMBLE"
                    }
                }
                continue
            }

            // 0B) COASTAL RIVER OTTER (`lontra_canadensis`): Serene bank-basking, shoreline water-gliding, & gentle exploration!
            if (isOtter) {
                if (isNight || heavyWeather) {
                    st.mode = AnimalPostureMode.BED_DOWN_REST
                    ag.activeBehavior = AnimalBehaviorId.REST
                    ag.activeTaskStage = "OTTER_HOLT_SLEEP"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                    continue
                }
                if (distS < hideTriggerDist * 0.90f && stSpeed > 0.85f && distS > 1e-4f) {
                    st.awareOfSteward = true
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    ag.activeBehavior = AnimalBehaviorId.SWIM_CROSS
                    ag.activeTaskStage = "OTTER_SLIP_TO_WATER"
                    ag.activeTargetX = (reg.worldExtentX() * 0.28f).coerceIn(1.6f, wxMax)
                    ag.activeTargetZ = (reg.worldExtentZ() * 0.30f).coerceIn(1.6f, wzMax)
                    continue
                }
                st.awareOfSteward = (distS < 6.0f)
                if (st.modeTimerSec >= st.modeDurationSec) {
                    st.modeTimerSec = 0f
                    val otSlot = ((simTimeSec * 0.06f + idx * 2).toInt()) % 4
                    when (otSlot) {
                        0, 2 -> {
                            st.mode = AnimalPostureMode.BED_DOWN_REST
                            st.modeDurationSec = 22.0f
                        }
                        1 -> {
                            st.mode = AnimalPostureMode.SIT_UPRIGHT
                            st.modeDurationSec = 15.0f
                        }
                        else -> {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            st.modeDurationSec = 10.0f
                            val ang = simTimeSec * 0.18f + idx
                            ag.activeTargetX = (reg.worldExtentX() * (0.30f + 0.11f * cos(ang))).coerceIn(1.6f, wxMax)
                            ag.activeTargetZ = (reg.worldExtentZ() * (0.33f + 0.11f * sin(ang))).coerceIn(1.6f, wzMax)
                        }
                    }
                }
                when (st.mode) {
                    AnimalPostureMode.BED_DOWN_REST -> {
                        ag.activeBehavior = AnimalBehaviorId.THERMOREGULATE_BASK
                        ag.activeTaskStage = "OTTER_BANK_BASK"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    AnimalPostureMode.SIT_UPRIGHT -> {
                        ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                        ag.activeTaskStage = "OTTER_GROOM_WATCH"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    else -> {
                        val inW = reg.waterDepthAt(ag.rootX, ag.rootZ) > 0.04f
                        ag.activeBehavior = if (inW) AnimalBehaviorId.SWIM_CROSS else AnimalBehaviorId.WALK_EXPLORE
                        ag.activeTaskStage = if (inW) "OTTER_WATER_GLIDE" else "OTTER_SHORE_AMBLE"
                    }
                }
                continue
            }

            // 1) TURTLE & SONORAN DESERT TORTOISE: Calm sun-basking, slow deliberate clover foraging, and shell-tuck only on real threat!
            if (isTurtle) {
                val predNearT = (liveFox != null && hypot(liveFox.rootX - ag.rootX, liveFox.rootZ - ag.rootZ) < 4.2f) ||
                    (liveHeron != null && hypot(liveHeron.rootX - ag.rootX, liveHeron.rootZ - ag.rootZ) < 4.2f) ||
                    (liveAnaconda != null && hypot(liveAnaconda.rootX - ag.rootX, liveAnaconda.rootZ - ag.rootZ) < 4.5f)
                val coldOrNightT = isNight || isSnowing || ambientTempC < 10.5f || GroveStormWindAndRainEngine.stormIntensity01 > 0.36f
                if (coldOrNightT && !predNearT && distS >= hideTriggerDist * 0.88f) {
                    st.mode = AnimalPostureMode.BED_DOWN_REST
                    st.shellTuckFraction = (st.shellTuckFraction + 2.4f * dt).coerceIn(0f, 1f)
                    ag.activeBehavior = AnimalBehaviorId.REST
                    ag.activeTaskStage = "TURTLE_BANK_SHELTER_SLEEP"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                    continue
                }
                if ((distS < hideTriggerDist * 0.82f && stSpeed > 0.65f) || predNearT || heavyWeather) {
                    st.awareOfSteward = (distS < hideTriggerDist * 0.88f)
                    st.mode = AnimalPostureMode.HIDE_SHELL_TUCK
                    st.shellTuckFraction = (st.shellTuckFraction + 3.4f * dt).coerceIn(0f, 1f)
                    ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                    ag.activeTaskStage = "SHELL_TUCK_HIDE"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                    continue
                } else {
                    st.shellTuckFraction = (st.shellTuckFraction - 1.6f * dt).coerceIn(0f, 1f)
                    st.awareOfSteward = (distS < 5.4f)
                }

                if (st.mode == AnimalPostureMode.HIDE_SHELL_TUCK && st.shellTuckFraction <= 0.12f) {
                    st.mode = AnimalPostureMode.STAND_STILL_ALERT
                    st.modeTimerSec = 0f
                    st.modeDurationSec = 10.5f
                }

                if (st.modeTimerSec >= st.modeDurationSec) {
                    st.modeTimerSec = 0f
                    val cycle = ((simTimeSec * 0.08f + idx).toInt()) % 4
                    when (cycle) {
                        0 -> {
                            val cpIdx = findNearestCloverPatchIndex(flora, ag.rootX, ag.rootZ)
                            st.targetCloverIndex = cpIdx
                            st.mode = AnimalPostureMode.FORAGE_CLOVER
                            st.modeDurationSec = 18.0f
                        }
                        1, 2 -> {
                            st.mode = AnimalPostureMode.BED_DOWN_REST
                            st.modeDurationSec = 24.0f
                        }
                        else -> {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            st.modeDurationSec = 11.0f
                            ag.activeTargetX = (reg.worldExtentX() * (if (sp.contains("gopherus")) 0.44f else 0.34f)).coerceIn(1.4f, wxMax)
                            ag.activeTargetZ = (reg.worldExtentZ() * (if (sp.contains("gopherus")) 0.48f else 0.35f)).coerceIn(1.4f, wzMax)
                        }
                    }
                }

                when (st.mode) {
                    AnimalPostureMode.FORAGE_CLOVER -> {
                        val cp = flora.cloverPatches.getOrNull(st.targetCloverIndex)
                        if (cp != null) {
                            val cdx = cp.x - ag.rootX
                            val cdz = cp.z - ag.rootZ
                            val cDist = sqrt(cdx * cdx + cdz * cdz)
                            if (cDist > cp.radiusM * 0.75f + 0.12f) {
                                ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                                ag.activeTaskStage = "TURTLE_CRAWL_CLOVER"
                                ag.activeTargetX = cp.x
                                ag.activeTargetZ = cp.z
                            } else {
                                ag.activeBehavior = AnimalBehaviorId.FEED
                                ag.activeTaskStage = "NIBBLE_CLOVER"
                                ag.activeTargetX = ag.rootX
                                ag.activeTargetZ = ag.rootZ
                                cp.edibleBiomass = (cp.edibleBiomass - 0.025f * dt).coerceAtLeast(0.20f)
                                cp.nibbleRustle = 0.35f
                            }
                        }
                    }
                    AnimalPostureMode.BED_DOWN_REST, AnimalPostureMode.STAND_STILL_ALERT -> {
                        ag.activeBehavior = AnimalBehaviorId.THERMOREGULATE_BASK
                        ag.activeTaskStage = "SUN_BASK_REST"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    else -> {
                        ag.activeTaskStage = if (reg.waterDepthAt(ag.rootX, ag.rootZ) > 0.04f) "POND_PADDLE" else "MEADOW_AMBLE"
                    }
                }
                continue
            }

            // 2) MEADOW RABBIT: Retreats to its earthen Rabbit Burrow at night or in rain/snow/storms,
            //    hides in bushes when startled, otherwise grazes clover, listens, or loafs peacefully!
            if (isBunny) {
                val burrow = flora.shelterForKind(FaunaShelterKind.RABBIT_BURROW)
                val seekBurrowWeather = isNight || isRaining || isSnowing || GroveStormWindAndRainEngine.stormIntensity01 > 0.28f
                if (seekBurrowWeather && burrow != null) {
                    val bDist = hypot(burrow.x - ag.rootX, burrow.z - ag.rootZ)
                    if (bDist > 0.48f) {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                        ag.activeTaskStage = if (isNight) "RABBIT_SLEEP_BURROW" else "RABBIT_SHELTER_BURROW"
                        ag.activeTargetX = burrow.x
                        ag.activeTargetZ = burrow.z
                    } else {
                        st.mode = if (isRaining && GroveStormWindAndRainEngine.stormIntensity01 <= 0.35f && !isNight) AnimalPostureMode.STAND_STILL_ALERT else AnimalPostureMode.BED_DOWN_REST
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = when {
                            isNight -> "RABBIT_SLEEP_BURROW"
                            isRaining && GroveStormWindAndRainEngine.stormIntensity01 <= 0.35f -> "RABBIT_PEEK_BURROW"
                            else -> "RABBIT_SHELTER_BURROW"
                        }
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    continue
                }
                if (GroveFaunaLineOfSightAndEthology.stepRefinedRabbitBehavior(
                        ag = ag,
                        st = st,
                        steward = steward,
                        stSpeed = stSpeed,
                        livePred = liveFox ?: livePuma,
                        burrow = burrow,
                        flora = flora,
                        reg = reg,
                        simTimeSec = simTimeSec,
                        dt = dt,
                        libPresent = losLib?.presentInSector == true,
                        libCx = losLib?.centerX ?: 0f,
                        libCz = losLib?.centerZ ?: 0f,
                        teaPresent = losTea?.presentInSector == true,
                        teaCx = losTea?.centerX ?: 0f,
                        teaCz = losTea?.centerZ ?: 0f,
                        boulders = losBoulders,
                    )
                ) {
                    continue
                }
                val foxDist = if (liveFox != null) hypot(liveFox.rootX - ag.rootX, liveFox.rootZ - ag.rootZ) else 99f
                if (liveFox != null && foxDist < 5.6f && (foxBunnyChaseWindow || liveFox.activeTaskStage == "FOX_STALK_LISTEN")) {
                    val targetX = burrow?.x ?: run {
                        val b = flora.woodlandBushes.getOrNull(findNearestBushIndex(flora, ag.rootX, ag.rootZ))
                        b?.x ?: ag.rootX
                    }
                    val targetZ = burrow?.z ?: run {
                        val b = flora.woodlandBushes.getOrNull(findNearestBushIndex(flora, ag.rootX, ag.rootZ))
                        b?.z ?: ag.rootZ
                    }
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    ag.activeBehavior = AnimalBehaviorId.RUN_EVADE
                    ag.activeTaskStage = "RABBIT_EVADE_TO_BURROW"
                    ag.activeTargetX = targetX
                    ag.activeTargetZ = targetZ
                    continue
                }
                val anacondaNearB = liveAnaconda != null && hypot(liveAnaconda.rootX - ag.rootX, liveAnaconda.rootZ - ag.rootZ) < 4.6f
                val heronNearB = liveHeron != null && hypot(liveHeron.rootX - ag.rootX, liveHeron.rootZ - ag.rootZ) < 4.4f
                if (distS < hideTriggerDist || anacondaNearB || heronNearB || heavyWeather) {
                    st.awareOfSteward = (distS < hideTriggerDist)
                    val bIdx = findNearestBushIndex(flora, ag.rootX, ag.rootZ)
                    st.targetBushIndex = bIdx
                    st.mode = AnimalPostureMode.HIDE_IN_BUSH
                    st.modeTimerSec = 0f
                    st.modeDurationSec = 4.2f
                    val bush = flora.woodlandBushes.getOrNull(bIdx)
                    if (bush != null) {
                        val bdx = bush.x - ag.rootX
                        val bdz = bush.z - ag.rootZ
                        val bDist = sqrt(bdx * bdx + bdz * bdz)
                        if (bDist > bush.crownRadiusM * 0.42f) {
                            ag.activeBehavior = AnimalBehaviorId.RUN_EVADE
                            ag.activeTaskStage = "DASH_TO_BUSH_COVER"
                            ag.activeTargetX = bush.x
                            ag.activeTargetZ = bush.z
                        } else {
                            ag.activeBehavior = AnimalBehaviorId.REST
                            ag.activeTaskStage = "HIDDEN_IN_BUSH"
                            ag.activeTargetX = ag.rootX
                            ag.activeTargetZ = ag.rootZ
                        }
                    }
                    continue
                } else if (st.mode == AnimalPostureMode.HIDE_IN_BUSH && distS < calmReleaseDist) {
                    val bush = flora.woodlandBushes.getOrNull(st.targetBushIndex)
                    if (bush != null && sqrt((bush.x - ag.rootX).pow(2) + (bush.z - ag.rootZ).pow(2)) <= bush.crownRadiusM * 0.55f) {
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = "HIDDEN_IN_BUSH"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                        continue
                    }
                } else {
                    st.awareOfSteward = (distS < calmReleaseDist + 1.5f)
                }

                if (st.mode == AnimalPostureMode.HIDE_IN_BUSH || st.modeTimerSec >= st.modeDurationSec) {
                    st.modeTimerSec = 0f
                    val phaseSlot = ((simTimeSec * 0.09f + idx * 3).toInt()) % 6
                    when (phaseSlot) {
                        0, 2 -> {
                            st.targetCloverIndex = findRichCloverPatchIndex(flora, ag.rootX, ag.rootZ)
                            st.mode = AnimalPostureMode.FORAGE_CLOVER
                            st.modeDurationSec = 17.5f
                        }
                        1, 4 -> {
                            st.mode = AnimalPostureMode.STAND_STILL_ALERT
                            st.modeDurationSec = 13.5f
                        }
                        3 -> {
                            st.mode = AnimalPostureMode.BED_DOWN_REST
                            st.modeDurationSec = 21.0f
                        }
                        else -> {
                            st.targetCloverIndex = findRichCloverPatchIndex(flora, ag.rootX + 2.2f, ag.rootZ - 1.8f)
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            st.modeDurationSec = 5.5f
                        }
                    }
                }

                when (st.mode) {
                    AnimalPostureMode.STAND_STILL_ALERT -> {
                        ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                        ag.activeTaskStage = "STAND_STILL_LISTEN"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    AnimalPostureMode.BED_DOWN_REST -> {
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = "RABBIT_LOAF_REST"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    AnimalPostureMode.FORAGE_CLOVER -> {
                        val cp = flora.cloverPatches.getOrNull(st.targetCloverIndex)
                        if (cp != null) {
                            val cdx = cp.x - ag.rootX
                            val cdz = cp.z - ag.rootZ
                            val cDist = sqrt(cdx * cdx + cdz * cdz)
                            if (cDist > cp.radiusM * 0.72f + 0.16f) {
                                // Intermittent hop-and-pause approach toward the clover patch (never endless bouncing!)
                                if (st.hopPauseTimerSec > 0f) {
                                    st.hopPauseTimerSec -= dt
                                    ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                                    ag.activeTaskStage = "PAUSE_SNIFF_CLOVER"
                                    ag.activeTargetX = ag.rootX
                                    ag.activeTargetZ = ag.rootZ
                                    if (st.hopPauseTimerSec <= 0f) {
                                        st.hopBurstTimerSec = 0.82f
                                    }
                                } else {
                                    st.hopBurstTimerSec -= dt
                                    ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                                    ag.activeTaskStage = "SHORT_HOP_TO_CLOVER"
                                    ag.activeTargetX = cp.x
                                    ag.activeTargetZ = cp.z
                                    if (st.hopBurstTimerSec <= 0f) {
                                        st.hopPauseTimerSec = 1.95f
                                    }
                                }
                            } else {
                                ag.activeBehavior = AnimalBehaviorId.FEED
                                ag.activeTaskStage = "EATING_CLOVER_FLOWERS"
                                ag.activeTargetX = ag.rootX
                                ag.activeTargetZ = ag.rootZ
                                cp.edibleBiomass = (cp.edibleBiomass - 0.042f * dt).coerceAtLeast(0.18f)
                                cp.nibbleRustle = 0.55f
                                if (((simTimeSec * 12f).toInt() % 19) == 0) {
                                    val gy = reg.terrainHeightAt(cp.x, cp.z) + 0.05f
                                    val pCol = if (cp.pinkBlossomVariety) 0xFFF7B6D0.toInt() else 0xFFFFFCF2.toInt()
                                    flora.spawnContactBurst(ContactEffectKind.CLOVER_PETAL_MOTE, ag.rootX, gy, ag.rootZ, 1, pCol)
                                }
                            }
                        }
                    }
                    else -> {
                        val cp = flora.cloverPatches.getOrNull(st.targetCloverIndex)
                        if (cp != null) {
                            ag.activeTargetX = cp.x
                            ag.activeTargetZ = cp.z
                        }
                    }
                }
                continue
            }

            // 3) GARTER SERPENT: Coils inside Hollow Nurse-Log during night/cold/rain/storms; sun-basks in warm weather!
            if (isSerpent) {
                val hollowLog = flora.shelterForKind(FaunaShelterKind.HOLLOW_LOG_ROOST)
                val predNearS = (liveFox != null && hypot(liveFox.rootX - ag.rootX, liveFox.rootZ - ag.rootZ) < 4.2f) ||
                    (liveHeron != null && hypot(liveHeron.rootX - ag.rootX, liveHeron.rootZ - ag.rootZ) < 4.4f)
                if ((isNight || inclementWeather || ambientTempC < 10.5f) && hollowLog != null && !predNearS) {
                    val lDist = hypot(hollowLog.x - ag.rootX, hollowLog.z - ag.rootZ)
                    if (lDist > 0.55f) {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                        ag.activeTaskStage = "COILED_IN_HOLLOW_LOG"
                        ag.activeTargetX = hollowLog.x
                        ag.activeTargetZ = hollowLog.z
                    } else {
                        st.mode = AnimalPostureMode.BED_DOWN_REST
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = "COILED_IN_HOLLOW_LOG"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    continue
                }
                if (distS < hideTriggerDist * 0.85f || predNearS || heavyWeather) {
                    st.awareOfSteward = (distS < hideTriggerDist * 0.85f)
                    val bIdx = findNearestBushIndex(flora, ag.rootX, ag.rootZ)
                    st.targetBushIndex = bIdx
                    st.mode = AnimalPostureMode.HIDE_IN_BUSH
                    val bush = flora.woodlandBushes.getOrNull(bIdx)
                    if (bush != null) {
                        val bDist = sqrt((bush.x - ag.rootX).pow(2) + (bush.z - ag.rootZ).pow(2))
                        if (bDist > bush.crownRadiusM * 0.45f) {
                            ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                            ag.activeTaskStage = "SLIP_INTO_COVER"
                            ag.activeTargetX = bush.x
                            ag.activeTargetZ = bush.z
                        } else {
                            ag.activeBehavior = AnimalBehaviorId.REST
                            ag.activeTaskStage = "COILED_IN_COVER"
                            ag.activeTargetX = ag.rootX
                            ag.activeTargetZ = ag.rootZ
                        }
                    }
                    continue
                } else {
                    st.awareOfSteward = (distS < 5.0f)
                }

                if (st.modeTimerSec >= st.modeDurationSec || st.mode == AnimalPostureMode.HIDE_IN_BUSH) {
                    st.modeTimerSec = 0f
                    if (((simTimeSec * 0.16f + idx).toInt() % 2) == 0) {
                        st.mode = AnimalPostureMode.BED_DOWN_REST
                        st.modeDurationSec = 6.5f
                    } else {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        st.modeDurationSec = 7.0f
                    }
                }
                if (st.mode == AnimalPostureMode.BED_DOWN_REST) {
                    ag.activeBehavior = AnimalBehaviorId.THERMOREGULATE_BASK
                    ag.activeTaskStage = "COILED_BASK_REST"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                }
                continue
            }

            // 3B) GREEN ANACONDA (`eunectes_murinus` — Mesoamerican Jungle River Constrictor):
            //     Patrols the winding jungle river channel, sun-basks on warm riverbanks, & avoids acute coil folding!
            if (isAnaconda) {
                st.awareOfSteward = (distS < 6.0f)
                val riverZ = (3.0f + ((simTimeSec * 0.42f) % (reg.worldExtentZ() - 6.0f))).coerceIn(2.0f, wzMax)
                val riverX = (SenviaNoaaBiomeAndWorldManager.riverCenterXAtZ(reg, riverZ) * 0.85f + 1.35f * sin(riverZ * 0.24f))
                    .coerceIn(2.0f, wxMax)
                if (livePuma != null && hypot(livePuma.rootX - ag.rootX, livePuma.rootZ - ag.rootZ) < 3.6f) {
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    ag.activeBehavior = AnimalBehaviorId.SWIM_CROSS
                    ag.activeTaskStage = "ANACONDA_SUBMERGE_RETREAT"
                    ag.activeTargetX = riverX
                    ag.activeTargetZ = (ag.rootZ + 4.5f).coerceIn(2.2f, wzMax)
                    continue
                }
                if (distS < 3.2f && distS > 1e-4f) {
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    ag.activeBehavior = AnimalBehaviorId.SWIM_CROSS
                    ag.activeTaskStage = "SLIP_INTO_JUNGLE_RIVER"
                    ag.activeTargetX = riverX
                    ag.activeTargetZ = (ag.rootZ + (if (ag.rootZ >= steward.z) 4.2f else -4.2f)).coerceIn(2.2f, wzMax)
                    continue
                }
                val slotA = ((simTimeSec * 0.085f).toInt()) % 3
                if (slotA == 0 && reg.waterDepthAt(ag.rootX, ag.rootZ) <= 0.02f) {
                    st.mode = AnimalPostureMode.BED_DOWN_REST
                    ag.activeBehavior = AnimalBehaviorId.REST
                    ag.activeTaskStage = "RIVERBANK_SUN_BASK"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                } else {
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    ag.activeBehavior = if (reg.waterDepthAt(ag.rootX, ag.rootZ) > 0.04f) AnimalBehaviorId.SWIM_CROSS else AnimalBehaviorId.WALK_EXPLORE
                    ag.activeTaskStage = if (slotA == 1) "JUNGLE_RIVER_CRUISE" else "REED_SHALL_AMBUSH"
                    ag.activeTargetX = riverX
                    ag.activeTargetZ = riverZ
                }
                continue
            }

            // 4) DEER (`Sitka Doe` & `Alder Fawn`), FOX (`Cascade Fox`), & MESOAMERICAN PUMA (`puma_concolor`):
            //    Aware of Steward & interspecies encounters; Puma prowls jungle perimeter & stalks prey while yielding space to Anaconda!
            if (isDeer || isFox || isPuma) {
                if (isPuma) {
                    if (isNight || inclementWeather) {
                        st.mode = AnimalPostureMode.BED_DOWN_REST
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = "PUMA_LAIR_REST"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                        continue
                    }
                    if (liveAnaconda != null) {
                        val axP = ag.rootX - liveAnaconda.rootX
                        val azP = ag.rootZ - liveAnaconda.rootZ
                        val dAnaP = hypot(axP, azP)
                        if (dAnaP < 3.6f && dAnaP > 1e-4f) {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                            ag.activeTaskStage = "PUMA_EYES_ANACONDA"
                            ag.activeTargetX = (ag.rootX + (axP / dAnaP) * 4.5f).coerceIn(1.6f, wxMax)
                            ag.activeTargetZ = (ag.rootZ + (azP / dAnaP) * 4.5f).coerceIn(1.6f, wzMax)
                            continue
                        }
                    }
                    if (distS < 2.9f + stSpeed * 0.9f && distS > 1e-4f) {
                        st.awareOfSteward = true
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                        ag.activeTaskStage = "PUMA_CIRCLE_EVADE"
                        ag.activeTargetX = (ag.rootX - (dxS / distS) * 5.0f).coerceIn(1.6f, wxMax)
                        ag.activeTargetZ = (ag.rootZ - (dzS / distS) * 5.0f).coerceIn(1.6f, wzMax)
                        continue
                    }
                    st.awareOfSteward = (distS < 7.5f)
                    if (liveHeron != null && liveHeron.avianFlightState == AvianFlightActivityState.STANDING) {
                        val hpDist = hypot(liveHeron.rootX - ag.rootX, liveHeron.rootZ - ag.rootZ)
                        if (hpDist in 2.2f..9.5f) {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                            ag.activeTaskStage = "PUMA_STALK_RIVERBANK"
                            ag.activeTargetX = (liveHeron.rootX + 1.8f).coerceIn(1.6f, wxMax)
                            ag.activeTargetZ = liveHeron.rootZ.coerceIn(1.6f, wzMax)
                            continue
                        }
                    }
                    val pSlot = ((simTimeSec * 0.055f + idx).toInt()) % 5
                    val orbitA = simTimeSec * 0.12f + 0.7f
                    if (pSlot == 0 || pSlot == 2) {
                        st.mode = AnimalPostureMode.BED_DOWN_REST
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = "PUMA_SUN_LOUNGE"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    } else if (pSlot == 3) {
                        st.mode = AnimalPostureMode.STAND_STILL_ALERT
                        ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                        ag.activeTaskStage = "PUMA_SCENT_SCAN"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    } else {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                        ag.activeTaskStage = "PUMA_JUNGLE_PATROL"
                        ag.activeTargetX = (reg.worldExtentX() * (0.58f + 0.20f * cos(orbitA))).coerceIn(2.0f, wxMax)
                        ag.activeTargetZ = (reg.worldExtentZ() * (0.48f + 0.22f * sin(orbitA))).coerceIn(2.0f, wzMax)
                    }
                    continue
                }
                val personalSpaceM = if (isFox) 3.3f + stSpeed * 1.1f else 2.8f + stSpeed * 1.0f
                if (distS < personalSpaceM && distS > 1e-4f) {
                    st.awareOfSteward = true
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    st.modeTimerSec = 0f
                    st.modeDurationSec = 4.5f
                    val awayX = (ag.rootX - (dxS / distS) * 5.2f).coerceIn(1.6f, wxMax)
                    val awayZ = (ag.rootZ - (dzS / distS) * 5.2f).coerceIn(1.6f, wzMax)
                    ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                    ag.activeTaskStage = if (isFox) "TROTTING_TO_COVER" else "STEPPING_AWAY_CALMLY"
                    ag.activeTargetX = awayX
                    ag.activeTargetZ = awayZ
                    continue
                }
                if (liveAnaconda != null) {
                    val axD = ag.rootX - liveAnaconda.rootX
                    val azD = ag.rootZ - liveAnaconda.rootZ
                    val dAna = hypot(axD, azD)
                    if (dAna < 4.4f && dAna > 1e-4f) {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.SEEK_COVER_DEESCALATE
                        ag.activeTaskStage = "YIELD_ANACONDA_SPACE"
                        ag.activeTargetX = (ag.rootX + (axD / dAna) * 4.5f).coerceIn(1.6f, wxMax)
                        ag.activeTargetZ = (ag.rootZ + (azD / dAna) * 4.5f).coerceIn(1.6f, wzMax)
                        continue
                    }
                }
                // Interspecies Alarm Cascade: Deer / Sika / Guanaco heed a nearby Squirrel's fox alarm chatter!
                if (isDeer && alarmingSquirrel != null && hypot(alarmingSquirrel.rootX - ag.rootX, alarmingSquirrel.rootZ - ag.rootZ) < 9.5f) {
                    st.mode = AnimalPostureMode.STAND_STILL_ALERT
                    st.hasGazeTarget = true
                    st.gazeTargetX = liveFox?.rootX ?: alarmingSquirrel.rootX
                    st.gazeTargetZ = liveFox?.rootZ ?: alarmingSquirrel.rootZ
                    st.interactionPartnerId = alarmingSquirrel.animalId
                    st.interactionPartnerName = alarmingSquirrel.displayName
                    st.interactionVerb = "heeding alarm call from"
                    st.interactionActiveSec = 2.6f
                    ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                    ag.activeTaskStage = "DEER_HEED_SQUIRREL_ALARM"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                    if (distS < 9.5f) {
                        SanctuaryStewardshipQuestEngine.recordInterspeciesObservation(
                            "${ag.displayName} paused and turned ears toward ${alarmingSquirrel.displayName}'s treetop alarm call (${activeBiomeBehav.title})."
                        )
                    }
                    continue
                }
                st.awareOfSteward = (distS < 6.6f)

                // Night & Weather Shelter Instinct: Fox sleeps curled in FOX_DEN; Deer sleep/shelter together in DEER_BED!
                if (isFox && (isNight || inclementWeather)) {
                    val den = flora.shelterForKind(FaunaShelterKind.FOX_DEN)
                    if (den != null) {
                        val dDist = hypot(den.x - ag.rootX, den.z - ag.rootZ)
                        if (dDist > 0.55f) {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            ag.foxSpatialGaitMode = FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK
                            ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                            ag.activeTaskStage = if (isNight) "FOX_SLEEPING_IN_DEN" else "FOX_SHELTERING_IN_DEN"
                            ag.activeTargetX = den.x
                            ag.activeTargetZ = den.z
                        } else {
                            st.mode = AnimalPostureMode.BED_DOWN_REST
                            ag.activeBehavior = AnimalBehaviorId.REST
                            ag.activeTaskStage = if (isNight) "FOX_SLEEPING_IN_DEN" else "FOX_SHELTERING_IN_DEN"
                            ag.activeTargetX = ag.rootX
                            ag.activeTargetZ = ag.rootZ
                        }
                        continue
                    }
                }
                if (isDeer && (isNight || inclementWeather)) {
                    val bed = flora.shelterForKind(FaunaShelterKind.DEER_BED)
                    if (bed != null) {
                        val fOff = if (ag.maturityAge < 0.78f) 0.65f else -0.25f
                        val bx = (bed.x + cos(bed.entranceHeadingRad + 1.2f) * fOff).coerceIn(1.6f, wxMax)
                        val bz = (bed.z + sin(bed.entranceHeadingRad + 1.2f) * fOff).coerceIn(1.6f, wzMax)
                        val bDist = hypot(bx - ag.rootX, bz - ag.rootZ)
                        if (bDist > 0.68f) {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                            ag.activeTaskStage = if (isNight) "DEER_SLEEPING_IN_BED" else "DEER_BEDDED_WEATHER_SHELTER"
                            ag.activeTargetX = bx
                            ag.activeTargetZ = bz
                        } else {
                            st.mode = AnimalPostureMode.BED_DOWN_REST
                            ag.activeBehavior = AnimalBehaviorId.REST
                            ag.activeTaskStage = if (isNight) "DEER_SLEEPING_IN_BED" else "DEER_BEDDED_WEATHER_SHELTER"
                            ag.activeTargetX = ag.rootX
                            ag.activeTargetZ = ag.rootZ
                        }
                        continue
                    }
                }

                // Calm, realistic wildlife cadence: animals rest, watch, groom, and linger peacefully 2.5x longer before changing posture!
                if (st.modeTimerSec >= st.modeDurationSec) {
                    st.modeTimerSec = 0f
                    val slot = ((simTimeSec * 0.07f + idx * 2).toInt()) % 7
                    when {
                        isFox && (slot == 0 || slot == 2 || slot == 3 || slot == 5) -> {
                            st.mode = AnimalPostureMode.SIT_UPRIGHT
                            st.modeDurationSec = 22.0f
                        }
                        isFox && slot == 4 -> {
                            st.mode = AnimalPostureMode.STAND_STILL_ALERT
                            st.modeDurationSec = 14.0f
                        }
                        isDeer && (slot == 1 || slot == 3 || slot == 4 || slot == 6) -> {
                            st.mode = AnimalPostureMode.BED_DOWN_REST
                            st.modeDurationSec = 26.0f
                        }
                        slot == 2 && isDeer -> {
                            st.mode = AnimalPostureMode.STAND_STILL_ALERT
                            st.modeDurationSec = 15.0f
                        }
                        else -> {
                            st.mode = AnimalPostureMode.ACTIVE_GAIT
                            st.modeDurationSec = if (isFox) 9.5f else 12.0f
                        }
                    }
                }

                // Only enter sitting/resting on dry ground (not mid-pond!)
                val inWater = reg.waterDepthAt(ag.rootX, ag.rootZ) > 0.03f
                if (inWater && (st.mode == AnimalPostureMode.SIT_UPRIGHT || st.mode == AnimalPostureMode.BED_DOWN_REST)) {
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                }

                // Calm daytime Fox stalk-listen (never overrides sitting/sleeping and <12% duty cycle!)
                if (isFox && st.mode == AnimalPostureMode.ACTIVE_GAIT && liveBunny != null && foxBunnyChaseWindow && liveBunny.activeTaskStage != "HIDDEN_IN_BUSH") {
                    val fbDist = hypot(liveBunny.rootX - ag.rootX, liveBunny.rootZ - ag.rootZ)
                    if (fbDist in 2.5f..6.5f) {
                        ag.foxSpatialGaitMode = FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK
                        ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                        ag.activeTaskStage = "FOX_STALK_LISTEN"
                        ag.activeTargetX = (liveBunny.rootX - cos(ag.headingRad) * 1.2f).coerceIn(1.5f, wxMax)
                        ag.activeTargetZ = (liveBunny.rootZ - sin(ag.headingRad) * 1.2f).coerceIn(1.5f, wzMax)
                        continue
                    }
                }
                if (isDeer && ag.maturityAge < 0.78f && liveAdultDoe != null && liveAdultDoe !== ag) {
                    val dmDist = hypot(liveAdultDoe.rootX - ag.rootX, liveAdultDoe.rootZ - ag.rootZ)
                    if (dmDist > 2.6f) {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                        ag.activeTaskStage = "FAWN_FOLLOWING_DOE"
                        ag.activeTargetX = (liveAdultDoe.rootX - cos(liveAdultDoe.headingRad) * 1.1f).coerceIn(1.5f, wxMax)
                        ag.activeTargetZ = (liveAdultDoe.rootZ - sin(liveAdultDoe.headingRad) * 1.1f).coerceIn(1.5f, wzMax)
                        continue
                    }
                }

                when (st.mode) {
                    AnimalPostureMode.SIT_UPRIGHT -> {
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = "FOX_SITTING_WATCH"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    AnimalPostureMode.BED_DOWN_REST -> {
                        val bed = if (isDeer) flora.shelterForKind(FaunaShelterKind.DEER_BED) else flora.shelterForKind(FaunaShelterKind.FOX_DEN)
                        if (bed != null && hypot(bed.x - ag.rootX, bed.z - ag.rootZ) > (if (isDeer) 1.45f else 1.15f)) {
                            ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                            ag.activeTaskStage = if (isDeer) "DEER_WALKING_TO_BED" else "FOX_SUN_BASK_DEN"
                            ag.activeTargetX = bed.x
                            ag.activeTargetZ = bed.z
                        } else {
                            ag.activeBehavior = AnimalBehaviorId.REST
                            ag.activeTaskStage = if (isDeer) "DEER_SITTING_REST" else "FOX_SUN_BASK_DEN"
                            ag.activeTargetX = ag.rootX
                            ag.activeTargetZ = ag.rootZ
                        }
                    }
                    AnimalPostureMode.STAND_STILL_ALERT -> {
                        ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                        ag.activeTaskStage = if (isFox) "FOX_MOUSE_LISTEN" else if (st.awareOfSteward) "WATCHING_STEWARD" else "CALM_WATCH"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    }
                    else -> Unit
                }
                continue
            }

            // 5) AVIAN SPECIES (`Cairn Raven`, `Pond Heron`, `Bayou Snowy Egret`, `Roadrunner`): Calm poise + interspecies awareness!
            if (isBird) {
                st.awareOfSteward = (distS < 5.5f)
                val isWader = sp.contains("ardea")
                val isCorvid = sp.contains("corvus")
                val isRoadrunner = sp.contains("geococcyx")
                val pumaNearBird = (livePuma != null && hypot(livePuma.rootX - ag.rootX, livePuma.rootZ - ag.rootZ) < 4.5f)
                val anacondaNearBird = (liveAnaconda != null && hypot(liveAnaconda.rootX - ag.rootX, liveAnaconda.rootZ - ag.rootZ) < 4.0f)
                val foxNearRunner = isRoadrunner && liveFox != null && hypot(liveFox.rootX - ag.rootX, liveFox.rootZ - ag.rootZ) < 5.2f
                val otterNearWader = isWader && liveOtter != null && hypot(liveOtter.rootX - ag.rootX, liveOtter.rootZ - ag.rootZ) < 3.0f

                if ((isNight || inclementWeather) && distS > 2.2f && !pumaNearBird && !anacondaNearBird) {
                    st.mode = AnimalPostureMode.BED_DOWN_REST
                    ag.activeBehavior = AnimalBehaviorId.REST
                    ag.activeTaskStage = if (isNight) "ROOST_SLEEP_CANOPY" else "CANOPY_RAIN_SHELTER"
                    ag.activeTargetX = ag.rootX
                    ag.activeTargetZ = ag.rootZ
                    continue
                }
                // Wading Heron/Egret yields shoreline calmly when playful River Otters splash close by!
                if (otterNearWader && liveOtter != null) {
                    val ox = ag.rootX - liveOtter.rootX
                    val oz = ag.rootZ - liveOtter.rootZ
                    val od = hypot(ox, oz).coerceAtLeast(0.1f)
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    st.interactionPartnerId = liveOtter.animalId
                    st.interactionPartnerName = liveOtter.displayName
                    st.interactionVerb = "yielding shallows to"
                    st.interactionActiveSec = 2.6f
                    ag.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
                    ag.activeTaskStage = "WADER_YIELD_OTTER_SHORE"
                    ag.activeTargetX = (ag.rootX + (ox / od) * 3.2f).coerceIn(1.6f, wxMax)
                    ag.activeTargetZ = (ag.rootZ + (oz / od) * 3.2f).coerceIn(1.6f, wzMax)
                    if (distS < 10.0f) {
                        SanctuaryStewardshipQuestEngine.recordInterspeciesObservation(
                            "${ag.displayName} stepped aside along the bank as ${liveOtter.displayName} glided through the shallows (${activeBiomeBehav.title})."
                        )
                    }
                    continue
                }
                // Desert Roadrunner briskly arcs around Kit Fox!
                if (foxNearRunner && liveFox != null) {
                    val fx = ag.rootX - liveFox.rootX
                    val fz = ag.rootZ - liveFox.rootZ
                    val fd = hypot(fx, fz).coerceAtLeast(0.1f)
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    st.interactionPartnerId = liveFox.animalId
                    st.interactionPartnerName = liveFox.displayName
                    st.interactionVerb = "darting past"
                    st.interactionActiveSec = 2.4f
                    ag.activeBehavior = AnimalBehaviorId.RUN_EVADE
                    ag.activeTaskStage = "ROADRUNNER_EVADE_FOX"
                    ag.activeTargetX = (ag.rootX + (fx / fd) * 5.6f).coerceIn(1.6f, wxMax)
                    ag.activeTargetZ = (ag.rootZ + (fz / fd) * 5.6f).coerceIn(1.6f, wzMax)
                    continue
                }
                // Symbiotic Raven <-> Fox / Puma scouting watch!
                if (isCorvid && liveFox != null && hypot(liveFox.rootX - ag.rootX, liveFox.rootZ - ag.rootZ) in 3.2f..12.5f &&
                    ag.avianFlightState == AvianFlightActivityState.STANDING
                ) {
                    st.hasGazeTarget = true
                    st.gazeTargetX = liveFox.rootX
                    st.gazeTargetZ = liveFox.rootZ
                    st.interactionPartnerId = liveFox.animalId
                    st.interactionPartnerName = liveFox.displayName
                    st.interactionVerb = "symbiotic scouting with"
                    st.interactionActiveSec = 2.6f
                    if (distS < 10.0f) {
                        SanctuaryStewardshipQuestEngine.recordInterspeciesObservation(
                            "${ag.displayName} perched attentively watching ${liveFox.displayName} — classic corvid-canid woodland scouting (${activeBiomeBehav.title})."
                        )
                    }
                }

                val avSlot = ((simTimeSec * 0.085f + idx * 2).toInt()) % 5
                if (ag.avianFlightState == AvianFlightActivityState.STANDING || ag.avianFlightState == AvianFlightActivityState.PERCHED) {
                    if ((distS < 2.4f + stSpeed * 0.9f && distS > 1e-4f) || pumaNearBird || anacondaNearBird) {
                        val hazX = when {
                            pumaNearBird -> livePuma!!.rootX
                            anacondaNearBird -> liveAnaconda!!.rootX
                            else -> steward.x
                        }
                        val hazZ = when {
                            pumaNearBird -> livePuma!!.rootZ
                            anacondaNearBird -> liveAnaconda!!.rootZ
                            else -> steward.z
                        }
                        val hdx = ag.rootX - hazX
                        val hdz = ag.rootZ - hazZ
                        val hDist = hypot(hdx, hdz).coerceAtLeast(0.1f)
                        ag.activeBehavior = AnimalBehaviorId.FLY_SOAR
                        ag.activeTaskStage = if (pumaNearBird || anacondaNearBird) "ALARM_FLIGHT_FROM_PREDATOR" else "WING_FLAP_TAKEOFF"
                        ag.activeTargetX = (ag.rootX + (hdx / hDist) * 7.5f).coerceIn(2.0f, wxMax)
                        ag.activeTargetZ = (ag.rootZ + (hdz / hDist) * 7.5f).coerceIn(2.0f, wzMax)
                    } else if (avSlot == 0 || avSlot == 2 || avSlot == 3) {
                        st.mode = AnimalPostureMode.STAND_STILL_ALERT
                        ag.activeBehavior = AnimalBehaviorId.REST
                        ag.activeTaskStage = if (isWader) "HERON_STATUE_STALK" else "SELF_GROOM_PREEN"
                        ag.activeTargetX = ag.rootX
                        ag.activeTargetZ = ag.rootZ
                    } else if (avSlot == 1) {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.BATHE_SPLASH
                        ag.activeTaskStage = "WING_FLAP_STRETCH"
                        ag.waterSplashIntensity = 0.55f
                    } else if (sp.contains("ardea") && avSlot == 2) {
                        st.mode = AnimalPostureMode.ACTIVE_GAIT
                        ag.activeBehavior = AnimalBehaviorId.FEED
                        ag.activeTaskStage = "HERON_STALK_SHALLWS"
                        ag.activeTargetX = (reg.worldExtentX() * 0.36f).coerceIn(2.0f, wxMax)
                        ag.activeTargetZ = (reg.worldExtentZ() * 0.38f).coerceIn(2.0f, wzMax)
                    } else {
                        st.mode = AnimalPostureMode.BED_DOWN_REST
                        ag.activeTaskStage = "PERCH_REST_QUIET"
                    }
                } else {
                    ag.activeTaskStage = "ACTIVE_WING_FLAP_FLIGHT"
                }
            }
        }
    }

    /**
     * Post-kinematics anatomical posture sculptor: smoothly blends 3D world bone positions into authentic
     * sitting, bedded-down, clover-nibbling, bush-crouching, Steward-gaze-tracking, and turtle-walking/tucking poses!
     */
    fun postStepSculptRestingSittingAndAwarenessPoses(
        animals: List<AnimalStructuralGraph>,
        steward: StewardTraversalState,
        flora: GroveCollisionAndEffectsEngine,
        reg: GroveFieldRegistry,
        simTimeSec: Float,
        dt: Float,
    ) {
        val activeBiomePose = SenviaNoaaBiomeAndWorldManager.activeBiome
        for (ag in animals) {
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, activeBiomePose)) continue
            val st = stateFor(ag.animalId)
            val sp = ag.species.speciesId
            val groundY = reg.terrainHeightAt(ag.rootX, ag.rootZ)
            val standH = ag.effectiveShoulderHeightM()
            val fwdX = cos(ag.headingRad)
            val fwdZ = sin(ag.headingRad)
            val rightX = -fwdZ
            val rightZ = fwdX

            val targetBlend = when (st.mode) {
                AnimalPostureMode.SIT_UPRIGHT,
                AnimalPostureMode.BED_DOWN_REST,
                AnimalPostureMode.HIDE_IN_BUSH,
                AnimalPostureMode.HIDE_SHELL_TUCK,
                AnimalPostureMode.FORAGE_CLOVER,
                AnimalPostureMode.STAND_STILL_ALERT -> 1.0f
                else -> 0.0f
            }
            st.postureBlend = (st.postureBlend + (targetBlend - st.postureBlend) * min(1.0f, dt * 5.2f)).coerceIn(0f, 1f)

            // Compute smoothed head-yaw gaze angle toward Steward or nearby heterospecific neighbor
            var targetGazeYaw = 0f
            if (st.awareOfSteward || st.hasGazeTarget) {
                val tgtX = if (st.hasGazeTarget) st.gazeTargetX else steward.x
                val tgtZ = if (st.hasGazeTarget) st.gazeTargetZ else steward.z
                val toTargetRad = atan2(tgtZ - ag.rootZ, tgtX - ag.rootX)
                var diff = (toTargetRad - ag.headingRad) % (2.0f * PI.toFloat())
                if (diff > PI.toFloat()) diff -= 2.0f * PI.toFloat()
                if (diff < -PI.toFloat()) diff += 2.0f * PI.toFloat()
                targetGazeYaw = diff.coerceIn(-0.92f, 0.92f)
            }
            st.smoothGazeYawRad += (targetGazeYaw - st.smoothGazeYawRad) * min(1.0f, dt * 6.0f)
            val gazeYawOffset = st.smoothGazeYawRad

            // A) WESTERN POND / MEADOW TURTLE (`actinemys_marmorata`) 3D Bone Placement
            if (sp.contains("actinemys") && ag.bones.size >= 18) {
                val hw = reg.waterDepthAt(ag.rootX, ag.rootZ)
                val baseShellY = if (hw > 0.09f) (groundY + hw - 0.025f) else (groundY + 0.032f)
                ag.rootY = baseShellY + 0.035f
                ag.rootVx *= 0.82f
                ag.rootVz *= 0.82f
                if (st.mode == AnimalPostureMode.HIDE_SHELL_TUCK || st.mode == AnimalPostureMode.BED_DOWN_REST) {
                    ag.rootVx = 0f
                    ag.rootVz = 0f
                }

                val b0 = ag.bones[0]
                val b1 = ag.bones[1]
                val b2 = ag.bones[2]
                val b3 = ag.bones[3]
                val b4 = ag.bones[4]

                // Carapace axial spine (0.21 m total shell span)
                b0.startX = ag.rootX - fwdX * 0.095f
                b0.startY = baseShellY + 0.018f
                b0.startZ = ag.rootZ - fwdZ * 0.095f
                b0.endX = ag.rootX - fwdX * 0.025f
                b0.endY = baseShellY + 0.048f
                b0.endZ = ag.rootZ - fwdZ * 0.025f

                b1.startX = b0.endX; b1.startY = b0.endY; b1.startZ = b0.endZ
                b1.endX = ag.rootX + fwdX * 0.045f
                b1.endY = baseShellY + 0.056f
                b1.endZ = ag.rootZ + fwdZ * 0.045f

                b2.startX = b1.endX; b2.startY = b1.endY; b2.startZ = b1.endZ
                b2.endX = ag.rootX + fwdX * 0.102f
                b2.endY = baseShellY + 0.032f
                b2.endZ = ag.rootZ + fwdZ * 0.102f

                val tuck = st.shellTuckFraction.coerceIn(0f, 1f)
                val neckExt = (1.0f - 0.90f * tuck)
                val nibbleDip = if (st.mode == AnimalPostureMode.FORAGE_CLOVER) (-0.016f + 0.007f * sin(st.chewPhaseRad)) else 0.012f
                val headDirX = cos(ag.headingRad + gazeYawOffset * 0.65f)
                val headDirZ = sin(ag.headingRad + gazeYawOffset * 0.65f)

                b3.startX = b2.endX; b3.startY = b2.endY; b3.startZ = b2.endZ
                b3.endX = b2.endX + headDirX * 0.045f * neckExt
                b3.endY = (baseShellY + 0.042f + nibbleDip * neckExt).coerceAtLeast(groundY + 0.014f)
                b3.endZ = b2.endZ + headDirZ * 0.045f * neckExt

                b4.startX = b3.endX; b4.startY = b3.endY; b4.startZ = b3.endZ
                b4.endX = b3.endX + headDirX * 0.040f * neckExt
                b4.endY = (b3.endY - 0.005f + nibbleDip * 0.5f).coerceAtLeast(groundY + 0.012f)
                b4.endZ = b3.endZ + headDirZ * 0.040f * neckExt

                val spd = sqrt(ag.rootVx * ag.rootVx + ag.rootVz * ag.rootVz)
                val walkAmp = if (spd > 0.02f && tuck < 0.25f) 0.032f else 0.0f
                for (L in 0 until 4) {
                    val uId = 5 + L * 3
                    val mId = 6 + L * 3
                    val tId = 7 + L * 3
                    val isFront = (L < 2)
                    val side = if (L % 2 == 0) -1f else 1f
                    val diagPhase = ag.gaitPhaseRad + (if (L == 0 || L == 3) 0f else PI.toFloat())
                    val stride = sin(diagPhase) * walkAmp
                    val lift = max(0f, cos(diagPhase)) * walkAmp * 0.45f

                    val ax = if (isFront) (ag.rootX + fwdX * 0.068f) else (ag.rootX - fwdX * 0.068f)
                    val az = if (isFront) (ag.rootZ + fwdZ * 0.068f) else (ag.rootZ - fwdZ * 0.068f)
                    val spread = (0.088f * (1.0f - 0.78f * tuck))
                    val bu = ag.bones[uId]
                    val bm = ag.bones[mId]
                    val bt = ag.bones[tId]

                    bu.startX = ax + rightX * side * 0.042f
                    bu.startY = baseShellY + 0.022f
                    bu.startZ = az + rightZ * side * 0.042f
                    bu.endX = ax + rightX * side * (spread * 0.75f) + fwdX * stride * 0.6f
                    bu.endY = baseShellY + 0.016f + lift
                    bu.endZ = az + rightZ * side * (spread * 0.75f) + fwdZ * stride * 0.6f

                    bm.startX = bu.endX; bm.startY = bu.endY; bm.startZ = bu.endZ
                    bm.endX = ax + rightX * side * spread + fwdX * stride
                    bm.endY = groundY + 0.008f + lift
                    bm.endZ = az + rightZ * side * spread + fwdZ * stride

                    bt.startX = bm.endX; bt.startY = bm.endY; bt.startZ = bm.endZ
                    bt.endX = bm.endX + fwdX * (0.022f * neckExt) + rightX * side * 0.010f
                    bt.endY = groundY + 0.004f + lift
                    bt.endZ = bm.endZ + fwdZ * (0.022f * neckExt) + rightZ * side * 0.010f
                    bt.inGroundContact = (lift <= 0.003f && hw < 0.09f)
                }
                val bTail = ag.bones[17]
                bTail.startX = b0.startX; bTail.startY = b0.startY; bTail.startZ = b0.startZ
                bTail.endX = b0.startX - fwdX * (0.042f * neckExt)
                bTail.endY = groundY + 0.010f
                bTail.endZ = b0.startZ - fwdZ * (0.042f * neckExt)
                continue
            }

            // B) COLUMBIAN BLACK-TAILED DEER (`odocoileus`): Bedded / Sitting Rest Pose on Meadow Grass + Steward Head Gaze
            if (sp.contains("odocoileus") && ag.bones.size >= 17) {
                if (st.mode == AnimalPostureMode.BED_DOWN_REST && st.postureBlend > 0.05f) {
                    val b = st.postureBlend
                    ag.rootVx *= (1.0f - 0.85f * b)
                    ag.rootVz *= (1.0f - 0.85f * b)
                    val breath = 0.008f * sin(simTimeSec * 1.9f + ag.animalId.hashCode())
                    val bedPelvisY = groundY + standH * 0.30f + breath
                    val bedChestY = groundY + standH * 0.35f + breath
                    ag.rootY = ag.rootY * (1f - b) + bedPelvisY * b

                    val bPelvis = ag.bones[0]
                    val bLumbar = ag.bones[1]
                    val bThorax = ag.bones[2]
                    val bNeck = ag.bones[3]
                    val bHead = ag.bones[4]
                    val bodyLen = (bPelvis.lengthM + bLumbar.lengthM + bThorax.lengthM).coerceAtLeast(0.45f)

                    val rumpX = ag.rootX - fwdX * bodyLen * 0.48f
                    val rumpZ = ag.rootZ - fwdZ * bodyLen * 0.48f
                    val chestX = ag.rootX + fwdX * bodyLen * 0.46f
                    val chestZ = ag.rootZ + fwdZ * bodyLen * 0.46f

                    bPelvis.startX = lerpF(bPelvis.startX, rumpX, b)
                    bPelvis.startY = lerpF(bPelvis.startY, bedPelvisY, b)
                    bPelvis.startZ = lerpF(bPelvis.startZ, rumpZ, b)
                    bPelvis.endX = lerpF(bPelvis.endX, ag.rootX - fwdX * bodyLen * 0.16f, b)
                    bPelvis.endY = lerpF(bPelvis.endY, bedPelvisY + 0.02f, b)
                    bPelvis.endZ = lerpF(bPelvis.endZ, ag.rootZ - fwdZ * bodyLen * 0.16f, b)

                    bLumbar.startX = bPelvis.endX; bLumbar.startY = bPelvis.endY; bLumbar.startZ = bPelvis.endZ
                    bLumbar.endX = lerpF(bLumbar.endX, ag.rootX + fwdX * bodyLen * 0.16f, b)
                    bLumbar.endY = lerpF(bLumbar.endY, 0.5f * (bedPelvisY + bedChestY) + 0.02f, b)
                    bLumbar.endZ = lerpF(bLumbar.endZ, ag.rootZ + fwdZ * bodyLen * 0.16f, b)

                    bThorax.startX = bLumbar.endX; bThorax.startY = bLumbar.endY; bThorax.startZ = bLumbar.endZ
                    bThorax.endX = lerpF(bThorax.endX, chestX, b)
                    bThorax.endY = lerpF(bThorax.endY, bedChestY, b)
                    bThorax.endZ = lerpF(bThorax.endZ, chestZ, b)

                    // Graceful upright resting neck + calm gaze toward Steward if nearby
                    val lookDirX = cos(ag.headingRad + gazeYawOffset * 0.75f)
                    val lookDirZ = sin(ag.headingRad + gazeYawOffset * 0.75f)
                    bNeck.startX = bThorax.endX; bNeck.startY = bThorax.endY; bNeck.startZ = bThorax.endZ
                    bNeck.endX = lerpF(bNeck.endX, chestX + lookDirX * bNeck.lengthM * 0.44f, b)
                    bNeck.endY = lerpF(bNeck.endY, bedChestY + bNeck.lengthM * 0.86f, b)
                    bNeck.endZ = lerpF(bNeck.endZ, chestZ + lookDirZ * bNeck.lengthM * 0.44f, b)

                    bHead.startX = bNeck.endX; bHead.startY = bNeck.endY; bHead.startZ = bNeck.endZ
                    bHead.endX = lerpF(bHead.endX, bNeck.endX + lookDirX * bHead.lengthM * 0.94f, b)
                    bHead.endY = lerpF(bHead.endY, bNeck.endY - bHead.lengthM * 0.16f, b)
                    bHead.endZ = lerpF(bHead.endZ, bNeck.endZ + lookDirZ * bHead.lengthM * 0.94f, b)

                    // Fold all 4 legs neatly tucked beneath the bedded deer torso!
                    for (L in 0 until 4) {
                        val uId = 5 + L * 3
                        val mId = 6 + L * 3
                        val tId = 7 + L * 3
                        val isFront = (L < 2)
                        val side = if (L % 2 == 0) -1f else 1f
                        val latOff = side * standH * 0.15f
                        val bu = ag.bones[uId]
                        val bm = ag.bones[mId]
                        val bt = ag.bones[tId]

                        val anchorX = if (isFront) chestX else (rumpX + fwdX * 0.08f)
                        val anchorY = if (isFront) bedChestY else bedPelvisY
                        val anchorZ = if (isFront) chestZ else (rumpZ + fwdZ * 0.08f)

                        bu.startX = anchorX + rightX * latOff
                        bu.startY = anchorY
                        bu.startZ = anchorZ + rightZ * latOff

                        val kneeX = anchorX + fwdX * (if (isFront) 0.14f else 0.18f) + rightX * (latOff * 1.25f)
                        val kneeZ = anchorZ + fwdZ * (if (isFront) 0.14f else 0.18f) + rightZ * (latOff * 1.25f)
                        val kneeY = groundY + 0.045f
                        bu.endX = lerpF(bu.endX, kneeX, b)
                        bu.endY = lerpF(bu.endY, kneeY, b)
                        bu.endZ = lerpF(bu.endZ, kneeZ, b)

                        bm.startX = bu.endX; bm.startY = bu.endY; bm.startZ = bu.endZ
                        val hockX = kneeX + fwdX * (if (isFront) -0.15f else -0.14f)
                        val hockZ = kneeZ + fwdZ * (if (isFront) -0.15f else -0.14f)
                        bm.endX = lerpF(bm.endX, hockX, b)
                        bm.endY = lerpF(bm.endY, groundY + 0.025f, b)
                        bm.endZ = lerpF(bm.endZ, hockZ, b)

                        bt.startX = bm.endX; bt.startY = bm.endY; bt.startZ = bm.endZ
                        bt.endX = lerpF(bt.endX, hockX + fwdX * (if (isFront) -0.06f else 0.12f), b)
                        bt.endY = lerpF(bt.endY, groundY + 0.015f, b)
                        bt.endZ = lerpF(bt.endZ, hockZ + fwdZ * (if (isFront) -0.06f else 0.12f), b)
                    }
                } else if ((st.awareOfSteward || st.hasGazeTarget) && ag.bones.size >= 5) {
                    applyHeadGazeTurn(ag, gazeYawOffset)
                }
                continue
            }

            // C) CASCADE RED FOX (`vulpes`): Upright Haunch Sitting Pose (`SIT_UPRIGHT`) with Tail Wrapped Around Front Paws!
            if (sp.contains("vulpes") && ag.bones.size >= 20) {
                if (st.mode == AnimalPostureMode.SIT_UPRIGHT && st.postureBlend > 0.05f) {
                    val b = st.postureBlend
                    ag.rootVx *= (1.0f - 0.88f * b)
                    ag.rootVz *= (1.0f - 0.88f * b)
                    val breath = 0.005f * sin(simTimeSec * 2.4f)
                    val haunchY = groundY + standH * 0.28f
                    val chestY = groundY + standH * 0.88f + breath
                    ag.rootY = lerpF(ag.rootY, groundY + standH * 0.54f, b)

                    val bPelvis = ag.bones[0]
                    val bLumbar = ag.bones[1]
                    val bThorax = ag.bones[2]
                    val bNeck = ag.bones[3]
                    val bHead = ag.bones[4]

                    val sitRumpX = ag.rootX - fwdX * 0.14f
                    val sitRumpZ = ag.rootZ - fwdZ * 0.14f
                    val sitChestX = ag.rootX + fwdX * 0.12f
                    val sitChestZ = ag.rootZ + fwdZ * 0.12f

                    bPelvis.startX = lerpF(bPelvis.startX, sitRumpX, b)
                    bPelvis.startY = lerpF(bPelvis.startY, haunchY, b)
                    bPelvis.startZ = lerpF(bPelvis.startZ, sitRumpZ, b)
                    bPelvis.endX = lerpF(bPelvis.endX, ag.rootX - fwdX * 0.05f, b)
                    bPelvis.endY = lerpF(bPelvis.endY, haunchY + standH * 0.18f, b)
                    bPelvis.endZ = lerpF(bPelvis.endZ, ag.rootZ - fwdZ * 0.05f, b)

                    bLumbar.startX = bPelvis.endX; bLumbar.startY = bPelvis.endY; bLumbar.startZ = bPelvis.endZ
                    bLumbar.endX = lerpF(bLumbar.endX, ag.rootX + fwdX * 0.04f, b)
                    bLumbar.endY = lerpF(bLumbar.endY, haunchY + standH * 0.40f, b)
                    bLumbar.endZ = lerpF(bLumbar.endZ, ag.rootZ + fwdZ * 0.04f, b)

                    bThorax.startX = bLumbar.endX; bThorax.startY = bLumbar.endY; bThorax.startZ = bLumbar.endZ
                    bThorax.endX = lerpF(bThorax.endX, sitChestX, b)
                    bThorax.endY = lerpF(bThorax.endY, chestY, b)
                    bThorax.endZ = lerpF(bThorax.endZ, sitChestZ, b)

                    val lookDirX = cos(ag.headingRad + gazeYawOffset * 0.85f)
                    val lookDirZ = sin(ag.headingRad + gazeYawOffset * 0.85f)
                    bNeck.startX = bThorax.endX; bNeck.startY = bThorax.endY; bNeck.startZ = bThorax.endZ
                    bNeck.endX = lerpF(bNeck.endX, sitChestX + lookDirX * 0.07f, b)
                    bNeck.endY = lerpF(bNeck.endY, chestY + standH * 0.30f, b)
                    bNeck.endZ = lerpF(bNeck.endZ, sitChestZ + lookDirZ * 0.07f, b)

                    bHead.startX = bNeck.endX; bHead.startY = bNeck.endY; bHead.startZ = bNeck.endZ
                    bHead.endX = lerpF(bHead.endX, bNeck.endX + lookDirX * 0.14f, b)
                    bHead.endY = lerpF(bHead.endY, bNeck.endY - 0.015f, b)
                    bHead.endZ = lerpF(bHead.endZ, bNeck.endZ + lookDirZ * 0.14f, b)

                    // Forelegs (L=0,1) planted straight & vertical supporting upright chest; Hindlegs (L=2,3) folded on haunches!
                    for (L in 0 until 4) {
                        val uId = 5 + L * 3
                        val mId = 6 + L * 3
                        val tId = 7 + L * 3
                        val side = if (L % 2 == 0) -1f else 1f
                        val lat = side * 0.055f
                        val bu = ag.bones[uId]
                        val bm = ag.bones[mId]
                        val bt = ag.bones[tId]

                        if (L < 2) {
                            val pawX = sitChestX + fwdX * 0.05f + rightX * lat
                            val pawZ = sitChestZ + fwdZ * 0.05f + rightZ * lat
                            bu.startX = sitChestX + rightX * lat
                            bu.startY = chestY - 0.03f
                            bu.startZ = sitChestZ + rightZ * lat
                            bu.endX = lerpF(bu.endX, pawX, b)
                            bu.endY = lerpF(bu.endY, groundY + (chestY - groundY) * 0.52f, b)
                            bu.endZ = lerpF(bu.endZ, pawZ, b)

                            bm.startX = bu.endX; bm.startY = bu.endY; bm.startZ = bu.endZ
                            bm.endX = lerpF(bm.endX, pawX, b)
                            bm.endY = lerpF(bm.endY, groundY + 0.045f, b)
                            bm.endZ = lerpF(bm.endZ, pawZ, b)

                            bt.startX = bm.endX; bt.startY = bm.endY; bt.startZ = bm.endZ
                            bt.endX = lerpF(bt.endX, pawX + fwdX * 0.035f, b)
                            bt.endY = lerpF(bt.endY, groundY + 0.008f, b)
                            bt.endZ = lerpF(bt.endZ, pawZ + fwdZ * 0.035f, b)
                        } else {
                            val hipX = sitRumpX + rightX * (lat * 1.15f)
                            val hipZ = sitRumpZ + rightZ * (lat * 1.15f)
                            bu.startX = hipX; bu.startY = haunchY; bu.startZ = hipZ
                            bu.endX = lerpF(bu.endX, hipX + fwdX * 0.13f, b)
                            bu.endY = lerpF(bu.endY, groundY + 0.065f, b)
                            bu.endZ = lerpF(bu.endZ, hipZ + fwdZ * 0.13f, b)

                            bm.startX = bu.endX; bm.startY = bu.endY; bm.startZ = bu.endZ
                            bm.endX = lerpF(bm.endX, hipX + fwdX * 0.02f, b)
                            bm.endY = lerpF(bm.endY, groundY + 0.018f, b)
                            bm.endZ = lerpF(bm.endZ, hipZ + fwdZ * 0.02f, b)

                            bt.startX = bm.endX; bt.startY = bm.endY; bt.startZ = bm.endZ
                            bt.endX = lerpF(bt.endX, hipX + fwdX * 0.14f, b)
                            bt.endY = lerpF(bt.endY, groundY + 0.008f, b)
                            bt.endZ = lerpF(bt.endZ, hipZ + fwdZ * 0.14f, b)
                        }
                    }

                    // Wrap bushy white-tipped fox tail (17..19) gracefully along the ground toward front paws!
                    val t17 = ag.bones[17]
                    val t18 = ag.bones[18]
                    val t19 = ag.bones[19]
                    t17.startX = sitRumpX; t17.startY = groundY + 0.035f; t17.startZ = sitRumpZ
                    t17.endX = lerpF(t17.endX, sitRumpX - fwdX * 0.08f + rightX * 0.11f, b)
                    t17.endY = lerpF(t17.endY, groundY + 0.028f, b)
                    t17.endZ = lerpF(t17.endZ, sitRumpZ - fwdZ * 0.08f + rightZ * 0.11f, b)

                    t18.startX = t17.endX; t18.startY = t17.endY; t18.startZ = t17.endZ
                    t18.endX = lerpF(t18.endX, ag.rootX + rightX * 0.16f + fwdX * 0.04f, b)
                    t18.endY = lerpF(t18.endY, groundY + 0.025f, b)
                    t18.endZ = lerpF(t18.endZ, ag.rootZ + rightZ * 0.16f + fwdZ * 0.04f, b)

                    t19.startX = t18.endX; t19.startY = t18.endY; t19.startZ = t18.endZ
                    t19.endX = lerpF(t19.endX, sitChestX + fwdX * 0.10f + rightX * 0.08f, b)
                    t19.endY = lerpF(t19.endY, groundY + 0.026f, b)
                    t19.endZ = lerpF(t19.endZ, sitChestZ + fwdZ * 0.10f + rightZ * 0.08f, b)
                } else if (st.mode == AnimalPostureMode.BED_DOWN_REST && st.postureBlend > 0.05f) {
                    // Curled sleeping fox pose inside Fox Den or sunny clearing!
                    val b = st.postureBlend
                    ag.rootVx *= (1.0f - 0.92f * b)
                    ag.rootVz *= (1.0f - 0.92f * b)
                    val breath = 0.005f * sin(simTimeSec * 1.6f)
                    val floorY = groundY + standH * 0.22f + breath
                    ag.rootY = lerpF(ag.rootY, floorY, b)
                    val bP = ag.bones[0]; val bL = ag.bones[1]; val bT = ag.bones[2]; val bN = ag.bones[3]; val bH = ag.bones[4]
                    val rumpX = ag.rootX - fwdX * 0.16f - rightX * 0.06f
                    val rumpZ = ag.rootZ - fwdZ * 0.16f - rightZ * 0.06f
                    val chestX = ag.rootX + fwdX * 0.12f - rightX * 0.04f
                    val chestZ = ag.rootZ + fwdZ * 0.12f - rightZ * 0.04f
                    bP.startX = lerpF(bP.startX, rumpX, b); bP.startY = lerpF(bP.startY, floorY, b); bP.startZ = lerpF(bP.startZ, rumpZ, b)
                    bP.endX = lerpF(bP.endX, ag.rootX - fwdX * 0.04f, b); bP.endY = lerpF(bP.endY, floorY + 0.01f, b); bP.endZ = lerpF(bP.endZ, ag.rootZ - fwdZ * 0.04f, b)
                    bL.startX = bP.endX; bL.startY = bP.endY; bL.startZ = bP.endZ
                    bL.endX = lerpF(bL.endX, ag.rootX + fwdX * 0.04f - rightX * 0.03f, b); bL.endY = lerpF(bL.endY, floorY + 0.02f, b); bL.endZ = lerpF(bL.endZ, ag.rootZ + fwdZ * 0.04f - rightZ * 0.03f, b)
                    bT.startX = bL.endX; bT.startY = bL.endY; bT.startZ = bL.endZ
                    bT.endX = lerpF(bT.endX, chestX, b); bT.endY = lerpF(bT.endY, floorY + 0.03f, b); bT.endZ = lerpF(bT.endZ, chestZ, b)
                    bN.startX = bT.endX; bN.startY = bT.endY; bN.startZ = bT.endZ
                    bN.endX = lerpF(bN.endX, chestX + rightX * 0.10f, b); bN.endY = lerpF(bN.endY, floorY + 0.05f, b); bN.endZ = lerpF(bN.endZ, chestZ + rightZ * 0.10f, b)
                    bH.startX = bN.endX; bH.startY = bN.endY; bH.startZ = bN.endZ
                    bH.endX = lerpF(bH.endX, bN.endX - fwdX * 0.10f + rightX * 0.08f, b); bH.endY = lerpF(bH.endY, floorY + 0.03f, b); bH.endZ = lerpF(bH.endZ, bN.endZ - fwdZ * 0.10f + rightZ * 0.08f, b)
                    for (L in 0 until 4) {
                        val uId = 5 + L * 3; val mId = 6 + L * 3; val tId = 7 + L * 3
                        val ax = if (L < 2) chestX else rumpX
                        val az = if (L < 2) chestZ else rumpZ
                        val side = if (L % 2 == 0) -0.04f else 0.06f
                        val bu = ag.bones[uId]; val bm = ag.bones[mId]; val bt = ag.bones[tId]
                        bu.startX = ax; bu.startY = floorY; bu.startZ = az
                        bu.endX = lerpF(bu.endX, ax + rightX * side, b); bu.endY = lerpF(bu.endY, groundY + 0.03f, b); bu.endZ = lerpF(bu.endZ, az + rightZ * side, b)
                        bm.startX = bu.endX; bm.startY = bu.endY; bm.startZ = bu.endZ
                        bm.endX = lerpF(bm.endX, ag.rootX + rightX * (side + 0.06f), b); bm.endY = lerpF(bm.endY, groundY + 0.02f, b); bm.endZ = lerpF(bm.endZ, ag.rootZ + rightZ * (side + 0.06f), b)
                        bt.startX = bm.endX; bt.startY = bm.endY; bt.startZ = bm.endZ
                        bt.endX = lerpF(bt.endX, ag.rootX + rightX * (side + 0.08f), b); bt.endY = lerpF(bt.endY, groundY + 0.015f, b); bt.endZ = lerpF(bt.endZ, ag.rootZ + rightZ * (side + 0.08f), b)
                    }
                    // Bushy tail curled over nose & forepaws for warmth!
                    val t17 = ag.bones[17]; val t18 = ag.bones[18]; val t19 = ag.bones[19]
                    t17.startX = rumpX; t17.startY = groundY + 0.03f; t17.startZ = rumpZ
                    t17.endX = lerpF(t17.endX, ag.rootX - fwdX * 0.04f + rightX * 0.14f, b); t17.endY = lerpF(t17.endY, groundY + 0.032f, b); t17.endZ = lerpF(t17.endZ, ag.rootZ - fwdZ * 0.04f + rightZ * 0.14f, b)
                    t18.startX = t17.endX; t18.startY = t17.endY; t18.startZ = t17.endZ
                    t18.endX = lerpF(t18.endX, chestX + rightX * 0.16f, b); t18.endY = lerpF(t18.endY, groundY + 0.034f, b); t18.endZ = lerpF(t18.endZ, chestZ + rightZ * 0.16f, b)
                    t19.startX = t18.endX; t19.startY = t18.endY; t19.startZ = t18.endZ
                    t19.endX = lerpF(t19.endX, bH.endX + fwdX * 0.04f, b); t19.endY = lerpF(t19.endY, groundY + 0.042f, b); t19.endZ = lerpF(t19.endZ, bH.endZ + fwdZ * 0.04f, b)
                } else if ((st.awareOfSteward || st.hasGazeTarget) && ag.bones.size >= 5) {
                    applyHeadGazeTurn(ag, gazeYawOffset)
                }
                continue
            }

            // D) MEADOW BUNNY (`sylvilagus`): Grounded Still Alert, Clover-Eating Nibble, Low Bush-Hide Crouch & Loaf Rest!
            if (sp.contains("sylvilagus") && ag.bones.size >= 17) {
                val isStationaryPose = (st.mode == AnimalPostureMode.STAND_STILL_ALERT ||
                    st.mode == AnimalPostureMode.FORAGE_CLOVER ||
                    st.mode == AnimalPostureMode.BED_DOWN_REST ||
                    st.mode == AnimalPostureMode.HIDE_IN_BUSH) &&
                    sqrt(ag.rootVx * ag.rootVx + ag.rootVz * ag.rootVz) < 0.25f

                if (isStationaryPose) {
                    // Guarantee zero residual bouncing when standing still, eating clover, loafing, or hiding in a bush!
                    ag.inBallisticFreeFall = false
                    ag.hopStanceTimerSec = 0f
                    ag.rootVy = 0f
                    ag.airborneAltitudeM = 0f

                    val crouchFactor = when (st.mode) {
                        AnimalPostureMode.HIDE_IN_BUSH -> 0.52f
                        AnimalPostureMode.BED_DOWN_REST -> 0.58f
                        AnimalPostureMode.FORAGE_CLOVER -> 0.72f
                        else -> 0.88f
                    }
                    val baseTorsoY = groundY + standH * crouchFactor
                    ag.rootY = baseTorsoY

                    val bPelvis = ag.bones[0]
                    val bLumbar = ag.bones[1]
                    val bThorax = ag.bones[2]
                    val bNeck = ag.bones[3]
                    val bHead = ag.bones[4]

                    val b = st.postureBlend.coerceIn(0.10f, 1.0f)
                    val rumpX = ag.rootX - fwdX * 0.12f
                    val rumpZ = ag.rootZ - fwdZ * 0.12f
                    val chestX = ag.rootX + fwdX * 0.10f
                    val chestZ = ag.rootZ + fwdZ * 0.10f

                    bPelvis.startX = lerpF(bPelvis.startX, rumpX, b); bPelvis.startY = lerpF(bPelvis.startY, baseTorsoY, b); bPelvis.startZ = lerpF(bPelvis.startZ, rumpZ, b)
                    bPelvis.endX = lerpF(bPelvis.endX, ag.rootX - fwdX * 0.04f, b); bPelvis.endY = lerpF(bPelvis.endY, baseTorsoY + 0.030f, b); bPelvis.endZ = lerpF(bPelvis.endZ, ag.rootZ - fwdZ * 0.04f, b)

                    bLumbar.startX = bPelvis.endX; bLumbar.startY = bPelvis.endY; bLumbar.startZ = bPelvis.endZ
                    bLumbar.endX = lerpF(bLumbar.endX, ag.rootX + fwdX * 0.04f, b); bLumbar.endY = lerpF(bLumbar.endY, baseTorsoY + 0.036f, b); bLumbar.endZ = lerpF(bLumbar.endZ, ag.rootZ + fwdZ * 0.04f, b)

                    val chestDip = if (st.mode == AnimalPostureMode.FORAGE_CLOVER) -0.025f else 0.0f
                    bThorax.startX = bLumbar.endX; bThorax.startY = bLumbar.endY; bThorax.startZ = bLumbar.endZ
                    bThorax.endX = lerpF(bThorax.endX, chestX, b); bThorax.endY = lerpF(bThorax.endY, (baseTorsoY + 0.012f + chestDip).coerceAtLeast(groundY + 0.035f), b); bThorax.endZ = lerpF(bThorax.endZ, chestZ, b)

                    val lookDirX = cos(ag.headingRad + gazeYawOffset * 0.7f)
                    val lookDirZ = sin(ag.headingRad + gazeYawOffset * 0.7f)
                    bNeck.startX = bThorax.endX; bNeck.startY = bThorax.endY; bNeck.startZ = bThorax.endZ

                    if (st.mode == AnimalPostureMode.FORAGE_CLOVER) {
                        // Head lowered directly into clover blossoms with gentle rhythmic nibble!
                        val nibbleY = 0.009f * sin(st.chewPhaseRad)
                        bNeck.endX = lerpF(bNeck.endX, chestX + lookDirX * 0.055f, b)
                        bNeck.endY = lerpF(bNeck.endY, (groundY + 0.055f + nibbleY).coerceAtLeast(groundY + 0.030f), b)
                        bNeck.endZ = lerpF(bNeck.endZ, chestZ + lookDirZ * 0.055f, b)

                        bHead.startX = bNeck.endX; bHead.startY = bNeck.endY; bHead.startZ = bNeck.endZ
                        bHead.endX = lerpF(bHead.endX, bNeck.endX + lookDirX * 0.068f, b)
                        bHead.endY = lerpF(bHead.endY, (groundY + 0.026f + nibbleY).coerceAtLeast(groundY + 0.016f), b)
                        bHead.endZ = lerpF(bHead.endZ, bNeck.endZ + lookDirZ * 0.068f, b)
                    } else if (st.mode == AnimalPostureMode.HIDE_IN_BUSH) {
                        // Tucked low & still inside bush cover
                        bNeck.endX = lerpF(bNeck.endX, chestX + lookDirX * 0.045f, b)
                        bNeck.endY = lerpF(bNeck.endY, baseTorsoY + 0.028f, b)
                        bNeck.endZ = lerpF(bNeck.endZ, chestZ + lookDirZ * 0.045f, b)

                        bHead.startX = bNeck.endX; bHead.startY = bNeck.endY; bHead.startZ = bNeck.endZ
                        bHead.endX = lerpF(bHead.endX, bNeck.endX + lookDirX * 0.062f, b)
                        bHead.endY = lerpF(bHead.endY, baseTorsoY + 0.018f, b)
                        bHead.endZ = lerpF(bHead.endZ, bNeck.endZ + lookDirZ * 0.062f, b)
                    } else {
                        // Calm upright alert / loafing posture with subtle nose twitch
                        val twitch = 0.004f * sin(simTimeSec * 9.0f)
                        val alertRise = if (st.mode == AnimalPostureMode.STAND_STILL_ALERT) 0.065f else 0.042f
                        bNeck.endX = lerpF(bNeck.endX, chestX + lookDirX * 0.042f, b)
                        bNeck.endY = lerpF(bNeck.endY, bThorax.endY + alertRise, b)
                        bNeck.endZ = lerpF(bNeck.endZ, chestZ + lookDirZ * 0.042f, b)

                        bHead.startX = bNeck.endX; bHead.startY = bNeck.endY; bHead.startZ = bNeck.endZ
                        bHead.endX = lerpF(bHead.endX, bNeck.endX + lookDirX * 0.068f, b)
                        bHead.endY = lerpF(bHead.endY, bNeck.endY - 0.008f + twitch, b)
                        bHead.endZ = lerpF(bHead.endZ, bNeck.endZ + lookDirZ * 0.068f, b)
                    }

                    // Plant all 4 paws cleanly on the meadow grass
                    for (L in 0 until 4) {
                        val uId = 5 + L * 3
                        val mId = 6 + L * 3
                        val tId = 7 + L * 3
                        val side = if (L % 2 == 0) -1f else 1f
                        val lat = side * 0.042f
                        val bu = ag.bones[uId]
                        val bm = ag.bones[mId]
                        val bt = ag.bones[tId]
                        if (L < 2) {
                            val px = chestX + fwdX * 0.03f + rightX * lat
                            val pz = chestZ + fwdZ * 0.03f + rightZ * lat
                            bu.startX = chestX + rightX * lat; bu.startY = bThorax.endY; bu.startZ = chestZ + rightZ * lat
                            bu.endX = lerpF(bu.endX, px, b); bu.endY = lerpF(bu.endY, groundY + (bThorax.endY - groundY) * 0.45f, b); bu.endZ = lerpF(bu.endZ, pz, b)
                            bm.startX = bu.endX; bm.startY = bu.endY; bm.startZ = bu.endZ
                            bm.endX = lerpF(bm.endX, px, b); bm.endY = lerpF(bm.endY, groundY + 0.018f, b); bm.endZ = lerpF(bm.endZ, pz, b)
                            bt.startX = bm.endX; bt.startY = bm.endY; bt.startZ = bm.endZ
                            bt.endX = lerpF(bt.endX, px + fwdX * 0.030f, b); bt.endY = lerpF(bt.endY, groundY + 0.006f, b); bt.endZ = lerpF(bt.endZ, pz + fwdZ * 0.030f, b)
                        } else {
                            val hx = rumpX + rightX * (lat * 1.15f)
                            val hz = rumpZ + rightZ * (lat * 1.15f)
                            bu.startX = hx; bu.startY = bPelvis.startY; bu.startZ = hz
                            bu.endX = lerpF(bu.endX, hx + fwdX * 0.055f, b); bu.endY = lerpF(bu.endY, groundY + 0.042f, b); bu.endZ = lerpF(bu.endZ, hz + fwdZ * 0.055f, b)
                            bm.startX = bu.endX; bm.startY = bu.endY; bm.startZ = bu.endZ
                            bm.endX = lerpF(bm.endX, hx - fwdX * 0.015f, b); bm.endY = lerpF(bm.endY, groundY + 0.016f, b); bm.endZ = lerpF(bm.endZ, hz - fwdZ * 0.015f, b)
                            bt.startX = bm.endX; bt.startY = bm.endY; bt.startZ = bm.endZ
                            bt.endX = lerpF(bt.endX, hx + fwdX * 0.075f, b); bt.endY = lerpF(bt.endY, groundY + 0.006f, b); bt.endZ = lerpF(bt.endZ, hz + fwdZ * 0.075f, b)
                        }
                    }
                }
                continue
            }

            // E) AVIAN SPECIES (`corvus` Raven & `ardea` Great Blue Heron):
            //    True 3D Articulated Wing-Flapping (humerus + radius/ulna + carpometacarpus stroke) AND
            //    Self-Grooming / Preening Kinematics (`SELF_GROOM_PREEN`: beak turns & dips into lifted wing coverts & breast plumage!)
            if (ag.species.hasAerodynamicWings && ag.bones.size >= 7) {
                val isHeron = sp.contains("ardea")
                val headBoneIdx = if (isHeron && ag.bones.size > 3) 3 else 2
                val neckBoneIdx = 2
                val tailBoneIdx = 1
                val lHumIdx = if (isHeron) 4 else 3
                val lPriIdx = if (isHeron) 5 else 4
                val rHumIdx = if (isHeron) 6 else 5
                val rPriIdx = if (isHeron) 7 else 6

                if (rPriIdx < ag.bones.size) {
                    val isFlyingOrFlapping = (
                        ag.avianFlightState != AvianFlightActivityState.STANDING &&
                            ag.avianFlightState != AvianFlightActivityState.PERCHED
                        ) || ag.activeTaskStage == "WING_FLAP_STRETCH" || ag.activeTaskStage == "WING_FLAP_TAKEOFF"
                    val isGrooming = ag.activeTaskStage == "SELF_GROOM_PREEN"

                    val bKeel = ag.bones[0]
                    val shY = bKeel.endY
                    val shX = bKeel.endX
                    val shZ = bKeel.endZ
                    val wingSpanHalf = if (isHeron) 0.56f else 0.34f

                    if (isFlyingOrFlapping) {
                        // Real wingbeat rates (heron ~2.1 Hz, raven ~3.2 Hz) driven by the per-animal animation clock, which advances every step
                        // (the shared solver clock is a staircase that only updates every 3rd step, which froze and jerked the wings).
                        val flapFreq = if (isHeron) 2.1f else 3.2f
                        val ph = ag.idleClockSec * flapFreq * 2.0f * PI.toFloat() + (ag.animalId.hashCode() and 7) * 0.4f
                        val stroke = sin(ph) // +1 upstroke, -1 power downstroke
                        val upFold = if (stroke > 0f) (0.32f * stroke) else 0.05f
                        val humLen = wingSpanHalf * 0.46f
                        val priLen = wingSpanHalf * (0.54f - upFold * 0.25f)
                        val elevAng = stroke * 0.68f
                        val wristDropAng = elevAng * 1.25f - (if (stroke > 0f) 0.42f * stroke else 0f)

                        for (wSide in intArrayOf(-1, 1)) {
                            val bh = ag.bones[if (wSide < 0) lHumIdx else rHumIdx]
                            val bp = ag.bones[if (wSide < 0) lPriIdx else rPriIdx]
                            val sxW = shX + rightX * (wSide * 0.045f)
                            val szW = shZ + rightZ * (wSide * 0.045f)
                            val wrLat = cos(elevAng) * humLen
                            val wrUp = sin(elevAng) * humLen
                            val wrX = sxW + rightX * (wSide * wrLat) - fwdX * (0.03f * upFold)
                            val wrY = shY + wrUp
                            val wrZ = szW + rightZ * (wSide * wrLat) - fwdZ * (0.03f * upFold)

                            val tipLat = cos(wristDropAng) * priLen
                            val tipUp = sin(wristDropAng) * priLen
                            val tipX = wrX + rightX * (wSide * tipLat) - fwdX * (0.08f + 0.10f * upFold)
                            val tipY = wrY + tipUp
                            val tipZ = wrZ + rightZ * (wSide * tipLat) - fwdZ * (0.08f + 0.10f * upFold)

                            bh.startX = sxW; bh.startY = shY; bh.startZ = szW
                            bh.endX = wrX; bh.endY = wrY; bh.endZ = wrZ
                            bp.startX = wrX; bp.startY = wrY; bp.startZ = wrZ
                            bp.endX = tipX; bp.endY = tipY; bp.endZ = tipZ
                        }
                    } else if (isGrooming) {
                        // Self-Grooming / Preening Cycle: alternate preening left wing scapulars, right wing coverts & breast feathers!
                        ag.rootVx *= 0.25f
                        ag.rootVz *= 0.25f
                        val groomCycle = (ag.idleClockSec * 0.45f + (ag.animalId.hashCode() and 3)).toInt() % 3
                        val preenSide = when (groomCycle) {
                            0 -> -1
                            1 -> 1
                            else -> 0 // breast preening
                        }
                        val preenNibble = sin(ag.idleClockSec * 11.5f) * 0.022f
                        val bNeck = ag.bones[neckBoneIdx]
                        val bHead = ag.bones[headBoneIdx]
                        val bTail = ag.bones[tailBoneIdx]

                        // Lift the wing being preened slightly out from flank so beak reaches under the coverts!
                        for (wSide in intArrayOf(-1, 1)) {
                            val bh = ag.bones[if (wSide < 0) lHumIdx else rHumIdx]
                            val bp = ag.bones[if (wSide < 0) lPriIdx else rPriIdx]
                            val liftOut = if (wSide == preenSide) 0.14f else 0.045f
                            val liftUp = if (wSide == preenSide) 0.055f else -0.015f
                            val sxW = shX + rightX * (wSide * 0.04f)
                            val szW = shZ + rightZ * (wSide * 0.04f)
                            val wrX = sxW + rightX * (wSide * liftOut) - fwdX * 0.07f
                            val wrY = shY + liftUp
                            val wrZ = szW + rightZ * (wSide * liftOut) - fwdZ * 0.07f
                            val tipX = wrX + rightX * (wSide * liftOut * 0.6f) - fwdX * (if (isHeron) 0.22f else 0.14f)
                            val tipY = wrY - 0.04f
                            val tipZ = wrZ + rightZ * (wSide * liftOut * 0.6f) - fwdZ * (if (isHeron) 0.22f else 0.14f)
                            bh.startX = sxW; bh.startY = shY; bh.startZ = szW
                            bh.endX = wrX; bh.endY = wrY; bh.endZ = wrZ
                            bp.startX = wrX; bp.startY = wrY; bp.startZ = wrZ
                            bp.endX = tipX; bp.endY = tipY; bp.endZ = tipZ
                        }

                        // Curve neck & dip beak directly onto preened wing shoulder or breast plumage!
                        val targetPreenX = if (preenSide != 0) {
                            shX + rightX * (preenSide * 0.11f) - fwdX * 0.05f
                        } else {
                            shX + fwdX * 0.04f
                        }
                        val targetPreenY = shY + (if (preenSide != 0) 0.02f else -0.05f) + preenNibble
                        val targetPreenZ = if (preenSide != 0) {
                            shZ + rightZ * (preenSide * 0.11f) - fwdZ * 0.05f
                        } else {
                            shZ + fwdZ * 0.04f
                        }
                        bNeck.endX = 0.55f * bNeck.startX + 0.45f * targetPreenX
                        bNeck.endY = bNeck.startY + (if (isHeron) 0.11f else 0.055f)
                        bNeck.endZ = 0.55f * bNeck.startZ + 0.45f * targetPreenZ
                        bHead.startX = bNeck.endX; bHead.startY = bNeck.endY; bHead.startZ = bNeck.endZ
                        bHead.endX = targetPreenX
                        bHead.endY = targetPreenY
                        bHead.endZ = targetPreenZ

                        // Gentle tail-feather shake while preening uropygial oil gland
                        val tailShake = sin(simTimeSec * 14.0f) * 0.035f
                        bTail.endX += rightX * tailShake
                        bTail.endZ += rightZ * tailShake
                        ag.tailFlareFraction = 0.55f + 0.25f * abs(sin(simTimeSec * 5.0f))
                    }
                }
            }
        }

        // Post-Posture Solid Root Non-Penetration Re-Clamp (ensures sculpted sitting/resting bones never overlap)
        val wxMaxPost = reg.worldExtentX() - 0.85f
        val wzMaxPost = reg.worldExtentZ() - 0.85f
        val activeBiomePost = SenviaNoaaBiomeAndWorldManager.activeBiome
        for (i in animals.indices) {
            val a = animals[i]
            if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(a, activeBiomePost)) continue
            if (a.airborneAltitudeM > 1.65f) continue
            val rA = flora.animalBodyCollisionRadiusM(a)
            val sdx = a.rootX - steward.x
            val sdz = a.rootZ - steward.z
            val sMin = rA + 0.34f
            val sd2 = sdx * sdx + sdz * sdz
            if (sd2 < sMin * sMin && sd2 > 1e-6f) {
                val dSep = sqrt(sd2)
                val nx = sdx / dSep; val nz = sdz / dSep
                flora.translateAnimalAndSkeletonXZ(a, nx * (sMin - dSep), nz * (sMin - dSep), wxMaxPost, wzMaxPost)
            }
            for (j in i + 1 until animals.size) {
                val b = animals[j]
                if (!GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(b, activeBiomePost)) continue
                if (b.airborneAltitudeM > 1.65f) continue
                val minR = rA + flora.animalBodyCollisionRadiusM(b)
                val dx = b.rootX - a.rootX
                val dz = b.rootZ - a.rootZ
                val d2 = dx * dx + dz * dz
                if (d2 < minR * minR && d2 > 1e-6f) {
                    val dSep = sqrt(d2)
                    val nx = dx / dSep; val nz = dz / dSep
                    val half = 0.5f * (minR - dSep)
                    flora.translateAnimalAndSkeletonXZ(a, -nx * half, -nz * half, wxMaxPost, wzMaxPost)
                    flora.translateAnimalAndSkeletonXZ(b, nx * half, nz * half, wxMaxPost, wzMaxPost)
                }
            }
        }
    }

    private fun applyHeadGazeTurn(ag: AnimalStructuralGraph, yawOff: Float) {
        if (abs(yawOff) < 0.04f || ag.bones.size < 5) return
        val bNeck = ag.bones[3]
        val bHead = ag.bones[4]
        val lookAng = ag.headingRad + yawOff * 0.72f
        val lx = cos(lookAng)
        val lz = sin(lookAng)
        val headHoriz = sqrt((bHead.endX - bHead.startX).pow(2) + (bHead.endZ - bHead.startZ).pow(2)).coerceAtLeast(0.06f)
        bHead.startX = bNeck.endX
        bHead.startY = bNeck.endY
        bHead.startZ = bNeck.endZ
        bHead.endX = bHead.startX + lx * headHoriz
        bHead.endZ = bHead.startZ + lz * headHoriz
    }

    private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun findNearestBushIndex(flora: GroveCollisionAndEffectsEngine, wx: Float, wz: Float): Int {
        var bestIdx = -1
        var bestD2 = Float.MAX_VALUE
        for (i in flora.woodlandBushes.indices) {
            val b = flora.woodlandBushes[i]
            val dx = b.x - wx
            val dz = b.z - wz
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) {
                bestD2 = d2
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun findNearestCloverPatchIndex(flora: GroveCollisionAndEffectsEngine, wx: Float, wz: Float): Int {
        var bestIdx = -1
        var bestD2 = Float.MAX_VALUE
        for (i in flora.cloverPatches.indices) {
            val cp = flora.cloverPatches[i]
            val dx = cp.x - wx
            val dz = cp.z - wz
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) {
                bestD2 = d2
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun findRichCloverPatchIndex(flora: GroveCollisionAndEffectsEngine, wx: Float, wz: Float): Int {
        var bestIdx = -1
        var bestScore = Float.MAX_VALUE
        for (i in flora.cloverPatches.indices) {
            val cp = flora.cloverPatches[i]
            val dx = cp.x - wx
            val dz = cp.z - wz
            val dist = sqrt(dx * dx + dz * dz)
            val score = dist - cp.edibleBiomass * 3.5f
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun formatWildlifePostureSummary(animals: List<AnimalStructuralGraph>): String {
        var restingCount = 0
        var hidingCount = 0
        var cloverCount = 0
        for (ag in animals) {
            val st = states[ag.animalId] ?: continue
            when (st.mode) {
                AnimalPostureMode.SIT_UPRIGHT, AnimalPostureMode.BED_DOWN_REST, AnimalPostureMode.STAND_STILL_ALERT -> restingCount += 1
                AnimalPostureMode.HIDE_IN_BUSH, AnimalPostureMode.HIDE_SHELL_TUCK -> hidingCount += 1
                AnimalPostureMode.FORAGE_CLOVER -> cloverCount += 1
                else -> Unit
            }
        }
        return String.format(Locale.US, "Resting/Still:%d • Clover:%d • Hiding:%d", restingCount, cloverCount, hidingCount)
    }
}
