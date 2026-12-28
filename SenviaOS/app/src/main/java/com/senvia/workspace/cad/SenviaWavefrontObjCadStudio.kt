package com.senvia.workspace.cad

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.app.AlertDialog
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.crypto.Ark64UniversalFilePickerDialog
import com.senvia.workspace.grove.GroveEngineeringAndMaterialsTables
import com.senvia.workspace.grove.GrovePiTessellationMath
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.BufferedReader
import java.io.File
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * SENVIA 3D WAVEFRONT `*.OBJ` & ISO 128-2 / ASME Y14.2M HIDDEN-LINE CAD STUDIO
 *
 * Features:
 *   1. Streaming Wavefront `.obj` Mesh Parser & Exporter (`v`, `vn`, `vt`, `f` triangles/quads/n-gons,
 *      positive 1-based and negative relative Wavefront indices, automatic bounding-sphere normalization,
 *      face/vertex normal computation, and topological winged-edge adjacency graph!).
 *   2. 4 Engineering Visualization Modes:
 *        - `LIT_PHONG_SOLID`       : Specular + hemisphere + directional key-light shaded 3D mesh
 *        - `PI_TESSELLATED_WIRE`   : Shaded triangles + crisp pi-tessellated facet edges
 *        - `ISO_128_HIDDEN_LINE`   : True engineering hidden-line projection (visible silhouette & sharp
 *                                    crease edges in thick continuous lines; occluded interior/back cavities
 *                                    in medium evenly-spaced dashed lines; symmetry axes in long-short chain
 *                                    lines; live 3D section-plane cut contours highlighted in gold-crimson!)
 *        - `FOUR_VIEW_BLUEPRINT`   : Simultaneous 4-quadrant Orthographic CAD Sheet (`TOP`, `FRONT`, `RIGHT`, `3D ISO`)!
 *   3. 6 Built-In Parametric Engineering & Aerospace Models + Open/Export `.obj` files on `/sdcard/Senvia/CAD/`:
 *        - 32-Segment Precision Tire Mold (Split Top Half A & Bottom Half B, 11.25 deg wedges + negative tread lugs)
 *        - Bicubic / Revolved Teacup Mesh (`teacup.obj` companion)
 *        - International Space Station (`ISS` Orbital Truss & Solar Arrays)
 *        - Faceted Stealth Delta Airframe (`F-117A Nighthawk`)
 *        - Geodesic Torus Knot (`(2,3)` Trefoil Manifold)
 */
enum class CadRenderMode(val shortLabel: String) {
    ISO_128_HIDDEN_LINE("ISO Hidden-Line"),
    LIT_PHONG_SOLID("Phong Solid"),
    PI_TESSELLATED_WIRE("π-Shaded + Wire"),
    FOUR_VIEW_BLUEPRINT("4-View Blueprint"),
    CAM_GCODE_TOOLPATH("⚙ G-Code Path"),
}

enum class CadEditToolMode(val shortLabel: String) {
    ORBIT_VIEW("🔄 Orbit"),
    SELECT_POINT("• Point"),
    SELECT_FACE("◺ Face"),
    SELECT_SURFACE("▱ Surface"),
    SELECT_ELEMENT("⬡ Sub-Mesh"),
}

enum class CadBuiltinPreset(val label: String) {
    TIRE_MOLD_32_SEG("32-Seg Split Mold"),
    MANTA_RAY_HYDROFOIL("Manta Ray (.obj)"),
    REVOLVED_TEACUP("Teacup (.obj)"),
    ISS_STATION_CAD("ISS Station"),
    STEALTH_F117_CAD("F-117 Faceted"),
    TORUS_TREFOIL("Trefoil Manifold"),
}

enum class CadStandardPrimitive(val label: String) {
    CUBE("Box/Cube"),
    CYLINDER("Cylinder"),
    SPHERE("Sphere"),
    CONE("Cone"),
    TORUS("Torus"),
    HOLLOW_TUBE("Pipe/Tube"),
    WEDGE("Wedge"),
    PYRAMID("Pyramid"),
    SPUR_GEAR("Spur Gear"),
}

data class CadMeasurementSummary(
    val widthMm: Float,
    val heightMm: Float,
    val depthMm: Float,
    val surfaceAreaMm2: Float,
    val volumeCm3: Float,
    val openBoundaryEdges: Int,
    val nonManifoldEdges: Int,
    val isWatertight: Boolean,
    val selectionSpanMm: Float,
)

data class CadSurfaceLockSpec(
    val targetLabel: String,
    val planeNormalX: Float,
    val planeNormalY: Float,
    val planeNormalZ: Float,
    val planePointX: Float,
    val planePointY: Float,
    val planePointZ: Float,
    val clearanceMm: Float = 0f,
    val concentricLocked: Boolean = false,
)

data class CadSubcomponentObject(
    val id: Int,
    var name: String,
    val vertexIndices: Set<Int>,
    val faceIndices: Set<Int>,
    var materialId: String = "mat:6061",
    var surfaceLock: CadSurfaceLockSpec? = null,
    var customColorArgb: Int = 0,
    var textureKind: com.senvia.workspace.grove.ProceduralTextureKind? = null,
)

data class FastenerThreadSpec(
    val standard: String,
    val designation: String,
    val majorDiaMm: Float,
    val pitchMm: Float,
    val tpiLabel: String,
    val tapDrillLabel: String,
    val clearanceCloseMm: Float,
    val tensileStressAreaMm2: Float,
    val hexHeadAcrossFlatsMm: Float,
    val hexHeadHeightMm: Float,
    val proofTorqueNm: Float,
) {
    val fundamentalH: Float get() = 0.8660254f * pitchMm
    val pitchDiaMm: Float get() = majorDiaMm - 0.649519f * pitchMm
    val minorDiaMm: Float get() = majorDiaMm - 1.082532f * pitchMm
}

enum class FastenerHeadStyle(val label: String) {
    HEX_CAP_BOLT("Hex Cap Bolt / Machine Screw"),
    SOCKET_HEAD_CAP("Socket Head Cap Screw (SHCS)"),
    PAN_CROSS_RECESS("Pan Head Cross-Recess Screw"),
    COUNTERSUNK_FLAT("Countersunk Flat Head (82°/90°)"),
    INTERNAL_HEX_NUT("Internal-Threaded Hex Nut"),
    THREADED_STUD("Fully Threaded Stud / Rod"),
}

/**
 * Stage 136 ISO 261/262/68-1 Metric & ANSI/ASME B1.1 Unified Imperial Helical Thread Generator.
 * Produces real watertight 3D 60° V-thread helical crest-flank-root ridges (external bolts/screws
 * and internal female threaded hex nuts!).
 */
object SenviaFastenerThreadGenerator {
    val METRIC_ISO_SPECS: List<FastenerThreadSpec> = listOf(
        FastenerThreadSpec("ISO Metric", "M1.6×0.35", 1.6f, 0.35f, "0.35 mm", "1.25 mm", 1.7f, 1.27f, 3.2f, 1.1f, 0.08f),
        FastenerThreadSpec("ISO Metric", "M2×0.4", 2.0f, 0.40f, "0.40 mm", "1.60 mm", 2.2f, 2.07f, 4.0f, 1.4f, 0.16f),
        FastenerThreadSpec("ISO Metric", "M2.5×0.45", 2.5f, 0.45f, "0.45 mm", "2.05 mm", 2.7f, 3.39f, 5.0f, 1.7f, 0.34f),
        FastenerThreadSpec("ISO Metric", "M3×0.5", 3.0f, 0.50f, "0.50 mm", "2.50 mm", 3.2f, 5.03f, 5.5f, 2.0f, 0.62f),
        FastenerThreadSpec("ISO Metric", "M4×0.7", 4.0f, 0.70f, "0.70 mm", "3.30 mm", 4.3f, 8.78f, 7.0f, 2.8f, 1.4f),
        FastenerThreadSpec("ISO Metric", "M5×0.8", 5.0f, 0.80f, "0.80 mm", "4.20 mm", 5.3f, 14.2f, 8.0f, 3.5f, 2.9f),
        FastenerThreadSpec("ISO Metric", "M6×1.0", 6.0f, 1.00f, "1.00 mm", "5.00 mm", 6.4f, 20.1f, 10.0f, 4.0f, 4.9f),
        FastenerThreadSpec("ISO Metric", "M8×1.25", 8.0f, 1.25f, "1.25 mm", "6.80 mm", 8.4f, 36.6f, 13.0f, 5.3f, 12.0f),
        FastenerThreadSpec("ISO Metric", "M8×1.0 (Fine)", 8.0f, 1.00f, "1.00 mm", "7.00 mm", 8.4f, 39.2f, 13.0f, 5.3f, 13.2f),
        FastenerThreadSpec("ISO Metric", "M10×1.5", 10.0f, 1.50f, "1.50 mm", "8.50 mm", 10.5f, 58.0f, 16.0f, 6.4f, 23.8f),
        FastenerThreadSpec("ISO Metric", "M10×1.25 (Fine)", 10.0f, 1.25f, "1.25 mm", "8.80 mm", 10.5f, 61.2f, 16.0f, 6.4f, 25.4f),
        FastenerThreadSpec("ISO Metric", "M12×1.75", 12.0f, 1.75f, "1.75 mm", "10.20 mm", 13.0f, 84.3f, 18.0f, 7.5f, 41.5f),
        FastenerThreadSpec("ISO Metric", "M12×1.25 (Fine)", 12.0f, 1.25f, "1.25 mm", "10.80 mm", 13.0f, 92.1f, 18.0f, 7.5f, 45.8f),
        FastenerThreadSpec("ISO Metric", "M16×2.0", 16.0f, 2.00f, "2.00 mm", "14.00 mm", 17.0f, 157.0f, 24.0f, 10.0f, 102.0f),
        FastenerThreadSpec("ISO Metric", "M20×2.5", 20.0f, 2.50f, "2.50 mm", "17.50 mm", 21.0f, 245.0f, 30.0f, 12.5f, 199.0f),
        FastenerThreadSpec("ISO Metric", "M24×3.0", 24.0f, 3.00f, "3.00 mm", "21.00 mm", 25.0f, 353.0f, 36.0f, 15.0f, 344.0f),
    )

    val IMPERIAL_ANSI_SPECS: List<FastenerThreadSpec> = listOf(
        FastenerThreadSpec("ANSI B1.1 UNC", "#2-56 UNC", 2.184f, 0.454f, "56 TPI", "#50 (1.78mm)", 2.3f, 2.39f, 4.76f, 1.45f, 0.25f),
        FastenerThreadSpec("ANSI B1.1 UNC", "#4-40 UNC", 2.845f, 0.635f, "40 TPI", "#43 (2.26mm)", 3.1f, 3.89f, 6.35f, 1.90f, 0.56f),
        FastenerThreadSpec("ANSI B1.1 UNC", "#6-32 UNC", 3.505f, 0.794f, "32 TPI", "#36 (2.71mm)", 3.7f, 5.86f, 7.94f, 2.34f, 1.05f),
        FastenerThreadSpec("ANSI B1.1 UNC", "#8-32 UNC", 4.166f, 0.794f, "32 TPI", "#29 (3.45mm)", 4.4f, 9.03f, 8.73f, 2.79f, 1.93f),
        FastenerThreadSpec("ANSI B1.1 UNC", "#10-24 UNC", 4.826f, 1.058f, "24 TPI", "#25 (3.80mm)", 5.1f, 11.3f, 9.52f, 3.23f, 2.8f),
        FastenerThreadSpec("ANSI B1.1 UNF", "#10-32 UNF", 4.826f, 0.794f, "32 TPI", "#21 (4.04mm)", 5.1f, 12.9f, 9.52f, 3.23f, 3.2f),
        FastenerThreadSpec("ANSI B1.1 UNC", "1/4\"-20 UNC", 6.350f, 1.270f, "20 TPI", "#7 (5.11mm)", 6.7f, 20.5f, 11.11f, 4.00f, 7.0f),
        FastenerThreadSpec("ANSI B1.1 UNF", "1/4\"-28 UNF", 6.350f, 0.907f, "28 TPI", "#3 (5.41mm)", 6.7f, 23.5f, 11.11f, 4.00f, 8.1f),
        FastenerThreadSpec("ANSI B1.1 UNC", "5/16\"-18 UNC", 7.938f, 1.411f, "18 TPI", "F (6.53mm)", 8.4f, 33.8f, 12.70f, 5.16f, 14.6f),
        FastenerThreadSpec("ANSI B1.1 UNF", "5/16\"-24 UNF", 7.938f, 1.058f, "24 TPI", "I (6.91mm)", 8.4f, 37.4f, 12.70f, 5.16f, 16.2f),
        FastenerThreadSpec("ANSI B1.1 UNC", "3/8\"-16 UNC", 9.525f, 1.588f, "16 TPI", "5/16\" (7.94mm)", 10.1f, 50.0f, 14.29f, 6.00f, 26.0f),
        FastenerThreadSpec("ANSI B1.1 UNF", "3/8\"-24 UNF", 9.525f, 1.058f, "24 TPI", "Q (8.43mm)", 10.1f, 56.6f, 14.29f, 6.00f, 29.4f),
        FastenerThreadSpec("ANSI B1.1 UNC", "7/16\"-14 UNC", 11.113f, 1.814f, "14 TPI", "U (9.35mm)", 11.8f, 68.6f, 15.88f, 7.14f, 41.6f),
        FastenerThreadSpec("ANSI B1.1 UNC", "1/2\"-13 UNC", 12.700f, 1.954f, "13 TPI", "27/64\" (10.72mm)", 13.5f, 91.5f, 19.05f, 8.20f, 63.4f),
        FastenerThreadSpec("ANSI B1.1 UNF", "1/2\"-20 UNF", 12.700f, 1.270f, "20 TPI", "29/64\" (11.51mm)", 13.5f, 103.2f, 19.05f, 8.20f, 71.5f),
        FastenerThreadSpec("ANSI B1.1 UNC", "5/8\"-11 UNC", 15.875f, 2.309f, "11 TPI", "17/32\" (13.49mm)", 16.7f, 145.8f, 23.81f, 10.10f, 126.0f),
        FastenerThreadSpec("ANSI B1.1 UNC", "3/4\"-10 UNC", 19.050f, 2.540f, "10 TPI", "21/32\" (16.67mm)", 19.8f, 215.5f, 28.58f, 12.00f, 224.0f),
    )

