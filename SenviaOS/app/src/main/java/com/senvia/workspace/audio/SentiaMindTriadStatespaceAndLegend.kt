package com.senvia.workspace.audio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaRamSfsWorkspaceEngine
import com.senvia.workspace.grove.SenviaNoaaBiomeAndWorldManager
import com.senvia.workspace.shell.SenviaAdaptiveFormFactorAndEcoGovernor
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sentia Core Mind — Formal 3-Component Triad State Space (`ENV` / `USER` / `SYS`),
 * Trajectory History, Coherence & Shannon Entropy Metrics, Deterministic Self-Test
 * Scenario Injector, and Interactive Visual Key / Legend.
 *
 * Pure Kotlin core models & JSON serialization (zero `org.json.*` imports) so all
 * state-space math executes cleanly inside host JVM unit tests.
 */
data class EnvStateSpaceVector(
    val lux01: Float,
    val acousticRms01: Float,
    val avCorrelation01: Float,
    val opticalFlow01: Float,
    val humidity01: Float,
    val solarElevation01: Float,
    val skyWeather: String,
    val enclosure: String,
    val crowd: String,
    val spoofVerdict: String,
    val focusEntity: String,
    val biomeId: String,
    val latDeg: Float,
    val lonDeg: Float,
    val luxProvenance: String = "SIMULATED_OR_PREDEFINED",
) {
    fun toFloatArray6(): FloatArray = floatArrayOf(
        lux01.coerceIn(0f, 1f),
        acousticRms01.coerceIn(0f, 1f),
        avCorrelation01.coerceIn(0f, 1f),
        opticalFlow01.coerceIn(0f, 1f),
        humidity01.coerceIn(0f, 1f),
        solarElevation01.coerceIn(0f, 1f),
    )

    fun norm01(): Float {
        val v = toFloatArray6()
        var s = 0f
        for (x in v) s += x * x
        return (sqrt(s / v.size.toFloat())).coerceIn(0f, 1f)
    }

    fun toJson(): String = buildString {
        append("{")
        append("\"lux01\":${SentiaTriadStateSpaceEngine.fmt(lux01)},")
        append("\"acousticRms01\":${SentiaTriadStateSpaceEngine.fmt(acousticRms01)},")
        append("\"avCorrelation01\":${SentiaTriadStateSpaceEngine.fmt(avCorrelation01)},")
        append("\"opticalFlow01\":${SentiaTriadStateSpaceEngine.fmt(opticalFlow01)},")
        append("\"humidity01\":${SentiaTriadStateSpaceEngine.fmt(humidity01)},")
        append("\"solarElevation01\":${SentiaTriadStateSpaceEngine.fmt(solarElevation01)},")
        append("\"norm01\":${SentiaTriadStateSpaceEngine.fmt(norm01())},")
        append("\"skyWeather\":${SentiaTriadStateSpaceEngine.jsonStr(skyWeather)},")
        append("\"enclosure\":${SentiaTriadStateSpaceEngine.jsonStr(enclosure)},")
        append("\"crowd\":${SentiaTriadStateSpaceEngine.jsonStr(crowd)},")
        append("\"spoofVerdict\":${SentiaTriadStateSpaceEngine.jsonStr(spoofVerdict)},")
        append("\"focusEntity\":${SentiaTriadStateSpaceEngine.jsonStr(focusEntity)},")
        append("\"biomeId\":${SentiaTriadStateSpaceEngine.jsonStr(biomeId)},")
        append("\"latDeg\":${SentiaTriadStateSpaceEngine.fmt(latDeg)},")
        append("\"lonDeg\":${SentiaTriadStateSpaceEngine.fmt(lonDeg)},")
        append("\"luxProvenance\":${SentiaTriadStateSpaceEngine.jsonStr(luxProvenance)}")
        append("}")
    }
}

data class UserStateSpaceVector(
    val attention10: FloatArray,
    val motionVar01: Float,
    val touchCadence01: Float,
    val idleNorm01: Float,
    val attentionEntropyBits: Float,
    val occupation: String,
    val attentionLocus: String,
    val inferredNeed: String,
    val suggestedModule: String,
    val activeModule: String,
    val deferPrompts: Boolean,
    val handsFreeTts: Boolean,
    val quietChimes: Boolean,
) {
    fun topAttention01(): Float {
        var m = 0f
        for (v in attention10) if (v > m) m = v
        return m.coerceIn(0f, 1f)
    }

    fun toJson(): String = buildString {
        append("{")
        append("\"attention10\":[")
        for (i in attention10.indices) {
            if (i > 0) append(",")
            append(SentiaTriadStateSpaceEngine.fmt(attention10[i]))
        }
        append("],")
        append("\"topAttention01\":${SentiaTriadStateSpaceEngine.fmt(topAttention01())},")
        append("\"motionVar01\":${SentiaTriadStateSpaceEngine.fmt(motionVar01)},")
        append("\"touchCadence01\":${SentiaTriadStateSpaceEngine.fmt(touchCadence01)},")
        append("\"idleNorm01\":${SentiaTriadStateSpaceEngine.fmt(idleNorm01)},")
        append("\"entropyBits\":${SentiaTriadStateSpaceEngine.fmt(attentionEntropyBits)},")
        append("\"occupation\":${SentiaTriadStateSpaceEngine.jsonStr(occupation)},")
        append("\"attentionLocus\":${SentiaTriadStateSpaceEngine.jsonStr(attentionLocus)},")
        append("\"inferredNeed\":${SentiaTriadStateSpaceEngine.jsonStr(inferredNeed)},")
        append("\"suggestedModule\":${SentiaTriadStateSpaceEngine.jsonStr(suggestedModule)},")
        append("\"activeModule\":${SentiaTriadStateSpaceEngine.jsonStr(activeModule)},")
        append("\"deferPrompts\":$deferPrompts,")
        append("\"handsFreeTts\":$handsFreeTts,")
        append("\"quietChimes\":$quietChimes")
        append("}")
    }
}

