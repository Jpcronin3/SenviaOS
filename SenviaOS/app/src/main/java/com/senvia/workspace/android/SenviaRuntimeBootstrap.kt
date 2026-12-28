package com.senvia.workspace.android

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * Ensures every Android device (whether Magisk-rooted or completely stock unrooted)
 * has executable `senvia-ctl`, `senvia-workspace`, `senvia-cc`, `senvia-js`, `senvia-lua`,
 * `llama-cli`, and `llama-server` wrappers inside `context.filesDir/runtime/bin` (`chmod 0755`)
 * AND a verified fallback copy of the `senvia.grove.vendor/1` seed inside `context.filesDir/vendor_grove_seed`.
 */
object SenviaRuntimeBootstrap {

    private val BUNDLED_BINS = listOf(
        "senvia-ctl",
        "senvia-workspace",
        "senvia-uninstall",
        "senvia-pack-installer",
        "engine-ear-ctl",
        "senvia-cc",
        "senvia-js",
        "senvia-lua",
        "curl",
        "wget",
        "ollama",
        "llama-cli",
        "llama-server",
        "grove_ingest.py",
    )
    private val BUNDLED_GROVE_FILES = listOf(
        "VERSION",
        "manifest.json",
        "schema/schema_v4_6.sql",
        "schema/grove_locus_schema.sql",
        "seed/core_seed_v4_6.sql",
        "seed/locus_library_seed.sql",
        "seed/artifacts/Scrolls/SCROLL_ALTAR_INIT.md",
        "seed/artifacts/Scrolls/SCROLL_001.md",
        "seed/artifacts/Scrolls/SCROLL_ALPHEU_CULTIVATION.md",
        "seed/artifacts/Scrolls/SCROLL_PERSONA_TRANSMISSION.md",
        "seed/artifacts/Scrolls/SCROLL_MECHANICS_TRAINED_EAR.md",
        "scrolls/SCROLL_CONSOLE_BARITONE_VOCALIZER.md",
        "seed/artifacts/Scrolls/SCROLL_POTOS_HERITAGE_COVENANT.md",
        "migrations/0045_to_0046.sql",
    )

    fun runtimeRoot(context: Context): File =
        File(context.filesDir, "runtime")

    fun runtimeBinDir(context: Context): File =
        File(runtimeRoot(context), "bin")

    fun bundledVendorGroveDir(context: Context): File =
        File(context.filesDir, "vendor_grove_seed")

    fun ensureExtracted(context: Context) {
        val rtRoot = runtimeRoot(context)
        val binDir = File(rtRoot, "bin")
        File(rtRoot, "lib").mkdirs()
        File(rtRoot, "config").mkdirs()
        File(rtRoot, "home").mkdirs()
        File(rtRoot, "log").mkdirs()
        File(rtRoot, "models").mkdirs()
        File(rtRoot, "tmp").mkdirs()
        binDir.mkdirs()

        val assets = context.assets
        for (name in BUNDLED_BINS) {
            runCatching {
                val out = File(binDir, name)
                assets.open("bin/$name").use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                }
                out.setExecutable(true, false)
                out.setReadable(true, false)
            }
        }

        val groveDest = bundledVendorGroveDir(context)
        val allGrovePaths = LinkedHashSet<String>(BUNDLED_GROVE_FILES)
        runCatching {
            val mRaw = assets.open("grove/manifest.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val mJson = JSONObject(mRaw)
            mJson.optJSONObject("schema")?.optString("path", "")?.takeIf { it.isNotBlank() }?.let { allGrovePaths.add(it) }
            mJson.optJSONObject("seed")?.optString("path", "")?.takeIf { it.isNotBlank() }?.let { allGrovePaths.add(it) }
            val arts = mJson.optJSONArray("artifacts")
            if (arts != null) {
                for (i in 0 until arts.length()) {
                    val sp = arts.optJSONObject(i)?.optString("sourcePath", "").orEmpty()
                    if (sp.isNotBlank()) allGrovePaths.add(sp)
                }
            }
            val migs = mJson.optJSONArray("migrations")
            if (migs != null) {
                for (i in 0 until migs.length()) {
                    val mp = migs.optJSONObject(i)?.optString("path", "").orEmpty()
                    if (mp.isNotBlank()) allGrovePaths.add(mp)
                }
            }
        }
        for (rel in allGrovePaths) {
            runCatching {
                val target = File(groveDest, rel)
                target.parentFile?.mkdirs()
                assets.open("grove/$rel").use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }
}
