package com.senvia.workspace.grove

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.audio.SentiaPixelRenderer
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.glyphstream.FeatureCandidate
import com.senvia.workspace.glyphstream.FeatureGroundingState
import com.senvia.workspace.glyphstream.FeatureSnapshot
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamFeature
import com.senvia.workspace.glyphstream.ScalarObservation
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shunya - Eka - Phi - Pi Quadrivium Shared Computational Growth Service for SenviaOS.
 *
 * Design principle:
 *  - SHUNYA (0): Establish bounded field & clear prior state
 *  - EKA    (1): Establish root unit identity & deterministic seed lineage
 *  - PHI    (φ): Govern proportional geometric scaling & branching budget
 *  - PI     (π): Govern angular, phyllotactic, or cyclic phase evolution
 *
 * Safety & Epistemic Boundary:
 *  - Grove's physics solvers remain authoritative for physical simulation behavior.
 *  - Every snapshot passes an explicit Integrity Gate (bounds, finiteness, acyclicity,
 *    proportional resource conservation) and carries a deterministic SHA-256 identity digest.
 *  - Generated structures carry explicit provenance `MATHEMATICAL_GENERATION_UNOBSERVED` and
 *    never claim to be physically observed reality.
 */
enum class QuadriviumPhase(val symbol: String, val roleLabel: String) {
    SHUNYA("0", "Initialize"),
    EKA("1", "Seed"),
    PHI("φ", "Grow"),
    PI("π", "Orient");

    fun next(): QuadriviumPhase = values()[(ordinal + 1) % values().size]
}

/**
 * Biological & geometric hierarchy scale bands across the 12-level Shunya-Eka-Phi-Pi Quadrivium engine.
 */
enum class QuadriviumScaleBand(val label: String) {
    TRUNK_AND_SCAFFOLD("Trunk & Scaffold Boughs (L1–3)"),
    LIMBS_AND_CROWN("Secondary & Tertiary Limbs (L4–6)"),
    TWIGS_AND_SHOOTS("Twigs & Extension Shoots (L7–9)"),
    SPURS_AND_FASCICLES("Terminal Spurs & Needle Fascicles (L10–11)"),
    BUDS_AND_PRIMORDIA("Micro-Bud Scales & Phyllotactic Primordia (L12)");

    companion object {
        fun forDepth(depth: Int): QuadriviumScaleBand = when {
            depth <= 3 -> TRUNK_AND_SCAFFOLD
            depth <= 6 -> LIMBS_AND_CROWN
            depth <= 9 -> TWIGS_AND_SHOOTS
            depth <= 11 -> SPURS_AND_FASCICLES
            else -> BUDS_AND_PRIMORDIA
        }
    }
}

data class QuadriviumSpec(
    val seed: Long = 16180339L,
    val maxDepth: Int = 5,
    val maxNodes: Int = 4096,
    val scaleRatio: Double = 0.61803398875,
    val angleRad: Double = Math.toRadians(32.0),
    val dtSec: Double = 1.0 / 30.0,
    val angularPhaseRad: Double = 0.0,
    val trunkLengthM: Double = 1.0,
    val spatial3D: Boolean = true,
) {
    companion object {
        const val MAX_DEPTH_LEVELS: Int = 12
        const val MAX_NODE_BUDGET: Int = 8192
    }

    fun normalized(): QuadriviumSpec = this.copy(
        maxDepth = maxDepth.coerceIn(1, MAX_DEPTH_LEVELS),
        maxNodes = maxNodes.coerceIn(2, MAX_NODE_BUDGET),
        scaleRatio = scaleRatio.coerceIn(0.35, 0.85),
        angleRad = angleRad.coerceIn(Math.toRadians(8.0), Math.toRadians(75.0)),
        dtSec = dtSec.coerceIn(1.0 / 120.0, 1.0),
        angularPhaseRad = angularPhaseRad.coerceIn(-PI, PI),
        trunkLengthM = trunkLengthM.coerceIn(0.15, 12.0),
    )

    fun toJson(): JSONObject = JSONObject()
        .put("seed", seed)
        .put("maxDepth", maxDepth)
        .put("maxNodes", maxNodes)
        .put("scaleRatio", scaleRatio)
        .put("angleDeg", Math.toDegrees(angleRad))
        .put("phaseDeg", Math.toDegrees(angularPhaseRad))
        .put("dtSec", dtSec)
        .put("trunkLengthM", trunkLengthM)
        .put("spatial3D", spatial3D)
        .put("scaleBand", QuadriviumScaleBand.forDepth(maxDepth).label)
}

data class QuadriviumNode(
    val id: Int,
    val parentId: Int,
    val depth: Int,
    val x: Double,
    val y: Double,
    val z: Double,
    val radius: Double,
    val phaseRad: Double,
)

data class QuadriviumEdge(
    val fromId: Int,
    val toId: Int,
    val depth: Int,
    val length: Double,
    val radius: Double,
)

data class QuadriviumIntegrityReport(
    val passed: Boolean,
    val boundedNodesOk: Boolean,
    val finiteCoordsOk: Boolean,
    val topologyAcyclicOk: Boolean,
    val conservationOk: Boolean,
    val sha256Digest: String,
    val totalLengthM: Double,
    val reasons: List<String>,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("passed", passed)
        .put("boundedNodesOk", boundedNodesOk)
        .put("finiteCoordsOk", finiteCoordsOk)
        .put("topologyAcyclicOk", topologyAcyclicOk)
        .put("conservationOk", conservationOk)
        .put("sha256Digest", sha256Digest)
        .put("totalLengthM", totalLengthM)
        .put("reasons", reasons.joinToString("; "))
}

data class QuadriviumSnapshot(
    val step: Long,
    val phase: QuadriviumPhase,
    val spec: QuadriviumSpec,
    val nodes: List<QuadriviumNode>,
    val edges: List<QuadriviumEdge>,
    val integrityPassed: Boolean,
    val integrity: QuadriviumIntegrityReport,
    val provenanceTag: String = "MATHEMATICAL_GENERATION_UNOBSERVED",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("step", step)
        .put("phase", phase.name)
        .put("phaseSymbol", phase.symbol)
        .put("nodeCount", nodes.size)
        .put("segmentCount", edges.size)
        .put("integrityPassed", integrityPassed)
        .put("sha256", integrity.sha256Digest)
        .put("provenance", provenanceTag)
        .put("spec", spec.toJson())
        .put("integrity", integrity.toJson())
}

interface QuadriviumEngine {
    fun initialize(spec: QuadriviumSpec)
    fun advance(): QuadriviumSnapshot
    fun reset()
}

/**
 * Phase A: Isolated, deterministic Quadrivium kernel with explicit Integrity Gate & SHA-256 ledger.
 */
class DeterministicQuadriviumEngine : QuadriviumEngine {

    private var activeSpec: QuadriviumSpec = QuadriviumSpec()
    private var stepCounter: Long = 0L
    private var currentPhase: QuadriviumPhase = QuadriviumPhase.SHUNYA
    private var lastSnapshot: QuadriviumSnapshot? = null