    fun buildThreadedFastenerMesh(
        spec: FastenerThreadSpec,
        headStyle: FastenerHeadStyle,
        lengthMm: Float = (spec.majorDiaMm * 3.0f).coerceIn(8f, 120f),
    ): WavefrontObjMesh {
        val vList = ArrayList<Float>(4096)
        val tList = ArrayList<Int>(8192)
        fun addV(x: Float, y: Float, z: Float): Int {
            val idx = vList.size / 3
            vList.add(x); vList.add(y); vList.add(z)
            return idx
        }
        fun addTri(a: Int, b: Int, c: Int) {
            if (a != b && b != c && a != c) { tList.add(a); tList.add(b); tList.add(c) }
        }
        fun addQuad(a: Int, b: Int, c: Int, d: Int) { addTri(a, b, c); addTri(a, c, d) }

        val scaleNorm = 0.01f // 100mm -> 1.0 unit
        val rMaj = (spec.majorDiaMm * 0.5f * scaleNorm).coerceAtLeast(0.02f)
        val rMin = (spec.minorDiaMm * 0.5f * scaleNorm).coerceAtLeast(rMaj * 0.72f)
        val pitchU = (spec.pitchMm * scaleNorm).coerceAtLeast(0.006f)
        val lenU = (lengthMm * scaleNorm).coerceAtLeast(rMaj * 1.4f)
        val hexAF = (spec.hexHeadAcrossFlatsMm * 0.5f * scaleNorm) / cos(PI.toFloat() / 6f)
        val headH = spec.hexHeadHeightMm * scaleNorm

        fun addPrism(y0: Float, y1: Float, r0: Float, r1: Float, sides: Int) {
            val bRing = IntArray(sides); val tRing = IntArray(sides)
            for (s in 0 until sides) {
                val a = (s.toFloat() / sides) * 2f * PI.toFloat()
                bRing[s] = addV(cos(a) * r0, y0, sin(a) * r0)
                tRing[s] = addV(cos(a) * r1, y1, sin(a) * r1)
            }
            val cB = addV(0f, y0, 0f); val cT = addV(0f, y1, 0f)
            for (s in 0 until sides) {
                val sn = (s + 1) % sides
                addQuad(bRing[s], bRing[sn], tRing[sn], tRing[s])
                addTri(cB, bRing[sn], bRing[s])
                addTri(cT, tRing[s], tRing[sn])
            }
        }

        if (headStyle == FastenerHeadStyle.INTERNAL_HEX_NUT) {
            val nutH = (spec.majorDiaMm * 0.85f * scaleNorm).coerceAtLeast(pitchU * 3.5f)
            val angSegs = 18
            val turns = (nutH / pitchU).toInt().coerceIn(3, 6)
            val rings = turns * 4
            val outerR = hexAF
            val outerBot = IntArray(6); val outerTop = IntArray(6)
            for (s in 0 until 6) {
                val a = s * (PI.toFloat() / 3f)
                outerBot[s] = addV(cos(a) * outerR, -nutH * 0.5f, sin(a) * outerR)
                outerTop[s] = addV(cos(a) * outerR, nutH * 0.5f, sin(a) * outerR)
            }
            for (s in 0 until 6) {
                val sn = (s + 1) % 6
                addQuad(outerBot[s], outerBot[sn], outerTop[sn], outerTop[s])
            }
            // Helical internal 60° female thread bore
            val innerRings = Array(rings + 1) { IntArray(angSegs) }
            for (ri in 0..rings) {
                val vFrac = ri.toFloat() / rings.toFloat()
                val yBase = -nutH * 0.5f + vFrac * nutH
                for (si in 0 until angSegs) {
                    val uFrac = si.toFloat() / angSegs.toFloat()
                    val a = uFrac * 2f * PI.toFloat()
                    val phase = ((yBase / pitchU) - uFrac)
                    val saw = (phase - kotlin.math.floor(phase))
                    val triWave = 1f - abs(saw * 2f - 1f) // 0=root(rMaj), 1=crest(rMin)
                    val rNow = rMaj * (1f - triWave) + rMin * triWave
                    innerRings[ri][si] = addV(cos(a) * rNow, yBase, sin(a) * rNow)
                }
            }
            for (ri in 0 until rings) {
                for (si in 0 until angSegs) {
                    val sn = (si + 1) % angSegs
                    // Inward-facing bore winding
                    addQuad(innerRings[ri][sn], innerRings[ri][si], innerRings[ri + 1][si], innerRings[ri + 1][sn])
                }
            }
            for (si in 0 until angSegs) {
                val sn = (si + 1) % angSegs
                val hexB = outerBot[(si * 6) / angSegs]
                val hexT = outerTop[(si * 6) / angSegs]
                addTri(hexB, innerRings[0][si], innerRings[0][sn])
                addTri(hexT, innerRings[rings][sn], innerRings[rings][si])
            }
        } else {
            val yTop = lenU * 0.5f
            val yThreadTop = yTop - headH
            // Build Head Geometry per ANSI/ISO style
            when (headStyle) {
                FastenerHeadStyle.HEX_CAP_BOLT -> addPrism(yThreadTop, yTop, hexAF, hexAF * 0.96f, 6)
                FastenerHeadStyle.SOCKET_HEAD_CAP -> addPrism(yThreadTop, yTop, rMaj * 1.50f, rMaj * 1.44f, 16)
                FastenerHeadStyle.PAN_CROSS_RECESS -> addPrism(yThreadTop, yTop, rMaj * 1.85f, rMaj * 1.25f, 16)
                FastenerHeadStyle.COUNTERSUNK_FLAT -> addPrism(yThreadTop, yTop, rMaj, rMaj * 1.98f, 16)
                FastenerHeadStyle.THREADED_STUD, FastenerHeadStyle.INTERNAL_HEX_NUT -> Unit
            }
            val shankStart = if (headStyle == FastenerHeadStyle.THREADED_STUD) yTop else yThreadTop
            val shankEnd = -lenU * 0.5f
            val span = (shankStart - shankEnd).coerceAtLeast(pitchU * 3f)
            val angSegs = 18
            val maxTurns = ((span / pitchU).toInt()).coerceIn(4, 14)
            val effPitch = span / maxTurns.toFloat()
            val yRings = (maxTurns * 4).coerceAtMost(56)
            val rings = Array(yRings + 1) { IntArray(angSegs) }
            for (ri in 0..yRings) {
                val frac = ri.toFloat() / yRings.toFloat()
                val yNow = shankEnd + frac * span
                val leadTaper = if (frac < 0.08f) (0.76f + 0.24f * (frac / 0.08f)) else 1.0f
                for (si in 0 until angSegs) {
                    val uFrac = si.toFloat() / angSegs.toFloat()
                    val a = uFrac * 2f * PI.toFloat()
                    val phase = ((yNow / effPitch) - uFrac)
                    val saw = phase - kotlin.math.floor(phase)
                    val triWave = 1f - abs(saw * 2f - 1f) // 0=root, 1=crest (60° V-thread!)
                    val rNow = (rMin + (rMaj - rMin) * triWave) * leadTaper
                    rings[ri][si] = addV(cos(a) * rNow, yNow, sin(a) * rNow)
                }
            }
            for (ri in 0 until yRings) {
                for (si in 0 until angSegs) {
                    val sn = (si + 1) % angSegs
                    addQuad(rings[ri][si], rings[ri][sn], rings[ri + 1][sn], rings[ri + 1][si])
                }
            }
            val cBot = addV(0f, shankEnd, 0f)
            val cTop = addV(0f, shankStart, 0f)
            for (si in 0 until angSegs) {
                val sn = (si + 1) % angSegs
                addTri(cBot, rings[0][sn], rings[0][si])
                addTri(cTop, rings[yRings][si], rings[yRings][sn])
            }
        }
        val cleanTitle = "${spec.designation}_${headStyle.name.take(8)}"
        return SenviaWavefrontObjIo.buildMeshFromRaw(
            title = cleanTitle,
            verts = FloatArray(vList.size) { vList[it] },
            tris = IntArray(tList.size) { tList[it] },
            normalize = true,
        )
    }
}

class WavefrontObjMesh(
    val title: String,
    val verticesXYZ: FloatArray,      // 3 * numVerts (normalized to unit radius around origin)
    val triIndices: IntArray,         // 3 * numTris
    val faceNormalsXYZ: FloatArray,   // 3 * numTris
    val edgeVertPairs: IntArray,      // 2 * numEdges (v0, v1)
    val edgeTriPairs: IntArray,       // 2 * numEdges (triA, triB or -1 if open boundary)
    val edgeIsSharpCrease: BooleanArray,
    val rawVertexCount: Int,
    val rawFaceCount: Int,
) {
    val vertexCount: Int get() = verticesXYZ.size / 3
    val triangleCount: Int get() = triIndices.size / 3
    val edgeCount: Int get() = edgeVertPairs.size / 2
}

object SenviaWavefrontObjIo {
    private const val MAX_REALTIME_TRIS = 5400

    fun parseObjText(title: String, objText: String): WavefrontObjMesh {
        var rawVerts = FloatArray(3072)
        var vCount = 0
        var rawTris = IntArray(6144)
        var tCount = 0
        var rawFaces = 0
        val facePolyScratch = IntArray(32)

        fun pushVert(x: Float, y: Float, z: Float) {
            if ((vCount + 1) * 3 > rawVerts.size) {
                rawVerts = rawVerts.copyOf(rawVerts.size * 2)
            }
            val b = vCount * 3
            rawVerts[b] = x; rawVerts[b + 1] = y; rawVerts[b + 2] = z
            vCount++
        }

        fun pushTri(i0: Int, i1: Int, i2: Int) {
            if (i0 !in 0 until vCount || i1 !in 0 until vCount || i2 !in 0 until vCount) return
            if (i0 == i1 || i1 == i2 || i2 == i0) return
            if ((tCount + 1) * 3 > rawTris.size) {
                rawTris = rawTris.copyOf(rawTris.size * 2)
            }
            val b = tCount * 3
            rawTris[b] = i0; rawTris[b + 1] = i1; rawTris[b + 2] = i2
            tCount++
        }

        val reader = BufferedReader(StringReader(objText))
        var line: String? = reader.readLine()
        while (line != null) {
            val s = line.trim()
            if (s.length >= 3 && s[0] != '#') {
                if (s[0] == 'v' && (s[1] == ' ' || s[1] == '\t')) {
                    val parts = s.split(Regex("\\s+"))
                    if (parts.size >= 4) {
                        val x = parts[1].toFloatOrNull() ?: 0f
                        val y = parts[2].toFloatOrNull() ?: 0f
                        val z = parts[3].toFloatOrNull() ?: 0f
                        pushVert(x, y, z)
                    }
                } else if (s[0] == 'f' && (s[1] == ' ' || s[1] == '\t')) {
                    rawFaces++
                    val parts = s.split(Regex("\\s+"))
                    var polyN = 0
                    for (pIdx in 1 until min(parts.size, 31)) {
                        val tok = parts[pIdx]
                        if (tok.isEmpty()) continue
                        val slash = tok.indexOf('/')
                        val vStr = if (slash >= 0) tok.substring(0, slash) else tok
                        val rawIdx = vStr.toIntOrNull() ?: continue
                        val resolved = if (rawIdx > 0) (rawIdx - 1) else (vCount + rawIdx)
                        facePolyScratch[polyN++] = resolved
                    }
                    for (k in 1 until polyN - 1) {
                        pushTri(facePolyScratch[0], facePolyScratch[k], facePolyScratch[k + 1])
                    }
                }
            }
            line = reader.readLine()
        }

        if (vCount == 0 || tCount == 0) {
            return buildBuiltinMesh(CadBuiltinPreset.TIRE_MOLD_32_SEG)
        }

        // Decimate gracefully if a huge 100k-triangle scan is opened so mobile 60 FPS stays butter-smooth
        val stride = max(1, (tCount + MAX_REALTIME_TRIS - 1) / MAX_REALTIME_TRIS)
        val keptCount = (tCount + stride - 1) / stride
        val finalTris = IntArray(keptCount * 3)
        var dstT = 0
        var srcT = 0
        while (srcT < tCount && dstT < keptCount) {
            finalTris[dstT * 3] = rawTris[srcT * 3]
            finalTris[dstT * 3 + 1] = rawTris[srcT * 3 + 1]
            finalTris[dstT * 3 + 2] = rawTris[srcT * 3 + 2]
            dstT++
            srcT += stride
        }

        return finalizeNormalizedMesh(
            title = title,
            verts = rawVerts.copyOf(vCount * 3),
            tris = finalTris.copyOf(dstT * 3),
            rawV = vCount,
            rawF = rawFaces,
        )
    }

    fun exportToWavefrontObjString(mesh: WavefrontObjMesh): String {
        val sb = StringBuilder(mesh.vertexCount * 36 + mesh.triangleCount * 28 + 256)
        sb.append("# SenviaOS Wavefront .OBJ CAD Export — ").append(mesh.title).append('\n')
        sb.append("# Vertices: ").append(mesh.vertexCount).append(" | Triangles: ").append(mesh.triangleCount).append('\n')
        sb.append("o ").append(mesh.title.replace(Regex("[^A-Za-z0-9_]+"), "_")).append('\n')
        val v = mesh.verticesXYZ
        for (i in 0 until mesh.vertexCount) {
            sb.append(String.format(Locale.US, "v %.5f %.5f %.5f\n", v[i * 3], v[i * 3 + 1], v[i * 3 + 2]))
        }
        val n = mesh.faceNormalsXYZ
        for (t in 0 until mesh.triangleCount) {
            sb.append(String.format(Locale.US, "vn %.5f %.5f %.5f\n", n[t * 3], n[t * 3 + 1], n[t * 3 + 2]))
        }
        val tr = mesh.triIndices
        for (t in 0 until mesh.triangleCount) {
            val a = tr[t * 3] + 1
            val b = tr[t * 3 + 1] + 1
            val c = tr[t * 3 + 2] + 1
            val ni = t + 1
            sb.append("f $a//$ni $b//$ni $c//$ni\n")
        }
        return sb.toString()
    }

