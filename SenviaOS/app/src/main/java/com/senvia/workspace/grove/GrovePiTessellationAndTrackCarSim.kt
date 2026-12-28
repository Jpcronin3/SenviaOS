package com.senvia.workspace.grove

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.senvia.workspace.obd.SenviaObdEngine
import com.senvia.workspace.sims.NetMatchMode
import com.senvia.workspace.sims.PredictiveCalculationScheduler
import com.senvia.workspace.sims.SenviaMultiplayerNetEngine
import com.senvia.workspace.sims.SenviaSimulatorConfig
import com.senvia.workspace.sims.SimConfigListener
import com.senvia.workspace.sims.SimLodPreset
import com.senvia.workspace.sims.SimPredictorMode
import com.senvia.workspace.ui.SenviaResponsiveMetrics
import com.senvia.workspace.ui.SenviaTwoLayerToolboxPopup
import com.senvia.workspace.ui.SenviaUiChrome
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hardware-accelerated pi-Harmonic Geometry & `Canvas.VertexMode.TRIANGLES` Triangular Tessellation Engine.
 * Note: All method parameter lists strictly avoid nested `)` tokens (using `GroveProjector`) for Stage-61 static indexing.
 */
typealias GroveSimpleCallback = () -> Unit

class TrackDepthSlot {
    var kind: Int = 0
    var index: Int = 0
    var depthM: Float = 0f
}

object GrovePiTessellationMath {
    const val PI_F: Float = 3.1415927f
    const val TWO_PI_F: Float = 6.2831855f
    const val HALF_PI_F: Float = 1.5707964f
    const val THIRD_PI_F: Float = 1.0471976f
    const val SIXTH_PI_F: Float = 0.5235988f
    const val GOLDEN_ANGLE_PI_F: Float = 2.3999631f // pi * (3 - sqrt(5))
    const val INV_HALF_PI_F: Float = 0.63661975f    // 2 / pi

    private const val MAX_BATCH_TRIS: Int = 4096
    const val MAX_HIGH_DETAIL_TRIS: Int = 8192
    const val MAX_ULTRA_DETAIL_TRIS: Int = 12288
    private val batchVerts = FloatArray(MAX_ULTRA_DETAIL_TRIS * 6)
    private val batchColors = IntArray(MAX_ULTRA_DETAIL_TRIS * 3)
    private val batchDepths = FloatArray(MAX_ULTRA_DETAIL_TRIS)
    private val sortedVerts = FloatArray(MAX_ULTRA_DETAIL_TRIS * 6)
    private val sortedColors = IntArray(MAX_ULTRA_DETAIL_TRIS * 3)
    private val sortIndices = IntArray(MAX_ULTRA_DETAIL_TRIS)
    private val latheRingX = FloatArray(24)
    private val latheRingY = FloatArray(24)
    private val latheRingCol = IntArray(24)
    private val latheRingD = FloatArray(24)
    private var batchHasExplicitDepth: Boolean = false
    private var batchTriCount: Int = 0