    override fun initialize(spec: QuadriviumSpec) {
        activeSpec = spec.normalized()
        stepCounter = 0L
        currentPhase = QuadriviumPhase.SHUNYA
        lastSnapshot = buildSnapshotForPhase(QuadriviumPhase.SHUNYA, activeSpec, 0L)
    }

    override fun advance(): QuadriviumSnapshot {
        stepCounter += 1L
        currentPhase = when (stepCounter) {
            1L -> QuadriviumPhase.EKA
            2L -> QuadriviumPhase.PHI
            else -> QuadriviumPhase.PI
        }
        val effectiveSpec = if (currentPhase == QuadriviumPhase.PI && stepCounter > 3L) {
            // Subtle cyclic phase evolution in PI phase
            activeSpec.copy(
                angularPhaseRad = activeSpec.angularPhaseRad + (stepCounter - 3L) * activeSpec.dtSec * 0.65,
            )
        } else {
            activeSpec
        }
        val snap = buildSnapshotForPhase(currentPhase, effectiveSpec, stepCounter)
        lastSnapshot = snap
        return snap
    }

    override fun reset() {
        initialize(activeSpec)
    }

    fun generateFullStructure(spec: QuadriviumSpec = activeSpec): QuadriviumSnapshot {
        activeSpec = spec.normalized()
        stepCounter = 3L
        currentPhase = QuadriviumPhase.PI
        val snap = buildSnapshotForPhase(QuadriviumPhase.PI, activeSpec, stepCounter)
        lastSnapshot = snap
        return snap
    }

    fun currentSnapshot(): QuadriviumSnapshot =
        lastSnapshot ?: generateFullStructure(activeSpec)

    private fun splitMix64(xIn: Long): Long {
        var z = xIn + (-7046029254386353131L)
        z = (z xor (z ushr 30)) * (-4658895280553007687L)
        z = (z xor (z ushr 27)) * (-7723592293110705685L)
        return z xor (z ushr 31)
    }

    private fun deterministicJitter01(seed: Long, nodeId: Int): Double {
        val h = splitMix64(seed xor (nodeId.toLong() * 0x9E3779B97F4A7C15UL.toLong()))
        return ((h ushr 11) and 0x1FFFFFL).toDouble() / 2097151.0
    }

    private fun buildSnapshotForPhase(
        phase: QuadriviumPhase,
        spec: QuadriviumSpec,
        step: Long,
    ): QuadriviumSnapshot {
        val nodes = ArrayList<QuadriviumNode>(min(spec.maxNodes, 256))
        val edges = ArrayList<QuadriviumEdge>(min(spec.maxNodes, 256))

        if (phase != QuadriviumPhase.SHUNYA) {
            // EKA: Root origin (node 0) + primary unit trunk (node 1)
            val baseRadius = (spec.trunkLengthM * 0.085).coerceIn(0.015, 0.35)
            nodes.add(QuadriviumNode(0, -1, 0, 0.0, 0.0, 0.0, baseRadius, spec.angularPhaseRad))
            val tilt0 = if (phase == QuadriviumPhase.PI) spec.angularPhaseRad * 0.35 else 0.0
            val tipX = sin(tilt0) * spec.trunkLengthM
            val tipY = cos(tilt0) * spec.trunkLengthM
            val tipZ = if (spec.spatial3D) sin(tilt0 * 0.65) * spec.trunkLengthM * 0.25 else 0.0
            val tLen0 = sqrt(tipX * tipX + tipY * tipY + tipZ * tipZ).coerceAtLeast(1e-6)
            val ux0 = tipX / tLen0
            val uy0 = tipY / tLen0
            val uz0 = tipZ / tLen0
            nodes.add(QuadriviumNode(1, 0, 1, tipX, tipY, tipZ, baseRadius * spec.scaleRatio, tilt0))
            edges.add(QuadriviumEdge(0, 1, 1, spec.trunkLengthM, baseRadius))

            if (phase == QuadriviumPhase.PHI || phase == QuadriviumPhase.PI) {
                // Adaptive 12-Level Growth Kernel:
                //  - Depths 1..8 (when full binary count <= maxNodes): classic breadth-first binary expansion (e.g. d=5 -> 31 segs)
                //  - Deep biological scales (Depths 9..12): Apical-Dominance + Da Vinci Vascular Priority Queue
                //    guarantees continuous leader progression all the way to level 12 (micro-bud primordia) while
                //    expanding the highest-vigor sunlit lateral boughs deterministically within spec.maxNodes!
                val goldenAzimuth = 2.399963229728653 // 137.5077 deg (2*pi / phi^2)
                class Tip(
                    val nodeId: Int,
                    val depth: Int,
                    val heading: Double,
                    val azim: Double,
                    val dirX: Double,
                    val dirY: Double,
                    val dirZ: Double,
                    val len: Double,
                    val rad: Double,
                    val isApicalLeader: Boolean,
                    val priority: Double,
                )

                val fullBinaryFits = spec.maxDepth <= 8 && ((1 shl spec.maxDepth) <= spec.maxNodes)
                val bfsQueue = if (fullBinaryFits) ArrayList<Tip>(min(spec.maxNodes, 256)) else null
                val pq = if (!fullBinaryFits) {
                    java.util.PriorityQueue<Tip>(min(spec.maxNodes, 512)) { a, b ->
                        // Prioritize apical leaders first so depth reaches all 21 levels cleanly, then vascular vigor!
                        val cmp = b.priority.compareTo(a.priority)
                        if (cmp != 0) cmp else a.nodeId.compareTo(b.nodeId)
                    }
                } else null

                val rootTip = Tip(1, 1, tilt0, spec.angularPhaseRad, ux0, uy0, uz0, spec.trunkLengthM, baseRadius * spec.scaleRatio, true, 1e9)
                bfsQueue?.add(rootTip)
                pq?.add(rootTip)
                var qHead = 0

                fun popNextTip(): Tip? {
                    if (bfsQueue != null) {
                        return if (qHead < bfsQueue.size) bfsQueue[qHead++] else null
                    }
                    return pq?.poll()
                }

                while (nodes.size < spec.maxNodes) {
                    val cur = popNextTip() ?: break
                    if (cur.depth >= spec.maxDepth) continue
                    val nextDepth = cur.depth + 1
                    val nextLen = (cur.len * spec.scaleRatio).coerceAtLeast(1e-5)
                    // Da Vinci / Murray vascular radius conservation (r_parent^2.3 = sum r_child^2.3)
                    val pNode = nodes[cur.nodeId]

                    // Orthonormal frame (t, b) perpendicular to parent 3D growth axis (cur.dirX, cur.dirY, cur.dirZ)
                    val refX = if (abs(cur.dirY) < 0.92) 0.0 else 1.0
                    val refY = if (abs(cur.dirY) < 0.92) 1.0 else 0.0
                    val rawTx = cur.dirY * 0.0 - cur.dirZ * refY
                    val rawTy = cur.dirZ * refX - cur.dirX * 0.0
                    val rawTz = cur.dirX * refY - cur.dirY * refX
                    val tNorm = sqrt(rawTx * rawTx + rawTy * rawTy + rawTz * rawTz).coerceAtLeast(1e-6)
                    val tx = rawTx / tNorm; val ty = rawTy / tNorm; val tz = rawTz / tNorm
                    val bx = cur.dirY * tz - cur.dirZ * ty
                    val by = cur.dirZ * tx - cur.dirX * tz
                    val bz = cur.dirX * ty - cur.dirY * tx

                    // At deep micro-scales (>9), apical shoots continue smoothly while minor shaded twigs self-prune
                    val branchCount = when {
                        fullBinaryFits -> 2
                        cur.depth >= 10 && !cur.isApicalLeader -> 1
                        nodes.size + 2 > spec.maxNodes -> 1
                        else -> 2
                    }

                    for (branchIdx in 0 until branchCount) {
                        if (nodes.size >= spec.maxNodes) break
                        val isLeaderChild = cur.isApicalLeader && (branchIdx == 0)
                        val share = if (branchCount == 1) 0.86 else if (isLeaderChild) 0.64 else 0.36
                        val nextRad = (cur.rad * share.pow(1.0 / 2.3)).coerceAtLeast(0.0005)
                        val sign = if (branchIdx == 0) -1.0 else 1.0
                        val phaseBias = if (phase == QuadriviumPhase.PI) spec.angularPhaseRad * 0.42 else 0.0
                        val jitter = (deterministicJitter01(spec.seed, nodes.size) - 0.5) * 0.045
                        val childHeading = cur.heading + sign * spec.angleRad + phaseBias + jitter
                        val childAzim = cur.azim + goldenAzimuth * nextDepth + branchIdx * PI + spec.angularPhaseRad * 0.55 + jitter

                        // Apical leader narrows fork angle gently at deep tiers so the growth axis stays organically coherent to L21
                        val angleAtten = if (!fullBinaryFits && isLeaderChild && nextDepth > 6) 0.58 else 1.0
                        val forkAng = ((spec.angleRad * angleAtten) + jitter).coerceIn(0.08, 1.35)
                        val cosA = cos(forkAng)
                        val sinA = sin(forkAng)
                        val cosAz = cos(childAzim)
                        val sinAz = sin(childAzim)

                        val ndxRaw = if (spec.spatial3D) {
                            cur.dirX * cosA + (tx * cosAz + bx * sinAz) * sinA
                        } else {
                            sin(childHeading)
                        }
                        val ndyRaw = if (spec.spatial3D) {
                            cur.dirY * cosA + (ty * cosAz + by * sinAz) * sinA + 0.10
                        } else {
                            cos(childHeading)
                        }
                        val ndzRaw = if (spec.spatial3D) {
                            cur.dirZ * cosA + (tz * cosAz + bz * sinAz) * sinA
                        } else {
                            0.0
                        }
                        val nLen = sqrt(ndxRaw * ndxRaw + ndyRaw * ndyRaw + ndzRaw * ndzRaw).coerceAtLeast(1e-6)
                        val ndx = ndxRaw / nLen
                        val ndy = ndyRaw / nLen
                        val ndz = ndzRaw / nLen

                        val newId = nodes.size
                        nodes.add(
                            QuadriviumNode(
                                id = newId,
                                parentId = cur.nodeId,
                                depth = nextDepth,
                                x = pNode.x + ndx * nextLen,
                                y = pNode.y + ndy * nextLen,
                                z = pNode.z + ndz * nextLen,
                                radius = nextRad,
                                phaseRad = childHeading,
                            ),
                        )
                        edges.add(QuadriviumEdge(cur.nodeId, newId, nextDepth, nextLen, nextRad))
                        if (nextDepth < spec.maxDepth) {
                            // Priority balances guaranteeing full L1..L21 apical reach + sunlit vascular cross-section
                            val vascularScore = nextRad.pow(2.3) * (1.0 + 0.40 * max(0.0, ndy)) * (1.0 + 0.12 * deterministicJitter01(spec.seed, newId * 17))
                            val apicalBonus = if (isLeaderChild) (1e6 - nextDepth * 100.0) else if (nextDepth <= 6) (1e4 - nextDepth * 50.0) else 0.0
                            val childTip = Tip(
                                nodeId = newId,
                                depth = nextDepth,
                                heading = childHeading,
                                azim = childAzim,
                                dirX = ndx,
                                dirY = ndy,
                                dirZ = ndz,
                                len = nextLen,
                                rad = nextRad,
                                isApicalLeader = isLeaderChild,
                                priority = apicalBonus + vascularScore,
                            )
                            bfsQueue?.add(childTip)
                            pq?.add(childTip)
                        }
                    }
                }
            }
        }

        val integrity = evaluateIntegrityGate(spec, nodes, edges)
        return QuadriviumSnapshot(
            step = step,
            phase = phase,
            spec = spec,
            nodes = nodes,
            edges = edges,
            integrityPassed = integrity.passed,
            integrity = integrity,
        )
    }