data class SystemStateSpaceVector(
    val battery01: Float,
    val ramFreeRatio01: Float,
    val ramSfsFill01: Float,
    val computeHeadroom01: Float,
    val heartRateNorm01: Float,
    val pulseAmplitude01: Float,
    val healthState: String,
    val isCharging: Boolean,
    val availRamMb: Int,
    val totalRamMb: Int,
    val ramSfsAllocatedKb: Long,
    val ecoTier: String,
    val llmCtxK: Int,
    val heartBpm: Int,
    val heartProvenance: String = "SIMULATED_OR_PREDEFINED",
) {
    fun toFloatArray6(): FloatArray = floatArrayOf(
        battery01.coerceIn(0f, 1f),
        ramFreeRatio01.coerceIn(0f, 1f),
        ramSfsFill01.coerceIn(0f, 1f),
        computeHeadroom01.coerceIn(0f, 1f),
        heartRateNorm01.coerceIn(0f, 1f),
        pulseAmplitude01.coerceIn(0f, 1f),
    )

    fun norm01(): Float {
        val v = toFloatArray6()
        var s = 0f
        for (x in v) s += x * x
        return (sqrt(s / v.size.toFloat())).coerceIn(0f, 1f)
    }

    fun toJson(): String = buildString {
        append("{")
        append("\"battery01\":${SentiaTriadStateSpaceEngine.fmt(battery01)},")
        append("\"ramFreeRatio01\":${SentiaTriadStateSpaceEngine.fmt(ramFreeRatio01)},")
        append("\"ramSfsFill01\":${SentiaTriadStateSpaceEngine.fmt(ramSfsFill01)},")
        append("\"computeHeadroom01\":${SentiaTriadStateSpaceEngine.fmt(computeHeadroom01)},")
        append("\"heartRateNorm01\":${SentiaTriadStateSpaceEngine.fmt(heartRateNorm01)},")
        append("\"pulseAmplitude01\":${SentiaTriadStateSpaceEngine.fmt(pulseAmplitude01)},")
        append("\"norm01\":${SentiaTriadStateSpaceEngine.fmt(norm01())},")
        append("\"healthState\":${SentiaTriadStateSpaceEngine.jsonStr(healthState)},")
        append("\"isCharging\":$isCharging,")
        append("\"availRamMb\":$availRamMb,")
        append("\"totalRamMb\":$totalRamMb,")
        append("\"ramSfsAllocatedKb\":$ramSfsAllocatedKb,")
        append("\"ecoTier\":${SentiaTriadStateSpaceEngine.jsonStr(ecoTier)},")
        append("\"llmCtxK\":$llmCtxK,")
        append("\"heartBpm\":$heartBpm,")
        append("\"heartProvenance\":${SentiaTriadStateSpaceEngine.jsonStr(heartProvenance)}")
        append("}")
    }
}

data class TriadStateSpaceSnapshot(
    val timestampMs: Long,
    val activeScenarioId: String,
    val env: EnvStateSpaceVector,
    val user: UserStateSpaceVector,
    val sys: SystemStateSpaceVector,
    val triadCoherence01: Float,
) {
    fun toJson(): String = buildString {
        append("{")
        append("\"ts\":$timestampMs,")
        append("\"scenario\":${SentiaTriadStateSpaceEngine.jsonStr(activeScenarioId)},")
        append("\"coherence01\":${SentiaTriadStateSpaceEngine.fmt(triadCoherence01)},")
        append("\"env\":${env.toJson()},")
        append("\"user\":${user.toJson()},")
        append("\"sys\":${sys.toJson()}")
        append("}")
    }
}

object SentiaTriadStateSpaceEngine {

    enum class TriadTestScenario(
        val id: String,
        val shortLabel: String,
        val accentArgb: Int,
        val description: String,
    ) {
        LIVE_AUTO("live_auto", "Live Auto", 0xFF34D399.toInt(), "Real sensors, battery, RAM-SFS, and active audio fusion."),
        OUTDOOR_RAIN_WALKING("outdoor_rain_walking", "Rain Walk", 0xFF38BDF8.toInt(), "Outdoor rainstorm, brisk walking gait, hands-free TTS HUD."),
        NIGHT_FOCUS_LIBRARY("night_focus_library", "Night Study", 0xFF2DD4BF.toInt(), "Quiet indoor night, reading/studying in Grove Library, calm 60 BPM heart."),
        SUNNY_MUSIC_CHARGING("sunny_music_charging", "Music+Charge", 0xFFFDE047.toInt(), "Sunny morning indoors, active 7-band music EQ, charging surge."),
        DRIVING_HANDSFREE_NAV("driving_handsfree_nav", "Driving", 0xFFF59E0B.toInt(), "Overcast highway transit, hands-free voice prompts, defer popups."),
        LOW_BATTERY_MEM_PRESSURE("low_battery_mem_pressure", "Low-Batt", 0xFFEF4444.toInt(), "11% battery outline heart, high compute pressure, Eco Governor conserving."),
        ;

        companion object {
            fun fromId(raw: String): TriadTestScenario {
                val k = raw.trim().lowercase(Locale.US)
                return values().firstOrNull { it.id == k } ?: LIVE_AUTO
            }
        }
    }

    data class EnvOverrideSpec(
        val sky: SentiaSituationalMind.SkyWeatherState,
        val enclosure: SentiaSituationalMind.EnclosureState,
        val crowd: SentiaSituationalMind.CrowdState,
        val spoof: SentiaSituationalMind.SpoofVerdict,
        val focus: SentiaSituationalMind.FocusEntity,
        val lux01: Float,
        val acousticRms01: Float,
        val avCorr01: Float,
        val optFlow01: Float,
        val bands7: FloatArray,
    )

