package com.senvia.workspace.sims

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

interface SimConfigListener {
    fun onSimConfigChanged()
}

/**
 * User-configurable Target Frames Per Second (FPS) across all SenviaOS 3D Simulators
 * (Flight Simulator, Track Car Simulator, and Sanctuary World Simulator).
 */
enum class SimTargetFpsPreset(
    val key: String,
    val shortLabel: String,
    val detailLabel: String,
    val nominalFps: Int,
) {
    FPS_24("FPS_24", "24 FPS", "24 FPS (Cinema / Battery)", 24),
    FPS_30("FPS_30", "30 FPS", "30 FPS (Balanced)", 30),
    FPS_45("FPS_45", "45 FPS", "45 FPS (Smooth)", 45),
    FPS_60("FPS_60", "60 FPS", "60 FPS (Standard)", 60),
    FPS_90("FPS_90", "90 FPS", "90 FPS (High Refresh)", 90),
    FPS_120("FPS_120", "120 FPS", "120 FPS (Ultra Display)", 120),
    FPS_ADAPTIVE("FPS_ADAPTIVE", "Auto FPS", "Auto FPS (Thermal/Frame-Time Guard)", 60);

    fun nextPreset(): SimTargetFpsPreset {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromKey(k: String): SimTargetFpsPreset =
            values().firstOrNull { it.key == k } ?: FPS_60
    }
}

/**
 * User-configurable Level of Detail (LOD) governing terrain tessellation grid rings,
 * 3D volumetric cloud cluster & lobe counts, celestial starfield catalog depth, and tree/scenery density.
 */
enum class SimLodPreset(
    val key: String,
    val shortLabel: String,
    val terrainGridRadius: Int,
    val cloudClusterCount: Int,
    val lobesPerCloud: Int,
    val starCatalogCount: Int,
    val sceneryDensityScale: Float,
) {
    LOD_LOW("LOD_LOW", "LOD: Low", 6, 26, 2, 80, 0.50f),
    LOD_MEDIUM("LOD_MEDIUM", "LOD: Med", 9, 46, 3, 160, 0.75f),
    LOD_HIGH("LOD_HIGH", "LOD: High", 12, 72, 4, 260, 1.00f),
    LOD_ULTRA("LOD_ULTRA", "LOD: Ultra", 15, 104, 5, 360, 1.25f),
    LOD_AUTO("LOD_AUTO", "LOD: Auto", 11, 64, 4, 240, 1.00f);

    fun nextPreset(): SimLodPreset {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromKey(k: String): SimLodPreset =
            values().firstOrNull { it.key == k } ?: LOD_HIGH
    }
}

/**
 * Tolerance policy governing how aggressively `PredictiveCalculationScheduler` spaces out
 * physics, cloud/field, and celestial/atmosphere calculations between rendered frames.
 */
/**
 * Dynamic Render Resolution Scaling preset for Sanctuary Grove & heavy 3D world passes.
 */
enum class SanctuaryRenderScalePreset(
    val key: String,
    val shortLabel: String,
    val fixedScale: Float,
) {
    SCALE_AUTO("AUTO", "Scale: Auto", 0.0f),
    SCALE_65("SCALE_65", "Scale: 0.65x", 0.65f),
    SCALE_80("SCALE_80", "Scale: 0.80x", 0.80f),
    SCALE_90("SCALE_90", "Scale: 0.90x", 0.90f),
    SCALE_100("SCALE_100", "Scale: 1.0x", 1.00f);

    fun nextPreset(): SanctuaryRenderScalePreset {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromKey(k: String): SanctuaryRenderScalePreset =
            values().firstOrNull { it.key == k } ?: SCALE_AUTO
    }
}

enum class SimPredictorMode(
    val key: String,
    val shortLabel: String,
    val lteTolerance: Float,
    val cflNumber: Float,
) {
    STRICT_PRECISION("STRICT", "Calc: Strict", 0.0012f, 0.22f),
    BALANCED_ADAPTIVE("BALANCED", "Calc: Predictive", 0.0038f, 0.38f),
    ECO_BATTERY_SAVER("ECO", "Calc: Eco Save", 0.0095f, 0.60f),
    LOCKED_EVERY_FRAME("LOCKED_1_1", "Calc: 1:1 Frame", 0.0f, 0.0f);

    fun nextMode(): SimPredictorMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromKey(k: String): SimPredictorMode =
            values().firstOrNull { it.key == k } ?: BALANCED_ADAPTIVE
    }
}

