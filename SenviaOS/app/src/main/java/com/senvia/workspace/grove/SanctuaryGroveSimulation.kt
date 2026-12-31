package com.senvia.workspace.grove

import kotlin.math.roundToInt

import android.content.Context
import com.senvia.workspace.config.SenviaHardwareProfileManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Environment
import com.senvia.workspace.glyphstream.FeatureSnapshot
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamDecoder
import com.senvia.workspace.glyphstream.GlyphstreamFeatureSource
import com.senvia.workspace.glyphstream.IntegrityToleranceObservation
import com.senvia.workspace.glyphstream.ScalarObservation
import com.senvia.workspace.glyphstream.SenviaObservation
import com.senvia.workspace.glyphstream.SimulatorCalibrationTruth
import com.senvia.workspace.glyphstream.SpatialRegionObservation
import com.senvia.workspace.glyphstream.UnresolvedFeatureObservation
import com.senvia.workspace.glyphstream.Vector2DObservation
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

enum class GroveBorderMode(val label: String) {
    WRAP("Wrap (Toroidal)"),
    REFLECTION("Reflection"),
    STICKY("Sticky Edge"),
    OBLIVION("Oblivion Sink"),
    INFINITE("Infinite Drift"),
}

enum class SigmoidFidelityModel(val label: String) {
    LOGISTIC("Logistic s(x)"),
    FOUR_PARAM_LOGISTIC("4-Param Logistic"),
    GOMPERTZ("Gompertz Asymmetric"),
}

enum class GroveAestheticPreset(
    val label: String,
    val primaryR: Float,
    val primaryG: Float,
    val primaryB: Float,
    val smoothness: Float,
) {
    STONE_COOL("Stone Micro-Var", 0.80f, 0.84f, 0.88f, 0.32f),
    GLYPH_EMISSIVE("Glyph Emissive", 1.00f, 0.65f, 0.40f, 0.55f),
    BRUSHED_METAL("Brushed Metal", 0.70f, 0.72f, 0.74f, 0.75f),
}

enum class AnacondaSentinelMode(val badge: String) {
    PATROL("PATROL"),
    CAMOUFLAGE("STEALTH"),
    BURST_RESPONSE("BURST"),
    REST("REST"),
}

data class GroveZoneState(
    var zoneId: String,
    var zoneName: String,
    var glyphstreamId: String,
    var terrainType: String,
    var minX: Float,
    var minY: Float,
    var minZ: Float,
    var maxX: Float,
    var maxY: Float,
    var maxZ: Float,
    var ambientTintArgb: Int,
    var enableThermo: Boolean = true,
    var isFogged: Boolean = true,
    var isRendered: Boolean = false,
    var resonanceScore: Float = 0.0f,
) {
    fun centerX(): Float = 0.5f * (minX + maxX)
    fun centerY(): Float = 0.5f * (minY + maxY)
    fun centerZ(): Float = 0.5f * (minZ + maxZ)
}

data class GroveGlyphNode(
    val glyphId: String,
    var name: String,
    var category: String,
    var x: Float,
    var y: Float,
    var z: Float,
    var isHeatSource: Boolean,
    var heatStrength: Float,
    var heatRadiusMeters: Float,
    var isImpulseSource: Boolean = false,
    var impulseX: Float = 0f,
    var impulseY: Float = 0f,
    var impulseZ: Float = 0f,
    var currentEmissiveGain: Float = 1.0f,
)

data class FractalCanopyTree(
    val index: Int,
    val baseX: Float,
    val baseZ: Float,
    var trunkHeight: Float,
    var baseCrownRadius: Float,
    val slenderness: Float,
    var crownOffsetX: Float = 0f,
    var crownOffsetZ: Float = 0f,
    var effectiveCrownRadius: Float = baseCrownRadius,
    var biomassFidelity: Float = 0.75f,
    var localShynessGap: Float = 0.35f,
)

data class SeasonalDroplet(
    val name: String,
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float,
    var vy: Float,
    var vz: Float,
    var radius: Float,
    var impactX: Float = x,
    var impactZ: Float = z,
    var rippleAge: Float = 0f,
    var stateIndex: Int = 0,
    var active: Boolean = true,
) {
    fun stateLabel(): String =
        if (stateIndex in DROPLET_STATES.indices) DROPLET_STATES[stateIndex] else "Trace"

    companion object {
        val DROPLET_STATES = arrayOf(
            "Calm", "Impact", "Splash", "Foam Bloom",
            "Ripple", "Fade", "Archive", "Dissipate",
            "Reverberate", "Suspend", "Trace", "Rest",
        )
        val MNEMONIC_NAMES = arrayOf(
            "breath", "echo", "grief", "awe", "rest",
            "pulse", "foam", "trace", "drop", "wave",
        )
    }
}

data class ResonanceGravityWell(
    var normX: Float,
    var normZ: Float,
    var radius: Float,
    var deviationStrength: Float,
    var resonanceScore: Float,
    var label: String,
)

data class KeystoneEntityState(
    val id: String,
    val name: String,
    val archetype: String,
    val protocolBinding: String,
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float = 0f,
    var vz: Float = 0f,
    var energy: Float = 0.85f,
    var alpha: Float = 1.0f,
    var resonance: Float = 0.80f,
    var dodecagramTone: Int = 0,
    var statusTag: String = "ACTIVE",
    val accentArgb: Int = 0xFF63D5D8.toInt(),
    val wispRoleTitle: String = "Sanctuary Lumina Wisp",
    var renderY: Float = y,
    var headingRad: Float = 0f,
    var undulationPhaseRad: Float = 0f,
    var stewardBond01: Float = 0f,
    var swirlFlourishSec: Float = 0f,
    var chimeCooldownSec: Float = 0f,
)

data class ThermalPlumeParticle(
    var x: Float,
    var y: Float,
    var z: Float,
    var tempC: Float,
    var life: Float,
)

