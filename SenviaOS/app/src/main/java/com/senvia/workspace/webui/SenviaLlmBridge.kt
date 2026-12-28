package com.senvia.workspace.webui

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.SystemClock
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.config.SenviaAppVersion
import com.senvia.workspace.config.SenviaLocaleManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.core.SenviaWorkspaceRoot
import com.senvia.workspace.grove.GroveCab01Gate
import com.senvia.workspace.grove.GroveKnowledgeIngestor
import com.senvia.workspace.grove.GroveQuery
import com.senvia.workspace.grove.PotosHeritageGovernance
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.net.PureArchiveExtractor
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * End-to-End Local LLM Provisioning, Runtime-State Machine & Inference Engine (`v1.1.4`).
 *
 * Binary Resolution Priority (strict `\x7fELF` verification — never shadowed by shell wrappers):
 *   1. APK-Bundled NDK Static Engine (`applicationInfo.nativeLibraryDir/libllama_server.so` & `libllama_cli.so`)
 *      — extracted by Android PackageManager with SELinux `apk_data_file` execute permissions on ALL Android 9..16 devices!
 *   2. Root Magisk Engine (`/data/local/senvia/bin/llama-server.bin` & `llama-cli.bin`)
 *   3. App Runtime Staged Engine (`files/runtime/bin/llama-server.bin` & `llama-cli.bin`)
 *   4. Termux Engine (`/data/data/com.termux/files/usr/bin/llama-server` & `llama-cli`)
 *   5. Local Ollama Daemon (`127.0.0.1:11434`)
 */
object SenviaLlmBridge {

    enum class RuntimeStage(val label: String, val readyForPrompt: Boolean) {
        UNPROVISIONED("UNPROVISIONED", false),
        PROVISIONING("PROVISIONING", false),
        AWAITING_MODEL("AWAITING MODEL", false),
        DOWNLOADING_MODEL("STAGING GGUF", false),
        STARTING_ENGINE("STARTING ENGINE", false),
        WARMING_MODEL("WARMING TENSORS", false),
        READY_INFER("READY • LIVE", true),
        INFERRING("INFERRING", false),
        RECOVERY_NEEDED("RUNTIME DIAGNOSTIC", false),
    }

    data class CatalogModelSpec(
        val id: String,
        val title: String,
        val fileName: String,
        val sizeMb: Int,
        val ramHint: String,
        val downloadUrl: String,
    )

    val CURATED_GGUF_CATALOG: List<CatalogModelSpec> = listOf(
        CatalogModelSpec(
            id = "qwen2.5-0.5b-q4",
            title = "Qwen2.5-0.5B-Instruct Q4_K_M",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeMb = 398,
            ramHint = "3GB SAFE • Fast Starter",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf?download=true",
        ),
        CatalogModelSpec(
            id = "smollm2-360m-q8",
            title = "SmolLM2-360M-Instruct Q8_0",
            fileName = "smollm2-360m-instruct-q8_0.gguf",
            sizeMb = 386,
            ramHint = "3GB SAFE • Ultra-Light Reflex",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct-Q8_0.gguf?download=true",
        ),
        CatalogModelSpec(
            id = "tinyllama-1.1b-q4",
            title = "TinyLlama-1.1B-Chat-v1.0 Q4_K_M",
            fileName = "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf",
            sizeMb = 669,
            ramHint = "3GB SAFE • Balanced 1.1B",
            downloadUrl = "https://huggingface.co/TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF/resolve/main/tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf?download=true",
        ),
        CatalogModelSpec(
            id = "llama-3.2-1b-q4",
            title = "Llama-3.2-1B-Instruct Q4_K_M",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeMb = 808,
            ramHint = "3GB SAFE • General Assistant",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf?download=true",
        ),
        CatalogModelSpec(
            id = "qwen2.5-coder-1.5b-q4",
            title = "Qwen2.5-Coder-1.5B-Instruct Q4_K_M",
            fileName = "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            sizeMb = 986,
            ramHint = "3GB MAX • Sound-to-Prompt & Code",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf?download=true",
        ),
        CatalogModelSpec(
            id = "lfm3-omni-2b-q4",
            title = "LiquidAI LFM3-Omni-2B Q4_K_M",
            fileName = "LFM3-Omni-2B-Q4_K_M.gguf",
            sizeMb = 1240,
            ramHint = "Termux / 3GB TIGHT • Omni & Tool RAG",
            downloadUrl = "https://huggingface.co/LiquidAI/LFM2-1.2B-GGUF/resolve/main/LFM2-1.2B-Q4_K_M.gguf?download=true",
        ),
        CatalogModelSpec(
            id = "gemma-2-2b-q4",
            title = "Gemma-2-2B-It Q4_K_M",
            fileName = "gemma-2-2b-it-Q4_K_M.gguf",
            sizeMb = 1630,
            ramHint = "4GB+ RAM • Deep Reasoner",
            downloadUrl = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf?download=true",
        ),
    )

    private data class HttpResult(val code: Int, val body: String)

    const val DEFAULT_LLAMA_PORT = 8081
    private const val STATIC_UA = "curl/8.11.0-senvia"

    private val starting = AtomicBoolean(false)
    private val downloadingModelFlag = AtomicBoolean(false)
    private val inferringFlag = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    @Volatile private var activeHttpConn: HttpURLConnection? = null
    @Volatile private var activeCliProc: Process? = null
    @Volatile var liveStreamThinking: String = ""
        private set
    @Volatile var liveStreamAnswer: String = ""
        private set
    @Volatile var liveStreamGroveRefs: String = ""
        private set

    fun cancelActiveGeneration(): Boolean {
        val wasBusy = inferringFlag.get()
        cancelRequested.set(true)
        runCatching { activeHttpConn?.disconnect() }
        runCatching { activeCliProc?.destroyForcibly() }
        return wasBusy
    }
    private val stageProgress = AtomicInteger(0)

    @Volatile private var managedServerProc: Process? = null
    @Volatile var activePort: Int = DEFAULT_LLAMA_PORT
        private set
    @Volatile var activeModelPath: String = ""
        private set
    @Volatile var safeLowRamMode: Boolean = false
        private set
    @Volatile var currentStage: RuntimeStage = RuntimeStage.UNPROVISIONED
        private set
    @Volatile var lastStatusHeadline: String = "Inspecting local NDK & GGUF runtime..."
        private set
    @Volatile var lastStatusDetail: String = ""
        private set
    @Volatile var issueCode: String = ""
        private set
    @Volatile var recoveryHint: String = ""
        private set
    @Volatile var recommendedAction: String = ""
        private set

    @Volatile private var pendingThreadResize: Boolean = false
    @Volatile private var cachedGgufList: List<File> = emptyList()
    @Volatile private var lastGgufScanMs: Long = 0L
    private val threadResizeSeq = AtomicInteger(0)

    val isDownloadingModel: Boolean
        get() = downloadingModelFlag.get()

    val isInferringNow: Boolean
        get() = inferringFlag.get()

    val isBusy: Boolean
        get() = starting.get() || downloadingModelFlag.get() || inferringFlag.get()

    fun managedServerPid(): Int {
        val proc = managedServerProc ?: return -1
        if (!proc.isAlive) return -1
        return runCatching {
            val m = proc.javaClass.getMethod("pid")
            (m.invoke(proc) as? Number)?.toInt() ?: -1
        }.getOrElse {
            runCatching {
                val f = proc.javaClass.getDeclaredField("pid")
                f.isAccessible = true
                f.getInt(proc)
            }.getOrDefault(-1)
        }
    }

    fun applyLiveThreadScaling(
        context: Context,
        decodeThreads: Int,
        batchThreads: Int = SenviaPreferences.llmBatchThreads(context),
        onComplete: ((String) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        val t = decodeThreads.coerceIn(1, 8)
        val tb = batchThreads.coerceIn(1, 8)
        SenviaPreferences.setLlmThreads(appCtx, t)
        SenviaPreferences.setLlmBatchThreads(appCtx, tb)
        runCatching { SenviaWorkspaceRoot.get(appCtx).telemetry.syncCpuGraphPrefs() }

        applyProcessAffinityBestEffort(t)

        if (inferringFlag.get()) {
            pendingThreadResize = true
            lastStatusDetail = "Active stream preserved • queued -t $t / -tb $tb"
            SenviaActivityLog.emit(SenviaActivityLog.Tag.LLM, "Queued warm thread resize -> -t $t / -tb $tb after reply")
            onComplete?.invoke("LLM -t $t • -tb $tb (queued after active reply)")
            return
        }

        val livePort = findLiveLlamaPort(appCtx)
        if (livePort != null && managedServerProc?.isAlive == true) {
            val seq = threadResizeSeq.incrementAndGet()
            Thread({
                runCatching { Thread.sleep(520) }
                if (seq != threadResizeSeq.get()) return@Thread
                if (inferringFlag.get()) {
                    pendingThreadResize = true
                    onComplete?.invoke("LLM -t $t • -tb $tb (queued)")
                    return@Thread
                }
                ensureInitializedAsync(
                    context = appCtx,
                    requestedModelPath = activeModelPath.takeIf { it.isNotBlank() },
                    forceRestartServer = true,
                ) {
                    onComplete?.invoke("Live-resized llama-server -> -t $t • -tb $tb")
                }
            }, "senvia-llm-thread-scale").apply { isDaemon = true; start() }
        } else {
            refreshPassiveStage(appCtx)
            onComplete?.invoke("Staged LLM threads -> -t $t • -tb $tb")
        }
    }

    private fun applyProcessAffinityBestEffort(activeThreads: Int) {
        val pid = managedServerPid()
        if (pid <= 0) return
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        val pinned = activeThreads.coerceIn(1, cores)
        // Prefer highest-indexed cores on big.LITTLE (e.g. cores 4..7 on 8-core), or 0..(pinned-1) on symmetric 4-core
        var mask = 0
        if (cores >= 8 && pinned <= 4) {
            for (k in (cores - pinned) until cores) mask = mask or (1 shl k)
        } else {
            for (k in 0 until pinned) mask = mask or (1 shl k)
        }
        val hexMask = java.lang.Integer.toHexString(mask.coerceAtLeast(1))
        Thread({
            runCatching {
                ProcessBuilder("/system/bin/sh", "-c", "taskset -ap $hexMask $pid >/dev/null 2>&1 || true")
                    .start().waitFor(1, TimeUnit.SECONDS)
            }
        }, "senvia-affinity").apply { isDaemon = true; start() }
    }

    fun clearDiagnosticState(context: Context) {
        issueCode = ""
        recoveryHint = ""
        recommendedAction = ""
        refreshPassiveStage(context)
    }

    fun enableSafeLowRamAndRestartAsync(
        context: Context,
        requestedModelPath: String? = null,
        onComplete: ((String) -> Unit)? = null,
    ) {
        safeLowRamMode = true
        issueCode = ""
        recoveryHint = ""
        recommendedAction = ""
        stopManagedServer()
        ensureInitializedAsync(
            context = context,
            requestedModelPath = requestedModelPath ?: activeModelPath.takeIf { it.isNotBlank() },
            forceRestartServer = true,
            onComplete = onComplete,
        )
    }

    fun stopManagedServer() {
        runCatching { managedServerProc?.destroyForcibly() }
        managedServerProc = null
        runCatching {
            ProcessBuilder("su", "-c", "killall -9 llama-server libllama_server.so llama-server.bin 2>/dev/null || true")
                .start().waitFor(2, TimeUnit.SECONDS)
        }
    }

    private fun freeRamMb(context: Context): Long =
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching 1024L
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.availMem / (1024L * 1024L)
        }.getOrDefault(1024L)