/**
 * Universal 3D Rendering Backend across all SenviaOS Simulators & 3D Workspaces:
 *   - `OPENGL_ES2_HARDWARE`: Hardware GPU OpenGL ES 2.0 (`GLSurfaceView` + custom GLSL ES 2.0 shaders + `GL_DEPTH_TEST`)
 *   - `ENHANCED_SOFTWARE_3D`: 4,096-triangle Z-sorted, backface-culled, Blinn-Phong Gouraud CPU `Canvas.VertexMode.TRIANGLES`
 *   - `AUTO_HYBRID`: Hardware OpenGL ES 2.0 by default with automatic Software 3D+ fallback on headless/constrained surfaces
 */
enum class Sim3dRenderBackend(
    val key: String,
    val shortLabel: String,
    val badge: String,
) {
    OPENGL_ES2_HARDWARE("opengl_es2", "🎮 OpenGL ES 3D", "GL-ES2"),
    ENHANCED_SOFTWARE_3D("software_3d_plus", "🖥 Software 3D+", "SW-3D+"),
    AUTO_HYBRID("auto_hybrid", "⚡ Auto GL/SW", "AUTO-3D");

    fun nextBackend(): Sim3dRenderBackend {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromKey(k: String): Sim3dRenderBackend =
            values().firstOrNull { it.key == k } ?: ENHANCED_SOFTWARE_3D
    }
}

enum class SimAntiAliasingMode(
    val key: String,
    val shortLabel: String,
    val msaaSamples: Int,
) {
    MSAA_4X("MSAA_4X", "AA: 4x MSAA", 4),
    MSAA_2X("MSAA_2X", "AA: 2x MSAA", 2),
    OFF("OFF", "AA: Off", 0);

    fun nextMode(): SimAntiAliasingMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromKey(k: String): SimAntiAliasingMode =
            values().firstOrNull { it.key == k } ?: MSAA_4X
    }
}

/**
 * Global zero-allocation configuration store for SenviaOS 3D Simulators (`senvia_sims_config`).
 */
object SenviaSimulatorConfig {
    private const val PREFS_SIMS = "senvia_sims_config"
    private const val KEY_TARGET_FPS = "sim_target_fps_preset"
    private const val KEY_LOD_PRESET = "sim_lod_preset"
    private const val KEY_PREDICTOR_MODE = "sim_predictor_mode"
    private const val KEY_INVERT_FLIGHT_PITCH = "sim_flight_invert_pitch"
    private const val KEY_CAR_WHEEL_ON_LEFT = "sim_car_wheel_on_left"
    private const val KEY_CAR_ROLL_INTO_TURN = "sim_car_roll_into_turn"
    private const val KEY_FLIGHT_STREAMLINES = "sim_flight_streamlines_on"
    private const val KEY_SANCTUARY_RENDER_SCALE = "sim_sanctuary_render_scale"
    private const val KEY_CUSTOM_TRACK_NODES = "sim_custom_track_nodes_csv"
    private const val KEY_RENDER_BACKEND = "sim_3d_render_backend_v124"
    private const val KEY_MSAA_MODE = "sim_msaa_mode"

    private val listeners = CopyOnWriteArrayList<SimConfigListener>()

    @Volatile var targetFpsCached: SimTargetFpsPreset = SimTargetFpsPreset.FPS_60
        private set
    @Volatile var lodPresetCached: SimLodPreset = SimLodPreset.LOD_HIGH
        private set
    @Volatile var predictorModeCached: SimPredictorMode = SimPredictorMode.BALANCED_ADAPTIVE
        private set
    @Volatile var invertFlightPitchCached: Boolean = false
        private set
    @Volatile var carWheelOnLeftCached: Boolean = false
        private set
    @Volatile var carRollIntoTurnCached: Boolean = true
        private set
    @Volatile var flightStreamlinesCached: Boolean = true
        private set
    @Volatile var sanctuaryRenderScaleCached: SanctuaryRenderScalePreset = SanctuaryRenderScalePreset.SCALE_AUTO
        private set
    @Volatile var renderBackendCached: Sim3dRenderBackend = Sim3dRenderBackend.ENHANCED_SOFTWARE_3D
        private set
    @Volatile var antiAliasingModeCached: SimAntiAliasingMode = SimAntiAliasingMode.MSAA_4X
        private set

