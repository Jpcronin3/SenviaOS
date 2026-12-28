package com.senvia.workspace.files

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.widget.Toast
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.config.SenviaComponentManager
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.net.SenviaCliNet
import com.senvia.workspace.ui.SenviaSafeUi
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Modular Multi-Language Tesseract OCR Engine for SenviaOS.
 *
 * Accessible directly from `SenviaFilesActivity` (File Browser `[OCR]` pill on images/PDFs
 * and top `[OCR Scan]` / `[OCR Lang]` buttons), `SenviaConfigActivity` (`Section 0A`), and
 * `SenviaTerminalActivity` (`[OCR]` process link).
 *
 * Supports:
 *   - All 13 SenviaOS `tessdata_fast` language packs (`eng`, `spa`, `fra`, `deu`, `por`, `ita`,
 *     `jpn`, `kor`, `chi_sim`, `chi_tra`, `ara`, `hin`, `rus`) plus optional bilingual `<lang>+eng`
 *   - Image contrast normalization & grayscale preprocessing (`PNG` staging for Tesseract)
 *   - Native multi-page PDF rasterization via Android `PdfRenderer` -> per-page Tesseract OCR
 *   - Multi-root binary & `tessdata` discovery across `/data/local/senvia`, app runtime,
 *     `/sdcard/Senvia/Models/OCR/tessdata`, Termux (`/data/data/com.termux/files/usr/bin/tesseract`),
 *     and `/system_ext`
 *   - One-tap provisioning of any `.traineddata` pack (`tessdata_fast`) + CLI via `SenviaComponentManager`
 */
object SenviaOcrEngine {

    data class OcrResult(
        val ok: Boolean,
        val extractedText: String,
        val backendUsed: String,
        val suggestedOutFile: File,
        val needsProvisioning: Boolean = false,
        val missingTesseractCode: String = "eng",
    )

    val SUPPORTED_TESS_CODES: List<String> = listOf(
        "eng", "spa", "fra", "deu", "por", "ita",
        "jpn", "kor", "chi_sim", "chi_tra",
        "ara", "hin", "rus",
    )