class SanctuaryGroveSimulation(
    val solver: AirThermoSolver = AirThermoSolver(24, 16, 24),
) {
    val renderSyncLock: Any
        get() = this

    val fieldRegistry: GroveFieldRegistry
        get() = solver.fieldRegistry

    val physicsSolver = PhysicsSolver()
    val thermoFluidSolver: AirThermoSolver
        get() = solver
    val fractalGrowthSolver = FractalGrowthSolver()
    val ecologySolver = EcologySolver()
    val animalSolver = AnimalNeuromechanicalSolver()
    val resolutionHierarchy = ResolutionHierarchyManager()
    val activeSprites = ActiveGroveSpriteSystem()
    val solarTracker = SolarTraversalTracker()
    val skyClouds = RelativeSpaceSkyCloudSystem()
    val microEcology = GroveMicroEcologySystem()
    val volumetricCycle = VolumetricMatterAndTrophicSystem()
    val lightRegistry = GroveLightSourceRegistry()
    val cleanRayTracer = GroveCleanRayTracer()
    val rasterEffects = GroveRasterEffectsEngine()
    val thirdPersonRig = ThirdPersonCameraRig()
    val pondWaveforms = GrovePondWaveformEngine()
    val shadowEngine = GroveShadowProjectionEngine()
    val fogEngine = GrovePsychrometricFogEngine()
    val sanctuaryArchitecture = GroveSanctuaryArchitecture()
    val stoneGroveLibrary = GroveStoneLibraryStructure()
    val kyotoTeahouse = GroveKyotoTeahouse()
    val pondFishSystem = SanctuaryPondFishSystem()
    val pondFrogSystem = SanctuaryPondFrogSystem()
    val windFallingLeaves = SanctuaryWindFallingLeafSystem()
    @Volatile var hostContextRef: Context? = null
    val logarithmicFlora = LogarithmicFloraSystem()
    private val logDispScratch = FloatArray(2)
    private val wispTrailSample = FloatArray(2)
    @Volatile var pendingBoardSalishBoatFromDock: Boolean = false
    @Volatile var dockBoardingCooldownSec: Float = 0.0f
    val floraAndCollisions = GroveCollisionAndEffectsEngine()

    fun requestBoardSalishBoatFromDock() {
        if (dockBoardingCooldownSec > 0f) return
        dockBoardingCooldownSec = 3.2f
        pendingBoardSalishBoatFromDock = true
        steward.vx = 0f
        steward.vz = 0f
        steward.hasTapTarget = false
    }

    fun consumeBoardSalishBoatFromDockRequest(): Boolean {
        if (!pendingBoardSalishBoatFromDock) return false
        pendingBoardSalishBoatFromDock = false
        return true
    }
    val wildlifePostures = GroveWildlifeBehaviorAndPostureController()
    var activeGraphLayerView: AnimalGraphLayerView = AnimalGraphLayerView.ANATOMICAL
    var grownSeasonsCount: Int = 0
        private set

    var worldName: String = "Sanctuary Grove"
    var worldDescription: String = "Coupled 6-Field Thermo-Fluid, Physics, Adaptive Tap-Root/Canopy Growth & Emergent Ecology"

    var borderMode: GroveBorderMode = GroveBorderMode.REFLECTION
    var sigmoidModel: SigmoidFidelityModel = SigmoidFidelityModel.LOGISTIC
    var aestheticPreset: GroveAestheticPreset = GroveAestheticPreset.GLYPH_EMISSIVE
    var emissiveCoupling: Float = 0.30f
    var forgivenessThreshold: Float = 0.50f

    // Sanctuary Candle Lantern (~65 W warm flickering thermal/light plume; physically quenched if immersed in water!)
    var sanctuaryCandleLit: Boolean = true
    var sanctuaryCandleWatts: Float = 65.0f

    fun isPositionInWaterFeature(reg: GroveFieldRegistry, wx: Float, wz: Float, wy: Float = reg.terrainHeightAt(wx, wz)): Boolean {
        val wd = reg.waterDepthAt(wx, wz)
        if (wd > 0.008f) return true
        val surfY = reg.terrainHeightAt(wx, wz) + wd
        return wd > 0.002f && wy < surfY - 0.01f
    }

    val effectiveCandleLanternLit: Boolean
        get() {
            if (!sanctuaryCandleLit) return false
            val candleArt = sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" } ?: return false
            return !isPositionInWaterFeature(fieldRegistry, candleArt.x, candleArt.z, candleArt.y + 0.45f)
        }

    val effectiveHearthBrazierLit: Boolean
        get() {
            if (!sanctuaryCandleLit) return false
            val cx = sanctuaryArchitecture.centerX
            val cz = sanctuaryArchitecture.centerZ
            val waterD = fieldRegistry.waterDepthAt(cx, cz)
            if (waterD > 0.008f) {
                val waterSurfY = fieldRegistry.terrainHeightAt(cx, cz) + waterD
                if (sanctuaryArchitecture.baseGroundY + 0.36f <= waterSurfY + 0.02f) return false
            }
            return true
        }

    // Steward 3rd-Person & Top-Down Orthographic traversal state + live thumbstick axes
    val steward = StewardTraversalState()
    var stickForwardInput: Float = 0f
    var stickTurnInput: Float = 0f
    var smoothStickForward: Float = 0f
    var smoothStickTurn: Float = 0f
    var stickStrafeInput: Float = 0f

    // Optional periodic glyph pulse (kept OFF by default so Energy Ledger reflects natural solar + 65W Sanctuary Candle cleanly;
    // when pulsed manually via Pulse Hearth, addHeat budgets exact Joules into EnvironmentalEnergyLedger!)
    var autoPulseHearth: Boolean = false
    var pulseIntervalSec: Float = 3.2f
    private var pulseTimerSec: Float = 0f

    // Natural Oscillator & Solar-Growth-Fidelity telemetry
    var diurnalPhase: Float = 0.44f // Late-morning autumn sun (high solar irradiance for clear microclimate emergence)
        private set

    fun setDiurnalPhaseExternal(phase01: Float) {
        diurnalPhase = phase01.coerceIn(0.0f, 1.0f)
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, microEcology.currentSeason)
    }
    var lunarPhase: Float = 0.62f
        private set
    var solarIrradianceNorm: Float = 0.86f
        private set
    var solarIrradianceWPerM2: Float = 540f
        private set
    var sigmoidFidelityValue: Float = 0.88f
        private set
    var activeDodecagramSegment: Int = 5
    private var prevDiurnalQuarter: Int = 1

    // Crown Shyness & Anthropic Shyness metrics
    var crownShynessComplementaritySc: Float = 0.90f
        private set
    val stewardX: Float
        get() = steward.x
    val stewardZ: Float
        get() = steward.z
    var stewardSpeed: Float = 0f
        private set
    var anthropicCalmness: Float = 1.0f
        private set
    val activationRadiusMeters: Float = 3.6f

    // Seasonal Droplet Stylus telemetry
    var surfaceTensionNPerM: Float = 0.072f
        private set
    var seasonalModulation: Float = 1.0f
        private set
    var rippleEnergyIntegral: Float = 0.0f
        private set

    // TerrainFeedbackEngine closed-loop manifold telemetry
    var manifoldLuminance: Float = 0.68f
        private set
    var manifoldChroma: Float = 0.74f
        private set
    var manifoldCurvatureKappa: Float = 0.42f
        private set
    var behavioralModulationMu: Float = 0.12f
        private set
    var safePacingFallbackActive: Boolean = false
        private set

    val zones = ArrayList<GroveZoneState>()
    val glyphs = ArrayList<GroveGlyphNode>()
    val canopyTrees = ArrayList<FractalCanopyTree>()
    val treeEntities = ArrayList<TreeEntity>()
    val animalGraphs = ArrayList<AnimalStructuralGraph>()
    // Zero-allocation cached active-biome animal list (rebuilt only on biome switch or fauna count change!)
    private val cachedActiveAnimals = ArrayList<AnimalStructuralGraph>(36)
    private var cachedAnimalsBiomeOrd: Int = -1
    private var cachedAnimalsTotalCount: Int = -1

    fun activeBiomeAnimals(): List<AnimalStructuralGraph> {
        val biome = SenviaNoaaBiomeAndWorldManager.activeBiome
        val bOrd = biome.ordinal
        if (cachedAnimalsBiomeOrd != bOrd || cachedAnimalsTotalCount != animalGraphs.size) {
            cachedActiveAnimals.clear()
            for (i in animalGraphs.indices) {
                val ag = animalGraphs[i]
                if (GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(ag, biome)) {
                    cachedActiveAnimals.add(ag)
                }
            }
            cachedAnimalsBiomeOrd = bOrd
            cachedAnimalsTotalCount = animalGraphs.size
        }
        return cachedActiveAnimals
    }
    val sanctuaryArtifacts = ArrayList<SanctuaryArtifactObject>()
    val droplets = ArrayList<SeasonalDroplet>()
    val gravityWells = ArrayList<ResonanceGravityWell>()
    val entities = ArrayList<KeystoneEntityState>()
    val plumeParticles = ArrayList<ThermalPlumeParticle>()

    var anacondaMode: AnacondaSentinelMode = AnacondaSentinelMode.PATROL
        private set

    private val velSampleBuf = FloatArray(3)
    private val latticeL = FloatArray(8) { 0.65f }
    private val latticeC = FloatArray(8) { 0.70f }
    private val latticeK = FloatArray(8) { 0.35f }

    private var prevGlyphstreamTempC: Float = solver.ambientTemperature
    private var sanctuaryInitComplete: Boolean = false
    val integralCalculusHub: GroveEventTriggeredCalculusHub = GroveEventTriggeredCalculusHub()
    val dewAndRainEngine: GroveDewAndTopographicRainEngine = GroveDewAndTopographicRainEngine()
    val selfObserver: GroveSelfObserver = GroveSelfObserver().also {
        GroveSelfObserverBridge.registerActiveObserver(it)
    }

    val groveGlyphstreamSource: GlyphstreamFeatureSource = object : GlyphstreamFeatureSource {
        override val sourceId: String = "GROVE"

        override fun sampleBlocking(): FeatureSnapshot {
            val now = System.currentTimeMillis()
            val obs = ArrayList<SenviaObservation>(10)
            val wx = fieldRegistry.worldExtentX().toDouble()
            val wz = fieldRegistry.worldExtentZ().toDouble()
            val pondCx = wx * 0.26
            val pondCz = wz * 0.27

            val primaryAnimal = animalGraphs.firstOrNull {
                it.species.speciesId.contains("odocoileus", ignoreCase = true) ||
                    it.animalId.contains("deer", ignoreCase = true)
            } ?: animalGraphs.firstOrNull()

            var truth: SimulatorCalibrationTruth? = null
            if (primaryAnimal != null) {
                val px = primaryAnimal.rootX.toDouble()
                val pz = primaryAnimal.rootZ.toDouble()
                var vx = primaryAnimal.rootVx.toDouble()
                var vz = primaryAnimal.rootVz.toDouble()
                if (sqrt(vx * vx + vz * vz) < 0.02) {
                    val tx = primaryAnimal.activeTargetX.toDouble() - px
                    val tz = primaryAnimal.activeTargetZ.toDouble() - pz
                    val td = sqrt(tx * tx + tz * tz)
                    if (td > 0.25) {
                        vx = (tx / td) * 0.42
                        vz = (tz / td) * 0.42
                    }
                }
                obs.add(
                    Vector2DObservation(
                        source = "GROVE",
                        timestampMs = now,
                        confidence = 0.941f,
                        domain = "fauna",
                        name = "entity_motion",
                        entityTag = primaryAnimal.animalId,
                        posX = px,
                        posZ = pz,
                        vx = vx,
                        vz = vz,
                    )
                )
                val dxW = pondCx - px
                val dzW = pondCz - pz
                val distW = sqrt(dxW * dxW + dzW * dzW).coerceAtLeast(1e-4)
                val speed = sqrt(vx * vx + vz * vz)
                val cosAlign = if (speed >= 0.035) ((dxW * vx) + (dzW * vz)) / (distW * speed) else 0.0
                val simMovingTowardWater = speed >= 0.035 && cosAlign >= 0.22
                val simCard = if (speed >= 0.035) GlyphstreamDecoder.cardinalFromVector(vx, vz) else "STATIONARY"
                truth = SimulatorCalibrationTruth(
                    entityId = primaryAnimal.animalId,
                    activeBehaviorLabel = primaryAnimal.activeBehavior.name,
                    speedMps = speed,
                    trueMovingTowardWater = simMovingTowardWater,
                    trueCardinalDirection = simCard,
                    trueDistanceToWaterM = distW,
                    trueEnergyWithinTolerance = !fieldRegistry.energyLedger.integrityFlagged,
                )
            }

            obs.add(
                SpatialRegionObservation(
                    source = "GROVE",
                    timestampMs = now,
                    confidence = 1.000f,
                    regionType = "water",
                    label = "nw_pond_hollow",
                    centerX = pondCx,
                    centerZ = pondCz,
                    radiusM = 3.2,
                )
            )

            val curTemp = solver.avgTemperature
            val dTemp = (curTemp - prevGlyphstreamTempC).toDouble()
            prevGlyphstreamTempC = curTemp
            obs.add(
                ScalarObservation(
                    source = "GROVE",
                    timestampMs = now,
                    confidence = 0.962f,
                    domain = "thermo",
                    name = "temp_delta_c",
                    value = dTemp,
                )
            )
            obs.add(
                ScalarObservation(
                    source = "GROVE",
                    timestampMs = now,
                    confidence = 0.954f,
                    domain = "thermo",
                    name = "relative_humidity",
                    value = solver.avgRelativeHumidity.toDouble(),
                )
            )

            truth = selfObserver.appendToGlyphstreamBatch(
                timestampMs = now,
                sim = this@SanctuaryGroveSimulation,
                outObs = obs,
                baseTruth = truth,
            )

            val residualAct = (0.56f + 0.16f * manifoldCurvatureKappa).coerceIn(0.42f, 0.69f)
            obs.add(
                UnresolvedFeatureObservation(
                    source = "GROVE",
                    timestampMs = now,
                    confidence = residualAct,
                    featureId = "F7730",
                    seenLayer = "CANOPY_SHEAR/L01",
                    candidateScores = listOf(
                        "branching_structure" to 0.38f,
                        "<other>" to 0.35f,
                        "organic_boundary" to 0.27f,
                    ),
                )
            )

            return FeatureSnapshot(
                sourceId = "GROVE",
                timestampMs = now,
                observations = obs,
                calibrationTruth = truth,
            )
        }
    }

    fun publishGlyphstreamCalibrationObservations() {
        if (!sanctuaryInitComplete) return
        runCatching {
            GlyphstreamBus.publishSnapshot(groveGlyphstreamSource.sampleBlocking())
        }
    }

    init {
        seedCanonicalSanctuaryWorld()
        sanctuaryInitComplete = true
    }

    @Synchronized
    fun seedCanonicalSanctuaryWorld() {
        val wx = solver.worldExtentX()
        val wy = solver.worldExtentY()
        val wz = solver.worldExtentZ()
        val mx = wx * 0.5f
        val mz = wz * 0.5f

        steward.x = wx * 0.48f
        steward.z = wz * 0.78f
        steward.y = fieldRegistry.terrainHeightAt(steward.x, steward.z)
        steward.headingRad = -1.57f
        steward.vx = 0f
        steward.vz = 0f
        steward.hasTapTarget = false

        // 4 Landform Zones corresponding to the emergent microclimate basins
        zones.clear()
        zones.add(
            GroveZoneState(
                zoneId = "zone_pond_hollow",
                zoneName = "Shaded Pond Hollow",
                glyphstreamId = "GLYPH_314",
                terrainType = "pond_hollow",
                minX = 0.3f, minY = 0.1f, minZ = 0.3f,
                maxX = mx, maxY = wy * 0.85f, maxZ = mz,
                ambientTintArgb = 0xFF4FC3F7.toInt(),
                enableThermo = true,
                isFogged = false,
                isRendered = true,
                resonanceScore = 0.92f,
            )
        )
        zones.add(
            GroveZoneState(
                zoneId = "zone_windward_ridge",
                zoneName = "Windward Basalt Ridge",
                glyphstreamId = "GLYPH_728",
                terrainType = "basalt_ridge",
                minX = mx, minY = 0.1f, minZ = 0.3f,
                maxX = wx - 0.3f, maxY = wy * 0.92f, maxZ = mz,
                ambientTintArgb = 0xFF81C784.toInt(),
                enableThermo = true,
                isFogged = false,
                isRendered = true,
                resonanceScore = 0.86f,
            )
        )
        zones.add(
            GroveZoneState(
                zoneId = "zone_candle_alcove",
                zoneName = "Candle Sanctuary Alcove",
                glyphstreamId = "GLYPH_001",
                terrainType = "stone_alcove",
                minX = 0.3f, minY = 0.1f, minZ = mz,
                maxX = mx * 0.82f, maxY = wy * 0.80f, maxZ = wz - 0.3f,
                ambientTintArgb = 0xFFFFB74D.toInt(),
                enableThermo = true,
                isFogged = false,
                isRendered = true,
                resonanceScore = 0.90f,
            )
        )
        zones.add(
            GroveZoneState(
                zoneId = "zone_sunlit_clearing",
                zoneName = "Open Sunlit Clearing",
                glyphstreamId = "GLYPH_512",
                terrainType = "meadow_loam",
                minX = mx * 0.82f, minY = 0.1f, minZ = mz,
                maxX = wx - 0.3f, maxY = wy * 0.85f, maxZ = wz - 0.3f,
                ambientTintArgb = 0xFFD9C598.toInt(),
                enableThermo = true,
                isFogged = true,
                isRendered = false,
                resonanceScore = 0.68f,
            )
        )

        // Sanctuary Landmarks (outdoor scattered lamps removed — only Steward's Brass Lantern + Pavilion Hearth remain!)
        sanctuaryArtifacts.clear()
        val gourdX = wx * 0.32f
        val gourdZ = wz * 0.72f
        sanctuaryArtifacts.add(
            SanctuaryArtifactObject(
                id = "autumn_harvest_gourd_litter",
                title = "Autumn Harvest Gourd & Maple Litter",
                category = "Organic Humus & Nutrient Source",
                x = gourdX,
                y = fieldRegistry.terrainHeightAt(gourdX, gourdZ),
                z = gourdZ,
                collisionRadiusM = 0.28f,
                isLit = false,
                thermalPowerWatts = 0f,
                nutrientEnrichmentRate = 0.0018f,
                primaryArgb = 0xFFE67E22.toInt(),
            )
        )
        val pondX = wx * 0.26f
        val pondZ = wz * 0.27f
        sanctuaryArtifacts.add(
            SanctuaryArtifactObject(
                id = "reflecting_pond_basin",
                title = "Spring-Fed Reflecting Pond",
                category = "Water Thermal Reservoir",
                x = pondX,
                y = fieldRegistry.terrainHeightAt(pondX, pondZ),
                z = pondZ,
                collisionRadiusM = 0.0f,
                isLit = false,
                thermalPowerWatts = 0f,
                nutrientEnrichmentRate = 0.0005f,
                primaryArgb = 0xFF29B6F6.toInt(),
            )
        )
        val cairnX = wx * 0.78f
        val cairnZ = wz * 0.28f
        sanctuaryArtifacts.add(
            SanctuaryArtifactObject(
                id = "windward_basalt_cairn",
                title = "Wind-Ridge Basalt Cairn",
                category = "Geothermal Stone Marker",
                x = cairnX,
                y = fieldRegistry.terrainHeightAt(cairnX, cairnZ),
                z = cairnZ,
                collisionRadiusM = 0.42f,
                isLit = false,
                thermalPowerWatts = 0f,
                nutrientEnrichmentRate = 0f,
                primaryArgb = 0xFF90A4AE.toInt(),
            )
        )

        glyphs.clear()
        val hearthX = sanctuaryArchitecture.centerX
        val hearthZ = sanctuaryArchitecture.centerZ
        val hearthBaseY = fieldRegistry.terrainHeightAt(hearthX, hearthZ)
        glyphs.add(
            GroveGlyphNode(
                glyphId = "glyph_candle_lantern",
                name = "Sanctuary Pavilion Hearth",
                category = "Hearth Flame Plume",
                x = hearthX,
                y = hearthBaseY + 0.92f,
                z = hearthZ,
                isHeatSource = true,
                heatStrength = 5.5f,
                heatRadiusMeters = 0.85f,
            )
        )
        glyphs.add(
            GroveGlyphNode(
                glyphId = "glyph_solar_altar",
                name = "Sunlit Clearing Focus",
                category = "Solar-Sigmoid Coupler",
                x = wx * 0.56f,
                y = fieldRegistry.terrainHeightAt(wx * 0.56f, wz * 0.64f) + 0.35f,
                z = wz * 0.64f,
                isHeatSource = false,
                heatStrength = 0f,
                heatRadiusMeters = 0.85f,
            )
        )
        glyphs.add(
            GroveGlyphNode(
                glyphId = "glyph_zephyr_totem",
                name = "Ridge Breeze Vector",
                category = "Windward Ridge Flow",
                x = cairnX,
                y = fieldRegistry.terrainHeightAt(cairnX, cairnZ) + 1.25f,
                z = cairnZ,
                isHeatSource = false,
                heatStrength = 0f,
                heatRadiusMeters = 0.90f,
                isImpulseSource = true,
                impulseX = 0.24f,
                impulseY = 0.04f,
                impulseZ = 0.10f,
            )
        )

        // Pacific Northwest Species Genomes (6 distinct architectures & species leaf morphologies, including Monopodial Whorled Pine!)
        val genomes = arrayOf(
            TreeSpeciesGenome(
                speciesId = "acer_macrophyllum",
                displayName = "Bigleaf Maple",
                isDeciduous = true,
                baseTrunkRadiusM = 0.28f,
                baseTrunkLengthM = 3.65f,
                canopyAlphaRadius = 0.66f,
                canopyBetaLength = 0.72f,
                tapRootAlphaRadius = 0.64f,
                tapRootBetaLength = 0.78f,
                baseBranchAngleRad = 0.64f,
                foliageSummerArgb = 0xFF66BB6A.toInt(),
                foliageAutumnArgb = 0xFFE59838.toInt(),
                architecture = TreeArchitectureType.DECURRENT_SYMPODIAL,
                leafMorphology = SpeciesLeafMorphology.PALMATE_FIVE_LOBE,
            ),
            TreeSpeciesGenome(
                speciesId = "thuja_plicata",
                displayName = "Western Redcedar",
                isDeciduous = false,
                baseTrunkRadiusM = 0.36f,
                baseTrunkLengthM = 4.55f,
                canopyAlphaRadius = 0.62f,
                canopyBetaLength = 0.68f,
                tapRootAlphaRadius = 0.68f,
                tapRootBetaLength = 0.82f,
                baseBranchAngleRad = 0.54f,
                foliageSummerArgb = 0xFF2E7D5B.toInt(),
                foliageAutumnArgb = 0xFF2E7D5B.toInt(),
                architecture = TreeArchitectureType.FLUTED_CONICAL_SWOOP,
                leafMorphology = SpeciesLeafMorphology.FLATTENED_SCALE_SPRAYS,
            ),
            TreeSpeciesGenome(
                speciesId = "pseudotsuga_menziesii",
                displayName = "Douglas-Fir",
                isDeciduous = false,
                baseTrunkRadiusM = 0.34f,
                baseTrunkLengthM = 5.05f,
                canopyAlphaRadius = 0.60f,
                canopyBetaLength = 0.66f,
                tapRootAlphaRadius = 0.70f,
                tapRootBetaLength = 0.84f,
                baseBranchAngleRad = 0.50f,
                foliageSummerArgb = 0xFF388E3C.toInt(),
                foliageAutumnArgb = 0xFF388E3C.toInt(),
                architecture = TreeArchitectureType.CONICAL_EXCURRENT,
                leafMorphology = SpeciesLeafMorphology.SPIRAL_SINGLE_NEEDLES,
            ),
            TreeSpeciesGenome(
                speciesId = "alnus_rubra",
                displayName = "Red Alder",
                isDeciduous = true,
                baseTrunkRadiusM = 0.21f,
                baseTrunkLengthM = 3.35f,
                canopyAlphaRadius = 0.65f,
                canopyBetaLength = 0.70f,
                tapRootAlphaRadius = 0.60f,
                tapRootBetaLength = 0.75f,
                baseBranchAngleRad = 0.60f,
                foliageSummerArgb = 0xFF81C784.toInt(),
                foliageAutumnArgb = 0xFFD4AC3D.toInt(),
                architecture = TreeArchitectureType.UPRIGHT_OVAL_SYMPODIAL,
                leafMorphology = SpeciesLeafMorphology.SERRATED_ELLIPTIC,
            ),
            TreeSpeciesGenome(
                speciesId = "acer_circinatum",
                displayName = "Vine Maple",
                isDeciduous = true,
                baseTrunkRadiusM = 0.11f,
                baseTrunkLengthM = 2.05f,
                canopyAlphaRadius = 0.70f,
                canopyBetaLength = 0.74f,
                tapRootAlphaRadius = 0.62f,
                tapRootBetaLength = 0.74f,
                baseBranchAngleRad = 0.78f,
                foliageSummerArgb = 0xFF7CB342.toInt(),
                foliageAutumnArgb = 0xFFE67E22.toInt(),
                architecture = TreeArchitectureType.MULTI_STEM_ARCHING,
                leafMorphology = SpeciesLeafMorphology.CIRCULAR_NINE_LOBE,
            ),
            TreeSpeciesGenome(
                speciesId = "pinus_ponderosa",
                displayName = "Ponderosa & Shore Pine",
                isDeciduous = false,
                baseTrunkRadiusM = 0.30f,
                baseTrunkLengthM = 4.35f,
                canopyAlphaRadius = 0.61f,
                canopyBetaLength = 0.69f,
                tapRootAlphaRadius = 0.74f,
                tapRootBetaLength = 0.88f,
                baseBranchAngleRad = 1.24f,
                foliageSummerArgb = 0xFF4C8C4A.toInt(),
                foliageAutumnArgb = 0xFF4C8C4A.toInt(),
                architecture = TreeArchitectureType.MONOPODIAL_WHORLED,
                leafMorphology = SpeciesLeafMorphology.BUNDLED_NEEDLE_FASCICLES,
            ),
        )

        // Seed 28 Multi-Cohort Endpoint-Addressed TreeEntities across 3 age strata:
        //   0..7:  Old-Growth Canopy Monarchs (maturity 1.08..1.26) sheltering NW Pond Hollow & Northern Woodland
        //   8..18: Mid-Story Mature Trees (maturity 0.80..0.98) framing Windward Ridge, SW Alcove & East Margin
        //  19..27: Actively Growing Saplings & Vine-Maple Understory (maturity 0.46..0.68) regenerating canopy gaps!
        treeEntities.clear()
        canopyTrees.clear()
        val treeCoords = arrayOf(
            // Cohort A: 8 Old-Growth Monarchs
            floatArrayOf(0.14f, 0.15f, 1.24f), floatArrayOf(0.35f, 0.13f, 1.16f),
            floatArrayOf(0.13f, 0.36f, 1.20f), floatArrayOf(0.39f, 0.34f, 1.12f),
            floatArrayOf(0.24f, 0.10f, 1.26f), floatArrayOf(0.10f, 0.25f, 1.18f),
            floatArrayOf(0.43f, 0.22f, 1.10f), floatArrayOf(0.27f, 0.42f, 1.14f),
            // Cohort B: 11 Mid-Story Mature Woodland & Ridge Stand
            floatArrayOf(0.54f, 0.15f, 0.96f), floatArrayOf(0.66f, 0.14f, 0.92f),
            floatArrayOf(0.87f, 0.20f, 0.86f), floatArrayOf(0.88f, 0.38f, 0.88f),
            floatArrayOf(0.74f, 0.42f, 0.84f), floatArrayOf(0.12f, 0.54f, 0.94f),
            floatArrayOf(0.13f, 0.68f, 0.90f), floatArrayOf(0.15f, 0.88f, 0.92f),
            floatArrayOf(0.33f, 0.89f, 0.85f), floatArrayOf(0.87f, 0.66f, 0.90f),
            floatArrayOf(0.84f, 0.86f, 0.88f),
            // Cohort C: 9 Growing Saplings & Arching Vine-Maple Understory Clumps
            floatArrayOf(0.19f, 0.20f, 0.58f), floatArrayOf(0.32f, 0.22f, 0.54f),
            floatArrayOf(0.21f, 0.36f, 0.62f), floatArrayOf(0.46f, 0.31f, 0.50f),
            floatArrayOf(0.61f, 0.25f, 0.56f), floatArrayOf(0.79f, 0.17f, 0.48f),
            floatArrayOf(0.19f, 0.62f, 0.64f), floatArrayOf(0.76f, 0.56f, 0.52f),
            floatArrayOf(0.71f, 0.87f, 0.60f),
            // Cohort D: 6 Monopodial Whorled Pines (pinus_ponderosa) along Windward Basalt Ridge & Sunlit Margin
            floatArrayOf(0.72f, 0.22f, 1.12f), floatArrayOf(0.83f, 0.30f, 1.04f),
            floatArrayOf(0.64f, 0.35f, 0.94f), floatArrayOf(0.90f, 0.51f, 1.08f),
            floatArrayOf(0.78f, 0.74f, 0.86f), floatArrayOf(0.58f, 0.86f, 0.62f),
        )

        sanctuaryArchitecture.configureInClearing(fieldRegistry)
        for (i in treeCoords.indices) {
            val rawTx = (wx * treeCoords[i][0]).coerceIn(0.75f, wx - 0.75f)
            val rawTz = (wz * treeCoords[i][1]).coerceIn(0.75f, wz - 0.75f)
            LogarithmicFloraSystem.disperseTreeCoordLogarithmically(
                treeIdx = i,
                rawX = rawTx,
                rawZ = rawTz,
                wx = wx,
                wz = wz,
                sanctX = sanctuaryArchitecture.centerX,
                sanctZ = sanctuaryArchitecture.centerZ,
                pondX = pondX,
                pondZ = pondZ,
                outXZ = logDispScratch,
            )
            val tx = logDispScratch[0]
            val tz = logDispScratch[1]
            val mat = (treeCoords[i][2] * 0.90f).coerceIn(0.44f, 1.18f)
            val gen = when {
                i >= 28 -> genomes[5] // Dedicated Ridge & Sunlit Margin Monopodial Pines
                i in 19..27 && i % 2 == 0 -> genomes[4]
                else -> genomes[i % genomes.size]
            }
            val te = TreeEntity(
                entityIndex = i + 1,
                genome = gen,
                rootSeed = 1009L + i * 131L,
                canopySeed = 2027L + i * 197L,
                baseX = tx,
                baseZ = tz,
                maturityScale = mat,
            )
            treeEntities.add(te)

            val h = gen.baseTrunkLengthM * mat * 1.45f
            val cRad = 1.65f * mat
            canopyTrees.add(
                FractalCanopyTree(
                    index = i + 1,
                    baseX = tx,
                    baseZ = tz,
                    trunkHeight = h,
                    baseCrownRadius = cRad,
                    slenderness = (h / max(0.3f, cRad * 2f)).coerceIn(2.0f, 7.5f),
                )
            )
        }

        // 10 Mnemonic Seasonal Fidelity Droplets
        droplets.clear()
        for (i in 0 until 10) {
            val nm = SeasonalDroplet.MNEMONIC_NAMES[i % SeasonalDroplet.MNEMONIC_NAMES.size]
            val angle = i * GOLDEN_ANGLE_RAD
            val rad = 0.22f * min(wx, wz) * (((i % 5) + 1) / 5.0f)
            val dx = (pondX + rad * cos(angle)).coerceIn(0.6f, wx - 0.6f)
            val dz = (pondZ + rad * sin(angle)).coerceIn(0.6f, wz - 0.6f)
            val dy = wy * (0.30f + 0.62f * ((i * 3) % 10) / 10.0f)
            droplets.add(
                SeasonalDroplet(
                    name = nm,
                    x = dx,
                    y = dy,
                    z = dz,
                    vx = 0f,
                    vy = -0.55f,
                    vz = 0f,
                    radius = computeInitialDropletRadius(0.65f + 0.1f * i),
                    stateIndex = i % 4,
                )
            )
        }

        // 5 Keystone Entities (Undulating, Character-Interactive Sanctuary Lumina Wisps)
        entities.clear()
        val velmiraX = wx * 0.36f; val velmiraZ = wz * 0.68f
        val velmiraY = fieldRegistry.terrainHeightAt(velmiraX, velmiraZ) + 1.05f
        entities.add(
            KeystoneEntityState(
                id = "velmira",
                name = "Solara Lumina",
                archetype = "Solar Ritual Matron",
                protocolBinding = "Solar-Sigmoid + Candle Vigil",
                x = velmiraX, y = velmiraY, z = velmiraZ,
                accentArgb = 0xFFFFB74D.toInt(),
                dodecagramTone = 0,
                wispRoleTitle = "Solar Hearth Lumina",
                renderY = velmiraY,
                undulationPhaseRad = 0.0f,
            )
        )
        val thalenX = wx * 0.32f; val thalenZ = wz * 0.28f
        val thalenY = fieldRegistry.terrainHeightAt(thalenX, thalenZ) + 1.85f
        entities.add(
            KeystoneEntityState(
                id = "thalen",
                name = "Sylva Lumina",
                archetype = "Canopy Guardian",
                protocolBinding = "Crown Shyness Discipline",
                x = thalenX, y = thalenY, z = thalenZ,
                accentArgb = 0xFF81C784.toInt(),
                dodecagramTone = 4,
                wispRoleTitle = "Canopy Breeze Lumina",
                renderY = thalenY,
                undulationPhaseRad = 1.256f,
            )
        )
        val liriX = wx * 0.42f; val liriZ = wz * 0.54f
        val liriY = fieldRegistry.terrainHeightAt(liriX, liriZ) + 1.18f
        entities.add(
            KeystoneEntityState(
                id = "liri",
                name = "Liri Lumina",
                archetype = "Ethereal Presence",
                protocolBinding = "Anthropic Shyness",
                x = liriX, y = liriY, z = liriZ,
                accentArgb = 0xFF80DEEA.toInt(),
                dodecagramTone = 7,
                wispRoleTitle = "Mist & Dew Lumina",
                renderY = liriY,
                undulationPhaseRad = 2.512f,
            )
        )
        val spiderY = fieldRegistry.terrainHeightAt(mx, mz) + 0.88f
        entities.add(
            KeystoneEntityState(
                id = "wolf_spider",
                name = "Lyra Lumina",
                archetype = "Resonance Web Weaver",
                protocolBinding = "Natural Oscillator + Dodecagram",
                x = mx, y = spiderY, z = mz,
                accentArgb = 0xFFCE93D8.toInt(),
                dodecagramTone = 9,
                wispRoleTitle = "Harmonic Web Lumina",
                renderY = spiderY,
                undulationPhaseRad = 3.768f,
            )
        )
        val anaX = wx * 0.84f; val anaZ = wz * 0.84f
        val anaY = fieldRegistry.terrainHeightAt(anaX, anaZ) + 1.08f
        entities.add(
            KeystoneEntityState(
                id = "vesper_lumina",
                name = "Vesper Lumina",
                archetype = "Perimeter Sentinel",
                protocolBinding = "Border Mode Guard",
                x = anaX, y = anaY, z = anaZ,
                accentArgb = 0xFFD9C598.toInt(),
                dodecagramTone = 11,
                wispRoleTitle = "Reed Sentinel Lumina",
                renderY = anaY,
                undulationPhaseRad = 5.024f,
            )
        )

        plumeParticles.clear()
        for (i in 0 until 54) {
            plumeParticles.add(createSeededPlumeParticle(i, wx, wy, wz))
        }

        // Seed 4 Native Articulated Fauna Structural Multigraphs (Adult Doe, Growing Juvenile Fawn, Raven, Riparian Serpent)
        animalGraphs.clear()
        animalGraphs.add(
            SanctuaryAnimalFactory.buildColumbianBlackTailedDeer(
                animalId = "deer_doe_01",
                displayName = "Sitka Doe",
                maturity = 1.00f,
                startX = wx * 0.40f,
                startZ = wz * 0.42f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildColumbianBlackTailedDeer(
                animalId = "deer_fawn_02",
                displayName = "Alder Fawn",
                maturity = 0.56f,
                startX = wx * 0.46f,
                startZ = wz * 0.48f,
                socialAnchorId = "deer_doe_01",
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildSanctuaryRaven(
                animalId = "raven_corvus_03",
                displayName = "Cairn Raven",
                startX = wx * 0.68f,
                startZ = wz * 0.36f,
            )
        )
        animalGraphs.add(
            GroveWalkableStairsAndPerchedOwl.buildSanctuaryOwl(
                animalId = "owl_barred_20",
                displayName = "Barred Owl",
                speciesId = "strix_varia",
                primaryCoatArgb = 0xFF6B5B4A.toInt(),
                accentCoatArgb = 0xFFD8CEBC.toInt(),
                startX = wx * 0.56f,
                startZ = wz * 0.40f,
            )
        )
        animalGraphs.add(
            GroveWalkableStairsAndPerchedOwl.buildSanctuaryOwl(
                animalId = "owl_barn_21",
                displayName = "Canyon Barn Owl",
                speciesId = "tyto_alba",
                primaryCoatArgb = 0xFFD9C3A3.toInt(),
                accentCoatArgb = 0xFFF7F2E8.toInt(),
                startX = wx * 0.54f,
                startZ = wz * 0.38f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildCascadeRedFox(
                animalId = "fox_cascade_05",
                displayName = "Cascade Fox",
                startX = wx * 0.62f,
                startZ = wz * 0.56f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildGreatBlueHeron(
                animalId = "heron_pond_06",
                displayName = "Pond Heron",
                startX = wx * 0.25f,
                startZ = wz * 0.26f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildMeadowCottontailBunny(
                animalId = "bunny_meadow_07",
                displayName = "Meadow Rabbit",
                startX = wx * 0.54f,
                startZ = wz * 0.60f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildRiparianSerpent(
                animalId = "serpent_riparian_04",
                displayName = "Hollow Garter",
                startX = wx * 0.34f,
                startZ = wz * 0.66f,
            )
        )
        animalGraphs.add(
            GroveTurtleFactory.buildWesternPondTurtle(
                animalId = "turtle_pond_08",
                displayName = "Meadow Turtle",
                startX = wx * 0.38f,
                startZ = wz * 0.38f,
            )
        )
        animalGraphs.add(
            GroveSanctuaryFaunaUpgrades.buildGreenAnaconda(
                animalId = "anaconda_sanctuary_09",
                displayName = "Sanctuary Anaconda",
                startX = wx * 0.37f,
                startZ = wz * 0.57f,
            )
        )
        animalGraphs.add(
            GroveSanctuaryFaunaUpgrades.buildMesoamericanPuma(
                animalId = "puma_meso_10",
                displayName = "Mesoamerican Puma",
                startX = wx * 0.62f,
                startZ = wz * 0.44f,
            )
        )
        animalGraphs.add(
            GroveSanctuaryFaunaUpgrades.buildGreaterRoadrunner(
                animalId = "roadrunner_desert_11",
                displayName = "Chaparral Roadrunner",
                startX = wx * 0.56f,
                startZ = wz * 0.52f,
            )
        )
        animalGraphs.add(
            GroveSanctuaryFaunaUpgrades.buildGreaterRoadrunner(
                animalId = "roadrunner_desert_12",
                displayName = "Mesa Roadrunner",
                startX = wx * 0.44f,
                startZ = wz * 0.62f,
            )
        )
        // Richer native habitat companions & playful social pairs (Douglas Squirrels, Fox Kit, Desert Kit Fox, Bayou Egret, Kyoto Sika Deer, Andean Fox!)
        animalGraphs.add(
            SanctuaryAnimalFactory.buildDouglasSquirrel(
                animalId = "squirrel_douglas_13",
                displayName = "Cedar Squirrel",
                startX = wx * 0.48f,
                startZ = wz * 0.44f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildDouglasSquirrel(
                animalId = "squirrel_douglas_14",
                displayName = "Pine Squirrel",
                startX = wx * 0.52f,
                startZ = wz * 0.47f,
                socialAnchorId = "squirrel_douglas_13",
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildCascadeRedFox(
                animalId = "fox_kit_15",
                displayName = "Ember Fox Kit",
                startX = wx * 0.65f,
                startZ = wz * 0.59f,
            ).apply {
                applyDevelopmentalMaturity(0.68f)
                socialAnchorAnimalId = "fox_cascade_05"
            }
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildDesertCoyote(
                animalId = "coyote_desert_16",
                displayName = "Sonoran Coyote",
                startX = wx * 0.58f,
                startZ = wz * 0.46f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildDesertJackrabbit(
                animalId = "jackrabbit_desert_22",
                displayName = "Black-Tailed Jackrabbit",
                startX = wx * 0.62f,
                startZ = wz * 0.50f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildAfricanSavannaImpala(
                animalId = "impala_savanna_31",
                displayName = "Serengeti Impala",
                maturity = 0.96f,
                startX = wx * 0.44f,
                startZ = wz * 0.48f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildAfricanBlackBackedJackal(
                animalId = "jackal_savanna_32",
                displayName = "Black-Backed Jackal",
                startX = wx * 0.60f,
                startZ = wz * 0.52f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildAfricanSavannaHare(
                animalId = "hare_savanna_33",
                displayName = "Savanna Hare",
                startX = wx * 0.54f,
                startZ = wz * 0.58f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildAfricanLeopardTortoise(
                animalId = "tortoise_leopard_34",
                displayName = "Leopard Tortoise",
                startX = wx * 0.41f,
                startZ = wz * 0.56f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildAfricanCrownedCrane(
                animalId = "crane_savanna_35",
                displayName = "Grey Crowned Crane",
                startX = wx * 0.34f,
                startZ = wz * 0.34f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildIndianChitalDeer(
                animalId = "chital_india_36",
                displayName = "Chital Spotted Deer",
                maturity = 0.94f,
                startX = wx * 0.45f,
                startZ = wz * 0.44f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildIndianBengalFox(
                animalId = "fox_bengal_37",
                displayName = "Bengal Fox",
                startX = wx * 0.58f,
                startZ = wz * 0.54f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildIndianStarTortoise(
                animalId = "tortoise_star_38",
                displayName = "Indian Star Tortoise",
                startX = wx * 0.40f,
                startZ = wz * 0.50f,
            )
        )
        animalGraphs.add(
            SenviaSavannaIndiaAndCompositeRelief.buildIndianPeafowl(
                animalId = "peafowl_india_39",
                displayName = "Indian Peafowl",
                startX = wx * 0.48f,
                startZ = wz * 0.56f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildBayouGreatEgret(
                animalId = "egret_bayou_17",
                displayName = "Bayou Snowy Egret",
                startX = wx * 0.34f,
                startZ = wz * 0.30f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildKyotoSikaDeer(
                animalId = "deer_sika_18",
                displayName = "Arashiyama Sika",
                startX = wx * 0.44f,
                startZ = wz * 0.46f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildKyotoSikaDeer(
                animalId = "deer_sika_fawn_21",
                displayName = "Bamboo Sika Fawn",
                startX = wx * 0.48f,
                startZ = wz * 0.49f,
            ).apply {
                applyDevelopmentalMaturity(0.58f)
                socialAnchorAnimalId = "deer_sika_18"
            }
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildAndeanCulpeoFox(
                animalId = "fox_culpeo_19",
                displayName = "Andean Culpeo Fox",
                startX = wx * 0.55f,
                startZ = wz * 0.48f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildAndeanCulpeoFox(
                animalId = "fox_culpeo_mate_24",
                displayName = "Fjord Culpeo Mate",
                startX = wx * 0.59f,
                startZ = wz * 0.52f,
            ).apply { socialAnchorAnimalId = "fox_culpeo_19" }
        )
        // Additional natural biome companions & social play pairs across every locale!
        animalGraphs.add(
            SanctuaryAnimalFactory.buildMeadowCottontailBunny(
                animalId = "bunny_clover_20",
                displayName = "Clover Cottontail",
                startX = wx * 0.57f,
                startZ = wz * 0.63f,
            ).apply { socialAnchorAnimalId = "bunny_meadow_07" }
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildCoastalRiverOtter(
                animalId = "otter_salish_25",
                displayName = "Salish River Otter",
                startX = wx * 0.31f,
                startZ = wz * 0.36f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildCoastalRiverOtter(
                animalId = "otter_estuary_26",
                displayName = "Estuary Otter Pup",
                startX = wx * 0.34f,
                startZ = wz * 0.40f,
                socialAnchorId = "otter_salish_25",
            ).apply { applyDevelopmentalMaturity(0.76f) }
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildAlpineSnowshoeHare(
                animalId = "hare_alpine_27",
                displayName = "Alpine Snowshoe Hare",
                startX = wx * 0.49f,
                startZ = wz * 0.56f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildAlpineSnowshoeHare(
                animalId = "hare_frost_28",
                displayName = "Frost Meadow Hare",
                startX = wx * 0.53f,
                startZ = wz * 0.59f,
                socialAnchorId = "hare_alpine_27",
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildSonoranDesertTortoise(
                animalId = "tortoise_sonoran_29",
                displayName = "Sonoran Tortoise",
                startX = wx * 0.42f,
                startZ = wz * 0.48f,
            )
        )
        animalGraphs.add(
            GroveSanctuaryFaunaUpgrades.buildMesoamericanPuma(
                animalId = "puma_cub_23",
                displayName = "Jungle Puma Cub",
                startX = wx * 0.65f,
                startZ = wz * 0.47f,
            ).apply {
                applyDevelopmentalMaturity(0.64f)
                socialAnchorAnimalId = "puma_meso_10"
            }
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildTropicalCoati(
                animalId = "coati_temple_30",
                displayName = "Temple Coati",
                startX = wx * 0.47f,
                startZ = wz * 0.52f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildTropicalCoati(
                animalId = "coati_canopy_31",
                displayName = "Canopy Coati",
                startX = wx * 0.51f,
                startZ = wz * 0.55f,
                socialAnchorId = "coati_temple_30",
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildPatagonianGuanaco(
                animalId = "guanaco_patagonia_32",
                displayName = "Patagonian Guanaco",
                maturity = 1.0f,
                startX = wx * 0.42f,
                startZ = wz * 0.44f,
            )
        )
        animalGraphs.add(
            SanctuaryAnimalFactory.buildPatagonianGuanaco(
                animalId = "guanaco_chulengo_33",
                displayName = "Guanaco Chulengo",
                maturity = 0.62f,
                startX = wx * 0.46f,
                startZ = wz * 0.47f,
                socialAnchorId = "guanaco_patagonia_32",
            )
        )
        activeSprites.seedSprites(fieldRegistry, treeEntities)
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, microEcology.currentSeason)
        skyClouds.resetSky(microEcology.currentSeason)
        microEcology.seedForestFloorEcology(fieldRegistry, treeEntities)
        fractalGrowthSolver.activeSeason = microEcology.currentSeason
        grownSeasonsCount = 0

        // Initial closed-loop coupling pass: build LOD trees & deposit canopy LAD, then advance 8 coupled PDE steps
        ecologySolver.initializeMicroclimateProbes(fieldRegistry)
        resolutionHierarchy.evaluateWorld(fieldRegistry, steward, treeEntities, animalGraphs, dt = 0.04f)
        fractalGrowthSolver.step(fieldRegistry, treeEntities, steward, dt = 0.04f, forceFullRebuild = true, rhpManager = resolutionHierarchy)
        for (ag in animalGraphs) {
            if (ag.species.speciesId.contains("strix_varia") || ag.species.speciesId.contains("tyto_alba")) {
                GroveWalkableStairsAndPerchedOwl.snapBirdToRealTreeLimb(ag, fieldRegistry, treeEntities, preferredNearCenter = true)
            }
        }
        volumetricCycle.seedSubstratesBugsAndCycle(fieldRegistry, treeEntities, microEcology, animalGraphs)
        floraAndCollisions.seedBushesAndCloverPatches(fieldRegistry, treeEntities, volumetricCycle.basaltBoulders, sanctuaryArtifacts)
        floraAndCollisions.woodlandBushes.removeAll { b -> sanctuaryArchitecture.isInsideWalkwayOrPlinth(b.x, b.z, marginM = 0.55f) }
        val initExtX = fieldRegistry.worldExtentX()
        val initExtZ = fieldRegistry.worldExtentZ()
        for (bIdx in volumetricCycle.basaltBoulders.indices) {
            val b = volumetricCycle.basaltBoulders[bIdx]
            if (GroveSanctuaryTrailNetwork.distanceToTrailCenterM(
                    b.x, b.z, initExtX, initExtZ,
                    stoneGroveLibrary.presentInSector, stoneGroveLibrary.centerX, stoneGroveLibrary.centerZ,
                    kyotoTeahouse.presentInSector, kyotoTeahouse.centerX, kyotoTeahouse.centerZ,
                ) < 1.15f
            ) {
                volumetricCycle.basaltBoulders[bIdx] = b.copy(
                    x = (b.x + 2.8f).coerceIn(2.2f, initExtX - 2.2f),
                    z = (b.z + 2.6f).coerceIn(2.2f, initExtZ - 2.2f),
                )
            }
        }
        integralCalculusHub.resetAllGates()
        dewAndRainEngine.seedFlowerDewAndTopographicBasins(
            reg = fieldRegistry,
            cloverPatches = floraAndCollisions.cloverPatches,
            bunchgrasses = microEcology.bunchgrasses,
            woodlandBushes = floraAndCollisions.woodlandBushes,
            boulders = volumetricCycle.basaltBoulders,
            fallenBranches = microEcology.fallenBranches,
        )
        logarithmicFlora.seedLogarithmicFernsAndReeds(fieldRegistry, sanctuaryArchitecture, treeEntities)
        wildlifePostures.states.clear()
        thirdPersonRig.snapBehindSteward(steward, fieldRegistry, volumetricCycle, resolutionHierarchy.activeCameraZoom)
        lightRegistry.seedCanonicalSanctuaryLights(fieldRegistry)
        SenviaWorldHeritageAndSiteGrading.gradeAllSanctuaryStructurePadsAndSyncObjects(this)
        cleanRayTracer.rebuildBvh(fieldRegistry, treeEntities, volumetricCycle, animalGraphs, steward, microEcology.currentSeason)
        fieldRegistry.energyLedger.resetBaseline(fieldRegistry.computeTotalStoredEnergyJoules())
        for (warmStep in 0 until 8) {
            stepSimulation()
        }
    }

    private fun createSeededPlumeParticle(index: Int, wx: Float, wy: Float, wz: Float): ThermalPlumeParticle {
        val anchorX = if (index % 3 == 0) wx * 0.24f else if (index % 3 == 1) wx * 0.56f else wx * 0.26f
        val anchorZ = if (index % 3 == 0) wz * 0.76f else if (index % 3 == 1) wz * 0.64f else wz * 0.27f
        val angle = index * GOLDEN_ANGLE_RAD
        val rad = 0.20f + 1.15f * ((index % 7) / 7.0f)
        val px = (anchorX + rad * cos(angle)).coerceIn(0.4f, wx - 0.4f)
        val pz = (anchorZ + rad * sin(angle)).coerceIn(0.4f, wz - 0.4f)
        val surfY = fieldRegistry.terrainHeightAt(px, pz)
        val py = (surfY + 0.25f + (wy * 0.55f) * ((index % 11) / 11.0f)).coerceIn(0.3f, wy - 0.25f)
        return ThermalPlumeParticle(
            x = px,
            y = py,
            z = pz,
            tempC = solver.sampleTemperatureWorld(px, py, pz),
            life = 0.25f + 0.75f * ((index * 5) % 13) / 13.0f,
        )
    }

    fun evaluateSigmoidFidelity(xNorm: Float, model: SigmoidFidelityModel = sigmoidModel): Float {
        val x = xNorm.coerceIn(0.001f, 1.0f)
        return when (model) {
            SigmoidFidelityModel.LOGISTIC -> (1.0f / (1.0f + exp(-7.0f * (x - 0.45f)))).coerceIn(0f, 1f)
            SigmoidFidelityModel.FOUR_PARAM_LOGISTIC -> {
                val a = 0.06f
                val d = 0.98f
                val c = 0.45f
                val b = 3.4f
                (d + (a - d) / (1.0f + (x / c).pow(b))).coerceIn(0f, 1f)
            }
            SigmoidFidelityModel.GOMPERTZ -> {
                val a = 0.05f
                val d = 0.98f
                val b = 5.5f
                val c = 0.38f
                (a + (d - a) * exp(-exp(-b * (x - c)))).coerceIn(0f, 1f)
            }
        }
    }

    fun computeSurfaceTension(temperatureCelsius: Float, pressureAtm: Float = 1.013f): Float {
        val gamma0 = 0.0728f
        val tc = 647.0f
        val tempK = (temperatureCelsius + 273.15f).coerceIn(250f, 640f)
        val tempFactor = max(0.0f, 1.0f - tempK / tc)
        return gamma0 * tempFactor.pow(1.25f) * (1.0f + 0.01f * (pressureAtm - 1.0f))
    }

    private fun computeInitialDropletRadius(flowRate: Float): Float =
        0.03f + 0.02f * tanh(flowRate)

    private fun computeSeasonalFactor(simTime: Float): Float {
        val phase = (simTime * 0.05f + 2.2f) % 4.0f
        return when {
            phase < 1.0f -> 1.2f
            phase < 2.0f -> 1.0f
            phase < 3.0f -> 0.82f
            else -> 0.65f
        }
    }


    /**
     * Advances multi-cohort tree growth along live physical light/moisture/nutrient/stress gradients
     * (sprouting taller saplings, wider crowns, and deeper hydrotropic tap-roots) while resetting the
     * EnvironmentalEnergyLedger baseline to the new biomass thermal capacity so 0.0 J artificial drift occurs.
     */
    @Synchronized
    fun cycleSolarChronometryMode() {
        solarTracker.chronometer.mode = solarTracker.chronometer.mode.nextMode()
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, microEcology.currentSeason)
        fogEngine.step(fieldRegistry, solarTracker.chronometer, skyClouds, 0.05f)
    }

    @Synchronized
    fun advanceSolarClockHours(deltaHours: Float) {
        solarTracker.chronometer.advanceManualHours(deltaHours)
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, microEcology.currentSeason)
        fogEngine.step(fieldRegistry, solarTracker.chronometer, skyClouds, 0.08f)
    }

    fun cycleSeason(): GroveSeason {
        val realSeason = GroveCalendarPhenology.currentRealSeason()
        val next: GroveSeason = if (microEcology.calendarSynced) {
            // Switch from Live Calendar -> next manual preview season
            val preview = microEcology.currentSeason.nextSeason()
            microEcology.setManualSeason(preview)
            preview
        } else {
            val candidate = microEcology.currentSeason.nextSeason()
            if (candidate == realSeason) {
                // Full cycle completed -> snap back to live real-world calendar date!
                microEcology.syncToRealCalendar()
                microEcology.currentSeason
            } else {
                microEcology.setManualSeason(candidate)
                candidate
            }
        }
        fractalGrowthSolver.activeSeason = next
        fractalGrowthSolver.activePhenology = microEcology.phenology
        fractalGrowthSolver.seasonalFoliageDensity = (0.28f + 0.72f * microEcology.phenology.leafExpansion01).coerceIn(0.28f, 1.0f)
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, next)
        microEcology.recomputeLiveLeafCensus(treeEntities)
        resolutionHierarchy.evaluateWorld(fieldRegistry, steward, treeEntities, animalGraphs, dt = 0.05f)
        fractalGrowthSolver.step(fieldRegistry, treeEntities, steward, dt = 0.12f, forceFullRebuild = true, rhpManager = resolutionHierarchy)
        fieldRegistry.syncFloatViewsFromThermodynamicState()
        fieldRegistry.energyLedger.resetBaseline(fieldRegistry.computeTotalStoredEnergyJoules())
        return next
    }

    @Synchronized
    fun cycleBarometricPressure(): GroveBarometricPreset {
        val next = volumetricCycle.barometricPreset.nextPreset()
        volumetricCycle.barometricPreset = next
        volumetricCycle.recomputeAllVolumesDensitiesAndMasses(fieldRegistry, treeEntities, animalGraphs, microEcology)
        return next
    }

    @Synchronized
    fun cycleDimensionalModelMode(): GroveDimensionalModelMode {
        val next = volumetricCycle.dimensionalMode.nextMode()
        volumetricCycle.dimensionalMode = next
        return next
    }

    @Synchronized
    fun cycleShaderMode(): GroveShaderProgramMode {
        val next = rasterEffects.shaderMode.nextMode()
        rasterEffects.shaderMode = next
        return next
    }

    @Synchronized
    fun cycleDisplayFidelityProfile(): GroveDisplayFidelityProfile {
        val next = rasterEffects.toneProfile.nextProfile()
        rasterEffects.toneProfile = next
        return next
    }

    @Synchronized
    fun cycleLightRigPreset(): GroveLightRigPreset {
        val next = lightRegistry.lightRigPreset.nextPreset()
        lightRegistry.lightRigPreset = next
        lightRegistry.updateLightSources(
            registry = fieldRegistry,
            solar = solarTracker,
            sky = skyClouds,
            vol = volumetricCycle,
            steward = steward,
            sanctuaryCandleLit = sanctuaryCandleLit,
            lunarPhase = lunarPhase,
            emissiveCoupling = emissiveCoupling,
            ambientTempC = solver.ambientTemperature,
            avgTempC = solver.avgTemperature,
            simTimeSec = solver.simTimeSec,
        )
        cleanRayTracer.traceLightingAndPondReflections(
            registry = fieldRegistry,
            lights = lightRegistry,
            vol = volumetricCycle,
            rhp = resolutionHierarchy,
            camWorldX = steward.x,
            camWorldY = steward.y + steward.eyeHeightM,
            camWorldZ = steward.z,
        )
        return next
    }

    @Synchronized
    fun cycleRayTraceMirrorMode(): GroveRayTraceMirrorMode {
        val next = cleanRayTracer.mirrorMode.nextMode()
        cleanRayTracer.mirrorMode = next
        cleanRayTracer.traceLightingAndPondReflections(
            registry = fieldRegistry,
            lights = lightRegistry,
            vol = volumetricCycle,
            rhp = resolutionHierarchy,
            camWorldX = steward.x,
            camWorldY = steward.y + steward.eyeHeightM,
            camWorldZ = steward.z,
        )
        return next
    }

    @Synchronized
    fun cycleRasterEffectMode(): GroveRasterEffectMode {
        val next = rasterEffects.rasterMode.nextMode()
        rasterEffects.rasterMode = next
        return next
    }

    @Synchronized
    fun cycleThirdPersonFraming(): ThirdPersonFramingPreset {
        val next = thirdPersonRig.framingPreset.nextPreset()
        thirdPersonRig.framingPreset = next
        thirdPersonRig.updateRig(steward, fieldRegistry, volumetricCycle, resolutionHierarchy.activeCameraZoom, userDraggingLook = false)
        return next
    }

    @Synchronized
    fun cycleWeatherMode(): GroveWeatherMode {
        val next = skyClouds.weatherMode.nextMode()
        skyClouds.weatherMode = next
        GroveStormWindAndRainEngine.manualWindBoostPreset = when (next) {
            GroveWeatherMode.TEMPEST_GALE -> 2
            GroveWeatherMode.HEAVY_SQUALL -> 1
            else -> 0
        }
        when (next) {
            GroveWeatherMode.CLEAR_DAWN_DEW -> {
                // Crisp sunlit early morning ABOVE the horizon so dawn dew gleams without dropping into darkness
                diurnalPhase = 0.29f
            }
            GroveWeatherMode.AUTO_HYDROLOGICAL -> {
                if (diurnalPhase < 0.34f) diurnalPhase = 0.48f
            }
            else -> Unit
        }
        skyClouds.resetSky(microEcology.currentSeason)
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, microEcology.currentSeason)
        return next
    }

    @Synchronized
    fun cycleSnowfallIntensity(): GroveSnowfallIntensity {
        if (!SenviaNoaaBiomeAndWorldManager.canExperienceWinterSnow()) {
            skyClouds.seedSnowAccumulationForPreset(GroveSnowfallIntensity.NONE)
            return GroveSnowfallIntensity.NONE
        }
        val next = skyClouds.snowfallIntensity.nextIntensity()
        if (next != GroveSnowfallIntensity.NONE && microEcology.currentSeason != GroveSeason.WINTER_DORMANCY) {
            microEcology.currentSeason = GroveSeason.WINTER_DORMANCY
            SenviaNoaaBiomeAndWorldManager.activeSeason = GroveSeason.WINTER_DORMANCY
        }
        skyClouds.seedSnowAccumulationForPreset(next)
        skyClouds.resetSky(microEcology.currentSeason)
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, microEcology.currentSeason)
        return next
    }

    @Synchronized
    fun advanceTreeGrowthSeason(seasons: Float = 1.0f) {
        val s = seasons.coerceIn(0.2f, 5.0f)
        for (tree in treeEntities) {
            val g = tree.currentPhysicalState.growthPotentialG.coerceIn(0.62f, 1.0f)
            val ageFactor = when {
                tree.maturityScale < 0.75f -> 0.16f
                tree.maturityScale < 1.15f -> 0.12f
                tree.maturityScale < 1.50f -> 0.09f
                else -> 0.06f
            }
            val nextScale = (tree.maturityScale + ageFactor * g * s).coerceIn(0.45f, 1.85f)
            tree.maturityScale = max(tree.peakMaturityScale, nextScale)
            tree.peakMaturityScale = tree.maturityScale
            tree.growthRemodelStage += 1
            tree.seasonsOfBranches = (tree.seasonsOfBranches + max(1, s.roundToInt())).coerceAtMost(48)
            tree.treeAgeYears = (tree.treeAgeYears + 1.5f * s).coerceAtMost(320f)
            // Remodel crown scaffolds across golden-angle azimuth & upward solar foraging so +Grow Trees visibly reshapes limbs
            val goldenStep = 0.24f * s
            val cg = cos(goldenStep)
            val sg = sin(goldenStep)
            for (epIdx in tree.canopyEndpoints.indices) {
                val ep = tree.canopyEndpoints[epIdx]
                val altSign = if ((epIdx and 1) == 0) 1f else -1f
                val rx = ep.dirX * cg - ep.dirZ * sg * altSign
                val rz = ep.dirX * sg * altSign + ep.dirZ * cg
                val ry = (ep.dirY + 0.04f).coerceIn(0.24f, 0.94f)
                val inv = 1.0f / sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1.0e-4f)
                ep.dirX = rx * inv
                ep.dirY = ry * inv
                ep.dirZ = rz * inv
                ep.vigor = (ep.vigor + 0.04f * g).coerceIn(0.55f, 1.32f)
            }
            tree.accumulateSolarAndBranchSag(solarTracker, microEcology.currentSeason, solarIrradianceWPerM2, dt = 0.8f * s)
        }
        // Advancing a full growth season naturally sheds one senescent heavy lower limb onto the forest floor to feed humus & fungi!
        val candidateOldTree = treeEntities.maxByOrNull { it.treeAgeYears * it.maxBranchLoadRatio }
        if (candidateOldTree != null && candidateOldTree.maturityScale > 0.92f) {
            microEcology.shedBranchFromTree(candidateOldTree, fieldRegistry)
        }
        microEcology.recomputeLiveLeafCensus(treeEntities)
        updateCanopyAndCrownShyness(dt = 0.1f)
        resolutionHierarchy.evaluateWorld(fieldRegistry, steward, treeEntities, animalGraphs, dt = 0.08f)
        fractalGrowthSolver.step(fieldRegistry, treeEntities, steward, dt = 0.35f * s, forceFullRebuild = true, rhpManager = resolutionHierarchy)
        fieldRegistry.syncFloatViewsFromThermodynamicState()
        fieldRegistry.energyLedger.resetBaseline(fieldRegistry.computeTotalStoredEnergyJoules())
        grownSeasonsCount += 1
    }

    @Synchronized
    fun commandStewardWalkTo(targetWorldX: Float, targetWorldZ: Float) {
        val wx = solver.worldExtentX()
        val wz = solver.worldExtentZ()
        var tx = targetWorldX.coerceIn(0.12f, wx - 0.12f)
        var tz = targetWorldZ.coerceIn(0.12f, wz - 0.12f)
        // If tapping the Stone Grove Library exterior wall/roof from outside, route smoothly to its open front portal!
        if (stoneGroveLibrary.presentInSector) {
            val lx = stoneGroveLibrary.centerX
            val lz = stoneGroveLibrary.centerZ
            val tapInLib = abs(tx - lx) <= 3.16f && abs(tz - lz) <= 2.48f
            val stewOutside = abs(steward.x - lx) > 2.85f || abs(steward.z - lz) > 2.25f
            val tapNearDoor = abs(tx - lx) <= 0.95f && tz >= lz + 1.55f
            if (tapInLib && stewOutside && !tapNearDoor) {
                tx = lx
                tz = (lz + 2.95f).coerceIn(0.12f, wz - 0.12f)
            }
        }
        val routed = SenviaEnterableBuildingInteriors.routeTapTargetAroundWalls(this, tx, tz)
        tx = routed.first
        tz = routed.second
        steward.targetX = tx
        steward.targetZ = tz
        steward.hasTapTarget = true
    }

    @Synchronized
    fun setThumbstickAxes(forward: Float, turn: Float, strafe: Float = 0f) {
        stickForwardInput = forward.coerceIn(-1f, 1f)
        stickTurnInput = turn.coerceIn(-1f, 1f)
        stickStrafeInput = strafe.coerceIn(-1f, 1f)
    }

    @Synchronized
    fun moveStewardAndInteract(
        worldX: Float,
        worldY: Float,
        worldZ: Float,
        dt: Float,
        injectHeatDelta: Float = 0f,
        impulseX: Float = 0f,
        impulseY: Float = 0f,
        impulseZ: Float = 0f,
        spawnDroplet: Boolean = false,
    ) {
        val wx = solver.worldExtentX()
        val wy = solver.worldExtentY()
        val wz = solver.worldExtentZ()
        val clampedX = worldX.coerceIn(0.45f, wx - 0.45f)
        val clampedY = worldY.coerceIn(0.25f, wy - 0.25f)
        val clampedZ = worldZ.coerceIn(0.45f, wz - 0.45f)

        if (abs(injectHeatDelta) > 0.01f) {
            solver.addHeat(clampedX, clampedY, clampedZ, injectHeatDelta, 0.95f)
        }
        if (abs(impulseX) + abs(impulseY) + abs(impulseZ) > 0.001f) {
            solver.addImpulse(clampedX, clampedY, clampedZ, impulseX, impulseY, impulseZ, 1.05f)
        }
        if (spawnDroplet) {
            val nm = SeasonalDroplet.MNEMONIC_NAMES[(solver.stepCount.toInt()) % SeasonalDroplet.MNEMONIC_NAMES.size]
            if (droplets.size >= 16) {
                droplets.removeAt(0)
            }
            droplets.add(
                SeasonalDroplet(
                    name = nm,
                    x = clampedX,
                    y = wy * 0.88f,
                    z = clampedZ,
                    vx = 0f,
                    vy = -0.85f,
                    vz = 0f,
                    radius = computeInitialDropletRadius(1.1f),
                    stateIndex = 0,
                )
            )
            GroveSoundSynthesizer.triggerDodecagramTone((clampedX * 2f + clampedZ * 3f).toInt(), 0.72f)
        }
        updateZonesFromStewardProximity(userEngagementBoost = 0.04f)
    }

    @Synchronized
    fun pulseHearthNow(extraTemp: Float = 8.0f) {
        val candle = sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" }
        val cx = candle?.x ?: (solver.worldExtentX() * 0.24f)
        val cz = candle?.z ?: (solver.worldExtentZ() * 0.76f)
        val cy = (candle?.y ?: 0.6f) + 0.55f
        solver.addHeat(cx, cy, cz, extraTemp, 0.95f)
        GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.75f)
    }

    /**
     * Executes one complete coupled 4-solver timestep across GroveFieldRegistry:
     *   1. PhysicsSolver -> Newtonian kinematics, terrain height/slope collision, wind bending stress sigma
     *   2. ThermoFluidSolver (AirThermoSolver) -> 6-field PDEs + Beer-Lambert solar + latent heat + Energy Ledger audit
     *   3. FractalGrowthSolver -> Tap-Root & Canopy gradient growth G(x,t) + LOD 1..4 regeneration + LAD/water writeback
     *   4. EcologySolver -> Emergent microclimates, autumn leaf-litter nutrient cycling, Keystone Entities
     */
    private var lastKinematicsStepNs: Long = 0L
    private var perfSubstepCounter: Long = 0L // Glyphstream source initialized above init

    @Synchronized
    fun stepSimulation() {
        val stepT0Ns = android.os.SystemClock.elapsedRealtimeNanos()
        perfSubstepCounter++
        val dtHint = solver.currentDt.coerceIn(0.005f, 0.035f)
        // Real elapsed wall-clock time since the previous step (the step interval varies 11-42 ms with the FPS preset and
        // load), clamped so a pause/resume or a long GC never produces a huge physics step. Animals and the Steward
        // therefore move at true speed instead of running 0.85x-3x depending on frame cost.
        val nowKinNs = android.os.SystemClock.elapsedRealtimeNanos()
        val rawKinDt = if (lastKinematicsStepNs == 0L) 0.036f else ((nowKinNs - lastKinematicsStepNs) / 1.0e9f)
        lastKinematicsStepNs = nowKinNs
        val visualKinematicsDt = rawKinDt.coerceIn(0.010f, 0.055f)

        // 0) Natural Oscillator 3D East->South->West Solar Traversal + Inferred Relative-Space Cloud Optical Attenuation
        diurnalPhase = (diurnalPhase + dtHint * 0.0045f) % 1.0f
        lunarPhase = (lunarPhase + dtHint * 0.0015f) % 1.0f
        run {
            // Live-clock mode: the ecology, fauna schedules and lunar phase follow the real local solar time and the real Moon.
            val chrono = solarTracker.chronometer
            if (chrono.mode == SolarChronometryMode.LIVE_WALL_CLOCK_SYNC) {
                diurnalPhase = (chrono.localClockHours / 24.0f).coerceIn(0.0f, 0.99999f)
                chrono.skySnapshot?.let { lunarPhase = it.moonPhase.phase01.toFloat().coerceIn(0.0f, 0.99999f) }
            }
        }
        fractalGrowthSolver.activeSeason = microEcology.currentSeason
        fractalGrowthSolver.activePhenology = microEcology.phenology
        solarTracker.updateFromDiurnalAndSeason(diurnalPhase, microEcology.currentSeason)
        val cloudTrans = skyClouds.cloudOpticalTransmission
        solarIrradianceWPerM2 = (solarTracker.clearSkyBeamWPerM2 * cloudTrans).coerceIn(32f, 820f)
        solarIrradianceNorm = (solarIrradianceWPerM2 / 720.0f).coerceIn(0.06f, 1.0f)
        val solarZenithCos = if (solarTracker.sunAboveHorizon) sin(solarTracker.solarElevationRad).coerceIn(0.15f, 0.98f) else 0.15f
        sigmoidFidelityValue = evaluateSigmoidFidelity(solarIrradianceNorm, sigmoidModel)
        if (GroveOriginAndDodecagramSanctuary.latticeResonance01 <= 0.35f) {
            activeDodecagramSegment = ((diurnalPhase * 12.0f).toInt()) % 12
        }
        GroveOriginAndDodecagramSanctuary.stepOriginAndDodecagramResonance(this, dtHint)

        val quarter = ((diurnalPhase * 4.0f).toInt()) % 4
        if (quarter != prevDiurnalQuarter) {
            prevDiurnalQuarter = quarter
            GroveSoundSynthesizer.triggerCeremonialDrumbeat(0.55f + 0.35f * sigmoidFidelityValue)
        }

        // 1) Sync architectural camera clearance zones, ALWAYS smooth thumbstick locomotion axes, & handle Kyoto Teahouse
        thirdPersonRig.syncStructureZones(this)
        val stickSmoothA = (1.0f - exp(-10.0f * visualKinematicsDt)).coerceIn(0.05f, 1.0f)
        val turnSmoothA = (1.0f - exp(-5.2f * visualKinematicsDt)).coerceIn(0.04f, 0.28f)
        smoothStickForward += (stickForwardInput - smoothStickForward) * stickSmoothA
        smoothStickTurn += (stickTurnInput - smoothStickTurn) * turnSmoothA
        if (kyotoTeahouse.presentInSector) {
            val teaDist = hypot(steward.x - kyotoTeahouse.centerX, steward.z - kyotoTeahouse.centerZ)
            if (teaDist < 9.0f) GroveSoundSynthesizer.triggerKyotoWindChime(teaDist)
        }
        if (steward.isSittingForTea && kyotoTeahouse.presentInSector) {
            val stickMag = hypot(smoothStickForward, stickStrafeInput)
            val farTap = steward.hasTapTarget && hypot(steward.targetX - steward.x, steward.targetZ - steward.z) > 1.35f
            if (stickMag > 0.24f || farTap) {
                steward.isSittingForTea = false
                steward.z = kyotoTeahouse.centerZ + 0.95f
                steward.y = fieldRegistry.terrainHeightAt(steward.x, steward.z)
            } else {
                steward.x = kyotoTeahouse.seatX()
                steward.y = kyotoTeahouse.seatY()
                steward.z = kyotoTeahouse.seatZ()
                steward.vx = 0f
                steward.vz = 0f
                val prevSipSlot = (steward.teaSessionSec / 7.0f).toInt()
                steward.teaSessionSec += visualKinematicsDt
                steward.teaCupTempC = SenviaWorldObjectRegistry.syncAndStepFromSanctuarySim(
                    dtSec = visualKinematicsDt,
                    ambientTempC = solver.ambientTemperature,
                    stewardTeaTempC = steward.teaCupTempC,
                    isSittingForTea = true,
                    hearthLit = sanctuaryCandleLit,
                    lanternLit = steward.lanternLit,
                )
                val nextSipSlot = (steward.teaSessionSec / 7.0f).toInt()
                if (nextSipSlot > prevSipSlot) {
                    steward.teaSipsTaken += 1
                    GroveSoundSynthesizer.triggerKyotoTeaCeremonySound(false)
                }
            }
        } else {
            steward.teaCupTempC = SenviaWorldObjectRegistry.syncAndStepFromSanctuarySim(
                dtSec = visualKinematicsDt,
                ambientTempC = solver.ambientTemperature,
                stewardTeaTempC = steward.teaCupTempC,
                isSittingForTea = false,
                hearthLit = sanctuaryCandleLit,
                lanternLit = steward.lanternLit,
            )
        }
        // PhysicsSolver: Steward traversal collision, pond wading drag, and tree trunk wind stress sigma
        val prevStewX = steward.x
        val prevStewZ = steward.z
        if (!steward.isSittingForTea) {
            physicsSolver.step(
                registry = fieldRegistry,
                steward = steward,
                trees = treeEntities,
                artifacts = sanctuaryArtifacts,
                stickForward = smoothStickForward,
                stickTurn = smoothStickTurn,
                stickStrafe = stickStrafeInput,
                dt = visualKinematicsDt,
            )
            SanctuaryStewardshipQuestEngine.applyPathObstacleCollision(
                this,
                SenviaNoaaBiomeAndWorldManager.sectorX,
                SenviaNoaaBiomeAndWorldManager.sectorZ,
            )
        }
        stewardSpeed = sqrt(steward.vx * steward.vx + steward.vz * steward.vz)
        anthropicCalmness = (1.0f / (1.0f + stewardSpeed * 0.55f)).coerceIn(0.12f, 1.0f)

        // 1a) ResolutionHierarchyProtocol: Multi-rate cadence (every 3rd frame) keeps steward/fauna crisp while cutting CPU load
        if (perfSubstepCounter % 3L == 1L) {
            resolutionHierarchy.evaluateWorld(fieldRegistry, steward, treeEntities, animalGraphs, visualKinematicsDt * 3f)
        }

        val candleArt = sanctuaryArtifacts.firstOrNull { it.id == "sanctuary_candle_lantern" }
        val candleLanternDryLit = effectiveCandleLanternLit
        val hearthDryLit = effectiveHearthBrazierLit
        if (candleArt != null) {
            candleArt.isLit = candleLanternDryLit
            candleArt.thermalPowerWatts = if (candleLanternDryLit) sanctuaryCandleWatts else 0f
        }
        val candleX = candleArt?.x ?: (solver.worldExtentX() * 0.24f)
        val candleZ = candleArt?.z ?: (solver.worldExtentZ() * 0.76f)
        val candleY = (candleArt?.y ?: 0.6f) + 0.55f

        if (dockBoardingCooldownSec > 0f) {
            dockBoardingCooldownSec = (dockBoardingCooldownSec - visualKinematicsDt).coerceAtLeast(0f)
        }
        if (com.senvia.workspace.sims.SenviaWorldContinuityEngine.pendingSanctuarySpawnAtSalishDock) {
            com.senvia.workspace.sims.SenviaWorldContinuityEngine.pendingSanctuarySpawnAtSalishDock = false
            if (SenviaNoaaBiomeAndWorldManager.activeBiome != GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW ||
                SenviaNoaaBiomeAndWorldManager.sectorX != 0 ||
                SenviaNoaaBiomeAndWorldManager.sectorZ != 1
            ) {
                SenviaNoaaBiomeAndWorldManager.loadOrGenerateSectorEntity(null, this, 0, 1)
            }
            val dx = fieldRegistry.worldExtentX() * 0.50f
            val dz = fieldRegistry.worldExtentZ() - 2.65f
            steward.x = dx
            steward.z = dz
            steward.y = fieldRegistry.terrainHeightAt(dx, dz) + 0.28f
            steward.vx = 0f; steward.vz = 0f
            steward.hasTapTarget = false
            steward.headingRad = -PI.toFloat() * 0.5f
            thirdPersonRig.snapBehindSteward(steward, fieldRegistry, volumetricCycle, resolutionHierarchy.activeCameraZoom)
            dockBoardingCooldownSec = 3.5f
            pendingBoardSalishBoatFromDock = false
        }

        // 1b.0) Steward Awareness, Small-Animal Bush/Shell Hiding, Clover Foraging, Resting/Sitting Schedules & Predictive Obstacle Avoidance!
        wildlifePostures.preStepStewardAwarenessAndSchedule(
            animals = animalGraphs,
            steward = steward,
            flora = floraAndCollisions,
            reg = fieldRegistry,
            simTimeSec = solver.simTimeSec,
            dt = visualKinematicsDt,
            isNight = !solarTracker.sunAboveHorizon,
            isRaining = skyClouds.isPrecipitating && !skyClouds.isWinterSnowActive(),
            isSnowing = skyClouds.isWinterSnowActive(),
            ambientTempC = solver.ambientTemperature,
            hostSim = this,
        )
        floraAndCollisions.applyPredictiveObstacleAvoidance(
            animals = animalGraphs,
            reg = fieldRegistry,
            trees = treeEntities,
            boulders = volumetricCycle.basaltBoulders,
            artifacts = sanctuaryArtifacts,
            steward = steward,
        )

        // 1b) AnimalNeuromechanicalSolver: Sense -> Affordances -> Capability-Gated Behavior -> IK/Hill Muscles -> Body-to-Grove Heat/Vapor
        val animalToGroveJ = animalSolver.stepAnimals(
            animals = animalGraphs,
            registry = fieldRegistry,
            trees = treeEntities,
            steward = steward,
            candleX = candleX,
            candleZ = candleZ,
            candleLit = candleLanternDryLit || hearthDryLit,
            dt = visualKinematicsDt,
            rhpManager = resolutionHierarchy,
        )
        fieldRegistry.pendingAnimalBioHeatJ += animalToGroveJ

        // 1b.1) Solid Non-Penetration Collisions (Steward/Fauna/Trunks/Boulders/Bushes), Contact Leaf/Petal/Dust/Splash Effects & Resting/Sitting IK!
        floraAndCollisions.stepCollisionsFloraAndEffects(
            reg = fieldRegistry,
            steward = steward,
            trees = treeEntities,
            boulders = volumetricCycle.basaltBoulders,
            artifacts = sanctuaryArtifacts,
            animals = animalGraphs,
            postureMap = wildlifePostures.states,
            pondWaves = pondWaveforms,
            dt = visualKinematicsDt,
        )
        floraAndCollisions.resolveArchitecturalAndPerimeterWalls(
            sim = this,
            prevStewardX = prevStewX,
            prevStewardZ = prevStewZ,
            dt = visualKinematicsDt,
        )
        if (StewardLanternLighting.fuelLevel01 < 0.95f) {
            val (lxAlc, lzAlc) = SanctuaryStewardshipQuestEngine.lanternPickupXZ(fieldRegistry.worldExtentX(), fieldRegistry.worldExtentZ())
            val nearAlcove = kotlin.math.hypot(steward.x - lxAlc, steward.z - lzAlc) <= 2.4f
            val nearHearth = kotlin.math.hypot(steward.x - sanctuaryArchitecture.centerX, steward.z - sanctuaryArchitecture.centerZ) <= 2.4f
            if (nearAlcove || nearHearth) {
                StewardLanternLighting.refillFuel(1.0f)
            }
        }
        StewardLanternLighting.stepFuelAndSyncState(
            steward = steward,
            hasEquippedLantern = SanctuaryStewardshipQuestEngine.hasBrassLantern,
            dtSec = visualKinematicsDt,
            simTimeSec = solver.simTimeSec,
        )
        SenviaStewardshipCraftAndScriptorium.stepTimers(visualKinematicsDt)
        StewardLanternLighting.updateWispLights(entities, solver.simTimeSec)
        if (perfSubstepCounter % 2L == 0L) {
            MushroomFootfallAndBirdPerchSystem.stepPresenceInteractions(
                reg = fieldRegistry,
                micro = microEcology,
                steward = steward,
                animals = animalGraphs,
                trees = treeEntities,
                sprites = activeSprites,
                dt = visualKinematicsDt * 2f,
            )
        }
        SanctuaryInteractiveWorldDirector.updateStewardPosition(steward)
        val p1T0Ns = android.os.SystemClock.elapsedRealtimeNanos()
        // Priority P1 (Medium-rate ambient fauna & falling leaves: full warmup on steps 1..2, then every 2nd step with 2x dt)
        val runPriorityP1 = (perfSubstepCounter <= 2L) || ((perfSubstepCounter and 1L) == 0L)
        val p1Dt = if (perfSubstepCounter <= 2L) visualKinematicsDt else (visualKinematicsDt * 2f)
        SenviaNoaaBiomeAndWorldManager.activeSeason = microEcology.currentSeason
        if (runPriorityP1) {
            SenviaNoaaBiomeAndWorldManager.updateShallowWaterVelocityField(this, p1Dt)
            pondFishSystem.stepPondFish(
                reg = fieldRegistry,
                pondWaves = pondWaveforms,
                dt = p1Dt,
                simTimeSec = solver.simTimeSec,
            )
            pondFrogSystem.stepFrogs(
                reg = fieldRegistry,
                pondWaves = pondWaveforms,
                steward = steward,
                isRaining = skyClouds.isPrecipitating,
                sunAboveHorizon = solarTracker.sunAboveHorizon,
                dt = p1Dt,
            )
            windFallingLeaves.stepFallingLeaves(
                sim = this,
                dt = p1Dt,
            )
        }
        if ((solver.stepCount % 75L) == 0L) {
            val storm01 = GroveStormWindAndRainEngine.stormIntensity01
            val rain01 = if (skyClouds.isPrecipitating) (0.35f + 0.65f * storm01) else 0f
            if (storm01 > 0.28f || rain01 > 0.20f) {
                if (Math.random() < 0.35) {
                    GroveSoundSynthesizer.triggerAmbientWindAndRainPulse(storm01, rain01)
                }
            } else if (solarTracker.sunAboveHorizon && (solver.stepCount % 225L) == 0L) {
                GroveSoundSynthesizer.triggerWoodlandBirdChirp(((solver.stepCount / 225L) and 1L).toInt())
            } else if ((solver.stepCount % 150L) == 0L) {
                val hearthDist = hypot(steward.x - sanctuaryArchitecture.centerX, steward.z - sanctuaryArchitecture.centerZ)
                val hearthProx = if (effectiveHearthBrazierLit) (1.0f - hearthDist / 10.5f).coerceIn(0f, 1f) else 0f
                val nearWaterD = fieldRegistry.waterDepthAt(steward.x, steward.z) +
                    fieldRegistry.waterDepthAt((steward.x + 2.4f).coerceAtMost(fieldRegistry.worldExtentX() - 0.5f), steward.z) +
                    fieldRegistry.waterDepthAt(steward.x, (steward.z + 2.4f).coerceAtMost(fieldRegistry.worldExtentZ() - 0.5f))
                val waterProx = (nearWaterD * 1.4f).coerceIn(0f, 0.85f)
                // Strictly restrict seashore surf ambience to the Salish Sanctuary Seashore biome!
                val seashoreProx = if (SenviaNoaaBiomeAndWorldManager.activeBiome == GroveBiomeEnvironment.COASTAL_ESTUARY_MEADOW) {
                    (0.35f + 0.55f * (steward.z / fieldRegistry.worldExtentZ().coerceAtLeast(1f))).coerceIn(0f, 0.90f)
                } else 0f
                val windAmb = (solver.avgSpeed / 6.5f).coerceIn(0f, 0.85f)
                GroveSoundSynthesizer.triggerSpatialBiomeAmbiencePulse(hearthProx, waterProx, seashoreProx, windAmb)
            }
        }
        SenviaNoaaBiomeAndWorldManager.stepRiverDynamicsAndSectorBounds(
            context = hostContextRef,
            sim = this,
            dt = visualKinematicsDt,
        )
        val activeB = SenviaNoaaBiomeAndWorldManager.activeBiome
        val livePuma = animalGraphs.firstOrNull {
            it.species.speciesId.contains("puma") && GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeB)
        }
        val liveAna = animalGraphs.firstOrNull {
            it.species.speciesId.contains("eunectes") && GroveSanctuaryFaunaUpgrades.isAnimalActiveInBiome(it, activeB)
        }
        GroveBiomesFlocksAndJungle.updateLiveJunglePredators(
            pumaX = livePuma?.rootX ?: -100f,
            pumaZ = livePuma?.rootZ ?: -100f,
            anacondaX = liveAna?.rootX ?: -100f,
            anacondaZ = liveAna?.rootZ ?: -100f,
        )
        val halfExtX = fieldRegistry.worldExtentX() * 0.5f
        val halfExtZ = fieldRegistry.worldExtentZ() * 0.5f
        GroveBiomesFlocksAndJungle.stepEcosystem(
            dt = visualKinematicsDt,
            biome = activeB,
            stewardX = steward.x - halfExtX,
            stewardZ = steward.z - halfExtZ,
            wind01 = GroveStormWindAndRainEngine.stormIntensity01.coerceAtLeast(0.22f),
        )
        GroveStormWindAndRainEngine.stepStormDynamics(
            sim = this,
            dtRaw = visualKinematicsDt,
        )
        if (perfSubstepCounter % 6L == 1L) {
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.applyActiveRemodelProfilesToSim(this)
        }
        com.senvia.workspace.cad.SenviaGroveObjStudioBridge.stepInteractiveProps(
            sim = this,
            reg = fieldRegistry,
            steward = steward,
            sky = skyClouds,
            simTimeSec = solver.simTimeSec,
            dt = visualKinematicsDt,
        )
        wildlifePostures.postStepSculptRestingSittingAndAwarenessPoses(
            animals = animalGraphs,
            steward = steward,
            flora = floraAndCollisions,
            reg = fieldRegistry,
            simTimeSec = solver.simTimeSec,
            dt = visualKinematicsDt,
        )
        sanctuaryArchitecture.resolveStewardAndFaunaCollisions(fieldRegistry, steward, animalGraphs)
        floraAndCollisions.resolveArchitecturalAndPerimeterWalls(
            sim = this,
            prevStewardX = prevStewX,
            prevStewardZ = prevStewZ,
            dt = 0f,
        )
        val liveAnaconda = animalGraphs.firstOrNull { it.species.speciesId.contains("eunectes") }
        val keystoneAnaconda = entities.firstOrNull { it.id == "anaconda" }
        if (liveAnaconda != null && keystoneAnaconda != null) {
            keystoneAnaconda.x = liveAnaconda.rootX
            keystoneAnaconda.z = liveAnaconda.rootZ
            keystoneAnaconda.vx = liveAnaconda.rootVx
            keystoneAnaconda.vz = liveAnaconda.rootVz
        }

        val pdeT0Ns = android.os.SystemClock.elapsedRealtimeNanos()
        // 2) ThermoFluidSolver (AirThermoSolver): Multi-rate 3D 6-field PDE substep (every 3rd frame) for ~2.5x faster frame rate
        if (perfSubstepCounter % 3L == 1L) {
            thermoFluidSolver.step(
                solarIrradianceWPerM2 = solarIrradianceWPerM2,
                solarZenithCos = solarZenithCos,
                candleLit = candleLanternDryLit,
                candleWorldX = candleX,
                candleWorldY = candleY,
                candleWorldZ = candleZ,
                candleBaseWatts = sanctuaryCandleWatts,
            )
        }
        val p0MidT0Ns = android.os.SystemClock.elapsedRealtimeNanos()
        val dt = solver.currentDt
        val wx = solver.worldExtentX()
        val wy = solver.worldExtentY()
        val wz = solver.worldExtentZ()

        if (autoPulseHearth) {
            pulseTimerSec += dt
            if (pulseTimerSec >= pulseIntervalSec) {
                pulseTimerSec = 0f
                pulseHearthNow(4.5f)
            }
        }

        // Priority P0: Interactive shallow-water waveforms, dispersed petal-clinging dew, low-spot rain pooling & Steward proximity
        // Stage 132: Interleave dew/rain & activeSprites across even/odd ticks (2x dt) for ~38% lower Sanctuary CPU per frame!
        integralCalculusHub.lastPdePoissonEvals = solver.pressurePoissonIntegralGate.evaluatedCount
        integralCalculusHub.lastPdePoissonSkips = solver.pressurePoissonIntegralGate.skippedByIntegralGateCount
        if (perfSubstepCounter <= 4L || (perfSubstepCounter and 1L) == 0L) {
            val dewDt = if (perfSubstepCounter <= 4L) visualKinematicsDt else visualKinematicsDt * 2.0f
            dewAndRainEngine.stepDewAndLowSpotRain(
                reg = fieldRegistry,
                solver = solver,
                solar = solarTracker,
                sky = skyClouds,
                cloverPatches = floraAndCollisions.cloverPatches,
                calculusHub = integralCalculusHub,
                stormIntensity01 = GroveStormWindAndRainEngine.stormIntensity01,
                dtRaw = dewDt,
                forceWarmup = (perfSubstepCounter <= 4L),
                bunchgrasses = microEcology.bunchgrasses,
                woodlandBushes = floraAndCollisions.woodlandBushes,
                boulders = volumetricCycle.basaltBoulders,
                fallenBranches = microEcology.fallenBranches,
            )
        }
        pondWaveforms.step(
            reg = fieldRegistry,
            steward = steward,
            animals = animalGraphs,
            sky = skyClouds,
            dt = visualKinematicsDt,
        )
        updateZonesFromStewardProximity(userEngagementBoost = 0.004f * sigmoidFidelityValue)
        updateSeasonalDroplets(dt, wx, wy, wz)
        updateKeystoneEntities(dt, wx, wy, wz)
        updatePlumeParticles(dt, wx, wy, wz)
        if (perfSubstepCounter <= 4L || (perfSubstepCounter and 1L) == 1L) {
            activeSprites.step(fieldRegistry, solver, treeEntities, if (perfSubstepCounter <= 4L) dt else dt * 2.0f, steward)
        }

        val p2T0Ns = android.os.SystemClock.elapsedRealtimeNanos()
        // Priority P2: Heavy background ecology, fractal root/crown growth & CPU BVH ray-tracing run on steps 1..2 and every 4th step thereafter!
        val runPriorityP2 = (perfSubstepCounter <= 2L) || ((perfSubstepCounter % 4L) == 1L)
        if (runPriorityP2) {
            val runHeavyFloraCycle = (perfSubstepCounter <= 4L) || ((perfSubstepCounter % 8L) == 1L)
            if (runHeavyFloraCycle) {
                val dtFlora = if (perfSubstepCounter <= 4L) dt else dt * 2.0f
                fractalGrowthSolver.step(
                    registry = fieldRegistry,
                    trees = treeEntities,
                    steward = steward,
                    dt = dtFlora,
                    forceFullRebuild = false,
                    rhpManager = resolutionHierarchy,
                )
                updateCanopyAndCrownShyness(dtFlora)
            }
            SenviaNoaaBiomeAndWorldManager.stepNoaaSynopticTimeline(dt, this)
            skyClouds.step(
                registry = fieldRegistry,
                solver = thermoFluidSolver,
                trees = treeEntities,
                season = microEcology.currentSeason,
                dt = dt,
            )
            if (runHeavyFloraCycle) {
                microEcology.step(
                    registry = fieldRegistry,
                    trees = treeEntities,
                    solar = solarTracker,
                    sky = skyClouds,
                    dt = if (perfSubstepCounter <= 4L) dt else dt * 2.0f,
                )
            }
            fieldRegistry.syncFloatViewsFromThermodynamicState()
            fogEngine.step(
                reg = fieldRegistry,
                chronometer = solarTracker.chronometer,
                sky = skyClouds,
                dt = visualKinematicsDt,
            )
            val runEcoIntegral = integralCalculusHub.shouldRunEcologyAndVolumetricCycle(
                simTimeSec = solver.simTimeSec,
                dt = dt * 4f,
                solarIrradianceNorm = solarIrradianceNorm,
                avgHumidity = solver.avgRelativeHumidity,
                avgTempC = solver.avgTemperature,
                crownShynessSc = crownShynessComplementaritySc,
                forceWarmup = (perfSubstepCounter <= 6L),
            )
            if (runEcoIntegral) {
                volumetricCycle.stepClosedCycleAndBugs(
                    registry = fieldRegistry,
                    trees = treeEntities,
                    animals = animalGraphs,
                    micro = microEcology,
                    solar = solarTracker,
                    simTimeSec = solver.simTimeSec,
                    dt = dt,
                )
                ecologySolver.step(
                    registry = fieldRegistry,
                    trees = treeEntities,
                    artifacts = sanctuaryArtifacts,
                    dt = dt,
                )
            }
            val tempDeltaNorm = ((solver.avgTemperature - solver.ambientTemperature) / 8.0f).coerceIn(0f, 1.5f)
            for (g in glyphs) {
                g.currentEmissiveGain = (0.85f + emissiveCoupling * tempDeltaNorm * 2.1f).coerceIn(0.5f, 1.5f)
            }
            lightRegistry.updateLightSources(
                registry = fieldRegistry,
                solar = solarTracker,
                sky = skyClouds,
                vol = volumetricCycle,
                steward = steward,
                sanctuaryCandleLit = effectiveCandleLanternLit,
                lunarPhase = lunarPhase,
                emissiveCoupling = emissiveCoupling,
                ambientTempC = solver.ambientTemperature,
                avgTempC = solver.avgTemperature,
                simTimeSec = solver.simTimeSec,
            )
            cleanRayTracer.stepPondRippleWaveGrid(
                registry = fieldRegistry,
                droplets = droplets,
                animals = animalGraphs,
                isPrecipitating = skyClouds.isPrecipitating,
                simTimeSec = solver.simTimeSec,
            )
            val runBvhIntegral = (perfSubstepCounter <= 6L || (perfSubstepCounter % 12L) == 1L) &&
                integralCalculusHub.shouldRunBvhAndRayTrace(
                    simTimeSec = solver.simTimeSec,
                    dt = dt * 6f,
                    solar = solarTracker,
                    steward = steward,
                    storm01 = GroveStormWindAndRainEngine.stormIntensity01,
                    forceWarmup = (perfSubstepCounter <= 6L),
                )
            if (runBvhIntegral) {
                cleanRayTracer.rebuildBvh(
                    registry = fieldRegistry,
                    trees = treeEntities,
                    vol = volumetricCycle,
                    animals = animalGraphs,
                    steward = steward,
                    season = microEcology.currentSeason,
                )
                cleanRayTracer.traceLightingAndPondReflections(
                    registry = fieldRegistry,
                    lights = lightRegistry,
                    vol = volumetricCycle,
                    rhp = resolutionHierarchy,
                    camWorldX = thirdPersonRig.eyeX,
                    camWorldY = thirdPersonRig.eyeY,
                    camWorldZ = thirdPersonRig.eyeZ,
                )
            }
            rebuildGravityWells()
            updateTerrainFeedbackManifold(dt)
        }
        val stepEndNs = android.os.SystemClock.elapsedRealtimeNanos()
        if (sanctuaryInitComplete) {
            selfObserver.onStepCompleted(
                sim = this,
                visualKinematicsDt = visualKinematicsDt,
                ranP2ThisStep = runPriorityP2,
                totalStepNs = (stepEndNs - stepT0Ns).coerceAtLeast(0L),
                p0Ns = ((p1T0Ns - stepT0Ns) + (p2T0Ns - p0MidT0Ns)).coerceAtLeast(0L),
                p1Ns = (pdeT0Ns - p1T0Ns).coerceAtLeast(0L),
                pdeNs = (p0MidT0Ns - pdeT0Ns).coerceAtLeast(0L),
                p2Ns = (stepEndNs - p2T0Ns).coerceAtLeast(0L),
            )
        }
        if (sanctuaryInitComplete && (perfSubstepCounter == 1L || (perfSubstepCounter % 10L) == 0L)) {
            publishGlyphstreamCalibrationObservations()
        }
    }

    private fun updateZonesFromStewardProximity(userEngagementBoost: Float) {
        for (z in zones) {
            val dx = steward.x - z.centerX()
            val dz = steward.z - z.centerZ()
            val dist = sqrt(dx * dx + dz * dz)
            if (dist < activationRadiusMeters && !z.isRendered) {
                z.isFogged = false
                z.isRendered = true
                z.resonanceScore = max(z.resonanceScore, 0.74f)
                GroveSoundSynthesizer.triggerDodecagramTone(z.glyphstreamId.hashCode(), 0.82f)
            }
            val proximityFactor = exp(-(dist * dist) / (2f * activationRadiusMeters * activationRadiusMeters))
            val targetRes = (0.38f + 0.55f * proximityFactor + userEngagementBoost).coerceIn(0.20f, 1.0f)
            z.resonanceScore = (0.94f * z.resonanceScore + 0.06f * targetRes).coerceIn(0.0f, 1.0f)
        }
    }

    private fun updateCanopyAndCrownShyness(dt: Float) {
        val n = min(canopyTrees.size, treeEntities.size)
        if (n == 0) return

        for (i in 0 until n) {
            val ct = canopyTrees[i]
            val te = treeEntities[i]
            ct.trunkHeight = te.genome.baseTrunkLengthM * te.maturityScale * 1.45f
            ct.baseCrownRadius = 1.65f * te.maturityScale
            ct.crownOffsetX = te.currentPhysicalState.swayOffsetX
            ct.crownOffsetZ = te.currentPhysicalState.swayOffsetZ
            ct.biomassFidelity = te.currentPhysicalState.growthPotentialG.coerceIn(0.35f, 1.0f)
            ct.effectiveCrownRadius = ct.baseCrownRadius * (0.85f + 0.22f * ct.biomassFidelity)
        }

        val desiredGap = 0.18f
        var nonOverlapPairs = 0
        var neighborPairs = 0
        for (i in 0 until n) {
            val ti = canopyTrees[i]
            var minGapSeen = 1.5f
            for (j in i + 1 until n) {
                val tj = canopyTrees[j]
                val dx = (tj.baseX + tj.crownOffsetX) - (ti.baseX + ti.crownOffsetX)
                val dz = (tj.baseZ + tj.crownOffsetZ) - (ti.baseZ + ti.crownOffsetZ)
                val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
                val sumR = ti.effectiveCrownRadius + tj.effectiveCrownRadius
                if (dist < sumR + 1.15f) {
                    neighborPairs += 1
                    val gap = dist - sumR
                    if (gap < minGapSeen) minGapSeen = gap
                    if (gap >= desiredGap * 0.50f) {
                        nonOverlapPairs += 1
                    }
                }
            }
            ti.localShynessGap = minGapSeen.coerceIn(0.0f, 1.0f)
        }
        crownShynessComplementaritySc =
            if (neighborPairs > 0) (nonOverlapPairs.toFloat() / neighborPairs.toFloat()).coerceIn(0f, 1f) else 0.94f
    }

    private fun updateSeasonalDroplets(dt: Float, wx: Float, wy: Float, wz: Float) {
        seasonalModulation = computeSeasonalFactor(solver.simTimeSec)
        surfaceTensionNPerM = computeSurfaceTension(solver.avgTemperature, 1.013f)
        var energyAcc = 0.0f

        for (i in droplets.indices) {
            val d = droplets[i]
            val surfY = fieldRegistry.terrainHeightAt(d.x, d.z) + fieldRegistry.waterDepthAt(d.x, d.z)
            if (d.y > surfY + 0.05f) {
                solver.sampleVelocityWorld(d.x, d.y, d.z, velSampleBuf)
                d.vy = (d.vy - 3.6f * dt) * 0.985f
                d.vx = 0.85f * d.vx + 0.15f * velSampleBuf[0]
                d.vz = 0.85f * d.vz + 0.15f * velSampleBuf[2]
                d.x = (d.x + d.vx * dt).coerceIn(0.35f, wx - 0.35f)
                d.z = (d.z + d.vz * dt).coerceIn(0.35f, wz - 0.35f)
                d.y += d.vy * dt
                d.stateIndex = 0
                if (d.y <= surfY + 0.05f) {
                    d.y = surfY + 0.05f
                    d.impactX = d.x
                    d.impactZ = d.z
                    d.rippleAge = 0.01f
                    d.stateIndex = 1
                }
            } else {
                d.rippleAge += dt
                val stage = (1 + (d.rippleAge * 5.2f).toInt()).coerceIn(1, 11)
                d.stateIndex = stage
                val amp = d.radius * seasonalModulation * exp(-d.rippleAge * 1.15f)
                energyAcc += surfaceTensionNPerM * (amp * amp) * 120.0f
                if (d.rippleAge > 2.35f) {
                    val theta = (i + solver.stepCount * 0.17f) * GOLDEN_ANGLE_RAD
                    val rad = 0.24f * min(wx, wz) * (((i % 5) + 1) / 5.0f)
                    d.x = (wx * 0.26f + rad * cos(theta)).coerceIn(0.5f, wx - 0.5f)
                    d.z = (wz * 0.27f + rad * sin(theta)).coerceIn(0.5f, wz - 0.5f)
                    d.y = wy * (0.76f + 0.16f * (i % 3) / 3.0f)
                    d.vy = -0.45f
                    d.rippleAge = 0f
                    d.stateIndex = 0
                }
            }
        }
        rippleEnergyIntegral = energyAcc
    }

    private fun applyBorderRule(entity: KeystoneEntityState, wx: Float, wz: Float) {
        val margin = 0.40f
        val maxX = wx - margin
        val maxZ = wz - margin
        when (borderMode) {
            GroveBorderMode.WRAP -> {
                val spanX = (maxX - margin).coerceAtLeast(0.5f)
                val spanZ = (maxZ - margin).coerceAtLeast(0.5f)
                if (entity.x < margin) entity.x += spanX else if (entity.x > maxX) entity.x -= spanX
                if (entity.z < margin) entity.z += spanZ else if (entity.z > maxZ) entity.z -= spanZ
            }
            GroveBorderMode.REFLECTION -> {
                if (entity.x < margin) { entity.x = margin; entity.vx = abs(entity.vx) }
                if (entity.x > maxX) { entity.x = maxX; entity.vx = -abs(entity.vx) }
                if (entity.z < margin) { entity.z = margin; entity.vz = abs(entity.vz) }
                if (entity.z > maxZ) { entity.z = maxZ; entity.vz = -abs(entity.vz) }
            }
            GroveBorderMode.STICKY -> {
                if (entity.x <= margin || entity.x >= maxX) entity.vx *= 0.15f
                if (entity.z <= margin || entity.z >= maxZ) entity.vz *= 0.15f
                entity.x = entity.x.coerceIn(margin, maxX)
                entity.z = entity.z.coerceIn(margin, maxZ)
            }
            GroveBorderMode.OBLIVION -> {
                if (entity.x < margin || entity.x > maxX || entity.z < margin || entity.z > maxZ) {
                    entity.x = wx * 0.5f
                    entity.z = wz * 0.5f
                }
            }
            GroveBorderMode.INFINITE -> {
                if (entity.x < 0.15f || entity.x > wx - 0.15f) entity.vx -= (entity.x - wx * 0.5f) * 0.08f
                if (entity.z < 0.15f || entity.z > wz - 0.15f) entity.vz -= (entity.z - wz * 0.5f) * 0.08f
                entity.x = entity.x.coerceIn(0.15f, wx - 0.15f)
                entity.z = entity.z.coerceIn(0.15f, wz - 0.15f)
            }
        }
    }

    private fun updateKeystoneEntities(dt: Float, wx: Float, wy: Float, wz: Float) {
        val mx = wx * 0.5f
        val mz = wz * 0.5f
        val t = solver.simTimeSec

        for (idx in entities.indices) {
            val e = entities[idx]
            e.chimeCooldownSec = (e.chimeCooldownSec - dt).coerceAtLeast(0f)
            e.swirlFlourishSec = (e.swirlFlourishSec - dt).coerceAtLeast(0f)

            val dxS = steward.x - e.x
            val dzS = steward.z - e.z
            val distS = hypot(dxS, dzS).coerceAtLeast(0.05f)
            val attractRange = if (steward.lanternLit || steward.isSittingForTea) 6.4f else 4.6f

            // Direct brush or brisk rush triggers an undulating spiral greeting flourish!
            if (distS < 0.92f || (distS < 2.1f && stewardSpeed > 2.15f)) {
                if (e.swirlFlourishSec <= 0.25f) {
                    e.swirlFlourishSec = 1.45f
                    floraAndCollisions.spawnContactBurst(
                        ContactEffectKind.CLOVER_PETAL_MOTE,
                        e.x, e.renderY, e.z,
                        4, e.accentArgb,
                    )
                    if (e.chimeCooldownSec <= 0f) {
                        GroveSoundSynthesizer.triggerDodecagramTone(e.dodecagramTone, 0.68f)
                        e.chimeCooldownSec = 6.5f
                    }
                }
            }

            // Smooth proximity companion bond (lantern & sitting calmly draw wisps closer)
            val prevBond = e.stewardBond01
            val wantBond = if (distS < attractRange || e.swirlFlourishSec > 0f) {
                val baseProx = (1.0f - (distS / attractRange)).coerceIn(0f, 1f)
                (baseProx * (0.45f + 0.55f * anthropicCalmness) +
                    (if (steward.lanternLit) 0.25f else 0f) +
                    (if (e.swirlFlourishSec > 0f) 0.45f else 0f)).coerceIn(0f, 1f)
            } else {
                0f
            }
            val nextBond = (e.stewardBond01 + (wantBond - e.stewardBond01) * min(1f, dt * 2.8f)).coerceIn(0f, 1f)
            e.stewardBond01 = nextBond
            if (prevBond < 0.42f && nextBond >= 0.42f && e.chimeCooldownSec <= 0f) {
                GroveSoundSynthesizer.triggerDodecagramTone(e.dodecagramTone, 0.60f)
                e.chimeCooldownSec = 8.0f
                floraAndCollisions.spawnContactBurst(
                    ContactEffectKind.CLOVER_PETAL_MOTE,
                    e.x, e.renderY, e.z,
                    3, e.accentArgb,
                )
            }

            // Advance dual-harmonic undulating locomotion wave phase
            val waveRate = 3.1f + 1.5f * nextBond + (if (e.swirlFlourishSec > 0f) 3.2f else 0f)
            e.undulationPhaseRad = (e.undulationPhaseRad + dt * waveRate) % (200f * PI.toFloat())

            // Ecological patrol: all wisps glide along the footpath trail leading to/through the Bamboo Forest!
            val activeBiomeNow = SenviaNoaaBiomeAndWorldManager.activeBiome
            val isBambooNow = (activeBiomeNow == GroveBiomeEnvironment.KYOTO_BAMBOO_GROVE)
            val teaX = if (kyotoTeahouse.presentInSector) kyotoTeahouse.centerX else wx * 0.30f
            val teaZ = if (kyotoTeahouse.presentInSector) kyotoTeahouse.centerZ else wz * 0.64f
            val stewardTrailS = GroveSanctuaryTrailNetwork.projectOntoBambooGuideTrailS01(
                steward.x, steward.z, isBambooNow, wx, wz, teaX, teaZ,
            )
            val stewardTrailDist = GroveSanctuaryTrailNetwork.distanceToBambooGuideTrailM(
                steward.x, steward.z, isBambooNow, wx, wz, teaX, teaZ,
            )
            val autoS = ((t * (0.036f + idx * 0.004f) + idx * 0.19f) % 1.0f)
            val beckonS = (stewardTrailS + 0.11f + idx * 0.055f).coerceIn(0.06f, 0.97f)
            val leadBlend = if (stewardTrailDist < 6.8f) {
                ((6.8f - stewardTrailDist) / 4.2f).coerceIn(0.0f, 0.88f)
            } else {
                0.0f
            }
            val guideS = (autoS * (1.0f - leadBlend) + beckonS * leadBlend).coerceIn(0.02f, 0.98f)
            GroveSanctuaryTrailNetwork.sampleBambooGuideTrail(
                guideS, isBambooNow, wx, wz, teaX, teaZ, wispTrailSample,
            )
            val trailGoalX = wispTrailSample[0]
            val trailGoalZ = wispTrailSample[1]
            var patrolX = trailGoalX
            var patrolZ = trailGoalZ
            var baseHoverH = 0.88f + 0.12f * sin(t * 1.1f + idx * 1.3f)
            var baseTag = if (isBambooNow) "🎋 BAMBOO FOREST GUIDE" else "🎋 GUIDING → BAMBOO TRAIL"
            when (e.id) {
                "velmira" -> {
                    baseHoverH = 0.84f + 0.14f * sigmoidFidelityValue
                    e.energy = (0.65f + 0.35f * sigmoidFidelityValue).coerceIn(0.3f, 1.0f)
                    e.resonance = (0.76f + 0.24f * sigmoidFidelityValue).coerceIn(0f, 1f)
                    baseTag = if (isBambooNow) "🎋 BAMBOO GUIDE" else "🎋 → BAMBOO TRAIL"
                }
                "thalen" -> {
                    baseHoverH = 1.18f
                    e.resonance = crownShynessComplementaritySc
                    baseTag = if (isBambooNow) "🎋 CANOPY GUIDE" else String.format(Locale.US, "🎋 TRAIL Sc=%.2f", crownShynessComplementaritySc)
                }
                "liri" -> {
                    baseHoverH = 0.96f
                    val proximity = (1.0f - (distS / 3.2f)).coerceIn(0f, 1f)
                    val targetAlpha = (0.82f + 0.16f * nextBond - proximity * (1.0f - anthropicCalmness) * 0.22f).coerceIn(0.55f, 0.98f)
                    e.alpha = 0.85f * e.alpha + 0.15f * targetAlpha
                    e.resonance = (0.62f + 0.38f * e.alpha).coerceIn(0f, 1f)
                    baseTag = if (leadBlend > 0.3f) "🎋 FOLLOW TO BAMBOO" else "ATTUNED"
                }
                "wolf_spider" -> {
                    val nocturnal = (1.0f - solarIrradianceNorm * 0.7f).coerceIn(0.25f, 1.0f)
                    baseHoverH = 0.82f
                    e.dodecagramTone = activeDodecagramSegment
                    e.resonance = (0.58f + 0.42f * nocturnal * (0.5f + 0.5f * lunarPhase)).coerceIn(0.3f, 1.0f)
                    baseTag = if (leadBlend > 0.3f) "🎋 LUMINA • TRAIL" else "WEB-TONE ${activeDodecagramSegment + 1}/12"
                }
                "vesper_lumina", "anaconda" -> {
                    val highAnomaly = solver.maxSpeed > 1.45f || stewardSpeed > 2.2f
                    anacondaMode = when {
                        highAnomaly -> AnacondaSentinelMode.BURST_RESPONSE
                        solarIrradianceNorm < 0.25f -> AnacondaSentinelMode.CAMOUFLAGE
                        (solver.stepCount % 240L) > 195L -> AnacondaSentinelMode.REST
                        else -> AnacondaSentinelMode.PATROL
                    }
                    baseHoverH = 0.98f
                    e.alpha = if (anacondaMode == AnacondaSentinelMode.CAMOUFLAGE) 0.72f else 0.98f
                    baseTag = if (isBambooNow) "🎋 VESPER • BAMBOO" else "🎋 VESPER • TRAIL"
                }
            }

            // Cap companion orbit pull so approaching wisps beckon forward along the Bamboo Trail instead of leaving it
            val guideBond = if (e.swirlFlourishSec > 0f) nextBond else (nextBond * 0.36f)
            val orbAng = t * (0.95f + idx * 0.14f) + idx * 1.256f +
                (if (e.swirlFlourishSec > 0f) (1.45f - e.swirlFlourishSec) * 2.6f else 0f)
            val orbR = if (e.swirlFlourishSec > 0f) 1.65f else (1.32f + 0.22f * sin(e.undulationPhaseRad * 0.5f))
            val compX = (steward.x + cos(orbAng) * orbR).coerceIn(1.7f, wx - 1.7f)
            val compZ = (steward.z + sin(orbAng) * orbR).coerceIn(1.7f, wz - 1.7f)
            var goalX = patrolX * (1f - guideBond) + compX * guideBond
            var goalZ = patrolZ * (1f - guideBond) + compZ * guideBond

            // Add transverse serpentine S-wave undulation over the flagstones
            val toGoalX = goalX - e.x
            val toGoalZ = goalZ - e.z
            val toGoalLen = hypot(toGoalX, toGoalZ).coerceAtLeast(0.15f)
            val perpX = -toGoalZ / toGoalLen
            val perpZ = toGoalX / toGoalLen
            val serpOffset = 0.30f * sin(e.undulationPhaseRad * 0.68f)
            goalX += perpX * serpOffset
            goalZ += perpZ * serpOffset

            if (e.id != "anaconda") {
                val desVx = ((goalX - e.x) * (1.35f + 0.75f * nextBond)).coerceIn(-2.6f, 2.6f)
                val desVz = ((goalZ - e.z) * (1.35f + 0.75f * nextBond)).coerceIn(-2.6f, 2.6f)
                e.vx = 0.84f * e.vx + 0.16f * desVx
                e.vz = 0.84f * e.vz + 0.16f * desVz
                e.x += e.vx * dt
                e.z += e.vz * dt
                // Keep wisps clear of solid Library & Kyoto Teahouse outer walls
                if (stoneGroveLibrary.presentInSector) {
                    val lx = stoneGroveLibrary.centerX; val lz = stoneGroveLibrary.centerZ
                    if (abs(e.x - lx) < 3.45f && abs(e.z - lz) < 2.75f) {
                        val pushX = if (e.x >= lx) lx + 3.55f else lx - 3.55f
                        val pushZ = if (e.z >= lz) lz + 2.85f else lz - 2.85f
                        if (abs(pushX - e.x) < abs(pushZ - e.z)) e.x = pushX else e.z = pushZ
                    }
                }
                if (kyotoTeahouse.presentInSector) {
                    val txC = kyotoTeahouse.centerX; val tzC = kyotoTeahouse.centerZ
                    if (abs(e.x - txC) < kyotoTeahouse.halfW + 0.32f && abs(e.z - tzC) < kyotoTeahouse.halfD + 0.32f) {
                        val pushX = if (e.x >= txC) txC + kyotoTeahouse.halfW + 0.42f else txC - kyotoTeahouse.halfW - 0.42f
                        val pushZ = if (e.z >= tzC) tzC + kyotoTeahouse.halfD + 0.42f else tzC - kyotoTeahouse.halfD - 0.42f
                        if (abs(pushX - e.x) < abs(pushZ - e.z)) e.x = pushX else e.z = pushZ
                    }
                }
                applyBorderRule(e, wx, wz)
            }

            // Smooth heading toward velocity direction (so undulating ribbon trails gracefully behind)
            val spd = hypot(e.vx, e.vz)
            if (spd > 0.08f) {
                val targetHeading = atan2(e.vz, e.vx)
                var dh = targetHeading - e.headingRad
                while (dh > PI.toFloat()) dh -= (2f * PI.toFloat())
                while (dh < -PI.toFloat()) dh += (2f * PI.toFloat())
                e.headingRad += dh * min(1f, dt * 6.0f)
            } else {
                e.headingRad += dt * 0.6f
            }

            // 3D undulating hover altitude close enough to illuminate the trail flagstones beneath
            val groundH = fieldRegistry.terrainHeightAt(e.x, e.z) + fieldRegistry.waterDepthAt(e.x, e.z)
            val undulateY = 0.20f * sin(e.undulationPhaseRad) +
                0.08f * cos(e.undulationPhaseRad * 1.9f + idx) +
                (if (e.swirlFlourishSec > 0f) 0.22f * sin(e.swirlFlourishSec * 5.5f) else 0f)
            val companionH = (steward.y - groundH).coerceAtLeast(0f) + 1.04f
            val targetHoverY = groundH + (baseHoverH * (1f - guideBond) + companionH * guideBond) + undulateY
            e.renderY += (targetHoverY - e.renderY) * min(1f, dt * 6.5f)
            e.y = e.renderY

            e.statusTag = when {
                e.swirlFlourishSec > 0.1f -> "SWIRL GREETING"
                nextBond > 0.42f && steward.isSittingForTea -> "TEA VIGIL"
                leadBlend > 0.30f -> if (isBambooNow) "🎋 BAMBOO FOREST GUIDE" else "🎋 GUIDING → BAMBOO TRAIL"
                nextBond > 0.42f && steward.lanternLit -> "LANTERN ORBIT"
                else -> baseTag
            }
        }

        // Strict GroveSelfObserver dual-authority sync for `anaconda` (zero XZ pos & vel residual!)
        val liveAnaconda = animalGraphs.firstOrNull { it.species.speciesId.contains("eunectes") }
        val keystoneAnaconda = entities.firstOrNull { it.id == "anaconda" }
        if (liveAnaconda != null && keystoneAnaconda != null) {
            keystoneAnaconda.x = liveAnaconda.rootX
            keystoneAnaconda.z = liveAnaconda.rootZ
            keystoneAnaconda.vx = liveAnaconda.rootVx
            keystoneAnaconda.vz = liveAnaconda.rootVz
        }
    }

    private fun updatePlumeParticles(dt: Float, wx: Float, wy: Float, wz: Float) {
        for (i in plumeParticles.indices) {
            val p = plumeParticles[i]
            solver.sampleVelocityWorld(p.x, p.y, p.z, velSampleBuf)
            p.x += velSampleBuf[0] * dt * 1.4f
            p.y += max(0.04f, velSampleBuf[1] * 1.4f) * dt
            p.z += velSampleBuf[2] * dt * 1.4f
            p.tempC = solver.sampleTemperatureWorld(p.x, p.y, p.z)
            p.life -= dt * 0.22f
            if (p.life <= 0f || p.y >= wy - 0.25f || p.x <= 0.3f || p.x >= wx - 0.3f || p.z <= 0.3f || p.z >= wz - 0.3f) {
                val reset = createSeededPlumeParticle(i + solver.stepCount.toInt(), wx, wy, wz)
                p.x = reset.x
                p.y = fieldRegistry.terrainHeightAt(reset.x, reset.z) + 0.45f
                p.z = reset.z
                p.tempC = solver.sampleTemperatureWorld(p.x, p.y, p.z)
                p.life = 1.0f
            }
        }
    }

    private fun rebuildGravityWells() {
        val wx = solver.worldExtentX().coerceAtLeast(0.5f)
        val wz = solver.worldExtentZ().coerceAtLeast(0.5f)
        gravityWells.clear()

        gravityWells.add(
            ResonanceGravityWell(
                normX = (steward.x / wx).coerceIn(0.05f, 0.95f),
                normZ = (steward.z / wz).coerceIn(0.05f, 0.95f),
                radius = 0.15f,
                deviationStrength = (0.14f + stewardSpeed * 0.18f).coerceIn(0.08f, 0.85f),
                resonanceScore = (0.72f + 0.28f * anthropicCalmness).coerceIn(0f, 1f),
                label = "steward",
            )
        )

        for (g in glyphs) {
            val localT = solver.sampleTemperatureWorld(g.x, g.y, g.z)
            val dT = ((localT - solver.ambientTemperature) / 10.0f).coerceIn(0f, 1f)
            gravityWells.add(
                ResonanceGravityWell(
                    normX = (g.x / wx).coerceIn(0.05f, 0.95f),
                    normZ = (g.z / wz).coerceIn(0.05f, 0.95f),
                    radius = (g.heatRadiusMeters / max(wx, wz)).coerceIn(0.08f, 0.22f),
                    deviationStrength = (0.16f + 0.60f * dT).coerceIn(0.10f, 0.92f),
                    resonanceScore = (0.68f + 0.30f * sigmoidFidelityValue).coerceIn(0f, 1f),
                    label = g.glyphId,
                )
            )
        }

        for (e in entities) {
            if (gravityWells.size >= 8) break
            gravityWells.add(
                ResonanceGravityWell(
                    normX = (e.x / wx).coerceIn(0.05f, 0.95f),
                    normZ = (e.z / wz).coerceIn(0.05f, 0.95f),
                    radius = 0.11f,
                    deviationStrength = (0.10f + 0.35f * sqrt(e.vx * e.vx + e.vz * e.vz)).coerceIn(0.06f, 0.75f),
                    resonanceScore = e.resonance.coerceIn(0f, 1f),
                    label = e.id,
                )
            )
        }
    }

    private fun updateTerrainFeedbackManifold(dt: Float) {
        val n = min(latticeL.size, gravityWells.size)
        if (n <= 0) return
        val tau = 1.35f
        val couplingW = 0.16f
        val thermalDrive = ((solver.avgTemperature - solver.ambientTemperature) / 10.0f).coerceIn(0f, 1.8f)
        val kineticDrive = (solver.maxSpeed / 1.5f).coerceIn(0f, 2.2f)

        var sumL = 0f
        var sumC = 0f
        var sumK = 0f

        for (i in 0 until n) {
            val w = gravityWells[i]
            val prev = (i - 1 + n) % n
            val next = (i + 1) % n

            val eqL = (0.45f + 0.45f * sigmoidFidelityValue).coerceIn(0.1f, 1.0f)
            val eqC = w.resonanceScore.coerceIn(0.1f, 1.0f)
            val eqK = (0.25f + 0.85f * w.deviationStrength + 0.45f * kineticDrive).coerceIn(0.05f, 4.2f)

            val coupL = couplingW * (tanh(latticeL[prev] - latticeL[i]) + tanh(latticeL[next] - latticeL[i]))
            val coupC = couplingW * (tanh(latticeC[prev] - latticeC[i]) + tanh(latticeC[next] - latticeC[i]))
            val coupK = couplingW * (tanh(latticeK[prev] - latticeK[i]) + tanh(latticeK[next] - latticeK[i]))

            latticeL[i] = (latticeL[i] + dt * (-(latticeL[i] - eqL) / tau + coupL + 0.08f * thermalDrive)).coerceIn(0.05f, 1.4f)
            latticeC[i] = (latticeC[i] + dt * (-(latticeC[i] - eqC) / tau + coupC)).coerceIn(0.05f, 1.4f)
            latticeK[i] = (latticeK[i] + dt * (-(latticeK[i] - eqK) / tau + coupK + 0.22f * w.deviationStrength)).coerceIn(0.02f, 4.5f)

            sumL += latticeL[i]
            sumC += latticeC[i]
            sumK += latticeK[i]
        }

        manifoldLuminance = sumL / n
        manifoldChroma = sumC / n
        manifoldCurvatureKappa = sumK / n
        safePacingFallbackActive = manifoldCurvatureKappa > 3.5f

        val rawMu = if (safePacingFallbackActive) {
            2.0f
        } else {
            (manifoldCurvatureKappa - 0.55f) * 0.85f
        }
        behavioralModulationMu = rawMu.coerceIn(-0.8f, 2.0f)
    }

    fun samplePolarWebField(uNorm: Float, vNorm: Float, outDispAndRes: FloatArray) {
        var accumDisp = 0f
        var accumRes = 0f
        var totalWeight = 0f
        for (i in gravityWells.indices) {
            val w = gravityWells[i]
            val dx = uNorm - w.normX
            val dz = vNorm - w.normZ
            val dist2 = dx * dx + dz * dz
            val r = max(1.0e-3f, w.radius)
            val weight = exp(-dist2 / (2.0f * r * r))
            accumDisp += w.deviationStrength * weight
            accumRes += w.resonanceScore * weight
            totalWeight += weight
        }
        outDispAndRes[0] = accumDisp
        outDispAndRes[1] = if (totalWeight > 1.0e-5f) (accumRes / totalWeight).coerceIn(0f, 1f) else 0.15f
    }

    @Synchronized
    fun validateWorld(): List<String> {
        val issues = ArrayList<String>()
        if (worldName.isBlank()) {
            issues.add("World name is blank.")
        }
        for (z in zones) {
            if (z.maxX <= z.minX || z.maxY <= z.minY || z.maxZ <= z.minZ) {
                issues.add("Zone '${z.zoneName}' (${z.glyphstreamId}) has invalid min/max bounds.")
            }
        }
        if (solver.cellSizeX <= 0f || solver.cellSizeY <= 0f || solver.cellSizeZ <= 0f) {
            issues.add("ThermoDomain cell sizes must be positive.")
        }
        if (fieldRegistry.energyLedger.integrityFlagged) {
            issues.add("EnvironmentalEnergyLedger flagged unbudgeted energy drift (${fieldRegistry.energyLedger.energyErrorJ} J).")
        }
        return issues
    }

    @Synchronized
    fun toWorldJsonString(): String {
        val root = JSONObject()
        root.put("schema", "senvia.grove.world.v2")
        root.put("worldName", worldName)
        root.put("description", worldDescription)
        root.put("borderMode", borderMode.name)
        root.put("sigmoidModel", sigmoidModel.name)
        root.put("aestheticPreset", aestheticPreset.name)
        root.put("emissiveCoupling", emissiveCoupling.toDouble())
        root.put("forgivenessThreshold", forgivenessThreshold.toDouble())
        root.put("sanctuaryCandleLit", sanctuaryCandleLit)
        root.put("sanctuaryCandleWatts", sanctuaryCandleWatts.toDouble())

        val dom = JSONObject()
        dom.put("sizeX", solver.sizeX)
        dom.put("sizeY", solver.sizeY)
        dom.put("sizeZ", solver.sizeZ)
        dom.put("cellSizeX", solver.cellSizeX.toDouble())
        dom.put("cellSizeY", solver.cellSizeY.toDouble())
        dom.put("cellSizeZ", solver.cellSizeZ.toDouble())
        dom.put("timeStep", solver.timeStep.toDouble())
        dom.put("autoCflTimeStep", solver.autoCflTimeStep)
        dom.put("cflSafety", solver.cflSafety.toDouble())
        dom.put("pressureIterations", solver.pressureIterations)
        dom.put("diffusionIterations", solver.diffusionIterations)
        dom.put("viscosity", solver.viscosity.toDouble())
        dom.put("thermalDiffusivity", solver.thermalDiffusivity.toDouble())
        dom.put("ambientTemperature", solver.ambientTemperature.toDouble())
        dom.put("buoyancyCoefficient", solver.buoyancyCoefficient.toDouble())
        dom.put("gravityY", solver.gravityY.toDouble())
        root.put("thermoDomain", dom)

        val zArr = JSONArray()
        for (z in zones) {
            val zObj = JSONObject()
            zObj.put("zoneId", z.zoneId)
            zObj.put("zoneName", z.zoneName)
            zObj.put("glyphstreamId", z.glyphstreamId)
            zObj.put("terrainType", z.terrainType)
            zObj.put("worldMin", JSONArray().put(z.minX).put(z.minY).put(z.minZ))
            zObj.put("worldMax", JSONArray().put(z.maxX).put(z.maxY).put(z.maxZ))
            zObj.put("enableThermo", z.enableThermo)
            zObj.put("isFogged", z.isFogged)
            zObj.put("isRendered", z.isRendered)
            zObj.put("resonanceScore", z.resonanceScore.toDouble())
            zArr.put(zObj)
        }
        root.put("zones", zArr)

        val mcArr = JSONArray()
        for (m in ecologySolver.microclimates) {
            val mObj = JSONObject()
            mObj.put("zoneId", m.zoneId)
            mObj.put("title", m.title)
            mObj.put("airTempC", m.airTempC.toDouble())
            mObj.put("relHumidityPct", m.relHumidityPct.toDouble())
            mObj.put("windSpeedMps", m.windSpeedMps.toDouble())
            mObj.put("substrateTempC", m.substrateTempC.toDouble())
            mObj.put("canopyShadePct", m.canopyShadePct.toDouble())
            mObj.put("soilMoisturePct", m.soilMoisturePct.toDouble())
            mcArr.put(mObj)
        }
        root.put("emergentMicroclimates", mcArr)

        val led = fieldRegistry.energyLedger
        val ledObj = JSONObject()
        ledObj.put("totalEnergyInJ", led.totalEnergyInJ)
        ledObj.put("totalEnergyOutJ", led.totalEnergyOutJ)
        ledObj.put("deltaStoredJ", led.deltaStoredJ)
        ledObj.put("energyErrorJ", led.energyErrorJ)
        ledObj.put("relativeErrorRatio", led.relativeErrorRatio.toDouble())
        ledObj.put("integrityFlagged", led.integrityFlagged)
        root.put("energyLedger", ledObj)

        val telem = JSONObject()
        telem.put("stepCount", solver.stepCount)
        telem.put("simTimeSec", solver.simTimeSec.toDouble())
        telem.put("currentDt", solver.currentDt.toDouble())
        telem.put("avgTemperatureC", solver.avgTemperature.toDouble())
        telem.put("maxTemperatureC", solver.maxTemperature.toDouble())
        telem.put("avgRelativeHumidity", solver.avgRelativeHumidity.toDouble())
        telem.put("avgSpeedMps", solver.avgSpeed.toDouble())
        telem.put("maxSpeedMps", solver.maxSpeed.toDouble())
        telem.put("postProjectionRmsDiv", solver.postProjectionRmsDiv.toDouble())
        telem.put("crownShynessComplementaritySc", crownShynessComplementaritySc.toDouble())
        telem.put("activeLodSegments", fractalGrowthSolver.activeRenderedSegmentCount)
        telem.put("fullTheoreticalSegments", fractalGrowthSolver.fullDepthTheoreticalSegmentCount)
        val animArr = JSONArray()
        for (ag in animalGraphs) {
            val aObj = JSONObject()
            aObj.put("animalId", ag.animalId)
            aObj.put("displayName", ag.displayName)
            aObj.put("speciesId", ag.species.speciesId)
            aObj.put("maturityAge", ag.maturityAge.toDouble())
            aObj.put("massKg", ag.totalBodyMassKg().toDouble())
            aObj.put("boneCount", ag.bones.size)
            aObj.put("jointCount", ag.joints.size)
            aObj.put("actuatorCount", ag.actuators.size)
            aObj.put("edgeCount", ag.edges.size)
            aObj.put("activeBehavior", ag.activeBehavior.name)
            aObj.put("bodyTempC", ag.physiology.bodyTemperatureC.toDouble())
            aObj.put("hydration", ag.physiology.hydration.toDouble())
            aObj.put("energyRatio", ag.physiology.energyRatio().toDouble())
            aObj.put("invariantsOk", ag.allInvariantsSatisfied)
            animArr.put(aObj)
        }
        root.put("animalStructuralGraphs", animArr)
        val rhpObj = JSONObject()
        rhpObj.put("budgetPreset", resolutionHierarchy.budgetPreset.name)
        rhpObj.put("mipFilteringEnabled", resolutionHierarchy.mipFilteringEnabled)
        rhpObj.put("observerSpeedMps", resolutionHierarchy.observerSpeedMps.toDouble())
        rhpObj.put("observerRenderScale", resolutionHierarchy.observerRenderScale.toDouble())
        rhpObj.put("totalScheduledCost", resolutionHierarchy.totalScheduledCost.toDouble())
        rhpObj.put("activeDegradationStage", resolutionHierarchy.activeDegradationStage)
        rhpObj.put("invariantsPassedCount", resolutionHierarchy.invariantsPassedCount)
        rhpObj.put("allTenInvariantsSatisfied", resolutionHierarchy.allTenInvariantsSatisfied)
        root.put("resolutionHierarchyProtocol", rhpObj)
        val srrObj = JSONObject()
        srrObj.put("shaderMode", rasterEffects.shaderMode.name)
        srrObj.put("displayFidelityProfile", rasterEffects.toneProfile.name)
        srrObj.put("lightRigPreset", lightRegistry.lightRigPreset.name)
        srrObj.put("activeLightEmitters", lightRegistry.activeEmitterCount)
        srrObj.put("rayTraceMirrorMode", cleanRayTracer.mirrorMode.name)
        srrObj.put("bvhPrimitiveCount", cleanRayTracer.primitiveCount)
        srrObj.put("raysTracedPerFrame", cleanRayTracer.raysTracedLastFrame)
        srrObj.put("rasterEffectMode", rasterEffects.rasterMode.name)
        srrObj.put("porterDuffEliminatedOps", rasterEffects.pdEliminatedOpsLastFrame)
        root.put("shaderRayRasterPipeline", srrObj)
        root.put("telemetry", telem)

        return root.toString(2)
    }

    @Synchronized
    fun importWorldJsonString(rawJson: String) {
        val root = JSONObject(rawJson)
        worldName = root.optString("worldName", worldName)
        worldDescription = root.optString("description", worldDescription)
        runCatching { borderMode = GroveBorderMode.valueOf(root.optString("borderMode", borderMode.name)) }
        runCatching { sigmoidModel = SigmoidFidelityModel.valueOf(root.optString("sigmoidModel", sigmoidModel.name)) }
        runCatching { aestheticPreset = GroveAestheticPreset.valueOf(root.optString("aestheticPreset", aestheticPreset.name)) }
        emissiveCoupling = root.optDouble("emissiveCoupling", emissiveCoupling.toDouble()).toFloat().coerceIn(0f, 1f)
        sanctuaryCandleLit = root.optBoolean("sanctuaryCandleLit", sanctuaryCandleLit)

        // Upgrade legacy saved wisp names to the Lumina naming set
        for (i in entities.indices) {
            val entity = entities[i]
            val upgradedName = when (entity.name) {
                "Velmira" -> "Solara Lumina"
                "Thalen" -> "Sylva Lumina"
                "Liri" -> "Liri Lumina"
                "Arcane Wolf Spider" -> "Lyra Lumina"
                "Anaconda" -> "Vesper Lumina"
                else -> entity.name
            }
            if (upgradedName != entity.name) {
                entities[i] = entity.copy(name = upgradedName)
            }
        }

        root.optJSONObject("thermoDomain")?.let { dom ->
            val sx = dom.optInt("sizeX", solver.sizeX).coerceIn(8, 48)
            val sy = dom.optInt("sizeY", solver.sizeY).coerceIn(8, 48)
            val sz = dom.optInt("sizeZ", solver.sizeZ).coerceIn(8, 48)
            val cx = dom.optDouble("cellSizeX", solver.cellSizeX.toDouble()).toFloat()
            val cy = dom.optDouble("cellSizeY", solver.cellSizeY.toDouble()).toFloat()
            val cz = dom.optDouble("cellSizeZ", solver.cellSizeZ.toDouble()).toFloat()
            solver.reallocateGrid(sx, sy, sz, cx, cy, cz, useTrilinear = true)
            solver.timeStep = dom.optDouble("timeStep", solver.timeStep.toDouble()).toFloat()
            solver.autoCflTimeStep = dom.optBoolean("autoCflTimeStep", solver.autoCflTimeStep)
            solver.cflSafety = dom.optDouble("cflSafety", solver.cflSafety.toDouble()).toFloat()
            solver.pressureIterations = dom.optInt("pressureIterations", solver.pressureIterations).coerceIn(8, 64)
            solver.diffusionIterations = dom.optInt("diffusionIterations", solver.diffusionIterations).coerceIn(4, 40)
            solver.viscosity = dom.optDouble("viscosity", solver.viscosity.toDouble()).toFloat()
            solver.thermalDiffusivity = dom.optDouble("thermalDiffusivity", solver.thermalDiffusivity.toDouble()).toFloat()
            solver.ambientTemperature = dom.optDouble("ambientTemperature", solver.ambientTemperature.toDouble()).toFloat()
            solver.buoyancyCoefficient = dom.optDouble("buoyancyCoefficient", solver.buoyancyCoefficient.toDouble()).toFloat()
            fractalGrowthSolver.step(fieldRegistry, treeEntities, steward, dt = 0.04f, forceFullRebuild = true, rhpManager = resolutionHierarchy)
            fieldRegistry.energyLedger.resetBaseline(fieldRegistry.computeTotalStoredEnergyJoules())
        }
    }

    @Synchronized
    fun exportSnapshot(context: Context): SolverExportResult {
        val worldJson = toWorldJsonString()
        val privateDir = File(context.filesDir, "Senvia/Grove/SolverExports")
        val res = solver.exportCsvFiles(privateDir, worldJson)

        val canShared = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        if (canShared) {
            runCatching {
                val sharedDir = File(Environment.getExternalStorageDirectory(), "Senvia/Grove/SolverExports")
                return solver.exportCsvFiles(sharedDir, worldJson)
            }
        }
        return res
    }

    companion object {
        const val GOLDEN_ANGLE_RAD = 2.3999632f
    }
}

object GroveSimulationHub {
    @Volatile
    var simulationInitialized: Boolean = false
        private set

    @Volatile
    var backgroundSimPausedByCore: Boolean = false

    val simulation: SanctuaryGroveSimulation by lazy {
        simulationInitialized = true
        SanctuaryGroveSimulation().also {
            registerLazyCalibrationHook()
        }
    }

    fun registerLazyCalibrationHook() {
        GlyphstreamBus.onRequestCalibrationStep = {
            if (!backgroundSimPausedByCore && !GlyphstreamBus.livePaused) {
                runCatching {
                    val sim = simulation
                    sim.stepSimulation()
                    if ((sim.solver.stepCount % 10L) != 0L) {
                        sim.publishGlyphstreamCalibrationObservations()
                    }
                }
            }
        }
    }

    fun setSentiaCoreActive(active: Boolean) {
        backgroundSimPausedByCore = !active
        GlyphstreamBus.livePaused = !active
        runCatching { com.senvia.workspace.net.SenviaClusterMeshEngine.onSentiaCoreStateChanged(active) }
        if (!active) {
            runCatching { GroveSoundSynthesizer.onSanctuaryPanelVisibilityChanged(false) }
        }
    }

    fun ensureGlyphstreamCalibrationWired() {
        if (backgroundSimPausedByCore || GlyphstreamBus.livePaused) return
        registerLazyCalibrationHook()
        runCatching {
            val sim = simulation
            if (GlyphstreamBus.latestFrame() == null) {
                sim.stepSimulation()
                sim.publishGlyphstreamCalibrationObservations()
            }
        }
    }

    fun formatCliStatusReport(): String {
        val sim = simulation
        val s = sim.solver
        val led = sim.fieldRegistry.energyLedger
        val sb = StringBuilder()
        sb.appendLine("=== Sanctuary Grove Coupled 6-Field & 4-Solver Lab ===")
        sb.appendLine(
            String.format(
                Locale.US,
                "World: %s | Grid: %dx%dx%d (%.1fx%.1fx%.1fm) | Step: %d (t=%.2fs, dt=%.4fs %s)",
                sim.worldName,
                s.sizeX, s.sizeY, s.sizeZ,
                s.worldExtentX(), s.worldExtentY(), s.worldExtentZ(),
                s.stepCount, s.simTimeSec, s.currentDt,
                if (s.autoCflTimeStep) "CFL-AUTO" else "FIXED",
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "Atmosphere: AvgT=%.2f C (Max=%.2f C) | AvgRH=%.1f%% | Avg|U|=%.4f m/s (Max=%.3f m/s) | RMS Div=%.5f",
                s.avgTemperature, s.maxTemperature,
                s.avgRelativeHumidity * 100f,
                s.avgSpeed, s.maxSpeed, s.postProjectionRmsDiv,
            )
        )
        sb.appendLine(led.formatCompactLine())
        sb.appendLine(sim.resolutionHierarchy.formatCompactHudLine())
        sb.appendLine(sim.rasterEffects.formatShaderRayRasterReadout(sim.lightRegistry, sim.cleanRayTracer))
        sb.appendLine("3rd-Person Rig: " + sim.thirdPersonRig.formatCompactCameraStatus())
        sb.appendLine(
            String.format(
                Locale.US,
                "Steward: pos=(%.2f, %.2f, %.2f) hdg=%.0f deg | Trees=%d | LOD Segments=%d/%d | Candle=%s (%.0fW)",
                sim.steward.x, sim.steward.y, sim.steward.z,
                Math.toDegrees(sim.steward.headingRad.toDouble()),
                sim.treeEntities.size,
                sim.fractalGrowthSolver.activeRenderedSegmentCount,
                sim.fractalGrowthSolver.fullDepthTheoreticalSegmentCount,
                if (sim.sanctuaryCandleLit) "LIT" else "OFF",
                sim.sanctuaryCandleWatts,
            )
        )
        sb.appendLine("Emergent Microclimates (computed from coupled PDEs):")
        sb.appendLine(sim.ecologySolver.formatMicroclimateSummary())
        sb.append(sim.animalSolver.formatAnimalsCliReport(sim.animalGraphs))
        return sb.toString()
    }
}