    private val wirePath = Path()
    private val detailPath = Path()
    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)
    private val domeRingX = FloatArray(19)
    private val domeRingY = FloatArray(19)
    private val domeRingCol = IntArray(19)

    /**
     * Smooth C^2 raised-cosine Hann bell `0.5 * (1 + cos(pi * |delta| / halfWidth))` for `|delta| < halfWidth`.
     */
    fun raisedCosinePiBell(delta: Float, halfWidth: Float): Float {
        val u = abs(delta) / halfWidth.coerceAtLeast(1.0e-4f)
        if (u >= 1.0f) return 0.0f
        return 0.5f * (1.0f + cos(PI_F * u))
    }

    /**
     * Evaluates a 3-mode pi-Fourier anatomical/botanical radial cross-section:
     * `R(phi) = baseR * (1 + c1 * cos(phi) + c2 * cos(2 * phi) + c3 * cos(3 * phi))`.
     */
    fun fourierPiRadialEnvelope(
        baseR: Float,
        phiRad: Float,
        c1: Float,
        c2: Float,
        c3: Float,
    ): Float {
        val mod = 1.0f + c1 * cos(phiRad) + c2 * cos(2.0f * phiRad) + c3 * cos(3.0f * phiRad)
        return baseR * mod.coerceIn(0.45f, 1.55f)
    }

    /**
     * Pacejka-pi Magic-Formula tire force using `sin((pi / 2.20) * atan(B * slipRad))` bounded smoothly by `peakMuFz`.
     */
    fun pacejkaPiTireForce(slipRad: Float, stiffnessB: Float, peakMuFz: Float): Float {
        val cShape = PI_F / 2.20f
        val raw = sin(cShape * atan(stiffnessB * slipRad))
        return (peakMuFz * raw).coerceIn(-peakMuFz, peakMuFz)
    }

    fun wrapAngleSignedPi(angleRad: Float): Float {
        var a = angleRad % TWO_PI_F
        if (a > PI_F) a -= TWO_PI_F
        if (a < -PI_F) a += TWO_PI_F
        return a
    }

    fun wrapAngleTwoPi(angleRad: Float): Float {
        var a = angleRad % TWO_PI_F
        if (a < 0.0f) a += TWO_PI_F
        return a
    }

    fun beginTriangleBatch() {
        batchTriCount = 0
        batchHasExplicitDepth = false
    }

    fun pushTriangle(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
    ) {
        if (batchTriCount >= MAX_ULTRA_DETAIL_TRIS) return
        val vBase = batchTriCount * 6
        val cBase = batchTriCount * 3
        batchVerts[vBase] = x0
        batchVerts[vBase + 1] = y0
        batchVerts[vBase + 2] = x1
        batchVerts[vBase + 3] = y1
        batchVerts[vBase + 4] = x2
        batchVerts[vBase + 5] = y2
        batchColors[cBase] = c0
        batchColors[cBase + 1] = c1
        batchColors[cBase + 2] = c2
        batchDepths[batchTriCount] = 0f
        batchTriCount += 1
    }

    /**
     * Software 3D+ Depth-Aware & Screen-Space Backface-Culled Triangle Submitter:
     * Records camera-space depth `avgDepthM` for zero-GC back-to-front Shell-sort rasterization
     * and optionally discards degenerate or back-facing triangles before rasterizing.
     */
    fun pushDepthSortedTriangle(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
        avgDepthM: Float,
        cullBackface: Boolean = false,
    ) {
        pushTriangleWithDepth(x0, y0, c0, x1, y1, c1, x2, y2, c2, avgDepthM, cullBackface)
    }

    fun pushTriangleWithDepth(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
        avgDepthM: Float,
        cullBackface: Boolean = false,
    ) {
        if (batchTriCount >= MAX_ULTRA_DETAIL_TRIS) return
        val area2 = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
        if (abs(area2) < 0.04f) return
        if (cullBackface && area2 > 0f) return
        val idx = batchTriCount
        val vBase = idx * 6
        val cBase = idx * 3
        batchVerts[vBase] = x0
        batchVerts[vBase + 1] = y0
        batchVerts[vBase + 2] = x1
        batchVerts[vBase + 3] = y1
        batchVerts[vBase + 4] = x2
        batchVerts[vBase + 5] = y2
        batchColors[cBase] = c0
        batchColors[cBase + 1] = c1
        batchColors[cBase + 2] = c2
        batchDepths[idx] = avgDepthM
        batchHasExplicitDepth = true
        batchTriCount = idx + 1
    }

    fun pushTriangulatedQuad(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
        x3: Float,
        y3: Float,
        c3: Int,
    ) {
        pushTriangle(x0, y0, c0, x1, y1, c1, x2, y2, c2)
        pushTriangle(x0, y0, c0, x2, y2, c2, x3, y3, c3)
    }

    fun pushQuadWithDepth(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
        x3: Float,
        y3: Float,
        c3: Int,
        avgDepthM: Float,
        cullBackface: Boolean = false,
    ) {
        pushTriangleWithDepth(x0, y0, c0, x1, y1, c1, x2, y2, c2, avgDepthM, cullBackface)
        pushTriangleWithDepth(x0, y0, c0, x2, y2, c2, x3, y3, c3, avgDepthM, cullBackface)
    }

    fun averageArgb4(c0: Int, c1: Int, c2: Int, c3: Int): Int {
        val a = (((c0 ushr 24) and 0xFF) + ((c1 ushr 24) and 0xFF) + ((c2 ushr 24) and 0xFF) + ((c3 ushr 24) and 0xFF)) ushr 2
        val r = (((c0 ushr 16) and 0xFF) + ((c1 ushr 16) and 0xFF) + ((c2 ushr 16) and 0xFF) + ((c3 ushr 16) and 0xFF)) ushr 2
        val g = (((c0 ushr 8) and 0xFF) + ((c1 ushr 8) and 0xFF) + ((c2 ushr 8) and 0xFF) + ((c3 ushr 8) and 0xFF)) ushr 2
        val b = ((c0 and 0xFF) + (c1 and 0xFF) + (c2 and 0xFF) + (c3 and 0xFF)) ushr 2
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun pushCentroidTessellatedQuad(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
        x3: Float,
        y3: Float,
        c3: Int,
    ) {
        val xm = 0.25f * (x0 + x1 + x2 + x3)
        val ym = 0.25f * (y0 + y1 + y2 + y3)
        val cm = averageArgb4(c0, c1, c2, c3)
        pushTriangle(x0, y0, c0, x1, y1, c1, xm, ym, cm)
        pushTriangle(x1, y1, c1, x2, y2, c2, xm, ym, cm)
        pushTriangle(x2, y2, c2, x3, y3, c3, xm, ym, cm)
        pushTriangle(x3, y3, c3, x0, y0, c0, xm, ym, cm)
    }

    fun pushCentroidTessellatedQuadWithDepth(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
        x3: Float,
        y3: Float,
        c3: Int,
        avgDepthM: Float,
        cullBackface: Boolean = false,
    ) {
        val xm = 0.25f * (x0 + x1 + x2 + x3)
        val ym = 0.25f * (y0 + y1 + y2 + y3)
        val cm = averageArgb4(c0, c1, c2, c3)
        pushTriangleWithDepth(x0, y0, c0, x1, y1, c1, xm, ym, cm, avgDepthM, cullBackface)
        pushTriangleWithDepth(x1, y1, c1, x2, y2, c2, xm, ym, cm, avgDepthM, cullBackface)
        pushTriangleWithDepth(x2, y2, c2, x3, y3, c3, xm, ym, cm, avgDepthM, cullBackface)
        pushTriangleWithDepth(x3, y3, c3, x0, y0, c0, xm, ym, cm, avgDepthM, cullBackface)
    }

    fun pushAlternatingTriQuad(
        x0: Float,
        y0: Float,
        c0: Int,
        x1: Float,
        y1: Float,
        c1: Int,
        x2: Float,
        y2: Float,
        c2: Int,
        x3: Float,
        y3: Float,
        c3: Int,
        parity: Int,
    ) {
        if ((parity and 1) == 0) {
            pushTriangle(x0, y0, c0, x1, y1, c1, x2, y2, c2)
            pushTriangle(x0, y0, c0, x2, y2, c2, x3, y3, c3)
        } else {
            pushTriangle(x0, y0, c0, x1, y1, c1, x3, y3, c3)
            pushTriangle(x1, y1, c1, x2, y2, c2, x3, y3, c3)
        }
    }

    /**
     * Software 3D+ Blinn-Phong Per-Vertex / Per-Facet Specular & Hemispheric Lighting Evaluator.
     */
    fun computeBlinnPhongArgb(
        baseArgb: Int,
        nx: Float,
        ny: Float,
        nz: Float,
        lx: Float,
        ly: Float,
        lz: Float,
        vx: Float,
        vy: Float,
        vz: Float,
        specularGain: Float = 0.28f,
        outAlpha: Int = 255,
    ): Int {
        val ndotl = max(0f, nx * lx + ny * ly + nz * lz)
        val hemi = 0.34f + 0.18f * ny.coerceIn(-1f, 1f)
        var hx = lx + vx
        var hy = ly + vy
        var hz = lz + vz
        val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(1.0e-4f)
        hx /= hLen; hy /= hLen; hz /= hLen
        val ndoth = max(0f, nx * hx + ny * hy + nz * hz)
        val h2 = ndoth * ndoth
        val h4 = h2 * h2
        val h16 = h4 * h4
        val specAdd = (h16 * specularGain * 255f).toInt()
        val diff = (hemi + 0.68f * ndotl).coerceIn(0.18f, 1.28f)
        val r = ((((baseArgb ushr 16) and 0xFF) * diff).toInt() + specAdd).coerceIn(0, 255)
        val g = ((((baseArgb ushr 8) and 0xFF) * diff).toInt() + specAdd).coerceIn(0, 255)
        val b = (((baseArgb and 0xFF) * diff).toInt() + specAdd).coerceIn(0, 255)
        return Color.argb(outAlpha.coerceIn(0, 255), r, g, b)
    }

    fun flushDepthSortedTriangleBatch(
        canvas: Canvas,
        fillPaint: Paint,
        drawWireEdges: Boolean,
        wireColor: Int,
        wireWidthPx: Float,
        linePaint: Paint,
    ) {
        batchHasExplicitDepth = true
        flushTriangleBatch(canvas, fillPaint, drawWireEdges, wireColor, wireWidthPx, linePaint)
    }

    fun flushTriangleBatch(
        canvas: Canvas,
        fillPaint: Paint,
        drawWireEdges: Boolean,
        wireColor: Int,
        wireWidthPx: Float,
        linePaint: Paint,
    ) {
        val n = batchTriCount
        if (n <= 0) return
        val savedShader = fillPaint.shader
        val savedFilter = fillPaint.colorFilter
        fillPaint.shader = null
        fillPaint.colorFilter = null
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = 0xFFFFFFFF.toInt()

        var activeVerts: FloatArray = batchVerts
        var activeColors: IntArray = batchColors
        if (batchHasExplicitDepth && n > 1) {
            for (i in 0 until n) sortIndices[i] = i
            // Zero-GC Shell-sort descending by camera depth (farther triangles drawn first!)
            var gap = n / 2
            while (gap > 0) {
                for (i in gap until n) {
                    val tempIdx = sortIndices[i]
                    val tempDepth = batchDepths[tempIdx]
                    var j = i
                    while (j >= gap && batchDepths[sortIndices[j - gap]] < tempDepth) {
                        sortIndices[j] = sortIndices[j - gap]
                        j -= gap
                    }
                    sortIndices[j] = tempIdx
                }
                gap /= 2
            }
            for (k in 0 until n) {
                val src = sortIndices[k]
                val sv = src * 6
                val dv = k * 6
                sortedVerts[dv] = batchVerts[sv]
                sortedVerts[dv + 1] = batchVerts[sv + 1]
                sortedVerts[dv + 2] = batchVerts[sv + 2]
                sortedVerts[dv + 3] = batchVerts[sv + 3]
                sortedVerts[dv + 4] = batchVerts[sv + 4]
                sortedVerts[dv + 5] = batchVerts[sv + 5]
                val sc = src * 3
                val dc = k * 3
                sortedColors[dc] = batchColors[sc]
                sortedColors[dc + 1] = batchColors[sc + 1]
                sortedColors[dc + 2] = batchColors[sc + 2]
            }
            activeVerts = sortedVerts
            activeColors = sortedColors
        }

        canvas.drawVertices(
            Canvas.VertexMode.TRIANGLES,
            n * 6,
            activeVerts,
            0,
            null,
            0,
            activeColors,
            0,
            null,
            0,
            0,
            fillPaint,
        )

        if (drawWireEdges && wireWidthPx > 0.25f) {
            wirePath.reset()
            for (t in 0 until n) {
                val b = t * 6
                wirePath.moveTo(activeVerts[b], activeVerts[b + 1])
                wirePath.lineTo(activeVerts[b + 2], activeVerts[b + 3])
                wirePath.lineTo(activeVerts[b + 4], activeVerts[b + 5])
                wirePath.close()
            }
            linePaint.style = Paint.Style.STROKE
            linePaint.color = wireColor
            linePaint.strokeWidth = wireWidthPx
            canvas.drawPath(wirePath, linePaint)
        }

        fillPaint.shader = savedShader
        fillPaint.colorFilter = savedFilter
        batchTriCount = 0
        batchHasExplicitDepth = false
    }

    fun scaleColorRgb(baseArgb: Int, lightScale: Float, outAlpha: Int): Int {
        val r = (((baseArgb ushr 16) and 0xFF) * lightScale).toInt().coerceIn(0, 255)
        val g = (((baseArgb ushr 8) and 0xFF) * lightScale).toInt().coerceIn(0, 255)
        val b = ((baseArgb and 0xFF) * lightScale).toInt().coerceIn(0, 255)
        return Color.argb(outAlpha.coerceIn(0, 255), r, g, b)
    }

    /**
     * Renders an `(numRings + 1) x (numCols + 1)` 3D circular-extruded skin grid using explicit
     * `Canvas.VertexMode.TRIANGLES` Gouraud triangular tessellation (2 triangles per surface cell,
     * alternating diagonals by `(r + c) % 2` for isotropic curvature symmetry!).
     */
    fun drawTriangulatedSkinMeshPass(
        canvas: Canvas,
        numRings: Int,
        numCols: Int,
        meshVerts: FloatArray,
        meshColors: IntArray,
        overlayAlphaScale: Float,
        drawFacetSeams: Boolean,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val stride = numCols + 1
        beginTriangleBatch()
        for (r in 0 until numRings) {
            for (c in 0 until numCols) {
                val i00 = r * stride + c
                val i10 = r * stride + (c + 1)
                val i11 = (r + 1) * stride + (c + 1)
                val i01 = (r + 1) * stride + c

                val c00 = reAlphaColor(meshColors[i00], overlayAlphaScale)
                val c10 = reAlphaColor(meshColors[i10], overlayAlphaScale)
                val c11 = reAlphaColor(meshColors[i11], overlayAlphaScale)
                val c01 = reAlphaColor(meshColors[i01], overlayAlphaScale)

                val x00 = meshVerts[i00 * 2]; val y00 = meshVerts[i00 * 2 + 1]
                val x10 = meshVerts[i10 * 2]; val y10 = meshVerts[i10 * 2 + 1]
                val x11 = meshVerts[i11 * 2]; val y11 = meshVerts[i11 * 2 + 1]
                val x01 = meshVerts[i01 * 2]; val y01 = meshVerts[i01 * 2 + 1]

                if (((r + c) and 1) == 0) {
                    pushTriangle(x00, y00, c00, x10, y10, c10, x11, y11, c11)
                    pushTriangle(x00, y00, c00, x11, y11, c11, x01, y01, c01)
                } else {
                    pushTriangle(x00, y00, c00, x10, y10, c10, x01, y01, c01)
                    pushTriangle(x10, y10, c10, x11, y11, c11, x01, y01, c01)
                }
            }
        }
        val seamCol = Color.argb(26, 20, 32, 34)
        flushTriangleBatch(canvas, fillPaint, drawFacetSeams, seamCol, 0.55f * d, linePaint)
    }

    private fun reAlphaColor(argb: Int, scale: Float): Int {
        val a = (((argb ushr 24) and 0xFF) * scale).toInt().coerceIn(0, 255)
        return (argb and 0x00FFFFFF) or (a shl 24)
    }

    /**
     * Tessellates the Meadow Turtle's 3D domed carapace into 18 explicit `pi/3` & `pi/6` hexagonal-geodesic
     * scute triangles (`Canvas.VertexMode.TRIANGLES`) with true hemisphere normal `n . L_sun` shading!
     */
    fun drawTriangulatedTurtleCarapace18(
        canvas: Canvas,
        baseCx: Float,
        baseCy: Float,
        halfLenPx: Float,
        domeH: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        alpha: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val baseShellRgb = 0xFF4F6139.toInt()
        val apexLight = (0.48f + 0.54f * sunDirY.coerceIn(0.0f, 1.0f)).coerceIn(0.42f, 1.15f)
        domeRingX[0] = baseCx
        domeRingY[0] = baseCy - domeH * 1.16f
        domeRingCol[0] = scaleColorRgb(0xFF6B7F48.toInt(), apexLight, alpha)

        // Inner hexagonal vertebral/costal ring (6 vertices at theta_k = k * pi / 3)
        for (k in 0 until 6) {
            val theta = k * THIRD_PI_F
            val ct = cos(theta)
            val st = sin(theta)
            val idx = 1 + k
            domeRingX[idx] = baseCx + ct * halfLenPx * 0.56f
            domeRingY[idx] = (baseCy - domeH * 0.72f) + st * domeH * 0.24f
            val nDot = (ct * 0.48f * sunDirX + 0.76f * sunDirY + st * 0.44f * sunDirZ).coerceIn(-0.2f, 1.0f)
            val shade = (0.44f + 0.58f * nDot.coerceAtLeast(0.0f)).coerceIn(0.36f, 1.16f)
            domeRingCol[idx] = scaleColorRgb(baseShellRgb, shade, alpha)
        }

        // Outer marginal rim ring (12 vertices at theta_j = j * pi / 6)
        for (j in 0 until 12) {
            val theta = j * SIXTH_PI_F
            val ct = cos(theta)
            val st = sin(theta)
            val idx = 7 + j
            val scallop = 1.0f + 0.035f * cos(6.0f * theta)
            domeRingX[idx] = baseCx + ct * halfLenPx * scallop
            domeRingY[idx] = baseCy + st * domeH * 0.30f - (1.0f - abs(st)) * domeH * 0.08f
            val nDot = (ct * 0.82f * sunDirX + 0.38f * sunDirY + st * 0.42f * sunDirZ).coerceIn(-0.3f, 1.0f)
            val shade = (0.36f + 0.56f * nDot.coerceAtLeast(0.0f)).coerceIn(0.30f, 1.10f)
            val rimBase = if ((j and 1) == 0) 0xFF5A6B3E.toInt() else 0xFF435330.toInt()
            domeRingCol[idx] = scaleColorRgb(rimBase, shade, alpha)
        }

        beginTriangleBatch()
        // 6 inner scute crown triangles
        for (k in 0 until 6) {
            val i1 = 1 + k
            val i2 = 1 + ((k + 1) % 6)
            pushTriangle(
                domeRingX[0], domeRingY[0], domeRingCol[0],
                domeRingX[i1], domeRingY[i1], domeRingCol[i1],
                domeRingX[i2], domeRingY[i2], domeRingCol[i2],
            )
        }
        // 12 outer costal/marginal scute triangles (2 per hexagonal sector)
        for (k in 0 until 6) {
            val inA = 1 + k
            val inB = 1 + ((k + 1) % 6)
            val out0 = 7 + (k * 2)
            val out1 = 7 + ((k * 2 + 1) % 12)
            val out2 = 7 + ((k * 2 + 2) % 12)
            pushTriangle(
                domeRingX[inA], domeRingY[inA], domeRingCol[inA],
                domeRingX[out0], domeRingY[out0], domeRingCol[out0],
                domeRingX[out1], domeRingY[out1], domeRingCol[out1],
            )
            pushTriangle(
                domeRingX[inA], domeRingY[inA], domeRingCol[inA],
                domeRingX[out1], domeRingY[out1], domeRingCol[out1],
                domeRingX[inB], domeRingY[inB], domeRingCol[inB],
            )
            pushTriangle(
                domeRingX[inB], domeRingY[inB], domeRingCol[inB],
                domeRingX[out1], domeRingY[out1], domeRingCol[out1],
                domeRingX[out2], domeRingY[out2], domeRingCol[out2],
            )
        }
        val seamArgb = Color.argb((alpha * 0.62f).toInt().coerceIn(20, 170), 28, 36, 20)
        flushTriangleBatch(canvas, fillPaint, halfLenPx >= 5.5f, seamArgb, max(0.75f, domeH * 0.065f), linePaint)
    }

    /**
     * Renders a 3D geodesic 18-triangle faceted Columnar Basalt Boulder (`Canvas.VertexMode.TRIANGLES`)
     * using `pi/3` crown facets and `pi/6` basal fractures with true 3D sun normal shading.
     */
    fun drawTriangulatedGeodesicBoulder18(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rxPx: Float,
        ryPx: Float,
        sunDirX: Float,
        sunDirY: Float,
        sunDirZ: Float,
        spatialHash: Int,
        alpha: Int,
        d: Float,
        drawSeams: Boolean,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val j0 = GroveTextureVariance.signedFromHash(spatialHash, 0) * 0.14f
        val j1 = GroveTextureVariance.signedFromHash(spatialHash, 7) * 0.14f
        domeRingX[0] = cx + rxPx * j0 * 0.55f
        domeRingY[0] = cy - ryPx * (0.86f + j1 * 0.25f)
        val topShade = (0.50f + 0.50f * sunDirY.coerceIn(0.0f, 1.0f)).coerceIn(0.42f, 1.12f)
        domeRingCol[0] = scaleColorRgb(0xFF6B7B84.toInt(), topShade, alpha)

        for (k in 0 until 6) {
            val th = k * THIRD_PI_F + j0 * 0.35f
            val ct = cos(th)
            val st = sin(th)
            val jit = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, (k * 3) and 15) * 0.12f
            val idx = 1 + k
            domeRingX[idx] = cx + ct * rxPx * 0.58f * jit
            domeRingY[idx] = (cy - ryPx * 0.34f) + st * ryPx * 0.36f * jit
            val nDot = (ct * 0.62f * sunDirX + 0.68f * sunDirY + st * 0.38f * sunDirZ).coerceIn(-0.25f, 1.0f)
            domeRingCol[idx] = scaleColorRgb(0xFF5A6972.toInt(), (0.38f + 0.58f * nDot.coerceAtLeast(0.0f)), alpha)
        }

        for (j in 0 until 12) {
            val th = j * SIXTH_PI_F + j1 * 0.22f
            val ct = cos(th)
            val st = sin(th)
            val jit = 1.0f + GroveTextureVariance.signedFromHash(spatialHash, ((j + 5) * 2) and 15) * 0.11f
            val idx = 7 + j
            domeRingX[idx] = cx + ct * rxPx * jit
            domeRingY[idx] = cy + ryPx * 0.22f + st * ryPx * 0.44f * jit
            val nDot = (ct * 0.85f * sunDirX + 0.30f * sunDirY + st * 0.42f * sunDirZ).coerceIn(-0.30f, 1.0f)
            val baseCol = if (st < -0.25f) 0xFF4D6B53.toInt() else 0xFF47565E.toInt() // Subtle north-side bryophyte moss tint!
            domeRingCol[idx] = scaleColorRgb(baseCol, (0.32f + 0.56f * nDot.coerceAtLeast(0.0f)), alpha)
        }

        beginTriangleBatch()
        for (k in 0 until 6) {
            val i1 = 1 + k
            val i2 = 1 + ((k + 1) % 6)
            pushTriangle(
                domeRingX[0], domeRingY[0], domeRingCol[0],
                domeRingX[i1], domeRingY[i1], domeRingCol[i1],
                domeRingX[i2], domeRingY[i2], domeRingCol[i2],
            )
            val out0 = 7 + k * 2
            val out1 = 7 + ((k * 2 + 1) % 12)
            val out2 = 7 + ((k * 2 + 2) % 12)
            pushTriangle(domeRingX[i1], domeRingY[i1], domeRingCol[i1], domeRingX[out0], domeRingY[out0], domeRingCol[out0], domeRingX[out1], domeRingY[out1], domeRingCol[out1])
            pushTriangle(domeRingX[i1], domeRingY[i1], domeRingCol[i1], domeRingX[out1], domeRingY[out1], domeRingCol[out1], domeRingX[i2], domeRingY[i2], domeRingCol[i2])
            pushTriangle(domeRingX[i2], domeRingY[i2], domeRingCol[i2], domeRingX[out1], domeRingY[out1], domeRingCol[out1], domeRingX[out2], domeRingY[out2], domeRingCol[out2])
        }
        flushTriangleBatch(canvas, fillPaint, drawSeams, Color.argb((alpha * 0.42f).toInt(), 26, 34, 38), 0.85f * d, linePaint)
    }

    /**
     * Subdivides a statically corner-locked terrain quad `(P00, P10, P11, P01)` around its pi-harmonic
     * centroid into 4 crisp micro-shaded triangles (`Canvas.VertexMode.TRIANGLES`) for close-range 3D relief.
     */
    fun drawTerrainCellPiSubdivisionOverlay(
        canvas: Canvas,
        sx00: Float,
        sy00: Float,
        sx10: Float,
        sy10: Float,
        sx11: Float,
        sy11: Float,
        sx01: Float,
        sy01: Float,
        hillLight: Float,
        cellHash: Int,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        val cx = 0.25f * (sx00 + sx10 + sx11 + sx01)
        val cy = 0.25f * (sy00 + sy10 + sy11 + sy01)
        val piRelief = sin(PI_F * (0.35f + 0.30f * GroveTextureVariance.signedFromHash(cellHash, 4)))
        val cCent = Color.argb(26, (175 * hillLight).toInt().coerceIn(20, 255), (218 * hillLight).toInt().coerceIn(30, 255), 142)
        val cNorth = Color.argb(18, 14, 32, 26)
        val cSun = Color.argb((22 * piRelief).toInt().coerceIn(8, 28), 245, 228, 158)

        beginTriangleBatch()
        pushTriangle(sx00, sy00, cNorth, sx10, sy10, cSun, cx, cy, cCent)
        pushTriangle(sx10, sy10, cSun, sx11, sy11, cSun, cx, cy, cCent)
        pushTriangle(sx11, sy11, cSun, sx01, sy01, cNorth, cx, cy, cCent)
        pushTriangle(sx01, sy01, cNorth, sx00, sy00, cNorth, cx, cy, cCent)
        flushTriangleBatch(canvas, fillPaint, true, Color.argb(20, 96, 158, 118), 0.55f * d, linePaint)
    }

    /**
     * Renders the Steward's 6-triangle pi-pleated billowing Sanctuary Cloak (`Canvas.VertexMode.TRIANGLES`),
     * layered cowl mantle, cross-body leather botanist satchel, spiral-carved Yew staff finial, and
     * faceted hexagonal brass traveling lantern!
     */
    fun drawTriangulatedStewardCloakAndGear(
        canvas: Canvas,
        shLx: Float,
        shRx: Float,
        chestY: Float,
        shLz: Float,
        shRz: Float,
        hemLx: Float,
        hemRx: Float,
        hemY: Float,
        hemLz: Float,
        hemRz: Float,
        simTimeSec: Float,
        strideAmp: Float,
        d: Float,
        projector: GroveProjector,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        projector(shLx, chestY, shLz, pA)
        projector(shRx, chestY, shRz, pB)
        if (pA[3] <= 0f || pB[3] <= 0f) return
        val sc = pA[2].coerceIn(0.12f, 12.0f)
        val sLx = pA[0]; val sLy = pA[1]
        val sRx = pB[0]; val sRy = pB[1]
        val sMx = 0.5f * (sLx + sRx)
        val sMy = 0.5f * (sLy + sRy) - 1.4f * d * sc

        // 5 bottom hem stations with pi-harmonic pleat wave (`sin(k * pi / 2 + omega * t)`)
        val hemPtsX = FloatArray(5)
        val hemPtsY = FloatArray(5)
        for (k in 0..4) {
            val t = k / 4.0f
            val pleatLift = 0.022f * (0.4f + 0.6f * strideAmp) * sin(k * HALF_PI_F + simTimeSec * 4.2f)
            val wx = hemLx + (hemRx - hemLx) * t
            val wz = hemLz + (hemRz - hemLz) * t
            projector(wx, hemY + pleatLift, wz, pC)
            if (pC[3] <= 0f) return
            hemPtsX[k] = pC[0]
            hemPtsY[k] = pC[1]
        }

        val colTopL = 0xF0245C5E.toInt()
        val colTopM = 0xF02E7072.toInt()
        val colTopR = 0xF01C484A.toInt()
        val colFoldBright = 0xEE2B6A6D.toInt()
        val colFoldDeep = 0xEE15383A.toInt()

        beginTriangleBatch()
        pushTriangle(sLx, sLy, colTopL, sMx, sMy, colTopM, hemPtsX[1], hemPtsY[1], colFoldBright)
        pushTriangle(sLx, sLy, colTopL, hemPtsX[1], hemPtsY[1], colFoldBright, hemPtsX[0], hemPtsY[0], colFoldDeep)
        pushTriangle(sMx, sMy, colTopM, hemPtsX[2], hemPtsY[2], colFoldDeep, hemPtsX[1], hemPtsY[1], colFoldBright)
        pushTriangle(sMx, sMy, colTopM, hemPtsX[3], hemPtsY[3], colFoldBright, hemPtsX[2], hemPtsY[2], colFoldDeep)
        pushTriangle(sMx, sMy, colTopM, sRx, sRy, colTopR, hemPtsX[3], hemPtsY[3], colFoldBright)
        pushTriangle(sRx, sRy, colTopR, hemPtsX[4], hemPtsY[4], colFoldDeep, hemPtsX[3], hemPtsY[3], colFoldBright)
        flushTriangleBatch(canvas, fillPaint, true, 0x4463D5D8, max(0.6f, 0.016f * 32f * d * sc), linePaint)

        // Embroidered cyan-gold Sanctuary hem trim + layered shoulder mantle cowl + cross-body leather botanist strap
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeCap = Paint.Cap.ROUND
        linePaint.color = 0xDD63D5D8.toInt()
        linePaint.strokeWidth = max(0.95f, 0.026f * 32f * d * sc)
        detailPath.reset()
        detailPath.moveTo(hemPtsX[0], hemPtsY[0])
        for (k in 1..4) detailPath.lineTo(hemPtsX[k], hemPtsY[k])
        canvas.drawPath(detailPath, linePaint)

        // Hooded shoulder mantle capelet
        detailPath.reset()
        detailPath.moveTo(sLx - 1.5f * d * sc, sLy + 1.0f * d * sc)
        detailPath.quadTo(sMx, sMy - 2.6f * d * sc, sRx + 1.5f * d * sc, sRy + 1.0f * d * sc)
        detailPath.quadTo(sMx, sMy + 5.5f * d * sc, sLx - 1.5f * d * sc, sLy + 1.0f * d * sc)
        detailPath.close()
        fillPaint.shader = null
        fillPaint.color = 0xF2194245.toInt()
        canvas.drawPath(detailPath, fillPaint)
        linePaint.color = 0xCCE6C88A.toInt()
        linePaint.strokeWidth = max(0.8f, 0.020f * 32f * d * sc)
        canvas.drawPath(detailPath, linePaint)

        // Cross-body leather botanist satchel strap & hip pouch
        val pouchX = 0.25f * sLx + 0.75f * hemPtsX[3]
        val pouchY = 0.35f * sLy + 0.65f * hemPtsY[3]
        linePaint.color = 0xDD6D4C30.toInt()
        linePaint.strokeWidth = max(0.95f, 0.024f * 32f * d * sc)
        canvas.drawLine(sLx + (sRx - sLx) * 0.16f, sLy, pouchX, pouchY, linePaint)
        val pW = max(1.8f, 0.055f * 32f * d * sc)
        fillPaint.color = 0xEE5D3F26.toInt()
        canvas.drawRoundRect(pouchX - pW, pouchY - pW * 0.75f, pouchX + pW, pouchY + pW * 0.75f, 2f * d, 2f * d, fillPaint)
        fillPaint.color = 0xFFE6C88A.toInt()
        canvas.drawCircle(pouchX, pouchY - pW * 0.1f, max(0.7f, pW * 0.22f), fillPaint)
    }

    /**
     * Draws a faceted hexagonal brass lantern cage + warm candle core & spiral-carved Yew staff finial.
     */
    fun drawHexBrassLanternAndStaffFinial(
        canvas: Canvas,
        staffTopX: Float,
        staffTopY: Float,
        lanternX: Float,
        lanternY: Float,
        sc: Float,
        d: Float,
        fillPaint: Paint,
        linePaint: Paint,
    ) {
        if (staffTopX > -500f && staffTopY > -500f) {
            val finR = max(1.4f, 0.045f * 32f * d * sc)
            linePaint.style = Paint.Style.STROKE
            linePaint.color = 0xFFD7A86E.toInt()
            linePaint.strokeWidth = max(0.85f, 0.022f * 32f * d * sc)
            canvas.drawCircle(staffTopX, staffTopY, finR, linePaint)
            fillPaint.shader = null
            fillPaint.color = 0xCC63D5D8.toInt()
            canvas.drawCircle(staffTopX, staffTopY, finR * 0.46f, fillPaint)
        }

        if (lanternX <= -500f || lanternY <= -500f) return
        val lit = StewardLanternLighting.lanternEnabled
        val lanR = max(2.2f, 0.088f * 32f * d * sc)
        fillPaint.shader = null
        if (lit) {
            fillPaint.color = 0x48FFB74D
            canvas.drawCircle(lanternX, lanternY, lanR * 2.4f, fillPaint)
        }

        detailPath.reset()
        detailPath.moveTo(lanternX, lanternY - lanR * 1.35f)
        detailPath.lineTo(lanternX + lanR * 0.95f, lanternY - lanR * 0.65f)
        detailPath.lineTo(lanternX + lanR * 0.78f, lanternY + lanR * 0.85f)
        detailPath.lineTo(lanternX - lanR * 0.78f, lanternY + lanR * 0.85f)
        detailPath.lineTo(lanternX - lanR * 0.95f, lanternY - lanR * 0.65f)
        detailPath.close()
        fillPaint.color = if (lit) 0xCC2C2115.toInt() else 0xD8151B20.toInt()
        canvas.drawPath(detailPath, fillPaint)

        if (lit) {
            fillPaint.color = 0xFFFFE082.toInt()
            canvas.drawOval(lanternX - lanR * 0.46f, lanternY - lanR * 0.52f, lanternX + lanR * 0.46f, lanternY + lanR * 0.52f, fillPaint)
            fillPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(lanternX, lanternY - lanR * 0.08f, lanR * 0.22f, fillPaint)
            linePaint.color = 0xFFE6B85C.toInt()
        } else {
            // Unlit smoked-glass lens & dark brass wick (no glow/flame when lantern is OFF)
            fillPaint.color = 0xAA263038.toInt()
            canvas.drawOval(lanternX - lanR * 0.40f, lanternY - lanR * 0.46f, lanternX + lanR * 0.40f, lanternY + lanR * 0.46f, fillPaint)
            fillPaint.color = 0xFF3A424A.toInt()
            canvas.drawCircle(lanternX, lanternY + lanR * 0.06f, lanR * 0.16f, fillPaint)
            linePaint.color = 0xFF7B6542.toInt()
        }
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = max(0.8f, 0.020f * 32f * d * sc)
        canvas.drawPath(detailPath, linePaint)
    }

    /**
     * Rounded tessellated 3D dome/ellipsoid hemisphere or full spheroid projected directly into the
     * Z-sorted Blinn-Phong triangle batch with zero heap allocations.
     */
    fun pushTessellatedRoundedDome3D(
        cx: Float, cy: Float, cz: Float,
        rx: Float, ry: Float, rz: Float,
        latRings: Int,
        lonSegs: Int,
        baseTopArgb: Int,
        baseBotArgb: Int,
        fullSphere: Boolean = true,
        projectFn: (Float, Float, Float, FloatArray) -> Boolean,
    ) {
        val nLon = lonSegs.coerceIn(6, 20)
        val nLat = latRings.coerceIn(2, 6)
        val minPhi = if (fullSphere) -HALF_PI_F else 0.0f
        val maxPhi = HALF_PI_F
        val p00 = FloatArray(4); val p10 = FloatArray(4); val p11 = FloatArray(4); val p01 = FloatArray(4)

        for (r in 0 until nLat) {
            val f0 = r.toFloat() / nLat.toFloat()
            val f1 = (r + 1).toFloat() / nLat.toFloat()
            val phi0 = minPhi + (maxPhi - minPhi) * f0
            val phi1 = minPhi + (maxPhi - minPhi) * f1
            val cp0 = cos(phi0); val sp0 = sin(phi0)
            val cp1 = cos(phi1); val sp1 = sin(phi1)
            val col0 = computeBlinnPhongArgb(if (sp0 >= 0f) baseTopArgb else baseBotArgb, 0.25f, sp0, 0.25f, 0.45f, 0.82f, 0.35f, 0f, 0.4f, 0.9f, 0.24f, 255)
            val col1 = computeBlinnPhongArgb(if (sp1 >= 0f) baseTopArgb else baseBotArgb, 0.25f, sp1, 0.25f, 0.45f, 0.82f, 0.35f, 0f, 0.4f, 0.9f, 0.24f, 255)

            for (c in 0 until nLon) {
                val th0 = (c.toFloat() / nLon.toFloat()) * TWO_PI_F
                val th1 = ((c + 1).toFloat() / nLon.toFloat()) * TWO_PI_F
                val ct0 = cos(th0); val st0 = sin(th0)
                val ct1 = cos(th1); val st1 = sin(th1)

                val ok00 = projectFn(cx + cp0 * ct0 * rx, cy + sp0 * ry, cz + cp0 * st0 * rz, p00)
                val ok10 = projectFn(cx + cp0 * ct1 * rx, cy + sp0 * ry, cz + cp0 * st1 * rz, p10)
                val ok11 = projectFn(cx + cp1 * ct1 * rx, cy + sp1 * ry, cz + cp1 * st1 * rz, p11)
                val ok01 = projectFn(cx + cp1 * ct0 * rx, cy + sp1 * ry, cz + cp1 * st0 * rz, p01)
                if (ok00 && ok10 && ok11 && ok01) {
                    val avgD = max(0.8f, 0.25f * (p00[3] + p10[3] + p11[3] + p01[3]))
                    pushQuadWithDepth(
                        p00[0], p00[1], col0,
                        p10[0], p10[1], col0,
                        p11[0], p11[1], col1,
                        p01[0], p01[1], col1,
                        avgD,
                    )
                }
            }
        }
    }

    /**
     * Rounded tessellated 3D tapered cylinder/capsule lathe along an arbitrary 3D axis `(x0,y0,z0)->(x1,y1,z1)`.
     */
    fun pushTessellatedRoundedLathe3D(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        r0: Float, r1: Float,
        sides: Int,
        col0: Int, col1: Int,
        projectFn: (Float, Float, Float, FloatArray) -> Boolean,
    ) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1.0e-4f) return
        val ux = dx / len; val uy = dy / len; val uz = dz / len
        val ax = if (abs(uy) > 0.9f) 1f else 0f
        val ay = if (abs(uy) > 0.9f) 0f else 1f
        var px = uy * 0f - uz * ay
        var py = uz * ax - ux * 0f
        var pz = ux * ay - uy * ax
        val pLen = sqrt(px * px + py * py + pz * pz).coerceAtLeast(1.0e-4f)
        px /= pLen; py /= pLen; pz /= pLen
        val qx = uy * pz - uz * py
        val qy = uz * px - ux * pz
        val qz = ux * py - uy * px

        val nSides = sides.coerceIn(5, 16)
        val p00 = FloatArray(4); val p10 = FloatArray(4); val p11 = FloatArray(4); val p01 = FloatArray(4)
        for (s in 0 until nSides) {
            val a0 = (s.toFloat() / nSides.toFloat()) * TWO_PI_F
            val a1 = ((s + 1).toFloat() / nSides.toFloat()) * TWO_PI_F
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            val n0x = px * c0 + qx * s0; val n0y = py * c0 + qy * s0; val n0z = pz * c0 + qz * s0
            val n1x = px * c1 + qx * s1; val n1y = py * c1 + qy * s1; val n1z = pz * c1 + qz * s1
            val shade0 = computeBlinnPhongArgb(col0, n0x, n0y, n0z, 0.45f, 0.80f, 0.35f, 0f, 0.3f, 0.9f, 0.22f, 255)
            val shade1 = computeBlinnPhongArgb(col1, n1x, n1y, n1z, 0.45f, 0.80f, 0.35f, 0f, 0.3f, 0.9f, 0.22f, 255)

            val ok00 = projectFn(x0 + n0x * r0, y0 + n0y * r0, z0 + n0z * r0, p00)
            val ok10 = projectFn(x0 + n1x * r0, y0 + n1y * r0, z0 + n1z * r0, p10)
            val ok11 = projectFn(x1 + n1x * r1, y1 + n1y * r1, z1 + n1z * r1, p11)
            val ok01 = projectFn(x1 + n0x * r1, y1 + n0y * r1, z1 + n0z * r1, p01)
            if (ok00 && ok10 && ok11 && ok01) {
                val avgD = max(0.8f, 0.25f * (p00[3] + p10[3] + p11[3] + p01[3]))
                pushQuadWithDepth(
                    p00[0], p00[1], shade0,
                    p10[0], p10[1], shade0,
                    p11[0], p11[1], shade1,
                    p01[0], p01[1], shade1,
                    avgD,
                )
            }
        }
    }
}

