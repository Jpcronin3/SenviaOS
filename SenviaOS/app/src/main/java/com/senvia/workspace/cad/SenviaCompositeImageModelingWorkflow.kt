package com.senvia.workspace.cad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Composite Image → Textures + Watertight 3D CAD Relief + Multi-Part CAB Assembly Workflow.
 *
 * Accepts local PNG/JPG/WebP/BMP/PPM renders (including Solid Diffusion or external CGI output)
 * or deterministic built-in / prompt-hashed plates, decomposes them into 5 composite channels
 * (Albedo, bilateral-smoothed Heightfield, Sobel Normal Map, Laplacian Cavity AO, and 4-band
 * Structural Region Mask), then produces:
 *   1. 4-layer `CadArtStudioDocument` + `.PNG` albedo/normal maps + `.MTL` material definition.
 *   2. Watertight manifold `WavefrontObjMesh` (`openBoundaryEdges == 0`) in 3 emboss layouts.
 *   3. Disjoint 4-part `SenviaCabGenerativeAssemblyDesigner.CabGeneratedAssembly` with BOM,
 *      Op 10..Op 50 manufacture plan, and CAB-01 7-D SI verification audit.
 */
object SenviaCompositeImageModelingWorkflow {

    enum class CompositeEmbossLayoutMode(val id: String, val label: String) {
        PLANAR_ARCHITECTURAL_FRIEZE("planar_frieze", "Architectural Relief Frieze Panel"),
        CYLINDRICAL_COLUMN_CAPITAL("cylindrical_column", "360° Carved Column / Stambha"),
        SOLID_DIFFUSION_BILATERAL_SHELL("solid_shell", "Solid Diffusion 3D Object Shell"),
        ;

        companion object {
            fun fromId(raw: String?): CompositeEmbossLayoutMode {
                val low = raw?.trim()?.lowercase(Locale.US).orEmpty()
                return values().firstOrNull {
                    it.id == low || low in it.id || (low == "column" && it == CYLINDRICAL_COLUMN_CAPITAL) ||
                        (low == "shell" && it == SOLID_DIFFUSION_BILATERAL_SHELL) ||
                        (low == "frieze" && it == PLANAR_ARCHITECTURAL_FRIEZE)
                } ?: PLANAR_ARCHITECTURAL_FRIEZE
            }
        }
    }

    data class CompositeImageChannels(
        val title: String,
        val width: Int,
        val height: Int,
        val albedoArgb: IntArray,
        val height01: FloatArray,
        val normalArgb: IntArray,
        val cavityAo01: FloatArray,
        val regionMask: IntArray,
    )

    data class CompositeEngineeringResult(
        val channels: CompositeImageChannels,
        val layoutMode: CompositeEmbossLayoutMode,
        val cadMesh: WavefrontObjMesh,
        val cabAssembly: SenviaCabGenerativeAssemblyDesigner.CabGeneratedAssembly,
        val paintDoc: CadArtStudioDocument,
        val exportedObjFile: File?,
        val exportedMtlFile: File?,
        val exportedAlbedoPng: File?,
        val exportedNormalPng: File?,
        val summaryMd: String,
    )

    val BUILTIN_PRESETS: List<Pair<String, String>> = listOf(
        "indian_temple_lotus_frieze" to "Deccan Temple Lotus Frieze (Basalt Relief)",
        "ellora_elephants_and_pilasters" to "Ellora Pilasters & Caryatid Arch Frieze",
        "meghalaya_living_root_truss" to "Meghalaya Ficus Root Suspension Lattice",
        "savanna_acacia_sun_relief" to "Serengeti Acacia & Solar Disc Medallion",
        "solid_diffusion_gear_housing" to "Solid Diffusion Flanged Gear Housing (CGI)",
    )

    private val MATERIAL_CHOICES: List<Pair<String, String>> = listOf(
        "mat:basalt" to "Deccan Basalt (mat:basalt)",
        "mat:limestone" to "Limestone Ashlar (mat:limestone)",
        "mat:6061" to "Al 6061-T6 (mat:6061)",
        "mat:c360" to "Brass C360 (mat:c360)",
        "mat:cedar" to "Red Cedar (mat:cedar)",
    )

    @Volatile var lastResult: CompositeEngineeringResult? = null
        private set

    @Volatile private var cachedLotusFrieze: CompositeImageChannels? = null
    @Volatile private var cachedElloraFrieze: CompositeImageChannels? = null

    fun cachedTempleReliefChannels(kind: String): CompositeImageChannels =
        if (kind == "ellora_elephants_and_pilasters") {
            cachedElloraFrieze ?: loadOrSynthesizeCompositeChannels(kind, 24).also { cachedElloraFrieze = it }
        } else {
            cachedLotusFrieze ?: loadOrSynthesizeCompositeChannels("indian_temple_lotus_frieze", 24).also { cachedLotusFrieze = it }
        }

    fun slugify(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "composite_relief" }.take(38)