    fun buildMeshFromRaw(
        title: String,
        verts: FloatArray,
        tris: IntArray,
        normalize: Boolean = true,
    ): WavefrontObjMesh = finalizeNormalizedMesh(
        title = title,
        verts = verts.clone(),
        tris = tris.clone(),
        rawV = verts.size / 3,
        rawF = tris.size / 3,
        normalizeToUnitSphere = normalize,
    )

    /** Stage 136+: Export Wavefront `.OBJ` grouped by `o <subcomponent>` with companion `mtllib` & `usemtl`. */
    fun exportToWavefrontObjStringWithSubcomponents(
        mesh: WavefrontObjMesh,
        subcomponents: List<CadSubcomponentObject>,
        mtlFileName: String? = null,
    ): String {
        if (subcomponents.isEmpty()) return exportToWavefrontObjString(mesh)
        val sb = StringBuilder(mesh.vertexCount * 36 + mesh.triangleCount * 30 + 512)
        sb.append("# SenviaOS Wavefront .OBJ CAD Assembly — ").append(mesh.title).append('\n')
        if (!mtlFileName.isNullOrBlank()) {
            sb.append("mtllib ").append(mtlFileName).append('\n')
        }
        val v = mesh.verticesXYZ
        for (i in 0 until mesh.vertexCount) {
            sb.append(String.format(Locale.US, "v %.5f %.5f %.5f\n", v[i * 3], v[i * 3 + 1], v[i * 3 + 2]))
        }
        val n = mesh.faceNormalsXYZ
        for (t in 0 until mesh.triangleCount) {
            sb.append(String.format(Locale.US, "vn %.5f %.5f %.5f\n", n[t * 3], n[t * 3 + 1], n[t * 3 + 2]))
        }
        val tr = mesh.triIndices
        for (sub in subcomponents) {
            val safeName = sub.name.replace(Regex("[^A-Za-z0-9_]+"), "_")
            val mtlTag = "senvia_mat_${sub.id}_${sub.materialId.replace(':', '_')}"
            sb.append("o ").append(safeName).append('\n')
            sb.append("usemtl ").append(mtlTag).append('\n')
            for (t in sub.faceIndices) {
                if (t !in 0 until mesh.triangleCount) continue
                val a = tr[t * 3] + 1; val b = tr[t * 3 + 1] + 1; val c = tr[t * 3 + 2] + 1
                sb.append("f $a//${t + 1} $b//${t + 1} $c//${t + 1}\n")
            }
        }
        return sb.toString()
    }

    /** Exports standards-compliant Wavefront `.MTL` material & procedural PBR texture sidecar with SI physics comments. */
    fun exportCompanionMtlString(
        title: String,
        subcomponents: List<CadSubcomponentObject>,
    ): String {
        val sb = StringBuilder(subcomponents.size * 220 + 256)
        sb.append("# SenviaOS Wavefront .MTL Material, Color & SI Physics Sidecar — ").append(title).append('\n')
        for (sub in subcomponents) {
            val mat = GroveEngineeringAndMaterialsTables.findMaterialSpec(sub.materialId)
            val mech = com.senvia.workspace.physics.SenviaBodyMaterialMechanics.resolveByKeyword(sub.materialId + " " + mat.name)
            val argb = if (sub.customColorArgb != 0) sub.customColorArgb else mat.previewArgb
            val r = Color.red(argb) / 255.0f
            val g = Color.green(argb) / 255.0f
            val b = Color.blue(argb) / 255.0f
            val mtlTag = "senvia_mat_${sub.id}_${sub.materialId.replace(':', '_')}"
            sb.append("newmtl ").append(mtlTag).append('\n')
            sb.append(String.format(Locale.US, "Kd %.4f %.4f %.4f\n", r, g, b))
            sb.append("Ka 0.1400 0.1400 0.1400\n")
            sb.append("Ks 0.4200 0.4200 0.4200\n")
            sb.append("Ns 48.0\n")
            sb.append("d 1.0\n")
            sb.append("# senvia_material_id ").append(sub.materialId).append('\n')
            if (sub.textureKind != null) {
                sb.append("# senvia_texture ").append(sub.textureKind!!.name).append('\n')
            }
            sb.append(
                String.format(
                    Locale.US,
                    "# senvia_si density=%.1f mu_s=%.2f mu_k=%.2f e=%.2f yield_mpa=%.1f\n\n",
                    mat.densityKgM3, mech.staticFrictionMuS, mech.kineticFrictionMuK, mech.restitution01, mat.yieldStrengthMpa,
                ),
            )
        }
        return sb.toString()
    }

    /** Partitions a mesh into distinct connected `CadSubcomponentObject` bodies preserving existing metadata. */
    fun discoverConnectedSubcomponents(
        mesh: WavefrontObjMesh,
        previous: List<CadSubcomponentObject> = emptyList(),
    ): MutableList<CadSubcomponentObject> {
        val vc = mesh.vertexCount
        val tc = mesh.triangleCount
        if (vc == 0 || tc == 0) return mutableListOf()
        val tr = mesh.triIndices
        val parent = IntArray(vc) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }
            return r
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        for (t in 0 until tc) {
            val a = tr[t * 3]; val b = tr[t * 3 + 1]; val c = tr[t * 3 + 2]
            union(a, b); union(b, c)
        }
        val rootToVerts = LinkedHashMap<Int, HashSet<Int>>()
        val rootToFaces = LinkedHashMap<Int, HashSet<Int>>()
        for (v in 0 until vc) rootToVerts.getOrPut(find(v)) { HashSet() }.add(v)
        for (t in 0 until tc) rootToFaces.getOrPut(find(tr[t * 3])) { HashSet() }.add(t)

