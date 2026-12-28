package com.senvia.workspace.grove

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.CornerPathEffect
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Framing presets for Sanctuary Grove's 3rd-Person Perspective Camera Rig.
 */
enum class ThirdPersonFramingPreset(
    val label: String,
    val baseBoomDistM: Float,
    val baseFocusHeightM: Float,
    val shoulderRightOffsetM: Float,
    val baseFovYDeg: Float,
) {
    OVER_SHOULDER("3P: Over-Shoulder", 3.35f, 1.38f, 0.30f, 54.0f),
    CLOSE_EXPLORER("3P: Close Explorer", 2.15f, 1.44f, 0.22f, 50.0f),
    WIDE_VISTA("3P: Wide Sanctuary", 5.20f, 1.32f, 0.00f, 60.0f);

    fun nextPreset(): ThirdPersonFramingPreset {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

/**
 * Reusable depth-sortable render slot so 3D perspective views (`THIRD_PERSON` & `FREE_ORBIT`)
 * draw trees, boulders, artifacts, fauna, Steward, and keystones in true back-to-front camera depth order.
 */
class DepthSortableSlot {
    var kind: Int = 0
    var index: Int = 0
    var camDepthM: Float = 0f
}

/**
 * Architectural structure clearance zone keeping the 3rd-person camera smoothly inside rooms
 * and below eave ceilings while flagging roof cutaways along the active sightline.
 */
data class GroveStructureCameraZone(
    val id: String,
    val centerX: Float,
    val centerZ: Float,
    val halfW: Float,
    val halfD: Float,
    val floorY: Float,
    val eaveCeilingY: Float,
    val isOpenPillared: Boolean = false,
)

/**
 * Physically Grounded 3rd-Person Camera Rig (`ThirdPersonCameraRig`):
 * - Explicit smoothed camera eye C = (eyeX, eyeY, eyeZ) and look-at target T = (targetX, targetY, targetZ)
 * - Exact orthonormal camera basis vectors R (right), U (up), F (forward) in (+X=East, +Y=Up, +Z=South)
 * - Decoupled 360-deg free-look orbit yaw (`yawOffsetRad`) + smooth spring alignment behind Steward while walking
 * - Terrain heightfield, pond surface, and basalt boulder spring-arm collision solver preventing ground clipping
 * - Exact pinhole FOV projection, pixel-locked horizon Y, and 3D screen-to-terrain ray unprojection.
 */
class ThirdPersonCameraRig {
    var framingPreset: ThirdPersonFramingPreset = ThirdPersonFramingPreset.OVER_SHOULDER

    var yawOffsetRad: Float = 0.0f
    var pitchRad: Float = 0.30f
    var lookDownInspectionLatched: Boolean = false

    var eyeX: Float = 6.0f
        private set
    var eyeY: Float = 2.4f
        private set
    var eyeZ: Float = 11.8f
        private set

    var targetX: Float = 6.0f
        private set
    var targetY: Float = 1.8f
        private set
    var targetZ: Float = 9.2f
        private set

    var fwdX: Float = 0.0f
        private set
    var fwdY: Float = -0.28f
        private set
    var fwdZ: Float = -0.96f
        private set

    var rightX: Float = 1.0f
        private set
    var rightY: Float = 0.0f
        private set
    var rightZ: Float = 0.0f
        private set

    var upX: Float = 0.0f
        private set
    var upY: Float = 0.96f
        private set
    var upZ: Float = -0.28f
        private set

    var effectiveBoomDistM: Float = 2.85f
        private set
    var springCompressionRatio: Float = 1.0f
        private set
    var dynamicFovBoostDeg: Float = 0.0f
        private set

    private var initialized: Boolean = false
    private var lastUpdateNs: Long = 0L
    private var yawVelRad: Float = 0.0f
    private var pitchVelRad: Float = 0.0f
    private var smoothedBoomDistM: Float = 2.85f
    private var smoothLeadX: Float = 0.0f
    private var smoothLeadZ: Float = 0.0f
    private var smoothBobY: Float = 0.0f
    private var smoothFovBoostDeg: Float = 0.0f
    private val structureZones = ArrayList<GroveStructureCameraZone>(4)
    private var activeSanctuaryPillarsX: FloatArray? = null
    private var activeSanctuaryPillarsZ: FloatArray? = null
    var activeStructureInteriorBlend01: Float = 0.0f
        private set

    private fun segmentIntersectsAabb2D(
        x0: Float,
        z0: Float,
        dx: Float,
        dz: Float,
        minX: Float,
        maxX: Float,
        minZ: Float,
        maxZ: Float,
    ): Float {
        var tMin = 0.0f
        var tMax = 1.0f
        if (abs(dx) < 1e-6f) {
            if (x0 < minX || x0 > maxX) return Float.MAX_VALUE
        } else {
            val invDx = 1.0f / dx
            var t1 = (minX - x0) * invDx
            var t2 = (maxX - x0) * invDx
            if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
            tMin = max(tMin, t1)
            tMax = min(tMax, t2)
            if (tMin > tMax) return Float.MAX_VALUE
        }
        if (abs(dz) < 1e-6f) {
            if (z0 < minZ || z0 > maxZ) return Float.MAX_VALUE
        } else {
            val invDz = 1.0f / dz
            var t1 = (minZ - z0) * invDz
            var t2 = (maxZ - z0) * invDz
            if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
            tMin = max(tMin, t1)
            tMax = min(tMax, t2)
            if (tMin > tMax) return Float.MAX_VALUE
        }
        return if (tMin in 0.04f..1.0f) tMin else Float.MAX_VALUE
    }

    fun syncStructureZones(sim: SanctuaryGroveSimulation) {
        structureZones.clear()
        val lib = sim.stoneGroveLibrary
        if (lib.presentInSector) {
            structureZones.add(
                GroveStructureCameraZone(
                    id = "stone_grove_library",
                    centerX = lib.centerX,
                    centerZ = lib.centerZ,
                    halfW = 3.1f,
                    halfD = 2.4f,
                    floorY = lib.baseGroundY + 0.42f,
                    eaveCeilingY = lib.baseGroundY + 3.27f,
                    isOpenPillared = false,
                )
            )
        }
        val arch = sim.sanctuaryArchitecture
        structureZones.add(
            GroveStructureCameraZone(
                id = "sanctuary_pavilion",
                centerX = arch.centerX,
                centerZ = arch.centerZ,
                halfW = 3.45f,
                halfD = 3.45f,
                floorY = arch.baseGroundY + 0.28f,
                eaveCeilingY = arch.baseGroundY + 2.85f,
                isOpenPillared = true,
            )
        )
        activeSanctuaryPillarsX = arch.pillarWorldX
        activeSanctuaryPillarsZ = arch.pillarWorldZ
        val tea = sim.kyotoTeahouse
        if (tea.presentInSector) {
            structureZones.add(
                GroveStructureCameraZone(
                    id = "kyoto_teahouse",
                    centerX = tea.centerX,
                    centerZ = tea.centerZ,
                    halfW = tea.halfW,
                    halfD = tea.halfD,
                    floorY = tea.baseGroundY + tea.engawaFloorRiseM,
                    eaveCeilingY = tea.baseGroundY + tea.eaveHeightM,
                    isOpenPillared = false,
                )
            )
        }
        structureZones.add(SenviaEnterableBuildingInteriors.buildCameraZone(sim))
    }

    fun shouldCutawayStructureRoof(
        cx: Float,
        cz: Float,
        hw: Float,
        hd: Float,
        floorY: Float,
        roofTopY: Float,
        steward: StewardTraversalState,
    ): Boolean {
        if (abs(steward.x - cx) < hw + 0.25f && abs(steward.z - cz) < hd + 0.25f) return true
        val tx = steward.x
        val ty = steward.y + 1.25f
        val tz = steward.z
        val fracs = floatArrayOf(0.15f, 0.35f, 0.55f, 0.75f, 0.90f)
        for (f in fracs) {
            val px = eyeX + (tx - eyeX) * f
            val py = eyeY + (ty - eyeY) * f
            val pz = eyeZ + (tz - eyeZ) * f
            if (abs(px - cx) < hw + 0.30f && abs(pz - cz) < hd + 0.30f && py in floorY..(roofTopY + 0.25f)) {
                return true
            }
        }
        return false
    }

    companion object {
        const val NEAR_CLIP_M: Float = 0.18f
        const val SCREEN_CENTER_Y_FRAC: Float = 0.52f
        const val PX_PER_METER_AT_UNIT_SCALE: Float = 32.0f

        fun metersToPx(meters: Float, projScale: Float, density: Float): Float {
            return meters * PX_PER_METER_AT_UNIT_SCALE * density * projScale
        }
    }

    fun snapBehindSteward(
        steward: StewardTraversalState,
        registry: GroveFieldRegistry,
        vol: VolumetricMatterAndTrophicSystem,
        zoom: Float,
    ) {
        yawOffsetRad = 0f
        yawVelRad = 0f
        pitchVelRad = 0f
        smoothLeadX = 0f
        smoothLeadZ = 0f
        smoothBobY = 0f
        smoothFovBoostDeg = 0f
        dynamicFovBoostDeg = 0f
        initialized = false
        updateRig(steward, registry, vol, zoom, userDraggingLook = false)
    }

    fun applyLookDrag(dxPx: Float, dyPx: Float, zoom: Float) {
        val panSens = 1.0f / sqrt(zoom.coerceAtLeast(1.0f))
        val dYaw = dxPx * 0.0068f * panSens
        val dPitch = dyPx * 0.0058f * panSens
        yawOffsetRad = wrapAnglePi(yawOffsetRad + dYaw)
        // Allow looking almost straight up (-1.42 rad ~81 deg zenith!) as well as down (+1.50 rad)
        pitchRad = (pitchRad + dPitch).coerceIn(-1.42f, 1.50f)
        yawVelRad = (yawVelRad * 0.45f + dYaw * 14.0f).coerceIn(-3.4f, 3.4f)
        pitchVelRad = (pitchVelRad * 0.45f + dPitch * 12.0f).coerceIn(-2.6f, 2.6f)
    }

    fun toggleLookDownInspection() {
        lookDownInspectionLatched = !lookDownInspectionLatched
        pitchRad = if (lookDownInspectionLatched) 1.28f else 0.30f
    }

    fun updateRig(
        steward: StewardTraversalState,
        registry: GroveFieldRegistry,
        vol: VolumetricMatterAndTrophicSystem,
        zoom: Float,
        userDraggingLook: Boolean,
    ) {
        val nowNs = System.nanoTime()
        if (initialized && lastUpdateNs != 0L && (nowNs - lastUpdateNs) < 2_000_000L) {
            return
        }
        val dt = if (!initialized || lastUpdateNs == 0L) {
            0.0167f
        } else {
            ((nowNs - lastUpdateNs) * 1.0e-9f).coerceIn(0.004f, 0.065f)
        }
        lastUpdateNs = nowNs

        val zClamped = zoom.coerceIn(0.55f, 16.0f)
        val preset = framingPreset
        val stSpeed = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)

        if (!userDraggingLook) {
            if (abs(yawVelRad) > 0.002f) {
                yawOffsetRad = wrapAnglePi(yawOffsetRad + yawVelRad * dt)
                yawVelRad *= exp(-8.8f * dt)
            } else {
                yawVelRad = 0.0f
            }
            if (abs(pitchVelRad) > 0.002f) {
                pitchRad = (pitchRad + pitchVelRad * dt).coerceIn(-1.42f, 1.50f)
                pitchVelRad *= exp(-9.5f * dt)
            } else {
                pitchVelRad = 0.0f
            }
            if (abs(yawOffsetRad) > 0.002f && abs(yawVelRad) < 0.08f && stSpeed > 0.45f) {
                val alignRate = (1.65f + stSpeed * 0.45f).coerceIn(1.5f, 3.2f)
                yawOffsetRad *= exp(-alignRate * dt)
                if (abs(yawOffsetRad) < 0.002f) yawOffsetRad = 0f
            }
            // Hold upward sky-gazing pitch rock-steady while standing still; gently re-level only during brisk stride
            if (!lookDownInspectionLatched && stSpeed > 0.72f && abs(pitchVelRad) < 0.08f && abs(pitchRad - 0.26f) > 0.003f) {
                pitchRad += (0.26f - pitchRad) * (1.0f - exp(-1.25f * dt)).coerceIn(0.01f, 1.0f)
                if (abs(pitchRad - 0.26f) < 0.003f) pitchRad = 0.26f
            }
        }

        val lookYaw = steward.headingRad + yawOffsetRad
        val cosYaw = cos(lookYaw)
        val sinYaw = sin(lookYaw)
        val camRightHorizX = -sinYaw
        val camRightHorizZ = cosYaw

        val lookDownFrac = ((pitchRad - 0.38f) / 1.05f).coerceIn(0.0f, 1.0f)
        val lookUpFrac = ((-pitchRad) / 1.42f).coerceIn(0.0f, 1.0f)
        val zoomCenterFade = ((3.2f - zClamped) / 2.2f).coerceIn(0.0f, 1.0f)
        val shoulderOff = preset.shoulderRightOffsetM * (1.0f - 0.82f * lookDownFrac) * (1.0f - 0.55f * lookUpFrac) * zoomCenterFade

        // Smooth velocity look-ahead and natural gentle stride head-bob
        val speedRatio = (stSpeed / 2.2f).coerceIn(0.0f, 1.0f)
        val desiredLeadX = steward.vx * 0.28f * (1.0f - 0.65f * lookDownFrac)
        val desiredLeadZ = steward.vz * 0.28f * (1.0f - 0.65f * lookDownFrac)
        val desiredBobY = if (stSpeed > 0.12f) {
            sin(steward.walkCyclePhase * 2.0f) * (0.022f * speedRatio * (1.0f - 0.75f * lookDownFrac))
        } else {
            0.0f
        }
        val leadAlpha = (1.0f - exp(-7.5f * dt)).coerceIn(0.05f, 1.0f)
        smoothLeadX += (desiredLeadX - smoothLeadX) * leadAlpha
        smoothLeadZ += (desiredLeadZ - smoothLeadZ) * leadAlpha
        smoothBobY += (desiredBobY - smoothBobY) * (1.0f - exp(-12.0f * dt))

        // Keep pinhole focal length & FOV 100% invariant during Steward traversal (zero walk-speed zoom/scaling!)
        smoothFovBoostDeg = 0.0f
        dynamicFovBoostDeg = 0.0f

        val rawBoomDist = (preset.baseBoomDistM / zClamped.pow(0.42f)).coerceIn(0.82f, 8.40f) *
            (1.0f - 0.30f * lookDownFrac) * (1.0f - 0.44f * lookUpFrac)
        val cosP = cos(pitchRad)
        val sinP = sin(pitchRad)

        val focusForwardLead = (0.24f + 0.32f * (1.0f - lookDownFrac)) * (1.0f - 0.45f * lookUpFrac)
        val skyLiftM = if (pitchRad < 0f) (-sinP) * (rawBoomDist * 2.15f + 1.85f) else 0f
        val focusHeightAboveGround = preset.baseFocusHeightM * (1.0f - 0.58f * lookDownFrac) + 0.18f * lookDownFrac + smoothBobY + skyLiftM
        val desiredTx = (steward.x + cosYaw * focusForwardLead + camRightHorizX * shoulderOff + smoothLeadX)
            .coerceIn(0.35f, registry.worldExtentX() - 0.35f)
        val desiredTz = (steward.z + sinYaw * focusForwardLead + camRightHorizZ * shoulderOff + smoothLeadZ)
            .coerceIn(0.35f, registry.worldExtentZ() - 0.35f)
        val desiredTy = steward.y + focusHeightAboveGround

        // When looking straight up, keep the camera gracefully at waist/chest level behind the Steward instead of dipping into terrain
        val boomBackX = -cosYaw * max(0.22f, cosP)
        val boomBackY = if (pitchRad < 0f) (-0.28f * lookUpFrac) else sinP
        val boomBackZ = -sinYaw * max(0.22f, cosP)

        val wxMax = registry.worldExtentX()
        val wzMax = registry.worldExtentZ()

        var safeDist = rawBoomDist
        val probeFracs = floatArrayOf(0.30f, 0.52f, 0.74f, 1.00f)
        var requiredLiftY = 0.0f

        for (pf in probeFracs) {
            val dProbe = rawBoomDist * pf
            val px = (desiredTx + boomBackX * dProbe).coerceIn(0.24f, wxMax - 0.24f)
            val py = desiredTy + boomBackY * dProbe
            val pz = (desiredTz + boomBackZ * dProbe).coerceIn(0.24f, wzMax - 0.24f)
            val surfH = registry.terrainHeightAt(px, pz) + registry.waterDepthAt(px, pz) + 0.34f
            if (py < surfH) {
                requiredLiftY = max(requiredLiftY, surfH - py)
            }
            for (b in vol.basaltBoulders) {
                val dxB = px - b.x
                val dzB = pz - b.z
                val clearR = max(b.radiusX, b.radiusZ) + 0.22f
                if (dxB * dxB + dzB * dzB < clearR * clearR) {
                    val rockTopY = registry.terrainHeightAt(b.x, b.z) + b.radiusY + 0.26f
                    if (py < rockTopY) {
                        safeDist = min(safeDist, dProbe * 0.86f)
                        requiredLiftY = max(requiredLiftY, (rockTopY - py) * 0.65f)
                    }
                }
            }
        }

        // Structure-interior camera clearance: smoothly glide inside walls/doorways & under eave ceilings
        var bestEntry01 = 0.0f
        var activeZone: GroveStructureCameraZone? = null
        for (zIdx in structureZones.indices) {
            val zone = structureZones[zIdx]
            val dxOut = (abs(steward.x - zone.centerX) - (zone.halfW + 0.15f)).coerceAtLeast(0f)
            val dzOut = (abs(steward.z - zone.centerZ) - (zone.halfD + 0.15f)).coerceAtLeast(0f)
            val distOut = sqrt(dxOut * dxOut + dzOut * dzOut)
            val entry = if (steward.isSittingForTea && zone.id == "kyoto_teahouse") {
                1.0f
            } else {
                (1.0f - (distOut / 1.25f)).coerceIn(0.0f, 1.0f)
            }
            if (entry > bestEntry01) {
                bestEntry01 = entry
                activeZone = zone
            }
        }
        activeStructureInteriorBlend01 = bestEntry01
        if (activeZone != null && bestEntry01 > 0.01f) {
            val interiorBoom = if (activeZone.isOpenPillared) 2.35f else 2.15f
            safeDist = min(safeDist, rawBoomDist * (1.0f - bestEntry01) + interiorBoom * bestEntry01)
        }

        // Clamp camera boom ray against solid architectural walls of Stone Grove Library & Kyoto Teahouse
        // so the eye never rests behind an opaque exterior masonry or shoji wall.
        val rayDx = boomBackX * rawBoomDist
        val rayDz = boomBackZ * rawBoomDist
        for (zIdx in structureZones.indices) {
            val zone = structureZones[zIdx]
            if (zone.isOpenPillared) continue
            val cx = zone.centerX
            val cz = zone.centerZ
            val hw = zone.halfW
            val hd = zone.halfD
            val baseEyeY = desiredTy + boomBackY * (safeDist * 0.5f)
            if (baseEyeY > zone.eaveCeilingY + 0.65f) continue
            val hitBack = segmentIntersectsAabb2D(desiredTx, desiredTz, rayDx, rayDz, cx - hw - 0.06f, cx + hw + 0.06f, cz - hd - 0.08f, cz - hd + 0.36f)
            val hitLeft = segmentIntersectsAabb2D(desiredTx, desiredTz, rayDx, rayDz, cx - hw - 0.08f, cx - hw + 0.32f, cz - hd - 0.06f, cz + hd + 0.06f)
            val hitRight = segmentIntersectsAabb2D(desiredTx, desiredTz, rayDx, rayDz, cx + hw - 0.32f, cx + hw + 0.08f, cz - hd - 0.06f, cz + hd + 0.06f)
            var tWall = min(hitBack, min(hitLeft, hitRight))
            if (zone.id == "stone_grove_library") {
                val hitFrontL = segmentIntersectsAabb2D(desiredTx, desiredTz, rayDx, rayDz, cx - hw - 0.06f, cx - 1.05f, cz + hd - 0.36f, cz + hd + 0.08f)
                val hitFrontR = segmentIntersectsAabb2D(desiredTx, desiredTz, rayDx, rayDz, cx + 1.05f, cx + hw + 0.06f, cz + hd - 0.36f, cz + hd + 0.08f)
                tWall = min(tWall, min(hitFrontL, hitFrontR))
            } else if (zone.id == "vernacular_enterable") {
                val fp = SenviaEnterableBuildingInteriors.computePlacement(registry, SenviaNoaaBiomeAndWorldManager.activeBiome)
                if (!fp.openFrontMouth) {
                    val hitFrontL = segmentIntersectsAabb2D(desiredTx, desiredTz, rayDx, rayDz, cx - hw - 0.06f, cx - fp.doorHalfWidthM, cz + hd - fp.wallThickM - 0.04f, cz + hd + 0.08f)
                    val hitFrontR = segmentIntersectsAabb2D(desiredTx, desiredTz, rayDx, rayDz, cx + fp.doorHalfWidthM, cx + hw + 0.06f, cz + hd - fp.wallThickM - 0.04f, cz + hd + 0.08f)
                    tWall = min(tWall, min(hitFrontL, hitFrontR))
                }
            }
            if (tWall < 1.0f) {
                safeDist = min(safeDist, (tWall * rawBoomDist - 0.20f).coerceAtLeast(0.55f))
            }
        }

        effectiveBoomDistM = safeDist.coerceAtLeast(0.55f)
        if (!initialized) {
            smoothedBoomDistM = effectiveBoomDistM
        } else {
            val boomRate = if (effectiveBoomDistM < smoothedBoomDistM) 16.5f else 7.2f
            smoothedBoomDistM += (effectiveBoomDistM - smoothedBoomDistM) * (1.0f - exp(-boomRate * dt)).coerceIn(0.05f, 1.0f)
        }
        springCompressionRatio = (smoothedBoomDistM / rawBoomDist.coerceAtLeast(0.1f)).coerceIn(0.25f, 1.0f)

        var desiredEx = (desiredTx + boomBackX * smoothedBoomDistM).coerceIn(0.22f, wxMax - 0.22f)
        var desiredEz = (desiredTz + boomBackZ * smoothedBoomDistM).coerceIn(0.22f, wzMax - 0.22f)
        var desiredEy = desiredTy + boomBackY * smoothedBoomDistM + requiredLiftY
        if (activeZone != null && bestEntry01 > 0.01f) {
            val maxInteriorEyeY = activeZone.eaveCeilingY - 0.28f
            if (desiredEy > maxInteriorEyeY) {
                desiredEy = desiredEy * (1.0f - bestEntry01) + min(desiredEy, maxInteriorEyeY) * bestEntry01
            }
        }
        // Nudge camera sightline laterally around Sanctuary Pavilion pillars so no column blocks the Steward
        val pilXs = activeSanctuaryPillarsX
        val pilZs = activeSanctuaryPillarsZ
        if (pilXs != null && pilZs != null) {
            val segDx = desiredTx - desiredEx
            val segDz = desiredTz - desiredEz
            val segLenSq = segDx * segDx + segDz * segDz
            if (segLenSq > 0.16f) {
                val segLen = sqrt(segLenSq)
                val pNx = -segDz / segLen
                val pNz = segDx / segLen
                for (pi in pilXs.indices) {
                    val px = pilXs[pi]
                    val pz = pilZs[pi]
                    val tProj = ((px - desiredEx) * segDx + (pz - desiredEz) * segDz) / segLenSq
                    if (tProj in 0.08f..0.94f) {
                        val cpx = desiredEx + segDx * tProj
                        val cpz = desiredEz + segDz * tProj
                        val perp = sqrt((px - cpx) * (px - cpx) + (pz - cpz) * (pz - cpz))
                        if (perp < 0.38f) {
                            val sideSign = if ((px - cpx) * pNx + (pz - cpz) * pNz >= 0f) -1f else 1f
                            desiredEx = (desiredEx + pNx * sideSign * 0.42f).coerceIn(0.22f, wxMax - 0.22f)
                            desiredEz = (desiredEz + pNz * sideSign * 0.42f).coerceIn(0.22f, wzMax - 0.22f)
                        }
                    }
                }
            }
        }
        val finalFloorY = registry.terrainHeightAt(desiredEx, desiredEz) + registry.waterDepthAt(desiredEx, desiredEz) + 0.34f
        if (desiredEy < finalFloorY) {
            desiredEy = finalFloorY
        }

        if (!initialized) {
            targetX = desiredTx; targetY = desiredTy; targetZ = desiredTz
            eyeX = desiredEx; eyeY = desiredEy; eyeZ = desiredEz
            initialized = true
        } else {
            val targetAlpha = (1.0f - exp(-18.5f * dt)).coerceIn(0.08f, 1.0f)
            val eyeAlpha = (1.0f - exp(-14.5f * dt)).coerceIn(0.06f, 1.0f)
            targetX += (desiredTx - targetX) * targetAlpha
            targetY += (desiredTy - targetY) * targetAlpha
            targetZ += (desiredTz - targetZ) * targetAlpha

            eyeX += (desiredEx - eyeX) * eyeAlpha
            eyeY += (desiredEy - eyeY) * eyeAlpha
            eyeZ += (desiredEz - eyeZ) * eyeAlpha

            val eyeFloor = registry.terrainHeightAt(eyeX, eyeZ) + registry.waterDepthAt(eyeX, eyeZ) + 0.30f
            if (eyeY < eyeFloor) eyeY = eyeFloor
        }

        val vx = targetX - eyeX
        val vy = targetY - eyeY
        val vz = targetZ - eyeZ
        val vLen = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1.0e-4f)
        fwdX = vx / vLen
        fwdY = vy / vLen
        fwdZ = vz / vLen

        val horizLen = sqrt(fwdX * fwdX + fwdZ * fwdZ)
        if (horizLen > 1.0e-3f) {
            rightX = -fwdZ / horizLen
            rightY = 0.0f
            rightZ = fwdX / horizLen

            upX = -(fwdX * fwdY) / horizLen
            upY = horizLen
            upZ = -(fwdZ * fwdY) / horizLen
        } else {
            rightX = -sinYaw
            rightY = 0.0f
            rightZ = cosYaw
            upX = cosYaw
            upY = 0.0f
            upZ = sinYaw
        }
    }

    fun focalPixels(wScreen: Float, hScreen: Float, zoom: Float): Float {
        val zFactor = zoom.coerceIn(0.55f, 16.0f)
        val halfFovRad = (((framingPreset.baseFovYDeg + dynamicFovBoostDeg) * 0.5f) * (PI.toFloat() / 180.0f))
        val baseFocal = (min(wScreen, hScreen) * 0.5f) / tan(halfFovRad).coerceAtLeast(0.25f)
        return baseFocal * zFactor.pow(0.74f)
    }

    fun cameraDepthOf(wx: Float, wy: Float, wz: Float): Float {
        return (wx - eyeX) * fwdX + (wy - eyeY) * fwdY + (wz - eyeZ) * fwdZ
    }

    fun projectPoint(
        wx: Float,
        wy: Float,
        wz: Float,
        wScreen: Float,
        hScreen: Float,
        zoom: Float,
        out: FloatArray,
        density: Float = 1.0f,
    ) {
        val dx = wx - eyeX
        val dy = wy - eyeY
        val dz = wz - eyeZ

        val camRight = dx * rightX + dy * rightY + dz * rightZ
        val camUp = dx * upX + dy * upY + dz * upZ
        val camDepth = dx * fwdX + dy * fwdY + dz * fwdZ

        val focal = focalPixels(wScreen, hScreen, zoom)
        val cx = wScreen * 0.5f
        val cy = hScreen * SCREEN_CENTER_Y_FRAC
        val safeDens = density.coerceAtLeast(0.25f)

        if (camDepth < NEAR_CLIP_M) {
            out[0] = cx + (camRight / NEAR_CLIP_M) * focal
            out[1] = cy - (camUp / NEAR_CLIP_M) * focal
            out[2] = ((focal / NEAR_CLIP_M) / (PX_PER_METER_AT_UNIT_SCALE * safeDens)).coerceIn(0.04f, 24.0f)
            out[3] = -1.0f
            return
        }

        val sx = (cx + (camRight / camDepth) * focal).coerceIn(-4096.0f, wScreen + 4096.0f)
        val sy = (cy - (camUp / camDepth) * focal).coerceIn(-4096.0f, hScreen + 4096.0f)
        out[0] = sx
        out[1] = sy
        // Exact 1:1 SI pinhole scale: out[2] * 32.0f * density == focal / camDepth (true pixels per meter at camDepth!)
        out[2] = ((focal / camDepth) / (PX_PER_METER_AT_UNIT_SCALE * safeDens)).coerceIn(0.04f, 24.0f)
        out[3] = camDepth
    }

    fun computeRawHorizonScreenY(wScreen: Float, hScreen: Float, zoom: Float): Float {
        val focal = focalPixels(wScreen, hScreen, zoom)
        val cy = hScreen * SCREEN_CENTER_Y_FRAC
        val horizLen = sqrt(fwdX * fwdX + fwdZ * fwdZ).coerceAtLeast(0.06f)
        return cy + (fwdY / horizLen) * focal
    }

    fun computeHorizonScreenY(wScreen: Float, hScreen: Float, zoom: Float): Float {
        return computeRawHorizonScreenY(wScreen, hScreen, zoom).coerceIn(hScreen * 0.03f, hScreen * 0.88f)
    }

    fun unprojectScreenToTerrain(
        sx: Float,
        sy: Float,
        wScreen: Float,
        hScreen: Float,
        zoom: Float,
        registry: GroveFieldRegistry,
        outWorldXZ: FloatArray,
    ): Boolean {
        val focal = focalPixels(wScreen, hScreen, zoom)
        val nx = (sx - wScreen * 0.5f) / focal
        val ny = (hScreen * SCREEN_CENTER_Y_FRAC - sy) / focal

        var rdx = fwdX + nx * rightX + ny * upX
        var rdy = fwdY + nx * rightY + ny * upY
        var rdz = fwdZ + nx * rightZ + ny * upZ
        val rLen = sqrt(rdx * rdx + rdy * rdy + rdz * rdz).coerceAtLeast(1.0e-4f)
        rdx /= rLen; rdy /= rLen; rdz /= rLen

        val wxMax = registry.worldExtentX()
        val wzMax = registry.worldExtentZ()

        if (rdy >= -0.02f) {
            val hLen = sqrt(rdx * rdx + rdz * rdz).coerceAtLeast(1.0e-3f)
            outWorldXZ[0] = (eyeX + (rdx / hLen) * 28.0f).coerceIn(0.10f, wxMax - 0.10f)
            outWorldXZ[1] = (eyeZ + (rdz / hLen) * 28.0f).coerceIn(0.10f, wzMax - 0.10f)
            return true
        }

        var prevT = 0.25f
        var t = 0.45f
        val maxT = 64.0f
        while (t <= maxT) {
            val px = eyeX + rdx * t
            val py = eyeY + rdy * t
            val pz = eyeZ + rdz * t
            val clampedX = px.coerceIn(0.25f, wxMax - 0.25f)
            val clampedZ = pz.coerceIn(0.25f, wzMax - 0.25f)
            val surfY = registry.terrainHeightAt(clampedX, clampedZ) + registry.waterDepthAt(clampedX, clampedZ)
            if (py <= surfY) {
                var lo = prevT
                var hi = t
                for (iter in 0 until 4) {
                    val mid = 0.5f * (lo + hi)
                    val mx = (eyeX + rdx * mid).coerceIn(0.25f, wxMax - 0.25f)
                    val my = eyeY + rdy * mid
                    val mz = (eyeZ + rdz * mid).coerceIn(0.25f, wzMax - 0.25f)
                    if (my <= registry.terrainHeightAt(mx, mz) + registry.waterDepthAt(mx, mz)) {
                        hi = mid
                    } else {
                        lo = mid
                    }
                }
                val hitT = 0.5f * (lo + hi)
                outWorldXZ[0] = (eyeX + rdx * hitT).coerceIn(0.10f, wxMax - 0.10f)
                outWorldXZ[1] = (eyeZ + rdz * hitT).coerceIn(0.10f, wzMax - 0.10f)
                return true
            }
            prevT = t
            t += 0.28f + t * 0.05f
        }

        outWorldXZ[0] = (eyeX + rdx * 22.0f).coerceIn(0.55f, wxMax - 0.55f)
        outWorldXZ[1] = (eyeZ + rdz * 22.0f).coerceIn(0.55f, wzMax - 0.55f)
        return false
    }

    private fun wrapAnglePi(a: Float): Float {
        var r = a
        val twoPi = 2.0f * PI.toFloat()
        while (r > PI.toFloat()) r -= twoPi
        while (r < -PI.toFloat()) r += twoPi
        return r
    }

    fun formatCompactCameraStatus(): String {
        val yawDeg = Math.toDegrees(yawOffsetRad.toDouble()).toFloat()
        val pitchDeg = Math.toDegrees(pitchRad.toDouble()).toFloat()
        return String.format(
            Locale.US,
            "%s [Eye(%.1f,%.1f,%.1f) -> Tgt(%.1f,%.1f,%.1f) • Boom %.2fm (%.0f%%) • Orbit %+.0f° / Pitch %+.0f°]",
            framingPreset.label,
            eyeX, eyeY, eyeZ,
            targetX, targetY, targetZ,
            effectiveBoomDistM,
            springCompressionRatio * 100f,
            yawDeg,
            pitchDeg,
        )
    }
}

