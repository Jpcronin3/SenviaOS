package com.senvia.workspace.audio

import android.content.Context
import android.os.SystemClock
import com.senvia.workspace.log.SenviaActivityLog
import java.io.RandomAccessFile
import kotlin.math.roundToInt

/**
 * Closed-Loop EngineEar Model Worthiness Arbitrator (`v1.0.5`).
 *
 * Continuously evaluates which installed Small or Large model is worth running by scoring:
 *   Worthiness = SignalTaskFit(cls, mfRatio, snrDb) - RamCostPenalty - ThermalCpuPenalty - EmpiricalRtfPenalty
 * with a 4000 ms dwell-time hysteresis guard to prevent thrashing mid-utterance.
 */
object EngineEarArbitrator {

    enum class Mode(val id: String, val label: String) {
        AUTO_WORTHINESS("auto", "AUTO (Worthiness Loop)"),
        MANUAL_LOCK("manual", "MANUAL LOCK");
    }

    data class ModelRuntimeStats(
        var invocations: Int = 0,
        var emaRtf: Float = 0f,
        var usefulYieldPermille: Int = 750,
    )

    data class CandidateScore(
        val spec: EngineEarModelCatalog.AudioModelSpec,
        val installed: Boolean,
        val score: Int,
        val effectiveRtf: Float,
        val note: String,
    )

    data class ArbitrationDecision(
        val mode: Mode,
        val activeSpec: EngineEarModelCatalog.AudioModelSpec,
        val worthinessScore: Int,
        val effectiveRtf: Float,
        val freeRamMb: Int,
        val snrDbX10: Int,
        val mfRatioPermille: Int,
        val reason: String,
        val rankings: List<CandidateScore>,
    )

    private const val PREFS = "senvia_ear_arbitrator"
    private const val KEY_MODE = "arb_mode"
    private const val KEY_LOCKED_ID = "arb_locked_model_id"
    private const val HYSTERESIS_MS = 4000L

    private val runtimeStats = HashMap<String, ModelRuntimeStats>()

    @Volatile private var currentActiveId: String = "ear-c11-reflex"
    @Volatile private var lastSwitchElapsedMs: Long = 0L
    @Volatile var latestDecision: ArbitrationDecision = bootstrapDecision()
        private set

