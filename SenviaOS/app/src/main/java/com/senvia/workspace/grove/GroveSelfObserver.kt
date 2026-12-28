package com.senvia.workspace.grove

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Debug
import android.os.Environment
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.glyphstream.CalibrationCheckState
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GroveCalibrationVerdict
import com.senvia.workspace.glyphstream.IntegrityToleranceObservation
import com.senvia.workspace.glyphstream.ScalarObservation
import com.senvia.workspace.glyphstream.SenviaObservation
import com.senvia.workspace.glyphstream.SimulatorCalibrationTruth
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class SoundscapeChannel(val tag: String) {
    ECOLOGY("ECOLOGY"),
    WEATHER("WEATHER"),
    FAUNA("FAUNA"),
    SANCTUARY("SANCTUARY"),
    AMBIENCE("AMBIENCE"),
}

data class GroveIntegrityLatticeSample(
    val timestampUtcIso: String,
    val timestampEpochMs: Long,
    val stepCount: Long,
    val wallElapsedSec: Double,
    val visualTimeSec: Double,
    val pdeSimTimeSec: Double,
    val ecoP2TimeSec: Double,
    val expectedVisToPdeRatio: Double,
    val actualVisToPdeRatio: Double,
    val instantClockSkewRatio: Double,
    val ewmaClockSkewRatio: Double,
    val cflDtSec: Double,
    val totalStepUs: Long,
    val p0StepUs: Long,
    val p1StepUs: Long,
    val pdeStepUs: Long,
    val p2StepUs: Long,
    val energyErrorJ: Double,
    val relativeEnergyDrift: Double,
    val energySlopeWatts: Double,
    val maxAbsEnergyErrorJ: Double,
    val energyWithinTolerance: Boolean,
    val rmsDivergence: Double,
    val minTempC: Double,
    val maxTempC: Double,
    val minRhPct: Double,
    val maxRhPct: Double,
    val audioRequestedTotal: Long,
    val audioPlayedTotal: Long,
    val audioSuppressedTotal: Long,
    val windowSuppressionRatio: Double,
    val ewmaSuppressionRatio: Double,
    val totalSynthesizedSamples: Long,
    val totalClippedTailSamples: Long,
    val windowTailClipRatio: Double,
    val ewmaTailClipRatio: Double,
    val suppressedEcology: Long,
    val suppressedWeather: Long,
    val suppressedFauna: Long,
    val suppressedSanctuary: Long,
    val suppressedAmbience: Long,
    val animalInvariantFailures: Int,
    val anacondaPosResidualM: Double,
    val anacondaVelResidualMps: Double,
    val activeTreeSegments: Int,
    val theoreticalTreeSegments: Int,
    val crownShynessSc: Double,
    val avgSoilMoisture01: Double,
    val rhpScheduledCost: Double,
    val rhpDegradationStage: Int,
    val usedHeapMib: Double,
    val heapSlopeMibPerMin: Double,
    val artGcCountTotal: Long,
    val artGcTimeMsTotal: Long,
    val calibEvaluatedFrames: Long,
    val calibKinematicPasses: Long,
    val calibEnergyPasses: Long,
    val calibClockPasses: Long,
    val calibAudioPasses: Long,
    val calibCrossModalPasses: Long,
) {
    fun toJsonLine(): String {
        val obj = JSONObject()
        obj.put("schema", "senvia.grove_soak_telemetry.v1")
        obj.put("appVersion", GroveSelfObserverBridge.cachedAppVersion)
        obj.put("tsUtc", timestampUtcIso)
        obj.put("tsMs", timestampEpochMs)
        obj.put("step", stepCount)

        val clk = JSONObject()
        clk.put("wallSec", round4(wallElapsedSec))
        clk.put("visualSec", round4(visualTimeSec))
        clk.put("pdeSimSec", round4(pdeSimTimeSec))
        clk.put("ecoP2Sec", round4(ecoP2TimeSec))
        clk.put("expectedVisToPde", round4(expectedVisToPdeRatio))
        clk.put("actualVisToPde", round4(actualVisToPdeRatio))
        clk.put("instantSkewRatio", round4(instantClockSkewRatio))
        clk.put("ewmaSkewRatio", round4(ewmaClockSkewRatio))
        clk.put("cflDtSec", round5(cflDtSec))
        clk.put("stepUsTotal", totalStepUs)
        clk.put("stepUsP0", p0StepUs)
        clk.put("stepUsP1", p1StepUs)
        clk.put("stepUsPde", pdeStepUs)
        clk.put("stepUsP2", p2StepUs)
        obj.put("clock", clk)

        val th = JSONObject()
        th.put("energyErrorJ", round4(energyErrorJ))
        th.put("relativeDrift", round5(relativeEnergyDrift))
        th.put("driftSlopeW", round4(energySlopeWatts))
        th.put("maxAbsErrorJ", round4(maxAbsEnergyErrorJ))
        th.put("withinTolerance", energyWithinTolerance)
        th.put("rmsDivergence", round5(rmsDivergence))
        th.put("minTempC", round2(minTempC))
        th.put("maxTempC", round2(maxTempC))
        th.put("minRhPct", round2(minRhPct))
        th.put("maxRhPct", round2(maxRhPct))
        obj.put("thermo", th)

        val aud = JSONObject()
        aud.put("requested", audioRequestedTotal)
        aud.put("played", audioPlayedTotal)
        aud.put("suppressed", audioSuppressedTotal)
        aud.put("windowSuppressionRatio", round4(windowSuppressionRatio))
        aud.put("ewmaSuppressionRatio", round4(ewmaSuppressionRatio))
        aud.put("synthesizedSamples", totalSynthesizedSamples)
        aud.put("clippedTailSamples", totalClippedTailSamples)
        aud.put("windowTailClipRatio", round4(windowTailClipRatio))
        aud.put("ewmaTailClipRatio", round4(ewmaTailClipRatio))
        val byCh = JSONObject()
        byCh.put("ECOLOGY", suppressedEcology)
        byCh.put("WEATHER", suppressedWeather)
        byCh.put("FAUNA", suppressedFauna)
        byCh.put("SANCTUARY", suppressedSanctuary)
        byCh.put("AMBIENCE", suppressedAmbience)
        aud.put("suppressedByChannel", byCh)
        obj.put("audio", aud)

        val ent = JSONObject()
        ent.put("animalInvariantFailures", animalInvariantFailures)
        ent.put("anacondaPosResidualM", round4(anacondaPosResidualM))
        ent.put("anacondaVelResidualMps", round4(anacondaVelResidualMps))
        obj.put("entities", ent)

        val eco = JSONObject()
        eco.put("activeSegments", activeTreeSegments)
        eco.put("theoreticalSegments", theoreticalTreeSegments)
        eco.put("crownShynessSc", round4(crownShynessSc))
        eco.put("avgSoilMoisture01", round4(avgSoilMoisture01))
        eco.put("rhpCost", round2(rhpScheduledCost))
        eco.put("rhpDegradationStage", rhpDegradationStage)
        obj.put("ecology", eco)

        val rt = JSONObject()
        rt.put("usedHeapMib", round2(usedHeapMib))
        rt.put("heapSlopeMibPerMin", round4(heapSlopeMibPerMin))
        rt.put("artGcCount", artGcCountTotal)
        rt.put("artGcTimeMs", artGcTimeMsTotal)
        rt.put("calibFrames", calibEvaluatedFrames)
        rt.put("calibKinematicPass", calibKinematicPasses)
        rt.put("calibEnergyPass", calibEnergyPasses)
        rt.put("calibClockPass", calibClockPasses)
        rt.put("calibAudioPass", calibAudioPasses)
        rt.put("calibCrossModalPass", calibCrossModalPasses)
        obj.put("runtime", rt)

        return obj.toString()
    }

    private fun round2(v: Double): Double = if (v.isFinite()) kotlin.math.round(v * 100.0) / 100.0 else 0.0
    private fun round4(v: Double): Double = if (v.isFinite()) kotlin.math.round(v * 10000.0) / 10000.0 else 0.0
    private fun round5(v: Double): Double = if (v.isFinite()) kotlin.math.round(v * 100000.0) / 100000.0 else 0.0
}