/**
 * Stochastic Anti-Tiling & Multi-Scale Organic Texture Variance Engine (`GroveTextureVariance`):
 * Breaks wallpaper/checkerboard repetition across terrain quads, basalt boulders, moss cushions,
 * tree bark segments, foliage boughs, and fauna coats using allocation-free Wang spatial hashing
 * and pre-cached organic `LightingColorFilter` micro-tints!
 */
object GroveTextureVariance {
    private val ORGANIC_TINT_FILTERS: Array<LightingColorFilter> = arrayOf(
        LightingColorFilter(0xFFFAF9F6.toInt(), 0x00020202),
        LightingColorFilter(0xFFF4F1EA.toInt(), 0x00030302),
        LightingColorFilter(0xFFEBEFEE.toInt(), 0x00020303),
        LightingColorFilter(0xFFEDF1E9.toInt(), 0x00020402),
        LightingColorFilter(0xFFF2ECE6.toInt(), 0x00030202),
        LightingColorFilter(0xFFE9EDEE.toInt(), 0x00020203),
        LightingColorFilter(0xFFF4F1E8.toInt(), 0x00030302),
        LightingColorFilter(0xFFEAEFE9.toInt(), 0x00020302),
        LightingColorFilter(0xFFEEECE9.toInt(), 0x00030202),
        LightingColorFilter(0xFFF3EFE8.toInt(), 0x00040302),
        LightingColorFilter(0xFFECEFEA.toInt(), 0x00020302),
        LightingColorFilter(0xFFF0EDE6.toInt(), 0x00030302),
        LightingColorFilter(0xFFEAF0EF.toInt(), 0x00020303),
        LightingColorFilter(0xFFF4EEE8.toInt(), 0x00030202),
        LightingColorFilter(0xFFEDEEEA.toInt(), 0x00020202),
        LightingColorFilter(0xFFF1EFEC.toInt(), 0x00020202),
    )

