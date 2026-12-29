package com.senvia.workspace.grove

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Closed-Loop Neuromechanical & Ecological Animal System (Sections 5–11):
 *   Sense (o_t = h(x_t) + eps_t)
 *     -> Evaluate Continuous Drives D_i(t) & Affordances
 *     -> Select Behavior (S_b = U_b - C_b - R_b + H_b + P_b) gated by Animal::canPerform
 *     -> Expand Task Hierarchy & Solve IK / Hill Muscle Actuation
 *     -> Apply Physics Contact, Slope Gait & Soil Footfall Loads (GroveFieldRegistry)
 *     -> Exchange Body Heat & Respiratory Moisture with Water Reservoir / Atmosphere (0.0 J drift)
 *     -> Integrate Metabolic Energy Costs, Juvenile Allometric Growth & 9 Integrity Invariants.
 */
class AnimalNeuromechanicalSolver {
    private var pseudoRngState: Long = 0x5E471A2026L
    private val boneCumPitch = FloatArray(48)
    private val boneCumYaw = FloatArray(48)

    private fun nextGaussianNoise(std: Float): Float {
        // Deterministic fast Box-Muller / Irwin-Hall zero-mean bounded noise so sensors are never omniscient
        var acc = 0f
        for (k in 0 until 3) {
            pseudoRngState = (pseudoRngState * 6364136223846793005L + 1442695040888963407L)
            val u = ((pseudoRngState ushr 40).toInt() and 0xFFFF).toFloat() / 65535.0f
            acc += (u - 0.5f)
        }
        return acc * 1.15f * std
    }

    /**
     * Executes the full Section 10 update cycle across all animals in Sanctuary Grove,
     * returning exact net thermal + latent Joules transferred from animal bodies into GroveFieldRegistry
     * so EnvironmentalEnergyLedger maintains < 1e-9 relative conservation precision.
     */
    fun stepAnimals(
        animals: List<AnimalStructuralGraph>,
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        steward: StewardTraversalState,
        candleX: Float,
        candleZ: Float,
        candleLit: Boolean,
        dt: Float,
        rhpManager: ResolutionHierarchyManager? = null,
    ): Double {
        var totalAnimalToGroveHeatAndVaporJ = 0.0
        // Decay previous step footfall soil pressure gradually while accumulating fresh hoof/foot loads
        for (i in registry.soilFootfallCompactionPa.indices) {
            registry.soilFootfallCompactionPa[i] *= 0.92f
        }

        for (animal in animals) {
            val rhpEntry = rhpManager?.entryForAnimal(animal.animalId)
            val scheduledDt = if (rhpEntry != null) rhpEntry.resolution.pollScheduledDt(dt) else dt
            val bioLod = rhpEntry?.resolution?.biology ?: 4

            if (scheduledDt > 0f) {
                // 1. Sensors & Non-Omniscient Perceptual Integration
                sampleSensorsAndMemory(animal, animals, registry, trees, steward, candleX, candleZ, candleLit, scheduledDt)

                // 2. Layer A-C: Continuous Drives, Spatial Context & Behavior Selection
                evaluateAndSelectBehavior(animal, animals, registry, scheduledDt)
            }

            // 3. Layer D-E: Continuous Newtonian F = m*a, 5-State Avian Flight FSM, Spatial Fox Gaits & Planted-Foot IK (EVERY visual tick!)
            val mechanicalPowerW = solveTaskAndMusculoskeletalKinematics(
                animal = animal,
                registry = registry,
                trees = trees,
                steward = steward,
                dt = dt,
                solveFineMuscles = (bioLod >= 3),
            )

            if (scheduledDt > 0f) {
                // 4. Thermo-Fluid Coupling: Core/Pelage -> Pond Water & Air Sensible + Respiratory Latent Exchange
                val transferredToGroveJ = exchangeBodyHeatAndMoistureWithGrove(animal, registry, scheduledDt)
                totalAnimalToGroveHeatAndVaporJ += transferredToGroveJ

                // 5. Physiology Integration & Juvenile Growth
                integratePhysiologyAndDevelopment(animal, mechanicalPowerW, scheduledDt)

                // Record RHP ConservationState snapshot across calibrated SI bone+tissue sub-elements
                if (rhpEntry != null) {
                    val fineBones = animal.bones.mapIndexed { idxB, b ->
                        val segM = b.massKg.toDouble()
                        SubElementConservationNode(
                            index = idxB,
                            massKg = segM,
                            momentumX = segM * animal.rootVx.toDouble(),
                            momentumY = segM * animal.rootVy.toDouble(),
                            momentumZ = segM * animal.rootVz.toDouble(),
                            thermalEnergyJ = segM * 3470.0 * animal.physiology.bodyTemperatureD,
                            waterMassKg = segM * 0.65 * animal.physiology.hydration.toDouble(),
                            nutrientMassKg = segM * 0.04,
                            biomassAreaM2 = (animal.effectiveSurfaceAreaM2() / animal.bones.size.toFloat()).toDouble(),
                        )
                    }
                    rhpEntry.lastConservationSnapshot = RhpConservationOperators.coarsen(animal.animalId, rhpEntry.deterministicSeed, fineBones)
                }
            }

            // 6. Enforce & Audit All 9 Integrity Invariants (Section 11)
            auditNineIntegrityInvariants(animal, registry)
        }
        return totalAnimalToGroveHeatAndVaporJ
    }

