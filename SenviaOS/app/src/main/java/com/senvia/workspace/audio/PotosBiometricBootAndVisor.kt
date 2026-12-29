package com.senvia.workspace.audio

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.docs.SenviaDocsAndRegistry
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * POTOS Biometric Architecture Runtime & Full-Field Invocation Visor (Oct 2025 – Mar 2026 Lineage).
 *
 * Implements the 5-layer human-responsive loop:
 *   1. Human Physiological Input (opt-in HR sensor, micro-BCG, tactile pulse tap, or honest baseline)
 *   2. Interpretation & Consent Layer (`UNKNOWN != OPEN`, Kuramoto phase entrainment)
 *   3. HUD (5-stage boot sequence, synchronized pulsing heart, 6 shimmering component glyphs)
 *   4. Light (psychological Kelvin illumination profile & ambient canopy wash)
 *   5. Sound (optional gentle harmonic systole chime, muted in quiet/focus/sleep states)
 *
 * Zero `org.json.*` imports so host JVM unit tests exercise the full math/state machine cleanly.
 */
object PotosBiometricEngine {
    const val PREFS_NAME = "senvia_potos_prefs"
    private const val KEY_CONSENT_MODE = "potos_consent_mode"
    private const val KEY_BOOT_SYNC_ENABLED = "potos_boot_sync_enabled"
    private const val KEY_ADAPTIVE_LIGHT = "potos_adaptive_light_enabled"
    private const val KEY_HARMONIC_SOUND = "potos_harmonic_sound_enabled"

    const val HONEST_BASELINE_BPM = 64.0f
    const val BOOT_INITIAL_SYSTEM_BPM = 72.0f
    const val COLD_BOOT_CEREMONY_MS = 3600L

    enum class PotosConsentMode(val wire: String, val label: String, val allowsSensors: Boolean) {
        CONSENTED_LOCAL_SENSORS("consented_local_sensors", "Local Sensors (Opt-In)", true),
        TACTILE_CADENCE_ONLY("tactile_cadence_only", "Tactile Cadence Only", false),
        ABSTAIN_BASELINE_ONLY("abstain_baseline_only", "Abstain • Baseline Only", false),
    }

    enum class PotosSignalSource(val label: String, val isLiveBiometric: Boolean) {
        HARDWARE_HEART_SENSOR("LIVE HR SENSOR", true),
        ACCEL_MICRO_BCG("MICRO-BCG EST", true),
        TACTILE_PULSE_TAP("TACTILE TAP LOCK", true),
        RESTING_COHERENCE_CADENCE("BASELINE 64 BPM (ABSTAIN)", false),
    }

    enum class HeartDisplayMode(val wire: String, val paneHeader: String) {
        SYNTHETIC_SYSTEM_HEALTH("SYNTHETIC_SYSTEM_HEALTH", "SYS•SYN"),
        TACTILE_USER_CADENCE("TACTILE_USER_CADENCE", "SYS•TAP"),
        VALIDATED_BIOMETRIC_SENSOR("VALIDATED_BIOMETRIC_SENSOR", "SYS•BIO"),
    }

    fun resolveHeartDisplayMode(provenance: PotosDataProvenance): HeartDisplayMode = when (provenance) {
        PotosDataProvenance.MEASURED_VALIDATED -> HeartDisplayMode.VALIDATED_BIOMETRIC_SENSOR
        PotosDataProvenance.USER_TACTILE_OR_DECLARED -> HeartDisplayMode.TACTILE_USER_CADENCE
        PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN,
        PotosDataProvenance.SIMULATED_OR_PREDEFINED -> HeartDisplayMode.SYNTHETIC_SYSTEM_HEALTH
    }

    fun currentHeartDisplayMode(): HeartDisplayMode = resolveHeartDisplayMode(activeProvenance)

    enum class PotosBootStage(val label: String, val minProgress: Float, val maxProgress: Float) {
        SEED_IGNITION("SEED IGNITION", 0.00f, 0.18f),
        BIOMETRIC_ACQUISITION("BIOMETRIC ACQUISITION", 0.18f, 0.42f),
        HEARTBEAT_PHASE_SYNC("HEARTBEAT PHASE SYNC", 0.42f, 0.72f),
        SHIMMERING_GLYPH_INVOCATION("SHIMMERING GLYPHS", 0.72f, 0.92f),
        VISOR_COHERENT_LOCK("VISOR COHERENT LOCK", 0.92f, 1.01f),
    }

    data class PotosPsychologicalLightProfile(
        val kelvinLabel: String,
        val calmVsFocusTag: String,
        val tintArgb: Int,
        val washAlpha01: Float,
    )

    data class ComponentGlyphSpec(
        val symbol: String,
        val name: String,
        val accentArgb: Int,
        val igniteAt: Float,
    )

    val VISOR_GLYPHS: List<ComponentGlyphSpec> = listOf(
        ComponentGlyphSpec("❖", "CORE", 0xFF63D5D8.toInt(), 0.72f),
        ComponentGlyphSpec("◈", "SENTIA", 0xFFF59E0B.toInt(), 0.75f),
        ComponentGlyphSpec("◉", "EAR", 0xFF38BDF8.toInt(), 0.78f),
        ComponentGlyphSpec("❧", "GROVE", 0xFF34D399.toInt(), 0.82f),
        ComponentGlyphSpec("⛨", "GUARD", 0xFFFB7185.toInt(), 0.85f),
        ComponentGlyphSpec("✦", "VISOR", 0xFFD9C598.toInt(), 0.88f),
    )