/**
 * Zero-Mutation Simulation Integrity Lattice & Rolling JSONL Soak Observer:
 * Observes `SanctuaryGroveSimulation` and `GroveSoundSynthesizer` strictly read-only after each step,
 * publishing `GROVE_SELF` observations and independent ground-truth invariant flags to `GlyphstreamBus`
 * while streaming bounded rolling `.jsonl` telemetry to `Senvia/Telemetry/grove_soak_telemetry.jsonl`.
 */
class GroveSelfObserver {
    companion object {
        const val SOURCE_ID = "GROVE_SELF"
        const val STATIC_PLAY_LIMIT_SAMPLES = 6835L // 22,050 Hz * 0.310 s MODE_STATIC stop threshold
        const val AUTO_SOAK_FLUSH_STEPS = 60L       // ~2.16 s visual simulation cadence
        private const val MAX_RING_SAMPLES = 128
        private const val MAX_JSONL_BYTES = 2L * 1024L * 1024L // 2 MiB active file cap before rotating to .prev.jsonl
    }

    private val requestedByChannel = Array(SoundscapeChannel.values().size) { AtomicLong(0L) }
    private val playedByChannel = Array(SoundscapeChannel.values().size) { AtomicLong(0L) }
    private val suppressedByChannel = Array(SoundscapeChannel.values().size) { AtomicLong(0L) }
    private val totalSynthesizedSamples = AtomicLong(0L)
    private val totalClippedTailSamples = AtomicLong(0L)

    private val calibFramesCount = AtomicLong(0L)
    private val calibKinematicPassCount = AtomicLong(0L)
    private val calibEnergyPassCount = AtomicLong(0L)
    private val calibClockPassCount = AtomicLong(0L)
    private val calibAudioPassCount = AtomicLong(0L)
    private val calibCrossModalPassCount = AtomicLong(0L)
    private val jsonlRecordsWritten = AtomicLong(0L)

    private val startElapsedMs: Long = SystemClock.elapsedRealtime()
    private val sampleRing = ArrayList<GroveIntegrityLatticeSample>(MAX_RING_SAMPLES)

    private var accumVisualTimeSec: Double = 0.0
    private var accumEcoP2TimeSec: Double = 0.0
    private var prevStepVisualSec: Double = 0.0
    private var prevStepSimSec: Double = 0.0
    private var prevEnergyErrorJ: Double = 0.0
    private var maxAbsEnergyErrJ: Double = 0.0
    private var expectedVisToPdeRatio: Double = 5.40
    private var actualVisToPdeRatio: Double = 5.40
    private var latestInstantClockSkew: Double = 0.0
    private var ewmaClockSkewRatio: Double = 0.0
    private var latestEnergySlopeWatts: Double = 0.0
    private var latestCflDtSec: Double = 0.020