    data class LegendItem(val symbol: String, val colorArgb: Int, val title: String, val meaning: String)
    data class LegendSection(val paneCode: String, val title: String, val accentArgb: Int, val items: List<LegendItem>)

    val ENV_AXIS_LABELS = arrayOf("Lux", "Acoust", "AVCorr", "OptFlw", "Humid", "SolElv")
    val USER_AXIS_LABELS = arrayOf("UI", "Task", "Talk", "Walk", "Media", "Rest", "Music", "Video", "Drive", "Sleep")
    val SYS_AXIS_LABELS = arrayOf("Batt", "FreeRM", "SNVSFS", "Headrm", "BPMn", "Pulse")

    val LEGEND_SECTIONS: List<LegendSection> = listOf(
        LegendSection(
            paneCode = "ENV",
            title = "ENV — Environment State Space S_env ∈ [0,1]⁶",
            accentArgb = 0xFF38BDF8.toInt(),
            items = listOf(
                LegendItem("☀", 0xFFFDE047.toInt(), "Sunny Day Sky", "High ambient lux (>0.55) / positive solar elevation."),
                LegendItem("🌧", 0xFF7DD3FC.toInt(), "Raining / Overcast", "Broadband 2.8–12.8 kHz drop energy or high cloud cover."),
                LegendItem("🌙", 0xFFFEF08A.toInt(), "Clear Night Sky", "Low lux nocturnal state with twinkling stars & crescent moon."),
                LegendItem("▬", 0xFF1B4332.toInt(), "Horizon Floor Strip", "Green turf + conifers = OUTSIDE • Warm wood + lamp = INSIDE."),
                LegendItem("▮▮", 0xCC38BDF8.toInt(), "7-Band Audio EQ", "Live Engine Ear RMS & sub-band spectrum (bass → treble)."),
                LegendItem("🛡", 0xFF2DD4BF.toInt(), "Spoof / Focus Badge", "REAL_PRESENCE vs TV/Speaker spoof check & active sound entity."),
            ),
        ),
        LegendSection(
            paneCode = "USER",
            title = "USER — Operator State Space S_user ∈ [0,1]¹⁰",
            accentArgb = 0xFF2DD4BF.toInt(),
            items = listOf(
                LegendItem("◉", 0xFF00E5FF.toInt(), "Occupation Pose", "Animated silhouette across 15 everyday states (Focus, Music, Walk, Drive, Sleep, Read, Craft, Tea…)."),
                LegendItem("○", 0xFF69F0AE.toInt(), "Attention Arc Ring", "Circular arc sweep (0°–360°) = top leaky-attention weight w_max ∈ [0,1] (certainty)."),
                LegendItem("H", 0xFFA78BFA.toInt(), "Shannon Entropy (bits)", "Low H = crisp single focus • High H = split/ambiguous attention."),
                LegendItem("→", 0xFFFBBF24.toInt(), "Policy & Need Cue", "Auto-inferred defer-prompts, hands-free TTS, or mute-chimes safety policy."),
            ),
        ),
        LegendSection(
            paneCode = "SYS",
            title = "SYS — System Health State Space S_sys ∈ [0,1]⁶",
            accentArgb = 0xFF34D399.toInt(),
            items = listOf(
                LegendItem("♥", 0xFFFF4D6D.toInt(), "HEALTHY (Emerald/Rose)", "Nominal battery & RAM, 72 BPM implicit heart (x²+y²−1)³ ≤ x²y³."),
                LegendItem("♥⚡", 0xFF38F8FF.toInt(), "CHARGING (Cyan)", "External power connected, 81 BPM surge beat."),
                LegendItem("♥!", 0xFFFBBF24.toInt(), "COMPUTE_BUSY (Amber)", "Local LLM/DSP busy, accelerated 111 BPM pulse."),
                LegendItem("♡", 0xFFEF4444.toInt(), "LOW_BATTERY (Red Outline)", "≤15% discharging — hollow outline heart warning + Eco conserving."),
                LegendItem("♥◆", 0xFFC084FC.toInt(), "MEM_PRESSURE (Violet)", "Free RAM <14% — recommends trimming RAM-SFS packs."),
                LegendItem("~", 0xFF34D399.toInt(), "QRS-T ECG Trace", "Animated systolic pulse wave driven by pulse = max(0, sin(φ))⁶."),
            ),
        ),
    )

    private const val HISTORY_CAP = 32
    private val historyLock = Any()
    private val historyRing = ArrayList<TriadStateSpaceSnapshot>(HISTORY_CAP)

    @Volatile var activeScenario: TriadTestScenario = TriadTestScenario.LIVE_AUTO
        private set
    @Volatile var activeEnvOverride: EnvOverrideSpec? = null
        private set
    @Volatile var activeSysOverride: SentiaPanoramicSystemHeart.LiveSystemSnapshot? = null
        private set
    @Volatile var activeUserMotionOverride01: Float = -1f
        private set
    @Volatile var activeUserTouchCadenceOverride01: Float = -1f
        private set
    @Volatile var activeUserIdleOverride01: Float = -1f
        private set
    @Volatile var activeUserEcoTierOverride: String? = null
        private set
    @Volatile var activeHeartBpmOverride: Int = -1
        private set

    fun fmt(v: Float): String = String.format(Locale.US, "%.3f", v.coerceIn(-999f, 999f))
    fun jsonStr(s: String): String = buildString {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }

    fun effectiveSkyState(mind: SentiaSituationalMind): SentiaSituationalMind.SkyWeatherState =
        activeEnvOverride?.sky ?: mind.skyState

    fun effectiveEnclosure(mind: SentiaSituationalMind): SentiaSituationalMind.EnclosureState =
        activeEnvOverride?.enclosure ?: mind.enclosure

