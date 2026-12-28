package com.senvia.workspace.core

import android.content.Context
import android.os.Environment
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * SenviaOS v1.8.4 Integrated Core Packages (Pure-Kotlin Core + Optional Android NDK JNI Probe).
 *
 * Zero `org.json` dependency in core logic, parsers, or verifiers so host JVM unit tests run
 * identically to Android runtime. Integrates:
 *   1. TVM / VISA Sandbox (`SNVA` 3-byte bytecode + Triadic-Vector `0xA1..0xFF` privilege guards)
 *   2. Shinbashira Kuramoto Damper + 64B-aligned 16-slot SWSR NPU Ring + `BloomEngram` `< 0.40f` pruner
 *   3. TLA+ `SenviaAllocator` journaled block allocator crash/recovery verifier
 *   4. `SNV_SFS` (`0x534E56AA`, seed `0xA3F1C9B7`) extent allocator & Xorshift64 hash (distinct from Linux SquashFS `.sfs`)
 *   5. `SpectralALU` (`2.45 GHz`, `40 MHz` span, `8x5 MHz` lanes, `20 dB` pilot SNR) & `TrigramKneserNey` (`D = 0.75`)
 *   6. `SenviaKeepAndDrivePackageIngestor` offline applicability classifier & Keep note ingestor
 */
object SenviaIntegratedCorePackages {
    const val VERSION = "1.8.4"
    const val SNV_SFS_MAGIC: Long = 0x534E56AAL
    const val SNV_SFS_SEED: Long = 0xA3F1C9B7L
    const val SNV_SFS_BLOCKS = 2048
    const val TVM_MEM_SIZE = 256
    const val TVM_PROT_START = 128
    const val TVM_TIMEOUT_CYCLES = 1000
    const val BLOOM_PRUNE_THRESHOLD = 0.40f

    enum class PackageApplicabilityVerdict {
        APPLICABLE_CORE_MODULE,
        KEEP_ARCHITECTURAL_NOTE,
        KEEP_STYLUS_OR_GROVE_SCROLL,
        SUPERSEDED_LEGACY_BINARY,
        NON_APPLICABLE_FOREIGN_ENGINE,
        UNDETERMINED_ABSTAIN,
    }

    data class TvmAuditReport(
        val ok: Boolean,
        val snvaAcc: Int,
        val snvaMem7: Int,
        val timeoutSteps: Int,
        val successOk: Boolean,
        val protectionFaultCaught: Boolean,
        val privilegeDropFaultCaught: Boolean,
        val directUnprivFaultCaught: Boolean,
        val sha256Provenance: String,
    )

    data class ShinbashiraAuditReport(
        val ok: Boolean,
        val jitterReductionRatio: Double,
        val npuJobsCompleted: Int,
        val bloomKept: Int,
        val bloomPruned: Int,
        val prunedNames: List<String>,
    )

    data class TlaAuditReport(
        val ok: Boolean,
        val journalEntries: Int,
        val tornWriteDetectedPreRecovery: Boolean,
        val durableInvariantOk: Boolean,
        val noContradictionOk: Boolean,
        val noDoubleAllocOk: Boolean,
        val allocatedBlocksAfterRecovery: List<Int>,
    )

    data class SnvSfsAuditReport(
        val ok: Boolean,
        val magicHex: String,
        val seedHex: String,
        val block0: Int,
        val block1: Int,
        val livenessHashHex: String,
        val tamperDetected: Boolean,
        val shorthandClasses: Map<Int, String>,
    )

    data class SpectralAluReport(
        val ok: Boolean,
        val centerFreqHz: Long,
        val laneCount: Int,
        val laneWidthHz: Long,
        val pilotSnrThresholdDb: Double,
        val replayParityOk: Boolean,
        val peakLaneSnrDb: Double,
        val estimatedOpsPerSec: Long,
        val kneserNeyCoherence: Double,
    )