    private var minObservedTempC: Double = 999.0
    private var maxObservedTempC: Double = -999.0
    private var minObservedRhPct: Double = 999.0
    private var maxObservedRhPct: Double = -999.0

    private var prevGlyphReqTotal: Long = 0L
    private var prevGlyphSupTotal: Long = 0L
    private var prevGlyphSynthSamples: Long = 0L
    private var prevGlyphClipSamples: Long = 0L

    private var prevSoakReqTotal: Long = 0L
    private var prevSoakSupTotal: Long = 0L
    private var prevSoakSynthSamples: Long = 0L
    private var prevSoakClipSamples: Long = 0L

    private var ewmaSuppressionRatio: Double = 0.0
    private var ewmaTailClipRatio: Double = 0.0
    private var latestWindowSuppressionRatio: Double = 0.0
    private var latestWindowTailClipRatio: Double = 0.0

    private var baselineHeapMib: Double = -1.0
    private var baselineHeapWallMin: Double = 0.0
    private var latestHeapSlopeMibPerMin: Double = 0.0

    @Volatile
    private var latestSample: GroveIntegrityLatticeSample? = null

    private val ioWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-telemetry-jsonl").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }

    /** Lock-free audio gate & MODE_STATIC tail-clip probe called from GroveSoundSynthesizer. */
    fun recordAudioAttempt(channel: SoundscapeChannel, acceptedByGate: Boolean, pcmSampleCount: Int) {
        val idx = channel.ordinal
        requestedByChannel[idx].incrementAndGet()
        if (!acceptedByGate) {
            suppressedByChannel[idx].incrementAndGet()
            return
        }
        playedByChannel[idx].incrementAndGet()
        if (pcmSampleCount > 0) {
            totalSynthesizedSamples.addAndGet(pcmSampleCount.toLong())
            val clipped = (pcmSampleCount.toLong() - STATIC_PLAY_LIMIT_SAMPLES).coerceAtLeast(0L)
            if (clipped > 0L) {
                totalClippedTailSamples.addAndGet(clipped)
            }
        }
    }

    fun recordCalibrationVerdict(verdict: GroveCalibrationVerdict) {
        calibFramesCount.incrementAndGet()
        if (verdict.kinematicState == CalibrationCheckState.PASS) {
            calibKinematicPassCount.incrementAndGet()
        }
        if (verdict.energyState == CalibrationCheckState.PASS) {
            calibEnergyPassCount.incrementAndGet()
        }
        if (verdict.clockState == CalibrationCheckState.PASS) {
            calibClockPassCount.incrementAndGet()
        }
        if (verdict.audioGateState == CalibrationCheckState.PASS) {
            calibAudioPassCount.incrementAndGet()
        }
        if (verdict.crossModalState == CalibrationCheckState.PASS) {
            calibCrossModalPassCount.incrementAndGet()
        }
    }

    /**
     * Strictly read-only post-step probe invoked at the end of `SanctuaryGroveSimulation.stepSimulation()`.
     * Never modifies any solver field, entity coordinate, or RNG state.
     */
    @Synchronized
    fun onStepCompleted(
        sim: SanctuaryGroveSimulation,
        visualKinematicsDt: Float,
        ranP2ThisStep: Boolean,
        totalStepNs: Long,
        p0Ns: Long,
        p1Ns: Long,
        pdeNs: Long,
        p2Ns: Long,
    ) {
        val s = sim.solver
        val curDt = s.currentDt.toDouble().coerceAtLeast(1e-4)
        latestCflDtSec = curDt
        accumVisualTimeSec += visualKinematicsDt.toDouble()
        if (ranP2ThisStep) {
            accumEcoP2TimeSec += curDt
        }

        expectedVisToPdeRatio = (visualKinematicsDt.toDouble() * 3.0) / curDt
        val dVis = accumVisualTimeSec - prevStepVisualSec
        val dSim = s.simTimeSec.toDouble() - prevStepSimSec

        val led = sim.fieldRegistry.energyLedger
        val curErrJ = led.energyErrorJ
        if (abs(curErrJ) > maxAbsEnergyErrJ) {
            maxAbsEnergyErrJ = abs(curErrJ)
        }

        if (dSim > 1e-5) {
            actualVisToPdeRatio = dVis / dSim
            latestInstantClockSkew = (actualVisToPdeRatio - expectedVisToPdeRatio) / expectedVisToPdeRatio.coerceAtLeast(1e-4)
            ewmaClockSkewRatio = 0.80 * ewmaClockSkewRatio + 0.20 * latestInstantClockSkew
            latestEnergySlopeWatts = (curErrJ - prevEnergyErrorJ) / dSim
            prevEnergyErrorJ = curErrJ
            prevStepVisualSec = accumVisualTimeSec
            prevStepSimSec = s.simTimeSec.toDouble()
        }

        val avgT = s.avgTemperature.toDouble()
        val maxT = s.maxTemperature.toDouble()
        val avgRh = (s.avgRelativeHumidity * 100.0f).toDouble()
        if (avgT.isFinite()) minObservedTempC = min(minObservedTempC, avgT)
        if (maxT.isFinite()) maxObservedTempC = max(maxObservedTempC, maxT)
        if (avgRh.isFinite()) {
            minObservedRhPct = min(minObservedRhPct, avgRh)
            maxObservedRhPct = max(maxObservedRhPct, avgRh)
        }

        val stepNum = s.stepCount
        if (stepNum <= 1L || (stepNum % AUTO_SOAK_FLUSH_STEPS) == 0L) {
            val snap = captureSnapshotLocked(
                sim = sim,
                totalStepUs = totalStepNs / 1000L,
                p0StepUs = p0Ns / 1000L,
                p1StepUs = p1Ns / 1000L,
                pdeStepUs = pdeNs / 1000L,
                p2StepUs = p2Ns / 1000L,
            )
            enqueueRollingJsonlWrite(snap)
        }
    }