    fun effectiveCrowd(mind: SentiaSituationalMind): SentiaSituationalMind.CrowdState =
        activeEnvOverride?.crowd ?: mind.crowd

    fun effectiveSpoof(mind: SentiaSituationalMind): SentiaSituationalMind.SpoofVerdict =
        activeEnvOverride?.spoof ?: mind.spoofVerdict

    fun effectiveFocus(mind: SentiaSituationalMind): SentiaSituationalMind.FocusEntity =
        activeEnvOverride?.focus ?: mind.focusEntity

    fun effectiveBands7(animSec: Float): FloatArray {
        val ov = activeEnvOverride
        if (ov != null) {
            return FloatArray(7) { i ->
                val wave = 0.55f + 0.45f * abs(sin(animSec * (2.2f + i * 0.65f) + i))
                (ov.bands7[i] * wave).coerceIn(0.04f, 1f)
            }
        }
        val earSnap = EngineEarBridge.latest
        val earE = (earSnap.rmsPermille / 1000f).coerceIn(0f, 1f)
        return FloatArray(7) { bi ->
            val bVal = if (earSnap.active && earSnap.bands16.size >= 14) {
                (earSnap.bands16[bi * 2] / 1000f).coerceIn(0f, 1f)
            } else 0f
            val wave = 0.25f + 0.75f * abs(sin(animSec * (2.6f + bi * 0.5f) + bi))
            (max(earE, bVal) * 0.85f * wave + 0.06f).coerceIn(0.05f, 1f)
        }
    }

    fun effectiveSysSnapshot(context: Context?): SentiaPanoramicSystemHeart.LiveSystemSnapshot {
        val ov = activeSysOverride
        if (ov != null) return ov
        if (context == null) {
            return SentiaPanoramicSystemHeart.LiveSystemSnapshot(
                state = SentiaPanoramicSystemHeart.SystemHealthState.HEALTHY,
                batteryPct = 82,
                isCharging = false,
                availRamMb = 2048L,
                totalRamMb = 4096L,
                llmBusy = false,
                ctxK = 8,
            )
        }
        return SentiaPanoramicSystemHeart.sampleSystemState(context)
    }

    fun computeAttentionEntropyBits(weights: FloatArray): Float {
        var sum = 0f
        for (w in weights) if (w > 0f) sum += w
        if (sum <= 1e-5f) return 0f
        var h = 0.0
        for (w in weights) {
            if (w > 1e-6f) {
                val p = (w / sum).toDouble()
                h -= p * (ln(p) / ln(2.0))
            }
        }
        return h.toFloat().coerceIn(0f, 3.33f)
    }

    fun computeTriadCoherence01(
        env: EnvStateSpaceVector,
        user: UserStateSpaceVector,
        sys: SystemStateSpaceVector,
    ): Float {
        // High coherence when attention is focused (low entropy), environment is coherent (real presence / moderate noise),
        // and system has battery/RAM headroom.
        val focusScore = (1f - (user.attentionEntropyBits / 3.3219f)).coerceIn(0f, 1f)
        val envStability = (0.55f * (1f - abs(env.acousticRms01 - 0.35f)) + 0.45f * (0.4f + 0.6f * env.avCorrelation01)).coerceIn(0f, 1f)
        val sysVitality = (0.45f * sys.battery01 + 0.35f * sys.ramFreeRatio01 + 0.20f * sys.computeHeadroom01).coerceIn(0f, 1f)
        return (0.36f * focusScore + 0.30f * envStability + 0.34f * sysVitality).coerceIn(0f, 1f)
    }