    /**
     * Kuramoto-coupled cardiac oscillator aligning the system boot heart phase & BPM
     * onto the user's physiological or tactile-tapped cadence.
     */
    class PotosKuramotoHeartEntrainer(
        initialSystemBpm: Float = BOOT_INITIAL_SYSTEM_BPM,
        initialTargetUserBpm: Float = HONEST_BASELINE_BPM,
        var couplingK: Float = 2.4f,
    ) {
        @Volatile var systemPhaseRad: Float = 0f
        @Volatile var userPhaseRad: Float = 1.65f
        @Volatile var systemBpm: Float = initialSystemBpm.coerceIn(38f, 165f)
        @Volatile var targetUserBpm: Float = initialTargetUserBpm.coerceIn(38f, 165f)
        @Volatile var phaseCoherence01: Float = 0.25f
        @Volatile var systolePulse01: Float = 0f
        @Volatile var userPulse01: Float = 0f
        @Volatile var lastCycleCompletedBeat: Boolean = false
        private val tapTimestampsMs = ArrayList<Long>(8)
        private val ecgHistory = FloatArray(72)
        private val userHistory = FloatArray(72)
        private var histHead = 0

        fun resetForBoot(startUserBpm: Float = targetUserBpm) {
            systemPhaseRad = 0f
            userPhaseRad = 1.65f
            systemBpm = BOOT_INITIAL_SYSTEM_BPM
            targetUserBpm = startUserBpm.coerceIn(38f, 165f)
            phaseCoherence01 = 0.22f
            systolePulse01 = 0f
            userPulse01 = 0f
            lastCycleCompletedBeat = false
        }

        fun recordTactilePulseTap(nowMs: Long): Float? {
            if (tapTimestampsMs.isNotEmpty() && (nowMs - tapTimestampsMs.last()) > 2600L) {
                tapTimestampsMs.clear()
            }
            tapTimestampsMs.add(nowMs)
            while (tapTimestampsMs.size > 6) tapTimestampsMs.removeAt(0)
            // Snap user oscillator softly toward the beat peak on each tap
            userPhaseRad = (PI.toFloat() * 0.5f)
            if (tapTimestampsMs.size < 3) return null
            var sumMs = 0f
            var count = 0
            for (i in 1 until tapTimestampsMs.size) {
                val dt = (tapTimestampsMs[i] - tapTimestampsMs[i - 1]).toFloat()
                if (dt in 360f..1600f) {
                    sumMs += dt
                    count++
                }
            }
            if (count == 0) return null
            val bpm = (60_000f / (sumMs / count)).coerceIn(38f, 165f)
            targetUserBpm = bpm
            return bpm
        }

        fun step(dtSecRaw: Float) {
            val dt = dtSecRaw.coerceIn(0.001f, 0.25f)
            val twoPi = (2.0 * PI).toFloat()
            val omegaUser = twoPi * (targetUserBpm / 60f)
            val prevSysPhase = systemPhaseRad
            val phaseErr = userPhaseRad - systemPhaseRad
            val omegaSys = twoPi * (systemBpm / 60f) + couplingK * sin(phaseErr)

            userPhaseRad = (userPhaseRad + omegaUser * dt) % twoPi
            if (userPhaseRad < 0f) userPhaseRad += twoPi
            val nextSys = systemPhaseRad + omegaSys * dt
            lastCycleCompletedBeat = nextSys >= twoPi
            systemPhaseRad = nextSys % twoPi
            if (systemPhaseRad < 0f) systemPhaseRad += twoPi
            if (prevSysPhase > PI.toFloat() && systemPhaseRad <= PI.toFloat()) {
                lastCycleCompletedBeat = true
            }

            // Smoothly slew natural system BPM onto user BPM
            val slewRate = (dt * 0.85f).coerceIn(0f, 1f)
            systemBpm = (systemBpm + (targetUserBpm - systemBpm) * slewRate).coerceIn(38f, 165f)

            val instCoherence = 0.5f * (1f + cos(userPhaseRad - systemPhaseRad))
            val cohAlpha = (dt * 2.2f).coerceIn(0f, 1f)
            phaseCoherence01 = (phaseCoherence01 * (1f - cohAlpha) + instCoherence * cohAlpha).coerceIn(0f, 1f)

            // Realistic cardiac double-beat envelope (systole + dicrotic notch)
            val s1 = max(0f, sin(systemPhaseRad)).pow(6)
            val s2 = 0.28f * max(0f, sin(systemPhaseRad - 0.85f)).pow(8)
            systolePulse01 = (s1 + s2).coerceIn(0f, 1.15f)
            userPulse01 = max(0f, sin(userPhaseRad)).pow(6).coerceIn(0f, 1f)

            ecgHistory[histHead] = systolePulse01
            userHistory[histHead] = userPulse01
            histHead = (histHead + 1) % ecgHistory.size
        }

        fun snapshotWaves(outSys: FloatArray, outUser: FloatArray) {
            val n = min(outSys.size, ecgHistory.size)
            for (i in 0 until n) {
                val idx = (histHead + i) % ecgHistory.size
                outSys[i] = ecgHistory[idx]
                if (i < outUser.size) outUser[i] = userHistory[idx]
            }
        }
    }

    val entrainer = PotosKuramotoHeartEntrainer()
    @Volatile var activeSource: PotosSignalSource = PotosSignalSource.RESTING_COHERENCE_CADENCE
        private set
    @Volatile var activeProvenance: PotosDataProvenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED
        private set
    @Volatile var activeSqi01: Float = 0f
        private set
    @Volatile var activeHrvRmssdMs: Float = 0f
        private set
    @Volatile var lastLiveHrSensorBpm: Float = 0f
        private set
    @Volatile var lastLiveHrTimestampMs: Long = 0L
        private set
    @Volatile var lastPpgBpm: Float = 0f
        private set
    @Volatile var lastPpgTimestampMs: Long = 0L
        private set
    @Volatile var lastBleBpm: Float = 0f
        private set
    @Volatile var lastBleTimestampMs: Long = 0L
        private set
    @Volatile var lastMicroBcgBpm: Float = 0f
        private set
    @Volatile private var legacyScrubbed = false
    @Volatile var coldBootCeremonyPlayedThisProcess: Boolean = false
    @Volatile var currentBootProgress01: Float = 1.0f
        private set
    @Volatile var currentBootStage: PotosBootStage = PotosBootStage.VISOR_COHERENT_LOCK
        private set