    fun selectionMode(context: Context): Mode {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, Mode.AUTO_WORTHINESS.id)
        return if (raw == Mode.MANUAL_LOCK.id) Mode.MANUAL_LOCK else Mode.AUTO_WORTHINESS
    }

    fun lockedModelId(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOCKED_ID, "ear-c11-reflex") ?: "ear-c11-reflex"

    fun setAutoMode(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, Mode.AUTO_WORTHINESS.id).apply()
    }

    fun lockModel(context: Context, modelId: String) {
        val spec = EngineEarModelCatalog.byId(modelId)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, Mode.MANUAL_LOCK.id)
            .putString(KEY_LOCKED_ID, spec.id)
            .apply()
        currentActiveId = spec.id
        lastSwitchElapsedMs = SystemClock.elapsedRealtime()
    }

    @Synchronized
    fun recordExecutionTelemetry(modelId: String, audioWindowMs: Long, decodeWallMs: Long, producedUsefulOutput: Boolean) {
        val spec = EngineEarModelCatalog.byId(modelId)
        val rtfSample = (decodeWallMs.toFloat() / audioWindowMs.coerceAtLeast(100L).toFloat()).coerceIn(0.01f, 4.0f)
        val st = runtimeStats.getOrPut(spec.id) { ModelRuntimeStats(emaRtf = spec.nominalRtf) }
        st.invocations++
        st.emaRtf = if (st.invocations == 1) rtfSample else (st.emaRtf * 0.70f + rtfSample * 0.30f)
        val hitTarget = if (producedUsefulOutput) 1000 else 250
        st.usefulYieldPermille = ((st.usefulYieldPermille * 80) + (hitTarget * 20)) / 100
    }

    @Synchronized
    fun evaluate(
        context: Context,
        rmsPermille: Int,
        classification: Int,
        kurtosisX100: Int,
        mfRatioPermille: Int,
        snrDbX10: Int,
        cpuPermille: Int,
        batteryTempDeciC: Int,
        freeRamOverrideMb: Int = -1,
    ): ArbitrationDecision {
        val freeRamMb = if (freeRamOverrideMb >= 0) freeRamOverrideMb else readMemAvailableMb()
        val mode = selectionMode(context)
        val rankings = ArrayList<CandidateScore>(EngineEarModelCatalog.ALL_MODELS.size)

        for (spec in EngineEarModelCatalog.ALL_MODELS) {
            val inst = EngineEarModelCatalog.isInstalled(spec)
            val st = runtimeStats[spec.id]
            val effRtf = st?.emaRtf ?: spec.nominalRtf
            val yieldBonus = ((st?.usefulYieldPermille ?: 750) - 700) / 25

            if (!inst) {
                rankings.add(CandidateScore(spec, false, -1, effRtf, "not staged"))
                continue
            }

            val sc = computeWorthinessScore(
                spec = spec,
                rmsPermille = rmsPermille,
                classification = classification,
                kurtosisX100 = kurtosisX100,
                mfRatioPermille = mfRatioPermille,
                snrDbX10 = snrDbX10,
                cpuPermille = cpuPermille,
                batteryTempDeciC = batteryTempDeciC,
                freeRamMb = freeRamMb,
                effRtf = effRtf,
                yieldBonus = yieldBonus,
            )
            rankings.add(sc)
        }

        val sortedInstalled = rankings.filter { it.installed }.sortedByDescending { it.score }

        if (mode == Mode.MANUAL_LOCK) {
            val lockedSpec = EngineEarModelCatalog.byId(lockedModelId(context))
            val chosen = if (EngineEarModelCatalog.isInstalled(lockedSpec)) {
                lockedSpec
            } else {
                EngineEarModelCatalog.ALL_MODELS.first()
            }
            val matchRow = rankings.firstOrNull { it.spec.id == chosen.id }
            val dec = ArbitrationDecision(
                mode = Mode.MANUAL_LOCK,
                activeSpec = chosen,
                worthinessScore = matchRow?.score?.coerceAtLeast(0) ?: 50,
                effectiveRtf = matchRow?.effectiveRtf ?: chosen.nominalRtf,
                freeRamMb = freeRamMb,
                snrDbX10 = snrDbX10,
                mfRatioPermille = mfRatioPermille,
                reason = if (chosen.id == lockedSpec.id) {
                    "MANUAL LOCK -> ${chosen.shortName} (FreeRAM ${freeRamMb}MB)"
                } else {
                    "LOCK FALLBACK -> C11 Reflex (${lockedSpec.shortName} not staged yet)"
                },
                rankings = rankings,
            )
            currentActiveId = chosen.id
            latestDecision = dec
            return dec
        }

        val best = sortedInstalled.firstOrNull()
            ?: CandidateScore(EngineEarModelCatalog.ALL_MODELS.first(), true, 80, 0.01f, "fallback")

        val nowMs = SystemClock.elapsedRealtime()
        val curRow = sortedInstalled.firstOrNull { it.spec.id == currentActiveId }
        val urgentOverride = classification == 3 || batteryTempDeciC >= 420 || freeRamMb < (curRow?.spec?.minFreeRamMb ?: 0)

        val selected = if (curRow != null &&
            curRow.spec.id != best.spec.id &&
            !urgentOverride &&
            (nowMs - lastSwitchElapsedMs) < HYSTERESIS_MS &&
            (best.score - curRow.score) < 18
        ) {
            curRow
        } else {
            if (currentActiveId != best.spec.id) {
                currentActiveId = best.spec.id
                lastSwitchElapsedMs = nowMs
                SenviaActivityLog.emit(SenviaActivityLog.Tag.EAR, "Arbitrator switched active model -> ${best.spec.shortName} (score ${best.score}/100)")
            }
            best
        }

        val mfPct = (mfRatioPermille / 10f).roundToInt()
        val snrStr = "%.1f".format(snrDbX10 / 10f)
        val rtfStr = "%.2f".format(selected.effectiveRtf)
        val reason = "AUTO -> ${selected.spec.shortName} [Score ${selected.score}/100 | ${selected.note} | mf=${mfPct}% SNR=${snrStr}dB RAM=${freeRamMb}MB RTF=$rtfStr]"

        val dec = ArbitrationDecision(
            mode = Mode.AUTO_WORTHINESS,
            activeSpec = selected.spec,
            worthinessScore = selected.score,
            effectiveRtf = selected.effectiveRtf,
            freeRamMb = freeRamMb,
            snrDbX10 = snrDbX10,
            mfRatioPermille = mfRatioPermille,
            reason = reason,
            rankings = rankings,
        )
        latestDecision = dec
        return dec
    }

    private fun computeWorthinessScore(
        spec: EngineEarModelCatalog.AudioModelSpec,
        rmsPermille: Int,
        classification: Int,
        kurtosisX100: Int,
        mfRatioPermille: Int,
        snrDbX10: Int,
        cpuPermille: Int,
        batteryTempDeciC: Int,
        freeRamMb: Int,
        effRtf: Float,
        yieldBonus: Int,
    ): CandidateScore {
        var score = 50 + yieldBonus
        var note = "ready"

        // 1. Acoustic Regime & Task Alignment
        if (rmsPermille < 65) {
            // Ambient silence: zero-overhead C11 reflex or Silero VAD wins decisively
            score += when (spec.focus) {
                EngineEarModelCatalog.TaskFocus.DSP_REFLEX -> 44.also { note = "idle zero-drain" }
                EngineEarModelCatalog.TaskFocus.VAD_GATE -> 32.also { note = "low-power VAD" }
                EngineEarModelCatalog.TaskFocus.ACOUSTIC_TAGGING -> -18.also { note = "quiet floor" }
                EngineEarModelCatalog.TaskFocus.SPEECH_ASR -> -38.also { note = "parked on silence" }
            }
        } else if (classification == 3 || kurtosisX100 > 460) {
            // Spall / Impact transient: C11 reflex & acoustic taggers excel; speech ASR suppressed
            score += when (spec.focus) {
                EngineEarModelCatalog.TaskFocus.ACOUSTIC_TAGGING -> 42.also { note = "impact tagging" }
                EngineEarModelCatalog.TaskFocus.DSP_REFLEX -> 38.also { note = "spall shock reflex" }
                EngineEarModelCatalog.TaskFocus.VAD_GATE -> 5
                EngineEarModelCatalog.TaskFocus.SPEECH_ASR -> -35.also { note = "non-vocal shock" }
            }
        } else if (classification == 1 && mfRatioPermille >= 340) {
            // Bio / Vocal Formant (560..2250 Hz dominant)
            when (spec.focus) {
                EngineEarModelCatalog.TaskFocus.SPEECH_ASR -> {
                    score += 34
                    if (spec.tier == EngineEarModelCatalog.SizeTier.LARGE) {
                        if (snrDbX10 >= 115 && freeRamMb >= spec.minFreeRamMb + 250) {
                            score += if (spec.id == "ear-whisper-small-en" && snrDbX10 >= 165 && freeRamMb >= 2300) {
                                18.also { note = "high-SNR precision ASR" }
                            } else if (spec.id == "ear-whisper-base-en") {
                                15.also { note = "clean vocal dictation" }
                            } else {
                                6.also { note = "large ASR candidate" }
                            }
                        } else {
                            score -= 16
                            note = "SNR/RAM favors small ASR"
                        }
                    } else {
                        score += 10
                        note = "fast vocal command ASR"
                    }
                }
                EngineEarModelCatalog.TaskFocus.VAD_GATE -> score += 16.also { note = "speech gate active" }
                EngineEarModelCatalog.TaskFocus.DSP_REFLEX -> score += 14.also { note = "formant baseline" }
                EngineEarModelCatalog.TaskFocus.ACOUSTIC_TAGGING -> score += 6
            }
        } else {
            // Steady Mechanical / Environmental Harmonics (classification == 2)
            score += when (spec.focus) {
                EngineEarModelCatalog.TaskFocus.ACOUSTIC_TAGGING -> 40.also { note = "motor/env harmonics" }
                EngineEarModelCatalog.TaskFocus.DSP_REFLEX -> 26.also { note = "harmonic tracker" }
                EngineEarModelCatalog.TaskFocus.VAD_GATE -> 10
                EngineEarModelCatalog.TaskFocus.SPEECH_ASR -> -26.also { note = "machinery hum (ASR skipped)" }
            }
        }

        // 2. Memory Headroom Guard
        if (freeRamMb < spec.minFreeRamMb) {
            score -= 55
            note = "low RAM (${freeRamMb}<${spec.minFreeRamMb}MB)"
        } else if (spec.tier == EngineEarModelCatalog.SizeTier.LARGE && freeRamMb < spec.minFreeRamMb + 350) {
            score -= 14
        }

        // 3. Battery Thermal & CPU Load Guard
        if (batteryTempDeciC >= 415 && spec.tier == EngineEarModelCatalog.SizeTier.LARGE) {
            score -= 36
            note = "thermal throttle (${batteryTempDeciC / 10f}C)"
        }
        if (cpuPermille > 780 && spec.diskSizeMb > 50) {
            score -= 22
            note = "high CPU load"
        }

        // 4. Real-Time Factor (RTF) Worthiness Guard (demote models slower than real time)
        if (effRtf > 0.90f) {
            score -= ((effRtf - 0.85f) * 45f).toInt().coerceAtMost(40)
            note = "RTF=${"%.2f".format(effRtf)} slow"
        }

        return CandidateScore(spec, true, score.coerceIn(0, 100), effRtf, note)
    }

    fun readMemAvailableMb(): Int {
        return try {
            val buf = ByteArray(768)
            RandomAccessFile("/proc/meminfo", "r").use { raf ->
                val n = raf.read(buf, 0, buf.size)
                if (n <= 0) return 1536
                val txt = String(buf, 0, n, Charsets.US_ASCII)
                for (ln in txt.lineSequence()) {
                    if (ln.startsWith("MemAvailable:")) {
                        val kb = ln.filter { it in '0'..'9' }.toLongOrNull() ?: return 1536
                        return (kb / 1024L).toInt().coerceAtLeast(64)
                    }
                }
            }
            1536
        } catch (_: Throwable) {
            1536
        }
    }

    private fun bootstrapDecision(): ArbitrationDecision {
        val base = EngineEarModelCatalog.ALL_MODELS.first()
        return ArbitrationDecision(
            mode = Mode.AUTO_WORTHINESS,
            activeSpec = base,
            worthinessScore = 94,
            effectiveRtf = base.nominalRtf,
            freeRamMb = 1536,
            snrDbX10 = 0,
            mfRatioPermille = 333,
            reason = "AUTO -> C11 Reflex (0MB) [Idle standby — zero battery overhead]",
            rankings = emptyList(),
        )
    }
}