    private val IMAGE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "webp", "bmp", "tif", "tiff", "pnm", "pgm", "ppm", "gif",
    )

    fun isOcrSupportedFile(file: File): Boolean {
        if (!file.isFile) return false
        val ext = file.extension.lowercase(Locale.US)
        return ext in IMAGE_EXTENSIONS || ext == "pdf"
    }

    /**
     * Zero-dependency in-process optical glyph, horizontal projection-profile text-line band,
     * stroke-transition cadence, and Michelson contrast layout analyzer used when native
     * `tesseract` or `.traineddata` packs have not been provisioned yet.
     */
    fun analyzeBitmapOpticalGlyphRegions(sourceFile: File): String {
        if (!sourceFile.isFile) return ""
        val ext = sourceFile.extension.lowercase(Locale.US)
        if (ext == "pdf") {
            return "[In-Process Optical Fallback] PDF document (${sourceFile.length() / 1024L} KB): stage Tesseract pack for per-page UTF-8 glyph transcription."
        }
        return runCatching {
            val optsBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourceFile.absolutePath, optsBounds)
            val srcW = optsBounds.outWidth
            val srcH = optsBounds.outHeight
            if (srcW <= 0 || srcH <= 0) return@runCatching ""
            val maxDim = max(srcW, srcH)
            var sample = 1
            while (maxDim / sample > 320) sample *= 2
            val bmp = BitmapFactory.decodeFile(sourceFile.absolutePath, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: return@runCatching ""
            val w = bmp.width.coerceAtLeast(1)
            val h = bmp.height.coerceAtLeast(1)
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            bmp.recycle()

            val luma = IntArray(w * h)
            var minLuma = 255
            var maxLuma = 0
            for (i in px.indices) {
                val c = px[i]
                val yVal = ((Color.red(c) * 77 + Color.green(c) * 150 + Color.blue(c) * 29) ushr 8).coerceIn(0, 255)
                luma[i] = yVal
                if (yVal < minLuma) minLuma = yVal
                if (yVal > maxLuma) maxLuma = yVal
            }
            val contrast01 = if (maxLuma + minLuma > 0) ((maxLuma - minLuma).toFloat() / (maxLuma + minLuma).toFloat()).coerceIn(0f, 1f) else 0f
            val midThresh = (minLuma + maxLuma) ushr 1

            var detectedTextLines = 0
            var inBand = false
            var totalTransitions = 0
            var bandRows = 0
            val bandDesc = ArrayList<String>()
            var curBandStart = 0
            for (row in 0 until h) {
                val off = row * w
                var transitions = 0
                var prevBit = luma[off] < midThresh
                var darkCnt = if (prevBit) 1 else 0
                for (col in 1 until w) {
                    val bit = luma[off + col] < midThresh
                    if (bit != prevBit) transitions++
                    if (bit) darkCnt++
                    prevBit = bit
                }
                val inkFrac = darkCnt.toFloat() / w.toFloat()
                val textLikeRow = transitions >= max(8, w / 22) && inkFrac in 0.04f..0.72f
                if (textLikeRow) {
                    totalTransitions += transitions
                    bandRows++
                    if (!inBand) {
                        inBand = true
                        curBandStart = row
                    }
                } else if (inBand) {
                    inBand = false
                    if (row - curBandStart >= 3) {
                        detectedTextLines++
                        if (bandDesc.size < 4) {
                            val topPct = ((curBandStart * 100f) / h.toFloat()).roundToInt()
                            val botPct = ((row * 100f) / h.toFloat()).roundToInt()
                            bandDesc.add("L${detectedTextLines}@${topPct}%-${botPct}%")
                        }
                    }
                }
            }
            if (inBand && (h - curBandStart) >= 3) {
                detectedTextLines++
            }
            val avgGlyphStrokesPerLine = if (bandRows > 0) ((totalTransitions / bandRows.toFloat()) * 0.5f).roundToInt() else 0
            val layoutClass = when {
                detectedTextLines >= 6 && contrast01 >= 0.42f -> "DOCUMENT_TEXT_LINES"
                detectedTextLines in 1..5 && contrast01 >= 0.45f -> "HIGH_CONTRAST_SIGNAGE_LABEL"
                avgGlyphStrokesPerLine >= 12 -> "DIAGRAM_OR_SCHEMATIC"
                else -> "NATURAL_SCENE_LOW_TEXT"
            }
            buildString {
                append("[Optical Glyph Fallback] Layout=$layoutClass • Source=${srcW}x${srcH}")
                append(" • TextLines=$detectedTextLines • Strokes/Line=$avgGlyphStrokesPerLine")
                append(" • Contrast=${(contrast01 * 100f).roundToInt()}%")
                if (bandDesc.isNotEmpty()) append(" • Bands=[${bandDesc.joinToString(", ")}]")
            }
        }.getOrDefault("")
    }

    fun tessdataFastUrls(tessCode: String): List<String> {
        val clean = tessCode.trim().lowercase(Locale.US).takeIf { it in SUPPORTED_TESS_CODES } ?: "eng"
        return listOf(
            "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/$clean.traineddata",
            "https://github.com/tesseract-ocr/tessdata_fast/raw/main/$clean.traineddata",
        )
    }

    fun ocrTessdataDir(context: Context): File {
        val shared = File(Environment.getExternalStorageDirectory(), "Senvia/Models/OCR/tessdata")
        if (shared.isDirectory || runCatching { shared.mkdirs() }.getOrDefault(false)) {
            if (shared.canWrite() || File(shared, "eng.traineddata").isFile) return shared
        }
        return File(SenviaRuntimeBootstrap.runtimeRoot(context), "tessdata").apply { mkdirs() }
    }

    private fun candidateTessdataDirs(context: Context): List<File> {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        return listOf(
            File(Environment.getExternalStorageDirectory(), "Senvia/Models/OCR/tessdata"),
            File(rtRoot, "tessdata"),
            File("/data/local/senvia/tessdata"),
            File("/data/data/com.termux/files/usr/share/tessdata"),
            File("/system/product/etc/senvia/tessdata"),
            File("/usr/share/tesseract-ocr/5/tessdata"),
            File("/usr/share/tesseract-ocr/4.00/tessdata"),
            File("/usr/share/tessdata"),
        )
    }

    fun locateTessdataDirForLang(context: Context, tessCode: String): File? {
        val clean = tessCode.trim().lowercase(Locale.US).ifBlank { "eng" }
        val fileName = "$clean.traineddata"
        return candidateTessdataDirs(context).firstOrNull { dir ->
            val f = File(dir, fileName)
            f.isFile && f.length() > 64_000L
        }
    }

    fun locateTessdataDirWithEng(context: Context): File? {
        return candidateTessdataDirs(context).firstOrNull {
            File(it, "eng.traineddata").isFile && File(it, "eng.traineddata").length() > 64_000L
        }
    }

    fun installedOcrPacks(context: Context): Set<String> {
        val found = LinkedHashSet<String>()
        for (code in SUPPORTED_TESS_CODES) {
            if (locateTessdataDirForLang(context, code) != null) {
                found.add(code)
            }
        }
        return found
    }

    fun locateTesseractBinary(context: Context): File? {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        val nativeDir = runCatching { File(context.applicationInfo.nativeLibraryDir) }.getOrNull()
        val candidates = buildList {
            if (nativeDir != null) add(File(nativeDir, "libtesseract_cli.so"))
            add(File("/data/local/senvia/bin/tesseract.bin"))
            add(File("/data/local/senvia/bin/tesseract"))
            add(File(rtRoot, "bin/tesseract.bin"))
            add(File(rtRoot, "bin/tesseract"))
            add(File("/data/data/com.termux/files/usr/bin/tesseract"))
            add(File("/system_ext/bin/tesseract"))
            add(File("/system/bin/tesseract"))
        }
        return candidates.firstOrNull { it.isFile && it.length() > 4096L }
    }

    fun effectiveOcrPrimaryCode(context: Context, requestedLang: String? = null): String {
        val req = requestedLang?.trim().orEmpty()
        if (req.isNotEmpty() && !req.equals("auto", ignoreCase = true)) {
            val base = req.substringBefore('+').lowercase(Locale.US)
            if (base in SUPPORTED_TESS_CODES) return base
        }
        return SenviaLocaleManager.preferredOcrTesseractCode(context)
    }

    fun statusSummary(context: Context): String {
        val bin = locateTesseractBinary(context)
        val prefCode = SenviaLocaleManager.preferredOcrTesseractCode(context)
        val prefDir = locateTessdataDirForLang(context, prefCode)
        val packs = installedOcrPacks(context)
        return when {
            bin != null && prefDir != null -> "READY (${bin.name} • $prefCode • ${packs.size}/13 packs)"
            bin != null && packs.isNotEmpty() -> "Binary ready (${bin.name}) — missing $prefCode.traineddata (${packs.joinToString(",")})"
            bin != null -> "Binary ready (${bin.name}) — missing $prefCode.traineddata"
            prefDir != null -> "$prefCode.traineddata staged — awaiting tesseract ARM64 binary"
            else -> "Not staged (tap Install Tesseract OCR Pack)"
        }
    }

    fun provisionTesseractAsync(
        context: Context,
        onProgress: ((String) -> Unit)? = null,
        onComplete: ((Boolean, String) -> Unit)? = null,
    ) {
        val targetCode = SenviaLocaleManager.preferredOcrTesseractCode(context)
        installOcrLanguagePackAsync(
            context = context,
            tessCode = targetCode,
            alsoEnsureCli = true,
            onProgress = onProgress,
            onComplete = { ok, msg -> onComplete?.invoke(ok, msg) },
        )
    }

    fun installOcrLanguagePackAsync(
        context: Context,
        tessCode: String,
        alsoEnsureCli: Boolean = true,
        onProgress: ((String) -> Unit)? = null,
        onComplete: (Boolean, String) -> Unit,
    ) {
        val appCtx = context.applicationContext
        val cleanCode = tessCode.trim().lowercase(Locale.US).takeIf { it in SUPPORTED_TESS_CODES } ?: "eng"
        Thread({
            try {
                if (alsoEnsureCli && (locateTesseractBinary(appCtx) == null || locateTessdataDirWithEng(appCtx) == null)) {
                    onProgress?.invoke("Staging core Tesseract CLI & eng.traineddata...")
                    val latch = java.util.concurrent.CountDownLatch(1)
                    SenviaComponentManager.installCorePackAsync(
                        context = appCtx,
                        targetIds = listOf("tesseract"),
                        onProgress = onProgress,
                        onComplete = { _, _ -> latch.countDown() },
                    )
                    latch.await(90, TimeUnit.SECONDS)
                }

                val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(appCtx)
                val rtTess = File(rtRoot, "tessdata").apply { mkdirs() }
                val dest = File(rtTess, "$cleanCode.traineddata")
                if (!dest.isFile || dest.length() < 64_000L) {
                    onProgress?.invoke("Downloading tessdata_fast/$cleanCode.traineddata...")
                    val tmp = File(rtTess, ".$cleanCode.traineddata.tmp")
                    var downloaded = false
                    for (url in tessdataFastUrls(cleanCode)) {
                        val (ok, detail) = SenviaCliNet.downloadUrlToFile(url, tmp)
                        SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "OCR $cleanCode.traineddata -> $detail")
                        if (ok && tmp.isFile && tmp.length() > 64_000L) {
                            if (!tmp.renameTo(dest)) {
                                tmp.copyTo(dest, overwrite = true)
                                tmp.delete()
                            }
                            downloaded = true
                            break
                        }
                    }
                    if (!downloaded) {
                        runCatching { tmp.delete() }
                    }
                }

                if (dest.isFile && dest.length() > 64_000L) {
                    runCatching {
                        val sharedTess = File(Environment.getExternalStorageDirectory(), "Senvia/Models/OCR/tessdata").apply { mkdirs() }
                        if (sharedTess.canWrite()) {
                            dest.copyTo(File(sharedTess, "$cleanCode.traineddata"), overwrite = true)
                        }
                    }
                    SenviaLocaleManager.setPreferredOcrTesseractCode(appCtx, cleanCode)
                    val specName = SenviaLocaleManager.byTesseractCode(cleanCode)?.let { "${it.nativeName} (${it.englishName})" } ?: cleanCode
                    onComplete(true, "Staged OCR pack $cleanCode.traineddata ($specName)")
                } else {
                    onComplete(false, "Could not download $cleanCode.traineddata — check network or stage into Senvia/Models/OCR/tessdata")
                }
            } catch (t: Throwable) {
                onComplete(false, "OCR pack error ($cleanCode): ${t.message}")
            }
        }, "senvia-ocr-pack-$cleanCode").apply { isDaemon = true; start() }
    }

    fun showOcrLanguagePacksDialog(
        activity: Activity,
        onChanged: (() -> Unit)? = null,
    ) {
        val currentPref = SenviaLocaleManager.preferredOcrTesseractCode(activity)
        val bilingual = SenviaLocaleManager.ocrBilingualWithEnglish(activity)
        val installed = installedOcrPacks(activity)

        val entries = buildList {
            val biMark = if (bilingual) "[ON]" else "[OFF]"
            add("$biMark Bilingual + English Mode (<lang>+eng when eng.traineddata is staged)" to "__TOGGLE_BILINGUAL__")
            add("Download ALL 5 European Packs (eng, spa, fra, deu, por, ita)" to "__PACK_EU__")
            add("Download East Asian Packs (jpn, kor, chi_sim, chi_tra)" to "__PACK_EA__")
            add("Download MENA / South Asian / Slavic Packs (ara, hin, rus)" to "__PACK_MENA__")
            for (spec in SenviaLocaleManager.ALL_LANGUAGES) {
                val tCode = spec.tesseractCode
                val isCur = tCode == currentPref
                val isInst = tCode in installed
                val mark = if (isCur) "● " else "○ "
                val st = if (isInst) "[READY]" else "[GET]"
                add("$mark${spec.nativeName} (${spec.englishName}) — $tCode.traineddata $st" to tCode)
            }
        }

        SenviaSafeUi.showDialogSafely(activity) { b ->
            b.setTitle("Tesseract OCR Language Packs (${installed.size}/13 Ready)")
                .setItems(entries.map { it.first }.toTypedArray()) { _, which ->
                val action = entries.getOrNull(which)?.second ?: return@setItems
                when (action) {
                    "__TOGGLE_BILINGUAL__" -> {
                        val next = !bilingual
                        SenviaLocaleManager.setOcrBilingualWithEnglish(activity, next)
                        Toast.makeText(activity, "OCR Bilingual +eng mode: ${if (next) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
                        onChanged?.invoke()
                    }
                    "__PACK_EU__" -> batchInstallPacks(activity, listOf("eng", "spa", "fra", "deu", "por", "ita"), onChanged)
                    "__PACK_EA__" -> batchInstallPacks(activity, listOf("jpn", "kor", "chi_sim", "chi_tra"), onChanged)
                    "__PACK_MENA__" -> batchInstallPacks(activity, listOf("ara", "hin", "rus"), onChanged)
                    else -> {
                        SenviaLocaleManager.setPreferredOcrTesseractCode(activity, action)
                        if (action in installed && locateTesseractBinary(activity) != null) {
                            Toast.makeText(activity, "Active OCR language set to $action", Toast.LENGTH_SHORT).show()
                            onChanged?.invoke()
                        } else {
                            Toast.makeText(activity, "Downloading $action.traineddata...", Toast.LENGTH_SHORT).show()
                            installOcrLanguagePackAsync(activity, action, alsoEnsureCli = true) { _, msg ->
                                SenviaSafeUi.runOnUiIfAlive(activity, "SenviaOcrEngine#installPack") {
                                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                                    onChanged?.invoke()
                                }
                            }
                        }
                    }
                }
            }
                .setNegativeButton("Close", null)
        }
    }

    private fun batchInstallPacks(activity: Activity, codes: List<String>, onChanged: (() -> Unit)?) {
        Toast.makeText(activity, "Downloading ${codes.size} OCR packs (${codes.joinToString(",")})...", Toast.LENGTH_SHORT).show()
        Thread({
            var okCount = 0
            for (c in codes) {
                val latch = java.util.concurrent.CountDownLatch(1)
                installOcrLanguagePackAsync(activity, c, alsoEnsureCli = (c == codes.first())) { ok, _ ->
                    if (ok) okCount++
                    latch.countDown()
                }
                latch.await(90, TimeUnit.SECONDS)
            }
            SenviaSafeUi.runOnUiIfAlive(activity, "SenviaOcrEngine#batchInstall") {
                Toast.makeText(activity, "Staged $okCount/${codes.size} Tesseract OCR language packs", Toast.LENGTH_LONG).show()
                onChanged?.invoke()
            }
        }, "senvia-ocr-batch").apply { isDaemon = true; start() }
    }

    fun runOcrAsync(
        context: Context,
        sourceFile: File,
        lang: String = "",
        onProgress: ((String) -> Unit)? = null,
        onComplete: (OcrResult) -> Unit,
    ) {
        val appCtx = context.applicationContext
        Thread({
            val parentDir = sourceFile.parentFile ?: appCtx.cacheDir
            val outFile = File(parentDir, "${sourceFile.nameWithoutExtension}_ocr.txt")
            if (!sourceFile.isFile) {
                onComplete(OcrResult(false, "File not found: ${sourceFile.absolutePath}", "none", outFile))
                return@Thread
            }

            val primaryCode = effectiveOcrPrimaryCode(appCtx, lang)
            val bin = locateTesseractBinary(appCtx)
            val tessDir = locateTessdataDirForLang(appCtx, primaryCode)
            if (bin == null || tessDir == null) {
                val missingWhat = when {
                    bin == null && tessDir == null -> "Tesseract ARM64 binary and $primaryCode.traineddata"
                    bin == null -> "Tesseract ARM64 CLI binary (install via Cfg -> Modular Components or Termux `pkg install tesseract`)"
                    else -> "$primaryCode.traineddata language model"
                }
                val opticalReport = analyzeBitmapOpticalGlyphRegions(sourceFile)
                val guidance = buildString {
                    if (opticalReport.isNotBlank()) {
                        appendLine(opticalReport)
                        appendLine()
                    }
                    appendLine("# Tesseract OCR Diagnostic — ${sourceFile.name}")
                    appendLine("Target OCR Language: $primaryCode")
                    appendLine("Missing: $missingWhat")
                    appendLine()
                    appendLine("1. Tap 'Install OCR Pack ($primaryCode)' when prompted (or open Cfg -> Section 0A / Section 5 to stage tessdata_fast models).")
                    appendLine("2. If using Termux alongside SenviaOS, run: `pkg install -y tesseract` — SenviaOS auto-discovers Termux's binary & tessdata.")
                }
                onComplete(
                    OcrResult(
                        ok = opticalReport.isNotBlank(),
                        extractedText = guidance,
                        backendUsed = if (opticalReport.isNotBlank()) "in-process-optical-glyph-analyzer" else "unprovisioned",
                        suggestedOutFile = outFile,
                        needsProvisioning = true,
                        missingTesseractCode = primaryCode,
                    )
                )
                return@Thread
            }

            // Build effective `-l` language expression (e.g. `jpn+eng` when bilingual mode is active and both reside in tessDir)
            val hasEngInSameDir = File(tessDir, "eng.traineddata").let { it.isFile && it.length() > 64_000L }
            val effectiveLangFlag = if (
                "+" in lang && lang.isNotBlank()
            ) {
                lang
            } else if (
                primaryCode != "eng" && SenviaLocaleManager.ocrBilingualWithEnglish(appCtx) && hasEngInSameDir
            ) {
                "$primaryCode+eng"
            } else {
                primaryCode
            }

            try {
                val ext = sourceFile.extension.lowercase(Locale.US)
                if (ext == "pdf") {
                    onProgress?.invoke("Rendering PDF pages via PdfRenderer for Tesseract OCR ($effectiveLangFlag)...")
                    val pdfText = runPdfOcr(appCtx, sourceFile, bin, tessDir, effectiveLangFlag, onProgress)
                    onComplete(
                        OcrResult(
                            ok = pdfText.isNotBlank(),
                            extractedText = pdfText.ifBlank { "(No recognizable text detected across PDF pages)" },
                            backendUsed = "Tesseract (${bin.name} • -l $effectiveLangFlag) + PdfRenderer",
                            suggestedOutFile = outFile,
                        )
                    )
                } else {
                    onProgress?.invoke("Preprocessing image contrast & running Tesseract (-l $effectiveLangFlag)...")
                    val stagedImg = preprocessImageForOcr(appCtx, sourceFile) ?: sourceFile
                    val (ok, textOut) = invokeTesseractOnImage(appCtx, bin, tessDir, stagedImg, effectiveLangFlag)
                    if (stagedImg.absolutePath != sourceFile.absolutePath) {
                        runCatching { stagedImg.delete() }
                    }
                    SenviaActivityLog.emit(
                        SenviaActivityLog.Tag.STAGE,
                        "OCR ${sourceFile.name} [-l $effectiveLangFlag] -> ${if (ok) "${textOut.length} chars" else "failed"}",
                    )
                    onComplete(
                        OcrResult(
                            ok = ok && textOut.isNotBlank(),
                            extractedText = textOut.ifBlank { "(No text detected in ${sourceFile.name})" },
                            backendUsed = "Tesseract (${bin.name} • -l $effectiveLangFlag)",
                            suggestedOutFile = outFile,
                        )
                    )
                }
            } catch (t: Throwable) {
                onComplete(
                    OcrResult(
                        ok = false,
                        extractedText = "OCR error on ${sourceFile.name}: ${t.message}",
                        backendUsed = "error",
                        suggestedOutFile = outFile,
                    )
                )
            }
        }, "senvia-tesseract-ocr").apply { isDaemon = true; start() }
    }

    private fun runPdfOcr(
        context: Context,
        pdfFile: File,
        bin: File,
        tessDir: File,
        lang: String,
        onProgress: ((String) -> Unit)?,
    ): String {
        val sb = StringBuilder()
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd.use { desc ->
            PdfRenderer(desc).use { renderer ->
                val pageCap = renderer.pageCount.coerceAtMost(16)
                for (pageIdx in 0 until pageCap) {
                    onProgress?.invoke("OCR scanning PDF page ${pageIdx + 1} / $pageCap ($lang)...")
                    renderer.openPage(pageIdx).use { page ->
                        val scale = 2.2f
                        val w = (page.width * scale).toInt().coerceIn(320, 2400)
                        val h = (page.height * scale).toInt().coerceIn(320, 3200)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        val tmpPng = File(context.cacheDir, "senvia_ocr_pdf_p${pageIdx}.png")
                        FileOutputStream(tmpPng).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 100, fos) }
                        bmp.recycle()
                        val (_, pTxt) = invokeTesseractOnImage(context, bin, tessDir, tmpPng, lang)
                        runCatching { tmpPng.delete() }
                        if (pTxt.isNotBlank()) {
                            sb.appendLine("--- Page ${pageIdx + 1} ---")
                            sb.appendLine(pTxt.trim())
                            sb.appendLine()
                        }
                    }
                }
                if (renderer.pageCount > pageCap) {
                    sb.appendLine("(Stopped after first $pageCap of ${renderer.pageCount} pages)")
                }
            }
        }
        return sb.toString().trim()
    }

    private fun preprocessImageForOcr(context: Context, srcFile: File): File? = runCatching {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(srcFile.absolutePath, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        var sample = 1
        while (boundsOpts.outWidth / sample > 2600 || boundsOpts.outHeight / sample > 2600) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawBmp = BitmapFactory.decodeFile(srcFile.absolutePath, decodeOpts) ?: return null
        val outBmp = Bitmap.createBitmap(rawBmp.width, rawBmp.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        canvas.drawColor(Color.WHITE)

        // High-contrast grayscale matrix (1.28x contrast boost around mid-gray) for crisp glyph edges
        val contrast = 1.28f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val grayMatrix = ColorMatrix().apply { setSaturation(0f) }
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        grayMatrix.postConcat(contrastMatrix)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(grayMatrix)
        }
        canvas.drawBitmap(rawBmp, 0f, 0f, paint)
        rawBmp.recycle()

        val outPng = File(context.cacheDir, "senvia_ocr_prep_${System.nanoTime() and 0xFFFF}.png")
        FileOutputStream(outPng).use { fos ->
            outBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        outBmp.recycle()
        outPng
    }.getOrNull()

    private fun invokeTesseractOnImage(
        context: Context,
        bin: File,
        tessDir: File,
        imageFile: File,
        lang: String,
    ): Pair<Boolean, String> {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        val ldPaths = listOf(
            runCatching { context.applicationInfo.nativeLibraryDir ?: "" }.getOrDefault(""),
            File(rtRoot, "lib").absolutePath,
            "/data/local/senvia/lib",
            "/data/data/com.termux/files/usr/lib",
        ).filter { it.isNotBlank() }.joinToString(":")

        val safeLang = lang.replace(Regex("[^a-zA-Z0-9_+]"), "").ifBlank { "eng" }
        val args = listOf(
            bin.absolutePath,
            imageFile.absolutePath,
            "stdout",
            "--tessdata-dir",
            tessDir.absolutePath,
            "-l",
            safeLang,
            "--psm",
            "3",
        )
        return try {
            val directAttempt = runCatching {
                val pb = ProcessBuilder(args)
                pb.environment()["LD_LIBRARY_PATH"] = ldPaths
                pb.environment()["TESSDATA_PREFIX"] = tessDir.absolutePath
                val p = pb.start()
                val outTxt = p.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText().trim() }
                val errTxt = p.errorStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText().trim() }
                p.waitFor(45, TimeUnit.SECONDS)
                Triple(p.exitValue() == 0 || outTxt.isNotEmpty(), outTxt, errTxt)
            }.getOrNull()
            val stderr = directAttempt?.third ?: "Direct exec blocked by Android 15/16 W^X policy"
            if (directAttempt != null && directAttempt.first) {
                true to directAttempt.second
            } else {
                // Root namespace fallback if Termux/Magisk binary needs su read access
                val qBin = bin.absolutePath.replace("'", "'\\''")
                val qImg = imageFile.absolutePath.replace("'", "'\\''")
                val qTd = tessDir.absolutePath.replace("'", "'\\''")
                val suCmd = "export LD_LIBRARY_PATH='$ldPaths'; export TESSDATA_PREFIX='$qTd'; '$qBin' '$qImg' stdout --tessdata-dir '$qTd' -l '$safeLang' --psm 3"
                val sp = ProcessBuilder("su", "-c", suCmd).start()
                val sOut = sp.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText().trim() }
                sp.waitFor(45, TimeUnit.SECONDS)
                if (sOut.isNotEmpty()) true to sOut else false to stderr
            }
        } catch (e: Throwable) {
            false to (e.message ?: "Failed launching tesseract")
        }
    }
}
