package com.senvia.workspace.cad

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables
import com.senvia.workspace.render.SenviaProceduralSurfaceTextures
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Detailed compound Wavefront `.obj` architectural & mechanical sub-assembly builders,
 * the 9-part Sanctuary Citadel & Library Cloister Complex, and an interactive orthographic
 * blueprint preview canvas for [SenviaCabGenerativeAssemblyDesigner].
 */
object SenviaCabArchitecturalComponents {

    private fun join(base: WavefrontObjMesh, add: WavefrontObjMesh, ox: Float, oy: Float, oz: Float, sc: Float): WavefrontObjMesh =
        SenviaWavefrontObjIo.mergeMeshes(base, add, offsetX = ox, offsetY = oy, offsetZ = oz, importScale = sc).first

    private fun scaledBox(title: String, sx: Float, sy: Float, sz: Float): WavefrontObjMesh {
        val raw = SenviaProceduralSurfaceTextures.buildTexturedSubdividedBoxMesh(title, 4)
        val out = FloatArray(raw.verticesXYZ.size)
        var i = 0
        while (i < raw.verticesXYZ.size) {
            out[i] = raw.verticesXYZ[i] * sx
            out[i + 1] = raw.verticesXYZ[i + 1] * sy
            out[i + 2] = raw.verticesXYZ[i + 2] * sz
            i += 3
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(title, out, raw.triIndices, normalize = false)
    }

    private fun scaledPrim(kind: CadStandardPrimitive, sx: Float, sy: Float, sz: Float): WavefrontObjMesh {
        val raw = SenviaWavefrontObjIo.buildStandardPrimitive(kind)
        val out = FloatArray(raw.verticesXYZ.size)
        var i = 0
        while (i < raw.verticesXYZ.size) {
            out[i] = raw.verticesXYZ[i] * sx
            out[i + 1] = raw.verticesXYZ[i + 1] * sy
            out[i + 2] = raw.verticesXYZ[i + 2] * sz
            i += 3
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(raw.title, out, raw.triIndices, normalize = false)
    }

    fun buildSanctuaryRotundaMesh(): WavefrontObjMesh {
        var m = scaledPrim(CadStandardPrimitive.CYLINDER, 0.86f, 0.14f, 0.86f)
        m = join(m, scaledPrim(CadStandardPrimitive.HOLLOW_TUBE, 0.68f, 0.50f, 0.68f), 0f, 0.34f, 0f, 1f)
        for (i in 0 until 8) {
            val a = i * (Math.PI.toFloat() / 4f)
            m = join(m, scaledPrim(CadStandardPrimitive.CYLINDER, 0.08f, 0.58f, 0.08f), cos(a) * 0.72f, 0.36f, sin(a) * 0.72f, 1f)
        }
        m = join(m, scaledPrim(CadStandardPrimitive.TORUS, 0.76f, 0.09f, 0.76f), 0f, 0.68f, 0f, 1f)
        return m
    }

    fun buildCopperAstrolabeDomeMesh(): WavefrontObjMesh {
        var m = scaledPrim(CadStandardPrimitive.HOLLOW_TUBE, 0.78f, 0.12f, 0.78f)
        m = join(m, scaledPrim(CadStandardPrimitive.CONE, 0.72f, 0.48f, 0.72f), 0f, 0.32f, 0f, 1f)
        m = join(m, scaledPrim(CadStandardPrimitive.TORUS, 0.34f, 0.08f, 0.34f), 0f, 0.58f, 0f, 1f)
        m = join(m, scaledPrim(CadStandardPrimitive.CYLINDER, 0.04f, 0.44f, 0.04f), 0f, 0.82f, 0f, 1f)
        return m
    }

    fun buildLibraryScriptoriumWingMesh(): WavefrontObjMesh {
        var m = scaledBox("Lib_Plinth", 0.94f, 0.14f, 0.78f)
        m = join(m, scaledBox("Lib_Nave", 0.86f, 0.46f, 0.66f), 0f, 0.30f, 0f, 1f)
        for (px in floatArrayOf(-0.68f, -0.28f, 0.28f, 0.68f)) {
            m = join(m, scaledPrim(CadStandardPrimitive.CYLINDER, 0.06f, 0.44f, 0.06f), px, 0.30f, 0.72f, 1f)
        }
        m = join(m, scaledPrim(CadStandardPrimitive.WEDGE, 0.92f, 0.28f, 0.76f), 0f, 0.68f, 0f, 1f)
        return m
    }

    fun buildBotanicalConservatoryWingMesh(): WavefrontObjMesh {
        var m = scaledBox("Cons_Base", 0.84f, 0.12f, 0.68f)
        for (sx in floatArrayOf(-0.64f, 0.64f)) {
            for (sz in floatArrayOf(-0.48f, 0.48f)) {
                m = join(m, scaledBox("Cons_Pier", 0.09f, 0.44f, 0.09f), sx, 0.28f, sz, 1f)
            }
        }
        m = join(m, scaledPrim(CadStandardPrimitive.WEDGE, 0.82f, 0.24f, 0.66f), 0f, 0.62f, 0f, 1f)
        m = join(m, scaledBox("Planter_Trough", 0.56f, 0.10f, 0.30f), 0f, 0.12f, 0f, 1f)
        return m
    }

    fun buildCourtyardPeristyleMesh(): WavefrontObjMesh {
        var m = scaledBox("Court_Deck", 1.10f, 0.07f, 0.66f)
        m = join(m, scaledBox("Runnel_N", 0.86f, 0.05f, 0.06f), 0f, 0.06f, -0.18f, 1f)
        m = join(m, scaledBox("Runnel_S", 0.86f, 0.05f, 0.06f), 0f, 0.06f, 0.18f, 1f)
        for (cx in floatArrayOf(-0.82f, -0.32f, 0.32f, 0.82f)) {
            m = join(m, scaledPrim(CadStandardPrimitive.CYLINDER, 0.05f, 0.28f, 0.05f), cx, 0.20f, 0.44f, 1f)
        }
        return m
    }

    fun buildProcessionalStaircaseMesh(): WavefrontObjMesh {
        var m = scaledBox("Stair_0", 0.90f, 0.06f, 0.18f)
        for (s in 1 until 5) {
            m = join(m, scaledBox("Stair_$s", 0.90f - s * 0.04f, 0.06f, 0.16f), 0f, s * 0.07f, -s * 0.15f, 1f)
        }
        m = join(m, scaledBox("Cheek_L", 0.08f, 0.22f, 0.52f), -0.92f, 0.16f, -0.32f, 1f)
        m = join(m, scaledBox("Cheek_R", 0.08f, 0.22f, 0.52f), 0.92f, 0.16f, -0.32f, 1f)
        return m
    }

    fun buildDetailedChassisDeckMesh(): WavefrontObjMesh {
        var m = scaledBox("Deck_Plate", 0.92f, 0.08f, 0.72f)
        m = join(m, scaledBox("Rail_L", 0.86f, 0.07f, 0.06f), 0f, 0.08f, -0.62f, 1f)
        m = join(m, scaledBox("Rail_R", 0.86f, 0.07f, 0.06f), 0f, 0.08f, 0.62f, 1f)
        for (sx in floatArrayOf(-0.74f, 0.74f)) {
            for (sz in floatArrayOf(-0.54f, 0.54f)) {
                m = join(m, scaledPrim(CadStandardPrimitive.CYLINDER, 0.07f, 0.12f, 0.07f), sx, 0.05f, sz, 1f)
            }
        }
        return m
    }

    fun buildDetailedDrivePodMesh(): WavefrontObjMesh {
        var m = scaledPrim(CadStandardPrimitive.CYLINDER, 0.42f, 0.36f, 0.42f)
        m = join(m, scaledPrim(CadStandardPrimitive.TORUS, 0.62f, 0.18f, 0.62f), 0f, -0.18f, 0f, 1f)
        m = join(m, scaledPrim(CadStandardPrimitive.CYLINDER, 0.14f, 0.52f, 0.14f), 0f, 0.12f, 0f, 1f)
        return m
    }

    fun buildDetailedLanternCageMesh(): WavefrontObjMesh {
        var m = scaledPrim(CadStandardPrimitive.HOLLOW_TUBE, 0.62f, 0.46f, 0.62f)
        for (k in 0 until 6) {
            val a = k * (Math.PI.toFloat() / 3f)
            m = join(m, scaledPrim(CadStandardPrimitive.CYLINDER, 0.045f, 0.58f, 0.045f), cos(a) * 0.70f, 0f, sin(a) * 0.70f, 1f)
        }
        m = join(m, scaledPrim(CadStandardPrimitive.TORUS, 0.68f, 0.08f, 0.68f), 0f, 0.52f, 0f, 1f)
        return m
    }

    fun buildDetailedPeltonVoluteMesh(): WavefrontObjMesh {
        var m = scaledPrim(CadStandardPrimitive.HOLLOW_TUBE, 0.76f, 0.42f, 0.64f)
        m = join(m, scaledPrim(CadStandardPrimitive.TORUS, 0.84f, 0.08f, 0.72f), 0f, 0.24f, 0f, 1f)
        m = join(m, scaledBox("Volute_Foot", 0.90f, 0.10f, 0.42f), 0f, -0.44f, 0f, 1f)
        return m
    }

    /** 9 discrete architectural wings & site systems — the Stone Library is Wing CIT-04 of the Sanctuary Citadel. */
    fun buildSanctuaryCitadelSpecs(asp: Float): List<SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec> = listOf(
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-01", "Stepped_Basalt_Terrace", "Citadel > Site > Terrace",
            "Leveled cut-basalt foundation datum unifying all three wings", "mat:basalt",
            "Ashlar Masonry Foundation", "Datum A ±18 mm | French drain apron",
            Triple(0f, -0.48f, 0f), Triple(0f, -0.42f, 0f), Triple(1.22f * asp, 0.11f, 0.74f),
        ) { scaledBox("Stepped_Basalt_Terrace", 1.0f, 0.9f, 1.0f) },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-02", "Central_Observatory_Rotunda", "Citadel > West Wing > Rotunda",
            "Octagonal astronomical drum with 8 perimeter load columns", "mat:sarsen",
            "Dressed Ashlar + Turned Columns", "8× radial bearings | Euler FoS > 4.2",
            Triple(-0.84f * asp, -0.06f, -0.08f), Triple(-0.54f, 0.08f, -0.10f), Triple(0.36f, 0.42f, 0.36f),
        ) { buildSanctuaryRotundaMesh() },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-03", "Copper_Astrolabe_Dome", "Citadel > West Wing > Dome",
            "Oxidized copper ribbed observatory dome & meridian spire", "mat:cu110",
            "Standing-Seam Sheet Copper", "EPDM ring seal | Azimuth track",
            Triple(-0.84f * asp, 0.34f, -0.08f), Triple(-0.54f, 0.68f, -0.10f), Triple(0.34f, 0.34f, 0.34f),
        ) { buildCopperAstrolabeDomeMesh() },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-04", "Stone_Library_Scriptorium_Wing", "Citadel > Central Wing > Library",
            "Primary vaulted archive hall (subcomponent of Citadel complex)", "mat:limestone",
            "Cut Limestone + Slate Roof", "4-column portico | 2.10 m clear arch",
            Triple(0f, -0.02f, -0.10f), Triple(0f, 0.16f, -0.16f), Triple(0.42f * asp, 0.44f, 0.38f),
        ) { buildLibraryScriptoriumWingMesh() },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-05", "West_Cloister_Gallery", "Citadel > Links > West Arcade",
            "Covered stone colonnade linking Rotunda to Library nave", "mat:sarsen",
            "Post-and-Lintel Stonework", "Expansion joint 12 mm mastic",
            Triple(-0.44f * asp, -0.14f, -0.06f), Triple(-0.26f, 0.04f, -0.08f), Triple(0.20f, 0.24f, 0.24f),
        ) { scaledBox("West_Cloister_Gallery", 1.0f, 1.0f, 1.0f) },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-06", "East_Botanical_Conservatory_Wing", "Citadel > East Wing > Conservatory",
            "Glazed arcade wing housing native flora benches & herbarium", "mat:boroglass",
            "Stone Piers + Mullioned Glazing", "Silicone glazing bed | Thermal vent",
            Triple(0.84f * asp, -0.04f, -0.08f), Triple(0.54f, 0.18f, -0.10f), Triple(0.36f, 0.40f, 0.34f),
        ) { buildBotanicalConservatoryWingMesh() },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-07", "Courtyard_Peristyle_Runnel", "Citadel > Forecourt > Water",
            "Reflective peristyle court with stone water runnel channel", "mat:limestone",
            "Honed Flagstone + Bronze Weir", "Slope 1:60 gravity flow",
            Triple(0f, -0.34f, 0.36f), Triple(0f, -0.14f, 0.38f), Triple(0.86f * asp, 0.16f, 0.28f),
        ) { buildCourtyardPeristyleMesh() },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-08", "South_Processional_Staircase", "Citadel > Approach > Stairs",
            "Stepped granite entrance stair flanked by cheek-wall lanterns", "mat:basalt",
            "Monolithic Dressed Steps", "Riser 175 mm / Tread 300 mm",
            Triple(0f, -0.44f, 0.72f), Triple(0f, -0.22f, 0.72f), Triple(0.34f, 0.22f, 0.26f),
        ) { buildProcessionalStaircaseMesh() },
        SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
            "CIT-09", "Hearth_Brazier_Gallery", "Citadel > East Link > Lanterns",
            "Twin brass orientation braziers framing forecourt & east arcade", "mat:c360",
            "Cast Brass C360 + Stone Plinth", "Anchor bolts M10 SS316",
            Triple(0.44f * asp, -0.14f, -0.06f), Triple(0.26f, 0.08f, -0.08f), Triple(0.18f, 0.26f, 0.18f),
        ) { buildDetailedLanternCageMesh() },
    )

    fun formatComponentInspectionCard(
        spec: SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec,
        envelopeMm: Float,
    ): String {
        val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(spec.materialId)
        val wx = (spec.partScaleXYZ.first * envelopeMm * 0.5f).roundToInt()
        val wy = (spec.partScaleXYZ.second * envelopeMm * 0.5f).roundToInt()
        val wz = (spec.partScaleXYZ.third * envelopeMm * 0.5f).roundToInt()
        return buildString {
            appendLine("${spec.partNumber} • ${spec.name}")
            appendLine("Subsystem: ${spec.subsystemPath}")
            appendLine("Role: ${spec.role}")
            appendLine("Material: ${mat.name} (ρ=${mat.densityKgM3.roundToInt()} kg/m³) • Process: ${spec.manufacturingProcess}")
            append("Fit/Interface: ${spec.fitAndFastenerCallout} • Envelope ≈ ${wx}×${wy}×${wz} mm")
        }
    }

    fun formatProcessArchitectureMatrix(asm: SenviaCabGenerativeAssemblyDesigner.CabGeneratedAssembly): String {
        val groups = asm.components.groupBy { it.subsystemPath.split('>').getOrNull(1)?.trim() ?: "Core" }
        return buildString {
            appendLine("## Subsystem Process Matrix (${asm.hierarchyLevel.code} • ${asm.components.size} parts)")
            groups.forEach { (grp, items) ->
                appendLine("- **$grp** (${items.size}): " + items.joinToString(", ") { "${it.partNumber} ${it.name}" })
            }
            appendLine("- **Inspection Gates:** Datum A flatness → Dry-fit interface tolerance → Torque/seal verification → CAB-01 (${if (asm.cab01Audit.cab01Passed) "PASS" else "REVIEW"})")
        }.trim()
    }

    /** Interactive 2D orthographic blueprint & exploded assembly preview for CAB Phase 4. */
    class CabAssemblyBlueprintPreviewView(context: Context) : View(context) {
        var assembly: SenviaCabGenerativeAssemblyDesigner.CabGeneratedAssembly? = null
        var selectedIndex: Int = 0
        var onSelectComponent: ((Int) -> Unit)? = null

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x5538BDF8
            strokeWidth = 1.1f
            pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
        }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

        private fun subsystemColor(path: String): Int = when {
            path.contains("West Wing") -> 0xFFD97706.toInt()
            path.contains("Central Wing") || path.contains("Library") -> 0xFF38BDF8.toInt()
            path.contains("East Wing") -> 0xFF34D399.toInt()
            path.contains("Site") || path.contains("Foundation") -> 0xFF94A3B8.toInt()
            path.contains("Electronics") || path.contains("PCB") -> 0xFFFACC15.toInt()
            else -> 0xFFA78BFA.toInt()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat().coerceAtLeast(100f)
            val h = height.toFloat().coerceAtLeast(80f)
            canvas.drawColor(0xFF041016.toInt())

            // Engineering grid
            stroke.color = 0x1638BDF8; stroke.strokeWidth = 1f
            var gx = 0f; while (gx < w) { canvas.drawLine(gx, 0f, gx, h, stroke); gx += 26f }
            var gy = 0f; while (gy < h) { canvas.drawLine(0f, gy, w, gy, stroke); gy += 26f }

            val asm = assembly ?: return
            val cx = w * 0.5f; val cy = h * 0.54f
            val scale = min(w * 0.34f, h * 0.42f)
            val exp = 0.04f + asm.explode01.coerceIn(0f, 1f) * 0.42f

            // Centerline datums
            canvas.drawLine(14f, cy, w - 14f, cy, dashPaint)
            canvas.drawLine(cx, 24f, cx, h - 18f, dashPaint)

            // Draw front elevation component envelopes + explode arrows
            asm.components.forEachIndexed { idx, sp ->
                val col = subsystemColor(sp.subsystemPath)
                val sel = idx == selectedIndex
                val bx = cx + sp.assembledOffsetXYZ.first * scale
                val by = cy - sp.assembledOffsetXYZ.second * scale
                val ox = bx + sp.explodeVectorXYZ.first * scale * exp
                val oy = by - sp.explodeVectorXYZ.second * scale * exp
                val hw = max(12f, sp.partScaleXYZ.first * scale * 0.65f)
                val hh = max(7f, sp.partScaleXYZ.second * scale * 0.55f)

                if (asm.explode01 > 0.05f) {
                    stroke.color = (col and 0x00FFFFFF) or 0x66000000
                    stroke.strokeWidth = 1.2f
                    canvas.drawLine(bx, by, ox, oy, stroke)
                }
                fill.color = (col and 0x00FFFFFF) or (if (sel) 0x66000000 else 0x33000000)
                canvas.drawRoundRect(ox - hw, oy - hh, ox + hw, oy + hh, 4f, 4f, fill)
                stroke.color = if (sel) 0xFFFDE047.toInt() else col
                stroke.strokeWidth = if (sel) 2.5f else 1.4f
                canvas.drawRoundRect(ox - hw, oy - hh, ox + hw, oy + hh, 4f, 4f, stroke)

                txt.textSize = 8.4f; txt.textAlign = Paint.Align.CENTER
                txt.color = if (sel) 0xFFFDE047.toInt() else 0xFFE2E8F0.toInt()
                canvas.drawText(sp.partNumber, ox, oy + 3f, txt)
            }

            txt.textAlign = Paint.Align.LEFT; txt.textSize = 9.5f; txt.color = 0xFF67E8F9.toInt()
            canvas.drawText(
                "FRONT ELEVATION BLUEPRINT • ${asm.hierarchyLevel.code} (${asm.components.size} parts) • Explode ${(asm.explode01 * 100f).roundToInt()}% • Tap part",
                8f, 15f, txt,
            )
            val selSp = asm.components.getOrNull(selectedIndex)
            if (selSp != null) {
                txt.textSize = 8.5f; txt.color = 0xFFFDE047.toInt()
                canvas.drawText("${selSp.partNumber} ${selSp.name} [${selSp.subsystemPath}]", 8f, h - 6f, txt)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val asm = assembly ?: return false
                val w = width.toFloat().coerceAtLeast(100f)
                val h = height.toFloat().coerceAtLeast(80f)
                val cx = w * 0.5f; val cy = h * 0.54f
                val scale = min(w * 0.34f, h * 0.42f)
                val exp = 0.04f + asm.explode01.coerceIn(0f, 1f) * 0.42f
                var best = -1
                var bestD = Float.MAX_VALUE
                asm.components.forEachIndexed { idx, sp ->
                    val ox = cx + (sp.assembledOffsetXYZ.first + sp.explodeVectorXYZ.first * exp) * scale
                    val oy = cy - (sp.assembledOffsetXYZ.second + sp.explodeVectorXYZ.second * exp) * scale
                    val d = abs(event.x - ox) + abs(event.y - oy)
                    if (d < bestD && d < 64f) {
                        bestD = d
                        best = idx
                    }
                }
                if (best >= 0) {
                    selectedIndex = best
                    invalidate()
                    onSelectComponent?.invoke(best)
                    return true
                }
            }
            return true
        }
    }
}