    private var sensorManager: SensorManager? = null
    private var sensorAttached = false
    private val bcgWindow = FloatArray(48)
    private var bcgIdx = 0
    private var lastBcgPeakMs = 0L
    private var lastBcgEstimate = 0f
    private var lastChimeBeatMs = 0L
    private var chimeTone: ToneGenerator? = null
    private var lastEngineTickMs = 0L

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val ev = event ?: return
            val now = System.currentTimeMillis()
            if (ev.sensor?.type == Sensor.TYPE_HEART_RATE && ev.values.isNotEmpty()) {
                val bpm = ev.values[0]
                if (bpm in 38f..185f) {
                    lastLiveHrSensorBpm = bpm
                    lastLiveHrTimestampMs = now
                    entrainer.targetUserBpm = bpm
                    activeSource = PotosSignalSource.HARDWARE_HEART_SENSOR
                }
            } else if (ev.sensor?.type == Sensor.TYPE_LINEAR_ACCELERATION && ev.values.size >= 3) {
                val mag = kotlin.math.sqrt(ev.values[0] * ev.values[0] + ev.values[1] * ev.values[1] + ev.values[2] * ev.values[2])
                bcgWindow[bcgIdx] = mag
                bcgIdx = (bcgIdx + 1) % bcgWindow.size
                // Stationary micro-vibration peak band: only accept subtle handheld motion
                if (mag in 0.015f..0.22f) {
                    var avg = 0f
                    for (v in bcgWindow) avg += v
                    avg /= bcgWindow.size.toFloat()
                    val dtPeak = now - lastBcgPeakMs
                    if (mag > avg * 1.9f && dtPeak in 460L..1350L) {
                        val candBpm = 60_000f / dtPeak.toFloat()
                        lastBcgEstimate = if (lastBcgEstimate <= 0f) candBpm else lastBcgEstimate * 0.72f + candBpm * 0.28f
                        lastMicroBcgBpm = lastBcgEstimate.coerceIn(48f, 125f)
                        lastBcgPeakMs = now
                    } else if (dtPeak > 1500L && mag > avg * 1.6f) {
                        lastBcgPeakMs = now
                    }
                }
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun stageForProgress(progress01: Float): PotosBootStage {
        val p = progress01.coerceIn(0f, 1f)
        return when {
            p < 0.18f -> PotosBootStage.SEED_IGNITION
            p < 0.42f -> PotosBootStage.BIOMETRIC_ACQUISITION
            p < 0.72f -> PotosBootStage.HEARTBEAT_PHASE_SYNC
            p < 0.92f -> PotosBootStage.SHIMMERING_GLYPH_INVOCATION
            else -> PotosBootStage.VISOR_COHERENT_LOCK
        }
    }

    fun glyphShimmer01(glyphIndex: Int, phaseRad: Float): Float =
        (0.5f + 0.5f * sin(phaseRad * 3.0f - glyphIndex * (PI.toFloat() / 3.0f))).coerceIn(0f, 1f)

    fun evaluatePsychologicalLight(
        bpm: Float,
        coherence01: Float,
        isNightHour: Boolean,
        isDeepFocus: Boolean,
        isSleeping: Boolean,
    ): PotosPsychologicalLightProfile = when {
        isSleeping || isNightHour -> PotosPsychologicalLightProfile(
            kelvinLabel = "2200K CIRCADIAN DUSK",
            calmVsFocusTag = "LOW-LUX REST",
            tintArgb = 0xFF818CF8.toInt(),
            washAlpha01 = 0.055f,
        )
        bpm > 92f -> PotosPsychologicalLightProfile(
            kelvinLabel = "2900K CALM GROUNDING",
            calmVsFocusTag = "SOOTHING WARM",
            tintArgb = 0xFFF59E0B.toInt(),
            washAlpha01 = 0.070f,
        )
        isDeepFocus -> PotosPsychologicalLightProfile(
            kelvinLabel = "5400K COGNITIVE CLARITY",
            calmVsFocusTag = "CRISP FOCUS",
            tintArgb = 0xFF38BDF8.toInt(),
            washAlpha01 = 0.048f,
        )
        coherence01 >= 0.72f -> PotosPsychologicalLightProfile(
            kelvinLabel = "4200K HARMONIC COHERENCE",
            calmVsFocusTag = "BALANCED CANOPY",
            tintArgb = 0xFF2DD4BF.toInt(),
            washAlpha01 = 0.062f,
        )
        else -> PotosPsychologicalLightProfile(
            kelvinLabel = "3600K ENTR. TRANSITION",
            calmVsFocusTag = "SYNCING",
            tintArgb = 0xFF63D5D8.toInt(),
            washAlpha01 = 0.042f,
        )
    }

    fun consentMode(context: Context): PotosConsentMode {
        val raw = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CONSENT_MODE, PotosConsentMode.TACTILE_CADENCE_ONLY.wire).orEmpty()
        return PotosConsentMode.values().firstOrNull { it.wire == raw } ?: PotosConsentMode.TACTILE_CADENCE_ONLY
    }

