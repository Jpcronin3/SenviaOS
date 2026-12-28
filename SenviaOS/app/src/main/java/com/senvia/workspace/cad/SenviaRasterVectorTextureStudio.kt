package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class CadArtTool(val label: String) {
    BRUSH("🖌 Brush"),
    PEN("✒ Pen"),
    AIRBRUSH("💨 Air"),
    ERASER("🧽 Erase"),
    FLOOD_FILL("🪣 Fill"),
    VEC_SPLINE("〰 Catmull"),
    VEC_BEZIER("∿ Bézier"),
    VEC_AUTO_SHAPE("✨ AutoShape"),
    VEC_LINE("╱ Line"),
    VEC_CIRCLE("◯ Circle"),
    VEC_RECT("▭ Rect"),
    VEC_STAR("★ Star"),
}

enum class CadTexGenPreset(val label: String) {
    CEDAR_WOOD("Cedar"),
    BRUSHED_BRASS("Brass"),
    ANODIZED_6061("6061 Alu"),
    BASALT_MARBLE("Basalt"),
    CARBON_WEAVE("Carbon"),
    BLUEPRINT_GRID("Blueprint"),
    PERLIN_FBM_CLOUD("fBm Noise"),
    VORONOI_CELLULAR("Voronoi"),
    EARTHEN_ADOBE_MUDBRICK("Adobe Brick"),
    SALISH_RED_CEDAR_PLANK("Salish Cedar"),
    NUMMULITIC_LIMESTONE_ASHLAR("Giza Limestone"),
    SARSEN_MEGALITH_LICHEN("Sarsen Stone"),
    CAVE_OCHRE_CHARCOAL_WALL("Cave Ochre"),
    BAMBOO_CULM_WATTLE("Bamboo Culm"),
    CARVED_DECCAN_BASALT_RELIEF("Carved Basalt"),
    FICUS_LIVING_ROOT_WEAVE("Living Root"),
}

enum class CadImageFilterKind(val label: String) {
    AUTO_CONTRAST("Contrast"),
    GAUSSIAN_SMOOTH("Smooth"),
    SHARPEN("Sharpen"),
    EMBOSS_NORMAL("Height→Nrm"),
}

enum class CadDigitizeMode(val label: String) {
    VECTOR_CONTOUR_EXTRUDE("Extrude Contour"),
    AXISYMMETRIC_LATHE_360("Lathe 360°"),
    LUMINANCE_BAS_RELIEF_3D("Bas-Relief 48²"),
}

data class CadVectorShape(
    val tool: CadArtTool,
    val pointsNorm: List<Pair<Float, Float>>, // [0..1] in document space
    val colorArgb: Int,
    val strokeWidthPx: Float,
    val radialSymmetry: Int = 1,
)

data class CadDigitizedRecognition(
    val primitiveKind: String, // "CIRCLE", "RECT", "LINE", "POLYLINE"
    val points: List<Pair<Float, Float>>,
    val confidence: Float,
)

/**
 * Pure Kotlin ARGB8888 4-layer raster + vector texture document (`512x512` default).
 * Safe to instantiate and unit-test on the local JVM without Android Bitmap dependencies.
 */
class CadArtStudioDocument(val size: Int = 512) {
    val layers: Array<IntArray> = Array(4) { IntArray(size * size) }
    val layerVisible: BooleanArray = BooleanArray(4) { true }
    var activeLayer: Int = 0
    var seamlessWrap: Boolean = true
    var symmetryOrder: Int = 1 // 1=Off, 2=Mirror X, 6=6x Radial
    val vectorShapes: ArrayList<CadVectorShape> = ArrayList()
    private val undoStack: ArrayDeque<IntArray> = ArrayDeque(8)

    fun pushUndo() {
        if (undoStack.size >= 8) undoStack.removeFirst()
        undoStack.addLast(layers[activeLayer].copyOf())
    }

    fun undo(): Boolean {
        val prev = undoStack.pollLast() ?: return false
        layers[activeLayer] = prev
        return true
    }

    fun clearActiveLayer() {
        pushUndo()
        layers[activeLayer].fill(0)
        if (activeLayer == 3) vectorShapes.clear()
    }

    private fun wrapCoord(v: Int): Int {
        if (!seamlessWrap) return v
        val m = v % size
        return if (m < 0) m + size else m
    }

