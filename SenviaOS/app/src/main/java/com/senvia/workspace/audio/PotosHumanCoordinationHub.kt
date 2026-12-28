package com.senvia.workspace.audio

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.senvia.workspace.glyphstream.GlyphstreamBus
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * 4-Spoke POTOS Human-Centered Coordination Hub:
 *   Spoke 1: Sentia Mind & Prompt Directive (validated provenance + opt-in communication style)
 *   Spoke 2: Glyphstream Ambient Sensor Bus (`explorerAmbientSensorSupplier`)
 *   Spoke 3: Adaptive Audio / TTS Cadence (opt-in BPM sync gated by SQI >= 0.65f)
 *   Spoke 4: Real Ambient Light (`Sensor.TYPE_LIGHT`) + Psychological Kelvin Illumination
 *
 * Strictly zero `org.json.*` imports so host JVM unit tests exercise every rule directly.
 */
object PotosHumanCoordinationHub {
    private const val KEY_COMM_STYLE = "potos_comm_style"
    private const val KEY_ADAPTIVE_AUDIO_SYNC = "potos_adaptive_audio_sync"
    private const val LUX_STALE_MS = 30_000L
    private const val MAX_GOV_EVENTS = 32
    private val govLock = Any()
    private val governanceDecisionRing = ArrayList<String>(MAX_GOV_EVENTS)

    /** Records non-biometric governance decisions (consent, style, zeroize) without touching sensors or disk. */
    fun emitGovernanceDecisionToGlyphstream(kind: String, detail: String) {
        val ts = System.currentTimeMillis()
        val entry = "$ts|$kind|$detail"
        synchronized(govLock) {
            if (governanceDecisionRing.size >= MAX_GOV_EVENTS) governanceDecisionRing.removeAt(0)
            governanceDecisionRing.add(entry)
        }
        runCatching {
            android.util.Log.i("SENVIA_STREAM", "{\"event\":\"potos_governance\",\"kind\":${jsonEsc(kind)},\"detail\":${jsonEsc(detail)},\"ts\":$ts}")
        }
    }

    fun recentGovernanceDecisions(): List<String> = synchronized(govLock) { governanceDecisionRing.toList() }

    enum class PotosCommunicationStyle(
        val id: String,
        val label: String,
        val ttsRateMultiplier: Float,
        val directive: String,
    ) {
        NEUTRAL_BALANCED("neutral_balanced", "Neutral & Balanced", 1.00f, "Match clarity and warmth evenly without assuming mood."),
        CONCISE_ANALYTICAL("concise_analytical", "Concise & Analytical", 1.04f, "Be crisp, structured, and technical with minimal fluff."),
        WARM_ENCOURAGING("warm_encouraging", "Warm & Encouraging", 0.96f, "Use supportive, gentle phrasing and acknowledge progress."),
        SOCRATIC_EDUCATIONAL("socratic_educational", "Socratic & Educational", 0.98f, "Guide step-by-step with clear principles and reflective prompts."),
        CALM_LOW_STIMULATION("calm_low_stimulation", "Calm / Low-Stim", 0.90f, "Keep replies short, quiet, soothing, and low cognitive load.");

        companion object {
            fun fromId(raw: String?): PotosCommunicationStyle {
                val key = raw?.trim()?.lowercase(Locale.US).orEmpty()
                return values().firstOrNull { it.id == key } ?: NEUTRAL_BALANCED
            }
        }
    }

    @Volatile var measuredAmbientLux: Float = -1f
        private set
    @Volatile var lastLuxTimestampMs: Long = 0L
        private set
    @Volatile var hasMeasuredLux: Boolean = false
        private set

    private var lightSensorManager: SensorManager? = null
    private var lightAttached = false