    fun sync(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
        targetFpsCached = SimTargetFpsPreset.fromKey(sp.getString(KEY_TARGET_FPS, SimTargetFpsPreset.FPS_60.key).orEmpty())
        lodPresetCached = SimLodPreset.fromKey(sp.getString(KEY_LOD_PRESET, SimLodPreset.LOD_HIGH.key).orEmpty())
        predictorModeCached = SimPredictorMode.fromKey(sp.getString(KEY_PREDICTOR_MODE, SimPredictorMode.BALANCED_ADAPTIVE.key).orEmpty())
        invertFlightPitchCached = sp.getBoolean(KEY_INVERT_FLIGHT_PITCH, false)
        carWheelOnLeftCached = sp.getBoolean(KEY_CAR_WHEEL_ON_LEFT, false)
        carRollIntoTurnCached = sp.getBoolean(KEY_CAR_ROLL_INTO_TURN, true)
        flightStreamlinesCached = sp.getBoolean(KEY_FLIGHT_STREAMLINES, true)
        sanctuaryRenderScaleCached = SanctuaryRenderScalePreset.fromKey(
            sp.getString(KEY_SANCTUARY_RENDER_SCALE, SanctuaryRenderScalePreset.SCALE_AUTO.key).orEmpty()
        )
        renderBackendCached = Sim3dRenderBackend.fromKey(
            sp.getString(KEY_RENDER_BACKEND, Sim3dRenderBackend.ENHANCED_SOFTWARE_3D.key).orEmpty()
        )
        antiAliasingModeCached = SimAntiAliasingMode.fromKey(
            sp.getString(KEY_MSAA_MODE, SimAntiAliasingMode.MSAA_4X.key).orEmpty()
        )
        com.senvia.workspace.config.SenviaHardwareProfileManager.preferredMsaaSamples = antiAliasingModeCached.msaaSamples
    }