    private val ANTI_TILE_ANGLES_DEG = floatArrayOf(
        0.0f, 37.5f, 79.0f, 118.5f, 154.0f, 197.5f, 236.0f, 281.5f,
        319.0f, 53.0f, 102.5f, 137.5f, 173.0f, 222.5f, 264.0f, 304.5f,
    )

    fun hash2D(ix: Int, iz: Int, salt: Int = 0x9E37): Int {
        var h = ix * 0x27D4EB2D xor (iz * 0x165667B1) xor (salt * 0x1B873593)
        h = (h xor 61) xor (h ushr 16)
        h += (h shl 3)
        h = h xor (h ushr 4)
        h *= 0x27D4EB2D
        h = h xor (h ushr 15)
        return h
    }

    fun unitFromHash(hash: Int, shift: Int = 0): Float {
        return (((hash ushr shift) and 0x0FFF).toFloat() / 4095.0f)
    }

    fun signedFromHash(hash: Int, shift: Int = 0): Float {
        return unitFromHash(hash, shift) * 2.0f - 1.0f
    }

    fun isotropicRotationDeg(hash: Int): Float {
        return ANTI_TILE_ANGLES_DEG[(hash ushr 4) and 15]
    }

    fun scaleJitter(hash: Int, shift: Int = 8, amplitude: Float = 0.20f): Float {
        return 1.0f + signedFromHash(hash, shift) * amplitude
    }