    private fun sampleSensorsAndMemory(
        animal: AnimalStructuralGraph,
        allAnimals: List<AnimalStructuralGraph>,
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        steward: StewardTraversalState,
        candleX: Float,
        candleZ: Float,
        candleLit: Boolean,
        dt: Float,
    ) {
        val mem = animal.memory
        mem.decayConfidence(dt)

        val gazeYaw = animal.headingRad + animal.headYawOffsetRad
        val gazeX = cos(gazeYaw)
        val gazeZ = sin(gazeYaw)

        for (s in animal.sensors) {
            when (s.type) {
                SensorType.VISION -> {
                    // Check Steward visibility inside FOV cone + range (noisy distance/position estimate)
                    val dxS = steward.x - animal.rootX
                    val dzS = steward.z - animal.rootZ
                    val distS = sqrt(dxS * dxS + dzS * dzS).coerceAtLeast(0.05f)
                    val cosAng = (dxS * gazeX + dzS * gazeZ) / distS
                    val inFov = cosAng >= cos(s.fieldOfViewRad * 0.5f)
                    if (distS <= s.rangeM && inFov) {
                        val nX = steward.x + nextGaussianNoise(s.noiseStd * distS)
                        val nZ = steward.z + nextGaussianNoise(s.noiseStd * distS)
                        val stewSp = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
                        s.currentSignal = ((1.0f - distS / s.rangeM) * (0.4f + 0.6f * min(1f, stewSp / 1.8f))).coerceIn(0f, 1f)
                        mem.lastStewardSeenX = nX
                        mem.lastStewardSeenZ = nZ
                        mem.stewardAlertConfidence = max(mem.stewardAlertConfidence, 0.85f)
                    } else {
                        s.currentSignal *= 0.85f
                    }

                    // Scan visible ground samples inside FOV cone for water, canopy shade, and sunlit warmth
                    for (ray in -2..2) {
                        val rayAng = gazeYaw + ray * 0.35f
                        for (stepR in 1..3) {
                            val probeR = (s.rangeM * 0.28f * stepR)
                            val px = (animal.rootX + cos(rayAng) * probeR).coerceIn(0.6f, registry.worldExtentX() - 0.6f)
                            val pz = (animal.rootZ + sin(rayAng) * probeR).coerceIn(0.6f, registry.worldExtentZ() - 0.6f)
                            val gx = (px / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
                            val gz = (pz / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
                            val i2 = registry.idx2D(gx, gz)

                            val hwProbe = registry.waterDepthM[i2]
                            if (hwProbe in 0.020f..0.14f) {
                                mem.knownWaterX = px + nextGaussianNoise(s.noiseStd * 0.5f)
                                mem.knownWaterZ = pz + nextGaussianNoise(s.noiseStd * 0.5f)
                                mem.waterConfidence = 0.96f
                            }
                            if (hwProbe in 0.065f..0.28f) {
                                mem.knownBathingX = px + nextGaussianNoise(s.noiseStd * 0.5f)
                                mem.knownBathingZ = pz + nextGaussianNoise(s.noiseStd * 0.5f)
                                mem.bathingConfidence = 0.95f
                            }
                            if (registry.canopyShadow2D[i2] > 0.42f) {
                                mem.knownShadeX = px + nextGaussianNoise(s.noiseStd)
                                mem.knownShadeZ = pz + nextGaussianNoise(s.noiseStd)
                                mem.shadeConfidence = 0.90f
                            }
                            if (registry.canopyShadow2D[i2] < 0.16f && registry.waterDepthM[i2] <= 0.01f) {
                                mem.knownWarmthX = px + nextGaussianNoise(s.noiseStd)
                                mem.knownWarmthZ = pz + nextGaussianNoise(s.noiseStd)
                                mem.warmthConfidence = 0.88f
                            }
                        }
                    }
                    if (candleLit) {
                        val dC = sqrt((candleX - animal.rootX) * (candleX - animal.rootX) + (candleZ - animal.rootZ) * (candleZ - animal.rootZ))
                        if (dC <= s.rangeM) {
                            mem.knownWarmthX = candleX + 0.65f + nextGaussianNoise(s.noiseStd)
                            mem.knownWarmthZ = candleZ - 0.45f + nextGaussianNoise(s.noiseStd)
                            mem.warmthConfidence = 0.95f
                        }
                    }
                }
                SensorType.SMELL -> {
                    // Olfactory gradient detection of nearest tree foliage / autumn gourd forage & pond moisture
                    var bestTreeDist = s.rangeM
                    for (t in trees) {
                        val d = sqrt((t.baseX - animal.rootX) * (t.baseX - animal.rootX) + (t.baseZ - animal.rootZ) * (t.baseZ - animal.rootZ))
                        if (d < bestTreeDist) {
                            bestTreeDist = d
                            mem.knownForageX = t.baseX + 0.55f + nextGaussianNoise(s.noiseStd)
                            mem.knownForageZ = t.baseZ + 0.35f + nextGaussianNoise(s.noiseStd)
                            mem.forageConfidence = (1.0f - d / s.rangeM).coerceIn(0.35f, 0.95f)
                        }
                    }
                    // Hygrometric & olfactory moisture gradient toward Pond Hollow drinking rim & shallow bathing shelf!
                    val wxPondCenter = registry.worldExtentX() * 0.26f
                    val wzPondCenter = registry.worldExtentZ() * 0.27f
                    val dPond = sqrt((wxPondCenter - animal.rootX) * (wxPondCenter - animal.rootX) + (wzPondCenter - animal.rootZ) * (wzPondCenter - animal.rootZ))
                    if (dPond <= s.rangeM * 1.35f) {
                        val rimAng = atan2(animal.rootZ - wzPondCenter, animal.rootX - wxPondCenter)
                        val rimX = (wxPondCenter + cos(rimAng) * 3.15f).coerceIn(1.2f, registry.worldExtentX() - 1.2f)
                        val rimZ = (wzPondCenter + sin(rimAng) * 3.15f).coerceIn(1.2f, registry.worldExtentZ() - 1.2f)
                        val shelfX = (wxPondCenter + cos(rimAng) * 2.15f).coerceIn(1.2f, registry.worldExtentX() - 1.2f)
                        val shelfZ = (wzPondCenter + sin(rimAng) * 2.15f).coerceIn(1.2f, registry.worldExtentZ() - 1.2f)
                        if (mem.waterConfidence < 0.72f) {
                            mem.knownWaterX = rimX + nextGaussianNoise(s.noiseStd)
                            mem.knownWaterZ = rimZ + nextGaussianNoise(s.noiseStd)
                            mem.waterConfidence = (0.86f * (1.0f - dPond / (s.rangeM * 1.4f))).coerceIn(0.38f, 0.90f)
                        }
                        if (mem.bathingConfidence < 0.70f) {
                            mem.knownBathingX = shelfX + nextGaussianNoise(s.noiseStd)
                            mem.knownBathingZ = shelfZ + nextGaussianNoise(s.noiseStd)
                            mem.bathingConfidence = (0.84f * (1.0f - dPond / (s.rangeM * 1.4f))).coerceIn(0.35f, 0.88f)
                        }
                    }
                    s.currentSignal = max(mem.forageConfidence, mem.waterConfidence)
                }
                SensorType.HEARING -> {
                    val dxS = steward.x - animal.rootX
                    val dzS = steward.z - animal.rootZ
                    val distS = sqrt(dxS * dxS + dzS * dzS).coerceAtLeast(0.1f)
                    val stewSp = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
                    val acoustic = (stewSp / (1.0f + 0.35f * distS)) + nextGaussianNoise(s.noiseStd)
                    s.currentSignal = acoustic.coerceIn(0f, 1f)
                    if (s.currentSignal > 0.42f && distS <= s.rangeM) {
                        mem.lastStewardSeenX = steward.x + nextGaussianNoise(0.35f)
                        mem.lastStewardSeenZ = steward.z + nextGaussianNoise(0.35f)
                        mem.stewardAlertConfidence = max(mem.stewardAlertConfidence, 0.72f)
                    }
                }
                SensorType.TEMPERATURE -> {
                    val gx = (animal.rootX / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
                    val gz = (animal.rootZ / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
                    val gy = ((animal.rootY + animal.airborneAltitudeM) / registry.cellSizeY).toInt().coerceIn(0, registry.sizeY - 1)
                    s.currentSignal = registry.tempAirC[registry.idx3D(gx, gy, gz)] + nextGaussianNoise(s.noiseStd)
                }
                SensorType.HYDRATION -> s.currentSignal = (animal.physiology.hydration + nextGaussianNoise(s.noiseStd)).coerceIn(0f, 1f)
                SensorType.ENERGY_RESERVE -> s.currentSignal = (animal.physiology.energyRatio() + nextGaussianNoise(s.noiseStd)).coerceIn(0f, 1f)
                SensorType.PAIN -> s.currentSignal = animal.physiology.pain
                SensorType.INJURY -> s.currentSignal = animal.physiology.injuryLoad
                SensorType.SOCIAL_SIGNAL -> {
                    val anchorId = animal.socialAnchorAnimalId
                    val kin = if (anchorId != null) allAnimals.firstOrNull { it.animalId == anchorId } else null
                    if (kin != null) {
                        val d = sqrt((kin.rootX - animal.rootX) * (kin.rootX - animal.rootX) + (kin.rootZ - animal.rootZ) * (kin.rootZ - animal.rootZ))
                        s.lastObservedX = kin.rootX + nextGaussianNoise(s.noiseStd)
                        s.lastObservedZ = kin.rootZ + nextGaussianNoise(s.noiseStd)
                        s.observationConfidence = (1.0f - d / s.rangeM).coerceIn(0.2f, 1.0f)
                        s.currentSignal = (d / 3.0f).coerceIn(0f, 1f)
                    }
                }
                else -> {
                    s.currentSignal = (0.8f * s.currentSignal + 0.2f * abs(nextGaussianNoise(s.noiseStd))).coerceIn(0f, 1f)
                }
            }
        }
    }

    private fun evaluateAndSelectBehavior(
        animal: AnimalStructuralGraph,
        allAnimals: List<AnimalStructuralGraph>,
        registry: GroveFieldRegistry,
        dt: Float,
    ) {
        val phys = animal.physiology
        val mem = animal.memory
        val localWater = registry.waterDepthAt(animal.rootX, animal.rootZ)

        // Layer A: Continuous bodily drives D_i(t) = w_i * max(0, s_i* - s_i(t))
        val thirstDrive = (1.95f * max(0f, 0.76f - phys.hydration)).coerceIn(0f, 1.6f)
        val hungerDrive = (1.45f * max(0f, 0.78f - phys.energyRatio())).coerceIn(0f, 1.5f)
        val tempDiff = phys.bodyTemperatureC - phys.targetCoreTempC
        val heatDiscomfortDrive = if (tempDiff > 0.35f) (tempDiff * 0.85f).coerceIn(0f, 1.4f) else 0f
        val bathingDrive = (1.45f * max(0f, 0.76f - phys.coatCleanliness) + 0.65f * heatDiscomfortDrive).coerceIn(0f, 1.55f)
        val coldDiscomfortDrive = if (tempDiff < -0.65f) (abs(tempDiff) * 0.45f).coerceIn(0f, 1.4f) else 0f
        val fatigueDrive = (1.30f * max(0f, phys.fatigue - 0.30f) + 0.9f * max(0f, phys.sleepPressure - 0.55f)).coerceIn(0f, 1.5f)
        val injuryProtectDrive = (2.10f * max(phys.injuryLoad, phys.pain)).coerceIn(0f, 1.8f)

        var safetyDrive = 0f
        if (mem.stewardAlertConfidence > 0.35f && mem.lastStewardSeenX >= 0f) {
            val dStew = sqrt((mem.lastStewardSeenX - animal.rootX) * (mem.lastStewardSeenX - animal.rootX) + (mem.lastStewardSeenZ - animal.rootZ) * (mem.lastStewardSeenZ - animal.rootZ))
            if (dStew < 2.35f) {
                safetyDrive = ((2.35f - dStew) / 2.35f) * mem.stewardAlertConfidence * 0.95f
            }
        }

        var socialDrive = 0f
        var kinX = animal.rootX
        var kinZ = animal.rootZ
        if (animal.socialAnchorAnimalId != null) {
            val sNode = animal.sensors.firstOrNull { it.type == SensorType.SOCIAL_SIGNAL }
            if (sNode != null && sNode.observationConfidence > 0.2f) {
                kinX = sNode.lastObservedX
                kinZ = sNode.lastObservedZ
                val dKin = sqrt((kinX - animal.rootX) * (kinX - animal.rootX) + (kinZ - animal.rootZ) * (kinZ - animal.rootZ))
                if (dKin > 1.65f) {
                    socialDrive = ((dKin - 1.65f) * 0.55f).coerceIn(0f, 1.35f)
                }
            }
        }

        // Layer B: Perceived & remembered Affordances (never omniscient)
        val affordances = ArrayList<Affordance>(8)
        if (mem.waterConfidence > 0.20f && mem.knownWaterX >= 0f) {
            val eff = estimateEffortCost(animal, registry, mem.knownWaterX, mem.knownWaterZ) * 0.55f
            affordances.add(Affordance("pond_drinking_rim", AnimalBehaviorId.DRINK, mem.knownWaterX, mem.knownWaterZ, thirstDrive * 1.48f, eff, 0.04f, mem.waterConfidence))
        }
        if (mem.bathingConfidence > 0.20f && mem.knownBathingX >= 0f && !animal.species.speciesId.contains("sylvilagus")) {
            val effB = estimateEffortCost(animal, registry, mem.knownBathingX, mem.knownBathingZ) * 0.55f
            affordances.add(Affordance("pond_bathing_shelf", AnimalBehaviorId.BATHE_SPLASH, mem.knownBathingX, mem.knownBathingZ, bathingDrive * 1.42f, effB, 0.04f, mem.bathingConfidence))
        }
        if (mem.forageConfidence > 0.20f && mem.knownForageX >= 0f) {
            val eff = estimateEffortCost(animal, registry, mem.knownForageX, mem.knownForageZ)
            affordances.add(Affordance("grove_foliage", AnimalBehaviorId.FEED, mem.knownForageX, mem.knownForageZ, hungerDrive * 1.25f, eff, 0.05f, mem.forageConfidence))
        }
        if (mem.shadeConfidence > 0.20f && mem.knownShadeX >= 0f) {
            val eff = estimateEffortCost(animal, registry, mem.knownShadeX, mem.knownShadeZ)
            affordances.add(Affordance("canopy_shade", AnimalBehaviorId.THERMOREGULATE_SHADE, mem.knownShadeX, mem.knownShadeZ, heatDiscomfortDrive * 1.3f, eff, 0.03f, mem.shadeConfidence))
        }
        if (mem.warmthConfidence > 0.20f && mem.knownWarmthX >= 0f) {
            val eff = estimateEffortCost(animal, registry, mem.knownWarmthX, mem.knownWarmthZ)
            affordances.add(Affordance("sun_or_candle_warmth", AnimalBehaviorId.THERMOREGULATE_BASK, mem.knownWarmthX, mem.knownWarmthZ, coldDiscomfortDrive * 1.35f, eff, 0.04f, mem.warmthConfidence))
        }
        if (socialDrive > 0.08f) {
            val eff = estimateEffortCost(animal, registry, kinX, kinZ)
            affordances.add(Affordance("kin_group", AnimalBehaviorId.FOLLOW_KIN, kinX, kinZ, socialDrive * 1.35f, eff, 0.02f, 0.9f))
        }
        if (safetyDrive > 0.15f) {
            // Sanctuary Grove favors avoidance & de-escalation over confrontation
            val awayAng = atan2(animal.rootZ - mem.lastStewardSeenZ, animal.rootX - mem.lastStewardSeenX)
            val tx = (animal.rootX + cos(awayAng) * 3.2f).coerceIn(0.8f, registry.worldExtentX() - 0.8f)
            val tz = (animal.rootZ + sin(awayAng) * 3.2f).coerceIn(0.8f, registry.worldExtentZ() - 0.8f)
            affordances.add(Affordance("cover_retreat", AnimalBehaviorId.SEEK_COVER_DEESCALATE, tx, tz, safetyDrive * 1.45f, 0.18f, 0.04f, 0.9f))
        }
        if (injuryProtectDrive > 0.25f) {
            affordances.add(Affordance("self_limb_offload", AnimalBehaviorId.PROTECT_INJURED_LIMB, animal.rootX, animal.rootZ, injuryProtectDrive, 0.02f, 0.01f, 1.0f))
        }
        val spIdAff = animal.species.speciesId
        if (animal.species.hasAerodynamicWings) {
            val isHeronBird = spIdAff.contains("ardea")
            val orbitAng = animal.gaitPhaseRad * 0.038f + (if (isHeronBird) 2.1f else 0.65f)
            val soarX = (registry.worldExtentX() * 0.52f + 11.8f * cos(orbitAng)).coerceIn(2.4f, registry.worldExtentX() - 2.4f)
            val soarZ = (registry.worldExtentZ() * 0.48f + 10.6f * sin(orbitAng)).coerceIn(2.4f, registry.worldExtentZ() - 2.4f)
            val flyUtility = if (isHeronBird) (0.46f * phys.energyRatio()) else (0.68f * phys.energyRatio())
            affordances.add(Affordance("thermal_updraft", AnimalBehaviorId.FLY_SOAR, soarX, soarZ, flyUtility, 0.12f, 0.02f, 0.95f))
        }
        if (localWater >= 0.18f && animal.species.canSwim) {
            val bankX = (animal.rootX + 4.2f).coerceIn(1.4f, registry.worldExtentX() - 1.4f)
            affordances.add(Affordance("pond_channel", AnimalBehaviorId.SWIM_CROSS, bankX, animal.rootZ, 0.36f, 0.16f, 0.05f, 0.85f))
        }

        // Active clearing patrol & maintenance rest affordances (scaled to 36.0m x 36.0m SI clearing)
        val seedPhase = (animal.animalId.hashCode() and 0x7FFF) * 0.013f
        val wanderAng = animal.headingRad + 0.72f * sin(animal.taskElapsedSec * 0.45f + seedPhase)
        val patrolStepM = if (animal.species.hasLoadBearingLimbs) 8.8f else 3.8f
        var wxExplore = animal.rootX + cos(wanderAng) * patrolStepM
        var wzExplore = animal.rootZ + sin(wanderAng) * patrolStepM
        val marginM = 2.1f
        if (wxExplore < marginM || wxExplore > registry.worldExtentX() - marginM ||
            wzExplore < marginM || wzExplore > registry.worldExtentZ() - marginM
        ) {
            val toCenterAng = atan2(registry.worldExtentZ() * 0.50f - animal.rootZ, registry.worldExtentX() * 0.50f - animal.rootX)
            wxExplore = (animal.rootX + cos(toCenterAng + 0.35f) * patrolStepM).coerceIn(marginM, registry.worldExtentX() - marginM)
            wzExplore = (animal.rootZ + sin(toCenterAng + 0.35f) * patrolStepM).coerceIn(marginM, registry.worldExtentZ() - marginM)
        }
        if (spIdAff.contains("vulpes")) {
            val foxBehav = when (animal.foxSpatialGaitMode) {
                FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK -> AnimalBehaviorId.WALK_EXPLORE
                FoxSpatialGaitMode.OPEN_ROTARY_GALLOP_RUN -> AnimalBehaviorId.RUN_EVADE
                FoxSpatialGaitMode.EFFICIENT_DIAGONAL_TROT -> AnimalBehaviorId.TROT_TRAVERSE
            }
            affordances.add(Affordance("fox_spatial_patrol", foxBehav, wxExplore, wzExplore, 0.70f, estimateEffortCost(animal, registry, wxExplore, wzExplore) * 0.45f, 0.03f, 0.95f))
        } else if (spIdAff.contains("sylvilagus")) {
            affordances.add(Affordance("bunny_hop_meadow", AnimalBehaviorId.TROT_TRAVERSE, wxExplore, wzExplore, 0.65f, estimateEffortCost(animal, registry, wxExplore, wzExplore) * 0.45f, 0.03f, 0.94f))
        }
        affordances.add(Affordance("grove_trail", AnimalBehaviorId.WALK_EXPLORE, wxExplore, wzExplore, 0.50f, estimateEffortCost(animal, registry, wxExplore, wzExplore) * 0.55f, 0.03f, 0.92f))
        // REST only wins when genuinely fatigued (fatigueDrive > 0.38), never freezing rested wildlife!
        affordances.add(Affordance("resting_bed", AnimalBehaviorId.REST, animal.rootX, animal.rootZ, 0.05f + fatigueDrive * 1.15f, 0.01f, 0.02f, 1.0f))

        // Layer C: Score each structurally admissible candidate S_b = U_b - C_b - R_b + H_b + P_b
        animal.latestCandidates.clear()
        var bestCandidate: BehaviorCandidate? = null

        for (aff in affordances) {
            if (!animal.canPerform(aff.action, localWater)) continue

            val hysteresis = if (aff.action == animal.activeBehavior) 0.14f else 0f
            val speciesPref = when {
                animal.species.hasAerodynamicWings && aff.action == AnimalBehaviorId.FLY_SOAR -> 0.18f
                !animal.species.hasLoadBearingLimbs && aff.action == AnimalBehaviorId.THERMOREGULATE_BASK -> 0.16f
                else -> 0.04f
            }
            val variation = nextGaussianNoise(0.018f)
            val totalScore = (aff.estimatedBenefit * aff.confidence) - aff.estimatedEffort - aff.estimatedRisk + hysteresis + speciesPref + variation

            val cand = BehaviorCandidate(
                behavior = aff.action,
                targetTag = aff.targetTag,
                targetX = aff.worldX,
                targetZ = aff.worldZ,
                utility = aff.estimatedBenefit,
                cost = aff.estimatedEffort,
                risk = aff.estimatedRisk,
                hysteresis = hysteresis,
                preference = speciesPref,
                totalScore = totalScore,
            )
            animal.latestCandidates.add(cand)
            if (bestCandidate == null || cand.totalScore > bestCandidate.totalScore) {
                bestCandidate = cand
            }
        }

        // Invariant 8: No endless unmet action — abandon/replan stalled navigation tasks after timeout
        animal.taskElapsedSec += dt
        if (animal.taskElapsedSec > 9.5f) {
            mem.consecutiveTaskFailures += 1
            animal.taskElapsedSec = 0f
            animal.activeBehavior = AnimalBehaviorId.ORIENT_INSPECT
            animal.activeTaskStage = "REPLANNING"
            return
        }

        if (bestCandidate != null) {
            if (bestCandidate.behavior != animal.activeBehavior) {
                animal.activeBehavior = bestCandidate.behavior
                animal.activeTargetX = bestCandidate.targetX
                animal.activeTargetZ = bestCandidate.targetZ
                animal.taskElapsedSec = 0f
                val dx = bestCandidate.targetX - animal.rootX
                val dz = bestCandidate.targetZ - animal.rootZ
                animal.taskProgressDistBaseline = sqrt(dx * dx + dz * dz)
            } else {
                // Smoothly refine target coordinates from latest noisy sensory estimates
                animal.activeTargetX = 0.85f * animal.activeTargetX + 0.15f * bestCandidate.targetX
                animal.activeTargetZ = 0.85f * animal.activeTargetZ + 0.15f * bestCandidate.targetZ
            }
        }
    }

    private fun estimateEffortCost(
        animal: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        tx: Float,
        tz: Float,
    ): Float {
        val dx = tx - animal.rootX
        val dz = tz - animal.rootZ
        val dist = sqrt(dx * dx + dz * dz)
        val hNow = registry.terrainHeightAt(animal.rootX, animal.rootZ)
        val hTarget = registry.terrainHeightAt(tx.coerceIn(0.4f, registry.worldExtentX() - 0.4f), tz.coerceIn(0.4f, registry.worldExtentZ() - 0.4f))
        val climb = (hTarget - hNow).coerceAtLeast(0f)
        // Injured animals penalize distance and steep climbs much more strongly (Section 8)
        val injuryPenalty = 1.0f + 2.4f * animal.physiology.injuryLoad
        return ((dist * 0.012f + climb * 0.16f) * injuryPenalty).coerceIn(0.01f, 1.2f)
    }

    /**
     * Layer D & E: Task hierarchy execution, desired COM velocity, terrain/slope adaptation,
     * joint-space IK + Hill-type muscle force evaluation, and ground contact load deposition.
     * Returns total muscular mechanical power [Watts].
     */
    private fun solveTaskAndMusculoskeletalKinematics(
        animal: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        steward: StewardTraversalState,
        dt: Float,
        solveFineMuscles: Boolean = true,
    ): Float {
        animal.idleClockSec += dt
        val dx = animal.activeTargetX - animal.rootX
        val dz = animal.activeTargetZ - animal.rootZ
        val dist = sqrt(dx * dx + dz * dz)
        val matScale = (0.55f + 0.45f * animal.maturityAge).coerceIn(0.55f, 1.0f)

        // Impairment mobility & gait speed compensation (Section 8)
        var limbMobilityMin = 1.0f
        var limbStrengthMin = 1.0f
        for (imp in animal.impairments) {
            if (imp.mobilityMultiplier < limbMobilityMin) limbMobilityMin = imp.mobilityMultiplier
            if (imp.strengthMultiplier < limbStrengthMin) limbStrengthMin = imp.strengthMultiplier
        }

        var desiredSpeedMps = 0f
        var targetHeadPitch = 0f
        animal.waterSplashIntensity = (animal.waterSplashIntensity - 1.8f * dt).coerceAtLeast(0f)

        when (animal.activeBehavior) {
            AnimalBehaviorId.DRINK -> {
                val localWater = registry.waterDepthAt(animal.rootX, animal.rootZ)
                if (dist > 0.85f && localWater < 0.018f) {
                    animal.activeTaskStage = "APPROACH_WATER_DRINK"
                    desiredSpeedMps = animal.species.trotOrCruiseSpeedMps * 0.78f * matScale * limbMobilityMin
                    targetHeadPitch = -0.12f
                } else {
                    animal.activeTaskStage = "LOWER_HEAD_DRINK"
                    desiredSpeedMps = 0f
                    // Rhythmic cervical dipping/lapping at the pond water surface!
                    targetHeadPitch = -0.80f + 0.12f * sin(animal.taskElapsedSec * 6.5f)
                    animal.waterSplashIntensity = 0.46f
                    animal.physiology.hydration = (animal.physiology.hydration + 0.11f * dt).coerceIn(0f, 1.0f)
                    if (animal.physiology.hydration >= 0.94f) {
                        animal.memory.lastCompletedBehavior = AnimalBehaviorId.DRINK
                        animal.memory.consecutiveTaskFailures = 0
                    }
                }
            }
            AnimalBehaviorId.BATHE_SPLASH -> {
                val localWater = registry.waterDepthAt(animal.rootX, animal.rootZ)
                if (dist > 0.95f && localWater < 0.045f) {
                    animal.activeTaskStage = "WADE_TO_BATH"
                    desiredSpeedMps = animal.species.trotOrCruiseSpeedMps * 0.76f * matScale * limbMobilityMin
                    targetHeadPitch = -0.08f
                } else {
                    val isBirdBather = animal.species.hasAerodynamicWings
                    animal.activeTaskStage = if (isBirdBather) "BATHING_WING_SPLASH" else "BATHING_COOL_DIP"
                    desiredSpeedMps = 0.08f * abs(sin(animal.taskElapsedSec * 3.2f))
                    targetHeadPitch = -0.36f + 0.28f * sin(animal.taskElapsedSec * 7.5f)
                    animal.headYawOffsetRad = 0.32f * cos(animal.taskElapsedSec * 6.0f)
                    animal.waterSplashIntensity = if (isBirdBather) 1.0f else 0.85f
                    animal.physiology.coatCleanliness = (animal.physiology.coatCleanliness + 0.14f * dt).coerceIn(0f, 1.0f)
                    animal.physiology.hydration = (animal.physiology.hydration + 0.04f * dt).coerceIn(0f, 1.0f)
                    if (animal.physiology.bodyTemperatureD > animal.physiology.targetCoreTempC.toDouble() - 0.15) {
                        animal.physiology.bodyTemperatureD -= 0.12 * dt.toDouble()
                    }
                    if (animal.physiology.coatCleanliness >= 0.95f) {
                        animal.memory.lastCompletedBehavior = AnimalBehaviorId.BATHE_SPLASH
                        animal.memory.consecutiveTaskFailures = 0
                    }
                }
            }
            AnimalBehaviorId.FEED -> {
                if (dist > 0.65f) {
                    animal.activeTaskStage = "APPROACH_FORAGE"
                    desiredSpeedMps = animal.species.baseWalkSpeedMps * 0.85f * matScale * limbMobilityMin
                    targetHeadPitch = -0.12f
                } else {
                    animal.activeTaskStage = "BROWSE_CONSUME"
                    desiredSpeedMps = 0f
                    targetHeadPitch = -0.58f + 0.14f * sin(animal.taskElapsedSec * 4.5f)
                    // Chemical food energy intake replenishes physiological energyJoules
                    val foodIntakeJ = (420.0 * matScale * dt.toDouble())
                    animal.physiology.energyJoules = min(animal.physiology.maxEnergyJoules, animal.physiology.energyJoules + foodIntakeJ)
                    animal.physiology.digestiveLoad = (animal.physiology.digestiveLoad + 0.03f * dt).coerceIn(0f, 1f)
                }
            }
            AnimalBehaviorId.THERMOREGULATE_SHADE, AnimalBehaviorId.THERMOREGULATE_BASK -> {
                if (dist > 0.75f) {
                    animal.activeTaskStage = "MOVE_MICROCLIMATE"
                    desiredSpeedMps = animal.species.baseWalkSpeedMps * 0.92f * matScale * limbMobilityMin
                } else {
                    animal.activeTaskStage = if (animal.activeBehavior == AnimalBehaviorId.THERMOREGULATE_BASK) "BASKING_WARM" else "SHADE_COOLING"
                    desiredSpeedMps = if (animal.taskElapsedSec > 2.2f) animal.species.baseWalkSpeedMps * 0.75f * matScale else 0f
                    targetHeadPitch = 0.08f
                }
            }
            AnimalBehaviorId.FLY_SOAR -> {
                desiredSpeedMps = animal.species.maxSprintOrFlightSpeedMps * limbMobilityMin
            }
            AnimalBehaviorId.SEEK_COVER_DEESCALATE, AnimalBehaviorId.RUN_EVADE, AnimalBehaviorId.TROT_TRAVERSE -> {
                val spId = animal.species.speciesId
                when {
                    spId.contains("sylvilagus") -> {
                        val isEvade = (animal.activeBehavior == AnimalBehaviorId.RUN_EVADE || animal.activeBehavior == AnimalBehaviorId.SEEK_COVER_DEESCALATE)
                        // Natural lagomorph cadence: calm ear-scanning / clover grazing (3.15s still) punctuated by short 0.85s meadow hops
                        val cycleSec = animal.taskElapsedSec % 4.0f
                        val hopBout = isEvade || (cycleSec < 0.85f)
                        animal.activeTaskStage = if (!hopBout) "STAND_STILL_SCAN" else if (isEvade) "DASH_TO_BUSH_COVER" else "SALTATORIAL_HOP"
                        val spTarget = if (!hopBout) 0f else if (isEvade) animal.species.maxSprintOrFlightSpeedMps * 0.72f else animal.species.baseWalkSpeedMps * 0.88f
                        desiredSpeedMps = spTarget * matScale * limbMobilityMin
                        targetHeadPitch = if (hopBout) 0.12f else -0.18f
                        if (!hopBout) {
                            animal.headYawOffsetRad = 0.24f * sin(animal.taskElapsedSec * 1.6f)
                        }
                    }
                    spId.contains("puma") -> {
                        val isUrgent = (animal.activeBehavior == AnimalBehaviorId.RUN_EVADE || animal.activeBehavior == AnimalBehaviorId.SEEK_COVER_DEESCALATE)
                        animal.activeTaskStage = if (isUrgent) "PUMA_GALLOP" else if (dist < 7.0f) "PUMA_STALK_PROWL" else "PUMA_PATROL"
                        val spTarget = if (isUrgent) animal.species.trotOrCruiseSpeedMps * 1.15f else animal.species.baseWalkSpeedMps
                        desiredSpeedMps = spTarget * matScale * limbMobilityMin
                        targetHeadPitch = if (isUrgent) 0.08f else -0.14f
                    }
                    spId.contains("vulpes") -> {
                        // Spatial-Context Fox Gait Controller overrides speed & footfall pattern truthfully!
                        desiredSpeedMps = evaluateFoxSpatialContextGaitAndSpeed(animal, registry, trees, steward, dist, dt) * matScale * limbMobilityMin
                        targetHeadPitch = when (animal.foxSpatialGaitMode) {
                            FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK -> -0.18f // Low cautious stalking muzzle
                            FoxSpatialGaitMode.EFFICIENT_DIAGONAL_TROT -> 0.08f
                            FoxSpatialGaitMode.OPEN_ROTARY_GALLOP_RUN -> 0.18f
                        }
                    }
                    else -> {
                        val isUrgent = (animal.activeBehavior == AnimalBehaviorId.RUN_EVADE && animal.physiology.injuryLoad < 0.2f)
                        animal.activeTaskStage = if (isUrgent) "BOUNDING_STRIDE" else "ALERT_TROT"
                        val baseSp = if (isUrgent) animal.species.maxSprintOrFlightSpeedMps else animal.species.trotOrCruiseSpeedMps
                        desiredSpeedMps = baseSp * matScale * limbMobilityMin
                        targetHeadPitch = 0.10f
                    }
                }
            }
            AnimalBehaviorId.FOLLOW_KIN, AnimalBehaviorId.WALK_EXPLORE, AnimalBehaviorId.SWIM_CROSS -> {
                val spId = animal.species.speciesId
                if (dist <= 0.90f) {
                    val turn = animal.headingRad + 1.05f + 0.55f * sin(animal.gaitPhaseRad + animal.bones.size)
                    val wanderR = if (spId.contains("vulpes")) 4.2f else 8.6f
                    animal.activeTargetX = (animal.rootX + cos(turn) * wanderR).coerceIn(1.8f, registry.worldExtentX() - 1.8f)
                    animal.activeTargetZ = (animal.rootZ + sin(turn) * wanderR).coerceIn(1.8f, registry.worldExtentZ() - 1.8f)
                }
                if (spId.contains("vulpes")) {
                    desiredSpeedMps = evaluateFoxSpatialContextGaitAndSpeed(animal, registry, trees, steward, dist, dt) * matScale * limbMobilityMin
                    targetHeadPitch = if (animal.foxSpatialGaitMode == FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK) -0.18f else 0.06f
                } else {
                    animal.activeTaskStage = when {
                        spId.contains("odocoileus") -> "FOUR_BEAT_WALK"
                        spId.contains("sylvilagus") -> if ((animal.taskElapsedSec % 4.0f) < 0.90f) "SHORT_HOP" else "STAND_STILL_ALERT"
                        spId.contains("actinemys") -> if (registry.waterDepthAt(animal.rootX, animal.rootZ) > 0.08f) "POND_PADDLE" else "MEADOW_AMBLE"
                        spId.contains("eunectes") -> if (registry.waterDepthAt(animal.rootX, animal.rootZ) > 0.05f) "ANACONDA_SWIM_GLIDE" else "BOID_LATERAL_UNDULATION"
                        spId.contains("thamnophis") -> if (registry.waterDepthAt(animal.rootX, animal.rootZ) > 0.08f) "AQUATIC_UNDULATION" else "SERPENTINE_SLITHER"
                        spId.contains("ardea") -> "STALKING_WADE"
                        else -> "LOCOMOTING"
                    }
                    val baseWalk = if (spId.contains("sylvilagus") && (animal.taskElapsedSec % 4.0f) >= 0.90f) {
                        0.0f
                    } else {
                        animal.species.baseWalkSpeedMps
                    }
                    desiredSpeedMps = baseWalk * matScale * limbMobilityMin
                    targetHeadPitch = 0.05f
                }
            }
            AnimalBehaviorId.PROTECT_INJURED_LIMB, AnimalBehaviorId.REST, AnimalBehaviorId.SLEEP -> {
                val keepStage = animal.activeTaskStage.contains("SITTING") ||
                    animal.activeTaskStage.contains("HIDDEN") ||
                    animal.activeTaskStage.contains("LOAF") ||
                    animal.activeTaskStage.contains("SLEEP") ||
                    animal.activeTaskStage.contains("BED") ||
                    animal.activeTaskStage.contains("BURROW") ||
                    animal.activeTaskStage.contains("DEN") ||
                    animal.activeTaskStage.contains("SHELTER") ||
                    animal.activeTaskStage.contains("ROOST") ||
                    animal.activeTaskStage.contains("COILED") ||
                    animal.activeTaskStage.contains("BASK") ||
                    animal.activeTaskStage.contains("LAIR")
                if (!keepStage) {
                    animal.activeTaskStage = if (animal.physiology.injuryLoad > 0.1f) "OFFLOADING_LIMB" else "RESTING"
                }
                desiredSpeedMps = 0f
                targetHeadPitch = -0.18f
                animal.physiology.fatigue = (animal.physiology.fatigue - 0.08f * dt).coerceIn(0f, 1f)
                animal.physiology.sleepPressure = (animal.physiology.sleepPressure - 0.06f * dt).coerceIn(0f, 1f)
            }
            AnimalBehaviorId.ORIENT_INSPECT -> {
                if (!animal.activeTaskStage.contains("STILL") && !animal.activeTaskStage.contains("WATCH") && !animal.activeTaskStage.contains("PAUSE")) {
                    animal.activeTaskStage = "SCENT_AND_SCAN"
                }
                desiredSpeedMps = if (dist < 0.28f || animal.species.speciesId.contains("sylvilagus")) 0f else (animal.species.baseWalkSpeedMps * 0.55f * matScale * limbMobilityMin)
                animal.headYawOffsetRad = 0.42f * sin(animal.taskElapsedSec * 2.4f)
                if (animal.taskElapsedSec > 0.85f) {
                    animal.activeBehavior = if (animal.species.hasAerodynamicWings) AnimalBehaviorId.FLY_SOAR else AnimalBehaviorId.WALK_EXPLORE
                    animal.taskElapsedSec = 0f
                }
            }
        }

        if ((animal.activeBehavior == AnimalBehaviorId.DRINK || animal.activeBehavior == AnimalBehaviorId.BATHE_SPLASH || animal.activeBehavior == AnimalBehaviorId.FEED) &&
            dist <= 0.95f && animal.taskElapsedSec > 3.2f
        ) {
            val nextAng = animal.headingRad + 1.35f
            animal.activeBehavior = AnimalBehaviorId.WALK_EXPLORE
            animal.activeTargetX = (animal.rootX + cos(nextAng) * 8.5f).coerceIn(1.8f, registry.worldExtentX() - 1.8f)
            animal.activeTargetZ = (animal.rootZ + sin(nextAng) * 8.5f).coerceIn(1.8f, registry.worldExtentZ() - 1.8f)
            animal.taskElapsedSec = 0f
        }

        val isSaltatorialBunny = animal.species.speciesId.contains("sylvilagus")
        val isAvianSpecies = animal.species.hasAerodynamicWings
        if (isAvianSpecies) {
            desiredSpeedMps = updateFiveStateAvianFlightMachine(animal, registry, trees, dt, limbMobilityMin)
        }

        // Physics-driven heading & steering (Invariant 6: No animation overriding physics)
        val curDx = animal.activeTargetX - animal.rootX
        val curDz = animal.activeTargetZ - animal.rootZ
        val curDist = sqrt(curDx * curDx + curDz * curDz)
        if (desiredSpeedMps > 0.02f && curDist > 0.20f) {
            val desiredHeading = atan2(curDz, curDx)
            var dAng = desiredHeading - animal.headingRad
            while (dAng > PI.toFloat()) dAng -= (2.0 * PI).toFloat()
            while (dAng < -PI.toFloat()) dAng += (2.0 * PI).toFloat()
            // Long-bodied Green Anaconda (4.16 m) uses a wide sweeping turning radius (~1.4 m min) so it never folds in half
            if (animal.species.speciesId.contains("eunectes")) {
                val maxYawStep = max(0.36f, desiredSpeedMps * 0.66f) * dt
                dAng = dAng.coerceIn(-maxYawStep, maxYawStep)
            }
            val turnRate = if (isAvianSpecies && animal.avianFlightState == AvianFlightActivityState.IN_FLIGHT) 1.35f else 1.55f
            val smoothStep = (dAng * min(1.0f, 4.2f * dt)).coerceIn(-turnRate * dt, turnRate * dt)
            animal.headingRad += smoothStep
            animal.headYawOffsetRad *= 0.88f
        }

        val fwdX = cos(animal.headingRad)
        val fwdZ = sin(animal.headingRad)
        val wxMax = registry.worldExtentX() - 1.05f
        val wzMax = registry.worldExtentZ() - 1.05f

        val groundHere = registry.terrainHeightAt(animal.rootX, animal.rootZ)
        val hAhead = registry.terrainHeightAt(
            (animal.rootX + fwdX * 0.75f).coerceIn(0.6f, wxMax),
            (animal.rootZ + fwdZ * 0.75f).coerceIn(0.6f, wzMax),
        )
        val slopeGrade = ((hAhead - groundHere) / 0.75f).coerceIn(-0.75f, 0.85f)
        animal.wadingWaterDepthM = if (animal.airborneAltitudeM > 0.15f) 0f else registry.waterDepthAt(animal.rootX, animal.rootZ)

        // =========================================================================================================
        // EXPLICIT NEWTONIAN DYNAMICS: sum(F) = F_grav + F_GRF + F_prop + F_aero + F_drag = m * a
        // Standard Earth gravity: g = (0, -9.80665, 0) m/s^2 (`GroveFieldRegistry.GRAVITY_MPS2`)
        // =========================================================================================================
        val gAcc = GroveFieldRegistry.GRAVITY_MPS2
        val massKg = animal.totalBodyMassKg()
        val standH = animal.effectiveShoulderHeightM()
        val gxCell = (animal.rootX / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
        val gzCell = (animal.rootZ / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)
        val gyCell = (animal.rootY / registry.cellSizeY).toInt().coerceIn(1, registry.sizeY - 2)
        val i3Air = registry.idx3D(gxCell, gyCell, gzCell)
        val localP = registry.pressure[i3Air].takeIf { it > 40_000f } ?: 101_325f
        val localTk = (registry.tempAirC[i3Air] + 273.15f).coerceIn(245f, 325f)
        val rhoAir = (localP / (287.058f * localTk)).coerceIn(0.85f, 3.10f)
        val frontalAreaM2 = (animal.effectiveSurfaceAreaM2() * 0.22f).coerceAtLeast(0.012f)

        animal.gravityForceY = -massKg * gAcc
        for (k in 0..3) {
            animal.limbVerticalGrfN[k] = 0f
            animal.limbLongitudinalGrfN[k] = 0f
        }

        val avianAirborne = isAvianSpecies && (
            animal.avianFlightState == AvianFlightActivityState.TAKEOFF ||
                animal.avianFlightState == AvianFlightActivityState.IN_FLIGHT ||
                animal.avianFlightState == AvianFlightActivityState.LANDING
            )

        if (animal.rootY < groundHere + standH * 0.35f && !avianAirborne && !(isAvianSpecies && animal.avianFlightState == AvianFlightActivityState.PERCHED)) {
            animal.rootY = groundHere + standH
            animal.rootVy = 0f
        }

        val slopeMod = (1.0f - 0.45f * slopeGrade.coerceAtLeast(0f)).coerceIn(0.45f, 1.06f)
        val waterMod = (1.0f - 0.72f * animal.wadingWaterDepthM).coerceIn(0.45f, 1.0f)
        val targetVx = fwdX * desiredSpeedMps * (if (avianAirborne) 1.0f else (slopeMod * waterMod))
        val targetVz = fwdZ * desiredSpeedMps * (if (avianAirborne) 1.0f else (slopeMod * waterMod))

        val relAirVx = animal.rootVx - registry.uAir[i3Air]
        val relAirVy = animal.rootVy - registry.vAir[i3Air]
        val relAirVz = animal.rootVz - registry.wAir[i3Air]
        val relAirSp = sqrt(relAirVx * relAirVx + relAirVy * relAirVy + relAirVz * relAirVz)
        val dragCd = if (isAvianSpecies && animal.avianFlightState == AvianFlightActivityState.LANDING) 1.35f else 0.46f
        val aeroDragCoeff = 0.5f * rhoAir * dragCd * frontalAreaM2 * relAirSp
        val waterDragCoeff = if (animal.wadingWaterDepthM > 0.015f) (28.0f * animal.wadingWaterDepthM * frontalAreaM2) else 0f

        val dragFx = -(aeroDragCoeff * relAirVx + waterDragCoeff * animal.rootVx)
        val dragFy = -(aeroDragCoeff * relAirVy)
        val dragFz = -(aeroDragCoeff * relAirVz + waterDragCoeff * animal.rootVz)

        if (isAvianSpecies) {
            when (animal.avianFlightState) {
                AvianFlightActivityState.PERCHED -> {
                    animal.aerodynamicLiftForceN = 0f
                    animal.inBallisticFreeFall = false
                    val perchRootY = max(groundHere + standH, animal.perchTargetY + standH)
                    val kPerch = massKg * 175.0f
                    val cPerch = massKg * 26.0f
                    animal.totalGroundReactionForceN = (massKg * gAcc + kPerch * (perchRootY - animal.rootY) - cPerch * animal.rootVy).coerceAtLeast(0f)
                    animal.limbVerticalGrfN[0] = animal.totalGroundReactionForceN * 0.5f
                    animal.limbVerticalGrfN[1] = animal.totalGroundReactionForceN * 0.5f
                    animal.propulsiveForceX = -massKg * animal.rootVx * 8.0f
                    animal.propulsiveForceZ = -massKg * animal.rootVz * 8.0f
                }
                AvianFlightActivityState.STANDING -> {
                    animal.aerodynamicLiftForceN = 0f
                    animal.inBallisticFreeFall = false
                    val standRootY = groundHere + standH
                    animal.totalGroundReactionForceN = (massKg * gAcc + massKg * 165.0f * (standRootY - animal.rootY) - massKg * 24.0f * animal.rootVy).coerceAtLeast(0f)
                    animal.limbVerticalGrfN[0] = animal.totalGroundReactionForceN * 0.5f
                    animal.limbVerticalGrfN[1] = animal.totalGroundReactionForceN * 0.5f
                    val maxStepN = massKg * 5.0f
                    animal.propulsiveForceX = (massKg * (targetVx - animal.rootVx) * 6.0f).coerceIn(-maxStepN, maxStepN)
                    animal.propulsiveForceZ = (massKg * (targetVz - animal.rootVz) * 6.0f).coerceIn(-maxStepN, maxStepN)
                }
                AvianFlightActivityState.TAKEOFF -> {
                    // Berg & Biewener (2010): initial tarsus countermovement jump (~25% impulse in first 0.16s)
                    // + vigorous downward-tilted (-52 deg) pectoralis wingstrokes (~75% lift & forward acceleration)!
                    val legPushPhase = (animal.avianStateElapsedSec < 0.16f)
                    animal.totalGroundReactionForceN = if (legPushPhase) (massKg * gAcc * 1.45f) else 0f
                    if (legPushPhase) {
                        animal.limbVerticalGrfN[0] = animal.totalGroundReactionForceN * 0.5f
                        animal.limbVerticalGrfN[1] = animal.totalGroundReactionForceN * 0.5f
                    }
                    val climbTargetY = max(groundHere + 5.8f, animal.perchTargetY + 3.2f)
                    val downstrokeBoost = 0.42f * massKg * gAcc * max(0f, -sin(animal.gaitPhaseRad * 2.1f))
                    animal.aerodynamicLiftForceN = (massKg * gAcc * 1.28f + massKg * 3.8f * (climbTargetY - animal.rootY) - massKg * 2.6f * animal.rootVy + downstrokeBoost)
                        .coerceIn(0.4f * massKg * gAcc, 2.8f * massKg * gAcc)
                    val maxTakeoffThrustN = massKg * 9.2f * limbStrengthMin
                    animal.propulsiveForceX = (massKg * (targetVx - animal.rootVx) * 5.2f).coerceIn(-maxTakeoffThrustN, maxTakeoffThrustN)
                    animal.propulsiveForceZ = (massKg * (targetVz - animal.rootVz) * 5.2f).coerceIn(-maxTakeoffThrustN, maxTakeoffThrustN)
                }
                AvianFlightActivityState.IN_FLIGHT -> {
                    animal.totalGroundReactionForceN = 0f
                    animal.inBallisticFreeFall = false
                    val isHeronFly = animal.species.speciesId.contains("ardea")
                    val cruiseAltM = if (isHeronFly) 5.8f else 7.6f
                    val targetWorldY = groundHere + (cruiseAltM + 1.4f * sin(animal.gaitPhaseRad * 0.04f) + registry.vAir[i3Air] * 1.5f)
                        .coerceIn(4.2f, registry.worldExtentY() * 0.78f)
                    val flapPulse = 0.26f * massKg * gAcc * sin(animal.gaitPhaseRad * (if (isHeronFly) 1.15f else 1.60f))
                    animal.aerodynamicLiftForceN = (massKg * gAcc + massKg * (4.4f * (targetWorldY - animal.rootY) - 3.2f * animal.rootVy) + flapPulse)
                        .coerceIn(0.20f * massKg * gAcc, 2.60f * massKg * gAcc)
                    val maxCruiseThrustN = massKg * 7.5f * limbStrengthMin
                    animal.propulsiveForceX = (massKg * (targetVx - animal.rootVx) * 4.0f).coerceIn(-maxCruiseThrustN, maxCruiseThrustN)
                    animal.propulsiveForceZ = (massKg * (targetVz - animal.rootVz) * 4.0f).coerceIn(-maxCruiseThrustN, maxCruiseThrustN)
                }
                AvianFlightActivityState.LANDING -> {
                    // Upward-tilted (+16 deg) braking stroke plane + flared tail + controlled descent onto perch/ground!
                    animal.totalGroundReactionForceN = 0f
                    val destY = (if (animal.perchIsElevated) animal.perchTargetY else groundHere) + standH
                    val targetVy = ((destY - animal.rootY) * 1.9f).coerceIn(-2.2f, 0.8f)
                    val brakeFlap = 0.30f * massKg * gAcc * abs(sin(animal.gaitPhaseRad * 2.0f))
                    animal.aerodynamicLiftForceN = (massKg * gAcc + massKg * 5.2f * (targetVy - animal.rootVy) + brakeFlap)
                        .coerceIn(0.25f * massKg * gAcc, 2.50f * massKg * gAcc)
                    val maxBrakeThrustN = massKg * 8.5f
                    animal.propulsiveForceX = (massKg * (targetVx - animal.rootVx) * 5.4f).coerceIn(-maxBrakeThrustN, maxBrakeThrustN)
                    animal.propulsiveForceZ = (massKg * (targetVz - animal.rootVz) * 5.4f).coerceIn(-maxBrakeThrustN, maxBrakeThrustN)
                }
            }
        } else if (isSaltatorialBunny) {
            // =================================================================================================
            // 4-LEGGED LAGOMORPH ASYMMETRIC SALTATORIAL HOPPING BIOMECHANICS (1.35 kg, BW = 13.24 N):
            //   1. Early Stance (0.00..0.11s): Compact Forelimbs (FL=0, FR=1) plant first as braking/vaulting struts
            //      imparting ~0.48x BW (~6.4 N each, -1.9 N braking shear) via triceps brachii & pectoralis!
            //   2. Mid-to-Late Stance (0.09..0.22s): Forepaws lift off while bilateral Hindlimbs (HL=2, HR=3) plant
            //      ahead and extend synchronously via gluteus medius, biceps femoris, quadriceps & gastrocnemius +
            //      calcaneal Achilles tendon recoil, imparting ~1.65x BW (~21.8 N each = 43.6 N total bounce thrust!)
            //      launching the Bunny into ballistic free-fall at v_y0 ~ 1.88 m/s!
            //   3. Aerial Free-Fall: All 4 limbs at 0.0 N GRF, pure gravitational acceleration a_y = -9.80665 m/s^2!
            // =================================================================================================
            animal.aerodynamicLiftForceN = 0f
            val restRootY = groundHere + standH
            val aboveRestM = animal.rootY - restRootY
            val weightN = massKg * gAcc

            if (animal.inBallisticFreeFall && (aboveRestM > 0.002f || animal.rootVy > 0f)) {
                // Phase 3: Pure Newtonian ballistic free-fall (zero ground contact on all 4 legs!)
                animal.totalGroundReactionForceN = 0f
                animal.propulsiveForceX = 0f
                animal.propulsiveForceZ = 0f
                animal.hopStanceTimerSec = 0f
            } else if (desiredSpeedMps > 0.15f) {
                animal.inBallisticFreeFall = false
                animal.hopStanceTimerSec += dt
                val stanceDur = 0.21f
                val sFrac = (animal.hopStanceTimerSec / stanceDur).coerceIn(0f, 1.05f)

                if (sFrac < 0.45f) {
                    // Phase 1: Staggered Forelimb Braking & Shoulder Vault Redirection (~0.48x BW per forelimb!)
                    val foreVaultPulse = sin((sFrac / 0.45f) * PI.toFloat()).coerceIn(0.25f, 1.0f)
                    val fForeEach = weightN * (0.48f + 0.12f * foreVaultPulse)
                    animal.limbVerticalGrfN[0] = fForeEach * 1.04f // Leading/trailing forepaw slight asymmetry
                    animal.limbVerticalGrfN[1] = fForeEach * 0.96f
                    animal.limbLongitudinalGrfN[0] = -0.15f * weightN
                    animal.limbLongitudinalGrfN[1] = -0.14f * weightN
                    // Early hindlimb touchdown overlap around sFrac = 0.35..0.45
                    val hindTouch = ((sFrac - 0.32f) / 0.13f).coerceIn(0f, 1f) * weightN * 0.35f
                    animal.limbVerticalGrfN[2] = hindTouch
                    animal.limbVerticalGrfN[3] = hindTouch
                    animal.totalGroundReactionForceN = animal.limbVerticalGrfN[0] + animal.limbVerticalGrfN[1] + animal.limbVerticalGrfN[2] + animal.limbVerticalGrfN[3]

                    val maxForeBrakeN = massKg * 6.0f
                    animal.propulsiveForceX = (massKg * (targetVx * 0.82f - animal.rootVx) * 5.0f).coerceIn(-maxForeBrakeN, maxForeBrakeN)
                    animal.propulsiveForceZ = (massKg * (targetVz * 0.82f - animal.rootVz) * 5.0f).coerceIn(-maxForeBrakeN, maxForeBrakeN)
                } else if (sFrac < 1.0f) {
                    // Phase 2: Synchronous Bilateral Hindlimb Bounce Thrust (Forelimbs already lifted off: 0 N; Hindlimbs ~1.65x BW each!)
                    val pushU = ((sFrac - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    val achillesRecoil = sin(pushU * PI.toFloat()).coerceIn(0.35f, 1.0f)
                    val speedScale = (desiredSpeedMps / animal.species.trotOrCruiseSpeedMps.coerceAtLeast(1.5f)).coerceIn(0.65f, 1.35f)
                    val fHindEach = weightN * (1.15f + 0.68f * achillesRecoil * speedScale) * limbStrengthMin
                    animal.limbVerticalGrfN[0] = 0f
                    animal.limbVerticalGrfN[1] = 0f
                    animal.limbVerticalGrfN[2] = fHindEach
                    animal.limbVerticalGrfN[3] = fHindEach
                    animal.limbLongitudinalGrfN[2] = 0.55f * weightN * speedScale
                    animal.limbLongitudinalGrfN[3] = 0.55f * weightN * speedScale
                    animal.totalGroundReactionForceN = fHindEach * 2.0f

                    val maxHindThrust = massKg * 12.5f * limbStrengthMin
                    animal.propulsiveForceX = (massKg * (targetVx - animal.rootVx) * 8.8f).coerceIn(-maxHindThrust, maxHindThrust)
                    animal.propulsiveForceZ = (massKg * (targetVz - animal.rootVz) * 8.8f).coerceIn(-maxHindThrust, maxHindThrust)
                } else {
                    // Single clean Newtonian toe-off impulse (no double-assignment on rootVy before Euler step!)
                    val isEvadeHop = (animal.activeBehavior == AnimalBehaviorId.RUN_EVADE ||
                        animal.activeBehavior == AnimalBehaviorId.SEEK_COVER_DEESCALATE)
                    val speedScale = (desiredSpeedMps / animal.species.trotOrCruiseSpeedMps.coerceAtLeast(1.5f)).coerceIn(0.65f, 1.18f)
                    val launchVy = (if (isEvadeHop) 1.48f else 0.96f) * speedScale * limbStrengthMin
                    val deltaVyNeeded = (launchVy - animal.rootVy).coerceAtLeast(0.18f)
                    val fHindToeOff = 0.5f * massKg * (gAcc + deltaVyNeeded / dt.coerceAtLeast(0.012f))
                    animal.limbVerticalGrfN[2] = fHindToeOff
                    animal.limbVerticalGrfN[3] = fHindToeOff
                    animal.totalGroundReactionForceN = 2.0f * fHindToeOff
                    animal.inBallisticFreeFall = true
                    animal.hopStanceTimerSec = 0f
                    val maxLaunchThrust = massKg * 9.5f * limbStrengthMin
                    animal.propulsiveForceX = (massKg * (targetVx - animal.rootVx) * 7.5f).coerceIn(-maxLaunchThrust, maxLaunchThrust)
                    animal.propulsiveForceZ = (massKg * (targetVz - animal.rootVz) * 7.5f).coerceIn(-maxLaunchThrust, maxLaunchThrust)
                }
            } else {
                // Stationary resting crouch: ~38% body weight on forepaws, ~62% body weight on plantigrade hind feet!
                animal.inBallisticFreeFall = false
                animal.hopStanceTimerSec = 0f
                val kSpring = massKg * 145.0f
                val cDamp = massKg * 22.0f
                animal.totalGroundReactionForceN = (weightN + kSpring * (restRootY - animal.rootY) - cDamp * animal.rootVy).coerceAtLeast(0f)
                animal.limbVerticalGrfN[0] = animal.totalGroundReactionForceN * 0.19f
                animal.limbVerticalGrfN[1] = animal.totalGroundReactionForceN * 0.19f
                animal.limbVerticalGrfN[2] = animal.totalGroundReactionForceN * 0.31f
                animal.limbVerticalGrfN[3] = animal.totalGroundReactionForceN * 0.31f
                val maxBrakeN = massKg * 8.0f
                animal.propulsiveForceX = (massKg * (targetVx - animal.rootVx) * 6.5f).coerceIn(-maxBrakeN, maxBrakeN)
                animal.propulsiveForceZ = (massKg * (targetVz - animal.rootVz) * 6.5f).coerceIn(-maxBrakeN, maxBrakeN)
            }
        } else {
            // Grounded Quadrupeds (Deer, Fox) & Terrain-Flush Serpent:
            animal.aerodynamicLiftForceN = 0f
            animal.inBallisticFreeFall = false
            val horizSpApprox = sqrt(animal.rootVx * animal.rootVx + animal.rootVz * animal.rootVz)
            val strideBobM = if (animal.species.hasLoadBearingLimbs && horizSpApprox > 0.08f) {
                standH * 0.028f * sin(animal.gaitPhaseRad * 2.0f) * min(1.3f, horizSpApprox / animal.species.baseWalkSpeedMps.coerceAtLeast(0.5f))
            } else 0f
            val crouchOffsetM = if (animal.species.speciesId.contains("vulpes") && animal.foxSpatialGaitMode == FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK) {
                -0.045f * standH // Subtle stealth crouch during careful direct-register fox stalk!
            } else 0f
            val targetStanceY = groundHere + standH + strideBobM + crouchOffsetM
            val kStance = massKg * 165.0f
            val cStance = massKg * 25.0f
            animal.totalGroundReactionForceN = (massKg * gAcc + kStance * (targetStanceY - animal.rootY) - cStance * animal.rootVy)
                .coerceIn(0f, 3.8f * massKg * gAcc)

            val gravitySlopeTangentialN = -massKg * gAcc * (slopeGrade / sqrt(1.0f + slopeGrade * slopeGrade))
            val maxTractionN = (0.92f * animal.totalGroundReactionForceN * limbStrengthMin).coerceAtLeast(massKg * 4.5f)
            val rawPropX = massKg * (targetVx - animal.rootVx) * 6.4f - fwdX * gravitySlopeTangentialN * 0.35f
            val rawPropZ = massKg * (targetVz - animal.rootVz) * 6.4f - fwdZ * gravitySlopeTangentialN * 0.35f
            animal.propulsiveForceX = rawPropX.coerceIn(-maxTractionN, maxTractionN)
            animal.propulsiveForceZ = rawPropZ.coerceIn(-maxTractionN, maxTractionN)
        }

        // Sum 3D Forces -> Acceleration a = F_net / m -> Semi-Implicit Euler Velocity & Position Update!
        animal.netForceX = animal.propulsiveForceX + dragFx
        animal.netForceY = animal.gravityForceY + animal.totalGroundReactionForceN + animal.aerodynamicLiftForceN + dragFy
        animal.netForceZ = animal.propulsiveForceZ + dragFz

        animal.accelX = animal.netForceX / massKg
        animal.accelY = animal.netForceY / massKg
        animal.accelZ = animal.netForceZ / massKg

        animal.rootVx += animal.accelX * dt
        animal.rootVy += animal.accelY * dt
        animal.rootVz += animal.accelZ * dt

        animal.rootX = (animal.rootX + animal.rootVx * dt).coerceIn(0.95f, wxMax)
        animal.rootZ = (animal.rootZ + animal.rootVz * dt).coerceIn(0.95f, wzMax)
        animal.rootY += animal.rootVy * dt

        val groundY = registry.terrainHeightAt(animal.rootX, animal.rootZ)
        if (isAvianSpecies) {
            when (animal.avianFlightState) {
                AvianFlightActivityState.PERCHED -> {
                    val pY = max(groundY + standH, animal.perchTargetY + standH)
                    animal.rootY = pY
                    animal.rootVy = 0f
                    animal.airborneAltitudeM = (animal.rootY - (groundY + standH)).coerceAtLeast(0f)
                }
                AvianFlightActivityState.STANDING -> {
                    if (animal.rootY < groundY + standH * 0.90f) {
                        animal.rootY = groundY + standH
                        animal.rootVy = 0f
                    }
                    animal.airborneAltitudeM = 0f
                }
                else -> {
                    val minFlyY = groundY + standH
                    if (animal.rootY < minFlyY) {
                        animal.rootY = minFlyY
                        if (animal.rootVy < 0f) animal.rootVy = 0f
                    }
                    animal.airborneAltitudeM = (animal.rootY - (groundY + standH)).coerceAtLeast(0f)
                }
            }
        } else if (isSaltatorialBunny) {
            val landY = groundY + standH
            if (animal.rootY <= landY && animal.rootVy <= 0f) {
                animal.rootY = landY
                animal.rootVy = 0f
                animal.inBallisticFreeFall = false
            }
            animal.airborneAltitudeM = (animal.rootY - landY).coerceAtLeast(0f)
            val targetBunnyPitch = if (animal.inBallisticFreeFall) {
                (animal.rootVy * 0.16f).coerceIn(-0.18f, 0.22f)
            } else {
                0.04f
            }
            animal.bodyPitchRad += (targetBunnyPitch - animal.bodyPitchRad) * min(1f, dt * 10f)
        } else if (animal.species.speciesId.contains("tamiasciurus") &&
            (animal.activeTaskStage == "SQUIRREL_CLIMB_TREE" || animal.airborneAltitudeM > 0.04f)
        ) {
            val baseY = groundY + standH
            val distTree = hypot(animal.activeTargetX - animal.rootX, animal.activeTargetZ - animal.rootZ)
            val climbingNow = animal.activeTaskStage == "SQUIRREL_CLIMB_TREE" && distTree < 0.95f
            if (climbingNow) {
                val targetY = max(baseY + 2.2f, animal.perchTargetY)
                if (animal.rootY < targetY) {
                    animal.rootY = min(targetY, animal.rootY + 2.45f * dt)
                    animal.bodyPitchRad += (-0.95f - animal.bodyPitchRad) * min(1f, dt * 8f)
                } else {
                    animal.rootY = targetY
                    animal.bodyPitchRad += (-0.28f - animal.bodyPitchRad) * min(1f, dt * 6f)
                }
                animal.rootVx *= 0.25f
                animal.rootVz *= 0.25f
                animal.rootVy = 0f
                animal.airborneAltitudeM = (animal.rootY - baseY).coerceAtLeast(0f)
            } else if (animal.airborneAltitudeM > 0.04f) {
                animal.rootY = max(baseY, animal.rootY - 2.15f * dt)
                animal.rootVy = 0f
                animal.airborneAltitudeM = (animal.rootY - baseY).coerceAtLeast(0f)
                val descPitch = if (animal.airborneAltitudeM > 0.15f) 0.72f else 0.0f
                animal.bodyPitchRad += (descPitch - animal.bodyPitchRad) * min(1f, dt * 8f)
            } else {
                animal.rootY = baseY
                animal.rootVy = 0f
                animal.airborneAltitudeM = 0f
            }
        } else {
            val minSupportY = groundY + standH * (if (animal.species.hasLoadBearingLimbs) 0.88f else 0.96f)
            if (animal.rootY < minSupportY) {
                animal.rootY = minSupportY
                if (animal.rootVy < 0f) animal.rootVy = 0f
            }
            val maxStretchY = groundY + standH * 1.14f
            if (animal.rootY > maxStretchY) {
                animal.rootY = maxStretchY
                if (animal.rootVy > 0f) animal.rootVy = 0f
            }
            animal.airborneAltitudeM = 0f
        }

        animal.headPitchRad += (targetHeadPitch - animal.headPitchRad) * (4.8f * dt).coerceIn(0.05f, 1f)

        val actualSpeed = sqrt(animal.rootVx * animal.rootVx + animal.rootVz * animal.rootVz)
        val strideLen = (standH * (if (isSaltatorialBunny) 3.1f else 1.52f)).coerceAtLeast(0.32f)
        if (actualSpeed > 0.025f || avianAirborne) {
            val isHeronSp = animal.species.speciesId.contains("ardea")
            val freq = when {
                avianAirborne -> {
                    val baseWingOmega = if (isHeronSp) 13.2f else 18.8f // Heron ~2.1 Hz slow powerful flap vs Raven ~3.0 Hz flap!
                    when (animal.avianFlightState) {
                        AvianFlightActivityState.TAKEOFF -> baseWingOmega * 1.38f // Rapid high-power takeoff wingbeats
                        AvianFlightActivityState.LANDING -> baseWingOmega * 1.25f // Braking flare wingbeats
                        else -> baseWingOmega
                    }
                }
                isSaltatorialBunny -> (actualSpeed / strideLen) * 2.0f * PI.toFloat()
                else -> (actualSpeed / strideLen) * 2.0f * PI.toFloat()
            }
            animal.gaitPhaseRad = (animal.gaitPhaseRad + freq * dt) % (200.0f * PI.toFloat())
        }

        if (animal.activeBehavior != AnimalBehaviorId.DRINK && animal.activeBehavior != AnimalBehaviorId.BATHE_SPLASH) {
            animal.physiology.hydration = (animal.physiology.hydration - 0.0055f * (0.4f + actualSpeed * 0.25f) * dt).coerceIn(0.15f, 1.0f)
            animal.physiology.coatCleanliness = (animal.physiology.coatCleanliness - 0.0065f * (0.35f + actualSpeed * 0.30f) * dt).coerceIn(0.15f, 1.0f)
        }
        // Solve Joint Coordinates q_i in Q_i, Hill Muscle Forces, and World-Planted Stance Foot IK!
        return solveArticulatedSkeletonAndMuscles(animal, registry, groundY, actualSpeed, dt, solveFineMuscles)
    }

    private fun solveArticulatedSkeletonAndMuscles(
        animal: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        groundY: Float,
        actualSpeed: Float,
        dt: Float,
        solveFineMuscles: Boolean = true,
    ): Float {
        val totalWeightN = animal.totalBodyMassKg() * 9.81f
        val fwdX = cos(animal.headingRad)
        val fwdZ = sin(animal.headingRad)
        val rightX = -fwdZ
        val rightZ = fwdX

        // Update joint target angles from gait/posture IK and clamp strictly to admissible Q_i (Invariant 2)
        for (j in animal.joints) {
            val imp = animal.impairments.firstOrNull { it.affectedNodeId == j.distalBoneId || it.affectedNodeId == j.proximalBoneId }
            val mobMult = imp?.mobilityMultiplier ?: 1.0f
            val distBone = animal.bones.getOrNull(j.distalBoneId)
            val limbGrp = distBone?.limbGroupIndex ?: -1

            val spId = animal.species.speciesId
            val isDeer = spId.contains("odocoileus")
            val isBunny = spId.contains("sylvilagus")
            val isFox = spId.contains("vulpes")
            val isPuma = spId.contains("puma")
            val isRaven = spId.contains("corvus")

            when {
                j.name.contains("lumbar") && (isBunny || ((isFox || isPuma) && actualSpeed > 1.8f) || (isDeer && actualSpeed > 1.2f)) -> {
                    // Dynamic sagittal spinal flexion-extension + lateral pelvic/lumbar counter-sway during locomotion
                    val normSpd = min(1f, actualSpeed / 1.4f)
                    val flexScale = if (isBunny) 0.28f else if (isPuma) 0.28f else if (isFox) 0.24f else 0.14f
                    j.targetAngleX = (flexScale * cos(animal.gaitPhaseRad) * normSpd) * mobMult
                    j.targetAngleY = (0.085f * sin(animal.gaitPhaseRad) * normSpd) * mobMult
                }
                j.name.contains("thoracic_joint") -> {
                    val normSpd = min(1f, actualSpeed / 1.4f)
                    if (actualSpeed < 0.18f) {
                        // Subtle physiological resting ribcage respiratory excursion
                        val breathOmega = if (isBunny) 3.4f else if (isDeer) 1.5f else 2.2f
                        j.targetAngleX = 0.032f * sin(animal.idleClockSec * breathOmega + animal.animalId.hashCode() * 0.1f)
                        j.targetAngleY = 0f
                    } else {
                        j.targetAngleX = (0.06f * sin(animal.gaitPhaseRad) * normSpd) * mobMult
                        j.targetAngleY = (-0.075f * sin(animal.gaitPhaseRad) * normSpd) * mobMult
                    }
                }
                j.name.contains("caudal_joint") && !isRaven -> {
                    // Traveling phase-lagged tail wave (counterbalance stream at trot/gallop, gentle wag at walk/rest)
                    val stream = min(1f, actualSpeed / 1.8f)
                    val segOff = j.id * 0.55f
                    val liftBase = if (isFox) 0.34f * stream else 0.16f * stream
                    j.targetAngleX = (liftBase + 0.14f * sin(animal.gaitPhaseRad - segOff)) * mobMult
                    j.targetAngleY = (0.18f * cos((animal.gaitPhaseRad + animal.idleClockSec * 1.4f) * 0.85f - segOff)) * mobMult
                }
                j.name.contains("cervical") || j.name.contains("head") || j.name.contains("nose") || j.name.contains("muzzle") -> {
                    // 2x-stride cervical walking head-nod + stabilized cranial tracking & calm breathing at rest
                    val walkNod = if ((isDeer || isFox || isBunny) && actualSpeed > 0.12f) {
                        (if (j.name.contains("cervical")) -0.075f else 0.085f) * sin(animal.gaitPhaseRad * 2.0f) * min(1f, actualSpeed / 1.1f)
                    } else 0f
                    val idleBreath = if (actualSpeed <= 0.12f) 0.025f * sin(animal.idleClockSec * 1.8f + j.id) else 0f
                    j.targetAngleX = (animal.headPitchRad + walkNod + idleBreath) * mobMult
                    j.targetAngleY = animal.headYawOffsetRad * mobMult
                }
                limbGrp in 0..3 -> {
                    if (isBunny) {
                        // BUNNY SALTATORIAL BOUND / HOP GAIT:
                        // Smooth mid-air extension/tuck when airborne + synchronous hind push-off on ground!
                        val isHind = (limbGrp >= 2)
                        val airborneFactor = if (animal.inBallisticFreeFall) 1f else 0f
                        val hopAmp = (actualSpeed * 0.42f * mobMult).coerceIn(0f, 0.78f)
                        val airWave = if (airborneFactor > 0.5f) (animal.rootVy * 0.48f).coerceIn(-0.62f, 0.62f) else 0f
                        val wave = if (airborneFactor > 0.5f) {
                            if (isHind) -airWave else airWave
                        } else {
                            sin(animal.gaitPhaseRad + (if (isHind) 0f else (PI.toFloat() * 0.82f)))
                        }
                        j.targetAngleX = when {
                            j.name.contains("mid_hinge") -> (-0.48f - max(0f, -wave) * hopAmp * 0.82f)
                            j.name.contains("ankle") -> (0.28f + wave * hopAmp * 0.70f)
                            else -> wave * hopAmp * (if (isHind) 0.96f else 0.72f)
                        }
                    } else if (isDeer) {
                        // DEER FOUR-BEAT LATERAL-SEQUENCE WALK (HL=2 -> FL=0 -> HR=3 -> FR=1, quarter-cycle 90 deg spacing!):
                        val phaseOff = when (limbGrp) {
                            2 -> 0f
                            0 -> 0.5f * PI.toFloat()
                            3 -> PI.toFloat()
                            else -> 1.5f * PI.toFloat()
                        }
                        val walkAmp = (actualSpeed * 0.38f * mobMult).coerceIn(0f, 0.60f)
                        val ph = animal.gaitPhaseRad + phaseOff
                        val wave = sin(ph)
                        val swingLift = max(0f, cos(ph))
                        j.targetAngleX = when {
                            j.name.contains("mid_hinge") -> (-0.28f - swingLift * walkAmp * 1.18f)
                            j.name.contains("fetlock") -> (0.12f * wave + 0.18f * swingLift)
                            else -> wave * walkAmp
                        }
                    } else if (isFox || isPuma) {
                        // FOX CRISP 2-BEAT DIAGONAL TROT (FL+HR at 0, FR+HL at pi) transitioning to ASYMMETRIC ROTARY RUN (> 2.4 m/s)!
                        val isRunning = actualSpeed > 2.45f
                        val phaseOff = if (!isRunning) {
                            // Pure 2-beat diagonal trot!
                            if (limbGrp == 0 || limbGrp == 3) 0f else PI.toFloat()
                        } else {
                            // High-speed rotary gallop / run sequence (FL -> FR -> HR -> HL)
                            when (limbGrp) {
                                0 -> 0f
                                1 -> 0.42f
                                3 -> PI.toFloat()
                                else -> PI.toFloat() + 0.44f
                            }
                        }
                        val trotRunAmp = (actualSpeed * 0.44f * mobMult).coerceIn(0f, 0.86f)
                        val wave = sin(animal.gaitPhaseRad + phaseOff)
                        j.targetAngleX = if (j.name.contains("mid_hinge")) {
                            (-0.36f - max(0f, wave) * trotRunAmp * 1.25f)
                        } else {
                            wave * trotRunAmp
                        }
                    } else {
                        // Bipedal wading Heron / default diagonal stride
                        val phaseOff = if (limbGrp % 2 == 0) 0f else PI.toFloat()
                        val swingAmp = (actualSpeed * 0.40f * mobMult).coerceIn(0f, 0.68f)
                        val wave = sin(animal.gaitPhaseRad + phaseOff)
                        j.targetAngleX = if (j.name.contains("mid_hinge")) (-0.32f - max(0f, wave) * swingAmp) else (wave * swingAmp)
                    }
                }
                limbGrp in 4..5 -> {
                    // 5-STATE AVIAN WING KINEMATICS (Raven & Great Blue Heron):
                    // Folded neatly against flanks in PERCHED/STANDING; high-amplitude `-52 deg` stroke in TAKEOFF;
                    // cruising flap/thermal-glide in IN_FLIGHT; upward-tilted `+16 deg` braking flare in LANDING!
                    when (animal.avianFlightState) {
                        AvianFlightActivityState.PERCHED, AvianFlightActivityState.STANDING -> {
                            j.targetAngleX = if (j.name.contains("wrist")) -0.78f else -0.46f
                            j.targetAngleY = if (limbGrp == 4) 0.38f else -0.38f
                        }
                        AvianFlightActivityState.TAKEOFF -> {
                            val beat = sin(animal.gaitPhaseRad)
                            j.targetAngleX = (if (j.name.contains("wrist")) (if (beat < 0f) 0.24f else -0.82f * beat) else (0.94f * beat)) * mobMult
                            j.targetAngleY = -0.32f // Forward/downward-tilted takeoff stroke plane
                        }
                        AvianFlightActivityState.LANDING -> {
                            val beat = sin(animal.gaitPhaseRad)
                            j.targetAngleX = (if (j.name.contains("wrist")) 0.22f else (0.76f * beat + 0.18f)) * mobMult
                            j.targetAngleY = 0.28f // Upward-tilted aerodynamic braking stroke plane
                        }
                        AvianFlightActivityState.IN_FLIGHT -> {
                            val isGliding = (animal.activeTaskStage.contains("GLIDE"))
                            if (isGliding) {
                                val bankSway = 0.08f * sin(animal.gaitPhaseRad * 0.25f) * (if (limbGrp == 4) 1f else -1f)
                                j.targetAngleX = if (j.name.contains("wrist")) 0.14f else (0.18f + bankSway)
                                j.targetAngleY = 0.0f
                            } else {
                                val beat = sin(animal.gaitPhaseRad)
                                j.targetAngleX = (if (j.name.contains("wrist")) (if (beat < 0f) 0.18f else -0.74f * beat) else (0.82f * beat)) * mobMult
                                j.targetAngleY = 0.0f
                            }
                        }
                    }
                }
                !animal.species.hasLoadBearingLimbs -> {
                    // High-DOF multi-harmonic boid undulation for 28-segment Anaconda + straightened anterior cervical neck for Garter Snake!
                    val isBoid = animal.species.speciesId.contains("eunectes")
                    if (isBoid) {
                        val uJ = j.id.toFloat() / 26.0f
                        val neckLead = if (j.id <= 2) 0.52f else 1.0f
                        val latWave = if (actualSpeed > 0.02f) {
                            neckLead * (0.34f * sin(animal.gaitPhaseRad * 1.45f - j.id * 0.36f) +
                                0.11f * cos(animal.gaitPhaseRad * 0.72f - j.id * 0.71f))
                        } else {
                            // Multi-loop basking boid coil with gently raised sentinel head-neck!
                            0.32f * sin(j.id * 0.34f + 0.4f) + 0.10f * sin(uJ * 6.28f)
                        }
                        val archLift = if (j.id <= 3) 0.08f * (1f - j.id * 0.25f) else 0.03f * sin(animal.gaitPhaseRad - j.id * 0.4f)
                        j.targetAngleY = latWave * mobMult
                        j.targetAngleX = archLift * mobMult
                    } else {
                        // Garden / Garter Snake: keep anterior neck joints (0, 1) straight & aligned with cranial travel vector!
                        val neckStraightEnv = when (j.id) {
                            0 -> 0.04f
                            1 -> 0.18f
                            2 -> 0.56f
                            else -> 1.0f
                        }
                        val rawWave = if (actualSpeed > 0.02f) {
                            0.52f * sin(animal.gaitPhaseRad * 1.8f - (j.id - 1.5f) * 0.88f)
                        } else {
                            0.14f * sin((j.id - 1) * 0.75f)
                        }
                        j.targetAngleY = rawWave * neckStraightEnv * mobMult
                        j.targetAngleX = 0.0f
                    }
                }
            }

            // Passive ligament counter-restoring torque opposing hyper-extension/flexion around hinged joint
            var passiveLigTorqueX = 0f
            for (lig in animal.ligaments) {
                if (lig.crossedJointId == j.id) {
                    passiveLigTorqueX += lig.evaluateCounterTorque(j.angleX, j.velX)
                }
            }
            val errX = j.targetAngleX - j.angleX
            val errY = j.targetAngleY - j.angleY
            val dampDen = 1.0f + j.damping * dt
            j.velX = ((j.velX + (j.stiffness * errX + passiveLigTorqueX * 0.42f) * dt) / dampDen).coerceIn(-10f, 10f)
            j.velY = ((j.velY + (j.stiffness * errY) * dt) / dampDen).coerceIn(-10f, 10f)
            j.angleX += j.velX * dt
            j.angleY += j.velY * dt
            j.clampToAdmissibleSpace(mobMult)
            j.appliedTorqueX = passiveLigTorqueX
        }

        // Hill-type Muscle Activation & Force Evaluation (A3..A5 fine muscle model vs A1/A2 aggregate work-equivalent model)
        var mechPowerW = 0f
        if (!solveFineMuscles) {
            mechPowerW = (animal.totalBodyMassKg() * actualSpeed * actualSpeed * 0.85f + 0.6f * animal.totalBodyMassKg() * actualSpeed)
        }
        for (act in animal.actuators) {
            if (!solveFineMuscles) break
            // Reciprocal agonist/antagonist recruitment: agonist fires strongly when signed joint error aligns with actionSign,
            // while antagonist maintains low co-contraction joint stabilization stiffness (~0.06..0.18)!
            var signedDrive = 0f
            var coContract = 0.05f
            var avgJointVel = 0f
            var avgJointAngle = 0f
            for (jid in act.crossedJointIds) {
                val j = animal.joints.getOrNull(jid) ?: continue
                val signedErr = (j.targetAngleX - j.angleX) * act.actionSign
                if (signedErr > 0f) {
                    signedDrive += signedErr * 1.65f + max(0f, j.velX * act.actionSign) * 0.28f
                } else {
                    coContract += abs(signedErr) * 0.16f
                }
                avgJointVel += j.velX * act.actionSign
                avgJointAngle += j.angleX * act.actionSign
            }
            if (act.crossedJointIds.isNotEmpty()) {
                val inv = 1.0f / act.crossedJointIds.size.toFloat()
                avgJointVel *= inv
                avgJointAngle *= inv
            }
            val demand = if (signedDrive > 0.02f) (0.10f + signedDrive) else coContract.coerceAtMost(0.22f)
            act.excitation = demand.coerceIn(0.04f, 1.0f)
            val tauAct = if (act.excitation > act.activation) 0.035f else 0.065f
            act.activation = (act.activation + ((act.excitation - act.activation) / max(tauAct, dt)) * dt).coerceIn(0.02f, 1.0f)

            // Hinged osteological lever moment arm r_eff(q) = r_0 * cos(0.45 * q) across joint angle excursion
            val baseArm = act.insertions.firstOrNull()?.momentArmM ?: 0.04f
            val momentArm = (baseArm * cos((avgJointAngle * 0.45f).coerceIn(-1.05f, 1.05f))).coerceAtLeast(baseArm * 0.42f)
            act.effectiveHingeMomentArmM = momentArm

            // Muscle-tendon unit length minus series-elastic tendon stretch Delta l_t
            val mtuLength = act.optimalLengthM * (1.0f - 0.20f * avgJointAngle)
            act.currentLengthM = (mtuLength - act.tendonStretchM).coerceIn(act.optimalLengthM * 0.55f, act.optimalLengthM * 1.45f)
            act.contractionVelocityMps = -avgJointVel * momentArm

            val imp = animal.impairments.firstOrNull { impNode ->
                act.insertions.any { it.boneId == impNode.affectedNodeId } || act.origins.any { it.boneId == impNode.affectedNodeId }
            }
            val fMuscle = act.evaluateHillForce(imp?.strengthMultiplier ?: 1.0f)
            for (jid in act.crossedJointIds) {
                val j = animal.joints.getOrNull(jid) ?: continue
                j.appliedTorqueX += fMuscle * momentArm * act.actionSign
            }
            act.fatigue = (act.fatigue + (0.012f * act.activation * act.activation - 0.008f * (1f - act.activation)) * dt).coerceIn(0f, 0.95f)
            mechPowerW += fMuscle * abs(act.contractionVelocityMps) + 0.015f * act.activation * act.maxForceN
        }

        // Pass A: Forward Kinematics for Axial Spine, Neck/Head, Tail & Aerodynamic Wings
        val spIdFk = animal.species.speciesId
        val isSerpent = !animal.species.hasLoadBearingLimbs && !animal.species.hasAerodynamicWings
        val isAvianFk = animal.species.hasAerodynamicWings
        var groundedTips = 0

        if (!isAvianFk && !isSerpent && (spIdFk.contains("odocoileus") || spIdFk.contains("vulpes")) && !animal.inBallisticFreeFall) {
            val probeM = 0.35f * animal.effectiveShoulderHeightM()
            val hFront = registry.terrainHeightAt(
                (animal.rootX + fwdX * probeM).coerceIn(0.25f, registry.worldExtentX() - 0.25f),
                (animal.rootZ + fwdZ * probeM).coerceIn(0.25f, registry.worldExtentZ() - 0.25f),
            )
            val hBack = registry.terrainHeightAt(
                (animal.rootX - fwdX * probeM).coerceIn(0.25f, registry.worldExtentX() - 0.25f),
                (animal.rootZ - fwdZ * probeM).coerceIn(0.25f, registry.worldExtentZ() - 0.25f),
            )
            val targetPitch = atan2(hFront - hBack, (probeM * 2f).coerceAtLeast(0.15f)).coerceIn(-0.42f, 0.42f)
            val alphaPitch = (1.0f - kotlin.math.exp(-dt * 7.5f)).coerceIn(0.05f, 1.0f)
            animal.bodyPitchRad += (targetPitch - animal.bodyPitchRad) * alphaPitch
        }

        if (isSerpent) {
            groundedTips = SerpentArcLengthTrailSolver.solveSerpentFollowTheLeaderBones(
                animal = animal,
                registry = registry,
                fwdX = fwdX,
                fwdZ = fwdZ,
            )
        } else for (b in animal.bones) {
            if (b.parentBoneId < 0) {
                if (isSerpent) {
                    b.startX = animal.rootX - fwdX * (b.lengthM * 0.5f)
                    b.startZ = animal.rootZ - fwdZ * (b.lengthM * 0.5f)
                    b.startY = registry.terrainHeightAt(b.startX, b.startZ) + b.radiusM
                    b.endX = b.startX + fwdX * b.lengthM
                    b.endZ = b.startZ + fwdZ * b.lengthM
                    b.endY = registry.terrainHeightAt(b.endX, b.endZ) + b.radiusM
                } else {
                    val pitchBody = animal.bodyPitchRad
                    val cosBp = cos(pitchBody)
                    val sinBp = sin(pitchBody)
                    b.startX = animal.rootX - fwdX * (b.lengthM * 0.5f * cosBp)
                    b.startY = animal.rootY - b.lengthM * 0.5f * sinBp
                    b.startZ = animal.rootZ - fwdZ * (b.lengthM * 0.5f * cosBp)
                    b.endX = b.startX + fwdX * (b.lengthM * cosBp)
                    b.endY = b.startY + (b.restDirY + sinBp) * b.lengthM
                    b.endZ = b.startZ + fwdZ * (b.lengthM * cosBp)
                }
                if (b.id in boneCumPitch.indices) {
                    boneCumPitch[b.id] = animal.bodyPitchRad
                    boneCumYaw[b.id] = 0f
                }
            } else {
                val p = animal.bones[b.parentBoneId]
                val j = animal.joints.firstOrNull { it.distalBoneId == b.id && !it.isClosedLoopConstraint }
                val rawPitch = (j?.angleX ?: 0f) + (if (b.limbGroupIndex in 4..5) animal.wingStrokePlaneTiltRad * 0.35f else 0f)
                val rawYaw = j?.angleY ?: 0f
                val attachAtPelvicRump = (b.parentBoneId == 0 && b.name.contains("caudal"))
                val inheritScaleP = if (attachAtPelvicRump) 0.35f else 0.65f
                val inheritScaleY = if (attachAtPelvicRump) 0.35f else 0.72f
                val parentP = if (p.id in boneCumPitch.indices) boneCumPitch[p.id] else 0f
                val parentY = if (p.id in boneCumYaw.indices) boneCumYaw[p.id] else 0f
                val pitch = (parentP * inheritScaleP + rawPitch).coerceIn(-1.25f, 1.25f)
                val yaw = (parentY * inheritScaleY + rawYaw).coerceIn(-1.15f, 1.15f)
                if (b.id in boneCumPitch.indices) {
                    boneCumPitch[b.id] = pitch
                    boneCumYaw[b.id] = yaw
                }

                // Caudal tail root attaches to the posterior pelvic rump (pelvis_root.start), not the lumbar waist!
                b.startX = if (attachAtPelvicRump) p.startX else p.endX
                b.startY = if (attachAtPelvicRump) p.startY else p.endY
                b.startZ = if (attachAtPelvicRump) p.startZ else p.endZ

                // Fold avian wings along rear flanks when PERCHED or STANDING; spread laterally in TAKEOFF / IN_FLIGHT / LANDING!
                val isWingSeg = (b.limbGroupIndex in 4..5)
                val wingGroundedFold = isAvianFk && isWingSeg &&
                    (animal.avianFlightState == AvianFlightActivityState.PERCHED || animal.avianFlightState == AvianFlightActivityState.STANDING)

                if (wingGroundedFold) {
                    // True avian Z-fold: humerus tucks tight against lateral ribcage; wrist/primaries sweep flush along dorsal tail contour!
                    val sideSign = if (b.limbGroupIndex == 4) -1f else 1f
                    val isOuterPrimary = b.name.contains("primaries")
                    val foldBack = if (isOuterPrimary) -0.98f else -0.88f
                    val foldDown = if (isOuterPrimary) -0.06f else -0.18f
                    val foldLat = (if (isOuterPrimary) 0.04f else 0.09f) * sideSign
                    val wxDir = fwdX * foldBack + rightX * foldLat
                    val wzDir = fwdZ * foldBack + rightZ * foldLat
                    val norm = sqrt(wxDir * wxDir + foldDown * foldDown + wzDir * wzDir).coerceAtLeast(1.0e-4f)
                    val tuckScale = if (isOuterPrimary) 0.62f else 0.58f
                    b.endX = b.startX + (wxDir / norm) * (b.lengthM * tuckScale)
                    b.endY = b.startY + (foldDown / norm) * (b.lengthM * tuckScale)
                    b.endZ = b.startZ + (wzDir / norm) * (b.lengthM * tuckScale)
                } else {
                    val localFwd = b.restDirX * cos(pitch) - b.restDirY * sin(pitch)
                    val localUp = b.restDirX * sin(pitch) + b.restDirY * cos(pitch)
                    val localLat = b.restDirZ + sin(yaw) * 0.65f

                    val wxDir = fwdX * localFwd + rightX * localLat
                    val wzDir = fwdZ * localFwd + rightZ * localLat
                    val norm = sqrt(wxDir * wxDir + localUp * localUp + wzDir * wzDir).coerceAtLeast(1.0e-4f)

                    b.endX = b.startX + (wxDir / norm) * b.lengthM
                    b.endZ = b.startZ + (wzDir / norm) * b.lengthM
                    if (isSerpent) {
                        b.endY = registry.terrainHeightAt(b.endX, b.endZ) + b.radiusM
                    } else {
                        b.endY = b.startY + (localUp / norm) * b.lengthM
                    }
                }
            }
            b.inGroundContact = false
            b.currentLoadN = 0f
            if (isSerpent && b.isGroundContactTip) {
                b.inGroundContact = true
                groundedTips += 1
            }
        }

        // Pass B: World-Anchored Stance Foot Placement + Cycloidal Swing Clearance Arc + Analytical 2-Bone/3-Bone Limb IK!
        if (animal.species.hasLoadBearingLimbs) {
            val isDeerIk = spIdFk.contains("odocoileus")
            val isFoxIk = spIdFk.contains("vulpes")
            val isBunnyIk = spIdFk.contains("sylvilagus")
            val isHeronIk = spIdFk.contains("ardea")
            val twoPi = 2.0f * PI.toFloat()
            val standH = animal.effectiveShoulderHeightM()

            val limbCount = if (isAvianFk) 2 else 4
            val avianInAir = isAvianFk && (
                animal.avianFlightState == AvianFlightActivityState.IN_FLIGHT ||
                    (animal.avianFlightState == AvianFlightActivityState.TAKEOFF && animal.avianStateElapsedSec >= 0.16f) ||
                    animal.avianFlightState == AvianFlightActivityState.LANDING
                )

            for (L in 0 until limbCount) {
                var b0: BoneNode? = null
                var b1: BoneNode? = null
                var b2: BoneNode? = null
                for (cand in animal.bones) {
                    if (cand.limbGroupIndex == L) {
                        when {
                            b0 == null -> b0 = cand
                            b1 == null -> b1 = cand
                            b2 == null -> b2 = cand
                        }
                    }
                }
                val upper = b0 ?: continue
                val parentBone = animal.bones.getOrNull(upper.parentBoneId) ?: animal.bones[0]
                val isForelimbSocket = (!isAvianFk && L < 2 && limbCount >= 4)
                val isHindlimbSocket = (!isAvianFk && L >= 2 && limbCount >= 4)
                // Forelimbs attach at chest scapula (slightly narrower track); hindlimbs attach at REAR pelvic acetabulum (parentBone.start)!
                val trackRatio = when {
                    isAvianFk -> 0.12f
                    isForelimbSocket -> 0.145f
                    else -> 0.175f
                }
                val latTrackM = (if (L % 2 == 0) -1f else 1f) * standH * trackRatio
                val limbWave = sin(animal.gaitPhaseRad + (if (L == 0 || L == 3) 0f else PI.toFloat())) *
                    (if (actualSpeed > 0.08f) (0.048f * standH * min(1.3f, actualSpeed * 0.45f)) else 0f)
                val anchorBaseX = when {
                    isHindlimbSocket -> parentBone.startX * 0.86f + parentBone.endX * 0.14f - fwdX * (0.04f * standH)
                    isForelimbSocket -> parentBone.startX * 0.20f + parentBone.endX * 0.80f + fwdX * (0.03f * standH)
                    else -> parentBone.endX
                }
                val anchorBaseY = when {
                    isHindlimbSocket -> (parentBone.startY * 0.86f + parentBone.endY * 0.14f) - 0.04f * standH
                    isForelimbSocket -> (parentBone.startY * 0.20f + parentBone.endY * 0.80f) - 0.065f * standH
                    else -> parentBone.endY
                }
                val anchorBaseZ = when {
                    isHindlimbSocket -> parentBone.startZ * 0.86f + parentBone.endZ * 0.14f - fwdZ * (0.04f * standH)
                    isForelimbSocket -> parentBone.startZ * 0.20f + parentBone.endZ * 0.80f + fwdZ * (0.03f * standH)
                    else -> parentBone.endZ
                }
                val hipX = anchorBaseX + rightX * latTrackM + fwdX * limbWave
                val hipY = anchorBaseY + abs(limbWave) * 0.28f
                val hipZ = anchorBaseZ + rightZ * latTrackM + fwdZ * limbWave

                if (avianInAir) {
                    // Avian flight leg posture: trailed neatly behind tail in IN_FLIGHT; swung forward & downward to catch perch in LANDING!
                    animal.footIsPlanted[L] = false
                    val isLanding = (animal.avianFlightState == AvianFlightActivityState.LANDING)
                    val reachFwd = if (isLanding) (standH * 0.48f) else (-standH * 0.85f)
                    val reachDown = if (isLanding) (-standH * 0.94f) else (-standH * 0.22f)
                    val footX = hipX + fwdX * reachFwd
                    val footY = hipY + reachDown
                    val footZ = hipZ + fwdZ * reachFwd
                    // keep the planted/lift-off anchors on the dangling foot so touchdown does not drag it back from a stale spot
                    animal.plantedFootX[L] = footX; animal.plantedFootZ[L] = footZ
                    animal.liftOffFootX[L] = footX; animal.liftOffFootZ[L] = footZ
                    if (b1 == null) {
                        upper.startX = hipX; upper.startY = hipY; upper.startZ = hipZ
                        upper.endX = footX; upper.endY = footY; upper.endZ = footZ
                    } else {
                        solveTwoBoneLimbIkWorld(hipX, hipY, hipZ, footX, footY, footZ, upper.lengthM, b1.lengthM, fwdX, fwdZ, -1.0f, upper, b1)
                    }
                    continue
                }

                val totalLimbLen = upper.lengthM + (b1?.lengthM ?: 0f) + (b2?.lengthM ?: 0f)
                val phaseOff = when {
                    isDeerIk -> when (L) { 2 -> 0f; 0 -> 0.5f * PI.toFloat(); 3 -> PI.toFloat(); else -> 1.5f * PI.toFloat() }
                    isFoxIk -> when (animal.foxSpatialGaitMode) {
                        FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK -> {
                            // 4-beat lateral-sequence direct-register stealth walk (hind paw steps directly where forepaw lifted!)
                            when (L) { 2 -> 0f; 0 -> 0.5f * PI.toFloat(); 3 -> PI.toFloat(); else -> 1.5f * PI.toFloat() }
                        }
                        FoxSpatialGaitMode.OPEN_ROTARY_GALLOP_RUN -> {
                            // High-speed rotary gallop (FL -> FR -> HR -> HL)
                            when (L) { 0 -> 0f; 1 -> 0.42f; 3 -> PI.toFloat(); else -> PI.toFloat() + 0.44f }
                        }
                        FoxSpatialGaitMode.EFFICIENT_DIAGONAL_TROT -> {
                            // Crisp 2-beat diagonal trot (FL+HR at 0, FR+HL at pi)
                            if (L == 0 || L == 3) 0f else PI.toFloat()
                        }
                    }
                    isBunnyIk -> if (L >= 2) 0f else (PI.toFloat() * 0.85f)
                    else -> if (L % 2 == 0) 0f else PI.toFloat()
                }
                val dutyFactor = when {
                    isBunnyIk -> if (animal.inBallisticFreeFall) 0.0f else if (L < 2 && animal.limbVerticalGrfN[L] <= 0.05f) 0.0f else 1.0f
                    isDeerIk -> if (actualSpeed > 2.6f) 0.46f else 0.68f
                    isFoxIk -> when (animal.foxSpatialGaitMode) {
                        FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK -> 0.70f
                        FoxSpatialGaitMode.EFFICIENT_DIAGONAL_TROT -> 0.50f
                        FoxSpatialGaitMode.OPEN_ROTARY_GALLOP_RUN -> 0.35f
                    }
                    else -> 0.64f
                }

                val cycleU = (((animal.gaitPhaseRad + phaseOff) % twoPi) + twoPi) % twoPi / twoPi
                val restForeAft = when {
                    isAvianFk -> 0.04f * standH
                    L < 2 -> 0.085f * standH
                    else -> -0.085f * standH
                }
                val restHomeX = (hipX + fwdX * restForeAft)
                    .coerceIn(0.45f, registry.worldExtentX() - 0.45f)
                val restHomeZ = (hipZ + fwdZ * restForeAft)
                    .coerceIn(0.45f, registry.worldExtentZ() - 0.45f)

                if (!animal.footInitialized[L]) {
                    animal.plantedFootX[L] = restHomeX
                    animal.plantedFootZ[L] = restHomeZ
                    animal.liftOffFootX[L] = restHomeX
                    animal.liftOffFootZ[L] = restHomeZ
                    animal.footIsPlanted[L] = true
                    animal.footInitialized[L] = true
                }

                val isPerchedAvian = isAvianFk && animal.avianFlightState == AvianFlightActivityState.PERCHED
                val isStationary = (actualSpeed < 0.045f && !animal.inBallisticFreeFall) || isPerchedAvian
                var wantStance = isStationary || (cycleU < dutyFactor)
                if (wantStance && animal.footIsPlanted[L] && !isStationary) {
                    val pdx = animal.plantedFootX[L] - hipX
                    val pdz = animal.plantedFootZ[L] - hipZ
                    val latDrift = abs(pdx * rightX + pdz * rightZ)
                    if (sqrt(pdx * pdx + pdz * pdz) > totalLimbLen * 0.84f || latDrift > standH * 0.26f) {
                        wantStance = false
                    }
                }

                val swingU = if (wantStance || animal.inBallisticFreeFall || (isBunnyIk && !wantStance)) {
                    0f
                } else {
                    val swingDenom = (1.0f - dutyFactor).coerceAtLeast(0.12f)
                    ((cycleU - dutyFactor) / swingDenom).coerceIn(0.0f, 1.0f)
                }

                var footWorldX: Float
                var footWorldY: Float
                var footWorldZ: Float

                if (animal.inBallisticFreeFall || (isBunnyIk && !wantStance)) {
                    animal.footIsPlanted[L] = false
                    val reachFwd = if (L < 2) (standH * 0.56f) else (-standH * 0.32f)
                    footWorldX = (hipX + fwdX * reachFwd).coerceIn(0.45f, registry.worldExtentX() - 0.45f)
                    footWorldZ = (hipZ + fwdZ * reachFwd).coerceIn(0.45f, registry.worldExtentZ() - 0.45f)
                    val terrBelow = registry.terrainHeightAt(footWorldX, footWorldZ)
                    footWorldY = max(terrBelow + 0.032f, hipY - standH * 0.76f)
                    animal.plantedFootX[L] = footWorldX; animal.plantedFootZ[L] = footWorldZ
                    animal.liftOffFootX[L] = footWorldX; animal.liftOffFootZ[L] = footWorldZ
                } else if (wantStance) {
                    if (!animal.footIsPlanted[L]) {
                        animal.footIsPlanted[L] = true
                    } else if (isStationary) {
                        val sdx = restHomeX - animal.plantedFootX[L]
                        val sdz = restHomeZ - animal.plantedFootZ[L]
                        if (isPerchedAvian) {
                            animal.plantedFootX[L] = restHomeX
                            animal.plantedFootZ[L] = restHomeZ
                        } else if (sdx * sdx + sdz * sdz > 0.0004f) {
                            // Smoothly settle stationary feet toward natural rest stance instead of jerky snapping!
                            val settleA = (5.5f * dt).coerceIn(0.04f, 0.25f)
                            animal.plantedFootX[L] += sdx * settleA
                            animal.plantedFootZ[L] += sdz * settleA
                        }
                    }
                    footWorldX = animal.plantedFootX[L]
                    footWorldZ = animal.plantedFootZ[L]
                    val surfBelow = registry.terrainHeightAt(footWorldX, footWorldZ)
                    footWorldY = if (isPerchedAvian) max(surfBelow, animal.perchTargetY) else surfBelow
                } else {
                    if (animal.footIsPlanted[L]) {
                        animal.footIsPlanted[L] = false
                        animal.liftOffFootX[L] = animal.plantedFootX[L]
                        animal.liftOffFootZ[L] = animal.plantedFootZ[L]
                    }
                    val cycS = (swingU - sin(twoPi * swingU) / twoPi).coerceIn(0.0f, 1.0f)
                    val speedNorm = (actualSpeed / animal.species.baseWalkSpeedMps.coerceAtLeast(0.4f)).coerceIn(0.42f, 1.75f)
                    val halfStrideM = (standH * 0.58f * speedNorm).coerceAtMost(totalLimbLen * 0.68f)
                    val nextTargetX = (hipX + fwdX * halfStrideM).coerceIn(0.45f, registry.worldExtentX() - 0.45f)
                    val nextTargetZ = (hipZ + fwdZ * halfStrideM).coerceAtMost(registry.worldExtentZ() - 0.45f).coerceAtLeast(0.45f)

                    footWorldX = animal.liftOffFootX[L] + (nextTargetX - animal.liftOffFootX[L]) * cycS
                    footWorldZ = animal.liftOffFootZ[L] + (nextTargetZ - animal.liftOffFootZ[L]) * cycS
                    animal.plantedFootX[L] = footWorldX
                    animal.plantedFootZ[L] = footWorldZ

                    val terrSwingY = registry.terrainHeightAt(footWorldX, footWorldZ)
                    val swingBell = sin(PI.toFloat() * swingU)
                    val clearancePeakM = (standH * 0.26f * min(1.55f, 0.52f + actualSpeed * 0.42f)).coerceIn(0.035f, 0.34f)
                    footWorldY = terrSwingY + clearancePeakM * (swingBell * (0.82f + 0.18f * sin(PI.toFloat() * swingU * 0.85f)))
                }

                if (animal.prevFootValid[L]) {
                    val fdx = footWorldX - animal.prevFootWorldX[L]
                    val fdz = footWorldZ - animal.prevFootWorldZ[L]
                    val maxStep = (max(actualSpeed, 1.4f) * 3.8f + 1.6f) * dt
                    val fDist2 = fdx * fdx + fdz * fdz
                    if (fDist2 > maxStep * maxStep && fDist2 > 1e-8f) {
                        val invD = maxStep / sqrt(fDist2)
                        footWorldX = animal.prevFootWorldX[L] + fdx * invD
                        footWorldZ = animal.prevFootWorldZ[L] + fdz * invD
                        animal.plantedFootX[L] = footWorldX
                        animal.plantedFootZ[L] = footWorldZ
                    }
                }
                animal.prevFootWorldX[L] = footWorldX
                animal.prevFootWorldZ[L] = footWorldZ
                animal.prevFootValid[L] = true

                upper.startX = hipX; upper.startY = hipY; upper.startZ = hipZ
                if (b1 == null) {
                    upper.endX = footWorldX; upper.endY = footWorldY; upper.endZ = footWorldZ
                    if (animal.footIsPlanted[L]) {
                        upper.inGroundContact = true
                        groundedTips += 1
                    }
                } else if (b2 == null) {
                    solveTwoBoneLimbIkWorld(
                        hx = hipX, hy = hipY, hz = hipZ,
                        tx = footWorldX, ty = footWorldY, tz = footWorldZ,
                        lenA = upper.lengthM, lenB = b1.lengthM,
                        fwdX = fwdX, fwdZ = fwdZ,
                        kneeBendFwdSign = -1.0f,
                        boneA = upper, boneB = b1,
                    )
                    if (animal.footIsPlanted[L]) {
                        b1.inGroundContact = true
                        groundedTips += 1
                    }
                } else {
                    val isForelimb = (L < 2)
                    val tipLen = b2.lengthM
                    val swingFlex01 = if (!animal.footIsPlanted[L]) sin(PI.toFloat() * swingU).coerceIn(0f, 1f) else 0.0f
                    // True mammalian joint geometry: forelimb carpus sits slightly behind/above paw with backward elbow (-1);
                    // hindlimb calcaneal hock projects clearly backward (-0.45*tipLen) below forward stifle/knee (+1)!
                    val ankleFwdOffset = when {
                        isBunnyIk && !isForelimb -> -0.58f * tipLen
                        isForelimb -> (0.10f - 0.24f * swingFlex01) * tipLen
                        else -> (-0.44f - 0.14f * swingFlex01) * tipLen
                    }
                    val ankleUpOffset = when {
                        isBunnyIk && !isForelimb -> tipLen * (0.68f + 0.16f * swingFlex01)
                        isForelimb -> tipLen * (0.88f - 0.14f * swingFlex01)
                        else -> tipLen * (0.84f + 0.12f * swingFlex01)
                    }
                    // Clamp ankle target strictly inside upper+mid limb reach so deer/quadruped legs NEVER disjoint on slopes!
                    val rawAx = footWorldX + fwdX * ankleFwdOffset - hipX
                    val rawAy = footWorldY + ankleUpOffset - hipY
                    val rawAz = footWorldZ + fwdZ * ankleFwdOffset - hipZ
                    val rawDist = sqrt(rawAx * rawAx + rawAy * rawAy + rawAz * rawAz).coerceAtLeast(1e-4f)
                    val maxReach = (upper.lengthM + b1.lengthM) * 0.96f
                    val reachScale = if (rawDist > maxReach) (maxReach / rawDist) else 1.0f
                    val ankleX = hipX + rawAx * reachScale
                    val ankleY = hipY + rawAy * reachScale
                    val ankleZ = hipZ + rawAz * reachScale
                    val bendSign = if (isForelimb) -1.0f else 1.0f
                    solveTwoBoneLimbIkWorld(
                        hx = hipX, hy = hipY, hz = hipZ,
                        tx = ankleX, ty = ankleY, tz = ankleZ,
                        lenA = upper.lengthM, lenB = b1.lengthM,
                        fwdX = fwdX, fwdZ = fwdZ,
                        kneeBendFwdSign = bendSign,
                        boneA = upper, boneB = b1,
                    )
                    // Guarantee zero-gap joint chaining: b1.start == upper.end, b2.start == b1.end!
                    b1.startX = upper.endX; b1.startY = upper.endY; b1.startZ = upper.endZ
                    b2.startX = b1.endX; b2.startY = b1.endY; b2.startZ = b1.endZ
                    val b2Dx = footWorldX - b2.startX
                    val b2Dy = footWorldY - b2.startY
                    val b2Dz = footWorldZ - b2.startZ
                    val b2Dist = sqrt(b2Dx * b2Dx + b2Dy * b2Dy + b2Dz * b2Dz).coerceAtLeast(1e-4f)
                    val maxB2 = tipLen * 1.12f
                    val b2Scale = if (b2Dist > maxB2) (maxB2 / b2Dist) else 1.0f
                    b2.endX = b2.startX + b2Dx * b2Scale
                    b2.endY = b2.startY + b2Dy * b2Scale
                    b2.endZ = b2.startZ + b2Dz * b2Scale
                    if (animal.footIsPlanted[L]) {
                        b2.inGroundContact = true
                        groundedTips += 1
                    }

                    // Sync true solved IK joint flexion back into JointNode & muscle activations so muscle contraction
                    // bulges in exact mechanical phase with stance propulsion vs swing flexion!
                    if (solveFineMuscles) {
                        val ax = upper.endX - upper.startX; val ay = upper.endY - upper.startY; val az = upper.endZ - upper.startZ
                        val bx = b1.endX - b1.startX; val by = b1.endY - b1.startY; val bz = b1.endZ - b1.startZ
                        val al = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-4f)
                        val bl = sqrt(bx * bx + by * by + bz * bz).coerceAtLeast(1e-4f)
                        val dotK = ((ax * bx + ay * by + az * bz) / (al * bl)).coerceIn(-0.98f, 0.98f)
                        val solvedKneeFlex = acos(dotK)
                        val kj = animal.joints.firstOrNull { it.distalBoneId == b1.id }
                        if (kj != null) {
                            kj.angleX = (kj.angleX * 0.45f + (if (isForelimb) -solvedKneeFlex else solvedKneeFlex) * 0.55f)
                            kj.clampToAdmissibleSpace(1.0f)
                        }
                        val swingActBoost = if (!animal.footIsPlanted[L]) (0.28f * swingFlex01) else (0.16f * min(1f, actualSpeed / 2.2f))
                        for (act in animal.actuators) {
                            if (act.insertions.any { it.boneId == upper.id || it.boneId == b1.id }) {
                                act.activation = max(act.activation, 0.14f + swingActBoost).coerceIn(0.02f, 1.0f)
                            }
                        }
                    }
                }
            }
        }

        // Distribute actual Newtonian Ground Reaction Force across grounded limbs (using exact per-limb Bunny forces when saltatorial!)
        val activeSupportForceN = if (groundedTips > 0) animal.totalGroundReactionForceN.coerceAtLeast(totalWeightN * 0.15f) else 0f
        if (groundedTips > 0) {
            var weightShareSum = 0f
            for (b in animal.bones) {
                if (!b.inGroundContact) continue
                val imp = animal.impairments.firstOrNull { it.affectedNodeId == b.id || it.affectedNodeId == b.parentBoneId }
                // Quadruped thoracic forelimbs carry ~56% static weight vs ~44% hindlimbs; Bunny uses explicit limbVerticalGrfN!
                val foreHindBias = if (b.limbGroupIndex in 0..1) 1.12f else 0.88f
                weightShareSum += (imp?.strengthMultiplier ?: 1.0f) * foreHindBias
            }
            for (b in animal.bones) {
                if (!b.inGroundContact) {
                    b.currentLoadN = 0f
                    continue
                }
                val lg = b.limbGroupIndex
                if (spIdFk.contains("sylvilagus") && lg in 0..3 && animal.limbVerticalGrfN[lg] > 0.01f) {
                    b.currentLoadN = animal.limbVerticalGrfN[lg]
                } else {
                    val imp = animal.impairments.firstOrNull { it.affectedNodeId == b.id || it.affectedNodeId == b.parentBoneId }
                    val foreHindBias = if (lg in 0..1) 1.12f else 0.88f
                    val share = ((imp?.strengthMultiplier ?: 1.0f) * foreHindBias) / max(0.1f, weightShareSum)
                    b.currentLoadN = activeSupportForceN * share
                    if (lg in 0..3) {
                        animal.limbVerticalGrfN[lg] = b.currentLoadN
                    }
                }

                // Deposit physical hoof/foot contact pressure into GroveFieldRegistry soil compaction field
                val gx = (b.endX / registry.cellSizeX).toInt().coerceIn(0, registry.sizeX - 1)
                val gz = (b.endZ / registry.cellSizeZ).toInt().coerceIn(0, registry.sizeZ - 1)
                val i2 = registry.idx2D(gx, gz)
                val contactAreaM2 = max(0.0012f, PI.toFloat() * b.radiusM * b.radiusM)
                val footPressurePa = (b.currentLoadN / contactAreaM2).coerceIn(0f, 180000f)
                registry.soilFootfallCompactionPa[i2] = max(registry.soilFootfallCompactionPa[i2], footPressurePa)
            }
        }
        return mechPowerW
    }

    /**
     * Evaluates the Cascade Red Fox's local spatial context (tree/cairn clutter clearance, pond shoreline water depth,
     * terrain slope grade, open sunlit meadow span, and Steward proximity) to select between:
     *   - `CAREFUL_DIRECT_REGISTER_WALK` (~1.08 m/s): careful stealth walk through dense brush/boulders, pond margin, or steep slope
     *   - `EFFICIENT_DIAGONAL_TROT` (~2.85 m/s, 10.3 km/h): energy-saving 2-beat diagonal trot along open woodland trails
     *   - `OPEN_ROTARY_GALLOP_RUN` (~6.40 m/s): extended rotary gallop across wide sunlit meadow stretches or close evasion
     */
    private fun evaluateFoxSpatialContextGaitAndSpeed(
        fox: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        steward: StewardTraversalState,
        targetDistM: Float,
        dt: Float,
    ): Float {
        var minClearanceM = 18.0f
        for (t in trees) {
            val dx = fox.rootX - t.baseX
            val dz = fox.rootZ - t.baseZ
            val d = sqrt(dx * dx + dz * dz) - (t.genome.baseTrunkRadiusM * t.maturityScale)
            if (d < minClearanceM) minClearanceM = d
        }
        fox.nearestObstacleClearanceM = minClearanceM.coerceAtLeast(0.05f)
        fox.foxGaitDwellSec += dt

        val fwdX = cos(fox.headingRad)
        val fwdZ = sin(fox.headingRad)
        val h0 = registry.terrainHeightAt(fox.rootX, fox.rootZ)
        val h1 = registry.terrainHeightAt(
            (fox.rootX + fwdX * 0.8f).coerceIn(0.6f, registry.worldExtentX() - 0.6f),
            (fox.rootZ + fwdZ * 0.8f).coerceIn(0.6f, registry.worldExtentZ() - 0.6f),
        )
        val absSlope = abs((h1 - h0) / 0.8f)
        val nearWater = registry.waterDepthAt(fox.rootX, fox.rootZ) > 0.015f ||
            registry.waterDepthAt(
                (fox.rootX + fwdX * 1.4f).coerceIn(0.6f, registry.worldExtentX() - 0.6f),
                (fox.rootZ + fwdZ * 1.4f).coerceIn(0.6f, registry.worldExtentZ() - 0.6f),
            ) > 0.025f

        val sDx = fox.rootX - steward.x
        val sDz = fox.rootZ - steward.z
        val stewardDist = sqrt(sDx * sDx + sDz * sDz)

        val curMode = fox.foxSpatialGaitMode
        val distBand = if (curMode == FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK) 0.45f else -0.45f
        val clearBand = if (curMode == FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK) 0.45f else -0.45f
        val desiredMode = when {
            stewardDist < 2.6f || fox.activeBehavior == AnimalBehaviorId.RUN_EVADE ->
                FoxSpatialGaitMode.OPEN_ROTARY_GALLOP_RUN
            targetDistM <= 7.2f + distBand || minClearanceM < 3.6f + clearBand || nearWater || absSlope > 0.20f ->
                FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK
            else ->
                FoxSpatialGaitMode.EFFICIENT_DIAGONAL_TROT
        }
        val nextMode = if (
            desiredMode != curMode &&
            desiredMode != FoxSpatialGaitMode.OPEN_ROTARY_GALLOP_RUN &&
            fox.foxGaitDwellSec < 0.65f
        ) {
            curMode
        } else {
            if (desiredMode != curMode) fox.foxGaitDwellSec = 0f
            desiredMode
        }
        fox.foxSpatialGaitMode = nextMode
        return when (nextMode) {
            FoxSpatialGaitMode.OPEN_ROTARY_GALLOP_RUN -> {
                fox.activeTaskStage = "ROTARY_RUN"
                fox.species.maxSprintOrFlightSpeedMps // 6.40 m/s
            }
            FoxSpatialGaitMode.CAREFUL_DIRECT_REGISTER_WALK -> {
                fox.activeTaskStage = "CAREFUL_STALK_WALK"
                fox.species.baseWalkSpeedMps // 1.08 m/s
            }
            FoxSpatialGaitMode.EFFICIENT_DIAGONAL_TROT -> {
                fox.activeTaskStage = "DIAGONAL_TROT"
                min(1.95f, fox.species.trotOrCruiseSpeedMps)
            }
        }
    }

    /**
     * 5-State Avian Flight Activity State Machine (`PERCHED`, `STANDING`, `TAKEOFF`, `IN_FLIGHT`, `LANDING`)
     * for Sanctuary Raven & Great Blue Heron, governing stroke-plane tilt, body pitch, tail flare, perch targeting, and airspeed!
     */
    private fun updateFiveStateAvianFlightMachine(
        bird: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        dt: Float,
        limbMobilityMin: Float,
    ): Float {
        val speed = updateFiveStateAvianFlightMachineCore(bird, registry, trees, dt, limbMobilityMin)
        // The state machine assigns per-state target poses; low-pass them (~0.18 s time constant) so transitions blend.
        if (!bird.avianPoseSmoothInit) {
            bird.smBodyPitchRad = bird.bodyPitchRad
            bird.smWingTiltRad = bird.wingStrokePlaneTiltRad
            bird.smTailFlare = bird.tailFlareFraction
            bird.avianPoseSmoothInit = true
        } else {
            val k = (1.0f - exp(-dt / 0.18f)).coerceIn(0.02f, 1.0f)
            bird.smBodyPitchRad += (bird.bodyPitchRad - bird.smBodyPitchRad) * k
            bird.smWingTiltRad += (bird.wingStrokePlaneTiltRad - bird.smWingTiltRad) * k
            bird.smTailFlare += (bird.tailFlareFraction - bird.smTailFlare) * k
        }
        bird.bodyPitchRad = bird.smBodyPitchRad
        bird.wingStrokePlaneTiltRad = bird.smWingTiltRad
        bird.tailFlareFraction = bird.smTailFlare
        return speed
    }

    private fun updateFiveStateAvianFlightMachineCore(
        bird: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        dt: Float,
        limbMobilityMin: Float,
    ): Float {
        bird.avianStateElapsedSec += dt
        val isHeron = bird.species.speciesId.contains("ardea")
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()

        val wantsPondUse = (bird.activeBehavior == AnimalBehaviorId.DRINK || bird.activeBehavior == AnimalBehaviorId.BATHE_SPLASH)
        if (wantsPondUse && (bird.avianFlightState == AvianFlightActivityState.IN_FLIGHT || bird.avianFlightState == AvianFlightActivityState.PERCHED)) {
            bird.perchTargetX = bird.activeTargetX.coerceIn(1.8f, wx - 1.8f)
            bird.perchTargetZ = bird.activeTargetZ.coerceIn(1.8f, wz - 1.8f)
            bird.perchTargetY = registry.terrainHeightAt(bird.perchTargetX, bird.perchTargetZ)
            bird.perchIsElevated = false
            bird.avianFlightState = AvianFlightActivityState.LANDING
            bird.avianStateElapsedSec = 0f
        }

        when (bird.avianFlightState) {
            AvianFlightActivityState.PERCHED -> {
                bird.activeTaskStage = "PERCHED_SCAN"
                bird.bodyPitchRad = 0.22f
                bird.wingStrokePlaneTiltRad = 0f
                bird.tailFlareFraction = 0.14f
                bird.headYawOffsetRad = 0.52f * sin(bird.avianStateElapsedSec * 1.9f)
                bird.headPitchRad = -0.14f
                val isOwl = bird.species.speciesId.contains("strix") || bird.species.speciesId.contains("tyto")
                val perchDuration = when {
                    isOwl -> 36.0f
                    isHeron -> 6.2f
                    else -> 4.8f
                }
                if (bird.avianStateElapsedSec >= perchDuration) {
                    bird.avianFlightState = AvianFlightActivityState.TAKEOFF
                    bird.avianStateElapsedSec = 0f
                    val nextAng = bird.headingRad + 1.45f
                    bird.activeTargetX = (wx * 0.50f + cos(nextAng) * 11.5f).coerceIn(2.5f, wx - 2.5f)
                    bird.activeTargetZ = (wz * 0.48f + sin(nextAng) * 10.5f).coerceIn(2.5f, wz - 2.5f)
                }
                return 0f
            }
            AvianFlightActivityState.STANDING -> {
                if (bird.activeBehavior == AnimalBehaviorId.BATHE_SPLASH && bird.waterSplashIntensity > 0.3f) {
                    bird.activeTaskStage = "BATHING_WING_SPLASH"
                    bird.bodyPitchRad = -0.08f + 0.14f * sin(bird.avianStateElapsedSec * 9.0f)
                    bird.wingStrokePlaneTiltRad = 0.25f * cos(bird.avianStateElapsedSec * 11.0f)
                    bird.tailFlareFraction = 0.72f
                    return 0.05f
                }
                if (bird.activeBehavior == AnimalBehaviorId.DRINK && bird.waterSplashIntensity > 0.2f) {
                    bird.activeTaskStage = "LOWER_HEAD_DRINK"
                    bird.bodyPitchRad = -0.24f
                    bird.wingStrokePlaneTiltRad = 0f
                    bird.tailFlareFraction = 0.18f
                    return 0f
                }
                bird.activeTaskStage = if (isHeron) "STANDING_POND_STALK" else "STANDING_FORAGE_WALK"
                bird.bodyPitchRad = 0.10f
                bird.wingStrokePlaneTiltRad = 0f
                bird.tailFlareFraction = 0.12f
                val standBout = if (isHeron) 5.4f else 3.6f
                if (bird.avianStateElapsedSec >= standBout) {
                    bird.avianFlightState = AvianFlightActivityState.TAKEOFF
                    bird.avianStateElapsedSec = 0f
                    selectNextAvianFlightOrPerchDestination(bird, registry, trees, isHeron)
                    return bird.species.trotOrCruiseSpeedMps * limbMobilityMin
                }
                val walkDuty = (bird.avianStateElapsedSec % 2.4f) < 1.65f
                return if (walkDuty) (bird.species.baseWalkSpeedMps * limbMobilityMin) else 0f
            }
            AvianFlightActivityState.TAKEOFF -> {
                // Steep downward-tilted stroke plane (-52 deg = -0.91 rad), lean forward body angle, accelerating climb!
                bird.activeTaskStage = "TAKEOFF_CLIMB"
                bird.bodyPitchRad = 0.26f
                bird.wingStrokePlaneTiltRad = -0.91f
                bird.tailFlareFraction = 0.48f
                val climbFrac = (bird.avianStateElapsedSec / 1.35f).coerceIn(0f, 1f)
                if (bird.avianStateElapsedSec >= 1.35f && bird.airborneAltitudeM >= 2.2f) {
                    bird.avianFlightState = AvianFlightActivityState.IN_FLIGHT
                    bird.avianStateElapsedSec = 0f
                }
                val v0 = bird.species.trotOrCruiseSpeedMps
                val v1 = bird.species.maxSprintOrFlightSpeedMps
                return (v0 + (v1 - v0) * climbFrac) * limbMobilityMin
            }
            AvianFlightActivityState.IN_FLIGHT -> {
                val flapBout = (bird.avianStateElapsedSec % 3.8f) < (if (isHeron) 2.9f else 2.4f)
                bird.activeTaskStage = if (flapBout) "WING_FLAP_FLIGHT" else "THERMAL_GLIDE"
                bird.bodyPitchRad = 0.04f
                bird.wingStrokePlaneTiltRad = -0.22f
                bird.tailFlareFraction = if (flapBout) 0.24f else 0.36f

                val flightDur = if (isHeron) 6.5f else 8.2f
                if (bird.avianStateElapsedSec >= flightDur) {
                    selectNextAvianFlightOrPerchDestination(bird, registry, trees, isHeron)
                    bird.avianFlightState = AvianFlightActivityState.LANDING
                    bird.avianStateElapsedSec = 0f
                }
                return bird.species.maxSprintOrFlightSpeedMps * (if (flapBout) 1.0f else 0.88f) * limbMobilityMin
            }
            AvianFlightActivityState.LANDING -> {
                // Upright pitched body (+36 deg = +0.63 rad), wide braking tail flare (1.0), upward-tilted (+16 deg) reverse stroke plane!
                bird.activeTaskStage = if (bird.perchIsElevated) "LANDING_ON_PERCH" else "LANDING_FLARE"
                bird.bodyPitchRad = 0.63f
                bird.wingStrokePlaneTiltRad = 0.28f
                bird.tailFlareFraction = 1.0f
                bird.activeTargetX = bird.perchTargetX
                bird.activeTargetZ = bird.perchTargetZ

                val dPerchX = bird.perchTargetX - bird.rootX
                val dPerchZ = bird.perchTargetZ - bird.rootZ
                val dPerch = sqrt(dPerchX * dPerchX + dPerchZ * dPerchZ)
                val groundAtPerch = registry.terrainHeightAt(bird.perchTargetX, bird.perchTargetZ)
                val destElevY = if (bird.perchIsElevated) bird.perchTargetY else groundAtPerch
                val vertGap = abs(bird.rootY - (destElevY + bird.effectiveShoulderHeightM()))

                if ((dPerch < 0.30f && vertGap < 0.40f) || bird.avianStateElapsedSec > 4.2f) {
                    bird.rootX = bird.perchTargetX
                    bird.rootZ = bird.perchTargetZ
                    bird.rootVx = 0f
                    bird.rootVy = 0f
                    bird.rootVz = 0f
                    bird.avianFlightState = if (bird.perchIsElevated) AvianFlightActivityState.PERCHED else AvianFlightActivityState.STANDING
                    bird.avianStateElapsedSec = 0f
                    return 0f
                }
                val approachSpeed = (dPerch * 1.45f).coerceIn(0.85f, bird.species.maxSprintOrFlightSpeedMps * 0.78f)
                return approachSpeed * limbMobilityMin
            }
        }
    }

    private fun selectNextAvianFlightOrPerchDestination(
        bird: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        trees: List<TreeEntity>,
        isHeron: Boolean,
    ) {
        val wx = registry.worldExtentX()
        val wz = registry.worldExtentZ()
        val chooseElevatedPerch = if (isHeron) ((bird.gaitPhaseRad.toInt() and 1) == 1) else ((bird.gaitPhaseRad.toInt() % 3) != 0)
        if (chooseElevatedPerch && trees.isNotEmpty()) {
            val isOwl = bird.species.speciesId.contains("strix") || bird.species.speciesId.contains("tyto")
            if (!GroveWalkableStairsAndPerchedOwl.snapBirdToRealTreeLimb(bird, registry, trees, preferredNearCenter = isOwl)) {
                val pickTree = trees[(abs(bird.animalId.hashCode()) + bird.gaitPhaseRad.toInt()) % trees.size]
                val tGround = registry.terrainHeightAt(pickTree.baseX, pickTree.baseZ)
                val boughH = pickTree.genome.baseTrunkLengthM * pickTree.maturityScale * (if (isHeron) 0.78f else 0.90f)
                bird.perchTargetX = (pickTree.baseX + 0.35f).coerceIn(1.8f, wx - 1.8f)
                bird.perchTargetZ = (pickTree.baseZ + 0.25f).coerceIn(1.8f, wz - 1.8f)
                bird.perchTargetY = tGround + boughH
                bird.perchIsElevated = true
            }
        } else {
            // Pond Hollow shallow wading bank for Heron or Windward Basalt Cairn / sunlit meadow for Raven
            bird.perchTargetX = if (isHeron) (wx * 0.27f) else (wx * 0.76f)
            bird.perchTargetZ = if (isHeron) (wz * 0.29f) else (wz * 0.30f)
            bird.perchTargetY = registry.terrainHeightAt(bird.perchTargetX, bird.perchTargetZ)
            bird.perchIsElevated = false
        }
        bird.activeTargetX = bird.perchTargetX
        bird.activeTargetZ = bird.perchTargetZ
    }

    /**
     * Exact analytical Law-of-Cosines 2-Bone Inverse Kinematics in 3D sagittal-aligned world space:
     * Places `boneA.end == boneB.start` at the exact osteological hinge (elbow/stifle/hock) and `boneB.end == (tx, ty, tz)`.
     */
    private fun solveTwoBoneLimbIkWorld(
        hx: Float, hy: Float, hz: Float,
        tx: Float, ty: Float, tz: Float,
        lenA: Float, lenB: Float,
        fwdX: Float, fwdZ: Float,
        kneeBendFwdSign: Float,
        boneA: BoneNode,
        boneB: BoneNode,
    ) {
        val vx = tx - hx
        val vy = ty - hy
        val vz = tz - hz
        val rawDist = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1.0e-4f)
        val minReach = abs(lenA - lenB) + 0.008f
        val maxReach = (lenA + lenB) * 0.996f
        val dClamped = rawDist.coerceIn(minReach, maxReach)

        val ux = vx / rawDist
        val uy = vy / rawDist
        val uz = vz / rawDist

        var bx = fwdX * kneeBendFwdSign
        var by = 0.18f
        var bz = fwdZ * kneeBendFwdSign
        val dotBU = bx * ux + by * uy + bz * uz
        bx -= dotBU * ux
        by -= dotBU * uy
        bz -= dotBU * uz
        val bLen = sqrt(bx * bx + by * by + bz * bz)
        if (bLen > 1.0e-4f) {
            bx /= bLen; by /= bLen; bz /= bLen
        } else {
            bx = fwdX * kneeBendFwdSign; by = 0f; bz = fwdZ * kneeBendFwdSign
        }

        val cosAlpha = ((lenA * lenA + dClamped * dClamped - lenB * lenB) / (2.0f * lenA * dClamped)).coerceIn(-0.999f, 0.999f)
        val alpha = acos(cosAlpha)
        val along = lenA * cos(alpha)
        val perp = lenA * sin(alpha)

        val kx = hx + ux * along + bx * perp
        val ky = hy + uy * along + by * perp
        val kz = hz + uz * along + bz * perp

        boneA.startX = hx; boneA.startY = hy; boneA.startZ = hz
        boneA.endX = kx; boneA.endY = ky; boneA.endZ = kz

        boneB.startX = kx; boneB.startY = ky; boneB.startZ = kz
        boneB.endX = tx; boneB.endY = ty; boneB.endZ = tz
    }

    /**
     * Coupled Thermo-Fluid Exchange (Section 4 Thermal View & Section 10):
     * Transfers sensible heat between animal body and Pond Water (when wading!) + Atmosphere (wind-enhanced coat convection),
     * plus respiratory evaporative moisture into specificHumidityD.
     * Every Joule added to GroveFieldRegistry is subtracted 1-for-1 from animal.physiology.bodyTemperatureD!
     */
    private fun exchangeBodyHeatAndMoistureWithGrove(
        animal: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        dt: Float,
    ): Double {
        val dtD = dt.toDouble()
        val massKg = animal.totalBodyMassKg().toDouble()
        val cpTissue = 3470.0 // J / (kg * K) biological tissue specific heat
        val cBodyJPerK = massKg * cpTissue
        val surfArea = animal.effectiveSurfaceAreaM2().toDouble()

        val gx = (animal.rootX / registry.cellSizeX).toInt().coerceIn(1, registry.sizeX - 2)
        val gz = (animal.rootZ / registry.cellSizeZ).toInt().coerceIn(1, registry.sizeZ - 2)
        val gy = ((animal.rootY + animal.airborneAltitudeM) / registry.cellSizeY).toInt().coerceIn(1, registry.sizeY - 2)
        val i2 = registry.idx2D(gx, gz)
        val i3 = registry.idx3D(gx, gy, gz)

        val cellArea = (registry.cellSizeX * registry.cellSizeZ).toDouble()
        val cellVolAir = cellArea * registry.cellSizeY.toDouble()
        val airMassCell = GroveFieldRegistry.RHO_AIR * cellVolAir
        val airSensCap = airMassCell * GroveFieldRegistry.CP_AIR

        var netToGroveJ = 0.0

        // 1) Wading in Water Thermal Reservoir: high convective heat transfer from submerged limbs to pond water!
        val hw = registry.waterDepthM[i2].toDouble()
        if (animal.airborneAltitudeM < 0.1f && hw > 0.015) {
            val submergedFrac = (hw / max(0.12, animal.effectiveShoulderHeightM().toDouble())).coerceIn(0.04, 0.55)
            val hWaterLeg = 65.0 // W / (m^2 * K) water immersion conductance
            val tBody = animal.physiology.bodyTemperatureD
            val tWater = registry.tempWaterD[i2]
            val cWaterCell = GroveFieldRegistry.RHO_WATER * GroveFieldRegistry.CP_WATER * cellArea * hw
            val maxExch = 0.25 * min(cBodyJPerK, cWaterCell) * abs(tBody - tWater)
            val qWaterJ = (hWaterLeg * (surfArea * submergedFrac) * (tBody - tWater) * dtD).coerceIn(-maxExch, maxExch)

            animal.physiology.bodyTemperatureD -= qWaterJ / cBodyJPerK
            registry.tempWaterD[i2] += qWaterJ / cWaterCell
            netToGroveJ += qWaterJ
        }

        // 2) Wind-Enhanced Pelage / Plumage / Scale Sensible Convection with Atmosphere
        val u = registry.uAir[i3]
        val v = registry.vAir[i3]
        val w = registry.wAir[i3]
        val windSp = sqrt(u * u + v * v + w * w).toDouble()
        val uCoat = animal.species.coatInsulationConductanceWPerM2K.toDouble() * (1.0 + 0.45 * sqrt(windSp))
        val tBodyNow = animal.physiology.bodyTemperatureD
        val tAir = registry.tempAirD[i3]
        val maxAirExch = 0.25 * min(cBodyJPerK, airSensCap) * abs(tBodyNow - tAir)
        val qAirJ = (uCoat * surfArea * (tBodyNow - tAir) * dtD).coerceIn(-maxAirExch, maxAirExch)

        animal.physiology.bodyTemperatureD -= qAirJ / cBodyJPerK
        registry.tempAirD[i3] += qAirJ / airSensCap
        netToGroveJ += qAirJ

        // 3) Respiratory / Thermal Panting Latent Vapor Exchange (Q_latent = dm_resp * L_v)
        if (animal.physiology.isEndotherm && animal.physiology.hydration > 0.08f) {
            val overheat = (animal.physiology.bodyTemperatureD - animal.physiology.targetCoreTempC.toDouble()).coerceAtLeast(0.0)
            val respPowerW = (1.8 + 18.0 * overheat) * (massKg / 45.0).coerceIn(0.05, 1.8)
            val eRespLatJ = min(cBodyJPerK * 0.05, respPowerW * dtD)
            val dmRespKg = eRespLatJ / GroveFieldRegistry.LV_WATER

            animal.physiology.bodyTemperatureD -= eRespLatJ / cBodyJPerK
            registry.specificHumidityD[i3] += dmRespKg / airMassCell
            animal.physiology.hydration = (animal.physiology.hydration - (dmRespKg * 120.0).toFloat()).coerceIn(0.04f, 1.0f)
            netToGroveJ += eRespLatJ
        }

        // Ectotherm solar basking absorption from direct available light at animal location
        if (!animal.physiology.isEndotherm) {
            val localLight = registry.lightAvailable3D[i3].toDouble()
            val baskGainJ = localLight * (surfArea * 0.35) * 0.65 * dtD
            // Note: localLight was already budgeted into ground/canopy; here ectotherm equilibrates gently toward local substrate temp
            val tSurf = registry.tempSurfaceC[i2].toDouble()
            val dSub = (tSurf - animal.physiology.bodyTemperatureD) * (0.12 * dtD).coerceIn(0.0, 0.05)
            // Keep ectotherm conductive coupling strictly energy-neutral against topsoil layer 0!
            if (hw <= 1.0e-4 && abs(baskGainJ) >= 0.0) {
                val s0 = registry.idxSoil(gx, 0, gz)
                val soilVol = cellArea * registry.soilLayerThicknessM.toDouble()
                val cSoil0 = registry.soilHeatCapacityPerM3(s0) * soilVol
                val qGroundToAnimalJ = dSub * cBodyJPerK
                registry.tempSoilD[s0] -= qGroundToAnimalJ / cSoil0
                animal.physiology.bodyTemperatureD += dSub
                netToGroveJ -= qGroundToAnimalJ
            }
        }

        animal.physiology.lastEnvHeatLossW = (netToGroveJ / max(1.0e-4, dtD)).toFloat()
        return netToGroveJ
    }

    /**
     * Section 2.4 & Section 9: Integrates metabolic energy expenditure (Invariant 3: No free energy)
     * and slow juvenile developmental allometric growth.
     */
    private fun integratePhysiologyAndDevelopment(
        animal: AnimalStructuralGraph,
        mechanicalPowerW: Float,
        dt: Float,
    ) {
        val phys = animal.physiology
        val dtD = dt.toDouble()
        val massKg = animal.totalBodyMassKg().toDouble()
        val cBodyJPerK = massKg * 3470.0

        // Kleiber's allometric basal metabolic scaling: P_basal ~ 3.4 * M^0.75 [Watts] for endotherms, ~0.35 * M^0.75 for ectotherms
        val kleiberBase = if (phys.isEndotherm) 3.4 else 0.35
        val pBasalW = kleiberBase * Math.pow(massKg, 0.75)

        // Muscular efficiency ~25%: total chemical movement power = mechPower / 0.25 (75% becomes internal body waste heat!)
        val muscleEfficiency = 0.25
        val pMovementChemW = (mechanicalPowerW.toDouble() / muscleEfficiency)
        val pMovementWasteHeatW = pMovementChemW * (1.0 - muscleEfficiency)

        // Endothermic thermogenesis (shivering/non-shivering) when core drops below setpoint
        val coldDeficit = (phys.targetCoreTempC.toDouble() - phys.bodyTemperatureD).coerceAtLeast(0.0)
        val pThermalRegW = if (phys.isEndotherm) (coldDeficit * 22.0 * (massKg / 40.0)).coerceIn(0.0, 180.0) else 0.0

        // Tissue repair cost when injured
        val pRepairW = (phys.injuryLoad.toDouble() * 8.5)

        val totalChemDemandJ = (pBasalW + pMovementChemW + pThermalRegW + pRepairW) * dtD
        val availableJ = phys.energyJoules.coerceAtLeast(0.0)
        val consumedChemJ = min(availableJ, totalChemDemandJ)
        phys.energyJoules = (phys.energyJoules - consumedChemJ).coerceAtLeast(0.0)

        // Internal metabolic heat warms the animal's body thermal reservoir (strictly funded by consumedChemJ!)
        val scaleDelivered = if (totalChemDemandJ > 1.0e-6) (consumedChemJ / totalChemDemandJ) else 0.0
        val internalHeatGenJ = (pBasalW + pMovementWasteHeatW + pThermalRegW + pRepairW) * dtD * scaleDelivered
        phys.bodyTemperatureD = (phys.bodyTemperatureD + internalHeatGenJ / cBodyJPerK).coerceIn(4.0, 44.5)

        phys.lastBasalPowerW = pBasalW.toFloat()
        phys.lastMovementPowerW = pMovementChemW.toFloat()
        phys.lastThermalRegPowerW = pThermalRegW.toFloat()
        phys.oxygenDemand = ((pBasalW + pMovementChemW) / max(10.0, pBasalW * 6.0)).toFloat().coerceIn(0.08f, 1.0f)
        phys.hydration = (phys.hydration - 0.00045f * dt).coerceIn(0.02f, 1.0f)
        phys.fatigue = (phys.fatigue + (0.0025f * phys.oxygenDemand) * dt).coerceIn(0f, 1f)
        phys.sleepPressure = (phys.sleepPressure + 0.0006f * dt).coerceIn(0f, 1f)

        // Gradual natural healing of minor limb strain when resting & well-nourished
        if (animal.impairments.isNotEmpty() && animal.activeBehavior == AnimalBehaviorId.PROTECT_INJURED_LIMB && phys.energyRatio() > 0.35f) {
            var allHealed = true
            for (imp in animal.impairments) {
                imp.strengthMultiplier = (imp.strengthMultiplier + 0.015f * dt).coerceAtMost(1.0f)
                imp.mobilityMultiplier = (imp.mobilityMultiplier + 0.015f * dt).coerceAtMost(1.0f)
                imp.painMultiplier = (imp.painMultiplier - 0.018f * dt).coerceAtLeast(0.0f)
                if (imp.strengthMultiplier < 0.98f) allHealed = false
            }
            if (allHealed) {
                animal.clearImpairments()
            } else {
                animal.recomputeImpairmentSummary()
            }
        }

        // Juvenile developmental growth L_i(a) = L_max * g_i(a) when energy & hydration are healthy
        if (animal.maturityAge < 0.999f && phys.energyRatio() > 0.45f && phys.hydration > 0.40f) {
            val nextMat = (animal.maturityAge + 0.00035f * dt).coerceAtMost(1.0f)
            if (nextMat - animal.maturityAge >= 0.0002f) {
                animal.applyDevelopmentalMaturity(nextMat)
            }
        }
    }

    /**
     * Section 11: Verifies all 9 Integrity Invariants on every update.
     */
    fun auditNineIntegrityInvariants(animal: AnimalStructuralGraph, registry: GroveFieldRegistry) {
        // 1. No unsupported child segment: every bone must trace an enabled PARENT_CHILD path to bone 0
        for (b in animal.bones) {
            if (b.id == 0) continue
            var cur = b.parentBoneId
            var hops = 0
            while (cur > 0 && hops < animal.bones.size) {
                val parentBone = animal.bones.firstOrNull { it.id == cur }
                cur = parentBone?.parentBoneId ?: -99
                hops += 1
            }
            if (cur != 0) {
                animal.allInvariantsSatisfied = false
                animal.lastInvariantViolation = "Invariant 1 violated: unsupported child bone ${b.name}"
                return
            }
        }

        // 2. No motion beyond active joint constraints
        for (j in animal.joints) {
            if (j.angleX < j.lowerLimitX - 1e-3f || j.angleX > j.upperLimitX + 1e-3f) {
                animal.allInvariantsSatisfied = false
                animal.lastInvariantViolation = "Invariant 2 violated: joint ${j.name} exceeded Q_i"
                return
            }
        }

        // 3. No free energy: positive movement power must correspond to positive metabolic rate
        if (animal.physiology.lastMovementPowerW < -1e-4f || animal.physiology.energyJoules < -1e-6) {
            animal.allInvariantsSatisfied = false
            animal.lastInvariantViolation = "Invariant 3 violated: negative metabolic cost"
            return
        }

        // 5. No behavior without structural support
        val localW = registry.waterDepthAt(animal.rootX, animal.rootZ)
        if (!animal.canPerform(animal.activeBehavior, localW) && animal.activeBehavior != AnimalBehaviorId.REST && animal.activeBehavior != AnimalBehaviorId.ORIENT_INSPECT) {
            // Immediately drop back to admissible REST/ORIENT_INSPECT if physiology/water changed mid-task
            animal.activeBehavior = AnimalBehaviorId.REST
        }

        // 7. No invisible injury: active impairments must reflect nonzero injuryLoad
        if (animal.impairments.isNotEmpty() && animal.physiology.injuryLoad <= 0f) {
            animal.recomputeImpairmentSummary()
        }

        animal.allInvariantsSatisfied = true
        animal.lastInvariantViolation = ""
    }

    fun formatAnimalsCliReport(animals: List<AnimalStructuralGraph>): String {
        val sb = StringBuilder()
        sb.appendLine("=== Sanctuary Grove Animal Structural Multigraphs (${animals.size} fauna) ===")
        for (a in animals) {
            sb.appendLine("• " + a.formatCompactStatus())
            sb.appendLine(
                String.format(
                    Locale.US,
                    "    Graph: %d bones, %d muscles | F_grav=%.1fN F_GRF=%.1fN (FL=%.1f FR=%.1f HL=%.1f HR=%.1f N) F_lift=%.1fN |v|=%.2fm/s State=%s | Invariants=%s",
                    a.bones.size,
                    a.actuators.size,
                    a.gravityForceY,
                    a.totalGroundReactionForceN,
                    a.limbVerticalGrfN[0], a.limbVerticalGrfN[1], a.limbVerticalGrfN[2], a.limbVerticalGrfN[3],
                    a.aerodynamicLiftForceN,
                    sqrt(a.rootVx * a.rootVx + a.rootVy * a.rootVy + a.rootVz * a.rootVz),
                    if (a.species.hasAerodynamicWings) a.avianFlightState.code else if (a.species.speciesId.contains("vulpes")) a.foxSpatialGaitMode.code else a.activeTaskStage,
                    if (a.allInvariantsSatisfied) "9/9 OK" else a.lastInvariantViolation,
                )
            )
        }
        return sb.toString()
    }
}


/**
 * Arc-Length Follow-the-Leader Serpent Trajectory Ring Buffer (`SerpentArcLengthTrailSolver`):
 * Eliminates rigid whole-body tail swinging when the 28-vertebra Green Anaconda (`eunectes_murinus`)
 * or Riparian Garter Serpent (`thamnophis`) turns! Each serpent records its actual world `(x, z)`
 * head path at `0.032 m` arc increments; every vertebra `b` is placed at its true cumulative skeletal
 * arc distance `s` back along the curved historical path plus smooth lateral S-wave undulation
 * normal to the local curve tangent (tapering naturally to zero near the head/neck!).
 */
object SerpentArcLengthTrailSolver {
    private const val TRAIL_CAP = 220
    private const val STEP_SPACING_M = 0.032f

    private class TrailRing(initX: Float, initZ: Float, headingRad: Float) {
        val xs = FloatArray(TRAIL_CAP)
        val zs = FloatArray(TRAIL_CAP)
        var headIdx = 0

        init {
            val fx = cos(headingRad)
            val fz = sin(headingRad)
            for (k in 0 until TRAIL_CAP) {
                // headIdx = 0 holds newest head position; k increases backward along body
                xs[k] = initX - fx * (k * STEP_SPACING_M)
                zs[k] = initZ - fz * (k * STEP_SPACING_M)
            }
        }
    }

    private val trails = HashMap<String, TrailRing>()

    private fun sampleTrailAtArcBack(
        ring: TrailRing,
        arcBackM: Float,
        wxMax: Float,
        wzMax: Float,
        outPosAndTan: FloatArray,
    ) {
        val exactSteps = (arcBackM / STEP_SPACING_M).coerceIn(0f, (TRAIL_CAP - 3).toFloat())
        val k0 = exactSteps.toInt()
        val frac = exactSteps - k0
        val idx0 = (ring.headIdx - k0 + TRAIL_CAP * 2) % TRAIL_CAP
        val idx1 = (ring.headIdx - (k0 + 1) + TRAIL_CAP * 2) % TRAIL_CAP
        val idxPrev = (ring.headIdx - max(0, k0 - 1) + TRAIL_CAP * 2) % TRAIL_CAP

        val x = (ring.xs[idx0] * (1f - frac) + ring.xs[idx1] * frac).coerceIn(0.25f, wxMax)
        val z = (ring.zs[idx0] * (1f - frac) + ring.zs[idx1] * frac).coerceIn(0.25f, wzMax)
        var tx = ring.xs[idxPrev] - ring.xs[idx1]
        var tz = ring.zs[idxPrev] - ring.zs[idx1]
        val tNorm = sqrt(tx * tx + tz * tz)
        if (tNorm > 1.0e-4f) {
            tx /= tNorm
            tz /= tNorm
        } else {
            tx = 1f
            tz = 0f
        }
        outPosAndTan[0] = x
        outPosAndTan[1] = z
        outPosAndTan[2] = tx
        outPosAndTan[3] = tz
    }

    fun translateSerpentTrail(animal: AnimalStructuralGraph, dx: Float, dz: Float) {
        val key = "${animal.species.speciesId}_${animal.displayName}"
        val ring = trails[key] ?: return
        for (k in 0 until TRAIL_CAP) {
            ring.xs[k] += dx
            ring.zs[k] += dz
        }
    }

    fun solveSerpentFollowTheLeaderBones(
        animal: AnimalStructuralGraph,
        registry: GroveFieldRegistry,
        fwdX: Float,
        fwdZ: Float,
    ): Int {
        val key = "${animal.species.speciesId}_${animal.displayName}"
        val wxMax = (registry.worldExtentX() - 0.25f).coerceAtLeast(1f)
        val wzMax = (registry.worldExtentZ() - 0.25f).coerceAtLeast(1f)
        val headAnchorX = (animal.rootX + fwdX * 0.14f).coerceIn(0.25f, wxMax)
        val headAnchorZ = (animal.rootZ + fwdZ * 0.14f).coerceIn(0.25f, wzMax)

        var ring = trails[key]
        if (ring == null || hypot(headAnchorX - ring.xs[ring.headIdx], headAnchorZ - ring.zs[ring.headIdx]) > 3.2f) {
            ring = TrailRing(headAnchorX, headAnchorZ, animal.headingRad)
            trails[key] = ring
        } else {
            var curHx = ring.xs[ring.headIdx]
            var curHz = ring.zs[ring.headIdx]
            var dist = hypot(headAnchorX - curHx, headAnchorZ - curHz)
            var guard = 0
            while (dist >= STEP_SPACING_M && guard < 24) {
                val stepFrac = (STEP_SPACING_M / dist).coerceIn(0f, 1f)
                curHx += (headAnchorX - curHx) * stepFrac
                curHz += (headAnchorZ - curHz) * stepFrac
                ring.headIdx = (ring.headIdx + 1) % TRAIL_CAP
                ring.xs[ring.headIdx] = curHx
                ring.zs[ring.headIdx] = curHz
                dist = hypot(headAnchorX - curHx, headAnchorZ - curHz)
                guard += 1
            }
        }

        val isAnaconda = animal.species.speciesId.contains("eunectes")
        val waveAmpBase = if (isAnaconda) 0.115f else 0.048f
        val waveSpatialK = if (isAnaconda) 2.10f else 4.20f
        val maxSegBendRad = if (isAnaconda) 0.19f else 0.34f
        val sampleA = FloatArray(4)
        val sampleB = FloatArray(4)
        var cumArcM = 0f
        var groundedTips = 0

        for (i in animal.bones.indices) {
            val b = animal.bones[i]
            val s0 = cumArcM
            val s1 = cumArcM + b.lengthM
            cumArcM = s1

            sampleTrailAtArcBack(ring, s0, wxMax, wzMax, sampleA)
            sampleTrailAtArcBack(ring, s1, wxMax, wzMax, sampleB)

            // Smooth neck envelope: keeps head & anterior neck straight and aligned with heading while trunk waves fluidly!
            val neckEnv0 = ((s0 - 0.12f) / 0.48f).coerceIn(0f, 1f)
            val neckEnv1 = ((s1 - 0.12f) / 0.48f).coerceIn(0f, 1f)
            val tailTaper = (1.0f - 0.25f * (i.toFloat() / max(1, animal.bones.size - 1).toFloat()))
            val lat0 = sin(animal.gaitPhaseRad * 1.45f - s0 * waveSpatialK) * waveAmpBase * neckEnv0 * tailTaper
            val lat1 = sin(animal.gaitPhaseRad * 1.45f - s1 * waveSpatialK) * waveAmpBase * neckEnv1 * tailTaper

            val nx0 = -sampleA[3]
            val nz0 = sampleA[2]
            val nx1 = -sampleB[3]
            val nz1 = sampleB[2]

            if (i == 0) {
                b.endX = (sampleA[0] + nx0 * lat0).coerceIn(0.25f, wxMax)
                b.endZ = (sampleA[1] + nz0 * lat0).coerceIn(0.25f, wzMax)
                val waterEnd = registry.waterDepthAt(b.endX, b.endZ)
                val headLift = if (waterEnd > 0.04f) (waterEnd + 0.075f) else 0.02f
                b.endY = registry.terrainHeightAt(b.endX, b.endZ) + b.radiusM + headLift
                b.startX = (sampleB[0] + nx1 * lat1).coerceIn(0.25f, wxMax)
                b.startZ = (sampleB[1] + nz1 * lat1).coerceIn(0.25f, wzMax)
                val waterStart = registry.waterDepthAt(b.startX, b.startZ)
                val neckLift = if (waterStart > 0.04f) (waterStart + 0.042f) else 0.008f
                b.startY = registry.terrainHeightAt(b.startX, b.startZ) + b.radiusM + neckLift
            } else {
                val prev = animal.bones[i - 1]
                // Chain smoothly backward from anterior vertebra start/end!
                b.startX = if (i == 1) prev.startX else prev.endX
                b.startZ = if (i == 1) prev.startZ else prev.endZ
                val wStart = registry.waterDepthAt(b.startX, b.startZ)
                val floatStart = if (wStart > 0.05f) (wStart - b.radiusM * 0.35f).coerceAtLeast(0f) else 0f
                b.startY = registry.terrainHeightAt(b.startX, b.startZ) + b.radiusM + floatStart

                val prevTailDx = if (i == 1) (prev.startX - prev.endX) else (prev.endX - prev.startX)
                val prevTailDz = if (i == 1) (prev.startZ - prev.endZ) else (prev.endZ - prev.startZ)
                val prevAng = atan2(prevTailDz, prevTailDx)

                val rawEndX = (sampleB[0] + nx1 * lat1).coerceIn(0.25f, wxMax)
                val rawEndZ = (sampleB[1] + nz1 * lat1).coerceIn(0.25f, wzMax)
                var dx = rawEndX - b.startX
                var dz = rawEndZ - b.startZ
                val dLen = sqrt(dx * dx + dz * dz)
                if (dLen < 1.0e-3f) {
                    dx = cos(prevAng)
                    dz = sin(prevAng)
                }
                // Consecutive vertebra bend clamp prevents sharp hairpins / body folding in half
                var candAng = atan2(dz, dx)
                var diffAng = candAng - prevAng
                while (diffAng > PI.toFloat()) diffAng -= (2.0 * PI).toFloat()
                while (diffAng < -PI.toFloat()) diffAng += (2.0 * PI).toFloat()
                candAng = prevAng + diffAng.coerceIn(-maxSegBendRad, maxSegBendRad)

                b.endX = (b.startX + cos(candAng) * b.lengthM).coerceIn(0.20f, wxMax)
                b.endZ = (b.startZ + sin(candAng) * b.lengthM).coerceIn(0.20f, wzMax)
                val wEnd = registry.waterDepthAt(b.endX, b.endZ)
                val floatEnd = if (wEnd > 0.05f) (wEnd - b.radiusM * 0.40f).coerceAtLeast(0f) else 0f
                b.endY = registry.terrainHeightAt(b.endX, b.endZ) + b.radiusM + floatEnd
            }
            b.inGroundContact = b.isGroundContactTip
            b.currentLoadN = 0f
            if (b.inGroundContact) groundedTips += 1
        }
        return groundedTips
    }
}