    fun setAntiAliasingMode(context: Context, mode: SimAntiAliasingMode) {
        antiAliasingModeCached = mode
        com.senvia.workspace.config.SenviaHardwareProfileManager.preferredMsaaSamples = mode.msaaSamples
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MSAA_MODE, mode.key).apply()
        notifyChanged()
    }

    fun cycleAntiAliasingMode(context: Context): SimAntiAliasingMode {
        sync(context)
        val nxt = antiAliasingModeCached.nextMode()
        setAntiAliasingMode(context, nxt)
        return nxt
    }

    private val softwareCanvasAaFilter = android.graphics.PaintFlagsDrawFilter(
        0,
        android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.DITHER_FLAG,
    )

    /**
     * Stage 132: Applies hardware-accelerated Canvas anti-aliasing, bilinear bitmap texture
     * filtering & smooth color dithering across all Software 3D+ simulator viewports.
     */
    fun applySoftwareCanvasAa(canvas: android.graphics.Canvas) {
        canvas.drawFilter = if (antiAliasingModeCached != SimAntiAliasingMode.OFF) softwareCanvasAaFilter else null
    }

    fun setRenderBackend(context: Context, backend: Sim3dRenderBackend) {
        renderBackendCached = backend
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putString(KEY_RENDER_BACKEND, backend.key).apply()
        notifyChanged()
    }

    fun cycleRenderBackend(context: Context): Sim3dRenderBackend {
        sync(context)
        val nxt = renderBackendCached.nextBackend()
        setRenderBackend(context, nxt)
        return nxt
    }

    fun shouldUseOpenGlHardware(emaFrameCpuMs: Float = 8.0f): Boolean = when (renderBackendCached) {
        Sim3dRenderBackend.OPENGL_ES2_HARDWARE -> true
        Sim3dRenderBackend.ENHANCED_SOFTWARE_3D -> false
        // Auto-Hybrid prefers full-detail Software 3D+ art & models unless OpenGL ES 2.0 is explicitly selected
        Sim3dRenderBackend.AUTO_HYBRID -> emaFrameCpuMs > 999.0f
    }

    fun setFlightStreamlines(context: Context, enabled: Boolean) {
        flightStreamlinesCached = enabled
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FLIGHT_STREAMLINES, enabled).apply()
        notifyChanged()
    }

    fun addListener(l: SimConfigListener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: SimConfigListener) {
        listeners.remove(l)
    }

    private fun notifyChanged() {
        for (l in listeners) l.onSimConfigChanged()
    }

    fun setTargetFpsPreset(context: Context, preset: SimTargetFpsPreset) {
        targetFpsCached = preset
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TARGET_FPS, preset.key).apply()
        notifyChanged()
    }

    fun cycleTargetFpsPreset(context: Context): SimTargetFpsPreset {
        sync(context)
        val nxt = targetFpsCached.nextPreset()
        setTargetFpsPreset(context, nxt)
        return nxt
    }

    fun setLodPreset(context: Context, preset: SimLodPreset) {
        lodPresetCached = preset
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LOD_PRESET, preset.key).apply()
        notifyChanged()
    }

    fun cycleLodPreset(context: Context): SimLodPreset {
        sync(context)
        val nxt = lodPresetCached.nextPreset()
        setLodPreset(context, nxt)
        return nxt
    }

    fun setPredictorMode(context: Context, mode: SimPredictorMode) {
        predictorModeCached = mode
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PREDICTOR_MODE, mode.key).apply()
        notifyChanged()
    }

    fun cyclePredictorMode(context: Context): SimPredictorMode {
        sync(context)
        val nxt = predictorModeCached.nextMode()
        setPredictorMode(context, nxt)
        return nxt
    }

    fun setInvertFlightPitch(context: Context, invert: Boolean) {
        invertFlightPitchCached = invert
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_INVERT_FLIGHT_PITCH, invert).apply()
        notifyChanged()
    }

    fun setCarWheelOnLeft(context: Context, wheelOnLeft: Boolean) {
        carWheelOnLeftCached = wheelOnLeft
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CAR_WHEEL_ON_LEFT, wheelOnLeft).apply()
        notifyChanged()
    }

    fun toggleCarWheelSide(context: Context): Boolean {
        sync(context)
        val next = !carWheelOnLeftCached
        setCarWheelOnLeft(context, next)
        return next
    }

    fun setCarRollIntoTurn(context: Context, rollIntoTurn: Boolean) {
        carRollIntoTurnCached = rollIntoTurn
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CAR_ROLL_INTO_TURN, rollIntoTurn).apply()
        notifyChanged()
    }

    fun setSanctuaryRenderScale(context: Context, preset: SanctuaryRenderScalePreset) {
        sanctuaryRenderScaleCached = preset
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SANCTUARY_RENDER_SCALE, preset.key).apply()
        notifyChanged()
    }

    fun cycleSanctuaryRenderScale(context: Context): SanctuaryRenderScalePreset {
        sync(context)
        val nxt = sanctuaryRenderScaleCached.nextPreset()
        setSanctuaryRenderScale(context, nxt)
        return nxt
    }

    /**
     * Resolves stepped offscreen render scale (`0.65`, `0.80`, `0.90`, `1.00`) for Sanctuary Grove
     * with hysteresis thresholds so offscreen bitmaps never thrash between frames.
     */
    fun resolveEffectiveSanctuaryScale(emaFrameCpuMs: Float, currentScale: Float): Float {
        val p = sanctuaryRenderScaleCached
        if (p != SanctuaryRenderScalePreset.SCALE_AUTO) return p.fixedScale
        return when {
            emaFrameCpuMs > 22.0f -> 0.65f
            emaFrameCpuMs > 14.2f -> if (currentScale <= 0.66f && emaFrameCpuMs > 18.0f) 0.65f else 0.80f
            emaFrameCpuMs < 9.2f -> 1.00f
            else -> if (currentScale >= 0.98f && emaFrameCpuMs < 11.8f) 1.00f else 0.80f
        }
    }

    fun saveCustomTrackNodesCsv(context: Context, csv: String) {
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .edit().putString(KEY_CUSTOM_TRACK_NODES, csv).apply()
    }

    fun loadCustomTrackNodesCsv(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_SIMS, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_TRACK_NODES, "").orEmpty()

    /**
     * Computes target frame interval in milliseconds (`8..44 ms`), adapting dynamically when `FPS_ADAPTIVE`
     * is selected so frame CPU render time stays under 72% of frame budget.
     */
    fun computeEffectiveFrameDelayMs(emaFrameCpuMs: Float): Long {
        val preset = targetFpsCached
        val effFps = if (preset == SimTargetFpsPreset.FPS_ADAPTIVE) {
            when {
                emaFrameCpuMs <= 5.2f -> 90
                emaFrameCpuMs <= 9.5f -> 60
                emaFrameCpuMs <= 14.5f -> 45
                emaFrameCpuMs <= 21.0f -> 30
                else -> 24
            }
        } else {
            preset.nominalFps
        }
        return (1000.0f / effFps.toFloat()).roundToInt().coerceIn(8, 44).toLong()
    }

    /**
     * Resolves concrete LOD parameters for the current frame, automatically scaling between
     * `LOD_LOW..LOD_ULTRA` when `LOD_AUTO` is active based on frame budget utilization.
     */
    fun resolveActiveLodTier(emaFrameCpuMs: Float): SimLodPreset {
        val chosen = lodPresetCached
        if (chosen != SimLodPreset.LOD_AUTO) return chosen
        val frameBudgetMs = computeEffectiveFrameDelayMs(emaFrameCpuMs).toFloat().coerceAtLeast(8.3f)
        val util = emaFrameCpuMs / frameBudgetMs
        return when {
            util < 0.36f -> SimLodPreset.LOD_ULTRA
            util < 0.58f -> SimLodPreset.LOD_HIGH
            util < 0.82f -> SimLodPreset.LOD_MEDIUM
            else -> SimLodPreset.LOD_LOW
        }
    }
    /** Global 0-Hz simulation pause flag & listener registry (Inner Peace discipline). */
    @Volatile var simulationsPaused: Boolean = false
        private set
    private val simPauseListeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun registerSimPauseListener(listener: (Boolean) -> Unit) {
        simPauseListeners.addIfAbsent(listener)
    }

    fun unregisterSimPauseListener(listener: (Boolean) -> Unit) {
        simPauseListeners.remove(listener)
    }

    fun setSimulationsPaused(paused: Boolean) {
        if (simulationsPaused == paused) return
        simulationsPaused = paused
        if (paused) {
            runCatching { com.senvia.workspace.grove.GroveSoundSynthesizer.onSanctuaryPanelVisibilityChanged(false) }
        }
        for (l in simPauseListeners) runCatching { l(paused) }
        notifyChanged()
    }

    fun toggleSimulationsPaused(): Boolean {
        val next = !simulationsPaused
        setSimulationsPaused(next)
        return next
    }
}