    private fun evaluateIntegrityGate(
        spec: QuadriviumSpec,
        nodes: List<QuadriviumNode>,
        edges: List<QuadriviumEdge>,
    ): QuadriviumIntegrityReport {
        val reasons = ArrayList<String>()
        val boundedOk = nodes.size <= spec.maxNodes && nodes.all { it.depth <= spec.maxDepth }
        if (!boundedOk) reasons.add("Node or depth budget exceeded")

        var finiteOk = true
        for (n in nodes) {
            if (!n.x.isFinite() || !n.y.isFinite() || !n.z.isFinite() || !n.radius.isFinite() || n.radius < 0.0) {
                finiteOk = false
                break
            }
        }
        if (!finiteOk) reasons.add("Non-finite coordinate or negative radius")

        // Strict DAG / tree parent ordering check (parentId < id for every non-root node)
        var acyclicOk = true
        for (e in edges) {
            if (e.fromId !in nodes.indices || e.toId !in nodes.indices || e.fromId >= e.toId) {
                acyclicOk = false
                break
            }
        }
        if (!acyclicOk) reasons.add("Topology cycle or out-of-range edge index")

        // Per-edge geometric scaling conservation check (overflow-safe across all 21 levels!)
        var totalLen = 0.0
        var perEdgeScaleOk = true
        for (e in edges) {
            totalLen += e.length
            val maxEdgeLen = max(1e-4, spec.trunkLengthM * spec.scaleRatio.pow((e.depth - 1).coerceAtLeast(0)) * 1.15)
            if (!e.length.isFinite() || e.length <= 0.0 || e.length > maxEdgeLen) {
                perEdgeScaleOk = false
            }
        }
        val expectedMaxLen = run {
            var acc = 0.0
            var term = spec.trunkLengthM
            for (d in 0 until spec.maxDepth) {
                acc += term
                term = (term * 2.0 * spec.scaleRatio).coerceAtMost(1e9)
            }
            acc * 1.05 + 1e-4
        }
        val conservationOk = perEdgeScaleOk && totalLen <= expectedMaxLen && totalLen.isFinite()
        if (!conservationOk) reasons.add("Length/energy conservation ceiling exceeded")

        val digest = computeSha256Identity(spec, nodes, edges)
        val passed = boundedOk && finiteOk && acyclicOk && conservationOk
        return QuadriviumIntegrityReport(
            passed = passed,
            boundedNodesOk = boundedOk,
            finiteCoordsOk = finiteOk,
            topologyAcyclicOk = acyclicOk,
            conservationOk = conservationOk,
            sha256Digest = digest,
            totalLengthM = totalLen,
            reasons = reasons,
        )
    }

