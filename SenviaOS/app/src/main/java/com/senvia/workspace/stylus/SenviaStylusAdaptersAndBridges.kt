package com.senvia.workspace.stylus

import android.content.Context
import android.graphics.Bitmap
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.cad.SenviaCadCab01PipelineBridge
import com.senvia.workspace.cad.SenviaCadSketchAndLatheStudio
import com.senvia.workspace.cad.SenviaGroveObjStudioBridge
import com.senvia.workspace.cad.SenviaWavefrontObjIo
import com.senvia.workspace.cad.WavefrontObjMesh
import com.senvia.workspace.grove.SenviaStewardshipCraftAndScriptorium
import com.senvia.workspace.vision.AlpheuVisionBridge
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class StylusGroveCraftAvailability(
    val hasQuillPen: Boolean,
    val hasReedPen: Boolean,
    val handmadePaperSheets: Int,
    val inkVials: Int,
    val carvedWoodblocks: Int,
    val typesetFormeLocked: Boolean,
) {
    fun badgeLine(): String =
        "Grove Crafts • Quill:${if (hasQuillPen) "✓" else "○"} Reed:${if (hasReedPen) "✓" else "○"} " +
            "Paper:$handmadePaperSheets Ink:$inkVials Blocks:$carvedWoodblocks"
}

/** Explicit adapter interface isolating Grove literacy/curriculum from the portable Stylus core. */
interface StylusGroveAdapter {
    fun readCraftAvailability(): StylusGroveCraftAvailability
    fun listCurriculumExercises(): List<Pair<String, String>>
    fun loadCurriculumExercise(session: StylusDocumentSession, exerciseId: String): Boolean
    fun saveDocumentFiles(context: Context?, session: StylusDocumentSession): Pair<File?, File?>
}

object DefaultStylusGroveAdapter : StylusGroveAdapter {
    override fun readCraftAvailability(): StylusGroveCraftAvailability = StylusGroveCraftAvailability(
        hasQuillPen = SenviaStewardshipCraftAndScriptorium.hasQuillPen,
        hasReedPen = SenviaStewardshipCraftAndScriptorium.hasReedPen,
        handmadePaperSheets = SenviaStewardshipCraftAndScriptorium.handmadePaperSheets,
        inkVials = SenviaStewardshipCraftAndScriptorium.inkVials,
        carvedWoodblocks = SenviaStewardshipCraftAndScriptorium.carvedWoodblocks,
        typesetFormeLocked = SenviaStewardshipCraftAndScriptorium.typesetFormeLocked,
    )

    override fun listCurriculumExercises(): List<Pair<String, String>> = listOf(
        "euclidean_perpendicular_bisector" to "Euclidean Perpendicular Bisector",
        "golden_ratio_fibonacci_spiral" to "Golden Ratio & Fibonacci Spiral",
        "reed_qalam_flax_manuscript" to "Reed Qalam on Flax-Rag Sheet",
        "woodblock_movable_type_broadsheet" to "Woodblock & Movable-Type Broadsheet",
    )

