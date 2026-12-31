package com.senvia.workspace.docs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Base64
import android.view.GestureDetector
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.view.ViewOutlineProvider
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.crypto.Ark64UniversalFilePickerDialog
import com.senvia.workspace.crypto.SenviaArk64HighResOpticalEngine
import com.senvia.workspace.obd.CognitiveCoreObdGaugeTileView
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.ui.SenviaUiChrome
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.vision.AlpheuVisionBridge
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

object SenviaDocsAndRegistry {
    const val KIND_SHELL = "SHELL_OUTPUT_PAGE"
    const val KIND_MARKDOWN = "MARKDOWN_PAGE"
    const val KIND_WEB = "WEB_ENDPOINT_PAGE"
    const val KIND_WEBCAM = "WEBCAM_TILE"
    const val KIND_OBD = "OBD_TILE"
    const val KIND_SIMS = "SIMS_TILE"
    const val TILE_REGISTRY_SCHEMA_VERSION = 2
    const val MAX_TILES_PER_ROW = 5
    const val RESIZE_HANDLE_COUNT = 8

    private val KNOWN_TILE_KINDS = setOf(KIND_SHELL, KIND_MARKDOWN, KIND_WEB, KIND_WEBCAM, KIND_OBD, KIND_SIMS)
    private val DEFAULT_TRUSTED_HTTPS_HOSTS = setOf("images.wsdot.wa.gov")

    private const val SEED_PREFS = "senvia_custom_tile_seed"
    private const val KEY_SEEDED_V117 = "seeded_v117"
    private const val KEY_MIGRATED_INTERNAL_V130 = "migrated_internal_v2"
    private const val KEY_CLEAN_DEFAULT_STARTERS_V148 = "clean_default_starters_v148"
    private val DEFAULT_STARTER_TILE_IDS = setOf(
        "tile_i5_webcam",
        "tile_nuu_cores",
        "tile_ram_zram",
        "tile_llama_srv",
        "tile_guard_net",
        "tile_ear_grove",
        "tile_magisk_rt",
    )
    private const val WEB_HOST_TRUST_FILE = "senvia_web_tile_trusted_hosts.json"
    private const val SAMPLE_WSDOT_I5_BELLINGHAM = "https://images.wsdot.wa.gov/nw/005vc25382.jpg"
    private const val SAMPLE_SHELL_PAYLOAD = "cat /proc/loadavg; df -h /data"
    private const val SAMPLE_MARKDOWN_PAYLOAD = "/sdcard/Senvia/Grove/Scrolls/SCROLL_001.md"
    private const val SAMPLE_WEB_PAYLOAD = "http://127.0.0.1:8088"
    private const val SAMPLE_OBD_PAYLOAD = "obd://cockpit"
    private const val SAMPLE_SIMS_PAYLOAD = "sims://flight"
    private val PRESET_SAMPLE_PAYLOADS = setOf(
        SAMPLE_SIMS_PAYLOAD,
        SAMPLE_WSDOT_I5_BELLINGHAM,
        SAMPLE_SHELL_PAYLOAD,
        SAMPLE_MARKDOWN_PAYLOAD,
        SAMPLE_WEB_PAYLOAD,
        SAMPLE_OBD_PAYLOAD,
    )

    data class RegistryPersistenceResult(
        val ok: Boolean,
        val count: Int = 0,
        val message: String = "",
    )

    sealed class TileReadState {
        object Missing : TileReadState()
        data class Loaded(val tiles: List<CustomPageTile>) : TileReadState()
        data class Corrupted(val reason: String, val fallbackTiles: List<CustomPageTile>) : TileReadState()
    }

    data class WebUrlValidation(
        val allowed: Boolean,
        val normalizedUrl: String,
        val host: String,
        val isTrustedLoopbackOrigin: Boolean,
        val requiresHostApproval: Boolean,
        val reason: String,
    )

    @Volatile var lastRegistryDiagnostic: String = ""
        private set

    @Volatile var tileRegistryRevision: Long = 1L
        private set

    fun bumpTileRegistryRevision() {
        tileRegistryRevision += 1L
    }

    fun normalizeTileKind(rawKind: String?): String {
        val candidate = rawKind?.trim()?.uppercase(Locale.US).orEmpty()
        return if (candidate in KNOWN_TILE_KINDS) candidate else KIND_MARKDOWN
    }

    internal val camPool = Executors.newFixedThreadPool(2)
    @Volatile var webcamPollingPaused: Boolean = false
        private set
    @Volatile var activeMoveSourceTileId: String? = null
    @Volatile var activeResizeTileId: String? = null
    @Volatile var homeTapMoveArmed: Boolean = false

    data class WebcamFrameObservation(
        val bitmap: Bitmap,
        val perceptualHash64: Long,
        val deltaBits: Int,
        val motionPermille: Int,
        val motionQ16: Int,
        val motionDetected: Boolean,
    )

    data class CustomPageTile(
        val id: String,
        val title: String,
        val subtitle: String,
        val kind: String,
        val payload: String,
        val scaleFactor: Float = 1.0f,
        val contentZoom: Float = 1.0f,
        val panX: Float = 0.0f,
        val panY: Float = 0.0f,
    )

    fun setWebcamPollingPaused(paused: Boolean) {
        webcamPollingPaused = paused
    }