    private fun computeSha256Identity(
        spec: QuadriviumSpec,
        nodes: List<QuadriviumNode>,
        edges: List<QuadriviumEdge>,
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        val header = String.format(
            Locale.US,
            "Q1:%d:%d:%.6f:%.6f:%.6f:%d:%d;",
            spec.seed,
            spec.maxDepth,
            spec.scaleRatio,
            spec.angleRad,
            spec.angularPhaseRad,
            nodes.size,
            edges.size,
        )
        md.update(header.toByteArray(Charsets.UTF_8))
        for (n in nodes) {
            val row = String.format(Locale.US, "%d,%d,%.4f,%.4f,%.4f;", n.id, n.parentId, n.x, n.y, n.z)
            md.update(row.toByteArray(Charsets.UTF_8))
        }
        val bytes = md.digest()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString().take(16)
    }
}

/**
 * Shared SenviaOS Quadrivium Growth Service orchestrating Phases A-E:
 *  - Phase A: Deterministic kernel & SHA-256 Integrity Gate
 *  - Phase B: Read-only Grove environmental proposal adapter (never mutates Grove directly)
 *  - Phase C: Multi-target renderers (Monochrome ASCII, 2x4 Unicode Braille, Wavefront .OBJ)
 *  - Phase D: Glyphstream provenance emission (`MATHEMATICAL_GENERATION_UNOBSERVED`)
 *  - Phase E: Controlled CAD/Object registration after Integrity + CAB-01 gates pass
 */
object SenviaQuadriviumService {

    val sharedEngine: DeterministicQuadriviumEngine = DeterministicQuadriviumEngine()

    @Volatile var latestSnapshot: QuadriviumSnapshot = sharedEngine.generateFullStructure(QuadriviumSpec())
        private set

    // Zero-GC pre-generated true-3D helical archetype pools for 60 FPS simulator loops (zero per-frame allocations!)
    private val cachedTree2DPool: Array<QuadriviumSnapshot> by lazy {
        val eng = DeterministicQuadriviumEngine()
        Array(8) { idx ->
            eng.generateFullStructure(
                QuadriviumSpec(
                    seed = 0x16180339L + idx * 7919L,
                    maxDepth = 4,
                    scaleRatio = 0.61803398875,
                    angleRad = Math.toRadians(31.0 + (idx % 4) * 2.5),
                    angularPhaseRad = Math.toRadians(idx * 22.5),
                    trunkLengthM = 1.0,
                    spatial3D = true,
                ),
            )
        }
    }

    private val cachedTree3DPool: Array<QuadriviumSnapshot> by lazy {
        val eng = DeterministicQuadriviumEngine()
        Array(6) { idx ->
            eng.generateFullStructure(
                QuadriviumSpec(
                    seed = 0x27182818L + idx * 9137L,
                    maxDepth = 4,
                    scaleRatio = 0.61803398875,
                    angleRad = Math.toRadians(30.0 + (idx % 3) * 4.0),
                    angularPhaseRad = Math.toRadians(idx * 24.0),
                    trunkLengthM = 1.0,
                    spatial3D = true,
                ),
            )
        }
    }

    private val cachedCoralYoungPool: Array<QuadriviumSnapshot> by lazy {
        val eng = DeterministicQuadriviumEngine()
        Array(8) { idx ->
            eng.generateFullStructure(
                QuadriviumSpec(
                    seed = 0xC0A100L + idx * 4211L,
                    maxDepth = 3,
                    scaleRatio = 0.64,
                    angleRad = Math.toRadians(33.0 + (idx % 3) * 3.0),
                    angularPhaseRad = Math.toRadians(idx * 27.0),
                    trunkLengthM = 1.0,
                    spatial3D = true,
                ),
            )
        }
    }

    private val cachedCoralMaturePool: Array<QuadriviumSnapshot> by lazy {
        val eng = DeterministicQuadriviumEngine()
        Array(8) { idx ->
            eng.generateFullStructure(
                QuadriviumSpec(
                    seed = 0xC0A188L + idx * 4211L,
                    maxDepth = 4,
                    scaleRatio = 0.64,
                    angleRad = Math.toRadians(34.0 + (idx % 3) * 3.0),
                    angularPhaseRad = Math.toRadians(idx * 27.0),
                    trunkLengthM = 1.0,
                    spatial3D = true,
                ),
            )
        }
    }

    private val cachedCoral3DPool: Array<QuadriviumSnapshot> by lazy {
        val eng = DeterministicQuadriviumEngine()
        Array(6) { idx ->
            eng.generateFullStructure(
                QuadriviumSpec(
                    seed = 0xC0A3D0L + idx * 5381L,
                    maxDepth = 4,
                    scaleRatio = 0.65,
                    angleRad = Math.toRadians(35.0 + (idx % 3) * 3.5),
                    angularPhaseRad = Math.toRadians(idx * 28.0),
                    trunkLengthM = 1.0,
                    spatial3D = true,
                ),
            )
        }
    }

    fun cachedTreeArchetype2D(variantSeed: Int): QuadriviumSnapshot =
        cachedTree2DPool[(variantSeed and 0x7FFFFFFF) % cachedTree2DPool.size]

    fun cachedTreeArchetype3D(variantSeed: Int): QuadriviumSnapshot =
        cachedTree3DPool[(variantSeed and 0x7FFFFFFF) % cachedTree3DPool.size]

    fun cachedCoralArchetype2D(variantSeed: Int, mature: Boolean): QuadriviumSnapshot {
        val pool = if (mature) cachedCoralMaturePool else cachedCoralYoungPool
        return pool[(variantSeed and 0x7FFFFFFF) % pool.size]
    }

    fun cachedCoralArchetype3D(variantSeed: Int): QuadriviumSnapshot =
        cachedCoral3DPool[(variantSeed and 0x7FFFFFFF) % cachedCoral3DPool.size]

    fun generate(spec: QuadriviumSpec): QuadriviumSnapshot {
        val snap = sharedEngine.generateFullStructure(spec)
        latestSnapshot = snap
        return snap
    }

    /**
     * Multi-LOD slice extractor: extracts a fast bounded sub-tree up to `maxLodDepth` from any
     * deep (up to 21-level) Quadrivium snapshot for 60 FPS Grove/Flight/Track/Reef rendering.
     */
    fun extractLodView(snapshot: QuadriviumSnapshot, maxLodDepth: Int): QuadriviumSnapshot {
        val cap = maxLodDepth.coerceIn(1, QuadriviumSpec.MAX_DEPTH_LEVELS)
        if (snapshot.spec.maxDepth <= cap) return snapshot
        val keptNodes = ArrayList<QuadriviumNode>()
        val idRemap = IntArray(snapshot.nodes.size) { -1 }
        for (n in snapshot.nodes) {
            if (n.depth <= cap) {
                val newIdx = keptNodes.size
                idRemap[n.id] = newIdx
                val newParent = if (n.parentId < 0) -1 else idRemap[n.parentId]
                keptNodes.add(n.copy(id = newIdx, parentId = newParent))
            }
        }
        val keptEdges = ArrayList<QuadriviumEdge>()
        for (e in snapshot.edges) {
            if (e.depth <= cap) {
                val f = idRemap[e.fromId]
                val t = idRemap[e.toId]
                if (f >= 0 && t >= 0) keptEdges.add(e.copy(fromId = f, toId = t))
            }
        }
        return snapshot.copy(
            spec = snapshot.spec.copy(maxDepth = cap),
            nodes = keptNodes,
            edges = keptEdges,
        )
    }