    override fun loadCurriculumExercise(session: StylusDocumentSession, exerciseId: String): Boolean {
        val layer = session.addLayer("Guide: $exerciseId")
        return when (exerciseId) {
            "euclidean_perpendicular_bisector" -> {
                session.title = "Euclidean Perpendicular Bisector"
                session.substrate = StylusPaperSubstrate.ARK_DARK_DRAFTING
                session.gridMode = StylusGridMode.ISO_5MM_GRID
                val cyan = 0xFF38BDF8.toInt(); val gold = 0xFFFACC15.toInt()
                layer.entities.add(StylusGeometryEntity("ex_ab", layer.id, "line", 45f, 110f, 145f, 110f, 0.55f, cyan, "AB"))
                layer.entities.add(StylusGeometryEntity("ex_c1", layer.id, "circle", 45f, 110f, 115f, 110f, 0.35f, gold, "r1"))
                layer.entities.add(StylusGeometryEntity("ex_c2", layer.id, "circle", 145f, 110f, 75f, 110f, 0.35f, gold, "r2"))
                layer.entities.add(StylusGeometryEntity("ex_bis", layer.id, "line", 95f, 45f, 95f, 175f, 0.50f, 0xFF34D399.toInt(), "⊥ Bisector"))
                layer.entities.add(StylusGeometryEntity("ex_dim", layer.id, "dimension", 45f, 128f, 145f, 128f, 0.35f, cyan, "100.0 mm"))
                true
            }
            "golden_ratio_fibonacci_spiral" -> {
                session.title = "Golden Ratio Spiral Study"
                session.substrate = StylusPaperSubstrate.ARK_DARK_DRAFTING
                session.gridMode = StylusGridMode.ISOMETRIC_30DEG
                val gold = 0xFFFDE047.toInt()
                val pts = ArrayList<StylusCanvasPointMm>()
                var r = 2.0f
                for (i in 0..90) {
                    val th = i * 0.14f
                    r = (2.0f * kotlin.math.exp(0.16f * th)).coerceAtMost(72f)
                    pts.add(StylusCanvasPointMm(100f + cos(th) * r, 115f + sin(th) * r, 0.72f, 0.25f, th, 0.65f, 12))
                }
                layer.strokes.add(StylusVectorStroke("ex_phi", layer.id, StylusToolKind.EAGLE_FEATHER_QUILL, gold, pts, 0L))
                layer.entities.add(StylusGeometryEntity("ex_phi_lbl", layer.id, "stamp", 28f, 36f, 120f, 36f, 0.5f, gold, "φ = (1 + √5) / 2 ≈ 1.6180"))
                true
            }
            "reed_qalam_flax_manuscript" -> {
                session.title = "Flax-Rag Reed Qalam Folio"
                session.substrate = StylusPaperSubstrate.HANDMADE_FLAX_RAG
                session.gridMode = StylusGridMode.RULED_MANUSCRIPT
                val ink = 0xFF231C16.toInt()
                layer.entities.add(StylusGeometryEntity("ex_q_hdr", layer.id, "stamp", 24f, 40f, 180f, 40f, 0.6f, ink, "Every great voyage begins"))
                layer.entities.add(StylusGeometryEntity("ex_q_hdr2", layer.id, "stamp", 24f, 56f, 180f, 56f, 0.6f, ink, "with a single step."))
                val pts = (0..40).map { i ->
                    val t = i / 40f
                    val x = 26f + t * 145f
                    val y = 84f + sin(t * 2f * PI.toFloat() * 3f) * 4.5f
                    val w = StylusInputEngine.computeNibStrokeWidthMm(StylusToolKind.RIVER_REED_QALAM, 0.72f, 0.35f, 0f, (cos(t * 18.8f) * 0.9f))
                    StylusCanvasPointMm(x, y, 0.72f, 0.35f, 0f, w, 14)
                }
                layer.strokes.add(StylusVectorStroke("ex_q_fl", layer.id, StylusToolKind.RIVER_REED_QALAM, ink, pts, 0L))
                true
            }
            "woodblock_movable_type_broadsheet" -> {
                session.title = "Woodblock & Movable-Type Broadsheet"
                session.substrate = StylusPaperSubstrate.JIANGNAN_MULBERRY_XUAN
                session.gridMode = StylusGridMode.RULED_MANUSCRIPT
                val ink = 0xFF18181B.toInt()
                layer.entities.add(StylusGeometryEntity("wb_t", layer.id, "line", 18f, 24f, 192f, 24f, 1.2f, ink))
                layer.entities.add(StylusGeometryEntity("wb_b", layer.id, "line", 18f, 138f, 192f, 138f, 1.2f, ink))
                layer.entities.add(StylusGeometryEntity("wb_l", layer.id, "line", 18f, 24f, 18f, 138f, 1.2f, ink))
                layer.entities.add(StylusGeometryEntity("wb_r", layer.id, "line", 192f, 24f, 192f, 138f, 1.2f, ink))
                layer.entities.add(StylusGeometryEntity("wb_h", layer.id, "stamp", 32f, 48f, 178f, 48f, 0.8f, ink, "SENVIA BROADSHEET · SSD-001"))
                layer.entities.add(StylusGeometryEntity("wb_s", layer.id, "stamp", 32f, 76f, 178f, 76f, 0.6f, 0xFF7C2D12.toInt(), "Time · Materials · Shared Craft"))
                layer.entities.add(StylusGeometryEntity("wb_c", layer.id, "circle", 105f, 108f, 121f, 108f, 0.65f, 0xFF991B1B.toInt(), "Seal"))
                true
            }
            else -> false
        }
    }

