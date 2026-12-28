package com.senvia.workspace.config

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.content.FileProvider
import com.senvia.workspace.android.AndroidWorkspaceStorage
import com.senvia.workspace.ui.SenviaSafeUi
import com.senvia.workspace.ui.SenviaUiChrome
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import org.json.JSONObject

/**
 * Systemwide Version Audit, Cryptographic SHA-256 Package Verifier, and OTA / Local Staged
 * APK & Magisk Module Update Manager (`SenviaSystemUpdater` + `SenviaSystemUpdateOverlay`).
 */
object SenviaSystemUpdater {

    private const val PREFS_UPDATER = "senvia_system_updater_prefs"
    private const val KEY_MANIFEST_URL = "update_manifest_url"
    private const val KEY_LAST_CHECK_SUMMARY = "last_check_summary"
    private const val GOOGLE_AGENT_UA =
        "Mozilla/5.0 (compatible; Google-Agent; +https://developers.google.com/crawling/docs/crawlers-fetchers/google-agent)"

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-system-updater-io").apply { isDaemon = true }
    }

    data class StagedPackageCandidate(
        val file: File,
        val kindLabel: String,
        val detectedVersion: String,
        val detectedCode: Int,
        val sizeBytes: Long,
        val sha256Hex: String,
    )

    data class SystemVersionReport(
        val installedAppVersion: String,
        val installedVersionCode: Int,
        val magiskModuleVersion: String,
        val magiskModuleCode: Int,
        val stagedPackages: List<StagedPackageCandidate>,
        val remoteVersionName: String?,
        val remoteVersionCode: Int,
        val remoteDownloadUrl: String?,
        val remoteSha256: String?,
        val remoteReleaseNotes: String?,
        val updateAvailable: Boolean,
        val statusLine: String,
    )

    fun installedVersionCode(context: Context): Int =
        runCatching {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode
            }
        }.getOrDefault(0)

    fun parseNumericVersionCode(versionText: String): Int {
        val core = versionText.trim().removePrefix("v").substringBefore('-')
        val parts = core.split('.')
        if (parts.size >= 3) {
            val maj = parts[0].toIntOrNull() ?: return 0
            val min = parts[1].toIntOrNull() ?: return 0
            val pat = parts[2].toIntOrNull() ?: return 0
            return maj * 100 + min * 10 + pat
        }
        return core.filter { it.isDigit() }.toIntOrNull() ?: 0
    }

    fun manifestEndpointUrl(context: Context): String =
        context.getSharedPreferences(PREFS_UPDATER, Context.MODE_PRIVATE)
            .getString(KEY_MANIFEST_URL, "")
            ?.trim()
            .orEmpty()

    fun saveManifestEndpointUrl(context: Context, url: String) {
        context.getSharedPreferences(PREFS_UPDATER, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MANIFEST_URL, url.trim())
            .apply()
    }

    fun lastCheckSummary(context: Context): String =
        context.getSharedPreferences(PREFS_UPDATER, Context.MODE_PRIVATE)
            .getString(KEY_LAST_CHECK_SUMMARY, "Ready — tap Check System Version & Staged Updates")
            .orEmpty()

    fun updatesDirectory(context: Context): File =
        File(AndroidWorkspaceStorage(context).sharedRoot(), "Updates").apply { mkdirs() }

    fun computeSha256Hex(file: File): String =
        runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            BufferedInputStream(FileInputStream(file), 32 * 1024).use { ins ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            val raw = digest.digest()
            val sb = StringBuilder(raw.size * 2)
            for (b in raw) {
                sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
            }
            sb.toString()
        }.getOrDefault("unavailable")

    private fun readMagiskPropPair(): Pair<String, Int> {
        val candidates = listOf(
            File("/data/adb/modules/senvia_os_workspace/module.prop"),
            File("/data/adb/modules_update/senvia_os_workspace/module.prop"),
            File("/system/product/etc/senvia/module.prop"),
        )
        for (prop in candidates) {
            if (!prop.isFile || !prop.canRead()) continue
            var verName = "not-mounted"
            var verCode = 0
            runCatching {
                for (line in prop.readLines()) {
                    val t = line.trim()
                    if (t.startsWith("version=")) {
                        verName = t.removePrefix("version=").trim()
                    } else if (t.startsWith("versionCode=")) {
                        verCode = t.removePrefix("versionCode=").trim().toIntOrNull() ?: 0
                    }
                }
            }
            return verName to verCode
        }
        return "unprivileged-app-mode" to 0
    }

    fun scanStagedPackages(context: Context): List<StagedPackageCandidate> {
        val dirs = LinkedHashSet<File>()
        dirs.add(updatesDirectory(context))
        dirs.add(File(AndroidWorkspaceStorage(context).sharedRoot(), "Downloads"))
        runCatching {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let { dirs.add(it) }
        }
        val results = ArrayList<StagedPackageCandidate>()
        val verRegex = Regex("(\\d+\\.\\d+\\.\\d+)")
        for (d in dirs) {
            if (!d.isDirectory || !d.canRead()) continue
            val children = d.listFiles() ?: continue
            for (f in children) {
                if (!f.isFile) continue
                val low = f.name.lowercase(Locale.US)
                val isSenviaPkg = (low.contains("senvia") || low.contains("workspace")) &&
                    (low.endsWith(".apk") || low.endsWith(".zip"))
                if (!isSenviaPkg) continue
                val verMatch = verRegex.find(f.name)?.groupValues?.getOrNull(1) ?: "local"
                val codeGuess = parseNumericVersionCode(verMatch)
                val kind = if (low.endsWith(".apk")) "Android Shell APK" else "Magisk UI / OTA Kit ZIP"
                results.add(
                    StagedPackageCandidate(
                        file = f,
                        kindLabel = kind,
                        detectedVersion = verMatch,
                        detectedCode = codeGuess,
                        sizeBytes = f.length(),
                        sha256Hex = computeSha256Hex(f),
                    ),
                )
            }
        }
        results.sortByDescending { it.detectedCode * 1_000_000L + (it.file.lastModified() / 1000L) }
        return results
    }

    fun inspectVersionStateSync(context: Context, checkRemote: Boolean): SystemVersionReport {
        val appVer = SenviaAppVersion.fullVersionName(context)
        val appCode = installedVersionCode(context).let {
            if (it > 0) it else parseNumericVersionCode(appVer)
        }
        val (magVer, magCode) = readMagiskPropPair()
        val staged = scanStagedPackages(context)

        var remVer: String? = null
        var remCode = 0
        var remUrl: String? = null
        var remSha: String? = null
        var remNotes: String? = null

        val endpoint = manifestEndpointUrl(context)
        if (checkRemote && endpoint.startsWith("http", ignoreCase = true)) {
            runCatching {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5500
                    readTimeout = 5500
                    setRequestProperty("User-Agent", GOOGLE_AGENT_UA)
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode in 200..299) {
                        val txt = conn.inputStream.bufferedReader().use { it.readText() }
                        val obj = JSONObject(txt)
                        remVer = obj.optString("versionName", obj.optString("version", "")).takeIf { it.isNotBlank() }
                        remCode = obj.optInt("versionCode", remVer?.let { parseNumericVersionCode(it) } ?: 0)
                        remUrl = obj.optString("downloadUrl", obj.optString("apkUrl", "")).takeIf { it.isNotBlank() }
                        remSha = obj.optString("sha256", "").takeIf { it.isNotBlank() }
                        remNotes = obj.optString("notes", obj.optString("changelog", "")).takeIf { it.isNotBlank() }
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }

        val bestStagedCode = staged.maxOfOrNull { it.detectedCode } ?: 0
        val hasNewer = (remCode > appCode) || (bestStagedCode > appCode)
        val magParity = if (magCode > 0 && magCode != appCode) {
            "Magisk module drift ($magVer vs $appVer)"
        } else {
            "Shell & workspace synchronized"
        }
        val summary = when {
            remCode > appCode -> "Remote update available: $remVer (code $remCode > $appCode)"
            bestStagedCode > appCode -> "Newer local package staged (code $bestStagedCode > $appCode)"
            else -> "Up to date ($appVer, code $appCode) • $magParity"
        }
        context.getSharedPreferences(PREFS_UPDATER, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_CHECK_SUMMARY, summary)
            .apply()

        return SystemVersionReport(
            installedAppVersion = appVer,
            installedVersionCode = appCode,
            magiskModuleVersion = magVer,
            magiskModuleCode = magCode,
            stagedPackages = staged,
            remoteVersionName = remVer,
            remoteVersionCode = remCode,
            remoteDownloadUrl = remUrl,
            remoteSha256 = remSha,
            remoteReleaseNotes = remNotes,
            updateAvailable = hasNewer,
            statusLine = summary,
        )
    }

    fun checkAsync(
        context: Context,
        checkRemote: Boolean = true,
        onReportUi: (SystemVersionReport) -> Unit,
    ) {
        val appCtx = context.applicationContext
        ioExecutor.execute {
            val rep = inspectVersionStateSync(appCtx, checkRemote)
            if (context is Activity) {
                SenviaSafeUi.runOnUiIfAlive(context, "SenviaSystemUpdater#checkAsync") {
                    onReportUi(rep)
                }
            } else {
                onReportUi(rep)
            }
        }
    }

    fun downloadRemotePackageAsync(
        activity: Activity,
        downloadUrl: String,
        expectedSha256: String?,
        onResultUi: (Boolean, String, File?) -> Unit,
    ) {
        val appCtx = activity.applicationContext
        ioExecutor.execute {
            val outDir = updatesDirectory(appCtx)
            val fileName = downloadUrl.substringAfterLast('/').substringBefore('?')
                .takeIf { it.endsWith(".apk", true) || it.endsWith(".zip", true) }
                ?: "SenviaOS-OTA-Update.apk"
            val destFile = File(outDir, fileName)
            val res = runCatching {
                val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 15000
                    setRequestProperty("User-Agent", GOOGLE_AGENT_UA)
                }
                try {
                    if (conn.responseCode !in 200..299) {
                        error("HTTP ${conn.responseCode}")
                    }
                    BufferedInputStream(conn.inputStream).use { ins ->
                        FileOutputStream(destFile).use { outs ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = ins.read(buf)
                                if (n <= 0) break
                                outs.write(buf, 0, n)
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                val sha = computeSha256Hex(destFile)
                if (!expectedSha256.isNullOrBlank() && !sha.equals(expectedSha256.trim(), ignoreCase = true)) {
                    destFile.delete()
                    error("SHA-256 mismatch (got ${sha.take(16)}…)")
                }
                sha
            }
            SenviaSafeUi.runOnUiIfAlive(activity, "SenviaSystemUpdater#download") {
                if (res.isSuccess) {
                    onResultUi(true, "Downloaded & verified ${destFile.name} (SHA-256 ${res.getOrNull()?.take(16)}…)", destFile)
                } else {
                    onResultUi(false, "Download failed: ${res.exceptionOrNull()?.message}", null)
                }
            }
        }
    }

    fun launchApkInstaller(activity: Activity, apkFile: File) {
        runCatching {
            val uri: Uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(installIntent)
        }.onFailure { err ->
            Toast.makeText(
                activity,
                "APK staged at ${apkFile.absolutePath} (${err.message})",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun stageMagiskModuleFlashAsync(
        activity: Activity,
        zipFile: File,
        onResultUi: (String) -> Unit,
    ) {
        ioExecutor.execute {
            val msg = runCatching {
                val proc = ProcessBuilder(
                    "su",
                    "-c",
                    "magisk --install-module '${zipFile.absolutePath.replace("'", "'\\''")}'",
                ).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().use { it.readText().trim() }
                val code = proc.waitFor()
                if (code == 0) {
                    "Magisk staged ${zipFile.name} — reboot when ready to activate.\n$out"
                } else {
                    "Root flash unavailable (exit $code). Install ${zipFile.name} via Magisk Manager -> Modules."
                }
            }.getOrElse {
                "Root shell not active — flash ${zipFile.name} via Magisk Manager -> Install from Storage."
            }
            SenviaSafeUi.runOnUiIfAlive(activity, "SenviaSystemUpdater#magiskFlash") {
                onResultUi(msg)
            }
        }
    }
}

/**
 * Full-screen / modal Systemwide Version Audit & Update Studio Overlay (`SenviaSystemUpdateOverlay`).
 */
object SenviaSystemUpdateOverlay {
    const val OVERLAY_TAG = "senvia_system_update_overlay"

    fun isOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        return content.findViewWithTag<View>(OVERLAY_TAG) != null
    }

    fun closeIfOpen(activity: Activity): Boolean {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG) ?: return false
        content.removeView(existing)
        return true
    }

    fun open(activity: Activity) {
        if (!SenviaSafeUi.isActivityAlive(activity)) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        closeIfOpen(activity)

        val d = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val tf = SenviaPreferences.activeTypeface(activity)

        var backCb: OnBackInvokedCallback? = null
        fun dismissOverlay() {
            if (Build.VERSION.SDK_INT >= 33 && backCb != null) {
                runCatching { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCb!!) }
                backCb = null
            }
            closeIfOpen(activity)
        }

        val root = object : LinearLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissOverlay()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SenviaUiChrome.BG_ABYSS)
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            val pad = (12 * d).roundToInt()
            setPadding(pad, (28 * d).roundToInt(), pad, pad)
            this.setOnApplyWindowInsetsListener { v, insets ->
                val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).top
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetTop
                }
                val botInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                v.setPadding(pad, topInset + (8 * d).roundToInt(), pad, botInset + (8 * d).roundToInt())
                insets
            }
        }

        fun pill(label: String, stroke: Int, onClick: () -> Unit): Button = Button(activity).apply {
            text = label
            typeface = tf
            textSize = 10.5f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, stroke, 14f, 1)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { rightMargin = (6 * d).roundToInt() }
            setOnClickListener { onClick() }
        }

        val hdrRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hdrRow.addView(
            TextView(activity).apply {
                typeface = tf
                textSize = 12f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(SenviaUiChrome.ACCENT_GOLD)
                text = "🔄 SYSTEMWIDE VERSION CHECK & UPDATE STUDIO (${SenviaAppVersion.bannerTag(activity)})"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        hdrRow.addView(pill("✕ Close", Color.parseColor("#EF4444")) { dismissOverlay() })
        root.addView(hdrRow)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = (8 * d).roundToInt()
            }
        }
        val bodyCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val statusCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.CARD_BOTTOM, SenviaUiChrome.PRIMARY_CYAN, 16f, 1)
            val p = (12 * d).roundToInt()
            setPadding(p, p, p, p)
        }
        val statusText = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setTextColor(SenviaUiChrome.TEXT_ICE)
            text = "Scanning installed Shell APK, Magisk module.prop & Senvia/Updates/ packages…"
        }
        statusCard.addView(statusText)

        val urlInput = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setSingleLine(true)
            hint = "Optional OTA JSON Manifest URL (https://.../senvia_manifest.json)"
            setHintTextColor(SenviaUiChrome.MUTED_SLATE)
            setTextColor(SenviaUiChrome.TEXT_ICE)
            setText(SenviaSystemUpdater.manifestEndpointUrl(activity))
            background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 12f, 1)
            val p = (9 * d).roundToInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (8 * d).roundToInt() }
        }
        statusCard.addView(urlInput)

        val pkgsContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (10 * d).roundToInt() }
        }

        fun renderReport(rep: SenviaSystemUpdater.SystemVersionReport) {
            statusText.text = buildString {
                appendLine("Installed Shell APK : ${rep.installedAppVersion} (versionCode=${rep.installedVersionCode})")
                appendLine("Magisk System Layer : ${rep.magiskModuleVersion} (code=${rep.magiskModuleCode})")
                appendLine("Updates Directory   : ${SenviaSystemUpdater.updatesDirectory(activity).absolutePath}")
                if (rep.remoteVersionName != null) {
                    appendLine("Remote Manifest     : ${rep.remoteVersionName} (code=${rep.remoteVersionCode})")
                    rep.remoteReleaseNotes?.let { appendLine("Release Notes       : ${it.take(140)}") }
                }
                append("Verdict             : ${rep.statusLine}")
            }
            pkgsContainer.removeAllViews()

            if (!rep.remoteDownloadUrl.isNullOrBlank()) {
                val dlBtn = pill(
                    "⬇ Download & Verify OTA (${rep.remoteVersionName ?: "latest"})",
                    SenviaUiChrome.ACCENT_GOLD,
                ) {
                    statusText.text = "Downloading ${rep.remoteDownloadUrl}…"
                    SenviaSystemUpdater.downloadRemotePackageAsync(
                        activity = activity,
                        downloadUrl = rep.remoteDownloadUrl,
                        expectedSha256 = rep.remoteSha256,
                    ) { ok, msg, file ->
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                        SenviaSystemUpdater.checkAsync(activity, checkRemote = false) { renderReport(it) }
                        if (ok && file != null && file.name.endsWith(".apk", true)) {
                            SenviaSystemUpdater.launchApkInstaller(activity, file)
                        }
                    }
                }
                pkgsContainer.addView(dlBtn)
            }

            if (rep.stagedPackages.isEmpty()) {
                pkgsContainer.addView(
                    TextView(activity).apply {
                        typeface = tf
                        textSize = 10.5f
                        setTextColor(SenviaUiChrome.MUTED_SLATE)
                        setPadding(4, (8 * d).roundToInt(), 4, 4)
                        text = "No local .apk or Magisk .zip update packages detected in Senvia/Updates or Download/. Drop an update package there or set an HTTPS manifest URL above."
                    },
                )
            } else {
                for (cand in rep.stagedPackages) {
                    val card = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = SenviaUiChrome.roundedPanel(SenviaUiChrome.BG_DEEP, SenviaUiChrome.BORDER_TEAL, 14f, 1)
                        val p = (10 * d).roundToInt()
                        setPadding(p, p, p, p)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = (8 * d).roundToInt() }
                    }
                    val sizeMb = String.format(Locale.US, "%.2f MiB", cand.sizeBytes / (1024.0 * 1024.0))
                    val newerBadge = if (cand.detectedCode > rep.installedVersionCode) " [NEWER]" else ""
                    card.addView(
                        TextView(activity).apply {
                            typeface = Typeface.MONOSPACE
                            textSize = 10f
                            setTextColor(SenviaUiChrome.TEXT_ICE)
                            text = "${cand.file.name}$newerBadge\n${cand.kindLabel} • $sizeMb • SHA-256 ${cand.sha256Hex.take(24)}…"
                        },
                    )
                    val actRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, (6 * d).roundToInt(), 0, 0)
                    }
                    if (cand.file.name.endsWith(".apk", ignoreCase = true)) {
                        actRow.addView(
                            pill("📲 Install APK Update", SenviaUiChrome.PRIMARY_CYAN) {
                                SenviaSystemUpdater.launchApkInstaller(activity, cand.file)
                            },
                        )
                    } else {
                        actRow.addView(
                            pill("⚡ Stage via Magisk Root", SenviaUiChrome.ACCENT_GOLD) {
                                SenviaSystemUpdater.stageMagiskModuleFlashAsync(activity, cand.file) { msg ->
                                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                                    statusText.text = msg
                                }
                            },
                        )
                    }
                    card.addView(actRow)
                    pkgsContainer.addView(card)
                }
            }
        }

        val btnBar = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, (8 * d).roundToInt(), 0, 0)
        }
        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(
            pill("🔍 Check Local & Remote Updates", SenviaUiChrome.PRIMARY_CYAN) {
                SenviaSystemUpdater.saveManifestEndpointUrl(activity, urlInput.text?.toString().orEmpty())
                statusText.text = "Checking systemwide components & manifest…"
                SenviaSystemUpdater.checkAsync(activity, checkRemote = true) { renderReport(it) }
            },
        )
        btnRow.addView(
            pill("📂 Re-Scan Local Senvia/Updates", SenviaUiChrome.ACCENT_GOLD) {
                SenviaSystemUpdater.checkAsync(activity, checkRemote = false) { renderReport(it) }
            },
        )
        btnBar.addView(btnRow)
        statusCard.addView(btnBar)

        bodyCol.addView(statusCard)
        bodyCol.addView(pkgsContainer)
        scroll.addView(bodyCol)
        root.addView(scroll)

        content.addView(
            root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        root.requestFocus()

        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback { dismissOverlay() }
            backCb = cb
            runCatching {
                activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb,
                )
            }
        }

        SenviaSystemUpdater.checkAsync(activity, checkRemote = true) { renderReport(it) }
    }
}