    private fun packRgb(r: Float, g: Float, b: Float): Int =
        (0xFF shl 24) or
            (r.roundToInt().coerceIn(0, 255) shl 16) or
            (g.roundToInt().coerceIn(0, 255) shl 8) or
            b.roundToInt().coerceIn(0, 255)

    private fun tryDecodeLocalImage(file: File, targetRes: Int): Pair<IntArray, IntArray>? {
        if (file.extension.equals("ppm", ignoreCase = true)) {
            return parsePpmP6OrP3(file, targetRes)
        }
        return runCatching {
            val raw = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val scaled = Bitmap.createScaledBitmap(raw, targetRes, targetRes, true)
            val px = IntArray(targetRes * targetRes)
            scaled.getPixels(px, 0, targetRes, 0, 0, targetRes, targetRes)
            if (scaled !== raw) scaled.recycle()
            raw.recycle()
            px to intArrayOf(targetRes, targetRes)
        }.getOrNull()
    }

    private fun parsePpmP6OrP3(file: File, targetRes: Int): Pair<IntArray, IntArray>? = runCatching {
        val bytes = file.readBytes()
        var idx = 0
        fun nextToken(): String {
            while (idx < bytes.size) {
                val c = bytes[idx].toInt() and 0xFF
                if (c == '#'.code) {
                    while (idx < bytes.size && bytes[idx].toInt() != '\n'.code) idx++
                } else if (c <= 32) {
                    idx++
                } else break
            }
            val start = idx
            while (idx < bytes.size && (bytes[idx].toInt() and 0xFF) > 32 && bytes[idx].toInt() != '#'.code) idx++
            return String(bytes, start, idx - start, StandardCharsets.US_ASCII)
        }
        val magic = nextToken()
        val w = nextToken().toInt()
        val h = nextToken().toInt()
        val maxVal = nextToken().toInt().coerceAtLeast(1)
        if (w <= 0 || h <= 0) return null
        val src = IntArray(w * h)
        if (magic == "P6") {
            if (idx < bytes.size && (bytes[idx].toInt() and 0xFF) <= 32) idx++
            for (i in 0 until w * h) {
                val b = idx + i * 3
                if (b + 2 >= bytes.size) break
                val r = ((bytes[b].toInt() and 0xFF) * 255) / maxVal
                val g = ((bytes[b + 1].toInt() and 0xFF) * 255) / maxVal
                val bl = ((bytes[b + 2].toInt() and 0xFF) * 255) / maxVal
                src[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            }
        } else if (magic == "P3") {
            for (i in 0 until w * h) {
                val r = (nextToken().toInt() * 255) / maxVal
                val g = (nextToken().toInt() * 255) / maxVal
                val bl = (nextToken().toInt() * 255) / maxVal
                src[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            }
        } else return null
        val out = IntArray(targetRes * targetRes)
        for (y in 0 until targetRes) {
            val sy = ((y.toFloat() / targetRes) * h).toInt().coerceIn(0, h - 1)
            for (x in 0 until targetRes) {
                val sx = ((x.toFloat() / targetRes) * w).toInt().coerceIn(0, w - 1)
                out[y * targetRes + x] = src[sy * w + sx]
            }
        }
        out to intArrayOf(targetRes, targetRes)
    }.getOrNull()

    private fun synthesizePlate(key: String, w: Int, h: Int): Pair<IntArray, FloatArray> {
        val albedo = IntArray(w * h)
        val rawH = FloatArray(w * h)
        val low = key.lowercase(Locale.US)
        val ph = (low.hashCode() and 0xFFFF) * 0.0031f
        for (y in 0 until h) {
            val v = y.toFloat() / (h - 1).coerceAtLeast(1)
            val cy = v - 0.5f
            for (x in 0 until w) {
                val u = x.toFloat() / (w - 1).coerceAtLeast(1)
                val cx = u - 0.5f
                val rr = hypot(cx, cy)
                val ang = atan2(cy, cx)
                val edgeBorder = (u < 0.09f || u > 0.91f || v < 0.09f || v > 0.91f)
                val innerBevel = !edgeBorder && (u < 0.14f || u > 0.86f || v < 0.14f || v > 0.86f)
                val ch = when {
                    "lotus" in low || "indian_temple" in low -> {
                        val petalWave = 0.24f + 0.10f * cos(ang * 12f)
                        val lotus = (1f - (rr / petalWave).coerceIn(0f, 1f)).let { it * it } * (0.65f + 0.35f * cos(ang * 12f))
                        val outerRing = if (rr in 0.28f..0.38f) 0.58f + 0.24f * cos(ang * 24f) else 0f
                        val pilaster = if (abs(cx) in 0.34f..0.44f && abs(cy) < 0.38f) 0.52f else 0f
                        val hv = when {
                            edgeBorder -> 0.78f
                            innerBevel -> 0.38f
                            else -> (0.16f + max(lotus * 0.85f, max(outerRing, pilaster))).coerceIn(0f, 1f)
                        }
                        val tint = 0.52f + hv * 0.58f
                        packRgb(126f * tint, 114f * tint, 102f * tint) to hv
                    }
                    "ellora" in low || "elephant" in low || "pilaster" in low -> {
                        val bay = (u * 3f) % 1f
                        val bx = bay - 0.5f
                        val isPilaster = abs(bx) > 0.36f
                        val archDist = hypot(bx, (v - 0.44f) * 1.15f)
                        val inNiche = abs(bx) < 0.30f && v in 0.26f..0.78f
                        val archRim = inNiche && archDist in 0.22f..0.30f
                        val motif = if (inNiche && !archRim) {
                            (1f - (hypot(bx * 1.1f, (v - 0.56f) * 1.4f) / 0.22f).coerceIn(0f, 1f)) * 0.76f
                        } else 0f
                        val cornice = v < 0.14f || v > 0.84f
                        val hv = when {
                            cornice -> 0.84f + 0.10f * cos(u * 24f * PI.toFloat())
                            isPilaster -> 0.72f + 0.12f * cos(v * 14f * PI.toFloat())
                            archRim -> 0.68f
                            else -> (0.14f + motif).coerceIn(0f, 1f)
                        }
                        val warm = 0.48f + hv * 0.60f
                        packRgb(138f * warm, 116f * warm, 96f * warm) to hv
                    }
                    "root" in low || "meghalaya" in low || "ficus" in low -> {
                        val catA = abs(v - (0.35f + 0.24f * (2f * u - 1f) * (2f * u - 1f)))
                        val catB = abs(v - (0.62f - 0.18f * (2f * u - 1f) * (2f * u - 1f)))
                        val diag = abs(sin((u * 6f + v * 3f) * PI.toFloat()))
                        val braid = max(
                            max(1f - (catA / 0.10f).coerceIn(0f, 1f), 1f - (catB / 0.08f).coerceIn(0f, 1f)),
                            0.72f * (1f - (diag / 0.28f).coerceIn(0f, 1f)),
                        )
                        val hv = (0.12f + braid * 0.84f + if (edgeBorder) 0.25f else 0f).coerceIn(0f, 1f)
                        val bark = braid.coerceIn(0f, 1f)
                        packRgb(48f + bark * 98f, 86f + bark * 28f, 44f + bark * 20f) to hv
                    }
                    "savanna" in low || "acacia" in low -> {
                        val sun = (1f - (hypot(cx, cy + 0.08f) / 0.26f).coerceIn(0f, 1f))
                        val canopy = if (cy < 0.06f && cy > -0.18f && abs(cx) < 0.36f) 0.72f else 0f
                        val trunk = if (abs(cx) < 0.045f && cy > -0.08f && cy < 0.34f) 0.68f else 0f
                        val kraalRing = if (rr in 0.36f..0.44f) 0.56f + 0.24f * sin(ang * 16f) else 0f
                        val hv = (0.12f + max(max(sun * 0.82f, kraalRing), max(canopy, trunk))).coerceIn(0f, 1f)
                        val gold = 0.54f + hv * 0.56f
                        packRgb(186f * gold, 134f * gold, 72f * gold) to hv
                    }
                    "gear" in low || "housing" in low || "diffusion" in low -> {
                        val tooth = 0.34f + 0.055f * (sin(ang * 12f) * 3f).coerceIn(-1f, 1f)
                        val gearBody = if (rr < tooth && rr > 0.14f) 0.78f else 0f
                        val bore = rr <= 0.14f
                        val rib = if (rr in 0.14f..0.34f && abs(sin(ang * 3f)) < 0.22f) 0.92f else 0f
                        val bolt = (0 until 6).any { k ->
                            val ba = k * (PI.toFloat() / 3f)
                            hypot(cx - cos(ba) * 0.26f, cy - sin(ba) * 0.26f) < 0.036f
                        }
                        val hv = when {
                            bore -> 0.08f
                            bolt -> 0.96f
                            else -> max(gearBody, rib).coerceAtLeast(0.10f)
                        }
                        val metal = 0.45f + hv * 0.62f
                        packRgb(152f * metal, 166f * metal, 178f * metal) to hv
                    }
                    else -> {
                        val radial = (0.5f + 0.5f * cos(rr * 18f + ph)) * (1f - (rr * 1.4f).coerceIn(0f, 1f))
                        val sym = 0.5f + 0.5f * cos(ang * 6f + ph) * sin(rr * 14f)
                        val hv = (0.14f + (0.60f * radial + 0.40f * sym) * 0.75f + if (edgeBorder) 0.24f else 0f).coerceIn(0f, 1f)
                        packRgb(110f + hv * 110f, 118f + hv * 88f, 128f + hv * 74f) to hv
                    }
                }
                albedo[y * w + x] = ch.first
                rawH[y * w + x] = ch.second
            }
        }
        return albedo to rawH
    }

    fun loadOrSynthesizeCompositeChannels(sourcePathOrPreset: String, targetRes: Int = 36): CompositeImageChannels {
        val res = targetRes.coerceIn(16, 128)
        val trimmed = sourcePathOrPreset.trim().ifBlank { "indian_temple_lotus_frieze" }
        val file = File(trimmed)
        val albedo: IntArray
        val rawHeight: FloatArray
        val title: String
        val decoded = if (file.isFile && file.canRead()) tryDecodeLocalImage(file, res) else null
        if (decoded != null) {
            albedo = decoded.first
            title = file.nameWithoutExtension.ifBlank { "imported_image" }
            rawHeight = FloatArray(res * res) { i ->
                val c = albedo[i]
                (0.299f * ((c ushr 16) and 0xFF) + 0.587f * ((c ushr 8) and 0xFF) + 0.114f * (c and 0xFF)) / 255f
            }
        } else {
            val syn = synthesizePlate(trimmed, res, res)
            albedo = syn.first
            rawHeight = syn.second
            title = BUILTIN_PRESETS.firstOrNull { it.first.equals(trimmed, ignoreCase = true) }?.first ?: slugify(trimmed)
        }

        val height01 = FloatArray(res * res)
        for (y in 0 until res) {
            for (x in 0 until res) {
                val cIdx = y * res + x
                val cVal = rawHeight[cIdx]
                var acc = cVal * 2.0f
                var wSum = 2.0f
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, res - 1)
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = (x + dx).coerceIn(0, res - 1)
                        val nv = rawHeight[ny * res + nx]
                        val diff = abs(nv - cVal)
                        val wt = if (diff < 0.22f) 1.0f - diff * 3.0f else 0.08f
                        acc += nv * wt
                        wSum += wt
                    }
                }
                height01[cIdx] = (acc / wSum).coerceIn(0f, 1f)
            }
        }