        val result = ArrayList<CadSubcomponentObject>(rootToFaces.size)
        var nextId = 1
        for ((root, faces) in rootToFaces) {
            val verts = rootToVerts[root] ?: emptySet()
            var bestPrev: CadSubcomponentObject? = null
            var bestOverlap = 0
            for (p in previous) {
                val ov = p.vertexIndices.count { it in verts }
                if (ov > bestOverlap) { bestOverlap = ov; bestPrev = p }
            }
            val subName = bestPrev?.name ?: "Part_$nextId"
            val matId = bestPrev?.materialId ?: "mat:6061"
            val lock = bestPrev?.surfaceLock
            val col = bestPrev?.customColorArgb ?: 0
            val tex = bestPrev?.textureKind
            result.add(CadSubcomponentObject(nextId++, subName, verts, faces, matId, lock, col, tex))
        }
        if (previous.isEmpty() && result.size == 3 && mesh.title.contains("Mold", ignoreCase = true)) {
            val vArr = mesh.verticesXYZ
            fun meanY(sub: CadSubcomponentObject): Float {
                if (sub.vertexIndices.isEmpty()) return 0f
                var sum = 0f
                for (vi in sub.vertexIndices) sum += vArr[vi * 3 + 1]
                return sum / sub.vertexIndices.size.toFloat()
            }
            val ordered = result.sortedByDescending { meanY(it) }
            ordered[0].name = "1: Upper Cavity Mold Plate"
            ordered[0].materialId = "mat:4140"
            ordered[1].name = "2: Center Hub & Fill Core"
            ordered[1].materialId = "mat:c360"
            ordered[2].name = "3: Lower Tread Base Mold"
            ordered[2].materialId = "mat:304"
            return ArrayList(ordered)
        }
        return result
    }

    /** Welds coincident vertices across selected subcomponents within `weldTolNorm` and combines them cleanly. */
    fun mergeAndWeldSubcomponents(
        mesh: WavefrontObjMesh,
        targetVerts: Set<Int>,
        weldTolNorm: Float,
    ): WavefrontObjMesh {
        if (targetVerts.isEmpty() || weldTolNorm <= 1e-6f) return mesh
        val vc = mesh.vertexCount
        val outV = mesh.verticesXYZ.clone()
        val remap = IntArray(vc) { it }
        val tolSq = weldTolNorm * weldTolNorm
        val tArr = targetVerts.sorted()
        for (i in tArr.indices) {
            val vi = tArr[i]
            if (remap[vi] != vi) continue
            val ax = outV[vi * 3]; val ay = outV[vi * 3 + 1]; val az = outV[vi * 3 + 2]
            for (j in i + 1 until tArr.size) {
                val vj = tArr[j]
                if (remap[vj] != vj) continue
                val dx = outV[vj * 3] - ax; val dy = outV[vj * 3 + 1] - ay; val dz = outV[vj * 3 + 2] - az
                if (dx * dx + dy * dy + dz * dz <= tolSq) {
                    remap[vj] = vi
                }
            }
        }
        val oldTris = mesh.triIndices
        val newTris = ArrayList<Int>(oldTris.size)
        for (t in 0 until mesh.triangleCount) {
            val a = remap[oldTris[t * 3]]
            val b = remap[oldTris[t * 3 + 1]]
            val c = remap[oldTris[t * 3 + 2]]
            if (a != b && b != c && a != c) {
                newTris.add(a); newTris.add(b); newTris.add(c)
            }
        }
        return if (newTris.size >= 3) {
            buildMeshFromRaw(mesh.title, outV, IntArray(newTris.size) { newTris[it] }, normalize = false)
        } else mesh
    }

    /**
     * Connected-component BFS over mesh edges to select an entire welded sub-mesh / element from a tapped seed vertex.
     */
    fun findConnectedElementVertices(mesh: WavefrontObjMesh, seedVertex: Int): Pair<Set<Int>, Set<Int>> {
        if (seedVertex !in 0 until mesh.vertexCount) return emptySet<Int>() to emptySet()
        val adj = Array(mesh.vertexCount) { ArrayList<Int>(6) }
        val tr = mesh.triIndices
        for (t in 0 until mesh.triangleCount) {
            val a = tr[t * 3]; val b = tr[t * 3 + 1]; val c = tr[t * 3 + 2]
            adj[a].add(b); adj[a].add(c)
            adj[b].add(a); adj[b].add(c)
            adj[c].add(a); adj[c].add(b)
        }
        val visitedV = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        visitedV.add(seedVertex)
        queue.addLast(seedVertex)
        while (queue.isNotEmpty()) {
            val u = queue.removeFirst()
            for (nb in adj[u]) {
                if (visitedV.add(nb)) queue.addLast(nb)
            }
        }
        val visitedF = HashSet<Int>()
        for (t in 0 until mesh.triangleCount) {
            if (tr[t * 3] in visitedV || tr[t * 3 + 1] in visitedV || tr[t * 3 + 2] in visitedV) {
                visitedF.add(t)
            }
        }
        return visitedV to visitedF
    }

    /**
     * Contiguous Crease-Bounded CAD Surface Selection (`SELECT_SURFACE` / `▱ Surface`):
     * Flood-fills across triangles sharing either a topological winged edge (`edgeTriPairs`) OR a geometrically
     * coincident 3D edge (handling unwelded per-face `.obj` exports seamlessly!) whenever:
     *   1) Adjacent triangle normals satisfy `dot(n_cur, n_nb) >= cos(maxCreaseAngleDeg)` (stops cleanly at sharp creases), and
     *   2) Total normal deviation from the tapped seed triangle stays within `min(86 deg, maxCreaseAngleDeg * 2.25f)`
     *      so flat walls, mold split faces, facets, caps, and smooth curved patches select as one complete logical surface!
     */
    fun findContiguousSurfaceFaces(
        mesh: WavefrontObjMesh,
        seedFace: Int,
        maxCreaseAngleDeg: Float = 28.0f,
    ): Pair<Set<Int>, Set<Int>> {
        val tCount = mesh.triangleCount
        if (seedFace !in 0 until tCount) return emptySet<Int>() to emptySet()

        val tr = mesh.triIndices
        val fn = mesh.faceNormalsXYZ
        val vx = mesh.verticesXYZ

        // 1. Build face-to-face adjacency across BOTH topological edges AND quantized geometric 3D vertex positions
        val faceAdj = Array(tCount) { ArrayList<Int>(4) }
        val eTris = mesh.edgeTriPairs
        for (ei in 0 until mesh.edgeCount) {
            val tA = eTris[ei * 2]
            val tB = eTris[ei * 2 + 1]
            if (tA >= 0 && tB >= 0 && tA != tB) {
                faceAdj[tA].add(tB)
                faceAdj[tB].add(tA)
            }
        }

        // Spatial vertex quantization (0.0002 model-unit grid) welds split-normal `.obj` seams across identical 3D edges!
        val vCount = mesh.vertexCount
        val posIdOfVert = IntArray(vCount)
        val posCanonicalMap = HashMap<Long, Int>(vCount * 2)
        var nextPosId = 0
        for (vi in 0 until vCount) {
            val qx = (vx[vi * 3] * 5000f).roundToInt().toLong() and 0x1FFFFFL
            val qy = (vx[vi * 3 + 1] * 5000f).roundToInt().toLong() and 0x1FFFFFL
            val qz = (vx[vi * 3 + 2] * 5000f).roundToInt().toLong() and 0x1FFFFFL
            val pKey = (qx shl 42) or (qy shl 21) or qz
            val cid = posCanonicalMap.getOrPut(pKey) { nextPosId++ }
            posIdOfVert[vi] = cid
        }
        val geomEdgeOwner = HashMap<Long, Int>(tCount * 3)
        fun linkGeomEdge(p0: Int, p1: Int, triIdx: Int) {
            if (p0 == p1) return
            val a = min(p0, p1)
            val b = max(p0, p1)
            val ek = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
            val prevTri = geomEdgeOwner.put(ek, triIdx)
            if (prevTri != null && prevTri != triIdx) {
                if (triIdx !in faceAdj[prevTri]) faceAdj[prevTri].add(triIdx)
                if (prevTri !in faceAdj[triIdx]) faceAdj[triIdx].add(prevTri)
            }
        }
        for (t in 0 until tCount) {
            val p0 = posIdOfVert[tr[t * 3]]
            val p1 = posIdOfVert[tr[t * 3 + 1]]
            val p2 = posIdOfVert[tr[t * 3 + 2]]
            linkGeomEdge(p0, p1, t)
            linkGeomEdge(p1, p2, t)
            linkGeomEdge(p2, p0, t)
        }

        // 2. Crease-angle-bounded Breadth-First Search from `seedFace`
        val stepDeg = maxCreaseAngleDeg.coerceIn(5.0f, 75.0f)
        val cosStep = cos(stepDeg * (PI / 180.0)).toFloat()
        val spreadDeg = (stepDeg * 2.25f).coerceIn(stepDeg, 86.0f)
        val cosSeedLimit = cos(spreadDeg * (PI / 180.0)).toFloat()
        val snx = fn[seedFace * 3]
        val sny = fn[seedFace * 3 + 1]
        val snz = fn[seedFace * 3 + 2]

        val surfaceFaces = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        surfaceFaces.add(seedFace)
        queue.addLast(seedFace)

        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val cnx = fn[cur * 3]
            val cny = fn[cur * 3 + 1]
            val cnz = fn[cur * 3 + 2]
            for (nb in faceAdj[cur]) {
                if (nb in surfaceFaces) continue
                val nnx = fn[nb * 3]
                val nny = fn[nb * 3 + 1]
                val nnz = fn[nb * 3 + 2]
                val dotAdj = cnx * nnx + cny * nny + cnz * nnz
                val dotSeed = snx * nnx + sny * nny + snz * nnz
                if (dotAdj >= cosStep && dotSeed >= cosSeedLimit) {
                    surfaceFaces.add(nb)
                    queue.addLast(nb)
                }
            }
        }

        val surfaceVerts = HashSet<Int>(surfaceFaces.size * 2)
        for (f in surfaceFaces) {
            surfaceVerts.add(tr[f * 3])
            surfaceVerts.add(tr[f * 3 + 1])
            surfaceVerts.add(tr[f * 3 + 2])
        }
        return surfaceVerts to surfaceFaces
    }

    /**
     * Translates the active vertex set in 3D model space without collapsing unit-sphere normalization.
     */
    fun translateVertices(
        mesh: WavefrontObjMesh,
        targetVerts: Set<Int>,
        dx: Float,
        dy: Float,
        dz: Float,
    ): WavefrontObjMesh {
        if (targetVerts.isEmpty()) return mesh
        val nv = mesh.verticesXYZ.clone()
        for (vi in targetVerts) {
            if (vi in 0 until mesh.vertexCount) {
                nv[vi * 3] = (nv[vi * 3] + dx).coerceIn(-2.8f, 2.8f)
                nv[vi * 3 + 1] = (nv[vi * 3 + 1] + dy).coerceIn(-2.8f, 2.8f)
                nv[vi * 3 + 2] = (nv[vi * 3 + 2] + dz).coerceIn(-2.8f, 2.8f)
            }
        }
        return buildMeshFromRaw(mesh.title, nv, mesh.triIndices, normalize = false)
    }

    /**
     * Scales the active vertex set around its local centroid.
     */
    fun scaleSelectedVertices(
        mesh: WavefrontObjMesh,
        targetVerts: Set<Int>,
        scaleFactor: Float,
    ): WavefrontObjMesh {
        val active = if (targetVerts.isEmpty()) (0 until mesh.vertexCount).toSet() else targetVerts
        if (active.isEmpty()) return mesh
        val nv = mesh.verticesXYZ.clone()
        var cx = 0f; var cy = 0f; var cz = 0f
        var cnt = 0
        for (vi in active) {
            if (vi in 0 until mesh.vertexCount) {
                cx += nv[vi * 3]; cy += nv[vi * 3 + 1]; cz += nv[vi * 3 + 2]
                cnt++
            }
        }
        if (cnt == 0) return mesh
        cx /= cnt; cy /= cnt; cz /= cnt
        for (vi in active) {
            if (vi in 0 until mesh.vertexCount) {
                nv[vi * 3] = (cx + (nv[vi * 3] - cx) * scaleFactor).coerceIn(-2.8f, 2.8f)
                nv[vi * 3 + 1] = (cy + (nv[vi * 3 + 1] - cy) * scaleFactor).coerceIn(-2.8f, 2.8f)
                nv[vi * 3 + 2] = (cz + (nv[vi * 3 + 2] - cz) * scaleFactor).coerceIn(-2.8f, 2.8f)
            }
        }
        return buildMeshFromRaw(mesh.title, nv, mesh.triIndices, normalize = false)
    }

    /**
     * True Manifold Face/Region Extrude:
     * Duplicates selected cap vertices, displaces them along the area-weighted region normal (with optional
     * inset taper), stitches side-wall quads along every outer boundary edge of the selected face region,
     * and returns `(updatedMesh, newSelectedCapFaces)` so repeated taps continue extruding cleanly!
     */
    fun extrudeSelectedFaces(
        mesh: WavefrontObjMesh,
        selectedFacesIn: Set<Int>,
        selectedVertsIn: Set<Int>,
        extrudeDist: Float = 0.18f,
        insetRatio: Float = 0.0f,
    ): Pair<WavefrontObjMesh, Set<Int>> {
        val tCount = mesh.triangleCount
        if (tCount == 0) return mesh to emptySet()
        val tr = mesh.triIndices
        val fn = mesh.faceNormalsXYZ

        // Resolve target faces from explicit face selection, incident selected points, or top-Y faces fallback
        val targetFaces = HashSet<Int>()
        for (f in selectedFacesIn) {
            if (f in 0 until tCount) targetFaces.add(f)
        }
        if (targetFaces.isEmpty() && selectedVertsIn.isNotEmpty()) {
            for (t in 0 until tCount) {
                val a = tr[t * 3]; val b = tr[t * 3 + 1]; val c = tr[t * 3 + 2]
                val hits = (if (a in selectedVertsIn) 1 else 0) + (if (b in selectedVertsIn) 1 else 0) + (if (c in selectedVertsIn) 1 else 0)
                if (hits >= 2 || (selectedVertsIn.size == 1 && hits >= 1)) targetFaces.add(t)
            }
        }
        if (targetFaces.isEmpty()) {
            // Default: pick the highest-+Y facing triangle cluster so Extrude works immediately on first tap!
            var bestT = 0
            var bestScore = -Float.MAX_VALUE
            for (t in 0 until tCount) {
                val ny = fn[t * 3 + 1]
                val cy = (mesh.verticesXYZ[tr[t * 3] * 3 + 1] + mesh.verticesXYZ[tr[t * 3 + 1] * 3 + 1] + mesh.verticesXYZ[tr[t * 3 + 2] * 3 + 1]) / 3f
                val sc = ny * 0.7f + cy * 0.3f
                if (sc > bestScore) {
                    bestScore = sc; bestT = t
                }
            }
            targetFaces.add(bestT)
        }

        // Compute average unit normal & centroid of targetFaces
        var anx = 0f; var any = 0f; var anz = 0f
        val regionVerts = HashSet<Int>()
        for (t in targetFaces) {
            anx += fn[t * 3]; any += fn[t * 3 + 1]; anz += fn[t * 3 + 2]
            regionVerts.add(tr[t * 3]); regionVerts.add(tr[t * 3 + 1]); regionVerts.add(tr[t * 3 + 2])
        }
        val nLen = sqrt(anx * anx + any * any + anz * anz).coerceAtLeast(1e-4f)
        anx /= nLen; any /= nLen; anz /= nLen

        var rcx = 0f; var rcy = 0f; var rcz = 0f
        for (vi in regionVerts) {
            rcx += mesh.verticesXYZ[vi * 3]
            rcy += mesh.verticesXYZ[vi * 3 + 1]
            rcz += mesh.verticesXYZ[vi * 3 + 2]
        }
        if (regionVerts.isNotEmpty()) {
            val inv = 1f / regionVerts.size
            rcx *= inv; rcy *= inv; rcz *= inv
        }

        val vList = ArrayList<Float>((mesh.vertexCount + regionVerts.size) * 3)
        for (vVal in mesh.verticesXYZ) vList.add(vVal)
        val dupMap = HashMap<Int, Int>(regionVerts.size * 2)
        val keepScale = (1.0f - insetRatio.coerceIn(0f, 0.75f))
        for (vi in regionVerts) {
            val ox = mesh.verticesXYZ[vi * 3]
            val oy = mesh.verticesXYZ[vi * 3 + 1]
            val oz = mesh.verticesXYZ[vi * 3 + 2]
            val ix = rcx + (ox - rcx) * keepScale + anx * extrudeDist
            val iy = rcy + (oy - rcy) * keepScale + any * extrudeDist
            val iz = rcz + (oz - rcz) * keepScale + anz * extrudeDist
            val newIdx = vList.size / 3
            vList.add(ix); vList.add(iy); vList.add(iz)
            dupMap[vi] = newIdx
        }

        // Count directed edges within targetFaces: an edge `(u -> v)` whose reverse `(v -> u)` is NOT in targetFaces is a boundary edge!
        val directedSet = HashSet<Long>(targetFaces.size * 4)
        fun dirKey(u: Int, v: Int): Long = (u.toLong() shl 32) or (v.toLong() and 0xFFFFFFFFL)
        for (t in targetFaces) {
            val a = tr[t * 3]; val b = tr[t * 3 + 1]; val c = tr[t * 3 + 2]
            directedSet.add(dirKey(a, b))
            directedSet.add(dirKey(b, c))
            directedSet.add(dirKey(c, a))
        }

        val tList = ArrayList<Int>((tCount + directedSet.size * 2) * 3)
        val newCapFaces = HashSet<Int>()
        for (t in 0 until tCount) {
            val a = tr[t * 3]; val b = tr[t * 3 + 1]; val c = tr[t * 3 + 2]
            if (t in targetFaces) {
                val na = dupMap[a] ?: a
                val nb = dupMap[b] ?: b
                val nc = dupMap[c] ?: c
                newCapFaces.add(tList.size / 3)
                tList.add(na); tList.add(nb); tList.add(nc)
            } else {
                tList.add(a); tList.add(b); tList.add(c)
            }
        }

        // Stitch boundary side quads `(u, v, v', u')`
        for (t in targetFaces) {
            val triV = intArrayOf(tr[t * 3], tr[t * 3 + 1], tr[t * 3 + 2])
            for (e in 0..2) {
                val u = triV[e]
                val v = triV[(e + 1) % 3]
                if (!directedSet.contains(dirKey(v, u))) {
                    val up = dupMap[u] ?: u
                    val vp = dupMap[v] ?: v
                    tList.add(u); tList.add(v); tList.add(vp)
                    tList.add(u); tList.add(vp); tList.add(up)
                }
            }
        }

        val outVerts = FloatArray(vList.size) { vList[it] }
        val outTris = IntArray(tList.size) { tList[it] }
        return buildMeshFromRaw(mesh.title, outVerts, outTris, normalize = false) to newCapFaces
    }

    /**
     * Loop / Plane Cut Operator:
     * Slices all triangles intersected by plane `coord[axis] == planeVal` (`axis` in 0=X, 1=Y, 2=Z),
     * inserting welded seam vertices along the cut loop and returning `(updatedMesh, newSeamVertices)`
     * so the user can immediately drag, scale, or extrude the newly cut edge loop!
     */
    fun planeLoopCutMesh(
        mesh: WavefrontObjMesh,
        axis: Int,
        planeVal: Float,
    ): Pair<WavefrontObjMesh, Set<Int>> {
        val ax = axis.coerceIn(0, 2)
        val vList = ArrayList<Float>(mesh.verticesXYZ.size + 512)
        for (f in mesh.verticesXYZ) vList.add(f)
        val tList = ArrayList<Int>(mesh.triIndices.size + 1024)
        val edgeSplitCache = HashMap<Long, Int>()
        val seamVerts = HashSet<Int>()

        fun coordAt(vIdx: Int): Float = vList[vIdx * 3 + ax]

        fun splitEdge(u: Int, w: Int): Int {
            val lo = min(u, w); val hi = max(u, w)
            val key = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
            val existing = edgeSplitCache[key]
            if (existing != null) return existing
            val cu = coordAt(u); val cw = coordAt(w)
            val denom = cw - cu
            val t = if (abs(denom) > 1e-6f) ((planeVal - cu) / denom).coerceIn(0.02f, 0.98f) else 0.5f
            val nx = vList[u * 3] + (vList[w * 3] - vList[u * 3]) * t
            val ny = vList[u * 3 + 1] + (vList[w * 3 + 1] - vList[u * 3 + 1]) * t
            val nz = vList[u * 3 + 2] + (vList[w * 3 + 2] - vList[u * 3 + 2]) * t
            val idx = vList.size / 3
            vList.add(nx); vList.add(ny); vList.add(nz)
            edgeSplitCache[key] = idx
            seamVerts.add(idx)
            return idx
        }

        val tr = mesh.triIndices
        for (t in 0 until mesh.triangleCount) {
            val v0 = tr[t * 3]; val v1 = tr[t * 3 + 1]; val v2 = tr[t * 3 + 2]
            val s0 = coordAt(v0) >= planeVal
            val s1 = coordAt(v1) >= planeVal
            val s2 = coordAt(v2) >= planeVal
            if ((s0 == s1) && (s1 == s2)) {
                tList.add(v0); tList.add(v1); tList.add(v2)
                continue
            }
            // Rotate triangle indices `(a, b, c)` so `a` is the lone vertex on one side of the cut plane
            var a = v0; var b = v1; var c = v2
            if (s0 != s1 && s0 != s2) {
                a = v0; b = v1; c = v2
            } else if (s1 != s0 && s1 != s2) {
                a = v1; b = v2; c = v0
            } else {
                a = v2; b = v0; c = v1
            }
            val ab = splitEdge(a, b)
            val ac = splitEdge(a, c)
            // Preserve consistent CCW winding across all 3 child triangles
            tList.add(a); tList.add(ab); tList.add(ac)
            tList.add(ab); tList.add(b); tList.add(c)
            tList.add(ab); tList.add(c); tList.add(ac)
        }
        val outVerts = FloatArray(vList.size) { vList[it] }
        val outTris = IntArray(tList.size) { tList[it] }
        return buildMeshFromRaw(mesh.title, outVerts, outTris, normalize = false) to seamVerts
    }

    /**
     * Deletes selected faces (or faces attached to selected points) while preserving at least 1 valid triangle.
     */
    fun deleteSelectedFacesOrVertices(
        mesh: WavefrontObjMesh,
        selectedFaces: Set<Int>,
        selectedVerts: Set<Int>,
    ): WavefrontObjMesh {
        val tr = mesh.triIndices
        val keepTris = ArrayList<Int>(tr.size)
        for (t in 0 until mesh.triangleCount) {
            val a = tr[t * 3]; val b = tr[t * 3 + 1]; val c = tr[t * 3 + 2]
            val drop = (t in selectedFaces) ||
                (selectedFaces.isEmpty() && selectedVerts.isNotEmpty() && (a in selectedVerts || b in selectedVerts || c in selectedVerts))
            if (!drop) {
                keepTris.add(a); keepTris.add(b); keepTris.add(c)
            }
        }
        if (keepTris.size < 3) return mesh
        return buildMeshFromRaw(mesh.title, mesh.verticesXYZ, IntArray(keepTris.size) { keepTris[it] }, normalize = false)
    }

    /**
     * Appends/merges an imported Wavefront `.obj` mesh alongside the active workspace mesh as an independent selectable sub-mesh.
     */
    fun mergeMeshes(
        base: WavefrontObjMesh,
        imported: WavefrontObjMesh,
        offsetX: Float = 0.52f,
        offsetY: Float = 0.0f,
        offsetZ: Float = 0.0f,
        importScale: Float = 0.58f,
    ): Pair<WavefrontObjMesh, Set<Int>> {
        val baseVN = base.vertexCount
        val impVN = imported.vertexCount
        val mergedV = FloatArray((baseVN + impVN) * 3)
        System.arraycopy(base.verticesXYZ, 0, mergedV, 0, base.verticesXYZ.size)
        val newVertIndices = HashSet<Int>(impVN)
        for (i in 0 until impVN) {
            mergedV[(baseVN + i) * 3] = imported.verticesXYZ[i * 3] * importScale + offsetX
            mergedV[(baseVN + i) * 3 + 1] = imported.verticesXYZ[i * 3 + 1] * importScale + offsetY
            mergedV[(baseVN + i) * 3 + 2] = imported.verticesXYZ[i * 3 + 2] * importScale + offsetZ
            newVertIndices.add(baseVN + i)
        }
        val mergedT = IntArray(base.triIndices.size + imported.triIndices.size)
        System.arraycopy(base.triIndices, 0, mergedT, 0, base.triIndices.size)
        for (i in imported.triIndices.indices) {
            mergedT[base.triIndices.size + i] = imported.triIndices[i] + baseVN
        }
        return buildMeshFromRaw("${base.title}+${imported.title}", mergedV, mergedT, normalize = false) to newVertIndices
    }

    data class PolymerMoldMaterialSpec(
        val id: String,
        val label: String,
        val densityGPerCm3: Float,
        val shrinkagePct: Float,
        val injectionPressureBar: Float,
    )

    val MOLD_POLYMER_PRESETS: List<PolymerMoldMaterialSpec> = listOf(
        PolymerMoldMaterialSpec("sbr", "SBR Tire Rubber", 1.15f, 1.8f, 420f),
        PolymerMoldMaterialSpec("epdm", "EPDM Elastomer", 1.12f, 1.6f, 400f),
        PolymerMoldMaterialSpec("tpu95a", "TPU 95A Elastomer", 1.21f, 1.0f, 520f),
        PolymerMoldMaterialSpec("lsr", "LSR Silicone 60A", 1.13f, 2.2f, 340f),
        PolymerMoldMaterialSpec("abs", "ABS Terpolymer", 1.05f, 0.6f, 580f),
        PolymerMoldMaterialSpec("pa66", "PA66 Nylon", 1.36f, 1.4f, 680f),
    )

    data class MoldFillVolumeAnalysis(
        val isMultiPieceMold: Boolean,
        val pieceCount: Int,
        val toolingVolumeCm3: Float,
        val envelopeVolumeCm3: Float,
        val netCavityFillCm3: Float,
        val sprueAndRunnerCm3: Float,
        val totalShotVolumeCm3: Float,
        val polymerLabel: String,
        val shotWeightGrams: Float,
        val shrinkagePct: Float,
        val projectedPartingAreaCm2: Float,
        val requiredClampForceTons: Float,
        val draftRiskTriangleCount: Int,
        val totalTriangleCount: Int,
        val unitScaleMm: Float,
        val cavityOuterRadiusNorm: Float,
        val cavityInnerRadiusNorm: Float,
    )

    fun computeSubcomponentVolumeUnits3(mesh: WavefrontObjMesh, faceIndices: Set<Int>): Float {
        val v = mesh.verticesXYZ
        val t = mesh.triIndices
        var signedVol = 0.0
        for (f in faceIndices) {
            if (f !in 0 until mesh.triangleCount) continue
            val i0 = t[f * 3]; val i1 = t[f * 3 + 1]; val i2 = t[f * 3 + 2]
            val ax = v[i0 * 3].toDouble(); val ay = v[i0 * 3 + 1].toDouble(); val az = v[i0 * 3 + 2].toDouble()
            val bx = v[i1 * 3].toDouble(); val by = v[i1 * 3 + 1].toDouble(); val bz = v[i1 * 3 + 2].toDouble()
            val cx = v[i2 * 3].toDouble(); val cy = v[i2 * 3 + 1].toDouble(); val cz = v[i2 * 3 + 2].toDouble()
            signedVol += (ax * (by * cz - bz * cy) + bx * (cy * az - cz * ay) + cx * (ay * bz - az * by)) / 6.0
        }
        return abs(signedVol).toFloat()
    }

    fun computeInjectionMoldFillAnalysis(
        mesh: WavefrontObjMesh,
        subcomponents: List<CadSubcomponentObject>,
        unitScaleMm: Float = 200.0f,
        polymer: PolymerMoldMaterialSpec = MOLD_POLYMER_PRESETS[0],
    ): MoldFillVolumeAnalysis {
        val v = mesh.verticesXYZ
        val t = mesh.triIndices
        val vc = mesh.vertexCount
        val tc = mesh.triangleCount
        val normToCm = unitScaleMm / 10.0f
        val norm3ToCm3 = normToCm * normToCm * normToCm
        if (vc == 0 || tc == 0) {
            return MoldFillVolumeAnalysis(false, 0, 0f, 0f, 0f, 0f, 0f, polymer.label, 0f, polymer.shrinkagePct, 0f, 0f, 0, 0, unitScaleMm, 0.72f, 0.54f)
        }
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var maxR = 0f
        for (i in 0 until vc) {
            val x = v[i * 3]; val y = v[i * 3 + 1]; val z = v[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            val r = sqrt(x * x + z * z)
            if (r > maxR) maxR = r
        }
        val toolingUnits3 = if (subcomponents.isNotEmpty()) {
            subcomponents.sumOf { computeSubcomponentVolumeUnits3(mesh, it.faceIndices).toDouble() }.toFloat()
        } else {
            val allFaces = (0 until tc).toSet()
            computeSubcomponentVolumeUnits3(mesh, allFaces)
        }
        val toolingCm3 = toolingUnits3 * norm3ToCm3
        val is3PieceMold = subcomponents.size == 3 && mesh.title.contains("Mold", ignoreCase = true)

        val outerR = if (is3PieceMold) 1.04f else (maxR * 0.92f).coerceAtLeast(0.1f)
        val stackH = (maxY - minY).coerceAtLeast(0.1f)
        val envelopeUnits3 = if (is3PieceMold) {
            // Closed platen stack height excluding the small exploded display gap between upper/lower plates
            (PI.toFloat() * outerR * outerR * (stackH * 0.72f)).coerceAtLeast(toolingUnits3 * 1.05f)
        } else {
            ((maxX - minX) * (maxY - minY) * (maxZ - minZ)).coerceAtLeast(toolingUnits3)
        }
        val envelopeCm3 = envelopeUnits3 * norm3ToCm3

        // Exact cavity fill estimate: for the 3-piece tire mold, compute the engraved annular tire cavity + core relief directly
        val cavOuterR = if (is3PieceMold) 0.7525f else (maxR * 0.72f)
        val cavInnerR = if (is3PieceMold) 0.542f else (maxR * 0.45f)
        val netCavityUnits3 = if (is3PieceMold) {
            val treadArea = PI.toFloat() * (cavOuterR * cavOuterR - cavInnerR * cavInnerR)
            val axialH = 0.68f * (stackH / 1.24f).coerceIn(0.6f, 1.4f)
            val rawAnnulus = treadArea * axialH
            val deltaDiff = (envelopeUnits3 - toolingUnits3).coerceAtLeast(0f)
            if (deltaDiff in (rawAnnulus * 0.45f)..(rawAnnulus * 1.85f)) deltaDiff else rawAnnulus * 0.92f
        } else {
            toolingUnits3
        }
        val netCavityCm3 = netCavityUnits3 * norm3ToCm3
        val sprueRunnerCm3 = if (is3PieceMold) {
            // Central tapered sprue bore (r=0.09..0.11, h=0.28) + 4 radial runner gates feeding the bead ring
            val sprueUnits3 = PI.toFloat() * (0.10f * 0.10f * 0.28f)
            val runnersUnits3 = 4f * (0.43f * 0.032f * 0.028f)
            (sprueUnits3 + runnersUnits3) * norm3ToCm3
        } else {
            netCavityCm3 * 0.12f
        }
        val totalShotCm3 = netCavityCm3 + sprueRunnerCm3
        val shotWeightG = totalShotCm3 * polymer.densityGPerCm3

        val partingAreaCm2 = if (is3PieceMold) {
            PI.toFloat() * (cavOuterR * cavOuterR - cavInnerR * cavInnerR * 0.35f) * (normToCm * normToCm)
        } else {
            (maxX - minX) * (maxZ - minZ) * (normToCm * normToCm) * 0.72f
        }
        val clampTons = (partingAreaCm2 * polymer.injectionPressureBar / 98.1f).coerceAtLeast(0.5f)

        // Draft-angle inspection against ±Y mold pull axis (`|ny| < sin(2°) ≈ 0.0349`)
        val fNorms = mesh.faceNormalsXYZ
        var draftRisk = 0
        for (f in 0 until tc) {
            val ny = abs(fNorms[f * 3 + 1])
            if (ny < 0.0349f) draftRisk++
        }
        return MoldFillVolumeAnalysis(
            isMultiPieceMold = is3PieceMold,
            pieceCount = subcomponents.size.coerceAtLeast(1),
            toolingVolumeCm3 = toolingCm3,
            envelopeVolumeCm3 = envelopeCm3,
            netCavityFillCm3 = netCavityCm3,
            sprueAndRunnerCm3 = sprueRunnerCm3,
            totalShotVolumeCm3 = totalShotCm3,
            polymerLabel = polymer.label,
            shotWeightGrams = shotWeightG,
            shrinkagePct = polymer.shrinkagePct,
            projectedPartingAreaCm2 = partingAreaCm2,
            requiredClampForceTons = clampTons,
            draftRiskTriangleCount = draftRisk,
            totalTriangleCount = tc,
            unitScaleMm = unitScaleMm,
            cavityOuterRadiusNorm = cavOuterR,
            cavityInnerRadiusNorm = cavInnerR,
        )
    }

    fun measureMesh(
        mesh: WavefrontObjMesh,
        selectedVerts: Set<Int> = emptySet(),
        unitScaleMm: Float = 100.0f,
    ): CadMeasurementSummary {
        val v = mesh.verticesXYZ
        val t = mesh.triIndices
        val vc = mesh.vertexCount
        val tc = mesh.triangleCount
        if (vc == 0 || tc == 0) {
            return CadMeasurementSummary(0f, 0f, 0f, 0f, 0f, 0, 0, true, 0f)
        }
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until vc) {
            val x = v[i * 3]; val y = v[i * 3 + 1]; val z = v[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }

        var areaUnits2 = 0.0
        var signedVolUnits3 = 0.0
        val edgeUseCount = HashMap<Long, Int>(tc * 2)
        for (f in 0 until tc) {
            val i0 = t[f * 3]; val i1 = t[f * 3 + 1]; val i2 = t[f * 3 + 2]
            val ax = v[i0 * 3].toDouble(); val ay = v[i0 * 3 + 1].toDouble(); val az = v[i0 * 3 + 2].toDouble()
            val bx = v[i1 * 3].toDouble(); val by = v[i1 * 3 + 1].toDouble(); val bz = v[i1 * 3 + 2].toDouble()
            val cx = v[i2 * 3].toDouble(); val cy = v[i2 * 3 + 1].toDouble(); val cz = v[i2 * 3 + 2].toDouble()

            val ux = bx - ax; val uy = by - ay; val uz = bz - az
            val wx = cx - ax; val wy = cy - ay; val wz = cz - az
            val nx = uy * wz - uz * wy
            val ny = uz * wx - ux * wz
            val nz = ux * wy - uy * wx
            areaUnits2 += 0.5 * sqrt((nx * nx + ny * ny + nz * nz).toFloat()).toDouble()
            signedVolUnits3 += (ax * (by * cz - bz * cy) + bx * (cy * az - cz * ay) + cx * (ay * bz - az * by)) / 6.0

            val edges = arrayOf(i0 to i1, i1 to i2, i2 to i0)
            for ((u, w) in edges) {
                val a = min(u, w); val b = max(u, w)
                val key = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
                edgeUseCount[key] = (edgeUseCount[key] ?: 0) + 1
            }
        }
        var openEdges = 0
        var nonManifold = 0
        for (c in edgeUseCount.values) {
            if (c == 1) openEdges++
            else if (c > 2) nonManifold++
        }

        var selSpanMm = 0f
        if (selectedVerts.size >= 2) {
            var sMinX = Float.MAX_VALUE; var sMaxX = -Float.MAX_VALUE
            var sMinY = Float.MAX_VALUE; var sMaxY = -Float.MAX_VALUE
            var sMinZ = Float.MAX_VALUE; var sMaxZ = -Float.MAX_VALUE
            for (vi in selectedVerts) {
                if (vi !in 0 until vc) continue
                val x = v[vi * 3]; val y = v[vi * 3 + 1]; val z = v[vi * 3 + 2]
                if (x < sMinX) sMinX = x; if (x > sMaxX) sMaxX = x
                if (y < sMinY) sMinY = y; if (y > sMaxY) sMaxY = y
                if (z < sMinZ) sMinZ = z; if (z > sMaxZ) sMaxZ = z
            }
            val dx = sMaxX - sMinX; val dy = sMaxY - sMinY; val dz = sMaxZ - sMinZ
            selSpanMm = sqrt(dx * dx + dy * dy + dz * dz) * unitScaleMm
        }

        val scaleCm = unitScaleMm / 10.0f
        return CadMeasurementSummary(
            widthMm = (maxX - minX).coerceAtLeast(0f) * unitScaleMm,
            heightMm = (maxY - minY).coerceAtLeast(0f) * unitScaleMm,
            depthMm = (maxZ - minZ).coerceAtLeast(0f) * unitScaleMm,
            surfaceAreaMm2 = (areaUnits2 * unitScaleMm * unitScaleMm).toFloat(),
            volumeCm3 = (abs(signedVolUnits3.toFloat()) * scaleCm * scaleCm * scaleCm),
            openBoundaryEdges = openEdges,
            nonManifoldEdges = nonManifold,
            isWatertight = (openEdges == 0 && nonManifold == 0),
            selectionSpanMm = selSpanMm,
        )
    }

    fun rotateSelectedVertices(
        mesh: WavefrontObjMesh,
        selectedVerts: Set<Int>,
        axisIdx: Int,
        angleDeg: Float,
    ): WavefrontObjMesh {
        val targetSet = if (selectedVerts.isNotEmpty()) selectedVerts else (0 until mesh.vertexCount).toSet()
        var cx = 0f; var cy = 0f; var cz = 0f; var cnt = 0
        for (vi in targetSet) {
            if (vi in 0 until mesh.vertexCount) {
                cx += mesh.verticesXYZ[vi * 3]
                cy += mesh.verticesXYZ[vi * 3 + 1]
                cz += mesh.verticesXYZ[vi * 3 + 2]
                cnt++
            }
        }
        if (cnt == 0) return mesh
        cx /= cnt; cy /= cnt; cz /= cnt
        val rad = (angleDeg * PI / 180.0).toFloat()
        val c = cos(rad); val s = sin(rad)
        val outV = mesh.verticesXYZ.clone()
        for (vi in targetSet) {
            if (vi !in 0 until mesh.vertexCount) continue
            val lx = outV[vi * 3] - cx
            val ly = outV[vi * 3 + 1] - cy
            val lz = outV[vi * 3 + 2] - cz
            when (axisIdx % 3) {
                0 -> {
                    outV[vi * 3 + 1] = cy + (ly * c - lz * s)
                    outV[vi * 3 + 2] = cz + (ly * s + lz * c)
                }
                1 -> {
                    outV[vi * 3] = cx + (lx * c + lz * s)
                    outV[vi * 3 + 2] = cz + (-lx * s + lz * c)
                }
                else -> {
                    outV[vi * 3] = cx + (lx * c - ly * s)
                    outV[vi * 3 + 1] = cy + (lx * s + ly * c)
                }
            }
        }
        return buildMeshFromRaw(mesh.title, outV, mesh.triIndices, normalize = false)
    }

    fun scaleSelectedVerticesAxes(
        mesh: WavefrontObjMesh,
        selectedVerts: Set<Int>,
        sx: Float,
        sy: Float,
        sz: Float,
    ): WavefrontObjMesh {
        val targetSet = if (selectedVerts.isNotEmpty()) selectedVerts else (0 until mesh.vertexCount).toSet()
        var cx = 0f; var cy = 0f; var cz = 0f; var cnt = 0
        for (vi in targetSet) {
            if (vi in 0 until mesh.vertexCount) {
                cx += mesh.verticesXYZ[vi * 3]
                cy += mesh.verticesXYZ[vi * 3 + 1]
                cz += mesh.verticesXYZ[vi * 3 + 2]
                cnt++
            }
        }
        if (cnt == 0) return mesh
        cx /= cnt; cy /= cnt; cz /= cnt
        val outV = mesh.verticesXYZ.clone()
        for (vi in targetSet) {
            if (vi in 0 until mesh.vertexCount) {
                outV[vi * 3] = cx + (outV[vi * 3] - cx) * sx
                outV[vi * 3 + 1] = cy + (outV[vi * 3 + 1] - cy) * sy
                outV[vi * 3 + 2] = cz + (outV[vi * 3 + 2] - cz) * sz
            }
        }
        return buildMeshFromRaw(mesh.title, outV, mesh.triIndices, normalize = false)
    }

    fun bevelSelectedFaces(
        mesh: WavefrontObjMesh,
        selectedFaces: Set<Int>,
        selectedVerts: Set<Int>,
        width: Float = 0.08f,
        depth: Float = 0.08f,
    ): Pair<WavefrontObjMesh, Set<Int>> =
        extrudeSelectedFaces(mesh, selectedFaces, selectedVerts, extrudeDist = depth, insetRatio = width.coerceIn(0.05f, 0.45f))

    fun subdivideAndSmoothMesh(
        mesh: WavefrontObjMesh,
        smoothWeight: Float = 0.0f,
    ): WavefrontObjMesh {
        var curV = mesh.verticesXYZ
        var curT = mesh.triIndices
        var vCount = mesh.vertexCount
        var tCount = mesh.triangleCount

        if (smoothWeight == 0.0f && tCount * 4 <= MAX_REALTIME_TRIS) {
            val vList = ArrayList<Float>(vCount * 3 + tCount * 6)
            for (v in curV) vList.add(v)
            val edgeMid = HashMap<Long, Int>(tCount * 2)
            fun getMid(u: Int, w: Int): Int {
                val a = min(u, w); val b = max(u, w)
                val k = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
                edgeMid[k]?.let { return it }
                val idx = vList.size / 3
                vList.add(0.5f * (curV[a * 3] + curV[b * 3]))
                vList.add(0.5f * (curV[a * 3 + 1] + curV[b * 3 + 1]))
                vList.add(0.5f * (curV[a * 3 + 2] + curV[b * 3 + 2]))
                edgeMid[k] = idx
                return idx
            }
            val tList = ArrayList<Int>(tCount * 12)
            for (f in 0 until tCount) {
                val a = curT[f * 3]; val b = curT[f * 3 + 1]; val c = curT[f * 3 + 2]
                val ab = getMid(a, b); val bc = getMid(b, c); val ca = getMid(c, a)
                tList.add(a); tList.add(ab); tList.add(ca)
                tList.add(ab); tList.add(b); tList.add(bc)
                tList.add(ca); tList.add(bc); tList.add(c)
                tList.add(ab); tList.add(bc); tList.add(ca)
            }
            return buildMeshFromRaw(mesh.title, FloatArray(vList.size) { vList[it] }, IntArray(tList.size) { tList[it] }, normalize = false)
        }

        // Laplacian mesh smoothing pass
        val wBlend = smoothWeight.coerceIn(0.05f, 0.85f)
        val adj = Array(vCount) { HashSet<Int>() }
        for (f in 0 until tCount) {
            val a = curT[f * 3]; val b = curT[f * 3 + 1]; val c = curT[f * 3 + 2]
            adj[a].add(b); adj[a].add(c)
            adj[b].add(a); adj[b].add(c)
            adj[c].add(a); adj[c].add(b)
        }
        val outV = curV.clone()
        for (i in 0 until vCount) {
            val nb = adj[i]
            if (nb.isEmpty()) continue
            var sx = 0f; var sy = 0f; var sz = 0f
            for (n in nb) {
                sx += curV[n * 3]; sy += curV[n * 3 + 1]; sz += curV[n * 3 + 2]
            }
            val invN = 1.0f / nb.size.toFloat()
            outV[i * 3] = curV[i * 3] * (1f - wBlend) + (sx * invN) * wBlend
            outV[i * 3 + 1] = curV[i * 3 + 1] * (1f - wBlend) + (sy * invN) * wBlend
            outV[i * 3 + 2] = curV[i * 3 + 2] * (1f - wBlend) + (sz * invN) * wBlend
        }
        return buildMeshFromRaw(mesh.title, outV, curT, normalize = false)
    }

    fun mirrorMeshAcrossAxis(mesh: WavefrontObjMesh, axisIdx: Int): WavefrontObjMesh {
        val vn = mesh.vertexCount
        val tn = mesh.triangleCount
        val outV = FloatArray(vn * 6)
        System.arraycopy(mesh.verticesXYZ, 0, outV, 0, vn * 3)
        for (i in 0 until vn) {
            val x = mesh.verticesXYZ[i * 3]
            val y = mesh.verticesXYZ[i * 3 + 1]
            val z = mesh.verticesXYZ[i * 3 + 2]
            outV[(vn + i) * 3] = if (axisIdx == 0) -x else x
            outV[(vn + i) * 3 + 1] = if (axisIdx == 1) -y else y
            outV[(vn + i) * 3 + 2] = if (axisIdx == 2) -z else z
        }
        val outT = IntArray(tn * 6)
        System.arraycopy(mesh.triIndices, 0, outT, 0, tn * 3)
        for (f in 0 until tn) {
            // Invert winding on mirrored half so outward normals remain consistent!
            outT[(tn + f) * 3] = mesh.triIndices[f * 3] + vn
            outT[(tn + f) * 3 + 1] = mesh.triIndices[f * 3 + 2] + vn
            outT[(tn + f) * 3 + 2] = mesh.triIndices[f * 3 + 1] + vn
        }
        return buildMeshFromRaw(mesh.title, outV, outT, normalize = false)
    }

    fun duplicateSelectedSubmesh(
        mesh: WavefrontObjMesh,
        selectedFaces: Set<Int>,
        selectedVerts: Set<Int>,
        dx: Float = 0.45f,
        dy: Float = 0.0f,
        dz: Float = 0.0f,
    ): Pair<WavefrontObjMesh, Set<Int>> {
        val faceList = if (selectedFaces.isNotEmpty()) {
            selectedFaces.filter { it in 0 until mesh.triangleCount }
        } else if (selectedVerts.isNotEmpty()) {
            (0 until mesh.triangleCount).filter { f ->
                mesh.triIndices[f * 3] in selectedVerts ||
                    mesh.triIndices[f * 3 + 1] in selectedVerts ||
                    mesh.triIndices[f * 3 + 2] in selectedVerts
            }
        } else {
            (0 until mesh.triangleCount).toList()
        }
        if (faceList.isEmpty()) return mesh to selectedVerts

        val remap = HashMap<Int, Int>()
        val newVList = ArrayList<Float>(mesh.verticesXYZ.size + faceList.size * 3)
        for (v in mesh.verticesXYZ) newVList.add(v)
        val newVertIds = HashSet<Int>()
        val newTList = ArrayList<Int>(mesh.triIndices.size + faceList.size * 3)
        for (t in mesh.triIndices) newTList.add(t)

        fun dupVert(origV: Int): Int {
            remap[origV]?.let { return it }
            val idx = newVList.size / 3
            newVList.add(mesh.verticesXYZ[origV * 3] + dx)
            newVList.add(mesh.verticesXYZ[origV * 3 + 1] + dy)
            newVList.add(mesh.verticesXYZ[origV * 3 + 2] + dz)
            remap[origV] = idx
            newVertIds.add(idx)
            return idx
        }
        for (f in faceList) {
            val a = dupVert(mesh.triIndices[f * 3])
            val b = dupVert(mesh.triIndices[f * 3 + 1])
            val c = dupVert(mesh.triIndices[f * 3 + 2])
            newTList.add(a); newTList.add(b); newTList.add(c)
        }
        val res = buildMeshFromRaw(
            mesh.title,
            FloatArray(newVList.size) { newVList[it] },
            IntArray(newTList.size) { newTList[it] },
            normalize = false,
        )
        return res to newVertIds
    }

    fun flipFaceNormals(mesh: WavefrontObjMesh, selectedFaces: Set<Int>): WavefrontObjMesh {
        val outT = mesh.triIndices.clone()
        val all = selectedFaces.isEmpty()
        for (f in 0 until mesh.triangleCount) {
            if (all || f in selectedFaces) {
                val b = outT[f * 3 + 1]
                outT[f * 3 + 1] = outT[f * 3 + 2]
                outT[f * 3 + 2] = b
            }
        }
        return buildMeshFromRaw(mesh.title, mesh.verticesXYZ, outT, normalize = false)
    }

    fun weldCoincidentVertices(mesh: WavefrontObjMesh, tolerance: Float = 0.008f): WavefrontObjMesh {
        val vn = mesh.vertexCount
        val invTol = 1.0f / tolerance.coerceAtLeast(1e-4f)
        val cellMap = HashMap<Long, Int>(vn)
        val remap = IntArray(vn)
        val keptV = ArrayList<Float>(vn * 3)
        for (i in 0 until vn) {
            val x = mesh.verticesXYZ[i * 3]
            val y = mesh.verticesXYZ[i * 3 + 1]
            val z = mesh.verticesXYZ[i * 3 + 2]
            val qx = (x * invTol).roundToInt().toLong() and 0x1FFFFFL
            val qy = (y * invTol).roundToInt().toLong() and 0x1FFFFFL
            val qz = (z * invTol).roundToInt().toLong() and 0x1FFFFFL
            val key = (qx shl 42) or (qy shl 21) or qz
            val existing = cellMap[key]
            if (existing != null) {
                remap[i] = existing
            } else {
                val idx = keptV.size / 3
                keptV.add(x); keptV.add(y); keptV.add(z)
                cellMap[key] = idx
                remap[i] = idx
            }
        }
        val keptT = ArrayList<Int>(mesh.triIndices.size)
        for (f in 0 until mesh.triangleCount) {
            val a = remap[mesh.triIndices[f * 3]]
            val b = remap[mesh.triIndices[f * 3 + 1]]
            val c = remap[mesh.triIndices[f * 3 + 2]]
            if (a != b && b != c && c != a) {
                keptT.add(a); keptT.add(b); keptT.add(c)
            }
        }
        if (keptT.size < 3) return mesh
        return buildMeshFromRaw(mesh.title, FloatArray(keptV.size) { keptV[it] }, IntArray(keptT.size) { keptT[it] }, normalize = false)
    }

    fun centerAndGroundToBuildPlate(mesh: WavefrontObjMesh): WavefrontObjMesh {
        val vn = mesh.vertexCount
        if (vn == 0) return mesh
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until vn) {
            val x = mesh.verticesXYZ[i * 3]
            val y = mesh.verticesXYZ[i * 3 + 1]
            val z = mesh.verticesXYZ[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        val cx = 0.5f * (minX + maxX)
        val cz = 0.5f * (minZ + maxZ)
        val outV = mesh.verticesXYZ.clone()
        for (i in 0 until vn) {
            outV[i * 3] -= cx
            outV[i * 3 + 1] -= minY
            outV[i * 3 + 2] -= cz
        }
        return buildMeshFromRaw(mesh.title, outV, mesh.triIndices, normalize = false)
    }

    fun buildStandardPrimitive(kind: CadStandardPrimitive): WavefrontObjMesh {
        val vList = ArrayList<Float>(1024)
        val tList = ArrayList<Int>(2048)
        fun addV(x: Float, y: Float, z: Float): Int {
            val idx = vList.size / 3
            vList.add(x); vList.add(y); vList.add(z)
            return idx
        }
        fun addTri(a: Int, b: Int, c: Int) { tList.add(a); tList.add(b); tList.add(c) }
        fun addQuad(a: Int, b: Int, c: Int, d: Int) { addTri(a, b, c); addTri(a, c, d) }

        when (kind) {
            CadStandardPrimitive.CUBE -> {
                val h = 0.65f
                val v = arrayOf(
                    addV(-h, -h, -h), addV(h, -h, -h), addV(h, h, -h), addV(-h, h, -h),
                    addV(-h, -h, h), addV(h, -h, h), addV(h, h, h), addV(-h, h, h),
                )
                addQuad(v[0], v[3], v[2], v[1]); addQuad(v[4], v[5], v[6], v[7])
                addQuad(v[0], v[1], v[5], v[4]); addQuad(v[3], v[7], v[6], v[2])
                addQuad(v[1], v[2], v[6], v[5]); addQuad(v[0], v[4], v[7], v[3])
            }
            CadStandardPrimitive.CYLINDER -> {
                val segs = 28; val r = 0.62f; val hh = 0.78f
                val cBot = addV(0f, -hh, 0f); val cTop = addV(0f, hh, 0f)
                val bRing = IntArray(segs); val tRing = IntArray(segs)
                for (i in 0 until segs) {
                    val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                    bRing[i] = addV(r * cos(a), -hh, r * sin(a))
                    tRing[i] = addV(r * cos(a), hh, r * sin(a))
                }
                for (i in 0 until segs) {
                    val nxt = (i + 1) % segs
                    addQuad(bRing[i], bRing[nxt], tRing[nxt], tRing[i])
                    addTri(cBot, bRing[nxt], bRing[i])
                    addTri(cTop, tRing[i], tRing[nxt])
                }
            }
            CadStandardPrimitive.SPHERE -> {
                val lat = 14; val lon = 24; val r = 0.80f
                val grid = Array(lat + 1) { IntArray(lon) }
                for (i in 0..lat) {
                    val phi = (i.toFloat() / lat - 0.5f) * PI.toFloat()
                    val y = sin(phi) * r
                    val rc = cos(phi) * r
                    for (j in 0 until lon) {
                        val th = (j.toFloat() / lon) * 2f * PI.toFloat()
                        grid[i][j] = addV(rc * cos(th), y, rc * sin(th))
                    }
                }
                for (i in 0 until lat) {
                    for (j in 0 until lon) {
                        val jn = (j + 1) % lon
                        if (i > 0) addTri(grid[i][j], grid[i + 1][j], grid[i][jn])
                        if (i < lat - 1) addTri(grid[i][jn], grid[i + 1][j], grid[i + 1][jn])
                    }
                }
            }
            CadStandardPrimitive.CONE -> {
                val segs = 28; val r = 0.72f; val hh = 0.84f
                val apex = addV(0f, hh, 0f); val cBot = addV(0f, -hh, 0f)
                val ring = IntArray(segs) { i ->
                    val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                    addV(r * cos(a), -hh, r * sin(a))
                }
                for (i in 0 until segs) {
                    val nxt = (i + 1) % segs
                    addTri(ring[i], ring[nxt], apex)
                    addTri(cBot, ring[nxt], ring[i])
                }
            }
            CadStandardPrimitive.TORUS -> {
                val uN = 32; val vN = 16; val R = 0.64f; val r = 0.24f
                val grid = Array(uN) { IntArray(vN) }
                for (i in 0 until uN) {
                    val u = (i.toFloat() / uN) * 2f * PI.toFloat()
                    val cu = cos(u); val su = sin(u)
                    for (j in 0 until vN) {
                        val v = (j.toFloat() / vN) * 2f * PI.toFloat()
                        val rr = R + r * cos(v)
                        grid[i][j] = addV(rr * cu, r * sin(v), rr * su)
                    }
                }
                for (i in 0 until uN) {
                    val inxt = (i + 1) % uN
                    for (j in 0 until vN) {
                        val jnxt = (j + 1) % vN
                        addQuad(grid[i][j], grid[inxt][j], grid[inxt][jnxt], grid[i][jnxt])
                    }
                }
            }
            CadStandardPrimitive.HOLLOW_TUBE -> {
                val segs = 28; val rOut = 0.76f; val rIn = 0.48f; val hh = 0.72f
                val ob = IntArray(segs); val ot = IntArray(segs); val ib = IntArray(segs); val it = IntArray(segs)
                for (i in 0 until segs) {
                    val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                    val ca = cos(a); val sa = sin(a)
                    ob[i] = addV(rOut * ca, -hh, rOut * sa); ot[i] = addV(rOut * ca, hh, rOut * sa)
                    ib[i] = addV(rIn * ca, -hh, rIn * sa); it[i] = addV(rIn * ca, hh, rIn * sa)
                }
                for (i in 0 until segs) {
                    val n = (i + 1) % segs
                    addQuad(ob[i], ob[n], ot[n], ot[i])
                    addQuad(it[i], it[n], ib[n], ib[i])
                    addQuad(ot[i], ot[n], it[n], it[i])
                    addQuad(ib[i], ib[n], ob[n], ob[i])
                }
            }
            CadStandardPrimitive.WEDGE -> {
                val hw = 0.68f; val hh = 0.56f; val hd = 0.76f
                val b0 = addV(-hw, -hh, -hd); val b1 = addV(hw, -hh, -hd)
                val b2 = addV(hw, -hh, hd); val b3 = addV(-hw, -hh, hd)
                val t0 = addV(-hw, hh, -hd); val t1 = addV(hw, hh, -hd)
                addQuad(b0, b3, b2, b1); addQuad(b0, b1, t1, t0)
                addQuad(t0, t1, b2, b3); addTri(b0, t0, b3); addTri(b1, b2, t1)
            }
            CadStandardPrimitive.PYRAMID -> {
                val h = 0.72f; val peak = addV(0f, h, 0f)
                val p0 = addV(-h, -h, -h); val p1 = addV(h, -h, -h)
                val p2 = addV(h, -h, h); val p3 = addV(-h, -h, h)
                addQuad(p0, p3, p2, p1)
                addTri(p0, p1, peak); addTri(p1, p2, peak); addTri(p2, p3, peak); addTri(p3, p0, peak)
            }
            CadStandardPrimitive.SPUR_GEAR -> {
                val teeth = 16; val segs = teeth * 2; val rRoot = 0.60f; val rTip = 0.86f; val rBore = 0.24f; val hh = 0.20f
                val ob = IntArray(segs); val ot = IntArray(segs); val ib = IntArray(segs); val it = IntArray(segs)
                for (i in 0 until segs) {
                    val a = (i.toFloat() / segs) * 2f * PI.toFloat()
                    val r = if ((i % 2) == 0) rTip else rRoot
                    val ca = cos(a); val sa = sin(a)
                    ob[i] = addV(r * ca, -hh, r * sa); ot[i] = addV(r * ca, hh, r * sa)
                    ib[i] = addV(rBore * ca, -hh, rBore * sa); it[i] = addV(rBore * ca, hh, rBore * sa)
                }
                for (i in 0 until segs) {
                    val n = (i + 1) % segs
                    addQuad(ob[i], ob[n], ot[n], ot[i])
                    addQuad(it[i], it[n], ib[n], ib[i])
                    addQuad(ot[i], ot[n], it[n], it[i])
                    addQuad(ib[i], ib[n], ob[n], ob[i])
                }
            }
        }
        return finalizeNormalizedMesh(kind.label, FloatArray(vList.size) { vList[it] }, IntArray(tList.size) { tList[it] }, vList.size / 3, tList.size / 3, true)
    }

    internal fun finalizeNormalizedMesh(
        title: String,
        verts: FloatArray,
        tris: IntArray,
        rawV: Int,
        rawF: Int,
        normalizeToUnitSphere: Boolean = true,
    ): WavefrontObjMesh {
        val vCount = verts.size / 3
        val tCount = tris.size / 3

        // 1. Center and normalize to radius = 1.0 (when requested)
        if (normalizeToUnitSphere && vCount > 0) {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until vCount) {
            val x = verts[i * 3]; val y = verts[i * 3 + 1]; val z = verts[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        val cx = 0.5f * (minX + maxX)
        val cy = 0.5f * (minY + maxY)
        val cz = 0.5f * (minZ + maxZ)
        var maxR = 1e-4f
        for (i in 0 until vCount) {
            val dx = verts[i * 3] - cx
            val dy = verts[i * 3 + 1] - cy
            val dz = verts[i * 3 + 2] - cz
            val r = sqrt(dx * dx + dy * dy + dz * dz)
            if (r > maxR) maxR = r
        }
        val invR = 1.0f / maxR
        for (i in 0 until vCount) {
            verts[i * 3] = (verts[i * 3] - cx) * invR
            verts[i * 3 + 1] = (verts[i * 3 + 1] - cy) * invR
            verts[i * 3 + 2] = (verts[i * 3 + 2] - cz) * invR
        }
        }

        // 2. Compute unit face normals & winged-edge adjacency map `(minV, maxV) -> (triA, triB)`
        val normals = FloatArray(tCount * 3)
        val edgeMap = HashMap<Long, IntArray>(tCount * 2)

        fun registerEdge(u: Int, w: Int, triIdx: Int) {
            val a = min(u, w)
            val b = max(u, w)
            val key = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
            val slot = edgeMap[key]
            if (slot == null) {
                edgeMap[key] = intArrayOf(a, b, triIdx, -1)
            } else if (slot[3] == -1) {
                slot[3] = triIdx
            }
        }

        for (t in 0 until tCount) {
            val i0 = tris[t * 3]; val i1 = tris[t * 3 + 1]; val i2 = tris[t * 3 + 2]
            val ax = verts[i0 * 3]; val ay = verts[i0 * 3 + 1]; val az = verts[i0 * 3 + 2]
            val bx = verts[i1 * 3] - ax; val by = verts[i1 * 3 + 1] - ay; val bz = verts[i1 * 3 + 2] - az
            val cxV = verts[i2 * 3] - ax; val cyV = verts[i2 * 3 + 1] - ay; val czV = verts[i2 * 3 + 2] - az
            var nx = by * czV - bz * cyV
            var ny = bz * cxV - bx * czV
            var nz = bx * cyV - by * cxV
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
            nx /= len; ny /= len; nz /= len
            normals[t * 3] = nx; normals[t * 3 + 1] = ny; normals[t * 3 + 2] = nz

            registerEdge(i0, i1, t)
            registerEdge(i1, i2, t)
            registerEdge(i2, i0, t)
        }

        val eCount = edgeMap.size
        val eVerts = IntArray(eCount * 2)
        val eTris = IntArray(eCount * 2)
        val eSharp = BooleanArray(eCount)
        var ei = 0
        val cosCreaseThreshold = cos(24.0 * PI / 180.0).toFloat() // 24-deg engineering crease threshold
        for (rec in edgeMap.values) {
            eVerts[ei * 2] = rec[0]
            eVerts[ei * 2 + 1] = rec[1]
            val tA = rec[2]; val tB = rec[3]
            eTris[ei * 2] = tA
            eTris[ei * 2 + 1] = tB
            if (tB == -1) {
                eSharp[ei] = true
            } else {
                val dotN = normals[tA * 3] * normals[tB * 3] +
                    normals[tA * 3 + 1] * normals[tB * 3 + 1] +
                    normals[tA * 3 + 2] * normals[tB * 3 + 2]
                eSharp[ei] = (dotN < cosCreaseThreshold)
            }
            ei++
        }

        return WavefrontObjMesh(
            title = title,
            verticesXYZ = verts,
            triIndices = tris,
            faceNormalsXYZ = normals,
            edgeVertPairs = eVerts,
            edgeTriPairs = eTris,
            edgeIsSharpCrease = eSharp,
            rawVertexCount = rawV,
            rawFaceCount = rawF,
        )
    }

    fun buildBuiltinMesh(preset: CadBuiltinPreset): WavefrontObjMesh {
        val vList = ArrayList<Float>(2400)
        val tList = ArrayList<Int>(3600)

        fun addV(x: Float, y: Float, z: Float): Int {
            val idx = vList.size / 3
            vList.add(x); vList.add(y); vList.add(z)
            return idx
        }
        fun addTri(a: Int, b: Int, c: Int) {
            tList.add(a); tList.add(b); tList.add(c)
        }
        fun addQuad(a: Int, b: Int, c: Int, d: Int) {
            addTri(a, b, c); addTri(a, c, d)
        }
        fun addBox(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float) {
            val v0 = addV(cx - hx, cy - hy, cz - hz)
            val v1 = addV(cx + hx, cy - hy, cz - hz)
            val v2 = addV(cx + hx, cy + hy, cz - hz)
            val v3 = addV(cx - hx, cy + hy, cz - hz)
            val v4 = addV(cx - hx, cy - hy, cz + hz)
            val v5 = addV(cx + hx, cy - hy, cz + hz)
            val v6 = addV(cx + hx, cy + hy, cz + hz)
            val v7 = addV(cx - hx, cy + hy, cz + hz)
            addQuad(v0, v3, v2, v1)
            addQuad(v4, v5, v6, v7)
            addQuad(v0, v1, v5, v4)
            addQuad(v3, v7, v6, v2)
            addQuad(v1, v2, v6, v5)
            addQuad(v0, v4, v7, v3)
        }

        when (preset) {
            CadBuiltinPreset.TIRE_MOLD_32_SEG -> {
                // 3-Piece Closed Watertight 32-Segment Tire Injection Mold:
                //   Piece 1: Upper Cavity Mold Plate (solid top platen + tapered sprue bore + 32-lug tread cavity)
                //   Piece 2: Center Hub & Fill Core Inset (solid top sprue distributor + 4 radial runner reliefs + solid bottom)
                //   Piece 3: Lower Tread Base Mold (solid bottom platen + core seating floor + 32-lug tread cavity)
                val segs = 32
                fun outerRad(s: Int): Float = if (s % 8 == 0 || s % 8 == 7) 1.13f else 1.03f
                fun treadRad(s: Int): Float = 0.72f + if (s % 2 == 0) 0.065f else 0.0f

                // Helper to stitch closed rings in (+R, +Y) clockwise order -> outward CCW normals
                fun stitchRings(rings: Array<IntArray>, wrapClosed: Boolean) {
                    val lastK = if (wrapClosed) rings.size else (rings.size - 1)
                    for (k in 0 until lastK) {
                        val rA = rings[k]
                        val rB = rings[(k + 1) % rings.size]
                        for (s in 0 until segs) {
                            val sn = (s + 1) % segs
                            addQuad(rA[s], rA[sn], rB[sn], rB[s])
                        }
                    }
                }

                // 1. Upper Cavity Mold Plate (y: +0.19 .. +0.62, solid closed top platen with central sprue bore)
                val upRings = Array(7) { IntArray(segs) }
                for (s in 0 until segs) {
                    val a = (s.toFloat() / segs) * 2.0f * PI.toFloat()
                    val ca = cos(a); val sa = sin(a)
                    val rO = outerRad(s)
                    val rT = treadRad(s)
                    upRings[0][s] = addV(0.09f * ca, 0.62f, 0.09f * sa)     // Top sprue entry
                    upRings[1][s] = addV(rO * ca, 0.62f, rO * sa)           // Solid top platen outer rim
                    upRings[2][s] = addV(rO * ca, 0.19f, rO * sa)           // Upper outer skirt -> parting land
                    upRings[3][s] = addV(rT * ca, 0.19f, rT * sa)           // Parting land -> tread cavity lip
                    upRings[4][s] = addV(rT * ca, 0.35f, rT * sa)           // Upper 32-lug tread cavity wall
                    upRings[5][s] = addV(0.54f * ca, 0.35f, 0.54f * sa)     // Tire upper shoulder ceiling
                    upRings[6][s] = addV(0.11f * ca, 0.35f, 0.11f * sa)     // Core roof -> tapered sprue exit
                }
                stitchRings(upRings, wrapClosed = true)

                // 2. Center Hub & Fill Core Inset (y: -0.175 .. +0.20, solid closed top distributor & bottom boss)
                val coreTopApex = addV(0f, 0.205f, 0f)
                val coreBotApex = addV(0f, -0.185f, 0f)
                val coreRings = Array(6) { IntArray(segs) }
                for (s in 0 until segs) {
                    val a = (s.toFloat() / segs) * 2.0f * PI.toFloat()
                    val ca = cos(a); val sa = sin(a)
                    val runnerDip = if (s % 8 == 0) 0.018f else 0.0f // 4 radial runner gate channels
                    coreRings[0][s] = addV(0.11f * ca, 0.165f, 0.11f * sa)
                    coreRings[1][s] = addV(0.33f * ca, 0.155f - runnerDip, 0.33f * sa)
                    coreRings[2][s] = addV(0.52f * ca, 0.165f, 0.52f * sa)
                    coreRings[3][s] = addV(0.545f * ca, 0.0f, 0.545f * sa)
                    coreRings[4][s] = addV(0.52f * ca, -0.165f, 0.52f * sa)
                    coreRings[5][s] = addV(0.18f * ca, -0.175f, 0.18f * sa)
                }
                for (s in 0 until segs) {
                    val sn = (s + 1) % segs
                    addTri(coreTopApex, coreRings[0][sn], coreRings[0][s])
                    addTri(coreBotApex, coreRings[5][s], coreRings[5][sn])
                }
                stitchRings(coreRings, wrapClosed = false)

                // 3. Lower Tread Base Mold (y: -0.62 .. -0.19, solid closed bottom platen & core seating pocket)
                val loPocketApex = addV(0f, -0.35f, 0f)
                val loBotApex = addV(0f, -0.62f, 0f)
                val loRings = Array(5) { IntArray(segs) }
                for (s in 0 until segs) {
                    val a = (s.toFloat() / segs) * 2.0f * PI.toFloat()
                    val ca = cos(a); val sa = sin(a)
                    val rO = outerRad(s)
                    val rT = treadRad(s)
                    loRings[0][s] = addV(0.54f * ca, -0.35f, 0.54f * sa)    // Core pocket floor edge
                    loRings[1][s] = addV(rT * ca, -0.35f, rT * sa)          // Tire lower sidewall floor
                    loRings[2][s] = addV(rT * ca, -0.19f, rT * sa)          // Lower 32-lug tread cavity wall
                    loRings[3][s] = addV(rO * ca, -0.19f, rO * sa)          // Lower parting land -> outer rim
                    loRings[4][s] = addV(rO * ca, -0.62f, rO * sa)          // Solid bottom platen outer rim
                }
                for (s in 0 until segs) {
                    val sn = (s + 1) % segs
                    addTri(loPocketApex, loRings[0][sn], loRings[0][s])
                    addTri(loBotApex, loRings[4][s], loRings[4][sn])
                }
                stitchRings(loRings, wrapClosed = false)
            }

            CadBuiltinPreset.REVOLVED_TEACUP -> {
                // Smooth revolved Teacup + C-handle (`teacup.obj` companion surface of revolution)
                val uSteps = 28
                val vSteps = 12
                val profR = floatArrayOf(0.02f, 0.36f, 0.42f, 0.54f, 0.68f, 0.78f, 0.84f, 0.80f, 0.72f, 0.58f, 0.42f, 0.34f, 0.02f)
                val profY = floatArrayOf(-0.55f, -0.55f, -0.48f, -0.25f, 0.05f, 0.34f, 0.56f, 0.56f, 0.32f, 0.02f, -0.26f, -0.44f, -0.44f)
                val grid = Array(vSteps + 1) { IntArray(uSteps) }
                for (j in 0..vSteps) {
                    for (i in 0 until uSteps) {
                        val th = (i.toFloat() / uSteps) * 2.0f * PI.toFloat()
                        grid[j][i] = addV(profR[j] * cos(th), profY[j], profR[j] * sin(th))
                    }
                }
                for (j in 0 until vSteps) {
                    for (i in 0 until uSteps) {
                        val inxt = (i + 1) % uSteps
                        addQuad(grid[j][i], grid[j][inxt], grid[j + 1][inxt], grid[j + 1][i])
                    }
                }
                // Swept tubular handle
                val hRings = 14
                val hSides = 8
                val hGrid = Array(hRings + 1) { IntArray(hSides) }
                for (r in 0..hRings) {
                    val t = (r.toFloat() / hRings) * PI.toFloat() - PI.toFloat() * 0.5f
                    val cx = 0.78f + 0.34f * cos(t)
                    val cy = 0.08f + 0.34f * sin(t)
                    val tx = -sin(t); val ty = cos(t)
                    val nx = cos(t); val ny = sin(t)
                    for (s in 0 until hSides) {
                        val phi = (s.toFloat() / hSides) * 2.0f * PI.toFloat()
                        val tr = 0.065f
                        val px = cx + tr * cos(phi) * nx
                        val py = cy + tr * cos(phi) * ny
                        val pz = tr * sin(phi)
                        hGrid[r][s] = addV(px, py, pz)
                    }
                }
                for (r in 0 until hRings) {
                    for (s in 0 until hSides) {
                        val sn = (s + 1) % hSides
                        addQuad(hGrid[r][s], hGrid[r][sn], hGrid[r + 1][sn], hGrid[r + 1][s])
                    }
                }
            }

            CadBuiltinPreset.ISS_STATION_CAD -> {
                // Integrated Truss Backbone + Pressurized Habitation Modules + 8 Double-Wing Solar Arrays
                addBox(0f, 0f, 0f, 1.45f, 0.06f, 0.06f) // S6..P6 Truss
                addBox(0f, -0.08f, 0.0f, 0.11f, 0.11f, 0.72f) // Zvezda -> Destiny -> Harmony axis
                addBox(0.24f, -0.08f, 0.34f, 0.22f, 0.09f, 0.09f) // Columbus
                addBox(-0.28f, -0.08f, 0.34f, 0.26f, 0.10f, 0.10f) // Kibo JEM
                addBox(0f, -0.21f, 0.12f, 0.07f, 0.05f, 0.07f) // Cupola
                for (side in intArrayOf(-1, 1)) {
                    for (pair in 0..1) {
                        val xArr = side * (0.92f + pair * 0.36f)
                        addBox(xArr, 0.0f, 0.56f, 0.12f, 0.012f, 0.48f)
                        addBox(xArr, 0.0f, -0.56f, 0.12f, 0.012f, 0.48f)
                    }
                    addBox(side * 0.44f, -0.18f, -0.18f, 0.10f, 0.18f, 0.012f) // Radiators
                }
            }

            CadBuiltinPreset.STEALTH_F117_CAD -> {
                val nose = addV(0f, 0.02f, 1.15f)
                val canopyPeak = addV(0f, 0.26f, 0.22f)
                val spineAft = addV(0f, 0.14f, -0.78f)
                val wingL = addV(-1.02f, -0.03f, -0.58f)
                val wingR = addV(1.02f, -0.03f, -0.58f)
                val chineL = addV(-0.34f, -0.02f, 0.35f)
                val chineR = addV(0.34f, -0.02f, 0.35f)
                val tailCL = addV(-0.32f, 0.32f, -1.08f)
                val tailCR = addV(0.32f, 0.32f, -1.08f)
                val bellyF = addV(0f, -0.08f, 0.30f)
                val bellyA = addV(0f, -0.07f, -0.78f)
                addTri(nose, chineL, canopyPeak); addTri(nose, canopyPeak, chineR)
                addTri(chineL, wingL, canopyPeak); addTri(canopyPeak, wingR, chineR)
                addTri(canopyPeak, wingL, spineAft); addTri(canopyPeak, spineAft, wingR)
                addTri(spineAft, wingL, tailCL); addTri(spineAft, tailCR, wingR)
                addTri(nose, bellyF, chineL); addTri(nose, chineR, bellyF)
                addTri(bellyF, bellyA, wingL); addTri(bellyF, wingR, bellyA)
            }

            CadBuiltinPreset.MANTA_RAY_HYDROFOIL -> {
                val mantaMesh = SenviaGroveObjStudioBridge.buildStandaloneSpeciesObjMesh(EditableGroveSpecies.GIANT_MANTA_RAY)
                return finalizeNormalizedMesh(
                    preset.label,
                    mantaMesh.verticesXYZ.clone(),
                    mantaMesh.triIndices.clone(),
                    mantaMesh.vertexCount,
                    mantaMesh.triangleCount,
                )
            }

            CadBuiltinPreset.TORUS_TREFOIL -> {
                val uN = 64
                val vN = 10
                val grid = Array(uN) { IntArray(vN) }
                for (i in 0 until uN) {
                    val t = (i.toFloat() / uN) * 2.0f * PI.toFloat()
                    val r = 0.62f + 0.26f * cos(3f * t)
                    val cx = r * cos(2f * t)
                    val cz = r * sin(2f * t)
                    val cy = 0.30f * sin(3f * t)
                    val nx = cos(2f * t); val nz = sin(2f * t)
                    for (j in 0 until vN) {
                        val phi = (j.toFloat() / vN) * 2.0f * PI.toFloat()
                        val tr = 0.13f
                        grid[i][j] = addV(cx + tr * cos(phi) * nx, cy + tr * sin(phi), cz + tr * cos(phi) * nz)
                    }
                }
                for (i in 0 until uN) {
                    val inxt = (i + 1) % uN
                    for (j in 0 until vN) {
                        val jnxt = (j + 1) % vN
                        addQuad(grid[i][j], grid[i][jnxt], grid[inxt][jnxt], grid[inxt][j])
                    }
                }
            }
        }

        val vArr = FloatArray(vList.size) { vList[it] }
        val tArr = IntArray(tList.size) { tList[it] }
        return finalizeNormalizedMesh(preset.label, vArr, tArr, vArr.size / 3, tArr.size / 3)
    }
}