// =================================================================================================
// 3D CLOSED-LOOP CIRCUIT CAR SIMULATION ENGINE POWERED BY SANCTUARY GROVE GRAPHIC MODULES
// =================================================================================================

enum class TrackCameraMode(val label: String) {
    CHASE_3D("Chase 3D"),
    HOOD_COCKPIT("Hood Cam"),
    HELI_ORBIT("Heli Orbit"),
    TOP_MAP("Track Map");

    fun nextMode(): TrackCameraMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }
}

enum class TrackLayoutPreset(val label: String) {
    CASCADE_LONG_S_CURVE("Cascade Long S-Curve"),
    ALPINE_HAIRPIN_GP("Alpine Hairpin GP"),
    HIGH_SPEED_BANKED_RING("Banked Speed Ring"),
    MOTOCROSS_STUNT_OFFROAD("Motocross Stunt / Offroad"),
    CUSTOM_EDITED("Custom Track");

    fun nextPreset(): TrackLayoutPreset = when (this) {
        CASCADE_LONG_S_CURVE -> ALPINE_HAIRPIN_GP
        ALPINE_HAIRPIN_GP -> HIGH_SPEED_BANKED_RING
        HIGH_SPEED_BANKED_RING -> MOTOCROSS_STUNT_OFFROAD
        MOTOCROSS_STUNT_OFFROAD -> CASCADE_LONG_S_CURVE
        CUSTOM_EDITED -> CASCADE_LONG_S_CURVE
    }
}

class FountainWaterDroplet {
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f
    var ageSec: Float = 0f
    var maxLifeSec: Float = 1.4f
}

class TrackSkidSample {
    var active: Boolean = false
    var lx: Float = 0f
    var ly: Float = 0f
    var lz: Float = 0f
    var rx: Float = 0f
    var ry: Float = 0f
    var rz: Float = 0f
    var ageSec: Float = 0f
}

enum class TrackWeatherPreset(val label: String, val shortChip: String) {
    NOAA_SYNC("Weather: NOAA History→Forecast", "NOAA"),
    CLEAR_DRY("Weather: Clear / Dry Tarmac", "DRY"),
    WET_RAIN("Weather: Wet Rain Shower", "RAIN"),
    STORM_GALE("Weather: Storm Gale + Lightning", "STORM"),
    LIGHT_SNOW("Weather: Light Snowfall", "SNOW"),
    ICE_BLIZZARD("Weather: Black Ice & Blizzard", "ICE");

    fun nextPreset(): TrackWeatherPreset {
        val vals = values()
        return vals[(ordinal + 1) % vals.size]
    }
}

class TrackSmokeParticle {
    var active: Boolean = false
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f
    var ageSec: Float = 0f
    var radiusM: Float = 0.18f
    var kind: Int = 0 // 0=tire smoke, 1=wet water spray, 2=snow/ice roost
}

class CarSparkParticle {
    var active: Boolean = false
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f
    var ageSec: Float = 0f
}

enum class DrivingVehicleArchetype(val label: String, val shortChip: String) {
    GT_SPORTS_CAR("GT-π Sports Coupe", "🏎 GT Car"),
    OFFROAD_TROPHY_TRUCK("4x4 Baja Offroad Truck", "🛻 Offroad Truck"),
    MOTOCROSS_DIRT_BIKE("MX-450 Motocross Bike", "🏍 MX Bike");

    fun nextOffroadModel(): DrivingVehicleArchetype = when (this) {
        MOTOCROSS_DIRT_BIKE -> OFFROAD_TROPHY_TRUCK
        else -> MOTOCROSS_DIRT_BIKE
    }

    fun nextAllModel(): DrivingVehicleArchetype = when (this) {
        GT_SPORTS_CAR -> MOTOCROSS_DIRT_BIKE
        MOTOCROSS_DIRT_BIKE -> OFFROAD_TROPHY_TRUCK
        OFFROAD_TROPHY_TRUCK -> GT_SPORTS_CAR
    }
}

class TrackCarBodyState(
    val name: String,
    val primaryBodyArgb: Int,
    val accentTrimArgb: Int,
) {
    var vehicleArchetype: DrivingVehicleArchetype = DrivingVehicleArchetype.GT_SPORTS_CAR
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var headingRad: Float = 0f
    var vxLocalFwd: Float = 14.0f
    var vyLocalLat: Float = 0f
    var yawRateRadSec: Float = 0f

    var steerAngleRad: Float = 0f
    var wheelSpinPhaseRad: Float = 0f
    var throttle01: Float = 0.45f
    var brake01: Float = 0f
    var brakeHoldSec: Float = 0f
    var reverseEngaged: Boolean = false
    var gearIndex: Int = 2 // 1..6
    var engineRpm: Int = 2850
    var peakRpm: Int = 2850
    var peakSpeedKmh: Int = 52
    var lateralGs: Float = 0f
    var longitudinalGs: Float = 0f
    var bodyRollRad: Float = 0f
    var bodyPitchRad: Float = 0f
    var peakSlipRad: Float = 0f
    var offTrackFactor: Float = 0f

    var trackParamS: Float = 0f
    var prevTrackParamS: Float = 0f
    var lapCount: Int = 1
    var currentLapSec: Float = 0f
    var bestLapSec: Float = 0f
    var lastLapSec: Float = 0f
    var totalDistanceKm: Float = 0f
    // Stage 131: Motocross Stunt / Offroad Ballistic Jump & Airtime Physics
    var vyWorldMps: Float = 0f
    var isAirborne: Boolean = false
    var airtimeSec: Float = 0f
    var lastJumpAirtimeSec: Float = 0f
    var bestJumpAirtimeSec: Float = 0f
    var stuntScore: Int = 0
}

/**
 * Real-time 3D Closed-Loop Circuit Car Simulation Engine (`GroveTrackLoopCarSimulation`) built directly
 * on Sanctuary Grove's graphic modules:
 *   - `GroveBotanicalAndTopographyArtist` (Rayleigh/Mie Bellingham sky dome, split-and-slip fractal PNW trees)
 *   - `GroveEcologyViewportRenderer` (traversing astronomical Sun, relative-space clouds & wind-slanted 3D rain)
 *   - `GrovePsychrometricFogEngine` (Magnus-Tetens dew-point depression & Koschmieder aerial perspective fog)
 *   - `GroveShadowProjectionEngine` (sun-projected directional ground shadows for cars, start gantry, trees & rocks)
 *   - `GrovePondWaveformEngine` (semi-transparent pi-harmonic water waveforms on the infield Reflecting Lake)
 *   - `GroveCollisionAndEffectsEngine` (woodland Salal/Huckleberry bushes & Clover flower meadows)
 *   - `GrovePiTessellationMath` (`Canvas.VertexMode.TRIANGLES` 3D sports cars, rotating pi-cylindrical wheels,
 *     superelevated banked asphalt circuit, FIA apex curbs, and 18-triangle geodesic basalt outcrops)
 *   - Live 20 Hz OBD-II ECU stream into `SenviaObdEngine.pushTrackSimulatorTelemetry(...)`!
 */
