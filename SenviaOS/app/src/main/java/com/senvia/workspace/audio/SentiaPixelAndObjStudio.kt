package com.senvia.workspace.audio

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.crypto.Ark64UniversalFilePickerDialog
import com.senvia.workspace.shell.SenviaHomeObjectTileHandler
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Allocation-free 64x32 Pixel-Art & 2x4 Unicode Braille Renderer shared by:
 *  - Home Cognitive Core Situational Mind & User State tiles
 *  - Audio / Sentia Live Pixel Renderer Console
 *  - Photo-to-Pixel-Art & Photo-to-3D-.OBJ preview studio
 */
object SentiaPixelRenderer {
    enum class PixelPalette(val label: String) {
        FULL_RGB("Full RGB"),
        CANOPY_CYAN("Canopy Cyan"),
        AMBER_CRT("Amber CRT"),
        MATRIX_PHOSPHOR("Matrix Green");

        fun next(): PixelPalette = values()[(ordinal + 1) % values().size]
    }

    @Volatile var activePalette: PixelPalette = PixelPalette.FULL_RGB
    @Volatile var scanlinesEnabled: Boolean = true

    fun mapColorToPalette(argb: Int, palette: PixelPalette = activePalette): Int {
        if (palette == PixelPalette.FULL_RGB) return argb
        val a = argb and 0xFF000000.toInt()
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val luma = (0.299f * r + 0.587f * g + 0.114f * b).roundToInt().coerceIn(0, 255)
        val q = ((luma / 32) * 36).coerceIn(0, 255)
        return when (palette) {
            PixelPalette.CANOPY_CYAN -> a or ((q / 5) shl 16) or (((q * 9) / 10) shl 8) or q
            PixelPalette.AMBER_CRT -> a or (q shl 16) or (((q * 7) / 10) shl 8) or (q / 7)
            PixelPalette.MATRIX_PHOSPHOR -> a or ((q / 6) shl 16) or (q shl 8) or ((q * 3) / 10)
            PixelPalette.FULL_RGB -> argb
        }
    }

    fun applyPaletteToBuffer(src: IntArray, dst: IntArray, palette: PixelPalette = activePalette) {
        val n = min(src.size, dst.size)
        if (palette == PixelPalette.FULL_RGB) {
            System.arraycopy(src, 0, dst, 0, n)
            return
        }
        for (i in 0 until n) {
            dst[i] = mapColorToPalette(src[i], palette)
        }
    }

    fun drawScanlines(canvas: Canvas, dstRect: RectF, rowCount: Int, scanPaint: Paint) {
        if (!scanlinesEnabled || rowCount <= 0 || dstRect.height() < 16f) return
        val stepY = dstRect.height() / rowCount.toFloat()
        if (stepY < 2.0f) return
        scanPaint.color = 0x30000000
        scanPaint.strokeWidth = max(1f, stepY * 0.22f)
        var y = dstRect.top + stepY * 0.85f
        while (y < dstRect.bottom) {
            canvas.drawLine(dstRect.left, y, dstRect.right, y, scanPaint)
            y += stepY
        }
    }

    fun exportPixelsToBraille(pixels: IntArray, w: Int, h: Int, lumaThreshold: Int = 138): Array<String> {
        val cols = (w / 2).coerceAtLeast(1)
        val rows = (h / 4).coerceAtLeast(1)
        fun lit(x: Int, y: Int): Boolean {
            if (x !in 0 until w || y !in 0 until h) return false
            val px = pixels[y * w + x]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            return (r + g + b) > lumaThreshold
        }
        return Array(rows) { r ->
            val chars = CharArray(cols)
            val y0 = r * 4
            for (c in 0 until cols) {
                val x0 = c * 2
                var mask = 0
                if (lit(x0, y0)) mask = mask or 0x01
                if (lit(x0, y0 + 1)) mask = mask or 0x02
                if (lit(x0, y0 + 2)) mask = mask or 0x04
                if (lit(x0 + 1, y0)) mask = mask or 0x08
                if (lit(x0 + 1, y0 + 1)) mask = mask or 0x10
                if (lit(x0 + 1, y0 + 2)) mask = mask or 0x20
                if (lit(x0, y0 + 3)) mask = mask or 0x40
                if (lit(x0 + 1, y0 + 3)) mask = mask or 0x80
                chars[c] = (0x2800 + mask).toChar()
            }
            String(chars)
        }
    }

    /**
     * Converts any 2D photo Bitmap into a crisp 64x32 pixel-art framebuffer using
     * optional Floyd-Steinberg error-diffusion dithering and the selected phosphor palette.
     */
    fun quantizeBitmapToPixelArt64x32(
        src: Bitmap,
        palette: PixelPalette = activePalette,
        dither: Boolean = true,
    ): IntArray {
        val w = 64
        val h = 32
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        val raw = IntArray(w * h)
        scaled.getPixels(raw, 0, w, 0, 0, w, h)
        if (scaled !== src) runCatching { scaled.recycle() }

        val rBuf = FloatArray(w * h)
        val gBuf = FloatArray(w * h)
        val bBuf = FloatArray(w * h)
        for (i in raw.indices) {
            rBuf[i] = ((raw[i] ushr 16) and 0xFF).toFloat()
            gBuf[i] = ((raw[i] ushr 8) and 0xFF).toFloat()
            bBuf[i] = (raw[i] and 0xFF).toFloat()
        }

        val out = IntArray(w * h)
        val levels = 6f // 6 levels per channel = clean retro pixel quantization
        val scale = 255f / (levels - 1f)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val oldR = rBuf[idx].coerceIn(0f, 255f)
                val oldG = gBuf[idx].coerceIn(0f, 255f)
                val oldB = bBuf[idx].coerceIn(0f, 255f)
                val newR = (Math.round(oldR / scale) * scale).coerceIn(0f, 255f)
                val newG = (Math.round(oldG / scale) * scale).coerceIn(0f, 255f)
                val newB = (Math.round(oldB / scale) * scale).coerceIn(0f, 255f)
                val qArgb = (0xFF shl 24) or
                    (newR.roundToInt() shl 16) or
                    (newG.roundToInt() shl 8) or
                    newB.roundToInt()
                out[idx] = mapColorToPalette(qArgb, palette)

                if (dither) {
                    val errR = oldR - newR
                    val errG = oldG - newG
                    val errB = oldB - newB
                    if (x + 1 < w) {
                        val n = idx + 1
                        rBuf[n] += errR * (7f / 16f); gBuf[n] += errG * (7f / 16f); bBuf[n] += errB * (7f / 16f)
                    }
                    if (y + 1 < h) {
                        if (x > 0) {
                            val n = idx + w - 1
                            rBuf[n] += errR * (3f / 16f); gBuf[n] += errG * (3f / 16f); bBuf[n] += errB * (3f / 16f)
                        }
                        val nDown = idx + w
                        rBuf[nDown] += errR * (5f / 16f); gBuf[nDown] += errG * (5f / 16f); bBuf[nDown] += errB * (5f / 16f)
                        if (x + 1 < w) {
                            val n = idx + w + 1
                            rBuf[n] += errR * (1f / 16f); gBuf[n] += errG * (1f / 16f); bBuf[n] += errB * (1f / 16f)
                        }
                    }
                }
            }
        }
        return out
    }
}

