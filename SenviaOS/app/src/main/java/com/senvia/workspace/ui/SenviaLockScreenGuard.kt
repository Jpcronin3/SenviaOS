package com.senvia.workspace.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.senvia.workspace.config.SenviaPreferences
import com.senvia.workspace.grove.SenviaGroveActivity
import com.senvia.workspace.obd.SenviaObdDashboardOverlay
import com.senvia.workspace.shell.SenviaHomeActivity
import com.senvia.workspace.sims.SenviaSimulatorsStudioOverlay
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guards SenviaOS Home Shell AND all 9 sibling Workspace pages against unintended lock-screen popups
 * on device pickup, rotation, and workspace page -> Shell navigation:
 *   1. Never calls `setShowWhenLocked(true)` on any workspace Activity (preventing Android's
 *      Portrait-only Keyguard from remaining occluded and popping up on orientation/tab transitions).
 *   2. Attaches `FLAG_KEEP_SCREEN_ON`, consistent `shellOrientationMode`, and `OnWindowFocusChangeListener`
 *      non-secure keyguard dismissal across ALL 10 workspace Activities (`attachToWorkspaceActivity`)
 *      so navigating pages (`Ear`, `Grove`, `Files`, etc.) and returning back into `Shell` never triggers
 *      an abrupt SystemUI Landscape->Portrait rotation snap or idle Doze keyguard popup.
 *   3. Arms a 30-second keep-awake grace window across every `SenviaNavigation.switchToTab` transition
 *      and routes Back presses on sibling tabs cleanly back to `SenviaHomeActivity`.
 */
object SenviaLockScreenGuard {