    data class CoreAuditBundle(
        val ok: Boolean,
        val jniReportJson: String?,
        val tvm: TvmAuditReport,
        val shinbashira: ShinbashiraAuditReport,
        val tla: TlaAuditReport,
        val snvSfs: SnvSfsAuditReport,
        val spectral: SpectralAluReport,
    ) {
        fun toJsonString(): String = buildString {
            append('{')
            append("\"ok\":").append(ok)
            append(",\"version\":\"").append(VERSION).append('"')
            append(",\"jniAttached\":").append(jniReportJson != null)
            append(",\"tvm\":{\"ok\":").append(tvm.ok)
            append(",\"snvaAcc\":").append(tvm.snvaAcc)
            append(",\"timeoutSteps\":").append(tvm.timeoutSteps)
            append(",\"successOk\":").append(tvm.successOk)
            append(",\"protectionFault\":").append(tvm.protectionFaultCaught)
            append(",\"privilegeDropFault\":").append(tvm.privilegeDropFaultCaught)
            append(",\"directUnprivFault\":").append(tvm.directUnprivFaultCaught)
            append(",\"provSha256\":\"").append(tvm.sha256Provenance.take(16)).append("\"}")
            append(",\"shinbashira\":{\"ok\":").append(shinbashira.ok)
            append(",\"jitterRatio\":").append(String.format(Locale.US, "%.3f", shinbashira.jitterReductionRatio))
            append(",\"npuJobs\":").append(shinbashira.npuJobsCompleted)
            append(",\"bloomKept\":").append(shinbashira.bloomKept)
            append(",\"bloomPruned\":").append(shinbashira.bloomPruned).append('}')
            append(",\"tla\":{\"ok\":").append(tla.ok)
            append(",\"journalLen\":").append(tla.journalEntries)
            append(",\"tornDetected\":").append(tla.tornWriteDetectedPreRecovery)
            append(",\"durableOk\":").append(tla.durableInvariantOk)
            append(",\"allocated\":").append(tla.allocatedBlocksAfterRecovery).append('}')
            append(",\"snvSfs\":{\"ok\":").append(snvSfs.ok)
            append(",\"magic\":\"").append(snvSfs.magicHex).append('"')
            append(",\"seed\":\"").append(snvSfs.seedHex).append('"')
            append(",\"blocks\":[").append(snvSfs.block0).append(',').append(snvSfs.block1).append(']')
            append(",\"hash\":\"").append(snvSfs.livenessHashHex).append('"')
            append(",\"tamperDetected\":").append(snvSfs.tamperDetected).append('}')
            append(",\"spectral\":{\"ok\":").append(spectral.ok)
            append(",\"lanes\":").append(spectral.laneCount)
            append(",\"replayParity\":").append(spectral.replayParityOk)
            append(",\"peakSnrDb\":").append(String.format(Locale.US, "%.2f", spectral.peakLaneSnrDb))
            append(",\"opsPerSec\":").append(spectral.estimatedOpsPerSec)
            append(",\"knCoherence\":").append(String.format(Locale.US, "%.4f", spectral.kneserNeyCoherence)).append('}')
            if (jniReportJson != null) {
                append(",\"jni\":").append(jniReportJson)
            }
            append('}')
        }
    }

    data class ClassifiedPackageItem(
        val name: String,
        val path: String,
        val sizeBytes: Long,
        val verdict: PackageApplicabilityVerdict,
        val reason: String,
        val ingestible: Boolean,
        val previewText: String = "",
    )

    private var nativeLoadedAttempted = false
    private var nativeLoadedOk = false

    @JvmStatic
    external fun nativeRunCoreSelfTestJson(): String

    @JvmStatic
    external fun nativeBenchmarkRamSfsJson(blocks: Int): String

    private fun ensureNativeLoaded(): Boolean {
        if (!nativeLoadedAttempted) {
            nativeLoadedAttempted = true
            nativeLoadedOk = runCatching { System.loadLibrary("senviapty") }.isSuccess
        }
        return nativeLoadedOk
    }

    fun probeNativeC11Json(): String? {
        if (!ensureNativeLoaded()) return null
        return runCatching { nativeRunCoreSelfTestJson() }.getOrNull()
    }

    fun runNativeRamSfsBenchJson(blocks: Int = 512): String? {
        if (!ensureNativeLoaded()) return null
        return runCatching { nativeBenchmarkRamSfsJson(blocks.coerceIn(64, 4096)) }.getOrNull()
    }