    private fun blendPixel(dst: Int, src: Int, alphaScale: Float): Int {
        val sa = (((src ushr 24) and 0xFF) / 255f) * alphaScale.coerceIn(0f, 1f)
        if (sa <= 0.004f) return dst
        val da = ((dst ushr 24) and 0xFF) / 255f
        val outA = sa + da * (1f - sa)
        if (outA <= 1e-4f) return 0
        val sr = (src ushr 16) and 0xFF; val sg = (src ushr 8) and 0xFF; val sb = src and 0xFF
        val dr = (dst ushr 16) and 0xFF; val dg = (dst ushr 8) and 0xFF; val db = dst and 0xFF
        val r = ((sr * sa + dr * da * (1f - sa)) / outA).roundToInt().coerceIn(0, 255)
        val g = ((sg * sa + dg * da * (1f - sa)) / outA).roundToInt().coerceIn(0, 255)
        val b = ((sb * sa + db * da * (1f - sa)) / outA).roundToInt().coerceIn(0, 255)
        val a = (outA * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun stampBrush(cxRaw: Float, cyRaw: Float, radiusPx: Float, colorArgb: Int, softness: Float, erase: Boolean) {
        val buf = layers[activeLayer]
        val r = max(1, radiusPx.roundToInt())
        val r2 = radiusPx * radiusPx
        val cx = cxRaw.roundToInt()
        val cy = cyRaw.roundToInt()
        for (dy in -r..r) {
            val pyRaw = cy + dy
            val py = if (seamlessWrap) wrapCoord(pyRaw) else pyRaw
            if (py !in 0 until size) continue
            for (dx in -r..r) {
                val dist2 = (dx * dx + dy * dy).toFloat()
                if (dist2 > r2) continue
                val pxRaw = cx + dx
                val px = if (seamlessWrap) wrapCoord(pxRaw) else pxRaw
                if (px !in 0 until size) continue
                val t = sqrt(dist2) / radiusPx.coerceAtLeast(1f)
                val falloff = if (softness > 0.05f) ((1f - t) / softness).coerceIn(0f, 1f) else 1f
                val idx = py * size + px
                if (erase) {
                    val cur = buf[idx]
                    val ca = ((cur ushr 24) and 0xFF)
                    val na = (ca * (1f - falloff * 0.85f)).roundToInt().coerceIn(0, 255)
                    buf[idx] = (na shl 24) or (cur and 0x00FFFFFF)
                } else {
                    buf[idx] = blendPixel(buf[idx], colorArgb, falloff)
                }
            }
        }
    }

    fun applySymmetryStroke(x0: Float, y0: Float, x1: Float, y1: Float, tool: CadArtTool, radiusPx: Float, colorArgb: Int) {
        val steps = max(1, (hypot(x1 - x0, y1 - y0) / max(1.5f, radiusPx * 0.35f)).roundToInt())
        val soft = when (tool) {
            CadArtTool.AIRBRUSH -> 0.95f
            CadArtTool.PEN -> 0.05f
            else -> 0.42f
        }
        val erase = (tool == CadArtTool.ERASER)
        val alphaCol = if (tool == CadArtTool.AIRBRUSH) ((colorArgb and 0x00FFFFFF) or (0x44 shl 24)) else colorArgb
        val half = size * 0.5f
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val sx = x0 + (x1 - x0) * t
            val sy = y0 + (y1 - y0) * t
            when (symmetryOrder) {
                2 -> {
                    stampBrush(sx, sy, radiusPx, alphaCol, soft, erase)
                    stampBrush(size - 1f - sx, sy, radiusPx, alphaCol, soft, erase)
                }
                6 -> {
                    val rx = sx - half; val ry = sy - half
                    for (k in 0 until 6) {
                        val a = (k * (2.0 * PI / 6.0)).toFloat()
                        val ca = cos(a); val sa = sin(a)
                        stampBrush(half + rx * ca - ry * sa, half + rx * sa + ry * ca, radiusPx, alphaCol, soft, erase)
                    }
                }
                else -> stampBrush(sx, sy, radiusPx, alphaCol, soft, erase)
            }
        }
    }

    fun floodFill(startX: Int, startY: Int, fillArgb: Int, tolerance: Int = 28) {
        val buf = layers[activeLayer]
        val sx = startX.coerceIn(0, size - 1)
        val sy = startY.coerceIn(0, size - 1)
        val target = buf[sy * size + sx]
        if (target == fillArgb) return
        pushUndo()
        val tr = (target ushr 16) and 0xFF; val tg = (target ushr 8) and 0xFF; val tb = target and 0xFF
        val ta = (target ushr 24) and 0xFF
        val visited = BooleanArray(size * size)
        val qx = IntArray(size * size); val qy = IntArray(size * size)
        var head = 0; var tail = 0
        qx[tail] = sx; qy[tail] = sy; tail++; visited[sy * size + sx] = true
        while (head < tail) {
            val x = qx[head]; val y = qy[head]; head++
            val idx = y * size + x
            buf[idx] = fillArgb
            for (d in 0..3) {
                val nx = x + if (d == 0) 1 else if (d == 1) -1 else 0
                val ny = y + if (d == 2) 1 else if (d == 3) -1 else 0
                if (nx !in 0 until size || ny !in 0 until size) continue
                val nIdx = ny * size + nx
                if (visited[nIdx]) continue
                val c = buf[nIdx]
                val diff = abs(((c ushr 24) and 0xFF) - ta) + abs(((c ushr 16) and 0xFF) - tr) +
                    abs(((c ushr 8) and 0xFF) - tg) + abs((c and 0xFF) - tb)
                if (diff <= tolerance * 2) {
                    visited[nIdx] = true
                    qx[tail] = nx; qy[tail] = ny; tail++
                }
            }
        }
    }

    fun generateProceduralTexture(preset: CadTexGenPreset) {
        pushUndo()
        val buf = layers[activeLayer]
        for (y in 0 until size) {
            val v = y.toFloat() / size
            for (x in 0 until size) {
                val u = x.toFloat() / size
                val hash = (((x * 374761393 + y * 668265263) xor (x * y)) ushr 8) and 0xFF
                val n = (hash / 255f) - 0.5f
                val argb = when (preset) {
                    CadTexGenPreset.CEDAR_WOOD -> {
                        val grain = 0.5f + 0.5f * sin((u * 18f + sin(v * 6.283f * 2f) * 0.45f + n * 0.08f) * 6.283f)
                        val r = (118 + grain * 62 + n * 14).roundToInt().coerceIn(0, 255)
                        val g = (68 + grain * 42 + n * 10).roundToInt().coerceIn(0, 255)
                        val b = (38 + grain * 24 + n * 6).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.BRUSHED_BRASS -> {
                        val streak = sin(v * 220f + n * 0.9f) * 0.08f + sin(u * 6.283f) * 0.10f
                        val lum = (0.76f + streak + n * 0.06f).coerceIn(0.42f, 1.0f)
                        val r = (224 * lum).roundToInt().coerceIn(0, 255)
                        val g = (176 * lum).roundToInt().coerceIn(0, 255)
                        val b = (78 * lum).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.ANODIZED_6061 -> {
                        val sheen = 0.72f + 0.14f * sin((u + v) * 6.283f) + n * 0.05f
                        val r = (162 * sheen).roundToInt().coerceIn(0, 255)
                        val g = (178 * sheen).roundToInt().coerceIn(0, 255)
                        val b = (194 * sheen).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.BASALT_MARBLE -> {
                        val vein = abs(sin((u * 4f + v * 3f + sin(u * 12.566f) * 0.25f) * PI).toFloat())
                        val lit = 0.24f + (1f - vein).let { it * it * it } * 0.56f + n * 0.08f
                        val c = (lit * 220f).roundToInt().coerceIn(24, 232)
                        (0xFF shl 24) or (c shl 16) or ((c + 6).coerceAtMost(255) shl 8) or (c + 12).coerceAtMost(255)
                    }
                    CadTexGenPreset.CARBON_WEAVE -> {
                        val cx = ((x / 8) % 2)
                        val cy = ((y / 8) % 2)
                        val weave = if (cx == cy) 0.26f + 0.08f * ((x % 8) / 7f) else 0.16f + 0.08f * ((y % 8) / 7f)
                        val c = (weave * 255f + n * 10f).roundToInt().coerceIn(14, 118)
                        (0xFF shl 24) or (c shl 16) or ((c + 3).coerceAtMost(255) shl 8) or (c + 8).coerceAtMost(255)
                    }
                    CadTexGenPreset.BLUEPRINT_GRID -> {
                        val major = (x % 64 == 0 || y % 64 == 0)
                        val minor = (x % 16 == 0 || y % 16 == 0)
                        when {
                            major -> 0xFF7DD3FC.toInt()
                            minor -> 0xFF1D4E72.toInt()
                            else -> 0xFF0A2540.toInt()
                        }
                    }
                    CadTexGenPreset.PERLIN_FBM_CLOUD -> {
                        fun hash2(ix: Int, iy: Int, period: Int): Float {
                            val px = ((ix % period) + period) % period
                            val py = ((iy % period) + period) % period
                            var h = px * 374761393 + py * 668265263 + period * 1442695041
                            h = (h xor (h ushr 13)) * 1274126177
                            return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
                        }
                        fun smoothVal(fu: Float, fv: Float, period: Int): Float {
                            val gx = fu * period
                            val gy = fv * period
                            val ix = floor(gx).toInt()
                            val iy = floor(gy).toInt()
                            val fx = gx - ix
                            val fy = gy - iy
                            val sx = fx * fx * (3f - 2f * fx)
                            val sy = fy * fy * (3f - 2f * fy)
                            val n00 = hash2(ix, iy, period)
                            val n10 = hash2(ix + 1, iy, period)
                            val n01 = hash2(ix, iy + 1, period)
                            val n11 = hash2(ix + 1, iy + 1, period)
                            val nx0 = n00 + (n10 - n00) * sx
                            val nx1 = n01 + (n11 - n01) * sx
                            return nx0 + (nx1 - nx0) * sy
                        }
                        var fbm = 0f
                        var amp = 0.5f
                        var norm = 0f
                        for (period in intArrayOf(4, 8, 16, 32)) {
                            fbm += amp * smoothVal(u, v, period)
                            norm += amp
                            amp *= 0.5f
                        }
                        val f = (fbm / norm).coerceIn(0f, 1f)
                        val r = (36f + f * 188f).roundToInt().coerceIn(0, 255)
                        val g = (62f + f * 172f).roundToInt().coerceIn(0, 255)
                        val b = (98f + f * 150f).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.VORONOI_CELLULAR -> {
                        val gridN = 8
                        val gx = u * gridN
                        val gy = v * gridN
                        val cx0 = floor(gx).toInt()
                        val cy0 = floor(gy).toInt()
                        var f1 = 9f
                        var f2 = 9f
                        for (oy in -1..1) {
                            for (ox in -1..1) {
                                val nx = ((cx0 + ox) % gridN + gridN) % gridN
                                val ny = ((cy0 + oy) % gridN + gridN) % gridN
                                var h1 = nx * 1597334677 + ny * 3812015801.toInt()
                                h1 = (h1 xor (h1 ushr 13)) * 1274126177
                                var h2 = nx * 668265263 + ny * 374761393 + 97
                                h2 = (h2 xor (h2 ushr 13)) * 1274126177
                                val jx = 0.14f + 0.72f * (((h1 xor (h1 ushr 16)) and 0xFFFF) / 65535f)
                                val jy = 0.14f + 0.72f * (((h2 xor (h2 ushr 16)) and 0xFFFF) / 65535f)
                                var dx = ((cx0 + ox) + jx) - gx
                                var dy = ((cy0 + oy) + jy) - gy
                                val half = gridN * 0.5f
                                if (dx > half) dx -= gridN else if (dx < -half) dx += gridN
                                if (dy > half) dy -= gridN else if (dy < -half) dy += gridN
                                val dist = sqrt(dx * dx + dy * dy)
                                if (dist < f1) {
                                    f2 = f1
                                    f1 = dist
                                } else if (dist < f2) {
                                    f2 = dist
                                }
                            }
                        }
                        val edge = (f2 - f1).coerceIn(0f, 1f)
                        val ridge = (1f - (edge / 0.24f).coerceIn(0f, 1f))
                        val lum = (0.20f + edge * 0.78f + ridge * 0.22f).coerceIn(0f, 1f)
                        val r = (48f + lum * 155f + ridge * 42f).roundToInt().coerceIn(0, 255)
                        val g = (84f + lum * 145f + ridge * 28f).roundToInt().coerceIn(0, 255)
                        val b = (110f + lum * 135f).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.EARTHEN_ADOBE_MUDBRICK -> {
                        val rows = 6
                        val cols = 3
                        val fy = v * rows
                        val rowIdx = floor(fy).toInt()
                        val ry = fy - rowIdx
                        val fx = u * cols + (if ((rowIdx and 1) == 1) 0.5f else 0f)
                        val colIdx = floor(fx).toInt()
                        val rx = fx - colIdx
                        val mortar = ry < 0.085f || ry > 0.94f || rx < 0.045f || rx > 0.965f
                        var bh = (colIdx * 374761393 + rowIdx * 668265263)
                        bh = (bh xor (bh ushr 13)) * 1274126177
                        val brickTone = (((bh ushr 8) and 0xFF) / 255f) - 0.5f
                        val undul = sin(u * 12.566f + sin(v * 18.85f) * 0.4f) * 0.04f
                        val strawDiag = abs(((u * 17f + v * 9f + brickTone * 3f) % 1f) - 0.5f)
                        val isStraw = !mortar && n > 0.34f && strawDiag < 0.045f
                        val craquel = if (!mortar && abs(sin(u * 44f + sin(v * 31f) * 1.4f)) > 0.985f) -0.11f else 0f
                        val lum = when {
                            isStraw -> 1.12f
                            mortar -> 0.68f + n * 0.08f
                            else -> (0.94f + brickTone * 0.22f + undul + n * 0.14f + craquel).coerceIn(0.62f, 1.18f)
                        }
                        val baseR = if (isStraw) 218f else if (mortar) 154f else 198f
                        val baseG = if (isStraw) 190f else if (mortar) 118f else 138f
                        val baseB = if (isStraw) 116f else if (mortar) 86f else 92f
                        val r = (baseR * lum).roundToInt().coerceIn(0, 255)
                        val g = (baseG * lum).roundToInt().coerceIn(0, 255)
                        val b = (baseB * lum).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.SALISH_RED_CEDAR_PLANK -> {
                        val planks = 5
                        val fy = v * planks
                        val plankIdx = floor(fy).toInt()
                        val ry = fy - plankIdx
                        val shadowLip = ry < 0.07f
                        val adze = 0.045f * sin(u * 25.132f + plankIdx * 1.7f)
                        var ph = plankIdx * 2246822519.toInt() + 3266489917.toInt()
                        ph = (ph xor (ph ushr 15)) * 668265263
                        val plankTone = (((ph ushr 8) and 0xFF) / 255f) - 0.5f
                        val fiber = 0.5f + 0.5f * sin((ry * 16f + sin(u * 6.283f * 2f + plankIdx) * 0.35f + n * 0.06f) * 6.283f)
                        val peg = (abs(((u * 4f) % 1f) - 0.5f) < 0.035f && abs(ry - 0.5f) < 0.09f)
                        val lum = when {
                            shadowLip -> 0.42f
                            peg -> 0.52f
                            else -> (0.78f + plankTone * 0.24f + fiber * 0.24f + adze + n * 0.09f).coerceIn(0.45f, 1.15f)
                        }
                        val r = (146f * lum).roundToInt().coerceIn(0, 255)
                        val g = (84f * lum).roundToInt().coerceIn(0, 255)
                        val b = (52f * lum).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.NUMMULITIC_LIMESTONE_ASHLAR -> {
                        val rows = 5
                        val cols = 4
                        val fy = v * rows
                        val rowIdx = floor(fy).toInt()
                        val ry = fy - rowIdx
                        val fx = u * cols + (if ((rowIdx and 1) == 1) 0.5f else 0f)
                        val colIdx = floor(fx).toInt()
                        val rx = fx - colIdx
                        val joint = ry < 0.055f || ry > 0.965f || rx < 0.032f || rx > 0.975f
                        var sh = (colIdx * 1597334677 + rowIdx * 3812015801.toInt())
                        sh = (sh xor (sh ushr 13)) * 1274126177
                        val blockTone = (((sh ushr 8) and 0xFF) / 255f) - 0.5f
                        val strata = 0.04f * sin((v * 28f + u * 3f) * PI).toFloat()
                        val fossil = if (!joint && abs(n) > 0.44f) 0.08f else 0f
                        val lum = if (joint) 0.64f + n * 0.06f else (0.94f + blockTone * 0.16f + strata + fossil + n * 0.09f).coerceIn(0.68f, 1.12f)
                        val r = (224f * lum).roundToInt().coerceIn(0, 255)
                        val g = (198f * lum).roundToInt().coerceIn(0, 255)
                        val b = (146f * lum).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.SARSEN_MEGALITH_LICHEN -> {
                        val patch = 0.5f + 0.5f * sin(u * 12.566f + sin(v * 6.283f) * 1.4f) * cos(v * 12.566f - sin(u * 6.283f) * 1.1f)
                        val goldLichen = patch > 0.78f && n > -0.10f
                        val sageLichen = patch in 0.62f..0.78f && n > -0.18f
                        val strata = 0.07f * sin(v * 31.416f + n * 1.4f)
                        val r: Int; val g: Int; val b: Int
                        if (goldLichen) {
                            val l = (0.86f + n * 0.18f).coerceIn(0.6f, 1.1f)
                            r = (176f * l).roundToInt().coerceIn(0, 255)
                            g = (164f * l).roundToInt().coerceIn(0, 255)
                            b = (92f * l).roundToInt().coerceIn(0, 255)
                        } else if (sageLichen) {
                            val l = (0.84f + n * 0.16f).coerceIn(0.55f, 1.08f)
                            r = (128f * l).roundToInt().coerceIn(0, 255)
                            g = (142f * l).roundToInt().coerceIn(0, 255)
                            b = (118f * l).roundToInt().coerceIn(0, 255)
                        } else {
                            val l = (0.68f + strata + n * 0.18f).coerceIn(0.36f, 0.96f)
                            r = (146f * l).roundToInt().coerceIn(0, 255)
                            g = (142f * l).roundToInt().coerceIn(0, 255)
                            b = (134f * l).roundToInt().coerceIn(0, 255)
                        }
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.CAVE_OCHRE_CHARCOAL_WALL -> {
                        val trav = 0.5f + 0.5f * sin((u * 3f + sin(v * 6.283f * 2f) * 0.4f) * 6.283f)
                        val wave = sin(u * 12.566f * 1.5f + v * 6.283f) * cos(v * 12.566f - u * 6.283f)
                        val ochreBand = wave > 0.36f
                        val yellowBand = wave in -0.25f..0.05f && trav > 0.58f
                        val charcoalLine = abs(wave - 0.36f) < 0.05f
                        val r: Int; val g: Int; val b: Int
                        when {
                            charcoalLine -> { r = (42 + n * 16).roundToInt().coerceIn(18, 74); g = (38 + n * 14).roundToInt().coerceIn(16, 68); b = (36 + n * 14).roundToInt().coerceIn(14, 64) }
                            ochreBand -> { val l = (0.85f + n * 0.22f).coerceIn(0.5f, 1.15f); r = (178f * l).roundToInt().coerceIn(0, 255); g = (78f * l).roundToInt().coerceIn(0, 255); b = (46f * l).roundToInt().coerceIn(0, 255) }
                            yellowBand -> { val l = (0.88f + n * 0.18f).coerceIn(0.55f, 1.1f); r = (204f * l).roundToInt().coerceIn(0, 255); g = (156f * l).roundToInt().coerceIn(0, 255); b = (68f * l).roundToInt().coerceIn(0, 255) }
                            else -> { val l = (0.58f + trav * 0.22f + n * 0.14f).coerceIn(0.32f, 0.92f); r = (144f * l).roundToInt().coerceIn(0, 255); g = (126f * l).roundToInt().coerceIn(0, 255); b = (102f * l).roundToInt().coerceIn(0, 255) }
                        }
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    CadTexGenPreset.BAMBOO_CULM_WATTLE -> {
                        val culms = 8
                        val fx = u * culms
                        val rx = fx - floor(fx)
                        val cylShade = sqrt((1f - (rx * 2f - 1f) * (rx * 2f - 1f)).coerceAtLeast(0.05f))
                        val isNode = abs(((v * 3f) % 1f) - 0.5f) < 0.045f
                        val isLash = abs(((v * 3f) % 1f) - 0.5f) in 0.045f..0.075f && ((floor(fx).toInt() and 1) == 0)
                        val lum = when {
                            isLash -> 0.56f + n * 0.1f
                            isNode -> 0.72f + cylShade * 0.22f
                            else -> (0.58f + cylShade * 0.44f + n * 0.07f).coerceIn(0.38f, 1.12f)
                        }
                        val baseR = if (isLash) 168f else 132f
                        val baseG = if (isLash) 136f else 158f
                        val baseB = if (isLash) 82f else 84f
                        (0xFF shl 24) or ((baseR * lum).roundToInt().coerceIn(0, 255) shl 16) or ((baseG * lum).roundToInt().coerceIn(0, 255) shl 8) or (baseB * lum).roundToInt().coerceIn(0, 255)
                    }
                    CadTexGenPreset.CARVED_DECCAN_BASALT_RELIEF -> {
                        val rowIdx = floor(v * 6f).toInt()
                        val rv = (v * 6f) - rowIdx
                        val ru = ((u * 4f + (rowIdx and 1) * 0.5f) % 1f + 1f) % 1f
                        val mortar = rv < 0.055f || ru < 0.045f
                        val lotusBand = rowIdx == 1 || rowIdx == 4
                        val lotus = if (lotusBand) {
                            val dx = (u * 8f % 1f) - 0.5f
                            val dy = rv - 0.5f
                            val rr = sqrt(dx * dx + dy * dy)
                            val petal = 0.24f + 0.12f * sin(atan2(dy, dx) * 8f)
                            (1f - (abs(rr - petal * 0.5f) / 0.20f).coerceIn(0f, 1f))
                        } else 0f
                        val chisel = sin((u * 96f + v * 24f) * PI.toFloat()) * 0.04f
                        val lum = when {
                            mortar -> 0.42f + n * 0.06f
                            else -> (0.68f + lotus * 0.36f + chisel + n * 0.14f).coerceIn(0.38f, 1.15f)
                        }
                        val br = 112f; val bg = 104f; val bb = 98f
                        (0xFF shl 24) or ((br * lum).roundToInt().coerceIn(0, 255) shl 16) or ((bg * lum).roundToInt().coerceIn(0, 255) shl 8) or (bb * lum).roundToInt().coerceIn(0, 255)
                    }
                    CadTexGenPreset.FICUS_LIVING_ROOT_WEAVE -> {
                        val strandA = abs(sin((u * 5f + v * 2f) * PI.toFloat()))
                        val strandB = abs(sin((u * 5f - v * 2f + 0.5f) * PI.toFloat()))
                        val rootMask = max(1f - (strandA / 0.36f).coerceIn(0f, 1f), 1f - (strandB / 0.36f).coerceIn(0f, 1f))
                        val moss = (n * 0.5f + 0.5f).coerceIn(0f, 1f)
                        val r = (46f + rootMask * 86f + moss * 14f).roundToInt().coerceIn(0, 255)
                        val g = (84f + rootMask * 22f + moss * 34f).roundToInt().coerceIn(0, 255)
                        val b = (42f + rootMask * 22f + moss * 8f).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                buf[y * size + x] = argb
            }
        }
    }

    fun applyFilter(kind: CadImageFilterKind) {
        pushUndo()
        val src = layers[activeLayer].copyOf()
        val dst = layers[activeLayer]
        fun luma(c: Int): Float = 0.299f * ((c ushr 16) and 0xFF) + 0.587f * ((c ushr 8) and 0xFF) + 0.114f * (c and 0xFF)
        when (kind) {
            CadImageFilterKind.AUTO_CONTRAST -> {
                var lo = 255; var hi = 0
                for (c in src) {
                    if ((c ushr 24) < 8) continue
                    val l = luma(c).roundToInt()
                    if (l < lo) lo = l; if (l > hi) hi = l
                }
                val span = (hi - lo).coerceAtLeast(16).toFloat()
                for (i in src.indices) {
                    val c = src[i]; val a = (c ushr 24) and 0xFF
                    if (a < 8) continue
                    val r = (((((c ushr 16) and 0xFF) - lo) / span) * 255f).roundToInt().coerceIn(0, 255)
                    val g = (((((c ushr 8) and 0xFF) - lo) / span) * 255f).roundToInt().coerceIn(0, 255)
                    val b = ((((c and 0xFF) - lo) / span) * 255f).roundToInt().coerceIn(0, 255)
                    dst[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            CadImageFilterKind.GAUSSIAN_SMOOTH -> {
                val k = intArrayOf(1, 2, 1, 2, 4, 2, 1, 2, 1)
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        var rs = 0; var gs = 0; var bs = 0; var asSum = 0; var ki = 0
                        for (dy in -1..1) {
                            val sy = (y + dy + size) % size
                            for (dx in -1..1) {
                                val sx = (x + dx + size) % size
                                val c = src[sy * size + sx]; val w = k[ki++]
                                asSum += ((c ushr 24) and 0xFF) * w
                                rs += ((c ushr 16) and 0xFF) * w
                                gs += ((c ushr 8) and 0xFF) * w
                                bs += (c and 0xFF) * w
                            }
                        }
                        dst[y * size + x] = ((asSum / 16) shl 24) or ((rs / 16) shl 16) or ((gs / 16) shl 8) or (bs / 16)
                    }
                }
            }
            CadImageFilterKind.SHARPEN -> {
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        val c = src[y * size + x]
                        val n = src[((y - 1 + size) % size) * size + x]
                        val s = src[((y + 1) % size) * size + x]
                        val e = src[y * size + ((x + 1) % size)]
                        val w = src[y * size + ((x - 1 + size) % size)]
                        val r = (5 * ((c ushr 16) and 0xFF) - ((n ushr 16) and 0xFF) - ((s ushr 16) and 0xFF) - ((e ushr 16) and 0xFF) - ((w ushr 16) and 0xFF)).coerceIn(0, 255)
                        val g = (5 * ((c ushr 8) and 0xFF) - ((n ushr 8) and 0xFF) - ((s ushr 8) and 0xFF) - ((e ushr 8) and 0xFF) - ((w ushr 8) and 0xFF)).coerceIn(0, 255)
                        val b = (5 * (c and 0xFF) - (n and 0xFF) - (s and 0xFF) - (e and 0xFF) - (w and 0xFF)).coerceIn(0, 255)
                        dst[y * size + x] = (c and (0xFF shl 24)) or (r shl 16) or (g shl 8) or b
                    }
                }
            }
            CadImageFilterKind.EMBOSS_NORMAL -> {
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        val hl = luma(src[y * size + ((x - 1 + size) % size)]) / 255f
                        val hr = luma(src[y * size + ((x + 1) % size)]) / 255f
                        val hu = luma(src[((y - 1 + size) % size) * size + x]) / 255f
                        val hd = luma(src[((y + 1) % size) * size + x]) / 255f
                        var nx = (hl - hr) * 2.8f
                        var ny = (hu - hd) * 2.8f
                        var nz = 1.0f
                        val inv = 1f / sqrt(nx * nx + ny * ny + nz * nz)
                        nx *= inv; ny *= inv; nz *= inv
                        val r = ((nx * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255)
                        val g = ((ny * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255)
                        val b = ((nz * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255)
                        dst[y * size + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }
        }
    }

    fun compositePixels(includeCheckerBg: Boolean = false): IntArray {
        val out = IntArray(size * size)
        if (includeCheckerBg) {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    out[y * size + x] = if (((x / 16) + (y / 16)) % 2 == 0) 0xFF101C22.toInt() else 0xFF0A1419.toInt()
                }
            }
        }
        for (l in layers.indices) {
            if (!layerVisible[l]) continue
            val buf = layers[l]
            for (i in out.indices) {
                val s = buf[i]
                if ((s ushr 24) > 0) {
                    out[i] = blendPixel(out[i], s, 1f)
                }
            }
        }
        return out
    }

    fun sampleUvArgb(u: Float, v: Float): Int {
        val wu = ((u % 1f) + 1f) % 1f
        val wv = ((v % 1f) + 1f) % 1f
        val px = (wu * (size - 1)).roundToInt().coerceIn(0, size - 1)
        val py = (wv * (size - 1)).roundToInt().coerceIn(0, size - 1)
        val idx = py * size + px
        for (l in layers.lastIndex downTo 0) {
            if (!layerVisible[l]) continue
            val c = layers[l][idx]
            if ((c ushr 24) > 128) return c
        }
        return layers[0][idx]
    }
}

/**
 * Pure Kotlin geometric digitizer converting freehand stylus/finger strokes and painted
 * raster textures into clean primitives, contours, revolved solids, and 48×48 bas-relief meshes.
 */
object CadGeometricDigitizer {

    private fun pointToSegmentDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 <= 1e-8f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    fun simplifyRdp(pts: List<Pair<Float, Float>>, epsilon: Float): List<Pair<Float, Float>> {
        if (pts.size <= 2) return pts
        val a = pts.first(); val b = pts.last()
        var maxDist = -1f
        var maxIdx = 0
        for (i in 1 until pts.size - 1) {
            val d = pointToSegmentDist(pts[i].first, pts[i].second, a.first, a.second, b.first, b.second)
            if (d > maxDist) { maxDist = d; maxIdx = i }
        }
        return if (maxDist > epsilon) {
            val left = simplifyRdp(pts.subList(0, maxIdx + 1), epsilon)
            val right = simplifyRdp(pts.subList(maxIdx, pts.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(a, b)
        }
    }

    fun recognizeAndRegularizePrimitive(pts: List<Pair<Float, Float>>): CadDigitizedRecognition {
        if (pts.size < 2) return CadDigitizedRecognition("POLYLINE", pts, 0.2f)
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        var pathLen = 0f
        var cx = 0f; var cy = 0f
        for (i in pts.indices) {
            val p = pts[i]
            cx += p.first; cy += p.second
            if (p.first < minX) minX = p.first; if (p.first > maxX) maxX = p.first
            if (p.second < minY) minY = p.second; if (p.second > maxY) maxY = p.second
            if (i > 0) pathLen += hypot(p.first - pts[i - 1].first, p.second - pts[i - 1].second)
        }
        cx /= pts.size; cy /= pts.size
        val chord = hypot(pts.last().first - pts.first().first, pts.last().second - pts.first().second)
        val diag = hypot(maxX - minX, maxY - minY).coerceAtLeast(1e-4f)
        val isClosed = (chord < diag * 0.28f && pts.size >= 8)

        if (!isClosed && pathLen > 1e-4f && chord / pathLen > 0.94f) {
            return CadDigitizedRecognition("LINE", listOf(pts.first(), pts.last()), (chord / pathLen).coerceIn(0f, 1f))
        }

        if (isClosed) {
            // Check circle regularity via radial coefficient of variation
            val radii = FloatArray(pts.size) { i -> hypot(pts[i].first - cx, pts[i].second - cy) }
            val meanR = radii.average().toFloat().coerceAtLeast(1e-4f)
            var varSum = 0f
            for (r in radii) varSum += (r - meanR) * (r - meanR)
            val cv = sqrt(varSum / radii.size) / meanR
            if (cv < 0.145f) {
                val circlePts = (0 until 24).map { k ->
                    val a = (k * (2.0 * PI / 24.0)).toFloat()
                    (cx + cos(a) * meanR) to (cy + sin(a) * meanR)
                }
                return CadDigitizedRecognition("CIRCLE", circlePts, (1f - cv * 4f).coerceIn(0.6f, 0.99f))
            }

            // Check rectangle via bounding box proximity / 4-corner simplification
            val closedLoop = pts + pts.first()
            val simp = simplifyRdp(closedLoop, diag * 0.085f).dropLast(1)
            if (simp.size in 4..5) {
                val rectPts = listOf(minX to minY, maxX to minY, maxX to maxY, minX to maxY)
                return CadDigitizedRecognition("RECT", rectPts, 0.84f)
            }
            return CadDigitizedRecognition("POLYLINE", simp.ifEmpty { pts }, 0.72f)
        }
        return CadDigitizedRecognition("POLYLINE", simplifyRdp(pts, diag * 0.03f), 0.7f)
    }

    /** Evaluates a Bernstein-polynomial Bézier curve via numerically stable De Casteljau subdivision. */
    fun evaluateDeCasteljauBezier(
        ctrl: List<Pair<Float, Float>>,
        samples: Int = 32,
    ): List<Pair<Float, Float>> {
        if (ctrl.size <= 2) return ctrl
        val pts = if (ctrl.size > 12) {
            (0 until 12).map { i ->
                val idx = ((i.toFloat() / 11f) * (ctrl.size - 1)).roundToInt().coerceIn(0, ctrl.lastIndex)
                ctrl[idx]
            }
        } else {
            ctrl
        }
        val n = pts.size
        val stepCount = samples.coerceIn(4, 128)
        val wx = FloatArray(n)
        val wy = FloatArray(n)
        val out = ArrayList<Pair<Float, Float>>(stepCount + 1)
        for (s in 0..stepCount) {
            val t = s.toFloat() / stepCount.toFloat()
            val oneMinusT = 1f - t
            for (i in 0 until n) {
                wx[i] = pts[i].first
                wy[i] = pts[i].second
            }
            for (r in 1 until n) {
                for (i in 0 until n - r) {
                    wx[i] = oneMinusT * wx[i] + t * wx[i + 1]
                    wy[i] = oneMinusT * wy[i] + t * wy[i + 1]
                }
            }
            out.add(wx[0] to wy[0])
        }
        return out
    }

    /** Evaluates a C¹ cubic Catmull-Rom spline passing through RDP-smoothed control points. */
    fun evaluateCatmullRomSpline(
        ctrlRaw: List<Pair<Float, Float>>,
        samplesPerSpan: Int = 6,
    ): List<Pair<Float, Float>> {
        val ctrl = if (ctrlRaw.size > 4) simplifyRdp(ctrlRaw, 0.012f) else ctrlRaw
        if (ctrl.size <= 2) return ctrl
        val spans = samplesPerSpan.coerceIn(2, 24)
        val out = ArrayList<Pair<Float, Float>>((ctrl.size - 1) * spans + 1)
        for (i in 0 until ctrl.size - 1) {
            val p0 = ctrl[(i - 1).coerceAtLeast(0)]
            val p1 = ctrl[i]
            val p2 = ctrl[i + 1]
            val p3 = ctrl[(i + 2).coerceAtMost(ctrl.lastIndex)]
            val startStep = if (i == 0) 0 else 1
            for (s in startStep..spans) {
                val t = s.toFloat() / spans.toFloat()
                val t2 = t * t
                val t3 = t2 * t
                val x = 0.5f * (
                    (2f * p1.first) +
                        (-p0.first + p2.first) * t +
                        (2f * p0.first - 5f * p1.first + 4f * p2.first - p3.first) * t2 +
                        (-p0.first + 3f * p1.first - 3f * p2.first + p3.first) * t3
                    )
                val y = 0.5f * (
                    (2f * p1.second) +
                        (-p0.second + p2.second) * t +
                        (2f * p0.second - 5f * p1.second + 4f * p2.second - p3.second) * t2 +
                        (-p0.second + 3f * p1.second - 3f * p2.second + p3.second) * t3
                    )
                out.add(x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f))
            }
        }
        return out
    }

    fun traceBitmapSilhouetteContour(
        pixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = 24,
        maxPts: Int = 40,
    ): List<Pair<Float, Float>> {
        val sectors = maxPts.coerceIn(12, 72)
        var sumX = 0.0; var sumY = 0.0; var cnt = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (((pixels[y * width + x] ushr 24) and 0xFF) >= alphaThreshold) {
                    sumX += x; sumY += y; cnt++
                }
            }
        }
        if (cnt < 8) {
            return listOf(-0.45f to -0.45f, 0.45f to -0.45f, 0.45f to 0.45f, -0.45f to 0.45f)
        }
        val cx = (sumX / cnt).toFloat()
        val cy = (sumY / cnt).toFloat()
        val maxRad = FloatArray(sectors) { -1f }
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (((pixels[y * width + x] ushr 24) and 0xFF) < alphaThreshold) continue
                val dx = x - cx; val dy = y - cy
                val r = hypot(dx, dy)
                var ang = atan2(dy.toDouble(), dx.toDouble()).toFloat()
                if (ang < 0f) ang += (2.0 * PI).toFloat()
                val s = ((ang / (2.0 * PI).toFloat()) * sectors).toInt().coerceIn(0, sectors - 1)
                if (r > maxRad[s]) maxRad[s] = r
            }
        }
        var peakR = 1f
        for (r in maxRad) if (r > peakR) peakR = r
        val out = ArrayList<Pair<Float, Float>>(sectors)
        for (s in 0 until sectors) {
            val r = if (maxRad[s] > 0f) maxRad[s] else {
                val p = maxRad[(s - 1 + sectors) % sectors]
                val n = maxRad[(s + 1) % sectors]
                max(p, n).coerceAtLeast(peakR * 0.12f)
            }
            val a = (s * (2.0 * PI / sectors)).toFloat()
            val normR = (r / peakR) * 0.78f
            // Invert Y so upward strokes map to +Y in 3D space
            out.add((cos(a) * normR) to (-sin(a) * normR))
        }
        return out
    }

    fun buildBasReliefMesh(
        title: String,
        pixels: IntArray,
        srcW: Int,
        srcH: Int,
        grid: Int = 48,
        reliefDepth: Float = 0.24f,
    ): WavefrontObjMesh {
        val g = grid.coerceIn(12, 64)
        val frontCount = g * g
        val verts = FloatArray(frontCount * 2 * 3)
        val halfSpan = 0.85f
        val backZ = -0.08f
        for (gy in 0 until g) {
            val v = gy.toFloat() / (g - 1)
            val sy = (v * (srcH - 1)).roundToInt().coerceIn(0, srcH - 1)
            for (gx in 0 until g) {
                val u = gx.toFloat() / (g - 1)
                val sx = (u * (srcW - 1)).roundToInt().coerceIn(0, srcW - 1)
                val c = pixels[sy * srcW + sx]
                val a = ((c ushr 24) and 0xFF) / 255f
                val luma = (0.299f * ((c ushr 16) and 0xFF) + 0.587f * ((c ushr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
                val hVal = a * luma * reliefDepth
                val x = (u * 2f - 1f) * halfSpan
                val y = ((1f - v) * 2f - 1f) * halfSpan
                val fIdx = (gy * g + gx) * 3
                verts[fIdx] = x; verts[fIdx + 1] = y; verts[fIdx + 2] = hVal
                val bIdx = (frontCount + gy * g + gx) * 3
                verts[bIdx] = x; verts[bIdx + 1] = y; verts[bIdx + 2] = backZ
            }
        }
        val tris = ArrayList<Int>((g - 1) * (g - 1) * 12 + (g - 1) * 24)
        for (gy in 0 until g - 1) {
            for (gx in 0 until g - 1) {
                val f00 = gy * g + gx; val f10 = f00 + 1; val f01 = f00 + g; val f11 = f01 + 1
                tris.add(f00); tris.add(f01); tris.add(f11)
                tris.add(f00); tris.add(f11); tris.add(f10)
                val b00 = frontCount + f00; val b10 = b00 + 1; val b01 = b00 + g; val b11 = b01 + 1
                tris.add(b00); tris.add(b11); tris.add(b01)
                tris.add(b00); tris.add(b10); tris.add(b11)
            }
        }
        // Watertight perimeter skirt
        for (gx in 0 until g - 1) {
            val t0 = gx; val t1 = gx + 1; val bt0 = frontCount + t0; val bt1 = frontCount + t1
            tris.add(t0); tris.add(t1); tris.add(bt1); tris.add(t0); tris.add(bt1); tris.add(bt0)
            val d0 = (g - 1) * g + gx; val d1 = d0 + 1; val bd0 = frontCount + d0; val bd1 = frontCount + d1
            tris.add(d0); tris.add(bd1); tris.add(d1); tris.add(d0); tris.add(bd0); tris.add(bd1)
        }
        for (gy in 0 until g - 1) {
            val l0 = gy * g; val l1 = (gy + 1) * g; val bl0 = frontCount + l0; val bl1 = frontCount + l1
            tris.add(l0); tris.add(bl1); tris.add(l1); tris.add(l0); tris.add(bl0); tris.add(bl1)
            val r0 = gy * g + (g - 1); val r1 = (gy + 1) * g + (g - 1); val br0 = frontCount + r0; val br1 = frontCount + r1
            tris.add(r0); tris.add(r1); tris.add(br1); tris.add(r0); tris.add(br1); tris.add(br0)
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(title, verts, IntArray(tris.size) { tris[it] }, normalize = true)
    }

    fun digitizeArtworkTo3dMesh(
        title: String,
        doc: CadArtStudioDocument,
        mode: CadDigitizeMode,
    ): WavefrontObjMesh {
        val comp = doc.compositePixels(includeCheckerBg = false)
        return when (mode) {
            CadDigitizeMode.LUMINANCE_BAS_RELIEF_3D -> buildBasReliefMesh(title, comp, doc.size, doc.size, grid = 48)
            CadDigitizeMode.AXISYMMETRIC_LATHE_360 -> {
                val srcPts = doc.vectorShapes.lastOrNull()?.pointsNorm?.map { (u, v) -> (abs(u - 0.5f) * 1.6f) to ((0.5f - v) * 1.6f) }
                    ?: run {
                        val rows = ArrayList<Pair<Float, Float>>(16)
                        for (s in 0 until 16) {
                            val y = (s * (doc.size - 1)) / 15
                            var maxR = 0.02f
                            for (x in doc.size / 2 until doc.size) {
                                if (((comp[y * doc.size + x] ushr 24) and 0xFF) > 20) {
                                    maxR = max(maxR, ((x - doc.size * 0.5f) / (doc.size * 0.5f)) * 0.78f)
                                }
                            }
                            rows.add(maxR to (0.78f - (s / 15f) * 1.56f))
                        }
                        rows
                    }
                SenviaCadSketchAndLatheStudio.buildLatheMesh(title, srcPts.sortedBy { it.second }, radialSegments = 28)
            }
            CadDigitizeMode.VECTOR_CONTOUR_EXTRUDE -> {
                val vecPts = doc.vectorShapes.lastOrNull()?.pointsNorm?.takeIf { it.size >= 3 }
                    ?.map { (u, v) -> ((u - 0.5f) * 1.65f) to ((0.5f - v) * 1.65f) }
                val contour = vecPts ?: traceBitmapSilhouetteContour(comp, doc.size, doc.size, alphaThreshold = 24, maxPts = 36)
                SenviaCadSketchAndLatheStudio.buildExtrudedContourMesh(title, contour, depthNorm = 0.28f, bevelNorm = 0.03f)
            }
        }
    }
}

/** Interactive first-principles multi-layer Porter-Duff raster + parametric Bézier/Catmull-Rom vector canvas with hardware stylus pressure & palm rejection. */
class CadArtStudioCanvasView(context: Context, val doc: CadArtStudioDocument) : View(context) {
    var activeTool: CadArtTool = CadArtTool.BRUSH
    var activeColorArgb: Int = 0xFFD97706.toInt()
    var brushRadiusPx: Float = 11f
    var palmRejectFinger: Boolean = false
    var lastRecognitionNote: String = "Draw freely or tap a procedural texture preset."
    var onStatusChanged: ((String) -> Unit)? = null

    private var previewBitmap: Bitmap = Bitmap.createBitmap(doc.size, doc.size, Bitmap.Config.ARGB_8888)
    private var lastX = 0f; private var lastY = 0f
    private val dragPoints = ArrayList<Pair<Float, Float>>()
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x4438F8FF; strokeWidth = 2f }
    private val tmpPath = Path()

    init { refreshBitmap() }

    fun refreshBitmap() {
        val px = doc.compositePixels(includeCheckerBg = true)
        previewBitmap.setPixels(px, 0, doc.size, 0, 0, doc.size, doc.size)
        invalidate()
    }

    fun renderExportBitmap(): Bitmap {
        val out = Bitmap.createBitmap(doc.size, doc.size, Bitmap.Config.ARGB_8888)
        val px = doc.compositePixels(includeCheckerBg = false)
        out.setPixels(px, 0, doc.size, 0, 0, doc.size, doc.size)
        val c = Canvas(out)
        drawVectorShapesOnto(c, out.width.toFloat(), out.height.toFloat())
        return out
    }

    private fun drawVectorShapesOnto(canvas: Canvas, w: Float, h: Float) {
        for (sh in doc.vectorShapes) {
            if (sh.pointsNorm.isEmpty()) continue
            previewPaint.color = sh.colorArgb
            previewPaint.strokeWidth = sh.strokeWidthPx * (w / doc.size)
            val rep = sh.radialSymmetry.coerceIn(1, 6)
            for (k in 0 until rep) {
                canvas.save()
                if (rep > 1) canvas.rotate(k * (360f / rep), w * 0.5f, h * 0.5f)
                tmpPath.reset()
                sh.pointsNorm.forEachIndexed { idx, (u, v) ->
                    val px = u * w; val py = v * h
                    if (idx == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
                }
                if (sh.tool == CadArtTool.VEC_CIRCLE || sh.tool == CadArtTool.VEC_RECT || sh.tool == CadArtTool.VEC_STAR) {
                    tmpPath.close()
                }
                canvas.drawPath(tmpPath, previewPaint)
                canvas.restore()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        canvas.drawBitmap(previewBitmap, null, android.graphics.RectF(0f, 0f, w, h), bmpPaint)
        drawVectorShapesOnto(canvas, w, h)
        if (doc.symmetryOrder >= 2) canvas.drawLine(w * 0.5f, 0f, w * 0.5f, h, guidePaint)
        if (doc.symmetryOrder >= 6) canvas.drawLine(0f, h * 0.5f, w, h * 0.5f, guidePaint)
        if (dragPoints.size >= 2 && activeTool.name.startsWith("VEC_")) {
            previewPaint.color = activeColorArgb
            previewPaint.strokeWidth = brushRadiusPx * 0.6f
            tmpPath.reset()
            dragPoints.forEachIndexed { idx, (u, v) ->
                if (idx == 0) tmpPath.moveTo(u * w, v * h) else tmpPath.lineTo(u * w, v * h)
            }
            canvas.drawPath(tmpPath, previewPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(0)
        if (palmRejectFinger && toolType == MotionEvent.TOOL_TYPE_FINGER) {
            return false
        }
        val effectiveTool = if (toolType == MotionEvent.TOOL_TYPE_ERASER) CadArtTool.ERASER else activeTool
        fun radiusFor(pressure: Float): Float = if (toolType == MotionEvent.TOOL_TYPE_STYLUS) {
            (brushRadiusPx * (0.35f + 0.95f * pressure.coerceIn(0.05f, 1.0f))).coerceAtLeast(1.2f)
        } else {
            brushRadiusPx
        }
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val u = (event.x / w).coerceIn(0f, 1f)
        val v = (event.y / h).coerceIn(0f, 1f)
        val dx = u * (doc.size - 1)
        val dy = v * (doc.size - 1)
        val isFreeCurve = (effectiveTool == CadArtTool.VEC_SPLINE || effectiveTool == CadArtTool.VEC_BEZIER || effectiveTool == CadArtTool.VEC_AUTO_SHAPE)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (effectiveTool == CadArtTool.FLOOD_FILL) {
                    doc.floodFill(dx.roundToInt(), dy.roundToInt(), activeColorArgb)
                    refreshBitmap()
                    return true
                }
                if (effectiveTool.name.startsWith("VEC_")) {
                    dragPoints.clear()
                    dragPoints.add(u to v)
                } else {
                    doc.pushUndo()
                    doc.applySymmetryStroke(dx, dy, dx, dy, effectiveTool, radiusFor(event.pressure), activeColorArgb)
                    refreshBitmap()
                }
                lastX = dx; lastY = dy
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (effectiveTool.name.startsWith("VEC_")) {
                    if (isFreeCurve) {
                        for (idx in 0 until event.historySize) {
                            val hu = (event.getHistoricalX(idx) / w).coerceIn(0f, 1f)
                            val hv = (event.getHistoricalY(idx) / h).coerceIn(0f, 1f)
                            dragPoints.add(hu to hv)
                        }
                        dragPoints.add(u to v)
                    } else if (dragPoints.size < 2) {
                        dragPoints.add(u to v)
                    } else {
                        dragPoints[1] = u to v
                    }
                    invalidate()
                } else if (effectiveTool != CadArtTool.FLOOD_FILL) {
                    for (idx in 0 until event.historySize) {
                        val hu = (event.getHistoricalX(idx) / w).coerceIn(0f, 1f)
                        val hv = (event.getHistoricalY(idx) / h).coerceIn(0f, 1f)
                        val hdx = hu * (doc.size - 1)
                        val hdy = hv * (doc.size - 1)
                        doc.applySymmetryStroke(lastX, lastY, hdx, hdy, effectiveTool, radiusFor(event.getHistoricalPressure(idx)), activeColorArgb)
                        lastX = hdx; lastY = hdy
                    }
                    doc.applySymmetryStroke(lastX, lastY, dx, dy, effectiveTool, radiusFor(event.pressure), activeColorArgb)
                    lastX = dx; lastY = dy
                    refreshBitmap()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (effectiveTool.name.startsWith("VEC_") && dragPoints.size >= 2) {
                    val shapePts = when (effectiveTool) {
                        CadArtTool.VEC_LINE -> listOf(dragPoints.first(), dragPoints.last())
                        CadArtTool.VEC_RECT -> {
                            val a = dragPoints.first(); val b = dragPoints.last()
                            listOf(a, b.first to a.second, b, a.first to b.second)
                        }
                        CadArtTool.VEC_CIRCLE -> {
                            val a = dragPoints.first(); val b = dragPoints.last()
                            val cx = (a.first + b.first) * 0.5f; val cy = (a.second + b.second) * 0.5f
                            val rx = max(0.03f, abs(b.first - a.first) * 0.5f)
                            val ry = max(0.03f, abs(b.second - a.second) * 0.5f)
                            (0 until 24).map { k ->
                                val ang = (k * (2.0 * PI / 24.0)).toFloat()
                                (cx + cos(ang) * rx).coerceIn(0f, 1f) to (cy + sin(ang) * ry).coerceIn(0f, 1f)
                            }
                        }
                        CadArtTool.VEC_STAR -> {
                            val a = dragPoints.first(); val b = dragPoints.last()
                            val cx = (a.first + b.first) * 0.5f; val cy = (a.second + b.second) * 0.5f
                            val outer = max(0.05f, hypot(b.first - a.first, b.second - a.second) * 0.5f)
                            (0 until 10).map { k ->
                                val r = if (k % 2 == 0) outer else outer * 0.44f
                                val ang = (k * (PI / 5.0) - PI * 0.5).toFloat()
                                (cx + cos(ang) * r).coerceIn(0f, 1f) to (cy + sin(ang) * r).coerceIn(0f, 1f)
                            }
                        }
                        CadArtTool.VEC_BEZIER -> {
                            val pts = CadGeometricDigitizer.evaluateDeCasteljauBezier(dragPoints, 32)
                            lastRecognitionNote = "Evaluated De Casteljau Bézier curve (${pts.size} pts)"
                            onStatusChanged?.invoke(lastRecognitionNote)
                            pts
                        }
                        CadArtTool.VEC_SPLINE -> {
                            val pts = CadGeometricDigitizer.evaluateCatmullRomSpline(dragPoints, 6)
                            lastRecognitionNote = "Evaluated C¹ Catmull-Rom spline (${pts.size} pts)"
                            onStatusChanged?.invoke(lastRecognitionNote)
                            pts
                        }
                        else -> {
                            val rec = CadGeometricDigitizer.recognizeAndRegularizePrimitive(dragPoints)
                            lastRecognitionNote = "Digitized ${rec.primitiveKind} (${(rec.confidence * 100).roundToInt()}% conf, ${rec.points.size} pts)"
                            onStatusChanged?.invoke(lastRecognitionNote)
                            rec.points
                        }
                    }
                    doc.vectorShapes.add(CadVectorShape(effectiveTool, shapePts, activeColorArgb, radiusFor(event.pressure) * 0.7f, doc.symmetryOrder))
                    dragPoints.clear()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

object SenviaRasterVectorTextureStudio {

    fun exportTexturedObjAndMtl(
        context: Context,
        mesh: WavefrontObjMesh,
        texBitmap: Bitmap,
        slugRaw: String,
    ): Triple<File, File, File> {
        val slug = slugRaw.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "senvia_art" }
        val cadDir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD").apply { mkdirs() }
        val texDir = File(cadDir, "Textures").apply { mkdirs() }
        val texFile = File(texDir, "${slug}_texture.png")
        FileOutputStream(texFile).use { fos -> texBitmap.compress(Bitmap.CompressFormat.PNG, 95, fos) }

        val mtlFile = File(cadDir, "$slug.mtl")
        val mtlText = buildString {
            appendLine("# SenviaOS First-Principles Raster, Vector & Procedural Texture Studio MTL")
            appendLine("newmtl senvia_art_tex")
            appendLine("Ka 0.25 0.25 0.25")
            appendLine("Kd 0.92 0.92 0.92")
            appendLine("Ks 0.28 0.28 0.28")
            appendLine("Ns 32.0")
            appendLine("map_Kd Textures/${slug}_texture.png")
        }
        mtlFile.writeText(mtlText, StandardCharsets.UTF_8)

        val objFile = File(cadDir, "$slug.obj")
        val sb = StringBuilder(mesh.vertexCount * 64 + mesh.triangleCount * 36)
        sb.append("# SenviaOS Textured Wavefront OBJ\n")
        sb.append("mtllib $slug.mtl\n")
        sb.append("o ${mesh.title}\n")
        val v = mesh.verticesXYZ
        for (i in 0 until mesh.vertexCount) {
            sb.append(String.format(Locale.US, "v %.5f %.5f %.5f\n", v[i * 3], v[i * 3 + 1], v[i * 3 + 2]))
        }
        for (i in 0 until mesh.vertexCount) {
            val pu = ((v[i * 3] + 1f) * 0.5f).coerceIn(0f, 1f)
            val pv = ((v[i * 3 + 1] + 1f) * 0.5f).coerceIn(0f, 1f)
            sb.append(String.format(Locale.US, "vt %.5f %.5f\n", pu, pv))
        }
        sb.append("usemtl senvia_art_tex\n")
        val t = mesh.triIndices
        for (i in 0 until mesh.triangleCount) {
            val a = t[i * 3] + 1; val b = t[i * 3 + 1] + 1; val c = t[i * 3 + 2] + 1
            sb.append("f $a/$a $b/$b $c/$c\n")
        }
        objFile.writeText(sb.toString(), StandardCharsets.UTF_8)
        return Triple(objFile, mtlFile, texFile)
    }

    fun showPaintAndTextureStudioDialog(
        activity: Activity,
        tf: Typeface,
        onTextureAndMeshReady: (WavefrontObjMesh?, Bitmap, String) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val doc = CadArtStudioDocument(size = 512)
        doc.generateProceduralTexture(CadTexGenPreset.BRUSHED_BRASS)
        val artView = CadArtStudioCanvasView(activity, doc)
        val statusTv = TextView(activity).apply {
            typeface = tf
            textSize = 9.2f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            text = "Layer 1/4 • Seamless UV ON • Sym 1× — Paint or digitize directly into 3D CAD."
            setPadding((6 * d).roundToInt(), (4 * d).roundToInt(), (6 * d).roundToInt(), (4 * d).roundToInt())
        }
        artView.onStatusChanged = { msg -> statusTv.text = msg }

        fun miniBtn(lbl: String, stroke: Int, active: Boolean = false, onClick: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = 8.8f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(
                if (active) 0xFF194852.toInt() else 0xFF07161C.toInt(),
                if (active) SenviaUiChrome.ACCENT_GOLD else stroke,
                8f * d,
                if (active) 2 else 1,
            )
            setTextColor(if (active) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = (4 * d).roundToInt()
            }
            setOnClickListener { onClick() }
        }

        val root = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (8 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        root.addView(col)
        col.addView(TextView(activity).apply {
            typeface = tf
            textSize = 8.6f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "Porter-Duff SRC_OVER • De Casteljau Bézier & Catmull-Rom • Toroidal fBm / Voronoi • Sobel ∇h"
            setPadding((4 * d).roundToInt(), 0, (4 * d).roundToInt(), (4 * d).roundToInt())
        })

        // Row 1: Raster + Vector Tools
        val toolRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var rebuildToolRow: () -> Unit
        rebuildToolRow = {
            toolRow.removeAllViews()
            for (t in CadArtTool.values()) {
                toolRow.addView(miniBtn(t.label, SenviaUiChrome.PRIMARY_CYAN, artView.activeTool == t) {
                    artView.activeTool = t
                    rebuildToolRow()
                })
            }
        }
        rebuildToolRow()
        col.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(toolRow) })

        // Row 2: Swatches, Layer, Seamless, Symmetry, Undo
        val optRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (4 * d).roundToInt(), 0, (4 * d).roundToInt()) }
        val swatches = intArrayOf(0xFFD97706.toInt(), 0xFF38BDF8.toInt(), 0xFF22C55E.toInt(), 0xFFEF4444.toInt(), 0xFFF8FAFC.toInt(), 0xFF1E293B.toInt())
        val swatchNames = arrayOf("●", "●", "●", "●", "●", "●")
        for (i in swatches.indices) {
            optRow.addView(miniBtn(swatchNames[i], swatches[i]) {
                artView.activeColorArgb = swatches[i]
            }.apply { setTextColor(swatches[i]); textSize = 13f })
        }
        optRow.addView(miniBtn("Lyr 1..4", SenviaUiChrome.ACCENT_GOLD) {
            doc.activeLayer = (doc.activeLayer + 1) % 4
            statusTv.text = "Active Layer ${doc.activeLayer + 1}/4 • Seamless=${if (doc.seamlessWrap) "ON" else "OFF"} • Sym=${doc.symmetryOrder}×"
        })
        optRow.addView(miniBtn("🔁 UV", 0xFF34D399.toInt()) {
            doc.seamlessWrap = !doc.seamlessWrap
            statusTv.text = "Seamless UV wrap: ${if (doc.seamlessWrap) "ON" else "OFF"}"
        })
        optRow.addView(miniBtn("✴ Sym", 0xFFA78BFA.toInt()) {
            doc.symmetryOrder = when (doc.symmetryOrder) { 1 -> 2; 2 -> 6; else -> 1 }
            artView.invalidate()
            statusTv.text = "Symmetry mode: ${doc.symmetryOrder}×"
        })
        lateinit var stylusBtn: Button
        stylusBtn = miniBtn("✋ Stylus", 0xFF38BDF8.toInt(), artView.palmRejectFinger) {
            artView.palmRejectFinger = !artView.palmRejectFinger
            stylusBtn.background = SenviaUiChrome.roundedPanel(
                if (artView.palmRejectFinger) 0xFF194852.toInt() else 0xFF07161C.toInt(),
                if (artView.palmRejectFinger) SenviaUiChrome.ACCENT_GOLD else 0xFF38BDF8.toInt(),
                8f * d,
                if (artView.palmRejectFinger) 2 else 1,
            )
            stylusBtn.setTextColor(if (artView.palmRejectFinger) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            statusTv.text = "Stylus-only palm rejection: ${if (artView.palmRejectFinger) "ON" else "OFF"}"
        }
        optRow.addView(stylusBtn)
        optRow.addView(miniBtn("↶ Undo", 0xFFF59E0B.toInt()) {
            if (doc.undo()) artView.refreshBitmap()
        })
        optRow.addView(miniBtn("Clear", 0xFFEF4444.toInt()) {
            doc.clearActiveLayer(); artView.refreshBitmap()
        })
        col.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(optRow) })

        // Canvas viewport
        val canvasSize = (280 * d).roundToInt()
        col.addView(artView, LinearLayout.LayoutParams(canvasSize, canvasSize).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = (2 * d).roundToInt()
            bottomMargin = (4 * d).roundToInt()
        })
        col.addView(statusTv)

        // Row 3: Procedural Texture Generators & Filters
        val texRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (3 * d).roundToInt(), 0, (3 * d).roundToInt()) }
        for (p in CadTexGenPreset.values()) {
            texRow.addView(miniBtn(p.label, SenviaUiChrome.BORDER_TEAL) {
                doc.generateProceduralTexture(p)
                artView.refreshBitmap()
                statusTv.text = "Generated seamless ${p.label} texture (512×512)."
            })
        }
        for (flt in CadImageFilterKind.values()) {
            texRow.addView(miniBtn("✦ ${flt.label}", 0xFFA78BFA.toInt()) {
                doc.applyFilter(flt)
                artView.refreshBitmap()
                statusTv.text = "Applied filter: ${flt.label}"
            })
        }
        col.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(texRow) })

        // Row 4: Digitize → 3D & Save Texture / .MTL
        var dlg: AlertDialog? = null
        val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (4 * d).roundToInt(), 0, 0) }
        actRow.addView(miniBtn("Apply Texture Only", 0xFF38BDF8.toInt(), true) {
            val bmp = artView.renderExportBitmap()
            onTextureAndMeshReady(null, bmp, "senvia_custom_tex")
            dlg?.dismiss()
            Toast.makeText(activity, "Bound 512×512 texture to active CAD mesh!", Toast.LENGTH_SHORT).show()
        })
        for (dm in CadDigitizeMode.values()) {
            actRow.addView(miniBtn("→ ${dm.label}", 0xFF34D399.toInt(), true) {
                val bmp = artView.renderExportBitmap()
                val title = "Digitized_${dm.name.lowercase(Locale.US).take(12)}"
                val mesh = CadGeometricDigitizer.digitizeArtworkTo3dMesh(title, doc, dm)
                SenviaCadCab01PipelineBridge.lastDrawingOrigin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.RASTER_DIGITIZED_CONTOUR
                val audit = SenviaCadCab01PipelineBridge.auditMeshAndDrawings(activity, mesh, origin = SenviaCadCab01PipelineBridge.CadDrawingOrigin.RASTER_DIGITIZED_CONTOUR, hasCustomTexture = true)
                exportTexturedObjAndMtl(activity, mesh, bmp, title)
                onTextureAndMeshReady(mesh, bmp, title)
                dlg?.dismiss()
                Toast.makeText(activity, "Digitized ${dm.label} | ${audit.formatCompactBadge()}", Toast.LENGTH_LONG).show()
            })
        }
        col.addView(HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(actRow) })

        dlg = AlertDialog.Builder(activity)
            .setTitle("🎨 First-Principles Raster, Vector & Texture Studio")
            .setView(root)
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
    }
}