/**
 * Richardson-Taylor 2nd-Derivative Local Truncation Error + CFL Velocity Predictive Calculation Scheduler.
 *
 * Predicts how often each calculation stratum needs to run (`dt_k*`, `f_k* = 1 / dt_k*`):
 *   - Stratum 0 (`FAST_DYNAMICS`): 6-DOF Flight Aerodynamics / Vehicle Tire-Slip / Neuromechanics (`15..180 Hz`)
 *   - Stratum 1 (`MEDIUM_FIELD`): 3D Cloud Advection, In-Cloud Turbulence, Collisions & Waves (`5..45 Hz`)
 *   - Stratum 2 (`SLOW_CELESTIAL`): Solar/Lunar/Star Precession, Rayleigh/Mie Atmosphere & Fog (`1..15 Hz`)
 *
 * Mathematical Predictor for Stratum `k`:
 *   Given 3 consecutive normalized state observables `y_{n-2}, y_{n-1}, y_n` separated by `h`:
 *     1) Normalized velocity activity (CFL / Nyquist rate): `v_k = |y_n - y_{n-1}| / h`
 *     2) Normalized curvature / acceleration (Taylor remainder): `a_k = |y_n - 2 y_{n-1} + y_{n-2}| / h^2`
 *     3) Predicted step interval bounding local truncation error `0.5 * a_k * dt^2 <= tau_tol` AND CFL `v_k * dt <= c_CFL`:
 *          `dt_k* = clamp(min(sqrt(2 * tau_tol / max(1e-5, a_k)), c_CFL / max(1e-4, v_k)), dt_min[k], dt_max[k])`
 *
 * During steady trimmed flight or calm world states (`a_k -> 0`), `dt_k*` lengthens automatically and frames
 * interpolate smoothly via `interpolationAlpha(k) in [0..1]`; during steep high-G maneuvers, cloud entry, or rapid
 * input jerk (`a_k` spikes), `dt_k*` immediately contracts (sub-stepping up to 3x per frame when needed!).
 */