    fun uvPhaseOffsetPx(hash: Int, shift: Int = 12): Float {
        return unitFromHash(hash, shift) * 127.0f
    }

    fun mirrorParity(hash: Int, bit: Int = 20): Float {
        return if (((hash ushr bit) and 1) == 0) 1.0f else -1.0f
    }

    fun organicTintFilter(hash: Int): LightingColorFilter {
        return ORGANIC_TINT_FILTERS[hash and 15]
    }

    fun selectVariedTerrainTexture(
        reg: GroveFieldRegistry,
        gx: Int,
        gz: Int,
        slopeNy: Float,
        cameraZoom: Float,
        hash: Int,
        includeWater: Boolean = false,
    ): GroveMaterialTexture {
        val i2 = reg.idx2D(gx, gz)
        if (includeWater && reg.waterDepthM[i2] > 0.015f) {
            return GroveMaterialTexture.POND_CAUSTIC_WATER
        }
        val s0 = reg.idxSoil(gx, 0, gz)
        val rockR = reg.rockResistanceR[s0]
        val cond = reg.soilConductivity[i2]
        val soilN = reg.soilNutrientsN[s0]
        val soilW = reg.soilMoistureW[s0]
        val shade = reg.canopyShadow2D[i2]
        val dither = signedFromHash(hash, 6) * 0.14f

        val steepness = (1.0f - slopeNy).coerceIn(0f, 1f)
        if (cond + dither * 0.45f > 1.72f || rockR + steepness * 0.55f + dither > 0.78f) {
            return GroveMaterialTexture.BASALT_RIDGE_STONE
        }
        if (shade + dither < 0.28f && soilW < 0.74f) {
            return GroveMaterialTexture.MEADOW_SUN_GRASS
        }
        if ((soilN + dither > 0.60f && cameraZoom >= 1.35f) || (soilN + dither > 0.70f)) {
            return GroveMaterialTexture.SOIL_HUMUS_CRUMB
        }
        if (shade + soilW * 0.35f + dither > 0.88f) {
            return GroveMaterialTexture.MOSS_CUSHION_BRYOPHYTE
        }
        return GroveMaterialTexture.FOREST_MOSS_LOAM
    }
}