    private val lightListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val ev = event ?: return
            if (ev.sensor?.type == Sensor.TYPE_LIGHT && ev.values.isNotEmpty()) {
                val lux = ev.values[0]
                if (lux.isFinite() && lux >= 0f) {
                    measuredAmbientLux = lux
                    lastLuxTimestampMs = System.currentTimeMillis()
                    hasMeasuredLux = true
                }
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun injectLuxForTest(lux: Float, timestampMs: Long = System.currentTimeMillis()) {
        if (lux < 0f) {
            measuredAmbientLux = -1f
            lastLuxTimestampMs = 0L
            hasMeasuredLux = false
        } else {
            measuredAmbientLux = lux
            lastLuxTimestampMs = timestampMs
            hasMeasuredLux = true
        }
    }

    fun normalizeLuxTo01(lux: Float): Float =
        (ln(1.0 + lux.coerceAtLeast(0f).toDouble()) / ln(2001.0)).toFloat().coerceIn(0f, 1f)

    fun measuredLux01OrNull(nowMs: Long = System.currentTimeMillis()): Float? {
        if (!hasMeasuredLux || measuredAmbientLux < 0f) return null
        if (lastLuxTimestampMs <= 0L || (nowMs - lastLuxTimestampMs) > LUX_STALE_MS) return null
        return normalizeLuxTo01(measuredAmbientLux)
    }

    fun attachAmbientLightSensor(context: Context) {
        if (lightAttached) return
        runCatching {
            val sm = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            val sensor = sm.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return
            lightSensorManager = sm
            sm.registerListener(lightListener, sensor, SensorManager.SENSOR_DELAY_UI)
            lightAttached = true
        }
        wireGlyphstreamAmbientSupplier(context)
    }

    fun detachAmbientLightSensor() {
        if (!lightAttached) return
        runCatching { lightSensorManager?.unregisterListener(lightListener) }
        lightAttached = false
    }

    fun communicationStyle(context: Context): PotosCommunicationStyle {
        val raw = context.applicationContext.getSharedPreferences(PotosBiometricEngine.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_COMM_STYLE, PotosCommunicationStyle.NEUTRAL_BALANCED.id)
        return PotosCommunicationStyle.fromId(raw)
    }

    fun setCommunicationStyle(context: Context, style: PotosCommunicationStyle) {
        context.applicationContext.getSharedPreferences(PotosBiometricEngine.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_COMM_STYLE, style.id).apply()
        emitGovernanceDecisionToGlyphstream("POTOS_STYLE", "style=${style.id}")
    }

    fun adaptiveAudioSyncEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PotosBiometricEngine.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ADAPTIVE_AUDIO_SYNC, false)

    fun setAdaptiveAudioSyncEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PotosBiometricEngine.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ADAPTIVE_AUDIO_SYNC, enabled).apply()
    }

    /** Pure rule helper for host JVM unit tests. */
    fun computeTtsRateMultiplier(
        style: PotosCommunicationStyle,
        provenance: PotosDataProvenance,
        bpm: Float,
    ): Float {
        var mult = style.ttsRateMultiplier
        if (provenance == PotosDataProvenance.MEASURED_VALIDATED && bpm > 92f) {
            mult = minOf(mult, 0.94f)
        }
        return mult.coerceIn(0.90f, 1.04f)
    }

    fun effectiveTtsRateMultiplier(context: Context): Float = runCatching {
        computeTtsRateMultiplier(
            style = communicationStyle(context),
            provenance = PotosBiometricEngine.activeProvenance,
            bpm = PotosBiometricEngine.entrainer.systemBpm,
        )
    }.getOrDefault(1.00f)

    /** Spoke 1: Sentia prompt directive carrying honest provenance + opt-in style. */
    fun buildSentiaBiometricAndStyleDirective(context: Context): String {
        val style = communicationStyle(context)
        val prov = PotosBiometricEngine.activeProvenance
        val sqiPct = (PotosBiometricEngine.activeSqi01 * 100f).roundToInt()
        val heartLine = when (prov) {
            PotosDataProvenance.MEASURED_VALIDATED ->
                String.format(Locale.US, "BPM=%.0f (SQI=%d%%, MEASURED_VALIDATED)", PotosBiometricEngine.entrainer.targetUserBpm, sqiPct)
            PotosDataProvenance.USER_TACTILE_OR_DECLARED ->
                String.format(Locale.US, "BPM=%.0f (USER_TACTILE_OR_DECLARED)", PotosBiometricEngine.entrainer.targetUserBpm)
            PotosDataProvenance.MEASURED_LOW_SQI_ABSTAIN ->
                "ABSTAIN (LOW_SQI=$sqiPct% — do not infer heart rate)"
            PotosDataProvenance.SIMULATED_OR_PREDEFINED ->
                "BASELINE_ABSTAIN (no live biometric sensor reading)"
        }
        val luxNorm = measuredLux01OrNull()
        val luxLine = if (luxNorm != null) {
            String.format(Locale.US, "%.1flux (MEASURED_VALIDATED)", measuredAmbientLux)
        } else {
            "unmeasured (SIMULATED_OR_PREDEFINED)"
        }
        return "- POTOS Biometric/Style: Heart[$heartLine] | AmbientLux[$luxLine] | Style=${style.label} (${style.directive})"
    }

    /** Spoke 2: Binds Glyphstream ambient supplier strictly with honest provenance. */
    fun wireGlyphstreamAmbientSupplier(context: Context) {
        val appCtx = context.applicationContext
        GlyphstreamBus.explorerAmbientSensorSupplier = {
            val out = LinkedHashMap<String, Double>()
            val luxNorm = measuredLux01OrNull()
            if (luxNorm != null) {
                out["ambient_lux"] = measuredAmbientLux.toDouble()
                out["ambient_lux_norm"] = luxNorm.toDouble()
                out["lux_measured"] = 1.0
            } else {
                out["lux_measured"] = 0.0
            }
            val prov = PotosBiometricEngine.activeProvenance
            out["potos_sqi"] = PotosBiometricEngine.activeSqi01.toDouble()
            out["potos_coherence"] = PotosBiometricEngine.entrainer.phaseCoherence01.toDouble()
            out["potos_bpm_valid"] = if (prov == PotosDataProvenance.MEASURED_VALIDATED || prov == PotosDataProvenance.USER_TACTILE_OR_DECLARED) 1.0 else 0.0
            if (out["potos_bpm_valid"] == 1.0) {
                out["potos_bpm"] = PotosBiometricEngine.entrainer.targetUserBpm.toDouble()
            }
            out["potos_audio_sync"] = if (adaptiveAudioSyncEnabled(appCtx)) 1.0 else 0.0
            out
        }
    }

    /** Spoke 4: Ambient-lux-aware psychological Kelvin profile. */
    fun lightProfileWithMeasuredLux(context: Context): PotosBiometricEngine.PotosPsychologicalLightProfile {
        val base = PotosBiometricEngine.currentLightProfile(context)
        val luxNorm = measuredLux01OrNull()
        return if (luxNorm != null && measuredAmbientLux < 20f && !base.kelvinLabel.startsWith("2200K")) {
            base.copy(kelvinLabel = "2600K DIM-ROOM WARM", calmVsFocusTag = "REAL LUX ADAPT", washAlpha01 = 0.064f)
        } else {
            base
        }
    }

    private fun jsonEsc(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    /** Live device capability, zero-retention privacy & 4-spoke POTOS gap audit JSON. */
    fun buildLiveGapAuditJson(context: Context): String {
        val appCtx = context.applicationContext
        val sm = appCtx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val hasHr = sm?.getDefaultSensor(Sensor.TYPE_HEART_RATE) != null
        val hasLight = sm?.getDefaultSensor(Sensor.TYPE_LIGHT) != null
        val hasLinAcc = sm?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null
        val hasStep = sm?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) != null
        val hasProx = sm?.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null
        val hasPress = sm?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null
        val hasBle = appCtx.packageManager?.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) == true
        val hasCamFlash = runCatching {
            val cm = appCtx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return@runCatching false
            cm.cameraIdList.any { id ->
                val ch = cm.getCameraCharacteristics(id)
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK &&
                    ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrDefault(false)
        val priv = PotosPrivacyAndRetentionGuard.auditZeroRetentionCompliance(appCtx)
        val memJson = runCatching { SentiaUserMemoryAndCareEngine.memoryGovernanceAuditJson(appCtx) }.getOrDefault("{}")
        val permCam = appCtx.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val permMic = appCtx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val permBtConn = if (android.os.Build.VERSION.SDK_INT >= 31) {
            appCtx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
        val permBtScan = if (android.os.Build.VERSION.SDK_INT >= 31) {
            appCtx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else true
        val permLoc = appCtx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val luxNorm = measuredLux01OrNull()
        val style = communicationStyle(appCtx)
        val prov = PotosBiometricEngine.activeProvenance

        return "{" +
            "\"event\":\"potos_audit\"," +
            "\"heartDisplayMode\":${jsonEsc(PotosBiometricEngine.currentHeartDisplayMode().wire)}," +
            "\"bootPhaseArchitecture\":{\"phase1SurfaceFlingerBootAnim\":\"SYNTHETIC_72_TO_64_BPM_PRE_SENSOR_SERVICE\",\"phase2PostLaunchVisor\":\"LIVE_OPT_IN_SENSOR_OR_TACTILE_KURAMOTO\"}," +
            "\"permissions\":{\"CAMERA\":$permCam,\"RECORD_AUDIO\":$permMic,\"BLUETOOTH_CONNECT\":$permBtConn,\"BLUETOOTH_SCAN\":$permBtScan,\"ACCESS_FINE_LOCATION\":$permLoc}," +
            "\"memoryPrivacy\":$memJson," +
            "\"sensors\":{" +
            "\"TYPE_HEART_RATE\":$hasHr," +
            "\"TYPE_LIGHT\":$hasLight," +
            "\"TYPE_LINEAR_ACCELERATION\":$hasLinAcc," +
            "\"TYPE_STEP_DETECTOR\":$hasStep," +
            "\"TYPE_PROXIMITY\":$hasProx," +
            "\"TYPE_PRESSURE\":$hasPress," +
            "\"CAMERA_BACK_FLASH\":$hasCamFlash," +
            "\"BLE_CAPABLE\":$hasBle" +
            "}," +
            "\"privacyZeroRetention\":{" +
            "\"compliant\":${priv.compliant}," +
            "\"legacyKeyPresent\":${priv.legacyKeyPresent}," +
            "\"summary\":${jsonEsc(priv.summary)}" +
            "}," +
            "\"provenance\":{" +
            "\"heart\":${jsonEsc(prov.wire)}," +
            "\"sqi\":${String.format(Locale.US, "%.2f", PotosBiometricEngine.activeSqi01)}," +
            "\"lux\":${if (luxNorm != null) String.format(Locale.US, "%.1f", measuredAmbientLux) else "null"}," +
            "\"luxProvenance\":${jsonEsc(if (luxNorm != null) "MEASURED_VALIDATED" else "SIMULATED_OR_PREDEFINED")}" +
            "}," +
            "\"spokes\":{" +
            "\"sentiaStyle\":${jsonEsc(style.id)}," +
            "\"glyphstreamSupplierWired\":${GlyphstreamBus.explorerAmbientSensorSupplier != null}," +
            "\"adaptiveAudioSync\":${adaptiveAudioSyncEnabled(appCtx)}," +
            "\"ttsRateMult\":${String.format(Locale.US, "%.2f", effectiveTtsRateMultiplier(appCtx))}," +
            "\"lightSensorAttached\":$lightAttached," +
            "\"adaptiveLightEnabled\":${PotosBiometricEngine.adaptiveLightEnabled(appCtx)}" +
            "}" +
            "}"
    }
}