    fun setConsentMode(context: Context, mode: PotosConsentMode) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_CONSENT_MODE, mode.wire).apply()
        if (!mode.allowsSensors) {
            detachLocalSensors()
            if (mode == PotosConsentMode.ABSTAIN_BASELINE_ONLY) {
                activeSource = PotosSignalSource.RESTING_COHERENCE_CADENCE
                activeProvenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED
                activeSqi01 = 0f
                activeHrvRmssdMs = 0f
                entrainer.targetUserBpm = HONEST_BASELINE_BPM
            }
        }
        runCatching {
            PotosHumanCoordinationHub.emitGovernanceDecisionToGlyphstream("POTOS_CONSENT", "consent=${mode.wire}")
        }
    }

    fun bootSyncEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BOOT_SYNC_ENABLED, true)

    fun setBootSyncEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BOOT_SYNC_ENABLED, enabled).apply()
    }

    fun adaptiveLightEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ADAPTIVE_LIGHT, true)

    fun setAdaptiveLightEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ADAPTIVE_LIGHT, enabled).apply()
    }

    fun harmonicSoundEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HARMONIC_SOUND, false)

    fun setHarmonicSoundEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HARMONIC_SOUND, enabled).apply()
    }

    fun attachLocalSensorsIfConsented(context: Context) {
        if (sensorAttached) return
        val mode = consentMode(context)
        if (!mode.allowsSensors) return
        runCatching {
            val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            sensorManager = sm
            sm.getDefaultSensor(Sensor.TYPE_HEART_RATE)?.let {
                sm.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
            sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
                sm.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
            }
            sensorAttached = true
        }
    }

    fun detachLocalSensors() {
        if (!sensorAttached) return
        runCatching { sensorManager?.unregisterListener(sensorListener) }
        sensorAttached = false
    }

    fun zeroizeVolatileState() {
        lastLiveHrSensorBpm = 0f
        lastLiveHrTimestampMs = 0L
        lastPpgBpm = 0f
        lastPpgTimestampMs = 0L
        lastBleBpm = 0f
        lastBleTimestampMs = 0L
        lastMicroBcgBpm = 0f
        lastBcgEstimate = 0f
        lastBcgPeakMs = 0L
        bcgWindow.fill(0f)
        bcgIdx = 0
        activeSqi01 = 0f
        activeHrvRmssdMs = 0f
        activeSource = PotosSignalSource.RESTING_COHERENCE_CADENCE
        activeProvenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED
        entrainer.resetForBoot(HONEST_BASELINE_BPM)
    }

    fun ingestValidatedPpgEvaluation(ev: PpgEvaluation) {
        activeSqi01 = ev.sqi01
        if (ev.accepted && ev.bpm != null && ev.bpm in 38f..185f) {
            lastPpgBpm = ev.bpm
            lastPpgTimestampMs = System.currentTimeMillis()
            activeHrvRmssdMs = ev.hrvRmssdMs ?: 0f
            activeProvenance = PotosDataProvenance.MEASURED_VALIDATED
            entrainer.targetUserBpm = ev.bpm
            activeSource = PotosSignalSource.HARDWARE_HEART_SENSOR
        } else if (ev.fingerDetected) {
            activeProvenance = PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN
        }
    }

    fun ingestValidatedBleHrm(reading: BleHrmReading) {
        activeSqi01 = reading.sqi01
        if (reading.provenance == PotosDataProvenance.MEASURED_VALIDATED && reading.heartRateBpm in 30..220) {
            lastBleBpm = reading.heartRateBpm.toFloat()
            lastBleTimestampMs = System.currentTimeMillis()
            activeHrvRmssdMs = reading.hrvRmssdMs ?: 0f
            activeProvenance = PotosDataProvenance.MEASURED_VALIDATED
            entrainer.targetUserBpm = lastBleBpm
            activeSource = PotosSignalSource.HARDWARE_HEART_SENSOR
        } else {
            activeProvenance = PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN
        }
    }

    fun setSimulatedOrTappedBpm(context: Context, bpm: Float, markAsTactile: Boolean = true) {
        val clamped = bpm.coerceIn(38f, 165f)
        entrainer.targetUserBpm = clamped
        if (markAsTactile && consentMode(context) != PotosConsentMode.ABSTAIN_BASELINE_ONLY) {
            activeSource = PotosSignalSource.TACTILE_PULSE_TAP
            activeProvenance = PotosDataProvenance.USER_TACTILE_OR_DECLARED
            activeSqi01 = 0.72f
        } else {
            activeSource = PotosSignalSource.RESTING_COHERENCE_CADENCE
            activeProvenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED
            activeSqi01 = 0f
        }
    }

    fun tickRuntime(context: Context, bootProgressOverride: Float? = null) {
        if (!legacyScrubbed) {
            legacyScrubbed = true
            runCatching { PotosPrivacyAndRetentionGuard.scrubLegacyBiometricPrefs(context) }
        }
        val now = SystemClock.uptimeMillis()
        val dt = if (lastEngineTickMs == 0L) 0.05f else ((now - lastEngineTickMs).coerceIn(10L, 250L)) / 1000f
        lastEngineTickMs = now

        val mode = consentMode(context)
        val wallNow = System.currentTimeMillis()
        activeSource = when {
            mode == PotosConsentMode.ABSTAIN_BASELINE_ONLY -> {
                entrainer.targetUserBpm = HONEST_BASELINE_BPM
                activeProvenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED
                activeSqi01 = 0f
                activeHrvRmssdMs = 0f
                PotosSignalSource.RESTING_COHERENCE_CADENCE
            }
            mode.allowsSensors && lastBleBpm in 30f..220f && (wallNow - lastBleTimestampMs) < 15_000L -> {
                entrainer.targetUserBpm = lastBleBpm
                activeProvenance = PotosDataProvenance.MEASURED_VALIDATED
                PotosSignalSource.HARDWARE_HEART_SENSOR
            }
            mode.allowsSensors && lastPpgBpm in 38f..185f && (wallNow - lastPpgTimestampMs) < 15_000L -> {
                entrainer.targetUserBpm = lastPpgBpm
                activeProvenance = PotosDataProvenance.MEASURED_VALIDATED
                PotosSignalSource.HARDWARE_HEART_SENSOR
            }
            mode.allowsSensors && lastLiveHrSensorBpm in 38f..185f && (wallNow - lastLiveHrTimestampMs) < 15_000L -> {
                entrainer.targetUserBpm = lastLiveHrSensorBpm
                activeProvenance = PotosDataProvenance.MEASURED_VALIDATED
                activeSqi01 = 0.88f
                PotosSignalSource.HARDWARE_HEART_SENSOR
            }
            mode.allowsSensors && PotosPpgSignalValidator.sessionActive -> {
                activeProvenance = PotosPpgSignalValidator.lastEvaluation.provenance
                activeSqi01 = PotosPpgSignalValidator.lastEvaluation.sqi01
                PotosSignalSource.RESTING_COHERENCE_CADENCE
            }
            mode.allowsSensors && lastMicroBcgBpm in 48f..125f -> {
                entrainer.targetUserBpm = lastMicroBcgBpm
                activeProvenance = PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN
                activeSqi01 = 0.42f
                PotosSignalSource.ACCEL_MICRO_BCG
            }
            activeSource == PotosSignalSource.TACTILE_PULSE_TAP -> {
                activeProvenance = PotosDataProvenance.USER_TACTILE_OR_DECLARED
                PotosSignalSource.TACTILE_PULSE_TAP
            }
            else -> {
                entrainer.targetUserBpm = HONEST_BASELINE_BPM
                activeProvenance = PotosDataProvenance.SIMULATED_OR_PREDEFINED
                activeSqi01 = 0f
                PotosSignalSource.RESTING_COHERENCE_CADENCE
            }
        }

        entrainer.step(dt)
        if (bootProgressOverride != null) {
            currentBootProgress01 = bootProgressOverride.coerceIn(0f, 1f)
            currentBootStage = stageForProgress(currentBootProgress01)
        }
        if (entrainer.lastCycleCompletedBeat && harmonicSoundEnabled(context) &&
            !SentiaMindSharedBus.userState.shouldMuteAudibleChimes() &&
            (now - lastChimeBeatMs) > 420L
        ) {
            lastChimeBeatMs = now
            runCatching {
                val tg = chimeTone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 18).also { chimeTone = it }
                tg.startTone(ToneGenerator.TONE_SUP_PIP, 24)
            }
        }
    }

    fun currentLightProfile(context: Context): PotosPsychologicalLightProfile {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val occ = SentiaMindSharedBus.userState.occupation
        return evaluatePsychologicalLight(
            bpm = entrainer.systemBpm,
            coherence01 = entrainer.phaseCoherence01,
            isNightHour = hour >= 22 || hour <= 5,
            isDeepFocus = occ == SentiaUserStateModel.OccupationState.DEEP_FOCUS,
            isSleeping = occ == SentiaUserStateModel.OccupationState.SLEEPING,
        )
    }

    fun currentAmbientWashArgb(context: Context): Int {
        if (!adaptiveLightEnabled(context)) return 0
        val prof = currentLightProfile(context)
        val a = (prof.washAlpha01 * 255f).roundToInt().coerceIn(0, 32)
        return (a shl 24) or (prof.tintArgb and 0x00FFFFFF)
    }

    /** Returns `(phaseRad, bpm, pulse01, coherence01)` for Home System Heart coupling. */
    fun effectiveHeartState(context: Context): FloatArray {
        tickRuntime(context)
        return floatArrayOf(entrainer.systemPhaseRad, entrainer.systemBpm, entrainer.systolePulse01, entrainer.phaseCoherence01)
    }

    fun statusJsonString(context: Context): String {
        tickRuntime(context)
        val prof = currentLightProfile(context)
        val mode = consentMode(context)
        val src = activeSource
        return "{" +
            "\"event\":\"potos_status\"," +
            "\"stage\":\"${currentBootStage.name}\"," +
            "\"progress\":${String.format(Locale.US, "%.2f", currentBootProgress01)}," +
            "\"consent\":\"${mode.wire}\"," +
            "\"source\":\"${src.name}\"," +
            "\"provenance\":\"${activeProvenance.wire}\"," +
            "\"heartDisplayMode\":\"${currentHeartDisplayMode().wire}\"," +
            "\"sqi\":${String.format(Locale.US, "%.2f", activeSqi01)}," +
            "\"hrvRmssdMs\":${String.format(Locale.US, "%.1f", activeHrvRmssdMs)}," +
            "\"ppgActive\":${PotosPpgSignalValidator.sessionActive}," +
            "\"isLiveBiometric\":${src.isLiveBiometric}," +
            "\"systemBpm\":${String.format(Locale.US, "%.1f", entrainer.systemBpm)}," +
            "\"targetBpm\":${String.format(Locale.US, "%.1f", entrainer.targetUserBpm)}," +
            "\"coherence\":${String.format(Locale.US, "%.3f", entrainer.phaseCoherence01)}," +
            "\"lightKelvin\":\"${prof.kelvinLabel}\"," +
            "\"adaptiveLight\":${adaptiveLightEnabled(context)}," +
            "\"harmonicSound\":${harmonicSoundEnabled(context)}," +
            "\"bootSyncEnabled\":${bootSyncEnabled(context)}" +
            "}"
    }
}

