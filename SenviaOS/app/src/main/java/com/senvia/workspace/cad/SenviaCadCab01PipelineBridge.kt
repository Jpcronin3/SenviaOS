package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.grove.GroveCab01Gate
import com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables
import com.senvia.workspace.ui.SenviaUiChrome
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Integrates `GroveCab01Gate` (7-D SI dimensional homogeneity, UncertaintyVector5D,
 * .jan/LEDGER.csv & PROVENANCE.md) directly with the CAD Studio & Drawings pipeline
 * (Parametric, Sketch/Lathe/Extrude/Sweep, Masters Blueprint, Raster Digitizer, and OBJ Import).
 */
object SenviaCadCab01PipelineBridge {

    enum class CadDrawingOrigin(val label: String, val uMeasurementDefault: Double) {
        PARAMETRIC_PRIMITIVE("Parametric Primitive", 0.08),
        SKETCH_LATHE_EXTRUDE_SWEEP("2D→3D Sketch/Lathe/Sweep", 0.12),
        MASTERS_BLUEPRINT_STAGE("Masters Blueprint Stage", 0.10),
        RASTER_DIGITIZED_CONTOUR("Raster Digitized Contour (Confirm Scale!)", 0.32),
        EXTERNAL_OBJ_IMPORT("External .OBJ Import", 0.22),
    }

    @Volatile var lastDrawingOrigin: CadDrawingOrigin = CadDrawingOrigin.PARAMETRIC_PRIMITIVE
    @Volatile var lastAuditReport: CadCab01DrawingAuditReport? = null

    data class CadCab01DrawingAuditReport(
        val title: String,
        val origin: CadDrawingOrigin,
        val compiledAsset: CompiledCadPhysicsAsset,
        val openBoundaryEdges: Int,
        val degenerateTriangles: Int,
        val watertight: Boolean,
        val topMmXZ: Pair<Int, Int>,
        val frontMmXY: Pair<Int, Int>,
        val rightMmZY: Pair<Int, Int>,
        val comStabilityMargin01: Float,
        val handlingStressMpa: Float,
        val handlingFos: Float,
        val cab01Passed: Boolean,
        val cab01Gates: List<String>,
        val uncertainty: GroveCab01Gate.UncertaintyVector5D,
        val warnings: List<String>,
    ) {
        fun formatCompactBadge(): String {
            val wt = if (watertight) "WT✓" else "OPEN:$openBoundaryEdges"
            val ok = if (cab01Passed) "CAB-01✓" else "CAB-01⚠"
            return String.format(
                Locale.US,
                "%s | %s | %.2f kg | FoS=%.1f | %d×%d×%d mm | Um=%.2f",
                ok, wt, compiledAsset.massKg, handlingFos,
                frontMmXY.first, frontMmXY.second, rightMmZY.first,
                uncertainty.uMeasurement,
            )
        }

        fun formatBlueprintTitleBlock(): String = buildString {
            appendLine("╔══════════════════════════════════════════════════════╗")
            appendLine("║ SENVIA CAD // CAB-01 ISO DRAWING & SI AUDIT REPORT  ║")
            appendLine("╚══════════════════════════════════════════════════════╝")
            appendLine("Part Title  : $title")
            appendLine("Origin      : ${origin.label}")
            appendLine("Material    : ${compiledAsset.material.name} (ρ=${compiledAsset.material.densityKgM3.roundToInt()} kg/m³, σy=${compiledAsset.material.yieldStrengthMpa.roundToInt()} MPa)")
            appendLine("Topology    : ${compiledAsset.mesh.vertexCount} verts / ${compiledAsset.mesh.triangleCount} tris | Watertight=$watertight (openEdges=$openBoundaryEdges, degen=$degenerateTriangles)")
            appendLine("4-View (mm) : TOP(X×Z)=${topMmXZ.first}×${topMmXZ.second} | FRONT(X×Y)=${frontMmXY.first}×${frontMmXY.second} | RIGHT(Z×Y)=${rightMmZY.first}×${rightMmZY.second}")
            appendLine(String.format(Locale.US, "SI Physics  : m=%.3f kg | V=%.6f m³ | CoM stability=%.0f%% | 3G stress=%.3f MPa | FoS=%.2f", compiledAsset.massKg, compiledAsset.structuralVolumeM3, comStabilityMargin01 * 100f, handlingStressMpa, handlingFos))
            appendLine(String.format(Locale.US, "Uncertainty : U_m=%.2f, U_model=%.2f, U_s=%.2f, U_e=%.2f, U_a=%.2f", uncertainty.uMeasurement, uncertainty.uModel, uncertainty.uSource, uncertainty.uEpistemic, uncertainty.uApplicability))
            appendLine("CAB-01 Status: ${if (cab01Passed) "PASS ✓ (7-D SI Homogeneity Verified)" else "WARNING / REVIEW REQUIRED ⚠"}")
            for (g in cab01Gates) appendLine("  • $g")
            if (warnings.isNotEmpty()) {
                appendLine("Epistemic Non-Assumption Notes:")
                for (w in warnings) appendLine("  ⚠ $w")
            }
        }.trim()

        fun toJson(): JSONObject = JSONObject().apply {
            put("title", title)
            put("origin", origin.name)
            put("watertight", watertight)
            put("openBoundaryEdges", openBoundaryEdges)
            put("degenerateTriangles", degenerateTriangles)
            put("topMmXZ", "${topMmXZ.first}x${topMmXZ.second}")
            put("frontMmXY", "${frontMmXY.first}x${frontMmXY.second}")
            put("rightMmZY", "${rightMmZY.first}x${rightMmZY.second}")
            put("comStabilityMargin01", comStabilityMargin01.toDouble())
            put("handlingStressMpa", handlingStressMpa.toDouble())
            put("handlingFos", handlingFos.toDouble())
            put("cab01Passed", cab01Passed)
            put("uMeasurement", uncertainty.uMeasurement)
            put("gates", JSONArray(cab01Gates))
            put("warnings", JSONArray(warnings))
            put("compiledPhysics", compiledAsset.toJson())
        }
    }

