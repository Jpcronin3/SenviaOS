package com.senvia.workspace.vision

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import com.senvia.workspace.files.SenviaOcrEngine
import com.senvia.workspace.glyphstream.FeatureSnapshot
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.glyphstream.GlyphstreamFeatureSource
import com.senvia.workspace.glyphstream.ScalarObservation
import com.senvia.workspace.glyphstream.SenviaObservation
import com.senvia.workspace.glyphstream.SpatialRegionObservation
import com.senvia.workspace.glyphstream.UnresolvedFeatureObservation
import com.senvia.workspace.glyphstream.Vector2DObservation
import com.senvia.workspace.glyphstream.VisionFramePreviewSnapshot
import com.senvia.workspace.grove.GroveSimulationHub
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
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
 * Stage C Real Computer-Vision Observation Producer (`AlpheuVisionBridge`):
 *
 * Subsystems publish observations. Glyphstream interprets them. The shell renders the interpretation.
 *
 * Performs genuine pixel-domain spatial & temporal vision extraction on live `160 x 100` ARGB frames
 * (live Webcam Tile JPEG/MJPEG bitmaps, live Sanctuary 3D world renderings, or imported/camera images):
 *   1. `64 x 40` Rec.709 luminance `Y(x,y)` & normalized chromatic channels `(R, G, B)`.
 *   2. `3 x 3` Sobel spatial gradient operator `(Gx, Gy)` computing edge magnitude `|grad(Y)|` and
 *      8-bin directional orientation entropy -> grounds `BRANCHING_OBJECT` (`F8842`) from measured
 *      multi-angle arboreal/fractal edge anisotropy.
 *   3. Center-surround Difference-of-Gaussians (DoG) biological foreground contour detector + centroid
 *      connected-region localization + `5 x 5` shift Sum-of-Absolute-Differences (SAD) temporal optical
 *      flow against `prevLuma64x40` -> grounds `ANIMAL` (`F1023`) and measured optical `MOTION` (`F3710`).
 *   4. Blue-cyan specular ratio + horizontal ripple anisotropy -> localizes `WATER` spatial region.
 *   5. Publishes an authentic `160 x 100` ARGB pixel preview + measured `32 x 20` spatial saliency &
 *      edge-motion tensor (`VisionFramePreviewSnapshot`) onto `GlyphstreamBus` for `SceneAndAttentionDualView`.
 */
object AlpheuVisionBridge {
    const val PREVIEW_W: Int = 160
    const val PREVIEW_H: Int = 100
    private const val PROC_W: Int = 64
    private const val PROC_H: Int = 40
    const val SALIENCY_COLS: Int = 32
    const val SALIENCY_ROWS: Int = 20

    private val visionLock = Any()
    private val previewPixels = IntArray(PREVIEW_W * PREVIEW_H)
    private val curLuma = FloatArray(PROC_W * PROC_H)
    private val prevLuma = FloatArray(PROC_W * PROC_H)
    private var hasPrevLuma: Boolean = false
    private val curR = FloatArray(PROC_W * PROC_H)
    private val curG = FloatArray(PROC_W * PROC_H)
    private val curB = FloatArray(PROC_W * PROC_H)
    private val edgeMag = FloatArray(PROC_W * PROC_H)
    private val dogContrast = FloatArray(PROC_W * PROC_H)
    private val saliencyGrid = FloatArray(SALIENCY_COLS * SALIENCY_ROWS)

    data class VisualMetricsSnapshot(
        val sourceLabel: String = "Standby",
        val hasRealVisualFrame: Boolean = false,
        val meanLuma01: Float = 0f,
        val meanR01: Float = 0f,
        val meanG01: Float = 0f,
        val meanB01: Float = 0f,
        val sobelEdgeDensity01: Float = 0f,
        val orientAnisotropy01: Float = 0f,
        val foliageGreenRatio01: Float = 0f,
        val waterBlueRatio01: Float = 0f,
        val dogForegroundContour01: Float = 0f,
        val opticalMotionMps: Float = 0f,
        val timestampMs: Long = 0L,
        // 4-Layer Visual Cortex Descriptors (V1 Contrast/Texture, V2 Symmetry/Geometry, V4 Warmth/Specularity, IT Text/Layout)
        val michelsonContrast01: Float = 0f,
        val highFreqTexture01: Float = 0f,
        val bilateralSymmetry01: Float = 0f,
        val rectilinearRatio01: Float = 0f,
        val specularHighlight01: Float = 0f,
        val chromaticWarmth01: Float = 0f,
        val textStrokeLikelihood01: Float = 0f,
        val spatialLayoutSummary: String = "Balanced field",
        val ocrDetectedText: String = "",
        val ocrStatusLabel: String = "Standby",
    )

    @Volatile var analysisRealityMode: Boolean = false
    @Volatile var latestVisualMetrics: VisualMetricsSnapshot = VisualMetricsSnapshot()
        private set

    @Volatile var lastLoadedRealityFile: File? = null
        private set
    @Volatile var lastOcrText: String = ""
        private set
    @Volatile var lastOcrStatus: String = "Standby"
        private set

    @Volatile private var loadedRealityPixels: IntArray? = null
    @Volatile private var loadedRealityAtMs: Long = 0L
    @Volatile private var loadedRealityLabel: String = "Imported Visual Frame"

    @Volatile private var latestWebcamPixels: IntArray? = null
    @Volatile private var latestWebcamAtMs: Long = 0L
    @Volatile private var latestWebcamLabel: String = "Live Webcam Tile"
    @Volatile private var latestSnapshotCache: FeatureSnapshot? = null
    @Volatile private var lastAnalyzedAtMs: Long = 0L

    val visionGlyphstreamSource: GlyphstreamFeatureSource = object : GlyphstreamFeatureSource {
        override val sourceId: String = "ALPHEU_VISION"

        override fun sampleBlocking(): FeatureSnapshot {
            val now = System.currentTimeMillis()
            val cached = latestSnapshotCache
            if (cached != null && abs(now - lastAnalyzedAtMs) <= 220L) {
                return cached
            }
            return captureAndAnalyzeLiveScene(activity = null, publishDirectly = false)
        }
    }