class PredictiveCalculationScheduler {

    companion object {
        const val STRATUM_FAST_DYNAMICS: Int = 0
        const val STRATUM_MEDIUM_FIELD: Int = 1
        const val STRATUM_SLOW_CELESTIAL: Int = 2
        private const val NUM_STRATA: Int = 3
    }

    private val dtMinSec = floatArrayOf(1.0f / 180.0f, 1.0f / 45.0f, 1.0f / 15.0f)
    private val dtMaxSec = floatArrayOf(1.0f / 18.0f, 1.0f / 6.0f, 1.0f / 1.2f)

    val predictedIntervalSec = floatArrayOf(1.0f / 60.0f, 1.0f / 20.0f, 1.0f / 4.0f)
    val predictedRateHz = floatArrayOf(60.0f, 20.0f, 4.0f)
    private val accumElapsedSec = FloatArray(NUM_STRATA)

    // 3-point finite-difference state history per stratum (4-channel normalized state vector norm)
    private val histPrev2 = Array(NUM_STRATA) { FloatArray(4) }
    private val histPrev1 = Array(NUM_STRATA) { FloatArray(4) }
    private val histCurr = Array(NUM_STRATA) { FloatArray(4) }
    private val sampleCount = IntArray(NUM_STRATA)
    private val lastStepDt = floatArrayOf(0.016f, 0.050f, 0.250f)

    val estVelocityNorm = FloatArray(NUM_STRATA)
    val estCurvatureNorm = FloatArray(NUM_STRATA)

    var emaFrameCpuMs: Float = 3.2f
        private set
    var measuredFps: Float = 60.0f
        private set
    private var lastFrameWallMs: Long = 0L

    var executedCalcsTotal: Long = 0L
        private set
    var skippedCalcsTotal: Long = 0L
        private set

    fun reset() {
        for (k in 0 until NUM_STRATA) {
            accumElapsedSec[k] = dtMaxSec[k] // Force immediate initial evaluation on frame 0
            sampleCount[k] = 0
            estVelocityNorm[k] = 0f
            estCurvatureNorm[k] = 0f
        }
        predictedIntervalSec[0] = 1.0f / 60.0f; predictedRateHz[0] = 60.0f
        predictedIntervalSec[1] = 1.0f / 20.0f; predictedRateHz[1] = 20.0f
        predictedIntervalSec[2] = 1.0f / 4.0f; predictedRateHz[2] = 4.0f
        executedCalcsTotal = 0L
        skippedCalcsTotal = 0L
        lastFrameWallMs = 0L
    }

    fun beginRenderedFrame(): Float {
        val nowMs = SystemClock.uptimeMillis()
        val rawDtSec = if (lastFrameWallMs > 0L) {
            ((nowMs - lastFrameWallMs).coerceIn(4L, 100L)) / 1000.0f
        } else {
            1.0f / 60.0f
        }
        if (lastFrameWallMs > 0L) {
            val instFps = (1000.0f / (nowMs - lastFrameWallMs).coerceAtLeast(1L).toFloat()).coerceIn(5f, 240f)
            measuredFps = measuredFps * 0.88f + instFps * 0.12f
        }
        lastFrameWallMs = nowMs
        for (k in 0 until NUM_STRATA) {
            accumElapsedSec[k] += rawDtSec
        }
        return rawDtSec
    }

    fun endRenderedFrame(frameStartNano: Long) {
        val elapsedMs = ((System.nanoTime() - frameStartNano).coerceAtLeast(10_000L)) / 1_000_000.0f
        emaFrameCpuMs = (emaFrameCpuMs * 0.86f + elapsedMs * 0.14f).coerceIn(0.2f, 80.0f)
    }

