package com.senvia.workspace.android

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import com.senvia.workspace.ui.SenviaSafeUi
import android.app.Activity
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Off-UI-Thread PackageManager & Launchable App-Drawer Cache (Background Executor).
 *
 * Eliminates synchronous 200-400+ package Binder IPC + icon decoding stalls on the main UI thread
 * when navigating to `Apps` (`SenviaAppsActivity`) or `Guard` (`SenviaFirewallActivity`).
 */
object SenviaPackageCache {

    data class LaunchableAppEntry(
        val label: String,
        val labelLower: String,
        val packageName: String,
        val packageLower: String,
        val activityName: String,
        val icon: Drawable,
    )

    data class InstalledPackageEntry(
        val packageName: String,
        val packageLower: String,
        val label: String,
        val labelLower: String,
        val isSystemPackage: Boolean,
        val flags: Int,
    )

    private const val CACHE_TTL_MS = 60_000L
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-pkg-cache").apply { isDaemon = true }
    }
    private val refreshingLaunchables = AtomicBoolean(false)
    private val refreshingPackages = AtomicBoolean(false)

    @Volatile private var cachedLaunchables: List<LaunchableAppEntry> = emptyList()
    @Volatile private var launchablesStampMs: Long = 0L

    @Volatile private var cachedPackages: List<InstalledPackageEntry> = emptyList()
    @Volatile private var packagesStampMs: Long = 0L

    fun peekLaunchables(): List<LaunchableAppEntry> = cachedLaunchables

    fun peekInstalledPackages(): List<InstalledPackageEntry> = cachedPackages

    fun warmAsync(context: Context) {
        val appCtx = context.applicationContext
        loadLaunchablesAsync(appCtx, force = false, activityForCallback = null, onReady = null)
        loadInstalledPackagesAsync(appCtx, force = false, activityForCallback = null, onReady = null)
    }

    fun loadLaunchablesAsync(
        context: Context,
        force: Boolean = false,
        activityForCallback: Activity? = null,
        onReady: ((List<LaunchableAppEntry>) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val snap = cachedLaunchables
        if (!force && snap.isNotEmpty() && (now - launchablesStampMs) < CACHE_TTL_MS) {
            if (onReady != null) {
                if (activityForCallback != null) {
                    SenviaSafeUi.runOnUiIfAlive(activityForCallback, "PackageCache#launchablesHit") { onReady(snap) }
                } else {
                    onReady(snap)
                }
            }
            return
        }

        if (!refreshingLaunchables.compareAndSet(false, true) && snap.isNotEmpty()) {
            if (onReady != null && activityForCallback != null) {
                SenviaSafeUi.runOnUiIfAlive(activityForCallback, "PackageCache#launchablesInflight") { onReady(snap) }
            }
            return
        }

        worker.execute {
            try {
                val pm = appCtx.packageManager
                val selfPkg = appCtx.packageName
                val fallbackIcon = runCatching { appCtx.applicationInfo.loadIcon(pm) }.getOrNull()
                val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION")
                val resolved = runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrNull().orEmpty()
                val seen = HashSet<String>(resolved.size)
                val built = ArrayList<LaunchableAppEntry>(resolved.size)
                for (ri in resolved) {
                    val ai = ri.activityInfo ?: continue
                    if (ai.packageName == selfPkg && ai.name.endsWith("SenviaHomeActivity")) continue
                    val key = "${ai.packageName}/${ai.name}"
                    if (!seen.add(key)) continue
                    val lbl = runCatching { ri.loadLabel(pm)?.toString()?.trim() }.getOrNull()
                        .takeUnless { it.isNullOrEmpty() } ?: ai.packageName
                    val ic = runCatching { ri.loadIcon(pm) }.getOrNull() ?: fallbackIcon ?: continue
                    built.add(
                        LaunchableAppEntry(
                            label = lbl,
                            labelLower = lbl.lowercase(Locale.US),
                            packageName = ai.packageName,
                            packageLower = ai.packageName.lowercase(Locale.US),
                            activityName = ai.name,
                            icon = ic,
                        )
                    )
                }
                built.sortBy { it.labelLower }
                cachedLaunchables = built
                launchablesStampMs = System.currentTimeMillis()
                if (onReady != null) {
                    if (activityForCallback != null) {
                        SenviaSafeUi.runOnUiIfAlive(activityForCallback, "PackageCache#launchablesDone") { onReady(built) }
                    } else {
                        onReady(built)
                    }
                }
            } finally {
                refreshingLaunchables.set(false)
            }
        }
    }

    fun loadInstalledPackagesAsync(
        context: Context,
        force: Boolean = false,
        activityForCallback: Activity? = null,
        onReady: ((List<InstalledPackageEntry>) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val snap = cachedPackages
        if (!force && snap.isNotEmpty() && (now - packagesStampMs) < CACHE_TTL_MS) {
            if (onReady != null) {
                if (activityForCallback != null) {
                    SenviaSafeUi.runOnUiIfAlive(activityForCallback, "PackageCache#packagesHit") { onReady(snap) }
                } else {
                    onReady(snap)
                }
            }
            return
        }

        if (!refreshingPackages.compareAndSet(false, true) && snap.isNotEmpty()) {
            if (onReady != null && activityForCallback != null) {
                SenviaSafeUi.runOnUiIfAlive(activityForCallback, "PackageCache#packagesInflight") { onReady(snap) }
            }
            return
        }

        worker.execute {
            try {
                val pm = appCtx.packageManager
                val selfPkg = appCtx.packageName
                @Suppress("DEPRECATION")
                val raw = runCatching { pm.getInstalledApplications(0) }.getOrNull().orEmpty()
                val built = ArrayList<InstalledPackageEntry>(raw.size)
                for (ai in raw) {
                    if (ai.packageName == selfPkg || ai.packageName == "com.android.systemui") continue
                    val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 || ai.packageName.startsWith("com.android.")
                    val lbl = runCatching { pm.getApplicationLabel(ai)?.toString()?.trim() }.getOrNull()
                        .takeUnless { it.isNullOrEmpty() } ?: ai.packageName
                    built.add(
                        InstalledPackageEntry(
                            packageName = ai.packageName,
                            packageLower = ai.packageName.lowercase(Locale.US),
                            label = lbl,
                            labelLower = lbl.lowercase(Locale.US),
                            isSystemPackage = isSys,
                            flags = ai.flags,
                        )
                    )
                }
                built.sortWith(compareBy<InstalledPackageEntry>({ it.isSystemPackage }, { it.labelLower }))
                cachedPackages = built
                packagesStampMs = System.currentTimeMillis()
                if (onReady != null) {
                    if (activityForCallback != null) {
                        SenviaSafeUi.runOnUiIfAlive(activityForCallback, "PackageCache#packagesDone") { onReady(built) }
                    } else {
                        onReady(built)
                    }
                }
            } finally {
                refreshingPackages.set(false)
            }
        }
    }
}
