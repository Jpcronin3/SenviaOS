package com.senvia.workspace.grove

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class FaunaPerceptionResult(
    val hasVisualLos: Boolean,
    val withinFov: Boolean,
    val heardFootstep: Boolean,
    val smelledDownwind: Boolean,
    val aware: Boolean,
    val distM: Float,
    val occlusionReason: String,
)

/**
 * 3D Line-of-Sight ray-marcher, species FOV cones, auditory/olfactory gating,
 * refined Rabbit ethology (`RABBIT_PERISCOPE_SCAN`, `RABBIT_FREEZE_CAMOUFLAGE`,
 * `RABBIT_THUMP_WARNING`, `RABBIT_ZIGZAG_BOLT`, `RABBIT_CAUTIOUS_PEEK`), and
 * authentic interspecies awareness (`FOX_EAR_TRIANGULATE`, `DOE_SHIELD_FAWN`,
 * `DEER_ALERT_STAMP`, `CURIOUS_TRUST_GAZE`, owl nocturnal silence & corvid watch).
 */
object GroveFaunaLineOfSightAndEthology {
    @Volatile var lastLosCheckBlockedCount: Long = 0L
    @Volatile var lastLosCheckClearCount: Long = 0L
    @Volatile var lastRabbitAlertStage: String = "FORAGE_CLOVER"
    @Volatile var lastInterspeciesCue: String = ""

    private val rabbitPanicTimerById = HashMap<String, Float>()
    private val rabbitThumpCooldownById = HashMap<String, Float>()
    private val lastSeenTargetByPredId = HashMap<String, FloatArray>() // [x, z, ageSec]

    /** Species horizontal field-of-view half-angle in radians. */
    fun speciesFovHalfAngleRad(speciesId: String): Float {
        val sp = speciesId.lowercase(java.util.Locale.US)
        return when {
            sp.contains("sylvilagus") || sp.contains("lepus") -> (165.0 * PI / 180.0).toFloat() // 330° near-panoramic lagomorph
            sp.contains("odocoileus") || sp.contains("cervus") || sp.contains("lama") -> (145.0 * PI / 180.0).toFloat()
            sp.contains("strix") || sp.contains("tyto") -> (55.0 * PI / 180.0).toFloat() // binocular owl (compensates via head swivel)
            sp.contains("vulpes") || sp.contains("lycalopex") || sp.contains("puma") || sp.contains("canis") -> (105.0 * PI / 180.0).toFloat()
            sp.contains("ardea") || sp.contains("corvus") || sp.contains("pavo") -> (130.0 * PI / 180.0).toFloat()
            else -> (120.0 * PI / 180.0).toFloat()
        }
    }