    /**
     * Boosts predicted calculation rate immediately when user control input changes sharply (feed-forward jerk trigger).
     */
    fun notifyControlInputDelta(controlDeltaNorm: Float) {
        if (controlDeltaNorm > 0.04f) {
            val contract = (1.0f - min(0.65f, controlDeltaNorm * 1.4f))
            predictedIntervalSec[STRATUM_FAST_DYNAMICS] =
                (predictedIntervalSec[STRATUM_FAST_DYNAMICS] * contract).coerceAtLeast(dtMinSec[STRATUM_FAST_DYNAMICS])
            predictedRateHz[STRATUM_FAST_DYNAMICS] = 1.0f / predictedIntervalSec[STRATUM_FAST_DYNAMICS]
        }
    }

    /**
     * Returns how many calculation substeps (`0..3`) stratum `k` should execute on this rendered frame,
     * along with the exact `dtSubstepSec` to pass to the solver.
     */
    fun pollDueSubsteps(stratum: Int, mode: SimPredictorMode, outStepDtSec: FloatArray): Int {
        val k = stratum.coerceIn(0, NUM_STRATA - 1)
        if (mode == SimPredictorMode.LOCKED_EVERY_FRAME) {
            val dtNow = accumElapsedSec[k].coerceIn(0.004f, 0.060f)
            accumElapsedSec[k] = 0f
            lastStepDt[k] = dtNow
            outStepDtSec[0] = dtNow
            executedCalcsTotal += 1L
            predictedIntervalSec[k] = dtNow
            predictedRateHz[k] = 1.0f / dtNow
            return 1
        }

        val targetDt = predictedIntervalSec[k].coerceIn(dtMinSec[k], dtMaxSec[k])
        if (accumElapsedSec[k] < targetDt) {
            skippedCalcsTotal += 1L
            outStepDtSec[0] = 0f
            return 0
        }

        val maxSubsteps = if (k == STRATUM_FAST_DYNAMICS) 3 else 1
        var steps = (accumElapsedSec[k] / targetDt).toInt().coerceIn(1, maxSubsteps)
        val stepDt = if (steps > 1) {
            targetDt
        } else {
            accumElapsedSec[k].coerceAtMost(dtMaxSec[k] * 1.25f)
        }
        if (steps == maxSubsteps && accumElapsedSec[k] > targetDt * maxSubsteps) {
            accumElapsedSec[k] = 0f
        } else {
            accumElapsedSec[k] = (accumElapsedSec[k] - stepDt * steps).coerceAtLeast(0f)
        }
        if (steps > 1) {
            // Substepped fast dynamics when predicted rate exceeds display FPS!
            outStepDtSec[0] = stepDt
        } else {
            steps = 1
            outStepDtSec[0] = stepDt
        }
        lastStepDt[k] = stepDt
        executedCalcsTotal += steps.toLong()
        return steps
    }

    /**
     * Feeds the updated normalized 4-observable state vector `(s0, s1, s2, s3)` after running stratum `k`
     * so the Richardson-Taylor curvature + CFL velocity estimator predicts the next optimal `dt_k*`!
     */
    fun commitStateAndPredictNextInterval(
        stratum: Int,
        mode: SimPredictorMode,
        s0: Float,
        s1: Float,
        s2: Float,
        s3: Float,
    ) {
        val k = stratum.coerceIn(0, NUM_STRATA - 1)
        for (i in 0..3) {
            histPrev2[k][i] = histPrev1[k][i]
            histPrev1[k][i] = histCurr[k][i]
        }
        histCurr[k][0] = s0
        histCurr[k][1] = s1
        histCurr[k][2] = s2
        histCurr[k][3] = s3
        sampleCount[k] = (sampleCount[k] + 1).coerceAtMost(1000)

        if (mode == SimPredictorMode.LOCKED_EVERY_FRAME || sampleCount[k] < 3) return

        val h = lastStepDt[k].coerceAtLeast(1.0e-3f)
        var d1Sq = 0f
        var d2Sq = 0f
        for (i in 0..3) {
            val diff1 = histCurr[k][i] - histPrev1[k][i]
            val diff2 = histCurr[k][i] - 2.0f * histPrev1[k][i] + histPrev2[k][i]
            d1Sq += diff1 * diff1
            d2Sq += diff2 * diff2
        }
        val velNorm = sqrt(d1Sq) / h
        val curvNorm = sqrt(d2Sq) / (h * h)

        estVelocityNorm[k] = estVelocityNorm[k] * 0.72f + velNorm * 0.28f
        estCurvatureNorm[k] = estCurvatureNorm[k] * 0.72f + curvNorm * 0.28f

        // Stratum-scaled tolerance (medium & slow strata tolerate coarser LTE than fast rigid-body dynamics)
        val stratumTolScale = when (k) {
            STRATUM_FAST_DYNAMICS -> 1.0f
            STRATUM_MEDIUM_FIELD -> 4.2f
            else -> 18.0f
        }
        val tau = mode.lteTolerance * stratumTolScale
        val cfl = mode.cflNumber * (if (k == STRATUM_FAST_DYNAMICS) 1.0f else if (k == STRATUM_MEDIUM_FIELD) 1.8f else 3.2f)

        val dtRichardson = sqrt((2.0f * tau) / max(1.0e-4f, estCurvatureNorm[k]))
        val dtCfl = cfl / max(1.0e-3f, estVelocityNorm[k])
        val rawOptDt = min(dtRichardson, dtCfl).coerceIn(dtMinSec[k], dtMaxSec[k])

        // Asymmetric smoothing: contract fast (0.55) when error/curvature rises, relax gently (0.14) when calm!
        val curDt = predictedIntervalSec[k]
        val blend = if (rawOptDt < curDt) 0.55f else 0.14f
        val nextDt = (curDt + (rawOptDt - curDt) * blend).coerceIn(dtMinSec[k], dtMaxSec[k])
        predictedIntervalSec[k] = nextDt
        predictedRateHz[k] = (1.0f / nextDt).coerceIn(0.5f, 240.0f)
    }