/**
 * Allocation-free 3D Local Triangle, Hydrostatic Shoreline Contour & Near-Plane Sutherland-Hodgman Clipper (`GroveTerrainMeshClipper`):
 * - Enforces non-wrapping unit-cell topology (`x in 0 until sizeX - 1`, `z in 0 until sizeZ - 1`, `xNext = x + 1`, `zNext = z + 1`).
 * - Decomposes every cell into two planar local triangles: Triangle A `(00, 10, 11)` and Triangle B `(00, 11, 01)`.
 * - Separates solid ground elevation (`terrainElevationM`) from the independent wet-cell water surface (`waterSurfaceY`),
 *   clipping water triangles along the exact shoreline contour `waterSurfaceY - terrainElevation >= 0` so water never climbs dry banks!
 * - Clips 3D triangles against `ThirdPersonCameraRig.NEAR_CLIP_M` before perspective projection so foreground ground never explodes into wedges or holes!
 */
class GroveTerrainMeshClipper {
    private val inX = FloatArray(8)
    private val inY = FloatArray(8)
    private val inZ = FloatArray(8)
    private val inH = FloatArray(8)

    private val midX = FloatArray(8)
    private val midY = FloatArray(8)
    private val midZ = FloatArray(8)

    private val outX = FloatArray(8)
    private val outY = FloatArray(8)
    private val outZ = FloatArray(8)

    private val scrX = FloatArray(8)
    private val scrY = FloatArray(8)
    private val projTmp = FloatArray(4)