    fun applyScenario(idRaw: String): TriadStateSpaceSnapshot {
        val sc = TriadTestScenario.fromId(idRaw)
        activeScenario = sc
        val u = SentiaMindSharedBus.userState
        when (sc) {
            TriadTestScenario.LIVE_AUTO -> {
                activeEnvOverride = null
                activeSysOverride = null
                activeUserMotionOverride01 = -1f
                activeUserTouchCadenceOverride01 = -1f
                activeUserIdleOverride01 = -1f
                activeUserEcoTierOverride = null
                activeHeartBpmOverride = -1
                u.setManualStateOverride(null)
            }
            TriadTestScenario.OUTDOOR_RAIN_WALKING -> {
                activeEnvOverride = EnvOverrideSpec(
                    sky = SentiaSituationalMind.SkyWeatherState.RAINING,
                    enclosure = SentiaSituationalMind.EnclosureState.OUTSIDE,
                    crowd = SentiaSituationalMind.CrowdState.FOCUSED,
                    spoof = SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE,
                    focus = SentiaSituationalMind.FocusEntity.NONE,
                    lux01 = 0.28f, acousticRms01 = 0.62f, avCorr01 = 0.74f, optFlow01 = 0.68f,
                    bands7 = floatArrayOf(0.28f, 0.34f, 0.42f, 0.56f, 0.78f, 0.90f, 0.84f),
                )
                activeSysOverride = SentiaPanoramicSystemHeart.LiveSystemSnapshot(
                    SentiaPanoramicSystemHeart.SystemHealthState.HEALTHY, 86, false, 3120L, 6144L, false, 8,
                )
                setAttentionPreset(u, floatArrayOf(0.10f, 0.08f, 0.05f, 0.92f, 0.06f, 0.02f, 0.14f, 0.0f, 0.0f, 0.0f))
                u.setManualStateOverride(SentiaUserStateModel.OccupationState.IN_TRANSIT)
                u.setForegroundModule("SANCTUARY")
                activeUserMotionOverride01 = 0.78f
                activeUserTouchCadenceOverride01 = 0.18f
                activeUserIdleOverride01 = 0.14f
                activeUserEcoTierOverride = "BALANCED"
                activeHeartBpmOverride = 72
            }
            TriadTestScenario.NIGHT_FOCUS_LIBRARY -> {
                activeEnvOverride = EnvOverrideSpec(
                    sky = SentiaSituationalMind.SkyWeatherState.CLEAR_NIGHT,
                    enclosure = SentiaSituationalMind.EnclosureState.INSIDE,
                    crowd = SentiaSituationalMind.CrowdState.QUIET,
                    spoof = SentiaSituationalMind.SpoofVerdict.AMBIENT_FIELD,
                    focus = SentiaSituationalMind.FocusEntity.NONE,
                    lux01 = 0.12f, acousticRms01 = 0.11f, avCorr01 = 0.88f, optFlow01 = 0.06f,
                    bands7 = floatArrayOf(0.18f, 0.14f, 0.12f, 0.10f, 0.09f, 0.07f, 0.05f),
                )
                activeSysOverride = SentiaPanoramicSystemHeart.LiveSystemSnapshot(
                    SentiaPanoramicSystemHeart.SystemHealthState.SOVEREIGN_CALM, 74, false, 3840L, 6144L, false, 8,
                )
                setAttentionPreset(u, floatArrayOf(0.72f, 0.18f, 0.02f, 0.02f, 0.04f, 0.05f, 0.08f, 0.0f, 0.0f, 0.0f))
                u.setManualStateOverride(SentiaUserStateModel.OccupationState.READING_STUDYING)
                u.setForegroundModule("GROVE_LIBRARY")
                activeUserMotionOverride01 = 0.05f
                activeUserTouchCadenceOverride01 = 0.42f
                activeUserIdleOverride01 = 0.08f
                activeUserEcoTierOverride = "BALANCED"
                activeHeartBpmOverride = 60
            }
            TriadTestScenario.SUNNY_MUSIC_CHARGING -> {
                activeEnvOverride = EnvOverrideSpec(
                    sky = SentiaSituationalMind.SkyWeatherState.SUNNY_DAY,
                    enclosure = SentiaSituationalMind.EnclosureState.INSIDE,
                    crowd = SentiaSituationalMind.CrowdState.FOCUSED,
                    spoof = SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE,
                    focus = SentiaSituationalMind.FocusEntity.MUSIC,
                    lux01 = 0.84f, acousticRms01 = 0.74f, avCorr01 = 0.91f, optFlow01 = 0.22f,
                    bands7 = floatArrayOf(0.88f, 0.92f, 0.78f, 0.70f, 0.64f, 0.58f, 0.44f),
                )
                activeSysOverride = SentiaPanoramicSystemHeart.LiveSystemSnapshot(
                    SentiaPanoramicSystemHeart.SystemHealthState.CHARGING, 92, true, 4210L, 6144L, false, 16,
                )
                setAttentionPreset(u, floatArrayOf(0.28f, 0.08f, 0.04f, 0.04f, 0.34f, 0.02f, 0.95f, 0.0f, 0.0f, 0.0f))
                u.setManualStateOverride(SentiaUserStateModel.OccupationState.LISTENING_MUSIC)
                u.setForegroundModule("ENGINE_EAR")
                activeUserMotionOverride01 = 0.26f
                activeUserTouchCadenceOverride01 = 0.54f
                activeUserIdleOverride01 = 0.05f
                activeUserEcoTierOverride = "HIGH_THROUGHPUT"
                activeHeartBpmOverride = 81
            }
            TriadTestScenario.DRIVING_HANDSFREE_NAV -> {
                activeEnvOverride = EnvOverrideSpec(
                    sky = SentiaSituationalMind.SkyWeatherState.OVERCAST,
                    enclosure = SentiaSituationalMind.EnclosureState.OUTSIDE,
                    crowd = SentiaSituationalMind.CrowdState.CROWDED,
                    spoof = SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE,
                    focus = SentiaSituationalMind.FocusEntity.HUMAN_VOICE,
                    lux01 = 0.46f, acousticRms01 = 0.52f, avCorr01 = 0.68f, optFlow01 = 0.94f,
                    bands7 = floatArrayOf(0.74f, 0.62f, 0.48f, 0.44f, 0.36f, 0.28f, 0.20f),
                )
                activeSysOverride = SentiaPanoramicSystemHeart.LiveSystemSnapshot(
                    SentiaPanoramicSystemHeart.SystemHealthState.CHARGING, 68, true, 2940L, 6144L, false, 8,
                )
                setAttentionPreset(u, floatArrayOf(0.05f, 0.05f, 0.16f, 0.38f, 0.05f, 0.0f, 0.20f, 0.0f, 0.96f, 0.0f))
                u.setManualStateOverride(SentiaUserStateModel.OccupationState.DRIVING)
                u.setForegroundModule("OBD_COCKPIT")
                activeUserMotionOverride01 = 0.85f
                activeUserTouchCadenceOverride01 = 0.06f
                activeUserIdleOverride01 = 0.25f
                activeUserEcoTierOverride = "BALANCED"
                activeHeartBpmOverride = 81
            }
            TriadTestScenario.LOW_BATTERY_MEM_PRESSURE -> {
                activeEnvOverride = EnvOverrideSpec(
                    sky = SentiaSituationalMind.SkyWeatherState.CLEAR_NIGHT,
                    enclosure = SentiaSituationalMind.EnclosureState.INSIDE,
                    crowd = SentiaSituationalMind.CrowdState.QUIET,
                    spoof = SentiaSituationalMind.SpoofVerdict.AMBIENT_FIELD,
                    focus = SentiaSituationalMind.FocusEntity.FAN_APPLIANCE,
                    lux01 = 0.16f, acousticRms01 = 0.24f, avCorr01 = 0.50f, optFlow01 = 0.04f,
                    bands7 = floatArrayOf(0.46f, 0.38f, 0.22f, 0.14f, 0.10f, 0.08f, 0.06f),
                )
                activeSysOverride = SentiaPanoramicSystemHeart.LiveSystemSnapshot(
                    SentiaPanoramicSystemHeart.SystemHealthState.LOW_BATTERY, 11, false, 580L, 6144L, true, 4,
                )
                setAttentionPreset(u, floatArrayOf(0.88f, 0.12f, 0.0f, 0.0f, 0.0f, 0.04f, 0.0f, 0.0f, 0.0f, 0.0f))
                u.setManualStateOverride(SentiaUserStateModel.OccupationState.DEEP_FOCUS)
                u.setForegroundModule("CFG_ECO")
                activeUserMotionOverride01 = 0.03f
                activeUserTouchCadenceOverride01 = 0.62f
                activeUserIdleOverride01 = 0.04f
                activeUserEcoTierOverride = "COMPACT_LOW_RAM"
                activeHeartBpmOverride = 123
            }
        }
        u.evaluateAndRender(SentiaMindSharedBus.mind, isSynthTransportPlaying = (sc == TriadTestScenario.SUNNY_MUSIC_CHARGING))
        return captureSnapshot(null, 0.35f)
    }