    override fun saveDocumentFiles(context: Context?, session: StylusDocumentSession): Pair<File?, File?> {
        if (context == null) return null to null
        val snap = session.snapshotNow()
        val safeStem = snap.docId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "stylus_note" }
        val jsonText = StylusDocumentCodec.encodePortableJson(snap)
        val svgText = StylusDocumentCodec.exportSvg11(snap)
        val root = AndroidWorkspaceStorage(context.applicationContext).sharedRoot()
        val dir = File(root, "StylusStudio").apply { mkdirs() }
        val inkFile = File(dir, "$safeStem.senvia-ink.json")
        val svgFile = File(dir, "$safeStem.svg")
        inkFile.writeText(jsonText, StandardCharsets.UTF_8)
        svgFile.writeText(svgText, StandardCharsets.UTF_8)
        val msDir = File(root, "Grove/Manuscripts").apply { mkdirs() }
        runCatching { File(msDir, "$safeStem.senvia-ink.json").writeText(jsonText, StandardCharsets.UTF_8) }
        return inkFile to svgFile
    }
}

data class StylusCadBridgeResult(
    val mesh: WavefrontObjMesh,
    val audit: SenviaCadCab01PipelineBridge.CadCab01DrawingAuditReport,
    val exportedObjPath: String?,
)

/** Explicit CAD spatial adapter translating 2D canvas mm vectors into watertight 3D `.OBJ` meshes. */
interface StylusCadSpatialAdapter {
    fun buildCadMeshFromLayer(
        context: Context?,
        session: StylusDocumentSession,
        mode: String = "lathe",
        scaleMeters: Float = 0.28f,
    ): StylusCadBridgeResult
}

object DefaultStylusCadSpatialAdapter : StylusCadSpatialAdapter {
    private fun simplifyRdp(pts: List<Pair<Float, Float>>, eps: Float): List<Pair<Float, Float>> {
        if (pts.size <= 3) return pts
        var maxDist = 0f
        var idx = 0
        val a = pts.first(); val b = pts.last()
        val abx = b.first - a.first; val aby = b.second - a.second
        val abLen = hypot(abx, aby).coerceAtLeast(1e-5f)
        for (i in 1 until pts.lastIndex) {
            val p = pts[i]
            val dist = abs(aby * p.first - abx * p.second + b.first * a.second - b.second * a.first) / abLen
            if (dist > maxDist) { maxDist = dist; idx = i }
        }
        return if (maxDist > eps) {
            val left = simplifyRdp(pts.subList(0, idx + 1), eps)
            val right = simplifyRdp(pts.subList(idx, pts.size), eps)
            left.dropLast(1) + right
        } else listOf(a, b)
    }

    override fun buildCadMeshFromLayer(
        context: Context?,
        session: StylusDocumentSession,
        mode: String,
        scaleMeters: Float,
    ): StylusCadBridgeResult {
        val layer = session.activeLayer()
        val rawPts = if (layer.strokes.isNotEmpty()) {
            layer.strokes.maxByOrNull { it.points.size }!!.points.map { it.xMm to it.yMm }
        } else {
            // Sensible default vessel/bracket profile when only entities or blank sheet exist
            listOf(10f to 10f, 34f to 12f, 44f to 36f, 24f to 62f, 28f to 84f, 12f to 96f)
        }
        val minX = rawPts.minOf { it.first }; val maxX = rawPts.maxOf { it.first }
        val minY = rawPts.minOf { it.second }; val maxY = rawPts.maxOf { it.second }
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(1f)
        val cx = 0.5f * (minX + maxX); val cy = 0.5f * (minY + maxY)
        val normalized = simplifyRdp(rawPts, eps = max(0.8f, span * 0.018f)).map { (x, y) ->
            when (mode.lowercase(Locale.US)) {
                "lathe" -> ((abs(x - cx) / span) * 0.85f + 0.08f).coerceIn(0.06f, 0.95f) to (((maxY - y) / span) * 1.4f - 0.7f)
                else -> (((x - cx) / span) * 1.2f) to (((cy - y) / span) * 1.2f)
            }
        }
        val mesh = when (mode.lowercase(Locale.US)) {
            "extrude" -> {
                val poly = if (normalized.size >= 3) normalized else listOf(-0.4f to -0.3f, 0.4f to -0.3f, 0.35f to 0.35f, -0.35f to 0.35f)
                SenviaCadSketchAndLatheStudio.buildExtrudedContourMesh(session.title, poly)
            }
            "sweep" -> {
                val path = if (normalized.size >= 2) normalized else listOf(-0.5f to 0f, 0f to 0.45f, 0.5f to 0f)
                SenviaCadSketchAndLatheStudio.buildSweptTubeMesh(session.title, path)
            }
            else -> {
                val prof = if (normalized.size >= 2) normalized else listOf(0.18f to -0.6f, 0.42f to -0.1f, 0.25f to 0.55f)
                SenviaCadSketchAndLatheStudio.buildLatheMesh(session.title, prof)
            }
        }
        val audit = SenviaCadCab01PipelineBridge.auditMeshAndDrawings(
            context = context,
            mesh = mesh,
            scaleMeters = scaleMeters,
            origin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.SKETCH_LATHE_EXTRUDE_SWEEP,
        )
        SenviaGroveObjStudioBridge.lastCompiledAsset = audit.compiledAsset
        var objPath: String? = null
        if (context != null) {
            runCatching {
                val dir = File(AndroidWorkspaceStorage(context.applicationContext).sharedRoot(), "StylusStudio").apply { mkdirs() }
                val out = File(dir, "${session.docId}_$mode.obj")
                out.writeText(SenviaWavefrontObjIo.exportToWavefrontObjString(mesh), StandardCharsets.UTF_8)
                objPath = out.absolutePath
            }
        }
        return StylusCadBridgeResult(mesh, audit, objPath)
    }
}