/**
 * Full-Field Invocation Visor & Heartbeat-Synchronized Boot Ceremony Overlay.
 */
object PotosBiometricVisorOverlay {
    private const val OVERLAY_TAG = "SENVIA_POTOS_VISOR_OVERLAY"
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isOpen(activity: Activity): Boolean {
        val root = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content) ?: return false
        return root.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    fun closeIfOpen(activity: Activity): Boolean {
        val root = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = root.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        PotosPpgSignalValidator.stopFingerPpgSession()
        PotosBiometricEngine.detachLocalSensors()
        root.removeView(existing)
        return true
    }

    fun maybeRunColdBootCeremony(activity: Activity) {
        if (PotosBiometricEngine.coldBootCeremonyPlayedThisProcess) return
        if (!PotosBiometricEngine.bootSyncEnabled(activity)) return
        PotosBiometricEngine.coldBootCeremonyPlayedThisProcess = true
        openOverlay(activity, isColdBootAutoClose = true)
    }

    fun openInteractiveVisor(activity: Activity) {
        openOverlay(activity, isColdBootAutoClose = false)
    }

    fun replayBootCeremony(activity: Activity) {
        openOverlay(activity, isColdBootAutoClose = true)
    }

    private fun openOverlay(activity: Activity, isColdBootAutoClose: Boolean) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)

        PotosBiometricEngine.entrainer.resetForBoot()
        PotosBiometricEngine.attachLocalSensorsIfConsented(activity)
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val startUptime = SystemClock.uptimeMillis()

        val root = FrameLayout(activity).apply {
            tag = OVERLAY_TAG
            setBackgroundColor(0xF5030B0E.toInt())
            isClickable = true
            isFocusable = true
        }

        val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarPx = if (resId > 0) activity.resources.getDimensionPixelSize(resId) else (32f * d).roundToInt()
        val topPadPx = maxOf((46f * d).roundToInt(), statusBarPx + (10f * d).roundToInt())
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14f * d).roundToInt(), topPadPx, (14f * d).roundToInt(), (24f * d).roundToInt())
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val hdrRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(activity).apply {
            text = if (isColdBootAutoClose) "POTOS // HEARTBEAT BOOT SYNC" else "POTOS // INVOCATION VISOR"
            typeface = tf; textSize = 12.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = Button(activity).apply {
            text = if (isColdBootAutoClose) "Skip ▸" else "Close ✕"
            typeface = tf; textSize = 10.2f; isAllCaps = false
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f * d, 1)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt(), (6f * d).roundToInt())
            setOnClickListener { closeIfOpen(activity) }
        }
        hdrRow.addView(titleTv)
        hdrRow.addView(closeBtn)
        col.addView(hdrRow)

        val statusTv = TextView(activity).apply {
            typeface = tf; textSize = 9.5f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (4f * d).roundToInt(), 0, (6f * d).roundToInt())
        }
        col.addView(statusTv)

        val sysWave = FloatArray(72)
        val userWave = FloatArray(72)
        var bootProgress = 0.02f

        val visorCanvas = object : View(activity) {
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
            private val rectTmp = RectF()
            private val pathTmp = Path()

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat(); val h = height.toFloat()
                if (w < 60f || h < 80f) return
                val ent = PotosBiometricEngine.entrainer
                val stage = PotosBiometricEngine.stageForProgress(bootProgress)
                val light = PotosBiometricEngine.currentLightProfile(context)
                val src = PotosBiometricEngine.activeSource

                // Psychological adaptive light wash
                fillP.shader = RadialGradient(
                    w * 0.5f, h * 0.36f, min(w, h) * 0.62f,
                    intArrayOf((light.tintArgb and 0x00FFFFFF) or 0x38000000, 0x00000000),
                    floatArrayOf(0f, 1f), Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, w, h, fillP)
                fillP.shader = null

                // Outer visor hexagonal reticle
                val cx = w * 0.5f
                val cy = h * 0.35f
                val maxR = min(w * 0.40f, h * 0.28f)
                pathTmp.reset()
                for (i in 0 until 6) {
                    val a = Math.toRadians(60.0 * i - 90.0)
                    val px = cx + (cos(a) * maxR * 1.10f).toFloat()
                    val py = cy + (sin(a) * maxR * 1.10f).toFloat()
                    if (i == 0) pathTmp.moveTo(px, py) else pathTmp.lineTo(px, py)
                }
                pathTmp.close()
                strokeP.color = 0x55225C66; strokeP.strokeWidth = 1.6f * d
                canvas.drawPath(pathTmp, strokeP)

                // Dual Kuramoto phase rings (User cadence outer, System heart inner)
                val userRingR = maxR * (0.86f + 0.08f * ent.userPulse01)
                strokeP.color = if (src.isLiveBiometric) 0xFF34D399.toInt() else 0xFF38BDF8.toInt()
                strokeP.strokeWidth = 2.0f * d
                canvas.drawCircle(cx, cy, userRingR, strokeP)
                // User phase dot
                val ux = cx + cos(ent.userPhaseRad - PI.toFloat() * 0.5f) * userRingR
                val uy = cy + sin(ent.userPhaseRad - PI.toFloat() * 0.5f) * userRingR
                fillP.color = strokeP.color
                canvas.drawCircle(ux, uy, 4.5f * d, fillP)

                val sysRingR = maxR * (0.72f + 0.11f * ent.systolePulse01)
                strokeP.color = Color.argb((140 + (ent.phaseCoherence01 * 115f).roundToInt()).coerceIn(100, 255), 255, 110, 145)
                strokeP.strokeWidth = 2.4f * d
                canvas.drawCircle(cx, cy, sysRingR, strokeP)
                val sx = cx + cos(ent.systemPhaseRad - PI.toFloat() * 0.5f) * sysRingR
                val sy = cy + sin(ent.systemPhaseRad - PI.toFloat() * 0.5f) * sysRingR
                fillP.color = 0xFFFF6B8A.toInt()
                canvas.drawCircle(sx, sy, 4.5f * d, fillP)

                // Synchronized pulsing algebraic Heart (Unicode Braille high-density heart!)
                val heartScale = (0.85f + 0.18f * ent.systolePulse01) * (0.45f + 0.55f * min(1f, bootProgress * 2.5f))
                val heartLines = SentiaPanoramicSystemHeart.renderHeartBrailleLines(18, 8, heartScale, outline = false)
                val hBoxH = maxR * 1.15f
                val rowH = hBoxH / heartLines.size.toFloat()
                txtP.textAlign = Paint.Align.CENTER
                txtP.textSize = (rowH * 1.16f).coerceIn(10f * d, 24f * d)
                fillP.color = Color.argb((42 + (ent.systolePulse01 * 90f).roundToInt()).coerceIn(24, 150), 255, 77, 109)
                canvas.drawCircle(cx, cy, maxR * (0.48f + 0.10f * ent.systolePulse01), fillP)
                txtP.color = if (ent.phaseCoherence01 > 0.78f) 0xFFFFB3C1.toInt() else 0xFFFF4D6D.toInt()
                for (ri in heartLines.indices) {
                    canvas.drawText(heartLines[ri], cx, (cy - hBoxH * 0.44f) + (ri + 0.85f) * rowH, txtP)
                }

                // BPM & coherence readout right under the heart
                txtP.textSize = 13.5f * d; txtP.color = SenviaUiChrome.TEXT_ICE
                canvas.drawText(
                    String.format(Locale.US, "SYS %.0f BPM  ⇄  USER %.0f BPM  •  SYNC %d%%", ent.systemBpm, ent.targetUserBpm, (ent.phaseCoherence01 * 100f).roundToInt()),
                    cx, cy + maxR + 22f * d, txtP,
                )
                txtP.textSize = 10.5f * d; txtP.color = light.tintArgb
                canvas.drawText("STAGE: ${stage.label}  •  ${src.label}", cx, cy + maxR + 38f * d, txtP)
                txtP.textSize = 9.0f * d; txtP.color = if (PotosBiometricEngine.activeProvenance == PotosDataProvenance.MEASURED_VALIDATED) 0xFF34D399.toInt() else 0xFF94A3B8.toInt()
                val hrvTxt = if (PotosBiometricEngine.activeHrvRmssdMs > 0f) String.format(Locale.US, "  •  HRV %.0fms", PotosBiometricEngine.activeHrvRmssdMs) else ""
                canvas.drawText(
                    String.format(Locale.US, "PROV: %s  •  SQI %d%%%s", PotosBiometricEngine.activeProvenance.label, (PotosBiometricEngine.activeSqi01 * 100f).roundToInt(), hrvTxt),
                    cx, cy + maxR + 51f * d, txtP,
                )
                val cpuDetail = runCatching {
                    com.senvia.workspace.core.SenviaWorkspaceRoot.get(context).telemetry.formatCpuFreqDetailedLine()
                }.getOrDefault("CPU clock awaiting sample")
                txtP.textSize = 8.9f * d; txtP.color = 0xFF7DD3FC.toInt()
                canvas.drawText("⚡ $cpuDetail", cx, cy + maxR + 64f * d, txtP)

                // Shimmering 6-component glyph arc below the heart
                val glyphRowY = cy + maxR + 98f * d
                val gxPad = 14f * d
                val gw = ((w - gxPad * 2f) / PotosBiometricEngine.VISOR_GLYPHS.size).coerceAtLeast(38f * d)
                for ((idx, g) in PotosBiometricEngine.VISOR_GLYPHS.withIndex()) {
                    val lit = bootProgress >= g.igniteAt || !isColdBootAutoClose
                    val shim = PotosBiometricEngine.glyphShimmer01(idx, ent.systemPhaseRad)
                    val gCx = gxPad + gw * (idx + 0.5f)
                    val boxHalfW = gw * 0.44f
                    rectTmp.set(gCx - boxHalfW, glyphRowY - 22f * d, gCx + boxHalfW, glyphRowY + 22f * d)
                    val bgA = if (lit) (28 + (shim * 72f).roundToInt()) else 14
                    fillP.color = (g.accentArgb and 0x00FFFFFF) or (bgA shl 24)
                    canvas.drawRoundRect(rectTmp, 8f * d, 8f * d, fillP)
                    val strA = if (lit) (125 + (shim * 130f).roundToInt()).coerceIn(90, 255) else 75
                    strokeP.color = (g.accentArgb and 0x00FFFFFF) or (strA shl 24)
                    strokeP.strokeWidth = (if (lit) 1.5f + shim * 1.2f else 0.9f) * d
                    canvas.drawRoundRect(rectTmp, 8f * d, 8f * d, strokeP)
                    txtP.textSize = (15.5f + if (lit) shim * 2.5f else 0f) * d
                    txtP.color = strokeP.color
                    canvas.drawText(g.symbol, gCx, glyphRowY - 2f * d, txtP)
                    txtP.textSize = 8.4f * d
                    txtP.color = if (lit) SenviaUiChrome.TEXT_ICE else SenviaUiChrome.MUTED_SLATE
                    canvas.drawText(g.name, gCx, glyphRowY + 14f * d, txtP)
                }

                // Dual ECG / User Entrainment Trace
                val traceTop = glyphRowY + 38f * d
                val traceH = (h * 0.19f).coerceIn(58f * d, 118f * d)
                val traceBot = traceTop + traceH
                rectTmp.set(12f * d, traceTop, w - 12f * d, traceBot)
                fillP.color = 0xAA06151C.toInt()
                canvas.drawRoundRect(rectTmp, 8f * d, 8f * d, fillP)
                strokeP.color = 0x66225C66; strokeP.strokeWidth = 1.0f * d
                canvas.drawRoundRect(rectTmp, 8f * d, 8f * d, strokeP)

                ent.snapshotWaves(sysWave, userWave)
                val innerL = 18f * d; val innerW = (w - 36f * d).coerceAtLeast(24f)
                val baseLine = traceBot - 16f * d
                val amp = (traceH - 32f * d).coerceAtLeast(18f)
                strokeP.strokeWidth = 1.6f * d; strokeP.color = 0xBB34D399.toInt()
                for (i in 1 until userWave.size) {
                    val x0 = innerL + (i - 1) * innerW / (userWave.size - 1)
                    val x1 = innerL + i * innerW / (userWave.size - 1)
                    canvas.drawLine(x0, baseLine - userWave[i - 1] * amp * 0.85f, x1, baseLine - userWave[i] * amp * 0.85f, strokeP)
                }
                strokeP.strokeWidth = 2.0f * d; strokeP.color = 0xFFFF6B8A.toInt()
                for (i in 1 until sysWave.size) {
                    val x0 = innerL + (i - 1) * innerW / (sysWave.size - 1)
                    val x1 = innerL + i * innerW / (sysWave.size - 1)
                    canvas.drawLine(x0, baseLine - sysWave[i - 1] * amp, x1, baseLine - sysWave[i] * amp, strokeP)
                }
                txtP.textAlign = Paint.Align.LEFT; txtP.textSize = 8.4f * d; txtP.color = 0xFF99F6E4.toInt()
                canvas.drawText("GREEN: Target Cadence/Sensor   PINK: Entrained System Heart (Kuramoto K=2.4)", innerL, traceTop + 12f * d, txtP)

                // HUD | LIGHT | SOUND Output Triad strip
                val triadY = traceBot + 14f * d
                val cardW = ((w - 36f * d) / 3f).coerceAtLeast(48f)
                val hudShort = when (stage) {
                    PotosBiometricEngine.PotosBootStage.SEED_IGNITION -> "SEED"
                    PotosBiometricEngine.PotosBootStage.BIOMETRIC_ACQUISITION -> "PROBE"
                    PotosBiometricEngine.PotosBootStage.HEARTBEAT_PHASE_SYNC -> "SYNC"
                    PotosBiometricEngine.PotosBootStage.SHIMMERING_GLYPH_INVOCATION -> "GLYPHS"
                    PotosBiometricEngine.PotosBootStage.VISOR_COHERENT_LOCK -> "LOCKED"
                }
                val triadItems = listOf(
                    Triple("HUD", "$hudShort ${(bootProgress * 100f).roundToInt()}%", SenviaUiChrome.PRIMARY_CYAN),
                    Triple("LIGHT", light.kelvinLabel.substringBefore(" "), light.tintArgb),
                    Triple("SOUND", if (PotosBiometricEngine.harmonicSoundEnabled(context)) "CHIME ON" else "QUIET", SenviaUiChrome.ACCENT_GOLD),
                )
                for ((ti, item) in triadItems.withIndex()) {
                    val x0 = 12f * d + ti * (cardW + 6f * d)
                    rectTmp.set(x0, triadY, x0 + cardW, triadY + 38f * d)
                    fillP.color = 0xCC0A1D24.toInt(); canvas.drawRoundRect(rectTmp, 7f * d, 7f * d, fillP)
                    strokeP.color = item.third; strokeP.strokeWidth = 1.1f * d; canvas.drawRoundRect(rectTmp, 7f * d, 7f * d, strokeP)
                    txtP.textAlign = Paint.Align.CENTER; txtP.textSize = 8.6f * d; txtP.color = item.third
                    canvas.drawText(item.first, x0 + cardW * 0.5f, triadY + 14f * d, txtP)
                    txtP.textSize = 7.9f * d; txtP.color = SenviaUiChrome.TEXT_ICE
                    canvas.drawText(item.second, x0 + cardW * 0.5f, triadY + 29f * d, txtP)
                }
                txtP.textAlign = Paint.Align.LEFT
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN && !isColdBootAutoClose) {
                    val bpm = PotosBiometricEngine.entrainer.recordTactilePulseTap(SystemClock.uptimeMillis())
                    if (bpm != null) {
                        PotosBiometricEngine.setSimulatedOrTappedBpm(activity, bpm, markAsTactile = true)
                    }
                }
                true
            }
        }
        col.addView(visorCanvas)

        if (!isColdBootAutoClose) {
            fun makeBtn(lbl: String, strokeCol: Int, onClick: () -> Unit): Button = Button(activity).apply {
                text = lbl; typeface = tf; textSize = 9.2f; isAllCaps = false; maxLines = 1
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), strokeCol, 9f * d, 1)
                setPadding((8f * d).roundToInt(), (7f * d).roundToInt(), (8f * d).roundToInt(), (7f * d).roundToInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins((2f * d).roundToInt(), 0, (2f * d).roundToInt(), 0)
                }
                setOnClickListener { onClick() }
            }
            val r1 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (6f * d).roundToInt(), 0, 0)
            }
            r1.addView(makeBtn("♥ Tap Your Pulse", 0xFFFF4D6D.toInt()) {
                val bpm = PotosBiometricEngine.entrainer.recordTactilePulseTap(SystemClock.uptimeMillis())
                if (bpm != null) {
                    PotosBiometricEngine.setSimulatedOrTappedBpm(activity, bpm, markAsTactile = true)
                    Toast.makeText(activity, "Tactile pulse locked: ${bpm.roundToInt()} BPM", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "Keep tapping at your pulse rhythm (3+ taps)", Toast.LENGTH_SHORT).show()
                }
            })
            r1.addView(makeBtn("↻ Replay Boot Sync", SenviaUiChrome.PRIMARY_CYAN) {
                replayBootCeremony(activity)
            })
            r1.addView(makeBtn("📖 POTOS Spec", SenviaUiChrome.ACCENT_GOLD) {
                closeIfOpen(activity)
                SenviaDocsAndRegistry.openDocsOverlay(activity, "docs/man/potos_biometrics.7.txt")
            })
            col.addView(r1)

            val r2 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (5f * d).roundToInt(), 0, 0)
            }
            val consentBtn = makeBtn("", 0xFF34D399.toInt()) {}
            val lightBtn = makeBtn("", 0xFF2DD4BF.toInt()) {}
            val soundBtn = makeBtn("", SenviaUiChrome.ACCENT_GOLD) {}
            fun syncToggleLabels() {
                consentBtn.text = "Consent: ${PotosBiometricEngine.consentMode(activity).label.substringBefore(' ')}"
                lightBtn.text = if (PotosBiometricEngine.adaptiveLightEnabled(activity)) "Light: ON" else "Light: OFF"
                soundBtn.text = if (PotosBiometricEngine.harmonicSoundEnabled(activity)) "Chime: ON" else "Chime: OFF"
            }
            consentBtn.setOnClickListener {
                val vals = PotosBiometricEngine.PotosConsentMode.values()
                val cur = PotosBiometricEngine.consentMode(activity)
                val next = vals[(vals.indexOf(cur) + 1) % vals.size]
                PotosBiometricEngine.setConsentMode(activity, next)
                if (next.allowsSensors) PotosBiometricEngine.attachLocalSensorsIfConsented(activity)
                syncToggleLabels()
            }
            lightBtn.setOnClickListener {
                PotosBiometricEngine.setAdaptiveLightEnabled(activity, !PotosBiometricEngine.adaptiveLightEnabled(activity))
                syncToggleLabels()
            }
            soundBtn.setOnClickListener {
                PotosBiometricEngine.setHarmonicSoundEnabled(activity, !PotosBiometricEngine.harmonicSoundEnabled(activity))
                syncToggleLabels()
            }
            syncToggleLabels()
            r2.addView(consentBtn); r2.addView(lightBtn); r2.addView(soundBtn)
            col.addView(r2)

            val r3 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (5f * d).roundToInt(), 0, 0)
            }
            val ppgBtn = makeBtn("", 0xFF38BDF8.toInt()) {}
            val zeroizeBtn = makeBtn("🧹 Zeroize", 0xFFFB7185.toInt()) {
                PotosPrivacyAndRetentionGuard.zeroizeAllBiometricState(activity)
                syncToggleLabels()
                ppgBtn.text = "📷 Finger PPG"
                Toast.makeText(activity, "All RAM biometric buffers zeroized & consent set to Abstain.", Toast.LENGTH_SHORT).show()
            }
            fun syncPpgLabel() {
                ppgBtn.text = if (PotosPpgSignalValidator.sessionActive) "■ Stop PPG" else "📷 Finger PPG"
            }
            ppgBtn.setOnClickListener {
                if (PotosPpgSignalValidator.sessionActive) {
                    PotosPpgSignalValidator.stopFingerPpgSession()
                    Toast.makeText(activity, "Finger PPG stopped (RAM cleared).", Toast.LENGTH_SHORT).show()
                } else {
                    if (!PotosBiometricEngine.consentMode(activity).allowsSensors) {
                        PotosBiometricEngine.setConsentMode(activity, PotosBiometricEngine.PotosConsentMode.CONSENTED_LOCAL_SENSORS)
                        syncToggleLabels()
                    }
                    PotosPpgSignalValidator.startOptInFingerPpgSession(activity, useTorch = true) { msg ->
                        mainHandler.post {
                            syncPpgLabel()
                            Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                syncPpgLabel()
            }
            syncPpgLabel()
            r3.addView(ppgBtn); r3.addView(zeroizeBtn)
            col.addView(r3)
        }

        root.addView(col)
        content.addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val tick = object : Runnable {
            override fun run() {
                if (!root.isAttachedToWindow || !SenviaSafeUi.isActivityAlive(activity)) return
                val elapsed = SystemClock.uptimeMillis() - startUptime
                bootProgress = if (isColdBootAutoClose) {
                    (elapsed.toFloat() / PotosBiometricEngine.COLD_BOOT_CEREMONY_MS.toFloat()).coerceIn(0f, 1f)
                } else {
                    (0.55f + 0.45f * min(1f, elapsed / 1800f)).coerceIn(0f, 1f)
                }
                PotosBiometricEngine.tickRuntime(activity, bootProgressOverride = bootProgress)
                val mode = PotosBiometricEngine.consentMode(activity)
                val src = PotosBiometricEngine.activeSource
                val prov = PotosBiometricEngine.activeProvenance
                val sqiPct = (PotosBiometricEngine.activeSqi01 * 100f).roundToInt()
                statusTv.text = "Consent: ${mode.label} • ${prov.wire} (SQI $sqiPct%) • Sync ${(PotosBiometricEngine.entrainer.phaseCoherence01 * 100f).roundToInt()}%"
                visorCanvas.contentDescription = String.format(
                    Locale.US,
                    "POTOS Invocation Visor. System heart %.0f BPM, target %.0f BPM, provenance %s, signal quality %d percent, coherence %d percent.",
                    PotosBiometricEngine.entrainer.systemBpm,
                    PotosBiometricEngine.entrainer.targetUserBpm,
                    prov.label,
                    sqiPct,
                    (PotosBiometricEngine.entrainer.phaseCoherence01 * 100f).roundToInt(),
                )
                visorCanvas.invalidate()
                if (isColdBootAutoClose && elapsed >= PotosBiometricEngine.COLD_BOOT_CEREMONY_MS) {
                    closeIfOpen(activity)
                    return
                }
                mainHandler.postDelayed(this, 42L)
            }
        }
        root.post(tick)
    }
}