class GroveTrackLoopCarSimulation(
    val groveSim: SanctuaryGroveSimulation = SanctuaryGroveSimulation(),
) {
    companion object {
        const val NUM_SEGMENTS: Int = 96
        const val NUM_CONTROL_NODES: Int = 16
        const val TRACK_HALF_WIDTH_M: Float = 4.65f
        const val CURB_WIDTH_M: Float = 0.82f
        const val GRAVITY_SI: Float = 9.80665f
        private val GEAR_RATIOS = floatArrayOf(0f, 3.58f, 2.34f, 1.68f, 1.31f, 1.06f, 0.88f)
        private const val FINAL_DRIVE: Float = 3.73f
        private const val WHEEL_RADIUS_M: Float = 0.335f
        private const val WHEELBASE_M: Float = 2.64f
        private const val MASS_KG: Float = 1295.0f
    }

    // Closed s in [0, 2*pi) circuit stations
    val trackX = FloatArray(NUM_SEGMENTS)
    val trackY = FloatArray(NUM_SEGMENTS)
    val trackZ = FloatArray(NUM_SEGMENTS)
    val tangX = FloatArray(NUM_SEGMENTS)
    val tangZ = FloatArray(NUM_SEGMENTS)
    val normX = FloatArray(NUM_SEGMENTS)
    val normZ = FloatArray(NUM_SEGMENTS)
    val bankAngleRad = FloatArray(NUM_SEGMENTS)
    val curvatureInvM = FloatArray(NUM_SEGMENTS)
    val hasApexCurb = BooleanArray(NUM_SEGMENTS)
    val isJumpRampSeg = BooleanArray(NUM_SEGMENTS)
    val ctrlNodeX = FloatArray(NUM_CONTROL_NODES)
    val ctrlNodeY = FloatArray(NUM_CONTROL_NODES)
    val ctrlNodeZ = FloatArray(NUM_CONTROL_NODES)
    var activeTrackPreset: TrackLayoutPreset = TrackLayoutPreset.CASCADE_LONG_S_CURVE
        private set
    val isOffroadMotocrossTrack: Boolean
        get() = activeTrackPreset == TrackLayoutPreset.MOTOCROSS_STUNT_OFFROAD
    var trackEditorActive: Boolean = false
    var trackKeepAssistEnabled: Boolean = true
    var selectedControlNodeIdx: Int = 3
    var circuitLengthM: Float = 585.0f
        private set
    var sCurveSpanMeters: Float = 196.0f
        private set

    // Trackside Sanctuary Grove scenery placed cleanly outside the asphalt corridor + around the Infield Lake
    val trackTrees = ArrayList<TreeEntity>()
    val trackBushes = ArrayList<WoodlandBushEntity>()
    val trackClover = ArrayList<CloverFlowerPatch>()
    val trackBoulders = ArrayList<BasaltOutcropBoulder>()

    val playerCar = TrackCarBodyState("Senvia GT-π", 0xFF0EA5E9.toInt(), 0xFF38F8FF.toInt())
    val rivalCar = TrackCarBodyState("Cascade Pace RS", 0xFFE11D48.toInt(), 0xFFFACC15.toInt())

    val renderSyncLock: Any = Any()
    private var camFollowHeadingRad: Float = 0f
    private var camLookSmoothedX: Float = 0f
    private var camLookSmoothedY: Float = 0f
    private var camLookSmoothedZ: Float = 0f
    private var camRigInitialized: Boolean = false

    val skidRing = Array(72) { TrackSkidSample() }
    private var nextSkidIdx: Int = 0
    val smokePool = Array(40) { TrackSmokeParticle() }
    private var nextSmokeIdx: Int = 0
    val sparkPool = Array(48) { CarSparkParticle() }
    private var nextSparkIdx: Int = 0

    var driveModeAutoAi: Boolean = true
    var showRivalCar: Boolean = true
    var showPiTessellationWire: Boolean = false
    var useDriverVehicleOverlay: Boolean = true
    var fastTerrainMode: Boolean = true
    private var envSubstepTick: Int = 0
    var cleanViewMode: Boolean = true
    var cameraMode: TrackCameraMode = TrackCameraMode.CHASE_3D
    var simTimeSec: Float = 0f
        private set

    // User manual control inputs
    var userSteerInput: Float = 0f     // -1 (left) .. +1 (right)
    var userThrottleInput: Float = 0f  // 0 .. 1
    var userBrakeInput: Float = 0f     // 0 .. 1
    private var smoothSteerInput: Float = 0f
    private var smoothThrottleInput: Float = 0f
    private var smoothBrakeInput: Float = 0f
    var heliOrbitYawOffsetRad: Float = 0.42f
    var heliOrbitPitchRad: Float = 0.44f
    var lookYawOffsetRad: Float = 0f
    var lookPitchOffsetRad: Float = 0f
    var cameraZoom: Float = 1.0f
    @Volatile var lookDragActive: Boolean = false
    private var lastWallStepNs: Long = 0L

    // Camera basis for current frame
    var camEyeX: Float = 0f; private set
    var camEyeY: Float = 4f; private set
    var camEyeZ: Float = -10f; private set
    var camFwdX: Float = 0f; private set
    var camFwdY: Float = -0.18f; private set
    var camFwdZ: Float = 1f; private set
    var camRightX: Float = 1f; private set
    var camRightY: Float = 0f; private set
    var camRightZ: Float = 0f; private set
    var camUpX: Float = 0f; private set
    var camUpY: Float = 1f; private set
    var camUpZ: Float = 0f; private set

    // Infield Reflecting Lake & 3D Architectural Fountain bounds (nestled in the southwest infield basin)
    var lakeCenterX: Float = -24.0f
        private set
    private var loopCentroidX: Float = 0.0f
    private var loopCentroidZ: Float = 0.0f

    fun isInfieldSide(segIdx: Int, signedLat: Float): Boolean {
        val toCenterDot = (loopCentroidX - trackX[segIdx]) * normX[segIdx] +
            (loopCentroidZ - trackZ[segIdx]) * normZ[segIdx]
        return signedLat * toCenterDot > 0f
    }
    var lakeCenterZ: Float = 14.0f
        private set
    val lakeRadiusX: Float = 20.5f
    val lakeRadiusZ: Float = 13.5f
    val lakeSurfaceY: Float = 0.36f
    var fountainEnabled: Boolean = true
    val fountainDroplets = Array(36) { FountainWaterDroplet() }

    private var obdBroadcastAccumSec: Float = 0f
    val scheduler = PredictiveCalculationScheduler()
    private val stepDtScratch = FloatArray(1)
    var activeLodCached: SimLodPreset = SimLodPreset.LOD_HIGH
    var playerSlipstream01: Float = 0.0f
        private set
    var recommendedApexKmh: Int = 145
        private set

    // Stage 130: Shared NOAA Synoptic Weather, Surface Wetness, Snow & Black-Ice Accumulation + Traction Physics
    var weatherPreset: TrackWeatherPreset = TrackWeatherPreset.NOAA_SYNC
    var trackCloudCover01: Float = 0.30f
    var trackPrecipIntensity01: Float = 0.0f
    var trackIsSnowing: Boolean = false
    var trackStormGale01: Float = 0.0f
    var trackAirTempC: Float = 13.5f
    var trackWetness01: Float = 0.0f
    var trackSnowAccum01: Float = 0.0f
    var trackIceAccum01: Float = 0.0f
    var trackLightningFlash01: Float = 0.0f
    var trackBoltAlpha01: Float = 0.0f
    val trackBoltWorldX = FloatArray(9)
    val trackBoltWorldY = FloatArray(9)
    val trackBoltWorldZ = FloatArray(9)
    private var trackLightningCooldownSec: Float = 3.8f
    private var trackLightningAgeSec: Float = 9.0f
    private var trackThunderDelaySec: Float = -1.0f
    private var trackThunderDistM: Float = 120.0f
    private var trackWeatherRngState: Int = 0x5E7A1301
    var trackEffectiveGripMu: Float = 1.18f
        private set
    var trackHydroplaningFactor01: Float = 0.0f
        private set
    var trackSurfaceConditionLabel: String = "DRY"
        private set
    var trackWeatherSummary: String = "NOAA Sync"
        private set
    // Stage 135: Offroad Vehicle Selection (Motocross Dirt Bike vs 4x4 Baja Offroad Truck)
    var preferredOffroadVehicle: DrivingVehicleArchetype = DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE

    fun setPlayerVehicleArchetype(arch: DrivingVehicleArchetype) {
        if (arch == DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE || arch == DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK) {
            preferredOffroadVehicle = arch
        }
        com.senvia.workspace.cad.SenviaGroveObjStudioBridge.clearCompiledAssetForSim(
            com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
        )
        playerCar.vehicleArchetype = arch
        if (isOffroadMotocrossTrack) {
            rivalCar.vehicleArchetype = if (arch == DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE) {
                DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK
            } else {
                DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE
            }
            showRivalCar = true
        }
    }

    fun cyclePlayerVehicleArchetype(): DrivingVehicleArchetype {
        val next = if (isOffroadMotocrossTrack) {
            playerCar.vehicleArchetype.nextOffroadModel()
        } else {
            playerCar.vehicleArchetype.nextAllModel()
        }
        setPlayerVehicleArchetype(next)
        return next
    }

    private fun nextTrackWeatherRand01(): Float {
        trackWeatherRngState = (trackWeatherRngState * 1664525) + 1013904223
        return ((trackWeatherRngState ushr 8) and 0xFFFFFF) / 16777216.0f
    }

    fun cycleTrackWeatherPreset(): TrackWeatherPreset {
        weatherPreset = weatherPreset.nextPreset()
        when (weatherPreset) {
            TrackWeatherPreset.CLEAR_DRY -> {
                trackPrecipIntensity01 = 0f
                trackStormGale01 = 0f
                trackIsSnowing = false
                trackAirTempC = 17.5f
                trackWetness01 = 0f
                trackSnowAccum01 = 0f
                trackIceAccum01 = 0f
            }
            TrackWeatherPreset.WET_RAIN -> {
                trackAirTempC = 9.5f
                trackIsSnowing = false
                trackWetness01 = max(trackWetness01, 0.42f)
                trackIceAccum01 = (trackIceAccum01 * 0.25f)
            }
            TrackWeatherPreset.STORM_GALE -> {
                trackAirTempC = 6.8f
                trackIsSnowing = false
                trackWetness01 = max(trackWetness01, 0.72f)
                trackStormGale01 = max(trackStormGale01, 0.78f)
                trackLightningCooldownSec = 0.8f
            }
            TrackWeatherPreset.LIGHT_SNOW -> {
                trackAirTempC = -1.6f
                trackIsSnowing = true
                trackSnowAccum01 = max(trackSnowAccum01, 0.26f)
                trackIceAccum01 = max(trackIceAccum01, 0.22f)
            }
            TrackWeatherPreset.ICE_BLIZZARD -> {
                trackAirTempC = -5.4f
                trackIsSnowing = true
                trackSnowAccum01 = max(trackSnowAccum01, 0.62f)
                trackIceAccum01 = max(trackIceAccum01, 0.64f)
            }
            TrackWeatherPreset.NOAA_SYNC -> { /* Syncs smoothly on next step */ }
        }
        return weatherPreset
    }

    fun stepTrackWeatherAndSurfaceState(dt: Float) {
        val dtC = dt.coerceIn(0.005f, 0.16f)
        val snap = SenviaNoaaBiomeAndWorldManager.stepNoaaSynopticTimeline(dtC, null)
        var targetCloud = 0.30f
        var targetPrecip = 0.0f
        var targetSnow = false
        var targetStorm = 0.0f
        var targetTempC = 14.0f
        var targetSnowCap = 0.0f
        var targetIceCap = 0.0f

        when (weatherPreset) {
            TrackWeatherPreset.NOAA_SYNC -> {
                targetCloud = snap.cloudCover01.coerceIn(0.14f, 0.98f)
                targetPrecip = (snap.precipRateMmHr / 14.0f).coerceIn(0f, 1f)
                targetSnow = snap.isSnow || SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01 > 0.22f
                targetStorm = if (snap.isStormGale) 0.92f else (snap.windSpeedMps / 18f).coerceIn(0f, 0.55f)
                targetTempC = snap.tempC
                targetSnowCap = max(
                    SenviaNoaaBiomeAndWorldManager.dynamicSnowAccumulation01,
                    if (targetSnow) (0.28f + 0.58f * targetPrecip) else 0f,
                )
                targetIceCap = when {
                    targetTempC <= -2.0f && (targetPrecip > 0.15f || trackWetness01 > 0.15f || targetSnow) -> 0.82f
                    targetTempC <= 0.5f && (targetPrecip > 0.10f || trackWetness01 > 0.12f || targetSnow) -> 0.48f
                    else -> 0.0f
                }
                trackWeatherSummary = "${snap.label}: ${snap.description}"
            }
            TrackWeatherPreset.CLEAR_DRY -> {
                targetCloud = 0.16f; targetPrecip = 0f; targetSnow = false; targetStorm = 0f
                targetTempC = 17.5f; targetSnowCap = 0f; targetIceCap = 0f
                trackWeatherSummary = "Clear & Dry Tarmac"
            }
            TrackWeatherPreset.WET_RAIN -> {
                targetCloud = 0.80f; targetPrecip = 0.56f; targetSnow = false; targetStorm = 0.28f
                targetTempC = 9.5f; targetSnowCap = 0f; targetIceCap = 0f
                trackWeatherSummary = "Wet Rain Shower"
            }
            TrackWeatherPreset.STORM_GALE -> {
                targetCloud = 0.98f; targetPrecip = 0.96f; targetSnow = false; targetStorm = 1.00f
                targetTempC = 6.5f; targetSnowCap = 0f; targetIceCap = 0f
                trackWeatherSummary = "Storm Gale + Lightning"
            }
            TrackWeatherPreset.LIGHT_SNOW -> {
                targetCloud = 0.72f; targetPrecip = 0.42f; targetSnow = true; targetStorm = 0.22f
                targetTempC = -1.8f; targetSnowCap = 0.62f; targetIceCap = 0.52f
                trackWeatherSummary = "Light Snow (Accumulating)"
            }
            TrackWeatherPreset.ICE_BLIZZARD -> {
                targetCloud = 0.96f; targetPrecip = 0.94f; targetSnow = true; targetStorm = 0.86f
                targetTempC = -5.5f; targetSnowCap = 0.94f; targetIceCap = 0.92f
                trackWeatherSummary = "Black Ice & Blizzard"
            }
        }

        // Smooth synoptic weather transitions
        val cloudRate = 0.28f + 0.35f * targetStorm
        trackCloudCover01 += (targetCloud - trackCloudCover01) * min(1f, cloudRate * dtC)
        trackPrecipIntensity01 += (targetPrecip - trackPrecipIntensity01) * min(1f, 0.62f * dtC)
        trackIsSnowing = targetSnow
        trackStormGale01 += (targetStorm - trackStormGale01) * min(1f, 0.50f * dtC)
        trackAirTempC += (targetTempC - trackAirTempC) * min(1f, 0.35f * dtC)

        // Coupled thermodynamic tarmac moisture, snowpack & black-ice freeze/thaw solver
        if (!trackIsSnowing && trackPrecipIntensity01 > 0.05f) {
            trackWetness01 = (trackWetness01 + 0.11f * trackPrecipIntensity01 * dtC).coerceIn(0f, 1f)
        } else if (trackAirTempC > 1.0f && trackPrecipIntensity01 < 0.05f) {
            val dryRate = 0.032f + 0.028f * (trackAirTempC / 18f).coerceIn(0f, 1.2f)
            trackWetness01 = (trackWetness01 - dryRate * dtC).coerceIn(0f, 1f)
        }

        if (trackIsSnowing && trackPrecipIntensity01 > 0.05f) {
            val accumRate = 0.055f * (0.35f + 0.65f * trackPrecipIntensity01)
            trackSnowAccum01 += (targetSnowCap - trackSnowAccum01) * min(1f, accumRate * dtC * 2.2f)
            trackSnowAccum01 = (trackSnowAccum01 + 0.022f * trackPrecipIntensity01 * dtC).coerceIn(0f, targetSnowCap.coerceAtLeast(0.95f))
        } else if (trackAirTempC > 0.8f && trackSnowAccum01 > 0f) {
            val melt = (0.048f * ((trackAirTempC - 0.8f) / 10f).coerceIn(0.20f, 1.5f) * dtC).coerceAtMost(trackSnowAccum01)
            trackSnowAccum01 = (trackSnowAccum01 - melt).coerceIn(0f, 1f)
            trackWetness01 = (trackWetness01 + melt * 0.65f).coerceIn(0f, 1f)
        }

        if (trackAirTempC <= 0.5f) {
            val freezeDrive = ((0.5f - trackAirTempC) / 4.5f).coerceIn(0.18f, 1.45f)
            if (trackWetness01 > 0.02f) {
                val frozenWater = (0.095f * freezeDrive * dtC).coerceAtMost(trackWetness01)
                trackWetness01 = (trackWetness01 - frozenWater).coerceIn(0f, 1f)
                trackIceAccum01 = (trackIceAccum01 + frozenWater * 1.15f).coerceIn(0f, 0.96f)
            }
            if (trackIsSnowing || trackSnowAccum01 > 0.08f) {
                val glazeBuild = 0.036f * freezeDrive * (trackPrecipIntensity01 + 0.42f * trackSnowAccum01) * dtC
                if (trackIceAccum01 < targetIceCap) {
                    trackIceAccum01 = (trackIceAccum01 + glazeBuild).coerceAtMost(targetIceCap.coerceAtLeast(0.94f))
                }
            }
        } else if (trackAirTempC > 0.8f && trackIceAccum01 > 0f) {
            val thaw = (0.056f * ((trackAirTempC - 0.8f) / 10f).coerceIn(0.22f, 1.5f) * dtC).coerceAtMost(trackIceAccum01)
            trackIceAccum01 = (trackIceAccum01 - thaw).coerceIn(0f, 1f)
            trackWetness01 = (trackWetness01 + thaw * 0.85f).coerceIn(0f, 1f)
        }

        // Sync shared Sanctuary Grove cloud deck weather mode for Software sky dome harmony
        groveSim.skyClouds.weatherMode = when (weatherPreset) {
            TrackWeatherPreset.CLEAR_DRY -> GroveWeatherMode.CLEAR_DAWN_DEW
            TrackWeatherPreset.WET_RAIN -> GroveWeatherMode.RAIN_SHOWER
            TrackWeatherPreset.STORM_GALE -> GroveWeatherMode.TEMPEST_GALE
            TrackWeatherPreset.LIGHT_SNOW -> GroveWeatherMode.RAIN_SHOWER
            TrackWeatherPreset.ICE_BLIZZARD -> GroveWeatherMode.TEMPEST_GALE
            TrackWeatherPreset.NOAA_SYNC -> when {
                trackStormGale01 > 0.65f -> GroveWeatherMode.TEMPEST_GALE
                trackPrecipIntensity01 > 0.45f -> GroveWeatherMode.HEAVY_SQUALL
                trackPrecipIntensity01 > 0.12f -> GroveWeatherMode.RAIN_SHOWER
                else -> GroveWeatherMode.AUTO_HYDROLOGICAL
            }
        }

        // Delayed rolling thunder audio
        if (trackThunderDelaySec >= 0f) {
            trackThunderDelaySec -= dtC
            if (trackThunderDelaySec <= 0f) {
                trackThunderDelaySec = -1f
                SimProceduralSoundEngine.triggerLightningThunderBoom(trackThunderDistM)
            }
        }

        // Storm Gale 3D Forked Lightning Bolt & Ambient Flash
        if (trackLightningAgeSec < 0.44f) {
            trackLightningAgeSec += dtC
            val u = (trackLightningAgeSec / 0.44f).coerceIn(0f, 1f)
            val p1 = if (u < 0.24f) (1f - u * 2.2f) else 0f
            val p2 = if (u in 0.30f..0.64f) sin(((u - 0.30f) / 0.34f) * PI.toFloat()) * 0.82f else 0f
            trackLightningFlash01 = max(p1, p2).coerceIn(0f, 1f)
            trackBoltAlpha01 = if (u < 0.68f) max(p1, p2).coerceIn(0f, 1f) else 0f
        } else {
            trackLightningFlash01 = 0f
            trackBoltAlpha01 = 0f
        }

        if (trackStormGale01 > 0.60f && !trackIsSnowing) {
            trackLightningCooldownSec -= dtC
            if (trackLightningCooldownSec <= 0f) {
                trackLightningCooldownSec = 3.2f + nextTrackWeatherRand01() * 4.8f
                val dist = 68f + nextTrackWeatherRand01() * 88f
                val az = playerCar.headingRad + (nextTrackWeatherRand01() - 0.5f) * 1.45f
                val gx = playerCar.x + cos(az) * dist
                val gz = playerCar.z + sin(az) * dist
                val gy = sampleLandscapeGroundY(gx, gz)
                val topY = gy + 58f + nextTrackWeatherRand01() * 24f
                for (k in 0 until 9) {
                    val f = k / 8.0f
                    val jag = sin(f * PI.toFloat()) * 7.8f
                    trackBoltWorldX[k] = gx + (nextTrackWeatherRand01() - 0.5f) * jag
                    trackBoltWorldY[k] = topY + (gy - topY) * f
                    trackBoltWorldZ[k] = gz + (nextTrackWeatherRand01() - 0.5f) * jag
                }
                trackLightningAgeSec = 0f
                trackThunderDistM = dist * 2.8f
                trackThunderDelaySec = (dist / 170f).coerceIn(0.18f, 1.35f)
            }
        }

        trackSurfaceConditionLabel = when {
            trackIceAccum01 >= 0.42f -> "BLACK ICE"
            trackIceAccum01 >= 0.14f -> "ICY GLAZE"
            trackSnowAccum01 >= 0.28f -> "SNOWPACK"
            trackWetness01 >= 0.26f -> "WET"
            trackWetness01 >= 0.08f -> "DAMP"
            else -> "DRY"
        }
    }

    init {
        seedControlNodesForPreset(TrackLayoutPreset.CASCADE_LONG_S_CURVE)
        seedFountainDroplets()
        buildClosedPiHarmonicCircuitAndScenery()
        resetCarsOnGrid()
    }

    private fun seedFountainDroplets() {
        for (i in fountainDroplets.indices) {
            respawnFountainDroplet(fountainDroplets[i], i, initialSpread = true)
        }
    }

    private fun respawnFountainDroplet(drop: FountainWaterDroplet, idx: Int, initialSpread: Boolean) {
        val isCentralGeyser = (idx % 3 == 0)
        val ang = idx * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F + simTimeSec * 1.3f
        drop.x = lakeCenterX + cos(ang) * (if (isCentralGeyser) 0.25f else 0.95f)
        drop.z = lakeCenterZ + sin(ang) * (if (isCentralGeyser) 0.25f else 0.95f)
        drop.y = lakeSurfaceY + (if (isCentralGeyser) 1.38f else 0.92f)
        val speedOut = if (isCentralGeyser) (0.75f + (idx % 5) * 0.22f) else (3.35f + (idx % 4) * 0.45f)
        drop.vx = cos(ang) * speedOut
        drop.vz = sin(ang) * speedOut
        drop.vy = if (isCentralGeyser) (9.85f + (idx % 4) * 0.55f) else (6.95f + (idx % 3) * 0.45f)
        drop.maxLifeSec = if (isCentralGeyser) 1.95f else 1.48f
        drop.ageSec = if (initialSpread) ((idx.toFloat() / fountainDroplets.size.toFloat()) * drop.maxLifeSec) else 0f
        if (initialSpread && drop.ageSec > 0.02f) {
            val t = drop.ageSec
            drop.x += drop.vx * t
            drop.z += drop.vz * t
            drop.y = (drop.y + drop.vy * t - 0.5f * GRAVITY_SI * t * t).coerceAtLeast(lakeSurfaceY)
            drop.vy -= GRAVITY_SI * t
        }
    }

    private fun stepFountainDroplets(dt: Float) {
        if (!fountainEnabled) return
        val windX = 0.65f
        val windZ = 0.25f
        for (i in fountainDroplets.indices) {
            val d = fountainDroplets[i]
            d.ageSec += dt
            d.vx += (windX - d.vx * 0.12f) * dt
            d.vz += (windZ - d.vz * 0.12f) * dt
            d.vy -= GRAVITY_SI * dt
            d.x += d.vx * dt
            d.y += d.vy * dt
            d.z += d.vz * dt
            if (d.y <= lakeSurfaceY || d.ageSec >= d.maxLifeSec) {
                respawnFountainDroplet(d, i, initialSpread = false)
            }
        }
    }

    /**
     * Seeds the 16 periodic B-spline control nodes for the selected circuit preset.
     * `CASCADE_LONG_S_CURVE` features an elongated 195 m multi-apex flowing S-Curve Essess section
     * along the northern & eastern valley corridor sweeping around the Infield Fountain Lake!
     */
    fun seedControlNodesForPreset(preset: TrackLayoutPreset) {
        activeTrackPreset = preset
        for (k in 0 until NUM_CONTROL_NODES) {
            val s = (k.toFloat() / NUM_CONTROL_NODES.toFloat()) * GrovePiTessellationMath.TWO_PI_F
            when (preset) {
                TrackLayoutPreset.ALPINE_HAIRPIN_GP -> {
                    ctrlNodeX[k] = 84.0f * cos(s) + 18.0f * cos(2.0f * s) - 9.0f * sin(3.0f * s)
                    ctrlNodeZ[k] = 52.0f * sin(s) - 15.0f * sin(2.0f * s) + 10.0f * cos(3.0f * s)
                    ctrlNodeY[k] = 0.85f + 1.65f * sin(s + 0.4f) + 0.65f * cos(2.0f * s)
                }
                TrackLayoutPreset.HIGH_SPEED_BANKED_RING -> {
                    val chicane = if (k in 6..9) (if (k % 2 == 0) 11.5f else -11.5f) else 0f
                    ctrlNodeX[k] = (92.0f + chicane * 0.5f) * cos(s)
                    ctrlNodeZ[k] = (58.0f + chicane) * sin(s)
                    ctrlNodeY[k] = 0.78f + 1.15f * cos(s)
                }
                TrackLayoutPreset.MOTOCROSS_STUNT_OFFROAD -> {
                    // Stage 131: Motocross Stunt & Offroad Vehicle Stadium Track with sweeping dirt berms,
                    // rhythm section kink & wide jump corridors!
                    val kink = 14.0f * sin(3.0f * s)
                    ctrlNodeX[k] = (96.0f + kink * 0.65f) * cos(s) + 12.0f * cos(2.0f * s)
                    ctrlNodeZ[k] = (64.0f + kink * 0.85f) * sin(s) - 10.0f * sin(2.0f * s)
                    ctrlNodeY[k] = 0.82f + 1.25f * sin(s + 0.35f)
                }
                else -> {
                    // CASCADE_LONG_S_CURVE: Extended 108 m x 68 m circuit (~580 m loop) with a sweeping 7-node Long S-Curve
                    // stretching over 215 m across the northern & eastern valley corridor (`s in [0.65 .. 3.75]`, nodes 2..10)!
                    val sCurveWindow = exp(-((s - 2.15f) * (s - 2.15f)) / 1.48f)
                    val sWaveRadial = 28.5f * sCurveWindow * sin(3.2f * (s - 0.65f))
                    val radX = 108.0f + sWaveRadial * 0.76f
                    val radZ = 68.0f + sWaveRadial * 0.96f
                    ctrlNodeX[k] = radX * cos(s) + 14.0f * cos(2.0f * s)
                    ctrlNodeZ[k] = radZ * sin(s) + 9.5f * sin(2.0f * s)
                    ctrlNodeY[k] = 0.76f + 1.48f * sin(s + GrovePiTessellationMath.SIXTH_PI_F) +
                        0.62f * cos(2.0f * s - GrovePiTessellationMath.THIRD_PI_F)
                }
            }
        }
        lakeCenterX = -24.0f
        lakeCenterZ = 14.0f
    }

    fun applyTrackPreset(preset: TrackLayoutPreset) {
        seedControlNodesForPreset(preset)
        if (preset == TrackLayoutPreset.MOTOCROSS_STUNT_OFFROAD) {
            // Clear any stale CAD hot-swap asset so both MX Bike & Offroad Truck render unmistakably!
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.clearCompiledAssetForSim(
                com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
            )
            // Deploy BOTH Motocross Dirt Bike and 4x4 Offroad Truck simultaneously on the stunt track!
            playerCar.vehicleArchetype = preferredOffroadVehicle
            rivalCar.vehicleArchetype = if (preferredOffroadVehicle == DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE) {
                DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK
            } else {
                DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE
            }
            showRivalCar = true
        } else {
            playerCar.vehicleArchetype = DrivingVehicleArchetype.GT_SPORTS_CAR
            rivalCar.vehicleArchetype = DrivingVehicleArchetype.GT_SPORTS_CAR
        }
        buildClosedPiHarmonicCircuitAndScenery()
        resetCarsOnGrid()
    }

    fun moveControlNodeWorld(nodeIdx: Int, newX: Float, newZ: Float) {
        val k = ((nodeIdx % NUM_CONTROL_NODES) + NUM_CONTROL_NODES) % NUM_CONTROL_NODES
        ctrlNodeX[k] = newX.coerceIn(-155.0f, 155.0f)
        ctrlNodeZ[k] = newZ.coerceIn(-115.0f, 115.0f)
        activeTrackPreset = TrackLayoutPreset.CUSTOM_EDITED
        buildClosedPiHarmonicCircuitAndScenery(rebuildTreesFull = false)
    }

    fun adjustSelectedNodeElevation(deltaY: Float) {
        val k = ((selectedControlNodeIdx % NUM_CONTROL_NODES) + NUM_CONTROL_NODES) % NUM_CONTROL_NODES
        ctrlNodeY[k] = (ctrlNodeY[k] + deltaY).coerceIn(0.20f, 5.50f)
        activeTrackPreset = TrackLayoutPreset.CUSTOM_EDITED
        buildClosedPiHarmonicCircuitAndScenery(rebuildTreesFull = false)
    }

    fun smoothControlPolygonOnce() {
        val nx = FloatArray(NUM_CONTROL_NODES)
        val nz = FloatArray(NUM_CONTROL_NODES)
        for (k in 0 until NUM_CONTROL_NODES) {
            val prev = (k - 1 + NUM_CONTROL_NODES) % NUM_CONTROL_NODES
            val next = (k + 1) % NUM_CONTROL_NODES
            nx[k] = 0.22f * ctrlNodeX[prev] + 0.56f * ctrlNodeX[k] + 0.22f * ctrlNodeX[next]
            nz[k] = 0.22f * ctrlNodeZ[prev] + 0.56f * ctrlNodeZ[k] + 0.22f * ctrlNodeZ[next]
        }
        for (k in 0 until NUM_CONTROL_NODES) {
            ctrlNodeX[k] = nx[k]
            ctrlNodeZ[k] = nz[k]
        }
        activeTrackPreset = TrackLayoutPreset.CUSTOM_EDITED
        buildClosedPiHarmonicCircuitAndScenery(rebuildTreesFull = true)
    }

    fun exportControlNodesCsv(): String {
        val sb = StringBuilder()
        for (k in 0 until NUM_CONTROL_NODES) {
            if (k > 0) sb.append(';')
            sb.append(String.format(Locale.US, "%.2f,%.2f,%.2f", ctrlNodeX[k], ctrlNodeY[k], ctrlNodeZ[k]))
        }
        return sb.toString()
    }

    fun importControlNodesCsv(csv: String): Boolean {
        if (csv.isBlank()) return false
        val parts = csv.split(';')
        if (parts.size != NUM_CONTROL_NODES) return false
        val tx = FloatArray(NUM_CONTROL_NODES)
        val ty = FloatArray(NUM_CONTROL_NODES)
        val tz = FloatArray(NUM_CONTROL_NODES)
        for (k in 0 until NUM_CONTROL_NODES) {
            val nums = parts[k].split(',')
            if (nums.size < 3) return false
            tx[k] = nums[0].toFloatOrNull() ?: return false
            ty[k] = nums[1].toFloatOrNull() ?: return false
            tz[k] = nums[2].toFloatOrNull() ?: return false
        }
        for (k in 0 until NUM_CONTROL_NODES) {
            ctrlNodeX[k] = tx[k].coerceIn(-155f, 155f)
            ctrlNodeY[k] = ty[k].coerceIn(0.2f, 5.5f)
            ctrlNodeZ[k] = tz[k].coerceIn(-115f, 115f)
        }
        activeTrackPreset = TrackLayoutPreset.CUSTOM_EDITED
        buildClosedPiHarmonicCircuitAndScenery(rebuildTreesFull = true)
        resetCarsOnGrid()
        return true
    }

    /**
     * Evaluates the closed C^2 Periodic Uniform Cubic B-Spline circuit curve `(X(s), Y(s), Z(s))`
     * across the 16 editable control nodes for `s in [0, 2*pi)`.
     */
    fun evalCircuitCenterline(sRad: Float, outXYZ: FloatArray) {
        val s = GrovePiTessellationMath.wrapAngleTwoPi(sRad)
        val scaled = (s / GrovePiTessellationMath.TWO_PI_F) * NUM_CONTROL_NODES.toFloat()
        val k0 = scaled.toInt() % NUM_CONTROL_NODES
        val u = (scaled - scaled.toInt().toFloat()).coerceIn(0.0f, 1.0f)
        val u2 = u * u
        val u3 = u2 * u
        val oneMinusU = 1.0f - u

        val b0 = (oneMinusU * oneMinusU * oneMinusU) / 6.0f
        val b1 = (3.0f * u3 - 6.0f * u2 + 4.0f) / 6.0f
        val b2 = (-3.0f * u3 + 3.0f * u2 + 3.0f * u + 1.0f) / 6.0f
        val b3 = u3 / 6.0f

        val im1 = (k0 - 1 + NUM_CONTROL_NODES) % NUM_CONTROL_NODES
        val i0 = k0
        val ip1 = (k0 + 1) % NUM_CONTROL_NODES
        val ip2 = (k0 + 2) % NUM_CONTROL_NODES

        outXYZ[0] = b0 * ctrlNodeX[im1] + b1 * ctrlNodeX[i0] + b2 * ctrlNodeX[ip1] + b3 * ctrlNodeX[ip2]
        outXYZ[1] = b0 * ctrlNodeY[im1] + b1 * ctrlNodeY[i0] + b2 * ctrlNodeY[ip1] + b3 * ctrlNodeY[ip2]
        outXYZ[2] = b0 * ctrlNodeZ[im1] + b1 * ctrlNodeZ[i0] + b2 * ctrlNodeZ[ip1] + b3 * ctrlNodeZ[ip2]
    }

    fun finalizeTrackEditScenery() {
        buildClosedPiHarmonicCircuitAndScenery(rebuildTreesFull = true)
    }

    private fun buildClosedPiHarmonicCircuitAndScenery(rebuildTreesFull: Boolean = true) {
        val pt = FloatArray(3)
        val isMx = (activeTrackPreset == TrackLayoutPreset.MOTOCROSS_STUNT_OFFROAD)
        for (i in 0 until NUM_SEGMENTS) {
            val s = (i.toFloat() / NUM_SEGMENTS.toFloat()) * GrovePiTessellationMath.TWO_PI_F
            evalCircuitCenterline(s, pt)
            trackX[i] = pt[0]
            var yVal = pt[1]
            var rampHere = false
            if (isMx) {
                // 1) Big-Air Tabletop Stunt Jump (segments 12..24)
                if (i in 12..24) {
                    val u = (i - 12) / 12.0f
                    val hBoost = when {
                        u < 0.34f -> (u / 0.34f) * 3.55f
                        u < 0.68f -> 3.55f
                        else -> ((1.0f - u) / 0.32f) * 3.55f
                    }
                    yVal += hBoost
                    rampHere = (u < 0.38f || u > 0.66f)
                }
                // 2) Triple Motocross Whoops / Rhythm Rollers (segments 34..50)
                if (i in 34..50) {
                    val u = (i - 34) / 16.0f
                    yVal += max(0f, sin(u * 3.0f * GrovePiTessellationMath.TWO_PI_F) * 1.25f)
                    rampHere = true
                }
                // 3) Mega Step-Up Stunt Ramp (segments 64..76)
                if (i in 64..76) {
                    val u = (i - 64) / 12.0f
                    val hBoost = if (u < 0.45f) (u / 0.45f) * 4.35f else ((1.0f - u) / 0.55f) * 4.35f
                    yVal += hBoost
                    rampHere = true
                }
                // 4) Camelback Double Jump (segments 96..108)
                if (i in 96..108) {
                    val u = (i - 96) / 12.0f
                    yVal += sin(u * GrovePiTessellationMath.TWO_PI_F).let { v -> abs(v) * 2.55f }
                    rampHere = true
                }
            }
            isJumpRampSeg[i] = rampHere
            trackY[i] = yVal
            trackZ[i] = pt[2]
        }

        var totalLen = 0f
        for (i in 0 until NUM_SEGMENTS) {
            val prev = (i - 1 + NUM_SEGMENTS) % NUM_SEGMENTS
            val next = (i + 1) % NUM_SEGMENTS
            val dx = trackX[next] - trackX[prev]
            val dz = trackZ[next] - trackZ[prev]
            val len = sqrt(dx * dx + dz * dz).coerceAtLeast(1.0e-3f)
            tangX[i] = dx / len
            tangZ[i] = dz / len
            // Right-hand outward lateral normal
            normX[i] = -tangZ[i]
            normZ[i] = tangX[i]

            val segDx = trackX[next] - trackX[i]
            val segDz = trackZ[next] - trackZ[i]
            val segLen = sqrt(segDx * segDx + segDz * segDz).coerceAtLeast(0.5f)
            totalLen += segLen

            val d2x = trackX[next] - 2.0f * trackX[i] + trackX[prev]
            val d2z = trackZ[next] - 2.0f * trackZ[i] + trackZ[prev]
            val cross = (dx * 0.5f) * d2z - (dz * 0.5f) * d2x
            val denom = (segLen * segLen * segLen).coerceAtLeast(1.0f)
            val kappa = (cross / denom).coerceIn(-0.085f, 0.085f)
            curvatureInvM[i] = kappa
            // Superelevated banked corners (extra-steep stadium dirt berms on Motocross Stunt track!)
            val maxBank = if (isMx) (GrovePiTessellationMath.PI_F / 7.5f) else (GrovePiTessellationMath.PI_F / 10.0f)
            val bankScale = if (isMx) 25.0f else 21.5f
            bankAngleRad[i] = atan((bankScale * bankScale * kappa) / GRAVITY_SI).coerceIn(-maxBank, maxBank)
            hasApexCurb[i] = abs(kappa) >= 0.0135f
        }
        circuitLengthM = totalLen.coerceAtLeast(200f)
        var sumCx = 0f
        var sumCz = 0f
        for (i in 0 until NUM_SEGMENTS) {
            sumCx += trackX[i]
            sumCz += trackZ[i]
        }
        loopCentroidX = sumCx / NUM_SEGMENTS.toFloat()
        loopCentroidZ = sumCz / NUM_SEGMENTS.toFloat()

        // Measure longest contiguous alternating S-curve inflection section [m]
        var sBendAccumM = 0f
        var bestSBendM = 0f
        var signChanges = 0
        var prevSign = 0
        for (i in 0 until NUM_SEGMENTS) {
            val next = (i + 1) % NUM_SEGMENTS
            val segL = sqrt((trackX[next] - trackX[i]) * (trackX[next] - trackX[i]) + (trackZ[next] - trackZ[i]) * (trackZ[next] - trackZ[i]))
            val kVal = curvatureInvM[i]
            val sgn = if (kVal > 0.0045f) 1 else if (kVal < -0.0045f) -1 else 0
            if (sgn != 0) {
                if (prevSign != 0 && sgn != prevSign) signChanges += 1
                prevSign = sgn
                sBendAccumM += segL
                if (signChanges >= 1 && sBendAccumM > bestSBendM) bestSBendM = sBendAccumM
            } else if (sBendAccumM > 0f) {
                sBendAccumM = max(0f, sBendAccumM - segL * 0.5f)
            }
        }
        sCurveSpanMeters = bestSBendM.coerceAtLeast(110.0f)

        if (!rebuildTreesFull) return

        // Ensure Grove textures and canonical world are initialized so all shared Grove renderers have live state
        if (groveSim.treeEntities.isEmpty()) {
            groveSim.seedCanonicalSanctuaryWorld()
        }
        groveSim.solarTracker.chronometer.evaluateForDiurnalAndSeason(
            groveSim.diurnalPhase,
            groveSim.microEcology.currentSeason,
        )

        // Seed 20 trackside Pacific Northwest trees using Sanctuary Grove's exact TreeSpeciesGenome & FractalGrowthSolver!
        trackTrees.clear()
        val baseTrees = groveSim.treeEntities
        if (baseTrees.isNotEmpty()) {
            for (tIdx in 0 until 18) {
                val seg = (tIdx * NUM_SEGMENTS) / 18
                val side = if (tIdx % 3 == 0) -1.0f else 1.0f
                val clearance = TRACK_HALF_WIDTH_M + 7.6f + (tIdx % 4) * 3.2f
                val tx = trackX[seg] + normX[seg] * side * clearance
                val tz = trackZ[seg] + normZ[seg] * side * clearance
                if (isPointOnTrackCorridor(tx, tz, TRACK_HALF_WIDTH_M + 6.8f)) continue
                val template = baseTrees[tIdx % baseTrees.size]
                val te = TreeEntity(
                    entityIndex = 200 + tIdx,
                    genome = template.genome,
                    rootSeed = 4109L + tIdx * 137L,
                    canopySeed = 6203L + tIdx * 193L,
                    baseX = groveSim.fieldRegistry.worldExtentX() * 0.5f,
                    baseZ = groveSim.fieldRegistry.worldExtentZ() * 0.5f,
                    maturityScale = (0.76f + 0.34f * ((tIdx * 7) % 5) / 4.0f),
                )
                trackTrees.add(te)
            }
            groveSim.fractalGrowthSolver.step(
                groveSim.fieldRegistry,
                trackTrees,
                groveSim.steward,
                dt = 0.04f,
                forceFullRebuild = true,
            )
            // Shift each built tree's world coordinates onto its exact 3D trackside elevation!
            val centerRefX = groveSim.fieldRegistry.worldExtentX() * 0.5f
            val centerRefZ = groveSim.fieldRegistry.worldExtentZ() * 0.5f
            val baseGroundRef = groveSim.fieldRegistry.terrainHeightAt(centerRefX, centerRefZ)
            for (k in trackTrees.indices) {
                val seg = (k * NUM_SEGMENTS) / 18
                val side = if (k % 3 == 0) -1.0f else 1.0f
                var clearance = TRACK_HALF_WIDTH_M + 7.6f + (k % 4) * 3.2f
                var wx = trackX[seg] + normX[seg] * side * clearance
                var wz = trackZ[seg] + normZ[seg] * side * clearance
                var pushTries = 0
                while (isPointOnTrackCorridor(wx, wz, TRACK_HALF_WIDTH_M + 6.8f) && pushTries < 5) {
                    clearance += 3.5f
                    wx = trackX[seg] + normX[seg] * side * clearance
                    wz = trackZ[seg] + normZ[seg] * side * clearance
                    pushTries++
                }
                trackTrees[k].baseX = wx
                trackTrees[k].baseZ = wz
                val wy = sampleLandscapeGroundY(wx, wz)
                val dxShift = wx - centerRefX
                val dyShift = wy - baseGroundRef
                val dzShift = wz - centerRefZ
                val te = trackTrees[k]
                for (sIdx in te.canopySegments.indices) {
                    val segBranch = te.canopySegments[sIdx]
                    te.canopySegments[sIdx] = segBranch.copy(
                        x0 = segBranch.x0 + dxShift,
                        y0 = segBranch.y0 + dyShift,
                        z0 = segBranch.z0 + dzShift,
                        x1 = segBranch.x1 + dxShift,
                        y1 = segBranch.y1 + dyShift,
                        z1 = segBranch.z1 + dzShift,
                    )
                }
            }
        }

        // Seed 16 Woodland Bushes, 18 Clover Flower Patches & 12 Geodesic Basalt Boulders using pi-golden-angle distribution
        trackBushes.clear()
        val bushSpecies = WoodlandBushSpecies.values()
        for (bIdx in 0 until 14) {
            val seg = ((bIdx * 6) + 3) % NUM_SEGMENTS
            val side = if ((bIdx and 1) == 0) 1.0f else -1.0f
            val dist = TRACK_HALF_WIDTH_M + 5.2f + (bIdx % 3) * 2.2f
            val bx = trackX[seg] + normX[seg] * side * dist
            val bz = trackZ[seg] + normZ[seg] * side * dist
            if (!isPointOnTrackCorridor(bx, bz, TRACK_HALF_WIDTH_M + 4.6f)) {
                trackBushes.add(
                    WoodlandBushEntity(
                        bushIndex = bIdx,
                        species = bushSpecies[bIdx % bushSpecies.size],
                        x = bx,
                        z = bz,
                        crownRadiusM = 0.72f + 0.24f * (bIdx % 3),
                        heightM = 0.68f + 0.22f * (bIdx % 3),
                        seedPhase = bIdx * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F,
                    )
                )
            }
        }

        trackClover.clear()
        for (cIdx in 0 until 18) {
            val angle = cIdx * GrovePiTessellationMath.GOLDEN_ANGLE_PI_F
            val radFrac = 1.12f + 0.28f * (cIdx % 3)
            val cx = lakeCenterX + cos(angle) * lakeRadiusX * radFrac
            val cz = lakeCenterZ + sin(angle) * lakeRadiusZ * radFrac
            if (!isPointOnTrackCorridor(cx, cz, TRACK_HALF_WIDTH_M + 1.2f)) {
                trackClover.add(
                    CloverFlowerPatch(
                        patchIndex = cIdx,
                        x = cx,
                        z = cz,
                        radiusM = 0.85f + 0.25f * (cIdx % 3),
                        pinkBlossomVariety = (cIdx % 2 == 1),
                        flowerCount = 6 + (cIdx % 5),
                        seedAngleRad = angle,
                    )
                )
            }
        }

        trackBoulders.clear()
        for (rIdx in 0 until 10) {
            val seg = ((rIdx * 8) + 5) % NUM_SEGMENTS
            val side = if (rIdx % 3 == 0) -1.0f else 1.0f
            val dist = TRACK_HALF_WIDTH_M + 5.6f + (rIdx % 3) * 2.4f
            val rx = trackX[seg] + normX[seg] * side * dist
            val rz = trackZ[seg] + normZ[seg] * side * dist
            if (!isPointOnTrackCorridor(rx, rz, TRACK_HALF_WIDTH_M + 4.8f)) {
                val baseR = 0.68f + 0.36f * (rIdx % 4)
                trackBoulders.add(
                    BasaltOutcropBoulder(
                        id = 300 + rIdx,
                        x = rx,
                        z = rz,
                        radiusX = baseR * 1.15f,
                        radiusY = baseR * 0.78f,
                        radiusZ = baseR,
                    )
                )
            }
        }
    }

    private fun isPointOnTrackCorridor(px: Float, pz: Float, minClearanceM: Float): Boolean {
        val limSq = minClearanceM * minClearanceM
        for (i in 0 until NUM_SEGMENTS) {
            val j = (i + 1) % NUM_SEGMENTS
            val ax = trackX[i]; val az = trackZ[i]
            val abx = trackX[j] - ax; val abz = trackZ[j] - az
            val abLenSq = (abx * abx + abz * abz).coerceAtLeast(1e-4f)
            val t = (((px - ax) * abx + (pz - az) * abz) / abLenSq).coerceIn(0f, 1f)
            val cx = ax + abx * t
            val cz = az + abz * t
            val dx = px - cx; val dz = pz - cz
            if (dx * dx + dz * dz < limSq) return true
        }
        return false
    }

    fun sampleLandscapeGroundY(wx: Float, wz: Float): Float {
        // Check infield lake basin depression first
        val ldx = (wx - lakeCenterX) / lakeRadiusX
        val ldz = (wz - lakeCenterZ) / lakeRadiusZ
        val lakeNormSq = ldx * ldx + ldz * ldz
        if (lakeNormSq < 1.15f) {
            return 0.12f + 0.34f * lakeNormSq
        }
        // Smoothly blend toward nearest circuit elevation so terrain shoulders meet banked track edges seamlessly!
        var bestIdx = 0
        var bestDistSq = Float.MAX_VALUE
        for (i in 0 until NUM_SEGMENTS) {
            val dx = wx - trackX[i]
            val dz = wz - trackZ[i]
            val d2 = dx * dx + dz * dz
            if (d2 < bestDistSq) {
                bestDistSq = d2
                bestIdx = i
            }
        }
        val dist = sqrt(bestDistSq)
        // Match exact banked track shoulder elevation (`trackY - sin(bank)*lat`) so ground topography meets every curve & crest seamlessly!
        val signedLat = (wx - trackX[bestIdx]) * normX[bestIdx] + (wz - trackZ[bestIdx]) * normZ[bestIdx]
        val clampedEdgeLat = signedLat.coerceIn(-TRACK_HALF_WIDTH_M, TRACK_HALF_WIDTH_M)
        val bankedShoulderElev = trackY[bestIdx] - sin(bankAngleRad[bestIdx]) * clampedEdgeLat - 0.045f
        val hillUndulation = bankedShoulderElev * 0.35f +
            0.78f +
            0.95f * sin(wx * 0.032f + 0.4f) * cos(wz * 0.038f) +
            0.42f * cos((wx + wz) * 0.052f)
        val overShoulder = (dist - (TRACK_HALF_WIDTH_M + 0.8f)).coerceAtLeast(0f)
        val wTrack = exp(-overShoulder * 0.16f)
        return bankedShoulderElev * wTrack + hillUndulation * (1.0f - wTrack)
    }

    fun resetCarsOnGrid() {
        placeCarAtStation(playerCar, segIdx = 0, lateralOffsetM = -1.35f, initSpeedMps = 15.0f)
        playerCar.lapCount = 1
        playerCar.currentLapSec = 0f
        placeCarAtStation(rivalCar, segIdx = 4, lateralOffsetM = 1.35f, initSpeedMps = 16.5f)
        rivalCar.lapCount = 1
        rivalCar.currentLapSec = 0f
        for (sk in skidRing) sk.active = false
        for (sm in smokePool) sm.active = false
        for (sp in sparkPool) sp.active = false
        camRigInitialized = false
        updateCameraRig(0.016f)
    }

    private fun spawnSparkBurst(wx: Float, wy: Float, wz: Float, baseVx: Float, baseVz: Float, count: Int) {
        for (k in 0 until count) {
            val sp = sparkPool[nextSparkIdx]
            nextSparkIdx = (nextSparkIdx + 1) % sparkPool.size
            val ang = (nextSparkIdx * 2.39996f) + k * 0.9f
            val spd = 3.2f + (k % 4) * 1.4f
            sp.active = true
            sp.ageSec = 0f
            sp.x = wx
            sp.y = wy
            sp.z = wz
            sp.vx = baseVx * 0.35f + cos(ang) * spd
            sp.vy = 2.4f + (k % 3) * 1.3f
            sp.vz = baseVz * 0.35f + sin(ang) * spd
        }
    }

    private fun stepSparkParticles(dt: Float) {
        for (sp in sparkPool) {
            if (!sp.active) continue
            sp.ageSec += dt
            if (sp.ageSec >= 0.48f) {
                sp.active = false
                continue
            }
            sp.vy -= 11.5f * dt
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
            sp.z += sp.vz * dt
            val surfY = sampleContinuousDrivingSurfaceY(sp.x, sp.z) + 0.04f
            if (sp.y < surfY) {
                sp.y = surfY
                sp.vy = abs(sp.vy) * 0.45f
                sp.vx *= 0.72f
                sp.vz *= 0.72f
            }
        }
    }

    private fun placeCarAtStation(car: TrackCarBodyState, segIdx: Int, lateralOffsetM: Float, initSpeedMps: Float) {
        val idx = ((segIdx % NUM_SEGMENTS) + NUM_SEGMENTS) % NUM_SEGMENTS
        car.x = trackX[idx] + normX[idx] * lateralOffsetM
        car.z = trackZ[idx] + normZ[idx] * lateralOffsetM
        car.y = trackY[idx] - sin(bankAngleRad[idx]) * lateralOffsetM
        car.headingRad = atan2(tangZ[idx], tangX[idx])
        car.vxLocalFwd = initSpeedMps
        car.vyLocalLat = 0f
        car.yawRateRadSec = 0f
        car.steerAngleRad = 0f
        car.trackParamS = (idx.toFloat() / NUM_SEGMENTS.toFloat()) * GrovePiTessellationMath.TWO_PI_F
        car.prevTrackParamS = car.trackParamS
    }

    fun stepWithPredictiveScheduler(activeLod: SimLodPreset, predMode: SimPredictorMode) = synchronized(renderSyncLock) {
        activeLodCached = activeLod
        scheduler.beginRenderedFrame()
        scheduler.pollDueSubsteps(PredictiveCalculationScheduler.STRATUM_FAST_DYNAMICS, predMode, stepDtScratch)

        val nowNs = android.os.SystemClock.elapsedRealtimeNanos()
        val frameDt = if (lastWallStepNs == 0L) 0.016f else ((nowNs - lastWallStepNs) / 1_000_000_000.0f).coerceIn(0.004f, 0.045f)
        lastWallStepNs = nowNs

        val substeps = max(1, min(6, kotlin.math.ceil(frameDt / 0.0085f).toInt()))
        val dtSub = (frameDt / substeps.toFloat()).coerceIn(0.002f, 0.012f)
        var frameDtAccum = 0f
        for (s in 0 until substeps) {
            simTimeSec += dtSub
            frameDtAccum += dtSub
            stepSingleVehicle(playerCar, isPlayer = true, useAiDriver = driveModeAutoAi, targetPaceScale = 1.0f, dt = dtSub)
            if (showRivalCar) {
                stepSingleVehicle(rivalCar, isPlayer = false, useAiDriver = true, targetPaceScale = 0.94f, dt = dtSub)
            }
            resolveVehicleCollisions(dtSub)
            stepFountainDroplets(dtSub)
            stepSparkParticles(dtSub)
            obdBroadcastAccumSec += dtSub
        }
        SenviaMultiplayerNetEngine.publishLocalState(
            domain = "CAR",
            x = playerCar.x, y = playerCar.y, z = playerCar.z,
            yaw = playerCar.headingRad, pitch = playerCar.bodyPitchRad, roll = playerCar.bodyRollRad,
            speed = playerCar.vxLocalFwd, hpFrac = 1.0f, firing = playerCar.brake01 > 0.25f,
        )
        if (obdBroadcastAccumSec >= 0.050f) {
            obdBroadcastAccumSec = 0f
            val spdKmh = (abs(playerCar.vxLocalFwd) * 3.6f).roundToInt().coerceIn(0, 295)
            val gearStr = if (playerCar.reverseEngaged || playerCar.vxLocalFwd < -0.25f) "R" else "G${playerCar.gearIndex}"
            val bestStr = if (playerCar.bestLapSec > 1f) String.format(Locale.US, "Best %.1fs", playerCar.bestLapSec) else "Out-Lap"
            SenviaObdEngine.pushTrackSimulatorTelemetry(
                rpm = playerCar.engineRpm,
                speedKmh = spdKmh,
                throttlePct = playerCar.throttle01 * 100f,
                brakePct = playerCar.brake01 * 100f,
                estimatedGear = gearStr,
                lateralGs = playerCar.lateralGs,
                tripDistanceKm = playerCar.totalDistanceKm,
                statusNote = String.format(
                    Locale.US,
                    "3D π-Track Loop • Lap %d (%.1fs • %s) • %.2fG",
                    playerCar.lapCount,
                    playerCar.currentLapSec,
                    bestStr,
                    abs(playerCar.lateralGs),
                ),
            )
        }
        scheduler.commitStateAndPredictNextInterval(
            stratum = PredictiveCalculationScheduler.STRATUM_FAST_DYNAMICS,
            mode = predMode,
            s0 = playerCar.vxLocalFwd / 45.0f,
            s1 = playerCar.lateralGs / 2.0f,
            s2 = playerCar.steerAngleRad,
            s3 = playerCar.peakSlipRad,
        )
        updateCameraRig(frameDtAccum.coerceIn(0.004f, 0.045f))

        val medSteps = scheduler.pollDueSubsteps(PredictiveCalculationScheduler.STRATUM_MEDIUM_FIELD, predMode, stepDtScratch)
        if (medSteps > 0) {
            val dtMed = stepDtScratch[0].coerceIn(0.01f, 0.16f)
            stepTrackWeatherAndSurfaceState(dtMed)
            envSubstepTick++
            if ((envSubstepTick and 3) == 0) {
                groveSim.skyClouds.step(
                    groveSim.fieldRegistry,
                    groveSim.solver,
                    emptyList(),
                    groveSim.microEcology.currentSeason,
                    dtMed,
                )
            }
            for (sk in skidRing) {
                if (sk.active) {
                    sk.ageSec += dtMed
                    if (sk.ageSec > 9.0f) sk.active = false
                }
            }
            for (sm in smokePool) {
                if (sm.active) {
                    sm.ageSec += dtMed
                    sm.x += sm.vx * dtMed
                    sm.y += sm.vy * dtMed
                    sm.z += sm.vz * dtMed
                    sm.radiusM += 0.38f * dtMed
                    if (sm.ageSec > 0.85f) sm.active = false
                }
            }
            scheduler.commitStateAndPredictNextInterval(
                stratum = PredictiveCalculationScheduler.STRATUM_MEDIUM_FIELD,
                mode = predMode,
                s0 = groveSim.skyClouds.cloudCoverageFraction,
                s1 = playerCar.peakSlipRad,
                s2 = (simTimeSec % 10.0f) * 0.1f,
                s3 = playerCar.offTrackFactor,
            )
        }

        val slowSteps = scheduler.pollDueSubsteps(PredictiveCalculationScheduler.STRATUM_SLOW_CELESTIAL, predMode, stepDtScratch)
        if (slowSteps > 0) {
            val dtSlow = stepDtScratch[0].coerceIn(0.02f, 0.80f)
            groveSim.fogEngine.step(
                groveSim.fieldRegistry,
                groveSim.solarTracker.chronometer,
                groveSim.skyClouds,
                dtSlow,
            )
            scheduler.commitStateAndPredictNextInterval(
                stratum = PredictiveCalculationScheduler.STRATUM_SLOW_CELESTIAL,
                mode = predMode,
                s0 = groveSim.solarTracker.sunDirY,
                s1 = groveSim.fogEngine.fogDensityNorm,
                s2 = groveSim.skyClouds.cloudCoverageFraction,
                s3 = 0.0f,
            )
        }
    }

    fun step(dtRaw: Float) = synchronized(renderSyncLock) {
        val dt = dtRaw.coerceIn(0.008f, 0.055f)
        simTimeSec += dt
        stepTrackWeatherAndSurfaceState(dt)

        // Throttle shared sky/fog updates to every 8th step for 60 FPS driving smoothness
        envSubstepTick++
        if ((envSubstepTick and 7) == 0) {
            groveSim.skyClouds.step(
                groveSim.fieldRegistry,
                groveSim.solver,
                emptyList(),
                groveSim.microEcology.currentSeason,
                dt * 4f,
            )
            groveSim.fogEngine.step(
                groveSim.fieldRegistry,
                groveSim.solarTracker.chronometer,
                groveSim.skyClouds,
                dt * 4f,
            )
        }

        stepSingleVehicle(playerCar, isPlayer = true, useAiDriver = driveModeAutoAi, targetPaceScale = 1.0f, dt = dt)
        if (showRivalCar) {
            stepSingleVehicle(rivalCar, isPlayer = false, useAiDriver = true, targetPaceScale = 0.94f, dt = dt)
        }
        resolveVehicleCollisions(dt)
        stepSparkParticles(dt)
        updateCameraRig(dt)
        SenviaMultiplayerNetEngine.publishLocalState(
            domain = "CAR",
            x = playerCar.x, y = playerCar.y, z = playerCar.z,
            yaw = playerCar.headingRad, pitch = playerCar.bodyPitchRad, roll = playerCar.bodyRollRad,
            speed = playerCar.vxLocalFwd, hpFrac = 1.0f, firing = playerCar.brake01 > 0.4f,
        )
        stepFountainDroplets(dt)

        // Age skidmarks & tire-smoke puffs
        for (sk in skidRing) {
            if (sk.active) {
                sk.ageSec += dt
                if (sk.ageSec > 9.0f) sk.active = false
            }
        }
        for (sm in smokePool) {
            if (sm.active) {
                sm.ageSec += dt
                sm.x += sm.vx * dt
                sm.y += sm.vy * dt
                sm.z += sm.vz * dt
                sm.radiusM += 0.38f * dt
                if (sm.ageSec > 0.85f) sm.active = false
            }
        }

        // Stream live 20 Hz ECU telemetry straight into SenviaObdEngine so Cockpit RPM, Speedo & Shift Lights run live!
        obdBroadcastAccumSec += dt
        if (obdBroadcastAccumSec >= 0.050f) {
            obdBroadcastAccumSec = 0f
            val spdKmh = (abs(playerCar.vxLocalFwd) * 3.6f).roundToInt().coerceIn(0, 295)
            val gearStr = if (playerCar.vxLocalFwd < -0.5f) "R" else "G${playerCar.gearIndex}"
            val bestStr = if (playerCar.bestLapSec > 1f) String.format(Locale.US, "Best %.1fs", playerCar.bestLapSec) else "Out-Lap"
            SenviaObdEngine.pushTrackSimulatorTelemetry(
                rpm = playerCar.engineRpm,
                speedKmh = spdKmh,
                throttlePct = playerCar.throttle01 * 100f,
                brakePct = playerCar.brake01 * 100f,
                estimatedGear = gearStr,
                lateralGs = playerCar.lateralGs,
                tripDistanceKm = playerCar.totalDistanceKm,
                statusNote = String.format(
                    Locale.US,
                    "3D Grove π-Track Loop • Lap %d (%.1fs • %s) • %.2fG",
                    playerCar.lapCount,
                    playerCar.currentLapSec,
                    bestStr,
                    abs(playerCar.lateralGs),
                ),
            )
        }
    }

    private fun findNearestSegmentIndex(px: Float, pz: Float): Int {
        var best = 0
        var bestD2 = Float.MAX_VALUE
        for (i in 0 until NUM_SEGMENTS) {
            val dx = px - trackX[i]
            val dz = pz - trackZ[i]
            val d2 = dx * dx + dz * dz
            if (d2 < bestD2) {
                bestD2 = d2
                best = i
            }
        }
        return best
    }

    private fun stepSingleVehicle(
        car: TrackCarBodyState,
        isPlayer: Boolean,
        useAiDriver: Boolean,
        targetPaceScale: Float,
        dt: Float,
    ) {
        val segIdx = findNearestSegmentIndex(car.x, car.z)
        val lookAhead1 = (segIdx + 4) % NUM_SEGMENTS
        val lookAhead2 = (segIdx + 9) % NUM_SEGMENTS

        val dxSeg = car.x - trackX[segIdx]
        val dzSeg = car.z - trackZ[segIdx]
        val signedLatErrM = dxSeg * normX[segIdx] + dzSeg * normZ[segIdx]
        val bankHere = bankAngleRad[segIdx]

        // Tighter high-lock steering rack (`~48.6 deg` max lock, `26.5*dt` responsive turn-in!)
        val maxSteer = GrovePiTessellationMath.PI_F / 3.70f
        val lookTight = (segIdx + 3) % NUM_SEGMENTS
        if (useAiDriver) {
            val apexBias = (-curvatureInvM[lookTight] * 52.0f).coerceIn(-1.75f, 1.75f)
            val aimX = trackX[lookTight] + normX[lookTight] * apexBias
            val aimZ = trackZ[lookTight] + normZ[lookTight] * apexBias
            val desiredHeading = atan2(aimZ - car.z, aimX - car.x)
            val headingErr = GrovePiTessellationMath.wrapAngleSignedPi(desiredHeading - car.headingRad)
            val targetSteer = (headingErr * 1.95f).coerceIn(-maxSteer, maxSteer)
            car.steerAngleRad += (targetSteer - car.steerAngleRad) * min(1f, 18.0f * dt)

            val upcomingCurv = max(abs(curvatureInvM[lookAhead1]), abs(curvatureInvM[lookAhead2])).coerceAtLeast(0.0025f)
            val surfacePaceGrip = (
                (1.26f - 0.26f * trackWetness01 - 0.42f * trackSnowAccum01) * (1.0f - 0.72f * trackIceAccum01)
            ).coerceIn(0.24f, 1.36f)
            val safeCornerSpeedMps = (sqrt((surfacePaceGrip * GRAVITY_SI) / upcomingCurv) * targetPaceScale).coerceIn(8.5f, 48.0f)
            val spdErr = safeCornerSpeedMps - car.vxLocalFwd
            if (spdErr >= -0.8f) {
                car.throttle01 = (0.40f + spdErr * 0.15f).coerceIn(0.26f, 1.0f)
                car.brake01 = 0f
            } else {
                car.throttle01 = 0.05f
                car.brake01 = ((-spdErr) * 0.16f).coerceIn(0.0f, 0.90f)
            }
        } else {
            val drvCtrlAlpha = (1.0f - exp(-11.0f * dt)).coerceIn(0.05f, 1.0f)
            smoothSteerInput += (userSteerInput.coerceIn(-1f, 1f) - smoothSteerInput) * drvCtrlAlpha
            smoothThrottleInput += (userThrottleInput.coerceIn(0f, 1f) - smoothThrottleInput) * drvCtrlAlpha
            smoothBrakeInput += (userBrakeInput.coerceIn(0f, 1f) - smoothBrakeInput) * drvCtrlAlpha
            val rawSteer = smoothSteerInput
            val shapedSteer = rawSteer * (0.86f + 0.14f * abs(rawSteer))
            val spdAtten = (1.0f / (1.0f + abs(car.vxLocalFwd) * 0.0135f)).coerceIn(0.64f, 1.0f)
            var targetSteer = shapedSteer * maxSteer * spdAtten
            var cmdThrottle = smoothThrottleInput
            var cmdBrake = smoothBrakeInput

            // Smooth Adaptive Track-Keeping Assist only when near the asphalt so inner infield stays freely drivable!
            if (isPlayer && trackKeepAssistEnabled && abs(signedLatErrM) <= TRACK_HALF_WIDTH_M + 1.5f) {
                val apexBias = (-curvatureInvM[lookTight] * 38.0f).coerceIn(-1.45f, 1.45f)
                val aimX = trackX[lookTight] + normX[lookTight] * apexBias
                val aimZ = trackZ[lookTight] + normZ[lookTight] * apexBias
                val desiredHeading = atan2(aimZ - car.z, aimX - car.x)
                val headingErr = GrovePiTessellationMath.wrapAngleSignedPi(desiredHeading - car.headingRad)
                val idealSteer = (headingErr * 1.65f).coerceIn(-maxSteer, maxSteer)

                val edgeRatio = (abs(signedLatErrM) / TRACK_HALF_WIDTH_M).coerceIn(0f, 1.35f)
                val handsFreeBoost = (1.0f - abs(rawSteer) * 0.88f).coerceIn(0.10f, 1.0f)
                val assistBlend = ((0.18f + 0.56f * edgeRatio * edgeRatio) * handsFreeBoost).coerceIn(0.08f, 0.78f)
                targetSteer = (targetSteer * (1.0f - assistBlend) + idealSteer * assistBlend).coerceIn(-maxSteer, maxSteer)

                // Corner-entry speed guardian when approaching high-curvature bends under heavy throttle
                val upcomingCurv = max(abs(curvatureInvM[lookAhead1]), abs(curvatureInvM[lookAhead2])).coerceAtLeast(0.0020f)
                val maxSafeCornerMps = (sqrt((1.52f * GRAVITY_SI) / upcomingCurv)).coerceIn(16.5f, 56.0f)
                if (car.vxLocalFwd > maxSafeCornerMps && cmdBrake < 0.25f) {
                    val overMps = car.vxLocalFwd - maxSafeCornerMps
                    cmdThrottle *= (1.0f - (overMps * 0.14f)).coerceIn(0.18f, 1.0f)
                    cmdBrake = max(cmdBrake, (overMps * 0.085f).coerceIn(0f, 0.55f))
                }
            }

            car.steerAngleRad += (targetSteer - car.steerAngleRad) * min(1f, 26.5f * dt)
            car.throttle01 = cmdThrottle
            car.brake01 = cmdBrake
        }

        // Stage 130: Physically Coupled Dry / Wet + Hydroplaning / Snow / Black-Ice Traction & Ice Accumulation Model
        val overEdgeM = (abs(signedLatErrM) - TRACK_HALF_WIDTH_M).coerceAtLeast(0f)
        car.offTrackFactor = (overEdgeM / 2.5f).coerceIn(0f, 1f)
        val absSpdMps = abs(car.vxLocalFwd)
        val wetFilm = max(trackWetness01, if (groveSim.skyClouds.isPrecipitating) 0.35f else 0f).coerceIn(0f, 1f)
        val hydroplane01 = if (wetFilm > 0.16f && absSpdMps > 14.5f) {
            val vExcess = ((absSpdMps - 14.5f) / 28.0f).coerceIn(0f, 1.25f)
            (vExcess * vExcess * wetFilm).coerceIn(0f, 0.88f)
        } else 0f
        // Spatially varying black-ice patches across shaded corners/dips so drivers feel realistic grip breaks
        val localIcePatch = (trackIceAccum01 * (0.84f + 0.22f * sin(car.x * 0.085f + car.z * 0.068f))).coerceIn(0f, 0.98f)
        val isBike = car.vehicleArchetype == DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE
        val isTruck = car.vehicleArchetype == DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK
        val surfaceDryBase = when {
            isTruck && isOffroadMotocrossTrack -> 1.08f
            isBike && isOffroadMotocrossTrack -> 1.04f
            isOffroadMotocrossTrack -> 0.96f
            else -> 1.18f
        }
        val offroadDragScale = if (isTruck || isBike) 0.45f else 1.0f
        val baseSurfaceMu = surfaceDryBase - (0.36f + 0.16f * wetFilm + 0.14f * trackSnowAccum01) * car.offTrackFactor * offroadDragScale
        val wetDrop = 0.24f * wetFilm
        val snowDrop = 0.44f * trackSnowAccum01
        val gripMu = (
            (baseSurfaceMu - wetDrop - snowDrop).coerceAtLeast(0.30f) *
                (1.0f - 0.78f * localIcePatch) *
                (1.0f - 0.48f * hydroplane01)
        ).coerceIn(0.16f, 1.20f)
        if (isPlayer) {
            trackEffectiveGripMu = gripMu
            trackHydroplaningFactor01 = hydroplane01
        }

        // Automatic 6-speed sport transmission + engine torque curve
        val wheelOmega = abs(car.vxLocalFwd) / WHEEL_RADIUS_M
        val curRatio = GEAR_RATIOS[car.gearIndex.coerceIn(1, 6)] * FINAL_DRIVE
        val coupledRpm = ((wheelOmega * curRatio * 60.0f) / GrovePiTessellationMath.TWO_PI_F).roundToInt()
        val idleFloor = 880 + (car.throttle01 * 550f).roundToInt()
        car.engineRpm = max(idleFloor, coupledRpm).coerceIn(850, 7350)

        if (car.engineRpm > 6680 && car.gearIndex < 6 && car.vxLocalFwd > 5f) {
            car.gearIndex += 1
        } else if (car.engineRpm < 2550 && car.gearIndex > 1) {
            car.gearIndex -= 1
        }
        if (car.engineRpm > car.peakRpm) car.peakRpm = car.engineRpm

        // Bell-shaped pi-cosine torque curve peaking at 4,850 RPM (~395 N*m)
        val rpmNorm = (car.engineRpm - 4850f) / 3800f
        val peakTorqueNm = 395.0f * (0.62f + 0.38f * cos((rpmNorm * 1.35f).coerceIn(-1.4f, 1.4f)))
        // Aerodynamic Slipstream Wake Drafting behind `rivalCar` (`3.0..24.0 m` cone -> up to -34% drag & +11% pull!)
        var slipDraft = 0.0f
        if (isPlayer && showRivalCar && car.vxLocalFwd > 9.0f) {
            val dxR = rivalCar.x - car.x
            val dzR = rivalCar.z - car.z
            val distR = sqrt(dxR * dxR + dzR * dzR)
            if (distR in 3.0f..24.0f) {
                val fCh = cos(car.headingRad)
                val fSh = sin(car.headingRad)
                val align = (dxR * fCh + dzR * fSh) / distR.coerceAtLeast(0.1f)
                if (align > 0.88f) {
                    slipDraft = (((align - 0.88f) / 0.12f) * (1.0f - (distR - 3.0f) / 21.0f)).coerceIn(0f, 1f)
                }
            }
        }
        if (isPlayer) {
            playerSlipstream01 = slipDraft
            val lookSeg = (findNearestSegmentIndex(car.x, car.z) + 5) % NUM_SEGMENTS
            val maxCurv = max(abs(curvatureInvM[lookSeg]), 0.008f)
            val vApexMps = sqrt((max(0.24f, gripMu * 1.08f) * GRAVITY_SI) / maxCurv).coerceIn(9.0f, 62.0f)
            recommendedApexKmh = (vApexMps * 3.6f).roundToInt()
        }
        if (!useAiDriver) {
            if (car.throttle01 > 0.12f || car.brake01 < 0.10f) {
                car.brakeHoldSec = 0f
                if (car.throttle01 > 0.12f || (car.vxLocalFwd > 0.55f && car.brake01 < 0.10f)) {
                    car.reverseEngaged = false
                }
            } else if (car.vxLocalFwd <= 0.35f && car.brake01 >= 0.15f) {
                car.brakeHoldSec += dt
                if (car.brakeHoldSec >= 0.50f) {
                    car.reverseEngaged = true
                }
            }
        } else {
            car.brakeHoldSec = 0f
            car.reverseEngaged = false
        }

        val cadCar = if (car === playerCar) {
            com.senvia.workspace.cad.SenviaGroveObjStudioBridge.activeAssetFor(
                com.senvia.workspace.cad.CadSimHotSwapTarget.DRIVING_SIM,
            )
        } else null
        val cadRig = cadCar?.toVehicleDynamicsRig()
        val effMassKg = cadRig?.massKg ?: MASS_KG
        val effWheelbaseM = cadRig?.wheelbaseM ?: WHEELBASE_M
        val effWheelRadiusM = cadRig?.wheelRadiusM ?: WHEEL_RADIUS_M
        val effPeakTorqueNm = cadRig?.peakTorqueNm ?: peakTorqueNm
        val rawDriveForceN = if (car.reverseEngaged) {
            -car.brake01 * (effMassKg * 3.45f)
        } else {
            ((car.throttle01 * effPeakTorqueNm * GEAR_RATIOS[car.gearIndex] * FINAL_DRIVE * 0.90f) / effWheelRadiusM) * (1.0f + 0.11f * slipDraft)
        }
        val effCdArea = if (cadRig != null) (cadRig.dragCoeffCd * cadRig.frontalAreaM2).coerceIn(0.32f, 2.60f) else (0.31f * 2.05f)
        val effDownArea = cadRig?.downforceAreaM2 ?: (0.68f * 2.05f)
        val effGripMu = if (cadRig != null) (gripMu * (cadRig.tireGripMu / 1.12f)).coerceIn(0.28f, 1.85f) else gripMu
        val aeroDragN = (0.5f * 1.225f * effCdArea * car.vxLocalFwd * abs(car.vxLocalFwd)) * (1.0f - 0.34f * slipDraft)
        val aeroDownforceN = 0.5f * 1.225f * effDownArea * car.vxLocalFwd * car.vxLocalFwd
        // Added viscous snow/slush & standing-water rolling drag + real SI rolling resistance C_rr * N
        val weatherRollingDrag = 780.0f * trackSnowAccum01 + 210.0f * wetFilm
        val siRollingN = (cadRig?.rollingResistanceCrr ?: 0.015f) * effMassKg * GRAVITY_SI
        val rollingDragN = (siRollingN + 950.0f * car.offTrackFactor + weatherRollingDrag) * (if (car.vxLocalFwd >= 0f) 1f else -1f)

        // Dynamic bicycle slip angles & Pacejka-pi lateral tire forces coupled to surface grip + CAD wheelbase/grip!
        val vSafe = max(2.8f, abs(car.vxLocalFwd))
        val lf = effWheelbaseM * 0.48f
        val lr = effWheelbaseM * 0.52f
        val slipFront = car.steerAngleRad - atan2(car.vyLocalLat + lf * car.yawRateRadSec, vSafe)
        val slipRear = -atan2(car.vyLocalLat - lr * car.yawRateRadSec, vSafe)
        car.peakSlipRad = max(abs(slipFront), abs(slipRear))

        val totalNormalN = effMassKg * GRAVITY_SI + aeroDownforceN
        val maxLongitudinalTractionN = effGripMu * totalNormalN * 1.05f
        val driveForceN = rawDriveForceN.coerceIn(-maxLongitudinalTractionN * 0.72f, maxLongitudinalTractionN)
        val wheelspinExcess01 = if (rawDriveForceN > maxLongitudinalTractionN * 1.04f && car.throttle01 > 0.25f) {
            ((rawDriveForceN - maxLongitudinalTractionN) / maxLongitudinalTractionN.coerceAtLeast(1200f)).coerceIn(0f, 1f)
        } else 0f
        if (wheelspinExcess01 > 0.08f) {
            car.engineRpm = (car.engineRpm + (wheelspinExcess01 * 1350f).roundToInt()).coerceAtMost(7350)
        }
        val rawBrakeForceN = car.brake01 * (effMassKg * 9.8f)
        // ABS-modulated braking limit so stopping distance realistically lengthens on wet/snow/black ice!
        val brakeForceN = min(rawBrakeForceN, maxLongitudinalTractionN * 0.94f)

        val gripNorm01 = (effGripMu / 1.18f).coerceIn(0.14f, 1.0f)
        val effPacejkaB = (4.8f + 8.0f * gripNorm01).coerceIn(4.6f, 12.8f)
        // Rear axle loses lateral authority slightly during wheelspin on ice/wet tarmac (authentic power-oversteer!)
        val rearTractionCircle = (1.0f - 0.42f * wheelspinExcess01).coerceIn(0.50f, 1.0f)
        val fyFront = GrovePiTessellationMath.pacejkaPiTireForce(slipFront, effPacejkaB, effGripMu * totalNormalN * 0.52f)
        val fyRear = GrovePiTessellationMath.pacejkaPiTireForce(slipRear, effPacejkaB * 0.95f, effGripMu * totalNormalN * 0.50f * rearTractionCircle)
        val bankAssistN = effMassKg * GRAVITY_SI * sin(bankHere)

        val activeBrakeN = if (!car.reverseEngaged && car.vxLocalFwd >= 0.15f) brakeForceN else 0f
        val netFx = driveForceN - activeBrakeN - aeroDragN - rollingDragN
        val axFwd = netFx / effMassKg + car.vyLocalLat * car.yawRateRadSec
        val ayLat = (fyFront * cos(car.steerAngleRad) + fyRear + bankAssistN) / effMassKg - car.vxLocalFwd * car.yawRateRadSec
        val izz = cadRig?.yawInertiaKgM2 ?: (effMassKg * 1.06f)
        val yawAccel = (lf * fyFront * 1.15f * cos(car.steerAngleRad) - lr * fyRear * 0.94f) / izz

        val latDampRate = (0.72f + 1.68f * gripNorm01).coerceIn(0.72f, 2.40f)
        val yawDampRate = (0.85f + 1.35f * gripNorm01).coerceIn(0.85f, 2.20f)
        car.vxLocalFwd = (car.vxLocalFwd + axFwd * dt).coerceIn(-6.0f, 68.0f)
        car.vyLocalLat = (car.vyLocalLat + ayLat * dt) * (1.0f - latDampRate * dt)
        if (car.vxLocalFwd < -0.12f) {
            car.vyLocalLat = 0f
            car.yawRateRadSec = ((car.vxLocalFwd / effWheelbaseM) * kotlin.math.tan(car.steerAngleRad)).coerceIn(-2.2f, 2.2f)
        } else if (car.vxLocalFwd < 0.4f) {
            car.vyLocalLat = 0f
            car.yawRateRadSec = 0f
        } else {
            car.yawRateRadSec = (car.yawRateRadSec + yawAccel * dt) * (1.0f - yawDampRate * dt)
        }

        car.headingRad = GrovePiTessellationMath.wrapAngleSignedPi(car.headingRad + car.yawRateRadSec * dt)
        val ch = cos(car.headingRad)
        val sh = sin(car.headingRad)
        val worldVx = car.vxLocalFwd * ch - car.vyLocalLat * sh
        val worldVz = car.vxLocalFwd * sh + car.vyLocalLat * ch
        car.x += worldVx * dt
        car.z += worldVz * dt

        // Keep ONLY outer stadium barrier boundary; the entire inner infield space inside the loop is freely drivable!
        val newSeg = findNearestSegmentIndex(car.x, car.z)
        val latNow = (car.x - trackX[newSeg]) * normX[newSeg] + (car.z - trackZ[newSeg]) * normZ[newSeg]
        val outerLimit = TRACK_HALF_WIDTH_M + 10.5f
        if (!isInfieldSide(newSeg, latNow) && abs(latNow) > outerLimit) {
            val clampedLat = if (latNow > 0f) outerLimit else -outerLimit
            car.x = trackX[newSeg] + normX[newSeg] * clampedLat
            car.z = trackZ[newSeg] + normZ[newSeg] * clampedLat
            car.vxLocalFwd *= 0.80f
            car.vyLocalLat *= -0.35f
            val trackHeading = atan2(tangZ[newSeg], tangX[newSeg])
            car.headingRad = GrovePiTessellationMath.wrapAngleSignedPi(
                car.headingRad + GrovePiTessellationMath.wrapAngleSignedPi(trackHeading - car.headingRad) * 0.42f
            )
            car.bodyRollRad = (car.bodyRollRad + (if (latNow > 0f) -0.055f else 0.055f)).coerceIn(-0.52f, 0.52f)
        }
        // Keep central infield lake basin solid so cars drive around the water/fountain rim
        val ldxC = (car.x - lakeCenterX) / (lakeRadiusX + 1.2f)
        val ldzC = (car.z - lakeCenterZ) / (lakeRadiusZ + 1.2f)
        val lNorm = sqrt(ldxC * ldxC + ldzC * ldzC)
        if (lNorm in 0.001f..0.92f) {
            val invL = 0.92f / lNorm
            car.x = lakeCenterX + ldxC * invL * (lakeRadiusX + 1.2f)
            car.z = lakeCenterZ + ldzC * invL * (lakeRadiusZ + 1.2f)
            car.vxLocalFwd *= 0.72f
        }

        // Sample continuous interpolated 3D road/kerb/terrain elevation at all 4 wheel contact patches!
        val chNow = cos(car.headingRad)
        val shNow = sin(car.headingRad)
        val rxNow = -shNow
        val rzNow = chNow
        val wbHalf = 1.32f
        val trHalf = 0.96f
        val yFL = sampleContinuousDrivingSurfaceY(car.x + chNow * wbHalf - rxNow * trHalf, car.z + shNow * wbHalf - rzNow * trHalf)
        val yFR = sampleContinuousDrivingSurfaceY(car.x + chNow * wbHalf + rxNow * trHalf, car.z + shNow * wbHalf + rzNow * trHalf)
        val yRL = sampleContinuousDrivingSurfaceY(car.x - chNow * wbHalf - rxNow * trHalf, car.z - shNow * wbHalf - rzNow * trHalf)
        val yRR = sampleContinuousDrivingSurfaceY(car.x - chNow * wbHalf + rxNow * trHalf, car.z - shNow * wbHalf + rzNow * trHalf)
        val groundAvgY = 0.25f * (yFL + yFR + yRL + yRR)
        val roadGradePitch = atan2((0.5f * (yFL + yFR)) - (0.5f * (yRL + yRR)), wbHalf * 2.0f)
        // Unified roll sign (+roll drops +lz right side, raises -lz left side -> leaning RIGHT; -roll leans LEFT)
        val roadSurfaceRoll = atan2((0.5f * (yFL + yRL)) - (0.5f * (yFR + yRR)), trHalf * 2.0f)

        // Stage 131: True 3D Ballistic Jump & Airtime Physics over Motocross tabletop ramps & whoops!
        val prevY = car.y
        if (car.isAirborne) {
            car.vyWorldMps -= GRAVITY_SI * dt
            car.y += car.vyWorldMps * dt
            car.airtimeSec += dt
            if (car.y <= groundAvgY) {
                car.y = groundAvgY
                if (car.airtimeSec >= 0.24f) {
                    car.lastJumpAirtimeSec = car.airtimeSec
                    if (car.airtimeSec > car.bestJumpAirtimeSec) car.bestJumpAirtimeSec = car.airtimeSec
                    car.stuntScore += (car.airtimeSec * 240f + abs(car.vxLocalFwd) * 3.5f).roundToInt()
                    car.bodyPitchRad = (car.bodyPitchRad - 0.14f).coerceIn(-0.48f, 0.48f)
                }
                car.isAirborne = false
                car.vyWorldMps = 0f
                car.airtimeSec = 0f
            }
        } else {
            val groundVy = (groundAvgY - prevY) / dt.coerceAtLeast(0.008f)
            val ballisticY = prevY + car.vyWorldMps * dt - 0.5f * GRAVITY_SI * dt * dt
            if (isOffroadMotocrossTrack && abs(car.vxLocalFwd) > 10.5f && (ballisticY > groundAvgY + 0.14f || (isJumpRampSeg[newSeg] && car.vyWorldMps > 2.2f && groundVy < car.vyWorldMps - 1.6f))) {
                car.isAirborne = true
                car.airtimeSec = dt
                car.y = max(groundAvgY + 0.08f, ballisticY)
                car.vyWorldMps -= GRAVITY_SI * dt
            } else {
                car.y = groundAvgY
                val launchSlopeVy = (car.vxLocalFwd * sin(roadGradePitch.coerceIn(-0.45f, 0.55f)))
                car.vyWorldMps = max(groundVy, launchSlopeVy).coerceIn(-8f, 16.5f)
            }
        }

        // Wheel spin modulo 2*pi + dynamic suspension roll & pitch layered onto true 4-wheel contact plane
        car.wheelSpinPhaseRad = GrovePiTessellationMath.wrapAngleTwoPi(
            car.wheelSpinPhaseRad + (car.vxLocalFwd / WHEEL_RADIUS_M) * dt
        )
        car.longitudinalGs = (axFwd / GRAVITY_SI).coerceIn(-1.6f, 1.4f)
        car.lateralGs = ((car.vxLocalFwd * car.yawRateRadSec) / GRAVITY_SI).coerceIn(-1.8f, 1.8f)
        val isBikeDyn = car.vehicleArchetype == DrivingVehicleArchetype.MOTOCROSS_DIRT_BIKE
        val isTruckDyn = car.vehicleArchetype == DrivingVehicleArchetype.OFFROAD_TROPHY_TRUCK
        val rollSign = if (isBikeDyn || SenviaSimulatorConfig.carRollIntoTurnCached) 1.0f else -1.0f
        val maxRoll = if (isBikeDyn) 0.50f else if (isTruckDyn) 0.22f else 0.16f
        val steerRollCouple = when {
            isBikeDyn -> car.steerAngleRad * 0.42f
            isTruckDyn -> rollSign * car.steerAngleRad * 0.10f
            else -> 0f
        }
        val suspRoll = (rollSign * car.lateralGs * (if (isBikeDyn) 0.28f else if (isTruckDyn) 0.085f else 0.048f) + steerRollCouple).coerceIn(-maxRoll, maxRoll)
        val suspPitch = (-car.longitudinalGs * (if (isBikeDyn) 0.062f else if (isTruckDyn) 0.048f else 0.036f)).coerceIn(-0.14f, 0.14f)
        val targetRoll = if (car.isAirborne) {
            if (isBikeDyn) (car.steerAngleRad * 0.55f + car.bodyRollRad * 0.85f).coerceIn(-0.52f, 0.52f) else (car.bodyRollRad * 0.96f)
        } else (roadSurfaceRoll + suspRoll).coerceIn(-0.56f, 0.56f)
        val targetPitch = if (car.isAirborne) {
            atan2(car.vyWorldMps, abs(car.vxLocalFwd).coerceAtLeast(8f)).coerceIn(-0.42f, 0.48f)
        } else {
            (roadGradePitch + suspPitch).coerceIn(-0.48f, 0.48f)
        }
        car.bodyRollRad += (targetRoll - car.bodyRollRad) * min(1f, (if (car.isAirborne) 6.0f else 16.0f) * dt)
        car.bodyPitchRad += (targetPitch - car.bodyPitchRad) * min(1f, (if (car.isAirborne) 8.5f else 16.0f) * dt)

        val spdKmh = (car.vxLocalFwd * 3.6f).roundToInt()
        if (spdKmh > car.peakSpeedKmh) car.peakSpeedKmh = spdKmh
        car.totalDistanceKm += (car.vxLocalFwd * dt) * 0.001f

        // Lap timing across Start/Finish gantry (segment 0: s wraps from > 1.75*pi -> < 0.25*pi)
        car.currentLapSec += dt
        val newS = (newSeg.toFloat() / NUM_SEGMENTS.toFloat()) * GrovePiTessellationMath.TWO_PI_F
        if (car.prevTrackParamS > 4.8f && newS < 1.4f && car.currentLapSec > 6.5f) {
            car.lastLapSec = car.currentLapSec
            if (car.bestLapSec <= 0.1f || car.currentLapSec < car.bestLapSec) {
                car.bestLapSec = car.currentLapSec
            }
            car.currentLapSec = 0f
            car.lapCount += 1
        }
        car.prevTrackParamS = newS
        car.trackParamS = newS

        // Emit dual rear tire skidmarks, dry rubber smoke, wet water roost, snow plumes, or offroad dirt dust!
        val wetSprayActive = wetFilm > 0.18f && car.vxLocalFwd > 8.0f && !car.isAirborne
        val snowRoostActive = (trackSnowAccum01 > 0.14f || trackIceAccum01 > 0.18f) && car.vxLocalFwd > 6.5f && !car.isAirborne
        val dirtDustActive = isOffroadMotocrossTrack && car.vxLocalFwd > 7.0f && !car.isAirborne
        val hardSlip = (car.peakSlipRad > (GrovePiTessellationMath.PI_F / 20.0f) || car.brake01 > 0.65f || wheelspinExcess01 > 0.20f) && !car.isAirborne
        if (isPlayer && (hardSlip || wetSprayActive || snowRoostActive || dirtDustActive) && car.vxLocalFwd > 5.0f) {
            val rearX = car.x - ch * 1.28f
            val rearZ = car.z - sh * 1.28f
            val rightX = -sh
            val rightZ = ch
            if (hardSlip) {
                val sk = skidRing[nextSkidIdx]
                nextSkidIdx = (nextSkidIdx + 1) % skidRing.size
                sk.active = true
                sk.ageSec = 0f
                sk.lx = rearX - rightX * 0.76f
                sk.lz = rearZ - rightZ * 0.76f
                sk.ly = car.y + 0.03f
                sk.rx = rearX + rightX * 0.76f
                sk.rz = rearZ + rightZ * 0.76f
                sk.ry = car.y + 0.03f
            }

            val sm = smokePool[nextSmokeIdx]
            nextSmokeIdx = (nextSmokeIdx + 1) % smokePool.size
            sm.active = true
            sm.ageSec = 0f
            sm.kind = when {
                snowRoostActive -> 2
                wetSprayActive -> 1
                dirtDustActive -> 3
                else -> 0
            }
            val sideSign = if ((nextSmokeIdx and 1) == 0) -0.76f else 0.76f
            sm.radiusM = if (sm.kind == 1) 0.22f else if (sm.kind == 2) 0.20f else 0.16f
            sm.x = rearX + rightX * sideSign
            sm.y = car.y + 0.12f
            sm.z = rearZ + rightZ * sideSign
            sm.vx = -worldVx * (if (sm.kind > 0) 0.20f else 0.12f)
            sm.vy = if (sm.kind == 1) 0.92f else if (sm.kind == 2) 0.78f else 0.55f
            sm.vz = -worldVz * (if (sm.kind > 0) 0.20f else 0.12f)
        }
    }

    private fun resolveVehicleCollisions(dt: Float) {
        // Stage 123: Tight 4-disc hull envelope matching the exact sculpted 3D car body (`[-2.24..+2.30m]` len, `[-0.96..+0.96m]` width)
        // so both Software 3D+ and OpenGL ES 2.0 make physical contact on exact visual model impact with ZERO phantom gap!
        val discOffsets = floatArrayOf(-1.38f, -0.46f, 0.46f, 1.38f)
        val discRadii = floatArrayOf(0.86f, 0.94f, 0.94f, 0.86f)

        // 1. Multi-disc Rigid-Body Car-vs-Car collision (player vs rival) so chassis make exact bumper/fender contact
        if (showRivalCar) {
            val pCh = cos(playerCar.headingRad); val pSh = sin(playerCar.headingRad)
            val rCh = cos(rivalCar.headingRad); val rSh = sin(rivalCar.headingRad)
            for (pass in 0 until 2) {
                for (aIdx in discOffsets.indices) {
                    val ax = playerCar.x + pCh * discOffsets[aIdx]
                    val az = playerCar.z + pSh * discOffsets[aIdx]
                    for (bIdx in discOffsets.indices) {
                        val bx = rivalCar.x + rCh * discOffsets[bIdx]
                        val bz = rivalCar.z + rSh * discOffsets[bIdx]
                        val dx = ax - bx
                        val dz = az - bz
                        val minSep = discRadii[aIdx] + discRadii[bIdx]
                        val d2 = dx * dx + dz * dz
                        if (d2 in 0.0001f..(minSep * minSep)) {
                            val dist = sqrt(d2)
                            val nx = dx / dist
                            val nz = dz / dist
                            val overlap = minSep - dist
                            playerCar.x += nx * overlap * 0.52f
                            playerCar.z += nz * overlap * 0.52f
                            rivalCar.x -= nx * overlap * 0.48f
                            rivalCar.z -= nz * overlap * 0.48f

                            if (pass == 0) {
                                val pVx = playerCar.vxLocalFwd * pCh - playerCar.vyLocalLat * pSh
                                val pVz = playerCar.vxLocalFwd * pSh + playerCar.vyLocalLat * pCh
                                val rVx = rivalCar.vxLocalFwd * rCh - rivalCar.vyLocalLat * rSh
                                val rVz = rivalCar.vxLocalFwd * rSh + rivalCar.vyLocalLat * rCh

                                val relVn = (pVx - rVx) * nx + (pVz - rVz) * nz
                                if (relVn < 0f) {
                                    val impJ = -1.36f * relVn * 0.5f
                                    val pVx2 = pVx + nx * impJ
                                    val pVz2 = pVz + nz * impJ
                                    val rVx2 = rVx - nx * impJ
                                    val rVz2 = rVz - nz * impJ
                                    playerCar.vxLocalFwd = (pVx2 * pCh + pVz2 * pSh).coerceIn(-10f, 82f) * 0.90f
                                    playerCar.vyLocalLat = (-pVx2 * pSh + pVz2 * pCh).coerceIn(-16f, 16f)
                                    rivalCar.vxLocalFwd = (rVx2 * rCh + rVz2 * rSh).coerceIn(-10f, 82f) * 0.90f
                                    rivalCar.vyLocalLat = (-rVx2 * rSh + rVz2 * rCh).coerceIn(-16f, 16f)
                                    val lever = (discOffsets[aIdx] - discOffsets[bIdx]) * 0.14f
                                    playerCar.yawRateRadSec = (playerCar.yawRateRadSec + lever + (pVz * nx - pVx * nz) * 0.08f).coerceIn(-2.4f, 2.4f)
                                    rivalCar.yawRateRadSec = (rivalCar.yawRateRadSec - lever - (pVz * nx - pVx * nz) * 0.08f).coerceIn(-2.4f, 2.4f)
                                    playerCar.bodyRollRad = (playerCar.bodyRollRad + 0.048f).coerceIn(-0.52f, 0.52f)
                                    if (-relVn > 1.2f) {
                                        spawnSparkBurst(0.5f * (ax + bx), 0.5f * (playerCar.y + rivalCar.y) + 0.42f, 0.5f * (az + bz), 0.5f * (pVx + rVx), 0.5f * (pVz + rVz), 6)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Player vs Multiplayer Peers ("CAR") multi-disc separation
        val pCh2 = cos(playerCar.headingRad); val pSh2 = sin(playerCar.headingRad)
        for (peer in SenviaMultiplayerNetEngine.activePeersFor("CAR")) {
            val peerCh = cos(peer.yaw); val peerSh = sin(peer.yaw)
            for (aIdx in discOffsets.indices) {
                val ax = playerCar.x + pCh2 * discOffsets[aIdx]
                val az = playerCar.z + pSh2 * discOffsets[aIdx]
                for (bIdx in discOffsets.indices) {
                    val bx = peer.x + peerCh * discOffsets[bIdx]
                    val bz = peer.z + peerSh * discOffsets[bIdx]
                    val dx = ax - bx
                    val dz = az - bz
                    val minSep = discRadii[aIdx] + discRadii[bIdx]
                    val d2 = dx * dx + dz * dz
                    if (d2 in 0.0001f..(minSep * minSep)) {
                        val dist = sqrt(d2)
                        val nx = dx / dist
                        val nz = dz / dist
                        val overlap = minSep - dist
                        playerCar.x += nx * overlap
                        playerCar.z += nz * overlap
                        playerCar.vxLocalFwd *= 0.86f
                        playerCar.vyLocalLat = (playerCar.vyLocalLat + (-pSh2 * nx + pCh2 * nz) * 5.2f).coerceIn(-14f, 14f)
                        spawnSparkBurst(0.5f * (ax + bx), playerCar.y + 0.42f, 0.5f * (az + bz), playerCar.vxLocalFwd * pCh2, playerCar.vxLocalFwd * pSh2, 4)
                    }
                }
            }
        }

        // 3. Static World Colliders (Basalt Boulders, Trackside Trees, and Lake Fountain Plinth)
        // Tested against the car's exact 4-disc hull envelope + exact visual obstacle radii (eliminates Software contact gap!)
        for (car in if (showRivalCar) arrayOf(playerCar, rivalCar) else arrayOf(playerCar)) {
            for (i in trackBoulders.indices) {
                val rk = trackBoulders[i]
                resolveCarStaticCircleImpact(car, rk.x, rk.z, max(rk.radiusX, rk.radiusZ) * 0.88f, 0.38f, dt)
            }
            for (i in trackTrees.indices) {
                val te = trackTrees[i]
                resolveCarStaticCircleImpact(car, te.baseX, te.baseZ, 0.36f * max(0.75f, te.maturityScale), 0.32f, dt)
            }
            if (fountainEnabled) {
                resolveCarStaticCircleImpact(car, lakeCenterX, lakeCenterZ, 1.48f, 0.40f, dt)
            }
        }
    }

    private fun resolveCarStaticCircleImpact(
        car: TrackCarBodyState,
        ox: Float,
        oz: Float,
        obstacleRadius: Float,
        restitution: Float,
        dt: Float,
    ) {
        val discOffsets = floatArrayOf(-1.38f, -0.46f, 0.46f, 1.38f)
        val discRadii = floatArrayOf(0.86f, 0.94f, 0.94f, 0.86f)
        resolveCarMultiDiscStaticImpact(car, ox, oz, obstacleRadius, restitution, dt, discOffsets, discRadii)
    }

    private fun resolveCarMultiDiscStaticImpact(
        car: TrackCarBodyState,
        ox: Float,
        oz: Float,
        obstacleRadius: Float,
        restitution: Float,
        dt: Float,
        discOffsets: FloatArray,
        discRadii: FloatArray,
    ) {
        val broadR = 2.45f + obstacleRadius
        val bdx = car.x - ox; val bdz = car.z - oz
        if (bdx * bdx + bdz * bdz >= broadR * broadR) return
        val ch = cos(car.headingRad); val sh = sin(car.headingRad)
        var impulseApplied = false
        for (i in discOffsets.indices) {
            val dx = (car.x + ch * discOffsets[i]) - ox
            val dz = (car.z + sh * discOffsets[i]) - oz
            val minSep = obstacleRadius + discRadii[i]
            val d2 = dx * dx + dz * dz
            if (d2 <= 0.0001f || d2 >= minSep * minSep) continue
            val dist = sqrt(d2)
            val nx = dx / dist
            val nz = dz / dist
            val overlap = minSep - dist
            car.x += nx * overlap
            car.z += nz * overlap
            if (!impulseApplied) {
                impulseApplied = true
                val vx = car.vxLocalFwd * ch - car.vyLocalLat * sh
                val vz = car.vxLocalFwd * sh + car.vyLocalLat * ch
                val vn = vx * nx + vz * nz
                if (vn < 0f) {
                    val imp = (1.0f + restitution) * (-vn)
                    val vx2 = vx + nx * imp
                    val vz2 = vz + nz * imp
                    car.vxLocalFwd = (vx2 * ch + vz2 * sh) * 0.82f
                    car.vyLocalLat = (-vx2 * sh + vz2 * ch).coerceIn(-15f, 15f)
                    val crossSpin = ((-vx * nz + vz * nx) * 0.045f + discOffsets[i] * (-vn) * 0.05f) * (1f + dt)
                    car.yawRateRadSec = (car.yawRateRadSec + crossSpin).coerceIn(-2.5f, 2.5f)
                    car.bodyPitchRad = (car.bodyPitchRad - 0.045f).coerceIn(-0.48f, 0.48f)
                    if (abs(vn) > 2.0f) {
                        spawnSparkBurst(ox + nx * obstacleRadius, car.y + 0.35f, oz + nz * obstacleRadius, vx, vz, 5)
                    }
                }
            }
        }
    }

    fun updateCameraRig(dt: Float = 0.016f) {
        val dtSafe = dt.coerceIn(0.004f, 0.060f)
        val distReset = hypot(playerCar.x - camEyeX, playerCar.z - camEyeZ)
        if (!camRigInitialized || distReset > 42.0f) {
            camFollowHeadingRad = playerCar.headingRad
            val rCh = cos(camFollowHeadingRad); val rSh = sin(camFollowHeadingRad)
            camEyeX = playerCar.x - rCh * 7.4f
            camEyeZ = playerCar.z - rSh * 7.4f
            camEyeY = playerCar.y + 2.65f
            camLookSmoothedX = playerCar.x + rCh * 6.5f
            camLookSmoothedY = playerCar.y + 0.85f
            camLookSmoothedZ = playerCar.z + rSh * 6.5f
            camRigInitialized = true
        }
        val hErr = GrovePiTessellationMath.wrapAngleSignedPi(playerCar.headingRad - camFollowHeadingRad)
        val hGain = (1.0f - exp(-dtSafe * 14.5f)).coerceIn(0.05f, 1.0f)
        camFollowHeadingRad = GrovePiTessellationMath.wrapAngleSignedPi(camFollowHeadingRad + hErr * hGain)
        val ch = cos(camFollowHeadingRad)
        val sh = sin(camFollowHeadingRad)
        if (!lookDragActive) {
            val recAlpha = (1.0f - exp(-dtSafe * 5.2f)).coerceIn(0f, 1f)
            lookYawOffsetRad += (0f - lookYawOffsetRad) * recAlpha
            lookPitchOffsetRad += (0f - lookPitchOffsetRad) * recAlpha
            if (abs(lookYawOffsetRad) < 1e-3f) lookYawOffsetRad = 0f
            if (abs(lookPitchOffsetRad) < 1e-3f) lookPitchOffsetRad = 0f
            if (cameraMode == TrackCameraMode.HELI_ORBIT) {
                heliOrbitYawOffsetRad += (0.42f - heliOrbitYawOffsetRad) * recAlpha
                heliOrbitPitchRad += (0.44f - heliOrbitPitchRad) * recAlpha
            }
        }

        when (cameraMode) {
            TrackCameraMode.CHASE_3D -> {
                val distBack = (7.4f / cameraZoom.coerceIn(0.65f, 2.5f))
                val heightUp = 2.65f / cameraZoom.coerceIn(0.75f, 1.8f)
                val rawEyeX = playerCar.x - ch * distBack
                val rawEyeZ = playerCar.z - sh * distBack
                val rawEyeY = max(playerCar.y + heightUp, sampleLandscapeGroundY(rawEyeX, rawEyeZ) + 1.2f)
                val posAlpha = (1.0f - exp(-dtSafe * 22.0f)).coerceIn(0.10f, 1.0f)
                val vertAlpha = (1.0f - exp(-dtSafe * 11.0f)).coerceIn(0.06f, 1.0f)
                val lookAlpha = (1.0f - exp(-dtSafe * 22.0f)).coerceIn(0.12f, 1.0f)
                camEyeX += (rawEyeX - camEyeX) * posAlpha
                camEyeZ += (rawEyeZ - camEyeZ) * posAlpha
                val dCurX = camEyeX - playerCar.x
                val dCurZ = camEyeZ - playerCar.z
                val dCurLen = hypot(dCurX, dCurZ).coerceAtLeast(0.05f)
                camEyeX = playerCar.x + (dCurX / dCurLen) * distBack
                camEyeZ = playerCar.z + (dCurZ / dCurLen) * distBack
                camEyeY += (rawEyeY - camEyeY) * vertAlpha

                val targetLookX = playerCar.x + ch * 6.5f
                val targetLookY = playerCar.y + 0.85f
                val targetLookZ = playerCar.z + sh * 6.5f
                camLookSmoothedX += (targetLookX - camLookSmoothedX) * lookAlpha
                camLookSmoothedY += (targetLookY - camLookSmoothedY) * vertAlpha
                camLookSmoothedZ += (targetLookZ - camLookSmoothedZ) * lookAlpha
                setCameraLookAtWithFreeLook(camEyeX, camEyeY, camEyeZ, camLookSmoothedX, camLookSmoothedY, camLookSmoothedZ)
            }
            TrackCameraMode.HOOD_COCKPIT -> {
                val pCh = cos(playerCar.headingRad); val pSh = sin(playerCar.headingRad)
                val eyeX = playerCar.x + pCh * 0.28f
                val eyeY = playerCar.y + 1.18f
                val eyeZ = playerCar.z + pSh * 0.28f
                val lookX = playerCar.x + pCh * 18.0f
                val lookY = playerCar.y + 1.02f - sin(playerCar.bodyPitchRad) * 5.0f
                val lookZ = playerCar.z + pSh * 18.0f
                setCameraLookAtWithFreeLook(eyeX, eyeY, eyeZ, lookX, lookY, lookZ)
            }
            TrackCameraMode.HELI_ORBIT -> {
                val rOrbit = 22.0f / cameraZoom.coerceIn(0.55f, 3.0f)
                val az = playerCar.headingRad + PI.toFloat() + heliOrbitYawOffsetRad
                val pitch = heliOrbitPitchRad.coerceIn(0.18f, 1.28f)
                val ex = playerCar.x + cos(az) * cos(pitch) * rOrbit
                val ez = playerCar.z + sin(az) * cos(pitch) * rOrbit
                val ey = playerCar.y + sin(pitch) * rOrbit + 1.5f
                setCameraLookAt(ex, ey, ez, playerCar.x, playerCar.y + 0.8f, playerCar.z)
            }
            TrackCameraMode.TOP_MAP -> {
                camEyeX = 0f; camEyeY = 140f; camEyeZ = 0f
                camFwdX = 0f; camFwdY = -1f; camFwdZ = 0f
            }
        }
    }

    private fun setCameraLookAtWithFreeLook(ex: Float, ey: Float, ez: Float, lx: Float, ly: Float, lz: Float) {
        setCameraLookAt(ex, ey, ez, lx, ly, lz)
        if (abs(lookYawOffsetRad) > 1e-4f || abs(lookPitchOffsetRad) > 1e-4f) {
            val cy = cos(lookYawOffsetRad); val sy = sin(lookYawOffsetRad)
            val yFx = camFwdX * cy + camRightX * sy
            val yFy = camFwdY * cy + camRightY * sy
            val yFz = camFwdZ * cy + camRightZ * sy
            val yRx = camRightX * cy - camFwdX * sy
            val yRy = camRightY * cy - camFwdY * sy
            val yRz = camRightZ * cy - camFwdZ * sy
            val cp = cos(lookPitchOffsetRad); val sp = sin(lookPitchOffsetRad)
            camFwdX = yFx * cp + camUpX * sp
            camFwdY = yFy * cp + camUpY * sp
            camFwdZ = yFz * cp + camUpZ * sp
            camRightX = yRx; camRightY = yRy; camRightZ = yRz
            camUpX = camUpX * cp - yFx * sp
            camUpY = camUpY * cp - yFy * sp
            camUpZ = camUpZ * cp - yFz * sp
        }
    }

    private fun setCameraLookAt(ex: Float, ey: Float, ez: Float, lx: Float, ly: Float, lz: Float) {
        camEyeX = ex; camEyeY = ey; camEyeZ = ez
        val dx = lx - ex; val dy = ly - ey; val dz = lz - ez
        val fLen = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.0e-3f)
        camFwdX = dx / fLen; camFwdY = dy / fLen; camFwdZ = dz / fLen
        // Right = normalize(Fwd x WorldUp(0,1,0)) = (-FwdZ, 0, FwdX)
        var rx = -camFwdZ
        var rz = camFwdX
        val rLen = sqrt(rx * rx + rz * rz).coerceAtLeast(1.0e-3f)
        rx /= rLen; rz /= rLen
        camRightX = rx; camRightY = 0f; camRightZ = rz
        // Up = Right x Fwd
        camUpX = camRightY * camFwdZ - camRightZ * camFwdY
        camUpY = camRightZ * camFwdX - camRightX * camFwdZ
        camUpZ = camRightX * camFwdY - camRightY * camFwdX
    }

    fun projectTrackWorld(
        wx: Float,
        wy: Float,
        wz: Float,
        wScreen: Float,
        hScreen: Float,
        dens: Float,
        out: FloatArray,
    ) {
        if (cameraMode == TrackCameraMode.TOP_MAP) {
            val scale = (min(wScreen / 268.0f, hScreen / 184.0f) * cameraZoom.coerceIn(0.6f, 3.5f))
            out[0] = wScreen * 0.5f + wx * scale
            out[1] = hScreen * 0.50f + wz * scale
            out[2] = (scale / (32.0f * dens)).coerceIn(0.04f, 4.0f)
            out[3] = 1.0f
            return
        }
        val rx = wx - camEyeX
        val ry = wy - camEyeY
        val rz = wz - camEyeZ
        val depth = rx * camFwdX + ry * camFwdY + rz * camFwdZ
        if (depth <= 0.45f) {
            out[3] = -1.0f
            return
        }
        val xCam = rx * camRightX + ry * camRightY + rz * camRightZ
        val yCam = rx * camUpX + ry * camUpY + rz * camUpZ
        val focal = min(wScreen, hScreen) * 0.92f * cameraZoom.coerceIn(0.6f, 2.6f)
        out[0] = wScreen * 0.5f + (xCam / depth) * focal
        out[1] = hScreen * 0.50f - (yCam / depth) * focal
        out[2] = ((focal / depth) / (32.0f * dens.coerceAtLeast(0.5f))).coerceIn(0.02f, 14.0f)
        out[3] = depth
    }

    /**
     * Exact continuous 3D surface elevation at `(wx, wz)` matching the OpenGL & Software 3D+ banked road mesh:
     * linearly interpolates between adjacent track stations `[segA -> segB]`, applies banking `-sin(bank) * lat + 0.04f`
     * across the asphalt and FIA apex curbs, and blends smoothly into surrounding hillside terrain off-track.
     */
    fun sampleContinuousDrivingSurfaceY(wx: Float, wz: Float): Float {
        val n = NUM_SEGMENTS
        val nearIdx = findNearestSegmentIndex(wx, wz)
        val prevIdx = (nearIdx - 1 + n) % n
        val nextIdx = (nearIdx + 1) % n

        val dxF = trackX[nextIdx] - trackX[nearIdx]
        val dzF = trackZ[nextIdx] - trackZ[nearIdx]
        val lenSqF = (dxF * dxF + dzF * dzF).coerceAtLeast(1e-4f)
        val tF = ((wx - trackX[nearIdx]) * dxF + (wz - trackZ[nearIdx]) * dzF) / lenSqF

        var segA = nearIdx
        var segB = nextIdx
        var u = 0f
        if (tF >= 0f) {
            segA = nearIdx
            segB = nextIdx
            u = tF.coerceIn(0f, 1f)
        } else {
            val dxB = trackX[nearIdx] - trackX[prevIdx]
            val dzB = trackZ[nearIdx] - trackZ[prevIdx]
            val lenSqB = (dxB * dxB + dzB * dzB).coerceAtLeast(1e-4f)
            segA = prevIdx
            segB = nearIdx
            u = (((wx - trackX[prevIdx]) * dxB + (wz - trackZ[prevIdx]) * dzB) / lenSqB).coerceIn(0f, 1f)
        }

        val cx = trackX[segA] + (trackX[segB] - trackX[segA]) * u
        val cy = trackY[segA] + (trackY[segB] - trackY[segA]) * u
        val cz = trackZ[segA] + (trackZ[segB] - trackZ[segA]) * u
        var nx = normX[segA] + (normX[segB] - normX[segA]) * u
        var nz = normZ[segA] + (normZ[segB] - normZ[segA]) * u
        val nLen = hypot(nx, nz).coerceAtLeast(1e-4f)
        nx /= nLen
        nz /= nLen

        val bank = bankAngleRad[segA] + (bankAngleRad[segB] - bankAngleRad[segA]) * u
        val lat = (wx - cx) * nx + (wz - cz) * nz
        val latClamped = lat.coerceIn(-(TRACK_HALF_WIDTH_M + CURB_WIDTH_M), TRACK_HALF_WIDTH_M + CURB_WIDTH_M)
        val roadSurfaceY = cy - sin(bank) * latClamped + 0.04f
        val absLat = abs(lat)
        val asphaltEdge = TRACK_HALF_WIDTH_M + CURB_WIDTH_M * 0.5f
        if (absLat <= asphaltEdge) return roadSurfaceY
        val grassY = sampleLandscapeGroundY(wx, wz)
        val blendBand = 2.2f
        if (absLat >= asphaltEdge + blendBand) return grassY
        val alpha = ((absLat - asphaltEdge) / blendBand).coerceIn(0f, 1f)
        return roadSurfaceY * (1f - alpha) + grassY * alpha
    }

    fun worldToCameraSpace(wx: Float, wy: Float, wz: Float, outCam3: FloatArray) {
        val rx = wx - camEyeX
        val ry = wy - camEyeY
        val rz = wz - camEyeZ
        outCam3[0] = rx * camRightX + ry * camRightY + rz * camRightZ
        outCam3[1] = rx * camUpX + ry * camUpY + rz * camUpZ
        outCam3[2] = rx * camFwdX + ry * camFwdY + rz * camFwdZ
    }

    fun cameraFocalPx(wScreen: Float, hScreen: Float): Float =
        min(wScreen, hScreen) * 0.92f * cameraZoom.coerceIn(0.6f, 2.6f)
}

/**
 * Hardware-accelerated 3D Viewport rendering the Closed-Loop Circuit Car Simulator using Sanctuary Grove's
 * atmospheric sky, sun, clouds, fog, shadows, trees, bushes, clover, boulders, lake waveforms, and
 * `Canvas.VertexMode.TRIANGLES` 3D vehicle meshes!
 */
