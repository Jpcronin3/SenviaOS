package com.senvia.workspace.grove

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.audio.AsciiSceneInstruction
import com.senvia.workspace.audio.SentiaAsciiExpressionProtocol
import com.senvia.workspace.audio.SentiaAsciiSpatialRenderer
import com.senvia.workspace.audio.SentiaAsciiSpatialViewportView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Inspectable & Adaptable Physical Object Definition Schema for SenviaOS & Sanctuary Grove.
 *
 * Every registered object carries:
 *  1. Physical Aspects (SI): mass (kg), volume (m^3), density (kg/m^3), dimensions (m),
 *     matter state, live temperature (deg C), specific heat capacity (J/kg*K),
 *     thermal conductivity (W/m*K), and Newton's Law of Cooling dynamics.
 *  2. Texture Applications: material preset, albedo ARGB, roughness, metallic, emissive,
 *     index of refraction (IOR), normal relief scale, and procedural surface shader tag.
 *  3. Mathematical Applications: geometric model, surface area, volume formula,
 *     thermal differential equation, principal inertia tensor estimate, and CAB-01 7-D SI basis.
 *
 * Example query answered deterministically from live state:
 *   "Is the Tea hot?" -> evaluates Kyoto Uji Matcha Tea Bowl live temperature, steam factor,
 *   stored thermal energy Q = m*c_p*(T - T_amb), and ETA to cool below drinking threshold.
 */
enum class MatterState(val label: String) {
    SOLID("Solid"),
    LIQUID("Liquid"),
    GAS("Gas"),
    PLASMA("Plasma / Flame"),
    COMPOSITE("Composite (Vessel + Liquid)"),
}

enum class ProceduralTextureKind(val label: String) {
    CERAMIC_GLAZE("Raku Ceramic Glaze"),
    LIQUID_MATCHA("Whisked Uji Matcha Foam"),
    CAST_IRON("Sand-Cast Iron"),
    BASALT_STONE("Carved Basalt Stone"),
    CEDAR_WOOD("Hinoki / Red Cedar Grain"),
    BRUSHED_BRONZE("Patina Brushed Bronze"),
    GLASS_QUARTZ("Borosilicate Quartz Glass"),
    WATER_MIRROR("Fresnel Water Surface"),
    RELIEF_SCULPT("Photo-to-OBJ Relief Mesh"),
}

data class SenviaMaterialPreset(
    val id: String,
    val label: String,
    val densityKgM3: Double,
    val specificHeatJPerKgK: Double,
    val thermalConductivityWmK: Double,
    val albedoArgb: Int,
    val roughness01: Float,
    val metallic01: Float,
    val ior: Float,
    val textureKind: ProceduralTextureKind,
    val convectionFactor: Double,
)

data class SenviaPhysicalAspects(
    var massKg: Double,
    var volumeM3: Double,
    var densityKgM3: Double,
    var widthM: Float,
    var heightM: Float,
    var depthM: Float,
    var matterState: MatterState,
    var temperatureC: Double,
    var ambientTempC: Double,
    var specificHeatJPerKgK: Double,
    var thermalConductivityWmK: Double,
    var coolingCoeffPerSec: Double,
    val hotThresholdC: Double = 55.0,
    val warmThresholdC: Double = 38.0,
    val boilC: Double = 100.0,
    val freezeC: Double = 0.0,
    var internalHeatSourceW: Double = 0.0,
    var staticFrictionMuS: Float = 0.56f,
    var kineticFrictionMuK: Float = 0.42f,
    var restitution01: Float = 0.20f,
    var rollingResistanceCrr: Float = 0.024f,
    var dragCoeffCd: Float = 0.68f,
    var yieldStrengthMpa: Float = 85.0f,
    var ixxKgM2: Double = 0.01,
    var iyyKgM2: Double = 0.01,
    var izzKgM2: Double = 0.01,
) {
    fun heatCapacityJK(): Double = (massKg * specificHeatJPerKgK).coerceAtLeast(1e-3)
    fun thermalEnergyAboveAmbientJ(): Double = heatCapacityJK() * (temperatureC - ambientTempC)
    fun isHot(): Boolean = temperatureC >= hotThresholdC
    fun isSteaming(): Boolean =
        (matterState == MatterState.LIQUID || matterState == MatterState.COMPOSITE) && temperatureC >= 48.0

    fun steamFactor01(): Float {
        if (!isSteaming()) return 0f
        return ((temperatureC - 48.0) / 36.0).toFloat().coerceIn(0f, 1f)
    }

    fun thermalStateLabel(): String = when {
        temperatureC >= boilC && (matterState == MatterState.LIQUID || matterState == MatterState.COMPOSITE) -> "BOILING"
        temperatureC >= hotThresholdC + 20.0 -> "VERY HOT"
        temperatureC >= hotThresholdC -> if (isSteaming()) "HOT & STEAMING" else "HOT"
        temperatureC >= warmThresholdC -> "WARM"
        temperatureC <= freezeC -> "FROZEN / ICY"
        temperatureC < ambientTempC - 3.0 -> "COOL"
        else -> "AMBIENT"
    }

    fun coolingEtaSecTo(targetC: Double): Double {
        if (coolingCoeffPerSec <= 1e-6 || temperatureC <= targetC || targetC <= ambientTempC + 0.2) return 0.0
        val ratio = ((targetC - ambientTempC) / (temperatureC - ambientTempC)).coerceIn(1e-5, 0.9999)
        return (-ln(ratio) / coolingCoeffPerSec).coerceIn(0.0, 86400.0)
    }
}

data class SenviaTextureApplication(
    var materialPresetId: String,
    var albedoArgb: Int,
    var roughness01: Float,
    var metallic01: Float,
    var emissive01: Float,
    var ior: Float,
    var normalReliefScale: Float,
    var proceduralPattern: ProceduralTextureKind,
    var uvTiling: Float = 1.0f,
)

data class SenviaMathematicalSpec(
    val geometryModel: String,
    var surfaceAreaM2: Double,
    val volumeFormula: String,
    val thermalOde: String,
    var inertiaSummary: String,
    val cab01Basis7D: String,
)

