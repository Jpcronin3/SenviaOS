package com.senvia.workspace.shell

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.util.Log
import com.senvia.workspace.R
import com.senvia.workspace.config.SenviaAppVersion
import java.util.Locale
import java.io.File
import java.io.PrintWriter
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

/**
 * Transactional, schema-validated live configuration backed by Device-Protected Storage.
 *
 * - Resolves its path dynamically via `context.createDeviceProtectedStorageContext().filesDir`
 *   (never hard-coding user `0`).
 * - Retains its directory-level `FileObserver` (`CLOSE_WRITE or MOVED_TO`) in a strong field and
 *   debounces reload bursts (50ms) onto `bgHandler` off the render thread.
 * - Compiles and validates candidate JSON completely before atomically swapping `Snapshot`; on any
 *   syntax or schema error, preserves the last-known-good snapshot and records the exact failure path
 *   for `dumpsys`.
 */
class SenviaConfig(
    context: Context,
    private val bgHandler: Handler,
) {
    data class Theme(
        val background: Int = 0xFF030B0E.toInt(),
        val grid: Int = 0x1627848A,
        val primary: Int = 0xFF63D5D8.toInt(),
        val secondary: Int = 0xFF1F5E66.toInt(),
        val accent: Int = 0xFFD9C598.toInt(),
        val muted: Int = 0xFF486C72.toInt(),
        val text: Int = 0xFFE4F9FA.toInt(),
    )

    data class Snapshot(
        val generation: Long,
        val sha256: String,
        val enabled: Boolean,
        val designWidth: Float,
        val designHeight: Float,
        val cornerRadius: Float,
        val fps: Int,
        val idleFps: Int,
        val sampleMs: Long,
        val theme: Theme,
        val nodes: List<Node>,
    )

    sealed class ReloadResult {
        data class Success(val snapshot: Snapshot) : ReloadResult()
        data class Failure(val jsonPath: String, val reason: String) : ReloadResult()
    }

    private class ConfigValidationException(val jsonPath: String, message: String) :
        Exception("$jsonPath: $message")

    private val appContext: Context = context.applicationContext
    private val deContext: Context = context.createDeviceProtectedStorageContext()
    val configFile: File = resolveWritableConfigTarget(appContext)
    private val externalMirrorFile: File = File(Environment.getExternalStorageDirectory(), "Senvia/Config/$FILE_NAME")

    private val generationCounter = AtomicLong(0L)
    private val activeSnapshot = AtomicReference<Snapshot>(createBootstrapFallback())

    @Volatile var lastReloadError: String? = null
        private set
    @Volatile var lastReloadTimestampMs: Long = 0L
        private set

    private var onChangedCallback: ((Snapshot) -> Unit)? = null

    // Retained strong references so GC never collects the inotify FileObservers
    private var directoryObserver: FileObserver? = null
    private var externalDirectoryObserver: FileObserver? = null

    private val debouncedReload = Runnable {
        reloadNow()
    }

    val current: Snapshot
        get() = activeSnapshot.get()

    fun load(onChanged: ((Snapshot) -> Unit)? = null): ReloadResult {
        if (onChanged != null) onChangedCallback = onChanged
        ensureSeedFile()
        syncReadableExternalMirrorIfNewer()
        val result = reloadNow()
        startWatchingDirectory()
        return result
    }

    fun requestReload() {
        bgHandler.removeCallbacks(debouncedReload)
        bgHandler.postDelayed(debouncedReload, DEBOUNCE_MS)
    }

    private fun syncReadableExternalMirrorIfNewer() {
        if (!canAccessSharedExternalStorage()) return
        runCatching {
            if (!externalMirrorFile.isFile) return
            val len = externalMirrorFile.length()
            if (len <= 0L || len > MAX_CONFIG_BYTES) return
            if (configFile.isFile && configFile.length() > 0L && externalMirrorFile.lastModified() <= configFile.lastModified()) {
                return
            }
            val extRaw = externalMirrorFile.readText(Charsets.UTF_8)
            if (extRaw.contains("phone-pad") || !extRaw.contains("triadic-matrix")) return
            val probed = compileAndValidate(extRaw, 0L)
            if (probed.nodes.isEmpty()) return
            configFile.parentFile?.mkdirs()
            val tmp = File(configFile.parentFile, "$FILE_NAME.extsync.tmp")
            tmp.writeText(extRaw, Charsets.UTF_8)
            if (!tmp.renameTo(configFile)) {
                configFile.writeText(extRaw, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    @Synchronized
    fun reloadNow(): ReloadResult {
        lastReloadTimestampMs = System.currentTimeMillis()
        syncReadableExternalMirrorIfNewer()
        var usedBundledFallback = false
        val diskRaw: String? = try {
            if (configFile.isFile && configFile.length() in 1L..MAX_CONFIG_BYTES) {
                configFile.readText(Charsets.UTF_8)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to read ${configFile.absolutePath} (${t.message}); falling back to bundled raw config")
            null
        }

        val primaryRaw = diskRaw ?: readBundledRawJson().also { usedBundledFallback = true }

        return try {
            val nextGen = generationCounter.incrementAndGet()
            var candidate = compileAndValidate(primaryRaw, nextGen)
            if (candidate.nodes.isEmpty() && !usedBundledFallback) {
                val bundledRaw = readBundledRawJson()
                candidate = compileAndValidate(bundledRaw, nextGen)
                repairConfigFileWithBundled(bundledRaw)
            }
            activeSnapshot.set(candidate)
            lastReloadError = null
            Log.i(
                TAG,
                "Published senvia_root.json gen=${candidate.generation} " +
                    "sha256=${candidate.sha256.take(12)} nodes=${candidate.nodes.size} " +
                    "fps=${candidate.fps} idleFps=${candidate.idleFps}",
            )
            onChangedCallback?.invoke(candidate)
            ReloadResult.Success(candidate)
        } catch (cve: ConfigValidationException) {
            recoverWithBundledIfEmpty(cve.jsonPath, cve.message ?: "Validation failed")
        } catch (t: Throwable) {
            recoverWithBundledIfEmpty("$", "Malformed JSON: ${t.message}")
        }
    }

    private fun repairConfigFileWithBundled(bundledRaw: String) {
        runCatching {
            configFile.parentFile?.mkdirs()
            val tmp = File(configFile.parentFile, "$FILE_NAME.repair.tmp")
            tmp.writeText(bundledRaw, Charsets.UTF_8)
            if (!tmp.renameTo(configFile)) {
                configFile.writeText(bundledRaw, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun recoverWithBundledIfEmpty(jsonPath: String, reason: String): ReloadResult {
        if (activeSnapshot.get().nodes.isEmpty()) {
            val bundledTry = runCatching {
                val bundledRaw = readBundledRawJson()
                val nextGen = generationCounter.incrementAndGet()
                val fallbackSnap = compileAndValidate(bundledRaw, nextGen)
                activeSnapshot.set(fallbackSnap)
                repairConfigFileWithBundled(bundledRaw)
                onChangedCallback?.invoke(fallbackSnap)
                fallbackSnap
            }.getOrNull()
            if (bundledTry != null && bundledTry.nodes.isNotEmpty()) {
                lastReloadError = "[$jsonPath] $reason (auto-healed from bundled R.raw.senvia_root)"
                return ReloadResult.Success(bundledTry)
            }
        }
        return recordFailure(jsonPath, reason)
    }

    fun dump(pw: PrintWriter) {
        val snap = current
        pw.println("SenviaConfig:")
        pw.println("  path=${configFile.absolutePath}")
        pw.println("  generation=${snap.generation}")
        pw.println("  sha256=${snap.sha256}")
        pw.println("  enabled=${snap.enabled} size=${snap.designWidth}x${snap.designHeight}")
        pw.println("  fps=${snap.fps} idleFps=${snap.idleFps} sampleMs=${snap.sampleMs}")
        pw.println("  activeNodes=${snap.nodes.size}")
        pw.println("  lastReloadError=${lastReloadError ?: "none"}")
    }

    private fun recordFailure(path: String, detail: String): ReloadResult.Failure {
        val msg = "[$path] $detail"
        lastReloadError = msg
        Log.e(TAG, "Rejected senvia_root.json reload (preserving gen=${current.generation}): $msg")
        return ReloadResult.Failure(path, detail)
    }

    private fun compileAndValidate(rawJson: String, generation: Long): Snapshot {
        val root = JSONObject(rawJson)
        val enabled = root.optBoolean("enabled", true)

        val surfObj = root.optJSONObject("surface") ?: JSONObject()
        val width = requireFiniteFloat(surfObj, "width", 720f, "$.surface.width")
        val height = requireFiniteFloat(surfObj, "height", 1612f, "$.surface.height")
        val cornerRadius = requireFiniteFloat(surfObj, "cornerRadius", 18f, "$.surface.cornerRadius").coerceIn(0f, 64f)
        if (width < MIN_DIMENSION || width > MAX_DIMENSION) {
            throw ConfigValidationException("$.surface.width", "Must be in $MIN_DIMENSION..$MAX_DIMENSION")
        }
        if (height < MIN_DIMENSION || height > MAX_DIMENSION) {
            throw ConfigValidationException("$.surface.height", "Must be in $MIN_DIMENSION..$MAX_DIMENSION")
        }

        if (surfObj.has("fps") && surfObj.optInt("fps", -1) <= 0) {
            throw ConfigValidationException("$.surface.fps", "fps must be a positive integer")
        }
        val fps = surfObj.optInt("fps", DEFAULT_FPS).coerceIn(1, MAX_FPS)

        val rawIdleFps = surfObj.optInt("idleFps", 0)
        if (rawIdleFps < 0 || rawIdleFps > fps) {
            throw ConfigValidationException(
                "$.surface.idleFps",
                "idleFps ($rawIdleFps) must be 0 (event-only) or in 1..fps ($fps)",
            )
        }
        val sampleMs = surfObj.optLong("sampleMs", 250L)
        if (sampleMs < 40L || sampleMs > 10_000L) {
            throw ConfigValidationException("$.surface.sampleMs", "sampleMs must be in 40..10000")
        }

        val themeObj = root.optJSONObject("theme") ?: JSONObject()
        val theme = Theme(
            background = parseStrictColor(themeObj, "background", "#030B0E", "$.theme.background"),
            grid = parseStrictColor(themeObj, "grid", "#1627848A", "$.theme.grid"),
            primary = parseStrictColor(themeObj, "primary", "#63D5D8", "$.theme.primary"),
            secondary = parseStrictColor(themeObj, "secondary", "#1F5E66", "$.theme.secondary"),
            accent = parseStrictColor(themeObj, "accent", "#D9C598", "$.theme.accent"),
            muted = parseStrictColor(themeObj, "muted", "#486C72", "$.theme.muted"),
            text = parseStrictColor(themeObj, "text", "#E4F9FA", "$.theme.text"),
        )

        val arr = root.optJSONArray("nodes") ?: JSONArray()
        if (arr.length() > MAX_NODES) {
            throw ConfigValidationException("$.nodes", "Node count ${arr.length()} exceeds MAX_NODES ($MAX_NODES)")
        }

        val seenIds = HashSet<String>()
        val compiledNodes = ArrayList<Node>(arr.length())

        for (i in 0 until arr.length()) {
            val itemPath = "$.nodes[$i]"
            val obj = arr.optJSONObject(i)
                ?: throw ConfigValidationException(itemPath, "Node entry must be a JSON object")

            // Reject recursive nested node arrays
            if (obj.has("nodes") || obj.has("children")) {
                throw ConfigValidationException(itemPath, "Recursive nested node structures are not permitted")
            }

            val id = obj.optString("id", "").trim()
            if (id.isEmpty() || id.length > MAX_ID_LENGTH) {
                throw ConfigValidationException("$itemPath.id", "Node id must be 1..$MAX_ID_LENGTH chars")
            }
            if (!seenIds.add(id)) {
                throw ConfigValidationException("$itemPath.id", "Duplicate node id '$id'")
            }

            if (!obj.optBoolean("enabled", true)) continue

            val typeRaw = obj.optString("type", "")
            val type = SenviaNodeType.fromWire(typeRaw)
                ?: throw ConfigValidationException("$itemPath.type", "Unknown node type '$typeRaw'")

            val rawLabel = obj.optString("label", id.uppercase()).trim()
            val liveBannerUpper = SenviaAppVersion.bannerTag(deContext).uppercase(Locale.US)
            val label = resolveDynamicVersionLabel(rawLabel, liveBannerUpper)
            if (label.length > MAX_LABEL_LENGTH) {
                throw ConfigValidationException("$itemPath.label", "Label exceeds $MAX_LABEL_LENGTH chars")
            }

            val sourceRaw = obj.optString("source", "")
            val source = SenviaSourceId.fromWire(sourceRaw)
                ?: throw ConfigValidationException("$itemPath.source", "Unknown telemetry source '$sourceRaw'")

            val actionRaw = obj.optString("action", "none")
            val action = SenviaActionId.fromWire(actionRaw)
                ?: throw ConfigValidationException("$itemPath.action", "Disallowed action '$actionRaw'")

            val updateRaw = obj.optString("update", "change")
            val updatePolicy = SenviaUpdatePolicy.fromWire(updateRaw)
                ?: throw ConfigValidationException("$itemPath.update", "Unknown update policy '$updateRaw'")

            val x = requireFiniteFloat(obj, "x", Float.NaN, "$itemPath.x")
            val y = requireFiniteFloat(obj, "y", Float.NaN, "$itemPath.y")
            if (x.isNaN() || y.isNaN()) {
                throw ConfigValidationException(itemPath, "Finite x and y coordinates are required")
            }

            val radius = if (obj.has("radius")) {
                val r = requireFiniteFloat(obj, "radius", 0f, "$itemPath.radius")
                if (r <= 0f) throw ConfigValidationException("$itemPath.radius", "radius must be > 0")
                r
            } else {
                0f
            }

            val rect = if (radius > 0f) {
                val left = (x - radius).coerceIn(0f, width)
                val top = (y - radius).coerceIn(0f, height)
                val right = (x + radius).coerceIn(0f, width)
                val bottom = (y + radius).coerceIn(0f, height)
                if (right <= left || bottom <= top) {
                    throw ConfigValidationException(itemPath, "Radial node lies completely outside root plane")
                }
                RectF(left, top, right, bottom)
            } else {
                val nw = requireFiniteFloat(obj, "width", 0f, "$itemPath.width")
                val nh = requireFiniteFloat(obj, "height", 0f, "$itemPath.height")
                if (nw <= 0f || nh <= 0f) {
                    throw ConfigValidationException(itemPath, "Positive width and height are required")
                }
                val left = x.coerceIn(0f, width)
                val top = y.coerceIn(0f, height)
                val right = (x + nw).coerceIn(0f, width)
                val bottom = (y + nh).coerceIn(0f, height)
                if (right <= left || bottom <= top) {
                    throw ConfigValidationException(itemPath, "Node bounds lie outside root plane")
                }
                RectF(left, top, right, bottom)
            }

            val samples = obj.optInt("samples", SenviaTelemetry.SAMPLE_CAPACITY)
                .coerceIn(16, SenviaTelemetry.SAMPLE_CAPACITY)

            val effectiveLabel = when {
                id == "grove-library" -> "PLAYER"
                id == "config-panel" && label.equals("CFG", ignoreCase = true) -> "CONFIG"
                id == "triadic-state" && label.equals("TRIADIC RGB(Y)", ignoreCase = true) -> "SYS STATUS"
                else -> label
            }
            val effectiveSource = if (id == "grove-library" && source == SenviaSourceId.GROVE_STATE) {
                SenviaSourceId.AUDIO_LEVEL
            } else {
                source
            }
            val effectiveAction = if (id == "grove-library" && action == SenviaActionId.OPEN_GROVE) {
                SenviaActionId.OPEN_MEDIA_PLAYER
            } else {
                action
            }

            val candidateNode = Node(
                id = id,
                type = type,
                label = effectiveLabel,
                source = effectiveSource,
                bounds = rect,
                cx = x,
                cy = y,
                radius = radius,
                sampleCount = samples,
                updatePolicy = updatePolicy,
                action = effectiveAction,
            )

            // Reject overlapping interactive nodes where hit priority would be ambiguous
            for (existing in compiledNodes) {
                if (candidateNode.overlapsInteractive(existing)) {
                    throw ConfigValidationException(
                        itemPath,
                        "Interactive node '$id' overlaps interactive node '${existing.id}'",
                    )
                }
            }

            compiledNodes.add(candidateNode)
        }

        return Snapshot(
            generation = generation,
            sha256 = sha256Hex(rawJson),
            enabled = enabled,
            designWidth = width,
            designHeight = height,
            cornerRadius = cornerRadius,
            fps = fps,
            idleFps = rawIdleFps,
            sampleMs = sampleMs,
            theme = theme,
            nodes = List(compiledNodes.size) { compiledNodes[it] },
        )
    }

    private fun requireFiniteFloat(obj: JSONObject, key: String, defaultVal: Float, path: String): Float {
        if (!obj.has(key)) return defaultVal
        val d = obj.optDouble(key, Double.NaN)
        if (!d.isFinite()) {
            throw ConfigValidationException(path, "Expected finite number")
        }
        val f = d.toFloat()
        if (!f.isFinite()) {
            throw ConfigValidationException(path, "Float overflow")
        }
        return f
    }

    private fun parseStrictColor(obj: JSONObject, key: String, defaultHex: String, path: String): Int {
        val raw = if (obj.has(key)) obj.optString(key, "") else defaultHex
        val trimmed = raw.trim()
        if (!HEX_COLOR_REGEX.matches(trimmed)) {
            throw ConfigValidationException(path, "Color '$trimmed' must match #RRGGBB or #AARRGGBB")
        }
        return Color.parseColor(trimmed)
    }

    private fun ensureSeedFile() {
        if (configFile.isFile && configFile.length() > 0L) {
            val existing = runCatching { configFile.readText(Charsets.UTF_8) }.getOrDefault("")
            if ("\"phone-pad\"" !in existing && "\"triadic-matrix\"" in existing) {
                val migrated = migrateStaleVersionTokensInPlace(existing)
                migrateAppsFilesTileSwapOnce(migrated)
                return
            }
            runCatching {
                configFile.copyTo(File(configFile.parentFile, "$FILE_NAME.pre_v109.bak"), overwrite = true)
            }
        }
        try {
            configFile.parentFile?.mkdirs()
            val tmp = File(configFile.parentFile, "$FILE_NAME.seed.tmp")
            tmp.writeText(readBundledRawJson(), Charsets.UTF_8)
            tmp.renameTo(configFile)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to seed ${configFile.absolutePath}; running from raw resource", t)
        }
    }

    private fun migrateStaleVersionTokensInPlace(rawJson: String): String {
        val versionFixed = STALE_CANOPY_VERSION_REGEX.replace(rawJson, "SENVIA {{APP_VERSION}}")
        val updated = versionFixed
            .replace("\"label\": \"GROVE\"", "\"label\": \"PLAYER\"")
            .replace("\"label\": \"LIBRARY\"", "\"label\": \"PLAYER\"")
            .replace("\"source\": \"grove.state\"", "\"source\": \"audio.level\"")
            .replace("\"action\": \"open_grove\"", "\"action\": \"open_media_player\"")
            .replace("\"label\": \"EAR/TTS\"", "\"label\": \"AUDIO\"")
            .replace("\"label\": \"CFG\"", "\"label\": \"CONFIG\"")
            .replace("\"label\": \"TRIADIC RGB(Y)\"", "\"label\": \"SYS STATUS\"")
        if (updated != rawJson) {
            runCatching {
                val tmp = File(configFile.parentFile, "$FILE_NAME.ver.tmp")
                tmp.writeText(updated, Charsets.UTF_8)
                if (!tmp.renameTo(configFile)) {
                    configFile.writeText(updated, Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
        return updated
    }

    private fun migrateAppsFilesTileSwapOnce(rawJson: String) {
        runCatching {
            val prefs = deContext.getSharedPreferences("senvia_layout_migrations", Context.MODE_PRIVATE)
            if (prefs.getBoolean("v113_apps_files_swapped", false)) return
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("nodes") ?: return
            var appsObj: JSONObject? = null
            var filesObj: JSONObject? = null
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i) ?: continue
                when (n.optString("id")) {
                    "app-drawer" -> appsObj = n
                    "workspace-files" -> filesObj = n
                }
            }
            if (appsObj != null && filesObj != null &&
                appsObj.optInt("x", -1) == 36 && filesObj.optInt("x", -1) == 200
            ) {
                appsObj.put("x", 200)
                filesObj.put("x", 36)
                val tmp = File(configFile.parentFile, "$FILE_NAME.v113.tmp")
                tmp.writeText(root.toString(2), Charsets.UTF_8)
                tmp.renameTo(configFile)
            }
            prefs.edit().putBoolean("v113_apps_files_swapped", true).apply()
        }
    }

    private fun readBundledRawJson(): String =
        deContext.resources.openRawResource(R.raw.senvia_root).bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }

    @Suppress("DEPRECATION")
    private fun startWatchingDirectory() {
        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO
        if (directoryObserver == null) {
            val dir = configFile.parentFile
            if (dir != null) {
                runCatching {
                    dir.mkdirs()
                    val obs = object : FileObserver(dir.absolutePath, mask) {
                        override fun onEvent(event: Int, path: String?) {
                            if (path == FILE_NAME) {
                                requestReload()
                            }
                        }
                    }
                    obs.startWatching()
                    directoryObserver = obs
                }
            }
        }
        if (externalDirectoryObserver == null && canAccessSharedExternalStorage()) {
            val extDir = externalMirrorFile.parentFile
            if (extDir != null && (extDir.isDirectory || runCatching { extDir.mkdirs() }.getOrDefault(false))) {
                runCatching {
                    val extObs = object : FileObserver(extDir.absolutePath, mask) {
                        override fun onEvent(event: Int, path: String?) {
                            if (path == FILE_NAME) {
                                requestReload()
                            }
                        }
                    }
                    extObs.startWatching()
                    externalDirectoryObserver = extObs
                }
            }
        }
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_CHARS[v ushr 4])
            sb.append(HEX_CHARS[v and 0x0F])
        }
        return sb.toString()
    }

    private fun createBootstrapFallback(): Snapshot {
        val bundled = runCatching {
            compileAndValidate(readBundledRawJson(), 0L)
        }.getOrNull()
        if (bundled != null && bundled.nodes.isNotEmpty()) {
            return bundled
        }
        return Snapshot(
            generation = 0L,
            sha256 = "bootstrap",
            enabled = true,
            designWidth = 720f,
            designHeight = 1612f,
            cornerRadius = 18f,
            fps = DEFAULT_FPS,
            idleFps = 0,
            sampleMs = 250L,
            theme = Theme(),
            nodes = emptyList(),
        )
    }

    companion object {
        fun canAccessSharedExternalStorage(): Boolean {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Environment.isExternalStorageManager()
                } else {
                    val sharedDir = File(Environment.getExternalStorageDirectory(), "Senvia/Config")
                    (sharedDir.isDirectory || sharedDir.mkdirs()) && sharedDir.canWrite()
                }
            } catch (_: Throwable) {
                false
            }
        }

        private fun resolveWritableConfigTarget(ctx: Context): File {
            val baseDir = ctx.filesDir
            runCatching { baseDir.mkdirs() }
            return File(baseDir, FILE_NAME)
        }
        const val TAG = "SenviaConfig"
        const val FILE_NAME = "senvia_root.json"

        private const val DEBOUNCE_MS = 50L
        private const val DEFAULT_FPS = 24
        private const val MAX_FPS = 120
        private const val MIN_DIMENSION = 240f
        private const val MAX_DIMENSION = 8192f
        private const val MAX_NODES = 64
        private const val MAX_ID_LENGTH = 48
        private const val MAX_LABEL_LENGTH = 80
        private const val MAX_CONFIG_BYTES = 256 * 1024L

        private val HEX_COLOR_REGEX = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
        private val STALE_CANOPY_VERSION_REGEX = Regex("\\bSENVIA\\s+[vV][0-9]+\\.[0-9]+\\.[0-9A-Za-z._-]*")
        private const val HEX_CHARS = "0123456789abcdef"

        fun resolveDynamicVersionLabel(rawLabel: String, versionBannerUpper: String): String {
            val withTokens = rawLabel
                .replace("{{APP_VERSION}}", versionBannerUpper)
                .replace("{{VERSION}}", versionBannerUpper)
            return STALE_CANOPY_VERSION_REGEX.replace(withTokens, "SENVIA $versionBannerUpper")
        }
    }
}