    var lastProjectedAvgScale: Float = 1.0f
        private set
    var lastCentroidScreenX: Float = 0.0f
        private set
    var lastCentroidScreenY: Float = 0.0f
        private set

    fun computeHydrostaticWaterSurfaceY(
        reg: GroveFieldRegistry,
        i00: Int,
        i10: Int,
        i11: Int,
        i01: Int,
    ): Float {
        var sumSurf = 0.0f
        var count = 0
        val hw00 = reg.waterDepthM[i00]
        val hw10 = reg.waterDepthM[i10]
        val hw11 = reg.waterDepthM[i11]
        val hw01 = reg.waterDepthM[i01]
        if (hw00 > 0.012f) { sumSurf += reg.terrainElevationM[i00] + hw00; count += 1 }
        if (hw10 > 0.012f) { sumSurf += reg.terrainElevationM[i10] + hw10; count += 1 }
        if (hw11 > 0.012f) { sumSurf += reg.terrainElevationM[i11] + hw11; count += 1 }
        if (hw01 > 0.012f) { sumSurf += reg.terrainElevationM[i01] + hw01; count += 1 }
        return if (count > 0) sumSurf / count.toFloat() else Float.NaN
    }

    fun buildGroundTrianglePath(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        wScreen: Float,
        hScreen: Float,
        thirdPersonRig: ThirdPersonCameraRig?,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        outPath: Path,
    ): Boolean {
        midX[0] = ax; midY[0] = ay; midZ[0] = az
        midX[1] = bx; midY[1] = by; midZ[1] = bz
        midX[2] = cx; midY[2] = cy; midZ[2] = cz
        return clipNearAndProjectPolygon(3, wScreen, hScreen, thirdPersonRig, projectFn, outPath)
    }

    fun buildShorelineClippedWaterTrianglePath(
        ax: Float, ayTerrain: Float, az: Float,
        bx: Float, byTerrain: Float, bz: Float,
        cx: Float, cyTerrain: Float, cz: Float,
        waterSurfaceY: Float,
        wScreen: Float,
        hScreen: Float,
        thirdPersonRig: ThirdPersonCameraRig?,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        outPath: Path,
    ): Boolean {
        inX[0] = ax; inY[0] = waterSurfaceY; inZ[0] = az; inH[0] = (waterSurfaceY + 0.004f) - ayTerrain
        inX[1] = bx; inY[1] = waterSurfaceY; inZ[1] = bz; inH[1] = (waterSurfaceY + 0.004f) - byTerrain
        inX[2] = cx; inY[2] = waterSurfaceY; inZ[2] = cz; inH[2] = (waterSurfaceY + 0.004f) - cyTerrain

        var wetCount = 0
        var prevIdx = 2
        var prevH = inH[2]
        var prevInside = prevH >= 0.0f

        for (curIdx in 0 until 3) {
            val curH = inH[curIdx]
            val curInside = curH >= 0.0f
            if (curInside != prevInside) {
                val denom = (prevH - curH)
                val t = if (abs(denom) > 1.0e-6f) (prevH / denom).coerceIn(0.0f, 1.0f) else 0.5f
                if (wetCount < 7) {
                    midX[wetCount] = inX[prevIdx] + (inX[curIdx] - inX[prevIdx]) * t
                    midY[wetCount] = waterSurfaceY
                    midZ[wetCount] = inZ[prevIdx] + (inZ[curIdx] - inZ[prevIdx]) * t
                    wetCount += 1
                }
            }
            if (curInside && wetCount < 7) {
                midX[wetCount] = inX[curIdx]
                midY[wetCount] = waterSurfaceY
                midZ[wetCount] = inZ[curIdx]
                wetCount += 1
            }
            prevIdx = curIdx
            prevH = curH
            prevInside = curInside
        }
        if (wetCount < 3) return false
        return clipNearAndProjectPolygon(wetCount, wScreen, hScreen, thirdPersonRig, projectFn, outPath)
    }

    private fun clipNearAndProjectPolygon(
        vertCountIn: Int,
        wScreen: Float,
        hScreen: Float,
        rig: ThirdPersonCameraRig?,
        projectFn: (Float, Float, Float, FloatArray) -> Unit,
        outPath: Path,
    ): Boolean {
        var polyCount = 0
        if (rig != null) {
            val nearD = ThirdPersonCameraRig.NEAR_CLIP_M
            var prevIdx = vertCountIn - 1
            var prevDist = rig.cameraDepthOf(midX[prevIdx], midY[prevIdx], midZ[prevIdx]) - nearD
            var prevInside = prevDist >= 0.0f

            for (curIdx in 0 until vertCountIn) {
                val curDist = rig.cameraDepthOf(midX[curIdx], midY[curIdx], midZ[curIdx]) - nearD
                val curInside = curDist >= 0.0f
                if (curInside != prevInside) {
                    val denom = prevDist - curDist
                    val t = if (abs(denom) > 1.0e-6f) (prevDist / denom).coerceIn(0.0f, 1.0f) else 0.5f
                    if (polyCount < 7) {
                        outX[polyCount] = midX[prevIdx] + (midX[curIdx] - midX[prevIdx]) * t
                        outY[polyCount] = midY[prevIdx] + (midY[curIdx] - midY[prevIdx]) * t
                        outZ[polyCount] = midZ[prevIdx] + (midZ[curIdx] - midZ[prevIdx]) * t
                        polyCount += 1
                    }
                }
                if (curInside && polyCount < 7) {
                    outX[polyCount] = midX[curIdx]
                    outY[polyCount] = midY[curIdx]
                    outZ[polyCount] = midZ[curIdx]
                    polyCount += 1
                }
                prevIdx = curIdx
                prevDist = curDist
                prevInside = curInside
            }
            if (polyCount < 3) return false
        } else {
            polyCount = vertCountIn
            for (k in 0 until polyCount) {
                outX[k] = midX[k]
                outY[k] = midY[k]
                outZ[k] = midZ[k]
            }
        }

        var minSx = Float.POSITIVE_INFINITY
        var maxSx = Float.NEGATIVE_INFINITY
        var minSy = Float.POSITIVE_INFINITY
        var maxSy = Float.NEGATIVE_INFINITY
        var sumScale = 0.0f
        var sumSx = 0.0f
        var sumSy = 0.0f

        for (k in 0 until polyCount) {
            projectFn(outX[k], outY[k], outZ[k], projTmp)
            if (rig == null && projTmp[3] <= 0.0f) return false
            val sx = projTmp[0]
            val sy = projTmp[1]
            scrX[k] = sx
            scrY[k] = sy
            if (sx < minSx) minSx = sx
            if (sx > maxSx) maxSx = sx
            if (sy < minSy) minSy = sy
            if (sy > maxSy) maxSy = sy
            sumScale += projTmp[2]
            sumSx += sx
            sumSy += sy
        }

        if (maxSx < -48.0f || minSx > wScreen + 48.0f || maxSy < -48.0f || minSy > hScreen + 48.0f) {
            return false
        }

        val invN = 1.0f / polyCount.toFloat()
        lastProjectedAvgScale = sumScale * invN
        lastCentroidScreenX = sumSx * invN
        lastCentroidScreenY = sumSy * invN

        outPath.reset()
        outPath.moveTo(scrX[0], scrY[0])
        for (k in 1 until polyCount) {
            outPath.lineTo(scrX[k], scrY[k])
        }
        outPath.close()
        return true
    }
}


/**
 * CGI Curved 3D Surface Texture Warper & Per-Vertex Blinn-Phong / Marschner Highlighter (`GroveCurvedSurfaceTexturer`):
 * Advances surface texturing beyond flat 2D affine `BitmapShader` fills by projecting textures across curved 3D
 * cylindrical tubes (tree trunks, bowed split-and-slip limbs, fusiform muscle bellies, mammal/avian/serpent torsos)
 * and ellipsoidal domes (basalt boulders, moss cushions) via `Canvas.drawBitmapMesh`:
 *   - Cylindrical radial foreshortening `r_perp(v) = R(u) * sin(pi/2 * v)` compresses texels naturally toward curved grazing edges!
 *   - Quadratic-Bezier centerline tracking bends UV coordinates smoothly along arched spines, necks, tails, and limbs!
 *   - Per-vertex shading evaluates Lambertian `n.L` + Fresnel/Marschner grazing rim sheen + ambient occlusion!
 */