    private fun setAttentionPreset(u: SentiaUserStateModel, target10: FloatArray) {
        for (i in 0 until min(u.attentionWeights.size, target10.size)) {
            u.attentionWeights[i] = target10[i].coerceIn(0f, 1f)
        }
    }

    fun captureSnapshot(context: Context?, animPhase01: Float = 0.25f): TriadStateSpaceSnapshot {
        val m = SentiaMindSharedBus.mind
        val u = SentiaMindSharedBus.userState
        val envOv = activeEnvOverride
        val sys = effectiveSysSnapshot(context)
        val biome = runCatching { SenviaNoaaBiomeAndWorldManager.activeBiome }.getOrNull()
        val earSnap = EngineEarBridge.latest

        val realLux01 = if (envOv == null && context != null) PotosHumanCoordinationHub.measuredLux01OrNull() else null
        val envLux = envOv?.lux01 ?: realLux01 ?: when (effectiveSkyState(m)) {
            SentiaSituationalMind.SkyWeatherState.SUNNY_DAY -> 0.80f
            SentiaSituationalMind.SkyWeatherState.OVERCAST -> 0.45f
            SentiaSituationalMind.SkyWeatherState.RAINING -> 0.30f
            SentiaSituationalMind.SkyWeatherState.CLEAR_NIGHT -> 0.14f
        }
        val luxProv = if (realLux01 != null) PotosDataProvenance.MEASURED_VALIDATED.wire else PotosDataProvenance.SIMULATED_OR_PREDEFINED.wire
        val envAcoust = envOv?.acousticRms01 ?: (earSnap.rmsPermille / 1000f).coerceIn(0f, 1f)
        val envAvCorr = envOv?.avCorr01 ?: if (effectiveSpoof(m) == SentiaSituationalMind.SpoofVerdict.REAL_PRESENCE) 0.82f else 0.42f
        val envOptFlow = envOv?.optFlow01 ?: (EngineEarOpticalConfirm.latestResult.flowMagQ16.toFloat() / 65536f).coerceIn(0f, 1f)
        val envHumid = runCatching { SenviaNoaaBiomeAndWorldManager.noaaHumidity01 }.getOrDefault(0.60f).coerceIn(0f, 1f)
        val envSolElv = when (effectiveSkyState(m)) {
            SentiaSituationalMind.SkyWeatherState.SUNNY_DAY -> 0.78f
            SentiaSituationalMind.SkyWeatherState.OVERCAST -> 0.54f
            SentiaSituationalMind.SkyWeatherState.RAINING -> 0.44f
            SentiaSituationalMind.SkyWeatherState.CLEAR_NIGHT -> 0.10f
        }
        val envVec = EnvStateSpaceVector(
            lux01 = envLux,
            acousticRms01 = envAcoust,
            avCorrelation01 = envAvCorr,
            opticalFlow01 = envOptFlow,
            humidity01 = envHumid,
            solarElevation01 = envSolElv,
            skyWeather = effectiveSkyState(m).name,
            enclosure = effectiveEnclosure(m).name,
            crowd = effectiveCrowd(m).name,
            spoofVerdict = effectiveSpoof(m).name,
            focusEntity = effectiveFocus(m).name,
            biomeId = biome?.id ?: "PNW_FOREST",
            latDeg = biome?.latitudeDeg ?: 48.7519f,
            lonDeg = biome?.longitudeDeg ?: -122.4787f,
            luxProvenance = luxProv,
        )

        val attCopy = FloatArray(10) { i -> u.attentionWeights.getOrElse(i) { 0f }.coerceIn(0f, 1f) }
        val motion01 = if (activeUserMotionOverride01 >= 0f) activeUserMotionOverride01 else (attCopy[3] * 0.8f + attCopy[8] * 0.9f).coerceIn(0f, 1f)
        val touch01 = if (activeUserTouchCadenceOverride01 >= 0f) activeUserTouchCadenceOverride01 else attCopy[0].coerceIn(0f, 1f)
        val idle01 = if (activeUserIdleOverride01 >= 0f) activeUserIdleOverride01 else max(attCopy[5], attCopy[9]).coerceIn(0f, 1f)
        val entropy = computeAttentionEntropyBits(attCopy)
        val userVec = UserStateSpaceVector(
            attention10 = attCopy,
            motionVar01 = motion01,
            touchCadence01 = touch01,
            idleNorm01 = idle01,
            attentionEntropyBits = entropy,
            occupation = u.occupation.shortTag,
            attentionLocus = u.attentionLocus.label,
            inferredNeed = u.inferredNeed.cueText,
            suggestedModule = u.inferredNeed.suggestedModule,
            activeModule = u.activeWorkspaceModule,
            deferPrompts = u.shouldDeferNonCriticalPrompts(),
            handsFreeTts = u.prefersHandsFreeTts(),
            quietChimes = u.shouldMuteAudibleChimes(),
        )

        val ramSfsBytes = runCatching { SenviaRamSfsWorkspaceEngine.totalAllocatedBytes() }.getOrDefault(0L)
        val ramSfsKb = ramSfsBytes / 1024L
        val ramFreeRatio = (sys.availRamMb.toFloat() / sys.totalRamMb.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val computeHead = (if (sys.llmBusy) 0.25f else 0.88f) * (0.4f + 0.6f * ramFreeRatio)
        val potosProv = PotosBiometricEngine.activeProvenance
        val usePotosHeart = activeHeartBpmOverride <= 0 && context != null && potosProv != PotosDataProvenance.SIMULATED_OR_PREDEFINED
        val bpm = when {
            activeHeartBpmOverride > 0 -> activeHeartBpmOverride
            usePotosHeart -> PotosBiometricEngine.entrainer.systemBpm.roundToInt()
            else -> (sys.state.beatHz * 60f).roundToInt()
        }
        val heartProv = when {
            activeHeartBpmOverride > 0 -> PotosDataProvenance.SIMULATED_OR_PREDEFINED.wire
            usePotosHeart -> potosProv.wire
            else -> PotosDataProvenance.SIMULATED_OR_PREDEFINED.wire
        }
        val sinP = max(0f, sin(animPhase01 * 2f * Math.PI.toFloat()))
        val pulse = if (usePotosHeart) PotosBiometricEngine.entrainer.systolePulse01.coerceIn(0f, 1f) else (sinP * sinP * sinP * sinP * sinP * sinP)
        val ecoTierLabel = activeUserEcoTierOverride ?: if (context != null) {
            runCatching { SenviaAdaptiveFormFactorAndEcoGovernor.currentDeviceTier(context).name }.getOrDefault("BALANCED")
        } else "BALANCED"
        val sysVec = SystemStateSpaceVector(
            battery01 = (sys.batteryPct / 100f).coerceIn(0f, 1f),
            ramFreeRatio01 = ramFreeRatio,
            ramSfsFill01 = (ramSfsKb.toFloat() / 65536f).coerceIn(0f, 1f),
            computeHeadroom01 = computeHead.coerceIn(0f, 1f),
            heartRateNorm01 = ((bpm - 40f) / 100f).coerceIn(0f, 1f),
            pulseAmplitude01 = pulse.coerceIn(0f, 1f),
            healthState = sys.state.name,
            isCharging = sys.isCharging,
            availRamMb = sys.availRamMb.toInt(),
            totalRamMb = sys.totalRamMb.toInt(),
            ramSfsAllocatedKb = ramSfsKb,
            ecoTier = ecoTierLabel,
            llmCtxK = sys.ctxK,
            heartBpm = bpm,
            heartProvenance = heartProv,
        )

        val coherence = computeTriadCoherence01(envVec, userVec, sysVec)
        val snap = TriadStateSpaceSnapshot(
            timestampMs = System.currentTimeMillis(),
            activeScenarioId = activeScenario.id,
            env = envVec,
            user = userVec,
            sys = sysVec,
            triadCoherence01 = coherence,
        )
        synchronized(historyLock) {
            if (historyRing.size >= HISTORY_CAP) historyRing.removeAt(0)
            historyRing.add(snap)
        }
        return snap
    }

    fun recentHistory(): List<TriadStateSpaceSnapshot> = synchronized(historyLock) { historyRing.toList() }

    fun createTriadStateSpaceExplorerView(context: Context): View {
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val view = object : View(context) {
            private val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF081820.toInt(); style = Paint.Style.FILL }
            private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SenviaUiChrome.BORDER_TEAL; style = Paint.Style.STROKE; strokeWidth = 1.2f * d }
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * d; strokeCap = Paint.Cap.ROUND }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
            private val rTmp = RectF()

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat(); val h = height.toFloat()
                if (w < 40f || h < 40f) return
                val snap = captureSnapshot(context, ((System.currentTimeMillis() % 1000L) / 1000f))

