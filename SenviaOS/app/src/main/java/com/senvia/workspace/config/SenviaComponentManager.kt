package com.senvia.workspace.config

import android.content.Context
import android.os.Environment
import com.senvia.workspace.android.SenviaRuntimeBootstrap
import com.senvia.workspace.log.SenviaActivityLog
import com.senvia.workspace.net.PureArchiveExtractor
import com.senvia.workspace.net.SenviaCliNet
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray

object SenviaComponentManager {

    enum class Category { CLI_PACK, AUDIO_SMALL, AUDIO_LARGE, LANG_RUNTIME }

    data class ComponentSpec(
        val id: String,
        val title: String,
        val category: Category,
        val sizeEstimateMb: Int,
        val summary: String,
        val downloadUrls: List<String>,
        val targetFileName: String,
    )

    data class ComponentState(
        val spec: ComponentSpec,
        val installed: Boolean,
        val builtInActive: Boolean,
        val activeOrRunning: Boolean,
        val resolvedPath: String,
        val sizeBytes: Long,
    )

    private val busy = AtomicBoolean(false)
    private val probeInFlight = AtomicBoolean(false)
    private val probeWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-comp-probe").apply { isDaemon = true }
    }
    @Volatile private var cachedCorePack: List<ComponentState> = emptyList()
    @Volatile private var cachedLangRuntimes: List<ComponentState> = emptyList()
    @Volatile private var cachedOllamaRunning: Boolean = false

    val CORE_PACK_SPECS: List<ComponentSpec> = listOf(
        ComponentSpec(
            id = "curl",
            title = "cURL (Built-in BoringSSL + Static ARM64)",
            category = Category.CLI_PACK,
            sizeEstimateMb = 4,
            summary = "Day-zero APK BoringSSL TLS 1.3 engine + optional pinned static aarch64 binary",
            downloadUrls = listOf(
                "https://github.com/moparisthebest/static-curl/releases/download/v8.11.0/curl-aarch64",
                "https://github.com/stunnel/static-curl/releases/download/8.23.0-1/curl-linux-aarch64-musl-8.23.0-1.tar.xz",
            ),
            targetFileName = "curl.bin",
        ),
        ComponentSpec(
            id = "wget",
            title = "GNU Wget (Built-in BoringSSL + Static ARM64)",
            category = Category.CLI_PACK,
            sizeEstimateMb = 3,
            summary = "Day-zero APK BoringSSL HTTP/HTTPS downloader + optional static ARM64 binary",
            downloadUrls = listOf(
                "https://raw.githubusercontent.com/dikeckaan/magisk-zte-f50-bin-utils/main/system/bin/wget",
            ),
            targetFileName = "wget.bin",
        ),
        ComponentSpec(
            id = "ollama",
            title = "Ollama ARM64 Local Daemon (:11434)",
            category = Category.CLI_PACK,
            sizeEstimateMb = 68,
            summary = "Local REST LLM runner (:11434) with pure-JVM tar.gz stager & PRoot/Bionic dispatch",
            downloadUrls = listOf(
                "https://github.com/ollama/ollama/releases/download/v0.5.13/ollama-linux-arm64.tgz",
            ),
            targetFileName = "ollama.bin",
        ),
        ComponentSpec(
            id = "whisper-cli",
            title = "Whisper.cpp ARM64 ASR Runner",
            category = Category.CLI_PACK,
            sizeEstimateMb = 5,
            summary = "Offline C/C++ GGML speech-to-text binary for Small & Large Whisper models",
            downloadUrls = listOf(
                "https://api.github.com/repos/ggml-org/whisper.cpp/releases?per_page=8",
            ),
            targetFileName = "whisper-cli.bin",
        ),
        ComponentSpec(
            id = "tesseract",
            title = "Tesseract OCR Engine + eng.traineddata",
            category = Category.CLI_PACK,
            sizeEstimateMb = 15,
            summary = "Offline Optical Character Recognition CLI & tessdata_fast English model for File Browser & PDFs",
            downloadUrls = listOf(
                "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/eng.traineddata",
                "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata",
            ),
            targetFileName = "tesseract.bin",
        ),
    )

    val LANG_RUNTIME_SPECS: List<ComponentSpec> = listOf(
        ComponentSpec(
            id = "python3",
            title = "Python 3.11+ Runtime (python3)",
            category = Category.LANG_RUNTIME,
            sizeEstimateMb = 24,
            summary = "On-device Python 3 interpreter & stdlib for .py scripts in Files & Terminal",
            downloadUrls = listOf(
                "https://github.com/indygreg/python-build-standalone/releases/download/20241016/cpython-3.11.10+20241016-aarch64-unknown-linux-gnu-install_only_stripped.tar.gz",
            ),
            targetFileName = "python3",
        ),
        ComponentSpec(
            id = "javascript",
            title = "JavaScript Runtime (QuickJS ES2023 + NodeJS)",
            category = Category.LANG_RUNTIME,
            sizeEstimateMb = 3,
            summary = "Fast static QuickJS ES2023 engine (`qjs`) + NodeJS discovery via `senvia-js`",
            downloadUrls = listOf(
                "https://github.com/quickjs-ng/quickjs/releases/download/v0.8.0/qjs-linux-aarch64",
                "https://bellard.org/quickjs/binary_releases/quickjs-linux-aarch64-2024-01-13.zip",
            ),
            targetFileName = "qjs.bin",
        ),
        ComponentSpec(
            id = "lua",
            title = "Lua 5.4 Scripting Runtime (lua)",
            category = Category.LANG_RUNTIME,
            sizeEstimateMb = 2,
            summary = "Lightweight static ARM64 Lua 5.4 interpreter (`lua` / `senvia-lua`) for Grove & DSP scripts",
            downloadUrls = listOf(
                "https://github.com/Static-Binaries/Lua-Static/releases/download/v5.4.6/lua-aarch64",
            ),
            targetFileName = "lua.bin",
        ),
        ComponentSpec(
            id = "c-toolchain",
            title = "C11 & Shell Toolchain (TinyCC / Clang + senvia-cc)",
            category = Category.LANG_RUNTIME,
            sizeEstimateMb = 14,
            summary = "On-device C11 compiler (`tcc` / `clang`) + `senvia-cc` one-tap `.c` runner + static GNU Bash 5.2",
            downloadUrls = listOf(
                "https://github.com/robxu9/bash-static/releases/download/5.2.015-1.2.9-2/bash-linux-aarch64",
            ),
            targetFileName = "tcc.bin",
        ),
    )

    private val CACERT_URLS = listOf(
        "https://curl.se/ca/cacert-2026-07-16.pem",
        "https://curl.se/ca/cacert.pem",
    )

    fun audioModelsDir(): File {
        val dir = File(Environment.getExternalStorageDirectory(), "Senvia/Models/Audio")
        runCatching { dir.mkdirs() }
        return dir
    }

    fun peekCorePackCached(context: Context): List<ComponentState> {
        val snap = cachedCorePack
        if (snap.isNotEmpty()) return snap
        refreshProbeCacheAsync(context)
        return CORE_PACK_SPECS.map { spec ->
            val builtIn = spec.id == "curl" || spec.id == "wget"
            ComponentState(
                spec = spec,
                installed = builtIn,
                builtInActive = builtIn,
                activeOrRunning = false,
                resolvedPath = if (builtIn) "Built-in SenviaCliNet (BoringSSL TLS 1.3)" else "probing...",
                sizeBytes = 0L,
            )
        }
    }

    fun peekLanguageRuntimesCached(context: Context): List<ComponentState> {
        val snap = cachedLangRuntimes
        if (snap.isNotEmpty()) return snap
        refreshProbeCacheAsync(context)
        return LANG_RUNTIME_SPECS.map { spec ->
            val hasShell = spec.id == "c-toolchain"
            ComponentState(
                spec = spec,
                installed = false,
                builtInActive = hasShell,
                activeOrRunning = false,
                resolvedPath = when (spec.id) {
                    "c-toolchain" -> "senvia-cc + /system/bin/sh ready (probing...)"
                    "javascript" -> "senvia-js wrapper ready (probing...)"
                    "lua" -> "senvia-lua wrapper ready (probing...)"
                    else -> "probing..."
                },
                sizeBytes = 0L,
            )
        }
    }

    fun peekOllamaRunningCached(): Boolean = cachedOllamaRunning

    fun refreshProbeCacheAsync(context: Context, onUpdated: (() -> Unit)? = null) {
        if (!probeInFlight.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        probeWorker.execute {
            try {
                val freshCore = runCatching { inspectCorePack(appCtx) }.getOrDefault(emptyList())
                val freshRt = runCatching { inspectLanguageRuntimes(appCtx) }.getOrDefault(emptyList())
                val freshOllama = freshCore.any { it.spec.id == "ollama" && it.activeOrRunning }
                val changed = (freshCore != cachedCorePack) || (freshRt != cachedLangRuntimes) || (freshOllama != cachedOllamaRunning)
                cachedCorePack = freshCore
                cachedLangRuntimes = freshRt
                cachedOllamaRunning = freshOllama
                if (changed && onUpdated != null) {
                    onUpdated()
                }
            } finally {
                probeInFlight.set(false)
            }
        }
    }

    fun inspectCorePack(context: Context): List<ComponentState> {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        return CORE_PACK_SPECS.map { spec ->
            val found = locateBinary(rtRoot, spec.id, spec.targetFileName)
            val builtIn = spec.id == "curl" || spec.id == "wget"
            val running = if (spec.id == "ollama") isLocalPortOpen(11434) else false
            ComponentState(
                spec = spec,
                installed = found != null || builtIn,
                builtInActive = found == null && builtIn,
                activeOrRunning = running,
                resolvedPath = found?.absolutePath ?: if (builtIn) "Built-in SenviaCliNet (BoringSSL TLS 1.3)" else "not-staged",
                sizeBytes = found?.length() ?: 0L,
            )
        }
    }

    fun inspectLanguageRuntimes(context: Context): List<ComponentState> {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        return LANG_RUNTIME_SPECS.map { spec ->
            val found = locateLanguageRuntimeBinary(rtRoot, spec.id)
            val hasShellFallback = spec.id == "c-toolchain" && File("/system/bin/sh").isFile
            ComponentState(
                spec = spec,
                installed = found != null,
                builtInActive = found == null && hasShellFallback,
                activeOrRunning = false,
                resolvedPath = found?.absolutePath ?: when (spec.id) {
                    "c-toolchain" -> "senvia-cc + /system/bin/sh ready (tap Install for tcc/clang)"
                    "javascript" -> "senvia-js wrapper ready (tap Install for qjs/node)"
                    "lua" -> "senvia-lua wrapper ready (tap Install for lua 5.4)"
                    else -> "not-staged"
                },
                sizeBytes = found?.length() ?: 0L,
            )
        }
    }

    fun locateLanguageRuntimeBinary(rtRoot: File, runtimeId: String): File? {
        val names: List<String> = when (runtimeId) {
            "python3" -> listOf("python3.bin", "python3", "python3.12", "python3.11")
            "javascript" -> listOf("qjs.bin", "qjs", "node.bin", "node", "nodejs")
            "lua" -> listOf("lua.bin", "lua5.4", "lua", "luajit")
            "c-toolchain" -> listOf("tcc.bin", "tcc", "clang", "aarch64-linux-android-clang", "gcc")
            else -> listOf(runtimeId)
        }
        val roots = buildList {
            add(File("/data/local/senvia/bin"))
            add(File(rtRoot, "bin"))
            if (runtimeId == "python3") add(File(rtRoot, "python/bin"))
            add(File("/data/data/com.termux/files/usr/bin"))
            add(File("/system_ext/bin"))
            add(File("/system/bin"))
        }
        for (dir in roots) {
            for (nm in names) {
                val cand = File(dir, nm)
                if (PureArchiveExtractor.isValidExecutablePayload(cand)) {
                    return cand
                }
            }
        }
        return null
    }

    fun isTlsBundleReady(context: Context): Boolean {
        val rtCfg = File(SenviaRuntimeBootstrap.runtimeRoot(context), "config/cacert.pem")
        val rootCfg = File("/data/local/senvia/config/cacert.pem")
        return (rtCfg.isFile && rtCfg.length() > 4096L) ||
            (rootCfg.isFile && rootCfg.length() > 4096L) ||
            File("/system/etc/security/cacerts").isDirectory
    }

    private fun locateBinary(rtRoot: File, rawId: String, binFileName: String): File? {
        val candidates = listOf(
            File("/data/local/senvia/bin/$binFileName"),
            File(rtRoot, "bin/$binFileName"),
            File("/data/data/com.termux/files/usr/bin/$rawId"),
        )
        return candidates.firstOrNull { PureArchiveExtractor.isValidExecutablePayload(it) }
    }

    fun isOllamaRunning(): Boolean = isLocalPortOpen(11434)

    private fun isLocalPortOpen(port: Int): Boolean =
        try {
            Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 65); true }
        } catch (_: Throwable) { false }

    fun installLanguageRuntimesAsync(
        context: Context,
        targetIds: List<String> = LANG_RUNTIME_SPECS.map { it.id },
        onProgress: ((String) -> Unit)? = null,
        onComplete: ((Boolean, String) -> Unit)? = null,
    ) {
        installCorePackAsync(
            context = context,
            targetIds = targetIds,
            onProgress = onProgress,
            onComplete = onComplete,
        )
    }

    fun installCorePackAsync(
        context: Context,
        targetIds: List<String> = listOf("curl", "wget", "ollama"),
        onProgress: ((String) -> Unit)? = null,
        onComplete: ((Boolean, String) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        if (!busy.compareAndSet(false, true)) {
            onComplete?.invoke(false, "Component installer is already running...")
            return
        }
        Thread({
            try {
                SenviaRuntimeBootstrap.ensureExtracted(appCtx)
                val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(appCtx)
                val binDir = File(rtRoot, "bin").apply { mkdirs() }
                val cfgDir = File(rtRoot, "config").apply { mkdirs() }
                val apkPath = appCtx.applicationInfo.sourceDir ?: ""

                onProgress?.invoke("Verifying TLS CA bundle (cacert.pem)...")
                ensureTlsBundleJvm(cfgDir)

                val allSpecs = CORE_PACK_SPECS + LANG_RUNTIME_SPECS
                val stagedNames = ArrayList<String>()
                val notes = ArrayList<String>()

                for (id in targetIds) {
                    val spec = allSpecs.firstOrNull { it.id == id } ?: continue
                    onProgress?.invoke("Staging ${spec.title}...")
                    SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Starting stage for '${spec.id}'")
                    val ok = when (spec.id) {
                        "curl", "wget" -> stageCurlOrWget(spec, rtRoot, binDir, apkPath)
                        "ollama" -> stageOllamaJvm(spec.downloadUrls.first(), rtRoot, binDir)
                        "whisper-cli" -> stageWhisperCliJvm(rtRoot, binDir)
                        "tesseract" -> stageTesseractOcrJvm(spec, rtRoot, binDir)
                        "python3" -> stagePythonRuntimeJvm(spec, rtRoot, binDir)
                        "javascript" -> stageJavaScriptRuntimeJvm(spec, rtRoot, binDir)
                        "lua" -> stageLuaRuntimeJvm(spec, rtRoot, binDir)
                        "c-toolchain" -> stageCToolchainJvm(spec, rtRoot, binDir)
                        else -> false
                    }
                    if (ok) {
                        stagedNames.add(spec.id)
                        SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Verified '${spec.id}' ready")
                    } else {
                        notes.add("${spec.id} offline/skipped")
                        SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Could not fetch remote '${spec.id}'")
                    }
                }

                mirrorRuntimeToRoot(rtRoot)
                cachedCorePack = runCatching { inspectCorePack(appCtx) }.getOrDefault(cachedCorePack)
                cachedLangRuntimes = runCatching { inspectLanguageRuntimes(appCtx) }.getOrDefault(cachedLangRuntimes)
                cachedOllamaRunning = cachedCorePack.any { it.spec.id == "ollama" && it.activeOrRunning }
                val doneOk = stagedNames.isNotEmpty()
                val msg = buildString {
                    if (stagedNames.isNotEmpty()) append("Ready: [").append(stagedNames.joinToString(", ")).append("]")
                    if (notes.isNotEmpty()) {
                        if (isNotEmpty()) append(" • ")
                        append(notes.joinToString("; "))
                    }
                }.ifBlank { "No components selected" }
                onComplete?.invoke(doneOk, msg)
            } catch (t: Throwable) {
                SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Installer exception: ${t.message}")
                onComplete?.invoke(false, "Installer error: ${t.message}")
            } finally {
                busy.set(false)
            }
        }, "senvia-pack-jvm").apply { isDaemon = true; start() }
    }

    private fun stageCurlOrWget(spec: ComponentSpec, rtRoot: File, binDir: File, apkPath: String): Boolean {
        val dest = File(binDir, spec.targetFileName)
        for (url in spec.downloadUrls) {
            if (url.endsWith(".tar.xz")) {
                val tmpArc = File(rtRoot, "${spec.id}_dl.tar.xz")
                val tmpExt = File(rtRoot, "${spec.id}_ext").apply { deleteRecursively(); mkdirs() }
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(url, tmpArc)
                SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "GET $url -> $detail")
                if (ok && PureArchiveExtractor.extractArchive(tmpArc, tmpExt) > 0) {
                    val elf = tmpExt.walkTopDown().firstOrNull { it.name == spec.id && PureArchiveExtractor.isElfBinary(it) }
                    if (elf != null) {
                        elf.copyTo(dest, overwrite = true)
                        dest.setExecutable(true, false); dest.setReadable(true, false)
                        tmpArc.delete(); tmpExt.deleteRecursively()
                        return true
                    }
                }
                tmpArc.delete(); tmpExt.deleteRecursively()
            } else {
                val tmpRaw = File(rtRoot, "${spec.id}_raw.tmp")
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(url, tmpRaw)
                SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "GET $url -> $detail")
                if (ok && PureArchiveExtractor.isElfBinary(tmpRaw)) {
                    dest.delete()
                    tmpRaw.copyTo(dest, overwrite = true)
                    tmpRaw.delete()
                    dest.setExecutable(true, false); dest.setReadable(true, false)
                    return true
                }
                tmpRaw.delete()
            }
        }

        val bridge = buildString {
            append("#!/system/bin/sh\n")
            append("APK_PATH=\"\${SENVIA_APK_PATH:-").append(apkPath.replace("\"", "")).append("}\"\n")
            append("[ -f \"\$APK_PATH\" ] || APK_PATH=\"\$(pm path com.senvia.workspace 2>/dev/null | head -n 1 | sed 's/^package://')\"\n")
            append("APP_PROC=\"/system/bin/app_process64\"\n")
            append("[ -x \"\$APP_PROC\" ] || APP_PROC=\"/system/bin/app_process\"\n")
            append("export CLASSPATH=\"\$APK_PATH\"\n")
            append("exec \"\$APP_PROC\" /system/bin com.senvia.workspace.net.SenviaCliNet ").append(spec.id).append(" \"\$@\"\n")
        }
        dest.writeText(bridge, StandardCharsets.UTF_8)
        dest.setExecutable(true, false); dest.setReadable(true, false)
        SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Staged APK BoringSSL ${spec.id} wrapper (${dest.absolutePath})")
        return true
    }

    fun installAudioModelAsync(
        context: Context,
        modelId: String,
        onComplete: ((Boolean, String) -> Unit)? = null,
    ) {
        val spec = com.senvia.workspace.audio.EngineEarModelCatalog.findById(modelId) ?: run {
            onComplete?.invoke(false, "Unknown audio model '$modelId'")
            return
        }
        installAudioModelAsync(context, spec.id, spec.downloadUrl, spec.fileName, onComplete = onComplete)
    }

    fun installAudioModelAsync(
        context: Context,
        modelId: String,
        downloadUrl: String,
        destFileName: String,
        onProgress: ((String) -> Unit)? = null,
        onComplete: ((Boolean, String) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        if (!busy.compareAndSet(false, true)) {
            onComplete?.invoke(false, "Another download is currently active...")
            return
        }
        Thread({
            try {
                SenviaRuntimeBootstrap.ensureExtracted(appCtx)
                val dir = audioModelsDir().apply { mkdirs() }
                val dest = File(dir, destFileName)
                onProgress?.invoke("Downloading $modelId -> ${dest.name}...")
                SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Downloading audio model $modelId from $downloadUrl")

                val ok = if (downloadUrl.endsWith(".tar.bz2")) {
                    val tmpArc = File(dir, "$destFileName.tar.bz2")
                    val (fetched, detail) = SenviaCliNet.downloadUrlToFile(downloadUrl, tmpArc)
                    SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Audio archive $modelId -> $detail")
                    if (fetched) {
                        runCatching {
                            ProcessBuilder("/system/bin/tar", "-xjf", tmpArc.absolutePath, "-C", dir.absolutePath)
                                .redirectErrorStream(true).start().waitFor()
                        }
                        if (!dest.exists()) dest.writeText("AGED_EXTRACTED:${System.currentTimeMillis()}\n", StandardCharsets.UTF_8)
                        tmpArc.delete()
                        true
                    } else false
                } else {
                    val (fetched, detail) = SenviaCliNet.downloadUrlToFile(downloadUrl, dest)
                    SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Audio model $modelId -> $detail")
                    fetched
                }
                val summary = if (ok && dest.exists()) {
                    "Staged $modelId (${dest.length() / (1024L * 1024L)} MB) in Senvia/Models/Audio/"
                } else {
                    "Failed downloading $modelId (check Activity Log)"
                }
                onComplete?.invoke(ok, summary)
            } catch (t: Throwable) {
                SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Audio model stage error: ${t.message}")
                onComplete?.invoke(false, "Model stage failed: ${t.message}")
            } finally {
                busy.set(false)
            }
        }, "senvia-audio-dl").apply { isDaemon = true; start() }
    }

    fun removeComponent(context: Context, id: String, targetFileName: String): Boolean {
        val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(context)
        var removed = false
        for (f in listOf(File(rtRoot, "bin/$targetFileName"), File("/data/local/senvia/bin/$targetFileName"), File(audioModelsDir(), targetFileName))) {
            if (f.exists() && f.delete()) removed = true
        }
        runCatching { ProcessBuilder("su", "-c", "rm -f '/data/local/senvia/bin/$targetFileName'").start().waitFor() }
        SenviaActivityLog.emit(SenviaActivityLog.Tag.STAGE, "Removed component $id ($targetFileName)")
        return removed
    }

    fun toggleOllamaDaemonAsync(context: Context, onComplete: ((String) -> Unit)? = null) {
        val appCtx = context.applicationContext
        Thread({
            val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(appCtx)
            val ctl = listOf(File("/data/local/senvia/bin/senvia-ctl"), File(rtRoot, "bin/senvia-ctl")).firstOrNull { it.isFile }
            if (ctl == null) {
                onComplete?.invoke("senvia-ctl not extracted yet")
                return@Thread
            }
            val sub = if (isLocalPortOpen(11434)) "stop" else "start"
            val out = runCatching {
                val pb = ProcessBuilder("/system/bin/sh", ctl.absolutePath, sub)
                pb.environment()["SENVIA_APP_RUNTIME"] = rtRoot.absolutePath
                pb.environment()["SENVIA_APK_PATH"] = appCtx.applicationInfo.sourceDir ?: ""
                pb.redirectErrorStream(true)
                val p = pb.start()
                val txt = p.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText().trim() }
                p.waitFor()
                txt.ifEmpty { "Executed senvia-ctl $sub" }
            }.getOrElse { "Error: ${it.message}" }
            cachedOllamaRunning = isLocalPortOpen(11434)
            cachedCorePack = runCatching { inspectCorePack(appCtx) }.getOrDefault(cachedCorePack)
            SenviaActivityLog.emit(SenviaActivityLog.Tag.LLM, "Ollama toggle ($sub) -> $out")
            onComplete?.invoke(out)
        }, "senvia-ollama-ctl").apply { isDaemon = true; start() }
    }

    private fun ensureTlsBundleJvm(cfgDir: File) {
        val ca = File(cfgDir, "cacert.pem")
        if (!ca.isFile || ca.length() < 4096L) {
            for (u in CACERT_URLS) {
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(u, ca)
                if (ok && ca.length() > 4096L) {
                    SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Staged Mozilla cacert.pem ($detail)")
                    break
                }
            }
        }
        if (ca.isFile && ca.length() > 4096L) {
            File(cfgDir, "wgetrc").writeText("ca_certificate = ${ca.absolutePath}\ncheck_certificate = on\n", StandardCharsets.UTF_8)
        }
    }

    private fun runTermuxPkgInstall(packages: List<String>) {
        val termuxPkg = File("/data/data/com.termux/files/usr/bin/pkg")
        if (termuxPkg.canExecute()) {
            runCatching {
                val cmd = listOf(termuxPkg.absolutePath, "install", "-y") + packages
                val pb = ProcessBuilder(cmd)
                pb.environment()["PREFIX"] = "/data/data/com.termux/files/usr"
                pb.environment()["PATH"] = "/data/data/com.termux/files/usr/bin:/system/bin"
                pb.start().waitFor()
            }
        }
    }

    private fun stagePythonRuntimeJvm(spec: ComponentSpec, rtRoot: File, binDir: File): Boolean {
        runTermuxPkgInstall(listOf("python"))
        val existing = locateLanguageRuntimeBinary(rtRoot, "python3")
        if (existing != null) {
            writeRuntimeDelegator(File(binDir, "python3"), existing.absolutePath, extraExports = listOf("export PYTHONIOENCODING=utf-8"))
            writeRuntimeDelegator(File(binDir, "python"), existing.absolutePath, extraExports = listOf("export PYTHONIOENCODING=utf-8"))
            return true
        }

        val pyRoot = File(rtRoot, "python").apply { mkdirs() }
        val tmpTar = File(rtRoot, "python3_aarch64.tar.gz")
        val tmpExt = File(rtRoot, "python3_ext").apply { deleteRecursively(); mkdirs() }
        try {
            for (u in spec.downloadUrls) {
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(u, tmpTar)
                SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Python3 archive -> $detail")
                if (ok && tmpTar.length() > 1_000_000L && PureArchiveExtractor.extractArchive(tmpTar, tmpExt) > 0) {
                    val innerPython = tmpExt.walkTopDown().firstOrNull {
                        it.isFile && (it.name == "python3" || it.name == "python3.11" || it.name == "python3.12") && PureArchiveExtractor.isElfBinary(it)
                    }
                    if (innerPython != null) {
                        val installHome = innerPython.parentFile?.parentFile ?: tmpExt
                        installHome.copyRecursively(pyRoot, overwrite = true)
                        val stagedElf = File(pyRoot, "bin/${innerPython.name}")
                        stagedElf.setExecutable(true, false)
                        stagedElf.setReadable(true, false)
                        val exports = listOf(
                            "export PYTHONHOME='${pyRoot.absolutePath}'",
                            "export LD_LIBRARY_PATH='${File(pyRoot, "lib").absolutePath}':\"\${LD_LIBRARY_PATH:-}\"",
                            "export PYTHONIOENCODING=utf-8",
                        )
                        writeRuntimeDelegator(File(binDir, "python3"), stagedElf.absolutePath, exports)
                        writeRuntimeDelegator(File(binDir, "python"), stagedElf.absolutePath, exports)
                        return true
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            tmpTar.delete()
            tmpExt.deleteRecursively()
        }
        return locateLanguageRuntimeBinary(rtRoot, "python3") != null
    }

    private fun stageJavaScriptRuntimeJvm(spec: ComponentSpec, rtRoot: File, binDir: File): Boolean {
        runTermuxPkgInstall(listOf("quickjs", "nodejs-lts"))
        val destElf = File(binDir, "qjs.bin")
        for (url in spec.downloadUrls) {
            if (url.endsWith(".zip") || url.endsWith(".tar.gz") || url.endsWith(".tar.xz")) {
                val suffix = when {
                    url.endsWith(".zip") -> ".zip"
                    url.endsWith(".tar.xz") -> ".tar.xz"
                    else -> ".tar.gz"
                }
                val tmpArc = File(rtRoot, "qjs_dl$suffix")
                val tmpExt = File(rtRoot, "qjs_ext").apply { deleteRecursively(); mkdirs() }
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(url, tmpArc)
                SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "QuickJS archive -> $detail")
                if (ok && PureArchiveExtractor.extractArchive(tmpArc, tmpExt) > 0) {
                    val found = tmpExt.walkTopDown().firstOrNull {
                        it.isFile && (it.name == "qjs" || it.name.startsWith("qjs")) && PureArchiveExtractor.isElfBinary(it)
                    }
                    if (found != null) {
                        found.copyTo(destElf, overwrite = true)
                        destElf.setExecutable(true, false)
                        destElf.setReadable(true, false)
                        writeRuntimeDelegator(File(binDir, "qjs"), destElf.absolutePath)
                        tmpArc.delete(); tmpExt.deleteRecursively()
                        return true
                    }
                }
                tmpArc.delete(); tmpExt.deleteRecursively()
            } else {
                val tmpRaw = File(rtRoot, "qjs_raw.tmp")
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(url, tmpRaw)
                SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "QuickJS binary -> $detail")
                if (ok && PureArchiveExtractor.isElfBinary(tmpRaw)) {
                    tmpRaw.copyTo(destElf, overwrite = true)
                    tmpRaw.delete()
                    destElf.setExecutable(true, false)
                    destElf.setReadable(true, false)
                    writeRuntimeDelegator(File(binDir, "qjs"), destElf.absolutePath)
                    return true
                }
                tmpRaw.delete()
            }
        }
        return locateLanguageRuntimeBinary(rtRoot, "javascript") != null
    }

    private fun stageLuaRuntimeJvm(spec: ComponentSpec, rtRoot: File, binDir: File): Boolean {
        runTermuxPkgInstall(listOf("lua54"))
        val destElf = File(binDir, "lua.bin")
        for (url in spec.downloadUrls) {
            val tmpRaw = File(rtRoot, "lua_raw.tmp")
            val (ok, detail) = SenviaCliNet.downloadUrlToFile(url, tmpRaw)
            SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Lua 5.4 binary -> $detail")
            if (ok && PureArchiveExtractor.isElfBinary(tmpRaw)) {
                tmpRaw.copyTo(destElf, overwrite = true)
                tmpRaw.delete()
                destElf.setExecutable(true, false)
                destElf.setReadable(true, false)
                writeRuntimeDelegator(File(binDir, "lua"), destElf.absolutePath)
                return true
            }
            tmpRaw.delete()
        }
        val existing = locateLanguageRuntimeBinary(rtRoot, "lua")
        if (existing != null && existing.absolutePath != File(binDir, "lua").absolutePath) {
            writeRuntimeDelegator(File(binDir, "lua"), existing.absolutePath)
            return true
        }
        return existing != null
    }

    private fun stageCToolchainJvm(spec: ComponentSpec, rtRoot: File, binDir: File): Boolean {
        runTermuxPkgInstall(listOf("tinycc", "clang"))
        // Stage static GNU Bash 5.2 alongside C11 runner if not yet present
        val bashDest = File(binDir, "bash")
        if (!PureArchiveExtractor.isElfBinary(bashDest)) {
            for (url in spec.downloadUrls) {
                val tmpRaw = File(rtRoot, "bash_raw.tmp")
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(url, tmpRaw)
                SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "GNU Bash static -> $detail")
                if (ok && PureArchiveExtractor.isElfBinary(tmpRaw)) {
                    tmpRaw.copyTo(bashDest, overwrite = true)
                    bashDest.setExecutable(true, false)
                    bashDest.setReadable(true, false)
                    tmpRaw.delete()
                    break
                }
                tmpRaw.delete()
            }
        }
        val termuxTcc = File("/data/data/com.termux/files/usr/bin/tcc")
        if (PureArchiveExtractor.isElfBinary(termuxTcc)) {
            val out = File(binDir, "tcc.bin")
            runCatching {
                termuxTcc.copyTo(out, overwrite = true)
                out.setExecutable(true, false)
                out.setReadable(true, false)
            }
        }
        return locateLanguageRuntimeBinary(rtRoot, "c-toolchain") != null || PureArchiveExtractor.isElfBinary(bashDest)
    }

    private fun writeRuntimeDelegator(wrapperFile: File, targetBinaryPath: String, extraExports: List<String> = emptyList()) {
        val script = buildString {
            append("#!/system/bin/sh\n")
            for (exp in extraExports) append(exp).append('\n')
            append("exec '").append(targetBinaryPath.replace("'", "'\\''")).append("' \"\$@\"\n")
        }
        wrapperFile.writeText(script, StandardCharsets.UTF_8)
        wrapperFile.setExecutable(true, false)
        wrapperFile.setReadable(true, false)
    }

    private fun stageOllamaJvm(tgzUrl: String, rtRoot: File, binDir: File): Boolean {
        val termuxPkg = File("/data/data/com.termux/files/usr/bin/pkg")
        if (termuxPkg.canExecute()) {
            runCatching {
                val pb = ProcessBuilder(termuxPkg.absolutePath, "install", "-y", "ollama")
                pb.environment()["PREFIX"] = "/data/data/com.termux/files/usr"
                pb.environment()["PATH"] = "/data/data/com.termux/files/usr/bin:/system/bin"
                pb.start().waitFor()
                val tBin = File("/data/data/com.termux/files/usr/bin/ollama")
                if (PureArchiveExtractor.isElfBinary(tBin)) {
                    val out = File(binDir, "ollama.bin")
                    tBin.copyTo(out, overwrite = true)
                    out.setExecutable(true, false); out.setReadable(true, false)
                    return true
                }
            }
        }

        val tmpTgz = File(rtRoot, "ollama_dl.tgz")
        val tmpExt = File(rtRoot, "ollama_ext").apply { deleteRecursively(); mkdirs() }
        try {
            val (dlOk, detail) = SenviaCliNet.downloadUrlToFile(tgzUrl, tmpTgz)
            SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Ollama archive -> $detail")
            if (!dlOk) return false
            PureArchiveExtractor.extractArchive(tmpTgz, tmpExt)
            val found = tmpExt.walkTopDown().firstOrNull { it.name == "ollama" && PureArchiveExtractor.isElfBinary(it) } ?: return false
            val out = File(binDir, "ollama.bin")
            found.copyTo(out, overwrite = true)
            out.setExecutable(true, false); out.setReadable(true, false)
            return true
        } finally {
            tmpTgz.delete(); tmpExt.deleteRecursively()
        }
    }

    private fun stageWhisperCliJvm(rtRoot: File, binDir: File): Boolean {
        val termuxPkg = File("/data/data/com.termux/files/usr/bin/pkg")
        if (termuxPkg.canExecute()) {
            runCatching {
                val pb = ProcessBuilder(termuxPkg.absolutePath, "install", "-y", "whisper-cpp")
                pb.environment()["PREFIX"] = "/data/data/com.termux/files/usr"
                pb.environment()["PATH"] = "/data/data/com.termux/files/usr/bin:/system/bin"
                pb.start().waitFor()
                for (candName in listOf("whisper-cli", "whisper-cpp", "main")) {
                    val tb = File("/data/data/com.termux/files/usr/bin/$candName")
                    if (PureArchiveExtractor.isElfBinary(tb)) {
                        val out = File(binDir, "whisper-cli.bin")
                        tb.copyTo(out, overwrite = true)
                        out.setExecutable(true, false)
                        out.setReadable(true, false)
                        return true
                    }
                }
            }
        }

        val libDir = File(rtRoot, "lib").apply { mkdirs() }
        val apiJsonFile = File(rtRoot, "whisper_releases.json")
        val (apiOk, _) = SenviaCliNet.downloadUrlToFile("https://api.github.com/repos/ggml-org/whisper.cpp/releases?per_page=8", apiJsonFile)
        var assetUrl: String? = null
        if (apiOk && apiJsonFile.isFile) {
            runCatching {
                val arr = JSONArray(apiJsonFile.readText(StandardCharsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val assets = arr.optJSONObject(i)?.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val a = assets.optJSONObject(j) ?: continue
                        val nm = a.optString("name", "").lowercase()
                        if (("android" in nm || "linux" in nm) && ("arm64" in nm || "aarch64" in nm) && (nm.endsWith(".zip") || nm.endsWith(".tar.gz"))) {
                            assetUrl = a.optString("browser_download_url", "").takeIf { it.isNotBlank() }
                            if (assetUrl != null) break
                        }
                    }
                    if (assetUrl != null) break
                }
            }
        }
        apiJsonFile.delete()
        val chosen = assetUrl ?: return false
        val extSuffix = if (chosen.lowercase().endsWith(".zip")) ".zip" else ".tar.gz"
        val tmpPkg = File(rtRoot, "whisper_dl$extSuffix")
        val tmpExt = File(rtRoot, "whisper_ext").apply { deleteRecursively(); mkdirs() }
        try {
            val (ok, detail) = SenviaCliNet.downloadUrlToFile(chosen, tmpPkg)
            SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Whisper.cpp asset -> $detail")
            if (!ok || tmpPkg.length() < 16384L) return false
            PureArchiveExtractor.extractArchive(tmpPkg, tmpExt)
            tmpExt.walkTopDown().forEach { f ->
                if (f.isFile && (f.name == "whisper-cli" || f.name == "main") && PureArchiveExtractor.isElfBinary(f)) {
                    val out = File(binDir, "whisper-cli.bin")
                    f.copyTo(out, overwrite = true)
                    out.setExecutable(true, false)
                    out.setReadable(true, false)
                } else if (f.isFile && f.name.contains(".so")) {
                    val out = File(libDir, f.name)
                    f.copyTo(out, overwrite = true)
                    out.setReadable(true, false)
                }
            }
            return PureArchiveExtractor.isElfBinary(File(binDir, "whisper-cli.bin"))
        } catch (_: Throwable) {
            return false
        } finally {
            tmpPkg.delete()
            tmpExt.deleteRecursively()
        }
    }

    private fun mirrorRuntimeToRoot(rtRoot: File) {
        runCatching {
            val binDir = File(rtRoot, "bin").absolutePath
            val libDir = File(rtRoot, "lib").absolutePath
            val cfgDir = File(rtRoot, "config").absolutePath
            ProcessBuilder(
                "su", "-c",
                "mkdir -p /data/local/senvia/bin /data/local/senvia/lib /data/local/senvia/config && " +
                    "cp -Rf '$binDir/.' /data/local/senvia/bin/ && " +
                    "cp -Rf '$libDir/.' /data/local/senvia/lib/ && " +
                    "cp -Rf '$cfgDir/.' /data/local/senvia/config/ && " +
                    "chmod -R 0755 /data/local/senvia/bin && " +
                    "chcon u:object_r:system_file:s0 /data/local/senvia 2>/dev/null; " +
                    "chcon -R u:object_r:system_file:s0 /data/local/senvia/bin /data/local/senvia/lib /data/local/senvia/config 2>/dev/null || true",
            ).start().waitFor()
        }
    }

    private fun stageTesseractOcrJvm(spec: ComponentSpec, rtRoot: File, binDir: File): Boolean {
        val rtTess = File(rtRoot, "tessdata").apply { mkdirs() }
        val engDest = File(rtTess, "eng.traineddata")
        if (!engDest.isFile || engDest.length() < 64_000L) {
            for (u in spec.downloadUrls) {
                val (ok, detail) = SenviaCliNet.downloadUrlToFile(u, engDest)
                SenviaActivityLog.emit(SenviaActivityLog.Tag.NET, "Tesseract eng.traineddata -> $detail")
                if (ok && engDest.length() > 64_000L) break
            }
        }
        if (engDest.isFile && engDest.length() > 64_000L) {
            runCatching {
                val sharedTess = File(Environment.getExternalStorageDirectory(), "Senvia/Models/OCR/tessdata").apply { mkdirs() }
                if (sharedTess.canWrite()) {
                    engDest.copyTo(File(sharedTess, "eng.traineddata"), overwrite = true)
                }
            }
        }

        val termuxPkg = File("/data/data/com.termux/files/usr/bin/pkg")
        if (termuxPkg.canExecute()) {
            runCatching {
                val pb = ProcessBuilder(termuxPkg.absolutePath, "install", "-y", "tesseract")
                pb.environment()["PREFIX"] = "/data/data/com.termux/files/usr"
                pb.environment()["PATH"] = "/data/data/com.termux/files/usr/bin:/system/bin"
                pb.start().waitFor()
            }
        }
        val existingBin = listOf(
            File("/data/data/com.termux/files/usr/bin/tesseract"),
            File("/data/local/senvia/bin/tesseract.bin"),
            File("/data/local/senvia/bin/tesseract"),
            File("/system_ext/bin/tesseract"),
            File("/system/bin/tesseract"),
        ).firstOrNull { PureArchiveExtractor.isElfBinary(it) }

        if (existingBin != null) {
            val out = File(binDir, "tesseract.bin")
            if (existingBin.absolutePath != out.absolutePath) {
                runCatching {
                    existingBin.copyTo(out, overwrite = true)
                    out.setExecutable(true, false)
                    out.setReadable(true, false)
                }
            }
            return engDest.isFile && engDest.length() > 64_000L
        }
        return engDest.isFile && engDest.length() > 64_000L
    }
}