    /**
     * Appends `GROVE_SELF` observations and enriches `SimulatorCalibrationTruth`
     * inside `SanctuaryGroveSimulation.groveGlyphstreamSource.sampleBlocking()`.
     */
    @Synchronized
    fun appendToGlyphstreamBatch(
        timestampMs: Long,
        sim: SanctuaryGroveSimulation,
        outObs: MutableList<SenviaObservation>,
        baseTruth: SimulatorCalibrationTruth?,
    ): SimulatorCalibrationTruth? {
        val reqNow = requestedByChannel.sumOf { it.get() }
        val supNow = suppressedByChannel.sumOf { it.get() }
        val synthNow = totalSynthesizedSamples.get()
        val clipNow = totalClippedTailSamples.get()

        val dReq = (reqNow - prevGlyphReqTotal).coerceAtLeast(0L)
        val dSup = (supNow - prevGlyphSupTotal).coerceAtLeast(0L)
        val dSynth = (synthNow - prevGlyphSynthSamples).coerceAtLeast(0L)
        val dClip = (clipNow - prevGlyphClipSamples).coerceAtLeast(0L)

        prevGlyphReqTotal = reqNow
        prevGlyphSupTotal = supNow
        prevGlyphSynthSamples = synthNow
        prevGlyphClipSamples = clipNow

        val winSup = if (dReq > 0L) dSup.toDouble() / dReq.toDouble() else 0.0
        val winClip = if (dSynth > 0L) dClip.toDouble() / dSynth.toDouble() else 0.0
        latestWindowSuppressionRatio = winSup
        latestWindowTailClipRatio = winClip
        ewmaSuppressionRatio = if (dReq > 0L) (0.65 * ewmaSuppressionRatio + 0.35 * winSup) else (ewmaSuppressionRatio * 0.90)
        ewmaTailClipRatio = if (dSynth > 0L) (0.65 * ewmaTailClipRatio + 0.35 * winClip) else (ewmaTailClipRatio * 0.90)

        val (anacPosErrM, _) = computeDualAnacondaAuthorityResiduals(sim)

        // 1. Multi-rate clock drift & CFL floor observations
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = 0.985f,
                domain = "clock_sync",
                name = "clock_skew_ratio",
                value = ewmaClockSkewRatio,
            )
        )
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = 0.990f,
                domain = "clock_sync",
                name = "cfl_dt_sec",
                value = latestCflDtSec,
            )
        )

        // 2. Procedural soundscape gate suppression & static 310 ms tail-clip observations
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = if (reqNow > 0L) 0.960f else 0.740f,
                domain = "soundscape_gate",
                name = "tone_suppression_ratio",
                value = ewmaSuppressionRatio,
            )
        )
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = if (synthNow > 0L) 0.975f else 0.740f,
                domain = "soundscape_gate",
                name = "static_tail_clip_ratio",
                value = ewmaTailClipRatio,
            )
        )

        // 3. Thermodynamic energy ledger conservation + drift rate slope (Watts)
        val led = sim.fieldRegistry.energyLedger
        outObs.add(
            IntegrityToleranceObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = 0.998f,
                ledgerName = "EnvironmentalEnergyLedger",
                errorJoules = led.energyErrorJ,
                relativeDriftRatio = led.relativeErrorRatio.toDouble(),
                withinTolerance = !led.integrityFlagged,
            )
        )
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = 0.972f,
                domain = "thermo_ledger",
                name = "energy_drift_slope_watts",
                value = latestEnergySlopeWatts,
            )
        )

        // 4. Dual-authority anaconda positional residual observation (keystone vs AnimalStructuralGraph)
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = 0.950f,
                domain = "entity_authority",
                name = "anaconda_authority_pos_err_m",
                value = anacPosErrM,
            )
        )

        // 5. Integral rate-of-change & deviation-gate compute savings + petal dew / low-spot puddle telemetry
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = 0.978f,
                domain = "integral_calculus",
                name = "integral_gate_skip_ratio",
                value = sim.integralCalculusHub.overallSkipSavingsRatio().toDouble(),
            )
        )
        outObs.add(
            ScalarObservation(
                source = SOURCE_ID,
                timestampMs = timestampMs,
                confidence = 0.964f,
                domain = "hydrology",
                name = "petal_dew_and_lowspot_puddle_mm",
                value = (sim.dewAndRainEngine.meanDewRadiusMm + sim.dewAndRainEngine.meanLowSpotPuddleMm).toDouble(),
            )
        )

        // Independent deterministic simulator ground truth for post-decode calibration comparison
        val trueClockOk = abs(latestInstantClockSkew) <= 0.25 && latestCflDtSec > 0.0051
        val trueAudioOk = winSup <= 0.35 && winClip <= 0.20
        return baseTruth?.copy(
            trueClockSyncWithinTolerance = trueClockOk,
            trueAudioGateWithinTolerance = trueAudioOk,
        )
    }

    private fun computeDualAnacondaAuthorityResiduals(sim: SanctuaryGroveSimulation): Pair<Double, Double> {
        val liveAnaconda = sim.animalGraphs.firstOrNull { it.species.speciesId.contains("eunectes", ignoreCase = true) }
        val keystoneAnaconda = sim.entities.firstOrNull { it.id == "anaconda" }
        if (liveAnaconda == null || keystoneAnaconda == null) {
            return Pair(0.0, 0.0)
        }
        val posErr = hypot(
            (keystoneAnaconda.x - liveAnaconda.rootX).toDouble(),
            (keystoneAnaconda.z - liveAnaconda.rootZ).toDouble(),
        )
        val velErr = hypot(
            (keystoneAnaconda.vx - liveAnaconda.rootVx).toDouble(),
            (keystoneAnaconda.vz - liveAnaconda.rootVz).toDouble(),
        )
        return Pair(posErr, velErr)
    }

    private fun countAnimalInvariantFailuresReadOnly(sim: SanctuaryGroveSimulation): Int {
        var failures = 0
        for (g in sim.animalGraphs) {
            if (!g.rootX.isFinite() || !g.rootY.isFinite() || !g.rootZ.isFinite()) {
                failures++
                continue
            }
            val groundY = sim.fieldRegistry.terrainHeightAt(g.rootX, g.rootZ)
            if (g.rootY < groundY - 0.45f) {
                failures++
            }
            for (b in g.bones) {
                if (!b.endX.isFinite() || !b.endY.isFinite() || !b.endZ.isFinite()) {
                    failures++
                    break
                }
            }
        }
        return failures
    }

    private fun computeAverageSoilMoisture01(sim: SanctuaryGroveSimulation): Double {
        val trees = sim.treeEntities
        if (trees.isEmpty()) return 0.5
        var acc = 0.0
        for (t in trees) {
            val groundY = sim.fieldRegistry.terrainHeightAt(t.baseX, t.baseZ)
            acc += sim.fieldRegistry.sampleSoilMoisture(t.baseX, groundY - 0.15f, t.baseZ).toDouble()
        }
        return (acc / trees.size.toDouble()).coerceIn(0.0, 1.0)
    }

    @Synchronized
    private fun captureSnapshotLocked(
        sim: SanctuaryGroveSimulation,
        totalStepUs: Long,
        p0StepUs: Long,
        p1StepUs: Long,
        pdeStepUs: Long,
        p2StepUs: Long,
    ): GroveIntegrityLatticeSample {
        val nowEpoch = System.currentTimeMillis()
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val isoUtc = isoFmt.format(Date(nowEpoch))
        val wallSec = ((SystemClock.elapsedRealtime() - startElapsedMs).coerceAtLeast(1L)) / 1000.0

        val reqNow = requestedByChannel.sumOf { it.get() }
        val playNow = playedByChannel.sumOf { it.get() }
        val supNow = suppressedByChannel.sumOf { it.get() }
        val synthNow = totalSynthesizedSamples.get()
        val clipNow = totalClippedTailSamples.get()

        val dReq = (reqNow - prevSoakReqTotal).coerceAtLeast(0L)
        val dSup = (supNow - prevSoakSupTotal).coerceAtLeast(0L)
        val dSynth = (synthNow - prevSoakSynthSamples).coerceAtLeast(0L)
        val dClip = (clipNow - prevSoakClipSamples).coerceAtLeast(0L)
        prevSoakReqTotal = reqNow
        prevSoakSupTotal = supNow
        prevSoakSynthSamples = synthNow
        prevSoakClipSamples = clipNow

        val winSup = if (dReq > 0L) dSup.toDouble() / dReq.toDouble() else latestWindowSuppressionRatio
        val winClip = if (dSynth > 0L) dClip.toDouble() / dSynth.toDouble() else latestWindowTailClipRatio

        val rt = Runtime.getRuntime()
        val usedMib = (rt.totalMemory() - rt.freeMemory()).toDouble() / (1024.0 * 1024.0)
        val wallMin = wallSec / 60.0
        if (baselineHeapMib < 0.0) {
            baselineHeapMib = usedMib
            baselineHeapWallMin = wallMin
        } else if (wallMin - baselineHeapWallMin >= 0.05) {
            latestHeapSlopeMibPerMin = (usedMib - baselineHeapMib) / (wallMin - baselineHeapWallMin)
        }

        val gcCount = runCatching { Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull() ?: 0L }.getOrDefault(0L)
        val gcTimeMs = runCatching { Debug.getRuntimeStat("art.gc.gc-time")?.toLongOrNull() ?: 0L }.getOrDefault(0L)

        val (anacPosErr, anacVelErr) = computeDualAnacondaAuthorityResiduals(sim)
        val animFailures = countAnimalInvariantFailuresReadOnly(sim)
        val avgMoist = computeAverageSoilMoisture01(sim)
        val s = sim.solver
        val led = sim.fieldRegistry.energyLedger

        val minT = if (minObservedTempC > 900.0) s.avgTemperature.toDouble() else minObservedTempC
        val maxT = if (maxObservedTempC < -900.0) s.maxTemperature.toDouble() else maxObservedTempC
        val minRh = if (minObservedRhPct > 900.0) (s.avgRelativeHumidity * 100f).toDouble() else minObservedRhPct
        val maxRh = if (maxObservedRhPct < -900.0) (s.avgRelativeHumidity * 100f).toDouble() else maxObservedRhPct

        val sample = GroveIntegrityLatticeSample(
            timestampUtcIso = isoUtc,
            timestampEpochMs = nowEpoch,
            stepCount = s.stepCount,
            wallElapsedSec = wallSec,
            visualTimeSec = accumVisualTimeSec,
            pdeSimTimeSec = s.simTimeSec.toDouble(),
            ecoP2TimeSec = accumEcoP2TimeSec,
            expectedVisToPdeRatio = expectedVisToPdeRatio,
            actualVisToPdeRatio = actualVisToPdeRatio,
            instantClockSkewRatio = latestInstantClockSkew,
            ewmaClockSkewRatio = ewmaClockSkewRatio,
            cflDtSec = latestCflDtSec,
            totalStepUs = totalStepUs,
            p0StepUs = p0StepUs,
            p1StepUs = p1StepUs,
            pdeStepUs = pdeStepUs,
            p2StepUs = p2StepUs,
            energyErrorJ = led.energyErrorJ,
            relativeEnergyDrift = led.relativeErrorRatio.toDouble(),
            energySlopeWatts = latestEnergySlopeWatts,
            maxAbsEnergyErrorJ = maxAbsEnergyErrJ,
            energyWithinTolerance = !led.integrityFlagged,
            rmsDivergence = s.postProjectionRmsDiv.toDouble(),
            minTempC = minT,
            maxTempC = maxT,
            minRhPct = minRh,
            maxRhPct = maxRh,
            audioRequestedTotal = reqNow,
            audioPlayedTotal = playNow,
            audioSuppressedTotal = supNow,
            windowSuppressionRatio = winSup,
            ewmaSuppressionRatio = ewmaSuppressionRatio,
            totalSynthesizedSamples = synthNow,
            totalClippedTailSamples = clipNow,
            windowTailClipRatio = winClip,
            ewmaTailClipRatio = ewmaTailClipRatio,
            suppressedEcology = suppressedByChannel[SoundscapeChannel.ECOLOGY.ordinal].get(),
            suppressedWeather = suppressedByChannel[SoundscapeChannel.WEATHER.ordinal].get(),
            suppressedFauna = suppressedByChannel[SoundscapeChannel.FAUNA.ordinal].get(),
            suppressedSanctuary = suppressedByChannel[SoundscapeChannel.SANCTUARY.ordinal].get(),
            suppressedAmbience = suppressedByChannel[SoundscapeChannel.AMBIENCE.ordinal].get(),
            animalInvariantFailures = animFailures,
            anacondaPosResidualM = anacPosErr,
            anacondaVelResidualMps = anacVelErr,
            activeTreeSegments = sim.fractalGrowthSolver.activeRenderedSegmentCount,
            theoreticalTreeSegments = sim.fractalGrowthSolver.fullDepthTheoreticalSegmentCount,
            crownShynessSc = sim.crownShynessComplementaritySc.toDouble(),
            avgSoilMoisture01 = avgMoist,
            rhpScheduledCost = sim.resolutionHierarchy.totalScheduledCost.toDouble(),
            rhpDegradationStage = sim.resolutionHierarchy.activeDegradationStage,
            usedHeapMib = usedMib,
            heapSlopeMibPerMin = latestHeapSlopeMibPerMin,
            artGcCountTotal = gcCount,
            artGcTimeMsTotal = gcTimeMs,
            calibEvaluatedFrames = calibFramesCount.get(),
            calibKinematicPasses = calibKinematicPassCount.get(),
            calibEnergyPasses = calibEnergyPassCount.get(),
            calibClockPasses = calibClockPassCount.get(),
            calibAudioPasses = calibAudioPassCount.get(),
            calibCrossModalPasses = calibCrossModalPassCount.get(),
        )
        if (sampleRing.size >= MAX_RING_SAMPLES) {
            sampleRing.removeAt(0)
        }
        sampleRing.add(sample)
        latestSample = sample
        return sample
    }

    private fun enqueueRollingJsonlWrite(sample: GroveIntegrityLatticeSample) {
        ioWorker.execute {
            writeSampleToRollingJsonlSync(sample)
        }
    }

    private fun writeSampleToRollingJsonlSync(sample: GroveIntegrityLatticeSample): File? {
        return runCatching {
            val dir = GroveSelfObserverBridge.resolveTelemetryDirectory()
            dir.mkdirs()
            val activeFile = File(dir, "grove_soak_telemetry.jsonl")
            if (activeFile.isFile && activeFile.length() >= MAX_JSONL_BYTES) {
                val prevFile = File(dir, "grove_soak_telemetry.prev.jsonl")
                if (prevFile.exists()) prevFile.delete()
                activeFile.renameTo(prevFile)
            }
            val lineBytes = (sample.toJsonLine() + "\n").toByteArray(StandardCharsets.UTF_8)
            FileOutputStream(activeFile, true).use { fos ->
                fos.write(lineBytes)
                fos.flush()
            }
            jsonlRecordsWritten.incrementAndGet()
            activeFile
        }.getOrNull()
    }

    fun flushImmediateJsonlSnapshot(sim: SanctuaryGroveSimulation, context: Context? = null): String {
        if (context != null) {
            GroveSelfObserverBridge.bindWorkspaceContext(context)
        }
        val prev = latestSample
        val sample = captureSnapshotLocked(
            sim = sim,
            totalStepUs = prev?.totalStepUs ?: 0L,
            p0StepUs = prev?.p0StepUs ?: 0L,
            p1StepUs = prev?.p1StepUs ?: 0L,
            pdeStepUs = prev?.pdeStepUs ?: 0L,
            p2StepUs = prev?.p2StepUs ?: 0L,
        )
        val outFile = writeSampleToRollingJsonlSync(sample)
        return if (outFile != null) {
            "Flushed soak record #${jsonlRecordsWritten.get()} (step ${sample.stepCount}) -> ${outFile.absolutePath}"
        } else {
            "Captured soak snapshot in memory ring (${recentSamples().size} samples), file write unavailable"
        }
    }

    @Synchronized
    fun recentSamples(limit: Int = 32): List<GroveIntegrityLatticeSample> =
        sampleRing.takeLast(limit.coerceIn(1, MAX_RING_SAMPLES))

    fun totalJsonlRecordsWritten(): Long = jsonlRecordsWritten.get()

    fun formatHumanSoakReport(sim: SanctuaryGroveSimulation): String {
        val snap = latestSample ?: captureSnapshotLocked(sim, 0L, 0L, 0L, 0L, 0L)
        val logFile = File(GroveSelfObserverBridge.resolveTelemetryDirectory(), "grove_soak_telemetry.jsonl")
        val calTot = max(1L, snap.calibEvaluatedFrames)
        val sb = StringBuilder()
        sb.appendLine("=== GROVE SELF-OBSERVER // 6-DOMAIN SIMULATION INTEGRITY LATTICE ===")
        sb.appendLine(
            String.format(
                Locale.US,
                "Step: %d | Wall: %.1fs | JSONL Log: %s (%d records)",
                snap.stepCount,
                snap.wallElapsedSec,
                logFile.absolutePath,
                jsonlRecordsWritten.get(),
            )
        )
        sb.appendLine()
        sb.appendLine(
            String.format(
                Locale.US,
                "1. CLOCK SYNCHRONY  t_vis=%.2fs | t_pde=%.2fs | t_eco=%.2fs | vis/pde=%.2f (exp %.2f, skew=%+.1f%%) | dt=%.4fs",
                snap.visualTimeSec,
                snap.pdeSimTimeSec,
                snap.ecoP2TimeSec,
                snap.actualVisToPdeRatio,
                snap.expectedVisToPdeRatio,
                snap.ewmaClockSkewRatio * 100.0,
                snap.cflDtSec,
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "   TIER COST (us)   Total=%d us (P0=%d | P1=%d | PDE=%d | P2=%d)",
                snap.totalStepUs,
                snap.p0StepUs,
                snap.p1StepUs,
                snap.pdeStepUs,
                snap.p2StepUs,
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "2. THERMO LEDGER    E_err=%+.3f J (max=%.3f J, rel=%.5f, slope=%+.3f W) | RMS div=%.5f | T=[%.1f..%.1f C] RH=[%.0f..%.0f%%]",
                snap.energyErrorJ,
                snap.maxAbsEnergyErrorJ,
                snap.relativeEnergyDrift,
                snap.energySlopeWatts,
                snap.rmsDivergence,
                snap.minTempC,
                snap.maxTempC,
                snap.minRhPct,
                snap.maxRhPct,
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "3. SOUNDSCAPE GATE  Req=%d | Played=%d | Suppressed=%d (EWMA=%.1f%%) | 310ms Tail-Clip=%.1f%% (%d/%d samples)",
                snap.audioRequestedTotal,
                snap.audioPlayedTotal,
                snap.audioSuppressedTotal,
                snap.ewmaSuppressionRatio * 100.0,
                snap.ewmaTailClipRatio * 100.0,
                snap.totalClippedTailSamples,
                snap.totalSynthesizedSamples,
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "   DROPS BY CHANNEL ECOLOGY=%d | WEATHER=%d | FAUNA=%d | SANCTUARY=%d | AMBIENCE=%d",
                snap.suppressedEcology,
                snap.suppressedWeather,
                snap.suppressedFauna,
                snap.suppressedSanctuary,
                snap.suppressedAmbience,
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "4. ENTITY AUTHORITY Fauna Failures=%d | Dual-Anaconda Residual: dPos=%.3f m, dVel=%.3f m/s",
                snap.animalInvariantFailures,
                snap.anacondaPosResidualM,
                snap.anacondaVelResidualMps,
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "5. ECOLOGY & LOD    Segments=%d/%d | Shyness Sc=%.3f | Soil Moist=%.1f%% | RHP Cost=%.1f (Stage %d)",
                snap.activeTreeSegments,
                snap.theoreticalTreeSegments,
                snap.crownShynessSc,
                snap.avgSoilMoisture01 * 100.0,
                snap.rhpScheduledCost,
                snap.rhpDegradationStage,
            )
        )
        sb.appendLine(
            String.format(
                Locale.US,
                "6. RUNTIME & CALIB  Heap=%.1f MiB (%+.2f MiB/min) | ART GC=%d (%d ms) | Calib Frames=%d (KIN=%d%% EN=%d%% CLK=%d%% AUD=%d%% CM=%d%%)",
                snap.usedHeapMib,
                snap.heapSlopeMibPerMin,
                snap.artGcCountTotal,
                snap.artGcTimeMsTotal,
                snap.calibEvaluatedFrames,
                (snap.calibKinematicPasses * 100L) / calTot,
                (snap.calibEnergyPasses * 100L) / calTot,
                (snap.calibClockPasses * 100L) / calTot,
                (snap.calibAudioPasses * 100L) / calTot,
                (snap.calibCrossModalPasses * 100L) / calTot,
            )
        )
        return sb.toString().trimEnd()
    }
}