                rTmp.set(0f, 0f, w, h)
                canvas.drawRoundRect(rTmp, 10f * d, 10f * d, bgP)
                rTmp.inset(0.8f * d, 0.8f * d)
                canvas.drawRoundRect(rTmp, 9f * d, 9f * d, strokeP)

                val pad = 8f * d
                val gap = 6f * d
                val colW = (w - pad * 2f - gap * 2f) / 3f

                txtP.textSize = 8.4f * d
                txtP.color = SenviaUiChrome.ACCENT_GOLD
                txtP.textAlign = Paint.Align.LEFT
                canvas.drawText(
                    "TRIAD STATE SPACES  •  COHERENCE=${(snap.triadCoherence01 * 100f).roundToInt()}%  •  MODE=${snap.activeScenarioId.uppercase(Locale.US)}",
                    pad, 13f * d, txtP,
                )

                val barTop = 21f * d
                val barAreaH = h - 68f * d
                drawVectorBank(canvas, pad, barTop, colW, barAreaH, "S_env [6D]", ENV_AXIS_LABELS, snap.env.toFloatArray6(), 0xFF38BDF8.toInt())
                drawVectorBank(canvas, pad + colW + gap, barTop, colW, barAreaH, "S_user [10D] H=${String.format(Locale.US, "%.2f", snap.user.attentionEntropyBits)}b", USER_AXIS_LABELS, snap.user.attention10, 0xFF2DD4BF.toInt())
                drawVectorBank(canvas, pad + (colW + gap) * 2f, barTop, colW, barAreaH, "S_sys [6D] ${snap.sys.heartBpm}BPM", SYS_AXIS_LABELS, snap.sys.toFloatArray6(), 0xFF34D399.toInt())