class SenviaPhysicalObject(
    val id: String,
    var displayName: String,
    val category: String,
    val asciiPrimitive: String,
    val baseVolumeM3: Double,
    val baseSurfaceAreaM2: Double,
    val baseDimsM: FloatArray,
    val physical: SenviaPhysicalAspects,
    val texture: SenviaTextureApplication,
    val math: SenviaMathematicalSpec,
    var scaleMul: Float = 1.0f,
    var objFilePath: String = "",
) {
    /** Builds a live SI rigid-body dynamics state directly from this object's real-world dimensions, mass & material. */
    fun toRigidBodyState(x: Float = 0f, y: Float = 0f, z: Float = 0f): com.senvia.workspace.physics.SenviaRigidBodyState {
        return com.senvia.workspace.physics.SenviaRigidBodyState(
            bodyId = id,
            widthM = physical.widthM.coerceAtLeast(0.04f),
            heightM = physical.heightM.coerceAtLeast(0.04f),
            depthM = physical.depthM.coerceAtLeast(0.04f),
            massKg = physical.massKg.toFloat().coerceAtLeast(0.01f),
            volumeM3 = physical.volumeM3.toFloat().coerceAtLeast(1e-5f),
            staticFrictionMuS = physical.staticFrictionMuS,
            kineticFrictionMuK = physical.kineticFrictionMuK,
            restitution01 = physical.restitution01,
            rollingResistanceCrr = physical.rollingResistanceCrr,
            dragCoeffCd = physical.dragCoeffCd,
        ).apply {
            this.x = x
            this.y = y + this.heightM * 0.5f
            this.z = z
            if (physical.ixxKgM2 > 1e-5) this.ixx = physical.ixxKgM2.toFloat()
            if (physical.iyyKgM2 > 1e-5) this.iyy = physical.iyyKgM2.toFloat()
            if (physical.izzKgM2 > 1e-5) this.izz = physical.izzKgM2.toFloat()
        }
    }

    fun recomputeDerivedPhysics(convectionH: Double = 11.5) {
        val s = scaleMul.coerceIn(0.25f, 4.0f).toDouble()
        physical.widthM = (baseDimsM[0] * s).toFloat()
        physical.heightM = (baseDimsM[1] * s).toFloat()
        physical.depthM = (baseDimsM[2] * s).toFloat()
        physical.volumeM3 = (baseVolumeM3 * s.pow(3.0)).coerceAtLeast(1e-6)
        math.surfaceAreaM2 = (baseSurfaceAreaM2 * s.pow(2.0)).coerceAtLeast(1e-5)
        physical.massKg = (physical.densityKgM3 * physical.volumeM3).coerceAtLeast(0.005)
        // Lumped-capacitance Newton cooling rate k = h * A / (m * c_p), modulated by wall conductivity
        val condFactor = (0.55 + 0.45 * min(1.8, physical.thermalConductivityWmK / 12.0))
        val rawK = (convectionH * condFactor * math.surfaceAreaM2) / physical.heatCapacityJK()
        physical.coolingCoeffPerSec = rawK.coerceIn(0.00015, 0.045)
        val m = physical.massKg
        val w = physical.widthM.toDouble()
        val h = physical.heightM.toDouble()
        val d = physical.depthM.toDouble()
        val ixx = (m * (h * h + d * d)) / 12.0
        val iyy = (m * (w * w + d * d)) / 12.0
        val izz = (m * (w * w + h * h)) / 12.0
        physical.ixxKgM2 = ixx
        physical.iyyKgM2 = iyy
        physical.izzKgM2 = izz
        math.inertiaSummary = String.format(
            Locale.US,
            "I=[%.4f, %.4f, %.4f] kg*m^2 • μ_s=%.2f • μ_k=%.2f",
            ixx,
            iyy,
            izz,
            physical.staticFrictionMuS,
            physical.kineticFrictionMuK,
        )
    }

    fun adaptMaterial(preset: SenviaMaterialPreset) {
        texture.materialPresetId = preset.id
        texture.albedoArgb = preset.albedoArgb
        texture.roughness01 = preset.roughness01
        texture.metallic01 = preset.metallic01
        texture.ior = preset.ior
        texture.proceduralPattern = preset.textureKind
        physical.densityKgM3 = preset.densityKgM3
        physical.specificHeatJPerKgK = preset.specificHeatJPerKgK
        physical.thermalConductivityWmK = preset.thermalConductivityWmK
        val mech = com.senvia.workspace.physics.SenviaBodyMaterialMechanics.resolveByKeyword(preset.id + " " + preset.label)
        physical.staticFrictionMuS = mech.staticFrictionMuS
        physical.kineticFrictionMuK = mech.kineticFrictionMuK
        physical.restitution01 = mech.restitution01
        physical.rollingResistanceCrr = mech.rollingResistanceCrr
        physical.dragCoeffCd = mech.defaultDragCd
        physical.yieldStrengthMpa = mech.yieldStrengthMpa
        recomputeDerivedPhysics(convectionH = 10.5 * preset.convectionFactor)
    }

    fun adaptScale(newScale: Float) {
        scaleMul = newScale.coerceIn(0.35f, 3.0f)
        recomputeDerivedPhysics()
    }

    fun adaptTemperature(newTempC: Double) {
        physical.temperatureC = newTempC.coerceIn(-40.0, 950.0)
    }

    fun stepThermodynamics(dtSec: Double, newAmbientC: Double) {
        if (dtSec <= 0.0) return
        physical.ambientTempC = newAmbientC
        val k = physical.coolingCoeffPerSec
        val cCap = physical.heatCapacityJK()
        // Steady-state equilibrium with optional internal heat source (e.g., lit hearth or lantern)
        val tEq = newAmbientC + if (physical.internalHeatSourceW > 0.0) {
            (physical.internalHeatSourceW / (k * cCap)).coerceIn(0.0, 620.0)
        } else {
            0.0
        }
        physical.temperatureC = tEq + (physical.temperatureC - tEq) * exp(-k * dtSec)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("displayName", displayName)
        .put("category", category)
        .put("scaleMul", scaleMul.toDouble())
        .put("asciiPrimitive", asciiPrimitive)
        .put("objFilePath", objFilePath)
        .put(
            "physical",
            JSONObject()
                .put("massKg", physical.massKg)
                .put("volumeM3", physical.volumeM3)
                .put("densityKgM3", physical.densityKgM3)
                .put("dimensionsM", JSONArray().put(physical.widthM).put(physical.heightM).put(physical.depthM))
                .put("staticFrictionMuS", physical.staticFrictionMuS.toDouble())
                .put("kineticFrictionMuK", physical.kineticFrictionMuK.toDouble())
                .put("restitution01", physical.restitution01.toDouble())
                .put("rollingResistanceCrr", physical.rollingResistanceCrr.toDouble())
                .put("dragCoeffCd", physical.dragCoeffCd.toDouble())
                .put("yieldStrengthMpa", physical.yieldStrengthMpa.toDouble())
                .put("matterState", physical.matterState.name)
                .put("temperatureC", physical.temperatureC)
                .put("ambientTempC", physical.ambientTempC)
                .put("isHot", physical.isHot())
                .put("isSteaming", physical.isSteaming())
                .put("thermalState", physical.thermalStateLabel())
                .put("specificHeatJPerKgK", physical.specificHeatJPerKgK)
                .put("thermalConductivityWmK", physical.thermalConductivityWmK)
                .put("coolingCoeffPerSec", physical.coolingCoeffPerSec)
                .put("heatCapacityJK", physical.heatCapacityJK())
                .put("thermalEnergyJ", physical.thermalEnergyAboveAmbientJ()),
        )
        .put(
            "texture",
            JSONObject()
                .put("materialPresetId", texture.materialPresetId)
                .put("albedoHex", String.format(Locale.US, "#%08X", texture.albedoArgb))
                .put("roughness01", texture.roughness01.toDouble())
                .put("metallic01", texture.metallic01.toDouble())
                .put("emissive01", texture.emissive01.toDouble())
                .put("ior", texture.ior.toDouble())
                .put("normalReliefScale", texture.normalReliefScale.toDouble())
                .put("proceduralPattern", texture.proceduralPattern.name),
        )
        .put(
            "math",
            JSONObject()
                .put("geometryModel", math.geometryModel)
                .put("surfaceAreaM2", math.surfaceAreaM2)
                .put("volumeFormula", math.volumeFormula)
                .put("thermalOde", math.thermalOde)
                .put("inertiaSummary", math.inertiaSummary)
                .put("cab01Basis7D", math.cab01Basis7D),
        )

    fun formatInspectionReport(): String {
        val etaWarm = physical.coolingEtaSecTo(physical.hotThresholdC)
        val etaStr = if (etaWarm > 1.0) String.format(Locale.US, "%.0f s to drop below %.0f°C", etaWarm, physical.hotThresholdC) else "Already below hot threshold"
        return buildString {
            append("OBJECT: ").append(displayName).append(" (").append(id).append(")\n")
            append("Thermal Status: ").append(String.format(Locale.US, "%.1f°C", physical.temperatureC))
            append(" [").append(physical.thermalStateLabel()).append("] | Ambient: ")
            append(String.format(Locale.US, "%.1f°C", physical.ambientTempC)).append('\n')
            append("Is Hot (>=").append(physical.hotThresholdC.roundToInt()).append("°C)? ")
            append(if (physical.isHot()) "YES" else "NO")
            if (physical.isSteaming()) append(" (Steaming)")
            append(" • ").append(etaStr).append('\n')
            append("\n[1] PHYSICAL ASPECTS (SI)\n")
            append(
                String.format(
                    Locale.US,
                    "Mass: %.3f kg | Density: %.0f kg/m^3 | Vol: %.5f m^3\n",
                    physical.massKg,
                    physical.densityKgM3,
                    physical.volumeM3,
                ),
            )
            append(
                String.format(
                    Locale.US,
                    "Dims: %.2f x %.2f x %.2f m | State: %s\n",
                    physical.widthM,
                    physical.heightM,
                    physical.depthM,
                    physical.matterState.label,
                ),
            )
            append(
                String.format(
                    Locale.US,
                    "c_p: %.0f J/(kg*K) | k_th: %.2f W/(m*K) | C: %.1f J/K | Q: %.0f J\n",
                    physical.specificHeatJPerKgK,
                    physical.thermalConductivityWmK,
                    physical.heatCapacityJK(),
                    physical.thermalEnergyAboveAmbientJ(),
                ),
            )
            append("\n[2] TEXTURE APPLICATION\n")
            append(
                String.format(
                    Locale.US,
                    "Pattern: %s | Albedo: #%06X | IOR: %.2f\n",
                    texture.proceduralPattern.label,
                    texture.albedoArgb and 0xFFFFFF,
                    texture.ior,
                ),
            )
            append(
                String.format(
                    Locale.US,
                    "Roughness: %.2f | Metallic: %.2f | Emissive: %.2f | Relief: %.2f\n",
                    texture.roughness01,
                    texture.metallic01,
                    texture.emissive01,
                    texture.normalReliefScale,
                ),
            )
            append("\n[3] MATHEMATICAL MODEL & CAB-01 SI BASIS\n")
            append("Geometry: ").append(math.geometryModel).append('\n')
            append("Volume: ").append(math.volumeFormula)
            append(String.format(Locale.US, " | Area: %.4f m^2\n", math.surfaceAreaM2))
            append("Thermal ODE: ").append(math.thermalOde)
            append(String.format(Locale.US, " (k=%.5f s^-1)\n", physical.coolingCoeffPerSec))
            append("Inertia: ").append(math.inertiaSummary).append('\n')
            append("CAB-01 7-D SI: ").append(math.cab01Basis7D)
        }
    }
}

/**
 * Shared live registry of Sanctuary Grove & Workspace Physical Objects.
 * Synchronizes bi-directionally with SanctuaryGroveSimulation (tea bowl temperature, hearth, lantern)
 * and registers Photo-to-OBJ models automatically.
 */
object SenviaWorldObjectRegistry {

    const val ID_SANCTUARY_TEA: String = "sanctuary_tea"
    const val ID_SANCTUARY_HEARTH: String = "sanctuary_hearth"
    const val ID_STEWARD_LANTERN: String = "steward_lantern"
    const val ID_AXIOM_STELE: String = "axiom_stele"
    const val ID_REFLECTING_POND: String = "reflecting_pond"
    const val ID_STONE_LIBRARY: String = "stone_library"

    val MATERIAL_PRESETS: List<SenviaMaterialPreset> = listOf(
        SenviaMaterialPreset(
            id = "raku_ceramic",
            label = "Raku Ceramic",
            densityKgM3 = 2320.0,
            specificHeatJPerKgK = 920.0,
            thermalConductivityWmK = 1.45,
            albedoArgb = 0xFF2D7A5C.toInt(),
            roughness01 = 0.28f,
            metallic01 = 0.05f,
            ior = 1.52f,
            textureKind = ProceduralTextureKind.CERAMIC_GLAZE,
            convectionFactor = 0.85,
        ),
        SenviaMaterialPreset(
            id = "cast_iron",
            label = "Cast Iron (Tetsubin)",
            densityKgM3 = 7200.0,
            specificHeatJPerKgK = 460.0,
            thermalConductivityWmK = 52.0,
            albedoArgb = 0xFF2A2E33.toInt(),
            roughness01 = 0.62f,
            metallic01 = 0.88f,
            ior = 2.40f,
            textureKind = ProceduralTextureKind.CAST_IRON,
            convectionFactor = 1.15,
        ),
        SenviaMaterialPreset(
            id = "quartz_glass",
            label = "Borosilicate Glass",
            densityKgM3 = 2230.0,
            specificHeatJPerKgK = 830.0,
            thermalConductivityWmK = 1.14,
            albedoArgb = 0xFF93C5FD.toInt(),
            roughness01 = 0.08f,
            metallic01 = 0.02f,
            ior = 1.47f,
            textureKind = ProceduralTextureKind.GLASS_QUARTZ,
            convectionFactor = 1.05,
        ),
        SenviaMaterialPreset(
            id = "hinoki_cedar",
            label = "Hinoki Cedar Wood",
            densityKgM3 = 440.0,
            specificHeatJPerKgK = 1760.0,
            thermalConductivityWmK = 0.12,
            albedoArgb = 0xFFA67C52.toInt(),
            roughness01 = 0.72f,
            metallic01 = 0.0f,
            ior = 1.38f,
            textureKind = ProceduralTextureKind.CEDAR_WOOD,
            convectionFactor = 0.62,
        ),
        SenviaMaterialPreset(
            id = "basalt_stone",
            label = "Columnar Basalt",
            densityKgM3 = 2900.0,
            specificHeatJPerKgK = 840.0,
            thermalConductivityWmK = 1.70,
            albedoArgb = 0xFF475569.toInt(),
            roughness01 = 0.84f,
            metallic01 = 0.06f,
            ior = 1.56f,
            textureKind = ProceduralTextureKind.BASALT_STONE,
            convectionFactor = 0.90,
        ),
        SenviaMaterialPreset(
            id = "brushed_bronze",
            label = "Brushed Bronze",
            densityKgM3 = 8800.0,
            specificHeatJPerKgK = 380.0,
            thermalConductivityWmK = 60.0,
            albedoArgb = 0xFFC89B3C.toInt(),
            roughness01 = 0.34f,
            metallic01 = 0.92f,
            ior = 2.15f,
            textureKind = ProceduralTextureKind.BRUSHED_BRONZE,
            convectionFactor = 1.20,
        ),
    )

    private val objects = LinkedHashMap<String, SenviaPhysicalObject>()
    @Volatile private var pendingTeaTempOverrideC: Double? = null

    init {
        seedSanctuaryObjects()
    }

    private fun seedSanctuaryObjects() {
        val tea = SenviaPhysicalObject(
            id = ID_SANCTUARY_TEA,
            displayName = "Kyoto Uji Matcha Tea Bowl",
            category = "Kyoto Teahouse",
            asciiPrimitive = "teacup",
            baseVolumeM3 = 0.00028, // 280 mL chawan + matcha
            baseSurfaceAreaM2 = 0.042,
            baseDimsM = floatArrayOf(0.125f, 0.082f, 0.125f),
            physical = SenviaPhysicalAspects(
                massKg = 0.41,
                volumeM3 = 0.00028,
                densityKgM3 = 1460.0, // Composite: 220g liquid tea (4186 J/kgK) + 190g ceramic chawan
                widthM = 0.125f,
                heightM = 0.082f,
                depthM = 0.125f,
                matterState = MatterState.COMPOSITE,
                temperatureC = 79.5,
                ambientTempC = 17.0,
                specificHeatJPerKgK = 2880.0,
                thermalConductivityWmK = 1.45,
                coolingCoeffPerSec = 0.0038,
                hotThresholdC = 55.0,
                warmThresholdC = 38.0,
                boilC = 100.0,
                freezeC = 0.0,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = "raku_ceramic",
                albedoArgb = 0xFF2D7A5C.toInt(),
                roughness01 = 0.28f,
                metallic01 = 0.05f,
                emissive01 = 0.04f,
                ior = 1.52f,
                normalReliefScale = 0.35f,
                proceduralPattern = ProceduralTextureKind.CERAMIC_GLAZE,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "Hollow ceramic frustum + 220 mL cylindrical matcha liquid",
                surfaceAreaM2 = 0.042,
                volumeFormula = "V = (pi*h/3)*(R^2 + R*r + r^2)",
                thermalOde = "dT/dt = -k*(T - T_amb), k = h*A/(m*c_p)",
                inertiaSummary = "I=[0.0007, 0.0010, 0.0007] kg*m^2",
                cab01Basis7D = "Q:[M1 L2 T-2] | T:[Theta1] | c_p:[L2 T-2 Theta-1]",
            ),
        )
        tea.recomputeDerivedPhysics(convectionH = 9.2)
        objects[tea.id] = tea

        val hearth = SenviaPhysicalObject(
            id = ID_SANCTUARY_HEARTH,
            displayName = "Sanctuary Hearth Brazier",
            category = "Sanctuary Center",
            asciiPrimitive = "pyramid",
            baseVolumeM3 = 0.11,
            baseSurfaceAreaM2 = 1.45,
            baseDimsM = floatArrayOf(1.10f, 0.62f, 1.10f),
            physical = SenviaPhysicalAspects(
                massKg = 195.0,
                volumeM3 = 0.11,
                densityKgM3 = 7200.0,
                widthM = 1.10f,
                heightM = 0.62f,
                depthM = 1.10f,
                matterState = MatterState.SOLID,
                temperatureC = 385.0,
                ambientTempC = 17.0,
                specificHeatJPerKgK = 460.0,
                thermalConductivityWmK = 52.0,
                coolingCoeffPerSec = 0.0009,
                hotThresholdC = 65.0,
                warmThresholdC = 38.0,
                internalHeatSourceW = 1400.0,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = "cast_iron",
                albedoArgb = 0xFF332924.toInt(),
                roughness01 = 0.68f,
                metallic01 = 0.82f,
                emissive01 = 0.72f,
                ior = 2.40f,
                normalReliefScale = 0.52f,
                proceduralPattern = ProceduralTextureKind.CAST_IRON,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "Hexagonal cast-iron fire bowl + radiative ember bed",
                surfaceAreaM2 = 1.45,
                volumeFormula = "V = (3*sqrt(3)/2)*a^2*h_shell",
                thermalOde = "dT/dt = (P_burn - h*A*(T - T_amb) - eps*sigma*A*(T^4 - T_amb^4))/(m*c_p)",
                inertiaSummary = "I=[22.4, 38.2, 22.4] kg*m^2",
                cab01Basis7D = "P:[M1 L2 T-3] | sigma:[M1 T-3 Theta-4]",
            ),
        )
        hearth.recomputeDerivedPhysics(convectionH = 12.0)
        objects[hearth.id] = hearth

        val lantern = SenviaPhysicalObject(
            id = ID_STEWARD_LANTERN,
            displayName = "Steward Brass Lantern",
            category = "Steward Gear",
            asciiPrimitive = "cube",
            baseVolumeM3 = 0.0018,
            baseSurfaceAreaM2 = 0.095,
            baseDimsM = floatArrayOf(0.14f, 0.24f, 0.14f),
            physical = SenviaPhysicalAspects(
                massKg = 1.35,
                volumeM3 = 0.0018,
                densityKgM3 = 8800.0,
                widthM = 0.14f,
                heightM = 0.24f,
                depthM = 0.14f,
                matterState = MatterState.SOLID,
                temperatureC = 61.0,
                ambientTempC = 17.0,
                specificHeatJPerKgK = 380.0,
                thermalConductivityWmK = 60.0,
                coolingCoeffPerSec = 0.0045,
                hotThresholdC = 50.0,
                warmThresholdC = 32.0,
                internalHeatSourceW = 18.0,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = "brushed_bronze",
                albedoArgb = 0xFFD4A74A.toInt(),
                roughness01 = 0.30f,
                metallic01 = 0.90f,
                emissive01 = 0.85f,
                ior = 2.15f,
                normalReliefScale = 0.25f,
                proceduralPattern = ProceduralTextureKind.BRUSHED_BRONZE,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "Octagonal bronze frame + quartz lens panes",
                surfaceAreaM2 = 0.095,
                volumeFormula = "V_shell = t_wall * A_frame",
                thermalOde = "dT/dt = (P_wick - h*A*(T - T_amb))/(m*c_p)",
                inertiaSummary = "I=[0.0087, 0.0044, 0.0087] kg*m^2",
                cab01Basis7D = "Phi_v:[J1] | P:[M1 L2 T-3]",
            ),
        )
        lantern.recomputeDerivedPhysics(convectionH = 11.0)
        objects[lantern.id] = lantern

        val stele = SenviaPhysicalObject(
            id = ID_AXIOM_STELE,
            displayName = "Basalt Axiom Stele",
            category = "Sanctuary Monument",
            asciiPrimitive = "cube",
            baseVolumeM3 = 0.51,
            baseSurfaceAreaM2 = 4.10,
            baseDimsM = floatArrayOf(0.68f, 1.85f, 0.40f),
            physical = SenviaPhysicalAspects(
                massKg = 1479.0,
                volumeM3 = 0.51,
                densityKgM3 = 2900.0,
                widthM = 0.68f,
                heightM = 1.85f,
                depthM = 0.40f,
                matterState = MatterState.SOLID,
                temperatureC = 16.5,
                ambientTempC = 17.0,
                specificHeatJPerKgK = 840.0,
                thermalConductivityWmK = 1.70,
                coolingCoeffPerSec = 0.00025,
                hotThresholdC = 45.0,
                warmThresholdC = 28.0,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = "basalt_stone",
                albedoArgb = 0xFF475569.toInt(),
                roughness01 = 0.86f,
                metallic01 = 0.06f,
                emissive01 = 0.14f,
                ior = 1.56f,
                normalReliefScale = 0.72f,
                proceduralPattern = ProceduralTextureKind.BASALT_STONE,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "Beveled monolithic prism with incised axiom glyphs",
                surfaceAreaM2 = 4.10,
                volumeFormula = "V = W * H * D",
                thermalOde = "dT/dt = -k*(T - T_amb) (high thermal inertia)",
                inertiaSummary = "I=[441.5, 76.7, 478.6] kg*m^2",
                cab01Basis7D = "rho:[M1 L-3] | I:[M1 L2]",
            ),
        )
        stele.recomputeDerivedPhysics(convectionH = 8.5)
        objects[stele.id] = stele

        val pond = SenviaPhysicalObject(
            id = ID_REFLECTING_POND,
            displayName = "Sanctuary Reflecting Pond",
            category = "Hydrology",
            asciiPrimitive = "wave",
            baseVolumeM3 = 18.5,
            baseSurfaceAreaM2 = 28.0,
            baseDimsM = floatArrayOf(6.2f, 0.66f, 5.8f),
            physical = SenviaPhysicalAspects(
                massKg = 18460.0,
                volumeM3 = 18.5,
                densityKgM3 = 998.0,
                widthM = 6.2f,
                heightM = 0.66f,
                depthM = 5.8f,
                matterState = MatterState.LIQUID,
                temperatureC = 14.2,
                ambientTempC = 17.0,
                specificHeatJPerKgK = 4186.0,
                thermalConductivityWmK = 0.60,
                coolingCoeffPerSec = 0.00018,
                hotThresholdC = 36.0,
                warmThresholdC = 22.0,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = "quartz_glass",
                albedoArgb = 0xFF155E75.toInt(),
                roughness01 = 0.06f,
                metallic01 = 0.08f,
                emissive01 = 0.02f,
                ior = 1.333f,
                normalReliefScale = 0.22f,
                proceduralPattern = ProceduralTextureKind.WATER_MIRROR,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "Shallow-water elliptical basin (Fresnel n=1.333)",
                surfaceAreaM2 = 28.0,
                volumeFormula = "V = integral(depth(x,z) dA)",
                thermalOde = "dT/dt = (Q_solar - Q_evap - h*A*(T - T_amb))/(m*c_p)",
                inertiaSummary = "Fluid basin (shallow-water wave c = sqrt(g*h))",
                cab01Basis7D = "c_w:[L1 T-1] | n:[1] | c_p:[L2 T-2 Theta-1]",
            ),
        )
        pond.recomputeDerivedPhysics(convectionH = 7.0)
        objects[pond.id] = pond

        val library = SenviaPhysicalObject(
            id = ID_STONE_LIBRARY,
            displayName = "Stone Grove Library Hall",
            category = "Sanctuary Architecture",
            asciiPrimitive = "cube",
            baseVolumeM3 = 48.0,
            baseSurfaceAreaM2 = 132.0,
            baseDimsM = floatArrayOf(6.8f, 4.2f, 5.4f),
            physical = SenviaPhysicalAspects(
                massKg = 115200.0,
                volumeM3 = 48.0,
                densityKgM3 = 2400.0,
                widthM = 6.8f,
                heightM = 4.2f,
                depthM = 5.4f,
                matterState = MatterState.SOLID,
                temperatureC = 18.2,
                ambientTempC = 17.0,
                specificHeatJPerKgK = 840.0,
                thermalConductivityWmK = 1.70,
                coolingCoeffPerSec = 0.00015,
                hotThresholdC = 45.0,
                warmThresholdC = 26.0,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = "basalt_stone",
                albedoArgb = 0xFF64748B.toInt(),
                roughness01 = 0.80f,
                metallic01 = 0.05f,
                emissive01 = 0.12f,
                ior = 1.56f,
                normalReliefScale = 0.65f,
                proceduralPattern = ProceduralTextureKind.BASALT_STONE,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "Dressed basalt masonry hall + cedar truss roof",
                surfaceAreaM2 = 132.0,
                volumeFormula = "V_masonry = t_wall * P * H",
                thermalOde = "dT/dt = -k*(T - T_amb) (high masonry thermal flywheel)",
                inertiaSummary = "Static anchored stone foundation",
                cab01Basis7D = "m:[M1] | C:[M1 L2 T-2 Theta-1]",
            ),
        )
        library.recomputeDerivedPhysics(convectionH = 6.5)
        objects[library.id] = library
    }

    @Volatile private var loadedFromDiskOnce: Boolean = false

    private fun stateJsonFile(context: android.content.Context): File {
        val dir = File(context.filesDir, "senvia_objects").apply { this.mkdirs() }
        return File(dir, "physical_objects_state.json")
    }

    @Synchronized
    fun saveAdaptedStatesToDisk(context: android.content.Context): Boolean = runCatching {
        val root = JSONObject().put("schema", "senvia_physical_objects_v1")
        val arr = JSONArray()
        for (o in objects.values) {
            arr.put(
                JSONObject()
                    .put("id", o.id)
                    .put("scaleMul", o.scaleMul.toDouble())
                    .put("temperatureC", o.physical.temperatureC)
                    .put("materialPresetId", o.texture.materialPresetId)
                    .put("roughness01", o.texture.roughness01.toDouble())
                    .put("metallic01", o.texture.metallic01.toDouble())
                    .put("emissive01", o.texture.emissive01.toDouble()),
            )
        }
        root.put("objects", arr)
        stateJsonFile(context).writeText(root.toString(2))
        true
    }.getOrDefault(false)

    @Synchronized
    fun loadAdaptedStatesFromDisk(context: android.content.Context, force: Boolean = false): Boolean {
        if (loadedFromDiskOnce && !force) return true
        loadedFromDiskOnce = true
        return runCatching {
            val f = stateJsonFile(context)
            if (!f.isFile) return false
            val root = JSONObject(f.readText())
            val arr = root.optJSONArray("objects") ?: return false
            for (i in 0 until arr.length()) {
                val jo = arr.optJSONObject(i) ?: continue
                val id = jo.optString("id", "")
                val obj = objects[id] ?: continue
                val matId = jo.optString("materialPresetId", "")
                MATERIAL_PRESETS.firstOrNull { it.id == matId }?.let { preset ->
                    if (preset.id != obj.texture.materialPresetId) obj.adaptMaterial(preset)
                }
                val sc = jo.optDouble("scaleMul", obj.scaleMul.toDouble()).toFloat()
                if (kotlin.math.abs(sc - obj.scaleMul) > 0.01f) obj.adaptScale(sc)
                obj.adaptTemperature(jo.optDouble("temperatureC", obj.physical.temperatureC))
                obj.texture.roughness01 = jo.optDouble("roughness01", obj.texture.roughness01.toDouble()).toFloat().coerceIn(0f, 1f)
                obj.texture.metallic01 = jo.optDouble("metallic01", obj.texture.metallic01.toDouble()).toFloat().coerceIn(0f, 1f)
                obj.texture.emissive01 = jo.optDouble("emissive01", obj.texture.emissive01.toDouble()).toFloat().coerceIn(0f, 1f)
            }
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun exportAllObjectsJson(): JSONObject {
        val arr = JSONArray()
        for (o in objects.values) arr.put(o.toJson())
        return JSONObject()
            .put("ok", true)
            .put("count", objects.size)
            .put("teaHotSummary", teaHotStatusSummary())
            .put("objects", arr)
    }

    @Synchronized
    fun listObjects(): List<SenviaPhysicalObject> = ArrayList(objects.values)

    @Synchronized
    fun getObject(id: String): SenviaPhysicalObject? = objects[id]

    @Synchronized
    fun findObjectByQuery(query: String): SenviaPhysicalObject? {
        val low = query.trim().lowercase(Locale.US)
        if (low.isEmpty()) return objects[ID_SANCTUARY_TEA]
        objects[low]?.let { return it }
        return when {
            "tea" in low || "matcha" in low || "cup" in low || "chawan" in low -> objects[ID_SANCTUARY_TEA]
            "hearth" in low || "fire" in low || "brazier" in low || "candle" in low -> objects[ID_SANCTUARY_HEARTH]
            "lantern" in low || "lamp" in low -> objects[ID_STEWARD_LANTERN]
            "stele" in low || "axiom" in low || "stone" in low || "monolith" in low -> objects[ID_AXIOM_STELE]
            "pond" in low || "water" in low || "lake" in low -> objects[ID_REFLECTING_POND]
            "library" in low || "hall" in low || "codex" in low -> objects[ID_STONE_LIBRARY]
            else -> objects.values.firstOrNull {
                it.displayName.lowercase(Locale.US).contains(low) || it.id.lowercase(Locale.US).contains(low)
            }
        }
    }

    @Synchronized
    fun registerPhotoObjModel(
        file: File,
        widthM: Float,
        heightM: Float,
        depthM: Float,
        vertexCount: Int,
        faceCount: Int,
    ): SenviaPhysicalObject {
        val slug = "obj_" + file.nameWithoutExtension.lowercase(Locale.US).replace(Regex("[^a-z0-9_]"), "_").take(24)
        val vol = max(0.0005, (widthM * heightM * depthM * 0.55f).toDouble())
        val area = max(0.01, (2.0 * (widthM * heightM + widthM * depthM + heightM * depthM)).toDouble())
        val obj = SenviaPhysicalObject(
            id = slug,
            displayName = "Photo OBJ: ${file.nameWithoutExtension}",
            category = "Photo-to-OBJ Mesh",
            asciiPrimitive = "obj_mesh",
            baseVolumeM3 = vol,
            baseSurfaceAreaM2 = area,
            baseDimsM = floatArrayOf(widthM, heightM, depthM),
            physical = SenviaPhysicalAspects(
                massKg = vol * 2320.0,
                volumeM3 = vol,
                densityKgM3 = 2320.0,
                widthM = widthM,
                heightM = heightM,
                depthM = depthM,
                matterState = MatterState.SOLID,
                temperatureC = 20.5,
                ambientTempC = 19.0,
                specificHeatJPerKgK = 920.0,
                thermalConductivityWmK = 1.45,
                coolingCoeffPerSec = 0.0025,
                hotThresholdC = 50.0,
                warmThresholdC = 32.0,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = "raku_ceramic",
                albedoArgb = 0xFF38BDF8.toInt(),
                roughness01 = 0.42f,
                metallic01 = 0.12f,
                emissive01 = 0.0f,
                ior = 1.52f,
                normalReliefScale = 0.85f,
                proceduralPattern = ProceduralTextureKind.RELIEF_SCULPT,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "Watertight Photo-to-OBJ ($vertexCount verts, $faceCount tris)",
                surfaceAreaM2 = area,
                volumeFormula = "V = sum((v0 . (v1 x v2)) / 6) signed tetrahedral sum",
                thermalOde = "dT/dt = -k*(T - T_amb)",
                inertiaSummary = "Computed from bounding box",
                cab01Basis7D = "V:[L3] | A:[L2] | m:[M1]",
            ),
            objFilePath = file.absolutePath,
        )
        obj.recomputeDerivedPhysics()
        objects[slug] = obj
        return obj
    }

    /**
     * Registers any Object Editor or DTR-Lab CAD creation with full real-world SI dimensions,
     * mass, density, static/kinetic friction, restitution, drag, color & procedural texture.
     */
    @Synchronized
    fun registerPhysicalCadObject(
        idSlug: String,
        displayName: String,
        category: String,
        widthM: Float,
        heightM: Float,
        depthM: Float,
        massKg: Float,
        volumeM3: Float,
        materialId: String,
        albedoArgb: Int,
        textureKind: ProceduralTextureKind = ProceduralTextureKind.CEDAR_WOOD,
        objFilePath: String = "",
    ): SenviaPhysicalObject {
        val slug = "cad_" + idSlug.lowercase(Locale.US).replace(Regex("[^a-z0-9_]"), "_").take(28)
        val w = widthM.coerceAtLeast(0.05f)
        val h = heightM.coerceAtLeast(0.05f)
        val d = depthM.coerceAtLeast(0.05f)
        val vol = max(1e-4, volumeM3.toDouble())
        val mass = max(0.02, massKg.toDouble())
        val density = (mass / vol).coerceIn(50.0, 22000.0)
        val area = max(0.01, (2.0 * (w * h + w * d + h * d)).toDouble())
        val mech = com.senvia.workspace.physics.SenviaBodyMaterialMechanics.resolveByKeyword(materialId + " " + textureKind.name)
        val obj = SenviaPhysicalObject(
            id = slug,
            displayName = displayName,
            category = category,
            asciiPrimitive = "obj_mesh",
            baseVolumeM3 = vol,
            baseSurfaceAreaM2 = area,
            baseDimsM = floatArrayOf(w, h, d),
            physical = SenviaPhysicalAspects(
                massKg = mass,
                volumeM3 = vol,
                densityKgM3 = density,
                widthM = w,
                heightM = h,
                depthM = d,
                matterState = MatterState.SOLID,
                temperatureC = 20.0,
                ambientTempC = 19.0,
                specificHeatJPerKgK = 880.0,
                thermalConductivityWmK = 18.0,
                coolingCoeffPerSec = 0.0022,
                staticFrictionMuS = mech.staticFrictionMuS,
                kineticFrictionMuK = mech.kineticFrictionMuK,
                restitution01 = mech.restitution01,
                rollingResistanceCrr = mech.rollingResistanceCrr,
                dragCoeffCd = mech.defaultDragCd,
                yieldStrengthMpa = mech.yieldStrengthMpa,
            ),
            texture = SenviaTextureApplication(
                materialPresetId = materialId,
                albedoArgb = albedoArgb,
                roughness01 = 0.40f,
                metallic01 = if (materialId.contains("6061") || materialId.contains("ti") || materialId.contains("steel") || materialId.contains("316") || materialId.contains("iron")) 0.72f else 0.12f,
                emissive01 = 0.0f,
                ior = 1.48f,
                normalReliefScale = 0.75f,
                proceduralPattern = textureKind,
            ),
            math = SenviaMathematicalSpec(
                geometryModel = "SI Rigid-Body CAD Assembly (${String.format(Locale.US, "%.2f×%.2f×%.2fm", w, h, d)})",
                surfaceAreaM2 = area,
                volumeFormula = "Signed Tetrahedral Mesh Volume V (m³)",
                thermalOde = "dT/dt = -k*(T - T_amb)",
                inertiaSummary = "Principal inertia tensor",
                cab01Basis7D = "m:[M1] | L:[L1] | F:[M1 L1 T-2]",
            ),
            objFilePath = objFilePath,
        )
        obj.recomputeDerivedPhysics()
        objects[slug] = obj
        return obj
    }

    @Synchronized
    fun syncAndStepFromSanctuarySim(
        dtSec: Float,
        ambientTempC: Float,
        stewardTeaTempC: Float,
        isSittingForTea: Boolean,
        hearthLit: Boolean,
        lanternLit: Boolean,
        rainIntensity01: Float = 0f,
    ): Float {
        // Rain increases evaporative/convective cooling rate on exposed outdoor objects
        val rainFactor = 1.0 + rainIntensity01.coerceIn(0f, 1f).toDouble() * 1.45
        val tea = objects[ID_SANCTUARY_TEA]
        var outTeaTemp = stewardTeaTempC
        if (tea != null) {
            val override = pendingTeaTempOverrideC
            if (override != null) {
                tea.adaptTemperature(override)
                outTeaTemp = override.toFloat()
                pendingTeaTempOverrideC = null
            } else {
                // Teahouse roof shelters tea from direct rain
                tea.stepThermodynamics(dtSec.toDouble(), ambientTempC.toDouble())
                outTeaTemp = tea.physical.temperatureC.toFloat()
            }
            SentiaAsciiSpatialRenderer.teaSteamOverride01 = tea.physical.steamFactor01()
        }
        objects[ID_SANCTUARY_HEARTH]?.let { h ->
            h.physical.internalHeatSourceW = if (hearthLit) 1400.0 else 0.0
            h.texture.emissive01 = if (hearthLit) max(h.texture.emissive01, 0.55f) else min(h.texture.emissive01, 0.06f)
            h.stepThermodynamics(dtSec.toDouble() * rainFactor, ambientTempC.toDouble())
        }
        objects[ID_STEWARD_LANTERN]?.let { l ->
            l.physical.internalHeatSourceW = if (lanternLit) 18.0 else 0.0
            l.texture.emissive01 = if (lanternLit) max(l.texture.emissive01, 0.60f) else min(l.texture.emissive01, 0.04f)
            l.stepThermodynamics(dtSec.toDouble() * rainFactor, ambientTempC.toDouble())
        }
        objects[ID_AXIOM_STELE]?.stepThermodynamics(dtSec.toDouble() * rainFactor, ambientTempC.toDouble())
        objects[ID_REFLECTING_POND]?.stepThermodynamics(dtSec.toDouble() * rainFactor, ambientTempC.toDouble())
        objects[ID_STONE_LIBRARY]?.stepThermodynamics(dtSec.toDouble(), ambientTempC.toDouble())
        return outTeaTemp
    }

    @Synchronized
    fun reheatTea(targetTempC: Double = 82.0) {
        objects[ID_SANCTUARY_TEA]?.adaptTemperature(targetTempC)
        pendingTeaTempOverrideC = targetTempC
        SentiaAsciiSpatialRenderer.teaSteamOverride01 = objects[ID_SANCTUARY_TEA]?.physical?.steamFactor01() ?: 0.9f
    }

    @Synchronized
    fun coolTea(targetTempC: Double = 24.0) {
        objects[ID_SANCTUARY_TEA]?.adaptTemperature(targetTempC)
        pendingTeaTempOverrideC = targetTempC
        SentiaAsciiSpatialRenderer.teaSteamOverride01 = objects[ID_SANCTUARY_TEA]?.physical?.steamFactor01() ?: 0f
    }

    @Synchronized
    fun isTeaHotAndSteaming(): Boolean = objects[ID_SANCTUARY_TEA]?.physical?.isSteaming() ?: false

    @Synchronized
    fun teaSteamFactor01(): Float = objects[ID_SANCTUARY_TEA]?.physical?.steamFactor01() ?: 0f

    @Synchronized
    fun teaHotStatusSummary(): String {
        val tea = objects[ID_SANCTUARY_TEA] ?: return "Tea object not registered"
        val p = tea.physical
        val verdict = if (p.isHot()) "YES — HOT" else if (p.temperatureC >= p.warmThresholdC) "WARM (not hot)" else "NO — COOL"
        val steam = if (p.isSteaming()) " & steaming" else " (no steam)"
        return String.format(
            Locale.US,
            "🍵 Uji Matcha Tea: %.1f°C (%s%s • %s)",
            p.temperatureC,
            verdict,
            steam,
            tea.texture.proceduralPattern.label,
        )
    }

    @Synchronized
    fun answerPropertyQuery(question: String): String {
        val low = question.trim().lowercase(Locale.US)
        if ("reheat" in low && "tea" in low) {
            reheatTea(82.0)
            return SentiaAsciiExpressionProtocol.formatStructuredResponse(
                state = SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED,
                naturalText = "Reheated Kyoto Uji Matcha Tea Bowl to 82.0°C.\n${objects[ID_SANCTUARY_TEA]?.formatInspectionReport().orEmpty()}",
                scene = AsciiSceneInstruction(objectKind = "teacup", stateBadge = SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED),
            )
        }
        if ("cool" in low && "tea" in low) {
            coolTea(24.0)
            return SentiaAsciiExpressionProtocol.formatStructuredResponse(
                state = SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED,
                naturalText = "Cooled Kyoto Uji Matcha Tea Bowl to 24.0°C (steam cleared).\n${objects[ID_SANCTUARY_TEA]?.formatInspectionReport().orEmpty()}",
                scene = AsciiSceneInstruction(objectKind = "teacup", stateBadge = SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED),
            )
        }
        if ("all" == low || "list" in low) {
            val sb = StringBuilder("Senvia Inspectable Physical Objects (${objects.size}):\n")
            for (o in objects.values) {
                sb.append(
                    String.format(
                        Locale.US,
                        "• %s [%s]: %.1f°C (%s) | %.2f kg | %s\n",
                        o.displayName,
                        o.id,
                        o.physical.temperatureC,
                        o.physical.thermalStateLabel(),
                        o.physical.massKg,
                        o.texture.proceduralPattern.label,
                    ),
                )
            }
            return sb.toString().trimEnd()
        }
        val target = findObjectByQuery(low) ?: objects[ID_SANCTUARY_TEA]!!
        val p = target.physical
        val lead = if ("hot" in low || "tea" in low || "temp" in low) {
            val ans = if (p.isHot()) {
                "YES — ${target.displayName} is HOT at ${String.format(Locale.US, "%.1f°C", p.temperatureC)} (${p.thermalStateLabel()})."
            } else {
                "NO — ${target.displayName} is ${p.thermalStateLabel()} at ${String.format(Locale.US, "%.1f°C", p.temperatureC)} (hot threshold >= ${p.hotThresholdC.roundToInt()}°C)."
            }
            "$ans\n\n${target.formatInspectionReport()}"
        } else {
            target.formatInspectionReport()
        }
        return SentiaAsciiExpressionProtocol.formatStructuredResponse(
            state = if (p.isHot()) {
                SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED
            } else {
                SentiaAsciiExpressionProtocol.AsciiExpressionState.CURIOUS
            },
            naturalText = lead,
            scene = AsciiSceneInstruction(
                objectKind = target.asciiPrimitive,
                objPath = target.objFilePath,
                color = false,
            ),
            cols = 34,
            rows = 13,
        )
    }

    /**
     * Interactive Inspect & Adapt Physical Object Dialog for Sanctuary Grove & Sentia Audio/CAD panels.
     */
    fun showObjectInspectorDialog(
        activity: Activity,
        initialObjectId: String = ID_SANCTUARY_TEA,
        onAdapted: (() -> Unit)? = null,
    ) {
        loadAdaptedStatesFromDisk(activity)
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val allObjs = listObjects()
        var currentObj = getObject(initialObjectId) ?: allObjs.first()

        val root = ScrollView(activity).apply {
            setBackgroundColor(0xFF06151C.toInt())
        }
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        root.addView(col)

        val titleTv = TextView(activity).apply {
            typeface = tf; textSize = 12.2f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🔍 INSPECTABLE & ADAPTABLE OBJECT SCHEMA"
            setPadding(0, 0, 0, (4 * d).roundToInt())
        }
        col.addView(titleTv)

        val teaAnswerTv = TextView(activity).apply {
            typeface = tf; textSize = 11.0f; setTextColor(0xFF69F0AE.toInt())
            background = SenviaUiChrome.roundedPanel(0xFF0B2429.toInt(), 0xFF34D399.toInt(), 9f * d, 1)
            setPadding((9 * d).roundToInt(), (7 * d).roundToInt(), (9 * d).roundToInt(), (7 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        col.addView(teaAnswerTv)

        val objScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        val objRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        objScroll.addView(objRow)
        col.addView(objScroll)

        val asciiPreview = SentiaAsciiSpatialViewportView(activity).apply {
            background = SenviaUiChrome.roundedPanel(0xFF050F14.toInt(), SenviaUiChrome.PRIMARY_CYAN, 9f * d, 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (148 * d).roundToInt()).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        col.addView(asciiPreview)

        val reportTv = TextView(activity).apply {
            typeface = tf; textSize = 9.5f; setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF091A22.toInt(), SenviaUiChrome.BORDER_TEAL, 9f * d, 1)
            setPadding((9 * d).roundToInt(), (8 * d).roundToInt(), (9 * d).roundToInt(), (8 * d).roundToInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        col.addView(reportTv)

        fun smallBtn(lbl: String, stroke: Int, fill: Int = 0xFF0E252B.toInt(), fn: () -> Unit): Button =
            Button(activity).apply {
                text = lbl; typeface = tf; textSize = 9.5f; isAllCaps = false
                minHeight = 0; minimumHeight = 0
                setPadding((8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(fill, stroke, 8f * d, 1)
                setOnClickListener { fn() }
            }

        val scaleLbl = TextView(activity).apply { typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE) }
        val scaleBar = SeekBar(activity).apply { max = 265 } // 0.35x .. 3.00x
        val roughLbl = TextView(activity).apply { typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE) }
        val roughBar = SeekBar(activity).apply { max = 100 }
        val emissLbl = TextView(activity).apply { typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE) }
        val emissBar = SeekBar(activity).apply { max = 100 }

        var suppressBars = false

        fun refreshView() {
            val o = currentObj
            val p = o.physical
            val hotAsk = if (o.id == ID_SANCTUARY_TEA) {
                "Is the Tea hot? ${if (p.isHot()) "YES" else "NO"} — ${String.format(Locale.US, "%.1f°C", p.temperatureC)} (${p.thermalStateLabel()})"
            } else {
                "${o.displayName}: ${String.format(Locale.US, "%.1f°C", p.temperatureC)} (${p.thermalStateLabel()}) • ${String.format(Locale.US, "%.2f kg", p.massKg)}"
            }
            teaAnswerTv.text = hotAsk
            teaAnswerTv.setTextColor(if (p.isHot()) 0xFFFDE047.toInt() else 0xFF69F0AE.toInt())
            reportTv.text = o.formatInspectionReport()
            if (o.id == ID_SANCTUARY_TEA) {
                SentiaAsciiSpatialRenderer.teaSteamOverride01 = p.steamFactor01()
            }
            asciiPreview.scene = AsciiSceneInstruction(
                objectKind = o.asciiPrimitive,
                objPath = o.objFilePath,
                color = asciiPreview.scene.color,
                fps = 12,
                stateBadge = if (p.isHot()) {
                    SentiaAsciiExpressionProtocol.AsciiExpressionState.CONFIRMED
                } else {
                    SentiaAsciiExpressionProtocol.AsciiExpressionState.READY
                },
            )
            suppressBars = true
            scaleBar.progress = ((o.scaleMul - 0.35f) * 100f).roundToInt().coerceIn(0, 265)
            scaleLbl.text = String.format(Locale.US, "Adapt Scale: %.2fx (recomputes Mass, Area, Inertia & k)", o.scaleMul)
            roughBar.progress = (o.texture.roughness01 * 100f).roundToInt().coerceIn(0, 100)
            roughLbl.text = String.format(Locale.US, "Texture Roughness: %.2f", o.texture.roughness01)
            emissBar.progress = (o.texture.emissive01 * 100f).roundToInt().coerceIn(0, 100)
            emissLbl.text = String.format(Locale.US, "Thermal / Surface Emissive: %.2f", o.texture.emissive01)
            suppressBars = false
        }

        for (o in allObjs) {
            objRow.addView(
                smallBtn(o.displayName.take(18), SenviaUiChrome.PRIMARY_CYAN) {
                    currentObj = o
                    refreshView()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = (5 * d).roundToInt()
                    }
                },
            )
        }

        // Thermal adaptation row
        val tempRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        tempRow.addView(
            smallBtn("🔥 Heat +25°C", 0xFFF59E0B.toInt(), 0xFF2B1B0C.toInt()) {
                val target = (currentObj.physical.temperatureC + 25.0).coerceAtMost(450.0)
                if (currentObj.id == ID_SANCTUARY_TEA) reheatTea(min(96.0, target)) else currentObj.adaptTemperature(target)
                refreshView()
                onAdapted?.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
            },
        )
        tempRow.addView(
            smallBtn("❄ Cool -25°C", 0xFF38BDF8.toInt(), 0xFF0A2230.toInt()) {
                val target = (currentObj.physical.temperatureC - 25.0).coerceAtLeast(4.0)
                if (currentObj.id == ID_SANCTUARY_TEA) coolTea(target) else currentObj.adaptTemperature(target)
                refreshView()
                onAdapted?.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
            },
        )
        tempRow.addView(
            smallBtn("🍵 Steep 82°C", 0xFF34D399.toInt(), 0xFF0D2820.toInt()) {
                if (currentObj.id == ID_SANCTUARY_TEA) reheatTea(82.0) else currentObj.adaptTemperature(82.0)
                refreshView()
                onAdapted?.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        col.addView(tempRow)

        // Material & Texture Swap strip
        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 9.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Adapt Material & Procedural Texture (updates density, c_p, k_th, IOR):"
            setPadding(0, (2 * d).roundToInt(), 0, (4 * d).roundToInt())
        })
        val matScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        val matRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for (preset in MATERIAL_PRESETS) {
            matRow.addView(
                smallBtn(preset.label, SenviaUiChrome.ACCENT_GOLD) {
                    currentObj.adaptMaterial(preset)
                    Toast.makeText(activity, "Adapted ${currentObj.displayName} -> ${preset.label}", Toast.LENGTH_SHORT).show()
                    refreshView()
                    onAdapted?.invoke()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = (5 * d).roundToInt()
                    }
                },
            )
        }
        matScroll.addView(matRow)
        col.addView(matScroll)

        scaleBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressBars) return
                currentObj.adaptScale(0.35f + p / 100f)
                refreshView()
                onAdapted?.invoke()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        roughBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressBars) return
                currentObj.texture.roughness01 = p / 100f
                refreshView()
                onAdapted?.invoke()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        emissBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppressBars) return
                currentObj.texture.emissive01 = p / 100f
                refreshView()
                onAdapted?.invoke()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        col.addView(scaleLbl); col.addView(scaleBar)
        col.addView(roughLbl); col.addView(roughBar)
        col.addView(emissLbl); col.addView(emissBar)

        refreshView()

        AlertDialog.Builder(activity)
            .setView(root)
            .setNeutralButton("ASCII Mono/Color") { _, _ ->
                asciiPreview.scene = asciiPreview.scene.copy(color = !asciiPreview.scene.color)
            }
            .setPositiveButton("Save & Done") { _, _ ->
                saveAdaptedStatesToDisk(activity)
                onAdapted?.invoke()
            }
            .show()
    }
}