data class StylusVisionInspectionResult(
    val status: String, // "CONSENT_REQUIRED" | "OK"
    val recognizedSummary: String,
    val detectedPrimitives: List<String>,
)

/** Strictly optional, local-first, consent-gated cognitive & Alpheu-Vision adapter. */
interface StylusCognitiveVisionAdapter {
    var userConsentGranted: Boolean
    fun inspectDocument(session: StylusDocumentSession, renderedBitmap: Bitmap? = null): StylusVisionInspectionResult
}

object LocalConsentStylusVisionAdapter : StylusCognitiveVisionAdapter {
    @Volatile override var userConsentGranted: Boolean = false

    override fun inspectDocument(session: StylusDocumentSession, renderedBitmap: Bitmap?): StylusVisionInspectionResult {
        if (!userConsentGranted) {
            return StylusVisionInspectionResult(
                status = "CONSENT_REQUIRED",
                recognizedSummary = "Local diagram & Alpheu-Vision inspection is strictly opt-in. Raw documents are untouched.",
                detectedPrimitives = emptyList(),
            )
        }
        val prims = mutableListOf<String>()
        for (layer in session.layers.filter { it.visible }) {
            for (ent in layer.entities) prims += "${ent.kind}:${ent.textLabel.ifBlank { "unlabeled" }}"
            for (stk in layer.strokes) {
                if (stk.points.size < 4) { prims += "mark:${stk.tool.id}"; continue }
                val a = stk.points.first(); val b = stk.points.last()
                val closeDist = hypot(b.xMm - a.xMm, b.yMm - a.yMm)
                val minX = stk.points.minOf { it.xMm }; val maxX = stk.points.maxOf { it.xMm }
                val minY = stk.points.minOf { it.yMm }; val maxY = stk.points.maxOf { it.yMm }
                val diag = hypot(maxX - minX, maxY - minY).coerceAtLeast(1f)
                prims += when {
                    closeDist < diag * 0.22f -> {
                        val aspect = (maxX - minX).coerceAtLeast(0.5f) / (maxY - minY).coerceAtLeast(0.5f)
                        if (aspect in 0.72f..1.38f) "closed_loop_circle_or_rect" else "closed_oval_contour"
                    }
                    else -> "open_stroke_${stk.tool.id}"
                }
            }
        }
        val visionSuffix = if (renderedBitmap != null) {
            val snap = runCatching { AlpheuVisionBridge.analyzeBitmap(renderedBitmap, "Stylus Studio Sheet", publishToBus = false) }.getOrNull()
            if (snap != null) " • AlpheuVision obs=${snap.observations.size}" else ""
        } else ""
        return StylusVisionInspectionResult(
            status = "OK",
            recognizedSummary = "Detected ${prims.size} primitive(s) locally$visionSuffix",
            detectedPrimitives = prims,
        )
    }
}
