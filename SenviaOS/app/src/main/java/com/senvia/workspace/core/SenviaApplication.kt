package com.senvia.workspace.core

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.senvia.workspace.android.SenviaOpenSourceManager
import com.senvia.workspace.android.SenviaPackageCache
import com.senvia.workspace.audio.EngineEarBridge
import com.senvia.workspace.config.SenviaComponentManager
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.crypto.SenviaArk64GlyphstreamBridge
import com.senvia.workspace.glyphstream.GlyphstreamBus
import com.senvia.workspace.grove.GroveSelfObserverBridge
import com.senvia.workspace.grove.GroveSimulationHub
import com.senvia.workspace.grove.PotosHeritageGovernance
import com.senvia.workspace.log.SenviaCrashRecorder
import com.senvia.workspace.vision.AlpheuVisionBridge
import com.senvia.workspace.webui.SentiaStructuralGrowthEngine

/**
 * Process-level Application bootstrap for SenviaOS:
 *   1. Installs `SenviaCrashRecorder` global `UncaughtExceptionHandler` immediately on boot.
 *   2. Tracks Activity lifecycle breadcrumbs across all 10 workspace screens automatically.
 *   3. Pre-warms `SenviaWorkspaceRoot` (Grove SQLite + runtime bootstrap), `SenviaPackageCache`,
 *      and `SenviaComponentManager` / `SenviaOpenSourceManager` binary probes on a low-priority
 *      background daemon thread so first tab switches never stall the UI thread.
 */
class SenviaApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        SenviaCrashRecorder.installGlobalHandler(this)

        SenviaPreferences.syncTypographyCache(this)
        var currentActiveActivity: java.lang.ref.WeakReference<Activity>? = null
        SenviaPreferences.addListener {
            val act = currentActiveActivity?.get()
            if (act != null && !act.isFinishing && !act.isDestroyed) {
                act.window?.decorView?.post {
                    if (!act.isFinishing && !act.isDestroyed) {
                        act.window?.decorView?.let { dv ->
                            SenviaPreferences.applyGlobalTypography(dv, act, forceTraversal = true)
                        }
                    }
                }
            }
        }

        this.registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                SenviaCrashRecorder.markScreenEvent(activity.javaClass.simpleName, "onCreated")
                currentActiveActivity = java.lang.ref.WeakReference(activity)
            }

            override fun onActivityStarted(activity: Activity) {
                currentActiveActivity = java.lang.ref.WeakReference(activity)
                activity.window?.decorView?.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        activity.window?.decorView?.let { dv ->
                            SenviaPreferences.applyGlobalTypography(dv, activity, forceTraversal = true)
                        }
                    }
                }
            }

            override fun onActivityResumed(activity: Activity) {
                SenviaCrashRecorder.markScreenEvent(activity.javaClass.simpleName, "onResumed")
                currentActiveActivity = java.lang.ref.WeakReference(activity)
                runCatching {
                    SenviaRamSfsWorkspaceEngine.onActivityFocused(activity, activity.javaClass.simpleName)
                }
                activity.window?.decorView?.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        activity.window?.decorView?.let { dv ->
                            SenviaPreferences.applyGlobalTypography(dv, activity, forceTraversal = true)
                        }
                    }
                }
            }

            override fun onActivityPaused(activity: Activity) {
                SenviaCrashRecorder.markScreenEvent(activity.javaClass.simpleName, "onPaused")
            }

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                SenviaCrashRecorder.markScreenEvent(activity.javaClass.simpleName, "onDestroyed")
                if (currentActiveActivity?.get() === activity) {
                    currentActiveActivity = null
                }
            }
        })

        val coreActive = SenviaPreferences.sentiaCoreActive(this)
        GlyphstreamBus.livePaused = !coreActive
        GroveSimulationHub.backgroundSimPausedByCore = !coreActive
        GroveSelfObserverBridge.bindWorkspaceContext(this)
        GroveSelfObserverBridge.ensureGlyphstreamSoakWired()
        GroveSimulationHub.registerLazyCalibrationHook()
        EngineEarBridge.ensureGlyphstreamAcousticWired()
        AlpheuVisionBridge.ensureGlyphstreamVisionWired()
        SenviaArk64GlyphstreamBridge.ensureGlyphstreamArk64Wired()
        SentiaStructuralGrowthEngine.ensureWiredAndSynced(this)
        GlyphstreamBus.liveBootstrapSampler = {
            if (!GlyphstreamBus.livePaused && !GroveSimulationHub.backgroundSimPausedByCore) {
                GroveSelfObserverBridge.ensureGlyphstreamSoakWired()
                EngineEarBridge.ensureGlyphstreamAcousticWired()
                AlpheuVisionBridge.ensureGlyphstreamVisionWired()
                SenviaArk64GlyphstreamBridge.ensureGlyphstreamArk64Wired()
                GroveSimulationHub.ensureGlyphstreamCalibrationWired()
                AlpheuVisionBridge.captureAndPublishLiveVision(null)
            }
        }
        GlyphstreamBus.explorerFilesDirSupplier = { filesDir }
        GlyphstreamBus.explorerGeoLocationSupplier = {
            val lm = runCatching { getSystemService(android.location.LocationManager::class.java) }.getOrNull()
            val loc = runCatching {
                lm?.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
                    ?: lm?.getLastKnownLocation(android.location.LocationManager.PASSIVE_PROVIDER)
            }.getOrNull()
            if (loc != null) (loc.latitude to loc.longitude) else (47.6062 to -122.3321)
        }
        GlyphstreamBus.explorerLocalAxiomQueryHook = { q ->
            runCatching {
                com.senvia.workspace.grove.GroveAxiom18kPackageEngine
                    .query18000Axioms(query = q, pageIndex = 0, pageSize = 4)
                    .items
                    .map { "${it.title}: ${it.symbolicRepr}" }
            }.getOrDefault(emptyList())
        }

        val appCtx = this.applicationContext
        Thread({
            runCatching { SenviaWorkspaceRoot.get(appCtx) }
            runCatching { SenviaPackageCache.warmAsync(appCtx) }
            runCatching { SenviaComponentManager.refreshProbeCacheAsync(appCtx) }
            runCatching { SenviaOpenSourceManager.refreshToolsCacheAsync(appCtx) }
            runCatching { PotosHeritageGovernance.stagePermittedSourcesToWorkspace(appCtx) }
        }, "senvia-app-prewarm").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
            start()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            runCatching {
                SenviaRamSfsWorkspaceEngine.trimForMemoryPressure(
                    SenviaRamSfsWorkspaceEngine.persistDir(this),
                    keepActive = emptySet(),
                )
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching {
            SenviaRamSfsWorkspaceEngine.trimForMemoryPressure(
                SenviaRamSfsWorkspaceEngine.persistDir(this),
                keepActive = emptySet(),
            )
        }
    }
}