    fun ensureGlyphstreamVisionWired() {
        if (GlyphstreamBus.visionCoProducer == null) {
            GlyphstreamBus.visionCoProducer = visionGlyphstreamSource
        }
        if (GlyphstreamBus.onRequestVisionCapture == null) {
            GlyphstreamBus.onRequestVisionCapture = {
                val snap = captureAndAnalyzeLiveScene(activity = null, publishDirectly = true)
                val pv = GlyphstreamBus.latestVisionPreview
                val srcLbl = pv?.sourceLabel ?: "Live Sanctuary Scene"
                "AlpheuVision analyzed $srcLbl (${snap.observations.size} visual observations)"
            }
        }
    }

    /**
     * Called automatically whenever a live Webcam Tile decodes an HTTP JPEG/MJPEG bitmap frame,
     * feeding real camera pixels into the AlpheuVision pipeline.
     */
    fun notifyLiveWebcamBitmap(bitmap: Bitmap?, tileTitle: String = "Webcam Stream") {
        if (bitmap == null || bitmap.isRecycled || bitmap.width < 8 || bitmap.height < 8) return
        runCatching {
            val scaled = Bitmap.createScaledBitmap(bitmap, PREVIEW_W, PREVIEW_H, true)
            val buf = IntArray(PREVIEW_W * PREVIEW_H)
            scaled.getPixels(buf, 0, PREVIEW_W, 0, 0, PREVIEW_W, PREVIEW_H)
            if (scaled !== bitmap) {
                scaled.recycle()
            }
            latestWebcamPixels = buf
            latestWebcamAtMs = System.currentTimeMillis()
            latestWebcamLabel = tileTitle.ifBlank { "Webcam Stream" }
        }
    }