    private fun isCompactRamDevice(context: Context): Boolean =
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching true
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.totalMem in 1L..(3_850L * 1024L * 1024L)
        }.getOrDefault(true)

    fun effectiveCtxTokens(context: Context): Int {
        if (safeLowRamMode) return 512
        val pref = SenviaPreferences.llmCtxSize(context).coerceIn(512, 8192)
        // Compact (<3.5GB) hosts cap safely at 4K with q8_0 KV quantization; 4GB+ hosts honor full 6K (6144) and 8K (8192)!
        return if (isCompactRamDevice(context)) pref.coerceAtMost(4096) else pref
    }

    private fun isRealElfBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 32_768L) return false
        return PureArchiveExtractor.isElfBinary(file)
    }

    fun findBinary(context: Context, rawName: String): File? {
        val nativeDir = runCatching { File(context.applicationInfo.nativeLibraryDir) }.getOrNull()
        val jniLibName = when (rawName) {
            "llama-server" -> "libllama_server.so"
            "llama-cli" -> "libllama_cli.so"
            else -> "lib${rawName.replace('-', '_')}.so"
        }
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        val candidates = buildList {
            if (nativeDir != null) add(File(nativeDir, jniLibName))
            add(File("/data/local/senvia/bin/$rawName.bin"))
            add(File(rtRoot, "bin/$rawName.bin"))
            add(File("/data/data/com.termux/files/usr/bin/$rawName"))
            add(File("/data/data/com.termux/files/home/llama.cpp/build/bin/$rawName"))
        }
        return candidates.firstOrNull { isRealElfBinary(it) }
    }

    fun engineSourceLabel(context: Context): String {
        val srv = findBinary(context, "llama-server")
        val cli = findBinary(context, "llama-cli")
        val chosen = srv ?: cli
        return when {
            chosen != null && chosen.name.startsWith("libllama_") -> "APK-NDK (${chosen.name})"
            chosen != null && chosen.absolutePath.startsWith("/data/local/senvia") -> "Root Magisk (${chosen.name})"
            chosen != null && chosen.absolutePath.contains("com.termux") -> "Termux (${chosen.name})"
            chosen != null -> "Staged Runtime (${chosen.name})"
            isPortOpen(11434, 50) -> "Ollama (:11434)"
            else -> "Unprovisioned"
        }
    }

    private fun buildLdLibraryPath(context: Context): String {
        val nativeDir = runCatching { context.applicationInfo.nativeLibraryDir ?: "" }.getOrDefault("")
        val rtLib = File(SenviaRuntimeBootstrap.runtimeRoot(context), "lib").absolutePath
        return listOf(nativeDir, rtLib, "/data/local/senvia/lib", "/data/data/com.termux/files/usr/lib")
            .filter { it.isNotBlank() }
            .joinToString(":")
    }

    private fun verifyBinaryRunsOnCpu(context: Context, binFile: File): Pair<Boolean, String> {
        return try {
            val p = spawnNativeBinary(context, binFile, listOf("--version"), null)
            val finished = p.waitFor(5, TimeUnit.SECONDS)
            if (!finished) {
                runCatching { p.destroyForcibly() }
                return true to "OK"
            }
            val code = p.exitValue()
            val errOut = runCatching {
                (p.errorStream.bufferedReader().readText() + "\n" + p.inputStream.bufferedReader().readText()).trim()
            }.getOrDefault("")
            when {
                code == 0 -> true to "OK"
                code == 132 || "Illegal instruction" in errOut -> {
                    issueCode = "SIGILL_ISA"
                    recommendedAction = "PROVISION_ENGINE"
                    false to "CPU instruction mismatch (SIGILL exit 132 on Cortex-A53). Rebuild APK with ./build_apk_cli.sh (which runs ./build_llama_ndk.sh for baseline ARMv8.0-A)."
                }
                code == 137 -> {
                    issueCode = "OOM_MEMORY"
                    recommendedAction = "SAFE_512_CTX"
                    false to "Low free RAM (exit 137). Switch to Safe 512-Ctx Mode or a 360M–0.5B Q4 model."
                }
                "CANNOT LINK EXECUTABLE" in errOut -> {
                    issueCode = "LINKER_MISSING_SO"
                    recommendedAction = "PROVISION_ENGINE"
                    false to "Missing shared library (${errOut.lines().firstOrNull() ?: "linker"}). Rebuild static NDK engine via ./build_apk_cli.sh or re-provision."
                }
                "Permission denied" in errOut || code == 126 -> {
                    issueCode = "SELINUX_EXEC"
                    recommendedAction = "PROVISION_ENGINE"
                    false to "SELinux blocked execution from app data. Use APK-bundled libllama_server.so (./build_apk_cli.sh) or grant Magisk root."
                }
                else -> true to "OK"
            }
        } catch (t: Throwable) {
            issueCode = "EXEC_EXCEPTION"
            recommendedAction = "PROVISION_ENGINE"
            false to "Binary probe failed: ${t.message}"
        }
    }

    fun configuredLlamaPort(context: Context): Int {
        val candidates = listOf(
            File("/data/local/senvia/config/llama.conf"),
            File(SenviaRuntimeBootstrap.runtimeRoot(context), "config/llama.conf"),
        )
        for (f in candidates) {
            if (!f.isFile) continue
            runCatching {
                for (ln in f.readLines(StandardCharsets.UTF_8)) {
                    if (ln.startsWith("LLAMA_PORT=")) {
                        val p = ln.substringAfter('=').trim().trim('"', '\'').toIntOrNull()
                        if (p != null && p in 1024..65535) return p
                    }
                }
            }
        }
        return DEFAULT_LLAMA_PORT
    }

    fun findLiveLlamaPort(context: Context): Int? {
        val cfgPort = configuredLlamaPort(context)
        val ports = linkedSetOf(cfgPort, 8081, 8080)
        for (p in ports) {
            if (isPortOpen(p, 75)) return p
        }
        return null
    }

    private fun checkLlamaHttpHealth(port: Int): Int {
        return try {
            val conn = (URL("http://127.0.0.1:$port/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 450
                readTimeout = 700
            }
            conn.responseCode
        } catch (_: Throwable) {
            -1
        }
    }

    fun discoverOllamaModels(): List<String> {
        if (!isPortOpen(11434, 70)) return emptyList()
        return runCatching {
            val conn = (URL("http://127.0.0.1:11434/api/tags").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 450
                readTimeout = 800
            }
            if (conn.responseCode !in 200..299) return emptyList()
            val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val arr = JSONObject(body).optJSONArray("models") ?: return emptyList()
            val names = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i)?.optString("name", "")?.trim().orEmpty()
                if (n.isNotEmpty()) names.add(n)
            }
            names
        }.getOrDefault(emptyList())
    }

    fun invalidateModelScanCache() {
        lastGgufScanMs = 0L
    }

    fun discoverGgufModels(context: Context): List<File> {
        val nowMs = SystemClock.uptimeMillis()
        if (cachedGgufList.isNotEmpty() && (nowMs - lastGgufScanMs) in 0L..4000L) {
            return cachedGgufList
        }
        val found = LinkedHashMap<String, File>()
        val ext = Environment.getExternalStorageDirectory()
        val wsShared = AndroidWorkspaceStorage(context).sharedRoot()
        val roots = buildList {
            add(File(wsShared, "Models/Language"))
            add(File(wsShared, "Models"))
            add(File(ext, "Senvia/Models/Language"))
            add(File(ext, "Senvia/Models"))
            add(File(ext, "Models"))
            add(File(ext, "Download"))
            add(File("/sdcard/Senvia/Models/Language"))
            add(File("/sdcard/Senvia/Models"))
            add(File("/sdcard/Download"))
            add(File("/data/media/0/Senvia/Models/Language"))
            add(File("/data/media/0/Senvia/Models"))
            add(File("/data/media/0/Download"))
            add(File("/data/local/senvia/models"))
            add(File("/data/data/com.termux/files/home/models"))
            add(File("/data/data/com.termux/files/home/llama.cpp/models"))
            add(File(SenviaRuntimeBootstrap.runtimeRoot(context), "models"))
            context.getExternalFilesDirs(null)?.filterNotNull()?.forEach { d ->
                add(File(d, "Models"))
                val sdRoot = d.parentFile?.parentFile?.parentFile?.parentFile
                if (sdRoot != null) {
                    add(File(sdRoot, "Senvia/Models/Language"))
                    add(File(sdRoot, "Senvia/Models"))
                    add(File(sdRoot, "Download"))
                }
            }
        }

        fun recordIfGguf(f: File) {
            if (f.name.endsWith(".gguf", ignoreCase = true) && f.isFile && f.length() > 1024L) {
                val normPath = f.absolutePath.replaceFirst("^/data/media/0/".toRegex(), "/storage/emulated/0/")
                found.putIfAbsent(normPath.lowercase(), File(normPath).takeIf { it.isFile } ?: f)
            }
        }

        for (dir in roots) {
            val files = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (f in files) {
                if (f.isFile) {
                    recordIfGguf(f)
                } else if (f.isDirectory) {
                    val sub = runCatching { f.listFiles() }.getOrNull() ?: continue
                    for (sf in sub) {
                        if (sf.isFile) recordIfGguf(sf)
                    }
                }
            }
        }

        if (found.isEmpty()) {
            runCatching {
                val p = ProcessBuilder(
                    "su", "-c",
                    "pm grant com.senvia.workspace android.permission.READ_EXTERNAL_STORAGE 2>/dev/null || true; " +
                        "pm grant com.senvia.workspace android.permission.WRITE_EXTERNAL_STORAGE 2>/dev/null || true; " +
                        "appops set com.senvia.workspace MANAGE_EXTERNAL_STORAGE allow 2>/dev/null || true; " +
                        "find /data/media/0/Senvia /data/media/0/Download /data/local/senvia/models -maxdepth 4 -iname '*.gguf' 2>/dev/null"
                ).start()
                val lines = p.inputStream.bufferedReader().use { it.readLines() }
                p.waitFor(3, TimeUnit.SECONDS)
                for (ln in lines) {
                    val raw = ln.trim()
                    if (raw.endsWith(".gguf", ignoreCase = true)) {
                        val userPath = raw.replaceFirst("^/data/media/0/".toRegex(), "/storage/emulated/0/")
                        val uf = File(userPath)
                        found.putIfAbsent(userPath.lowercase(), if (uf.isFile) uf else File(raw))
                    }
                }
            }
        }

        if (activeModelPath.endsWith(".gguf", ignoreCase = true)) {
            val af = File(activeModelPath)
            if (af.exists()) found.putIfAbsent(activeModelPath.lowercase(), af)
        }

        val sorted = found.values.sortedBy { it.name.lowercase() }
        cachedGgufList = sorted
        lastGgufScanMs = SystemClock.uptimeMillis()
        return sorted
    }

    fun isCatalogModelInstalled(context: Context, spec: CatalogModelSpec): File? =
        discoverGgufModels(context).firstOrNull { it.name.equals(spec.fileName, ignoreCase = true) }

    fun downloadCatalogGgufAsync(
        context: Context,
        catalogId: String,
        autoStartAfterDownload: Boolean = true,
        onComplete: ((Boolean, String) -> Unit)? = null,
    ) {
        val spec = CURATED_GGUF_CATALOG.firstOrNull { it.id == catalogId } ?: run {
            onComplete?.invoke(false, "Catalog entry '$catalogId' not found")
            return
        }
        if (!downloadingModelFlag.compareAndSet(false, true)) {
            onComplete?.invoke(false, "Model download already active")
            return
        }
        val appCtx = context.applicationContext
        Thread({
            try {
                val destDir = runCatching {
                    File(AndroidWorkspaceStorage(appCtx).sharedRoot(), "Models/Language").apply { mkdirs() }
                        .takeIf { it.canWrite() }
                }.getOrNull() ?: File(SenviaRuntimeBootstrap.runtimeRoot(appCtx), "models").apply { mkdirs() }

                val outFile = File(destDir, spec.fileName)
                val partFile = File(destDir, "${spec.fileName}.part")
                issueCode = ""
                recoveryHint = ""
                recommendedAction = ""
                currentStage = RuntimeStage.DOWNLOADING_MODEL
                stageProgress.set(2)
                lastStatusHeadline = "Staging ${spec.title}"
                lastStatusDetail = "Connecting to Hugging Face CDN (0 / ${spec.sizeMb} MB)..."

                var curUrl = spec.downloadUrl
                var conn: HttpURLConnection? = null
                for (hop in 0 until 8) {
                    val c = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15_000
                        readTimeout = 180_000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", STATIC_UA)
                    }
                    val code = c.responseCode
                    if (code in 301..308) {
                        val loc = c.getHeaderField("Location") ?: break
                        curUrl = URL(URL(curUrl), loc).toString()
                        c.disconnect()
                        continue
                    }
                    conn = c
                    break
                }

                if (conn == null || conn.responseCode !in 200..299) {
                    val code = conn?.responseCode ?: -1
                    issueCode = "MODEL_DOWNLOAD_HTTP"
                    recoveryHint = "Hugging Face CDN returned HTTP $code for ${spec.title}. Check network or Guard firewall rules."
                    recommendedAction = "DOWNLOAD_STARTER"
                    currentStage = RuntimeStage.RECOVERY_NEEDED
                    lastStatusHeadline = "Model Staging Paused (HTTP $code)"
                    lastStatusDetail = recoveryHint
                    onComplete?.invoke(false, recoveryHint)
                    return@Thread
                }

                val totalLen = conn.contentLengthLong
                val expectedBytes = if (totalLen > 0) totalLen else spec.sizeMb.toLong() * 1024L * 1024L
                var downloaded = 0L
                var lastReportMs = 0L
                val buf = ByteArray(65536)

                conn.inputStream.use { ins ->
                    partFile.outputStream().use { outs ->
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            outs.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 350L) {
                                lastReportMs = now
                                val mb = downloaded / (1024L * 1024L)
                                val totMb = (expectedBytes / (1024L * 1024L)).coerceAtLeast(1L)
                                val pct = ((downloaded * 100L) / expectedBytes).toInt().coerceIn(1, 99)
                                stageProgress.set(pct)
                                lastStatusHeadline = "Staging ${spec.title} ($pct%)"
                                lastStatusDetail = "$mb / $totMb MB written to ${destDir.name}"
                            }
                        }
                    }
                }

                if (partFile.length() > 4 * 1024 * 1024L) {
                    if (outFile.exists()) outFile.delete()
                    if (!partFile.renameTo(outFile)) {
                        partFile.copyTo(outFile, overwrite = true)
                        partFile.delete()
                    }
                    activeModelPath = outFile.absolutePath
                    stageProgress.set(100)
                    val msg = "Staged ${outFile.name} (${outFile.length() / (1024L * 1024L)} MB)"
                    lastStatusHeadline = msg
                    lastStatusDetail = "Preparing local inference engine..."
                    SenviaActivityLog.emit(SenviaActivityLog.Tag.LLM, msg)
                    downloadingModelFlag.set(false)
                    if (autoStartAfterDownload) {
                        ensureInitializedAsync(appCtx, requestedModelPath = outFile.absolutePath) {
                            onComplete?.invoke(true, msg)
                        }
                    } else {
                        refreshPassiveStage(appCtx)
                        onComplete?.invoke(true, msg)
                    }
                    return@Thread
                } else {
                    partFile.delete()
                    issueCode = "MODEL_TRUNCATED"
                    recoveryHint = "Transfer interrupted before completion for ${spec.title}."
                    recommendedAction = "DOWNLOAD_STARTER"
                    currentStage = RuntimeStage.RECOVERY_NEEDED
                    lastStatusHeadline = "Model Transfer Interrupted"
                    lastStatusDetail = recoveryHint
                    onComplete?.invoke(false, recoveryHint)
                }
            } catch (t: Throwable) {
                issueCode = "MODEL_NET_ERR"
                recoveryHint = "Network transfer interrupted: ${t.message ?: t.javaClass.simpleName}"
                recommendedAction = "DOWNLOAD_STARTER"
                currentStage = RuntimeStage.RECOVERY_NEEDED
                lastStatusHeadline = "Model Transfer Interrupted"
                lastStatusDetail = recoveryHint
                onComplete?.invoke(false, recoveryHint)
            } finally {
                downloadingModelFlag.set(false)
            }
        }, "senvia-gguf-downloader").apply { isDaemon = true; start() }
    }

    fun isPortOpen(port: Int, timeoutMs: Int = 75): Boolean =
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }

    private fun refreshPassiveStage(context: Context) {
        if (isBusy) return
        val appCtx = context.applicationContext
        val livePort = findLiveLlamaPort(appCtx)
        val ollamaLive = isPortOpen(11434, 55)
        val srvBin = findBinary(appCtx, "llama-server")
        val cliBin = findBinary(appCtx, "llama-cli")
        val models = discoverGgufModels(appCtx)

        if (issueCode.isNotEmpty()) {
            currentStage = RuntimeStage.RECOVERY_NEEDED
            return
        }

        if (livePort != null) {
            val hc = checkLlamaHttpHealth(livePort)
            activePort = livePort
            if (hc == 503) {
                currentStage = RuntimeStage.WARMING_MODEL
                stageProgress.set(68)
                lastStatusHeadline = "Warming GGUF Tensors on 127.0.0.1:$livePort"
                lastStatusDetail = "Mapping weights into memory (HTTP 503 -> 200)..."
            } else {
                currentStage = RuntimeStage.READY_INFER
                stageProgress.set(100)
                val mName = File(activeModelPath.ifBlank { models.firstOrNull()?.name ?: "active.gguf" }).name
                lastStatusHeadline = "READY • llama-server @ 127.0.0.1:$livePort"
                lastStatusDetail = "$mName • ctx=${effectiveCtxTokens(appCtx)} • -t ${SenviaPreferences.llmThreads(appCtx)}/-tb ${SenviaPreferences.llmBatchThreads(appCtx)} • ${engineSourceLabel(appCtx)}"
            }
            return
        }

        if (ollamaLive) {
            activePort = 11434
            currentStage = RuntimeStage.READY_INFER
            stageProgress.set(100)
            val tags = discoverOllamaModels()
            lastStatusHeadline = "READY • Ollama @ 127.0.0.1:11434"
            lastStatusDetail = if (tags.isNotEmpty()) "Models: ${tags.joinToString(", ")}" else "Daemon online — select or pull model"
            return
        }

        if (srvBin == null && cliBin == null) {
            currentStage = RuntimeStage.UNPROVISIONED
            stageProgress.set(0)
            lastStatusHeadline = "Runtime Engine Unprovisioned"
            lastStatusDetail = "Tap 'Provision Engine' below (or build APK with ./build_apk_cli.sh to embed NDK ARMv8.0 engine)."
            recommendedAction = "PROVISION_ENGINE"
            return
        }

        if (models.isEmpty()) {
            currentStage = RuntimeStage.AWAITING_MODEL
            stageProgress.set(35)
            lastStatusHeadline = "Engine Verified • Awaiting Local .gguf Model"
            lastStatusDetail = "${engineSourceLabel(appCtx)} ready. Tap 'Get Starter 0.5B GGUF' or 'Browse .gguf'."
            recommendedAction = "DOWNLOAD_STARTER"
            return
        }

        val chosen = File(activeModelPath).takeIf { it.isFile } ?: models.first()
        activeModelPath = chosen.absolutePath
        if (srvBin != null) {
            currentStage = RuntimeStage.READY_INFER
            stageProgress.set(85)
            lastStatusHeadline = "Standby • Ready to Auto-Boot ${chosen.name}"
            lastStatusDetail = "${engineSourceLabel(appCtx)} • Tap 'Start Server' or send a prompt to auto-launch :${configuredLlamaPort(appCtx)}"
        } else {
            currentStage = RuntimeStage.READY_INFER
            stageProgress.set(90)
            lastStatusHeadline = "READY • Direct CLI Engine (${chosen.name})"
            lastStatusDetail = "${engineSourceLabel(appCtx)} • Direct one-shot inference active"
        }
    }

    fun ensureInitializedAsync(
        context: Context,
        requestedModelPath: String? = null,
        forceInstallBinaries: Boolean = false,
        forceRestartServer: Boolean = false,
        onComplete: ((String) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        issueCode = ""
        recoveryHint = ""
        recommendedAction = ""
        if (requestedModelPath != null && requestedModelPath.startsWith("ollama:")) {
            activeModelPath = requestedModelPath
            activePort = 11434
            issueCode = ""
            recoveryHint = ""
            currentStage = RuntimeStage.READY_INFER
            stageProgress.set(100)
            lastStatusHeadline = "READY • Ollama (${requestedModelPath.removePrefix("ollama:")})"
            lastStatusDetail = "Connected to 127.0.0.1:11434"
            onComplete?.invoke(lastStatusHeadline)
            return
        }
        if (!starting.compareAndSet(false, true)) {
            onComplete?.invoke(lastStatusHeadline)
            return
        }

        val telemetry = runCatching { SenviaWorkspaceRoot.get(appCtx).telemetry }.getOrNull()
        telemetry?.notifyLlmLifecycle(loading = true, failed = false)

        Thread({
            try {
                bootOrProvisionBlocking(
                    appCtx = appCtx,
                    requestedModelPath = requestedModelPath,
                    forceInstallBinaries = forceInstallBinaries,
                    forceRestartServer = forceRestartServer,
                )
                val failed = currentStage == RuntimeStage.RECOVERY_NEEDED
                telemetry?.notifyLlmLifecycle(loading = false, failed = failed)
            } catch (t: Throwable) {
                issueCode = "INIT_EXCEPTION"
                recoveryHint = "Supervisor init halted: ${t.message ?: t.javaClass.simpleName}"
                recommendedAction = "PROVISION_ENGINE"
                currentStage = RuntimeStage.RECOVERY_NEEDED
                lastStatusHeadline = "Supervisor Diagnostic"
                lastStatusDetail = recoveryHint
                telemetry?.notifyLlmLifecycle(loading = false, failed = true)
            } finally {
                starting.set(false)
                onComplete?.invoke(lastStatusHeadline)
            }
        }, "senvia-llm-supervisor").apply { isDaemon = true; start() }
    }

    private fun bootOrProvisionBlocking(
        appCtx: Context,
        requestedModelPath: String?,
        forceInstallBinaries: Boolean,
        forceRestartServer: Boolean,
    ): Boolean {
        SenviaRuntimeBootstrap.ensureExtracted(appCtx)
        issueCode = ""
        recoveryHint = ""
        recommendedAction = ""

        val targetPort = configuredLlamaPort(appCtx)
        activePort = targetPort

        var srvBin = findBinary(appCtx, "llama-server")
        var cliBin = findBinary(appCtx, "llama-cli")

        if (forceInstallBinaries || (srvBin == null && cliBin == null && !isPortOpen(11434, 60))) {
            currentStage = RuntimeStage.PROVISIONING
            stageProgress.set(15)
            lastStatusHeadline = "Provisioning ARM64 llama.cpp Engine..."
            lastStatusDetail = "Checking local NDK nativeLibraryDir, Termux & GitHub Release CDN..."
            val staged = downloadAndStageLlamaJvm(appCtx)
            if (!staged) {
                runCatching { runCtlCommand(appCtx, "setup-llama") }
            }
            srvBin = findBinary(appCtx, "llama-server")
            cliBin = findBinary(appCtx, "llama-cli")
        } else {
            runCatching { runCtlCommand(appCtx, "init-workspace") }
        }

        val models = discoverGgufModels(appCtx)
        val targetModel: File? = when {
            !requestedModelPath.isNullOrBlank() && !requestedModelPath.startsWith("ollama:") ->
                File(requestedModelPath).takeIf { it.isFile }
            activeModelPath.isNotBlank() && !activeModelPath.startsWith("ollama:") && File(activeModelPath).isFile ->
                File(activeModelPath)
            else -> models.firstOrNull()
        }

        if (forceRestartServer || (targetModel != null && activeModelPath.isNotEmpty() &&
                targetModel.absolutePath != activeModelPath && managedServerProc?.isAlive == true)
        ) {
            stopManagedServer()
            Thread.sleep(280)
        }

        val existingPort = findLiveLlamaPort(appCtx)
        if (existingPort != null && !forceRestartServer) {
            activePort = existingPort
            if (targetModel != null && activeModelPath.isEmpty()) activeModelPath = targetModel.absolutePath
            val ready = awaitLlamaHealthReady(existingPort, maxWaitMs = 25_000L)
            if (ready) {
                currentStage = RuntimeStage.READY_INFER
                stageProgress.set(100)
                val mName = File(activeModelPath.ifEmpty { "active.gguf" }).name
                lastStatusHeadline = "READY • llama-server @ 127.0.0.1:$existingPort"
                lastStatusDetail = "$mName • ctx=${effectiveCtxTokens(appCtx)} • -t ${SenviaPreferences.llmThreads(appCtx)}/-tb ${SenviaPreferences.llmBatchThreads(appCtx)} • ${engineSourceLabel(appCtx)}"
                return true
            }
        }

        if (srvBin != null) {
            val (cpuOk, cpuNote) = verifyBinaryRunsOnCpu(appCtx, srvBin)
            if (!cpuOk) {
                recoveryHint = cpuNote
                currentStage = RuntimeStage.RECOVERY_NEEDED
                lastStatusHeadline = "Engine Compatibility Diagnostic"
                lastStatusDetail = cpuNote
                return false
            }
        }

        if (targetModel != null && srvBin != null) {
            val booted = launchAndWarmServer(appCtx, srvBin, targetModel, targetPort, forceSafe512 = safeLowRamMode)
            if (booted) return true
            if (!safeLowRamMode && issueCode in setOf("OOM_MEMORY", "SERVER_STARTUP_EXIT")) {
                safeLowRamMode = true
                issueCode = ""
                recoveryHint = ""
                lastStatusHeadline = "Auto-Recovering in Safe 512-Ctx Low-RAM Mode..."
                lastStatusDetail = "Retrying ${targetModel.name} with -c 512 -b 64..."
                if (launchAndWarmServer(appCtx, srvBin, targetModel, targetPort, forceSafe512 = true)) {
                    return true
                }
            }
            return false
        }

        if (isPortOpen(11434, 70)) {
            activePort = 11434
            currentStage = RuntimeStage.READY_INFER
            stageProgress.set(100)
            lastStatusHeadline = "READY • Ollama @ 127.0.0.1:11434"
            lastStatusDetail = "Local Ollama daemon ready for chat"
            return true
        }

        if (srvBin == null && cliBin == null) {
            currentStage = RuntimeStage.UNPROVISIONED
            stageProgress.set(0)
            recommendedAction = "PROVISION_ENGINE"
            lastStatusHeadline = "Runtime Engine Unprovisioned"
            lastStatusDetail = if (recoveryHint.isNotBlank()) recoveryHint else "Tap 'Provision Engine' or build APK via ./build_apk_cli.sh."
            return false
        }

        if (targetModel == null) {
            currentStage = RuntimeStage.AWAITING_MODEL
            stageProgress.set(40)
            recommendedAction = "DOWNLOAD_STARTER"
            lastStatusHeadline = "Engine Verified • Select or Download .gguf"
            lastStatusDetail = "${engineSourceLabel(appCtx)} verified. Tap 'Get Starter 0.5B GGUF' or 'Browse .gguf'."
            return false
        }

        if (cliBin != null) {
            activeModelPath = targetModel.absolutePath
            currentStage = RuntimeStage.READY_INFER
            stageProgress.set(95)
            lastStatusHeadline = "READY • Direct CLI (${targetModel.name})"
            lastStatusDetail = "${engineSourceLabel(appCtx)} ready for direct inference"
            return true
        }

        return false
    }

    private fun launchAndWarmServer(
        appCtx: Context,
        srvBin: File,
        targetModel: File,
        targetPort: Int,
        forceSafe512: Boolean,
    ): Boolean {
        val modelMb = targetModel.length() / (1024L * 1024L)
        val ctx = if (forceSafe512) 512 else effectiveCtxTokens(appCtx)
        val batch = when {
            forceSafe512 -> 64
            ctx >= 6144 -> 512
            ctx >= 2048 -> 256
            else -> 128
        }
        val uBatch = when {
            forceSafe512 -> 64
            ctx >= 6144 -> 256
            else -> 128
        }
        val threads = SenviaPreferences.llmThreads(appCtx).coerceIn(1, 8)
        val batchThreads = SenviaPreferences.llmBatchThreads(appCtx).coerceIn(1, 8)
        val useKvQuantAndFa = !forceSafe512 && ctx >= 4096

        currentStage = RuntimeStage.STARTING_ENGINE
        stageProgress.set(45)
        lastStatusHeadline = "Booting llama-server (:$targetPort)..."
        lastStatusDetail = "${targetModel.name} ($modelMb MB, ctx=$ctx, -b $batch, -t $threads/-tb $batchThreads${if (useKvQuantAndFa) ", FA+KV-q8" else ""})"

        val logFile = File(SenviaRuntimeBootstrap.runtimeRoot(appCtx), "log/llama-server.log")
        logFile.parentFile?.mkdirs()
        runCatching { logFile.writeText("", StandardCharsets.UTF_8) }

        val srvArgs = buildList {
            add("-m"); add(targetModel.absolutePath)
            add("--host"); add("127.0.0.1")
            add("--port"); add(targetPort.toString())
            add("-np"); add("1")
            add("-c"); add(ctx.toString())
            add("-b"); add(batch.toString())
            add("-ub"); add(uBatch.toString())
            add("-t"); add(threads.toString())
            add("-tb"); add(batchThreads.toString())
            if (useKvQuantAndFa) {
                // Cuts 6K/8K KV-cache memory ~45%, accelerates long-context attention, and reuses KV prefix across turns!
                add("-fa")
                add("-ctk"); add("q8_0")
                add("-ctv"); add("q8_0")
                add("--cache-reuse"); add("256")
            }
            if (forceSafe512) add("--no-warmup")
        }

        var proc = spawnNativeBinary(appCtx, srvBin, srvArgs, logFile)
        managedServerProc = proc
        activeModelPath = targetModel.absolutePath

        // Fast check for CLI flag mismatch across custom/older llama-server builds -> auto-retry minimal universal flags
        Thread.sleep(260)
        if (!proc.isAlive && !isPortOpen(targetPort, 50)) {
            val earlyLog = runCatching { logFile.readText() }.getOrDefault("")
            val lowLog = earlyLog.lowercase()
            if ("invalid argument" in lowLog || "unknown option" in lowLog || "unrecognized" in lowLog || "error" in lowLog) {
                runCatching { logFile.writeText("", StandardCharsets.UTF_8) }
                val minimalArgs = listOf(
                    "-m", targetModel.absolutePath,
                    "--host", "127.0.0.1",
                    "--port", targetPort.toString(),
                    "-c", ctx.toString(),
                    "-b", batch.coerceAtMost(256).toString(),
                    "-t", threads.toString(),
                    "-tb", batchThreads.toString(),
                )
                proc = spawnNativeBinary(appCtx, srvBin, minimalArgs, logFile)
                managedServerProc = proc
            }
        }

        val startMs = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - startMs < 45_000L) {
            if (!proc.isAlive && !isPortOpen(targetPort, 60)) break
            if (isPortOpen(targetPort, 80)) {
                val hc = checkLlamaHttpHealth(targetPort)
                if (hc in 200..299 || hc == 404) {
                    activePort = targetPort
                    currentStage = RuntimeStage.READY_INFER
                    stageProgress.set(100)
                    lastStatusHeadline = "READY • llama-server @ 127.0.0.1:$targetPort"
                    lastStatusDetail = "${targetModel.name} • ctx=$ctx • -t $threads/-tb $batchThreads • ${engineSourceLabel(appCtx)}"
                    SenviaActivityLog.emit(SenviaActivityLog.Tag.LLM, "llama-server READY on :$targetPort (${targetModel.name})")
                    return true
                }
                val sec = ((SystemClock.uptimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
                val pct = (52 + (sec * 2).toInt()).coerceIn(52, 95)
                currentStage = RuntimeStage.WARMING_MODEL
                stageProgress.set(pct)
                lastStatusHeadline = "Warming ${targetModel.name} (${sec}s)..."
                lastStatusDetail = "Mapping GGUF tensors on 127.0.0.1:$targetPort (ctx=$ctx)"
            }
            Thread.sleep(450)
        }

        val exitCode = if (!proc.isAlive) runCatching { proc.exitValue() }.getOrDefault(-1) else -999
        val tail = runCatching { logFile.readText().takeLast(280).trim() }.getOrDefault("")
        when {
            exitCode == 132 || "Illegal instruction" in tail -> {
                issueCode = "SIGILL_ISA"
                recommendedAction = "PROVISION_ENGINE"
                recoveryHint = "Cortex-A53 rejected ARMv8.2+ opcodes (SIGILL). Build APK via ./build_apk_cli.sh to embed baseline ARMv8.0 NDK engine."
            }
            exitCode == 137 || "alloc" in tail.lowercase() || "out of memory" in tail.lowercase() -> {
                issueCode = "OOM_MEMORY"
                recommendedAction = "SAFE_512_CTX"
                recoveryHint = "Insufficient free RAM (${freeRamMb(appCtx)} MB free) for ${targetModel.name} ($modelMb MB). Retry with Safe 512-Ctx or a 0.5B Q4 model."
            }
            "failed to open" in tail.lowercase() || "no such file" in tail.lowercase() || "permission denied" in tail.lowercase() -> {
                issueCode = "MODEL_READ_PERM"
                recommendedAction = "BROWSE_GGUF"
                recoveryHint = "Engine could not read ${targetModel.name}. Use 'Browse .gguf' to import into app-readable storage or grant All Files Access."
            }
            else -> {
                issueCode = "SERVER_STARTUP_EXIT"
                recommendedAction = "SAFE_512_CTX"
                recoveryHint = "Engine exited ($exitCode). ${tail.lines().lastOrNull().orEmpty().take(160)}"
            }
        }
        currentStage = RuntimeStage.RECOVERY_NEEDED
        lastStatusHeadline = "Engine Startup Diagnostic"
        lastStatusDetail = recoveryHint
        return false
    }

    private fun awaitLlamaHealthReady(port: Int, maxWaitMs: Long): Boolean {
        val t0 = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - t0 < maxWaitMs) {
            val hc = checkLlamaHttpHealth(port)
            if (hc in 200..299 || hc == 404) return true
            if (hc != 503 && !isPortOpen(port, 70)) return false
            currentStage = RuntimeStage.WARMING_MODEL
            stageProgress.set(75)
            Thread.sleep(450)
        }
        val finalHc = checkLlamaHttpHealth(port)
        return finalHc in 200..299 || finalHc == 404
    }

    fun executeChatCompletion(
        context: Context,
        reqJson: JSONObject,
        onStreamDelta: ((String, String) -> Unit)? = null,
    ): JSONObject {
        val appCtx = context.applicationContext
        val rawMessages = reqJson.optJSONArray("messages") ?: JSONArray()
        val reqModel = SentiaBrainConfig.safeJsonString(reqJson, "model", "").trim()
        val useGroveRag = reqJson.optBoolean("useGroveAxioms", true)
        val enableThinking = if (reqJson.has("enableThinking")) {
            reqJson.optBoolean("enableThinking", false)
        } else {
            SentiaBrainConfig.thinkingEnabled(appCtx)
        }
        val isEphemeral = reqJson.optBoolean("ephemeral", false)

        // Strip any non-standard roles so llama-server & Ollama never reject the conversation
        val cleanInput = JSONArray()
        for (i in 0 until rawMessages.length()) {
            val m = rawMessages.optJSONObject(i) ?: continue
            val role = SentiaBrainConfig.safeJsonString(m, "role", "user").lowercase()
            val mContent = SentiaBrainConfig.extractOpenAiTextField(m, "content")
            if (role in setOf("system", "user", "assistant") && !SentiaBrainConfig.isDegenerateNullReply(mContent)) {
                cleanInput.put(JSONObject().put("role", role).put("content", mContent))
            }
        }
        val modelHint = File(activeModelPath.ifBlank { reqModel.ifBlank { "local-gguf" } }).name
        val (messages, groveRefsJoined) = buildSystemEnrichedMessages(
            context = appCtx,
            messages = cleanInput,
            activeModelLabel = modelHint,
            useGroveRag = useGroveRag && !isEphemeral,
            enableThinking = enableThinking && !isEphemeral,
            includeIntroScript = !isEphemeral,
        )

        cancelRequested.set(false)
        liveStreamThinking = ""
        liveStreamAnswer = ""
        liveStreamGroveRefs = groveRefsJoined
        val preDispatchNote = SentiaBrainConfig.safeJsonString(reqJson, "preDispatchNote", "").trim()
        val preferredOffloadTier = SentiaBrainConfig.safeJsonString(reqJson, "preferredOffloadTier", "").trim()
        val preDispatchBadge = SentiaBrainConfig.safeJsonString(reqJson, "preDispatchBadge", "").trim()
        if (preDispatchNote.isNotBlank()) {
            val sysObj = messages.optJSONObject(0)
            if (sysObj != null && sysObj.optString("role") == "system") {
                sysObj.put("content", "${sysObj.optString("content")}\n\n$preDispatchNote")
            }
        }
        inferringFlag.set(true)
        val tStart = SystemClock.uptimeMillis()
        var lastAiTelemetryMs = 0L
        val promptTokEst = (messages.toString().length / 4).coerceAtLeast(1)
        val ragHitCount = if (groveRefsJoined.isBlank()) 0 else groveRefsJoined.split(',').size
        val ctxCap = effectiveCtxTokens(appCtx).coerceAtLeast(512)
        runCatching {
            com.senvia.workspace.glyphstream.GlyphstreamBus.publishAiModelCognitiveState(
                com.senvia.workspace.glyphstream.AiModelCognitiveState(
                    phase = if (ragHitCount > 0) "RAG_GROUNDING" else "PRE_DISPATCH",
                    providerLabel = if (SenviaPhase0Router.isWebOffloadReady(appCtx)) "Google AI Studio / Cloud" else engineSourceLabel(appCtx),
                    modelId = if (SenviaPhase0Router.isWebOffloadReady(appCtx)) SenviaPhase0Router.remoteModel(appCtx) else modelHint,
                    intentCategory = preDispatchBadge.ifBlank { "DIALOGUE" },
                    preDispatchRoute = preDispatchBadge,
                    promptTokensEst = promptTokEst,
                    contextBudgetTokens = ctxCap,
                    contextUtilization01 = (promptTokEst.toFloat() / ctxCap.toFloat()).coerceIn(0.05f, 0.99f),
                    ragAxiomHits = ragHitCount,
                    ragTopAxiomSummary = groveRefsJoined.take(44),
                    activeToolOrGate = if (useGroveRag) "GROVE_RAG + CAB-01" else "CAB-01 NOMINAL",
                    timestampMs = System.currentTimeMillis(),
                ),
                emitFrame = true,
            )
        }
        val wrappedStreamDelta: (String, String) -> Unit = { think, ans ->
            onStreamDelta?.invoke(think, ans)
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastAiTelemetryMs >= 220L) {
                lastAiTelemetryMs = nowMs
                val elMs = (SystemClock.uptimeMillis() - tStart).coerceAtLeast(1L)
                val outTok = (ans.length / 4).coerceAtLeast(0)
                val thkTok = (think.length / 4).coerceAtLeast(0)
                runCatching {
                    com.senvia.workspace.glyphstream.GlyphstreamBus.publishAiModelCognitiveState(
                        com.senvia.workspace.glyphstream.AiModelCognitiveState(
                            phase = if (outTok == 0 && thkTok > 0) "THINKING" else "STREAMING",
                            providerLabel = if (SenviaPhase0Router.isWebOffloadReady(appCtx)) "Google AI Studio / Cloud" else engineSourceLabel(appCtx),
                            modelId = if (SenviaPhase0Router.isWebOffloadReady(appCtx)) SenviaPhase0Router.remoteModel(appCtx) else modelHint,
                            intentCategory = preDispatchBadge.ifBlank { "GENERATION" },
                            promptTokensEst = promptTokEst,
                            responseTokensEst = outTok,
                            thinkingTokensEst = thkTok,
                            contextBudgetTokens = ctxCap,
                            contextUtilization01 = ((promptTokEst + outTok + thkTok).toFloat() / ctxCap.toFloat()).coerceIn(0.05f, 0.99f),
                            ragAxiomHits = ragHitCount,
                            ragTopAxiomSummary = groveRefsJoined.take(44),
                            tokensPerSec = ((outTok + thkTok) * 1000f / elMs.toFloat()).coerceIn(0f, 350f),
                            ttftMs = elMs,
                            totalLatencyMs = elMs,
                            confidence01 = 0.88f,
                            thinkingRatio01 = (thkTok.toFloat() / (outTok + thkTok).coerceAtLeast(1)).coerceIn(0f, 1f),
                            latestThoughtPreview = think.take(140),
                            latestOutputPreview = ans.take(140),
                            timestampMs = nowMs,
                        ),
                        emitFrame = false,
                    )
                }
            }
        }
        try {
            // 0A. Policy-aware LAN / Web LLM Offload (runs BEFORE local GGUF when routing mode prefers offload!)
            val preOffloadRes = SenviaPhase0Router.tryOffloadChatByPolicy(
                context = appCtx,
                messages = messages,
                groveRefsJoined = groveRefsJoined,
                stageBeforeLocal = true,
                preferredTierHint = preferredOffloadTier,
                onStreamDelta = wrappedStreamDelta,
            )
            if (preOffloadRes != null && preOffloadRes.optBoolean("ok", false)) {
                currentStage = RuntimeStage.READY_INFER
                lastStatusHeadline = "READY • ${preOffloadRes.optString("backend", "Offload")}"
                if (preDispatchBadge.isNotBlank()) preOffloadRes.put("preDispatchRoute", preDispatchBadge)
                return preOffloadRes
            }

            // 0B. Phase 5 Authenticated LAN / Loopback Edge Co-Processing (Android <-> Raspberry Pi / Workstation)
            if (com.senvia.workspace.hardware.SenviaRpiControlEngine.edgeLlmOffloadEnabled) {
                val edgeHost = com.senvia.workspace.hardware.SenviaRpiControlEngine.rpiLlmEndpointHost
                val (guardOk, _) = com.senvia.workspace.hardware.SenviaRpiControlEngine.verifyIntegrityAndGuardLock(appCtx, edgeHost)
                if (guardOk) {
                    val edgeRes = tryAuthenticatedEdgeLanChat(edgeHost, reqModel.ifBlank { "edge-coder" }, messages, enableThinking && !isEphemeral, groveRefsJoined, tStart)
                    if (edgeRes != null) return edgeRes
                }
            }

            // 1. Explicit Ollama selection
            if (reqModel.startsWith("ollama:") && isPortOpen(11434, 90)) {
                val tag = reqModel.removePrefix("ollama:").ifBlank { "senvia-local" }
                activePort = 11434
                currentStage = RuntimeStage.INFERRING
                lastStatusHeadline = "Inferring via Ollama ($tag)..."
                return runOllamaChat(appCtx, tag, messages, enableThinking && !isEphemeral, groveRefsJoined, tStart)
            }

            // 2. Auto-boot llama-server on demand if not yet listening!
            var llamaPort = findLiveLlamaPort(appCtx)
            if (llamaPort == null && !isPortOpen(11434, 60)) {
                val srvBin = findBinary(appCtx, "llama-server")
                val candidateModel = when {
                    reqModel.startsWith("/") && File(reqModel).isFile -> File(reqModel)
                    activeModelPath.startsWith("/") && File(activeModelPath).isFile -> File(activeModelPath)
                    else -> discoverGgufModels(appCtx).firstOrNull()
                }
                if (srvBin != null && candidateModel != null) {
                    if (starting.compareAndSet(false, true)) {
                        try {
                            bootOrProvisionBlocking(
                                appCtx = appCtx,
                                requestedModelPath = candidateModel.absolutePath,
                                forceInstallBinaries = false,
                                forceRestartServer = false,
                            )
                        } finally {
                            starting.set(false)
                        }
                    } else {
                        for (w in 0 until 40) {
                            if (!starting.get()) break
                            Thread.sleep(500)
                        }
                    }
                    llamaPort = findLiveLlamaPort(appCtx)
                }
            }

            // 3. Active llama-server HTTP inference (/v1/chat/completions -> templated /completion fallback)
            if (llamaPort != null) {
                activePort = llamaPort
                awaitLlamaHealthReady(llamaPort, maxWaitMs = 30_000L)
                currentStage = RuntimeStage.INFERRING
                stageProgress.set(92)
                val modelLeaf = File(activeModelPath.ifBlank { reqModel.ifBlank { "local.gguf" } }).name
                val thinkActive = enableThinking && !isEphemeral
                lastStatusHeadline = if (thinkActive) {
                    "Thinking... on 127.0.0.1:$llamaPort"
                } else {
                    "Inferring Tokens on 127.0.0.1:$llamaPort..."
                }
                lastStatusDetail = if (thinkActive) {
                    "$modelLeaf • Tracing step-by-step process of thought..."
                } else {
                    "$modelLeaf • Generating response..."
                }

                // When Thinking is ON, prefer templated /completion with `<think>\n` prefill first if supported,
                // or /v1/chat/completions with reasoning extraction so even 0.5B..1.5B instruct models emit visible thoughts!
                var parsedOut = SentiaBrainConfig.ParsedModelOutput("", "")
                var httpRes = HttpResult(-1, "")
                val useSse = reqJson.optBoolean("streamTokens", true)

                // Always use /v1/chat/completions primary OpenAI endpoint first (supports SSE content + reasoning_content)

                val useAsciiGrammar = com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.enforceGrammarInLlm ||
                    reqJson.optBoolean("asciiGrammar", false)

                if (parsedOut.finalAnswer.isEmpty() && !cancelRequested.get()) {
                    val activeCtxNow = effectiveCtxTokens(appCtx)
                    val maxTokOut = when {
                        safeLowRamMode -> 320
                        activeCtxNow >= 6144 && thinkActive -> 1024
                        activeCtxNow >= 6144 -> 768
                        thinkActive -> 640
                        else -> 512
                    }
                    val chatPayload = JSONObject().apply {
                        put("model", modelLeaf)
                        put("messages", messages)
                        put("stream", useSse)
                        put("cache_prompt", true)
                        put("temperature", if (thinkActive) 0.35 else 0.42)
                        put("top_p", 0.92)
                        put("min_p", 0.05)
                        put("repeat_penalty", 1.13)
                        put("repeat_last_n", 96)
                        put("max_tokens", maxTokOut)
                        if (useAsciiGrammar) {
                            put("grammar", com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.LLAMA_CPP_GBNF_GRAMMAR)
                        }
                    }

                    var (sCode, sParsed) = httpStreamSseOrJson(
                        urlStr = "http://127.0.0.1:$llamaPort/v1/chat/completions",
                        jsonBody = chatPayload.toString(),
                        isCompletionEndpoint = false,
                        prefilledOpenThink = false,
                        onStreamDelta = onStreamDelta,
                    )
                    var retries = 0
                    while (sCode == 503 && retries < 25 && !cancelRequested.get()) {
                        currentStage = RuntimeStage.WARMING_MODEL
                        Thread.sleep(700)
                        val rPair = httpStreamSseOrJson(
                            urlStr = "http://127.0.0.1:$llamaPort/v1/chat/completions",
                            jsonBody = chatPayload.toString(),
                            isCompletionEndpoint = false,
                            prefilledOpenThink = false,
                            onStreamDelta = onStreamDelta,
                        )
                        sCode = rPair.first
                        sParsed = rPair.second
                        retries++
                    }
                    httpRes = HttpResult(sCode, "")
                    parsedOut = if (SentiaBrainConfig.isDegenerateNullReply(sParsed.finalAnswer)) {
                        SentiaBrainConfig.ParsedModelOutput(
                            thinking = SentiaBrainConfig.sanitizeLlmText(sParsed.thinking),
                            finalAnswer = "",
                        )
                    } else {
                        sParsed
                    }
                }

                if (parsedOut.finalAnswer.isEmpty() && !cancelRequested.get()) {
                    val (templatedPrompt, stopTokens) = formatModelAwarePrompt(modelLeaf, messages, prefillThink = thinkActive)
                    val compPayload = JSONObject().apply {
                        put("prompt", templatedPrompt)
                        put("stream", useSse)
                        put("cache_prompt", true)
                        put("n_predict", if (safeLowRamMode) 256 else if (effectiveCtxTokens(appCtx) >= 6144) 640 else 448)
                        put("temperature", 0.40)
                        put("top_p", 0.92)
                        put("min_p", 0.05)
                        put("repeat_penalty", 1.15)
                        put("repeat_last_n", 96)
                        put("stop", JSONArray(stopTokens))
                        if (useAsciiGrammar) {
                            put("grammar", com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.LLAMA_CPP_GBNF_GRAMMAR)
                        }
                    }
                    val (compCode, compParsed) = httpStreamSseOrJson(
                        urlStr = "http://127.0.0.1:$llamaPort/completion",
                        jsonBody = compPayload.toString(),
                        isCompletionEndpoint = true,
                        prefilledOpenThink = thinkActive,
                        onStreamDelta = onStreamDelta,
                    )
                    val compRes = HttpResult(compCode, "")
                    parsedOut = if (SentiaBrainConfig.isDegenerateNullReply(compParsed.finalAnswer)) {
                        SentiaBrainConfig.ParsedModelOutput(
                            thinking = SentiaBrainConfig.sanitizeLlmText(compParsed.thinking),
                            finalAnswer = "",
                        )
                    } else {
                        compParsed
                    }
                    if (parsedOut.finalAnswer.isEmpty() && httpRes.code !in 200..299 && compRes.code !in 200..299) {
                        issueCode = "HTTP_INFER_${httpRes.code}"
                        recoveryHint = "llama-server returned HTTP ${httpRes.code}: ${httpRes.body.take(180)}"
                        recommendedAction = "SAFE_512_CTX"
                        currentStage = RuntimeStage.RECOVERY_NEEDED
                        lastStatusHeadline = "Inference Request Rejected (HTTP ${httpRes.code})"
                        lastStatusDetail = recoveryHint
                        return buildStructuredNonOk("HTTP_INFER_${httpRes.code}", recoveryHint, recommendedAction)
                    }
                }

                if (parsedOut.finalAnswer.isNotEmpty() && !SentiaBrainConfig.isDegenerateNullReply(parsedOut.finalAnswer)) {
                    val elapsedSec = "%.1fs".format(java.util.Locale.US, (SystemClock.uptimeMillis() - tStart) / 1000.0)
                    currentStage = RuntimeStage.READY_INFER
                    stageProgress.set(100)
                    lastStatusHeadline = "READY • llama-server @ 127.0.0.1:$llamaPort"
                    lastStatusDetail = "$modelLeaf • Last reply in $elapsedSec"
                    val rawReply = parsedOut.finalAnswer
                    val toolExecuted = if (rawReply.contains("<tool_call>", ignoreCase = true)) {
                        runCatching { SentiaEngineeringToolPipeline.interceptAndExecuteToolCalls(appCtx, rawReply) }
                            .getOrDefault(rawReply)
                    } else {
                        rawReply
                    }
                    val finalReplyText = com.senvia.workspace.audio.SentiaAsciiExpressionProtocol
                        .tryRenderStructuredModelJson(toolExecuted) ?: toolExecuted
                    if (com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.recordTrainingTurns) {
                        val userText = reqJson.optString("prompt", "").ifBlank {
                            val lastIdx = messages.length() - 1
                            if (lastIdx >= 0) messages.optJSONObject(lastIdx)?.optString("content", "").orEmpty() else ""
                        }
                        runCatching {
                            val dsDir = File(com.senvia.workspace.android.AndroidWorkspaceStorage(appCtx).sharedRoot(), "Sentia/datasets")
                            com.senvia.workspace.audio.SentiaAsciiExpressionProtocol.appendTurnToTrlJsonl(
                                File(dsDir, "senvia_ascii_expression_v1.jsonl"),
                                userText,
                                rawReply,
                            )
                        }
                    }
                    return JSONObject()
                        .put("ok", true)
                        .put("state", RuntimeStage.READY_INFER.name)
                        .put("backend", "llama-server :$llamaPort • $modelLeaf ($elapsedSec)")
                        .put("reply", finalReplyText)
                        .put("thinking", parsedOut.thinking)
                        .put("groveRefs", groveRefsJoined)
                }
            }

            // 4. Fallback to live Ollama (:11434)
            if (isPortOpen(11434, 90)) {
                val fallbackTag = discoverOllamaModels().firstOrNull() ?: "senvia-local"
                return runOllamaChat(
                    appCtx,
                    reqModel.removePrefix("ollama:").ifEmpty { fallbackTag },
                    messages,
                    enableThinking && !isEphemeral,
                    groveRefsJoined,
                    tStart,
                )
            }

            // 5. Direct one-shot `llama-cli` execution (templated, non-interactive `-st --no-display-prompt`)
            val cliBin = findBinary(appCtx, "llama-cli")
            val modelFile = when {
                reqModel.startsWith("/") && File(reqModel).isFile -> File(reqModel)
                activeModelPath.startsWith("/") && File(activeModelPath).isFile -> File(activeModelPath)
                else -> discoverGgufModels(appCtx).firstOrNull()
            }
            if (cliBin != null && modelFile != null) {
                val thinkCli = enableThinking && !isEphemeral
                currentStage = RuntimeStage.INFERRING
                lastStatusHeadline = if (thinkCli) "Thinking via Direct CLI (${modelFile.name})..." else "Inferring via Direct CLI (${modelFile.name})..."
                val (promptText, stopList) = formatModelAwarePrompt(modelFile.name, messages, prefillThink = thinkCli)
                val cliArgs = buildList {
                    add("-m"); add(modelFile.absolutePath)
                    add("-t"); add(SenviaPreferences.llmThreads(appCtx).coerceIn(1, 8).toString())
                    add("-tb"); add(SenviaPreferences.llmBatchThreads(appCtx).coerceIn(1, 8).toString())
                    add("-c"); add(if (safeLowRamMode) "512" else "1024")
                    add("-n"); add(if (thinkCli) "384" else "256")
                    add("--temp"); add("0.28")
                    add("--repeat-penalty"); add("1.15")
                    add("-st")
                    add("--no-display-prompt")
                    add("--simple-io")
                    add("-p"); add(promptText)
                }
                val p = spawnNativeBinary(appCtx, cliBin, cliArgs, null)
                activeCliProc = p
                runCatching { p.outputStream.close() }
                val outText = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
                val errText = p.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
                p.waitFor(120, TimeUnit.SECONDS)

                var cleaned = if (outText.startsWith(promptText)) outText.removePrefix(promptText).trim() else outText
                for (st in stopList) {
                    if (cleaned.endsWith(st)) cleaned = cleaned.removeSuffix(st).trim()
                }
                val cliParsed = SentiaBrainConfig.parseThinkingAndAnswer(cleaned, prefilledOpenThink = thinkCli)
                if (cliParsed.finalAnswer.isNotEmpty()) {
                    val elapsedSec = "%.1fs".format(java.util.Locale.US, (SystemClock.uptimeMillis() - tStart) / 1000.0)
                    currentStage = RuntimeStage.READY_INFER
                    stageProgress.set(100)
                    lastStatusHeadline = "READY • Direct CLI (${modelFile.name})"
                    lastStatusDetail = "Last reply in $elapsedSec"
                    return JSONObject()
                        .put("ok", true)
                        .put("state", RuntimeStage.READY_INFER.name)
                        .put("backend", "llama-cli • ${modelFile.name} ($elapsedSec)")
                        .put("reply", cliParsed.finalAnswer)
                        .put("thinking", cliParsed.thinking)
                        .put("groveRefs", groveRefsJoined)
                } else {
                    val diag = errText.lines().takeLast(3).joinToString(" | ").ifEmpty { "exit=${runCatching { p.exitValue() }.getOrDefault(-1)}" }
                    issueCode = "CLI_EMPTY_OUT"
                    recoveryHint = "Direct CLI returned no output ($diag). Tap 'Retry Safe 512-Ctx' or start llama-server."
                    recommendedAction = "SAFE_512_CTX"
                    currentStage = RuntimeStage.RECOVERY_NEEDED
                    lastStatusHeadline = "Direct CLI Diagnostic"
                    lastStatusDetail = recoveryHint
                    return buildStructuredNonOk(issueCode, recoveryHint, recommendedAction)
                }
            }

            // 5B. Phase 0 Private-LAN or Explicitly-Consented Session-Only Remote Fallback
            val phase0Res = when (SenviaPhase0Router.offloadRoutingMode(appCtx)) {
                SenviaPhase0Router.SentiaOffloadRoutingMode.LOCAL_ONLY -> null
                SenviaPhase0Router.SentiaOffloadRoutingMode.AUTO_PREFER_OFFLOAD ->
                    SenviaPhase0Router.tryLanOrConsentedRemoteChat(appCtx, messages, groveRefsJoined)
                else ->
                    SenviaPhase0Router.tryOffloadChatByPolicy(appCtx, messages, groveRefsJoined, stageBeforeLocal = false, preferredTierHint = preferredOffloadTier, onStreamDelta = onStreamDelta)
            }
            if (phase0Res != null && phase0Res.optBoolean("ok", false)) {
                currentStage = RuntimeStage.READY_INFER
                lastStatusHeadline = "READY • ${phase0Res.optString("backend", "Phase 0")}"
                if (preDispatchBadge.isNotBlank()) phase0Res.put("preDispatchRoute", preDispatchBadge)
                return phase0Res
            }

            // 6. Clean Runtime-State Gating (surface real AI Studio / cloud error if configured!)
            val cloudErr = SenviaPhase0Router.lastWebOffloadError
            if (cloudErr.isNotBlank()) {
                currentStage = RuntimeStage.RECOVERY_NEEDED
                recommendedAction = "CHECK_CLOUD"
                lastStatusHeadline = "Cloud / AI Studio Connection Fault"
                lastStatusDetail = cloudErr
                return buildStructuredNonOk("CLOUD_OFFLOAD_ERROR", cloudErr, "CHECK_CLOUD")
            }
            val hasEngine = findBinary(appCtx, "llama-server") != null || cliBin != null
            return if (!hasEngine) {
                currentStage = RuntimeStage.UNPROVISIONED
                recommendedAction = "PROVISION_ENGINE"
                val msg = "Local LLM engine is not provisioned yet. Tap 'Provision Engine' on the Runtime Card (or configure Google AI Studio under 🌐 Offload)."
                lastStatusHeadline = "Runtime Engine Unprovisioned"
                lastStatusDetail = msg
                buildStructuredNonOk("UNPROVISIONED", msg, "PROVISION_ENGINE")
            } else {
                currentStage = RuntimeStage.AWAITING_MODEL
                recommendedAction = "DOWNLOAD_STARTER"
                val msg = "Engine is verified (${engineSourceLabel(appCtx)}), awaiting a .gguf model. Tap 'Get Starter 0.5B GGUF' or 'Browse .gguf'."
                lastStatusHeadline = "Awaiting .gguf Model"
                lastStatusDetail = msg
                buildStructuredNonOk("AWAITING_MODEL", msg, "DOWNLOAD_STARTER")
            }
        } catch (t: Throwable) {
            issueCode = "INFER_EXCEPTION"
            recoveryHint = "Runtime transport interrupted: ${t.message ?: t.javaClass.simpleName}"
            recommendedAction = "SAFE_512_CTX"
            currentStage = RuntimeStage.RECOVERY_NEEDED
            lastStatusHeadline = "Inference Diagnostic"
            lastStatusDetail = recoveryHint
            return buildStructuredNonOk(issueCode, recoveryHint, recommendedAction)
        } finally {
            activeHttpConn = null
            activeCliProc = null
            inferringFlag.set(false)
            if (pendingThreadResize) {
                pendingThreadResize = false
                ensureInitializedAsync(
                    context = appCtx,
                    requestedModelPath = activeModelPath.takeIf { it.isNotBlank() },
                    forceRestartServer = true,
                )
            } else {
                refreshPassiveStage(appCtx)
            }
        }
    }

    private fun runOllamaChat(
        appCtx: Context,
        tag: String,
        messages: JSONArray,
        enableThinking: Boolean,
        groveRefsJoined: String,
        tStart: Long,
    ): JSONObject {
        return try {
            val ctx = effectiveCtxTokens(appCtx)
            val opts = JSONObject().apply {
                put("num_ctx", ctx)
                put("num_batch", if (ctx >= 6144) 512 else 256)
                put("temperature", if (enableThinking) 0.35 else 0.42)
                put("top_p", 0.92)
                put("min_p", 0.05)
                put("repeat_penalty", 1.13)
                put("repeat_last_n", 96)
                put("num_predict", if (ctx >= 6144) 896 else 576)
            }
            val payload = JSONObject().apply {
                put("model", tag)
                put("messages", messages)
                put("stream", false)
                put("keep_alive", "15m")
                put("options", opts)
                if (enableThinking) put("think", true)
            }
            val res = httpPostJson("http://127.0.0.1:11434/api/chat", payload.toString())
            if (res.code !in 200..299) {
                issueCode = "OLLAMA_HTTP_${res.code}"
                recoveryHint = "Ollama returned HTTP ${res.code}: ${res.body.take(180)}"
                recommendedAction = "RESCAN_MODELS"
                currentStage = RuntimeStage.RECOVERY_NEEDED
                return buildStructuredNonOk(issueCode, recoveryHint, recommendedAction)
            }
            val parsed = JSONObject(res.body)
            val msgObj = parsed.optJSONObject("message")
            val rawReply = SentiaBrainConfig.extractOpenAiTextField(msgObj, "content").trim()
            val explicitThink = SentiaBrainConfig.extractOpenAiTextField(msgObj, "thinking")
                .ifBlank { SentiaBrainConfig.extractOpenAiTextField(msgObj, "reasoning_content") }
                .trim()
            val split = SentiaBrainConfig.parseThinkingAndAnswer(rawReply, explicitThink)
            val elapsedSec = "%.1fs".format(java.util.Locale.US, (SystemClock.uptimeMillis() - tStart) / 1000.0)
            currentStage = RuntimeStage.READY_INFER
            lastStatusHeadline = "READY • Ollama ($tag)"
            lastStatusDetail = "Last reply in $elapsedSec"
            val validReply = split.finalAnswer.isNotEmpty() && !SentiaBrainConfig.isDegenerateNullReply(split.finalAnswer)
            JSONObject()
                .put("ok", validReply)
                .put("state", RuntimeStage.READY_INFER.name)
                .put("backend", "ollama :11434 • $tag ($elapsedSec)")
                .put("reply", if (validReply) split.finalAnswer else "")
                .put("thinking", split.thinking)
                .put("groveRefs", groveRefsJoined)
        } catch (t: Throwable) {
            issueCode = "OLLAMA_CONN"
            recoveryHint = "Ollama connection interrupted: ${t.message}"
            recommendedAction = "RESCAN_MODELS"
            currentStage = RuntimeStage.RECOVERY_NEEDED
            buildStructuredNonOk(issueCode, recoveryHint, recommendedAction)
        }
    }

    /**
     * Phase 5 Authenticated LAN Edge Co-Processing Client:
     * Offloads Coding/Engineering LLM inference to an allowlisted RFC-1918 / loopback Raspberry Pi
     * or workstation OpenAI-compatible `llama-server` with Bearer + SHA-256 `X-Senvia-Edge-Auth`
     * headers while keeping Guard firewall & component integrity locks enforced; returns null on
     * unreachable node so execution transparently falls back to on-device local inference.
     */
    private fun tryAuthenticatedEdgeLanChat(
        edgeHostRaw: String,
        modelTag: String,
        messages: JSONArray,
        enableThinking: Boolean,
        groveRefsJoined: String,
        tStart: Long,
    ): JSONObject? {
        val host = edgeHostRaw.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (!com.senvia.workspace.hardware.SenviaRpiControlEngine.isStrictPrivateLanOrLoopback(host)) return null
        return runCatching {
            val payload = JSONObject().apply {
                put("model", modelTag)
                put("messages", messages)
                put("temperature", 0.25)
                put("max_tokens", if (enableThinking) 1024 else 640)
                put("stream", false)
            }.toString()
            val conn = (java.net.URL("http://$host/v1/chat/completions").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 2500
                readTimeout = 45_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer ${com.senvia.workspace.hardware.SenviaRpiControlEngine.edgeSharedSecretToken}")
                setRequestProperty("X-Senvia-Edge-Auth", com.senvia.workspace.hardware.SenviaRpiControlEngine.computeEdgeAuthHeader("/v1/chat/completions:$payload"))
            }
            var code = 0
            var body = ""
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            } finally {
                conn.disconnect()
            }
            if (code !in 200..299 || body.isBlank()) return null
            val parsed = JSONObject(body)
            val msgObj = parsed.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val rawReply = SentiaBrainConfig.extractOpenAiTextField(msgObj, "content").trim()
            val explicitThink = SentiaBrainConfig.extractOpenAiTextField(msgObj, "reasoning_content")
                .ifBlank { SentiaBrainConfig.extractOpenAiTextField(msgObj, "thinking") }
                .trim()
            val split = SentiaBrainConfig.parseThinkingAndAnswer(rawReply, explicitThink)
            if (split.finalAnswer.isEmpty() || SentiaBrainConfig.isDegenerateNullReply(split.finalAnswer)) return null
            val elapsedSec = "%.1fs".format(java.util.Locale.US, (SystemClock.uptimeMillis() - tStart) / 1000.0)
            currentStage = RuntimeStage.READY_INFER
            lastStatusHeadline = "READY • RPi Edge Co-Proc ($host)"
            lastStatusDetail = "Offloaded reply in $elapsedSec"
            JSONObject()
                .put("ok", true)
                .put("state", RuntimeStage.READY_INFER.name)
                .put("backend", "edge-lan @$host ($elapsedSec)")
                .put("reply", split.finalAnswer)
                .put("thinking", split.thinking)
                .put("groveRefs", groveRefsJoined)
        }.getOrNull()
    }

    private fun buildStructuredNonOk(code: String, detail: String, action: String): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("state", currentStage.name)
            .put("issueCode", code)
            .put("diagnostic", detail)
            .put("recommendedAction", action)
            .put("error", detail)

    private fun extractAssistantParsed(httpRes: HttpResult): SentiaBrainConfig.ParsedModelOutput {
        if (httpRes.code !in 200..299 || httpRes.body.isBlank()) {
            return SentiaBrainConfig.ParsedModelOutput("", "")
        }
        return runCatching {
            val parsed = JSONObject(httpRes.body)
            val choice0 = parsed.optJSONArray("choices")?.optJSONObject(0)
            val msgObj = choice0?.optJSONObject("message")
            val reasoning = SentiaBrainConfig.extractOpenAiTextField(msgObj, "reasoning_content")
                .ifBlank { SentiaBrainConfig.extractOpenAiTextField(msgObj, "thinking") }
                .trim()
            var r = SentiaBrainConfig.extractOpenAiTextField(msgObj, "content").trim()
            if (r.isEmpty()) r = SentiaBrainConfig.extractOpenAiTextField(choice0, "text").trim()
            if (r.isEmpty()) r = SentiaBrainConfig.extractOpenAiTextField(parsed, "content").trim()
            SentiaBrainConfig.parseThinkingAndAnswer(r, reasoning)
        }.getOrDefault(SentiaBrainConfig.ParsedModelOutput("", ""))
    }

    private fun extractCompletionParsed(compRes: HttpResult, prefilledOpenThink: Boolean): SentiaBrainConfig.ParsedModelOutput {
        if (compRes.code !in 200..299 || compRes.body.isBlank()) {
            return SentiaBrainConfig.ParsedModelOutput("", "")
        }
        return runCatching {
            val raw = SentiaBrainConfig.extractOpenAiTextField(JSONObject(compRes.body), "content").trim()
            SentiaBrainConfig.parseThinkingAndAnswer(raw, prefilledOpenThink = prefilledOpenThink)
        }.getOrDefault(SentiaBrainConfig.ParsedModelOutput("", ""))
    }

    private fun formatModelAwarePrompt(
        modelName: String,
        messages: JSONArray,
        prefillThink: Boolean = false,
    ): Pair<String, List<String>> {
        val lower = modelName.lowercase()
        val sb = StringBuilder()
        val thinkSuffix = if (prefillThink) "<think>\n" else ""
        return when {
            "llama-3" in lower || "llama3" in lower -> {
                sb.append("<|begin_of_text|>")
                for (i in 0 until messages.length()) {
                    val m = messages.optJSONObject(i) ?: continue
                    val r = SentiaBrainConfig.safeJsonString(m, "role", "user")
                    val c = SentiaBrainConfig.extractOpenAiTextField(m, "content")
                    sb.append("<|start_header_id|>").append(r).append("<|end_header_id|>\n\n")
                        .append(c).append("<|eot_id|>")
                }
                sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n").append(thinkSuffix)
                sb.toString() to listOf("<|eot_id|>", "<|end_of_text|>")
            }
            "gemma" in lower -> {
                var sysPrefix = ""
                for (i in 0 until messages.length()) {
                    val m = messages.optJSONObject(i) ?: continue
                    val r = SentiaBrainConfig.safeJsonString(m, "role", "user")
                    val c = SentiaBrainConfig.extractOpenAiTextField(m, "content")
                    if (r == "system") {
                        sysPrefix = "$c\n\n"
                    } else if (r == "assistant") {
                        sb.append("<start_of_turn>model\n").append(c).append("<end_of_turn>\n")
                    } else {
                        sb.append("<start_of_turn>user\n").append(sysPrefix).append(c).append("<end_of_turn>\n")
                        sysPrefix = ""
                    }
                }
                sb.append("<start_of_turn>model\n").append(thinkSuffix)
                sb.toString() to listOf("<end_of_turn>", "<eos>")
            }
            "tinyllama" in lower -> {
                for (i in 0 until messages.length()) {
                    val m = messages.optJSONObject(i) ?: continue
                    val r = SentiaBrainConfig.safeJsonString(m, "role", "user")
                    val c = SentiaBrainConfig.extractOpenAiTextField(m, "content")
                    sb.append("<|").append(r).append("|>\n").append(c).append("</s>\n")
                }
                sb.append("<|assistant|>\n").append(thinkSuffix)
                sb.toString() to listOf("</s>", "<|user|>")
            }
            else -> {
                // ChatML standard (Qwen2.5, Qwen3, SmolLM2, DeepSeek-R1, LFM, Hermes, default instruct)
                for (i in 0 until messages.length()) {
                    val m = messages.optJSONObject(i) ?: continue
                    val r = SentiaBrainConfig.safeJsonString(m, "role", "user")
                    val c = SentiaBrainConfig.extractOpenAiTextField(m, "content")
                    sb.append("<|im_start|>").append(r).append('\n').append(c).append("<|im_end|>\n")
                }
                sb.append("<|im_start|>assistant\n").append(thinkSuffix)
                sb.toString() to listOf("<|im_end|>", "<|im_start|>", "<|endoftext|>")
            }
        }
    }

    /**
     * Builds the constitutional system prompt combining:
     *   1. Editable Sentia Intro Script (`sentia_intro_script.md`) with live system interpolation
     *   2. Acoustic Determinism rules when an Engine Ear `[ENV_HORIZON:` sound-to-prompt frame is attached
     *   3. Ranked Grove Knowledgebase recall (`GroveKnowledgeIngestor.retrieveForPrompt`)
     *   4. Explicit Process-of-Thought (`<think>...</think>`) directive when `Thinking...` is toggled ON
     */
    private fun buildSystemEnrichedMessages(
        context: Context,
        messages: JSONArray,
        activeModelLabel: String,
        useGroveRag: Boolean,
        enableThinking: Boolean,
        includeIntroScript: Boolean,
    ): Pair<JSONArray, String> {
        if (messages.length() == 0) return messages to ""
        val lastMsg = SentiaBrainConfig.extractOpenAiTextField(messages.optJSONObject(messages.length() - 1), "content")
        val isOntoSound = ("[ENV_HORIZON:" in lastMsg) || (">> [" in lastMsg)
        val lowPrompt = lastMsg.lowercase(java.util.Locale.US)
        val isHeritageTopic = listOf(
            "heritage", "potos", "covenant", "sacred", "glyph", "maya", "egypt", "torah", "quran",
            "veda", "rigveda", "dhammapada", "kojiki", "popol", "dao", "gurbani", "sikh", "jain",
            "avesta", "zoroast", "gilgamesh", "cuneiform", "indigenous", "maori", "yoruba", "ifa",
            "nahuatl", "andean", "khipu", "aboriginal", "lummi", "salish", "provenance", "scripture",
        ).any { it in lowPrompt }

        val ctxTokensNow = effectiveCtxTokens(context)
        // Passively learn useful facts, preferences, projects & wellbeing notes from each user turn!
        if (lastMsg.isNotBlank() && includeIntroScript) {
            runCatching {
                com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.learnFromUserMessage(context, lastMsg)
            }
        }
        val recall = if (useGroveRag && lastMsg.isNotBlank()) {
            GroveKnowledgeIngestor.retrieveForPrompt(
                context = context,
                rawUserPrompt = lastMsg,
                maxHits = if (safeLowRamMode) 3 else if (ctxTokensNow >= 6144) 7 else 5,
                ctxTokens = ctxTokensNow,
            )
        } else {
            GroveKnowledgeIngestor.RecallBundle(emptyList(), "", false)
        }

        val useIntro = includeIntroScript && SentiaBrainConfig.introScriptEnabled(context)
        val langDirective = SenviaLocaleManager.sentiaLanguageSystemDirective(context)
        val holisticBlock = if (includeIntroScript) {
            runCatching {
                com.senvia.workspace.audio.SentiaUserMemoryAndCareEngine.buildHolisticSituationalPromptBlock(context, lastMsg, ctxTokensNow)
            }.getOrDefault("")
        } else ""
        if (!useIntro && !isOntoSound && !isHeritageTopic && recall.hits.isEmpty() && recall.supplementalContext.isBlank() && holisticBlock.isBlank() && !enableThinking && langDirective.isBlank()) {
            return messages to ""
        }

        val sysBuilder = StringBuilder()
        if (useIntro) {
            sysBuilder.appendLine(SentiaBrainConfig.renderInterpolatedIntro(context, activeModelLabel))
        } else {
            sysBuilder.appendLine("You are Sentia, a warm, observant, and caring companion inside SenviaOS ${SenviaAppVersion.bannerTag(context)}.")
        }
        if (langDirective.isNotBlank()) {
            sysBuilder.appendLine(langDirective)
        }
        if (holisticBlock.isNotBlank()) {
            sysBuilder.appendLine(holisticBlock)
        }
        val hitsTouchHeritage = recall.hits.any { it.domain.startsWith("potos.heritage") || it.id.value.startsWith("heritage:") || it.id.value == "scroll:potos-heritage-covenant" }
        if (isHeritageTopic || hitsTouchHeritage) {
            sysBuilder.appendLine(PotosHeritageGovernance.constitutionalSentiaDirective())
        }

        if (isOntoSound) {
            sysBuilder.appendLine(
                "Acoustic Determinism Rules: D0=masked below horizon (assert unobservability, never absence); " +
                    "D1=Ambience_of diffuse continuum (macro r_bound valid); D2=Element_of discrete bounded source " +
                    "with recurrence count n and interval r_bound=[min..max]; D3=kinematic vector lock with radial " +
                    "velocity vr (+approaching / -receding). Respect gate=CALM|CAUTION|DANGER_*."
            )
        }

        val ragBodyLimit = when {
            safeLowRamMode -> 420
            ctxTokensNow >= 8192 -> 1150
            ctxTokensNow >= 6144 -> 960
            else -> 760
        }
        val ragSuppLimit = when {
            safeLowRamMode -> 480
            ctxTokensNow >= 6144 -> 1350
            else -> 920
        }
        if (recall.inventorySummary.isNotBlank()) {
            sysBuilder.appendLine(recall.inventorySummary)
        }
        if (recall.activeDomains.isNotEmpty()) {
            sysBuilder.appendLine("Active RAG Domain Filter: ${recall.activeDomains.joinToString(", ") { it.label }} (cross-domain noise suppressed; use grove_lookup_artifact/grove_list_artifacts/grove_pin_artifact to inspect or pin any artifact)")
        }
        if (recall.hits.isNotEmpty()) {
            sysBuilder.appendLine("Verified Grove Knowledgebase Recall (ACCEPTED_K — cite `[id]` when used; `[PINNED]` items persist across turns):")
            for (h in recall.hits) {
                val pinTag = if (h.id.value in recall.pinnedIds) "[PINNED] " else ""
                sysBuilder.append("- ").append(pinTag).append('[').append(h.id.value).append("] (").append(h.domain).append(") ").append(h.title)
                if (!h.symbolicRepr.isNullOrBlank()) sysBuilder.append(" | ").append(h.symbolicRepr)
                sysBuilder.append(" — ").appendLine(h.bodyText.take(ragBodyLimit))
            }
        }
        if (recall.compactDirectoryHint.isNotBlank()) {
            sysBuilder.appendLine(recall.compactDirectoryHint.take(if (ctxTokensNow >= 6144) 1600 else 900))
        }
        if (recall.supplementalContext.isNotBlank()) {
            sysBuilder.appendLine(recall.supplementalContext.take(ragSuppLimit))
        }

        val pruningWitnesses = GroveCab01Gate.recentPruningWitnesses()
        if (pruningWitnesses.isNotEmpty()) {
            sysBuilder.appendLine("Symbolic Boundary Pruning Witnesses (S -> N — avoid repeating these falsified equations):")
            for (pw in pruningWitnesses.take(3)) {
                sysBuilder.append("- ").appendLine(pw)
            }
        }

        if (SentiaEngineeringToolPipeline.shouldInjectEngineeringTools(lastMsg)) {
            sysBuilder.appendLine(SentiaEngineeringToolPipeline.toolCallingSystemPromptDirective())
        }

        if (enableThinking) {
            sysBuilder.appendLine(
                "Process-of-Thought Mode ENABLED: First write your concise, step-by-step analytical reasoning inside " +
                    "<think>...</think> (3 to 6 short steps), close with </think>, and then provide the clear final answer."
            )
        }

        val out = JSONArray()
        out.put(JSONObject().put("role", "system").put("content", sysBuilder.toString().trim()))
        for (i in 0 until messages.length()) {
            val item = messages.optJSONObject(i) ?: continue
            if (item.optString("role") != "system") out.put(item)
        }
        val refsStr = recall.hits.joinToString(", ") { it.id.value }
        return out to refsStr
    }

    fun buildStatusJson(context: Context): ByteArray {
        val appCtx = context.applicationContext
        refreshPassiveStage(appCtx)

        val livePort = findLiveLlamaPort(appCtx)
        val llamaLive = livePort != null
        val ollamaLive = isPortOpen(11434, 55)
        val cliBin = findBinary(appCtx, "llama-cli")
        val srvBin = findBinary(appCtx, "llama-server")
        val models = discoverGgufModels(appCtx)
        val ollamaTags = if (ollamaLive) discoverOllamaModels() else emptyList()
        val healthCode = if (livePort != null) checkLlamaHttpHealth(livePort) else -1

        val modelsArr = JSONArray()
        for (m in models) {
            modelsArr.put(
                JSONObject()
                    .put("name", m.name)
                    .put("path", m.absolutePath)
                    .put("sizeMb", m.length() / (1024L * 1024L))
            )
        }
        val ollamaArr = JSONArray()
        for (tag in ollamaTags) ollamaArr.put(tag)

        val catalogArr = JSONArray()
        val installedNamesLower = models.map { it.name.lowercase() }.toSet()
        for (c in CURATED_GGUF_CATALOG) {
            catalogArr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("title", c.title)
                    .put("fileName", c.fileName)
                    .put("sizeMb", c.sizeMb)
                    .put("ramHint", c.ramHint)
                    .put("installed", c.fileName.lowercase() in installedNamesLower)
            )
        }

        val themePreset = SenviaPreferences.themePreset(appCtx)
        val themeJson = JSONObject()
            .put("id", themePreset.id)
            .put("bg", themePreset.bgHex)
            .put("deep", themePreset.deepHex)
            .put("primary", themePreset.primaryHex)
            .put("secondary", themePreset.secondaryHex)
            .put("accent", themePreset.accentHex)
            .put("muted", themePreset.mutedHex)
            .put("text", themePreset.textHex)

        val offloadLive = SenviaPhase0Router.isAnyOffloadReady(appCtx)
        val offloadBadge = SenviaPhase0Router.activeOffloadSummary(appCtx)
        val pipeDesc = when {
            offloadLive && SenviaPhase0Router.offloadRoutingMode(appCtx) == SenviaPhase0Router.SentiaOffloadRoutingMode.AUTO_PREFER_OFFLOAD -> "127.0.0.1:8088 -> $offloadBadge"
            livePort != null -> "127.0.0.1:8088 -> llama-server :$livePort (HTTP $healthCode)"
            ollamaLive -> "127.0.0.1:8088 -> Ollama :11434 (${ollamaTags.size} tags)"
            cliBin != null && models.isNotEmpty() -> "127.0.0.1:8088 -> ${cliBin.name} direct"
            offloadLive -> "127.0.0.1:8088 -> $offloadBadge"
            else -> "127.0.0.1:8088 -> standby (:${configuredLlamaPort(appCtx)})"
        }

        val root = JSONObject().apply {
            put("schemaVersion", 1)
            put("appVersion", SenviaAppVersion.bannerTag(appCtx))
            put("stage", if (offloadLive && !currentStage.readyForPrompt && currentStage in setOf(RuntimeStage.UNPROVISIONED, RuntimeStage.AWAITING_MODEL)) RuntimeStage.READY_INFER.name else currentStage.name)
            put("stageLabel", if (offloadLive && !currentStage.readyForPrompt) "OFFLOAD READY" else currentStage.label)
            put("readyForPrompt", currentStage.readyForPrompt || offloadLive || ((srvBin != null || cliBin != null) && models.isNotEmpty()))
            put("offloadReady", offloadLive)
            put("offloadMode", SenviaPhase0Router.offloadRoutingMode(appCtx).id)
            put("offloadSummary", offloadBadge)
            put("progressPct", stageProgress.get())
            put("headline", lastStatusHeadline)
            put("detail", lastStatusDetail)
            put("summary", lastStatusHeadline)
            put("issueCode", issueCode)
            put("recoveryHint", recoveryHint)
            put("recommendedAction", recommendedAction)
            put("engineSource", engineSourceLabel(appCtx))
            put("freeRamMb", freeRamMb(appCtx))
            put("ctxSize", effectiveCtxTokens(appCtx))
            put("safeLowRamMode", safeLowRamMode)
            put("decodeThreads", SenviaPreferences.llmThreads(appCtx))
            put("batchThreads", SenviaPreferences.llmBatchThreads(appCtx))
            put("cpuCores", Runtime.getRuntime().availableProcessors().coerceIn(1, 8))
            put("pendingThreadResize", pendingThreadResize)
            put("portPipe", pipeDesc)
            put("activePort", activePort)
            put("initializing", starting.get() || healthCode == 503)
            put("downloadingModel", downloadingModelFlag.get())
            put("inferring", inferringFlag.get())
            put("streamThinking", if (inferringFlag.get()) liveStreamThinking else "")
            put("streamAnswer", if (inferringFlag.get()) liveStreamAnswer else "")
            put("llamaServerLive", llamaLive)
            put("ollamaLive", ollamaLive)
            put("hasBinaries", srvBin != null || cliBin != null)
            put("activeModelPath", activeModelPath)
            put("models", modelsArr)
            put("ollamaModels", ollamaArr)
            put("thinkingEnabled", SentiaBrainConfig.thinkingEnabled(appCtx))
            put("introScriptEnabled", SentiaBrainConfig.introScriptEnabled(appCtx))
            put("groveObjectCount", runCatching { SenviaWorkspaceRoot.get(appCtx).grove.status().objectCount ?: 0L }.getOrDefault(0L))
            put("catalog", catalogArr)
            put("phase0", SenviaPhase0Router.buildStatusJson(appCtx))
            put("theme", themeJson)
        }
        return root.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun resolveDynamicReleaseUrls(): List<String> {
        val urls = LinkedHashSet<String>()
        // Resolve current latest release tag via standard HTTP 302 Location header (zero REST API rate limits!)
        runCatching {
            val conn = (URL("https://github.com/ggml-org/llama.cpp/releases/latest").openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", STATIC_UA)
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location").orEmpty()
            conn.disconnect()
            if (code in 301..308 && "/tag/" in loc) {
                val tag = loc.substringAfterLast("/tag/").substringBefore('?').trim()
                if (tag.isNotEmpty()) {
                    urls.add("https://github.com/ggml-org/llama.cpp/releases/download/$tag/llama-$tag-bin-android-arm64.tar.gz")
                    urls.add("https://github.com/ggml-org/llama.cpp/releases/download/$tag/llama-$tag-bin-android-arm64.zip")
                }
            }
        }
        for (pinned in listOf("b12844", "b12811", "b12750", "b5092")) {
            urls.add("https://github.com/ggml-org/llama.cpp/releases/download/$pinned/llama-$pinned-bin-android-arm64.tar.gz")
            urls.add("https://github.com/ggml-org/llama.cpp/releases/download/$pinned/llama-$pinned-bin-android-arm64.zip")
        }
        return urls.toList()
    }

    fun downloadAndStageLlamaJvm(context: Context): Boolean {
        // First check if APK already bundles NDK ARMv8.0 binaries in nativeLibraryDir!
        if (findBinary(context, "llama-server") != null || findBinary(context, "llama-cli") != null) {
            stageProgress.set(100)
            return true
        }

        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        val binDir = File(rtRoot, "bin").apply { mkdirs() }
        val libDir = File(rtRoot, "lib").apply { mkdirs() }

        // Check Termux pkg fast-path if Termux is installed
        val termuxPkg = File("/data/data/com.termux/files/usr/bin/pkg")
        if (termuxPkg.canExecute()) {
            runCatching {
                lastStatusDetail = "Provisioning llama-cpp via local Termux package manager..."
                ProcessBuilder(termuxPkg.absolutePath, "install", "-y", "llama-cpp").start().waitFor(60, TimeUnit.SECONDS)
                if (findBinary(context, "llama-server") != null || findBinary(context, "llama-cli") != null) {
                    return true
                }
            }
        }

        val candidateUrls = resolveDynamicReleaseUrls()
        val tmpPkg = File(rtRoot, "llama_dl.pkg")
        val tmpExt = File(rtRoot, "llama_ext")

        for ((idx, assetUrl) in candidateUrls.withIndex()) {
            tmpExt.deleteRecursively()
            tmpExt.mkdirs()
            try {
                stageProgress.set((20 + idx * 10).coerceAtMost(80))
                lastStatusDetail = "Fetching ${assetUrl.substringAfterLast('/')}..."
                var curUrl = assetUrl
                var conn: HttpURLConnection? = null
                for (hop in 0 until 8) {
                    val c = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 12_000
                        readTimeout = 120_000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", STATIC_UA)
                    }
                    val code = c.responseCode
                    if (code in 301..308) {
                        val loc = c.getHeaderField("Location") ?: break
                        curUrl = URL(URL(curUrl), loc).toString()
                        c.disconnect()
                        continue
                    }
                    conn = c
                    break
                }
                if (conn == null || conn.responseCode !in 200..299) continue
                conn.inputStream.use { input ->
                    tmpPkg.outputStream().use { output -> input.copyTo(output) }
                }
                if (tmpPkg.length() < 65_536L) continue

                if (assetUrl.lowercase().endsWith(".zip")) {
                    ZipInputStream(tmpPkg.inputStream().buffered()).use { zis ->
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            if (!entry.isDirectory) {
                                val leaf = File(entry.name).name
                                val dest = File(tmpExt, leaf)
                                dest.outputStream().use { zis.copyTo(it) }
                            }
                            zis.closeEntry()
                        }
                    }
                } else {
                    PureArchiveExtractor.extractTarGz(tmpPkg, tmpExt)
                }

                tmpExt.walkTopDown().forEach { f ->
                    if (f.isFile) {
                        if (f.name.contains(".so")) {
                            val out = File(libDir, f.name)
                            f.copyTo(out, overwrite = true)
                            out.setReadable(true, false)
                            if (f.name.endsWith(".so")) {
                                val so0 = File(libDir, "${f.name}.0")
                                if (!so0.exists()) f.copyTo(so0, overwrite = true)
                            }
                        } else if (f.name in setOf("llama-cli", "llama-server", "llama-bench", "llama-simple") && PureArchiveExtractor.isElfBinary(f)) {
                            val out = File(binDir, "${f.name}.bin")
                            f.copyTo(out, overwrite = true)
                            out.setExecutable(true, false)
                            out.setReadable(true, false)
                        }
                    }
                }

                if (isRealElfBinary(File(binDir, "llama-server.bin")) || isRealElfBinary(File(binDir, "llama-cli.bin"))) {
                    runCatching {
                        ProcessBuilder(
                            "su", "-c",
                            "mkdir -p /data/local/senvia/bin /data/local/senvia/lib && " +
                                "cp -Rf '${binDir.absolutePath}/.' /data/local/senvia/bin/ && " +
                                "cp -Rf '${libDir.absolutePath}/.' /data/local/senvia/lib/ && " +
                                "chmod -R 0755 /data/local/senvia/bin /data/local/senvia/lib && " +
                                "chcon u:object_r:system_file:s0 /data/local/senvia 2>/dev/null; " +
                                "chcon -R u:object_r:system_file:s0 /data/local/senvia/bin /data/local/senvia/lib /data/local/senvia/config 2>/dev/null || true"
                        ).start().waitFor(8, TimeUnit.SECONDS)
                    }
                    stageProgress.set(100)
                    return true
                }
            } catch (_: Throwable) {
            } finally {
                tmpPkg.delete()
                tmpExt.deleteRecursively()
            }
        }
        issueCode = "ENGINE_DOWNLOAD_UNAVAILABLE"
        recoveryHint = "Could not download prebuilt ARM64 engine. Build APK with ./build_apk_cli.sh on your Mac to compile and embed the NDK ARMv8.0 engine directly inside the APK."
        recommendedAction = "PROVISION_ENGINE"
        return false
    }

    private fun rewriteArgsForRootNamespace(args: List<String>): List<String> =
        args.map { arg ->
            when {
                arg.startsWith("/storage/emulated/0/") -> "/data/media/0/" + arg.removePrefix("/storage/emulated/0/")
                arg.startsWith("/sdcard/") -> "/data/media/0/" + arg.removePrefix("/sdcard/")
                else -> arg
            }
        }

    private fun spawnNativeBinary(
        context: Context,
        binFile: File,
        binArgs: List<String>,
        logFile: File?,
    ): Process {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context).absolutePath
        val ldPath = buildLdLibraryPath(context)
        runCatching {
            binFile.setExecutable(true, false)
            binFile.setReadable(true, false)
        }

        fun buildPb(cmd: List<String>): ProcessBuilder = ProcessBuilder(cmd).apply {
            val env = environment()
            env["SENVIA_APP_RUNTIME"] = rtRoot
            env["HOME"] = "$rtRoot/home"
            env["LD_LIBRARY_PATH"] = ldPath
            if (logFile != null) {
                redirectErrorStream(true)
                redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
            }
        }

        // 1. Direct execution (succeeds 100% of the time for nativeLibraryDir/libllama_*.so on Android 9..16!)
        val inNativeLibDir = binFile.absolutePath.contains("/lib/arm")
        if (inNativeLibDir || !binFile.absolutePath.startsWith("/data/user/")) {
            try {
                return buildPb(listOf(binFile.absolutePath) + binArgs).start()
            } catch (_: Throwable) {
            }
        }

        // 2. Root Magisk execution (`/data/local/senvia/bin` + `/data/media/0` mount-safe path rewrite)
        val rootSafeArgs = rewriteArgsForRootNamespace(binArgs)
        val suQuotedArgs = rootSafeArgs.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" }
        val suTarget = if (File("/data/local/senvia/bin/${binFile.name}").exists()) {
            "/data/local/senvia/bin/${binFile.name}"
        } else {
            binFile.absolutePath
        }
        val logRedirect = if (logFile != null) " >> '${logFile.absolutePath}' 2>&1" else ""
        val suCmd = "export LD_LIBRARY_PATH='$ldPath'; chmod 0755 '$suTarget' 2>/dev/null; exec '$suTarget' $suQuotedArgs$logRedirect"
        try {
            val suProc = ProcessBuilder("su", "-c", suCmd).apply {
                if (logFile == null) redirectErrorStream(false)
            }.start()
            Thread.sleep(90)
            if (suProc.isAlive || suProc.exitValue() == 0) return suProc
        } catch (_: Throwable) {
        }

        // 3. Fallback `/system/bin/linker64` or direct `ProcessBuilder`
        val linker = File("/system/bin/linker64").takeIf { it.canExecute() } ?: File("/system/bin/linker")
        if (linker.canExecute()) {
            try {
                return buildPb(listOf(linker.absolutePath, binFile.absolutePath) + binArgs).start()
            } catch (_: Throwable) {
            }
        }
        return buildPb(listOf(binFile.absolutePath) + binArgs).start()
    }

    private fun httpStreamSseOrJson(
        urlStr: String,
        jsonBody: String,
        isCompletionEndpoint: Boolean,
        prefilledOpenThink: Boolean,
        onStreamDelta: ((String, String) -> Unit)?,
    ): Pair<Int, SentiaBrainConfig.ParsedModelOutput> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4500
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream, application/json")
        }
        activeHttpConn = conn
        val contentSb = StringBuilder()
        val reasonSb = StringBuilder()
        var lastEmitMs = 0L

        fun currentParsed(stopped: Boolean = false): SentiaBrainConfig.ParsedModelOutput {
            val p = SentiaBrainConfig.parseThinkingAndAnswer(
                rawContent = contentSb.toString(),
                explicitReasoning = reasonSb.toString(),
                prefilledOpenThink = prefilledOpenThink,
            )
            return if (stopped && p.finalAnswer.isNotEmpty()) {
                SentiaBrainConfig.ParsedModelOutput(p.thinking, "${p.finalAnswer} [stopped]")
            } else if (stopped && p.thinking.isNotEmpty()) {
                SentiaBrainConfig.ParsedModelOutput(p.thinking, "[Generation stopped during thinking trace]")
            } else {
                p
            }
        }

        return try {
            val bytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = runCatching {
                    (conn.errorStream ?: conn.inputStream).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                }.getOrDefault("")
                return code to SentiaBrainConfig.ParsedModelOutput("", errBody.take(0))
            }

            val ctype = conn.contentType?.lowercase().orEmpty()
            conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                if (!ctype.contains("event-stream")) {
                    val fullBody = reader.readText()
                    val trimmed = fullBody.trimStart()
                    if (!trimmed.startsWith("data:")) {
                        val hr = HttpResult(code, fullBody)
                        val oneShot = if (isCompletionEndpoint) {
                            extractCompletionParsed(hr, prefilledOpenThink)
                        } else {
                            extractAssistantParsed(hr)
                        }
                        liveStreamThinking = oneShot.thinking
                        liveStreamAnswer = oneShot.finalAnswer
                        if (oneShot.thinking.isNotEmpty() || oneShot.finalAnswer.isNotEmpty()) {
                            onStreamDelta?.invoke(oneShot.thinking, oneShot.finalAnswer)
                        }
                        return code to oneShot
                    }
                    for (ln in fullBody.lineSequence()) {
                        val line = ln.trim()
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload == "[DONE]" || payload.isEmpty()) break
                        appendSseChunkJson(payload, isCompletionEndpoint, contentSb, reasonSb)
                    }
                    val doneParsed = currentParsed(false)
                    liveStreamThinking = doneParsed.thinking
                    liveStreamAnswer = doneParsed.finalAnswer
                    onStreamDelta?.invoke(doneParsed.thinking, doneParsed.finalAnswer)
                    return code to doneParsed
                }

                while (!cancelRequested.get()) {
                    val rawLine = reader.readLine() ?: break
                    val line = rawLine.trim()
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload == "[DONE]") break
                    if (payload.isEmpty()) continue
                    appendSseChunkJson(payload, isCompletionEndpoint, contentSb, reasonSb)

                    val now = SystemClock.uptimeMillis()
                    if (now - lastEmitMs >= 85L) {
                        lastEmitMs = now
                        val snap = currentParsed(false)
                        liveStreamThinking = snap.thinking
                        liveStreamAnswer = snap.finalAnswer
                        onStreamDelta?.invoke(snap.thinking, snap.finalAnswer)
                    }
                }
            }
            val finalSnap = currentParsed(stopped = cancelRequested.get())
            liveStreamThinking = finalSnap.thinking
            liveStreamAnswer = finalSnap.finalAnswer
            onStreamDelta?.invoke(finalSnap.thinking, finalSnap.finalAnswer)
            code to finalSnap
        } catch (t: Throwable) {
            if (cancelRequested.get() && (contentSb.isNotEmpty() || reasonSb.isNotEmpty())) {
                val stoppedSnap = currentParsed(stopped = true)
                liveStreamThinking = stoppedSnap.thinking
                liveStreamAnswer = stoppedSnap.finalAnswer
                onStreamDelta?.invoke(stoppedSnap.thinking, stoppedSnap.finalAnswer)
                200 to stoppedSnap
            } else {
                throw t
            }
        } finally {
            activeHttpConn = null
            runCatching { conn.disconnect() }
        }
    }

    private fun appendSseChunkJson(
        payload: String,
        isCompletionEndpoint: Boolean,
        contentSb: StringBuilder,
        reasonSb: StringBuilder,
    ) {
        runCatching {
            val obj = JSONObject(payload)
            if (isCompletionEndpoint) {
                val tok = SentiaBrainConfig.extractOpenAiTextField(obj, "content")
                if (tok.isNotEmpty()) contentSb.append(tok)
            } else {
                val ch0 = obj.optJSONArray("choices")?.optJSONObject(0)
                val delta = ch0?.optJSONObject("delta") ?: ch0?.optJSONObject("message")
                if (delta != null) {
                    val rTok = SentiaBrainConfig.extractOpenAiTextField(delta, "reasoning_content")
                        .ifEmpty { SentiaBrainConfig.extractOpenAiTextField(delta, "thinking") }
                    if (rTok.isNotEmpty()) reasonSb.append(rTok)
                    val cTok = SentiaBrainConfig.extractOpenAiTextField(delta, "content")
                    if (cTok.isNotEmpty()) contentSb.append(cTok)
                } else {
                    val txt = SentiaBrainConfig.extractOpenAiTextField(ch0, "text")
                        .ifEmpty { SentiaBrainConfig.extractOpenAiTextField(obj, "content") }
                    if (txt.isNotEmpty()) contentSb.append(txt)
                }
            }
        }
    }

    private fun httpPostJson(urlStr: String, jsonBody: String): HttpResult {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 4500
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        val bytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.outputStream.use { it.write(bytes) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        val body = runCatching { stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() } }.getOrDefault("")
        return HttpResult(code, body)
    }

    private fun runCtlCommand(context: Context, subcmd: String): String {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context).absolutePath
        val rtBin = SenviaRuntimeBootstrap.runtimeBinDir(context)
        val ctl = listOf(
            File("/data/local/senvia/bin/senvia-ctl"),
            File("/system_ext/bin/senvia-ctl"),
            File(rtBin, "senvia-ctl"),
        ).firstOrNull { it.isFile } ?: File(rtBin, "senvia-ctl")

        val pb = ProcessBuilder("/system/bin/sh", ctl.absolutePath, subcmd)
        val env = pb.environment()
        env["SENVIA_APP_RUNTIME"] = rtRoot
        env["SENVIA_NATIVE_LIB_DIR"] = runCatching { context.applicationInfo.nativeLibraryDir ?: "" }.getOrDefault("")
        env["HOME"] = "$rtRoot/home"
        env["LD_LIBRARY_PATH"] = buildLdLibraryPath(context)
        pb.redirectErrorStream(true)
        val p = pb.start()
        val out = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
        p.waitFor(15, TimeUnit.SECONDS)
        return out
    }
}
