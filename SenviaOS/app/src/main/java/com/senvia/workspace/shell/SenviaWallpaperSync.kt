package com.senvia.workspace.shell

import android.app.WallpaperManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import com.senvia.workspace.R

/**
 * Synchronizes both the Android Lock Screen (`FLAG_LOCK`) and Home Wallpaper (`FLAG_SYSTEM`)
 * with `senvia_lock_wallpaper.png` (derived directly from the final frame of the Senvia 25+25
 * boot animation) so booting -> Lock Screen -> Senvia Shell transitions with zero visual seam.
 */
object SenviaWallpaperSync {
    private const val PREFS = "senvia_wallpaper_prefs"
    private const val KEY_APPLIED_VER = "applied_wallpaper_version"
    private const val KEY_SYNCED_ONCE = "wallpaper_initial_sync_completed"
    private const val WALLPAPER_REV = 90
    private val autoSyncAttemptedThisProcess = java.util.concurrent.atomic.AtomicBoolean(false)

    fun ensureSyncedAsync(context: Context, force: Boolean = false, onDone: ((Boolean) -> Unit)? = null) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!force) {
            val alreadySyncedOnce = prefs.getBoolean(KEY_SYNCED_ONCE, false) || prefs.getInt(KEY_APPLIED_VER, 0) > 0
            if (alreadySyncedOnce) {
                if (!prefs.getBoolean(KEY_SYNCED_ONCE, false)) {
                    prefs.edit().putBoolean(KEY_SYNCED_ONCE, true).apply()
                }
                onDone?.invoke(true)
                return
            }
            if (!autoSyncAttemptedThisProcess.compareAndSet(false, true)) {
                onDone?.invoke(true)
                return
            }
        }
        Thread({
            val ok = runCatching {
                // Mark initial automatic sync attempted immediately so subsequent boots never repeat it
                prefs.edit()
                    .putBoolean(KEY_SYNCED_ONCE, true)
                    .putInt(KEY_APPLIED_VER, WALLPAPER_REV)
                    .apply()
                val wm = WallpaperManager.getInstance(appCtx)
                val bmp = BitmapFactory.decodeResource(appCtx.resources, R.drawable.senvia_lock_wallpaper)
                    ?: return@runCatching false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    wm.setBitmap(
                        bmp,
                        null,
                        true,
                        WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK,
                    )
                } else {
                    wm.setBitmap(bmp)
                }
                bmp.recycle()
                true
            }.getOrDefault(false)
            onDone?.invoke(ok)
        }, "senvia-wallpaper-sync").apply { isDaemon = true; start() }
    }
}
