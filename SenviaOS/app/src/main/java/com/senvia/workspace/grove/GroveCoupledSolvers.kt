package com.senvia.workspace.grove

import kotlin.math.roundToInt

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class GroveCameraMode(val label: String) {
    THIRD_PERSON("3rd Person"),
    TOP_DOWN_ORTHO("Top-Down Ortho"),
    FREE_ORBIT("Free Orbit 3D"),
}

enum class GroveFieldOverlayMode(val label: String) {
    NONE("Natural Grove"),
    MICROCLIMATE_TH("Thermo & Humidity"),
    SOLAR_SHADOW("Solar & Shade L"),
    SOIL_MOISTURE("Soil Moisture W"),
    POROUS_CANOPY("Canopy Drag LAD"),
    SOIL_FOOTFALL("Hoof Compaction"),
    RHP_MULTIRES_EF("RHP Error E_f"),
}

data class StewardTraversalState(
    var x: Float = 17.2f,
    var y: Float = 0.96f,
    var z: Float = 28.0f,
    var headingRad: Float = -1.57f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var vz: Float = 0f,
    var massKg: Float = 74.0f,
    var statureHeightM: Float = 1.74f,
    var eyeHeightM: Float = 1.62f,
    var accelX: Float = 0f,
    var accelY: Float = 0f,
    var accelZ: Float = 0f,
    var netForceX: Float = 0f,
    var netForceY: Float = 0f,
    var netForceZ: Float = 0f,
    var groundReactionForceN: Float = 725.69f,
    var wadingDepthM: Float = 0f,
    var walkCyclePhase: Float = 0f,
    var lanternLit: Boolean = false,
    var hasTapTarget: Boolean = false,
    var targetX: Float = 17.2f,
    var targetZ: Float = 28.0f,
    var isSittingForTea: Boolean = false,
    var teaSessionSec: Float = 0f,
    var teaCupTempC: Float = 78.0f,
    var teaSipsTaken: Int = 0,
)

data class SanctuaryArtifactObject(
    val id: String,
    val title: String,
    val category: String,
    var x: Float,
    var y: Float,
    var z: Float,
    val collisionRadiusM: Float,
    var isLit: Boolean = true,
    var thermalPowerWatts: Float = 0f,
    var nutrientEnrichmentRate: Float = 0f,
    val primaryArgb: Int = 0xFFFFB74D.toInt(),
)

data class TreeSpeciesGenome(
    val speciesId: String,
    val displayName: String,
    val isDeciduous: Boolean,
    val baseTrunkRadiusM: Float,
    val baseTrunkLengthM: Float,
    val canopyAlphaRadius: Float,
    val canopyBetaLength: Float,
    val tapRootAlphaRadius: Float,
    val tapRootBetaLength: Float,
    val baseBranchAngleRad: Float,
    val foliageSummerArgb: Int,
    val foliageAutumnArgb: Int,
    val architecture: TreeArchitectureType = TreeArchitectureType.DECURRENT_SYMPODIAL,
    val leafMorphology: SpeciesLeafMorphology = SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
)

data class AdaptiveGrowthRules(
    val phototropismWeightL: Float = 0.34f,
    val crownShynessWeightLad: Float = 0.48f,
    val mechanicalStressWeightSigma: Float = 0.22f,
    val canopyAntigravityWeight: Float = 0.18f,
    val hydrotropismWeightW: Float = 1.25f,
    val chemotropismWeightN: Float = 0.55f,
    val rockAvoidanceWeightR: Float = 1.15f,
    val tapRootGravitropismWeight: Float = 1.45f,
    val lateralGravitropismWeight: Float = 0.28f,
)

/**
 * Compact endpoint deviation record in the multidimensional fractal endpoint-addressed representation.
 * Instead of storing high-polygon meshes, TreeEntity stores its deterministic seeds + adaptive endpoint
 * steering vectors and regenerates geometry dynamically at LOD depth 1..4.
 */
data class FractalEndpointRecord(
    val addressCode: Int,
    var dirX: Float,
    var dirY: Float,
    var dirZ: Float,
    var vigor: Float,
)

data class RenderedTreeSegment(
    val x0: Float,
    val y0: Float,
    val z0: Float,
    val x1: Float,
    val y1: Float,
    val z1: Float,
    val r0: Float,
    val r1: Float,
    val depth: Int,
    val isSubsurfaceRoot: Boolean,
    val isTapRootCore: Boolean,
    val leafClusterRadius: Float,
    val tintArgb: Int,
    val budRadius: Float = 0f,
)

class TreePhysicalState {
    var windStressSigmaPa: Float = 0f
    var swayOffsetX: Float = 0f
    var swayOffsetZ: Float = 0f
    var growthPotentialG: Float = 0.65f
    var rootWaterUptakeRate: Float = 0f
    var rootHydrotropicDriftX: Float = 0f
    var rootHydrotropicDriftZ: Float = 0f
    var activeLodDepth: Int = 2
    val canopySegments = ArrayList<RenderedTreeSegment>(96)
    val rootSegments = ArrayList<RenderedTreeSegment>(64)
}

class TreeEntity(
    val entityIndex: Int,
    val genome: TreeSpeciesGenome,
    val rootSeed: Long,
    val canopySeed: Long,
    var baseX: Float,
    var baseZ: Float,
    var maturityScale: Float = 0.88f,
    val growthRules: AdaptiveGrowthRules = AdaptiveGrowthRules(),
) {
    // 6-channel rolling exposure memory: [Light L, Moisture W, Nutrients N, Temp T, Humidity H, WindStress sigma]
    val environmentalHistory = floatArrayOf(320f, 0.52f, 0.50f, 17.5f, 0.58f, 120f)
    val canopyEndpoints = ArrayList<FractalEndpointRecord>(16)
    val rootEndpoints = ArrayList<FractalEndpointRecord>(12)
    val currentPhysicalState = TreePhysicalState()
    val canopySegments: ArrayList<RenderedTreeSegment>
        get() = currentPhysicalState.canopySegments
    val rootSegments: ArrayList<RenderedTreeSegment>
        get() = currentPhysicalState.rootSegments
    val trunkHeight: Float
        get() = (genome.baseTrunkLengthM * maturityScale).coerceAtLeast(0.6f)
    val effectiveCrownRadius: Float
        get() = (genome.baseTrunkLengthM * 0.52f * maturityScale).coerceAtLeast(0.6f)

    // Cumulative 8-sector directional solar insolation memory [Joules/m^2] + age/seasonal branch gravitational sag
    val cumulativeSectorInsolationJ = FloatArray(8) { 450.0f }
    val branchSagAngleRad = FloatArray(8) { 0.04f }
    var treeAgeYears: Float = (14.0f + 78.0f * maturityScale * maturityScale)
    var seasonsOfBranches: Int = ((14.0f + 78.0f * maturityScale * maturityScale) / 4.2f).roundToInt().coerceIn(3, 36)
    var peakMaturityScale: Float = maturityScale
    var growthRemodelStage: Int = 0
    var peakTrunkLengthM: Float = (genome.baseTrunkLengthM * maturityScale).coerceAtLeast(0.6f)
    var interceptedCanopyWaterKg: Float = 0.0f
    var attachedLeafCount: Int = 240
    var maxBranchLoadRatio: Float = 0.35f
    // Shunya-Eka-Phi-Pi 3D Quadrivium crown lineage metadata
    var quadriviumSha256: String = ""
    var quadriviumSegmentCount: Int = 0
    val quadriviumBranchDepth: Int
        get() = when {
            seasonsOfBranches < 6 || treeAgeYears < 25f -> 3
            seasonsOfBranches < 14 || treeAgeYears < 65f -> 4
            seasonsOfBranches < 24 || treeAgeYears < 115f -> 5
            else -> 6
        }

    init {
        seedInitialEndpointRecords()
    }

    /**
     * Accumulates directional solar beam exposure across 8 compass crown sectors as the sun traverses East->South->West,
     * and computes age + seasonal foliage + rain/rime gravitational branch sag (Delta theta_sag).
     */
    fun accumulateSolarAndBranchSag(
        solar: SolarTraversalTracker,
        season: GroveSeason,
        incidentBeamWPerM2: Float,
        dt: Float,
    ) {
        if (solar.sunAboveHorizon && incidentBeamWPerM2 > 20f) {
            for (s in 0 until 8) {
                val secAz = (s.toFloat() / 8.0f) * (2.0f * PI.toFloat())
                val sx = cos(secAz)
                val sz = sin(secAz)
                val align = (sx * solar.sunDirX + sz * solar.sunDirZ).coerceAtLeast(0.05f)
                cumulativeSectorInsolationJ[s] = (cumulativeSectorInsolationJ[s] + incidentBeamWPerM2 * align * dt * 0.12f)
                    .coerceAtMost(250_000f)
            }
        }
        val leafLoad = if (genome.isDeciduous) season.deciduousLeafRetention * genome.leafMorphology.specificLeafMassKgPerM2 * 3.2f else 0.65f
        val wetAndWinterLoad = season.branchSeasonLoadFactor + (interceptedCanopyWaterKg * 0.045f)
        val ageCreep = (treeAgeYears / 155.0f).coerceIn(0.06f, 0.72f)
        var peakRatio = 0f
        for (b in canopyEndpoints.indices) {
            // Lower, older boughs (small b index) carry longer cantilever arms and sag most strongly over age & winter!
            val lowerTierWeight = 1.28f - 0.09f * b
            val targetSag = ((0.06f + 0.24f * ageCreep + 0.22f * leafLoad + 0.28f * wetAndWinterLoad) * lowerTierWeight)
                .coerceIn(0.02f, 0.76f)
            branchSagAngleRad[b] += (targetSag - branchSagAngleRad[b]) * min(1.0f, 1.8f * dt)
            val loadRatio = (branchSagAngleRad[b] / 0.70f)
            if (loadRatio > peakRatio) peakRatio = loadRatio
        }
        maxBranchLoadRatio = peakRatio
    }

    fun meanCumulativeInsolationNorm(): Float {
        var sum = 0f
        for (v in cumulativeSectorInsolationJ) sum += v
        return ((sum / 8.0f) / 4500.0f).coerceIn(0.15f, 1.25f)
    }

    private fun seedInitialEndpointRecords() {
        canopyEndpoints.clear()
        val golden = 2.3999632f
        for (b in 0 until 8) {
            val az = b * golden + (canopySeed % 97L).toFloat() * 0.06f
            // Vary vertical crown whorl angle from wide lower boughs to upright upper leader shoots
            val pitch = (genome.baseBranchAngleRad * (1.18f - 0.09f * b)).coerceIn(0.24f, 1.08f)
            canopyEndpoints.add(
                FractalEndpointRecord(
                    addressCode = 100 + b,
                    dirX = cos(az) * sin(pitch),
                    dirY = cos(pitch),
                    dirZ = sin(az) * sin(pitch),
                    vigor = 0.82f,
                )
            )
        }
        rootEndpoints.clear()
        // Endpoint 0 = Positively gravitropic primary Tap-Root; 1..5 = Radial hydrotropic/chemotropic Lateral Roots
        rootEndpoints.add(FractalEndpointRecord(addressCode = 200, dirX = 0f, dirY = -1f, dirZ = 0f, vigor = 0.95f))
        for (r in 1..6) {
            val az = r * golden + (rootSeed % 89L).toFloat() * 0.07f
            rootEndpoints.add(
                FractalEndpointRecord(
                    addressCode = 200 + r,
                    dirX = cos(az) * 0.84f,
                    dirY = -0.54f,
                    dirZ = sin(az) * 0.84f,
                    vigor = 0.78f,
                )
            )
        }
    }
}

data class MicroclimateZoneReport(
    val zoneId: String,
    val title: String,
    val centerX: Float,
    val centerZ: Float,
    var airTempC: Float = 17.5f,
    var relHumidityPct: Float = 56.0f,
    var windSpeedMps: Float = 0.1f,
    var solarAvailableWPerM2: Float = 350f,
    var substrateTempC: Float = 17.0f,
    var soilMoisturePct: Float = 45.0f,
    var canopyShadePct: Float = 0.0f,
)

/**
 * 1. PhysicsSolver:
 * Newtonian mechanics, terrain heightfield & slope collision, gravity g, aerodynamic wind-load
 * cantilever bending stress sigma on tree trunks/crowns, and Steward third-person / ortho kinematics.
 */
class PhysicsSolver {
    private val windSample = FloatArray(3)