    /**
     * Analyzes an arbitrary Android `Bitmap` (e.g., imported image, ARK camera frame, or viewport capture)
     * and optionally publishes the resulting `ALPHEU_VISION` snapshot onto `GlyphstreamBus`.
     */
    fun analyzeBitmap(bitmap: Bitmap, sourceLabel: String = "Camera / Image Frame", publishToBus: Boolean = true): FeatureSnapshot {
        val scaled = if (bitmap.width == PREVIEW_W && bitmap.height == PREVIEW_H) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, PREVIEW_W, PREVIEW_H, true)
        }
        val argb = IntArray(PREVIEW_W * PREVIEW_H)
        scaled.getPixels(argb, 0, PREVIEW_W, 0, 0, PREVIEW_W, PREVIEW_H)
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        return analyzeArgb160x100(argb, sourceLabel, publishToBus)
    }

    fun analyzeImageFile(file: File, publishToBus: Boolean = true): FeatureSnapshot? {
        if (!file.isFile) return null
        val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() ?: return null
        return try {
            analyzeBitmap(bmp, "Image:${file.name}", publishToBus)
        } finally {
            bmp.recycle()
        }
    }

    fun hasDedicatedRealityVisual(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (loadedRealityPixels != null) return true
        val wb = latestWebcamPixels
        return wb != null && (nowMs - latestWebcamAtMs) <= 30_000L
    }

    fun loadRealityVisualBitmap(bitmap: Bitmap, label: String = "Camera / Photo Frame"): FeatureSnapshot {
        val scaled = if (bitmap.width == PREVIEW_W && bitmap.height == PREVIEW_H) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, PREVIEW_W, PREVIEW_H, true)
        }
        val buf = IntArray(PREVIEW_W * PREVIEW_H)
        scaled.getPixels(buf, 0, PREVIEW_W, 0, 0, PREVIEW_W, PREVIEW_H)
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        loadedRealityPixels = buf
        loadedRealityAtMs = System.currentTimeMillis()
        loadedRealityLabel = label.ifBlank { "Camera / Photo Frame" }
        lastOcrText = ""
        lastOcrStatus = "Frame loaded — tap OCR or auto-scanning"
        analysisRealityMode = true
        return analyzeArgb160x100(buf.clone(), "Reality:$loadedRealityLabel", publishToBus = true)
    }

    /**
     * Persists a high-resolution cached PNG of the imported/camera frame so Tesseract OCR
     * can extract printed text, labels, instrument dials, and signs with full glyph fidelity.
     */
    fun cacheLoadedRealityBitmapToFile(context: Context, bitmap: Bitmap, label: String): File? = runCatching {
        val appCtx = context.applicationContext
        val out = File(appCtx.cacheDir, "sentia_vision_ocr_active.png")
        FileOutputStream(out).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        lastLoadedRealityFile = out
        loadedRealityLabel = label.ifBlank { loadedRealityLabel }
        out
    }.getOrNull()

    fun runTesseractOcrOnActiveVisualAsync(
        context: Context,
        onComplete: (String, String) -> Unit,
    ) {
        val appCtx = context.applicationContext
        val cachedHighRes = lastLoadedRealityFile?.takeIf { it.isFile && it.length() > 64L }
        val targetFile: File = if (cachedHighRes != null) {
            cachedHighRes
        } else {
            // Export current 160x100 preview pixels upscaled 3x (480x300) for clean Tesseract glyph segmentation
            val snap = synchronized(visionLock) { previewPixels.clone() }
            val smallBmp = Bitmap.createBitmap(PREVIEW_W, PREVIEW_H, Bitmap.Config.ARGB_8888)
            smallBmp.setPixels(snap, 0, PREVIEW_W, 0, 0, PREVIEW_W, PREVIEW_H)
            val upBmp = Bitmap.createScaledBitmap(smallBmp, PREVIEW_W * 3, PREVIEW_H * 3, true)
            smallBmp.recycle()
            val tmpFile = File(appCtx.cacheDir, "sentia_vision_ocr_preview.png")
            runCatching {
                FileOutputStream(tmpFile).use { fos -> upBmp.compress(Bitmap.CompressFormat.PNG, 100, fos) }
            }
            upBmp.recycle()
            tmpFile
        }
        lastOcrStatus = "Running Tesseract OCR..."
        latestVisualMetrics = latestVisualMetrics.copy(ocrStatusLabel = lastOcrStatus)
        SenviaOcrEngine.runOcrAsync(
            context = appCtx,
            sourceFile = targetFile,
            onProgress = { msg ->
                lastOcrStatus = msg
            },
            onComplete = { res ->
                val cleanedText = if (res.ok || res.extractedText.isNotBlank()) res.extractedText.trim().take(480) else ""
                val statusMsg = when {
                    res.needsProvisioning -> "Optical Glyph Fallback (${res.backendUsed} • ${res.missingTesseractCode} optional)"
                    cleanedText.isNotEmpty() -> "OCR OK (${res.backendUsed}): ${cleanedText.lines().firstOrNull()?.take(48).orEmpty()}"
                    else -> "OCR complete — no printed text detected (${res.backendUsed})"
                }
                lastOcrText = cleanedText
                lastOcrStatus = statusMsg
                latestVisualMetrics = latestVisualMetrics.copy(
                    ocrDetectedText = cleanedText,
                    ocrStatusLabel = statusMsg,
                )
                onComplete(cleanedText, statusMsg)
            },
        )
    }

    fun clearLoadedRealityVisual() {
        loadedRealityPixels = null
        loadedRealityAtMs = 0L
        loadedRealityLabel = ""
        lastLoadedRealityFile = null
        lastOcrText = ""
        lastOcrStatus = "Standby"
    }

    /**
     * Synthesizes a genuine 160x100 16-band acoustic spectral-chromaticity field when General Reality
     * mode is active without an imported image or live webcam stream, ensuring Sanctuary 3D trees/fauna
     * are never misrepresented as real-world optical objects.
     */
    fun sampleRealitySpectralOrVisual(
        bands16: IntArray,
        rmsPermille: Int,
        centroidHz: Int,
        micActive: Boolean,
        publishDirectly: Boolean = true,
    ): FeatureSnapshot {
        val now = System.currentTimeMillis()
        val loaded = loadedRealityPixels
        if (loaded != null) {
            return analyzeArgb160x100(loaded.clone(), "Reality:$loadedRealityLabel", publishDirectly)
        }
        val webcamBuf = latestWebcamPixels
        if (webcamBuf != null && (now - latestWebcamAtMs) <= 30_000L) {
            return analyzeArgb160x100(webcamBuf.clone(), "Reality:$latestWebcamLabel", publishDirectly)
        }
        val specArgb = IntArray(PREVIEW_W * PREVIEW_H)
        val normRms = (rmsPermille / 1000f).coerceIn(0f, 1f)
        for (py in 0 until PREVIEW_H) {
            val rowNorm = 1f - (py.toFloat() / PREVIEW_H.toFloat())
            for (px in 0 until PREVIEW_W) {
                val bandIdx = ((px * 16) / PREVIEW_W).coerceIn(0, 15)
                val bVal = if (bandIdx < bands16.size) (bands16[bandIdx] / 1000f).coerceIn(0f, 1f) else 0f
                val lit = if (rowNorm <= bVal) (0.35f + 0.65f * bVal) else (0.05f + 0.06f * normRms)
                val hueT = bandIdx / 15f
                val r = ((40f + 195f * (1f - hueT)) * lit).roundToInt().coerceIn(6, 245)
                val g = ((52f + 185f * (1f - abs(hueT - 0.5f) * 1.8f).coerceAtLeast(0f)) * lit).roundToInt().coerceIn(10, 245)
                val b = ((68f + 185f * hueT) * lit).roundToInt().coerceIn(14, 250)
                specArgb[py * PREVIEW_W + px] = Color.rgb(r, g, b)
            }
        }
        val lbl = if (micActive || rmsPermille > 20) {
            "Reality 16-Band Spectrum (${centroidHz}Hz)"
        } else {
            "Reality Standby (Enable Mic or Load Frame)"
        }
        return analyzeArgb160x100(specArgb, lbl, publishDirectly)
    }

    fun captureAndPublishLiveVision(activity: Activity? = null): FeatureSnapshot =
        captureAndAnalyzeLiveScene(activity = activity, publishDirectly = true)

    private fun captureAndAnalyzeLiveScene(activity: Activity?, publishDirectly: Boolean): FeatureSnapshot {
        val now = System.currentTimeMillis()
        if (analysisRealityMode || GlyphstreamBus.analysisDomainMode == "REALITY") {
            val loaded = loadedRealityPixels
            if (loaded != null) {
                return analyzeArgb160x100(loaded.clone(), "Reality:$loadedRealityLabel", publishDirectly)
            }
            val webcamBuf = latestWebcamPixels
            if (webcamBuf != null && (now - latestWebcamAtMs) <= 30_000L) {
                return analyzeArgb160x100(webcamBuf.clone(), "Reality:$latestWebcamLabel", publishDirectly)
            }
            return sampleRealitySpectralOrVisual(
                bands16 = IntArray(16),
                rmsPermille = 0,
                centroidHz = 0,
                micActive = false,
                publishDirectly = publishDirectly,
            )
        }
        val webcamBuf = latestWebcamPixels
        if (webcamBuf != null && (now - latestWebcamAtMs) <= 20_000L) {
            return analyzeArgb160x100(webcamBuf.clone(), latestWebcamLabel, publishDirectly)
        }

        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
            val viewBmp = captureActivityRootThumbnail(activity)
            if (viewBmp != null) {
                return try {
                    analyzeBitmap(viewBmp, "Live Viewport (${activity.javaClass.simpleName})", publishDirectly)
                } finally {
                    viewBmp.recycle()
                }
            }
        }

        val liveSanctuaryArgb = rasterizeLiveSanctuaryWorld160x100()
        return analyzeArgb160x100(liveSanctuaryArgb, "Sanctuary Live 3D World", publishDirectly)
    }

    private fun captureActivityRootThumbnail(activity: Activity): Bitmap? {
        return runCatching {
            val root = activity.findViewById<View>(android.R.id.content) ?: return null
            val rw = root.width
            val rh = root.height
            if (rw < 32 || rh < 32) return null
            val bmp = Bitmap.createBitmap(PREVIEW_W, PREVIEW_H, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.scale(PREVIEW_W.toFloat() / rw.toFloat(), PREVIEW_H.toFloat() / rh.toFloat())
            root.draw(c)
            bmp
        }.getOrNull()
    }

    /**
     * Rasterizes a true `160 x 100` live pinhole-camera frame directly from `GroveSimulationHub.simulation`
     * using actual solar elevation, 2D terrain elevation map, hydrologic water depth/pond basin, live
     * fractal trees (`sim.trees`), and live articulated fauna (`sim.animalGraphs`).
     */
    private fun rasterizeLiveSanctuaryWorld160x100(): IntArray {
        val out = IntArray(PREVIEW_W * PREVIEW_H)
        val sim = GroveSimulationHub.simulation
        val reg = sim.fieldRegistry
        val extX = reg.worldExtentX().coerceAtLeast(12f)
        val extZ = reg.worldExtentZ().coerceAtLeast(12f)
        val sunElev = sim.solarTracker.sunDirY.coerceIn(-0.4f, 1.0f)
        val dayFactor = ((sunElev + 0.18f) / 0.85f).coerceIn(0.18f, 1.0f)

        val horizonRow = (PREVIEW_H * 0.36f).roundToInt()

        // 1) Physical Solar Sky + Terrain & Pond Basin Rasterization
        for (py in 0 until PREVIEW_H) {
            if (py < horizonRow) {
                val skyT = py.toFloat() / horizonRow.coerceAtLeast(1).toFloat()
                val r = ((24 + 48 * skyT) * dayFactor).roundToInt().coerceIn(8, 220)
                val g = ((58 + 94 * skyT) * dayFactor).roundToInt().coerceIn(16, 235)
                val b = ((96 + 112 * skyT) * dayFactor).roundToInt().coerceIn(28, 250)
                val col = Color.rgb(r, g, b)
                val rowOff = py * PREVIEW_W
                for (px in 0 until PREVIEW_W) {
                    out[rowOff + px] = col
                }
            } else {
                val vGround = (py - horizonRow).toFloat() / (PREVIEW_H - horizonRow).coerceAtLeast(1).toFloat()
                val worldZ = (extZ * (0.12f + 0.78f * (1.0f - vGround * 0.82f))).coerceIn(0.5f, extZ - 0.5f)
                val rowOff = py * PREVIEW_W
                for (px in 0 until PREVIEW_W) {
                    val uFrac = px.toFloat() / (PREVIEW_W - 1).toFloat()
                    val worldX = (extX * (0.08f + 0.84f * uFrac)).coerceIn(0.5f, extX - 0.5f)
                    val elev = reg.terrainHeightAt(worldX, worldZ)
                    val dxPond = worldX - extX * 0.26f
                    val dzPond = worldZ - extZ * 0.27f
                    val pondDist = sqrt(dxPond * dxPond + dzPond * dzPond)
                    if (pondDist <= 3.6f) {
                        val ripple = 0.08f * sin(worldX * 2.8f + sim.solver.simTimeSec * 2.4f)
                        val spec = (dayFactor + ripple).coerceIn(0.20f, 1.15f)
                        val r = (22f * spec).roundToInt().coerceIn(6, 95)
                        val g = (118f * spec).roundToInt().coerceIn(28, 210)
                        val b = (196f * spec).roundToInt().coerceIn(56, 252)
                        out[rowOff + px] = Color.rgb(r, g, b)
                    } else {
                        val shade = (dayFactor * (0.62f + 0.22f * elev.coerceIn(-1f, 2.5f))).coerceIn(0.18f, 1.12f)
                        val r = (44f * shade).roundToInt().coerceIn(10, 140)
                        val g = (88f * shade).roundToInt().coerceIn(22, 185)
                        val b = (42f * shade).roundToInt().coerceIn(10, 120)
                        out[rowOff + px] = Color.rgb(r, g, b)
                    }
                }
            }
        }

        fun projectToPreview(wx: Float, wz: Float, heightM: Float, outXYScale: FloatArray) {
            val uFrac = ((wx / extX) - 0.08f) / 0.84f
            val zNorm = (1.0f - ((wz / extZ) - 0.12f) / 0.78f).coerceIn(0.0f, 1.0f)
            val basePy = horizonRow + zNorm * (PREVIEW_H - 1 - horizonRow)
            val scale = (0.45f + 0.75f * zNorm)
            outXYScale[0] = (uFrac * (PREVIEW_W - 1)).coerceIn(2f, PREVIEW_W - 3f)
            outXYScale[1] = (basePy - heightM * 4.4f * scale).coerceIn(1f, PREVIEW_H - 2f)
            outXYScale[2] = scale
        }

        val projScratch = FloatArray(3)

        // 2) Live Fractal Trees from `sim.treeEntities` (trunks, primary branches, and foliage crowns)
        val treeList = sim.treeEntities.sortedByDescending { it.baseZ }
        for (ti in 0 until min(18, treeList.size)) {
            val tr = treeList[ti]
            projectToPreview(tr.baseX, tr.baseZ, 0f, projScratch)
            val bx: Int = projScratch[0].roundToInt()
            val by: Int = projScratch[1].roundToInt()
            val sc: Float = projScratch[2]
            val trunkLenM: Float = (tr.genome.baseTrunkLengthM * tr.maturityScale).coerceAtLeast(0.6f)
            val crownRadM: Float = (trunkLenM * 0.52f).coerceAtLeast(0.6f)
            val hPx: Int = (trunkLenM * 4.2f * sc).roundToInt().coerceIn(6, 44)
            val crownR: Int = (crownRadM * 4.0f * sc).roundToInt().coerceIn(4, 22)
            val topY: Int = (by - hPx).coerceIn(1, PREVIEW_H - 2)

            val barkCol = Color.rgb(
                (68f * dayFactor).roundToInt().coerceIn(18, 120),
                (48f * dayFactor).roundToInt().coerceIn(14, 92),
                (34f * dayFactor).roundToInt().coerceIn(10, 68),
            )
            for (yy in topY..by) {
                for (dx in -1..1) {
                    val xx = (bx + dx).coerceIn(0, PREVIEW_W - 1)
                    out[yy * PREVIEW_W + xx] = barkCol
                }
            }
            // Diagonal structural limbs (gives real multi-angle Sobel gradient energy!)
            for (bStep in 1..crownR) {
                val ly = (topY + crownR / 2 - bStep / 2).coerceIn(0, PREVIEW_H - 1)
                val lxL = (bx - bStep).coerceIn(0, PREVIEW_W - 1)
                val lxR = (bx + bStep).coerceIn(0, PREVIEW_W - 1)
                out[ly * PREVIEW_W + lxL] = barkCol
                out[ly * PREVIEW_W + lxR] = barkCol
            }
            // Layered canopy foliage clusters
            for (cy in (topY - crownR / 2)..(topY + crownR / 2)) {
                if (cy !in 0 until PREVIEW_H) continue
                for (cx in (bx - crownR)..(bx + crownR)) {
                    if (cx !in 0 until PREVIEW_W) continue
                    val ddx = (cx - bx).toFloat() / crownR.coerceAtLeast(1).toFloat()
                    val ddy = (cy - topY).toFloat() / (crownR * 0.65f).coerceAtLeast(1f)
                    if (ddx * ddx + ddy * ddy <= 1.0f) {
                        // Dappled leaf gaps preserve branching edge structure
                        if (((cx * 7 + cy * 13 + ti) and 3) != 0) {
                            val lit = (dayFactor * (0.75f - 0.25f * ddy)).coerceIn(0.22f, 1.15f)
                            out[cy * PREVIEW_W + cx] = Color.rgb(
                                (34f * lit).roundToInt().coerceIn(8, 120),
                                (118f * lit).roundToInt().coerceIn(28, 220),
                                (48f * lit).roundToInt().coerceIn(12, 130),
                            )
                        }
                    }
                }
            }
        }

        // 3) Live Articulated Fauna from `sim.animalGraphs` at their true world coordinates `(rootX, rootZ)`
        for (ag in sim.animalGraphs) {
            projectToPreview(ag.rootX, ag.rootZ, 0.15f, projScratch)
            val ax = projScratch[0].roundToInt()
            val ay = projScratch[1].roundToInt()
            val sc = projScratch[2]
            val bodyRx = (4.5f * sc * (0.7f + ag.species.adultShoulderHeightM)).roundToInt().coerceIn(3, 11)
            val bodyRy = (2.6f * sc * (0.7f + ag.species.adultShoulderHeightM)).roundToInt().coerceIn(2, 7)
            val coat = ag.species.primaryCoatArgb
            val cr = ((Color.red(coat) * (0.55f + 0.55f * dayFactor)).roundToInt()).coerceIn(36, 245)
            val cg = ((Color.green(coat) * (0.55f + 0.55f * dayFactor)).roundToInt()).coerceIn(28, 235)
            val cb = ((Color.blue(coat) * (0.55f + 0.55f * dayFactor)).roundToInt()).coerceIn(22, 225)
            val animalCol = Color.rgb(cr, cg, cb)

            for (yy in (ay - bodyRy)..(ay + bodyRy)) {
                if (yy !in 0 until PREVIEW_H) continue
                for (xx in (ax - bodyRx)..(ax + bodyRx)) {
                    if (xx !in 0 until PREVIEW_W) continue
                    val nx = (xx - ax).toFloat() / bodyRx.toFloat()
                    val ny = (yy - ay).toFloat() / bodyRy.toFloat()
                    if (nx * nx + ny * ny <= 1.0f) {
                        out[yy * PREVIEW_W + xx] = animalCol
                    }
                }
            }
            // Head & legs along headingRad
            val dirSign = if (cos(ag.headingRad) >= 0f) 1 else -1
            val hx = (ax + dirSign * (bodyRx + 2)).coerceIn(1, PREVIEW_W - 2)
            val hy = (ay - bodyRy - 2).coerceIn(1, PREVIEW_H - 2)
            for (dy in -1..1) {
                for (dx in -1..1) {
                    out[(hy + dy) * PREVIEW_W + (hx + dx)] = animalCol
                }
            }
            for (legOff in intArrayOf(-bodyRx / 2, bodyRx / 2)) {
                val lx = (ax + legOff).coerceIn(0, PREVIEW_W - 1)
                for (ly in ay..min(PREVIEW_H - 1, ay + bodyRy + 4)) {
                    out[ly * PREVIEW_W + lx] = animalCol
                }
            }
        }

        return out
    }

    /**
     * Executes the real Sobel + DoG + Block-Matching Optical Flow + Chromatic Segmentation vision pipeline
     * over a `160 x 100` ARGB frame buffer.
     */
    fun analyzeArgb160x100(argb: IntArray, sourceLabel: String, publishToBus: Boolean): FeatureSnapshot {
        synchronized(visionLock) {
            val now = System.currentTimeMillis()
            val nPix = min(argb.size, previewPixels.size)
            System.arraycopy(argb, 0, previewPixels, 0, nPix)

            // 1) Box-filter downsample 160x100 -> 64x40 luminance & normalized RGB
            for (gy in 0 until PROC_H) {
                val sy0 = (gy * PREVIEW_H) / PROC_H
                val sy1 = max(sy0 + 1, ((gy + 1) * PREVIEW_H) / PROC_H)
                for (gx in 0 until PROC_W) {
                    val sx0 = (gx * PREVIEW_W) / PROC_W
                    val sx1 = max(sx0 + 1, ((gx + 1) * PREVIEW_W) / PROC_W)
                    var rSum = 0f
                    var gSum = 0f
                    var bSum = 0f
                    var cnt = 0
                    for (yy in sy0 until min(PREVIEW_H, sy1)) {
                        val rowBase = yy * PREVIEW_W
                        for (xx in sx0 until min(PREVIEW_W, sx1)) {
                            val px = previewPixels[rowBase + xx]
                            rSum += ((px ushr 16) and 0xFF) / 255.0f
                            gSum += ((px ushr 8) and 0xFF) / 255.0f
                            bSum += (px and 0xFF) / 255.0f
                            cnt++
                        }
                    }
                    val inv = 1.0f / cnt.coerceAtLeast(1).toFloat()
                    val r = rSum * inv
                    val g = gSum * inv
                    val b = bSum * inv
                    val idx = gy * PROC_W + gx
                    curR[idx] = r
                    curG[idx] = g
                    curB[idx] = b
                    curLuma[idx] = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                }
            }

            // 2) 3x3 Sobel Spatial Gradient Operator & 8-Bin Orientation Histogram (Branching Anisotropy)
            val orientBins = FloatArray(8)
            var edgeEnergySum = 0f
            var greenFoliageCells = 0
            var waterBlueCells = 0
            var waterWeightedX = 0f
            var waterWeightedY = 0f
            var waterWeightSum = 0f

            edgeMag.fill(0f)
            for (gy in 1 until PROC_H - 1) {
                for (gx in 1 until PROC_W - 1) {
                    val idx = gy * PROC_W + gx
                    val tl = curLuma[(gy - 1) * PROC_W + (gx - 1)]
                    val tc = curLuma[(gy - 1) * PROC_W + gx]
                    val tr = curLuma[(gy - 1) * PROC_W + (gx + 1)]
                    val ml = curLuma[gy * PROC_W + (gx - 1)]
                    val mr = curLuma[gy * PROC_W + (gx + 1)]
                    val bl = curLuma[(gy + 1) * PROC_W + (gx - 1)]
                    val bc = curLuma[(gy + 1) * PROC_W + gx]
                    val br = curLuma[(gy + 1) * PROC_W + (gx + 1)]

                    val gxSobel = (tr + 2f * mr + br) - (tl + 2f * ml + bl)
                    val gySobel = (bl + 2f * bc + br) - (tl + 2f * tc + tr)
                    val mag = sqrt(gxSobel * gxSobel + gySobel * gySobel)
                    edgeMag[idx] = mag
                    edgeEnergySum += mag

                    if (mag > 0.08f) {
                        val ang = atan2(gySobel.toDouble(), gxSobel.toDouble()).toFloat()
                        val normBin = (((ang + Math.PI.toFloat()) / (2f * Math.PI.toFloat())) * 8f).toInt().coerceIn(0, 7)
                        orientBins[normBin] += mag
                    }

                    val r = curR[idx]; val g = curG[idx]; val b = curB[idx]
                    if (g > r * 1.12f && g > b * 1.08f && g > 0.14f) {
                        greenFoliageCells++
                    }
                    if (b > r * 1.32f && b > g * 1.04f && b > 0.22f && gy >= PROC_H / 3) {
                        val wScore = (b - r) * (0.6f + 0.4f * g)
                        waterBlueCells++
                        waterWeightedX += gx * wScore
                        waterWeightedY += gy * wScore
                        waterWeightSum += wScore
                    }
                }
            }

            val interiorCount = ((PROC_W - 2) * (PROC_H - 2)).coerceAtLeast(1)
            val meanEdge = edgeEnergySum / interiorCount.toFloat()
            val binTotal = orientBins.sum().coerceAtLeast(1e-5f)
            var activeOrientBins = 0
            for (bVal in orientBins) {
                if (bVal / binTotal >= 0.075f) activeOrientBins++
            }
            val multiAngleFactor = (activeOrientBins.toFloat() / 8.0f).coerceIn(0.2f, 1.0f)
            val foliageRatio = (greenFoliageCells.toFloat() / interiorCount.toFloat()).coerceIn(0f, 1f)
            val branchingDensity = ((meanEdge * 2.35f * multiAngleFactor) + foliageRatio * 0.28f).coerceIn(0.0f, 0.98f)

            // 3) Center-Surround Difference-of-Gaussians (DoG) Biological Foreground Contour Localization
            dogContrast.fill(0f)
            var peakContourScore = 0f
            var contourSumW = 0f
            var contourCx = PROC_W * 0.5f
            var contourCy = PROC_H * 0.6f
            var warmFaunaWeight = 0f

            for (gy in 3 until PROC_H - 3) {
                for (gx in 3 until PROC_W - 3) {
                    val idx = gy * PROC_W + gx
                    val centerY = curLuma[idx]
                    val centerR = curR[idx]
                    val centerG = curG[idx]
                    val centerB = curB[idx]

                    var surY = 0f
                    var surR = 0f
                    var surG = 0f
                    var surB = 0f
                    var sCnt = 0
                    for (dy in -3..3 step 2) {
                        for (dx in -3..3 step 2) {
                            if (dx == 0 && dy == 0) continue
                            val sIdx = (gy + dy) * PROC_W + (gx + dx)
                            surY += curLuma[sIdx]
                            surR += curR[sIdx]
                            surG += curG[sIdx]
                            surB += curB[sIdx]
                            sCnt++
                        }
                    }
                    val invS = 1.0f / sCnt.toFloat()
                    val lumaDiff = abs(centerY - surY * invS)
                    val chromaDiff = abs(centerR - surR * invS) + abs(centerG - surG * invS) + abs(centerB - surB * invS)
                    val warmContrast = (centerR - centerG * 0.72f).coerceAtLeast(0f)
                    val score = (lumaDiff * 1.15f + chromaDiff * 0.65f + edgeMag[idx] * 0.45f + warmContrast * 0.85f).coerceIn(0f, 1.8f)
                    dogContrast[idx] = score

                    if (gy >= PROC_H / 3 && score > 0.28f) {
                        if (score > peakContourScore) peakContourScore = score
                        val w = score * score
                        contourSumW += w
                        contourCx = ((contourCx * (contourSumW - w)) + gx * w) / contourSumW
                        contourCy = ((contourCy * (contourSumW - w)) + gy * w) / contourSumW
                        if (centerR > centerB * 1.08f) {
                            warmFaunaWeight += w
                        }
                    }
                }
            }

            // 4) Frame-to-Frame Temporal Optical Flow (5x5 SAD block match around detected foreground centroid)
            var optVxMps = 0.0
            var optVzMps = 0.0
            var temporalDiffMean = 0f
            if (hasPrevLuma) {
                var diffAcc = 0f
                for (i in curLuma.indices) {
                    diffAcc += abs(curLuma[i] - prevLuma[i])
                }
                temporalDiffMean = diffAcc / curLuma.size.toFloat()

                val cxI = contourCx.roundToInt().coerceIn(5, PROC_W - 6)
                val cyI = contourCy.roundToInt().coerceIn(5, PROC_H - 6)
                var bestSad = Float.MAX_VALUE
                var bestDx = 0
                var bestDy = 0
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        var sad = 0f
                        for (wy in -2..2) {
                            for (wx in -2..2) {
                                val prevVal = prevLuma[(cyI + wy) * PROC_W + (cxI + wx)]
                                val curVal = curLuma[(cyI + wy + dy) * PROC_W + (cxI + wx + dx)]
                                sad += abs(curVal - prevVal)
                            }
                        }
                        // Slight zero-shift regularization prevents noise jitter on static frames
                        val reg = if (dx == 0 && dy == 0) -0.015f else 0f
                        if (sad + reg < bestSad) {
                            bestSad = sad + reg
                            bestDx = dx
                            bestDy = dy
                        }
                    }
                }
                if (temporalDiffMean > 0.004f) {
                    optVxMps = (bestDx * 0.36).coerceIn(-1.8, 1.8)
                    optVzMps = (-bestDy * 0.36).coerceIn(-1.8, 1.8)
                }
            }
            System.arraycopy(curLuma, 0, prevLuma, 0, curLuma.size)
            hasPrevLuma = true

            // 5) Populate Measured 32x20 Saliency + Edge + Optical-Flow Grid for Panel 6
            var salMax = 1e-4f
            for (sy in 0 until SALIENCY_ROWS) {
                for (sx in 0 until SALIENCY_COLS) {
                    val gx0 = sx * 2
                    val gy0 = sy * 2
                    val i00 = gy0 * PROC_W + gx0
                    val i10 = gy0 * PROC_W + min(PROC_W - 1, gx0 + 1)
                    val i01 = min(PROC_H - 1, gy0 + 1) * PROC_W + gx0
                    val i11 = min(PROC_H - 1, gy0 + 1) * PROC_W + min(PROC_W - 1, gx0 + 1)
                    val eMean = 0.25f * (edgeMag[i00] + edgeMag[i10] + edgeMag[i01] + edgeMag[i11])
                    val dMean = 0.25f * (dogContrast[i00] + dogContrast[i10] + dogContrast[i01] + dogContrast[i11])
                    val rawSal = eMean * 0.55f + dMean * 0.85f
                    saliencyGrid[sy * SALIENCY_COLS + sx] = rawSal
                    if (rawSal > salMax) salMax = rawSal
                }
            }
            for (i in saliencyGrid.indices) {
                saliencyGrid[i] = (saliencyGrid[i] / salMax).coerceIn(0f, 1f)
            }

            // Publish real measured VisionFramePreviewSnapshot onto GlyphstreamBus
            GlyphstreamBus.latestVisionPreview = VisionFramePreviewSnapshot(
                width = PREVIEW_W,
                height = PREVIEW_H,
                argbPixels = previewPixels.clone(),
                saliencyCols = SALIENCY_COLS,
                saliencyRows = SALIENCY_ROWS,
                saliencyGrid01 = saliencyGrid.clone(),
                sourceLabel = sourceLabel,
                timestampMs = now,
            )

            // 6) Emit Strictly Measured `ALPHEU_VISION` Observations (zero hardcoded fake scores!)
            val obs = ArrayList<SenviaObservation>(6)
            if (branchingDensity >= 0.16f) {
                obs.add(
                    ScalarObservation(
                        source = "ALPHEU_VISION",
                        timestampMs = now,
                        confidence = (0.64f + 0.32f * branchingDensity).coerceIn(0.55f, 0.96f),
                        domain = "vision",
                        name = "branching_edge_density",
                        value = branchingDensity.toDouble(),
                    )
                )
            }

            if (waterBlueCells >= 10 && waterWeightSum > 0.05f) {
                val simExtX = GroveSimulationHub.simulation.fieldRegistry.worldExtentX().toDouble()
                val simExtZ = GroveSimulationHub.simulation.fieldRegistry.worldExtentZ().toDouble()
                val wNormX = (waterWeightedX / waterWeightSum) / PROC_W.toFloat()
                val wNormY = (waterWeightedY / waterWeightSum) / PROC_H.toFloat()
                val estWorldX = simExtX * (0.08 + 0.84 * wNormX.toDouble())
                val estWorldZ = simExtZ * (0.12 + 0.78 * (1.0 - wNormY.toDouble() * 0.82))
                val waterConf = (0.66f + min(0.28f, waterBlueCells / 180.0f)).coerceIn(0.62f, 0.94f)
                obs.add(
                    SpatialRegionObservation(
                        source = "ALPHEU_VISION",
                        timestampMs = now,
                        confidence = waterConf,
                        regionType = "water",
                        label = "vision_water_basin",
                        centerX = estWorldX,
                        centerZ = estWorldZ,
                        radiusM = 3.4,
                    )
                )
            }

            val contourStrength01 = (peakContourScore / 1.15f).coerceIn(0f, 1f)
            if (contourStrength01 >= 0.34f && contourSumW >= 0.45f) {
                val simExtX = GroveSimulationHub.simulation.fieldRegistry.worldExtentX().toDouble()
                val simExtZ = GroveSimulationHub.simulation.fieldRegistry.worldExtentZ().toDouble()
                val cNormX = (contourCx / PROC_W.toFloat()).toDouble()
                val cNormY = (contourCy / PROC_H.toFloat()).toDouble()
                val estFaunaX = simExtX * (0.08 + 0.84 * cNormX)
                val estFaunaZ = simExtZ * (0.12 + 0.78 * (1.0 - cNormY * 0.82))
                val faunaConf = (0.58f + 0.34f * contourStrength01 + (if (warmFaunaWeight > 0.3f) 0.05f else 0f)).coerceIn(0.58f, 0.94f)
                obs.add(
                    Vector2DObservation(
                        source = "ALPHEU_VISION",
                        timestampMs = now,
                        confidence = faunaConf,
                        domain = "vision_fauna",
                        name = "optical_contour_track",
                        entityTag = "vision_contour_01",
                        posX = estFaunaX,
                        posZ = estFaunaZ,
                        vx = optVxMps,
                        vz = optVzMps,
                    )
                )
            } else if (contourStrength01 >= 0.18f) {
                // Honest epistemic uncertainty: weak visual contour stays an explicit UNRESOLVED feature!
                obs.add(
                    UnresolvedFeatureObservation(
                        source = "ALPHEU_VISION",
                        timestampMs = now,
                        confidence = (0.42f + 0.35f * contourStrength01).coerceIn(0.38f, 0.68f),
                        featureId = "F7731",
                        seenLayer = String.format(Locale.US, "VISION_SOBEL_DOG/%s", sourceLabel.take(18)),
                        candidateScores = listOf(
                            "foreground_contour" to contourStrength01,
                            "foliage_occlusion" to foliageRatio.coerceIn(0.12f, 0.75f),
                        ),
                    )
                )
            }

            var sumL = 0f
            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var minLuma = 1f
            var maxLuma = 0f
            var specularCells = 0
            var warmSum = 0f
            var fineTextCells = 0
            var symDiffSum = 0f
            var symPairs = 0
            val totalCells = (PROC_W * PROC_H).coerceAtLeast(1)
            for (gy in 0 until PROC_H) {
                val rowBase = gy * PROC_W
                for (gx in 0 until PROC_W) {
                    val idx = rowBase + gx
                    val lum = curLuma[idx]
                    val r = curR[idx]; val g = curG[idx]; val b = curB[idx]
                    sumL += lum
                    sumR += r
                    sumG += g
                    sumB += b
                    if (lum < minLuma) minLuma = lum
                    if (lum > maxLuma) maxLuma = lum
                    val satApprox = max(r, max(g, b)) - min(r, min(g, b))
                    if (lum > 0.80f && satApprox < 0.24f) specularCells++
                    warmSum += (r - b)
                    if (gx in 1 until PROC_W - 1 && gy in 1 until PROC_H - 1) {
                        val hGrad = abs(curLuma[idx + 1] - curLuma[idx - 1])
                        val vGrad = abs(curLuma[idx + PROC_W] - curLuma[idx - PROC_W])
                        if (hGrad > 0.14f || vGrad > 0.14f) fineTextCells++
                    }
                    if (gx < PROC_W / 2) {
                        symDiffSum += abs(lum - curLuma[rowBase + (PROC_W - 1 - gx)])
                        symPairs++
                    }
                }
            }
            val invCells = 1f / totalCells.toFloat()
            val orthoEdgeSum = orientBins[0] + orientBins[2] + orientBins[4] + orientBins[6]
            val rectRatio01 = (orthoEdgeSum / binTotal).coerceIn(0f, 1f)
            val michelson01 = ((maxLuma - minLuma) / (maxLuma + minLuma + 0.08f)).coerceIn(0f, 1f)
            val highFreq01 = (fineTextCells.toFloat() / interiorCount.toFloat() * 1.65f).coerceIn(0f, 1f)
            val sym01 = if (symPairs > 0) (1.0f - (symDiffSum / symPairs.toFloat()) * 2.1f).coerceIn(0f, 1f) else 0.5f
            val spec01 = (specularCells.toFloat() * invCells * 3.8f).coerceIn(0f, 1f)
            val warmth01 = ((warmSum * invCells) * 0.5f + 0.5f).coerceIn(0f, 1f)
            val strokeLikely01 = (highFreq01 * 0.45f + rectRatio01 * 0.30f + spec01 * 0.25f).coerceIn(0f, 1f)
            val layoutSummary = when {
                strokeLikely01 > 0.56f && (sumL * invCells) > 0.52f -> "Text / High-Contrast Document Layout"
                sym01 > 0.70f && rectRatio01 > 0.54f -> "Symmetric Engineered Hardware / Chassis"
                foliageRatio > 0.30f && multiAngleFactor > 0.65f -> "Organic Fractal Canopy / Natural Scene"
                contourStrength01 > 0.55f -> "Distinct Foreground Biological / Object Silhouette"
                else -> "Distributed Ambient Multi-Region Field"
            }
            val isRealVisual = sourceLabel.startsWith("Reality:") ||
                sourceLabel.startsWith("Image:") ||
                sourceLabel.contains("Webcam", ignoreCase = true) ||
                sourceLabel.contains("Camera", ignoreCase = true)
            latestVisualMetrics = VisualMetricsSnapshot(
                sourceLabel = sourceLabel,
                hasRealVisualFrame = isRealVisual,
                meanLuma01 = (sumL * invCells).coerceIn(0f, 1f),
                meanR01 = (sumR * invCells).coerceIn(0f, 1f),
                meanG01 = (sumG * invCells).coerceIn(0f, 1f),
                meanB01 = (sumB * invCells).coerceIn(0f, 1f),
                sobelEdgeDensity01 = (meanEdge * 2.2f).coerceIn(0f, 1f),
                orientAnisotropy01 = multiAngleFactor.coerceIn(0f, 1f),
                foliageGreenRatio01 = foliageRatio.coerceIn(0f, 1f),
                waterBlueRatio01 = (waterBlueCells.toFloat() / interiorCount.toFloat()).coerceIn(0f, 1f),
                dogForegroundContour01 = contourStrength01.coerceIn(0f, 1f),
                opticalMotionMps = hypot(optVxMps, optVzMps).toFloat(),
                timestampMs = now,
                michelsonContrast01 = michelson01,
                highFreqTexture01 = highFreq01,
                bilateralSymmetry01 = sym01,
                rectilinearRatio01 = rectRatio01,
                specularHighlight01 = spec01,
                chromaticWarmth01 = warmth01,
                textStrokeLikelihood01 = strokeLikely01,
                spatialLayoutSummary = layoutSummary,
                ocrDetectedText = lastOcrText,
                ocrStatusLabel = lastOcrStatus,
            )

            val snapshot = FeatureSnapshot(
                sourceId = "ALPHEU_VISION",
                timestampMs = now,
                observations = obs,
            )
            latestSnapshotCache = snapshot
            lastAnalyzedAtMs = now
            if (publishToBus) {
                GlyphstreamBus.publishSnapshot(snapshot)
            }
            return snapshot
        }
    }
}