                // 32-step Trajectory Phase Sparkline Strip at bottom (caption cleanly ABOVE traces)
                val hist = recentHistory()
                val spLeft = pad
                val spW = w - pad * 2f
                txtP.textSize = 6.9f * d; txtP.color = 0xFF94A3B8.toInt(); txtP.textAlign = Paint.Align.LEFT
                canvas.drawText("TRAJECTORY (${hist.size}/$HISTORY_CAP):  Cyan=‖S_env‖  Teal=max(S_user)  Rose=‖S_sys‖  Gold=Coherence", spLeft + 2f * d, h - 34f * d, txtP)
                val spTop = h - 29f * d
                val spH = 22f * d
                fillP.color = 0xFF050E13.toInt()
                rTmp.set(spLeft, spTop, spLeft + spW, spTop + spH)
                canvas.drawRoundRect(rTmp, 5f * d, 5f * d, fillP)

                if (hist.size >= 2) {
                    drawTrace(canvas, hist, spLeft, spTop, spW, spH, 0xFF38BDF8.toInt()) { it.env.norm01() }
                    drawTrace(canvas, hist, spLeft, spTop, spW, spH, 0xFF2DD4BF.toInt()) { it.user.topAttention01() }
                    drawTrace(canvas, hist, spLeft, spTop, spW, spH, 0xFFFF4D6D.toInt()) { it.sys.norm01() }
                    drawTrace(canvas, hist, spLeft, spTop, spW, spH, 0xFFFDE047.toInt()) { it.triadCoherence01 }
                }
            }

            private fun drawVectorBank(
                canvas: Canvas, x: Float, y: Float, bw: Float, bh: Float,
                title: String, labels: Array<String>, values: FloatArray, accent: Int,
            ) {
                fillP.color = 0xFF0C2029.toInt()
                rTmp.set(x, y, x + bw, y + bh)
                canvas.drawRoundRect(rTmp, 6f * d, 6f * d, fillP)
                txtP.textSize = 7.4f * d; txtP.color = accent; txtP.textAlign = Paint.Align.LEFT
                canvas.drawText(title, x + 4f * d, y + 10f * d, txtP)

                val innerTop = y + 14f * d
                val innerH = (bh - 17f * d).coerceAtLeast(16f)
                val n = min(labels.size, values.size)
                val rowH = innerH / n.toFloat()
                val lblW = if (n >= 10) 27f * d else 30f * d
                for (i in 0 until n) {
                    val ry = innerTop + i * rowH
                    val v = values[i].coerceIn(0f, 1f)
                    txtP.textSize = if (n >= 10) 6.3f * d else 6.9f * d
                    txtP.color = 0xFFCBD5E1.toInt()
                    canvas.drawText(labels[i], x + 3f * d, ry + rowH * 0.72f, txtP)
                    val trackL = x + lblW
                    val trackW = (bw - lblW - 4f * d).coerceAtLeast(12f)
                    val barH = max(2.8f * d, rowH * 0.56f)
                    val by = ry + (rowH - barH) * 0.5f
                    fillP.color = 0xFF152E3A.toInt()
                    canvas.drawRect(trackL, by, trackL + trackW, by + barH, fillP)
                    fillP.color = accent
                    canvas.drawRect(trackL, by, trackL + trackW * v, by + barH, fillP)
                }
            }

            private fun drawTrace(
                canvas: Canvas, hist: List<TriadStateSpaceSnapshot>,
                left: Float, top: Float, width: Float, height: Float,
                color: Int, selector: (TriadStateSpaceSnapshot) -> Float,
            ) {
                lineP.color = color
                val padY = 2.5f * d
                var px = left
                var py = top + height - padY - selector(hist[0]).coerceIn(0f, 1f) * (height - padY * 2f)
                for (i in 1 until hist.size) {
                    val nx = left + (i.toFloat() / (hist.size - 1).coerceAtLeast(1)) * width
                    val ny = top + height - padY - selector(hist[i]).coerceIn(0f, 1f) * (height - padY * 2f)
                    canvas.drawLine(px, py, nx, ny, lineP)
                    px = nx; py = ny
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (188 * d).roundToInt(),
            ).apply { bottomMargin = (8 * d).roundToInt() }
        }
        return view
    }

    fun buildLegendPanelView(context: Context): LinearLayout {
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(context)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).roundToInt()
                bottomMargin = (6 * d).roundToInt()
            }
            addView(TextView(context).apply {
                typeface = tf; textSize = 10.2f
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "🔑 VISUAL KEY & STATE-SPACE LEGEND (ENV • USER • SYS)"
                setPadding(0, 0, 0, (4 * d).roundToInt())
            })
            for (sec in LEGEND_SECTIONS) {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = SenviaUiChrome.roundedPanel(0xFF091B24.toInt(), sec.accentArgb, 9f * d, 1)
                    val p = (8 * d).roundToInt()
                    setPadding(p, p, p, p)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (5 * d).roundToInt()
                    }
                }
                card.addView(TextView(context).apply {
                    typeface = tf; textSize = 9.4f; setTextColor(sec.accentArgb)
                    text = sec.title
                    setPadding(0, 0, 0, (3 * d).roundToInt())
                })
                for (it in sec.items) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, (1.5f * d).roundToInt(), 0, (1.5f * d).roundToInt())
                    }
                    row.addView(TextView(context).apply {
                        typeface = Typeface.MONOSPACE; textSize = 9.6f
                        setTextColor(it.colorArgb)
                        text = it.symbol
                        minWidth = (28 * d).roundToInt()
                    })
                    row.addView(TextView(context).apply {
                        typeface = tf; textSize = 8.9f
                        setTextColor(0xFFE2E8F0.toInt())
                        text = "${it.title}: ${it.meaning}"
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    card.addView(row)
                }
                addView(card)
            }
        }
    }
}