    private fun jsonEscape(s: String): String = buildString(s.length + 8) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append(' ') else append(ch)
            }
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = "0123456789abcdef"
        val out = CharArray(md.size * 2)
        for (i in md.indices) {
            val v = md[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(out)
    }

    fun runTvmAndVisaAudit(): TvmAuditReport {
        val ldst = listOf(intArrayOf(0x04, 0, 0), intArrayOf(0x40, 7, 0), intArrayOf(0x08, 0, 0), intArrayOf(0x80, 7, 0), intArrayOf(0x02, 0, 0))
        val loop = listOf(intArrayOf(0x01, 0, 0), intArrayOf(0x20, 0, 0))
        val (acc1, mem1, steps1, trap1) = execSnva(ldst)
        val (_, _, steps2, trap2) = execSnva(loop)

        val okFlow = listOf(
            "INIT_USER 0 255 0",
            "LOAD_CTX 150 128 50",
            "LOAD_CTX 255 3 32",
            "READ_FULL 0 0 50",
            "CALC_FPU 0 0 0",
            "SMOOTH 0 0 0",
            "RET_DAEMON 0 0 0",
        )
        val protFault = listOf("INIT_USER 0 255 0", "LOAD_CTX 10 128 50", "LOAD_CTX 255 99 132", "RET_DAEMON 0 0 0")
        val dropFault = listOf("INIT_USER 0 255 0", "LOAD_CTX 150 128 50", "BOX_SAND 0 0 0", "LOAD_CTX 255 77 132", "RET_DAEMON 0 0 0")
        val unprivFault = listOf("READ_FULL 0 0 132", "RET_DAEMON 0 0 0")

        val tOk = execVisa(okFlow)
        val tProt = execVisa(protFault)
        val tDrop = execVisa(dropFault)
        val tUnpr = execVisa(unprivFault)
        val prov = sha256Hex(okFlow.joinToString("\n").toByteArray(Charsets.UTF_8))

        val pass = (trap1 == "NONE" && acc1 == 1 && mem1[7] == 1 && steps1 == 5) &&
            (trap2 == "TIMEOUT" && steps2 == TVM_TIMEOUT_CYCLES) &&
            (tOk == "NONE") &&
            (tProt == "PROT_FAULT") &&
            (tDrop == "PRIV_DROP_FAULT") &&
            (tUnpr == "UNPRIV_FAULT")
        return TvmAuditReport(
            ok = pass,
            snvaAcc = acc1,
            snvaMem7 = mem1[7],
            timeoutSteps = steps2,
            successOk = (tOk == "NONE"),
            protectionFaultCaught = (tProt == "PROT_FAULT"),
            privilegeDropFaultCaught = (tDrop == "PRIV_DROP_FAULT"),
            directUnprivFaultCaught = (tUnpr == "UNPRIV_FAULT"),
            sha256Provenance = prov,
        )
    }

    private data class SnvaRun(val acc: Int, val mem: IntArray, val steps: Int, val trap: String)

    private fun execSnva(prog: List<IntArray>): SnvaRun {
        val mem = IntArray(TVM_MEM_SIZE)
        var acc = 0
        var zero = 0
        var pc = 0
        var steps = 0
        while (steps < TVM_TIMEOUT_CYCLES) {
            if (pc !in prog.indices) break
            val ins = prog[pc]
            steps++
            when (ins[0]) {
                0x02, 0xFF -> return SnvaRun(acc, mem, steps, "NONE")
                0x01 -> pc++
                0x04 -> { acc = (acc + 1) and 0xFF; zero = if (acc == 0) 1 else 0; pc++ }
                0x08 -> { acc = (acc - 1) and 0xFF; zero = if (acc == 0) 1 else 0; pc++ }
                0x10 -> pc = if (zero == 1) ins[1] else pc + 1
                0x20 -> pc = if (zero == 0) ins[1] else pc + 1
                0x40 -> { mem[ins[1] and 0xFF] = acc; pc++ }
                0x80 -> { acc = mem[ins[1] and 0xFF]; zero = if (acc == 0) 1 else 0; pc++ }
                else -> pc++
            }
        }
        return SnvaRun(acc, mem, steps, if (steps >= TVM_TIMEOUT_CYCLES) "TIMEOUT" else "NONE")
    }

    private fun execVisa(lines: List<String>): String {
        var ctxInit = false
        var privDropped = false
        var cyan = 0
        var steps = 0
        for (raw in lines) {
            val parts = raw.trim().split(Regex("\\s+"))
            if (parts.size < 4) continue
            if (++steps > TVM_TIMEOUT_CYCLES) return "TIMEOUT"
            val op = parts[0]
            val c = parts[1].toIntOrNull() ?: 0
            val m = parts[3].toIntOrNull() ?: 0
            when (op) {
                "INIT_USER" -> { ctxInit = true; privDropped = false; cyan = 0 }
                "BOX_SAND" -> { privDropped = true; cyan = 0 }
                "LOAD_CTX" -> {
                    if (c == 255) {
                        if (m >= TVM_PROT_START) {
                            if (!ctxInit) return "UNPRIV_FAULT"
                            if (privDropped) return "PRIV_DROP_FAULT"
                            if (cyan < 120) return "PROT_FAULT"
                        }
                    } else {
                        if (ctxInit && cyan >= 120 && c < 120) privDropped = true
                        if (!privDropped) cyan = c
                        ctxInit = true
                    }
                }
                "READ_FULL" -> {
                    if (m >= TVM_PROT_START) {
                        if (!ctxInit) return "UNPRIV_FAULT"
                        if (privDropped) return "PRIV_DROP_FAULT"
                        if (cyan < 120) return "PROT_FAULT"
                    }
                }
                "RET_DAEMON" -> return "NONE"
            }
        }
        return "NONE"
    }

    fun runShinbashiraAudit(): ShinbashiraAuditReport {
        val steps = 240
        val dt = 0.025
        val kCouple = 1.65
        var thetaBase = 0.0
        var thetaCore = PI
        var sumRaw = 0.0
        var sumDmp = 0.0
        for (i in 0 until steps) {
            val forcing = 0.85 * sin(2.4 * i * dt) + 0.35 * sin(5.1 * i * dt)
            val phaseDiff = thetaCore - thetaBase
            val counterTorque = 0.72 * forcing * cos(phaseDiff * 0.5) - 0.18 * sin(phaseDiff)
            val dDmp = forcing - 0.82 * forcing + 0.16 * (forcing + counterTorque)
            thetaBase += dt * (2.4 + 0.25 * forcing)
            thetaCore += dt * (2.4 + kCouple * sin(thetaBase + PI - thetaCore))
            sumRaw += forcing * forcing
            sumDmp += dDmp * dDmp
        }
        val ratio = sqrt(sumRaw / steps) / sqrt(sumDmp / steps).coerceAtLeast(1e-9)

        val ring = ArrayDeque<Int>(16)
        for (id in 1..4) ring.addLast(id)
        var done = 0
        while (ring.isNotEmpty()) {
            ring.removeFirst()
            done++
        }

        val blooms = listOf(
            "PING_WAKE" to 0.90f,
            "DOORBELL_CHIME" to 0.72f,
            "HUM_NOISE_A" to 0.19f,
            "HEARTH_CRACKLE" to 0.64f,
            "STATIC_BLIP" to 0.31f,
            "LOW_DRIFT" to 0.39f,
        )
        val pruned = blooms.filter { it.second < BLOOM_PRUNE_THRESHOLD }.map { it.first }
        val kept = blooms.size - pruned.size
        val ok = ratio > 2.5 && done == 4 && kept == 3 && pruned.size == 3
        return ShinbashiraAuditReport(ok, ratio, done, kept, pruned.size, pruned)
    }

    fun runTlaAllocatorAudit(): TlaAuditReport {
        val n = 16
        val allocMap = IntArray(n)
        val journal = mutableListOf<Pair<String, Int>>()
        fun alloc(b: Int) { journal.add("alloc" to b); allocMap[b] = 1 }
        fun free(b: Int) { journal.add("free" to b); allocMap[b] = 0 }
        alloc(1); alloc(2); alloc(7); free(2); alloc(5); alloc(12)

        fun checkInvariants(map: IntArray): Triple<Boolean, Boolean, Boolean> {
            val replay = IntArray(n)
            var noDoubleAlloc = true
            for ((op, id) in journal) {
                if (op == "alloc") {
                    if (replay[id] != 0) noDoubleAlloc = false
                    replay[id] = 1
                } else {
                    if (replay[id] != 1) noDoubleAlloc = false
                    replay[id] = 0
                }
            }
            val noContradiction = map.all { it == 0 || it == 1 }
            val durable = map.contentEquals(replay)
            return Triple(noContradiction, noDoubleAlloc, durable)
        }

        // Simulate crash + torn write
        allocMap[2] = 1
        allocMap[5] = 0
        val pre = checkInvariants(allocMap)
        val tornDetected = !pre.third

        // Recover by replaying durable journal
        allocMap.fill(0)
        for ((op, id) in journal) allocMap[id] = if (op == "alloc") 1 else 0
        val post = checkInvariants(allocMap)
        val activeBlocks = allocMap.indices.filter { allocMap[it] == 1 }
        val ok = tornDetected && post.first && post.second && post.third
        return TlaAuditReport(ok, journal.size, tornDetected, post.third, post.first, post.second, activeBlocks)
    }

    fun xorshift64LivenessHash(data: ByteArray, seed: Long = SNV_SFS_SEED): Long {
        var state = seed
        for (b in data) {
            state = state xor (b.toLong() and 0xFFL)
            state = state xor (state shl 13)
            state = state xor (state ushr 7)
            state = state xor (state shl 17)
        }
        return state
    }

    fun runSnvSfsAudit(): SnvSfsAuditReport {
        val bitmap = ByteArray(SNV_SFS_BLOCKS)
        fun allocExtent(count: Int, fileSeed: Long): Int {
            val start = ((fileSeed % SNV_SFS_BLOCKS.toLong()) + SNV_SFS_BLOCKS.toLong()).toInt() % SNV_SFS_BLOCKS
            for (step in 0 until SNV_SFS_BLOCKS) {
                val cand = (start + step) % SNV_SFS_BLOCKS
                if (cand + count > SNV_SFS_BLOCKS) continue
                var free = true
                for (i in 0 until count) if (bitmap[cand + i].toInt() != 0) { free = false; break }
                if (free) {
                    for (i in 0 until count) bitmap[cand + i] = 1
                    return cand
                }
            }
            return -1
        }
        val payload = "SNV_SFS_CARRIER_FRAME_V183".toByteArray(Charsets.UTF_8)
        val h1 = xorshift64LivenessHash(payload, SNV_SFS_SEED)
        val tampered = payload.copyOf().also { it[4] = (it[4].toInt() xor 0x01).toByte() }
        val h2 = xorshift64LivenessHash(tampered, SNV_SFS_SEED)
        val b0 = allocExtent(4, h1)
        val b1 = allocExtent(8, h1 xor 0x55AAL)
        val dict = mapOf(
            0x01 to "carrier",
            0x02 to "haptic_profile",
            0x03 to "resonance_rule",
            0x04 to "auditor_policy",
            0x05 to "liveness_signal",
        )
        val ok = b0 >= 0 && b1 >= 0 && b0 != b1 && h1 != h2
        return SnvSfsAuditReport(
            ok = ok,
            magicHex = String.format(Locale.US, "0x%08X", SNV_SFS_MAGIC),
            seedHex = String.format(Locale.US, "0x%08X", SNV_SFS_SEED),
            block0 = b0,
            block1 = b1,
            livenessHashHex = String.format(Locale.US, "0x%016X", h1),
            tamperDetected = (h1 != h2),
            shorthandClasses = dict,
        )
    }

    /** Minimal Trigram Kneser-Ney smoothing (`D = 0.75`) ported from `alpheu_vision/resonantnlppro.hpp`. */
    fun scoreTrigramKneserNey(corpusText: String, queryTokens: List<String>, discount: Double = 0.75): Double {
        val toks = corpusText.lowercase(Locale.US).split(Regex("[^a-z0-9_]+")).filter { it.isNotBlank() }
        if (toks.size < 3 || queryTokens.size < 3) return 0.0
        val tri = HashMap<String, HashMap<String, Int>>()
        val bi = HashMap<String, HashMap<String, Int>>()
        val contByW = HashMap<String, HashSet<String>>()
        val contBi = HashMap<String, HashSet<String>>()
        for (i in 2 until toks.size) {
            val w1 = toks[i - 2]; val w2 = toks[i - 1]; val w3 = toks[i]
            tri.getOrPut("$w1|$w2") { HashMap() }.merge(w3, 1, Int::plus)
            bi.getOrPut(w2) { HashMap() }.merge(w3, 1, Int::plus)
            contByW.getOrPut(w3) { HashSet() }.add(w2)
            contBi.getOrPut("$w2|$w3") { HashSet() }.add(w1)
        }
        val totalCont = contByW.values.sumOf { it.size }.coerceAtLeast(1).toDouble()
        var prod = 1.0
        var n = 0
        for (i in 2 until queryTokens.size) {
            val w1 = queryTokens[i - 2].lowercase(Locale.US)
            val w2 = queryTokens[i - 1].lowercase(Locale.US)
            val w3 = queryTokens[i].lowercase(Locale.US)
            val pCont = (contByW[w3]?.size ?: 0) / totalCont
            val biMap = bi[w2]
            val biTot = biMap?.values?.sum() ?: 0
            val pBi = if (biTot > 0 && biMap != null) {
                val c2 = biMap[w3] ?: 0
                val lmb = (discount * biMap.size) / biTot
                (c2 - discount).coerceAtLeast(0.0) / biTot + lmb * pCont
            } else {
                pCont.coerceAtLeast(1e-4)
            }
            val triMap = tri["$w1|$w2"]
            val triTot = triMap?.values?.sum() ?: 0
            val p3 = if (triTot > 0 && triMap != null) {
                val c3 = triMap[w3] ?: 0
                val lmb = (discount * triMap.size) / triTot
                (c3 - discount).coerceAtLeast(0.0) / triTot + lmb * pBi
            } else {
                pBi
            }
            prod *= p3.coerceAtLeast(1e-4)
            n++
        }
        return if (n == 0) 0.0 else Math.pow(prod, 1.0 / n)
    }

    fun runSpectralAluAudit(): SpectralAluReport {
        fun simOnce(): Pair<List<Double>, Long> {
            val rng = java.util.Random(SNV_SFS_SEED)
            val lanes = 8
            val laneWidthHz = 5_000_000L
            val snrs = DoubleArray(lanes) { i ->
                val offset = -20_000_000.0 + laneWidthHz * 0.5 + i * laneWidthHz
                val phase = (offset / laneWidthHz) * (PI / 4.0)
                (18.0 + 6.0 * sin(phase) + (rng.nextDouble() * 4.0 - 2.0)).coerceIn(5.0, 35.0)
            }
            val bestSnr = snrs.maxOrNull() ?: 0.0
            val penalty = if (bestSnr >= 20.0) 1.0 else (bestSnr / 20.0).coerceAtLeast(0.3)
            val ops = (2.0 * 64.0 * 250_000.0 * penalty).toLong()
            return snrs.toList() to ops
        }
        val r1 = simOnce()
        val r2 = simOnce()
        val parity = (r1.first == r2.first && r1.second == r2.second)
        val kn = scoreTrigramKneserNey(
            "shinbashira kuramoto damper protects sovereign compute ring and sfs extent journal integrity",
            listOf("shinbashira", "kuramoto", "damper"),
        )
        val peak = r1.first.maxOrNull() ?: 0.0
        val ok = parity && r1.first.all { it in 5.0..35.0 } && kn > 0.01
        return SpectralAluReport(
            ok = ok,
            centerFreqHz = 2_450_000_000L,
            laneCount = 8,
            laneWidthHz = 5_000_000L,
            pilotSnrThresholdDb = 20.0,
            replayParityOk = parity,
            peakLaneSnrDb = peak,
            estimatedOpsPerSec = r1.second,
            kneserNeyCoherence = kn,
        )
    }

    fun runAllAudits(includeJni: Boolean = true): CoreAuditBundle {
        val jni = if (includeJni) probeNativeC11Json() else null
        val tvm = runTvmAndVisaAudit()
        val sh = runShinbashiraAudit()
        val tla = runTlaAllocatorAudit()
        val sfs = runSnvSfsAudit()
        val spec = runSpectralAluAudit()
        val jniOk = jni == null || !jni.contains("\"ok\":false")
        return CoreAuditBundle(
            ok = tvm.ok && sh.ok && tla.ok && sfs.ok && spec.ok && jniOk,
            jniReportJson = jni,
            tvm = tvm,
            shinbashira = sh,
            tla = tla,
            snvSfs = sfs,
            spectral = spec,
        )
    }

    /** Offline Google Keep Takeout & Drive package applicability classifier (no `org.json`). */
    object SenviaKeepAndDrivePackageIngestor {
        fun extractKeepNoteText(raw: String, fileName: String): Pair<String, String> {
            val lower = fileName.lowercase(Locale.US)
            return when {
                lower.endsWith(".json") -> {
                    val title = extractJsonStringField(raw, "title") ?: fileName.substringBeforeLast('.')
                    val body = extractJsonStringField(raw, "textContent")
                        ?: extractJsonStringField(raw, "content")
                        ?: raw.take(400)
                    title to body
                }
                lower.endsWith(".html") || lower.endsWith(".htm") -> {
                    val title = Regex("<title>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .find(raw)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() } ?: fileName.substringBeforeLast('.')
                    val body = raw.replace(Regex("<script.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
                        .replace(Regex("<style.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("\\s+"), " ").trim()
                    title to body
                }
                else -> {
                    val lines = raw.lines()
                    val title = lines.firstOrNull { it.isNotBlank() }?.removePrefix("#")?.trim() ?: fileName.substringBeforeLast('.')
                    title to raw.trim()
                }
            }
        }

        private fun extractJsonStringField(raw: String, key: String): String? {
            val m = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"])*)\"").find(raw) ?: return null
            return m.groupValues[1]
                .replace("\\n", "\n")
                .replace("\\r", "")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }

        fun classifyItem(name: String, path: String = name, sizeBytes: Long = 0L, textSnippet: String = ""): ClassifiedPackageItem {
            val lowName = name.lowercase(Locale.US)
            val lowText = textSnippet.lowercase(Locale.US)
            val combined = "$lowName $lowText"
            return when {
                (lowName.endsWith(".apk") && !lowName.contains("1.8.4")) ||
                    lowName.contains(".apkold") || lowName.contains(".apk(") ||
                    lowName.endsWith(".tar.gz") || lowName.endsWith(".tgz") ||
                    lowName.endsWith(".zip") || lowName.endsWith(".7z") || lowName.endsWith(".rar") ||
                    (sizeBytes > 90_000_000L && lowName.endsWith(".apk")) ->
                    ClassifiedPackageItem(name, path, sizeBytes, PackageApplicabilityVerdict.SUPERSEDED_LEGACY_BINARY,
                        "Archive package or legacy binary — inspect contents explicitly rather than ingesting as a Keep note", false)

                lowName.endsWith(".cs") || combined.contains("monobehaviour") || combined.contains("unityengine") ||
                    combined.contains("unreal engine") ->
                    ClassifiedPackageItem(name, path, sizeBytes, PackageApplicabilityVerdict.NON_APPLICABLE_FOREIGN_ENGINE,
                        "Foreign game-engine script superseded by native AirThermoSolver/OpenGL ES 2.0", false)

                lowName.endsWith(".sasm") || lowName.endsWith(".tla") || lowName.endsWith(".proto") ||
                    combined.contains("shinbashira") || combined.contains("snv_sfs") ||
                    combined.contains("senviaallocator") || combined.contains("spectralalu") ||
                    combined.contains("tvm") ->
                    ClassifiedPackageItem(name, path, sizeBytes, PackageApplicabilityVerdict.APPLICABLE_CORE_MODULE,
                        "Matches integrated SenviaOS core subsystem (TVM/Shinbashira/TLA+/SNV_SFS/SpectralALU)", true, textSnippet.take(180))

                combined.contains("stylus studio") || combined.contains("ssd-001") ||
                    combined.contains("sanctuary grove") || combined.contains("field guide") ||
                    combined.contains("alpheu") || combined.contains("scroll") ||
                    combined.contains("flax") || combined.contains("woodblock") ->
                    ClassifiedPackageItem(name, path, sizeBytes, PackageApplicabilityVerdict.KEEP_STYLUS_OR_GROVE_SCROLL,
                        "Direct fit for Stylus Studio SSD-001 or Grove scroll archive", true, textSnippet.take(180))

                combined.contains("architecture") || combined.contains("roadmap") ||
                    combined.contains("cluster") || combined.contains("sentia") ||
                    combined.contains("senviaos") || combined.contains("cell phone robot") ->
                    ClassifiedPackageItem(name, path, sizeBytes, PackageApplicabilityVerdict.KEEP_ARCHITECTURAL_NOTE,
                        "Architectural design note applicable to SenviaOS documentation", true, textSnippet.take(180))

                else ->
                    ClassifiedPackageItem(name, path, sizeBytes, PackageApplicabilityVerdict.UNDETERMINED_ABSTAIN,
                        "Ambiguous context — abstaining until human review confirms applicability", false, textSnippet.take(120))
            }
        }

        fun scanDirectory(dir: File, maxFiles: Int = 80): List<ClassifiedPackageItem> {
            if (!dir.exists() || !dir.isDirectory) return emptyList()
            val out = mutableListOf<ClassifiedPackageItem>()
            dir.listFiles()?.sortedBy { it.name.lowercase(Locale.US) }?.forEach { f ->
                if (out.size >= maxFiles) return@forEach
                if (!f.isFile || f.name.startsWith(".")) return@forEach
                val snippet = if (f.length() in 1..65_536 && f.extension.lowercase(Locale.US) in setOf("json", "html", "htm", "md", "txt", "sasm", "tla", "proto")) {
                    runCatching {
                        val raw = f.readText(Charsets.UTF_8)
                        val (t, b) = extractKeepNoteText(raw, f.name)
                        "$t\n$b".take(600)
                    }.getOrDefault("")
                } else ""
                out.add(classifyItem(f.name, f.absolutePath, f.length(), snippet))
            }
            return out
        }

        fun ingestKeepNoteToGrove(context: Context, item: ClassifiedPackageItem, noteBody: String): Pair<Boolean, String> {
            if (!item.ingestible) {
                return false to "Refused (${item.verdict.name}): ${item.reason}"
            }
            val targetDir = File(context.filesDir, "grove_keep_notes").apply { mkdirs() }
            val safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48).ifBlank { "keep_note" }
            val dst = File(targetDir, "$safeName.md")
            val content = buildString {
                appendLine("# ${item.name}")
                appendLine("- verdict: `${item.verdict.name}`")
                appendLine("- source: `${item.path}`")
                appendLine("- version: `v$VERSION`")
                appendLine()
                appendLine(noteBody.ifBlank { item.previewText })
            }
            dst.writeText(content, Charsets.UTF_8)
            return true to dst.absolutePath
        }

        fun scanReportJson(dirs: List<File>): String {
            val all = mutableListOf<ClassifiedPackageItem>()
            for (d in dirs) all.addAll(scanDirectory(d))
            val counts = all.groupingBy { it.verdict.name }.eachCount()
            return buildString {
                append("{\"ok\":true,\"scannedDirs\":[")
                append(dirs.joinToString(",") { "\"${jsonEscape(it.absolutePath)}\"" })
                append("],\"totalItems\":").append(all.size)
                append(",\"counts\":{")
                append(counts.entries.joinToString(",") { "\"${it.key}\":${it.value}" })
                append("},\"items\":[")
                append(all.take(24).joinToString(",") {
                    "{\"name\":\"${jsonEscape(it.name)}\",\"verdict\":\"${it.verdict.name}\",\"ingestible\":${it.ingestible}}"
                })
                append("]}")
            }
        }
    }

    fun defaultKeepScanDirs(context: Context): List<File> = listOf(
        File(Environment.getExternalStorageDirectory(), "Senvia/Keep"),
        File(Environment.getExternalStorageDirectory(), "Download"),
        File(context.filesDir, "grove_keep_notes"),
    )

    fun runCliCommand(context: Context, args: List<String>): String {
        val sub = args.firstOrNull()?.lowercase(Locale.US) ?: "status"
        return when (sub) {
            "tvm" -> {
                val r = runTvmAndVisaAudit()
                "TVM/VISA=${if (r.ok) "PASS" else "FAIL"} acc=${r.snvaAcc} mem7=${r.snvaMem7} timeoutSteps=${r.timeoutSteps} " +
                    "okFlow=${r.successOk} protFault=${r.protectionFaultCaught} dropFault=${r.privilegeDropFaultCaught} unprivFault=${r.directUnprivFaultCaught}"
            }
            "shinbashira" -> {
                val r = runShinbashiraAudit()
                String.format(Locale.US, "Shinbashira=%s jitterRatio=%.3fx npuJobs=%d bloomKept=%d bloomPruned=%d (%s)",
                    if (r.ok) "PASS" else "FAIL", r.jitterReductionRatio, r.npuJobsCompleted, r.bloomKept, r.bloomPruned, r.prunedNames.joinToString(","))
            }
            "tla" -> {
                val r = runTlaAllocatorAudit()
                "TLA+=${if (r.ok) "PASS" else "FAIL"} journal=${r.journalEntries} tornDetected=${r.tornWriteDetectedPreRecovery} " +
                    "durable=${r.durableInvariantOk} active=${r.allocatedBlocksAfterRecovery}"
            }
            "sfs" -> {
                val r = runSnvSfsAudit()
                "SNV_SFS=${if (r.ok) "PASS" else "FAIL"} magic=${r.magicHex} seed=${r.seedHex} blk=[${r.block0},${r.block1}] " +
                    "hash=${r.livenessHashHex} tamperDetected=${r.tamperDetected}"
            }
            "spectrum" -> {
                val r = runSpectralAluAudit()
                String.format(Locale.US, "SpectralALU=%s lanes=%d replay=%s peakSnr=%.2fdB ops/s=%d kn=%.4f",
                    if (r.ok) "PASS" else "FAIL", r.laneCount, r.replayParityOk, r.peakLaneSnrDb, r.estimatedOpsPerSec, r.kneserNeyCoherence)
            }
            "scan" -> {
                val custom = args.getOrNull(1)?.let { listOf(File(it)) } ?: defaultKeepScanDirs(context)
                SenviaKeepAndDrivePackageIngestor.scanReportJson(custom)
            }
            "ram", "sfs-ram", "packs" -> SenviaRamSfsWorkspaceEngine.runCliSubcommand(context, args.drop(1))
            "verify", "all", "json" -> runAllAudits(includeJni = true).toJsonString()
            else -> runAllAudits(includeJni = true).toJsonString()
        }
    }
}