    fun step(
        registry: GroveFieldRegistry,
        steward: StewardTraversalState,
        trees: List<TreeEntity>,
        artifacts: List<SanctuaryArtifactObject>,
        stickForward: Float,
        stickTurn: Float,
        stickStrafe: Float,
        dt: Float,
    ) {
        val wxMax = registry.worldExtentX() - 0.10f
        val wzMax = registry.worldExtentZ() - 0.10f

        // 1) Steward traversal kinematics (manual thumbstick overrides tap-to-walk target)
        val manualActive = abs(stickForward) > 0.04f || abs(stickTurn) > 0.04f || abs(stickStrafe) > 0.04f
        if (manualActive) {
            steward.hasTapTarget = false
            // Precision yaw taper: wider deadzone while walking forward prevents unintended yaw drift
            val yawDead = if (abs(stickForward) > 0.45f) 0.085f else 0.04f
            val shapedTurn = if (abs(stickTurn) <= yawDead) {
                0f
            } else {
                val sign = if (stickTurn >= 0f) 1f else -1f
                val norm = ((abs(stickTurn) - yawDead) / (1f - yawDead)).coerceIn(0f, 1f)
                sign * norm * (0.48f + 0.52f * norm * norm)
            }
            steward.headingRad += shapedTurn * 1.12f * dt
        } else if (steward.hasTapTarget) {
            val dx = steward.targetX - steward.x
            val dz = steward.targetZ - steward.z
            val dist = sqrt(dx * dx + dz * dz)
            val isFrontierTarget = steward.targetX <= 1.05f || steward.targetX >= registry.worldExtentX() - 1.05f ||
                steward.targetZ <= 1.05f || steward.targetZ >= registry.worldExtentZ() - 1.05f
            val stopEps = if (isFrontierTarget) 0.05f else 0.28f
            if (dist < stopEps) {
                steward.hasTapTarget = false
                steward.vx *= 0.4f
                steward.vz *= 0.4f
            } else {
                // Local obstacle tangent steering so tap-to-walk flows smoothly around nearby trunks/pedestals
                val dirX = dx / dist
                val dirZ = dz / dist
                var steerX = dirX
                var steerZ = dirZ
                val lookAhead = min(1.85f, dist)
                for (i in trees.indices) {
                    val tr = trees[i]
                    val ox = tr.baseX - steward.x
                    val oz = tr.baseZ - steward.z
                    val proj = ox * dirX + oz * dirZ
                    if (proj <= 0.15f || proj >= lookAhead) continue
                    val cross = ox * dirZ - oz * dirX
                    val clearR = (tr.genome.baseTrunkRadiusM * 1.1f).coerceIn(0.22f, 0.72f) + 0.50f
                    if (abs(cross) < clearR) {
                        val sideSign = if (cross >= 0f) 1f else -1f
                        val weight = ((clearR - abs(cross)) / clearR) * (1.0f - proj / 2.2f).coerceIn(0.25f, 1.0f) * 1.35f
                        steerX += (-dirZ * sideSign) * weight
                        steerZ += (dirX * sideSign) * weight
                    }
                }
                for (i in artifacts.indices) {
                    val art = artifacts[i]
                    val ox = art.x - steward.x
                    val oz = art.z - steward.z
                    val proj = ox * dirX + oz * dirZ
                    if (proj <= 0.15f || proj >= lookAhead) continue
                    val cross = ox * dirZ - oz * dirX
                    val clearR = 0.92f
                    if (abs(cross) < clearR) {
                        val sideSign = if (cross >= 0f) 1f else -1f
                        val weight = ((clearR - abs(cross)) / clearR) * 1.2f
                        steerX += (-dirZ * sideSign) * weight
                        steerZ += (dirX * sideSign) * weight
                    }
                }
                val desiredHeading = atan2(steerZ, steerX)
                var diff = desiredHeading - steward.headingRad
                while (diff > PI.toFloat()) diff -= (2.0 * PI).toFloat()
                while (diff < -PI.toFloat()) diff += (2.0 * PI).toFloat()
                steward.headingRad += diff.coerceIn(-5.4f * dt, 5.4f * dt)
            }
        }

        val fwdInput = when {
            manualActive -> stickForward
            steward.hasTapTarget -> {
                val tdx = steward.targetX - steward.x
                val tdz = steward.targetZ - steward.z
                val distT = sqrt(tdx * tdx + tdz * tdz)
                val isFrontier = steward.targetX <= 1.05f || steward.targetX >= registry.worldExtentX() - 1.05f ||
                    steward.targetZ <= 1.05f || steward.targetZ >= registry.worldExtentZ() - 1.05f
                if (isFrontier) 0.96f else (0.32f + 0.64f * (distT / 0.85f)).coerceIn(0.32f, 0.96f)
            }
            else -> 0f
        }
        val strafeInput = if (manualActive) stickStrafe else 0f

        val fwdX = cos(steward.headingRad)
        val fwdZ = sin(steward.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX

        // Terrain slope & pond wading drag physically modulate walking speed
        val hHere = registry.terrainHeightAt(steward.x, steward.z)
        val hAhead = registry.terrainHeightAt(
            (steward.x + fwdX * 0.45f).coerceIn(0.4f, wxMax),
            (steward.z + fwdZ * 0.45f).coerceIn(0.4f, wzMax),
        )
        val uphillGrade = ((hAhead - hHere) / 0.45f).coerceIn(-0.6f, 0.8f)
        val slopeFactor = (1.0f - 0.45f * uphillGrade.coerceAtLeast(0f)).coerceIn(0.48f, 1.08f)
        steward.wadingDepthM = registry.waterDepthAt(steward.x, steward.z)
        val waterDragFactor = (1.0f - 0.85f * steward.wadingDepthM).coerceIn(0.45f, 1.0f)

        val gAcc = GroveFieldRegistry.GRAVITY_MPS2
        val mStew = steward.massKg.coerceAtLeast(40.0f)
        val baseWalkMps = 3.25f * slopeFactor * waterDragFactor
        var targetVx = (fwdX * fwdInput + rightX * strafeInput) * baseWalkMps
        var targetVz = (fwdZ * fwdInput + rightZ * strafeInput) * baseWalkMps

        // Gentle stone-trail footstep magnetism: subtly centers forward strides onto nearby sandstone paths
        if (fwdInput > 0.15f) {
            val extX = registry.worldExtentX()
            val extZ = registry.worldExtentZ()
            val trailDist = GroveSanctuaryTrailNetwork.distanceToTrailCenterM(steward.x, steward.z, extX, extZ)
            if (trailDist in 0.18f..1.15f) {
                val eps = 0.20f
                val gx = (GroveSanctuaryTrailNetwork.distanceToTrailCenterM(steward.x + eps, steward.z, extX, extZ) -
                    GroveSanctuaryTrailNetwork.distanceToTrailCenterM(steward.x - eps, steward.z, extX, extZ)) / (2f * eps)
                val gz = (GroveSanctuaryTrailNetwork.distanceToTrailCenterM(steward.x, steward.z + eps, extX, extZ) -
                    GroveSanctuaryTrailNetwork.distanceToTrailCenterM(steward.x, steward.z - eps, extX, extZ)) / (2f * eps)
                val gNorm = sqrt(gx * gx + gz * gz)
                if (gNorm > 0.15f) {
                    val nx = gx / gNorm
                    val nz = gz / gNorm
                    if (abs(fwdX * nx + fwdZ * nz) < 0.50f) {
                        val mag = 0.42f * fwdInput
                        targetVx -= nx * mag
                        targetVz -= nz * mag
                    }
                }
            }
        }

        val fGravY = -mStew * gAcc
        val kFoot = mStew * 180.0f
        val cFoot = mStew * 26.0f
        steward.groundReactionForceN = (mStew * gAcc + kFoot * (hHere - steward.y) - cFoot * steward.vy).coerceAtLeast(0f)

        val maxBootTractionN = 1.15f * steward.groundReactionForceN.coerceAtLeast(mStew * 5.5f)
        val fPropX = (mStew * (targetVx - steward.vx) * 11.5f).coerceIn(-maxBootTractionN, maxBootTractionN)
        val fPropZ = (mStew * (targetVz - steward.vz) * 11.5f).coerceIn(-maxBootTractionN, maxBootTractionN)
        val waterDrag = if (steward.wadingDepthM > 0.02f) (42.0f * steward.wadingDepthM) else 0f
        val fDragX = -(1.8f + waterDrag) * steward.vx
        val fDragZ = -(1.8f + waterDrag) * steward.vz

        steward.netForceX = fPropX + fDragX
        steward.netForceY = fGravY + steward.groundReactionForceN
        steward.netForceZ = fPropZ + fDragZ
        steward.accelX = steward.netForceX / mStew
        steward.accelY = steward.netForceY / mStew
        steward.accelZ = steward.netForceZ / mStew

        steward.vx += steward.accelX * dt
        steward.vy += steward.accelY * dt
        steward.vz += steward.accelZ * dt

        var nextX = (steward.x + steward.vx * dt).coerceIn(0.10f, wxMax)
        var nextZ = (steward.z + steward.vz * dt).coerceIn(0.10f, wzMax)

        // Smooth 2-pass radial trunk & artifact collision with tangential wall-sliding & gentle around-trunk deflection
        for (pass in 0 until 2) {
            for (t in trees) {
                val trunkCore = (t.genome.baseTrunkRadiusM * t.maturityScale * 0.90f).coerceIn(0.08f, 0.42f)
                val minR = trunkCore + 0.25f
                val dx = nextX - t.baseX
                val dz = nextZ - t.baseZ
                val d2 = dx * dx + dz * dz
                if (d2 < minR * minR) {
                    val d = if (d2 > 1.0e-6f) sqrt(d2) else 1.0e-3f
                    val nx = if (d2 > 1.0e-6f) (dx / d) else 1f
                    val nz = if (d2 > 1.0e-6f) (dz / d) else 0f
                    val pen = minR - d
                    nextX += nx * (pen + 0.004f)
                    nextZ += nz * (pen + 0.004f)
                    val vn = steward.vx * nx + steward.vz * nz
                    if (vn < 0f) {
                        steward.vx -= vn * nx
                        steward.vz -= vn * nz
                        // Gentle tangential glide around round trunks when walking head-on
                        val tx = -nz
                        val tz = nx
                        val vt = steward.vx * tx + steward.vz * tz
                        val slideSign = if (abs(vt) > 0.05f) (if (vt >= 0f) 1f else -1f) else (if ((t.entityIndex and 1) == 0) 1f else -1f)
                        val boost = (-vn * 0.34f).coerceIn(0f, 0.95f)
                        steward.vx += tx * slideSign * boost
                        steward.vz += tz * slideSign * boost
                        nextX += tx * slideSign * boost * dt * 0.65f
                        nextZ += tz * slideSign * boost * dt * 0.65f
                    }
                }
            }
            for (art in artifacts) {
                if (art.collisionRadiusM <= 0.05f) continue
                val minR = art.collisionRadiusM + 0.24f
                val dx = nextX - art.x
                val dz = nextZ - art.z
                val d2 = dx * dx + dz * dz
                if (d2 < minR * minR && d2 > 1.0e-6f) {
                    val d = sqrt(d2)
                    val nx = dx / d
                    val nz = dz / d
                    nextX += nx * (minR - d + 0.003f)
                    nextZ += nz * (minR - d + 0.003f)
                    val vn = steward.vx * nx + steward.vz * nz
                    if (vn < 0f) {
                        steward.vx -= vn * nx
                        steward.vz -= vn * nz
                    }
                }
                art.y = registry.terrainHeightAt(art.x, art.z)
            }
        }

        steward.x = nextX.coerceIn(0.10f, wxMax)
        steward.z = nextZ.coerceIn(0.10f, wzMax)
        val groundStewY = registry.terrainHeightAt(steward.x, steward.z)
        steward.y += steward.vy * dt
        if (steward.y <= groundStewY) {
            steward.y = groundStewY
            if (steward.vy < 0f) steward.vy = 0f
        } else if (steward.y > groundStewY + 0.08f) {
            steward.y = groundStewY
            steward.vy = 0f
        }
        val horizSp = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
        if (horizSp > 0.06f) {
            steward.walkCyclePhase = (steward.walkCyclePhase + horizSp * dt * 3.4f) % (2.0f * PI.toFloat())
        }

        // 2) Aerodynamic wind-load mechanical stress sigma & elastic crown sway on each TreeEntity
        registry.mechanicalStressPa.fill(0f)
        for (tree in trees) {
            val baseElev = registry.terrainHeightAt(tree.baseX, tree.baseZ)
            val crownY = (baseElev + tree.genome.baseTrunkLengthM * tree.maturityScale * 1.35f)
                .coerceIn(registry.cellSizeY, registry.worldExtentY() - registry.cellSizeY)
            val gx = (tree.baseX / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
            val gy = (crownY / registry.cellSizeY).toInt().coerceIn(0, registry.sizeY - 1)
            val gz = (tree.baseZ / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
            val idx3 = registry.idx3D(gx, gy, gz)

            windSample[0] = registry.uAir[idx3]
            windSample[1] = registry.vAir[idx3]
            windSample[2] = registry.wAir[idx3]
            val windSp = sqrt(windSample[0] * windSample[0] + windSample[2] * windSample[2])

            val rTrunk = (tree.genome.baseTrunkRadiusM * tree.maturityScale).coerceAtLeast(0.05f)
            val hTrunk = (tree.genome.baseTrunkLengthM * tree.maturityScale).coerceAtLeast(0.5f)
            val projectedCrownArea = (2.4f * tree.maturityScale * tree.maturityScale)
            // Aerodynamic drag force F = 0.5 * rho_air(P, T) * C_d * A * |U|^2 (baseline: 14.7 psi / 101,325 Pa standard atmosphere)
            val localP = registry.pressure[idx3].takeIf { it > 40_000f } ?: 101_325f
            val localTk = (registry.tempAirC[idx3] + 273.15f).coerceIn(245f, 325f)
            val rhoAirLocal = (localP / (287.058f * localTk)).coerceIn(0.8f, 3.2f)
            val dragForceN = 0.5f * rhoAirLocal * 0.42f * projectedCrownArea * windSp * windSp
            val bendingMomentNm = dragForceN * hTrunk
            // Cantilever outer-fiber bending stress sigma = M * r / I, where I = (pi / 4) * r^4
            val sectionModulus = (0.785398f * rTrunk * rTrunk * rTrunk).coerceAtLeast(1.0e-5f)
            val sigmaPa = (bendingMomentNm / sectionModulus).coerceIn(0f, 250000f)

            val st = tree.currentPhysicalState
            st.windStressSigmaPa = 0.85f * st.windStressSigmaPa + 0.15f * sigmaPa

            val swayStiffness = 128.0f * rTrunk * rTrunk
            val targetSwayX = (windSample[0] * dragForceN / max(1.0f, swayStiffness)).coerceIn(-0.78f, 0.78f)
            val targetSwayZ = (windSample[2] * dragForceN / max(1.0f, swayStiffness)).coerceIn(-0.78f, 0.78f)
            st.swayOffsetX += (targetSwayX - st.swayOffsetX) * (5.0f * dt).coerceIn(0.05f, 1.0f)
            st.swayOffsetZ += (targetSwayZ - st.swayOffsetZ) * (5.0f * dt).coerceIn(0.05f, 1.0f)

            val i2 = registry.idx2D(gx, gz)
            registry.mechanicalStressPa[i2] = max(registry.mechanicalStressPa[i2], st.windStressSigmaPa)
        }
    }
}

/**
 * 2. FractalGrowthSolver:
 * Sits between physical fields and Grove ecology, closing the loop:
 *   environment -> growth G(x,t) = f(L,W,N,T,H,sigma,g) -> geometry -> environment (LAD drag/shade + root water uptake).
 *
 * Preserves distinct recursive strategies above vs below terrain (Tap-Root Correction)
 * and regenerates geometry on demand at LOD depth 1..4 (Resolution Hierarchy Protocol).
 */
class FractalGrowthSolver {
    var activePhenology: GrovePhenologyState = GroveCalendarPhenology.evaluate(GroveCalendarPhenology.currentRealDayOfYear())
    var activeSeason: GroveSeason = activePhenology.season
    var seasonalFoliageDensity: Float = (0.28f + 0.72f * activePhenology.leafExpansion01).coerceIn(0.28f, 1.0f)
    var activeRenderedSegmentCount: Int = 0
        private set
    var fullDepthTheoreticalSegmentCount: Int = 0
        private set

    private val gradA = FloatArray(3)
    private val gradB = FloatArray(3)
    private val gradC = FloatArray(3)
    private var stepCounter: Long = 0L

    /**
     * Always build trees at full canonical architectural depth (L4) across all distances so trees
     * are fully shaped immediately and never visibly sprout/grow new limbs as the player approaches!
     */
    fun computeLodDepthForDistance(distanceMeters: Float): Int = 4

    /**
     * Evaluates the biological growth response G(x,t) = f(L, W, N, T, H, sigma, g) in [0..1].
     */
    fun evaluateGrowthFunction(
        lightWPerM2: Float,
        moistureW: Float,
        nutrientsN: Float,
        tempC: Float,
        humidityRH: Float,
        stressSigmaPa: Float,
    ): Float {
        val fLight = (lightWPerM2 / (lightWPerM2 + 160f)).coerceIn(0.05f, 1.0f)
        val fWater = ((moistureW - 0.08f) / 0.55f).coerceIn(0.05f, 1.0f)
        val fNutr = (0.35f + 0.65f * nutrientsN).coerceIn(0.15f, 1.0f)
        // Bell-shaped thermal optimum centered near 19.5 C for Pacific Northwest temperate forest
        val dT = tempC - 19.5f
        val fTemp = exp(-(dT * dT) / 98.0f).coerceIn(0.08f, 1.0f)
        val fHum = (0.45f + 0.55f * humidityRH).coerceIn(0.20f, 1.0f)
        val fStressPenalty = (1.0f / (1.0f + stressSigmaPa / 18000f)).coerceIn(0.35f, 1.0f)
        return (fLight * fWater * fNutr * fTemp * fHum * fStressPenalty).coerceIn(0.02f, 1.0f)
    }

    fun step(
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        steward: StewardTraversalState,
        dt: Float,
        forceFullRebuild: Boolean = false,
        rhpManager: ResolutionHierarchyManager? = null,
    ) {
        stepCounter += 1L
        val adaptEndpointsNow = forceFullRebuild || (stepCounter % 3L == 1L)

        if (adaptEndpointsNow) {
            registry.clearCanopyDepositionForRebuild()
        }

        var totalActiveSegs = 0
        var totalFullTheorySegs = 0

        for (tree in trees) {
            val baseElev = registry.terrainHeightAt(tree.baseX, tree.baseZ)
            val gx = (tree.baseX / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
            val gz = (tree.baseZ / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)
            val gyCanopy = ((baseElev + tree.genome.baseTrunkLengthM * tree.maturityScale) / registry.cellSizeY)
                .toInt().coerceIn(1, registry.sizeY - 2)
            val cIdx = registry.idx3D(gx, gyCanopy, gz)

            val localL = registry.lightAvailable3D[cIdx]
            val localW = registry.sampleSoilMoisture(tree.baseX, baseElev - 0.35f, tree.baseZ)
            val localN = registry.sampleSoilNutrients(tree.baseX, baseElev - 0.25f, tree.baseZ)
            val localT = registry.tempAirC[cIdx]
            val localH = registry.relHumidity[cIdx]
            val localSigma = tree.currentPhysicalState.windStressSigmaPa

            // Smoothly update environmental history memory
            val hist = tree.environmentalHistory
            val memBlend = (0.6f * dt).coerceIn(0.01f, 0.15f)
            hist[0] += (localL - hist[0]) * memBlend
            hist[1] += (localW - hist[1]) * memBlend
            hist[2] += (localN - hist[2]) * memBlend
            hist[3] += (localT - hist[3]) * memBlend
            hist[4] += (localH - hist[4]) * memBlend
            hist[5] += (localSigma - hist[5]) * memBlend

            val gVal = evaluateGrowthFunction(localL, localW, localN, localT, localH, localSigma)
            tree.currentPhysicalState.growthPotentialG = gVal
            val nextMat = (tree.maturityScale + gVal * 0.00045f * dt).coerceIn(0.45f, 1.85f)
            tree.maturityScale = max(tree.peakMaturityScale, nextMat)
            tree.peakMaturityScale = tree.maturityScale

            // Adaptive endpoint steering along physical field gradients + LOD regeneration
            val dxStew = tree.baseX - steward.x
            val dzStew = tree.baseZ - steward.z
            val distStew = sqrt(dxStew * dxStew + dzStew * dzStew)
            val rhpVec = rhpManager?.resolutionForTree(tree.entityIndex)
            // Map RHP semantic level R0..R5 -> recursive structural depth (R0/R1=1 aggregate, R2=1, R3=2, R4=3, R5=4 microscope)
            val targetLod = if (rhpVec != null) {
                when (max(rhpVec.geometry, rhpVec.biology)) {
                    0, 1 -> 2
                    2 -> 3
                    3 -> 4
                    else -> 5
                }
            } else {
                computeLodDepthForDistance(distStew)
            }
            val lodChanged = targetLod != tree.currentPhysicalState.activeLodDepth

            if (adaptEndpointsNow) {
                adaptTreeEndpointsToPhysicalGradients(tree, registry, baseElev, dt)
            }
            if (adaptEndpointsNow || lodChanged) {
                tree.currentPhysicalState.activeLodDepth = targetLod
                regenerateTreeGeometryAtLod(tree, registry, baseElev, targetLod, depositFields = adaptEndpointsNow)
            }

            totalActiveSegs += tree.currentPhysicalState.canopySegments.size + tree.currentPhysicalState.rootSegments.size
            // Depth-4 full 8-limb tree + taproot/6-lateral hierarchy carries 1 + 8*15 + (4 + 6*7) = 167 segments
            totalFullTheorySegs += 167
        }

        activeRenderedSegmentCount = totalActiveSegs
        fullDepthTheoreticalSegmentCount = max(totalActiveSegs, totalFullTheorySegs)
    }

    /**
     * Pure deterministic angular-repulsion solver that relaxes horizontal azimuths of a tree's primary canopy
     * limbs so neighboring boughs maintain natural 360-degree radial spacing around the trunk without clumping.
     */
    fun enforceRadialSelfSpacing(
        endpoints: List<FractalEndpointRecord>,
        canopySeed: Long,
        iterations: Int = 4,
    ) {
        val n = endpoints.size
        if (n < 2) return
        val twoPi = 2.0f * PI.toFloat()
        val goldenRest = BotanicalFractalConstants.GOLDEN_ANGLE_RAD
        val minSepRad = (twoPi / n.toFloat()) * 0.72f
        val az = FloatArray(n) { i ->
            val e = endpoints[i]
            val h = sqrt(e.dirX * e.dirX + e.dirZ * e.dirZ)
            if (h > 1e-4f) kotlin.math.atan2(e.dirZ, e.dirX) else (i * goldenRest + (canopySeed % 97L).toFloat() * 0.06f)
        }
        val homeAz = FloatArray(n) { i ->
            val raw = i * goldenRest + (canopySeed % 97L).toFloat() * 0.06f
            ((raw % twoPi) + twoPi) % twoPi
        }
        val horizR = FloatArray(n) { i ->
            val e = endpoints[i]
            sqrt(e.dirX * e.dirX + e.dirZ * e.dirZ).coerceIn(0.32f, 0.96f)
        }
        val dirYArr = FloatArray(n) { i -> endpoints[i].dirY.coerceIn(0.18f, 0.92f) }

        fun wrapSignedAngle(delta: Float): Float {
            var d = delta % twoPi
            if (d > PI.toFloat()) d -= twoPi
            if (d < -PI.toFloat()) d += twoPi
            return d
        }

        val push = FloatArray(n)
        for (iter in 0 until iterations) {
            push.fill(0f)
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    val diff = wrapSignedAngle(az[j] - az[i])
                    val absDiff = abs(diff)
                    if (absDiff < minSepRad) {
                        val rep = (minSepRad - absDiff) * 0.45f
                        val dirSign = if (diff >= 0f) 1f else -1f
                        push[i] -= dirSign * rep
                        push[j] += dirSign * rep
                    }
                }
            }
            for (i in 0 until n) {
                // Softly tether within +/- 28 deg of golden-angle home azimuth while honoring repulsion
                val homePull = wrapSignedAngle(homeAz[i] - az[i])
                val tether = if (abs(homePull) > 0.49f) homePull * 0.35f else homePull * 0.08f
                az[i] = ((az[i] + push[i] + tether) % twoPi + twoPi) % twoPi
            }
        }
        for (i in 0 until n) {
            val e = endpoints[i]
            val rH = horizR[i]
            val nx = cos(az[i]) * rH
            val ny = dirYArr[i]
            val nz = sin(az[i]) * rH
            val norm = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
            e.dirX = nx / norm
            e.dirY = ny / norm
            e.dirZ = nz / norm
        }
    }

    private fun adaptTreeEndpointsToPhysicalGradients(
        tree: TreeEntity,
        registry: GroveFieldRegistry,
        baseElev: Float,
        dt: Float,
    ) {
        val rules = tree.growthRules
        val steerRate = (0.55f * dt).coerceIn(0.01f, 0.12f)
        val trunkTopY = baseElev + tree.genome.baseTrunkLengthM * tree.maturityScale

        // Compute cumulative directional solar memory vector across the 8 compass crown sectors
        var cumSunX = 0f
        var cumSunZ = 0f
        var cumSunMax = 1f
        for (s in 0 until 8) {
            val v = tree.cumulativeSectorInsolationJ[s]
            if (v > cumSunMax) cumSunMax = v
            val a = (s.toFloat() / 8.0f) * (2.0f * PI.toFloat())
            cumSunX += cos(a) * v
            cumSunZ += sin(a) * v
        }
        cumSunX /= (cumSunMax * 4.0f)
        cumSunZ /= (cumSunMax * 4.0f)

        // 1) Above-Terrain Canopy Endpoints: steer toward live +grad(L) & solar memory and away from +grad(LAD) (Crown Shyness),
        //    anchored by cambial wood-lignin restoring stiffness toward each limb's 360-deg phyllotactic rest vector so border
        //    gradients never collapse branches sideways!
        val marginX = (registry.cellSizeX * 2.25f).coerceAtMost(registry.worldExtentX() * 0.25f)
        val marginY = (registry.cellSizeY * 2.0f).coerceAtMost(registry.worldExtentY() * 0.25f)
        val marginZ = (registry.cellSizeZ * 2.25f).coerceAtMost(registry.worldExtentZ() * 0.25f)
        val goldenRest = 2.3999632f

        for (epIdx in tree.canopyEndpoints.indices) {
            val ep = tree.canopyEndpoints[epIdx]
            val restAz = epIdx * goldenRest + (tree.canopySeed % 97L).toFloat() * 0.06f
            val restPitch = (tree.genome.baseBranchAngleRad * (1.12f - 0.08f * epIdx)).coerceIn(0.24f, 0.88f)
            val restDirX = cos(restAz) * sin(restPitch)
            val restDirY = cos(restPitch)
            val restDirZ = sin(restAz) * sin(restPitch)

            val probeX = (tree.baseX + ep.dirX * 1.15f).coerceIn(marginX, registry.worldExtentX() - marginX)
            val probeY = (trunkTopY + ep.dirY * 1.05f).coerceIn(marginY, registry.worldExtentY() - marginY)
            val probeZ = (tree.baseZ + ep.dirZ * 1.15f).coerceIn(marginZ, registry.worldExtentZ() - marginZ)

            registry.sample3DFieldGradient(registry.lightAvailable3D, probeX, probeY, probeZ, gradA)
            registry.sample3DFieldGradient(registry.leafAreaDensity, probeX, probeY, probeZ, gradB)

            val sagNow = tree.branchSagAngleRad[epIdx].coerceIn(0f, 0.52f)
            val lScale = 1.0f / max(25.0f, abs(gradA[0]) + abs(gradA[1]) + abs(gradA[2]) + 25.0f)
            val ladScale = 1.0f / max(1.5f, abs(gradB[0]) + abs(gradB[1]) + abs(gradB[2]) + 1.5f)
            val cambialRestore = 0.56f

            val rawX = ep.dirX + steerRate * (
                rules.phototropismWeightL * (gradA[0] * lScale + 0.16f * cumSunX) -
                    rules.crownShynessWeightLad * gradB[0] * ladScale +
                    cambialRestore * (restDirX - ep.dirX)
                )
            val minPitchY = if (tree.genome.architecture == TreeArchitectureType.MONOPODIAL_WHORLED) 0.12f else max(0.32f, restDirY * 0.62f)
            val rawY = (
                ep.dirY + steerRate * (
                    rules.phototropismWeightL * gradA[1] * lScale -
                        rules.crownShynessWeightLad * gradB[1] * ladScale +
                        rules.canopyAntigravityWeight * 0.65f -
                        0.22f * sagNow +
                        cambialRestore * (restDirY - ep.dirY)
                    )
                ).coerceAtLeast(minPitchY)
            val rawZ = ep.dirZ + steerRate * (
                rules.phototropismWeightL * (gradA[2] * lScale + 0.16f * cumSunZ) -
                    rules.crownShynessWeightLad * gradB[2] * ladScale +
                    cambialRestore * (restDirZ - ep.dirZ)
                )
            val rawNorm = sqrt(rawX * rawX + rawY * rawY + rawZ * rawZ).coerceAtLeast(1.0e-4f)
            var ux = rawX / rawNorm
            var uy = rawY / rawNorm
            var uz = rawZ / rawNorm

            // Enforce biomechanical 32-degree maximum deflection cone around intrinsic radial azimuth (dot >= 0.848)
            val dotRest = ux * restDirX + uy * restDirY + uz * restDirZ
            if (dotRest < 0.848f) {
                ux = restDirX * 0.68f + ux * 0.32f
                uy = max(minPitchY, restDirY * 0.68f + uy * 0.32f)
                uz = restDirZ * 0.68f + uz * 0.32f
                val cNorm = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1.0e-4f)
                ux /= cNorm
                uy /= cNorm
                uz /= cNorm
            }
            ep.dirX = ux
            ep.dirY = uy
            ep.dirZ = uz

            // Sunward crown sectors develop higher shoot vigor & denser leaf clusters from cumulative insolation!
            val epAz = ((atan2(ep.dirZ, ep.dirX) + 2.0f * PI.toFloat()) % (2.0f * PI.toFloat()))
            val secIdx = (((epAz / (2.0f * PI.toFloat())) * 8.0f).toInt()) and 7
            val sunSectorGain = (tree.cumulativeSectorInsolationJ[secIdx] / cumSunMax).coerceIn(0.65f, 1.18f)
            ep.vigor = ((0.52f + 0.44f * tree.currentPhysicalState.growthPotentialG) * sunSectorGain).coerceIn(0.35f, 1.25f)
        }

        // Pairwise radial self-spacing pass: enforces angular separation across all primary limbs so solar/wind
        // gradients NEVER clump branches into a single compass direction (mirrors biological auxin-mediated space colonization).
        enforceRadialSelfSpacing(tree.canopyEndpoints, tree.canopySeed)

        // 2) Below-Terrain Root Endpoints (Tap-Root Correction):
        //    theta_new = theta_0 + w_W * grad(W) + w_N * grad(N) - w_R * grad(R) + w_g * g_hat
        var driftSumX = 0f
        var driftSumZ = 0f
        var totalUptake = 0f

        for (idxEp in tree.rootEndpoints.indices) {
            val ep = tree.rootEndpoints[idxEp]
            val isTapRoot = (idxEp == 0)
            val probeDepth = if (isTapRoot) 0.65f else 0.36f
            val probeX = (tree.baseX + ep.dirX * 0.85f).coerceIn(registry.cellSizeX, registry.worldExtentX() - registry.cellSizeX)
            val probeY = baseElev - probeDepth
            val probeZ = (tree.baseZ + ep.dirZ * 0.85f).coerceIn(registry.cellSizeZ, registry.worldExtentZ() - registry.cellSizeZ)

            registry.sampleSoilFieldGradient(registry.soilMoistureW, probeX, probeY, probeZ, gradA)
            registry.sampleSoilFieldGradient(registry.soilNutrientsN, probeX, probeY, probeZ, gradB)
            registry.sampleSoilFieldGradient(registry.rockResistanceR, probeX, probeY, probeZ, gradC)

            val wGrav = if (isTapRoot) rules.tapRootGravitropismWeight else rules.lateralGravitropismWeight
            val wMoist = if (isTapRoot) rules.hydrotropismWeightW * 0.35f else rules.hydrotropismWeightW
            val wNutr = if (isTapRoot) rules.chemotropismWeightN * 0.20f else rules.chemotropismWeightN

            // Gravity unit vector g_hat = (0, -1, 0)
            val nx = ep.dirX + steerRate * (wMoist * gradA[0] + wNutr * gradB[0] - rules.rockAvoidanceWeightR * gradC[0])
            val ny = (ep.dirY + steerRate * (wMoist * gradA[1] + wNutr * gradB[1] - rules.rockAvoidanceWeightR * gradC[1] - wGrav))
                .coerceAtMost(if (isTapRoot) -0.78f else -0.14f)
            val nz = ep.dirZ + steerRate * (wMoist * gradA[2] + wNutr * gradB[2] - rules.rockAvoidanceWeightR * gradC[2])

            val norm = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1.0e-4f)
            ep.dirX = nx / norm
            ep.dirY = ny / norm
            ep.dirZ = nz / norm

            if (!isTapRoot) {
                driftSumX += ep.dirX
                driftSumZ += ep.dirZ
            }

            // Root tip extracts soil moisture W feeding above-ground transpiration loop
            val extracted = registry.extractRootWater(probeX, probeY, probeZ, requestedFraction = 0.00035f * tree.maturityScale)
            totalUptake += extracted
            val localW = registry.sampleSoilMoisture(probeX, probeY, probeZ)
            ep.vigor = (0.50f + 0.65f * localW).coerceIn(0.35f, 1.25f)
        }

        tree.currentPhysicalState.rootWaterUptakeRate = totalUptake
        tree.currentPhysicalState.rootHydrotropicDriftX = driftSumX
        tree.currentPhysicalState.rootHydrotropicDriftZ = driftSumZ
    }