    /**
     * Checks 2.5D Line-of-Sight ray from observer `(ox, oy, oz)` to target `(tx, ty, tz)`
     * against terrain crests, woodland bushes, basalt boulders, Stone Library, and Teahouse walls.
     */
    fun hasClearLineOfSight(
        reg: GroveFieldRegistry,
        flora: GroveCollisionAndEffectsEngine?,
        ox: Float,
        oy: Float,
        oz: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        libPresent: Boolean = false,
        libCx: Float = 0f,
        libCz: Float = 0f,
        teaPresent: Boolean = false,
        teaCx: Float = 0f,
        teaCz: Float = 0f,
        boulders: List<BasaltOutcropBoulder> = emptyList(),
    ): Pair<Boolean, String> {
        val dx = tx - ox; val dz = tz - oz
        val dist = hypot(dx, dz)
        if (dist < 0.45f) {
            lastLosCheckClearCount += 1L
            return true to "clear_close"
        }
        val steps = (dist / 0.55f).toInt().coerceIn(2, 24)
        for (s in 1 until steps) {
            val t = s.toFloat() / steps.toFloat()
            val sx = ox + dx * t
            val sz = oz + dz * t
            val rayY = oy + (ty - oy) * t

            // 1) Terrain crest occlusion
            val gy = reg.terrainHeightAt(sx, sz)
            if (gy > rayY + 0.08f) {
                lastLosCheckBlockedCount += 1L
                return false to "terrain_crest"
            }

            // 2) Solid Stone Library masonry footprint
            if (libPresent && abs(sx - libCx) < 3.05f && abs(sz - libCz) < 2.35f && rayY < gy + 2.65f) {
                lastLosCheckBlockedCount += 1L
                return false to "stone_library_wall"
            }

            // 3) Solid Kyoto Teahouse walls
            if (teaPresent && abs(sx - teaCx) < 2.25f && abs(sz - teaCz) < 1.85f && rayY < gy + 2.25f) {
                lastLosCheckBlockedCount += 1L
                return false to "teahouse_wall"
            }

            // 4) Dense woodland bushes (partial visual screen for crouched animals)
            if (flora != null) {
                val bushes = flora.woodlandBushes
                for (bIdx in bushes.indices) {
                    val b = bushes[bIdx]
                    val br = b.crownRadiusM * 0.72f
                    if (abs(sx - b.x) < br && abs(sz - b.z) < br && hypot(sx - b.x, sz - b.z) < br && rayY < reg.terrainHeightAt(b.x, b.z) + b.heightM * 0.85f) {
                        lastLosCheckBlockedCount += 1L
                        return false to "woodland_bush"
                    }
                }
                for (rIdx in boulders.indices) {
                    val r = boulders[rIdx]
                    val rr = max(r.radiusX, r.radiusZ) * 0.82f
                    if (hypot(sx - r.x, sz - r.z) < rr && rayY < reg.terrainHeightAt(r.x, r.z) + r.radiusY * 0.90f) {
                        lastLosCheckBlockedCount += 1L
                        return false to "basalt_boulder"
                    }
                }
            }
        }
        lastLosCheckClearCount += 1L
        return true to "clear"
    }

    /** Full multimodal animal perception check: Vision (FOV + LoS) + Hearing (speed/noise) + Downwind Scent. */
    fun evaluatePerception(
        observer: AnimalStructuralGraph,
        targetX: Float,
        targetY: Float,
        targetZ: Float,
        targetSpeedMps: Float,
        reg: GroveFieldRegistry,
        flora: GroveCollisionAndEffectsEngine?,
        windDirX: Float = 0.8f,
        windDirZ: Float = 0.6f,
        libPresent: Boolean = false,
        libCx: Float = 0f,
        libCz: Float = 0f,
        teaPresent: Boolean = false,
        teaCx: Float = 0f,
        teaCz: Float = 0f,
        boulders: List<BasaltOutcropBoulder> = emptyList(),
    ): FaunaPerceptionResult {
        val dx = targetX - observer.rootX
        val dz = targetZ - observer.rootZ
        val dist = hypot(dx, dz)
        val eyeY = observer.rootY + observer.airborneAltitudeM + observer.effectiveShoulderHeightM() * 0.85f
        val losPair = if (dist < 14.0f) {
            hasClearLineOfSight(reg, flora, observer.rootX, eyeY, observer.rootZ, targetX, targetY, targetZ, libPresent, libCx, libCz, teaPresent, teaCx, teaCz, boulders)
        } else {
            false to "beyond_range"
        }
        val bearing = atan2(dz, dx)
        var angDiff = abs(bearing - (observer.headingRad + observer.headYawOffsetRad))
        while (angDiff > PI) angDiff = abs(angDiff - (2.0 * PI).toFloat())
        val fovOk = angDiff <= speciesFovHalfAngleRad(observer.species.speciesId)
        val heard = dist < (2.4f + targetSpeedMps * 3.6f)
        val wLen = hypot(windDirX, windDirZ).coerceAtLeast(1e-4f)
        val dLen = dist.coerceAtLeast(1e-4f)
        // Downwind means wind blows FROM target TOWARD observer -> dot((observer - target), wind) > 0.35
        val windAlign = ((-dx / dLen) * (windDirX / wLen) + (-dz / dLen) * (windDirZ / wLen))
        val smelled = dist < 9.5f && windAlign > 0.38f
        val visual = losPair.first && fovOk
        return FaunaPerceptionResult(
            hasVisualLos = losPair.first,
            withinFov = fovOk,
            heardFootstep = heard,
            smelledDownwind = smelled,
            aware = visual || heard || smelled,
            distM = dist,
            occlusionReason = losPair.second,
        )
    }