    /**
     * Phase B: Read-only Grove adapter — derives environmental growth proposal from Sanctuary climate
     * WITHOUT mutating existing Sanctuary trees or ecology.
     */
    fun proposeReadOnlyFromSanctuary(sim: SanctuaryGroveSimulation, baseDepth: Int = 9): QuadriviumSnapshot {
        val tempNorm = ((sim.solver.ambientTemperature - 5f) / 25f).coerceIn(0.1f, 1.0f)
        val windPhaseDeg = ((sim.solver.ambientWindX + sim.solver.avgSpeed) * 6.0f).coerceIn(-20f, 20f)
        val phiMod = (0.56 + 0.10 * tempNorm).coerceIn(0.45, 0.76)
        val spec = QuadriviumSpec(
            seed = (sim.solver.stepCount and 0xFFFFFFL) xor 0x1618033L,
            maxDepth = baseDepth.coerceIn(1, QuadriviumSpec.MAX_DEPTH_LEVELS),
            maxNodes = if (baseDepth > 10) 6144 else 2048,
            scaleRatio = phiMod,
            angleRad = Math.toRadians((28.0 + 10.0 * tempNorm)),
            angularPhaseRad = Math.toRadians(windPhaseDeg.toDouble()),
            spatial3D = true,
        )
        return generate(spec)
    }

    /**
     * Phase C1: Monochrome-default ASCII projection of a Quadrivium snapshot.
     */
    fun renderSnapshotToAscii(
        snapshot: QuadriviumSnapshot,
        cols: Int = 42,
        rows: Int = 18,
        yawRad: Float = 0f,
    ): List<String> {
        val w = cols.coerceIn(20, 72)
        val h = rows.coerceIn(10, 32)
        val grid = CharArray(w * h) { ' ' }
        if (snapshot.nodes.isEmpty()) return List(h) { r -> String(grid, r * w, w) }

        val cy = cos(yawRad.toDouble())
        val sy = sin(yawRad.toDouble())
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        val rx = DoubleArray(snapshot.nodes.size)
        val ry = DoubleArray(snapshot.nodes.size)
        for (i in snapshot.nodes.indices) {
            val n = snapshot.nodes[i]
            val px = n.x * cy + n.z * sy
            val py = n.y
            rx[i] = px; ry[i] = py
            if (px < minX) minX = px; if (px > maxX) maxX = px
            if (py < minY) minY = py; if (py > maxY) maxY = py
        }
        val spanX = max(0.25, maxX - minX)
        val spanY = max(0.25, maxY - minY)
        val midX = (minX + maxX) * 0.5
        val scaleX = (w - 4).toDouble() / spanX
        val scaleY = (h - 2).toDouble() / spanY
        val sc = min(scaleX * 0.52, scaleY)

        fun toScreenX(x: Double): Int = ((w * 0.5) + (x - midX) * sc * 1.90).roundToInt().coerceIn(0, w - 1)
        fun toScreenY(y: Double): Int = ((h - 2) - (y - minY) * sc).roundToInt().coerceIn(0, h - 1)

        for (e in snapshot.edges) {
            val x0 = toScreenX(rx[e.fromId]); val y0 = toScreenY(ry[e.fromId])
            val x1 = toScreenX(rx[e.toId]); val y1 = toScreenY(ry[e.toId])
            val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceIn(1, 96)
            val ch = when {
                e.depth <= 1 -> '#'
                e.depth == 2 -> '|'
                e.depth == 3 -> '+'
                e.depth == 4 -> '*'
                else -> '.'
            }
            for (s in 0..steps) {
                val t = s.toDouble() / steps.toDouble()
                val gx = (x0 + (x1 - x0) * t).roundToInt().coerceIn(0, w - 1)
                val gy = (y0 + (y1 - y0) * t).roundToInt().coerceIn(0, h - 1)
                grid[gy * w + gx] = ch
            }
        }
        return List(h) { r -> String(grid, r * w, w) }
    }

    /**
     * Phase C2: 2x4 Unicode Braille projection of a Quadrivium snapshot (monochrome default).
     */
    fun renderSnapshotToBraille(
        snapshot: QuadriviumSnapshot,
        pixelW: Int = 64,
        pixelH: Int = 32,
        yawRad: Float = 0f,
    ): Array<String> {
        val w = (pixelW.coerceIn(16, 128) / 2) * 2
        val h = (pixelH.coerceIn(16, 64) / 4) * 4
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        if (snapshot.nodes.isEmpty()) return SentiaPixelRenderer.exportPixelsToBraille(px, w, h, 80)

        val cy = cos(yawRad.toDouble())
        val sy = sin(yawRad.toDouble())
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        val rx = DoubleArray(snapshot.nodes.size)
        val ry = DoubleArray(snapshot.nodes.size)
        for (i in snapshot.nodes.indices) {
            val n = snapshot.nodes[i]
            val pxx = n.x * cy + n.z * sy
            val pyy = n.y
            rx[i] = pxx; ry[i] = pyy
            if (pxx < minX) minX = pxx; if (pxx > maxX) maxX = pxx
            if (pyy < minY) minY = pyy; if (pyy > maxY) maxY = pyy
        }
        val spanX = max(0.25, maxX - minX)
        val spanY = max(0.25, maxY - minY)
        val midX = (minX + maxX) * 0.5
        val sc = min((w - 4).toDouble() / spanX, (h - 4).toDouble() / spanY)

        for (e in snapshot.edges) {
            val x0 = ((w * 0.5) + (rx[e.fromId] - midX) * sc).roundToInt()
            val y0 = ((h - 2) - (ry[e.fromId] - minY) * sc).roundToInt()
            val x1 = ((w * 0.5) + (rx[e.toId] - midX) * sc).roundToInt()
            val y1 = ((h - 2) - (ry[e.toId] - minY) * sc).roundToInt()
            val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceIn(1, 128)
            for (s in 0..steps) {
                val t = s.toDouble() / steps.toDouble()
                val gx = (x0 + (x1 - x0) * t).roundToInt().coerceIn(0, w - 1)
                val gy = (y0 + (y1 - y0) * t).roundToInt().coerceIn(0, h - 1)
                px[gy * w + gx] = 0xFFFFFFFF.toInt()
            }
        }
        return SentiaPixelRenderer.exportPixelsToBraille(px, w, h, 80)
    }