    private fun computeTopologyMetrics(mesh: WavefrontObjMesh): Pair<Int, Int> {
        val edgeCounts = HashMap<Long, Int>(mesh.triangleCount * 2)
        val tris = mesh.triIndices
        val verts = mesh.verticesXYZ
        var degen = 0
        for (t in 0 until mesh.triangleCount) {
            val a = tris[t * 3]; val b = tris[t * 3 + 1]; val c = tris[t * 3 + 2]
            if (a == b || b == c || a == c) {
                degen++; continue
            }
            val ax = verts[a * 3]; val ay = verts[a * 3 + 1]; val az = verts[a * 3 + 2]
            val ux = verts[b * 3] - ax; val uy = verts[b * 3 + 1] - ay; val uz = verts[b * 3 + 2] - az
            val vx = verts[c * 3] - ax; val vy = verts[c * 3 + 1] - ay; val vz = verts[c * 3 + 2] - az
            val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
            if (cx * cx + cy * cy + cz * cz < 1e-12f) degen++
            val pairs = arrayOf(a to b, b to c, c to a)
            for ((u, v) in pairs) {
                val lo = min(u, v).toLong()
                val hi = max(u, v).toLong()
                val key = (lo shl 32) or (hi and 0xFFFFFFFFL)
                edgeCounts[key] = (edgeCounts[key] ?: 0) + 1
            }
        }
        val openEdges = edgeCounts.values.count { it == 1 }
        return openEdges to degen
    }