    /**
     * Refined Lagomorph (Rabbit/Hare) behavioral override respecting slow-Steward stealth tolerance,
     * LoS occlusion, cautious bush peek on release, freeze-camouflage -> thump -> zigzag bolt!
     */
    fun stepRefinedRabbitBehavior(
        ag: AnimalStructuralGraph,
        st: AnimalPostureState,
        steward: StewardTraversalState,
        stSpeed: Float,
        livePred: AnimalStructuralGraph?,
        burrow: FaunaShelterSite?,
        flora: GroveCollisionAndEffectsEngine,
        reg: GroveFieldRegistry,
        simTimeSec: Float,
        dt: Float,
        libPresent: Boolean,
        libCx: Float,
        libCz: Float,
        teaPresent: Boolean,
        teaCx: Float,
        teaCz: Float,
        boulders: List<BasaltOutcropBoulder> = emptyList(),
    ): Boolean {
        val percep = evaluatePerception(
            observer = ag,
            targetX = steward.x,
            targetY = steward.y + 0.9f,
            targetZ = steward.z,
            targetSpeedMps = stSpeed,
            reg = reg,
            flora = flora,
            libPresent = libPresent,
            libCx = libCx,
            libCz = libCz,
            teaPresent = teaPresent,
            teaCx = teaCx,
            teaCz = teaCz,
            boulders = boulders,
        )
        val predPercep = livePred?.let {
            evaluatePerception(ag, it.rootX, it.rootY + 0.35f, it.rootZ, hypot(it.rootVx, it.rootVz), reg, flora, libPresent = libPresent, libCx = libCx, libCz = libCz, teaPresent = teaPresent, teaCx = teaCx, teaCz = teaCz, boulders = boulders)
        }
        val thumpCd = ((rabbitThumpCooldownById[ag.animalId] ?: 0f) - dt).coerceAtLeast(0f)
        rabbitThumpCooldownById[ag.animalId] = thumpCd

        val predThreat = (predPercep != null && predPercep.aware && predPercep.distM < 6.4f)
        val briskStewardThreat = percep.aware && percep.distM < 3.6f && stSpeed >= 0.58f
        val calmStewardClose = percep.hasVisualLos && percep.distM < 4.5f && stSpeed < 0.55f

        if (predThreat || briskStewardThreat) {
            val prevPanic = (rabbitPanicTimerById[ag.animalId] ?: 0f) + dt
            rabbitPanicTimerById[ag.animalId] = prevPanic
            st.awareOfSteward = briskStewardThreat
            if (prevPanic < 0.65f) {
                st.mode = AnimalPostureMode.STAND_STILL_ALERT
                ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                ag.activeTaskStage = "RABBIT_FREEZE_CAMOUFLAGE"
                lastRabbitAlertStage = "RABBIT_FREEZE_CAMOUFLAGE"
                ag.activeTargetX = ag.rootX; ag.activeTargetZ = ag.rootZ
                return true
            } else if (prevPanic < 1.05f && thumpCd <= 0f) {
                rabbitThumpCooldownById[ag.animalId] = 10.0f
                st.mode = AnimalPostureMode.STAND_STILL_ALERT
                ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
                ag.activeTaskStage = "RABBIT_THUMP_WARNING"
                lastRabbitAlertStage = "RABBIT_THUMP_WARNING"
                lastInterspeciesCue = "${ag.displayName} thumped hind foot — warning meadow"
                ag.activeTargetX = ag.rootX; ag.activeTargetZ = ag.rootZ
                return true
            }
            // Zig-zag bolt toward burrow or nearest bush cover
            val targetX = burrow?.x ?: flora.woodlandBushes.minByOrNull { hypot(it.x - ag.rootX, it.z - ag.rootZ) }?.x ?: ag.rootX
            val targetZ = burrow?.z ?: flora.woodlandBushes.minByOrNull { hypot(it.x - ag.rootX, it.z - ag.rootZ) }?.z ?: ag.rootZ
            val zig = sin(simTimeSec * 9.0f) * 0.85f
            val dx = targetX - ag.rootX; val dz = targetZ - ag.rootZ
            val d = hypot(dx, dz).coerceAtLeast(1e-3f)
            val rx = -dz / d; val rz = dx / d
            st.mode = AnimalPostureMode.HIDE_IN_BUSH
            ag.activeBehavior = AnimalBehaviorId.RUN_EVADE
            ag.activeTaskStage = if (d < 0.65f) "RABBIT_CAUTIOUS_PEEK" else "RABBIT_ZIGZAG_BOLT"
            lastRabbitAlertStage = ag.activeTaskStage
            ag.activeTargetX = if (d < 0.65f) ag.rootX else (targetX + rx * zig * 0.35f).coerceIn(1.2f, reg.worldExtentX() - 1.2f)
            ag.activeTargetZ = if (d < 0.65f) ag.rootZ else (targetZ + rz * zig * 0.35f).coerceIn(1.2f, reg.worldExtentZ() - 1.2f)
            return true
        }

        // Decay panic and perform cautious peek before leaving bush
        val cooledPanic = ((rabbitPanicTimerById[ag.animalId] ?: 0f) - dt * 0.6f).coerceAtLeast(0f)
        rabbitPanicTimerById[ag.animalId] = cooledPanic
        if (st.mode == AnimalPostureMode.HIDE_IN_BUSH && cooledPanic > 0.15f) {
            ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
            ag.activeTaskStage = "RABBIT_CAUTIOUS_PEEK"
            lastRabbitAlertStage = "RABBIT_CAUTIOUS_PEEK"
            ag.activeTargetX = ag.rootX; ag.activeTargetZ = ag.rootZ
            return true
        }

        // Calm stealth tolerance: slow Steward (<0.55 m/s) lets rabbit watch calmly without bolting!
        if (calmStewardClose) {
            st.awareOfSteward = true
            st.hasGazeTarget = true
            st.gazeTargetX = steward.x; st.gazeTargetZ = steward.z
            st.mode = AnimalPostureMode.STAND_STILL_ALERT
            ag.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
            ag.activeTaskStage = "RABBIT_PERISCOPE_SCAN"
            lastRabbitAlertStage = "RABBIT_PERISCOPE_SCAN"
            ag.activeTargetX = ag.rootX; ag.activeTargetZ = ag.rootZ
            return true
        }

        // Individual-hashed peaceful foraging/periscope/loaf rhythm (NOT global `% 6` lockstep!)
        if (st.modeTimerSec >= st.modeDurationSec) {
            st.modeTimerSec = 0f
            val h = abs(ag.animalId.hashCode())
            val slot = ((simTimeSec * 0.11f).toInt() + h) % 6
            when (slot) {
                0, 1 -> {
                    st.mode = AnimalPostureMode.FORAGE_CLOVER
                    st.modeDurationSec = 10.5f + (h % 4)
                    ag.activeTaskStage = "FORAGE_CLOVER"
                    lastRabbitAlertStage = "FORAGE_CLOVER"
                }
                2 -> {
                    st.mode = AnimalPostureMode.STAND_STILL_ALERT
                    st.modeDurationSec = 4.2f
                    ag.activeTaskStage = "NOSE_TWITCH_PAUSE"
                    lastRabbitAlertStage = "NOSE_TWITCH_PAUSE"
                }
                3 -> {
                    st.mode = AnimalPostureMode.STAND_STILL_ALERT
                    st.modeDurationSec = 4.8f
                    ag.activeTaskStage = "RABBIT_PERISCOPE_SCAN"
                    lastRabbitAlertStage = "RABBIT_PERISCOPE_SCAN"
                }
                4 -> {
                    st.mode = AnimalPostureMode.BED_DOWN_REST
                    st.modeDurationSec = 12.0f
                    ag.activeTaskStage = "RABBIT_LOAF_REST"
                    lastRabbitAlertStage = "RABBIT_LOAF_REST"
                }
                else -> {
                    st.mode = AnimalPostureMode.ACTIVE_GAIT
                    st.modeDurationSec = 5.5f
                    ag.activeTaskStage = "SHORT_HOP_TO_CLOVER"
                }
            }
        }
        return false
    }

