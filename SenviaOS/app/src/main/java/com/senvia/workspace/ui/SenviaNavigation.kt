package com.senvia.workspace.ui

import android.app.Activity
import android.content.Intent
import com.senvia.workspace.audio.SenviaSpeechCommandOverlay
import com.senvia.workspace.cad.SenviaWavefrontObjCadStudioOverlay
import com.senvia.workspace.config.SenviaSystemUpdateOverlay
import com.senvia.workspace.crypto.SenviaArk64CryptoStudioOverlay
import com.senvia.workspace.hardware.SenviaHardwareCatalogOverlay
import com.senvia.workspace.hardware.SenviaRpiHardwareControlOverlay
import com.senvia.workspace.docs.SenviaDocsAndRegistry
import com.senvia.workspace.grove.GroveLocusReaderOverlay
import com.senvia.workspace.grove.PotosHeritageDocumentReader
import com.senvia.workspace.log.SenviaCrashRecorder
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.shell.SenviaHomeActivity
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay

/**
 * Zero-Latency Multi-Activity Navigation & Universal Home/Overlay Dismissal Dispatcher for SenviaOS.
 */
object SenviaNavigation {
    const val EXTRA_RETURN_HOME_CLEAN = "com.senvia.workspace.EXTRA_RETURN_HOME_CLEAN"

    /**
     * Dismisses any full-screen overlay attached to `activity` (Webcam/Custom Tile, 3D Simulators Studio,
     * OBD-II Cockpit, Grove Locus Reader, or POTOS Heritage Document Reader).
     */
    fun dismissAllOverlaysOn(activity: Activity): Boolean {
        var closedAny = false
        if (SenviaDocsAndRegistry.closeCustomTileOverlayIfOpen(activity)) closedAny = true
        if (SenviaSimulatorsStudioOverlay.closeOverlayIfOpen(activity)) closedAny = true
        if (SenviaObdDashboardOverlay.closeOverlayIfOpen(activity)) closedAny = true
        if (GroveLocusReaderOverlay.closeOverlayIfOpen(activity)) closedAny = true
        if (PotosHeritageDocumentReader.closeOverlayIfOpen(activity)) closedAny = true
        if (SenviaArk64CryptoStudioOverlay.closeIfOpen(activity)) closedAny = true
        if (SenviaWavefrontObjCadStudioOverlay.closeIfOpen(activity)) closedAny = true
        if (SenviaSystemUpdateOverlay.closeIfOpen(activity)) closedAny = true
        if (SenviaSpeechCommandOverlay.closeIfOpen(activity)) closedAny = true
        if (SenviaRpiHardwareControlOverlay.closeIfOpen(activity)) closedAny = true
        if (SenviaHardwareCatalogOverlay.closeIfOpen(activity)) closedAny = true
        if (com.senvia.workspace.net.SenviaClusterMeshOverlay.closeIfOpen(activity)) closedAny = true
        if (SenviaDialerAndRolesConciergeOverlay.closeIfOpen(activity)) closedAny = true
        if (com.senvia.workspace.stylus.SenviaStylusStudioOverlay.closeIfOpen(activity)) closedAny = true
        if (com.senvia.workspace.core.SenviaCorePackagesOverlay.closeIfOpen(activity)) closedAny = true
        if (com.senvia.workspace.audio.PotosBiometricVisorOverlay.closeIfOpen(activity)) closedAny = true
        if (com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.closeIfOpen(activity)) closedAny = true
        return closedAny
    }

    fun hasAnyOpenOverlay(activity: Activity): Boolean =
        SenviaDocsAndRegistry.isCustomTileOverlayOpen(activity) ||
            SenviaSimulatorsStudioOverlay.isOverlayOpen(activity) ||
            SenviaObdDashboardOverlay.isOverlayOpen(activity) ||
            SenviaSystemUpdateOverlay.isOpen(activity) ||
            SenviaSpeechCommandOverlay.isOpen(activity) ||
            SenviaRpiHardwareControlOverlay.isOpen(activity) ||
            SenviaHardwareCatalogOverlay.isOpen(activity) ||
            com.senvia.workspace.net.SenviaClusterMeshOverlay.isOpen(activity) ||
            com.senvia.workspace.stylus.SenviaStylusStudioOverlay.isOpen(activity) ||
            com.senvia.workspace.core.SenviaCorePackagesOverlay.isOpen(activity) ||
            com.senvia.workspace.audio.PotosBiometricVisorOverlay.isOpen(activity) ||
            com.senvia.workspace.hardware.SenviaBrailleCommsStudioOverlay.isOpen(activity) ||
            SenviaDialerAndRolesConciergeOverlay.isOpen(activity)

    /**
     * Unconditionally returns the user to a clean Home Canopy screen (`SenviaHomeActivity`),
     * dismissing all open full-screen overlays on the departing activity and unwinding stacked tabs.
     */
    fun returnToHomeScreen(current: Activity) {
        dismissAllOverlaysOn(current)
        if (current is SenviaHomeActivity) {
            current.collapseHomeOverlaysToCleanCanopy()
            return
        }
        SenviaLockScreenGuard.onHomeOrientationTransition(current)
        SenviaCrashRecorder.markScreenEvent(
            current.javaClass.simpleName,
            "nav -> SenviaHomeActivity (clean home)",
        )
        val intent = Intent(current, SenviaHomeActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
            putExtra(EXTRA_RETURN_HOME_CLEAN, true)
        }
        runCatching {
            current.startActivity(intent)
            @Suppress("DEPRECATION")
            current.overridePendingTransition(0, 0)
        }.onFailure { err ->
            SenviaCrashRecorder.recordGuardedUiFault(current, "returnToHomeScreen", err)
        }
    }

    fun switchToTab(
        current: Activity,
        targetClass: Class<out Activity>,
        configureIntent: ((Intent) -> Unit)? = null,
    ) {
        if (targetClass == SenviaHomeActivity::class.java && configureIntent == null) {
            returnToHomeScreen(current)
            return
        }
        val closedOverlay = dismissAllOverlaysOn(current)
        if (current.javaClass == targetClass && configureIntent == null) {
            if (closedOverlay && current is SenviaHomeActivity) {
                current.collapseHomeOverlaysToCleanCanopy()
            }
            return
        }
        SenviaLockScreenGuard.onHomeOrientationTransition(current)
        SenviaCrashRecorder.markScreenEvent(
            current.javaClass.simpleName,
            "nav -> ${targetClass.simpleName}",
        )
        val intent = Intent(current, targetClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            configureIntent?.invoke(this)
        }
        runCatching {
            current.startActivity(intent)
            @Suppress("DEPRECATION")
            current.overridePendingTransition(0, 0)
        }.onFailure { err ->
            SenviaCrashRecorder.recordGuardedUiFault(current, "switchToTab(${targetClass.simpleName})", err)
        }
    }

    fun finishInstant(activity: Activity) {
        dismissAllOverlaysOn(activity)
        activity.finish()
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(0, 0)
    }
}