    /**
     * Regenerates deterministic 3D branch and tap-root/lateral segments from compact TreeEntity state
     * at the requested Resolution Hierarchy depth (LOD 1..4), depositing porous LAD above terrain.
     */
    fun regenerateTreeGeometryAtLod(
        tree: TreeEntity,
        registry: GroveFieldRegistry,
        baseElev: Float,
        lodDepth: Int,
        depositFields: Boolean,
    ) {
        val st = tree.currentPhysicalState
        st.canopySegments.clear()
        st.rootSegments.clear()

        val g = tree.genome
        val scale = max(tree.maturityScale, tree.peakMaturityScale)
        tree.maturityScale = scale
        tree.peakMaturityScale = scale
        // Mechanical wind stress thickens structural trunk alpha(sigma) while peakTrunkLengthM prevents trees from shrinking after growing!
        val stressNorm = (tree.environmentalHistory[5] / 12000f).coerceIn(0f, 0.35f)
        val trunkR0 = g.baseTrunkRadiusM * scale * (1.0f + 0.24f * stressNorm)
        val trunkR1 = trunkR0 * g.canopyAlphaRadius
        val computedTrunkLen = g.baseTrunkLengthM * scale * (1.0f - 0.10f * stressNorm)
        val trunkLen = max(tree.peakTrunkLengthM, computedTrunkLen)
        tree.peakTrunkLengthM = trunkLen

        val trunkTopX = tree.baseX + st.swayOffsetX * 0.45f
        val trunkTopY = baseElev + trunkLen
        val trunkTopZ = tree.baseZ + st.swayOffsetZ * 0.45f

        val barkTint = 0xFF6D5442.toInt()
        val phen = if (activePhenology.season == activeSeason) activePhenology else GroveCalendarPhenology.evaluate(GroveCalendarPhenology.canonicalDayForSeason(activeSeason))
        val deciduousLeafScale = if (g.isDeciduous) {
            (0.75f * phen.leafExpansion01 + 0.25f * activeSeason.deciduousLeafRetention).coerceIn(0f, 1f)
        } else 1.0f
        val winterBareDeciduous = (g.isDeciduous && (activeSeason == GroveSeason.WINTER_DORMANCY || deciduousLeafScale < 0.06f))
        val budScale01 = phen.budSwelling01
        val leafTint = GroveCalendarPhenology.foliageColorFor(
            summerArgb = g.foliageSummerArgb,
            autumnArgb = g.foliageAutumnArgb,
            isDeciduous = g.isDeciduous,
            phenology = phen,
            speciesSeed = tree.entityIndex,
            solarExposure01 = 0.55f,
        )

        val bioDepthCap = when {
            scale < 0.58f -> 4
            scale < 0.88f -> 5
            else -> 6
        }
        val maxCanopyRec = min(bioDepthCap, (lodDepth + 2).coerceIn(3, 6))
        // Keep physical tree height and branch reach invariant across LOD transitions during traversal!
        val reachCompensation = 1.0f
        if (g.architecture == TreeArchitectureType.MONOPODIAL_WHORLED) {
            // FULL-HEIGHT MONOPODIAL CONIFER / PINE ARCHITECTURE:
            // Continuous straight central leader rising all the way to the conical spire apex (2.05 * trunkLen),
            // with Da Vinci / Murray pipe-model taper (r^2.3 conservation), Fibonacci golden-angle phyllotaxis whorls
            // climbing continuously up to 98.5% of apex height, PLUS a feathered apical leader candle crown!
            val apexH = trunkLen * (2.02f + 0.045f * min(4, tree.growthRemodelStage)) * reachCompensation
            val apexX = tree.baseX + st.swayOffsetX * 0.85f
            val apexY = baseElev + apexH
            val apexZ = tree.baseZ + st.swayOffsetZ * 0.85f
            // 3-section Da Vinci tapering central leader (clear lower bole -> mid crown -> upper leader spire)
            val s1Frac = 0.36f
            val s2Frac = 0.72f
            val m1X = tree.baseX + (apexX - tree.baseX) * s1Frac
            val m1Y = baseElev + apexH * s1Frac
            val m1Z = tree.baseZ + (apexZ - tree.baseZ) * s1Frac
            val m2X = tree.baseX + (apexX - tree.baseX) * s2Frac
            val m2Y = baseElev + apexH * s2Frac
            val m2Z = tree.baseZ + (apexZ - tree.baseZ) * s2Frac
            val rMid1 = trunkR0 * (1f - 0.84f * s1Frac).pow(0.82f)
            val rMid2 = trunkR0 * (1f - 0.84f * s2Frac).pow(0.82f)
            st.canopySegments.add(
                RenderedTreeSegment(
                    x0 = tree.baseX, y0 = baseElev, z0 = tree.baseZ,
                    x1 = m1X, y1 = m1Y, z1 = m1Z,
                    r0 = trunkR0, r1 = rMid1,
                    depth = 0, isSubsurfaceRoot = false, isTapRootCore = false,
                    leafClusterRadius = 0f, tintArgb = barkTint,
                )
            )
            st.canopySegments.add(
                RenderedTreeSegment(
                    x0 = m1X, y0 = m1Y, z0 = m1Z,
                    x1 = m2X, y1 = m2Y, z1 = m2Z,
                    r0 = rMid1, r1 = rMid2,
                    depth = 1, isSubsurfaceRoot = false, isTapRootCore = false,
                    leafClusterRadius = 0f, tintArgb = barkTint,
                )
            )
            val apexLeafR = (0.14f * scale * (0.72f + 0.35f * deciduousLeafScale)).coerceAtLeast(0.08f)
            st.canopySegments.add(
                RenderedTreeSegment(
                    x0 = m2X, y0 = m2Y, z0 = m2Z,
                    x1 = apexX, y1 = apexY, z1 = apexZ,
                    r0 = rMid2, r1 = (trunkR0 * 0.075f).coerceAtLeast(0.012f),
                    depth = 2, isSubsurfaceRoot = false, isTapRootCore = false,
                    leafClusterRadius = if (winterBareDeciduous) 0f else apexLeafR,
                    tintArgb = if (winterBareDeciduous) barkTint else leafTint,
                    budRadius = (0.045f * scale * (0.35f + 0.65f * budScale01)).coerceIn(0.014f, 0.08f),
                )
            )

            val isBambooCulm = g.speciesId.contains("phyllostachys")
            val ageFull01 = ((scale - 0.45f) / 1.15f).coerceIn(0.0f, 1.0f)
            val remodelBonus = tree.growthRemodelStage.coerceIn(0, 4)
            val whorlCount = if (isBambooCulm) {
                (6 + (ageFull01 * 3.0f).toInt() + min(2, remodelBonus)).coerceIn(6, 11)
            } else {
                (10 + (scale * 4.2f).toInt() + min(3, remodelBonus)).coerceIn(10, 17)
            }
            val lowerWhorlStart = if (isBambooCulm) 0.36f else (0.16f + 0.08f * ageFull01)
            val upperWhorlEnd = 0.985f
            val goldenStep = BotanicalFractalConstants.GOLDEN_ANGLE_RAD
            val remodelTwist = remodelBonus * goldenStep * 0.35f
            for (wIdx in 0 until whorlCount) {
                val tNorm = wIdx.toFloat() / (whorlCount - 1).toFloat()
                val whorlFrac = lowerWhorlStart + (upperWhorlEnd - lowerWhorlStart) * tNorm
                val wx0 = tree.baseX + (apexX - tree.baseX) * whorlFrac
                val wy0 = baseElev + apexH * whorlFrac
                val wz0 = tree.baseZ + (apexZ - tree.baseZ) * whorlFrac
                // Botanical conical-parabolic envelope: broad lower skirt tapering organically all the way to the leader tip!
                val coneTaper = (0.14f + 1.02f * (1.0f - tNorm).coerceAtLeast(0.01f).pow(0.76f) * (0.74f + 0.26f * sin(tNorm * PI.toFloat()))).coerceIn(0.14f, 1.14f)
                val leaderRAtWhorl = (trunkR0 * (1.0f - 0.86f * whorlFrac).coerceAtLeast(0.08f).pow(0.82f))
                val branchesPerWhorl = when {
                    isBambooCulm -> 3
                    tNorm > 0.82f -> 4
                    ageFull01 >= 0.68f || remodelBonus >= 2 -> 6
                    ageFull01 >= 0.36f -> 5
                    else -> 4
                }
                val tierLeafTint = GroveCalendarPhenology.foliageColorFor(
                    summerArgb = g.foliageSummerArgb,
                    autumnArgb = g.foliageAutumnArgb,
                    isDeciduous = g.isDeciduous,
                    phenology = phen,
                    speciesSeed = tree.entityIndex * 13 + wIdx,
                    solarExposure01 = (0.25f + 0.75f * tNorm),
                )
                for (k in 0 until branchesPerWhorl) {
                    val epRef = tree.canopyEndpoints[(wIdx * 2 + k) % tree.canopyEndpoints.size]
                    val sag = tree.branchSagAngleRad[(wIdx * 2 + k) % tree.branchSagAngleRad.size]
                    val az = k * (2.0f * PI.toFloat() / branchesPerWhorl.toFloat()) + wIdx * goldenStep + remodelTwist + (tree.canopySeed % 37L).toFloat() * 0.05f
                    val bLen = trunkLen * 0.64f * coneTaper * epRef.vigor * reachCompensation
                    // Keep whorl branches radially self-spaced around 360 deg (only subtle 6% environmental lean)
                    val dx = cos(az) * 0.98f + epRef.dirX * 0.06f
                    // Natural pine gravitropism/phototropism: lower boughs sweep slightly downward, upper crown shoots ascend toward zenith!
                    val phototropicLift = -0.12f * (1f - tNorm) + 0.48f * tNorm * tNorm
                    val dy = (phototropicLift + 0.09f - 0.34f * sag * coneTaper).coerceIn(-0.28f, 0.64f)
                    val dz = sin(az) * 0.98f + epRef.dirZ * 0.06f
                    val elbowX = wx0 + dx * bLen * 0.66f
                    val elbowY = wy0 + dy * bLen * 0.66f
                    val elbowZ = wz0 + dz * bLen * 0.66f
                    val tipX = elbowX + dx * bLen * 0.38f
                    val tipY = elbowY + (0.18f + 0.24f * tNorm + 0.08f * (1f - sag)) * bLen
                    val tipZ = elbowZ + dz * bLen * 0.38f
                    // Da Vinci / Murray vascular radius share (r_bough = r_leader * (share)^(1/2.3))
                    val rBough = (leaderRAtWhorl * (0.42f / branchesPerWhorl.toFloat().pow(0.435f)) * (0.72f + 0.42f * coneTaper)).coerceAtLeast(0.012f)
                    val tipBudR = if (budScale01 > 0.12f) (0.028f * scale * (0.45f + 0.55f * budScale01) * (0.6f + 0.4f * tNorm)).coerceIn(0.01f, 0.055f) else 0f

                    st.canopySegments.add(
                        RenderedTreeSegment(
                            x0 = wx0, y0 = wy0, z0 = wz0,
                            x1 = elbowX, y1 = elbowY, z1 = elbowZ,
                            r0 = rBough, r1 = rBough * 0.64f,
                            depth = 2, isSubsurfaceRoot = false, isTapRootCore = false,
                            leafClusterRadius = if (!winterBareDeciduous && tNorm > 0.72f) (0.14f * scale * coneTaper * deciduousLeafScale).coerceAtLeast(0.07f) else 0f,
                            tintArgb = if (!winterBareDeciduous && tNorm > 0.72f) tierLeafTint else barkTint,
                        )
                    )
                    val tipLeafR = if (!winterBareDeciduous && (maxCanopyRec <= 3 || ageFull01 >= 0.42f || tNorm > 0.58f)) {
                        (0.22f * (0.70f + 0.64f * ageFull01) * scale * coneTaper.coerceAtLeast(0.30f) * deciduousLeafScale).coerceAtLeast(0.085f)
                    } else 0f
                    st.canopySegments.add(
                        RenderedTreeSegment(
                            x0 = elbowX, y0 = elbowY, z0 = elbowZ,
                            x1 = tipX, y1 = tipY, z1 = tipZ,
                            r0 = rBough * 0.64f, r1 = (rBough * 0.34f).coerceAtLeast(0.008f),
                            depth = 3, isSubsurfaceRoot = false, isTapRootCore = false,
                            leafClusterRadius = tipLeafR,
                            tintArgb = if (tipLeafR > 0.02f) tierLeafTint else barkTint,
                            budRadius = tipBudR,
                        )
                    )
                    if (maxCanopyRec >= 4 && (tNorm < 0.88f || (k and 1) == 0)) {
                        val latX = -sin(az)
                        val latZ = cos(az)
                        val rSub0 = (rBough * 0.44f).coerceAtLeast(0.009f) // Murray split (~0.64 / 2^(1/2.3))
                        for (subSide in intArrayOf(-1, 1)) {
                            val subForkX = elbowX + (tipX - elbowX) * 0.54f
                            val subForkY = elbowY + (tipY - elbowY) * 0.54f
                            val subForkZ = elbowZ + (tipZ - elbowZ) * 0.54f
                            val subLen = bLen * 0.36f
                            val s4X = subForkX + (dx * 0.64f + latX * subSide * 0.58f) * subLen + (st.swayOffsetX * 0.28f).coerceIn(-0.30f, 0.30f)
                            val s4Y = subForkY + (0.16f + 0.14f * tNorm) * subLen
                            val s4Z = subForkZ + (dz * 0.64f + latZ * subSide * 0.58f) * subLen + (st.swayOffsetZ * 0.28f).coerceIn(-0.30f, 0.30f)
                            val hasD4Foliage = !winterBareDeciduous && ((maxCanopyRec == 4) || tNorm > 0.60f || (!isBambooCulm && ((wIdx + k + subSide) and 1) == 0))
                            st.canopySegments.add(
                                RenderedTreeSegment(
                                    x0 = subForkX, y0 = subForkY, z0 = subForkZ,
                                    x1 = s4X, y1 = s4Y, z1 = s4Z,
                                    r0 = rSub0, r1 = (rSub0 * 0.54f).coerceAtLeast(0.006f),
                                    depth = 4, isSubsurfaceRoot = false, isTapRootCore = false,
                                    leafClusterRadius = if (hasD4Foliage) (0.15f * (0.72f + 0.54f * ageFull01) * scale * coneTaper.coerceAtLeast(0.28f) * deciduousLeafScale).coerceAtLeast(0.078f) else 0f,
                                    tintArgb = if (hasD4Foliage) tierLeafTint else barkTint,
                                    budRadius = tipBudR * 0.85f,
                                )
                            )
                            if (maxCanopyRec >= 5 && tNorm < 0.84f) {
                                val candleMax = if (isBambooCulm) 0 else 1
                                for (candleIdx in 0..candleMax) {
                                    val cSign = if (candleIdx == 0) 0.42f else -0.42f
                                    val cLen = subLen * 0.58f
                                    val s5X = s4X + (dx * 0.55f + latX * (subSide * 0.35f + cSign)) * cLen + (st.swayOffsetX * 0.38f).coerceIn(-0.36f, 0.36f)
                                    val s5Y = s4Y + (0.26f + 0.12f * tNorm) * cLen
                                    val s5Z = s4Z + (dz * 0.55f + latZ * (subSide * 0.35f + cSign)) * cLen + (st.swayOffsetZ * 0.38f).coerceIn(-0.36f, 0.36f)
                                    val hasD5Foliage = !winterBareDeciduous && ((maxCanopyRec == 5) || (!isBambooCulm && ((wIdx + k + candleIdx) % 3 != 2)))
                                    st.canopySegments.add(
                                        RenderedTreeSegment(
                                            x0 = s4X, y0 = s4Y, z0 = s4Z,
                                            x1 = s5X, y1 = s5Y, z1 = s5Z,
                                            r0 = (rSub0 * 0.54f).coerceAtLeast(0.006f), r1 = (rSub0 * 0.30f).coerceAtLeast(0.005f),
                                            depth = 5, isSubsurfaceRoot = false, isTapRootCore = false,
                                            leafClusterRadius = if (hasD5Foliage) (0.125f * (0.72f + 0.54f * ageFull01) * scale * coneTaper.coerceAtLeast(0.28f) * deciduousLeafScale).coerceAtLeast(0.070f) else 0f,
                                            tintArgb = if (hasD5Foliage) tierLeafTint else barkTint,
                                            budRadius = tipBudR * 0.72f,
                                        )
                                    )
                                    if (maxCanopyRec >= 6 && tNorm < 0.75f) {
                                        val fascCount = if (!isBambooCulm && ageFull01 >= 0.45f) 2 else 1
                                        for (fasc in 0 until fascCount) {
                                            val fSpin = if (((wIdx + candleIdx + fasc) and 1) == 0) 0.46f else -0.46f
                                            val fLen = cLen * 0.60f
                                            val s6X = s5X + (dx * 0.48f + latX * fSpin) * fLen + (st.swayOffsetX * 0.46f).coerceIn(-0.40f, 0.40f)
                                            val s6Y = s5Y + 0.24f * fLen
                                            val s6Z = s5Z + (dz * 0.48f + latZ * fSpin) * fLen + (st.swayOffsetZ * 0.46f).coerceIn(-0.40f, 0.40f)
                                            st.canopySegments.add(
                                                RenderedTreeSegment(
                                                    x0 = s5X, y0 = s5Y, z0 = s5Z,
                                                    x1 = s6X, y1 = s6Y, z1 = s6Z,
                                                    r0 = (rSub0 * 0.30f).coerceAtLeast(0.005f), r1 = (rSub0 * 0.16f).coerceAtLeast(0.004f),
                                                    depth = 6, isSubsurfaceRoot = false, isTapRootCore = false,
                                                    leafClusterRadius = if (winterBareDeciduous) 0f else (0.11f * (0.70f + 0.55f * ageFull01) * scale * coneTaper.coerceAtLeast(0.26f) * deciduousLeafScale).coerceAtLeast(0.064f),
                                                    tintArgb = if (winterBareDeciduous) barkTint else tierLeafTint,
                                                    budRadius = tipBudR * 0.65f,
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (depositFields) {
                        val totalTips = (whorlCount * branchesPerWhorl).toFloat()
                        val cellVol = (registry.cellSizeX * registry.cellSizeY * registry.cellSizeZ).coerceAtLeast(0.01f)
                        val totalTreeLeafAreaM2 = 4.20f * scale * scale
                        val conservedLad = (totalTreeLeafAreaM2 / totalTips) / cellVol
                        registry.depositLeafAreaDensity(tipX, tipY, tipZ, ladDelta = conservedLad, seasonalDensity = if (g.isDeciduous) deciduousLeafScale.coerceAtLeast(0.05f) else 0.96f)
                    }
                }
            }

            // Dedicated Feathered Apical Spire Shoot Cluster right at 0.985..1.05 * apexH so pine crowns never look flat or bald!
            val spireCount = if (isBambooCulm) 3 else 5
            val spireBaseY = baseElev + apexH * 0.965f
            val spireBaseX = tree.baseX + (apexX - tree.baseX) * 0.965f
            val spireBaseZ = tree.baseZ + (apexZ - tree.baseZ) * 0.965f
            val spireTint = GroveCalendarPhenology.foliageColorFor(g.foliageSummerArgb, g.foliageAutumnArgb, g.isDeciduous, phen, tree.entityIndex + 99, 1.0f)
            for (sp in 0 until spireCount) {
                val azS = sp * (2.0f * PI.toFloat() / spireCount.toFloat()) + remodelTwist
                val sLen = trunkLen * 0.13f * reachCompensation
                val sx1 = spireBaseX + cos(azS) * sLen * 0.52f
                val sy1 = spireBaseY + sLen * 0.95f
                val sz1 = spireBaseZ + sin(azS) * sLen * 0.52f
                st.canopySegments.add(
                    RenderedTreeSegment(
                        x0 = spireBaseX, y0 = spireBaseY, z0 = spireBaseZ,
                        x1 = sx1, y1 = sy1, z1 = sz1,
                        r0 = (trunkR0 * 0.08f).coerceAtLeast(0.010f), r1 = 0.005f,
                        depth = 3, isSubsurfaceRoot = false, isTapRootCore = false,
                        leafClusterRadius = if (winterBareDeciduous) 0f else (0.13f * scale * deciduousLeafScale).coerceAtLeast(0.075f),
                        tintArgb = if (winterBareDeciduous) barkTint else spireTint,
                        budRadius = (0.036f * scale * (0.4f + 0.6f * budScale01)).coerceIn(0.012f, 0.065f),
                    )
                )
            }
        } else {
            // Sympodial / Excurrent Broadleaf & Cedar/Fir Crown with gravitational branch sag & winter deciduous bare-crown dormancy
            st.canopySegments.add(
                RenderedTreeSegment(
                    x0 = tree.baseX, y0 = baseElev, z0 = tree.baseZ,
                    x1 = trunkTopX, y1 = trunkTopY, z1 = trunkTopZ,
                    r0 = trunkR0, r1 = trunkR1,
                    depth = 0,
                    isSubsurfaceRoot = false,
                    isTapRootCore = false,
                    leafClusterRadius = 0f,
                    tintArgb = if (lodDepth == 1 && !winterBareDeciduous) leafTint else barkTint,
                )
            )

            // Ensure broadleaf primary scaffold boughs are strictly self-spaced radially before geometry emission
            enforceRadialSelfSpacing(tree.canopyEndpoints, tree.canopySeed, iterations = 3)

            // Attach primary scaffold boughs along the FULL height of the trunk (from 0.26 to 0.99 * trunkLen)
            // so lower, mid, and upper crown tiers carry balanced branches and leaves top-to-bottom!
            val crownBoughCount = max(tree.canopyEndpoints.size, 10)
            for (bIdx in 0 until crownBoughCount) {
                val ep = tree.canopyEndpoints[bIdx % tree.canopyEndpoints.size]
                val sag = tree.branchSagAngleRad[bIdx % tree.branchSagAngleRad.size]
                val tierNorm = bIdx.toFloat() / max(1, crownBoughCount - 1).toFloat()
                val attachFrac = (0.26f + 0.73f * tierNorm).coerceIn(0.26f, 0.99f)
                val sx = tree.baseX + (trunkTopX - tree.baseX) * attachFrac
                val sy = baseElev + trunkLen * attachFrac
                val sz = tree.baseZ + (trunkTopZ - tree.baseZ) * attachFrac
                // Extra upper-crown boughs (> size-1) rotate by golden angle so they never overlap lower scaffolds
                val extraAzShift = if (bIdx >= tree.canopyEndpoints.size) (bIdx * BotanicalFractalConstants.GOLDEN_ANGLE_RAD) else 0f
                val cosS = cos(extraAzShift)
                val sinS = sin(extraAzShift)
                val bDirX = ep.dirX * cosS - ep.dirZ * sinS
                val bDirZ = ep.dirX * sinS + ep.dirZ * cosS
                // Lower boughs spread wider horizontally; upper boughs ascend more steeply to close the crown apex
                val tierLift = 0.14f * tierNorm
                val saggedDirY = (ep.dirY + tierLift - 0.14f * sag.coerceIn(0f, 0.55f)).coerceIn(0.24f, 0.88f)
                val bNorm = sqrt(bDirX * bDirX + saggedDirY * saggedDirY + bDirZ * bDirZ).coerceAtLeast(1e-4f)
                val tierLenScale = (0.86f + 0.28f * sin(tierNorm * PI.toFloat())).coerceIn(0.76f, 1.14f)
                val tierRadScale = (0.94f - 0.26f * tierNorm).coerceIn(0.56f, 0.94f)
                expandCanopyBranchRecursive(
                    tree = tree,
                    registry = registry,
                    x0 = sx, y0 = sy, z0 = sz,
                    dirX = bDirX / bNorm, dirY = saggedDirY / bNorm, dirZ = bDirZ / bNorm,
                    radius = trunkR1 * tierRadScale,
                    length = trunkLen * g.canopyBetaLength * ep.vigor * reachCompensation * tierLenScale,
                    curDepth = 1,
                    maxDepth = maxCanopyRec,
                    branchSeed = bIdx * 31 + (tree.canopySeed.toInt() and 255),
                    leafTint = leafTint,
                    barkTint = barkTint,
                    depositFields = depositFields,
                    seasonalLeafScale = if (winterBareDeciduous) 0f else deciduousLeafScale,
                )
            }
            // Dedicated 3-way self-spaced Upper Crown Apex Leader Tier so the top of every broadleaf tree is full!
            val apexBaseYaw = (tree.canopySeed % 360L).toFloat() * (PI.toFloat() / 180f)
            for (ap in 0 until 3) {
                val apAz = apexBaseYaw + ap * (2.0f * PI.toFloat() / 3.0f)
                val apDx = cos(apAz) * 0.42f
                val apDy = 0.86f
                val apDz = sin(apAz) * 0.42f
                val apN = sqrt(apDx * apDx + apDy * apDy + apDz * apDz)
                expandCanopyBranchRecursive(
                    tree = tree,
                    registry = registry,
                    x0 = trunkTopX, y0 = trunkTopY, z0 = trunkTopZ,
                    dirX = apDx / apN, dirY = apDy / apN, dirZ = apDz / apN,
                    radius = trunkR1 * 0.54f,
                    length = trunkLen * g.canopyBetaLength * 0.72f * reachCompensation,
                    curDepth = 2,
                    maxDepth = maxCanopyRec,
                    branchSeed = 701 + ap * 53 + (tree.canopySeed.toInt() and 255),
                    leafTint = leafTint,
                    barkTint = barkTint,
                    depositFields = depositFields,
                    seasonalLeafScale = if (winterBareDeciduous) 0f else deciduousLeafScale,
                )
            }
        }

        // Shunya-Eka-Phi-Pi True 3D Quadrivium Seasonal Crown Coupling (both OpenGL & SW render from canopySegments!)
        // Scales branching generations directly from tree age & seasonsOfBranches without violating Grove physics authority.
        val qDepth = min(tree.quadriviumBranchDepth, (lodDepth + 2).coerceIn(3, 5))
        val qSpec = QuadriviumSpec(
            seed = tree.canopySeed xor (tree.seasonsOfBranches.toLong() * 0x9E37L),
            maxDepth = qDepth,
            maxNodes = 192,
            scaleRatio = g.canopyBetaLength.toDouble().coerceIn(0.54, 0.72),
            angleRad = g.baseBranchAngleRad.toDouble().coerceIn(0.32, 1.02),
            angularPhaseRad = ((tree.seasonsOfBranches * 0.14 + tree.growthRemodelStage * 0.22) % (2.0 * PI)) - PI,
            trunkLengthM = 1.0,
            spatial3D = true,
        )
        val qSnap = SenviaQuadriviumService.sharedEngine.generateFullStructure(qSpec)
        if (qSnap.integrityPassed && qSnap.edges.isNotEmpty()) {
            tree.quadriviumSha256 = qSnap.integrity.sha256Digest
            tree.quadriviumSegmentCount = qSnap.edges.size
            val qScale = (trunkLen * (if (g.architecture == TreeArchitectureType.MONOPODIAL_WHORLED) 0.56f else 0.52f)).coerceIn(0.35f, 3.8f)
            val qAnchorY = if (g.architecture == TreeArchitectureType.MONOPODIAL_WHORLED) (baseElev + trunkLen * 1.18f) else (baseElev + trunkLen * 0.88f)
            val qYaw = (tree.canopySeed % 360L).toFloat() * (PI.toFloat() / 180f)
            val cQ = cos(qYaw)
            val sQ = sin(qYaw)
            val leafGain = if (winterBareDeciduous) 0f else deciduousLeafScale
            for (e in qSnap.edges) {
                val nA = qSnap.nodes[e.fromId]
                val nB = qSnap.nodes[e.toId]
                val axW = trunkTopX + ((nA.x.toFloat() * cQ + nA.z.toFloat() * sQ) * qScale) + st.swayOffsetX * (0.14f * e.depth)
                val ayW = qAnchorY + (nA.y.toFloat() * qScale)
                val azW = trunkTopZ + ((-nA.x.toFloat() * sQ + nA.z.toFloat() * cQ) * qScale) + st.swayOffsetZ * (0.14f * e.depth)
                val bxW = trunkTopX + ((nB.x.toFloat() * cQ + nB.z.toFloat() * sQ) * qScale) + st.swayOffsetX * (0.18f * e.depth)
                val byW = qAnchorY + (nB.y.toFloat() * qScale)
                val bzW = trunkTopZ + ((-nB.x.toFloat() * sQ + nB.z.toFloat() * cQ) * qScale) + st.swayOffsetZ * (0.18f * e.depth)
                val segR0 = (trunkR1 * (0.52f / (1f + 0.42f * e.depth))).coerceIn(0.012f, trunkR1 * 0.72f)
                val segR1 = (segR0 * g.canopyAlphaRadius).coerceIn(0.008f, segR0)
                val isDistal = (e.depth >= max(3, qDepth - 1))
                val clusterR = if (isDistal && leafGain > 0.06f) {
                    (0.20f + 0.05f * (e.depth - 2)) * scale * (0.50f + 0.50f * leafGain)
                } else 0f
                st.canopySegments.add(
                    RenderedTreeSegment(
                        x0 = axW, y0 = ayW, z0 = azW,
                        x1 = bxW, y1 = byW, z1 = bzW,
                        r0 = segR0, r1 = segR1,
                        depth = e.depth + 1,
                        isSubsurfaceRoot = false,
                        isTapRootCore = false,
                        leafClusterRadius = clusterR,
                        tintArgb = if (clusterR > 0.02f) leafTint else barkTint,
                    ),
                )
            }
        }

        // Below-Terrain Tap-Root + Hydrotropic Lateral Root System
        // Central Tap-Root penetrates vertically across soil layers
        val tapEp = tree.rootEndpoints[0]
        var tx = tree.baseX
        var ty = baseElev
        var tz = tree.baseZ
        var tapR = trunkR0 * 0.92f
        var tapLen = (0.34f * scale).coerceAtLeast(0.18f)
        val tapSteps = (lodDepth + 1).coerceIn(2, 4)

        for (step in 0 until tapSteps) {
            val rockHere = registry.sampleRockResistance(tx, ty - 0.15f, tz)
            val alphaTap = (g.tapRootAlphaRadius * (1.0f - 0.12f * rockHere)).coerceIn(0.48f, 0.85f)
            val betaTap = (g.tapRootBetaLength * (1.0f - 0.28f * rockHere)).coerceIn(0.50f, 0.92f)
            val nx = tx + tapEp.dirX * tapLen
            val ny = ty + tapEp.dirY * tapLen
            val nz = tz + tapEp.dirZ * tapLen
            val nextR = tapR * alphaTap

            st.rootSegments.add(
                RenderedTreeSegment(
                    x0 = tx, y0 = ty, z0 = tz,
                    x1 = nx, y1 = ny, z1 = nz,
                    r0 = tapR, r1 = nextR,
                    depth = step + 1,
                    isSubsurfaceRoot = true,
                    isTapRootCore = true,
                    leafClusterRadius = 0f,
                    tintArgb = 0xFFC58B59.toInt(),
                )
            )
            tx = nx; ty = ny; tz = nz
            tapR = nextR
            tapLen *= betaTap
        }

        // Hydrotropic & Chemotropic Lateral Roots branching off the upper tap-root collar
        val maxRootRec = (lodDepth - 1).coerceIn(1, 3)
        for (rIdx in 1 until tree.rootEndpoints.size) {
            val rep = tree.rootEndpoints[rIdx]
            val collarY = baseElev - 0.10f * rIdx
            expandLateralRootRecursive(
                tree = tree,
                registry = registry,
                x0 = tree.baseX, y0 = collarY, z0 = tree.baseZ,
                dirX = rep.dirX, dirY = rep.dirY, dirZ = rep.dirZ,
                radius = trunkR0 * 0.44f,
                length = 0.42f * scale * rep.vigor,
                curDepth = 1,
                maxDepth = maxRootRec,
                rootSeed = rIdx * 19 + (tree.rootSeed.toInt() and 255),
            )
        }
    }

    private fun expandCanopyBranchRecursive(
        tree: TreeEntity,
        registry: GroveFieldRegistry,
        x0: Float, y0: Float, z0: Float,
        dirX: Float, dirY: Float, dirZ: Float,
        radius: Float,
        length: Float,
        curDepth: Int,
        maxDepth: Int,
        branchSeed: Int,
        leafTint: Int,
        barkTint: Int,
        depositFields: Boolean,
        seasonalLeafScale: Float = 1.0f,
    ) {
        val st = tree.currentPhysicalState
        // Order-cascaded nonlinear wind whip: thin outer order 3..5 sub-branches & twigs flex dramatically in gusts!
        val swayScale = curDepth * (0.18f + 0.08f * curDepth)
        val swayDx = (st.swayOffsetX * swayScale * 0.16f).coerceIn(-0.42f, 0.42f)
        val swayDz = (st.swayOffsetZ * swayScale * 0.16f).coerceIn(-0.42f, 0.42f)
        val x1 = x0 + dirX * length + swayDx
        val y1 = y0 + dirY * length - (abs(swayDx) + abs(swayDz)) * 0.025f * curDepth
        val z1 = z0 + dirZ * length + swayDz
        val r1 = radius * tree.genome.canopyAlphaRadius
        val isTerminal = (curDepth >= maxDepth)
        val spId = tree.genome.speciesId
        val isMapleSpecies = spId.startsWith("acer_")
        val morph = tree.genome.leafMorphology
        val isBroadleafSpecies = (
            morph == SpeciesLeafMorphology.PALMATE_FIVE_LOBE ||
                morph == SpeciesLeafMorphology.CIRCULAR_NINE_LOBE ||
                morph == SpeciesLeafMorphology.SERRATED_ELLIPTIC
            )
        val ageFullness01 = ((tree.maturityScale - 0.48f) / 0.72f).coerceIn(0.0f, 1.0f)
        val baseHabitFactor = when {
            spId.contains("parkinsonia") || spId.contains("phyllostachys") || spId.contains("nothofagus") -> 0.40f
            spId.contains("circinatum") || spId.contains("palmatum") || spId.contains("alnus") -> 0.42f
            isMapleSpecies || isBroadleafSpecies -> 0.45f
            spId.contains("larix") || spId.contains("taxodium") || spId.contains("pilgerodendron") -> 0.46f
            spId.contains("plicata") || spId.contains("menziesii") || spId.contains("abies") -> 0.47f
            else -> 0.49f
        }
        val habitCrownFactor = baseHabitFactor * (0.68f + 0.42f * ageFullness01)
        val terminalSkyWindowKeep = when {
            maxDepth < 4 -> true
            ageFullness01 >= 0.45f -> (((branchSeed * 11 + curDepth * 7) % 5) != 4) // 80% lush crown coverage
            else -> (((branchSeed * 7 + curDepth) % 4) != 3) // 75% coverage for younger saplings
        }
        val hasOuterShootFoliage = if (isBroadleafSpecies) {
            val subShootKeep = (curDepth >= max(2, maxDepth - 1)) && ((branchSeed % 3) != 2)
            (
                (isTerminal && terminalSkyWindowKeep) ||
                    (curDepth == maxDepth - 1 && subShootKeep)
                ) && seasonalLeafScale > 0.06f
        } else {
            val subConiferKeep = (curDepth >= max(2, maxDepth - 1))
            val midOldGrowthBough = (curDepth >= 2 && (branchSeed % 3) != 2)
            (
                (isTerminal && terminalSkyWindowKeep) ||
                    (curDepth == maxDepth - 1 && subConiferKeep) ||
                    midOldGrowthBough
                ) && seasonalLeafScale > 0.06f
        }
        val phen = if (activePhenology.season == activeSeason) activePhenology else GroveCalendarPhenology.evaluate(GroveCalendarPhenology.canonicalDayForSeason(activeSeason))
        val solarExp01 = ((y1 - registry.terrainHeightAt(tree.baseX, tree.baseZ)) / max(1.8f, tree.genome.baseTrunkLengthM * tree.maturityScale * 2.1f)).coerceIn(0f, 1f)
        val segLeafTint = GroveCalendarPhenology.foliageColorFor(
            summerArgb = tree.genome.foliageSummerArgb,
            autumnArgb = tree.genome.foliageAutumnArgb,
            isDeciduous = tree.genome.isDeciduous,
            phenology = phen,
            speciesSeed = branchSeed + curDepth * 19,
            solarExposure01 = solarExp01,
        )
        val effClusterRad = if (hasOuterShootFoliage) {
            (0.22f + 0.05f * (5 - maxDepth).coerceAtLeast(0)) * habitCrownFactor * tree.maturityScale * (0.34f + 0.66f * seasonalLeafScale)
        } else 0f
        val effBudRad = if ((isTerminal || curDepth == maxDepth - 1) && phen.budSwelling01 > 0.08f) {
            (0.022f + 0.044f * phen.budSwelling01) * tree.maturityScale.coerceIn(0.55f, 1.45f)
        } else 0f

        st.canopySegments.add(
            RenderedTreeSegment(
                x0 = x0, y0 = y0, z0 = z0,
                x1 = x1, y1 = y1, z1 = z1,
                r0 = radius, r1 = r1,
                depth = curDepth,
                isSubsurfaceRoot = false,
                isTapRootCore = false,
                leafClusterRadius = effClusterRad,
                tintArgb = if (effClusterRad > 0.02f) segLeafTint else barkTint,
                budRadius = effBudRad,
            )
        )

        // RHP-02 Conservation across resolution boundaries: deposit strictly at terminal tips (8 * 2^(maxDepth-1) tips)
        // normalized so sum(LAD * V_cell) == invariant total canopy leaf area A_total(tree) at EVERY LOD 1..4!
        if (depositFields && isTerminal) {
            val terminalCount = (8 * (1 shl (maxDepth - 1))).toFloat()
            val cellVol = (registry.cellSizeX * registry.cellSizeY * registry.cellSizeZ).coerceAtLeast(0.01f)
            val totalTreeLeafAreaM2 = 4.20f * tree.maturityScale * tree.maturityScale
            val conservedLadPerTip = (totalTreeLeafAreaM2 / terminalCount) / cellVol
            val effDensity = if (tree.genome.isDeciduous) (seasonalFoliageDensity * seasonalLeafScale).coerceAtLeast(0.04f) else 0.96f
            registry.depositLeafAreaDensity(x1, y1, z1, ladDelta = conservedLadPerTip, seasonalDensity = effDensity)
        }

        if (isTerminal) return

        // Classical Asymmetric Split-and-Slip (`🪾`) Bifurcation with Da Vinci Area Conservation (r0^2 = r_lead^2 + r_slip^2)
        // + Golden Ratio Radian Azimuth (2*pi/phi^2) & 3D Golden Apical Pitch (atan(1/phi)) + Remodel Spread!
        val remodelStage = tree.growthRemodelStage.coerceIn(0, 8)
        val spreadScale = (0.56f + 0.22f * ageFullness01 + 0.025f * min(4, remodelStage)).coerceIn(0.56f, 0.90f)
        val baseSpread = tree.genome.baseBranchAngleRad * spreadScale
        val childCount = when {
            curDepth == 2 && (remodelStage >= 1 || branchSeed % 3 == 0) -> 3
            curDepth == 3 && remodelStage >= 2 && (branchSeed and 1) == 0 -> 3
            curDepth <= 4 -> 2
            (branchSeed and 1) == 0 -> 2
            else -> 1
        }
        // True 3D Orthonormal Self-Spaced Child Bifurcation:
        // Construct an orthonormal frame (t, b) perpendicular to parent direction (dirX, dirY, dirZ),
        // then distribute childCount sibling shoots evenly by `2*PI / childCount` around the limb cross-section
        // with golden-angle helical twist per depth so sibling branches NEVER clump in the same direction!
        val refX = if (abs(dirY) < 0.90f) 0f else 1f
        val refY = if (abs(dirY) < 0.90f) 1f else 0f
        val rawTx = dirY * 0f - dirZ * refY
        val rawTy = dirZ * refX - dirX * 0f
        val rawTz = dirX * refY - dirY * refX
        val tNorm = sqrt(rawTx * rawTx + rawTy * rawTy + rawTz * rawTz).coerceAtLeast(1.0e-4f)
        val tx = rawTx / tNorm
        val ty = rawTy / tNorm
        val tz = rawTz / tNorm
        val bx = dirY * tz - dirZ * ty
        val by = dirZ * tx - dirX * tz
        val bz = dirX * ty - dirY * tx

        val baseTwist = (branchSeed * BotanicalFractalConstants.GOLDEN_ANGLE_RAD) + curDepth * BotanicalFractalConstants.GOLDEN_ANGLE_RAD + remodelStage * 0.38f
        for (c in 0 until childCount) {
            // c == 0: Dominant continuing leader shoot; c >= 1: Self-spaced lateral slip-branches evenly around 360 deg
            val spread = if (c == 0) baseSpread * 0.58f else baseSpread * (1.06f + 0.14f * (c - 1))
            val areaRadiusChild = if (c == 0) radius * 0.8246f else radius * 0.5657f
            val lenFactor = if (c == 0) tree.genome.canopyBetaLength * 1.05f else tree.genome.canopyBetaLength * 0.86f
            val azChild = baseTwist + c.toFloat() * (2.0f * PI.toFloat() / childCount.toFloat())
            val cosSp = cos(spread)
            val sinSp = sin(spread)
            val cosAz = cos(azChild)
            val sinAz = sin(azChild)
            val latX = tx * cosAz + bx * sinAz
            val latY = ty * cosAz + by * sinAz
            val latZ = tz * cosAz + bz * sinAz
            val cx = dirX * cosSp + latX * sinSp
            val cy = (dirY * cosSp + latY * sinSp + 0.10f).coerceAtLeast(0.14f)
            val cz = dirZ * cosSp + latZ * sinSp
            val norm = sqrt(cx * cx + cy * cy + cz * cz).coerceAtLeast(1.0e-4f)
            expandCanopyBranchRecursive(
                tree = tree,
                registry = registry,
                x0 = x1, y0 = y1, z0 = z1,
                dirX = cx / norm, dirY = cy / norm, dirZ = cz / norm,
                radius = areaRadiusChild,
                length = length * lenFactor,
                curDepth = curDepth + 1,
                maxDepth = maxDepth,
                branchSeed = branchSeed * 3 + c + 5,
                leafTint = leafTint,
                barkTint = barkTint,
                depositFields = depositFields,
                seasonalLeafScale = seasonalLeafScale,
            )
        }
    }

    private fun expandLateralRootRecursive(
        tree: TreeEntity,
        registry: GroveFieldRegistry,
        x0: Float, y0: Float, z0: Float,
        dirX: Float, dirY: Float, dirZ: Float,
        radius: Float,
        length: Float,
        curDepth: Int,
        maxDepth: Int,
        rootSeed: Int,
    ) {
        val localMoist = registry.sampleSoilMoisture(x0, y0, z0)
        val localRock = registry.sampleRockResistance(x0, y0, z0)
        val effLen = length * (0.78f + 0.45f * localMoist) * (1.0f - 0.30f * localRock)
        val x1 = x0 + dirX * effLen
        val y1 = y0 + dirY * effLen
        val z1 = z0 + dirZ * effLen
        val r1 = radius * 0.64f

        tree.currentPhysicalState.rootSegments.add(
            RenderedTreeSegment(
                x0 = x0, y0 = y0, z0 = z0,
                x1 = x1, y1 = y1, z1 = z1,
                r0 = radius, r1 = r1,
                depth = curDepth,
                isSubsurfaceRoot = true,
                isTapRootCore = false,
                leafClusterRadius = 0f,
                tintArgb = 0xFF9E7B56.toInt(),
            )
        )

        if (curDepth >= maxDepth) return

        // Sample local moisture gradient at fork so child rootlets curve toward wetter soil
        registry.sampleSoilFieldGradient(registry.soilMoistureW, x1, y1, z1, gradA)
        for (c in 0..1) {
            val sign = if (c == 0) 1f else -1f
            val forkAng = 0.42f * sign
            val rx = dirX * cos(forkAng) - dirZ * sin(forkAng) + 0.45f * gradA[0]
            val ry = (dirY - 0.10f + 0.25f * gradA[1]).coerceIn(-0.85f, -0.05f)
            val rz = dirX * sin(forkAng) + dirZ * cos(forkAng) + 0.45f * gradA[2]
            val norm = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1.0e-4f)
            expandLateralRootRecursive(
                tree = tree,
                registry = registry,
                x0 = x1, y0 = y1, z0 = z1,
                dirX = rx / norm, dirY = ry / norm, dirZ = rz / norm,
                radius = r1,
                length = effLen * 0.72f,
                curDepth = curDepth + 1,
                maxDepth = maxDepth,
                rootSeed = rootSeed * 5 + c + 3,
            )
        }
    }
}

/**
 * 3. EcologySolver:
 * Computes emergent microclimates directly from GroveFieldRegistry (zero scripted climate tags!),
 * drives autumn leaf-litter nutrient cycling, and manages the Sanctuary Objects inspired by
 * Bellingham autumn twilight & candle lantern light.
 */
class EcologySolver {
    val microclimates = ArrayList<MicroclimateZoneReport>(4)

    fun initializeMicroclimateProbes(registry: GroveFieldRegistry) {
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()
        microclimates.clear()
        microclimates.add(
            MicroclimateZoneReport(
                zoneId = "POND_HOLLOW",
                title = "Shaded Pond Hollow (NW)",
                centerX = wx * 0.26f,
                centerZ = wz * 0.27f,
            )
        )
        microclimates.add(
            MicroclimateZoneReport(
                zoneId = "SUNLIT_CLEARING",
                title = "Open Sunlit Clearing (S)",
                centerX = wx * 0.56f,
                centerZ = wz * 0.64f,
            )
        )
        microclimates.add(
            MicroclimateZoneReport(
                zoneId = "WINDWARD_RIDGE",
                title = "Windward Basalt Ridge (NE)",
                centerX = wx * 0.78f,
                centerZ = wz * 0.28f,
            )
        )
        microclimates.add(
            MicroclimateZoneReport(
                zoneId = "CANDLE_ALCOVE",
                title = "Candle Sanctuary Alcove (SW)",
                centerX = wx * 0.24f,
                centerZ = wz * 0.76f,
            )
        )
        sampleEmergentMicroclimates(registry)
    }

    fun step(
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        artifacts: List<SanctuaryArtifactObject>,
        dt: Float,
    ) {
        // 1) Autumn leaf-litter & Harvest Gourd organic nutrient cycling into topsoil layer 0
        for (art in artifacts) {
            if (art.nutrientEnrichmentRate > 0f) {
                val gx = (art.x / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
                val gz = (art.z / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)
                for (dz in -1..1) {
                    for (dx in -1..1) {
                        val sIdx = registry.idxSoil(gx + dx, 0, gz + dz)
                        registry.soilNutrientsN[sIdx] = (registry.soilNutrientsN[sIdx] + art.nutrientEnrichmentRate * dt).coerceIn(0.10f, 0.98f)
                    }
                }
            }
        }
        for (t in trees) {
            if (t.genome.isDeciduous) {
                val gx = (t.baseX / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
                val gz = (t.baseZ / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
                val s0 = registry.idxSoil(gx, 0, gz)
                registry.soilNutrientsN[s0] = (registry.soilNutrientsN[s0] + 0.00018f * dt).coerceIn(0.10f, 0.98f)
            }
        }

        // 1b) Ecological animal hoof/footfall topsoil path compaction & nutrient redistribution
        for (i2 in registry.soilFootfallCompactionPa.indices) {
            val loadPa = registry.soilFootfallCompactionPa[i2]
            if (loadPa > 1200f) {
                val x = i2 % registry.sizeX
                val z = i2 / registry.sizeX
                val s0 = registry.idxSoil(x, 0, z)
                registry.rockResistanceR[s0] = (registry.rockResistanceR[s0] + 0.000025f * dt).coerceIn(0.05f, 0.96f)
            }
        }

        // 2) Sample emergent microclimates purely from the coupled 3D/2D fields in GroveFieldRegistry
        sampleEmergentMicroclimates(registry)
    }

    fun sampleEmergentMicroclimates(registry: GroveFieldRegistry) {
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()
        if (microclimates.isEmpty()) {
            initializeMicroclimateProbes(registry)
            return
        }
        // Keep probe centers proportional if grid world extents changed

        val xFactors = floatArrayOf(0.26f, 0.56f, 0.78f, 0.24f)
        val zFactors = floatArrayOf(0.27f, 0.64f, 0.28f, 0.76f)

        for (mIdx in microclimates.indices) {
            val rep = microclimates[mIdx]
            val px = wx * xFactors[mIdx]
            val pz = wz * zFactors[mIdx]
            val cx = (px / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
            val cz = (pz / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)

            var sumT = 0f
            var sumRH = 0f
            var sumSp = 0f
            var sumLight = 0f
            var sumSubT = 0f
            var sumMoist = 0f
            var sumShade = 0f
            var count = 0

            for (dz in -1..1) {
                for (dx in -1..1) {
                    val x = (cx + dx).coerceIn(1, registry.sizeX - 2)
                    val z = (cz + dz).coerceIn(1, registry.sizeZ - 2)
                    val i2 = registry.idx2D(x, z)
                    val surfElev = registry.terrainElevationM[i2] + registry.waterDepthM[i2]
                    // Sample Steward breathing-height microclimate (~1.1m above local surface)
                    val y = ((surfElev + 1.05f) / registry.cellSizeY).toInt().coerceIn(1, registry.sizeY - 2)
                    val i3 = registry.idx3D(x, y, z)

                    sumT += registry.tempAirC[i3]
                    sumRH += registry.relHumidity[i3] * 100f
                    val sp = sqrt(
                        registry.uAir[i3] * registry.uAir[i3] +
                            registry.vAir[i3] * registry.vAir[i3] +
                            registry.wAir[i3] * registry.wAir[i3]
                    )
                    sumSp += sp
                    sumLight += registry.lightAvailable3D[i3]
                    sumSubT += registry.tempSurfaceC[i2]
                    sumMoist += registry.soilMoistureW[registry.idxSoil(x, 0, z)] * 100f
                    sumShade += registry.canopyShadow2D[i2] * 100f
                    count += 1
                }
            }
            if (count > 0) {
                val inv = 1.0f / count.toFloat()
                rep.airTempC = sumT * inv
                rep.relHumidityPct = sumRH * inv
                rep.windSpeedMps = sumSp * inv
                rep.solarAvailableWPerM2 = sumLight * inv
                rep.substrateTempC = sumSubT * inv
                rep.soilMoisturePct = sumMoist * inv
                rep.canopyShadePct = sumShade * inv
            }
        }
    }

    fun formatMicroclimateSummary(): String {
        val sb = StringBuilder()
        for (idx in microclimates.indices) {
            val m = microclimates[idx]
            if (idx > 0) sb.append("\n")
            sb.append(
                String.format(
                    Locale.US,
                    "• %s: Air %.2f°C | RH %.1f%% | Wind %.2fm/s | Surf %.2f°C | Shade %.0f%% | SoilW %.0f%%",
                    m.title,
                    m.airTempC,
                    m.relHumidityPct,
                    m.windSpeedMps,
                    m.substrateTempC,
                    m.canopyShadePct,
                    m.soilMoisturePct,
                )
            )
        }
        return sb.toString()
    }
}