object GroveSelfObserverBridge {
    @Volatile
    private var cachedTelemetryDir: File? = null

    @Volatile
    var cachedAppVersion: String = SenviaAppVersion.FALLBACK_CHANNEL

    @Volatile
    private var activeObserverRef: GroveSelfObserver? = null

    fun registerActiveObserver(observer: GroveSelfObserver) {
        activeObserverRef = observer
    }

    fun bindWorkspaceContext(context: Context) {
        cachedAppVersion = SenviaAppVersion.fullVersionName(context)
        runCatching {
            val sharedRoot = AndroidWorkspaceStorage(context.applicationContext).sharedRoot()
            cachedTelemetryDir = File(sharedRoot, "Telemetry").apply { mkdirs() }
        }
        ensureGlyphstreamSoakWired()
    }

    fun resolveTelemetryDirectory(): File {
        cachedTelemetryDir?.let { return it }
        val extCandidate = runCatching {
            File(Environment.getExternalStorageDirectory(), "Senvia/Telemetry")
        }.getOrNull()
        if (extCandidate != null && (extCandidate.isDirectory || runCatching { extCandidate.mkdirs() }.getOrDefault(false)) && extCandidate.canWrite()) {
            cachedTelemetryDir = extCandidate
            return extCandidate
        }
        val tmpFallback = File(System.getProperty("java.io.tmpdir", "/tmp"), "Senvia/Telemetry").apply { mkdirs() }
        return tmpFallback
    }