    /**
     * Phase C3 & E: Export a verified Quadrivium snapshot into a tubular 3D Wavefront .OBJ mesh
     * and register it in SenviaWorldObjectRegistry as an inspectable & adaptable physical object.
     */
    fun exportSnapshotToWavefrontObj(
        snapshot: QuadriviumSnapshot,
        outFile: File,
        title: String = "quadrivium_growth",
    ): File? {
        if (!snapshot.integrityPassed || snapshot.edges.isEmpty()) return null
        outFile.parentFile?.mkdirs()
        val sb = StringBuilder(snapshot.edges.size * 240)
        sb.append("# SenviaOS Shunya-Eka-Phi-Pi Quadrivium 3D Mesh\n")
        sb.append("# Provenance: ").append(snapshot.provenanceTag).append('\n')
        sb.append("# SHA256: ").append(snapshot.integrity.sha256Digest).append('\n')
        sb.append("o ").append(title).append('\n')

        var vCount = 0
        var fCount = 0
        val sides = 5
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY

        for (e in snapshot.edges) {
            val a = snapshot.nodes[e.fromId]
            val b = snapshot.nodes[e.toId]
            val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z
            val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5)
            val ux = dx / len; val uy = dy / len; val uz = dz / len
            // Orthogonal basis (tx,ty,tz) and (bx,by,bz)
            val refX = if (abs(uy) < 0.9) 0.0 else 1.0
            val refY = if (abs(uy) < 0.9) 1.0 else 0.0
            var tx = uy * 0.0 - uz * refY
            var ty = uz * refX - ux * 0.0
            var tz = ux * refY - uy * refX
            val tLen = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-5)
            tx /= tLen; ty /= tLen; tz /= tLen
            val bx = uy * tz - uz * ty
            val by = uz * tx - ux * tz
            val bz = ux * ty - uy * tx

            val r0 = (a.radius).coerceIn(0.008, 0.25)
            val r1 = (b.radius).coerceIn(0.005, 0.22)
            val baseIdx = vCount + 1