    /**
     * Fractional phase `[0..1]` between last and next scheduled calculation of stratum `k` for smooth rendering.
     */
    fun interpolationAlpha(stratum: Int): Float {
        val k = stratum.coerceIn(0, NUM_STRATA - 1)
        val denom = predictedIntervalSec[k].coerceAtLeast(1.0e-3f)
        return (accumElapsedSec[k] / denom).coerceIn(0.0f, 1.0f)
    }

    fun savedCalculationsPercent(): Int {
        val totalOpportunities = executedCalcsTotal + skippedCalcsTotal
        if (totalOpportunities <= 0L) return 0
        return ((skippedCalcsTotal * 100L) / totalOpportunities).toInt().coerceIn(0, 95)
    }

    fun formatCompactBadge(): String = String.format(
        Locale.US,
        "%.0f FPS (%.1fms) • Calc %.0f/%.0f/%.1f Hz (-%d%% CPU)",
        measuredFps,
        emaFrameCpuMs,
        predictedRateHz[0],
        predictedRateHz[1],
        predictedRateHz[2],
        savedCalculationsPercent(),
    )

    fun formatDetailedReport(activeLod: SimLodPreset, fpsPreset: SimTargetFpsPreset, mode: SimPredictorMode): String =
        String.format(
            Locale.US,
            "Target: %s (Live %.1f FPS • %.2f ms/frame) • Active %s (%d clouds, %d stars, %dx%d grid)\n" +
                "Predictor [%s]: Fast Aero/Dyn = %.1f Hz (dt=%.1fms, |a|=%.2f) • Med Clouds/Field = %.1f Hz (dt=%.0fms) • Slow Sky/Stars = %.1f Hz\n" +
                "Efficiency: %d executed vs %d skipped (%d%% solver work saved via Richardson-CFL cadence prediction)",
            fpsPreset.shortLabel,
            measuredFps,
            emaFrameCpuMs,
            activeLod.shortLabel,
            activeLod.cloudClusterCount,
            activeLod.starCatalogCount,
            activeLod.terrainGridRadius * 2,
            activeLod.terrainGridRadius * 2,
            mode.shortLabel,
            predictedRateHz[0],
            predictedIntervalSec[0] * 1000f,
            estCurvatureNorm[0],
            predictedRateHz[1],
            predictedIntervalSec[1] * 1000f,
            predictedRateHz[2],
            executedCalcsTotal,
            skippedCalcsTotal,
            savedCalculationsPercent(),
        )
}

// =================================================================================================
// LAN & INTERNET MULTIPLAYER NETWORK ENGINE (MECHWARRIOR, FLIGHT SIM & CAR TRACK SIM)
//   - Defaults strictly to SINGLE_PLAYER on startup
//   - Supports Co-Op and Competitive modes over LAN Wi-Fi or Direct Internet IPv4 TCP/UDP sockets
// =================================================================================================