    fun notifyGlobalAudioAttempt(channel: SoundscapeChannel, acceptedByGate: Boolean, pcmSampleCount: Int) {
        val obs = activeObserverRef
        if (obs != null) {
            obs.recordAudioAttempt(channel, acceptedByGate, pcmSampleCount)
        }
    }

    fun ensureGlyphstreamSoakWired() {
        if (GlyphstreamBus.onCalibrationVerdictDecoded == null) {
            GlyphstreamBus.onCalibrationVerdictDecoded = { verdict ->
                runCatching {
                    val sim = GroveSimulationHub.simulation
                    sim.selfObserver.recordCalibrationVerdict(verdict)
                }
            }
        }
        if (GlyphstreamBus.onQuerySoakSummary == null) {
            GlyphstreamBus.onQuerySoakSummary = {
                val sim = GroveSimulationHub.simulation
                sim.selfObserver.formatHumanSoakReport(sim)
            }
        }
        if (GlyphstreamBus.onExportSoakTelemetry == null) {
            GlyphstreamBus.onExportSoakTelemetry = { ctxOrAct ->
                val sim = GroveSimulationHub.simulation
                val ctx = ctxOrAct as? Context
                if (ctxOrAct is Activity && SenviaSafeUi.isActivityAlive(ctxOrAct)) {
                    val msg = sim.selfObserver.flushImmediateJsonlSnapshot(sim, ctxOrAct)
                    openIntegrityLatticeDialog(ctxOrAct, sim)
                    msg
                } else {
                    sim.selfObserver.flushImmediateJsonlSnapshot(sim, ctx)
                }
            }
        }
    }