object GroveCurvedSurfaceTexturer {
    const val MESH_COLS: Int = 6
    const val MESH_ROWS: Int = 4
    private const val VERT_COUNT: Int = (MESH_COLS + 1) * (MESH_ROWS + 1)

    private val meshVerts = FloatArray(VERT_COUNT * 2)
    private val meshColors = IntArray(VERT_COUNT)

    fun drawCurvedTubeSurface(
        canvas: Canvas,
        bmp: Bitmap,
        x0: Float,
        y0: Float,
        ctrlX: Float,
        ctrlY: Float,
        x1: Float,
        y1: Float,
        r0Px: Float,
        rMidPx: Float,
        r1Px: Float,
        sunSide: Float,
        spatialHash: Int,
        envAlpha: Int,
        anisotropicRimGain: Float,
        paint: Paint,
    ) {
        val rGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 3) * 0.07f
        val gGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 11) * 0.08f
        val bGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 19) * 0.06f
        val flipU = GroveTextureVariance.mirrorParity(spatialHash, 23) < 0f
        val halfPi = (PI * 0.5).toFloat()

        var vIdx = 0
        for (row in 0..MESH_ROWS) {
            val rawU = row.toFloat() / MESH_ROWS.toFloat()
            val u = if (flipU) (1.0f - rawU) else rawU
            val omU = 1.0f - u

            // Quadratic Bezier centerline C(u) & analytical tangent C'(u)
            val cx = omU * omU * x0 + 2.0f * omU * u * ctrlX + u * u * x1
            val cy = omU * omU * y0 + 2.0f * omU * u * ctrlY + u * u * y1

            val txRaw = 2.0f * omU * (ctrlX - x0) + 2.0f * u * (x1 - ctrlX)
            val tyRaw = 2.0f * omU * (ctrlY - y0) + 2.0f * u * (y1 - ctrlY)
            val tLen = sqrt(txRaw * txRaw + tyRaw * tyRaw).coerceAtLeast(1.0e-3f)
            val nx = -tyRaw / tLen
            val ny = txRaw / tLen

            // Smooth quadratic radius profile R(u) interpolating r0 -> rMid -> r1
            val radU = omU * omU * r0Px + 2.0f * omU * u * rMidPx + u * u * r1Px

            for (col in 0..MESH_COLS) {
                val s = (col.toFloat() / MESH_COLS.toFloat()) * 2.0f - 1.0f // [-1..+1] across cylinder cross-section
                val theta = s * halfPi
                // Cylindrical surface projection: x_perp = R * sin(theta), normal_z = cos(theta)!
                val sinT = sin(theta)
                val cosT = cos(theta).coerceAtLeast(0.0f)

                meshVerts[vIdx * 2] = cx + nx * (radU * sinT)
                meshVerts[vIdx * 2 + 1] = cy + ny * (radU * sinT)

                // Lambertian n.L + Kajiya-Kay / Marschner grazing rim highlight
                val nDotL = (sinT * sunSide * 0.72f + cosT * 0.68f).coerceIn(-0.35f, 1.0f)
                val lambert = (0.50f + 0.52f * nDotL.coerceAtLeast(0.0f))
                val grazing = (1.0f - cosT)
                val rimSheen = grazing * grazing * anisotropicRimGain
                val shade = (lambert + rimSheen).coerceIn(0.30f, 1.26f)

                val cr = (255.0f * shade * rGain).toInt().coerceIn(0, 255)
                val cg = (255.0f * shade * gGain).toInt().coerceIn(0, 255)
                val cb = (255.0f * shade * bGain).toInt().coerceIn(0, 255)
                meshColors[vIdx] = Color.argb(envAlpha.coerceIn(0, 255), cr, cg, cb)
                vIdx += 1
            }
        }

        paint.shader = null
        paint.colorFilter = null
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawBitmapMesh(bmp, MESH_COLS, MESH_ROWS, meshVerts, 0, meshColors, 0, paint)
    }

    fun drawCurvedDomeSurface(
        canvas: Canvas,
        bmp: Bitmap,
        cx: Float,
        cy: Float,
        rxPx: Float,
        ryPx: Float,
        sunSide: Float,
        spatialHash: Int,
        envAlpha: Int,
        paint: Paint,
    ) {
        val rGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 5) * 0.07f
        val gGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 13) * 0.07f
        val bGain = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, 21) * 0.07f
        val halfPi = (PI * 0.5).toFloat()

        var vIdx = 0
        for (row in 0..MESH_ROWS) {
            val sv = (row.toFloat() / MESH_ROWS.toFloat()) * 2.0f - 1.0f
            for (col in 0..MESH_COLS) {
                val su = (col.toFloat() / MESH_COLS.toFloat()) * 2.0f - 1.0f
                // Squircular / ellipsoidal dome mapping with spherical radial foreshortening!
                val ex = su * sqrt((1.0f - 0.5f * sv * sv).coerceAtLeast(0.0f))
                val ey = sv * sqrt((1.0f - 0.5f * su * su).coerceAtLeast(0.0f))
                val rho = sqrt(ex * ex + ey * ey).coerceIn(0.0f, 1.0f)
                val curvedScale = if (rho > 1.0e-4f) (sin(rho * halfPi) / rho) else halfPi
                val dx = ex * curvedScale * 0.72f
                val dy = ey * curvedScale * 0.72f
                val nz = cos(rho * halfPi).coerceAtLeast(0.05f)

                meshVerts[vIdx * 2] = cx + dx * rxPx * 1.38f
                meshVerts[vIdx * 2 + 1] = cy + dy * ryPx * 1.38f

                val nDotL = (ex * sunSide * 0.58f - ey * 0.46f + nz * 0.66f).coerceIn(0.0f, 1.0f)
                val shade = (0.46f + 0.62f * nDotL).coerceIn(0.32f, 1.18f)
                val cr = (255.0f * shade * rGain).toInt().coerceIn(0, 255)
                val cg = (255.0f * shade * gGain).toInt().coerceIn(0, 255)
                val cb = (255.0f * shade * bGain).toInt().coerceIn(0, 255)
                meshColors[vIdx] = Color.argb(envAlpha.coerceIn(0, 255), cr, cg, cb)
                vIdx += 1
            }
        }

        paint.shader = null
        paint.colorFilter = null
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawBitmapMesh(bmp, MESH_COLS, MESH_ROWS, meshVerts, 0, meshColors, 0, paint)
    }
}

/**
 * Stage 140: Soft Radiometric Light-Reflection Material & Post-Processing Pipeline.
 * Models surface colors as reflected incident skylight/sunlight with gentle chroma softening,
 * lifted ambient shadows, smooth highlight roll-off, and rounded organic contour smoothing.
 */
object GroveSoftRadiometricPipeline {
    private val sceneColorMatrix = ColorMatrix()
    private val sceneSatMatrix = ColorMatrix()
    private val sceneTempMatrix = ColorMatrix()
    private var cachedPostFilter: ColorMatrixColorFilter? = null
    private var cachedFilterKey: Int = Int.MIN_VALUE
    private var cachedCornerEffect: CornerPathEffect? = null
    private var cachedCornerDensityKey: Int = -1

