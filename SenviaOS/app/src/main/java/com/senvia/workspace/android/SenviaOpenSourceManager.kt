package com.senvia.workspace.android

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.senvia.workspace.firewall.SenviaFirewallService
import com.senvia.workspace.ui.SenviaSafeUi
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// Curated Open-Source ARM64 Toolchain Manager & Native Uninstaller
object SenviaOpenSourceManager {

    data class OssToolStatus(
        val name: String,
        val license: String,
        val installedPath: String?,
    )

    private val probeWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-oss-probe").apply { isDaemon = true }
    }
    private val probeInFlight = AtomicBoolean(false)
    @Volatile private var cachedTools: List<OssToolStatus> = emptyList()
    @Volatile private var verifiedBashKey: String = ""
    @Volatile private var verifiedBashOk: Boolean = false

    fun peekInstalledToolsCached(context: Context): List<OssToolStatus> {
        val snap = cachedTools
        if (snap.isNotEmpty()) return snap
        refreshToolsCacheAsync(context)
        return listOf(
            OssToolStatus("GNU Bash 5.2", "GPL-3.0 (robxu9/bash-static)", null),
            OssToolStatus("jq 1.7+", "MIT (jqlang/jq)", null),
            OssToolStatus("ripgrep (rg)", "MIT/Unlicense (BurntSushi/ripgrep)", null),
            OssToolStatus("fd-find (fd)", "MIT/Apache-2.0 (sharkdp/fd)", null),
            OssToolStatus("cURL + BoringSSL", "curl/MIT (static + SenviaCliNet)", "Built-in"),
            OssToolStatus("GNU Wget", "GPL-3.0 (static + SenviaCliNet)", "Built-in"),
            OssToolStatus("Ollama ARM64", "MIT (ollama/ollama :11434)", null),
            OssToolStatus("llama.cpp (NDK/ARM64)", "MIT (ggml-org/llama.cpp)", null),
        )
    }

    fun refreshToolsCacheAsync(context: Context, onUpdated: (() -> Unit)? = null) {
        if (!probeInFlight.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        probeWorker.execute {
            try {
                val fresh = runCatching { probeInstalledTools(appCtx) }.getOrDefault(emptyList())
                val prev = cachedTools
                cachedTools = fresh
                if (fresh != prev && onUpdated != null) {
                    onUpdated()
                }
            } finally {
                probeInFlight.set(false)
            }
        }
    }

    fun probeInstalledTools(context: Context): List<OssToolStatus> {
        val rtBin = SenviaRuntimeBootstrap.runtimeBinDir(context)
        fun locate(bin: String): String? {
            val cands = listOf(
                File("/data/local/senvia/bin/$bin"),
                File(rtBin, bin),
                File("/system_ext/bin/$bin"),
                File("/data/data/com.termux/files/usr/bin/$bin"),
            )
            return cands.firstOrNull { it.isFile && it.canRead() && it.canExecute() }?.absolutePath
        }
        return listOf(
            OssToolStatus("GNU Bash 5.2", "GPL-3.0 (robxu9/bash-static)", locate("bash")),
            OssToolStatus("jq 1.7+", "MIT (jqlang/jq)", locate("jq")),
            OssToolStatus("ripgrep (rg)", "MIT/Unlicense (BurntSushi/ripgrep)", locate("rg")),
            OssToolStatus("fd-find (fd)", "MIT/Apache-2.0 (sharkdp/fd)", locate("fd")),
            OssToolStatus("cURL + BoringSSL", "curl/MIT (static + SenviaCliNet)", locate("curl.bin") ?: locate("curl")),
            OssToolStatus("GNU Wget", "GPL-3.0 (static + SenviaCliNet)", locate("wget.bin") ?: locate("wget")),
            OssToolStatus("Ollama ARM64", "MIT (ollama/ollama :11434)", locate("ollama.bin") ?: locate("ollama")),
            OssToolStatus(
                "llama.cpp (NDK/ARM64)",
                "MIT (ggml-org/llama.cpp)",
                runCatching {
                    val nd = File(context.applicationInfo.nativeLibraryDir)
                    File(nd, "libllama_server.so").takeIf { it.isFile }?.absolutePath
                        ?: File(nd, "libllama_cli.so").takeIf { it.isFile }?.absolutePath
                }.getOrNull() ?: locate("llama-server.bin") ?: locate("llama-cli.bin"),
            ),
        )
    }

    private fun canExecuteShellBinary(file: File): Boolean {
        if (!file.isFile || !file.canRead() || !file.canExecute()) return false
        val key = "${file.absolutePath}:${file.lastModified()}"
        if (key == verifiedBashKey) return verifiedBashOk
        val ok = runCatching {
            val p = ProcessBuilder(file.absolutePath, "-c", "true").redirectErrorStream(true).start()
            val done = p.waitFor(1500, TimeUnit.MILLISECONDS)
            if (!done) {
                p.destroyForcibly()
                false
            } else {
                p.exitValue() == 0
            }
        }.getOrDefault(false)
        verifiedBashKey = key
        verifiedBashOk = ok
        return ok
    }

    fun findBestInteractiveShell(context: Context): Pair<String, Boolean> {
        val rtBin = SenviaRuntimeBootstrap.runtimeBinDir(context)
        val bashCands = listOf(
            File("/data/local/senvia/bin/bash"),
            File("/system_ext/bin/bash"),
            File("/data/data/com.termux/files/usr/bin/bash"),
            File(rtBin, "bash"),
        )
        val hit = bashCands.firstOrNull { canExecuteShellBinary(it) }
        return if (hit != null) hit.absolutePath to true else "/system/bin/sh" to false
    }

    private const val STATIC_UA = "curl/8.7.1"

    fun installOpenSourceSuiteAsync(context: Context, onComplete: (String) -> Unit) {
        val appCtx = context.applicationContext
        Thread({
            val rtRoot = SenviaRuntimeBootstrap.runtimeRoot(appCtx)
            val binDir = File(rtRoot, "bin").apply { mkdirs() }
            val staged = ArrayList<String>()

            val bashUrls = listOf(
                "https://github.com/robxu9/bash-static/releases/download/5.2.015-1.2.9-2/bash-linux-aarch64",
                "https://github.com/robxu9/bash-static/releases/download/5.1.016-1.2.9/bash-linux-aarch64",
            )
            if (downloadFirstValidBinary(bashUrls, File(binDir, "bash"))) staged.add("bash-5.2")

            val jqUrls = listOf(
                "https://github.com/jqlang/jq/releases/download/jq-1.7.1/jq-linux-arm64",
                "https://github.com/jqlang/jq/releases/download/jq-1.7/jq-linux-arm64",
            )
            if (downloadFirstValidBinary(jqUrls, File(binDir, "jq"))) staged.add("jq")

            val rgUrls = listOf(
                "https://github.com/BurntSushi/ripgrep/releases/download/14.1.1/ripgrep-14.1.1-aarch64-unknown-linux-musl.tar.gz",
                "https://github.com/BurntSushi/ripgrep/releases/download/14.1.0/ripgrep-14.1.0-aarch64-unknown-linux-musl.tar.gz",
            )
            if (downloadFirstValidTarball(rgUrls, "rg", rtRoot, File(binDir, "rg"))) staged.add("rg")

            val fdUrls = listOf(
                "https://github.com/sharkdp/fd/releases/download/v10.2.0/fd-v10.2.0-aarch64-unknown-linux-musl.tar.gz",
                "https://github.com/sharkdp/fd/releases/download/v10.1.0/fd-v10.1.0-aarch64-unknown-linux-musl.tar.gz",
            )
            if (downloadFirstValidTarball(fdUrls, "fd", rtRoot, File(binDir, "fd"))) staged.add("fd")

            runCatching {
                ProcessBuilder(
                    "su", "-c",
                    "mkdir -p /data/local/senvia/bin && cp -Rf '${binDir.absolutePath}/.' /data/local/senvia/bin/ && chmod -R 0755 /data/local/senvia/bin && chcon u:object_r:system_file:s0 /data/local/senvia 2>/dev/null; chcon -R u:object_r:system_file:s0 /data/local/senvia/bin 2>/dev/null || true"
                ).start().waitFor()
            }

            cachedTools = runCatching { probeInstalledTools(appCtx) }.getOrDefault(cachedTools)

            val summary = if (staged.isNotEmpty()) {
                "Installed Open-Source Suite: ${staged.joinToString(", ")} (open new Term tab for GNU Bash!)"
            } else {
                "Static CDN unreachable — check Wi-Fi or run ./fetch_oss_suite_android.sh on Mac"
            }
            onComplete(summary)
        }, "senvia-oss-installer").apply { isDaemon = true; start() }
    }

    fun triggerNativeUnloadAndUninstall(activity: Activity) {
        val appCtx = activity.applicationContext
        runCatching {
            appCtx.startService(SenviaFirewallService.buildAuthorizedIntent(appCtx, SenviaFirewallService.ACTION_STOP))
        }
        Thread({
            runCatching {
                val ts = System.currentTimeMillis() / 1000L
                val rootCleanup = buildString {
                    append("killall -9 llama-server llama-cli ollama 2>/dev/null || true; ")
                    append("cmd statusbar remove-tile com.senvia.workspace/.shell.SenviaAiTileService 2>/dev/null || true; ")
                    append("if [ -f /storage/emulated/0/Senvia/Config/senvia_root.json ]; then mv -f /storage/emulated/0/Senvia/Config/senvia_root.json /storage/emulated/0/Senvia/Config/senvia_root.json.bak.").append(ts).append("; fi; ")
                    append("if [ -d /data/adb/modules/senvia_os_runtime ]; then touch /data/adb/modules/senvia_os_runtime/remove /data/adb/modules/senvia_os_runtime/disable; fi; ")
                    append("rm -rf /data/local/senvia/grove /data/local/senvia/config/llama.conf 2>/dev/null || true")
                }
                ProcessBuilder("su", "-c", rootCleanup).start().waitFor()
            }
            runCatching {
                val cfg = File("/storage/emulated/0/Senvia/Config/senvia_root.json")
                if (cfg.isFile) {
                    cfg.renameTo(File(cfg.parentFile, "senvia_root.json.bak.${System.currentTimeMillis() / 1000L}"))
                }
            }
            SenviaSafeUi.runOnUiIfAlive(activity, "SenviaOpenSourceManager#uninstall") {
                val delIntent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${activity.packageName}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { activity.startActivity(delIntent) }
            }
        }, "senvia-native-uninstall").start()
    }

    private fun downloadFirstValidBinary(urls: List<String>, dest: File): Boolean {
        for (u in urls) {
            if (downloadDirectBinary(u, dest)) return true
        }
        return false
    }

    private fun downloadFirstValidTarball(urls: List<String>, binLeaf: String, rtRoot: File, dest: File): Boolean {
        for (u in urls) {
            if (downloadTarballBinary(u, binLeaf, rtRoot, dest)) return true
        }
        return false
    }

    private fun downloadDirectBinary(url: String, dest: File): Boolean =
        runCatching {
            val tmp = File(dest.parentFile, "${dest.name}.dl")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000; readTimeout = 60_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", STATIC_UA)
            }
            if (conn.responseCode !in 200..299) return@runCatching false
            conn.inputStream.use { ins -> tmp.outputStream().use { outs -> ins.copyTo(outs) } }
            if (tmp.length() > 8192L) {
                tmp.renameTo(dest)
                dest.setExecutable(true, false)
                dest.setReadable(true, false)
                true
            } else {
                tmp.delete()
                false
            }
        }.getOrDefault(false)

    private fun downloadTarballBinary(url: String, binLeaf: String, rtRoot: File, dest: File): Boolean {
        val pkg = File(rtRoot, "${binLeaf}_dl.tar.gz")
        val ext = File(rtRoot, "${binLeaf}_ext")
        return try {
            ext.deleteRecursively()
            ext.mkdirs()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000; readTimeout = 60_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", STATIC_UA)
            }
            if (conn.responseCode !in 200..299) return false
            conn.inputStream.use { ins -> pkg.outputStream().use { outs -> ins.copyTo(outs) } }
            ProcessBuilder("/system/bin/tar", "-xzf", pkg.absolutePath, "-C", ext.absolutePath).start().waitFor()
            val found = ext.walkTopDown().firstOrNull { it.isFile && it.name == binLeaf }
            if (found != null && found.length() > 8192L) {
                found.copyTo(dest, overwrite = true)
                dest.setExecutable(true, false)
                dest.setReadable(true, false)
                true
            } else false
        } catch (_: Throwable) {
            false
        } finally {
            pkg.delete()
            ext.deleteRecursively()
        }
    }
}