    fun openIntegrityLatticeDialog(activity: Activity, explicitSim: SanctuaryGroveSimulation? = null) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        bindWorkspaceContext(activity)
        val sim = explicitSim ?: GroveSimulationHub.simulation
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
        }

        val titleTv = TextView(activity).apply {
            typeface = tf
            textSize = 12.2f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "📊 GROVE SELF-OBSERVER // INTEGRITY LATTICE & JSONL SOAK"
            setPadding(0, 0, 0, (8 * d).roundToInt())
        }
        container.addView(titleTv)

        val reportTv = TextView(activity).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 9.6f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = sim.selfObserver.formatHumanSoakReport(sim)
            val p = (10 * d).roundToInt()
            setPadding(p, p, p, p)
            background = SenviaUiChrome.roundedPanel(0xFF07151B.toInt(), SenviaUiChrome.BORDER_TEAL, 10f * d, 1)
        }

        val scroll = ScrollView(activity).apply {
            addView(reportTv)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (310 * d).roundToInt(),
            )
        }
        container.addView(scroll)

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, (10 * d).roundToInt(), 0, 0)
        }

        fun actionBtn(lbl: String, strokeCol: Int, onClick: () -> Unit): Button =
            Button(activity).apply {
                text = lbl
                typeface = tf
                textSize = 9.8f
                isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                val ph = (10 * d).roundToInt()
                val pv = (6 * d).roundToInt()
                setPadding(ph, pv, ph, pv)
                background = SenviaUiChrome.roundedPanel(0xFF0B2229.toInt(), strokeCol, 9f * d, 1)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { leftMargin = (6 * d).roundToInt() }
                setOnClickListener { onClick() }
            }

        var dlgRef: AlertDialog? = null
        btnRow.addView(actionBtn("↻ Step + Refresh", SenviaUiChrome.PRIMARY_CYAN) {
            sim.stepSimulation()
            sim.publishGlyphstreamCalibrationObservations()
            reportTv.text = sim.selfObserver.formatHumanSoakReport(sim)
        })
        btnRow.addView(actionBtn("💾 Flush JSONL", SenviaUiChrome.ACCENT_GOLD) {
            val res = sim.selfObserver.flushImmediateJsonlSnapshot(sim, activity)
            reportTv.text = sim.selfObserver.formatHumanSoakReport(sim)
            Toast.makeText(activity, res, Toast.LENGTH_LONG).show()
        })
        btnRow.addView(actionBtn("📋 Copy", SenviaUiChrome.BORDER_TEAL) {
            val txt = sim.selfObserver.formatHumanSoakReport(sim)
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("SenviaGroveSoakReport", txt))
            Toast.makeText(activity, "Copied Integrity Lattice report to clipboard", Toast.LENGTH_SHORT).show()
        })
        btnRow.addView(actionBtn("× Close", 0xFF64748B.toInt()) {
            dlgRef?.dismiss()
        })
        container.addView(btnRow)

        dlgRef = AlertDialog.Builder(activity)
            .setView(container)
            .create()
        dlgRef?.show()
    }
}