    fun auditMeshAndDrawings(
        context: Context?,
        mesh: WavefrontObjMesh,
        subcomponents: List<CadSubcomponentObject> = emptyList(),
        scaleMeters: Float = 0.28f,
        shellFill01: Float = 0.28f,
        origin: CadDrawingOrigin = lastDrawingOrigin,
        hasCustomTexture: Boolean = false,
    ): CadCab01DrawingAuditReport {
        val sc = scaleMeters.coerceIn(0.05f, 40.0f)
        val compiled = SenviaCadPhysicsCompiler.compileSubcomponentAssembly(mesh, subcomponents, sc, shellFill01)
        val (openEdges, degenTris) = computeTopologyMetrics(mesh)
        val watertight = (openEdges == 0 && degenTris == 0 && mesh.triangleCount >= 4)

        val v = mesh.verticesXYZ
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until mesh.vertexCount) {
            val x = v[i * 3]; val y = v[i * 3 + 1]; val z = v[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        val wxMm = ((maxX - minX).coerceAtLeast(1e-3f) * sc * 1000f).roundToInt()
        val wyMm = ((maxY - minY).coerceAtLeast(1e-3f) * sc * 1000f).roundToInt()
        val wzMm = ((maxZ - minZ).coerceAtLeast(1e-3f) * sc * 1000f).roundToInt()

        val halfBase = max(0.005f, min(maxX - minX, maxZ - minZ) * 0.5f * sc)
        val comOffset = max(abs(compiled.comX), abs(compiled.comZ))
        val stabMargin = (1f - (comOffset / halfBase)).coerceIn(0f, 1f)

        val baseAreaM2 = max(1e-4f, (maxX - minX) * sc * (maxZ - minZ) * sc * 0.35f)
        val loadN = compiled.massKg * 9.80665f * 3.0f // 3G handling load
        val stressMpa = (loadN / baseAreaM2) / 1_000_000f
        val yieldMpa = compiled.material.yieldStrengthMpa.coerceAtLeast(1.0f)
        val fos = (yieldMpa / max(1e-4f, stressMpa)).coerceAtMost(999f)

        // Exact CAB-01 7-D SI symbol-verified equations from GroveCab01Gate.SYMBOL_DIMENSIONS
        val gMass = GroveCab01Gate.validateEngineeringCalculation(
            equation = "m = rho * vol",
            category = "cad_drawing_mass",
            numericParams = mapOf("density_kg_m3" to compiled.material.densityKgM3, "mass_kg" to compiled.massKg),
        )
        val gPress = GroveCab01Gate.validateEngineeringCalculation(
            equation = "p = f / area",
            category = "cad_handling_stress",
            numericParams = mapOf("stress_mpa" to stressMpa, "yield_mpa" to yieldMpa),
        )
        val gHydro = GroveCab01Gate.validateEngineeringCalculation(
            equation = "p = rho * g * h",
            category = "cad_hydrostatic_check",
            numericParams = mapOf("density_kg_m3" to 1025f),
        )

        val warnings = ArrayList<String>()
        if (!watertight) warnings.add("Mesh is not watertight (openEdges=$openEdges, degenerateTris=$degenTris); verify caps before 3D printing or hydrostatics.")
        if (origin == CadDrawingOrigin.RASTER_DIGITIZED_CONTOUR) {
            warnings.add("Digitized from raster sketch/image: physical scaleMeters=${"%.3f".format(Locale.US, sc)} m is unverified until confirmed by ruler/caliper datum.")
        }
        if (hasCustomTexture && !watertight) warnings.add("Custom painted texture attached to open shell — verify back-face thickness.")
        if (fos < 1.5f) warnings.add("3G handling FoS=${"%.2f".format(Locale.US, fos)} < 1.5 — thicken walls or choose stronger alloy.")

        val unc = GroveCab01Gate.UncertaintyVector5D(
            uMeasurement = origin.uMeasurementDefault,
            uModel = if (watertight) 0.14 else 0.34,
            uSource = 0.12,
            uEpistemic = if (origin == CadDrawingOrigin.RASTER_DIGITIZED_CONTOUR) 0.32 else 0.16,
            uApplicability = if (fos >= 1.5f) 0.14 else 0.36,
        )
        val allPassed = gMass.passed && gPress.passed && gHydro.passed
        val gates = listOf(gMass.summary, gPress.summary, gHydro.summary)

        if (context != null) {
            GroveCab01Gate.appendLedgerAndProvenanceGlyph(
                eventKind = if (allPassed) "cab01_cad_drawing_accepted" else "cab01_cad_drawing_review",
                scopeOrDetail = "${mesh.title} [${origin.name}] m=${"%.2f".format(Locale.US, compiled.massKg)}kg wt=$watertight",
                transmuteBreachGlyph = !allPassed,
                fallbackDir = context.applicationContext.filesDir,
            )
        }

        return CadCab01DrawingAuditReport(
            title = mesh.title,
            origin = origin,
            compiledAsset = compiled,
            openBoundaryEdges = openEdges,
            degenerateTriangles = degenTris,
            watertight = watertight,
            topMmXZ = wxMm to wzMm,
            frontMmXY = wxMm to wyMm,
            rightMmZY = wzMm to wyMm,
            comStabilityMargin01 = stabMargin,
            handlingStressMpa = stressMpa,
            handlingFos = fos,
            cab01Passed = allPassed,
            cab01Gates = gates,
            uncertainty = unc,
            warnings = warnings,
        ).also { lastAuditReport = it }
    }

    fun showCab01CadAuditDialog(activity: Activity, tf: Typeface, cadCanvas: WavefrontObjCadCanvasView) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val report = auditMeshAndDrawings(
            context = activity,
            mesh = cadCanvas.mesh,
            subcomponents = cadCanvas.subcomponents,
            origin = lastDrawingOrigin,
            hasCustomTexture = cadCanvas.customAlbedoBitmap != null,
        )
        val tv = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9.0f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
            setTextIsSelectable(true)
            text = report.formatBlueprintTitleBlock()
        }
        AlertDialog.Builder(activity)
            .setTitle(if (report.cab01Passed) "🛡 CAB-01 CAD Drawing Audit — PASS" else "🛡 CAB-01 CAD Drawing Audit — REVIEW")
            .setView(ScrollView(activity).apply { addView(LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; addView(tv) }) })
            .setPositiveButton("Stage to Grove/Sim") { _, _ ->
                SenviaGroveObjStudioBridge.lastCompiledAsset = report.compiledAsset
                Toast.makeText(activity, "Staged ${report.title} (${String.format(Locale.US, "%.2f", report.compiledAsset.massKg)} kg) → Grove/Sim bridge", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