    /**
     * Interspecies awareness coordinator for Fox LoS ear-triangulation, Doe shielding Fawn,
     * Deer alert stamp, and calm Curious Trust Gaze.
     */
    fun stepInterspeciesLosCue(
        ag: AnimalStructuralGraph,
        st: AnimalPostureState,
        steward: StewardTraversalState,
        stSpeed: Float,
        prey: AnimalStructuralGraph?,
        predator: AnimalStructuralGraph?,
        fawn: AnimalStructuralGraph?,
        reg: GroveFieldRegistry,
        flora: GroveCollisionAndEffectsEngine,
        dt: Float,
    ) {
        val sp = ag.species.speciesId.lowercase(java.util.Locale.US)
        val isFox = sp.contains("vulpes") || sp.contains("lycalopex")
        val isDeer = sp.contains("odocoileus") || sp.contains("cervus") || sp.contains("lama")
        if (isFox && prey != null) {
            val res = evaluatePerception(ag, prey.rootX, prey.rootY + 0.25f, prey.rootZ, hypot(prey.rootVx, prey.rootVz), reg, flora)
            if (res.hasVisualLos && res.distM < 11.0f) {
                lastSeenTargetByPredId[ag.animalId] = floatArrayOf(prey.rootX, prey.rootZ, 0f)
            } else {
                val mem = lastSeenTargetByPredId[ag.animalId]
                if (mem != null && mem[2] < 4.5f) {
                    mem[2] += dt
                    ag.activeTaskStage = "FOX_EAR_TRIANGULATE"
                    st.hasGazeTarget = true
                    st.gazeTargetX = mem[0]; st.gazeTargetZ = mem[1]
                    lastInterspeciesCue = "${ag.displayName} ears locked toward last known ${prey.displayName} cover"
                }
            }
        }
        if (isDeer && predator != null && ag.maturityAge >= 0.85f) {
            val pRes = evaluatePerception(ag, predator.rootX, predator.rootY + 0.35f, predator.rootZ, hypot(predator.rootVx, predator.rootVz), reg, flora)
            if (pRes.aware && pRes.distM < 8.5f) {
                if (fawn != null && hypot(fawn.rootX - ag.rootX, fawn.rootZ - ag.rootZ) < 6.0f) {
                    // Place doe between predator and fawn
                    ag.activeTaskStage = "DOE_SHIELD_FAWN"
                    ag.activeTargetX = (fawn.rootX + predator.rootX) * 0.5f
                    ag.activeTargetZ = (fawn.rootZ + predator.rootZ) * 0.5f
                    lastInterspeciesCue = "${ag.displayName} stepped between ${fawn.displayName} and ${predator.displayName}"
                } else {
                    ag.activeTaskStage = "DEER_ALERT_STAMP"
                    lastInterspeciesCue = "${ag.displayName} stamped hoof at ${predator.displayName}"
                }
            }
        }
        // Curious trust gaze when Steward holds very still at respectful distance (3.0..7.0 m)
        val stDist = hypot(steward.x - ag.rootX, steward.z - ag.rootZ)
        if ((isDeer || isFox) && stSpeed < 0.25f && stDist in 3.0f..7.0f) {
            val stLos = hasClearLineOfSight(reg, flora, ag.rootX, ag.rootY + 0.85f, ag.rootZ, steward.x, steward.y + 1.0f, steward.z)
            if (stLos.first && ag.activeTaskStage != "DOE_SHIELD_FAWN" && ag.activeTaskStage != "FOX_EAR_TRIANGULATE") {
                st.hasGazeTarget = true
                st.gazeTargetX = steward.x; st.gazeTargetZ = steward.z
                st.interactionVerb = "curiously watching Steward"
            }
        }
    }
}