        val normalArgb = IntArray(res * res)
        val ao01 = FloatArray(res * res)
        val mask = IntArray(res * res)
        val strength = 3.2f
        for (y in 0 until res) {
            val ym = (y - 1).coerceAtLeast(0); val yp = (y + 1).coerceAtMost(res - 1)
            for (x in 0 until res) {
                val xm = (x - 1).coerceAtLeast(0); val xp = (x + 1).coerceAtMost(res - 1)
                val hL = height01[y * res + xm]; val hR = height01[y * res + xp]
                val hD = height01[ym * res + x]; val hU = height01[yp * res + x]
                val dx = (hL - hR) * strength
                val dy = (hD - hU) * strength
                val len = sqrt(dx * dx + dy * dy + 1f)
                val nx = dx / len; val ny = dy / len; val nz = 1f / len
                normalArgb[y * res + x] = packRgb((nx * 0.5f + 0.5f) * 255f, (ny * 0.5f + 0.5f) * 255f, (nz * 0.5f + 0.5f) * 255f)

                val hC = height01[y * res + x]
                val avgNbr = 0.25f * (hL + hR + hD + hU)
                ao01[y * res + x] = (0.76f + (hC - avgNbr) * 2.2f).coerceIn(0.32f, 1.0f)
                mask[y * res + x] = when {
                    hC >= 0.72f -> 3
                    hC >= 0.45f -> 2
                    hC >= 0.22f -> 1
                    else -> 0
                }
            }
        }
        return CompositeImageChannels(title, res, res, albedo, height01, normalArgb, ao01, mask)
    }

    fun buildCompositeEmbossedMesh(
        channels: CompositeImageChannels,
        layoutMode: CompositeEmbossLayoutMode,
        embossFrac: Float = 0.24f,
    ): WavefrontObjMesh {
        val ef = embossFrac.coerceIn(0.06f, 0.52f)
        return when (layoutMode) {
            CompositeEmbossLayoutMode.PLANAR_ARCHITECTURAL_FRIEZE -> buildWatertightSlabMesh(channels, ef, bilateral = false)
            CompositeEmbossLayoutMode.SOLID_DIFFUSION_BILATERAL_SHELL -> buildWatertightSlabMesh(channels, ef, bilateral = true)
            CompositeEmbossLayoutMode.CYLINDRICAL_COLUMN_CAPITAL -> buildWatertightColumnMesh(channels, ef)
        }
    }

    private fun buildWatertightSlabMesh(
        ch: CompositeImageChannels,
        embossFrac: Float,
        bilateral: Boolean,
    ): WavefrontObjMesh {
        val nx = min(ch.width, 28)
        val ny = min(ch.height, 28)
        val countPerSide = nx * ny
        val verts = FloatArray(countPerSide * 2 * 3)
        val halfT = if (bilateral) 0.08f else 0.14f

        for (y in 0 until ny) {
            val sy = ((y.toFloat() / (ny - 1).coerceAtLeast(1)) * (ch.height - 1)).roundToInt().coerceIn(0, ch.height - 1)
            val py = (y.toFloat() / (ny - 1).coerceAtLeast(1) - 0.5f) * 1.1f
            for (x in 0 until nx) {
                val sx = ((x.toFloat() / (nx - 1).coerceAtLeast(1)) * (ch.width - 1)).roundToInt().coerceIn(0, ch.width - 1)
                val px = (x.toFloat() / (nx - 1).coerceAtLeast(1) - 0.5f) * 1.1f
                val h = ch.height01[sy * ch.width + sx]
                val disp = if (bilateral) {
                    val infl = if (h > 0.08f) sqrt(h) else 0.04f
                    halfT + embossFrac * infl
                } else {
                    halfT + embossFrac * h
                }
                val fi = (y * nx + x) * 3
                verts[fi] = px; verts[fi + 1] = py; verts[fi + 2] = disp
                val bi = (countPerSide + y * nx + x) * 3
                verts[bi] = px; verts[bi + 1] = py; verts[bi + 2] = -if (bilateral) disp else halfT
            }
        }

        val triList = ArrayList<Int>(((nx - 1) * (ny - 1) * 4 + (nx + ny - 2) * 4) * 3)
        fun tri(a: Int, b: Int, c: Int) { triList.add(a); triList.add(b); triList.add(c) }
        fun fIdx(x: Int, y: Int): Int = y * nx + x
        fun bIdx(x: Int, y: Int): Int = countPerSide + y * nx + x

        for (y in 0 until ny - 1) {
            for (x in 0 until nx - 1) {
                val f00 = fIdx(x, y); val f10 = fIdx(x + 1, y); val f01 = fIdx(x, y + 1); val f11 = fIdx(x + 1, y + 1)
                tri(f00, f10, f11); tri(f00, f11, f01)
                val b00 = bIdx(x, y); val b10 = bIdx(x + 1, y); val b01 = bIdx(x, y + 1); val b11 = bIdx(x + 1, y + 1)
                tri(b00, b11, b10); tri(b00, b01, b11)
            }
        }
        // Stitched perimeter loops sharing exact grid boundary vertices -> 0 open boundary edges
        for (x in 0 until nx - 1) {
            tri(fIdx(x, 0), bIdx(x, 0), bIdx(x + 1, 0))
            tri(fIdx(x, 0), bIdx(x + 1, 0), fIdx(x + 1, 0))
            tri(fIdx(x, ny - 1), fIdx(x + 1, ny - 1), bIdx(x + 1, ny - 1))
            tri(fIdx(x, ny - 1), bIdx(x + 1, ny - 1), bIdx(x, ny - 1))
        }
        for (y in 0 until ny - 1) {
            tri(fIdx(0, y), fIdx(0, y + 1), bIdx(0, y + 1))
            tri(fIdx(0, y), bIdx(0, y + 1), bIdx(0, y))
            tri(fIdx(nx - 1, y), bIdx(nx - 1, y), bIdx(nx - 1, y + 1))
            tri(fIdx(nx - 1, y), bIdx(nx - 1, y + 1), fIdx(nx - 1, y + 1))
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(
            title = if (bilateral) "${ch.title}_solid_shell" else "${ch.title}_relief_frieze",
            verts = verts,
            tris = triList.toIntArray(),
            normalize = true,
        )
    }

    private fun buildWatertightColumnMesh(ch: CompositeImageChannels, embossFrac: Float): WavefrontObjMesh {
        val nTheta = 36
        val nY = 24
        val ringVerts = nTheta * nY
        val botCenter = ringVerts
        val topCenter = ringVerts + 1
        val verts = FloatArray((ringVerts + 2) * 3)
        val rBase = 0.36f
        val heightHalf = 0.68f

        for (yi in 0 until nY) {
            val v = yi.toFloat() / (nY - 1).coerceAtLeast(1)
            val sy = (v * (ch.height - 1)).roundToInt().coerceIn(0, ch.height - 1)
            val py = (v - 0.5f) * 2f * heightHalf
            for (ti in 0 until nTheta) {
                val u = ti.toFloat() / nTheta
                val sx = (u * (ch.width - 1)).roundToInt().coerceIn(0, ch.width - 1)
                val h = ch.height01[sy * ch.width + sx]
                val ang = u * (2.0 * PI).toFloat()
                val rad = rBase + embossFrac * 0.42f * h
                val idx = (yi * nTheta + ti) * 3
                verts[idx] = cos(ang) * rad
                verts[idx + 1] = py
                verts[idx + 2] = sin(ang) * rad
            }
        }
        verts[botCenter * 3] = 0f; verts[botCenter * 3 + 1] = -heightHalf; verts[botCenter * 3 + 2] = 0f
        verts[topCenter * 3] = 0f; verts[topCenter * 3 + 1] = heightHalf; verts[topCenter * 3 + 2] = 0f

        val triList = ArrayList<Int>((nTheta * (nY - 1) * 2 + nTheta * 2) * 3)
        fun tri(a: Int, b: Int, c: Int) { triList.add(a); triList.add(b); triList.add(c) }
        for (yi in 0 until nY - 1) {
            for (ti in 0 until nTheta) {
                val tNext = (ti + 1) % nTheta
                val a = yi * nTheta + ti; val b = yi * nTheta + tNext
                val c = (yi + 1) * nTheta + tNext; val d = (yi + 1) * nTheta + ti
                tri(a, c, b); tri(a, d, c)
            }
        }
        for (ti in 0 until nTheta) {
            val tNext = (ti + 1) % nTheta
            tri(botCenter, ti, tNext)
            tri(topCenter, (nY - 1) * nTheta + tNext, (nY - 1) * nTheta + ti)
        }
        return SenviaWavefrontObjIo.buildMeshFromRaw(
            title = "${ch.title}_carved_column",
            verts = verts,
            tris = triList.toIntArray(),
            normalize = true,
        )
    }

    private fun buildTextureDocument(ch: CompositeImageChannels, docSize: Int = 128): CadArtStudioDocument {
        val doc = CadArtStudioDocument(docSize)
        for (y in 0 until docSize) {
            val sy = (y.toFloat() / docSize * ch.height).toInt().coerceIn(0, ch.height - 1)
            for (x in 0 until docSize) {
                val sx = (x.toFloat() / docSize * ch.width).toInt().coerceIn(0, ch.width - 1)
                val si = sy * ch.width + sx
                val di = y * docSize + x
                val c = ch.albedoArgb[si]
                val ao = ch.cavityAo01[si]
                doc.layers[0][di] = packRgb(((c ushr 16) and 0xFF) * ao, ((c ushr 8) and 0xFF) * ao, (c and 0xFF) * ao)
                doc.layers[1][di] = ch.normalArgb[si]
                val hg = (ch.height01[si] * 255f).roundToInt().coerceIn(0, 255)
                doc.layers[2][di] = (0xFF shl 24) or (hg shl 16) or (hg shl 8) or hg
            }
        }
        return doc
    }

    fun processCompositeImageWorkflow(
        sourcePathOrPreset: String,
        layoutMode: CompositeEmbossLayoutMode = CompositeEmbossLayoutMode.PLANAR_ARCHITECTURAL_FRIEZE,
        materialId: String = "mat:basalt",
        envelopeMm: Float = 420f,
        embossMm: Float = 42f,
        explode01: Float = 0.08f,
        context: Context? = null,
        applyToGrove: Boolean = false,
    ): CompositeEngineeringResult {
        val ch = loadOrSynthesizeCompositeChannels(sourcePathOrPreset, targetRes = 36)
        val embossFrac = (embossMm / envelopeMm.coerceAtLeast(80f)).coerceIn(0.08f, 0.45f)
        val cadMesh = buildCompositeEmbossedMesh(ch, layoutMode, embossFrac)
        val paintDoc = buildTextureDocument(ch, docSize = 128)

        val slug = slugify("${ch.title}_${layoutMode.id}")
        var outObj: File? = null
        var outMtl: File? = null
        var outAlb: File? = null
        var outNrm: File? = null
        if (context != null) {
            runCatching {
                val dir = File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD/CompositeModeling").apply { mkdirs() }
                outAlb = File(dir, "${slug}_albedo.png")
                outNrm = File(dir, "${slug}_normal.png")
                outMtl = File(dir, "${slug}.mtl")
                outObj = File(dir, "${slug}.obj")
                val albBmp = Bitmap.createBitmap(paintDoc.layers[0], 128, 128, Bitmap.Config.ARGB_8888)
                FileOutputStream(outAlb!!).use { albBmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
                albBmp.recycle()
                val nrmBmp = Bitmap.createBitmap(paintDoc.layers[1], 128, 128, Bitmap.Config.ARGB_8888)
                FileOutputStream(outNrm!!).use { nrmBmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
                nrmBmp.recycle()
                outMtl!!.writeText(
                    "newmtl composite_surface\nKd 0.85 0.85 0.85\nKs 0.25 0.25 0.25\nmap_Kd ${outAlb!!.name}\nmap_Bump ${outNrm!!.name}\n",
                    StandardCharsets.UTF_8,
                )
                outObj!!.writeText(
                    "mtllib ${outMtl!!.name}\nusemtl composite_surface\n" + SenviaWavefrontObjIo.exportToWavefrontObjString(cadMesh),
                    StandardCharsets.UTF_8,
                )
            }
        }

        val matSafe = if (materialId.startsWith("mat:")) materialId else "mat:basalt"
        val brief = SenviaCabGenerativeAssemblyDesigner.CabDesignBrief(
            ideaTitle = "Composite_${ch.title}",
            archetypeId = "composite_emboss_${layoutMode.id}",
            problemStatement = "Composite image-derived ${layoutMode.label} from '$sourcePathOrPreset' decomposed into substrate, frame, watertight relief facade, and crest dowels.",
            movingParts = false,
            hasElectronics = false,
            sealedOrOptical = true,
            includeAssemblyJig = false,
            envelopeMm = envelopeMm.coerceIn(100f, 12000f),
            targetLoadN = 90f,
            sketchComplexity = 3,
        )
        val specs = listOf(
            SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                "CMP-01", "Backing_Substrate", "Composite > Base", "Load-bearing datum plate",
                matSafe, "Slab Mill / Waterjet Datum", "M6 anchor pattern",
                Triple(0f, 0f, -0.32f), Triple(0f, 0f, -0.58f), Triple(0.95f, 0.95f, 0.08f),
                { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) },
            ),
            SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                "CMP-02", "Datum_Frame_Pilaster", "Composite > Frame", "Protective border trim rail",
                if (matSafe == "mat:6061") "mat:c360" else "mat:limestone", "Profiled Trim Bar", "±0.2 mm slip fit",
                Triple(0f, -0.68f, 0f), Triple(0f, -0.82f, 0f), Triple(1.04f, 0.09f, 0.24f),
                { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CUBE) },
            ),
            SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                "CMP-03", "Embossed_Relief_Facade", "Composite > Relief", "Watertight composite-image mesh",
                matSafe, "5-Axis CNC / Bas-Relief Carving", "Zero open boundary edges",
                Triple(0f, 0.02f, 0.06f), Triple(0f, 0.04f, 0.34f), Triple(0.84f, 0.84f, 0.56f),
                { cadMesh },
            ),
            SenviaCabGenerativeAssemblyDesigner.CabAssemblyComponentSpec(
                "CMP-04", "Alignment_Dowel_Pair", "Composite > Fasteners", "High-relief register bosses & dowels",
                "mat:c360", "Turned Brass Dowel", "H7/g6 pin register",
                Triple(0f, 0.68f, 0f), Triple(0f, 0.86f, 0f), Triple(0.24f, 0.09f, 0.14f),
                { SenviaWavefrontObjIo.buildStandardPrimitive(CadStandardPrimitive.CYLINDER) },
            ),
        )
        val cabAsm = SenviaCabGenerativeAssemblyDesigner.synthesizeAssembly(
            brief = brief,
            explode01 = explode01,
            customSpecs = specs,
            context = context,
        )
        if (applyToGrove && context != null) {
            runCatching {
                SenviaGroveObjStudioBridge.lastCompiledAsset = cabAsm.cab01Audit.compiledAsset
            }
        }
        val summary = buildString {
            appendLine("🖼 Composite Image Modeling: ${ch.title} (${layoutMode.label})")
            appendLine("  • Channels: ${ch.width}×${ch.height} Albedo + Bilateral Height + Sobel Normal + Cavity AO + 4-Band Mask")
            appendLine("  • CAD Mesh: ${cadMesh.triangleCount} tris | Open Edges: ${cabAsm.cab01Audit.openBoundaryEdges} | Watertight: ${cabAsm.cab01Audit.watertight}")
            appendLine("  • CAB Assembly: ${cabAsm.hierarchyLevel.code} | ${cabAsm.components.size} parts | CAB-01=${cabAsm.cab01Audit.cab01Passed} | Mass=${String.format(Locale.US, "%.3f kg", cabAsm.estimatedTotalMassKg)}")
            if (outObj != null) appendLine("  • Exported: ${outObj!!.name}, ${outMtl?.name}, ${outAlb?.name}, ${outNrm?.name}")
        }.trim()
        return CompositeEngineeringResult(
            channels = ch,
            layoutMode = layoutMode,
            cadMesh = cadMesh,
            cabAssembly = cabAsm,
            paintDoc = paintDoc,
            exportedObjFile = outObj,
            exportedMtlFile = outMtl,
            exportedAlbedoPng = outAlb,
            exportedNormalPng = outNrm,
            summaryMd = summary,
        ).also { lastResult = it }
    }

    private fun discoverLocalImages(context: Context): List<File> {
        val dirs = listOf(
            File(AndroidWorkspaceStorage(context).sharedRoot(), "CAD"),
            File(AndroidWorkspaceStorage(context).sharedRoot(), "Downloads"),
            File("/sdcard/Download"),
            File("/sdcard/Pictures"),
        )
        val out = ArrayList<File>()
        for (d in dirs) {
            if (!d.isDirectory) continue
            d.listFiles { f -> f.isFile && f.extension.lowercase(Locale.US) in setOf("png", "jpg", "jpeg", "webp", "bmp", "ppm") }
                ?.take(8)?.let { out.addAll(it) }
        }
        return out
    }

    private class CompositePreviewView(ctx: Context) : View(ctx) {
        var channels: CompositeImageChannels? = null
            set(value) { field = value; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE4F9FA.toInt(); textSize = 22f }
        private val dst = Rect()

        override fun onDraw(canvas: Canvas) {
            val ch = channels ?: return
            val w = width; val h = height
            if (w < 8 || h < 8) return
            val tw = w / 4
            val cw = ch.width; val chH = ch.height
            val maskPalette = intArrayOf(0xFF1F2937.toInt(), 0xFF0E7490.toInt(), 0xFFD97706.toInt(), 0xFFFDE047.toInt())
            val labels = arrayOf("Albedo", "Height", "Normal", "Mask")
            for (tile in 0..3) {
                val px = IntArray(cw * chH)
                for (i in px.indices) {
                    px[i] = when (tile) {
                        0 -> ch.albedoArgb[i]
                        1 -> (ch.height01[i] * 255f).roundToInt().coerceIn(0, 255).let { (0xFF shl 24) or (it shl 16) or (it shl 8) or it }
                        2 -> ch.normalArgb[i]
                        else -> maskPalette[ch.regionMask[i].coerceIn(0, 3)]
                    }
                }
                val bmp = Bitmap.createBitmap(px, cw, chH, Bitmap.Config.ARGB_8888)
                dst.set(tile * tw + 2, 2, (tile + 1) * tw - 2, h - 2)
                canvas.drawBitmap(bmp, null, dst, paint)
                bmp.recycle()
                canvas.drawText(labels[tile], tile * tw + 8f, h - 10f, labelPaint)
            }
        }
    }

    fun showCompositeModelingDialog(
        activity: Activity,
        tf: Typeface,
        onBuilt: (CompositeEngineeringResult, Bitmap?) -> Unit,
    ) {
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val localImgs = discoverLocalImages(activity)
        val sourceLabels = ArrayList<String>().apply {
            BUILTIN_PRESETS.forEach { add("Preset: ${it.second}") }
            localImgs.forEach { add("File: ${it.name}") }
        }
        val sourceValues = ArrayList<String>().apply {
            BUILTIN_PRESETS.forEach { add(it.first) }
            localImgs.forEach { add(it.absolutePath) }
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * d).roundToInt(), (10 * d).roundToInt(), (14 * d).roundToInt(), (10 * d).roundToInt())
            setBackgroundColor(0xFF041016.toInt())
        }
        fun lbl(s: String, col: Int = SenviaUiChrome.ACCENT_GOLD) = TextView(activity).apply {
            text = s; typeface = tf; textSize = 10.5f; setTextColor(col)
            setPadding(0, (6 * d).roundToInt(), 0, (2 * d).roundToInt())
        }

        val preview = CompositePreviewView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (88 * d).roundToInt())
        }
        val srcSpin = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, sourceLabels)
        }
        val customInput = EditText(activity).apply {
            hint = "Optional local image path or prompt theme..."
            typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.TEXT_ICE); setHintTextColor(0xFF56767B.toInt())
        }
        val layoutSpin = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, CompositeEmbossLayoutMode.values().map { it.label })
        }
        val matSpin = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, MATERIAL_CHOICES.map { it.second })
        }
        val embossSeek = SeekBar(activity).apply { max = 35; progress = 18 }
        val statusTv = TextView(activity).apply {
            typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(0, (6 * d).roundToInt(), 0, (4 * d).roundToInt())
        }

        fun refreshPreview() {
            val pick = customInput.text.toString().trim().ifBlank { sourceValues.getOrElse(srcSpin.selectedItemPosition) { "indian_temple_lotus_frieze" } }
            preview.channels = loadOrSynthesizeCompositeChannels(pick, targetRes = 36)
        }
        srcSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) = refreshPreview()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        root.addView(lbl("SOLID DIFFUSION / CGI / IMAGE → TEXTURES + CAD + CAB"))
        root.addView(preview)
        root.addView(lbl("Source Preset or Local Image"))
        root.addView(srcSpin)
        root.addView(customInput)
        root.addView(lbl("Emboss / Mesh Layout"))
        root.addView(layoutSpin)
        root.addView(lbl("Engineering Material"))
        root.addView(matSpin)
        root.addView(lbl("Relief Emboss Depth"))
        root.addView(embossSeek)
        root.addView(statusTv)

        val dlg = AlertDialog.Builder(activity)
            .setTitle("🖼 Composite Image Modeling")
            .setView(ScrollView(activity).apply { addView(root) })
            .setPositiveButton("⚡ Build Textures + CAD + CAB", null)
            .setNeutralButton("Preview Prompt") { _, _ -> refreshPreview() }
            .setNegativeButton("Close", null)
            .create()
        dlg.show()
        refreshPreview()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val pick = customInput.text.toString().trim().ifBlank { sourceValues.getOrElse(srcSpin.selectedItemPosition) { "indian_temple_lotus_frieze" } }
            val layout = CompositeEmbossLayoutMode.values().getOrElse(layoutSpin.selectedItemPosition) { CompositeEmbossLayoutMode.PLANAR_ARCHITECTURAL_FRIEZE }
            val matId = MATERIAL_CHOICES.getOrElse(matSpin.selectedItemPosition) { MATERIAL_CHOICES.first() }.first
            val embMm = (16f + embossSeek.progress * 2f)
            val res = processCompositeImageWorkflow(
                sourcePathOrPreset = pick,
                layoutMode = layout,
                materialId = matId,
                envelopeMm = 480f,
                embossMm = embMm,
                explode01 = 0.06f,
                context = activity,
                applyToGrove = true,
            )
            statusTv.text = res.summaryMd
            val albBmp = Bitmap.createBitmap(res.paintDoc.layers[0], 128, 128, Bitmap.Config.ARGB_8888)
            onBuilt(res, albBmp)
            Toast.makeText(activity, "Built ${res.cadMesh.triangleCount} tris • CAB-01=${res.cabAssembly.cab01Audit.cab01Passed}", Toast.LENGTH_SHORT).show()
            dlg.dismiss()
        }
    }
}