    fun prepareAuthenticatedWebcamUrl(rawUrl: String): Pair<String, String?> {
        val trimmed = rawUrl.trim()
        return runCatching {
            val parsed = URL(trimmed)
            val userInfo = parsed.userInfo
            if (userInfo.isNullOrEmpty()) {
                trimmed to null
            } else {
                val portPart = if (parsed.port != -1) ":${parsed.port}" else ""
                val sanitized = "${parsed.protocol}://${parsed.host}$portPart${parsed.file}"
                val b64 = Base64.encodeToString(userInfo.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
                sanitized to "Basic $b64"
            }
        }.getOrDefault(trimmed to null)
    }

    fun redactWebcamUrlForDisplay(rawUrl: String): String =
        rawUrl.trim().replace(Regex("(https?://[^/:@]+):[^@]+@"), "$1:***@")

    fun computePerceptualHash64(bmp: Bitmap): Long {
        val w = bmp.width
        val h = bmp.height
        if (w < 2 || h < 2) return 0L
        val lum = IntArray(9 * 8)
        for (r in 0 until 8) {
            val py = ((r * (h - 1)) / 7).coerceIn(0, h - 1)
            for (c in 0 until 9) {
                val px = ((c * (w - 1)) / 8).coerceIn(0, w - 1)
                val argb = bmp.getPixel(px, py)
                val red = (argb ushr 16) and 0xFF
                val grn = (argb ushr 8) and 0xFF
                val blu = argb and 0xFF
                lum[r * 9 + c] = (red * 77 + grn * 150 + blu * 29) ushr 8
            }
        }
        var hash = 0L
        var bit = 0
        for (r in 0 until 8) {
            val rowOff = r * 9
            for (c in 0 until 8) {
                if (lum[rowOff + c] > lum[rowOff + c + 1]) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    fun evaluateFrameLineageDelta(bmp: Bitmap, prevHash64: Long?): WebcamFrameObservation {
        val curHash = computePerceptualHash64(bmp)
        val deltaBits = if (prevHash64 == null) 0 else java.lang.Long.bitCount(prevHash64 xor curHash)
        val motionPerm = (deltaBits * 1000) / 64
        val motionQ16 = (deltaBits shl 16) / 64
        return WebcamFrameObservation(
            bitmap = bmp,
            perceptualHash64 = curHash,
            deltaBits = deltaBits,
            motionPermille = motionPerm,
            motionQ16 = motionQ16,
            motionDetected = prevHash64 != null && deltaBits >= 6,
        )
    }

    const val DOC_ASSET_HERITAGE_COVENANT = "docs/man/potos_heritage_covenant.7.txt"
    const val DOC_ASSET_HERITAGE_SOURCES = "docs/man/potos_heritage_sources.7.txt"
    const val DOC_ASSET_CREDITS = "docs/man/credits.7.txt"
    const val DOC_MAN_WORLD_ATLAS = "docs/man/world_atlas_navigation.7.txt"

    private val DOC_TABS = listOf(
        "MAN(1) SENVIA" to "docs/man/senvia.1.txt",
        "USER GUIDE (v1.8.6)" to "docs/man/user_guide.7.txt",
        "MAN(7) WORLD ATLAS & NAV" to DOC_MAN_WORLD_ATLAS,
        "HERITAGE COVENANT" to DOC_ASSET_HERITAGE_COVENANT,
        "HERITAGE SOURCES" to DOC_ASSET_HERITAGE_SOURCES,
        "MAN(7) POTOS BIOMETRICS" to "docs/man/potos_biometrics.7.txt",
        "POTOS GAP REGISTRY" to "docs/man/potos_gap_registry.7.txt",
        "MAN(7) BRAILLE & BLIND IO" to "docs/man/braille_comms.7.txt",
        "CREDITS" to DOC_ASSET_CREDITS,
        "MAN(8) GUARD" to "docs/man/guard.8.txt",
        "MAN(1) EAR/MIDI" to "docs/man/engine_ear.1.txt",
        "MAN(7) MUSIC MASTERS" to "docs/man/music_masters.7.txt",
        "MAN(7) CAD & DESIGN MASTERS" to "docs/man/cad_masters.7.txt",
        "MAN(7) ARTS, SCIENCES & ENG" to "docs/man/masters_arts_sciences.7.txt",
        "MAN(7) FIELD GUIDES & HERITAGE" to "docs/man/field_guides.7.txt",
        "MAN(7) VISUAL HERITAGE ARCHIVE" to "docs/man/visual_heritage.7.txt",
        "MAN(7) SHINBASHIRA & CORE VM" to "docs/man/shinbashira_core.7.txt",
        "MAN(7) REGISTRY" to "docs/man/senvia_registry.7.txt",
        "LANGUAGES" to "docs/man/languages_reference.txt",
        "LICENSES" to "docs/licenses/THIRD_PARTY_AND_LANG_LICENSES.txt",
    )

    /**
     * Authoritative custom tile registry lives strictly inside app-private internal storage (`filesDir`).
     * Shared external storage (`/sdcard/Senvia/Config/`) is used only for explicit Import / Export.
     */
    fun registryFile(context: Context): File =
        File(context.applicationContext.filesDir, "senvia_custom_pages.json")

    fun savedVaultFile(context: Context): File =
        File(context.applicationContext.filesDir, "senvia_saved_tiles_vault.json")

    fun externalImportExportDir(): File =
        File(Environment.getExternalStorageDirectory(), "Senvia/Config")

    fun externalRegistryExportFile(): File =
        File(externalImportExportDir(), "senvia_custom_pages.json")

    fun externalVaultExportFile(): File =
        File(externalImportExportDir(), "senvia_saved_tiles_vault.json")

    private fun parseTileArrayStrict(rawJson: String): List<CustomPageTile> {
        val trimmed = rawJson.trim()
        val arr = if (trimmed.startsWith("{")) {
            JSONObject(trimmed).getJSONArray("tiles")
        } else {
            JSONArray(trimmed)
        }
        val out = ArrayList<CustomPageTile>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val idVal = o.optString("id", "").trim()
            val titleVal = o.optString("title", "").trim()
            if (idVal.isEmpty() || titleVal.isEmpty()) continue
            out.add(
                CustomPageTile(
                    id = idVal,
                    title = titleVal,
                    subtitle = o.optString("subtitle", "STATIC").trim().ifEmpty { "STATIC" },
                    kind = normalizeTileKind(o.optString("kind", KIND_MARKDOWN)),
                    payload = o.optString("payload", ""),
                    scaleFactor = o.optDouble("scaleFactor", 1.0).toFloat().coerceIn(0.60f, 2.50f),
                    contentZoom = o.optDouble("contentZoom", 1.0).toFloat().coerceIn(1.0f, 4.0f),
                    panX = o.optDouble("panX", 0.0).toFloat().coerceIn(-1.0f, 1.0f),
                    panY = o.optDouble("panY", 0.0).toFloat().coerceIn(-1.0f, 1.0f),
                )
            )
        }
        return out
    }

    private fun readTileFileState(file: File): TileReadState {
        if (!file.isFile) return TileReadState.Missing
        val primaryAttempt = runCatching {
            val raw = file.readText(StandardCharsets.UTF_8)
            if (raw.isBlank()) emptyList() else parseTileArrayStrict(raw)
        }
        if (primaryAttempt.isSuccess) {
            return TileReadState.Loaded(primaryAttempt.getOrDefault(emptyList()))
        }
        val errMsg = primaryAttempt.exceptionOrNull()?.message ?: "Malformed tile JSON"
        val bakFile = File(file.parentFile, "${file.name}.bak")
        val fallback = if (bakFile.isFile) {
            runCatching { parseTileArrayStrict(bakFile.readText(StandardCharsets.UTF_8)) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        lastRegistryDiagnostic = "Corrupted ${file.name}: $errMsg"
        return TileReadState.Corrupted(errMsg, fallback)
    }

    private fun serializeTileList(tiles: List<CustomPageTile>): String {
        val arr = JSONArray()
        for (item in tiles) {
            arr.put(
                JSONObject().apply {
                    put("schemaVersion", TILE_REGISTRY_SCHEMA_VERSION)
                    put("id", item.id)
                    put("title", item.title)
                    put("subtitle", item.subtitle)
                    put("kind", normalizeTileKind(item.kind))
                    put("payload", item.payload)
                    put("scaleFactor", ((item.scaleFactor.coerceIn(0.60f, 2.50f) * 100f).roundToInt() / 100.0))
                    put("contentZoom", ((item.contentZoom.coerceIn(1.0f, 4.0f) * 100f).roundToInt() / 100.0))
                    put("panX", ((item.panX.coerceIn(-1.0f, 1.0f) * 100f).roundToInt() / 100.0))
                    put("panY", ((item.panY.coerceIn(-1.0f, 1.0f) * 100f).roundToInt() / 100.0))
                }
            )
        }
        return arr.toString(2) + "\n"
    }

    @Synchronized
    private fun writeJsonAtomically(targetFile: File, serializedJson: String, preserveCorruptTarget: Boolean = true): RegistryPersistenceResult {
        val parent = targetFile.parentFile ?: return RegistryPersistenceResult(false, 0, "Invalid target path")
        if (!parent.isDirectory && !parent.mkdirs()) {
            return RegistryPersistenceResult(false, 0, "Unable to create directory ${parent.name}")
        }
        if (preserveCorruptTarget && targetFile.isFile) {
            val curState = readTileFileState(targetFile)
            if (curState is TileReadState.Corrupted) {
                val corruptCopy = File(parent, "${targetFile.name}.corrupt")
                runCatching { targetFile.copyTo(corruptCopy, overwrite = true) }
            } else if (curState is TileReadState.Loaded) {
                val bak = File(parent, "${targetFile.name}.bak")
                runCatching { targetFile.copyTo(bak, overwrite = true) }
            }
        }
        val tmp = File(parent, "${targetFile.name}.tmp")
        return runCatching {
            val bytes = serializedJson.toByteArray(StandardCharsets.UTF_8)
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            val renamed = tmp.renameTo(targetFile)
            val verified = if (renamed) {
                targetFile.isFile && targetFile.length() == bytes.size.toLong()
            } else {
                FileOutputStream(targetFile).use { fos ->
                    fos.write(bytes)
                    fos.fd.sync()
                }
                tmp.delete()
                targetFile.isFile && targetFile.length() == bytes.size.toLong()
            }
            if (verified) {
                bumpTileRegistryRevision()
                RegistryPersistenceResult(true, 0, "Saved ${targetFile.name}")
            } else {
                RegistryPersistenceResult(false, 0, "Atomic rename/verify failed for ${targetFile.name}")
            }
        }.getOrElse { err ->
            runCatching { tmp.delete() }
            RegistryPersistenceResult(false, 0, "Persistence failure (${targetFile.name}): ${err.message}")
        }
    }

    @Synchronized
    private fun migrateLegacyExternalIfNeeded(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(SEED_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MIGRATED_INTERNAL_V130, false)) return
        val internalReg = registryFile(context)
        val legacyExtReg = externalRegistryExportFile()
        if (!internalReg.isFile && legacyExtReg.isFile) {
            runCatching {
                val migrated = parseTileArrayStrict(legacyExtReg.readText(StandardCharsets.UTF_8))
                if (migrated.isNotEmpty()) {
                    // Migrated external tiles never receive automatic shell/web execution trust
                    for (t in migrated) ShellTileRunner.revokeTileTrust(context, t.id)
                    writeJsonAtomically(internalReg, serializeTileList(migrated), preserveCorruptTarget = false)
                }
            }
        }
        val internalVault = savedVaultFile(context)
        val legacyExtVault = externalVaultExportFile()
        if (!internalVault.isFile && legacyExtVault.isFile) {
            runCatching {
                val migratedVault = parseTileArrayStrict(legacyExtVault.readText(StandardCharsets.UTF_8))
                if (migratedVault.isNotEmpty()) {
                    for (t in migratedVault) ShellTileRunner.revokeTileTrust(context, t.id)
                    writeJsonAtomically(internalVault, serializeTileList(migratedVault), preserveCorruptTarget = false)
                }
            }
        }
        prefs.edit().putBoolean(KEY_MIGRATED_INTERNAL_V130, true).apply()
    }

    @Synchronized
    private fun pruneAutoSeededStarterTilesOnceV148(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(SEED_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_CLEAN_DEFAULT_STARTERS_V148, false)) return
        val f = registryFile(context)
        if (f.isFile) {
            val st = readTileFileState(f)
            if (st is TileReadState.Loaded && st.tiles.isNotEmpty()) {
                val onlyStockStarters = st.tiles.all { it.id in DEFAULT_STARTER_TILE_IDS }
                if (onlyStockStarters) {
                    writeJsonAtomically(f, serializeTileList(emptyList()))
                    homeTapMoveArmed = false
                    activeMoveSourceTileId = null
                    activeResizeTileId = null
                }
            }
        }
        prefs.edit().putBoolean(KEY_CLEAN_DEFAULT_STARTERS_V148, true).apply()
    }

    fun ensureStarterTilesSeeded(context: Context) {
        migrateLegacyExternalIfNeeded(context)
        pruneAutoSeededStarterTilesOnceV148(context)
        // Clean installs intentionally start with 0 custom tiles on the Home screen.
        // Optional starter diagnostic tiles remain available on demand in Cfg -> Section 0B.
    }

    fun seedStarterTiles(context: Context, overwrite: Boolean): Int {
        migrateLegacyExternalIfNeeded(context)
        val f = registryFile(context)
        if (f.isFile && !overwrite) return listCustomTiles(context).size
        return runCatching {
            val raw = context.applicationContext.assets.open("config/senvia_custom_pages.json")
                .bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val parsed = parseTileArrayStrict(raw)
            val res = writeJsonAtomically(f, serializeTileList(parsed))
            if (res.ok) {
                // Bundled starter tiles from APK assets are pre-vetted
                for (t in parsed) {
                    if (t.kind == KIND_SHELL) {
                        ShellTileRunner.grantTileTrust(context, t.id, t.kind, t.payload)
                    }
                }
                context.applicationContext.getSharedPreferences(SEED_PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_SEEDED_V117, true).apply()
                parsed.size
            } else {
                0
            }
        }.getOrDefault(0)
    }

    fun listCustomTiles(context: Context): List<CustomPageTile> {
        ensureStarterTilesSeeded(context)
        return when (val st = readTileFileState(registryFile(context))) {
            is TileReadState.Missing -> emptyList()
            is TileReadState.Loaded -> st.tiles
            is TileReadState.Corrupted -> st.fallbackTiles
        }
    }

    fun listSavedVaultTiles(context: Context): List<CustomPageTile> {
        migrateLegacyExternalIfNeeded(context)
        return when (val st = readTileFileState(savedVaultFile(context))) {
            is TileReadState.Missing -> emptyList()
            is TileReadState.Loaded -> st.tiles
            is TileReadState.Corrupted -> st.fallbackTiles
        }
    }

    private fun readEditableTilesOrAbortOnUnbackedCorruption(file: File): List<CustomPageTile>? {
        return when (val st = readTileFileState(file)) {
            is TileReadState.Missing -> emptyList()
            is TileReadState.Loaded -> st.tiles
            is TileReadState.Corrupted -> if (st.fallbackTiles.isNotEmpty()) st.fallbackTiles else null
        }
    }

    @Synchronized
    fun writeAllTiles(context: Context, tiles: List<CustomPageTile>): Boolean {
        val sanitized = tiles.map { it.copy(kind = normalizeTileKind(it.kind)) }
        val res = writeJsonAtomically(registryFile(context), serializeTileList(sanitized))
        if (!res.ok) lastRegistryDiagnostic = res.message
        return res.ok
    }

    @Synchronized
    fun writeSavedVaultTiles(context: Context, tiles: List<CustomPageTile>): Boolean {
        val sanitized = tiles.map { it.copy(kind = normalizeTileKind(it.kind)) }
        val res = writeJsonAtomically(savedVaultFile(context), serializeTileList(sanitized))
        if (!res.ok) lastRegistryDiagnostic = res.message
        return res.ok
    }

    @Synchronized
    fun exportTilesToExternalConfig(context: Context): RegistryPersistenceResult {
        val active = listCustomTiles(context)
        val vault = listSavedVaultTiles(context)
        val regRes = writeJsonAtomically(externalRegistryExportFile(), serializeTileList(active), preserveCorruptTarget = false)
        if (!regRes.ok) return regRes
        val vaultRes = writeJsonAtomically(externalVaultExportFile(), serializeTileList(vault), preserveCorruptTarget = false)
        if (!vaultRes.ok) return vaultRes
        return RegistryPersistenceResult(true, active.size, "Exported ${active.size} active + ${vault.size} vault tile(s) to Senvia/Config")
    }

    fun isTilePackJson(rawText: String): Boolean {
        val trimmed = rawText.trim()
        if (!trimmed.startsWith("{")) return false
        return runCatching {
            val obj = JSONObject(trimmed)
            val schema = obj.optString("schema", "")
            schema.startsWith("senvia.tile_pack", ignoreCase = true) ||
                (obj.has("tiles") && obj.optJSONArray("tiles") != null)
        }.getOrDefault(false)
    }

    private fun trustSafeWebcamOrWebHost(context: Context, rawUrl: String): String? {
        val candidate = rawUrl.trim()
        val low = candidate.lowercase(Locale.US)
        for (blocked in listOf("javascript:", "data:", "file:", "content:", "intent:", "blob:", "vbscript:", "about:")) {
            if (low.startsWith(blocked)) return null
        }
        val parsed = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase(Locale.US).orEmpty()
        if (scheme != "https" && scheme != "http") return null
        val host = parsed.host?.trim()?.lowercase(Locale.US).orEmpty()
        if (host.isEmpty()) return null
        addTrustedWebHost(context, host)
        return host
    }

    @Synchronized
    fun importTilePackJson(
        context: Context,
        jsonText: String,
        sourceLabel: String = "Tile Pack",
    ): RegistryPersistenceResult {
        val obj = runCatching { JSONObject(jsonText.trim()) }.getOrElse {
            return RegistryPersistenceResult(false, 0, "Tile pack JSON invalid: ${it.message}")
        }
        val arr = obj.optJSONArray("tiles")
            ?: return RegistryPersistenceResult(false, 0, "Tile pack missing 'tiles' array")
        val packTitle = obj.optString("title", sourceLabel).ifBlank { sourceLabel }
        val defaultKind = obj.optString("tile_type", KIND_WEBCAM).trim().uppercase(Locale.US)
            .let { if (it in KNOWN_TILE_KINDS) it else KIND_WEBCAM }

        val incoming = ArrayList<CustomPageTile>(arr.length())
        var trustedHosts = 0
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rawKind = item.optString("kind", item.optString("tile_type", defaultKind))
                .trim().uppercase(Locale.US)
            val kind = if (rawKind in KNOWN_TILE_KINDS) rawKind else defaultKind
            val rawId = item.optString("id", "").trim()
            val title = item.optString("label", item.optString("title", "")).trim()
                .ifEmpty { "Tile ${i + 1}" }
            val subtitle = item.optString("region", item.optString("subtitle", packTitle)).trim()
                .ifEmpty { packTitle }
            val payload = item.optString("url", item.optString("payload", "")).trim()
            if (payload.isEmpty()) continue

            if (kind == KIND_WEBCAM || kind == KIND_WEB) {
                val host = trustSafeWebcamOrWebHost(context, payload) ?: continue
                if (host.isNotEmpty()) trustedHosts++
            }
            val safeId = (if (rawId.isNotEmpty()) rawId else "tile_pack_${i + 1}")
                .replace(Regex("[^A-Za-z0-9_-]"), "_")
            if (kind == KIND_SHELL) {
                ShellTileRunner.revokeTileTrust(context, safeId)
            }
            incoming.add(
                CustomPageTile(
                    id = safeId,
                    title = title,
                    subtitle = subtitle,
                    kind = kind,
                    payload = payload,
                    scaleFactor = item.optDouble("scaleFactor", 1.0).toFloat().coerceIn(0.65f, 1.85f),
                    contentZoom = item.optDouble("contentZoom", 1.0).toFloat().coerceIn(0.6f, 2.6f),
                    panX = item.optDouble("panX", 0.0).toFloat().coerceIn(-1.5f, 1.5f),
                    panY = item.optDouble("panY", 0.0).toFloat().coerceIn(-1.5f, 1.5f),
                )
            )
        }
        if (incoming.isEmpty()) {
            return RegistryPersistenceResult(false, 0, "No valid tiles found in $packTitle")
        }

        val merged = LinkedHashMap<String, CustomPageTile>()
        for (existing in listCustomTiles(context)) {
            merged[existing.id] = existing
        }
        for (tile in incoming) {
            merged[tile.id] = tile
        }
        val finalList = merged.values.toList()
        val saved = writeAllTiles(context, finalList)
        return if (saved) {
            RegistryPersistenceResult(
                ok = true,
                count = incoming.size,
                message = "Integrated ${incoming.size} tile(s) from $packTitle ($trustedHosts host(s) trusted, ${finalList.size} total active)",
            )
        } else {
            RegistryPersistenceResult(false, 0, lastRegistryDiagnostic.ifBlank { "Failed to persist tile pack" })
        }
    }

    @Synchronized
    fun importTilePackFile(context: Context, file: File): RegistryPersistenceResult {
        if (!file.isFile) {
            return RegistryPersistenceResult(false, 0, "Tile pack file not found: ${file.name}")
        }
        val lower = file.name.lowercase(Locale.US)
        if (lower.endsWith(".png")) {
            val dec = SenviaArk64HighResOpticalEngine.decodeHdPngFile(file)
            if (!dec.ok) {
                return RegistryPersistenceResult(false, 0, "Could not decode ARK-64 tile pack: ${dec.message}")
            }
            val text = String(dec.payloadBytes, StandardCharsets.UTF_8)
            return if (isTilePackJson(text)) {
                importTilePackJson(context, text, dec.fileName.ifBlank { file.name })
            } else {
                RegistryPersistenceResult(false, 0, "Decoded ${dec.fileName.ifBlank { file.name }}, but it is not a senvia.tile_pack.v1 JSON")
            }
        }
        val text = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrElse {
            return RegistryPersistenceResult(false, 0, "Read failed: ${it.message}")
        }
        if (isTilePackJson(text)) {
            return importTilePackJson(context, text, file.name)
        }
        val parsedAttempt = runCatching { parseTileArrayStrict(text) }
        if (parsedAttempt.isFailure) {
            return RegistryPersistenceResult(false, 0, "Import rejected — invalid JSON: ${parsedAttempt.exceptionOrNull()?.message}")
        }
        val imported = parsedAttempt.getOrDefault(emptyList())
        for (t in imported) {
            if (t.kind == KIND_SHELL) {
                ShellTileRunner.revokeTileTrust(context, t.id)
            } else if (t.kind == KIND_WEBCAM || t.kind == KIND_WEB) {
                trustSafeWebcamOrWebHost(context, t.payload)
            }
        }
        val saved = writeAllTiles(context, imported)
        return if (saved) {
            RegistryPersistenceResult(true, imported.size, "Imported ${imported.size} tile(s) from ${file.name}")
        } else {
            RegistryPersistenceResult(false, 0, lastRegistryDiagnostic.ifBlank { "Failed to persist imported tiles" })
        }
    }

    @Synchronized
    fun importBundledWebcamTilePack(context: Context): RegistryPersistenceResult {
        val assetPath = "ark64_examples/webcams_tile_pack_256px_f1of1.ark64.png"
        val pngBytes = runCatching {
            context.applicationContext.assets.open(assetPath).use { it.readBytes() }
        }.getOrElse {
            return RegistryPersistenceResult(false, 0, "Bundled webcam tile pack asset missing: ${it.message}")
        }
        val dec = SenviaArk64HighResOpticalEngine.decodeHdPng(pngBytes)
        if (!dec.ok) {
            return RegistryPersistenceResult(false, 0, "Bundled webcam pack decode error: ${dec.message}")
        }
        val jsonText = String(dec.payloadBytes, StandardCharsets.UTF_8)
        return importTilePackJson(context, jsonText, "Popular Public Webcams Pack")
    }

    @Synchronized
    fun importTilesFromExternalConfig(context: Context): RegistryPersistenceResult {
        val extFile = externalRegistryExportFile()
        if (!extFile.isFile) {
            return RegistryPersistenceResult(false, 0, "No senvia_custom_pages.json found in Senvia/Config")
        }
        return importTilePackFile(context, extFile)
    }

    private fun trustedWebHostsFile(context: Context): File =
        File(context.applicationContext.filesDir, WEB_HOST_TRUST_FILE)

    @Synchronized
    fun listUserTrustedWebHosts(context: Context): Set<String> {
        val f = trustedWebHostsFile(context)
        if (!f.isFile) return emptySet()
        return runCatching {
            val arr = JSONObject(f.readText(StandardCharsets.UTF_8)).optJSONArray("hosts") ?: JSONArray()
            val out = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val h = arr.optString(i, "").trim().lowercase(Locale.US)
                if (h.isNotEmpty()) out.add(h)
            }
            out
        }.getOrDefault(emptySet())
    }

    @Synchronized
    fun addTrustedWebHost(context: Context, rawHost: String): Boolean {
        val norm = rawHost.trim().lowercase(Locale.US)
        if (norm.isEmpty()) return false
        val updated = LinkedHashSet(listUserTrustedWebHosts(context)).apply { add(norm) }
        val root = JSONObject().apply {
            put("schemaVersion", 1)
            put("hosts", JSONArray(updated.toList()))
        }
        return writeJsonAtomically(trustedWebHostsFile(context), root.toString(2) + "\n", preserveCorruptTarget = false).ok
    }

    fun validateWebTileUrl(context: Context, rawPayload: String): WebUrlValidation {
        val candidate = rawPayload.trim().ifEmpty { SAMPLE_WEB_PAYLOAD }
        val low = candidate.lowercase(Locale.US)
        for (blockedPrefix in listOf("javascript:", "data:", "file:", "content:", "intent:", "blob:", "vbscript:", "about:")) {
            if (low.startsWith(blockedPrefix)) {
                return WebUrlValidation(
                    allowed = false,
                    normalizedUrl = "",
                    host = "",
                    isTrustedLoopbackOrigin = false,
                    requiresHostApproval = false,
                    reason = "Blocked unsafe URI scheme (${blockedPrefix.removeSuffix(":")})",
                )
            }
        }
        val parsed = runCatching { URI(candidate) }.getOrNull()
            ?: return WebUrlValidation(false, "", "", false, false, "Malformed URL syntax")
        val scheme = parsed.scheme?.lowercase(Locale.US).orEmpty()
        val host = parsed.host?.trim()?.lowercase(Locale.US).orEmpty()
        if (scheme != "http" && scheme != "https") {
            return WebUrlValidation(false, "", host, false, false, "Unsupported URL scheme '$scheme' (only loopback http or trusted https allowed)")
        }
        if (host.isEmpty()) {
            return WebUrlValidation(false, "", "", false, false, "URL is missing a valid host")
        }
        val isLoopback = (host == "127.0.0.1" || host == "localhost")
        if (scheme == "http") {
            return if (isLoopback) {
                WebUrlValidation(
                    allowed = true,
                    normalizedUrl = candidate,
                    host = host,
                    isTrustedLoopbackOrigin = true,
                    requiresHostApproval = false,
                    reason = "Trusted local Sentia loopback origin",
                )
            } else {
                WebUrlValidation(
                    allowed = false,
                    normalizedUrl = candidate,
                    host = host,
                    isTrustedLoopbackOrigin = false,
                    requiresHostApproval = false,
                    reason = "Plaintext HTTP is restricted to 127.0.0.1 / localhost; remote endpoints must use HTTPS",
                )
            }
        }
        // scheme == "https"
        if (isLoopback) {
            return WebUrlValidation(true, candidate, host, true, false, "Trusted local HTTPS loopback")
        }
        val trustedHosts = DEFAULT_TRUSTED_HTTPS_HOSTS + listUserTrustedWebHosts(context)
        return if (host in trustedHosts) {
            WebUrlValidation(
                allowed = true,
                normalizedUrl = candidate,
                host = host,
                isTrustedLoopbackOrigin = false,
                requiresHostApproval = false,
                reason = "Trusted HTTPS host ($host)",
            )
        } else {
            WebUrlValidation(
                allowed = false,
                normalizedUrl = candidate,
                host = host,
                isTrustedLoopbackOrigin = false,
                requiresHostApproval = true,
                reason = "Remote HTTPS host '$host' is not yet in Senvia's trusted Web tile host list",
            )
        }
    }

    fun archiveTileToVault(context: Context, tile: CustomPageTile): Boolean {
        val base = readEditableTilesOrAbortOnUnbackedCorruption(savedVaultFile(context)) ?: return false
        val vault = base.toMutableList()
        val existingIdx = vault.indexOfFirst { it.id == tile.id }
        if (existingIdx >= 0) {
            vault[existingIdx] = tile
        } else {
            vault.add(0, tile)
        }
        return writeSavedVaultTiles(context, vault)
    }

    fun saveCustomTile(context: Context, spec: CustomPageTile): Boolean {
        ensureStarterTilesSeeded(context)
        val base = readEditableTilesOrAbortOnUnbackedCorruption(registryFile(context))
        if (base == null) {
            lastRegistryDiagnostic = "Refusing to overwrite corrupted senvia_custom_pages.json without backup; restore or reset starter tiles first."
            return false
        }
        val normalizedSpec = spec.copy(kind = normalizeTileKind(spec.kind))
        val cur = base.toMutableList()
        val idx = cur.indexOfFirst { it.id == normalizedSpec.id }
        val payloadChanged = idx < 0 || cur[idx].payload != normalizedSpec.payload || cur[idx].kind != normalizedSpec.kind
        if (idx >= 0) {
            cur[idx] = normalizedSpec
        } else {
            cur.add(normalizedSpec)
        }
        if (payloadChanged) {
            ShellTileRunner.revokeTileTrust(context, normalizedSpec.id)
        }
        return writeAllTiles(context, cur)
    }

    fun updateTileScaleAndZoom(
        context: Context,
        tileId: String,
        newScale: Float? = null,
        newZoom: Float? = null,
        newPanX: Float? = null,
        newPanY: Float? = null,
    ): Boolean {
        val base = readEditableTilesOrAbortOnUnbackedCorruption(registryFile(context)) ?: return false
        val cur = base.toMutableList()
        val idx = cur.indexOfFirst { it.id == tileId }
        if (idx < 0) return false
        val old = cur[idx]
        cur[idx] = old.copy(
            scaleFactor = (newScale ?: old.scaleFactor).coerceIn(0.60f, 2.50f),
            contentZoom = (newZoom ?: old.contentZoom).coerceIn(1.0f, 4.0f),
            panX = (newPanX ?: old.panX).coerceIn(-1.0f, 1.0f),
            panY = (newPanY ?: old.panY).coerceIn(-1.0f, 1.0f),
        )
        return writeAllTiles(context, cur)
    }

    /**
     * Removes a tile from the active Home grid while AUTOMATICALLY retaining it in
     * `senvia_saved_tiles_vault.json` so removed webcam/shell/web tiles are never lost!
     */
    fun deleteCustomTile(context: Context, tileId: String): Boolean {
        val base = readEditableTilesOrAbortOnUnbackedCorruption(registryFile(context)) ?: return false
        val removed = base.firstOrNull { it.id == tileId } ?: return false
        if (!archiveTileToVault(context, removed)) return false
        val filtered = base.filterNot { it.id == tileId }
        if (!writeAllTiles(context, filtered)) return false
        if (activeMoveSourceTileId == tileId) activeMoveSourceTileId = null
        if (activeResizeTileId == tileId) activeResizeTileId = null
        return true
    }

    fun restoreTileFromVault(context: Context, tileId: String): Boolean {
        val vault = listSavedVaultTiles(context).toMutableList()
        val idx = vault.indexOfFirst { it.id == tileId }
        if (idx < 0) return false
        val item = vault.removeAt(idx)
        writeSavedVaultTiles(context, vault)
        saveCustomTile(context, item)
        return true
    }

    fun purgeTileFromVault(context: Context, tileId: String): Boolean {
        val vault = listSavedVaultTiles(context)
        val filtered = vault.filterNot { it.id == tileId }
        if (filtered.size == vault.size) return false
        writeSavedVaultTiles(context, filtered)
        return true
    }

    fun moveCustomTile(context: Context, tileId: String, delta: Int): Boolean {
        val cur = listCustomTiles(context).toMutableList()
        val idx = cur.indexOfFirst { it.id == tileId }
        if (idx < 0) return false
        val target = (idx + delta).coerceIn(0, cur.lastIndex)
        if (target == idx) return false
        val item = cur.removeAt(idx)
        cur.add(target, item)
        writeAllTiles(context, cur)
        return true
    }

    fun swapOrMoveTileToTarget(context: Context, sourceTileId: String, targetTileId: String): Boolean {
        if (sourceTileId == targetTileId) return false
        val cur = listCustomTiles(context).toMutableList()
        val fromIdx = cur.indexOfFirst { it.id == sourceTileId }
        val toIdx = cur.indexOfFirst { it.id == targetTileId }
        if (fromIdx < 0 || toIdx < 0) return false
        val item = cur.removeAt(fromIdx)
        cur.add(toIdx, item)
        writeAllTiles(context, cur)
        return true
    }

    fun partitionIntoFiveAcrossRows(tiles: List<CustomPageTile>): List<List<CustomPageTile>> {
        if (tiles.isEmpty()) return emptyList()
        return tiles.chunked(MAX_TILES_PER_ROW)
    }

    /**
     * Aspect-ratio-locked scale update for all 8 resize handles:
     *   0=TL, 1=TC, 2=TR, 3=ML, 4=MR, 5=BL, 6=BC, 7=BR
     * Regardless of whether a corner or midpoint handle is dragged, width and height scale
     * uniformly by `scaleFactor` so the tile's native aspect ratio never distorts.
     */
    fun computeAspectLockedScale(
        startScale: Float,
        baseWidthPx: Float,
        baseHeightPx: Float,
        handleIndex: Int,
        dxPx: Float,
        dyPx: Float,
    ): Float {
        val bw = baseWidthPx.coerceAtLeast(32f)
        val bh = baseHeightPx.coerceAtLeast(24f)
        val deltaNorm = when (handleIndex) {
            0 -> (-dxPx / bw - dyPx / bh) * 0.5f // Top-Left
            1 -> (-dyPx / bh)                    // Top-Mid
            2 -> (dxPx / bw - dyPx / bh) * 0.5f  // Top-Right
            3 -> (-dxPx / bw)                    // Mid-Left
            4 -> (dxPx / bw)                     // Mid-Right
            5 -> (-dxPx / bw + dyPx / bh) * 0.5f // Bottom-Left
            6 -> (dyPx / bh)                     // Bottom-Mid
            else -> (dxPx / bw + dyPx / bh) * 0.5f // Bottom-Right
        }
        return (startScale + deltaNorm).coerceIn(0.60f, 2.50f)
    }

    fun fetchWebcamFrameBitmap(rawPayload: String, targetMaxPx: Int): Bitmap? {
        val clean = rawPayload.trim()
        if (clean.isEmpty()) return null
        return runCatching {
            val rawBytes: ByteArray = if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
                val (cleanAuthUrl, basicAuthHdr) = prepareAuthenticatedWebcamUrl(clean)
                val bustSep = if ('?' in cleanAuthUrl) "&" else "?"
                val reqUrl = if (cleanAuthUrl.endsWith(".jpg", true) || cleanAuthUrl.endsWith(".jpeg", true) || cleanAuthUrl.endsWith(".png", true) || "snapshot" in cleanAuthUrl.lowercase(Locale.US)) {
                    "$cleanAuthUrl${bustSep}_senvia_ts=${System.currentTimeMillis() / 2000L}"
                } else {
                    cleanAuthUrl
                }
                val conn = (URL(reqUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5500
                    readTimeout = 7500
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "SenviaOS-CanopyCam")
                    setRequestProperty("Cache-Control", "no-cache")
                    if (basicAuthHdr != null) {
                        setRequestProperty("Authorization", basicAuthHdr)
                    }
                }
                try {
                    val ctype = conn.contentType?.lowercase(Locale.US).orEmpty()
                    conn.inputStream.use { ins ->
                        if ("multipart" in ctype || "mjpeg" in ctype || "mjpg" in ctype || clean.endsWith("/video") || clean.endsWith("/stream")) {
                            extractSingleJpegFromStream(ins, maxScanBytes = 768 * 1024)
                        } else {
                            readBoundedBytes(ins, maxBytes = 1536 * 1024)
                        }
                    }
                } finally {
                    runCatching { conn.disconnect() }
                }
            } else {
                val f = File(clean.removePrefix("file://"))
                if (f.isFile && f.canRead()) f.readBytes() else ByteArray(0)
            }

            if (rawBytes.size < 64) return null
            val boundsOpt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpt)
            var sample = 1
            while ((boundsOpt.outWidth / sample) > targetMaxPx * 2 || (boundsOpt.outHeight / sample) > targetMaxPx * 2) {
                sample *= 2
            }
            val decOpt = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decodedBmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decOpt)
            if (decodedBmp != null) {
                AlpheuVisionBridge.notifyLiveWebcamBitmap(decodedBmp, "Live Webcam Stream")
            }
            decodedBmp
        }.getOrNull()
    }

    private fun readBoundedBytes(ins: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(32768)
        val buf = ByteArray(8192)
        while (out.size() < maxBytes) {
            val n = ins.read(buf, 0, minOf(buf.size, maxBytes - out.size()))
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun extractSingleJpegFromStream(ins: InputStream, maxScanBytes: Int): ByteArray {
        val frame = ByteArrayOutputStream(65536)
        var inJpeg = false
        var prev = -1
        var scanned = 0
        val buf = ByteArray(4096)
        while (scanned < maxScanBytes) {
            val n = ins.read(buf)
            if (n <= 0) break
            for (i in 0 until n) {
                val b = buf[i].toInt() and 0xFF
                scanned++
                if (!inJpeg) {
                    if (prev == 0xFF && b == 0xD8) {
                        inJpeg = true
                        frame.write(0xFF)
                        frame.write(0xD8)
                    }
                } else {
                    frame.write(b)
                    if (prev == 0xFF && b == 0xD9 && frame.size() > 256) {
                        return frame.toByteArray()
                    }
                }
                prev = b
            }
        }
        return frame.toByteArray()
    }

    /**
     * Interactive Zoomable & Pannable ImageView used inside both live Webcam tiles and the
     * full-screen Webcam configuration/monitor view.
     */
    fun showAddTileDialog(activity: Activity, onSaved: () -> Unit) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        showEditTileDialog(activity, existing = null, onChanged = onSaved)
    }

    fun showSavedTilesVaultDialog(activity: Activity, onChanged: () -> Unit) {
        if (!SenviaSafeUi.canShowDialog(activity)) return
        val vault = listSavedVaultTiles(activity)
        if (vault.isEmpty()) {
            Toast.makeText(activity, "Saved Tile Vault is empty — removed tiles are retained here automatically.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = vault.map { t ->
            "${t.title} [${t.kind}] (${ "%.0f".format(Locale.US, t.scaleFactor * 100f)}% • ${redactWebcamUrlForDisplay(t.payload).take(34)})"
        }.toTypedArray()

        AlertDialog.Builder(activity)
            .setTitle("Saved / Removed Tile Vault (${vault.size}) — Tap to Restore")
            .setItems(labels) { _, which ->
                val chosen = vault.getOrNull(which) ?: return@setItems
                AlertDialog.Builder(activity)
                    .setTitle(chosen.title)
                    .setMessage("Restore '${chosen.title}' back to the 5-across Home grid, or permanently delete it from the Vault?")
                    .setPositiveButton("Restore to Home") { _, _ ->
                        restoreTileFromVault(activity, chosen.id)
                        Toast.makeText(activity, "Restored ${chosen.title} to Home grid", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    .setNeutralButton("Delete Forever") { _, _ ->
                        purgeTileFromVault(activity, chosen.id)
                        Toast.makeText(activity, "Purged ${chosen.title} from Vault", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setPositiveButton("Restore All (${vault.size})") { _, _ ->
                for (item in vault) restoreTileFromVault(activity, item.id)
                Toast.makeText(activity, "Restored ${vault.size} tile(s)", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    fun showEditTileDialog(activity: Activity, existing: CustomPageTile?, onChanged: () -> Unit) {
        val tf = SenviaPreferences.activeTypeface(activity)
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 12)
        }
        fun lbl(txt: String): TextView = TextView(activity).apply {
            text = txt; typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
            setPadding(4, 8, 4, 2)
        }.also { form.addView(it) }

        fun box(hint: String, init: String, minLinesCount: Int = 1): EditText = EditText(activity).apply {
            this.hint = hint
            setText(init)
            typeface = tf
            textSize = 11.5f
            minLines = minLinesCount
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
        }.also { form.addView(it) }

        lbl("Tile Title (Row 1 / Cam Label):")
        val titleEt = box("e.g. I-5 BELL, PORCH CAM, CORES", existing?.title ?: "")
        lbl("Subtitle / Refresh Rate (e.g. 5s, LIVE, SH):")
        val subEt = box("For WEBCAM_TILE use e.g. 5s or 10s", existing?.subtitle ?: "6s")

        lbl("Page / Tile Kind (tap a preset):")
        val kindRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        form.addView(kindRow)
        val kindEt = box("OBD_TILE | WEBCAM_TILE | SHELL_OUTPUT_PAGE | MARKDOWN_PAGE | WEB_ENDPOINT_PAGE", existing?.kind ?: KIND_WEBCAM)

        lbl("Aspect-Locked Scale (0.60 .. 2.50, or Double-Tap tile on Home to drag 8 handles):")
        val scaleEt = box("1.0", "%.2f".format(Locale.US, existing?.scaleFactor ?: 1.0f))

        lbl("In-Tile View Zoom (1.0 .. 4.0, or pinch-zoom inside Webcam/WebView):")
        val zoomEt = box("1.0", "%.2f".format(Locale.US, existing?.contentZoom ?: 1.0f))

        lbl("Payload (Webcam JPG/MJPEG URL, POSIX sh cmd, path, or URL):")
        val payloadEt = box(
            "e.g. https://images.wsdot.wa.gov/nw/005vc25382.jpg or http://user:pass@192.168.1.50:8080/video",
            existing?.payload ?: SAMPLE_WSDOT_I5_BELLINGHAM,
            minLinesCount = 3,
        )

        for ((shortLbl, kVal) in listOf(
            "3D Sims" to Triple(KIND_SIMS, "3D", SAMPLE_SIMS_PAYLOAD),
            "OBD-II" to Triple(KIND_OBD, "ECU", SAMPLE_OBD_PAYLOAD),
            "Webcam" to Triple(KIND_WEBCAM, "6s", SAMPLE_WSDOT_I5_BELLINGHAM),
            "Shell" to Triple(KIND_SHELL, "SH", SAMPLE_SHELL_PAYLOAD),
            "Markdown" to Triple(KIND_MARKDOWN, "DOC", SAMPLE_MARKDOWN_PAYLOAD),
            "Web URL" to Triple(KIND_WEB, "WEB", SAMPLE_WEB_PAYLOAD),
        )) {
            kindRow.addView(Button(activity).apply {
                text = shortLbl; typeface = tf; textSize = 9.0f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(6, 8, 6, 8)
                background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f, 1)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 4 }
                setOnClickListener {
                    val samplePayload = kVal.third
                    kindEt.setText(kVal.first)
                    subEt.setText(kVal.second)
                    val curPayload = payloadEt.text?.toString()?.trim().orEmpty()
                    if (curPayload.isEmpty() || curPayload in PRESET_SAMPLE_PAYLOADS) {
                        payloadEt.setText(samplePayload)
                    }
                    if (existing == null && titleEt.text.isNullOrBlank()) {
                        if (kVal.first == KIND_WEBCAM) titleEt.setText("I-5 CAM")
                        else if (kVal.first == KIND_OBD) titleEt.setText("OBD-II")
                        else if (kVal.first == KIND_SIMS) titleEt.setText("FLIGHT 3D")
                    }
                }
            })
        }

        val scrollWrap = ScrollView(activity).apply { addView(form) }
        val bld = AlertDialog.Builder(activity)
            .setTitle(if (existing == null) "Add Scalable / Live Webcam Tile" else "Edit Tile // ${existing.title}")
            .setView(scrollWrap)
            .setPositiveButton(if (existing == null) "Save Tile" else "Update Tile") { _, _ ->
                val title = titleEt.text?.toString()?.trim().orEmpty().ifEmpty { "TILE" }
                val rawKindInput = kindEt.text?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
                val validatedKind = normalizeTileKind(rawKindInput)
                if (rawKindInput.isNotEmpty() && rawKindInput !in KNOWN_TILE_KINDS) {
                    Toast.makeText(activity, "Unknown tile kind '$rawKindInput' downgraded to safe MARKDOWN_PAGE", Toast.LENGTH_LONG).show()
                }
                val parsedScale = scaleEt.text?.toString()?.trim()?.toFloatOrNull()?.coerceIn(0.60f, 2.50f) ?: (existing?.scaleFactor ?: 1.0f)
                val parsedZoom = zoomEt.text?.toString()?.trim()?.toFloatOrNull()?.coerceIn(1.0f, 4.0f) ?: (existing?.contentZoom ?: 1.0f)
                val newSpec = CustomPageTile(
                    id = existing?.id ?: "tile_${System.currentTimeMillis()}",
                    title = title,
                    subtitle = subEt.text?.toString()?.trim().orEmpty().ifEmpty { "STATIC" },
                    kind = validatedKind,
                    payload = payloadEt.text?.toString().orEmpty(),
                    scaleFactor = parsedScale,
                    contentZoom = parsedZoom,
                    panX = existing?.panX ?: 0.0f,
                    panY = existing?.panY ?: 0.0f,
                )
                val ok = saveCustomTile(activity, newSpec)
                if (ok) {
                    if (validatedKind == KIND_SHELL) {
                        ShellTileRunner.grantTileTrust(activity, newSpec.id, newSpec.kind, newSpec.payload)
                    }
                    onChanged()
                } else {
                    Toast.makeText(activity, lastRegistryDiagnostic.ifBlank { "Failed to persist tile update" }, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)

        if (existing != null) {
            bld.setNeutralButton("Archive to Vault") { _, _ ->
                deleteCustomTile(activity, existing.id)
                Toast.makeText(activity, "Archived ${existing.title} to Saved Tile Vault", Toast.LENGTH_SHORT).show()
                onChanged()
            }
        }
        bld.show()
    }

    fun showTileQuickActionsDialog(activity: Activity, spec: CustomPageTile, onChanged: () -> Unit) {
        val options = arrayOf(
            "Open / Zoom ${spec.title}",
            "Resize Mode (8-Box Aspect Handles)",
            "Tap-to-Move on Grid",
            "Edit Tile (${spec.kind})",
            "Move Earlier (◄)",
            "Move Later (►)",
            "Reset Size & Zoom (100%)",
            "Remove -> Retain in Saved Vault",
            "Home Objects & Media Slot (Zero-Overlap)",
        )
        AlertDialog.Builder(activity)
            .setTitle("Manage Tile // ${spec.title}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openCustomTilePage(activity, spec, onChanged)
                    1 -> {
                        activeResizeTileId = spec.id
                        activeMoveSourceTileId = null
                        Toast.makeText(activity, "Drag any corner or midpoint box to resize ${spec.title} (aspect-locked)", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    2 -> {
                        homeTapMoveArmed = true
                        activeMoveSourceTileId = spec.id
                        activeResizeTileId = null
                        Toast.makeText(activity, "Tap any destination tile on Home to move ${spec.title} there", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    3 -> showEditTileDialog(activity, spec, onChanged)
                    4 -> {
                        moveCustomTile(activity, spec.id, -1)
                        onChanged()
                    }
                    5 -> {
                        moveCustomTile(activity, spec.id, 1)
                        onChanged()
                    }
                    6 -> {
                        updateTileScaleAndZoom(activity, spec.id, newScale = 1.0f, newZoom = 1.0f, newPanX = 0f, newPanY = 0f)
                        onChanged()
                    }
                    7 -> {
                        deleteCustomTile(activity, spec.id)
                        Toast.makeText(activity, "Saved ${spec.title} in Vault (tap Vault to restore anytime)", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    8 -> com.senvia.workspace.shell.SenviaHomeObjectTileHandler.showHomeObjectsDialog(activity, onChanged)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    fun buildCfgTileManagerList(activity: Activity, onChanged: () -> Unit): LinearLayout {
        val tf = SenviaPreferences.activeTypeface(activity)
        val listCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6, 0, 6)
        }
        val tiles = listCustomTiles(activity)
        val vaultCount = listSavedVaultTiles(activity).size

        val ioRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 6)
        }
        ioRow.addView(Button(activity).apply {
            text = "Export Tiles -> Senvia/Config"
            typeface = tf; textSize = 9.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; setPadding(12, 8, 12, 8)
            background = SenviaUiChrome.roundedPanel(0xFF0E252B.toInt(), SenviaUiChrome.PRIMARY_CYAN, 10f, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 4 }
            setOnClickListener {
                val res = exportTilesToExternalConfig(activity)
                Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
            }
        })
        ioRow.addView(Button(activity).apply {
            text = "Import Tile Pack / Config"
            typeface = tf; textSize = 9.5f; isAllCaps = false
            minHeight = 0; minimumHeight = 0; setPadding(12, 8, 12, 8)
            background = SenviaUiChrome.roundedPanel(0xFF0E2C28.toInt(), Color.parseColor("#34D399"), 10f, 1)
            setTextColor(Color.parseColor("#34D399"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val choices = arrayOf(
                    "Popular Webcams Tile Pack (8 World Cams — Instant)",
                    "Browse Tile Pack (.ark64.png / .json)",
                    "Import senvia_custom_pages.json (Senvia/Config)",
                )
                AlertDialog.Builder(activity)
                    .setTitle("Import & Integrate Tile Package")
                    .setItems(choices) { _, which ->
                        when (which) {
                            0 -> {
                                val res = importBundledWebcamTilePack(activity)
                                Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
                                if (res.ok) onChanged()
                            }
                            1 -> {
                                Ark64UniversalFilePickerDialog.showDirectoryBrowser(
                                    activity = activity,
                                    onlyImagesForDecode = false,
                                    title = "Select Tile Pack (.ark64.png or .json)",
                                    onPicked = { picked ->
                                        val res = importTilePackFile(activity, picked)
                                        Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
                                        if (res.ok) onChanged()
                                    },
                                    onGroupDecoded = { acq ->
                                        val decoded = acq.savedFile
                                        if (acq.ok && decoded != null) {
                                            val res = importTilePackFile(activity, decoded)
                                            Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
                                            if (res.ok) onChanged()
                                        }
                                    },
                                )
                            }
                            else -> {
                                val res = importTilesFromExternalConfig(activity)
                                Toast.makeText(activity, res.message, Toast.LENGTH_LONG).show()
                                if (res.ok) onChanged()
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        listCol.addView(ioRow)

        if (vaultCount > 0) {
            listCol.addView(Button(activity).apply {
                text = "Saved / Removed Tile Vault ($vaultCount retained — Tap to Restore)"
                typeface = tf; textSize = 10f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; setPadding(14, 9, 14, 9)
                background = SenviaUiChrome.roundedPanel(0xFF142C32.toInt(), SenviaUiChrome.ACCENT_GOLD, 12f, 1)
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = 6
                }
                setOnClickListener { showSavedTilesVaultDialog(activity, onChanged) }
            })
        }

        if (tiles.isEmpty()) {
            listCol.addView(TextView(activity).apply {
                typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.MUTED_SLATE)
                setPadding(4, 6, 4, 6)
                text = "No active Canopy tiles. Tap '+ Add Static Tile', 'Saved Tile Vault', or 'Load Starter NUU X7 Tiles'."
            })
            return listCol
        }

        fun smallActBtn(lbl: String, strokeCol: Int, enabledState: Boolean = true, fn: () -> Unit): Button =
            Button(activity).apply {
                text = lbl; typeface = tf; textSize = 9.5f; isAllCaps = false
                isEnabled = enabledState
                alpha = if (enabledState) 1f else 0.38f
                minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
                setPadding(12, 7, 12, 7)
                background = SenviaUiChrome.roundedPanel(0xFF0A1D22.toInt(), strokeCol, 10f, 1)
                setTextColor(SenviaUiChrome.TEXT_ICE)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = 4
                }
                setOnClickListener { fn() }
            }

        for ((idx, t) in tiles.withIndex()) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SenviaUiChrome.roundedPanel(0xFF08181C.toInt(), SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setPadding(12, 8, 10, 8)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = 5 }
            }
            val scalePct = (t.scaleFactor * 100f).roundToInt()
            val zoomTxt = if (t.contentZoom > 1.02f) " • Zoom ${"%.1f".format(Locale.US, t.contentZoom)}x" else ""
            row.addView(TextView(activity).apply {
                typeface = tf; textSize = 11f; setTextColor(SenviaUiChrome.TEXT_ICE)
                text = "${idx + 1}. ${t.title} • ${t.subtitle} (${scalePct}%$zoomTxt)\n[${t.kind}]"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { openCustomTilePage(activity, t, onChanged) }
            })
            row.addView(smallActBtn("▲", SenviaUiChrome.BORDER_TEAL, idx > 0) {
                moveCustomTile(activity, t.id, -1)
                onChanged()
            })
            row.addView(smallActBtn("▼", SenviaUiChrome.BORDER_TEAL, idx < tiles.lastIndex) {
                moveCustomTile(activity, t.id, 1)
                onChanged()
            })
            row.addView(smallActBtn("Edit", SenviaUiChrome.PRIMARY_CYAN) {
                showEditTileDialog(activity, t, onChanged)
            })
            row.addView(smallActBtn("✕", Color.parseColor("#EF4444")) {
                deleteCustomTile(activity, t.id)
                Toast.makeText(activity, "Archived ${t.title} to Saved Tile Vault", Toast.LENGTH_SHORT).show()
                onChanged()
            })
            listCol.addView(row)
        }
        return listCol
    }

    fun openDocsOverlay(activity: Activity, initialAssetPath: String? = null) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val sidePad = (14f * d).roundToInt()
        val statusRes = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusPx = if (statusRes > 0) activity.resources.getDimensionPixelSize(statusRes) else (32f * d).roundToInt()
        val fallbackTop = maxOf((44f * d).roundToInt(), statusPx + (10f * d).roundToInt())
        val fallbackBot = (20f * d).roundToInt()
        val overlay = LinearLayout(activity).apply {
            tag = "senvia_docs_overlay"
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            setPadding(sidePad, fallbackTop, sidePad, fallbackBot)
        }
        overlay.setOnApplyWindowInsetsListener { v, insets ->
            val topInset: Int
            val botInset: Int
            val leftInset: Int
            val rightInset: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                topInset = sys.top
                botInset = sys.bottom
                leftInset = sys.left
                rightInset = sys.right
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                botInset = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                leftInset = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                rightInset = insets.systemWindowInsetRight
            }
            v.setPadding(
                maxOf(sidePad, leftInset + (8f * d).roundToInt()),
                maxOf(topInset + (8f * d).roundToInt(), fallbackTop),
                maxOf(sidePad, rightInset + (8f * d).roundToInt()),
                maxOf(botInset + (12f * d).roundToInt(), fallbackBot),
            )
            insets
        }
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (4f * d).roundToInt())
        }
        topRow.addView(TextView(activity).apply {
            typeface = tf; textSize = 12.2f; setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "SENVIAOS ${SenviaAppVersion.bannerTag(activity)} // MAN, DOCS & PACKAGE LICENSES"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = (8f * d).roundToInt()
            }
        })
        topRow.addView(Button(activity).apply {
            text = "Close ✕"; typeface = tf; textSize = 10.2f; isAllCaps = false
            setTextColor(SenviaUiChrome.ACCENT_GOLD)
            background = SenviaUiChrome.roundedPanel(0xFF0A2029.toInt(), SenviaUiChrome.ACCENT_GOLD, 10f * d, 1)
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            setPadding((10f * d).roundToInt(), (6f * d).roundToInt(), (10f * d).roundToInt(), (6f * d).roundToInt())
            setOnClickListener { content.removeView(overlay) }
        })
        overlay.addView(topRow)

        val bodyTv = TextView(activity).apply {
            typeface = tf; textSize = 11.5f; setTextColor(SenviaUiChrome.TEXT_ICE)
            setPadding(12, 12, 12, 16); setTextIsSelectable(true)
        }
        val donateHost = FrameLayout(activity).apply {
            visibility = View.GONE
            setPadding(12, 0, 12, 24)
        }
        val docColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(bodyTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(donateHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        fun loadDoc(assetPath: String) {
            bodyTv.text = runCatching {
                activity.assets.open(assetPath).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            }.getOrElse { "Missing asset: $assetPath" }
            if (assetPath == DOC_ASSET_CREDITS) {
                if (donateHost.childCount == 0) {
                    donateHost.addView(buildSquareDonateEmbedView(activity))
                }
                donateHost.visibility = View.VISIBLE
            } else {
                donateHost.visibility = View.GONE
            }
        }

        val tabScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; setPadding(0, 8, 0, 8) }
        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        for ((lbl, path) in DOC_TABS) {
            tabRow.addView(Button(activity).apply {
                text = lbl; typeface = tf; textSize = 10f; isAllCaps = false
                minHeight = 0; minimumHeight = 0; setPadding(14, 9, 14, 9)
                background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_TOP, SenviaUiChrome.BORDER_TEAL, 12f, 1)
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = 6 }
                setOnClickListener { loadDoc(path) }
            })
        }
        tabScroll.addView(tabRow)
        overlay.addView(tabScroll)

        val sv = ScrollView(activity).apply {
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 16f, 1)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(docColumn)
        }
        overlay.addView(sv)
        val startAsset = initialAssetPath?.takeIf { req -> DOC_TABS.any { it.second == req } } ?: DOC_TABS.first().second
        loadDoc(startAsset)
        content.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay.requestApplyInsets()
    }

    /**
     * Builds the 5-Across Wrapping Multi-Row Canopy Tile Grid on Home (no horizontal slide bar!):
     *   - Automatically wraps to a new row after every 5 tiles across (`MAX_TILES_PER_ROW = 5`).
     *   - Tap-to-Move toggle (`⇄ Move`) lets you tap tile A then tap tile B to move/rearrange on Home.
     *   - Double-Tap any tile toggles 8-Handle Aspect-Ratio-Locked Resize Mode (4 corners + 4 midpoints).
     *   - Removed tiles stay safe in `Saved Vault` and can be restored anytime.
     */
    /**
     * Decoupled Home Layer 2a Top Action Header ("HH:mm:ss" | "Move" | "Vault (N)" | "+ Tile").
     * Pinned cleanly inside SenviaRootCanopyStack safe horizontal & top system-bar margins so
     * the timestamp never collides with top vines or status icons and "+ Tile" never clips at the right bezel.
     */
    fun buildHomeTopActionHeader(activity: Activity, onChanged: (() -> Unit)? = null): View {
        val d = activity.resources.displayMetrics.density
        val tf = SenviaPreferences.activeTypeface(activity)
        val barHost = FrameLayout(activity).apply {
            setPadding(0, (14 * d).roundToInt(), (24 * d).roundToInt(), (2 * d).roundToInt())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            )
        }

        fun populateBar() {
            barHost.removeAllViews()
            barHost.visibility = View.VISIBLE
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
            }
            if (activeResizeTileId != null || homeTapMoveArmed) {
                row.addView(Button(activity).apply {
                    text = "Done"
                    typeface = tf
                    textSize = 8.0f
                    isAllCaps = false
                    maxLines = 1
                    minHeight = 0
                    minimumHeight = 0
                    minWidth = 0
                    minimumWidth = 0
                    setPadding((8 * d).roundToInt(), (2 * d).roundToInt(), (8 * d).roundToInt(), (2 * d).roundToInt())
                    background = SenviaUiChrome.roundedPanel(
                        0xEE1A434B.toInt(),
                        SenviaUiChrome.ACCENT_GOLD,
                        8f * d,
                        1,
                    )
                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { rightMargin = (5 * d).roundToInt() }
                    setOnClickListener {
                        activeResizeTileId = null
                        homeTapMoveArmed = false
                        activeMoveSourceTileId = null
                        populateBar()
                        onChanged?.invoke()
                    }
                })
            }
            row.addView(Button(activity).apply {
                text = "🧭 QuickNav"
                typeface = tf
                textSize = 8.4f
                isAllCaps = false
                maxLines = 1
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setPadding((8 * d).roundToInt(), (3 * d).roundToInt(), (8 * d).roundToInt(), (3 * d).roundToInt())
                background = SenviaUiChrome.roundedPanel(
                    0xEE0D2A33.toInt(),
                    SenviaUiChrome.ACCENT_GOLD,
                    9f * d,
                    1,
                )
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                setOnClickListener { btn ->
                    com.senvia.workspace.shell.SenviaQuickNavAndAdbStream.showQuickNavDialog(activity, tf, btn)
                }
            })
            barHost.addView(row)
        }

        populateBar()
        return barHost
    }

    fun buildStaticCustomStrip(
        activity: Activity,
        deckWidthOverridePx: Int = 0,
        onChanged: (() -> Unit)? = null,
    ): View {
        val d = activity.resources.displayMetrics.density
        val tf = SenviaPreferences.activeTypeface(activity)
        var lastMeasuredHostW = 0
        var populateRef: (() -> Unit)? = null

        val hostBox = object : FrameLayout(activity) {
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (w > (120 * d).roundToInt() && kotlin.math.abs(w - lastMeasuredHostW) > (6 * d).roundToInt()) {
                    post { populateRef?.invoke() }
                }
            }
        }

        fun populate() {
            hostBox.removeAllViews()
            val tiles = listCustomTiles(activity)
            if (tiles.isEmpty()) {
                hostBox.visibility = View.GONE
                return
            }
            hostBox.visibility = View.VISIBLE

            val gridPadH = (5 * d).roundToInt()
            val cellGap = (4 * d).roundToInt()
            val liveHostW = hostBox.width
            if (liveHostW > (120 * d).roundToInt()) {
                lastMeasuredHostW = liveHostW
            }
            val fallbackDeckW = if (deckWidthOverridePx > 0) {
                deckWidthOverridePx
            } else {
                val dm = activity.resources.displayMetrics
                if (dm.widthPixels > dm.heightPixels) (dm.widthPixels / 2) else dm.widthPixels
            }
            // Account for parent tileContainer horizontal vine padding (2 * 18dp) when hostBox has not laid out yet
            val effectiveContainerW = if (liveHostW > (120 * d).roundToInt()) {
                liveHostW
            } else {
                (fallbackDeckW - (36 * d).roundToInt()).coerceAtLeast((220 * d).roundToInt())
            }
            val maxRowInnerW = (effectiveContainerW - gridPadH * 2).coerceAtLeast((160 * d).roundToInt())
            val usableW = (maxRowInnerW - cellGap * (MAX_TILES_PER_ROW - 1)).coerceAtLeast((140 * d).roundToInt())
            val unitW = (usableW / MAX_TILES_PER_ROW).coerceIn((42 * d).roundToInt(), (138 * d).roundToInt())
            val camBaseH = ((unitW * 9f) / 16f).roundToInt().coerceAtLeast((32 * d).roundToInt())
            val infoBaseH = ((unitW * 54f) / 100f).roundToInt().coerceAtLeast((30 * d).roundToInt())

            val outerCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(gridPadH, (2 * d).roundToInt(), gridPadH, (4 * d).roundToInt())
            }

            val refreshCallback: () -> Unit = {
                populate()
                onChanged?.invoke()
            }

            // Pixel-bounded multi-row wrapping: never allow scaled / OBD / webcam tiles to overflow off the right edge!
            val rows = ArrayList<List<CustomPageTile>>()
            var curRow = ArrayList<CustomPageTile>(MAX_TILES_PER_ROW)
            var curRowUsedPx = 0
            for (spec in tiles) {
                val bW = if (spec.kind == KIND_OBD) (unitW * 1.65f).roundToInt() else unitW
                val sW = (bW * spec.scaleFactor).roundToInt().coerceIn((34 * d).roundToInt(), maxRowInnerW)
                val gapNeed = if (curRow.isEmpty()) 0 else cellGap
                if (curRow.isNotEmpty() && (curRow.size >= MAX_TILES_PER_ROW || curRowUsedPx + gapNeed + sW > maxRowInnerW)) {
                    rows.add(curRow)
                    curRow = ArrayList(MAX_TILES_PER_ROW)
                    curRowUsedPx = 0
                }
                curRow.add(spec)
                curRowUsedPx += (if (curRow.size == 1) 0 else cellGap) + sW
            }
            if (curRow.isNotEmpty()) {
                rows.add(curRow)
            }

            for (rowSpecs in rows) {
                val rowLayout = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = cellGap }
                }
                for ((colIdx, spec) in rowSpecs.withIndex()) {
                    val baseW = if (spec.kind == KIND_OBD) (unitW * 1.65f).roundToInt() else unitW
                    val baseH = when (spec.kind) {
                        KIND_OBD -> (camBaseH * 1.24f).roundToInt()
                        KIND_WEBCAM -> camBaseH
                        else -> (infoBaseH * 1.26f).roundToInt()
                    }
                    val rawScaledW = (baseW * spec.scaleFactor).roundToInt()
                    val rawScaledH = (baseH * spec.scaleFactor).roundToInt()
                    val scaledW = rawScaledW.coerceIn((34 * d).roundToInt(), maxRowInnerW)
                    val scaledH = if (rawScaledW > maxRowInnerW && rawScaledW > 0) {
                        ((rawScaledH.toLong() * scaledW.toLong()) / rawScaledW.toLong()).toInt().coerceAtLeast((28 * d).roundToInt())
                    } else {
                        rawScaledH
                    }
                    val isResizing = activeResizeTileId == spec.id
                    val isMoveSrc = activeMoveSourceTileId == spec.id

                    val innerContent: View = if (spec.kind == KIND_OBD) {
                        CognitiveCoreObdGaugeTileView(activity, compactTileMode = true, heroClusterMode = false)
                    } else if (spec.kind == KIND_WEBCAM) {
                        WebcamLiveTileView(activity, spec)
                    } else {
                        LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = SenviaUiChrome.roundedPanel(0xF20D2227.toInt(), SenviaUiChrome.PRIMARY_CYAN, 11f * d, 2)
                            setPadding((7 * d).roundToInt(), (5 * d).roundToInt(), (7 * d).roundToInt(), (5 * d).roundToInt())
                            val titleMaxLines = if (spec.scaleFactor >= 1.30f) 3 else 2
                            val subMaxLines = if (spec.scaleFactor >= 1.30f) 4 else 2
                            addView(TextView(activity).apply {
                                typeface = tf
                                textSize = 9.0f
                                maxLines = titleMaxLines
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                setTextColor(SenviaUiChrome.TEXT_ICE)
                                text = spec.title
                            })
                            if (spec.subtitle.isNotBlank()) {
                                addView(TextView(activity).apply {
                                    typeface = tf
                                    textSize = 7.6f
                                    maxLines = subMaxLines
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                    setPadding(0, (1.5f * d).roundToInt(), 0, 0)
                                    setTextColor(SenviaUiChrome.ACCENT_GOLD)
                                    text = spec.subtitle
                                })
                            }
                        }
                    }

                    val tileHost = TileAspectResizeFrameView(
                        context = activity,
                        childContent = innerContent,
                        spec = spec,
                        baseW = baseW,
                        baseH = baseH,
                        isResizeActive = isResizing,
                        isMoveSource = isMoveSrc,
                        onSingleTap = {
                            when {
                                isResizing -> {
                                    activeResizeTileId = null
                                    populate()
                                }
                                activeResizeTileId != null -> {
                                    // Tap another tile while resize active -> move resized tile or switch selection
                                    activeResizeTileId = null
                                    populate()
                                }
                                homeTapMoveArmed -> {
                                    val src = activeMoveSourceTileId
                                    if (src == null) {
                                        activeMoveSourceTileId = spec.id
                                        populate()
                                    } else if (src == spec.id) {
                                        activeMoveSourceTileId = null
                                        populate()
                                    } else {
                                        swapOrMoveTileToTarget(activity, src, spec.id)
                                        activeMoveSourceTileId = null
                                        refreshCallback()
                                    }
                                }
                                else -> openCustomTilePage(activity, spec, refreshCallback)
                            }
                        },
                        onDoubleTapToggleResize = {
                            activeMoveSourceTileId = null
                            activeResizeTileId = if (activeResizeTileId == spec.id) null else spec.id
                            populate()
                        },
                        onLongPressMenu = {
                            showTileQuickActionsDialog(activity, spec, refreshCallback)
                        },
                        onScaleCommitted = { finalScale ->
                            updateTileScaleAndZoom(activity, spec.id, newScale = finalScale)
                            refreshCallback()
                        },
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(scaledW, scaledH).apply {
                            if (colIdx < rowSpecs.lastIndex) rightMargin = cellGap
                        }
                    }
                    rowLayout.addView(tileHost)
                }
                outerCol.addView(rowLayout)
            }

            hostBox.addView(outerCol)
        }
        populateRef = { populate() }
        populate()
        return hostBox
    }

    const val CUSTOM_TILE_OVERLAY_TAG = "senvia_custom_tile_fullscreen_overlay"
    private val activeTileCloseHooks = java.util.WeakHashMap<View?, () -> Unit>()

    fun isCustomTileOverlayOpen(activity: Activity): Boolean {
        val content = activity.window?.decorView?.findViewById<ViewGroup>(android.R.id.content) ?: return false
        return content.findViewWithTag<View>(CUSTOM_TILE_OVERLAY_TAG) != null
    }

    fun closeCustomTileOverlayIfOpen(activity: Activity): Boolean {
        val decor = activity.window?.decorView
        val hook = activeTileCloseHooks.remove(decor)
        if (hook != null) {
            runCatching { hook.invoke() }
            return true
        }
        val content = decor?.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(CUSTOM_TILE_OVERLAY_TAG) ?: return false
        content.removeView(existing)
        return true
    }

    fun openCustomTilePage(activity: Activity, spec: CustomPageTile, onChanged: (() -> Unit)? = null) {
        val normKind = normalizeTileKind(spec.kind)
        if (normKind == KIND_OBD) {
            SenviaObdDashboardOverlay.open(activity, SenviaObdDashboardOverlay.TAB_COCKPIT)
            return
        }
        if (normKind == KIND_SIMS) {
            val pLower = spec.payload.lowercase(Locale.US)
            val simTab = when {
                pLower.contains("track") || pLower.contains("car") -> com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_TRACK_CAR
                pLower.contains("sanctuary") || pLower.contains("world") -> com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_SANCTUARY
                pLower.contains("fps") || pLower.contains("lod") -> com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_PERF_CONFIG
                else -> com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.TAB_FLIGHT
            }
            com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay.open(activity, simTab)
            return
        }
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeCustomTileOverlayIfOpen(activity)
        val tf = SenviaPreferences.activeTypeface(activity)
        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val uiHandler = Handler(Looper.getMainLooper())
        var camActive = true
        var backCallbackObj: Any? = null

        val baseSidePad = (12f * d).toInt()
        val fallbackTopPad = (42f * d).toInt()
        val fallbackBotPad = (22f * d).toInt()

        val overlay = LinearLayout(activity).apply {
            tag = CUSTOM_TILE_OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(baseSidePad, fallbackTopPad, baseSidePad, fallbackBotPad)
        }
        overlay.setOnApplyWindowInsetsListener { v, insets ->
            val topInset: Int
            val botInset: Int
            val leftInset: Int
            val rightInset: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                topInset = sys.top
                botInset = sys.bottom
                leftInset = sys.left
                rightInset = sys.right
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                botInset = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                leftInset = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                rightInset = insets.systemWindowInsetRight
            }
            v.setPadding(
                baseSidePad + leftInset,
                max(fallbackTopPad, topInset + (10f * d).toInt()),
                baseSidePad + rightInset,
                max(fallbackBotPad, botInset + (10f * d).toInt()),
            )
            insets
        }

        var runShellFn: (() -> Unit)? = null
        var refreshWebOrCamFn: (() -> Unit)? = null
        var setZoomFn: ((Float) -> Unit)? = null
        var latestCamBitmap: Bitmap? = null
        var activeWebView: WebView? = null

        fun unregisterTileBackCallback() {
            if (Build.VERSION.SDK_INT >= 33) {
                val cb = backCallbackObj as? OnBackInvokedCallback
                backCallbackObj = null
                if (cb != null) {
                    runCatching { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb) }
                }
            }
        }

        fun cleanupOverlayResources() {
            camActive = false
            unregisterTileBackCallback()
            activeTileCloseHooks.remove(activity.window?.decorView)
            ShellTileRunner.cancel(spec.id)
            val wv = activeWebView
            activeWebView = null
            if (wv != null) {
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
        }

        fun dismissThisOverlay(notifyChanged: Boolean = true) {
            cleanupOverlayResources()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
            if (notifyChanged) onChanged?.invoke()
        }

        activeTileCloseHooks[activity.window?.decorView] = { dismissThisOverlay(true) }

        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback {
                val wv = activeWebView
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    dismissThisOverlay(true)
                }
            }
            backCallbackObj = cb
            runCatching {
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                    cb,
                )
            }
        }

        overlay.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) {
                    val wv = activeWebView
                    if (wv != null && wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        dismissThisOverlay(true)
                    }
                }
                true
            } else {
                false
            }
        }

        overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.requestApplyInsets()
                v.requestFocus()
            }
            override fun onViewDetachedFromWindow(v: View) {
                cleanupOverlayResources()
            }
        })

        fun hdrBtn(lbl: String, stroke: Int, prominent: Boolean = false, fn: () -> Unit): Button = Button(activity).apply {
            text = lbl
            typeface = tf
            textSize = if (prominent) 10.6f else 9.8f
            isAllCaps = false
            minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
            val padH = ((if (prominent) 13f else 10f) * d).toInt()
            val padV = ((if (prominent) 8f else 6.5f) * d).toInt()
            setPadding(padH, padV, padH, padV)
            background = SenviaUiChrome.roundedPanel(
                if (prominent) 0xFF14353D.toInt() else 0xFF0E252B.toInt(),
                stroke,
                11f * d,
                if (prominent) 2 else 1,
            )
            setTextColor(if (prominent) SenviaUiChrome.ACCENT_GOLD else SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = (5f * d).toInt()
            }
            setOnClickListener { fn() }
        }

        // Row 1: Always-visible pinned `[← Back]`, single-line Title, and unmistakable `[✕ Close]` (never clipped!)
        val topNavRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6f * d).toInt())
        }
        topNavRow.addView(hdrBtn("← Back", SenviaUiChrome.PRIMARY_CYAN, prominent = true) {
            val wv = activeWebView
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
            } else {
                dismissThisOverlay(true)
            }
        })
        topNavRow.addView(TextView(activity).apply {
            typeface = tf
            textSize = 11.8f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(SenviaUiChrome.PRIMARY_CYAN)
            text = "${spec.title} [${spec.kind}]"
            setPadding((6f * d).toInt(), 0, (6f * d).toInt(), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topNavRow.addView(hdrBtn("✕ Close", SenviaUiChrome.ACCENT_GOLD, prominent = true) {
            dismissThisOverlay(true)
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = 0
        })
        overlay.addView(topNavRow)

        // Row 2: Horizontally scrollable action toolbar so every control is reachable on narrow portrait screens!
        val toolScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
        }
        val hdr = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (2f * d).toInt(), 0, (4f * d).toInt())
        }

        val safeKind = normalizeTileKind(spec.kind)
        if (safeKind == KIND_SHELL) {
            hdr.addView(hdrBtn("Re-Run", SenviaUiChrome.ACCENT_GOLD) { runShellFn?.invoke() })
            hdr.addView(hdrBtn("Cancel", Color.parseColor("#EF4444")) { ShellTileRunner.cancel(spec.id) })
        } else if (safeKind == KIND_WEBCAM || safeKind == KIND_WEB) {
            hdr.addView(hdrBtn("⟳ Refresh", SenviaUiChrome.ACCENT_GOLD) { refreshWebOrCamFn?.invoke() })
            hdr.addView(hdrBtn("1x", SenviaUiChrome.BORDER_TEAL) { setZoomFn?.invoke(1.0f) })
            hdr.addView(hdrBtn("2x", SenviaUiChrome.BORDER_TEAL) { setZoomFn?.invoke(2.0f) })
            hdr.addView(hdrBtn("3x", SenviaUiChrome.BORDER_TEAL) { setZoomFn?.invoke(3.0f) })
        }
        if (safeKind == KIND_WEBCAM) {
            hdr.addView(hdrBtn("Save JPG", SenviaUiChrome.PRIMARY_CYAN) {
                val bmp = latestCamBitmap
                if (bmp != null) {
                    val outDir = File(Environment.getExternalStorageDirectory(), "Senvia/Media/Webcam").apply { mkdirs() }
                    val outFile = File(outDir, "${spec.title.replace(Regex("[^A-Za-z0-9_-]"), "_")}_${System.currentTimeMillis() / 1000L}.jpg")
                    runCatching {
                        FileOutputStream(outFile).use { fos -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, fos) }
                        Toast.makeText(activity, "Saved ${outFile.name} to Senvia/Media/Webcam", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(activity, "Save JPG failed: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
        hdr.addView(hdrBtn("Edit", SenviaUiChrome.PRIMARY_CYAN) {
            dismissThisOverlay(false)
            showEditTileDialog(activity, spec) {
                onChanged?.invoke()
                val updated = listCustomTiles(activity).firstOrNull { it.id == spec.id }
                if (updated != null) openCustomTilePage(activity, updated, onChanged)
            }
        })
        hdr.addView(hdrBtn("Archive", Color.parseColor("#EF4444")) {
            val archived = deleteCustomTile(activity, spec.id)
            dismissThisOverlay(false)
            if (archived) {
                Toast.makeText(activity, "Archived ${spec.title} to Saved Vault", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(activity, lastRegistryDiagnostic.ifBlank { "Archive failed" }, Toast.LENGTH_LONG).show()
            }
            onChanged?.invoke()
        })
        toolScroll.addView(hdr)
        overlay.addView(toolScroll)

        when (safeKind) {
            KIND_WEBCAM -> {
                val fullImg = ZoomableBitmapSurfaceView(
                    context = activity,
                    initialZoom = spec.contentZoom,
                    initialPanX = spec.panX,
                    initialPanY = spec.panY,
                    fitInside = true,
                ) { z, px, py ->
                    updateTileScaleAndZoom(activity, spec.id, newZoom = z, newPanX = px, newPanY = py)
                }.apply {
                    background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 16f, 1)
                    setOnTouchListener { _, ev -> handleZoomTouch(ev); true }
                }
                setZoomFn = { z -> fullImg.setZoomAndPan(z, 0f, 0f) }

                val safeDisplayUrl = redactWebcamUrlForDisplay(spec.payload)
                var prevMonitorHash: Long? = null
                val metaTv = TextView(activity).apply {
                    typeface = tf; textSize = 10.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                    setPadding(8, 8, 8, 4)
                    text = "Connecting to $safeDisplayUrl (Pinch or tap 1x/2x/3x to zoom)..."
                }
                overlay.addView(fullImg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 8 })
                overlay.addView(metaTv)

                val sec = Regex("(\\d+)\\s*s", RegexOption.IGNORE_CASE).find(spec.subtitle)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 5L
                val intervalMs = (sec.coerceIn(2L, 60L)) * 1000L

                val pullNow = object : Runnable {
                    override fun run() {
                        if (!camActive) return
                        if (webcamPollingPaused) {
                            uiHandler.postDelayed(this, intervalMs)
                            return
                        }
                        camPool.execute {
                            val bmp = fetchWebcamFrameBitmap(spec.payload, targetMaxPx = 1280)
                            val obs = if (bmp != null) evaluateFrameLineageDelta(bmp, prevMonitorHash) else null
                            if (obs != null) prevMonitorHash = obs.perceptualHash64
                            val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                            uiHandler.post {
                                if (!camActive) return@post
                                if (obs != null) {
                                    latestCamBitmap = obs.bitmap
                                    fullImg.setImageBitmap(obs.bitmap)
                                    val hHex = java.lang.Long.toUnsignedString(obs.perceptualHash64, 16).padStart(16, '0')
                                    val mTag = if (obs.motionDetected) "MOTION Δ${obs.motionPermille / 10}%" else "STABLE Δ${obs.motionPermille / 10}%"
                                    metaTv.text = "● LIVE ${obs.bitmap.width}x${obs.bitmap.height} • Zoom ${"%.1f".format(Locale.US, fullImg.zoomFactor)}x • $mTag (dHash=0x$hHex, Q16=${obs.motionQ16}) • $ts • $safeDisplayUrl"
                                } else {
                                    metaTv.text = "○ Waiting for frame from $safeDisplayUrl ($ts)"
                                }
                            }
                        }
                        uiHandler.postDelayed(this, intervalMs)
                    }
                }
                refreshWebOrCamFn = {
                    uiHandler.removeCallbacks(pullNow)
                    uiHandler.post(pullNow)
                }
                uiHandler.post(pullNow)
            }
            KIND_WEB -> {
                val targetUrl = spec.payload.trim().ifBlank { "http://127.0.0.1:8088" }
                val check = validateWebTileUrl(activity, targetUrl)
                if (!check.allowed) {
                    val blockedBox = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, Color.parseColor("#F59E0B"), 14f, 1)
                        setPadding(18, 18, 18, 18)
                    }
                    blockedBox.addView(TextView(activity).apply {
                        typeface = tf; textSize = 11.5f; setTextColor(SenviaUiChrome.ACCENT_GOLD)
                        text = "WEB TILE ORIGIN GUARD // BLOCKED\n\nTarget: $targetUrl\nReason: ${check.reason}"
                    })
                    if (check.requiresHostApproval && check.host.isNotBlank()) {
                        blockedBox.addView(Button(activity).apply {
                            text = "Trust HTTPS Host '${check.host}' & Open"
                            typeface = tf; textSize = 10.5f; isAllCaps = false
                            setPadding(14, 10, 14, 10)
                            background = SenviaUiChrome.roundedPanel(0xFF14353D.toInt(), SenviaUiChrome.PRIMARY_CYAN, 12f, 1)
                            setTextColor(SenviaUiChrome.TEXT_ICE)
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 12 }
                            setOnClickListener {
                                if (addTrustedWebHost(activity, check.host)) {
                                    cleanupOverlayResources()
                                    content.removeView(overlay)
                                    openCustomTilePage(activity, spec, onChanged)
                                }
                            }
                        })
                    }
                    overlay.addView(blockedBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 8 })
                } else {
                    val wv = WebView(activity).apply {
                        settings.javaScriptEnabled = check.isTrustedLoopbackOrigin
                        settings.domStorageEnabled = check.isTrustedLoopbackOrigin
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        @Suppress("DEPRECATION")
                        settings.allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        settings.allowUniversalAccessFromFileURLs = false
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val navUri: Uri = request?.url ?: return true
                                val navCheck = validateWebTileUrl(activity, navUri.toString())
                                if (!navCheck.allowed) {
                                    Toast.makeText(activity, "Blocked untrusted navigation: ${navCheck.reason}", Toast.LENGTH_SHORT).show()
                                    return true
                                }
                                view?.settings?.javaScriptEnabled = navCheck.isTrustedLoopbackOrigin
                                view?.settings?.domStorageEnabled = navCheck.isTrustedLoopbackOrigin
                                return false
                            }

                            @Deprecated("Deprecated in Java")
                            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                val raw = url.orEmpty()
                                val navCheck = validateWebTileUrl(activity, raw)
                                if (!navCheck.allowed) {
                                    Toast.makeText(activity, "Blocked untrusted navigation: ${navCheck.reason}", Toast.LENGTH_SHORT).show()
                                    return true
                                }
                                view?.settings?.javaScriptEnabled = navCheck.isTrustedLoopbackOrigin
                                view?.settings?.domStorageEnabled = navCheck.isTrustedLoopbackOrigin
                                return false
                            }
                        }
                        webChromeClient = WebChromeClient()
                        setInitialScale((spec.contentZoom * 100f).roundToInt().coerceIn(50, 400))
                        loadUrl(check.normalizedUrl)
                    }
                    activeWebView = wv
                    setZoomFn = { z ->
                        wv.setInitialScale((z * 100f).roundToInt().coerceIn(50, 400))
                        updateTileScaleAndZoom(activity, spec.id, newZoom = z)
                        wv.reload()
                    }
                    refreshWebOrCamFn = { wv.reload() }
                    overlay.addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 8 })
                }
            }
            else -> {
                val tv = TextView(activity).apply {
                    typeface = tf; textSize = 11.5f; setTextColor(SenviaUiChrome.TEXT_ICE)
                    setPadding(12, 12, 12, 12); setTextIsSelectable(true)
                }
                if (safeKind == KIND_SHELL) {
                    val trustBar = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(4, 6, 4, 4)
                    }
                    val trustBadgeTv = TextView(activity).apply {
                        typeface = tf; textSize = 10f
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    fun refreshTrustHeader() {
                        val trusted = ShellTileRunner.isTileTrusted(activity, spec.id, safeKind, spec.payload)
                        val digestShort = ShellTileRunner.computePayloadDigest(safeKind, spec.payload).take(12)
                        trustBadgeTv.text = if (trusted) {
                            "TRUSTED SHELL TILE (sha256:$digestShort) • Explicit Run Only"
                        } else {
                            "UNTRUSTED SHELL TILE (sha256:$digestShort) • Review Command Before Running"
                        }
                        trustBadgeTv.setTextColor(if (trusted) SenviaUiChrome.PRIMARY_CYAN else SenviaUiChrome.ACCENT_GOLD)
                    }
                    refreshTrustHeader()
                    trustBar.addView(trustBadgeTv)

                    val executeVerifiedCommand: () -> Unit = {
                        tv.text = "$ ${spec.payload}\n[Running with ${ShellTileRunner.DEFAULT_TIMEOUT_MS / 1000}s timeout, ${ShellTileRunner.MAX_OUTPUT_BYTES / 1024} KB cap...]\n"
                        ShellTileRunner.runCommandAsync(
                            tileId = spec.id,
                            command = spec.payload,
                        ) { outcome ->
                            uiHandler.post {
                                if (!activity.isFinishing && !activity.isDestroyed) {
                                    val statusTag = when {
                                        outcome.duplicateSuppressed -> "ALREADY RUNNING"
                                        outcome.cancelled -> "CANCELLED"
                                        outcome.timedOut -> "TIMEOUT (${outcome.durationMs} ms)"
                                        else -> "EXIT ${outcome.exitCode} (${outcome.durationMs} ms)"
                                    }
                                    tv.text = "$ ${spec.payload}\n[$statusTag]\n\n${outcome.outputText}"
                                }
                            }
                        }
                    }

                    runShellFn = {
                        if (ShellTileRunner.isTileTrusted(activity, spec.id, safeKind, spec.payload)) {
                            executeVerifiedCommand()
                        } else if (SenviaSafeUi.canShowDialog(activity)) {
                            AlertDialog.Builder(activity)
                                .setTitle("Approve Shell Tile Command?")
                                .setMessage("This SHELL_OUTPUT_PAGE command is not yet trusted for its current payload:\n\n$ ${spec.payload}\n\nNever run unfamiliar imported commands.")
                                .setPositiveButton("Trust & Run") { _, _ ->
                                    ShellTileRunner.grantTileTrust(activity, spec.id, safeKind, spec.payload)
                                    refreshTrustHeader()
                                    executeVerifiedCommand()
                                }
                                .setNeutralButton("Run Once") { _, _ ->
                                    executeVerifiedCommand()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    }

                    trustBar.addView(hdrBtn("Run Command", SenviaUiChrome.PRIMARY_CYAN) {
                        runShellFn?.invoke()
                    })
                    trustBar.addView(hdrBtn("Revoke Trust", SenviaUiChrome.BORDER_TEAL) {
                        ShellTileRunner.revokeTileTrust(activity, spec.id)
                        refreshTrustHeader()
                        Toast.makeText(activity, "Revoked shell command trust for ${spec.title}", Toast.LENGTH_SHORT).show()
                    })
                    overlay.addView(trustBar)
                    // Never auto-run on open: display command preview awaiting explicit Run Command / Re-Run
                    tv.text = "Command preview (auto-run disabled for security):\n\n$ ${spec.payload}\n\nTap 'Run Command' or 'Re-Run' above to execute."
                    val sv = ScrollView(activity).apply {
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
                        addView(tv)
                    }
                    overlay.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 4 })
                } else {
                    val sv = ScrollView(activity).apply {
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
                        addView(tv)
                    }
                    overlay.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 8 })
                    val f = File(spec.payload)
                    tv.text = if (f.isFile && f.canRead()) {
                        runCatching { f.readText(StandardCharsets.UTF_8) }.getOrElse { "Unable to read ${f.name}: ${it.message}" }
                    } else {
                        spec.payload
                    }
                }
            }
        }
        content.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay.requestApplyInsets()
    }
}