    fun configureScenePostProcessFilter(
        solar: SolarTraversalTracker,
        sky: RelativeSpaceSkyCloudSystem,
        fog: GrovePsychrometricFogEngine,
    ): ColorMatrixColorFilter {
        val isDay = solar.sunAboveHorizon
        val sunElevDeg = solar.solarElevationDeg
        val overcast01 = sky.effectivePrecipitationOvercast01().coerceIn(0f, 1f)
        val fog01 = fog.fogDensityNorm.coerceIn(0f, 1f)
        val twilight01 = (1.0f - abs(sunElevDeg - 1.5f) / 10.5f).coerceIn(0f, 1f)

        val key = ((sunElevDeg * 2f).roundToInt() shl 16) xor
            ((overcast01 * 20f).roundToInt() shl 8) xor
            (fog01 * 20f).roundToInt()
        val existing = cachedPostFilter
        if (existing != null && key == cachedFilterKey) return existing

        val satBase = when {
            !isDay -> 0.48f
            twilight01 > 0.35f -> 0.72f
            else -> 0.78f
        }
        val sat = (satBase * (1.0f - 0.16f * overcast01) * (1.0f - 0.12f * fog01)).coerceIn(0.42f, 0.80f)
        val rBal = (0.95f + 0.04f * twilight01 - 0.03f * (if (isDay) 0f else 1f)).coerceIn(0.88f, 1.00f)
        val gBal = (0.95f + 0.01f * twilight01).coerceIn(0.90f, 0.98f)
        val bBal = (0.94f + 0.05f * (if (isDay) overcast01 * 0.6f else 1f)).coerceIn(0.90f, 1.01f)
        val shadowLift = 3.5f + 3.0f * fog01 + 2.0f * overcast01

        sceneSatMatrix.reset()
        sceneSatMatrix.setSaturation(sat)
        sceneTempMatrix.reset()
        sceneTempMatrix.setScale(rBal, gBal, bBal, 1.0f)
        sceneColorMatrix.reset()
        sceneColorMatrix.setConcat(sceneTempMatrix, sceneSatMatrix)
        val arr = sceneColorMatrix.array
        arr[4] += shadowLift
        arr[9] += shadowLift
        arr[14] += shadowLift + (if (!isDay) 2.5f else 0.5f)

        val rebuilt = ColorMatrixColorFilter(sceneColorMatrix)
        cachedPostFilter = rebuilt
        cachedFilterKey = key
        return rebuilt
    }

    fun softenReflectedMaterialArgb(
        rawArgb: Int,
        lightIntensity01: Float = 0.88f,
        desat01: Float = 0.24f,
    ): Int {
        val a = (rawArgb ushr 24) and 0xFF
        val r = ((rawArgb ushr 16) and 0xFF).toFloat()
        val g = ((rawArgb ushr 8) and 0xFF).toFloat()
        val b = (rawArgb and 0xFF).toFloat()
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val dAmt = desat01.coerceIn(0f, 0.85f)
        val lScale = lightIntensity01.coerceIn(0.35f, 1.08f)
        val floor = 10.0f
        val nr = ((r + (luma - r) * dAmt) * lScale + floor * (1f - lScale * 0.5f)).roundToInt().coerceIn(0, 245)
        val ng = ((g + (luma - g) * dAmt) * lScale + floor * (1f - lScale * 0.5f)).roundToInt().coerceIn(0, 245)
        val nb = ((b + (luma - b) * dAmt) * lScale + floor * (1f - lScale * 0.5f)).roundToInt().coerceIn(0, 245)
        return (a shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    fun smoothOrganicCornerEffect(d: Float): CornerPathEffect {
        val dKey = (d.coerceIn(0.5f, 6.0f) * 20f).roundToInt()
        val existing = cachedCornerEffect
        if (existing != null && dKey == cachedCornerDensityKey) return existing
        val created = CornerPathEffect((3.6f * d).coerceIn(1.5f, 18.0f))
        cachedCornerEffect = created
        cachedCornerDensityKey = dKey
        return created
    }
}

/**
 * Multi-Level Bilinear Mip-Pyramid Foreground 3D Color & Contrast Harmonizer (`GroveForegroundMipHarmonizer`):
 * Pre-integrates the rendered 3D scene through a reusable 3-level mip pyramid (`Mip1 -> Mip2 -> Mip3`)
 * so high-frequency polygon/sprite edges share uniform, polished radiometric color & contrast cohesion
 * before sharp HUD controls are drawn on top.
 */
object GroveForegroundMipHarmonizer {
    private var mip1Bmp: Bitmap? = null
    private var mip1Canvas: Canvas? = null
    private var mip2Bmp: Bitmap? = null
    private var mip2Canvas: Canvas? = null
    private var mip3Bmp: Bitmap? = null
    private var mip3Canvas: Canvas? = null

    private val srcRect = Rect()
    private val dstRect = RectF()
    private val midRect = Rect()
    private val mipPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val gradePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val blendPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val cohesionMatrix = ColorMatrix().apply {
        setSaturation(0.90f)
        val a = this.getArray()
        a[0] *= 1.04f; a[6] *= 1.03f; a[12] *= 1.02f
        a[4] += 4.5f; a[9] += 5.0f; a[14] += 6.0f
    }
    private val cohesionFilter = ColorMatrixColorFilter(cohesionMatrix)

    private fun ensureMipLevel(bmpRef: Bitmap?, targetW: Int, targetH: Int): Pair<Bitmap, Canvas> {
        val w = targetW.coerceAtLeast(16)
        val h = targetH.coerceAtLeast(16)
        if (bmpRef != null && !bmpRef.isRecycled && bmpRef.width == w && bmpRef.height == h) {
            return bmpRef to Canvas(bmpRef)
        }
        bmpRef?.recycle()
        val fresh = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        return fresh to Canvas(fresh)
    }

    fun compositeHarmonizedForeground(
        outCanvas: Canvas,
        sceneBmp: Bitmap,
        screenW: Float,
        screenH: Float,
        baseFilter: ColorMatrixColorFilter?,
        isDaylight: Boolean,
        fogDensity01: Float,
    ) {
        val sw = sceneBmp.width.coerceAtLeast(16)
        val sh = sceneBmp.height.coerceAtLeast(16)
        val w1 = (sw / 2).coerceAtLeast(16); val h1 = (sh / 2).coerceAtLeast(16)
        val w2 = (w1 / 2).coerceAtLeast(16); val h2 = (h1 / 2).coerceAtLeast(16)
        val w3 = (w2 / 2).coerceAtLeast(16); val h3 = (h2 / 2).coerceAtLeast(16)

        if (mip1Bmp == null || mip1Bmp!!.width != w1 || mip1Bmp!!.height != h1) {
            val (b, c) = ensureMipLevel(mip1Bmp, w1, h1)
            mip1Bmp = b; mip1Canvas = c
        }
        if (mip2Bmp == null || mip2Bmp!!.width != w2 || mip2Bmp!!.height != h2) {
            val (b, c) = ensureMipLevel(mip2Bmp, w2, h2)
            mip2Bmp = b; mip2Canvas = c
        }
        if (mip3Bmp == null || mip3Bmp!!.width != w3 || mip3Bmp!!.height != h3) {
            val (b, c) = ensureMipLevel(mip3Bmp, w3, h3)
            mip3Bmp = b; mip3Canvas = c
        }

        val b1 = mip1Bmp!!; val c1 = mip1Canvas!!
        val b2 = mip2Bmp!!; val c2 = mip2Canvas!!
        val b3 = mip3Bmp!!; val c3 = mip3Canvas!!

        // Downsample 3 bilinear mip levels: Scene -> Mip1 -> Mip2 -> Mip3
        srcRect.set(0, 0, sw, sh); midRect.set(0, 0, w1, h1)
        c1.drawBitmap(sceneBmp, srcRect, midRect, mipPaint)
        srcRect.set(0, 0, w1, h1); midRect.set(0, 0, w2, h2)
        c2.drawBitmap(b1, srcRect, midRect, mipPaint)
        srcRect.set(0, 0, w2, h2); midRect.set(0, 0, w3, h3)
        c3.drawBitmap(b2, srcRect, midRect, mipPaint)

        // Base graded foreground 3D composite
        srcRect.set(0, 0, sw, sh)
        dstRect.set(0f, 0f, screenW, screenH)
        gradePaint.colorFilter = baseFilter
        outCanvas.drawBitmap(sceneBmp, srcRect, dstRect, gradePaint)
        gradePaint.colorFilter = null

        // Mid-frequency mip color cohesion pass (Mip2 -> uniform shade & gentle edge harmony)
        srcRect.set(0, 0, w2, h2)
        blendPaint.colorFilter = cohesionFilter
        blendPaint.alpha = if (isDaylight) 36 else 30
        outCanvas.drawBitmap(b2, srcRect, dstRect, blendPaint)

        // Broad atmospheric radiance & unified contrast bloom (Mip3)
        srcRect.set(0, 0, w3, h3)
        blendPaint.alpha = (20 + (fogDensity01.coerceIn(0f, 1f) * 24f).roundToInt()).coerceIn(18, 44)
        outCanvas.drawBitmap(b3, srcRect, dstRect, blendPaint)
        blendPaint.alpha = 255
        blendPaint.colorFilter = null
    }
}