    private const val PREFS_NAME = "senvia_global_config"
    private const val KEY_SUPPRESS_PICKUP_LOCK = "suppress_pickup_lock_screen"
    private const val KEY_DISMISS_SWIPE_LOCK = "dismiss_nonsecure_keyguard_on_resume"
    private const val KEY_KEEP_CANOPY_AWAKE = "keep_canopy_screen_awake"
    private const val KEY_KEEP_AWAKE_DEFAULT_MIGRATED = "keep_canopy_awake_default_on_migrated"
    private const val KEY_PASSIVE_STOCK_DEFAULT_V17119 = "passive_stock_lock_default_v17119"
    private const val ROTATION_KEEP_AWAKE_GRACE_MS = 30_000L
    private const val DECOR_FOCUS_HOOK_TAG = 0x53454E56 // 'SENV'

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "senvia-lockscreen-guard").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val startupSynced = AtomicBoolean(false)
    @Volatile private var rotationGraceActive: Boolean = false
    private var lastHomeRef: WeakReference<Activity>? = null

    private val clearRotationGraceRunnable = Runnable {
        rotationGraceActive = false
        val act = lastHomeRef?.get()
        if (act != null && !act.isFinishing && !act.isDestroyed) {
            syncKeepScreenOnFlag(act)
        }
    }

    private val SECURE_PICKUP_KEYS = listOf(
        "doze_pulse_on_pick_up",
        "doze_quick_pickup_gesture",
        "wake_gesture_enabled",
        "ambient_tilt_to_wake",
        "lift_to_wake",
        "moto_display_pick_up",
        "peek_display_enabled",
        "adaptive_sleep",
    )

    private fun ensurePassiveStockDefaultsMigrated(ctx: Context) {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PASSIVE_STOCK_DEFAULT_V17119, false)) {
            prefs.edit()
                .putBoolean(KEY_PASSIVE_STOCK_DEFAULT_V17119, true)
                .putBoolean(KEY_KEEP_AWAKE_DEFAULT_MIGRATED, true)
                .putBoolean(KEY_SUPPRESS_PICKUP_LOCK, false)
                .putBoolean(KEY_DISMISS_SWIPE_LOCK, false)
                .putBoolean(KEY_KEEP_CANOPY_AWAKE, false)
                .apply()
        }
    }

    fun suppressPickupLockEnabled(ctx: Context): Boolean {
        ensurePassiveStockDefaultsMigrated(ctx)
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SUPPRESS_PICKUP_LOCK, false)
    }

    fun setSuppressPickupLockEnabled(ctx: Context, enabled: Boolean) {
        ensurePassiveStockDefaultsMigrated(ctx)
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SUPPRESS_PICKUP_LOCK, enabled).apply()
    }

    fun dismissNonSecureKeyguardEnabled(ctx: Context): Boolean {
        ensurePassiveStockDefaultsMigrated(ctx)
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DISMISS_SWIPE_LOCK, false)
    }

    fun setDismissNonSecureKeyguardEnabled(ctx: Context, enabled: Boolean) {
        ensurePassiveStockDefaultsMigrated(ctx)
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DISMISS_SWIPE_LOCK, enabled).apply()
    }

    fun keepCanopyAwakeEnabled(ctx: Context): Boolean {
        ensurePassiveStockDefaultsMigrated(ctx)
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_KEEP_CANOPY_AWAKE, false)
    }

    fun setKeepCanopyAwakeEnabled(ctx: Context, enabled: Boolean) {
        ensurePassiveStockDefaultsMigrated(ctx)
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_KEEP_CANOPY_AWAKE, enabled).apply()
    }

    fun hasWriteSecureSettings(ctx: Context): Boolean =
        ctx.applicationContext.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun syncKeepScreenOnFlag(activity: Activity) {
        runCatching {
            val w = activity.window ?: return
            val keepAwake = keepCanopyAwakeEnabled(activity) || rotationGraceActive
            if (keepAwake) {
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                w.decorView?.keepScreenOn = true
            } else {
                w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                w.decorView?.keepScreenOn = false
            }
        }
    }

    /**
     * Aligns sibling Workspace pages (`Ear`, `Grove`, `Files`, `Term`, `Sentia`, etc.) with the active
     * Shell orientation policy so tilting the device on a sub-page and tapping `Shell` never triggers
     * an abrupt SystemUI physical Landscape -> Portrait snap into Android's Keyguard.
     */
    /**
     * Sub-Activities (`Ear`, `Grove`, `Files`, `Term`, `Apps`, `Cfg`, `Sentia`) keep their natural Android OS
     * window rotation (`SCREEN_ORIENTATION_USER`) without forced `NOSENSOR` overrides; in-window virtual GPU
     * rotation (`ORIENT_AUTO`) runs exclusively on `SenviaHomeActivity`.
     */
    fun applyWorkspaceOrientationPolicy(activity: Activity) {
        if (activity is SenviaHomeActivity) return
    }

    /**
     * Passive Activity attachment: only honors `FLAG_KEEP_SCREEN_ON` when explicitly enabled by the user in `Cfg`,
     * without attaching background `ViewTreeObserver` focus keyguard-dismiss listeners or overriding Back dispatch.
     */
    fun attachToWorkspaceActivity(activity: Activity) {
        lastHomeRef = WeakReference(activity)
        syncKeepScreenOnFlag(activity)
    }

    fun applyToHomeActivity(activity: Activity) {
        lastHomeRef = WeakReference(activity)
        syncKeepScreenOnFlag(activity)
    }

    fun onHomeWindowFocusChanged(activity: Activity, hasFocus: Boolean) {
        if (!hasFocus) return
        lastHomeRef = WeakReference(activity)
        syncKeepScreenOnFlag(activity)
        if (!dismissNonSecureKeyguardEnabled(activity)) return
        runCatching {
            val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return
            if (km.isKeyguardLocked && !km.isKeyguardSecure && !km.isDeviceLocked) {
                km.requestDismissKeyguard(activity, null)
            }
        }
    }

    /**
     * Passive orientation transition notification: no longer arms a 30-second forced keep-awake timer on phone tilt
     * or tab switches; screen wake strictly follows Android OS sleep settings unless Keep-Awake is toggled in `Cfg`.
     */
    fun onHomeOrientationTransition(activity: Activity) {
        lastHomeRef = WeakReference(activity)
        rotationGraceActive = false
        mainHandler.removeCallbacks(clearRotationGraceRunnable)
        syncKeepScreenOnFlag(activity)
    }

    /**
     * Passive startup check: never spawns background `su` or `Settings.Secure` writes on app boot.
     * System pickup settings are only touched if the user manually flips the switch in `Cfg`.
     */
    fun syncStartupPolicyIfEnabled(ctx: Context) {
        ensurePassiveStockDefaultsMigrated(ctx.applicationContext)
        startupSynced.set(true)
    }

    fun applySystemPickupPolicyAsync(
        ctx: Context,
        suppress: Boolean,
        onDone: ((String) -> Unit)? = null,
    ) {
        val appCtx = ctx.applicationContext
        setSuppressPickupLockEnabled(appCtx, suppress)
        worker.execute {
            val flagVal = if (suppress) 0 else 1
            val lockTimeoutMs = if (suppress) 60000 else 5000
            var wroteViaApi = false

            if (hasWriteSecureSettings(appCtx)) {
                val cr = appCtx.contentResolver
                var okCount = 0
                for (k in SECURE_PICKUP_KEYS) {
                    if (runCatching { Settings.Secure.putInt(cr, k, flagVal) }.getOrDefault(false)) {
                        okCount++
                    }
                }
                runCatching { Settings.Secure.putInt(cr, "lock_screen_lock_after_timeout", lockTimeoutMs) }
                runCatching { Settings.System.putInt(cr, "peak_display_pickup", flagVal) }
                runCatching { Settings.Global.putInt(cr, "lid_controls_sleep", flagVal) }
                wroteViaApi = okCount > 0
            }

            var wroteViaRoot = false
            if (!wroteViaApi) {
                val cmds = buildString {
                    for (k in SECURE_PICKUP_KEYS) {
                        append("settings put secure ").append(k).append(' ').append(flagVal).append("; ")
                    }
                    append("settings put secure lock_screen_lock_after_timeout ").append(lockTimeoutMs).append("; ")
                    append("settings put system peak_display_pickup ").append(flagVal).append("; ")
                    append("settings put global lid_controls_sleep ").append(flagVal)
                }
                wroteViaRoot = runCatching {
                    val p = ProcessBuilder("su", "-c", cmds).redirectErrorStream(true).start()
                    p.waitFor() == 0
                }.getOrDefault(false)
            }

            val summary = buildString {
                if (wroteViaApi || wroteViaRoot) {
                    val ch = if (wroteViaApi) "WRITE_SECURE_SETTINGS" else "root su"
                    if (suppress) {
                        append("Pickup & rotation lock-screen popup SUPPRESSED via ").append(ch)
                            .append(" (lift-to-wake=OFF, lock grace=60s)")
                    } else {
                        append("Restored stock pickup wake via ").append(ch)
                    }
                } else {
                    append("Saved preference (run ./install_any_android_adb.sh or `senvia-ctl pickup-lock off` once over ADB to grant WRITE_SECURE_SETTINGS)")
                }
            }

            if (onDone != null) {
                mainHandler.post { onDone(summary) }
            }
        }
    }

    fun statusSummary(ctx: Context): String {
        val appCtx = ctx.applicationContext
        val cr = appCtx.contentResolver
        val dozePick = runCatching { Settings.Secure.getInt(cr, "doze_pulse_on_pick_up") }.getOrDefault(-1)
        val wakeGest = runCatching { Settings.Secure.getInt(cr, "wake_gesture_enabled") }.getOrDefault(-1)
        val motoPick = runCatching { Settings.Secure.getInt(cr, "moto_display_pick_up") }.getOrDefault(-1)
        val lockGraceMs = runCatching { Settings.Secure.getInt(cr, "lock_screen_lock_after_timeout") }.getOrDefault(-1)
        val permTag = if (hasWriteSecureSettings(appCtx)) "ADB-GRANTED" else "NEEDS-ADB/ROOT"
        val pickStr = if (dozePick == 0 && (wakeGest <= 0) && (motoPick <= 0)) "SUPPRESSED (0)" else "ACTIVE (doze=$dozePick, wake=$wakeGest, moto=$motoPick)"
        val graceStr = if (lockGraceMs >= 0) "${lockGraceMs / 1000}s" else "system"
        return "Pickup/Rotation Lock: $pickStr • Grace: $graceStr • SecureSettings: $permTag"
    }
}