/**
 * Watertight 2D Photo -> 3D Wavefront .OBJ Relief & Silhouette Solid Mesh Generator.
 * Produces closed manifold geometry (front sculpted surface, Sobel edge-enhanced relief,
 * optional mirrored or flat backplate, stitched side walls, and computed vertex normals)
 * compatible with Senvia CAD Studio, Physics Compiler, CNC/3D Print tools, and Sentia Concepts.
 */
object SentiaPhotoToObjEngine {
    data class PhotoObjOptions(
        val gridRes: Int = 36,
        val depthScale: Float = 0.46f,
        val baseThickness: Float = 0.09f,
        val invertDepth: Boolean = false,
        val silhouetteCutoff: Float = 0.0f, // 0.0 = full plaque, 0.12..0.45 = background color cutout
        val sobelEdgeBoost: Float = 0.18f,
        val mirrorBackRelief: Boolean = false,
    )

    data class PhotoObjBuildResult(
        val file: File,
        val vertexCount: Int,
        val faceCount: Int,
        val previewPixels64x32: IntArray,
    )

    fun decodeBoundedBitmap(file: File, maxDim: Int = 512): Bitmap? {
        if (!file.isFile || file.length() <= 16L) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { this.inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return@runCatching null
            var sample = 1
            while (max(rawW / sample, rawH / sample) > maxDim * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { this.inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    fun buildReliefObj(
        outFile: File,
        bmp: Bitmap,
        slug: String,
        options: PhotoObjOptions = PhotoObjOptions(),
    ): PhotoObjBuildResult? {
        return runCatching {
            val gW = options.gridRes.coerceIn(14, 64)
            val aspect = (bmp.height.toFloat() / bmp.width.coerceAtLeast(1).toFloat()).coerceIn(0.45f, 1.85f)
            val gH = (gW * aspect).roundToInt().coerceIn(14, 64)
            val scaled = Bitmap.createScaledBitmap(bmp, gW, gH, true)
            val pixels = IntArray(gW * gH)
            scaled.getPixels(pixels, 0, gW, 0, 0, gW, gH)
            if (scaled !== bmp) runCatching { scaled.recycle() }

            // Estimate border background RGB for optional silhouette foreground extraction
            var bgR = 0f; var bgG = 0f; var bgB = 0f; var bgCnt = 0
            for (x in 0 until gW) {
                for (y in intArrayOf(0, gH - 1)) {
                    val px = pixels[y * gW + x]
                    bgR += (px ushr 16) and 0xFF; bgG += (px ushr 8) and 0xFF; bgB += px and 0xFF; bgCnt++
                }
            }
            for (y in 1 until gH - 1) {
                for (x in intArrayOf(0, gW - 1)) {
                    val px = pixels[y * gW + x]
                    bgR += (px ushr 16) and 0xFF; bgG += (px ushr 8) and 0xFF; bgB += px and 0xFF; bgCnt++
                }
            }
            val invBg = 1f / max(1, bgCnt).toFloat()
            bgR *= invBg; bgG *= invBg; bgB *= invBg

            // Compute normalized luminance + foreground mask
            val luma = FloatArray(gW * gH)
            val activeMask = BooleanArray(gW * gH) { true }
            val cut = options.silhouetteCutoff.coerceIn(0f, 0.75f)
            for (i in pixels.indices) {
                val px = pixels[i]
                val a = (px ushr 24) and 0xFF
                val r = ((px ushr 16) and 0xFF).toFloat()
                val g = ((px ushr 8) and 0xFF).toFloat()
                val b = (px and 0xFF).toFloat()
                var l = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                if (options.invertDepth) l = 1f - l
                luma[i] = l.coerceIn(0f, 1f)
                if (a < 28) {
                    activeMask[i] = false
                } else if (cut > 0.01f) {
                    val dist = sqrt(((r - bgR) * (r - bgR) + (g - bgG) * (g - bgG) + (b - bgB) * (b - bgB)) / (3f * 255f * 255f))
                    activeMask[i] = dist >= cut
                }
            }

            // Ensure silhouette mode never yields an empty mesh
            val activeCount = activeMask.count { it }
            if (activeCount < (gW * gH) / 20) {
                activeMask.fill(true)
            }

            // Sobel gradient relief enhancement + gentle 3x3 smoothing so mesh facets stay crisp
            val heightZ = FloatArray(gW * gH)
            val dScale = options.depthScale.coerceIn(0.08f, 1.40f)
            val baseT = options.baseThickness.coerceIn(0.03f, 0.40f)
            val edgeBoost = options.sobelEdgeBoost.coerceIn(0f, 0.50f)
            fun lumAt(x: Int, y: Int): Float = luma[y.coerceIn(0, gH - 1) * gW + x.coerceIn(0, gW - 1)]
            for (y in 0 until gH) {
                for (x in 0 until gW) {
                    val idx = y * gW + x
                    val smoothL = (
                        lumAt(x, y) * 4f +
                            lumAt(x - 1, y) + lumAt(x + 1, y) + lumAt(x, y - 1) + lumAt(x, y + 1)
                        ) / 8f
                    val gx = -lumAt(x - 1, y - 1) + lumAt(x + 1, y - 1) -
                        2f * lumAt(x - 1, y) + 2f * lumAt(x + 1, y) -
                        lumAt(x - 1, y + 1) + lumAt(x + 1, y + 1)
                    val gy = -lumAt(x - 1, y - 1) - 2f * lumAt(x, y - 1) - lumAt(x + 1, y - 1) +
                        lumAt(x - 1, y + 1) + 2f * lumAt(x, y + 1) + lumAt(x + 1, y + 1)
                    val grad = min(1f, sqrt(gx * gx + gy * gy) * 0.35f)
                    val z = baseT + (smoothL + grad * edgeBoost).coerceIn(0f, 1.25f) * dScale
                    heightZ[idx] = if (activeMask[idx]) z else baseT * 0.35f
                }
            }

            val halfW = 1.0f
            val halfH = aspect.coerceIn(0.55f, 1.45f)
            val frontCount = gW * gH
            val sb = StringBuilder(frontCount * 96)
            val safeSlug = slug.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "photo_relief" }
            sb.append("# SenviaOS Photo-to-OBJ Solid Relief Mesh: ").append(safeSlug).append('\n')
            sb.append("# Grid=").append(gW).append('x').append(gH)
                .append(" Depth=").append(String.format(Locale.US, "%.2f", dScale))
                .append(" MirrorBack=").append(options.mirrorBackRelief).append('\n')
            sb.append("o ").append(safeSlug).append('\n')
            sb.append("g ").append(safeSlug).append("_solid\n")

            // Front vertices (1 .. frontCount)
            for (y in 0 until gH) {
                val ny = halfH - (y.toFloat() / (gH - 1).toFloat()) * (2f * halfH)
                for (x in 0 until gW) {
                    val nx = -halfW + (x.toFloat() / (gW - 1).toFloat()) * (2f * halfW)
                    val nz = heightZ[y * gW + x]
                    sb.append(String.format(Locale.US, "v %.4f %.4f %.4f\n", nx, ny, nz))
                }
            }
            // Back vertices (frontCount + 1 .. 2 * frontCount)
            for (y in 0 until gH) {
                val ny = halfH - (y.toFloat() / (gH - 1).toFloat()) * (2f * halfH)
                for (x in 0 until gW) {
                    val nx = -halfW + (x.toFloat() / (gW - 1).toFloat()) * (2f * halfW)
                    val bz = if (options.mirrorBackRelief) -heightZ[y * gW + x] else -baseT * 0.5f
                    sb.append(String.format(Locale.US, "v %.4f %.4f %.4f\n", nx, ny, bz))
                }
            }

            // Smooth front vertex normals (1 .. frontCount)
            val stepX = (2f * halfW) / (gW - 1).toFloat()
            val stepY = (2f * halfH) / (gH - 1).toFloat()
            for (y in 0 until gH) {
                for (x in 0 until gW) {
                    val zL = heightZ[y * gW + max(0, x - 1)]
                    val zR = heightZ[y * gW + min(gW - 1, x + 1)]
                    val zU = heightZ[max(0, y - 1) * gW + x]
                    val zD = heightZ[min(gH - 1, y + 1) * gW + x]
                    val dzdx = (zR - zL) / (2f * stepX)
                    val dzdy = (zU - zD) / (2f * stepY)
                    val nx = -dzdx
                    val ny = -dzdy
                    val nz = 1f
                    val invL = 1f / sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                    sb.append(String.format(Locale.US, "vn %.4f %.4f %.4f\n", nx * invL, ny * invL, nz * invL))
                }
            }
            val backNormalIdx = frontCount + 1
            sb.append("vn 0.0000 0.0000 -1.0000\n")

            var faceCount = 0
            val cellActive = BooleanArray((gW - 1) * (gH - 1))
            for (y in 0 until gH - 1) {
                for (x in 0 until gW - 1) {
                    val i0 = y * gW + x
                    val i1 = i0 + 1
                    val i2 = i0 + gW
                    val i3 = i2 + 1
                    val keep = activeMask[i0] || activeMask[i1] || activeMask[i2] || activeMask[i3]
                    cellActive[y * (gW - 1) + x] = keep
                    if (!keep) continue

                    val f0 = i0 + 1; val f1 = i1 + 1; val f2 = i2 + 1; val f3 = i3 + 1
                    sb.append("f $f0//$f0 $f2//$f2 $f1//$f1\n")
                    sb.append("f $f1//$f1 $f2//$f2 $f3//$f3\n")

                    val b0 = frontCount + f0; val b1 = frontCount + f1
                    val b2 = frontCount + f2; val b3 = frontCount + f3
                    sb.append("f $b0//$backNormalIdx $b1//$backNormalIdx $b2//$backNormalIdx\n")
                    sb.append("f $b1//$backNormalIdx $b3//$backNormalIdx $b2//$backNormalIdx\n")
                    faceCount += 4
                }
            }

            // Stitch watertight side walls around every active cell boundary (both outer edges & silhouette edges!)
            fun emitWall(fa: Int, fb: Int) {
                val ba = frontCount + fa
                val bb = frontCount + fb
                sb.append("f $fa $ba $fb\n")
                sb.append("f $fb $ba $bb\n")
                faceCount += 2
            }
            val cw = gW - 1
            val ch = gH - 1
            for (y in 0 until ch) {
                for (x in 0 until cw) {
                    if (!cellActive[y * cw + x]) continue
                    val f0 = y * gW + x + 1
                    val f1 = f0 + 1
                    val f2 = f0 + gW
                    val f3 = f2 + 1
                    if (y == 0 || !cellActive[(y - 1) * cw + x]) emitWall(f0, f1)
                    if (y == ch - 1 || !cellActive[(y + 1) * cw + x]) emitWall(f3, f2)
                    if (x == 0 || !cellActive[y * cw + (x - 1)]) emitWall(f2, f0)
                    if (x == cw - 1 || !cellActive[y * cw + (x + 1)]) emitWall(f1, f3)
                }
            }

            outFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            FileOutputStream(outFile, false).use { fos ->
                fos.write(sb.toString().toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }

            val preview = SentiaPixelRenderer.quantizeBitmapToPixelArt64x32(bmp, SentiaPixelRenderer.activePalette, dither = true)
            PhotoObjBuildResult(
                file = outFile,
                vertexCount = frontCount * 2,
                faceCount = faceCount,
                previewPixels64x32 = preview,
            )
        }.getOrNull()
    }

    /**
     * Interactive Photo -> 64x32 Pixel Art Preview & Watertight 3D .OBJ Builder Dialog.
     * Usable from CAD Studio (`📂 File & Bridge`) and Audio Studio (`Sentia Mind & Pixel Renderer`).
     */
    fun showPhotoToObjDialog(
        activity: Activity,
        initialSearchDir: File? = null,
        onObjGenerated: ((PhotoObjBuildResult) -> Unit)? = null,
    ) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val startDir = initialSearchDir?.takeIf { it.isDirectory }
            ?: File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera").takeIf { it.isDirectory }
            ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES).takeIf { it.isDirectory }
            ?: Environment.getExternalStorageDirectory()

        var selectedImageFile: File? = null
        var selectedBitmap: Bitmap? = null
        var previewPixels = IntArray(64 * 32) { 0xFF0B141B.toInt() }
        var previewBraille = false
        var gridRes = 36
        var depthScale = 0.46f
        var silhouetteCutoff = 0.0f
        var invertDepth = false
        var mirrorBack = false

        val root = ScrollView(activity)
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (14f * d).roundToInt()
            setPadding(p, p, p, p)
            setBackgroundColor(SenviaUiChrome.BG_DEEP)
        }
        root.addView(col)

        col.addView(TextView(activity).apply {
            text = "PHOTO → PIXEL RENDERER & WATERTIGHT 3D .OBJ"
            typeface = tf; textSize = 12f
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(0, 0, 0, (4 * d).roundToInt())
        })

        val statusTv = TextView(activity).apply {
            text = "Pick any .jpg / .png / .webp photo to preview in 64x32 Pixel Art and extrude a solid 3D .OBJ mesh."
            typeface = tf; textSize = 10.2f
            setTextColor(SenviaUiChrome.MUTED_SLATE)
            setPadding(0, 0, 0, (6 * d).roundToInt())
        }
        col.addView(statusTv)

        val previewView = object : View(activity) {
            private val bmp = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
            private val srcR = Rect(0, 0, 64, 32)
            private val dstR = RectF()
            private val pxPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false; isDither = false }
            private val scanPaint = Paint()
            private val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER; color = 0xFF80D8FF.toInt()
            }

            override fun onDraw(canvas: Canvas) {
                canvas.drawColor(0xFF071117.toInt())
                dstR.set(4f * d, 4f * d, width - 4f * d, height - 4f * d)
                if (!previewBraille) {
                    bmp.setPixels(previewPixels, 0, 64, 0, 0, 64, 32)
                    canvas.drawBitmap(bmp, srcR, dstR, pxPaint)
                    SentiaPixelRenderer.drawScanlines(canvas, dstR, 32, scanPaint)
                } else {
                    val lines = SentiaPixelRenderer.exportPixelsToBraille(previewPixels, 64, 32)
                    val rowH = dstR.height() / lines.size.toFloat()
                    txtPaint.textSize = (rowH * 0.88f).coerceIn(7f * d, 13f * d)
                    for (i in lines.indices) {
                        canvas.drawText(lines[i], width * 0.5f, dstR.top + (i + 0.85f) * rowH, txtPaint)
                    }
                }
            }
        }.apply {
            background = SenviaUiChrome.roundedPanel(0xFF071117.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f * d, 2)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (132 * d).roundToInt()).apply {
                bottomMargin = (8 * d).roundToInt()
            }
            setOnClickListener {
                previewBraille = !previewBraille
                invalidate()
            }
        }
        col.addView(previewView)

        val slugInput = EditText(activity).apply {
            this.typeface = tf; this.textSize = 11.4f
            this.hint = "Mesh name / Sentia concept slug (e.g. workshop_totem)"
            this.setText("photo_relief")
            this.setTextColor(SenviaUiChrome.TEXT_ICE)
            this.setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            this.background = SenviaUiChrome.roundedPanel(0xFF0B1C23.toInt(), SenviaUiChrome.BORDER_TEAL, 8f * d, 1)
            this.setPadding((10 * d).roundToInt(), (7 * d).roundToInt(), (10 * d).roundToInt(), (7 * d).roundToInt())
            this.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        col.addView(slugInput)

        fun refreshPreview() {
            val b = selectedBitmap ?: return
            previewPixels = SentiaPixelRenderer.quantizeBitmapToPixelArt64x32(b, SentiaPixelRenderer.activePalette, dither = true)
            previewView.invalidate()
        }

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * d).roundToInt()
            }
        }
        fun smallBtn(lbl: String, stroke: Int, fn: () -> Unit): Button = Button(activity).apply {
            text = lbl; typeface = tf; textSize = 10f; isAllCaps = false
            minHeight = 0; minimumHeight = 0
            setPadding((8 * d).roundToInt(), (7 * d).roundToInt(), (8 * d).roundToInt(), (7 * d).roundToInt())
            setTextColor(SenviaUiChrome.TEXT_ICE)
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), stroke, 9f * d, 1)
            setOnClickListener { fn() }
        }
        btnRow.addView(smallBtn("📷 Pick Photo…", SenviaUiChrome.PRIMARY_CYAN) {
            Ark64UniversalFilePickerDialog.showDirectoryBrowser(
                activity,
                false,
                "Select Photo (.jpg / .png / .webp)",
                startDir,
                onPicked = { picked ->
                    val low = picked.name.lowercase(Locale.US)
                    if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp") || low.endsWith(".bmp")) {
                        val bmp = decodeBoundedBitmap(picked, 512)
                        if (bmp != null) {
                            selectedBitmap?.let { old -> if (old !== bmp) runCatching { old.recycle() } }
                            selectedImageFile = picked
                            selectedBitmap = bmp
                            val cleanSlug = picked.nameWithoutExtension.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(28)
                            if (cleanSlug.isNotBlank()) slugInput.setText(cleanSlug)
                            statusTv.text = "Loaded ${picked.name} (${bmp.width}x${bmp.height}) — tap preview for Pixel/Braille"
                            refreshPreview()
                        } else {
                            Toast.makeText(activity, "Could not decode image: ${picked.name}", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(activity, "Please choose a .jpg, .png, or .webp image", Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (5 * d).roundToInt() }
        })
        lateinit var palBtn: Button
        palBtn = smallBtn("🎨 ${SentiaPixelRenderer.activePalette.label}", SenviaUiChrome.ACCENT_GOLD) {
            SentiaPixelRenderer.activePalette = SentiaPixelRenderer.activePalette.next()
            palBtn.text = "🎨 ${SentiaPixelRenderer.activePalette.label}"
            refreshPreview()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnRow.addView(palBtn)
        col.addView(btnRow)

        val resLbl = TextView(activity).apply {
            typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Mesh Grid Resolution: ${gridRes}x$gridRes"
        }
        col.addView(resLbl)
        col.addView(SeekBar(activity).apply {
            max = 46 // 18 .. 64
            progress = (gridRes - 18).coerceIn(0, 46)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    gridRes = 18 + p
                    resLbl.text = "Mesh Grid Resolution: ${gridRes}x$gridRes"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })

        val depLbl = TextView(activity).apply {
            typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.TEXT_ICE)
            text = String.format(Locale.US, "Relief Extrusion Depth: %.2f m", depthScale)
        }
        col.addView(depLbl)
        col.addView(SeekBar(activity).apply {
            max = 100
            progress = ((depthScale - 0.10f) * 100f).roundToInt().coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    depthScale = 0.10f + p / 100f
                    depLbl.text = String.format(Locale.US, "Relief Extrusion Depth: %.2f m", depthScale)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })

        val silLbl = TextView(activity).apply {
            typeface = tf; textSize = 10f; setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Background Silhouette Cutout: OFF (Full Plaque)"
        }
        col.addView(silLbl)
        col.addView(SeekBar(activity).apply {
            max = 55
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    silhouetteCutoff = p / 100f
                    silLbl.text = if (p == 0) "Background Silhouette Cutout: OFF (Full Plaque)" else "Background Silhouette Cutout: $p% Threshold"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })

        val modeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (4 * d).roundToInt()
            }
        }
        lateinit var invBtn: Button
        invBtn = smallBtn("Invert Depth: OFF", SenviaUiChrome.BORDER_TEAL) {
            invertDepth = !invertDepth
            invBtn.text = if (invertDepth) "Invert Depth: ON" else "Invert Depth: OFF"
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (5 * d).roundToInt() }
        }
        lateinit var mirBtn: Button
        mirBtn = smallBtn("Backplate: Flat", SenviaUiChrome.BORDER_TEAL) {
            mirrorBack = !mirrorBack
            mirBtn.text = if (mirrorBack) "Backplate: Dual 3D" else "Backplate: Flat"
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        modeRow.addView(invBtn)
        modeRow.addView(mirBtn)
        col.addView(modeRow)

        AlertDialog.Builder(activity)
            .setView(root)
            .setPositiveButton("Build Solid .OBJ") { _, _ ->
                val bmp = selectedBitmap
                if (bmp == null) {
                    Toast.makeText(activity, "Pick a photo first!", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val slug = slugInput.text?.toString()?.trim()?.replace(Regex("[^a-zA-Z0-9_\\-]"), "_")?.ifBlank { "photo_relief" } ?: "photo_relief"
                val cadDir = File(AndroidWorkspaceStorage(activity).sharedRoot(), "CAD").apply { this.mkdirs() }
                val cadOut = File(cadDir, "$slug.obj")
                val opts = PhotoObjOptions(
                    gridRes = gridRes,
                    depthScale = depthScale,
                    invertDepth = invertDepth,
                    silhouetteCutoff = silhouetteCutoff,
                    mirrorBackRelief = mirrorBack,
                )
                val res = buildReliefObj(cadOut, bmp, slug, opts)
                if (res != null) {
                    // Also mirror into Sentia visual models directory & register in SenviaWorldObjectRegistry
                    val sentiaModelFile = File(activity.filesDir, "Sentia/visual_models/$slug.obj")
                    runCatching {
                        sentiaModelFile.parentFile?.mkdirs()
                        cadOut.copyTo(sentiaModelFile, overwrite = true)
                        EngineEarMidiEngine.getOrInitSentiaBridge(activity.filesDir)
                            .bindConceptToVisualModel(slug, "vis.grove.$slug")
                        com.senvia.workspace.grove.SenviaWorldObjectRegistry.registerPhotoObjModel(
                            file = cadOut,
                            widthM = 0.60f,
                            heightM = 0.60f,
                            depthM = depthScale,
                            vertexCount = res.vertexCount,
                            faceCount = res.faceCount,
                        )
                    }
                    Toast.makeText(
                        activity,
                        "Built ${cadOut.name} (${res.vertexCount} verts, ${res.faceCount} tris) in CAD/ & Sentia!",
                        Toast.LENGTH_LONG,
                    ).show()
                    onObjGenerated?.invoke(res)
                } else {
                    Toast.makeText(activity, "Failed to generate 3D .OBJ from ${selectedImageFile?.name ?: "photo"}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }
}

/**
 * Interactive Sentia Situational Mind, User State Model & 64x32 Pixel Renderer Panel
 * embedded inside `SenviaAudioActivity` (and synchronized live with Home Cognitive Core).
 */
class SentiaMindAndPixelRendererPanel(
    context: Context,
    private val onOpenCadWithObj: ((File) -> Unit)? = null,
) : LinearLayout(context) {

    private val tf = SenviaPreferences.activeTypeface(context)
    private val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private lateinit var mindSlot: LinearLayout
    private lateinit var userSlot: LinearLayout
    private lateinit var telemetryTv: TextView
    private lateinit var palBtn: Button
    private lateinit var scanBtn: Button
    private lateinit var homeMindBtn: Button
    private lateinit var homeUserBtn: Button
    private val telemetryTicker = object : Runnable {
        override fun run() {
            tickTelemetryIfVisible()
        }
    }

    private fun tickTelemetryIfVisible() {
        val selfView: View = this
        if (selfView.isAttachedToWindow && selfView.windowVisibility == View.VISIBLE) {
            SentiaMindSharedBus.tickPassiveHomeRefresh(enableSystemVisualizer = false)
            SentiaMindSharedBus.tickUserStateRefresh(EngineEarMidiEngine.seqPlaying || EngineEarMidiEngine.avGenerativeArpPlaying)
            refreshTelemetryText()
            selfView.postDelayed(telemetryTicker, 350L)
        }
    }

    init {
        orientation = VERTICAL
        setPadding(0, (2 * d).roundToInt(), 0, (2 * d).roundToInt())

        telemetryTv = TextView(context).apply {
            typeface = tf; textSize = 9.8f
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            setPadding((2 * d).roundToInt(), 0, (2 * d).roundToInt(), (5 * d).roundToInt())
        }
        addView(telemetryTv)

        val tileStack = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        mindSlot = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (4 * d).roundToInt()
            }
        }
        userSlot = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        SentiaMindSharedBus.mountIntoHomeContainer(mindSlot, heightDp = 128, refreshMs = 240L, enableSystemAudio = false)
        SentiaMindSharedBus.mountUserStateIntoHomeContainer(userSlot, heightDp = 128, refreshMs = 260L)
        tileStack.addView(mindSlot)
        tileStack.addView(userSlot)
        addView(tileStack)

        fun pill(label: String, stroke: Int, fill: Int = 0xFF0E252B.toInt(), fn: () -> Unit): Button =
            Button(context).apply {
                text = label; typeface = tf; textSize = 9.4f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; isSingleLine = true; maxLines = 1
                setPadding((8 * d).roundToInt(), (6 * d).roundToInt(), (8 * d).roundToInt(), (6 * d).roundToInt())
                setTextColor(SenviaUiChrome.TEXT_ICE)
                background = SenviaUiChrome.roundedPanel(fill, stroke, 9f * d, 1)
                setOnClickListener { fn() }
            }

        // Quick User State Simulator / Activity Strip (Auto, Music, Video, Driving, Sleeping, Focus)
        val userStateScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * d).roundToInt()
            }
        }
        val userStateStrip = LinearLayout(context).apply { orientation = HORIZONTAL }
        val quickStates = listOf(
            "⚡ Auto" to null,
            "🎵 Music" to SentiaUserStateModel.OccupationState.LISTENING_MUSIC,
            "🎬 Video" to SentiaUserStateModel.OccupationState.WATCHING_VIDEO,
            "🚗 Driving" to SentiaUserStateModel.OccupationState.DRIVING,
            "🌙 Sleeping" to SentiaUserStateModel.OccupationState.SLEEPING,
            "💻 Focus" to SentiaUserStateModel.OccupationState.DEEP_FOCUS,
            "🔧 Hands-On" to SentiaUserStateModel.OccupationState.HANDS_OCCUPIED,
            "🗣 Dialogue" to SentiaUserStateModel.OccupationState.IN_CONVERSATION,
        )
        for ((lbl, st) in quickStates) {
            userStateStrip.addView(
                pill(lbl, st?.accentArgb ?: 0xFF34D399.toInt()) {
                    SentiaMindSharedBus.userState.setManualStateOverride(st)
                    SentiaMindSharedBus.notifyEngineFrameUpdated()
                    userSlot.invalidate()
                    refreshTelemetryText()
                }.apply {
                    layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = (4 * d).roundToInt()
                    }
                },
            )
        }
        userStateScroll.addView(userStateStrip)
        addView(userStateScroll)

        val ctrlRow1 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (5 * d).roundToInt()
            }
        }
        palBtn = pill("🎨 ${SentiaPixelRenderer.activePalette.label}", SenviaUiChrome.PRIMARY_CYAN) {
            SentiaPixelRenderer.activePalette = SentiaPixelRenderer.activePalette.next()
            palBtn.text = "🎨 ${SentiaPixelRenderer.activePalette.label}"
            SentiaMindSharedBus.notifyEngineFrameUpdated()
            mindSlot.invalidate(); userSlot.invalidate()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
        }
        scanBtn = pill(if (SentiaPixelRenderer.scanlinesEnabled) "▦ CRT: ON" else "▦ CRT: OFF", SenviaUiChrome.BORDER_TEAL) {
            SentiaPixelRenderer.scanlinesEnabled = !SentiaPixelRenderer.scanlinesEnabled
            scanBtn.text = if (SentiaPixelRenderer.scanlinesEnabled) "▦ CRT: ON" else "▦ CRT: OFF"
            mindSlot.invalidate(); userSlot.invalidate()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply { rightMargin = (4 * d).roundToInt() }
        }
        val photoObjBtn = pill("📷 Photo → 3D .OBJ", SenviaUiChrome.ACCENT_GOLD, 0xFF231B0B.toInt()) {
            val act = context as? Activity
            if (act != null) {
                SentiaPhotoToObjEngine.showPhotoToObjDialog(act) { res ->
                    onOpenCadWithObj?.invoke(res.file)
                }
            }
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f)
        }
        ctrlRow1.addView(palBtn)
        ctrlRow1.addView(scanBtn)
        ctrlRow1.addView(photoObjBtn)
        addView(ctrlRow1)

        val ctrlRow2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (5 * d).roundToInt()
            }
        }
        fun syncHomeBtns() {
            val mOn = SenviaHomeObjectTileHandler.isObjectVisible(context, SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND)
            val uOn = SenviaHomeObjectTileHandler.isObjectVisible(context, SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE)
            homeMindBtn.text = if (mOn) "Home Mind Tile: ON ✓" else "Home Mind Tile: OFF"
            homeUserBtn.text = if (uOn) "Home User State: ON ✓" else "Home User State: OFF"
        }
        homeMindBtn = pill("Home Mind Tile", 0xFF22C55E.toInt()) {
            val cur = SenviaHomeObjectTileHandler.isObjectVisible(context, SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND)
            SenviaHomeObjectTileHandler.setObjectVisible(context, SenviaHomeObjectTileHandler.OBJ_SENTIA_MIND, !cur)
            syncHomeBtns()
            EngineEarActiveBus.notifyChanged()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (4 * d).roundToInt() }
        }
        homeUserBtn = pill("Home User State", 0xFF22C55E.toInt()) {
            val cur = SenviaHomeObjectTileHandler.isObjectVisible(context, SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE)
            SenviaHomeObjectTileHandler.setObjectVisible(context, SenviaHomeObjectTileHandler.OBJ_SENTIA_USER_STATE, !cur)
            syncHomeBtns()
            EngineEarActiveBus.notifyChanged()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        syncHomeBtns()
        ctrlRow2.addView(homeMindBtn)
        ctrlRow2.addView(homeUserBtn)
        addView(ctrlRow2)

        // Scalable 3D/4D Pixels / Bayer Braille / Solid ASCII Viewport (drag to orbit, zoom slider, height scale!)
        val asciiBox = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = View.VISIBLE
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (6 * d).roundToInt()
            }
        }
        val sizeStepsDp = intArrayOf(180, 250, 340)
        var sizeIdx = 1
        val asciiViewport = SentiaAsciiSpatialViewportView(context).apply {
            background = SenviaUiChrome.roundedPanel(0xFF050F14.toInt(), SenviaUiChrome.PRIMARY_CYAN, 9f * d, 1)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (sizeStepsDp[sizeIdx] * d).roundToInt()).apply {
                bottomMargin = (5 * d).roundToInt()
            }
        }
        asciiBox.addView(asciiViewport)

        val asciiCtrlRow1 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (4 * d).roundToInt()
            }
        }
        var objIdx = 0
        val objList = listOf("icosahedron", "cube", "tesseract", "teacup", "torus", "sphere", "pyramid", "wave")
        lateinit var asciiObjBtn: Button
        asciiObjBtn = pill("🧊 Icosahedron", SenviaUiChrome.PRIMARY_CYAN) {
            objIdx = (objIdx + 1) % objList.size
            val nextObj = objList[objIdx]
            asciiViewport.scene = asciiViewport.scene.copy(objectKind = nextObj)
            asciiObjBtn.text = "🧊 ${nextObj.uppercase(Locale.US)}"
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = (3 * d).roundToInt() }
        }
        lateinit var asciiSurfBtn: Button
        asciiSurfBtn = pill("🖥 Pixels", SenviaUiChrome.ACCENT_GOLD) {
            val nextSurf = asciiViewport.scene.surfaceKind().next()
            asciiViewport.scene = asciiViewport.scene.copy(renderMode = nextSurf.name.lowercase(Locale.US))
            asciiSurfBtn.text = "🖥 ${nextSurf.label}"
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { rightMargin = (3 * d).roundToInt() }
        }
        lateinit var asciiShadeBtn: Button
        asciiShadeBtn = pill("Shaded", SenviaUiChrome.BORDER_TEAL) {
            val nextShade = !asciiViewport.scene.surfaceShading
            asciiViewport.scene = asciiViewport.scene.copy(surfaceShading = nextShade)
            asciiShadeBtn.text = if (nextShade) "Shaded" else "Wire"
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f).apply { rightMargin = (3 * d).roundToInt() }
        }
        lateinit var asciiColorBtn: Button
        asciiColorBtn = pill("Color", SenviaUiChrome.PRIMARY_CYAN) {
            val nextCol = !asciiViewport.scene.color
            asciiViewport.scene = asciiViewport.scene.copy(color = nextCol)
            asciiColorBtn.text = if (nextCol) "Color" else "Mono"
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.68f)
        }
        asciiCtrlRow1.addView(asciiObjBtn)
        asciiCtrlRow1.addView(asciiSurfBtn)
        asciiCtrlRow1.addView(asciiShadeBtn)
        asciiCtrlRow1.addView(asciiColorBtn)
        asciiBox.addView(asciiCtrlRow1)

        val asciiCtrlRow2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (4 * d).roundToInt()
            }
        }
        lateinit var sizeBtn: Button
        sizeBtn = pill("⤢ Size: Med", SenviaUiChrome.ACCENT_GOLD) {
            sizeIdx = (sizeIdx + 1) % sizeStepsDp.size
            val labels = arrayOf("Compact", "Med", "XL")
            sizeBtn.text = "⤢ Size: ${labels[sizeIdx]}"
            val lp = asciiViewport.layoutParams
            lp.height = (sizeStepsDp[sizeIdx] * d).roundToInt()
            asciiViewport.layoutParams = lp
            asciiViewport.requestLayout()
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (3 * d).roundToInt() }
        }
        lateinit var cullBtn: Button
        cullBtn = pill("Cull: ON", SenviaUiChrome.BORDER_TEAL) {
            val nextC = !asciiViewport.scene.backFaceCull
            asciiViewport.scene = asciiViewport.scene.copy(backFaceCull = nextC)
            cullBtn.text = if (nextC) "Cull: ON" else "Cull: OFF"
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f).apply { rightMargin = (3 * d).roundToInt() }
        }
        lateinit var asciiPlayBtn: Button
        asciiPlayBtn = pill("⏸ 15fps", 0xFF34D399.toInt()) {
            asciiViewport.playing = !asciiViewport.playing
            asciiPlayBtn.text = if (asciiViewport.playing) "⏸ 15fps" else "▶ Play"
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
        }
        asciiCtrlRow2.addView(sizeBtn)
        asciiCtrlRow2.addView(cullBtn)
        asciiCtrlRow2.addView(asciiPlayBtn)
        asciiBox.addView(asciiCtrlRow2)

        val zoomLbl = TextView(context).apply {
            typeface = tf; textSize = 9.0f; setTextColor(SenviaUiChrome.MUTED_SLATE)
            text = "Zoom / Distance (drag canvas to orbit yaw & pitch): 3.1"
        }
        asciiBox.addView(zoomLbl)
        asciiBox.addView(SeekBar(context).apply {
            max = 50 // distance 1.6 .. 6.6
            progress = 15
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val dist = 1.6f + p * 0.1f
                    asciiViewport.scene = asciiViewport.scene.copy(cameraDistance = dist)
                    zoomLbl.text = String.format(Locale.US, "Zoom / Distance (drag canvas to orbit): %.1f", dist)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        })

        val ctrlRow3 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        lateinit var asciiToggleBtn: Button
        asciiToggleBtn = pill("🧊 3D/4D: ON", SenviaUiChrome.PRIMARY_CYAN, 0xFF0A242E.toInt()) {
            val show = asciiBox.visibility != View.VISIBLE
            asciiBox.visibility = if (show) View.VISIBLE else View.GONE
            asciiToggleBtn.text = if (show) "🧊 3D/4D: ON" else "🧊 3D/4D"
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = (3 * d).roundToInt() }
        }
        val inspectObjBtn = pill("🍵 Objects", 0xFF34D399.toInt(), 0xFF0B251F.toInt()) {
            val act = context as? Activity
            if (act != null) {
                com.senvia.workspace.grove.SenviaWorldObjectRegistry.showObjectInspectorDialog(act)
            }
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f).apply { rightMargin = (3 * d).roundToInt() }
        }
        val quadBtn = pill("🌿 0·1·φ·π", SenviaUiChrome.ACCENT_GOLD, 0xFF211A0A.toInt()) {
            val act = context as? Activity
            if (act != null) {
                com.senvia.workspace.grove.SenviaQuadriviumService.showQuadriviumGrowthLabDialog(act) { objFile ->
                    onOpenCadWithObj?.invoke(objFile)
                }
            }
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f).apply { rightMargin = (3 * d).roundToInt() }
        }
        val conceptsBtn = pill("🧠 DB", SenviaUiChrome.BORDER_TEAL, 0xFF0E252B.toInt()) {
            val act = context as? Activity
            if (act != null) {
                showSentiaConceptsInspectorDialog(act)
            }
        }.apply {
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f)
        }
        ctrlRow3.addView(asciiToggleBtn)
        ctrlRow3.addView(inspectObjBtn)
        ctrlRow3.addView(quadBtn)
        ctrlRow3.addView(conceptsBtn)
        addView(ctrlRow3)
        addView(asciiBox)
        refreshTelemetryText()
    }

    private fun showSentiaConceptsInspectorDialog(activity: Activity) {
        val bridge = EngineEarMidiEngine.getOrInitSentiaBridge(activity.filesDir)
        val concepts = bridge.getConceptsSnapshot()
        val exemplars = bridge.getExemplarsSnapshot()
        val sb = StringBuilder()
        sb.append("Sentia Cross-Modal SQLite WAL Catalog\n")
        sb.append("Concepts (${concepts.size}) • Audio Exemplars (${exemplars.size})\n\n")
        for (c in concepts) {
            val tag = if (c.isNegativeVeto) "[VETO]" else "[CONCEPT]"
            sb.append("• ").append(c.title).append(" ").append(tag)
                .append("\n  id=").append(c.conceptId)
                .append(" | visual=").append(c.visualUri)
                .append(" | exemplars=").append(c.exemplarCount).append("\n")
        }
        AlertDialog.Builder(activity)
            .setTitle("🧠 Sentia Cognitive Core Concepts")
            .setMessage(sb.toString().trim())
            .setNeutralButton("+ New Concept") { _, _ ->
                val created = bridge.createNewConceptModel()
                Toast.makeText(activity, "Created concept: ${created.title}", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun refreshTelemetryText() {
        val m = SentiaMindSharedBus.mind
        val u = SentiaMindSharedBus.userState
        telemetryTv.text = "MIND: ${m.thoughtSummary} [${m.spoofVerdict.name}] • USER: ${u.statusCaption}"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        SentiaMindSharedBus.attachMotionTelemetry(context)
        removeCallbacks(telemetryTicker)
        post(telemetryTicker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(telemetryTicker)
        super.onDetachedFromWindow()
    }
}