            for (ring in 0..1) {
                val cx = if (ring == 0) a.x else b.x
                val cy = if (ring == 0) a.y else b.y
                val cz = if (ring == 0) a.z else b.z
                val rad = if (ring == 0) r0 else r1
                for (s in 0 until sides) {
                    val ang = (2.0 * PI * s) / sides
                    val ca = cos(ang); val sa = sin(ang)
                    val vx = (cx + (tx * ca + bx * sa) * rad).toFloat()
                    val vy = (cy + (ty * ca + by * sa) * rad).toFloat()
                    val vz = (cz + (tz * ca + bz * sa) * rad).toFloat()
                    if (vx < minX) minX = vx; if (vx > maxX) maxX = vx
                    if (vy < minY) minY = vy; if (vy > maxY) maxY = vy
                    if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz
                    sb.append(String.format(Locale.US, "v %.5f %.5f %.5f\n", vx, vy, vz))
                    vCount++
                }
            }
            for (s in 0 until sides) {
                val sn = (s + 1) % sides
                val v0 = baseIdx + s
                val v1 = baseIdx + sn
                val v2 = baseIdx + sides + sn
                val v3 = baseIdx + sides + s
                sb.append("f ").append(v0).append(' ').append(v1).append(' ').append(v2).append('\n')
                sb.append("f ").append(v0).append(' ').append(v2).append(' ').append(v3).append('\n')
                fCount += 2
            }
        }
        outFile.writeText(sb.toString())
        val wM = (maxX - minX).coerceIn(0.15f, 12f)
        val hM = (maxY - minY).coerceIn(0.15f, 12f)
        val dM = (maxZ - minZ).coerceIn(0.15f, 12f)
        SenviaWorldObjectRegistry.registerPhotoObjModel(
            file = outFile,
            widthM = wM,
            heightM = hM,
            depthM = dM,
            vertexCount = vCount,
            faceCount = fCount,
        )
        return outFile
    }

    /**
     * Phase D: Publish Quadrivium provenance record to GlyphstreamBus (explicitly tagged
     * `MATHEMATICAL_GENERATION_UNOBSERVED`, never asserting observed physical reality).
     */
    fun publishProvenanceToGlyphstream(
        snapshot: QuadriviumSnapshot,
        sourceTag: String = "QUADRIVIUM_KERNEL",
    ): String {
        val ts = System.currentTimeMillis()
        val obs = listOf(
            ScalarObservation(
                source = sourceTag,
                timestampMs = ts,
                confidence = if (snapshot.integrityPassed) 0.99f else 0.20f,
                domain = "quadrivium_growth",
                name = "segments_${snapshot.phase.name.lowercase(Locale.US)}_${snapshot.integrity.sha256Digest.take(8)}",
                value = snapshot.edges.size.toDouble(),
            ),
            ScalarObservation(
                source = sourceTag,
                timestampMs = ts,
                confidence = if (snapshot.integrityPassed) 0.99f else 0.20f,
                domain = "quadrivium_growth",
                name = "phi_ratio_depth_${snapshot.spec.maxDepth}",
                value = snapshot.spec.scaleRatio,
            ),
        )
        val feat = GlyphstreamFeature(
            featureId = "8842",
            status = FeatureGroundingState.PROVISIONAL,
            activation = (snapshot.edges.size / 64f).coerceIn(0.15f, 0.99f),
            seenLayer = "quadrivium.${snapshot.phase.name.lowercase(Locale.US)}",
            candidates = listOf(
                FeatureCandidate(
                    "Quadrivium ${snapshot.phase.symbol} d=${snapshot.spec.maxDepth} sha=${snapshot.integrity.sha256Digest.take(8)}",
                    if (snapshot.integrityPassed) 0.95f else 0.25f,
                ),
            ),
            groundingVerdict = snapshot.provenanceTag,
            actionTaken = if (snapshot.integrityPassed) "INTEGRITY_PASS" else "INTEGRITY_BLOCKED",
            mappedConceptId = "QUADRIVIUM_BRANCHING",
        )
        runCatching {
            GlyphstreamBus.publishSnapshot(
                FeatureSnapshot(
                    sourceId = sourceTag,
                    timestampMs = ts,
                    observations = obs,
                    preExtractedFeatures = listOf(feat),
                ),
            )
        }
        return "Published Quadrivium provenance to Glyphstream: phase=${snapshot.phase.symbol} (${snapshot.phase.name}) | " +
            "segments=${snapshot.edges.size} | sha256=${snapshot.integrity.sha256Digest} | ${snapshot.provenanceTag}"
    }

    fun formatDeterministicSummary(snapshot: QuadriviumSnapshot, includeBraille: Boolean = false): String {
        val ascii = renderSnapshotToAscii(snapshot, cols = 38, rows = 15)
        val sb = StringBuilder()
        sb.append("🌿 SHUNYA–EKA–PHI–PI QUADRIVIUM (")
            .append(snapshot.phase.symbol).append(" ").append(snapshot.phase.name).append(")\n")
        sb.append(
            String.format(
                Locale.US,
                "Depth=%d | Angle=%.0f° | Phi=%.3f | Phase=%.0f° | %d segments\n",
                snapshot.spec.maxDepth,
                Math.toDegrees(snapshot.spec.angleRad),
                snapshot.spec.scaleRatio,
                Math.toDegrees(snapshot.spec.angularPhaseRad),
                snapshot.edges.size,
            ),
        )
        sb.append("Integrity Gate: ").append(if (snapshot.integrityPassed) "PASS ✓" else "BLOCKED ✗")
            .append(" | SHA-256: ").append(snapshot.integrity.sha256Digest)
            .append(" | ").append(snapshot.provenanceTag).append("\n```text\n")
        for (ln in ascii) sb.append(ln).append('\n')
        sb.append("```")
        if (includeBraille) {
            val br = renderSnapshotToBraille(snapshot, 60, 28)
            sb.append("\nBraille 2x4:\n```text\n")
            for (ln in br) sb.append(ln).append('\n')
            sb.append("```")
        }
        return sb.toString()
    }

    /**
     * Interactive Quadrivium Growth & Rendering Experiment Dialog:
     * Depth (1..7), Branch angle (10..65°), Phi scaling (0.400..0.800), Angular phase (-20..20°),
     * live Monochrome ASCII / Braille preview, SHA-256 Integrity Gate, Reset, Export .OBJ, & Glyphstream publish.
     */
    fun showQuadriviumGrowthLabDialog(
        activity: Activity,
        sim: SanctuaryGroveSimulation? = null,
        onObjExported: ((File) -> Unit)? = null,
    ) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)

        var depthVal = 5
        var angleDeg = 32
        var phiVal = 0.618
        var phaseDeg = 0
        var brailleMode = false
        var spatial3D = true
        var orbitYawRad = 0.42f
        var orbitPitchRad = 0.24f
        var activeSnap = generate(
            QuadriviumSpec(
                maxDepth = depthVal,
                angleRad = Math.toRadians(angleDeg.toDouble()),
                scaleRatio = phiVal,
                angularPhaseRad = Math.toRadians(phaseDeg.toDouble()),
                spatial3D = spatial3D,
            ),
        )

        val root = ScrollView(activity).apply { setBackgroundColor(0xFF06151C.toInt()) }
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * d).roundToInt()
            setPadding(pad, pad, pad, pad)
        }
        root.addView(col)

        col.addView(TextView(activity).apply {
            typeface = tf; textSize = 12.0f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "🌿 QUADRIVIUM 3D GROWTH KERNEL (0 SHUNYA · 1 EKA · φ PHI · π PI)"
            setPadding(0, 0, 0, (4 * d).roundToInt())
        })

        val statusTv = TextView(activity).apply {
            typeface = tf; textSize = 9.6f; setTextColor(0xFF69F0AE.toInt())
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        col.addView(statusTv)

        val canvasView = object : View(activity) {
            private val bgP = Paint().apply { color = 0xFF050F14.toInt(); style = Paint.Style.FILL }
            private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFE2F7FB.toInt()
                strokeCap = Paint.Cap.ROUND
            }
            private val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFD8F3F8.toInt()
                typeface = Typeface.MONOSPACE
            }
            private var lastTouchX = 0f
            private var lastTouchY = 0f

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastTouchX = event.x; lastTouchY = event.y
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - lastTouchX
                        val dy = event.y - lastTouchY
                        lastTouchX = event.x; lastTouchY = event.y
                        orbitYawRad += dx * 0.012f
                        orbitPitchRad = (orbitPitchRad + dy * 0.009f).coerceIn(-1.15f, 1.15f)
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat(); val h = height.toFloat()
                if (w <= 8f || h <= 8f) return
                canvas.drawRect(0f, 0f, w, h, bgP)
                val snap = activeSnap
                if (brailleMode) {
                    val rows = renderSnapshotToBraille(snap, 64, 32, orbitYawRad)
                    val rowH = (h - 14f * d) / rows.size.coerceAtLeast(1)
                    txtP.textSize = (rowH * 0.92f).coerceIn(7f, 20f * d)
                    for (i in rows.indices) {
                        canvas.drawText(rows[i], 8f * d, 8f * d + (i + 0.85f) * rowH, txtP)
                    }
                    return
                }
                if (snap.nodes.isEmpty()) return

                // Compute 3D bounding center & extent for stable interactive perspective orbit
                var minX = Double.POSITIVE_INFINITY; var maxX = Double.NEGATIVE_INFINITY
                var minY = Double.POSITIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY
                var minZ = Double.POSITIVE_INFINITY; var maxZ = Double.NEGATIVE_INFINITY
                for (n in snap.nodes) {
                    if (n.x < minX) minX = n.x; if (n.x > maxX) maxX = n.x
                    if (n.y < minY) minY = n.y; if (n.y > maxY) maxY = n.y
                    if (n.z < minZ) minZ = n.z; if (n.z > maxZ) maxZ = n.z
                }
                val midX = (minX + maxX) * 0.5
                val midY = (minY + maxY) * 0.5
                val midZ = (minZ + maxZ) * 0.5
                val radius = max(0.45, max(max(maxX - minX, maxY - minY), maxZ - minZ) * 0.58)
                val cy = cos(orbitYawRad.toDouble()); val sy = sin(orbitYawRad.toDouble())
                val cp = cos(orbitPitchRad.toDouble()); val sp = sin(orbitPitchRad.toDouble())
                val camDist = radius * 3.15
                val focal = min(w - 22f * d, h - 22f * d).toDouble() * 1.15

                val projX = FloatArray(snap.nodes.size)
                val projY = FloatArray(snap.nodes.size)
                val projZ = FloatArray(snap.nodes.size)
                for (i in snap.nodes.indices) {
                    val n = snap.nodes[i]
                    val rx = n.x - midX; val ry = n.y - midY; val rz = n.z - midZ
                    val xx = rx * cy + rz * sy
                    val zz0 = -rx * sy + rz * cy
                    val yy = ry * cp - zz0 * sp
                    val zz = ry * sp + zz0 * cp
                    val depth = max(0.35, camDist - zz)
                    val pScale = focal / depth
                    projX[i] = (w * 0.5 + xx * pScale).toFloat()
                    projY[i] = (h * 0.54 - yy * pScale).toFloat()
                    projZ[i] = zz.toFloat()
                }
                // Draw back-to-front depth-sorted 3D edges for clear volumetric depth perception
                val order = snap.edges.indices.sortedBy { idx ->
                    val e = snap.edges[idx]
                    (projZ[e.fromId] + projZ[e.toId]) * 0.5f
                }
                for (idx in order) {
                    val e = snap.edges[idx]
                    val zAvg = ((projZ[e.fromId] + projZ[e.toId]) * 0.5f / radius.toFloat()).coerceIn(-1f, 1f)
                    val depthLum = (0.58f + 0.42f * ((zAvg + 1f) * 0.5f)).coerceIn(0.35f, 1.0f)
                    lineP.strokeWidth = max(1.1f * d, (4.3f - e.depth * 0.46f) * d * (0.75f + 0.35f * depthLum))
                    val rCh = ((110 + (125 - e.depth * 14)) * depthLum).toInt().coerceIn(48, 240)
                    val gCh = ((175 + (75 - e.depth * 10)) * depthLum).toInt().coerceIn(72, 250)
                    val bCh = ((190 + (60 - e.depth * 8)) * depthLum).toInt().coerceIn(85, 255)
                    lineP.color = (0xFF shl 24) or (rCh shl 16) or (gCh shl 8) or bCh
                    canvas.drawLine(projX[e.fromId], projY[e.fromId], projX[e.toId], projY[e.toId], lineP)
                    if (e.depth >= snap.spec.maxDepth) {
                        dotP.color = (0xFF shl 24) or ((110 * depthLum).toInt().coerceIn(40, 220) shl 16) or ((245 * depthLum).toInt().coerceIn(90, 255) shl 8) or ((185 * depthLum).toInt().coerceIn(70, 230))
                        canvas.drawCircle(projX[e.toId], projY[e.toId], (2.2f + 1.1f * depthLum) * d, dotP)
                    }
                }
                txtP.textSize = 8.4f * d
                txtP.color = 0xAA94D2DC.toInt()
                val hint = if (spatial3D) "Drag to orbit 3D • Yaw ${(Math.toDegrees(orbitYawRad.toDouble()).toInt() % 360)}°" else "2D Planar Projection"
                canvas.drawText(hint, 8f * d, h - 6f * d, txtP)
            }
        }.apply {
            background = SenviaUiChrome.roundedPanel(0xFF050F14.toInt(), SenviaUiChrome.PRIMARY_CYAN, 9f * d, 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (196 * d).roundToInt()).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        col.addView(canvasView)

        val depthLbl = TextView(activity).apply { typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE) }
        val depthBar = SeekBar(activity).apply { this.max = 11; this.progress = depthVal - 1 } // 1..12
        val angLbl = TextView(activity).apply { typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE) }
        val angBar = SeekBar(activity).apply { max = 55; progress = angleDeg - 10 } // 10..65
        val phiLbl = TextView(activity).apply { typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE) }
        val phiBar = SeekBar(activity).apply { max = 400; progress = ((phiVal - 0.400) * 1000.0).roundToInt() } // 0.400..0.800
        val phsLbl = TextView(activity).apply { typeface = tf; textSize = 9.8f; setTextColor(SenviaUiChrome.TEXT_ICE) }
        val phsBar = SeekBar(activity).apply { max = 40; progress = phaseDeg + 20 } // -20..20

        var suppress = false
        fun rebuild() {
            val nodeCap = when {
                depthVal <= 8 -> 2048
                depthVal <= 10 -> 4096
                else -> 6144
            }
            activeSnap = generate(
                QuadriviumSpec(
                    maxDepth = depthVal,
                    maxNodes = nodeCap,
                    angleRad = Math.toRadians(angleDeg.toDouble()),
                    scaleRatio = phiVal,
                    angularPhaseRad = Math.toRadians(phaseDeg.toDouble()),
                    spatial3D = spatial3D,
                ),
            )
            val maxReached = activeSnap.nodes.maxOfOrNull { it.depth } ?: 0
            val band = QuadriviumScaleBand.forDepth(maxReached)
            depthLbl.text = "Depth: $depthVal / 12 (Reached L$maxReached • ${band.label})"
            angLbl.text = "Branch angle: ${angleDeg}° (10°..65°)"
            phiLbl.text = String.format(Locale.US, "Phi scaling: %.3f (0.400..0.800)", phiVal)
            phsLbl.text = "Angular phase: ${phaseDeg}° (-20°..+20°)"
            val gate = if (activeSnap.integrityPassed) "PASS ✓" else "BLOCKED"
            val dimTag = if (spatial3D) "3D Helical" else "2D Planar"
            statusTv.text = "${activeSnap.edges.size} segs L$maxReached ($dimTag) • Gate=$gate • SHA=${activeSnap.integrity.sha256Digest}"
            canvasView.invalidate()
        }

        depthBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppress) return; depthVal = 1 + p; rebuild()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        angBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppress) return; angleDeg = 10 + p; rebuild()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        phiBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppress) return; phiVal = 0.400 + p / 1000.0; rebuild()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        phsBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (suppress) return; phaseDeg = p - 20; rebuild()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        col.addView(depthLbl); col.addView(depthBar)
        col.addView(angLbl); col.addView(angBar)
        col.addView(phiLbl); col.addView(phiBar)
        col.addView(phsLbl); col.addView(phsBar)

        fun btn(lbl: String, stroke: Int, fn: () -> Unit): Button = Button(activity).apply {
            text = lbl; typeface = tf; textSize = 9.4f; isAllCaps = false
            minHeight = 0; minimumHeight = 0
            setPadding((7 * d).roundToInt(), (6 * d).roundToInt(), (7 * d).roundToInt(), (6 * d).roundToInt())
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), stroke, 8f * d, 1)
            setOnClickListener { fn() }
        }

        val row1 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).roundToInt(); bottomMargin = (5 * d).roundToInt()
            }
        }
        lateinit var modeBtn: Button
        modeBtn = btn("Mode: 3D Vec", SenviaUiChrome.PRIMARY_CYAN) {
            brailleMode = !brailleMode
            modeBtn.text = if (brailleMode) "Mode: Braille" else "Mode: 3D Vec"
            rebuild()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
        }
        row1.addView(modeBtn)
        lateinit var dimBtn: Button
        dimBtn = btn("3D Helical", SenviaUiChrome.ACCENT_GOLD) {
            spatial3D = !spatial3D
            dimBtn.text = if (spatial3D) "3D Helical" else "2D Planar"
            rebuild()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { rightMargin = (4 * d).roundToInt() }
        }
        row1.addView(dimBtn)
        row1.addView(btn("↺ Reset", SenviaUiChrome.BORDER_TEAL) {
            suppress = true
            depthVal = 5; angleDeg = 32; phiVal = 0.618; phaseDeg = 0; spatial3D = true; orbitYawRad = 0.42f; orbitPitchRad = 0.24f
            depthBar.progress = 4; angBar.progress = 22; phiBar.progress = 218; phsBar.progress = 20
            dimBtn.text = "3D Helical"
            suppress = false
            rebuild()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.75f).apply { rightMargin = (4 * d).roundToInt() }
        })
        if (sim != null) {
            row1.addView(btn("🌲 Grove Seed", 0xFF34D399.toInt()) {
                activeSnap = proposeReadOnlyFromSanctuary(sim, depthVal)
                statusTv.text = "Grove Read-Only Proposal: ${activeSnap.edges.size} segs • SHA=${activeSnap.integrity.sha256Digest}"
                canvasView.invalidate()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
        col.addView(row1)

        val row2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(btn("📐 Export .OBJ", SenviaUiChrome.ACCENT_GOLD) {
            val cadDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "CAD").apply { this.mkdirs() }
            val out = File(cadDir, "quadrivium_d${depthVal}_${activeSnap.integrity.sha256Digest.take(6)}.obj")
            val written = exportSnapshotToWavefrontObj(activeSnap, out, "quadrivium_d$depthVal")
            if (written != null) {
                Toast.makeText(activity, "Exported ${written.name} & registered in Object Schema!", Toast.LENGTH_LONG).show()
                onObjExported?.invoke(written)
            } else {
                Toast.makeText(activity, "Integrity Gate blocked export", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
        })
        row2.addView(btn("📡 Glyphstream", 0xFF38BDF8.toInt()) {
            val msg = publishProvenanceToGlyphstream(activeSnap, "QUADRIVIUM_LAB")
            Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        col.addView(row2)

        rebuild()
        AlertDialog.Builder(activity)
            .setView(root)
            .setPositiveButton("Close", null)
            .show()
    }
}
